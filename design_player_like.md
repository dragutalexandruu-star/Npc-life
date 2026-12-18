# NPC Life — Design "player-like": NPC con le capacità di un player normale

> Documento di design, non codice. Descrive l'obiettivo chiesto da Alex e, separatamente,
> che cosa esiste davvero oggi in `src/` (v1 attuale), che cosa va costruito nella v2
> (nucleo player-like) e che cosa resta alla v3 (avanzato). Nessuna capacità è dichiarata
> presente se nel codice attuale non c'è un percorso che la esegue davvero.

## 1. Obiettivo e principio fondamentale

Ogni NPC deve poter fare, con le **stesse regole materiali di un player in sopravvivenza**:

- minare blocchi veri, con attrezzo giusto, tempo di rottura e drop veri;
- raccogliere oggetti a terra e tenerli in un inventario proprio;
- craftare oggetti consumando ingredienti, al banco da lavoro quando serve;
- piazzare blocchi **solo con materiali raccolti/craftati** che ha in inventario;
- mangiare cibo vero per fame e salute;
- combattere e difendersi, oppure fuggire, in base a equipaggiamento e personalità;
- usare porte, letti, fornaci e banchi da lavoro veri presenti nel mondo;
- indossare armatura e tenere in mano armi/utensili, visibili agli altri;
- avere **bisogno** di armatura, armi e utensili migliori, e progredire
  cuoio → ferro → diamante (armatura) e legno → pietra → ferro → diamante (utensili/armi);
- riparare o sostituire l'equipaggiamento consumato, prima che si rompa;
- cercare riparo e luce di notte, dormire in un letto se c'è.

**Regola d'oro (anti-finto):** niente nasce dal nulla. Ogni blocco piazzato consuma un
oggetto, ogni oggetto craftato consuma ingredienti, ogni drop viene dal blocco rotto,
ogni riparazione consuma materiale, il cibo mangiato sparisce dall'inventario.
Le uniche eccezioni ammesse sono quelle dichiarate e limitate: il kit iniziale allo spawn
(come un player che "inizia" la partita) e la dotazione minima dell'accampamento appena
fondato (falò, tenda, cassa, banco: è il punto di partenza della storia, non produzione).
Tutto il resto deve essere guadagnato nel mondo. Se una cosa non è ancora implementata,
l'NPC non la simula: semplicemente non la fa.

L'NPC **non** è un `ServerPlayer` finto: resta un `PathfinderMob` con inventario,
equipaggiamento e cervello propri. Un fake-player porterebbe problemi di permessi,
chunk loading, respawn, statistiche e compatibilità con altre mod; il mob con le stesse
regole materiali dà lo stesso risultato visibile con molta meno fragilità.

## 2. Stato reale della v1 attuale (audit di `src/`)

Letto il codice attuale (`NpcEntity`, `CampManager`, `CampRegistry`, `NpcLifeConfig`,
`NpcLifeMod`, `NpcLifeClient`). Questo è ciò che esiste davvero oggi.

### 2.1 Già reale e funzionante (a livello di codice scritto)

| Capacità | Stato nel codice |
|---|---|
| Entità NPC | `PathfinderMob`, 20 HP, velocità 0.32, follow range 48, persistente, nome italiano + mestiere (costruttore/raccoglitore/mercante/esploratore), casa = centro campo. Nome, mestiere, casa, costruzioni fatte e migrazione salvati in NBT. |
| Accampamenti | Generati esplorando (56–88 blocchi dal player, solo chunk caricati, min 256 tra campi), 2–4 NPC, falò/tenda/banco/cassa/lanterna piazzati solo su aria libera. Registro campi salvato col mondo, scoperta, forceload opzionale con tetto (default OFF, max 3). |
| Routine | Giorno: vagabondaggio per mestiere intorno a casa. Sera: rientro + falò. Notte: torna a casa e resta fermo con particelle. Saluto contestuale (max ogni 5 min), scambio con smeraldo, arrivi di viandanti a piedi, rare partenze a piedi. |
| Costruzione "scenica" | Costruttore piazza lampioni/panchine/muretti/sentieri e ogni tanto una casetta 5×5 completa; raccoglitore pianta fiori/alberelli/bacche. **Ma:** istantanea, senza materiali, senza raggiungere il punto, senza consumare nulla (vedi 2.3). |
| Porte (navigazione) | `GroundPathNavigation` con `setCanOpenDoors(true)` / `setCanPassDoors(true)` e malus 0 sulle porte di legno chiuse: il pathfinding sa passare dalle porte. |
| LOD / performance | Pensiero ogni ~10 tick vicino al player, ~100 tick oltre 64 blocchi (configurabile), con jitter; lontano niente vagabondaggio continuo, solo lavoro graduale al campo; niente catch-up: chunk scaricati = vita in pausa, come i villager vanilla. |
| Kit iniziale | Allo spawn: utensile di legno del mestiere in mano principale (visibile come slot equipaggiamento) + 3 pane e 8 assi di quercia in inventario. |
| Inventario (scheletro) | `SimpleContainer` da 18 slot con helper `addToInventory` / `countItem` / `consumeItem` / conteggio tronchi. Esiste il contenitore e l'aritmetica; **non** è usato da nessuna azione di gioco. |
| Rendering | Modello umanoide (layer player) con texture villager vanilla, nome sopra la testa. Nessun layer armatura/oggetto-in-mano dichiarato esplicitamente nel renderer: da verificare/aggiungere per l'equipaggiamento visibile completo. |

