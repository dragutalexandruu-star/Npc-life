# QA conflitti Minecraft — NPC Life (Fabric 1.21.1)

Data: 2026-12-18 · Ambito: tutto `src/main/java/it/alex/npclife/**` (core + `family/` + `economy/`) e `src/client/**`.
Metodo: lettura integrale del core, lettura delle parti `family`/`economy` che toccano API Minecraft/NBT,
confronto con firme Mojang mappings 1.21.1, documentazione Fabric API e comportamento vanilla noto/verificato sul web.
**Nessuna modifica a `src/`**: qui ci sono solo rischi e snippet correttivi per il coordinatore.

---

## 0. Verdetto preliminare: mappings e versioni (da segnalare ad Alex)

| Voce | Valore reale nel progetto | Nota |
|---|---|---|
| Mappings | **Mojang ufficiali** — `mappings loom.officialMojangMappings()` in `build.gradle` | **Non è Yarn**, anche se Alex ha detto Yarn. Tutto il codice usa nomi Mojang (`PathfinderMob`, `ServerLevel`, `CompoundTag`, `ResourceLocation.fromNamespaceAndPath`, `interactAt`, `addAdditionalSaveData`…). Esempi/tutorial Fabric in Yarn (`PathAwareEntity`, `ServerWorld`, `NbtCompound`, `Identifier.of`, `interactMob`, `writeCustomDataToNbt`) **non compilano** in questo progetto: vanno tradotti. Viceversa, non "convertire" il codice in Yarn senza cambiare anche `build.gradle`. |
| Minecraft | 1.21.1 (`gradle.properties`) | |
| Fabric Loader | 0.16.9 | `fabric.mod.json` dichiara `>=0.16.0`: ok. |
| Fabric API | 0.114.0+1.21.1 | Ma `fabric.mod.json` dichiara `"fabric-api": "*"`: accetta anche una Fabric API per un'altra versione di MC (poi è Fabric API stessa a rifiutare, con messaggio confuso). Meglio dichiarare un minimo reale. |
| Loom | 1.7.3 | Vecchio ma coerente con 1.21.1. |
| Java | 21 (`release = 21`) | Corretto per 1.21.1. |
| Mixins | **Nessuno** | Ottimo per compatibilità: nessun conflitto mixin con Sodium/Lithium/ecc. |
| Source set | `splitEnvironmentSourceSets()` | Corretto: il renderer sta in `src/client`, in `src/main` non ci sono import `net.minecraft.client.*` (verificato). Su server dedicato il client entrypoint non viene caricato. |
| `fabric.mod.json` minecraft | `"~1.21.1"` | **Rischio**: nella semantica Fabric `~1.21.1` ammette anche 1.21.2…1.21.x, dove diverse API usate qui cambiano (SpawnEggItem, nomi attributi senza prefisso `generic.` da 1.21.2, `SavedData.Factory` in versioni successive, ecc.). Finché non è testata su altre versioni, restringere a 1.21.1 esatta. |
| `settings.gradle` | `rootProject.name` assegnato due volte (`modid`, poi `npc-life`) | Innocuo (vince l'ultimo), ma è residuo del template: pulire. |
| `family/` + `economy/` | **Non collegati**: nessuna referenza da `NpcEntity`/`CampManager`/`NpcLifeMod` | Sono librerie pure + NBT in attesa degli hook (`integrazione_*.patch.md`). I rischi sotto li riguardano "quando verranno collegati", salvo dove indicato. |

---

## 1. I 10 rischi più importanti (sintesi)

1. **CRASH in combattimento — manca `Attributes.ATTACK_DAMAGE`.** `createAttributes()` aggiunge solo MAX_HEALTH, MOVEMENT_SPEED, FOLLOW_RANGE. `Mob.doHurtTarget()` legge `getAttributeValue(ATTACK_DAMAGE)`; se l'attributo non è nel supplier, `AttributeMap.getValue` lancia `IllegalArgumentException: Can't find attribute minecraft:generic.attack_damage`. Appena un NPC armato e in salute arriva a portata di un `Monster` (di giorno, vicino al player), il tick dell'entità esplode → crash del server/mondo. Inoltre il modificatore di danno della spada in mano viene ignorato perché l'istanza attributo non esiste. **Correzione in §4.1.**
2. **Duplicazione oggetti in `collectNearbyDrops` + furto dei drop del player.** `addToInventory` usa `SimpleContainer.addItem(copy)`: se entra solo una parte, la parte entrata resta nell'inventario NPC, il metodo ritorna `false`, il drop a terra **non** viene ridotto né scartato → al think successivo l'NPC copia di nuovo: duplicazione. In più raccoglie *qualsiasi* `ItemEntity` entro 2.5 blocchi senza controllare pickup delay/owner/età: ruba drop del player (anche da morte), oggetti lanciati, e perfino il pagamento/merce appena droppati da `EconomyService.playerTrade` quando l'inventario del player è pieno. **§4.2.**
3. **`getHeight`/`getBlockState`/`setBlock` in chunk non caricati → caricamento/generazione chunk a sorpresa.** `CampManager.surfaceSpot` fa la cosa giusta (`hasChunkAt` prima), ma `NpcEntity` no: `wanderNear` (raggio fino a 40), `findFreeSpotNearHome` (12–20), `buildHouse`, `startMining` e soprattutto `tickMigration` (`getHeight` a **128 blocchi** da casa) chiamano `level.getHeight/getBlockState/setBlock` senza guardia. In `ServerLevel` queste chiamate caricano (e se serve generano) il chunk: lag spike, generazione di mondo lontano, pathfinding verso chunk non entity-ticking dove l'NPC si congela. **§4.3.**
4. **`interactAt` bypassa `Mob.mobInteract`: niente guinzaglio, niente name tag.** In vanilla `Entity.interact` chiama prima `interactAt`, poi `mobInteract` (dove stanno leash, name tag, spawn egg). L'override restituisce sempre `CONSUME`/`SUCCESS`, quindi leash e targhetta non funzionano mai, e qualunque mod che si aspetta il comportamento `Mob` standard resta tagliata fuori. **§4.4.**
5. **Persistenza totale + categoria CREATURE = accumulo illimitato.** Il costruttore chiama sempre `setPersistenceRequired()`: gli NPC non despawnano mai (nemmeno quelli da spawn naturale/uovo/comando) e **non contano nel mob cap** CREATURE (cap vanilla ~10 per area player). Con spawn naturale attivo o tanti campi, gli NPC si accumulano per sempre, ognuno con casa, costruzioni e think periodico. È una scelta di design per i campi, ma va limitata a quelli. **§3.3.**
6. **Griefing/bypass protezioni con `setBlock`/`destroyBlock` diretti.** `buildHouse` sovrascrive il pavimento (`y-1`) senza controllo (distrugge blocchi/casse del player, contenuto perso), `buildSmallThing`/campo convertono erba in sentiero e piazzano blocchi dentro eventuali basi (il controllo "niente campi vicino a NPC" non vede villaggi, POI, basi player), il mining distrugge log/pietra/minerali piazzati dal player (basta >6 blocchi dal centro campo). `setBlock(...,3)` e `destroyBlock` non passano da eventi player: **bypassano claim/protezioni** (FTB Chunks & co.) e la gamerule `mobGriefing`. **§3.6.**
7. **Forceload senza proprietà: può spegnere i forceload del player e restare orfano.** `setChunkForced(cx,cz,false)` rimuove il chunk dall'insieme forzato vanilla condiviso: se il player (o un'altra mod) aveva forzato lo stesso chunk con `/forceload`, la mod glielo spegne. Il registry salva solo un booleano, non raggio né quali chunk erano già forzati: se `forceLoadRadiusChunks` cambia tra un avvio e l'altro, i chunk del vecchio raggio restano forzati per sempre (e restano forzati anche rimuovendo la mod, perché i forced chunk sono dati vanilla del mondo). **§4.5.**
8. **Casa = posizione del falò, e routine solo Overworld ma NPC liberi di cambiare dimensione.** `home` è il centro campo, dove `buildSmallCamp` piazza un `CAMPFIRE` acceso: di notte l'NPC naviga *dentro* il falò (danno da fuoco, path type DANGER_FIRE che può far fallire il path). Inoltre comando `/npc spawn`, `/npc camp` e spawn egg funzionano in Nether/End, e un NPC può entrare in un portale: lì `home` (BlockPos senza dimensione), ciclo giorno/notte (`getDayTime`), heightmap e registry (solo Overworld) perdono senso. **§3.7, §4.6.**
9. **SavedData: `setDirty()` è responsabilità del chiamante e la lista campi cresce senza limite.** `CampRegistry` chiama `setDirty()` correttamente nei suoi metodi, ma espone `camps()` mutabile: quando `economy`/`family` muteranno `BusinessData`/campi da fuori, senza `setDirty()` le modifiche si perdono al riavvio (salvataggio solo se dirty). Nessun campo versione nel NBT, nessuna dimensione nel `Camp`, scansioni lineari (`campNear`, `isTooCloseToExistingCamp`, `applyForceloads`) su una lista che cresce a ogni campo per sempre. **§3.5.**
10. **Non è un villager e non usa il Brain: metà dei sistemi vanilla lo ignora.** `PathfinderMob` + goal selector minimale (Float/Look/RandomLook) + logica manuale in `tick()`: zombie/illager/raid non lo bersagliano (cercano `AbstractVillager`/`Player`), niente POI/letti/lavoro vanilla, niente gossip/reputazione/prezzi villager, niente golem a difesa, niente conversione zombie. Va bene se è voluto, ma "villaggio vivo" e "raid sul campo" non emergeranno da soli; e il `moveTo` richiamato a ogni think (10 tick) contro i goal di sguardo produce ricalcoli di path continui e testa che scatta. **§3.1–3.2.**

---

## 2. Tabella API → rischio → correzione

Legenda gravità: 🔴 crash/perdita/duplicazione · 🟠 comportamento rotto/griefing · 🟡 fragile/compatibilità futura · 🟢 corretto (verificato).

### 2.1 Registrazione, Fabric API, bootstrap

| API / uso nel codice | Rischio | Correzione |
|---|---|---|
| 🟡 `FabricEntityTypeBuilder.create(...).dimensions(...).trackRangeBlocks(64).trackedUpdateRate(3).build()` (`NpcLifeMod`) | `FabricEntityTypeBuilder` è **deprecata già in Fabric API per 1.21** (a favore del builder vanilla, che in 1.21.1 ha già tracking range/update interval). Funziona in 0.114.0+1.21.1, ma è la prima cosa che si rompe al porting. `trackRangeBlocks(64)` = 4 chunk; default vanilla `clientTrackingRange` = 5 chunk, `updateInterval` = 3 (quindi la chiamata è quasi ridondante). | Usare `EntityType.Builder` vanilla (§4.7). Se si resta su Fabric builder, almeno sapere che è deprecato. |
| 🟠 `EntityDimensions.scalable(0.6f, 1.95f)` | Hitbox alta 1.95 ma modello player alto ~1.8: colpi "a vuoto" sopra la testa, eye height di default 0.85×1.95 ≈ 1.66 (sguardo più alto del modello). Porte 2 blocchi: passa, ma con `SCALE` >1 (o gradini/lintel) resta incastrato. | `sized(0.6f, 1.8f)` come il player, o dichiarare `eyeHeight(1.62f)` esplicito. |
| 🟢 `Registry.register(BuiltInRegistries.ENTITY_TYPE/ITEM, ResourceLocation.fromNamespaceAndPath(...), ...)` | Firma corretta 1.21.1. Registrazione in inizializzatore statico della classe mod: funziona perché la classe viene caricata da Fabric Loader; ma se un'altra mod referenzia `NpcLifeMod.NPC` prima, forza la registrazione fuori tempo. Accettabile, pattern comune. | — |
| 🟢 `new SpawnEggItem(NPC, 0x3B7A3B, 0xE8C39E, new Item.Properties())` | Costruttore corretto **in 1.21.1** (cambia in 1.21.2+). | Non portare il codice 1:1 su 1.21.2+. |
| 🟢 `FabricDefaultAttributeRegistry.register(NPC, NpcEntity.createAttributes())` | Corretto; va chiamato prima che l'entità venga creata: in `onInitialize` va bene. | — (ma vedi ATTACK_DAMAGE, §2.2) |
| 🟢 `ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.SPAWN_EGGS)` | Corretto. | — |
| 🟡 `BiomeModifications.addSpawn(BiomeSelectors.foundInOverworld(), CREATURE, NPC, 1, 1, 2)` | Firma corretta. `foundInOverworld()` include oceani/fiumi/grotte (lush, dripstone) e mushroom fields: con `checkMobSpawnRules` (vedi sotto) possono nascere NPC in posti assurdi, tutti persistenti e con casa lì. Chiamato solo se config attiva all'avvio: cambiare config a runtime non ha effetto (va detto all'utente). | Selettore più stretto (es. `BiomeSelectors.tag(BiomeTags.IS_OVERWORLD)` + esclusioni, o categoria `BiomeSelectors.categories(...)`) e/o persistenza solo per NPC da campo. |
| 🟢/🟡 `SpawnPlacements.register(NPC, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mob::checkMobSpawnRules)` | Firma corretta 1.21.1 (`SpawnPlacementTypes` plurale è il nome Mojang 1.21.1). `Mob::checkMobSpawnRules` è il predicato generico: blocco sotto valido per lo spawn, **nessun controllo luce/bioma/superficie** come `Animal.checkAnimalSpawnRules` (erba + luce). Senza spawn naturale attivo è quasi inerte; con spawn naturale attivo è permissivo. Nota: `SpawnPlacements.register` sovrascrive silenziosamente eventuali registrazioni di altre mod per lo stesso tipo. | Predicato proprio: erba/terra sotto, `canSeeSky`, luce diurna — o riusare `Animal::checkAnimalSpawnRules` se si vuole comportamento "animale da superficie". |
| 🟡 `CommandRegistrationCallback.EVENT` + `Commands.literal("npc")` | Firma corretta. Ma il literal `npc` è generico: altre mod con `/npc` si fondono/confliggono in Brigadier in modo imprevedibile. `getPlayerOrException()` fa fallire il comando da console/command block. Permesso 2 corretto per spawn/camp. Nessun controllo dimensione (vedi rischio 8). | Literal `npclife` (o mantenere `npc` sapendo del rischio), guardia Overworld, messaggio d'errore pulito se non c'è un player. |
| 🟢 `ServerTickEvents.END_SERVER_TICK.register(...)` | Corretto. Attenzione solo allo stato statico (`tickCounter`, `LAST_ANCHOR`): in singleplayer, chiudendo e riaprendo un altro mondo nella stessa JVM, mappa e contatore sopravvivono → ancore di un altro mondo, leak lento per UUID player mai rimossi al logout. | Pulire `LAST_ANCHOR` su `ServerPlayConnectionEvents.DISCONNECT` e/o `ServerLifecycleEvents.SERVER_STOPPED`. |
| 🟢 `FabricLoader.getInstance().getConfigDir()` + properties | Corretto. La config viene riscritta a ogni avvio: commenti manuali dell'utente nel file vengono persi (comportamento da documentare). Valori clampati: bene. | — |
| 🟡 Renderer client: `MobRenderer` + `HumanoidModel(ModelLayers.PLAYER)` + texture `textures/entity/villager/villager.png` | Firme corrette (`EntityRendererRegistry.register`, `HumanoidArmorLayer` con inner/outer, `ItemInHandLayer` con `context.getItemInHandRenderer()`). Ma la texture villager **non ha il layout UV del modello player** (naso, braccia unite, testa diversa): risultato visivo sbagliato (faccia/arti sfalsati), non un crash. Ombra fissa 0.5 non segue `SCALE` in modo garantito. | Texture 64×64 in layout player (Steve/Alex) propria della mod in `assets/npclife/textures/entity/npc.png`; verificare ombra con scala bambino. |
| 🟡 `fabric.mod.json`: `environment: "*"`, `depends.fabric-api: "*"`, `minecraft: "~1.21.1"` | Vedi §0. Inoltre manca `suggests`/dichiarazioni di incompatibilità: non servono ora (nessun mixin), ma la versione MC va ristretta. | `"minecraft": "1.21.1"` (esatta) finché non testato altrove; `"fabric-api": ">=0.114.0+1.21.1"` o equivalente. |

### 2.2 Entità, attributi, AI, navigazione

| API / uso | Rischio | Correzione |
|---|---|---|
| 🔴 `createAttributes()` senza `ATTACK_DAMAGE`; `doHurtTarget(hostile)` in `tickCombat` | Crash `Can't find attribute minecraft:generic.attack_damage` al primo colpo a segno (vedi rischio 1). `Mob.createMobAttributes()` **non** include ATTACK_DAMAGE (lo aggiungono `Monster.createMonsterAttributes` e le singole entità). | §4.1. |
| 🟠 `MOVEMENT_SPEED 0.32` + speed modifier `moveTo(...,0.6–1.1)` | 0.32 è già veloce (player 0.1, zombie 0.23; il villager ha 0.5 ma i suoi goal usano modifier ~0.5). Con modifier 0.9–1.1 (migrazione/fuga) l'NPC corre molto più del player che cammina: inseguimenti/fughe innaturali, path che "taglia" curve e cade dai dirupi. | Base ~0.25 e modifier ≤0.8, oppure base villager-like 0.5 con modifier 0.45–0.65. Tarare in gioco. |
| 🟠 `FOLLOW_RANGE 48` + `moveTo` a 128 blocchi (migrazione), casa lontana >48 | La lunghezza massima del path è legata al follow range: target a 128 blocchi → path troncato/fallito, `isDone()` subito true, e `tickMigration` ricalcola in loop (con `getHeight` lontano, rischio 3). Stesso problema per "torna a casa" se l'NPC è stato spinto/leash-ato lontano. Il valore di ritorno di `moveTo` viene ignorato ovunque. | Migrazione a tappe (target intermedi ≤32 blocchi nella direzione scelta, senza `getHeight` lontano); controllare il boolean di `moveTo` e avere un fallback (teleport solo se fuori vista, o rinuncia). |
| 🟠 `getNavigation().moveTo(...)` richiamato a ogni think (~10 tick) anche a target invariato | Ogni `moveTo` ricalcola il path da zero: costo CPU (pathfinding è la voce AI più cara, anche con Lithium) e movimento a scatti, specie con `wanderNear` che con probabilità 1/4 cambia target a path in corso. | Ricordare l'ultimo target; `moveTo` solo se target cambiato o `navigation.isDone()` (§4.8). |
| 🟡 Goal selector: solo `FloatGoal(0)`, `LookAtPlayerGoal(8)`, `RandomLookAroundGoal(9)`; nessuna `targetSelector` | Firme costruttori corrette. Ma: niente `PanicGoal` (quando colpito non fugge, se non per la logica combat diurna vicino al player), niente `AvoidEntityGoal`, niente goal di attacco (il combattimento è manuale e solo di giorno/vicino), gli sguardi competono con la navigazione manuale (testa che scatta mentre cammina). `tick()` override invece di `customServerAiStep()`: la logica gira anche quando vanilla salterebbe l'AI (es. entità "no AI" via NBT `NoAI:1b` — il flag vanilla **non** ferma la logica custom in `tick()`, sorpresa per chi usa comandi/datapack). | Spostare la logica in `customServerAiStep()` (rispetta `NoAI`), aggiungere almeno `PanicGoal` e valutare goal veri per wander/ritorno a casa (`MoveTowardsRestrictionGoal` + `setRestrictCenter(home, radius)` esiste in `Mob`). |
| 🟢 `GroundPathNavigation.setCanOpenDoors(true)/setCanPassDoors(true)` + `setPathfindingMalus(DOOR_WOOD_CLOSED, 0)` | API corrette. Conseguenze vanilla da sapere: apre porte di legno ma **non le richiude** (zombie possono seguire dentro), porte di ferro restano invalicabili (serve redstone), cancelli/recinzioni restano ostacoli, trapdoor malus di default -1 (invalicabile). | Se le case NPC avranno porte, valutare chiusura dietro di sé o porte che si richiudono (pressure plate/redstone) — ma attenzione a non intrappolare villager/player. |
| 🟡 Malus pathfinding di default per il resto | `PathType` di default: acqua costosa ma attraversabile (nuota lento, può annegare sotto ghiaccio/ ninfee: `FloatGoal` aiuta solo in superficie), fuoco/lava/danger evitati ma non proibiti in assoluto, cactus/berry bush/campfire danneggiano al passaggio, farmland calpestabile in caduta, uova di tartaruga distruttibili, pressure plate/tripwire attivati camminandoci (redstone!). Polvere di neve: affonda senza stivali in cuoio. | Impostare malus espliciti per DANGER_FIRE/FIRE/LAVA se si vuole sicurezza; accettare/documentare il resto come "vita vera". |
| 🟠 `level.getNearestPlayer(this, dist)` per LOD/saluti | Include player in creativa (ok) — verificare in gioco il comportamento con spettatori per la firma usata; in ogni caso un player spettatore vicino tiene l'NPC in LOD "vicino" e può ricevere saluti/messaggi. `greetNearbyPlayer` manda chat a **un** player ogni 5 minuti per NPC: con 10 NPC in un campo sono 10 messaggi ravvicinati quando arrivi (ognuno ha il suo cooldown). | Filtro `!player.isSpectator()` dove serve; cooldown di saluto condiviso per campo, non per NPC. |
| 🟠 `level.getEntitiesOfClass(Monster.class/NpcEntity.class/ItemEntity.class, box.inflate(16–48))` | Corretto ma: cubo (non sfera), include entità sopra/sotto (grotte sotto il campo contano come "popolazione"/"ostili"), `Monster` include enderman neutrali e creeper (colpirli li rende ostili; il creeper può esplodere sul campo), scansione ogni 10 tick per NPC in combattimento potenziale. Lithium ottimizza le sezioni entità: aiuta, non risolve la frequenza. | Filtrare per distanza euclidea e linea di vista/altezza; escludere creeper dal "combatti" (fuggi), enderman se non provocato. |
| 🟡 `swing(MAIN_HAND)` + `doHurtTarget` senza cooldown/raggio vanilla | Raggio usato 2.2 blocchi dal centro: con hitbox larghe può colpire attraverso angoli/muri sottili (nessun controllo linea di vista). Danno ogni think (~0.5s) senza attack cooldown: DPS alto appena ATTACK_DAMAGE esisterà (base + spada). | Controllo `hasLineOfSight`, cooldown attacco ~20 tick, raggio coerente con `getMeleeAttackRangeSqr` vanilla. |
| 🟡 `heal(2)`, `playSound`, `sendParticles(HAPPY_VILLAGER)` | Firme corrette. `sendParticles` lato server ok. Mangiare istantaneo senza animazione/tempo: scelta di design, non un bug. | — |
| 🟠 Danni ambientali non gestiti | Nessuna protezione da: falò di casa (rischio 8), cadute (wander su dirupi: pathfinding evita i salti >3 ma la spinta/fuga no), annegamento, fuoco/lava in fuga, fulmini, cramming (`maxEntityCramming` in campo affollato/buca), soffocamento se un blocco viene piazzato sulla testa (anche dalle proprie costruzioni: `buildHouse` non controlla dove stanno gli NPC). Di notte/lontano (`far`) niente eat/combat/fuga: in forceload gli ostili notturni possono sterminare il campo senza reazione. | Almeno: casa offset dal falò, fuga/combattimento anche in LOD lontano se ostile entro pochi blocchi, controllo "nessuna entità nel volume" prima di costruire. |

