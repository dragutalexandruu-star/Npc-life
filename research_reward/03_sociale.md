# NPC Life — Ricerca reward/punishment 03: sociale

## Reputazione, norme, sanzioni graduate, leader che delega e premia, giustizia riparativa, ostracismo, gossip

> Ambito: design concreto, niente `src/`. Si aggancia a `design_cervello.md`
> Parte A §5.3/§7/§8.4/§9 e Parte B §2/§7 (affinità/fiducia/rispetto,
> reputazione per pubblico, pettegolezzo, costo morale, vergogna, promesse),
> a `design_criminalita.md` §3/§7/§8 (tentazione, indagini, processo,
> redenzione) e al modulo leader di `fix_giro6/A_leader_modulo.md`
> (`LeaderBoard`: elezione con isteresi, vice, delega per idoneità,
> controllo dei fermi, riassegnazione con memoria dei fallimenti).
> Principi ereditati e non negoziabili: vita vera a chunk caricati, niente
> catch-up, niente onniscienza, sobrietà, nessuna glorificazione del
> crimine, performance con tetti duri.

## 0. Tesi in una pagina

Il sistema sociale di NPC Life non deve essere "un numero di reputazione +
una punizione". Deve essere una **catena leggibile**:

```
NORMA condivisa (chiara, legittima)
  → ATTO osservato (o voce con provenienza e confidenza)
    → INCIDENTE registrato (chi, chi ha subito, danno, intenzione,
      giustificazione, prove, testimoni)
      → RISPOSTA GRADUATA (riconoscimento/premio se prosociale;
        richiamo → mediazione → riparazione → perdita di privilegi →
        esclusione temporanea → confinamento/esilio solo se grave)
        → REINTEGRAZIONE (riparazione completata = fedina che si alleggerisce,
          fiducia che può risalire, rituale di rientro)
          → MEMORIA che decade (la persona non è il suo peggior giorno)
```

Tre regole che tengono insieme tutto, e che sono anche la risposta alla
richiesta "senza *motiveless cruelty*":

1. **Nessuna ostilità senza motivo registrato.** Ogni insulto, rissa,
   rifiuto, sanzione o esclusione deve poter rispondere alla domanda
   "perché?" con un incidente, un ricordo o una norma. Se il motore non
   trova un motivo, l'azione ostile non è candidata. La crudeltà gratuita
   non è un tratto: è un bug.
2. **Premiare il comportamento, sanzionare l'atto, mai etichettare la
   persona.** È la distinzione tra vergogna reintegrativa e stigma
   (Braithwaite, §6.3): la prima riduce la recidiva, la seconda la aumenta
   e crea la subcultura criminale che `design_criminalita.md` vuole
   evitare.
3. **Ogni sanzione ha una via d'uscita scritta prima di iniziare.**
   Durata massima, condizione di rientro, chi verifica. Una punizione
   senza percorso di ritorno è ostracismo permanente travestito, e
   l'ostracismo prolungato produce rassegnazione o aggressione, non
   cooperazione (§6.5).

Il leader, in questo disegno, **non è il boia del campo**: è chi delega
bene, distribuisce i compiti sgraditi con equità, riconosce i meriti in
pubblico, media presto e sanziona tardi. La sua autorità è *prestigio*
(competenza riconosciuta) più che *dominanza* (paura): le due strade allo
status sono distinte nella letteratura e producono follower diversi
(§6.4). Un leader che governa con la paura deve funzionare nel gioco —
ma costargli legittimità, fino alla sfida e alla sostituzione.

---

## 1. Cosa già abbiamo (e non va duplicato)

| Pezzo esistente | Dove | Ruolo in questo design |
|---|---|---|
| `SocialRecord`: affinità −100..+100, fiducia 0..100, rispetto 0..100, debiti, max 24 persone | cervello A §5.3 | Base diadica: "cosa penso io di te" |
| Reputazione per pubblico (famiglia, quartiere, commercianti, autorità, banda, player) | cervello B §7.2 | Base pubblica: "cosa pensa di te ciascun gruppo" |
| Pettegolezzo: max 8 voci/NPC, 1 per conversazione, deformazione, decadimento ~7 giorni | cervello B §7.2, A §8.4 | Trasporto della reputazione; qui gli aggiungiamo provenienza/confidenza |
| Valori: onestà, compassione, lealtà, rispetto dell'autorità | cervello B §7.1 | Perché due NPC reagiscono diversamente alla stessa norma |
| Costo morale in utility + vergogna che spinge a riparare | cervello B §7.3, §2.3 | Il freno interno; la sanzione sociale è il freno esterno |
| Tentazione T (pressione − protezione) | cervello B §7.4, criminalità §3 | Chi rischia di violare; la protezione include reputazione da perdere |
| Promesse/impegni max 6, violazione → vergogna + voce | cervello B §7.6 | La norma più quotidiana: mantenere la parola |
| `LeaderBoard`: elezione, vice, delega per ruolo/abilità/vicinanza/carico, cooldown fallimenti | fix_giro6/A | Lo scheletro del leader; qui aggiungiamo equità, riconoscimento, mediazione |
| Indagini, sospetto 0..100, processo, prigione, redenzione | criminalità §7–8 | La scala formale città (v3/v4); qui la scala informale campo (v2) che la precede |

**Il buco che questo documento riempie:** tra "affinità che scende" e
"processo davanti al giudice" non c'è ancora niente. Manca la vita
sociale ordinaria di un campo di 4–12 persone: chi nota che hai lavorato
bene, chi ti richiama se prendi dalla cassa comune senza dire niente,
come si ripara un torto piccolo senza guardie, come il leader evita che
il solito volenteroso si bruci e il solito furbo la faccia franca.
È lì che il player *vede* la società, molto prima della mafia.

---

## 2. Lezioni dai giochi di simulazione

### 2.1 RimWorld — opinione diadica, interazioni casuali, leader rituale

- Ogni colono ha un'opinione degli altri alimentata da tratti, bellezza e
  **interazioni sociali casuali** in prossimità: chiacchiera (+0,66),
  conversazione profonda (+15), sgarbo (−5), insulto (−15), parole
  gentili (+15), con tetti di accumulo e durata ~20 giorni. Opinione
  bassa → più insulti → **rissa sociale** (4% per insulto, 0,5% per
  sgarbo), che può ferire o uccidere; dopo la rissa, esito casuale
  "catartico" (+38 opinione) o "irritante" (−22) [1].
- Con *Ideology*: ruoli formali **Leader** e **Guida morale**, rituali,
  discorso del leader che può riuscire (ispirazione, rispetto) o fallire
  (danno sociale), processo in cui il leader accusa e — se il verdetto è
  colpevole — la punizione avviene "senza conseguenze sociali", vere o
  false che siano le accuse [2][3].

**Da prendere:** opinione come somma di *pensieri* con scadenza e tetto
(già in linea con la nostra memoria episodica); il leader che parla al
gruppo e rischia la faccia; la guida morale separata dal leader.
**Da rifiutare:** l'interazione negativa *casuale* senza motivo — è
esattamente la motiveless cruelty da escludere: in RimWorld due coloni
compatibili possono insultarsi perché il dado ha deciso, e la rissa
"catartica" è un secondo dado. In NPC Life l'insulto richiede un
grievance (torto ricordato, invidia, ubriachezza/fatica come amplificatori,
mai come causa unica) e la riconciliazione richiede un atto (scuse,
riparazione, mediazione), non un tiro di dado. Anche il processo
rimworldiano è un anti-modello utile: se la condanna cancella le
conseguenze sociali *anche quando l'accusa è falsa*, il sistema premia
la delazione strumentale. Da noi le prove contano e l'accusa falsa
ricade sull'accusatore (§5.4).

