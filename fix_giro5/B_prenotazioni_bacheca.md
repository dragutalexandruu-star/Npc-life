# Giro 5 / Scope B — Prenotazioni esclusive, task board, standing orders

Data: 2026-12-21. Agent di supporto depth2. **Nessun file condiviso
modificato, nessun push.** Scritti solo file nuovi:

- `src/main/java/it/alex/npclife/objective/ReservationBoard.java` (nuovo)
- `src/main/java/it/alex/npclife/objective/StandingOrders.java` (nuovo)
- `tools/reservations/ReservationBoardTest.java`,
  `tools/reservations/StandingOrdersTest.java`,
  `tools/reservations/run_reservations_tests.sh` (nuovi)
- questo report

Entrambi i moduli sono **puri** (zero import Minecraft, come
`ObjectiveEngine`/`SettlementAudit`/`SpatialMemory`): posizioni come
coordinate intere, tempo = gameTime in tick passato dal chiamante,
proprietari = UUID, persistenza a mappe/liste/primitivi compatibile
con `BrainCodec`/`BrainNbt`.

Riferimenti letti: `STRUTTURA_INTELLIGENZA.md` (§4.5 impegno con
prenotazioni prima di partire, §5 task board + standing orders,
§5 smart objects con capacità), `RICERCA_GENERALE.md` (§3: obiettivi/
bacheca agganciati a K e standing orders, collo di K = prossimo
edificio; tema 10: K morbida = min(cibo, letti, lavoro)),
`MEMORIA_SPAZIALE.md` (bacheca spaziale ≠ task board: la prima è
conoscenza di luoghi/rotte, la seconda è assegnazione di lavori —
non vanno fuse), `objective/SettlementAudit.java`,
`objective/ObjectiveEngine.java`, `CampRegistry.java`, parti
letto/cassa/banco/bersaglio di `NpcEntity.java` e `CampManager.java`
(quest'ultimo non contiene logica letto/cassa/banco/bisogni: è tutto
in `NpcEntity`).

---

## 1. Stato attuale (audit)

### 1.1 Letto — l'unica prenotazione vera, ma incompleta
- `CampRegistry.Camp.bedClaims` (`CampRegistry.java:71`): mappa
  persistente UUID→testa letto, capacità 2 (coppia) in
  `claimBed` (`CampRegistry.java:385-393`), salvata nel tag
  `BedClaims` (`:448-456`), ricaricata con tetto 128 (`:513-518`).
