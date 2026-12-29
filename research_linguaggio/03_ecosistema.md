# 03 — Ecosistema reale del modding Minecraft: linguaggi, loader, mappings, compatibilità

**Studio linguaggio NPC Life, parte 3/5 — 29 dicembre 2026**
Contesto di partenza: Fabric 1.21.1, Java 21, Mojang mappings, NPC complessi, possibile pubblicazione futura su Modrinth/CurseForge.
**Chiarimento di Alex incorporato:** mappa completa di tutti i linguaggi e combinazioni usati o usabili nel modding Minecraft, senza presupporre Java.

> **Metodo e limiti.** Dati verificati sul web il 29/12/2026, fonti citate con URL in fondo e inline. Tre cautele: (1) i conteggi mod per loader sono conteggi Modrinth riportati da terzi a dicembre 2026 e **si sovrappongono** (una mod Fabric+NeoForge conta in entrambe le colonne) — indicano ordini di grandezza, non quote di mercato pulite; (2) il "linguaggio" di una mod è quello primario del repository GitHub, ma quasi ogni mod grande è in realtà un ibrido (codice + JSON + shader + dati); (3) dove un'affermazione è una mia inferenza e non un dato, è marcata come *(inferenza)*.

---

## 1. Sintesi in 10 punti

1. **Il modding Java Edition è un ecosistema JVM, non un ecosistema "Java".** Qualunque linguaggio che compila a bytecode JVM (Java, Kotlin, Scala, Groovy, Clojure…) o che gira in un interprete dentro la JVM (JavaScript/Rhino, Lua, Python/Jython o GraalPy, Ruby/JRuby, Groovy, ZenScript) può tecnicamente scrivere una mod. La domanda reale non è "si può?" ma "quanto è supportato, documentato e reclutabile?".
2. **Tra le grandi mod verificate, Java è dominante ma non esclusivo:** Create, Sodium, Iris, JEI, FTB, Botania, Ars Nouveau, MineColonies, Millénaire, MCA Reborn sono Java; **Cobblemon è l'eccezione rilevante in Kotlin** (Fabric + NeoForge, 1.21.1) e dimostra che Kotlin regge una mod enorme e multi-loader.
3. **Ogni mod grande è già un ibrido:** codice JVM + datapack/JSON (ricette, loot, tag, worldgen) + resource pack JSON (modelli, lang) e spesso GLSL (shader), SNBT/TOML (config/dati), formati propri (culture testuali di Millénaire, schematic di MineColonies, animazioni JSON di GeckoLib). La scelta non è "un linguaggio", è **quale linguaggio per quale strato**.
4. **I linguaggi di scripting vivono soprattutto come strato sopra una mod Java:** KubeJS (JavaScript per modpack), CC: Tweaked (Lua per i computer in-game), CraftTweaker (ZenScript), GroovyScript (Groovy), PyCraft/Python MOD (Python). Sono reali e usati, ma quasi mai sono il nucleo di una grande mod di contenuto.
5. **Rust/C/C++ esistono solo come nucleo nativo via JNI** con shim Java/Kotlin davanti (esempi reali recenti, piccoli o sperimentali). Nessuna grande mod di contenuto è scritta in Rust/C++: il costo è build multi-piattaforma (Windows/Linux/macOS × architetture) e distribuzione di librerie native nel jar.
6. **Loader a dicembre 2026:** su **1.21.1 NeoForge ha più mod su Modrinth di Fabric** (~23.800 vs ~21.300); su **1.20.1 domina Forge** (~26.500); sulle versioni nuove **26.x e 1.21.11 domina Fabric**. Forge resta vivo sulle versioni vecchie/long-lived, NeoForge è il successore di fatto da 1.20.2 in poi, Fabric è il più veloce ad aggiornarsi.
7. **Mappings:** Yarn (community, default Fabric storico) è stato **deprecato nel 2025**; Mojang mappings (ufficiali, dal 2019/1.14) sono la strada obbligata verso il futuro; Parchment aggiunge nomi dei parametri e Javadoc sopra Mojang mappings. NPC Life è già su Mojang mappings: è la posizione giusta.
8. **Deobfuscazione Mojang già avvenuta:** annunciata 29/10/2025, **Minecraft 26.1 (24/03/2026) è la prima release stabile non offuscata**, con nomi originali Mojang inclusi i nomi delle variabili, e richiede **Java 25**. Da 26.1 i mappings non servono più. L'EULA non è cambiata: codice leggibile ≠ codice libero.
9. **Cadenza versioni:** 3–4 "game drops" l'anno (2025: 1.21.5, 1.21.6, 1.21.9, 1.21.11; 2026: 26.1–26.4 con numerazione anno.drop). Le grandi mod di contenuto restano indietro di proposito: a fine 2026 Create, Ars Nouveau, MineColonies, Cobblemon sono ancora centrate su **1.21.1**. Restare su una versione "LTS di fatto" è la norma, non un ritardo.
10. **Per pubblicazione e modpack**, ogni dipendenza in più è attrito: Fabric API è accettata da tutti; Fabric Language Kotlin / Kotlin for Forge sono un jar extra che i pack devono includere (Cobblemon lo impone e sopravvive, ma è un costo reale); Architectury API abilita il multi-loader Fabric+NeoForge con codice comune; Sinytra Connector fa girare molte mod Fabric su NeoForge ma è **beta** e non è una strategia di pubblicazione.

