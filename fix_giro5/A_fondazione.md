# Giro5-A — Fondazione: fasce rigide, impegno, esiti, watchdog

Audit di `STRUTTURA_INTELLIGENZA.md`, `PRIORITA_NPC.md`,
`RICERCA_GENERALE.md`, `PriorityScale`, `brain/DecisionEngine`,
`objective/ObjectiveEngine`, `NpcBrainComponent`, cascata/think di
`NpcEntity`. Nessun file condiviso modificato, nessun push.
Nuovo codice puro: `objective/Commitment.java` + test
`tools/commitment/CommitmentTest.java` (vedi §4-5).

## 1. Stato attuale (cosa già esiste, da tenere)

- **Scala 1-10 + isteresi stretta**: `PriorityScale.java:27`
  `canInterrupt` = solo fascia strettamente superiore. Applicata
  in cascata via `interruptRoutine` (`NpcEntity.java:4152`) per
  pericolo/fuoco/notte/famiglia/fame critica.
- **Routine con impegno di fatto**: routine in corso eseguita prima
  di nuove scelte (`NpcEntity.java:3309` sera, `:3814` giorno),
  timeout anti-incastro 2400 (`:4349`), cooldown cassa/banco
  anti ping-pong (`:4351`, `:4402`, `:4436`), checkpoint cantiere
  persistito e ripresa (`:4160`).
- **DecisionEngine ricco ma scollegato** (vedi gap G2): impegno con
  progresso/checkpoint, sospesi max 4, backoff, fallimenti max 3,
  orologio vissuto anti catch-up (`DecisionEngine.java:203,268,296`).
- **ObjectiveEngine**: un focus alla volta, isteresi su priorità
  (`ObjectiveEngine.java:77`), sotto-incarico = primo requisito
  mancante; review ogni 600 tick con filtro cooldown incarichi
  (`NpcEntity.java:3493`).
- **Anti-loop sparsi e veri**: blacklist mining 6000 tick
  (`NpcEntity.java:6943`), retry bisogno-campo 12000 (`:6033`),
  timer separati legno/pietra (`:3897`), wander che finisce la
  camminata (`:3963`), impegno nuoto, watchdog movimento a finestra
  80 tick con progresso netto verso meta (`:2044`).
- **Niente catch-up nel cervello**: delta cappato 400 al think
  (`NpcBrainComponent.java:50`), engine cappato per chiamata.
- **Combattimento con motivo**: rissa solo da antipatia forte con
  stop a vita bassa/durata/separazione (`NpcEntity.java:3418`);
  difesa da `CombatPolicy`. Da preservare, non vietare.

## 2. Gap esatti

### G1 — Utility NON è dentro le fasce (il gap centrale)
`DecisionCandidate` non ha un campo fascia; `DecisionEngine.rank`
ordina solo per eleggibilità+totale (`DecisionEngine.java:187`) e
`interruptReason` (`:515`) interrompe per margine utility
(`> switchMargin`), "occasione eccezionale" +25 (`:533`), critico
o scadenza — tutto senza confronto di fascia. Un sociale con
bonus critico (`:468`, social satisfaction <15 → +30) o un lavoro
ad alta utility possono battere notte/famiglia/progetto nel
punteggio. I veto in `NpcBrainComponent.java:80-110` tappano solo
alcuni casi (lavoro di notte, riposo di giorno); `social`,
`seek-food`, `safety-home` sono sempre eleggibili. È esattamente
la correzione n.1 di `STRUTTURA_INTELLIGENZA.md` §10, non ancora
applicata: **fascia decide, utility ordina dentro**.

### G2 — Doppio controllore, impegno fantasma
`brain.decide()` gira a ogni think (`NpcEntity.java:3242`), ma la
cascata usa `brainGoal` solo per FAMILY e SEEK_FOOD (`:3340`,
`:3347`); il resto esegue la propria cascata. Nessuno chiama mai
`reportProgress/reportCompleted/reportFailed/interruptCurrent`
in produzione (solo `tools/brain/BrainTestMain.java`): progresso
sempre 0, fallimenti mai registrati, completamenti mai chiusi.
L'impegno dell'engine descrive obiettivi mai eseguiti, mentre
routine/mining/bisogno-campo (quelli veri) non hanno un impegno
unico dichiarato. `pickAmongClose` softmax entro 8 punti
(`DecisionEngine.java:550`) aggiunge oscillazione al confine.

