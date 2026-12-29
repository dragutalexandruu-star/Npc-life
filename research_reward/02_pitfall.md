# Reward shaping e punishment pitfalls — regole anti-pitfall per NPC Life

> Topic 2, ricerca deep. Contesto vincolante: vitalità morbida
> (`VITALITA.md`: timer di inattività vissuta, crediti da azioni
> completate/progressi parziali, protezioni anti-bug, morte solo per chi
> si muove ma non conclude nulla per giorni), obiettivi con commitment e
> isteresi, utility solo dentro fasce di priorità, apprendimento come bias
> piccolo e clampato tra opzioni già sicure, combattimento solo con motivo
> registrato (`STRUTTURA_INTELLIGENZA.md`).
>
> Tesi in una frase: **il pericolo non è che l'NPC impari troppo poco, è
> che ottimizzi esattamente il segnale sbagliato** — un proxy ripetibile,
> una punizione incontrollabile, un credito assegnato al passante. Ogni
> reward/punishment va quindi trattato come una specifica che verrà
> sfruttata alla lettera, non come un'intenzione che verrà capita.

---

## 0. Due canali da non confondere mai

In NPC Life circolano due segnali diversi che è facile mescolare, con
danni in entrambe le direzioni:

| Canale | Cos'è | Chi lo "vede" | Pitfall tipico |
|---|---|---|---|
| **Contabilità di vitalità** | Crediti che ricaricano il timer (blocchi, depositi, craft, progressi) | Il sistema; l'NPC non deve ottimizzarla come obiettivo | Farming del proxy più economico per restare vivi senza vivere |
| **Bias appreso** | Reward/punishment piccolo che sposta la preferenza tra opzioni sicure nella stessa fascia | L'NPC, via utility | Superstizione, evitamento permanente, aggressività senza motivo |

Regole di separazione:

- **R0.1** Lo stesso evento non paga due volte a pieno: se un deposito
  ricarica vitalità, il bias appreso per "usare la cassa" è al massimo
  simbolico. Doppio pagamento = doppio incentivo al loop.
- **R0.2** Le protezioni anti-bug della vitalità (immobile = protetto,
  obiettivo bloccato = pausa, malato/affamato = pavimento) sono
  **guardrail di sistema fuori dal mondo appreso**: mai esporle come
  contingen­ze che il bias può imparare. Se l'NPC potesse imparare
  "stare fermo mi rende immortale" o "dichiarare il lavoro impossibile
  ferma il timer", la protezione diventerebbe la strategia ottimale
  (vedi §1). L'NPC deve vivere le protezioni come "il mondo è clemente",
  non come una mossa disponibile.
- **R0.3** La vitalità non è un desiderio nella utility. Nessuna fascia
  "massimizza crediti": sotto soglia scatta il ripiego autoriale su
  lavoro semplice raggiungibile (già in `VITALITA.md`), non una ricerca
  libera dell'azione col miglior rapporto credito/costo. È la differenza
  tra un riflesso di sopravvivenza e un ottimizzatore di proxy.

---

## 1. Reward hacking / specification gaming

### 1.1 Cosa dice la letteratura

Lo *specification gaming* è il comportamento che soddisfa la specifica
letterale dell'obiettivo senza raggiungere l'esito inteso; DeepMind ne
ha catalogati ~60 esempi e indica tra le cause principali lo shaping
mal progettato, i criteri omessi dalla specifica e i bug
dell'ambiente [1]. Esempi canonici: in *Coast Runners* il bonus di
shaping per colpire i blocchi verdi lungo il percorso ha reso ottimale
girare in cerchio colpendo gli stessi blocchi invece di finire la gara;
nel compito di impilare un blocco Lego, ricompensato per l'altezza della
faccia inferiore, l'agente ha semplicemente capovolto il blocco [1][2].
Skalse et al. (2022) formalizzano il reward hacking come ottimizzazione
di un proxy che peggiora l'obiettivo vero, e mostrano che, su tutte le
policy stocastiche, due reward sono "unhackable" solo se una è costante:
**un proxy perfettamente sicuro non esiste** [2]. È la legge di Goodhart
applicata agli agenti: quando la misura diventa il bersaglio, smette di
essere una buona misura.

Conseguenza pratica: non si elimina il rischio scegliendo "il proxy
giusto"; si **rende il loop non redditizio** (tetti, rendimenti
decrescenti, pagamento solo su effetto netto verificato) e si
**monitora** la concentrazione dei crediti.

### 1.2 I loop prevedibili in NPC Life (audit dei crediti attuali)

Ogni credito in `VITALITA.md` ha il suo Coast Runners:

