# Test in gioco insieme — NPC Life

## Preparazione
- Minecraft Java 1.21.1, Fabric Loader 1.21.1, Fabric API 0.114.0+1.21.1
- `npc-life-1.0.0.jar` in `.minecraft/mods`
- Mondo nuovo, Creativa per il primo giro, trucchi attivi
- Opzionale per misure: mod spark, comandi `/sparkc tps`, `/sparkc health show`

## Giro 1 — Avvio e primo incontro (10 min)
1. Avvio e mondo nuovo senza errori.
2. `/npc camp`: accampamento, falò, tenda, abitanti con nome/mestiere/skin diverse.
3. Avvicinati: saluto? Click destro: dialogo sensato? Tasto tasche/inventario se previsto.
4. Osserva 5 minuti: lavorano, si muovono fluidi, niente scatti/incastri, oggetti in mano giusti.

## Giro 2 — Vita vera (15 min)
5. `/time set night`: rientro al campo, riposo, difesa dai mostri, niente crash.
6. Regala trottola a un bambino se presente; rimedio erboristico a un NPC; libro cronaca; vessillo.
7. Allontanati 1000+ blocchi, aspetta, torna: campo vivo e cambiato gradualmente.
8. Esci e rientra nel mondo: stessi NPC, nomi, famiglie, imprese.

## Giro 3 — Sistemi (quando possibile)
9. Due campi in biomi diversi: gruppo con zaini parte, arriva, scambia, torna.
10. Bancarella/negozio: compra, vendi ciò che manca lì, contratto commerciale.
11. Coppia/bambino/genio: osservare nel tempo, non forzare tutto in un giro.
12. `/npc pregen status`, `/npc trade status`.

## Misure performance
Scenari 2 minuti, annota FPS, MSPT se spark, NPC visibili:
- mondo vuoto; 10 NPC giorno; 30 NPC giorno; notte con mostri; commercio; pregen+esplorazione.

## Cosa riportare a Babble
- Screenshot/video brevi dei momenti strani o belli.
- Errori: screenshot + `latest.log` in `.minecraft/logs`.
- Sensazione: sembrano vivi? Dove sembrano robot/script?
- Rallentamenti: quando, quanti NPC, cosa succedeva.

## Osservazioni primo test Alex (2026-12-19)
- Mod caricata in CurseForge (Minecraft 1.21.1, Fabric Loader 0.20.1, Fabric API auto-installata); comando /npc camp riconosciuto dopo riavvio.
- /tick rate 120: inizialmente sembrava non accelerare gli NPC, poi ha funzionato (notte arrivata in fretta, NPC in protezione).
- Un NPC ucciso da uno scheletro di notte: difesa presente ma insufficiente contro ranged.
- Richiesta Alex: aggiungere schivata (straifing/movimento laterale contro scheletri, uso coperture, fuga verso casa/luce se disarmati).
- Erba medicinale: texture con sfondo nero in gioco. Causa verificata nel codice: manca la registrazione del render layer cutout nel client (texture PNG ha alpha corretta, modello block/cross). Fix: BlockRenderLayerMap.putBlock(..., RenderType.cutout()) in NpcLifeClient. Da verificare anche altre texture con trasparenza.
- Saluti e dialoghi funzionano (osservato da Alex).
- Difesa da aumentare in generale, non solo schivata.
- Raccolta/mining debole: NPC faticano a rompere blocchi (legno/minerali). Costruttore visto fermo in un buco dove voleva minare, senza distruggere niente: possibile target irraggiungibile, pathfinding bloccato o condizione di mining mai soddisfatta. Da indagare con log/strumentazione: scelta target, raggiungibilità, utensile in mano, tempo di rottura.
- Accampamento iniziale deplorevole (Alex): 3-4 pezzi di legno sparsi e lana, non sembra un accampamento e non difende nessuno. Richiesta: struttura iniziale fatta meglio, abitabile e difendibile (recinto/palizzata leggera, riparo vero, luce, cassa, letti), pur restando "appena iniziato" e costruibile con materiali veri.
- Campi trovati spesso con 1 solo NPC: mortalità notturna troppo alta rispetto ad arrivi/nascite.

