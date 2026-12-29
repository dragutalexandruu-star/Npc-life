# 04 — Manutenibilità di un codice grande mantenuto con AI: Java, Kotlin, Scala e combinazioni multi-linguaggio

*Studio linguaggio NPC Life — ricerca 4/5. Contesto misurato sul repository locale il 29 dicembre 2026: Fabric 1.21.1, Java 21, codice generato/mantenuto da Alex con AI. Questo capitolo non modifica `src/`.*

## Verdetto in breve

1. **Il problema principale non è Java. È la concentrazione**: `NpcEntity.java` da sola è 9.409 righe, il 31,5% di tutta la mod; le prime 5 classi sono il 51,3%, le prime 10 il 62,9%. Tradurre una *god class* in Kotlin o Scala produce una god class più corta, non un sistema più manutenibile.
2. **Per questo progetto, oggi, Java 21 resta la scelta più manutenibile come nucleo**: massima familiarità degli LLM e dei potenziali collaboratori, API Minecraft/Fabric native in Java, errori del compilatore utili come guardrail, nessun confine di linguaggio da mantenere. La letteratura non dimostra che Kotlin o Scala rendano un LLM nettamente più accurato su codice reale di questa dimensione; dimostra soprattutto che tipi forti + feedback del compilatore + test aiutano.
3. **Kotlin è l'unica alternativa JVM con un vantaggio strutturale reale e mirato**: null-safety nel tipo e concisione. Ma quel vantaggio si riduce molto al confine con Minecraft/Java (platform type `T!`, se le API Java non sono annotate) e si paga con un secondo linguaggio, un secondo stile, tooling e onboarding. Ha senso solo per **nuovi moduli puri e isolati** (logica senza API Minecraft), se un pilota misurato lo giustifica — non come migrazione del nucleo.
4. **Scala è il più espressivo e il peggiore per onboarding e prevedibilità AI qui**: type system più potente, ma più modi idiomatici di scrivere la stessa cosa, impliciti/given, densità alta. Per un team piccolo e un manutentore AI, l'espressività extra è un costo cognitivo, non un guadagno, salvo DSL interni molto ben delimitati.
5. **La combinazione migliore non è "più linguaggi di programmazione", è "un linguaggio + dati"**: nucleo Java 21, contenuti/regole/dialoghi in JSON (o formato dati validato) con schema e validazione all'avvio, Python solo per tooling offline, GLSL solo se/quando servono shader veri. Rust/C++ nativi solo davanti a un collo di bottiglia CPU misurato e isolabile in una libreria a grana grossa: il confine JNI è il più costoso di tutti in manutenibilità.
6. **Gli investimenti con il miglior rapporto costo/beneficio sono indipendenti dal linguaggio**: portare i test puri di `tools/` dentro JUnit + CI, spezzare `NpcEntity`/`CampManager` per responsabilità con test di caratterizzazione, annotare la nullabilità (JSpecify/NullAway), usare davvero `sealed` + pattern matching (oggi: 0 `sealed`, 0 interfacce proprie), static analysis come errore di build, cambi piccoli e reviewabili.

In una frase: **prima architettura e guardrail, poi — solo se resta un dolore misurato — un secondo linguaggio per un modulo preciso.**

---

## 1. Fotografia misurata del codice attuale

Conteggi diretti su `src/**/*.java` (script di conteggio, non stime):

| Misura | Valore |
|---|---|
| File Java | 65 |
| Righe totali | 29.906 |
| Caratteri totali | ~1,48 milioni (≈370k token a ~4 caratteri/token: ordine di grandezza, non conteggio esatto) |
| Mediana file | 194 righe |
| Media file | 460 righe |
| File >500 righe | 14 |
| File >1.000 righe | 4 |
| File <200 righe | 34 |

Classi più grandi:

| Classe | Righe | % del totale |
|---|---:|---:|
| `NpcEntity` | 9.409 | 31,5% |
| `CampManager` | 2.795 | 9,3% |
| `brain/ExperienceMemory` | 1.183 | 4,0% |
| `objective/LeaderBoard` | 1.010 | 3,4% |
| `brain/SpatialMemory` | 946 | 3,2% |
| `brain/DecisionEngine` | 770 | 2,6% |
| `objective/Blueprint` | 726 | 2,4% |
| `objective/ReservationBoard` | 676 | 2,3% |
| `economy/EconomyService` | 644 | 2,2% |
| `CampRegistry` | 644 | 2,2% |

Distribuzione per package (righe): radice `npclife` 14.640 (49,0%, 12 file), `objective` 4.199 (14,0%), `brain` 3.970 (13,3%), `economy` 1.750 (5,9%), `family` 1.486 (5,0%), `trade` 1.395 (4,7%), `client` 1.079 (3,6%), `culture` 997 (3,3%), `items` 340, `social` 50 (1 file).

