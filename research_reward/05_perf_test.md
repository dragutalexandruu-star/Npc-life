# NPC Life — Topic 5: performance, persistenza e test dei sistemi di learning

Ricerca 2026-12-29. Ambito: budget tick/MSPT, caps, serializzazione NBT,
determinismo/seed, test puri/invarianti, osservabilità debug, A/B tuning dei
parametri di apprendimento (reward → preferenze/skill/memoria). **Nessuna
modifica a `src/`**: questo file è ricerca + piano. Stack reale del progetto:
Minecraft Java **1.21.1**, Fabric Loader 0.16.9, Fabric API 0.114.0+1.21.1,
Java 21, mappings Mojang (`gradle.properties`).

Fonti interne lette: `PERFORMANCE_OTTIMIZZAZIONI.md`, `VITALITA.md`,
`research_generale/04_test_automatici.md`, `05_performance_mondo.md`,
`perf_analysis/05_ricerca_web.md`, `audit_esterna/01_stato_serializzazione.md`,
`04_invarianti.md`, codice `brain/ExperienceMemory.java`,
`brain/DecisionEngine.java`, `brain/BrainCodec.java`, `BrainNbt.java`,
`NpcBrainComponent.java`, `NpcEntity.java` (think/save/load/debug),
`NpcLifeConfig.java`, `ServerWatchdog.java`, `CampRegistry.java`,
`objective/ActionMetrics.java`, `objective/VitalityTimer.java`, test in
`tools/` e `server_test/distant_proof.py`. Fonti web citate in §11.

---

## 0. Verdetto in breve

1. **Il learning attuale è quasi gratis in CPU e caro in tutto il resto.**
   `ExperienceMemory.recordOutcome` è un update bandit O(1) (hashmap +
   aritmetica): misurato **~0,15 µs/op** su questa VM (§2). Il costo vero
   sta in (a) **decay O(caps) a ogni think** con copia di record e
   `Math.pow`, (b) **dimensione NBT** (~19 KB stimati per la sola
   `ExperienceMemory` quasi piena, ~27–28 KB a caps pieni, chiavi verbosissime
   ripetute per record), (c) **semantica fragile**: due call site registrano
   reward *positivo* anche in caso di fallimento (§1.3), e quasi tutte le
   preferenze scritte **non vengono mai lette** dalla decisione (§1.4).
2. **Niente thread, niente ML, niente async.** Con i numeri sotto, il
   learning sta sotto lo **0,1% del budget tick** anche a 50 NPC vicini.
   Il collo resta pathfinding/scansioni ostili/chunk (già noto da
   `PERFORMANCE_OTTIMIZZAZIONI.md`). Ottimizzare il learning oltre il decay
   lazy (§3.3) è lavoro sprecato finché spark non dice il contrario.
3. **La regola d'oro per i budget**: sotto pressione MSPT si **differisce e
   si aggrega**, non si **butta** un reward e non si riduce l'intelligenza.
   Un budget a tempo di parete che scarta update rende l'apprendimento
   dipendente dal PC e l'A/B irriproducibile. Budget in **unità di lavoro**
   (record scansionati, update/think), deterministici; il wall-clock serve
   solo a osservare e a rimandare lavoro non semantico (decay, consolidamento).
4. **Persistenza: la struttura è già quella giusta** (logica pura →
   mappe primitive `BrainCodec` → NBT entità `BrainNbt`; bacheca campo in
   `SavedData` `CampRegistry`). Mancano: lettura della `version` (scritta,
   mai letta), budget byte/NPC, precedenza config-vs-caps salvati,
   fixture di migrazione. **Non migrare a Fabric Data Attachments**: in
   1.21.1 l'API è `@Experimental` e il progetto è su Fabric API 0.114.0;
   il guadagno è nullo rispetto all'NBT entità già funzionante [F1].
5. **Test: la piramide esiste già** (`tools/*` puri + `distant_proof.py`
   headless). Manca il piano specifico learning: invarianti di segno/bound/
   caps, property/stateful con seed, round-trip NBT con dati sporchi,
   replay deterministico, A/B appaiato per seed. Piano completo in §8–§9.

---

## 1. Stato attuale (misurato, non presunto)

### 1.1 Cosa impara oggi un NPC

`ExperienceMemory` (1.183 righe, logica pura, solo JDK) tiene cinque
magazzini con tetto duro, decadimento su **giorni vissuti** e niente
catch-up (coerente con la regola di Alex e con `VITALITA.md`):

| Magazzino | Cap default | Cap hard (clamp `Caps`) | Contenuto learning |
|---|---:|---:|---|
| episodi | 32 | 8–64 | eventi salienti (intensità ≥55), dedup/giorno |
| luoghi | 32 | 8–64 | posti tipizzati, forza/danger, vuoti dimenticati |
| persone | 24 | 4–48 | fiducia/gratitudine/debito, pinned familiari |
| skill | 12 | 4–24 | livello 0–100, picco, ruggine mai sotto 60% picco |
| preferenze | 64 | 8–128 | bandit contestuale azione+contesto → valore −1..1 |

A fianco: `SpatialMemory` personale 48 luoghi/24 rotte (max 8 waypoint,
96 briciole), bacheca campo 64/32 in `SavedData`, `Affinity` max 24,
`DecisionEngine` max 24 candidate / 4 sospesi, registro campi max 64,
morti ricordate max 256. **I caps ci sono e sono sensati**: il problema non
è crearli, è non farli esplodere con chiavi di contesto libere (§4).

Update preferenza (il cuore reward):

```
alpha = 0.15 * (0.6 + intelligenza/100) / (1 + trials * 0.02)
value += alpha * (reward_clamp[-1,1] - value)     // value in [-1,1]
```

Con intelligenza 50: alpha iniziale **0,165**, a 50 trial **0,083**, a 200
trial **0,033**. È la forma classica `Q ← Q + α(R − Q)` dei bandit, con α
decrescente ma mai zero: dimentica lentamente il passato, adatto a un mondo
che cambia (stagioni, campo che cresce) [B1]. Decay preferenze: emivita
**21 giorni vissuti**, potatura se |value|<0,02 e inutilizzata da >30 giorni.
Skill: guadagno successo 1,6 / fallimento 0,5 (si impara anche sbagliando,
corretto tenerlo separato dal segno della preferenza), osservazione
×0,4 con tetto 1,5/giorno anti-farm, mentore ×1,8, interesse infantile
×1,3, genio ×2,2; efficienza = 1 + livello×0,004 (maestro ≈1,36×… in
pratica 1,40× a livello 100).

