# NPC Life — Performance JVM e mappa completa delle combinazioni di linguaggi

**Ricerca 2/5 — studio linguaggio**
**Contesto:** Minecraft Java 1.21.1, Fabric, Java 21, Mojang mappings, ~65 file / ~29,9k righe, AI NPC complessa tick-based, single-player (server integrato), MSPT critico, pubblicazione futura.
**Data:** 29 dicembre 2026
**Ambito:** non solo “Java contro native”, ma tutte le combinazioni realistiche: Java+Kotlin e altri linguaggi JVM, Rust/C++/C/Go/Zig per calcoli pesanti, Python e tool esterni, GLSL/GPU, JSON/dati/DSL/script, JavaScript/Graal/Lua/Rhino, WebAssembly, processo separato/IPC, librerie native specializzate (SQLite, compressione, ML).

---

## 0. Verdetto in una pagina

### 0.1 La risposta breve

**Tenere il cervello NPC in Java, sul server thread per le decisioni che toccano il mondo e su thread Java separati per i calcoli puri su snapshot immutabili. Aggiungere un secondo linguaggio solo per un ruolo preciso, misurato, con un confine dati stretto.**

In ordine di sensatezza per NPC Life oggi:

1. **Java 21 da solo + dati JSON/NBT/datapack-like + DSL interna dichiarativa** — la base. Nessuna dipendenza nuova, massima compatibilità Fabric, debug unico, nessun confine di serializzazione. È la scelta di default finché il profiling non dimostra un collo di bottiglia denso e isolabile.
2. **Java + Kotlin (opzionale, solo per moduli nuovi non-Mixin)** — sensato come scelta di *produttività/leggibilità*, **non** di performance: compila in bytecode JVM, prestazioni equivalenti a Java a parità di algoritmo. Costa una dipendenza (`fabric-language-kotlin`, che impacchetta stdlib + kotlinx) o lo shadowing della stdlib. Non riscrivere 29,9k righe per questo.
3. **Java + Rust (o C++) via JNI, in futuro, solo per kernel densi e batch** — sensato *se e solo se* un kernel misurato (pathfinding su griglia piatta, flow-field, collisioni/cramming, noise/worldgen, compressione) consuma una fetta grande e stabile del tick e può ricevere array primitivi in blocco, senza callback per-blocco/per-NPC verso Java. Richiede fallback Java puro, binari per piattaforma, CI multi-OS.
4. **Java + Python/tool esterni fuori dal gioco** — molto sensato per analisi log, generazione dati, bilanciamento, test di simulazione offline, pipeline asset. **Insensato come cervello NPC in tempo reale** dentro o accanto al tick: CPython è circa un ordine di grandezza più lento di Java/C++ sul calcolo puro e aggiunge IPC + serializzazione.
5. **Java + JSON/dati + piccole regole dichiarative** — molto sensato e sottovalutato: profili, lavori, ricette sociali, dialoghi, soglie, pesi utility, template edifici in dati; il *motore* resta Java compilato. È “scripting” senza interprete.
6. **Java + Lua/JS scriptati per contenuti di terzi** — sensato solo se in futuro si vuole dare a utenti/modpack autori la possibilità di scrivere comportamenti senza ricompilare. Non è un’ottimizzazione: è una feature di estensibilità, con costi di sandbox, API stabile, budget CPU per script.
7. **GLSL/compute GPU** — sensato per rendering (shader, LOD, particelle) ed eventualmente, molto più avanti, per flow-field/visibilità massivi e asincroni. Insensato per la logica decisionale NPC: readback GPU→CPU, sincronizzazione e divergenza dei branch lo rendono inadatto a decisioni tick-critical, e su server dedicato la GPU può non esserci.
8. **WASM** — interessante come *sandbox portabile* per plugin/regole di terzi o per riusare una libreria Rust/C senza binari per OS, ma in Java puro (Chicory AOT) è sensibilmente più lento del native e del Java equivalente ben scritto; con Wasmtime via JNI si reintroduce il native che si voleva evitare. Non è una via per velocizzare il cervello.
9. **Processo separato (“cervello esterno”)** — sensato per isolamento dai crash, ML pesante, o simulazione lenta non tick-critical (pianificazione a lungo termine, economia di fondo). Insensato per decisioni per-tick sincrone: la latenza IPC pura è piccola (µs), ma serializzazione dello stato mondo + scheduling + allineamento al tick aggiungono da frazioni di ms a un intero tick (50 ms) di ritardo decisionale.

### 0.2 Il punto centrale, detto senza giri

Il problema di performance di NPC Life **non è il linguaggio**. È, in ordine:

1. **Quante volte** si fa un lavoro (ogni tick? ogni NPC? ogni blocco intorno?);
2. **Con quale algoritmo e struttura dati** (ricerche lineari su liste, `HashMap` con boxing, stream/allocation per tick, A* rieseguito da zero, scansioni di chunk);
3. **Su quale thread** (tutto sul server thread vs calcoli puri spostati fuori, con budget e time-slicing);
4. Solo alla fine: **in quale linguaggio** è scritto il loop interno rimasto.

Le prove sono nel mondo Minecraft stesso: Lithium, scritto in Java puro, taglia circa il 35–50% dell’MSPT riscrivendo strutture dati interne (AI, collisioni, POI, ticking) senza native [^lithium-bench] [^lithium-test]. Al contrario, le mod native Rust recenti (Nephritis, Ferrite, ForgeRust) guadagnano dove il lavoro è *denso, regolare e batchabile* — cramming di migliaia di entità, noise, compressione, indicizzazione spaziale — e tutte mantengono un fallback Java puro e binari per più piattaforme [^nephritis] [^ferrite] [^forgerust]. Nessuna di esse sposta “l’AI decisionale” in Rust: spostano kernel numerici.

Uno studio USENIX ATC ’22 su runtime gestiti misura OpenJDK a circa **1,43× il tempo di C++** in media sulle loro applicazioni, mentre CPython è a circa **29,5×** [^usenix]. Traduzione pratica: passando un loop Java ben scritto a C++/Rust ci si aspetta, tipicamente, un fattore ~1,2–2× sul solo kernel (di più solo con SIMD/layout dati che Java non può esprimere), non 10×. Passandolo a Python ci si aspetta di *perdere* un fattore ~10–30×. Chi promette 10× da Java a native, di solito sta confrontando Java ingenuo (allocation, boxing, ricerche lineari) con native ottimizzato (array piatti, SoA): quel guadagno è quasi tutto recuperabile restando in Java con le stesse strutture dati.

### 0.3 Cosa NON fare

- Non riscrivere il cervello in C++/Rust/Python “per la performance” senza un profilo spark/JFR che mostri un kernel isolabile sopra soglia (vedi §11, gate decisionali).
- Non chiamare native **per NPC o per blocco**: il costo di attraversamento è piccolo (decine di ns) ma le callback verso oggetti Java/Minecraft, le conversioni e la perdita di inlining JIT distruggono il vantaggio e la manutenibilità.
- Non usare Panama FFM su Java 21 / MC 1.21.1: in Java 21 è *preview* (JEP 442) e richiede `--enable-preview` a compile-time e runtime [^jep442] — flag che una mod Fabric non può imporre al launcher dell’utente. Su 1.21.1 la via native è JNI (o JNA, sconsigliata nei loop caldi). Panama diventa interessante quando la mod seguirà una versione di Minecraft su Java 22+ (FFM finale, JEP 454) [^ffm-final].
- Non introdurre GraalJS/Truffle sperando in velocità sul JDK stock di Minecraft: senza il compilatore Graal (libgraal/JVMCI), GraalJS gira interprete ed è decine di volte più lento; Minecraft gira su OpenJDK/Temurin, non su GraalVM [^graaljs-stock].
- Non mettere decisioni sincrone per-tick in un processo esterno o in GPU: il ritardo decisionale e la serializzazione costano più del calcolo risparmiato.

---

## 1. Il budget reale: 50 ms, ma non tutti per gli NPC

Minecraft simula a 20 tick/s: **50 ms di budget per tick** (MSPT). Se un tick finisce in 12 ms, il server dorme 38 ms; se ne impiega 55, il gioco resta indietro (rubber-banding, blocchi che si rompono in ritardo) [^mspt]. In single-player il “server” è integrato nello stesso processo del client: il tick compete per CPU anche con rendering, meshing dei chunk e GC, spesso su laptop con 4–8 core e limiti termici.

