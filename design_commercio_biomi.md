# Commercio tra biomi — gruppo di mercanti con zaino (design implementabile)

> Ambito: scoperta/incontro tra campi, viaggio del gruppo, stato persistito,
> aggancio a economia/cultura/player. Specialità e prezzi sono già in
> `src/main/java/it/alex/npclife/trade/` (`BiomeSpecialty`, `TradePricing`,
> `TradeOpportunity`, logica pura): questo design li usa, non li duplica.
>
> **Decisione Alex (18/12/2026): niente carovana grande all'inizio.**
> Un **gruppo piccolo di 2-3 NPC** (mercanti/esploratori) con **zaino
> speciale sulle spalle** (item dedicato, texture vanilla, rendering sulla
> schiena) viaggia tra villaggi/campi vendendo le specialità del proprio
> bioma. Le carovane grandi (carretti, scorte, filiali) sono futuro (v3+).

---

## 0. La verità tecnica da cui partire (non negoziabile)

1. **Generato ≠ caricato.** Un chunk pre-generato o già visitato dal player
   esiste su disco, ma l'entità NPC **ticka solo se il chunk è caricato a
   livello entity-ticking** (vicino a un player, o forzato dall'area attiva).
   Fuori da lì l'NPC è salvato nel chunk e **in pausa, come un villager
   vanilla**: niente catch-up, niente arrivo simulato, niente merci che si
   teletrasportano. È già la regola del progetto (`NpcEntity.tick()` LOD,
   `CampManager.applyActiveAreas()`).
2. **L'area attiva è piccola apposta**: default 1 campo scoperto + 1 campo
   pre-generato a rotazione, budget globale 18 chunk
   (`NpcLifeConfig.activeAreaMaxCamps/MaxChunks/RadiusBlocks=12`). Il gruppo
   che esce da quell'area **si ferma al confine del mondo caricato** se
   nessuno carica la strada. Quindi, onestamente:
   - campi vicini / strada caricata dal player che accompagna o viaggia
     nella stessa direzione → il viaggio **avviene davvero, a piedi**;
   - campi lontani e player altrove → il gruppo **aspetta** (in pausa nel
     chunk scaricato) e riprende quando la zona si ricarica. Non arriva
     "mentre non guardi". Questo va detto al player nei dialoghi, non
     nascosto.
3. **Mai generare/caricare terreno per far viaggiare il gruppo**: niente
   ticket chunk lungo la rotta, niente forceload della strada, niente
   `getHeight/getBlockState/getBiome` fuori da `level.hasChunkAt(...)`
   (stessa disciplina di `NpcEntity.chunkLoaded()`, `wanderNear()`,
   `tickMigration()`). La pre-generazione esistente
   (`CampManager.tickPregen`, fase `PREGEN_PHASE_LINKS` = collegamenti MST
   tra campi) genera già i chunk della linea tra campi pre-generati: aiuta
   perché il terreno esiste, ma **non li tiene caricati** — il viaggio resta
   legato ai chunk caricati.
4. **Il registro campi è onnisciente, gli NPC no.** `CampRegistry.camps()`
   conosce tutti i campi (max 64), ma un campo può commerciare solo con
   campi che **conosce** (§2). Usare `camps()` per scegliere la destinazione
   senza il grafo di conoscenza sarebbe barare: il registro serve solo a
   validare che il campo noto esista ancora.

Conseguenza di design: il commercio tra biomi è un sistema **lento, raro e
visibile** — gruppi che partono la mattina, si incontrano per strada, il
player può scortarli, comprare le specialità lontane a prezzo alto, o fare
lui stesso da intermediario. Non è una rete logistica automatica.

---

## 1. Il gruppo con zaino

### 1.1 Composizione

- **2-3 NPC adulti** dello stesso campo di origine (`home` = centro campo):
  - **capogruppo**: mestiere `mercante` (in futuro anche professione genio
    cartografo/mercante); decide rotta e vendite;
  - **compagni**: `esploratore` preferito (guida/difesa), altrimenti secondo
    `mercante` o `raccoglitore`. Mai minori, mai chi sta migrando
    (`NpcEntity.isMigrating()`), mai titolari d'impresa
    (`economyData.ownedBusinessId != null`: il negozio non resta incustodito)
    né dipendenti in v2 (`economyData.isEmployed()`: i salari
    `EconomyService.payDailySalaries` girano solo a campo caricato, un
    dipendente in viaggio accumulerebbe arretrati fantasma — ruolo
    corriere-dipendente è v3).
- Il campo deve restare abitato: popolazione caricata − gruppo ≥ 3
  (stessa filosofia di `maybeDecideMigration`: `population <= 3` blocca).
- Requisiti di partenza: salute > 10, `foodLevelValue() >= 10`, almeno
  3 cibi veri in inventario a testa (il viaggio consuma fame vera,
  `tryEat()` resta attivo in viaggio come per la migrazione), partenza
  solo di mattina (`dayTime < 6000`, come migrazione/arrivi).
- **Zaino obbligatorio per chi porta carico**: item nuovo
  `npclife:merchant_backpack` (vedi §1.2). Lo zaino non nasce dal nulla:
  o l'NPC ce l'ha già in inventario, o lo cuce alla partenza consumando
  materiali veri (proposta: 4× `minecraft:leather` + 2× `minecraft:string`
  dal proprio inventario o comprati/depositati dall'impresa del campo);
  ricetta craftabile anche dal player. Se mancano zaini/materiali, il
  gruppo non parte (o parte solo chi ha lo zaino, minimo 2). A fine viaggio
  lo zaino torna in inventario: è un oggetto vero, riusabile, droppato alla
  morte come tutto l'equipaggiamento (drop chance 1.0 già nel costruttore
  di `NpcEntity`).

### 1.2 Zaino: item, slot, rendering schiena

- Registrazione in `items/NpcLifeItems.java` accanto a `TRADE_CONTRACT`:
  `MERCHANT_BACKPACK = register("merchant_backpack", new Item(new
  Item.Properties().stacksTo(1)))`, voce nel tab creativo, lang it/en,
  modello item 2D con texture vanilla-look (cuoio/bundle). Nessuna
  funzione se indossato dal player in v2 (solo equipaggiabile nel petto se
  si vuole; v3: inventario extra).
- **Slot**: `EquipmentSlot.CHEST`. Alla partenza
  `setEquipmentPreserving(CHEST, backpack)` (metodo privato esistente in
  `NpcEntity`: la corazza precedente torna in inventario/terra, mai persa).
  Mentre è in viaggio, `maybeCraftAndEquip/equipArmor` **non deve**
  sostituire lo zaino con una corazza: guardia `if (travelState != null)
  salta equipArmor(CHEST)` — punto di aggancio esatto in §9.
- **Rendering**: `HumanoidArmorLayer` (già in
  `client/NpcLifeClient.NpcRenderer`) rende solo armature vere; un item
  normale nel petto non si vedrebbe. Serve un **RenderLayer custom** in
  `NpcLifeClient` (client-only, ~60 righe):
  - se `npc.getItemBySlot(CHEST).is(MERCHANT_BACKPACK)`: disegna 1-2 box
    ancorati alla `body` part del modello (segue rotazione/pose di
    `NpcModel`, incluse ANIM_WAVE/CELEBRATE/REST), offset dietro la schiena
    (z positivo locale), dimensioni ~8×10×5 px + rotolo superiore;
  - **texture vanilla**: `minecraft:textures/block/barrel_side.png` o
    `brown_wool.png` per il corpo dello zaino (stile coerente, zero asset
    nuovi obbligatori); eventuale striscia del colore del campo
    (`CultureProfile.color`) come secondo box tinto — v2.1, opzionale;
  - **carico visibile**: un byte sincronizzato `DATA_BACKPACK_LEVEL`
    (0 = nessuno, 1 = leggero, 2 = pieno) con lo stesso pattern di
    `DATA_ANIM_ACTION` in `NpcEntity.defineSynchedData()`: il server lo
    aggiorna quando il carico cambia (partenza/vendita/ritorno), il layer
    scala il box (1.0 / 1.25). Costa un byte solo quando cambia. In
    alternativa v2 minima: zaino presente = in spedizione, senza livelli;
    il byte è comunque consigliato perché "zaino = carico visibile" è il
    cuore della richiesta.
- Lo zaino **non è un contenitore separato**: il carico sta nell'inventario
  vero dell'NPC (`SimpleContainer(18)`, già persistito in `NpcInventory`,
  già droppato alla morte). Lo zaino è il marcatore visivo + il permesso di
  portare carico commerciale oltre la soglia (§4). Niente seconda
  inventario = niente duplicazioni.

