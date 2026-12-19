# Audit esterna 02 — Piano di refactor incrementale sicuro: `NpcEntity` e `CampManager`

Ambito 2/4. Solo piano: **nessuna modifica a `src/`**, nessuna riscrittura,
nessuna semplificazione dell'intelligenza. Obiettivo: scomporre due classi
monolite in componenti con responsabilità chiare tramite **estrazioni
meccaniche a comportamento identico** (corpi dei metodi spostati verbatim),
una fase alla volta, ognuna compilabile, verificabile e reversibile da sola.

File analizzati (stato al momento dell'audit):

| File | Righe | Metodi | Campi | Metodi più grandi |
|---|---|---|---|---|
| `src/main/java/it/alex/npclife/NpcEntity.java` | 3021 | ~146 | 73 | `tick()` 960–1151 (192), `interactAt()` 2675–2786 (112), `die()` 2882–2963 (82), `maybeCraftAndEquip()` 1779–1832 (54), `buildHouse()` 1347–1400 (54), `chooseTeenPath()` 1982–2034 (53), `tickMining()` 1684–1735 (52), `readAdditionalSaveData()` 2830–2879 (50) |
| `src/main/java/it/alex/npclife/CampManager.java` | 2088 | ~54 | 38 (tutti `static`) | `tickPregenInner()` 407–568 (162), `applyActiveAreas()` 1628–1758 (131), `tickEconomy()` 1853–1968 (116), `tickPregenCamps()` 576–665 (90), `foundStallOnce()` 2001–2071 (71), `register()` 155–218 (64), `onServerTick()` 229–293 (65) |

Non esiste una suite di test (`src/test` assente): la rete di sicurezza va
costruita prima di muovere codice (Fase 0). La verifica disponibile oggi è
compilazione Gradle + `verifica_jar.sh` + prova in gioco.

---

## 1. Principi non negoziabili (comportamento identico)

1. **Spostare, non riscrivere.** Ogni estrazione è un copia-incolla del corpo
   del metodo; cambiano solo: qualificazione dei campi/metodi (`this.` →
   `npc.` o accessor), visibilità (da `private` a package-private dove serve),
   e il punto di chiamata. Se durante una fase viene voglia di "migliorare"
   una condizione, un timer o una soglia: si annota e si rimanda a dopo il
   refactor. Mescolare refactor e cambio di comportamento rende impossibile
   attribuire una regressione.
2. **`NpcEntity` resta la facciata.** Tipo registrato, costruttore,
   `createAttributes()`, costanti `ANIM_*`/`CARAVAN_*`, accessor sincronizzati
   e tutta l'API pubblica attuale restano su `NpcEntity` come deleghe di una
   riga. Nessun chiamante esterno deve cambiare: `NpcLifeMod`,
   `TradeService`, `CultureService`, `EconomyService`, `CampManager`,
   `NpcLifeItems`, client (`NpcModel`, `BackpackLayer`, `NpcSkinTextures`).
   Stessa regola per `CampManager`: `register()`, `trySpawnCampNear()`,
   `pregenStop/Resume/Status()` restano lì come deleghe.
3. **Ordine di esecuzione congelato.** L'ordine dei controlli in `tick()`
   (960–1151) e in `onServerTick()` (229–293) *è* il comportamento: priorità
   migrazione/carovana > notte/sera > minori > economia > bisogni > lavoro,
   e per il server pregen → scoperta/area attiva → arrivi → economia →
   cultura → commercio → spawn esplorazione, con gli stessi offset di tick
   (`% 100`, `% 1200 == 0/300/600`). Le fasi spostano i blocchi, non li
   riordinano.
4. **Ordine e numero delle estrazioni casuali congelati.** `NpcEntity` ha
   ~58 riferimenti a `random`, `CampManager` ~14. Ogni `nextInt/nextDouble`
   spostato, aggiunto o saltato (anche via cortocircuito `&&`/`||` con effetti
   collaterali) cambia la sequenza per quell'NPC/mondo. In particolare:
   `jitterTimers()` (1154–1170) fa 11 estrazioni in sequenza fissa;
   `tick()` ne fa 5 in punti precisi; `wanderNear()` 6; `maybeDecideMigration()`
   3; `pickPregenCandidate()` 5. Nessun componente deve creare un proprio
   `Random`: si usa sempre `npc.random` / `level.random` esistenti.
5. **Persistenza congelata.** Chiavi NBT (`NpcJob`, `NpcBuilds`, `NpcHouses`,
   `NpcMigrating`, `NpcCaravan*`, `NpcMigrate*`, `NpcNextHunger`, `NpcFood`,
   `NpcKit`, `NpcInventory`, `HomeX/Y/Z`, più i tag di `FamilyData`,
   `Affinity`, `NpcEconomyData`), valori di default in lettura, clamp
   (es. `NpcFood` 0–20, fase carovana 0–2) e ordine di scrittura restano
   identici: i salvataggi esistenti devono ricaricarsi uguali.
6. **Dati sincronizzati congelati.** `DATA_ANIM_ACTION` (108–109) e
   `DATA_BACKPACK` (111–112) sono definiti con
   `SynchedEntityData.defineId(NpcEntity.class, …)` e registrati in
   `defineSynchedData()` (216–220) in quest'ordine. Restano dichiarati in
   `NpcEntity`; i componenti li leggono/scrivono tramite metodi della
   facciata. Spostare la dichiarazione in un componente (anche mantenendo
   `NpcEntity.class`) è un rischio inutile per zero guadagno.
7. **Confini di isolamento errori congelati.** In `CampManager` ogni
   sottosistema gira dentro `guard("nome", …)` (221–227): un'eccezione salta
   quel sottosistema per quel tick. Le estrazioni non devono fondere due
   `guard` in uno né spostare codice fuori dal suo `guard`.
8. **Niente nuove allocazioni nel percorso caldo.** Le deleghe sono chiamate
   di metodo su componenti già istanziati una volta nel costruttore; vietato
   creare oggetti/collezioni per tick "per pulizia" (es. snapshot di stato
   passati al cervello). Il costo deve restare quello attuale.

---

## 2. Mappa attuale di `NpcEntity`: chi fa cosa

I campi (79–200) sono già raggruppati per commenti di sezione, e questo è il
miglior punto di partenza: la scomposizione segue quei confini.

| Area | Campi (righe) | Metodi principali (righe) |
|---|---|---|
| Identità/lavoro base | `NAMES`, `JOBS`, `HOUSE_PLANK_COST` (80–88), `job`, `home`, `buildsDone`, `housesBuilt` (117–123) | `ensureIdentity` 588–620, `setJob/setHome` 459–460 |
| Animazioni/sguardo | `ANIM_*`, `DATA_*` (100–115), `animAction*`, `eat*`, `client*`, `appliedScale` (186–200) | `getAnimAction*` 275–285, `onSyncedDataUpdated` 288–302, `setAnimAction` 311–318, `tickAnimAction` 321–329, `lookAt*`/`faceToward`/`workAt` 332–365, `registerGoals` 232–270 |
| Carovana/migrazione | `migrating`, `caravan*`, `migrate*`, `nextMigrationCheckTick` (140–149) | `startCaravan/turnCaravanHome/finishCaravan` 383–411, `tickCaravan` 420–458, `maybeDecideMigration` 1409–1433, `tickMigration` 1441–1467 |
| Ritmo di vita | `lifeSpeedFactor` (161–166) | `setLifeSpeedFactor` 466–475, `refreshLifeSpeedFactor` 486–496, `scaledInterval` 499–503, `effectiveHouseCap/BuildCap` 506–515 |
| Inventario/bisogni | `inventory`, `foodLevel`, `mine*`, `pendingCollectUntilTick`, `nextHungerTick`, timer vari (124–139) | inventario 576–585, 642–713, 942–957; `tryEat/finishEating` 1478–1521; `collectNearbyDrops` 1528–1545; `shareFoodWith` 526–544 |
| Navigazione | `paceFactor`, `nav*`, `easedNavSpeed`, `stuck*`, `nextWanderTick` (167–180) | `adjustedSpeed` 739–751, `navigateTo` 765–802, `navigateToEntity` 810–837, `stopNavigation` 841–847, `easeNavigationSpeed` 857–875, `clampAngleStep` 877–880, `smoothRotations` 890–901, `canLookAround` 905–907, `stuckWatchdog` 916–934, `moveHome` 937–940, `wanderNear` 1187–1221 |
| Cervello (orchestrazione) | `nextThinkTick`, `nextBuildTick`, `nextActionTick`, `timersJittered` | `tick` 960–1151, `jitterTimers` 1154–1170, `savingForHouse` 1173–1177 |
| Lavoro/costruzione | (usa `buildsDone`, `housesBuilt`, `mine*`, `nextCraftTick`) | `buildSmallThing` 1228–1269, `plantSomething` 1272–1292, `findFreeSpotNearHome` 1294–1308, `placeIfAir` 1310–1314, `maybePlaceCampfire` 1320–1339, `buildHouse` 1347–1400, mining 1611–1772, craft 1779–1861, `tickCombat/fleeFrom` 1552–1607 |
| Famiglia/sociale | `family`, `affinity`, `appliedStage`, `lastAgeTick`, `nextFamilyDayTick`, `nextPlayTick`, `lastSocialTick` (150–157) | `familyTick` 1866–1901, ciclo vita 1904–2034, gioco/serata 2050–2112, `dailyFamilyCheck` 2115–2139, corteggiamento/coppia/figli 2142–2340, `tickChild/tickTeen` 2343–2393, parentela 2395–2425 |
| Presentazione/interazione | `nextVisualTick`, `lastNameplate`, `lastPlate*`, `lastGreetTick`, `lastTradeTick` | targhetta 2427–2460, `tickVisuals` 2470–2503, `jobLabel/hearts/announceNearby` 2519–2535, `minorInteract` 2538–2568, `familyLine` 2571–2601, `greetNearbyPlayer` 2642–2672, `interactAt` 2675–2786 |
| Economia (lato NPC) | `economyData`, `nextEconomyTick` (158–160) | `ensureEconomyIdentity` 561–573, `tickEconomyCustomer` 2609–2640, `cleanupEconomyOnDeath` 2973–3007 |
| Ciclo vita/persistenza | `kitGiven`, `deathDropped` | costruttore 201–214, `addAdditionalSaveData` 2789–2827, `readAdditionalSaveData` 2830–2879, `die` 2882–2963, suoni 3016–3020 |

Nota: `FamilyData`, `Affinity`, `NpcEconomyData` sono già oggetti separati —
il refactor non li tocca, sposta solo la logica che li usa.

## 3. Architettura di destinazione `NpcEntity`

Package nuovo `it.alex.npclife.npc` (o sottocartella equivalente). Sei
componenti richiesti + due trasversali inevitabili (animazione e
persistenza/presentazione: senza di loro finirebbero schiacciati dentro
bisogni/navigazione, ricreando il problema in piccolo).

| Componente | Responsabilità | Campi che si porta | Metodi candidati (righe attuali) | ~Righe |
|---|---|---|---|---|
| `NpcNeeds` (bisogni) | fame, mangiare, inventario, raccolta drop, condivisione cibo | `inventory`, `foodLevel`, `nextHungerTick`, `pendingCollectUntilTick`, `eatFoodItem`, `eatPrevHandItem`, `eatRestoreTick` | 526–544, 576–585, 642–713, 942–957, 1478–1545, `countFood` 2252–2258 | ~330 |
| `NpcBrain` (cervello) | orchestrazione think: LOD, priorità, scelta attività per mestiere/fase/orario. **Non** possiede logica di dettaglio | `nextThinkTick`, `nextBuildTick`, `nextActionTick`, `timersJittered`, `lifeSpeedFactor` | `tick` (parte server, 960–1151), `jitterTimers` 1154–1170, `savingForHouse` 1173–1177, ritmo 462–515 | ~330 |
| `NpcNavigation` (navigazione) | pathfinding con dedup/backoff, rampa velocità, watchdog incastro, rotazioni fluide, sguardo | `paceFactor`, `nav*`, `easedNavSpeed`, `lastNavIssueTick`, `navBackoffUntilTick`, `nextWanderTick`, `stuck*` | 332–365, 717–940, `wanderNear` 1187–1221 | ~330 |
| `NpcWork` (lavoro) | costruzione, piantagione, falò, mining, craft/equip, combattimento/fuga, carovana e migrazione (viaggi di lavoro) | `buildsDone`, `housesBuilt`, `mine*`, `nextCraftTick`, `nextCombatScanTick`, `migrating`, `caravan*`, `migrate*`, `nextMigrationCheckTick` | 367–458 (parte carovana), 1228–1467, 1552–1861 | ~750 |
| `NpcSocial` (sociale/famiglia) | invecchiamento, fasi, gioco, serata, corteggiamento, coppia, figli, minori, saluti, dialogo | `family`, `affinity`, `appliedStage`, `lastAgeTick`, `nextFamilyDayTick`, `nextPlayTick`, `lastSocialTick`, `lastGreetTick` | 518–552, 1866–2425, 2538–2601, 2642–2672 | ~750 |
| `NpcLifecycle` (ciclo vita) | identità iniziale, economia lato NPC, morte e pulizie, interazione col player | `job`, `home`, `kitGiven`, `deathDropped`, `economyData`, `nextEconomyTick`, `lastTradeTick` | 459–460, 554–639, 2609–2640, 2675–2786, 2882–3013 | ~420 |
| `NpcAnimation` (trasversale) | azione sincronizzata server+client, targhetta, particelle | `animAction`, `animActionUntilTick`, `client*`, `appliedScale`, `nextVisualTick`, `lastNameplate`, `lastPlate*` | 275–329, 2427–2535 | ~180 |
| `NpcPersistence` (trasversale) | NBT in/out, delegando ai componenti proprietari dei campi | nessuno proprio | 2789–2879 | ~90 |

`NpcEntity` finale stimata: **600–800 righe** (dichiarazioni, costanti,
costruttore, `defineSynchedData`, `createAttributes`, `registerGoals`,
`tick()` scheletro che delega, API pubblica-delega, suoni). Non serve
scendere oltre: una facciata più magra richiederebbe di rompere l'API
pubblica, che è fuori scope.

### Come i componenti accedono allo stato condiviso

- Ogni componente è istanziato una volta in `NpcEntity`
  (`final NpcNeeds needs = new NpcNeeds(this);` ecc.) e tiene un
  riferimento `final NpcEntity npc`. Costruttori **senza effetti
  collaterali** e senza riferimenti a `ServerLevel`: gli NPC esistono anche
  lato client, dove i componenti server non devono fare nulla.
- Stato condiviso da più componenti (`job`, `home`, `foodLevel` letto da
  lavoro/sociale/economia, `family.stage()` letto ovunque) **resta in
  `NpcEntity`** nelle prime fasi, esposto con accessor package-private;
  si sposta nel componente proprietario solo quando tutti i lettori sono già
  stati estratti (vedi ordine fasi). Questo evita la fase intermedia
  peggiore: campi spostati ma metà codice che li raggiunge con catene
  `npc.work().x` in punti caldi.
- **Accesso cross-istanza**: oggi il codice usa l'accesso `private` tra
  istanze della stessa classe, che si rompe appena il metodo cambia classe:
  `other.foodLevel` (534), `child.foodLevel` (2146, 2150),
  `other.family.*` (1988–1990, 2042, 2104–2105, 2125, 2165, 2915–2954,
  3010–3012), `partner.family.*` e `partner.home` (2211–2233, 2292–2337),
  `child.home` (2954), `partner.updateDisplayName()`, `partner.countFood()`,
  `other.lookAtEntity()`. Regola: ogni accesso del genere diventa una
  chiamata al componente dell'altro NPC (`other.needs().…`,
  `partner.social().…`) o a un accessor della facciata, **nella stessa
  fase** in cui si sposta il metodo che lo contiene. È il punto dove un
  refactor meccanico distratto introduce più facilmente cambi di
  comportamento (es. leggere una copia invece del campo vivo).

