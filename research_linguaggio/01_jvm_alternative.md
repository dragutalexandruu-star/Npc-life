# NPC Life — Mappa completa delle opzioni di linguaggio e architettura poliglotta

**Ricerca 1/5 — alternative JVM e combinazioni sensate/insensate**
Data: 29 dicembre 2026 · Ambito: sola ricerca, nessuna modifica a `src/`
Contesto verificato nel repository: Minecraft 1.21.1, Fabric Loader 0.16.9, Loom 1.7.3,
Gradle 8.10.2, Java 21, Mojang mappings, Fabric API 0.114.0+1.21.1, source set
`main`/`client` separati, 65 file Java, 29.906 righe, **0 mixin attuali**,
jar locale ~627 KB, build GitHub Actions con Temurin 21.

> Chiarimento recepito: **Java non è dato per scontato**. Qui sono mappate tutte le
> famiglie plausibili — JVM, native, scripting, dati, shader, tool esterni — comprese
> quelle da scartare, con il perché. La domanda giusta non è «qual è il linguaggio
> migliore?» ma «quale linguaggio per quale strato, a quale costo di integrazione,
> dipendenza utente e manutenzione per i prossimi anni?».

---

## 0. Verdetto parziale (sintesi)

**Architettura raccomandata: Java 21 come nucleo runtime + JSON/dati come strato di
contenuto + Python solo fuori dal gioco (tool/CI/generatori). Kotlin è l'unica
alternativa JVM seria, da valutare come modulo pilota isolato, non come riscrittura.
Rust/Wasm/nativo solo in futuro, dietro interfaccia, se il profiling lo dimostra.
Scala, Groovy, Clojure, GraalJS/GraalPy, Lua/JS come nucleo AI: scartati con motivi
documentati sotto. GLSL solo per grafica, mai per l'AI.**

| Opzione | Ruolo sensato in NPC Life | Dipendenza utente | Verdetto |
|---|---|---|---|
| **Java 21 (nucleo)** | Entity, tick, world access, registries, networking, mixin futuri, persistenza NBT | Nessuna oltre Fabric API | ✅ **Base** |
| **Java + Kotlin (moduli puri)** | Cervello/economia/dialoghi come logica pura dietro interfacce Java | Fabric Language Kotlin 6,8–8 MB | 🟡 Pilota condizionato |
| **Kotlin totale** | Riscrittura di tutto | idem | 🟠 Possibile, non conveniente ora |
| **Scala 3** | Logica funzionale | Adapter di terzi, frammentato | ❌ Scartato |
| **Groovy** | Script/DSL | GroovyDuvet 14,1 MB, fermo al 2024 | ❌ Scartato |
| **Clojure** | Logica funzionale/REPL | Adapter abbandonato | ❌ Scartato |
| **Rust/C++ nativo (JNI)** | Kernel batch: pathfinding/planning su snapshot | Binari per OS/arch nel jar | 🟡 Solo se profiling lo impone |
| **Rust/Go/C → WebAssembly** | Kernel portabile sandboxato | Runtime Wasm JVM (Chicory/Endive) | 🟡 Futuro, più pulito del JNI |
| **Python embedded (GraalPy/Jython)** | — | 60–130 MB di runtime | ❌ Insensato in gioco |
| **Python esterno** | Tool, generatori asset/testi, analisi log, CI | Nessuna per l'utente | ✅ **Già sensato** |
| **JS/TS via GraalJS/Rhino/KubeJS** | Eventuale API di scripting per utenti/modpack | Decine di MB (Graal) o dipendenza KubeJS | 🟠 Solo come feature futura |
| **Lua (LuaJ/Cobalt)** | Scripting leggero sandboxato per contenuti | <1 MB se incluso jar-in-jar | 🟡 Solo scripting, non nucleo |
| **JSON + datapack + Codec** | Dialoghi, culture, ricette, blueprint, bilanciamento | Nessuna | ✅ **Da espandere** |
| **DSL proprio (regole/espressioni)** | Decisioni/dialoghi data-driven sicuri | Nessuna | ✅ Alternativa allo scripting |
| **GLSL shader** | Effetti client, compatibilità Iris | Nessuna (core shader) / Iris opzionale | ✅ Solo grafica |
| **Compute shader per AI** | — | GPU/driver variabili | ❌ Insensato |
| **SQL/SQLite** | Persistenza interrogabile (economia/storia) | ~11,5 MB driver con nativi | 🟠 Solo se NBT non basta, dimostrato |
| **Processo esterno (sidecar)** | Servizio AI separato | Installazione, porte, antivirus | ❌ Per pubblicazione single-player |

Il resto del documento giustifica ogni riga.

---

## 1. Il vincolo che domina tutto: il tick di Minecraft

Prima dei linguaggi, tre fatti strutturali:

1. **Il mondo gira su un thread principale a 20 tick/s (budget 50 ms/tick).**
   Entity, blocchi, inventari, pathfinding vanilla non sono thread-safe: vanno
   toccati dal main thread (o dal thread del livello). Nessun linguaggio cambia
   questo vincolo; cambia solo quanto è comodo rispettarlo.
2. **Il collo di bottiglia di NPC Life non sarà la sintassi**, ma algoritmo e
   accesso al mondo: quanti NPC, quante ricerche di blocchi/path, quante
   allocazioni per tick, quanto lavoro è distribuito su più tick (time-slicing).
   Un linguaggio 10% più veloce con un algoritmo O(n²) perde contro Java con
   budget per tick e cache spaziali.
3. **La pubblicazione futura premia zero dipendenze extra.** Ogni runtime
   aggiuntivo è: un download in più (o MB nel jar), una versione da allineare a
   ogni update di Minecraft, un possibile conflitto in modpack, un messaggio
   d'errore in più per l'utente. Fabric API è già una dipendenza accettata
   dall'ecosistema; la seconda va giustificata, la terza quasi mai.

Conseguenza: la scelta va fatta **per strato**:

| Strato | Caratteristiche | Linguaggi candidati |
|---|---|---|
| A. Integrazione Minecraft (entity, tick, registries, mixin, client) | API Java, Mojang mappings, esempi Java | Java (Kotlin possibile) |
| B. Logica pura (cervello, economia, relazioni, dialoghi, planning) | Testabile fuori dal gioco, tipi/stati complessi | Java, Kotlin, (Scala) |
| C. Kernel computazionale (pathfinding batch, simulazione) | CPU-bound, dati piatti | Java ottimizzato → Rust/Wasm/nativo |
| D. Contenuti (dialoghi, culture, nomi, ricette, blueprint) | Cambiano spesso, anche da non-programmatori | JSON/datapack, DSL |
| E. Scripting utente/modpack | Estensibilità pubblica | Lua, JS, DSL proprio |
| F. Grafica client | GPU | GLSL (core/Iris), Java per rendering |
| G. Tool di sviluppo | Generatori, analisi, CI | Python, Java, shell |

---

## 2. Stato attuale misurato (per non discutere in astratto)

Misure sul codice presente (conteggi automatici, 29/12/2026):

- 65 file, 29.906 righe totali; ~23.025 righe di codice, ~5.111 di commento, ~1.770 vuote.
- `NpcEntity.java` da solo: 9.409 righe (**31% del codebase**) — il rischio di
  qualsiasi conversione è concentrato lì, ed è proprio il file più legato a
  Minecraft (strato A), dove i vantaggi degli altri linguaggi sono minimi.
- 1.363 controlli `== null` / `!= null`: il dolore null è reale e diffuso.
- 65 `record`, 40 `enum`, 99 `instanceof`, 906 lambda, solo 17 getter stile
  JavaBean, 0 `sealed`, 0 `Optional`, 26 `.stream()`.
- 0 mixin, 0 thread/executor propri: oggi l'integrazione è «pulita» e una
  migrazione sarebbe tecnicamente più facile che in una mod piena di mixin —
  ma resta una riscrittura di logica già testata in gioco.

**Lettura:** il codice è già Java moderno (record, lambda), non Java 8 verboso.
Il boilerplate classico che Kotlin elimina (getter/setter/equals) qui è già
quasi assente. Quindi la promessa generica «Kotlin = −40% di righe» **non si
applica a questo codebase**: stima onesta in §5.4.

---

## 3. Java 21 — la base, senza sconti

### Pro
- **Zero dipendenze utente** oltre Fabric API; jar 627 KB; un solo file da installare.
- API Minecraft/Fabric/Mojang mappings sono Java: esempi, documentazione, risposte
  della community e codice sorgente vanilla sono Java. Ogni attrito di interop è zero.
- Java 21 moderno copre gran parte di ciò che un tempo richiedeva Kotlin/Scala:
  `record`, classi `sealed`, pattern matching per `switch` e record pattern,
  switch expression esaustive su tipi sealed, text block, sequenced collections,
  virtual thread (utili per I/O, non per il tick CPU-bound).
- Stacktrace puliti, debugger/IDE di riferimento (IntelliJ), refactoring maturi,
  supporto AI/codegen massimo: è il linguaggio con più corpus Minecraft/Fabric.
- Build più semplice possibile: Loom + javac; CI già verde; nessun allineamento
  di versioni compilatore/runtime oltre al JDK.

### Contro veri
- **Nessuna null-safety nel sistema di tipi**: 1.363 controlli manuali sono la prova.
  Mitigazioni Java: `@Nullable`/JSpecify + NullAway/Error Prone in CI, `Objects.requireNonNull`
  ai confini, record con validazione nel costruttore compatto, evitare `null` come
  valore di ritorno nei propri API (usare tipi sealed/`Optional` solo ai confini).
