# NPC Life — NPC che vivono nel mondo con te

> **Aggiornamento 19/12/2026 sera — memoria spaziale separata** (richiesta Alex 20:08): strade percorse ricordate e riusate a tappe (waypoint/portali cancello-porta), luoghi tipizzati (mining pietra/carbone/ferro, legno, cibo, acqua, deposito/cassa, banco, letto/casa, pericolo, commercio, portale, pecore/lana) in memoria personale NBT `NpcSpatialMemory` + bacheca campo SavedData `SpatialBoard`: uno scopre, i compagni imparano (raccontato vale meno), condivisione serale al falò. Decisioni reali: mining/cassa/banco/letto/cibo/pecore tornano al posto noto prima di cercare a caso; posti vuoti/cambiati indeboliti poi dimenticati; fallimenti e pericoli evitati; incarico campo senza progresso (es. lana senza pecore/ferro) fallisce con memoria negativa e obiettivo successivo. Tetti 48 luoghi/24 rotte personali, 64/32 bacheca, decay solo tempo vissuto, niente catch-up. Dettaglio `MEMORIA_SPAZIALE.md`, test puri `tools/spatial/` (31 controlli). Build/jar/headless: vedi sezione test memoria spaziale in TEST_IN_GIOCO_INSIEME.md.

> **Aggiornamento 19/12/2026 fix giro1** (primo playtest Alex): difesa/schivata, mining vero e cutout erba medicinale corretti; build verde run 131, jar aggiornato, headless+restart puliti. Dettaglio in TEST_IN_GIOCO_INSIEME.md sezione Fix giro 1 e diagnosi fix_giro1/. Da riverificare in gioco da Alex.

> **Aggiornamento 19/12/2026 ~03:11** (sostituisce le sezioni "Stato build" più sotto, rimaste come storia): build verde su GitHub, jar nuovo consegnato in chat (`~/workspace/your_files/npc-life/npc-life-1.0.0.jar`), avvio e riavvio headless dello stesso mondo puliti, nessun errore della mod. Applicata l'analisi esterna filtrata dalla visione di Alex: stato tra mondi azzerato, serializzazione solida, cervello decisionale centrale, memoria esperienze, test automatici. Dettaglio in `ANALISI_ESTERNA_APPLICATA.md`. Manca ancora il playtest in gioco con player vero.

Mod per **Minecraft Java Edition 1.21.1 + Fabric**. Obiettivo: un mondo più vivo.
Viaggiando per il mondo trovi **piccoli accampamenti appena cominciati**: tenda, falò
e 2-4 NPC con nome e mestiere. Da quando li scopri, vivono davvero: routine
giorno/sera/notte, costruzione graduale, crescita del campo, saluti e scambi con te.
Niente trucchi: se i chunk si scaricano la loro vita è in pausa come i villager
vanilla (opzionale: forceload limitato per farli vivere anche lontano).

## Come abbiamo lavorato (4 agent in parallelo)
1. **Ricerca piattaforma** → `research_platform.md` (versione, loader, strumenti)
2. **Architettura AI** → `design_ai.md` (cervello NPC, mappa concettuale, tappe)
3. **Implementazione** → codice Java in `src/` (NPC, campi esplorazione, LOD, migrazioni)
4. **QA e installazione** → `QA_E_INSTALLAZIONE.md` + `verifica_jar.sh`

## Scelta tecnica
Minecraft **1.21.1**, **Fabric Loader 0.16.9**, **Fabric API 0.114.0+1.21.1**, **Java 21**,
mappings Mojang, template ufficiale FabricMC. Perché: versione stabile e documentatissima,
Fabric è il loader più semplice per entità/AI custom. Dettagli in `research_platform.md`.

## Mappa concettuale
```
NPC (nome + mestiere + casa)
 ├─ Bisogni/routine: giorno lavora → sera rientra e accende il fuoco → notte riposa
 ├─ Mestieri: costruttore (opere e casette) · raccoglitore (pianta) ·
 │            mercante (sta al campo, commercia) · esploratore (gira lontano)
 ├─ Società: campo scoperto esplorando → case graduali → villaggio che cresce
 ├─ Vita leggera: LOD lontano + tick ridotti + forceload opzionale con tetto
 │            (niente catch-up tempo passato: vita vera o pausa, come vanilla)
 └─ Player: saluto contestuale · click destro = parla · smeraldo in mano = scambio
```

## Cosa fa la v1 (codice scritto)
- **Accampamenti durante l'esplorazione**: dopo ~160 blocchi di viaggio, possibilità
  di un piccolo campo appena cominciato a 56-88 blocchi da te (solo chunk già caricati,
  min 256 blocchi tra campi). Per test: comando **`/npc camp`**; anche uovo "Abitante" e `/npc spawn`
- Nome italiano e mestiere casuali, nome visibile sopra la testa, stato salvato (NBT)
- Routine: giorno esplora/lavora, sera torna a casa e piazza il falò, notte riposa
- Costruttore: lampioni, panchine, muretti, sentieri e ogni tanto una **casetta 5x5** vera
- Raccoglitore: pianta fiori, alberelli e bacche intorno al campo
- **Player-like**: inventario proprio (18 slot, salvato), fame, mangia dal suo cibo,
  **mina blocchi veri** (cammina, colpisce col tempo di rottura, raccoglie i drop),
  **crafta** assi/bastoni/attrezzi legno→pietra→ferro, fonde ferro grezzo, costruisce
  **consumando materiali raccolti** (casetta = 32 assi), sa aprire le porte
