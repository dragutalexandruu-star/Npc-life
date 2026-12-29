# Studio linguaggio — NPC Life

**Domanda di Alex:** Java è davvero il linguaggio migliore per NPC Life, o conviene
un altro linguaggio o una combinazione qua e là? Non dare Java per scontato:
mappa completa delle opzioni.

**Metodo:** lead scan del progetto, poi 5 ricerche deep in parallelo con fonti
citate in `research_linguaggio/01..05` (1.896 righe totali):
alternative JVM, performance/native, ecosistema modding reale, manutenibilità
codice AI, costi/rischi migrazione.

**Stato misurato del progetto:** Minecraft 1.21.1, Fabric Loader 0.16.9,
Fabric API 0.114.0, Java 21, mappings Mojang, Loom/Gradle. 65 file Java,
29.906 righe; `NpcEntity` 9.409 righe (31,5%), `CampManager` 2.795; top 5
classi = 51,3%. 0 mixin attuali. 35 file puri senza import Minecraft/Fabric
(~9.827 righe, 33%: brain/objective già isolati di fatto), 30 accoppiati.
Già Java moderno: 65 record, 40 enum, ~906 lambda. Mancano: 0 sealed,
0 interfacce, 0 annotazioni nullabilità, ~1.400-1.900 occorrenze null
(secondo conteggio), test puri in `tools/` (~5.144 righe) ma niente
`src/test`/JUnit e CI che fa solo `gradle build`.

---

## Verdetto

**Sì: Java 21 come unico linguaggio runtime è la scelta migliore per NPC Life
ora, ma non da solo come sistema.** L'architettura linguaggi raccomandata è:

1. **Java 21** — tutto il runtime nel gioco: strato Minecraft/Fabric, entità,
   cervello, sistemi sociali/economici, eventuali mixin futuri.
2. **JSON/datapack validati** — contenuti e regole che cambiano spesso:
   dialoghi, culture, professioni, blueprint, tabelle, parametri. Schema,
   versione, test in CI. È la lezione più importante dalle grandi mod
   civiltà (Millénaire, MineColonies): quota data-driven, più del linguaggio
   del motore.
3. **Python solo fuori dal gioco** — tool, generatori, prove headless, CI,
   analisi. Già in uso, costo utente zero.
4. **GLSL solo se nasce un bisogno visivo concreto** — rendering, mai cervello.
5. **Nessun secondo linguaggio runtime adesso.** Kotlin è l'unica alternativa
   seria e resta un pilota condizionato futuro; Rust/C++ nativo solo davanti
   a un hotspot CPU misurato e isolabile.

Regola sintetica: **un linguaggio runtime, uno dati, uno strumenti.**

Non è "Java perché è già lì": è Java perché ogni alternativa o paga una
dipendenza utente e attrito di pubblicazione senza comprare performance o
manutenibilità dimostrabili su questo codice, o è abbandonata/nicchia, o
risolve un problema che non abbiamo misurato. E migrare ora, al massimo della
volatilità comportamentale e prima del playtest decisivo, inquinerebbe il
segnale: se un NPC sbaglia, è il cervello o la traduzione?

---

## Mappa completa opzioni e combinazioni