## 4. Dipendenze e cicli (`NpcEntity`)

Cicli interni reali (non eliminabili senza cambiare comportamento: vanno
resi espliciti tramite la facciata, non "risolti"):

- **Cervello → tutto**: `tick()` chiama ~40 metodi di ogni area; è
  l'orchestratore, quindi `NpcBrain` dipende da tutti i componenti e nessun
  componente deve dipendere da `NpcBrain` (se serve un timer del cervello,
  es. `nextBuildTick` letto da `tickTeen` 2372–2393, lo si espone dalla
  facciata).
- **Sociale ↔ Lavoro**: `tickTeen` chiama `plantSomething/buildSmallThing`;
  `chooseTeenPath` (1982–2034) assegna `job`; `leastCommonJob` legge i job
  del campo; `onStageChanged` chiama `ensureIdentity`.
- **Sociale ↔ Bisogni**: `feedMinorChildren` (2142–2157) e
  `shareFoodWith` (526–544) muovono `foodLevel` altrui; `tryHaveChild`
  legge `foodLevel` di entrambi i partner (2240).
- **Bisogni ↔ Animazione**: `tryEat/finishEating` gestiscono cibo in mano e
  posa `ANIM_EAT`; `tickAnimAction` (321–329) chiama `finishEating` alla
  scadenza — l'animazione conosce la fine del pasto.
