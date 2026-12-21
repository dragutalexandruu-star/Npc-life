# Giro 5 / Scope C — Interazioni visibili + blueprint

Data: 2026-12-21. Agent di supporto depth2: **nessun file condiviso
modificato, nessun push**. Letti `RICERCA_GENERALE.md` (§2 punti 1,3,4,6),
`research_generale/02_interazioni_sonno.md`,
`research_generale/03_costruzione_graduale.md`, e via grep/sed le parti
cassa/banco/fornace/cantiere/porte di `NpcEntity.java` (8825 righe) e
`CampManager.java` (2795 righe). Le patch sotto sono per l'integratore,
**non applicate**.

## File nuovi creati (solo questi)

| File | Contenuto |
|---|---|
| `src/main/java/it/alex/npclife/objective/Blueprint.java` (726 righe) | Nucleo puro (zero import Minecraft): blueprint immutabile, fasi, materiali/bucket, rotazione/mirror, ancore, diff anti-griefing, work order persistibile con claim per cella, audit fuori-blueprint |
| `tools/blueprint/BlueprintTest.java` | Test puro su mini-capanna 3×3 con porta/torcia fragile |
| `tools/blueprint/run_blueprint_tests.sh` | Runner JDK21 come `tools/spatial/` |
| `fix_giro5/C_interazioni_blueprint.md` | Questo report |

`Blueprint.java` non esisteva (verificato: `objective/` conteneva solo
ActionMetrics/ObjectiveEngine/SettlementAudit/VitalityTimer).

**Test eseguito**: `bash tools/blueprint/run_blueprint_tests.sh` →
`BlueprintTest OK (304 controlli)`, exit 0. Compila solo
`Blueprint.java` + test: non prova l'integrazione nel mondo (nessuna
modifica a `NpcEntity`/`CampManager` in questo scope).

## Verdetto in una tabella

| Area | Stato attuale | Gap principale |
|---|---|---|
| Cassa | Routine vera vai-apri-trasferisci-chiudi, regole stock buone | Trasferimento **batch istantaneo** dopo 45 tick a vuoto; niente oggetto in mano a tappe, niente lock, doppia cassa ignorata, chiusura non garantita su timeout/morte |
| Banco | Routine vera, craft veri con costi veri, prodotto in mano alla fine | **Batch intero** in un tick (fino a 4 tronchi + utensili + armatura + scudo…); niente ingrediente→colpi→prodotto per ricetta |
| Fornace/falò | Routine vera, crudo in mano, combustibile consumato | Fornace **mai toccata**: conversione in inventario, slot vuoti, niente `LIT`/fiamma; falò senza slot; batch fino a 4 |
| Porta/cancello | Rotta a tappe via cancello del campo + apertura fisica adiacente: il playtest "prigionieri" è affrontato | Solo cancello **del proprio campo** e porta capanna nota; nessun portale generico (altre case/recinti/villaggi), nessun evaluator custom, casa costruita dagli NPC **senza porta** (solo varco) |
| Costruzione | Cantiere graduale vero con checkpoint persistito, materiali veri, anti-griefing di base | Piano hardcoded 5×5 senza blueprint/work-order/claim/lotto riservato; celle saltate in silenzio contano come "fatte"; piccole cose fuori da ogni progetto |

Nota trasversale sui tempi: le routine avanzano solo al think
(`NpcLifeConfig.java:155-157`: vicino 10 tick, lontano 100), quindi
"45 tick di lavoro cassa" = ~5 think vicino, e da lontano una routine
può durare minuti reali con trasferimenti comunque istantanei.

---

## 1. Cassa a tappe

### Stato attuale (buono da tenere)
- `tickChestRoutine` `NpcEntity.java:4368`: viaggio allo stand
  (`findStandPos:6953`, piedi/testa liberi + LOS col clip), apertura
  `blockEvent` + suono, `ANIM_WORK`, chiusura, cooldown anti ping-pong
  900–1500 tick.
- Trasferimenti veri senza perdite: `depositToChest:4580`,
  `withdrawFromChest:4600`, `insertIntoContainer` con merge componenti;
  regole stock sensate `chestWithdrawWants:4456` /
  `chestDepositSurplus:4512`, metriche `itemsDeposited/Withdrawn`.
- Cassa cercata solo vicino a casa: layout `(0,-5)`, deposito noto in
  memoria spaziale, scansione ±10 (`findCampChest:4188`).

