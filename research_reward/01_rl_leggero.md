# RL leggero per NPC Life — Q-learning, bandit contestuali, tracce, decay, utility+learning

> Ricerca Topic 1 (2026-12-29). Vincoli assunti: Fabric 1.21.1, NPC che vivono
> davvero (niente catch-up temporale: si impara solo da esiti vissuti, il decay
> avanza solo con i giorni vissuti), niente LLM esterno, decine di NPC, tick
> budget stretto. Nessuna modifica a `src/` in questa ricerca: qui ci sono
> formule, parametri e raccomandazioni da implementare in un giro successivo.
>
> Documenti locali letti: `ExperienceMemory.java`
> (`recordOutcome`/`preferenceFor`/`biasFor`/`decayPreferences`),
> `DecisionEngine.java` (punteggio, softmax tra candidati vicini),
> `NpcBrainComponent.java` (chiamanti di `recordOutcome`),
> `STRUTTURA_INTELLIGENZA.md` §6 (apprendimento e memoria).

## 0. Verdetto in una pagina

1. **Il sistema attuale è già la cosa giusta, ma va chiamato col suo nome:**
   `Preference(actionKey, contextKey, value, trials, successes, failures)` con
   aggiornamento `value += alpha * (reward - value)` è un **bandit contestuale
   tabulare con media mobile esponenziale (EWMA)**, non Q-learning. Non c'è
   bootstrap `gamma * max_a' Q(s',a')`, non c'è stato successivo: c'è una
   stima del reward medio di un'azione in un contesto grossolano. Per NPC che
   devono sembrare vivi e diversi tra loro, **è esattamente il livello giusto**:
   il Q-learning sequenziale completo è da evitare come controllore della vita
   (vedi §2), al massimo da confinare in micro-problemi chiusi.
2. **Utility AI decide, learning inclina.** L'architettura già scelta in
   `STRUTTURA_INTELLIGENZA.md` §6 — fasce di priorità rigide, utility dentro la
   fascia, apprendimento come *bias clampato* tra opzioni sicure (action
   masking) — è coerente con ciò che funziona nei giochi spediti (§1). Il
   bias attuale (`preferenceBias * 6` punti su una scala ~0–100, con bonus
   critico 30 e margine di cambio impegno 4–20) è ben tarato: può ribaltare
   scelte vicine, non può far saltare un bisogno critico.
3. **I tre buchi veri da chiudere** (dettaglio in §7):
   - la maggior parte delle preferenze è **scritta ma mai letta**: solo
     `work|day/night` e `swim|crossing` sono consultate in decisione; le altre
     (`gather`, `build`, `craft`, `store`, `hunt`, `trade`, …) non cambiano
     nessun comportamento. O si collegano a candidati reali, o non si registrano.
   - il reward è una **magnitudine fissa per tipo di azione** (successo
     `+0.3…+0.9`, fallimento speculare), non un effetto verificato: la
     preferenza converge a una trasformata del tasso di successo, non
     all'utilità dell'azione. Azioni banali ripetibili saturano a positivo.
   - **manca l'esplorazione diretta**: un'azione mai provata vale `0`, come una
     provata e neutra. Softmax tra i top-3 vicini + rumore deterministico
     danno varietà, ma non spingono verso ciò che l'NPC non conosce. Serve un
     piccolo bonus di incertezza tipo UCB, mascherato e clampato (§5).
4. **Eligibility traces: sì, ma come credito causale, non come orologio.**
   Una traccia su "ultime N decisioni" per prossimità temporale attribuirebbe
   meriti a caso (raccogli → deposita → crafta). La forma utile qui è una
   catena di *opzioni* con genitore esplicito (piano → sotto-obiettivi),
   pesi decrescenti normalizzati, massimo ~5 anelli — lo stesso spirito del
   sistema "ultimi 5 piani" di *Black & White* (§1.2, §6).
5. **Decay: quello attuale è sensato, ma è incoerente con `trials`.**
   La preferenza decade con emivita 21 giorni vissuti, però `trials` non
   decade mai: dopo una lunga assenza il valore è ~0 ma `alpha` resta minuscolo,
   quindi l'NPC non può più ri-imparare in fretta. Vanno fatti decadere anche
   i conteggi efficaci (§4.3).

---

## 1. Cosa funziona nei giochi reali (e cosa no)

### 1.1 Il RL "vero" quasi mai diventa l'AI di un gioco spedito

