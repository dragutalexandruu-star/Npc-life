# Giro 6 / A — Modulo leader (puro, da integrare)

## Cosa c'è

- `src/main/java/it/alex/npclife/objective/LeaderBoard.java` — logica pura,
  zero import Minecraft (solo `java.util`). Un'istanza per campo.
  Dipende solo da `ReservationBoard.suitability` (stesso package).
- `tools/leader/LeaderBoardTest.java` + `tools/leader/run_leader_tests.sh`
  — **73 controlli, tutti verdi** (JDK 21, `-ea`). Verificato anche che
  `tools/reservations/run_reservations_tests.sh` resta verde (70+34) e che
  l'intero package `objective/` compila insieme.
- Nessun file condiviso toccato (`NpcEntity`/`CampManager`/`CampRegistry`/
  `NpcLifeMod` intatti): l'integrazione è tutta da fare, sotto la checklist.

## Idea in una frase

Un NPC il cui unico lavoro è evoluzione del villaggio + sopravvivenza dei
cittadini **delegando**: ispeziona, assegna i bisogni (bacheca/scorte-
obiettivo) per ruolo/abilità/vicinanza/carico, controlla i fermi, riassegna
i falliti con memoria. Mangia/dorme/si difende come tutti (fasce superiori
di `Commitment`, fuori da qui). Lavora lui solo in emergenza o se un bisogno
scoperto non ha nessun altro disponibile.

### Rischi coperti per costruzione