### Gap (file/riga)
1. **Batch invisibile**: attesa 45 tick (15 far) a braccio vuoto, poi
   `doChestTransfers:4638` sposta *tutto* in un tick. È il sintomo
   "non si vede niente" della ricerca 02 §0.2.
2. **Arrivo a distanza**: parte se entro 2.8 dal centro
   (`:4380`), anche senza LOS o dal lato sbagliato; lo stand è solo
   meta di navigazione, e se `routineStandPos == null` naviga *dentro*
   la cassa (`:4382`). `findStandPos` non preferisce il lato `FACING`.
3. **Doppia cassa/trappola**: `blockEvent(chestPos, Blocks.CHEST, 1, …)`
   hardcoded a `:4388`, `:4400` e in `interruptRoutine:4157`: anima una
   sola metà, e con blocco sbagliato se è una trapped chest. I
   trasferimenti toccano solo la metà trovata.
4. **Chiusura non garantita**: il timeout in `tickRoutine:4349-4356`
   chiama `endRoutine()` senza chiudere il coperchio; idem `die:8690`.
   `endRoutine:4167` non conosce livello né stato coperchio.
   `interruptRoutine:4155` chiude solo se `routineWorkUntilTick > 0`.
5. **Niente lock**: due NPC sulla stessa cassa si chiudono il coperchio
   a vicenda e si contendono gli stack.
6. **Proprietà**: la scansione ±10 può agganciare una cassa del
   giocatore o con loot table pendente vicino al campo; nessuna marca
   "cassa del campo" oltre alla vicinanza a `home`.