Frequenze reali: think vicino ogni 10–19 tick (media 14,5 → **1,38/s per
NPC**), lontano 100–139 tick preset equilibrato (media ~120 → 0,167/s),
leggero lontano 200+, spinto 60+. A ogni think `NpcBrainComponent.decide`
avanza quattro orologi vissuti (engine, memoria, spaziale, commitment,
delta cappato a 400 tick) e decide tra **8 candidate** fisse. Popolazione:
max/campo 6 leggero / 10 equilibrato / 14 spinto (clamp config 1–32),
campi attivi forzati 1–2, tetto chunk forzati 18. Gli scenari di budget
del progetto restano **30 NPC = target, 50 = stress** (checklist in
`PERFORMANCE_OTTIMIZZAZIONI.md`).

### 1.2 Micro-benchmark puro (questa VM, JDK 21, best-of-5)

Compilate solo le classi pure `brain/` + harness in `/tmp` (src intatto),
memoria quasi piena (preferenze 40/64, skill 12/12, episodi 32/32,
persone 24/24, luoghi 0/32). Numeri **indicativi d'ordine di grandezza**,
non del PC di Alex: servono a fissare budget con margine 5–10×, non a
dichiarare MSPT veri (che restano da misurare con spark, §8.4).

| Operazione | Misurato | Note |
|---|---:|---|
| `recordOutcome` chiave esistente | **0,15 µs** | include sanitize stringhe + 2 hashmap |
| `preferenceFor` hit/miss | **0,02 µs** | sanitize + concat chiave + get |
| `feelingAbout` (scan 32 episodi) | 0,08 µs | lineare sugli episodi |
| `biasFor` completo | 0,18 µs | persona+luogo+danger+skill+preferenza |
| `advanceLivedDays(10 tick)` quasi piena | **2,35 µs** | decay di ~128 record, copie + `pow` |
| `DecisionEngine.decide` 8 candidate | 1,49 µs | il caso reale |
| `DecisionEngine.decide` 24 candidate | 4,77 µs | tetto candidate |
| `ExperienceMemory.toMap` quasi piena | **31,9 µs** | ~128 mappe + liste allocate |
| `ExperienceMemory.fromMap` | 14,6 µs | con clamp e riapplicazione caps |
| NBT stimato `ExperienceMemory` quasi piena | **~19,2 KB** | stima analitica §5.2, ±20% |
| NBT stimato a caps pieni (64 pref, 32 luoghi) | **~27,5 KB** | estrapolazione stessa formula |

Lettura: per think il learning costa ~**5–8 µs/NPC** (decide 1,5 + decay
memoria ~2,4–3,5 a pieno + decay spaziale + `dangerAt` scan ~64 record +
bias). A 30 NPC vicini: 30/14,5 ≈ **2,07 think/tick → ~0,012–0,017 ms/tick**,
cioè ~0,03% del budget da 50 ms. A 50 NPC: ~0,02–0,03 ms/tick. Anche con
un PC 10× più lento di questa VM si resta sotto 0,3 ms/tick. **Conclusione
operativa: nessun budget MSPT serio verrà mai sfondato dal learning
aritmetico; verrà sfondato da serializzazione a raffica, decay sincronizzati
o esplosione di chiavi** — ed è lì che vanno i tetti.

### 1.3 Bug semantico trovato: reward positivo sui fallimenti

`NpcBrainComponent.recordOutcome` mette il segno giusto
(`success ? +signed : -signed`, con commento che ricorda il vecchio bug).
Ma due call site diretti a `memory.recordOutcome` no:

- `NpcBrainComponent.recordMined`: fallimento → reward **+0,4**
  (successo +0,7). La preferenza `gather|log/stone` **sale anche quando il
  posto è vuoto**: l'NPC impara ad amare i posti esauriti.
- `NpcBrainComponent.recordWorkOutcome`: fallimento → **+0,35**
  (successo +0,65). `work|day` non può mai diventare negativa.

Gli altri call site diretti sono corretti (barca −0,7/−0,5, nuoto con
reward firmato da `WaterNavigation`). Questo è esattamente il tipo di bug
che un invariante di segno (§8.1, L-01) becca in un secondo e che in gioco
è invisibile per settimane. **Prima di qualsiasi tuning A/B va fissata la
convenzione unica**: `recordOutcome` riceve reward già firmato in [−1,1] e
`success` serve solo a contatori/skill; oppure riceve magnitudine e segno
lo mette lei. Una sola delle due, documentata, con test che la blinda.
(Qui non si tocca `src/`; è la prima voce del piano §10.)

### 1.4 Learning scritto ma non letto (write-only)

`preferenceFor` è consultata solo per `work|day/night` (candidata work in
`NpcBrainComponent.decide`) e `swim|crossing`. Tutte le altre preferenze
registrate (`gather`, `build`, `store`, `craft`, `cook`, `hunt`, `harvest`,
`milk`, `move|gate/blocked`, `avoid|fire/hazard`, `boat|…`, `role|…`)
**non influenzano nessuna decisione**. Idem `skillEfficiency`: letta solo
per `"work"`, mentre gli update scrivono skill `survival`, `nuoto`, ecc.
Inoltre solo la candidata work riceve `preferenceBias` (peso ×6 punti in
`DecisionEngine`, `memoryBias` ×8, `skillFit` ×6): le altre candidate
hanno bias 0, quindi la preferenza work può solo spingere/frenare il lavoro
contro alternative mai valutate dall'esperienza. E `consolidateOnSleep`
esiste ed è testato ma **non è mai chiamato in `src/`**.

Implicazione per perf/test: prima di allargare il learning, **misurare
read/write per chiave** (§7). Ogni chiave scritta e mai letta è NBT e
decay pagati per nulla; ogni chiave letta va collegata a una candidata
vera o rimossa dalla registrazione.

### 1.5 Altre fragilità rilevate

- `version=1` scritto in `toMap` di engine/memoria/spaziale/commitment e
  `NpcDataVersion=1` in `NpcEntity`: **nessun `fromMap`/`load` li legge**.
  La migrazione oggi è solo "chiavi assenti = default", che regge finché
  non cambia la semantica di una chiave esistente.
- I `caps` sono **salvati in NBT e vincono sulla config** al load
  (`ExperienceMemory.fromMap`): cambiare i caps in config non ha effetto
  sugli NPC esistenti, senza alcun avviso.
- `BrainNbt` supporta solo Int/Long/Double/Boolean/String/Map/List,
  tronca liste a 256 e stringhe a 256, ignora tipi ignoti: difensivo e
  buono, ma niente Float/Short/array → ogni numero è 4–8 byte + nome chiave
  ripetuto per record (§5.2).