- Però `claimBed` viene chiamato **solo a notte iniziata**, dentro
  `tickSleep` (`NpcEntity.java:5359-5363`): di giorno/sera
  `assignBed` (`:5109`) sceglie il letto guardando `bedClaims` altrui
  (`bedClaimedByOther`, `:5077`) e i `bedPos` dei compagni caricati,
  ma **non prenota nulla**. Due NPC senza letto possono scegliere lo
  stesso letto libero la sera; il conflitto si scopre solo andando a
  dormire (e `claimBed` che ritorna `false` in `tickSleep` viene
  ignorato: l'NPC dorme comunque su un letto già rivendicato da 2).
- `releaseBed` (`CampRegistry.java:394`) **non ha nessun chiamante**
  in tutto `src/`: letto distrutto, NPC morto o partito lasciano il
  claim per sempre. I tombstone morti esistono già
  (`deadNpcDays`, `CampRegistry.java:106-108`) ma nessuno li collega
  ai claim.
- Giaciglio di ripiego: `findSleepSpot`/`sleepSpotClaimed`
  (`NpcEntity.java:5226-5270`) controllano solo i `sleepSpotPos` dei
  compagni **caricati e vicini**: niente registro, niente scadenza.

### 1.2 Cassa e banco — nessuna prenotazione (effetto magnete)
- `findCampChest` (`NpcEntity.java:4188`) e `findCampBench`
  (`:4250`) restituiscono a tutti la stessa cassa/banco (cache
  personale + bacheca spaziale + layout + scansione).
  `startChestRoutine`/`startBenchRoutine` (`:4304-4312`) avviano la
  routine senza chiedere a nessuno: N NPC possono partire insieme
  verso l'unica cassa, accodarsi sullo stesso stand-cell e aprire/
  chiudere il coperchio a turno (o insieme). Gli unici freni sono
  cooldown personali anti ping-pong (`chestCooldownTick`,
  `benchCooldownTick`, `:305-306`), che non coordinano tra NPC.
- La routine ha già un timeout (2400 tick, `:4306/:4311`) e un
  cleanup unico (`endRoutine`, `:4167-4173`, chiamato anche da
  `interruptRoutine` `:4152` e dal timeout in `tickRoutine` `:4354`):
  è il punto naturale dove rilasciare il lease.

### 1.3 Bersaglio di raccolta — nessuna prenotazione
- `tryStartMiningAtKnownPlace` (`NpcEntity.java:7007`, assegna
  `mineTarget` a `:7072`) e `startMining` (`:7093`, assegna a
  `:7155`) scelgono il candidato più vicino raggiungibile senza
  controllare se un compagno lo sta già minando: due taglialegna
  sullo stesso albero sono il caso normale, non l'eccezione.
  `clearMineTarget` (`:7300`) è il cleanup unico.
- Esiste una blacklist personale dei fallimenti, ma è memoria
  negativa individuale, non coordinamento.

### 1.4 Task board — esiste in embrione, statica e non persistita
- `CampNeed` + `CAMP_NEEDS` (`NpcEntity.java:6010-6051`): mappa
  **statica globale** chiave `dimensione@centro`, un incaricato per
  tipo (`legno/pietra/cibo/ferro/lana`), con `startStock`,
  timeout senza progresso (6000 tick, lana senza attrezzi 2400) e
  memoria negativa `retryAfterTick` (12000). È già, di fatto, una
  task board minima — ma: non è persistita (sopravvive solo il
  `campNeedKind` nel NBT del singolo NPC, riregistrato a `:6285+`),
  non ha quantità/priorità/stato espliciti, il motivo del blocco non
  è registrato, e la chiave statica non distingue campi con lo stesso
  centro in mondi diversi e non si pulisce mai.
- Assegnazione: `reviewCampNeeds` (`:6215`) — chi è libero, del ruolo
  adatto e non sta costruendo/minando si auto-assegna; nessuna
  idoneità comparata (distanza/skill/carico), vince chi ripassa
  prima dal think. `reviewObjectiveFocus` (`:3493`) assegna invece
  il sotto-incarico dell'obiettivo campo, ma solo se il bisogno è
  libero: due strade di assegnazione che non si parlano.
- Chiusura verificata: già corretta in spirito — il bisogno si
  chiude quando `campStock` vero raggiunge il target (`:6221-6232`).

### 1.5 Standing orders — target duplicati e divergenti
- `ObjectiveEngine.campStarterObjectives(pop)`: letti=pop,
  cibo=pop×3, legno=48, pietra=24, utensili=pop, casa=1.
- `NpcEntity.campNeedTarget` (`:6053-6062`): legno=48, pietra=24,
  **cibo=12 fisso**, ferro=6, lana=6. Il cibo è 15 per un campo da 5
  secondo gli obiettivi e 12 secondo i bisogni; per un campo da 20
  sarebbe 60 contro 12. Ferro e lana esistono solo nei bisogni,
  utensili e casa solo negli obiettivi.
- Isteresi già presente in forma grezza: il bisogno nasce solo se
  `stock < target/2` (`:6234`), si chiude a target.
- Nessuna capacità portante K, nessun "cibo per N giorni" esplicito,
  nessun deficit materiali del prossimo edificio (la costruzione usa
  `housesBuilt`/`effectiveHouseCap` e assi in inventario, non un
  piano materiali), nessun conteggio del lavoro già in volo: se il
  deficit è 10 e un NPC sta già raccogliendo, un secondo NPC vede lo
  stesso deficit intero (mitigato solo dall'unicità dell'incaricato
  per tipo, che però impedisce anche il lavoro parallelo legittimo
  su deficit grandi).

### 1.6 Audit e metriche
- `auditSettlement` (`NpcEntity.java:3379-3414`) fotografa già tutto
  ciò che serve (popolazione, adulti, letti claimed/placed, stock
  cassa+inventari via `campStock` `:6076`, case/casse/banchi da
  scansione raggio 8). `SettlementAudit.metrics()`
  (`SettlementAudit.java:15-23`) però espone solo
  beds/population/food/wood/stone/tools/house: ferro, lana, casse e
  banchi sono nel record ma non nelle metriche dell'ObjectiveEngine.

---

## 2. Gap (file/riga → cosa manca)

| # | Dove | Gap |
|---|------|-----|
| G1 | `NpcEntity.java:5109` `assignBed`, `:5362` `claimBed` | Letto scelto senza prenotazione; claim solo a notte iniziata e suo fallimento ignorato |
| G2 | `CampRegistry.java:394` `releaseBed` | Mai chiamato: claim orfani (morte/partenza/letto distrutto) eterni |
| G3 | `NpcEntity.java:4304-4312` start routine cassa/banco | Nessuno slot esclusivo: magnete + coda sullo stand-cell |
| G4 | `NpcEntity.java:7072`, `:7155` assegnazione `mineTarget` | Stesso albero/blocco minato da più NPC |
| G5 | `NpcEntity.java:6042` `CAMP_NEEDS` statico | Task board non persistita, chiave fragile, niente quantità/priorità/motivo blocco |
| G6 | `NpcEntity.java:6053` vs `ObjectiveEngine.java:105-127` | Target scorte duplicati e divergenti (cibo pop×3 vs 12) |
| G7 | — | Nessuna K = min(cibo, letti, lavoro), nessun collo→prossimo edificio |
| G8 | — | Deficit non sconta il lavoro in volo; un incaricato per tipo anche per deficit enormi |
| G9 | `SettlementAudit.java:15` `metrics()` | Ferro/lana/casse/banchi assenti dalle metriche obiettivo |
| G10 | `NpcEntity.java:5226` `findSleepSpot` | Giaciglio senza registro/scadenza (solo compagni caricati) |

---

## 3. Nuovi moduli (cosa fanno)

### 3.1 `ReservationBoard` — un'istanza per campo
- **Prenotazioni esclusive con scadenza**: `Kind {BED, CHEST, BENCH,
  TARGET, TASK, BUILD_CELL}`, chiave `ResourceKey(kind,x,y,z,detail)`,
  capacità (letto 2 = coppia, resto 1), lease di default allineati
  ai timeout esistenti (cassa/banco 2400, bersaglio 1200, task 6000,
  letto `NO_EXPIRY` = assegnazione stabile). `claim` ritorna
  `GRANTED/RENEWED/DENIED_FULL/DENIED_OWNER_LIMIT/DENIED_INVALID`.
- **Una per tipo per NPC** (letto/cassa/banco/task): prenotarne una
  nuova rilascia atomicamente la vecchia; se la nuova è piena, la
  vecchia resta (niente finestra scoperta). Bersagli e celle di
  cantiere possono essere multipli, tetto `MAX_PER_OWNER=6`,
  tetti globali 128 prenotazioni / 64 task.
- **Lease + heartbeat**: `renew` solo del proprietario (progresso
  vero); `purgeExpired(now)` chiamato da ogni operazione (scadenza
  lazy, nessun tick dedicato) e restituisce gli scaduti per log.
- **Orfani**: `releaseOrphans(Set<UUID>)` rilascia tutto (letti
  inclusi) e riapre i task — da alimentare **solo** con morti/
  partenze confermate (tombstone `deadNpcDays`), mai con "non visto
  adesso" (chunk scaricato ≠ morto).
- **Task board**: `postTask(kind, priority, quantity, source, now)`
  con dedupe per (kind, source) — ripubblicare lo stesso deficit
  aggiorna la quantità, non duplica. Stati
  `OPEN/CLAIMED/IN_PROGRESS/BLOCKED/DONE`; `claimTask` = prenotazione
  TASK esclusiva + lease, un task a testa; `reportProgress` accetta
  solo stock verificato, non decrementa mai, rinnova il lease e
  chiude a target (chiusura verificata nel mondo);
  `blockTask(reason, retryAfter)` = memoria negativa **con motivo**
  leggibile; lease scaduto senza progresso → task riaperto, niente
  incarico fantasma. `kindOnCooldown` sostituisce
  `campNeedOnCooldown`; `inFlightByKind` dà le quantità già
  assegnate; `suitability(roleFits, skill, distanza, carico)` è il
  contract-net semplificato di §5 (ruolo domina, poi skill, poi
  vicinanza, carico penalizza).
- **Persistenza**: `toMap()/fromMap(map, now)` solo primitivi
  (contratto `BrainNbt`: liste ≤256, stringhe ≤256 — siamo sotto).
  Dati sporchi/futuri: tipi/stati sconosciuti saltati o ricondotti a
  OPEN, capacità clampata 1..8, doppioni e sovra-capacità scartati,
  `done` clampato a `quantity`, lease già scaduti al reload cadono,
  task assegnati con lease scaduto tornano OPEN, letti restano.
  I task DONE non si salvano (storia, non stato).

### 3.2 `StandingOrders` — scorte-obiettivo e K
- `Config` con default = numeri attuali del campo starter: cibo
  3 giorni × 1 unità/persona/giorno (= pop×3), 1 letto a testa,
  legno 48, pietra 24, ferro 6, lana 6, utensile di pietra per
  adulto, ≥1 cassa e ≥1 banco, `openFraction=0.5`. Config sporca
  clampata.
- `evaluate(audit, config, nextBuilding, inFlight, alreadyOpen)` →
  `Deficit` ordinati per priorità (stesse priorità di
  `campStarterObjectives`: letti 90, cibo 80, legno 70, cassa/banco
  65, pietra 60, utensili 50, ferro 45, edificio 40): target,
  stock vero, `missing`, `toPost` (da pubblicare, già scontato
  dell'in-volo **una volta sola per taskKind** in ordine di
  priorità), `active` con isteresi (apre sotto metà target, chiude
  solo a target — formalizza il `stock < target/2` attuale).
  Deficit letti espresso in lana da raccogliere (×3).
- **Prossimo edificio**: `BuildingPlan(name, materials, priority)` —
  deficit = materiali piano − stock − in-volo, apre subito (il
  cantiere aspetta i materiali). Oggi non esiste una fonte piano
  materiali: l'integratore passa `null` finché il blueprint non
  fornisce il diff; l'API è già pronta.
- `publishToBoard(board, deficits, now)`: aggrega per taskKind
  (letti-lana + scorta-lana = un solo task, quantità totale,
  priorità massima), salta `costruzione` (cantiere, non raccolta),
  idempotente a ogni audit.
- `toObjectives(...)`: obiettivi `ObjectiveEngine` derivati dagli
  standing orders (sostituisce `campStarterObjectives(pop)` con
  target coerenti, ferro/lana/cassa/banco inclusi).
- `legacyCampNeedTarget(kind, pop, config)`: ponte con le chiavi
  esistenti — stessa firma d'uso di `campNeedTarget`, ma il cibo
  scala con la popolazione.
- **K**: `carryingCapacity(audit, config, workSlots)` →
  `kFood` (persone nutribili per `foodDays` giorni), `kBeds`
  (posti letto veri), `kWork` (slot forniti o adulti), `k=min(...)`,
  `foodDaysLeft`, `bottleneck`, `canGrow()/overCapacity()`,
  `nextBuildingHint()` (collo cibo→colture/deposito, letti→casa/
  letti, lavoro→banco/officina). Cibo con giorni=0 non limita.

---

## 4. Persistenza progettata (NBT/SavedData — da applicare dall'integratore)

Nessun nuovo SavedData: la bacheca vive **dentro il tag del campo**
in `CampRegistry`, esattamente come `SpatialBoard` e `BedClaims`
(compatibilità: tag assente = bacheca vuota, downgrade lo ignora).

- Nuovo tag per campo: `"ReservationBoard"` =
  `BrainNbt.toTag(board.toMap())`, scritto solo se non vuota
  (come `SpatialBoard`, `CampRegistry.java:457-459`).
- `CampRegistry.load` non conosce il gameTime corrente: caricare con
  `ReservationBoard.fromMap(BrainNbt.fromTag(tag), 0)` (nessun lease
  risulta scaduto a now=0) e lasciare che il primo uso reale chiami
  `purgeExpired(level.getGameTime())` — i lease sono in gameTime
  assoluto, che persiste col mondo, quindi la prima pulizia è
  corretta. In alternativa l'integratore può passare il gameTime
  dell'overworld se lo ha a portata in `get()`.
- Dirty: nuovo `boardChanged()` gemello di `spatialBoardChanged()`
  (`CampRegistry.java:190`); chiamarlo solo quando qualcosa è
  cambiato davvero (claim GRANTED, post/claim/progress/block task,
  release con effetto) — non a ogni think.
- Migrazione letti: in fase di transizione tenere `bedClaims` come
  fonte e scrivere anche in bacheca (dual-write in `claimBed`), poi
  invertire: `bedClaims` diventa vista derivata o sparisce in un
  giro successivo. Al primo load senza tag bacheca ma con
  `BedClaims`, seminare la bacheca dai claim esistenti
  (`board.claim(ResourceKey.bed(x,y,z), uuid, 0)` per ciascuno,
  capacità 2 già rispettata dai dati vecchi).
- Orfani: in `recordDeadNpc` (o subito dopo, dove il campo è noto)
  aggiungere `camp.reservationBoard.releaseOrphans(Set.of(id))` per
  il campo del morto; in alternativa una passata periodica lenta
  con l'insieme dei tombstone. Mai rilasciare per chunk scaricato.

---

## 5. Patch di integrazione precise (NON applicate)

Ordine consigliato: 5.1 → 5.2 → 5.3/5.4 → 5.5 → 5.6. Ogni passo è
indipendente e reversibile; i passi 5.3-5.5 cambiano comportamento
visibile e vanno provati in gioco uno alla volta.

### 5.1 CampRegistry: campo bacheca + tag (tocca solo CampRegistry)
```java
// in Camp, dopo spatialBoard (CampRegistry.java:77)
public it.alex.npclife.objective.ReservationBoard reservationBoard =
        new it.alex.npclife.objective.ReservationBoard();

// accanto a spatialBoardChanged() (:190)
public void boardChanged() { setDirty(); }

// in save(), dopo SpatialBoard (:457-459)
if (camp.reservationBoard.reservationCount() > 0
        || camp.reservationBoard.taskCount() > 0) {
    c.put("ReservationBoard", BrainNbt.toTag(camp.reservationBoard.toMap()));
}

// in load(), dopo SpatialBoard (:508-512)
if (c.contains("ReservationBoard", Tag.TAG_COMPOUND)) {
    camp.reservationBoard = it.alex.npclife.objective.ReservationBoard.fromMap(
            BrainNbt.fromTag(c.getCompound("ReservationBoard")), 0L);
} else {
    // Semina dai BedClaims vecchi (dopo il blocco claims :513-518)
    camp.bedClaims.forEach((uuid, head) -> camp.reservationBoard.claim(
            it.alex.npclife.objective.ReservationBoard.ResourceKey.bed(
                    head.getX(), head.getY(), head.getZ()), uuid, 0L));
}
```
Nota: nel merge doppioni (`:537-541`) copiare anche la bacheca non
vuota, come già si fa per `spatialBoard`.

### 5.2 NpcEntity: accesso alla bacheca del proprio campo
```java
private it.alex.npclife.objective.ReservationBoard board(ServerLevel level) {
    CampRegistry.Camp camp = homeCamp(level); // helper esistente
    return camp == null ? null : camp.reservationBoard;
}
```
Tutti i punti sotto: se `board == null` (nessun campo registrato)
comportarsi come oggi (nessuna prenotazione, nessun blocco).

### 5.3 Cassa/banco: slot esclusivo prima di partire (G3)
```java
// startChestRoutine (NpcEntity.java:4304) / startBenchRoutine (:4309)
private boolean startChestRoutine(ServerLevel level, long now) {
    BlockPos chest = findCampChest(level);
    if (chest == null) return false;
    var board = board(level);
    if (board != null && board.claim(
            ReservationBoard.ResourceKey.chest(
                    chest.getX(), chest.getY(), chest.getZ()),
            this.getUUID(), now) == ReservationBoard.ClaimResult.DENIED_FULL) {
        chestCooldownTick = now + 200 + this.random.nextInt(200); // riprova dopo
        return false;
    }
    if (board != null) CampRegistry.get(level).boardChanged();
    return startRoutine(level, ROUTINE_CHEST, chest, now, 2400);
}
```
Rilascio nel cleanup unico `endRoutine` (`:4167`), **prima** di
azzerare `routinePhase/routineTarget`:
```java
// serve il level: endRoutine() oggi non lo riceve; passare
// (ServerLevel) this.level() se instanceof, oppure aggiungere un
// parametro. interruptRoutine e tickRoutine lo hanno già.
if (routineTarget != null && (routinePhase == ROUTINE_CHEST
        || routinePhase == ROUTINE_BENCH)) {
    var board = board(level);
    if (board != null) {
        var key = routinePhase == ROUTINE_CHEST
                ? ReservationBoard.ResourceKey.chest(routineTarget.getX(),
                        routineTarget.getY(), routineTarget.getZ())
                : ReservationBoard.ResourceKey.bench(routineTarget.getX(),
                        routineTarget.getY(), routineTarget.getZ());
        if (board.release(key, this.getUUID())) {
            CampRegistry.get(level).boardChanged();
        }
    }
}
```
Effetto collaterale voluto: chi trova la cassa occupata fa altro e
riprova tra ~10-20s invece di accodarsi. Se in futuro ci saranno più
casse/banchi, `findCampChest/Bench` dovranno restituire candidati
ordinati e si prenota il primo libero (oggi: una cassa, uno slot).

### 5.4 Bersaglio: claim sul candidato scelto (G4)
Nei due loop candidato (`tryStartMiningAtKnownPlace` prima di
`mineTarget = cand.immutable()` a `:7072`; `startMining` a `:7155`),
dopo la validazione path e prima dell'assegnazione:
```java
var board = board(level);
if (board != null && board.claim(
        ReservationBoard.ResourceKey.target(cand.getX(), cand.getY(),
                cand.getZ(), kind), this.getUUID(), now)
        == ReservationBoard.ClaimResult.DENIED_FULL) {
    continue; // albero/blocco già di un compagno: prossimo candidato
}
```
Rilascio in `clearMineTarget` (`:7300`) e heartbeat in `tickMining`
quando il progresso avanza (`board.renew(key, uuid, now, 1200)` ogni
~200 tick attivi). Catena sullo stesso albero (`mineTarget = above`
a `:7287`): claim del nuovo blocco, release del vecchio.
Attenzione: il tetto `MAX_PER_OWNER=6` conta anche letto+task+slot:
un minatore con letto e task tiene al massimo ~3 bersagli — voluto.

### 5.5 Letto: prenotare alla scelta, non alla notte (G1, G2, G10)
- In `assignBed` (`:5109`), ogni volta che un candidato supera
  `bedClaimedByOther`, fare subito
  `board.claim(ResourceKey.bed(head…), uuid, now)`: GRANTED/RENEWED
  → `bedPos = head`; DENIED_FULL → candidato scartato, si continua
  la scansione. Così la sera il letto è già suo e `tickSleep`
  (`:5362`) non deve più rivendicare nulla (il `claimBed` lì diventa
  un RENEWED innocuo finché dura la transizione dual-write).
- Coppia: capacità 2 copre già la condivisione; il controllo
  partner/genitore in `bedClaimedByOther` (`:5077`) può restare come
  preferenza (scegliere il letto del partner), non più come permesso.
- Letto distrutto/preso (ramo `:5126-5133`): aggiungere
  `board.release(ResourceKey.bed(bedPos…), uuid)` + `boardChanged()`.
- `placeBedIfPossible` (`:5183` circa): dopo aver piazzato, claim
  immediato del nuovo letto.
- Giaciglio: `findSleepSpot` prenota
  `ResourceKey.target(pos…, "sleep")` con lease ~12000 (mezza
  notte) e `sleepSpotClaimed` diventa `board.freeSlots(key, now)==0`
  — copre anche compagni non caricati.
- Morte/partenza: vedi §4 orfani. Questo chiude G2: `releaseBed`
  smette di essere codice morto perché il rilascio avviene davvero.

### 5.6 Task board + standing orders al posto di CAMP_NEEDS (G5-G9)
Mappatura CampNeed → Task: `assignee→assignee`,
`sinceTick→createdTick/lastProgressTick`, `startStock→doneVerified`
base, `retryAfterTick→BLOCKED+retryAfterTick` (ora con motivo),
timeout senza progresso → lease task (6000) + `blockTask` esplicito
quando si dichiara impossibile (lana senza cesoie/ferro: motivo
"lana senza pecore ne' ferro per le cesoie", retry +12000, come
oggi a `:6255-6275`).

```java
// reviewObjectiveFocus (NpcEntity.java:3493): obiettivi dagli
// standing orders + pubblicazione deficit in bacheca
var audit = auditSettlement(level);
var board = board(level);
var deficits = StandingOrders.evaluate(audit, StandingOrders.Config.defaults(),
        null /* BuildingPlan quando esisterà il diff blueprint */,
        board == null ? Map.of() : board.inFlightByKind(now),
        standingOpenMetrics); // Set<String> transiente per NPC/campo
standingOpenMetrics = StandingOrders.openMetrics(deficits);
if (board != null) {
    StandingOrders.publishToBoard(board, deficits, now);
    CampRegistry.get(level).boardChanged();
}
var objectives = StandingOrders.toObjectives(audit,
        StandingOrders.Config.defaults(), null).stream()
        .filter(o -> o.requirements().stream().noneMatch(r ->
                board != null && board.kindOnCooldown(r.taskKind(), now)))
        .toList();
```
- `SettlementAudit.metrics()` (`SettlementAudit.java:15`): aggiungere
  `"ferro", (double) iron, "lana", (double) wool, "cassa",
  (double) chests, "banco", (double) benches` (Map.of ha tetto 10
  coppie: passare a `Map.ofEntries`).
- Assegnazione: in `reviewCampNeeds` (`:6215`) sostituire la scansione
  dei `kinds` con `board.openTasks(now)`: prendere il primo task per
  cui `campNeedRoleFits(kind)` e `board.claimTask(id, uuid, now)`;
  in alternativa valutare tutti i candidati liberi con
  `ReservationBoard.suitability(...)` (serve un punto di coordinamento
  per campo: oggi ogni NPC decide per sé — la versione "chi arriva
  primo ma solo se adatto" è già un miglioramento, l'asta vera è un
  passo successivo).
- Esecuzione: `tickCampNeed` (`:6157`) resta com'è; cambia solo la
  verifica "incarico ancora mio": `board.taskOf(uuid, now)` invece di
  `campNeeds().get(campNeedKind)`. A deposito avvenuto/stock cresciuto:
  `board.reportProgress(taskId, uuid, campStock(level, kind), now)`.
- `campNeedTarget` (`:6053`) → delega a
  `StandingOrders.legacyCampNeedTarget(kind, audit.population(), cfg)`
  (serve la popolazione: passarla o leggerla da `campNpcs`).
- K: solo consultiva in questo giro — mostrarla in `/npc debug camp`
  (`StandingOrders.summary(...)` + `board.summary(now)`) e usarla
  come cancello per nascite/immigrazione quando quei sistemi la
  chiederanno (`capacity.canGrow()`), senza bloccare nulla adesso.
- Rimozione `CAMP_NEEDS`/`CampNeed` solo dopo che 5.6 gira in gioco:
  finché entrambi esistono, la bacheca è la fonte e `campNeedKind`
  nel NBT dell'NPC resta il checkpoint personale (al reload:
  `board.taskOf(uuid)` o ri-claim del task del suo kind).