- **Lavoro ↔ Bisogni**: `foodLevel` e inventario condizionano costruire
  (1228–1400), minare (1684–1735), craftare (1779–1832); il mining produce
  `pendingCollectUntilTick` che il cervello consulta.
- **Navigazione ↔ Animazione**: i goal anonimi in `registerGoals`
  (232–270) leggono `animAction` e `canLookAround()`; `greetNearbyPlayer`
  e `tickCaravan` impostano pose in base allo stato di navigazione.
- **Ciclo vita ↔ tutto**: `die()` (2882–2963) tocca famiglia (lutto,
  adozione, corteggiamento), economia, inventario, animazione;
  `spawnBaby` (2288–2332) crea un nuovo `NpcEntity` e gli imposta
  `lifeSpeedFactor`, fase e nome; `ensureIdentity` chiama
  `ensureEconomyIdentity` e `refreshNameplate`.

Cicli esterni (già esistenti, da non aggravare):

- `NpcEntity.tickCaravan` → `TradeService.onArrived` (riga ~449);
  `TradeService` → `startCaravan/finishCaravan/turnCaravanHome/
  setCaravanCargo/caravanPhase()` sugli NPC.
- `CultureService` → `shareFoodWith`, `celebrateAt`, `familyData()`,
  `affinityData()`, `getJob()`, `getHome()`; `NpcEntity` →
  `CultureService.greetingPhrase/recordDefence/…` (combat, saluti, coppia).