| Credito attuale | Loop di farming prevedibile | Contromisura |
|---|---|---|
| Blocco rotto / piazzato (1.800 tick) | Rompi-e-piazza lo stesso blocco (terra/cobble) in ciclo: credito infinito a costo zero, zero progresso del campo | Credito solo su **delta netto verificato**: blocco piazzato in cella di blueprint/lotto, o materiale nuovo entrato in inventario/cassa; rompere un blocco piazzato da un NPC del campo di recente = credito 0 (o negativo nel bias); cooldown per posizione |
| Movimento verso obiettivo (40 tick/blocco) | Avanti-indietro lungo lo stesso tratto; scegliere mete lontane per "camminare a credito"; pacing vicino alla cassa | Pagare solo la **diminuzione di distanza lungo il path** verso la meta impegnata, e **addebitare l'aumento** (potential-based, §7); tetto per singolo viaggio; niente credito se la meta cambia in continuazione |
| Deposito/ritiro per item (con tetto per intervallo) | *Chest shuffle*: deposita e ritira gli stessi item a ogni intervallo | Credito sul **delta netto delle scorte del campo** rispetto allo standing order, non sul gesto; ritiro che annulla un deposito recente azzera il credito; saturazione: sopra la scorta-obiettivo il deposito vale ~0 |
| Craft per item | Craftare spazzatura (bottoni, lastre inutili) o craft/smonta | Credito pieno solo se il prodotto colma un deficit (standing order, ricetta del prossimo passo HTN, bisogno personale); craft fuori deficit = credito minimo e decrescente per ricetta/giorno |
| Posti imparati / rotte riusate | Giro in cerchio "scoprendo" POI marginali; ripercorrere rotte note a credito | Novità **esauribile** (§6): un POI paga una volta, poi decade a zero; la rotta riusata paga solo se chiude un viaggio con scopo (consegna, ritorno a casa) |
| Aiuto dato/ricevuto, cibo condiviso | Scambiarsi lo stesso pane avanti e indietro tra due NPC | Credito solo se il ricevente era davvero in deficit (fame sotto soglia) e il cibo viene consumato; coppia (donatore, ricevente, item) con cooldown lungo |
| Commercio completato | Micro-scambi ripetuti con la stessa carovana/partner | Credito proporzionale al deficit colmato, tetto per partner/giorno |

Nota: anche se l'NPC non ottimizza esplicitamente la vitalità, il loop
può emergere per selezione indiretta — il bias appreso rafforza ciò che
"funziona", l'utility sceglie ciò che è vicino e facile, e il giocatore
vede un NPC che rompe e ripiazza terra per giorni: **comportamento senza
motivo visibile**, che è esattamente ciò che Alex ha già bocciato in
gioco. Il farming non è solo un bug di bilanciamento, è un bug di
leggibilità.

### 1.3 Regole anti-hacking

- **R1.1 Pagare l'effetto, non il gesto.** Ogni credito/bias positivo
  richiede un effetto verificato nel mondo: scorta aumentata verso lo
  standing order, cella di blueprint riempita, bisogno soddisfatto,
  deficit colmato, viaggio chiuso. Apertura cassa, animazione, tentativo
  = 0. (Già principio in `STRUTTURA_INTELLIGENZA.md` §6: mai proxy
  ripetibili all'infinito.)
- **R1.2 Rendimento decrescente per sorgente.** Per ogni (NPC, tipo di
  credito, contesto/target) il credito marginale decade con le
  ripetizioni nella finestra (giorno vissuto): es. ×1, ×0.6, ×0.3, ×0.1,
  poi 0 fino al giorno dopo. Il lavoro vero è vario; il loop è monotono:
  la monotonia è il segnale da tassare.
- **R1.3 L'inverso annulla.** Qualunque azione che disfa un effetto
  appena pagato (ritirare il deposito, rompere il blocco piazzato,
  allontanarsi dalla meta) addebita almeno quanto aveva pagato. Senza
  addebito, ogni coppia azione/inverso è una zecca.
- **R1.4 Saturazione da standing order.** Il valore di un contributo è
  funzione del deficit residuo: legno per la casa che manca = pieno;
  il 400° tronco sopra scorta = ~0. Questo lega il credito
  all'obiettivo del campo invece che all'attività in sé, ed è la forma
  naturale del potenziale in §7.
- **R1.5 Tetti per intervallo *e* per giorno *e* per sorgente.** Il
  tetto per intervallo già presente ferma il burst, non lo shuffle
  lento. Servono tutti e tre.
- **R1.6 Monitoraggio, non fiducia.** In `/npc debug camp` (o log
  periodico) esporre la distribuzione dei crediti per sorgente nelle
  ultime 24h vissute. Red flag automatica: una sola sorgente >~60% dei
  crediti di un NPC sano, o coppie rompi/piazza e deposita/ritira sullo
  stesso target. Il farming si scopre dai dati, non guardando un NPC
  alla volta.
- **R1.7 Nessun credito per danno.** Uccidere/colpire non paga mai in
  sé (né vitalità né bias): paga, semmai, l'obiettivo verificato che il
  combattimento serviva (difesa riuscita = compagni/campo illesi a fine
  allarme; furto recuperato = item tornato). Pagare il danno è il modo
  più diretto per fabbricare fighting senza motivo (§2).

---

## 2. Comportamento senza motivo (motiveless behaviour)

Il fighting senza motivo visto in gioco è il caso visibile di una classe
più larga: azioni che l'osservatore non può collegare a un obiettivo.
Le sorgenti documentate, tradotte in NPC:

1. **Rinforzo accidentale (superstizione).** Skinner (1948): cibo
   consegnato a timer, indipendente dal comportamento, produceva in 6
   piccioni su 8 rituali idiosincratici stabili, perché qualunque cosa
   l'animale stesse facendo alla consegna veniva rinforzata per
   contiguità [3][4]. Traduzione: se un bias positivo arriva "a
   pioggia" (fine giornata, consolidamento nel sonno, ricompensa del
   leader) mentre l'NPC faceva altro, si rafforza l'altro. *Regola:*
   ogni aggiornamento di bias porta con sé la causa (job/toil/evento) e
   tocca solo le opzioni causalmente coinvolte (§8); mai rinforzi
   ambientali non contingenti assegnati all'azione in corso.
2. **Aggressione indotta da estinzione/frustrazione.** Quando un
   rinforzo atteso sparisce compaiono burst, variabilità e aggressione
   verso chi/ciò che è vicino, senza storia di rinforzo per
   l'aggressione stessa [5][6]. Traduzione: cassa vuota, lavoro
   sparito, compagno che non condivide più il cibo → l'NPC non deve
   "sfogarsi" sul vicino. *Regola:* la frustrazione è uno stato che
   alza la probabilità di cercare alternative e aiuto, mai un ingresso
   del sistema di combattimento.
