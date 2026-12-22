# Giro 6 — D: diagnosi rotti=0 (prova distante strict, jar build 175)

Sola lettura: log `server_test/distant_proof_log.txt`, codice `src/`, parsing
Anvil/NBT di `server_test/world_distant_proof` (blocchi, entità, `npclife_camps.dat`).
Nessuna modifica a `src/`.

## Verdetto in una riga

**Bug LOS in `tickMining`: `inReach` è matematicamente sempre falso per un
blocco solido, quindi nessun NPC entra mai nella fase "colpisci e rompi" —
legno, pietra, ferro e cava terra inclusi.** Non è lo scenario, non è il LOD,
non è il leader: spiega anche la prova pre-leader (piazzati +8, craftati +4,
rotti/depositati 0).

## Causa esatta

`NpcEntity.java:7508-7510` (`tickMining`, riga 7478):

```java
boolean inReach = eyeDistSqr <= 4.2 * 4.2
        && Math.abs(mineTarget.getY() - this.blockPosition().getY()) <= 3
        && losClear(level, this.getEyePosition(), Vec3.atCenterOf(mineTarget));
```

`losClear` (riga 6828) fa `level.clip(eye → centro del blocco, COLLIDER)` e
ritorna `hit.getType() == MISS`. Ma il raggio termina **al centro del blocco
target**, che è solido (log/stone/grass: cubo pieno): il clip colpisce sempre
la faccia del target prima del centro → hit = `BLOCK`, mai `MISS` →
`losClear` sempre `false` → `inReach` sempre `false`.

Conseguenza a ogni tentativo, per tutti e 4 gli NPC:

1. `startMining` riesce (vedi sotto), NPC viaggia allo stand validato.
2. `tickMining` resta nel ramo `!inReach`: `navigateTo(mineStandPos)`.
3. Arrivato, navigazione finita ma "fuori portata" → dopo >100 tick
   (riga 7519) `blacklistMine(target, 6000 tick)` + `clearMineTarget`.
4. Think successivo: nuovo target, stesso ciclo. `mineProgress` (riga 7539)
   non viene mai raggiunto: **rotti resta 0 per costruzione**.

Prova che il resto della catena funziona e arriva sul posto:

- Posizioni snapshot: gli NPC escono dal recinto e si spostano (warmup già
  fuori a nord/ovest; a 6000 tick Valentina a 127,67,190, Francesca
  134,66,199…). Rotte spaziali salvate con waypoint **138,66,207** — lo stand
  ovest dell'affioramento seminato — e portale cancello 128,65,216
  (Martina, Andrea, Francesca). Gate/route quindi percorribili.
- Nessun luogo `MINING`/`WOOD` in memoria personale né bacheca (solo
  HOME/STORAGE/DANGER/ANIMAL/BED): il ricordo si crea solo a blocco rotto
  (riga 7565 circa), mai successo. DANGER agli angoli del recinto
  (135,65,214 / 135,66,200) = stuckWatchdog contro la recinzione durante
  questi viaggi.
- `LeaderBoard` salvata: failure "timeout senza progresso" per lana, legno,
  pietra, ferro, cibo — gli incarichi scadono (timeout 6000, cooldown 12000)
  senza stock, esattamente il sintomo a valle.
- Se `inReach` fosse vero, un solo think lontano basterebbe a rompere:
  `elapsed` cappato a 40, progresso = 40 × digSpeed ≥ 40 (terra: needed 18;
  stone con piccone legno: needed 45, progresso 80; log con ascia: 60 vs 80).
  Timer/progresso non sono il problema.

## Perché la cava terra non ha salvato la prova