### 2.2 Scheletro presente ma non funzionante (campi dichiarati, mai usati)

In `NpcEntity` esistono già, come preparazione, ma **nessun codice li legge o li aggiorna**:

- `foodLevel = 16` (fame 0–20): non scende mai, non si mangia mai, non influisce su nulla.
- `mineTarget`, `mineProgress`: nessun mining, nessun blocco viene rotto da un NPC.
- `nextActionTick`, `nextCraftTick`, `nextCombatScanTick`: nessun sistema di azioni,
  crafting o combattimento li usa.
- Import inutilizzati (`Monster`, `ItemEntity`, `BlockTags`): segnali dell'intenzione,
  non di una funzione.
- `consumeItem` / `consumeAnyLog` / `countLogs`: mai chiamati da azioni reali.

Inoltre **inventario, fame e `kitGiven` non sono salvati in NBT**: al ricaricamento del
mondo l'inventario custom si perde (l'equipaggiamento vanilla negli slot segue invece le
regole dei mob). E alla morte dell'NPC il contenuto dell'inventario custom non viene
droppato: sparirebbe. Entrambe le cose vanno corrette prima di dare valore agli oggetti.

### 2.3 Non presente, o presente ma "finto" (da correggere nella v2)

- **Mining:** assente. Nessun NPC rompe blocchi.
- **Raccolta:** assente. `canPickUpLoot` non è attivo, nessuna ricerca di `ItemEntity`.
- **Crafting:** assente. Il banco da lavoro al campo/casa è scenografia, mai usato.
- **Costruzione con materiali:** finta. Blocchi piazzati dal nulla, istantaneamente
  (la casetta appare intera in un tick), anche senza che l'NPC sia vicino o guardi lì.
  La casetta ha un varco-porta ma **nessun blocco porta**.
- **Mangiare/fame:** assente (vedi 2.2). Il pane del kit non viene mai consumato.
- **Combattimento/difesa/fuga:** assenti. Nessun goal di attacco, nessun attributo
  `ATTACK_DAMAGE` esplicito, nessuna scansione mostri, nessuna fuga. Di notte l'NPC
  sta fermo a casa anche se un mob lo attacca.
- **Armatura/equipaggiamento progressivo:** assenti. Solo l'utensile iniziale in mano;
  nessuno slot armatura viene mai riempito, scelto o sostituito; nessuna durabilità
  viene consumata perché nessuno strumento viene usato.
- **Letti/fornaci/casse:** mai usati. Di notte l'NPC "riposa" in piedi con particelle;
  non dorme in un letto, non cuoce, non deposita/ritira oggetti dalla cassa del campo.
- **Scambio col player:** crea la merce dal nulla (assi/pane/ferro/bussola) in cambio
  dello smeraldo; lo smeraldo non entra nell'inventario dell'NPC. Da correggere:
  vendere solo ciò che ha davvero, incassare davvero.
- **Personalità:** assente. Solo il mestiere differenzia i comportamenti.
- **Progressione:** assente. Nessun NPC migliora mai i propri attrezzi.

Conclusione onesta: la v1 attuale è "accampamenti vivi con routine", **non** ancora
"NPC player-like". Il design sotto è il lavoro per arrivarci, diviso in v2 e v3.

## 3. Architettura delle azioni

### 3.1 Cervello: bisogni → obiettivo → azione a stati

Tre livelli, tutti lato server, tutti con budget di tick (sezione 7):

1. **Bisogni (utility):** ogni "pensiero" (intervallo LOD, con jitter) l'NPC valuta i
   bisogni (sezione 6) e sceglie l'obiettivo più urgente, pesato da personalità e
   mestiere. Le emergenze (attacco in corso, salute bassa, fame a zero, notte senza
   riparo) interrompono l'obiettivo corrente.