- `EconomyService` ↔ `NpcEntity` (`getEconomyData`, inventario);
  `NpcEntity.tickEconomyCustomer/cleanupEconomyOnDeath` → `CampRegistry`
  (business) e `EconomyService`.
- `NpcEntity.refreshLifeSpeedFactor` → `CampRegistry` (campo scoperto o
  no); `CampManager` → `setLifeSpeedFactor(1.0)` alla scoperta,
  `setHome/setJob/ensureIdentity` a spawn/arrivi.
- Client: `NpcModel` usa costanti `ANIM_*` e getter `getAnimAction*`;
  `BackpackLayer` usa `hasBackpack()`.

Conclusione: i componenti **non** devono importare i servizi esterni più di
quanto già facciano i metodi spostati; le chiamate ai servizi restano dove
sono, cambia solo la classe che le ospita.

---

## 5. Mappa attuale e destinazione `CampManager`

`CampManager` è tutto `static`: 38 campi statici, di cui ~25 di sola
pre-generazione (90–132). Responsabilità mescolate:

| Area | Righe | Stato proprio |
|---|---|---|
| Registro eventi + orchestrazione tick | `register` 155–218, `guard` 221–227, `onServerTick` 229–293 | `LAST_ANCHOR`, `tickCounter`, `nextArrivalGameTime`, `hardwareMessageSent` |
| Fondazione campo da esplorazione | `trySpawnCampNear` 302–360, `arrivalInterval` 296–299 | nessuno (usa `level.random`) |
| Pre-generazione | 380–1377 (~1000 righe: `tickPregenInner` 407–568, `tickPregenCamps` 576–665, `tickPregenQueue` 675–726, coda/anelli 729–868, bossbar/stato/comandi 1070–1238, candidato 1250–1377, classe interna `PregenCandidate` 134–151) | ~25 campi `pregen*`, `PREGEN_TICKET`, `lastPregenBossbarName` |
| Watchdog/pacing/disco | `sampleWatchdog` 879–914, `effectivePregenIntervalTicks/Concurrency` 917–932, `checkPregenDiskAndMemory` 941–985, stime 988–1066 | `watchdog*`, `tickPeriodEmaMs`, `memory*` |
| Ricerca sito + costruzione campo | `surfaceSpot` 1387–1422, `hasArtificialNear/isArtificial*` 1424–1505, `buildSmallCamp` 1511–1544, `spawnCampNpcs` 1546–1572, `placeIfAir` 2083–2087 | `SLOPE_CORNERS`, `JOBS` |
| Scoperta + aree attive | `checkDiscovery` 1574–1606, `applyActiveAreas` 1628–1758, `coverageChunks` 1761–1773 | `lastActiveAreaKey`, `lastPregenActiveKey` |
| Arrivi viandanti | `maybeArrival` 1783–1843 | nessuno proprio (scheduling in `onServerTick`) |
| Economia lato campi | `tickEconomy` 1853–1968, `dropStockAtShop` 1971–1981, `restockOnce` 1983–1999, `foundStallOnce` 2001–2071, `announceNear` 2074–2081 | nessuno proprio |

