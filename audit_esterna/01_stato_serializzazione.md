# Audit 1/4 — Stato statico, residui tra mondi/sessioni e serializzazione

**Ambito:** campi statici di `CampManager` e degli altri servizi, residui tra
mondi/sessioni/dimensioni, serializzazione di NPC, famiglie, imprese, rotte e
campi. **Nessuna modifica a `src/`** (altri agent al lavoro in parallelo):
solo lettura e questo report.

**Snapshot letto:** 2026-12-19, ore ~02:00 CET. File principali:
`CampManager.java` (2088 righe), `NpcEntity.java` (3021), `CampRegistry.java`
(491), `TradeRegistry.java` (150), `BusinessData.java` (376),
`FamilyData.java` (366), più servizi economy/trade/culture, config e client
skin. Le evidenze sono `file:linea` sullo snapshot: se un altro agent sta
editando, le linee possono spostarsi di qualche unità.

**Criterio di giudizio (visione Alex):** intelligenza non semplificata, vita
graduale, niente catch-up statistico del tempo passato. I fix proposti sono
minimi e non introducono simulazione a distanza: dove serve ricordare un
fatto (morte, pasto, ruolo in carovana) si persiste il fatto, non si simula
il periodo.

---

## 1. Sintesi con priorità

| # | Priorità | Problema | Certezza |
|---|----------|----------|----------|
| B1 | **P1** | Registri `SavedData` letti dalla dimensione corrente: NPC in Nether/End (portale, uovo, `/npc spawn`) crea/usa registri vuoti `DIM-1/data/npclife_*.dat`, perde imprese e può azzerare riferimenti economici; `home`/carovana non hanno dimensione | Certo |
| B2 | **P1** | Pasto in corso non persistito: salvataggio nei 34 tick di `ANIM_EAT` = cibo in mano mai consumato, fame/cura già applicate e salvate → pasto gratis a ogni reload | Certo |
| B3 | **P1** | Fornitore morto "risorge": la pulizia alla morte azzera solo `business.supplier`, non la mappa persistita `suppliersByNpcId`; al reload il fornitore torna | Certo |
| B4 | **P1** | Partner morto lontano dal campo: `partnerId` del superstite non viene mai ripulito (pulizia solo entro 48 blocchi da casa del morto) → vedovo bloccato per sempre, niente nuova coppia | Certo |
| B5 | **P2** | Carovana senza identità di gruppo/ruolo: il compagno a zaino vuoto compra come un capo, `completedTrips`/relazione contati due volte, rotta registrata anche se i campi non esistono più | Certo |
| B6 | **P2** | `readAdditionalSaveData` non resetta inventario e alcuni campi: re-load sullo stesso oggetto (`/data merge`) duplica l'inventario; slot non salvati (compattazione) | Certo nel codice, raro in gioco normale |
| B7 | **P2** | Tick/giorni assoluti futuri non validati (famiglia, imprese, cultura, rotte, campi): lutto/cooldown/prezzi/feste bloccati finché il tempo del mondo non "raggiunge" il valore | Certo condizionale (NBT copiato/manomesso, mondo con tempo minore) |
| B8 | **P2** | Domanda impresa persistita senza data: dopo pausa lunga (campo scaricato/economia spenta) la domanda vecchia muove i prezzi come se fosse di ieri | Certo condizionale |
| B9 | **P2** | Nessuna atomicità entity ↔ SavedData e nessun `DataVersion`: crash tra salvataggi = denaro/merci/relazioni asimmetrici; downgrade perde tag ignoti in silenzio | Strutturale |
| B10 | **P3** | Residui statici minori tra mondi nella stessa JVM: 4 campi watchdog/slow-handler non resettati, `ARTIFICIAL_CACHE` immune a `/reload` datapack, cache skin client, config mai ricaricata tra mondi integrati | Certo, impatto basso |
| B11 | **P3** | Timer transienti farmabili/posticipabili con reload: serata al falò (+3 affinità) ripetibile, controllo giornaliero famiglia rinviato fino a 1 giorno a ogni reload | Certo |
| B12 | **P3** | Validazioni NBT incomplete: liste senza tetto (prezzi impresa, stock), stringhe senza limite, enum futuri degradati in silenzio, ID impresa assente rigenerato a ogni load, riferimenti a sé stessi | Certo, serve NBT anomalo |

**Verdetto generale:** l'impianto è buono e sopra la media per una mod in
sviluppo: reset esplicito a `SERVER_STARTING`, registri per-mondo in
`SavedData`, clamp difensivi quasi ovunque, `setDirty()` disciplinato,
niente catch-up (età, salari, prezzi, fame: tutti "un passo solo"). I bug
veri sono concentrati ai **confini**: dimensione sbagliata, morte lontana,
azioni in corso al momento del salvataggio, e la doppia rappresentazione
fornitore singolo/mappa. Nessuno richiede di semplificare l'intelligenza:
si risolvono persistendo meglio i fatti.

---

## 2. Mappa dello stato (dove vive cosa)

### 2.1 Statico mutabile

- **`CampManager`** è l'unico servizio con stato statico mutabile vero:
  `LAST_ANCHOR` (79), contatori/chiavi log (82–88), stato pregen transiente
  (102–123), watchdog (125–131), `ARTIFICIAL_CACHE` (1463).