2. **Pianificazione leggera:** l'obiettivo diventa una piccola coda di azioni con
   prerequisiti espliciti. Esempio: "voglio un piccone di pietra" →
   `Mine(cobblestone ×3)` → `Collect` → `Craft(piccone di pietra, banco)` → `Equip`.
   Se manca un prerequisito (niente banco, niente bastoncini), la coda si espande
   (crafta bastoncini, piazza un banco) o l'obiettivo viene rimandato con un motivo
   registrato ("bloccato: niente legno raggiungibile"), non ritentato a vuoto ogni tick.
3. **Azione a stati (state machine):** ogni azione ha lo stesso contratto:
   `precondizioni → prenota bersaglio → vai (pathfinding) → esegui nel tempo →
   completa / fallisci con motivo`. Timeout su ogni fase, cooldown dopo un fallimento,
   rilascio della prenotazione sempre (anche a interruzione/morte). Le azioni in corso
   avanzano con un tick leggero proprio (progresso mining, tempo di cottura attesa,
   durata pasto), separato dal pensiero decisionale più raro.

**Memoria (blackboard) per NPC:** casa, letto rivendicato, cassa di riferimento,
stazioni note (banco, fornace, falò) con posizione e "ultima verifica", risorse note
(alberi, affioramenti di pietra/minerale, acqua) con scadenza, bersagli prenotati.
**Prenotazioni condivise nel campo:** due NPC non minano lo stesso tronco, non dormono
nello stesso letto, non usano lo stesso slot di fornace; la prenotazione scade se
l'NPC si allontana o viene interrotto.

Il `GoalSelector` vanilla resta solo per i riflessi base (galleggiare, guardare il
player, guardarsi intorno); le azioni player-like vivono nel cervello sopra, perché
hanno prerequisiti, materiali e durata — cose che i goal vanilla non modellano.

### 3.2 Le azioni

**Mine (minare).** Bersaglio solo da whitelist di blocchi naturali consentiti
(sezione 8.1) e raggiungibile a piedi, entro il raggio di lavoro da casa.
L'NPC: sceglie l'attrezzo giusto dall'inventario e lo equipaggia in mano (visibile);
si posiziona a portata (≤ ~4 blocchi, linea di vista); guarda il blocco e lo colpisce
con animazione di swing, suono e particelle; il progresso usa la formula vanilla
(velocità attrezzo su quel blocco, durezza, penalità se attrezzo inadeguato: diviso
30 se può raccogliere il drop, diviso 100 altrimenti — e in quel caso di norma non
mina affatto, perché distruggere senza drop è spreco/griefing); mostra le crepe di
rottura agli altri player; alla fine rompe il blocco con drop vero
(`destroyBlock` con drop), consuma durabilità dell'attrezzo, poi passa a Collect.
Regole di sicurezza: mai il blocco sotto i propri piedi o sotto una struttura, mai
bedrock/contenitori/blocchi piazzati da player, attenzione a sabbia/ghiaia che cade,
acqua/lava adiacenti, vuoto sotto il bersaglio. Per gli alberi: taglia il tronco dal
basso, lascia cadere le foglie, ripianta un alberello se ne ha uno.

**Collect (raccogliere).** Scansione limitata di `ItemEntity` vicini (raggio e numero
massimo configurabili), preferenza per oggetti utili e per i propri drop recenti;
rispetta pickup delay e proprietario dell'oggetto (non ruba i drop del player appena
caduti); cammina fino all'oggetto e lo raccoglie solo se c'è spazio in inventario
(altrimenti lo lascia e lo ricorda). Niente "magnete" a distanza: raccoglie da vicino,
come un player. Se l'inventario è pieno di surplus, l'obiettivo diventa depositare
in cassa.

**Craft (craftare).** Ricette come obiettivi dichiarativi (ingredienti, output,
stazione richiesta: nessuna/2×2 personale, banco 3×3, fornace, falò), all'inizio un
sottoinsieme curato e sensato (assi, bastoncini, banco, utensili/armature di ogni
tier, torce, letto, cassa, fornace, porta, scudo…), in seguito agganciabile al
`RecipeManager` vanilla. L'NPC va alla stazione, resta lì per un tempo di crafting
breve e visibile (swing/particelle), consuma gli ingredienti e riceve l'output.
Se manca il banco, prima lo crafta e lo piazza (consumandolo dall'inventario come
blocco). Niente crafting istantaneo a distanza.