- Decay a ogni think copia quasi ogni record (`new Preference(...)`,
  `new Person(...)`, `new Place(...)`, più `new ArrayList<>(persons.entrySet())`):
  a caps pieni ~164 allocazioni/think/NPC. A 30 NPC vicini ~340 alloc/tick,
  ~6.800/s: GC trascurabile, ma è lavoro O(caps) per un delta di 10 tick
  il cui effetto è ~0,00002 di decay preferenza. Spreco puro, eliminabile
  con decay lazy esatto (§3.3).
- Watchdog: misura il **periodo** tick (EMA, soglie 60/90 ms), non il
  lavoro MSPT — già segnalato in `PERFORMANCE_OTTIMIZZAZIONI.md`. Per i
  budget learning serve MSPT vero (`/tick query`, spark) [S1].

---

## 2. Budget numerici proposti

Principio game-AI classico: all'AI va una fetta fissa e piccola del frame,
decisioni a frequenza ridotta e sfalsate, movimento ogni tick [G1][G2].
Qui il "frame" è il tick server da **50 ms** (20 TPS; sopra, TPS cala) [S1],
e il target di progetto è MSPT medio ≤35 ms, p95 ≤45 ms a 30 NPC.

### 2.1 Budget MSPT del sottosistema learning

| Voce | 30 NPC vicini | 50 NPC vicini | Come si verifica |
|---|---:|---:|---|
| Learning totale medio | **≤0,10 ms/tick** | ≤0,20 ms/tick | spark profilo, classi `brain/`+`NpcBrainComponent` |
| Learning p95 tick | ≤0,25 ms | ≤0,40 ms | spark `--only-ticks-over 50` + tickmonitor |
| Spike singolo tick (no save) | ≤1,0 ms | ≤1,0 ms | tutti i think allineati post-reload |
| Serializzazione 1 NPC (toMap+BrainNbt) | ≤100 µs | ≤100 µs | micro-bench §8.3 (misurato toMap 32 µs) |
| Load 1 NPC (BrainNbt+fromMap) | ≤100 µs | ≤100 µs | micro-bench (misurato fromMap 15 µs) |
| Burst save 50 NPC stesso tick | ≤5 ms, **da evitare** | — | autosave/unload: §5.4 |

Il budget medio è ~6× il costo stimato attuale (§1.2): margine per
allargare candidate/contesti senza riprogettare, ma abbastanza stretto da
far suonare un allarme se qualcuno introduce una scan O(N²) o una query
mondo dentro un update reward. **Regola**: dentro `recordOutcome` e nelle
query bias **mai** `getBlockState`, query entità, pathfinding o IO. Il
reward si calcola da fatti già noti al call site (delta `ActionMetrics`,
esito azione), come già fa la vitalità con i crediti da contatori.

### 2.2 Budget per operazione e per frequenza

| Operazione | Budget | Frequenza max proposta |
|---|---:|---|
| `recordOutcome` (1 update) | ≤2 µs p95 | ≤4 update/think/NPC; oltre → aggrega (§3.2) |
| Query `preferenceFor`/`biasFor` | ≤1 µs | ≤8/think (una per candidata) |
| `decide` completo con bias | ≤20 µs/NPC | 1/think (già così) |
| Decay memoria+spaziale | ≤5 µs/think ammortizzato, oppure ≤200 µs 1×/giorno sfalsato | lazy o giornaliero (§3.3) |
| Consolidamento sonno | ≤50 µs | 1×/notte/NPC, sfalsato |
| Reward eventi registrati | — | soft cap **120/NPC/giorno vissuto** aggregati, non scartati |
| Episodi nuovi | — | 0–3/giorno attesi; allarme se >10/giorno/NPC |

Il soft cap giornaliero non è un limite CPU (120 × 0,15 µs = 18 µs/giorno)
ma **semantico**: oltre ~120 update/giorno sulla stessa manciata di chiavi,
alpha è già crollata e si sta farmando reward (es. un update per blocco
minato invece che per sessione di mining). Aggregare per
(azione, contesto) dentro il think/giorno con conteggio pesato conserva
l'informazione senza gonfiare `trials`.

### 2.3 Budget memoria e disco

| Voce | Target | Hard cap | Oggi (stima) |
|---|---:|---:|---|
| `ExperienceMemory` NBT/NPC | ≤16 KB | 24 KB | ~19 KB quasi piena, ~27,5 KB piena |
| Cervello totale NBT/NPC (memoria+spaziale+engine+commitment) | ≤32 KB p95 NPC anziano | 48 KB | ~45–55 KB a tutto pieno (stima) |
| Bacheca campo `SavedData` | ≤32 KB/campo | 48 KB | 64 luoghi + 32 rotte×8 waypoint |
| RAM heap/NPC (oggetti learning) | ≤128 KB | 256 KB | ~164 record + mappe: decine di KB |

50 NPC a cervello pieno = ~2,5 MB di NBT entità da serializzare/comprimere
nei chunk: non è un problema di disco, è un problema di **spike** se
autosave o unload li serializzano insieme (§5.4) e di tempi di load mondo.
Il target si raggiunge con encoding compatto (§5.3), non tagliando ricordi.

---

## 3. Scheduling: dove gira il learning nel tick

### 3.1 Già giusto, da non rompere

Think sfalsato con jitter (vicino 10+U[0,9], lontano 100+U[0,39]),
LOD per distanza 64 blocchi, movimento/pathfinding fuori dal think,
orologi solo vissuti con delta cappato. È il time-slicing classico:
decisioni poche volte al secondo, mai tutte insieme, urgenti (combattimento)
fuori dalla coda [G1][G2]. Da correggere solo l'allineamento post-reload:
al load `timersJittered=false` e il jitter si applica al primo think; se
50 NPC caricano nello stesso tick (chunk reload), i primi think possono
cadere insieme. Spike stimato 50×8 µs = 0,4 ms: dentro budget, ma lo
stagger deterministico da UUID (§6) lo elimina gratis:
`nextThink = now + interval + floorMod(uuidHash, interval)`.

### 3.2 Coda reward con aggregazione (differire, mai buttare)

Se in futuro i reward arrivano da molti sistemi (leader, economia,
commercio, famiglia), introdurre una coda per NPC:

- cap **64 voci**; chiave (azione, contesto, skill); voci uguali si
  **fondono**: somma reward pesata, conteggio, successi/fallimenti separati;
- drenaggio ≤4 voci/think in ordine di arrivo (o priorità: pericolo >
  bisogno > lavoro > sociale);
- overflow: si fonde nella voce esistente o si aggrega in "altro" per
  skill — **mai drop silenzioso**, contatore `rewardAggregated` in debug;
- la coda è **transiente** (non in NBT): a unload si drena tutta prima del
  save (≤64×0,15 µs ≈ 10 µs) o si accetta di perdere <1 think di reward,
  dichiarato e testato. Preferibile drenare: è gratis.