Budget indicativo da tenere in testa (macchina media, mondo normale, senza modpack pesante):

| Voce | MSPT tipico | Note |
|---|---:|---|
| Vanilla (chunk tick, entità vanilla, redstone leggera, IO ammortizzato) | 5–15 ms | Sale molto con farm, villager, hopper |
| Rendering/meshing (client, altri thread ma stessa CPU) | fuori MSPT, ma contende core e cache | In single-player conta eccome |
| GC ammortizzato (G1 ben dimensionato) | 0,5–3 ms equivalenti | A spike se heap/allocazioni sbagliati (§4) |
| **Spazio realistico per NPC Life senza far sentire lag** | **~5–15 ms** | Obiettivo: p95 MSPT totale < 40 ms, p99 < 50 ms |

Da qui il conto che decide tutto — **budget per NPC per tick** se si hanno, poniamo, 10 ms per la mod:

| NPC attivi simulati | Budget/NPC/tick | Budget/NPC se si decide 1 volta/s (ogni 20 tick) |
|---:|---:|---:|
| 50 | 200 µs | 4 ms per decisione |
| 200 | 50 µs | 1 ms per decisione |
| 500 | 20 µs | 400 µs per decisione |
| 1.000 | 10 µs | 200 µs per decisione |
| 5.000 | 2 µs | 40 µs per decisione |

Lettura: con 50–200 NPC “veri” (scala attuale e prossima di NPC Life: accampamenti, famiglie, leader), il budget è **generoso** per logica decisionale Java anche complessa, *purché* le decisioni pesanti siano a bassa frequenza (utility/planning ogni 10–100 tick, non ogni tick) e il per-tick resti leggero (seguire un path, controllare timer, sensori economici e sfalsati). A 1.000+ NPC sempre attivi, invece, anche Java ottimo richiede LOD simulativo (decisioni più rare/lontane, aggregazione per gruppo) — e nemmeno Rust salva se ogni NPC fa A* completo ogni secondo: è un problema di *quantità di lavoro*, non di linguaggio.

Corollario: la prima ottimizzazione è **frequenza e raggio** (chi pensa, quanto spesso, quanto lontano guarda), la seconda è **strutture dati**, la terza è **thread**, la quarta — lontana — è il linguaggio del kernel.

### 1.1 Tipologia del workload NPC Life

Non tutto il codice NPC è uguale; ogni classe ha un linguaggio “giusto” diverso:

| Classe di lavoro | Esempi NPC Life | Carattere | Dove gira bene |
|---|---|---|---|
| **Decisionale branchy** | utility AI, obiettivi, leader che assegna compiti, relazioni, dialogo combinatorio, economia/regole | Molti branch, oggetti, stringhe, mappe; bassa densità numerica | **Java** (JIT, GC, librerie). Native non aiuta: è pointer-chasing logico |
| **Ricerca su grafo** | A*/JPS su voxel, scelta destinazione, raggiungibilità | Accessi irregolari a blocchi; costo dominato da *quanti* nodi e da come si leggono i blocchi | Java con cache/snapshot piatti; native solo su griglia piatta batch; GPU solo flow-field massivo |
| **Spaziale/denso** | collisioni, cramming, “chi è vicino a chi”, LOS di massa, sensori | Loop regolari su array; SIMD possibile | Java SoA già forte; **Rust/C++ SIMD** è il candidato native n.1 |
| **Numerico puro** | noise, terrain scoring, worldgen/pregen, compressione | Matematica densa, senza oggetti | Java buono; native/GPU possono dare 2–7× sui kernel giusti |
| **IO/serializzazione** | salvataggio NBT, chunk, rete | Attesa e copie, non calcolo | Java; native solo compressione (zstd/libdeflate) |
| **Contenuti/regole** | profili, lavori, pesi, template, dialoghi | Dati che cambiano più spesso del codice | **JSON/dati + DSL dichiarativa** interpretata da Java |
| **Rendering** | skin, animazioni, particelle, LOD | GPU, per-frame | **GLSL** (shader) + Java per la scena |
| **Offline/tool** | analisi log, bilanciamento, generazione dati, test simulazione | Nessun vincolo tick | **Python** (o Java) fuori dal gioco |

La riga decisiva è la prima: il “cervello” di NPC Life è in gran parte *logica branchy su oggetti*. È esattamente il workload dove Java JIT è competitivo con C++ (studio USENIX: 1,43× medio [^usenix]) e dove un confine JNI/IPC aggiunge solo costi. I kernel densi esistono (pathfinding, sensori, collisioni), ma sono *sotto* il cervello, non il cervello.

---

## 2. Quanto è veloce davvero la JVM per questo lavoro

### 2.1 JIT HotSpot: il compilatore che conosce i tuoi NPC

HotSpot compila i metodi caldi in codice macchina con profilazione runtime: inlining (anche speculativo, con deottimizzazione se le assunzioni cadono), escape analysis con scalar replacement (oggetti che non “scappano” dal metodo non vengono nemmeno allocati sull’heap), eliminazione di branch mai presi, loop unrolling/vettorizzazione parziale (Superword). Il vantaggio rispetto a un compilatore statico è che ottimizza sul comportamento *reale* di quella sessione: quali obiettivi vengono scelti davvero, quali classi concrete arrivano davvero in quel call site [^jit].

Limiti onesti:

- **Warmup:** i primi secondi/minuti il codice è interpretato o compilato C1; una mod che “scatta” all’ingresso nel mondo spesso sta pagando warmup + class loading + generazione chunk insieme. Si mitiga evitando di far partire tutto insieme e accettando che i benchmark vanno fatti a regime (≥ qualche minuto).
- **Niente controllo fine su layout/SIMD:** Java non ha struct per valore (in attesa di Valhalla), niente puntatori, niente intrinsics SIMD espliciti fuori dalla Vector API (incubatore, non disponibile come dipendenza pulita su MC 1.21.1/Java 21). Array di primitivi (`float[]`, `int[]`, `long[]`) sono lo strumento SoA disponibile — e funzionano bene.
- **Bounds check e null check:** quasi sempre eliminati o hoistati dal JIT nei loop; restano un costo piccolo nei accessi irregolari.
- **Polimorfismo megamorfico:** interfacce con molte implementazioni calde nello stesso call site (es. un `Goal` con 40 implementazioni tutte attive) impediscono l’inlining. Si mitiga con dispatch per tipo raggruppato, tabelle, o separazione dei loop per categoria — di nuovo, struttura, non linguaggio.

### 2.2 Allocazioni: veloci da fare, costose da accumulare

Allocare in Java è, nel caso comune, un *bump-the-pointer* nel TLAB (thread-local allocation buffer): 1–2 cicli, senza lock, spesso più economico di un `malloc` C++ generico; gli oggetti morti giovani vengono reclamati in blocco resettando il puntatore, senza free individuali [^tlab]. Il costo vero non è allocare: è **il tasso di allocazione** che avvicina le GC e **la sopravvivenza** (oggetti che vivono abbastanza da essere copiati/promossi).

Per NPC Life le regole pratiche sono note ma vanno misurate:

- Niente `Stream`, lambda che catturano, `Optional`, stringhe formate, `BlockPos`/`Vec3` nuovi, liste temporanee nei loop per-tick/per-NPC. Riutilizzare buffer e oggetti “scratch” per thread.
- Boxing: `HashMap<Integer, …>`, `List<Double>` ecc. nei percorsi caldi costano allocation + pointer chasing. Preferire array primitivi, mappe primitive specializzate scritte in casa o già presenti, o chiavi `long` impacchettate.
- Le collezioni vanilla/Minecraft vanno usate consapevolmente: molta dell’ottimizzazione Lithium consiste nel sostituire stream e lookup boxed nei sensori Brain/GoalSelector con bitset e array lineari allocation-free [^lithium-bench].

### 2.3 GC su Java 21: G1 di default, ZGC generazionale disponibile

Minecraft 1.21.x gira su Java 21, che include **Generational ZGC** (JEP 439): pause stop-the-world tipicamente sub-millisecondo, perché marcatura e relocation sono concorrenti (load barrier colorati) [^zgc-azul]. G1, il default, ha pause di evacuazione stop-the-world: con heap e flag sensati sono decine di ms; con heap enorme e flag di default in scenari Minecraft possono diventare centinaia di ms [^gc-mc] [^zgc-mineguard].

