# 05 — Rischi e costi di migrazione: ora vs dopo, tutte le combinazioni

*Studio linguaggio NPC Life — Fabric 1.21.1, Java 21, mapping Mojang, single player, pubblicazione futura. Ispezione `src` del 2026-12-29, nessuna modifica a `src`.*

## Verdetto in 30 secondi

**Non migrare in blocco ora, in nessun linguaggio.** Il costo non è la traduzione sintattica: è la **validazione comportamentale** di un sistema il cui comportamento è ancora in assestamento (fondamenta appena corrette, costruzione non ancora dimostrata in gioco, playtest di Alex in attesa). Convertire ora significa pagare due volte: una per convertire codice instabile, una per ri-validare ogni correzione successiva in due linguaggi.

La combinazione sensata a regime è quasi certamente **Java (guscio Minecraft/Fabric/mixin/NBT) + dati JSON/Codec per i contenuti + Python solo fuori dal gioco (tool) + eventualmente Kotlin incrementale nel nucleo puro** se un pilota misurato lo giustifica. Scala, Python embedded, nativo generalizzato e riscritture complete sono **insensati** per questo progetto, con trigger di revisione espliciti sotto (§9) perché la decisione resti falsificabile.

Il punto chiave quantitativo: **aspettare non rende la migrazione impossibile né molto più cara**, perché l'interoperabilità JVM (Kotlin/Scala) e l'isolamento del nucleo puro restano disponibili a qualsiasi dimensione; mentre **migrare ora rende più cara la cosa scarsa vera: il ciclo feature → playtest → correzione**. L'unica finestra che si chiude davvero è la **pubblicazione**: dopo, schema NBT e dipendenze dichiarate diventano contratto con i mondi degli utenti. Quindi la sequenza giusta è: stabilizzare comportamento e schema in Java → (eventuale pilota) → decidere prima della pubblicazione, non prima del playtest.

---

## 1. Fotografia del codice (misurata, non stimata)

| Misura | Valore |
|---|---|
| File Java | 65 |
| Righe totali | 29.906 |
| `NpcEntity.java` da solo | 9.409 righe (31% del totale) |
| `CampManager.java` | 2.795 righe |
| File **puri** (zero import `net.minecraft`/`net.fabricmc`) | 35 file, ~9.827 righe (33%) |
| File accoppiati a Minecraft/Fabric | 30 file, ~20.144 righe (67%) |
| Pacchetti puri principali | `brain` 3.970 righe, `objective` 4.199 righe — **0 import Minecraft** |
| Mixin | **0** (nessun `@Mixin`, nessun `*.mixins.json`, nessun access widener) |
| File che toccano `CompoundTag` (NBT) | 12–13 file, ~93 riferimenti NBT/save/load |
| Riferimenti `Codec`/`StreamCodec`/`DataFixer` | ~282 occorrenze |
| Import Minecraft distinti | 119 classi; 355 righe di import `net.minecraft`/`net.fabricmc` |
| Import Fabric API distinti | 15 (entrypoint, eventi tick/lifecycle, networking, registries…) |
| `null` nel codice | 1.721 occorrenze |
| `instanceof` / `switch` | 95 / 110 |
| Record + enum | ~98 dichiarazioni (già stile Java 21 moderno) |
| `@Override` | 35 |
| Test automatizzati in `src/test` | **assenti**; esistono main di test manuali in `tools/` (brain, trade, spatial, objectives…) |
| Build | Loom 1.7.3, loader 0.16.9, Fabric API 0.114.0+1.21.1, `release = 21`, source set client separato |

Tre conseguenze strutturali per ogni migrazione:

1. **Zero mixin = zero vincolo linguistico duro oggi.** Ma è un vincolo *futuro*: i mixin devono essere scritti in Java anche se il resto della mod è Kotlin o altro linguaggio JVM; Kotlin in particolare è dichiarato incompatibile con Mixin senza layer di compatibilità, al massimo si delega da un mixin Java a una funzione `@JvmStatic` [Fabric Wiki, mixin][Fabric Wiki, Kotlin]. Qualunque linguaggio si scelga, **un guscio Java resterà per sempre** se serviranno mixin (probabile in mesi di sviluppo: pathfinding, AI vanilla, rendering). "Riscrittura completa in X" è quindi già un'illusione architetturale.
2. **Un terzo del codice è già un nucleo puro** (`brain` + `objective` importano solo `java.util`/`java.nio`). È il candidato naturale per qualsiasi ibrido, ed è già isolato *di fatto*: il costo di isolamento è basso perché il confine esiste.
3. **Il rischio è concentrato**: `NpcEntity` (9.409 righe, accoppiato a entity/NBT/sync) è il 31% del codice e quasi tutto il rischio di regressione. Qualsiasi piano che lo converte presto è un piano sbagliato; qualsiasi piano che non lo tocca converte solo il terzo facile e dichiara vittoria a metà.

---

## 2. Come sono calcolati i costi (metodo e unità)

Le stime sotto usano queste convenzioni, dichiarate perché Alex possa contestarle:

- **1 giorno-dev** = una giornata focalizzata di lavoro di sviluppo+revisione (umano o agente con revisione umana; gli agenti parallelizzano la *produzione* ma non la *validazione in gioco*, che è seriale e passa da Alex).
- Tassi di conversione **con revisione semantica** (non solo "compila"): codice puro foglia 1.500–2.500 righe/giorno; codice accoppiato a Minecraft 600–1.200 righe/giorno; `NpcEntity`-like 300–600 righe/giorno. Sono tassi da conversione assistita da tool/agenti con controllo umano riga per riga sulle parti rischiose.
- Ogni scenario include: setup build/dipendenze, conversione, correzione interop, **regressione** (build, avvio, mondo esistente, salvataggio/ricarica, playtest mirato). Esclude il tempo di apprendimento profondo del linguaggio nuovo, conteggiato a parte dove rilevante.
- Il **costo opportunità** è espresso in "settimane di feature/playtest sottratte": a ritmo attuale (sviluppo attivo, correzioni quasi quotidiane), 10 giorni-dev ≈ 2 settimane di calendario in cui fondazione/costruzione/città non avanzano.

Avvertenza sulle stime di riscrittura: la letteratura è concorde che le riscritture big-bang concentrano il rischio in un unico cutover e che il costo reale supera sistematicamente la stima perché la parità comportamentale non è mai nota in anticipo (bug fix storici incorporati nel codice vecchio); l'approccio incrementale (strangler fig) distribuisce il rischio in passi reversibili [ApexStack][MercDev][Netguru]. Applicato qui: **ogni numero "riscrittura completa" va letto con un moltiplicatore di incertezza ×1,5–2**, quelli incrementali ×1,2.

---

## 3. Le combinazioni, una per una

### 3.1 Restare Java (baseline)

- **Costo di adozione: 0.** Costo di *irrobustimento* consigliato (vedi §8): 3–6 giorni-dev una tantum (test di caratterizzazione su nucleo puro + golden NBT + annotazioni di nullabilità ai confini), che pagano dividendi in *ogni* scenario futuro, incluso restare Java.
- **Benefici**: zero dipendenze nuove per gli utenti futuri; toolchain Loom/Mojang nativa; mixin senza attrito; Java 21 già moderno (record, sealed, pattern matching, switch esaustivi — già usati: ~98 record/enum, 110 switch).
- **Costi ricorrenti**: verbosità in alcune zone (builder, null-check: 1.721 `null`), nessuna null-safety a compile-time. Sono costi *noti e stabili*, non crescenti in modo esplosivo.
- **Rischio**: nessuno di migrazione. Il rischio vero resta quello di prodotto (comportamento NPC), che è dove deve stare.

**Sensato: sì, è il default da battere.** Ogni altra opzione deve dimostrare un beneficio netto *misurato*, non estetico.

### 3.2 Java + Kotlin incrementale (ibrido JVM)

Il percorso: plugin Kotlin in Gradle, `.kt` accanto a `.java` nello stesso modulo, conversione file per file partendo dalle foglie pure, guscio Minecraft/entrypoint/mixin in Java per sempre. Kotlin e Java si chiamano a vicenda senza wrapper [Kotlin docs, interop]; la migrazione incrementale classe-per-classe con build sempre verde è la strategia documentata e collaudata [KindaTechnical][TeamzLab].

**Costi quantificati:**

| Voce | Stima |
|---|---|
| Setup (plugin, `fabric-language-kotlin`, entrypoint adapter, CI) | 1–2 giorni-dev |
| Pilota su modulo puro ~1.000 righe (vedi §10) | 3–6 giorni-dev totali |
| Conversione nucleo puro intero (~9.827 righe, meccanica+revisione) | 6–12 giorni-dev |
| Conversione zona accoppiata escluso `NpcEntity` (~10.700 righe) | 12–25 giorni-dev |
| Conversione `NpcEntity` (9.409 righe) | 16–31 giorni-dev |
| Regressione/playtest mirato per l'intero percorso | 8–15 giorni-dev spalmati |
| **Totale conversione completa meccanica** (compila, non idiomatica) | **~35–60 giorni-dev** |
| **Totale conversione idiomatica** (data class, null-safety vera, collezioni read-only) | **~60–110 giorni-dev** |

**Limiti dei tool automatici** (il convertitore Java→Kotlin di IntelliJ): produce Kotlin *corretto ma raramente idiomatico* — tipi nullable eccessivi perché Java non dichiara nullabilità, `!!` dove serve un controllo vero, loop e getter/setter in stile Java, mutabilità delle collezioni da rivedere a mano [KMP Weekly][Instagit]. In pratica il convertitore azzera il costo di *sintassi* e lascia intatto il costo di *semantica*, che qui è il costo dominante (1.721 `null` da classificare uno a uno in `?` vs non-null: è lì che si annidano le regressioni).