7. Suono con `this.playSound` (segue l'NPC) invece che alla posizione
   della cassa.

### Patch integratore (precisa, non applicata)
In `NpcEntity`:
- Campi: `boolean chestLidOpen; List<StockRule> chestQueue; int
  chestStepIndex; long chestNextStepTick; ItemStack chestHandStack`
  (stack vero in mano tra una tappa e l'altra: mai duplicato, se
  interrotto resta in mano/inventario).
- `setChestLid(level, pos, open)` come ricerca 02 §1.2.3: blocco reale
  da `getBlockState`, entrambe le metà via
  `ChestBlock.getConnectedDirection` (verificare firma in genSources),
  suono `level.playSound(null, pos, …)`. Usarla in apertura, chiusura,
  `interruptRoutine`, timeout e `die` tramite un unico
  `endRoutine(level)` che chiude se `chestLidOpen` e rilascia il lock.
- Lock stazione condiviso (vale anche banco/fornace): mappa statica
  `Map<String, StationClaim>` chiave `dimensione+pos`, valore
  `UUID+scadenzaTick`; claim all'arrivo, rinnovo a ogni tappa,
  scadenza 200 tick, pulizia opportunistica. Chi non ottiene il lock
  rimanda la routine (cooldown breve), non si accoda sul posto.
- Arrivo vero: iniziare il lavoro solo se vicino allo stand (≤0.9) o
  ≤2.2 dal centro **con LOS** (clip come `findStandPos:6966`); stand
  nullo → routine fallita + cooldown 600, mai navigare nella cassa.
  `findStandPos` con parametro lato preferito: `ChestBlock.FACING`
  per cassa, `AbstractFurnaceBlock.FACING` per fornace.
- Tappe: all'apertura costruisci la coda da `chestWithdrawWants` +
  `chestDepositSurplus`, spezzata in stack ≤64. Ogni 14 tick (vicino;
  lontano: una tappa per think) una tappa: mostra lo stack in mano
  (`setEquipmentPreserving(MAINHAND, …)`), `swing`, trasferisci
  **quello** stack riusando `deposit/withdrawFromChest` con amount
  della tappa, suono basso `ITEM_PICKUP` alla cassa, metriche per
  tappa. A coda vuota chiudi. Timeout routine: da 2400 a
  `600 + 20 × tappe` con tetto, così una cassa irraggiungibile non
  blocca la cascata 2 minuti.
- Doppia cassa: risolvere il container composto
  (`ChestBlock.getContainer(...)`, verificare in genSources) e passare
  `Container` invece di `ChestBlockEntity` a deposit/withdraw/count.
- Proprietà: accettare in scansione solo casse dentro il recinto del
  campo o già note come deposito spaziale; saltare casse con loot
  table pendente (`getLootTable() != null` su
  `RandomizableContainerBlockEntity`).

Accettazione in gioco: 3 stack da depositare = coperchio aperto,
oggetto in mano che cambia 3 volte, ~3 s di lavoro, chiusura anche se
interrotto da pericolo a metà; doppia cassa si apre intera; due NPC
non si chiudono il coperchio a vicenda.

## 2. Banco: una ricetta per ciclo

### Stato attuale
`tickBenchRoutine:4407` (viaggio, stand, swing + `WOOD_HIT`,
`ANIM_WORK`) e `doBenchCraft:4703`: costi vanilla veri (assi, bastoni,
utensili 3 tier, armatura, scudo, arco, torce, letto, cesoie, pane,
secchio), upgrade equipaggiato visibile, prodotto in mano.

### Gap
- Tutto in **un tick** dopo 70 tick di swing a vuoto: fino a 4 tronchi
  (`:4717`) + bastoni + 10 utensili + 4 pezzi armatura + scudo/arco/
  torce/letto/cesoie/pane/secchio. Il giocatore vede un NPC che
  "martella il nulla" e poi ha tutto.
- Nessun ingrediente in mano durante il lavoro; suono `now % 20 < 10`
  al think (~10 tick) = colpo circa un think sì e uno no, non legato
  ai colpi visivi; niente particelle sul banco.
- Stesso arrivo a distanza 2.8 senza LOS del §1; niente lock (due
  NPC sullo stesso banco si sovrappongono).

### Patch integratore
- Spezzare `doBenchCraft` in `planNextRecipe()` →
  `record BenchRecipe(String kind, Item ingredient, Item product)`
  con la stessa priorità attuale (assi se sotto goal, bastoni,
  utensile migliore mancante, armatura, scudo, …) ed
  `executeRecipe(recipe)` che consuma/produce **una** ricetta
  (1 tronco→4 assi, 2 assi→4 bastoni, 1 utensile…), riusando i corpi
  attuali ramo per ramo. `needsBenchCraft:4680` resta il predicato.
- Ciclo visibile 28 tick vicino (lontano: una ricetta per think):
  t0 ingrediente in mano; colpi a t+6 e t+14 (`swing` + `WOOD_HIT`
  alla posizione del banco + particelle `BlockParticleOption` assi,
  solo se non `far`); t+20 esegui ricetta, prodotto in mano;
  t+28 riponi/equipaggia e pianifica la prossima. Sessione: max 8
  ricette o finché `needsBenchCraft`, poi cooldown attuale.
  `metrics.itemsCrafted` per ricetta, non a batch.
- Lock stazione come §1; arrivo vero come §1.

Accettazione: NPC con 4 tronchi fa 4 cicli tronco→assi leggibili,
non un batch; utensile nuovo appare in mano a fine del suo ciclo.

## 3. Fornace/falò: slot veri

### Stato attuale
`findCookSpot:5427` (fornace/fumicatore entro ±10, altrimenti falò),
`tickCookRoutine:5474` (crudo in mano, 80 tick, suono crepitio),
`doCook:5516` (fino a 4 pezzi, fornace consuma 1 carbone/tronco o 2
assi, prodotto in mano).

### Gap
- `doCook` **non tocca mai** `AbstractFurnaceBlockEntity`: slot
  input/combustibile/risultato sempre vuoti, `LIT` mai acceso, niente
  fiamma/luce/crepitio vanilla. Idem falò: nessuno slot
  `CampfireBlockEntity` usato. È esattamente il "mai usata
  visibilmente" della ricerca 02 §3.1.
- Batch fino a 4 con 1 solo combustibile a prescindere; senza
  combustibile scopre il problema solo dopo 80 tick di attesa e la
  routine finisce senza cooldown dedicato (il cuoco può riprovare al
  think successivo, `tickRoleWork:5898`).
- Niente lock/claim: due cuochi, o un giocatore, sulla stessa fornace
  si rubano input/output; la scansione può prendere la fornace del
  giocatore. Solo cibo: niente fusione ferro (il fabbro crafta
  utensili in ferro ma nessuno fonde `RAW_IRON` in fornace vera).
- Arrivo a distanza 2.8 senza LOS, lato `FACING` ignorato (fiamma
  verso il muro).

### Patch integratore
- Due visite, come un player. **Carica**: claim stazione; se slot
  input vuoto o stesso item, inserisci fino a 8 crudi veri
  dall'inventario (stack in mano prima), combustibile vero in slot 1
  (carbone > tronco > assi, quantità per gli item caricati secondo
  burn time), `setChanged()` → il ticker vanilla accende `LIT`.
  Salva `cookReturnPos`, `cookExpectedItem`, `cookReturnTick`
  (transienti + NBT opzionale: al reload basta riscansionare lo slot
  risultato delle fornaci note). L'NPC è libero durante la cottura.
  **Ritiro**: routine breve quando slot 2 non vuoto o fornace spenta:
  prendi lo stack, mostralo in mano, metriche, rilascia claim.
- Non rubare: se input/risultato occupati da item non propri (claim
  altrui o contenuto preesistente non reclamato) la fornace si salta;
  preferire fornace del campo (dentro recinto / nota spaziale).
- Falò: scrivere gli slot via `Container.setItem(slot, stack)` +
  `setChanged` (verificare `CampfireBlockEntity.placeFood` 1.21.1 in
  genSources prima di usarla); il cotto esce come drop e si raccoglie
  con la raccolta esistente — molto leggibile.
- Pre-check combustibile **prima** del viaggio; cooldown cottura
  dedicato (es. 400 tick) anche a fallimento.
- Estensione naturale successiva, stessa routine: `RAW_IRON` →
  lingotto in fornace/altoforno per il fabbro (ricetta e tempi
  vanilla, niente conversione in inventario).

Accettazione: fornace si accende con fiamma e luce, NPC se ne va,
torna e ritira il cotto dallo slot; aprire la fornace da giocatore
mostra input/combustibile/risultato veri in ogni momento.

## 4. Porta/cancello come portali

### Stato attuale (molto meglio del playtest)
- Costruttore: `setCanOpenDoors(true)`, `setCanPassDoors(true)`
  (`:416-417`), malus `DOOR_WOOD_CLOSED` 0 (`:420`).
- Rotta cancello a tappe `startGateRoute:1141`/`tickGateRoute:1178`:
  approach personale a 2 celle, apre, attraversa, chiude se nessuno è
  vicino (`entranceBusy:1130` conta NPC e giocatori), retry con
  backoff, cancello registrato in `CampRegistry` e in memoria
  spaziale come `PlaceKind.PORTAL` (`resolveCampGate:1031`).
- `tickEntrances:1242` ogni tick: apre porta/cancello adiacenti
  (piedi/fronte/sopra) mentre naviga, chiude dopo >40 tick se lontano
  e libero, chiusura serale di cancello e porta capanna.
- Layout campo coerente: porta capanna `(0,-3)` e cancello `(0,7)`
  in `CampManager.planHut:1778` / `planFence:1891`, registrati alla
  fondazione.

### Gap
1. **Solo il proprio campo**: `crossesHomeFence:1024` ragiona su
   `home ±6`; un recinto/casa altrui, un secondo cancello, la casa
   costruita da un NPC (che non ha nemmeno la porta, §5) o un
   villaggio vanilla non sono portali noti. Il planner vanilla
   tratta cancello chiuso come `PathType.FENCE` (malus −1 = muro):
   fuori dalla rotta-campo il path semplicemente non passa di lì, e
   senza `path.canReach()` il fallimento è muto (ricerca 01).
2. Nessun `WalkNodeEvaluator` custom, nessun `OpenDoorGoal`/
   `InteractWithDoor` (verificato: assenti da `src/`); malus
   `DOOR_WOOD_CLOSED` 0 rende la porta "gratis" per il planner anche
   quando l'esecutore adiacente non la aprirà (es. arrivo di lato).
   Porta in ferro e botole non gestite (`setDoorOpen:1120` aprirebbe
   anche il ferro via `DoorBlock.setOpen`: da escludere, il ferro si
   apre solo con redstone).
3. `openedEntrancePos` è un singolo slot (`:375`): aprire una seconda
   porta sovrascrive la prima, che resta aperta finché non passa la
   chiusura serale (e quella copre solo cancello + porta capanna a
   `home.offset(dx,0,-3)`).
4. Approach cancello usa `getHeight` MOTION_BLOCKING: su terreno con
   tettoie/foglie sopra l'approach può scegliere una cella strana;
   `standableCell` mitiga ma non c'è verifica `canReach` della leg.

### Patch integratore (due passi, in quest'ordine)
- **Passo A (minimo, senza evaluator)**: generalizzare la rotta a
  portali noti dalla memoria spaziale: ogni `PORTAL` con approach su
  entrambi i lati (cancello campo, porta capanna, porte delle case
  blueprint via ancora `door`). `navigateTo` che attraversa un
  confine noto instrada via portale come oggi fa col cancello.
  `openedEntrancePos` → piccola mappa `Map<BlockPos,Long>` con
  chiusura quando libero, escludere `Blocks.IRON_DOOR` da
  `setDoorOpen`. Aggiungere `canReach` sulle leg di routine
  (cassa/banco/fornace/letto) con blacklist temporanea del target.
- **Passo B (spike separato, ricerca 01)**: `WalkNodeEvaluator`
  custom che riclassifica cancello chiuso come porta con costo 2–4
  (mai `setCanWalkOverFences(true)`), esecutore che apre/chiude
  guardando i prossimi nodi del path. Verificare firme in genSources
  1.21.1 prima di scrivere codice; test arena porta/recinto.

Accettazione: NPC entra/esce da casa blueprint con porta chiusa,
da un secondo recinto con cancello non-campo se noto, e non resta
incastrato in silenzio contro un cancello sconosciuto (fallimento
registrato + alternativa).

## 5. Costruzione: blueprint + work order

### Stato attuale
- Cantiere casa: `housePlan:4835` piano ordinato (pavimento 5×5,
  muri 3 con varco porta e finestre vetro opzionali, tetto a lastre,
  banco, fieno, torcia; ~85 assi), `chooseBuildLot:4892` (terreno
  naturale whitelist, volume sostituibile, niente block entity,
  chunk caricati, fuori dal recinto), `tickBuildRoutine:4951`
  (sessioni 6–10 blocchi, un blocco per think, consumo vero con
  rimborso se `setBlock` fallisce, attesa se entità nella cella,
  `canModifyWorld` = mobGriefing `:1008`), checkpoint persistito
  `buildLot/buildStage/buildMaterialsMissing` (`:8522`, `:8643`).
- Campo iniziale `CampManager.buildSmallCamp:1729`: piano completo
  validato prima di toccare il mondo, anti-griefing forte
  (`isArtificial:1621`, `planStructure:2020` solo aria/piante
  sostituibili), esecuzione con verifica e rollback
  (`executeCampPlan:2082`). Istantaneo e senza materiali: è la
  fondazione/pregen, non un cantiere — da dichiarare come eccezione,
  non da imitare per la crescita.
- Piccole cose `buildSmallThing:4031`/`prepareLot:4011`: sentiero
  verso il cancello, lampioni, riparazione recinto, piante — costi
  veri parziali, un blocco alla volta.

### Gap
1. **Nessun blueprint/work-order**: piano hardcoded in `housePlan`,
   progresso = solo indice `buildStage`. Niente id/versione,
   rotazione, palette bioma, lotto riservato in un registro, claim
   per cella (due costruttori sullo stesso lotto consumano entrambi
   per la stessa cella), aiutanti, riparazione/upgrade come diff.
2. **Saltate = fatte**: opzionale senza materiale (`:4960`), cella non
   posabile perché qualcuno ci ha costruito (`:4994`) e `setBlock`
   fallito (`:5004`) avanzano `buildStage` per sempre. `finishHouse:
   5022` dichiara "Casa finita!" anche con muri mancanti, finestre
   mai messe, torcia mai posata; nessuna verifica d'uso (porta,
   letto, luce). La casa non ha **porta** (solo varco `:4847`), né
   letto vero (fieno opzionale), né cassa.