Ma attenzione al contesto mod: **la mod non sceglie i flag JVM dell’utente.** Il launcher Mojang e i launcher di terze parti impostano heap e GC; la maggior parte degli utenti non toccherà mai `-XX:+UseZGC -XX:+ZGenerational` (in Java 21 servono entrambi i flag; `-XX:+UseZGC` da solo attiva lo ZGC non generazionale, inadatto al churn di oggetti giovani di Minecraft [^gc-mc]). Quindi:

- Progettare per **G1 con heap 2–6 GB** (profilo utente tipico), non per ZGC.
- L’unico controllo reale è **allocare poco nei percorsi caldi** e non tenere grafi di oggetti enormi e longevi con molti riferimenti incrociati (costo di marcatura/scansione).
- Documentare flag consigliati è lecito come *consiglio* (heap non eccessivo; ZGC generazionale per macchine con ≥6 core e RAM abbondante, sapendo che costa ~5–9% di throughput per i barrier e richiede più headroom [^gc-mc]), ma la mod deve restare fluida senza.

Un processo native separato o una libreria native non “risolvono il GC”: spostano memoria fuori heap (non limitata da `-Xmx`, invisibile ai heap dump, da liberare a mano) e, se il confine è mal disegnato, aggiungono copie che allocano comunque lato Java.

### 2.4 Thread Java: il parallelismo gratis che spesso si dimentica

Prima di native/IPC/GPU, la mossa con il miglior rapporto guadagno/costo è **spostare calcoli puri fuori dal server thread, restando in Java**:

- Snapshot immutabile e piatto del necessario (griglia di costi `byte[]/short[]`, posizioni `float[]`, stato NPC in array) costruito sul server thread in modo economico e incrementale;
- Worker pool piccolo (1–3 thread, priorità bassa, code limitate con policy di scarto/accodamento: un path vecchio è inutile, meglio ricalcolarlo che eseguirlo tardi);
- Risultati applicati sul server thread a inizio tick, con validazione (il mondo può essere cambiato: il path è un *consiglio*, il movimento resta controllato tick per tick).

Questo è lo schema degli async pathfinding esistenti: solo la ricerca A* gira fuori, su regione read-only, senza tickare entità o collisioni fuori thread, perché lo stato mondo Minecraft è un grafo mutabile enorme senza disciplina di lock e non è thread-safe [^pathweaver] [^mc-single-thread]. Lo stesso vale per pianificazione leader, utility di fondo, pregen, scoring terreno: tutto ciò che può tollerare 1–20 tick di ritardo decisionale può uscire dal tick senza uscire dal processo né dal linguaggio.

Virtual thread (Java 21, finali) aiutano per IO bloccante, non per calcolo CPU: per i kernel servono thread piattaforma in numero legato ai core.

---

## 3. Il costo dei confini: JNI, JNA, Panama FFM

Attraversare da Java a native costa, per chiamata, **decine di nanosecondi** — poco in assoluto, decisivo solo se si attraversa troppo spesso o con troppi dati convertiti.

| Meccanismo | Overhead chiamata vuota (ordini di grandezza) | Stato su Java 21 / MC 1.21.1 | Giudizio per NPC Life |
|---|---|---|---|
| Chiamata Java→Java (inlinata) | ~0–1 ns | — | Riferimento |
| **Panama FFM** downcall ottimizzata | ~5–50 ns a seconda di benchmark/firma; ~12% più veloce di JNI nei microbenchmark JMH citati (49,7 vs 56,6 ns/op) [^ffm-bench]; con `isTrivial/critical` ancora meno [^ffi-bench] | **Preview (JEP 442), richiede `--enable-preview`** [^jep442] | **Non usabile** in una mod 1.21.1 distribuita; da rivalutare su MC con Java 22+ (FFM finale JEP 454 [^ffm-final]) |
| **JNI** | ~15–60 ns + costo conversione argomenti/stringhe/array | Pienamente disponibile; richiede glue C/C++/Rust e binari per piattaforma | L’unica via native pratica oggi; solo batch |
| **JNA** | ~7% delle prestazioni di JNI nelle chiamate semplici (cioè ~14× più lento), anche con direct mapping [^ffi-bench] | Disponibile come libreria | **Mai nei loop caldi**; al massimo per chiamate rare di sistema |
| Callback native→Java (upcall) | Più costosa della downcall; impedisce ottimizzazioni, richiede attach thread se da thread native | Disponibile via JNI | Da evitare per-blocco/per-nodo: è il modo sicuro per perdere il vantaggio native |

Il conto che conta non è “50 ns a chiamata” in astratto, ma **quante chiamate per tick**:

- 1 chiamata batch per tick con array da 100 KB: overhead ~50 ns + copia/lettura array — trascurabile.
- 200 NPC × 1 chiamata ciascuno: 200 × ~50 ns = 10 µs — trascurabile, *se* dentro ogni chiamata c’è lavoro vero (≥10–50 µs) e nessun callback.
- 200 NPC × pathfinding che richiama Java per ogni nodo espanso (poniamo 2.000 nodi × 200 = 400.000 callback): anche a soli 50 ns l’una sono 20 ms di puro attraversamento, più conversioni, più perdita di inlining — **il tick è già finito**. Questo è l’anti-pattern da proibire per design: il native deve ricevere uno snapshot piatto e restituire un risultato piatto, senza mai chiedere a Minecraft “che blocco c’è qui?” nodo per nodo.

Regole di confine, se un giorno ci sarà native:

1. **Batch, sempre:** una chiamata per sistema per tick (o per richiesta asincrona), mai per entità/nodo.
2. **Array primitivi o buffer diretti riutilizzati**, layout SoA documentato e versionato; niente oggetti Java, stringhe o mappe attraverso il confine nei percorsi caldi.
3. **Nessun callback** nel kernel; le classificazioni di blocchi/materiali vengono precalcolate lato Java in tabelle `byte[]` indicizzate da id.
4. **Fallback Java puro** sempre presente e testato (piattaforma non supportata, libreria che non carica, antivirus, architettura esotica): il native è un acceleratore opzionale, non un requisito — come fanno Nephritis/Ferrite/ForgeRust [^nephritis] [^ferrite] [^forgerust].
5. **Oracle test:** stesso input → stesso output (o entro tolleranza dichiarata) tra Java e native, in CI, su ogni piattaforma distribuita.

### 3.1 Sicurezza e crash: il native non ha rete

Codice native gira nello stesso processo della JVM senza bounds check né GC: un accesso invalido non è un’eccezione Java catturabile, è un crash del processo (`hs_err_pid*.log`), potenzialmente con corruzione silenziosa dell’heap prima del crash [^jni-crash] [^jni-unsafe]. Rust riduce drasticamente questa classe di bug *nel codice safe*, ma restano: blocchi `unsafe`, FFI con puntatori/lunghezze sbagliati, panic che attraversano il confine FFI (vanno catturati con `catch_unwind` e tradotti in codice d’errore), e bug logici che scrivono nei buffer condivisi. C++ richiede disciplina equivalente senza l’aiuto del borrow checker.

Implicazione per NPC Life: un bug Java in un obiettivo NPC è uno stack trace e magari un NPC fermo; un bug native è **il gioco che si chiude e l’utente che perde il mondo non salvato**. Per una mod in pubblicazione questo pesa quanto i millisecondi: il kernel native deve essere piccolo, puro, fuzzabile e con validazione degli input al confine.

---

## 4. Mappa completa delle combinazioni

Legenda: **Sensatezza** per NPC Life (ora / in futuro / mai), **Performance** attesa rispetto a Java ben scritto sullo stesso algoritmo, **Dipendenze/distribuzione**, **Manutenzione**.

### 4.1 Tabella madre