| Opzione / combinazione | Sensata? | Perché, in breve |
|---|---|---|
| **Java 21 puro runtime** | **Sì, nucleo** | Stesso linguaggio di Minecraft/Fabric/mappings; zero dipendenze oltre Fabric API; docs, esempi, collaboratori, AI codegen più forti; performance JVM sufficiente per workload tick/AI se frequenza/algoritmi giusti |
| **Java + JSON/datapack/Codec** | **Sì, subito in crescita** | Contenuti/regole/dialoghi/culture fuori dal codice, modificabili, validabili, futura estensibilità; pattern delle grandi mod civiltà |
| **Java + Python tool esterni** | **Sì, già realtà** | Generatori, prove, CI, analisi; zero costo utente/runtime |
| **Java + GLSL** | Solo grafica | Shader per rendering se serve; compute GPU per cervello NPC insensato (trasferimenti, sincronizzazione, fallback) |
| **Java + Kotlin moduli puri** | Pilota condizionato | Unica alternativa JVM seria (Cobblemon prova che scala su Fabric+NeoForge 1.21.1). Ma: dipendenza utente Fabric Language Kotlin 6,8-8,0 MB (~11-13× jar attuale ~627 KB), mixin restano Java, null-safety piena solo dentro Kotlin (platform type verso Minecraft senza annotazioni), concisione reale su questo codice −10/25% nei moduli puri (record già eliminano boilerplate; "−40%" è marketing), coroutine poco utili nel tick, versioni Gradle+Loom+Kotlin/FLK da muovere in blocco, `migrateMappings` Loom senza supporto Kotlin |
| **Kotlin totale** | No ora | Conversione meccanica 35-60 giorni-dev, idiomatica 60-110, validazione comportamentale dominante; beneficio non dimostrato |
| **Scala** | No | Adapter Fabric ufficiale fermo al 2021, fork nicchia con problemi noti; nessun convertitore maturo; 80-150 giorni-dev; onboarding/AI peggiori qui |
| **Groovy** | No | GroovyDuvet ~14,1 MB fermo al 2024; dinamico contro guardrail tipi |
| **Clojure / altri JVM** | No | Wrapper abbandonati, classloading, ecosistema modding quasi zero |
| **Java + Rust/C++ nativo mirato** | Solo con misura | Sensato solo kernel denso batch su snapshot (es. flow-field, grandi scansioni) se profiling mostra >30-40% tick in kernel puro isolabile. Costi: primo modulo 20-45 giorni-dev, matrice binari Win/Linux/mac × x64/arm, fallback Java, crash nativo = JVM morta. Panama FFM è preview su Java 21 (richiede `--enable-preview`): non base stabile per 1.21.1, rivalutabile Java 22+ |
| **Riscrittura nativa completa** | Impossibile/insensata | Guscio JVM obbligatorio comunque; 60-250 giorni-dev secondo target, freeze feature, parità comportamentale ignota |
| **Python cervello nel tick** | Mai | ~29,5× più lento di C++ vs 1,43× OpenJDK (studio USENIX citato), GIL, distribuzione; GraalPy 60-130 MB |
| **JS/TS (Rhino/KubeJS/GraalJS)** | Solo API scripting futura | KubeJS è feature di estensibilità per pack, non ottimizzazione; GraalJS ~67 MB artefatti, lento su OpenJDK stock. Prima un DSL proprio sandboxato |
| **Lua** | Solo API scripting futura | CC: Tweaked modello Java ospite + Lua utente; per NPC Life solo se un giorno vogliamo scripting pubblico con sandbox+budget |
| **WASM (Chicory/Endive/Wasmtime)** | Futuro, non ora | Forma pulita per plugin/kernel sandboxato; Chicory puro Java ~9× più lento di Wasmtime nei benchmark citati; stessa condizione del nativo: misura prima |
| **Sidecar processo/IPC** | No sincrono | Latenza pura µs ma serializzazione stato mondo + allineamento tick fino a 50 ms; sensato solo lavoro lento/isolamento, non cervello |
| **Datapack/mcfunction soli** | Impossibile per la visione | Niente entità/AI/persistenza complessa richiesta |
| **Bedrock JS/TS+Molang** | Altro ecosistema | Non portabile a Java Edition |
| **SQLite nativo** | Solo se NBT insufficiente dimostrato | ~11,5 MB nativi, archivio derivato eventuale |
| **LLM esterno / cervello separato** | No | Già escluso dalla visione: dialoghi combinatori da stato vero, niente dipendenza rete/costo |
| **Tutto insieme multi-linguaggio** | No | Ogni confine costa cognitivo, build, debug, pubblicazione; i confini si pagano solo con beneficio misurato |

---

## Prove principali

### Performance: il collo non è il linguaggio
Budget: con ~10 ms/tick per la mod, 200 NPC = 50 µs/NPC/tick, generoso se le
decisioni pesanti sono a bassa frequenza. A 1.000+ NPC serve LOD simulativo;
Rust non salva un A* per NPC al secondo. Frequenza, algoritmo, strutture dati
e thread su snapshot contano più del linguaggio. Lithium in Java puro taglia
35-50% MSPT: ottimizzazione JVM reale esiste. Le mod Rust guadagnano solo su
kernel densi batchabili e mantengono fallback Java + matrice binari.
Java 21: progettare per G1 e heap normali (la mod non controlla i flag
utente), allocation consapevole, time-slicing nel tick prima di coroutine o
virtual thread.