| Rischio | Protezione |
|---|---|
| Punto unico di guasto | Vice sempre eletto: agisce subito se il leader è assente, subentra se morto/partito/assente oltre grazia/inidoneo/anziano ritirato. Se mancano entrambi, il migliore idoneo agisce comunque (`actingId` mai null finché c'è un adulto idoneo). |
| Campo da 4 perde un lavoratore | Il leader è escluso dai lavori ordinari, ma se i bisogni scoperti superano i lavoratori (4 bisogni, 3 cittadini) prende lui il residuo meno urgente (`LEADER_ONLY_OPTION`). Con 3 bisogni coordina e basta. In emergenza entra in pool con penalità: prima i cittadini a pari merito, lui se è l'unico col ruolo giusto. |
| Leader fermo sembra rotto | `nextDuty(...)`: routine di ispezione a rotazione (casse → controllo lavoratori → cantiere → piano/K) ogni 1200 tick vissuti, interrotta da fermi/falliti e bisogni scoperti. Mai "sta lì". |
| Leader che cambia ogni tick | Isteresi doppia: mandato minimo 24000 tick vissuti **e** sfidante oltre +12 punti. Vice stabile entro +6. Pareggi deterministici per UUID. |
| Catch-up | Orologio di tick vissuti interno, `advanceLived` clampato a 400/chiamata (come `Commitment`). Mandati, grazia assenza e cooldown maturano solo a campo caricato; reload non fa scattare successioni. |

## API esatta

Package `it.alex.npclife.objective`, classe `LeaderBoard` (istanziabile,
non statica). Tutti i record sono nested in `LeaderBoard`.

### Orologio e stato

```java
long advanceLived(long deltaTicks)   // clamp [0,400]; 1/tick a campo caricato
                                     // OPPURE elapsed cappato al think, mai entrambi
long livedTick()
UUID leaderId()                      // null se vacante
UUID viceId()                        // null se nessun secondo idoneo
long leaderTenureTicks()
long leaderAbsentTicks()             // 0 se presente
String summary()                     // debug una riga per /npc debug camp
```

### Candidato e punteggio

```java
record Candidate(UUID id, boolean adult, boolean elder, double ageDays,
                 double health01, int intelligence, int diligence,
                 int sociability, int courage, int creativity,
                 int experience, int successes, int failures, boolean present)
Candidate.builder(UUID).adult(b).elder(b).present(b).ageDays(d).health01(d)
         .intelligence(i).diligence(i).sociability(i).courage(i).creativity(i)
         .experience(i).successes(i).failures(i).build()
         // default: adulto presente, 25 giorni, salute 1.0, tratti 50

static Score scoreOf(Candidate c)
record Score(double total, double traits, double experience, double trackRecord,
             double age, double health, double elderPenalty,
             boolean eligible, String reason)
static boolean isEligible(Candidate c)
```

Punteggio ~0..100: tratti 55 (intelligenza 0.20, diligenza 0.17, socialità
0.11, coraggio 0.04, creatività 0.03 — guidare è decidere e seguire, non
combattere), esperienza 15 saturante (`min(15, exp*0.5)`), storico 20 con
smoothing `(successi+2)/(successi+fallimenti+4)` (mai provato = metà, non
zero), età matura 5 (sale 12→20 giorni, plateau, cala 50→60), salute 5,
anzianità −18. **Non idonei**: non adulti, `present=false`, salute < 0.20.
L'anziano resta idoneo (se sono tutti anziani, guida il migliore).

Mapping dai dati esistenti (verificato nel codice):
`adult = family.stage() == ADULT || ELDER`, `elder = stage == ELDER`,
`ageDays = family.ageDays`, `intelligence/creativity = family.*`,
`diligence/sociability/courage` = tratti di `DecisionContext`,
`health01 = getHealth()/getMaxHealth()`, `experience` = lavori completati o
giorni al campo (scala libera, satura a 30), `successes/failures` = incarichi
chiusi bene/male **verificati** (stock vero, non dichiarati),
`present` = vivo, membro del campo e raggiungibile adesso (chunk caricato;
in carovana lontano = assente, non morto).

### Elezione, vice, successione

```java
Election elect(List<Candidate> candidates, Set<UUID> confirmedGone)
record Election(UUID leaderId, UUID viceId, UUID actingId, boolean changed,
                ElectionReason reason, double leaderScore, double viceScore)
enum ElectionReason { KEPT, FIRST_ELECTION, LEADER_GONE,
                      LEADER_ABSENT_TIMEOUT, LEADER_INELIGIBLE,
                      LEADER_RETIRED_ELDER, CHALLENGER_WON, NO_ELIGIBLE }
UUID actingLeaderId(List<Candidate> candidates)  // senza rieleggere, o null
```

- Chiamare all'audit del campo (cadenza esistente ~600 tick) e all'alba.
  L'isteresi rende innocue chiamate frequenti, ma la grazia di assenza si
  misura dalla **prima osservazione**: non chiamare una volta al giorno.
- `confirmedGone` = solo UUID confermati morti/partiti (tombstone
  `CampRegistry`), mai "non visto adesso". Morto/partito → successione
  immediata. Assente → il vice agisce subito (`actingId`), la carica resta
  per `ABSENT_GRACE_TICKS=6000` tick vissuti, poi successione
  (`LEADER_ABSENT_TIMEOUT`); rientro prima = timer azzerato.
- Presente ma salute critica/non adulto → successione immediata
  (`LEADER_INELIGIBLE`), niente grazia: si cura e potrà ricandidarsi.
- Successione: il vice subentra se idoneo e entro 15 punti dal migliore
  (continuità); se è molto più debole vince il migliore.
- Ritiro anziano: leader `elder`, mandato compiuto, e un adulto non anziano
  idoneo entro 10 punti → passa la mano (`LEADER_RETIRED_ELDER`), resta vice.
- Sfida: mandato compiuto e sfidante ≥ leader+12 → `CHALLENGER_WON`, ex
  leader diventa vice se è il migliore rimasto.
- Nessun idoneo → `NO_ELIGIBLE`, leader/vice/acting null; si riempie alla
  prima elezione con un adulto idoneo. **Non inventare un leader bambino.**
- `actingId` è chi coordina adesso: è lui che ispeziona/assegna ed è lui
  escluso dai lavori ordinari (il vice lavora normalmente finché non fa da
  leader).

### Assegnazione lavori

```java
record Need(String kind, int priority, int slots, String preferredRole,
            boolean emergency)
Need.of(String kind, int priority, String preferredRole)  // slots=1
need.asEmergency()

record Worker(UUID id, String role, Set<String> compatibleRoles, double skill01,
              double distanceBlocks, int load, boolean available,
              boolean canWork, double health01)
Worker.builder(UUID).role(s).compatibleRoles(set).skill01(d).distanceBlocks(d)
      .load(i).available(b).canWork(b).health01(d).build()
      // default: skill 0.5, distanza 0, load 0, disponibile, salute 1.0

Plan assign(List<Need> needs, List<Worker> workers, UUID actingId,
            boolean emergency)
record Plan(List<Assignment> assignments, List<String> unassignedKinds,
            Map<String,String> unassignedReasons, boolean leaderWorking)
record Assignment(String kind, UUID workerId, double score,
                  boolean leaderWorking, AssignReason reason, String orderTextIt)
enum AssignReason { ROLE_FIT, BEST_AVAILABLE, LEADER_EMERGENCY, LEADER_ONLY_OPTION }
static String orderTextIt(String kind)   // ordine breve: "Tu: legno, poi tutto in cassa."
```

- Ordine: priorità del bisogno (scala `StandingOrders` 40..90) decrescente,
  poi idoneità `ReservationBoard.suitability` (ruolo domina, poi abilità,
  vicinanza, carico). **Un incarico a testa**, assegnazioni diverse.
- `kind` = chiavi esistenti (`legno/pietra/cibo/lana/ferro/costruzione/...`),
  `preferredRole` = ruoli esistenti (`taglialegna/cacciatore/minatore/...`)
  o `""`; `compatibleRoles` da `NpcEntity.compatibleRoles()`.
  Da `StandingOrders.Deficit`: `Need.of(d.taskKind(), d.priority(), ruoloPer(d.taskKind()))`,
  `slots` = quanti in parallelo (di norma 1: il task bacheca è esclusivo
  per tipo; >1 solo se l'integratore crea task distinti).
- Esclusi dal pool: `available=false` (dorme/mangia/combatte/task attivo —
  lo decide l'integratore con `Commitment`), `canWork=false`, `load>=3`,
  salute < 0.20, chi è in cooldown-fallimento per quel tipo.
- Leader (`actingId`): fuori dai lavori ordinari; in emergenza (flag globale
  o `need.emergency`) entra con penalità 30; a fine passata, se resta un
  bisogno scoperto e lui è libero, ne prende **uno** (il più urgente
  scoperto) con `LEADER_ONLY_OPTION`.
- Tipo in cooldown di campo (vedi sotto): bisogno non assegnato, motivo in
  `unassignedReasons`. Ogni `assign` registra gli incarichi per il controllo.

### Controllo, fallimenti, riassegnazione

```java
boolean markProgress(UUID workerId)              // progresso vero dell'incaricato
String assignedKindOf(UUID workerId)             // o null
List<Stale> staleAssignments(long timeoutTicks)  // record Stale(UUID, String kind, long ageTicks)
long reportFailure(UUID workerId, String kind, String reason)  // ritorna cooldown applicato
void reportSuccess(UUID workerId, String kind)
long failureCooldownRemaining(UUID workerId, String kind)
int failureCount(UUID workerId, String kind)
boolean kindOnCooldown(String kind)
```

- Flusso riassegnazione: `reportFailure(...)` poi richiama `assign(...)` —
  il bisogno va a un altro (cooldown esponenziale 1200→19200 tick vissuti
  per coppia lavoratore+tipo).
- 3 fallimenti sullo stesso tipo (chiunque) → cooldown di campo 6000 tick:
  probabile risorsa assente, il leader ispeziona invece di rimandare gente.
  `reportSuccess` azzera memoria di lavoratore e tipo.
- `staleAssignments(timeout)` = incarichi senza progresso oltre timeout:
  il leader va a controllare; se è bloccato davvero, `reportFailure`+`assign`.

### Routine di ispezione

```java
enum Duty { ASSIGN_ORDERS, CHECK_WORKERS, INSPECT_STORES, INSPECT_SITE, PLAN_NEXT }
Duty nextDuty(boolean hasUnassignedNeeds, boolean hasStaleOrFailed)
```

Priorità: fermi/falliti → `CHECK_WORKERS`; bisogni scoperti →
`ASSIGN_ORDERS`; altrimenti rotazione ogni 1200 tick vissuti
`INSPECT_STORES → CHECK_WORKERS → INSPECT_SITE → PLAN_NEXT`.
L'integratore traduce il dovere in meta di movimento vera (cassa comune,
cantiere/prossimo edificio, un lavoratore da controllare, bacheca/centro
campo per gli ordini) con sguardo/animazione coerenti. Mangiare/dormire/
difendersi interrompono la routine per fascia: mai saltati per coordinare.

### Persistenza (primitivi per NBT)

```java
Map<String,Object> toMap()
static LeaderBoard fromMap(Map<String,Object> map)
```

Solo mappe/liste/stringhe/numeri (contratto `BrainCodec`/`BrainNbt`, come
`ReservationBoard`): `v, livedTick, leader, vice, leaderSince, lastElection,
absentSince, failures[], kindFailures[], assignments[]`. Ricostruzione
tollerante: sporco/futuro saltato o clampato, tempi mai oltre l'orologio
vissuto salvato. Salvare per campo nello stesso SavedData della
`ReservationBoard`, tag dedicato (es. `leaderBoard`).

### Costanti tarabili (in testa alla classe)

`MIN_TENURE_TICKS=24000`, `CHALLENGE_MARGIN=12`, `VICE_CHALLENGE_MARGIN=6`,
`ABSENT_GRACE_TICKS=6000`, `VICE_PROMOTION_TOLERANCE=15`,
`RETIRE_TOLERANCE=10`, `ELDER_PENALTY=18`, `MIN_LEADER_HEALTH=0.20`,
`DUTY_TICKS=1200`, `LEADER_EMERGENCY_PENALTY=30`, `MAX_LOAD=3`,
`FAILURE_COOLDOWN_BASE_TICKS=1200`, `FAILURE_COOLDOWN_MAX_TICKS=19200`,
`KIND_FAILURE_THRESHOLD=3`, `KIND_COOLDOWN_TICKS=6000`,
`MAX_ADVANCE_PER_CALL=400`, tetti memoria 64/64.

## Checklist integrazione (file condivisi, non toccati qui)

1. Una `LeaderBoard` per campo accanto alla `ReservationBoard` (stesso
   proprietario/`SavedData`, tag `leaderBoard` via `toMap/fromMap`).
2. `advanceLived(1)` per tick server a campo caricato **oppure** elapsed
   cappato al think/audit — mai entrambi (stessa regola di `Commitment`).
3. All'audit (~600 tick) e all'alba: costruisci `Candidate` dai membri veri
   + tombstone in `confirmedGone`, chiama `elect`. Se `changed`, annuncia
   in dialogo/cronaca ("X guida il campo, Y è il vice") — niente nameplate
   speciale se non deciso.
4. Bisogni da `StandingOrders.evaluate` (deficit attivi, `toPost>0`) e/o
   `ReservationBoard.openTasks`; lavoratori dai membri con `available`
   dalle fasce `Commitment` (chi dorme/mangia/combatte/ha già un task è
   fuori). `assign(needs, workers, election.actingId(), emergenza)`.
5. Traduci ogni `Assignment` in task bacheca (`postTask`+`claimTask`) o
   `campNeedKind` dell'incaricato, e fai dire al leader `orderTextIt`
   (bolla/dialogo breve, non spam: solo a cambio assegnazione).
6. **Il leader non si auto-assegna `campNeedKind` di routine**: la sua
   cascata di lavoro parte solo se `plan.leaderWorking()` lo include, o per
   fasce superiori (fame/sonno/pericolo). Il vice lavora normalmente.
7. Routine: a ogni think del leader, `nextDuty(...)` → meta di ispezione
   vera; `staleAssignments(1200)` non vuota → vai dal fermo, poi
   `reportFailure`+`assign` se bloccato. Progresso verificato →
   `markProgress`/`reportSuccess`; fallimento verificato → `reportFailure`.
8. Emergenza globale = attacco al campo / fame critica di massa / bisogno
   sopravvivenza scoperto: passa `emergency=true` (o `need.asEmergency()`).
9. Debug: `summary()` in `/npc debug camp`; `scoreOf` per spiegare in
   dialogo perché guida lui.

## Limiti noti / decisioni da confermare in gioco

- `experience/successes/failures` non esistono ancora come contatori
  persistiti per NPC: l'integratore li deve alimentare (o partire da 0 —
  lo smoothing rende l'elezione sensata anche a storico vuoto).
- Il modulo decide *chi* e *cosa*, non muove nessuno: senza il punto 7
  della checklist il leader resta fermo in gioco anche se il modulo è giusto.
- Taratura (margine 12, mandato 1 giorno, grazia 6000) da giudicare in
  playtest: sono costanti in testa alla classe, un posto solo.