---

## 2. Mappa completa dei linguaggi e delle combinazioni

### 2.1 Linguaggi compilati a bytecode JVM (nucleo mod vero e proprio)

| Linguaggio | Come entra | Esempi reali verificati | Stato ecosistema |
|---|---|---|---|
| **Java** | Nativo: loader, Fabric API, NeoForge, Mixin sono Java | Create, Sodium, Iris, JEI, FTB Quests/Library, Botania, Ars Nouveau, MineColonies, Millénaire, MCA Reborn | Standard de facto. Tutta la documentazione ufficiale, tutti i tutorial, pool collaboratori massimo |
| **Kotlin** | Language adapter: Fabric Language Kotlin (Fabric), Kotlin for Forge (NeoForge/Forge). Compila a bytecode, interop totale con Java | **Cobblemon** (grande, Fabric+NeoForge 1.21.1, richiede FLK/Kotlin for Forge); molte mod Fabric minori | Secondo linguaggio reale. **Limiti verificati:** non si possono scrivere Mixin in Kotlin (servono file Java che delegano); il task `migrateMappings` di Loom non supporta codice Kotlin |
| **Scala** | Language provider terzi: Scalable Cat's Force (Fabric/Forge/NeoForge, Scala 3 + Cats, jar ~14–17 MB) | Adapter mantenuto fino a 26.4.1 (dic 2026); Forge includeva il runtime Scala fino a 1.12, rimosso in 1.13. Nessuna grande mod di contenuto nota in Scala oggi | Possibile e mantenuto da una persona (Kotori316), ma nicchia: pochi esempi, pochi collaboratori, dipendenza pesante |
| **Groovy (compilato)** | JVM, sintassi Java-compatibile; Gradle stesso usa Groovy/Kotlin DSL | Uso reale soprattutto come **scripting** (GroovyScript, vedi §2.2) e nei build script; mod di contenuto interamente Groovy: nessun esempio grande verificato | Tecnicamente banale (è JVM), ecosistemicamente quasi inesistente come linguaggio primario di mod |
| **Clojure, JRuby-compilato, altri JVM** | In teoria: bytecode JVM + adapter/entrypoint Java | Nessun adapter o grande mod verificati in questa ricerca per Clojure; Ruby esiste via interprete JRuby (§2.2) | *(inferenza)* Possibile in principio, ma saresti tu a mantenere l'infrastruttura: niente tutorial, niente esempi da copiare, zero pool |

### 2.2 Linguaggi di scripting incorporati (strato sopra una mod ospite)

Pattern comune: una mod Java/Kotlin incorpora un interprete e **espone un'API**; gli script non toccano quasi mai le classi Minecraft direttamente (o lo fanno in modo mediato). È il modello "mod come piattaforma".

| Linguaggio | Veicolo reale | A cosa serve davvero | Note |
|---|---|---|---|
| **JavaScript** | **KubeJS** (fork di Rhino, JS→classi Java a runtime) | Modpack: ricette, tag, loot, nuovi item/blocchi semplici, eventi server/client. Startup/server/client scripts, `/reload` | Il più importante dei linguaggi di scripting: è come i modpack "programmano" senza scrivere una mod. Versioni: Fabric/Forge fino a 1.20.1, NeoForge fino a 26.1.2 |
| **JavaScript/TypeScript (client)** | JsMacros (GraalJS) + companion Ruby/Python/Rust | Macro client-side | Nicchia, ma dimostra GraalVM come ponte multi-linguaggio |
| **Lua** | **CC: Tweaked** (erede di ComputerCraft), OpenComputers (storico 1.7.10–1.12.2) | Computer e turtle **in-game** programmati dal giocatore in Lua | Lua qui è gameplay, non linguaggio di sviluppo della mod (la mod ospite è Java). Lezione per NPC Life: un linguaggio in-game è una feature, non un'infrastruttura |
| **Python** | PyCraft (Jython 2.7, console in-game, hot reload `main.py`); **Python MOD** (GraalPy, CPython 3.11, Fabric 1.21.1, API sandboxed per registrare contenuti/eventi/GUI da file `.pymod`) | Utility, didattica, prototipi | Reale ma piccolo: PyCraft dichiara esplicitamente di non sostituire il modding Java né fare mod di contenuto complesse. Python 2.7 (Jython) è un vicolo cieco; GraalPy è la via moderna ma senza ecosistema |
| **Ruby** | Fabric Language Ruby (JRuby 10/Ruby 3.4 su 1.20.5+, JRuby 9.4 su versioni vecchie; entrypoint `.rb` in `fabric.mod.json`) | Mod Fabric scritte in Ruby, interop Java standard JRuby | Esiste, copre 1.14→26.x, convive con FLK. Limiti dichiarati: niente Mixin da Ruby (serve nucleo Java), niente gem a runtime, classi Minecraft con nomi intermediary prima di 26.x |
| **Groovy (script)** | GroovyScript (Forge 1.12.2, ecosistema Cleanroom) | Tweaking modpack stile CraftTweaker/KubeJS, reload a caldo, accesso quasi totale al codice Java, sandbox | Forte nel suo ambito (1.12.2), non è una via per una mod moderna 1.21.1+ |
| **ZenScript** | CraftTweaker | Ricette/eventi per modpack, storico rivale di KubeJS | Linguaggio dedicato: impararlo serve solo lì |