Dettagli che contano per la manutenibilità:

- `NpcEntity`: ~352 metodi e ~259 campi (conteggio approssimato da regex), 92 import, di cui da `family` (8), `brain` (6), `objective` (6), `economy` (5), `trade`, `culture`. È il punto in cui tutti i sottosistemi si toccano: ogni modifica comportamentale tende a passare di lì.
- `CampManager`: ~78 metodi, 54 import.
- Uso di Java moderno: **65 `record`**, 40 `enum`, 106 `switch`, 43 `instanceof` con pattern, 32 `var` — il codice non è Java "vecchio stile". Ma **0 `sealed` e 0 `interface` dichiarate**: mancano proprio i due strumenti che rendono espliciti i confini (contratti tra moduli e insiemi chiusi di casi).
- **`null`: 1.941 occorrenze**, di cui 855 in `NpcEntity`; **0 annotazioni `@Nullable`/`@NotNull`/`@NonNull`, 0 `Optional`**. La nullabilità è interamente implicita: né il compilatore né un lettore (umano o AI) possono sapere da una firma se un valore può essere `null`.
- 0 `TODO`/`FIXME` in `src/`: pulito, ma significa anche che il debito non è marcato nel codice; vive nei documenti di progetto.
- Test: **25 file Java di test puri in `tools/` (~5.144 righe**, esclusi gli stub), con runner shell per modulo (brain, trade, leader, reservations, blueprint, commitment, spatial, water, vitality, invariants…). È un patrimonio reale. Però: **niente `src/test`, niente JUnit in `build.gradle`, e la GitHub Actions (`.github/workflows/build.yml`) esegue solo `gradle build`** — i test puri non girano in CI a ogni push. Il guardrail più prezioso del progetto è fuori dal percorso automatico.
- Build: `build.gradle` con Fabric Loom, `release = 21`, nessuna static analysis, nessun formatter imposto, nessun `-Xlint` severo. Il compilatore è l'unico giudice automatico, più la compilazione in CI.

Lettura: la struttura a package (`brain/objective/social/economy/family/culture/trade`) è già una buona modularizzazione *nominale*, ma il 49% del codice sta nella radice e una classe concentra un terzo del sistema. I moduli esistono; i confini no (niente interfacce, dipendenze dirette ovunque, `NpcEntity` che importa da tutti).

---

## 2. Cosa dice la letteratura su LLM e linguaggi (e cosa non dice)

### 2.1 Accuratezza per linguaggio: Java è in fascia alta, Kotlin non è misurato, Scala è sorprendentemente ok sulle funzioni piccole

- **MultiPL-E** (Cassano et al., IEEE TSE 2023) traduce HumanEval/MBPP in 18 linguaggi: Codex raggiunge in Scala, C++, TypeScript e JavaScript prestazioni simili a Python, e supera il 40% di pass@1 anche in Java; le prestazioni correlano con la popolarità del linguaggio ma con eccezioni, e le annotazioni di tipo nei linguaggi graduali hanno impatto limitato [1]. Limite decisivo: sono **funzioni piccole e isolate**, non manutenzione di 30k righe con API di gioco. Scala che va bene su HumanEval non dice nulla su Scala per mantenere `NpcEntity`.
- **Multi-SWE-bench** (2025, 1.632 issue reali, 7 linguaggi: Java, TypeScript, JavaScript, Go, Rust, C, C++) è più vicino al nostro caso — modificare una codebase esistente: Java è secondo solo a Python, con un distacco netto; i linguaggi general-purpose ad alto livello battono quelli di sistema [2]. **Kotlin e Scala non sono nel benchmark**: chi afferma "l'AI scrive Kotlin meglio di Java" non ha un benchmark pubblico su issue reali a sostegno; è un'ipotesi plausibile (meno boilerplate = meno superficie d'errore), non un dato.
- Conclusione onesta: **non esiste evidenza che cambiare linguaggio JVM migliori l'accuratezza dell'AI su questo tipo di lavoro**. Esiste evidenza che Java è tra i linguaggi in cui i modelli sono più forti, coerente con la sua diffusione (46% dei developer nel sondaggio JetBrains 2024 su 23.262 rispondenti [3]) e quindi con la quantità di Java nei dati di addestramento — inclusi, verosimilmente, mod Minecraft open source.

### 2.2 Il vero guardrail: tipi + errori del compilatore come feedback