Destinazione (stesso package `it.alex.npclife`, classi package-private o
pubbliche con facciata in `CampManager`):

| Nuova classe | Contenuto (righe attuali) | ~Righe |
|---|---|---|
| `CampManager` (facciata) | `register`, `guard`, `onServerTick`, deleghe API pubblica | ~200 |
| `PregenService` | 380–1377 + `PregenCandidate` + campi `pregen*` + reset di avvio/arresto | ~1050 |
| `ServerWatchdog` | 879–932 + campi `watchdog*/memory*/tickPeriodEmaMs`; espone `level()` letto da pregen e aree attive | ~90 |
| `CampSiteFinder` | `surfaceSpot`, `hasArtificialNear`, `isArtificial*`, `SLOPE_CORNERS` (1387–1505) | ~120 |
| `CampSpawner` | `trySpawnCampNear`, `buildSmallCamp`, `spawnCampNpcs`, `placeIfAir`, `JOBS` (302–360, 1511–1572, 2083–2087) | ~150 |
| `CampDiscovery` + `ActiveAreas` (o una `CampActivation`) | 1574–1773 + `lastActiveAreaKey/lastPregenActiveKey` | ~210 |
| `CampArrivals` | `maybeArrival`, `arrivalInterval` (296–299, 1783–1843) | ~70 |
| `CampEconomy` | 1853–2081 | ~230 |

Punti delicati specifici:

- **`tickCounter` è condiviso**: lo incrementa `onServerTick`, lo leggono
  pregen (pacing, timeout, completamenti/min), watchdog e `pregenResume`.
  Resta in `CampManager` (o in un piccolo stato condiviso) e viene passato
  come parametro; non duplicarlo in `PregenService`, altrimenti gli offset
  `% 100/% 1200` e i timeout divergono.
- **`watchdogLevel` è letto da tre aree**: `effectivePregenIntervalTicks/
  Concurrency`, `tickPregenInner`, `applyActiveAreas`. `ServerWatchdog`
  deve essere estratto **prima** di pregen e aree attive, con getter.
- **Reset in `register()`**: il blocco `SERVER_STARTING` (166–196) azzera
  stato di tutte le aree in un ordine preciso; ogni estrazione sposta il
  suo pezzo di reset nella classe proprietaria (`PregenService.reset()`
  ecc.) chiamato dallo stesso punto. Idem `SERVER_STOPPING` →
  `savePregenState` + `hidePregenBossbar`, e disconnessione/cambio
  dimensione → `LAST_ANCHOR`.