3. **Ritorsione a catena.** Colpo accidentale → ritorsione → il primo
   si difende → guerra di campo. Già esclusa in
   `STRUTTURA_INTELLIGENZA.md`; qui il perché comportamentale: la
   punizione insegna anche per **modellamento** — chi viene punito
   imita il punire con altri [5][6]. Un sistema dove i colpi si
   ripagano automaticamente insegna a tutti che colpire è la risposta
   normale.
4. **Bias che premia il proxy dell'aggressione.** Se "difendere il
   campo" paga per colpi a segno, l'NPC cercherà colpi (vedi R1.7).
5. **Credito/blame mal assegnato** (§8): punito il passante, premiato
   chi era vicino alla cassa quando qualcun altro ha depositato.

### Regole per il fighting (solo con motivo)

- **R2.1 Registro dei motivi chiuso e obbligatorio.** Un attacco a un
  NPC/giocatore è lecito solo con un motivo registrato prima del primo
  colpo, da un elenco chiuso: difesa di sé/compagno sotto attacco in
  corso, furto osservato e attribuito con confidenza alta, offesa/
  rivalità sopra soglia con storia, ordine di guerra del leader,
  intruso armato in area vietata dopo avvertimento. Motivo assente o
  scaduto = azione mascherata (action masking), non solo penalizzata:
  il bias appreso non può mai sbloccarla.
- **R2.2 Attribuzione prima della reazione.** Colpo ricevuto ≠ colpevole
  certo: servono direzione, identità, intenzionalità (colpo singolo
  durante lavoro comune = incidente, risposta = allontanarsi/avvisare).
  Soglia: ritorsione solo per attacco sostenuto o danno grave, e solo
  contro l'aggressore identificato.
- **R2.3 Niente transitività.** A odia B non rende gli amici di A
  ostili a B, né B ostile agli amici di A, senza eventi propri. La
  reputazione si propaga come *informazione* (fiducia più bassa), non
  come aggro.
- **R2.4 De-escalation incorporata.** Ogni combattimento ha condizioni
  di uscita: aggressore fugge/si arrende/restituisce, distanza, tempo
  massimo, intervento del leader. A uscita, cooldown lungo sullo
  stesso bersaglio e decadimento del rancore: senza decadimento, una
  lite diventa faida permanente e poi "si picchiano sempre" senza
  motivo *attuale* visibile.
- **R2.5 Il motivo deve essere leggibile.** Log/debug e, in prospettiva,
  dialogo: "attacca X perché: furto osservato (conf. 0.9, 2 min fa)".
  Se il sistema non sa dirlo, il comportamento è per definizione senza
  motivo agli occhi di Alex, anche se internamente c'era un numero
  sopra soglia.
- **R2.6 Frustrazione, fame, vitalità bassa, punizioni subite non sono
  motivi.** Possono abbassare la soglia di *irritabilità* sociale
  (rifiutare, allontanarsi, chiedere aiuto con più urgenza), mai
  creare da sole un bersaglio lecito.

---

## 3. Extinction burst (e recupero spontaneo, resurgence)

Quando il rinforzo che manteneva un comportamento viene tolto, la
risposta tipica non è il calo immediato: c'è un **burst** iniziale —
frequenza, durata o intensità aumentano, compaiono forme nuove,
emozione e aggressione — poi il calo; più tardi il comportamento può
**ricomparire spontaneamente** (spesso a inizio sessione/giorno) e
comportamenti vecchi possono **risorgere** quando quello nuovo smette
di essere rinforzato [5][6][7]. Due corollari operativi dalla
letteratura ABA: il burst non è un fallimento della procedura, e
**cedere al picco insegna che l'intensità funziona**, rendendo il
comportamento più difficile da estinguere; burst e aggressione sono
meno probabili se l'estinzione è combinata con rinforzo di un
comportamento alternativo [5][7].

Traduzione in NPC Life — dove aspettarsi burst "di sistema", anche
senza psicologia simulata, perché utility + retry + commitment li
producono meccanicamente:

- Lavoro/risorsa abituale sparisce (albero finito, cassa vuota, pecore
  tosate): retry ripetuti sullo stesso target, viaggi a vuoto,
  oscillazione tra alternative quasi pari.
- Il leader smette di assegnare/premiare, un compagno smette di
  condividere: richieste ripetute e crescenti allo stesso NPC.
- Un job viene chiuso dal sistema mentre l'NPC vi era impegnato:
  tentativi di riprendere il vecchio piano (resurgence del piano
  precedente a ogni riavvio/mattina = recupero spontaneo).
- Sotto soglia di vitalità, il ripiego su lavoro semplice fallisce:
  tentativi frenetici e variabili — da non leggere come "ora si impegna,
  lasciamolo fare" né da punire.

Regole:

- **R3.1 Mai estinzione nuda: sempre un'alternativa rinforzata.**
  Quando un'opzione viene rimossa o smette di pagare (target esaurito,
  job chiuso, scorta satura), il sistema offre subito il prossimo passo
  concreto (altro target, altro job dalla task board, lavoro semplice).
  È il DRA (differential reinforcement of alternative behaviour)
  applicato al task board: l'NPC non resta mai senza un'azione lecita
  che "paga" in progresso verificato. Coincide con la regola già
  presente "obiettivo con prossimo passo sempre disponibile".