| # | Combinazione | Ruolo sensato | Performance | Dipendenze / distribuzione | Manutenzione | Verdetto |
|---|---|---|---|---|---|---|
| 1 | **Java puro** | Tutto: cervello, pathfinding, sistemi | Riferimento (1×) | Nessuna extra; un JAR per tutte le piattaforme | Un linguaggio, un debugger, stack trace unici | **Base ora** |
| 2 | **Java + JSON/NBT/dati + DSL dichiarativa** | Contenuti, pesi, profili, template, dialoghi | Neutra/positiva (meno codice, cache) | Nessuna; dati ricaricabili | Bassa; validazione schema da curare | **Sì, subito** |
| 3 | **Java + Kotlin** | Moduli nuovi, config, DSL interne | ~1× (stesso bytecode/JIT) | `fabric-language-kotlin` o stdlib shadowata (MB) | Due stili; Mixin restano Java | Opzionale, non per performance |
| 4 | **Java + Scala** | Logica funzionale/dati | ~1× se statico; collezioni immutabili possono allocare | `scala-library` (+ scala3-library) da includere | Alta per il team; ecosistema mod quasi assente | No, salvo competenza preesistente |
| 5 | **Java + Groovy** | Script/build, regole dinamiche | Dinamico: più lento nei loop; `@CompileStatic` ~Java | Runtime Groovy da includere | Media; tipizzazione debole nei punti critici | No nel tick; ok tooling |
| 6 | **Java + Clojure** | Dati immutabili, concorrenza | Buona per dati persistenti, overhead di avvio/strutture | Runtime Clojure da includere | Alta; pochi modder la leggono | No |
| 7 | **Java + Rust via JNI (batch)** | Kernel densi: spaziale, flow-field, noise, compressione | 1,2–3× kernel; >3× solo SIMD/layout | Binari Win/Linux/macOS × x64/arm64 + fallback | Alta: due toolchain, CI multi-OS, oracle test | **Futuro, a gate misurato** |
| 8 | **Java + C++ via JNI (batch)** | Come Rust; riuso librerie C++ esistenti | Come Rust | Come Rust + rischio ABI/libstdc++ | Alta; memoria manuale | Futuro solo se serve una libreria C++ specifica |
| 9 | **Java + C via JNI** | Librerie C mature (zstd, sqlite, libdeflate) | Ottima nel suo dominio | Binari per piattaforma (spesso già impacchettati dalla libreria) | Media | Sì per librerie, non per scrivere il cervello |
| 10 | **Java + Go via cgo/shared lib** | Servizi, rete | Buona, ma runtime Go in-process (GC, thread) è ospite scomodo in JVM | Binari per piattaforma, dimensioni MB | Alta; interop scomoda | No in-process; possibile sidecar |
| 11 | **Java + Zig via C ABI/JNI** | Kernel piccoli, cross-compile facile | Come C | Binari per piattaforma; ecosistema giovane | Alta; pochi esempi mod | No ora; osservare |
| 12 | **Kotlin/Native** | Libreria native da codice Kotlin | Native vero | Binari per piattaforma; interop JVM scomoda | Alta | No: peggio di Rust per questo uso |
| 13 | **Java + Python esterno (tool)** | Analisi, bilanciamento, generazione dati, test offline | Irrilevante (fuori tick) | Nessuna per l’utente finale se solo tool dev | Bassa | **Sì, per sviluppo** |
| 14 | **Java + Python nel tick (Jython/GraalPy/CPython IPC)** | “Cervello in Python” | ~10–30× più lento sul calcolo puro [^usenix]; GIL | Runtime enorme o processo+IPC | Alta | **Mai per decisioni tick** |
| 15 | **Java + Lua (LuaJ, puro Java)** | Script contenuti/terzi, regole moddabili | Interprete: molto più lento di Java nei loop; ok per eventi rari | Una libreria JAR, portabile | Media: API+sandbox+budget | Solo come feature estensibilità |
| 16 | **Java + JS Rhino (stile KubeJS)** | Script contenuti/terzi | Compila a bytecode ma semantica dinamica: lento nei loop caldi | Libreria Rhino (+ fork) | Media-alta | Solo estensibilità, non performance |
| 17 | **Java + GraalJS/Truffle** | Script JS “veloci” | Veloce solo con GraalVM/libgraal; su OpenJDK stock interprete, decine di volte più lento [^graaljs-stock] | Artefatti GraalVM pesanti; JDK utente non controllabile | Alta | **No su Minecraft stock** |
| 18 | **Java + V8 via Javet (native)** | Script JS veloci veri | V8 JIT vero | Binari V8 per piattaforma (decine di MB), crash native | Alta | No, salvo prodotto centrato su scripting JS |
| 19 | **Java + WASM (Chicory, puro Java)** | Plugin sandboxati portabili, riuso librerie Rust/C | AOT bytecode: in benchmark citati ~9× più lento di Wasmtime native sullo stesso modulo; interprete ~250× [^wasm-bench] | Un JAR, portabile, sandbox forte | Media-alta: toolchain WASM + host API | Solo sandbox/plugin, non velocità |
| 20 | **Java + WASM (Wasmtime via JNI)** | Come sopra, veloce | Quasi native (Cranelift) | Reintroduce binari native per piattaforma | Alta | Annulla il vantaggio portabilità; no |
| 21 | **Java + GLSL (shader client)** | Rendering NPC, effetti, LOD | GPU: enormemente parallela per pixel/vertici | Nessuna extra (OpenGL di Minecraft); compatibilità Sodium/Iris da gestire | Media | **Sì per rendering** |
| 22 | **Java + compute GLSL/OpenCL (GPU compute)** | Flow-field/LOS/visibilità massivi asincroni | Altissima throughput, latenza+readback alti | Dipende da GPU/driver; assente su server dedicato; conflitti renderer | Molto alta | Esperimento futuro, mai requisito |
| 23 | **Java + processo sidecar (Rust/C++/Go)** | ML, pianificazione lenta, isolamento crash | Calcolo veloce, ma +serializzazione+ritardo tick | Eseguibile per piattaforma, avvio/gestione processo, antivirus/firewall | Alta | Solo lavoro lento asincrono |
| 24 | **Java + processo sidecar Python/Node** | ML Python, tool, LLM locale | Lento calcolo + IPC; ok se il lavoro è secondi/minuti | Runtime utente non garantito o da impacchettare (centinaia MB) | Alta | Solo feature opzionale esplicita |
| 25 | **Java + SQLite/librerie native mature** | Persistenza strutturata, compressione, crypto | Ottima nel dominio | Binari spesso già multi-piattaforma via libreria | Bassa-media | Sì se serve davvero quel dominio |
| 26 | **Datapack / mcfunction** | Compatibilità vanilla, contenuti semplici | Comandi per-tick e selettori `@e`/`nbt=` molto costosi [^datapack-lag] | Nessuna | Bassa per dati, alta per logica | Dati sì; logica NPC no |
| 27 | **Java + ONNX/ML native** | Inferenza modelli (se mai) | Dipende da modello/hardware | Runtime native pesante per piattaforma | Molto alta | No finché non c’è un modello che lo giustifica |

### 4.2 Java + Kotlin: produttività, non millisecondi

Kotlin compila in bytecode JVM e interoperà con Java nello stesso progetto; Fabric lo supporta tramite `fabric-language-kotlin`, che fornisce l’adapter di linguaggio e impacchetta stdlib e librerie kotlinx (coroutines, serialization, reflect, datetime…) in un’unica copia condivisa tra mod [^kotlin-fabric] [^flk]. Limite strutturale noto: **i Mixin non si scrivono in Kotlin**; si scrive un Mixin Java sottile che chiama codice Kotlin [^kotlin-fabric].

Performance: a parità di algoritmo e strutture, Kotlin ≈ Java, perché sotto c’è lo stesso JIT. Le trappole sono idiomatiche: `Sequence`/collezioni funzionali che allocano iteratori nei loop caldi, boxing con tipi nullable (`Int?`), coroutines usate dove bastava un loop. Le coroutines, in particolare, non rendono il tick parallelo: sono concorrenza cooperativa, e il mondo Minecraft resta da toccare sul server thread.

Costi reali: una dipendenza in più per l’utente (o JAR più pesante se si shadowa), versioni Kotlin/FLK da allineare a ogni aggiornamento Minecraft, stack trace e debug misti, contributori che devono leggere due linguaggi. Benefici reali: null-safety, data class, DSL leggibili per regole/contenuti, meno boilerplate in moduli nuovi (config, serializzazione, UI).

**Giudizio:** sensato introdurlo *gradualmente e solo dove aiuta la leggibilità*, se il team lo desidera; insensato come “ottimizzazione” o come riscrittura. Se l’obiettivo è performance, Kotlin non sposta l’ago; se l’obiettivo è scrivere meno codice fragile nei moduli di contenuto, può valere il costo della dipendenza.