### 2.3 Linguaggi nativi (fuori dalla JVM)

| Linguaggio | Come entra | Esempi reali | Costo nascosto |
|---|---|---|---|
| **Rust** | Libreria nativa (cdylib) caricata via **JNI** da uno shim Java/Kotlin | FerricOxide (UI WebView nativa: API Java + bridge Rust JNI + HTML/CSS/JS); AcademyCraft-Reborn (bridge nativo Rust+C++, build per Win/macOS/Android/Linux); piccoli esperimenti FPS 1.21.1 Fabric con core Rust + fallback Java | Build e test per ogni OS/architettura, jar con `.so/.dll/.dylib`, crash nativi fuori dal controllo JVM, nessun accesso diretto alle API Minecraft: tutto passa da uno shim |
| **C/C++** | JNI/JVMTI | Bridge nativi (sopra); CRUSSTY (injector server sperimentale: moduli Rust/C/C++/Python/JS via JVMTI, fuori dai loader) | Come Rust, più gestione memoria manuale. Bedrock è C++ ma è un altro gioco (§2.5) |
| **Go e altri** | Solo via bridge nativi tipo CRUSSTY | Esempi multilingua in quel progetto | Sperimentale, non supportato dai loader |

*(inferenza)* Il nativo ha senso solo per un kernel isolato e misurabilmente critico (es. un pathfinding/utility AI puro, senza stato Minecraft) con fallback JVM — e solo dopo aver misurato che la JVM è il collo di bottiglia. Come linguaggio principale di una mod NPC è fuori dall'ecosistema.

### 2.4 Linguaggi di dati e dichiarativi (sempre presenti, spesso sottovalutati)

Questi non sono "alternative" al codice: **sono metà di ogni mod grande**, e la loro quota è una scelta di design (data-driven vs hardcoded).

