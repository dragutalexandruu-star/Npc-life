# Ricerca piattaforma — scelta per la mod NPC Life

## Raccomandazione
- **Minecraft Java Edition 1.21.1** + **Fabric Loader 0.16.9** + **Fabric API 0.114.0+1.21.1**
- **Java 21** (richiesto da Minecraft 1.21.x)
- **Fabric Loom 1.7-SNAPSHOT**, Gradle 8.10.2, mappings ufficiali Mojang
- Template di partenza: repository ufficiale `FabricMC/fabric-example-mod`, branch `1.21.1`
  (https://github.com/FabricMC/fabric-example-mod/tree/1.21.1) — clonato e verificato in questa sessione;
  il branch aggiornato indicava loader 0.20.1 / loom 1.19-SNAPSHOT / Fabric API 0.116.19+1.21.1,
  ma per la prima build si è fissata la toolchain classica e collaudata dell'epoca 1.21.1
  (loader 0.16.9, loom 1.7, API 0.114.0) per ridurre le variabili.
- Riferimenti versioni: https://fabricmc.net/develop

## Perché 1.21.1 e Fabric
- 1.21.1 è la versione "lunga" più usata dai modder della generazione 1.21: documentazione,
  esempi e Fabric API maturi; gli NPC richiedono entity/AI custom, dove Fabric è leggero e stabile.
- Fabric vs NeoForge/Forge: Fabric ha API piccole e chiare per entità, spawn, comandi e rendering;
  NeoForge è ottimo per mod grandi/tech, Forge è in declino. Per un primo NPC autonomo Fabric è la via più semplice.
- Java 21: nella VM non era installato; scaricato JDK Temurin 21 portabile da Adoptium
  (https://adoptium.net) in `.tools/`, senza sudo. Verificato: `openjdk 21.0.13.1 Temurin`.

## Stato build in questa VM (onesto)
La compilazione Gradle **non è riuscita in questa VM**: il daemon Gradle (provate versioni 9.8.2 e 8.10.2)
si avvia ma il client perde la connessione (`Could not receive a message from the daemon` / broken pipe),
anche con daemon in foreground e senza proxy. È un limite dell'ambiente sandbox, non un errore del codice
(la build non arriva nemmeno a scaricare Minecraft/compilare). Su un PC normale:
`gradlew build` (Windows: `gradlew.bat build`) con Java 21 installato.