- **`EconomyService`, `TradeService`, `CultureService`, `CampResources`,
  `VisualEffects`**: nessuno stato statico mutabile (solo costanti). Ottimo:
  niente residui possibili da lì.
- **Config** (`NpcLifeConfig`, `FamilyConfig`, `CultureConfig`): campi
  statici globali caricati una volta in `NpcLifeMod.onInitialize`
  (`NpcLifeMod.java:53`), mai ricaricati tra mondi. Vedi B10.
- **Cataloghi** (`PriceCatalog`, `BiomeSpecialty.PROFILES`,
  `TradePricing.BASE_PRICES/BUNDLE_SIZES`): mappe statiche costruite una
  volta, private, non mutate a runtime. OK.
- **Client** `NpcSkinTextures.CACHE/FAILED` (66–68): vedi B10.

### 2.2 Persistito per-mondo (`SavedData`, overworld)

- `CampRegistry` → `data/npclife_camps.dat` (`CampRegistry.java:171-173`):
  campi (centro, discovered/forced/pregenerated, created/lastDiscovered,
  cultura completa), imprese complete, `ownedForcedChunks`, stato sessione
  pregen (fase/cursore/budget/pause/tentativi).
- `TradeRegistry` → `data/npclife_trade.dat` (`TradeRegistry.java:73-75`):
  rotte (estremi, knownDay, relation, completedTrips, lastTrip/TradeDay).
- Entrambi con `SavedData.Factory(..., null)` (`CampRegistry.java:89-90`,
  `TradeRegistry.java:60-61`): nessun data-fixer, nessuna versione (B9).

### 2.3 Persistito sull'entità NPC (NBT)

`NpcEntity.addAdditionalSaveData/readAdditionalSaveData` (2789–2879):
job, builds/houses, migrating+start+angolo, fase/dest/home/carico/inizio
carovana, nextHunger, foodLevel, kitGiven, economia (`NpcEconomyData`
70–98), inventario 18 slot, famiglia (`FamilyData` 203–353), affinità
(`Affinity` 79–102), home. Equipaggiamento/salute/nome: vanilla.

**Non persistito (transiente):** ritmo pre-scoperta (ricalcolato dal
registro, 486–496: corretto), timer di pensiero/build/craft/combat/economia/
gioco/migrazione, target+progresso mining, pasto in corso (B2),
`lastSocialTick`/`nextFamilyDayTick` (B11), animazioni, navigazione,
`deathDropped`. La maggior parte è giusta così; i problemi sono B2/B11.

### 2.4 Cosa funziona già bene (da non rompere)

- Reset quasi completo a `SERVER_STARTING` (`CampManager.java:163-193`) e
  salvataggio pregen a `SERVER_STOPPING` (210–217). `LAST_ANCHOR` pulito
  anche a disconnect e cambio dimensione (159–162).
- Niente catch-up, coerente con la visione: età con elapsed cappato a 400
  tick e `lastAgeTick` transiente (`NpcEntity.java:1874-1878`); salari un
  giorno solo (`EconomyService.java:194-210`); prezzi un passo solo
  (471–478); fame dopo pausa riparte da `now+3000..6000`
  (`NpcEntity.java:1167-1169`); area attiva solo su chunk già generati
  (`CampManager.java:1628-1723`).
- `setDirty()` disciplinato: mutazioni registro/imprese/cultura/rotte
  passano da metodi che sporcano (`CampRegistry.java:131-169,306-347`;
  `CampManager.java:1961`; `CultureService.java:147,308,379,401,411`;
  `TradeService.java:213,249,267,294,313,327,383,454`).
- Letture NBT difensive: tetti (campi 64, imprese 256, rotte 256, figli 16,
  affinità 24, dipendenti/fornitori 64), clamp denaro/tratti/prezzi,
  dedupe campi/imprese/rotte/dipendenti, compatibilità v1 (tag assenti =
  default sensati) in tutti i loader.
- `FamilyData.load` e `Affinity.load` resettano completamente prima di
  leggere (`FamilyData.java:263-293`, `Affinity.java:90-91`): modello da
  seguire per B6.
- Proprietà dei forceload persistita e rilasciata senza toccare i
  `/forceload` del player (`CampManager.java:1699-1723`).

---

## 3. Bug dettagliati

### B1 — P1 · Registri per-dimensione e coordinate senza dimensione

**Evidenza.** `CampRegistry.get(level)` e `TradeRegistry.get(level)` usano
`level.getDataStorage()` (`CampRegistry.java:171-173`,
`TradeRegistry.java:73-75`): lo storage è **per dimensione**. Molti
chiamanti passano il livello dell'NPC senza guardia overworld:

- `NpcEntity.java:2615` (`tickEconomyCustomer`), `2703` (interazione),
  `2974` (`cleanupEconomyOnDeath`);
- `TradeService.java:282-283` (`onArrived`), `429` (`playerSpecialtyTrade`),
  `483` (`dialogueLine`);
- `NpcLifeItems.java:214` (contratto commerciale).