---

## 6. Test locali ed esito

```
bash tools/reservations/run_reservations_tests.sh
ReservationBoardTest OK (70 controlli)
StandingOrdersTest OK (34 controlli)
```
Compilazione `javac` JDK 21 (`.tools/jdk-21.0.13.1+2`, stesso pattern
di `tools/spatial/run_spatial_tests.sh`) di: `SettlementAudit`,
`ObjectiveEngine`, `ReservationBoard`, `StandingOrders` + i due test,
esecuzione con `-ea`. **104 controlli, tutti verdi.**

Copertura: esclusività cassa + scadenza lease + riassegnazione;
spostamento atomico banco (nuovo pieno ⇒ vecchio conservato); letto
capacità 2, terzo escluso, mai scaduto; stesso albero negato, altro
albero parallelo, heartbeat solo proprietario, rilascio idempotente;
tetto per proprietario; orfani confermati; dedupe task standing;
priorità; un task a testa; in-volo per tipo; progresso verificato
non decrescente e solo del titolare; chiusura a target; bloccato
con motivo + cooldown + retry; lease task scaduto riaperto;
idoneità (ruolo domina); round-trip persistenza; reload tardivo
(letti restano, lease cadono, task riaperti); dati sporchi/futuri
saltati e clampati; target standing (letti a testa, cibo a giorni,
lana ×3); ponte legacy con cibo scalato; isteresi apertura/chiusura;
in-volo sottratto una volta sola tra letti e scorta lana; materiali
prossimo edificio; pubblicazione aggregata e idempotente; focus
ObjectiveEngine dai nuovi obiettivi; K con collo cibo/letti/lavoro,
crescita libera, sopra K, hint edificio; config clampata; audit
nullo.

