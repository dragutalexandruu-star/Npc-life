# Scope D — Checklist richieste, prova distante/superflat, test puri

Data verifica: 2026-12-21. Fonti lette: `STATO_PROGETTO.md`,
`TEST_IN_GIOCO_INSIEME.md`, `STRUTTURA_INTELLIGENZA.md`,
`RICERCA_GENERALE.md`, `server_test/distant_proof.py`,
`server_test/superflat_test.py`, inventario `tools/`.
Nessuna modifica a `src/`, nessun push, nessun server lungo avviato in
questo scope. JDK locale usato: `.tools/jdk-21.0.13.1+2` (Temurin 21).

Legenda stato:
- **[codice/prova interna]** dichiarato implementato e/o con prova headless
  o test puro; NON equivale a "funziona in gioco".
- **[da riverificare Alex]** serve playtest vero, foto/video/debug.
- **[in corso/fondazione]** accettato, struttura in costruzione a fasi.
- **[parcheggiato]** tappa successiva esplicita: non deve bloccare né
  essere spacciato per presente nel jar attuale.
- **[vincolo]** regola permanente di design, non una feature da spuntare.

---

## 1. Richieste accettate — nucleo attuale (campo che vive davvero)

### 1.1 Mondo, campi, scoperta
- [x] Minecraft Java 1.21.1 + Fabric, single-player per ora. [codice/prova interna]
- [x] Campi piccoli appena cominciati trovati viaggiando; vita graduale
  vera solo a chunk caricati/area attiva limitata. [vincolo]
- [x] Niente catch-up statistico/elapsed-time, niente teletrasporto a
  orario, niente avanzamento lontano finto: lontano = pausa come vanilla,
  salvo area attiva/forceload limitato configurato. [vincolo]
- [x] Il campo si crea il posto: livella/prepara terreno, rimuove ostacoli
  naturali nel footprint; limiti veri solo costruzioni giocatore/strutture
  artificiali, acqua profonda/lava, pendenza estrema → candidato vicino.
  [codice/prova interna; da riverificare Alex su pendii/alberi/erba alta]