- **Equipaggiamento**: utensili (piccone/ascia/pala), spada, arco craftabile, armatura
  cuoio→ferro **indossata visibilmente**; attrezzi si consumano e vengono rifatti;
  combatte i mob se armato e in salute, altrimenti fugge a casa/luce
- Saluto quando ti avvicini (max ogni 5 minuti, cambia con ora e mestiere); click destro
  senza smeraldo ti dice anche cosa ha in tasca
- Scambio: click destro con **1 smeraldo** → prodotto del mestiere (assi, pane, ferro, bussola), solo se l'NPC ce l'ha davvero in inventario
- **Crescita graduale vera**: opere ogni ~30-60s di lavoro, casetta rara; arrivi di
  viandanti a piedi dal bordo del campo; rare partenze a piedi (mai campo vuoto)
- **Config** `config/npclife.properties`: frequenza campi, distanze, LOD, forceload
  (default OFF, max 1 campo 3x3 chunk), tetto popolazione. Registro campi salvato col mondo

## Cosa fa la v2 (integrata nel codice, da verificare in build/playtest)
Famiglia + economia sono integrate nei file condivisi (`NpcEntity`, `CampManager`,
`CampRegistry`, `NpcLifeConfig`) a partire da `integrazione_famiglia.patch.md` e
`integrazione_economia.patch.md`; le classi vivono in `family/` ed `economy/`.
Compatibile coi mondi v1: chiavi NBT nuove e distinte (`NpcFamily`, `NpcAffinity`,
`Eco*`, `Businesses` nel registro campi), un NPC v1 diventa adulto single con
tratto imprenditoriale e dotazione una tantum, nessuna chiave vecchia rinominata.

- **Famiglia**: età e fasi bebè→bambino→adolescente→adulto (scala visiva
  `Attributes.SCALE` 0.45→1.0, velocità/salute per fase, solo a chunk caricati,
  niente catch-up), affinità (fondatori +30, viandante +10, falò serale,
  vicinanza, decadimento), corteggiamento con cuoricini, coppia con cognome
  comune e casa condivisa, nascita annunciata se ci sono cibo, giacigli/case e
  posto sotto il tetto popolazione, bebè che segue i genitori e riceve cibo,
  lutto/vedovanza, adozione degli orfani presenti. I minori non combattono,
  non minano, non commerciano e non migrano da soli.
- **Interessi infantili e geni creativi**: ogni bambino gioca con un giocattolo
  visibile in mano (redstone, assi, fiore, libro, bussola...) e accumula
  interessi; click destro su un minore = dialogo suo, regalo-giocattolo
  accettato con cuoricini. Da adolescente: apprendistato, oppure — se genio
  creativo (~8%, 4 su 50) — professione nuova scelta dalla passione infantile
  (architetto, ingegnere redstone, inventore, artista, cartografo, alchimista),
  annunciata e sbloccata per il campo. Kit, tratto e dotazione solo da adulto.