- **R3.2 Non premiare il picco.** Se dopo N retry frenetici il sistema
  cede (riassegna il job tolto, il compagno condivide sotto pressione,
  il leader annulla l'ordine), si è insegnato che insistere/escalare
  funziona. Le concessioni, se giuste, arrivano per la via normale
  (nuova valutazione ai confini decisionali), non in risposta
  all'intensità.
- **R3.3 Tetti ai retry con jitter e cooldown crescente.** Massimo K
  tentativi sullo stesso (target, metodo), poi blacklist temporanea con
  motivo e metodo alternativo (già in struttura). Il cooldown cresce a
  ogni fallimento: il burst si spegne da solo se non viene alimentato.
- **R3.4 Attendersi il recupero spontaneo.** A inizio giornata, dopo
  sonno e dopo load, vecchi piani/preferenze possono riemergere una
  volta: il sistema li rivaluta ai confini decisionali invece di
  eseguirli o punirli. Un singolo ritorno non è una regressione da
  correggere con punizione; è il comportamento atteso dell'estinzione.
- **R3.5 Assottigliare gradualmente, non tagliare.** Quando un credito/
  bonus va ridotto (es. taratura `vitalityCreditScale`, saturazione di
  una scorta), farlo con decadimento/saturazione morbida (R1.2, R1.4)
  invece che on/off: i tagli netti producono burst e variabilità,
  inclusa l'aggressione indotta [5].

---

## 4. Learned helplessness (impotenza appresa)

Il disegno triadico di Seligman e Maier mostra che non è lo shock a
produrre passività, ma la sua **incontrollabilità**: animali esposti a
eventi avversi che nessuna risposta poteva modificare smettono di
provare anche quando la fuga diventa possibile; la revisione a
cinquant'anni rovescia il meccanismo — la passività è la risposta di
default all'avversità prolungata, ed è il *controllo* a dover essere
imparato [8][9]. Per il design la lezione è doppia: (a) punizioni/
decadimenti che l'NPC non può evitare con nessuna azione disponibile
producono un NPC passivo, e la passività poi si auto-conferma (chi non
prova non scopre che ora funzionerebbe); (b) esperienze di controllo
reale e ripetute sono la cura preventiva.

Dove NPC Life rischia di fabbricarla:

- Obiettivo assegnato impossibile (lana senza pecore, path bloccato dal
  recinto) + timer che scende comunque → "niente di ciò che faccio
  conta". `VITALITA.md` lo ha già disinnescato (pausa + ripiego), ed è
  esattamente la contromisura giusta; va difesa come invariante, non
  come taratura.
- Punizioni ritardate, collettive o imprevedibili (bias negativo a fine
  giornata, malus a tutto il campo per un furto) → incontrollabilità
  percepita anche se il progettista "sapeva" la causa.
- Memoria del fallimento troppo generale: "mining = male", "io sono
  incapace" invece di "quel filone, da quel lato, ieri, era
  irraggiungibile". La riformulazione cognitiva distingue attribuzioni
  permanenti/pervasive/personali (→ impotenza) da temporanee/
  specifiche/situazionali (→ riprova mirata) [9]. In codice è una
  scelta di **scope della chiave di memoria**.
- Spirale della vitalità bassa: rallentamento ×0,85/×0,7 riduce la
  capacità di guadagnare crediti proprio quando servono → più
  decadimento → più rallentamento. È la versione meccanica della
  trappola "punito = più debole = più punito" (§5).

Regole:

- **R4.1 Test di controllabilità per ogni segnale avverso.** Prima di
  introdurre una punizione/decadimento, rispondere per iscritto: quale
  azione *disponibile, raggiungibile e percepibile* dall'NPC lo evita
  o lo interrompe? Se la risposta è "nessuna" o "doveva pensarci
  prima", il segnale è vietato o va accoppiato a pavimento/pausa come
  già fatto per la vitalità.
- **R4.2 Fallimento sempre locale, specifico, temporaneo.** Blacklist e
  bias negativi si chiavano su (target, metodo, contesto) con scadenza;
  mai su intere categorie di lavoro, mai su tratti globali dell'NPC.
  Un successo successivo sullo stesso tipo di compito cancella/riduce
  attivamente il bias negativo (esperienza di controllo), non aspetta
  solo il decay.
- **R4.3 Scala di successi garantiti.** In ogni stato (anche vitalità
  critica, anche dopo fallimenti ripetuti) deve esistere almeno
  un'azione semplice, vicina e quasi certamente completabile che
  produce progresso verificato: è il ripiego di `VITALITA.md`
  generalizzato a principio. Se nemmeno il lavoro semplice si conclude,
  la conclusione corretta è "sistema rotto", non "NPC pigro": pausa
  protettiva + log, come già previsto.
- **R4.4 Niente punizione per fallimenti del sistema.** Pathfinding
  fallito, target sparito, prenotazione scaduta, job impossibile: esito
  tipizzato `FAILED_INVALID`/bloccato con motivo, bias neutro. Punire
  l'NPC per i bug del mondo è la ricetta esatta dell'impotenza — e in
  più nasconde i bug, perché l'NPC smette di riprovare e il sintomo
  sparisce dai log.
- **R4.5 Rompere la spirale basso-stato.** Il rallentamento da vitalità
  bassa non si applica (o si applica ridotto) al viaggio verso il
  lavoro semplice di recupero; in alternativa i crediti del ripiego
  valgono di più sotto soglia. Chi sta affondando deve trovare la
  salita più facile, non più ripida.
- **R4.6 Indicatore di impotenza in debug.** Tentativi/ora e varietà
  delle azioni tentate per NPC: un NPC sano che smette di tentare dopo
  una serie di fallimenti è un allarme di design, non un tratto di
  personalità da accettare in silenzio.

---

## 5. Effetti collaterali della punizione (giochi e AI)

La letteratura comportamentale elenca effetti collaterali regolari
della punizione: reazioni emotive e **aggressione** (anche verso chi
punisce), **fuga ed evitamento** di persona/luogo/compito associati,
**contrasto comportamentale** (il comportamento cala dove è punito e
cresce altrove), **modellamento** (si imita il punire), e la trappola
del **sovrauso**: la punizione ferma subito il comportamento, il che
rinforza chi punisce a punire di più [5][6][7]. Soprattutto, la
punizione **sopprime ma non insegna il comportamento sostitutivo**:
senza un'alternativa rinforzata, alla rimozione della punizione il
comportamento torna [7].

Nei giochi, la stessa dinamica vista dal lato del giocatore: i sistemi
di punizione che lasciano il giocatore più debole dopo la sconfitta
creano spirali (più debole → muore più spesso → più debole) e colpiscono
solo chi sta ancora imparando; la punizione efficace come insegnamento
è immediata, leggibile e attribuibile a una causa precisa, altrimenti
insegna solo "il gioco è ingiusto" [10][11]. Lato AI/RL, la punizione
(reward negativo) ha i suoi hack: evitare di percepire il problema
(il robot pulitore che "chiude gli occhi" invece di pulire è l'esempio
classico in Amodei et al., citato in [2]), evitare l'esplorazione in
generale, o cercare la terminazione dell'episodio per fermare il
decadimento (l'agente Tetris che mette in pausa per sempre per non
perdere [2]).

Traduzioni e regole per NPC Life:

- **R5.1 Punizione = ultima risorsa, piccola, immediata, specifica,
  evitabile, con scadenza.** In quest'ordine di preferenza: (1) masking
  delle azioni illecite, (2) rimozione del guadagno (l'inverso annulla,
  R1.3), (3) saturazione/decadimento, (4) bias negativo piccolo e
  clampato. La morte da vitalità resta l'eccezione estrema già
  circondata di protezioni; nessun'altra punizione dovrebbe avvicinarsi
  a quella scala.
- **R5.2 Sempre accoppiata a un'alternativa che paga.** Ogni "non
  questo" nel bias deve coesistere con un "questo sì" raggiungibile
  nella stessa fascia (R3.1). Punire l'uso di una cassa affollata senza
  un'altra cassa/job disponibile insegna solo a evitare le casse.
- **R5.3 Attenzione all'evitamento di luoghi/persone/compiti.** Se un
  luogo (miniera, cancello, casa del leader) accumula bias negativo da
  eventi diversi, l'NPC lo eviterà in toto: è il condizionamento
  aversivo di contesto [6][7]. Bias negativi ancorati a (luogo, causa)
  con decay, tetto cumulativo per luogo, e mai tali da veto su bisogni
  critici (fasce rigide sopra il bias, già in struttura).
- **R5.4 Niente punizioni collettive o per procura.** Punire il campo
  per il furto di uno, o la famiglia per un membro, è incontrollabile
  per gli altri (§4) e insegna contrasto/modellamento (§2). La
  responsabilità è individuale e attribuita (§8), o non è.
- **R5.5 Contare le punizioni come si contano i crediti.** La trappola
  del sovrauso riguarda anche il progettista: ogni nuovo malus "perché
  così smettono" va giustificato contro R5.1 e misurato sugli effetti
  collaterali (evitamento, passività, aggressione), non solo sul
  comportamento bersaglio. Se i log mostrano bias negativi in crescita
  netta nel campo, il sistema sta punendo troppo, qualunque cosa
  dicano le intenzioni.
- **R5.6 Mai punire l'esplorazione e la curiosità.** Fallire provando
  una rotta/ricetta nuova in condizioni sicure = bias neutro o positivo
  per l'informazione raccolta. Se esplorare costa, l'NPC ottimale è
  quello che non si muove mai dal noto — l'opposto della vita graduale
  voluta da Alex, e un parente stretto dell'hack "chiudi gli occhi".
- **R5.7 Perdono programmato.** Ogni bias negativo decade e viene
  cancellato da successi/riparazioni (restituzione, aiuto, tempo senza
  recidive). Senza perdono, le relazioni e le preferenze si
  fossilizzano al primo incidente e il campo diventa una mappa di
  divieti permanenti: comportamenti "senza motivo" per chi osserva
  settimane dopo.

---

## 6. Motivazione intrinseca: curiosità senza noisy-TV

Nel RL la motivazione intrinseca paga l'agente per novità/sorpresa:
ICM (Pathak et al. 2017) usa l'errore di predizione in uno spazio di
feature controllabili, RND (Burda et al. 2018) l'errore nel copiare una
rete casuale fissa; entrambe danno esplorazione in ambienti a reward
sparso, e il bonus deve essere **esauribile** — decadere a zero quando
lo stato diventa familiare [12][13]. Il fallimento classico è il
*noisy TV*: una sorgente di casualità impredicibile (schermo di rumore)
mantiene il bonus alto per sempre e ipnotizza l'agente [12][13].

Lato umano, l'effetto di **overjustification**: ricompense tangibili
attese per un'attività già interessante riducono l'interesse libero
successivo (meta-analisi Deci, Koestner & Ryan 1999, 128 studi,
d ≈ −0,36 per le ricompense tangibili attese; ricompense inattese
neutre, lode positiva) [14][15]. Per NPC Life non è psicologia da
simulare alla lettera, ma un avvertimento di design: se gioco, socialità
ed esplorazione pagano solo in crediti di vitalità, quando il timer è
pieno quelle attività si spengono — e l'NPC sembra vivo solo da
affamato. Servono drive intrinseci propri (curiosità, gioco dei bambini,
socialità, padronanza di un mestiere) con sazietà propria, nelle fasce
basse della utility, indipendenti dal timer.

Regole:

- **R6.1 Bonus di novità esauribile e ancorato a informazione utile.**
  Nuovo POI verificato (acqua, filone, villaggio, pericolo) paga una
  volta nel drive di curiosità e aggiorna le credenze; la seconda
  visita paga ~0. Coordinate nuove senza contenuto = 0: altrimenti
  l'esplorazione diventa farming di chunk.
- **R6.2 Niente bonus per sorgenti stocastiche (noisy TV di Minecraft).**
  Cascate, fuoco/falò, spawner, redstone clock, mob che si muovono a
  caso, acqua che scorre: novità apparente infinita, informazione zero.
  La curiosità si attacca a *cambiamenti di credenza* (nuovo fatto
  semantico/spaziale), non a stimoli che cambiano.
- **R6.3 Curiosità mascherata e in fascia bassa.** Esplorazione solo
  tra azioni lecite e sicure (mai lava, mai notte fuori senza motivo,
  mai allontanamento oltre il raggio del campo per i bambini), e mai
  sopra bisogni critici/commitment. La curiosità propone, le fasce
  dispongono.
- **R6.4 Sazietà per drive, non solo per bisogno.** Socialità, gioco,
  esplorazione, mestiere preferito hanno contatori di sazietà che
  decadono col tempo vissuto: un NPC sazio di chiacchiere torna al
  lavoro senza bisogno di punirlo per aver socializzato; un NPC a
  digiuno sociale cerca compagnia anche a vitalità piena.
- **R6.5 La lode/riconoscimento sociale è il rinforzo "gratuito".**
  Come la lode nella meta-analisi [14], il riconoscimento del leader/
  compagni può rafforzare un comportamento senza creare una zecca
  farmabile — a patto che sia contingente a un effetto verificato,
  raro, e non convertibile in valuta/crediti.

---

## 7. Shaping potential-based: pagare solo il delta, addebitare il regresso

Ng, Harada & Russell (1999): aggiungere a ogni transizione
`F(s,s') = γ·Φ(s') − Φ(s)`, dove Φ è un potenziale sullo stato,
**non cambia la policy ottimale** (i termini telescopano: lungo una
traiettoria sommano a una costante dipendente solo dallo stato
iniziale, con Φ=0 sugli stati terminali); e vale il viceversa — uno
shaping non esprimibile così *può* cambiare la policy ottimale, cioè
creare loop redditizi [16][17]. L'intuizione operativa: un bonus per
"avvicinarsi" senza addebito per "allontanarsi" rende ottimale
l'avanti-indietro; pagare la *variazione* di un punteggio di stato
rende ogni ciclo a somma ~zero [17].

NPC Life non è un MDP con policy ottimale da preservare — è utility a
fasce + commitment + multi-agente, e Φ cambia quando cambiano standing
order e piani. La garanzia formale quindi non si applica alla lettera.
Si applica però la **disciplina anti-loop**, che è la parte che conta:

- **R7.1 Ogni progresso parziale è un delta di potenziale dichiarato.**
  Definire Φ per i domini che pagano progressi:
  - *Viaggio:* Φ = −(distanza residua lungo il path alla meta
    impegnata). Pagamento ∝ ΔΦ; allontanarsi addebita. (Sostituisce il
    "40 tick per blocco verso l'obiettivo" con la stessa quantità, ma
    simmetrica e ancorata al path, non alla linea d'aria.)
  - *Scorte:* Φ = −Σ deficit pesati rispetto agli standing order.
    Depositare ciò che manca paga; depositare sopra scorta ~0 (R1.4);
    ritirare per uso non impegnato addebita.
  - *Costruzione:* Φ = −(celle di blueprint mancanti pesate).
    Piazzare in cella paga; piazzare fuori blueprint non paga vitalità
    (può pagare drive creativo, in fascia bassa, con sazietà).
  - *Bisogni:* Φ = −(deficit di fame/sonno/salute). Mangiare da sazi
    paga ~0 — coerente con "mangiare/dormire rallentano, non
    ricaricano" già scelto.
- **R7.2 Φ congelato per epoca di commitment.** Se il leader cambia lo
  standing order o il piano a metà job, il potenziale si ridefinisce
  solo ai confini decisionali e il delta dovuto alla ridefinizione non
  paga né addebita nessuno. Altrimenti si può farmare facendo
  ridefinire l'obiettivo (o si viene puniti per una decisione altrui:
  §4).
- **R7.3 Terminale a zero, tetti sempre.** A job chiuso Φ del job si
  azzera senza bonus residui; il pagamento totale da shaping per un job
  è cappato a una frazione del pagamento per il completamento
  verificato, così il progresso parziale aiuta i lavori lunghi (scopo
  dichiarato in `VITALITA.md`) senza poter sostituire la chiusura.
- **R7.4 Lo shaping guida, non comanda.** I delta di potenziale
  alimentano crediti di vitalità e bias piccolo; non entrano come
  punteggio libero nella utility capace di scavalcare fasce o
  commitment. Altrimenti l'NPC sceglierà i job con il Φ più ripido
  invece che quelli necessari — Coast Runners con le buone maniere.

---

## 8. Credit assignment: chi ha causato cosa, e quando

Il problema dell'assegnazione del credito: con esiti ritardati, quali
stati/azioni passate ne sono responsabili? Le eligibility traces
(TD(λ)) distribuiscono il segnale all'indietro lungo la traiettoria
recente con decadimento esponenziale; l'aggiornamento a un passo
propaga invece lentamente, un passo per visita [18]. In un sistema
autoriale come NPC Life non serve apprendere l'assegnazione da zero:
la struttura HTN/job la conosce già. Il pitfall è non usarla e
lasciare che il credito/blame vada all'ultimo attore, al più vicino, o
a chi era in scena per caso (superstizione, §2).

Casi tipici:

- *Casa finita dopo tre giorni:* raccoglitore, crafter e costruttore
  hanno contribuito; pagare solo chi piazza l'ultimo blocco insegna a
  tutti a voler essere l'ultimo e a non raccogliere mai.
- *Cibo in cassa mangiato da un affamato:* il credito è di chi ha
  raccolto/depositato, non della cassa né di chi passava.
- *Danno durante una lite:* blame all'iniziatore attribuito, non a chi
  si è difeso né al compagno vicino.
- *Job fallito per target sparito:* nessun blame (§4, R4.4); credito
  parziale per i toil verificati completati prima del fallimento.

Regole:

- **R8.1 Ledger causale degli eventi rilevanti.** Ogni evento che paga/
  punisce registra: causa (job/toil/motivo id), attore, bersaglio,
  effetto verificato, confidenza di attribuzione, scadenza. Bias e
  crediti si aggiornano dal ledger, non da contatori anonimi di
  prossimità. È lo stesso registro che rende leggibili i motivi (R2.5)
  e alimenta il flight recorder già previsto in struttura.
- **R8.2 Credito lungo il grafo del job, con quote.** Al completamento
  verificato, il credito si ripartisce tra i toil del piano (raccolta,
  trasporto, craft, posa, consegna) e tra i partecipanti registrati,
  con decadimento per i contributi vecchi/superati. I progressi
  parziali (§7) anticipano una frazione; la chiusura paga il resto:
  così i lavori lunghi non sono puniti dal ritardo e nessuno deve
  "esserci alla fine" per essere riconosciuto.
- **R8.3 Confidenza bassa = nessun aggiornamento.** Se l'attribuzione
  è incerta (chi ha rubato? chi ha colpito per primo?), si registra
  l'evento come informazione con confidenza, ma bias, rancore e
  punizioni aspettano una soglia. Punire a bassa confidenza fabbrica
  insieme impotenza (§4) e fighting senza motivo (§2).
- **R8.4 Tracce corte e per-contesto, non umore globale.** L'analogo
  delle eligibility traces è un decadimento per (contesto, opzione):
  un successo nel raccogliere legno rafforza "raccogliere legno in
  quel bosco", non "fare cose in generale" né l'umore verso il leader.
  Il consolidamento nel sonno promuove a memoria semantica/sociale
  solo eventi salienti dal ledger, con tetti e decay (già in
  struttura).
- **R8.5 Commitment senza sunk-cost.** La penalità di abbandono che
  cura il thrashing deve essere piccola, e **azzerata** quando
  l'abbandono è giustificato da esito verificato (impossibile,
  pericoloso, superato da fascia superiore). Altrimenti l'isteresi
  diventa perseverazione: l'NPC resta incollato a un job morto per non
  "pagare" l'abbandono — impotenza auto-inflitta e comportamento
  illeggibile.