Questo rende il costo per think **deterministico e limitato** anche se un
sistema impazzisce e genera 1.000 eventi/tick — il budget è in unità di
lavoro, non in nanosecondi, quindi identico su ogni PC e in A/B.

### 3.3 Decay lazy esatto (la sola ottimizzazione che vale la pena)

Il decay esponenziale è componibile: `v·0,5^(Δ1/H)·0,5^(Δ2/H) = v·0,5^((Δ1+Δ2)/H)`.
Quindi per preferenze/persone si può **non** aggiornare nulla a ogni think:
si salva `lastUsedDay`/`lastSeenDay` (già presenti) e si applica il decay
**in lettura** con Δ = livedDay − lastUsed. Risultato matematicamente
identico, costo O(1) invece di O(caps), zero copie di record. Attenzioni:

- potatura (|value|<0,02 e >30 giorni) e dimenticanza persone diventano
  pigre: si applicano quando la voce è toccata o nel consolidamento
  notturno sfalsato — timing di potatura ±1 giorno, irrilevante;
- skill (ruggine lineare con pavimento) e luoghi (forza/danger con
  soglie) sono lazy-abili allo stesso modo, ma con più casi limite:
  farli in un secondo passo con test di equivalenza (§8.1, L-09);
- `advanceLivedDays` resta come avanzamento orologio O(1); il decay
  fisico completo si fa **1×/giorno vissuto sfalsato da UUID**
  (`floorMod(uuidHash, 24000)`, pattern già usato per il controllo
  famiglia) come rete di sicurezza e per la potatura.

Effetto atteso: costo learning/think da ~5–8 µs a ~2–3 µs, allocazioni
quasi zero. Non è necessario per MSPT; è necessario per poter alzare i
caps un domani senza pagare O(caps) a ogni pensiero.

### 3.4 Cosa NON fare

- **Niente thread/async per il learning**: update da 0,15 µs, stato
  mutabile condiviso con l'entità, determinismo da buttare. L'unico lavoro
  async sensato nel progetto resta worldgen/pregen.
- **Niente budget wall-clock che scarta decisioni** (§0.3). Lo scheduler
  cognitivo adattivo già progettato in `perf_analysis/05_ricerca_web.md`
  può rimandare P2/P3 (sociale/economico/consolidamento), ma P0/P1 e gli
  update reward si aggregano, non si perdono.
- **Niente riduzione caps/frequenze per "performance"** senza misura
  spark che incolpi il learning: violerebbe il vincolo di Alex (niente
  riduzione di complessità) per un guadagno stimato <0,05 ms/tick.

---

## 4. Caps e tassonomia delle chiavi

Il rischio vero non è il cap 64, è **cosa ci entra**. Oggi azione/contesto
sono stringhe libere sanitize a 48 caratteri: `role|<ruolo>`,
`gather|<kind>`, contesti da item/bioma/nome farebbero esplodere le chiavi
distinte, il cap evicterebbe in continuazione (eviction O(64) è gratis,
ma il **thrash semantico** no: la preferenza utile viene buttata prima di
consolidarsi e `trials` riparte da zero).

Regole proposte:

1. **Tassonomia chiusa e versionata**: azioni canoniche ≤24
   (`gather, build, store, craft, cook, hunt, harvest, milk, move, avoid,
   swim, boat, work, trade, help, fight, flee, sleep, eat, explore, …`),
   contesti canonici ≤16 (`day, night, log, stone, iron, food, chest,
   gate, blocked, fire, hazard, crossing, home, camp, …`). Teorico
   24×16=384 > cap 64: il cap resta il working set personale, ed è giusto
   così — un NPC ricorda bene ciò che fa davvero.
2. **Codici interi, non stringhe, in NBT** (§5.3): azione/contesto/skill
   come `detailCode` già fa `SpatialMemory`. Stringhe solo in debug/log.
   Chiave ignota in load → voce scartata con contatore, mai crash.
3. **Eviction consapevole**: score attuale
   `|value|·10 + trials − età·0,2` è ragionevole; aggiungere protezione
   per voci con |value| alto e trials bassi (lezione forte recente, es.
   pericolo) e mai evictare pinned/debito (persone: già così).
4. **Metriche di salute caps** in debug (§7): occupazione %, eviction/giorno
   (target <5/NPC/giorno; sopra = tassonomia troppo larga o cap da alzare
   consapevolmente), hit-rate letture, chiavi write-only.
5. **Caps da config, non da NBT**: al load i caps salvati sono solo un
   hint di migrazione; vince la config corrente (con clamp hard esistenti).
   Se la config abbassa un cap, l'eccesso si pota con la stessa eviction,
   loggato una volta. Preset hardware: leggero/equilibrato/spinto possono
   cambiare **frequenza decay/consolidamento**, non i caps — la memoria
   di un NPC non deve dipendere dal PC su cui è nato.

---

## 5. Persistenza NBT

### 5.1 Dove vive cosa (confermare l'esistente)

| Stato | Casa | Perché |
|---|---|---|
| Preferenze/skill/episodi/persone/luoghi personali | NBT entità (`NpcBrainMemory`) | segue l'NPC tra chunk/dimensioni, muore con lui |
| Memoria spaziale personale | NBT entità (`NpcSpatialMemory`) | idem |
| Engine/commitment/goal | NBT entità | ripresa coerente dopo reload |
| Bacheca spaziale campo, registro campi, business, cultura | `SavedData` (`npclife_camps`) | condiviso, sopravvive ai singoli NPC |
| Code reward, contatori debug, cache bias | transiente | ricostruibile, mai in NBT |
| Aggregati A/B/telemetria | file JSON in `server_test/` o log | fuori dal mondo, mai nel save |

Fabric Saved Data è la soluzione vanilla per dati di livello serializzati
in NBT via Codec, con `setDirty()` a ogni mutazione [F2]; `CampRegistry`
lo fa già (`spatialBoardChanged()`, `businessChanged()`, ecc.) — da
auditare che **ogni** mutazione della bacheca chiami `setDirty` (il decay
bacheca lo fa solo se Δ≥100 tick: perdita max ~5 s di decay a crash,
accettabile e già dichiarato nel codice). Data Attachments [F1] restano
un'alternativa futura per dati su entità altrui (player), non per i nostri
NPC che hanno già `addAdditionalSaveData`/`readAdditionalSaveData`.

### 5.2 Quanto costa oggi il formato verboso

Stima analitica NBT non compresso (tag = 1 byte tipo + 2 byte lunghezza
nome + nome + payload; int 4, double/long 8, boolean 1, string 2+len [N1]):

- 1 preferenza: chiavi `action/context/value/trials/successes/failures/lastUsed`
  ≈ **102 byte** di cui ~55 di soli nomi chiave;
- 1 luogo: 14 campi ≈ **185 byte**; 1 episodio ≈ 190; 1 persona ≈ 170;
  1 skill ≈ 130.