### G3 — `currentPriority` incompleto, interruzione parziale
`NpcEntity.java:4137` conosce solo sonno/routine/mining/bisogno:
combattimento, pasto, famiglia, viaggio, rissa, sociale non
esistono nella scala dichiarata. `interruptRoutine` (`:4153`)
ritorna subito se `routinePhase == ROUTINE_NONE`: pericolo/notte/
famiglia **non sospendono mining né bisogno-campo**, che restano
appesi e riprendono stantii. `ROUTINE_COOK` è mappata SUPPLY(8)
anche quando è fame critica (commento `:3819` dice priorità 3).
`PriorityScale.canStart` (`PriorityScale.java:33`) non è usato
da nessuno: le nuove attività partono per ordine di cascata, non
per arbitro.

### G4 — Ordine cascata con eccezioni alla scala
- Famiglia(5) è controllata **prima** di pericolo(1) e fame
  critica(3) di giorno (`NpcEntity.java:3340` vs `:3352-3360`):
  con `brainGoal == FAMILY` combattimento e pasto critico
  slittano al think dopo.
- Sera: `tryEat` non critico prima della routine in corso
  (`:3305` vs `:3309`): il pasto ruba think alla routine mentre
  il suo timeout assoluto continua a correre.
- Notte: pasto critico prima di `interruptRoutine(NIGHT)`
  (`:3292-3295`): routine non sospesa formalmente, timeout che
  scade durante sonno/pasto.
- Rissa prima della routine in `tickDayWork` (`:3813` vs `:3814`)
  senza controllo di fascia: una rissa (sociale/conflitto) affama
  un cantiere(6) finché dura, e al rientro il timeout routine è
  già scaduto. Inoltre `canStartBrawl(aff, false, true, ...)`
  (`:3478`) passa `recentOffence=false` fisso: nessun
  `grievanceId`/motivo tipizzato registrato (RICERCA_GENERALE §2.10).

### G5 — Esiti non tipizzati
I `tick*` ritornano booleani, `endRoutine()` (`NpcEntity.java:4167`)
è void senza motivo, `recordOutcome(action, context, boolean,
magnitude)` schiaccia tutto in successo/fallimento per
l'apprendimento. `FailureOutcome` esiste solo nell'engine
scollegato. Conseguenza: timeout routine, target invalido
(cassa sparita `:4370`), materiali finiti e interruzione da
notte sono indistinguibili a valle: niente cooldown differenziati,
niente "BLOCCATO con motivo", niente ripresa ragionata. Il
watchdog che abbandona una meta (`:2091`) non notifica
bisogno-campo/objective: se non era mining, l'incarico resta
assegnato e verrà ri-scelto identico.

### G6 — Watchdog: buchi e recovery a un gradino
`stuckWatchdog` (`NpcEntity.java:2044`):
- Se la navigazione è "done" ma la meta è lontana
  (`tryingToMove=false`, `goalDist>2.5`) la finestra si resetta
  per sempre (`:2059`): path finito/non arrivato = fermo muto,
  il fallimento invisibile segnalato in RICERCA_GENERALE §2.2.
- `goalDist <= 2.5` resetta sempre: bloccato vicino alla meta
  senza riuscire a interagire non viene mai visto.
- Progresso = spostamento **OR** avvicinamento (`:2090`): girare
  in tondo o allontanarsi con spostamento ≥0.6/4s passa il
  controllo indefinitamente.
- Recovery a un solo gradino (stop + blacklist solo se mining):
  niente ricentra → ripath con tabù → portale → altra stand-cell
  → abbandono con cooldown (STRUTTURA §4.9). Cassa/banco in
  timeout riprovano lo stesso target dopo 600 tick, in loop.
- Timeout routine fisso 2400 (`:4306,4311,4939,5470`) senza
  heartbeat di progresso: viaggio legittimo lungo ucciso,
  routine incastrata aspetta comunque 2 minuti se il watchdog
  movimento non scatta.