### 2.3 Spawn, despawn, persistenza, dimensioni

| API / uso | Rischio | Correzione |
|---|---|---|
| 🟠 `setPersistenceRequired()` nel costruttore (tutti gli NPC, sempre) | Niente despawn per distanza (128) né random (32–128), esclusione dal mob cap CREATURE, salvataggio NBT `PersistenceRequired:1b`. Per i campi è voluto; per spawn naturale/uovo/comando crea accumulo permanente (rischio 5). In pacifica resta (non è `Monster`: corretto). | Persistenza solo per NPC da campo/arrivo; decidere esplicitamente per uovo/comando (es. persistente solo se nominato, come vanilla). |
| 🟡 Categoria `MobCategory.CREATURE` | Cap 10/area player condiviso con gli animali: NPC **non** persistenti (se si cambia il punto sopra) ruberebbero cap agli animali e viceversa; ciclo di spawn CREATURE ogni 400 tick. Gli NPC persistenti non contano nel cap ma contano per entity ticking/rendering. | Tenere CREATURE sapendo del cap; alternativa MISC (niente spawn naturale però). |
| 🟡 Spawn da comando/uovo/campo via `NPC.create(level)` + `moveTo` + `addFreshEntity` | Corretto, ma salta `finalizeSpawn` (niente equipaggiamento/difficoltà vanilla — voluto) e non controlla collisione col mondo: `/npc spawn` a +2,+2 può incastrare l'NPC in un muro; spawn campo a raggio 2.5 dal centro può finire nel falò/recinzione. `addFreshEntity` ritorna boolean ignorato (spawn in chunk non entity-ticking = NPC congelato finché il chunk non ticka). | Controllo `level.noCollision(npc)` / posizione libera prima di aggiungere; gestire il boolean. |
| 🟡 Arrivi `maybeArrival`: spawn a 28 blocchi dal centro | Se il player è al campo e guarda in quella direzione, vede apparire il viandante (28 < distanza di rendering tipica). `surfaceSpot` richiede chunk caricato: con simulation distance bassa il punto può essere caricato ma non entity-ticking → viandante congelato a mezz'aria visiva finché non ci si avvicina. Il nuovo arrivato ha sempre job `costruttore` (default del campo `job`; `ensureIdentity` non randomizza il job e `home != null` salta la randomizzazione in `tick`). Stesso per `/npc spawn`. | Spawn fuori vista (distanza/angolo rispetto ai player) o accettare; randomizzare job in `ensureIdentity` se non impostato esplicitamente. |
| 🟡 Migrazione in uscita: `discard()` a >96 blocchi o dopo 12000 tick | `discard` rimuove senza drop/morte: inventario ed equipaggiamento spariscono dal mondo (economia/famiglia: record orfani — partner/dipendente/impresa che punta a un UUID inesistente). Timeout 10 minuti anche se l'NPC è incastrato vicino casa: sparisce davanti al player. | Drop inventario o trasferimento "in viaggio" nel registry; timeout solo se fuori vista di ogni player. |
| 🟡 `Attributes.SCALE` per le fasi di vita (`family/LifeStage`, non ancora applicato) | L'attributo esiste in 1.21.1 (`generic.scale`, range 0.0625–16), è sincronizzato al client e scala hitbox+modello. Ma: applicarlo con `setBaseValue` sovrascrive eventuali modificatori di altre mod e viene salvato in NBT (al cambio fase va riapplicato coerentemente); `STEP_HEIGHT`, reach e velocità **non** scalano da soli (un bambino scala 0.45 con step 0.6 sale gradini interi; `speedFactor` va applicato a parte, senza accumulare modificatori); abbassare `MAX_HEALTH` non clamp-a subito la salute corrente; hitbox che cresce dentro una casa 5×5/porta può soffocare. Renderer: modello e layer armatura scalano col pose stack, ombra da verificare. | Applicare solo al cambio fase (§4.9), con clamp salute e `refreshDimensions()`, spazio libero verificato; modificatore con id stabile invece di `setBaseValue` se si vuole coesistenza con altre mod. |