- Verbosità residua: classi con molti campi mutabili, builder, copie immutabili
  (`record` non ha `copy()` con modifiche parziali), niente extension function,
  niente argomenti con nome/default.
- Concorrenza: niente coroutine; ma per il tick serve time-slicing a stati, non
  sospensione — vedi §6. Virtual thread ≠ parallelismo CPU e non rendono
  thread-safe il mondo.

### Verdetto
Java non vince «perché è Java»: vince perché **strato A è Java, il codebase esiste
già in Java moderno, e il costo di uscita è zero**. Chi lo sostituisce deve
dimostrare un guadagno netto dopo costi di conversione, dipendenza e manutenzione.

---

## 4. Kotlin — l'unica alternativa JVM seria

### 4.1 Come entra in Fabric
- **Fabric Language Kotlin (FLK)**, progetto ufficiale nell'org FabricMC: fornisce
  adapter per entrypoint Kotlin (`object`, companion, top-level function) e
  impacchetta Kotlin stdlib + kotlinx (coroutines, serialization, atomicfu,
  datetime, io). Si dichiara in `fabric.mod.json` con `"adapter": "kotlin"` e
  dipendenza `fabric-language-kotlin` [1][2].
- **Dimensione per l'utente: 6,8 MB** per la linea dell'epoca 1.21.1
  (1.12.2+kotlin.2.0.20) fino a **8,0 MB** per le recenti (1.14.4+kotlin.2.5.0) [3].
  È ~11–13× l'intero jar attuale di NPC Life. In modpack è spesso già presente
  (molte mod Kotlin), e Modrinth/CurseForge risolvono la dipendenza
  automaticamente: la frizione reale è bassa ma non zero (installazione manuale,
  versioni sbagliate, conflitti).
- Alternativa «jar-in-jar»: Loom `include` può annidare FLK nel proprio jar
  eliminando il download separato [4], ma il jar passa a ~7,5 MB, si duplica il
  runtime se altre mod lo portano, e va verificato il comportamento di
  deduplicazione del Loader. Da testare, non da assumere.

### 4.2 Interop con Minecraft/Fabric API
Kotlin è progettato per interop Java bidirezionale nello stesso progetto [5][6],
e in pratica le mod Kotlin grandi esistono e funzionano. Attriti specifici:
- **Platform types**: i tipi Java senza annotazioni di nullabilità (gran parte di
  Minecraft con Mojang mappings) sono visti come `T!`: Kotlin non può garantire
  la null-safety al confine; assegnare a tipo non-nullable può lanciare NPE a
  runtime con assertion generata [5]. La null-safety piena vale **dentro** il
  codice Kotlin, non verso Minecraft.
- Proprietà vs getter/setter Java (`getX()` → `x`), SAM conversion per interfacce
  Java a metodo singolo, `object`/`companion` + `@JvmStatic` per statici,
  argomenti default/nominati non visibili da Java, `internal` con name mangling,
  varianza generics diversa dai wildcard Java, annotazioni con use-site target.
- Override di metodi Minecraft: firme da rispettare alla lettera; errori tipici
  AI/umani su `override`, tipi nullable dei parametri ereditati, `Unit` vs `void`.

### 4.3 Mixin
La wiki Fabric è esplicita: **i file Kotlin non si usano per i mixin**; si scrive
il mixin in Java e si delega a una funzione Kotlin `@JvmStatic`/`object` [6].
Oggi NPC Life ha 0 mixin, quindi non è un blocco immediato; ma ogni mixin futuro
resterebbe Java comunque → anche la «Kotlin totale» è in realtà ibrida.
Loom gestisce l'annotation processor Mixin per Java/Kotlin(kapt)/Scala/Groovy,
ma kapt aggiunge un passaggio di compilazione e complessità di build [7].

### 4.4 Build Loom/Gradle e rischi di versione
- Serve il Kotlin Gradle Plugin allineato: **la versione del compilatore non deve
  superare il Kotlin impacchettato in FLK**; KGP e Gradle hanno finestre di
  compatibilità dichiarate (es. KGP 2.0.20: Gradle fino a 8.8 pienamente, 8.10
  supportato; KGP 2.5.0 richiede Gradle ≥8.14) [8].
- Con l'attuale Gradle 8.10.2 + Loom 1.7.3, la scelta coerente sarebbe la linea
  FLK/Kotlin dell'epoca 1.21.1 (Kotlin 2.0.x), oppure aggiornare Gradle+Loom
  insieme: **tre versioni da muovere in blocco** a ogni salto (Minecraft, Loom,
  Kotlin/FLK), contro le due attuali.
- `jvmToolchain`/target 21 da impostare esplicitamente (Kotlin di default
  compila per target più vecchi) [6].
- CI GitHub Actions: nessun problema tecnico, ma build più lenta (compilatore
  Kotlin + eventuale kapt) e cache da gestire.