- **Economia/business**: portafoglio smeraldi per NPC, bancarella→negozio con
  cassa e magazzino veri (cassa fisica = solo marcatore), prezzi giornalieri
  domanda/offerta, fornitore locale all'ingrosso, 1 dipendente con salario
  (tetto config 3), clienti NPC affamati che comprano pane, trasformazione
  materie prime (grano→pane, tronco→assi, ferro+carbone→lingotto), fallimento
  con chiusura e merci rimesse nel mondo. Click destro sul titolare = scambio
  migliorato (compra a pacchi al prezzo corrente / vendi all'ingrosso / listino);
  scambio v1 rimasto per chi non ha impresa, ma la merce esce dall'inventario
  vero e lo smeraldo finisce nel portafoglio (niente fabbrica infinita).
  Titolari, dipendenti, partner e genitori di minori non migrano.
- **Frequenze**: nessun nuovo loop caldo — famiglia nel think LOD esistente
  (controllo sociale 1×/giorno sfalsato per UUID), economia centrale ogni
  1200 tick solo su campi scoperti e caricati, cliente NPC ~1×/minuto.
- **Config**: stesse `config/npclife.properties`, chiavi famiglia
  (`familyEnabled`, `babyDays`... `geniusChance`) ed economia
  (`economyEnabled`, `maxBusinessesPerCamp`, `baseDailySalary`,
  `startingWalletEmeralds`...) con clamp.

## Cultura leggera (v2+, integrata nel codice)
Da `design_cultura.md`, forma leggera: la cultura nasce dalla storia vera
del campo, nessuna entità/blocco nuovo registrato (vessillo = stendardo
vanilla). Classi in `culture/` (`CultureProfile`, `CultureConfig`,
`CultureService`), profilo persistito nel registro campi (tag `Culture`
per campo; mondi precedenti senza tag = profilo derivato al primo
controllo, downgrade ignora il tag).

- **Tratti derivati, deterministici**: territorio dal bioma (costa,
  montagna, deserto, foresta, pianura, neve, palude), mestiere dominante
  degli adulti (professione del genio pesa doppio), imprese aperte e
  cronaca alimentano 6 valori (ospitalità, lavoro, tradizione,
  innovazione, orgoglio, prudenza) che si muovono piano (max 2/giorno).
  Ricalcolo 1×/giorno per campo, solo a chunk caricati, nel controllo
  raro ogni 1200 tick (sfalsato rispetto all'economia).
- **Colore/vessillo**: colore stabile dalla palette del territorio (seme =
  centro campo); stendardo vanilla piazzato una sola volta accanto al
  falò, solo se sicuro (mobGriefing attivo, falò presente, cella libera,
  suolo solido): se il player lo toglie, non viene ripiazzato.
- **Frasi tipiche**: saluti e proverbi per territorio/mestiere nei saluti
  e nei dialoghi (scelta deterministica per giorno+NPC); il dialogo
  adulto racconta identità, valore dominante, vessillo, piatto tipico e
  un ricordo di cronaca. **Libro in mano + click destro** = "raccontami
  di questo posto": cronaca del campo (libro non consumato).
- **Cronaca/eroi**: eventi veri registrati con giorno — fondazione,
  scoperta, prima coppia, prima nascita, primo genio (mestiere inventato),
  prima impresa, difese riuscite vicino a casa (eroe locale, cooldown
  7 giorni) e feste. Tetto 24 voci/campo, le "prime volte" non si perdono.
- **Feste rare**: ogni `festivalIntervalDays` giorni (default 21) la sera
  nei campi scoperti con almeno 2 residenti: annuncio ai player vicini,
  falò, residenti intorno al fuoco, affinità reciproca
  (`festivalAffinityBonus`, default 6), cibo vero condiviso con chi ha
  fame (solo scorte reali), voce in cronaca. Cooldown persistito.
- **Config**: `cultureEnabled=true`, `festivalsEnabled=true`,
  `festivalIntervalDays=21`, `festivalAffinityBonus=6`,
  `chronicleMaxEntries=24` (con clamp).
- **Rimandato a v3+** (design §8): musica/canti, cucina tipica come item/
  ricette, monumenti/statue, scambio culturale carovane/matrimoni misti,
  valori che influenzano diplomazia/economia, toponimi/cartelli, abiti
  colorati, tabù e tensioni generazionali.

## Cosa manca / tappe
- **v3**: più villaggi collegati, carovane, strade, edifici speciali, reputazione e memoria del player.
- **v3/v4 città, guerre e infezioni** (design pronto, `design_citta_guerre.md` +
  `staging_citta/`): i villaggi crescono fino a città con quartieri, mura, sindaco e
  vessillo, si espandono e i confini si toccano; diplomazia tra città (commercio,
  alleanze, rivalità), guerre limitate con cause vere, ultimatum, trattati e memoria
  storica; guerra civile da fazioni interne (ricchi/poveri, famiglie, imprese);
  infezioni che viaggiano con persone e carovane, con medico, quarantena e impatti
  su popolazione ed economia. Tutto disattivabile in config
  (`warsEnabled`/`civilWarsEnabled`/`infectionsEnabled`), limiti anti-distruzione
  totale e anti-lag espliciti. Player: mediatore, alleato, mercenario, medico.
- **v3/v4 lavori legali e criminalità** (design pronto, `design_criminalita.md` +
  `staging_criminalita/`): la città adulta sblocca guardia, sindaco, medico,
  insegnante, banchiere, giudice, postino; alcuni giovani a rischio scelgono la
  via facile (furti, contrabbando, ricettazione), nascono bande di quartiere e,
  nelle città grandi, mafia con boss, territorio, pizzo, mercato nero e
  corruzione. Legge vera: guardie, indagini, arresti, processo, prigione,
  redenzione. Sobrio, conseguenze vere, niente glorificazione; disattivabile
  (`crimeEnabled`/`gangsEnabled`/`mafiaEnabled`), player derubato solo opt-in.
- **v3/v4 macchinari di città** (design pronto, `design_macchinari.md` +
  `staging_macchinari/`): catalogo chiuso di progetti complessi già pianificati
  per fase (fattorie automatiche, porte, illuminazione, mulini, segherie,
  fornaci industriali, acquedotti, difese, magazzini, trasporti). Gli NPC/geni
  non inventano circuiti liberi: scelgono dal catalogo in base ai bisogni della
  città, raccolgono materiali veri e costruiscono blocco per blocco con
  cantiere/scheletro visibile; funzionamento leggero/astratto a ciclo raro,
  con usura, manutenzione, guasti e riparazioni. Tetti macchine per fase e
  budget globali anti-lag; proprietà città/impresa/famiglia, commissione player.
- **Cervello NPC (la cosa più importante, design pronto, `design_cervello.md` +
  `staging_cervello/`)**: architettura cognitiva completa ma leggera —
  percezione selettiva, memoria episodica/semantica/sociale/spaziale con
  decadimento e consolidamento nel sonno, personalità e valori, emozioni e
  umore, bisogni/drive, HTN + Utility AI, piani giornalieri e progetti di
  vita, apprendimento da esperienza e osservazione, teoria della mente
  leggera, decisioni morali, routine emergenti, dialoghi da stato reale.
  Budget decisioni e LOD cognitivo duri; QA verificabile "sembra vivo".
- **Late-game (tappa dedicata, NON v1)**: portale rovinato trovato nel mondo → riparazione/
  attivazione → spedizione di gruppo nel Nether (preparazione: armatura, cibo, oro per i
  piglin) → materiali Nether (quarzo, blaze, antichi detriti) → **Netherite** per
  armatura/utensili. Architettura predisposta (inventario/equipaggiamento/progressione),
  implementazione in tappa avanzata: vedi `design_player_like.md`.
- Texture/model custom (ora usa aspetto villager vanilla), schermata negozio stile villager,
  conversazioni più ricche.

## ⚠️ Stato build — leggere
Il codice è completo ma il **.jar NON è stato compilato in questa VM**: il daemon Gradle
(provate 9.8.2 e 8.10.2) perde la connessione col client in questo ambiente sandbox
(`Could not receive a message from the daemon`), prima ancora di compilare.
JDK 21 portabile è in `.tools/` e Gradle pure. Su un PC normale la build è:
```
# Java 21 installato, poi nella cartella del progetto:
gradlew.bat build     (Windows)
./gradlew build       (Mac/Linux)
# jar risultante: build/libs/npc-life-1.0.0.jar
```
Quindi: **non esiste ancora un jar da mettere in mods/**. Appena compilato su PC
(o in un ambiente dove Gradle gira), si installa come sotto.

## Installazione (quando il jar esiste)
1. Installa **Java 21** (Adoptium Temurin) e avvia Minecraft **1.21.1** una volta.
2. Installa **Fabric Loader** per 1.21.1 (fabricmc.net/use/installer), profilo Client.
3. Scarica **Fabric API 0.114.0+1.21.1** e mettila in `.minecraft/mods`.
4. Metti anche `npc-life-1.0.0.jar` in `.minecraft/mods`.
5. Avvia col profilo fabric-loader, mondo Creativa, cerca l'uovo "Abitante" o usa `/npc spawn`.
6. Prova: `/time set day` li vedi lavorare, `/time set night` rientrano e riposano.
   Guida completa e checklist: `QA_E_INSTALLAZIONE.md`.

## Decisioni di Alex (18/12/2026)
1. Niente nuove grandi funzioni per ora: stagioni/scuola/religione/titoli/missioni rimandate a futuro, la mod è già ricca. (Cultura leggera poi richiesta e integrata in forma v2+: vedi sezione sopra.)
2. Dialoghi: migliaia di combinazioni generate da stato/memoria veri, niente LLM.
3. Città enormi: single-player facilitato con LOD/tetti; scala piena per server.
4. Costruzioni belle: catalogo ~50 costruzioni diverse pianificate, costruite dagli NPC.
5. Niente multiplayer per ora: solo single-player, si cambierà se serve.
6. Animali e AI vanilla restano uguali: gli NPC si adattano a Minecraft; lo trasformano perché loro sono la cosa nuova.

Aggiornamento giro 2 (2026-12-19): vedi TEST_IN_GIOCO_INSIEME.md sezione
Fix giro 2, design_istinto_sopravvivenza.md, design_modelli_insediamento.md.
Build Actions 140 verde. Jar locale in your_files/npc-life/ e' l'ultimo
(416.787 byte, nightly.link 200, stessa dimensione: non run 136).

## Regola Alex (2026-12-19): il campo si crea il posto
Il campo NON deve dipendere da un posto perfetto gia' esistente: il gioco deve
crearsi il posto adatto — livellare/preparare il terreno, rimuovere gli
ostacoli naturali nel footprint — e piazzare il campo. Solo limiti veri:
costruzioni del giocatore/strutture artificiali, acqua profonda o lava,
pendenza estrema; in quei casi si cerca un candidato vicino, non si rinuncia.
Caso test obbligatorio: superflat senza alberi/acqua/minerali vicini — il
campo spawna comunque (risorse essenziali seminate in modo credibile o kit).
Comando di test anche da console: `/npc camp at <x> <z>`.

## Fix spawn superflat consegnato (2026-12-19 17:26 CET)
Causa esatta: in superflat superficie y=-60, codice trattava surfaceY<0 come
chunk assente. Fix sentinella Integer.MIN_VALUE in CampManager.java (3 punti),
caricato su GitHub commit ae1d6b9 dopo approvazione Alex, build Actions #155
verde (1m32s). Nuovo jar 483.985 byte (md5 4550a25a5c5f2a752f3dcdbf7146cc04)
in your_files/npc-life/. Retest headless: superflat vero /npc camp at 0 0 ->
campo fondato a 0,-60,0 con 3 abitanti, NPC presenti dopo riavvio, exit 0;
mondo normale avvio+riavvio Done, comandi pregen/trade OK, nessun errore mod
(solo Yggdrasil rete ambiente test). Limite noto: /npc camp at lontano da
chunk caricati (es. 200,200 da console) rifiuta con siti provati 0; in gioco
/npc camp vicino al giocatore carica il footprint.

## Giro 3 (2026-12-19 sera, playtest Alex)
Diagnosi 4 agent paralleli in fix_giro3/ (A pathfinding, B interazioni,
C obiettivi/letti/sonno, D QA). Causa madre: nessuno apriva mai cancello
recinto ne' porta capanna; setCanOpenDoors pianifica ma non apre. Mining
fuori recinto sempre irraggiungibile e blacklistato, cassa/banco/letto
dietro porta chiusa, soglie deposito irraggiungibili coi tetti raccolta.
Fix integrati: rotta a tappe via cancello noto (registro campo, backfill
vecchi campi) con apertura/chiusura fisica cancello+porta e anti-blocco;
mining accettato oltre recinto via cancello, ricerca piu' larga; soglie
cassa/kit/cantiere raggiungibili; nucleo obiettivi generale riusabile
(objective/ObjectiveEngine, test tools/objectives) applicato a campo:
letti per tutti, cibo, legno, pietra, utensili, casa - un obiettivo alla
volta per NPC con sotto-incarico, anti-idle; letto assegnato persistente
nel registro (claim, coppia), controllo serale, incarico lana se manca;
sonno posa vanilla con startSleeping (testa sul cuscino), fieno in capanna
come ripiego, sveglia a lato letto; niente colpi senza motivo tra compagni
(danno annullato, scuse, controllo linea in mischia) ma conflitti con
odio/offesa accumulati restano possibili; /npc debug camp.
Build Actions #159 verde, poi commit cancello alla fondazione + conflitti
con motivo. Headless: avvio+riavvio Done exit 0, campo fondato, debug OK,
solo errore Yggdrasil rete test. Da provare in gioco: uscita/rientro
cancello, raccolta+deposito+cantiere in un giorno, posa sonno foto,
letti per tutti entro pochi giorni.

## Timer vitalita' morbido (2026-12-19 sera, scelta Alex)
Implementato: timer 5 giorni vissuti (chunk scaricato = pausa, niente
catch-up), ricarica proporzionale da ActionMetrics (mining/raccolta,
costruzione, deposito/ritiro, craft, esplorazione) + aiuto/commercio +
progressi parziali (movimento verso obiettivo, mining parziale);
mangiare/dormire rallentano; sotto soglia 20% rallenta e cerca
aiuto/lavoro semplice (drop, cassa, compagno, casa, raccolta) anche con
obiettivo assegnato impossibile. Protezioni anti-bug (prova distante:
campo congelato/incarico lana): bambini/teen/anziani/malati/viaggiatori/
pre-scoperta/lavoro lungo pavimento alla soglia; obiettivo bloccato o
lavoro semplice impossibile = decadimento in pausa e riprova; immobile
= protetto come possibile congelamento. Morte solo adulto sano libero,
capace di muoversi, lavoro semplice disponibile, avvisi log/chat/debug,
zero + grazia 0,5 giorni; causa chiara (damage type npclife:vitality),
lutto esistente. NBT, /npc debug camp vitalita=, config vitality*
clampata/disattivabile. Dettaglio VITALITA.md, logica pura
objective/VitalityTimer, test tools/vitality verde.
Commit 58aaedf, build Actions verde, jar 558.361 byte (md5
47be1e4ea390386b87ed971afd2b8a3b) in your_files/npc-life/. Headless
(server_test/vitality_headless.py, log vitality_headless_log.txt): avvio
+ riavvio mondo normale Done exit 0, superflat campo fondato e NPC in
tick, /npc debug camp mostra vitalita=5.0g(100%) banda=OK, chiavi
vitality* scritte in config; unico errore Yggdrasil rete ambiente test.
Da provare in gioco: taratura crediti su qualche giorno e recupero
sotto soglia (vedi TEST_IN_GIOCO_INSIEME.md).

## Prova distante: congelamento post-fondazione risolto (2026-12-19 sera)
Causa esatta: ensureFootprintChunksLoaded usava TicketType.FORCED (stesso
ticket di /forceload vanilla e area attiva setChunkForced) e lo rilasciava
a fine costruzione, cancellando il forceload altrui mentre forcedChunks
restava convinto fosse attivo: campo appena fondato da console congelato
(delta 0, posizioni identiche) fino a riavvio, che riapplica i forced.
Fix (commit ec1acdf): ticket footprint proprio npclife_footprint raggio 2,
tenuto fino a spawn fondatori; campo manuale/at = scoperto subito (area
attiva senza player se config lo permette); applyActiveAreas riasserisce
i ticket FORCED del set persistito (ripara mondi gia' colpiti, idempotente).
Incarico impossibile: timeout senza progresso stock (6000 tick; lana senza
cesoie ne' ferro 2400), memoria negativa campo 12000 tick, obiettivo
successivo (camp_beds -> camp_wood -> camp_food osservato), ricerca pecore
raggio 48. Sonno: timeout percorso 600 tick vicino al posto -> sdraiato
comunque (notte 4/4 SLEEPING, prima 1/4; letti claim 2/2 piazzati).
Mining raggio 48 solo chunk caricati + cava terra superficiale fallback
(commit 79c82d8, locale con vitalita' da ricaricare: build 170 rossa per
race con upload vitalita' 58aaedf, merge in attesa approvazione GitHub).
Prova --strict --no-warmup-restart jar 168: warmup gia' attivi 4/4
craftati 6 piazzati 2 (prima 0/0), delta 24000 tick piazzati +5,
rotti/depositati/craftati delta 0, entity_tick_delta 25008, persistenza
riavvio OK, verdetto PARZIALE (strict exit 1): manca rotti+depositati,
cava terra da verificare col jar merge.

## Giro 5 fondazione (2026-12-21 sera, Alex presente)
Divisioni: A fondazione, B prenotazioni/bacheca, C interazioni/blueprint,
D QA/checklist (fix_giro5/A..D), un integratore, un proprietario per file.
- Merge finale caricato: commit 53803ba (vitalita' + cava terra insieme),
  Actions #171 verde. Poi giro5 commit a2e860e, Actions #172 verde.
- Fasce rigide vere: Commitment puro (53 test) collegato a
  NpcBrainComponent: fascia decide, utility ordina dentro; impegno
  persistito NpcCommitment, orologio vissuto anti catch-up.
- Prenotazioni: ReservationBoard (70 test) collegata a cassa/banco
  (slot esclusivo con scadenza, rilascio a fine routine); letti restano
  claim registry. StandingOrders (34 test): scorte-obiettivo unificate,
  cibo 3 giorni/persona (non piu' 12 fissi).
- Blueprint puro (304 test): work order/claim cella/audit pronti;
  integrazione cantiere graduale esistente NON ancora riscritta su
  blueprint (prossimo passo dichiarato, non fingere finito).
- Invariants riparati e verdi: 228 passate (BrainNbt/BrainCodec/
  SpatialMemory in runner + stub CompoundTag get/getAllKeys).
- Jar finale: artifact Actions #172 esiste (990.627 byte zip) ma
  nightly.link risponde 500 al download in questo giro; jar locale in
  your_files resta 558.361 byte (pre-giro5). NON consegnare come finale
  finche' download+distant proof strict non sono rieseguiti sul jar #172.
- Parcheggiato dichiarato: citta'/guerre/mafia/valuta/Nether tappe
  successive (checklist fix_giro5/D_checklist.md).

## Prova strict jar giro5 + correzione distribuzione (2026-12-22 mattina)
- Jar locale 641.811 byte (stesse sorgenti build #172) in
  your_files/npc-life e server_test/mods. Prima corsa: script prova
  non leggeva i nuovi campi QA (vitalita/banda/memoria) -> parser
  distant_proof.py corretto e verificato sulle righe log (12/12).
- Prova --strict --no-warmup-restart rieseguita: PARZIALE, attivi 4/4,
  sonno 4/4, letti 2/2, delta piazzati +8 craftati +4, rotti 0,
  depositati 0, persistenza OK, nessun errore mod.
- Diagnosi 3 agent paralleli (obiettivi/deposito/scenario): causa
  strutturale = metriche campo identiche -> tutti stesso obiettivo,
  ma un solo esecutore vero per bisogno (gli altri solo dichiarati
  nel QA); ramo cibo senza prede/colture vagava monopolizzando il
  think; deposito a valle (nessun surplus senza raccolta); scenario
  sfavorisce (niente pecore/spawn off, notte meta' prova) ma non
  assolve.
- Correzioni locali NON ancora caricate: reviewObjectiveFocus salta
  obiettivi con incarico gia' assegnato a un compagno (distribuzione
  4 lavori diversi); ramo cibo senza prede/colture ricade nel lavoro
  di ruolo invece di vagare; QA stampa esecutore/ruolo/surplus.
  Build locale Gradle bloccata (daemon si chiude), verifica javac
  manuale: nessun errore nelle righe modificate. Prossimo: upload
  GitHub con Alex presente -> build verde -> jar -> prova strict.

## Leader del campo + bug LOS mining (2026-12-22, richiesta Alex)
Alex: in ogni squadra c'e' un leader, unico lavoro evoluzione villaggio
e sopravvivenza cittadini delegando i lavori. Implementato: LeaderBoard
puro (73 test) elezione per tratti/esperienza/successi con isteresi,
vice e successione automatica (morte/assenza/anziano), assegnazioni
diverse per ruolo/abilita'/vicinanza, riassegnazione falliti con
memoria, ordini brevi in chat solo a cambio incarico, routine
ispezione visibile cassa/letti/cantiere/centro, mangia/dorme/si
difende come tutti, in emergenza o senza altri disponibili lavora
anche lui (campo da 4 non perde il lavoratore quando serve).
Persistenza in CampRegistry tag LeaderBoard + nomi cache; debug
/npc debug camp mostra leader/vice e leader=si/no per NPC.
Upload: correzioni distribuzione f9f9f6f build #174 verde; leader
189daf8 build #175 verde, jar 679.772 byte da artifact.
Prova distante strict --require-leader --with-superflat jar #175:
leader Valentina vice Andrea, 4 incarichi diversi cibo/ferro/legno/
pietra senza duplicati, attivi 3/4, dormienti max 4, persistenza
leader dopo riavvio OK, superflat OK, zero errori mod (solo Yggdrasil
rete test) MA rotti/depositati/piazzati 0, craftati +4: PARZIALE.
Diagnosi (fix_giro6/D): bug LOS in tickMining, inReach sempre falso
(clip al centro del blocco solido mai MISS) -> nessuno colpiva mai;
spiega anche prove precedenti. Fix: hit accettato se primo blocco =
target (come findStandPos) + leader al banco per utensile mancante.
Da riprovare strict dopo fix: attesi rotti>0 e depositati>0.

## Fix mining LOS caricato + prova strict jar #176 (2026-12-22 sera)
Alex presente ha approvato la card: fix LOS caricato commit 60ffb9b,
Actions #176 verde, jar artifact 679.869 byte verificato (LeaderBoard
+ NpcEntity + fabric.mod.json) in your_files/npc-life e server_test/mods.
Prova distante strict --require-leader --with-superflat: leader Sofia
vice Fabio, incarichi cibo/ferro/lana/legno senza duplicati, attivi
4/4, dormienti max 4, persistenza OK, superflat OK, delta rotti +35
craftati +6 MA depositati 0 piazzati 0: PARZIALE. Mining ora rompe
davvero (prima rotti 0); resta deposito in cassa da chiudere:
diagnosi in corso (flusso deposito + scenario), correzione e nuovo
upload richiedono Alex presente per la card.

## Fix deposito preparato LOCALMENTE, non caricato (2026-12-22 sera, Alex assente)
Diagnosi chiusa (2 agent): Fabio inizia il deposito serale ma resta
fuori dalla porta capanna, mai entro 2.8 blocchi dalla cassa, e la
routine rinaviga senza controllo progresso fino a notte; la
prenotazione cassa (capacita' 1, lease 2400 > sera 2000) blocca Sofia
che pure ha surplus; il giorno serale era segnato all'inizio, non al
successo, quindi fallimento invisibile e nessun retry. Banco fuori
capanna OK (craftati +6), problema isolato a routine cassa/ingresso.
Fix pronto solo in locale (2 agent: implementazione + QA sola
lettura, integrazione coordinatore), NESSUN upload/card, jar
consegnato #176 (679.869 byte) intatto in your_files/npc-life:
- Nuovo objective/ChestRoutineRules.java (puro): fail-fast 300 tick
  senza progresso (miglioramento >=0.5 blocchi o cambio fase porta)
  a navigazione finita e non arrivato -> endRoutine libera subito
  la prenotazione nella stessa sera, cooldown 200 solo al fallito;
  raggio 2.8 invariato, mai attraverso il muro; anche "dentro il
  raggio ma fuori capanna" (~2.5 oltre porta chiusa) conta come non
  arrivato, niente trasferimento attraverso porta/muro.
- NpcEntity: tappa porta come cancello (sosta fuori porta (0,-2) ->
  apertura esplicita setDoorOpen -> corridoio (0,-4) -> stand cassa),
  chi e' gia' dentro salta la tappa; giorno serale segnato solo a
  deposito reale >0 in finestra serale (doChestTransfers ritorna i
  depositati); claim cassa/banco solo GRANTED/RENEWED (ogni DENIED_*
  blocca la partenza) e rilascio immediato se startRoutine fallisce;
  stand null = fallimento con rilascio, mai navigare dentro la
  cassa; spinto fuori raggio durante il lavoro = viaggio rifatto.
- QA: tools/chest/ (45 check: confini 299/300, progresso, giorno
  serale, geometria stand/distanza, fasi porta, claim Fabio->Sofia
  stessa sera); runner invariants riparato (mancavano LeaderBoard/
  ReservationBoard/ChestRoutineRules dalla lista sorgenti).
Verifica locale: chest 45 OK, reservations 70+34 OK, leader 73 OK,
invariants 228 OK, spatial 31 OK, blueprint 304 OK, brain 132 OK;
javac JDK21 manuale su tutti i 59 sorgenti src/main/java (classpath
Loom named+AW + remapped + server_test/libraries) exit 0, 183
classi. Gradle locale resta bloccato dal daemon VM (noto, non e'
un errore del codice): compile CI e prova in gioco NON ancora fatte.
Verdetto resta PARZIALE finche' la strict distant proof sul nuovo
jar non mostra depositati>0 (piazzati 0 e' un altro ramo, non
toccato). Limiti noti: tappa porta solo per cassa di layout (0,-5),
altre casse = viaggio diretto + fail-fast; fail-fast richiede
navigazione finita, altrimenti resta il timeout routine 2400.
PROSSIMO PASSO (serve Alex presente): approvare subito la card
GitHub quando viene mostrata -> upload unico (fix deposito + questi
docs STATO_PROGETTO.md/TEST_IN_GIOCO_INSIEME.md gia' aggiornati in
locale) -> build Actions verde -> jar nuovo verificato (dimensione
diversa da 679.869) -> strict proof --require-leader
--with-superflat, atteso depositati>0.

## Fix deposito serale + prova distante PASS (2026-12-22 sera)
Fix deposito caricato su GitHub commit `1d61d8b` (card approvata da Alex presente), Actions **#177 verde**. Jar artifact scaricato e verificato: **683.416 byte**, md5 `6cfd44c9f069f2b31e7cde54fc9aae96`, classi `ChestRoutineRules`/`LeaderBoard`/`NpcEntity` e `fabric.mod.json` presenti; in `your_files/npc-life/npc-life-1.0.0.jar` e `server_test/mods/`. Cambiamenti: fail-fast senza progresso (~300 tick) libera la prenotazione cassa nella stessa sera, giorno serale segnato solo a trasferimento avvenuto, tappa porta capanna (sosta fuori, apertura, corridoio, stand cassa), raggio cassa invariato (niente depositi attraverso il muro).
Prova distante strict `--strict --require-leader --with-superflat` sul jar #177: **VERDETTO PASS** (exit 0). Delta 24.000 tick: **rotti +38, depositati +9, craftati +5, piazzati 0, ritirati 0**; attivi 4/4, dormienti max 4, letti 2/2, leader Matteo vice Elena, incarichi finali cibo/ferro/lana/legno zero duplicati, persistenza dopo riavvio OK, superflat OK, zero errori mod (solo Yggdrasil rete ambiente test). Limite onesto: piazzati resta 0 in questa finestra (costruzione non ancora dimostrata nella prova distante; incarico costruzione duplicato in alcuni snapshot notturni), deposito dimostrato da Elena (+9) ma da riverificare visivamente in gioco da Alex.

## Fix costruzione piazzati=0 preparato LOCALMENTE, non caricato (2026-12-22 notte, Alex assente)
Diagnosi 3 agent paralleli (A assegnazione, B esecuzione builder, C QA/prova),
convergenti e provate su snapshot/log #177 + codice: "costruzione" era un
incarico orfano — esclusa esplicitamente dal registro campNeeds
(NpcEntity reviewObjectiveFocus), mai assegnata dal leader (solo
cibo/lana/legno/pietra/ferro), camp_house priorita' minima 40 emergeva solo
a pomeriggio inoltrato in duplicato dichiarato (Andrea+Elena SLEEPING,
esecutori duplicati zero) e moriva alla riassegnazione mattutina. La posa
vera e' solo la routine di mestiere del costruttore (blocksPlaced in un
solo punto, tickBuildRoutine) e in giro5 fece +8: il cantiere non e'
rotto, e' diventato irraggiungibile dopo distribuzione+leader, che
assegnano al costruttore "legno" tutto il giorno; le 8 assi del kit =
soglia esatta lotto, spendibili al banco/piccole cose (savingForHouse da
16), tronchi depositati in cassa invece che convertiti, ritiro cassa
prima del check cantiere. Non dimostrabile dai log #177 quale micro-evento
ha fatto perdere la prima sessione (mai idle / lotto mai trovato /
dirottamento cassa): chiusa con strumentazione QA, non con ipotesi.
Fix pronto solo in locale, NESSUN upload/card, jar consegnato #177
(683.416 byte, md5 6cfd44c9f069f2b31e7cde54fc9aae96) intatto:
- Nuovo objective/BuildRules.java (puro): soglie 8/4 assi, riserva
  cantiere, bisogno costruzione aperto solo con costruttore presente,
  case sotto tetto e niente emergenza cibo; claim solo costruttore.
- Leader assegna "costruzione" (priorita' 65, sotto legno sopra pietra,
  ruolo costruttore, obiettivo camp_house); reviewObjectiveFocus: solo
  il costruttore dichiara camp_house e il claim entra in campNeeds
  (dedup vero, niente duplicato notturno); reviewCampNeeds include
  costruzione (target 1 casa, progresso timeout = blocchi piazzati, non
  case, altrimenti il timeout ucciderebbe il cantiere a meta' piano);
  tickCampNeed costruzione: banco coi tronchi o legna per se', niente
  deposito totale.
- maybeStartRoutine: check cantiere PRIMA del ritiro cassa; riserva assi
  protetta al banco (bastoni/utensili legno/scudo) e in savingForHouse
  dalla soglia 8; QA npc= aggiunge id breve + assi/tronchi/lotto/fase/
  case/routine (due "Matteo" in #177 rendevano il parser ambiguo).
- distant_proof.py: flag opt-in --require-build, FAIL_BUILD se delta
  piazzati < 4 (sessione vera, non 1 blocco e stallo); semantica PASS
  esistente invariata senza flag.
Verifica locale: build 23 check OK (nuovi, tools/build), chest 45,
leader 73, reservations 70+34, blueprint 304, brain 132, spatial 31,
invariants 228/228 (BuildRules aggiunta al runner); javac JDK21 manuale
su tutti i 60 sorgenti src/main/java (classpath Loom named + remapped +
server_test/libraries) exit 0, 184 classi. Gradle locale bloccato dal
daemon VM (noto). Compile CI, prova distante e gioco NON ancora fatti:
costruzione NON dimostrata finche' la strict proof sul nuovo jar non
mostra piazzati >= 4 tenendo rotti>0 e depositati>0. Limiti noti:
stand/path del cantiere (centro cella, niente fail-fast) non toccati —
non esercitati in #177, da valutare dopo la prima prova con piazzati>0;
Blueprint resta non collegato al cantiere hardcoded.
PROSSIMO PASSO (serve Alex presente): approvare subito la card GitHub
quando viene mostrata -> upload unico (fix costruzione + docs) -> build
Actions verde -> jar nuovo verificato (dimensione diversa da 683.416) ->
strict proof --strict --require-leader --require-build --with-superflat,
attesi piazzati >= 4, rotti>0, depositati>0, zero duplicati diurni.

## Reward/punishment P0-P2 + audit JSON (2026-12-29, locale NON caricato)
Alex autorizza implementazione da RICERCA_REWARD_PUNISHMENT.md, linguaggio
lasciato per ora. Lavoro locale, nessun upload/card, jar #177 intatto;
fix costruzione locale precedente resta anch'esso non caricato.
- P0: bug segno corretto (fallimenti reward negativo, anche forzato in
  ExperienceMemory), preferenze reali lette in decisione con bias clampato
  dentro fascia (mai sopra fasce/bisogni/veti), skill per dominio invece
  di tutto "survival", alpha pavimento 0,035 + trials efficaci decadenti
  anti-fossilizzazione, consolidamento sonno collegato in wakeUp (qualita'
  da durata vissuta, fieno 0,7, una volta per sonno).
- Anti-farm/esplorazione: nuovo brain/RewardRules puro (reward da effetto
  verificato clamp [-1,1], delta netto scorte saturato al target, tetti
  giornalieri per chiave, fallimento informativo quasi non punito, UCB
  mascherato cap 3,5 zero emergenza/notte/rischio, drive con sazieta',
  punizione mai cibo/letto/sicurezza/corporea); ActionMetrics con effetti
  verificati/inversi/netti, VitalityTimer creditForVerified anti loop
  rompi-piazza/chest shuffle/craft spazzatura. Integrazione completa dei
  crediti verificati in NpcEntity resta passo successivo dichiarato:
  oggi i moduli sono pronti/testati e P0/sonno sono collegati.
- JSON: gia' presenti 38 JSON vanilla resources validi; nessun loader
  contenuti custom. Snapshot cultura/nomi/blueprint + validatore in
  tools/content/ (non collegati, fuori dal jar); prossimo passo sicuro
  loader datapack solo cultura con fallback hardcoded, quando Alex decide.
- Test locali verdi: learning P0 62, reward, vitality, brain 132,
  invariants 228/228, content validator OK; compilazione completa javac
  JDK21 su 61 sorgenti exit 0, 199 classi. Gradle/CI/prova distante/gioco
  NON ancora fatti su questo codice.
PROSSIMO PASSO (Alex presente): approvare card GitHub -> upload unico
(costruzione + reward + docs) -> build verde -> jar -> strict proof
--require-leader --require-build --with-superflat.