- [x] Superflat senza alberi/acqua/minerali: campo spawna comunque
  (fix sentinella `surfaceY<0`, build #155; headless a 0,-60,0).
  [codice/prova interna; da riverificare Alex]
- [x] `/npc camp`, `/npc camp at <x> <z>` anche da console, uovo Abitante,
  `/npc spawn`, `/npc debug camp`, `/npc pregen status`, `/npc trade status`.
  [codice/prova interna]
- [ ] Pregen ~30 campi entro budget scelto dall'utente (fino a ~1 h),
  hardware-aware/autolimitante, senza crash prima dell'ingresso:
  accettato come direzione; nei documenti letti risulta sistema/config
  pregen presente, ma NON risulta provato a scala 30 campi/budget pieno.
  Non dichiararlo chiuso senza prova dedicata. [in corso/fondazione]
- [x] Campo iniziale difendibile e abitabile pur "appena iniziato":
  recinto+ cancello, capanna con porta/letti, falò con anello sicurezza,
  cassa, banco, luce, 4-6 fondatori. [codice/prova interna; da riverificare
  Alex: niente tetto/lana galleggianti, niente mezzo campo su pendenza]

### 1.2 Fondazione anti-confusione (priorità assoluta prima di nuove feature)
- [x] Obiettivi come principio generale: sopravvivenza/crescita campo →
  cibo, materiali, letto assegnato a ciascuno, casa, difesa; un obiettivo
  alla volta per NPC con sotto-incarico, anti-idle.
  (`objective/ObjectiveEngine`, test `tools/objectives`) [codice/prova interna]
- [ ] Struttura completa `STRUTTURA_INTELLIGENZA.md` in 8 fasi: fasce di
  priorità rigide + utility SOLO dentro la fascia, impegno/isteresi, un
  solo proprietario degli attuatori/movimento, esiti tipizzati
  SUCCESS/FAILED_*/INTERRUPTED, watchdog progresso+recovery finita+cooldown,
  prenotazioni (task/oggetti/letto/banco/slot cassa/cella/passaggio),
  task board + standing orders (deficit→lavori→chiusura verificata),
  HTN-lite, portali semantici, componentizzazione graduale, apprendimento
  limitato, flight recorder. [in corso/fondazione — NON tutto chiuso:
  documenti descrivono fasi e pezzi integrati, non la struttura intera
  verificata in gioco]
- [x] Cancello recinto e porta capanna aperti/chiusi fisicamente, rotta a
  tappe via cancello noto (registro campo + backfill), anti-blocco.
  Causa madre giro 3: nessuno li apriva. [codice/prova interna;
  da riverificare Alex: uscita/rientro senza oscillare contro fence]
- [ ] Pathfinding "molto migliore" in senso pieno: evaluator
  porte/cancelli, `canReach`, stand-cell multiple, costi fuoco/acqua,
  token passaggi stretti, nuoto verso riva senza tiro alla fune,
  anti-stuck che rompe il loop. Pezzi presenti (mining stand/LOS/path,
  blacklist, acqua test puri), prova in gioco completa mancante.
  [in corso/fondazione; da riverificare Alex]
- [x] Mining/raccolta veri e visibili: cammina, colpisce con tempo di
  rottura/utensile vanilla, crepe visive, raccoglie drop, catena stesso
  albero, blacklist target irraggiungibili, abbandono dopo stallo.
  [codice/prova interna; da riverificare Alex]
- [x] Cassa/banco usati visibilmente, soglie deposito/kit/cantiere
  raggiungibili, costruzione consumando materiali veri.
  [codice/prova interna; da riverificare Alex: apri cassa e controlla]
- [x] Letto assegnato persistente per persona (claim, coppia), controllo
  serale, incarico lana se manca, fieno in capanna come ripiego.
  [codice/prova interna; da riverificare Alex]
- [x] Sonno posa vanilla `startSleeping`, testa sul cuscino, sveglia a lato
  letto; timeout percorso vicino al posto → sdraiato comunque.
  [codice/prova interna; da riverificare Alex con foto]
- [x] Niente colpi senza motivo tra compagni (danno annullato, scuse,
  controllo linea in mischia); conflitti con motivo restano possibili
  (antipatia/offesa/furto/rivalità/guerre interne). Mai blanket-ban.
  (`social/ConflictRules`, test `tools/conflict`) [codice/prova interna]
- [x] Incarico impossibile non blocca la giornata: timeout senza progresso
  (lana senza cesoie/ferro più corto), memoria negativa campo, obiettivo
  successivo; ricerca pecore raggio ampio. [codice/prova interna]
- [x] Memoria spaziale separata: strade percorse ricordate/riusate a tappe
  (waypoint/portali cancello-porta), luoghi tipizzati (mining
  pietra/carbone/ferro, legno, cibo, acqua, deposito/cassa, banco,
  letto/casa, pericolo, commercio, portale, pecore/lana), memoria personale
  NBT + bacheca campo; uno scopre, compagni imparano (raccontato vale
  meno), condivisione serale; posti vuoti indeboliti/dimenticati; tetti
  48/24 personali, 64/32 bacheca; decay solo tempo vissuto.
  [codice/prova interna, 31 controlli puri; da riverificare Alex]
- [x] Timer vitalità morbido scelto da Alex: 5 giorni vissuti, ricarica da
  azioni completate/progressi parziali, mangiare/dormire rallentano, sotto
  20% rallenta e cerca aiuto/lavoro semplice, protezioni anti-bug
  (bambini/teen/anziani/malati/viaggiatori/pre-scoperta/lavoro lungo/
  obiettivo bloccato/immobile), morte solo adulto sano libero capace con
  lavoro semplice disponibile, avvisi, grazia 0,5 giorni, causa chiara,
  config disattivabile. [codice/prova interna; taratura da riverificare]
- [x] Difesa: equipaggia miglior arma, spada legno kit adulti, niente
  inseguimento mostri di passaggio, riparo con LOS/luce, strafe
  anti-arciere, scudo, allarme compagni, isteresi ritirata, istinto
  sopravvivenza (es. 5 zombie + spada legno = fuga).
  [codice/prova interna; da riverificare Alex, scudo visivo da confermare]
- [x] Acqua/fuoco: anti-stuck e apprendimento reward/punishment limitato;
  logica pura acqua/barche testata. [codice/prova interna; nuoto in gioco
  da riverificare]

### 1.3 NPC player-like, società, economia leggera, cultura leggera
- [x] Nome/mestiere/skin uniche, inventario proprio salvato, fame, mangia
  cibo vero, crafta legno→pietra→ferro, fonde, equipaggiamento/armatura
  visibili, attrezzi si consumano e vengono rifatti. [codice/prova interna]
- [x] Famiglia: età bebè→adulto, affinità, corteggiamento, coppia/casa
  condivisa, nascita con cibo/letti/tetto, lutto/vedovanza, adozione;
  minori non combattono/minano/commerciano/migrano da soli.
  [codice/prova interna; osservazione lunga in gioco mancante]
- [x] Interessi infantili da gioco visibile; geni creativi ~4 su 50 (~8%)
  con professione nuova dalla passione (architetto, ingegnere redstone,
  inventore, artista, cartografo, alchimista). [codice/prova interna]
- [x] Economia/business in smeraldi: portafoglio, bancarella→negozio,
  prezzi domanda/offerta, fornitore, dipendente con salario, clienti NPC,
  trasformazione materie prime, fallimento con merci rimesse nel mondo;
  merce sempre da inventario vero, niente fabbrica infinita.
  [codice/prova interna] — Attenzione: questa NON è ancora la "valuta
  propria" parcheggiata (§2).
- [x] Commercio tra biomi con gruppi zaino (niente grandi carovane ora),
  contratti, `/npc trade status`. [codice/prova interna; arrivo/scambio/
  ritorno da osservare in gioco]
- [x] Cultura leggera v2+: tratti derivati da bioma/mestiere/imprese/
  cronaca, vessillo vanilla una volta, frasi tipiche, libro cronaca,
  eroi/feste rare con cibo vero. [codice/prova interna]
- [x] Dialoghi combinatoriali da stato/memoria veri, migliaia di
  combinazioni, niente LLM esterno/free AI. Saluti contestuali, click
  destro, scambio con smeraldo solo se merce vera presente.
  [codice/prova interna; qualità percepita da Alex]
- [x] Costruzioni pianificate in catalogo (opere, casette, poi ~50
  costruzioni diverse direzione accettata), costruite gradualmente con
  materiali veri; direzione ricerca: ~18-22 template parametrici × palette
  bioma × colore culturale = catalogo 50. [in corso/fondazione per scala]
- [x] Grafica/AI vanilla, item vanilla salvo speciali necessari (es. erba
  medicinale con cutout), skin NPC uniche. [vincolo/codice]
- [x] Performance senza ridurre complessità: LOD/tick ridotti, tetti,
  scheduler a budget come direzione; errori all'avvio/ingresso mondo
  devono essere zero. [vincolo; misure spark/MSPT in gioco mancanti]

### 1.4 Prove che restano obbligatorie prima di dire "funziona"
- [ ] Playtest Alex jar finale: cancello/porta, raccolta+deposito+cantiere
  in un giorno, cassa aperta e controllata, banco usato, posa sonno foto,
  letti per tutti entro pochi giorni, mattina uscita e ripresa lavoro.
- [ ] Prova distante strict PASS pieno col jar finale (§3): oggi PARZIALE.
- [ ] Superflat + mondo normale avvio/riavvio puliti col jar finale.
- [ ] Notte con scheletro/zombie: strafe/scudo/riparo, compagni accorrono,
  niente colpi tra compagni, nessuno fermo sul falò.
- [ ] Acqua: guado, fiume profondo (nuoto o rinuncia una volta sola),
  uscita da pozza entro pochi secondi.
- [ ] Memoria spaziale/vitalità taratura su più giorni vissuti.
- [ ] Performance: scenari 2 min (vuoto, 10 NPC, 30 NPC, notte mostri,
  commercio, pregen+esplorazione) FPS/MSPT.

---

## 2. Parcheggiato — tappe successive esplicite (non nel jar attuale)

Ordine logico dai documenti: prima fondamenta campo, poi scala
villaggio/città; economia/cultura/guerre solo sopra logistica solida.
Design/staging pronti NON significa implementato.

- [ ] **Città enormi / v3-v4 città**: villaggi collegati, quartieri, mura,
  sindaco, vessillo, espansione/confini che si toccano, edifici speciali,
  strade, reputazione/memoria del player, carovane grandi.
  Ridefinita dalla ricerca: nucleo denso + quartieri + satelliti in rete
  15-40 abitanti, non raggio gigante sparso. Single-player facilitato con
  LOD/tetti; scala piena per server in futuro. (`design_citta_guerre.md`,
  `staging_citta/`)
- [ ] **Guerre/diplomazia/infezioni**: commercio/alleanze/rivalità tra
  città, guerre limitate con cause vere/ultimatum/trattati/memoria,
  guerra civile da fazioni, infezioni con medico/quarantena; tutto
  disattivabile (`warsEnabled`/`civilWarsEnabled`/`infectionsEnabled` nel
  design), anti-distruzione totale/anti-lag; player mediatore/alleato/
  mercenario/medico.
- [ ] **Criminalità/mafia e lavori legali cittadini**: guardia, sindaco,
  medico, insegnante, banchiere, giudice, postino; furti/contrabbando/
  ricettazione, bande di quartiere, mafia con boss/territorio/pizzo/
  mercato nero/corruzione; guardie/indagini/arresti/processo/prigione/
  redenzione; sobrio, niente glorificazione, disattivabile, player
  derubato solo opt-in. (`design_criminalita.md`, `staging_criminalita/`)
- [ ] **Valuta propria**: oggi portafoglio/prezzi in smeraldi vanilla.
  Moneta/cultura economica propria, prezzi con causa nominabile a scala,
  audit conservazione/anti-exploit completo = tappa successiva sopra
  logistica solida. Non confondere con economia smeraldi già presente.
- [ ] **Nether / Netherite late-game**: portale rovinato → riparazione →
  spedizione di gruppo preparata (armatura/cibo/oro piglin) → quarzo/
  blaze/antichi detriti → Netherite. Architettura predisposta soltanto.
- [ ] **Macchinari di città**: catalogo chiuso progetti pianificati
  (fattorie automatiche, porte, mulini, segherie, fornaci industriali,
  acquedotti, difese, magazzini, trasporti), cantiere blocco per blocco,
  usura/manutenzione/guasti. Niente circuiti liberi inventati dagli NPC.
  (`design_macchinari.md`, `staging_macchinari/`)
- [ ] **Cervello completo a scala**: percezione selettiva piena, memoria
  episodica/semantica/sociale completa con consolidamento sonno,
  personalità/valori/emozioni, piani giornalieri/progetti di vita,
  apprendimento da osservazione, teoria della mente leggera, decisioni
  morali. Pezzi presenti; forma completa = fasi successive.
  (`design_cervello.md`, `staging_cervello/`)
- [ ] Cultura v3+: musica/canti, cucina tipica item/ricette, monumenti,
  scambio culturale, valori→diplomazia/economia, toponimi/cartelli, abiti
  colorati, tabù/tensioni generazionali.
- [ ] Texture/model custom oltre skin, schermata negozio stile villager,
  conversazioni più ricche (oltre combinatoriale attuale).
- [ ] Multiplayer/server scala piena: ora solo single-player.
- [ ] Stagioni/scuola/religione/titoli/missioni: rimandate per decisione
  Alex 18/12 ("niente nuove grandi funzioni per ora"). Ricerca consiglia
  al massimo stagioni comportamentali leggere più avanti, mai visive ora;
  niente religioni nominate.
- [ ] Decisioni aperte da ricerca (non feature): licenza prima di
  pubblicare (CC0 attuale), morte naturale anziani ON/OFF, track range,
  stagioni comportamentali, pubblicazione/disclosure AI (Modrinth rischio).

### Respinto / da non fare (vincoli permanenti)
- LLM esterno/free AI per dialoghi o decisioni; GOAP libero su tutta la
  vita; Behavior Tree gigante come cervello; utility senza fasce/impegno;
  apprendimento libero/Q-learning sul controllo/reward su proxy; navmesh
  voxel completa; ECS pieno; contract-net formale; reservation
  spazio-tempo completa; onniscienza; catch-up statistico;
  `setCanWalkOverFences(true)`; semplificare il nucleo intelligenza per
  performance; aggiungere città/guerre/crimine sopra base che si blocca
  su una porta.

---

## 3. Verifica `server_test/distant_proof.py` e superflat

### 3.1 Cosa misura distant_proof (526 righe, sintassi Python OK)
Scenario headless SENZA giocatore: mondo usa-e-getta
`world_distant_proof` (cancellato a ogni run salvo `--keep-world`),
campo fondato da console lontano dallo spawn (default target 128,128,
alternative fino a +192), chunk tenuti caricati da keepalive, tempo
avanzato a tick reali con `tick sprint`, contatori azioni letti prima/dopo
via `execute positioned <centro> run npc debug camp` (aggira limite 64
blocchi da console). Config di test forzata e poi ripristinata
(`server.properties` + `config/npclife.properties`, backup anche in
errore): seed `npc-life-distant-proof`, easy/creative, online-mode false,
simulation/view distance 4, `hardwarePreset=manuale`, `pregenCamps=0`,
`arrivalChance=0`, fondatori fissi 4, `activeAreaOnlyWithPlayers=false`,
spawn naturale/campi OFF (niente viandanti che falsano i numeri).
Gamerule: mob spawning e meteo OFF, `time set 1000`.
Keepalive `auto`: prova `npc debug keepalive <x> <z> <tick>`; se il jar
non lo ha, fallback vanilla `forceload add` ±32 blocchi (rimosso a fine
prova). Modi: `command|forceload|none` (`none` = controllo negativo,
atteso delta zero).
Snapshot: post-fondazione, warmup (default 30 s a tick normale),
baseline, dopo ogni fetta (default 4×6000 = 24000 tick = 1 giorno),
dopo riavvio. Ogni snapshot parsa righe `QA audit` + `QA npc=`:
popolazione, posa (STANDING/SLEEPING), tick entità, azioni aggregate
`rotti/piazzati/depositati/ritirati/craftati` (+ luoghi/ritorni/rotte
letti ma non nel verdetto), attivi = NPC con somma azioni > 0.
Misura anche: fondatori/centro reale, `entity_tick_delta` (distingue
"non tickano" da "tickano ma non agiscono"), errori mod fase 1
(esclusi errori ambiente noti Yggdrasil/SSL/Broken pipe), exit code
server, persistenza dopo riavvio (contatori non regrediscono).
Output: `distant_proof_log.txt` + `distant_proof_result.json`
(superflat-only: file `*_superflat_*` separati).

### 3.2 Soglie strict e verdetto (esatte, dal codice)
- **PASS pieno** solo se TUTTE: delta `rotti > 0` E delta
  `depositati > 0` E delta `piazzati + craftati > 0` E
  `attivi >= max(1, pop-1)` (con 4 NPC: almeno 3 attivi).
  Nota: "attivi" è cumulativo dall'inizio, non solo nella finestra delta.
- **PARZIALE** se totale delta > 0 ma PASS pieno non raggiunto.
- **FAIL_ZERO_AZIONI** se totale delta = 0.
- Exit code: PASS → 0; PARZIALE → 0 senza `--strict`, **1 con
  `--strict`**; FAIL/errore → 1. Quindi per l'integratore `--strict` è
  l'unico gate onesto: senza, un PARZIALE passa come successo.
- Il verdetto NON include: persistenza riavvio, errori mod, exit server,
  sonno 4/4, letti, vitalità, memoria spaziale, superflat (salvo
  `--with-superflat` riportato a parte). Vanno letti nel JSON/log a mano:
  un PASS strict con `persistenza_ok=false` o errori mod resterebbe PASS.
- Baseline presa DOPO warmup (e dopo eventuale warmup-restart): azioni
  del warmup non contano nel delta. Con `--no-warmup-restart` si sonda il
  campo appena fondato senza riavvio (il difetto congelamento ticket
  FORCED corretto in ec1acdf va provato così; il default con riavvio lo
  maschera).

Ultimo risultato presente in repo (jar 168/vitalità, NON jar finale):
`--strict --no-warmup-restart`, 24000 tick, centro 128,67,208, 4/4
attivi, sonno 4/4 a notte, `entity_tick_delta=25008`, persistenza OK,
errori mod 0, exit 0/0, delta `piazzati +5`, **`rotti 0, depositati 0,
craftati 0` nel delta** → **PARZIALE, strict exit 1**. Manca dimostrare
rotti+depositati; cava terra fallback (79c82d8) non era nel jar verde.
Questo è il buco che il jar finale deve chiudere, non un dettaglio.

### 3.3 Superflat (`superflat_test.py`, 53 righe)
Mondo `world_superflat` cancellato a ogni run, generatore flat vero
(bedrock+2 terra+erba, plains, superficie y=-60), due avvii headless:
1) `/npc camp at 0 0`, verifica `NPC_PRESENTI`, poi `/npc camp at 200 200`
   (noto: lontano da chunk caricati rifiuta, siti provati 0 — è atteso,
   non è un criterio di successo); 2) riavvio e `NPC_PRESENTI_DOPO_RIAVVIO`.
