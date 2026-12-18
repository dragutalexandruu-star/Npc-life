# NPC Life — QA performance e design (nuova direzione)

> Revisione di `README.md`, `QA_E_INSTALLAZIONE.md` e del codice in
> `src/main/java/it/alex/npclife/` (`NpcEntity.java`, `NpcLifeMod.java`,
> `CampManager.java`, `CampRegistry.java`, `NpcLifeConfig.java`, più il renderer
> client), per Minecraft **1.21.1 + Fabric, mappings Mojang**.
> Nessun codice è stato modificato: questo documento dice cosa rischia di
> rallentare il gioco, quali limiti tenere di default su un PC modesto, come
> provare tutto in gioco e quali errori di compilazione si vedono già leggendo.
> Nota: il codice è stato letto mentre la nuova direzione veniva implementata;
> i riferimenti di riga valgono per la versione letta in questa revisione.

## Verdetto in breve

La nuova direzione è quella giusta ed è già in gran parte nel codice:

1. **Catch-up del tempo passato rimosso** — niente più burst di costruzioni al
   ritorno del player. Chi è in chunk scaricati è in pausa, come i villager
   vanilla. Resta solo una flag morta `catchUpEnabled` in config
   (`NpcLifeConfig.java:61-63`): da togliere, crea solo confusione.
2. **Accampamenti durante l'esplorazione** (`CampManager`): piccoli, appena
   cominciati (tenda, falò, 2-4 NPC), solo in chunk già caricati, con distanza
   minima tra campi e registro persistente (`CampRegistry`). Buona base;
   mancano tetto totale campi, budget di piazzamento e protezione anti-pop-in
   (§2.5).
3. **Vita graduale**: intervalli di costruzione allungati (600-1199 tick), ma la
   **casa 5×5 nasce ancora intera in un tick** (~98 `setBlock`, §2.2).
4. **LOD a due fasce** (vicino ≤64 / lontano >64, pensiero 10-19 vs 100-139
   tick): direzione giusta, ma lontano si costruisce ancora a pieno ritmo
   relativo e i goal vanilla tickano sempre (§2.4).
5. **Forceload opzionale, default OFF**, con tetto campi — ma i tetti di config
   permettono molto più del sicuro (§2.6, §4).
6. **Migrazioni a piedi** in uscita e in entrata: bene l'idea; da correggere
   frequenza arrivi, target di migrazione in chunk scaricati e assenza di un
   tetto globale di migrazioni contemporanee (§2.7).

Priorità: **P0** = prima di qualsiasi test serio (errore di compilazione §6.1,
letture/scritture in chunk scaricati §2.3, burst casa §2.2). **P1** = prima di
dirla giocabile su PC modesto (budget `setBlock`/pathfinding, tetti globali,
frequenza arrivi, pop-in). **P2** = rifiniture.

---

## 1. Stato attuale vs obiettivo

| Pezzo | Stato nel codice | Gap principale |
|---|---|---|
| Niente catch-up | ✅ rimosso da `NpcEntity` | Flag `catchUpEnabled` morta in config |
| Campi in esplorazione | ✅ `CampManager.trySpawnCampNear`, solo chunk caricati (`hasChunkAt`), registro persistente | Niente tetto totale campi; nascita = fino a ~47 `setBlock` in un tick; possibile pop-in a 56-88 blocchi in vista |
| Vita graduale | ⚠️ intervalli lunghi, opere piccole singole | Casa istantanea ~98 `setBlock`; tetti per NPC, non per campo |
| LOD | ⚠️ due fasce, pensiero raro da lontano, niente wander/saluti da lontano | Da lontano si costruisce/pianta ancora; goal vanilla sempre attivi; niente fascia media né tetto globale AI completa; niente isteresi |
| Forceload limitato | ⚠️ default OFF, raggio 0 (1 chunk), tetto 3 campi | Config permette fino a 16 campi × 5×5 chunk; scelta "primi 3 scoperti", non il campo di casa; cambio raggio lascia chunk forzati residui |
| Migrazioni leggere | ⚠️ partenza a piedi verso 128 blocchi, arrivo a piedi da 28 blocchi | Arrivi troppo frequenti (bug intervallo, §2.7); target partenza può caricare chunk; arrivi possono poppare in vista; nessun tetto contemporanee |

---

## 2. Rischi performance

### 2.1 Pathfinding — il costo continuo principale (P0/P1)

- **Ricalcolo troppo frequente.** Sera e notte chiamano
  `getNavigation().moveTo(home…)` a **ogni** pensiero (`NpcEntity.java:121,134`
  circa), anche se il percorso verso casa è già in corso e identico. Vicino al
  player il pensiero è ogni 10-19 tick: con 20 NPC sono ~20-40 ricerche di
  percorso al secondo, in gran parte inutili. Da lontano il pensiero raro
  (100-139 tick) mitiga, ma il rientro serale/notturno resta sincrono per tutti
  gli abitanti dello stesso campo.
- **Wander che interrompe sé stesso.** `wanderNear` (`:178-186`) ha 1
  probabilità su 4 di scegliere una nuova meta anche mentre sta già camminando:
  nuovi path A* continui. Raggi 14/24/40 blocchi (esploratore): path lunghi su
  terreno vero sono i più costosi, e quelli **impossibili** (meta in acqua, su
  dirupo, in grotta: la Y da `getHeight(MOTION_BLOCKING_NO_LEAVES)` non
  garantisce raggiungibilità) sono i peggiori — A* esplora tutto prima di
  arrendersi, e al pensiero dopo si riprova.