3. **Lotto non riservato**: `chooseBuildLot` esclude solo il centro
   campo ±9; niente controllo su lotti di altri NPC, case già
   costruite, sentieri, orti, buffer da costruzioni del giocatore
   (il volume sostituibile protegge i blocchi, non l'adiacenza:
   può nascere attaccata a casa del giocatore).
4. **Posa a distanza**: entro 4.6 dal centro cella (`:4978`), senza
   LOS né stand; naviga verso la cella stessa (anche dentro i muri
   già alzati per banco/fieno/torcia sotto il tetto). Niente timer
   per blocco: posa istantanea al think, swing/animazione a
   posteriori; materiale non mostrato in mano.
5. **Materiali**: solo `OAK_PLANKS` contate; `buildMaterialsMissing`
   stima solo assi non opzionali (`:4875`); niente bucket per fase né
   prenotazione in cassa (altri lavori possono prendere le assi del
   cantiere); ripresa richiede ≥4 assi in tasca (`maybeStartRoutine:
   4329`) anche se la cassa è piena.
6. **Piccole cose fuori progetto**: sentiero erba→dirt_path senza
   attrezzo/materiale (`:4042`), lampione recinto+lanterna per 4
   assi (`:4053`, lanterna quasi gratis), `prepareLot` distrugge
   piante senza drop (`:4020`). Sono i "blocchi fuori blueprint"
   che l'audit deve portare a zero.