Ripristina `server.properties` da `.bak` in `finally`.
Criterio in `distant_proof.run_superflat`: log contiene `NPC_PRESENTI` +
`NPC_PRESENTI_DOPO_RIAVVIO` + `Accampamento fondato`. Ultimo esito
presente: PASS (`distant_proof_superflat_result.json`).
Limiti: NON misura azioni/rotti/depositati/sonno/letti in superflat,
NON verifica risorse seminate/kit né crescita: prova solo fondazione +
persistenza NPC. Non sostituisce la prova distante in mondo normale.

### 3.4 Come deve eseguirlo l'integratore col jar finale
```bash
cd ~/workspace/minecraft_npc_mod/server_test
# 1) mettere il jar FINALE in mods/npc-life-1.0.0.jar (verificare mtime/size nel log)
# 2) prova completa strict, campo appena fondato senza riavvio-sonda:
python3 distant_proof.py --strict --no-warmup-restart
# 3) regressione superflat separata:
python3 distant_proof.py --superflat-only
# opzionali: --ticks 6000 (sonda corta), --with-superflat,
# --keepalive none (controllo negativo), --keep-world (ispezione)
```
Atteso per chiudere: exit 0, `verdict=PASS`, delta rotti>0 e
depositati>0 e piazzati+craftati>0, attivi ≥3/4, più controllo manuale
JSON: `persistenza_ok=true`, `mod_errors_fase1=[]`, exit fase1/riavvio 0,
sonno notturno negli snapshot intermedi, superflat PASS.
Durata: sprint 24000 tick osservato ~11 s/fetta da 6000 nel run presente,
ma avvio/riavvii server dominano (timeout avvio 420 s, fondazione fino a
300 s/target, sprint timeout default 1200 s): pianificare minuti, non
secondi. In questo scope NON è stato avviato (istruzione esplicita).