### G7 — ObjectiveEngine fuori scala
Priorità 90..40 (`ObjectiveEngine.java:106`) non mappate sulle
fasce 1-10; isteresi 15 con gradini da 10 (`NpcEntity.java:3511`)
= il focus adiacente non cambia mai finché non completa (ok) ma
un salto 40→90 sì, senza impegno temporale né checkpoint. Se
tutti gli obiettivi sono in cooldown, il filtro viene annullato
e si ri-scelgono quelli in cooldown (`:3507-3510`): il cooldown
si auto-sconfigge. `objectiveTask` viene sovrascritto anche se
`campNeedKind` è un altro incarico in corso (`:3514` vs `:3516`):
focus dichiarato ≠ incarico eseguito.

### G8 — Scadenze a tempo assoluto = catch-up di scadenza
Cooldown/blacklist/timeout/retry sono `gameTime` assoluti
(`chestCooldownTick`, `mineBlacklist`, `routineUntilTick`,
`retryAfterTick`): mentre l'NPC è in chunk scaricato il mondo
avanza e le scadenze maturano senza vita vissuta. Non è progresso
finto, ma è l'opposto del modello vissuto già corretto nel
cervello. Da migrare sull'orologio vissuto dell'impegno.

## 3. Nuovo file puro: `objective/Commitment.java`

Arbitro unico di fascia/impegno, zero import Minecraft, non
duplica DecisionEngine (che resta scorer utility) né la cascata
(esecutrice). API:

- `Band` 1-10 identica a PriorityScale; `chooseBest` puro:
  fascia più urgente vince sempre, utility solo dentro fascia,
  pareggio deterministico per id.
- `offer/offerAll`: da libero parte; stessa id continua; fascia
  strettamente superiore interrompe sospendendo il vecchio con
  checkpoint (max 4 sospesi, ripresa in ordine di fascia);
  pari/sotto fascia rifiutata con qualunque utility.
- `finish(id, Outcome)`: `SUCCESS` / `FAILED_RETRYABLE` (backoff
  esponenziale per id, sospensione se progresso/checkpoint) /
  `FAILED_INVALID` (cooldown lungo) / `INTERRUPTED` (sospensione
  senza colpa). A chiusura riprende da solo il sospeso migliore
  fuori cooldown (notte → progetto la mattina).
- `progress/heartbeat`: progresso monotono+checkpoint; heartbeat
  solo su avvicinamento netto ≥0.6 blocchi (niente OR spostamento).
- `watchdog`: finestra stall 80 tick vissuti, scala finita
  RECENTER → REPATH_TABOO → RETURN_PORTAL → CHANGE_STAND →
  ABANDON_COOLDOWN, deadline per gradino; timeout di sessione
  dichiarato per candidata.
- Orologio vissuto interno, `advanceLived` clampato 400/chiamata:
  niente catch-up. Cooldown/fallimenti per id cappati (16).
  Fasce 1-2 esenti da cooldown: pericolo/fuoco non aspettano.
- `toMap/fromMap` primitivi tolleranti per adapter NBT esistente
  (`BrainNbt`), tempi mai nel futuro rispetto al vissuto salvato.
- Combattimento: nessuna proibizione; chi lo propone lo dichiara
  `Band.DANGER` (difesa) — la rissa con motivo va dichiarata con
  id che porta il motivo (es. `fight:grievance-<id>`), fascia a
  scelta dell'integratore (consiglio §4.4).

## 4. Patch di integrazione per l'integratore (NON applicate)

Ordine consigliato: 4.1 → 4.2 → 4.3 → 4.4 → 4.5, build+prova a
ogni passo. Snippet indicativi, adattare ai nomi reali.

### 4.1 Arbitro in NpcBrainComponent + persistenza
```java
// NpcBrainComponent: campo + accesso + NBT (come engine/memory)
private Commitment commitment = new Commitment();
Commitment commitment() { return commitment; }
// save:  tag.put("NpcCommitment", BrainNbt.toTag(commitment.toMap()));
// load:  commitment = tag.contains("NpcCommitment")
//        ? Commitment.fromMap(BrainNbt.fromTag(tag.getCompound("NpcCommitment")))
//        : new Commitment();
```
Orologio: **un solo** punto di avanzamento. In `NpcEntity.tick()`
dopo il controllo server-side e prima di `if (now < nextThinkTick)`:
```java
brain.commitment().advanceLived(1); // tick vissuto, chunk caricato
```
Non avanzarlo anche in `decide()` (doppio conteggio).