- Totale quasi pieno misurato via mappa: **~19,2 KB**; a caps pieni
  (32+32+24+12+64=164 record) **~27,5 KB** solo `ExperienceMemory`.
  Cervello intero a tutto pieno: **~45–55 KB/NPC** (spaziale con rotte e
  waypoint è l'altra metà).

La compressione gzip dei chunk riduce molto (nomi ripetuti), quindi il
disco non è il problema: lo sono **tempo di serializzazione** (toMap
32 µs + conversione `BrainNbt` + scrittura tag) e **allocazioni** a ogni
save, moltiplicati per gli NPC nel chunk.

### 5.3 Encoding compatto v2 (quando si tocca il formato)

Obiettivo §2.3 senza perdere un ricordo:

1. **Chiavi corte** (1–2 caratteri) nei record lista: risparmio stimato
   ~35–40% (~27,5 → ~17 KB). Leggibilità NBT sacrificata, compensata da
   debug command (§7) — l'NBT non è un'interfaccia utente.
2. **Omettere i default**: campi zero/false/assenti non scritti
   (`hasPos=false`, `detail=0`, `debt=0`, `dim=0`…): −10–20% tipico.
3. **Quantizzare i double**: `value` preferenza in milliunità int
   (−1000..1000), `strength` in permille, `livedDay` già double necessario
   ma `lastUsed` può essere int giorni×100. Precisione persa <0,001:
   sotto il rumore di alpha. (Float in NBT richiederebbe estendere
   `BrainNbt`/`BrainCodec`: possibile, ma int quantizzato resta nel
   contratto primitivo attuale.)
4. **Codici interi per enum/stringhe canoniche** (§4.2): `kind`/`source`
   già salvati come nome stringa (stabile se l'enum si riordina: scelta
   giusta da tenere per episodi/luoghi; per azione/contesto tassonomia
   chiusa versionata il codice è sicuro).
5. **Non salvare `caps`** (§4.5) e non salvare liste vuote.

Con 1+2+3: `ExperienceMemory` piena ≈ **12–15 KB**, dentro target.
Migrazione: `version` finalmente letta; v1 (verboso) → v2 (compatto) in
load, riscrittura v2 al primo save; fixture NBT v1 nei test (§8.2).
Downgrade: una build vecchia che carica v2 ignora le chiavi corte e
**perde** la memoria al resave — da dichiarare nelle note di rilascio e,
se si vuole essere gentili, scrivere v1 finché `NpcDataVersion` non sale
per decisione esplicita.

### 5.4 Spike di save e load

- **Autosave vanilla** (default ~5 min) e unload chunk serializzano le
  entità del chunk insieme: 10 NPC/campo × ~50–100 µs di solo learning
  = 0,5–1 ms; 50 NPC nello stesso tick = 2,5–5 ms. Dentro budget se è
  l'unico spike, visibile se coincide con fondazione/pregen. Mitigazioni
  in ordine: encoding compatto, niente toMap se nulla è cambiato dal
  primo save (dirty flag per NPC: il decay lazy rende "cambiato" raro e
  onesto), mai serializzare per debug/log.
- **Load**: `fromMap` 15 µs + `BrainNbt.fromTag` simile; 50 NPC che
  rientrano = ~1,5 ms spalmati sui tick di caricamento chunk. Il rischio
  load non è CPU ma **dati sporchi**: già gestito con clamp/sanitize/
  caps riapplicati; manca il fuzz test (§8.2).
- **Crash/kill**: si perde al massimo dall'ultimo autosave, come tutto
  Minecraft. Il learning non deve introdurre IO proprio (niente file
  laterali per NPC): un solo canale di persistenza = un solo modo di
  perdere dati, già compreso dal giocatore.

### 5.5 Regole di scrittura (checklist per chi implementa)

- [ ] Ogni nuovo campo: default sensato se assente (vecchi save), clamp in
      load, mai fidarsi del tipo NBT (int al posto di double ecc.).
- [ ] `version` letta e switchata; versione futura ignota → carica ciò
      che capisce, logga una volta, non azzera.
- [ ] Liste cappate in scrittura **e** lettura (già: 256 in `BrainNbt`,
      caps in `fromMap`); stringhe cappate; NaN/Infinity → fallback
      (già in `BrainCodec`/`BrainNbt`).
- [ ] Niente riferimenti a entità/BlockPos mutabili nello stato salvato:
      solo UUID/coordinate/codici (come ora).
- [ ] Stato statico mai portatore di learning tra mondi (reset a
      `SERVER_STARTING`, pattern `ServerWatchdog.reset()`).
- [ ] Round-trip test per ogni campo nuovo (§8.1 L-07) prima del merge.

---

## 6. Determinismo e seed

Stato attuale, già migliore della media: rumore decisionale e scelta tra
candidate vicine sono **hash deterministici** di
`seed(UUID MSB) ^ candidateId ^ dayBucket/decisionCount`
(`DecisionEngine.deterministicNoise`, `pickAmongClose`), `decisionCount` e
`livedTick` persistiti, `String.hashCode` stabile per specifica Java.
Quindi stessa sequenza di candidate+contesti ⇒ stesse decisioni, anche
dopo reload. Buchi:

1. **Jitter think da `this.random`** (RandomSource entità, non seminato
   per NPC né persistito): la *tempistica* non è riproducibile, e ogni
   altro uso di `random` sposta la sequenza. Per A/B e replay: jitter e
   qualsiasi draw di esplorazione da **stream hash dedicato**
   `mix(uuidMsb ^ uuidLsb, streamId, counter)` con counter persistito
   (riusare `decisionCount` dove basta). Mai `Math.random`,
   `ThreadLocalRandom`, `UUID.randomUUID` nei percorsi learning/decisione
   (uno c'è nel fallback caravan al load: fuori dal learning, ma da
   sapere in replay).
2. **Ordine candidate**: la lista è costruita in ordine fisso in
   `NpcBrainComponent`, ma `bands` è una `HashMap` (solo lookup: ok) e
   l'eviction tie-break dipende dall'ordine di inserzione `LinkedHashMap`
   (persistito: ok). Regola: prima di scelte con pareggio, ordinare per
   id canonico o tie-break su hash(id) — mai su ordine di iterazione di
   `HashMap`/`HashSet`.
3. **Floating point**: `Math.pow/exp` possono differire di 1 ulp tra
   piattaforme/JVM; irrilevante in gioco, rilevante per replay bit-exact
   cross-machine. Per i test di replay usare tolleranza 1e-9 sui valori e
   uguaglianza esatta su scelte/contatori; `StrictMath` solo se un giorno
   serve replay bit-exact (costo trascurabile a queste frequenze).
4. **Accumulo `livedDay` double** a frazioni di think (10/24000): l'errore
   dipende dalla cadenza think (vicino vs lontano) → decay leggermente
   diverso a parità di giorni vissuti. Con decay lazy da `lastUsedDay`
   l'errore resta ma è limitato e monotono; alternativa pulita: orologio
   in **tick vissuti long** ovunque e giorni derivati in lettura.
   `DecisionEngine` e vitalità già ragionano in tick: allineare la memoria.
5. **Tempo vissuto cappato** (delta decide ≤400 tick, decay ≤1 giorno/
   chiamata): chunk scaricato = pausa, niente catch-up — è la regola di
   Alex, ma va **testata** come invariante (L-08), perché un refactor che
   usa `gameTime` la romperebbe in silenzio. Idem vitalità: gap cappato,
   vecchi save senza chiavi = timer pieno (`VITALITA.md`).
6. **Seed di mondo**: non usarlo per il learning personale (un NPC
   spostato in un altro mondo deve restare se stesso); usarlo solo per
   contenuti di mondo (campi, cultura — già così). Identità NPC = UUID.

Esplorazione (se si aggiunge ε-greedy/UCB sopra le preferenze [B1]):
draw da stream hash §6.1, ε o bonus UCB `c·sqrt(ln t / trials)` calcolato
da contatori persistiti (`trials`, `decisionCount`): riproducibile,
riavviabile, A/B-abile. UCB è preferibile a ε-greedy qui: esplora dove
l'incertezza è alta invece che a caso, e non richiede un RNG di stato.
Attenzione: con cap 64 e tassonomia §4, le braccia mai provate non hanno
voce in mappa — il bonus va calcolato per le candidate presenti con
`trials=0`, non solo per le voci esistenti.

---

## 7. Osservabilità debug

Oggi `/npc debug camp` mostra obiettivo/incarico/ruolo/leader/vitalità/
`ActionMetrics`/memoria spaziale, ma **nulla del learning**: impossibile
rispondere a "perché ha scelto questo?" o "sta imparando?". Proposta,
tutto a costo zero quando non invocato (niente stringhe costruite a ogni
think, pattern già usato per la targhetta):

### 7.1 Riga compatta in `/npc debug camp`

```
learn[pref:23/64 skill:5/12 ep:9 evict/g:0 upd/g:37 ultimo:gather|log+0.70
      top:work|day+0.62,gather|log+0.48 fondo:avoid|fire-0.71 nbt:~14KB]
```

Campi: occupazione caps, eviction e update dell'ultimo giorno vissuto
(contatori transienti azzerati a mezzanotte vissuta), ultimo reward con
segno, top-2/bottom-1 preferenze, stima byte NBT cervello. Il parser di
`distant_proof.py` già tollera campi opzionali cercati per nome: aggiungere
`learn[...]` non rompe la prova distante.

### 7.2 Comando dedicato `/npc debug learn` (permesso 2, come debug camp)

Per NPC entro 64 blocchi (o argomento nome/UUID corto): tabella
preferenze (azione, contesto, valore, trials, successi/fallimenti,
ultimo uso giorni fa), skill (livello, picco, pratica), episodi recenti,
bias scomposto dell'ultima decisione (`MemoryBias` ha già
person/place/danger/skillFit/preference: esporlo è gratis), parametri
effettivi (alpha corrente per la chiave top, ε/UCB se presente).
Formato una riga per voce, token senza spazi: parsabile da script.