- **Ticket e chunk forzati**: `PREGEN_TICKET` (ticket asincroni) e i chunk
  forzati posseduti via `CampRegistry.ownedForcedChunks()` in
  `applyActiveAreas` sono risorse da rilasciare esattamente come oggi;
  l'estrazione non deve cambiare chi li crea/rilascia né i nomi
  (`"npclife_pregen"`).
- **Niente conversione a istanza in questo refactor.** Passare da `static`
  a un oggetto `CampManager` singleton è desiderabile ma è un secondo
  refactor: prima si separano le responsabilità a parità di forma (classi
  con metodi/stato statici o singola istanza interna), poi, se serve, si
  de-staticizza. Farlo insieme raddoppia la superficie di errore.

---

## 6. Ordine delle fasi

Regole per ogni fase: un solo componente (o una sola area CampManager) per
volta; commit separato; compilazione main+client verde; diff rivisto come
"spostamento" (corpi identici); smoke test mirato (sezione 7); mai due fasi
nello stesso commit. Le due classi si refactorano **in sequenza, non in
parallelo**: prima `CampManager` (confini più netti, stato statico, API
pubblica minuscola: 5 metodi), poi `NpcEntity` (più cicli). In alternativa
si può iniziare da `NpcEntity` Fase 1–2 (puri/inventario) se si vuole
validare il metodo sul file più rischioso; l'importante è non aprire
entrambi i fronti insieme.

### Fase 0 — Baseline (nessun codice spostato)
- Tag/commit di partenza; build completa e `verifica_jar.sh` verdi.
- Checklist smoke scritta (sezione 7) eseguita una volta sul codice
  attuale, con mondo di prova salvato e riusato a ogni fase (stesso seed,
  stessi campi): è l'oracolo comportamentale, visto che non ci sono test.
- Salvataggio "golden": mondo con NPC adulti/minori/coppia, carovana in
  viaggio, migrante, campo pre-generato non scoperto; a ogni fase si
  ricarica e si verifica che nessuno stato si azzeri o duplichi.
- Facoltativo ma consigliato: test unitari minimi sulle funzioni pure
  (Fase 1) prima di spostarle.

### CampManager
1. **Funzioni pure** → `CampSiteFinder`/`PregenService` (solo metodi senza
   stato): `perimeterOffset` 811–816, `diskEstimateText` 1016–1018,
   `pregenPhaseName` 380–388, `coverageChunks` 1761–1773,
   `isArtificial/isArtificialUncached` 1467–1505, `placeIfAir` 2083–2087.
   Rischio: minimo. Valida il procedimento.
2. **`ServerWatchdog`** (879–932 + campi): `sampleWatchdog` resta chiamato
   per primo in `onServerTick`; getter per `watchdogLevel`,
   `tickPeriodEmaMs`, `memoryUsedRatio` usati da pregen/stato/aree attive.
3. **`CampSiteFinder` + `CampSpawner`** (1387–1572, 302–360): attenzione
   all'ordine delle estrazioni `level.random` in `trySpawnCampNear`
   (angolo/distanza per tentativo) e in `spawnCampNpcs` (nomi/mestieri);
   `CultureService.onCampFounded` resta chiamato dopo `addCamp`+
   `spawnCampNpcs`, in entrambi i rami (sito ricco / miglior sito).
4. **`CampActivation`** (scoperta + aree attive, 1574–1773): `checkDiscovery`
   sveglia gli NPC (`setLifeSpeedFactor(1.0)`), `applyActiveAreas` gestisce
   chunk forzati posseduti e rotazione pre-scoperta; i due `guard`
   restano separati e allo stesso offset (`tickCounter % 100`).
5. **`CampArrivals` + `CampEconomy`** (1783–2081): nessuna stato proprio,
   ma `tickEconomy` è lungo (116 righe) e chiama `EconomyService`/
   `PriceCatalog`: spostamento verbatim, niente riordino dei controlli
   giornalieri.
6. **`PregenService`** (380–1377 + `PregenCandidate` + ~25 campi + reset):
   ultimo perché è il blocco più grande e con più stato; a questo punto
   watchdog e spawner sono già fuori e le sue dipendenze sono solo
   `CampRegistry`, `NpcLifeConfig`, `CampSpawner.buildSmallCamp/
   spawnCampNpcs`, `CampSiteFinder.surfaceSpot`. `pregenStop/Resume/
   Status` restano deleghe in `CampManager` (le chiama `NpcLifeMod`).
   Verifiche extra: bossbar mostrata/nascosta, ticket rilasciati a
   stop/arresto server, ripresa da stato salvato nel registro.

### NpcEntity
1. **Funzioni pure/stateless**: `clampAngleStep` 877–880, `lerpScale`
   1936–1941, `toyItem` 2069–2081, `professionItem` 2083–2092,
   `chunkLoaded` 717–722, `canModifyWorld` 723–725 (legge solo config/
   gamerule), `countLogs` resta con inventario. Possono diventare metodi
   statici dei componenti di destinazione.