### 2.2 Dwarf Fortress — giustizia punitiva e spirale dei capricci

- La giustizia DF richiede uno sceriffo/capitano della guardia e punisce
  con scala crescente: **percosse, prigionia, martellate** dell'Hammerer;
  le percosse con armi o al cranio uccidono spesso (bug noti), le pene
  si scontano in sequenza, i crimini non decadono se si ritarda la nomina
  dello sceriffo [4].
- Il sistema emotivo moderno è uno **stress** accumulato da pensieri ed
  emozioni filtrati dalla personalità (~50 faccette, ~30 valori), con
  memorie a lungo termine che rivivono; la vecchia "felicità" produceva
  la famigerata **tantrum spiral**: un nano infelice distrugge e colpisce,
  i testimoni si infeliciscono, la fortezza crolla a cascata. Tarn Adams
  racconta la riprogettazione proprio per domare questa cascata [5][6].

**Da prendere:** pensieri/memorie con valenza filtrata dalla personalità
(già nostro); l'idea che la giustizia sia un *ruolo* con edifici veri
(celle, catene) e non un menu; la consapevolezza che ogni sanzione è
anche un evento emotivo per chi la subisce, chi la esegue e chi guarda.
**Da rifiutare:** la scala punitiva corporea come default e soprattutto
l'assenza di un *freno di cascata*. DF ci insegna il failure mode numero
uno di questo sistema: **sanzione → stress → violazione → sanzione più
dura → stress dei testimoni → nuove violazioni**. NPC Life deve avere
per costruzione: tetto di sanzioni attive per campo, decadimento dei
precedenti, interventi positivi obbligatori quando lo stress sociale di
qualcuno è alto (visita, aiuto, alleggerimento dei compiti), e divieto
di sanzioni che tolgono sonno/cibo/sicurezza — cioè i bisogni che, se
negati, generano la prossima violazione.

### 2.3 Crusader Kings III — opinione, terrore, segreti: due strade al potere

- **Opinione** diadica con modificatori motivati e durate; i vassalli con
  opinione ≥80 non entrano in fazioni contro il signore; doni, feste e
  diplomazia la alzano; la **tirannia** (imprigionare/revocare senza
  motivo) la abbassa per tutti [7][8].