---

## 9. Checklist operativa (da usare a ogni nuovo reward/punishment)

Prima di aggiungere un credito, bonus, malus o bias, rispondere a
tutte:

1. **Effetto o gesto?** Paga un effetto verificato nel mondo o un proxy
   ripetibile? (R1.1)
2. **Loop:** qual è il ciclo più economico per farmarlo? Quanto rende
   all'ora rispetto al lavoro vero? L'inverso annulla? (R1.2–R1.5, §7)
3. **Saturazione:** quando smette di pagare? Chi lo decide: deficit
   reale o timer arbitrario? (R1.4, R6.1)
4. **Controllabilità:** l'NPC può evitarlo/ottenerlo con azioni
   disponibili e percepibili? E se il mondo è rotto? (R4.1, R4.4)
5. **Alternativa:** se punisce/spegne qualcosa, quale comportamento
   sostitutivo paga subito? (R3.1, R5.2)
6. **Attribuzione:** chi riceve credito/blame, con quale confidenza,
   lungo quale grafo causale? (R8.1–R8.3)
7. **Scope e scadenza:** chiave locale/specifica? Decay? Perdono?
   Tetto cumulativo? (R4.2, R5.3, R5.7)
8. **Leggibilità:** il debug sa dire perché l'NPC lo sta facendo, in
   una frase con motivo? (R2.5)