Al contrario `CultureService` e i tick di `CampManager`/`TradeService`
hanno la guardia `dimension() != OVERWORLD` (es. `CultureService.java:56`,
`TradeService.java:86`, `CampManager.java:232,303,408`): l'assunzione
"campi solo overworld" è vera nel design ma non imposta ai confini.
Un NPC può finire in Nether/End via portale, uovo di spawn, o
`/npc spawn` (nessuna guardia, `NpcLifeMod.java:73-87`, che imposta anche
`home` in quella dimensione). Inoltre `home`, `caravanDest/Home`,
`campCenter/shopPos`, estremi rotta sono `BlockPos` **senza dimensione**
(`NpcEntity.java:118,143-144,2822-2826`): un NPC tornato dal portale
tratta le coordinate overworld come casa in Nether e viceversa.

**Impatto.** In Nether nasce un registro vuoto separato
(`DIM-1/data/npclife_camps.dat`, `npclife_trade.dat`): l'NPC non trova la
sua impresa (`businessByOwner` null), `tickEconomyCustomer` **azzera**
`ownedBusinessId`/contratto perché "l'impresa non esiste"
(`NpcEntity.java:2617-2628`), la morte in Nether non chiude l'impresa vera
in overworld (cassa/scorte intrappolate, dipendenti mai liberati),
`onArrived` in Nether registra una rotta fantasma nel registro Nether.
Al ritorno in overworld i riferimenti azzerati non si ricostruiscono da
soli (il legame proprietario sopravvive solo lato impresa).

**Fix minimo.** Normalizzare nel punto unico: `get(level)` →
`level.getServer().overworld().getDataStorage()` in entrambi i registri
(una riga ciascuno, elimina la classe di bug per tutti i chiamanti).
In più, guardie di dimensione sulle *azioni* che devono restare
overworld: `TradeService.onArrived/playerSpecialtyTrade/dialogueLine`,
`tickEconomyCustomer`, `/npc spawn` (come già fa `/npc camp`,
`NpcLifeMod.java:93-96`). La pulizia morte invece deve usare il registro
overworld anche se l'NPC muore in Nether (con la normalizzazione lo fa).
A lungo termine: `home` con dimensione, o regola esplicita "fuori
overworld l'NPC è un viandante senza casa/impresa" — decisione di design
per Alex, non da prendere in audit.

### B2 — P1 · Pasto in corso: pasto gratis a ogni salvataggio/reload

**Evidenza.** `tryEat` estrae il cibo vero dall'inventario, lo mette in
mano, applica subito fame+6 e cura, e rimanda il consumo a
`finishEating` dopo 34 tick (`NpcEntity.java:1478-1521`). Lo stato
`eatFoodItem/eatPrevHandItem/eatRestoreTick` (189–191) è transiente e
`readAdditionalSaveData` lo azzera (2871–2873). L'equipaggiamento in mano
invece è salvato da vanilla.