- **Dread** (terrore) 0..100 come controparte dell'opinione: atti
  temibili (esecuzioni, torture) lo alzano, decade nel tempo; chi è
  *Intimidated*/*Terrified* accetta di più e non si ribella — obbedienza
  senza lealtà [9][10].
- **Segreti → hook** (ganci): scoprire un segreto dà leva per forzare
  favori e contratti senza tirannia; il ricatto è una valuta di potere
  [11].
- **Stress** da azioni contro i propri tratti: il compassionevole soffre
  a giustiziare, il giusto soffre a imprigionare senza motivo [7].

**Da prendere:** la separazione netta **opinio­ne ≠ paura** (due numeri,
due politiche, due costi); la tirannia come costo pubblico dell'arbitrio
— punire senza motivo deve costare al punitore, non solo al punito; lo
stress da incoerenza coi propri valori (il nostro costo morale già lo
fa, ma vale anche per il leader che sanziona). **Da rifiutare come
strategia dominante:** in CK3 il terrore è spesso ottimale perché il
gioco non simula bene il costo a lungo termine della paura (fuga dei
talenti, silenzio informativo, vendette generazionali). In NPC Life il
dread deve avere rendimenti decrescenti e costi veri: chi ha paura non
porta cattive notizie al leader (il leader decide cieco), non si offre
volontario, migra appena può, e i figli ricordano. I segreti/hook vanno
tenuti sobri e rari (coerente con criminalità §0): un segreto scoperto
può proteggere o ricattare, ma il ricatto scoperto è esso stesso una
violazione grave della norma di fiducia.

### 2.4 The Sims — scalar senza perché, ma due eccezioni preziose

- Relazioni come **due barre** (amicizia/romance −100..+100, asimmetriche,
  decadimento giornaliero): il sistema sa *quanto*, quasi mai *perché*
  [12].
- Eccezione 1 — **The Sims 2, memorie e gossip**: chi testimonia un evento
  negativo forma un *memory token*; le memorie negative si diffondono per
  pettegolezzo, chi ascolta accumula token di gossip invisibili e può
  ritrasmetterli. È una vera catena testimone → credenza → trasmissione
  di seconda mano, limitata però ai Sim presenti sul lotto caricato [13][14].
- Eccezione 2 — **The Sims 4, Sentiments**: sentimenti direzionali legati
  a esperienze condivise ("tradito dal tradimento", "ammirato per avermi
  salvato la vita"), max 4 per coppia, che si riattivano quando l'altro
  entra nella stanza e decadono nel tempo [15].

**Da prendere:** il token con provenienza (Sims 2) è esattamente il
nostro gossip con `sourceType` e confidenza; i Sentiments sono la
versione leggibile della nostra memoria episodica sociale — etichette
con motivo, poche, direzionali, con scadenza. **Da rifiutare:** la barra
senza perché e il decadimento uniforme: in NPC Life l'affinità decade
ma i fatti restano finché non sono riparati o smentiti; due NPC con la
stessa affinità −30 per motivi diversi (uno derubato, uno solo trascurato)
devono comportarsi diversamente.

### 2.5 Sintesi comparativa

| Meccanismo | RimWorld | Dwarf Fortress | CK3 | The Sims | NPC Life (proposta) |
|---|---|---|---|---|---|
| Opinione | pensieri con tetto/scadenza | pensieri+stress | modificatori motivati | barre senza perché | affinità/fiducia/rispetto + episodi con motivo |
| Conflitto | dado → insulto → rissa | tantrum a cascata | fazioni/schemi | interazioni "cattive" a menu | solo con grievance registrato; mediazione prima della rissa |
| Sanzione | processo che azzera conseguenze | percosse/prigione/martello | prigione, tirannia se ingiusta | nessuna vera | scala graduata riparativa; arbitrio costa al punitore |
| Paura | — | — | dread come valuta | — | dominanza separata dal prestigio, costi a lungo termine |
| Gossip | — | — | segreti/hook | token Sims 2 | token con provenienza, confidenza, diritto di replica |
| Rientro | scadenza pensieri | nessuno | opinione che decade | decadimento barra | riparazione → reintegrazione attiva, fedina che si alleggerisce |
| Leader | discorso, processo | nobili/mandati | signore, stress da tratti | — | delega equa + riconoscimento + mediazione; legittimità misurata |

---

## 3. Architettura proposta (logica pura, per campo)

Tre strutture nuove, tutte cappate, tutte aggiornate a eventi o 1×/giorno
sfalsato — nessun loop per tick, in linea col cervello.

### 3.1 `NormBoard` — le norme del campo

Una norma non è una legge scritta da noi: è una regola che il campo
*riconosce*. Ogni campo nasce con un nucleo universale minimo e ne
aggiunge col crescere (cultura, dimensione, leader, storia).

```java
class Norm {
    byte id;            // NON_RUBARE_COMUNE, CONDIVIDI_EMERGENZA, CONTRIBUISCI,
                        // NON_METTERE_IN_PERICOLO, RISPETTA_PROPRIETA,
                        // MANTIENI_PROMESSE, PROTEGGI_BAMBINI, NON_RICATTARE...
    byte domain;        // PROPRIETA, LAVORO, SICUREZZA, PAROLA, CURA, AUTORITA
    byte severity;      // 1..5 gravità tipica della violazione
    float legitimacy;   // 0..1 quanto il campo la sente propria
    float clarity;      // 0..1 quanto è nota/compresa (nuovi arrivati: bassa)
    int sinceDay;       // da quando vale (periodo di grazia per i nuovi)
}
```

Regole:

- **Nucleo v2 (campo)**: non rubare dalla cassa comune né dalle case;
  in emergenza il cibo comune si condivide; chi può, contribuisce al
  lavoro comune; non mettere in pericolo gli altri (fuoco, mob attirati,
  porte aperte di notte); mantenere le promesse; i bambini non si
  puniscono come gli adulti (mai esclusione, solo richiamo e riparazione
  guidata dai genitori).
- **Legittimità dinamica**: una norma imposta da un leader impopolare o
  applicata solo ai deboli perde legittimità; una norma discussa al falò
  e applicata anche al leader la guadagna. Legittimità bassa → più
  violazioni "in buona fede", più costo per sanzionare, più rischio che
  la sanzione sia percepita come tirannia. È Ostrom applicato: regole
  locali, monitoraggio dei pari, sanzioni graduate, risoluzione dei
  conflitti a basso costo (§6.1).
- **Chiarezza**: chi è arrivato da 2 giorni non può essere sanzionato
  come un veterano per una norma mai annunciata. Il leader annuncia le
  norme nuove al falò (evento visibile, dialogo); prima dell'annuncio,
  solo richiamo informativo. Questo elimina la punizione "a sorpresa",
  che in DF e RimWorld è fonte primaria di ingiustizia percepita.
- **Cultura** (aggancio `design_cultura.md`): parametri di campo
  `strictness` (quanto in fretta si scala), `collectivism` (peso
  dell'appartenenza vs autonomia), `hierarchy` (quanto conta la parola
  del leader vs mediazione tra pari). Stesse norme, climi diversi: un
  campo severo scala in 2 passi, uno indulgente in 4 — ma nessuno salta
  la riparazione.

### 3.2 `Incident` — il fatto, prima del giudizio

Ogni atto socialmente rilevante, prosociale o violante, che supera una
soglia di salienza genera un incidente. È l'unità che alimenta
reputazione, gossip, sanzioni e premi — e il "motivo" obbligatorio di
ogni ostilità.

```java
class Incident {              // max 32 attivi per campo, poi archiviati in cronaca
    long id; int day;
    UUID actor; UUID victim;          // victim può essere il campo (cassa comune)
    byte kind;        // AIUTO, DONO, LAVORO_EXTRA, PROMESSA_MANTENUTA,
                      // FURTO, PROMESSA_ROTTA, INSULTO, AGGRESSIONE,
                      // FREE_RIDING, RICATTO, ACCUSA_FALSA, SALVATAGGIO...
    byte normId;                      // norma coinvolta, o -1 se prosociale
    float harm;                       // 0..100 danno/beneficio stimato
    float intent;                     // -1..1: -1 incidente, 0 negligenza, 1 voluto
    float justification;              // 0..1 fame, difesa, ordine, emergenza
    float evidence;                   // 0..1: 1 visto da testimoni diretti
    byte witnesses;                   // conteggio, non lista infinita
    byte state;       // APERTO, IN_MEDIAZIONE, RIPARATO, SANZIONATO, CHIUSO, SMENTITO
    float repairProgress;             // 0..1
}
```

Regole:

- **Niente incidente, niente sanzione.** E niente insulto/rissa "a
  freddo": l'utility delle azioni ostili verso X richiede un incidente
  aperto con X, un ricordo episodico negativo verso X, o una minaccia
  presente. Invidia e fatica possono *abbassare la soglia*, mai creare
  il motivo dal nulla.
- **Prove graduate**: `evidence` distingue visto / sentito dire /
  sospettato. Sanzioni oltre il richiamo richiedono `evidence ≥ 0,6`
  (testimone diretto o prova materiale: merce segnata, cassa svuotata
  con un solo presente). Sotto soglia: solo domande, sorveglianza
  leggera, mediazione — è lo stesso principio del sospetto 0..100 di
  criminalità §7, portato a scala campo.
- **Intenzione e giustificazione contano quanto il danno.** Rubare pane
  con fame critica (giustificazione alta, intento basso) e rubare
  smeraldi per arricchirsi sono due incidenti diversi anche a parità di
  oggetto — coerente col costo morale cervello B §7.3. La risposta
  sociale deve leggere la stessa differenza, o il player vedrà NPC
  "ingiusti" senza capire perché.
- **Anche il bene è un incidente.** Aiuto costoso, dono, promessa
  mantenuta sotto sforzo, salvataggio: registrati con la stessa
  struttura (`harm` negativo = beneficio). Senza questo, il sistema sa
  punire ma non premiare, e la reputazione diventa solo fedina penale.
  La reciprocità indiretta richiede che il bene sia *visibile e
  trasmissibile* quanto il male (§6.2).

### 3.3 `Standing` — reputazione a tre dimensioni, per pubblico

Estensione, non sostituzione, di cervello B §7.2. Per ciascun pubblico
(famiglia, campo/quartiere, commercianti, autorità; banda se esiste)
tre dimensioni indipendenti, perché confonderle produce i paradossi dei
giochi sopra:

| Dimensione | Significato | Sale con | Scende con | Governa |
|---|---|---|---|---|
| **Fiducia** (benevolenza/onestà) | "Non mi fregherà" | promesse mantenute, restituzioni, doni, riparazioni | furti, truffe, promesse rotte, ricatti | credito, prestiti, segreti, accesso a casse/attrezzi, matrimoni |
| **Prestigio** (competenza) | "Sa fare, vale la pena seguirlo/imparare da lui" | lavori riusciti, salvataggi, insegnamento, delega equa del leader | fallimenti pubblici, inettitudine ripetuta | ascolto nelle decisioni, apprendistato, eleggibilità a leader |
| **Appartenenza** (conformità/contributo) | "È uno dei nostri, fa la sua parte" | contributo comune, presenza ai rituali, aiuto in emergenza | free-riding, assenze, violazioni non riparate | inviti, aiuto ricevuto, esclusione se crolla |
| **Timore** (dominanza) — *separato* | "Meglio non contraddirlo" | minacce, punizioni dure, vittorie violente | sconfitte, clemenza visibile | obbedienza immediata, silenzio, fuga appena possibile |

Il timore **non si somma** alle altre tre: un boss mafioso ha timore
alto, prestigio alto *nella banda*, fiducia bassa nel quartiere,
appartenenza alta nella banda e bassa fuori. Un leader buono ha
fiducia+prestigio+appartenenza alti e timore basso. Se un giorno un
leader accumula timore, il gioco deve mostrarlo come tale ("lo temono",
non "lo rispettano") — è la distinzione prestigio/dominanza resa
leggibile (§6.4).

Aggiornamento: solo da incidenti chiusi o in corso con prove, pesati per
`evidence` e per quanto il pubblico ne è venuto a sapere (testimoni +
gossip arrivato). **La reputazione è ciò che il pubblico crede**, può
sbagliare, e si corregge con fatti nuovi e smentite — già detto in
cervello A §7, qui reso operativo. Decadimento lento verso il neutro
(emivita ~30 giorni vissuti) *solo se non ci sono incidenti aperti*:
chi ha riparato torna pulito in settimane, non resta marchiato a vita;
chi non ripara resta segnato finché l'incidente è aperto.

---

## 4. Premi: riconoscere senza comprare

La letteratura sui premi è un avvertimento: ricompense tangibili attese
e contingenti possono *erodere* la motivazione intrinseca, mentre il
feedback positivo specifico la rafforza (meta-analisi di 128 studi,
Deci, Koestner & Ryan 1999) [16]. Tradotto in design: **niente salario a
cottimo per ogni atto buono** ("+1 smeraldo ogni tronco in cassa" crea
NPC che lavorano solo se pagati e si offendono quando il premio cessa).
Premi sociali, specifici, in parte inattesi, che aumentano autonomia e
status invece di comprare obbedienza.

### 4.1 Scala del riconoscimento (dal quotidiano allo straordinario)

| Livello | Premio | Quando | Effetto meccanico |
|---|---|---|---|
| R1 | **Grazie specifico** ("Hai portato il legno prima della pioggia, ci hai salvato la serata") | atto prosociale visto | gratitudine verso chi ringrazia, affinità +, episodio positivo |
| R2 | **Lode pubblica al falò** (leader o anziano nomina il merito) | contributo rilevante o ripetuto | prestigio/appartenenza +, gossip positivo con provenienza |
| R3 | **Fiducia pratica**: accesso ad attrezzi migliori, cassa, credito, chiavi | fiducia alta sostenuta | nuove azioni sbloccate; è il premio che si *usa* |
| R4 | **Autonomia e scelta**: primo a scegliere compito/turno, esenzione rotante dai compiti sgraditi | contributo equo nel tempo | utility lavoro +, invidia gestita dalla rotazione visibile |
| R5 | **Ruolo e mentorship**: maestro, vice, responsabile di un'area, insegnante | prestigio + fiducia alti | status stabile, apprendisti, voce nelle decisioni |
| R6 | **Onore rituale / quota extra dal surplus comune** (festa in suo nome, porzione migliore, oggetto donato dal campo) | salvataggio, impresa fondativa, redenzione completata | episodio biografico, cronaca, reputazione durevole |

Regole anti-abuso:

- **Specificità obbligatoria**: il premio nomina l'atto ("per il tetto
  riparato"), mai generico ("bravo"). È ciò che distingue feedback
  informativo da controllo, ed è ciò che il player può verificare.
- **Budget di lode**: il leader non può lodare tutti sempre (inflazione:
  la lode smette di valere) né sempre gli stessi (favoritismo: vedi
  §5.5). Tetto morbido ~1 lode pubblica/giorno/campo, con memoria di
  chi è stato riconosciuto di recente: chi non è mai nominato pur
  contribuendo accumula un grievance legittimo ("nessuno nota quello
  che faccio") che il leader attento deve intercettare.
- **Surplus, non tassa**: R6 materiale esce solo da surplus comune
  verificato (cassa sopra soglia di sicurezza). Premiare svuotando le
  scorte di sopravvivenza è un incidente di cattiva gestione del leader.
- **Anche il player è premiabile/sanzionabile** con le stesse regole:
  grazie, lode, fiducia pratica (accesso, sconti, informazioni) se
  aiuta; richiamo, prezzi peggiori, diffidenza se ruba o rompe promesse
  — sempre con motivo dichiarato in dialogo, mai malus silenzioso.

### 4.2 Free-riding: il problema che i premi da soli non risolvono

Chi gode della cassa comune, delle mura e della difesa senza contribuire
è il free-rider classico. La ricerca sperimentale mostra che la
cooperazione in beni comuni crolla senza possibilità di sanzione e
fiorisce con essa, spinta da emozioni negative verso i defezionatori
(Fehr & Gächter 2002) [17] — ma anche che la punizione può diventare
**antisociale** (colpire chi contribuisce *troppo*, per invidia o
vendetta) e annullare il beneficio dove le norme civiche sono deboli
(Herrmann, Thöni & Gächter 2008) [18]. Design conseguente:

- Il contributo è **visibile ma non esposto**: il leader sa (registro
  lavori già in `LeaderBoard`: successi/fallimenti verificati), il campo
  percepisce in aggregato. Niente classifica pubblica della vergogna.
- Prima risposta al free-riding: **assegnazione chiara** (spesso è
  confusione, non malizia: il leader delega un compito preciso, con
  scadenza e controllo). Solo il rifiuto ripetuto dopo assegnazione
  chiara diventa incidente.
- Punire chi contribuisce troppo (sabotaggio, derisione del volenteroso)
  è esso stesso violazione della norma di contributo: l'invidia è un
  motivo comprensibile, non una giustificazione.

---

## 5. Sanzioni graduate e giustizia riparativa

### 5.1 La scala (campo v2 → città v3, stessa logica)

| Livello | Risposta | Condizione tipica | Durata / uscita |
|---|---|---|---|
| S0 | **Ignorare / nota privata** | danno minimo, intento ~0, prima volta | — |
| S1 | **Richiamo privato** (leader, anziano o vittima: "La cassa comune si chiede, non si prende") | violazione lieve o norma poco chiara per lui | immediato; se accetta, incidente chiuso con nota |
| S2 | **Mediazione + riparazione concordata**: restituzione, scuse alla vittima, lavoro di riparazione proporzionato | danno riparabile, prove sufficienti, vittima disponibile | fino a riparazione completata (giorni vissuti) |
| S3 | **Riconoscimento pubblico + riparazione** al falò (atto nominato, persona rispettata) + perdita temporanea di un privilegio (niente credito, niente attrezzi pregiati, turno sgradito extra) | recidiva o danno medio, o riparazione rifiutata a S2 | privilegio sospeso 3–7 giorni vissuti, rientro automatico a riparazione fatta |
| S4 | **Lavoro per la comunità / multa in beni** proporzionata, sorveglianza leggera (non accede da solo alla cassa) | danno serio o recidiva dopo S3 | piano con scadenza; verifica del leader/vice |
| S5 | **Esclusione temporanea dai beni sociali** (falò, festa, mercato interno, ruoli) — **mai** da cibo, letto, sicurezza, cure | violazioni ripetute o rifiuto persistente di riparare | 3–10 giorni vissuti, con percorso di rientro scritto e un "garante" (familiare/anziano) |
| S6 | **Confinamento** (prigione città, criminalità §7) o **esilio dal campo** con scorta fino al confine e beni personali | pericolo grave e persistente, violenza seria, o esilio scelto da lui | processo formale; esilio non è una condanna a morte: parte con cibo e attrezzi base |

Principi della scala:

- **Gradualità con memoria**: si sale di un livello per recidiva
  *nell'arco di memoria* (~30 giorni vissuti), si scende di un livello
  per ogni periodo pulito con riparazione completata. Chi ha sbagliato
  una volta da ragazzo e poi ha vissuto bene non riparte da S4 a
  quarant'anni. Sono le sanzioni graduate di Ostrom: lievi all'inizio
  perché gli errori sono comuni e le norme non sempre chiare, credibili
  nell'escalation perché altrimenti la norma è un consiglio [19][20].
- **Proporzionalità doppia**: al danno *e* alla capacità. Una multa che
  affama una famiglia povera crea il prossimo furto (tentazione §3
  criminalità): meglio lavoro di riparazione che debito impossibile.
  Mai sanzioni che tolgono bisogni primari: sono inefficaci, crudeli e
  generano la spirale DF.
- **La vittima ha voce, non veto vendicativo**: può chiedere riparazione,
  accettare scuse, rifiutare l'incontro (allora media il leader). Non
  può esigere una punizione sproporzionata: la vendetta privata è un
  nuovo incidente, non giustizia.
- **Chi sanziona è controllato**: ogni sanzione ≥S3 richiede un secondo
  parere (vice, anziano, guida morale) e viene registrata in cronaca.
  Sanzione senza incidente o senza prove → incidente di abuso a carico
  di chi l'ha inflitta, legittimità del leader giù, possibile sfida.
  È la tirannia CK3 resa meccanica protettiva invece che valuta.
- **Bambini e adolescenti**: tetto S2 (richiamo, mediazione con
  genitori/insegnante, riparazione guidata). L'esclusione di un minore
  è vietata dal sistema, non solo sconsigliata.

### 5.2 Giustizia riparativa: l'incontro che chiude davvero

Per incidenti S2–S4 con vittima identificabile, il percorso preferito
non è "pagare e basta" ma una **conferenza riparativa** in miniatura,
visibile in gioco al falò o in casa della vittima:

1. **Racconto**: la vittima dice il danno (dialogo generato da incidente:
   cosa, quando, cosa le è costato). L'autore ascolta — presenza fisica
   richiesta, è una scena, non un menu.
2. **Riconoscimento**: se vergogna/onestà lo sostengono, l'autore
   riconosce l'atto. Scuse forzate da un NPC senza vergogna suonano
   false e la vittima può non accettarle: l'autenticità è simulata dai
   valori, non garantita dal copione.
3. **Accordo di riparazione**: restituzione + un gesto proporzionato
   (riparare ciò che ha rotto, aiutare la vittima in un compito, lavoro
   comune). Scritto come impegno (cervello B §7.6) con scadenza.
4. **Verifica e rientro**: a riparazione completata, chi ha mediato lo
   dichiara ("Ha rimesso a posto. Per me è chiusa."), l'incidente si
   chiude, la fedina si alleggerisce, gossip positivo di rientro parte
   con la stessa provenienza di quello negativo.

L'evidenza reale: le conferenze riparative faccia a faccia riducono la
recidiva in modo modesto ma significativo e aumentano molto
soddisfazione e senso di sicurezza delle vittime rispetto al processo
ordinario (revisione Campbell, Strang et al. 2013, 10 RCT) [21]. Nel
gioco non ci interessa il coefficiente: ci interessa che **riparare sia
la strategia razionale** anche per l'NPC calcolatore, perché chiude
l'incidente, ferma l'escalation e ricostruisce fiducia più in fretta del
semplice scontare una pena.

### 5.3 Vergogna reintegrativa vs stigma

Braithwaite distingue la disapprovazione che condanna l'atto rispettando
la persona e si chiude col perdono (reintegrativa: meno recidiva) dalla
stigmatizzazione che etichetta la persona come cattiva in modo
permanente (più recidiva, subculture devianti) [22][23]. Regole di
scrittura e di sistema che ne derivano:

- I dialoghi condannano verbi, non identità: "Hai rubato dalla cassa"
  sì; "Sei un ladro" solo da NPC con bassa compassione in un momento di
  rabbia — e anche quello è un atto con conseguenze (grievance).
- Nessun marchio permanente visibile (niente titolo "criminale" a vita,
  niente esclusione ereditaria: i figli non pagano per i genitori —
  criminalità §8 già lo implica, qui è regola dura).
- Ogni chiusura di incidente ha una **frase di rientro** pronunciata da
  qualcuno con standing. Il silenzio dopo la pena è stigma; la parola
  che riaccoglie è reintegrazione.

### 5.4 Accuse false, errori, diritto di replica

- Chi accusa deve portare prove o testimoni; l'accusato può rispondere
  (alibi: era altrove — verificabile da memorie spaziali/testimoni;
  giustificazione; contro-accusa motivata).
- Accusa rivelatasi falsa in buona fede (errore di percezione, gossip
  deformato): scuse e chiusura, nessuna sanzione — punire l'errore
  onesto uccide le denunce vere.
- Accusa falsa strumentale (per invidia, per coprire un proprio furto,
  per eliminare un rivale): incidente grave a carico dell'accusatore,
  fiducia crolla. È il freno alla delazione che RimWorld non ha.
- Errori giudiziari restano possibili (criminalità §7) ma devono essere
  *correggibili*: nuove prove riaprono l'incidente, la riabilitazione
  è pubblica quanto la condanna, e chi ha giudicato male perde
  legittimità. Un sistema che non ammette errori insegna agli NPC che
  la giustizia è lotteria, e la norma perde forza.

### 5.5 Il leader: delegare, premiare, mediare — ed essere giudicato

Estensioni al `LeaderBoard` esistente (che già elegge con isteresi,
delega per idoneità e riassegna i falliti):

**Delegare bene.**
- Ogni assegnazione porta una **ragione dicibile** ("Tu: legno, sei il
  più vicino al bosco e ieri hai finito presto") — estensione naturale
  di `orderTextIt`. Ordini senza ragione abbassano l'obbedienza futura
  degli NPC con alto valore libertà.
- **Equità dei compiti sgraditi**: registro rotazione (chi ha fatto
  notte di guardia, pulizia, trasporto pesante). Assegnare sempre allo
  stesso perché "è bravo" lo brucia; sempre al più debole perché "non
  protesta" è abuso. Il leader che ruota visibilmente guadagna
  legittimità; il favoritismo ripetuto è rilevabile dal sistema
  (concentrazione di compiti buoni/cattivi su parenti/amici) e diventa
  gossip fondato.
- **Carico e recupero**: chi ha fallito per stanchezza/malattia non
  riceve cooldown punitivo ma alleggerimento; il cooldown esistente per
  fallimenti resta per incapacità/inadeguatezza al compito, e va letto
  in dialogo come tale ("Proviamo un altro lavoro"), non come colpa.
- **Credito condiviso**: a lavoro comune riuscito, il leader nomina chi
  ha fatto cosa (R2). Un leader che si prende il merito perde prestigio
  presso chi ha lavorato: gli NPC sanno chi c'era.

**Premiare e sanzionare da leader.**
- Il leader è il primo a dover usare R1/R2 (grazie, lode) e S1/S2
  (richiamo privato, mediazione): la sua giornata tipo è ispezionare,
  assegnare, controllare, *riconoscere* — si aggiunge `RECOGNIZE` e
  `MEDIATE` alla rotazione `Duty` esistente, con priorità a incidenti
  aperti recenti (mediare presto costa poco; mediare tardi costa una
  faida).
- **Separazione dei ruoli quando il leader è parte in causa**: se
  l'incidente coinvolge il leader o i suoi familiari, media/giudica il
  vice o l'anziano/guida morale. Nessuno è giudice di se stesso: è la
  regola che distingue autorità da dominanza.
- **Legittimità misurata**: `legitimacy = f(fiducia media, prestigio,
  equità percepita, incidenti chiusi bene) − f(tirannia: sanzioni senza
  prove, favoritismo, norme imposte senza annuncio)`. Sotto soglia:
  obbedienza lenta, rifiuti motivati, gossip critico, infine **sfida**
  (già prevista: sfidante oltre margine dopo mandato minimo) o
  migrazione dei più scontenti. Sopra soglia: volontari, informazioni
  portate spontaneamente, difesa del leader nel gossip.
- **Costo personale**: sanzionare contro i propri valori costa stress/
  vergogna anche al leader (il compassionevole che esilia soffre; il
  giusto che assolve un colpevole per quieto vivere soffre). Un leader
  non è un algoritmo di enforcement: è una persona con valori che
  esercita un ruolo, e il player deve poterlo leggere.
- **Successione e memoria**: l'ex leader resta vice/anziano con il suo
  standing; la cronaca ricorda come ha governato. I figli del leader non
  ereditano la carica (elezione per punteggio già esistente), ma
  ereditano reputazione familiare — nel bene e nel male, con decadimento.

### 5.6 Ostracismo: l'arma da usare quasi mai, e mai a metà

L'ostracismo — essere ignorati ed esclusi — minaccia bisogni
fondamentali (appartenenza, autostima, controllo, esistenza
significativa); nel breve spinge a conformarsi o ad aggredire, nel
lungo a rassegnazione, alienazione e depressione (modello di Williams)
[24]. Per il design:

- **Forme graduate, mai binarie**: freddezza (saluti brevi, niente
  chiacchiere), esclusione dai rituali (S5), esclusione dai ruoli,
  esilio (S6). Ogni gradino ha durata e rientro; il salto diretto
  all'esilio è riservato a pericolo grave.
- **Mai sui bisogni primari**: cibo comune di emergenza, letto,
  protezione dai mob, cure non si negano a nessuno, nemmeno all'esiliato
  in transito. Oltre che sobrio, è strategico: un NPC affamato ed
  escluso è un futuro bandito alle porte (criminalità §5: le bande
  nascono anche così).
- **Un garante**: durante S5, una persona (familiare, anziano, persino
  il player) mantiene il contatto, verifica la riparazione, annuncia il
  rientro. L'isolamento totale senza canale di ritorno è il gradino che
  produce aggressione o fuga definitiva: il sistema lo vieta come stato
  stabile.
- **Contagio controllato**: escludere qualcuno abbassa anche l'umore di
  chi gli vuole bene; escludere molti in poco tempo è segnale di crisi
  del campo (leader tirannico o norme illegittime), e il sistema deve
  farlo emergere come tale invece di normalizzarlo.

### 5.7 Gossip: il sistema nervoso, con anticorpi

Il gossip è il veicolo della reputazione: consente reciprocità indiretta
senza che tutti si incontrino (image scoring, Nowak & Sigmund 1998: la
cooperazione si sostiene se la probabilità di conoscere l'immagine
dell'altro supera il rapporto costo/beneficio dell'aiuto) [25];
sperimentalmente, il gossip trasmette informazione sociale in modo
efficace e influenza il comportamento anche oltre l'osservazione diretta
— con potenziale manipolativo reale (Sommerfeld et al. 2007) [26].
Dunbar lo lega al legame sociale stesso: parlare degli assenti è come il
grooming per i primati, in forma scalabile [27].

Design (estende cervello A §8.4 / B §7.2):

```java
class GossipToken {           // dentro le max 8 voci/NPC già previste
    long incidentId;          // provenienza: di quale fatto parla
    UUID subject;
    byte valence;             // -100..+100
    float confidence;         // testimone 0.9, 1 passaggio 0.65, 2: 0.45, 3: muore
    byte hops;
    byte sourceKind;          // VISTO, SENTITO_DA_FIDATO, SENTITO, SOSPETTO
    int day;
}
```

- **Provenienza sempre**: "L'ho visto io" ≠ "dicono". In dialogo la
  differenza si sente; nelle decisioni pesa (`confidence × trust` nel
  narratore, già in cervello).
- **Deformazione limitata e direzionale**: a ogni passaggio un dettaglio
  può cadere o la valenza esagerarsi di poco, soprattutto da narratori
  con invidia/rabbia verso il soggetto. Ma il nucleo (chi, cosa) non si
  inventa dal nulla: niente gossip su incidenti mai avvenuti, salvo
  calunnia deliberata di un NPC specifico — che è un suo atto, con
  conseguenze se scoperta (§5.4).
- **Gossip positivo con la stessa infrastruttura**: lodi, salvataggi,
  riparazioni completate viaggiano come i torti. Un sistema dove viaggia
  solo il male produce reputazioni solo negative e NPC cinici.
- **Diritto di replica e smentita**: il soggetto che viene a sapere di
  una voce falsa può chiedere verifica al leader/anziano; la smentita
  viaggia come token correttivo con priorità. Le voci senza conferma
  decadono (~7 giorni, già previsto); i fatti riparati generano voce di
  chiusura che *sostituisce* quella di apertura.
- **Nessuna sanzione da solo gossip**: la voce può far nascere domande e
  sorveglianza, mai una pena. È la linea tra reputazione e linciaggio.
- **Chi spettegola paga un prezzo sociale**: il pettegolo abituale
  (molte voci negative, bassa accuratezza storica) perde fiducia come
  narratore; chi porta notizie vere e utili guadagna standing di
  persona informata e leale. Il gossip manipolativo scoperto è
  violazione della norma di parola.

---

## 6. Fondamenti (perché queste scelte, in breve)

### 6.1 Ostrom: governare i beni comuni senza un poliziotto per abitante
I sistemi durevoli di gestione dei commons condividono: confini chiari,
regole adatte al contesto locale, partecipazione alle regole,
monitoraggio da parte degli utenti stessi, **sanzioni graduate** secondo
gravità e contesto, meccanismi di risoluzione dei conflitti rapidi e a
basso costo, riconoscimento del diritto di organizzarsi, strutture
annidate [19][20]. Mappatura diretta: cassa comune e mura sono il
commons; il monitoraggio è dei pari (testimoni, gossip con provenienza);
la scala S0–S6 è la sanzione graduata; la mediazione al falò è la
risoluzione a basso costo; campo → paese → città è l'annidamento.

### 6.2 Reciprocità indiretta e image scoring
Aiutare chi ha aiutato altri sostiene la cooperazione tra non parenti se
l'immagine circola [25]. Conseguenza di design: il bene deve essere
*osservabile e raccontabile* (incidenti prosociali, lode pubblica,
gossip positivo), altrimenti l'NPC generoso è solo più povero. E
l'immagine deve distinguere la defezione giustificata (rifiutare aiuto a
chi ha tradito) da quella ingiustificata, pena il crollo del sistema
per errori di valutazione — il nostro `justification` serve anche a
questo.

### 6.3 Braithwaite: vergogna reintegrativa vs stigma
Vedi §5.3 [22][23]. È il fondamento della regola "condanna l'atto,
riaccogli la persona" e della frase di rientro obbligatoria.

### 6.4 Prestigio vs dominanza
Due vie allo status: dominanza (intimidazione, coercizione, paura) e
prestigio (deferenza liberamente concessa a chi ha competenza e la
condivide), con follower che si comportano diversamente — evitamento e
stress da una parte, attenzione e apprendimento dall'altra (Henrich &
Gil-White 2001 e letteratura successiva) [28][29]. Conseguenza: timore e
prestigio sono numeri separati (§3.3); il leader prestigioso attrae
apprendisti e informazioni, quello dominante ottiene silenzio e fuga.
Entrambi possono governare; solo uno fa crescere il campo.

### 6.5 Ostracismo e bisogno di appartenenza
Vedi §5.6 [24]. L'esclusione è potente proprio perché dolorosa: va
dosata, time-boxata e mai totale.

### 6.6 Punizione costosa e suoi limiti
Senza possibilità di sanzione la cooperazione nei beni comuni crolla;
con essa fiorisce, mossa da emozioni negative verso i defezionatori
[17]. Ma la punizione antisociale (colpire i cooperanti) esiste ovunque
e dove norme civiche e stato di diritto sono deboli annulla il beneficio
[18]. Conseguenza: il sistema deve *legittimare* la sanzione giusta
(norms chiare, prove, proporzione, secondo parere) e *sanzionare la
sanzione ingiusta*. La qualità delle norme decide se la punizione aiuta
o avvelena.

### 6.7 Premi e motivazione
Feedback positivo specifico rafforza; ricompense tangibili attese e
contingenti possono erodere la motivazione intrinseca [16]. Conseguenza:
scala R1–R6 sociale e autonoma prima che materiale (§4).

### 6.8 Giustizia riparativa: evidenza
Conferenze faccia a faccia: recidiva ridotta in modo modesto ma
significativo, vittime più soddisfatte, meno desiderio di vendetta,
meno sintomi post-traumatici (10 RCT, revisione Campbell 2013) [21].
Conseguenza: la riparazione con incontro è il percorso di default
S2–S4, non un optional narrativo.

---

## 7. Scene che il sistema deve produrre (test di leggibilità)

Se queste scene non possono accadere, il design è carta. Se accadono
senza che il player capisca perché, è rumore.

1. **La cassa comune.** Un giovane prende pane extra di notte. Testimone
   lo vede (incidente, evidence alta, giustificazione media: famiglia
   affamata). Leader: richiamo privato S1 + offre lavoro extra e quota
   per la famiglia. Chiuso. Se ripete per rivendere: mediazione S2,
   restituzione, poi S3 con perdita del credito. Il player che parla
   con lui sente la versione giusta per il suo standing: vergogna se
   onesto, giustificazioni se scivola (costo morale cervello B §7.3).
2. **Il volenteroso invisibile.** Una costruttrice ripara sempre tutto e
   nessuno la nomina: grievance da mancato riconoscimento. Il leader
   attento la loda al falò (R2) e le affida un apprendista (R5). Il
   leader distratto la vede smettere di offrirsi, poi migrare.
3. **Il favorito.** Il leader assegna i compiti buoni al cognato e le
   guardie notturne sempre allo stesso. Gossip fondato, legittimità giù,
   rifiuto motivato ("Tocca a qualcun altro, capo"), sfida alla scadenza
   del mandato. Nessuna rissa casuale: una crisi politica leggibile.
4. **La voce falsa.** "Ha rubato lui" viaggia con hops=2, confidence
   bassa. Nessuna sanzione; domande, verifica, alibi dai testimoni,
   smentita che viaggia, calunniatore (se doloso) sanzionato. La
   reputazione del falsamente accusato si corregge in giorni.
5. **Il rientro.** Dopo S5 per furti ripetuti e riparazione completata,
   il garante lo riaccompagna al falò, l'anziano pronuncia la chiusura,
   qualcuno gli passa il cibo per primo. Mesi dopo è guardia: la
   redenzione di criminalità §8 resa visibile in una sera.
6. **Il leader temuto.** Un leader forte punisce duro e in fretta:
   ordine immediato, timore alto, ma nessuno gli porta cattive notizie,
   i giovani migrano, alla prima crisi (attacco, carestia) scopre i
   problemi tardi. Può restare al potere; il campo però non cresce.
   Confronto emergente col campo vicino governato per prestigio.

---

## 8. Invarianti e test (logica pura, stile `tools/` esistente)

Da verificare con test deterministici prima di qualsiasi integrazione,
come già fatto per `LeaderBoard` (73 controlli) e prenotazioni:

1. Nessuna sanzione ≥S2 senza incidente con `evidence ≥ 0,6`.
2. Nessuna azione ostile generata senza grievance/incidente/ricordo
   negativo verso il bersaglio (motiveless cruelty = 0 su N simulazioni).
3. Primo reato lieve (harm basso, intent ≤0) mai oltre S1; minore mai
   oltre S2; bisogni primari mai sottratti da alcuna sanzione.
4. Ogni sanzione ha scadenza e condizione di rientro; a riparazione
   completata l'incidente si chiude e la fedina decade entro il periodo
   di memoria.
5. Recidiva entro memoria scala di un livello; periodo pulito equivalente
   lo fa scendere; nessun marchio permanente dopo chiusura + decadimento.
6. Accusa falsa dolosa sanzionata; accusa falsa in buona fede no;
   smentita corregge la reputazione entro pochi giorni vissuti.
7. Gossip: confidence monotona decrescente con gli hops; nessuna voce
   sopravvive oltre il tetto di passaggi/decadimento; gossip positivo e
   di chiusura usano lo stesso canale.
8. Leader: favoritismo simulato → legittimità in calo misurabile;
   sanzione del leader senza prove → incidente di abuso; leader parte in
   causa → giudizio al vice/anziano, mai a se stesso.
9. Freno di cascata: con stress sociale alto in più membri, il sistema
   riduce nuove sanzioni e attiva interventi positivi; nessuna spirale
   tipo DF in simulazione lunga con carestia + furti.
10. Premi: lode ripetuta alla stessa persona senza atti nuovi perde
    valore (inflazione); contributo mai riconosciuto genera grievance;
    premio materiale mai da scorte sotto soglia di sicurezza.
11. Reputazione per pubblico divergente: stesso NPC, fiducia alta in
    famiglia e bassa tra commercianti dopo truffa ai commercianti.
12. Performance: incidenti ≤32/campo, voci ≤8/NPC (già), audit sociale
    1×/giorno sfalsato, nessun nuovo loop per tick; chunk scaricati =
    pausa totale, nessun decadimento a tempo reale.

Metriche di playtest (da guardare, non da ottimizzare ciecamente):
violazioni/settimana, % incidenti chiusi con riparazione vs sanzione,
tempo medio di rientro, distribuzione dei compiti sgraditi, migrazioni
per scontento, liti con motivo dichiarato / liti totali (deve essere 1).

---

## 9. Fasi e config

- **v2 (campo)**: norme nucleo, incidenti prosociali/violanti leggeri,
  scala S0–S3 + S5 breve, premi R1–R4, gossip con provenienza, leader
  che media e riconosce (`Duty.MEDIATE/RECOGNIZE`), legittimità base.
  Criterio di uscita: le scene 1, 2, 4, 5 accadono e il player sa
  raccontarle.
- **v3 (paese/città)**: S4/S6 formali, guardie/giudice (criminalità §7),
  conferenze riparative con vittima, standing per pubblici allargati,
  R5/R6, sfida al leader/sindaco con campagna di gossip.
- **v4**: fazioni, banda/mafia con standing interno divergente, timore
  come valuta criminale, ricatto/segreti sobri, guerre di reputazione
  tra città.

```properties
socialNormsEnabled=true
gossipEnabled=true            # già previsto cervello B
restorativeJustice=true       # OFF = solo multe/privilegi, niente conferenze
ostracismEnabled=true         # OFF = tetto S4, niente esclusione/esilio
leaderLegitimacy=true         # OFF = leader mai sfidato per malgoverno
sanctionSeverity=normal       # mild|normal|strict (velocità di scala, non crudeltà)
maxOpenIncidentsPerCamp=32
```
Preset Pacifista (criminalità §13): sanzioni cappate a S2, niente
esclusione, mediazione sempre disponibile. Nessun preset abilita
punizioni corporee: non esistono nel sistema, a nessun livello.

## 10. Decisioni per Alex

1. Esilio dal campo (S6) possibile in v2 per pericolo grave, o solo da
   città v3 con processo? (Consigliato: v2 solo esclusione temporanea
   S5; esilio da v3.)
2. Il player può essere mediatore/garante in una conferenza riparativa
   (ruolo attivo) o solo testimone/parte? (Consigliato: garante sì,
   giudice no — non deve diventare il tribunale ambulante.)
3. Standing visibile in dialogo/UI ("Di lui si fidano in pochi") o solo
   deducibile dai comportamenti? (Consigliato: frasi qualitative in
   dialogo, mai numeri — coerente con niente menu-verità.)
4. Leader sfidabile per malgoverno già in v2 o solo con sindaco v3?
   (Consigliato: legittimità e rifiuti in v2, sfida formale quando il
   campo diventa paese.)

---

## Fonti

[1] RimWorld Wiki — Social (opinione, interazioni, risse sociali):
https://rimworldwiki.com/index.php?title=Social&printable=yes
[2] RimWorld Wiki — Roles (Leader, Moral Guide, discorso, processo):
https://rimworldwiki.com/wiki/Roles
[3] Ludeon Studios — Ideology adds social roles and rituals (annuncio):
https://steamcommunity.com/games/294100/announcements/detail/2995440290234300407
[4] Dwarf Fortress Wiki — Justice (sceriffo, percosse, prigione, Hammerer):
https://dwarffortresswiki.org/index.php?title=Justice&curid=31715&oldid=325595
[5] Tarn Adams — Characterization and Emergent Narrative in Dwarf Fortress
(tantrum spiral, sistema di stress, personalità/valori):
https://www.inlibra.com/document/download/pdf/uuid/a94081b2-4fdb-33ef-a1ed-74b6af902fa1
[6] Dwarf Fortress Wiki — Stress:
http://dwarffortresswiki.org/index.php?title=Stress&oldid=267443
[7] SlashKeys — Crusader Kings III Beginner Tips (stress da tratti, tirannia):
https://slashkeys.com/guides/crusader-kings-iii/beginner-tips
[8] GameRant — Crusader Kings 3: How to Handle Factions (opinion ≥80, doni, tirannia):
https://GameRant.com/crusader-kings-3-how-to-handle-factions-guide/
[9] GameRant — Crusader Kings 3: How (and Why) to Gain Dread (Intimidated/Terrified):
https://gamerant.com/ck3-crusader-kings-3-how-why-gain-dread/
[10] Magic Game World — Crusader Kings III Dread Guide:
https://www.magicgameworld.com/crusader-kings-iii-dread-guide/
[11] CK Strategy Hub — CK3 Intrigue Guide: Schemes, Hooks, Secrets, and Murder:
https://ckstrategyhub.com/strategy/intrigue-guide/
[12] The Sims Wiki — Relationship (barre amicizia/romance, decadimento):
https://sims.fandom.com/wiki/Relationship#Inimical
[13] The Sims Wiki — Memories (Sims 2: memory token, gossip che si diffonde):
https://sims.fandom.com/wiki/Memories
[14] StrategyWiki — The Sims 2/Memories (brag, gossip, console, tease):
https://Strategywiki.org/wiki/The_Sims_2/Memories
[15] Carl's Sims 4 Guide — Sentiments:
https://www.carls-sims-4-guide.com/sentiments.php
[16] Deci, Koestner & Ryan (1999), A meta-analytic review of experiments
examining the effects of extrinsic rewards on intrinsic motivation,
*Psychological Bulletin* 125(6): https://psycnet.apa.org/record/1999-01567-001
[17] Fehr & Gächter (2002), Altruistic punishment in humans, *Nature* 415:
https://psycnet.apa.org/record/2003-03785-001
[18] Herrmann, Thöni & Gächter (2008), Antisocial punishment across
societies, *Science* 319: https://pubmed.ncbi.nlm.nih.gov/18323447/
[19] Ostrom (1999), Design Principles and Threats to Sustainable
Organizations that Manage Commons:
https://dlc.dlib.indiana.edu/dlcrest/api/core/bitstreams/b741af75-4871-479e-8d68-e5ebba6d44ae/content
[20] Infrastructure for Sustainability — Design Principles to Sustain the
Commons (sintesi degli otto principi, sanzioni graduate):
https://pressbooks.pub/cisi/chapter/sustaining-the-commons-11/
[21] Strang, Sherman, Mayo-Wilson, Woods & Ariel (2013), Restorative
Justice Conferencing: Effects on Offender Recidivism and Victim
Satisfaction, *Campbell Systematic Reviews* 9(1):
https://econPapers.repec.org/article/wlycamsys/v_3a9_3ay_3a2013_3ai_3a1_3ap_3a1-59.htm
[22] Braithwaite, Ahmed & Braithwaite — Shame, Restorative Justice, and
Crime (vergogna reintegrativa vs stigmatizzazione):
http://johnbraithwaite.com/wp-content/uploads/2016/05/2006_Shame-Restorative-Justice-an.pdf
[23] Braithwaite (2014), Crime in Asia: Toward a Better Future, *Asian
Criminology* 9 (shaming reintegrativo, rituali di reintegrazione):
https://www0.anu.edu.au/fellows/jbraithwaite/_documents/Articles/CrimeInAsia2013.pdf
[24] Williams & Nida (2011), Ostracism: Consequences and Coping,
*Current Directions in Psychological Science* 20(2):
http://nwkpsych.rutgers.edu/~kharber/selectedtopicsinsocialpsychology/READINGS/Williams & Nida. Ostracism.pdf
[25] Nowak & Sigmund (1998), Evolution of indirect reciprocity by image
scoring, *Nature* 393: https://homepage.univie.ac.at/karl.sigmund/Nature98.pdf
[26] Sommerfeld, Krambeck, Semmann & Milinski (2007), Gossip as an
alternative for direct observation in games of indirect reciprocity,
*PNAS* 104: https://www.pnas.org/doi/pdf/10.1073/pnas.0704598104
[27] Dunbar sul gossip come legame sociale e informazione reputazionale,
sintesi in: When Strangers Start to Gossip (Springer):
https://link.springer.com/article/10.1007/s40806-016-0063-7
[28] Henrich & Gil-White, modello dominanza/prestigio, sintesi in:
Prestige and dominance-based hierarchies in naturally occurring groups,
*Royal Society Open Science* 6(5):
https://royalsocietypublishing.org/rsos/article/6/5/181621/95061/Prestige-and-dominance-based-hierarchies-exist-in
[29] Cheng, Tracy, Foulsham, Kingstone & Henrich — dominanza e prestigio
come vie distinte allo status, inquadramento in:
https://www2.psych.ubc.ca/~henrich/pdfs/Leadership_SSHRC Proposal_Final.pdf

*Documenti interni letti: `design_criminalita.md`, `design_cervello.md`
(Parti A/B, sezioni sociali/morali), `fix_giro6/A_leader_modulo.md`.
Nessun file in `src/` toccato.*
