# Memoria spaziale separata — strade e posti ricordati

Richiesta Alex 2026-12-19 20:08: *pathfinding con memoria separata dove si
memorizzano le strade prese; quando trovano qualcosa da fare registrano quel
posto come posto di mining, risorse trovate, deposito, ecc.*

Implementata in questo giro (codice + test puri; build/jar/headless in
STATO_PROGETTO.md). Ricerca di riferimento: memoria spaziale umana in tre
forme — landmark, conoscenza di rotta, conoscenza panoramica (Nature
Communications, BSC-Nav, https://www.nature.com/articles/s41467-026-74358-5);
grafi cognitivi gerarchici con decay/distorsione (ETH Zürich,
https://www.research-collection.ethz.ch/server/api/core/bitstreams/2331b988-d9c9-414b-9453-b99bbb6348f3/content);
design interni `design_cervello.md` §5.4, `STRUTTURA_INTELLIGENZA.md`
(movimento a 3 livelli, portali semantici, blackboard campo),
`research_struttura/03_apprendimento_memoria.md` §7 e `04_pathfinding.md`.

## Architettura: entrambe le memorie

- **Personale** per NPC (`brain/SpatialMemory.java`, logica pura): tag NBT
  nuovo `NpcSpatialMemory` dentro il cervello. Mondi vecchi = vuota, si
  riempie vivendo; downgrade ignora il tag.
- **Bacheca del campo** condivisa (stessa classe, tetti più larghi): tag
  `SpatialBoard` per campo nel SavedData `CampRegistry`. Uno scopre un
  posto/strada, lo scrive in bacheca subito; i compagni lo imparano
  (forza scalata 0,6: raccontato vale meno di vissuto) e lo usano nelle
  decisioni. La sera al falò c'è la condivisione completa in entrambi i
  sensi (1×/giorno per NPC, con frase occasionale "Mi hanno raccontato
  dove trovare legna buona").
- Separata dalla memoria episodica (`ExperienceMemory`: episodi, persone,
  abilità, preferenze), che resta proprietaria di ciò che già aveva.

## Luoghi tipizzati

`HOME, BED, STORAGE (deposito/cassa), WORK (banco/cottura), MINING
(pietra/carbone/ferro), WOOD, FOOD (colture/bacche), WATER
(attraversamenti), DANGER, TRADE (negozio/campo commercio), PORTAL
(cancello/porta), ANIMAL (pecore/lana)`. Ogni luogo: posizione, **cella in piedi** da cui lo si
usa davvero, dettaglio risorsa, forza, successi/fallimenti, volte trovato
vuoto, pericolo, stima risorsa rimasta, provenienza
(vissuto/osservato/raccontato), scopritore. Aree risorsa si fondono entro
6 blocchi (il posto di mining si sposta scavando), punti precisi entro 3.

Registrazione da azioni vere: blocco minato (con stima di quanto resta
intorno), cassa/banco/fornace/falò trovati e usati, letto assegnato/
piazzato, raccolto, attraversamento acqua riuscito, acquisto al negozio,
arrivo carovana, cancello scoperto, pericolo vissuto, casa.

## Strade percorse e riuso

- Ogni viaggio tra luoghi noti è tracciato a **briciole** (ogni ~4 blocchi,
  portali cancello/porta marcati; traccia transiente cappata, dimezzata
  nei viaggi lunghi di carovana).
- Arrivo riuscito → **rotta** compressa in max 8 waypoint (portali sempre,
  svolte nette, punti ogni ~12 blocchi), familiarità crescente, percorribile
  nei due sensi (waypoint invertiti), condivisa in bacheca.
- Viaggio successivo verso luogo noto (>12 blocchi, non in urgenza): se la
  rotta è familiare (≥0,35) si segue **a tappe**; il pathfinding locale
  vanilla resta padrone dentro ogni tappa e il cancello si attraversa con
  la rotta a tappe esistente. Tappa bloccata: un riprova, poi abbandono
  con fallimento ricordato e A* diretto (terminazione garantita).
- Fallimenti (incastro watchdog, cancello fallito 3 volte, routine in
  timeout, mining irraggiungibile): familiarità giù, pericolo su — quella
  strada/posto si evita finché esperienze buone non la riabilitano.

## Uso reale nelle decisioni (non solo registro)

- **Mining/legno**: prima il posto noto (personale o bacheca) con
  validazione blocchi veri raggio 6 + stand + path; solo se assente/vuoto
  si cerca a caso. Area caricata e vuota → ricordo indebolito, seconda
  volta dimenticato. Candidati casuali in zona pericolo ricordato scartati.
- **Cassa/banco**: deposito/banco noti prima di layout e scansione;
  se rimossi, invalidazione immediata e riscansione.
- **Letto**: il proprio letto ricordato prima di layout/scansione;
  letto distrutto/preso → ricordo cancellato subito.
- **Cibo**: posti colture/bacche noti controllati per primi (maturo →
  vai lì; sparito → indebolisci; immaturo → aspetta).
- **Passeggiata**: mete in zona pericolo ricordato evitate.
- **Acqua**: fallimenti di attraversamento ricordati (personale) stringono
  la prudenza; successi condivisi in bacheca.
- **Pecore/lana**: luogo pecore registrato e condiviso quando trovate/
  tosate; senza pecore pronte si torna al posto noto prima di vagare, e
  se lì non c'è più nessuna pecora il ricordo si indebolisce. Incarico
  lana (o altro bisogno campo) senza progresso stock entro timeout —
  più corto senza cesoie né ferro per farle — **fallisce** con memoria
  negativa (cooldown campo mezzo giorno, preferenza azione negativa,
  luogo pecore fallito) e l'obiettivo passa al successivo eseguibile
  invece di restare fermo su letti/lana (prova distante 19/12).
- **Commercio**: negozio e campo di destinazione registrati; la strada
  della carovana (andata e ritorno) diventa rotta imparata e condivisa.
- **Dialogo**: l'NPC sa dire che conosce posti di legno/pietra vicini.
- **Debug**: `/npc debug camp` mostra `bacheca[luoghi:.. rotte:..]` per
  campo e `memoria[...]` per NPC; contatori azioni con
  `luoghi=/ritorni=/rotte=` (imparati, ritorni a posti noti, rotte riusate).

## Decay, tetti, performance

- Decay solo **tempo vissuto** a chunk caricati (delta cappato 1
  giorno/chiamata; bacheca avanzata dai pensieri degli NPC del campo con
  delta cappato 400 tick): niente catch-up. Emivite: risorse/cibo/acqua
  7 giorni, pericolo 4, deposito/banco/commercio 21, portale 30,
  casa/letto fissati finché esistono; rotte familiarità 21 giorni.
  Sotto forza 0,08 il luogo si dimentica (e le sue rotte cadono).
- Tetti duri: personale 48 luoghi / 24 rotte, bacheca 64 / 32, max 8
  waypoint/rotta. Oltre il tetto cade il ricordo più debole (fissati mai).
- Query solo ai confini decisionali (inizio mining, ricerca cassa/letto,
  raccolta, scelta meta, sera): liste corte, scansioni lineari. A tick
  solo una distanza e, se serve, una briciola. Niente scansioni mondo nuove
  oltre a quelle esistenti (validazione posto noto raggio 6 e stima
  risorsa raggio 3, solo a decisione mining/blocco minato).
- Vanilla intatto: nessun blocco/item/entità nuovi, pathfinding locale
  vanilla, grafica invariata. Startup: tag nuovi opzionali ovunque.

## Test

- `tools/spatial/run_spatial_tests.sh`: 31 controlli puri (luoghi, fusione,
  rotta con portale nei due sensi, fallimento, condivisione con scala
  raccontato, vuoto×2, pericolo, decay senza catch-up, tetti,
  serializzazione primitiva e dati sporchi/futuri).
- Headless avvio + riavvio + superflat e build: vedi STATO_PROGETTO.md.

## Resta onesto / prossimi passi

- La rotta riusata guida a tappe ma non sostituisce l'A* locale: dentro
  ogni tappa decide vanilla (scelta voluta: porte/angoli sicuri).
- Survey knowledge completa (scorciatoie inferite tra rotte diverse,
  grafo portali globale tra campi) non ancora: le rotte sono tra luoghi
  noti dello stesso NPC/bacheca; la carovana impara la sua strada intera
  ma il riuso attivo a tappe vale per viaggi locali verso luoghi noti
  (la carovana segue le sue tappe di viaggio esistenti).
- Posti acqua registrati/condivisi e usati per prudenza; non ancora
  "vai al guado noto" come meta di attraversamento pianificata.
- Memoria familiare separata (casa di famiglia come luogo condiviso
  genitori/figli) e nomi propri dei luoghi nei dialoghi ("al pozzo"):
  predisposti (scopritore/provenienza), da fare con dialoghi/cultura.
- Verifica in gioco con player vero ancora da fare (vedi
  TEST_IN_GIOCO_INSIEME.md, sezione memoria spaziale).
