# B — Mappa integrazione NPC leader (sola lettura, giro 6)

Base: `src/main/java/it/alex/npclife/`. Righe circa, verificate sul codice attuale
(`NpcEntity.java` 8871 righe). **Oggi non esiste un leader di campo**: l'unico "leader"
è `caravanLeader` (`NpcEntity:187,601`, capo gruppo commercio, da non riusare).
La via a minor rischio: elezione/assegnazioni in `CampRegistry.Camp` (persistite) +
routine e assegnazione dentro `NpcEntity` (accesso ai campi privati dei compagni),
riusando `CampNeed`/`reviewCampNeeds` come esecutore. Niente nuovo sistema parallelo.

## 1) Scegliere/riconoscere il leader per campo

**Chi sono i residenti.** Non esiste una lista residenti nel registro: la verità è
`home` su ogni NPC (= centro campo: `CampManager.spawnCampNpcs:2248` fa
`npc.setHome(center)`, `setJob(JOBS[i%4])`, `ensureIdentity()`; fondatori 4–6 da
config `campMinNpcs/campMaxNpcs`). Per enumerarli: `NpcEntity.campNpcs(level, radius)`
(`:8040`, AABB su `home` — include passanti/altri campi) **filtrando**
`other.home != null && other.home.distSqr(home) <= 16`, pattern già usato in
`auditSettlement:3383`, `reviewRole:5849`, `campStock:6138`. Aggiungere esclusioni:
`!isAlive()`, `family.stage().isMinor()`, `migrating`, `isCaravanTravelling()`
(pubblici `:589,:592`). Campo registrato: `homeCamp(level)` (`:1305`,
`CampRegistry.get(level).campNear(home, 2)`); se `null` (NPC da comando/uovo,
`home` auto-assegnata in `tick:3206`) il leader non si applica: no-op.

**Dati per il punteggio** (tutti leggibili da dentro `NpcEntity` anche sugli altri,
stessa classe; da fuori solo i getter indicati):

| Dato | Dove |
|---|---|
| Età/fase | `family.ageDays`, `family.stage()` (`family/FamilyData.java`, `LifeStage`: `isMinor/isChild`, ELDER `canWork=true`); fuori: `familyData()` `:789` |
| Tratti | `family.intelligence/creativity/creativeGenius` (0–100, assegnati `initAdultIfNeeded:915` / nascita), `family.dominantInterest()` |
| Esperienza vera | `metrics` pubblico (`:381`, `objective/ActionMetrics`: `total()`, `summary()`; persistito NBT `:8491`), `housesBuilt/buildsDone` privati `:142,146` (nessun getter), `brain.memory().skillLevel/preferenceFor` (`brain` privato `:195`, `NpcBrainComponent` package-private) |
| Reputazione/sociale | `affinity.get(uuid)` (`:194`, fuori `affinityData():790`; fondatori partono a +30, `CampManager:2265`), `economyData.entrepreneurTrait/personalReputation` (fuori `getEconomyData():837`) |
| Ruolo | `job` (`getJob():585`, `jobName():3536`), `role` specializzazione `:341` via `effectiveRole():5800` (privato) |

Attenzione: `ticksAlive` (`:408`) **non è persistito** → non è anzianità tra reload;
usare `ageDays`. `ActionMetrics` conta azioni, non successi/fallimenti per tipo:
va bene come esperienza grezza (log-scala), i fallimenti veri stanno in
`brain.recordOutcome` (preferenze/skill, nessun contatore aggregato esposto).

**Elezione consigliata:** lazy al primo think utile (copre campi vecchi, spawn
manuale, pre-generati) invece che in `spawnCampNpcs` (che non riceve l'oggetto
`Camp`): se `camp.leaderUuid == null` o leader morto/invalido → punteggio
deterministico su residenti eleggibili (adulti/anziani): età + intelligence +
log(`metrics.total()`) + affinità media ricevuta + bonus ruolo
`custode/mercante/guardia` + tie-break UUID. Vice = secondo. **Isteresi:** non
rieleggere a ogni review (flip-flop): solo vacanza/morte/migrazione, o sfida con
margine grosso a cadenza giornaliera. Riconoscimento: confronto
`camp.leaderUuid.equals(getUUID())` (fonte unica nel registro); **non** scrivere
`role="leader"` — romperebbe `reviewRole:5842` (assegna solo se vuoto),
`tickRoleWork:5900`, `campNeedRoleFits:6155`. Targhetta oggi solo nome
(`refreshNameplate:8061`, `label=""` forzato `:8064`): riconoscibilità via dialogo
(`jobLabel:8143`, `greetNearbyPlayer:8335`, `interactAt:8466`) ed eventuale label.