### 3.5 Rischi / trappole dello script
- **Jar sbagliato in `mods/`**: lo script registra mtime/size ma non
  verifica hash/versione: l'integratore deve confermare che sia il jar
  finale (oggi in `mods/` c'è jar 558.361 byte del 19/12 19:40 + backup
  vitality; la cava terra/merge finale non risultano inclusi).
- **PARZIALE senza `--strict` = exit 0**: rischio falso verde in CI/manuale.
- **Verdetto cieco** a persistenza/errori/sonno/letti/vitalità/spaziale
  (vedi §3.2): leggere JSON intero, non solo exit code.
- **Baseline dopo warmup**: se gli NPC fanno tutto nel warmup e poi si
  fermano, delta può essere basso pur con campo vivo all'inizio; viceversa
  attivi cumulativi possono mascherare inattività nella finestra.
  Controllare snapshot per fetta, non solo finale.
- **Target dipendente dal seed/terreno**: 128,128 era acqua profonda;
  lo script prova 6 target distanti. Un PASS su target fortunato non prova
  ogni bioma; un FAIL fondazione va letto nei motivi, non ritentato alla
  cieca cambiando seed finché passa.
- **Forceload vanilla ≠ area attiva mod**: fallback tiene chunk caricati
  ma non prova che il campo scoperto lavori lontano in gioco reale con
  config default (`activeAreaOnlyWithPlayers=true`). Prova il tick/action
  loop, non l'esperienza giocatore lontano.