- Mündler et al. (PLDI 2025): nel codice TypeScript generato da sei modelli open-weight, **il 94% degli errori di compilazione sono errori di tipo**, non di sintassi; vincolare la generazione a programmi ben tipati dimezza abbondantemente gli errori di compilazione e alza la correttezza funzionale in sintesi, traduzione e riparazione [4]. Tradotto per noi: il modello raramente scrive Java che non si parsa; sbaglia tipi, firme, metodi inesistenti — esattamente la classe di errori che `javac` segnala in modo preciso e localizzato. **Un compilatore severo è un revisore gratuito e instancabile per l'AI**, a patto che il loop "scrivi → compila → leggi l'errore → correggi" sia effettivamente eseguito a ogni passo (locale e CI), non a fine giornata.
- Corollario spesso ignorato: il guardrail vale quanto le informazioni nei tipi. Java senza annotazioni di nullabilità lascia passare la classe di bug più frequente in questo codice (i 1.941 `null` impliciti). Kotlin chiude quel buco *nel linguaggio*; Java lo chiude *con strumenti* (JSpecify + NullAway/Error Prone, §5). Scala lo chiude solo con `Option` usato con disciplina o con gli explicit nulls opt-in (`-Yexplicit-nulls`, ancora feature sperimentale/opt-in nella documentazione Scala 3, con tipi "flessibili" al confine Java) [5].
- Attenzione alla lettura ingenua "tipi forti = AI migliore in assoluto": i benchmark multilingua mostrano che il vantaggio non è automatico e dipende da task e feedback. Il meccanismo difendibile è più stretto: **errori precoci, localizzati e leggibili dalla macchina riducono i giri di riparazione e impediscono che un'allucinazione arrivi a runtime**. Questo vale per Java, Kotlin e Scala allo stesso modo; cambia *quali* errori ciascun linguaggio sa esprimere.

### 2.3 Debito tecnico da codice AI: duplicazione e cambi grandi, non "linguaggio sbagliato"