**Build (costruire/piazzare).** Progetti come coda di blocchi (blueprint): riparo,
casetta, lampione, recinto, miglioramento casa. Un blocco alla volta: l'NPC deve
avere il materiale in inventario (prenotato per il progetto, non usato per altro),
raggiungere una posizione valida, guardare il punto, piazzare con orientamento
corretto (scale, porta, torcia su parete, letto in due blocchi) e consumare 1 oggetto
solo a piazzamento riuscito. Se manca materiale, il progetto si mette in pausa e
genera l'obiettivo di raccolta corrispondente: la casa cresce quando ci sono le assi,
non prima. Niente piazzamenti che intrappolano l'NPC o chiudono l'unica uscita;
scaffold/ponti semplici solo in v3.

**Eat (mangiare).** Fame 0–20 + saturazione semplificata, esaurimento da attività
(minare/combattere/correre consumano più che stare fermi). Sotto soglia l'NPC cerca
cibo in inventario (preferisce cotto e nutriente), lo equipaggia in mano, mangia in
~1,6 s con suoni/particelle vanilla, consuma l'oggetto, applica valori nutrizionali
veri ed eventuali effetti (cibo crudo rischioso: lo evita se può cuocerlo).
Sopra soglia di fame rigenera salute lentamente; a fame zero perde salute fino a una
soglia minima (come la difficoltà normale), e l'obiettivo "trova cibo" diventa
emergenza. Il cibo si ottiene davvero: bacche, mele dagli alberi, grano/orti (v3
agricoltura completa), caccia/pesca limitata, scambi.