- **Config forzata diversa dal default giocatore** (spawn OFF, 4 fissi,
  easy, mob OFF): niente difesa/mortalità/arrivi nella misura.
- **Ripristino file**: backup in memoria; kill -9/VM morta a metà può
  lasciare `server.properties`/config di test e mondo proof. Superflat
  usa `.bak` su disco: se esiste già un `.bak` residuo viene sovrascritto.
- **Parsing fragile**: dipende da formato righe `QA npc=/QA audit` e
  messaggio italiano `Accampamento fondato a ... con N abitanti`: se il
  jar finale cambia testi/debug, lo script può dare FAIL/ERRORE senza che
  la mod sia rotta (o snapshot vuoti). Verificare prima `debug_camp`
  a mano sul jar finale.
- **Timeout generosi** (avvio 420 s, stop 180 s, superflat 900 s in
  subprocess): un run appeso blocca a lungo; non lanciarne due in parallelo
  nella stessa `server_test/` (stessi file/mondi/log, collisione certa).
- Errori ambiente noti filtrati (Yggdrasil ecc.): un vero errore con
  quelle stringhe verrebbe nascosto; controllare log grezzo se dubbi.

---

## 4. Inventario test puri `tools/` ed esiti (eseguiti 2026-12-21)

Tutti rapidi (secondi), solo JDK locale, nessuna dipendenza
Minecraft/Gradle salvo stub invariants. Non-test in `tools/`:
`generate_item_textures.py`, `npc_skin_preview.py`, `item_textures.b64`
(generatori/anteprime, non eseguiti: non sono test).