## Fix giro 1 (2026-12-19, dopo primo playtest)
Cause vere trovate (diagnosi parallele in fix_giro1/01_difesa.md, 02_mining.md, 03_client_qa.md):
- Difesa: interruttore binario, provocava lui lo scontro in linea retta contro scheletri anche di passaggio; "armato" = solo arma già in mano (spada in inventario invisibile, raccoglitore/esploratore disarmati da kit); fuga = centro campo al falò in campo aperto; mangiare prima di difendersi; nessun aiuto reciproco.
- Mining: tronco residuo sospeso dy>=4 riselezionato all'infinito senza blacklist (il costruttore fermo nel buco); velocità rottura ignorava utensile/tempo reale (più lento di mani nude sul legno); nessuna verifica stand/LOS/path, navigazione al centro del blocco solido; watchdog muto se path finito; nessuna crepa visiva.
- Erba medicinale: mancava render layer cutout nel client.
Fix applicati: equipaggia miglior arma da inventario + spada di legno nel kit per tutti gli adulti; niente inseguimento di mostri di passaggio (solo chi bersaglia me/alleato, creeper, o perimetro campo con LOS); riparo scelto con LOS/luce/distanza invece del centro campo; strafe riflesso anti-arciere (inversione dopo rilascio freccia) + scudo craftabile/usato in offhand; allarme ai compagni; hurt() reagisce subito; combattimento prima del cibo; isteresi ritirata.
Mining: candidati ordinati, stand+LOS+path check (max 3), blacklist fallimenti 5 min (colonna per log), velocità utensile vera (MiningRules, tempi vanilla) + crepe visive, abbandono dopo 5s fermo fuori portata, catena di taglio stesso albero, pietra con lato esposto, anti-griefing rafforzato (niente stripped/travi orizzontali, niente vicini artificiali per stone).
Client: BlockRenderLayerMap cutout per erba medicinale.
Verifiche: MiningRules 11 controlli OK, brain 132 OK, trade 166 OK; GitHub Actions run 131 verde (commit 0ef1a1b); jar nuovo 405.050 byte in your_files/npc-life/; avvio headless + restart puliti (solo errore Yggdrasil ambiente test, non mod), log server_test/fix_giro1_headless_log.txt.
Da riverificare in gioco (Alex): 1) erba medicinale senza rettangolo nero; 2) notte con scheletro: NPC non lo provoca se passa, se spara strafano/scudo/riparo, nessuno fermo al falò; 3) costruttore taglia albero in catena e non resta fermo sotto tronco sospeso; 4) tempi rottura legno/pietra come player con utensile; 5) compagni accorrono se uno è attaccato.
Rischi residui: scudo mob da confermare visivamente; strafe da tarare; arco non ancora usato in combattimento; casa con porta/guardia notturna rimandati; pilastro uscita buco non implementato (blacklist+abbandono coprono il sintomo).

## Fix giro 2 (2026-12-19)
Campo difendibile (recinto, capanna con porta/letti, falò con anello sicurezza),
4-6 fondatori, niente pozza seminata, fuoco/anti-stuck con apprendimento
reward/punishment, istinto sopravvivenza (5 zombie+spada legno=fuga),
commercio interno, cassa comune usata, doni giocatore, terraforming,
costruzione solo con scopo, testi brevi. Build 140 verde; headless pulito
sul jar run 136. Riverifica: campo nuovo, notte in capanna, testi brevi,
nessuno nel falò, doni vicino al falò raccolti.

## Playtest Alex 2026-12-19 (secondo giro) — tetto galleggiante e NPC in acqua
Osservazioni riportate da Alex (foto):
- Campo nuovo con "tetto bianco" galleggiante: mancano muri, letti e recinto.
- Esploratore e mercante bloccati in acqua: oscillano/tornano verso terra
  senza proseguire né uscire davvero.