Il RL ha prodotto giocatori sovrumani (OpenAI Five, AlphaStar, GT Sophy), ma
quasi mai è l'AI di un gioco commerciale: inefficienza di campioni (milioni di
partite / mesi di calcolo), non-determinismo (bug non riproducibili),
imprevedibilità ed exploit, non-tarabilità (impara l'ottimo, il designer vuole
un comportamento *interessante e leggibile*), costo di inferenza, divario
simulazione/release. I classici (FSM/BT/utility/script) vincono perché
deterministici, debuggabili, economici e tarabili; il ML paga soprattutto
*offline* (playtesting automatico, modellazione del giocatore, generazione di
contenuti), non come controllo NPC in tempo reale
([RL agents: why they don't ship](https://gamedev-canon.alekseiprikhodko.com/m11-rl-agents.html)).

Le eccezioni confermano la regola e sono istruttive per NPC Life:

- **GT Sophy** (*Gran Turismo 7*) è RL spedito davvero, ma è un avversario
  *curato e opzionale*, non l'AI di default, ha richiesto un laboratorio
  industriale (Sony AI), e le corse sono il dominio ideale per il RL: reward
  chiarissimo (tempo/posizione), fisica stabile, dominio di controllo stretto
  ([fonte](https://gamedev-canon.alekseiprikhodko.com/m11-rl-agents.html);
  [Reinforcement Learning in Gaming](https://www.sqlenium.com/2023/10/19/reinforcement-learning-and-gamification/)).
  Lezione: RL funziona quando il reward è inequivocabile e il dominio è chiuso.
  La "vita" di un NPC è l'opposto: reward ambiguo, dominio aperto.
- **Drivatar** (*Forza*) è *imitation learning* da telemetria umana, non RL
  online per-NPC; e la versione 2023 ha persino rimosso l'apprendimento dallo
  stile degli amici perché funzionava solo se la base giocatori guidava pulito
  ([fonte](https://gamedev-canon.alekseiprikhodko.com/m11-rl-agents.html);
  [AI Drivatars](https://gamermatters.com/ai-drivatars-in-new-forza-motorsport-wont-learn-how-to-drive-like-your-friends-so-they-can-drive-better/)).
  Lezione: anche l'imitazione va filtrata; copiare senza filtri copia anche i
  difetti. In NPC Life: osservare sblocca/rende attraente, poi serve pratica
  (già in `STRUTTURA_INTELLIGENZA.md` §6).

Per NPC Life il punto decisivo è il **budget di campioni vissuti**: un NPC che
vive davvero prende forse decine di decisioni significative al giorno vissuto.
Non ci saranno mai milioni di episodi, e per scelta di design non deve esserci
catch-up. Qualunque metodo che richieda più di ~5–30 ripetizioni per mostrare
un effetto visibile è inutile; qualunque metodo che cambi comportamento in
1–2 ripetizioni è instabile e illeggibile. Questa forbice seleziona da sola
bandit/EWMA con `alpha ≈ 0.1–0.2` (§4) ed esclude Q-learning su stati ricchi.

### 1.2 Apprendimento online spedito: Creatures e Black & White

I due casi storici di apprendimento *online, per-agente, in un prodotto* sono
entrambi sistemi piccoli, vincolati e guidati da drive/bisogni — non RL
generale:

- **Creatures** (1996, Steve Grand): ogni Norn ha una rete neurale piccola
  (~952 neuroni, ~5.000 connessioni, 9 lobi) che si riorganizza in base a
  reward/punizioni legati a drive biologici simulati (fame, paura, dolore);
  le connessioni utili si rafforzano, quelle dannose si atrofizzano, anche
  durante il sonno
  ([The AI of Creatures](https://www.alanzucconi.com/2020/07/27/the-ai-of-creatures/);
  [Creatures: how Norns learn](https://rwnorthpole.com/reels/creatures-norns-neural-network-brains/);
  [Agents from Albia, New Scientist](https://www.newscientist.com/article/1849377-agents-from-albia/)).
  Lezioni: (a) il segnale di apprendimento è **omeostatico** — premia la
  riduzione di un drive, non un punteggio astratto; (b) consolidamento nel
  sonno e atrofia/decay fanno parte del sistema; (c) anche così, i Norn
  "potevano imparare e generalizzare, ma non pensare": l'apprendimento crea
  *abitudini e individualità*, non pianificazione. È esattamente il ruolo
  giusto per le preferenze in NPC Life.
- **Black & White** (2001, Lionhead; AI di Richard Evans): la Creatura impara
  da osservazione del giocatore, lezioni esplicite, rinforzo/punizione e
  pratica autonoma; il postmortem descrive il sistema come "learning, practice
  and reinforcement" per farla "vivere e imparare come un cucciolo sveglio",
  evitando azioni casuali come scorciatoia per sembrare intelligente
  ([Black & White Creature AI](https://androidexperto.com/what-made-black-whites-creature-ai-and-morality-system-so-different/)).
  Il dettaglio più utile per noi è l'**assegnazione del credito**: la Creatura
  ricorda gli **ultimi cinque piani**, ognuno con un punteggio che decade nel
  tempo (piano attivo = 1.0, piano concluso → 0 con una costante per azione);
  la lezione (carezza/schiaffo, totale clampato in [-1, +1]) va al piano con
  punteggio più alto, e aggiorna quattro cose insieme: desiderio, bersaglio,
  oggetto, azione
  ([Inside the creature's mind, part 3: how it learns](https://blog.zanidrak.com/ai/games/black-and-white/2026/10/27/creature-mind-part-3.html)).
  Lezioni: (a) credito su una **finestra corta di piani**, non su tick;
  (b) segnale clampato e con soglia minima (una lezione piccola conta 0.5);
  (c) una singola correzione non cancella una tendenza consolidata: serve
  coerenza ripetuta — cioè `alpha` piccolo e valore che si muove per gradi.

### 1.3 Utility AI: il controllore che si usa davvero

L'utility AI — ogni azione candidata riceve un punteggio da *considerazioni*
normalizzate [0,1] passate per *curve di risposta*, combinate (spesso
moltiplicativamente, così uno zero veta l'azione) — è la linea di Dave Mark
(*Behavioral Mathematics for Game AI*, 2009; Infinite Axis Utility System,
GDC 2013/2015) e sta dietro l'autonomia needs-driven di *The Sims* e gli NPC
di *Guild Wars 2: Heart of Thorns*
([Utility AI](https://narrativegoldmine.com/notes/pages/Utility-AI);
[IAUS — Intrinsic Algorithm](https://www.intrinsicalgorithm.com/techs.php);
[Utility AI, considerazioni e curve](https://aixtoolz.com/utility-ai/)).

Due avvertenze note della pratica IAUS, rilevanti per come si innesta il
learning:

- Moltiplicare molte considerazioni [0,1] penalizza ingiustamente le azioni
  "complesse" (cinque 0.9 → 0.59); si corregge con media geometrica /
  fattore di compensazione
  ([fonte](https://narrativegoldmine.com/notes/pages/Utility-AI);
  [curve e compensazione](https://calculator-toolbox.com/apps/learn/game-ai/utility-ai/)).
  NPC Life usa già una somma pesata additiva con costi sottratti: il problema
  non si pone, e **il bias appreso deve restare additivo e clampato**, mai un
  fattore moltiplicativo che possa vetare o dominare.
- La scelta delle curve (direzione, monotonia, estremi) è il cuore della
  taratura. In `DecisionEngine` le curve sono già le `urgency(...)` con
  esponenti per bisogno: è lì che vive il "carattere" del sistema, non nel
  learning. Il learning deve spostare le scelte *ai margini*, dove due opzioni
  sono entrambe sensate.

### 1.4 Reward hacking: il rischio numero uno, già visibile in piccolo

Lo *specification gaming* — soddisfare la lettera dell'obiettivo senza
raggiungere lo scopo — è documentato in ~60 casi raccolti da DeepMind: la barca
di CoastRunners che gira in cerchio a colpire target che respawnano invece di
finire la gara, il braccio robotico che ribalta il blocco Lego invece di
impilarlo, ecc. È un problema di **design del reward**, non del metodo di
apprendimento
([Specification gaming](https://idvorkin-ai-tools.github.io/ai-safety-field-map/failures/specification-gaming.html);
[Reward hacking](https://phamphutai.com/2026/10/20/reward-hacking/)).

In NPC Life il rischio è attenuato dal clamp (il bias vale al massimo ±6
punti), ma la forma è già presente: se `store|chest` dà sempre `+0.4` a ogni
deposito riuscito e `craft|bench` sempre `+0.5`, la preferenza satura a
positivo per azioni ripetibili a costo quasi zero, indipendentemente dal fatto
che servissero. Finché quelle preferenze non sono lette non succede nulla;
appena le si collega (§7), senza un reward legato a effetti verificati e con
rendimenti decrescenti (§8) si ottiene l'NPC che deposita/crafta in loop
perché "gli piace" — la versione domestica della barca di CoastRunners.

---

## 2. Q-learning tabulare: formula, dove regge, perché qui no (quasi)

Aggiornamento classico (Sutton & Barto):

```
Q(s,a) ← Q(s,a) + alpha * [ r + gamma * max_a' Q(s',a') − Q(s,a) ]
```

Il termine tra parentesi è l'errore TD; il metodo è *off-policy* (impara la
politica greedy mentre si comporta esplorando, tipicamente epsilon-greedy)
([Q-learning](https://ai.tamnd.com/q-learning/)).

Limiti strutturali per NPC Life:

- **Esplosione degli stati.** Una tabella ha un numero per coppia (stato,
  azione) e non generalizza: aggiornare `Q(s,a)` non dice nulla su uno stato
  vicino `s'`. Con `n` feature binarie gli stati sono `2^n`: 10 → 1.024,
  20 → oltre un milione
  ([Tabular RL](https://www.theaicompendium.com/9-RL/tabular-rl.html)).
  Lo "stato" di un NPC (bisogni × inventario × stagione × minacce × relazioni
  × scorte del campo) è astronomico; qualsiasi discretizzazione abbastanza
  grossolana da essere visitata spesso è così grossolana da aliasare situazioni
  opposte (stesso contesto, esiti opposti → valore medio inutile).
- **Campioni.** La convergenza richiede di visitare ogni coppia (s,a)
  indefinitamente spesso. Con decine di decisioni vissute al giorno, una
  tabella anche piccola (200 stati × 6 azioni = 1.200 celle) non si riempie
  mai in una vita NPC ragionevole.
- **Doppio conteggio con l'utility.** Il bootstrap `gamma * max Q(s')`
  rappresenta "quanto varrà trovarsi nello stato successivo". Ma in NPC Life
  quel valore è già rappresentato esplicitamente: bisogni, scorte, sicurezza
  e costi entrano nel punteggio utility di ogni decisione successiva.
  Aggiungere un valore appreso dello stato successivo conta due volte lo
  stesso futuro, con in più il *maximization bias* del `max` su stime rumorose
  (le azioni mai provate o fortunate sembrano migliori di quanto sono).
- **Non-stazionarietà multi-agente.** Gli altri NPC imparano, le risorse si
  esauriscono, il campo cresce: l'ambiente cambia sotto i piedi. Le garanzie
  del Q-learning assumono un MDP stazionario; qui servono metodi che
  *dimenticano* (§4.3), l'opposto della convergenza a `Q*`.
- **Leggibilità.** Un valore Q opaco che ribalta una scelta non si spiega in
  debug né al giocatore ("perché è andato lì?"). Una preferenza
  `gather|log = +0.62 (23 prove)` si spiega.

**Dove il Q-learning tabulare potrebbe avere senso, più avanti:** micro-problemi
chiusi con stato piccolo e reward inequivocabile, sempre come bias clampato e
mai come controllore: es. scelta della postura/distanza in combattimento
(stato: salute propria/nemico, numero nemici, terreno — poche centinaia di
celle), rilanci in una trattativa (stato: round, scarto dal prezzo equo),
scelta di rotta a incroci noti. Parametri sensati in quel caso: `gamma`
0.8–0.9 **per decisione** (non per tick), `alpha` 0.05–0.1 con pavimento,
epsilon mascherato ≤0.05, tabella con tetto e decay. Prima di farlo, però,
va dimostrato che un bandit contestuale sullo stesso problema non basta:
quasi sempre basta, perché in questi micro-problemi l'effetto a lungo termine
è già catturato dal reward dell'opzione completa (opzioni/semi-MDP, §6.1).

Nota sul vocabolario: chiamare "Q" la preferenza attuale crea aspettative
sbagliate (bootstrap, convergenza, ottimalità). In codice e design va chiamata
**preferenza / valore bandit**: stima EWMA del reward medio vissuto.

---

## 3. Bandit contestuale: il modello giusto per le preferenze

Un bandit contestuale osserva un contesto `x`, sceglie un'azione `a`, osserva
solo il reward dell'azione scelta, e impara una politica contesto → azione
([Contextual bandits](https://sid-verma.github.io/posts/contextual-bandits/)).
È esattamente la forma del problema NPC Life: al confine decisionale, dentro
una fascia di priorità, ci sono poche azioni lecite e sicure; l'NPC ne sceglie
una, vive l'esito, e aggiorna la sua inclinazione per la prossima volta in un
contesto simile. Niente stato successivo da valutare: il futuro lo gestisce
l'utility alla decisione dopo.

### 3.1 Contesto: poche dimensioni, vocabolario finito, backoff gerarchico

Il contesto è il punto fragile: troppo fine → ogni cella ha 1–2 prove e non
impara nulla (con tetto 64 preferenze/NPC, le celle fini si evacuano a vicenda);
troppo grossolano → aliasing (impara "lavorare di giorno è bello" anche quando
è affamato, perché il contesto non distingue).

Regole pratiche:

- **Massimo 1–2 dimensioni per chiave**, da vocabolari enum finiti, mai stringhe
  libere, mai coordinate (quelle sono memoria spaziale), mai ID di persona
  (quella è memoria sociale). Esempi buoni: `gather|log`, `gather|stone`,
  `eat|berries`, `eat|cooked_meat`, `work|day`, `social|evening`,
  `trade|food`, `swim|crossing`. Esempi cattivi: `gather|log|winter|hungry|alone`
  (mai abbastanza prove), `move|gate` come preferenza decisionale (è un esito
  di pathfinding, non una scelta tra alternative: va nella memoria spaziale /
  nei costi di rotta, non nel bias di goal).
- **Backoff gerarchico con shrinkage** per generalizzare senza esplodere:
  mantieni sia `value(action, context)` sia `value(action, *)` e leggi

  ```
  pref(a, x) = (n / (n + k)) * value(a, x) + (k / (n + k)) * value(a, *)
  ```

  con `n` = prove efficaci nel contesto, `k ≈ 4–8`. Con poche prove nel
  contesto specifico domina l'esperienza generale con quell'azione; con molte
  prove domina il contesto. Stesso trucco per tassonomie (`gather:wood` →
  `gather:*`, `eat:berries` → `eat:*`): è la generalizzazione povera ma
  onesta che una tabella non ha (§2).
- **Prior di personalità come pseudo-conteggi**, non come pesi permanenti:
  inizializza `value` a un offset da tratti (es. curioso/sociale → `social`
  parte a +0.15) con `n_eff` iniziale 3–5. L'esperienza vissuta può ribaltare
  il prior in ~10 prove; due NPC con gli stessi tratti divergono comunque per
  storia diversa. Se invece il tratto restasse un bonus permanente sommato al
  bias appreso, si conterebbe due volte (il tratto è già nei pesi utility).

### 3.2 Cosa il bandit non deve decidere

Mascheramento prima di tutto: l'esplorazione e il bias valgono **solo tra
azioni già eleggibili e sicure**. L'action masking — rimuovere le azioni
invalide/pericolose dall'insieme selezionabile invece di punirle col reward —
dà una garanzia dura e accelera l'apprendimento, perché l'agente non spreca
prove su azioni senza effetto o vietate
([Action masking, Gymnasium](https://gymnasium.farama.org/tutorials/training_agents/action_masking_taxi/);
[A closer look at invalid action masking](https://www.alphaxiv.org/abs/2006.14171)).
In NPC Life il mascheramento esiste già a tre livelli (fasce rigide in
`NpcBrainComponent`, `hardVeto`/`vetoFactor` e regola emergenza in
`DecisionEngine`): il learning deve restare *dentro* quei livelli, mai
scavalcarli. In particolare: niente bonus di esplorazione su azioni con
rischio alto, di notte fuori riparo, in emergenza, o quando un bisogno critico
è attivo (§5.3).

---

## 4. Aggiornamento, alpha e decay: parametri

### 4.1 L'aggiornamento EWMA attuale, letto con i numeri

Oggi: `alpha = 0.15 * (0.6 + intel/100) / (1 + trials * 0.02)`, valore clampato
in [-1, 1], reward clampato in [-1, 1].

- A `trials = 0`: `alpha` va da 0.09 (intel 0) a 0.24 (intel 100); con i
  chiamanti attuali (intel fissata a 50 o 60) `alpha ≈ 0.165–0.18`. Dopo `n`
  reward uguali `r`, il valore è circa `r * (1 − Π(1 − alpha_i))`: con questi
  numeri, ~5 prove portano a ~60% di `r`, ~10 prove a ~80%, ~20 a ~90%.
  **È la scala giusta**: un'abitudine visibile si forma in giorni/settimane
  vissute, non in un pomeriggio né in un anno.
- Il denominatore `(1 + trials*0.02)` dimezza `alpha` a 50 prove, lo riduce a
  un quinto a 200: l'NPC anziano diventa rigido. Un po' di rigidità è
  caratterizzazione (le abitudini di una vita), ma senza pavimento `alpha`
  tende a 0 e l'NPC non si adatta più a un mondo cambiato (nuovo bioma, nuova
  professione, campo distrutto). I bandit non-stazionari risolvono esattamente
  questo **dimenticando di proposito**: UCB scontato (pesi esponenziali sul
  passato) o finestra scorrevole, perché una media su tutta la storia resta
  ancorata al passato e un reward nuovo la muove di `1/n`
  ([Non-stationary bandits](https://bitbootcamp.com/project?nb=notebooks%2Fcanon%2Fbandits%2Fban-11-nonstationary-solution.reading.ipynb);
  [Discounted/sliding-window UCB](https://arxiv.org/html/2101.08980v1)).
  L'EWMA è già una forma di sconto; il denominatore su `trials` la
  ri-ancora al passato. Raccomandazione: **tetto ai conteggi efficaci e
  pavimento ad alpha**:

  ```
  alpha = clamp(alpha0 / (1 + n_eff / 25), 0.035, 0.25)
  alpha0 = 0.12 * (0.7 + intel/100) * modeFactor   // ~0.14–0.20 tipico
  ```

  Con pavimento 0.035, anche un NPC con 500 prove sposta la preferenza di
  ~3.5% del divario a ogni esito: in 20 esiti contrari cambia idea. È il
  compromesso stazionario/non-stazionario: stabilità senza fossile.
- **Asimmetria negativo/positivo:** le esperienze negative devono pesare un
  po' più di quelle positive a parità di intensità (già fatto per gli episodi
  in `feelingAbout`: tradimento ×2, danno ×1.5). Per le preferenze:
  `alpha_neg ≈ 1.3–1.5 × alpha_pos` solo per azioni con componente di rischio
  (nuoto, caccia, esplorazione, combattimento difensivo); **non** per azioni
  sociali/commerciali, dove un'asimmetria forte crea NPC che dopo due rifiuti
  non parlano/commerciano più con nessuno. In alternativa (o in aggiunta) si
  può rendere asimmetrica la magnitudine del reward: fallimento con danno
  reale = −0.8, successo normale = +0.5 (§8).
- **Il modo di apprendimento deve pesare anche sulla preferenza.** Oggi
  `LearningMode` (PRACTICE/OBSERVED/MENTORED) scala solo il guadagno di skill;
  la preferenza si aggiorna uguale se l'NPC ha vissuto l'esito o l'ha solo
  visto fare a un altro. Osservare un altro che raccoglie con successo non
  deve rendere *a me* piacevole raccogliere quanto farlo: `modeFactor`
  suggerito per la preferenza: PRACTICE 1.0, MENTORED 0.8 (pratica guidata,
  esito mio ma facilitato), OBSERVED 0.3–0.4, con tetto giornaliero analogo a
  quello già presente per le skill osservate (anti-farm da spettatore).
  Inoltre `intelligence` è oggi fissata a 50/60 dai chiamanti: finché non
  arriva il tratto vero dell'NPC, la variazione individuale di `alpha` è
  finta. Va collegata al tratto (e a età/genio nel dominio, come per le skill).

### 4.2 Decay del valore

Oggi: emivita 21 giorni vissuti (`value *= 0.5^(delta/21)`), rimozione se
`|value| < 0.02` e inutilizzata da >30 giorni. È ragionevole per un'abitudine:
dopo 3 settimane senza praticarla vale metà, dopo ~2 mesi un ottavo. Fasce
sensate per tipo:

| Tipo di preferenza | Emivita suggerita | Note |
|---|---|---|
| Gusto/abitudine (cibo, lavoro, socialità) | 14–28 giorni vissuti | 21 attuali vanno bene |
| Avversione da pericolo (nuoto, luogo) | valore: 21–42 giorni; ma il *pericolo fresco* resta nella memoria spaziale con emivita 3–4 giorni (già così) | la paura di un luogo deve svanire in fretta, la prudenza generica più piano |
| Preferenza da trauma/episodio saliente | non nel bandit: episodio permanente/semipermanente | il bandit non è il posto dei traumi |

Il decay deve avanzare **solo col tempo vissuto** (`advanceLivedDays` già lo
fa, con delta clampato a 1 giorno per chiamata): un NPC in un chunk scaricato
o lontano dal giocatore non deve "dimenticare" mentre non vive. Questo è
coerente col divieto di catch-up e va protetto da test (§9).

### 4.3 Decay dei conteggi (il buco attuale)

`trials`, `successes`, `failures` crescono per sempre. Conseguenze: `alpha`
crolla (§4.1), un eventuale bonus UCB (§5) sparisce per sempre anche se
l'ambiente è cambiato, e l'evizione (`|value|*10 + trials − età*0.2`) premia
celle antiche e inutili. Correzione: conteggi **efficaci** che decadono come
il valore, con emivita un po' più lunga (es. 30 giorni vissuti):

```
n_eff *= 0.5^(delta / 30)      // idem successes_eff, failures_eff
```

e usare `n_eff` ovunque oggi si usa `trials` per alpha/evizione/bonus.
I conteggi interi storici possono restare per statistiche/dialoghi ("ho
raccolto legno cento volte"), ma non devono governare l'apprendimento.
È la traduzione diretta di discounted-UCB: memoria efficace ~`1/(1−gamma)`
prove recenti, il passato lontano pesa esponenzialmente meno
([fonte](https://bitbootcamp.com/project?nb=notebooks%2Fcanon%2Fbandits%2Fban-11-nonstationary-solution.reading.ipynb)).

Capacità: tetto 64 preferenze/NPC (clamp 8–128) è adeguato se le chiavi sono
poche e sensate (§3.1); con chiavi proliferanti diventa il collo di bottiglia
e l'evizione butta via abitudini vere per far posto a rumore (`move|gate`,
`move|blocked`). Prima si potano le chiavi, poi eventualmente si alza il tetto.
Costo computazionale: lookup O(1) per candidato, decay O(64) una volta al
giorno vissuto: irrilevante rispetto a pathfinding.

---

## 5. Esplorazione vs sfruttamento

### 5.1 Cosa c'è già (e non basta)

`DecisionEngine.pickAmongClose`: tra i top-3 candidati eleggibili entro 8 punti
dal migliore, scelta softmax con temperatura 3 (attivazione alta) o 6 punti —
un candidato a −8 punti ha peso relativo `exp(−8/3) ≈ 0.07` o `exp(−8/6) ≈ 0.26`
rispetto al migliore — più rumore deterministico per candidato
(±~2–4 punti, bucket giornaliero). Questo è **Boltzmann exploration sullo
score utility**: dà varietà leggibile tra opzioni quasi pari e non fa mai
scegliere un'opzione pessima. Ma è esplorazione *cieca rispetto all'incertezza*:
non distingue "mai provato" da "provato 50 volte, mediocre", quindi un'azione
nuova con utility leggermente più bassa può non essere mai provata, e la sua
preferenza resta 0 per sempre. È il classico fallimento del greedy con prime
prove sfortunate
([bandit: greedy/epsilon/UCB/ottimismo](https://shivam2003.com/posts/rlai-2-multi-armed-bandits)).

### 5.2 Le opzioni, con formule

- **Epsilon-greedy:** con probabilità `epsilon` azione casuale tra le eleggibili.
  Semplice, ma esplora a vuoto (anche azioni già note pessime) e in un NPC si
  legge come "ogni tanto fa una cosa a caso senza motivo" — proprio ciò che
  *Black & White* evitava per sembrare intelligente (§1.2). Da evitare come
  meccanismo principale; al massimo `epsilon ≤ 0.02–0.05` solo tra azioni
  discrezionali sicure (tempo libero, gioco dei bambini), dove la casualità
  *è* il comportamento voluto.
- **Inizializzazione ottimistica:** valori iniziali sopra il plausibile, così
  le azioni mai provate attirano finché non deludono
  ([fonte](https://shivam2003.com/posts/rlai-2-multi-armed-bandits)).
  In forma morbida: bonus implicito `+0.1` di preferenza (0.6 punti) per
  azioni sicure mai provate. Funziona solo all'inizio e in ambienti
  stazionari; da solo non ri-esplora quando il mondo cambia. Utile come
  complemento per i giovani/nuovi arrivati, non come soluzione.
- **UCB (optimism in the face of uncertainty):** punteggio
  `value + c * sqrt(ln t / n)` — bonus grande per azioni poco provate, che si
  restringe con le prove
  ([fonte](https://sid-verma.github.io/posts/contextual-bandits/);
  [UCB1](https://zorost.com/signals/how-ai-works/reinforcement-learning)).
  Deterministico, debuggabile ("l'ha provata perché non la conosceva: bonus
  +2.1"), esplora in proporzione all'incertezza. **È la scelta consigliata.**
- **Thompson sampling:** campiona un valore plausibile dalla distribuzione a
  posteriori di ogni azione (con successi/fallimenti già registrati sarebbe
  una Beta(1+S, 1+F)) e sceglie il massimo campionato; esplora in proporzione
  alla probabilità che l'azione sia davvero la migliore, e nelle simulazioni
  classiche batte epsilon-greedy e UCB
  ([fonte](https://ai-in-motion.vercel.app/notes/exploration-and-multi-armed-bandits.html);
  [contextual bandits](https://sid-verma.github.io/posts/contextual-bandits/)).
  Contro per NPC Life: introduce varianza a ogni decisione (flip-flop tra
  decisioni ravvicinate, mitigato dal margine di impegno ma non eliminato),
  è meno spiegabile in debug, e il reward continuo [-1,1] non è un
  successo/fallimento pulito. Tenere come alternativa se UCB risultasse
  troppo "sistematico" (tutti gli NPC provano la novità lo stesso giorno).

### 5.3 Forma consigliata: bonus di incertezza in punti, mascherato

```
bonus(a,x) = curiosityFactor * min(3.5, 1.2 * sqrt( ln(2 + N_ctx) / (1 + n_eff(a,x)) ))
```

dove `N_ctx` = prove efficaci totali tra le azioni concorrenti in quel tipo di
scelta, `n_eff` = prove efficaci di questa azione/contesto (§4.3).
Valori: mai provata con `N_ctx = 20` → `1.2*sqrt(ln22/1) ≈ 2.1` punti;
con 9 prove → ~0.7 punti; con 50 prove → ~0.3 punti. Scala giusta rispetto a
bias preferenza ±6, rumore ±3, margine di cambio 4–20: la novità può vincere
tra pari, non può ribaltare una scelta chiaramente migliore.

`curiosityFactor` da tratti/età: bambini 1.5 (cap 5 punti, solo nel gioco e
nelle scelte sicure — già in `STRUTTURA_INTELLIGENZA.md` §6: "curiosità dei
bambini nel gioco, non nel pericolo"), adulti curiosi 1.0–1.2, prudenti/anziani
0.4–0.7. **Bonus = 0** se: emergenza o bisogno critico attivo, rischio
dell'azione > ~0.25, notte fuori riparo, azione irreversibile/costosa
(costruire, commerciare beni rari, attaccare), o fascia diversa da quella
corrente. L'esplorazione è un lusso da tempi tranquilli: è anche così che si
legge come vita vera invece che come ottimizzazione.

Anti-herding: se tutti gli NPC hanno lo stesso bonus verso la stessa risorsa
nuova, la esauriscono insieme e imparano insieme che "non conviene" (oscillazione
collettiva). Mitigazioni già naturali: prior di personalità diversi (§3.1),
storie diverse, e costo di congestione/esaurimento nell'utility (scorte e
`emptyCount` esistono già nella memoria spaziale). Il bonus UCB per-NPC con
`n_eff` personale aiuta: chi ha già provato smette di essere spinto.

---

## 6. Eligibility traces e credito nel tempo

### 6.1 Prima le opzioni, poi le tracce

Le azioni di un NPC non sono passi primitivi ma **opzioni**: comportamenti
estesi nel tempo con insieme di avvio, politica interna e condizione di
terminazione (raccogli legno, deposita in cassa, costruisci il tetto, vai al
mercato e torna). Il quadro opzioni/semi-MDP di Sutton, Precup & Singh (1999)
dice che scegliere tra opzioni è un semi-MDP: il credito per un esito si
assegna in **un** aggiornamento al livello dell'opzione, saltando i passi
primitivi, e l'esplorazione casuale tra opzioni raggiunge stati lontani e
sensati molto meglio del dithering primitivo
([Options / semi-MDP](https://scixa.com/en/article/hierarchical-reinforcement-learning-options-skills);
[Between MDPs and semi-MDPs](https://cs330.stanford.edu/fall2019/presentations/presentation-10.28-1.pdf)).

NPC Life è già strutturato così (goal → impegno → sotto-azioni), e i chiamanti
di `recordOutcome` assegnano già il credito a mano all'opzione giusta
(`gather|log`, `store|chest`, `build|house`). **Questo credito manuale è un
pregio, non un ripiego**: è esatto dove una traccia automatica sarebbe
approssimativa. Le tracce servono solo dove l'esito è *ritardato* rispetto
alla scelta che l'ha causato: raccolto seminato giorni prima, edificio che si
rivela utile/inutile quando viene usato, merce portata al mercato che vende o
no, figlio nutrito che cresce sano, rotta scelta che si rivela pericolosa al
ritorno.

### 6.2 Tracce classiche, in breve

TD(λ): ogni stato/azione recente mantiene una traccia di eleggibilità
`z ← gamma*lambda*z + 1` (per la chiave corrente), e l'errore TD `delta`
aggiorna tutte le chiavi in proporzione alla traccia:
`Q(x) ← Q(x) + alpha * delta * z(x)`. `lambda = 0` è TD a un passo,
`lambda = 1` tende a Monte Carlo; il decadimento effettivo è `gamma*lambda`
per passo
([Eligibility traces](https://sjhwangwiki.com/cs/reinforcement-learning/eligibility-traces);
[Eligibility traces, template](https://algorithm.tamnd.com/eligibility-traces/)).
Varianti: tracce *accumulating* (si sommano), *replacing* (la chiave corrente
torna a 1), *dutch*. Watkins Q(λ) taglia le tracce quando si sceglie un'azione
non-greedy.

Traslate su NPC Life, tre problemi:

1. **Il "passo" non è un tick né una decisione generica.** Tra la semina e il
   raccolto ci sono centinaia di decisioni irrilevanti: una traccia che decade
   per decisione si azzera; una che decade per tempo vissuto attribuisce il
   raccolto anche a "social|evening" di tre giorni prima. La prossimità
   temporale non è causalità.
2. **Doppio conteggio.** Se l'esito finale aggiorna a pieno l'opzione terminale
   *e* in proporzione le precedenti, la somma del credito supera il reward:
   catene lunghe sembrano sistematicamente migliori di azioni singole.
3. **Sovrascrittura.** Tracce accumulating su azioni ripetute (raccogli,
   raccogli, raccogli) gonfiano il credito di ciò che si fa spesso, non di ciò
   che ha causato l'esito.

### 6.3 Forma consigliata: credito causale normalizzato su catena di opzioni

- Ogni opzione/piano registra il **genitore** (l'opzione che l'ha generata) e
  una chiave di preferenza. All'esito ritardato, si risale la catena per
  massimo ~5 anelli (come i 5 piani di *Black & White*, §1.2) con pesi
  decrescenti **normalizzati a somma ≤ 1**, es. terminale 0.6, genitore 0.25,
  nonno 0.15; oppure pesi `(gamma*lambda)^distanza` con `gamma*lambda ≈ 0.5`
  per anello di opzione (non per tick), poi normalizzati.
- Tracce **replacing** (cap 1 per chiave nella catena): se la stessa azione
  compare due volte, conta una volta, al peso maggiore.
- Aggiornamento per anello: `value += alpha * peso * (reward − value)` con lo
  stesso `alpha` del §4.1. Il `reward − value` (errore di previsione) è
  importante: un esito atteso insegna poco, una sorpresa insegna molto — è il
  cuore TD e anche il modo in cui un NPC "si ricrede".
- Solo per esiti **ritardati e attribuibili** (raccolto, vendita, edificio in
  uso, aiuto ricambiato, pericolo sulla rotta). Per esiti immediati resta il
  credito diretto attuale, senza traccia.
- La catena vive in memoria volatile (ring buffer per NPC, ~5 record) e si
  chiude all'esito o dopo una scadenza in giorni vissuti; non va serializzata
  intera nel NBT (al massimo l'ultimo piano in corso, come già fa l'impegno).

Parametri di partenza: anelli max 5, decadimento per anello 0.5, peso minimo
0.05 (sotto, non aggiornare), scadenza catena 7 giorni vissuti per esiti
economici, 1 giorno per esiti di rotta/pericolo.

---

## 7. Audit del sistema attuale: cosa tenere, cosa correggere

Letto in `ExperienceMemory.java`, `DecisionEngine.java`, `NpcBrainComponent.java`
e i chiamanti in `NpcEntity.java`.

**Da tenere (già giusto):**

- Bias additivo clampato: `preferenceBias * 6` punti, dentro fasce rigide,
  con veto duri ed emergenza che lo scavalcano. Il learning inclina, non comanda.
- Softmax tra top-3 vicini + rumore deterministico seedato: varietà
  riproducibile in debug (stesso seed → stessa scelta), niente casualità opaca.
- Decay solo su giorni vissuti, tetti duri su tutte le memorie, evizione della
  preferenza più debole, consolidamento nel sonno per gli episodi.
- Memorie separate (episodica/spaziale/sociale/skill/preferenze): il bandit non
  è costretto a rappresentare traumi, luoghi o relazioni.
- Tetto giornaliero all'apprendimento osservato per le skill (anti-farm).
- Skill separate dalla preferenza: "mi riesce bene" (livello, efficienza) e
  "mi piace/conviene" (preferenza) sono due assi diversi; confonderli crea
  NPC che fanno solo ciò che sanno già fare.

**Da correggere (in ordine di impatto):**

1. **Preferenze scritte e mai lette.** In decisione si leggono solo
   `preferenceFor("work", day/night)` e `preferenceFor("swim", "crossing")`.
   Tutte le altre registrazioni (`gather`, `build`, `craft`, `store`, `cook`,
   `hunt`, `harvest`, `trade`, `gift`, `role`, `boat`, `move`, `avoid`,
   `fight`) non influenzano nulla. Ognuna va o collegata a un candidato reale
   (es. scelta tra fonti di cibo, tra lavori, tra merci da commerciare, tra
   rotte) o rimossa dalla registrazione. Una preferenza che non decide è
   solo costo NBT e illusione di apprendimento.
2. **Reward a magnitudine fissa.** I chiamanti passano costanti per tipo di
   azione (successo +0.3…+0.9, fallimento speculare via wrapper). La
   preferenza misura quindi quasi solo il tasso di successo, non il valore:
   un'azione facile e inutile batte un'azione difficile e preziosa. Serve il
   reward da effetto verificato del §8.
3. **Nessun bonus di incertezza** (§5): mai provato = neutro. Aggiungere UCB
   mascherato.
4. **`trials` che non decade + `alpha` senza pavimento** (§4.1, §4.3).
5. **`LearningMode` e `intelligence` non agiscono sulla preferenza** (§4.1):
   osservare aggiorna come vivere; intel è fissata dai chiamanti.
6. **Possibile doppio conteggio via `biasFor`.** `biasFor.total` include già
   `preference * 0.25`; se un chiamante passasse `total` come `memoryBias` e
   anche `preference` come `preferenceBias`, la preferenza varrebbe
   `0.25*8 + 6 = 8` punti invece di 6, e skill/persona/luogo si sommerebbero
   due volte con pesi diversi. Oggi `biasFor` non risulta usato dai chiamanti
   principali: va fissata una convenzione unica (o componenti separate, o
   totale) prima di collegare nuove preferenze.
7. **Chiavi non decisionali nel bandit** (`move|gate`, `move|blocked`,
   `avoid|fire/hazard`): sono esiti di navigazione/pericolo; il loro posto è
   memoria spaziale e costi di rotta. Nel bandit occupano celle del tetto 64
   e, se mai lette, creerebbero avversioni generiche ("odio i cancelli")
   invece di conoscenza locale ("quel cancello è rotto").
8. **Contesto troppo povero dove conta, assente dove servirebbe.** `work|day`
   non distingue stagione/scorte/fatica; ma la cura non è aggiungere dimensioni
   a pioggia (§3.1): è backoff gerarchico + contesto scelto per decisione
   (es. `gather|log` vs `gather|stone` è già la scelta giusta; `eat|<cibo>`
   permetterebbe gusti alimentari individuali, molto "vita vera" a basso costo).

---

## 8. Reward design per NPC Life

Obiettivo: reward = **variazione verificata di benessere**, non "azione
completata". È la versione domestica del reward omeostatico di *Creatures*
(riduzione di drive) e dello shaping a potenziale: pagare il cambiamento di
una funzione di stato `Phi` (bisogni soddisfatti + scorte utili + sicurezza)
con `F = Phi(s') − Phi(s)` non crea loop profittevoli, perché ciò che si
guadagna salendo si perde scendendo; la forma a potenziale è l'unica con
garanzia di non cambiare la politica ottima nel quadro MDP
([Potential-based reward shaping](https://algorithm.tamnd.com/potential-based-reward-shaping/);
[Reward shaping](https://www.sgtcho.com/en/wiki/reward-design-and-shaping/)).
Qui non serve il teorema (non c'è un MDP ottimizzato), serve la proprietà
pratica: **nessun ciclo di azioni può generare reward netto positivo senza
migliorare davvero lo stato.**

Formula di partenza, calcolata all'esito dell'opzione confrontando prima/dopo:

```
r = clamp(
      0.45 * dNeed        // variazione soddisfazione bisogni rilevanti, -1..1
    + 0.30 * dStock       // variazione scorte utili pesata per scarsità, rendimenti decrescenti
    + 0.15 * dSocial      // relazione/debito migliorato o peggiorato, verificato
    - 0.25 * timeCost     // durata / durata attesa per quell'opzione, cap 1
    - 0.60 * harm         // danno subito/inflitto ingiustificato, 0..1
    , -1, 1)
```

Regole anti-hacking, tutte necessarie insieme:

- **Solo effetti verificati:** delta inventario reale, fame/salute cambiate,
  blocco piazzato *e* successivamente usato, merce venduta, aiuto ricevuto.
  Mai "ha aperto la cassa", "ha raggiunto il punto", "ha iniziato l'azione".
- **Rendimenti decrescenti:** `dStock` con `log1p(quantità)` e valore
  marginale per scarsità (il decimo tronco quando la scorta è piena vale ~0;
  il primo cibo in carestia vale molto). Senza questo, raccogliere sempre la
  stessa cosa facile satura la preferenza e affama il campo di varietà.
- **Costo opportunità nel reward, non solo nell'utility:** un successo lento
  deve valere meno di uno rapido, altrimenti l'NPC impara ad amare i lavori
  lunghi e inefficienti che "riescono sempre".
- **Tetti giornalieri per chiave** (come già per le skill osservate): oltre
  N esiti registrati al giorno vissuto per la stessa `action|context`, il
  reward si dimezza a ogni ripetizione. Taglia il farming anche se un loop
  sfuggisse alle altre regole.
- **Fallimento informativo vs fallimento colpevole:** "albero già tagliato da
  un altro" (mondo cambiato) deve punire poco la preferenza e aggiornare la
  memoria spaziale; "sono andato senza ascia" deve punire la scelta. Se il
  chiamante non distingue, il bandit impara avversioni superstiziose.
- **Niente reward per proxy sociali facili:** regalare oggetti inutili per
  "piacere" deve valere quanto il valore reale per chi riceve (bisogno/scarsità
  del ricevente), altrimenti nasce la filantropia di spazzatura.

---

## 9. Rischi e mitigazioni

| Rischio | Come si manifesta | Mitigazione |
|---|---|---|
| Reward hacking / loop | deposita-crafta-raccogli in ciclo perché satura la preferenza | reward da effetto verificato + rendimenti decrescenti + tetti giornalieri (§8); bias clampato ±6 |
| Fossilizzazione | NPC anziano non cambia più idea (`alpha`→0) | pavimento alpha 0.035 + conteggi efficaci decadenti (§4) |
| Superstizione | avversione a un'azione per fallimenti non colpevoli / contesto aliasato | distinzione cause di fallimento; contesto 1–2 dim. + backoff (§3.1, §8) |
| Paura generalizzata | un pericolo rende evitate azioni/luoghi simili ovunque | pericolo nella memoria spaziale locale con decay rapido; asimmetria negativa solo su azioni rischiose (§4.1) |
| Herding / oscillazione collettiva | tutti imparano la stessa risorsa, la esauriscono, tutti la abbandonano | prior personali, `n_eff` personale nel bonus, costo congestione/scarsità nell'utility (§5.3) |
| Esplorazione pericolosa | UCB spinge un bambino/affamato a provare la novità sbagliata | bonus=0 in emergenza/bisogno critico/rischio alto/notte; masking a fasce (§5.3) |
| Flip-flop decisionale | preferenze vicine + rumore → cambio goal continuo | già mitigato: impegno + margine di cambio 4–20 + softmax solo tra vicini; UCB deterministico invece di Thompson (§5.2) |
| Doppio conteggio | tratto in prior + pesi utility; `biasFor.total` + componenti; bootstrap Q + utility | convenzioni uniche (§3.1, §7.6); niente Q sequenziale (§2) |
| Illeggibilità | "perché ha fatto questo?" senza risposta | preferenza ispezionabile (valore, prove, bonus) nello ScoreBreakdown; chiavi enum leggibili |
| Costo tick/NBT | chiavi proliferanti, decay O(n) frequente | tetto 64, decay giornaliero sfalsato, chiavi potate (§4.3) |
| Catch-up mascherato | decay/apprendimento mentre l'NPC non vive | tutto agganciato a giorni vissuti; test dedicato (§10) |

---

## 10. Raccomandazioni operative (ordine di implementazione suggerito)

Nessuna richiede nuove librerie; tutto è aritmetica su strutture esistenti.

1. **Collegare o rimuovere ogni preferenza registrata** (§7.1): prima quelle
   con scelta reale già presente (fonti di cibo `eat|<cibo>`, lavori/ruoli,
   merci `trade|<merce>`, rotte `swim` vs `boat`), poi il resto. Spostare
   `move|*`/`avoid|*` fuori dal bandit.
2. **Reward da effetto verificato** (§8) almeno per gather/eat/store/trade,
   con rendimenti decrescenti e tetto giornaliero per chiave.
3. **Conteggi efficaci decadenti + pavimento alpha + modeFactor/intel veri**
   sulla preferenza (§4).
4. **Bonus UCB mascherato** in punti (§5.3), esposto nello ScoreBreakdown.
5. **Backoff gerarchico** `pref(a,x)` con shrinkage `k=4–8` e prior di
   personalità come pseudo-conteggi (§3.1).
6. **Credito causale su catena di opzioni** per esiti ritardati (§6.3),
   partendo da raccolto e vendita.
7. **Convenzione unica anti-doppio-conteggio** per `biasFor`/componenti (§7.6).

Test minimi da affiancare (simulazione a giorni vissuti, senza catch-up):
formazione abitudine in 5–20 prove e ribaltamento in ~20 prove contrarie;
mai provato esplorato in tempo tranquillo e mai in emergenza; nessun loop
store/craft con reward netto positivo a scorte piene; decay fermo se i giorni
vissuti non avanzano; due NPC con storie diverse divergono, con stessa storia
restano simili; preferenza non ribalta mai un bisogno critico (bonus 30) né
un veto duro; tetto 64 rispettato con chiavi reali; salvataggio/ricarica
identici (valore, conteggi efficaci, ultimo uso).

## 11. Cosa evitare, in sintesi

- Q-learning/DQN/policy gradient come controllore della vita NPC; reti neurali
  per-agente in stile Creatures (affascinanti, ma opache e sproporzionate
  rispetto a preferenze ispezionabili; il loro valore storico è la lezione
  omeostatica, non l'architettura).
- Epsilon-greedy uniforme, esplorazione fuori maschera, bonus di curiosità su
  azioni pericolose/irreversibili.
- Reward su proxy ripetibili, magnitudini fisse per tipo di azione, shaping
  additivo non a potenziale ("+0.1 ogni volta che si avvicina a X" crea
  l'andirivieni che colleziona il bonus).
- Contesti con molte dimensioni, chiavi con coordinate/ID persona, stringhe
  libere nelle chiavi.
- Tracce per prossimità temporale su tick/decisioni generiche; credito totale
  > reward; tracce accumulating senza cap.
- Apprendimento o decay su tempo non vissuto (catch-up), condivisione istantanea
  delle preferenze tra NPC (la diffusione deve passare da osservazione/
  insegnamento vissuti, con i loro filtri e tetti).
- Thompson sampling come prima scelta (varianza e illeggibilità); ottimismo
  iniziale forte su azioni rischiose.

## Fonti

Giochi reali e pratica:

- RL agents: why they don't ship — https://gamedev-canon.alekseiprikhodko.com/m11-rl-agents.html
- Reinforcement Learning in Gaming — https://www.sqlenium.com/2023/10/19/reinforcement-learning-and-gamification/
- AI Drivatars (Forza) — https://gamermatters.com/ai-drivatars-in-new-forza-motorsport-wont-learn-how-to-drive-like-your-friends-so-they-can-drive-better/
- The AI of Creatures — https://www.alanzucconi.com/2020/07/27/the-ai-of-creatures/
- Creatures: how Norns learn and breed — https://rwnorthpole.com/reels/creatures-norns-neural-network-brains/
- Agents from Albia (New Scientist) — https://www.newscientist.com/article/1849377-agents-from-albia/
- Black & White Creature AI — https://androidexperto.com/what-made-black-whites-creature-ai-and-morality-system-so-different/
- Black & White: inside the creature's mind, part 3 (credito, ultimi 5 piani) — https://blog.zanidrak.com/ai/games/black-and-white/2026/10/27/creature-mind-part-3.html
- Utility AI (IAUS, Sims, curve, compensazione) — https://narrativegoldmine.com/notes/pages/Utility-AI
- Infinite Axis Utility System (GDC 2013/2015, Guild Wars 2) — https://www.intrinsicalgorithm.com/techs.php
- Utility AI: considerazioni e curve — https://aixtoolz.com/utility-ai/
- Curve di risposta e fattore di compensazione — https://calculator-toolbox.com/apps/learn/game-ai/utility-ai/

Teoria e metodi:

- Q-learning (update, off-policy) — https://ai.tamnd.com/q-learning/
- Tabular RL (esplosione stati, niente generalizzazione) — https://www.theaicompendium.com/9-RL/tabular-rl.html
- Sutton & Barto cap. 2: bandit, epsilon-greedy, ottimismo, UCB — https://shivam2003.com/posts/rlai-2-multi-armed-bandits
- Contextual bandits (UCB, Thompson, LinUCB) — https://sid-verma.github.io/posts/contextual-bandits/
- UCB1 e regret — https://zorost.com/signals/how-ai-works/reinforcement-learning
- Esplorazione: epsilon/UCB/Thompson a confronto — https://ai-in-motion.vercel.app/notes/exploration-and-multi-armed-bandits.html
- Bandit non-stazionari: discounted/sliding-window UCB — https://bitbootcamp.com/project?nb=notebooks%2Fcanon%2Fbandits%2Fban-11-nonstationary-solution.reading.ipynb
- Nonstationary bandits (paper) — https://arxiv.org/html/2101.08980v1
- Eligibility traces TD(λ) — https://sjhwangwiki.com/cs/reinforcement-learning/eligibility-traces
- Eligibility traces (template, accumulating/replacing/dutch) — https://algorithm.tamnd.com/eligibility-traces/
- Opzioni e semi-MDP (Sutton, Precup, Singh 1999) — https://scixa.com/en/article/hierarchical-reinforcement-learning-options-skills
- Between MDPs and semi-MDPs (slide) — https://cs330.stanford.edu/fall2019/presentations/presentation-10.28-1.pdf
- Action masking (tutorial Gymnasium) — https://gymnasium.farama.org/tutorials/training_agents/action_masking_taxi/
- Invalid action masking (paper) — https://www.alphaxiv.org/abs/2006.14171
- Potential-based reward shaping (Ng, Harada, Russell 1999) — https://algorithm.tamnd.com/potential-based-reward-shaping/
- Reward design and shaping — https://www.sgtcho.com/en/wiki/reward-design-and-shaping/
- Specification gaming (DeepMind, ~60 casi) — https://idvorkin-ai-tools.github.io/ai-safety-field-map/failures/specification-gaming.html
- Reward hacking — https://phamphutai.com/2026/10/20/reward-hacking/