### 7.3 Contatori e log

- Contatori transienti per NPC: `rewardUpdates`, `rewardAggregated`,
  `evictions`, `preferenceReads`, `preferenceReadHits`, per chiave
  read/write solo in modalità debug (mappa cappata, mai in produzione
  sempre accesa se costa: è ~1 hashmap in più per update, accettabile
  ma da spegnere di default).
- Log solo su soglie: prima eviction del giorno, preferenza che supera
  |0,8|, skill che supera 50/80, caps pieni, NBT sopra hard cap.
  Mai log per update (a 37 update/giorno/NPC × 50 NPC è spam che costa
  IO nel tick).
- Export A/B: comando o flag che a fine scenario headless scrive JSON
  con snapshot learning per NPC + `ActionMetrics` + parametri config
  effettivi + seed mondo. È l'artefatto che rende l'A/B confrontabile
  (§9); senza, ogni tuning è opinione.

### 7.4 Vitalità come modello

`VITALITA.md` è il pattern da copiare per ogni sistema learning nuovo:
stato in debug (`vitalita=4.2g(84%) banda=OK`), avvisi mai silenziosi a
soglia, config con clamp sicuri e valori sporchi mai crash, logica pura
separata (`VitalityTimer`) con test di scenari, protezioni anti-bug
dichiarate. Il learning deve avere lo stesso contratto: **mai punire un
NPC per un bug del sistema** (reward da obiettivo impossibile = segnale
sul sistema obiettivi, non sull'NPC; cfr. pausa vitalità su obiettivo
bloccato).

---

## 8. Piano test

Piramide coerente con `research_generale/04_test_automatici.md` (L1 unit
puri, L2 property, L3 GameTest, L4 simulazione headless) e con lo stile
del repo: harness `main` puri in `tools/` compilati col solo JDK, niente
dipendenze nuove finché non servono. Fabric documenta unit test con
Fabric Loader JUnit e GameTest per gameplay [F3], ma le doc correnti sono
per versioni più nuove della 1.21.1: per i GameTest valgono le trappole
di versione già verificate in `research_generale/04` §2. Il learning è
logica pura: **L1/L2 coprono il 90% del rischio**; L3/L4 verificano
integrazione e persistenza vera.

### 8.1 L1 — Invarianti puri learning (nuovo `tools/learning/` proposto)

Ogni invariante è un `check` in stile `BrainTestMain` (829 righe, già
copre decisione/memoria/serializzazione: estendere, non duplicare).