**Impatto.** Se il chunk si scarica o il mondo si salva in quei 34 tick
(~1,7 s, finestra tutt'altro che rara con autosave/uscita), al reload il
cibo è in mano **mai consumato**, fame/cura già incassate e persistite
(`NpcFood` 2811). Al pasto successivo il cibo vecchio rientra in
inventario come `prevHand` (1486–1488): un pasto gratis per reload,
ripetibile. Simmetrico minore: l'attrezzo precedente resta in inventario
e non torna in mano.

**Fix minimo.** Persistire il fatto, non la posa: tre tag
(`NpcEatFood`, `NpcEatPrev`, tick rimanenti relativi) salvati/ripristinati,
con `finishEating` che scatta al primo tick se scaduto. Alternativa più
semplice e robusta: consumare il cibo **subito** in `tryEat` e mettere in
mano una copia solo visiva marcata (ma va gestito il drop alla morte:
`die` chiama già `finishEating`, 2885). La prima opzione tocca meno.

### B3 — P1 · Fornitore morto risorge dalla mappa persistita

**Evidenza.** La verità sui fornitori è la mappa `suppliersByNpcId`
(`BusinessData.java:90-99`), ma la pulizia alla morte azzera solo il
campo singolo `supplier` (`NpcEntity.java:3000-3005`). Al salvataggio la
mappa viene scritta comunque (`BusinessData.java:253-259`); al load, se
manca il singolo, `supplier` viene **derivato dalla mappa**
(354–361): il morto torna fornitore ufficiale. Inoltre al load con
entrambi presenti, `supplier` e la voce in mappa sono **oggetti diversi**
(350–353, `putIfAbsent`): mutazioni su uno non si vedono sull'altro.

**Impatto.** Un'impresa resta legata a un fornitore morto: il controllo
"un fornitore non diventa dipendente" (`CampManager.java:1941-1942`) e il
limite giornaliero continuano a riferirsi a un UUID inesistente; la
cronaca/dialoghi possono citare il morto come fornitore corrente.

**Fix minimo.** Metodo unico `BusinessData.removeSupplier(UUID)` che
toglie da mappa e singolo, usato in `cleanupEconomyOnDeath`; al load,
`supplier` deve puntare alla **stessa istanza** presente in mappa
(`suppliersByNpcId.get(...)`), non a una copia.

### B4 — P1 · Partner (e altri legami) morti lontano: riferimento bloccato per sempre

**Evidenza.** Alla morte, la pulizia famiglia cerca solo NPC entro 48
blocchi da `home` del morto (`NpcEntity.java:2910,2917-2958`,
`campNpcs` 2416–2419). Se il partner è in carovana, migrato, in un altro
campo o semplicemente fuori raggio, il suo `partnerId` resta impostato.
Nel controllo giornaliero, `hasPartner()` vero + `findNpc` null = nessuna
azione (`NpcEntity.java:2130-2135`): niente lutto, niente nuova coppia,
per sempre. Stesso schema per corteggiamento (l'altro lato resta
impegnato, 2200–2208 ripulisce solo se trovato), genitore adottivo,
proprietario impresa scartato via migrazione (`discard`,
`NpcEntity.java:1448-1463`: l'impresa resta aperta senza proprietario,
chiude solo per fallimento), dipendenti il cui datore sparisce.

**Perché non basta "se non lo trovo, cancello":** un partner in chunk
scaricato è vivo e in pausa (visione Alex): cancellare il legame perché
non è caricato distruggerebbe famiglie vere a ogni allontanamento del
player. Serve distinguere *morto/sparito* da *non caricato*.

**Fix minimo coerente.** Registro delle morti persistito (tombstone):
in `CampRegistry`, lista limitata `deadNpcIds` (UUID + giorno, tetto es.
256, potatura per età) scritta in `die()` e in `discard()` da migrazione.
Il controllo giornaliero, se `partnerId`/`courtshipPartnerId`/
`adoptiveParentId` è nella tombstone, chiude il legame con lutto come
avrebbe fatto la pulizia locale. Stessa tombstone per chiudere/liberare
imprese e contratti il cui proprietario/dipendente è morto. È un fatto
persistito, nessuna simulazione: l'intelligenza resta intatta.

### B5 — P2 · Carovana: nessun gruppo, nessun ruolo, rotte fantasma

**Evidenza.** Ogni viaggiatore salva solo fase/dest/home/carico
(`NpcEntity.java:142-146,2795-2807`): nessun `groupId`, nessun flag
capo/compagno. Il compagno parte con carico `""`
(`TradeService.java:210-211`), indistinguibile da un capo in esplorazione
a zaino vuoto: all'arrivo `exchangeAt` con carico vuoto chiama
`buyLocalSpecialty` (343–351), quindi **anche il compagno compra** la
specialità locale e la rivende al ritorno. `completedTrips` e
`relation +4` sono incrementati per **ogni** NPC che torna (320–328):
un viaggio di gruppo conta doppio. `onArrived` registra la rotta prima
di verificare che i campi esistano (288–294): se un campo è stato
rimosso dal registro (tetto 64, B12) o le coordinate sono anomale, nasce
una rotta verso il nulla, persistita. Se il capo muore in viaggio, il
compagno continua e commercia da solo (può essere anche un pregio
narrativo, ma oggi è un accidente, non una scelta).

**Fix minimo.** Persistire `caravanGroupId` (UUID) e `caravanLeader`
(boolean) sull'NPC; scambio e contatori rotta solo per il capo (o una
volta per gruppo); `recordMeeting` solo se `hereCamp` e `homeCamp`
esistono; validare dest≠home e distanza entro `tradeMaxDistanceBlocks`
al load.

### B6 — P2 · `readAdditionalSaveData` non è idempotente

**Evidenza.** L'inventario viene **aggiunto** senza svuotare prima
(`NpcEntity.java:2862-2866`), senza slot: le pile si compattano e
l'ordine cambia a ogni round-trip (confronto: `ShopInventory` salva lo
slot e svuota, `ShopInventory.java:109-170`). `job` si aggiorna solo se
la chiave esiste (2832–2835), `home` solo se `HomeX` esiste (2876–2878),
`foodLevel` solo se `NpcFood` esiste (2859): un re-load con tag parziale
lascia valori della "vita precedente". `buildsDone/housesBuilt` non
clampati (2836–2837, negativi ammessi → tetti costruzione aggirati).
Stato mining/pasto/`deathDropped` non resettati in modo completo.

**Impatto.** In gioco normale l'entità nasce nuova a ogni load da chunk,
quindi il bug è latente; diventa reale con `/data merge entity`, copie
via struttura/spawn egg con NBT, o futuri sistemi che ricaricano un NPC
esistente. La compattazione inventario è invece sempre attiva (perde
solo l'ordine degli slot: impatto quasi nullo, ma è una perdita di
fedeltà gratuita).

**Fix minimo.** Specchiare `FamilyData.load`: reset completo in testa
(inventario svuotato, job/home/food a default, transienti azzerati),
slot salvati come in `ShopInventory`, clamp `buildsDone/housesBuilt`
a `0..100000`.

### B7 — P2 · Tempi assoluti futuri mai validati

**Evidenza.** Sono salvati tick/giorni assoluti e letti senza confronto
con "adesso" (i loader non conoscono il tempo del mondo):
`coupleSince/lastChild/courtshipSince/lastGift/griefUntil`
(`FamilyData.java:308-352`), `foundedDay/lastPriceDay/lastPlayerTradeTick`,
`hiredDay/lastPaidDay`, `lastDeliveryDay` (`BusinessData.java:300-353`),
giorni cultura (`CultureProfile.java:423-426`), `knownDay/lastTripDay/
lastTradeDay` rotta (`TradeRegistry.java:137-141`),
`created/lastDiscovered` campo (`CampRegistry.java:391-403`),
`caravanStart/migrateStart/nextHunger` (`NpcEntity.java:2848-2857`).