| Test | Runner | Copertura | Esito |
|---|---|---|---|
| `tools/brain/BrainTestMain.java` (829 righe) | `run_brain_tests.sh` | DecisionEngine fasce/utility/impegno/backoff, ExperienceMemory tetti/decay, serializzazione primitiva | **PASS 132 controlli, exit 0** |
| `tools/trade/TradeTestMain.java` | `run_trade_tests.sh` | BiomeSpecialty/TradePricing/TradeOpportunity, esempio taiga↔plains | **PASS 166 controlli, exit 0** |
| `tools/water/WaterNavigationTestMain.java` | `run_water_tests.sh` | larghezza attraversamento, decisione nuoto/barca, memoria | **PASS 44 controlli, exit 0** |
| `tools/spatial/SpatialMemoryTest.java` | `run_spatial_tests.sh` | luoghi tipizzati/fusione, ritorno noto, invalidazione, rotte portale, condivisione bacheca, decay, tetti, serializzazione sporca | **PASS 31 controlli, exit 0** |
| `tools/invariants/` (5 suite: Money, Salary, Membership, Family, Serialization + stub) | `run_invariants.sh` | conservazione denaro/merci, salari idempotenti, registri/tetti, famiglia/genio/cultura range, round-trip NBT/clamp | **FAIL compilazione, exit 1** (vedi sotto) |
| `tools/conflict/ConflictRulesTest.java` (11 assert) | nessuno script | motivo rissa, soglie brawl/stop/letale | **PASS con `-ea`, exit 0** |
| `tools/objectives/ObjectiveEngineTest.java` (3 assert) | nessuno script | focus letti→lana, casa, completo | **PASS con `-ea`, exit 0** |
| `tools/vitality/TestVitalityTimer.java` (~28 check) | nessuno script (comando in header) | timer morbido, protezioni, soglia/morte/grazia | **PASS, exit 0** |
| `tools/fix_giro1/TestBaseKnowledge.java` | nessuno script | upgrade utensili, costi, conoscenza bambino | **PASS 6 controlli, exit 0** |
| `tools/fix_giro1/TestCombatPolicy.java` | nessuno script | fight/flee/shelter/protect, esempio 5 zombie Alex, minore mai combatte | **PASS 10 controlli, exit 0** |
| `tools/fix_giro1/TestMiningRules.java` | nessuno script | tempi rottura vanilla, cap, abbandono stallo | **PASS 11 controlli, exit 0** |
| `tools/priorita/TestPriorityScale.java` | nessuno script | ordine scala/isteresi (in parte tautologico: confronta letterali), conoscenza cibo/cotture/soglie caccia | **PASS, exit 0** |