- **`FOLLOW_RANGE 48`** (`:59`) allarga lo spazio di ricerca anche per mete vicine.
- **Nessun backoff sugli insuccessi**: NPC incastrato (porta, recinto, buca)
  riprova allo stesso ritmo per sempre — il classico "lag solo in quel villaggio".
- **Migrazione**: target a 128 blocchi da casa (`:311-317` circa) = path molto
  lungo, ricalcolato ogni volta che la navigazione risulta "done", per fino a
  12000 tick (10 minuti) prima del `discard` di timeout. Vedi anche §2.3.

Regole consigliate: mai ricalcolare se meta uguale e path attivo; intervallo
minimo tra due `moveTo` (40 tick vicino, 100 lontano); wander ≤16-24 blocchi
(esploratore: escursioni rare, uno per campo); backoff crescente sui fallimenti
(fino a ~200 tick) poi meta nuova più vicina; di notte, se è a casa,
`navigation.stop()` una volta sola.

### 2.2 `setBlock` — burst casa e nascita campo (P0)

- **Casa istantanea**: `buildHouse` (`:250-282` circa) fa ~100 `getBlockState`
  di controllo + **~98 `setBlock(..., 3)`** in un tick (pavimento 25, pareti
  ~46, tetto 25, torcia, banco). Flag `3` = aggiorna vicini + invia ai client:
  ogni blocco scatena vicinato, luce (torcia/lanterna/falò), heightmap e
  pacchetti; sul client, re-mesh dei chunk. Ora la casa è rara (intervallo
  600-1199 tick, probabilità 1/16 a ogni azione di costruzione), quindi il burst
  è occasionale — ma resta uno scatto percepibile, e se due costruttori di due
  campi caricati la fanno nello stesso tick, si somma. Va spezzata in progetto a
  stadi con coda (§3.3).
- **Nascita campo**: `buildSmallCamp` (`CampManager.java:124-153`) piazza fino a
  ~22 blocchi di arredo/tenda + fino a 25 conversioni erba→sentiero = **fino a
  ~47 `setBlock` in un tick**, più spawn di 2-4 NPC. Accettabile una tantum, ma
  senza budget: meglio spalmarla con la stessa coda dei lavori (2/tick per campo).
- **Frequenza di fondo**: costruttore ogni 600-1199 tick, raccoglitore 400-799
  vicino / 600-1199 lontano. Con 20 NPC attivi è ~1 piazzamento ogni pochi
  secondi: sostenibile, ma senza **budget globale per tick** cresce linearmente
  con NPC e campi caricati (multiplayer, forceload).
- **Tetti per NPC, non per campo**: `buildsDone < 60/80`, `housesBuilt < 6` sono
  del singolo NPC. Venti costruttori = fino a 120 case potenziali. I tetti devono
  essere del campo e del mondo (§4).
- `maybePlace` del falò è richiamata a ogni pensiero serale: economico (2
  `getBlockState`), ma va fatto una volta sola per sera.
- Design collegato: `buildHouse` sovrascrive il pavimento a `y-1` **senza
  controllo** e sceglie il posto da una sola colonna di altezza
  (`findFreeSpotNearHome`): su pendenza la casa galleggia/si interra e può
  sostituire blocchi del player. Con la costruzione graduale il controllo va
  fatto blocco per blocco, solo su aria/erba.

### 2.3 `getHeight` / `getBlockState` / `setBlock` in chunk scaricati (P0)

`CampManager.surfaceSpot` fa la cosa giusta: `hasChunkAt` prima di `getHeight`
(`CampManager.java:100-119`). Ma altrove manca:

- `wanderNear`, `findFreeSpotNearHome` (fino a **12 tentativi**, ognuno
  `getHeight` + 2 `getBlockState`), `buildHouse`, `plantSomething`,
  `buildSmallThing`: coordinate fino a 20-40 blocchi da casa senza controllo
  chunk. Su `ServerLevel`, leggere/scrivere un chunk scaricato può **caricarlo
  o generarlo in sincrono sul thread del server**: hitch brutto + chunk tenuti
  in memoria contro la volontà del gioco. Facile con casa al bordo chunk o
  distanza di simulazione bassa (tipica su PC modesto).
- `buildSmallCamp`: il centro è in chunk caricato, ma gli offset ±4 possono
  sconfinare nel chunk vicino scaricato: `placeIfAir` lì carica il chunk.
- `tickMigration`: `getHeight` a 128 blocchi da casa, quasi certamente chunk
  scaricato/generato al volo, più path verso l'ignoto.
- `maybeArrival`: `surfaceSpot` controlla il chunk, bene; ma lo spawn a 28
  blocchi dal centro può essere in piena vista del player (pop-in, §2.7).

Regola non negoziabile: **mai toccare un chunk non caricato**. Controllo
`hasChunkAt` prima di ogni `getHeight`/`getBlockState`/`setBlock`/spawn fuori
dall'immediata posizione dell'entità; se non è caricato, l'azione si rimanda.
Per la migrazione: camminare in direzione di uscita a tappe entro l'area
caricata e rimuovere l'NPC appena è fuori vista/caricamento, senza mai chiedere
l'altezza a 128 blocchi.

### 2.4 LOD attuale: buono il pensiero raro, incompleto il resto (P1)