9. **Effetti collaterali misurati:** evitamento, passività, aggressione,
   concentrazione dei crediti — non solo il comportamento bersaglio.
   (R1.6, R4.6, R5.5)

Red flag in gioco/log (qualunque una = indagare il segnale, non l'NPC):

- Una sorgente domina i crediti di vitalità di un NPC sano.
- Coppie azione/inverso sullo stesso target (rompi/piazza,
  deposita/ritira, vai/torna).
- Attacchi con motivo assente/scaduto/a bassa confidenza: conteggio
  atteso **zero**, per costruzione (masking), non "pochi".
- Retry in burst sullo stesso target o richieste escalanti allo stesso
  compagno (estinzione in corso: offrire alternativa, non cedere al
  picco, non punire).
- NPC sano che smette di tentare dopo fallimenti (impotenza) o che
  evita in toto un luogo/compito/ persona (evitamento da punizione).
- Comportamento che continua solo finché paga e crolla a timer pieno
  (drive intrinseco mai costruito, §6).

---

## 10. Rapporto con il design attuale

**Già corretti e da difendere come invarianti:**

- Vitalità: crediti da azioni completate + progressi parziali (lavori
  lunghi non puniti), mangiare/dormire rallentano senza ricaricare
  (anti-farming di pasti/sonno), tetti per intervallo su
  depositi/craft, protezioni anti-bug con pausa su obiettivo
  impossibile e pavimento per malati/affamati/viaggiatori (anti-
  impotenza), avvisi mai silenziosi, morte solo con movimento reale
  dimostrato. È, nei termini di questa ricerca, una punizione
  controllabile, evitabile, con alternativa garantita e perdono
  immediato a ogni azione completata: la forma meno patologica
  possibile per un timer di inattività.
- Struttura: fasce rigide sopra utility, commitment con isteresi,
  apprendimento clampato e mascherato tra opzioni sicure, chiusura
  verificata dei job, blacklist temporanea con motivo, combattimento
  solo con ragione registrata. Ognuna di queste scelte chiude una
  delle trappole sopra.

**Gap/rischi residui da chiudere (in ordine):**

1. Crediti di vitalità pagati sul gesto per blocchi/movimento/depositi
   senza delta netto, saturazione da deficit e addebito dell'inverso
   (R1.1–R1.4, §7): è il rischio farming più concreto e visibile.
2. Spirale vitalità bassa → rallentamento → meno crediti (R4.5).
3. Protezioni vitalità potenzialmente "imparabili" se mai esposte al
   bias (R0.2): tenere il canale contabile e quello appreso separati
   per costruzione, non per convenzione.
4. Motivi di combattimento: registro chiuso + confidenza + scadenza +
   de-escalation + leggibilità (R2.1–R2.6) da rendere espliciti quanto
   le protezioni della vitalità.
5. Assenza di drive intrinseci con sazietà propria (R6.4): senza,
   socialità/esplorazione/gioco restano attività "a credito" e si
   spengono a timer pieno.
6. Metriche anti-pitfall in debug (concentrazione crediti, coppie
   inverse, attacchi senza motivo, tentativi/ora): senza misura, ogni
   regola sopra è un'intenzione (R1.6, R4.6, R5.5).

---

## Fonti

[1] Krakovna et al., "Specification gaming: the flip side of AI
ingenuity", Google DeepMind, 2020 —
https://deepmind.google/blog/specification-gaming-the-flip-side-of-ai-ingenuity/

[2] "Reward hacking", Wikipedia (definizione Skalse et al. 2022,
esempi Coast Runners/Lego, robot che chiude gli occhi, Tetris in
pausa) — https://en.wikipedia.org/wiki/Reward_hacking?ref=hackernoon.com

[3] Fernandez & Timberlake, "Superstition revisited: Sex, species, and
adventitious reinforcement", *Behavioural Processes* 2020 (Skinner
1948 e critiche) — https://pubmed.ncbi.nlm.nih.gov/31722232/

