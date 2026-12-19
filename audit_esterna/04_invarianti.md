# Audit esterna 04 — Test automatici di invarianti

Ambito 4/4. Creata la suite headless `tools/invariants/` (script, stub, test)
e questo report. **Nessun file in `src/` è stato modificato**: le classi reali
sono compilate in sola lettura insieme a stub minimi di Minecraft.

## Come eseguire

```bash
tools/invariants/run_invariants.sh
```

Nessun Gradle, nessun Minecraft: basta il JDK 21 in `.tools/` (fallback
`JAVA_HOME`, poi PATH). Exit code `0` = invarianti ok e probe note ancora
riprodotte; `1` = invariante fallita o probe cambiata.

## Esito reale (esecuzione del 2026-12-19)

```
invarianti passate: 217
invarianti fallite: 0
probe (violazioni note riprodotte): 11
probe cambiate (da aggiornare): 0
EXIT=0        (tempo totale ~5 s, compilazione inclusa)
```

Controllo di non interferenza: anche la suite esistente
`tools/trade/run_trade_tests.sh` passa (166 controlli, exit 0).

Le **probe** sono violazioni note e documentate: input incoerenti che le API
pure non rifiutano, quasi sempre già impediti dai chiamanti in gioco (difesa
in profondità mancante, non bug attivi nel percorso normale). La suite le
richiede riprodotte: se una correzione le chiude, la suite fallisce con
`PROBE-CHANGED` finché report e probe non vengono aggiornati.

## Metodo e fedeltà degli stub

Classi reali compilate e testate (20): `CampRegistry`, `CultureConfig`,
`CultureProfile`, tutto `economy/` (8 classi), tutto `family/` (8 classi),
`TradeRegistry`. Le dipendenze Minecraft sono stub in
`tools/invariants/stubs/` con semantica vanilla per le operazioni usate
(default NBT per chiavi assenti/tipo sbagliato, `ItemStack` vuoto se
AIR/count≤0, max stack veri per gli item citati, inventario player con
fusione pile e 36 slot). Divergenze dichiarate nei javadoc degli stub, le
principali:

- niente serializzazione binaria NBT: il round-trip testato è
  `save()` → `load()` sul grafo di tag, che è ciò che le classi reali
  controllano (clamp, dedupe, default v1);
- `ItemStack.parse` accetta count fuori scala così il clamp difensivo di
  `ShopInventory.load` resta esercitabile (in vanilla il codec potrebbe
  rifiutare prima);
- `RandomSource` è `java.util.Random`: i test con seme verificano
  determinismo e distribuzioni, non i valori esatti del RNG Mojang;
- `NpcEntity`/`NpcLifeMod` negli stub sono versioni finte con solo la
  superficie che `EconomyService` usa (inventario tutto-o-niente come il
  vero `consumeItem`/`addToInventory`). L'entità vera **non** è testata qui.

## Copertura per invariante richiesto

### Risorse / casse / portafogli non negativi — OK

Non esiste un magazzino risorse di campo: le "risorse" persistite sono
portafoglio NPC, cassa impresa, magazzino negozio (`ShopInventory`),
arretrati salariali, domanda, prezzi. Tutti verificati:

- wallet: spend/earn tutto-o-niente, mai sotto 0 né sopra
  `maxWalletEmeralds`, niente overflow con wallet a `Integer.MAX_VALUE`,
  fuzz 20k operazioni;
- magazzino: put/take tutto-o-niente, tetto per-mercanzia, limite fisico
  slot (27 picconi maxStack 1), smeraldi/air rifiutati in magazzino,
  `drainAll` conserva tutto, fuzz 20k operazioni con conteggio esatto;
- prezzi: `dailyPrice` sempre finito in [0.01, MAX] anche con
  NaN/infiniti/negativi in input, variazione giornaliera limitata a
  `priceStepPerDay`, retail in [1, MAX], **wholesale < retail per
  retail ≥ 2 con qualsiasi frazione in config** (anti wash-trading);
- conservazione denaro/merci in fondazione bancarella, upgrade negozio,
  chiusura (rimborso fino al tetto wallet, resto resta in cassa), vendita a
  cliente NPC, scambio col player (compra/vende/cooldown/wash-trading),
  deposito/drop merci, trasformazioni in magazzino (grano→pane,
  tronco→assi, ferro+carbone→lingotto, nessuna conversione dal nulla);