| ID | Invariante | Perché |
|---|---|---|
| L-01 | **Segno**: reward negativo ⇒ value non sale; positivo ⇒ non scende; fallimento via ogni call site pubblico ⇒ preferenza non sale | becca §1.3 |
| L-02 | **Bound**: value∈[−1,1], skill∈[0,100], strength∈[0,1], trust∈[0,100] dopo qualsiasi sequenza, inclusi reward NaN/±∞/1e9 | clamp totali |
| L-03 | **Alpha decrescente**: a parità di reward, |Δvalue| cala con trials; dopo 200 successi identici value→reward entro ε dichiarato | convergenza bandit |
| L-04 | **Caps**: dopo 10.000 inserimenti distinti ogni magazzino ≤ cap; pinned/debito mai evictati; eviction sceglie la voce con score minimo | §4 |
| L-05 | **Anti-farm**: osservazione ≤1,5 skill/giorno; update aggregati conservano somma e conteggi | §3.2 |
| L-06 | **Decay monotono**: senza nuovi eventi, |value|/gratitudine/danger non crescono mai; emivite rispettate entro tolleranza (21g preferenze, 3g danger…) | niente ricordi che si rafforzano da soli |
| L-07 | **Round-trip**: `fromMap(toMap(m))` = m campo per campo (tolleranza 1e-9 double, esatto contatori); `findNonPrimitive(toMap)==null` | persistenza |
| L-08 | **Niente catch-up**: `advanceLivedDays(0/negativo)` = no-op; delta>1 cappato; stato identico se il tempo mondo avanza senza chiamate vissute | regola Alex |
| L-09 | **Decay lazy ≡ decay fisico** (se introdotto §3.3): sequenze casuali di advance/read danno stessi valori entro 1e-9 | refactor sicuro |
| L-10 | **Determinismo replay**: stessa sequenza (contesti, candidate, reward, seed) ⇒ stesse scelte e stesso stato finale; reload a metà sequenza (toMap/fromMap) non cambia il seguito | §6 |
| L-11 | **Esplorazione** (se UCB/ε): braccio mai provato ha bonus max; bonus cala con trials; frequenza esplorazione su 100k draw entro banda statistica dichiarata, seed fisso | [B1] |
| L-12 | **Config sporca**: alpha/ε/caps NaN, negativi, enormi ⇒ clamp, mai crash, mai learning invertito | pattern vitalità |

### 8.2 L2 — Property/stateful e fuzz NBT

- **Stateful con seed**: generatore di sequenze di operazioni
  (recordOutcome/recordEpisode/recordHelp/advance/consolidate/save/load)
  con `SplittableRandom(seedFisso)`, 10.000 op × 20 seed, invarianti
  L-02/L-04/L-06 verificati **dopo ogni op**. Hand-rolled nello stile repo
  prima di introdurre jqwik; jqwik (property + shrinking + seed
  riproducibile [P1]) diventa conveniente se/quando si passa a JUnit 5
  con Fabric Loader JUnit [F3].
- **Fuzz mappe NBT**: mappe casuali con tipi sbagliati, chiavi mancanti,
  liste enormi (10.000 voci), stringhe da 10 KB, double NaN, version
  assente/1/999: `fromMap` non crasha mai, rispetta caps, e
  `toMap(fromMap(sporco))` è stabile (idempotenza).
- **Fixture migrazione**: NBT v1 reale salvato da un mondo di test
  (file in `tools/learning/fixtures/`), caricato a ogni run; quando
  arriverà v2 (§5.3), fixture v1→v2 con valori attesi espliciti.
- **Regressioni dal playtest**: ogni bug learning visto in gioco diventa
  prima un invariante/scenario L1, poi il fix (tabella operativa già in
  `research_generale/04` §8).

### 8.3 L1b — Micro-benchmark con gate relativo

Harness tipo §1.2 ma ripetibile in repo (`tools/learning/BenchMain`):
warmup, best/mediana di N round, operazioni a caps pieni (worst case, non
memoria vuota). Gate **relativo** (regressione >+30% sulla stessa macchina
= indagine), mai assoluto in CI (macchine diverse). Se si adotta JMH in
futuro: `-prof gc` per allocazioni/think, obiettivo decay lazy ≈0 alloc.
Budget assoluti §2.1 si verificano sul PC di Alex con spark, non in CI.

### 8.4 L3/L4 — Integrazione headless e misura MSPT vera

Estendere `server_test/distant_proof.py` (già: campo distante, tick
sprint a fette, delta `ActionMetrics`, riavvio/persistenza, superflat):

1. **Persistenza learning**: snapshot `learn[...]` prima/dopo riavvio
   identico (valori entro tolleranza, contatori esatti); chunk unload
   prolungato ⇒ `livedDay`/preferenze invariati (niente catch-up in vivo).
2. **Scenario apprendimento**: campo con risorsa che si esaurisce
   (alberi finiti) ⇒ preferenza `gather|log` cala o il posto viene
   dimenticato e gli NPC si spostano; assert su delta, non su valori
   assoluti fragili.
3. **Scala**: 10/30/50 NPC vicini, giorno+notte, `/tick query` per
   MSPT medio/percentili vanilla e, con spark nel server di test,
   profilo 120 s + `--only-ticks-over 50` [S1]; confronto con budget
   §2.1 e criteri esistenti (medio ≤35, p95 ≤45 a 30 NPC). Artefatti:
   log, JSON snapshot, `.sparkprofile` salvato in locale.
4. **Autosave spike**: forzare save con 50 NPC a memoria piena, misurare
   tick peggiore; obiettivo §2.1 burst ≤5 ms o encoding compatto prima
   di alzare la popolazione.
5. **GameTest** solo per ciò che L4 non isola (es. reward da deposito
   cassa vero, sonno→consolidamento): pochi, piccoli, timeout stretti,
   secondo le trappole 1.21.1 già documentate.

### 8.5 Cosa non testare (per non sprecare minuti CI)

FPS/rendering skin (client, altro topic), pathfinding in L1 (serve mondo),
valori assoluti di preferenza dopo giorni simulati senza seed fissato
(fragili), MSPT assoluto in CI. Il playtest di Alex resta il giudice del
"si sente vivo"; i test devono solo garantire che non sia rotto, fermo o
che impari il contrario.

---

## 9. A/B tuning dei parametri

Parametri candidati (oggi hardcoded o impliciti; da esporre in config con
clamp prima di tararli, pattern `vitality*`):

| Parametro | Oggi | Range A/B sensato | Effetto atteso |
|---|---:|---:|---|
| alpha base | 0,15 | 0,05 / 0,15 / 0,30 | velocità apprendimento vs rumore |
| alpha decay trials | 0,02 | 0 / 0,02 / 0,05 | plasticità a lungo termine |
| emivita preferenze | 21 g | 7 / 21 / 60 g | dimenticanza stagionale |
| peso preferenceBias | ×6 punti | 0 / 3 / 6 / 12 | quanto l'esperienza sposta le scelte |
| peso memoryBias | ×8 punti | 0 / 8 / 16 | episodi/luoghi vs bisogni |
| reward magnitudine | 0,3–0,9 per azione | scala ×0,5 / ×1 / ×2 | separazione tra azioni |
| skill gain successo/fallimento | 1,6 / 0,5 | 0,8/0,25 · 1,6/0,5 · 3,2/1,0 | velocità maestria |
| salienza episodio | 55 | 40 / 55 / 70 | densità memoria narrativa |
| UCB c (se aggiunto) | — | 0 / 0,5 / 1,0 / 2,0 | esplorazione |
| caps preferenze | 64 | 32 / 64 / 128 | working set vs thrash |