### 4.5 Null-safety, concisione misurata, coroutine, debug
- **Null-safety**: vantaggio reale e il più importante per questo codebase
  (1.363 controlli). Tipi `T?`, safe call `?.`, Elvis `?:`, smart cast. Ma vedi
  platform types: il confine Minecraft resta da difendere a mano.
- **Concisione onesta**: data class ≈ record (già usati), sealed+`when` ≈
  sealed+switch pattern (disponibile in Java 21, qui non ancora usato: 0 sealed),
  extension function, scope function (`let/run/apply`), collezioni funzionali,
  string template. Stima per **questo** codice: **−10/20% righe di codice** nei
  moduli puri, **−5/10%** nel codice legato a Minecraft, quasi 0% sui commenti
  (5.111 righe restano). Non −40%: quel numero vale contro Java 8 con POJO.
- **Coroutine**: kotlinx-coroutines è incluso in FLK [1]. Ma nel tick servono
  poco: sospendere non parallelizza la CPU e non rende thread-safe il mondo;
  serve un dispatcher che rientri sul main thread e una disciplina di lifecycle
  (cancellazione a unload mondo). Utili per I/O asincrono (salvataggi, rete) e
  per strutturare task lunghi **se** modellati come sospensioni per tick;
  altrimenti lo state machine esplicito Java è più trasparente e salvabile in NBT.
  Attenzione: una coroutine sospesa non è serializzabile — lo stato NPC deve
  restare dati, non stack di esecuzione.
- **Debug/stacktrace**: buono in IntelliJ (supporto Kotlin di prima classe [9]),
  ma stacktrace con frame sintetici (`$default`, lambda inline, `Continuation`
  per le suspend) sono meno leggibili dei Java, specie nei crash report degli utenti.

### 4.6 IDE e AI codegen
IntelliJ tratta Java e Kotlin come linguaggi primari [9]; conversione automatica
Java→Kotlin integrata. Per l'AI: corpus Kotlin grande (Android) ma corpus
**Fabric/Minecraft in Kotlin molto più piccolo** di quello Java; errori tipici:
API inventate in stile Android, `@JvmStatic` mancanti, platform type trattati
come sicuri, entrypoint/adapter sbagliati. Dati di contesto: uso dichiarato
Stack Overflow 2026 — Java 27,6%, Kotlin 10,8%, Groovy 3,9%, Scala 2,2% [10]
(proxy grossolano del corpus, non una misura di qualità AI).

### 4.7 Combinazioni Kotlin
| Combinazione | Sensata? | Note |
|---|---|---|
| Java nucleo + Kotlin moduli puri (cervello/economia) dietro interfacce Java | 🟡 Sì, pilota | Confine stretto, testabile, reversibile; paga comunque la dipendenza FLK |
| Java entrypoint/mixin/entity + Kotlin tutto il resto | 🟡 Possibile | È la forma reale delle grandi mod Kotlin |
| Kotlin totale incl. entity/client | 🟠 | Guadagno minimo sullo strato A, conversione massima |
| Kotlin solo per coroutine | ❌ | Pagare 7 MB e un linguaggio per I/O occasionale: no |
| Kotlin script (.kts) per contenuti | ❌ | Compilazione lenta, runtime pesante, niente sandbox vera |

**Condizione per il pilota**: un modulo puro nuovo (es. nuovo sistema decisionale)
scritto in Kotlin, con interfacce Java, test propri, e misura prima/dopo di righe,
errori null evitati e tempi di build. Se il guadagno non è evidente, si rimuove
senza aver toccato il nucleo. Decisione da prendere **sapendo** che introduce la
dipendenza FLK per tutti gli utenti futuri.

---

## 5. Scala, Groovy, Clojure — perché no (con prove)

### 5.1 Scala 3
- Linguaggio eccellente per logica funzionale: tipi algebrici, pattern matching,
  `Option`, immutabilità. Explicit nulls esiste ma è **opt-in** (`-Yexplicit-nulls`),
  con tipi flessibili al confine Java simili ai platform type Kotlin [11].