Diagnosi QA sola lettura (nessun codice modificato in questo giro):
- Tetto: `placeIfAir` (CampManager.java:2094-2097) accetta solo aria vera
  (`isAir()`), non blocchi sostituibili. `groundY` (1438-1440) usa
  MOTION_BLOCKING_NO_LEAVES: erba bassa/alta, felci, fiori, arbusti e
  piantine non contano come ostacolo, quindi la quota terra punta alla loro
  cella e muri (1471), letti (1543/1549) e recinto (1512-1516) vengono
  saltati in silenzio; lana bianca a y+1 (1472-1475) e lastre tetto a y+2
  (1477-1480) trovano aria e restano sospese. In più `groundY` è ricalcolato
  DOPO aver piazzato le assi: se il muro riesce, la lana finisce a y0+2 e la
  lastra perimetrale a y0+5 (interno y0+2). E `placeAtGround` (1443-1447)
  salta le colonne con dislivello >3 dal centro, mentre lana/tetto/letti/
  porta/lanterne non hanno quel controllo: su pendenza restano solo loro.
- Acqua: nessuna navigazione da nuoto (solo GroundPathNavigation con porte,
  NpcEntity.java:237-240; FloatGoal a priorità 0, riga 270, tiene a galla
  senza spinta orizzontale; malus WATER 8 / WATER_BORDER 4, righe 246-247).
  `tickHazardSafety` (1047-1051) ogni 20 tick rimanda chi è in acqua verso
  `homeSpot` (casa, alle spalle), mentre il think (~10-19 tick vicino al
  player) rimette la meta di lavoro/viaggio (carovana 470-507, wander
  mercante/esploratore 1317-1325 senza controllo fluidi sulla meta):
  tiro alla fune, path ricalcolato in alternanza, nessun progresso.
  Il watchdog anti-stuck (987-1012) non rompe il loop: richiede
  `now-lastNavIssueTick>=40`, ma le mete alternate aggiornano quel timer
  di continuo; e quando scatta si limita a fermare/pausare, senza waypoint
  di uscita sulla riva né blacklist della meta in acqua.

Checklist retest per Alex (dopo il fix, mondo nuovo o `/npc camp` in zona nuova):
- [ ] Campo in pianura con erba alta/fiori: recinto completo r=7 con
      cancello a sud, muri assi+lana senza vuoti, tetto piatto appoggiato
      sui muri (niente lastre/lana sospese), 2 letti interi, porta, cassa,
      lanterne sui pali (non galleggianti). Foto dall'alto e di lato.
- [ ] Campo su pendenza dolce e vicino a un albero: o campo completo o
      sito rifiutato; mai mezzo recinto/tetto senza muri.
- [ ] Acqua bassa (1 blocco): NPC attraversa a guado senza oscillare.
- [ ] Fiume/lago profondo tra campo e meta: esploratore e mercante (o
      gruppo carovana) attraversano a nuoto fino all'altra sponda, oppure
      rinunciano e tornano a casa una volta sola; mai avanti-indietro
      in acqua per più di ~10 secondi. Video breve se si incastrano.
- [ ] NPC caduto in pozza/lago vicino a casa: esce sulla riva da solo
      entro pochi secondi e riprende il lavoro.
- [ ] Notte nel campo nuovo: NPC dentro la capanna/recinto, nessuno
      fermo sul falò; mattina: escono dal cancello.

## Fix spawn campo (2026-12-19 14:41, Alex: /npc camp non spawna nessuno)
Cause: (1) candidati solo 56-88 dal player + distanza minima 256 dai campi
esistenti = rifiuto matematico vicino a un campo; (2) si provava a costruire
UN solo sito (soglia risorse >=10) e il tutto-o-niente rifiutava per una sola
foglia/tronco/pozza/gradino nel footprint; (3) centro con erba alta/fiori o
sotto chioma scartato dal pre-filtro.
Fix (commit b44f564, Actions run 146 verde, jar 482.578 byte, headless
avvio+riavvio puliti, log server_test/campfix_headless_log.txt):
- /npc camp manuale: 144 candidati a anelli 24-128 blocchi, separazione campi
  24 (naturale/pregen restano 256), prova fino a 20 siti ordinati per risorse,
  messaggio con coordinate/distanza/abitanti o motivi conteggiati.
- Preparazione terreno (richiesta Alex): rimuove nel footprint erba, fiori,
  neve, foglie, tronchi naturali, canna/bambu'/cactus; livella rilievi naturali
  (anche roccia non preziosa), riempie buche e acqua bassa (<=3) con terra,
  recinto livellato verso il vicino. Mai artificiali/block entity/minerali/
  lava/coltivazioni: quei siti si scartano, non si distruggono.