**Impatto.** Con NBT copiato in un mondo più giovane, o valori anomali:
lutto eterno (`isGrieving` sempre vero), coppia mai "stabile" e cooldown
figli infinito (`FamilyRules.java:81-85`, differenze negative), prezzi e
salari mai aggiornati (`day <= lastPriceUpdateDay/lastPaidDay`,
`EconomyService.java:207,478`), festa/derivazione cultura mai dovute
(`CultureService.java:56-90`), rotta in cooldown per anni
(`TradeService.java:156`), campo sempre primo in area attiva e
`lastDiscovered` mai aggiornato (`CampManager.java:1586-1588,1656-1661`),
timeout carovana/migrazione mai raggiunto (differenza negativa),
fame congelata. Nel mondo d'origine non succede (il tempo non torna
indietro); è un problema di robustezza/migrazione, ma silenzioso e
permanente quando capita.

**Fix minimo.** Validazione pigra al primo uso con tempo noto: in
`familyTick`, `tickEconomy`, `CultureService.tick`, `TradeService.tick`,
`checkDiscovery/applyActiveAreas`, clampare ogni tempo `> now + margine`
a `now` (o `-1` per i "mai"). Una helper condivisa
`sanitizeTick(value, now)` / `sanitizeDay(value, day)`.

### B8 — P2 · Domanda impresa senza data

**Evidenza.** `demandTodayByItemId` è persistita (`BusinessData.java:213-231,
321-324`) ma senza il giorno a cui si riferisce. `dailyUpdate` la usa e
la azzera al primo giorno utile (`EconomyService.java:477-504`), ma gira
solo per campi scoperti con chunk caricati (`CampManager.java:1865-1866`).

**Impatto.** Domanda accumulata, poi campo scaricato/economia spenta per
molti giorni: al ritorno, i prezzi si muovono come se quella domanda
fosse di ieri. È un piccolo catch-up travestito, contrario alla regola
"vita in pausa fuori dai chunk caricati". Stesso discorso, minore, per
`daysInRed` (conta giorni di *controllo*, non di calendario: in realtà
corretto per la pausa, ma il nome promette altro).

**Fix minimo.** Tag `DemandDay`; in `dailyUpdate`, se
`day - demandDay > 1`, azzera la domanda senza muovere i prezzi (il
giorno di pausa non ha domanda). Aggiornare `demandDay` a ogni
`addDemand` (serve passargli il giorno o impostarlo dal chiamante).

### B9 — P2 · Atomicità e versionamento assenti

**Evidenza.** Le transazioni vere attraversano più contenitori salvati in
momenti diversi da vanilla: portafoglio/inventario NPC (chunk entità) ↔
cassa/scorte impresa (SavedData) in `npcCustomerBuy`, fornitore,
carovana, morte (`EconomyService.java:263-302,312-330`;
`TradeService.java:234-271,365-394`; `NpcEntity.java:2888-2906`);
partner/figli su due entità in chunk diversi (`NpcEntity.java:2210-2233,
2288-2332`); campo: blocchi costruiti → registro → NPC spawnati
(`CampManager.java:339-343,1344-1351`). Nessun journal, nessun id di
transazione, nessun `DataVersion` in nessun tag custom; le factory
SavedData passano `null` come data-fixer.