Comandi usati per i senza-script (compilazione in tmp, `-ea` obbligatorio
per conflict/objectives perché usano `assert` Java: senza `-ea`
passerebbero a vuoto — verificato exit 0 anche senza, quindi mai
lanciarli senza `-ea`):
```bash
JDK=.tools/jdk-21.0.13.1+2
$JDK/bin/javac -d /tmp/out src/main/java/it/alex/npclife/social/ConflictRules.java tools/conflict/ConflictRulesTest.java
$JDK/bin/java -ea -cp /tmp/out ConflictRulesTest
# analoghi: objective/ObjectiveEngine, objective/VitalityTimer,
# brain/BaseKnowledge, brain/CombatPolicy, MiningRules
```

### 4.1 Invariants rotto — causa esatta e fix per integratore (tools/, non src/)
`run_invariants.sh` non compila più dopo la memoria spaziale: la lista
classi reali non include `BrainNbt.java`, `brain/BrainCodec.java`,
`brain/SpatialMemory.java`, ma `CampRegistry.java:458,509-511` li usa
(`SpatialBoard`) → 8 errori `cannot find symbol`, exit 1.
Prova manuale aggiungendo quelle 3 classi: restano 4 errori perché lo
stub `tools/invariants/stubs/net/minecraft/nbt/CompoundTag.java` non ha
`get(String)` e `getAllKeys()` usati da `BrainNbt.java:42,61-62,82`.
Fix minimo (fuori scope D, per integratore): aggiungere le 3 classi alla
lista in `run_invariants.sh` + `get`/`getAllKeys` allo stub CompoundTag
con semantica vanilla, poi rieseguire: atteso exit 0 con eventuali righe
`PROBE P-...` note; `PROBE-CHANGED` = probe chiusa, aggiornare report.
Finché non è verde, NON dichiarare invarianti economia/famiglia/
serializzazione verificati sul codice attuale: l'ultimo verde è
precedente alla memoria spaziale.