Cosa già fa bene: lontano (>64 dal player più vicino) pensiero ogni 100-139
tick, niente wander, niente saluti, solo rientro se oltre 8 blocchi da casa e
lavoro graduale (`NpcEntity.java:98-156` circa). Saluto ora dentro il pensiero e
solo da vicino (prima era scansione a ogni tick: risolto).

Cosa manca:

- **Da lontano si costruisce ancora** (casa inclusa, §2.2) con intervallo
  600-1199 tick: per un campo forceloadato è "vita vera lenta", ok come scelta,
  ma va con budget globale e senza casa istantanea; per un campo solo caricato
  da distanza di simulazione è lavoro che nessuno vede.
- **Goal vanilla sempre attivi**: `super.tick()` + `LookAtPlayerGoal` (raggio 8)
  + `RandomLookAroundGoal` girano a ogni tick per ogni NPC caricato, anche a
  200 blocchi dal player in forceload. Il LOD comportamentale riduce il
  "pensiero", non il tick di base.
- **Scansione player per NPC a ogni pensiero**: `getNearestPlayer(this, 64)` per
  decidere la fascia, più un secondo `getNearestPlayer(this, 6)` nel saluto
  finché il player non è entro 6 blocchi. In single player costa poco; meglio
  calcolare la fascia **per campo** ogni 20-40 tick e condividerla.
- **Niente fascia media né isteresi**: a 64 blocchi di confine l'NPC oscilla tra
  le fasce; e un NPC a 40 blocchi (visibile ma non "in scena") costa quanto uno
  davanti al player. Fasce consigliate in §3.1.
- **Niente tetto globale di AI completa**: due campi vicini o un test con 20 NPC
  = 20 AI complete. Serve un tetto (default 12) oltre il quale i più lontani
  scalano in fascia media.
- Timer non sfalsati all'avvio: `nextThinkTick = 0` e
  `nextMigrationCheckTick = 0` per tutti → al primo tick dopo il caricamento
  pensano/controllano tutti insieme (e le particelle notturne sono sincronizzate
  su `now % 40`). Offset iniziale da hash dell'id o casuale.

### 2.5 Generazione campi: costi e pop-in (P1)

- Controllo ogni `campCheckIntervalTicks` (default 200 = 10 s) per player, con
  ancora di viaggio (`campMinTravelBlocks` 160) e probabilità 0,35: il controllo
  in sé è economico. Quando scatta, `trySpawnCampNear` fa fino a **16 tentativi**
  (consigliati 8), ognuno con `surfaceSpot` (fino a 5 `getHeight` + controlli) e,
  per i candidati idonei, una scansione entità `getEntitiesOfClass` con scatola
  inflata di 40 (`CampManager.java:82`) — scansione grande, da ridurre a raggio
  ≤32 o sostituire col registro (già usato per la distanza tra campi).
- **Pop-in**: campo a 56-88 blocchi in direzione casuale, anche dritto davanti
  al player. Con rendering 8 chunk (128 blocchi) in pianura si vede apparire
  tenda e NPC. Meglio: laterale/dietro rispetto alla direzione di marcia, fuori
  dal cono centrale di vista, 64-96 blocchi (§3.2).
- **Nessun tetto totale campi**: `CampRegistry` cresce senza limite; i controlli
  lineari (`isTooCloseToExistingCamp`, `campNear` ogni 100 tick per player,
  `applyForceloads` ogni 100 tick) restano economici per decine di campi, ma
  popolazione totale, salvataggio e campi ricaricati vanno limitati (§4).
- `LAST_ANCHOR` non viene pulita al logout: perdita di memoria trascurabile
  (una entry per player mai entrato), da sistemare per pulizia.
- I controlli periodici si allineano sullo stesso tick (100: scoperta +
  forceload; 200: anche generazione; 1200: anche arrivi): sfalsare di qualche
  tick è gratis.

### 2.6 Forceload: default giusto, tetti di config troppo larghi (P1)

Default: `forceLoadCamps=false`, `forceLoadMaxCamps=3`,
`forceLoadRadiusChunks=0` (solo chunk centrale). Il default spento è la scelta
giusta: un chunk forzato ticka **tutto** (entità, block entity, random tick,
spawn mob) 24 ore di gioco su 24, anche con nessuno che guarda.

Problemi:

- **Tetti rigidi troppo alti**: config permette `forceLoadMaxCamps` fino a 16 e
  raggio fino a 2 (5×5 = 25 chunk per campo) → fino a **400 chunk sempre
  attivi** con due numeri in un file di config. Per PC modesto: default 1 campo,
  tetto rigido 4 chunk **totali** (§4).
- **Scelta dei campi**: "primi N scoperti" in ordine di registro, non il campo
  di casa / più vicino / scelto dal player. Con default 3, tre campi qualsiasi
  restano vivi per sempre appena scoperti e forceload attivato.
- **Cambio raggio a caldo**: `applyForceloads` accende/spegne solo il raggio
  corrente; se il raggio viene ridotto in config mentre un campo è forzato, i
  chunk del raggio vecchio restano forzati (residui nel salvataggio vanilla dei
  chunk forzati). Stesso rischio se due campi condividono un chunk: spegnerne
  uno può scaricare il chunk dell'altro.
- Il centro campo forzato non basta se gli NPC lavorano a raggio 14-24: sconfinano
  in chunk scaricati (§2.3) o restano bloccati al bordo. In fascia forceloadata
  raggio d'attività contenuto + controlli chunk.

### 2.7 Migrazioni e arrivi: frequenza e scansioni (P1)

