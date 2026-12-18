# NPC Life — Analisi e ottimizzazioni performance (19/12/2026)

Vincolo Alex rispettato: **nessuna riduzione di complessità, intelligenza o
funzioni NPC**. Solo efficienza implementativa, cache e frequenze che non
cambiano il comportamento percepito. Tutto ciò che ridurrebbe complessità è
elencato come rimandato e **non** è stato applicato.

Analisi in parallelo (dettagli in `perf_analysis/`):
1. tick/AI/pathfinding/scansioni/allocazioni
2. chunk/area attiva/pregen/worldgen
3. client rendering/skin/cache/particelle
4. sistemi periodici economia/famiglia/cultura/commercio, dati/IO
5. ricerca web tecniche Minecraft/Fabric + idea nuova + checklist misure

## Misure reali disponibili (niente numeri inventati)

- Generazione skin procedurale misurata su VM con JDK locale:
  **~34 µs/skin** (round tipici 40–47 µs), 20.000 skin/round.
  50 NPC scoperti insieme ≈ 1,7 ms di sola generazione nel frame.
- Frequenze a regime dai default: think vicino ogni 10–19 tick
  (1,38/s per NPC), lontano 100–139. Con 50 NPC vicino: ~69 think/s.
- Conteggi esatti dal codice: scansione fondazione fino a ~187.000
  `getBlockState` nel caso peggiore (16 siti); posti letto 4.375 letture +
  5.000 allocazioni per controllo; `countLogs` 108 controlli slot/think;
  commercio estremo (64 campi, 256 rotte) ~mezzo milione di confronti
  rotta in un tick.
- MSPT vero sul PC di Alex: **non ancora misurato** — checklist sotto.

## Ottimizzazioni applicate (risultato identico, solo meno lavoro)

### Tick / AI (NpcEntity, VisualEffects)
- `collectNearbyDrops`: `hasPickUpDelay()` prima della serializzazione NBT
  (niente NBT per drop appena caduti); rimossa la doppia scansione drop
  nello stesso think post-mining.
- `countFreeSleepingSpots`: early-exit appena la capacità supera la
  popolazione (il gate nascite usa solo la soglia), `MutableBlockPos`
  invece di 5.000 allocazioni.
- Timer prima dei conteggi inventario per costruttore/raccoglitore
  (~6 think su 7 senza scansioni slot); `countLogs` una passata (108→18
  controlli); `savingForHouse` conta una volta.
- `chunkLoaded`: `hasChunk(x>>4,z>>4)` invece di allocare `BlockPos`.
- Targhetta: cache sugli input nome/mestiere, niente stringhe a ogni think.
- Particelle falò/festa: una sola guardia player invece di due scansioni.

### Chunk / fondazione / pregen (CampManager, CampResources)
- `CampResources.scan`: early-exit a soglie saturate (score+ensure),
  classificazione per identità di blocco prima del tag LOGS.
- `isArtificial`: cache `IdentityHashMap<Block,Boolean>` — le ~55 `is()`
  si pagano una volta per tipo di blocco, non per cella.
- Bossbar pregen: nome/progresso aggiornati solo se cambiano; insieme
  online con `HashSet`. `hasChunk` senza allocazioni; angoli pendenza statici.

### Sistemi periodici (commercio, famiglia, economia)
- Commercio: destinazione (pura) prima della query entità NPC; memo
  profili bioma per controllo (un profilo per campo, non per coppia);
  indice rotte O(1) in `TradeRegistry` invece di scansione lineare.
  Ordine RNG invariato.
- `Genealogy`: niente 2 `HashSet` per coppia, confronti diretti sui
  max 3 genitori noti, stesse regole.
- `PriceCatalog.Offer.itemId()`: cache pigra. `normalizeItemId`:
  fast-path senza allocazioni per id già normalizzati.

### Client (skin, zaino)
- Cache skin 128 → **512** (anti-thrash oltre 128 NPC visibili:
  niente rigenerazione perpetua; ~8 MB GPU).
- Nome femminile: `indexOf`+substring invece di `split` a ogni frame;
  mestiere proxy per identità item invece di lookup tag.
- Zaino: rotazioni precalcolate statiche, niente allocazioni/frame.

## Colli di bottiglia residui (onesti)