### 2.4 Inventario, oggetti, interazione, commercio v1

| API / uso | Rischio | Correzione |
|---|---|---|
| 🔴 `addToInventory`: `inventory.addItem(stack.copy())`, ritorna `leftover.isEmpty()` | Inserimento parziale non annullato → duplicazione in `collectNearbyDrops`, perdita silenziosa ovunque il ritorno è ignorato (`ensureIdentity` kit, `equipToolFor`/`equipArmor` vecchio equipaggiamento, rollback in `EconomyService.depositFromNpc/restockFromSupplierNpc` con `new ItemStack(item, amount)` anche >64). | `addToInventory` tutto-o-niente con precalcolo spazio (§4.2); controllare sempre il ritorno. |
| 🟠 `collectNearbyDrops` senza filtri | Vedi rischio 2. Inoltre raccoglie anche oggetti che il player ha appena droppato per un altro player/villager, e svuota i drop di una farm vicina. `canPickUpLoot` vanilla resta false: altre mod/dispenser non gli danno oggetti, ma la raccolta manuale bypassa tutto. | Filtri pickup delay/owner/età + whitelist o solo drop "suoi" (§4.2). |
| 🟠 `consumeItem/countItem` per `Item` soltanto | Ignorano componenti/danno/incantesimi: consuma prima stack incantati/danneggiati, `equipToolFor` consuma un attrezzo (magari incantato) e ne equipaggia uno **nuovo pristine** (`new ItemStack(tool)`): riparazione gratuita + perdita incantesimi. Stesso `equipArmor`. In `ShopInventory.put`, `grow` su uno stack con componenti ne moltiplica il contenuto speciale. | Muovere gli stack veri (split/shrink dello stack scelto) invece di ricrearli per tipo; per il negozio, accettare solo stack "semplici" verificando `stack.getComponentsPatch().isEmpty()` o equivalente. |
| 🟠 `damageToolInHand`: `setDamageValue(+1)` manuale | Bypassa Unbreaking, eventi Fabric di danno oggetto, statistiche; rottura senza drop/animazione vanilla completa. Funziona, ma è fragile rispetto a incantesimi/mod. | `tool.hurtAndBreak(1, this, EquipmentSlot.MAINHAND)` (firma 1.21.1) e lasciare a vanilla rottura/suono. |
| 🟠 Morte: nessuna override `dropCustomDeathLoot`, drop chance equipaggiamento di default | L'inventario `SimpleContainer` (18 slot) **sparisce** alla morte; equipaggiamento droppa solo con probabilità vanilla di default (~8.5% per slot, non garantito) anche se è roba "sua" craftata; XP 0. Per un NPC "player-like" è una perdita secca e incoerente con economia/famiglia. | §4.10: droppare inventario + equipaggiamento, decidere XP. |
| 🟠 `interactAt` override totale; commercio 1 smeraldo → beni dal nulla | Vedi rischio 4. In più: scambio infinito senza scorte/cooldown (fino a integrazione economia) = smeraldo→16 assi/2 ferro/compasso illimitati; in creativa non consuma smeraldo ma dà beni; nessun controllo distanza/linea di vista oltre quello vanilla dell'interazione; messaggi chat hardcoded in italiano (su server internazionale non localizzabili, `Component.literal` invece di `translatable`). | `mobInteract` (§4.4), stock/cooldown (economia), chiavi di traduzione. |
| 🟡 `player.getInventory().add(goods)` poi `player.drop(goods,false)` se pieno | Pattern corretto, ma il drop può essere raccolto subito dall'NPC stesso (rischio 2) o da altri. `held.shrink(1)` sullo stack in mano corretto; in creativa gestito. | Vedi filtri raccolta. |
| 🟡 Kit iniziale `ensureIdentity`: `setItemSlot(MAINHAND, tool)` incondizionato | Sovrascrive un'eventuale arma già in mano (data da comandi/dispenser/altra mod) la prima volta che gira; `kitGiven=true` impostato prima degli inserimenti che possono fallire in silenzio. | Equipaggiare solo se mano vuota; kit solo dopo inserimenti riusciti. |