- **JSON datapack** (vanilla, nessun loader): ricette, loot table, tag, advancement, predicate, worldgen, dimension, damage type… In 1.21 le cartelle sono passate al singolare (`function/`, `recipe/`, `loot_table/`). `pack_format` 48 per 1.21/1.21.1.
- **`.mcfunction`** (comandi Minecraft): funzioni tick/load, `execute`, scoreboard, macro (1.20.2+), storage NBT. È un linguaggio di scripting vanilla vero, con cui si fanno interi minigiochi senza mod. Limiti: niente strutture dati serie, performance e manutenibilità pessime su logica complessa — inadatto come cervello NPC, utile come colla/eventi.
- **JSON resource pack**: modelli, blockstate, lang, suoni, particelle. Obbligatorio per qualunque contenuto visivo.
- **GLSL**: shader pack per Iris/OptiFine (vertex/fragment, pipeline deferred). Iris (Java) è il loader, i pack sono GLSL puro. Per NPC Life rilevante solo se si vogliono effetti visivi propri.
- **NBT/SNBT**: formato dati di salvataggio entità/mondo; SNBT è usato anche da FTB per config/dati leggibili.
- **TOML/JSON5/YAML**: config (NeoForge usa TOML via ModConfigSpec; varie librerie config su Fabric).
- **Formati propri testuali/JSON**: culture e piani di costruzione di Millénaire (file di testo data-driven fin dall'era 1.7.10), schematic/strutture di MineColonies, animazioni GeckoLib (JSON stile Bedrock), Patchouli (libri in-game JSON, Botania). **Lezione diretta per NPC Life:** le mod "civiltà" storiche hanno sempre separato *motore* (codice) da *contenuto culturale* (dati modificabili senza ricompilare).

### 2.5 Bedrock: l'altro ecosistema (da conoscere, non confondere)

Bedrock add-on = behavior pack + resource pack JSON + **Script API JavaScript/TypeScript** (`@minecraft/server`, `@minecraft/server-ui`; TypeScript compilato a JS con esbuild è la prassi) + **Molang** (linguaggio di espressioni per animazioni/valori data-driven). È l'unico ecosistema Minecraft dove JS/TS è il linguaggio primario ufficiale — ma **niente è portabile** verso Java Edition: API, formati e limiti sono diversi e più ristretti (niente accesso alle classi interne). Se un domani NPC Life volesse una versione Bedrock, sarebbe una riscrittura, qualunque linguaggio si scelga oggi *(inferenza)*.

### 2.6 Combinazioni ibride reali (il punto chiave)

| Combinazione | Esempio | Perché funziona |
|---|---|---|
| Java + JSON datapack/resource + formati propri | Create, MineColonies, MCA Reborn, Ars Nouveau, Botania | Codice per la logica, dati per il contenuto bilanciabile/modificabile dai pack |
| Java + GLSL | Sodium/Iris (+ shader pack GLSL di terzi) | Rendering: Java orchestra, GLSL calcola sulla GPU |
| Kotlin + Java (Mixin/entrypoint) + JSON | Cobblemon | Kotlin per la logica di dominio, Java dove lo strumento lo impone |
| Java ospite + Lua utente | CC: Tweaked | Il linguaggio dell'utente è una feature di gameplay |
| Java ospite + JavaScript pack | KubeJS (+ addon per Create, Ars, Mekanism…) | I modpack personalizzano senza forkare le mod |
| Java + Rust nativo + HTML/CSS/JS | FerricOxide | Ogni strato nel linguaggio giusto per quel problema |
| Java + testo data-driven culturale | Millénaire (storico e rewrite) | Culture/quest/piani modificabili senza toccare il motore |
| Codice comune + glue per loader | FTB (Architectury: `common/`+`fabric/`+`neoforge/`), MCA Reborn (jar universale, poi rimozione Architectury), Cobblemon (stesso codice, due build) | Multi-loader senza duplicare la logica |

---

## 3. Cosa usano le grandi mod (verificato)

| Mod | Linguaggio primario | Loader / versione di riferimento | Note ecosistema |
|---|---|---|---|
| **Create** | Java | NeoForge 1.21.1 (6.0.x); port Fabric separato (Fabricators of Create); 1.20.1 Forge | >265 contributor, repo per-branch di versione. Il port Fabric è un progetto distinto: il multi-loader "vero" costa un team |
| **Sodium** | Java (+GLSL) | Fabric e NeoForge | Rendering; Fabric consigliato ai nuovi utenti |
| **Iris** | Java (+GLSL pack) | Fabric/NeoForge, dipende da Sodium | Carica shader pack formato OptiFine |
| **JEI** | Java | Forge storicamente; oggi multi-loader | Da 1.21.2 le ricette sono server-side: JEI serve anche sul server |
| **FTB** (Quests/Library/Teams) | Java | Fabric+NeoForge via **Architectury**, codice `common/` condiviso; Forge rimosso da 1.21+; mappings Parchment in sviluppo | "Visible source", All Rights Reserved, CLA per contribuire: aperto da leggere ≠ open source |
| **Botania** | Java | Ufficiale ancora su linea 1.20.x/Forge; port NeoForge 1.21.1 non ufficiale (Botania Revived) | Esempio di grande mod che **non** insegue l'ultima versione |
| **Ars Nouveau** | Java | NeoForge 1.21.1, Java 21, GeckoLib+Curios | Dichiara: port alla prossima versione stabile "quando sarà il momento", niente stime |
| **MineColonies** | Java | Forge/NeoForge, linee 1.20.1 e 1.21.1 in parallelo, GPL-3.0 | La mod civiltà più vicina a NPC Life per scala: team volontario (LDTTeam), librerie proprie (Structurize, BlockUI) |
| **Millénaire** | Java + dati testuali | Storico Forge (1.12.2 ultima linea classica 8.x); nel 2026 esistono build NeoForge 1.21.1 (9.x) e rewrite community | Il precedente storico delle "civiltà NPC": motore Java, culture/piani/quest come dati |
| **MCA Reborn** | Java | Fabric+Forge jar universale 1.20.1; Fabric/NeoForge 1.21.1 e 26.x | NPC sociali/famiglie; ha rimosso Architectury come dipendenza nelle linee recenti |
| **Cobblemon** | **Kotlin** | Fabric+NeoForge 1.21.1; FLK su Fabric, Kotlin for Forge su NeoForge | La prova che Kotlin scala a mod enorme multi-loader — pagando una dipendenza runtime obbligatoria |

Lettura d'insieme *(inferenza)*: il linguaggio primario correla con l'età e il loader d'origine, non con la qualità. Chi nasce Forge/NeoForge è Java; Kotlin è forte soprattutto in progetti nati Fabric o recenti. Nessuna grande mod ha cambiato linguaggio primario a metà vita: la scelta iniziale è quasi irreversibile, il che alza il peso di questa decisione per NPC Life.

---

## 4. Loader: quote reali a dicembre 2026

Conteggi Modrinth (progetti mod che dichiarano loader+versione; colonne sovrapposte, CurseForge escluso), rilevati da terzi il 24–25/12/2026:

| Minecraft | Fabric | NeoForge | Forge | Chi guida |
|---|---:|---:|---:|---|
| 1.20.1 | ~18.700 | ~5.500 | **~26.500** | Forge (versione long-lived dei grandi pack) |
| **1.21.1** | ~21.300 | **~23.800** | ~6.000 | **NeoForge** (versione dei grandi contenuti) |
| 1.21.11 | **~19.300** | ~9.200 | ~5.000 | Fabric |
| 26.3 | **~12.600** | ~7.400 | ~3.600 | Fabric |
| 26.4.1 | **~4.400** | ~2.800 | ~1.500 | Fabric (versione appena uscita) |

Modpack Modrinth per versione (stessa rilevazione): 1.21.1 → Fabric ~3.171 pack, NeoForge ~2.394; 1.20.1 → Fabric ~4.320, Forge ~3.095. Tra le 60 mod più popolari (campione ModTorch, nov 2026): 58 supportano Fabric, 52 NeoForge, 42 Forge, **41 tutte e tre**.

Interpretazione per NPC Life *(inferenza)*:
- **1.21.1 è la versione dei contenuti grandi** (Create, Cobblemon, Ars, MineColonies) e lì NeoForge ha il pool più grande; Fabric è comunque a ~21k mod e più pack: restare Fabric 1.21.1 non isola la mod.
- Le versioni nuove (26.x) sono territorio Fabric-first: chi pubblica lì presto trova meno concorrenza ma anche meno pack maturi.
- Forge nuovo (post-split) esiste ancora ma il suo baricentro è 1.20.1 e precedenti: per una mod nuova non è una destinazione, è una compatibilità storica.
- **NeoForge** nasce il 12/07/2023 come fork di Forge da quasi tutto il team Forge; da 1.20.2 (30/10/2023) è incompatibile con Forge. Da allora "Forge" nei discorsi dei modder significa quasi sempre NeoForge per le versioni nuove.

---

## 5. Mappings e deobfuscazione Mojang

### 5.1 I tre nomi dello stesso codice (era offuscata, fino a 1.21.11)

- **Intermediary** (Fabric): nomi stabili `class_1548`, `method_1234` — è ciò che i jar Fabric compilati usano a runtime sulle versioni offuscate. Invisibile finché non si guarda uno stack trace o si scrive un adapter di scripting (vedi Ruby, §2.2).
- **Yarn** (community Fabric): nomi umani decisi dalla community (`CreeperEntity`), con parametri e Javadoc. Default Fabric dall'inizio **fino a 1.21.10, poi deprecato nel 2025**. I vecchi tutorial Fabric sono quasi tutti Yarn: è la principale trappola documentale oggi.
- **Mojang mappings / Mojmap** (ufficiali, pubblicati dal 2019 per 1.14+): i nomi veri Mojang (`Creeper`), **senza nomi dei parametri né Javadoc**, licenza più restrittiva di Yarn.
- **Parchment**: strato community sopra Mojmap che aggiunge **solo** nomi dei parametri e Javadoc, senza rinominare nulla. Usato di default in sviluppo NeoForge e da FTB; su Fabric si applica con `loom.layered()`.

NPC Life è già su **Mojang mappings**: è l'unica scelta che sopravvive alla transizione (vedi sotto) e che rende il codice leggibile a chi viene da NeoForge/Forge. Aggiungere Parchment in sviluppo è un miglioramento di leggibilità a costo quasi zero *(inferenza)*, da valutare con le altre parti dello studio.

### 5.2 Rimozione dell'offuscamento: già successa

- **29/10/2025**: Mojang annuncia la rimozione completa dell'offuscamento da Java Edition, con build sperimentali non offuscate accanto alle snapshot.
- **26.1 Snapshot 1 (16/12/2025)**: prima snapshot senza offuscamento; le obfuscation map spariscono dai `.json` di versione.
- **26.1 (24/03/2026)**: prima release stabile non offuscata; nomi originali inclusi nomi di variabili/parametri; file `LICENSE` nel jar; **Java 25 richiesto**. EULA e Usage Guidelines **invariate**.
- Fabric: da 26.1 niente mappings di terzi (Yarn chiuso), Loom in modalità no-remap; per aggiornare una mod a 26.1+ bisogna **prima** passare a Mojang mappings. Il task di migrazione automatica `migrateMappings` **non supporta Kotlin** — un costo concreto, spesso ignorato, della scelta Kotlin per chi parte da Yarn (non è il caso di NPC Life, già Mojmap).

Effetto ecosistema *(inferenza)*: da 26.1 il codice Minecraft si legge come codice normale, crash log leggibili, niente più guerra dei nomi. Chi resta su 1.21.1 (come NPC Life e le grandi mod di contenuto) continua a vivere nel mondo mappings, ma con la bussola già puntata: Mojmap oggi = nomi veri domani, porting meccanico invece che traduzione.

---

## 6. Aggiornamenti di versione Minecraft: la cadenza reale

- Fino a 1.21 (giu 2024): grandi update annuali. Da fine 2024: **game drops** più piccoli, 3–4 l'anno (1.21.4 dic 2024; 1.21.5 mar, 1.21.6 giu, 1.21.9 set, 1.21.11 dic 2025).
- **Dal 2026 numerazione anno.drop**: 26.1 (24/03/2026), 26.2 (16/06), 26.3 (15/09), 26.4 (08/12), hotfix con terzo numero. Non esiste un 1.22.
- Java richiesto: 1.20.5–1.21.11 → **Java 21**; 26.1+ → **Java 25**; 1.18–1.20.4 → 17; ≤1.16.5 → 8.
- Le mod di contenuto grandi **non** inseguono i drop: a fine 2026 Create/Ars/MineColonies/Cobblemon/Botania(ufficiale) sono su 1.21.1 o 1.20.1, mentre Sodium/Iris/Fabric API coprono 26.x in fretta. Si formano **versioni LTS di fatto** (1.12.2, 1.16.5, 1.20.1, ora 1.21.1) dove vivono i modpack.
- Implicazione *(inferenza)*: per NPC Life la strategia ecosistema-coerente è **finire e stabilizzare su 1.21.1** (dove sono utenti, pack e mod compagne), tenendo il codice Mojmap e con confini puliti verso le API loader, così che il salto a una 26.x/27.x futura sia un porting, non una riscrittura. Inseguire ogni drop con NPC complessi significherebbe spendere il budget in manutenzione invece che in intelligenza.

---

## 7. Documentazione e tutorial per linguaggio

- **Java**: documentazione ufficiale Fabric (docs.fabricmc.net, versionata per release Minecraft, inclusa la guida porting/mappings) e NeoForge (docs.neoforged.net), wiki Fabric, template ufficiali, migliaia di tutorial video/testo, esempi in ogni grande repo. Ogni problema NPC (Brain, Goal, pathfinding, networking, datagen) ha precedenti Java da leggere.
- **Kotlin**: pagina ufficiale Fabric "Using Kotlin with Fabric" (avverte: presuppone conoscenza Java/JVM/Gradle; niente Mixin in Kotlin), FLK mantenuto sotto FabricMC, esempi reali (Cobblemon). Documentazione sufficiente, ma **ogni tutorial Minecraft va tradotto mentalmente da Java** e gli esempi NPC-specifici in Kotlin sono rari *(inferenza)*.
- **Scala/Ruby/Python/Groovy-script**: documentazione = pagina dell'adapter + wiki del progetto ospite (KubeJS wiki, SmartBrainLib wiki, GroovyScript wiki). Nessun percorso didattico "fai una mod NPC in X": si impara leggendo il codice dell'adapter.
- **Datapack/mcfunction/GLSL**: documentazione vanilla e community abbondante (Minecraft Wiki), indipendente dal linguaggio del nucleo.
- Trappola trasversale: i tutorial Fabric pre-2025 sono Yarn; quelli Forge pre-2023 sono pre-split. Filtrare per mappings e loader prima di copiare codice *(inferenza operativa)*.

---

## 8. Librerie AI / pathfinding e infrastruttura rilevanti

- **Vanilla Brain + Sensor + MemoryModule** (villager, piglin, warden…): il sistema "per mob complessi" di Mojang, potente ma criptico. **Vanilla Goal** (la maggior parte dei mob): più semplice, meno componibile.
- **SmartBrainLib** (Tslat): riscrive/ottimizza il Brain vanilla — gestione automatica memory type, sensori configurabili, behaviour estensibili con callback/cooldown, modifica a runtime; Fabric/Forge/NeoForge, lato server, wiki su GitHub, usato da Advent of Ascension. È la libreria AI di riferimento dell'ecosistema; è Java e si consuma da Java/Kotlin.
- **GeckoLib**: animazioni/modelli (JSON), **non** AI. Spesso confusa: una mod NPC può volere entrambe (SmartBrainLib per il cervello, GeckoLib o renderer vanilla per il corpo). NPC Life usa skin vanilla: GeckoLib è opzionale, non un vincolo di linguaggio.
- **Pathfinding**: non esiste una libreria pathfinding dominante separata; le mod usano la navigazione vanilla (`PathNavigation`, node evaluator) estendendola, o scrivono la propria (Ars Nouveau ha un suo package pathfinding; MineColonies e Millénaire hanno logiche proprie di movimento/lavoro). Baritone è un mod client di pathfinding per il giocatore, non una libreria da incorporare in NPC server *(conoscenza generale, non verificata in questa ricerca)*.
- **Architectury API**: strato comune Fabric/NeoForge (eventi, registry, networking, `@ExpectPlatform`), template con `common/fabric/neoforge`. È la via standard al multi-loader senza duplicare; FTB e KubeJS la usano. Costo: dipendenza runtime in più e API che insegue due loader.
- **Sinytra Connector + Forgified Fabric API**: fa girare molte mod Fabric dentro NeoForge (test automatico dic 2026: 352/400 mod compatibili alla trasformazione, con falsi positivi possibili). Tutte le build sono **beta**; gli autori Fabric non devono ricevere bug report da Connector. Utile agli utenti dei pack, **non** un sostituto di una build NeoForge nativa se NPC Life volesse quel pubblico.
- **Fabric Language Kotlin / Kotlin for Forge / Scalable Cat's Force / Fabric Language Ruby**: i "language adapter" sono essi stessi mod-libreria da installare: ogni linguaggio non-Java aggiunge un anello alla catena di compatibilità e di aggiornamento a ogni versione Minecraft.

---

## 9. Collaboratori e assunzioni

- Pool generale (JetBrains Developer Ecosystem 2025, 24.534 sviluppatori, dato riportato da fonte secondaria): **Java linguaggio primario per il 33%, Kotlin per l'8%**. Stack Overflow 2025: Java usato dal ~29% dei professionisti. Kotlin cresce per scelta (soddisfazione), ma la base Java resta ~4×.
- Pool modding specifico *(inferenza)*: ancora più sbilanciato. Chi ha già scritto una mod, un addon o un port è quasi certamente Java; i kotlinisti Minecraft esistono (Cobblemon e scena Fabric) ma sono una minoranza; Scala/Ruby/Python-modder sono rarità singole, spesso l'autore stesso dell'adapter.
- Esempi di scala team: Create >265 contributor; MineColonies team volontario pluriennale con librerie proprie; FTB è un'azienda (CLA, licenze restrittive). Le mod civiltà/NPC che sopravvivono hanno **comunità**, e la comunità si recluta nel linguaggio che già conosce.
- Per un progetto che Alex guida con agenti AI e possibili collaboratori umani futuri *(inferenza)*: Java massimizza sia la revisione umana sia la quantità di esempi su cui gli agenti possono ancorarsi; Kotlin è difendibile e moderno ma restringe entrambi; gli altri linguaggi trasformano ogni collaboratore in un apprendista del tuo stack unico.

---

## 10. Compatibilità modpack e pubblicazione Modrinth/CurseForge

- **Dichiarazione dipendenze**: entrambe le piattaforme gestiscono dipendenze required/optional per file (loader, versione Minecraft, lato client/server). Fabric API è una dipendenza "gratis" socialmente: ce l'hanno tutti. FLK/Kotlin for Forge, Architectury, SmartBrainLib, GeckoLib sono dipendenze normali ma vanno dichiarate e versionate: ogni pack che include NPC Life deve includerle, e ogni aggiornamento Minecraft aspetta che si aggiornino loro.
- **Dove vive il pubblico**: Fabric e i pack leggeri stanno soprattutto su **Modrinth**; Forge/NeoForge e i grandi pack storici hanno profondità su **CurseForge** (JEI/Create hanno ~7× download CurseForge vs Modrinth secondo rilevazioni 2026; Fabric API/Sodium il contrario). Pubblicare su entrambe è la norma per le mod grandi.
- **Multi-loader**: tre modelli reali — (a) port separato con team separato (Create Fabric), (b) codice comune + glue (Architectury: FTB, KubeJS; Cobblemon con build doppia), (c) jar universale (MCA Reborn 1.20.1). Tutti costano più di un loader solo; (b) è il modello sostenibile per un team piccolo, ma va deciso **prima** che il codice si leghi alle API di un loader *(inferenza)*.
- **Compatibilità in pack**: una mod NPC tocca entità, chunk, worldgen, loot, ricette, comandi: i conflitti veri sono con altre mod di villaggi/NPC (MCA, MineColonies, Millénaire), mod di ottimizzazione entità e mod che riscrivono AI/pathfinding. Il linguaggio non cambia questo rischio; lo cambiano namespace propri, datapack/tag invece di override, config per disattivare sistemi, e niente Mixin invasivi su classi condivise *(inferenza)*.
- **Scripting come compatibilità**: esporre in futuro un'API dati (JSON culture/dialoghi/professioni) o hook KubeJS è il modo in cui le mod grandi si fanno integrare dai pack senza fork. Millénaire lo faceva con file di testo 15 anni fa; è ancora la mossa giusta *(inferenza)*.

---

## 11. Opzioni per NPC Life alla luce dell'ecosistema (senza presupporre Java)

| Opzione | Composizione | Pro ecosistema | Contro ecosistema |
|---|---|---|---|
| **A. Java + dati** | Nucleo Java, contenuto NPC in JSON/datapack propri, resource JSON | Allineata a tutte le grandi mod civiltà; docs, esempi, collaboratori massimi; zero dipendenze linguaggio | Verbosità Java (mitigabile con Java 21: record, sealed, pattern matching) |
| **B. Kotlin + Java Mixin + dati** | Logica Kotlin, Mixin/entrypoint Java, FLK/Kotlin for Forge | Provata da Cobblemon a grande scala; linguaggio più espressivo per macchine a stati/DSL comportamentali *(inferenza)* | Dipendenza runtime obbligatoria; tutorial da tradurre; `migrateMappings` non supporta Kotlin; pool più piccolo |
| **C. Java nucleo + scripting utente** | A + API JS (KubeJS addon) o Lua in-game in un secondo momento | Integrazione modpack; feature di gameplay | Da fare dopo, non come fondazione: è superficie API da mantenere |
| **D. Java/Kotlin + kernel nativo Rust** | Solo un modulo puro (es. utility AI/pathfinding) via JNI con fallback JVM | Prestazioni potenziali su kernel isolato | Build multi-OS, crash nativi, complessità distribuzione: solo con misura alla mano |
| **E. Scala/Ruby/Python/Groovy nucleo** | Adapter terzi o interpreti | Originalità; Ruby/Python didattici | Ecosistema quasi inesistente per mod complesse: niente esempi NPC, niente collaboratori, dipendenze fragili. **Sconsigliata come nucleo** |
| **F. Solo datapack/mcfunction** | JSON + comandi vanilla | Nessun loader, massima compatibilità vanilla | Impossibile per NPC con memoria, famiglie, economia, pathfinding serio: è un altro prodotto |

**Lettura ecosistema (da integrare con le parti 1,2,4,5 dello studio):** la scelta reale è tra **A e B**, con C come estensione futura e D come ottimizzazione eventuale e misurata. In entrambe A e B, la quota data-driven (culture, professioni, dialoghi, piani) è la lezione più importante delle mod civiltà storiche — più del linguaggio del motore. Restare su Fabric 1.21.1 + Mojang mappings è coerente con dove vivono oggi grandi mod e modpack; un eventuale secondo loader (NeoForge) si prepara con confini puliti, non si improvvisa dopo.

---

## Fonti

Loader, conteggi, versioni:
- https://www.linenide.com/docs/guides/fabric-vs-neoforge-vs-forge
- https://howtomodminecraft.com/minecraft-forge-vs-fabric
- https://cloudfive.fr/en/guide-fabric-ou-neoforge-minecraft
- https://modtorch.com/blog/fabric-vs-forge-vs-neoforge/
- https://tech-insider.org/modrinth-vs-curseforge-minecraft-mods-2026/
- https://ebssystems.co/wiki/minecraft-neoforge.html
- https://www.gameserverkings.com/knowledge-base/minecraft/updating-your-server-version/
- https://mcbuildgrid.com/guides/minecraft-versions

Mappings e deobfuscazione:
- https://wiki.fabricmc.net/tutorial:mappings
- https://docs.fabricmc.net/1.21.11/develop/porting/mappings/
- https://parchmentmc.org/faq.html
- https://minecrafthub.io/articles/minecraft-java-obfuscation-removal
- https://www.windowscentral.com/gaming/minecraft/mojang-studios-is-removing-obfuscation-from-minecraft-java-edition
- https://winbuzzer.com/2025/10/30/minecraft-to-remove-code-obfuscation-boosting-its-massive-modding-community-xcxwbn/

Grandi mod e linguaggi:
- https://en.wikipedia.org/wiki/Create_(video_game_mod)
- https://gittrend.io/repo/CaffeineMC/sodium
- https://github.com/orgs/FTBTeam/repositories
- https://github.com/Vazkii/Botania/
- https://github.com/baileyholl/Ars-Nouveau
- https://github.com/orgs/ldtteam/repositories?type=all
- https://www.curseforge.com/minecraft/mc-mods/millenaire/files/all
- https://www.curseforge.com/minecraft/mc-mods/minecraft-comes-alive-reborn/files/9112422
- https://cobblemon.org/guides/installation
- https://wiki.fabricmc.net/tutorial:kotlin
- https://fabriclanguagekotlin.org/

Altri linguaggi e ibridi:
- https://modgrid.org/mod/scalable-cats-force
- https://www.curseforge.com/minecraft/mc-mods/groovyscript
- https://wiki.latvian.dev/books/kubejs/export/pdf
- https://www.tweaked.cc/
- https://www.curseforge.com/minecraft/mc-mods/pycraft
- https://modrinth.com/mod/python-mod
- https://modrinth.com/mod/fabric-language-ruby
- https://github.com/AcademyCraft-Dev-Team/AcademyCraft-Reborn
- https://mineuniverse.net/mod/ferricoxide
- https://guide.astroworldmc.com/how-to-create-datapack-minecraft
- https://minecraft.pl/en/shaders
- https://Minecraft.wiki/w/Add-on

Librerie e compatibilità:
- https://www.curseforge.com/minecraft/mc-mods/smartbrainlib
- https://docs.architectury.dev/api/getting-started/setup/
- https://connector.sinytra.org/faq
- https://minecrafthub.io/articles/run-fabric-mods-on-neoforge-sinytra-connector

Pool sviluppatori:
- https://gumbel.dev/reference/research-10-language-adoption-and-ecosystem
- https://www.secondtalent.com/resources/domain-java-statistics/