- **Arrivi troppo frequenti (bug)**: `arrivalCheckTicks` default 24000, ma
  `CampManager.onServerTick` controlla ogni `arrivalCheckTicks / 20` = **1200
  tick (60 s)**, con `arrivalChance` 0,25 per campo scoperto e caricato. Un
  campo si riempie fino a `maxNpcsPerCamp` (default 10) in pochi minuti di
  gioco, non in giorni. O il parametro è in tick e non va diviso, o va
  rinominato/ridimensionato (§4).
- **Scansioni popolazione**: arrivi e decisione di partenza usano
  `getEntitiesOfClass(..., inflate(48))` (scatola ~96×96). La partenza è rara
  (controllo ~giornaliero per NPC, probabilità 0,02), ma `nextMigrationCheckTick`
  parte da 0 per tutti: al caricamento del campo tutti gli NPC scansionano nello
  stesso tick. Gli arrivi scansionano per ogni campo scoperto a ogni controllo.
  Meglio: popolazione dal registro/contatore per campo, scansione solo come
  fallback a raggio ≤32.
- **Nessun tetto migrazioni contemporanee**: più NPC dello stesso campo possono
  decidere di partire la stessa mattina (il controllo `population > 3` è fatto
  da ciascuno prima che gli altri partano). Consigliato: massimo 1 attiva nel
  mondo, cooldown per campo (§3.4).
- **Pop-in arrivi / pop-out partenze**: arrivo spawnato a 28 blocchi dal centro
  (visibile se il player è al campo), partenza rimossa a >96 blocchi o dopo
  12000 tick ovunque si trovi (può sparire in vista se incastrata vicino).
  Spawn/rimozione solo fuori vista e oltre una distanza minima dal player.
- `migrationChance` 0,02 è **per NPC per giorno**: con 10 abitanti è ~18% al
  giorno che qualcuno parta. Se l'obiettivo è "raro", meglio probabilità per
  campo (§4).

### 2.8 Spawn naturale e persistenza (P1)

`naturalSingleSpawn` default OFF: bene, i campi sono la via principale. Ma la
registrazione `SpawnPlacements` è **incondizionata** ed è l'errore di
compilazione §6.1. Se lo spawn naturale viene attivato: categoria `CREATURE`
(interagisce col cap vanilla degli animali), `setPersistenceRequired()` su ogni
NPC e nessun tetto globale → accumulo permanente esplorando. O si rimuove del
tutto, o tetto globale NPC + niente persistenza per i singoli non legati a un campo.

### 2.9 Client e rete (P2)

`trackRangeBlocks(64)` + `trackedUpdateRate(3)` e nome sempre visibile:
ragionevoli. Con 20 NPC in vista il costo client è soprattutto rendering. I burst
`setBlock` (§2.2) generano anche burst di pacchetti e re-mesh chunk sul client:
altro motivo per il budget per tick.

---

## 3. Design consigliato

### 3.1 LOD a tre fasce (con isteresi)

Distanza dal player più vicino calcolata **per campo** ogni 20-40 tick e
condivisa dagli abitanti; confronti su distanze al quadrato; isteresi ~8 blocchi.

| Fascia | Distanza | Pensiero | Cosa può fare |
|---|---|---|---|
| Vicina | ≤ 32 | ogni 10-20 tick, sfalsato | AI completa: routine, lavoro, costruzione blocco per blocco, saluto, scambio |
| Media | 32-64 | ogni 60-120 tick | Azioni semplici: wander corto (≤16), rientro serale, niente nuove strutture, niente scan saluto, repath rari |
| Lontana | > 64 o nessun player nell'area caricata | ogni ~400 tick, solo contatori | Niente pathfinding, niente `setBlock`, niente scansioni. Solo se è l'unico campo forceloadato: un'azione lenta per campo ogni ~1200 tick, entro il budget globale |

Più un **tetto globale di AI completa** (default 12 NPC): oltre, i più lontani
dal player scalano in fascia media anche se vicini. Così il costo massimo è noto
a priori. Il LOD non deve combattere col vanilla: oltre la distanza di
simulazione le entità già non tickano; il LOD serve dentro l'area caricata e per
il forceload.

### 3.2 Generazione campi durante l'esplorazione

- Controllo leggero periodico (200 tick va bene: costa solo un confronto di
  distanza), generazione legata alla **distanza percorsa**, non al tempo fermi.
- Candidato laterale/avanti rispetto alla marcia, 64-96 blocchi, fuori dal cono
  centrale di vista; solo chunk già generati e caricati (già così); se la
  distanza di simulazione è bassa e il candidato non è caricato, si rimanda.
- Tentativi per controllo ≤8; idoneità già buona (suolo, cielo, pendenza ≤3
  agli angoli); aggiungere distanza da villaggi vanilla/costruzioni player se
  rilevabile senza scansioni costose; niente campi fuori dall'Overworld (già così).
- Nascita piccola (2-4 NPC, falò, tenda: già così) ma piazzata tramite coda con
  budget, non in burst; nessuna casa completa alla nascita (già così: la prima
  casetta è il primo progetto graduale).
- Tetto totale campi nel mondo (default 24) e cooldown dopo ogni creazione;
  raggiunto il tetto niente nuovi campi e niente cancellazioni silenziose di
  campi conosciuti.

### 3.3 Vita graduale

- Ogni campo ha un **progetto corrente** (riparo → casetta → seconda casetta →
  opere piccole) con blocchi in coda; il costruttore va sul posto e piazza
  **1 blocco per azione** (ogni ~20-40 tick di lavoro effettivo): la casetta da
  ~98 blocchi richiede minuti di lavoro visibile, non un tick.