- GitClear (211 milioni di righe cambiate, 2020–2024): le righe copiate/incollate salgono dall'8,3% al 12,3% dei cambiamenti, le righe "spostate" (traccia del refactoring/riuso) scendono da ~25% a sotto il 10%; nel 2024 il copia-incolla supera il refactoring per la prima volta nel dataset [6]. Caveat: è un vendor, il dataset non separa codice AI da codice umano, e altri studi contestano il legame churn=qualità [6]. Ma il meccanismo è riconoscibile in qualsiasi progetto AI-assistito: **generare codice nuovo e locale costa meno che trovare e riusare quello esistente**, quindi il sistema cresce per duplicazione e per aggiunta nelle classi già grandi — esattamente la forma di `NpcEntity`.
- DORA 2024 (~3.000 professionisti): +25% di adozione AI si associa a qualità del codice e velocità di review percepite in salita, ma stabilità di delivery in calo (−7,2%); l'ipotesi degli autori è la **crescita della dimensione dei changeset**, più difficili da revisionare [7]. Per Alex il "reviewer" è lui stesso più l'AI in un secondo passaggio: cambi piccoli e frequenti sono la contromisura, in qualunque linguaggio.
- Sulle god class l'evidenza empirica è più sfumata del folklore: Olbrich et al. (ICSM 2010) trovano che God/Brain class cambiano più spesso e contengono più difetti in assoluto, ma normalizzando per dimensione risultano *meno* problematiche per riga [8]; Sjöberg et al. (IEEE TSE 2013) trovano che, controllando dimensione file e numero di cambi, gli smell spiegano poco dello sforzo di manutenzione: **contano dimensione e frequenza di cambiamento** [9]. Per NPC Life questo è quasi una diagnosi: `NpcEntity` è enorme *e* è il file che cambia più spesso (ogni sistema nuovo la tocca). Il costo non è "9.409 righe" in astratto; è 9.409 righe × alta frequenza di modifica × contesto che l'AI deve ricaricare a ogni sessione (≈370k token per l'intera `src/`, di cui circa un terzo in un file solo).

---

## 3. Java 21 vs Kotlin vs Scala, dimensione per dimensione

| Dimensione | Java 21 (attuale) | Kotlin | Scala 3 |
|---|---|---|---|
| Accuratezza LLM attesa su questo lavoro | Alta: linguaggio popolarissimo, API Minecraft native, benchmark su issue reali favorevoli [1][2] | Probabilmente alta, **non misurata** su issue reali; meno esempi di mod Fabric in Kotlin nei dati | Buona su funzioni piccole [1]; su codebase grandi la varianza idiomatica (più stili validi) è un rischio non misurato |
| Null-safety | Assente nel linguaggio; recuperabile con JSpecify+NullAway (§5) | **Nel tipo** (`String` vs `String?`), il vantaggio singolo più grande | `Option` idiomatico; explicit nulls opt-in/sperimentali [5] |
| Confine con API Java/Minecraft | Nessuno: è la lingua madre | Platform type `T!`: senza annotazioni sulle API Java, i controlli null si rilassano e l'errore torna a runtime [10] | Tipi flessibili al confine Java con explicit nulls; conversioni collezioni/`Option` da gestire [5] |
| Dati immutabili / ADT | `record` + `sealed` + pattern matching `switch` (JEP 395/409/440/441, tutti finali in 21) [11] — **ma oggi `sealed` non è usato** | `data class` (con `copy`), `sealed class` + `when` esaustivo | `case class`, `enum`/sealed, pattern matching più potente |
| Verbosità reale qui | Alta in firme/boilerplate, ma già mitigata da 65 record | Minore: inferenza, proprietà, default args, extension, collezioni ricche | Minima, ma densità alta = lettura/review più costosa |
| Refactoring assistito | IDE e AI molto forti; rinomine/spostamenti sicuri | Ottimo in IntelliJ; conversione Java→Kotlin automatica ma da revisionare | Tooling più fragile/lento; refactoring su larga scala più rischioso |
| Errori compilatore come guardrail | Precisi, stabili, ben noti ai modelli | Precisi; in più intercetta i null | Precisi ma messaggi su impliciti/tipi avanzati più difficili da riparare per AI e umani |
| Onboarding collaboratori | **Massimo bacino**; chiunque conosce un po' di Java/Minecraft legge il codice | Bacino medio (Android), ma un collaboratore Minecraft si aspetta Java | Bacino piccolo; curva ripida (given/using, typeclass, ecc.) [12] |
| Costo di migrazione da qui | Zero | Alto se totale; medio se per moduli nuovi | Alto; e irreversibile in pratica |
| Rischio specifico AI | Genera metodi inesistenti delle API (il compilatore li boccia); duplica invece di riusare | Mescola idiomi Java/Kotlin; `!!` per zittire il compilatore; platform type ignorati | Mescola Scala 2/3 e stili FP/OOP; impliciti "magici" difficili da debuggare |

### 3.1 Verbosità reale: quanto si risparmierebbe davvero?

Le cifre che circolano ("−40% di righe migrando a Kotlin") vengono da materiale di marketing/secondary e riguardano soprattutto POJO pre-`record` [13]. In questo codice i data holder sono già `record` (65), quindi la fetta di boilerplate eliminabile è già stata eliminata da Java 21. Ciò che Kotlin/Scala toglierebbero ancora: tipi espliciti ridondanti, getter, null-check ripetitivi, cerimonie sulle collezioni. Ciò che **non** toglierebbero: la logica imperativa di gioco in `NpcEntity` (chiamate API Minecraft, sequenze di azioni, macchine a stati), che è la maggioranza delle righe.

Stima onesta, da trattare come scenario e non come misura: una traduzione fedele in Kotlin potrebbe ridurre le righe del **10–25%** nei moduli di logica pura (brain/objective/economy) e molto meno nel nucleo legato a Minecraft; Scala forse **15–35%**, pagando in densità. Su 29.906 righe, anche il 20% sono ~6.000 righe in meno da leggere per l'AI a ogni sessione — non banale in token e contesto — ma **solo se la traduzione è anche un refactoring**; una traduzione letterale conserva accoppiamento e duplicazioni, e il risparmio di contesto si può ottenere quasi gratis spezzando `NpcEntity` in file che l'AI carica solo quando servono.

Modo corretto di decidere, se si vuole esplorare Kotlin: **pilota misurato** su un modulo puro e delimitato (es. `trade/TradePricing` o una parte di `objective`), riscritto in Kotlin idiomatico, confrontando righe/token, giri di compilazione-riparazione dell'AI, difetti introdotti e leggibilità per Alex. Senza quel numero, "Kotlin è più manutenibile qui" è un'opinione.

### 3.2 Il punto decisivo: i confini

Ogni linguaggio aggiunto crea un **confine** che va mantenuto per sempre: tipi che si traducono, nullabilità che si perde, collezioni mutabili/immutabili, eccezioni, build, debug attraverso il confine, review che deve tenere due modelli mentali. La letteratura sui commit multi-linguaggio (18 progetti Apache, 197.566 commit) trova che i cambiamenti che toccano più linguaggi sono ~9% dei commit ma con entropia molto più alta, tempi di risoluzione più lunghi nell'89% dei progetti e introduzione di bug nel 54,2% dei casi contro 32,1% dei commit mono-linguaggio [14]. È ricerca su progetti grandi e va presa come direzione, non come legge per una mod; ma il meccanismo — il confine è dove si rompono le cose e dove la review è più debole — vale anche in piccolo, e vale doppio quando il manutentore è un'AI che deve ricostruire il contesto a ogni sessione.

Quindi la domanda giusta non è "Kotlin è meglio di Java?" ma: **"il vantaggio interno al modulo supera il costo permanente del confine?"** Per moduli puri, stabili, con interfaccia stretta (input record → output record): forse. Per `NpcEntity`, che tocca tutto: no, il confine cadrebbe nel punto di massimo traffico.

---

## 4. Combinazioni multi-linguaggio complete

Valutate come architetture intere, con costi cognitivi per AI e umani. Scala di costo: ● basso, ●● medio, ●●● alto.

### A. Solo Java 21 (stato attuale, migliorato)
Nucleo e moduli in Java; dati in JSON già presenti nelle risorse; Python solo negli script esistenti.
- Costo cognitivo AI ● / umano ●. Un solo stile, un solo compilatore, esempi ovunque.
- Debolezza: null impliciti e verbosità — mitigabili con strumenti (§5) senza nuovi linguaggi.
- **Verdetto: base consigliata.**

### B. Java (nucleo Minecraft) + Kotlin (moduli puri nuovi)
Java resta proprietario di entità, eventi, registri, NBT, rendering; Kotlin per logica pura nuova (es. pianificazione, economia, dialoghi) dietro interfacce Java strette.
- Costo AI ●● / umano ●●. L'AI gestisce bene entrambi, ma deve ricordare *dove* sta il confine e non far trapelare tipi Kotlin (funzioni con default, `suspend`, collezioni read-only) nelle firme Java; i platform type al confine annullano parte della null-safety proprio dove entrano i dati di Minecraft [10].
- Beneficio reale: null-safety e concisione *dentro* i moduli nuovi. Beneficio nullo sul debito esistente.
- **Verdetto: l'unica espansione di linguaggio sensata, solo per moduli nuovi e solo dopo pilota misurato (§3.1). Mai migrazione retroattiva di massa.**

### C. Java + Scala (DSL interni / moduli FP)
Scala per esprimere regole/decisioni come DSL interno tipato.
- Costo AI ●●● / umano ●●●. Scala 3 ha semplificato gli impliciti (given/using) proprio perché erano un ostacolo di apprendimento [12], ma resta il linguaggio con più modi di dire la stessa cosa; un collaboratore occasionale è tagliato fuori.
- **Verdetto: no per questo progetto. Se serve un DSL, meglio dati + interprete Java (opzione F), che Alex può leggere e modificare senza imparare Scala.**

### D. Java + Rust/C++ nativo (JNI) per performance
Libreria nativa per pathfinding/simulazione, chiamata da Java.
- Costo AI ●●● / umano ●●●, il più alto: build multi-piattaforma, packaging `.dll/.so/.dylib` nel jar, crash nativi che uccidono il processo, lifetime/riferimenti JNI, debug attraverso il confine; la documentazione stessa del crate `jni` mostra quanta cerimonia serva per una sola funzione [15]. Gli LLM sanno riparare errori Rust con feedback del compilatore (RustAssistant: ~74% di commit rotti reali riparati con GPT-4 [16]), ma il problema qui non è scrivere Rust: è mantenere il confine e la distribuzione per i giocatori.
- **Verdetto: solo davanti a un collo di bottiglia CPU misurato con profiler, isolabile in chiamate a grana grossa (batch), con fallback Java. Non per manutenibilità: la peggiora.**

### E. Java + Python (tooling offline) — già in uso, da formalizzare
Python per generazione asset, analisi log, simulazioni offline, script di manutenzione; **mai a runtime nella mod**.
- Costo AI ● / umano ●: l'AI è fortissima in Python, gli script sono usa-e-getta o quasi, nessun confine a runtime. Rischio: script che diventano infrastruttura critica senza test — mitigare tenendoli fuori dal percorso di build del jar o con output verificati.
- **Verdetto: sì, è il posto giusto per Python. Già presente in `tools/`; va solo dichiarato come regola.**

### F. Java + dati/DSL dichiarativo (JSON validato) per contenuti e regole — il moltiplicatore vero
Dialoghi, tratti culturali, prezzi, ricette sociali, parametri di comportamento, tabelle di eventi: fuori dal codice, in file dati con **schema, versione e validazione all'avvio** (errori che nominano file e campo), interpretati da un motore Java generico e testato.
- Costo AI ● / umano ●: l'AI genera e modifica dati in modo molto affidabile se lo schema è stretto; Alex può bilanciare contenuti senza ricompilare né leggere Java; la review di un diff JSON è alla portata di chiunque. La letteratura di game dev data-driven insiste su due condizioni: validare al caricamento con messaggi precisi e riferirsi alle cose per ID stabile, non per posizione [17].
- Rischio: JSON senza schema diventa "codice senza compilatore" — errori scoperti a runtime, campi rinominati che rompono in silenzio. Contromisure: schema JSON o validazione Java esaustiva in CI, test che caricano tutti i file dati, `formatVersion` in ogni file.
- Confine da non superare: **dati per contenuti e parametri, codice per meccanismi**. Se il "DSL" acquista condizioni annidate, variabili e cicli, è diventato un linguaggio di programmazione senza debugger: fermarsi prima.
- **Verdetto: sì, priorità alta. È l'unica "aggiunta di linguaggio" che riduce davvero il carico su `NpcEntity`, perché sposta fuori intere categorie di modifiche.**

### G. GLSL/shader
Solo client, solo se servono effetti visivi che il rendering vanilla non dà.
- Costo AI ●● / umano ●●: linguaggio piccolo ma con debugging povero (errori a runtime GPU, differenze tra driver); l'AI scrive GLSL discreto ma non può "vederlo" senza screenshot.
- **Verdetto: rimandare finché un bisogno visivo concreto non lo richiede; non è una leva di manutenibilità.**

### H. Tutto insieme (Java+Kotlin+Rust+Python+DSL+GLSL)
Ogni confine in più moltiplica build, CI, onboarding e modi di rompersi; con un manutentore principale AI + Alex, il costo di ricostruzione del contesto a ogni sessione esplode.
- **Verdetto: no. La regola pratica: un linguaggio per il runtime, uno per i dati, uno per gli strumenti offline. Tre è il massimo sostenibile qui, e il terzo (Python) è già fuori dal runtime.**

| Combinazione | Guadagno atteso | Costo permanente | Quando ha senso |
|---|---|---|---|
| A. Solo Java migliorato | Guardrail e confini interni | Basso | **Ora, come base** |
| B. + Kotlin moduli puri | Null-safety/concisione locale | Medio (confine JVM) | Nuovi moduli isolati, dopo pilota |
| C. + Scala | Espressività/DSL interno | Alto | Quasi mai qui |
| D. + Rust/C++ JNI | Performance CPU | Molto alto | Solo collo di bottiglia misurato |
| E. + Python offline | Velocità tooling | Basso | **Già ora, formalizzare** |
| F. + JSON/DSL dati | Contenuti fuori dal codice | Basso-medio (schema) | **Ora, priorità alta** |
| G. + GLSL | Effetti visivi | Medio | Solo bisogno visivo reale |

---

## 5. Il piano di manutenibilità che non richiede di cambiare linguaggio

In ordine di rapporto beneficio/costo. Nessuno di questi passi richiede di toccare il comportamento di gioco; tutti rendono più sicuro il lavoro AI successivo.

### 5.1 Portare i test esistenti dentro il percorso automatico (JUnit + CI)
I ~5.144 righe di test puri in `tools/` sono il capitale più sottovalutato del progetto: non girano in CI. Gradle supporta JUnit 5 con `useJUnitPlatform()` e dipendenze `testImplementation` standard [18]. Passi: creare `src/test/java`, migrare i test puri (brain, objective, trade, economy, family, invariants) a JUnit 5 mantenendo gli stub dove servono, far girare `gradle test` in GitHub Actions prima di `build`, pubblicare il report. I runner shell possono restare come scorciatoie locali. Effetto AI: ogni sessione può verificare in un comando se ha rotto qualcosa, e la CI diventa il revisore che non dimentica.

### 5.2 Spezzare le due classi grandi per responsabilità, con rete di sicurezza
Non un big-bang: estrazioni piccole e frequenti, ognuna preceduta da **test di caratterizzazione** (registrare il comportamento attuale, anche se imperfetto, prima di muovere il codice [19]) e seguita da compilazione+test verdi. Direzioni naturali da `NpcEntity`: percezione/memoria, pianificazione/obiettivi, azioni sul mondo (raccolta/costruzione/commercio), bisogni/vitalità, interazione sociale/dialogo, serializzazione NBT. `NpcEntity` dovrebbe diventare un coordinatore sottile che possiede stato e delega; i sottosistemi ricevono interfacce strette, non l'entità intera. Obiettivo pratico, non estetico: nessun file oltre ~1.500 righe tra quelli toccati spesso, così che l'AI carichi in contesto solo il modulo su cui lavora. La ricerca suggerisce di puntare a dimensione × frequenza di cambiamento, non alla purezza da manuale [8][9].

### 5.3 Rendere espliciti i confini: interfacce e `sealed`
Oggi 0 interfacce e 0 `sealed` in 65 file. Java 21 ha tutto il necessario: `record` per i dati, `sealed interface` + pattern matching `switch` esaustivo per gli insiemi chiusi di casi (decisioni, obiettivi, esiti di azioni, stati) [11]. Il guadagno per l'AI è concreto: aggiungere un caso nuovo fa **fallire la compilazione in ogni `switch` che lo dimentica**, trasformando una classe di bug silenziosi ("nuovo obiettivo non gestito da qualche parte") in errori localizzati. Le interfacce ai confini tra package (brain↔objective↔economy…) rendono anche possibili test con finti collaboratori e, un domani, un modulo Kotlin dietro la stessa interfaccia senza toccare il resto.

### 5.4 Nullabilità annotata: recuperare in Java il vantaggio principale di Kotlin
Adottare JSpecify (`@NullMarked` a livello di package, `@Nullable` dove serve) e far rispettare le annotazioni in compilazione con NullAway (plugin di Error Prone; overhead di build dichiarato <10%, controlli simili alla null-safety di Kotlin/Swift) [20]. Da fare per package, partendo dai moduli puri e nuovi, non con una passata su 9.409 righe. In parallelo Error Prone in generale intercetta a compile-time pattern che compilano ma sono quasi certamente sbagliati [21]. Regola di adozione: **warning nuovi = errori; il pregresso si bonifica per moduli**, altrimenti il rumore sommerge il segnale e l'AI impara a ignorarlo.

### 5.5 Modularizzazione vera, ma leggera
I package attuali bastano come moduli logici se si aggiungono: direzione delle dipendenze dichiarata (es. `brain`/`objective` non dipendono da `client`; i moduli puri non importano API Minecraft dove evitabile) e un test di architettura che la fa rispettare (ArchUnit verifica dipendenze tra package e cicli da normali test JUnit [22]). Sottoprogetti Gradle separati (`:core`, `:mod`) solo quando i confini sono stabili: prima sarebbero attrito di build senza beneficio. Il criterio "puro vs Minecraft" è anche quello che decide dove un domani Kotlin potrebbe entrare (opzione B) e dove i test girano senza stub.

### 5.6 Processo AI: cambi piccoli, review umana mirata
- Un cambiamento = un tema, diff leggibile da Alex in pochi minuti; la letteratura DORA collega i changeset grandi alla perdita di stabilità [7], e GitClear alla crescita per duplicazione [6]: la contromisura è chiedere all'AI, prima di scrivere codice nuovo, di cercare l'esistente da riusare e di dichiarare cosa ha trovato.
- Loop obbligatorio per ogni modifica: compila → test puri → (se tocca comportamento) prova in gioco. Gli errori del compilatore sono feedback per l'AI, non fastidi da aggirare con cast e `null` di comodo.
- Review umana dove conta: Alex non deve revisionare 500 righe di boilerplate, ma le decisioni (nuovi stati, nuovi confini, cambi di bilanciamento, schema dati). Per questo i diff devono separare meccanica (spostamenti/rinomin) da comportamento.
- Onboarding: un collaboratore nuovo (o Alex tra sei mesi, o una nuova sessione AI) deve poter rispondere in mezz'ora a: dove vive X, come lo testo, cosa non devo toccare. Servono una mappa dei moduli aggiornata, convenzioni scritte (naming, nullabilità, dove vanno i contenuti: dati o codice) e comandi unici (`gradle test`, avvio client). Java massimizza la probabilità che un collaboratore Minecraft sia produttivo subito; ogni linguaggio in più alza la soglia.

### 5.7 Debito tecnico: registrarlo e pagarlo a rate
Il debito qui ha nomi precisi: concentrazione in `NpcEntity`/`CampManager`, null impliciti, test fuori CI, contenuti nel codice, assenza di interfacce. Va tenuto un registro breve (debito, costo che genera, rata di pagamento pianificata) e ogni feature nuova dovrebbe pagare una piccola rata nel modulo che tocca (estrazione, annotazioni, test) invece di aggiungere righe alla classe grande. Senza registro, il debito AI-assistito cresce in silenzio perché generare è facile e consolidare non viene mai chiesto [6][7].

---

## 6. Raccomandazione finale e condizioni di revisione

**Architettura linguistica consigliata per NPC Life:**

1. **Runtime: Java 21** per tutto il codice della mod, usando sul serio record/sealed/pattern matching e nullabilità annotata con controllo in build.
2. **Contenuti: dati JSON validati** (schema + versione + test di caricamento in CI) per dialoghi, cultura, prezzi, parametri e tabelle; motore Java generico e testato.
3. **Strumenti: Python offline** per asset/analisi/simulazioni, fuori dal runtime e dal percorso critico di build.
4. **Kotlin: solo come esperimento misurato** su un nuovo modulo puro, se dopo i passi §5 resta un dolore specifico (null-check, verbosità) che Java+strumenti non hanno risolto. Decisione basata su numeri del pilota, non su preferenze.
5. **Scala, Rust/C++ nativi, GLSL: no**, finché non compare rispettivamente un bisogno di DSL che i dati non coprono, un collo di bottiglia CPU misurato e isolabile, un effetto visivo concreto.

**Condizioni che farebbero cambiare idea:** un pilota Kotlin con riduzione netta di difetti/giri di riparazione a parità di compito; l'arrivo di un collaboratore stabile che porta Kotlin (o Scala) come competenza principale; profiling che mostra un hotspot CPU fuori dal controllo Java; contenuti così numerosi da richiedere un vero linguaggio di scripting per dialoghi (da valutare allora contro JSON più ricco, non in astratto).

La sintesi brutale: **NPC Life non ha un problema di linguaggio, ha un problema di concentrazione e di guardrail non collegati.** Java 21 con test in CI, confini espliciti, nullabilità controllata e contenuti in dati è più manutenibile — per Alex, per un collaboratore e per l'AI — di qualsiasi traduzione in un linguaggio più elegante che conservi la stessa forma.

---

## Fonti

1. Cassano et al., *MultiPL-E: A Scalable and Polyglot Approach to Benchmarking Neural Code Generation*, IEEE TSE 2023 — https://ieeexplore.ieee.org/document/10103177 (PDF: https://mgree.github.io/papers/2022_multiple.pdf)
2. Zan et al., *Multi-SWE-bench: A Multilingual Benchmark for Issue Resolving*, 2025 — https://arxiv.org/abs/2504.02605?context=cs.AI
3. JetBrains, *State of Developer Ecosystem 2024* (23.262 developer) — https://www.jetbrains.com/lp/devecosystem-2024/
4. Mündler et al., *Type-Constrained Code Generation with Language Models*, PLDI 2025 — https://openreview.net/notes/edits/attachment?id=Pnp4e1xR4p&name=pdf
5. Scala 3, *Explicit Nulls* (documentazione ufficiale, feature opt-in) — https://scala-lang.org/api/3.6.2/docs/docs/reference/experimental/explicit-nulls.html
6. GitClear, *AI Copilot Code Quality 2025* (211M righe cambiate) e discussione critica — sintesi in https://gitla.com/blog/ai-technical-debt e https://software-online-review.com/2026/11/04/hidden-cost-ai-generated-code-technical-debt-2026/
7. DORA, *Accelerate State of DevOps Report 2024* — sintesi in https://gitla.com/blog/dora-metrics-ai
8. Olbrich, Cruzes, Basili, Zazworka, *Are all code smells harmful? A study of God Classes and Brain Classes…*, ICSM 2010 — https://dl.acm.org/doi/10.1109/ICSM.2010.5609564
9. Sjöberg et al., *Quantifying the Effect of Code Smells on Maintenance Effort*, IEEE TSE 2013 — https://www.mn.uio.no/ifi/personer/vit/dagsj/sjoberg.yamashita.anda.mockus.dyba.tse.2013.pdf
10. Kotlin, *Calling Java from Kotlin* — platform type e annotazioni di nullabilità — https://kotlinlang.org/docs/java-interop.html
11. Oracle, *Java Language Changes* (record JEP 395, sealed JEP 409, pattern matching switch JEP 441, record pattern JEP 440) — https://docs.oracle.com/en/java/javase/22/language/java-language-changes.html
12. Scala 3, *Why Scala 3?* e riferimento (given/using, semplificazione impliciti) — https://docs.scala-lang.org/scala3/book/why-scala-3.html ; https://docs.scala-lang.org/scala3/reference/overview.html
13. Confronti Java/Kotlin e cifre di riduzione righe (fonti secondarie, da trattare con cautela) — https://www.baeldung.com/kotlin/java-vs-kotlin ; https://www.netguru.com/blog/kotlin-or-java-for-android-app
14. Li, Qi, Yu, Liang, Mo, Yang, *Exploring multi-programming-language commits and their impacts on software quality* (18 progetti Apache) — sintesi in https://lacuna.tiptreesystems.com/work/exploring-multi-programming-language-commits
15. Crate `jni` (Rust), documentazione — https://docs.rs/jni/0.21.1/jni/
16. Deligiannis et al., *Fixing Rust Compilation Errors using LLMs* (RustAssistant) — https://ar5iv.labs.arxiv.org/html/2308.05177v2
17. Data-driven design e validazione contenuti di gioco — https://kindatechnical.com/game-development/data-driven-content-defining-entities-in-data ; https://egmatic.com/blog/json-game-development
18. Gradle User Manual, *Testing in Java & JVM projects* (JUnit 5) — https://docs.gradle.org/4.8/userguide/java_testing.html ; JUnit 5 User Guide — https://docs.junit.org/5.0.3/user-guide/
19. Characterization test (Feathers) — https://en.wikipedia.org/wiki/Characterization_test?ref=hackernoon.com
20. NullAway (Apache/Uber), null-checking annotato per Java — https://github.com/apache/nullaway
21. Error Prone (Google), bug pattern a compile-time — https://errorprone.info/bugpatterns
22. ArchUnit, test di architettura per Java — https://www.archunit.org/userguide/html/000_Index.html

*Misure locali: conteggi diretti su `src/` e `tools/` del repository al 29 dicembre 2026 (65 file Java, 29.906 righe; `NpcEntity` 9.409; test puri `tools/` 25 file/~5.144 righe fuori CI). Le stime di riduzione righe per Kotlin/Scala in §3.1 sono scenari ragionati, non misure: vanno verificate con un pilota prima di qualsiasi decisione.*