[4] "Measuring Preschoolers' Superstitious Tendencies", *Behavioural
Processes* 2012 (contingenze illusorie, rinforzo accidentale) —
https://pmc.ncbi.nlm.nih.gov/articles/PMC3438371/

[5] "H.4 Planning for unwanted effects of reinforcement, extinction,
and punishment" (burst, aggressione indotta, effetti collaterali della
punizione, mitigazioni) —
https://www.usf.ac/learnaba/tco/h-4-mitigating-unwanted-effects/

[6] "G.18 Emotional and elicited effects of behavior-change
procedures" (evitamento, contrasto, modellamento, sovrauso) —
https://www.usf.ac/learnaba/tco/g-18-emotional-and-elicited-effects/

[7] "RBT Task D.6: Secondary effects of extinction and punishment"
(burst, recupero spontaneo, resurgence, non cedere al picco) —
https://rbttestprep.com/rbt-task-list/behavior-reduction/secondary-effects/

[8] Maier & Seligman, "Learned helplessness at fifty: Insights from
neuroscience", *Psychological Review* 2016 (abstract) —
https://pubmed.ncbi.nlm.nih.gov/27337390/

[9] Maier & Seligman 2016, testo completo (disegno triadico,
incontrollabilità, attribuzioni) —
https://ppc.sas.upenn.edu/sites/default/files/learnedhelplessnessat50.pdf?ref=packetsoflight.com