### 4.3 Altri linguaggi JVM: Scala, Groovy, Clojure

Tutti compilano (o girano) su JVM e possono chiamare Java/Minecraft; tutti richiedono il proprio runtime nel JAR o come dipendenza, perché Fabric/Minecraft non li forniscono. Scala ha caratteristiche operative simili a Java con in più `scala-library.jar` [^scala]; Groovy è dinamico (scripting JVM, build Gradle) e Clojure è Lisp immutabile/concorrenza-orientato [^jvm-langs]. Nessuno ha un ecosistema di mod Fabric paragonabile a Java/Kotlin: esempi, adapter, risposte ai problemi Mixin/remapping sono scarsi, e ogni aggiornamento Minecraft diventa un esperimento.

Performance: Scala statico ≈ Java (attenzione alle collezioni immutabili che allocano); Groovy dinamico e Clojure pagano dispatch/strutture nei loop caldi. Nessuno offre un vantaggio di calcolo che Java non abbia già.

**Giudizio:** insensati per NPC Life salvo competenza preesistente forte e circoscritta. Il costo non è il linguaggio in sé: è restare soli con i problemi di integrazione.

### 4.4 Rust/C++/C per calcoli pesanti: quando sì, quando no

**Quando il native aiuta davvero** (tutti i criteri insieme):

- Il kernel è **denso e regolare**: loop su array piatti, poche branch imprevedibili, dati SoA, possibilità SIMD (AVX2/NEON) o di layout che Java non esprime.
- Il lavoro per chiamata è **grande** (≥ decine di µs, idealmente ≥0,5–1 ms batch) così l’overhead JNI (~decine di ns) è rumore.
- Input/output sono **array primitivi** già in forma piatta; nessuna conversione oggetto-per-oggetto, nessun callback.
- Il kernel è **puro e deterministico** (o con tolleranze dichiarate), testabile con oracle contro l’implementazione Java.
- Il profilo mostra che quel kernel è una **fetta grande e stabile** dell’MSPT (indicativamente >15–20% del tick o >2 ms/tick a regime) *dopo* ottimizzazioni algoritmiche Java.

Esempi coerenti nel mondo Minecraft: cramming/collisioni di migliaia di entità con kernel SIMD Rust e fallback Java [^nephritis] [^ferrite]; noise/worldgen e compressione [^ferrite] [^forgerust]; indicizzazione spaziale piatta [^nephritis]. Esempi incoerenti: utility AI, scelta obiettivi, dialoghi, relazioni, economia a regole, assegnazione compiti del leader — logica branchy su oggetti, dove il native non ha nulla da vettorizzare e il confine costa più del calcolo.

**Rust vs C++:** per codice nuovo scritto da noi, Rust è preferibile: sicurezza memoria nel codice safe, cross-compilazione matura, `cargo` riproducibile, panic da contenere al confine FFI. C++ ha senso se si riusa una libreria C++ specifica o competenze esistenti; paga memoria manuale e ABI più fragile. C ha senso per librerie mature con ABI C stabile (zstd, SQLite, libdeflate): lì non si “scrive in C”, si *usa* una libreria collaudata, spesso già impacchettata multi-piattaforma dal suo binding Java.

**Go/Zig/Kotlin-Native:** Go in-process porta un secondo runtime con GC e scheduler dentro la JVM: ospite scomodo, interop via cgo lenta nelle chiamate frequenti; meglio come sidecar se mai. Zig è promettente per kernel C-ABI e cross-compile, ma ecosistema/esempi modding quasi assenti. Kotlin/Native unisce gli svantaggi: binari per piattaforma senza i vantaggi di Rust. Tutti e tre: no ora.

### 4.5 Python: ottimo fuori, pessimo dentro

Python è eccellente dove il tick non esiste: analisi di log/profili, simulazioni offline di bilanciamento (economia, demografia) a velocità “umana”, generazione/validazione di dati JSON, pipeline asset, prototipi di algoritmi da poi portare in Java. In questi ruoli la sua lentezza è irrilevante e la velocità di scrittura è un vantaggio; le parti numeriche possono usare librerie compilate (NumPy ecc.).

Come cervello in tempo reale è insensato per tre ragioni indipendenti, ognuna sufficiente:

1. **Velocità:** CPython esegue calcolo puro circa 29,5× più lentamente di C++ in media nello studio USENIX citato, contro 1,43× di OpenJDK [^usenix]; anche benchmark più favorevoli lo danno 10–65× più lento su pathfinding/physics/AI di gioco [^python-game]. Un budget NPC di 50 µs/tick in Java diventa ~0,5–1,5 ms in Python: con 200 NPC si è già fuori tick di un ordine di grandezza.
2. **Concorrenza:** il GIL serializza l’esecuzione di bytecode Python tra thread (le build free-threaded sono recenti/opzionali e con overhead) [^python-gil]; parallelizzare richiede processi, cioè più IPC.
3. **Distribuzione:** l’utente Minecraft non ha garantito un Python compatibile con le librerie giuste; impacchettarlo significa centinaia di MB, problemi antivirus/firma, aggiornamenti. Jython è fermo a Python 2.7; GraalPy richiede l’ecosistema GraalVM. Nessuna via pulita dentro una mod Fabric.

Eccezione legittima: una **feature opzionale esplicita** che gira in secondi/minuti fuori tick (es. analisi di un mondo salvato, generazione di una città da template con ML Python) come tool separato che l’utente avvia consapevolmente — mai come dipendenza silenziosa del gameplay.

### 4.6 Dati, JSON, DSL, datapack: lo “scripting” che conviene

La combinazione con il miglior rapporto potenza/costo dopo Java puro è **motore Java + contenuti in dati**:

- JSON (codec Minecraft/Gson già presenti) per profili NPC, lavori e requisiti, pesi utility, soglie, tabelle dialogo, template edifici, regole di commercio per bioma; caricati con le convenzioni datapack/resource dove possibile, validati con schema e messaggi d’errore chiari, ricaricabili senza ricompilare.
- Una **DSL dichiarativa piccola e chiusa** (condizioni/effetti come dati: `se fame<0.3 e ha_cibo allora mangia`) interpretata da Java con budget e cache: niente linguaggio Turing-completo, niente sandbox da difendere, niente interprete lento nei loop — le regole vengono *compilate* a caricamento in strutture Java efficienti (tabelle, predicati precompilati, indici).
- NBT per lo stato persistente NPC (formato nativo Minecraft), evitando formati propri dove non serve.

Datapack/mcfunction: ottimi per compatibilità e contenuti vanilla-like (loot, ricette, worldgen), pessimi per logica per-tick: funzioni eseguite ogni tick con selettori `@e` senza limiti e test `nbt=` costano molto più dell’equivalente Java e non scalano con le entità [^datapack-lag] [^datapack-modrinth]. NPC Life può *esporre* dati compatibili datapack; non deve *pensare* in mcfunction.

Costo di manutenzione: versionare lo schema dati, migrazioni salvataggi, validazione. È un costo vero ma è il costo della mod stessa, non di un secondo runtime.

### 4.7 Scripting vero: Lua, JavaScript/Rhino, GraalJS, V8

Lo scripting incorporato risponde a una domanda di **prodotto** (“voglio che utenti/modpack autori scrivano comportamenti senza Java?”), non di performance. Se la risposta un giorno sarà sì, le opzioni in ordine di praticità su Fabric/Java 21:

- **Lua via LuaJ (puro Java):** interprete Lua 5.2 in Java, leggero, portabile, sandboxabile rimuovendo librerie pericolose; ComputerCraft lo usa proprio per embeddabilità e sandbox [^luaj] [^computercraft-lua]. Performance da interprete: adatto a eventi/decisioni a bassa frequenza con budget istruzioni, non a loop per-tick su centinaia di NPC. Manutenzione: API esposta da progettare e tenere stabile; LuaJ è maturo ma poco attivo.
- **JavaScript via Rhino (stile KubeJS):** KubeJS usa un fork di Rhino che compila JS in classi Java a runtime e lo usa per script di modpack (ricette, eventi, registrazioni), non per AI per-tick [^kubejs]. Semantica dinamica e wrapper verso oggetti Minecraft rendono i loop caldi lenti e allocanti. Sensato solo per compatibilità con l’ecosistema modpack, non come motore NPC.
- **GraalJS/Truffle:** veloce solo con il compilatore Graal; su OpenJDK stock — cioè il JDK di Minecraft — gira senza ottimizzazione Truffle ed è decine di volte più lento, con warmup lungo e branch freddi che restano lenti [^graaljs-stock] [^graaljs-bench]. Inoltre gli artefatti Polyglot/Truffle sono pesanti e sensibili alla versione JDK. **Insensato** finché Minecraft non gira su GraalVM, cosa che non controlliamo.
- **V8 via Javet:** JS JIT vero, ma è native: binari per piattaforma, decine di MB, crash native, isolamento contesti da gestire. Sensato solo se il prodotto *è* lo scripting JS.