- giorno economico idempotente: `dailyUpdate` ripetuto lo stesso giorno o
  in un giorno passato è no-op, `daysInRed` si muove una volta al giorno.

### Stipendi non doppi (idempotenza) — OK nel percorso normale

- giorno di assunzione: nessuno stipendio; giorno dopo: uno; **chiamate
  ripetute lo stesso giorno: mai un secondo stipendio**; salto di 10
  giorni: un solo salario (niente catch-up); giorno nel passato: no-op;
- cassa insufficiente → pagamento parziale + `owedEmeralds`, saldato il
  giorno dopo insieme al salario; portafoglio pieno → arretrato conservato
  senza penalità; dipendente non caricato → in pausa, `lastPaidDay` fermo,
  al ritorno un solo salario; dimissioni dopo `unpaidDaysBeforeQuit`;
- fuzz: 200 imprese × 60 giorni con giorni ripetuti/salti e vendite
  simulate — denaro totale (cassa + portafogli) sempre conservato, mai
  saldi negativi o sopra tetto, arretrati mai negativi;
- un solo datore: `hire` rifiuta già-dipendente, proprietario di impresa,
  proprietario nella propria impresa, salario ≤ 0, impresa chiusa.

Limite strutturale non testabile headless: portafoglio e `lastPaidDay`
vivono in due salvataggi diversi (NBT entità vs `SavedData` registro).
Un crash/rollback tra i due può in teoria pagare due volte o perdere un
salario; è il modello di salvataggio di Minecraft, senza una transazione
unica non è eliminabile. Da accettare e documentare, non correggibile con
un hook piccolo.

### NPC non in due gruppi/viaggi — OK per le strutture pure, resto in gioco

Testato headless: un campo per centro (dedupe + tetto 64), una rotta per
coppia di campi anche invertita (dedupe + tetto 256), un datore per NPC,
proprietario XOR dipendente, contatori pre-generazione mai negativi,
prune che rimuove solo imprese chiuse senza cassa né scorte.

Carovana/migrazione vivono in `NpcEntity`/`TradeService` (entità e mondo
veri): **non testabili senza gioco**. Analisi statica:

- il modello dati è strutturalmente singolo: un `caravanPhase`/destinazione/
  casa, un flag `migrating`, un `home`, un `job` — un NPC non può stare in
  due viaggi contemporaneamente *come dato*;
- le guardie di partenza stanno nel chiamante: `TradeService.tick` salta il
  campo se qualcuno è già in viaggio, `adultsAt` esclude minori e migranti,
  leader/compagno distinti e non dipendenti; la migrazione è decisa solo
  quando non si è in carovana e esclude partner/minori/dipendenti/
  proprietari;
- **gap**: `NpcEntity.startCaravan` non ha nessuna guardia — una seconda
  chiamata sovrascrive destinazione/casa/carico in silenzio (gruppo
  desincronizzato, primo viaggio abbandonato). Oggi l'unico chiamante è
  protetto, ma la difesa è solo nel chiamante;
- **gap**: NBT con `NpcMigrating=true` e `NpcCaravanPhase!=0` viene
  ricaricato senza riconciliazione: il tick dà precedenza alla migrazione,
  la carovana resta congelata e se la migrazione fa `discard()` l'NPC (e il
  carico) sparisce;
- il gruppo di viaggio non ha un id persistito: leader e compagno sono
  legati solo implicitamente (stessa destinazione/casa/fase); se uno muore
  o va in timeout, l'altro continua da solo. Può essere una scelta di
  design, ma va saputo.

Hook minimo proposto (in `src/`, non applicato): `startCaravan` ritorna
`boolean` e rifiuta se `isCaravanTravelling() || migrating` o destinazione
nulla; in load NBT, se `migrating && caravanPhase != NONE` azzerare uno dei
due (consigliato: la carovana, la migrazione è già in atto); guardia
esplicita `!isCaravanTravelling()` in `maybeDecideMigration` per leggibilità.

### Famiglie coerenti — OK