Metodo (per non tarare a sensazione):

1. **Prima il simulatore puro**: sequenze sintetiche di contesti/reward
   con verità nota (es. due posti, uno si esaurisce al giorno 5) —
   misura tempo di adattamento, regret cumulato [B1], entropia scelte.
   1.000 run × seed in secondi, zero Minecraft. Qui si scartano i
   parametri assurdi.
2. **Poi A/B appaiato headless**: stesso seed mondo, stessa config tranne
   **un** parametro (o fattoriale 2×2 alpha×pesoBias), N≥10 seed per
   braccio, 3 giorni vissuti via tick sprint, scenario `distant_proof`
   esteso §8.4. Metriche primarie pre-registrate: azioni utili/giorno
   (`ActionMetrics` delta), morti/vitalità bassa, NPC bloccati
   (detector esistente), success rate per azione, entropia preferenze,
   eviction/giorno. MSPT come vincolo, non come obiettivo.
3. **Statistica onesta**: differenze appaiate per seed, mediana e
   intervallo bootstrap; con N=10 si vedono solo effetti grandi — dirlo.
   Niente cherry-picking del seed bello; tutti i run negli artefatti.
4. **Un parametro alla volta in gioco**: il vincitore headless va ad Alex
   con diff di config e cosa dovrebbe notare; il suo verdetto visivo
   chiude il giro. Silenzio ≠ sì: niente default cambiati senza ok.
5. **Guardrail sempre attivi in A/B**: invarianti L-01..L-12 verdi,
   budget §2 rispettati, nessuna morte vitalità aggiuntiva, nessun
   aumento NPC bloccati. Un parametro che migliora le azioni/giorno
   peggiorando i bloccati è bocciato.

Trappole note: reward hacking (NPC che ripete l'azione più premiata
invece di quella utile — si vede da entropia crollata + metriche piatte),
feedback loop preferenza→scelta→reward sulla stessa chiave (serve
esplorazione UCB o bias cappato), confronto tra mondi con seed diversi
(varianza mondo >> effetto parametro), tuning su un solo campo/seed.

---

## 10. Piano d'azione ordinato (per l'integrazione, non eseguito qui)

1. **Fix segno reward** (§1.3) + invariante L-01. Costo: minuti. Sblocca
   qualsiasi tuning sensato.
2. **Osservabilità minima**: riga `learn[...]` in debug camp + contatori
   update/eviction/read-hit (§7.1, §7.3). Senza, ogni passo dopo è cieco.
3. **Collegare o rimuovere le preferenze write-only** (§1.4): bias per
   candidata vera (gather/build/store/…) o stop registrazione. Decisione
   di design da portare ad Alex con i dati read/write.
4. **Test L1/L2 learning** (§8.1–8.2) in `tools/learning/`, inclusi fuzz
   NBT e fixture v1. Gate a ogni push come gli altri `tools/*`.
5. **Decay lazy + orologio tick long** (§3.3, §6.4) con test equivalenza
   L-09. Rende i caps alzabili e azzera le allocazioni/think.
6. **Misura MSPT vera con Alex** (checklist esistente + §8.4): spark a
   10/30/50 NPC, verifica budget §2.1, spike autosave. Solo dopo,
   eventuali ottimizzazioni ulteriori.
7. **Encoding NBT v2 compatto + version letta + caps da config**
   (§5.3, §4.5) con fixture migrazione. Prima di alzare popolazione/caps.
8. **Tassonomia chiusa azioni/contesti** (§4) con codici interi, quando si
   aggiungono nuove sorgenti reward (leader/economia/commercio).
9. **Esplorazione UCB deterministica** (§6) solo se i dati mostrano
   lock-in su azioni mediocri; A/B §9 prima del default.
10. **Consolidamento sonno collegato** (`consolidateOnSleep` mai chiamato)
    con qualità sonno vera e test L4 notte.

Rischi dichiarati: encoding v2 rompe downgrade (mitigato §5.3); decay
lazy cambia timing potatura (mitigato L-09 + consolidamento notturno);
A/B headless con tick sprint non rappresenta il gioco col player vicino
(LOD diverso: ripetere il vincitore in scenario vicino); budget §2
tarati su VM, da confermare sul PC di Alex prima di farne gate rigidi.

---

## 11. Fonti

Interne: `PERFORMANCE_OTTIMIZZAZIONI.md`, `VITALITA.md`,
`research_generale/04_test_automatici.md`, `05_performance_mondo.md`,
`perf_analysis/05_ricerca_web.md`, `audit_esterna/01_stato_serializzazione.md`,
`04_invarianti.md`, codice e test citati in testa. Micro-benchmark §1.2:
misura propria su questa VM (JDK 21.0.13, classi pure `brain/`), harness
temporaneo fuori da `src/`; stime NBT §5.2 analitiche dalla specifica tag.

Web (consultate 2026-12-29; attenzione alle versioni: progetto su 1.21.1):

- [F1] Fabric Documentation — Data Attachments (API sperimentale in
  1.21.1, persistenza via Codec): https://docs.fabricmc.net/develop/serialization/data-attachments
- [F2] Fabric Documentation — Saved Data (`setDirty`, NBT+Codec; pagina
  per 1.21.10, principio valido anche prima):
  https://docs.fabricmc.net/1.21.10/develop/serialization/saved-data
- [F3] Fabric Documentation — Automated Testing (Fabric Loader JUnit,
  GameTest; pagina per 1.21.8, per 1.21.1 vedi ricerca interna):
  https://docs.fabricmc.net/1.21.8/develop/automatic-testing
- [S1] spark — The Tick Loop (20 TPS, 50 ms/tick, MSPT min/mediana/p95/max,
  sleep come headroom): https://spark.lucko.me/docs/guides/The-tick-loop
- [G1] Game dev field guide — Time slicing (bucket di pensiero, urgenti
  fuori coda, budget in ms): https://kevintngo.github.io/game-dev-guide/concepts/time-slicing/
- [G2] Field Notes: Performance — Game AI (budget AI, worst frame,
  time-slice query, stagger+LOD): https://calculator-toolbox.com/apps/learn/game-ai/field-notes-performance/
- [B1] Sutton & Barto cap. 2 riassunto — bandit, ε-greedy, UCB,
  `Q ← Q + α(R − Q)`, regret: https://shivam2003.com/posts/rlai-2-multi-armed-bandits
- [P1] Property-based testing con jqwik (invarianti, round-trip,
  stateful, shrinking, seed): https://www.trinitylogic.co.uk/blog/property-based-testing-jqwik-java/
- [N1] NBT — specifica tag (tipi, payload, liste omogenee, compound):
  https://c4k3.github.io/wiki.vg/NBT.html