**Costi ricorrenti e di pubblicazione:**
- Dipendenza runtime per gli utenti: `fabric-language-kotlin` (jar ~7,8 MB nelle release recenti, include stdlib+reflect+kotlinx) da dichiarare in `fabric.mod.json` con adapter `kotlin` [FabricMC FLK][CurseForge FLK]. Per una mod single-player da pubblicare è un attrito reale ma comune e accettato nell'ecosistema.
- Doppio linguaggio permanente: ogni nuovo contributo (umano o agente) deve sapere dove sta il confine; tassa stimata 5–10% sulla velocità finché la conversione non è quasi totale — e non lo sarà mai del tutto (mixin/guscio Java).
- Tempi di build: la letteratura è contraddittoria (da +13–17% clean build a miglioramenti con K2); su 30k righe l'effetto è comunque piccolo rispetto ai tempi Loom/remap [Kotlin.link]. Non è un argomento né pro né contro: va misurato nel pilota.
- Null-safety **parziale**: i valori che arrivano da Java/Minecraft senza annotazioni sono *platform types* (`T!`): Kotlin non garantisce nulla su di essi, e assegnarli a un tipo non-null sposta il crash a runtime con un'asserzione generata [Kotlin docs, platform types]. Con 119 classi Minecraft importate, il beneficio null-safety si applica solo *dentro* il nucleo convertito, non al confine — che è dove nascono molti NPE.

**Benefici reali**: espressività nel nucleo puro (data class, `when` esaustivo, extension, collezioni), null-safety interna, coroutines disponibili (ma attenzione: il tick di Minecraft è single-threaded; le coroutines non risolvono il modello di threading, aggiungono solo un modo nuovo di sbagliare).

**Sensato: condizionatamente.** Solo incrementale, solo nucleo puro prima, solo dopo pilota misurato e dopo stabilizzazione comportamentale. Insensato come conversione totale ora.

### 3.3 Java + Scala