7. Anti-griefing cantiere buono ma implicito: whitelist terreno e
   `canBeReplaced` proteggono, però una cella occupata da blocco
   artificiale viene **saltata in silenzio** invece di bloccare
   l'ordine con motivo (ricerca 03 §9.3: modifica estranea si lascia
   e si segnala, non si finge fatta).

### Il nucleo nuovo: `objective/Blueprint.java`
Puro e testato, pronto per l'adapter:
- `Blueprint(id, version, sizeX/Y/Z, cells, anchors)`: celle relative
  con `stateKey`/`materialKey` stringa (adapter: registro + proprietà
  rilevanti), costo per cella (porta/letto 1 item su 2 celle = seconda
  cella costo 0), `Phase` CLEAR→FOUNDATION→SOLID→WEAK→FUNCTIONAL→
  DECORATE, `optional`, `needsSupportBelow`, `anchorRole`
  (door/bed_head/chest/bench…). Ordine canonico deterministico,
  duplicati/fuori-impronta rifiutati, `validate()` segnala fragili
  senza supporto nel progetto.
- `transform/worldPos/anchorWorld/bounds` con rotazione e mirror;
  `materials()` e `materials(phase)` (bucket); `reserve(needed,
  available)` → riservati + mancanti veri.
- `diff(origin, rot, mirror, worldSnapshot)`: fotografia
  `Map<Pos,WorldCell>` con classificazione adapter
  (AIR/REPLACEABLE_NATURAL/NATURAL_SOLID/OWN/FOREIGN_ARTIFICIAL/
  BLOCK_ENTITY/FLUID/UNKNOWN). Decisioni anti-griefing: estraneo,
  block entity, fluido, ignoto (chunk scarico) e terreno pieno fuori
  fondazione = **bloccato**, mai demolito; cella assente dalla
  fotografia = UNKNOWN, mai aria presunta. Supporto fragile
  verificato contro blueprint o mondo.
