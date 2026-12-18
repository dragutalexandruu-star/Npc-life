# NPC Life — NPC che vivono nel mondo con te

Mod per **Minecraft Java Edition 1.21.1 + Fabric**. Obiettivo: un mondo più vivo.
Viaggiando per il mondo trovi **piccoli accampamenti appena cominciati**: tenda, falò
e 2-4 NPC con nome e mestiere. Da quando li scopri, vivono davvero: routine
giorno/sera/notte, costruzione graduale, crescita del campo, saluti e scambi con te.
Niente trucchi: se i chunk si scaricano la loro vita è in pausa come i villager
vanilla (opzionale: forceload limitato per farli vivere anche lontano).

## Come abbiamo lavorato (4 agent in parallelo)
1. **Ricerca piattaforma** → `research_platform.md` (versione, loader, strumenti)
2. **Architettura AI** → `design_ai.md` (cervello NPC, mappa concettuale, tappe)
3. **Implementazione** → codice Java in `src/` (NPC, campi esplorazione, LOD, migrazioni)
4. **QA e installazione** → `QA_E_INSTALLAZIONE.md` + `verifica_jar.sh`

## Scelta tecnica
Minecraft **1.21.1**, **Fabric Loader 0.16.9**, **Fabric API 0.114.0+1.21.1**, **Java 21**,
mappings Mojang, template ufficiale FabricMC. Perché: versione stabile e documentatissima,
Fabric è il loader più semplice per entità/AI custom. Dettagli in `research_platform.md`.

## Mappa concettuale
```
NPC (nome + mestiere + casa)
 ├─ Bisogni/routine: giorno lavora → sera rientra e accende il fuoco → notte riposa
 ├─ Mestieri: costruttore (opere e casette) · raccoglitore (pianta) ·
 │            mercante (sta al campo, commercia) · esploratore (gira lontano)
 ├─ Società: campo scoperto esplorando → case graduali → villaggio che cresce
 ├─ Vita leggera: LOD lontano + tick ridotti + forceload opzionale con tetto
 │            (niente catch-up tempo passato: vita vera o pausa, come vanilla)
 └─ Player: saluto contestuale · click destro = parla · smeraldo in mano = scambio
```

## Cosa fa la v1 (codice scritto)
- **Accampamenti durante l'esplorazione**: dopo ~160 blocchi di viaggio, possibilità
  di un piccolo campo appena cominciato a 56-88 blocchi da te (solo chunk già caricati,
  min 256 blocchi tra campi). Per test: comando **`/npc camp`**; anche uovo "Abitante" e `/npc spawn`
- Nome italiano e mestiere casuali, nome visibile sopra la testa, stato salvato (NBT)
- Routine: giorno esplora/lavora, sera torna a casa e piazza il falò, notte riposa
- Costruttore: lampioni, panchine, muretti, sentieri e ogni tanto una **casetta 5x5** vera
- Raccoglitore: pianta fiori, alberelli e bacche intorno al campo
- **Player-like**: inventario proprio (18 slot, salvato), fame, mangia dal suo cibo,
  **mina blocchi veri** (cammina, colpisce col tempo di rottura, raccoglie i drop),
  **crafta** assi/bastoni/attrezzi legno→pietra→ferro, fonde ferro grezzo, costruisce
  **consumando materiali raccolti** (casetta = 32 assi), sa aprire le porte
- **Equipaggiamento**: utensili (piccone/ascia/pala), spada, arco craftabile, armatura
  cuoio→ferro **indossata visibilmente**; attrezzi si consumano e vengono rifatti;
  combatte i mob se armato e in salute, altrimenti fugge a casa/luce
- Saluto quando ti avvicini (max ogni 5 minuti, cambia con ora e mestiere); click destro
  senza smeraldo ti dice anche cosa ha in tasca
- Scambio: click destro con **1 smeraldo** → prodotto del mestiere (assi, pane, ferro, bussola)
- **Crescita graduale vera**: opere ogni ~30-60s di lavoro, casetta rara; arrivi di
  viandanti a piedi dal bordo del campo; rare partenze a piedi (mai campo vuoto)
- **Config** `config/npclife.properties`: frequenza campi, distanze, LOD, forceload
  (default OFF, max 1 campo 3x3 chunk), tetto popolazione. Registro campi salvato col mondo

## Cosa manca / tappe
- **v2**: registro villaggi condiviso (nome, popolazione, magazzino), ruoli per bisogno,
  economia NPC-NPC, richieste al player, difese.
- **v3**: più villaggi collegati, carovane, strade, edifici speciali, reputazione e memoria del player.
- **Late-game (tappa dedicata, NON v1)**: portale rovinato trovato nel mondo → riparazione/
  attivazione → spedizione di gruppo nel Nether (preparazione: armatura, cibo, oro per i
  piglin) → materiali Nether (quarzo, blaze, antichi detriti) → **Netherite** per
  armatura/utensili. Architettura predisposta (inventario/equipaggiamento/progressione),
  implementazione in tappa avanzata: vedi `design_player_like.md`.
- Texture/model custom (ora usa aspetto villager vanilla), schermata negozio stile villager,
  conversazioni più ricche.

## ⚠️ Stato build — leggere
Il codice è completo ma il **.jar NON è stato compilato in questa VM**: il daemon Gradle
(provate 9.8.2 e 8.10.2) perde la connessione col client in questo ambiente sandbox
(`Could not receive a message from the daemon`), prima ancora di compilare.
JDK 21 portabile è in `.tools/` e Gradle pure. Su un PC normale la build è:
```
# Java 21 installato, poi nella cartella del progetto:
gradlew.bat build     (Windows)
./gradlew build       (Mac/Linux)
# jar risultante: build/libs/npc-life-1.0.0.jar
```
Quindi: **non esiste ancora un jar da mettere in mods/**. Appena compilato su PC
(o in un ambiente dove Gradle gira), si installa come sotto.

## Installazione (quando il jar esiste)
1. Installa **Java 21** (Adoptium Temurin) e avvia Minecraft **1.21.1** una volta.
2. Installa **Fabric Loader** per 1.21.1 (fabricmc.net/use/installer), profilo Client.
3. Scarica **Fabric API 0.114.0+1.21.1** e mettila in `.minecraft/mods`.
4. Metti anche `npc-life-1.0.0.jar` in `.minecraft/mods`.
5. Avvia col profilo fabric-loader, mondo Creativa, cerca l'uovo "Abitante" o usa `/npc spawn`.
6. Prova: `/time set day` li vedi lavorare, `/time set night` rientrano e riposano.
   Guida completa e checklist: `QA_E_INSTALLAZIONE.md`.