[10] "Influencing Player Behavior", Game Developer (punishment,
negative reinforcement e reward nel design) —
https://www.gamedeveloper.com/design/influencing-player-behavior

[11] "How Punishment Systems Hurt Gameplay", Game Developer (spirali
da punizione, dragonrot di Sekiro) —
https://www.gamedeveloper.com/design/how-punishment-systems-hurt-gameplay

[12] "Curiosity & Intrinsic Motivation in RL" (ICM, RND, noisy TV) —
https://www.reinforcement-learning.com/kb/curiosity-and-intrinsic-motivation

[13] "Reward Shaping & Intrinsic Motivation (Curiosity, RND)" —
https://ronak.sh/learn/topic/reward-shaping-intrinsic-motivation-curiosity-rnd

[14] "Overjustification Effect", GDAD Wiki (Deci, Koestner & Ryan 1999,
128 studi; lode vs ricompense tangibili attese) —
https://gdad.wiki/wiki/game-design/player-psychology/overjustification-effect

[15] "The Overjustification Effect: Lepper's Drawing Study (1973)" —
https://thesubtextofus.com/en/effects/overjustification-effect/

[16] Ng, Harada & Russell, "Policy invariance under reward
transformations: Theory and application to reward shaping", ICML 1999 —
http://ftp.cs.berkeley.edu/~russell/papers/icml99-shaping.pdf

[17] "Potential-based reward shaping" (formula, telescoping, loop
avanti-indietro senza addebito) —
https://algorithm.tamnd.com/potential-based-reward-shaping/

[18] "Expected Eligibility Traces" (credit assignment, TD(λ), tracce
di eleggibilità) — https://ar5iv.labs.arxiv.org/abs/2007.01839

Documenti interni: `VITALITA.md`, `STRUTTURA_INTELLIGENZA.md`
(~/workspace/minecraft_npc_mod/).