- `WorkOrder`: stato ACTIVE/PAUSED_PERMISSION/BLOCKED_MATERIAL/
  BLOCKED_FOREIGN/COMPLETE/CANCELLED con motivo sempre dichiarato;
  `syncWithDiff` auto-riparante (progresso dal mondo vero, completamento
  sulle sole obbligatorie); `nextCells(...)` assegna solo la fase
  aperta più bassa, dal basso e vicino al lavoratore (cluster),
  con claim esclusivo a scadenza 600 tick e materiale cumulativo —
  più costruttori = partizione per claim, non stesso blocco;
  `markFailed` blocca la cella dopo 3 tentativi con motivo;
  `encode()/decode()` una stringa per NBT (claim esclusi di proposito:
  al reload si ri-prenota e il diff ri-sincronizza).
- `auditOutside(...)`: posizioni posate fuori progetto (obiettivo 0;
  impalcature registrate escluse dal chiamante);
  `Bounds.overlaps(other, buffer)` per lotti esclusivi con buffer
  anti-griefing.

Limiti dichiarati: niente loader NBT/StructureTemplate (ricerca 03
§5.2: compilare da `save(CompoundTag)` è il passo successivo, mai
`placeInWorld` per cantieri); niente ruoli palette nel nucleo —
l'adapter risolve ruolo→stato per bioma/cultura e costruisce la
variante blueprint prima dell'ordine; `stateKey` deve essere
normalizzata dall'adapter (stesso formato in blueprint e fotografia,
proprietà incluse solo se contano per "fatta").