1. **Scansione ostili a ogni think vicino** (`tickCombat`, raggio 16):
   costo continuo n.1, ma ogni rimedio vero (cadenza/raggio/cache
   condivisa) cambia i tempi di reazione a creeper/ostili → rimandato a
   decisione di Alex.
2. **Pregen più lenta del dichiarato**: pacing fisso 20 tick a server sano
   = max 60 chunk/min; fase campi seriale. Accelerare richiede misura
   MSPT vera prima (watchdog attuale misura il periodo, non il lavoro).
3. **Spike fondazione** ridotto (cache+early-exit) ma la scansione
   artificiali resta O(area) nel caso peggiore.
4. **IO dirty incondizionato economia**: registro riscritto a ogni
   autosave anche senza mutazioni. Fix proposto ma è l'unico con rischio
   dati (mutazione dimenticata = persa al riavvio): da fare con test
   salva/ricarica dedicato.
5. **Burst skin alla scoperta campo**: budget generazioni/frame
   progettato, ma introduce breve pop-in Steve→skin: da scegliere con Alex.
6. Casa 5×5 istantanea (~92 setBlock in un tick): spezzarla a stadi
   cambia il percepito (in meglio, vita graduale) → decisione di design.

## Rimandate perché ridurrebbero complessità/percepito

Scansione combat più rara/condivisa, think vicino più raro, backoff
esponenziale pathfinding, casa a stadi, `trackedUpdateRate`/`trackRange`
ridotti, raggio esploratore ridotto, goal idle spenti da lontano, ridurre
cadenze economia/cultura/commercio, campionare coppie sociali, tetti
popolazione più bassi, LOD nameplate, generazione skin asincrona/atlante,
hash rumore economico (cambia le skin), split SavedData.

## Ricerca web: tecniche note e mod compagne

Fonti citate in `perf_analysis/05_ricerca_web.md` (Minecraft Wiki
tick/MSPT, spark docs, Lithium wiki/repo CaffeineMC, EntityCulling,
Sodium, FerriteCore, Fabric API).

- Collo vero: tick server integrato, budget 50 ms/tick; MSPT prima degli FPS.
- Tecniche note senza ridurre intelligenza: budget+code priorità
  pathfinding, cache fallimenti con invalidazione su cambio blocco,
  staggering think con movimento ogni tick, LOD cognitivo, roster/snapshot
  percezione condivisi per campo, pochi chunk entity-ticking.
- Mod compagne **consigliate, mai obbligatorie, una alla volta**:
  Lithium (logica/AI/pathing; testare i nostri NPC, mixin disattivabili),
  Sodium (solo rendering), EntityCulling (solo client), FerriteCore (RAM),
  spark per misurare (in single-player client: `/sparkc`).

## Cosa nuova nostra (progettata, da testare)

**Scheduler Cognitivo Adattivo basato su MSPT**: code P0 sicurezza (mai
differita) / P1 vita visibile / P2 sociale-economico / P3 fondo, scadenze
+ aging anti-fame (degrada in latenza limitata, mai in decisioni perse),
controllore MSPT con isteresi, coalescenza percezioni identiche per campo,
budget in ms/tick. Dettaglio, test A/B e rischi in
`perf_analysis/05_ricerca_web.md`. Non implementato in questo giro:
prima le misure reali, poi si decide.

## Checklist misure con Alex in gioco

Preparazione: backup mondo, annotare CPU/RAM, versione jar, mod compagne
presenti, distanza render/simulazione.

Comandi spark (single-player client): `/sparkc tps`,
`/sparkc health show`, `/sparkc profiler --timeout 120`,
`/sparkc profiler --only-ticks-over 50`, `/sparkc tickmonitor
--threshold-tick 50`, `/sparkc gc`. F3: riga "ms ticks".

Scenari (2 min ciascuno, annotare MSPT medio/p95, FPS, NPC visibili):
1. Baseline mondo vuoto
2. Campo 10 NPC giorno
3. 30 NPC giorno
4. 50 NPC giorno
5. Notte: rientro + mostri
6. Partenza/arrivo gruppo commercio con zaini
7. Pregen attiva + esplorazione
8. Campo lontano in area attiva, player a 1000+ blocchi
9. Sessione lunga 30 min (memoria/GC)

Criteri di lettura proposti: MSPT medio ≤35 ms e p95 ≤45 ms con 30 NPC;
sopra, si guarda il flamegraph spark prima di toccare qualsiasi rimandata.
