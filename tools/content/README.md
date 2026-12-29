# Contenuti JSON / datapack — audit e primo passo sicuro

Stato al 2026-12-29. **Niente qui dentro è letto dal gioco**: è documentazione,
snapshot fedeli dei contenuti hardcoded e un validatore puro. Zero impatto su
jar, avvio e salvataggi.

```bash
python3 tools/content/validate_content.py   # exit 0 = ok, solo stdlib
```

## Cosa esiste già (datapack/resourcepack vanilla, funzionante)

In `src/main/resources/` ci sono **38 JSON**, tutti validi (verificato dal
validatore):

| Area | Contenuto |
|---|---|
| `fabric.mod.json` | metadati mod (versione espansa da Gradle) |
| `assets/npclife/lang/` | `it_it` + `en_us`, 13 chiavi in parità (item, entità, death message) |
| `assets/npclife/models|blockstates/` | 10 modelli item + 4 stadi erba medicinale |
| `data/npclife/recipe/` + `advancement/recipes/` | 8 ricette + sblocchi in ricettario |
| `data/npclife/loot_table/blocks/` | drop erba medicinale |
| `data/npclife/damage_type/` | `npclife:vitality` |
| `data/npclife/worldgen/` | configured+placed feature erba medicinale (collegata via `BiomeModifications` in `NpcLifeItems`) |

Questi sono i formati **vanilla**: Minecraft/Fabric li caricano da soli, e un
datapack esterno potrebbe già sovrascriverli.

## Cosa NON esiste

- **Nessun loader di contenuti custom**: nessun `Gson`, `ResourceReloadListener`,
  `SimpleResourceReloadListener`, lettura di risorse in tutto `src/main/java`
  e `src/client/java`. Un datapack non può oggi cambiare frasi, nomi, prezzi
  o costruzioni.
- **Config non-JSON**: `config/npclife.properties` (`NpcLifeConfig` +
  `FamilyConfig` + `CultureConfig` + `EconomyConfig` come default/vista).
  Funziona, è difensiva (clamp, scrittura atomica, mai distruggere una config
  illeggibile): non va toccata per questo.
- **Texture orfane**: `copper_lume.png`, `silver_lume.png`, `gold_lume.png`
  esistono in `textures/item/` ma non hanno item/modello/lang registrati
  (valuta futura, coerente con la visione "propria valuta").

## Contenuti hardcoded (candidati futuri a JSON, in ordine di sicurezza)

1. **Cultura** — `culture/CultureProfile.java`: per 7 territori palette
   vessillo, etichetta, piatto tipico, 3 nomi festa, 4 saluti, 3 proverbi;
   + 10 frasi di mestiere, 6 nomi valore. Solo stringhe, scelta deterministica
   per seme: **il candidato più sicuro**. Snapshot: `culture_it.json`.
2. **Nomi** — `NpcEntity.NAMES/JOBS` (16+4), `FamilyData.SURNAMES/CHILD_NAMES`
   (20+20). Solo liste di stringhe. Snapshot: `names_it.json`.
3. **Specialità biomi** — `trade/BiomeSpecialty.java`: già logica pura con id
   item come stringhe (`minecraft:spruce_log`): quasi pronta per JSON, ma
   tocca prezzi/commercio, quindi dopo.
4. **Prezzi** — `economy/PriceCatalog.java`: offerte per settore con `Item`
   veri e numeri che muovono l'economia: JSON solo con validazione forte
   (prezzi finiti, bundle ≥ 1) e fallback ai default.
5. **Costruzioni** — oggi procedurali hardcoded (`CampManager`/`NpcEntity`
   piazzano `Blocks.OAK_*` ecc.). Esiste già `objective/Blueprint.java`
   (logica pura, testata in `tools/blueprint/`) ma **non è usato** da
   CampManager/NpcEntity. Esempio JSON allineato ai suoi campi:
   `blueprint_example.json` (replica della capanna 3×3 del test, 28 celle).
   Collegarlo è lavoro di costruzione, non di JSON: va fatto quando si
   affronta il cantiere, non prima.
6. **Dialoghi in `NpcEntity`** (~9400 righe): frasi di mestiere, aperture,
   bisogni, cronaca — sparse nel codice con logica condizionale intorno.
   Da estrarre solo insieme al lavoro sul linguaggio, non a freddo.

## Prossimo passo consigliato (quando Alex lo decide)

Loader datapack **solo per la cultura** (punto 1), perché è isolato e se
fallisce non rompe niente:

- File: `data/npclife/npclife/culture.json` nella mod (= default) e
  sovrascrivibile da datapack; formato = `culture_it.json` senza `_meta`.
- Codice nuovo (un file, es. `culture/CultureContent.java`):
  `ResourceManagerHelper.get(ResourceType.SERVER_DATA).registerReloadListener(...)`
  con Gson (già fornito da Minecraft, nessuna dipendenza nuova).
- Regole di sicurezza, in linea con le regole del progetto:
  file assente/malformato/valori fuori range → **fallback integrale ai
  default hardcoded attuali** + un warning nel log; mai eccezione all'avvio,
  mai frasi vuote in gioco; array riordinati = comportamento diverso
  (scelta per seme), da dichiarare a chi fa datapack.
- `CultureProfile` leggerebbe da lì invece che dagli switch; il validatore
  qui sopra diventa il test di parità default JSON ↔ vecchi hardcoded prima
  di rimuovere gli switch.

Finché quel passo non viene approvato, questi file restano in `tools/` e
**non** vanno spostati in `src/main/resources/`: senza loader sarebbero peso
morto nel jar (e in `data/` una cartella sconosciuta è solo rumore).