- **Nessun convertitore Java→Scala maturo** equivalente a quello Kotlin: la conversione è sostanzialmente manuale o semi-manuale. Su 29.906 righe: **80–150 giorni-dev** per conversione completa con revisione, più curva di apprendimento (Scala 3: given/using, enum ADT, impliciti) stimabile in settimane prima di scrivere codice idiomatico sicuro.
- **Ecosistema Fabric debole**: il `fabric-language-scala` originale è diventato non mantenuto e non funzionante; esistono fork (Krysztal's Language Scala, Scalable Cat's Force) mantenuti da singoli, con bundle di librerie (scala3-library, cats, shapeless…) e persino note su target Java 25 nelle release recenti — incompatibile col vincolo Java 21 di 1.21.1 senza scegliere versioni vecchie [Modrinth KLS][SLP-fabric]. Per una pubblicazione futura è un rischio di dipendenza sproporzionato: la mod dipenderebbe dalla salute di un fork di nicchia.
- Scala 3 in sé è solido (compatibilità binaria garantita all'indietro nelle minor, interop Java diretta) [Scala docs, binary compat][Scala docs, migration], ma qui il problema non è il linguaggio: è **l'assenza di supporto Fabric di prima classe** e l'assenza di un beneficio specifico per NPC Life che Kotlin/Java non diano già.
- Mixin: comunque Java.

**Sensato: no.** Unico trigger di revisione: se un domani servisse un sistema di tipi/generici che Java+Kotlin non esprimono *e* esistesse un language adapter Fabric mantenuto ufficialmente. Nessuna delle due condizioni è all'orizzonte.

### 3.4 Java + Rust/C++ nativo mirato (JNI)

Vincolo preliminare spesso frainteso: **la mod non può "diventare nativa"**. Entrypoint, entity, rendering, registries vivono nella JVM di Minecraft; il nativo può solo essere una libreria chiamata da Java via JNI (su Java 21 la Foreign Function & Memory API è ancora preview — finalizzata in Java 22 — quindi JNI è la via supportata; FFM ridurrebbe il glue C ma non è disponibile stabile sul target) [Java Code Geeks, Panama][SoftwareMill, Panama].

**Costi quantificati per un modulo nativo mirato** (es. pathfinding/spatial query su griglia, simulazione densa):
| Voce | Stima |
|---|---|
| Design confine (dati piatti, batch, niente oggetti MC attraverso JNI) | 3–5 giorni-dev |
| Implementazione Rust/C++ di un kernel ~1–2k righe equivalenti | 10–25 giorni-dev |
| Glue JNI + gestione errori/panic (mai unwind attraverso il confine: abort del processo) | 3–7 giorni-dev |
| Build matrix e packaging: `.dll` Windows x64, `.so` Linux x64, `.dylib` macOS x64+arm64, estrazione a runtime, fallback Java | 5–10 giorni-dev + manutenzione per release |
| Test su piattaforme reali (almeno Win/Linux/mac) | ricorrente, richiede macchine/CI |
| **Totale primo modulo** | **~20–45 giorni-dev**, poi 10–20% di tassa su ogni modifica al confine |

**Rischi specifici**: un bug nativo non lancia un'eccezione Java — **crasha l'intera JVM** senza stack trace utile; i panic Rust non devono mai attraversare il confine JNI [Migrate2Rust, JNI][SoftwarePatternsLexicon]. Marshalling: attraversare JNI per operazioni piccole e frequenti annulla il guadagno (le chiamate piccole ripetute sono più lente del Java puro; conviene solo con poche chiamate grandi su array piatti) [Migrate2Rust, FFM]. Distribuzione: utenti su piattaforme non coperte = mod rotta o fallback da mantenere per sempre (doppia implementazione = doppio test).

**Quando sarebbe sensato**: solo con **profilo alla mano** che mostri un kernel puro, batchabile, che consuma una quota dominante del tick (indicativamente >30–40% del tempo mod) *dopo* ottimizzazioni algoritmiche in Java (strutture dati, budget per tick, LOD simulativo). Oggi quel profilo non esiste e il collo di bottiglia dichiarato è logico/comportamentale, non numerico.

**Sensato ora: no. Sensato come opzione futura mirata: sì, con trigger di profiling (§9).** C++ vs Rust se mai: Rust preferibile per sicurezza memoria al confine, a parità di costo di adozione per chi parte da zero in entrambi.

### 3.5 Java + Python: tool esterni vs embedded

Due cose diversissime con lo stesso nome:

- **Python fuori dal gioco (tool)**: generazione asset/texture, analisi log e playtest, simulazioni offline del cervello, script di build/release, generazione dati. **Costo adozione ~0** (già in uso nel repo: `push_npc.py`, texture via base64), zero impatto su utenti, zero rischio runtime. **Sensato: sì, già così; espandere liberamente.** È il posto giusto per prototipare rapidamente algoritmi (es. bilanciamento economia) prima di portarli in Java.
- **Python embedded nel gioco** (GraalPy/Jython): Jython è Python 2.7 non mantenuto; GraalPy porta decine di MB di runtime (jar 60–80 MB in un esempio Paper con GraalJS+GraalPy), startup e memoria elevati, compatibilità estensioni C parziale [BirdLibraryApi][GraalPy findings]. Per NPC che decidono ogni tick è la scelta peggiore su ogni asse: performance, dimensione, dipendenze, debugging. **Sensato: no, senza trigger realistici di revisione.** Se un domani servisse scripting per contenuti utente, la scala giusta è un DSL dati (§3.6) o al massimo un interprete leggero dedicato, non Python.

### 3.6 Dati / JSON / DSL / script dichiarativi

La combinazione con **miglior rapporto costo/beneficio** di tutte, e già allineata con la direzione Minecraft: le dynamic registry Fabric caricano JSON da datapack separando logica e contenuto, con Codec per validazione, override da parte di utenti/altre mod, sync client opzionale [Fabric docs, dynamic registry]. I Codec sono già presenti nel codice (~282 riferimenti): il passo è spostare *contenuti e parametri* (professioni, ricette sociali, prezzi base per bioma, tratti culturali, blueprint di edifici, dialoghi combinatori, tabelle di priorità) da costanti Java a dati validati.

| Voce | Stima |
|---|---|
| Prima registry dati (schema Codec + caricamento + fallback + test) | 3–6 giorni-dev |
| Ogni famiglia di contenuti successiva | 1–3 giorni-dev |
| DSL testuale custom (parser, errori, editor) | 15–40 giorni-dev + manutenzione — **da evitare** finché JSON+Codec basta |
| Scripting imperativo embedded (Lua/JS) | 20–50 giorni-dev + superficie di sicurezza/debug — **da evitare** |

Benefici: bilanciamento senza ricompilare, contenuti aggiungibili senza toccare `NpcEntity`, base naturale per moddabilità futura post-pubblicazione, testabilità (dati validati a load-time invece di NPE a tick-time). Rischi: schema dati diventa contratto pubblico dopo la pubblicazione (versionare da subito, campi opzionali con default); errori nei dati devono degradare, non crashare il mondo.

**Sensato: sì, da subito e in parallelo a Java.** È l'unica "migrazione" che riduce il costo di tutte le altre (meno logica cablata da convertire).

### 3.7 GLSL (shader)

GLSL non è un linguaggio in cui migrare la mod: è il linguaggio dei programmi GPU. In Minecraft esistono due superfici: **core shader** vanilla sostituibili da resource pack (non supportati ufficialmente, interfacce che cambiano tra versioni, driver-dipendenti) e **shader pack** formato OptiFine caricati da Iris+Sodium su Fabric [MCResources core shaders][Iris compatibility]. Per NPC Life (estetica vanilla, skin procedurali, nessun effetto speciale richiesto) non c'è un problema che GLSL risolva: eventuali effetti (evidenziazione NPC, aura, debug visuale) si fanno con rendering Java/Fabric API; uno shader custom aggiungerebbe incompatibilità con Iris/Sodium degli utenti e manutenzione a ogni update MC.

**Sensato: no** come dipendenza della mod. Trigger di revisione: una feature visiva specifica impossibile con pipeline vanilla *e* accettazione esplicita del costo compatibilità. Costo se mai: 5–15 giorni-dev per un effetto isolato + test su GPU/driver multipli, ricorrente a ogni versione MC.

### 3.8 Riscritture complete (qualsiasi linguaggio)

- **In Kotlin**: 60–110 giorni-dev idiomatica (§3.2) ma in forma big-bang perde il vantaggio incrementale e congela le feature per l'intera durata: **strettamente peggiore** della stessa conversione incrementale.
- **In Scala**: 80–150+ giorni-dev, dipendenza fragile (§3.3).
- **In Rust/C++ "completa"**: impossibile in senso letterale (guscio JVM obbligatorio); come riscrittura del nucleo+logica con guscio Java sottile: 120–250 giorni-dev, doppia implementazione durante la transizione, rischio crash nativo, packaging multi-piattaforma permanente.
- **In Java da zero** (riscrivere pulito): il classico errore — si buttano i bug fix incorporati e la conoscenza comportamentale accumulata nei playtest; la letteratura lo indica come la mossa strategicamente peggiore proprio perché il codice vecchio *è* la specifica [ApexStack][MercDev]. Un refactor mirato di `NpcEntity` (split in componenti) ottiene gran parte del beneficio a una frazione del costo e in modo reversibile.

**Sensato: no, in nessuna variante.** L'unico scenario che la giustificherebbe — piattaforma morta o architettura che blocca il prodotto — non si applica: Fabric/Java 21 è la piattaforma viva e il blocco attuale è comportamentale, non linguistico.

---

## 4. Mappa sensato / insensato

| Combinazione | Verdetto | Costo adozione | Costo ricorrente | Reversibilità |
|---|---|---|---|---|
| **Java (baseline irrobustita)** | ✅ Sensato, default | 0 (+3–6 irrobustimento) | noto, stabile | — |
| **Java + JSON/Codec/dati** | ✅ Sensato, da subito | 3–6 prima famiglia | basso | alta (fallback a default) |
| **Java + Python tool esterni** | ✅ Sensato, già in uso | ~0 | ~0 | totale |
| **Java + Kotlin incrementale (nucleo puro)** | ⚠️ Condizionato a pilota+stabilità | pilota 3–6; nucleo 6–12 | tassa duale 5–10%, dep. utenti ~7,8 MB | alta per file, media dopo dipendenza dichiarata |
| **Java + Kotlin totale** | ❌ Insensato ora | 35–60 meccanica / 60–110 idiomatica | guscio Java resta comunque | bassa |
| **Java + Rust/C++ mirato** | ⚠️ Solo con profilo che lo impone | 20–45 primo modulo | build matrix, fallback, crash risk | media (fallback Java) |
| **Java + Scala (qualsiasi forma)** | ❌ Insensato | 80–150 totale | dipendenza fork fragile | bassa |
| **Python embedded** | ❌ Insensato | alto, jar decine di MB | performance/memoria | bassa |
| **DSL/script custom** | ❌ Insensato finché JSON basta | 15–50 | parser/sicurezza/debug | media |
| **GLSL nella mod** | ❌ Insensato senza feature specifica | 5–15 per effetto | compat Iris/driver, update MC | alta se isolato |
| **Riscrittura completa (ogni linguaggio)** | ❌ Insensato | 60–250 secondo target | freeze feature totale | ~nulla |

---

## 5. Ora vs dopo: l'aritmetica del rinvio

**Quanto costa aspettare?** Se il codice cresce da ~30k a ~60k righe in alcuni mesi, la conversione Kotlin meccanica completa passa da ~35–60 a ~65–110 giorni-dev: circa **lineare**. Ma tre fattori compensano in tutto o in parte:

1. **Stabilità per riga**: convertire codice che cambierà ancora 3 volte costa conversione + 3 ri-validazioni in doppio linguaggio. Convertire codice stabile costa una volta. Il codice di oggi (fondamenta appena corrette, costruzione non dimostrata) è al massimo della volatilità: è il momento *peggiore* per convertirlo, a prescindere dalla dimensione.
2. **Confini migliori**: lo split pianificato di `NpcEntity` e l'estrazione dati (§3.6) riducono la quota accoppiata e aumentano quella pura/foglia, che si converte a 1.500–2.500 righe/giorno invece di 300–600. Aspettando, la *composizione* del codice diventa più convertibile anche se il totale cresce.
3. **Test di caratterizzazione**: costruiti una volta in Java (§8), rendono qualsiasi conversione futura verificabile meccanicamente invece che a playtest. Senza, ogni conversione si valida "a occhio in gioco": è lì che esplodono i tempi.

**Quanto costa anticipare?** Oltre ai giorni-dev diretti: freeze o rallentamento di feature/playtest per settimane proprio nella fase in cui il feedback di Alex sul comportamento vale più di tutto (è il collo di bottiglia del progetto, non la verbosità Java); rischio di introdurre regressioni indistinguibili dai bug comportamentali già in caccia — **inquinamento del segnale di playtest**: se un NPC si comporta male dopo la conversione, è il cervello o la traduzione? Questa ambiguità da sola vale più dell'intero beneficio Kotlin a breve termine.

**L'unica scadenza vera: la pubblicazione.** Dopo la pubblicazione, (a) lo schema NBT diventa contratto con i mondi degli utenti — cambiarlo richiede migrazioni dati, non solo codice; (b) aggiungere una dipendenza runtime (FLK, librerie native) è un cambiamento visibile agli utenti; (c) gli ID di sync/registry si congelano. Quindi la decisione linguistica va **chiusa prima della prima release pubblica**, con il pilota fatto entro allora — non adesso, a comportamento instabile.

---

## 6. Regressioni: dove si rompe davvero

Indipendentemente dal linguaggio target, le classi di regressione da presidiare (ordinate per probabilità×danno in questo codebase):

1. **Nullabilità ai confini** (1.721 `null`, 119 classi MC senza annotazioni): platform type trattato come non-null → crash a runtime nel tick; o nullable eccessivo → controlli difensivi che cambiano il comportamento (NPC che "decide" diversamente perché un ramo prima irraggiungibile ora è preso).
2. **Aliasing e mutabilità delle collezioni**: Java condivide liste/mappe mutabili tra sistemi (board, memorie, registri); una conversione idiomatica che le rende read-only o le copia cambia *chi vede cosa e quando* — bug comportamentali silenziosi, i peggiori da diagnosticare in playtest.
3. **`equals`/`hashCode` da data class**: includono tutti i campi; su entità/memorie con identità mutabile rompono `HashMap`/`HashSet` (141 istanziazioni di collezioni) in modi intermittenti.
4. **Ordine di iterazione**: `LinkedHashMap`/`TreeMap` usati nel nucleo puro; sostituzioni "equivalenti" che cambiano ordine cambiano tie-breaking nelle decisioni → comportamento diverso a parità di seed, invisibile ai test di compilazione.
5. **Sequenza del random**: qualsiasi riordino di chiamate RNG altera l'evoluzione dei camp; i confronti prima/dopo vanno fatti a seed fissato sapendo che "diverso" non significa "sbagliato" ma rende impossibile il confronto differenziale.
6. **Serializzazione NBT/Codec** (12–13 file, ~282 riferimenti Codec): nomi chiave, tipi numerici (int vs long vs double), ordinali enum salvati, campi opzionali/default, `setDirty()` dimenticato nei SavedData → perdita dati silenziosa o mondo che non carica. **Regola: la conversione non deve mai toccare schema e linguaggio nello stesso passo.**
7. **Inizializzazione statica e registries** (198 `public static final`): ordine di init diverso (object/companion Kotlin, lazy Scala) → registry null o doppie registrazioni all'avvio.
8. **Client/server split**: source set separati; un riferimento client nel common compila in dev e crasha su server dedicato (rilevante anche single-player: il server integrato è comunque un thread separato con le sue regole).
9. **Mixin futuri**: restano Java; la delega a `@JvmStatic` va progettata, non scoperta al primo mixin necessario.
10. **Nativo**: crash JVM senza stack trace, panic attraverso JNI, libreria mancante su piattaforma utente, fallback divergente.

Presidio comune a tutte: test di caratterizzazione sul nucleo puro, golden file NBT (salva con vecchia build → carica con nuova → risalva → confronta), mondo di prova versionato, confronto a seed fissato su scenari scriptati.

---

## 7. Matrice costi/benefici (sintesi decisionale)

Punteggi 1–5 (5 = migliore per il progetto). Pesi riflettono le priorità dichiarate: comportamento/intelligenza NPC e playtest valgono più dell'eleganza del codice.

| Opzione | Costo adozione | Rischio regressione | Beneficio sviluppo | Beneficio utenti/pubblicazione | Reversibilità | **Totale** |
|---|---|---|---|---|---|---|
| Java + irrobustimento + dati JSON + Python tool | 5 | 5 | 4 | 4 | 5 | **23** |
| Java + Kotlin incrementale nucleo (post-pilota) | 3 | 3 | 4 | 2 (dipendenza extra) | 3 | **15** |
| Java + nativo mirato (post-profilo) | 2 | 2 | 2 | 2 | 3 | **11** |
| Java + Kotlin totale ora | 1 | 1 | 3 | 2 | 1 | **8** |
| Scala | 1 | 2 | 3 | 1 | 1 | **8** |
| Python embedded / DSL / GLSL | 1 | 2 | 1 | 1 | 2 | **7** |
| Riscrittura completa | 1 | 1 | 2 | 1 | 1 | **6** |

La riga vincente non è "non fare niente": è **investire i prossimi giorni-dev in confini, dati e test** — attività che migliorano Java oggi e scontano qualsiasi migrazione domani.

---

## 8. Opzioni reversibili da fare comunque (in Java, ora)

Queste mosse costano poco, non impegnano verso nessun linguaggio e riducono il costo di ogni scenario futuro. Sono l'alternativa produttiva alla migrazione immediata:

1. **Test di caratterizzazione sul nucleo puro** (`brain`/`objective`, ~8.169 righe senza Minecraft): promuovere i main in `tools/` a test eseguibili in CI con scenari a seed fissato. Stima 2–4 giorni-dev. È il prerequisito di qualsiasi pilota serio.
2. **Golden NBT**: mondo/salvataggio di riferimento + test salva→carica→risalva con confronto strutturale. 1–2 giorni-dev.
3. **Annotazioni di nullabilità ai confini** del nucleo puro (JSpecify `@Nullable`/`@NonNull` sulle API pubbliche): migliora Java subito (analisi statica) e rende una futura conversione Kotlin meccanicamente più sicura, perché i platform type spariscono alla sorgente [Kotlin docs, platform types][KindaTechnical]. 1–2 giorni-dev spalmati.
4. **Prima famiglia di contenuti in JSON/Codec** (§3.6): 3–6 giorni-dev, beneficio immediato di bilanciamento.
5. **Split graduale di `NpcEntity`** per componenti con interfacce esplicite (già direzione del progetto): ogni componente estratto è una foglia convertibile/testabile in futuro e un miglioramento Java oggi.
6. **Profiling leggero del tick** (budget per sistema, log periodico): senza questi numeri, ogni discussione su nativo/performance è opinione. 1 giorno-dev per la strumentazione base.

Totale pacchetto: **~8–15 giorni-dev spalmati**, contro i 35–60 di una conversione Kotlin completa — e a differenza di quella, ogni pezzo è utile anche se la migrazione non avverrà mai.

---

## 9. Trigger decisionali (quando riaprire la decisione)

La decisione "restare Java" si riapre **solo** se si verifica almeno un trigger misurabile:

| # | Trigger | Soglia indicativa | Azione che sblocca |
|---|---|---|---|
| T1 | Comportamento stabile | fondazione+costruzione validate in gioco da Alex, schema NBT congelato per la release | pilota Kotlin (§10) |
| T2 | Avvicinamento pubblicazione | prima release pubblica pianificata entro ~1–2 mesi | chiudere decisione dipendenze (FLK sì/no) *prima* della release |
| T3 | Collo di bottiglia numerico | un kernel puro >30–40% del tempo-tick mod dopo ottimizzazioni Java, batchabile | studio nativo mirato (§3.4) |
| T4 | Attrito Java misurato | bug ricorrenti da null/verbatim tracciati (es. ≥3 incidenti/playtest attribuibili) o velocità feature limitata dal linguaggio, non dalla logica | pilota Kotlin anticipato |
| T5 | Contenuti esplodono | aggiungere contenuti richiede toccare `NpcEntity`/ricompilare ogni volta | accelerare dati JSON (§3.6), non cambiare linguaggio |
| T6 | Feature visiva bloccata | effetto impossibile con pipeline vanilla, richiesto esplicitamente | valutazione GLSL isolato |
| T7 | Scripting utente richiesto | domanda reale post-pubblicazione di contenuti programmabili | DSL dati esteso; mai Python embedded di default |
| T8 | Ecosistema cambia | language adapter Scala ufficiale/mantenuto, o Fabric abbandona Java-first | rivalutare Scala (improbabile) |

Anti-trigger (non bastano): "Kotlin è più bello", "altre mod lo usano", "il convertitore fa tutto lui", "tanto gli agenti convertono in fretta" — la produzione non è il collo di bottiglia, la validazione sì.

---

## 10. Piano pilota eventuale (Kotlin, nucleo puro) — solo dopo T1

Obiettivo: **misurare**, non convertire. Durata totale 3–6 giorni-dev, su branch, reversibile con un revert.

1. **Scelta modulo**: `DecisionCandidate` + `DecisionEngine` (~986 righe, puri, deterministici, già con test in `tools/`). Alternativa più piccola: `TradePricing`+`BiomeSpecialty` (~477 righe). Esclusi: qualsiasi file con NBT, `NpcEntity`, entrypoint, client.
2. **Baseline prima**: test di caratterizzazione verdi in Java, tempi clean/incremental build, dimensione jar, conteggio righe.
3. **Setup minimo**: plugin Kotlin + `fabric-language-kotlin` in branch; entrypoint resta Java (adapter non necessario finché l'entrypoint è Java — la dipendenza runtime serve comunque per le classi Kotlin).
4. **Conversione in due passi separati**: (a) meccanica via convertitore/agenti, commit; (b) idiomatica (null-safety vera, data class dove sicuro, collezioni), commit separato. Misurare il costo dei due passi separatamente: è il dato che serve per estrapolare al resto del nucleo.
5. **Metriche di uscita** (decise prima, non dopo):
   - test di caratterizzazione identici verdi; mondo esistente carica e risalva identico;
   - righe finali vs iniziali (atteso −15/−30% se idiomatico; se ~0%, il beneficio è solo estetico);
   - tempo build clean/incremental entro +20% della baseline;
   - numero di attriti interop incontrati (platform type, `@JvmStatic`/`@JvmOverloads` necessari, aliasing collezioni) — estrapolabile a tutto il nucleo;
   - giudizio di leggibilità di Alex sul diff (è lui che deve convivere col codice);
   - tempo di revert completo misurato (reversibilità reale, non teorica).
6. **Decisione**: si estende al resto del nucleo puro solo se metriche verdi **e** beneficio di leggibilità/velocità percepito > tassa duale stimata. Altrimenti si archivia il branch e si resta Java senza rimpianti: il pilota ha comunque prodotto test e confini migliori.

Stesso schema, se mai servisse, per un pilota nativo: un kernel, profilo prima/dopo, fallback Java sempre presente, decisione su numeri.

---

## 11. Conclusione operativa

1. **Ora**: Java + dati JSON/Codec + Python tool + pacchetto reversibile (§8). Nessuna migrazione di linguaggio.
2. **Dopo stabilizzazione comportamentale (T1) e prima della pubblicazione (T2)**: pilota Kotlin misurato sul nucleo puro (§10); decisione su dati, non su gusti.
3. **Mai** (senza trigger straordinari): Scala, Python embedded, DSL/script custom, GLSL come dipendenza, riscritture complete.
4. **Solo con profilo**: nativo mirato Rust via JNI su kernel batchabile, con fallback Java permanente.

Il tempo sottratto a feature e playtest è la valuta vera di questo progetto in questa fase: ogni opzione sopra è stata prezzata in quella valuta, e solo dati+test+confini la spendono con rendimento positivo immediato.

---

## Fonti

- Fabric Wiki, *Using Kotlin with Fabric* (limiti mixin, FLK): https://wiki.fabricmc.net/tutorial:kotlin
- Fabric Wiki, *Introduction to Mixins* (mixin solo Java): https://wiki.fabricmc.net/tutorial:mixin_introduction
- FabricMC, *fabric-language-kotlin* (adapter, librerie bundle): https://github.com/FabricMC/fabric-language-kotlin
- CurseForge, *Fabric Language Kotlin* (dimensione jar ~7,8 MB): https://www.curseforge.com/minecraft/mc-mods/fabric-language-kotlin/files/8829752
- Kotlin Docs, *Calling Java from Kotlin* (platform types, nullability): https://kotlinlang.org/docs/java-interop.html
- KindaTechnical, *Migrating a Java Codebase to Kotlin Incrementally*: https://kindatechnical.com/kotlin-guide/migrating-a-java-project-to-kotlin
- TeamzLab, *Java to Kotlin Migration and Interop Strategy*: https://learn.teamzlab.com/lessons/android-interview-mastery/83-java-interop-legacy-code-kotlin-migration-strategy.html
- KMP Weekly, *Migrating from Java to Kotlin: A Practical Guide* (limiti convertitore): https://kmpweekly.com/blog/migrating-java-to-kotlin
- Instagit, *Java to Kotlin Converter: 10 Critical Pitfalls*: https://instagit.com/jetbrains/kotlin/java-to-kotlin-converter-pitfalls/
- Kotlin.link, *Kotlin vs Java: Compilation speed*: https://kotlin.link/articles/Kotlin-vs-Java-Compilation-speed.html
- Scala Docs, *Binary Compatibility of Scala Releases*: https://docs.scala-lang.org/overviews/core/binary-compatibility-of-scala-releases.html
- Scala Docs, *Planning the Migration* (Scala 3): https://docs.scala-lang.org/scala3/guides/migration/planning.html
- Modrinth, *Krysztal's Language Scala* (fork, originale non mantenuto): https://Modrinth.com/mod/krysztal-language-scala
- Kotori316, *SLP-fabric / Scalable Cat's Force* (adapter Scala): https://github.com/Kotori316/SLP-fabric
- Fabric Docs, *Dynamic Registry* (JSON/datapack/Codec): https://docs.fabricmc.net/develop/registries/dynamic-registry
- Fabric Docs, *Saved Data* (NBT/Codec): https://docs.fabricmc.net/develop/serialization/saved-data
- Java Code Geeks, *Project Panama's FFM API in Production* (JNI vs FFM, distribuzione nativa): https://www.javacodegeeks.com/2026/03/project-panamas-ffm-api-in-production-replacing-jni-without-writing-c-wrappers.html
- SoftwareMill, *Welcome to Panama* (benchmark JNI/FFM): https://softwaremill.com/welcome-to-panama/
- Migrate2Rust, *Calling Rust from Java with JNI*: https://migrate2rust.de/en/blog/rust-interop-java/
- Migrate2Rust, *Call Rust from Java: the FFM API instead of JNI* (costo attraversamento, batch): https://migrate2rust.de/en/blog/rust-java-ffm/
- SoftwarePatternsLexicon, *Integrating Rust with Android (JNI)* (panic/confine): https://softwarepatternslexicon.com/rust/mobile-development-with-rust/integrating-rust-with-android-jni/
- BirdLibraryApi User Guide (GraalPy embedded, dimensione jar): https://birdwiki.craftcloudnet.com/
- GraalPy findings (startup/memoria): https://github.com/arturskowronski/conference-jvm-in-age-ai-2026/blob/HEAD/demos/graalpy/Findings.md
- MCResources, *Minecraft Core Shaders Guide* (GLSL core shader): https://mcresources.net/docs/core-shaders
- Iris Compatibility (DeepWiki): https://deepwiki.com/IrisShaders/Iris/6-compatibility
- ApexStack, *Strangler Fig Pattern vs Rewrite*: https://www.apexstack.dev/blog/strangler-fig-vs-big-bang-rewrite
- MercDev, *Big bang rewrite vs incremental replacement in 2026*: https://dev.mercdev.com/what-we-do/all-services/articles/big-bang-rewrite-vs-incremental-replacement-2026/
- Netguru, *Refactor vs rewrite*: https://www.netguru.com/blog/refactoring-and-rewriting

*Nota sulle fonti: alcuni URL Fabric Wiki/Modrinth sono riportati nella forma restituita dalla ricerca; i contenuti citati (mixin solo Java, FLK, fork Scala) sono coerenti tra più fonti indipendenti.*