### Patch integratore (precisa, non applicata)
1. **Adapter casa**: `houseBlueprint()` costruito dalle stesse celle
   di `housePlan` con fasi (pavimento FOUNDATION, muri SOLID,
   finestre/tetto WEAK, banco FUNCTIONAL ancora `bench`, fieno/torcia
   DECORATE opzionali con supporto) **più porta vera** FUNCTIONAL
   (lower costo 1 ancora `door`, upper costo 0) nel varco attuale.
   Origine blueprint = `(x0, y-1, z0)`, dimensioni 5×5×5.
2. **Persistenza**: campo `WorkOrder buildOrder`; NBT
   `NpcBuildOrder = buildOrder.encode()`. Migrazione legacy: se c'è
   `NpcBuildLot*` senza ordine, crea l'ordine sul lotto e
   `syncWithDiff` (l'indice `buildStage` si ignora: conta il mondo).
3. **Fotografia mondo**: per ogni cella blueprint, classifica:
   chunk non caricato→UNKNOWN; block entity→BLOCK_ENTITY; fluido→
   FLUID; aria→AIR; `canBeReplaced` + pianta naturale→
   REPLACEABLE_NATURAL; whitelist terreno naturale (stessa lista
   `chooseBuildLot:4908`)→NATURAL_SOLID; stato uguale all'obiettivo o
   blocco proprio noto→OWN; `CampManager.isArtificial` (rendere
   package-private, stessa package) o altro→FOREIGN_ARTIFICIAL.
4. **Tick cantiere**: `order.setPausedPermission(!canModifyWorld)`;
   diff; `syncWithDiff`; se COMPLETE → verifica d'uso (ancora porta
   raggiungibile con `canReach`, interno non buio o torcia presente)
   poi `finishHouse`. Altrimenti `nextCells(blueprint, diff,
   blockPosition, now, uuid, quota, inventarioComeMappa)`: per la
   prima cella reclamata, stand/reach ≤4.6 **con LOS**, materiale in
   mano, timer posa 10 tick, consuma→`setBlock(state, 3)`→
   `markDone` (rimborso + `markFailed` se fallisce). Celle opzionali
   senza materiale restano per un ordine DECORATE successivo, non
   vengono saltate per sempre.
5. **Lotto riservato**: prima di `chooseBuildLot`, raccogli i bounds
   degli ordini attivi degli NPC del campo (+ impronta campo) e
   rifiuta candidati con `overlaps(bounds, 2)`; scansione artificiale
   nel buffer 2 intorno al lotto (riusa `isArtificial`) → altro lotto.
6. **Materiali**: bucket fase corrente da `materials(phase)` meno
   diff; se `BLOCKED_MATERIAL`, il motivo nomina il mancante e
   `maybeStartRoutine` instrada a cassa/raccolta/banco per quello,
   non a generiche "4 assi in tasca".
7. **Piccole cose**: sentiero/lampione/recinto come micro-blueprint
   (1–2 celle) con ordine e costo vero (sentiero: pala con usura o
   ghiaia; lanterna: costo lanterna), oppure registrate come
   manutenzione del campo con audit separato. `prepareLot` solo
   dentro lotto riservato, drop delle piante raccolti.

Accettazione: capanna da 2 NPC con materiali in cassa in <1 giorno
in gioco, primo blocco visibile entro pochi minuti dall'ordine,
reload a metà cantiere con ripresa corretta, zero blocchi fuori
blueprint all'audit, casa del giocatore a 3 blocchi intatta,
mobGriefing=false a metà = pausa immediata e ripresa, modifica del
giocatore dentro la casa lasciata stare e segnalata (non "corretta").

## Ordine di integrazione consigliato

1. Cassa: `endRoutine(level)` + chiusura garantita + lock stazione +
   tappe (sblocca la leggibilità di tutto il resto).
2. Banco una ricetta/ciclo e fornace a slot veri (stesso lock/arrivo).
3. Adapter Blueprint sulla casa esistente + lotto riservato +
   migrazione NBT (niente nuove forme finché il motore non regge).
4. Portali passo A (memoria spaziale) e porta vera nella casa
   blueprint; spike evaluator passo B separato.
5. Micro-blueprint per piccole cose; poi catalogo/palette e loader
   template NBT.

Verifiche firme da fare in genSources 1.21.1 prima di scrivere
l'adapter: `ChestBlock.getConnectedDirection/getContainer`,
slot `AbstractFurnaceBlockEntity`, `CampfireBlockEntity.placeFood`,
`DoorBlock.setOpen` su ferro. Nessuna di queste è stata verificata
in questo scope (solo ricerca 02/03 + codice attuale).