- **Ecosistema Fabric debole**: l'adapter ufficiale `fabric-language-scala` è
  fermo al 2021 (ultimo file 2.0.0+scala.3.0.2, 6,3 MB, alpha) [12][13]; oggi
  esiste un fork di terzi (Krysztal's Language Scala) che dichiara esso stesso
  che l'originale è diventato non mantenuto/non funzionante, con problemi noti
  (`unknown invokedynamic bsm: scala/runtime*`) e versioni recenti che richiedono
  target Java 25 — incompatibile con il runtime Java 21 di MC 1.21.1 [14].
- Interop: collezioni Scala↔Java da convertire ai confini, `Option` vs null
  Minecraft, impliciti/`given` che l'AI e i lettori occasionali gestiscono male,
  stacktrace con forwarder sintetici, compilazione lenta.
- **Verdetto: ❌.** Il vantaggio espressivo su Kotlin è reale ma piccolo per
  questo dominio; il rischio adapter/versione è grande e permanente.

### 5.2 Groovy
- Dinamico di default; `@CompileStatic` lo rende simile a Java in performance e
  controlli [15], ma allora resta «Java con sintassi diversa» senza null-safety.
- Adapter Fabric: GroovyDuvet 5.0.0, **14,1 MB**, giugno 2024, download nell'ordine
  delle centinaia [16]; il vecchio fabric-language-groovy è fermo al 2021.
- DSL/builder carini per configurazioni, ma per un cervello NPC da 30.000 righe
  servono tipi forti e refactoring, non metaprogrammazione. Stacktrace dinamici
  molto rumorosi.
- **Verdetto: ❌** come linguaggio di mod. (Groovy resta già presente come DSL
  Gradle in `build.gradle`: quello è il suo posto.)

### 5.3 Clojure
- Modello dati immutabili e REPL attraenti per un «cervello», ma l'adapter Fabric
  ClojureWrapper è **abbandonato** dal 2022, con l'autore che dichiara che per
  quirks di classloading Clojure non è una buona scelta per modding [17].
- Tipizzazione dinamica (spec opzionale), interop Java verbosa ai confini
  Minecraft, corpus AI Minecraft/Clojure quasi nullo.
- **Verdetto: ❌.** Se piace il modello «dati immutabili + funzioni pure», si
  ottiene in Java/Kotlin con record e discipline di design, senza adapter morto.

---

## 6. Concorrenza: cosa serve davvero (in qualsiasi linguaggio)

Il problema NPC Life è **distribuire lavoro CPU sul main thread** e, al massimo,
spostare calcoli puri su snapshot fuori thread:

- **Time-slicing/budget per tick** (state machine salvabile): è la soluzione
  principale; linguaggio-indipendente.
- **Thread pool Java su snapshot immutabili** (pathfinding/planning su griglia
  copiata, poi applicazione risultati sul main thread): fattibile in Java puro
  con `ExecutorService`; coroutine Kotlin e virtual thread non cambiano la
  semantica, solo la sintassi. Oggi il codice non usa thread: introdurli è una
  decisione architetturale, non di linguaggio.
- **Coroutine Kotlin**: comode per I/O e sequenze asincrone; rischi: dispatcher
  sbagliato = accesso al mondo fuori thread, eccezioni in scope non supervisionati,
  stato non serializzabile. Se mai Kotlin entra, coroutine solo con dispatcher
  main-thread esplicito e cancellazione legata al lifecycle del mondo — esistono
  librerie di integrazione (MCCoroutine) proprio perché il default non basta [18].
- **Virtual thread Java 21**: per I/O bloccante; pinning con `synchronized` in
  Java 21; inutili per CPU-bound tick.

---

## 7. Nativo: Rust / C++ / C via JNI o Panama

### Quando avrebbe senso
Solo per un **kernel batch CPU-bound con dati piatti**: es. pathfinding di massa
su snapshot voxel, simulazione economica di migliaia di agenti, generazione
procedurale pesante. Mai per logica che tocca oggetti Minecraft uno a uno:
il costo di attraversamento del confine e la copia dei dati mangiano il guadagno.

### Costi reali
- **Binari per piattaforma**: Windows x64, Linux x64/arm64, macOS x64/arm64 =
  4–5 build native da produrre in CI (matrice GitHub Actions), firmare/impacchettare
  nel jar (MB extra), estrarre a runtime, gestire antivirus/SmartScreen su DLL
  non firmate, fallback Java puro per piattaforme non coperte.
- **JNI**: glue C/C++, marshalling manuale, un segfault nativo = crash dell'intera
  JVM senza stacktrace Java utile. **Panama FFM** è l'API moderna ma è
  **preview in Java 21 e finale in Java 22** [19]: con MC 1.21.1/Java 21 non è
  una base stabile; JNA è più semplice ma più lento e con dipendenza propria.
- Rust riduce i bug di memoria rispetto a C++ e ha ottimo tooling, ma aggiunge
  un secondo ecosistema (Cargo, crate, ABI C da progettare) e competenze di
  debug native. C++ è il più rischioso da mantenere per un team piccolo/AI.
- Performance: il JIT Java su codice caldo ben scritto (array primitivi, niente
  allocazioni nel loop) è competitivo; il nativo vince su SIMD/parallelismo
  massivo/controllo memoria. **Senza un profilo che mostri un kernel Java al
  limite, il nativo è complessità in cerca di un problema.**

### Verdetto
🟡 **Parcheggiato con innesco esplicito**: se un domani un kernel puro (interfaccia
Java, input/output array) consuma una fetta misurata e dominante del tick anche
dopo ottimizzazione algoritmica Java, allora prototipo Rust dietro la stessa
interfaccia, con fallback Java sempre presente. Mai C++ come prima scelta;
mai nativo per entity/logica di gioco.

### WebAssembly come via di mezzo
Compilare Rust/Go/C a Wasm ed eseguirlo con un runtime JVM puro (Chicory/Endive:
zero dipendenze native, sandbox) [20] elimina la matrice di binari e i segfault,
al prezzo di performance inferiore al nativo e di un runtime aggiuntivo nel jar.
È la forma più pulita di «kernel straniero» per una mod pubblicata, ma resta
una soluzione in cerca di un kernel che la giustifichi. 🟡 Futuro.

---

## 8. Scripting e contenuti: JSON, DSL, Lua, JS/TS, Python

Qui la distinzione chiave è **contenuti** (dati che cambiano spesso) vs
**comportamento** (codice). NPC Life ha enormi quantità di contenuto potenziale:
dialoghi, nomi, culture, mestieri, ricette sociali, blueprint, pesi decisionali.

### 8.1 JSON + datapack + Codec — ✅ da espandere
- Fabric supporta risorse custom da datapack/resourcepack con reload listener
  (`ResourceManagerHelper`, `/reload`) [21]; Mojang Codec/DFU valida e serializza.
- Zero dipendenze, ricaricabile senza ricompilare, modificabile da modpack e
  utenti, versionabile in git, generabile da tool Python.
- Limiti: JSON non esprime logica; schemi da progettare e validare bene, errori
  da rendere leggibili. È il posto giusto per tutto ciò che è **tabella**, non algoritmo.

### 8.2 DSL proprio (regole/espressioni) — ✅ alternativa allo scripting
Un piccolo linguaggio di condizioni/effetti interpretato da Java
(es. `se fame>0.7 e vicino(mercato) allora obiettivo(compra_cibo)`) dà:
sandbox totale, budget di esecuzione controllato, salvataggio come dati,
errori nel vocabolario del gioco. Costo: progettare grammatica/parser/test.
Per dialoghi e decisioni è spesso superiore a Lua/JS perché **non può** fare
cose pericolose o lente per costruzione.

### 8.3 Lua — 🟡 solo come API di scripting futura
- LuaJ/Cobalt girano in JVM, runtime <1 MB, sandboxabile, coroutine proprie;
  CC: Tweaked dimostra che Lua in Minecraft funziona su larga scala, ma il suo
  runtime Cobalt è cucito su quel progetto e non pensato come libreria generale [22].
- Contro: tipizzazione dinamica, tabelle come unico contenitore, debugging e
  refactoring deboli, AI che scrive Lua generico ma non conosce la nostra API.
- Sensato **solo** se un domani si vuole offrire scripting a utenti/modpack con
  API piccola e documentata. Come linguaggio interno del cervello: ❌.

### 8.4 JavaScript/TypeScript — 🟠/❌
- **GraalJS**: embeddabile via Maven ma pesante: una risoluzione reale degli
  artefatti ha prodotto 13 jar per ~67 MB [23]; su JDK stock senza GraalVM si
  perde la compilazione JIT del guest. TypeScript aggiungerebbe una toolchain
  di transpilazione per poi eseguire JS dinamico: tipi a compile-time del tool,
  zero garanzie a runtime nel gioco.
- **Rhino/KubeJS**: KubeJS dimostra JS in Minecraft via fork di Rhino [24], ma è
  una dipendenza-mod in più, pensata per modpack, con versioni Fabric ferme a
  linee più vecchie (1.20.1) rispetto a 1.21.1.
- Verdetto: ❌ come nucleo; 🟠 solo appoggiandosi a un ecosistema esistente se
  mai servisse scripting JS per modpack, accettandone dipendenza e versioni.

### 8.5 Python — ✅ fuori, ❌ dentro
- **Dentro il gioco**: GraalPy è un runtime enorme (esempi reali: jar 60–80 MB
  con GraalJS+GraalPy; companion Python per JsMacros ~130 MB con LLVM) [25][26];
  Jython è fermo a Python 2. Lentezza, GIL, pacchetti nativi incompatibili,
  debugging pessimo. **Insensato** per NPC Life.
- **Fuori dal gioco**: ✅ già il posto giusto — generatori di texture/dati/testi,
  analisi di log e bilanciamento, script di CI/release, prototipi di algoritmi
  da tradurre in Java. Nessun costo per l'utente finale.

---

## 9. GLSL / shader — solo grafica

- Gli shaderpack GLSL richiedono Iris (+Sodium) lato utente; i **core shader**
  vanilla sono sostituibili via resource pack senza dipendenze, ma Iris li
  ignora quando uno shaderpack è attivo [27].
- Per NPC Life: eventuali effetti client (evidenziazione, atmosfere) possono
  usare rendering Java/Fabric e, al massimo, core shader opzionali con fallback
  vanilla. **Mai dipendenza obbligatoria da Iris** per una mod di simulazione.
- **Compute shader per AI: ❌.** Readback GPU→CPU, latenza, driver variabili,
  dati del mondo da caricare ogni tick: il contrario di ciò che serve a una
  simulazione sequenziale a stati.

---

## 10. Persistenza e dati: NBT vs SQL

- **NBT/SavedData vanilla**: integrato, salvato col mondo, zero dipendenze;
  è la scelta corretta finché i dati sono «stato del mondo».
- **SQLite/SQL**: query, indici e transazioni veri per storia/economia su larga
  scala; ma il driver JDBC porta ~10–11,5 MB di binari nativi multi-piattaforma
  [28], file separato dal salvataggio mondo (backup/coerenza da gestire),
  threading delle scritture da disciplinare.
- Verdetto: 🟠 solo se emergerà un bisogno dimostrato di interrogare grandi
  storici (es. analitica economica, genealogia di città) che NBT rende
  impraticabile. Non è una decisione di linguaggio ma di architettura dati;
  in quel caso SQL come **archivio derivato**, NBT resta fonte di verità del mondo.

---

## 11. Altre combinazioni esaminate e scartate

| Combinazione | Perché no |
|---|---|
| Java + processo esterno (Python/Rust sidecar via socket) | Installazione, porte, firewall/antivirus, lifecycle, versioni: inaccettabile per pubblicazione single-player; sensato solo per tool di sviluppo |
| Java + LLM/API esterna per dialoghi | Costo, rete, latenza, privacy, non deterministico; già escluso dalla visione (dialoghi combinatori locali) |
| Riscrittura totale in Kotlin/Scala «per pulizia» | Mesi di rischio regressioni su logica testata in gioco; guadagno sintattico, non funzionale |
| Kotlin per client + Java per server (o viceversa) | Due linguaggi senza confine logico: solo costi |
| Groovy/Kotlin script per config utente | Runtime pesante o dinamico; meglio JSON validato |
| C++ via JNI per «performance generale» | Vedi §7: senza kernel misurato è solo rischio crash |
| TypeScript → JS → GraalJS | Tre strati per eseguire codice dinamico lento e pesante |
| Shader compute / GPU per cervello NPC | Vedi §9 |
| Java + Scala solo per un modulo «funzionale» | Adapter morto + dipendenza per un modulo: il peggior rapporto |

---

## 12. Raccomandazione: architettura dei linguaggi di NPC Life

```
┌─────────────────────────────────────────────────────────────┐
│ UTENTE: Minecraft 1.21.1 + Fabric Loader + Fabric API       │
│         + NPC Life (un jar, nessuna altra dipendenza)       │
├─────────────────────────────────────────────────────────────┤
│ RUNTIME (jar)                                               │
│  Java 21 ── strato A: entity/tick/world/registries/client   │
│  Java 21 ── strato B: cervello/economia/relazioni (puro,    │
│             testabile, record/sealed/pattern matching)      │
│  JSON/datapack ── contenuti: dialoghi, culture, blueprint,  │
│             pesi, nomi (ricaricabili, validati con Codec)   │
│  DSL regole (futuro, se serve) ── condizioni/effetti sicuri  │
│  GLSL core shader (opzionale) ── solo effetti client        │
├─────────────────────────────────────────────────────────────┤
│ SVILUPPO (mai nel jar)                                      │
│  Python ── generatori, analisi, CI, prototipi               │
│  Gradle/Groovy DSL ── build (già così)                      │
├─────────────────────────────────────────────────────────────┤
│ OPZIONI CONDIZIONATE (solo con prova)                       │
│  Kotlin ── pilota su un modulo puro nuovo, se si accetta    │
│            la dipendenza Fabric Language Kotlin             │
│  Rust/Wasm ── kernel batch dietro interfaccia Java, con     │
│            fallback Java, solo dopo profiling              │
│  Lua ── solo come API di scripting pubblica futura          │
│  SQLite ── solo archivio derivato, se NBT non basta         │
└─────────────────────────────────────────────────────────────┘
```

### Regole di confine (valgono qualunque linguaggio entri)
1. **Lo stato NPC è dati serializzabili** (NBT/JSON), mai stack di coroutine,
   closure o oggetti script vivi.
2. **Il mondo si tocca solo dal main thread**; fuori thread solo snapshot
   immutabili e risultati da applicare.
3. **Ogni linguaggio nuovo entra dietro un'interfaccia Java** con fallback o
   rimozione possibile senza toccare il nucleo.
4. **Ogni dipendenza utente nuova richiede una giustificazione scritta**
   (cosa compra, quanto pesa, chi la mantiene, cosa succede se sparisce).
5. **Prima l'algoritmo, poi il linguaggio**: budget per tick, cache, strutture
   dati piatte battono qualsiasi cambio di sintassi.

### Prossimi passi suggeriti (per la sintesi 5/5)
1. Decidere se il pilota Kotlin vale la dipendenza FLK, o se investire lo stesso
   sforzo in null-safety Java (JSpecify + checker in CI) e tipi sealed.
2. Spostare contenuti tabellari in JSON/datapack dove oggi sono costanti Java.
3. Profilare il tick con molti NPC prima di parlare di nativo/Wasm.

---

## Fonti

[1] Fabric Language Kotlin — README ufficiale (adapter, librerie impacchettate):
https://github.com/FabricMC/fabric-language-kotlin
[2] Wiki Fabric, Using Kotlin with Fabric: https://wiki.fabricmc.net/tutorial:kotlin
[3] Dimensioni file FLK (6,8 MB linea 1.21.1; 8,0 MB recenti):
https://www.curseforge.com/minecraft/mc-mods/fabric-language-kotlin/files/all
[4] Loom, configurazione `include` jar-in-jar: https://docs.fabricmc.net/develop/loom/
[5] Kotlin, Java interop / platform types: https://kotlinlang.org/docs/_llms/java-interop.txt
[6] Wiki Fabric (mixin non in Kotlin, delega `@JvmStatic`, jvmToolchain):
https://wiki.fabricmc.net/tutorial:kotlin
[7] Loom, Mixin extension e invoker per linguaggio (kapt/Scala/Groovy):
https://deepwiki.com/FabricMC/fabric-loom/8.2-mixin-extension
[8] Kotlin Gradle Plugin, compatibilità versioni Gradle:
https://kotlinlang.org/docs/_llms/gradle-configure-project.txt
[9] IntelliJ IDEA, linguaggi JVM supportati: http://www.jetbrains.com/help/idea/discover-intellij-idea.html
[10] Stack Overflow Developer Survey 2026, linguaggi:
https://survey.stackoverflow.co/2026/technology/data/languages
[11] Scala 3, explicit nulls (opt-in, tipi flessibili):
https://scala-lang.org/api/3.6.2/docs/docs/reference/experimental/explicit-nulls.html
[12] Fabric Language Scala, ultimo file 2021, 6,3 MB:
https://www.curseforge.com/minecraft/mc-mods/fabric-language-scala/files/3488811
[13] Issue «No commits for 3 years?» fabric-language-scala:
https://github.com/FabricMC/fabric-language-scala/issues/22
[14] Krysztal's Language Scala (fork, problemi noti, target Java 25):
https://Modrinth.com/mod/krysztal-language-scala
[15] Groovy, `@CompileStatic`: https://docs.groovy-lang.org/6.0.2/html/gapi/groovy/transform/package-summary.html
[16] GroovyDuvet 5.0.0, 14,1 MB: https://www.curseforge.com/minecraft/mc-mods/groovyduvet/files/5453041
[17] ClojureWrapper abbandonato: https://www.curseforge.com/minecraft/mc-mods/clojurewrapper
[18] MCCoroutine, dispatcher main-thread Fabric: https://shynixn.github.io/MCCoroutine/wiki/site/coroutine/
[19] Panama FFM: preview Java 21, finale Java 22 (JEP 454):
https://learnings.n14n.dev/articles/panama/
[20] Chicory, runtime Wasm JVM senza dipendenze native: https://github.com/dylibso/chicory
[21] Wiki Fabric, risorse custom datapack/reload listener:
https://wiki.fabricmc.net/tutorial:custom_resources
[22] CC: Tweaked / Cobalt (Lua in Minecraft): https://www.squiddev.cc/2019/03/08/tweaking-cc-tweaked.html
[23] GraalJS embedding (artefatti/dimensioni): https://www.graalvm.org/javascript/docs/ e
https://www.irurueta.com/programming-languages/jvm-build-tools/ant/scripting.html
[24] KubeJS (Rhino, scripting JS): https://kubejs.com/
[25] GraalPy in Minecraft, dimensioni jar: https://www.curseforge.com/minecraft/mc-mods/pyfish-python-scripting-and-modding
[26] JsMacros Python/GraalPy ~130 MB: https://jsmacros.com/languages/python/
[27] Iris, core shader vs shaderpack: https://github.com/IrisShaders/docs/blob/9650e6f7/src/content/docs/current/How To/compatibility_vs_core.mdx?plain=1
[28] SQLite JDBC per Minecraft (~11,5 MB, nativi): https://modrinth.com/plugin/minecraft-sqlite-jdbc

*Nota sulle fonti: documentazione ufficiale dove esiste (Fabric, Kotlin, Scala,
Groovy, GraalVM, JetBrains); pagine progetto/Modrinth/CurseForge per stato e
dimensioni degli adapter; misure sul codebase locale conteggiate direttamente.*