Non testato (fuori scope, richiede integrazione): comportamento in
gioco, NBT reale via `BrainNbt` (il contratto a primitivi è lo stesso
già usato da `SpatialMemory`, ma il round-trip NBT va verificato
dall'integratore con un avvio headless + riavvio), performance con
molti NPC (le liste sono corte e le query stanno ai confini
decisionali esistenti: think ~600 tick, start routine, scelta
bersaglio — nessun nuovo lavoro per tick).

---

## 7. Decisioni e rischi per l'integratore

1. **Una cassa, uno slot**: con la cassa unica attuale, l'esclusività
   significa che gli altri NPC rimandano il deposito di ~10-20s.
   È il comportamento voluto (niente coda visibile), ma se in gioco
   sembrerà "non depositano mai", la cura è capacità cassa 2 o più
   casse — non togliere la prenotazione.
2. **Letto senza scadenza** è un'assegnazione, non un lease: la
   pulizia dipende tutta da `releaseOrphans` con morti confermati e
   dal release su letto distrutto (§5.5). Senza quei due agganci si
   ricrea G2 in forma nuova.
3. **Doppia fonte letti** durante la transizione (`bedClaims` +
   bacheca): decidere esplicitamente quando `bedClaims` sparisce,
   altrimenti le due mappe divergono in silenzio.
4. **Quantità task vs stock assoluto**: `reportProgress` riceve lo
   stock totale del campo, mentre `quantity` pubblicata è il deficit
   (`toPost`). Nel test le due scale coincidono perché si parte da
   zero; in integrazione o si pubblica `quantity = target` (stock
   assoluto da raggiungere, come il vecchio `campNeedTarget`) o si
   riporta `progresso = stock - stockAllaPubblicazione`. Consigliata
   la prima: `publishToBoard` con quantità = `d.target()` per gli
   ordini di stock, tenendo `toPost` solo come soglia "vale la pena
   aprire il task". Da decidere prima di collegare `reportProgress`.
5. **K consultiva**: non usarla subito come cancello rigido per
   nascite/immigrazione; prima osservarla in debug su campi veri
   (kBeds conta le teste piazzate: con coppie che condividono è un
   minimo prudente, potrebbe sottostimare).
6. **Idoneità/asta**: `suitability` è pronta ma l'assegnazione
   attuale è per-NPC; l'asta vera richiede un coordinatore per campo
   (tick lento in CampManager) — passo successivo, non in questo giro.