- Tetti **per campo**: strutture per stadio, blocchi/giorno per campo (default
  120), opere piccole con tetto proprio. Raccoglitore con lo stesso ritmo lento,
  solo su terreno adatto già caricato e con regole di sopravvivenza della pianta.
- Crescita popolazione legata allo stadio (ripari/letti), non al solo tempo:
  +1 abitante ogni 2-3 giorni di gioco al massimo, arrivo a piedi fuori vista.

### 3.4 Migrazioni leggere

- Controllo una volta al giorno di gioco **per campo**, probabilità bassa
  (default ~3% partenza se abitanti > 3, ~5% arrivo se sotto tetto e c'è posto),
  cooldown 3 giorni, **massimo 1 migrazione attiva nel mondo**.
- Chi parte cammina fuori vista restando nell'area caricata e viene rimosso solo
  lì; chi arriva compare fuori vista al bordo dell'area caricata e cammina fino
  al campo. Mai spawn/`discard` davanti al player, mai migrazioni con campo
  lontano/scaricato (sarebbe catch-up travestito).

---

## 4. Limiti configurabili: default attuali e consigliati (PC modesto)

"PC modesto" = single player integrato (client+server sullo stesso PC), distanza
rendering/simulazione 6-8 chunk. Dove il default attuale è già giusto è segnato ✅.

| Parametro | Default attuale | Consigliato | Tetto rigido | Nota |
|---|---|---|---|---|
| `campSpawnEnabled` | true ✅ | true | — | |
| `campCheckIntervalTicks` | 200 ✅ | 200 | min 20 | Il controllo è economico |
| `campMinTravelBlocks` | 160 ✅ | 160-192 | — | Segue l'esplorazione |
| `campSpawnChance` | 0,35 ✅ | 0,35 | 0-1 | Campo atteso ogni ~450 blocchi percorsi |
| `campMin/MaxDistanceFromPlayer` | 56 / 88 | 64 / 96 + fuori vista | 128 | Anti-pop-in (§2.5) |
| `campMinDistanceBetweenCamps` | 256 ✅ | 256 | — | |
| Tentativi per generazione | 16 (hardcoded) | 8, in config | 16 | §2.5 |
| `maxCampsTotal` | **assente** | 24 | 64 | Da aggiungere (§2.5) |
| `campMin/MaxNpcs` | 2 / 4 ✅ | 2 / 4 | 5 | "Appena cominciato" |
| `maxNpcsPerCamp` | 10 | 6 | 10 (ora clamp 32) | Crescita per stadio |
| `maxNpcsLoadedTotal` | **assente** | 24 | 40 | Tetto globale entità NPC |
| `maxFullAiNpcs` | **assente** | 12 | 20 | §3.1 |
| `lodFarDistance` | 64 | fasce 32 / 64, isteresi 8 | 48 / 96 | §3.1 |
| `lodNearThinkTicks` | 10 (+0-9) ✅ | 10-20 | — | Sfalsato per entità |
| `lodFarThinkTicks` | 100 (+0-39) | 400 (contatori) / azione lenta 1200 se forceload | min 100 | §2.4 |
| Intervallo min. repath | **assente** | 40 vicino / 100 lontano | — | §2.1 |
| Raggio wander | 14/24/40 hardcoded | 16 / 24 / 40 raro | 24 / 48 | In config |
| Budget `setBlock`/tick globale / per campo | **assente** | 4 / 2 | 16 / 8 | Anti-burst (§2.2) |
| Blocchi piazzati/giorno/campo | **assente** | 120 | 400 | Tetti per campo, non per NPC |
| Strutture massime/campo | 6 case per NPC | 4 per campo | 8 | §2.2 |
| `forceLoadCamps` | false ✅ | false | — | Opt-in esplicito |
| `forceLoadMaxCamps` | 3 | 1 | 2 (ora clamp 16) | Solo "campo di casa" |
| `forceLoadRadiusChunks` | 0 ✅ | 0 | tetto 4 chunk **totali** (ora clamp raggio 2 = 25/campo) | §2.6 |
| `arrivalCheckTicks` | 24000 ma usato /20 = 1200 ⚠️ | controllo giornaliero per campo | — | Bug §2.7 |
| `arrivalChance` | 0,25 per controllo | 0,05 per giorno/campo | 0,10 | §2.7 |
| `migrationChance` | 0,02 per NPC/giorno | 0,03 per campo/giorno, cooldown 3 g | 0,10 | §2.7 |
| Migrazioni contemporanee max | **assente** | 1 | 2 | §3.4 |
| `naturalSingleSpawn` | false ✅ | false (o rimuovere) | — | §2.8, §6.1 |
| `catchUpEnabled` | false, non implementata | **rimuovere** | — | Flag morta |
| `trackRangeBlocks` / `trackedUpdateRate` | 64 / 3 ✅ | 64 / 3 | 96 / — | Rete/render |

---

## 5. Checklist test in gioco

### 5.0 Metodo di misura (vale per tutti i test)

- Mondo di prova separato, seed annotato, **stesse impostazioni per tutti i
  test**: distanza rendering/simulazione fissa (consigliato 8/6 o 8/8 chunk su
  PC modesto), difficoltà Pacifica per i test funzionali, poi un giro in
  Sopravvivenza normale. Config `npclife.properties` annotata a ogni serie.
- **MSPT prima degli FPS**: gli FPS (F3) misurano il client; il costo della mod
  è sul server integrato. Usare `/tick query` (vanilla 1.21.1) e/o il grafico
  MSPT/TPS con **Alt+F3**. Obiettivo su PC modesto: **MSPT medio ≤ 35 ms**
  (budget tick = 50 ms), picchi p95 ≤ 45 ms, TPS 19,5-20; nessun tick singolo
  > 100 ms durante scoperta campo / ritorno al campo / nascita casa (esclusa la
  generazione chunk vanilla su terreno nuovo). Spark, se già disponibile, aiuta
  ad attribuire il costo ma non deve essere necessario.
- Ogni misura: 30 s di assestamento, poi **2 minuti** di osservazione, annotare
  MSPT medio/picco, FPS, numero NPC e fascia LOD. Confrontare sempre con la
  **baseline**: stesso posto, stessi minuti, zero NPC.
- Screenshot datati (giorno di gioco) del campo per i test di crescita: la
  gradualità si giudica a confronto, non a memoria.

### 5.1 Esplorazione e scoperta campo

- [ ] Cammina in linea retta ~1000 blocchi in pianura/bosco a velocità normale:
      campi con frequenza attesa (non più di 1 ogni ~256 blocchi), **mai** un
      campo che poppa in vista davanti a te (controlla soprattutto in pianura
      aperta, dove 56-88 blocchi sono ben visibili).
- [ ] Il campo scoperto è piccolo e appena cominciato: 2-4 NPC, falò, tenda,
      nessuna casa completa; messaggio di scoperta una volta sola.
- [ ] Nessun campo in oceano/lago, su pendio ripido, dentro un villaggio
      vanilla o addosso alle tue costruzioni; ripeti in biomi diversi (deserto,
      taiga, montagne, palude) e in Nether/End (non deve nascere nulla).
- [ ] Stai fermo 10 minuti: **non** nascono nuovi campi intorno a te.
- [ ] Esplora con distanza di simulazione bassa (5-6 chunk): nessun freeze da
      generazione campo, nessun campo a metà o con blocchi mancanti.
- [ ] `/npc camp` ripetuto nella stessa zona: rifiuta se troppo vicino a un
      campo esistente, non crea doppioni.
- [ ] MSPT durante esplorazione con generazione attiva vs baseline: aumento
      medio < 2 ms.

### 5.2 Crescita graduale (vita reale)

- [ ] Resta vicino al campo un giorno di gioco intero: il costruttore lavora sul
      posto, le opere compaiono una alla volta; annota se/quando una casetta
      compare **intera in un istante** (bug noto §2.2 finché non è a stadi) e se
      in quel momento c'è uno scatto/MSPT > 100 ms.
- [ ] Screenshot inizio giornata, sera, giorno dopo, 3 giorni dopo: crescita
      coerente e lenta, niente strutture sovrapposte, niente blocchi tuoi
      sostituiti (costruisci muro/pavimento tuo accanto al campo).
- [ ] Routine: giorno lavoro, sera rientro e falò, notte riposo vicino a casa;
      saluto una volta sola avvicinandoti, scambio con smeraldo funzionante
      (anche con smeraldo in mano secondaria: niente doppi scambi).
- [ ] Allontanati a 40-60 blocchi per qualche minuto, poi oltre 64 restando in
      area caricata: comportamento più semplice/raro, MSPT in calo rispetto alla
      fascia vicina; attraversa avanti/indietro il confine dei 64 blocchi:
      niente oscillazioni o comportamenti strani.
- [ ] NPC incastrato di proposito (recinto con cancello chiuso, buca 2×2):
      dopo alcuni tentativi smette di riprovare a raffica, MSPT stabile, niente
      vibrazione contro il muro.

### 5.3 Allontanamento e ritorno (niente catch-up)

- [ ] Fotografa il campo, allontanati > 500 blocchi, fai passare 2-3 giorni di
      gioco (anche chiudendo/riaprendo il mondo), torna: **campo come lo hai
      lasciato** (strutture e abitanti), nessun freeze al rientro, MSPT senza
      picchi > 100 ms.
- [ ] Lascia il mondo chiuso a lungo: al ritorno non succede nulla di speciale
      (il tempo reale non conta).
- [ ] Salva ed esci vicino al campo, riapri: NPC con nome/mestiere/casa corretti,
      routine ripresa, nessun duplicato, nessuna scansione sincrona percepibile.
- [ ] Campo a cavallo del bordo di un chunk + simulazione bassa: avvicinati/
      allontanati attraversando il bordo più volte; nessun hitch da caricamento
      chunk forzato dalla mod, nessun blocco piazzato "a distanza", nessun NPC
      che lavora in chunk scaricati.

### 5.4 Forceload (default spento)

- [ ] Default (`forceLoadCamps=false`): il campo lontano non cambia (§5.3) e
      nessun chunk resta attivo lontano dal player.
- [ ] Attiva il forceload: allontanati molto per 2-3 giorni di gioco; al ritorno
      il campo è avanzato **poco e gradualmente**, non trasformato; verifica
      quali campi sono stati scelti (primi scoperti) e se è il comportamento voluto.
- [ ] MSPT con forceload attivo e player lontano vs baseline: annota l'aumento;
      se > ~3-4 ms su PC modesto, default spento confermato e tetti da abbassare.
- [ ] Scopri più campi del tetto (`forceLoadMaxCamps`): solo quelli entro il
      tetto restano attivi, gli altri sono fermi da lontano.
- [ ] Cambia `forceLoadRadiusChunks` e riavvia, poi spegni il forceload:
      nessun chunk forzato residuo (controlla con `/forceload query` se
      disponibile nel mondo di prova con trucchi attivi).
- [ ] Campo forceloadato al bordo del chunk forzato: NPC non si incastrano al
      bordo né piazzano blocchi fuori dall'area caricata.

### 5.5 Migrazione e arrivi

- [ ] Campo maturo (≥4 abitanti), osserva più giorni di gioco restando vicino
      (in mondo di prova puoi accelerare con `/time add`): arrivi e partenze
      rari; **segnala se il campo si riempie in minuti/ore** (bug frequenza §2.7).
- [ ] Chi arriva compare fuori vista e arriva a piedi; chi parte si allontana a
      piedi e sparisce solo fuori vista. Mai pop-in/pop-out davanti al player,
      anche se chi parte resta incastrato vicino al campo.
- [ ] Popolazione entro i tetti: il campo non si svuota (minimo 3 per partire)
      e non supera `maxNpcsPerCamp`; mai più di una migrazione attiva insieme.
- [ ] Allontanati per giorni e torna: nessuna migrazione "fantasma" applicata
      al ritorno (coerente con §5.3).
- [ ] Segui chi parte: non carica/genera terreno lontano in modo percepibile
      (niente hitch mentre si allontana oltre l'area caricata).

### 5.6 Stress 5 / 10 / 20 NPC e MSPT

Stesso posto, stessa ora di gioco, baseline senza NPC prima di ogni serie.
Nota: con i limiti consigliati (§4) 20 NPC in fascia vicina superano il tetto
AI completa (12): il test a 20 verifica che l'eccesso scali di fascia invece di
far crollare gli MSPT. Per il test "20 a piena AI" alzare il tetto in config
solo nel mondo di prova e annotarlo.

- [ ] **5 NPC** (un campo): 2 minuti di giorno + rientro serale. MSPT medio
      entro +1 ms dalla baseline, FPS fluidi.
- [ ] **10 NPC** (due campi vicini): MSPT medio entro +2 ms dalla baseline,
      nessun pathfinding a scatti.
- [ ] **20 NPC**: MSPT medio totale ≤ 35 ms su PC modesto, p95 ≤ 45 ms, TPS
      ≥ 19,5, nessun freeze > 100 ms; gli NPC oltre il tetto AI si muovono in
      modo semplice ma non si bloccano.
- [ ] Ripeti i 20 NPC **di sera/notte** (rientro sincrono a casa: momento di
      pathfinding peggiore) e con un ostacolo tra NPC e casa (muro con
      passaggio stretto).
- [ ] Ripeti con pioggia + molti mob vanilla intorno (Sopravvivenza reale): la
      mod non deve essere la goccia che fa scendere sotto i 20 TPS.
- [ ] Sessione lunga (30-60 min, più campi scoperti): MSPT e memoria stabili,
      nessun degrado progressivo, salvataggio mondo senza attese anomale.

### 5.7 Anti-griefing e robustezza

- [ ] Base, orto e recinto tuoi vicino a un campo: gli NPC non piazzano/
      sostituiscono blocchi nelle tue strutture, non piantano nell'orto.
- [ ] Campo su terreno irregolare/alberi: niente case galleggianti/interrate,
      niente torce/lanterne fluttuanti, niente item droppati in quantità
      (piante senza supporto che si staccano = entità item gratis).
- [ ] Uccidi/sposta un NPC, distruggi il falò, blocca la porta della casetta:
      il campo si adatta o resta fermo senza loop costosi né crash.
- [ ] Nessun crash in tutta la checklist; log pulito da eccezioni ripetute
      (un'eccezione a ogni tick è anche un problema di performance).

---

## 6. Errori di compilazione evidenti (lettura codice, API 1.21.1 Mojang)

Il jar non è stato compilato in questo ambiente (limite Gradle noto, vedi
README): quanto segue è da lettura contro le API 1.21.1 con mappings Mojang.
**Un errore certo**, il resto avvisi o bug logici.

### 6.1 Errore certo: `Animal::checkAnimalSpawnRules` con NPC non-Animal (P0)

`NpcLifeMod.java:58-59`:

```java
SpawnPlacements.register(NPC, SpawnPlacementTypes.ON_GROUND,
        Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Animal::checkAnimalSpawnRules);
```

`Animal.checkAnimalSpawnRules` ha firma
`(EntityType<? extends Animal>, LevelAccessor, MobSpawnType, BlockPos, RandomSource)`,
ma `NpcEntity extends PathfinderMob`, non `Animal`: il method reference non è
compatibile con `SpawnPlacements.SpawnPredicate<NpcEntity>` e **non compila**.
È il classico copia-incolla dai tutorial per animali custom. Inoltre la
registrazione è incondizionata: l'errore c'è anche con
`naturalSingleSpawn=false`.

Correzione consigliata: **rimuovere** registrazione `SpawnPlacements` (e import
`Animal`/`SpawnPlacements`/`SpawnPlacementTypes`/`Heightmap` se inutilizzati),
coerente con "i campi sono la via principale". Se si vuole tenere lo spawn
naturale opzionale, serve un predicato proprio (lambda su blocco sotto + luce)
o `Mob::checkMobSpawnRules` (firma `EntityType<? extends Mob>`, compatibile),
sapendo che le regole "da animale" fanno spawnare solo su erba e con luce.

### 6.2 Cose che sembrano errori ma in 1.21.1 sono corrette

Da non "correggere" per sbaglio (diventerebbero errori in versioni diverse):

- `ResourceLocation.fromNamespaceAndPath(...)` / `withDefaultNamespace(...)`.
- `FabricEntityTypeBuilder.create(...).dimensions(...).trackRangeBlocks(64)
  .trackedUpdateRate(3).build()` senza argomenti (Fabric API 0.114.0+1.21.1).
- `new SpawnEggItem(NPC, colori..., new Item.Properties())` (firma 1.21.1).
- `NPC.create(level)`: in 1.21.1 `EntityType.create(Level)` esiste.
- `level.hasChunkAt(pos)`, `level.canSeeSky(pos)`, `level.setChunkForced(cx, cz, bool)`,
  `new AABB(blockPos).inflate(...)`, `level.random` / `overworld.random`.
- `SavedData.Factory<>(CampRegistry::new, CampRegistry::load, null)` +
  `computeIfAbsent(FACTORY, "npclife_camps")` e override
  `save(CompoundTag, HolderLookup.Provider)` — forma corretta per 1.21.1.
- `ServerTickEvents.END_SERVER_TICK.register(CampManager::onServerTick)`,
  `FabricLoader.getInstance().getConfigDir()`.
- Override `interactAt`, `addAdditionalSaveData`/`readAdditionalSaveData`
  pubblici, suoni `getAmbient/Hurt/DeathSound`,
  `PathfinderMob.createMobAttributes()`, `getNearestPlayer(this, raggio)`,
  `player.sendSystemMessage(...)`, `BlockState.isSolidRender(level, pos)`.
- Renderer client `MobRenderer<NpcEntity, HumanoidModel<NpcEntity>>` con
  `ModelLayers.PLAYER` compila; texture villager su modello player = UV sfasate
  (visivo, non compilazione).

### 6.3 Avvisi e fragilità di build (non bloccanti)

- `maybePlace(..., now, once)`: parametri inutilizzati — il "una volta sola"
  non è implementato (§2.2).
- `CampRegistry.camps()` espone la lista mutabile interna: chi la itera mentre
  un campo viene aggiunto rischia `ConcurrentModificationException` (oggi gli
  usi sono sullo stesso thread, ma è fragile).
- `settings.gradle`: `rootProject.name` assegnato due volte (`'modid'`, poi
  `"npc-life"`). Innocuo, da pulire.
- `gradle.properties`: `loom_version=1.7-SNAPSHOT` (build non riproducibile;
  fissare una release) e `org.gradle.jvmargs=-Xmx512m` (poco per Loom su PC
  modesto: build lenta/OOM; 1-2 GB più realistici).
- `fabric.mod.json`: dipendenza `"fabric-api": "*"` molto permissiva; meglio un
  minimo coerente con 0.114.0+1.21.1 per errori chiari all'avvio.

### 6.4 Bug logici che si travestono da problemi di performance/design

- **Frequenza arrivi** (§2.7): `arrivalCheckTicks / 20` rende il controllo ogni
  60 s con probabilità 0,25/campo: riempimento rapido fino a 10 abitanti.
- **`/npc spawn` mestiere sempre "costruttore"**: `ensureIdentity()` assegna
  solo il nome; il mestiere casuale viene assegnato nel `tick()` solo se
  `home == null`, ma il comando chiama `setHome(...)` prima. Nei campi il
  mestiere è assegnato esplicitamente (`setJob`), lì è a posto.
- **Scambio con entrambe le mani**: `interactAt` non controlla
  `hand == InteractionHand.MAIN_HAND`: smeraldi in entrambe le mani = possibile
  doppio scambio/messaggio duplicato.
- **Piante senza supporto**: `plantSomething` non verifica le regole di
  sopravvivenza (luce, suolo): fiori/alberelli/bacche possono staccarsi e
  droppare item a terra in loop.
- **Falò serale** a `home.offset(1,0,0)` stessa Y di casa: su un gradino
  galleggia o finisce dentro un blocco; ritentato a ogni pensiero serale.
- **Casa su una colonna sola** (§2.2): pavimento sovrascritto senza controllo,
  possibile galleggiamento/interramento su pendenza.
- **Forceload residuo al cambio raggio** e chunk condivisi tra campi (§2.6).

---

## 7. Ordine di lavoro consigliato e criteri di uscita

1. **P0** — Correggere §6.1 (rimuovere `SpawnPlacements`); controllo
   chunk-caricato ovunque manca (§2.3, migrazione inclusa); spezzare casa e
   nascita campo in coda con budget `setBlock` (§2.2).
2. **P1** — Tetti globali (campi totali, NPC caricati, AI completa) e tetti per
   campo (§4); LOD tre fasce con isteresi e fascia calcolata per campo (§3.1);
   anti-repath + backoff (§2.1); anti-pop-in campi/arrivi (§2.5, §2.7);
   frequenza arrivi/migrazioni per campo con cooldown e tetto contemporanee;
   tetti forceload rigidi (1 campo, 4 chunk totali) e pulizia residui.
3. **P2** — Rimozione flag `catchUpEnabled`, sfalsamento timer, pulizia
   `LAST_ANCHOR`, avvisi §6.3-6.4.
4. **Criteri di uscita** per dire "giocabile su PC modesto": checklist
   §5.1-5.3 e 5.6-5.7 tutta verde, MSPT entro gli obiettivi §5.0 con 10 NPC e
   senza freeze con 20, nessun pop-in di campi/arrivi, nessun cambiamento al
   ritorno dopo assenza (senza forceload), zero crash e log pulito.