### 2.5 Chunk, forceload, SavedData, NBT

| API / uso | Rischio | Correzione |
|---|---|---|
| 🟠 `level.setChunkForced(cx,cz,bool)` in `applyForceloads` | Vedi rischio 7. Inoltre: raggio 1 = 3×3 chunk entity-ticking, ma l'esploratore vaga a raggio 40 e il raccoglitore 24 dal centro: escono dai chunk tickanti e si congelano al bordo (la navigazione verso chunk non tickanti non li "sveglia"). `applyForceloads` gira ogni 100 tick su **tutti** i campi anche con forceload disattivato. Ritorno boolean ignorato. | §4.5 (proprietà chunk, raggio salvato); limitare wander entro i chunk forzati quando `far`; uscire presto se nulla da fare. |
| 🟡 Campi generati a 56–88 blocchi dal player | Con render distance alta il campo può apparire in vista (pop-in di tenda/falò/NPC); con simulation distance bassa (≤4 chunk) nasce in chunk caricati ma non entity-ticking: NPC congelati, "scoperta" a 40 blocchi prima che la vita parta. `hasChunkAt` non garantisce chunk FULL/entity-ticking. | Distanza di spawn legata a simulation distance del server; scoperta solo se chunk entity-ticking o player molto vicino. |
| 🟢/🟠 `SavedData.Factory<>(CampRegistry::new, CampRegistry::load, null)` + `level.getDataStorage().computeIfAbsent(FACTORY, "npclife_camps")` + `save(tag, registries)` | Firme corrette 1.21.1; `null` come `DataFixTypes` è accettato (nessun datafixer per dati custom: al cambio versione MC il formato è responsabilità della mod). File in `data/npclife_camps.dat` della dimensione. Rischi: nessun campo `Version` nel NBT; registry per-dimensione ma `Camp` senza dimensione (un `/npc camp` nel Nether crea un registry Nether separato che discovery/forceload, solo Overworld, ignorano); `camps()` espone la lista mutabile → mutazioni senza `setDirty()` perse (rischio 9); load tollera entry malformate creando campi a (0,0,0). | Campo versione + dimensione nel Camp (o guardia Overworld ovunque), incapsulare la lista, `touch()`/`setDirty()` dopo ogni mutazione esterna (§4.11), validazione in load. |
| 🟡 NBT entità: `NpcJob/NpcBuilds/NpcHouses/NpcMigrating/NpcFood/NpcKit/NpcInventory/HomeX/Y/Z` | Prefisso `Npc` evita collisioni con vanilla; ma: `job` stringa non validata (valore ignoto → comportamento da esploratore in alcuni switch, default in altri); `foodLevel/builds/houses` non clampati in load; `home` senza dimensione; timer (`nextThinkTick`, `migrateStartTick`, cooldown saluto) non salvati → al reload think immediato e migrazione che riparte da zero (altri 10 minuti); inventario salvato **senza indice slot** e ricaricato con `addItem` (ordine compattato, stack fusi, eccedenze perse in silenzio) — `ShopInventory` invece salva `Slot` correttamente: allineare. `ItemStack.save(registryAccess)`/`ItemStack.parse(...)`: firme corrette 1.21.1; item di mod rimossa → parse vuoto → oggetto perso senza log. | Clamp/validazione in `readAdditionalSaveData`, slot nell'inventario NPC, log su parse fallito. |
| 🟢 NBT `family` (`FamilyData`, `Affinity`) | Difensivo e ben fatto: reset completo in load, clamp tratti/interessi, cap figli/affinità (24), UUID con `putUUID/hasUUID`, mondo v1 senza chiave gestito. Rischi residui: `ageDays` infinito non clampato sopra (→ anziano), `birthCamp`/partner senza dimensione, riferimenti UUID pendenti dopo morte/migrazione (serve riconciliazione all'integrazione), tick assoluti (`coupleSinceTick` ecc.) confrontati con `gameTime` di una dimensione specifica. | Clamp `ageDays`, riconciliazione riferimenti quando l'entità partner non esiste più. |
| 🟢/🟡 NBT `economy` (`BusinessData`, `ShopInventory`, `NpcEconomyData`) | Clamp anti-denaro-inventato, enum tolleranti, anti-duplicazione smeraldi in magazzino, slot salvati: bene. Rischi: `BusinessData` non è `SavedData` → il `setDirty()` del registry contenitore è responsabilità dell'integrazione (se manca, imprese/saldi/salvataggi si perdono); `lastPlayerTradeTick` non salvato (cooldown azzerato al riavvio: minore); liste dipendenti/prezzi senza cap in load; `ShopInventory.load` con slot duplicati sovrascrive perdendo stack; conteggi stack > maxStack da NBT manomesso restano tali. | `setDirty()` a ogni transazione riuscita; cap in load; sommare invece di sovrascrivere slot duplicati. |
| 🟡 `EconomyService.playerTrade` senza controllo lato/distanza | A differenza di altri metodi non verifica `isClientSide` (il `Player` potrebbe essere client se chiamato dal lato sbagliato) né distanza dal negozio: la garanzia è demandata al chiamante/hook. In creativa consuma smeraldi veri (dichiarato, ma diverso dallo scambio v1: incoerenza percepita). `npcCustomerBuy` toglie merce dal magazzino e **non** la consegna: se il chiamante non la mette nell'inventario cliente, la merce sparisce. `dropStockAt` crea `ItemStack(item, amount)` anche >64: stack fuori specifica (salvataggio/merge imprevedibili). | Controlli dentro il servizio (lato server, distanza), consegna merci dentro la transazione, split in stack ≤ maxStack. |

### 2.6 Blocchi, costruzione, mining, redstone

| API / uso | Rischio | Correzione |
|---|---|---|
| 🟠 `level.setBlock(pos, state, 3)` ovunque | Flag 3 = notifica vicini + sync client: corretto per costruzioni visibili, ma ogni piazzamento scatena update redstone/osservatori/acqua/sabbia cadente e controlli di sopravvivenza dei blocchi vicini. Piazzamenti senza `state.canSurvive(level,pos)`: lanterna su recinzione mancata (in `buildSmallThing` caso 0 usa `&` non `&&`: tenta comunque il secondo piazzamento), fiori/sapling/berry su terreno non adatto, torcia/campfire su supporto che poi viene minato → il blocco poppa come item (o resta fluttuante finché un update non lo sveglia). Stati di default: campfire acceso, lanterna non appesa, slab in basso, berry bush età 0. | `canSurvive` prima di piazzare; `&&` dove il secondo dipende dal primo; stati espliciti dove conta (es. campfire spento di giorno?). |
| 🟠 `buildHouse`: controllo aria 5×5×4, poi pavimento sovrascritto, pareti/vetro/tetto/torcia/banco | Il pavimento a `y-1` **sostituisce** qualsiasi blocco (anche casse/block entity: contenuto distrutto); l'area controllata non include dove stanno NPC/player (soffocamento/spinta); niente controllo chunk caricati ai bordi (rischio 3); casa senza porta vera (varco), senza letto (niente POI/sleep vanilla), tetto slab piatto: neve/pioggia ok, ma mob spawnano sul tetto; vetro a pannelli con connessioni aggiornate dai flag 3. Costo materiali 32 assi forfettario vs blocchi realmente piazzati (~70): economia di costruzione "scontata". | Controllare anche il pavimento (solo erba/terra sostituibili), entità nel volume, chunk; costo coerente o dichiarato. |
| 🟠 `buildSmallCamp`: falò, tronchi, banco, **cassa**, recinzione+lanterna, tenda lana, hay block, sentiero | Cassa fisica vuota ma apribile dal player: se l'economia la userà come marcatore negozio, il player può metterci/toglierci roba (confusione/duplicazione percepita; `ShopInventory` dichiara giustamente che la cassa non è la fonte di verità — ma il player non lo sa). Tenda in lana + hay + falò: infiammabile (`fireTick`), fulmine/creeper = campo in fiamme. Sentiero converte erba anche di un prato curato dal player. Nessun controllo villaggio/struttura/base (solo NPC entro 40): può nascere addosso a un villaggio o dentro una base recintata se il terreno è erba e cielo libero. | Cassa marcata/locked o niente cassa finché non serve; controllo POI villaggio (`level.getPoiManager()` / presenza villager) e strutture; materiali tenda meno infiammabili o accettare il rischio "vita vera". |
| 🟠 Mining: `level.destroyBlock(mineTarget, true, this)`, ricerca `BlockTags.LOGS`/stone/coal/iron entro 16 da casa, `distSqr(home) > 36` | Distrugge anche blocchi piazzati dal player (tronchi di una casa a >6 blocchi dal centro campo, minerali esposti in una miniera a cielo aperto); `destroyBlock` emette game event (sculk sensor/shrieker, warden), update redstone, caduta sabbia/ghiaia, può innescare TNT vicina; drop calcolati con loot table e attrezzo in mano: senza piccone giusto stone/minerali **non droppano** ma il blocco si rompe comunque (perdita); tempo di rottura `hardness*30` ignora tipo attrezzo/efficienza (legno con piccone veloce quanto con ascia); target non rivalidato per proprietà (se il player sostituisce il blocco, l'NPC mina quello nuovo); tronchi Nether (stem) sono in `BlockTags.LOGS` ma `countLogs` non li conta. `mobGriefing=false` non lo ferma. | Whitelist più stretta + controllo "blocco naturale" impossibile in vanilla: almeno distanza da costruzioni, rispetto `mobGriefing` se si vuole coerenza vanilla, attrezzo richiesto verificato prima di rompere, rivalidazione target a ogni colpo. |
| 🟡 Redstone in generale | NPC che cammina attiva pressure plate, tripwire, string, target; piazzare/rompere blocchi aggiorna circuiti adiacenti; porte aperte e non richiuse cambiano circuiti a porta; campfire/lanterna non sono sorgenti redstone ma la luce cambia spawn ostili intorno al campo (bene) e crescita colture. Nessun uso diretto di API redstone nel codice: rischio solo indiretto/comportamentale. | Documentare; se i campi devono essere "sicuri", luce sufficiente è già un effetto collaterale positivo. |
| 🟡 `Heightmap.Types.MOTION_BLOCKING_NO_LEAVES` per wander/build/mine/spot | In foresta la Y cade sopra il tronco (le foglie sono escluse, il tronco no): spot rifiutati o target di wander in cima agli alberi; sopra tetti/recinzioni la Y è sul tetto (poi il controllo terreno spesso rifiuta: bene); in grotta `getHeight` dà la superficie, non il pavimento della grotta. | Per wander usare la Y del pathfinding/`getHeight` solo come stima e lasciare che `moveTo` fallisca pulito; per build va bene così com'è con i controlli terreno. |

### 2.7 Dimensioni, villager, raid, gossip, trading vanilla

| Tema | Comportamento vanilla vs NPC Life |
|---|---|
| Nether/End | Nessuna guardia dimensione in comando/uovo/portale. Nel Nether: `getDayTime` non rappresenta un ciclo giorno/notte utile, heightmap e "superficie" sono il tetto/void, mining cerca stone/coal/iron quasi assenti, i tronchi sono stem, il registry campi è un altro file, discovery/forceload non girano. Nell'End: rischio caduta nel void, drago. Correzione minima §4.6 (`canUsePortal` false + guardie comando) finché il design è Overworld-only. |
| Villager/Brain/POI | L'NPC non è `AbstractVillager`, non ha Brain, non reclama letti/banchi/campane, non dorme, non si riproduce vanilla, non condivide cibo, non fa gossip. Il banco da lavoro del campo non è un workstation POI (lo smithing table sì): un villager vicino non lo reclamerà come lavoro. Se in futuro si vuole integrazione villager vera, è un cambio di classe base con costi alti (Brain, schedule, offerte) — da decidere consapevolmente, non per accumulo. |
| Raid | I raid nascono intorno a villaggi (POI letti) con Bad Omen: un campo NPC non è un villaggio, non scatena raid e non viene difeso/bersagliato come tale. Gli illager in raid cercano villager/player/golem; l'NPC li attacca solo via `tickCombat` (sono `Monster`) e può farsi uccidere; la barra raid/vittoria non lo considera. |
| Gossip/reputazione/prezzi | Nessun effetto: uccidere/ commerciare con NPC non cambia prezzi villager, e viceversa. L'economia custom (reputazione impresa) è separata: ok se dichiarato. |
| Trading vanilla | Nessuna `MerchantOffers`/GUI: scambio custom a click. Niente sconti, niente lock offerte, niente XP commercio. Coerente con v1/v2 senza GUI, ma i giocatori si aspettano la GUI villager: valutare almeno messaggi chiari (già presenti). |
| Ostili che bersagliano l'NPC | Zombie/scheletri/illager non lo scelgono come target primario (non è player/villager/golem): l'NPC è relativamente sicuro finché non colpisce per primo (poi `HurtByTargetGoal` di molti mostri lo rende target). Creeper: target player; se colpito dall'NPC può innescarsi sul campo. Enderman neutrale finché non provocato/guardato (l'NPC non "guarda" come un player: niente aggro da sguardo). |
| Golem/animali | Iron golem non lo difende; lupi/gatti non interagiscono; animali non lo seguono con cibo in mano (niente goal). Api/vespe: se l'NPC mina un log con nido, le api possono aggrarsi su chi rompe (entity passata a `destroyBlock`). |

---

## 3. Note di comportamento vanilla rilevanti (dettaglio)

### 3.1 Goal selector vs logica manuale
Vanilla ticka goal/target selector ogni tick in `Mob.serverAiStep` (con ottimizzazioni Lithium). La logica in `NpcEntity.tick()` gira **dopo** `super.tick()` e solo ogni ~10/100 tick (LOD): tra un think e l'altro, Float/Look/RandomLook continuano a girare anche per NPC "lontani" in forceload — il LOD risparmia la logica custom, non l'AI vanilla. `LookAtPlayerGoal` scansiona player vicini a intervalli propri. Se si vuole LOD vero, i goal di sguardo andrebbero disattivati/gestiti per distanza o sostituiti da logica nel think.

### 3.2 Pathfinding
`GroundPathNavigation` crea path entro il follow range, con nodi su griglia e malus `PathType`. Richiamare `moveTo` sullo stesso target ricalcola; `moveTo(entity, speed)` insegue aggiornando. Porte: `canOpenDoors` fa aprire le porte di legno lungo il path (interazione fisica col blocco, udibile, redstone-update), nessuno le richiude. Acqua: `canFloat` di default per `PathfinderMob` + `FloatGoal`: nuota in superficie, lento; correnti lo spingono; sotto ghiaccio annega. Salti: scende salti contenuti, evita cadute alte nel path ma non nelle fughe/spinte.

### 3.3 Despawn/persistenza/cap
Regole Java 1.21.1: despawn istantaneo oltre la distanza di despawn della categoria (128 per CREATURE/MONSTER) e random tra 32 e 128 dopo inattività, **solo** se `removeWhenFarAway` è true; `persistenceRequired` (o nome da name tag, o `requiresCustomPersistence`) lo rende false ed esclude dal cap. In pacifica despawnano i `Monster`, non gli NPC. Nei chunk non entity-ticking non despawna nulla: è congelato, non rimosso. La scelta attuale (sempre persistente) è coerente coi campi, eccessiva per spawn naturale/uovo.

### 3.4 Chunk/entity ticking e simulation distance
Le entità tickano solo in chunk entity-ticking (intorno ai player entro simulation distance, o forzati). Chunk "caricati" per rendering non bastano: NPC visibile ma congelato è possibile ai bordi. Il forceload 3×3 rende entity-ticking il quadrato centrale (con propagazione ticket ai vicini a livelli inferiori): wander oltre ~24 blocchi dal centro esce dalla zona viva. `hasChunkAt` dice solo che il chunk esiste in memoria, non che ticka.

### 3.5 SavedData
`DimensionDataStorage.computeIfAbsent` crea/carica una volta per dimensione; il salvataggio avviene su autosave/chiusura **solo se dirty**. `setDirty()` va chiamato a ogni mutazione che deve sopravvivere. Dati custom senza `DataFixTypes`: nessun upgrade automatico tra versioni MC. Il nome file deriva dalla chiave (`npclife_camps`): cambiarla in futuro = perdere i dati vecchi se non si migra.

### 3.6 Blocchi piazzati/rimossi da codice
`setBlock`/`destroyBlock` sono operazioni "mondo", non "player": niente eventi di break/place del player, niente controllo claim, niente statistiche, ma sì update vicini, game event (vibrazioni), loot table (per `destroyBlock` con drop) e block entity rimossa col contenuto se si sovrascrive. È il motivo per cui costruzione/mining NPC vanno trattati come griefing potenziale in multiplayer con protezioni.

### 3.7 Dimensioni e tempo
`getDayTime()` è per-dimensione e legato al ciclo luce; Nether/End hanno tempo fisso visivo. `getGameTime()` è monotono per dimensione. Usare `dayTime % 24000` per routine ha senso solo in Overworld con `doDaylightCycle` attivo: con ciclo fermo l'NPC resta bloccato nella fase corrente (giorno eterno = lavora sempre; notte eterna = resta a casa). Dormire (player) salta la notte: la routine notturna viene saltata, coerente con "niente catch-up".

---

## 4. Snippet correttivi precisi (Mojang mappings 1.21.1)

### 4.1 Attributi: aggiungere ATTACK_DAMAGE (fix crash)
```java
public static AttributeSupplier.Builder createAttributes() {
    return PathfinderMob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 20.0)
            .add(Attributes.MOVEMENT_SPEED, 0.25)   // era 0.32: vedi §2.2
            .add(Attributes.FOLLOW_RANGE, 48.0)
            .add(Attributes.ATTACK_DAMAGE, 2.0)     // OBBLIGATORIO per doHurtTarget
            .add(Attributes.ATTACK_KNOCKBACK, 0.0); // gia' in createMobAttributes, esplicito ok
}
```
Nota: con la spada in mano il modificatore dell'arma si somma alla base (spada di legno +4 → ~6 danni/colpo): valutare base 1.0 e cooldown attacco.

### 4.2 Inventario tutto-o-niente + raccolta drop sicura
```java
/** true solo se TUTTO lo stack entra; altrimenti non muta nulla. */
public boolean addToInventory(ItemStack stack) {
    if (stack.isEmpty()) return true;
    int space = 0;
    for (int i = 0; i < inventory.getContainerSize(); i++) {
        ItemStack s = inventory.getItem(i);
        if (s.isEmpty()) space += Math.min(stack.getMaxStackSize(), inventory.getMaxStackSize());
        else if (ItemStack.isSameItemSameComponents(s, stack))
            space += Math.max(0, Math.min(s.getMaxStackSize(), inventory.getMaxStackSize()) - s.getCount());
    }
    if (space < stack.getCount()) return false;
    ItemStack leftover = inventory.addItem(stack.copy());
    return leftover.isEmpty(); // garantito dal precalcolo
}
```
```java
private void collectNearbyDrops(ServerLevel level) {
    for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class,
            this.getBoundingBox().inflate(2.5))) {
        if (drop.hasPickUpDelay()) continue;          // appena droppato: non rubare
        if (drop.getAge() < 100) continue;            // dai tempo al player (5s)
        ItemStack stack = drop.getItem();
        if (!stack.isEmpty() && addToInventory(stack)) {
            drop.discard();
        }
    }
}
```
(`ItemEntity.hasPickUpDelay()` e `getAge()` esistono in 1.21.1. Valutare anche whitelist di item utili e controllo owner se si vuole essere più stretti.)

### 4.3 Mai toccare chunk non caricati
```java
private boolean chunkLoaded(BlockPos pos) {
    return this.level().hasChunkAt(pos);
}
// In wanderNear/findFreeSpotNearHome/startMining/buildHouse/tickMigration:
// prima di getHeight/getBlockState/setBlock su pos fuori dal chunk corrente:
if (!chunkLoaded(target)) return; // o scegli un altro target
```
Per la migrazione: target intermedi entro 24–32 blocchi nella direzione di fuga, mai `getHeight` a 128 blocchi:
```java
double angle = Math.atan2(this.getZ() - home.getZ(), this.getX() - home.getX());
int x = (int) Math.round(this.getX() + Math.cos(angle) * 24);
int z = (int) Math.round(this.getZ() + Math.sin(angle) * 24);
if (!level.hasChunkAt(new BlockPos(x, 0, z))) { /* aspetta o discardi fuori vista */ return; }
int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
this.getNavigation().moveTo(x + 0.5, y, z + 0.5, 0.8);
```

### 4.4 Interazione via `mobInteract` (leash/name tag salvi)
```java
@Override
protected InteractionResult mobInteract(Player player, InteractionHand hand) {
    ItemStack held = player.getItemInHand(hand);
    // Lascia a vanilla guinzaglio, targhetta, spawn egg, ecc.
    if (held.is(Items.LEAD) || held.is(Items.NAME_TAG)) {
        return super.mobInteract(player, hand);
    }
    if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
    if (this.level().isClientSide()) return InteractionResult.SUCCESS;
    // ... logica saluto/scambio esistente ...
    return InteractionResult.CONSUME;
}
// Rimuovere l'override interactAt (o lasciarlo ritornare PASS).
```
Se invece il design vuole **niente leash**: `@Override public boolean canBeLeashed() { return false; }` (firma 1.21.1 senza argomenti) e documentarlo.

### 4.5 Forceload con proprietà
Salvare nel `Camp` (e in NBT) raggio usato e chunk già forzati da altri prima di forzare; allo spegnimento, liberare solo i chunk forzati da noi:
```java
// prima di forzare (cx,cz):
boolean alreadyForced = level.getForcedChunks().contains(ChunkPos.asLong(cx, cz));
// memorizzare alreadyForced per chunk nel registry; in spegnimento:
if (!alreadyForced) level.setChunkForced(cx, cz, false);
```
(`ServerLevel.getForcedChunks()` ritorna `LongSet` in 1.21.1; serve import `net.minecraft.world.level.ChunkPos`.) Salvare anche `forcedRadius` nel Camp per poter ripulire il raggio vecchio se la config cambia.

### 4.6 Overworld-only esplicito
```java
// In NpcEntity: niente portali finche' il design e' solo Overworld
@Override
public boolean canUsePortal(boolean allowVehicles) {
    return false;
}
// In NpcLifeMod comando camp/spawn e CampManager.trySpawnCampNear:
if (level.dimension() != Level.OVERWORLD) return false; // o messaggio all'utente
```
Verificare la firma esatta di `canUsePortal` sul jar 1.21.1 al momento dell'integrazione (è cambiata tra versioni).

### 4.7 Registrazione entità senza builder deprecato
```java
public static final EntityType<NpcEntity> NPC = Registry.register(
        BuiltInRegistries.ENTITY_TYPE,
        ResourceLocation.fromNamespaceAndPath(MOD_ID, "npc"),
        EntityType.Builder.of(NpcEntity::new, MobCategory.CREATURE)
                .sized(0.6f, 1.8f)
                .clientTrackingRange(4)   // chunk: 4*16 = 64 blocchi, come trackRangeBlocks(64)
                .updateInterval(3)
                .build("npclife:npc"));   // in 1.21.1 build(String) vuole l'id per DFU
```

### 4.8 Navigazione senza ricalcoli continui
```java
private BlockPos lastNavTarget;
// ...
private void moveTowards(BlockPos target, double speed) {
    if (target.equals(lastNavTarget) && !this.getNavigation().isDone()) return;
    lastNavTarget = target.immutable();
    this.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, speed);
}
```

### 4.9 Applicare una LifeStage (quando family verrà collegata)
```java
private void applyStage(LifeStage stage) {
    var scale = this.getAttribute(Attributes.SCALE);
    if (scale != null) scale.setBaseValue(stage.scale);
    var health = this.getAttribute(Attributes.MAX_HEALTH);
    if (health != null) {
        health.setBaseValue(stage.maxHealth);
        if (this.getHealth() > stage.maxHealth) this.setHealth((float) stage.maxHealth);
    }
    var speed = this.getAttribute(Attributes.MOVEMENT_SPEED);
    if (speed != null) speed.setBaseValue(0.25 * stage.speedFactor);
    this.refreshDimensions();
}
```
Chiamare solo al cambio fase e dopo il load NBT (gli attributi salvati possono non coincidere con la fase ricalcolata). Verificare spazio libero prima di crescere.

### 4.10 Drop alla morte
```java
@Override
protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
    super.dropCustomDeathLoot(level, source, recentlyHit);
    for (int i = 0; i < inventory.getContainerSize(); i++) {
        ItemStack s = inventory.getItem(i);
        if (!s.isEmpty()) this.spawnAtLocation(s.copy());
    }
    inventory.clearContent();
}
```
Firma `dropCustomDeathLoot(ServerLevel, DamageSource, boolean)` = 1.21.1 (verificare sul jar: è cambiata in 1.21). Per l'equipaggiamento, decidere drop chance esplicite invece del default ~8.5%.

### 4.11 SavedData: versione + dirty esplicito
```java
// CampRegistry.save: tag.putInt("Version", 1);
// Dopo QUALSIASI mutazione esterna (economy/family):
registry.setDirty(); // setDirty() e' pubblico in SavedData
```
Meglio ancora: metodi del registry per le mutazioni (come `markDiscovered`) che chiamano `setDirty()` internamente, e `camps()` che ritorna vista non modificabile.

### 4.12 Piazzamenti sicuri
```java
private boolean placeIfAir(ServerLevel level, BlockPos pos, BlockState state) {
    if (!level.hasChunkAt(pos)) return false;
    if (!level.getBlockState(pos).isAir()) return false;
    if (!state.canSurvive(level, pos)) return false;
    return level.setBlock(pos, state, 3);
}
```

---

## 5. Compatibilità mod comuni

Nessun mixin proprio e solo API Fabric pubbliche: la superficie di conflitto è bassa. Restano i comportamenti indiretti.

| Mod | Lato | Conflitto atteso | Note / cosa testare |
|---|---|---|---|
| Sodium | Client | Nessuno noto | Sostituisce rendering chunk, non entità. Testare solo che texture/modello NPC si vedano (il problema UV villager/player è indipendente da Sodium). Non va sul server. |
| Iris (+ shader) | Client | Nessuno noto | Shader su entità/nome sopra la testa/particelle `HAPPY_VILLAGER`: verificare leggibilità nameplate e ombre con scala bambino. Richiede Sodium compatibile. |
| Lithium | Client+server | Nessuno noto, anzi aiuta | Ottimizza AI/pathfinding/entity storage: i `getEntitiesOfClass` e i path frequenti costano meno. Testare: apertura porte lungo il path, comportamento ai bordi chunk, scansioni ostili. Lithium non cambia la semantica vanilla per design: se qualcosa si rompe solo con Lithium, è un bug nostro di timing/assunzioni. |
| FerriteCore | Client+server | Nessuno | Deduplica blockstate/modelli in memoria; nessun effetto su logica NPC. |
| EntityCulling | Client | Solo visivo | Salta il rendering di entità occluse: NPC dietro muri/tenda possono sparire/riapparire ai bordi di visibilità; nameplate inclusa. Con hitbox scala 0.45 (bebè) il culling può essere più aggressivo. Nessun effetto server. |
| Fabric API (altre versioni) | Entrambi | 🟡 | Il codice usa API stabili (biome, command, tick, item group, renderer, attributi). `FabricEntityTypeBuilder` deprecata è il punto fragile. Dichiarare in `fabric.mod.json` la versione minima reale invece di `"*"`. |
| Mod di claim/protezione (FTB Chunks ecc.) | Server | 🟠 Bypass | Costruzione/mining via `setBlock/destroyBlock` non passano dai controlli player: gli NPC possono costruire/minare in claim altrui. Se il target include multiplayer con claim, serve un controllo esplicito o un fake-player con permessi — decisione di design, non fix banale. |
| Mod villager/NPC (MCA, Guard Villagers, ecc.) | Entrambi | Basso | Entità diversa, nessun registro condiviso; possibili doppioni di literal comando `/npc` (vedi §2.1) e competizione per spawn CREATURE cap se non persistenti. |
| Mod che modificano attributi/scala (Pehkui ecc.) | Entrambi | 🟡 | `setBaseValue(SCALE/MOVEMENT_SPEED)` sovrascrive valori di altre mod; preferire modificatori con id proprio (§4.9 nota). |
| Datapack/gamerule | Server | Comportamentale | `mobGriefing=false` non ferma costruzione/mining NPC; `doMobSpawning=false` non ferma campi/arrivi (spawn manuale); `doDaylightCycle=false` congela la routine; `maxEntityCramming` può uccidere NPC ammassati; `keepInventory` irrilevante. Documentare per chi ospita un server. |

---

## 6. Checklist di verifica in gioco (per il coordinatore, dopo i fix)

1. NPC armato vicino a zombie di giorno → combatte senza crash, danno ragionevole, cooldown.
2. Drop a terra con inventario NPC quasi pieno → nessuna duplicazione; drop del player appena lanciato → non rubato.
3. Campo in forceload, player lontano 10 minuti → NPC vivi, nessuno congelato al bordo chunk, nessuno sterminato senza reazione.
4. `/forceload` manuale sullo stesso chunk del campo, poi spegnere `forceLoadCamps` → il forceload manuale resta.
5. Guinzaglio e name tag su NPC → funzionano (o rifiuto esplicito da design).
6. Uccidere un NPC → inventario/equipaggiamento droppati, niente sparizioni.
7. `/npc camp` nel Nether, NPC spinto in portale → rifiuto/comportamento definito, nessun campo fantasma.
8. Salvare e riaprire il mondo dopo transazioni economia/mutazioni registry → dati presenti (test `setDirty`).
9. Spawn naturale attivo, esplorazione lunga → conteggio NPC sotto controllo, nessun accumulo in oceano/grotta.
10. Con Sodium+Iris+Lithium+FerriteCore+EntityCulling (versioni 1.21.1) → avvio pulito, NPC visibili, porte aperte lungo i path, nessun errore in log.
11. Casa costruita vicino a base player → nessun blocco del player distrutto/sovrascritto.
12. Notte al campo → NPC non stanno nel falò, non prendono danno da fuoco.

---

## 7. Fonti e riferimenti usati

- Codice del progetto: `build.gradle`, `gradle.properties`, `fabric.mod.json`, tutto `src/main/java/it/alex/npclife/**`, `src/client/**` (letti integralmente il core; `family`/`economy` nelle parti che toccano Minecraft/NBT).
- Documentazione Fabric API (javadoc `FabricEntityTypeBuilder`: deprecata già nelle build per 1.21) — https://maven.fabricmc.net/docs/fabric-api-0.100.1+1.21/net/fabricmc/fabric/api/object/builder/v1/entity/FabricEntityTypeBuilder.html
- Mapping 1.21.1 `SpawnPlacements` / `EntityType.Builder` (firme `register`, `clientTrackingRange`, `updateInterval`, `build(String)`) — https://mappings.xhyrom.dev/1.21.1/net/minecraft/world/entity/spawnplacements · https://mappings.mcio.dev/1.21.1/net/minecraft/world/entity/EntityType$Builder.html
- Regole despawn/persistenza/mob cap vanilla — https://en_mcwiki.dev.weirdgloop.org/w/Despawn
- Attributi: `ATTACK_DAMAGE` assente sui passivi, crash se letto senza istanza; `SCALE` range/sync — documentazione Fabric "Entity Attributes" e wiki attributi.
- Le firme marcate "verificare sul jar" (`canUsePortal`, `dropCustomDeathLoot`) sono quelle cambiate tra 1.20.5–1.21.1: da confermare con `javap`/IDE sul classpath Loom prima dell'integrazione, perché in questa sessione non era presente un jar Minecraft locale già scaricato.