In tutti i casi servono: sandbox (niente IO/rete/reflection libera), **budget CPU per script per tick** con interruzione, API piccola e versionata, errori script che non crashano il mondo. Senza questi, uno script di terzi è un denial-of-service sul tick.

### 4.8 WebAssembly: sandbox portabile, non acceleratore

WASM promette: compili Rust/C una volta, gira ovunque in sandbox. Sulla JVM le vie sono:

- **Chicory (puro Java):** AOT WASM→bytecode o interprete, zero native, JAR portabile, sandbox forte; ma in benchmark comparativi citati l’AOT è ~9× più lento di Wasmtime/Cranelift native sullo stesso modulo e l’interprete ~250× [^wasm-bench]. Rispetto a scrivere lo stesso kernel direttamente in Java, si paga un fattore di lentezza per comprare portabilità/sandbox.
- **Wasmtime/GraalWasm con JIT vero:** quasi native, ma richiedono native (Wasmtime via JNI/FFM) o GraalVM (GraalWasm senza libgraal crolla a interprete) [^wasm-bench] — cioè reintroducono esattamente i costi che WASM doveva evitare.
- **Chicory “Redline” e simili:** compilano a codice macchina a build-time e lo chiamano via Panama/jffi: interessante, giovane, e su Java 21 ricade comunque su jffi/native [^chicory-redline].

**Giudizio:** WASM ha senso se un giorno NPC Life vorrà **plugin di terzi non fidati** con isolamento vero e portabilità totale, accettando che girino più lenti e a bassa frequenza. Non ha senso per velocizzare il proprio cervello: Java diretto è più veloce, più semplice da debuggare e senza toolchain extra.

### 4.9 GLSL e GPU: rendering sì, cervello no (con un’eccezione lontana)

GLSL è già parte della mod lato client: shader per rendering, effetti, eventuali LOD/particelle. Lì la GPU è imbattibile perché il lavoro è per-pixel/per-vertice, massivamente parallelo e il risultato resta sulla GPU.

Usare la GPU per *pensare* (compute shader/OpenCL) è un’altra storia:

- Il risultato deve **tornare alla CPU** per muovere NPC: readback + sincronizzazione introducono latenza (tipicamente frazioni di ms a diversi ms, più stalli pipeline) e serializzano CPU/GPU.
- La logica decisionale è **branchy e irregolare**: le GPU vogliono migliaia di thread che fanno la stessa cosa; utility AI con branch divergenti spreca la macchina.
- **Disponibilità:** server dedicato/headless può non avere GPU; iGPU deboli condividono banda con rendering; driver OpenGL 4.3+ compute non è garantito ovunque Minecraft gira; compatibilità con Sodium/Iris va gestita (le mod compute sperimentali dichiarano incompatibilità con Sodium [^voxelr]).
- In single-player la GPU sta già renderizzando: rubarle tempo per l’AI può costare FPS.

Eccezione lontana e legittima: **campi densi asincroni** — flow-field di navigazione per folle, mappe di visibilità/LOS, heatmap di pericolo — calcolati ogni tanto, letti con 1+ tick di ritardo, con fallback CPU. Esistono esperimenti di offload pathfinding su iGPU via OpenCL con flow-field condiviso per centinaia di mob [^laminar]. È ricerca da prototipo misurato, mai un requisito per giocare, e solo dopo che la versione CPU/Java è già corretta e profilata.

CUDA in particolare è da escludere: solo NVIDIA, runtime pesante, distribuzione impossibile per una mod generalista.

### 4.10 Processo separato / sidecar: isolamento sì, sincrono no

Un processo esterno (Rust/C++/Go/Python/Node) comunica via pipe/socket/shared memory. I numeri IPC puri sono piccoli: round-trip pipe/socket Unix nell’ordine di **2–6 µs** per messaggi piccoli, shared memory ~0,5–1 µs o meno con ring lock-free [^ipc] [^ipc-kernel]. Se il problema fosse solo IPC, il sidecar sarebbe gratis. Non lo è, per quattro costi nascosti:

1. **Serializzazione dello stato:** il cervello esterno non vede gli oggetti Minecraft; qualcuno deve trasformare mondo/NPC in byte e le decisioni di nuovo in azioni. JSON è ~7 µs per un oggetto piccolo in benchmark citati, Protobuf ~1,8 µs, FlatBuffers ~0,7 µs [^serial] — e questo per *un* oggetto semplice: 200 NPC × stato ricco + porzione di mondo (una sezione chunk 16³ = 4.096 blocchi; un’area 64×32×64 = 131.072 celle) porta facilmente a **0,1–2 ms/tick di sola preparazione copie**, più allocazioni lato Java, vanificando il risparmio se il calcolo esterno non è molto più grande.
2. **Scheduling e allineamento al tick:** se la risposta serve *questo* tick, il server thread aspetta (bloccante = tick allungato) o usa la risposta del tick precedente (decisione vecchia di 50 ms; per pianificazione va bene, per reazione/ movimento no). Wakeup di processo, context switch e contesa core aggiungono jitter p99 molto peggiore della media µs.
3. **Coerenza:** lo snapshot è già vecchio quando la decisione torna; servono validazioni, versioni, scarto di decisioni obsolete — complessità che in-process è minore.
4. **Distribuzione/gestione:** eseguibile per piattaforma, avvio/riavvio, porte/permessi, antivirus che blocca processi figli, log, aggiornamenti, “il processo è morto” come nuovo stato d’errore. Su macOS si aggiungono firma/notarizzazione per eseguibili distribuiti [^macos-notarize].

Dove il sidecar è invece sensato: lavoro **lento e asincrono** dove 100 ms–secondi di ritardo non contano e l’isolamento dai crash vale oro — pianificazione strategica di lungo periodo, simulazione economica di fondo, ML/inferenza, generazione procedurale pesante, analisi. In quel caso anche Python diventa ammissibile *se* il runtime è una scelta esplicita dell’utente, non una dipendenza nascosta.

Shared memory con ring buffer elimina copie e syscall nel percorso caldo [^ipc-kernel], ma non elimina serializzazione del layout, coerenza, distribuzione e debug tra processi: è un’ottimizzazione da usare solo se un sidecar è già giustificato e misurato.

### 4.11 Librerie native specializzate e ML

Diverso dal “scrivere il cervello in native” è **usare una libreria native matura** per un dominio dove Java è debole: compressione (zstd/libdeflate per chunk/rete), SQLite per persistenza interrogabile, crypto. Qui il confine è già progettato dalla libreria, i binari multi-piattaforma sono spesso già impacchettati, e il guadagno è reale. Resta l’obbligo di fallback e di valutare se il dominio serve davvero (NBT/file piatti bastano finché query/relazioni non diventano il collo di bottiglia).

ONNX Runtime / inferenza ML native: sensato solo con un modello concreto, misurato, che batte le regole/utility in qualità abbastanza da giustificare decine di MB di runtime per piattaforma, variabilità hardware e manutenzione. Senza modello, è peso morto. Un eventuale “cervello appreso” va prima prototipato offline (Python) e distillato, se possibile, in regole/tabelle Java.

---

## 5. Distribuzione multipiattaforma: il costo che si paga a ogni release

Java puro: **un JAR**, gira ovunque giri Minecraft (Windows/Linux/macOS, x64/arm64), nessuna firma, nessun antivirus che si insospettisce per DLL estratte in temp, nessun “la mod non parte sul mio Mac”.

Ogni binario native aggiunto moltiplica la matrice:

| Piattaforma | Binario | Trappole tipiche |
|---|---|---|
| Windows x64 | `.dll` | Antivirus/SmartScreen su DLL non firmate estratte a runtime; runtime VC++ se C++ |
| Windows arm64 | `.dll` arm64 | Spesso dimenticata; fallback obbligatorio |
| Linux x64 | `.so` | glibc vs musl, versioni simboli; build su glibc vecchia o statico |
| Linux arm64 | `.so` | Raspberry/server ARM; CI più lenta |
| macOS arm64 (Apple Silicon) | `.dylib` | Firma/notarizzazione per distribuzione fuori App Store, hardened runtime [^macos-notarize]; quarantine su file scaricati |
| macOS x64 | `.dylib` | Utenti Intel residui; universal binary raddoppia peso |

Le mod native esistenti dichiarano esattamente questa matrice (Windows x64, Linux x64/arm64, macOS arm64/universal) con fallback Java automatico [^nephritis] [^ferrite] [^forgerust]: è la prova che il costo è gestibile, e anche che è un costo permanente — CI multi-OS, artefatti da firmare/verificare (hash), issue “non carica su X”, test su hardware che non possediamo.

Regola: **il native deve guadagnarsi la matrice.** Se il guadagno misurato è <~15% MSPT totale o riguarda solo macchine già veloci, non vale la distribuzione. Se il guadagno è >30% su scenari reali e il fallback copre il resto, vale.

Lo stesso ragionamento, in forma attenuata, vale per dipendenze JVM pesanti (GraalVM, V8, runtime ML): peso JAR, conflitti di versione con altre mod, classloading, aggiornamenti a ogni Minecraft.

## 6. Architettura consigliata per NPC Life

```
┌─────────────────────────────────────────────────────────────┐
│ Server thread (tick, 50 ms) — JAVA                          │
│  • Movimento, interazioni col mondo, applicazione decisioni │
│  • Sensori economici sfalsati, timer, LOD simulativo        │
│  • Costruzione snapshot piatti (incrementale, budget)       │
├─────────────────────────────────────────────────────────────┤
│ Worker Java (1–3 thread, code limitate, scarto obsoleti)    │
│  • A*/raggiungibilità su snapshot, utility/planning leader  │
│  • Scoring terreno/pregen, simulazione di fondo             │
├─────────────────────────────────────────────────────────────┤
│ Dati (JSON/NBT/DSL dichiarativa compilata a caricamento)    │
│  • Profili, lavori, pesi, dialoghi, template, regole        │
├─────────────────────────────────────────────────────────────┤
│ Client — JAVA + GLSL                                        │
│  • Rendering, animazioni, shader, UI                        │
├─────────────────────────────────────────────────────────────┤
│ [FUTURO, a gate] Kernel Rust via JNI batch + fallback Java  │
│  • Solo denso/regolare: spaziale, flow-field, noise, compr. │
├─────────────────────────────────────────────────────────────┤
│ [FUORI DAL GIOCO] Python/tool                               │
│  • Analisi, bilanciamento, generazione dati, test offline   │
└─────────────────────────────────────────────────────────────┘
```

Principi:

1. **Un solo linguaggio nel tick** finché un gate (§7) non viene superato.
2. **Confini dati prima dei confini di linguaggio:** snapshot piatti e code di richieste/risultati rendono possibile, domani, sostituire un worker Java con un kernel Rust o un sidecar senza riscrivere il cervello. Chi progetta bene i confini oggi compra l’opzione native a prezzo basso domani; chi sparge oggetti Minecraft ovunque la rende impossibile.
3. **Budget espliciti per sistema** (ms/tick, richieste/tick, nodi A*/richiesta, NPC pensanti/tick) con degradazione graziosa: sotto carico si pensa meno spesso/lontano, non si sfora il tick.
4. **LOD simulativo** come feature di design, non ripiego: vicino = pieno, medio = decisioni rare, lontano = aggregato per gruppo/accampamento, lontanissimo = dormiente/statistico dichiarato (coerente con la visione: niente avanzamento statistico distante finto; l’aggregato deve restare onesto e limitato).
5. **Nessuna dipendenza utente nuova** senza beneficio visibile all’utente. Ogni dipendenza è un motivo in più perché “la mod non parte”.

## 7. Gate decisionali: quando aggiungere un linguaggio

Non decidere a sensazione. Un secondo linguaggio entra solo se supera **tutti** i gate pertinenti, con numeri da profilo (spark/JFR/async-profiler) su scenari reali, a regime, su hardware medio:

### Gate Rust/C++ kernel
- [ ] Il kernel è ≥15–20% dell’MSPT totale o ≥2 ms/tick sostenuti, dopo ottimizzazioni Java (algoritmo, SoA, frequenza, thread).
- [ ] Input/output descrivibili come array primitivi batch; zero callback; lavoro per chiamata ≥50 µs tipico.
- [ ] Prototipo isolato (fuori dalla mod) dimostra ≥2× sul kernel *inclusi* copie/confine, su dati reali registrati.
- [ ] Fallback Java mantenuto e oracle test in CI; matrice piattaforme e firma affrontate.
- [ ] Il kernel è piccolo/puro/fuzzabile; un suo bug non può corrompere salvataggi (validazione output lato Java).

### Gate Kotlin
- [ ] Il beneficio è leggibilità/produttività su moduli nuovi, dichiarato tale (non performance).
- [ ] Dipendenza FLK accettata o stdlib shadowata con peso misurato; Mixin restano Java.

### Gate scripting (Lua/JS)
- [ ] Esiste una domanda reale di estensibilità da utenti/modpack, con API da mantenere stabile.
- [ ] Sandbox + budget CPU/istruzioni + interruzione implementati prima dell’API.
- [ ] Gli script girano a bassa frequenza; mai loop per-tick su tutti gli NPC.

### Gate sidecar/processo
- [ ] Il lavoro tollera ≥1 tick (meglio ≥1 s) di ritardo e snapshot obsoleti validati.
- [ ] Serializzazione misurata <20% del tempo risparmiato.
- [ ] Avvio/morte/aggiornamento del processo gestiti come stati normali, con fallback in-process.

### Gate GPU compute
- [ ] Campo denso e asincrono, readback ammortizzato, fallback CPU completo.
- [ ] Funziona (o si disattiva pulito) senza GPU, con iGPU, con Sodium/Iris, su server dedicato.

Se un gate non è superato, la risposta è ottimizzare in Java: frequenza, algoritmo, strutture dati, thread, allocation.

## 8. Protocollo di benchmark onesto

Per non autoingannarsi (né con Java né con native):

1. **Scenari fissi e salvati:** mondo/seme, numero NPC, attività (raccolta, costruzione, combattimento, notte), durata ≥5 min a regime dopo warmup; stessi scenari per ogni confronto.
2. **Metriche:** MSPT medio/p50/p95/p99/max, TPS, tempo per sistema (spark), allocation rate e pause GC (JFR/`-Xlog:gc`), FPS/frame time lato client in single-player. La media da sola mente: contano p95/p99, perché sono gli spike che il giocatore sente.
3. **Hardware dichiarato:** CPU, core, RAM, heap/flag, GPU, OS, altre mod (Sodium/Lithium presenti o no). Confronti solo a parità di tutto il resto.
4. **Kernel isolati:** microbenchmark JMH per i loop candidati, con dati reali registrati (snapshot veri), includendo copie e confine se native; niente benchmark “fibonacci” per decidere un’AI.
5. **Correttezza prima della velocità:** oracle test Java vs variante; una path più veloce che cambia comportamento è un cambio di gameplay, va deciso come tale.
6. **Regola del 2×:** una complicazione strutturale (native, sidecar, GPU) si adotta solo se il guadagno end-to-end misurato è grande e robusto, non marginale: i costi di manutenzione sono certi, i guadagni marginali evaporano al prossimo aggiornamento Minecraft.

## 9. Anti-pattern da evitare (riassunto operativo)

- Chiamate JNI/IPC **per NPC, per nodo, per blocco**; callback native→Minecraft nei loop.
- Serializzare **oggetti ricchi in JSON ogni tick** verso un processo esterno.
- Script (Lua/JS/Python) **nel loop per-tick** di tutti gli NPC.
- GraalJS/Truffle su **OpenJDK stock** aspettandosi il JIT Graal.
- Panama FFM su **Java 21** in una mod distribuita (preview, `--enable-preview` non imponibile).
- JNA nei percorsi caldi (~14× overhead chiamata [^ffi-bench]).
- Heap enorme “per sicurezza” che trasforma G1 in pause da centinaia di ms [^gc-mc]; la mod deve vivere bene con heap normali.
- Stream/lambda/boxing/allocation temporanee nei sensori e nei goal per-tick.
- A* completo rieseguito a ogni tick o a ogni piccolo cambiamento; niente cache/riuso/riparazione path, niente budget nodi.
- Tutto sul server thread “perché è più semplice”, poi cercare il native per recuperare il parallelismo che i thread Java davano gratis.
- Dipendenze pesanti (runtime JS/ML/Python) introdotte per una feature marginale.

