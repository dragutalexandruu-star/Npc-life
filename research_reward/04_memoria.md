# Topic 4 — Memoria, esperienza e generalizzazione sicura

Ricerca deep per NPC Life. Letti: `MEMORIA_SPAZIALE.md`,
`src/main/java/it/alex/npclife/brain/ExperienceMemory.java` (+ grep dei
chiamanti in `NpcBrainComponent.java` / `NpcEntity.java` per verificare
cosa è davvero collegato). Nessuna modifica a `src/`: solo gap e proposte.

## Verdetto in 30 secondi

La **struttura** è già quella giusta (episodi salienti con tetto, decay a
tempo vissuto, fonti LIVED/OBSERVED/TAUGHT/TOLD pesate, luoghi con
successi/fallimenti/vuoti, persone con fiducia asimmetrica, abilità con
ruggine e pavimento, preferenze azione+contesto). I problemi veri sono
tre, in ordine di gravità:

1. **Bug di segno**: fallimenti di `gather` e `work` registrati con reward
   *positivo* (vedi §1.1). L'NPC impara che fallire conviene.
2. **Memoria quasi solo in scrittura**: ~28 chiavi azione+contesto vengono
   scritte, ma `preferenceFor` è letto in **2 soli punti** (`work/day|night`,
   `swim/crossing`); `biasFor` e `feelingAbout` non sono mai chiamati fuori
   dalla classe; `consolidateOnSleep` **non è mai chiamato**;
   `LearningMode.OBSERVED` e `MENTORED` **non sono mai usati**;
   `childhoodInterest`/`geniusDomain` passati sempre `false`,
   intelligenza quasi sempre hardcoded 50/60. Metà del design esiste solo
   sulla carta.