**Impatto.** A chiusura pulita tutto si salva: nessun problema. A crash/
kill tra un salvataggio e l'altro: denaro o merci duplicati/persi,
coppie asimmetriche (uno ha il partner, l'altro no), campi con NPC ma
senza registro (o viceversa). In downgrade di versione mod, i tag ignoti
vengono persi al primo salvataggio (l'entità riscrive solo le chiavi che
conosce; `CampRegistry.save` riscrive solo le sue): cultura/imprese/
rotte possono sparire senza avviso. I commenti nel codice lo sanno
(es. `CampRegistry.java:30-44`) ma non c'è protezione.

**Fix minimo.** (1) `DataVersion` intero in ogni contenitore custom
(entità, campi, rotte) da subito, anche se oggi vale 1: costa nulla e
rende possibili migrazioni future. (2) Per le asimmetrie familiari, la
tombstone di B4 più una riparazione simmetrica nel controllo giornaliero
(se il partner è caricato e non ricambia il legame, si chiude/riallinea)
copre la maggior parte dei casi reali senza journal. Un vero journal
transazionale è sproporzionato per questa mod: dichiararlo fuori scope
è legittimo, ma va detto.

---

### B10 — P3 · Residui statici tra mondi nella stessa JVM

Il reset a `SERVER_STARTING` (`CampManager.java:163-193`) copre quasi
tutto. Restano fuori:

- `pregenLastSlowHandlerLogTick` (121): mai resettato. `tickCounter`
  riparte da 0, quindi nel mondo nuovo la protezione "handler lento"
  (`CampManager.java:396-403`, log + rallentamento) resta muta finché
  `tickCounter` non supera il vecchio valore +1200 — potenzialmente
  decine di minuti di gioco.
- `memoryUsedRatio`, `memoryFreeMb` (127–128): mai resettati.
  `sampleWatchdog` li ricalcola solo ogni 20 tick (888–896) ma decide il
  livello watchdog a ogni tick (897–913): il primo secondo nel mondo
  nuovo può partire in livello 1/2 per la memoria del mondo precedente.
- `watchdogLastLogTick` (131): solo log soppresso, innocuo.
- `lastPregenBossbarName` (82): azzerato solo dentro `hidePregenBossbar`
  se la bossbar esiste (1104–1111); oggi l'invariante regge, ma è fragile.
- `ARTIFICIAL_CACHE` (1463–1473): classifica blocchi via tag
  (`BlockTags.PLANKS` ecc.) e non si invalida mai. Il commento dice
  "tag statici a datapack caricato", ma `/reload` può cambiare i tag
  nella stessa JVM: la classificazione resta quella vecchia tra mondi e
  reload. Chiavi `IdentityHashMap` su `Block`: bounded dal registro,
  nessun leak serio.
- Config: caricata solo a `onInitialize` (`NpcLifeMod.java:53`), riscritta
  a ogni avvio perdendo chiavi ignote/commenti dell'utente
  (`NpcLifeConfig.java:481-559`). Tra due mondi integrati nella stessa
  sessione client, modifiche a `npclife.properties` e scansione hardware
  non vengono rilette: comportamento difendibile, ma va dichiarato (oggi
  i messaggi in chat suggeriscono di editare la config senza dire
  "riavvia il gioco", `CampManager.java:203-207`).
- Client skin: `CACHE` LRU 512 con rilascio texture (128–141) è a posto
  tra mondi (chiave da UUID, deterministica), ma `FAILED` si svuota solo
  dentro `evictOverflow` dopo un successo: con fallimento sistematico
  cresce di una voce per NPC visto, tra sessioni client. Inoltre dopo un
  reload risorse che rilascia le texture dinamiche, la cache può
  restituire id già rilasciati senza rigenerare (il commento 135–138 lo
  ipotizza, ma il cache-hit a 91–92 impedisce la rigenerazione).
- Pregen a stop: candidato e ticket non rilasciati esplicitamente a
  `SERVER_STOPPING` (210–217 salva solo lo stato); muoiono col server e
  `SERVER_STARTING` azzera il candidato, ma i chunk già richiesti sono
  contati nel tetto e il candidato riparte da zero con un nuovo tentativo
  contato: onesto, solo un po' sprecone. Il budget perde la frazione di
  secondo in `pregenBudgetAccumNanos` (117): trascurabile.

**Fix minimo.** Estrarre `resetSessionState()` usato da STARTING e
STOPPING, includendo i 4 campi sopra; invalidare `ARTIFICIAL_CACHE` su
reload datapack (o non cachare l'esito dei tag); svuotare `FAILED` a
disconnect client; aggiungere "riavvia il gioco" ai messaggi config.

### B11 — P3 · Timer transienti: reload che farmano o posticipano

- `lastSocialTick` transiente (157): serata al falò ripetibile
  scaricando/ricaricando il chunk la stessa sera, +3 affinità a coppia
  ogni volta (`NpcEntity.java:1890-1893,2094-2112`) → corteggiamento
  accelerabile a mano.
- `nextFamilyDayTick` transiente (155, 1894–1900): a ogni reload il
  controllo giornaliero (decadimento affinità, cibo ai figli, coppia,
  nascita) slitta di `hash(UUID) % 24000` tick: reload frequenti lo
  rimandano indefinitamente. È l'opposto del catch-up, ma è comunque il
  salvataggio che altera la vita.
- `nextBuildTick/nextPlayTick/nextEconomyTick` transienti con jitter
  (1154–1170): costruzioni/gioco/controlli economici possono ripartire
  quasi subito dopo ogni reload; i tetti persistiti (`buildsDone`,
  `housesBuilt`) limitano il danno.

**Fix minimo.** Persistere due soli fatti: `lastSocialDay` (giorno, non
tick) e `nextFamilyDayTick` (o `lastFamilyCheckDay`). Il resto può
restare transiente: è jitter, non storia.

### B12 — P3 · Validazioni NBT incomplete (serve NBT anomalo, ma è gratis chiuderle)

- **Liste senza tetto in lettura:** prezzi/domanda impresa
  (`BusinessData.java:307-325`, nessun cap né limite lunghezza `itemId`),
  stock (`ShopInventory.java:154-169`, loop su tutta la lista). Con
  256 imprese × liste enormi, un `.dat` manomesso gonfia memoria/tempo
  di load. Gli altri loader cappano: allineare (es. 64 voci, id ≤128).
- **Stringhe senza limite:** nomi famiglia/partner/figli
  (`FamilyData.java:296-350`), `brandName`, `favoriteToy`,
  `caravanCargoItemId`, `job` (valore ignoto accettato e trattato da
  esploratore nei `switch` default). Cultura invece limita (32/48/160):
  allineare.
- **Enum futuri degradati in silenzio:** `Sector/Stage/Role` ignoti →
  `GENERAL/STALL/CLERK` (`BusinessData.java:285-286,333`), e al
  salvataggio successivo il valore originale è perso. `inventedProfession`
  invece è preservata grezza (`FamilyData.java:345`): modello giusto.
- **ID impresa assente:** `BusinessData.id` nasce `UUID.randomUUID()`
  (72) e se il tag `Id` manca resta quello nuovo a ogni load
  (281–283): riferimenti `ownedBusinessId/employerBusinessId` rotti a
  ogni riavvio. Il controllo `business.id != null` in
  `CampRegistry.java:486` è morto. Meglio: impresa senza Id = saltata
  con warning, come quelle illeggibili (480–485).
- **Auto-riferimenti e incoerenze:** partner/genitore/figlio/adottivo =
  sé stesso, genitore duplicato nei due slot, `partnerId ==
  courtshipPartnerId`, proprietario = dipendente (il runtime lo vieta,
  `EconomyService.java:171`, il load no), impresa aperta senza
  proprietario/campo/shopPos (resta congelata: `tickEconomy` la vede
  solo se `campCenter` coincide con un campo scoperto caricato,
  `CampManager.java:1893-1896`), rotta tra campi inesistenti o a 1 blocco
  (`TradeRegistry.java:130-143` valida solo `a != b` e dedupe).
- **Campi oltre tetto in lettura:** oltre 64, i campi in eccesso sono
  rimossi dal registro (`CampRegistry.java:441-455`) ma imprese, rotte,
  `home` NPC e chunk forzati che li referenziano restano orfani: imprese
  congelate per sempre (mai dailyUpdate, prune solo se chiuse e vuote),
  rotte inutilizzabili ma persistite. `ownedForcedChunks` troncato a 64
  in lettura (456–460): con un vecchio salvataggio v1 (3×3 per campo
  forzato, ricostruito a 465–475) si possono superare 64 chunk e quelli
  oltre restano forzati per sempre, trattati come "del player"
  (`CampManager.java:1711-1719`). Con la config attuale (max 18 chunk)
  non succede da soli: è un rischio da migrazione/manomissione.
- **Dedupe campi:** a centro duplicato si fondono i flag ma restano
  `createdGameTime` e cultura del primo (`CampRegistry.java:408-425`):
  cronaca del secondo persa se entrambi inizializzati. Accettabile, da
  sapere.
- **Array per ordinal:** interessi infantili (`FamilyData.java:89-90,346-349`)
  e valori cultura (`CultureProfile.java:57,419-422`) sono salvati per
  posizione: inserire un nuovo interesse/valore in mezzo all'enum in una
  versione futura sposta silenziosamente tutti i punteggi salvati.
  Aggiungere sempre in coda, o salvare per nome. Stesso rischio, minore,
  per `childhoodInterests` oltre 1000 clampati a 1000 in lettura.
- **Componenti item nello stock:** lo stock dichiara "solo item semplici"
  (`ShopInventory.java:21-23`) ma il load accetta stack con componenti;
  `put` poi fa `grow` su quella pila (74–81), clonando i componenti sulle
  unità aggiunte. Solo da NBT manomesso/altre mod.
- **`ageDays` senza tetto superiore** (`FamilyData.java:299-302`):
  valori enormi = anziano immediato, scala/velocità di fase applicate al
  primo think. Clamp a un massimo sensato (es. 10× `elderDays`).

---

## 4. Serializzazione per dominio (riepilogo)

| Dominio | Dove | Salvato | Non salvato / note |
|---|---|---|---|
| NPC base | Entità | job, home, builds/houses, food, kit, inventario, equip. vanilla | slot inventario (B6), pasto (B2), mining, timer (B11) |
| Famiglia | Entità `NpcFamily` | età, nomi, partner/corteggiamento/genitori/nonni/adottivo/figli, tratti, genio, professione, interessi, giocattolo, lutto | legami asimmetrici non riparati (B4), tempi futuri (B7) |
| Affinità | Entità `NpcAffinity` | max 24 voci clampate | UUID morti restano finché decadono; auto-affinità possibile da NBT |
| Economia NPC | Entità `Eco*` | wallet, tratto, datore/ruolo/salario, reputazione, impresa posseduta | riferimenti validati solo a tick economia nel campo giusto (B1) |
| Imprese | `CampRegistry.Businesses` | tutto: cassa, stock con slot, prezzi, domanda, dipendenti con arretrati, fornitori | domanda senza data (B8), fornitore doppio (B3), ID/enum (B12) |
| Campi | `CampRegistry.Camps` | centro, flag, tempi, cultura completa con cronaca | orfani oltre tetto (B12), tempi futuri (B7) |
| Pregen | `CampRegistry` | fase, cursore, budget, pausa, tentativi, chunk richiesti | candidato in corso (riparte, tentativo contato) |
| Forceload | `CampRegistry.OwnedForcedChunks` | proprietà chunk nostri | troncamento a 64 in lettura (B12) |
| Rotte | `TradeRegistry.Routes` | estremi, relazione, viaggi, giorni | nessun legame coi campi esistenti (B5), tempi futuri (B7) |
| Carovana | Entità | fase, dest, home, carico, inizio | gruppo/ruolo assenti (B5), dimensione assente (B1) |
| Cultura | Dentro il campo | profilo, valori, giorni, feste, vessillo, eroe, cronaca cappata | giorni futuri (B7), valori per ordinal (B12) |
| Config | `config/npclife.properties` | tutte le chiavi note, scrittura atomica | chiavi ignote/commenti persi, mai ricaricata in sessione (B10) |

---

## 5. Test headless fattibili

Infrastruttura già presente: `server_test/run_test.py` avvia un server
Fabric headless via stdin/stdout e `REPORT_AVVIO_HEADLESS.md` documenta
avvio+riavvio puliti; `tools/invariants/stubs` ha stub NBT minimi;
`tools/trade/TradeTestMain.java` è un main di test puro. Manca una suite
JUnit/GameTest (`build.gradle` non dichiara test). In ordine di costo:

1. **Round-trip NBT puri (unit, senza server).** Aggiungere `src/test`
   con JUnit; `Bootstrap.bootStrap()` per i registri item. Casi:
   `FamilyData/Affinity/CultureProfile/TradeRegistry/CampRegistry`
   save→load→save identico; `BusinessData/ShopInventory` con
   `HolderLookup` da bootstrap; NBT anomali dei B7/B12 (tempi futuri,
   liste enormi, enum ignoti, Id assente, fornitore morto B3: load dopo
   `removeSupplier` non lo resuscita). È il test con miglior rapporto
   valore/costo e gira in CI.
2. **Dedicated server headless, salva/ricarica (script tipo
   `run_test.py`).** Mondo nuovo con config pregen ridotta; via comandi
   console: `/summon npclife:npc` con NBT completo (famiglia, economia,
   carovana), `/data get entity` prima e dopo `save-all` + `stop` +
   riavvio sullo stesso mondo; confronto dei tag. Verifica anche
   esistenza/contenuto di `world/data/npclife_camps.dat` e
   `npclife_trade.dat` (lettura con un parser NBT Python).
3. **Dimensione (B1).** Nello stesso harness: `/execute in
   minecraft:the_nether run summon npclife:npc ...`, interazioni via
   comandi non possibili da console per il click: usare un NPC con
   `EcoOwnedBusiness` impostato e verificare dopo alcuni minuti di tick
   che il riferimento non si azzera e che **non** compare
   `world/DIM-1/data/npclife_*.dat`. Il click vero richiede GameTest con
   player finto o test manuale: dichiararlo.
4. **Cambio mondo stessa JVM (B10).** Un dedicated server non basta
   (processo nuovo = statici nuovi). Serve: GameTest Fabric
   (`runGametest` Loom) con due `MinecraftServer` sequenziali nella
   stessa JVM, oppure unit test su `resetSessionState()` via reflection
   (dopo il fix), oppure client integrato manuale: mondo A con pregen
   attivo → esci → mondo B nuovo → verifica bossbar assente, budget
   pieno, `LAST_ANCHOR` vuoto (niente campo immediato), watchdog a 0.
5. **Pasto (B2) e serata (B11).** GameTest o server con comandi:
   NPC affamato con pane, forzare `tryEat` non è comandabile: in
   GameTest si può tickare l'entità e salvarla con `saveWithoutId` nei
   34 tick, ricaricarla in una nuova istanza e asserire cibo consumato
   una sola volta. Stesso schema per `lastSocialDay`.
6. **Morte lontana (B4) e carovana (B5).** GameTest: coppia formata via
   NBT, partner ucciso a >48 blocchi, tick del controllo giornaliero,
   asserire legame chiuso+lutto; due viaggiatori all'arrivo, asserire
   `completedTrips` +1 (non +2) e un solo acquisto di specialità.
7. **Crash (B9).** Harness server: eseguire uno scambio/nascita, `kill -9`
   subito dopo, riavvio, controllo invarianti (somma smeraldi
   wallet+cassa costante, partner simmetrici). Probabilistico: utile
   come smoke, non come gate.
8. **Migrazione.** Fixture `.dat`/NBT v1 (senza `Culture`, senza
   `Businesses`, senza `NpcFamily`) caricati dal test 1: già la
   compatibilità è dichiarata nei commenti, va solo bloccata con test.

---

## 6. Ordine di fix consigliato

1. **B1** normalizzazione registri overworld + guardie dimensione (poche
   righe, elimina una classe intera di perdite).
2. **B3** `removeSupplier` unico + stessa istanza al load.
3. **B2** persistenza pasto in corso.
4. **B4** tombstone morti + riparazione legami (copre anche parte di B9).
5. **B5** gruppo/ruolo carovana + validazione rotta.
6. **B6/B11** reset load NPC, slot inventario, `lastSocialDay`/
   `lastFamilyCheckDay` persistiti.
7. **B7/B8** sanitizzazione tempi al primo uso, `DemandDay`.
8. **B10/B12** `resetSessionState`, cache tag, cap/stringhe/enum/ID.
9. **B9** `DataVersion=1` ovunque subito (gratis), journal dichiarato
   fuori scope.
10. Test 1 (round-trip) insieme ai fix 2–8; test 2–3 in harness server;
    GameTest per 4–6 quando si tocca quel codice.

Nessuno di questi fix richiede catch-up statistico o semplificazione
dell'intelligenza: sono tutti "ricorda il fatto giusto, nel contenitore
giusto, con la dimensione giusta".