## 10. Conclusione

NPC Life non ha un problema di linguaggio: ha un problema — normale e risolvibile — di **quantità di lavoro per tick, strutture dati e scheduling**. Java 21 su HotSpot è, per logica decisionale branchy con kernel densi subordinati, una piattaforma competitiva con C++ (fattore ~1,4 medio in letteratura [^usenix]) e incomparabilmente più semplice da distribuire, debuggare e mantenere in una mod Fabric. Kotlin è un’opzione di stile, i dati/DSL sono un moltiplicatore di contenuti, Python è il laboratorio fuori dal gioco, GLSL è il rendering, Lua/JS/WASM sono eventuali porte per terzi, Rust/C++ sono un acceleratore futuro per kernel misurati, il sidecar è isolamento per lavoro lento.

La mossa strategica non è scegliere oggi il linguaggio “definitivo”, ma **progettare confini dati puliti e budget misurabili**: così ogni combinazione futura entra come sostituzione locale e reversibile, non come riscrittura. Finché i profili non dicono il contrario, il cervello resta Java — e la performance si vince pensando meno spesso, guardando più vicino, con array più piatti e thread usati bene.

---

## Fonti

[^mspt]: MSPT/TPS e budget 50 ms — https://mctoolbox.net/mod/lithium
[^lithium-bench]: Lithium/Sodium/FerriteCore benchmark e strutture allocation-free — https://minecraftnerds.com/optimization/sodium-lithium-ferritecore-benchmarks/
[^lithium-test]: Test Lithium 768 mob, 55,9→30,8 ms/tick — https://themodhunter.com/mods/lithium/
[^nephritis]: Nephritis, Rust/JNI + fallback Java, matrice piattaforme — https://github.com/nakoulaf4/nephritis
[^ferrite]: Ferrite, Rust/JNI kernel densi + fallback — https://modscraper.app/minecraft/mods/43823
[^forgerust]: ForgeRust, runtime Rust + fallback Java — https://github.com/AbdelrahmanKaoud007/ForgeRust
[^usenix]: USENIX ATC ’22, runtime gestiti vs C++ (Java 1,43×, Python 29,5×) — https://www.usenix.org/system/files/atc22-lion.pdf
[^jit]: JIT HotSpot, ottimizzazione runtime/inlining — https://medium.com/@hu.wenzhe124124/treat-when-you-can-jit-compiler-runtime-optimisation-in-practise-1e518d751c43
[^tlab]: TLAB bump-the-pointer, escape analysis/scalar replacement — https://viacheslavchernyshov.github.io/java-interview-questions-and-answers/questions/13-immutability/23-how-does-immutability-affect-performance/
[^gc-mc]: GC Java 21 Minecraft, G1 vs Generational ZGC, flag — https://minecraftnerds.com/optimization/java-garbage-collection-jvm-flags/
[^zgc-azul]: ZGC vs G1GC, pause sub-ms, Generational ZGC Java 21 — https://www.azul.com/articles/zgc-vs-g1gc/
[^zgc-mineguard]: Benchmark G1/ZGC su Paper 1.21 — https://mineguard.pro/en/blog/zgc-vs-g1gc-minecraft-java-21-benchmark
[^pathweaver]: Async pathfinding Fabric, solo A* fuori thread su snapshot read-only — https://github.com/zimdin12/pathweaver
[^mc-single-thread]: Perché Minecraft è single-thread, stato mondo non thread-safe — https://sudosecurity.org/why-minecraft-runs-on-one-thread-folia/
[^ffi-bench]: Benchmark JNI/JNA/Panama (JNA ~6,7% di JNI, Panama +13%/trivial) — https://github.com/glavo/java-ffi-benchmark/blob/HEAD/README.md
[^ffm-bench]: FFM vs JNI 49,7 vs 56,6 ns/op — https://www.javacodegeeks.com/2026/03/project-panamas-ffm-api-in-production-replacing-jni-without-writing-c-wrappers.html
[^jep442]: FFM preview in Java 21 (JEP 442), `--enable-preview` — https://blogs.oracle.com/javamagazine/java-21-sneak-peek/
[^ffm-final]: FFM finale Java 22 (JEP 454) — https://www.happycoders.eu/java/foreign-function-memory-api/
[^jni-crash]: Crash native = crash JVM, memoria fuori heap — https://architectmind.in/tutorials/jvm-concurrency/memory-garbage-collection/native-method-stack/
[^jni-unsafe]: JNI senza protezioni, corruzione processo — https://dipsylala.github.io/FlawFixingGuidance/CWE-111/
[^kotlin-fabric]: Kotlin con Fabric, limite Mixin, fabric-language-kotlin — https://wiki.fabricmc.net/tutorial:kotlin
[^flk]: fabric-language-kotlin, librerie impacchettate — https://www.fabriclanguagekotlinmod.com/
[^scala]: Scala su JVM, scala-library — https://library.desertglass.media/content/wikipedia_en_all_maxi/Scala_(programming_language)
[^jvm-langs]: Scala/Groovy/Clojure/Kotlin a confronto — https://sudosecurity.org/what-is-java/
[^python-game]: Python vs C++ game AI/pathfinding — https://generalistprogrammer.com/tutorials/cpp-vs-python-game-development-performance-deep-dive
[^python-gil]: Python GIL/free-threading e costi — https://www.monterail.com/blog/is-python-slow
[^datapack-lag]: Lag datapack, tick function/selettori/NBT — https://optimizer.eneasmc.com/guides/datapack-lag
[^datapack-modrinth]: Datapack performance, comandi vs dati — https://support.modrinth.com/en/articles/14030919-datapacks-on-modrinth-hosting
[^luaj]: LuaJ interprete Lua in Java, performance — https://@github.com/luaj/luaj
[^computercraft-lua]: Perché Lua in ComputerCraft, sandbox/embed — https://ccf.squiddev.cc/topic/15909-why-is-lua-used-in-computercraft.html
[^kubejs]: KubeJS/Rhino scripting modpack — https://kubejs.com/
[^graaljs-stock]: GraalJS su JDK stock senza compilatore Graal — https://www.graalvm.org/22.0/reference-manual/js/RunOnJDK/index.html
[^graaljs-bench]: GraalJS warmup/lentezza ad-hoc gaming — https://towardsdev.com/performance-comparison-of-graaljs-javet-and-nashorn-7bae6925826a?gi=7c715e663230
[^wasm-bench]: WASM su JVM, Wasmtime/GraalWasm/Chicory a confronto — https://www.linkedin.com/posts/vasilylevchenko_webassembly-jvm-graalvm-activity-7455911085380878337-tUM8
[^chicory-redline]: Chicory Redline, native via Panama/jffi — https://endive.run/blog/chicory-redline/
[^voxelr]: Compute shader Minecraft, OpenGL 4.3+, incompatibilità Sodium — https://github.com/Tausifgami2/VoxelR
[^laminar]: Offload iGPU OpenCL flow-field pathfinding — https://modscraper.app/minecraft/mods/51570
[^ipc]: Latenze IPC pipe/socket/shared memory — https://www.sre.wang/en/posts/linux-ipc-production-troubleshooting/
[^ipc-kernel]: Costo syscall IPC, shared memory ring — https://riyaneel.github.io/posts/kernel-tax/
[^serial]: Serializzazione JSON/Protobuf/FlatBuffers ns/op — https://latitude.so/blog/serialization-protocols-for-low-latency-ai-applications
[^macos-notarize]: Firma/notarizzazione macOS fuori App Store — https://macminicloud.eu/blog/macos-developer-id-notarization-notarytool/

*Nota sulle fonti: benchmark di terze parti (mod native recenti, blog GC/IPC/serializzazione) sono indicativi di ordini di grandezza e vanno riverificati con il protocollo §8 prima di qualsiasi decisione strutturale. Le conclusioni architetturali non dipendono da un singolo numero.*