**Fight / Flee (combattere o fuggire).** Scansione mostri limitata e sfalsata;
valutazione della minaccia (tipo di mob, numero, distanza, salute ed equipaggiamento
propri, alleati vicini, luce/riparo raggiungibile) contro coraggio e prudenza
(sezione 6.2). Se combatte: equipaggia arma migliore (e scudo in off-hand se ce l'ha),
si avvicina a portata, colpisce con cooldown d'attacco realistico, knockback vero,
danno dall'attributo/arma; l'armatura indossata riduce il danno con le regole vanilla
degli slot equipaggiamento. Se fugge: corre verso casa/riparo/luce/alleati, chiude la
porta dietro di sé, non si ferma a raccogliere. Mai attaccare player, villager o NPC
alleati; gli animali solo per cibo/materiali e con limiti (niente sterminio del
bioma). Arco e combattimento a distanza: v3.

**Sleep (dormire).** Di notte (o esausto): se ha un letto rivendicato e libero, ci va,
lo usa davvero (stato occupato del letto, posa sdraiata), dorme fino all'alba o
finché un pericolo vicino lo sveglia; dormire ristora e ferma il consumo di fame.
Il sonno degli NPC **non** fa saltare la notte al player: è riposo loro, non un
meccanismo di skip (coerente con vanilla, dove contano i player). Se non c'è letto:
sta nel riparo illuminato, vicino al falò, e il bisogno "fatti un letto" sale in
priorità per il giorno dopo. Letto occupato da player/villager/altro NPC = non
disponibile, mai rubato.

**UseStation (porte, fornaci, banchi, casse).**
- *Porte:* già sa passarci col pathfinding; da aggiungere: chiudere la porta di casa
  dietro di sé la sera/in fuga, cancelli, botole semplici; porte di ferro + pulsante
  in v3.
- *Fornace vera:* usa la block entity reale — inserisce input e combustibile negli
  slot giusti, aspetta (facendo altro nelle vicinanze o tornando dopo), ritira
  l'output, consuma combustibile vero. Prenotazione per evitare conflitti; mai
  svuotare fornace/cassa che non è del campo senza permesso (config).
- *Banco da lavoro:* presenza richiesta per le ricette 3×3 (vedi Craft).
- *Cassa:* deposito surplus e ritiro materiali per progetti, con inventario della
  cassa reale e condiviso col campo; oggetti personali di valore restano addosso.

## 4. Inventario ed equipaggiamento

- **Inventario personale:** 27 slot (come le tre file principali di un player) +
  6 slot equipaggiamento vanilla (mano principale, mano secondaria, testa, petto,
  gambe, piedi). Stack e limiti come vanilla. Salvato in NBT insieme a fame,
  personalità, prenotazioni essenziali (letto/casa) e obiettivo corrente leggero.
  Alla morte: drop vero di inventario ed equipaggiamento (con le stesse regole di
  un player, niente sparizioni).
- **Gestione automatica:** l'NPC riordina da solo — equipaggia l'armatura migliore
  che ha, tiene pronti utensili per compito, riserva materiali prenotati dai
  progetti, deposita in cassa il surplus (pietra/terra in eccesso, doppi utensili
  deboli), tiene sempre cibo e torce addosso. Valutazione oggetti per punteggio:
  tier, durabilità residua, utilità per mestiere e bisogni correnti.
- **Equipaggiamento visibile:** mano principale/secondaria e armatura devono vedersi.
  Richiede layer renderer espliciti (oggetto in mano + armatura umanoide) e verifica
  in gioco; la texture villager su modello player va sostituita o adattata, altrimenti
  armatura e skin si pestano visivamente.
- **Durabilità, riparazione, sostituzione:** ogni uso vero consuma durabilità.
  Sotto soglia (es. <25%) nasce il bisogno "ripara o sostituisci": riparazione
  combinando due oggetti uguali al banco (regola vanilla, con bonus), oppure
  craftando il sostituto prima che il vecchio si rompa; incudine e incantamenti in
  v3. Se un attrezzo si rompe: passa al ricambio in inventario o ripiega sul tier
  inferiore e l'obiettivo di rifarlo sale di priorità. Un NPC senza piccone non mina
  pietra a mani nude fingendo: va a rifarselo dal legno.
- **Bisogno di equipaggiamento:** non è un buff magico, è sopravvivenza: senza
  armatura/arma decente l'NPC evita la notte fuori, fugge più spesso, non esplora
  grotte; con equipaggiamento migliore accetta rischi maggiori (sezione 6.2).
  Perciò desidera e cerca attivamente il tier successivo quando le risorse lo
  permettono, e il campo può aiutarlo (materiali in cassa comune, scambi tra NPC
  in v3).

## 5. Progressione: legno → pietra → ferro → diamante

Progressione individuale, a ritmo naturale, guidata dai bisogni e dalle risorse
raggiungibili — non un timer. Ogni gradino richiede le azioni vere della sezione 3.

| Fase | Come ci arriva (azioni vere) | Sblocca |
|---|---|---|
| **0. Mani e kit** | Kit iniziale (utensile di legno del mestiere, poco cibo). Raccoglie bacche/mele, taglia i primi tronchi. | Tronchi → assi → bastoncini → banco da lavoro. |
| **1. Legno** | Crafta piccone/ascia/spada di legno al banco. | Minare pietra e carbone in superficie/affioramenti. |
| **2. Pietra** | Mina ciottolame con piccone di legno, crafta utensili/spada di pietra, fornace, torce (carbone o carbone di legna), letto (lana da pecore tosate/ottenuta senza sterminio), porta, scudo. Caccia limitata per cuoio e carne da cuocere. | **Armatura di cuoio**, riparo chiuso e illuminato, cibo cotto. |
| **3. Ferro** | Mina ferro esposto (affioramenti, ingressi grotta poco profondi, pareti) con piccone di pietra; lo fonde in fornace vera con combustibile vero. | **Armatura e utensili/spada di ferro**, secchio, cesoie. Esplorazione più sicura, difesa del campo. |
| **4. Diamante** | Serve piccone di ferro e discesa in profondità: grotte vere o miniera a pozzo/rami controllata. È la fase più rischiosa per pathfinding e griefing: **v3** per l'autonomia completa; in v2 un NPC può usare diamanti trovati/regalati/scambiati se li ottiene. | **Armatura e utensili/spada di diamante**, ossidiana, tavolo incantamenti (v3). |

Regole di ritmo: un NPC non salta le fasi (niente ferro senza piccone di pietra,
niente diamante senza ferro — è la regola dei drop vanilla a imporlo, se il mining
è vero); il mestiere orienta ma non blocca (il costruttore privilegia ascia e
materiali, l'esploratore arma/armatura e torce, il raccoglitore cibo e cuoio, il
mercante accumula surplus da scambiare). Il campo condivide tramite cassa comune:
chi ha ferro in più lo deposita, chi è indietro lo usa — cooperazione emergente
senza economia simulata.

## 6. Bisogni, routine e personalità

### 6.1 Bisogni (in ordine di urgenza tipica)

1. **Sicurezza:** mostro vicino, danno subito, fuoco/lava, annegamento → combatti/fuggi/riparati.
2. **Salute e fame:** salute bassa → mangia/riposa/ritirati; fame sotto soglia → mangia o cerca cibo.
3. **Riparo e luce di notte:** rientra prima del buio, accendi/raggiungi luce (falò, torce), chiudi la porta, dormi.
4. **Equipaggiamento:** attrezzo/armatura rotti o quasi, tier insufficiente per ciò che vuole fare → ripara/sostituisci/migliora.
5. **Materiali per progetti:** legno/pietra/ferro/cibo per casa, difese, progressione.
6. **Lavoro e mestiere:** costruire, piantare, esplorare, commerciare, migliorare il campo.
7. **Sociale:** salutare, stare vicino agli altri, scambiare (v3 economia NPC–NPC).

La routine giorno/sera/notte della v1 resta l'impalcatura, ma i bisogni la
interrompono: un NPC affamato mangia anche a mezzogiorno; uno attaccato di notte
non resta fermo a "riposare" in piedi.

### 6.2 Personalità e decisione combatti/fuggi

Tratti stabili per NPC (salvati in NBT, generati allo spawn): **coraggio**,
**prudenza**, **laboriosità**, **socialità**, **curiosità**. Influenzano pesi dei
bisogni e soglie, non danno superpoteri.

Decisione di combattimento come punteggio confrontato, in modo leggibile e
tarabile: forza propria (salute, danno arma, punti armatura, scudo, alleati vicini,
luce/riparo alle spalle) + coraggio, contro minaccia (tipo/numero di mob, distanza,
salute residua) + prudenza. Sopra soglia combatte, sotto fugge verso riparo/luce/
alleati; in mezzo, indietreggia colpendo se inseguito. Un NPC in cuoio con spada di
legno fugge da due zombie; lo stesso NPC in ferro, con un compagno vicino, li
affronta. Se è ferito o affamato, la soglia si sposta verso la fuga anche se è
coraggioso.

## 7. Limiti di performance (non negoziabili)

Il principio della v1 resta: **vita vera o pausa, niente catch-up, niente mondo
lontano simulato**. Le azioni player-like costano più della routine attuale, quindi
i budget vanno esplicitati in config:

- **Pensiero a intervalli:** decisione bisogni ogni ~10 tick vicino al player,
  ~100 tick lontano (valori attuali), sempre con jitter e sfalsamento per NPC
  (hash dell'id) così 10 NPC non pensano nello stesso tick.
- **Tick d'azione leggero:** progresso mining/pasto/combattimento aggiornato ogni
  tick solo per chi sta eseguendo quell'azione (aritmetica banale, nessun scan).
- **Scansioni limitate e rare:** ricerca blocchi/oggetti/mostri con raggio massimo,
  numero massimo di candidati esaminati per scansione, intervallo minimo tra
  scansioni dello stesso tipo, risultati in cache con scadenza nella memoria.
  Niente scansione di cubi enormi blocco per blocco ogni pensiero.
- **Pathfinding con budget:** una richiesta di percorso per volta per NPC,
  ricalcolo solo se il bersaglio si sposta o il percorso fallisce, timeout e
  abbandono pulito; mete entro il raggio di lavoro, mai attraverso chunk scaricati.
- **LOD comportamentale a tre livelli:** vicino = tutto; lontano ma caricato
  (forceload) = solo azioni semplici e graduali al campo, niente esplorazione/
  combattimento cercato; scaricato = pausa totale.
- **Tetti globali:** max NPC per campo (già in config, default 10), max campi in
  forceload (default 3, forceload OFF di default), max azioni "costose" simultanee
  per campo (mining/costruzione) configurabile.
- **Niente caricamento chunk indotto:** l'NPC lavora solo in chunk già caricati;
  se il bersaglio è in chunk scaricato, l'obiettivo si rimanda, non si forza il mondo.

## 8. Rischi e mitigazioni

### 8.1 Griefing da mining (il rischio principale)

Un NPC che mina davvero può distruggere la casa del player, il villaggio, il
paesaggio. Mitigazioni, tutte insieme:

- **Whitelist** di blocchi minabili: tronchi/foglie naturali, pietra/ciottolame
  naturale, minerali esposti, terra/sabbia/ghiaia con limiti, colture mature
  proprie. Mai: contenitori, letti, porte, blocchi lavorati (assi, mattoni, vetro),
  blocchi con block entity, bedrock, blocchi piazzati da player (non distinguibili
  sempre: perciò whitelist + raggio + zone protette).
- **Raggio di lavoro** intorno a casa e distanza minima dalle strutture del player
  rilevabili; config per disattivare mining/costruzione o restringere i raggi.
- **Niente mining sotterraneo libero in v2:** solo superficie, affioramenti e
  ingressi di grotta visibili; miniera controllata solo in v3 con regole dedicate.
- **Protezione strutture:** mai blocchi di supporto, mai sotto edifici, mai
  l'ultimo tronco con alveare/nido, ripiantare gli alberi tagliati.
- Compatibilità con mod di claim/protezione: non garantita in v2; in presenza di
  protezioni sconosciute vale il comportamento conservativo (whitelist + raggio).

### 8.2 Pathfinding

Porte, scale, dislivelli, acqua, recinti, interni stretti e grotte mettono in crisi
la navigazione vanilla. Mitigazioni: mete scelte solo se raggiungibili (verifica
del percorso prima di impegnarsi), timeout con abbandono e cooldown, niente
bersagli oltre vuoti/lava, ritorno a casa con meta intermedia se il percorso diretto
fallisce, costruzione che non chiude le uscite. L'NPC incastrato si libera
indietreggiando o ripiazzando un blocco proprio — mai teleport "perché sì"
(l'unica sparizione ammessa resta la migrazione lontana già presente in v1).

### 8.3 Fornaci e letti veri

- **Fornace:** è una block entity condivisa: conflitti su slot, combustibile
  consumato da altri, output ritirato dal player. Servono prenotazioni, attesa
  paziente, e la regola "usa solo fornace del campo o propria". La cottura richiede
  tempo reale: l'NPC deve saper fare altro e tornare, senza restare bloccato a
  fissarla né dimenticarla.
- **Letto:** occupazione, due blocchi, orientamento, respawn, sveglia per pericolo,
  conflitto con player/villager. Il sonno NPC non deve saltare la notte né
  impedire al player di dormire; un NPC senza letto deve comunque ripararsi.
- **Cassa/banco:** stesso tema — contenitori veri e condivisi, prenotazioni brevi,
  mai svuotare contenitori altrui.

### 8.4 Altri rischi

- **Economia che si rompe:** scambi che creano oggetti (v1) o NPC che accumulano
  tutto e svuotano il mondo intorno. Mitigazione: regola anti-finto ovunque,
  tetti di raccolta, deposito in cassa, scambio solo con inventario vero.
- **Morte e perdita:** con inventario vero, la morte dell'NPC deve droppare tutto;
  respawn/resurrezione non previsti (la popolazione si rinnova con arrivi/nascite
  future), quindi gli NPC devono essere prudenti davvero.
- **Prestazioni su PC modesto:** dieci NPC che minano, craftano e combattono
  insieme possono pesare; valgono i budget di sezione 7 e default conservativi.
- **Aspetto:** texture villager su modello player + armatura rischiano un risultato
  brutto; serve skin/model coerente prima di esibire l'equipaggiamento.

## 9. Roadmap: v1 attuale → v2 → v3

### v1 attuale (codice esistente, non promettere oltre)

Accampamenti scoperti esplorando, routine giorno/sera/notte, costruzione scenica
gratuita e istantanea, piante, saluti, scambio con smeraldo (merce creata dal
nulla), arrivi/partenze a piedi, LOD e config. Inventario/fame/mining solo come
scheletro inutilizzato e non salvato (sezione 2). **Non** è ancora player-like.

### v2 — Nucleo player-like (il lavoro di questo design)

In ordine, ogni passo verificabile in gioco da solo:

1. **Fondamenta oneste:** inventario + fame + personalità salvati in NBT, drop alla
   morte, layer renderer mano/armatura, attributo d'attacco, cervello bisogni/azioni
   con prenotazioni e budget (sezioni 3, 7). Scambio col player solo da inventario vero.
2. **Mine + Collect + Craft + Equip:** attrezzo giusto, tempo e drop veri, raccolta
   a terra, ricette curate con banco vero, auto-equipaggiamento, durabilità.
   Progressione legno → pietra completa e visibile.
3. **Eat + bisogni:** fame/saturazione, mangiare vero, cibo da bacche/mele/caccia
   limitata/cottura al falò e in fornace vera.
4. **Build con materiali:** progetti a blocchi singoli consumando inventario,
   porta vera, torce/letto/cassa/fornace piazzati e usati; la casetta cresce nel
   tempo, non appare.
5. **Fight/Flee + armatura:** scansione minacce, decisione per equipaggiamento e
   personalità, combattimento in mischia, fuga verso riparo/luce, chiusura porta.
   Armatura di cuoio e poi di ferro cercata, indossata, riparata/sostituita.
6. **Sleep + notte sicura:** letto rivendicato e usato davvero, riparo illuminato
   come fallback, bisogno di luce/riparo prima del buio.
7. **Ferro completo:** mining ferro esposto, fusione in fornace vera, equipaggiamento
   di ferro, uso di diamanti solo se ottenuti senza miniera profonda autonoma.

Criterio di "v2 fatta": lasciando un campo appena fondato e tornando dopo qualche
giorno di gioco (chunk caricati), gli NPC hanno tagliato e ripiantato alberi,
hanno utensili migliori di quelli iniziali **perché li hanno craftati**, mangiano,
di notte dormono o stanno al riparo illuminato, e davanti a uno zombie reagiscono
in modo sensato rispetto a ciò che indossano — senza aver distrutto nulla di tuo.

### v3 — Avanzato

- Miniera profonda controllata e **diamante autonomo**, ossidiana, incantamenti,
  incudine per riparazioni vere.
- Arco/balestra, scudo usato attivamente (parata), pozioni semplici.
- Agricoltura completa (aratura, semina, raccolto, allevamento limitato), pesca.
- Economia NPC–NPC e col player (prezzi, richieste, reputazione), ruoli di campo
  coordinati (guardia, minatore, fabbro), difese del campo (mura, illuminazione
  pianificata), carovane tra campi.
- Costruzione con scaffold/ponti, progetti più grandi, riparazione edifici.
- Skin/model custom per NPC, GUI di inventario/scambio, dialoghi più ricchi.

## 10. Configurazione prevista (nuove opzioni, oltre a quelle v1)

`allowNpcMining`, `allowNpcBuilding`, `workRadiusBlocks`, `protectPlayerStructures`
(distanza minima), `maxSimultaneousWorkPerCamp`, `scanRadiusBlocks`,
`hungerEnabled`, `combatEnabled`, `stealFromContainers=false` (sempre, salvo
scelta esplicita), `dropInventoryOnDeath=true`. Default conservativi: chi installa
la mod non deve ritrovarsi il mondo scavato.

## 11. Criteri di accettazione (test in gioco)

1. NPC con ascia di legno taglia un albero in tempo realistico, raccoglie i tronchi,
   ripianta; con attrezzo sbagliato non distrugge minerali senza drop.
2. Da tronchi crafta assi/bastoncini/banco/piccone di legno, poi pietra → piccone
   di pietra → ferro in fornace vera → utensile di ferro. Ogni passo consuma materiali.
3. Costruisce solo con blocchi che ha: svuotandogli l'inventario, la costruzione si ferma.
4. Affamato, mangia cibo vero; senza cibo lo cerca; a fame zero sta male.
5. Di notte va a letto (letto occupato, posa sdraiata) o resta nel riparo illuminato;
   non salta la notte al player.
6. Zombie vicino: NPC disarmato/in cuoio fugge e chiude la porta; NPC in ferro con
   compagno combatte. Armatura e arma visibili addosso in entrambi i casi.
7. Attrezzo quasi rotto: lo ripara o ne crafta il sostituto prima di restare senza.
8. Riavvio del mondo: inventario, fame, equipaggiamento, letto e personalità intatti.
9. Casa del player intatta dopo giorni di attività del campo vicino.
10. Con 10 NPC in un campo e PC modesto, il gioco resta fluido (budget sezione 7).

---

## Late-game: portale rovinato → Nether → Netherite (tappa dedicata, NON v1)

Visione Alex: gli NPC possono trovare un **portale rovinato** nel mondo, ripararlo/
attivarlo, entrare nel Nether in spedizione e arrivare alla **Netherite**.

### Architettura predisposta (già in v1)
Inventario/equipaggiamento progressivo, gruppo-campo con ruoli, fame/cibo, difesa,
registro campi persistente: sono le fondamenta su cui la spedizione si innesta.

### Tappa avanzata (design)
1. **Scoperta**: esploratore/campo vicino a un portale rovinato (struttura vanilla
   rilevata in chunk caricati, mai scansioni lontane) → il campo lo "conosce".
2. **Preparazione**: gate veri — armatura ferro+ per chi parte, cibo, oro indossato
   per i piglin, ossidiana per riparare il portale (raccolta/craftata), acciarino.
3. **Spedizione di gruppo**: 2-4 NPC entrano insieme, base temporanea lato Nether,
   obiettivi limitati (quarzo, blaze rod, antichi detriti con letto/ancora o TNT),
   tempo massimo, ritirata se feriti/senza cibo.
4. **Rischi**: lava, ghast, piglin ostili, cadute, perdersi → morte vera possibile
   solo a chunk caricati, niente respawn magico.
5. **Ritorno e upgrade**: materiali riportati al campo, banco da fabbro, template
   netherite → armatura/utensili Netherite indossati visibilmente.
6. Performance: spedizione solo con player in zona o forceload esplicito; mai
   simulare il Nether a distanza. Dimensioni separate = costi separati, tetti duri.