- corteggiamento: consenso reciproco obbligatorio, minori esclusi, chi ha
  già un partner escluso (coppia unica), lutto blocca, anziano libero può
  rifarsi una coppia;
- parenti stretti esclusi: genitore/figlio, fratellastri, adottivi,
  nonno/nipote, genitore acquisito; null/stesso id trattati da parenti
  (fail-closed); **fuzz 5000 grafi familiari: `isCloseRelative` sempre
  simmetrico**;
- nascite: partner reciproco verificato (overload con UUID), stabilità
  coppia, cooldown, tetto figli *della coppia corrente* (figli di una
  relazione precedente non bloccano), tetto popolazione, letti, cibo,
  salute, anziano escluso dalle nascite;
- `addChild` deduplica con tetto anti-bloat, `setParents` cattura i nonni,
  `clearPartner` conserva la memoria del vedovo;
- affinita' clampata ±100, memoria max 24 con sfratto del legame più
  debole, decadimento giornaliero; interessi infantili con tetto e
  cooldown regali; genio deterministico da UUID, tratti in range,
  frequenza ~8% su 5000 nascite simulate, adulto spawnato mai genio;
  cultura con valori sempre in [0,100], cronaca con prime-volte uniche;
  config famiglia/cultura clampate e monotone anche con valori
  malformati/NaN.

Gap statico (non testabile headless): se un partner muore mentre il
sopravvissuto è scaricato o oltre il raggio di scansione del campo (48
blocchi in `die()`), il sopravvissuto conserva `partnerId` verso un morto
per sempre: niente lutto, niente nuova coppia (`dailyFamilyCheck` non
riconcilia un partner introvabile, perché introvabile ≠ morto: potrebbe
essere in viaggio o scaricato). Hook minimo proposto: registro dei deceduti
in `CampRegistry` (set di UUID con tetto) scritto in `die()`; il controllo
giornaliero chiude partner/corteggiamento/genitore-adottivo che puntano a
un deceduto registrato, applicando il lutto. Il corteggiamento stantio
invece si auto-corregge al tick successivo dell'interessato.

### Serializzazione round-trip strutture pure — OK

Round-trip completi e stabili al secondo giro per `NpcEconomyData`,
`BusinessData` (magazzino, dipendenti con arretrati, fornitori, prezzi,
domanda anche senza prezzo), `ShopInventory`, `FamilyData`, `Affinity`,
`CultureProfile`, `CampRegistry` (campi, cultura, imprese, pregen, chunk),
`TradeRegistry`. Lettura difensiva verificata con NBT ostile costruito a
mano: clamp di denaro/reputazione/tratti/età, enum sconosciuti con
fallback, dipendenti/figli/rotte/campi/imprese duplicati deduplicati,
tetti anti-bloat in lettura, smeraldi/air/item sconosciuti scartati dal
magazzino, slot duplicati (vince il primo), pile oltre maxStack clampate,
compatibilità v1 (tag vuoti/parziali, fornitore legacy che migra nella
mappa, chunk forzati 3×3 ricostruiti, compound parziale senza `AgeDays`
che non crea un bebè, `AgeDays` NaN corretto).

## Probe: violazioni note riprodotte (11)