## 2) Routine leader visibile senza rompere le fasce

**Cascata attuale** (`tick():3181`, think ogni `lodNearThinkTicks=10` /
`lodFarThinkTicks=100`, cap 400 pre-scoperta): notte `:3286` (combattimento →
fame critica → `interruptRoutine(NIGHT)` → pattuglia/sonno) → sera `:3302`
(routine in corso → deposito → `assignBed` → rientro) → bambini/teen `:3335` →
famiglia `:3342` → `tickCombat:3354` → `tryEat:3359` → recovery vitalità `:3366`
→ `tickDayWork:3368`. Dentro `tickDayWork:3819`: `reviewRole` →
`reviewObjectiveFocus` → rissa → **routine in corso** → mining in corso → cottura
→ `maybeStartRoutine:3831` → `tickCampNeed:3833` → caccia/raccolta →
`tickRoleWork:3840` → lavoro del mestiere. Quindi mangiare/dormire/difendersi
sono **già sopra** qualsiasi cosa messa in `tickDayWork`: il leader non va
protetto a mano, basta non agganciarlo prima nella cascata.

**Fasce:** `PriorityScale` (package-private, 1 pericolo … 6 progetto, 7 ruolo,
8 cassa/banco, 9 sociale, 10 riposo) specchiata da `objective/Commitment.Band`
(arbitro nel brain, `NpcBrainComponent.decide/bandFor:139`; la cascata resta
esecutrice). `currentPriority():4146` + `interruptRoutine():4161`: una routine si
interrompe solo per fascia strettamente superiore.

**Aggancio:** nuova fase `ROUTINE_LEADER` accanto a `ROUTINE_CHEST/BENCH/BUILD/COOK`
(`:296–306`, campi `routinePhase/routineTarget/routineStandPos/routineUntilTick/
routineWorkUntilTick:301–306`), avviata con `startRoutine(level, phase, target,
now, timeout)` (`:4192`, calcola `findStandPos`) da `tickDayWork` dopo
`maybeStartRoutine` e prima/dopo `tickCampNeed`, solo se
`routinePhase==ROUTINE_NONE && mineTarget==null` (stessa guardia di
`maybeStartRoutine:4346`) e con cooldown proprio (es. mattina + metà giornata,
`scaledInterval:770` per il ritmo pre-scoperta). Mappare in `currentPriority`
a `SUPPLY(8)` (ispezione) — così notte/famiglia/pericolo la interrompono e lei
non interrompe progetto (6) né lavoro altrui; **aggiungere il `case` in
`tickRoutine:4382`** (default = `endRoutine()`, fallimento silenzioso) e il
timeout in `:4374`. Sotto-passi in un campo transiente `leaderStep` +
`leaderTargetUuid`: cassa → letti → cantiere → cittadino/i → assegna e chiudi.
Movimento/posa con gli helper esistenti: `navigateTo:1791`,
`navigateToEntity:1901`, `lookAtEntity:550`, `faceToward:565`,
`setAnimAction(ANIM_WORK/ANIM_WAVE, tick):529`, `stopNavigation:1970`.

**Ispezioni con pezzi esistenti:**
- *Cassa:* `findCampChest(level):4205` (cache → layout `home+(0,0,-5)` → scansione;
  throttle `nextChestScanTick`, può dare `null` in throttle se cache invalida).
  `startChestRoutine:4321` prenota su `ReservationBoard` e `tickChestRoutine:4393`
  apre il coperchio ma poi fa `doChestTransfers` (deposita/ritira: effetto
  collaterale). Per ispezione pura: `ROUTINE_LEADER` verso la cassa, replica
  apertura coperchio (`level.blockEvent(pos, Blocks.CHEST, 1, 1)` + suono,
  `:4413`) **senza** trasferimenti e possibilmente senza claim (il claim cassa è
  capacità 1: bloccherebbe il custode); lettura stock via `campStock(level,kind):6119`
  / `auditSettlement`.