2. **`NpcNeeds` — inventario prima, fame dopo**: prima i metodi
   inventario (576–585, 642–713, 942–957) con campo `inventory`; poi
   `tryEat/finishEating/collectNearbyDrops/shareFoodWith` con `foodLevel`
   e campi `eat*`. L'API pubblica (`addToInventory`, `countItem`,
   `consumeItem`, `hasInventorySpaceFor`, `foodLevelValue`,
   `shareFoodWith`) resta delega in `NpcEntity`. Attenzione:
   `setEquipmentPreserving/equipFromInventory` toccano equipaggiamento
   vanilla dell'entità, non solo il container.
3. **`NpcNavigation` + `NpcAnimation` insieme** (sono intrecciati dai goal
   e dallo sguardo): navigazione 717–940 + `wanderNear`; animazione
   275–365 + targhetta/visual 2427–2535. `registerGoals` resta in
   `NpcEntity` ma i goal anonimi devono leggere lo stato tramite accessor
   (`animAction()` / `canLookAround()`) con le stesse condizioni e lo
   stesso cortocircuito. `DATA_*` e costanti restano in `NpcEntity`.
   `paceFactor` si calcola nel costruttore dall'UUID: il componente lo
   riceve, non lo ricalcola in un momento diverso.
4. **`NpcWork`**: costruzione/piantagione/falò (1228–1400), mining+craft
   (1611–1861), combattimento/fuga (1552–1607), poi carovana/migrazione
   (383–458, 1409–1467). È il blocco più grande: dividerlo in due commit
   (lavoro stanziale, poi viaggi). `buildsDone/housesBuilt/mine*` si
   spostano qui; `savingForHouse` e i tetti `effective*Cap` restano
   accessibili al cervello via facciata finché il cervello non è estratto.
5. **`NpcSocial`**: famiglia/sociale (1866–2425) + saluti/dialogo
   (2538–2601, 2642–2672). Qui si concentrano gli accessi cross-istanza
   (sezione 3): convertirli tutti nella stessa fase. `tickChild/tickTeen`
   chiamano bisogni/lavoro/navigazione già estratti: è il motivo per cui
   sociale viene dopo lavoro e bisogni. `spawnBaby` crea entità: verificare
   ordine nome→famiglia→`lifeSpeedFactor`→fase→annunci.