### 1.3 Formazione e movimento di gruppo

- Il capogruppo segue la rotta (§3). I compagni **seguono il capogruppo**
  con `navigateToEntity(leader, 0.8, false)` (privato esistente: ricalcola
  solo se il target si sposta > 3 blocchi), con offset laterale per indice
  (0 = sinistra 2 blocchi, 1 = destra 2 blocchi) per non camminare in fila
  indiana sullo stesso nodo. Se un compagno è > 24 blocchi dal capo o non
  lo trova caricato (`level.getEntity(leaderUuid)` = null perché in chunk
  scaricato), naviga verso l'ultimo waypoint noto / destinazione diretta:
  lo stato è copiato in ogni membro (§5), nessuno resta orfano.
- **Il capo aspetta il gruppo**: se un compagno caricato è > 32 blocchi
  indietro, il capo si ferma (`stopNavigation()`) finché non rientra entro
  16. Se il compagno è in chunk scaricato, il capo è comunque fermo al
  confine (§3.3): il gruppo si ricompatta da solo quando i chunk si
  ricaricano, perché chi era rimasto indietro riparte verso il capo.
- Combattimento/fuga/mangiare hanno precedenza come nella migrazione:
  nel branch di viaggio di `tick()`, prima `tryEat(now)`, poi
  `tickCombat(level, now)`, poi il viaggio. Un gruppo di 2-3 con spade di
  legno/ferro si difende meglio di un singolo: è il motivo pratico della
  dimensione del gruppo, oltre alla compagnia.
- **Notte in viaggio**: ci si ferma dove si è (se caricato), posa
  `ANIM_REST`, niente camminata notturna (come i residenti rientrano a
  casa). Niente falò piazzato in v2 (`maybePlaceCampfire` è legato a
  `home`): accampamento da viaggio vero = v3. All'alba si riparte.
  Se il player dorme e salta la notte, il gruppo semplicemente riprende:
  nessun progresso notturno simulato.

---

## 2. Scoperta tra campi: chi conosce chi

### 2.1 Grafo di conoscenza persistito

Nuovo record in `CampRegistry` (SavedData `npclife_camps`, tag nuovo
`KnownCamps`, assente nei vecchi mondi = nessun contatto, nessun crash):

```java
// CampRegistry.KnownCamp — "il campo A sa che esiste il campo B"
BlockPos fromCenter;        // identità campo = centro (come BusinessData.campCenter)
BlockPos toCenter;
String   toTerritory;       // snapshot BiomeSpecialty.Territory.name() al contatto
String   toBiomeKind;       // snapshot CultureProfile.biomeKind (dialoghi/cultura)
long     firstContactDay;
long     lastContactDay;    // ultimo arrivo/partenza completata
long     lastDepartureDay;  // cooldown spedizioni su questa rotta
int      tripsCompleted;    // viaggi andati a buon fine (fiducia)
Map<String,Integer> lastKnownStock; // snapshot scorte destinazione all'ultimo contatto
```

- Archi **direzionati ma creati in coppia** a ogni contatto vero (se A
  arriva da B, anche B ora conosce A). Cap: max 8 archi uscenti per campo
  (64 campi → ≤ 512 record, NBT piccolo); oltre, si dimentica l'arco con
  `lastContactDay` più vecchio e `tripsCompleted == 0`.
- `toTerritory` è uno **snapshot** perché alla partenza il chunk di
  destinazione può essere scaricato: `level.getBiome(dest)` fuori dai chunk
  caricati caricherebbe terreno — vietato. Il territorio vero si ricava
  solo a chunk caricato, dal biome id:
  `BiomeSpecialty.territoryForBiomeId(level.getBiome(center).unwrapKey()...)`,
  stesso accesso usato da `CultureService.classifyBiome()` (privato:
  esporre un helper o duplicare le 2 righe nel servizio trade).
  Nota allineamento: `CultureProfile.biomeKind` ha 7 valori
  (costa/montagna/deserto/foresta/pianura/neve/palude),
  `BiomeSpecialty.Territory` ne ha 12 (taiga/giungla/savana/badlands
  distinti): sono due classificazioni diverse per scopi diversi, lo
  snapshot le conserva entrambe, nessuna va "corretta" sull'altra.
- `lastKnownStock` è l'informazione onesta su cui si decide il carico:
  aggiornata quando il gruppo è **fisicamente** a destinazione (arrivo e
  partenza per il ritorno) o da uno scout (§2.2). Mai lettura remota delle
  scorte di un campo scaricato.

### 2.2 Come nasce un contatto (4 vie, tutte fisiche)

1. **Spedizione esploratore (scout)**: un `esploratore` adulto (da solo o
   in coppia, zaino leggero senza carico commerciale) parte in una
   direzione scelta (verso un bioma diverso se noto dai dintorni caricati,
   altrimenti casuale) e cammina a passi da 14 blocchi solo in chunk
   caricati, come `tickMigration()` ma con **ritorno**: budget distanza
   (es. 512 blocchi percorsi o 2 giorni caricati), poi inverte la rotta
   verso `home`. Se durante il cammino entra entro 48 blocchi dal centro
   di un altro campo registrato **e** vede residenti/`home` diversa
   (controllo entità caricate entro 24), ha scoperto il campo: registra
   l'arco in coppia, snapshot territorio+scorte, saluti/affinità (§7),
   e torna a casa a riferire. Se non trova nulla, torna comunque: le
   spedizioni a vuoto sono normali e vanno raccontate in cronaca solo la
   prima volta. Lo scout **non** viene `discard()`-ato al confine come il
   migrante: si ferma e aspetta i chunk, o torna indietro se il confine
   resta chiuso oltre X think con player lontano (decisione: torna
   indietro, così non resta NPC parcheggiato per sempre a metà strada;
   il gruppo commerciale invece aspetta, perché ha carico e destinazione).