| ID | Violazione | Raggiungibilità / severità |
|---|---|---|
| P-SALARY-1 | Record dipendente duplicato nella stessa impresa → doppio stipendio lo stesso giorno (`wallet=4` invece di 2) | `hire` e load deduplicano; `payDailySalaries` non ricontrolla. Bassa, correzione economica: `Set<UUID>` dei pagati per chiamata |
| P-SALARY-2 | Record in due imprese → pagano entrambe, anche se `employerBusinessId` è l'altra (`wallet=5` invece di 2) | `hire` impedisce il secondo contratto e `CampManager` pulisce i riferimenti stantii lato NPC, ma un record orfano nell'impresa sbagliata paga comunque. Bassa; correzione: in `payDailySalaries` saltare se `data.employerBusinessId != b.id` |
| P-SALARY-3 | Dovuto oltre 100000 (arretrato al tetto + salario) troncato in silenzio | Solo valori fuori scala (load clampa salary ≤ 1000, owed ≤ 100000). Trascurabile |
| P-MONEY-1 | `closeBusiness` con cassa già negativa la lascia negativa | Stato in memoria corrotto (load clampa a 0); il prune la rimuove comunque. Bassa |
| P-MONEY-2 | `npcCustomerBuy` non esclude il proprietario: 10 auto-acquisti → domanda 10, reputazione +1 | In gioco `tickEconomyCustomer` esclude `ownerId`. Bassa; correzione possibile senza cambiare firma: rifiutare se `customerData.ownedBusinessId` è l'impresa |
| P-MEMBER-1 | `recordMeeting(pos, pos)` crea un'auto-rotta che il load scarta | `TradeService` sceglie destinazioni ≠ origine. Bassa; guardia `x.equals(y)` in `recordMeeting` |
| P-MEMBER-2 | `ownedForcedChunks` oltre 64: `add` senza tetto, load tronca a 64 in silenzio | Area attiva reale: pochi chunk. Bassa |
| P-FAMILY-1 | `LifeStage.fromAgeDays(NaN)` = ELDER | `ageDays` NaN corretto in load; funzione pura non difesa. Bassa |
| P-FAMILY-2 | `canCourt` con lo stesso `FamilyData` da entrambi i lati (id diversi) passa | Input incoerente; in gioco `other == this` escluso e id coincidenti. Bassa |
| P-FAMILY-3 | `CultureProfile.driftToward` con step negativo sposta i valori anche al bersaglio | Unico chiamante passa step=2. Bassa; `step = Math.max(0, step)` |
| P-SER-1 | `BusinessData.save` con ruolo dipendente `null` crasha (NPE); idem sector/stage null | Campi pubblici mutabili; `hire`/load garantiscono non-null. Bassa-media perché un NPE in save può colpire il salvataggio del mondo; correzione: nomi enum null-safe in `save` |

Nessuna probe è un bug attivo nel percorso normale di gioco: sono tutte
difese in profondità mancanti su input incoerenti o già filtrati dai
chiamanti. Le due correzioni con miglior rapporto costo/beneficio sono
P-SALARY-1+2 (due guardie in `payDailySalaries`) e P-SER-1 (save null-safe).

## Non testabile senza gioco (e hook minimo)

| Area | Perché | Hook minimo proposto |
|---|---|---|
| Carovana/migrazione/gruppi (`NpcEntity`, `TradeService`) | Entità, mondo, chunk, navigazione veri | Guardie in `startCaravan` + riconciliazione in load NBT (sopra); in alternativa estrarre una macchina a stati pura `TravelState` testabile come `FamilyData` |
| Partner morto lontano/scaricato | Serve distinguere morto da scaricato | Registro deceduti in `CampRegistry` + riconciliazione nel controllo giornaliero (sopra) |
| Coerenza stipendio tra salvataggio entità e registro | Salvataggi Minecraft non atomici | Nessun hook piccolo: accettare/documentare |
| Risorse di campo (`CampResources`) | Scansione/semina blocchi nel mondo vero | Estrarre `scoreFromCounts(Counts)` e il piano di semina come funzioni pure; la scansione resta in gioco |
| Inventario/fame/salute NPC, kit e dotazione iniziale (`ensureEconomyIdentity`) | Stato entità | Estrarre la decisione pura (tratto/dotazione una tantum) in una funzione su `NpcEconomyData` |
| Tick di `CampManager`/`CultureService`, forceload, area attiva | Mondo/server veri | Test in gioco (server headless già presente in `server_test/`) o estrazione delle decisioni giornaliere pure |
| Serializzazione binaria NBT su disco | Stub senza formato binario | Un round-trip con `NbtIo` vero in un test Fabric/gametest, se mai si aggiunge quell'infrastruttura |

## File creati

- `tools/invariants/run_invariants.sh` — compilazione + esecuzione, exit 0/1
- `tools/invariants/README.md` — copertura, probe, limiti
- `tools/invariants/tests/invariants/` — `Harness`, `InvariantMain`,
  `MoneyInvariants`, `SalaryInvariants`, `MembershipInvariants`,
  `FamilyInvariants`, `SerializationInvariants`
- `tools/invariants/stubs/` — 21 stub Minecraft/mod (solo test, mai nel jar)
- `audit_esterna/04_invarianti.md` — questo report

`src/` non toccato.