### Ecosistema reale
Grandi mod verificate in Java: Create, Sodium, Iris, JEI, FTB, Botania,
Ars Nouveau, MineColonies, Millénaire, MCA Reborn. Cobblemon in Kotlin è la
prova che Kotlin scala, pagando dipendenza e mixin Java. Loader Modrinth
dic 2026: 1.21.1 NeoForge ~23.800 progetti, Fabric ~21.300 (colonne
sovrapposte); 1.21.1 è la LTS di fatto dei contenuti grandi, restare Fabric
non isola. Yarn deprecato 2025, Mojmap obbligato; deobfuscazione Mojang già
avvenuta con 26.1 (2026, Java 25): NPC Life su mappings Mojang è già nella
posizione giusta per il futuro. Pool sviluppatori JetBrains 2025: Java
primario 33% vs Kotlin 8%. Ogni dipendenza linguaggio è attrito in modpack
e pubblicazione.

### Manutenibilità con AI: il problema è concentrazione, non sintassi
`NpcEntity` 9.409 righe è il debito vero. Tradurre in Kotlin/Scala darebbe
una god class più corta, non un sistema più manutenibile. Letteratura:
Multi-SWE-bench 2025, Java secondo solo a Python su issue reali; Kotlin/Scala
non misurati, nessuna evidenza che l'AI li scriva meglio su codebase reali.
94% errori compilazione generati sono di tipo (Mündler PLDI 2025):
compilatore severo = guardrail AI, ma vale quanto le informazioni nei tipi;
null impliciti sono il buco attuale. Debito AI secondo GitClear/DORA:
duplicazione e changeset grandi, non linguaggio sbagliato.

### Costi migrazione quantificati
Giorni-dev con revisione+regressione: restare Java+irrobustimento 3-6;
dati JSON/Codec prima famiglia 3-6; pilota Kotlin nucleo puro 3-6, nucleo
intero 6-12, totale meccanica 35-60 / idiomatica 60-110; Scala 80-150;
primo modulo nativo 20-45 + matrice/fallback; riscritture 60-250.
Aspettare costa circa linearmente con le righe ma è compensato da stabilità,
confini migliori e test di caratterizzazione. L'unica scadenza vera è la
**pubblicazione**: schema NBT e dipendenze diventano contratto; decisione da
chiudere prima della prima release, non prima del playtest.

---

## Raccomandazione e piano

**Ora (senza cambiare linguaggio), in ordine:**
1. JUnit 5 + test `tools/` in CI (oggi non girano in GitHub Actions).
2. Spezzare `NpcEntity`/`CampManager` per responsabilità, estrazioni piccole
   con test di caratterizzazione; golden NBT per persistenza.
3. Interfacce ai confini + `sealed`/pattern matching esaustivo: nuovo caso =
   errore di compilazione ovunque manca.
4. JSpecify + NullAway/Error Prone per package: chiudere il buco null.
5. Estrarre contenuti/regole in JSON validato per famiglie (dialoghi,
   culture, professioni, blueprint), schema+versione+test.
6. Direzione dipendenze + ArchUnit; cambi piccoli; registro debito a rate.

**Pilota Kotlin solo se** un nuovo modulo puro grande nasce dopo la
stabilizzazione comportamentale e accettiamo la dipendenza utente: pilota su
modulo puro dietro interfacce Java (candidato studiato: DecisionEngine+
DecisionCandidate ~986 righe), metriche di uscita decise a priori, revert
misurato. Mixin e strato Minecraft restano Java in ogni scenario.

**Nativo Rust/C++ solo se** profiling spark/JFR mostra kernel puro isolabile
>30-40% del tick dopo ottimizzazioni JVM, con design batch su snapshot,
fallback Java e matrice binari accettata. WASM rivalutato allora come forma
sandboxata.

## Condizioni per cambiare idea
- Profilo CPU: hotspot puro misurabile sopra soglia → kernel nativo/WASM.
- Pubblicazione imminente con collaboratori Kotlin o esigenza multi-loader
  dove Cobblemon-style conviene → ripensare pilota Kotlin prima della release.
- Minecraft futuro (26.x, Java 25, non offuscato) cambia API/FFM stabile →
  rivalutare confini, non riscrivere per moda.
- API scripting pubblica per utenti/pack diventa feature voluta → DSL proprio
  prima, Lua/JS solo dopo.
- Bisogno visivo concreto → GLSL rendering.
- NBT dimostrato insufficiente per archivio derivato → SQLite valutato.

**Decisione da chiudere prima della prima pubblicazione:** confermare zero
dipendenze linguaggio utente (raccomandato) o accettare FLK per Kotlin.

---

Dettaglio e fonti: `research_linguaggio/01_jvm_alternative.md`,
`02_performance_native.md`, `03_ecosistema.md`, `04_manutenibilita_ai.md`,
`05_migrazione_costi.md`. Nessuna modifica a `src/`, nessun upload.