Doveva scattare e quasi certamente scattava come *target*, ma moriva allo
stesso LOS. Nel mondo salvato ci sono **~597 blocchi terra validi** entro
raggio 48 (grass/dirt, |Δy|≤2 da home 128,67,208, dist²>36, sopra libero,
niente vicini artificiali), i più vicini subito dentro il bordo recinto
(122,66,207 / 134,65,207 / 124,66,213…) con stand raggiungibili a 3-6 passi.
`tickCampNeed` (riga 6434) chiama `tryMineKind("terra")` dopo log/stone per
legno/pietra/ferro; i timer sono separati (`nextTerraMineTick`, retry far
600-1199 tick, riga 4140) e non bloccano. Il blocco terra è però solido come
gli altri → stesso `inReach=false` → blacklist e via. Idem deposito:
`campNeedCarryingEnough` (8 dirt / 12 cobble / 4 log) mai raggiunto perché
niente viene raccolto → depositati=0 è conseguenza, non causa separata.
Piazzati=0 in questa run (vs +8 pre-leader): `tryMine` "riesce" a partire e
ritorna `true`, quindi il ramo mestiere con `plantSomething/buildSmallThing`
quasi non si raggiunge; il leader costruttore è escluso da quel ramo.

## Ipotesi scartate (con evidenza)

- **LOD / pre-scoperta / active area**: campo da console `Discovered=1`,
  `Pregenerated=0` in `npclife_camps.dat`; log "area attiva su 1 campo/i
  scoperti [128, 67, 208]". `refreshLifeSpeedFactor` → ritmo 1.0, niente
  lentezza pre-scoperta. LOD far vero (nessun player): think 100-140 tick
  (`lodFarThinkTicks=100`), ma i tick NPC avanzano (871→7099→…→25885) e la
  cascata è la stessa. Contribuisce solo a rendere lo stuck-check (>100 tick)
  scattante al think successivo all'arrivo — irrilevante finché LOS è rotto,
  da rivedere dopo (sotto).
- **Routine prima di `tickCampNeed`** (`maybeStartRoutine` riga 4579,
  `maybeCraftAndEquip`): cassa iniziale vuota (legno 32 = 4×8 assi kit,
  cibo 12 = 4×3 pane kit; cassa 128,67,203 vuota a fine prova, ritirati=0)
  → niente routine cassa; banco solo all'inizio (craftati 2 a testa per i
  non-leader: bastoni + utensile), poi `needsBenchCraft=false`. Non è
  starvation da routine.
- **Leader che occupa Valentina**: il piano la assegna davvero a se stessa
  (unica opzione per il bisogno scoperto, `LeaderBoard.assign` →
  `LEADER_ONLY_OPTION`, `leaderWorking=true`) e `tickDayWork` riga 4060 le fa
  eseguire `tickCampNeed`, non solo `tickLeaderDuty`. Il duty non la blocca.
  Il suo problema vero è l'utensile (sotto), ma anche lei sarebbe morta sul LOS.
- **Scenario senza risorse**: falso per pietra/terra. Affioramento seminato
  (`CampResources.seedOutcrop`, 26 blocchi totali nel log) a est:
  x138-140, z206-208, 11 blocchi stone/coal/iron esposti senza vicini
  artificiali, ferro a 140,66,207. Terra abbondante (sopra). Vero invece per
  il **legno**: unico albero vero a 143,65-68,182 (~30 blocchi), il resto sono
  4 alberelli seminati (non log) e tronchi decorativi del campo esclusi da
  anti-grief/vicini artificiali. Con ricerca casuale 420 campioni su 97×97
  colonne, colpire quella colonna ≈4% a tentativo: il legno fallirebbe spesso
  anche a LOS sistemato (secondario, sotto).
- **Blacklist/distanza ricerca**: blacklist 6000 tick per blocco (riga 7236)
  è un effetto del ciclo LOS, non la causa; terra è troppo abbondante per
  esaurirsi. Raggio 48 e gate-fallback in `startMining` (riga 7383) bastano
  per affioramento e terra vicina.

## Problemi secondari veri (dopo il fix LOS, in ordine)

1. **Leader senza piccone, mai al banco.** Valentina è `costruttore`: kit =
   ascia di legno (riga 904), niente piccone. In `tickDayWork` il ramo leader
   (4060) precede `maybeStartRoutine`, quindi il leader non fa mai routine
   banco/cassa-surplus/cantiere: craftati=0, 8 assi kit intatte a fine prova.
   Assegnata a pietra/ferro, `hasPickaxeFor` (riga 7212) filtra tutti i
   candidati stone → le resta solo la cava terra, che non alza lo stock
   pietra → timeout garantito. Ferro poi richiede piccone di pietra: catena
   possibile per gli altri (stone→cobble→banco→piccone pietra→ferro), non per lei.