- *Letti:* `auditSettlement:3381` conta `bedsPlaced` (scan ±8) e `bedsClaimed`
  (da `bedPos` residenti); claim persistiti `camp.bedClaims`. **Non** usare
  `assignBed:5134` per ispezionare: assegna/posa il letto di chi lo chiama.
  Leggere `other.bedPos` / `bedPosition():3817`; meta visiva layout capanna
  `home.offset(±1,0,-5)`.
- *Cantiere:* campi del costruttore `buildLot/buildStage/buildMaterialsMissing/
  housesBuilt` (`:329–331`, privati, ok stessa classe); `housePlan():4860` è del
  singolo builder (dipende dal suo `buildLot`). `objective/Blueprint` **non è
  collegato** a `NpcEntity`. Il leader va a `buildLot` (stand a lato), guarda,
  legge stage/materiali mancanti.
- *Cittadini:* residenti filtrati come sopra; va dal cittadino
  (`navigateToEntity`), lo guarda, ordine breve (sez. 6), assegna (sez. 3).
- *Emergenza lavora:* se deficit critico (sez. 3) e nessun residente eleggibile
  libero, il leader si auto-assegna con lo stesso percorso degli altri
  (`campNeedKind` proprio → `tickCampNeed` esegue): niente ramo speciale.

Costo: `auditSettlement` scansiona 17×17×6 blocchi + `campStock` per tipo;
`reviewObjectiveFocus` lo fa già ogni 600 tick per NPC. Review leader a cadenza
≥600–1200 tick, **un solo audit riusato** per tutti i sotto-passi, mai per passo.

## 3) Assegnazione del leader → `reviewObjectiveFocus/objectiveFocusId`

**Oggi si auto-assegnano in tre punti:** (a) `reviewObjectiveFocus:3495` ogni
600 tick: `auditSettlement` → `ObjectiveEngine.campStarterObjectives(pop)`
(letti90/cibo80/legno70/pietra60/utensili50/casa40) filtrati per
`campNeedOnCooldown/campNeedTakenByOther` → `chooseFocus(..., objectiveFocusId,
isteresi 15)` → scrive `objectiveFocusId/objectiveTask:3517`; se libero e task
≠ `costruzione` crea `CampNeed(this)` e `campNeedKind=task:3520`.
(b) `reviewCampNeeds:6261` (via `tickCampNeed:6200`, ogni 600–900 tick): chiude
a stock≥target, fallisce a timeout senza crescita stock
(`CAMP_NEED_TIMEOUT_TICKS=6000`, lana senza cesoie 2400, retry cooldown 12000),
auto-assegna se libero+ruolo adatto+nessuna routine/mining/`buildLot`.
(c) sera: lana se senza letto `:3323`. Esecuzione: `tickCampNeed` per i soli
kind `legno/pietra/cibo/ferro/lana`; target da
`StandingOrders.legacyCampNeedTarget:338` via `campNeedTarget:6094`.

**Bisogni campo più ricchi già pronti:** `StandingOrders.evaluate(audit,
Config.defaults(), nextBuilding, inFlight, alreadyOpen):159` → `Deficit(metric,
taskKind, priority, target, current, missing, toPost, active, label)` inclusi
cassa/banco/ferro/lana/utensili/casa che gli starter non hanno;
`publishToBoard(board, deficits, now):394` e `ReservationBoard.postTask/
claimTask/reportProgress/blockTask/suitability:339,369,429,450,391` esistono ma
**la task-board non è collegata** in `NpcEntity` (solo claim cassa/banco
`:4324,4333` + release in `endRoutine:4176`). Scelta consigliata giro 6:
`StandingOrders.evaluate` per decidere, `CampNeed` per eseguire (minimo
rischio); board completa = secondo passo (claim/report/block da cablare in
`tickCampNeed` + persistenza da decidere).

**Come assegna il leader (scrittura atomica su entrambi i lati):**
1. `campNeeds().put(kind, new CampNeed(assigneeUuid, now))` — mappa statica
   `CAMP_NEEDS` chiave `dimensione@home` (`:6073,6085`), `CampNeed{assignee,
   sinceTick, startStock, retryAfterTick}` `:6035`.
2. `assignee.campNeedKind = kind` + `assignee.objectiveFocusId/objectiveTask`
   coerenti (mappa kind→obiettivo: `lana→camp_beds`, `cibo→camp_food`,
   `legno→camp_wood`, `pietra→camp_stone` (ambigua con `camp_tools`),
   `ferro→` nessun obiettivo starter: usare id `standing_ferro` da
   `StandingOrders.toObjectives:295` o lasciare obiettivo invariato).