6. **`NpcLifecycle` + `NpcPersistence`**: identità (588–639), economia
   lato NPC (561–573, 2609–2640), `interactAt` (2675–2786), `die` +
   `cleanupEconomyOnDeath` (2882–3007), NBT (2789–2879). Ultimi perché
   toccano tutto; a questo punto ogni campo ha un proprietario e
   `NpcPersistence` delega a ciascun componente la sua fetta di tag,
   mantenendo chiavi/ordine/default identici. `die` va spostato verbatim:
   ordine drop → famiglia/lutto/adozione → economia → `super.die` (o
   l'ordine attuale, qualunque esso sia) non si tocca.
7. **`NpcBrain` per ultimo**: si sposta il corpo server di `tick()`
   (960–1151) e `jitterTimers` in `NpcBrain.think(level, now)`;
   `NpcEntity.tick()` resta scheletro: `easeNavigationSpeed` prima di
   `super.tick()`, snapshot yaw/pitch, `super.tick()`, poi
   `smoothRotations/stuckWatchdog/tickAnimAction` e delega al cervello —
   **nello stesso ordine attuale**, perché rotazioni e watchdog girano ogni
   tick, il pensiero solo a scadenza `nextThinkTick`. Solo ora
   `lifeSpeedFactor`, `scaledInterval`, `effective*Cap` si spostano nel
   cervello (i lettori sono già componenti che passano dalla facciata).

Stima: 6 fasi CampManager + 7 fasi NpcEntity (+ Fase 0), ciascuna da
mezza giornata a una giornata incluso smoke test; `PregenService` e
`NpcSocial` sono le più lunghe. Il valore è già parziale dopo ogni fase:
non serve completare tutto per beneficiare (es. fermarsi dopo navigazione
e bisogni lascia comunque `NpcEntity` sotto le ~2200 righe).

---

## 7. Verifica per fase (in assenza di test automatici)

1. `./gradlew compileJava compileClientJava` (o task equivalenti) verde;
   nessuna warning nuova su deprecazioni.
2. Diff meccanico: il corpo spostato deve risultare identico a meno di
   qualificazioni/visibilità. Controllo pratico: `git diff -M` e lettura
   riga per riga dei soli punti di chiamata cambiati; conteggio delle
   estrazioni `random.` prima/dopo identico per file toccato.
3. `bash verifica_jar.sh` sul jar prodotto.
4. Smoke in gioco sul mondo golden (Fase 0), mirato alla fase:
   - bisogni: NPC affamato mangia, condivide cibo, raccoglie drop;
   - navigazione/animazione: camminata senza scatti testa, incastro in un
     angolo (watchdog), pose lavoro/mining/mangiare/saluto/riposo;
   - lavoro: costruttore accumula assi e costruisce, raccoglitore pianta,
     mining tronco/pietra con attrezzo che si consuma, craft equip;
   - sociale: serata al falò, corteggiamento→coppia→bambino, bambino che
     segue il caregiver, teen che sceglie percorso, lutto/adozione a morte
     di un genitore;
   - ciclo vita: reload mondo (stato identico), morte NPC (drop una sola
     volta, business pulito), click destro (dialogo/scambio) su adulto e
     minore;
   - CampManager: campo da esplorazione, scoperta campo pre-generato
     (ritmo normale da subito), area attiva che segue il player senza
     lasciare chunk forzati orfani, arrivo viandante di giorno, economia
     (negozio apre/vende/rifornisce), pregen completo con
     status/stop/resume e riavvio server a metà pregen.
5. Prestazioni: stesso mondo, confronto MSPT a occhio/log watchdog prima e
   dopo le fasi che toccano `tick()`/`onServerTick()`; nessuna nuova
   allocazione evidente nel percorso caldo.

## 8. Rischi principali e mitigazioni

| Rischio | Dove | Mitigazione |
|---|---|---|
| Sequenza casuale alterata (ordine/numero estrazioni, cortocircuiti) | `jitterTimers`, `tick`, `wanderNear`, `trySpawnCampNear`, `pickPregenCandidate`, `spawnCampNpcs/maybeArrival` | Spostamento verbatim; conteggio `random.` nel diff; niente `Random` nuovi |
| Accessi cross-istanza `private` convertiti male (copia vs campo vivo) | sociale/bisogni/morte (righe in sezione 3) | Conversione nella stessa fase del metodo; accessor che espongono il campo vivo, non copie |
| Dati sincronizzati/animazione rotti lato client | `DATA_ANIM_ACTION/BACKPACK`, `onSyncedDataUpdated`, goal sguardo | Dichiarazioni e ordine registrazione restano in `NpcEntity`; smoke client a ogni fase 3+ |
| Salvataggi vecchi illeggibili o stato azzerato | NBT 2789–2879, stato pregen in `CampRegistry` | Chiavi/default/clamp congelati; mondo golden ricaricato a ogni fase |
| Ordine tick/priorità cambiato | `tick()` 960–1151, `onServerTick()` 229–293 | Cervello estratto per ultimo; offset e `guard` congelati |
| Risorse non rilasciate (ticket pregen, chunk forzati, bossbar) | `PregenService`, `applyActiveAreas`, reset `register()` | Reset spostato col proprietario, chiamato dallo stesso punto; test stop/riavvio |
| Componenti server istanziati/attivi lato client | costruttore `NpcEntity` | Costruttori componenti senza effetti; nessun riferimento `ServerLevel` nei campi |
| Regressione prestazionale da deleghe/allocazioni | percorso caldo think/navigazione | Componenti pre-istanziati; vietate allocazioni per tick; confronto MSPT |
| Refactor che "migliora" di nascosto (soglie, timer, intelligenza) | ovunque | Regola 1: miglioramenti annotati e rimandati a commit separati post-refactor |

## 9. Cosa NON fare in questo refactor

- Niente `Brain`/goal vanilla nuovi, niente ECS, niente enum per `job`
  (oggi stringhe `"costruttore"` ecc. salvate in NBT e confrontate in più
  file), niente unificazione dei timer, niente cambio di intervalli think/
  LOD, tetti costruzione, velocità o soglie fame.
- Niente de-staticizzazione di `CampManager` insieme alla separazione.
- Niente spostamento di costanti `ANIM_*/CARAVAN_*` o dell'API pubblica:
  romperebbe client e servizi per zero beneficio interno.
- Niente estrazione "a file" senza proprietario dello stato: ogni campo
  deve avere esattamente un componente proprietario alla fine della sua
  fase, altrimenti si creano due fonti di verità.

## 10. Decisioni da prendere prima di iniziare

1. Package e nomi: `it.alex.npclife.npc` con componenti `NpcNeeds/Brain/
   Navigation/Work/Social/Lifecycle/Animation/Persistence`, oppure nomi
   italiani coerenti con commenti e mestieri (`Bisogni`, `Cervello`, …).
   Il codice attuale usa identificatori inglesi e commenti italiani:
   consigliato restare sull'inglese per gli identificatori.
2. Visibilità: componenti `public` con metodi package-private dove
   possibile; accessor di facciata package-private per lo stato condiviso,
   per non allargare l'API pubblica.
3. Se aggiungere in Fase 0 qualche test unitario sulle funzioni pure
   (perimetro pregen, `clampAngleStep`, `lerpScale`, stime disco) come
   prima rete: consigliato, costo basso, beneficio immediato nelle fasi 1.
4. Punto di arresto accettabile: il piano è pensato per potersi fermare a
   fine di qualsiasi fase lasciando il codice coerente; decidere in anticipo
   se l'obiettivo è tutto il piano o solo le fasi a maggior valore
   (CampManager 1–4, NpcEntity 2–4) riduce il rischio di refactor infinito.