2. **Arrivo di un gruppo commerciale** da un campo già noto (rafforza
   l'arco: `tripsCompleted++`, snapshot aggiornati) o **incontro per
   strada** (§2.3).
3. **Presentazione tramite player** (§8.2): il player ha scoperto entrambi
   i campi (`Camp.discovered`) e li presenta con il contratto commerciale.
4. **Viandante che si stabilisce**: `CampManager.maybeArrival()` fa
   arrivare un nuovo residente dal bordo del campo. In v2 **non** inventiamo
   un campo di provenienza per lui (nasce fuori scena): può però, dopo
   essersi stabilito, fare da scout come gli altri. Collegare migrazione in
   uscita (`tickMigration` + `discard`) e arrivo altrove con identità
   conservata è v3.

Regola anti-barare: **nessuna spedizione commerciale verso un campo non
noto**, anche se è a 300 blocchi e il registro lo conosce. Prima lo scout
(o il player), poi il commercio. I campi pre-generati non si conoscono tra
loro di default, anche se la pre-generazione ha generato i collegamenti.

### 2.3 Incontro per strada

Controllo a bassa frequenza (nel tick trade di §6, solo per capigruppo e
scout caricati): NPC caricati entro 24 blocchi con `home` diversa e
distante > 64 dal proprio centro campo, linea di vista libera:

- i due gruppi/scout **si fermano qualche secondo**, si guardano
  (`lookAtEntity`, posa `ANIM_WAVE` — metodi esistenti), scambio di
  notizie: entrambi i campi imparano l'esistenza dell'altro (archi in
  coppia, snapshot territorio dal `biomeKind` del campo dell'altro se
  derivato, scorte **non** note: `lastKnownStock` vuota);
- affinità reciproca +8 tra chi si è incontrato (§7);
- se entrambi portano carico e le merci sono desiderate dall'altro
  territorio (`BiomeSpecialty.isDesired`), possibile **baratto sul posto**
  in v2.1: pacchi interi scambiati al rapporto `TradePricing.barterRatio`,
  validate-then-mutate su entrambi gli inventari. In v2 base: solo
  incontro/notizie, il baratto stradale è il primo extra.
- cooldown per coppia di campi (1 giorno) per non farmare affinità
  incrociandosi avanti e indietro.

---

## 3. Rotta e viaggio a piedi

### 3.1 Rotta semplice: linea retta a waypoint

Niente pathfinding lungo raggio (follow range 32, `navigateTo` è pensato
per mete vicine) e niente grafo stradale in v2:

- Rotta = segmento origine → destinazione. Waypoint ogni **14 blocchi**
  lungo il segmento (stesso passo di `tickMigration`), calcolati al volo
  da `legProgressBlocks` persistito: niente lista di waypoint da salvare.
- A ogni think di viaggio (il branch gira al ritmo think esistente: ~10
  tick vicino al player, ~100 in LOD far — il gruppo lontano ma caricato
  dall'area attiva cammina comunque, perché la navigazione vanilla ticka
  ogni tick anche tra un think e l'altro):
  1. se la navigazione è in corso verso il waypoint corrente, non fare
     nulla (`navigateTo` ha già dedupe/backoff interni);
  2. calcola il prossimo waypoint; controlla `chunkLoaded` su waypoint
     **e** punto intermedio (7 blocchi), come `tickMigration`;
  3. quota Y da heightmap `MOTION_BLOCKING_NO_LEAVES` **solo se caricato**;
     scarta waypoint su acqua profonda/lava/pendenza estrema provando
     offset perpendicolari ±6, ±12 blocchi (stesso controllo chunk);
  4. `navigateTo(x+0.5, y, z+0.5, 0.8, false)`.
- **Ostacoli veri** (fiume largo, burrone, muro del player): il watchdog
  incastro esistente (`stuckWatchdog`) ferma l'NPC; il contatore
  `failedSteps` persistito sale a ogni waypoint irraggiungibile dopo gli
  offset; a ≥ 5 fallimenti consecutivi il gruppo **rinuncia e torna a
  casa** (inverte la tratta). Niente teleport di sblocco, niente
  attraversamento di oceani a nuoto per centinaia di blocchi: se la linea
  retta attraversa un oceano, quella rotta in v2 semplicemente non
  funziona e il gruppo torna indietro — le rotte via mare/barche sono v3.
  Il player può aiutare costruendo un ponte: il pathfinding vanilla lo
  userà da solo. È gameplay vero, va raccontato così.
- Arrivo: entro 12 blocchi dal centro destinazione (o dal `shopPos`
  dell'impresa acquirente) → fase `SELLING` (§4.3). Ritorno: entro 12
  blocchi da `home` → fine spedizione, zaino in inventario, stato pulito.

### 3.2 Fasi (macchina a stati piccola)

```
IDLE ──partenza──> OUTBOUND ──arrivo──> SELLING ──venduto/scaduto──> RETURNING ──casa──> IDLE
                     │                     │                            │
                     └──rinuncia───────────┴────> RETURNING             └──rinuncia = resta fermo/aspetta
SCOUT_OUT ──budget/trovato──> SCOUT_RETURN ──casa──> IDLE
```

- `SELLING`: sosta a destinazione max **2 giorni caricati** (tempo di
  gioco mentre i chunk sono carichi; se si scaricano, la sosta è in pausa
  come tutto). Vendite graduali (§4.3), vita al campo ospite: dorme al
  falò, mangia, socializza (§7). Poi valuta carico di ritorno con
  `TradeOpportunity.evaluatePair` (andata+ritorno) e riparte, o torna
  scarico con gli smeraldi guadagnati in tasca (veri, nel portafoglio).
- Timeout totale spedizione: **nessun timeout che cancella** il gruppo.
  Se resta bloccato/pausato settimane, resta lì con il suo carico: il cap
  (§6) impedisce di accumulare gruppi fantasma. Solo rinuncia attiva
  (ostacoli) o morte chiudono una spedizione senza ritorno.

### 3.3 Chunk scaricato = pausa (il caso normale, non l'eccezione)

- Waypoint o intermedio non caricato → `stopNavigation()`, gruppo fermo
  **dentro** l'ultimo chunk caricato, in attesa. **Mai `discard()`**
  (differenza chiave dalla migrazione: lì l'NPC lascia la storia, qui ha
  carico, compagni e una casa che lo aspetta).
- Se il player si allontana, i chunk si scaricano e l'entità viene salvata
  nel chunk con inventario, zaino, stato di viaggio (§5): **pausa totale**,
  fame/età/vendite ferme. Al ricaricamento riprende esattamente da lì
  (`jitterTimers` sfalsa i think, niente raffiche). Nessun catch-up:
  coerente con `catchUpEnabled=false` e con salari/prezzi giornalieri
  idempotenti esistenti.
- L'area attiva **non** viene estesa alla rotta e il gruppo in viaggio non
  ruba budget chunk ai campi: se l'origine è il campo attivo e il gruppo
  esce dai 3×3 chunk forzati, si ferma al bordo finché un player non
  carica la strada (o il campo destinazione non diventa attivo e il player
  è lì... ma la strada in mezzo resta scaricata: serve comunque qualcuno
  che la percorra). **Scortare il gruppo è il modo principale per far
  arrivare merci da lontano in v2** — ed è una feature, non un bug: il
  player vede il viaggio, difende il gruppo, compra per strada.
- Eccezione onesta: campi molto vicini (es. entrambi entro la distanza di
  simulazione del player, o rotte corte già caricate) commerciano anche
  senza scorta dedicata, mentre il player è in zona.

---

## 4. Carico: comprare, portare, vendere (merci e smeraldi veri)

Regole ereditate da `EconomyService`: validate-then-mutate, smeraldi e
merci **conservati** (mai creati/distrutti), tetti portafoglio/cassa/
magazzino rispettati (`EconomyConfig.maxWalletEmeralds=128`,
`maxCapitalEmeralds=512`, `maxStockPerItem=256`), solo server, mai ogni
tick (transazioni nel tick trade §6 o all'arrivo/partenza).

### 4.1 Scelta della merce

Al momento della partenza (campo origine caricato, mattina):

1. Costruisci `TradeOpportunity.Settlement` origine: profilo da territorio
   snapshot/derivato, scorte = somma `BusinessData.stock` delle imprese
   aperte del campo (`campCenter` uguale) **+** inventario dei membri del
   gruppo (ciò che hanno raccolto loro è surplus vero).
2. Settlement destinazione: profilo da `KnownCamp.toTerritory`, scorte =
   `lastKnownStock` (snapshot, può essere stantio: è il rischio del
   mercante, i prezzi di vendita si ricalcolano all'arrivo sulle scorte
   vere).
3. `TradeOpportunity.best(origin, dest, distance)` → merce, quantità,
   prezzi. **Clamp obbligatori** (l'opportunità pura non conosce il mondo):
   - quantità ≤ capacità gruppo: max **32 unità / 4 pacchi a testa**,
     max 96 unità gruppo (il `MAX_UNITS_PER_TRIP=128` puro è troppo per
     18 slot inventario condivisi con cibo/attrezzi);
   - quantità ≤ scorte reali origine e ≤ spazio inventario vero
     (`hasInventorySpaceFor` per membro, riservando slot a cibo/attrezzo);
   - costo totale ≤ portafogli dei membri (comprano loro, §4.2);
   - **profitto dopo arrotondamento**: `bundleEmeralds(sell) >
     bundleEmeralds(buy)` per pacco, altrimenti niente partenza (merci
     economiche tipo sabbia/pietrisco rischiano buy=sell=1 smeraldo/pacco:
     il margine frazionario non paga il viaggio).
4. Se nessuna opportunità supera i clamp: niente partenza, riprova al
   prossimo controllo giornaliero. Niente viaggi a vuoto "per animazione".

**Limite onesto v2 — da dove vengono le specialità:** le imprese
accumulano solo merci del catalogo `PriceCatalog` (fornitori locali
`restockFromSupplierNpc` e player vendono solo offerte di settore).
Specialità come `spruce_log/oak_log/cobblestone/coal/raw_iron` entrano
perché gli NPC le raccolgono davvero (`startMining` tronchi `BlockTags.LOGS`
di qualsiasi legno, pietra/carbone/ferro esposti) e possono depositarle
(`EconomyService.depositFromNpc` è generico) o portarle in inventario.
`wheat/potato/carrot/apple/leather` esistono già nei cataloghi settori.
Invece `cod/salmon/sand/ice/cactus/mushroom...` **non hanno ancora una
fonte NPC**: in v2 viaggiano solo se il player le ha vendute/depositate in
un'impresa o le compra lui (§8). Raccolta dedicata (pesca, sabbia, ghiaccio)
= v2.1/v3, da dichiarare, non da fingere con scorte inventate. Fase
`PREPARING` opzionale v2.1: 1 giorno in cui i membri raccolgono la merce
scelta vicino a casa prima di partire, se è minabile/raccoglibile.

### 4.2 Acquisto all'origine (il gruppo compra di tasca propria)

Modello v2 semplice: **mercanti indipendenti**, non dipendenti né
consegnatari in conto vendita (niente escrow, niente denaro che deve
"tornare" a un'impresa lontana):

- Ogni membro compra la sua parte del carico dalle imprese del campo che
  hanno quella merce in `stock`, al prezzo di acquisizione
  `TradePricing.bundleEmeralds(acquisitionUnitPrice(originProfile, item),
  bundleSize)` per pacco: smeraldi portafoglio → `capitalEmeralds`
  impresa (controllo tetto cassa), merce `stock.take` → inventario membro
  (controllo spazio prima). Merce già in inventario del membro: è già sua,
  nessun pagamento.
- Nuovo metodo transazionale (in `trade/CaravanTradeService` o come
  overload in `EconomyService`, stesso stile validate-then-mutate con
  rollback): `buyCargoFromBusiness(npc, business, item, bundles, pricePerBundle, cfg)`.
- Profitto/perdita del viaggio sono del gruppo: se a destinazione il
  mercato è saturo, tornano con la merce o la svendono. È la storia giusta
  per mercanti con zaino.

### 4.3 Vendita a destinazione

Durante `SELLING`, al tick trade (max 1 pacco per membro per controllo,
come `supplierDeliveryBundles` limita i fornitori locali):

1. **Alle imprese del campo ospite**: prezzo pacco =
   `bundleEmeralds(deliveredUnitPrice(destProfile, item, distance),
   bundleSize)` ricalcolato su profilo/scorte veri del momento.
   Transazione speculare a `restockFromSupplierNpc` ma con prezzo trade e
   merce anche fuori catalogo settore: `stock.canPut` + cassa sufficiente
   + `wallet.canEarn` → `consumeItem` membro, `stock.put` impresa,
   cassa → portafoglio, `business.recordSupplier(...)` (il mercante
   forestiero entra nella mappa fornitori persistita, come il player),
   `registry.businessChanged()`.
   - **Buco da chiudere per l'integratore**: merce speciale in `stock` ma
     fuori da `PriceCatalog.offersFor(sector)` oggi non si rivende
     (`playerTrade`/`npcCustomerBuy`/`priceList` guardano solo il
     catalogo). Serve lo "scaffale import" v2: in `playerTrade`, dopo le
     offerte di settore, includere le merci in scorta che sono
     `isDesired` nel territorio del campo, prezzate con
     `TradePricing.localUnitPrice` (premio scarsità: è così che la
     specialità lontana costa cara anche comprandola al negozio, §8.1).
     Senza questo, le imprese ospiti non devono comprare merci fuori
     catalogo (stock morto) e la vendita va solo a player/residenti.
2. **Al player** (§8.1) e, per cibo/merci di bisogno, **ai residenti**
   (stesso bisogno vero di `tickEconomyCustomer`: fame + niente pane +
   smeraldi → compra un pacco dal mercante ospite entro 16 blocchi).
3. **Sconto progressivo**: ogni giorno di sosta senza vendite, prezzo
   −10% fino a un pavimento = prezzo di acquisizione. Scaduta la sosta
   (2 giorni caricati): si riparte con l'invenduto (carico di ritorno
   involontario) o lo si lascia... no: mai merci abbandonate dal nulla,
   l'invenduto viaggia indietro o viene venduto a sconto al player.
4. Carico di ritorno: prima di ripartire, `evaluatePair` con scorte vere
   di entrambi (destinazione vera ora, origine da snapshot): se c'è
   opportunità inversa e portafoglio/spazio, il gruppo compra specialità
   del campo ospite e le riporta a casa, dove le vende alle imprese di
   origine in una breve fase `SELLING` domestica (o le tiene). Andata e
   ritorno pieni = il viaggio ideale, non garantito.

### 4.4 Morte, furto, perdita

- Membro ucciso in viaggio: `die()` droppa già inventario + portafoglio +
  equipaggiamento (zaino incluso) a terra: carico recuperabile da chi
  passa (player/compagni che raccolgono drop vicini via
  `collectNearbyDrops` esistente). Il gruppo prosegue se resta ≥ 1 membro
  con stato (il compagno più anziano diventa capo: `role` aggiornato);
  se muoiono tutti, la spedizione è chiusa come `LOST` nel registro
  (§5.2) e la cronaca di origine lo saprà solo... mai, finché nessuno
  torna a dirlo: in v2 la notizia non viaggia da sola (onesto). Il record
  registro va comunque ripulito quando il campo origine è caricato e il
  gruppo risulta assente oltre una soglia lunga + membri confermati morti
  o mai ricomparsi: **mai** cancellare record con carico potenzialmente
  vivo in un chunk scaricato solo perché "è passato tempo".
- Furti/criminalità sulle rotte: v3 (design_criminalita), in v2 i rischi
  sono mob, notte, terreno, mercato.

---

## 5. Stato persistito

### 5.1 Sull'entità (autorità per carico e posizione)

Compound NBT `NpcTravel` in `addAdditionalSaveData/readAdditionalSaveData`
di `NpcEntity` (assente = non in viaggio, mondi vecchi intatti):

```
GroupId (UUID), Role ("leader"/"companion"/"scout"), LeaderId (UUID)
Phase ("OUTBOUND"/"SELLING"/"RETURNING"/"SCOUT_OUT"/"SCOUT_RETURN")
OriginCenter (x,y,z), DestCenter (x,y,z)        // identità campi
OriginTerritory, DestTerritory (stringhe snapshot)
CargoItemId (stringa), CargoBundlesPlanned (int) // manifesto informativo
LegProgressBlocks (double), DetourOffset (int), FailedSteps (int)
DepartDay (long), SellUntilDay (long), LastWaypoint (x,y,z)
ScoutAngle (double, solo scout), ScoutBudgetBlocks (int)
```

- **Il carico vero è l'inventario** (`NpcInventory` già salvato) e gli
  smeraldi il portafoglio (`economyData.saveTo` già salvato): il manifesto
  è solo per dialoghi/validazione, mai una seconda copia delle merci.
  All'arrivo si riconcilia con `countItem(cargoItem)`: se il player ha
  comprato pacchi per strada o un compagno è morto, conta l'inventario.
- Ogni membro ha la copia completa dello stato (destinazione, fase):
  se il gruppo si separa tra chunk caricati/scaricati, ognuno sa dove
  andare. Le transizioni di fase le decide il capo e le propaga ai membri
  caricati vicini; un membro rimasto indietro si riallinea all'arrivo
  (fase dedotta da distanza da destinazione/home) — niente protocollo
  complesso, la geografia è la verità.
- Lettura difensiva come il resto del file: fase sconosciuta → `IDLE`
  (stato pulito, carico resta in inventario), numeri clampati, UUID
  assenti → nessun viaggio. Downgrade a versione senza trade: il tag viene
  ignorato, l'NPC torna residente normale con zaino in petto e merci in
  tasca: nessun dato perso, nessun crash.

### 5.2 Nel registro (autorità per cap, cooldown, conoscenza)

In `CampRegistry`, tag nuovi `KnownCamps` (§2.1) e `TravelGroups`:

```java
// CampRegistry.TravelGroupRecord — specchio leggero, NIENTE merci/smeraldi
UUID groupId; List<UUID> memberIds; UUID leaderId;
BlockPos originCenter; BlockPos destCenter;
String phase; long departDay; long lastSeenDay; BlockPos lastKnownPos;
```

- Serve a: cap per campo/mondo anche con gruppo in chunk scaricato,
  cooldown rotte, dialogo "i nostri mercanti sono partiti per X",
  comando di stato. **Non contiene carico** (niente duplicazione merci).
- Aggiornato solo a transizioni di fase e al tick trade quando il capo è
  caricato (throttle: `lastSeenDay/Pos` max 1×/giorno di gioco), sempre
  con `setDirty()` via nuovo `travelChanged()` analogo a
  `businessChanged()/cultureChanged()`.
- **Disallineamento crash**: chunk entità e `SavedData` si salvano in
  momenti diversi. Al caricamento, l'entità con `NpcTravel` si
  ri-registra/riconcilia il record (l'entità vince); un record senza
  entità caricate resta `in viaggio/pausa` e conta nei cap finché non
  ricompare o non viene chiuso a mano (`/npc trade` status/cancel,
  permesso 2, analogo a `/npc pregen`). Mai respawnare membri da record:
  sarebbe duplicare persone e carico.

---

## 6. Scheduling e limiti di performance

- **Un solo controllo nuovo**: in `CampManager.onServerTick`, sfalsato
  rispetto a economia (`% 1200 == 0`) e cultura (`% 1200 == 600`):
  `if (tickCounter % 1200 == 900) guard("commercio", () ->
  TradeService.tick(server, overworld));` — 1×/minuto, dentro `guard`
  come gli altri sottosistemi (un errore non crasha il mondo).
  Il tick trade fa solo: partenze dai campi scoperti+caricati (mattina),
  vendite dei gruppi in `SELLING` caricati, incontri per strada (§2.3),
  riconciliazione record. **Niente scansioni mondo**: si iterano i record
  registro (≤ cap) e i campi scoperti caricati, entità cercate solo in
  AABB 48 intorno ai centri coinvolti (come `tickEconomy`).
- Il movimento usa il think esistente dell'NPC (branch viaggio prima di
  notte/LOD-far, come `migrating`): **nessun tick nuovo per entità**,
  pathfinding solo a waypoint (ogni ~14 blocchi) con dedupe di
  `navigateTo`. Follow range 32 rispettato (passi da 14).
- **Cap duri** (config, clampati in `NpcLifeConfig` come gli altri):
  - `tradeEnabled = true`, `tradeGroupMinSize = 2`, `tradeGroupMaxSize = 3`;
  - `maxTravelGroupsPerCamp = 1` (riusare `EconomyConfig.maxCaravansPerCamp`
    già esistente ma **non ancora cablato** in
    `NpcLifeConfig.economyConfig()`: cablarlo lì, default prudente 1
    invece di 2 per i gruppi zaino);
  - `maxTravelGroupsWorld = 3`, `maxScoutsWorld = 2`;
  - cooldown rotta: min 3 giorni di gioco tra partenze sullo stesso arco;
  - distanza rotta v2: 192–1536 blocchi (sotto: è commercio locale, sopra:
    viaggio troppo lungo per zaini; le distanze pregen arrivano a
    `pregenMaxRadius=2400`, le rotte lunghe sono v3/carovane);
  - carico: §4.1 (≤4 pacchi/testa, ≤96 unità gruppo);
  - watchdog esistente (`sampleWatchdog` in CampManager): a livello ≥1
    niente nuove partenze, a livello 2 anche vendite/incontri sospesi
    (il gruppo continua a camminare se caricato: è vita normale).
- Campi pre-generati **non scoperti**: niente commercio in uscita (come
  economia: `tickEconomy` salta i non scoperti; ritmo lento
  `isPreDiscoverySlow()` incompatibile con viaggi). Possono essere
  **destinazione** di uno scout/gruppo da un campo scoperto: l'arrivo dei
  mercanti non equivale a scoperta del player (`Camp.discovered` resta
  falso, area attiva invariata), ma i residenti ospiti vivono l'incontro
  quando i chunk sono caricati. Alla scoperta del player, quel campo può
  a sua volta far partire gruppi.

---

## 7. Incontro, relazioni, cultura

- **Arrivo al campo ospite**: come `maybeArrival` per i viandanti —
  presentazione ai residenti caricati entro 48: affinità reciproca **+10**
  capo↔residenti, +6 compagni (`affinityData().add`, cap 24 ricordati in
  `Affinity.MAX_REMEMBERED`: i forestieri occasionali ruotano via da soli,
  gli abituali restano). Saluti con `CultureService.greetingPhrase` del
  campo ospite, dialogo del mercante che dichiara provenienza e merce
  ("Veniamo da gente di taiga, portiamo tronchi d'abete: 4 per 3 smeraldi").
- **Vendite = relazioni**: ogni pacco venduto a un'impresa/residente:
  affinità +2 col titolare/compratore (cap giornaliero), reputazione
  impresa ospite +1 ogni 10 vendite come già fa `registerSale` lato
  economia. Rotte ripetute (`tripsCompleted` alto) = fiducia: sconto
  ospitalità (prezzo −5% se `tripsCompleted >= 3`, mai sotto acquisizione)
  e priorità di acquisto.
- **Cultura**: `CultureService.record(level, home, kind, text)` già
  esiste — nuovi kind ripetibili con cooldown da arco:
  `primo_contatto` ("Mercanti di gente di costa sono arrivati con pesce:
  non eravamo soli."), `mercanti_arrivati`, `spedizione_partita`,
  `spedizione_tornata` (con profitto/merci vere nel testo). Entrambi i
  campi registrano la loro versione. In v2 la cronaca **non** muove ancora
  i valori culturali (`CultureProfile.targetValues` conosce solo
  difesa/impresa/genio/coppia/festa): aggancio v2.1 = `primo_contatto` →
  OSPITALITA +5, INNOVAZIONE +5 nel target, deriva lenta esistente
  (`driftToward(target, 2)`). Ospitalità alta (`values[OSPITALITA] >= 65`):
  residenti condividono cibo col gruppo affamato (`shareFoodWith`
  esistente) e festa serale se coincide (`celebrate` cultura, gruppo
  incluso tra i presenti). Prudenza alta: primo contatto più freddo
  (affinità iniziale dimezzata, niente sconto fiducia finché
  `tripsCompleted < 2`). Tutto derivato da fatti, niente tratti inventati.
- **Famiglia**: in v2 niente corteggiamento tra campi (il `familyTick`
  richiede vicinanza a `home`): l'affinità costruita dai viaggi è il seme;
  trasferimento per matrimonio/migrazione verso il campo noto è v3.
  Un mercante con partner/figli piccoli a casa: partenza consentita ma
  più rara (peso di selezione basso), come la migrazione esclude chi ha
  legami — qui è un viaggio con ritorno, non un addio.

---

## 8. Player: intermediario e specialità lontane a prezzo alto

### 8.1 Comprare dal gruppo / al negozio import

- Click destro su un membro in viaggio con smeraldi in mano
  (`NpcEntity.interactAt`, prima dello scambio v1 per mestiere): compra
  **1 pacco del carico vero** al prezzo consegnato
  `bundleEmeralds(deliveredUnitPrice(destTerritory o territorio corrente,
  item, distanceFromOrigin))` — la specialità lontana costa cara perché
  scarsità + distanza sono nella formula `TradePricing`, non un markup
  arbitrario. Smeraldi → portafoglio mercante (tetto), merce dal suo
  inventario → player (drop se pieno, come `playerTrade`). Cooldown
  `playerTradeCooldownTicks` riusato. Senza smeraldi: listino del carico
  (merce, pacchi rimasti, provenienza, destinazione, prezzo).
- Click con la merce desiderata in mano: il mercante la compra all'ingrosso
  locale se gli serve per il ritorno (stessa transazione inversa, spazio
  inventario e portafoglio verificati).
- Al negozio del campo: scaffale import §4.3 — la specialità arrivata con
  lo zaino si compra anche dopo che il gruppo è ripartito, al prezzo
  locale con premio scarsità. È il modo principale per il player di
  ottenere merci di biomi lontani senza andarci: **pagando il viaggio di
  qualcun altro**.

### 8.2 Player intermediario (presentazioni e scorta)

- **Scorta**: il player che cammina con il gruppo carica i chunk e rende
  il viaggio possibile (§3.3); può difenderlo, nutrirlo (regali cibo =
  affinità), comprare per strada. Nessun sistema "segui il player" in v2:
  la rotta è del gruppo, il player decide se accompagnare.
- **Presentazione**: con `TRADE_CONTRACT` in mano, click su un mercante
  del campo A registra nel contratto (componente `CUSTOM_DATA` dello
  stack: centro A + territorio snapshot, solo se A è scoperto dal player);
  click su un mercante del campo B (scoperto) crea gli archi A↔B
  ("ci ha presentati un viandante") e consuma la presentazione dal
  contratto (non l'item). Estensione della branch `TRADE_CONTRACT` già in
  `NpcLifeItems.handleUseOnNpc` (oggi mostra solo stato impresa: se il
  contratto è vuoto e l'NPC è mercante di un campo scoperto, registra;
  se è pieno e campo diverso, presenta; altrimenti stato impresa come ora).
- **Player corriere**: compra specialità a A (prezzo locale basso) e le
  vende all'impresa di B dove sono desiderate: serve estendere
  `EconomyService.playerTrade` vendita all'ingrosso oltre le offerte di
  settore, per merci `isDesired` nel territorio del campo, prezzo =
  `bundleEmeralds(deliveredUnitPrice(...))` con gli stessi guardrail
  anti wash-trading già presenti (ingrosso < dettaglio import, cassa e
  magazzino verificati, `recordSupplier(player)`). Il player diventa la
  rotta più veloce finché i gruppi non si conoscono: incentivo giusto.

---

## 9. Punti di aggancio esatti (file/metodi esistenti)

| Dove | Cosa | Note |
|---|---|---|
| `trade/BiomeSpecialty.java` | `territoryForBiomeId`, `profileFor`, `isDesired/isAbundant`, `scarcityFactor` | già creata, logica pura |
| `trade/TradePricing.java` | `acquisitionUnitPrice`, `deliveredUnitPrice`, `localUnitPrice`, `bundleEmeralds`, `barterRatio` | già creata |
| `trade/TradeOpportunity.java` | `Settlement.of`, `best`, `evaluatePair`, `Opportunity` | clamp quantità §4.1 obbligatori |
| `trade/TradeService.java` **nuovo** | `tick(server, level)`: partenze, vendite, incontri, riconciliazione; `buyCargoFromBusiness`, `sellCargoToBusiness` validate-then-mutate | unico file nuovo grosso |
| `trade/TravelState.java` **nuovo** | stato §5.1 + save/load NBT difensivo | puro + NBT |
| `CampManager.onServerTick` | `guard("commercio", ...)` a `% 1200 == 900` | accanto a economia/cultura |
| `CampManager.applyActiveAreas` | **nessuna modifica** | il gruppo non forza chunk |
| `CampRegistry` | tag `KnownCamps`, `TravelGroups`; `travelChanged()`; cap lettura difensivi come `Businesses` (try/catch per record, dedupe) | `save/load` esistenti |
| `NpcEntity.tick()` | branch viaggio dopo `migrating`, prima di notte/LOD-far: `tryEat` → `tickCombat` → `tickTravel` | copia del pattern migrazione |
| `NpcEntity.tickMigration` | modello per passo 14, controllo chunk, **senza** `discard()` | §3.1 |
| `NpcEntity.navigateTo/navigateToEntity/chunkLoaded/stopNavigation` | privati: `tickTravel` va **dentro** `NpcEntity` (o metodi package-private nuovi) | non duplicare navigazione in TradeService |
| `NpcEntity.addAdditionalSaveData/readAdditionalSaveData` | compound `NpcTravel`; byte `DATA_BACKPACK_LEVEL` in `defineSynchedData` (aggiungere in coda, mai riordinare gli esistenti) | §5.1 |
| `NpcEntity.maybeCraftAndEquip/equipArmor` | guardia: in viaggio non sostituire zaino in CHEST | §1.2 |
| `NpcEntity.interactAt` | vendita carico al player prima dello scambio v1; dialogo provenienza/carico | §8.1 |
| `NpcEntity.die/cleanupEconomyOnDeath` | chiudere record gruppo se ultimo membro; drop già gestiti | §4.4 |
| `NpcEntity.countItem/consumeItem/addToInventory/hasInventorySpaceFor/getEconomyData/affinityData/getHome/getJob/foodLevelValue/shareFoodWith/celebrateAt` | API pubbliche già sufficienti per TradeService | nessuna nuova esposizione inventario |
| `economy/EconomyService` | modello transazioni; estensione `playerTrade` scaffale import + vendita specialità player | §4.3/§8 |
| `economy/EconomyConfig.maxCaravansPerCamp` | cablare in `NpcLifeConfig.economyConfig()` | oggi default morto |
| `culture/CultureService.record/recordDiscovery` | cronaca contatti; `greetingPhrase/dialogueLine` per dialoghi | §7 |
| `culture/CultureProfile.targetValues` | v2.1: `primo_contatto` → ospitalità/innovazione | opzionale |
| `items/NpcLifeItems` | `MERCHANT_BACKPACK`, branch contratto-presentazione | §1.2/§8.2 |
| `client/NpcLifeClient.NpcRenderer` | RenderLayer zaino su `body`, texture vanilla | client-only |
| `NpcLifeMod` | comando `/npc trade status` (permesso 2) accanto a `/npc pregen` | debug/chiusura record |
| `NpcLifeConfig` | chiavi `trade*` con clamp in `load()` come le altre | §6 |

Nessuna entità nuova, nessun blocco nuovo, nessuna GUI nuova in v2.

---

## 10. Tappe oneste

**v2 (gruppo zaino)** — scout + grafo conoscenza, gruppo 2-3 con zaino
visibile, viaggio a waypoint solo chunk caricati con pausa vanilla,
acquisto/vendita veri con imprese, vendita al player a prezzo consegnato,
incontro per strada (notizie/affinità), cronaca contatti, cap/cooldown,
comando stato. Prerequisito dichiarato: scaffale import in `playerTrade`
oppure vendita solo a player/residenti per merci fuori catalogo.

**v2.1** — baratto stradale, presentazione via contratto se non entra in
v2, fase PREPARING (raccolta specialità minabile), valori culturali da
contatto, striscia colore campo sullo zaino, raccolta pesca/sabbia/ghiaccio
per le specialità oggi senza fonte NPC.

**v3 (carovane grandi, futuro Alex)** — dipendente corriere con salario e
ruolo dedicato, conto vendita/escrow con denaro che torna fisicamente,
carretto/llama con carico maggiore, scorta armata, filiali
(`BusinessData.Stage.CHAIN`, `maxBranchesPerBusiness` già previsti),
rotte via mare, strade/segnali tra campi noti, migrazione/matrimoni verso
campi conosciuti, furti sulle rotte. Solo quando i gruppi zaino hanno
dimostrato di funzionare in gioco.

**Mai** (regole Alex): teleport merci/smeraldi, arrivo simulato a chunk
scaricati, generazione terreno lontano per le rotte, catch-up del tempo
passato, scorte/prezzi inventati senza merci vere.

---

## 11. Rischi di avvio e compatibilità

1. **Mondi esistenti**: tag NBT nuovi assenti = nessun contatto/gruppo;
   item zaino nuovo registrato prima del caricamento mondo (come gli altri
   item speciali); nessun blocco/entità nuovi → nessun rischio registry.
2. **Downgrade**: versione vecchia ignora `NpcTravel/KnownCamps/
   TravelGroups`; zaino nel petto diventa item sconosciuto solo se si
   rimuove la mod intera (come ogni item modded). Carico resta in
   inventario NPC.
3. **Doppio salvataggio entità/registro** (§5.2): riconciliazione
   all'entità, mai respawn da record, cap contano anche i pausati.
4. **Prezzi arrotondati**: buy=sell=1 smeraldo sulle merci economiche →
   gate profitto post-arrotondamento §4.1, altrimenti viaggi in perdita
   silenziosa e imprese che si svuotano la cassa a pacco.
5. **Stock morto fuori catalogo** (§4.3): senza scaffale import, vietare
   alle imprese l'acquisto di merci non rivendibili.
6. **Gruppo parcheggiato al confine area attiva** che blocca il cap per
   sempre: dialogo chiaro ("aspettiamo che la strada sia percorribile"),
   rinuncia scout automatica, `/npc trade` per sbloccare a mano; mai
   cancellazione automatica a tempo.
7. **Rendering**: layer zaino solo client, guardia su item in CHEST;
   verificare pose ANIM_* e scala età (`LifeStage` scale) — zaino su
   adulto soltanto, i minori non viaggiano. `DATA_BACKPACK_LEVEL` aggiunto
   in coda ai synched data esistenti.
8. **Performance**: partenze/vendite/incontri solo nel tick 1×/minuto con
   `guard`; scansioni AABB 48 solo intorno a campi/gruppi coinvolti;
   pathfinding a waypoint con dedupe esistente; watchdog sospende nuove
   partenze sotto pressione.
9. **Economia chiusa**: smeraldi totali conservati (dotazione iniziale a
   parte, già dichiarata); un gruppo che compra a A e vende a B sposta
   smeraldi tra campi fisicamente — è l'effetto desiderato, ma i tetti
   cassa/portafoglio possono bloccare vendite legittime: messaggi di
   dialogo devono dirlo ("la cassa è piena") come già fa `playerTrade`.

### QA minima in gioco prima di dichiarare v2
Due campi scoperti a ~300 blocchi in biomi diversi, strada caricata dal
player: scout scopre → gruppo parte con zaini visibili → scorta a piedi →
vendita a destinazione → player compra un pacco a prezzo alto → ritorno
con carico inverso → salvataggio/riavvio a metà strada (pausa e ripresa,
carico intatto) → allontanamento player a metà rotta (gruppo fermo/pausa,
nessun arrivo fantasma) → morte di un membro (drop carico recuperabile).

---

## 12. Allineamento con l'implementazione in corso (altri agent, 18/12 sera)

Mentre questo design veniva scritto, `trade/` è cresciuto oltre le tre
classi pure. Nomi reali da usare (sostituiscono le proposte equivalenti
sopra dove differiscono):

- `trade/TradeRegistry.java`: SavedData separata (non tag in
  `CampRegistry`) con `Route {a, b, knownDay, relation, completedTrips,
  lastTripDay, lastTradeDay}`, `recordMeeting/knows/routeBetween/
  routesFrom/routeChanged`, cap `MAX_ROUTES=256`. È il grafo di
  conoscenza §2.1 in forma più semplice: niente snapshot
  territorio/scorte (il profilo si ricava con `profileAt` + fallback
  cultura, senza caricare chunk: corretto).
- `trade/TradeService.java`: `tick` (partenze, 1 per controllo),
  `profileAt`, `onArrived`, `exchangeAt/buyLocalSpecialty/loadCargo`
  (privati), `playerSpecialtyTrade`, `dialogueLine`, `status`.
- `NpcEntity`: `CARAVAN_NONE/OUT/RETURN`, `startCaravan/turnCaravanHome/
  finishCaravan/isCaravanTravelling/tickCaravan`, NBT
  `NpcCaravanPhase/Dest/Home/Cargo/Start`, flag sincronizzato
  `DATA_BACKPACK` + `hasBackpack()`. Branch in `tick()` dopo `migrating`,
  con `tryEat/tickCombat` prima: come §9.
- Zaino: item `npclife:backpack` ("Zaino da viaggio") in
  `NpcLifeItems.BACKPACK`; rendering `client/BackpackLayer` (RenderLayer
  ancorato a `body`, modello item sulla schiena). **Semplificazione
  adottata**: lo zaino è un flag visivo sincronizzato, non un item
  equipaggiato/consumato in CHEST (§1.2 resta l'evoluzione se si vuole
  l'oggetto vero; il carico resta comunque inventario vero).
- Config già cablata: `tradeEnabled`, `tradeMaxDistanceBlocks=2400`,
  `tradeTripCooldownDays=3`, `tradeDepartureChance=0.25` in
  `NpcLifeConfig` (load/save/clamp presenti).

Divergenze consapevoli dell'implementazione v2-minima rispetto a questo
design, da valutare in QA (non bloccanti per la prima prova in gioco):

1. Gruppo = **esattamente 2**, carico solo sul capo (2 pacchi),
   compagno a zaino vuoto; niente formazione/coesione: entrambi navigano
   indipendenti verso la destinazione e possono separarsi (§1.3 resta
   il miglioramento).
2. **Niente sosta SELLING**: `onArrived` scambia subito
   (`exchangeAt`) e riparte (`turnCaravanHome`). Niente affinità coi
   residenti (§7): solo `Route.relation` + cronaca `primo_incontro`/
   `commercio`. Il compagno senza carico può comunque comprare la
   specialità locale in `exchangeAt`: verificare che non raddoppi
   acquisti non voluti.
3. Esplorazione verso campo sconosciuto: destinazione scelta dal
   registro tra campi **già scoperti dal player** (`other.discovered`),
   coordinate esatte note al gruppo. Semplificazione accettabile per v2
   (il player ha già collegato i due luoghi viaggiando), ma va dichiarata:
   lo scout direzionale §2.2 è la forma "vera" futura. Conseguenza:
   campi pre-generati mai scoperti non commerciano finché il player non
   li trova entrambi.
4. Timeout `tickCaravan` 14 giorni vissuti: in `CARAVAN_RETURN` chiama
   `finishCaravan()` ovunque si trovi — NPC potenzialmente arenato lontano
   da casa con zaino spento (§3.2 proponeva mai cancellare: almeno
   riprovare il ritorno o restare in viaggio in pausa).
5. `playerSpecialtyTrade` copre il player che **vende** la specialità
   dove manca; manca ancora comprare la specialità lontana dal mercante/
   negozio a prezzo alto (§8.1) oltre al dialogo `dialogueLine`.
6. Prezzo acquisto carico `ceil(acquisitionUnitPrice * take)` in
   `loadCargo` (non a pacchi) e trasferimento gratuito dalla propria
   impresa: coerente, ma il gate profitto post-arrotondamento §4.1 non
   c'è — con merci economiche il viaggio può chiudere in pari/perdita.