3. Scelta esecutore: eleggibile (adulto, non migrante/carovana), libero
   (`campNeedKind` vuoto; routine/mining in corso = si accoda da solo, perché
   `tickCampNeed` gira dopo routine/mining in `tickDayWork`), ruolo adatto —
   `campNeedRoleFits(kind):6155` è sul `this`: serve overload
   `campNeedRoleFits(NpcEntity, kind)` o replicare su `other.effectiveRole()`
   (privato ma stessa classe). Punteggio pronto:
   `ReservationBoard.suitability(roleFits, skill01, distanza, carico)`.

**Trappola principale:** al prossimo `reviewObjectiveFocus` (≤600 tick)
l'assegnatario **riscrive** `objectiveFocusId/objectiveTask` dal proprio audit
(il `campNeedKind` resta, perché la creazione bisogno richiede campo vuoto, ma
obiettivo ed esecutore divergono — il debug li mostra già separati). Serve un
guardiano: flag/deadline `leaderAssignedUntilTick` sull'assegnatario controllato
in `reviewObjectiveFocus` (salta la riscrittura finché l'incarico leader è vivo)
oppure il leader ri-asserisce a ogni review. Idem `reviewCampNeeds`: se
`assignee.campNeedKind` non combacia col kind, l'entry è "stale" e viene rimossa
(`:6288`) — i due lati vanno sempre scritti insieme.

**Completamento/fallimento/riassegnazione:** già in `reviewCampNeeds` (chiusura
a stock raggiunto, timeout, memoria negativa, `brain.recordOutcome`).
Limiti da gestire nel leader: l'annuncio di chiusura parte solo se chi reviewa
è l'assegnatario (`:6271`) → il leader annuncia lui; dopo il fallimento
`assignee=null, retryAfterTick=now+12000` e `campNeedTakenByOther:6066` resta
`true` anche con assignee null finché l'entry non scade/viene rimossa
(`:6283`) → il leader riassegna **dopo** il cooldown o azzerando l'entry, a un
residente diverso (registrare `lastFailedUuid` nell'assegnazione, sez. 4);
i bisogni "nascono" solo sotto metà target (`:6279`): se il leader assegna
prima (deficit StandingOrders), deve creare lui l'entry bypassando quella soglia.
*Cantiere:* `costruzione` è esclusa da `CampNeed` (`:3521`) e
`maybeStartRoutine:4352` avvia il build solo per `job=costruttore` con assi e
`buildLot/chooseBuildLot:4917`: il leader può impostare
`objectiveFocusId=camp_house, objectiveTask=costruzione` sul costruttore e
annunciarlo, ma l'esecuzione resta gated da job/assi/`nextBuildSessionTick`;
assegnare costruzione a un non-costruttore oggi non produce lavoro.

## 4) Persistenza

**`CampRegistry` (SavedData `npclife_camps`, overworld):**
`get(level):212`, `Camp` `:51` con campi pubblici (`center, discovered, forced,
pregenerated, createdGameTime, lastDiscoveredGameTime, culture, gatePos,
bedClaims, spatialBoard`), `save:425` / `load:482` con tag per campo nel
compound `Camps[]`, compatibilità "tag assente = default" ovunque, merge
doppioni per centro in load (`:532` circa), tombstone morti `deadNpcDays` +
`recordDeadNpc/isDeadNpc:217,229`. Mutazioni: metodi che fanno `setDirty()`
(`claimBed:385`, `cultureChanged:187`, `spatialBoardChanged:190`) — scrivere i
campi pubblici a mano senza `setDirty()` = non salvato.

**Dove mettere cosa (consigliato):** in `Camp`: `leaderUuid`, `viceUuid`,
`leaderName/viceName` (cache per debug/dialogo a leader scaricato),
`leaderSinceTick`; assegnazioni come lista/mappa nel `Camp` che specchia
`CampNeed` (`kind, assigneeUuid, objectiveId, assignedTick, startStock,
retryAfterTick, lastFailedUuid, assignedByUuid`), salvata come `BedClaims`
(ListTag di compound con `putUUID`, cap in load ~128, whitelist kind).
Setter nel registry (`setLeader(camp, uuid, name)` ecc.) con `setDirty()`.
In `save`: `c.putUUID("Leader", ...)` solo se non-null; in `load`:
`c.hasUUID("Leader")`; nel merge doppioni: primo non-null vince (come
`gatePos/culture`). Mondi vecchi: tag assenti → elezione lazy. Downgrade: tag
ignoti ignorati.

**NBT NPC** (`addAdditionalSaveData:8485` / `readAdditionalSaveData:8585`):
già persistiti `NpcObjective/NpcObjectiveTask:8506`, `NpcCampNeed:8555`
(whitelist 5 kind in load `:8678`, altri azzerati), `NpcRole`, metriche, letto,
cantiere, `NpcFamily`, `HomeX/Y/Z`. Quindi l'incarico dell'assegnatario
sopravvive già al reload e `reviewCampNeeds:6338` lo ri-registra in
`CAMP_NEEDS`. Ma: `CAMP_NEEDS`/`BOARDS` sono **statiche in memoria, non
persistite** (e non azzerate a stop server: chiave dimensione+coordinate,
rischio leak tra mondi in singleplayer — preesistente). Assegnare a un NPC
scaricato è possibile solo dal registro (il suo NBT non è scrivibile finché non
carica): l'assegnazione nel `Camp` è la fonte che si applica quando il residente
riappare; il mirror su NPC (`campNeedKind/objective*`, più eventuale
`NpcLeaderAssignedUntil`) è cache esecutiva. Leader/vice **solo** nel registro
(niente boolean sull'NPC: divergerebbe).

**Successione:** hook in `die():8729` (già: `recordDeadNpc`, `endRoutine`,
pulizia famiglia/economia; **non** rilascia `bedClaims` né entry `CAMP_NEEDS` —
la stale-detection di `reviewCampNeeds` copre la seconda) + controllo lazy di
vacanza nella review leader. `findNpc(level,id):8045` usa `level.getEntity(id)`:
`null` = scaricato **o** morto → distinguere con `registry.isDeadNpc(uuid)`;
mai deporre un leader solo perché il chunk è scaricato (grace/vice facente
funzione). Vice promosso se leader morto/migrato; carovana/sonno = vice agisce
temporaneamente, nessuna successione permanente. Deadline leader: non usare
tick assoluti che "maturano" a chunk scaricato (il timeout `CampNeed` esistente
ha già questo difetto al rientro); ribasare `sinceTick` alla prima review dopo
reload o usare logica a tempo vissuto come `Commitment.advanceLived`.

## 5) Debug `/npc debug camp`

`NpcLifeMod:129–162`, permesso 2 o owner singleplayer. Formato attuale:
```
QA campi=N | centro=x, y, z gate=... lettiClaim=N bacheca[...]
QA audit pop=.. adulti=.. letti=claim/piazzati cibo=.. legno=.. ... (SettlementAudit.summary:24, solo primo NPC entro 64)
QA npc=Nome pos=.. obiettivo=.. incarico=.. esecutore=.. ruolo=.. surplus=si/no letto=.. posa=.. tick=.. vitalita=.. azioni=rotti=.. piazzati=.. depositati=.. memoria[...]
```
Punti di innesto: nel loop campi (`:137–142`) aggiungere
`leader=<nome|uuid-corto> vice=<...>` leggendo `camp.leaderUuid` + nome cache
(il leader può non essere tra gli NPC entro 64 dal sorgente: `level.getEntity(uuid)`
se caricato, altrimenti nome cache/uuid). Nella riga NPC (`:149–159`) aggiungere
`leader=si/vice` e `assegnatoDa=leader` — servono getter pubblici nuovi su
`NpcEntity` (es. `leaderSummary(level)` / `isCampLeader()`, `leaderAssignedKind()`):
da `NpcLifeMod` non sono raggiungibili `effectiveRole/campNeeds/board/
announceNearby` (privati) né `PriorityScale` (package-private, stesso package
ok) — `metrics/objectiveFocusId/objectiveTask/campNeedKind/jobName/bedPosition/
auditSettlement/chestSurplusNow/vitalitySummary` sono già pubblici. Volendo,
`ReservationBoard.summary(now):507` esiste ma `board()` è privata: esporre via
getter se si vuole la bacheca nel debug.

## 6) Ordini brevi chat/dialogo

Meccanismo unico: `announceNearby(level, msg, radius):8154` → `sendSystemMessage`
ai **player** nel raggio (gli NPC non "sentono": l'effetto dell'ordine è la
scrittura diretta dei campi, la chat è solo visibilità). **Nessun cooldown
interno**: lo mettono i chiamanti — saluto `greetNearbyPlayer:8324` max ogni
6000 tick, player entro 6 blocchi con LOS, solo se non `far`, chiamato in
`tick:3222`; annunci bisogno campo solo a eventi (assegnazione `:6335`,
chiusura `:6273`, fallimento `:6320`, raggio 32, con `ANIM_WAVE`); dialogo
click destro `interactAt:8365` senza cooldown (ramo adulto `:8462`).
Per gli ordini leader: campo `lastLeaderOrderTick` (leader o campo), annuncio
**solo quando l'assegnazione cambia** (mai a ogni review da 600 tick), raggio
32, formato coerente `"<Nome> Marco, ci serve legno: vai tu."` + `ANIM_WAVE` +
sguardo al cittadino; a campo lontano/pre-scoperta nessun player nel raggio =
silenzio automatico, corretto. Riga leader anche in saluto/dialogo
(`greetNearbyPlayer` switch ruolo `:8335`, `interactAt` need `:8466`):
es. "Guido il campo: oggi ci serve legno, l'ho chiesto a Marco."

## 7) Rischi compile / trappole (nomi verificati)

- **Visibilità:** dentro `NpcEntity` i privati dei compagni sono accessibili
  (`other.campNeedKind`, `other.family`, `other.buildLot` — già fatto ovunque);
  da `CampManager/NpcLifeMod` solo API pubblica. `NpcBrainComponent` e
  `PriorityScale` package-private in `it.alex.npclife`; `objective/*` è
  sottopackage (lì usare `Commitment.Band`, non `PriorityScale`).
- **Import mancanti in `NpcEntity`:** ci sono `ReservationBoard, StandingOrders,
  VitalityTimer` (`:72–74`); `ObjectiveEngine/ActionMetrics/SettlementAudit`
  sono usati fully-qualified (`:381,3381,3509`) — aggiungere import o restare FQ.
- **Shadowing:** in `reviewObjectiveFocus` la variabile locale `metrics`
  (`Map`, `:3500`) nasconde il campo `metrics` (ActionMetrics).
- **Switch con default silenziosi:** `tickRoutine` default→`endRoutine`;
  `currentPriority` default→`ROLE_WORK/IDLE`; `tickCampNeed` default→
  `campNeedKind=""` (`:6255`); whitelist NBT kind (`:8678`). Kind nuovi
  (`letti/utensili/cassa/banco/costruzione` da StandingOrders) **non sono
  eseguibili** oggi: vanno mappati sui 5 kind o va esteso `tickCampNeed`.
- **Firme esatte da riusare:** `StandingOrders.evaluate(SettlementAudit, Config,
  BuildingPlan, Map<String,Integer>, Set<String>)`,
  `StandingOrders.publishToBoard(ReservationBoard, List<Deficit>, long)`,
  `ReservationBoard.postTask(String,int,int,String,long)`,
  `claimTask(long,UUID,long)`, `reportProgress(long,UUID,int,long)`,
  `blockTask(long,UUID,String,long,long)`,
  `suitability(boolean,double,double,int)`,
  `ObjectiveEngine.chooseFocus(List<Objective>, Map<String,Double>, String, int)`,
  `campStarterObjectives(int)`, `CampRegistry.get(ServerLevel)`,
  `campNear(BlockPos,int)`, `claimBed(Camp,UUID,BlockPos)`.
- **Brain/Commitment:** `decide()` offre una candidata per think con banda da
  `bandFor` (`work→ROLE_WORK`); la routine leader dentro `tickDayWork` non deve
  combatterlo. Aggiungere un goal leader al brain richiederebbe
  `DecisionCandidate` + `bandFor` + `GoalKind`: non necessario per il giro 6.
- **Doppia verità assegnazioni:** `CAMP_NEEDS` (memoria) + NBT assegnatario +
  (nuovo) registro: definire il registro come fonte per leader/vice/assegnazioni
  pendenti e `CAMP_NEEDS`+NBT come stato esecutivo, con riconciliazione nella
  review leader (entry stale già gestite da `reviewCampNeeds:6288`).
- **Performance:** niente audit/scan per sotto-passo; `campNpcs(48)` +
  filtro home; review leader sfalsata (`jitterTimers:3920` per i nuovi timer,
  altrimenti tutti i leader reviewano lo stesso tick dopo reload).