- Fondatori: persistenza esplicita, addFreshEntity verificato e conteggiato.
Retest Alex: sostituisci jar, riavvia, /npc camp anche vicino al campo
esistente e in zona con alberi/erba alta: deve fondare e dirti coordinate;
vai li' e verifica campo completo + 4-6 abitanti. Se fallisce, il messaggio
in chat dice i motivi: mandami quello.

## Retest spawn campo (2026-12-19)
Nuovo jar run #155 con fix superflat: sostituisci il jar in mods, riavvia,
prova /npc camp in mondo normale e in superflat. Atteso: campo fondato anche
in superflat (verificato headless a 0,-60,0, NPC persistenti dopo riavvio).
Se fallisce, annota il messaggio esatto in chat e il bioma/terreno.

## Retest giro 3 (2026-12-19 sera)
Sostituisci jar, riavvia, /npc camp nuovo. In ordine:
1. Giorno: NPC escono dal cancello (lo aprono e richiudono), tagliano/
   minano fuori, rientrano. Nessuno oscillare contro fence.
2. Sera: rientro prima del buio, deposito in cassa comune (aprila e
   controlla contenuto), cancello/porta chiusi la notte.
3. Notte: foto posa sonno - sdraiati sul letto, testa sul cuscino, niente
   testa nel muro; chi non ha letto su fieno in capanna, non a terra fuori.
4. Mattina: si alzano a lato letto, escono dal cancello, lavoro riprende;
   cantiere casa parte/avanza entro 1-2 giorni, banco usato.
5. /npc debug camp: obiettivo/incarico/letto di ciascuno.
6. Combattimento con zombie: niente colpi tra compagni, scuse se errore.
Se qualcosa si blocca: foto + cosa faceva + ora di gioco.

## Retest memoria spaziale (2026-12-19 sera)
Sostituisci jar, riavvia (mondo esistente va bene: memoria nuova vuota,
si riempie vivendo; nessun reset). Osserva un giorno di gioco:
1. Giorno: dopo il primo taglio/mining, gli NPC tornano verso lo stesso
   bosco/affioramento invece di cercare ogni volta a caso; escono e
   rientrano dal cancello lungo la stessa strada.
2. Cassa/banco/letto: vanno diretti al deposito/banco/letto noto.
3. Sera al falò: possibile frase "Mi hanno raccontato dove trovare
   legna buona" (condivisione posti tra compagni).
4. `/npc debug camp`: per campo `bacheca[luoghi:.. rotte:.. mining:..]`,
   per NPC `memoria[...]` e contatori `luoghi=/ritorni=/rotte=` crescenti.
5. Se tagli tu tutto un bosco usato da loro: dopo 1-2 visite a vuoto
   smettono di tornarci e cercano altrove.
6. Lana/letti: se non ci sono pecore o ferro per le cesoie, l'incarico
   lana non resta fermo tutto il giorno: dopo pochi minuti l'NPC dice
   che non si trova adesso e passa ad altro lavoro/obiettivo; se trova
   pecore, il posto viene ricordato (debug: `animal:1` in bacheca).
Se qualcosa si blocca: foto + `/npc debug camp` + ora di gioco.

## Retest timer vitalita' (2026-12-19 sera)
Sostituisci jar, riavvia, campo normale:
1. `/npc debug camp`: ogni NPC mostra `vitalita=X.Xg(N%) banda=...`;
   chi lavora resta alto/cresce, nessuno scende sotto soglia lavorando.
2. Lascia un adulto sano senza lavoro possibile per piu' giorni vissuti
   (o abbassa vitalityDays in config per provare): sotto soglia rallenta
   e cerca drop/cassa/compagno/casa o raccolta semplice; avvisi in log.
3. Bambini/anziani/malati/viaggiatori e NPC bloccati da un obiettivo
   impossibile: debug mostra `protetto`/`bloccato-pausa`, mai morte.
4. Config: vitalityEnabled=false spegne tutto; vitalityDeathEnabled=false
   si ferma alla soglia. Riavvio mondo: vitalita' persistita in debug.
Se qualcuno muore da timer senza essere stato davvero fermo giorni:
foto + `/npc debug camp` + log, e' un bug da fixare subito.

