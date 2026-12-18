# Cultura — ogni villaggio diventa un popolo

Idea di Alex (18/12/2026): la cultura piace e si può implementare senza tanti
problemi. Principio: **la cultura non si assegna a caso, nasce dalla storia vera**
del campo/villaggio/città — bioma, mestieri, geni, eventi, famiglie, guerre,
feste. Due villaggi vicini, dopo generazioni, devono sembrare due popoli diversi.
Implementazione leggera: tratti derivati da dati già esistenti, eventi rari
programmati, decorazioni dal catalogo costruzioni. Nessun sistema pesante nuovo.

## 1. Tratti culturali (derivati, non inventati)
Ogni campo ha un profilo culturale calcolato da fatti reali, aggiornato 1×/giorno:
- **Bioma e territorio**: costa→pesca/barche/sale; montagna→miniera/pietra;
  deserto→acqua/carovane; foresta→legno/caccia; pianura→grano/feste del raccolto.
- **Mestieri dominanti e geni**: villaggio di fabbri, di ingegneri redstone,
  di artisti — la professione inventata dal genio diventa identità culturale.
- **Storia**: fondazione, carestia superata, guerra vinta/persa, epidemia,
  matrimonio di pace, impresa famosa, eroe locale. La cronaca alimenta la cultura.
- **Famiglie fondatrici**: cognomi, valori dei fondatori, tabù leggeri ereditati.
Profilo = pochi numeri/parole chiave salvati nel registro campo (es. valori:
ospitalità, lavoro, fede/tradizione, innovazione, orgoglio, prudenza; gusti:
colore, materiale, cibo, musica). Cambia lentamente, mai a scatti.

## 2. Identità visibile
- **Colore e vessillo**: colore del campo da bioma/fondatori; stendardi, tende,
  insegne negozi, armatura guardie, bandiere sulle mura. Riconosci un villaggio
  da lontano e i suoi abitanti in viaggio.
- **Decorazioni dal catalogo**: archi, totem, statue semplici, giardini, lampioni
  in stile locale (legno chiaro/scuro, pietra, terracotta) scelti dal profilo.
- **Abiti**: varianti colore per mestiere/festa; abito buono nei giorni di festa.
- **Cucina tipica**: piatto locale da ingredienti del bioma (zuppa di pesce,
  pane di segale, dolce di bacche); venduto in locanda/mercato, regalato agli ospiti,
  ricetta che viaggia con carovane e matrimoni misti.
- **Monumenti ed eroi**: dopo eventi grandi, lapide/statua/fontana con nome e
  data dalla cronaca; i bambini ci giocano intorno, gli anziani raccontano.

## 3. Tradizioni e feste (eventi rari programmati)
- **Anniversario di fondazione**: ogni anno di gioco (o stagione), festa in piazza:
  falò grande, cibo condiviso, musica, annunci, ospiti dalle città amiche.