2. **Ricerca casuale sparsa per log/stone.** 420 campioni uniformi su 97×97:
   affioramento 9 colonne ≈33% di almeno un hit a tentativo (più eventuali
   stone esposte in scarpata che riempiono i 12 candidati e i 5 path-check),
   albero ≈4%. Con retry far 600-1199 tick il legno resta quasi impossibile
   in questo scenario; la pietra è lenta e aleatoria.
3. **Stuck-check più corto del think lontano.** >100 tick vs think 100-140:
   se la navigazione finisce corta rispetto allo stand, il target viene
   blacklistato 6000 tick al think successivo. Con 11 blocchi di affioramento
   si rischia di blacklistarli tutti per un giro. Da scalare col far.

## Correzione minima precisa

**Obbligatoria (1 metodo, `NpcEntity.tickMining`):** LOS verso il blocco,
accettando l'hit sul target stesso — stessa logica già corretta in
`findStandPos` riga 7258 (`hit.getBlockPos().equals(target)`):

```java
// inReach: il clip verso il centro colpisce sempre il target solido:
// libero = MISS oppure primo hit = mineTarget (come findStandPos).
BlockHitResult hit = level.clip(new ClipContext(this.getEyePosition(),
        Vec3.atCenterOf(mineTarget), ClipContext.Block.COLLIDER,
        ClipContext.Fluid.NONE, this));
boolean los = hit.getType() == BlockHitResult.Type.MISS
        || hit.getBlockPos().equals(mineTarget);
boolean inReach = eyeDistSqr <= 4.2 * 4.2
        && Math.abs(mineTarget.getY() - this.blockPosition().getY()) <= 3
        && los;
```

(Opzionale pulizia: helper `losClearToBlock(level, from, pos)` riusato da
`findStandPos` e `tickMining`; non toccare `losClear` generico, usato bene
per combattimento/riparo.) Lavoro vero invariato: viaggio, stand, tempo di
rottura vanilla, drop, deposito — nessun catch-up, visione Alex intatta.

**Consigliate nello stesso giro (piccole, indipendenti):**

- Leader al banco quando serve: in `tickDayWork` ramo leader, prima di
  `tickLeaderDuty`, se `now >= benchCooldownTick && needsBenchCraft() &&
  startBenchRoutine(level, now)` → `tickRoutine(...)` e return. Così il
  leader-incaricato si crafta il piccone (assi kit 8 bastano) restando
  coordinatore; in alternativa non assegnare pietra/ferro a chi non ha
  piccone né modo di craftarlo. La prima è più fedele a "in emergenza lavora
  anche lui".
- Ricerca deterministica vicino-casa prima del random in `startMining`:
  scansione ad anelli r=7..20 (colonne, superficie, stessi filtri
  validità/esposizione/piccone/blacklist) e solo se vuota il random r48
  attuale. Affioramento a 10-12 e terra vicina diventano trovabili subito;
  per il legno aiuta poco (albero a 30) ma il fallback stone/terra parte
  senza attese aleatorie. In alternativa alzare i campioni solo per `log`.
- Stuck mining scalato: soglia `now - mineStuckSince > (far ? 240 : 100)`
  (serve passare `far` a `tickMining`, oggi non lo riceve) o blacklist più
  corta per stone/terra (es. 1200) — non entrambi a caso: la prima.

## Verifica attesa dopo il fix

Stessa prova strict, nessuna modifica allo scenario: già nella prima fetta
6000 tick (giorno pieno, time set 1000) attesi **rotti > 0** (terra/stone
entro 1 think dall'arrivo allo stand) e, a seguire, **depositati > 0**
(8 dirt o 12 cobble → routine cassa) e luogo MINING in bacheca. Se rotti>0
ma depositati=0 a 24000, il prossimo sospetto è la routine cassa dal fuori
recinto (gate + porta capanna), non più il mining. Legno può restare 0 in
questo seed senza invalidare il fix: va giudicato su pietra/terra/deposito,
o con la scansione ad anelli.