### 4.2 Utility dentro fascia (chiude G1+G2)
In `NpcBrainComponent.decide`, prima di `engine.decide`: assegna
una fascia contestuale a ogni candidata, tieni solo la fascia
minima presente, lascia che l'engine ordini **quelle** per utility.
Dichiara una candidata solo se la condizione è vera (niente
`safety-home` sempre eleggibile di giorno).
```java
// mappa id -> Band contestuale (esempio)
// eat: food<=6 ? CRITICAL_NEED : SUPPLY   (solo se hasFood && food<20)
// seek-food: food<=6 ? CRITICAL_NEED : ROLE_WORK (solo se food<=12)
// safety-home: night ? NIGHT : IDLE       (solo se night o pericolo noto)
// family-care: childHungry ? FAMILY : SOCIAL (solo se hasFamily)
// travel: ROLE_WORK (solo se travelling/migrating)
// work: PROJECT se cantiere in corso, altrimenti ROLE_WORK (mai night)
// rest: NIGHT (solo night/evening)   social: SOCIAL (mai night)
int minRank = bands.values().stream().mapToInt(Band::rank).min().orElse(10);
candidates.removeIf(c -> bands.get(c.id()).rank() != minRank);
```
E chiudi il doppio impegno: o (consigliato) l'engine diventa solo
scorer — usa `engine.rank(ctx, candidates)` e lascia impegno/
sospesi/cooldown a `Commitment` — oppure wiring completo
`reportProgress/Completed/Failed` con gli stessi id a ogni
`finish`. Non tenere entrambi gli impegni attivi.

### 4.3 Cascata: offer/finish/watchdog (chiude G3,G5,G6,G8)
```java
// helper in NpcEntity
private boolean offerCommitment(String id, Commitment.Band band,
        double utility, long timeoutTicks) {
    var d = brain.commitment().offer(new Commitment.Candidate(
            id, band, utility, true, timeoutTicks, 600));
    return d.transition() != Commitment.Transition.REJECTED_BAND
        && d.transition() != Commitment.Transition.REJECTED_COOLDOWN;
}
private void finishCommitment(String id, Commitment.Outcome o) {
    brain.commitment().finish(id, o); // ripresa sospeso automatica
}
```
- `startRoutine`: gate con id stabile (`routine:chest@x,y,z`,
  `build:lot@x,z`, `routine:cook@x,y,z`), fascia PROJECT per
  build, SUPPLY cassa/banco, CRITICAL_NEED per cook se fame ≤6
  (altrimenti SUPPLY), timeout scalato su distanza invece di
  2400 fisso. Se rifiutata: non partire.
- `endRoutine()` → `endRoutine(Outcome)`: SUCCESS a deposito/
  craft/posa verificati; FAILED_INVALID se target sparito
  (`:4370`); FAILED_RETRYABLE a timeout; INTERRUPTED da
  `interruptRoutine`. I cooldown cassa/banco esistenti possono
  restare un giro, poi si rimuovono in favore del cooldown
  vissuto dell'impegno (G8).
- `interruptRoutine(level, now, candidatePriority)`: oltre alla
  routine, sospendi anche mining/bisogno-campo attivi
  (`finishCommitment(id, INTERRUPTED)`, conserva `mineTarget`/
  `campNeedKind` come checkpoint) — chiude il buco `:4153`.
  `currentPriority()` = fascia dell'impegno attivo se presente,
  fallback legacy.
- Mining/bisogno/sonno/pasto/famiglia: stessa offer con id
  stabili (`mine:log@x,y,z`, `campneed:legno`, `sleep:bed@x,y,z`,
  `eat`, `family:care`); progresso vero a blocco rotto/deposito
  (`progress(id, quota, checkpoint)`), SUCCESS a quota raggiunta.
- Watchdog: in `stuckWatchdog` sostituisci l'OR (`:2090`) con
  `brain.commitment().heartbeat(activeId, goalProgress)`; tratta
  `navigation.isDone() && goalDist > 2.5 && navTargetPos != null`
  e `goalDist <= 2.5` senza interazione come stall (niente reset).
  Poi, a ogni think:
```java
switch (brain.commitment().watchdog()) {
    case RECENTER -> { stopNavigation(); /* rinaviga alla meta */ }
    case REPATH_TABOO -> { if (mineTarget != null) blacklistMine(mineTarget, mineKind, now); /* ripath */ }
    case RETURN_PORTAL -> { /* naviga a cancello/homeSpot */ }
    case CHANGE_STAND -> { routineStandPos = null; /* ricalcola stand */ }
    case ABANDON_COOLDOWN -> { endRoutine(Outcome.FAILED_RETRYABLE); /* + cooldown bisogno-campo se era quello */ }
    case NONE -> {}
}
```

### 4.4 Ordine cascata e rissa (chiude G4)
- Sposta il blocco FAMILY (`:3340-3346`) **dopo** pericolo e fame
  critica (`:3352-3360`); sera: `tryEat` prima della routine solo
  se `foodLevel <= 6`, altrimenti dopo; notte: `interruptRoutine
  (NIGHT)` prima del pasto critico (checkpoint salvato, poi mangia).
- Rissa: gate `offerCommitment("fight:grievance-<id>", Band.SOCIAL,
  ...)` prima di `tickBrawl` in `tickDayWork`, e `finish` a fine
  rissa. Così la rissa con motivo resta possibile da libero/sociale
  ma non affama un cantiere; la difesa resta DANGER via
  `tickCombat`. Registra il motivo reale (antipatia/offesa/furto)
  nell'id invece di `recentOffence=false` fisso.

### 4.5 ObjectiveEngine (chiude G7)
- Mappa obiettivi campo su fascia ROLE_WORK (letti/cibo: FAMILY/
  CRITICAL solo se qualcuno è senza letto/cibo davvero), e fai
  passare il focus da `offer("objective:<id>", band, ...)`:
  cambia focus solo a completamento/fallimento/fascia superiore.
- Togli il fallback che annulla il cooldown (`:3507-3510`): se
  tutto è in cooldown, focus NONE → lavoro semplice/idle sociale,
  non ri-scelta identica. Isteresi 15→5 oppure gradini priorità
  respaziati ≥20.
- `objectiveTask` aggiornato solo se `campNeedKind` è vuoto o
  uguale al nuovo task.

## 5. Test puri eseguiti

JDK locale `.tools/jdk-21.0.13.1+2`, nessun Gradle/Minecraft:
```
javac -Xlint:all -d /tmp/commitment-test \
  src/main/java/it/alex/npclife/objective/Commitment.java \
  tools/commitment/CommitmentTest.java
java -cp /tmp/commitment-test CommitmentTest
→ CommitmentTest OK (53 checks)
```
Copertura: utility mai sopra fascia e ordinamento dentro fascia;
rifiuto pari/sotto fascia con utility 999; interruzione notte/
pericolo con checkpoint e ripresa automatica (anche sospesi
multipli in ordine di fascia); fallimento retryable con cooldown,
alternativa scelta da `offerAll`, backoff 600→1200; FAILED_INVALID
cooldown lungo; watchdog scala completa fino ad abbandono con
cooldown, heartbeat solo avvicinamento netto; timeout sessione;
advance clampato anti catch-up (1.000.000 → 400, negativi → 0);
INTERRUPTED senza colpa; roundtrip `toMap/fromMap` e dati sporchi;
fascia HAZARD esente da cooldown. Nessun warning `-Xlint:all`.
Non eseguiti (fuori scope, file condivisi intatti): build Gradle,
test brain/priorità esistenti, prova in gioco — all'integratore
dopo 4.1-4.5.

## 6. Rischi / note per l'integratore

- Id stabili sono il contratto: se l'id cambia a ogni think
  (coordinate del target che si sposta), impegno e cooldown non
  agganciano. Id per incarico, target nel checkpoint.
- Un solo proprietario del movimento resta da fare (tickBoat/
  tickWater/gate/spatial/entrances/hazard scrivono mete ogni tick,
  `NpcEntity.java:3194-3200`): Commitment arbitra *cosa*, non
  ancora *chi muove*. Passo successivo separato.
- Taratura stall 80 tick vissuti = finestra attuale del watchdog;
  con think raro da lontano il watchdog va chiamato anche fuori
  think o la scala avanza a scatti (comunque mai catch-up).