3. **Niente strato semantico e niente generalizzazione**: gli episodi non
   vengono mai distillati in credenze generali ("i lupi in quel bosco
   attaccano", "il ferro sta in basso"); le preferenze sono chiavi piatte
   a match esatto (`gather|lana` non dice nulla su `gather|legno`, e
   `gather|stone` fallito non insegna prudenza su `gather|coal`). O si
   generalizza in modo controllato, o l'esperienza resta aneddoto.

---

## 1. Stato attuale: cosa c'è, cosa è rotto, cosa è morto

### 1.1 Bug verificati nel codice (P0)

| # | Bug | Dove | Effetto |
|---|---|---|---|
| B1 | Fallimento gather: `recordOutcome("gather", label, "work", false, +0.4, ...)` — reward positivo diretto, bypassa il wrapper che mette il segno | `NpcBrainComponent.recordMined` | Preferenza per gather *sale* quando il posto è vuoto |
| B2 | Idem work: `success ? 0.65 : 0.35`, entrambi positivi | `NpcBrainComponent.recordWorkOutcome` | Lavorare male premia quasi quanto lavorare bene; `work|day` è una delle 2 preferenze davvero lette → inquina una decisione reale |
| B3 | `consolidateOnSleep` mai chiamato (grep: solo definizione) | `ExperienceMemory:288` | Il consolidamento nel sonno non esiste in gioco |
| B4 | `OBSERVED`/`MENTORED` mai passati; tutti i chiamanti usano `PRACTICE` | grep su `src/` | Bambini che guardano e mentori non insegnano nulla; il tetto anti-farm osservazione è codice morto |
| B5 | `childhoodInterest=false`, `geniusDomain=false` ovunque; intel 50/60 fissi (solo nuoto/barca usa `family.intelligence`) | chiamanti | Interessi infantili e genio non accelerano nessuna abilità |
| B6 | Tutte le azioni via wrapper (`build`, `craft`, `hunt`, `fight`, `trade`, `move/gate`…) finiscono nella skill `"survival"` | `NpcBrainComponent.recordOutcome` | Una sola skill-contenitore: costruire case rende "bravo a sopravvivere"; `skillEfficiency` letto solo per `"work"`. Aliasing totale = generalizzazione selvaggia già presente, ma invisibile |
| B7 | Alpha preferenze `0.15·(0.6+intel/100)/(1+trials·0.02)`: a 100 prove α≈0.055, a 500 α≈0.015; `trials` non decade mai, il *valore* decade (emivita 21 gg) | `recordOutcome` + `decayPreferences` | **Congelamento**: dopo mesi il valore è tornato ~0 ma α resta minuscolo → l'NPC non reimpara più quel contesto. È la forma tabellare del catastrophic forgetting inverso (perdita di plasticità) |
| B8 | Osservazione (se fosse usata) incrementa `practiceCount` e aggiorna `lastPracticedDay` | `recordOutcome` | Guardare impedirebbe la ruggine come praticare: sbagliato, vedi §7 |
| B9 | Doppio magazzino luoghi: `ExperienceMemory.places` (cap 32) + `SpatialMemory` (cap 48) + bacheca; `recordDanger` scrive in entrambi | entrambe | Doppio conteggio del pericolo (`dangerAt` episodico + pericolo spaziale), due decay da tenere coerenti. Da chiarire chi è proprietario di cosa (proposta §9.4) |
| B10 | Episodi `alwaysMemorable` a bassa intensità (tradimento a intensità 40) hanno emivita base 5 gg | `episodeHalfLife` | Un tradimento "piccolo" svanisce in ~2 settimane mentre un aiuto intenso dura mesi: asimmetria contraria a quella voluta in `feelingAbout` |

### 1.2 Cosa è già buono (da non buttare)

- **Niente catch-up**: orologio `livedDay`, delta clampato 1 gg/chiamata.
  Corretto e coerente con la visione Alex. Ogni proposta sotto lo rispetta.
- **Soglia di salienza** (≥55 o tipi sempre memorabili) + dedup entro 1 gg
  e 4 blocchi con `repetitions` che allunga l'emivita: 0–3 episodi/giorno
  è la scala giusta.
- **Fonti pesate**: TOLD emivita ×0,6 e forza iniziale −0,15; bacheca
  spaziale scala raccontato 0,6. Direzione giusta (source monitoring, §2.3).
- **Pericolo con freschezza separata dal ricordo** (`dangerAt`: il ricordo
  resta per dialoghi/sentimento, il pericolo fresco decade in ~3–9 gg,
  più lento se attacchi ripetuti = "posto maledetto"). Ottima intuizione,
  va estesa (§5.4).
- **Fiducia asimmetrica** (crolla ×0,35, sale ×0,12), gratitudine che
  decade in 10 gg, fiducia verso neutro in 60 gg.
- **Tetti duri + eviction per retention**, serializzazione tollerante,
  query solo ai confini decisionali: performance sana.

---

## 2. Episodico vs semantico: manca il secondo strato

### 2.1 Evidenza

- **Complementary Learning Systems** (McClelland, McNaughton & O'Reilly
  1995): un unico sistema non può insieme assorbire in fretta episodi
  arbitrari ed estrarre lentamente struttura generale — le due cose sono
  in tensione matematica (interferenza catastrofica). La soluzione
  biologica: ippocampo veloce e sparso (episodi specifici), neocorteccia
  lenta e distribuita (struttura semantica), collegati da **replay
  interleaved** durante il consolidamento
  ([paper](https://cseweb.ucsd.edu/~gary/258/jay.pdf),
  [review O'Reilly et al. 2011](https://www.academia.edu/91088013/Complementary_Learning_Systems)).
- **Fuzzy-trace** (Brainerd & Reyna): ogni esperienza lascia una traccia
  *verbatim* (dettagli, fragile) e una *gist* (significato, robusta e
  longeva). Col tempo resta il gist; i dettagli vengono ricostruiti —
  anche sbagliati (falsi ricordi)
  ([overview](https://www.sciencedirect.com/topics/social-sciences/false-memory)).
- **Generative Agents** (Park et al. 2023): memory stream episodico +
  **reflection** periodica che sintetizza osservazioni in credenze di
  livello superiore, riscritte in memoria e recuperabili; retrieval per
  recency + importance + relevance
  ([analisi](https://github.com/alexisolson/somnigraph/blob/HEAD/research/sources/generative-agents.md)).

### 2.2 Gap

Oggi l'NPC ha solo: episodi (verbatim), aggregati persona, preferenze
azione+contesto, luoghi. **Non ha credenze generali**: dopo 5 attacchi di
lupi in boschi diversi non sa "i boschi di notte sono pericolosi"; dopo
10 commerci riusciti con un campo non sa "quel campo è affidabile" se non
come somma di fiducia verso singoli. Quando l'episodio decade o viene
evitto dal cap 32, la lezione sparisce con lui — esattamente ciò che CLS
evita distillando nel semantico prima che l'episodico svanisca.

### 2.3 Proposta: magazzino `Belief` (semantico), cap 48

Record puro, stessa serializzazione primitiva:

```
Belief(subjectKind, subjectKey, predicate, contextKey,
       value -1..1, confidence 0..1, evidenceCount,
       sourceMix (lived/observed/told counts), lastConfirmedDay,
       exceptions)   // es. "tranne quel posto sicuro"
```

Esempi: `(MOB, wolf, DANGEROUS, night)`, `(CAMP, <id>, RELIABLE, trade)`,
`(RESOURCE, iron, FOUND_AT, deep)`, `(PERSON_GROUP, strangers, GENEROUS, -)`,
`(PLACE_TYPE, cave, DANGEROUS, -)`.

Regole di sicurezza (generalizzazione sicura, §5):
- Una credenza nasce **solo** da ≥3 episodi concordi in contesti/tempi
  diversi, o da 1 episodio estremo (intensità ≥90) ma con confidence
  bassa (0,3) finché non confermata.
- `confidence` cresce con evidenze *indipendenti* (giorni/luoghi diversi
  contano più di ripetizioni nello stesso posto — altrimenti 5 attacchi
  dello stesso lupo diventano "tutti i lupi").
- Evidenza contraria non cancella: crea/rafforza un'**eccezione** o abbassa
  confidence (estinzione ≠ cancellazione, §5.3).
- Credenze da TOLD: confidence cappata 0,5 finché non vissute/osservate;
  mai promosse a fatto nei dialoghi ("mi hanno detto che…", non "so che…")
  — source monitoring (Johnson et al. 1993, cit. in
  [false memory overview](https://www.sciencedirect.com/topics/social-sciences/false-memory)).
- Decay lentissimo (emivita 90 gg) ma **mai** sotto il pavimento se
  `evidenceCount` alto: il gist sopravvive al verbatim (fuzzy-trace).

Retrieval: sostituire/affiancare `strongestRecentEpisode` con punteggio
stile Park — `recency × importance × relevance(contesto attuale)` — per
dialoghi, sogni e bias decisionali. Costo: scansione lineare di ≤32+48
record ai confini decisionali, come ora.

---

## 3. Curve di oblio: esponenziale va bene, ma mancano interferenza e recupero

### 3.1 Evidenza

- L'oblio aggregato segue una **legge di potenza** `R = a·t^(−b)` meglio
  dell'esponenziale, soprattutto a lunga distanza: i ricordi vecchi
  decadono sempre più piano (Wixted & Ebbesen 1991; Rubin & Wenzel 1996
  su >200 dataset). L'esponenziale a singola traccia resta difendibile:
  la potenza emerge mescolando tracce con tassi diversi
  ([Kahana 2002](https://memory.psych.upenn.edu/files/pubs/KahaAdle02.pdf),
  [confronto](https://www.mathematicalpsychology.com/Exponential_Forgetting)).
- **Interferenza**: molto oblio è competizione tra ricordi simili, non
  solo tempo (Underwood 1957).
- **Spacing + retrieval practice**: richiamare un ricordo (usarlo,
  raccontarlo) lo rafforza più che riesporlo; ripetizioni spaziate
  battono ripetizioni concentrate (Cepeda et al. 2006, 254 studi;
  Roediger & Karpicke 2006)
  ([sintesi](https://neur.ro/en/spacing-and-retrieval/)).
- ACT-R formalizza: attivazione base `B = ln Σ (t−tᵢ)^(−d)` su tutti gli
  usi passati — ogni recupero aggiunge un termine, l'oblio rallenta
  ([modelli di decay](https://github.com/faizankolega/katra-agentic-memory/blob/HEAD/research/brain-gap-analysis/memory-decay-models.md)).

### 3.2 Gap

Decay attuale: esponenziale a emivita fissa per tipo/intensità/fonte.
Conseguenze: (a) un episodio intenso ma mai più richiamato e uno
raccontato ogni sera al falò decadono uguale; (b) niente interferenza —
100 episodi simili non si disturbano, cadono solo per cap; (c) la coda
lunga manca: a 3 emivite resta 12,5%, a 4 si è sotto soglia 0,08 e si
dimentica del tutto, anche per eventi importanti non "permanent".

### 3.3 Proposta (minima, senza riscrivere tutto)

1. **Stabilità crescente a ogni recupero** (stile FSRS semplificato):
   ogni episodio/credenza/luogo ha `stabilityDays`; quando viene usato
   con successo (luogo rivisitato e trovato buono, episodio raccontato,
   credenza confermata), `stability *= 1.6` se l'ultimo uso era >1 gg fa
   (spacing), `*= 1.15` se stesso giorno (massed vale poco). Decay con
   emivita = stability. Questo approssima la coda a potenza con un solo
   campo in più e rende il falò serale un vero meccanismo di memoria.
2. **Interferenza leggera**: quando entra un episodio molto simile
   (stesso kind+subject, posto diverso) oltre il dedup, i vecchi simili
   perdono 5% di forza; quando il cap è pieno, l'eviction preferisce
   episodi ridondanti (molti simili forti) rispetto a episodi unici.
3. **Pavimento gist**: episodi intensità ≥80 non scendono sotto forza
   0,15 finché non sono stati distillati in una credenza (§2.3); dopo la
   distillazione possono svanire: la lezione resta nel semantico.
4. Correggere B10: emivita base anche per `alwaysMemorable`
   (tradimento/progetto: base 20 gg a prescindere dall'intensità).

---

## 4. Consolidamento nel sonno: esiste il metodo, non il processo

### 4.1 Evidenza

Il sonno **trasforma** la memoria, non la conserva soltanto: durante il
sonno a onde lente le tracce ippocampali vengono riattivate e
ridistribuite; il consolidamento è **selettivo** (privilegia ciò che è
rilevante per piani futuri/emotivamente saliente), estrae il **gist** e
produce conoscenza esplicita da materiale implicito; in parallelo avviene
una **down-selection** (indebolimento globale, restano i più importanti)
(Diekelmann & Born 2010,
[review](https://ilias.unibe.ch/ilias.php?baseClass=ilrepositorygui&cmdNode=yv:oe&cmdClass=ilObjFileGUI&cmd=sendfile&ref_id=3598418);
Born & Wilhelm 2012,
[system consolidation](http://wixtedlab.ucsd.edu/publications/Psych%20218/Born_Wilhelm_2012.pdf)).

### 4.2 Gap

`consolidateOnSleep` non è chiamato (B3) e anche se lo fosse farebbe solo
"+forza agli episodi <1,5 gg, pota sotto 0,08": niente distillazione
semantica, niente replay interleaved (anti-catastrophic, §6), niente
down-selection differenziata, flag `consolidated` che impedisce per
sempre un secondo passaggio (un ricordo richiamato dopo una settimana
dovrebbe poter riconsolidarsi).

### 4.3 Proposta: pipeline notturna a budget fisso

Al risveglio (o all'addormentamento, 1×/giorno vissuto, qualità da
durata/interruzioni del sonno reale in gioco):

1. **Replay selettivo**: top-K episodi del giorno per
   intensità×novità (K=5) + 2 episodi vecchi a rotazione (interleaving
   anti-interferenza). Rafforzo proporzionale a qualità sonno.
2. **Distillazione**: per ogni gruppo di ≥3 episodi concordi
   (subject+predicate), crea/aggiorna credenza semantica (§2.3).
3. **Down-selection**: episodi non selezionati e deboli (<0,2) perdono
   un extra 10%: il sonno dimentica apposta.
4. **Preferenze**: applica un passo di "rehearsal" alle preferenze usate
   quel giorno (stabilità su, §3.3) invece del solo decay passivo.
5. Sonno interrotto/inesistente: pipeline scalata per qualità; 2+ notti
   senza sonno → episodi recenti decadono più in fretta (emivita ×0,7)
   finché non dorme. Visibile in gioco: chi non dorme dimentica e
   sbaglia — comportamento leggibile, non solo numero.

Budget: tutto su liste ≤~150 record, 1×/giorno/NPC sfalsato. Trascurabile.

---

## 5. Generalizzazione e context key: il cuore del topic

### 5.1 Evidenza

- **Identical elements** (Thorndike & Woodworth 1901): il transfer è
  proporzionale agli elementi condivisi tra situazione vecchia e nuova;
  il far transfer è raro e debole, il near transfer è la norma
  (Barnett & Ceci 2002, tassonomia per dimensioni: dominio, luogo, tempo,
  funzione, contesto sociale, modalità)
  ([sintesi](https://skillverket.se/en/method-library/methods/transfer-of-learning/),
  [tassonomia](https://ebrary.net/43634/computer_science/transfer)).
- **Contesto ed estinzione** (Bouton): l'acquisizione generalizza, ma
  l'*estinzione* è specifica del contesto — "qui ora è sicuro" non
  cancella "là era pericoloso"; cambiando contesto la paura ritorna
  (renewal). L'estinzione è nuovo apprendimento inibitorio, non
  cancellazione ([Bouton 2002](https://www.appstate.edu/~steelekm/classes/psy5150/Documents/Bouton2002.pdf),
  [Bouton 2004](https://www.psychologie.uzh.ch/dam/jcr:ece34929-7df2-4ce3-8b29-c3f487dfeac2/Bouton.LearnMem.2004.Extinction.pdf)).
- **RL**: generalizzare = condividere parametri tra stati simili
  (tile coding/coarse coding di Sutton: aggiornamenti locali che toccano
  solo feature attive, così imparare qui disturba poco là)
  ([function approximation](https://mathatlas.app/reinforcement-learning/function-approximation)).
  La forma delle feature decide la forma della generalizzazione: è una
  scelta di design, non un dettaglio.

### 5.2 Gap

Chiavi attuali piatte e incoerenti tra loro: a volte azione+oggetto
(`gather|lana`), a volte azione+luogo (`craft|bench`), a volte
azione+tempo (`work|day`), a volte azione+ruolo (`role|<ruolo>`,
cardinalità aperta!). Match esatto in lettura (2 sole letture, §1).
Risultato: zero transfer dove servirebbe (stone→coal→iron sono lo stesso
gesto), aliasing totale dove non servirebbe (skill `survival`, B6),
nessuna dimensione per bioma/pericolo/strumento/compagnia — proprio le
dimensioni di Barnett & Ceci che decidono se il transfer è lecito.

### 5.3 Proposta: context key strutturate con backoff gerarchico

Come lo smoothing nei modelli linguistici: ogni esperienza aggiorna
**tutti i livelli** della gerarchia, con α decrescente salendo; la
lettura combina i livelli pesati per quantità di evidenza (shrinkage).

```
L3 specifico : gather | iron | cave | night | alone
L2           : gather | ore  | cave
L1           : gather | ore
L0 generale  : gather
```

- Dimensioni fisse e chiuse (enum, niente stringhe libere): azione,
  categoria oggetto (legno/minerale/cibo/animale…), luogo-tipo
  (superficie/grotta/acqua/casa/campo altrui), tempo (giorno/notte),
  sociale (solo/compagnia/estranei), strumento adeguato sì/no.
  Massimo 3 dimensioni attive per chiave L3 per non esplodere i cap.
- Update: α_L3 = α, α_L2 = α·0,5, α_L1 = α·0,25, α_L0 = α·0,1.
  Imparare "ferro in grotta di notte va male" sposta poco "gather in
  generale" e moderatamente "gather minerali".
- Lettura: `valore = Σ wᵢ·vᵢ / Σ wᵢ`, `wᵢ = trialsᵢ/(trialsᵢ+8)` per
  livello specifico, livelli generali con peso cappato: con poca
  evidenza specifica domina il generale (transfer), con molta evidenza
  domina lo specifico (discriminazione). Restituire anche
  `confidence = trials_effettivi/(trials+8)` e `uncertainty`.
- **Estinzione come secondo trace** (Bouton): ogni preferenza/credenza
  negativa forte tiene `inhibition` separata per contesto: esperienze
  sicure in *quel* bosco alzano l'inibizione lì, non cancellano la
  paura generale; in un bosco nuovo la paura ritorna (renewal) ma
  attenuata dalla confidence. In pratica: non sovrascrivere mai un
  valore forte con un singolo esito contrario — è anche la difesa
  anti-catastrophic (§6).

### 5.4 Regole di generalizzazione sicura (non negoziabili)

1. **Asimmetria pericolo/ricompensa**: il pericolo generalizza *largo*
   (un attacco in un bosco → prudenza nei boschi simili), la ricompensa
   generalizza *stretto* (bacche buone qui ≠ bacche buone ovunque).
   Sbagliare in prudenza costa tempo; sbagliare in fiducia costa la vita.
2. **Mai generalizzare attraverso**: dimensione (overworld≠nether),
   confini di sicurezza (fuoco, lava, veleno, acqua profonda/corrente,
   cadute: contesto specifico sempre, transfer solo verso *più*
   prudenza), identità persona (fiducia in A non si trasferisce a B;
   al massimo credenza debole sul gruppo con confidence cappata 0,4).
3. **Pessimismo sotto incertezza per le scelte rischiose**: bias
   decisionale = `valore − k·uncertainty` se l'azione può uccidere/
   ferire; **ottimismo limitato** (`valore + k·uncertainty`, k piccolo)
   solo per esplorazione reversibile (provare un posto nuovo di giorno).
4. **Un esito non fa una regola**: sotto 3 prove indipendenti la
   generalizzazione resta credenza a bassa confidence e non deve mai
   produrre un veto rigido, solo un bias.
5. **Contesto sociale e strumento sono parte della chiave** quando
   cambiano l'esito: nuotare con barca ≠ nuotare; commerciare con
   compagni ≠ da solo; minare con piccone di ferro ≠ a mani nude.
   Molti "fallimenti stupidi" degli NPC sono chiavi che non distinguono
   ciò che conta.

---

## 6. Catastrophic forgetting in un sistema tabellare

Non ci sono pesi neurali da sovrascrivere, ma gli equivalenti funzionali
ci sono tutti:

| Forma classica | Equivalente qui | Difesa proposta |
|---|---|---|
| Sovrascrittura pesi condivisi (McCloskey & Cohen 1989) | Valore singolo EMA per chiave: una serie di esiti contrari cancella anni di esperienza; skill `survival` condivisa da tutto (B6) | α protetto dall'importanza (EWC-like): `α_eff = α/(1+importance)` dove importance = prove×|valore| consolidato; skill separate per dominio (§8) |
| Perdita di plasticità | α→0 con trials infiniti + valore decaduto (B7) | `trials` effettivi con decay (emivita 60 gg): prove vecchie pesano meno nel denominatore di α; pavimento α_min = 0,02 |
| Eviction da cap | Episodio unico importante evitto da 32 episodi recenti banali-ma-intensi | Slot protetti per tipo (≥2 per kind critico: death/betrayal/birth), eviction per ridondanza (§3.3), distillazione prima dell'eviction |
| Interferenza retroattiva | Nuove esperienze simili degradano le vecchie senza traccia | Inibizione separata (§5.3), replay interleaved nel sonno (§4.3) — il replay è la famiglia di rimedi più robusta nel continual learning ([sintesi](https://www.edgepedia.org/catastrophic-forgetting), EWC Kirkpatrick et al. 2017 cit. ibid.) |
| Congelamento da consolidamento | Flag `consolidated` permanente | Riconsolidamento a ogni recupero spaziato (§3.3) |

Principio: **stabilità proporzionale all'evidenza, plasticità mai zero**.
Un veterano cambia idea lentamente ma la cambia; un bambino in fretta (§8).

---

## 7. Apprendimento osservato: progettato, mai collegato

### 7.1 Evidenza

Bandura: servono **attenzione, ritenzione, riproduzione, motivazione**;
si impara anche senza rinforzo diretto, ma il *rinforzo vicario* (vedere
il modello premiato/punito) decide cosa verrà eseguito; modelli simili,
competenti e di status attirano più attenzione e imitazione. Vygotsky/
scaffolding: si impara osservando dentro la **zona di sviluppo
prossimale** — troppo facile non insegna, troppo difficile non è
imitabile. I bambini **overimitano**: copiano anche passi inutili
(Horner & Whiten 2005; Lyons et al. 2007), il che trasmette cultura e
rituali, errori inclusi
([Bandura/Vygotsky](https://www.psychologynoteshq.com/zone-of-proximal-development-observational-learning/),
[social learning infantile](https://vectree.io/c/childhood-social-learning-theory)).

### 7.2 Gap

`OBSERVED`/`MENTORED` morti (B4). E nel design attuale l'osservazione
aggiornerebbe la *preferenza* con lo stesso α della pratica (vedere
qualcuno riuscire = preferire come averlo fatto) e conterebbe come
pratica anti-ruggine (B8): entrambe da correggere prima di collegarla.

### 7.3 Proposta

Evento osservato valido solo se: linea di vista, distanza ≤16,
osservatore non in urgenza (attenzione), modello identificato.
Guadagno skill = base × fattori:
- **Gap ZPD**: massimo se `skill_modello − skill_osservatore ∈ [5, 40]`;
  quasi zero se gap >60 (non capisce) o <0 (già sa).
- **Modello**: ×1,3 genitore/mentore riconosciuto, ×1,2 se il modello
  ha appena avuto successo visibile (rinforzo vicario +), ×0,3 se ha
  fallito (ma allora sale la *prudenza*: preferenza negativa vicaria,
  è così che un bambino impara "l'acqua profonda no" senza affogare).
- **Età**: bambino ×1,5 e overimitazione (copia anche la preferenza di
  contesto inutile → nasce una "abitudine di famiglia" trasmissibile);
  adulto ×0,8 selettivo.
- Tetto giornaliero già presente (1,5/giorno) da mantenere, ma:
  l'osservato crea **skill latente** — il livello sale solo fino a un
  tetto `observedCeiling` (es. 40% del livello del modello) finché non
  pratica davvero; `lastPracticedDay` NON si aggiorna osservando.
- Mentore (`MENTORED` ×1,8) solo con interazione esplicita
  (insegnamento al falò/lavoro affiancato), non per semplice vicinanza:
  altrimenti ogni campo diventa una scuola gratuita permanente.

Questo è anche il canale di **trasmissione culturale** tra generazioni:
ricette, posti, paure e rituali passano senza che ogni bambino debba
ri-scoprire il mondo da zero — ma con errori di copia (confidence <1,
overimitazione) che rendono le culture dei campi divergenti nel tempo.

---

## 8. Transfer: bambini, geni, domini

### 8.1 Evidenza

- Periodi sensibili: allenamento precoce ha effetti strutturali maggiori
  a parità di anni di pratica (musica prima dei 7 anni; Steele et al.
  2013, [J. Neuroscience](http://www.concordia.ca/content/dam/artsci/psychology/penhune/publications/Steele_JNeurosci_13.pdf)).
- Prodigi/geni: non solo pratica — intelligenza generale + abilità
  specifica di dominio + memoria di lavoro eccezionale; il vantaggio è
  **di dominio**, non universale
  ([caso prodigio](https://www.researchgate.net/publication/238799715_An_extraordinary_memory_The_case_study_of_a_musical_prodigy)).
- Transfer: near ≫ far (§5.1); gli esperti trasferiscono la *struttura*
  del problema (high road, astrazione deliberata), non i pattern
  superficiali ([transfer](https://tutorialscenter.com/psychology-of-learning/expertise-transfer)).

### 8.2 Gap

`childhoodInterest ×1,3` e `geniusDomain ×2,2` esistono in formula ma
sono sempre `false` (B5); gli interessi infantili esistono in
`FamilyData.childhoodInterests` ma non parlano con `ExperienceMemory`;
le skill sono 3 contenitori (`survival/work/nuoto`, B6) senza albero di
parentela, quindi il transfer è o totale (survival) o zero.

### 8.3 Proposta

1. **Albero skill con elementi condivisi** (matrice di transfer near):
   `mining → {stone, coal, iron}` transfer 0,6 interno; `woodcutting`
   ↔ `carpentry` 0,3; `swimming` ↔ `boating` 0,4; `combat` ↔ `hunting`
   0,4; tutto il resto ≤0,1. Il transfer alza il *pavimento* e la
   velocità di apprendimento nel dominio vicino, non regala livello:
   `gain × (1 + 0,5·transfer·skill_vicina/100)`.
2. **Bambini**: plasticità alta (α preferenze ×1,5, salienza episodica
   più bassa = ricordano più cose banali), discriminazione bassa
   (generalizzano largo, anche dove non devono → errori infantili
   credibili), periodo sensibile: skill praticata da bambino ha
   pavimento di ruggine 75% del picco invece di 60% e `stability` di
   partenza doppia. Interesse infantile dominante → ×1,3 già previsto,
   da collegare davvero.
3. **Geni** (~4/50 da visione Alex): vantaggio = **astrazione più
   veloce**, non solo gain ×2,2: distillano credenze da 2 episodi invece
   di 3, backoff gerarchico con pesi più alti ai livelli generali
   (high-road transfer), cap episodi +16 (memoria di lavoro), ma
   **solo nel dominio** del genio; fuori dominio normali o peggio
   (overgeneralizzazione: confidence iniziale delle loro credenze
   gonfiata del 20% → a volte hanno torto con sicurezza, e il campo li
   segue: dinamica sociale gratis).
4. **Adulti/anziani**: α cala con l'età vissuta (plasticità), ma
   `importance` protettiva sale (§6): il vecchio capocampo non cambia
   idea per un episodio, e questo è un tratto, non un bug.

---

## 9. Architettura proposta (sintesi implementabile)

### 9.1 Tre strati, tetti invariati in spirito

| Strato | Contenuto | Cap | Decay | Scrittura |
|---|---|---|---|---|
| Episodico | episodi salienti verbatim | 32 (genio 48) | stability-based (§3.3) | evento saliente |
| Semantico | credenze gist con confidence/eccezioni | 48 | emivita 90 gg, pavimento da evidenza | distillazione nel sonno + eventi estremi |
| Procedurale | preferenze gerarchiche + skill ad albero | 96 chiavi (tutti i livelli) / 16 skill | valore emivita 21–60 gg per livello (generale più lento) | ogni esito vero/osservato |

### 9.2 Letture da collegare (chiude il "write-only")

Ogni candidata decisionale interroga: preferenza gerarchica
(valore+confidence+uncertainty), credenze rilevanti per
soggetto/luogo/azione, pericolo ricordato (già c'è), skill fit del
dominio vero (non `survival`). `biasFor` esiste già: va chiamato e
esteso con credenze+incertezza, non riscritto.

### 9.3 Ordine di lavoro consigliato

- **P0 (bug, piccolo)**: segno reward gather/work (B1/B2); α pavimento +
  trials con decay (B7); emivita alwaysMemorable (B10); skill per
  dominio al posto di `survival` (B6, solo rinomina chiavi ai chiamanti).
- **P1 (collegare l'esistente)**: chiamare `consolidateOnSleep` al
  risveglio con qualità sonno reale; leggere preferenze in tutte le
  candidate principali; passare intel/interesse/genio veri;
  `OBSERVED` per bambini che guardano adulti al lavoro (con tetto
  latente §7.3).
- **P2 (generalizzazione sicura)**: context key strutturate + backoff
  (§5.3) con regole §5.4; credenze semantiche + distillazione (§2.3/§4.3);
  stability/spacing (§3.3).
- **P3 (cultura)**: overimitazione, abitudini di famiglia, credenze
  raccontate al falò con source monitoring nei dialoghi, geni che
  insegnano astrazioni (mentore che trasferisce credenze, non solo skill).

### 9.4 Proprietà dei magazzini (chiude B9)

`SpatialMemory` proprietaria unica di luoghi/rotte (personale+bacheca);
`ExperienceMemory.places` deprecato a sola lettura legacy o rimosso con
migrazione tollerante (tag assente = vuoto, come già per i tag nuovi).
Il pericolo vive in un posto solo; gli episodi di pericolo restano
episodi (sentimento/dialogo), il pericolo *operativo* è spaziale.

### 9.5 Test puri da aggiungere (stile esistente `tools/`)

1. Fallimento gather/work abbassa la preferenza (regressione B1/B2).
2. 500 prove + 60 gg di decay → α effettivo ≥ pavimento, reimpara (B7).
3. Backoff: 10 successi `gather|iron|cave`, 0 prove `gather|coal|cave`
   → lettura coal positiva ma confidence < iron; 10 fallimenti coal →
   coal negativa, iron resta positiva (discriminazione).
4. Renewal: paura bosco generalizzata, 5 visite sicure in bosco A →
   bias A neutro, bosco B nuovo ancora prudente.
5. Distillazione: 3 episodi lupo in luoghi/giorni diversi → credenza;
   3 episodi stesso lupo stesso posto → nessuna credenza generale.
6. Sonno: qualità 0 vs 1 → rafforzo/distillazione proporzionali;
   3 notti senza sonno → decay accelerato.
7. Osservato: bambino guarda mentore (gap ZPD ok) → skill sale fino al
   tetto latente, `lastPracticedDay` invariato, ruggine non bloccata.
8. TOLD: credenza da racconto confidence ≤0,5 finché non vissuta.
9. Cap/eviction: episodio death unico sopravvive a 40 episodi banali.
10. Niente catch-up: delta enormi clampati, come ora (regressione).

---

## 10. Fonti

- McClelland, McNaughton & O'Reilly (1995), Complementary Learning
  Systems, *Psychological Review* —
  https://cseweb.ucsd.edu/~gary/258/jay.pdf
- O'Reilly et al. (2011), Complementary Learning Systems, *Cognitive
  Science* — https://www.academia.edu/91088013/Complementary_Learning_Systems
- Wixted & Ebbesen (1991) / Kahana & Adler (2002), power law of
  forgetting — https://memory.psych.upenn.edu/files/pubs/KahaAdle02.pdf
- Decay models / ACT-R base-level —
  https://github.com/faizankolega/katra-agentic-memory/blob/HEAD/research/brain-gap-analysis/memory-decay-models.md
- Diekelmann & Born (2010), The memory function of sleep, *Nat Rev
  Neurosci* — https://ilias.unibe.ch/ilias.php?baseClass=ilrepositorygui&cmdNode=yv:oe&cmdClass=ilObjFileGUI&cmd=sendfile&ref_id=3598418
- Born & Wilhelm (2012), System consolidation of memory during sleep —
  http://wixtedlab.ucsd.edu/publications/Psych%20218/Born_Wilhelm_2012.pdf
- Bouton (2002), Context, ambiguity, and unlearning —
  https://www.appstate.edu/~steelekm/classes/psy5150/Documents/Bouton2002.pdf
- Bouton (2004), Context and behavioral processes in extinction —
  https://www.psychologie.uzh.ch/dam/jcr:ece34929-7df2-4ce3-8b29-c3f487dfeac2/Bouton.LearnMem.2004.Extinction.pdf
- Thorndike & Woodworth (1901) / Barnett & Ceci (2002), transfer —
  https://skillverket.se/en/method-library/methods/transfer-of-learning/ ·
  https://ebrary.net/43634/computer_science/transfer
- McCloskey & Cohen (1989) / Kirkpatrick et al. (2017) EWC, catastrophic
  forgetting e rimedi — https://www.edgepedia.org/catastrophic-forgetting
- Sutton tile/coarse coding, generalizzazione RL —
  https://mathatlas.app/reinforcement-learning/function-approximation
- Park et al. (2023), Generative Agents: memory stream, retrieval,
  reflection — https://github.com/alexisolson/somnigraph/blob/HEAD/research/sources/generative-agents.md
- Cepeda et al. (2006); Roediger & Karpicke (2006), spacing/retrieval —
  https://neur.ro/en/spacing-and-retrieval/
- Brainerd & Reyna fuzzy-trace; Johnson et al. source monitoring —
  https://www.sciencedirect.com/topics/social-sciences/false-memory
- Bandura / Vygotsky ZPD; overimitazione infantile —
  https://www.psychologynoteshq.com/zone-of-proximal-development-observational-learning/ ·
  https://vectree.io/c/childhood-social-learning-theory
- Steele et al. (2013), periodo sensibile e training precoce —
  http://www.concordia.ca/content/dam/artsci/psychology/penhune/publications/Steele_JNeurosci_13.pdf
- Prodigi: intelligenza + skill di dominio + memoria di lavoro —
  https://www.researchgate.net/publication/238799715_An_extraordinary_memory_The_case_study_of_a_musical_prodigy
- Codice letto: `MEMORIA_SPAZIALE.md`,
  `src/main/java/it/alex/npclife/brain/ExperienceMemory.java`,
  chiamanti in `NpcBrainComponent.java` / `NpcEntity.java` (grep
  2026-12-29). Nessun file in `src/` modificato.