### 4.2 Buchi di copertura test puri
- Nessun runner unico: 7 test senza script si perdono facilmente; serve
  un `run_all_pure_tests.sh` con `-ea` e exit aggregato (proposta).
- Test puri NON coprono: NpcEntity/CampManager veri, pathfinding nel
  mondo, porte/cancelli fisici, cassa/banco/letto visibili, chunk/
  forceload, salvataggio disco/crash, client/render (cutout, ArmPose,
  posa sonno), performance MSPT. Quelli restano headless + playtest.
- `TestPriorityScale` verifica l'ordine scala con confronti tra letterali
  (`4 < 6`): non prova che il decisore vero rispetti le fasce; la prova
  vera è in brain (132) + comportamento in gioco.
- Nessun test puro per: ConflictRules escalation completa/grievanceId,
  standing orders/task board a scala, pregen budget, demografia lunga.
  Coerente con fasi future, da non inventare ora.

---

## 5. Sintesi per integratore
1. Jar finale in `server_test/mods/` verificato per hash/size, poi
   `distant_proof.py --strict --no-warmup-restart` + `--superflat-only`;
   PASS strict richiede rotti>0 E depositati>0 (oggi entrambi 0 nel delta:
   è IL criterio da chiudere, con cava terra/merge inclusi).
2. Leggere JSON intero (persistenza/errori/sonno), non solo exit code.
3. Fix `tools/invariants` (lista classi + stub CompoundTag) e rieseguire;
   gli altri 11 test puri sono verdi (conflict/objectives solo con `-ea`).
4. Città/guerre/mafia/valuta propria/Nether/macchinari restano tappe
   successive: non annunciarli, non farli bloccare la fondazione.
5. Chiusura vera = playtest Alex su cancello/raccolta/deposito/cantiere/
   sonno/letti + strict PASS. Test puri verdi da soli non bastano.