## Retest prova distante (2026-12-19 sera)
Campo nuovo con /npc camp (anche lontano, con forceload): gli NPC devono
muoversi/lavorare subito, senza riavvio. Se mancano pecore/ferro, dopo
pochi minuti l'obiettivo in /npc debug camp deve cambiare (non restare
camp_beds/lana tutto il giorno) e devono fare altro lavoro (legno/cava
terra/deposito in cassa). Notte: tutti sdraiati (letto o giaciglio),
nessuno in piedi in capanna tutta la notte.

## Retest giro 5 (quando jar #172 scaricato)
Sostituisci jar, riavvia, /npc camp nuovo:
1. Giorno: uscita cancello, raccolta fuori, niente avanti-indietro;
   due NPC non vanno insieme alla stessa cassa/banco.
2. Sera: deposito in cassa (controlla contenuto), rientro, porta chiusa.
3. Notte: foto sonno sdraiati testa sul cuscino, letto a testa.
4. /npc debug camp mattina/sera: contatori salgono, vitalita' alta,
   memoria/bacheca si riempiono.
5. Cibo campo: scorta obiettivo cresce con popolazione (3 giorni/testa).

## Retest leader (jar dopo fix LOS, 2026-12-22)
Sostituisci jar in mods, riavvia, /npc camp nuovo. Atteso: un NPC
annuncia "Guidero' io il campo, X e' il mio vice"; il leader gira a
ispezionare cassa/letti/cantiere e da' ordini brevi ("Marco, tu:
legno, poi tutto in cassa."); gli altri partono con lavori diversi;
il leader non raccoglie di routine, ma se manca cibo o nessuno puo'
lavora anche lui. Sera: rientro e deposito; notte sonno letti.
Controlla /npc debug camp: leader=<nome> vice=<nome>, leader=si su
uno solo, incarichi diversi, contatori rotti/depositati che salgono.
Se il leader muore/parte: il vice subentra e lo annuncia.

## Retest jar #176 fix mining (2026-12-22 sera)
Jar 679.869 byte build #176: raccolta ora vera (prova distante
rotti +35 in un giorno, prima 0), leader Sofia/Fabio vice, incarichi
diversi, sonno 4/4, persistenza e superflat OK. Deposito cassa ancora
0 nella prova: routine cassa avviata e mai completata blocca gli
altri con prenotazione esclusiva nella finestra serale; correzione
prossimo upload con Alex presente. In gioco: /npc camp, osserva
raccolta fuori cancello e sera rientro; deposito da riverificare
dopo fix deposito.

## Retest fix deposito (jar #177, 683.416 byte)
Sostituisci `npc-life-1.0.0.jar` in `mods`, riavvia Minecraft, campo nuovo con `/npc camp`. Da osservare: leader annuncia/delega lavori diversi; giorno raccolta fuori dal cancello (contatori rotti salgono in `/npc debug camp`); sera rientro e deposito in cassa — apri la cassa e controlla che il contenuto cresca, nessuno deve restare bloccato fuori dalla porta capanna tutta la sera; se uno si blocca, la cassa si libera e un compagno parte; notte sonno sdraiati, letti assegnati. Prova distante strict già PASS (rotti +38, depositati +9, craftati +5, attivi 4/4, dormienti max 4, persistenza e superflat OK); piazzati/costruzione resta il numero da dimostrare in gioco.

## Retest fix costruzione (jar dopo upload, atteso piazzati>0)
Fix preparato in locale il 2026-12-22 notte, NON ancora caricato: il jar
#177 (683.416 byte) resta quello consegnato e in lui la costruzione puo'
restare ferma (piazzati 0 in prova distante). Dopo upload con Alex
presente, build verde e nuovo jar: sostituisci in mods, riavvia, campo
nuovo con /npc camp. Da osservare: il leader assegna anche la
costruzione al costruttore ("tu: costruzione" o simile) mentre gli altri
raccolgono; il costruttore sceglie un lotto fuori dal recinto e piazza i
primi blocchi del pavimento casa il primo giorno (contatore piazzati in
/npc debug camp sale, riga QA con assi/lotto/fase); nessuno dichiara
costruzione in due; sera deposito in cassa e notte sonno come nel jar
#177 (rotti/depositati non devono sparire). Se piazzati resta 0: mandami
/npc debug camp diurno (assi/tronchi/lotto/fase del costruttore dicono
dove si ferma la catena).