- **Feste stagionali leggere**: raccolto, prima neve, ritorno delle carovane,
  giorno del fondatore/eroe. Senza stagioni vere: ancorate a calendario di gioco
  (giorno dell'anno) e bioma.
- **Musica e canti al falò**: la sera, a volte, un NPC suona (note semplici,
  strumenti visivi) e altri ascoltano/ballano in cerchio; repertorio locale:
  villaggio di minatori canta basso, di marinai canta ritmato. Solo audio leggero
  e raggio corto, mai spam sonoro; volume/config dedicata.
- **Riti di passaggio**: nascita accolta, adolescente che sceglie il mestiere,
  unione di coppia, addio a chi parte, lutto sobrio. Piccoli eventi sociali che
  rafforzano affinità e memoria.
- **Festa come economia/diplomazia**: bancarelle, prezzi speciali, ospiti,
  reputazione; città rivali possono boicottare o venire a fare pace.

## 4. Lingua e racconti
- **Frasi tipiche/dialetto leggero** nei dialoghi combinatori: saluti, proverbi,
  imprecazioni gentili, nomi locali per luoghi/cibi. Es. costa: "Che il vento ti
  spinga"; miniera: "Pietra dura, cuore duro". 20-40 frammenti per profilo,
  migliaia di combinazioni con memoria/stato veri (coerente con scelta dialoghi).
- **Racconti e cronaca orale**: anziani e genitori raccontano ai bambini eventi
  veri della cronaca, con piccole distorsioni nel tempo; il player può chiedere
  "raccontami di questo posto" e sentire la storia locale.
- **Nomi**: nomi propri e cognomi con sapore locale; toponimi dati dagli abitanti
  (Ponte di Marco, Collina del Falò) su cartelli e mappe del cartografo.

## 5. Valori e tabù leggeri
- Valori dominanti influenzano decisioni già esistenti: ospitalità→accoglienza
  viandanti/player; innovazione→geni incoraggiati; tradizione→resistenza ai
  cambiamenti; orgoglio→diplomazia più dura; prudenza→scorte e mura.
- Tabù leggeri e rispettosi: non lavorare il giorno di festa, non tagliare
  l'albero sacro/fondatore, non entrare armati al tempio/piazza durante il rito.
  Violazioni = malcontento/reputazione, mai punizioni assurde al player.
- Generazioni: i giovani possono contestare tradizioni (tensione culturale,
  possibile scintilla di guerra civile solo in v4 e con cause multiple).

## 6. Scambio e scontro culturale
- **Matrimoni misti**: partner porta ricette, frasi, colore secondario, valori;
  figli biculturali, legame-ponte diplomatico.
- **Carovane e mercato**: merci, cibi, decorazioni, canzoni e notizie viaggiano;
  una città adotta gradualmente tratti dell'altra se i contatti sono frequenti.
- **Geni migrati**: professione e stile si diffondono (già nel design famiglia).
- **Player**: porta oggetti/cibi da lontano, viene adottato culturalmente
  (titolo onorario futuro), può offendere senza volere o diventare eroe locale.
- **Scontro possibile**: valori opposti + eventi (insulto alla festa, tabù violato,
  concorrenza) abbassano relazioni; ma anche curiosità e fascino per il diverso.
  Mai stereotipi reali: culture solo finzione da storia del mondo.

## 7. Implementazione leggera (senza problemi)
- Dati: profilo culturale nel registro campo (pochi campi), derivato 1×/giorno
  da cronaca/mestieri/bioma; niente tick nuovi pesanti.
- Eventi: scheduler raro esistente (pensiero giornaliero) programma feste/riti;
  partecipanti già presenti, azioni sociali esistenti (falò, mangiare, parlare).
- Visivo: palette colori/materiali applicata a costruzioni catalogo, stendardi,
  abiti; nessuna texture nuova obbligatoria (tinte vanilla).
- Dialoghi: frammenti culturali nel sistema combinatorio esistente.
- Config: `cultureEnabled`, `festivalsEnabled`, `musicVolume`; preset Pacifista
  include cultura piena (è contenuto pacifico).
- Performance: zero pathfinding extra fuori eventi; feste con tetto partecipanti
  e solo a chunk caricati; musica raggio corto e rara.

## 8. Tappe
- **v2**: profilo culturale derivato, colore/vessillo, frasi tipiche, cucina
  tipica base, anniversario fondazione semplice al falò, racconti dalla cronaca.
  Uscita: due campi in biomi diversi si distinguono a vista e a dialogo.
- **v3**: feste stagionali complete, musica/canti, monumenti eroi, scambio
  culturale carovane/matrimoni, valori che influenzano diplomazia/economia,
  toponimi e cartelli. Uscita: festa con ospiti di altra città e scambio visibile.
- **v4**: tensioni generazionali/culturali, unificazione o assimilazione,
  festival tra città alleate, eredità culturale di città cadute.
