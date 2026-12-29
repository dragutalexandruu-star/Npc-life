package it.alex.npclife;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;

import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import it.alex.npclife.family.Affinity;
import it.alex.npclife.family.ChildhoodInterests;
import it.alex.npclife.family.CreativeGenius;
import it.alex.npclife.family.FamilyConfig;
import it.alex.npclife.family.FamilyData;
import it.alex.npclife.family.FamilyRules;
import it.alex.npclife.family.Genealogy;
import it.alex.npclife.family.LifeStage;
import it.alex.npclife.brain.BaseKnowledge;
import it.alex.npclife.brain.CombatPolicy;
import it.alex.npclife.brain.ExperienceMemory;
import it.alex.npclife.brain.GoalKind;
import it.alex.npclife.brain.SpatialMemory;
import it.alex.npclife.brain.WaterNavigation;
import it.alex.npclife.objective.BuildRules;
import it.alex.npclife.objective.ChestRoutineRules;
import it.alex.npclife.objective.LeaderBoard;
import it.alex.npclife.objective.ReservationBoard;
import it.alex.npclife.objective.StandingOrders;
import it.alex.npclife.objective.VitalityTimer;
import it.alex.npclife.trade.TradeService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import it.alex.npclife.culture.CultureService;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.economy.NpcEconomyData;
import it.alex.npclife.economy.PriceCatalog;

/**
 * NPC autonomo v2: nome, mestiere, casa, famiglia (eta'/coppia/figli/interessi/
 * geni creativi) ed economia (portafoglio, impresa, datore di lavoro).
 * Routine: giorno lavora/esplora/costruisce piccole cose, sera torna a casa,
 * notte riposa. Saluta il player vicino e scambia 1 smeraldo con un prodotto
 * del suo mestiere (click destro con smeraldo in mano).
 */
public class NpcEntity extends PathfinderMob {
    private static final String[] NAMES = {
            "Marco", "Giulia", "Luca", "Sofia", "Alessandro", "Chiara", "Matteo", "Elena",
            "Davide", "Francesca", "Simone", "Valentina", "Andrea", "Martina", "Fabio", "Laura"};
    private static final String[] JOBS = {"costruttore", "raccoglitore", "mercante", "esploratore"};
    /** Costo reale casa 5x5 in assi: pavimento 25 + pareti 42 + tetto a lastre 13
     *  + tavolo da lavoro 4. Finestre/giaciglio/torcia solo se ha gli item veri. */
    private static final int HOUSE_PLANK_COST = 84;
    /** Velocita' base adulto (attributo). Era 0.32: con i modificatori di
     *  navigazione 0.6-1.2 l'NPC correva quasi sempre, anche a passeggio.
     *  0.27 + modificatori calmi 0.55-0.8 = camminata; urgenti 1.05-1.15
     *  restano sopra zombie/scheletro (0.23-0.25) per poter fuggire.
     *  Eta': LifeStage.speedFactor scala questa base (bebe' 0.55x,
     *  bambino 0.85x, teen 0.95x, anziano 0.75x) in applyLifeStage. */
    private static final double BASE_MOVEMENT_SPEED = 0.27;

    // --- Animazioni vanilla-style (ambito animazioni) ---
    // Un solo byte sincronizzato dice al client quale posa procedurale
    // applicare nel modello (NpcModel): niente pacchetti extra, il byte
    // viaggia solo quando l'azione cambia. Camminata/testa/swing/oggetto
    // in mano restano quelli vanilla di HumanoidModel + lookControl.
    public static final int ANIM_NONE = 0;
    public static final int ANIM_WORK = 1;      // costruisce/pianta/crafta/condivide
    public static final int ANIM_MINE = 2;      // colpisce tronco/pietra
    public static final int ANIM_ATTACK = 3;    // colpisce un ostile
    public static final int ANIM_EAT = 4;       // cibo vero in mano, mano alla bocca
    public static final int ANIM_WAVE = 5;      // saluta il player
    public static final int ANIM_CELEBRATE = 6; // festa/gioco bambini/crescita
    public static final int ANIM_REST = 7;      // notte a casa, testa china
    private static final EntityDataAccessor<Byte> DATA_ANIM_ACTION =
            SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.BYTE);
    /** Zaino sulle spalle visibile (gruppo commercio tra biomi). */
    private static final EntityDataAccessor<Boolean> DATA_BACKPACK =
            SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.BOOLEAN);
    public static final int CARAVAN_NONE = 0;
    public static final int CARAVAN_OUT = 1;    // andata verso l'altro villaggio
    public static final int CARAVAN_RETURN = 2; // ritorno a casa

    private String job = null; // null = non impostato: ensureIdentity lo assegna a caso
    private BlockPos home = null;
    private int buildsDone = 0;
    private long lastGreetTick = -100000;
    private long nextThinkTick = 0;
    private long nextBuildTick = 0;
    private int housesBuilt = 0;
    // --- Player-like: inventario, fame, azione in corso ---
    private final SimpleContainer inventory = new SimpleContainer(18);
    private int foodLevel = 16; // 0-20 come un player
    private BlockPos mineTarget = null;
    private String mineKind = null;
    private long mineStartTick = 0;
    private double mineProgress = 0;
    private BlockPos mineStandPos = null;   // cella in piedi validata (LOS+path)
    private long lastMineTick = -1;
    private long mineStuckSince = -1;
    private long mineActiveTicks = 0;       // solo tick in tickMining: notte/fuga non consumano timeout
    private final Map<BlockPos, Long> mineBlacklist = new HashMap<>(); // transiente
    // Difesa giro1 (transienti): minaccia attiva, strafe, riparo, allarme
    private UUID combatThreatId = null;
    private long combatUntilTick = 0;
    private long nextReflexTick = 0;
    private int strafeSign = 1;
    private long nextStrafeFlipTick = 0;
    private boolean threatWasDrawing = false;
    private BlockPos shelterPos = null;
    private UUID shelterThreatId = null;
    private long shelterUntilTick = 0;
    private long alertCooldownTick = 0;
    private long nextMeleeTick = 0;
    private long pendingCollectUntilTick = 0; // aspetta che il pickup delay dei drop scada
    private long nextHungerTick = 0;          // fame lenta nel tempo (persistito)
    private long lastTradeTick = -100000;     // cooldown scambio v1 con smeraldi
    private boolean timersJittered = false;   // jitter timer a spawn/reload (transiente)
    private boolean deathDropped = false;     // drop morte una sola volta
    private long nextActionTick = 0;
    private long nextCraftTick = 0;
    private long nextCombatScanTick = 0;
    private boolean kitGiven = false;
    private boolean migrating = false;      // ha deciso di partire: cammina via dal campo
    // --- Commercio tra biomi: gruppo con zaini (TradeService) ---
    private int caravanPhase = CARAVAN_NONE;
    private BlockPos caravanDest = null;    // campo di destinazione corrente
    private BlockPos caravanHome = null;    // campo di partenza
    private String caravanCargoItemId = ""; // merce nello zaino (solo capo gruppo)
    private UUID caravanGroupId = null;     // identita' gruppo viaggio (persistita)
    private boolean caravanLeader = false;  // solo il capo scambia/conta la rotta
    private long caravanStartTick = -1;     // timeout viaggio (persistito)
    private long migrateStartTick = -1;     // persistito: il timeout sopravvive al reload
    private double migrateAngle = Double.NaN; // direzione di partenza (persistita)
    private long nextMigrationCheckTick = 0;
    // --- Famiglia: eta'/relazioni/geni/interessi (design_famiglia.md) ---
    private final FamilyData family = new FamilyData();
    private final Affinity affinity = new Affinity();
    private final NpcBrainComponent brain = new NpcBrainComponent();
    private LifeStage appliedStage = null;   // scala gia' applicata (transiente)
    private long lastAgeTick = -1;           // ultimo tick di invecchiamento (transiente)
    private long nextFamilyDayTick = -1;     // controllo sociale giornaliero sfalsato
    private long nextPlayTick = 0;           // prossima sessione di gioco (minori)
    private long lastSocialTick = -100000;   // ultima serata al falo' conteggiata
    // --- Economia v2: portafoglio, tratto imprenditoriale, datore di lavoro ---
    private final NpcEconomyData economyData = new NpcEconomyData();
    private long nextEconomyTick = 0;
    /** Ritmo di vita (transiente, non in NBT): 1 = normale. Nei campi
     *  pre-generati non ancora scoperti vale preDiscoverySpeedFactor
     *  (default 0.15): pensiero e timer di lavoro scalati, tetti bassi.
     *  Ricalcolato a ogni pensiero dal registro campi (home = centro campo),
     *  cosi' scoperta/nascita/reload non possono lasciarlo stantio. */
    private double lifeSpeedFactor = 1.0;
    // --- Fluidita' movimento (transienti, mai in NBT) ---
    /** Passo personale 0.93-1.07 dall'UUID: stabile tra reload, niente
     *  marcia sincronizzata del campo intero. */
    private final double paceFactor;
    private Vec3 navTargetPos = null;        // ultima meta posizione richiesta
    private UUID navTargetEntityId = null;   // ultima meta entita' richiesta
    private Vec3 navEntityPosAtIssue = null; // dove stava l'entita' alla richiesta
    private double navTargetSpeed = 0.0;     // modificatore velocita' desiderato
    private double easedNavSpeed = 0.0;      // modificatore applicato, con rampa
    private long lastNavIssueTick = -100000; // ultimo pathfinding vero
    private long navBackoffUntilTick = 0;    // anti-ripetizione stessa meta
    private long nextWanderTick = 0;         // pausa naturale tra due passeggiate
    private Vec3 stuckCheckPos = null;       // watchdog incastro (finestra progresso)
    private long nextStuckCheckTick = 0;
    private long stuckWindowStartTick = 0;
    private double stuckWindowGoalDist = Double.MAX_VALUE;
    private Vec3 stuckWindowTarget = null;
    // --- Acqua/barche (transienti, mai in NBT: cio' che deve sopravvivere
    // al reload e' l'esperienza in ExperienceMemory, gia' persistita) ---
    private WaterNavigation.SwimAction swimAction = WaterNavigation.SwimAction.NONE;
    private Vec3 swimTarget = null;       // uscita/meta impegnata (niente ripensamenti)
    private Vec3 swimFinalGoal = null;    // meta finale oltre l'acqua
    private Vec3 swimEntryPos = null;     // dove e' entrato in acqua
    private Vec3 swimSidestepTarget = null;
    private long swimSidestepUntilTick = 0;
    private long swimStartTick = -1;
    private long swimLastProgressTick = 0;
    private double swimBestDist = Double.MAX_VALUE;
    private double swimEstimatedWidth = 0;
    private int swimSidestepCount = 0;
    private long eyeUnderwaterSinceTick = -1;
    private Vec3 detourWaypoint = null;   // rotta di terra dopo fallimento in acqua
    private Vec3 detourFinalGoal = null;
    private long detourUntilTick = 0;
    private int waterFailureCount = 0;    // di sessione: scala l'offset del detour
    private long boatPassengerSinceTick = -1;
    private boolean boatTrapRecorded = false;
    private BlockPos boatSafeShore = null;
    private Vec3 boatExitGoal = null;     // meta conservata mentre e' in barca
    private long nextBoatShoreScanTick = 0;
    /** Viaggio in barca voluto (craft/posa/guida propri, o compagno sul
     *  secondo posto): solo con questo true puo' salire su una barca. */
    private boolean intentionalBoatRide = false;
    private static final int BOAT_PHASE_NONE = 0;
    private static final int BOAT_PHASE_PREP = 1;    // craft/posa a riva
    private static final int BOAT_PHASE_DRIVING = 2; // guida verso lo sbarco
    private int boatPhase = BOAT_PHASE_NONE;
    private long boatPrepUntilTick = 0;
    private Vec3 boatLaunchPos = null;
    private Vec3 boatLanding = null;
    private Vec3 boatFinalGoal = null;
    private UUID boatOwnedId = null;   // barca craftata da lui: da recuperare
    private UUID boatDriverId = null;  // se compagno: chi guida
    private long boatDriveStartTick = 0;
    private long boatLastProgressTick = 0;
    private double boatBestDist = Double.MAX_VALUE;
    private int boatSidestepCount = 0;
    private long boatSidestepUntilTick = 0;
    private int boatSidestepSide = 1;
    private long boatCooldownUntilTick = 0; // dopo fallimento: rotta di terra
    private Vec3 pendingBoatGoal = null;    // dopo uscita a riva: prepara barca
    private Vec3 pendingBoatLanding = null;
    // --- Effetti visivi leggeri (transienti, mai in NBT) ---
    private long nextVisualTick = 0;      // cadenza particelle sfalsata per NPC
    private String lastNameplate = "";    // cache targhetta: niente sync a vuoto
    private String lastPlateName = null;
    private String lastPlateLabel = null;
    // --- Animazioni (transienti, mai in NBT) ---
    private int animAction = ANIM_NONE;   // azione corrente lato server
    private long animActionUntilTick = 0; // scadenza azione (server)
    private Item eatFoodItem = null;      // cibo in mano mentre mangia (server)
    private Item eatPrevHandItem = null;  // attrezzo da rimettere in mano dopo
    private long eatRestoreTick = 0;      // quando finire di mangiare (server)
    // Lato client: fase posa ricavata dal cambio del byte sincronizzato,
    // cosi' il modello condiviso resta senza stato per-entita'.
    private int clientAnimAction = ANIM_NONE;
    private int clientAnimActionStartTick = 0;
    private int clientPrevAnimAction = ANIM_NONE;
    private int clientPrevAnimActionStartTick = 0;
    private int clientPrevAnimActionEndTick = -1000;
    private double appliedScale = -1.0;   // ultima scala crescita applicata
    // --- Progresso visibile + impegno (PRIORITA_NPC.md) ---
    // Routine visibili vai-e-fai: cassa del campo, banco da lavoro,
    // sessione di cantiere. Una alla volta, portate a termine salvo
    // priorita' superiore (PriorityScale). Transienti: il checkpoint
    // vero (lotto/fase cantiere, letto) e' persistito sotto.
    private static final int ROUTINE_NONE = 0;
    private static final int ROUTINE_CHEST = 1; // vai alla cassa, apri, deposita/ritira
    private static final int ROUTINE_BENCH = 2; // vai al banco, crafta visibile
    private static final int ROUTINE_BUILD = 3; // sessione cantiere graduale
    private static final int ROUTINE_COOK = 4;  // cottura al falo'/fornace
    private int routinePhase = ROUTINE_NONE;
    private BlockPos routineTarget = null;      // cassa/banco della routine
    private BlockPos routineStandPos = null;    // cella in piedi validata
    private long routineUntilTick = 0;          // timeout routine (anti-incastro)
    private long routineWorkUntilTick = 0;      // fine fase lavoro sul posto (0 = in viaggio)
    private int routineQuota = 0;               // blocchi restanti nella sessione cantiere
    // Fix deposito (prova strict #176): progresso routine cassa per il
    // fail-fast e tappa porta->corridoio capanna (ChestRoutineRules).
    private double routineBestDist = Double.MAX_VALUE; // miglior distanza dalla cassa
    private long routineLastProgressTick = 0;   // ultimo progresso vero (o cambio fase)
    private int routineDoorPhase = ChestRoutineRules.DOOR_NONE;
    private BlockPos routineDoorPos = null;     // porta capanna della tappa
    private BlockPos routineApproachPos = null; // sosta fuori porta
    private BlockPos routineCorridorPos = null; // sosta corridoio dentro
    private long chestCooldownTick = 0;         // anti ping-pong cassa
    private long benchCooldownTick = 0;         // anti ping-pong banco
    private long lastEveningDepositDay = -1;    // deposito serale una volta al giorno
    private BlockPos cachedChestPos = null;     // cassa campo nota (layout o scansione)
    private BlockPos cachedBenchPos = null;     // banco campo noto (layout o scansione)
    private long nextLogMineTick = 0;           // timer separati: un fallimento
    private long nextStoneMineTick = 0;
    private long nextTerraMineTick = 0; // fallback cava terra, timer suo         // non blocca l'altro ramo
    private int minedSinceMeal = 0;             // fame mining: -1 ogni 4 blocchi (persistito)
    // Sonno vero: letto assegnato per NPC/coppia (testa letto, persistito),
    // giaciglio di fieno/pavimento se i letti non bastano (persistito).
    private BlockPos bedPos = null;
    private BlockPos sleepSpotPos = null;
    private boolean sleepingInBed = false;      // sdraiato adesso (Pose.SLEEPING)
    private boolean sleepingOnHay = false;
    private long sleepSinceTick = -1;
    private long lastSleepHealTick = 0;
    private long wakeCooldownTick = 0;          // dopo sveglia per pericolo: non riaddormentarsi subito
    private long nextBedSearchTick = 0;
    private long sleepTrySinceTick = -1; // anti-incastro percorso letto
    // Cantiere graduale con impegno: piano salvato (lotto riservato, fase,
    // materiali mancanti stimati), ripresa mattina/dopo rifornimento.
    private BlockPos buildLot = null;           // angolo (x0,y,z0) lotto 5x5 persistito
    private int buildStage = 0;                 // blocchi del piano gia' piazzati (persistito)
    private int buildMaterialsMissing = 0;      // assi mancanti stimate (persistito)
    private long nextBuildSessionTick = 0;
    // Bisogno campo assegnato a me (persistito): legno/pietra/cibo/ferro/lana.
    private String campNeedKind = "";
    private long nextCampNeedCheckTick = 0;
    // Caccia rispettosa e routine cibo (transienti).
    private UUID huntTargetId = null;
    private long huntUntilTick = 0;
    private long nextHuntTick = 0;
    private long nextHarvestTick = 0;
    private String role = "";            // specializzazione (persistita), sopra job base
    private long nextRoleReviewTick = 0;
    private long nextChestScanTick = 0;  // throttle scansioni layout assente
    private long nextBenchScanTick = 0;
    private long nextCookScanTick = 0;
    private long nextSleepSpotSearchTick = 0;
    private BlockPos cachedCookPos = null;
    // Ingresso campo: rotta a tappe via cancello (transiente).
    private static final int GATE_NONE = 0, GATE_TO_APPROACH = 1, GATE_THROUGH = 2, GATE_TO_FINAL = 3;
    private int gatePhase = GATE_NONE;
    private Vec3 gateFinal = null;
    private double gateSpeed = 0.82;
    private boolean gateUrgent = false, gateEntering = true;
    private BlockPos gatePosKnown = null, gateApproachPos = null, gateOtherPos = null;
    private long gatePhaseSince = 0, gateRetryTick = 0;
    private int gateFailures = 0;
    private BlockPos cachedGatePos = null;
    private long nextGateScanTick = 0;
    // Memoria spaziale separata (brain/SpatialMemory): viaggio in corso
    // tracciato a briciole, rotta nota riusata a tappe, condivisione
    // serale con la bacheca del campo. Tutto transiente: cio' che deve
    // sopravvivere al reload e' in NpcSpatialMemory + bacheca SavedData.
    private Vec3 journeyFinal = null;          // meta del viaggio tracciato
    private int journeyDestPlaceId = -1;       // luogo noto di destinazione
    private long journeyStartTick = 0;
    private BlockPos lastTrailPos = null;      // ultima briciola campionata
    private List<SpatialMemory.Waypoint> activeRouteWps = null; // rotta riusata
    private int activeRouteIndex = 0;
    private Vec3 activeRouteFinal = null;
    private int activeRouteFromId = -1, activeRouteToId = -1;
    private long activeRouteLegSince = 0;
    private int activeRouteLegRetries = 0;
    private boolean issuingRouteLeg = false;   // navigateTo di una tappa rotta
    private long lastSpatialShareDay = -1;     // condivisione serale 1x/giorno
    private long nextSpatialHomeRecordTick = 0;
    private long lastSheepRecordTick = 0; // throttle registro luogo pecore
    private BlockPos openedEntrancePos = null;
    private long openedEntranceTick = 0, lastApologyTick = -99999;
    // Obiettivo principale corrente (uno alla volta, anti-confusione).
    private String objectiveFocusId = "";
    public final it.alex.npclife.objective.ActionMetrics metrics =
            new it.alex.npclife.objective.ActionMetrics();
    // --- Timer vitalita' morbido (VITALITA.md): logica pura in VitalityTimer,
    // qui solo contesto vissuto, crediti da ActionMetrics e recupero. ---
    private final VitalityTimer vitality = new VitalityTimer();
    private VitalityTimer.Band vitalityBand = VitalityTimer.Band.OK;
    private long lastVitalityTick = -1;
    private final long[] vitalityMetricSnapshot = new long[8];
    private boolean vitalitySnapshotReady = false;
    private Vec3 lastVitalityPos = null;
    private Vec3 movedAnchorPos = null;
    private long lastMovedTick = -100000;
    private long lastMealTick = -100000;
    private long lastVitalityCreditTick = -1;
    private double pendingVitalityCredit = 0;
    private double prevMineProgress = 0;
    private long vitalityBlockedUntilTick = -1;
    private long recoverySinceTick = -1;
    private Vec3 recoveryStartPos = null;
    private long nextRecoveryTick = 0;
    private long lastRecoveryCreditTick = -100000;
    private boolean vitalityProtectedNow = false;
    private boolean vitalityBlockedNow = false;
    private long brawlUntilTick = -1;
    private UUID brawlTargetId = null;
    private long brawlStartTick = -1;
    private long nextBrawlCheckTick = 0;
    public long ticksAlive = 0;
    private String objectiveTask = "";
    private long nextObjectiveTick = 0;
    // Leader campo (Alex 2026-12-22): coordina e delega, non lavora di
    // routine; emergenza/nessun altro disponibile = lavora anche lui.
    private long nextLeaderTick = 0;
    private boolean leaderActing = false;
    private String leaderNameCache = "";
    private long leaderAssignedUntilTick = 0;
    private BlockPos leaderDutyTarget = null;
    private long leaderDutyUntilTick = 0;
    private int leaderDutyStep = 0;

    public NpcEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.paceFactor = 0.93 + ((this.getUUID().hashCode() & 0xFF) / 255.0) * 0.14;
        this.setPersistenceRequired();
        // Come un player: sa passare/aprire le porte lungo il percorso.
        if (this.getNavigation() instanceof GroundPathNavigation groundNav) {
            groundNav.setCanOpenDoors(true);
            groundNav.setCanPassDoors(true);
            groundNav.setCanFloat(true); // in acqua galleggia, non affonda sul path
        }
        this.setPathfindingMalus(PathType.DOOR_WOOD_CLOSED, 0.0f);
        // Istinto: mai path attraverso fuoco/lava/cactus, acqua solo se serve.
        this.setPathfindingMalus(PathType.DAMAGE_FIRE, 64.0f);
        this.setPathfindingMalus(PathType.DANGER_FIRE, 24.0f);
        this.setPathfindingMalus(PathType.DAMAGE_OTHER, 32.0f);
        this.setPathfindingMalus(PathType.WATER, 8.0f);
        this.setPathfindingMalus(PathType.WATER_BORDER, 4.0f);
        // Player-like: alla morte lascia equipaggiamento, inventario e portafoglio.
        for (EquipmentSlot slot : EquipmentSlot.values()) this.setDropChance(slot, 1.0f);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_ANIM_ACTION, (byte) ANIM_NONE);
        builder.define(DATA_BACKPACK, false);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, BASE_MOVEMENT_SPEED)
                .add(Attributes.FOLLOW_RANGE, 32.0)
                .add(Attributes.ATTACK_DAMAGE, 1.0) // come un player a mani nude; l'arma aggiunge il suo
                .add(Attributes.SCALE, 1.0);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        // Testa al player / sguardo libero solo quando non e' impegnato in
        // un'azione con target suo (mining, combattimento, lavoro, cibo,
        // riposo): in quei casi comanda il lookControl impostato dall'azione,
        // senza che i goal idle rubino lo sguardo ogni tick.
        // In piu': niente sguardi idle mentre cammina (testa che scatta di
        // lato a ogni curva). Eccezione: player vicinissimo, colpo d'occhio
        // sociale anche in movimento. Da fermo resta il comportamento prima.
        this.goalSelector.addGoal(8, new LookAtPlayerGoal(this, Player.class, 8.0f) {
            @Override
            public boolean canUse() {
                return (animAction == ANIM_NONE || animAction == ANIM_WAVE
                        || animAction == ANIM_CELEBRATE)
                        && (canLookAround()
                            || level().getNearestPlayer(NpcEntity.this, 3.5) != null)
                        && super.canUse();
            }
            @Override
            public boolean canContinueToUse() {
                return (animAction == ANIM_NONE || animAction == ANIM_WAVE
                        || animAction == ANIM_CELEBRATE)
                        && (canLookAround()
                            || level().getNearestPlayer(NpcEntity.this, 3.5) != null)
                        && super.canContinueToUse();
            }
        });
        this.goalSelector.addGoal(9, new RandomLookAroundGoal(this) {
            @Override
            public boolean canUse() {
                return animAction == ANIM_NONE && canLookAround() && super.canUse();
            }
            @Override
            public boolean canContinueToUse() {
                return animAction == ANIM_NONE && canLookAround()
                        && super.canContinueToUse();
            }
        });
    }

    // ================= Animazioni: azione sincronizzata + sguardo =================

    /** Azione animata corrente (client: dal byte sincronizzato). */
    public int getAnimAction() {
        return this.entityData.get(DATA_ANIM_ACTION);
    }

    /** Tick client di inizio azione corrente (fase posa nel modello). */
    public int getAnimActionStartTick() { return clientAnimActionStartTick; }

    /** Ultima azione finita e suoi tick client (fade-out posa nel modello). */
    public int getPrevAnimAction() { return clientPrevAnimAction; }
    public int getPrevAnimActionStartTick() { return clientPrevAnimActionStartTick; }
    public int getPrevAnimActionEndTick() { return clientPrevAnimActionEndTick; }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (accessor == DATA_ANIM_ACTION && this.level().isClientSide()) {
            int action = getAnimAction();
            if (action != clientAnimAction) {
                if (clientAnimAction != ANIM_NONE) {
                    clientPrevAnimAction = clientAnimAction;
                    clientPrevAnimActionStartTick = clientAnimActionStartTick;
                    clientPrevAnimActionEndTick = this.tickCount;
                }
                clientAnimAction = action;
                clientAnimActionStartTick = this.tickCount;
            }
        }
    }

    /**
     * Avvia/rinnova un'azione animata per durationTicks (server). Rinnovare
     * la stessa azione estende solo la scadenza locale: nessun pacchetto.
     * LOD: le azioni si impostano ai momenti gia' esistenti del think
     * (mai scansioni nuove); da lontano il think raro le rinnova di rado
     * e scadono da sole.
     */
    private void setAnimAction(int action, int durationTicks) {
        if (this.level().isClientSide()) return;
        animAction = action;
        animActionUntilTick = this.level().getGameTime() + Math.max(1, durationTicks);
        if (getAnimAction() != action) {
            this.entityData.set(DATA_ANIM_ACTION, (byte) action);
        }
    }

    /** Scadenza azione + fine pasto: O(1), chiamato ogni tick server. */
    private void tickAnimAction(long now) {
        if (eatFoodItem != null && now >= eatRestoreTick) finishEating();
        if (animAction != ANIM_NONE && now >= animActionUntilTick) {
            animAction = ANIM_NONE;
            if (getAnimAction() != ANIM_NONE) {
                this.entityData.set(DATA_ANIM_ACTION, (byte) ANIM_NONE);
            }
        }
    }

    /** Testa verso un'entita' (player, ostile, compagno): lookControl vanilla. */
    private void lookAtEntity(Entity target) {
        if (target != null) this.getLookControl().setLookAt(target, 30.0f, 30.0f);
    }

    /** Testa verso un punto/blocco (mining, costruzione, piantagione). */
    private void lookAtPoint(double x, double y, double z) {
        this.getLookControl().setLookAt(x, y, z);
    }

    /**
     * Ruota gradualmente corpo/testa verso un punto quando e' fermo a
     * lavorare/colpire/salutare: senza, la testa si ferma al limite vanilla
     * (~75 gradi dal busto) e il braccio colpirebbe di lato rispetto al
     * target. Passo limitato a ogni think: niente scatti, niente pathfinding.
     */
    private void faceToward(double x, double z) {
        double dx = x - this.getX();
        double dz = z - this.getZ();
        if (dx * dx + dz * dz < 0.01) return;
        float desired = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        float diff = Mth.wrapDegrees(desired - this.getYRot());
        float step = Mth.clamp(diff, -35.0f, 35.0f);
        float yaw = this.getYRot() + step;
        this.setYRot(yaw);
        this.setYBodyRot(yaw);
        this.setYHeadRot(yaw);
    }

    /** Posa lavoro verso un blocco appena piazzato/piantato/acceso. */
    private void workAt(BlockPos pos, int durationTicks) {
        lookAtPoint(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        faceToward(pos.getX() + 0.5, pos.getZ() + 0.5);
        setAnimAction(ANIM_WORK, durationTicks);
    }

    public String getJob() { return job; }
    /** Centro campo/casa (null finche' non assegnata): la usa la cultura. */
    public BlockPos getHome() { return home; }
    public int foodLevelValue() { return foodLevel; }
    public boolean isMigrating() { return migrating; }

    // --- Commercio tra biomi (gruppo con zaini, vedi TradeService) ---
    public boolean isCaravanTravelling() { return caravanPhase != CARAVAN_NONE; }
    public int caravanPhase() { return caravanPhase; }
    public BlockPos caravanDestination() { return caravanDest; }
    public BlockPos caravanHome() { return caravanHome; }
    public String caravanCargoItemId() { return caravanCargoItemId == null ? "" : caravanCargoItemId; }
    public void setCaravanCargo(String itemId) { caravanCargoItemId = itemId == null ? "" : itemId; }
    /** Zaino sulle spalle (sincronizzato al client per il rendering). */
    public boolean hasBackpack() { return this.entityData.get(DATA_BACKPACK); }

    public boolean caravanLeader() { return caravanLeader; }
    public UUID caravanGroupId() { return caravanGroupId; }
    public GoalKind brainGoal() { return brain.lastGoal(); }

    /** Avvia viaggio solo se libero: mai due gruppi/viaggi insieme. */
    public boolean startCaravan(BlockPos destination, BlockPos homeCamp, String cargoItemId,
                                UUID groupId, boolean leader) {
        if (destination == null || homeCamp == null || destination.equals(homeCamp)
                || migrating || caravanPhase != CARAVAN_NONE) return false;
        caravanPhase = CARAVAN_OUT;
        caravanDest = destination.immutable();
        caravanHome = homeCamp.immutable();
        caravanCargoItemId = cargoItemId == null ? "" : cargoItemId;
        caravanGroupId = groupId == null ? UUID.randomUUID() : groupId;
        caravanLeader = leader;
        if (sleepingInBed && this.level() instanceof ServerLevel serverLevel) {
            wakeUp(serverLevel, serverLevel.getGameTime());
        }
        caravanStartTick = this.level().getGameTime();
        this.entityData.set(DATA_BACKPACK, true);
        stopNavigation();
        return true;
    }

    /** Arrivo all'altro villaggio: si torna a casa con la specialita' di li'. */
    public void turnCaravanHome() {
        caravanPhase = CARAVAN_RETURN;
        BlockPos tmp = caravanDest;
        caravanDest = caravanHome;
        caravanHome = tmp;
        caravanStartTick = this.level().getGameTime();
        stopNavigation();
    }

    public void finishCaravan() {
        caravanPhase = CARAVAN_NONE;
        caravanDest = null;
        caravanHome = null;
        caravanCargoItemId = "";
        caravanGroupId = null;
        caravanLeader = false;
        caravanStartTick = -1;
        this.entityData.set(DATA_BACKPACK, false);
        stopNavigation();
    }

    /**
     * Viaggio vero a piedi verso l'altro villaggio, a tappe di ~14
     * blocchi e solo in chunk gia' caricati: se il terreno avanti non
     * e' caricato il gruppo si ferma e aspetta (pausa come vanilla,
     * mai generazione di terreno lontano, niente teleport merci).
     * Di notte si riposa sul posto. Arrivo = TradeService.onArrived.
     */
    private void tickCaravan(ServerLevel level, long now) {
        if (caravanDest == null || caravanHome == null) { finishCaravan(); return; }
        if (caravanStartTick < 0) caravanStartTick = now;
        // Timeout generoso (14 giorni di gioco vissuti): se il viaggio e'
        // impossibile (terreno mai caricato), torna a casa o si arrende.
        if (now - caravanStartTick > 14L * 24000L) {
            if (caravanPhase == CARAVAN_OUT) turnCaravanHome();
            else finishCaravan();
            return;
        }
        if (this.blockPosition().distSqr(caravanDest) <= 14 * 14) {
            stopNavigation();
            // Arrivo commercio: posto registrato, strada percorsa imparata.
            rememberSpatial(level, SpatialMemory.PlaceKind.TRADE, caravanDest,
                    caravanDest, SpatialMemory.DETAIL_CAMP, 0.0, true);
            finishSpatialJourney(level, true);
            pendingVitalityCredit += VitalityTimer.CREDIT_TRADE;
            TradeService.onArrived(level, this);
            return;
        }
        // In acqua comanda tickWater (impegno verso caravanDest): niente
        // stop notturno a mollo e niente tappe che invertono la direzione.
        if (swimAction != WaterNavigation.SwimAction.NONE || this.isInWater()
                || boatPhase != BOAT_PHASE_NONE) return;
        long dayTime = level.getDayTime() % 24000L;
        if (dayTime >= 13000 && dayTime < 23000) {
            stopNavigation(); // notte: campo improvvisato, zaino in spalla
            if (animAction == ANIM_NONE || animAction == ANIM_REST) {
                setAnimAction(ANIM_REST, 160);
            }
            return;
        }
        double dx = caravanDest.getX() + 0.5 - this.getX();
        double dz = caravanDest.getZ() + 0.5 - this.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        double step = Math.min(14.0, dist);
        int stepX = (int) Math.floor(this.getX() + dx / dist * step);
        int stepZ = (int) Math.floor(this.getZ() + dz / dist * step);
        int midX = (int) Math.floor(this.getX() + dx / dist * step / 2);
        int midZ = (int) Math.floor(this.getZ() + dz / dist * step / 2);
        if (!chunkLoaded(level, stepX, stepZ) || !chunkLoaded(level, midX, midZ)) {
            stopNavigation(); // terreno avanti non caricato: aspetta qui
            return;
        }
        int stepY = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                stepX, stepZ);
        // Controllo fluido sulla tappa: fiume/lago stretto si nuota verso
        // caravanDest; acqua larga/ignota con assi = barca vera da riva;
        // senza materiali rotta di terra lungo la costa, senza entrare
        // in un oceano a nuoto. Mai richiamo a casa.
        if (isFluidAt(level, stepX, stepY, stepZ) || isFluidAt(level, stepX, stepY - 1, stepZ)
                || isFluidAt(level, midX, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        midX, midZ) - 1, midZ)) {
            Vec3 dest = Vec3.atCenterOf(caravanDest);
            BlockPos farShore = findShoreToward(level,
                    dest.x - this.getX(), dest.z - this.getZ(), 72);
            double farDist = farShore == null ? -1.0
                    : horizDistTo(farShore.getX() + 0.5, farShore.getZ() + 0.5);
            WaterNavigation.CrossingMode mode = WaterNavigation.decideCrossingMode(
                    farShore != null, farDist, personalMaxCrossingWidth(),
                    hasBoatMaterials(), false, family.stage().isMinor(),
                    now < boatCooldownUntilTick);
            if (mode == WaterNavigation.CrossingMode.BOAT) {
                startBoatPrep(level, dest,
                        farShore != null ? Vec3.atBottomCenterOf(farShore) : null, now);
                return;
            }
            if (mode == WaterNavigation.CrossingMode.DETOUR && detourWaypoint == null) {
                swimEntryPos = this.position();
                startLandDetour(level, dest, now);
                return;
            }
        }
        navigateTo(stepX + 0.5, stepY, stepZ + 0.5, 0.78, false);
    }
    public void setJob(String job) { this.job = job; refreshNameplate(); }
    public void setHome(BlockPos pos) { this.home = pos.immutable(); }

    public double getLifeSpeedFactor() { return lifeSpeedFactor; }

    /** Imposta il ritmo di vita (clamp 0.01..1). Se accelera (scoperta del
     *  campo), sveglia subito l'NPC: niente attesa del lungo pensiero lento. */
    public void setLifeSpeedFactor(double factor) {
        double clamped = Double.isFinite(factor)
                ? Math.max(0.01, Math.min(1.0, factor)) : 1.0;
        boolean accelerated = clamped > lifeSpeedFactor;
        lifeSpeedFactor = clamped;
        if (accelerated && !this.level().isClientSide()) {
            long now = this.level().getGameTime();
            nextThinkTick = Math.min(nextThinkTick, now + 5 + this.random.nextInt(10));
        }
    }

    /** true se vive al ritmo lento pre-scoperta (campo pre-generato ignoto). */
    public boolean isPreDiscoverySlow() { return lifeSpeedFactor < 1.0; }

    /**
     * Ricalcola il ritmo dal registro: lento solo se home e' il centro (o
     * quasi) di un campo pre-generato NON scoperto. Campo scoperto, campo da
     * esplorazione, NPC da comando/uovo: ritmo normale. Costo: scansione
     * lineare di max 64 campi a ogni pensiero, trascurabile.
     */
    private void refreshLifeSpeedFactor(ServerLevel level) {
        double factor = 1.0;
        if (home != null && level.dimension() == Level.OVERWORLD
                && NpcLifeConfig.preDiscoverySpeedFactor < 1.0) {
            CampRegistry.Camp camp = CampRegistry.get(level).campNear(home, 16);
            if (camp != null && camp.pregenerated && !camp.discovered) {
                factor = NpcLifeConfig.preDiscoverySpeedFactor;
            }
        }
        if (factor != lifeSpeedFactor) setLifeSpeedFactor(factor);
    }

    /** Intervallo timer scalato dal ritmo (lento = timer piu' lunghi, con tetto). */
    private long scaledInterval(int baseTicks, int jitterTicks) {
        long interval = baseTicks + this.random.nextInt(Math.max(1, jitterTicks));
        if (lifeSpeedFactor >= 1.0) return interval;
        return Math.min(24000L, Math.round(interval / lifeSpeedFactor));
    }

    /** Tetto case intere per questo NPC adesso (basso pre-scoperta). */
    private int effectiveHouseCap() {
        return isPreDiscoverySlow()
                ? Math.min(6, NpcLifeConfig.preDiscoveryMaxHousesPerBuilder) : 6;
    }

    /** Tetto piccole costruzioni/piante per questo NPC adesso. */
    private int effectiveBuildCap(int normalCap) {
        return isPreDiscoverySlow()
                ? Math.min(normalCap, NpcLifeConfig.preDiscoveryMaxBuildsPerNpc) : normalCap;
    }

    /** Dati famiglia/affinita' (CampManager: affinita' iniziale; cultura: festa). */
    public FamilyData familyData() { return family; }
    public Affinity affinityData() { return affinity; }

    /**
     * Cibo condiviso alla festa: cede 1 cibo vero dal proprio inventario a
     * un residente affamato, solo se ne ha di scorta (2+ pezzi, o e' sazio).
     * Niente cibo dal nulla: senza scorta ritorna false.
     */
    public boolean shareFoodWith(NpcEntity other) {
        if (other == null || other == this || !other.isAlive() || other.foodLevel >= 16) return false;
        // Solo cibo pronto/sicuro (BaseKnowledge): mai patata velenosa,
        // mai pesce palla, mai pollo crudo. Carne cruda solo disperato.
        Item[] foods = foodLevel <= 4
                ? new Item[]{Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                        Items.COOKED_CHICKEN, Items.COOKED_MUTTON, Items.BAKED_POTATO,
                        Items.SWEET_BERRIES, Items.CARROT, Items.BEEF, Items.PORKCHOP, Items.MUTTON}
                : new Item[]{Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                        Items.COOKED_CHICKEN, Items.COOKED_MUTTON, Items.COOKED_RABBIT,
                        Items.BAKED_POTATO, Items.SWEET_BERRIES, Items.CARROT,
                        Items.MELON_SLICE, Items.COOKIE, Items.PUMPKIN_PIE};
        for (Item food : foods) {
            int count = countItem(food);
            if (count >= 2 || (count >= 1 && foodLevel >= 16)) {
                if (!consumeItem(food, 1)) continue;
                other.foodLevel = Math.min(20, other.foodLevel + 6);
                other.heal(1.0f);
                brain.recordHelp(other.getUUID(), false, 35);
                other.brain.recordHelp(this.getUUID(), true, 35);
                pendingVitalityCredit += VitalityTimer.CREDIT_HELP;
                other.pendingVitalityCredit += VitalityTimer.CREDIT_HELP;
                // Si guardano e il donatore porge il cibo (posa lavoro breve).
                lookAtEntity(other);
                other.lookAtEntity(this);
                setAnimAction(ANIM_WORK, 24);
                return true;
            }
        }
        return false;
    }

    /** Va al punto di festa intorno al falo' (un solo pathfinding, evento raro). */
    public void celebrateAt(BlockPos pos) {
        if (pos != null) {
            navigateTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.75, false);
            setAnimAction(ANIM_CELEBRATE, 140); // braccia in alto andando al falo'
        }
    }

    public NpcEconomyData getEconomyData() { return economyData; }

    /**
     * Assegna una sola volta tratto imprenditoriale e dotazione iniziale.
     * NPC v1 (tratto -1 in NBT) la ricevono al primo tick dopo l'aggiornamento;
     * poi il tratto salvato impedisce qualsiasi seconda dotazione.
     */
    public void ensureEconomyIdentity() {
        if (economyData.entrepreneurTrait >= 0) return;
        if (family.stage().isMinor()) return; // minori: niente portafoglio/tratto (arrivano da adulti)
        int bonus = switch (job == null ? "" : job) {
            case "mercante" -> 30;
            case "costruttore", "raccoglitore" -> 10;
            default -> 0;
        };
        economyData.entrepreneurTrait = Math.min(100, this.random.nextInt(70) + bonus);
        if (economyData.walletEmeralds == 0) {
            economyData.walletEmeralds = NpcLifeConfig.startingWalletEmeralds;
        }
    }

    /** Spazio vero per item semplici (evita inserimenti parziali/duplicazioni). */
    public boolean hasInventorySpaceFor(Item item, int amount) {
        int maxStack = new ItemStack(item).getMaxStackSize();
        int space = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.getItem(i);
            if (s.isEmpty()) space += maxStack;
            else if (s.is(item)) space += Math.max(0, maxStack - s.getCount());
        }
        return space >= amount;
    }

    /** Nome e mestiere se non ancora assegnati (spawn da campo/comando/uovo). */
    public void ensureIdentity() {
        if (this.getCustomName() == null) {
            String name = NAMES[this.random.nextInt(NAMES.length)];
            family.firstName = name;
            this.setCustomName(Component.literal(family.fullName(name)));
            this.setCustomNameVisible(true);
        } else if (family.firstName.isEmpty()) {
            // Mondo v1 o nome gia' presente: il nome proprio e' la prima parola.
            family.firstName = this.getCustomName().getString().split(" ")[0];
        }
        initAdultIfNeeded();
        // Mestiere casuale se non impostato (spawn senza setJob, mondo v1, adulto
        // cresciuto senza percorso teen). I minori restano "nessuno" fino all'apprendistato.
        if (job == null || job.isBlank()
                || (job.equals("nessuno") && !family.stage().isMinor())) {
            job = JOBS[this.random.nextInt(JOBS.length)];
        }
        refreshNameplate(); // targhetta nome+mestiere (sync solo se cambia)
        ensureEconomyIdentity(); // tratto+dotazione una tantum, solo adulti (guardia interna)
        if (!kitGiven && !family.stage().isMinor()) {
            kitGiven = true;
            // Kit iniziale da sopravvivenza: attrezzo del mestiere + cibo.
            Item tool = switch (job) {
                case "costruttore" -> Items.WOODEN_AXE;
                case "raccoglitore" -> Items.WOODEN_HOE;
                case "mercante" -> Items.WOODEN_SWORD;
                default -> Items.WOODEN_PICKAXE;
            };
            // Tutti i fondatori adulti con un'arma vera in mano (playtest:
            // raccoglitore/esploratore nascevano disarmati); attrezzo in zaino.
            addOrDrop(new ItemStack(tool));
            setEquipmentPreserving(EquipmentSlot.MAINHAND,
                    new ItemStack(tool == Items.WOODEN_AXE ? Items.WOODEN_AXE : Items.WOODEN_SWORD));
            addOrDrop(new ItemStack(Items.BREAD, 3));
            addOrDrop(new ItemStack(Items.OAK_PLANKS, 8));
        }
    }

    /**
     * Inizializzazione una-tantum: adulto spawnato (campo/viandante/comando)
     * o NPC di un mondo v1 senza NBT famiglia. Eta' casuale adulta e tratti
     * normali: un genio si riconosce da bambino, non spunta da adulto.
     * Un minore gia' salvato (nascita) non viene toccato.
     */
    private void initAdultIfNeeded() {
        if (family.initialized) return;
        family.initialized = true;
        if (family.ageDays < FamilyConfig.teenDays) return; // minore salvato: eta' sua
        int span = Math.max(0, FamilyConfig.spawnAgeMaxDays - FamilyConfig.spawnAgeMinDays);
        family.ageDays = Math.max(FamilyConfig.teenDays + 1,
                FamilyConfig.spawnAgeMinDays + this.random.nextInt(span + 1));
        CreativeGenius.Traits traits = CreativeGenius.rollForSpawnedAdult(this.random);
        family.creativity = traits.creativity();
        family.intelligence = traits.intelligence();
        family.creativeGenius = false;
    }

    // ---------- Inventario player-like ----------
    public boolean addToInventory(ItemStack stack) {
        if (stack.isEmpty()) return true;
        ItemStack leftover = inventory.addItem(stack.copy());
        return leftover.isEmpty();
    }
    public int countItem(Item item) {
        int total = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.getItem(i);
            if (s.is(item)) total += s.getCount();
        }
        return total;
    }
    public boolean consumeItem(Item item, int amount) {
        if (countItem(item) < amount) return false;
        int left = amount;
        for (int i = 0; i < inventory.getContainerSize() && left > 0; i++) {
            ItemStack s = inventory.getItem(i);
            if (s.is(item)) {
                int take = Math.min(left, s.getCount());
                s.shrink(take);
                left -= take;
            }
        }
        return true;
    }
    private boolean consumeAnyLog(int amount) {
        Item[] logs = {Items.OAK_LOG, Items.BIRCH_LOG, Items.SPRUCE_LOG, Items.JUNGLE_LOG,
                Items.ACACIA_LOG, Items.DARK_OAK_LOG, Items.MANGROVE_LOG, Items.CHERRY_LOG};
        int total = 0;
        for (Item log : logs) total += countItem(log);
        if (total < amount) return false;
        int left = amount;
        for (Item log : logs) {
            int take = Math.min(left, countItem(log));
            if (take > 0) { consumeItem(log, take); left -= take; }
            if (left == 0) break;
        }
        return true;
    }
    /** Aggiunge all'inventario; se pieno lascia cadere a terra: mai perdere item. */
    private void addOrDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        ItemStack leftover = inventory.addItem(stack.copy());
        if (!leftover.isEmpty() && !this.level().isClientSide()) {
            this.spawnAtLocation(leftover);
        }
    }

    /** Estrae 1 item vero (danno/componenti inclusi) dall'inventario, o EMPTY. */
    private ItemStack extractFromInventory(Item item) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.getItem(i);
            if (s.is(item)) return s.split(1);
        }
        return ItemStack.EMPTY;
    }

    /** Indossa imposta uno stack conservando quello precedente (inventario o terra). */
    private void setEquipmentPreserving(EquipmentSlot slot, ItemStack stack) {
        ItemStack old = this.getItemBySlot(slot);
        this.setItemSlot(slot, stack);
        if (!old.isEmpty()) addOrDrop(old.copy());
    }

    /** Equipaggia 1 item vero dall'inventario nello slot, senza perdere il precedente. */
    private boolean equipFromInventory(EquipmentSlot slot, Item item) {
        ItemStack taken = extractFromInventory(item);
        if (taken.isEmpty()) return false;
        setEquipmentPreserving(slot, taken);
        return true;
    }

    /** Chunk caricato? Mai getHeight/getBlockState/setBlock fuori dai chunk caricati:
     *  farlo genererebbe/caricherebbe terreno nuovo. */
    private boolean chunkLoaded(ServerLevel level, BlockPos pos) {
        return level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }
    private boolean chunkLoaded(ServerLevel level, int x, int z) {
        return level.hasChunk(x >> 4, z >> 4); // niente allocazione BlockPos
    }
    private boolean canModifyWorld(ServerLevel level) {
        return level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
    }

    // ================= Ingresso campo: cancello/porta conosciuti =================
    // Causa playtest: recinto completo cancello chiuso + porta capanna
    // chiusa, nessuno li apriva mai: NPC prigionieri del proprio campo,
    // mining/cassa/letto irraggiungibili. Ora: rotta a tappe via cancello
    // (fuori->approach->apri->dentro->chiudi->meta, simmetrico), apertura
    // fisica porta/cancello adiacenti, ultimo chiude la sera.

    private boolean insideHomeFence(BlockPos pos) {
        return home != null && Math.abs(pos.getX() - home.getX()) <= 6
                && Math.abs(pos.getZ() - home.getZ()) <= 6;
    }

    private boolean crossesHomeFence(Vec3 target) {
        if (home == null || this.level().dimension() != Level.OVERWORLD) return false;
        if (CampRegistry.get((ServerLevel) this.level()).campNear(home, 2) == null) return false;
        return insideHomeFence(this.blockPosition())
                != insideHomeFence(BlockPos.containing(target));
    }

    private BlockPos resolveCampGate(ServerLevel level, long now) {
        if (home == null) return null;
        if (cachedGatePos != null && chunkLoaded(level, cachedGatePos)
                && level.getBlockState(cachedGatePos).is(BlockTags.FENCE_GATES)) {
            return cachedGatePos;
        }
        cachedGatePos = null;
        CampRegistry registry = CampRegistry.get(level);
        CampRegistry.Camp camp = registry.campNear(home, 2);
        if (camp == null) return null;
        if (camp.gatePos != null && chunkLoaded(level, camp.gatePos)
                && level.getBlockState(camp.gatePos).is(BlockTags.FENCE_GATES)) {
            cachedGatePos = camp.gatePos;
            return cachedGatePos;
        }
        if (now < nextGateScanTick) return null;
        nextGateScanTick = now + 600;
        BlockPos found = null;
        for (int dy = -4; dy <= 4 && found == null; dy++) {
            BlockPos pos = home.offset(0, dy, 7);
            if (chunkLoaded(level, pos)
                    && level.getBlockState(pos).is(BlockTags.FENCE_GATES)) found = pos;
        }
        if (found == null) {
            outer:
            for (int d = -7; d <= 7; d++) {
                for (BlockPos base : new BlockPos[]{home.offset(d, 0, 7),
                        home.offset(d, 0, -7), home.offset(7, 0, d), home.offset(-7, 0, d)}) {
                    for (int dy = -4; dy <= 4; dy++) {
                        BlockPos pos = base.above(dy);
                        if (chunkLoaded(level, pos) && level.getBlockState(pos)
                                .is(BlockTags.FENCE_GATES)) { found = pos; break outer; }
                    }
                }
            }
        }
        if (found != null) {
            cachedGatePos = found.immutable();
            registry.setGate(camp, cachedGatePos);
            rememberSpatial(level, SpatialMemory.PlaceKind.PORTAL, cachedGatePos,
                    gateApproach(level, cachedGatePos, true),
                    SpatialMemory.DETAIL_GATE, 0.0, true);
        }
        return cachedGatePos;
    }

    private boolean standableCell(ServerLevel level, BlockPos pos) {
        return chunkLoaded(level, pos)
                && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
                && !level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()
                && level.getFluidState(pos).isEmpty();
    }

    /** Approach 2 celle dal cancello, lato inside/outside, offset personale. */
    private BlockPos gateApproach(ServerLevel level, BlockPos gate, boolean inside) {
        // Normale dal centro al cancello (layout sud, fallback lati).
        int nx = Integer.signum(gate.getX() - home.getX());
        int nz = Integer.signum(gate.getZ() - home.getZ());
        if (Math.abs(gate.getX() - home.getX()) < Math.abs(gate.getZ() - home.getZ())) nx = 0;
        else nz = 0;
        if (nx == 0 && nz == 0) nz = 1;
        int sign = inside ? -1 : 1;
        int lateral = Math.floorMod(this.getUUID().hashCode(), 3) - 1;
        for (int[] cand : new int[][]{{lateral, 2}, {0, 2}, {-lateral, 2}, {0, 1}, {0, 3}}) {
            int x = gate.getX() + nx * sign * cand[1] + (nz != 0 ? cand[0] : 0);
            int z = gate.getZ() + nz * sign * cand[1] + (nx != 0 ? cand[0] : 0);
            if (!chunkLoaded(level, x, z)) continue;
            int y = level.getHeight(net.minecraft.world.level.levelgen
                    .Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            if (standableCell(level, pos)) return pos;
        }
        return null;
    }

    private void setGateOpen(ServerLevel level, BlockPos gate, boolean open) {
        if (gate == null || !chunkLoaded(level, gate)) return;
        BlockState state = level.getBlockState(gate);
        if (!state.is(BlockTags.FENCE_GATES)
                || state.getValue(FenceGateBlock.OPEN) == open) return;
        faceToward(gate.getX() + 0.5, gate.getZ() + 0.5);
        this.swing(InteractionHand.MAIN_HAND);
        level.setBlock(gate, state.setValue(FenceGateBlock.OPEN, open), 3);
        level.playSound(null, gate, open ? SoundEvents.FENCE_GATE_OPEN
                : SoundEvents.FENCE_GATE_CLOSE, SoundSource.BLOCKS, 0.9f, 1.0f);
        if (open) { openedEntrancePos = gate.immutable(); openedEntranceTick = level.getGameTime(); }
    }

    private void setDoorOpen(ServerLevel level, BlockPos door, boolean open) {
        if (door == null || !chunkLoaded(level, door)) return;
        BlockState state = level.getBlockState(door);
        if (state.getBlock() instanceof DoorBlock doorBlock
                && state.getValue(DoorBlock.OPEN) != open) {
            doorBlock.setOpen(this, level, state, door, open);
            if (open) { openedEntrancePos = door.immutable(); openedEntranceTick = level.getGameTime(); }
        }
    }

    private boolean entranceBusy(ServerLevel level, BlockPos pos, double radius) {
        double r2 = radius * radius;
        for (NpcEntity other : campNpcs(level, 16)) {
            if (other.isAlive() && !other.sleepingInBed
                    && other.distanceToSqr(pos.getX() + 0.5, other.getY(), pos.getZ() + 0.5) < r2) {
                return true;
            }
        }
        return !level.getEntitiesOfClass(Player.class, new AABB(pos).inflate(radius)).isEmpty();
    }

    private boolean startGateRoute(ServerLevel level, Vec3 target, double speed, boolean urgent) {
        long now = level.getGameTime();
        if (gatePhase != GATE_NONE && gateFinal != null
                && target.distanceToSqr(gateFinal) < 16.0) {
            gateFinal = target; gateSpeed = speed; gateUrgent = urgent;
            return true;
        }
        if (now < gateRetryTick && !urgent) return false;
        BlockPos gate = resolveCampGate(level, now);
        if (gate == null) return navigateToDirect(target.x, target.y, target.z, speed, urgent);
        gateEntering = !insideHomeFence(this.blockPosition());
        gateApproachPos = gateApproach(level, gate, !gateEntering);
        gateOtherPos = gateApproach(level, gate, gateEntering);
        if (gateApproachPos == null || gateOtherPos == null) {
            return navigateToDirect(target.x, target.y, target.z, speed, urgent);
        }
        gatePosKnown = gate;
        gateFinal = target; gateSpeed = speed; gateUrgent = urgent;
        gatePhase = GATE_TO_APPROACH;
        gatePhaseSince = now;
        navigateToDirect(gateApproachPos.getX() + 0.5, gateApproachPos.getY(),
                gateApproachPos.getZ() + 0.5, speed, urgent);
        return true;
    }

    private void cancelGateRoute() {
        gatePhase = GATE_NONE; gateFinal = null;
    }

    private void finishGateRoute(ServerLevel level, boolean ok) {
        if (ok && gatePosKnown != null && !entranceBusy(level, gatePosKnown, 3.0)) {
            setGateOpen(level, gatePosKnown, false);
        }
        if (ok) { gateFailures = 0; brain.recordOutcome("move", "gate", true, 0.3); }
        cancelGateRoute();
    }

    private void tickGateRoute(ServerLevel level, long now) {
        if (gatePhase == GATE_NONE || gateFinal == null) return;
        if (sleepingInBed || swimAction != WaterNavigation.SwimAction.NONE
                || boatPhase != BOAT_PHASE_NONE || this.isPassenger()) {
            cancelGateRoute(); return;
        }
        BlockPos goal = gatePhase == GATE_TO_APPROACH ? gateApproachPos
                : gatePhase == GATE_THROUGH ? gateOtherPos : null;
        double goalDist = goal != null
                ? Math.sqrt(this.distanceToSqr(goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5))
                : Math.sqrt(this.position().distanceToSqr(gateFinal));
        boolean crossed = insideHomeFence(this.blockPosition()) == gateEntering;
        if (gatePhase == GATE_TO_APPROACH && (goalDist < 1.7
                || this.blockPosition().distSqr(gatePosKnown) <= 4)) {
            setGateOpen(level, gatePosKnown, true);
            gatePhase = GATE_THROUGH; gatePhaseSince = now;
            navigateToDirect(gateOtherPos.getX() + 0.5, gateOtherPos.getY(),
                    gateOtherPos.getZ() + 0.5, Math.max(gateSpeed, 0.85), gateUrgent);
            return;
        }
        if (gatePhase == GATE_THROUGH && (crossed && goalDist < 2.2 || crossed && now - gatePhaseSince > 60)) {
            if (!entranceBusy(level, gatePosKnown, 2.6)) setGateOpen(level, gatePosKnown, false);
            gatePhase = GATE_TO_FINAL; gatePhaseSince = now;
            navigateToDirect(gateFinal.x, gateFinal.y, gateFinal.z, gateSpeed, gateUrgent);
            return;
        }
        if (gatePhase == GATE_TO_FINAL && goalDist < 1.8) {
            finishGateRoute(level, true); return;
        }
        // Timeout fase: ricalcola una volta, poi abbandona senza oscillare.
        if (now - gatePhaseSince > 300) {
            gateFailures++;
            brain.recordOutcome("move", "gate", false, 0.5);
            if (gateFailures >= 3) {
                gateRetryTick = now + 600;
                gateFailures = 0;
                failSpatialJourney(level);
                cancelGateRoute();
                stopNavigation();
                return;
            }
            gatePhaseSince = now;
            BlockPos retry = gatePhase == GATE_TO_APPROACH ? gateApproachPos
                    : gatePhase == GATE_THROUGH ? gateOtherPos : null;
            if (gatePhase == GATE_THROUGH) setGateOpen(level, gatePosKnown, true);
            if (retry != null) {
                navigateToDirect(retry.getX() + 0.5, retry.getY(), retry.getZ() + 0.5,
                        Math.max(gateSpeed, 0.85), true);
            } else {
                navigateToDirect(gateFinal.x, gateFinal.y, gateFinal.z, gateSpeed, true);
            }
            return;
        }
        // Path finito ma non arrivato: rilancia la leg (think raro lontano).
        if (this.getNavigation().isDone() && now - gatePhaseSince > 40 && goalDist >= 1.7) {
            gatePhaseSince = now;
            if (goal != null) {
                navigateToDirect(goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5,
                        Math.max(gateSpeed, 0.85), gateUrgent);
            }
        }
    }

    /** Apertura fisica porta/cancello adiacenti + ultimo chiude (sera/notte). */
    private void tickEntrances(ServerLevel level, long now) {
        if (sleepingInBed || home == null) return;
        if (!this.getNavigation().isDone()) {
            BlockPos feet = this.blockPosition();
            for (BlockPos pos : new BlockPos[]{feet, feet.relative(this.getDirection()),
                    feet.above()}) {
                if (!chunkLoaded(level, pos)) continue;
                BlockState state = level.getBlockState(pos);
                if (state.getBlock() instanceof DoorBlock
                        && !state.getValue(DoorBlock.OPEN)
                        && state.getValue(DoorBlock.HALF)
                            == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) {
                    setDoorOpen(level, pos, true);
                } else if (state.is(BlockTags.FENCE_GATES)
                        && !state.getValue(FenceGateBlock.OPEN)) {
                    setGateOpen(level, pos, true);
                }
            }
        }
        if ((now + Math.floorMod(this.getUUID().hashCode(), 20)) % 20 != 0) return;
        if (openedEntrancePos != null && now - openedEntranceTick > 40
                && this.blockPosition().distSqr(openedEntrancePos) > 9
                && !entranceBusy(level, openedEntrancePos, 3.0)) {
            BlockState state = level.getBlockState(openedEntrancePos);
            if (state.is(BlockTags.FENCE_GATES)) setGateOpen(level, openedEntrancePos, false);
            else if (state.getBlock() instanceof DoorBlock) setDoorOpen(level, openedEntrancePos, false);
            openedEntrancePos = null;
        }
        long dayTime = level.getDayTime() % 24000L;
        if (gatePhase == GATE_NONE && dayTime >= 10000 && dayTime < 23000) {
            BlockPos gate = resolveCampGate(level, now);
            if (gate != null && level.getBlockState(gate).is(BlockTags.FENCE_GATES)
                    && level.getBlockState(gate).getValue(FenceGateBlock.OPEN)
                    && !entranceBusy(level, gate, 3.5)) {
                setGateOpen(level, gate, false);
            }
            for (int dx : new int[]{0, -1, 1}) {
                BlockPos door = home.offset(dx, 0, -3);
                if (chunkLoaded(level, door)
                        && level.getBlockState(door).getBlock() instanceof DoorBlock
                        && level.getBlockState(door).getValue(DoorBlock.OPEN)
                        && !entranceBusy(level, door, 3.5)) {
                    setDoorOpen(level, door, false);
                }
            }
        }
    }

    // ================= Memoria spaziale separata =================
    // Richiesta Alex 2026-12-19: pathfinding con memoria separata dove
    // si memorizzano le strade prese; quando trovano qualcosa da fare
    // registrano quel posto (mining, risorse, deposito...). Personale
    // (NpcSpatialMemory in NBT) + bacheca del campo (SavedData): uno
    // scopre, i compagni imparano. Le decisioni tornano ai posti noti
    // prima di cercare a caso; le strade percorse con successo si
    // riusano a tappe (waypoint/portali cancello-porta); fallimenti e
    // posti vuoti si ricordano e si evitano. Query solo ai confini
    // decisionali, mai per tick (a tick: una distanza e, se serve, una
    // briciola). Logica pura e tetti in brain/SpatialMemory.

    /** Campo di casa dal registro (per la bacheca), o null fuori campo. */
    private CampRegistry.Camp homeCamp(ServerLevel level) {
        return home == null ? null : CampRegistry.get(level).campNear(home, 2);
    }

    /** Luogo HOME personale (ancora delle rotte), creato/aggiornato con throttle. */
    private SpatialMemory.Place spatialHomePlace(ServerLevel level) {
        if (home == null) return null;
        for (SpatialMemory.Place p : brain.spatial().placesOfKind(
                SpatialMemory.PlaceKind.HOME)) {
            if (Math.abs(p.x() - home.getX()) <= 10
                    && Math.abs(p.z() - home.getZ()) <= 10) return p;
        }
        BlockPos spot = homeSpot(level);
        return brain.spatial().rememberPlace(SpatialMemory.PlaceKind.HOME,
                home.getX(), home.getY(), home.getZ(),
                spot.getX(), spot.getY(), spot.getZ(), true,
                SpatialMemory.DETAIL_CAMP, true, 0.0, 0.0, "");
    }

    /**
     * Registra un luogo vissuto nella memoria personale e, se
     * condivisibile, in bacheca campo (i compagni lo imparano).
     * Ritorna il luogo personale.
     */
    private SpatialMemory.Place rememberSpatial(ServerLevel level,
            SpatialMemory.PlaceKind kind, BlockPos pos, BlockPos stand,
            int detail, double resourceEstimate, boolean share) {
        if (pos == null) return null;
        boolean knownBefore = brain.spatial().nearestPlace(
                pos.getX(), pos.getZ(), 6) != null
                && brain.spatial().placesOfKind(kind).stream().anyMatch(p ->
                        p.detailCode() == detail
                        && Math.abs(p.x() - pos.getX()) <= 6
                        && Math.abs(p.z() - pos.getZ()) <= 6);
        SpatialMemory.Place place = brain.spatial().rememberPlace(kind,
                pos.getX(), pos.getY(), pos.getZ(),
                stand == null ? pos.getX() : stand.getX(),
                stand == null ? pos.getY() : stand.getY(),
                stand == null ? pos.getZ() : stand.getZ(),
                stand != null, detail, true, 0.0, resourceEstimate,
                this.getUUID().toString());
        if (place != null && !knownBefore) metrics.placesLearned++;
        if (share && place != null) sharePlaceToBoard(level, place);
        return place;
    }

    /** Scrive un luogo personale in bacheca (scopritore = questo NPC). */
    private void sharePlaceToBoard(ServerLevel level, SpatialMemory.Place place) {
        CampRegistry.Camp camp = homeCamp(level);
        if (camp == null || place == null) return;
        if (place.kind() == SpatialMemory.PlaceKind.HOME) {
            camp.spatialBoard.rememberPlace(SpatialMemory.PlaceKind.HOME,
                    camp.center.getX(), camp.center.getY(), camp.center.getZ(),
                    place.goalX(), place.goalY(), place.goalZ(), place.hasStand(),
                    SpatialMemory.DETAIL_CAMP, true, 0.0, 0.0, "");
        } else {
            camp.spatialBoard.importShared(place, this.getUUID().toString());
        }
        CampRegistry.get(level).spatialBoardChanged();
    }

    private double spatialPlaceScore(SpatialMemory.Place p) {
        double d = Math.sqrt(Math.pow(p.goalX() + 0.5 - this.getX(), 2)
                + Math.pow(p.goalZ() + 0.5 - this.getZ(), 2));
        return p.strength() * 2.0
                + Math.min(1.0, p.resourceEstimate() / 24.0) * 0.6
                + Math.min(5, p.successes()) * 0.06
                - p.danger() * 1.6 - p.emptyCount() * 0.3
                - Math.min(4, p.failures()) * 0.12
                - Math.log1p(d / 16.0) * 0.35;
    }

    /**
     * Miglior posto noto di un tipo: personale contro bacheca campo.
     * Se vince la bacheca (scoperta di un compagno), l'NPC lo impara
     * nella sua memoria personale (raccontato: forza scalata) e lo usa.
     */
    private SpatialMemory.Place bestKnownPlace(ServerLevel level,
            SpatialMemory.PlaceKind kind, int detail, double maxDistance) {
        SpatialMemory.Place homePlace = spatialHomePlace(level);
        SpatialMemory.Place personal = brain.spatial().bestPlace(kind, detail,
                this.blockPosition().getX(), this.blockPosition().getZ(),
                maxDistance, homePlace == null ? -1 : homePlace.id());
        CampRegistry.Camp camp = homeCamp(level);
        SpatialMemory.Place board = camp == null ? null
                : camp.spatialBoard.bestPlace(kind, detail,
                        this.blockPosition().getX(), this.blockPosition().getZ(),
                        maxDistance);
        if (board == null) return personal;
        if (personal != null
                && spatialPlaceScore(personal) >= spatialPlaceScore(board) - 0.15) {
            return personal;
        }
        // Conoscenza dei compagni: imparala e usala.
        brain.spatial().importShared(board, board.discoverer());
        SpatialMemory.Place learned = brain.spatial().bestPlace(kind, detail,
                this.blockPosition().getX(), this.blockPosition().getZ(),
                maxDistance, homePlace == null ? -1 : homePlace.id());
        return learned != null ? learned : personal;
    }

    /** Posto trovato vuoto/cambiato: indebolisci personale e bacheca. */
    private void invalidateSpatialPlace(ServerLevel level,
            SpatialMemory.PlaceKind kind, BlockPos pos, int detail) {
        if (pos == null) return;
        brain.spatial().markEmpty(kind, pos.getX(), pos.getZ(), detail);
        CampRegistry.Camp camp = homeCamp(level);
        if (camp != null) {
            camp.spatialBoard.markEmpty(kind, pos.getX(), pos.getZ(), detail);
            CampRegistry.get(level).spatialBoardChanged();
        }
    }

    /** Condivisione serale al falo': personale -> bacheca, bacheca -> personale. */
    private void shareSpatialEvening(ServerLevel level, long now) {
        long today = level.getDayTime() / 24000L;
        if (today == lastSpatialShareDay || home == null) return;
        lastSpatialShareDay = today;
        CampRegistry.Camp camp = homeCamp(level);
        if (camp == null) return;
        CampRegistry registry = CampRegistry.get(level);
        registry.advanceSpatialBoard(camp, now);
        spatialHomePlace(level);
        for (SpatialMemory.Place p : brain.spatial().exportShareable(16)) {
            camp.spatialBoard.importShared(p, this.getUUID().toString());
        }
        // Rotte personali -> bacheca (endpoint tradotti per tipo/posizione).
        for (SpatialMemory.Route route : brain.spatial().exportRoutes()) {
            if (route.familiarity() < 0.3 || route.waypoints().isEmpty()) continue;
            Integer from = boardPlaceIdFor(camp, brain.spatial().placeById(route.fromId()));
            Integer to = boardPlaceIdFor(camp, brain.spatial().placeById(route.toId()));
            if (from != null && to != null) {
                camp.spatialBoard.importRoute(from, to, route.waypoints(),
                        route.familiarity());
            }
        }
        registry.spatialBoardChanged();
        int learned = 0;
        SpatialMemory.PlaceKind learnedKind = null;
        for (SpatialMemory.Place p : camp.spatialBoard.exportShareable(16)) {
            if (this.getUUID().toString().equals(p.discoverer())) continue;
            if (brain.spatial().importShared(p, p.discoverer())) {
                learned++;
                learnedKind = p.kind();
            }
        }
        // Rotte bacheca -> personale.
        for (SpatialMemory.Route route : camp.spatialBoard.exportRoutes()) {
            if (route.familiarity() < 0.3 || route.waypoints().isEmpty()) continue;
            Integer from = personalPlaceIdFor(camp.spatialBoard.placeById(route.fromId()));
            Integer to = personalPlaceIdFor(camp.spatialBoard.placeById(route.toId()));
            if (from != null && to != null) {
                brain.spatial().importRoute(from, to, route.waypoints(),
                        route.familiarity());
            }
        }
        if (learned > 0) {
            metrics.placesLearned += learned;
            if (this.random.nextFloat() < 0.35f && !family.stage().isMinor()) {
                String what = switch (learnedKind) {
                    case WOOD -> "dove trovare legna buona";
                    case MINING -> "un posto dove scavare pietra e minerali";
                    case FOOD -> "dove raccogliere cibo";
                    case WATER -> "dove si attraversa l'acqua";
                    case STORAGE -> "dove sta il deposito";
                    case DANGER -> "un posto da evitare";
                    case TRADE -> "dove si commercia";
                    default -> "una strada utile qui intorno";
                };
                announceNearby(level, "<" + family.fullName()
                        + "> Mi hanno raccontato " + what + ".", 20);
            }
        }
    }

    private Integer boardPlaceIdFor(CampRegistry.Camp camp, SpatialMemory.Place personal) {
        if (personal == null || personal.kind() == SpatialMemory.PlaceKind.BED) return null;
        if (personal.kind() == SpatialMemory.PlaceKind.HOME) {
            SpatialMemory.Place boardHome = camp.spatialBoard.rememberPlace(
                    SpatialMemory.PlaceKind.HOME,
                    camp.center.getX(), camp.center.getY(), camp.center.getZ(),
                    personal.goalX(), personal.goalY(), personal.goalZ(),
                    personal.hasStand(), SpatialMemory.DETAIL_CAMP,
                    true, 0.0, 0.0, "");
            return boardHome == null ? null : boardHome.id();
        }
        camp.spatialBoard.importShared(personal, this.getUUID().toString());
        SpatialMemory.Place match = camp.spatialBoard.bestPlace(personal.kind(),
                personal.detailCode(), personal.x(), personal.z(), 12);
        return match == null ? null : match.id();
    }

    private Integer personalPlaceIdFor(SpatialMemory.Place board) {
        if (board == null || board.kind() == SpatialMemory.PlaceKind.BED) return null;
        if (board.kind() == SpatialMemory.PlaceKind.HOME) {
            SpatialMemory.Place homePlace = home == null ? null
                    : brain.spatial().placesOfKind(SpatialMemory.PlaceKind.HOME)
                            .stream().findFirst().orElse(null);
            return homePlace == null ? null : homePlace.id();
        }
        brain.spatial().importShared(board, board.discoverer());
        SpatialMemory.Place match = brain.spatial().bestPlace(board.kind(),
                board.detailCode(), board.x(), board.z(), 12);
        return match == null ? null : match.id();
    }

    // --- Viaggio tracciato e rotta riusata ---

    /**
     * Nuova meta di navigazione: ancora il viaggio tra luoghi noti e,
     * se esiste una rotta familiare verso la destinazione, inizia a
     * seguirla a tappe. Ritorna true se una tappa di rotta e' gia'
     * stata emessa (il chiamante non deve emettere la meta finale).
     */
    private boolean onSpatialNavigateTarget(ServerLevel level, Vec3 target,
                                            double speed, boolean urgent) {
        if (issuingRouteLeg) return false;
        long now = level.getGameTime();
        // Carovana: viaggio unico casa <-> campo commercio, tappe intermedie
        // non riavviano la traccia (la strada intera si impara).
        if (isCaravanTravelling() && caravanDest != null && caravanHome != null) {
            if (journeyFinal == null
                    || journeyFinal.distanceToSqr(Vec3.atCenterOf(caravanDest)) > 256.0) {
                SpatialMemory.Place from = rememberSpatial(level,
                        SpatialMemory.PlaceKind.TRADE, caravanHome, caravanHome,
                        SpatialMemory.DETAIL_CAMP, 0.0, false);
                SpatialMemory.Place to = rememberSpatial(level,
                        SpatialMemory.PlaceKind.TRADE, caravanDest, caravanDest,
                        SpatialMemory.DETAIL_CAMP, 0.0, false);
                if (from != null && to != null && from.id() != to.id()) {
                    brain.spatial().beginJourney(from.id(), to.id(),
                            this.blockPosition().getX(), this.blockPosition().getY(),
                            this.blockPosition().getZ());
                    journeyFinal = Vec3.atCenterOf(caravanDest);
                    journeyDestPlaceId = to.id();
                    journeyStartTick = now;
                    lastTrailPos = this.blockPosition();
                }
            }
            return false;
        }
        if (activeRouteWps != null && activeRouteFinal != null
                && target.distanceToSqr(activeRouteFinal) < 36.0) {
            return true; // think ripete la meta finale: comanda la rotta
        }
        if (journeyFinal != null && target.distanceToSqr(journeyFinal) < 36.0) {
            journeyFinal = target; // stessa meta, aggiustata
            return false;
        }
        // Meta nuova: il viaggio precedente non concluso si abbandona
        // senza punizione (priorita' cambiata, non strada fallita).
        cancelRouteFollower();
        brain.spatial().cancelJourney();
        journeyFinal = target;
        journeyStartTick = now;
        lastTrailPos = this.blockPosition();
        SpatialMemory.Place dest = brain.spatial().nearestPlace(
                (int) Math.floor(target.x), (int) Math.floor(target.z), 6);
        SpatialMemory.Place from = brain.spatial().nearestPlace(
                this.blockPosition().getX(), this.blockPosition().getZ(), 9);
        if (from == null && home != null
                && this.blockPosition().distSqr(home) <= 144) {
            from = spatialHomePlace(level);
        }
        journeyDestPlaceId = dest == null ? -1 : dest.id();
        if (from == null || dest == null || from.id() == dest.id()) return false;
        brain.spatial().beginJourney(from.id(), dest.id(),
                this.blockPosition().getX(), this.blockPosition().getY(),
                this.blockPosition().getZ());
        // Riuso strada nota: solo viaggi veri (>12 blocchi), non urgenze
        // (in fuga comanda l'A* locale e il riflesso, non l'abitudine).
        double dist = Math.sqrt(this.position().distanceToSqr(target));
        if (urgent || dist <= 12.0) return false;
        SpatialMemory.Route route = brain.spatial().reusableRoute(
                from.id(), dest.id(), 0.35);
        if (route == null) return false;
        List<SpatialMemory.Waypoint> wps = new ArrayList<>();
        for (SpatialMemory.Waypoint wp : route.waypointsFrom(from.id())) {
            double wpDist = Math.sqrt(Math.pow(wp.x() + 0.5 - this.getX(), 2)
                    + Math.pow(wp.z() + 0.5 - this.getZ(), 2));
            if (wpDist < 4.0) continue; // gia' passato/qui
            wps.add(wp);
        }
        if (wps.isEmpty()) return false;
        activeRouteWps = wps;
        activeRouteIndex = 0;
        activeRouteFinal = target;
        activeRouteFromId = from.id();
        activeRouteToId = dest.id();
        activeRouteLegSince = now;
        activeRouteLegRetries = 0;
        metrics.routeReuses++;
        issueRouteLeg(level, speed, urgent);
        return true;
    }

    private void issueRouteLeg(ServerLevel level, double speed, boolean urgent) {
        if (activeRouteWps == null || activeRouteIndex >= activeRouteWps.size()) return;
        SpatialMemory.Waypoint wp = activeRouteWps.get(activeRouteIndex);
        activeRouteLegSince = level.getGameTime();
        issuingRouteLeg = true;
        try {
            navigateTo(wp.x() + 0.5, wp.y(), wp.z() + 0.5,
                    Math.max(speed, 0.82), urgent);
        } finally {
            issuingRouteLeg = false;
        }
    }

    private void cancelRouteFollower() {
        activeRouteWps = null;
        activeRouteFinal = null;
        activeRouteIndex = 0;
        activeRouteFromId = -1;
        activeRouteToId = -1;
    }

    /** Viaggio fallito (incastro/timeout): la strada si ricorda e si evita. */
    private void failSpatialJourney(ServerLevel level) {
        if (brain.spatial().journeyActive()) {
            brain.spatial().finishJourney(false);
        }
        cancelRouteFollower();
        journeyFinal = null;
        journeyDestPlaceId = -1;
    }

    /** Arrivo esplicito (carovana: arrivo a raggio, non sul punto). */
    private void finishSpatialJourney(ServerLevel level, boolean success) {
        if (brain.spatial().journeyActive()) {
            SpatialMemory.Route route = brain.spatial().finishJourney(success);
            if (success && route != null) shareRouteToBoard(level, route);
        }
        cancelRouteFollower();
        journeyFinal = null;
        journeyDestPlaceId = -1;
    }

    private void shareRouteToBoard(ServerLevel level, SpatialMemory.Route route) {
        CampRegistry.Camp camp = homeCamp(level);
        if (camp == null || route == null || route.waypoints().isEmpty()) return;
        Integer from = boardPlaceIdFor(camp, brain.spatial().placeById(route.fromId()));
        Integer to = boardPlaceIdFor(camp, brain.spatial().placeById(route.toId()));
        if (from != null && to != null) {
            camp.spatialBoard.importRoute(from, to, route.waypoints(),
                    route.familiarity());
            CampRegistry.get(level).spatialBoardChanged();
        }
    }

    /**
     * A tick: briciole della strada percorsa, avanzamento tappe della
     * rotta riusata, arrivo (commit rotta + ritorno a posto noto).
     * Costo O(1): distanze, niente scansioni.
     */
    private void tickSpatialJourney(ServerLevel level, long now) {
        if (sleepingInBed || swimAction != WaterNavigation.SwimAction.NONE
                || boatPhase != BOAT_PHASE_NONE || this.isPassenger()) {
            cancelRouteFollower();
            return;
        }
        // Briciole: ogni ~4 blocchi di spostamento vero.
        if (brain.spatial().journeyActive() && lastTrailPos != null
                && this.blockPosition().distSqr(lastTrailPos) >= 16) {
            BlockPos feet = this.blockPosition();
            boolean portal = (gatePosKnown != null
                    && feet.distSqr(gatePosKnown) <= 6)
                    || (openedEntrancePos != null
                    && feet.distSqr(openedEntrancePos) <= 6)
                    || (chunkLoaded(level, feet)
                    && (level.getBlockState(feet).is(BlockTags.FENCE_GATES)
                    || level.getBlockState(feet).getBlock() instanceof DoorBlock));
            brain.spatial().addTrailPoint(feet.getX(), feet.getY(), feet.getZ(), portal);
            lastTrailPos = feet;
        }
        // Rotta riusata: tappa raggiunta -> prossima; tappa bloccata ->
        // un riprova, poi abbandono con fallimento ricordato e A* diretto.
        if (activeRouteWps != null && activeRouteFinal != null) {
            double finalDistSqr = Math.pow(activeRouteFinal.x - this.getX(), 2)
                    + Math.pow(activeRouteFinal.z - this.getZ(), 2);
            if (finalDistSqr <= 6.76) {
                cancelRouteFollower(); // arrivato comunque: commit sotto
            } else {
            SpatialMemory.Waypoint wp = activeRouteWps.get(activeRouteIndex);
            double wpDistSqr = Math.pow(wp.x() + 0.5 - this.getX(), 2)
                    + Math.pow(wp.z() + 0.5 - this.getZ(), 2);
            if (wpDistSqr <= 5.76) { // entro 2,4 blocchi
                activeRouteIndex++;
                activeRouteLegRetries = 0;
                if (activeRouteIndex >= activeRouteWps.size()) {
                    Vec3 finalTarget = activeRouteFinal;
                    cancelRouteFollower();
                    issuingRouteLeg = true;
                    try {
                        navigateTo(finalTarget.x, finalTarget.y, finalTarget.z,
                                0.85, false);
                    } finally {
                        issuingRouteLeg = false;
                    }
                } else {
                    issueRouteLeg(level, 0.85, false);
                }
            } else if (now - activeRouteLegSince > 400
                    || (this.getNavigation().isDone()
                    && now - activeRouteLegSince > 100 && wpDistSqr > 9.0)) {
                if (activeRouteLegRetries < 1) {
                    activeRouteLegRetries++;
                    issueRouteLeg(level, 0.9, true);
                } else {
                    brain.spatial().recordRouteFailure(
                            activeRouteFromId, activeRouteToId);
                    Vec3 finalTarget = activeRouteFinal;
                    cancelRouteFollower();
                    issuingRouteLeg = true;
                    try {
                        navigateTo(finalTarget.x, finalTarget.y, finalTarget.z,
                                0.85, false);
                    } finally {
                        issuingRouteLeg = false;
                    }
                }
            }
            return; // l'arrivo finale si valuta a rotta conclusa
            }
        }
        // Arrivo alla meta del viaggio tracciato.
        if (journeyFinal != null && !isCaravanTravelling()) {
            double distSqr = Math.pow(journeyFinal.x - this.getX(), 2)
                    + Math.pow(journeyFinal.z - this.getZ(), 2);
            if (distSqr <= 6.76 && (this.getNavigation().isDone() || distSqr <= 3.24)) {
                boolean knownDest = journeyDestPlaceId > 0;
                long travelledTicks = now - journeyStartTick;
                finishSpatialJourney(level, true);
                if (knownDest && travelledTicks > 40) metrics.knownPlaceReturns++;
            }
        }
    }

    /** Riassunto debug memoria spaziale personale. */
    public String spatialSummary() {
        return brain.spatial().summary();
    }

    // ================= Fluidita' movimento =================
    // Problema di partenza: ogni think (~10 tick) richiamava
    // navigation.moveTo anche a meta' invariata (casa, mining, inseguimento,
    // segui-genitore): path ricalcolato da zero, nodo corrente resettato,
    // direzione/velocita' a scatti e CPU sprecata. Qui sotto: una sola
    // porta d'ingresso che ricorda l'ultima meta e non ricalcola se non
    // serve, rampa di velocita' con rallentamento in arrivo, rotazioni
    // limitate per tick e watchdog anti-incastro. Niente path smoothing
    // fai-da-te (saltare nodi = tagliare porte/angoli/dirupi): la curva
    // la fanno il limite di rotazione e l'inerzia vanilla.

    /** Modificatore effettivo: passo personale; da calmo, ferito/affamato
     *  rallenta (in fuga no: adrenalina, e deve poter scappare). */
    private double adjustedSpeed(double speed, boolean urgent) {
        double factor = paceFactor;
        if (!urgent) {
            if (this.getHealth() < 8.0f) factor *= 0.85;
            if (foodLevel <= 2) factor *= 0.88;
            // Vitalita' bassa: passo lento e stanco (in fuga no, adrenalina).
            if (vitalityBand == VitalityTimer.Band.LOW) factor *= 0.85;
            else if (vitalityBand == VitalityTimer.Band.CRITICAL
                    || vitalityBand == VitalityTimer.Band.EMPTY) factor *= 0.7;
        } else {
            // Compenso parziale eta' in urgenza: senza, l'anziano (base
            // 0.75x) in fuga resterebbe sotto il creeper (0.25) e il bebe'
            // non recupererebbe mai il genitore. Da calmo l'eta' si sente.
            factor /= Math.sqrt(family.stage().speedFactor);
        }
        return speed * factor;
    }

    private double horizontalSpeedSqr() {
        Vec3 v = this.getDeltaMovement();
        return v.x * v.x + v.z * v.z;
    }

    /**
     * Va a un punto senza ricalcolare il path se la meta e' (quasi) la
     * stessa e la navigazione e' gia' in corso: aggiorna solo la velocita'
     * desiderata (la rampa la applica easeNavigationSpeed). Se la stessa
     * meta e' appena fallita/raggiunta, backoff breve invece di riprovare
     * a ogni think contro un muro (vibrazione + pathfinding continuo).
     */
    private boolean navigateTo(double x, double y, double z, double speed, boolean urgent) {
        if (this.level() instanceof ServerLevel level
                && swimAction == WaterNavigation.SwimAction.NONE
                && boatPhase == BOAT_PHASE_NONE && !this.isPassenger()
                && !sleepingInBed) {
            // Memoria spaziale: traccia il viaggio e, se la strada verso
            // un luogo noto e' gia' stata percorsa con successo, la riusa
            // a tappe (waypoint/portali) invece di affidarsi solo all'A*
            // locale. True = tappa di rotta gia' emessa, niente altro.
            if (onSpatialNavigateTarget(level, new Vec3(x, y, z), speed, urgent)) {
                return true;
            }
            Vec3 target = new Vec3(x, y, z);
            if (crossesHomeFence(target)) {
                return startGateRoute(level, target, speed, urgent);
            }
            if (gatePhase == GATE_TO_FINAL) finishGateRoute(level, true);
            else if (gatePhase != GATE_NONE && gateFinal != null
                    && target.distanceToSqr(gateFinal) > 16.0) cancelGateRoute();
        }
        return navigateToDirect(x, y, z, speed, urgent);
    }

    private boolean navigateToDirect(double x, double y, double z, double speed, boolean urgent) {
        long now = this.level().getGameTime();
        // Passeggero in barca / preparazione barca: comanda tickBoat,
        // niente path da seduto o mete che interrompono il craft a riva.
        if (boatPhase == BOAT_PHASE_PREP && urgent) {
            boatPhase = BOAT_PHASE_NONE; // fuga: molla il craft, scappa
            boatFinalGoal = null;
        } else if (boatPhase != BOAT_PHASE_NONE) return true;
        if (this.isPassenger() && this.getVehicle() instanceof Boat) return false;
        if (swimAction != WaterNavigation.SwimAction.NONE) {
            // Impegno di nuoto: le mete ripetute del think (tappe carovana,
            // wander, rientro serale) NON devono combattere con la direzione
            // di nuoto (era l'oscillazione avanti-indietro). Aggiorna solo la
            // meta finale; una meta urgente davvero diversa (fuga) ri-decide.
            Vec3 wanted = new Vec3(x, y, z);
            if (urgent && swimTarget != null
                    && wanted.distanceToSqr(swimTarget) > 144.0
                    && this.level() instanceof ServerLevel serverLevel) {
                navTargetPos = wanted;
                swimAction = WaterNavigation.SwimAction.NONE;
                beginSwimDecision(serverLevel, now, true);
            } else if (!isCaravanTravelling() && !migrating) {
                swimFinalGoal = wanted;
            }
            return true;
        }
        if (detourWaypoint != null && !urgent) {
            Vec3 wanted = new Vec3(x, y, z);
            boolean toDetour = wanted.distanceToSqr(detourWaypoint) < 4.0;
            boolean homeward = home != null && !isCaravanTravelling() && !migrating
                    && wanted.distanceToSqr(Vec3.atCenterOf(home)) < 36.0
                    && (detourFinalGoal == null
                        || detourFinalGoal.distanceToSqr(Vec3.atCenterOf(home)) > 36.0);
            if (homeward) {
                clearDetour(); // sera/notte/famiglia: la rotta alternativa si annulla
            } else if (!toDetour && (isCaravanTravelling() || migrating
                    || (detourFinalGoal != null
                        && wanted.distanceToSqr(detourFinalGoal) < 784.0))) {
                // Viaggio/esplorazione continua lungo la costa, non rientra
                // in acqua allo stesso punto: redirect al waypoint di terra.
                return navigateTo(detourWaypoint.x, detourWaypoint.y,
                        detourWaypoint.z, speed, false);
            }
        }
        double adjusted = adjustedSpeed(speed, urgent);
        Vec3 target = new Vec3(x, y, z);
        boolean sameTarget = navTargetEntityId == null && navTargetPos != null
                && target.distanceToSqr(navTargetPos) < 2.25; // entro 1.5 blocchi
        if (!this.getNavigation().isDone() && sameTarget) {
            navTargetSpeed = adjusted;
            return true;
        }
        // Meta' leggermente spostata (fuga ricalcolata a ogni scan, target
        // che si muove piano): tieni il path corrente per ~1s invece di
        // resettare il nodo a ogni think. Oltre, o meta' lontana, ricalcola.
        if (!this.getNavigation().isDone() && navTargetEntityId == null
                && navTargetPos != null
                && target.distanceToSqr(navTargetPos) < 16.0
                && now - lastNavIssueTick < 20) {
            navTargetSpeed = adjusted;
            return true;
        }
        if (this.getNavigation().isDone() && sameTarget && !urgent
                && now < navBackoffUntilTick) {
            return false;
        }
        boolean wasMoving = !this.getNavigation().isDone();
        boolean ok = this.getNavigation().moveTo(x, y, z, adjusted);
        navTargetPos = target;
        navTargetEntityId = null;
        navEntityPosAtIssue = null;
        navTargetSpeed = adjusted;
        lastNavIssueTick = now;
        navBackoffUntilTick = now + (ok ? 30 : 50);
        if (ok && !wasMoving && horizontalSpeedSqr() < 0.0025) {
            // Partenza da fermo: rampa morbida invece di scatto iniziale.
            easedNavSpeed = Math.min(easedNavSpeed, adjusted * 0.45);
        }
        return ok;
    }

    /**
     * Segue/insegue un'entita' senza ricalcolare a ogni think: si ricalcola
     * solo se l'entita' si e' spostata di oltre 3 blocchi da dove stava
     * alla richiesta (o il path e' finito). Inseguimento/fuga restano
     * reattivi entro ~3 blocchi, senza reset del nodo ogni 10 tick.
     */
    private boolean navigateToEntity(Entity target, double speed, boolean urgent) {
        if (target == null) return false;
        cancelRouteFollower(); // meta' mobile: la rotta a tappe non comanda piu'
        if (this.isPassenger() && this.getVehicle() instanceof Boat) return false;
        if (swimAction != WaterNavigation.SwimAction.NONE) {
            // Come navigateTo: in acqua comanda l'impegno di nuoto.
            if (urgent && swimTarget != null
                    && target.position().distanceToSqr(swimTarget) > 144.0
                    && this.level() instanceof ServerLevel serverLevel) {
                navTargetPos = target.position();
                swimAction = WaterNavigation.SwimAction.NONE;
                beginSwimDecision(serverLevel, this.level().getGameTime(), true);
            } else {
                swimFinalGoal = target.position();
            }
            return true;
        }
        long now = this.level().getGameTime();
        double adjusted = adjustedSpeed(speed, urgent);
        boolean sameEntity = target.getUUID().equals(navTargetEntityId);
        boolean targetMoved = navEntityPosAtIssue == null
                || target.position().distanceToSqr(navEntityPosAtIssue) > 9.0;
        if (!this.getNavigation().isDone() && sameEntity && !targetMoved) {
            navTargetSpeed = adjusted;
            return true;
        }
        if (this.getNavigation().isDone() && sameEntity && !targetMoved && !urgent
                && now < navBackoffUntilTick) {
            return false;
        }
        boolean wasMoving = !this.getNavigation().isDone();
        boolean ok = this.getNavigation().moveTo(target, adjusted);
        navTargetPos = target.position();
        navTargetEntityId = target.getUUID();
        navEntityPosAtIssue = target.position();
        navTargetSpeed = adjusted;
        lastNavIssueTick = now;
        navBackoffUntilTick = now + (ok ? 30 : 50);
        if (ok && !wasMoving && horizontalSpeedSqr() < 0.0025) {
            easedNavSpeed = Math.min(easedNavSpeed, adjusted * 0.45);
        }
        return ok;
    }

    /** Waypoint urgente (strafe): salta i guard anti-ricalcolo, throttle del chiamante. */
    private boolean navigateToForced(double x, double y, double z, double speed) {
        if (this.isPassenger() && this.getVehicle() instanceof Boat) return false;
        if (swimAction != WaterNavigation.SwimAction.NONE
                && this.level() instanceof ServerLevel serverLevel) {
            // Waypoint urgente (fuoco/strafe) in acqua: ri-decidi il nuoto
            // verso quella direzione invece di pathfinding che affonda.
            navTargetPos = new Vec3(x, y, z);
            swimAction = WaterNavigation.SwimAction.NONE;
            beginSwimDecision(serverLevel, this.level().getGameTime(), true);
            return true;
        }
        double adjusted = adjustedSpeed(speed, true);
        boolean ok = this.getNavigation().moveTo(x, y, z, adjusted);
        navTargetPos = new Vec3(x, y, z);
        navTargetEntityId = null;
        navEntityPosAtIssue = null;
        navTargetSpeed = adjusted;
        lastNavIssueTick = this.level().getGameTime();
        navBackoffUntilTick = lastNavIssueTick + 30;
        return ok;
    }

    /** Ferma la navigazione e dimentica la meta: la prossima richiesta
     *  ricalcola davvero (niente backoff su una meta abbandonata). */
    private void stopNavigation() {
        if (!this.getNavigation().isDone()) this.getNavigation().stop();
        navTargetPos = null;
        navTargetEntityId = null;
        navEntityPosAtIssue = null;
        navTargetSpeed = 0.0;
    }

    /**
     * Rampa velocita' + rallentamento in arrivo, applicati prima del tick
     * vanilla (la navigazione legge il modificatore nel suo tick).
     * Accelerazione dolce da calmo, piu' pronta in urgenza; negli ultimi
     * 3 blocchi verso una meta fissa scende fino al 55%: niente arrivi
     * di botto contro il falo'/il blocco da minare. Seguire un'entita'
     * non rallenta (deve tenere il passo). Costo O(1) a tick.
     */
    private void easeNavigationSpeed() {
        if (this.getNavigation().isDone() || navTargetSpeed <= 0.0) {
            easedNavSpeed = Math.max(0.0, easedNavSpeed - 0.08);
            return;
        }
        double desired = navTargetSpeed;
        if (navTargetEntityId == null && navTargetPos != null) {
            double dist = Math.sqrt(this.position().distanceToSqr(navTargetPos));
            if (dist < 3.0) desired *= 0.55 + 0.45 * (dist / 3.0);
        }
        double rate = desired > easedNavSpeed
                ? (navTargetSpeed >= 1.0 ? 0.09 : 0.05) : 0.07;
        if (easedNavSpeed < desired) {
            easedNavSpeed = Math.min(desired, easedNavSpeed + rate);
        } else {
            easedNavSpeed = Math.max(desired, easedNavSpeed - rate);
        }
        this.getNavigation().setSpeedModifier(Math.max(0.05, easedNavSpeed));
    }

    private static float clampAngleStep(float before, float after, float maxStep) {
        float diff = Mth.wrapDegrees(after - before);
        return before + Mth.clamp(diff, -maxStep, maxStep);
    }

    /**
     * Rotazioni morbide: il MoveControl vanilla gira fino a 90 gradi in un
     * tick verso il nodo successivo (scatto visibile, specie nelle
     * inversioni). Qui, dopo il tick vanilla e prima del prossimo
     * spostamento, limito il passo per tick: ~20 gradi da calmo, ~34 in
     * urgenza (raggio di curva ~mezzo blocco: porte e angoli restano
     * percorribili, il path non cambia). Testa entro 70 gradi dal busto.
     */
    private void smoothRotations(float yawBefore, float bodyBefore,
                                 float headBefore, float pitchBefore) {
        if (!this.isAlive() || this.isPassenger()) return;
        boolean urgentTurn = navTargetSpeed >= 1.0 || horizontalSpeedSqr() > 0.0784;
        this.setYRot(clampAngleStep(yawBefore, this.getYRot(), urgentTurn ? 34.0f : 20.0f));
        this.yBodyRot = clampAngleStep(bodyBefore, this.yBodyRot, urgentTurn ? 30.0f : 18.0f);
        this.yHeadRot = clampAngleStep(headBefore, this.yHeadRot, urgentTurn ? 36.0f : 22.0f);
        float headDiff = Mth.wrapDegrees(this.yHeadRot - this.yBodyRot);
        if (headDiff > 70.0f) this.yHeadRot = this.yBodyRot + 70.0f;
        else if (headDiff < -70.0f) this.yHeadRot = this.yBodyRot - 70.0f;
        this.setXRot(clampAngleStep(pitchBefore, this.getXRot(), 14.0f));
    }

    /** Sguardo libero solo da fermo (o quasi): in cammino la testa segue
     *  corpo/direzione, come una persona che guarda dove va. */
    private boolean canLookAround() {
        return this.getNavigation().isDone() && horizontalSpeedSqr() < 0.0025;
    }

    /**
     * Watchdog incastro su progresso netto: in 4 secondi vissuti, mentre
     * cerca di muoversi lontano dalla meta, ne' spostamento ne'
     * avvicinamento alla meta = incastrato o in oscillazione tra mete
     * alternate. In nuoto/barca comandano i loro timeout dedicati.
     */
    private ServerLevel level0() { return (ServerLevel) this.level(); }

    private void stuckWatchdog(long now) {
        // Nuoto e barca hanno i loro controlli di progresso/timeout.
        if (swimAction != WaterNavigation.SwimAction.NONE
                || (this.isPassenger() && this.getVehicle() instanceof Boat)) {
            stuckCheckPos = null;
            return;
        }
        if (now < nextStuckCheckTick) return;
        nextStuckCheckTick = now + 40;
        Vec3 pos = this.position();
        double goalDist = navTargetPos == null ? Double.MAX_VALUE
                : Math.sqrt((pos.x - navTargetPos.x) * (pos.x - navTargetPos.x)
                        + (pos.z - navTargetPos.z) * (pos.z - navTargetPos.z));
        boolean tryingToMove = !this.getNavigation().isDone()
                || (this.isInWater() && goalDist > 4.0);
        if (!tryingToMove || goalDist <= 2.5) {
            stuckCheckPos = pos;
            stuckWindowStartTick = now;
            stuckWindowGoalDist = goalDist;
            stuckWindowTarget = navTargetPos;
            return;
        }
        if (stuckCheckPos == null) {
            stuckCheckPos = pos;
            stuckWindowStartTick = now;
            stuckWindowGoalDist = goalDist;
            stuckWindowTarget = navTargetPos;
            return;
        }
        // Finestra di 4s vissuti indipendente dall'ultima richiesta di path:
        // mete alternate (casa <-> meta) non resettano piu' il timer, e
        // l'oscillazione sul posto viene vista come zero progresso netto
        // sia in spostamento sia in avvicinamento alla meta.
        if (now - stuckWindowStartTick < 80) return;
        double displacement = Math.sqrt(
                (pos.x - stuckCheckPos.x) * (pos.x - stuckCheckPos.x)
                + (pos.z - stuckCheckPos.z) * (pos.z - stuckCheckPos.z));
        // Progresso verso meta valido solo se la meta e' la stessa della
        // finestra: un cambio meta non deve simulare progresso.
        boolean sameGoal = stuckWindowTarget != null && navTargetPos != null
                && stuckWindowTarget.distanceToSqr(navTargetPos) < 16.0;
        double goalProgress = sameGoal ? stuckWindowGoalDist - goalDist : 0.0;
        stuckCheckPos = pos;
        stuckWindowStartTick = now;
        stuckWindowGoalDist = goalDist;
        stuckWindowTarget = navTargetPos;
        if (displacement >= 0.6 || goalProgress >= 0.6) return;
        // Contratto anti-stuck: abbandona meta, registra fallimento
        // (apprendimento), sceglie altro al prossimo think.
        brain.recordDanger(this.blockPosition(), 0.55);
        brain.recordOutcome("move", "blocked", false, 0.6);
        failSpatialJourney(level0()); // strada fallita: ricordata ed evitata
        if (mineTarget != null) {
            blacklistMine(mineTarget, mineKind, now);
            clearMineTarget(level0());
        }
        if (this.isInWater()) {
            // In acqua senza impegno attivo (acqua bassa diventata profonda,
            // reload a mollo): decidi il nuoto invece di fermarti.
            beginSwimDecision(level0(), now, false);
            return;
        }
        if (detourWaypoint != null && detourFinalGoal != null) {
            // Waypoint di costa irraggiungibile: altro lato/offset piu'
            // largo, il viaggio continua invece di arrendersi.
            waterFailureCount++;
            Vec3 finalGoal = detourFinalGoal;
            clearDetour();
            startLandDetour(level0(), finalGoal, now);
            return;
        }
        stopNavigation();
        nextWanderTick = Math.max(nextWanderTick, now + 20 + this.random.nextInt(20));
        nextActionTick = Math.min(nextActionTick, now + 40);
        stuckCheckPos = null;
    }

    // ================= Acqua: nuoto, rive, rotta di terra, barche =================
    // Playtest: esploratore/mercante in acqua provavano a tornare a terra e
    // non proseguivano. Cause: nessuna navigazione nuoto (GroundPathNavigation
    // + FloatGoal senza spinta), tickHazardSafety che richiamava a homeSpot
    // alle spalle ogni secondo, think che rimetteva la meta opposta (tappe
    // carovana/wander senza controllo fluidi): oscillazione, e watchdog che
    // non scattava perche' il timer si resettava a ogni meta alternata.
    // Qui: decisione all'ingresso (WaterNavigation, logica pura), impegno
    // verso l'uscita oltre l'acqua o verso la riva vicina, sterzo in
    // superficie con risalita per aria, salita sulla riva, memoria del
    // fallimento (ExperienceMemory) e rotta di terra lungo la costa che
    // continua esplorazione/commercio. Barche: mai salire per collisione,
    // se passeggero scende a riva (anti-trappola con timeout).

    /** Mai passeggero di una barca altrui per collisione/pathfinding:
     *  in vanilla una barca raccoglie i mob che la toccano, e l'NPC
     *  restava intrappolato senza saper scendere ne' guidare. L'uso vero
     *  della barca (craft/posa/guida) potra' alzare intentionalBoatRide. */
    @Override
    protected boolean canRide(Entity vehicle) {
        if (vehicle instanceof Boat && !intentionalBoatRide) return false;
        return super.canRide(vehicle);
    }

    @Override
    public boolean startRiding(Entity vehicle, boolean force) {
        if (vehicle instanceof Boat && !intentionalBoatRide) return false;
        return super.startRiding(vehicle, force);
    }

    private boolean isFluidAt(ServerLevel level, int x, int y, int z) {
        return chunkLoaded(level, x, z)
                && !level.getFluidState(new BlockPos(x, y, z)).isEmpty();
    }

    private boolean isWaterAt(ServerLevel level, BlockPos pos) {
        return chunkLoaded(level, pos)
                && !level.getFluidState(pos).isEmpty()
                && !level.getBlockState(pos).is(Blocks.LAVA);
    }

    /** Acqua profonda: fluido ai piedi e sotto, o non tocca terra.
     *  Il guado basso (1 blocco) resta pathfinding normale. */
    private boolean inDeepWater(ServerLevel level) {
        if (!this.isInWater() || this.isPassenger()) return false;
        BlockPos feet = this.blockPosition();
        return isWaterAt(level, feet)
                && (isWaterAt(level, feet.below()) || !this.onGround());
    }

    private double horizDistTo(double x, double z) {
        double dx = x - this.getX(), dz = z - this.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Cella asciutta in piedi in questa colonna, entro tolleranze da refY:
     *  suolo solido sotto, piedi/testa liberi e senza fluido. Null se no. */
    private BlockPos dryStandInColumn(ServerLevel level, int x, int z,
                                      double refY, double tolUp, double tolDown) {
        if (!chunkLoaded(level, x, z)) return null;
        int topY = level.getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        for (int standY = topY; standY > topY - 4; standY--) {
            if (standY > refY + tolUp || standY < refY - tolDown) continue;
            BlockPos feet = new BlockPos(x, standY, z);
            BlockPos ground = feet.below();
            if (!level.getBlockState(ground).isFaceSturdy(level, ground, Direction.UP)) continue;
            if (isFluidAt(level, x, standY, z)) continue;
            if (!level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()) continue;
            BlockPos head = feet.above();
            if (!level.getBlockState(head).getCollisionShape(level, head).isEmpty()) continue;
            return feet;
        }
        return null;
    }

    /** Prima riva asciutta salibile nella direzione data, o null entro maxDist
     *  (o al confine dei chunk caricati: oltre e' ignoto, mai generare). */
    private BlockPos findShoreToward(ServerLevel level, double dirX, double dirZ, int maxDist) {
        double len = Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (!(len > 0.001)) return null;
        double ux = dirX / len, uz = dirZ / len;
        for (int d = 2; d <= maxDist; d++) {
            int x = (int) Math.floor(this.getX() + ux * d);
            int z = (int) Math.floor(this.getZ() + uz * d);
            if (!chunkLoaded(level, x, z)) return null;
            BlockPos shore = dryStandInColumn(level, x, z, this.getY(), 2.6, 3.0);
            if (shore != null) return shore;
        }
        return null;
    }

    /** Riva asciutta salibile piu' vicina in qualsiasi direzione (16 raggi). */
    private BlockPos findNearestShore(ServerLevel level, int maxRadius) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < 16; i++) {
            double angle = i * Math.PI / 8.0;
            BlockPos shore = findShoreToward(level, Math.cos(angle), Math.sin(angle), maxRadius);
            if (shore == null) continue;
            double dist = horizDistTo(shore.getX() + 0.5, shore.getZ() + 0.5);
            if (dist < bestDist) { bestDist = dist; best = shore; }
        }
        return best;
    }

    /** Punto asciutto in piedi vicino a (cx,cz): discesa barca / waypoint costa. */
    private BlockPos findDryStandNear(ServerLevel level, double cx, double cz,
                                      double refY, int radius, double tolUp, double tolDown) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = (int) Math.floor(cx) + dx;
                int z = (int) Math.floor(cz) + dz;
                BlockPos stand = dryStandInColumn(level, x, z, refY, tolUp, tolDown);
                if (stand == null) continue;
                double score = (stand.getX() + 0.5 - cx) * (stand.getX() + 0.5 - cx)
                        + (stand.getZ() + 0.5 - cz) * (stand.getZ() + 0.5 - cz);
                if (score < bestScore) { bestScore = score; best = stand; }
            }
        }
        return best;
    }

    /** Meta finale che l'NPC stava perseguendo entrando in acqua, o null. */
    private Vec3 swimGoalCandidate() {
        if (isCaravanTravelling() && caravanDest != null) return Vec3.atCenterOf(caravanDest);
        if (migrating && !Double.isNaN(migrateAngle)) {
            return new Vec3(this.getX() + Math.cos(migrateAngle) * 48.0,
                    this.getY(), this.getZ() + Math.sin(migrateAngle) * 48.0);
        }
        if (navTargetPos != null) return navTargetPos;
        if (detourFinalGoal != null) return detourFinalGoal;
        return null;
    }

    /** Fallimenti di attraversamento ricordati vicino a qui (luoghi WATER
     *  con piu' fallimenti che successi): l'esperienza stringe la prudenza. */
    private int rememberedWaterFailuresHere() {
        int failures = 0;
        for (ExperienceMemory.Place place : brain.memory().places()) {
            if (place.kind() != ExperienceMemory.PlaceKind.WATER) continue;
            double dx = place.x() - this.getX(), dz = place.z() - this.getZ();
            if (dx * dx + dz * dz <= 256.0 && place.failures() > place.successes()) {
                failures += place.failures() - place.successes();
            }
        }
        for (SpatialMemory.Place place : brain.spatial().placesOfKind(
                SpatialMemory.PlaceKind.WATER)) {
            double dx = place.x() - this.getX(), dz = place.z() - this.getZ();
            if (dx * dx + dz * dz <= 256.0 && place.failures() > place.successes()) {
                failures += place.failures() - place.successes();
            }
        }
        return failures;
    }

    private void setWaterMalus(boolean avoidWater) {
        this.setPathfindingMalus(PathType.WATER, avoidWater ? 24.0f : 8.0f);
        this.setPathfindingMalus(PathType.WATER_BORDER, avoidWater ? 12.0f : 4.0f);
    }

    /**
     * Decisione all'ingresso in acqua profonda: attraversare impegnati
     * verso l'uscita nella direzione della meta, oppure uscire alla riva
     * vicina e cercare rotta di terra. Misura la larghezza vera dell'acqua
     * verso la meta (scansione solo in chunk caricati) e consulta memoria,
     * abilita' nuoto, mestiere, eta', salute e fame.
     */
    private double personalMaxCrossingWidth() {
        return WaterNavigation.maxCrossingWidth(
                "esploratore".equals(job) || "mercante".equals(job) || isCaravanTravelling(),
                family.stage().isMinor(), family.stage() == LifeStage.ELDER,
                this.getMaxHealth() <= 0 ? 1.0 : this.getHealth() / this.getMaxHealth(),
                foodLevel, brain.memory().skillLevel("nuoto"),
                brain.memory().preferenceFor("swim", "crossing"));
    }

    private static final Item[] BOAT_PLANKS = {Items.OAK_PLANKS, Items.BIRCH_PLANKS,
            Items.SPRUCE_PLANKS, Items.JUNGLE_PLANKS, Items.ACACIA_PLANKS,
            Items.DARK_OAK_PLANKS, Items.MANGROVE_PLANKS, Items.CHERRY_PLANKS};

    private int countBoatPlanks() {
        int total = 0;
        for (Item plank : BOAT_PLANKS) total += countItem(plank);
        return total;
    }

    /** Barca in inventario o 5 assi per craftarla (ricetta vanilla). */
    private boolean hasBoatMaterials() {
        return countItem(Items.OAK_BOAT) > 0 || countBoatPlanks() >= 5;
    }

    private void beginSwimDecision(ServerLevel level, long now, boolean urgent) {
        Vec3 goal = swimGoalCandidate();
        swimEntryPos = this.position();
        swimSidestepCount = 0;
        swimSidestepTarget = null;
        if (goal == null) {
            BlockPos shore = findNearestShore(level, 36);
            Vec3 target = shore != null ? Vec3.atBottomCenterOf(shore)
                    : Vec3.atBottomCenterOf(homeSpot(level));
            startSwim(WaterNavigation.SwimAction.SWIM_TO_SHORE, target, null,
                    horizDistTo(target.x, target.z), now);
            return;
        }
        double goalDist = horizDistTo(goal.x, goal.z);
        BlockPos farShore = goalDist > 3.0
                ? findShoreToward(level, goal.x - this.getX(), goal.z - this.getZ(), 72)
                : null;
        double farDist = farShore == null ? -1.0
                : horizDistTo(farShore.getX() + 0.5, farShore.getZ() + 0.5);
        double maxWidth = personalMaxCrossingWidth();
        // Fuga: niente craft, ma una barca vuota gia' pronta vicino si
        // prende e si guida via; altrimenti nuoto con limite allungato.
        if (urgent && !family.stage().isMinor() && tryBoardNearbyBoat(level, goal, now)) {
            return;
        }
        int failuresHere = rememberedWaterFailuresHere();
        WaterNavigation.SwimAction action = WaterNavigation.decideEntry(
                new WaterNavigation.EntryFacts(farDist, -1.0, goalDist,
                        maxWidth, failuresHere, urgent));
        if (action == WaterNavigation.SwimAction.SWIM_TO_GOAL) {
            clearDetour();
            Vec3 target = farShore != null ? Vec3.atBottomCenterOf(farShore) : goal;
            startSwim(action, target, goal,
                    farDist > 0 ? farDist : goalDist, now);
            return;
        }
        // Attraversamento rifiutato: acqua troppo larga/ignota o gia'
        // fallita qui. Se la meta e' oltre, e' un fallimento da ricordare
        // (punishment vero) e da aggirare via terra, non un ritorno a casa.
        BlockPos shore = findNearestShore(level, 36);
        Vec3 target = shore != null ? Vec3.atBottomCenterOf(shore)
                : Vec3.atBottomCenterOf(homeSpot(level));
        double width = farDist > 0 ? farDist : 72.0;
        boolean homeward = home != null && !isCaravanTravelling() && !migrating
                && goal.distanceToSqr(Vec3.atCenterOf(home)) < 64.0;
        // Acqua larga verso meta/campo oltre l'acqua: uscito a riva
        // prepara la barca vera invece della rotta di terra.
        WaterNavigation.CrossingMode mode = WaterNavigation.decideCrossingMode(
                farShore != null, farDist, maxWidth, hasBoatMaterials(),
                urgent, family.stage().isMinor(), now < boatCooldownUntilTick);
        if (mode == WaterNavigation.CrossingMode.BOAT && goalDist > 12.0) {
            pendingBoatGoal = goal;
            pendingBoatLanding = farShore != null
                    ? Vec3.atBottomCenterOf(farShore) : null;
        } else if (goalDist > 12.0 && !homeward) {
            waterFailureCount++;
            recordSwimOutcome(false, width);
        }
        startSwim(WaterNavigation.SwimAction.SWIM_TO_SHORE, target,
                goal, horizDistTo(target.x, target.z), now);
    }

    private void startSwim(WaterNavigation.SwimAction action, Vec3 target,
                           Vec3 finalGoal, double estimatedWidth, long now) {
        swimAction = action;
        swimTarget = target;
        swimFinalGoal = finalGoal;
        swimEstimatedWidth = Math.max(2.0, estimatedWidth);
        swimStartTick = now;
        swimLastProgressTick = now;
        swimBestDist = horizDistTo(target.x, target.z);
        stopNavigation(); // il path terrestre in acqua combatte con lo sterzo
        navTargetPos = target; // watchdog/rotazioni sanno dove sta andando
        navTargetSpeed = 0.9;
    }

    private void clearSwim() {
        swimAction = WaterNavigation.SwimAction.NONE;
        swimTarget = null;
        swimFinalGoal = null;
        swimSidestepTarget = null;
        swimStartTick = -1;
        this.setSwimming(false);
    }

    /** Esito vero in memoria: reward/punishment con segno (il wrapper
     *  reward gia' firmato da WaterNavigation.crossingReward),
     *  luogo WATER e, per i fallimenti grossi, episodio memorabile. */
    private void recordSwimOutcome(boolean success, double width) {
        double reward = WaterNavigation.crossingReward(success, width);
        brain.memory().recordOutcome("swim", "crossing", "nuoto", success, reward,
                ExperienceMemory.LearningMode.PRACTICE, family.intelligence,
                false, false);
        Vec3 from = swimEntryPos != null ? swimEntryPos : this.position();
        Vec3 to = swimFinalGoal != null ? swimFinalGoal : this.position();
        int detail = 1 + (int) Math.floorMod(
                (long) Math.floor(Math.atan2(to.z - from.z, to.x - from.x)
                        / (Math.PI / 2.0)), 4L);
        BlockPos here = this.blockPosition();
        brain.memory().rememberPlace(ExperienceMemory.PlaceKind.WATER,
                here.getX(), here.getY(), here.getZ(), detail, success,
                success ? 0.0 : 0.35, 0.0, "crossing");
        // Memoria spaziale: posto di attraversamento acqua, condiviso
        // in bacheca se riuscito (i compagni imparano dove si passa).
        if (this.level() instanceof ServerLevel serverLevel) {
            if (success) {
                rememberSpatial(serverLevel, SpatialMemory.PlaceKind.WATER,
                        here, here, SpatialMemory.DETAIL_CROSSING, width, true);
            } else {
                brain.spatial().recordFailureAt(SpatialMemory.PlaceKind.WATER,
                        here.getX(), here.getY(), here.getZ(),
                        SpatialMemory.DETAIL_CROSSING);
            }
        }
        if (!success && width >= 20.0) {
            brain.memory().recordEpisode(ExperienceMemory.EpisodeKind.LOST,
                    "water-crossing", here.getX(), here.getY(), here.getZ(),
                    true, detail, -35.0, 58.0, ExperienceMemory.Source.LIVED);
        }
    }

    /** Superficie dell'acqua sopra i piedi (scan limitato, chunk caricati). */
    private double waterSurfaceY(ServerLevel level) {
        BlockPos pos = this.blockPosition();
        for (int i = 0; i < 10; i++) {
            if (!isWaterAt(level, pos.above())) break;
            pos = pos.above();
        }
        return pos.getY() + 0.9;
    }

    /**
     * Sterzo di nuoto in superficie: spinta orizzontale credibile verso
     * l'uscita impegnata, galleggiamento con testa fuori, risalita
     * prioritaria per aria, salto per salire sulla riva. Applicato dopo
     * il tick vanilla (come smoothRotations): la fisica dell'acqua del
     * tick successivo applica drag/buoyancy a questa velocita'.
     */
    private void steerSwim(ServerLevel level, long now) {
        Vec3 target = swimSidestepTarget != null && now < swimSidestepUntilTick
                ? swimSidestepTarget : swimTarget;
        if (target == null) return;
        double dx = target.x - this.getX(), dz = target.z - this.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        // Rotazione graduale verso la direzione di nuoto.
        if (dist > 0.05) {
            float desired = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
            float yaw = clampAngleStep(this.getYRot(), desired, 14.0f);
            this.setYRot(yaw);
            this.yBodyRot = yaw;
            this.yHeadRot = yaw;
            lookAtPoint(target.x, this.getY() + 1.4, target.z);
        }
        double airFraction = this.getMaxAirSupply() <= 0 ? 1.0
                : (double) this.getAirSupply() / this.getMaxAirSupply();
        long eyeTicks = eyeUnderwaterSinceTick < 0 ? 0 : now - eyeUnderwaterSinceTick;
        boolean surface = WaterNavigation.mustSurface(
                this.isUnderWater(), airFraction, eyeTicks);
        double speed = (swimAction == WaterNavigation.SwimAction.SWIM_TO_GOAL
                ? 0.135 : 0.125) * paceFactor;
        if (family.stage().isMinor()) speed *= 0.8;
        if (surface) speed *= 0.55; // prima l'aria, poi la direzione
        double desiredFeetY = waterSurfaceY(level) - 1.25; // testa fuori
        double vy = Mth.clamp((desiredFeetY - this.getY()) * 0.25, -0.06, 0.10);
        if (surface || this.isUnderWater()) {
            vy = Math.max(vy, 0.16);
            this.getJumpControl().jump();
        }
        // Salita sulla riva: vicino all'uscita asciutta piu' alta dei piedi,
        // salto + spinta come un player che esce dall'acqua su 1 blocco.
        if (dist < 2.4 && target.y > this.getY() + 0.35) {
            vy = Math.max(vy, 0.30);
            speed *= 1.3;
            this.getJumpControl().jump();
        }
        double vx = dist > 0.05 ? dx / dist * speed : 0.0;
        double vz = dist > 0.05 ? dz / dist * speed : 0.0;
        this.setDeltaMovement(vx, vy, vz);
        this.setSwimming(true);
    }

    /** Uscito dall'acqua: successo, o riva raggiunta e rotta di terra. */
    private void finishSwim(ServerLevel level, long now) {
        boolean wasGoal = swimAction == WaterNavigation.SwimAction.SWIM_TO_GOAL;
        Vec3 finalGoal = swimFinalGoal;
        double width = swimEstimatedWidth;
        clearSwim();
        stopNavigation();
        if (wasGoal) {
            if (width >= 5.0) recordSwimOutcome(true, width);
            setWaterMalus(false);
            // Prosegui verso la meta finale (esplorazione/rientro); carovana
            // e migrazione riprendono a tappe dal loro think.
            if (finalGoal != null && !isCaravanTravelling() && !migrating
                    && horizDistTo(finalGoal.x, finalGoal.z) > 3.0) {
                navigateTo(finalGoal.x, finalGoal.y, finalGoal.z, 0.78, false);
            }
            return;
        }
        // Riva vicina raggiunta: barca vera se pianificata, altrimenti
        // rotta di terra lungo la costa continuando viaggio/esplorazione.
        if (pendingBoatGoal != null) {
            Vec3 boatGoal = pendingBoatGoal;
            Vec3 landing = pendingBoatLanding;
            pendingBoatGoal = null;
            pendingBoatLanding = null;
            startBoatPrep(level, boatGoal, landing, now);
        } else if (finalGoal != null && horizDistTo(finalGoal.x, finalGoal.z) > 12.0) {
            startLandDetour(level, finalGoal, now);
        } else {
            setWaterMalus(false);
        }
    }

    /** Waypoint costiero dopo un fallimento: offset crescente, lato
     *  alternato, ancorato a terra asciutta se possibile; malus acqua
     *  alto finche' dura, cosi' il pathfinding non rientra allo stesso punto. */
    private void startLandDetour(ServerLevel level, Vec3 finalGoal, long now) {
        Vec3 entry = swimEntryPos != null ? swimEntryPos : this.position();
        double[] wp = WaterNavigation.detourWaypoint(entry.x, entry.z,
                finalGoal.x, finalGoal.z, Math.max(1, waterFailureCount),
                this.getUUID().hashCode());
        double wx = wp[0], wz = wp[1];
        // Waypoint in chunk non caricati: accorcia verso di se' (mai generare).
        for (int i = 0; i < 3 && !chunkLoaded(level, (int) Math.floor(wx), (int) Math.floor(wz)); i++) {
            wx = this.getX() + (wx - this.getX()) * 0.5;
            wz = this.getZ() + (wz - this.getZ()) * 0.5;
        }
        BlockPos dry = findDryStandNear(level, wx, wz, this.getY(), 8, 8.0, 8.0);
        detourWaypoint = dry != null ? Vec3.atBottomCenterOf(dry)
                : new Vec3(wx, this.getY(), wz);
        detourFinalGoal = finalGoal;
        detourUntilTick = now + 3600; // 3 minuti vissuti, poi si rivaluta
        setWaterMalus(true);
        navigateTo(detourWaypoint.x, detourWaypoint.y, detourWaypoint.z, 0.8, false);
    }

    private void clearDetour() {
        if (detourWaypoint == null) return;
        detourWaypoint = null;
        detourFinalGoal = null;
        detourUntilTick = 0;
        setWaterMalus(false);
    }

    private void tickDetour(ServerLevel level, long now) {
        if (detourWaypoint == null) return;
        boolean reached = horizDistTo(detourWaypoint.x, detourWaypoint.z) < 4.0;
        if (!reached && now < detourUntilTick) return;
        Vec3 finalGoal = detourFinalGoal;
        clearDetour();
        // Oltre il waypoint si riprova verso la meta: se c'e' ancora acqua
        // larga, la decisione d'ingresso usera' memoria e nuovo lato.
        if (finalGoal != null && !isCaravanTravelling() && !migrating
                && horizDistTo(finalGoal.x, finalGoal.z) > 4.0) {
            navigateTo(finalGoal.x, finalGoal.y, finalGoal.z, 0.78, false);
        }
    }

    /** Ogni tick server: ingresso in acqua, impegno, progresso, aria, uscita. */
    private void tickWater(ServerLevel level, long now) {
        if (this.isPassenger() || boatPhase != BOAT_PHASE_NONE) return; // barca: tickBoat
        if (this.isUnderWater()) {
            if (eyeUnderwaterSinceTick < 0) eyeUnderwaterSinceTick = now;
        } else {
            eyeUnderwaterSinceTick = -1;
        }
        if (swimAction == WaterNavigation.SwimAction.NONE) {
            if (inDeepWater(level)) beginSwimDecision(level, now, false);
            else tickDetour(level, now);
            return;
        }
        // Uscita: asciutto e con i piedi su qualcosa, o guado basso vicino
        // all'uscita (il resto lo cammina il pathfinding).
        if (!this.isInWater()) {
            BlockPos below = this.blockPosition().below();
            if (this.onGround() || (chunkLoaded(level, below)
                    && level.getBlockState(below).isFaceSturdy(level, below, Direction.UP))) {
                finishSwim(level, now);
            }
            return; // in aria sopra l'acqua: aspetta di ricadere/atterrare
        }
        if (this.onGround() && !inDeepWater(level) && swimTarget != null
                && horizDistTo(swimTarget.x, swimTarget.z) < 3.0) {
            finishSwim(level, now);
            return;
        }
        // Progresso misurato sull'avvicinamento all'uscita, non sullo
        // spostamento grezzo: girare in cerchio non e' progresso.
        double dist = swimTarget == null ? 0.0
                : horizDistTo(swimTarget.x, swimTarget.z);
        if (swimSidestepTarget != null && now >= swimSidestepUntilTick) {
            swimSidestepTarget = null;
            swimBestDist = dist;
            swimLastProgressTick = now;
        }
        if (dist < swimBestDist - 0.75) {
            swimBestDist = dist;
            swimLastProgressTick = now;
        }
        long noProgress = now - swimLastProgressTick;
        double healthFraction = this.getMaxHealth() <= 0 ? 1.0
                : this.getHealth() / this.getMaxHealth();
        if (WaterNavigation.shouldAbandonSwim(now - swimStartTick,
                swimEstimatedWidth, noProgress, healthFraction)) {
            abandonSwim(level, now);
            return;
        }
        // Ostacolo (canna, scafo, angolo): aggiramento laterale breve prima
        // di dichiarare fallimento, lato alternato.
        if (noProgress >= 60 && swimSidestepCount < 2 && dist > 4.0
                && swimSidestepTarget == null && swimTarget != null) {
            double dx = swimTarget.x - this.getX(), dz = swimTarget.z - this.getZ();
            double len = Math.max(0.001, Math.sqrt(dx * dx + dz * dz));
            int side = (swimSidestepCount & 1) == 0 ? 1 : -1;
            swimSidestepTarget = new Vec3(
                    this.getX() + (-dz / len * side) * 5.0 + dx / len * 2.0,
                    this.getY(),
                    this.getZ() + (dx / len * side) * 5.0 + dz / len * 2.0);
            swimSidestepUntilTick = now + 60;
            swimSidestepCount++;
            swimLastProgressTick = now;
        }
        steerSwim(level, now);
    }

    /** Fallimento misurato: registra, poi riva vicina (o altra riva). */
    private void abandonSwim(ServerLevel level, long now) {
        if (swimAction == WaterNavigation.SwimAction.SWIM_TO_GOAL) {
            waterFailureCount++;
            recordSwimOutcome(false, swimEstimatedWidth);
            BlockPos shore = findNearestShore(level, 36);
            Vec3 target = shore != null ? Vec3.atBottomCenterOf(shore)
                    : (swimEntryPos != null ? swimEntryPos
                            : Vec3.atBottomCenterOf(homeSpot(level)));
            Vec3 finalGoal = swimFinalGoal;
            swimSidestepCount = 0;
            swimSidestepTarget = null;
            startSwim(WaterNavigation.SwimAction.SWIM_TO_SHORE, target,
                    finalGoal, horizDistTo(target.x, target.z), now);
            steerSwim(level, now);
            return;
        }
        // Anche la riva scelta e' irraggiungibile: cerca un'altra uscita
        // ruotando le direzioni, senza restare a mollo per sempre.
        BlockPos alternate = null;
        for (int i = 0; i < 8 && alternate == null; i++) {
            double angle = i * Math.PI / 4.0 + Math.PI / 8.0;
            BlockPos shore = findShoreToward(level, Math.cos(angle), Math.sin(angle), 48);
            if (shore != null && (swimTarget == null
                    || Vec3.atBottomCenterOf(shore).distanceToSqr(swimTarget) > 36.0)) {
                alternate = shore;
            }
        }
        Vec3 target = alternate != null ? Vec3.atBottomCenterOf(alternate)
                : Vec3.atBottomCenterOf(homeSpot(level));
        Vec3 finalGoal = swimFinalGoal;
        swimSidestepCount = 0;
        swimSidestepTarget = null;
        startSwim(WaterNavigation.SwimAction.SWIM_TO_SHORE, target,
                finalGoal, horizDistTo(target.x, target.z), now);
        steerSwim(level, now);
    }

    // --- Barca vera: craft/posa/salita/guida/sbarco/recupero ---
    // API 1.21.1 onesta: Boat.setInput/controlBoat sono lato
    // client (il player manda paddle/move-vehicle al server), quindi un
    // NPC server-side non guida con setInput. Qui si sterza l'entita'
    // barca dal server come il nuoto: yaw graduale + velocita'
    // orizzontale verso lo sbarco, verticale lasciata alla buoyancy
    // vanilla (floatBoat), pagaie con setPaddleState. Solo chunk
    // caricati: avanti terreno ignoto = barca ferma in attesa, mai
    // generazione. Minecart rimandati (fuori ambito).

    /** Punto d'acqua per varare: colonna fluida con spazio sopra, vicina
     *  e preferibilmente nella direzione della meta. */
    private Vec3 findLaunchSpot(ServerLevel level, Vec3 goal) {
        Vec3 best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = this.blockPosition().getX() + dx;
                int z = this.blockPosition().getZ() + dz;
                if (!chunkLoaded(level, x, z)) continue;
                int topY = level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                // Superficie acqua: fluido appena sotto il top, aria sopra.
                if (!isWaterAt(level, new BlockPos(x, topY - 1, z))) continue;
                if (isFluidAt(level, x, topY, z)) continue;
                double dist = horizDistTo(x + 0.5, z + 0.5);
                if (dist < 1.2 || dist > 11.0) continue;
                double towardGoal = goal == null ? 0.0
                        : Math.sqrt((x + 0.5 - goal.x) * (x + 0.5 - goal.x)
                                + (z + 0.5 - goal.z) * (z + 0.5 - goal.z));
                double score = dist + towardGoal * 0.05;
                if (score < bestScore) {
                    bestScore = score;
                    best = new Vec3(x + 0.5, topY - 0.1, z + 0.5);
                }
            }
        }
        return best;
    }

    /** Avvia preparazione barca a riva: cammina al punto di varo, crafta
     *  (5 assi veri o barca in inventario), posa, sale, invita compagno. */
    private void startBoatPrep(ServerLevel level, Vec3 finalGoal, Vec3 landing, long now) {
        if (boatPhase != BOAT_PHASE_NONE || finalGoal == null) return;
        Vec3 launch = findLaunchSpot(level, finalGoal);
        if (launch == null) {
            // Nessun varo vicino: rotta di terra invece di restare fermo.
            swimEntryPos = this.position();
            startLandDetour(level, finalGoal, now);
            return;
        }
        clearDetour();
        boatPhase = BOAT_PHASE_PREP;
        boatLaunchPos = launch;
        boatLanding = landing;
        boatFinalGoal = finalGoal;
        boatPrepUntilTick = now + 70; // craft/posa prendono tempo vero
        stopNavigation();
        BlockPos stand = findDryStandNear(level, launch.x, launch.z,
                this.getY(), 4, 3.0, 3.0);
        if (stand != null && horizDistTo(stand.getX() + 0.5, stand.getZ() + 0.5) > 1.5) {
            this.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(),
                    stand.getZ() + 0.5, 0.8);
        }
    }

    private void tickBoatPrep(ServerLevel level, long now) {
        if (boatLaunchPos != null) faceToward(boatLaunchPos.x, boatLaunchPos.z);
        if (animAction == ANIM_NONE) setAnimAction(ANIM_WORK, 40);
        if (now < boatPrepUntilTick) return;
        // Craft vero: barca in inventario consumata, o 5 assi consumate.
        boolean crafted = false;
        if (countItem(Items.OAK_BOAT) > 0) {
            crafted = consumeItem(Items.OAK_BOAT, 1);
        } else if (countBoatPlanks() >= 5) {
            int left = 5;
            for (Item plank : BOAT_PLANKS) {
                int take = Math.min(left, countItem(plank));
                if (take > 0 && consumeItem(plank, take)) left -= take;
                if (left == 0) break;
            }
            crafted = left == 0;
        }
        Vec3 launch = boatLaunchPos != null ? boatLaunchPos : this.position();
        if (!crafted || !chunkLoaded(level, (int) Math.floor(launch.x),
                (int) Math.floor(launch.z))) {
            boatPhase = BOAT_PHASE_NONE;
            Vec3 goal = boatFinalGoal;
            boatFinalGoal = null;
            if (goal != null) {
                swimEntryPos = this.position();
                startLandDetour(level, goal, now);
            }
            return;
        }
        Boat boat = new Boat(level, launch.x, launch.y, launch.z);
        boat.setVariant(Boat.Type.OAK);
        boat.setYRot(this.getYRot());
        level.addFreshEntity(boat);
        boatOwnedId = boat.getUUID();
        boardAndDrive(level, boat, now);
    }

    /** Sale (voluto) e guida verso lo sbarco; invita un compagno sul
     *  secondo posto (stesso gruppo carovana o familiare vicino). */
    private void boardAndDrive(ServerLevel level, Boat boat, long now) {
        clearSwim();
        stopNavigation();
        intentionalBoatRide = true;
        boatDriverId = null;
        boatPhase = BOAT_PHASE_DRIVING;
        boatDriveStartTick = now;
        boatLastProgressTick = now;
        boatSidestepCount = 0;
        if (boatLanding == null && boatFinalGoal != null) {
            BlockPos farShore = findShoreToward(level,
                    boatFinalGoal.x - this.getX(), boatFinalGoal.z - this.getZ(), 72);
            boatLanding = farShore != null ? Vec3.atBottomCenterOf(farShore)
                    : new Vec3(this.getX() + (boatFinalGoal.x - this.getX()) * 0.5,
                            this.getY(), this.getZ() + (boatFinalGoal.z - this.getZ()) * 0.5);
        }
        boatBestDist = boatLanding == null ? Double.MAX_VALUE
                : horizDistTo(boatLanding.x, boatLanding.z);
        if (!this.startRiding(boat)) {
            intentionalBoatRide = false;
            boatPhase = BOAT_PHASE_NONE;
            if (boatOwnedId != null && boatOwnedId.equals(boat.getUUID())) {
                boat.discard(); // niente materiali persi se non sale
                addOrDrop(new ItemStack(Items.OAK_BOAT));
                boatOwnedId = null;
            }
            return;
        }
        inviteBoatCompanion(level, boat);
    }

    private void inviteBoatCompanion(ServerLevel level, Boat boat) {
        if (boat.getPassengers().size() >= 2) return;
        NpcEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (NpcEntity other : level.getEntitiesOfClass(NpcEntity.class,
                this.getBoundingBox().inflate(10.0))) {
            if (other == this || !other.isAlive() || other.isPassenger()
                    || other.boatPhase != BOAT_PHASE_NONE) continue;
            boolean sameCaravan = caravanGroupId != null
                    && caravanGroupId.equals(other.caravanGroupId);
            boolean familyMate = family.partnerId != null
                    && family.partnerId.equals(other.getUUID())
                    || family.childIds.contains(other.getUUID())
                    || other.family.childIds.contains(this.getUUID());
            if (!sameCaravan && !familyMate) continue;
            double dist = this.distanceToSqr(other);
            if (dist < bestDist) { bestDist = dist; best = other; }
        }
        if (best == null) return;
        best.clearSwim();
        best.stopNavigation();
        best.intentionalBoatRide = true;
        best.boatDriverId = this.getUUID();
        best.boatExitGoal = boatFinalGoal;
        best.boatLanding = boatLanding;
        if (!best.startRiding(boat)) {
            best.intentionalBoatRide = false;
            best.boatDriverId = null;
        }
    }

    /** Fuga: barca vuota vicina gia' pronta, sale e guida via. */
    private boolean tryBoardNearbyBoat(ServerLevel level, Vec3 goal, long now) {
        Boat best = null;
        double bestDist = Double.MAX_VALUE;
        for (Boat boat : level.getEntitiesOfClass(Boat.class,
                this.getBoundingBox().inflate(4.0))) {
            if (!boat.getPassengers().isEmpty()) continue;
            double dist = this.distanceToSqr(boat);
            if (dist < bestDist) { bestDist = dist; best = boat; }
        }
        if (best == null) return false;
        boatFinalGoal = goal;
        boatLanding = null;
        boatLaunchPos = best.position();
        boatOwnedId = null; // non sua: allo sbarco la lascia
        boardAndDrive(level, best, now);
        return boatPhase == BOAT_PHASE_DRIVING && this.isPassenger();
    }

    /** Guida server-side: yaw graduale, spinta orizzontale, buoyancy
     *  vanilla sulla verticale, pagaie alternate, sbarco/progresso. */
    private void tickBoatDriving(ServerLevel level, Boat boat, long now) {
        if (boatLanding == null) boatLanding = boatFinalGoal;
        if (boatLanding == null) { arriveBoat(level, boat, now, false); return; }
        double distLanding = Math.sqrt(
                (boat.getX() - boatLanding.x) * (boat.getX() - boatLanding.x)
                + (boat.getZ() - boatLanding.z) * (boat.getZ() - boatLanding.z));
        if (distLanding < boatBestDist - 1.0) {
            boatBestDist = distLanding;
            boatLastProgressTick = now;
        }
        double traveled = boatLaunchPos == null ? 99.0 : Math.sqrt(
                (boat.getX() - boatLaunchPos.x) * (boat.getX() - boatLaunchPos.x)
                + (boat.getZ() - boatLaunchPos.z) * (boat.getZ() - boatLaunchPos.z));
        // Sbarco: riva asciutta vicina dopo aver viaggiato, o landing raggiunto.
        if (traveled > 8.0 && now - boatDriveStartTick > 60) {
            BlockPos shore = distLanding < 12.0
                    ? findDryStandNear(level, boat.getX(), boat.getZ(),
                            boat.getY(), 4, 1.6, 2.5)
                    : null;
            if (shore != null && distLanding < 9.0) {
                arriveBoat(level, boat, now, true);
                return;
            }
            if (distLanding < 4.0 && shore == null && boatFinalGoal != null) {
                // Landing provvisorio raggiunto a meta' acqua: prosegui
                // verso la meta, non sbarcare nel lago.
                double gx = boatFinalGoal.x - boat.getX();
                double gz = boatFinalGoal.z - boat.getZ();
                double gl = Math.max(0.001, Math.sqrt(gx * gx + gz * gz));
                boatLanding = new Vec3(boat.getX() + gx / gl * 32.0,
                        boat.getY(), boat.getZ() + gz / gl * 32.0);
                boatBestDist = 32.0;
                boatLastProgressTick = now;
                distLanding = 32.0;
            }
            // Sbarco ignoto (lago/oceano): ri-scansiona la riva verso meta.
            if (now % 40 == 0 && boatFinalGoal != null) {
                BlockPos farShore = findShoreToward(level,
                        boatFinalGoal.x - boat.getX(), boatFinalGoal.z - boat.getZ(), 72);
                if (farShore != null) {
                    boatLanding = Vec3.atBottomCenterOf(farShore);
                    boatBestDist = horizDistTo(boatLanding.x, boatLanding.z);
                }
            }
        }
        // Fallimento misurato: niente progresso a lungo o timeout duro.
        long budget = 20L * 60 * 4;
        if (now - boatLastProgressTick > 220 || now - boatDriveStartTick > budget) {
            if (boatSidestepCount < 2 && now - boatDriveStartTick <= budget) {
                boatSidestepCount++;
                boatSidestepSide = -boatSidestepSide;
                boatSidestepUntilTick = now + 70;
                boatLastProgressTick = now;
            } else {
                arriveBoat(level, boat, now, false);
                return;
            }
        }
        double dx = boatLanding.x - boat.getX(), dz = boatLanding.z - boat.getZ();
        double len = Math.max(0.001, Math.sqrt(dx * dx + dz * dz));
        double steerX = dx / len, steerZ = dz / len;
        if (now < boatSidestepUntilTick) {
            double px = -steerZ * boatSidestepSide, pz = steerX * boatSidestepSide;
            steerX = steerX * 0.6 + px * 0.8;
            steerZ = steerZ * 0.6 + pz * 0.8;
            double sl = Math.max(0.001, Math.sqrt(steerX * steerX + steerZ * steerZ));
            steerX /= sl; steerZ /= sl;
        }
        // Avanti chunk non caricati: ferma in attesa (mai generare terreno).
        int aheadX = (int) Math.floor(boat.getX() + steerX * 10.0);
        int aheadZ = (int) Math.floor(boat.getZ() + steerZ * 10.0);
        if (!chunkLoaded(level, aheadX, aheadZ)) {
            boat.setDeltaMovement(0.0, boat.getDeltaMovement().y, 0.0);
            boat.setPaddleState(false, false);
            boatLastProgressTick = now; // attesa legittima, non fallimento
            return;
        }
        float desiredYaw = (float) (Mth.atan2(steerZ, steerX) * (180.0 / Math.PI)) - 90.0f;
        boat.setYRot(clampAngleStep(boat.getYRot(), desiredYaw, 3.0f));
        double speed = distLanding < 6.0 ? 0.12 : 0.22; // rallenta in arrivo
        boat.setDeltaMovement(steerX * speed, boat.getDeltaMovement().y, steerZ * speed);
        boolean paddle = (now / 10) % 2 == 0;
        boat.setPaddleState(paddle, !paddle);
        lookAtPoint(boatLanding.x, boat.getY() + 1.0, boatLanding.z);
    }

    /** Sbarco: compagni giu' per primi, poi guida, recupero barca propria,
     *  ripresa viaggio. Fallimento: cooldown barca + nuoto/rotta di terra. */
    private void arriveBoat(ServerLevel level, Boat boat, long now, boolean success) {
        Vec3 goal = boatFinalGoal;
        BlockPos shore = findDryStandNear(level, boat.getX(), boat.getZ(),
                boat.getY(), 5, 1.6, 2.5);
        for (Entity passenger : new ArrayList<>(boat.getPassengers())) {
            if (passenger instanceof NpcEntity companion && companion != this) {
                companion.boatExitGoal = goal;
                companion.disembarkBoat(level, boat, shore, now);
            }
        }
        boolean owned = boatOwnedId != null && boatOwnedId.equals(boat.getUUID());
        boatPhase = BOAT_PHASE_NONE;
        boatExitGoal = goal;
        disembarkBoat(level, boat, shore, now);
        if (success) {
            if (owned && boat.isAlive()
                    && horizDistTo(boat.getX(), boat.getZ()) <= 6.0) {
                boat.discard(); // recupero: torna barca-item in inventario
                addOrDrop(new ItemStack(Items.OAK_BOAT));
                setAnimAction(ANIM_WORK, 30);
            }
            brain.memory().recordOutcome("boat", "crossing", "nuoto",
                    true, 0.7, ExperienceMemory.LearningMode.PRACTICE,
                    family.intelligence, false, false);
            setWaterMalus(false);
        } else {
            boatCooldownUntilTick = now + 12000;
            waterFailureCount++;
            brain.memory().recordOutcome("boat", "crossing", "nuoto",
                    false, -0.7, ExperienceMemory.LearningMode.PRACTICE,
                    family.intelligence, false, false);
            // Se e' a terra senza meta raggiunta: rotta di terra. In acqua
            // decide tickWater (nuoto a riva, poi detour: barca in cooldown).
            if (goal != null && !this.isInWater()
                    && horizDistTo(goal.x, goal.z) > 12.0) {
                swimEntryPos = this.position();
                startLandDetour(level, goal, now);
            }
        }
        boatOwnedId = null;
        boatFinalGoal = null;
        boatLanding = null;
        boatLaunchPos = null;
    }

    /** Anti-trappola barca: passeggero non voluto scende a riva appena
     *  possibile, con timeout duro. La meta di viaggio viene conservata. */
    private void tickBoat(ServerLevel level, long now) {
        if (boatPhase == BOAT_PHASE_PREP) { tickBoatPrep(level, now); return; }
        if (!(this.getVehicle() instanceof Boat boat)) {
            boatPassengerSinceTick = -1;
            boatTrapRecorded = false;
            boatExitGoal = null;
            if (boatPhase == BOAT_PHASE_DRIVING) boatPhase = BOAT_PHASE_NONE;
            intentionalBoatRide = false;
            boatDriverId = null;
            return;
        }
        if (boatPhase == BOAT_PHASE_DRIVING && boatDriverId == null) {
            tickBoatDriving(level, boat, now); // guida vera verso lo sbarco
            return;
        }
        if (intentionalBoatRide && boatDriverId != null) {
            // Compagno sul secondo posto: resta finche' la guida e' a
            // bordo; se la guida scende/sparisce, scende anche lui.
            boolean driverAboard = boat.getPassengers().stream()
                    .anyMatch(passenger -> boatDriverId.equals(passenger.getUUID()));
            if (!driverAboard) {
                disembarkBoat(level, boat,
                        findDryStandNear(level, boat.getX(), boat.getZ(),
                                boat.getY(), 5, 1.6, 2.5), now);
            }
            return;
        }
        if (boatPassengerSinceTick < 0) {
            boatPassengerSinceTick = now;
            boatExitGoal = swimGoalCandidate();
            if (!intentionalBoatRide && !boatTrapRecorded) {
                boatTrapRecorded = true;
                brain.memory().recordOutcome("boat", "passenger", "nuoto",
                        false, -0.5, ExperienceMemory.LearningMode.PRACTICE,
                        family.intelligence, false, false);
            }
        }
        stopNavigation();
        if (now >= nextBoatShoreScanTick) {
            nextBoatShoreScanTick = now + 10;
            boatSafeShore = findDryStandNear(level, boat.getX(), boat.getZ(),
                    boat.getY(), 5, 1.6, 2.5);
        }
        Vec3 boatVel = boat.getDeltaMovement();
        double boatSpeed = Math.sqrt(boatVel.x * boatVel.x + boatVel.z * boatVel.z);
        boolean playerDriving = boat.getControllingPassenger() instanceof Player;
        WaterNavigation.BoatAction action = WaterNavigation.decideBoat(
                now - boatPassengerSinceTick, boatSpeed, playerDriving,
                boatSafeShore != null, intentionalBoatRide, false);
        if (action != WaterNavigation.BoatAction.STAY) {
            disembarkBoat(level, boat, boatSafeShore, now);
        }
    }

    /** Scende verso terra sicura vicina (passo a riva, non teleport
     *  lontano); senza riva, in acqua accanto alla barca e poi nuota. */
    private void disembarkBoat(ServerLevel level, Boat boat,
                               BlockPos safeShore, long now) {
        Vec3 goal = boatExitGoal != null ? boatExitGoal : swimGoalCandidate();
        this.stopRiding();
        boatPassengerSinceTick = -1;
        boatTrapRecorded = false;
        boatExitGoal = null;
        intentionalBoatRide = false;
        boatDriverId = null;
        if (boatPhase == BOAT_PHASE_DRIVING) boatPhase = BOAT_PHASE_NONE;
        if (safeShore != null && chunkLoaded(level, safeShore)
                && horizDistTo(safeShore.getX() + 0.5, safeShore.getZ() + 0.5) <= 6.0) {
            this.setPos(safeShore.getX() + 0.5, safeShore.getY(), safeShore.getZ() + 0.5);
            this.setDeltaMovement(0.0, 0.0, 0.0);
        } else {
            double dx = goal != null ? goal.x - boat.getX() : 1.0;
            double dz = goal != null ? goal.z - boat.getZ() : 0.0;
            double len = Math.max(0.001, Math.sqrt(dx * dx + dz * dz));
            this.setPos(boat.getX() + dx / len * 1.4, boat.getY() + 0.2,
                    boat.getZ() + dz / len * 1.4);
            this.setDeltaMovement(dx / len * 0.08, 0.05, dz / len * 0.08);
        }
        brain.memory().recordOutcome("boat", "disembark", "nuoto",
                true, 0.3, ExperienceMemory.LearningMode.PRACTICE,
                family.intelligence, false, false);
        // Riprende il viaggio: in acqua decide il nuoto verso la meta,
        // a terra il pathfinding normale. Mai fermo intrappolato.
        if (goal != null) navTargetPos = goal;
        if (inDeepWater(level)) {
            beginSwimDecision(level, now, false);
        } else if (goal != null && !isCaravanTravelling() && !migrating
                && horizDistTo(goal.x, goal.z) > 3.0) {
            navigateTo(goal.x, goal.y, goal.z, 0.78, false);
        }
    }

    /** Punto personale intorno al falo': anello di sicurezza, mai dentro il fuoco.
     *  home e' il centro campo (falo'): la meta e' sempre a ~3 blocchi da esso. */
    BlockPos homeSpot(ServerLevel level) {
        if (home == null) return this.blockPosition();
        double angle = (this.getUUID().hashCode() & 0xFFFF) / 65535.0 * Math.PI * 2;
        int x = home.getX() + (int) Math.round(Math.cos(angle) * 3);
        int z = home.getZ() + (int) Math.round(Math.sin(angle) * 3);
        if (!chunkLoaded(level, x, z)) return home.offset(3, 0, 0);
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return new BlockPos(x, y, z);
    }

    private void moveHome(ServerLevel level, double speed) {
        if (home == null || !chunkLoaded(level, home)) { stopNavigation(); return; }
        BlockPos spot = homeSpot(level);
        navigateTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, speed, speed >= 1.0);
    }

    /** Sicurezza ambientale ogni tick: fuoco/lava/cactus/acqua senza progresso. */
    private void tickHazardSafety(ServerLevel level, long now) {
        BlockState feet = level.getBlockState(this.blockPosition());
        boolean burningBlock = feet.is(BlockTags.CAMPFIRES) || feet.is(Blocks.FIRE)
                || feet.is(Blocks.SOUL_FIRE) || feet.is(Blocks.LAVA) || feet.is(Blocks.CACTUS)
                || feet.is(Blocks.MAGMA_BLOCK);
        if (this.isOnFire() || burningBlock) {
            this.clearFire();
            if (this.isPassenger() && this.getVehicle() instanceof Boat boat) {
                disembarkBoat(level, boat, null, now); // giu' dalla barca, poi fuga/nuoto
                return;
            }
            if (sleepingInBed) wakeUp(level, now);
            interruptRoutine(level, now, PriorityScale.HAZARD);
            brain.recordDanger(this.blockPosition(), 0.95);
            brain.recordOutcome("avoid", "fire", false, 0.9);
            BlockPos spot = homeSpot(level);
            navigateTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 1.2, true);
            return;
        }
        // In acqua NON si richiama a casa: era la causa dell'oscillazione
        // (think verso meta di viaggio/esplorazione, hazard verso homeSpot
        // alle spalle, ogni secondo). Comanda tickWater: attraversamento
        // impegnato verso la meta, o uscita alla riva + rotta di terra.
    }

    private int countLogs() {
        // Una sola passata sui 18 slot (prima: 6 countItem = 108 controlli).
        // Stesso insieme di tronchi di prima, stesso totale.
        int total = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            Item item = stack.getItem();
            if (item == Items.OAK_LOG || item == Items.BIRCH_LOG || item == Items.SPRUCE_LOG
                    || item == Items.JUNGLE_LOG || item == Items.ACACIA_LOG
                    || item == Items.DARK_OAK_LOG) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private GoalKind decideBrain(ServerLevel level, long now, boolean far, boolean night, boolean evening) {
        boolean hasFamily = family.hasPartner() || !family.childIds.isEmpty()
                || family.parentIds[0] != null || family.parentIds[1] != null;
        boolean childHungry = false;
        for (UUID childId : family.childIds) {
            NpcEntity child = findNpc(level, childId);
            if (child != null && child.family.stage().isMinor() && child.foodLevel < 10) {
                childHungry = true; break;
            }
        }
        boolean hasFood = countItem(Items.BREAD) + countItem(Items.APPLE)
                + countItem(Items.COOKED_BEEF) + countItem(Items.COOKED_PORKCHOP)
                + countItem(Items.SWEET_BERRIES) + countItem(Items.CARROT)
                + countItem(Items.BAKED_POTATO) > 0;
        double distanceHome = home == null ? 999 : Math.sqrt(this.blockPosition().distSqr(home));
        return brain.decide(new NpcBrainComponent.Snapshot(
                foodLevel, this.getMaxHealth() <= 0 ? 1 : this.getHealth() / this.getMaxHealth(),
                night, evening, far, isCaravanTravelling(), migrating, hasFamily, childHungry,
                hasFood, economyData.ownedBusinessId != null || economyData.isEmployed(),
                distanceHome, brain.dangerAt(this.blockPosition()),
                family.intelligence, family.creativity, this.getUUID().getMostSignificantBits()), now);
    }

    @Override
    public void tick() {
        boolean serverSide = !this.level().isClientSide();
        if (serverSide) easeNavigationSpeed(); // rampa prima del tick vanilla
        float yawBefore = this.getYRot();
        float bodyYawBefore = this.yBodyRot;
        float headYawBefore = this.yHeadRot;
        float pitchBefore = this.getXRot();
        super.tick();
        if (!serverSide) return;
        ticksAlive++;
        // Dopo AI/movimento vanilla, prima del prossimo spostamento:
        // rotazioni limitate e controllo incastro, ogni tick (non solo think).
        smoothRotations(yawBefore, bodyYawBefore, headYawBefore, pitchBefore);
        ServerLevel level = (ServerLevel) this.level();
        long now = level.getGameTime();
        tickBoat(level, now);   // anti-trappola barca, prima di tutto il resto
        tickWater(level, now);  // nuoto impegnato / ingresso in acqua / detour
        stuckWatchdog(now);
        tickGateRoute(level, now);
        tickSpatialJourney(level, now); // briciole strada + arrivo + rotte riusate
        tickEntrances(level, now);
        tickHazardSafety(level, now);
        tickAnimAction(now); // scadenza posa/fine pasto anche tra un think e l'altro
        if (!timersJittered) jitterTimers(now); // spawn/reload: niente raffiche sincronizzate

        if (home == null) home = this.blockPosition();

        // LOD comportamentale: vicino al player AI completa; lontano (es. campo
        // in forceload) pensiero raro e azioni semplici, ma vita vera e graduale.
        // Niente catch-up: se i chunk sono scaricati, la vita e' in pausa (come vanilla).
        // Riflesso difesa: solo in combattimento attivo vicino al player,
        // 5 volte/s: strafe anti-arciere/scudo tra un think e l'altro.
        if (combatThreatId != null && now < combatUntilTick && now >= nextReflexTick
                && level.getNearestPlayer(this, NpcLifeConfig.lodFarDistance) != null) {
            nextReflexTick = now + 4;
            tickCombatReflex(level, now);
        }
        if (now < nextThinkTick) return;
        ensureIdentity(); // nome/mestiere casuale/kit se mancanti (idempotente)
        refreshLifeSpeedFactor(level); // lento solo in campo pre-generato ignoto
        boolean far = level.getNearestPlayer(this, NpcLifeConfig.lodFarDistance) == null;
        if (!far) greetNearbyPlayer(level, now);
        if (!far) tickVisuals(level, now); // particelle rare, solo vicino al player
        long thinkInterval = far
                ? NpcLifeConfig.lodFarThinkTicks + this.random.nextInt(40)
                : NpcLifeConfig.lodNearThinkTicks + this.random.nextInt(10);
        if (isPreDiscoverySlow()) {
            // Pensiero scalato (100 tick / 0.15 = ~667), con tetto 400:
            // reazione a fame/notte/pericoli entro 20s e invecchiamento
            // familyTick (cap elapsed 400) non si inceppa. La lentezza vera
            // viene da questo + rotazione area attiva + timer di lavoro.
            thinkInterval = Math.min(400L, Math.round(thinkInterval / lifeSpeedFactor));
        }
        nextThinkTick = now + thinkInterval;
        // Fame lenta nel tempo: -1 ogni ~5 minuti vissuti a chunk caricati.
        if (now >= nextHungerTick) {
            foodLevel = Math.max(0, foodLevel - 1);
            nextHungerTick = now + 6000 + this.random.nextInt(600);
        }
        familyTick(level, now);
        if (tickVitality(level, now)) return; // spento da timer: niente cascata
        ensureEconomyIdentity(); // v1/adulti: tratto+dotazione una tantum (minori esclusi)
        long brainDayTime = level.getDayTime() % 24000L;
        GoalKind brainGoal = decideBrain(level, now, far,
                brainDayTime >= 13000 && brainDayTime < 23000,
                brainDayTime >= 11000 && brainDayTime < 13000);

        long dayTime = level.getDayTime() % 24000L;
        boolean night = dayTime >= 13000 && dayTime < 23000;
        boolean evening = dayTime >= 11000 && dayTime < 13000;
        // Memoria spaziale: ancora casa + decadimento bacheca col tempo
        // vissuto del campo (throttle, niente catch-up).
        if (now >= nextSpatialHomeRecordTick && home != null
                && !isCaravanTravelling() && !migrating) {
            nextSpatialHomeRecordTick = now + 2400;
            SpatialMemory.Place homePlace = spatialHomePlace(level);
            if (homePlace != null) sharePlaceToBoard(level, homePlace);
            CampRegistry.Camp camp = homeCamp(level);
            if (camp != null) CampRegistry.get(level).advanceSpatialBoard(camp, now);
        }

        // Sveglia all'alba (o se viaggio/migrazione partono da fuori):
        // il sonno vero finisce qui, poi la cascata normale riprende.
        if (sleepingInBed && (!night || migrating || isCaravanTravelling())) {
            wakeUp(level, now);
        }
        if (migrating) {
            if (tickCombat(level, now)) return; // difesa prima del cibo
            if (tryEat(now)) return;
            tickMigration(level, now);
            return;
        }
        if (isCaravanTravelling()) {
            if (tickCombat(level, now)) return;
            if (tryEat(now)) return;
            tickCaravan(level, now);
            return;
        }
        maybeDecideMigration(level, now);

        // Scala priorita' (PRIORITA_NPC.md): 1 pericolo, 2 fuoco/acqua
        // (tickHazardSafety ogni tick), 3 fame critica/salute, 4 notte,
        // 5 famiglia, 6 progetto, 7 ruolo, 8 cassa/banco, 9 sociale,
        // 10 riposo. Isteresi: le routine in corso si interrompono solo
        // per priorita' superiore (interruptRoutine).
        if (night) {
            // 1) Pericolo: anche da addormentato si sveglia e si difende.
            if (sleepingInBed && monsterNear(level, 9.0)) wakeUp(level, now);
            if (tickCombat(level, now)) {
                interruptRoutine(level, now, PriorityScale.DANGER);
                return;
            }
            // 3) Fame critica: mangia anche di notte, poi torna a letto.
            if (foodLevel <= 6 && tryEat(now)) return;
            // 4) Notte: interrompe progetto/lavoro (checkpoint salvato,
            // ripresa la mattina) e va al proprio letto/giaciglio.
            interruptRoutine(level, now, PriorityScale.NIGHT);
            if (tickNightPatrol(level, now)) return; // guardia: prima pattuglia
            tickSleep(level, now);
            return;
        }
        if (evening) {
            if (tickCombat(level, now)) {
                interruptRoutine(level, now, PriorityScale.DANGER);
                return;
            }
            if (tryEat(now)) return;
            // Sera: prima finisce la routine in corso, poi deposito
            // surplus in cassa (una volta al giorno, visibile), poi
            // rientro al campo e fuoco acceso.
            if (routinePhase != ROUTINE_NONE) { tickRoutine(level, now, far); return; }
            long today = level.getDayTime() / 24000L;
            if (!family.stage().isMinor() && today != lastEveningDepositDay
                    && now >= chestCooldownTick && hasChestSurplus()
                    && startChestRoutine(level, now)) {
                // Giorno segnato solo a deposito reale avvenuto
                // (tickChestRoutine): se fallisce, si riprova in serata.
                tickRoutine(level, now, far);
                return;
            }
            // Controllo serale letto (Alex): chi non ha letto assegnato
            // se lo fa / prende incarico lana prima della notte.
            assignBed(level, now);
            if (bedPos == null && campNeedKind.isEmpty()) {
                campNeeds().putIfAbsent("lana", new CampNeed(this.getUUID(), now));
                if (this.getUUID().equals(campNeeds().get("lana").assignee)) {
                    campNeedKind = "lana";
                }
            }
            shareSpatialEvening(level, now); // racconti al falo': posti e strade
            moveHome(level, 0.72);
            maybePlaceCampfire(level, home);
            return;
        }

        if (family.stage().isChild()) { tickChild(level, now, far); return; }
        if (family.stage() == LifeStage.TEEN) { tickTeen(level, now, far); return; }
        // Pre-scoperta niente economia: imprese solo nei campi scoperti
        // (CampManager.tickEconomy li salta gia'), niente clienti a vuoto.
        if (!isPreDiscoverySlow()) tickEconomyCustomer(level, now);
        // 5) Famiglia con bisogno vero: interrompe progetto/lavoro,
        // che riprendono dal checkpoint appena il bisogno e' finito.
        if (brainGoal == GoalKind.FAMILY) {
            interruptRoutine(level, now, PriorityScale.FAMILY);
            feedMinorChildren(level);
            if (tryEat(now)) return;
            moveHome(level, 0.85);
            return;
        }
        if (brainGoal == GoalKind.SEEK_FOOD && foodLevel <= 8 && !far) {
            collectNearbyDrops(level);
        }
        // 1) Pericolo e 3) fame/salute prima del lavoro, anche da
        // lontano (LOD: stessa cascata, cadenza ridotta dal think).
        if (tickCombat(level, now)) {
            interruptRoutine(level, now, PriorityScale.DANGER);
            return;
        }
        boolean criticalNeed = foodLevel <= 6 || this.getHealth() <= 8;
        if (tryEat(now)) {
            if (criticalNeed) interruptRoutine(level, now, PriorityScale.CRITICAL_NEED);
            return;
        }
        // Vitalita' bassa: prima aiuto/lavoro semplice raggiungibile
        // (anche se l'obiettivo assegnato e' impossibile: ripiego, non
        // attesa infinita). Routine/mining in corso non si interrompono.
        if (tickVitalityRecovery(level, now, far)) return;
        // 6) progetto, 7) ruolo, 8) cassa/banco, 9/10) sociale/riposo.
        tickDayWork(level, now, far);
    }

    /**
     * Lavoro diurno (adulti), identico vicino e lontano dal player:
     * LOD = stessa cascata a cadenza ridotta (think raro + timer
     * scalati), mai campo scoperto congelato, mai catch-up.
     * Ordine: routine in corso da finire (isteresi) -> mining in corso
     * -> nuove routine per priorita' (ritiro necessario, progetto,
     * banco, deposito) -> lavoro del mestiere con fallback immediato
     * tra legno e pietra -> sociale/riposo.
     */
    /** Audit insediamento: inventario di cosa c'e' prima di decidere. */
    public it.alex.npclife.objective.SettlementAudit auditSettlement(ServerLevel level) {
        int pop = 0, adults = 0, bedsClaimed = 0, tools = 0, houses = 0;
        for (NpcEntity other : campNpcs(level, 40)) {
            if (!other.isAlive() || other.home == null
                    || other.home.distSqr(home) > 16) continue;
            pop++;
            if (!other.family.stage().isMinor()) adults++;
            if (other.bedPos != null) bedsClaimed++;
            if (other.ownedToolTier(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE,
                    Items.IRON_PICKAXE) >= 2) tools++;
            houses = Math.max(houses, other.housesBuilt);
        }
        int bedsPlaced = 0, chests = 0, benches = 0, fence = 0;
        if (home != null) {
            for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    BlockPos pos = home.offset(dx, dy, dz);
                    if (!chunkLoaded(level, pos)) continue;
                    var state = level.getBlockState(pos);
                    if (state.is(net.minecraft.tags.BlockTags.BEDS)
                            && state.getValue(net.minecraft.world.level.block.BedBlock.PART)
                            == net.minecraft.world.level.block.state.properties.BedPart.HEAD) bedsPlaced++;
                    else if (state.is(Blocks.CHEST)) chests++;
                    else if (state.is(Blocks.CRAFTING_TABLE)) benches++;
                    else if (state.is(net.minecraft.tags.BlockTags.FENCES)
                            || state.is(net.minecraft.tags.BlockTags.FENCE_GATES)) fence++;
                }
            }
        }
        BlockPos gate = home == null ? null : resolveCampGate(level, level.getGameTime());
        return new it.alex.npclife.objective.SettlementAudit(pop, adults,
                bedsClaimed, bedsPlaced, campStock(level, "cibo"),
                campStock(level, "legno"), campStock(level, "pietra"),
                campStock(level, "ferro"), campStock(level, "lana"),
                tools, houses, chests, benches, fence >= 20, gate != null, 8);
    }

    /** Rissa rara con motivo: antipatia forte accumulata, mai casuale,
     *  si ferma a vita bassa/durata/separazione, conseguenze sociali. */
    private boolean tickBrawl(ServerLevel level, long now) {
        if (family.stage().isMinor() || home == null) return false;
        if (brawlTargetId != null) {
            NpcEntity target = null;
            for (NpcEntity other : campNpcs(level, 12)) {
                if (other.getUUID().equals(brawlTargetId)) { target = other; break; }
            }
            float aff = target == null ? 0 : affinity.get(target.getUUID());
            boolean separated = false;
            for (NpcEntity other : campNpcs(level, 6)) {
                if (other != this && target != null && other != target
                        && !other.family.stage().isMinor()
                        && other.distanceToSqr(this) < 9) { separated = true; break; }
            }
            if (target == null || !target.isAlive()
                    || it.alex.npclife.social.ConflictRules.shouldStop(
                            target.getHealth(), aff, now - brawlStartTick, separated)
                    || now > brawlUntilTick) {
                if (target != null && separated) {
                    announceNearby(level, "<" + family.fullName()
                            + "> Basta cosi', per ora.", 20);
                }
                brawlTargetId = null; brawlUntilTick = -1;
                return false;
            }
            if (distanceToSqr(target) > 4) { navigateTo(target.getX(), target.getY(), target.getZ(), 0.9, false); return true; }
            if (now % 16 == 0) {
                faceToward(target.getX(), target.getZ());
                this.swing(InteractionHand.MAIN_HAND);
                target.hurt(this.damageSources().mobAttack(this), 1.0f);
                affinity.add(target.getUUID(), -2f);
                target.affinity.add(this.getUUID(), -2f);
            }
            return true;
        }
        if (now < nextBrawlCheckTick) return false;
        nextBrawlCheckTick = now + 1200 + this.random.nextInt(1200);
        // Attrito con causa: scarsita' cibo/letti + vicinanza = lite verbale
        // rara che abbassa l'affinita'. Senza causa, nessuna antipatia.
        var audit = auditSettlement(level);
        boolean scarcity = audit.food() < audit.population()
                || audit.bedsPlaced() < audit.population();
        if (scarcity && this.random.nextFloat() < 0.08f) {
            for (NpcEntity other : campNpcs(level, 4)) {
                if (other == this || !other.isAlive() || other.family.stage().isMinor()) continue;
                if (other.getUUID().equals(family.partnerId)) continue;
                affinity.add(other.getUUID(), -12f);
                other.affinity.add(this.getUUID(), -12f);
                announceNearby(level, "<" + family.fullName() + "> "
                        + (audit.food() < audit.population()
                            ? "Qui il cibo non basta per tutti, " + other.family.fullName() + "."
                            : "Non ci sono letti per tutti, " + other.family.fullName() + "."), 20);
                break;
            }
        }
        for (NpcEntity other : campNpcs(level, 4)) {
            if (other == this || !other.isAlive() || other.family.stage().isMinor()) continue;
            boolean sameFamily = other.getUUID().equals(family.partnerId)
                    || family.childIds.contains(other.getUUID());
            float aff = affinity.get(other.getUUID());
            if (it.alex.npclife.social.ConflictRules.canStartBrawl(
                    aff, false, true, sameFamily, distanceTo(other))) {
                brawlTargetId = other.getUUID();
                brawlStartTick = now;
                brawlUntilTick = now + 300;
                announceNearby(level, "<" + family.fullName() + "> Con te ho un conto aperto, "
                        + other.family.fullName() + "!", 24);
                return true;
            }
        }
        return false;
    }


    // ================= Leader del campo (Alex 2026-12-22) =================
    // In ogni squadra c'e' un leader: unico lavoro evoluzione del
    // villaggio e sopravvivenza dei cittadini delegando i lavori.
    // Protezioni: vice/successione (niente punto unico di guasto), in
    // emergenza o senza altri disponibili lavora anche lui (campo da 4
    // non perde un lavoratore quando serve), routine di ispezione
    // visibile (mai fermo a sembrare rotto). Mangia/dorme/si difende
    // come tutti: quelle fasce stanno sopra tickDayWork nella cascata.

    private java.util.List<NpcEntity> campResidents(ServerLevel level) {
        java.util.List<NpcEntity> out = new java.util.ArrayList<>();
        if (home == null) return out;
        for (NpcEntity other : campNpcs(level, 48)) {
            if (!other.isAlive() || other.home == null
                    || other.home.distSqr(home) > 16) continue;
            if (other.migrating || other.isCaravanTravelling()) continue;
            out.add(other);
        }
        return out;
    }

    private void reviewLeader(ServerLevel level, long now) {
        if (home == null || family.stage().isMinor() || now < nextLeaderTick) return;
        nextLeaderTick = now + 600 + this.random.nextInt(120);
        CampRegistry.Camp camp = homeCamp(level);
        if (camp == null) { leaderActing = false; return; }
        CampRegistry registry = CampRegistry.get(level);
        LeaderBoard board = camp.leaderBoard;
        // Orologio vissuto: avanza solo a campo caricato, delta cappato.
        if (camp.leaderLastAdvanceTick < 0) {
            camp.leaderLastAdvanceTick = now;
        } else {
            board.advanceLived(now - camp.leaderLastAdvanceTick);
            camp.leaderLastAdvanceTick = now;
        }
        java.util.List<NpcEntity> residents = campResidents(level);
        if (residents.isEmpty()) { leaderActing = false; return; }
        java.util.List<LeaderBoard.Candidate> candidates = new java.util.ArrayList<>();
        java.util.Map<UUID, NpcEntity> byId = new java.util.HashMap<>();
        for (NpcEntity r : residents) {
            byId.put(r.getUUID(), r);
            var stage = r.family.stage();
            candidates.add(LeaderBoard.Candidate.builder(r.getUUID())
                    .adult(!stage.isMinor())
                    .elder(stage == it.alex.npclife.family.LifeStage.ELDER)
                    .ageDays(r.family.ageDays)
                    .health01(r.getMaxHealth() > 0
                            ? r.getHealth() / r.getMaxHealth() : 1.0)
                    .intelligence(r.family.intelligence)
                    .creativity(r.family.creativity)
                    .experience((int) Math.min(60, r.metrics.total() / 4))
                    .present(true)
                    .build());
        }
        java.util.Set<UUID> gone = new java.util.HashSet<>();
        if (board.leaderId() != null && registry.isDeadNpc(board.leaderId())) {
            gone.add(board.leaderId());
        }
        if (board.viceId() != null && registry.isDeadNpc(board.viceId())) {
            gone.add(board.viceId());
        }
        LeaderBoard.Election election = board.elect(candidates, gone);
        leaderActing = getUUID().equals(election.actingId());
        NpcEntity leaderNpc = election.leaderId() == null ? null
                : byId.get(election.leaderId());
        NpcEntity viceNpc = election.viceId() == null ? null
                : byId.get(election.viceId());
        if (leaderNpc != null) camp.leaderName = leaderNpc.family.fullName();
        if (viceNpc != null) camp.viceName = viceNpc.family.fullName();
        leaderNameCache = camp.leaderName == null ? "" : camp.leaderName;
        if (election.changed()) {
            registry.leaderChanged();
            if (leaderActing && leaderNpc != null) {
                announceNearby(level, "<" + family.fullName()
                        + "> Guidero' io il campo"
                        + (viceNpc != null ? ", " + viceNpc.family.fullName()
                                + " e' il mio vice." : ".")
                        + " Lavori assegnati da me, nessuno fermo.", 40);
                setAnimAction(ANIM_WAVE, 40);
            }
        }
        if (!leaderActing) return;
        assignLeaderWork(level, now, camp, residents, byId);
    }

    /** Il leader assegna i bisogni scoperti ai cittadini liberi. */
    private void assignLeaderWork(ServerLevel level, long now,
            CampRegistry.Camp camp, java.util.List<NpcEntity> residents,
            java.util.Map<UUID, NpcEntity> byId) {
        // Costruzione (fix piazzati=0 #177): prima non era assegnabile,
        // il costruttore restava su legno e la casa emergeva solo di
        // notte come obiettivo dichiarato duplicato. Ora bisogno vero
        // del leader, priorita' sotto legno e sopra pietra.
        String[][] kinds = {{"cibo", "90", "cacciatore"}, {"lana", "85", "curatore"},
                {"legno", "70", "taglialegna"},
                {"costruzione", String.valueOf(BuildRules.LEADER_PRIORITY), "costruttore"},
                {"pietra", "60", "minatore"}, {"ferro", "50", "minatore"}};
        java.util.List<LeaderBoard.Need> needs = new java.util.ArrayList<>();
        int pop = residents.size();
        boolean emergency = campStock(level, "cibo") < pop;
        boolean hasBuilder = residents.stream()
                .anyMatch(r -> BuildRules.isBuilder(r.job) && !r.family.stage().isMinor());
        int houses = residents.stream().mapToInt(r -> r.housesBuilt).max().orElse(0);
        for (String[] k : kinds) {
            String kind = k[0];
            if (kind.equals("costruzione")) {
                if (!BuildRules.constructionNeedOpen(hasBuilder, houses,
                        effectiveHouseCap(), emergency)) continue;
            } else if (campStock(level, kind) >= campNeedTarget(kind)) continue;
            CampNeed existing = campNeeds().get(kind);
            if (existing != null && existing.retryAfterTick > now) continue;
            if (existing != null && existing.assignee != null) {
                NpcEntity a = byId.get(existing.assignee);
                if (a != null && kind.equals(a.campNeedKind)) continue; // gia' coperto
            }
            LeaderBoard.Need need = LeaderBoard.Need.of(kind,
                    Integer.parseInt(k[1]), k[2]);
            if (emergency && kind.equals("cibo")) need = need.asEmergency();
            needs.add(need);
        }
        if (needs.isEmpty()) return;
        java.util.List<LeaderBoard.Worker> workers = new java.util.ArrayList<>();
        for (NpcEntity r : residents) {
            if (r.family.stage().isMinor()) continue;
            workers.add(LeaderBoard.Worker.builder(r.getUUID())
                    .role(r.effectiveRole())
                    .compatibleRoles(new java.util.HashSet<>(r.compatibleRoles()))
                    .skill01(Math.min(1.0, r.metrics.total() / 80.0))
                    .distanceBlocks(Math.sqrt(r.distanceToSqr(this)))
                    .load(r.campNeedKind.isEmpty() ? 0 : 1)
                    .available(r.campNeedKind.isEmpty())
                    .canWork(true)
                    .health01(r.getMaxHealth() > 0
                            ? r.getHealth() / r.getMaxHealth() : 1.0)
                    .build());
        }
        LeaderBoard.Plan plan = camp.leaderBoard.assign(needs, workers,
                getUUID(), emergency);
        boolean changedAny = false;
        for (LeaderBoard.Assignment a : plan.assignments()) {
            NpcEntity worker = byId.get(a.workerId());
            if (worker == null) continue;
            CampNeed existing = campNeeds().get(a.kind());
            boolean already = existing != null
                    && a.workerId().equals(existing.assignee)
                    && a.kind().equals(worker.campNeedKind);
            campNeeds().put(a.kind(), new CampNeed(a.workerId(), now));
            worker.campNeedKind = a.kind();
            worker.objectiveTask = a.kind();
            worker.objectiveFocusId = switch (a.kind()) {
                case "lana" -> "camp_beds";
                case "cibo" -> "camp_food";
                case "legno" -> "camp_wood";
                case "costruzione" -> "camp_house";
                case "pietra" -> "camp_stone";
                default -> "standing_" + a.kind();
            };
            worker.leaderAssignedUntilTick = now + 12000;
            if (!already && worker != this) {
                lookAtEntity(worker);
                setAnimAction(ANIM_WAVE, 36);
                announceNearby(level, "<" + family.fullName() + "> "
                        + worker.family.fullName() + ", " + a.orderTextIt(), 36);
                changedAny = true;
            }
        }
        if (changedAny) CampRegistry.get(level).leaderChanged();
    }

    /** Routine visibile del leader: ispeziona a rotazione, mai fermo. */
    private void tickLeaderDuty(ServerLevel level, long now) {
        if (leaderDutyTarget == null || now >= leaderDutyUntilTick) {
            leaderDutyStep++;
            leaderDutyUntilTick = now + 240 + this.random.nextInt(120);
            leaderDutyTarget = switch (leaderDutyStep % 4) {
                case 0 -> { // cassa comune: scorte
                    BlockPos chest = findCampChest(level);
                    yield chest != null ? chest : home;
                }
                case 1 -> home.offset(2, 0, -5); // letti/capanna
                case 2 -> { // cantiere del costruttore, se c'e'
                    BlockPos lot = null;
                    for (NpcEntity r : campResidents(level)) {
                        if (r.buildLot != null) { lot = r.buildLot; break; }
                    }
                    yield lot != null ? lot : home.offset(-3, 0, 3);
                }
                default -> home; // centro campo: piano e ordini
            };
        }
        double distSqr = distanceToSqr(leaderDutyTarget.getX() + 0.5,
                leaderDutyTarget.getY(), leaderDutyTarget.getZ() + 0.5);
        if (distSqr > 6.25) {
            navigateTo(leaderDutyTarget.getX() + 0.5, leaderDutyTarget.getY(),
                    leaderDutyTarget.getZ() + 0.5, 0.72, false);
        } else {
            faceToward(leaderDutyTarget.getX() + 0.5,
                    leaderDutyTarget.getZ() + 0.5);
            if (now % 40 == 0) setAnimAction(ANIM_WORK, 30);
        }
    }

    public boolean isLeaderActing() { return leaderActing; }

    /** Debug leader per /npc debug camp. */
    public String leaderSummary(ServerLevel level) {
        CampRegistry.Camp camp = home == null ? null : homeCamp(level);
        if (camp == null) return "leader=nessuno";
        return "leader=" + (camp.leaderName == null || camp.leaderName.isEmpty()
                ? "?" : camp.leaderName)
                + " vice=" + (camp.viceName == null || camp.viceName.isEmpty()
                ? "-" : camp.viceName)
                + " " + camp.leaderBoard.summary();
    }

    /** Obiettivo principale campo (nucleo generale): uno alla volta,
     *  sotto-incarico concreto, mai idle confuso di giorno. */
    private void reviewObjectiveFocus(ServerLevel level, long now) {
        if (now < nextObjectiveTick || home == null) return;
        // Incarico assegnato dal leader: non riscrivere obiettivo finche'
        // e' vivo (il leader controlla e riassegna lui).
        if (now < leaderAssignedUntilTick && !campNeedKind.isEmpty()) {
            nextObjectiveTick = now + 600;
            return;
        }
        // Leader: niente auto-assegnazione ordinaria, coordina lui.
        if (leaderActing && campNeedKind.isEmpty()) {
            nextObjectiveTick = now + 600;
            return;
        }
        nextObjectiveTick = now + 600;
        var audit = auditSettlement(level);
        int pop = audit.population();
        java.util.Map<String, Double> metrics = audit.metrics();
        // Incarico fallito di recente (memoria negativa): l'obiettivo che
        // lo richiede si salta e si passa al successivo eseguibile, invece
        // di restare fermi su camp_beds/lana senza pecore (prova 19/12).
        // Distribuzione vera (prova distante 22/12): le metriche sono di
        // campo e identiche per tutti, quindi senza questo filtro i 4 NPC
        // scelgono lo stesso obiettivo ma uno solo diventa esecutore.
        // Un obiettivo il cui incarico ha gia' un altro assegnatario si
        // salta: il prossimo NPC cade sul bisogno successivo.
        var objectives = it.alex.npclife.objective.ObjectiveEngine
                .campStarterObjectives(pop).stream()
                .filter(o -> o.requirements().stream()
                        .noneMatch(r -> campNeedOnCooldown(r.taskKind(), now)
                                || campNeedTakenByOther(r.taskKind())
                                // Solo il costruttore dichiara costruzione:
                                // prima ci cadevano in due di notte (#177).
                                || (r.taskKind().equals("costruzione")
                                        && !BuildRules.canClaimConstruction(job))))
                .toList();
        var focus = it.alex.npclife.objective.ObjectiveEngine.chooseFocus(
                objectives, metrics, objectiveFocusId, 15);
        objectiveFocusId = focus.objectiveId();
        objectiveTask = focus.taskKind();
        // Incarico obiettivo -> bisogno campo assegnato (se libero).
        // Costruzione inclusa (solo costruttore, filtro sopra): il claim
        // in campNeeds la rende unica e deduplicabile come gli altri.
        if (focus.hasTask() && campNeedKind.isEmpty()
                && campNeedTarget(objectiveTask) > 0) {
            CampNeed need = campNeeds().get(objectiveTask);
            if (need == null && !campNeedOnCooldown(objectiveTask, now)) {
                campNeeds().put(objectiveTask, new CampNeed(this.getUUID(), now));
                campNeedKind = objectiveTask;
            }
        }
    }

    public String objectiveFocusId() { return objectiveFocusId; }
    public String objectiveTask() { return objectiveTask; }
    /** Esecutore vero dell'incarico campo ("" se nessuno): il QA lo
     *  distingue dall'incarico obiettivo, che puo' essere solo dichiarato. */
    public String campNeedKind() { return campNeedKind; }
    public String jobName() { return job == null ? "-" : job; }

    /** Debug cantiere per QA: distingue lotto mai scelto / assi sotto
     *  soglia / sessione in corso quando piazzati resta 0. */
    public String buildSummary() {
        return "assi=" + countItem(Items.OAK_PLANKS)
                + " tronchi=" + countLogs()
                + " lotto=" + (buildLot == null ? "no" : buildLot.toShortString())
                + " fase=" + buildStage
                + " case=" + housesBuilt
                + " routine=" + routinePhase;
    }
    public boolean chestSurplusNow() { return hasChestSurplus(); }

    /** Riassunto debug timer vitalita' (/npc debug camp). */
    public String vitalitySummary() {
        VitalityTimer.Settings settings = NpcLifeConfig.vitalitySettings();
        if (!settings.enabled) return "vitalita=off";
        if (!vitality.initialized()) return "vitalita=piena(non ancora tickata)";
        return String.format(java.util.Locale.ROOT,
                "vitalita=%.1fg(%d%%) banda=%s%s%s",
                vitality.remainingTicks() / (double) VitalityTimer.TICKS_PER_DAY,
                Math.round(vitality.fraction(settings) * 100.0),
                vitalityBand,
                vitalityProtectedNow ? " protetto" : "",
                vitalityBlockedNow ? " bloccato-pausa" : "");
    }

    private void snapshotVitalityMetrics() {
        vitalityMetricSnapshot[0] = metrics.blocksBroken;
        vitalityMetricSnapshot[1] = metrics.blocksPlaced;
        vitalityMetricSnapshot[2] = metrics.itemsDeposited;
        vitalityMetricSnapshot[3] = metrics.itemsWithdrawn;
        vitalityMetricSnapshot[4] = metrics.itemsCrafted;
        vitalityMetricSnapshot[5] = metrics.placesLearned;
        vitalityMetricSnapshot[6] = metrics.knownPlaceReturns;
        vitalityMetricSnapshot[7] = metrics.routeReuses;
        vitalitySnapshotReady = true;
    }

    private NpcEntity nearestCompanion(ServerLevel level) {
        NpcEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (NpcEntity other : level.getEntitiesOfClass(NpcEntity.class,
                this.getBoundingBox().inflate(32))) {
            if (other == this || !other.isAlive() || other.family.stage().isMinor()) continue;
            double d = this.distanceToSqr(other);
            if (d < bestD) { bestD = d; best = other; }
        }
        return best;
    }

    /**
     * Avanza il timer vitalita' col tempo vissuto da questo think.
     * Chunk scaricato = tick() non gira = pausa, e il gap al reload e'
     * cappato: niente catch-up. Crediti dai delta ActionMetrics
     * (mining/raccolta, costruzione, deposito/ritiro, craft, esplorazione)
     * piu' progressi parziali (movimento verso obiettivo, mining parziale)
     * e crediti espliciti (aiuto, commercio). Ritorna true se l'NPC si e'
     * spento da timer in questo tick.
     */
    private boolean tickVitality(ServerLevel level, long now) {
        VitalityTimer.Settings settings = NpcLifeConfig.vitalitySettings();
        if (lastVitalityTick < 0) { // spawn/reload: baseline, niente crediti vecchi
            lastVitalityTick = now;
            snapshotVitalityMetrics();
            lastVitalityPos = this.position();
            movedAnchorPos = this.position();
            if (lastVitalityCreditTick < 0) lastVitalityCreditTick = now;
        }
        long elapsedRaw = Math.max(0, now - lastVitalityTick);
        lastVitalityTick = now;
        double elapsed = Math.min(elapsedRaw, 600)
                * (isPreDiscoverySlow() ? lifeSpeedFactor : 1.0);
        // Movimento reale recente: chi e' immobile puo' essere congelato
        // da un bug, quindi e' protetto dalla morte da timer.
        if (movedAnchorPos == null) movedAnchorPos = this.position();
        if (this.position().distanceToSqr(movedAnchorPos) > 2.25) {
            lastMovedTick = now;
            movedAnchorPos = this.position();
        }
        double movedTowardGoal = 0;
        if (lastVitalityPos != null && (!this.getNavigation().isDone()
                || migrating || isCaravanTravelling())) {
            movedTowardGoal = Math.sqrt(this.position().distanceToSqr(lastVitalityPos));
        }
        lastVitalityPos = this.position();
        double mineDelta = 0;
        if (mineTarget != null && mineProgress > prevMineProgress) {
            mineDelta = Math.min(1.0, (mineProgress - prevMineProgress) / 60.0);
        }
        prevMineProgress = mineProgress;
        double credit = pendingVitalityCredit;
        pendingVitalityCredit = 0;
        if (vitalitySnapshotReady) {
            credit += VitalityTimer.creditFor(
                    metrics.blocksBroken - vitalityMetricSnapshot[0],
                    metrics.blocksPlaced - vitalityMetricSnapshot[1],
                    metrics.itemsDeposited - vitalityMetricSnapshot[2],
                    metrics.itemsWithdrawn - vitalityMetricSnapshot[3],
                    metrics.itemsCrafted - vitalityMetricSnapshot[4],
                    metrics.placesLearned - vitalityMetricSnapshot[5],
                    metrics.knownPlaceReturns - vitalityMetricSnapshot[6],
                    metrics.routeReuses - vitalityMetricSnapshot[7],
                    movedTowardGoal, mineDelta);
        }
        snapshotVitalityMetrics();
        if (credit > 0) lastVitalityCreditTick = now;

        VitalityTimer.Context ctx = new VitalityTimer.Context();
        LifeStage stage = family.stage();
        ctx.protectedCategory = stage.isMinor() || stage == LifeStage.ELDER
                || isPreDiscoverySlow() || this.getHealth() < 14.0f || foodLevel <= 6;
        ctx.healthyAdult = stage == LifeStage.ADULT
                && this.getHealth() >= 14.0f && foodLevel > 6;
        ctx.travelling = migrating || isCaravanTravelling();
        ctx.engaged = routinePhase != ROUTINE_NONE || mineTarget != null
                || (combatThreatId != null && now < combatUntilTick);
        boolean taskAssigned = !campNeedKind.isEmpty() || !objectiveTask.isEmpty();
        // Incarico assegnato ma nessun credito da un giorno e timer gia'
        // basso: obiettivo impossibile/bloccato dal sistema, non pigrizia.
        // Decadimento in pausa e ripiego su lavoro semplice (recovery).
        ctx.blockedObjective = now < vitalityBlockedUntilTick
                || (taskAssigned && vitalityBand != VitalityTimer.Band.OK
                        && now - lastVitalityCreditTick > VitalityTimer.TICKS_PER_DAY);
        ctx.sleeping = sleepingInBed;
        ctx.eating = eatFoodItem != null || now - lastMealTick < 1200;
        ctx.movedRecently = now - lastMovedTick < VitalityTimer.TICKS_PER_DAY;
        ctx.simpleJobAvailable = vitalityBand == VitalityTimer.Band.OK || home != null
                || findCampChest(level) != null || nearestCompanion(level) != null;
        vitalityProtectedNow = ctx.protectedCategory || !ctx.healthyAdult;
        vitalityBlockedNow = ctx.blockedObjective;

        VitalityTimer.Result result = vitality.update(elapsed, credit, ctx, settings);
        vitalityBand = result.bandAfter;
        String name = this.getDisplayName().getString();
        if (result.enteredLow) {
            NpcLifeMod.LOGGER.warn("NPC Life vitalita': {} sotto soglia ({}), cerca aiuto/lavoro semplice",
                    name, vitalitySummary());
        }
        if (result.enteredCritical) {
            NpcLifeMod.LOGGER.warn("NPC Life vitalita': {} critico ({})", name, vitalitySummary());
            announceNearby(level, name + " sembra sfinito: da giorni non conclude nulla.", 64);
        }
        if (result.enteredEmpty) {
            NpcLifeMod.LOGGER.warn("NPC Life vitalita': {} a zero, periodo di grazia iniziato ({})",
                    name, vitalitySummary());
            announceNearby(level, name + " si sta spegnendo: gli serve fare qualcosa, subito.", 64);
        }
        if (result.recovered) {
            NpcLifeMod.LOGGER.info("NPC Life vitalita': {} recuperato ({})", name, vitalitySummary());
        }
        if (result.deathDue) {
            dieFromVitality(level);
            return true;
        }
        return false;
    }

    /** Morte da timer: causa chiara in log/chat e nel messaggio di morte,
     *  lutto e drop gestiti da die() come ogni altra morte. */
    private void dieFromVitality(ServerLevel level) {
        String name = this.getDisplayName().getString();
        NpcLifeMod.LOGGER.warn("NPC Life vitalita': {} si spegne dopo giorni vissuti senza "
                + "completare azioni (timer a zero, grazia finita, adulto sano e libero, "
                + "lavoro semplice disponibile)", name);
        announceNearby(level, name + " si e' spento dopo giorni senza fare nulla.", 96);
        try {
            var source = level.damageSources().source(
                    net.minecraft.resources.ResourceKey.create(
                            net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                                    "npclife", "vitality")));
            this.hurt(source, Float.MAX_VALUE);
        } catch (RuntimeException e) {
            NpcLifeMod.LOGGER.warn("NPC Life vitalita': damage type non disponibile ({})",
                    e.getMessage());
        }
        if (this.isAlive()) this.kill();
    }

    private void finishRecovery(long now, double credit) {
        // Credito solo per recupero vero: aiuto/raccolta/deposito, oppure
        // obiettivo semplice raggiunto camminando davvero. Gia' sul posto
        // da fermo non ricarica (e resta protetto come possibile blocco).
        boolean travelled = recoveryStartPos != null
                && this.position().distanceToSqr(recoveryStartPos) > 36.0;
        if (credit > 0 && (travelled || credit >= VitalityTimer.CREDIT_HELP)
                && now - lastRecoveryCreditTick >= 6000) {
            pendingVitalityCredit += credit;
            lastRecoveryCreditTick = now;
        }
        recoverySinceTick = -1;
        recoveryStartPos = null;
        nextRecoveryTick = now + 6000;
    }

    /**
     * Sotto soglia: aiuto/lavoro semplice raggiungibile, in ordine drop
     * vicini, deposito surplus in cassa, aiuto a/da compagno affamato,
     * cassa/casa, raccolta semplice, compagno sociale. Se in due minuti
     * non si conclude nulla, il lavoro semplice e' impossibile (blocco
     * sistema/terreno): timer in pausa protettiva e riprova piu' tardi,
     * mai morte per questo. Ritorna true se ha preso il think.
     */
    private boolean tickVitalityRecovery(ServerLevel level, long now, boolean far) {
        if (vitalityBand == VitalityTimer.Band.OK || family.stage().isMinor()) return false;
        if (routinePhase != ROUTINE_NONE || mineTarget != null) return false;
        if (now < nextRecoveryTick) return false;
        if (recoverySinceTick < 0) {
            recoverySinceTick = now;
            recoveryStartPos = this.position();
        }
        if (now - recoverySinceTick > 2400) {
            recoverySinceTick = -1;
            recoveryStartPos = null;
            vitalityBlockedUntilTick = now + 12000;
            nextRecoveryTick = now + 12000;
            NpcLifeMod.LOGGER.warn("NPC Life vitalita': {} non riesce nel lavoro semplice, "
                    + "timer in pausa protettiva e riprova piu' tardi ({})",
                    this.getDisplayName().getString(), vitalitySummary());
            return false;
        }
        // 1) Drop vicini da raccogliere.
        ItemEntity bestDrop = null;
        double bestDropD = Double.MAX_VALUE;
        for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class,
                this.getBoundingBox().inflate(12))) {
            if (drop.getItem().isEmpty() || drop.getItem().is(Items.EMERALD)) continue;
            double d = this.distanceToSqr(drop);
            if (d < bestDropD) { bestDropD = d; bestDrop = drop; }
        }
        if (bestDrop != null) {
            if (bestDropD <= 12.25) {
                collectNearbyDrops(level);
                finishRecovery(now, VitalityTimer.CREDIT_HELP);
            } else {
                navigateTo(bestDrop.getX(), bestDrop.getY(), bestDrop.getZ(), 0.72, false);
            }
            return true;
        }
        // 2) Deposito surplus nella cassa del campo (routine vera).
        if (hasChestSurplus() && startChestRoutine(level, now)) {
            recoverySinceTick = -1;
            recoveryStartPos = null;
            tickRoutine(level, now, far);
            return true;
        }
        // 3) Aiuto: compagno vicino, cibo a chi e' affamato.
        NpcEntity companion = nearestCompanion(level);
        if (companion != null && (foodLevel < 16 || companion.foodLevel < 16)) {
            if (this.distanceToSqr(companion) <= 6.25) {
                boolean helped = companion.shareFoodWith(this) || this.shareFoodWith(companion);
                lookAtEntity(companion);
                // shareFoodWith accredita gia' entrambi; senza cibo scambiato
                // vale comunque aver raggiunto e chiesto aiuto camminando.
                finishRecovery(now, helped ? 0 : VitalityTimer.CREDIT_BLOCK_BROKEN);
            } else {
                navigateTo(companion.getX(), companion.getY(), companion.getZ(), 0.72, false);
            }
            return true;
        }
        // 4) Cassa o casa: obiettivo semplice raggiungibile.
        BlockPos chest = findCampChest(level);
        BlockPos goal = chest != null ? chest : home;
        if (goal != null && chunkLoaded(level, goal)
                && this.blockPosition().distSqr(goal) > 9) {
            navigateTo(goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5, 0.72, false);
            return true;
        }
        // 5) Raccolta semplice (legno/pietra) col mining normale.
        if (tryMine(level, now, far, "log", "stone")) {
            recoverySinceTick = -1;
            recoveryStartPos = null;
            return true;
        }
        // 6) Compagno sociale: raggiungerlo e stare con lui.
        if (companion != null && this.distanceToSqr(companion) > 6.25) {
            navigateTo(companion.getX(), companion.getY(), companion.getZ(), 0.72, false);
            return true;
        }
        if (companion != null) {
            lookAtEntity(companion);
            finishRecovery(now, VitalityTimer.CREDIT_BLOCK_BROKEN);
            return true;
        }
        // Niente di semplice disponibile: lavoro normale, pavimento protettivo.
        recoverySinceTick = -1;
        recoveryStartPos = null;
        nextRecoveryTick = now + 6000;
        return false;
    }
    public BlockPos bedPosition() { return bedPos; }

    private void tickDayWork(ServerLevel level, long now, boolean far) {
        reviewRole(level, now);
        reviewLeader(level, now);
        reviewObjectiveFocus(level, now);
        if (tickBrawl(level, now)) return;
        if (routinePhase != ROUTINE_NONE) { tickRoutine(level, now, far); return; }
        collectNearbyDrops(level);
        if (mineTarget != null) { tickMining(level, now); return; }
        if (now < pendingCollectUntilTick) return; // raccogli i drop appena caduti
        maybeCraftAndEquip(level, now); // fusione/equipaggiamento; craft vero al banco
        // Fame senza cibo pronto ma con crudo: cuoci subito (priorita' 3/8).
        if (foodLevel <= 12 && countReadyFood() == 0 && countRawFood() > 0
                && startCookRoutine(level, now)) { tickRoutine(level, now, far); return; }
        // Leader in carica: il suo lavoro e' coordinare (ispeziona,
        // assegna, controlla). Lavora lui solo se il piano lo ha
        // assegnato in emergenza o come unica opzione (campNeedKind).
        if (leaderActing) {
            // Leader incaricato in emergenza: prima l'utensile al banco
            // se gli manca (es. piccone), poi l'incarico vero.
            if (!campNeedKind.isEmpty() && now >= benchCooldownTick
                    && needsBenchCraft() && startBenchRoutine(level, now)) {
                tickRoutine(level, now, far); return;
            }
            if (!campNeedKind.isEmpty() && tickCampNeed(level, now, far)) return;
            tickLeaderDuty(level, now);
            return;
        }
        if (maybeStartRoutine(level, now)) { tickRoutine(level, now, far); return; }
        // Bisogno campo (7): sotto progetto, sopra sociale.
        if (tickCampNeed(level, now, far)) return;
        // Cibo: latte/veleno, caccia rispettosa se affamato, raccolta orto.
        if (tickMilk(level, now)) return;
        if (tickHunt(level, now, far)) return;
        if (("raccoglitore".equals(job) || "mercante".equals(job))
                && tickHarvest(level, now)) return;
        // Routine del ruolo specializzato, poi lavoro del mestiere base.
        if (tickRoleWork(level, now, far)) return;

        switch (job) {
            case "costruttore" -> {
                // Fornisce il proprio cantiere: assi prima di tutto.
                int plankSupply = buildLot != null ? 32 : 24;
                if (countItem(Items.OAK_PLANKS) < plankSupply && countLogs() < 4
                        && tryMine(level, now, far, "log", "stone")) return;
                if (countItem(Items.COBBLESTONE) < 8
                        && tryMine(level, now, far, "stone", "log")) return;
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(60)
                        && !savingForHouse()) {
                    nextBuildTick = now + scaledInterval(600, 600);
                    buildSmallThing(level);
                    return;
                }
                wanderNear(home, 14, 0.62);
            }
            case "raccoglitore" -> {
                // Minatore di superficie + legna: pietra/carbone/ferro
                // dall'affioramento, surplus in cassa per il campo.
                if (countLogs() < 6 && tryMine(level, now, far, "log", "stone")) return;
                if (countItem(Items.COBBLESTONE) < 12
                        && tryMine(level, now, far, "stone", "log")) return;
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(80)) {
                    nextBuildTick = now + scaledInterval(400, 400);
                    plantSomething(level);
                    return;
                }
                wanderNear(home, 24, 0.68);
            }
            case "mercante" -> {
                // Contribuisce materiali e cibo al campo, non solo wander:
                // legna e pietra di superficie, surplus in cassa.
                if (countLogs() < 4 && countItem(Items.OAK_PLANKS) < 16
                        && tryMine(level, now, far, "log", "stone")) return;
                if (countItem(Items.COBBLESTONE) < 8
                        && tryMine(level, now, far, "stone", "log")) return;
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(40)) {
                    nextBuildTick = now + scaledInterval(600, 600);
                    plantSomething(level);
                    return;
                }
                wanderNear(home, 10, 0.58);
            }
            default -> { // esploratore: pietra/minerali in superficie, poi gira
                if (countItem(Items.COBBLESTONE) < 16
                        && tryMine(level, now, far, "stone", "log")) return;
                if (countLogs() < 2 && tryMine(level, now, far, "log", "stone")) return;
                wanderNear(home, 32, 0.78);
            }
        }
    }

    /**
     * Mining con fallback nello stesso think e timer separati per ramo:
     * se il legno non si trova, prova subito la pietra (e viceversa),
     * senza che un timer condiviso blocchi l'altro ramo per minuti.
     */
    private boolean tryMine(ServerLevel level, long now, boolean far,
                            String first, String second) {
        if (tryMineKind(level, now, far, first)) return true;
        return second != null && !second.equals(first)
                && tryMineKind(level, now, far, second);
    }

    private boolean tryMineKind(ServerLevel level, long now, boolean far, String kind) {
        long timer = kind.equals("log") ? nextLogMineTick
                : kind.equals("terra") ? nextTerraMineTick : nextStoneMineTick;
        if (now < timer) return false;
        if (startMining(level, kind)) return true;
        long retry = far || isPreDiscoverySlow()
                ? scaledInterval(600, 600) : 200 + this.random.nextInt(200);
        if (kind.equals("log")) nextLogMineTick = now + retry;
        else if (kind.equals("terra")) nextTerraMineTick = now + retry;
        else nextStoneMineTick = now + retry;
        return false;
    }

    /** A spawn/reload i timer ripartono sfalsati: niente pensieri/build sincronizzati. */
    private void jitterTimers(long now) {
        timersJittered = true;
        nextThinkTick = now + this.random.nextInt(20);
        nextBuildTick = Math.max(nextBuildTick, now + this.random.nextInt(300));
        nextActionTick = now + this.random.nextInt(50);
        nextCraftTick = now + this.random.nextInt(200);
        nextLogMineTick = now + this.random.nextInt(50);
        nextStoneMineTick = now + this.random.nextInt(50);
        chestCooldownTick = now + this.random.nextInt(400);
        benchCooldownTick = now + this.random.nextInt(400);
        nextCampNeedCheckTick = now + this.random.nextInt(600);
        nextBuildSessionTick = Math.max(nextBuildSessionTick, now + this.random.nextInt(200));
        nextCombatScanTick = now + this.random.nextInt(10);
        nextEconomyTick = now + this.random.nextInt(600);
        nextPlayTick = now + this.random.nextInt(1000);
        nextMigrationCheckTick = Math.max(nextMigrationCheckTick,
                now + 12000 + this.random.nextInt(12000));
        lastGreetTick = now - this.random.nextInt(6000);
        lastTradeTick = now - 1000;
        nextHungerTick = nextHungerTick > now
                ? nextHungerTick + this.random.nextInt(200)   // persistito: piccolo jitter
                : now + 3000 + this.random.nextInt(3000);
    }

    /** Impegno cantiere o accumulo assi: non sprecarle in piccole cose. */
    private boolean savingForHouse() {
        if (housesBuilt >= effectiveHouseCap()) return false;
        // Costruttore: riserva dalla soglia lotto (8 assi kit), non da
        // 16: prima le piccole cose potevano spenderle sotto soglia.
        if (BuildRules.isBuilder(job)) {
            return buildLot != null || countItem(Items.OAK_PLANKS)
                    >= BuildRules.PLANKS_FOR_NEW_LOT;
        }
        return buildLot != null || countItem(Items.OAK_PLANKS) >= 16;
    }

    /**
     * Passeggiata: finisce la camminata in corso (prima: 1 think su 4
     * cambiava meta a meta' percorso, direzione a zigzag continuo), poi
     * a volte si ferma un po' a guardarsi intorno prima di ripartire.
     * Meta non troppo vicina (niente micro-spostamenti) ne' troppo sopra/
     * sotto (tetti/cime d'albero: path destinati a fallire); se nessun
     * candidato e' ideale usa il primo valido, in collina non si blocca.
     */
    private void wanderNear(BlockPos center, int radius, double speed) {
        ServerLevel level = (ServerLevel) this.level();
        long now = level.getGameTime();
        // In acqua o in rotta di terra alternativa: niente nuove mete
        // casuali che invertono la direzione (esploratore a mollo).
        if (swimAction != WaterNavigation.SwimAction.NONE || this.isInWater()
                || boatPhase != BOAT_PHASE_NONE) return;
        if (detourWaypoint != null) {
            if (this.getNavigation().isDone()) {
                navigateTo(detourWaypoint.x, detourWaypoint.y, detourWaypoint.z,
                        Math.max(speed, 0.7), false);
            }
            return;
        }
        if (!this.getNavigation().isDone()) return; // finisci dove stavi andando
        if (now < nextWanderTick) return; // pausa naturale da fermo
        if (this.random.nextInt(100) < 30) {
            nextWanderTick = now + 40 + this.random.nextInt(80); // 2-6s fermo
            return;
        }
        int fallbackX = 0, fallbackY = 0, fallbackZ = 0;
        boolean haveFallback = false;
        for (int i = 0; i < 6; i++) {
            int x = center.getX() + this.random.nextInt(radius * 2 + 1) - radius;
            int z = center.getZ() + this.random.nextInt(radius * 2 + 1) - radius;
            if (!chunkLoaded(level, x, z)) continue; // mai generare terreno nuovo
            int y = level.getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            // Mai meta in fluido (acqua/lava ai piedi o sotto): era cosi'
            // che esploratore/mercante finivano a mollo senza un piano.
            // Attraversare resta possibile quando la meta e' oltre l'acqua
            // (carovana/migrazione), non come passeggiata casuale nel lago.
            if (isFluidAt(level, x, y, z) || isFluidAt(level, x, y - 1, z)) continue;
            // Posti pericolosi ricordati: la passeggiata li evita.
            if (brain.spatial().dangerAt(x, z, 10) > 0.6) continue;
            if (!haveFallback) {
                fallbackX = x; fallbackY = y; fallbackZ = z; haveFallback = true;
            }
            double dx = x + 0.5 - this.getX(), dz = z + 0.5 - this.getZ();
            if (dx * dx + dz * dz < 9.0) continue; // almeno 3 blocchi: vera camminata
            if (Math.abs(y - this.blockPosition().getY()) > 5) continue;
            if (!navigateTo(x + 0.5, y, z + 0.5, speed, false)) {
                nextWanderTick = now + 20 + this.random.nextInt(20);
            }
            return;
        }
        if (haveFallback && !navigateTo(fallbackX + 0.5, fallbackY, fallbackZ + 0.5,
                speed, false)) {
            nextWanderTick = now + 20 + this.random.nextInt(20);
        } else if (!haveFallback) {
            nextWanderTick = now + 20; // nessun chunk valido: riprova tra poco
        }
    }

    /**
     * Costruisce piccole cose: lampione, panchina, muretto, sentiero.
     * Ogni cosa costa materiali veri controllati PRIMA di piazzare:
     * senza materiali non piazza nulla (niente blocchi dal nulla).
     */
    /** Terraforming base: libera erba/fiori/arbusti nel lotto, riempie
     *  buche con terra vera dall'inventario. Mai blocchi artificiali,
     *  mai alberi grandi, niente scavi enormi. */
    private void prepareLot(ServerLevel level, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                BlockPos pos = center.offset(dx, 0, dz);
                if (!chunkLoaded(level, pos)) continue;
                BlockState state = level.getBlockState(pos);
                if (state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
                        || state.is(BlockTags.FLOWERS) || state.is(Blocks.DEAD_BUSH)
                        || state.is(Blocks.FERN) || state.is(Blocks.SNOW)) {
                    level.destroyBlock(pos, false, this);
                } else if (state.isAir() && level.getBlockState(pos.below()).isAir()
                        && countItem(Items.DIRT) > 0) {
                    if (consumeItem(Items.DIRT, 1)) {
                        level.setBlock(pos.below(), Blocks.DIRT.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    private void buildSmallThing(ServerLevel level) {
        // Niente costruzione casuale sparsa (playtest): ogni blocco appartiene
        // a un progetto con scopo. Sentiero verso il cancello, lampione lungo
        // il sentiero, riparazione recinto. Senza progetto: prepara terreno.
        if (!canModifyWorld(level) || home == null) return;
        if (buildsDone >= effectiveBuildCap(60)) return;
        // 1) Sentiero campo -> cancello sud, un blocco alla volta.
        for (int dz = 3; dz <= 7; dz++) {
            BlockPos ground = home.offset(0, -1, dz);
            if (chunkLoaded(level, ground) && level.getBlockState(ground).is(Blocks.GRASS_BLOCK)
                    && level.getBlockState(ground.above()).isAir()) {
                level.setBlock(ground, Blocks.DIRT_PATH.defaultBlockState(), 3);
                buildsDone++;
                brain.recordOutcome("build", "path", true, 0.5);
                return;
            }
        }
        // 2) Lampione lungo il sentiero (solo due punti funzionali).
        for (int dz : new int[]{3, 6}) {
            BlockPos base = home.offset(1, 0, dz);
            if (chunkLoaded(level, base) && level.getBlockState(base).isAir()
                    && countItem(Items.OAK_PLANKS) >= 4) {
                if (placeIfAir(level, base, Blocks.OAK_FENCE.defaultBlockState())
                        && placeIfAir(level, base.above(), Blocks.LANTERN.defaultBlockState())) {
                    consumeItem(Items.OAK_PLANKS, 4);
                    buildsDone++;
                    brain.recordOutcome("build", "lamp", true, 0.5);
                    return;
                }
            }
        }
        // 3) Riparazione recinto perimetrale se manca un pezzo.
        for (int d = -7; d <= 7; d++) {
            for (BlockPos pos : new BlockPos[]{home.offset(d, 0, -7), home.offset(d, 0, 7),
                    home.offset(-7, 0, d), home.offset(7, 0, d)}) {
                if (d == 0 && pos.getZ() == home.getZ() + 7) continue; // cancello
                if (chunkLoaded(level, pos) && level.getBlockState(pos).isAir()
                        && countItem(Items.OAK_PLANKS) >= 2) {
                    if (placeIfAir(level, pos, Blocks.OAK_FENCE.defaultBlockState())) {
                        consumeItem(Items.OAK_PLANKS, 2);
                        buildsDone++;
                        return;
                    }
                }
            }
        }
        // Nessun progetto sensato: prepara terreno intorno al campo.
        prepareLot(level, home, 3);
    }

    private void plantSomething(ServerLevel level) {
        if (!canModifyWorld(level) || home == null) return;
        BlockPos base = findFreeSpotNearHome(level, 14);
        if (base == null) return;
        prepareLot(level, base, 1);
        if (countItem(Items.OAK_SAPLING) > 0 && consumeItem(Items.OAK_SAPLING, 1)) {
            placeIfAir(level, base, Blocks.OAK_SAPLING.defaultBlockState());
            buildsDone++;
        } else if (countItem(Items.SWEET_BERRIES) > 0 && consumeItem(Items.SWEET_BERRIES, 1)) {
            placeIfAir(level, base, Blocks.SWEET_BERRY_BUSH.defaultBlockState());
            buildsDone++;
        }
    }

    private boolean placeIfAir(ServerLevel level, BlockPos pos, BlockState state) {
        if (!chunkLoaded(level, pos)) return false;
        if (!level.getBlockState(pos).isAir()) return false;
        return level.setBlock(pos, state, 3);
    }

    private void maybePlaceCampfire(ServerLevel level, BlockPos pos) {
        if (pos == null || !chunkLoaded(level, pos)) return;
        if (level.getBlockState(pos).is(BlockTags.CAMPFIRES)) return;
        if (level.getBlockState(pos).isAir() && countLogs() > 0) {
            placeIfAir(level, pos, Blocks.CAMPFIRE.defaultBlockState());
        }
    }

    private BlockPos findFreeSpotNearHome(ServerLevel level, int radius) {
        if (home == null) return null;
        for (int i = 0; i < 24; i++) {
            int dx = this.random.nextInt(radius * 2 + 1) - radius;
            int dz = this.random.nextInt(radius * 2 + 1) - radius;
            if (Math.abs(dx) < 3 && Math.abs(dz) < 3) continue;
            BlockPos pos = home.offset(dx, 0, dz);
            if (!chunkLoaded(level, pos)) continue;
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    pos.getX(), pos.getZ());
            pos = new BlockPos(pos.getX(), y, pos.getZ());
            BlockState ground = level.getBlockState(pos.below());
            if (level.getBlockState(pos).isAir()
                    && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT)
                    || ground.is(Blocks.PODZOL) || ground.is(Blocks.COARSE_DIRT)
                    || ground.is(Blocks.SAND) || ground.is(Blocks.GRAVEL)
                    || ground.is(Blocks.SNOW_BLOCK) || ground.is(Blocks.MOSS_BLOCK))) {
                return pos;
            }
        }
        return null;
    }

    // ================= Priorita', routine visibili, cassa, banco =================
    // Scala e isteresi in PRIORITA_NPC.md / PriorityScale: un'attivita'
    // in corso finisce, salvo priorita' strettamente superiore.

    /** Priorita' dell'attivita' corrente secondo la scala Alex. */
    private int currentPriority() {
        if (sleepingInBed) return PriorityScale.NIGHT;
        return switch (routinePhase) {
            case ROUTINE_BUILD -> PriorityScale.PROJECT;
            case ROUTINE_CHEST, ROUTINE_BENCH, ROUTINE_COOK -> PriorityScale.SUPPLY;
            default -> mineTarget != null || !campNeedKind.isEmpty()
                    ? PriorityScale.ROLE_WORK : PriorityScale.IDLE;
        };
    }

    /**
     * Interrompe la routine in corso solo se la scala lo permette
     * (candidato piu' urgente). Il checkpoint resta: fase cantiere e
     * letto sono persistiti, cassa/banco ripartono da soli.
     */
    private void interruptRoutine(ServerLevel level, long now, int candidatePriority) {
        if (routinePhase == ROUTINE_NONE) return;
        if (!PriorityScale.canInterrupt(currentPriority(), candidatePriority)) return;
        if (routinePhase == ROUTINE_CHEST && routineWorkUntilTick > 0
                && routineTarget != null && chunkLoaded(level, routineTarget)) {
            level.blockEvent(routineTarget, Blocks.CHEST, 1, 0); // chiudi il coperchio
            this.playSound(SoundEvents.CHEST_CLOSE, 0.7f, 1.0f);
        }
        if (routinePhase == ROUTINE_BUILD) {
            updateBuildMaterialsMissing();
            nextBuildSessionTick = now + 60; // ripresa appena il bisogno finisce
        }
        endRoutine();
    }

    private void endRoutine() {
        if (routineTarget != null && home != null) {
            if (routinePhase == ROUTINE_CHEST) board().release(
                    ReservationBoard.ResourceKey.chest(routineTarget.getX(),
                            routineTarget.getY(), routineTarget.getZ()), getUUID());
            else if (routinePhase == ROUTINE_BENCH) board().release(
                    ReservationBoard.ResourceKey.bench(routineTarget.getX(),
                            routineTarget.getY(), routineTarget.getZ()), getUUID());
        }
        routinePhase = ROUTINE_NONE;
        routineTarget = null;
        routineStandPos = null;
        routineWorkUntilTick = 0;
        routineQuota = 0;
        routineBestDist = Double.MAX_VALUE;
        routineLastProgressTick = 0;
        routineDoorPhase = ChestRoutineRules.DOOR_NONE;
        routineDoorPos = null;
        routineApproachPos = null;
        routineCorridorPos = null;
    }

    private boolean startRoutine(ServerLevel level, int phase, BlockPos target,
                                 long now, int timeoutTicks) {
        if (target == null || !chunkLoaded(level, target)) return false;
        routinePhase = phase;
        routineTarget = target.immutable();
        routineStandPos = findStandPos(level, target);
        routineUntilTick = now + timeoutTicks;
        routineWorkUntilTick = 0;
        return true;
    }

    /** Cassa comune del campo: layout noto (0,-5) dentro la capanna,
     *  altrimenti scansione vicina. Mai casse lontane/estranee. */
    private BlockPos findCampChest(ServerLevel level) {
        if (home == null) return null;
        if (cachedChestPos != null && chunkLoaded(level, cachedChestPos)
                && level.getBlockEntity(cachedChestPos)
                        instanceof net.minecraft.world.level.block.entity.ChestBlockEntity) {
            return cachedChestPos;
        }
        cachedChestPos = null;
        long now = level.getGameTime();
        if (now < nextChestScanTick) return null;
        nextChestScanTick = now + 600;
        // Deposito noto (proprio o dai compagni) prima di layout/scansione.
        SpatialMemory.Place knownChest = bestKnownPlace(level,
                SpatialMemory.PlaceKind.STORAGE, SpatialMemory.DETAIL_CHEST, 48);
        if (knownChest != null) {
            BlockPos knownPos = new BlockPos(knownChest.x(), knownChest.y(), knownChest.z());
            if (chunkLoaded(level, knownPos)
                    && level.getBlockEntity(knownPos)
                            instanceof net.minecraft.world.level.block.entity.ChestBlockEntity) {
                cachedChestPos = knownPos.immutable();
                rememberSpatial(level, SpatialMemory.PlaceKind.STORAGE, cachedChestPos,
                        findStandPos(level, cachedChestPos),
                        SpatialMemory.DETAIL_CHEST, 0.0, true);
                return cachedChestPos;
            }
            if (chunkLoaded(level, knownPos)) {
                invalidateSpatialPlace(level, SpatialMemory.PlaceKind.STORAGE,
                        knownPos, SpatialMemory.DETAIL_CHEST);
            }
        }
        BlockPos layout = home.offset(0, 0, -5);
        if (chunkLoaded(level, layout) && level.getBlockEntity(layout)
                instanceof net.minecraft.world.level.block.entity.ChestBlockEntity) {
            cachedChestPos = layout.immutable();
            rememberSpatial(level, SpatialMemory.PlaceKind.STORAGE, cachedChestPos,
                    findStandPos(level, cachedChestPos),
                    SpatialMemory.DETAIL_CHEST, 0.0, true);
            return cachedChestPos;
        }
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
            for (int dy = -2; dy <= 3; dy++) {
                BlockPos pos = home.offset(dx, dy, dz);
                if (!chunkLoaded(level, pos)) continue;
                if (level.getBlockEntity(pos)
                        instanceof net.minecraft.world.level.block.entity.ChestBlockEntity) {
                    double d = pos.distSqr(home);
                    if (d < bestD) { bestD = d; best = pos; }
                }
            }
        }
        if (best != null) cachedChestPos = best.immutable();
        if (cachedChestPos != null) {
            rememberSpatial(level, SpatialMemory.PlaceKind.STORAGE, cachedChestPos,
                    findStandPos(level, cachedChestPos),
                    SpatialMemory.DETAIL_CHEST, 0.0, true);
        }
        return cachedChestPos;
    }

    /** Banco da lavoro del campo: layout noto (3,2), altrimenti scansione. */
    private BlockPos findCampBench(ServerLevel level) {
        if (home == null) return null;
        if (cachedBenchPos != null && chunkLoaded(level, cachedBenchPos)
                && level.getBlockState(cachedBenchPos).is(Blocks.CRAFTING_TABLE)) {
            return cachedBenchPos;
        }
        cachedBenchPos = null;
        long now = level.getGameTime();
        if (now < nextBenchScanTick) return null;
        nextBenchScanTick = now + 600;
        SpatialMemory.Place knownBench = bestKnownPlace(level,
                SpatialMemory.PlaceKind.WORK, SpatialMemory.DETAIL_BENCH, 48);
        if (knownBench != null) {
            BlockPos knownPos = new BlockPos(knownBench.x(), knownBench.y(), knownBench.z());
            if (chunkLoaded(level, knownPos)
                    && level.getBlockState(knownPos).is(Blocks.CRAFTING_TABLE)) {
                cachedBenchPos = knownPos.immutable();
                rememberSpatial(level, SpatialMemory.PlaceKind.WORK, cachedBenchPos,
                        findStandPos(level, cachedBenchPos),
                        SpatialMemory.DETAIL_BENCH, 0.0, true);
                return cachedBenchPos;
            }
            if (chunkLoaded(level, knownPos)) {
                invalidateSpatialPlace(level, SpatialMemory.PlaceKind.WORK,
                        knownPos, SpatialMemory.DETAIL_BENCH);
            }
        }
        BlockPos layout = home.offset(3, 0, 2);
        if (chunkLoaded(level, layout)
                && level.getBlockState(layout).is(Blocks.CRAFTING_TABLE)) {
            cachedBenchPos = layout.immutable();
            return cachedBenchPos;
        }
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
            for (int dy = -2; dy <= 3; dy++) {
                BlockPos pos = home.offset(dx, dy, dz);
                if (!chunkLoaded(level, pos)) continue;
                if (level.getBlockState(pos).is(Blocks.CRAFTING_TABLE)) {
                    double d = pos.distSqr(home);
                    if (d < bestD) { bestD = d; best = pos; }
                }
            }
        }
        if (best != null) cachedBenchPos = best.immutable();
        if (cachedBenchPos != null) {
            rememberSpatial(level, SpatialMemory.PlaceKind.WORK, cachedBenchPos,
                    findStandPos(level, cachedBenchPos),
                    SpatialMemory.DETAIL_BENCH, 0.0, true);
        }
        return cachedBenchPos;
    }

    private boolean startChestRoutine(ServerLevel level, long now) {
        BlockPos chest = findCampChest(level);
        if (chest == null) return false;
        var claim = board().claim(ReservationBoard.ResourceKey.chest(
                chest.getX(), chest.getY(), chest.getZ()), getUUID(), now);
        // Solo GRANTED/RENEWED: ogni DENIED_* (piena, limite owner,
        // invalida) significa niente slot, la routine non parte.
        if (claim != ReservationBoard.ClaimResult.GRANTED
                && claim != ReservationBoard.ClaimResult.RENEWED) return false;
        if (!startRoutine(level, ROUTINE_CHEST, chest, now, 2400)) {
            // Prenotazione presa ma routine non partita: libera subito,
            // mai slot fantasma fino a scadenza lease.
            board().release(ReservationBoard.ResourceKey.chest(
                    chest.getX(), chest.getY(), chest.getZ()), getUUID());
            return false;
        }
        routineBestDist = Math.sqrt(this.distanceToSqr(chest.getX() + 0.5,
                chest.getY() + 0.5, chest.getZ() + 0.5));
        routineLastProgressTick = now;
        return true;
    }

    private boolean startBenchRoutine(ServerLevel level, long now) {
        BlockPos bench = findCampBench(level);
        if (bench == null) return false;
        var claim = board().claim(ReservationBoard.ResourceKey.bench(
                bench.getX(), bench.getY(), bench.getZ()), getUUID(), now);
        if (claim != ReservationBoard.ClaimResult.GRANTED
                && claim != ReservationBoard.ClaimResult.RENEWED) return false;
        if (!startRoutine(level, ROUTINE_BENCH, bench, now, 2400)) {
            board().release(ReservationBoard.ResourceKey.bench(
                    bench.getX(), bench.getY(), bench.getZ()), getUUID());
            return false;
        }
        return true;
    }

    /**
     * Nuove routine per priorita': ritiro necessario (materiali per
     * progetto/lavoro) -> progetto cantiere (6) -> banco (8) ->
     * deposito surplus (8). Da fermi soltanto: isteresi, mai
     * interrompere mining o un'altra routine per queste.
     */
    private boolean maybeStartRoutine(ServerLevel level, long now) {
        if (routinePhase != ROUTINE_NONE || mineTarget != null) return false;
        if (family.stage().isMinor()) return false;
        // Cantiere prima del ritiro cassa: con le assi alla soglia il
        // costruttore costruisce, non viene dirottato in cassa (#177).
        if (BuildRules.canStartBuild(job, countItem(Items.OAK_PLANKS),
                buildLot != null, housesBuilt, effectiveHouseCap(),
                now, nextBuildSessionTick)) {
            if (buildLot != null) return startBuildRoutine(level, now);
            if (chooseBuildLot(level)) return startBuildRoutine(level, now);
            // Lotto non trovato adesso: si riprova al prossimo think,
            // intanto banco/ritiro possono comunque partire sotto.
        }
        // Ritiro: il costruttore senza assi va in cassa prima di minare.
        if (now >= chestCooldownTick && needsChestWithdraw(level)
                && startChestRoutine(level, now)) return true;
        // Banco: craft visibile quando ha materiali veri.
        if (now >= benchCooldownTick && needsBenchCraft()
                && startBenchRoutine(level, now)) return true;
        // Deposito surplus: inventario pieno o scorte grosse.
        if (now >= chestCooldownTick && hasChestSurplus() && surplusIsBig()
                && startChestRoutine(level, now)) return true;
        return false;
    }

    /** Esegue la routine in corso: viaggio vero, lavoro sul posto, fine. */
    private void tickRoutine(ServerLevel level, long now, boolean far) {
        if (routinePhase == ROUTINE_NONE) return;
        if (now > routineUntilTick) { // incastro: libera, riprovera' dopo
            failSpatialJourney(level);
            if (routinePhase == ROUTINE_CHEST) chestCooldownTick = now + 600;
            if (routinePhase == ROUTINE_BENCH) benchCooldownTick = now + 600;
            if (routinePhase == ROUTINE_BUILD) nextBuildSessionTick = now + 300;
            endRoutine();
            return;
        }
        switch (routinePhase) {
            case ROUTINE_CHEST -> tickChestRoutine(level, now, far);
            case ROUTINE_BENCH -> tickBenchRoutine(level, now, far);
            case ROUTINE_BUILD -> tickBuildRoutine(level, now, far);
            case ROUTINE_COOK -> tickCookRoutine(level, now, far);
            default -> endRoutine();
        }
    }

    /** Vai alla cassa, apri il coperchio (blockEvent+suono vanilla),
     *  deposita/ritira davvero, chiudi. Stand e cooldown anti ping-pong. */
    private void tickChestRoutine(ServerLevel level, long now, boolean far) {
        BlockPos chestPos = routineTarget;
        if (chestPos == null || !chunkLoaded(level, chestPos)
                || !(level.getBlockEntity(chestPos)
                        instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest)) {
            chestCooldownTick = now + 600;
            endRoutine();
            return;
        }
        double distSqr = this.distanceToSqr(chestPos.getX() + 0.5,
                chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
        // Cassa di layout: dentro il raggio ma ancora fuori dalla
        // capanna (mezzo passo oltre la porta chiusa = ~2.5) NON e'
        // arrivo: si passa dalla tappa porta, mai trasferimento
        // attraverso porta/muro. Spinto fuori raggio durante il
        // lavoro: si ricomincia il viaggio, niente trasferimento
        // incondizionato allo scadere del timer.
        boolean hutChestOutside = home != null
                && ChestRoutineRules.isHutLayoutChest(
                        chestPos.getX() - home.getX(),
                        chestPos.getZ() - home.getZ())
                && Math.abs(chestPos.getY() - home.getY()) <= 2
                && !(Math.abs(this.blockPosition().getY() - chestPos.getY()) <= 1
                        && ChestRoutineRules.insideHutInterior(
                                this.blockPosition().getX() - home.getX(),
                                this.blockPosition().getZ() - home.getZ()));
        if (distSqr > ChestRoutineRules.CHEST_REACH
                        * ChestRoutineRules.CHEST_REACH
                || (routineWorkUntilTick == 0 && hutChestOutside)) {
            routineWorkUntilTick = 0;
            travelToChest(level, now, chestPos, Math.sqrt(distSqr));
            return;
        }
        stopNavigation();
        faceToward(chestPos.getX() + 0.5, chestPos.getZ() + 0.5);
        lookAtPoint(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
        if (routineWorkUntilTick == 0) {
            level.blockEvent(chestPos, Blocks.CHEST, 1, 1); // coperchio aperto
            this.playSound(SoundEvents.CHEST_OPEN, 0.8f, 1.0f);
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_WORK, 50);
            routineWorkUntilTick = now + (far ? 15 : 45);
            return;
        }
        if (now < routineWorkUntilTick) {
            setAnimAction(ANIM_WORK, 30);
            return;
        }
        int deposited = doChestTransfers(level, chest);
        // Giorno serale segnato solo ora, a deposito reale avvenuto:
        // un fallimento (o deposito 0) resta riprovabile la stessa sera.
        lastEveningDepositDay = ChestRoutineRules.eveningDayAfterTransfer(
                lastEveningDepositDay, level.getDayTime() / 24000L,
                level.getDayTime() % 24000L, deposited);
        level.blockEvent(chestPos, Blocks.CHEST, 1, 0); // coperchio chiuso
        this.playSound(SoundEvents.CHEST_CLOSE, 0.8f, 1.0f);
        chestCooldownTick = now + 900 + this.random.nextInt(600);
        endRoutine();
    }

    /**
     * Viaggio verso la cassa con tappa porta e fail-fast (fix deposito
     * #176). Cassa di layout dentro la capanna: sosta fuori porta,
     * apertura esplicita, corridoio centrale, poi stand cassa — come
     * la rotta cancello, senza allargare il raggio attraverso il muro.
     * Senza progresso da ~300 tick a navigazione finita e fuori
     * raggio: routine chiusa, prenotazione liberata nella stessa sera
     * (un compagno puo' tentare), pausa breve solo per chi ha fallito.
     */
    private void travelToChest(ServerLevel level, long now, BlockPos chestPos,
                               double distToChest) {
        if (ChestRoutineRules.isProgress(routineBestDist, distToChest)) {
            routineBestDist = distToChest;
            routineLastProgressTick = now;
        }
        if (routineDoorPhase == ChestRoutineRules.DOOR_NONE) {
            resolveChestDoorRoute(level, chestPos);
        }
        if (routineDoorPhase != ChestRoutineRules.DOOR_DONE
                && routineCorridorPos != null) {
            boolean inside = home != null
                    && Math.abs(this.blockPosition().getY() - chestPos.getY()) <= 1
                    && ChestRoutineRules.insideHutInterior(
                            this.blockPosition().getX() - home.getX(),
                            this.blockPosition().getZ() - home.getZ());
            double distApproach = routineApproachPos == null ? Double.MAX_VALUE
                    : Math.sqrt(this.distanceToSqr(routineApproachPos.getX() + 0.5,
                            routineApproachPos.getY(), routineApproachPos.getZ() + 0.5));
            double distCorridor = Math.sqrt(this.distanceToSqr(
                    routineCorridorPos.getX() + 0.5, routineCorridorPos.getY(),
                    routineCorridorPos.getZ() + 0.5));
            double doorDistSqr = routineDoorPos == null ? Double.MAX_VALUE
                    : this.blockPosition().distSqr(routineDoorPos);
            int next = ChestRoutineRules.doorPhaseAfter(routineDoorPhase,
                    distApproach, doorDistSqr, distCorridor, inside);
            if (next != routineDoorPhase) {
                routineDoorPhase = next;
                // Cambio fase = progresso: il fail-fast riparte da qui.
                routineBestDist = distToChest;
                routineLastProgressTick = now;
            }
            if (routineDoorPhase == ChestRoutineRules.DOOR_TO_APPROACH
                    && routineApproachPos != null) {
                if (failChestRoutineIfStuck(level, now, chestPos, distToChest)) return;
                navigateTo(routineApproachPos.getX() + 0.5, routineApproachPos.getY(),
                        routineApproachPos.getZ() + 0.5, 0.82, false);
                return;
            }
            if (routineDoorPhase == ChestRoutineRules.DOOR_THROUGH) {
                // Apertura esplicita come al cancello: il solo
                // canOpenDoors pianifica ma non apre (causa #176).
                setDoorOpen(level, routineDoorPos, true);
                if (failChestRoutineIfStuck(level, now, chestPos, distToChest)) return;
                navigateTo(routineCorridorPos.getX() + 0.5, routineCorridorPos.getY(),
                        routineCorridorPos.getZ() + 0.5, 0.85, false);
                return;
            }
        }
        if (failChestRoutineIfStuck(level, now, chestPos, distToChest)) return;
        if (routineStandPos == null) {
            // Nessuna cella stand valida (corridoio occupato/spostato):
            // fallisci e libera lo slot, mai navigare dentro il
            // blocco solido cassa ne' trasferire a raggio.
            failSpatialJourney(level);
            chestCooldownTick = now + ChestRoutineRules.FAIL_COOLDOWN_TICKS;
            endRoutine();
            return;
        }
        navigateTo(routineStandPos.getX() + 0.5, routineStandPos.getY(),
                routineStandPos.getZ() + 0.5, 0.82, false);
    }

    /** Fail-fast senza progresso: libera la prenotazione (endRoutine). */
    private boolean failChestRoutineIfStuck(ServerLevel level, long now,
                                            BlockPos chestPos, double distToChest) {
        // Non arrivato = fuori raggio, oppure dentro il raggio ma
        // ancora fuori dalla capanna (porta chiusa a ~2.5 blocchi).
        boolean hutOutside = home != null
                && ChestRoutineRules.isHutLayoutChest(
                        chestPos.getX() - home.getX(),
                        chestPos.getZ() - home.getZ())
                && Math.abs(chestPos.getY() - home.getY()) <= 2
                && !(Math.abs(this.blockPosition().getY() - chestPos.getY()) <= 1
                        && ChestRoutineRules.insideHutInterior(
                                this.blockPosition().getX() - home.getX(),
                                this.blockPosition().getZ() - home.getZ()));
        if (!ChestRoutineRules.shouldFailFast(now, routineLastProgressTick,
                this.getNavigation().isDone(), distToChest,
                distToChest > ChestRoutineRules.CHEST_REACH || hutOutside)) return false;
        failSpatialJourney(level);
        chestCooldownTick = now + ChestRoutineRules.FAIL_COOLDOWN_TICKS;
        endRoutine(); // rilascia lo slot cassa: un compagno puo' tentare
        return true;
    }

    /**
     * Tappa porta solo per la cassa di layout capanna con porta e
     * corridoio veri e calpestabili; altrimenti DOOR_DONE (viaggio
     * diretto come prima, col solo fail-fast a proteggere lo slot).
     */
    private void resolveChestDoorRoute(ServerLevel level, BlockPos chestPos) {
        routineDoorPhase = ChestRoutineRules.DOOR_DONE;
        if (home == null || !ChestRoutineRules.isHutLayoutChest(
                chestPos.getX() - home.getX(), chestPos.getZ() - home.getZ())
                || Math.abs(chestPos.getY() - home.getY()) > 2) return;
        int y = chestPos.getY();
        BlockPos door = new BlockPos(home.getX() + ChestRoutineRules.HUT_DOOR_DX,
                y, home.getZ() + ChestRoutineRules.HUT_DOOR_DZ);
        BlockPos corridor = new BlockPos(
                home.getX() + ChestRoutineRules.HUT_CORRIDOR_DX, y,
                home.getZ() + ChestRoutineRules.HUT_CORRIDOR_DZ);
        if (!chunkLoaded(level, door) || !chunkLoaded(level, corridor)
                || !(level.getBlockState(door).getBlock() instanceof DoorBlock)
                || level.getBlockState(door).getValue(DoorBlock.HALF)
                        != net.minecraft.world.level.block.state.properties
                                .DoubleBlockHalf.LOWER
                || !standableCell(level, corridor)) return;
        BlockPos approach = null;
        for (int[] cand : new int[][]{
                {ChestRoutineRules.HUT_APPROACH_DX, ChestRoutineRules.HUT_APPROACH_DZ},
                {-1, ChestRoutineRules.HUT_APPROACH_DZ},
                {1, ChestRoutineRules.HUT_APPROACH_DZ},
                {ChestRoutineRules.HUT_APPROACH_DX, -1}}) {
            BlockPos pos = new BlockPos(home.getX() + cand[0], y, home.getZ() + cand[1]);
            if (standableCell(level, pos)) { approach = pos; break; }
        }
        if (approach == null) return;
        routineDoorPos = door.immutable();
        routineCorridorPos = corridor.immutable();
        routineApproachPos = approach.immutable();
        routineDoorPhase = ChestRoutineRules.DOOR_NONE; // valuta la fase adesso
    }

    /** Vai al banco, lavora visibile, prodotto in mano/equipaggiato. */
    private void tickBenchRoutine(ServerLevel level, long now, boolean far) {
        BlockPos benchPos = routineTarget;
        if (benchPos == null || !chunkLoaded(level, benchPos)
                || !level.getBlockState(benchPos).is(Blocks.CRAFTING_TABLE)) {
            benchCooldownTick = now + 600;
            endRoutine();
            return;
        }
        double distSqr = this.distanceToSqr(benchPos.getX() + 0.5,
                benchPos.getY() + 0.5, benchPos.getZ() + 0.5);
        if (routineWorkUntilTick == 0 && distSqr > 2.8 * 2.8) {
            BlockPos stand = routineStandPos != null ? routineStandPos : benchPos;
            navigateTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.82, false);
            return;
        }
        stopNavigation();
        faceToward(benchPos.getX() + 0.5, benchPos.getZ() + 0.5);
        lookAtPoint(benchPos.getX() + 0.5, benchPos.getY() + 0.8, benchPos.getZ() + 0.5);
        if (routineWorkUntilTick == 0) {
            routineWorkUntilTick = now + (far ? 20 : 70);
        }
        if (now < routineWorkUntilTick) {
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_WORK, 30);
            if (now % 20 < 10) this.playSound(SoundEvents.WOOD_HIT, 0.5f, 1.1f);
            return;
        }
        int crafted = doBenchCraft(level);
        metrics.itemsCrafted += Math.max(0, crafted);
        benchCooldownTick = now + (crafted > 0 ? 400 : 1200) + this.random.nextInt(400);
        endRoutine();
    }

    // --- Cassa comune: regole di stock, deposito/ritiro veri ---

    private record StockRule(Item item, int amount) {}

    private int chestCount(net.minecraft.world.level.block.entity.ChestBlockEntity chest,
                           Item item) {
        int total = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            ItemStack stack = chest.getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    /** Cosa ritirerebbe adesso dalla cassa (bisogno vero, non accumulo). */
    private List<StockRule> chestWithdrawWants(
            net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
        List<StockRule> wants = new ArrayList<>();
        int planks = countItem(Items.OAK_PLANKS);
        int plankTarget = "costruttore".equals(job) ? 32 : 16;
        if ((planks < 8 || (buildLot != null && planks < 16))
                && chestCount(chest, Items.OAK_PLANKS) > 0) {
            wants.add(new StockRule(Items.OAK_PLANKS, plankTarget - planks));
        }
        if (countItem(Items.BREAD) < 2 && foodLevel < 16
                && chestCount(chest, Items.BREAD) > 0) {
            wants.add(new StockRule(Items.BREAD, 4 - countItem(Items.BREAD)));
        }
        if (foodLevel < 12 && countReadyFood() == 0
                && chestCount(chest, Items.COOKED_BEEF) > 0) {
            wants.add(new StockRule(Items.COOKED_BEEF, 2));
        }
        if (countLogs() < 2 && planks < 16 && chestCount(chest, Items.OAK_LOG) > 0) {
            wants.add(new StockRule(Items.OAK_LOG, 6));
        }
        if (countItem(Items.COBBLESTONE) < 3
                && chestCount(chest, Items.COBBLESTONE) > 0) {
            wants.add(new StockRule(Items.COBBLESTONE, 9));
        }
        if (countItem(Items.COAL) < 1 && countItem(Items.RAW_IRON) > 0
                && chestCount(chest, Items.COAL) > 0) {
            wants.add(new StockRule(Items.COAL, 4));
        }
        if (countItem(Items.IRON_INGOT) < 3
                && chestCount(chest, Items.IRON_INGOT) > 0) {
            wants.add(new StockRule(Items.IRON_INGOT, 3 - countItem(Items.IRON_INGOT)));
        }
        if (countItem(Items.STICK) < 2 && chestCount(chest, Items.STICK) > 0) {
            wants.add(new StockRule(Items.STICK, 6));
        }
        if (bedPos == null && countItem(Items.WHITE_BED) == 0
                && chestCount(chest, Items.WHITE_BED) > 0) {
            wants.add(new StockRule(Items.WHITE_BED, 1));
        } else if (bedPos == null && countItem(Items.WHITE_WOOL) < 3
                && chestCount(chest, Items.WHITE_WOOL) > 0) {
            wants.add(new StockRule(Items.WHITE_WOOL, 3 - countItem(Items.WHITE_WOOL)));
        }
        return wants;
    }

    private boolean needsChestWithdraw(ServerLevel level) {
        if (home == null || this.blockPosition().distSqr(home) > 40 * 40) return false;
        BlockPos chestPos = findCampChest(level);
        if (chestPos == null) return false;
        return level.getBlockEntity(chestPos)
                instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest
                && !chestWithdrawWants(chest).isEmpty();
    }

    /** Surplus da depositare oltre la scorta personale del mestiere. */
    private List<StockRule> chestDepositSurplus() {
        List<StockRule> surplus = new ArrayList<>();
        int plankKeep = "costruttore".equals(job) ? (buildLot != null ? 16 : 12) : 8;
        addSurplus(surplus, Items.OAK_PLANKS, plankKeep);
        addSurplus(surplus, Items.COBBLESTONE, 8);
        addSurplus(surplus, Items.COAL, 4);
        addSurplus(surplus, Items.RAW_IRON, 4);
        addSurplus(surplus, Items.IRON_INGOT, 4);
        addSurplus(surplus, Items.STICK, 8);
        addSurplus(surplus, Items.BREAD, 4);
        addSurplus(surplus, Items.DIRT, campNeedKind.isEmpty() ? 16 : 0);
        addSurplus(surplus, Items.OAK_SAPLING, 4);
        addSurplus(surplus, Items.SWEET_BERRIES, 4);
        addSurplus(surplus, Items.GLASS_PANE, 4);
        addSurplus(surplus, Items.HAY_BLOCK, 1);
        addSurplus(surplus, Items.TORCH, 2);
        addSurplus(surplus, Items.WHITE_WOOL, 3);
        addSurplus(surplus, Items.COOKED_BEEF, 4);
        addSurplus(surplus, Items.COOKED_PORKCHOP, 4);
        addSurplus(surplus, Items.COOKED_CHICKEN, 4);
        addSurplus(surplus, Items.COOKED_MUTTON, 4);
        addSurplus(surplus, Items.BAKED_POTATO, 4);
        addSurplus(surplus, Items.WHEAT, 6);
        addSurplus(surplus, Items.CARROT, 4);
        addSurplus(surplus, Items.POTATO, 4);
        addSurplus(surplus, Items.EGG, 4);
        addSurplus(surplus, Items.MILK_BUCKET, 0);
        int logSurplus = countLogs() - 4;
        if (logSurplus > 0) {
            Item[] logs = {Items.OAK_LOG, Items.BIRCH_LOG, Items.SPRUCE_LOG,
                    Items.JUNGLE_LOG, Items.ACACIA_LOG, Items.DARK_OAK_LOG};
            for (Item log : logs) {
                int take = Math.min(logSurplus, countItem(log));
                if (take > 0) surplus.add(new StockRule(log, take));
                logSurplus -= take;
                if (logSurplus <= 0) break;
            }
        }
        // Bisogno campo: chi ha raccolto deposita quasi tutto in cassa.
        if (!campNeedKind.isEmpty()) {
            Item needItem = campNeedDepositItem();
            if (needItem != null) {
                int carried = countItem(needItem);
                int keep = needItem == Items.BREAD ? 2 : 0;
                if (carried > keep) {
                    surplus.removeIf(rule -> rule.item() == needItem);
                    surplus.add(new StockRule(needItem, carried - keep));
                }
            }
        }
        return surplus;
    }

    private void addSurplus(List<StockRule> surplus, Item item, int keep) {
        int excess = countItem(item) - keep;
        if (excess > 0) surplus.add(new StockRule(item, excess));
    }

    private boolean hasChestSurplus() {
        return !chestDepositSurplus().isEmpty();
    }

    private boolean surplusIsBig() {
        return countItem(Items.OAK_PLANKS) >= 24 || countLogs() >= 8
                || countItem(Items.COBBLESTONE) >= 16 || countItem(Items.BREAD) >= 6
                || countItem(Items.COAL) >= 6 || countItem(Items.RAW_IRON) >= 4
                || !campNeedKind.isEmpty() && campNeedCarryingEnough();
    }

    /** Trasferimento vero inventario->cassa, stack reali, niente perdite. */
    private int depositToChest(net.minecraft.world.level.block.entity.ChestBlockEntity chest,
                               Item item, int amount) {
        int moved = 0;
        for (int i = 0; i < inventory.getContainerSize() && moved < amount; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.is(item)) continue;
            int take = Math.min(amount - moved, stack.getCount());
            ItemStack part = stack.split(take);
            ItemStack leftover = insertIntoContainer(chest, part);
            moved += take - leftover.getCount();
            if (!leftover.isEmpty()) {
                inventory.addItem(leftover);
                break;
            }
        }
        if (moved > 0) chest.setChanged();
        return moved;
    }

    /** Trasferimento vero cassa->inventario, resto resta in cassa. */
    private int withdrawFromChest(net.minecraft.world.level.block.entity.ChestBlockEntity chest,
                                  Item item, int amount) {
        int moved = 0;
        for (int i = 0; i < chest.getContainerSize() && moved < amount; i++) {
            ItemStack stack = chest.getItem(i);
            if (!stack.is(item)) continue;
            int take = Math.min(amount - moved, stack.getCount());
            ItemStack taken = chest.removeItem(i, take);
            ItemStack leftover = inventory.addItem(taken);
            moved += take - leftover.getCount();
            if (!leftover.isEmpty()) {
                insertIntoContainer(chest, leftover);
                break;
            }
        }
        if (moved > 0) chest.setChanged();
        return moved;
    }

    private ItemStack insertIntoContainer(
            net.minecraft.world.level.block.entity.ChestBlockEntity chest, ItemStack stack) {
        ItemStack remaining = stack;
        for (int i = 0; i < chest.getContainerSize() && !remaining.isEmpty(); i++) {
            ItemStack slot = chest.getItem(i);
            if (slot.isEmpty()) {
                chest.setItem(i, remaining);
                remaining = ItemStack.EMPTY;
            } else if (ItemStack.isSameItemSameComponents(slot, remaining)
                    && slot.getCount() < slot.getMaxStackSize()) {
                int move = Math.min(remaining.getCount(),
                        slot.getMaxStackSize() - slot.getCount());
                slot.grow(move);
                remaining.shrink(move);
            }
        }
        return remaining;
    }

    /** Alla cassa aperta: prima ritira il necessario, poi deposita il
     *  surplus. Ritorna quanti item sono stati depositati davvero. */
    private int doChestTransfers(ServerLevel level,
                                  net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
        int moved = 0;
        int deposited = 0;
        for (StockRule want : chestWithdrawWants(chest)) {
            int w = withdrawFromChest(chest, want.item(), want.amount());
            metrics.itemsWithdrawn += w; moved += w;
        }
        for (StockRule surplus : chestDepositSurplus()) {
            int d = depositToChest(chest, surplus.item(), surplus.amount());
            metrics.itemsDeposited += d; moved += d; deposited += d;
        }
        if (moved > 0) {
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_WORK, 36);
            brain.recordOutcome("store", "chest", true, 0.4);
            if (routineTarget != null) {
                rememberSpatial(level, SpatialMemory.PlaceKind.STORAGE, routineTarget,
                        routineStandPos, SpatialMemory.DETAIL_CHEST, moved, true);
            }
        }
        return deposited;
    }

    // --- Banco da lavoro: craft visibile, batch, upgrade equipaggiati ---

    private int benchPlankGoal() {
        return switch (job == null ? "" : job) {
            case "costruttore" -> 32;
            case "raccoglitore", "mercante" -> 16;
            default -> 16;
        };
    }

    private boolean toolUpgradeCraftable() {
        int pickTier = ownedToolTier(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE);
        int axeTier = ownedToolTier(Items.WOODEN_AXE, Items.STONE_AXE, Items.IRON_AXE);
        if (countItem(Items.STICK) < 2) return false;
        if (countItem(Items.IRON_INGOT) >= 3 && (pickTier < 3 || axeTier < 3)) return true;
        if (countItem(Items.COBBLESTONE) >= 3 && (pickTier < 2 || axeTier < 2)) return true;
        return countItem(Items.OAK_PLANKS) >= 3 && (pickTier < 1 || axeTier < 1);
    }

    private boolean needsBenchCraft() {
        if (countLogs() >= 1 && countItem(Items.OAK_PLANKS) < benchPlankGoal()) return true;
        if (countItem(Items.STICK) < 2 && countItem(Items.OAK_PLANKS) >= 2) return true;
        if (toolUpgradeCraftable()) return true;
        if (bedPos == null && countItem(Items.WHITE_BED) == 0
                && countItem(Items.WHITE_WOOL) >= 3 && countItem(Items.OAK_PLANKS) >= 3) return true;
        if ("lana".equals(campNeedKind) && countItem(Items.SHEARS) == 0
                && countItem(Items.IRON_INGOT) >= 2) return true;
        if (countItem(Items.SHIELD) == 0
                && !this.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD)
                && countItem(Items.OAK_PLANKS) >= 6 && countItem(Items.IRON_INGOT) >= 1) return true;
        if (countItem(Items.WHEAT) >= 3 && countItem(Items.BREAD) < 4) return true;
        if (countItem(Items.BUCKET) == 0 && countItem(Items.MILK_BUCKET) == 0
                && countItem(Items.IRON_INGOT) >= 3) return true;
        return countItem(Items.TORCH) < 2 && countItem(Items.COAL) >= 1
                && countItem(Items.STICK) >= 1;
    }

    /**
     * Craft vero al banco: batch fino a 4 tronchi -> assi, bastoni,
     * utensili con upgrade equipaggiato visibile, scudo, torce, letto,
     * cesoie per la lana. Ritorna quante cose ha craftato.
     */
    private int doBenchCraft(ServerLevel level) {
        int crafted = 0;
        Item[] toolsBefore = {Items.IRON_PICKAXE, Items.IRON_AXE, Items.IRON_SWORD,
                Items.STONE_PICKAXE, Items.STONE_AXE, Items.STONE_SWORD,
                Items.WOODEN_PICKAXE, Items.WOODEN_AXE, Items.WOODEN_SWORD};
        int[] ownedBefore = new int[toolsBefore.length];
        for (int i = 0; i < toolsBefore.length; i++) {
            ownedBefore[i] = countItem(toolsBefore[i])
                    + (this.getMainHandItem().is(toolsBefore[i]) ? 1 : 0);
        }
        // Batch assi: fino a 4 tronchi in una sessione al banco.
        int planks = countItem(Items.OAK_PLANKS);
        if (planks < benchPlankGoal() && countLogs() > 0
                && hasInventorySpaceFor(Items.OAK_PLANKS, 4)) {
            int logsToConvert = Math.min(4, Math.min(countLogs(),
                    (benchPlankGoal() - planks + 3) / 4));
            if (logsToConvert > 0 && consumeAnyLog(logsToConvert)) {
                addOrDrop(new ItemStack(Items.OAK_PLANKS, logsToConvert * 4));
                crafted++;
            }
        }
        if (countItem(Items.STICK) < 4 && hasInventorySpaceFor(Items.STICK, 4)
                && BuildRules.canSpendPlanks(job, countItem(Items.OAK_PLANKS), 2,
                        buildLot != null, housesBuilt, effectiveHouseCap())
                && consumeItem(Items.OAK_PLANKS, 2)) {
            addOrDrop(new ItemStack(Items.STICK, 4));
            crafted++;
        }
        craftToolIfMissing(Items.IRON_PICKAXE, Items.IRON_INGOT, 3);
        craftToolIfMissing(Items.IRON_AXE, Items.IRON_INGOT, 3);
        craftToolIfMissing(Items.IRON_SWORD, Items.IRON_INGOT, 2);
        craftToolIfMissing(Items.STONE_PICKAXE, Items.COBBLESTONE, 3);
        craftToolIfMissing(Items.STONE_AXE, Items.COBBLESTONE, 3);
        craftToolIfMissing(Items.STONE_SWORD, Items.COBBLESTONE, 2);
        craftToolIfMissing(Items.WOODEN_PICKAXE, Items.OAK_PLANKS, 3);
        craftToolIfMissing(Items.WOODEN_AXE, Items.OAK_PLANKS, 3);
        craftToolIfMissing(Items.WOODEN_SWORD, Items.OAK_PLANKS, 2);
        craftToolIfMissing(Items.WOODEN_SHOVEL, Items.OAK_PLANKS, 1);
        // Armatura craftata/indossata al banco (visibile).
        equipArmor(EquipmentSlot.HEAD, Items.IRON_HELMET, Items.LEATHER_HELMET, Items.IRON_INGOT, 5, Items.LEATHER, 5);
        equipArmor(EquipmentSlot.CHEST, Items.IRON_CHESTPLATE, Items.LEATHER_CHESTPLATE, Items.IRON_INGOT, 8, Items.LEATHER, 8);
        equipArmor(EquipmentSlot.LEGS, Items.IRON_LEGGINGS, Items.LEATHER_LEGGINGS, Items.IRON_INGOT, 7, Items.LEATHER, 7);
        equipArmor(EquipmentSlot.FEET, Items.IRON_BOOTS, Items.LEATHER_BOOTS, Items.IRON_INGOT, 4, Items.LEATHER, 4);
        if (countItem(Items.SHIELD) == 0
                && !this.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD)
                && countItem(Items.OAK_PLANKS) >= 6 && countItem(Items.IRON_INGOT) >= 1
                && BuildRules.canSpendPlanks(job, countItem(Items.OAK_PLANKS), 6,
                        buildLot != null, housesBuilt, effectiveHouseCap())
                && hasInventorySpaceFor(Items.SHIELD, 1)
                && consumeItem(Items.OAK_PLANKS, 6) && consumeItem(Items.IRON_INGOT, 1)) {
            addOrDrop(new ItemStack(Items.SHIELD, 1));
            equipFromInventory(EquipmentSlot.OFFHAND, Items.SHIELD);
            crafted++;
        }
        if (countItem(Items.BOW) == 0 && countItem(Items.STRING) >= 3 && countItem(Items.STICK) >= 3
                && hasInventorySpaceFor(Items.BOW, 1)
                && consumeItem(Items.STRING, 3) && consumeItem(Items.STICK, 3)) {
            addOrDrop(new ItemStack(Items.BOW, 1));
            crafted++;
        }
        if (countItem(Items.TORCH) < 2 && countItem(Items.COAL) >= 1
                && countItem(Items.STICK) >= 1 && hasInventorySpaceFor(Items.TORCH, 4)
                && consumeItem(Items.COAL, 1) && consumeItem(Items.STICK, 1)) {
            addOrDrop(new ItemStack(Items.TORCH, 4));
            crafted++;
        }
        // Letto vero (ricetta vanilla: 3 lana + 3 assi) se gli manca.
        if (bedPos == null && countItem(Items.WHITE_BED) == 0
                && countItem(Items.WHITE_WOOL) >= 3 && countItem(Items.OAK_PLANKS) >= 3
                && hasInventorySpaceFor(Items.WHITE_BED, 1)
                && consumeItem(Items.WHITE_WOOL, 3) && consumeItem(Items.OAK_PLANKS, 3)) {
            addOrDrop(new ItemStack(Items.WHITE_BED, 1));
            crafted++;
        }
        // Cesoie per tosare pecore (bisogno campo lana): 2 lingotti.
        if ("lana".equals(campNeedKind) && countItem(Items.SHEARS) == 0
                && countItem(Items.IRON_INGOT) >= 2
                && hasInventorySpaceFor(Items.SHEARS, 1)
                && consumeItem(Items.IRON_INGOT, 2)) {
            addOrDrop(new ItemStack(Items.SHEARS, 1));
            crafted++;
        }
        // Pane da grano (3 grano -> 1 pane, ricetta vanilla).
        if (countItem(Items.WHEAT) >= 3 && countItem(Items.BREAD) < 8
                && hasInventorySpaceFor(Items.BREAD, 1)
                && consumeItem(Items.WHEAT, 3)) {
            addOrDrop(new ItemStack(Items.BREAD, 1));
            crafted++;
        }
        // Secchio per mungitura (3 lingotti).
        if (countItem(Items.BUCKET) == 0 && countItem(Items.MILK_BUCKET) == 0
                && countItem(Items.IRON_INGOT) >= 3
                && hasInventorySpaceFor(Items.BUCKET, 1)
                && consumeItem(Items.IRON_INGOT, 3)) {
            addOrDrop(new ItemStack(Items.BUCKET, 1));
            crafted++;
        }
        // Prodotto in mano: utensile nuovo equipaggiato subito (upgrade
        // visibile), altrimenti mostra assi/letto appena craftati.
        boolean showedProduct = false;
        for (int i = 0; i < toolsBefore.length; i++) {
            int ownedNow = countItem(toolsBefore[i])
                    + (this.getMainHandItem().is(toolsBefore[i]) ? 1 : 0);
            if (ownedNow > ownedBefore[i]) {
                crafted++;
                equipFromInventory(EquipmentSlot.MAINHAND, toolsBefore[i]);
                showedProduct = true;
                break;
            }
        }
        if (!showedProduct && crafted > 0) {
            Item show = countItem(Items.WHITE_BED) > 0 && bedPos == null
                    ? Items.WHITE_BED : Items.OAK_PLANKS;
            ItemStack product = extractFromInventory(show);
            if (!product.isEmpty()) setEquipmentPreserving(EquipmentSlot.MAINHAND, product);
        }
        if (crafted > 0) {
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_WORK, 36);
            brain.recordOutcome("craft", "bench", true, 0.5);
        }
        return crafted;
    }

    // --- Cantiere graduale con impegno: piano, fasi, checkpoint ---

    /** Un blocco del piano casa: costo vero, opzionale se manca il materiale. */
    private record BuildStep(BlockPos pos, BlockState state, Item costItem,
                             int cost, boolean optional, boolean floor) {}

    /**
     * Piano casa 5x5 in ordine di costruzione visibile: fondazione/
     * pavimento, muri (porta a sud, finestre), tetto a lastre, banco,
     * giaciglio e torcia se ha i materiali. Costo assi totale ~85,
     * ma si comincia con 12: il progresso si vede dal primo giorno.
     */
    private List<BuildStep> housePlan() {
        List<BuildStep> plan = new ArrayList<>(96);
        if (buildLot == null) return plan;
        int x0 = buildLot.getX(), y = buildLot.getY(), z0 = buildLot.getZ();
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) {
            plan.add(new BuildStep(new BlockPos(x0 + dx, y - 1, z0 + dz),
                    Blocks.OAK_PLANKS.defaultBlockState(), Items.OAK_PLANKS, 1, false, true));
        }
        for (int dy = 0; dy < 3; dy++) {
            for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) {
                boolean wall = dx == 0 || dx == 4 || dz == 0 || dz == 4;
                if (!wall) continue;
                if (dz == 4 && dx == 2 && dy < 2) continue; // porta
                boolean window = dy == 1 && ((dx == 2 && dz == 0)
                        || (dz == 2 && (dx == 0 || dx == 4)));
                if (window) {
                    plan.add(new BuildStep(new BlockPos(x0 + dx, y + dy, z0 + dz),
                            Blocks.GLASS_PANE.defaultBlockState(), Items.GLASS_PANE, 1, true, false));
                } else {
                    plan.add(new BuildStep(new BlockPos(x0 + dx, y + dy, z0 + dz),
                            Blocks.OAK_PLANKS.defaultBlockState(), Items.OAK_PLANKS, 1, false, false));
                }
            }
        }
        int roofIndex = 0;
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) {
            // Lastre: 3 assi -> 6 lastre in ricetta; qui 1 asse ogni 2.
            int cost = roofIndex++ % 2 == 0 ? 1 : 0;
            plan.add(new BuildStep(new BlockPos(x0 + dx, y + 3, z0 + dz),
                    Blocks.OAK_SLAB.defaultBlockState(), Items.OAK_PLANKS, cost, false, false));
        }
        plan.add(new BuildStep(new BlockPos(x0 + 1, y, z0 + 1),
                Blocks.CRAFTING_TABLE.defaultBlockState(), Items.OAK_PLANKS, 4, false, false));
        plan.add(new BuildStep(new BlockPos(x0 + 3, y, z0 + 3),
                Blocks.HAY_BLOCK.defaultBlockState(), Items.HAY_BLOCK, 1, true, false));
        plan.add(new BuildStep(new BlockPos(x0 + 2, y, z0 + 2),
                Blocks.TORCH.defaultBlockState(), Items.TORCH, 1, true, false));
        return plan;
    }

    private void updateBuildMaterialsMissing() {
        if (buildLot == null) { buildMaterialsMissing = 0; return; }
        List<BuildStep> plan = housePlan();
        int remaining = 0;
        for (int i = Math.min(buildStage, plan.size()); i < plan.size(); i++) {
            BuildStep step = plan.get(i);
            if (!step.optional() && step.costItem() == Items.OAK_PLANKS) {
                remaining += step.cost();
            }
        }
        buildMaterialsMissing = Math.max(0, remaining - countItem(Items.OAK_PLANKS));
    }

    /**
     * Scelta e riserva del lotto (piano salvato subito): fuori dal
     * recinto del campo, terreno naturale, volume libero, chunk caricati.
     */
    private boolean chooseBuildLot(ServerLevel level) {
        if (home == null || !canModifyWorld(level)) return false;
        for (int attempt = 0; attempt < 16; attempt++) {
            BlockPos spot = findFreeSpotNearHome(level, 20);
            if (spot == null) continue;
            int x0 = spot.getX() - 2, z0 = spot.getZ() - 2, y = spot.getY();
            // Mai dentro il campo/recinto (home +-8) ne' sulla capanna.
            if (Math.abs(x0 + 2 - home.getX()) <= 9
                    && Math.abs(z0 + 2 - home.getZ()) <= 9) continue;
            boolean ok = true;
            for (int dx = 0; dx < 5 && ok; dx++) for (int dz = 0; dz < 5 && ok; dz++) {
                BlockPos floor = new BlockPos(x0 + dx, y - 1, z0 + dz);
                if (!chunkLoaded(level, floor) || level.getBlockEntity(floor) != null) {
                    ok = false; break;
                }
                BlockState ground = level.getBlockState(floor);
                if (!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT)
                        && !ground.is(Blocks.PODZOL) && !ground.is(Blocks.COARSE_DIRT)
                        && !ground.is(Blocks.SAND) && !ground.is(Blocks.GRAVEL)) {
                    ok = false; break;
                }
                for (int dy = 0; dy < 4; dy++) {
                    BlockPos pos = new BlockPos(x0 + dx, y + dy, z0 + dz);
                    if (!chunkLoaded(level, pos) || level.getBlockEntity(pos) != null
                            || !level.getBlockState(pos).canBeReplaced()) {
                        ok = false; break;
                    }
                }
            }
            if (!ok) continue;
            if (!level.getEntities((Entity) null,
                    new AABB(x0, y, z0, x0 + 5, y + 4, z0 + 5)).isEmpty()) continue;
            buildLot = new BlockPos(x0, y, z0);
            buildStage = 0;
            updateBuildMaterialsMissing();
            announceNearby(level, "<" + family.fullName()
                    + "> Qui costruisco una casa nuova, un pezzo alla volta.", 32);
            return true;
        }
        return false;
    }

    private boolean startBuildRoutine(ServerLevel level, long now) {
        if (buildLot == null) return false;
        routinePhase = ROUTINE_BUILD;
        routineTarget = buildLot;
        routineStandPos = null;
        routineUntilTick = now + 2400;
        routineWorkUntilTick = 0;
        routineQuota = 6 + this.random.nextInt(5); // sessione: 6-10 blocchi
        updateBuildMaterialsMissing();
        return true;
    }

    /**
     * Sessione di cantiere: va al lotto, piazza 6-10 blocchi consumando
     * assi vere, con animazione e suono. Materiali finiti = pausa del
     * progetto (checkpoint salvato), poi cassa/raccolta e ripresa.
     */
    private void tickBuildRoutine(ServerLevel level, long now, boolean far) {
        if (buildLot == null || !canModifyWorld(level)) { endRoutine(); return; }
        List<BuildStep> plan = housePlan();
        // Salta blocchi gia' presenti/opzionali senza materiale.
        while (buildStage < plan.size()) {
            BuildStep step = plan.get(buildStage);
            if (!chunkLoaded(level, step.pos())) break;
            BlockState current = level.getBlockState(step.pos());
            if (current.getBlock() == step.state().getBlock()) { buildStage++; continue; }
            if (step.optional() && countItem(step.costItem()) < step.cost()) {
                buildStage++; continue;
            }
            break;
        }
        if (buildStage >= plan.size()) { finishHouse(level, now); return; }
        BuildStep step = plan.get(buildStage);
        if (!chunkLoaded(level, step.pos())) { endRoutine(); return; }
        if (step.cost() > 0 && countItem(step.costItem()) < step.cost()) {
            // Materiali finiti: impegno in pausa, va a prenderli e riprende.
            updateBuildMaterialsMissing();
            nextBuildSessionTick = now + 100;
            chestCooldownTick = Math.min(chestCooldownTick, now);
            endRoutine();
            return;
        }
        double distSqr = this.distanceToSqr(step.pos().getX() + 0.5,
                step.pos().getY() + 0.5, step.pos().getZ() + 0.5);
        if (distSqr > 4.6 * 4.6) {
            navigateTo(step.pos().getX() + 0.5, buildLot.getY(),
                    step.pos().getZ() + 0.5, 0.85, false);
            return;
        }
        stopNavigation();
        faceToward(step.pos().getX() + 0.5, step.pos().getZ() + 0.5);
        lookAtPoint(step.pos().getX() + 0.5, step.pos().getY() + 0.5,
                step.pos().getZ() + 0.5);
        BlockState current = level.getBlockState(step.pos());
        boolean placeable = step.floor()
                ? current.is(Blocks.GRASS_BLOCK) || current.is(Blocks.DIRT)
                        || current.is(Blocks.PODZOL) || current.is(Blocks.COARSE_DIRT)
                        || current.is(Blocks.SAND) || current.is(Blocks.GRAVEL)
                        || current.canBeReplaced()
                : current.canBeReplaced();
        if (!placeable) { buildStage++; return; } // qualcuno ha gia' costruito li'
        if (!level.getEntities((Entity) null, new AABB(step.pos())).isEmpty()
                && !step.floor()) {
            nextBuildSessionTick = now + 200; // qualcuno nel mezzo: aspetta
            endRoutine();
            return;
        }
        if (step.cost() > 0 && !consumeItem(step.costItem(), step.cost())) return;
        if (!level.setBlock(step.pos(), step.state(), 3)) {
            if (step.cost() > 0) addOrDrop(new ItemStack(step.costItem(), step.cost()));
            buildStage++;
            return;
        }
        buildStage++;
        buildsDone++;
        metrics.blocksPlaced++;
        routineQuota--;
        this.swing(InteractionHand.MAIN_HAND);
        setAnimAction(ANIM_WORK, 30);
        this.playSound(SoundEvents.WOOD_PLACE, 0.8f, 1.0f);
        if (buildStage >= plan.size()) { finishHouse(level, now); return; }
        if (routineQuota <= 0) {
            updateBuildMaterialsMissing();
            nextBuildSessionTick = now + scaledInterval(300, 300);
            endRoutine();
        }
    }

    private void finishHouse(ServerLevel level, long now) {
        housesBuilt++;
        buildLot = null;
        buildStage = 0;
        buildMaterialsMissing = 0;
        nextBuildSessionTick = now + scaledInterval(1200, 1200);
        endRoutine();
        setAnimAction(ANIM_CELEBRATE, 80);
        VisualEffects.work(level, this, job, 5);
        brain.recordOutcome("build", "house", true, 0.9);
        announceNearby(level, "<" + family.fullName() + "> Casa finita!", 40);
        foodLevel = Math.max(0, foodLevel - 1);
    }

    // --- Sonno vero: letto proprio, Pose.SLEEPING, sveglia alba/pericolo ---

    private boolean monsterNear(ServerLevel level, double radius) {
        for (Monster monster : level.getEntitiesOfClass(Monster.class,
                this.getBoundingBox().inflate(radius))) {
            if (monster.isAlive() && !(monster instanceof Creeper)
                    && this.hasLineOfSight(monster)) return true;
            if (monster.isAlive() && this.distanceToSqr(monster) < 16) return true;
        }
        return false;
    }

    /** Testa del letto a questa posizione, o null se non e' un letto intero. */
    private BlockPos bedHeadAt(ServerLevel level, BlockPos pos) {
        if (pos == null || !chunkLoaded(level, pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (!state.is(BlockTags.BEDS)) return null;
        if (state.getValue(BedBlock.PART) == BedPart.HEAD) return pos.immutable();
        BlockPos head = pos.relative(state.getValue(BedBlock.FACING));
        return chunkLoaded(level, head)
                && level.getBlockState(head).is(BlockTags.BEDS) ? head.immutable() : null;
    }

    private void setBedOccupied(ServerLevel level, BlockPos head, boolean occupied) {
        if (head == null || !chunkLoaded(level, head)) return;
        BlockState headState = level.getBlockState(head);
        if (!headState.is(BlockTags.BEDS)) return;
        if (headState.getValue(BedBlock.OCCUPIED) != occupied) {
            level.setBlock(head, headState.setValue(BedBlock.OCCUPIED, occupied), 3);
        }
        BlockPos foot = head.relative(headState.getValue(BedBlock.FACING).getOpposite());
        if (chunkLoaded(level, foot)) {
            BlockState footState = level.getBlockState(foot);
            if (footState.is(BlockTags.BEDS)
                    && footState.getValue(BedBlock.OCCUPIED) != occupied) {
                level.setBlock(foot, footState.setValue(BedBlock.OCCUPIED, occupied), 3);
            }
        }
    }

    /** Letto gia' rivendicato da un altro NPC (coppia/genitore esclusi: si condivide). */
    private boolean bedClaimedByOther(ServerLevel level, BlockPos head) {
        CampRegistry.Camp camp = home == null ? null
                : CampRegistry.get(level).campNear(home, 2);
        if (camp != null) {
            long holders = camp.bedClaims.entrySet().stream()
                    .filter(e -> e.getValue().equals(head)
                            && !e.getKey().equals(this.getUUID())
                            && !e.getKey().equals(family.partnerId)).count();
            if (holders >= 1 && camp.bedClaims.get(this.getUUID()) == null
                    && !head.equals(camp.bedClaims.get(family.partnerId))) {
                // Un letto, un titolare (+coppia): niente furti.
                boolean partnerBed = head.equals(camp.bedClaims.get(family.partnerId));
                if (!partnerBed) return true;
            }
        }
        for (NpcEntity other : campNpcs(level, 40)) {
            if (other == this || !other.isAlive()) continue;
            if (head.equals(other.bedPos)) {
                boolean share = other.getUUID().equals(family.partnerId)
                        || other.getUUID().equals(family.parentIds[0])
                        || other.getUUID().equals(family.parentIds[1]);
                if (!share) return true;
            }
        }
        return false;
    }

    /**
     * Assegna il letto: quello della coppia/genitore, poi i letti della
     * capanna (layout +-1,-5), poi scansione vicina. Persistito in NBT.
     * Se manca e ha letto/lana+assi, lo piazza davvero.
     */
    private void assignBed(ServerLevel level, long now) {
        if (bedPos != null) {
            BlockPos head = bedHeadAt(level, bedPos);
            if (head != null && !bedClaimedByOther(level, head)) {
                bedPos = head;
                boolean remembered = brain.spatial().placesOfKind(
                        SpatialMemory.PlaceKind.BED).stream().anyMatch(p ->
                        Math.abs(p.x() - bedPos.getX()) <= 2
                        && Math.abs(p.z() - bedPos.getZ()) <= 2);
                if (!remembered) {
                    rememberSpatial(level, SpatialMemory.PlaceKind.BED, bedPos,
                            findStandPos(level, bedPos), SpatialMemory.DETAIL_ANY,
                            0.0, false);
                }
                return;
            }
            // Letto distrutto/preso: il ricordo si invalida subito.
            for (SpatialMemory.Place p : brain.spatial().placesOfKind(
                    SpatialMemory.PlaceKind.BED)) {
                if (Math.abs(p.x() - bedPos.getX()) <= 2
                        && Math.abs(p.z() - bedPos.getZ()) <= 2) {
                    brain.spatial().markGone(p.id());
                }
            }
            bedPos = null;
        }
        // Letto ricordato (mio posto) prima di layout/scansione.
        for (SpatialMemory.Place p : brain.spatial().placesOfKind(
                SpatialMemory.PlaceKind.BED)) {
            BlockPos head = bedHeadAt(level, new BlockPos(p.x(), p.y(), p.z()));
            if (head != null && !bedClaimedByOther(level, head)) {
                bedPos = head;
                return;
            }
        }
        if (now < nextBedSearchTick) return;
        nextBedSearchTick = now + 200;
        // Coppia o genitore: stesso letto assegnato.
        UUID[] shareWith = {family.partnerId, family.parentIds[0], family.parentIds[1]};
        for (UUID id : shareWith) {
            NpcEntity other = findNpc(level, id);
            if (other != null && other.bedPos != null) {
                BlockPos head = bedHeadAt(level, other.bedPos);
                if (head != null) { bedPos = head; return; }
            }
        }
        if (home != null) {
            for (int dx : new int[]{-1, 1}) {
                BlockPos head = bedHeadAt(level, home.offset(dx, 0, -5));
                if (head != null && !bedClaimedByOther(level, head)) {
                    bedPos = head;
                    return;
                }
            }
            BlockPos best = null;
            double bestD = Double.MAX_VALUE;
            for (int dx = -12; dx <= 12; dx++) for (int dz = -12; dz <= 12; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    BlockPos pos = home.offset(dx, dy, dz);
                    if (!chunkLoaded(level, pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (!state.is(BlockTags.BEDS)
                            || state.getValue(BedBlock.PART) != BedPart.HEAD) continue;
                    if (bedClaimedByOther(level, pos)) continue;
                    double d = pos.distSqr(home);
                    if (d < bestD) { bestD = d; best = pos; }
                }
            }
            if (best != null) { bedPos = best.immutable(); return; }
        }
        placeBedIfPossible(level);
    }

    /** Craft/piazza un letto vero se ha letto in inventario o lana+assi. */
    private boolean placeBedIfPossible(ServerLevel level) {
        if (home == null || !canModifyWorld(level)) return false;
        boolean hasBedItem = countItem(Items.WHITE_BED) > 0;
        boolean canCraft = countItem(Items.WHITE_WOOL) >= 3
                && countItem(Items.OAK_PLANKS) >= 3;
        if (!hasBedItem && !canCraft) return false;
        // Posti letto: capanna (piede +-1,-4 testa +-1,-5), poi anello campo.
        int[][] spots = {{-1, -4}, {1, -4}, {-4, -2}, {4, -2}, {-4, 2}, {4, 2}};
        for (int[] spot : spots) {
            BlockPos foot = home.offset(spot[0], 0, spot[1]);
            BlockPos head = foot.north();
            if (!chunkLoaded(level, foot) || !chunkLoaded(level, head)) continue;
            if (!level.getBlockState(foot).canBeReplaced()
                    || !level.getBlockState(head).canBeReplaced()) continue;
            if (level.getBlockState(foot.below()).getCollisionShape(level, foot.below()).isEmpty()
                    || level.getBlockState(head.below()).getCollisionShape(level, head.below()).isEmpty()) {
                continue;
            }
            if (hasBedItem) {
                if (!consumeItem(Items.WHITE_BED, 1)) return false;
            } else if (!consumeItem(Items.WHITE_WOOL, 3)
                    || !consumeItem(Items.OAK_PLANKS, 3)) {
                return false;
            }
            level.setBlock(foot, Blocks.WHITE_BED.defaultBlockState()
                    .setValue(BedBlock.PART, BedPart.FOOT)
                    .setValue(BedBlock.FACING, Direction.NORTH), 3);
            level.setBlock(head, Blocks.WHITE_BED.defaultBlockState()
                    .setValue(BedBlock.PART, BedPart.HEAD)
                    .setValue(BedBlock.FACING, Direction.NORTH), 3);
            bedPos = head.immutable();
            rememberSpatial(level, SpatialMemory.PlaceKind.BED, bedPos,
                    foot, SpatialMemory.DETAIL_ANY, 0.0, false);
            workAt(head, 40);
            announceNearby(level, "<" + family.fullName()
                    + "> Mi sono fatto un letto vero.", 32);
            return true;
        }
        return false;
    }

    /** Giaciglio se i letti non bastano: fieno vicino o posto a terra
     *  personale dentro il campo (mai in piedi tutta la notte). */
    private BlockPos findSleepSpot(ServerLevel level) {
        if (sleepSpotPos != null && chunkLoaded(level, sleepSpotPos)) {
            BlockState state = level.getBlockState(sleepSpotPos);
            if (state.is(Blocks.HAY_BLOCK) || state.canBeReplaced()) return sleepSpotPos;
        }
        sleepSpotPos = null;
        if (home == null) return null;
        long now = level.getGameTime();
        if (now < nextSleepSpotSearchTick) return null;
        nextSleepSpotSearchTick = now + 200;
        for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
            BlockPos pos = home.offset(dx, 0, dz);
            if (!chunkLoaded(level, pos)) continue;
            if (level.getBlockState(pos).is(Blocks.HAY_BLOCK)
                    && !sleepSpotClaimed(level, pos)) {
                sleepSpotPos = pos.immutable();
                return sleepSpotPos;
            }
        }
        int[][] spots = {{0, -2}, {1, -2}, {-1, -2}, {2, -2}, {-2, -2},
                {0, 3}, {3, 0}, {-3, 0}, {2, 3}, {-2, 3}};
        int start = Math.floorMod(this.getUUID().hashCode(), spots.length);
        for (int i = 0; i < spots.length; i++) {
            int[] spot = spots[(start + i) % spots.length];
            BlockPos pos = home.offset(spot[0], 0, spot[1]);
            if (!chunkLoaded(level, pos)) continue;
            if (!level.getBlockState(pos).canBeReplaced()) continue;
            if (level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()) continue;
            if (sleepSpotClaimed(level, pos)) continue;
            sleepSpotPos = pos.immutable();
            return sleepSpotPos;
        }
        return null;
    }

    private boolean sleepSpotClaimed(ServerLevel level, BlockPos pos) {
        for (NpcEntity other : campNpcs(level, 40)) {
            if (other != this && other.isAlive()
                    && (pos.equals(other.sleepSpotPos) || pos.equals(other.bedPos))) {
                return true;
            }
        }
        return false;
    }

    private void lieDown(ServerLevel level, long now, BlockPos pos, boolean onHay) {
        double y = pos.getY() + (onHay ? 1.0 : bedPos != null && pos.equals(bedPos) ? 0.5625 : 0.0);
        // Coppia sullo stesso letto: uno alla testa, uno ai piedi.
        BlockPos liePos = pos;
        if (bedPos != null && pos.equals(bedPos)) {
            NpcEntity partner = findNpc(level, family.partnerId);
            if (partner != null && partner.sleepingInBed && bedPos.equals(partner.bedPos)) {
                BlockState state = level.getBlockState(bedPos);
                if (state.is(BlockTags.BEDS)) {
                    liePos = bedPos.relative(state.getValue(BedBlock.FACING).getOpposite());
                    y = liePos.getY() + 0.5625;
                }
            }
            setBedOccupied(level, bedPos, true);
            BlockState state = level.getBlockState(bedPos);
            if (state.is(BlockTags.BEDS)) {
                float yaw = state.getValue(BedBlock.FACING).toYRot();
                this.setYRot(yaw);
                this.setYBodyRot(yaw);
                this.setYHeadRot(yaw);
            }
        }
        this.setPos(liePos.getX() + 0.5, y, liePos.getZ() + 0.5);
        this.setDeltaMovement(0.0, 0.0, 0.0);
        stopNavigation();
        // Posa vanilla vera: startSleeping sincronizza sleepingPos, il
        // renderer ribalta il corpo sul letto (testa sul cuscino).
        // Senza, restava in piedi sul letto con la testa nel muro.
        if (bedPos != null && pos.equals(bedPos)) {
            this.startSleeping(bedPos);
        } else {
            // Fieno/giaciglio in capanna: sdraiato vero, orientato al falo'.
            if (home != null) faceToward(home.getX() + 0.5, home.getZ() + 0.5);
            this.setSleepingPos(pos.immutable());
            this.setPose(Pose.SLEEPING);
        }
        this.setPose(Pose.SLEEPING);
        sleepingInBed = true;
        sleepingOnHay = onHay;
        sleepSinceTick = now;
        lastSleepHealTick = now;
        setAnimAction(ANIM_REST, 160);
    }

    private void wakeUp(ServerLevel level, long now) {
        if (!sleepingInBed) return;
        // Consolidamento memoria nel sonno (reward/punishment P2):
        // una volta per sonno vero, qualita' da durata vissuta e giaciglio.
        if (sleepSinceTick >= 0 && now > sleepSinceTick) {
            double quality = Math.min(1.0, (now - sleepSinceTick) / 6000.0)
                    * (sleepingOnHay ? 0.7 : 1.0);
            brain.consolidateAfterSleep(quality, sleepSinceTick);
        }
        sleepingInBed = false;
        sleepingOnHay = false;
        sleepSinceTick = -1;
        wakeCooldownTick = now + 200;
        this.clearSleepingPos();
        this.setPose(Pose.STANDING);
        // Alzata visibile: passo a lato del letto, niente in piedi sul letto.
        if (bedPos != null) {
            BlockPos stand = findStandPos(level, bedPos);
            if (stand != null) this.setPos(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
        }
        setAnimAction(ANIM_WAVE, 20);
        if (bedPos != null) setBedOccupied(level, bedPos, false);
        setAnimAction(ANIM_NONE, 1);
    }

    /**
     * Notte: va al proprio letto (o giaciglio), Pose.SLEEPING vera,
     * resta sdraiato fino all'alba o al pericolo. Niente insonnia
     * in piedi: se proprio non c'e' posto, riposa in capanna.
     */
    private void tickSleep(ServerLevel level, long now) {
        if (sleepingInBed) {
            boolean bedGone = bedPos != null && !sleepingOnHay
                    && bedHeadAt(level, bedPos) == null
                    && sleepSpotPos == null;
            if (bedGone) { wakeUp(level, now); return; }
            stopNavigation();
            if (this.getPose() != Pose.SLEEPING) this.setPose(Pose.SLEEPING);
            setAnimAction(ANIM_REST, 160);
            // Riposo vero: recupero lento se nutrito.
            if (foodLevel > 10 && now - lastSleepHealTick >= 600) {
                lastSleepHealTick = now;
                this.heal(1.0f);
            }
            return;
        }
        if (now < wakeCooldownTick && monsterNear(level, 12.0)) {
            moveHome(level, 0.9); // appena svegliato per pericolo: resta vigile
            return;
        }
        assignBed(level, now);
        if (bedPos != null && home != null) {
            CampRegistry registry = CampRegistry.get(level);
            CampRegistry.Camp camp = registry.campNear(home, 2);
            if (camp != null) registry.claimBed(camp, this.getUUID(), bedPos);
        }
        BlockPos target = bedPos != null ? bedPos : findSleepSpot(level);
        if (target == null) {
            // Ultimo ripiego: dentro la capanna, testa china (mai esposto).
            if (home == null) { setAnimAction(ANIM_REST, 160); return; }
            BlockPos shelter = home.offset(
                    Math.floorMod(this.getUUID().hashCode(), 3) - 1, 0, -4);
            if (this.blockPosition().distSqr(shelter) > 4) {
                navigateTo(shelter.getX() + 0.5, shelter.getY(),
                        shelter.getZ() + 0.5, 0.85, false);
            } else {
                stopNavigation();
                setAnimAction(ANIM_REST, 160);
            }
            return;
        }
        boolean onHay = bedPos == null
                && level.getBlockState(target).is(Blocks.HAY_BLOCK);
        double distSqr = this.distanceToSqr(target.getX() + 0.5,
                target.getY() + 0.5, target.getZ() + 0.5);
        if (sleepTrySinceTick < 0) sleepTrySinceTick = now;
        // Incastro in capanna affollata (prova distante: 3/4 in piedi tutta
        // la notte a 3 blocchi dal letto): dopo 30s di percorso fallito e
        // vicino al posto, si sdraia comunque invece di restare in piedi.
        if (distSqr > 1.9 * 1.9 && now - sleepTrySinceTick > 600
                && distSqr < 6.0 * 6.0) {
            sleepTrySinceTick = -1;
            lieDown(level, now, target, onHay);
            return;
        }
        if (distSqr > 1.9 * 1.9) {
            // Meta a lato del letto/giaciglio: path vero attraverso la porta.
            BlockPos stand = findStandPos(level, target);
            BlockPos goal = stand != null ? stand : target;
            navigateTo(goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5, 0.85, false);
            return;
        }
        sleepTrySinceTick = -1;
        lieDown(level, now, target, onHay);
    }

    // --- Cibo vero: caccia rispettosa, raccolta, cottura, latte ---
    // Conoscenza base in BaseKnowledge (commestibile/cottura/ricette).
    // Priorita': fame critica senza cibo pronto = 3; rifornimento cibo
    // come bisogno campo = 7; surplus in cassa = 8.

    private int countReadyFood() {
        Item[] ready = {Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                Items.COOKED_CHICKEN, Items.COOKED_MUTTON, Items.COOKED_RABBIT,
                Items.BAKED_POTATO, Items.SWEET_BERRIES, Items.CARROT,
                Items.MELON_SLICE, Items.COOKIE, Items.PUMPKIN_PIE};
        int total = 0;
        for (Item food : ready) total += countItem(food);
        return total;
    }

    private int countRawFood() {
        return countItem(Items.BEEF) + countItem(Items.PORKCHOP)
                + countItem(Items.CHICKEN) + countItem(Items.MUTTON)
                + countItem(Items.RABBIT) + countItem(Items.POTATO)
                + countItem(Items.COD) + countItem(Items.SALMON);
    }

    /** Posto cottura: fornace/fumicatore vicino, altrimenti falo' del campo. */
    private BlockPos findCookSpot(ServerLevel level) {
        if (home == null) return null;
        if (cachedCookPos != null && chunkLoaded(level, cachedCookPos)) {
            BlockState cached = level.getBlockState(cachedCookPos);
            if (cached.is(Blocks.FURNACE) || cached.is(Blocks.SMOKER)
                    || cached.is(BlockTags.CAMPFIRES)) return cachedCookPos;
            cachedCookPos = null;
        }
        long now = level.getGameTime();
        if (now < nextCookScanTick) return null;
        nextCookScanTick = now + 600;
        for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
            for (int dy = -2; dy <= 3; dy++) {
                BlockPos pos = home.offset(dx, dy, dz);
                if (!chunkLoaded(level, pos)) continue;
                BlockState state = level.getBlockState(pos);
                if (state.is(Blocks.FURNACE) || state.is(Blocks.SMOKER)) {
                    cachedCookPos = pos.immutable();
                    rememberSpatial(level, SpatialMemory.PlaceKind.WORK, cachedCookPos,
                            findStandPos(level, cachedCookPos),
                            SpatialMemory.DETAIL_COOK, 0.0, true);
                    return cachedCookPos;
                }
            }
        }
        BlockPos fire = findCampfireNearHome(level);
        if (fire != null) {
            cachedCookPos = fire.immutable();
            rememberSpatial(level, SpatialMemory.PlaceKind.WORK, cachedCookPos,
                    findStandPos(level, cachedCookPos),
                    SpatialMemory.DETAIL_COOK, 0.0, true);
            return cachedCookPos;
        }
        if (chunkLoaded(level, home)
                && level.getBlockState(home).is(BlockTags.CAMPFIRES)) {
            cachedCookPos = home.immutable();
            return cachedCookPos;
        }
        return null;
    }

    private boolean startCookRoutine(ServerLevel level, long now) {
        BlockPos spot = findCookSpot(level);
        return spot != null && startRoutine(level, ROUTINE_COOK, spot, now, 2400);
    }

    /** Vai al fuoco, cuoci visibile (prodotto in mano), combustibile vero in fornace. */
    private void tickCookRoutine(ServerLevel level, long now, boolean far) {
        BlockPos spot = routineTarget;
        if (spot == null || !chunkLoaded(level, spot)) { endRoutine(); return; }
        BlockState state = level.getBlockState(spot);
        boolean furnace = state.is(Blocks.FURNACE) || state.is(Blocks.SMOKER);
        if (!furnace && !state.is(BlockTags.CAMPFIRES)) { endRoutine(); return; }
        double distSqr = this.distanceToSqr(spot.getX() + 0.5,
                spot.getY() + 0.5, spot.getZ() + 0.5);
        if (routineWorkUntilTick == 0 && distSqr > 2.8 * 2.8) {
            BlockPos stand = routineStandPos != null ? routineStandPos : spot;
            navigateTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.82, false);
            return;
        }
        stopNavigation();
        faceToward(spot.getX() + 0.5, spot.getZ() + 0.5);
        lookAtPoint(spot.getX() + 0.5, spot.getY() + 0.5, spot.getZ() + 0.5);
        if (routineWorkUntilTick == 0) {
            routineWorkUntilTick = now + (far ? 20 : 80);
            ItemStack raw = extractFromInventory(firstRawFoodItem());
            if (!raw.isEmpty()) setEquipmentPreserving(EquipmentSlot.MAINHAND, raw);
        }
        if (now < routineWorkUntilTick) {
            setAnimAction(ANIM_WORK, 30);
            if (now % 20 < 10) this.playSound(SoundEvents.CAMPFIRE_CRACKLE, 0.6f, 1.0f);
            return;
        }
        int cooked = doCook(level, furnace);
        if (cooked > 0) {
            brain.recordOutcome("cook", "food", true, 0.6);
            chestCooldownTick = Math.min(chestCooldownTick, now); // surplus in cassa dopo
        }
        endRoutine();
    }

    private Item firstRawFoodItem() {
        Item[] raw = {Items.BEEF, Items.PORKCHOP, Items.CHICKEN, Items.MUTTON,
                Items.RABBIT, Items.POTATO, Items.COD, Items.SALMON};
        for (Item item : raw) if (countItem(item) > 0) return item;
        return Items.BEEF;
    }

    /** Cuoce fino a 4 pezzi; fornace consuma combustibile, falo' no (vanilla). */
    private int doCook(ServerLevel level, boolean furnace) {
        Item[][] recipes = {
                {Items.BEEF, Items.COOKED_BEEF}, {Items.PORKCHOP, Items.COOKED_PORKCHOP},
                {Items.CHICKEN, Items.COOKED_CHICKEN}, {Items.MUTTON, Items.COOKED_MUTTON},
                {Items.RABBIT, Items.COOKED_RABBIT}, {Items.POTATO, Items.BAKED_POTATO},
                {Items.COD, Items.COOKED_COD}, {Items.SALMON, Items.COOKED_SALMON}};
        int toCook = 0;
        for (Item[] recipe : recipes) toCook += countItem(recipe[0]);
        toCook = Math.min(4, toCook);
        if (toCook <= 0) return 0;
        if (furnace) {
            boolean fuel = consumeItem(Items.COAL, 1) || consumeAnyLog(1)
                    || consumeItem(Items.OAK_PLANKS, 2);
            if (!fuel) return 0; // senza combustibile la fornace non cuoce
        }
        int cooked = 0;
        Item lastCooked = null;
        for (Item[] recipe : recipes) {
            while (cooked < toCook && countItem(recipe[0]) > 0
                    && hasInventorySpaceFor(recipe[1], 1)
                    && consumeItem(recipe[0], 1)) {
                addOrDrop(new ItemStack(recipe[1], 1));
                lastCooked = recipe[1];
                cooked++;
            }
            if (cooked >= toCook) break;
        }
        // Se teneva in mano il crudo, ora mostra il cotto.
        if (lastCooked != null) {
            ItemStack product = extractFromInventory(lastCooked);
            if (!product.isEmpty()) setEquipmentPreserving(EquipmentSlot.MAINHAND, product);
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_WORK, 36);
        }
        return cooked;
    }

    /**
     * Caccia rispettosa: solo adulti, solo se la popolazione della specie
     * resta sopra soglia (riproduttori lasciati vivi), una preda poi pausa
     * lunga. Mai sterminio, mai cuccioli.
     */
    private boolean tickHunt(ServerLevel level, long now, boolean far) {
        if (family.stage().isMinor() || routinePhase != ROUTINE_NONE) return false;
        boolean hungry = foodLevel <= 12 && countReadyFood() == 0;
        if (!hungry && !"cibo".equals(campNeedKind)) return false;
        if (huntTargetId == null && now < nextHuntTick) return false;
        net.minecraft.world.entity.animal.Animal prey = null;
        if (huntTargetId != null) {
            Entity entity = level.getEntity(huntTargetId);
            if (entity instanceof net.minecraft.world.entity.animal.Animal animal
                    && animal.isAlive() && now <= huntUntilTick) {
                prey = animal;
            } else {
                huntTargetId = null;
                nextHuntTick = now + 600;
                return false;
            }
        } else {
            double bestD = Double.MAX_VALUE;
            for (net.minecraft.world.entity.animal.Animal candidate
                    : level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class,
                            this.getBoundingBox().inflate(28))) {
                if (!candidate.isAlive() || candidate.isBaby()) continue;
                String species = candidate.getClass().getSimpleName();
                if (!species.equals("Cow") && !species.equals("Pig")
                        && !species.equals("Chicken") && !species.equals("Sheep")) continue;
                // Soglia popolazione: lascia i riproduttori (pecore: piu' prudenza).
                int population = 0;
                for (net.minecraft.world.entity.animal.Animal other
                        : level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class,
                                candidate.getBoundingBox().inflate(40))) {
                    if (other.isAlive() && other.getClass() == candidate.getClass()
                            && !other.isBaby()) population++;
                }
                int threshold = species.equals("Sheep") ? 8 : 6;
                if (population < threshold) continue;
                double d = this.distanceToSqr(candidate);
                if (d < bestD) { bestD = d; prey = candidate; }
            }
            if (prey == null) {
                nextHuntTick = now + 1200;
                return false;
            }
            huntTargetId = prey.getUUID();
            huntUntilTick = now + 1200;
            announceNearby(level, "<" + family.fullName()
                    + "> Vado a procurare cibo, senza esagerare.", 24);
        }
        equipBestWeapon();
        lookAtEntity(prey);
        double distSqr = this.distanceToSqr(prey);
        if (distSqr > 2.4 * 2.4) {
            navigateToEntity(prey, 1.02, true);
            return true;
        }
        if (now >= nextMeleeTick && this.hasLineOfSight(prey)) {
            nextMeleeTick = now + 14;
            faceToward(prey.getX(), prey.getZ());
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_ATTACK, 16);
            this.doHurtTarget(prey);
            damageToolInHand();
            if (prey.isDeadOrDying()) {
                huntTargetId = null;
                nextHuntTick = now + 6000; // una preda, poi basta per un po'
                pendingCollectUntilTick = now + 15;
                brain.recordOutcome("hunt", "food", true, 0.7);
            }
        }
        return true;
    }

    /** Raccoglie a un posto cibo (noto o scansionato) e lo registra. */
    private boolean harvestAt(ServerLevel level, BlockPos pos, BlockState state) {
        long now = level.getGameTime();
        if (state.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop
                && crop.isMaxAge(state)) {
            if (!canModifyWorld(level)) return false;
            navigateTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.8, false);
            if (this.distanceToSqr(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5) > 9) {
                return true; // ci sta andando
            }
            level.destroyBlock(pos, true, this);
            workAt(pos, 36);
            pendingCollectUntilTick = now + 15;
            Item seed = state.is(Blocks.WHEAT) ? Items.WHEAT_SEEDS
                    : state.is(Blocks.CARROTS) ? Items.CARROT
                    : state.is(Blocks.POTATOES) ? Items.POTATO
                    : state.is(Blocks.BEETROOTS) ? Items.BEETROOT_SEEDS : null;
            BlockState replant = state.is(Blocks.WHEAT) ? Blocks.WHEAT.defaultBlockState()
                    : state.is(Blocks.CARROTS) ? Blocks.CARROTS.defaultBlockState()
                    : state.is(Blocks.POTATOES) ? Blocks.POTATOES.defaultBlockState()
                    : state.is(Blocks.BEETROOTS) ? Blocks.BEETROOTS.defaultBlockState() : null;
            if (seed != null && replant != null && countItem(seed) > 0
                    && level.getBlockState(pos.below()).is(Blocks.FARMLAND)
                    && consumeItem(seed, 1)) {
                level.setBlock(pos, replant, 3);
            }
            brain.recordOutcome("harvest", "food", true, 0.6);
            rememberSpatial(level, SpatialMemory.PlaceKind.FOOD, pos, pos,
                    SpatialMemory.DETAIL_CROP, 4.0, true);
            return true;
        }
        if (state.is(Blocks.SWEET_BERRY_BUSH)
                && state.getValue(net.minecraft.world.level.block.SweetBerryBushBlock.AGE) >= 2) {
            navigateTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.8, false);
            if (this.distanceToSqr(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5) > 9) {
                return true;
            }
            int berries = 2 + this.random.nextInt(2);
            addOrDrop(new ItemStack(Items.SWEET_BERRIES, berries));
            level.setBlock(pos, state.setValue(
                    net.minecraft.world.level.block.SweetBerryBushBlock.AGE, 1), 3);
            workAt(pos, 36);
            brain.recordOutcome("harvest", "berries", true, 0.5);
            rememberSpatial(level, SpatialMemory.PlaceKind.FOOD, pos, pos,
                    SpatialMemory.DETAIL_BERRY, 3.0, true);
            return true;
        }
        return false;
    }

    /**
     * Raccolta orto/bacche: colture mature vicino a casa (grano, carote,
     * patate, barbabietole), bacche mature, ripianta semi veri. Uova e
     * mele cadute le raccoglie collectNearbyDrops.
     */
    private boolean tickHarvest(ServerLevel level, long now) {
        if (home == null || now < nextHarvestTick) return false;
        nextHarvestTick = now + 400 + this.random.nextInt(400);
        // Posti cibo noti prima della scansione: se maturi si va li',
        // se spariti il ricordo si indebolisce, se immaturi si aspetta.
        for (SpatialMemory.Place p : brain.spatial().placesOfKind(
                SpatialMemory.PlaceKind.FOOD)) {
            BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
            if (!chunkLoaded(level, pos) || pos.distSqr(home) > 400) continue;
            BlockState state = level.getBlockState(pos);
            boolean crop = state.getBlock()
                    instanceof net.minecraft.world.level.block.CropBlock;
            boolean berry = state.is(Blocks.SWEET_BERRY_BUSH);
            if (!crop && !berry) {
                invalidateSpatialPlace(level, SpatialMemory.PlaceKind.FOOD,
                        pos, p.detailCode());
                continue;
            }
            boolean mature = crop
                    ? ((net.minecraft.world.level.block.CropBlock) state.getBlock())
                            .isMaxAge(state)
                    : state.getValue(net.minecraft.world.level.block.SweetBerryBushBlock.AGE) >= 2;
            if (mature && harvestAt(level, pos, state)) return true;
        }
        for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos pos = home.offset(dx, dy, dz);
                if (!chunkLoaded(level, pos)) continue;
                BlockState state = level.getBlockState(pos);
                boolean matureCrop = state.getBlock()
                        instanceof net.minecraft.world.level.block.CropBlock crop
                        && crop.isMaxAge(state);
                boolean matureBerry = state.is(Blocks.SWEET_BERRY_BUSH)
                        && state.getValue(net.minecraft.world.level.block.SweetBerryBushBlock.AGE) >= 2;
                if ((matureCrop || matureBerry) && harvestAt(level, pos, state)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Mungitura con secchio vero; latte contro veleno/effetti. */
    private boolean tickMilk(ServerLevel level, long now) {
        boolean poisoned = this.hasEffect(net.minecraft.world.effect.MobEffects.POISON);
        if (poisoned && countItem(Items.MILK_BUCKET) > 0 && consumeItem(Items.MILK_BUCKET, 1)) {
            addOrDrop(new ItemStack(Items.BUCKET, 1));
            this.removeAllEffects();
            setAnimAction(ANIM_EAT, 34);
            brain.recordOutcome("milk", "poison", true, 0.8);
            return true;
        }
        if (countItem(Items.BUCKET) == 0 || countItem(Items.MILK_BUCKET) > 0) return false;
        if (!poisoned && !"cibo".equals(campNeedKind) && foodLevel > 10) return false;
        net.minecraft.world.entity.animal.Cow cow = null;
        double bestD = Double.MAX_VALUE;
        for (net.minecraft.world.entity.animal.Cow candidate
                : level.getEntitiesOfClass(net.minecraft.world.entity.animal.Cow.class,
                        this.getBoundingBox().inflate(20))) {
            if (!candidate.isAlive() || candidate.isBaby()) continue;
            double d = this.distanceToSqr(candidate);
            if (d < bestD) { bestD = d; cow = candidate; }
        }
        if (cow == null) return false;
        if (bestD > 2.4 * 2.4) {
            navigateToEntity(cow, 0.85, false);
            return true;
        }
        stopNavigation();
        faceToward(cow.getX(), cow.getZ());
        equipFromInventory(EquipmentSlot.MAINHAND, Items.BUCKET);
        this.swing(InteractionHand.MAIN_HAND);
        setAnimAction(ANIM_WORK, 36);
        if (consumeItem(Items.BUCKET, 1)) {
            addOrDrop(new ItemStack(Items.MILK_BUCKET, 1));
            this.playSound(SoundEvents.COW_MILK, 0.8f, 1.0f);
            brain.recordOutcome("milk", "cow", true, 0.5);
        }
        return true;
    }

    // --- Ruoli specializzati sopra il mestiere base ---
    // CampManager assegna 4 mestieri base (costruttore/raccoglitore/
    // mercante/esploratore) e non viene toccato: la specializzazione
    // vive qui (role, persistita), scelta tra i ruoli mancanti al campo
    // senza duplicati inutili. Fondatori 4-6: essenziali prima.
    // Nuovi arrivi e bambini cresciuti scelgono il ruolo mancante o
    // quello che serve al bisogno campo attivo. Ogni ruolo ha routine
    // vera visibile (attrezzo, lavoro, deposito), niente etichette vuote.
    // Nameplate: solo nome come i giocatori; ruolo detto in dialogo.

    private String effectiveRole() {
        return role == null || role.isEmpty() ? (job == null ? "" : job) : role;
    }

    private static String roleLabelIt(String roleName) {
        return switch (roleName) {
            case "taglialegna" -> "taglialegna";
            case "minatore" -> "minatore";
            case "raccoglitore" -> "raccoglitore";
            case "cacciatore" -> "cacciatore";
            case "contadino" -> "contadino";
            case "cuoco" -> "cuoco/fornaio";
            case "fabbro" -> "fabbro";
            case "mercante" -> "mercante";
            case "esploratore" -> "esploratore";
            case "guardia" -> "guardia notturna";
            case "curatore" -> "curatore/erborista";
            case "custode" -> "custode del magazzino";
            case "costruttore" -> "costruttore";
            default -> roleName;
        };
    }

    /** Specializzazioni compatibili col mestiere base, in ordine essenziale. */
    private List<String> compatibleRoles() {
        return switch (job == null ? "" : job) {
            case "costruttore" -> List.of("costruttore", "taglialegna", "fabbro", "custode");
            case "raccoglitore" -> List.of("taglialegna", "contadino", "minatore",
                    "cacciatore", "curatore", "cuoco");
            case "mercante" -> List.of("mercante", "custode", "cuoco", "guardia", "curatore");
            case "esploratore" -> List.of("minatore", "esploratore", "cacciatore",
                    "guardia", "fabbro");
            default -> List.of();
        };
    }

    /**
     * Assegna la specializzazione se manca: primo ruolo essenziale
     * compatibile non gia' coperto al campo (niente duplicati finche'
     * manca qualcosa), preferendo chi copre il bisogno campo attivo.
     * Controllo periodico leggero, anche per nuovi arrivi/cresciuti.
     */
    private void reviewRole(ServerLevel level, long now) {
        if (family.stage().isMinor() || job == null || job.equals("nessuno")) return;
        if (role != null && !role.isEmpty()) return;
        if (now < nextRoleReviewTick) return;
        nextRoleReviewTick = now + 1200 + this.random.nextInt(600);
        java.util.Set<String> covered = new java.util.HashSet<>();
        int campSize = 0;
        for (NpcEntity other : campNpcs(level, 48)) {
            if (other == this || !other.isAlive() || other.family.stage().isMinor()) continue;
            if (other.home == null || home == null || other.home.distSqr(home) > 16) continue;
            covered.add(other.effectiveRole());
            campSize++;
        }
        String chosen = null;
        // Bisogno campo attivo senza incaricato: ruolo che lo copre.
        for (String candidate : compatibleRoles()) {
            if (!covered.contains(candidate) && roleCoversCampNeed(candidate)) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            for (String candidate : compatibleRoles()) {
                if (!covered.contains(candidate)) { chosen = candidate; break; }
            }
        }
        if (chosen == null && campSize >= 9) {
            // Campo grande, essenziali coperti: duplicato utile ammesso.
            chosen = compatibleRoles().isEmpty() ? job : compatibleRoles().get(0);
        }
        if (chosen == null) return; // aspetta che si liberi un ruolo essenziale
        role = chosen;
        refreshNameplate();
        announceNearby(level, "<" + family.fullName() + "> Al campo faro' il "
                + roleLabelIt(role) + ".", 32);
        brain.recordOutcome("role", role, true, 0.5);
    }

    private boolean roleCoversCampNeed(String candidate) {
        for (String kind : campNeeds().keySet()) {
            boolean fits = switch (kind) {
                case "legno" -> candidate.equals("taglialegna") || candidate.equals("costruttore");
                case "pietra", "ferro" -> candidate.equals("minatore") || candidate.equals("fabbro");
                case "cibo" -> candidate.equals("contadino") || candidate.equals("cacciatore")
                        || candidate.equals("cuoco");
                case "lana" -> candidate.equals("curatore") || candidate.equals("contadino");
                default -> false;
            };
            if (fits) return true;
        }
        return false;
    }

    /**
     * Routine vera del ruolo (priorita' lavoro 7, sotto progetto 6):
     * attrezzo giusto in mano, lavoro visibile, surplus in cassa via
     * regole stock. Ritorna true se occupa questo think.
     */
    private boolean tickRoleWork(ServerLevel level, long now, boolean far) {
        switch (effectiveRole()) {
            case "taglialegna" -> {
                equipToolFor("log");
                if (countLogs() < 8 && tryMine(level, now, far, "log", "stone")) return true;
            }
            case "minatore" -> {
                equipToolFor("stone");
                if (countItem(Items.COBBLESTONE) < 24
                        && tryMine(level, now, far, "stone", "log")) return true;
            }
            case "contadino" -> {
                if (tickHarvest(level, now)) return true;
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(80)) {
                    nextBuildTick = now + scaledInterval(400, 400);
                    plantSomething(level);
                    return true;
                }
            }
            case "cacciatore" -> {
                if (tickHunt(level, now, far)) return true;
                if (tickHarvest(level, now)) return true;
            }
            case "cuoco" -> {
                if (countRawFood() > 0 && startCookRoutine(level, now)) {
                    tickRoutine(level, now, far);
                    return true;
                }
                if (countItem(Items.WHEAT) >= 3 && now >= benchCooldownTick
                        && startBenchRoutine(level, now)) {
                    tickRoutine(level, now, far);
                    return true;
                }
            }
            case "fabbro" -> {
                if (needsBenchCraft() && now >= benchCooldownTick
                        && startBenchRoutine(level, now)) {
                    tickRoutine(level, now, far);
                    return true;
                }
                if (countItem(Items.COBBLESTONE) < 12
                        && tryMine(level, now, far, "stone", "log")) return true;
            }
            case "custode" -> {
                // Magazzino in ordine: cassa appena c'e' surplus o bisogno.
                if (now >= chestCooldownTick
                        && (hasChestSurplus() || needsChestWithdraw(level))
                        && startChestRoutine(level, now)) {
                    tickRoutine(level, now, far);
                    return true;
                }
            }
            case "curatore" -> {
                if (tickHealCompanion(level, now)) return true;
                if (tickHarvest(level, now)) return true;
            }
            case "guardia" -> {
                equipBestWeapon();
                // Di giorno presidia il cancello/recinto, di notte pattuglia.
                if (home != null && this.blockPosition().distSqr(home) > 49) {
                    moveHome(level, 0.75);
                    return true;
                }
            }
            default -> { return false; }
        }
        return false;
    }

    /** Curatore: va dal compagno ferito/affamato, cibo o erbe vere, cuori. */
    private boolean tickHealCompanion(ServerLevel level, long now) {
        NpcEntity patient = null;
        double bestD = Double.MAX_VALUE;
        for (NpcEntity other : campNpcs(level, 32)) {
            if (other == this || !other.isAlive()) continue;
            if (other.getHealth() >= 14 && other.foodLevel >= 10) continue;
            double d = this.distanceToSqr(other);
            if (d < bestD) { bestD = d; patient = other; }
        }
        if (patient == null) return false;
        lookAtEntity(patient);
        if (bestD > 2.4 * 2.4) {
            navigateToEntity(patient, 0.9, false);
            return true;
        }
        stopNavigation();
        faceToward(patient.getX(), patient.getZ());
        setAnimAction(ANIM_WORK, 40);
        boolean helped = false;
        if (countItem(it.alex.npclife.items.NpcLifeItems.MEDICINAL_HERB) > 0
                && consumeItem(it.alex.npclife.items.NpcLifeItems.MEDICINAL_HERB, 1)) {
            patient.heal(4.0f);
            helped = true;
        } else if (shareFoodWith(patient)) {
            helped = true;
        } else if (countReadyFood() > 1) {
            patient.heal(1.0f);
            helped = true;
        }
        if (helped) {
            hearts(level, patient);
            brain.recordHelp(patient.getUUID(), false, 40);
            announceNearby(level, "<" + family.fullName() + "> Ti curo io, "
                    + patient.family.firstName + ".", 24);
        }
        return true;
    }

    /** Guardia notturna: pattuglia il recinto prima di dormire. */
    private boolean tickNightPatrol(ServerLevel level, long now) {
        if (!"guardia".equals(effectiveRole()) || home == null) return false;
        long dayTime = level.getDayTime() % 24000L;
        if (dayTime >= 18000) return false; // seconda meta' notte: dorme anche lui
        equipBestWeapon();
        int[][] posts = {{0, 7}, {7, 0}, {0, -7}, {-7, 0}};
        int post = (int) ((now / 1200 + Math.floorMod(this.getUUID().hashCode(), 4)) % 4);
        BlockPos target = home.offset(posts[post][0], 0, posts[post][1]);
        if (!chunkLoaded(level, target)) return false;
        if (this.blockPosition().distSqr(target) > 4) {
            navigateTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 0.8, false);
        } else {
            stopNavigation();
            faceToward(home.getX() + 0.5, home.getZ() + 0.5);
        }
        return true;
    }

    // --- Bisogni campo: registro leggero, un incaricato per bisogno ---
    // Se manca legno/pietra/cibo/ferro/lana, si controllano compagni e
    // cassa comune; se nessuno ne ha abbastanza nasce il bisogno campo
    // "prendere X", assegnato a chi e' libero e del ruolo adatto.
    // Priorita': sotto il progetto in corso (6), sopra sociale (9):
    // livello lavoro di ruolo (7). Chi raccoglie deposita in cassa;
    // il bisogno si chiude quando lo stock del campo e' raggiunto.

    private static final class CampNeed {
        UUID assignee;
        long sinceTick;
        /** Stock del campo all'assegnazione/ultimo progresso: se non cresce
         *  entro il timeout l'incarico e' impossibile adesso (es. lana
         *  senza pecore ne' ferro per le cesoie) e fallisce, invece di
         *  tenere l'obiettivo fermo per giorni (prova distante 19/12). */
        int startStock = -1;
        /** >0 = fallito di recente (memoria negativa del campo): niente
         *  riassegnazione ne' obiettivo su questo incarico fino a quel tick. */
        long retryAfterTick = 0;
        CampNeed(UUID assignee, long sinceTick) {
            this.assignee = assignee;
            this.sinceTick = sinceTick;
        }
    }

    /** Timeout incarico senza progresso stock (5 min di gioco). */
    private static final long CAMP_NEED_TIMEOUT_TICKS = 6000;
    /** Lana senza cesoie ne' ferro per farle: impossibile da subito,
     *  timeout corto (2 min) poi si passa ad altro lavoro. */
    private static final long CAMP_NEED_WOOL_NO_TOOLS_TIMEOUT = 2400;
    /** Memoria negativa: mezzo giorno prima di riprovare un incarico fallito. */
    private static final long CAMP_NEED_RETRY_COOLDOWN = 12000;

    private boolean campNeedOnCooldown(String kind, long now) {
        CampNeed need = campNeeds().get(kind);
        return need != null && need.retryAfterTick > now;
    }

    /** Incarico campo gia' assegnato a un compagno (non a me). */
    private boolean campNeedTakenByOther(String kind) {
        CampNeed need = campNeeds().get(kind);
        return need != null && !this.getUUID().equals(need.assignee);
    }

    /** Registro in memoria per campo (chiave: dimensione+centro). L'incarico
     *  del singolo NPC e' anche in NBT, cosi' sopravvive al reload. */
    private static final Map<String, Map<String, CampNeed>> CAMP_NEEDS = new HashMap<>();

    /** Bacheca prenotazioni/incarichi per campo (STRUTTURA_INTELLIGENZA):
     *  slot esclusivi con scadenza per cassa/banco/bersaglio, cosi' due
     *  NPC non partono insieme sullo stesso posto. In memoria: le lease
     *  scadono da sole, al reload si ricreano (letti restano in registry). */
    private static final Map<String, ReservationBoard> BOARDS = new HashMap<>();

    private ReservationBoard board() {
        return BOARDS.computeIfAbsent(campNeedKey(), k -> new ReservationBoard());
    }

    private String campNeedKey() {
        return home == null ? "" : this.level().dimension().location()
                + "@" + home.getX() + "," + home.getY() + "," + home.getZ();
    }

    private Map<String, CampNeed> campNeeds() {
        return CAMP_NEEDS.computeIfAbsent(campNeedKey(), k -> new HashMap<>());
    }

    private int campNeedTarget(String kind) {
        if ("costruzione".equals(kind)) return 1; // una casa finita chiude il bisogno
        // Scorte-obiettivo unificate (StandingOrders): cibo = 3 giorni
        // per persona, non piu' 12 fissi per campi di ogni taglia.
        int pop = 1;
        if (level() instanceof ServerLevel sl && home != null) {
            pop = Math.max(1, (int) campNpcs(sl, 40).stream()
                    .filter(o -> o.isAlive() && o.home != null
                            && o.home.distSqr(home) <= 16).count());
        }
        return StandingOrders.legacyCampNeedTarget(kind, pop,
                StandingOrders.Config.defaults());
    }

    private static String campNeedLabel(String kind) {
        return switch (kind) {
            case "legno" -> "legno";
            case "pietra" -> "pietra";
            case "cibo" -> "cibo";
            case "ferro" -> "ferro";
            case "lana" -> "lana per i letti";
            case "costruzione" -> "la casa";
            default -> kind;
        };
    }

    /** Stock vero del campo: cassa comune + inventari dei compagni. */
    private int campStock(ServerLevel level, String kind) {
        int total = 0;
        BlockPos chestPos = findCampChest(level);
        if (chestPos != null && level.getBlockEntity(chestPos)
                instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
            total += switch (kind) {
                case "legno" -> chestCount(chest, Items.OAK_PLANKS)
                        + chestCount(chest, Items.OAK_LOG) * 4;
                case "pietra" -> chestCount(chest, Items.COBBLESTONE);
                case "cibo" -> chestCount(chest, Items.BREAD)
                        + chestCount(chest, Items.SWEET_BERRIES)
                        + chestCount(chest, Items.APPLE);
                case "ferro" -> chestCount(chest, Items.IRON_INGOT)
                        + chestCount(chest, Items.RAW_IRON);
                case "lana" -> chestCount(chest, Items.WHITE_WOOL)
                        + chestCount(chest, Items.WHITE_BED) * 3;
                default -> 0; // costruzione: stock = case, sotto
            };
        }
        for (NpcEntity other : campNpcs(level, 40)) {
            if (!other.isAlive() || other.home == null
                    || other.home.distSqr(home) > 16) continue;
            total += switch (kind) {
                case "legno" -> other.countItem(Items.OAK_PLANKS) + other.countLogs() * 4;
                case "pietra" -> other.countItem(Items.COBBLESTONE);
                case "cibo" -> other.countFood();
                case "ferro" -> other.countItem(Items.IRON_INGOT)
                        + other.countItem(Items.RAW_IRON);
                case "lana" -> other.countItem(Items.WHITE_WOOL)
                        + other.countItem(Items.WHITE_BED) * 3;
                case "costruzione" -> 0; // max case calcolato a parte sotto
                default -> 0;
            };
            if ("costruzione".equals(kind)) {
                total = Math.max(total, other.housesBuilt);
            }
        }
        return total;
    }

    /** Progresso vero dell'incarico per il timeout: per costruzione i
     *  blocchi piazzati (la casa finita arriva dopo ~96 step, lo stock
     *  case resterebbe 0 e il timeout ucciderebbe il cantiere). */
    private int campNeedProgress(ServerLevel level, String kind) {
        if (!"costruzione".equals(kind)) return campStock(level, kind);
        int placed = 0;
        for (NpcEntity other : campNpcs(level, 40)) {
            if (other.isAlive() && other.home != null
                    && other.home.distSqr(home) <= 16) {
                placed += (int) Math.min(Integer.MAX_VALUE, other.metrics.blocksPlaced);
            }
        }
        return placed;
    }

    private boolean campNeedRoleFits(String kind) {
        String r = effectiveRole();
        return switch (kind) {
            case "legno" -> r.equals("taglialegna") || r.equals("costruttore")
                    || r.equals("raccoglitore") || r.equals("mercante");
            case "pietra", "ferro" -> r.equals("minatore") || r.equals("fabbro")
                    || r.equals("raccoglitore") || r.equals("esploratore");
            case "cibo" -> r.equals("contadino") || r.equals("cacciatore")
                    || r.equals("cuoco") || r.equals("raccoglitore") || r.equals("mercante");
            case "lana" -> r.equals("curatore") || r.equals("contadino")
                    || r.equals("raccoglitore") || r.equals("mercante");
            case "costruzione" -> BuildRules.canClaimConstruction(job);
            default -> false;
        };
    }

    private Item campNeedDepositItem() {
        return switch (campNeedKind) {
            case "legno" -> Items.OAK_LOG;
            case "pietra" -> Items.COBBLESTONE;
            case "cibo" -> Items.BREAD;
            case "ferro" -> Items.RAW_IRON;
            case "lana" -> Items.WHITE_WOOL;
            default -> null;
        };
    }

    private boolean campNeedCarryingEnough() {
        // Terra da cava fallback: 8 blocchi = viaggio in cassa sensato.
        if (countItem(Items.DIRT) >= 8
                && (campNeedKind.equals("legno") || campNeedKind.equals("pietra")
                        || campNeedKind.equals("ferro"))) return true;
        return switch (campNeedKind) {
            case "legno" -> countLogs() >= 4;
            case "pietra" -> countItem(Items.COBBLESTONE) >= 12;
            case "cibo" -> countItem(Items.BREAD) + countItem(Items.SWEET_BERRIES) >= 4;
            case "ferro" -> countItem(Items.RAW_IRON) + countItem(Items.IRON_INGOT) >= 2;
            case "lana" -> countItem(Items.WHITE_WOOL) >= 3;
            default -> false;
        };
    }

    /**
     * Controllo bisogni campo (ogni ~30s sfalsato) + esecuzione incarico.
     * Ritorna true se l'incarico occupa questo think.
     */
    private boolean tickCampNeed(ServerLevel level, long now, boolean far) {
        if (home == null || family.stage().isMinor()) return false;
        if (now >= nextCampNeedCheckTick) {
            nextCampNeedCheckTick = now + 600 + this.random.nextInt(300);
            reviewCampNeeds(level, now);
        }
        if (campNeedKind.isEmpty()) return false;
        // Incarico non piu' mio (riassegnato/chiuso): lascia perdere.
        CampNeed mine = campNeeds().get(campNeedKind);
        if (mine == null || !this.getUUID().equals(mine.assignee)) {
            campNeedKind = "";
            return false;
        }
        // Raccolto abbastanza: deposita in cassa (routine visibile).
        if (campNeedCarryingEnough() && now >= chestCooldownTick
                && startChestRoutine(level, now)) {
            tickRoutine(level, now, far);
            return true;
        }
        // Raccolta vera secondo il bisogno.
        switch (campNeedKind) {
            case "legno" -> {
                if (tryMine(level, now, far, "log", "stone")) return true;
                if (tryMineKind(level, now, far, "terra")) return true;
            }
            case "pietra", "ferro" -> {
                if (tryMine(level, now, far, "stone", "log")) return true;
                // Pianura senza pietra esposta/alberi (prova distante
                // rotti=0): cava di terra superficiale fuori recinto,
                // materiale vero per sentieri/riempimenti, poi deposito.
                // Lavoro semplice anti-idle, non un buco profondo.
                if (tryMineKind(level, now, far, "terra")) return true;
            }
            case "cibo" -> {
                if (countRawFood() > 0 && startCookRoutine(level, now)) {
                    tickRoutine(level, now, far);
                    return true;
                }
                if (tickHunt(level, now, far)) return true;
                if (tickHarvest(level, now)) return true;
                collectNearbyDrops(level);
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(80)) {
                    nextBuildTick = now + scaledInterval(400, 400);
                    plantSomething(level);
                    return true;
                }
                // Niente prede/colture ora: non vagare monopolizzando il
                // think fino al timeout (prova 22/12, rotti=0). Ricadi nel
                // lavoro di ruolo/mestiere, che raccoglie materiali veri;
                // caccia e raccolta riprovano coi loro throttle.
                return false;
            }
            case "lana" -> {
                if (tickShearSheep(level, now)) return true;
            }
            case "costruzione" -> {
                // Sessione cantiere: gia' tentata in maybeStartRoutine
                // prima di qui. Se mancano assi: banco coi tronchi, o
                // legna per se' (niente deposito totale: i tronchi del
                // costruttore diventano assi, keep cassa 4).
                if (countLogs() >= 1 && countItem(Items.OAK_PLANKS) < benchPlankGoal()
                        && now >= benchCooldownTick
                        && startBenchRoutine(level, now)) {
                    tickRoutine(level, now, far);
                    return true;
                }
                if (tryMine(level, now, far, "log", "stone")) return true;
                return false; // ricadi nel lavoro di mestiere
            }
            default -> { campNeedKind = ""; return false; }
        }
        return false;
    }

    /** Apre/chiude bisogni e si assegna se libero e adatto (uno per bisogno). */
    private void reviewCampNeeds(ServerLevel level, long now) {
        Map<String, CampNeed> needs = campNeeds();
        String[] kinds = {"legno", "pietra", "cibo", "ferro", "lana", "costruzione"};
        for (String kind : kinds) {
            int stock = campStock(level, kind);
            int target = campNeedTarget(kind);
            CampNeed need = needs.get(kind);
            if (stock >= target) {
                if (need != null) {
                    needs.remove(kind);
                    CampRegistry.Camp lc = homeCamp(level);
                    if (lc != null && need.assignee != null) {
                        lc.leaderBoard.reportSuccess(need.assignee, kind);
                    }
                    if (kind.equals(campNeedKind)) {
                        campNeedKind = "";
                        announceNearby(level, "<" + family.fullName() + "> "
                                + campNeedLabel(kind) + " a posto per il campo.", 32);
                    }
                }
                continue;
            }
            // Costruzione nasce anche a case=0 (target 1: target/2=0 la
            // bloccherebbe per sempre), ma solo se c'e' un costruttore.
            if (kind.equals("costruzione") && need == null
                    && !BuildRules.canClaimConstruction(job)) continue;
            if (!kind.equals("costruzione")
                    && stock >= target / 2 && need == null) continue; // nasce solo se manca davvero
            if (need != null && need.retryAfterTick > now) {
                continue; // fallito di recente: memoria negativa, si riprova dopo
            }
            if (need != null && need.retryAfterTick > 0) {
                needs.remove(kind); // cooldown scaduto: incarico di nuovo libero
                need = null;
            }
            if (need != null) {
                NpcEntity assignee = findNpc(level, need.assignee);
                boolean stale = assignee == null || !assignee.isAlive()
                        || !kind.equals(assignee.campNeedKind);
                if (!stale) {
                    // Progresso vero: stock cresciuto -> timeout riparte
                    // (costruzione: blocchi piazzati, vedi campNeedProgress).
                    int progress = campNeedProgress(level, kind);
                    if (need.startStock < 0 || progress > need.startStock) {
                        need.startStock = progress;
                        need.sinceTick = now;
                        continue;
                    }
                    long timeout = CAMP_NEED_TIMEOUT_TICKS;
                    if (kind.equals("lana")
                            && assignee.countItem(Items.SHEARS) == 0
                            && campStock(level, "ferro") < 2) {
                        timeout = CAMP_NEED_WOOL_NO_TOOLS_TIMEOUT;
                    }
                    if (now - need.sinceTick <= timeout) continue;
                    // Impossibile adesso: fallisce, memoria negativa per il
                    // campo, incaricato libero per obiettivo successivo /
                    // lavoro semplice. Niente idle con incarico fantasma.
                    CampRegistry.Camp lc2 = homeCamp(level);
                    if (lc2 != null) {
                        lc2.leaderBoard.reportFailure(assignee.getUUID(), kind,
                                "timeout senza progresso");
                    }
                    need.assignee = null;
                    need.retryAfterTick = now + CAMP_NEED_RETRY_COOLDOWN;
                    assignee.campNeedKind = "";
                    assignee.brain.recordOutcome("gather", kind, false, 0.5);
                    if (kind.equals("lana") && assignee.home != null) {
                        // Memoria negativa spaziale: qui intorno pecore/lana
                        // non si sono trovate adesso.
                        assignee.brain.spatial().recordFailureAt(
                                SpatialMemory.PlaceKind.ANIMAL,
                                assignee.home.getX(), assignee.home.getY(),
                                assignee.home.getZ(), SpatialMemory.DETAIL_SHEEP);
                    }
                    assignee.announceNearby(level, "<" + assignee.family.fullName()
                            + "> " + campNeedLabel(kind)
                            + " non si trova adesso: faccio altro e riprovo dopo.", 32);
                    continue;
                }
                needs.remove(kind);
                need = null;
            }
            // Libero e ruolo adatto: prendo io l'incarico (sotto il
            // progetto in corso: se sto costruendo, non mi assegno).
            if (campNeedKind.isEmpty() && routinePhase == ROUTINE_NONE
                    && mineTarget == null
                    && (buildLot == null || kind.equals("costruzione"))
                    && !leaderActing
                    && campNeedRoleFits(kind)) {
                needs.put(kind, new CampNeed(this.getUUID(), now));
                campNeedKind = kind;
                announceNearby(level, "<" + family.fullName() + "> Ci serve "
                        + campNeedLabel(kind) + " al campo: vado io.", 32);
                setAnimAction(ANIM_WAVE, 36);
            } else if (kind.equals(campNeedKind)) {
                // Incarico mio da NBT dopo reload: riregistra senza duplicare.
                needs.put(kind, new CampNeed(this.getUUID(), now));
            }
        }
    }

    /** Tosatura vera: cesoie in mano, pecora pronta vicina, lana a terra. */
    private boolean tickShearSheep(ServerLevel level, long now) {
        if (countItem(Items.SHEARS) == 0
                && !this.getMainHandItem().is(Items.SHEARS)) {
            return false; // prima le cesoie al banco (needsBenchCraft)
        }
        net.minecraft.world.entity.animal.Sheep sheep = null;
        net.minecraft.world.entity.animal.Sheep anySheep = null;
        int sheepCount = 0;
        double bestD = Double.MAX_VALUE;
        for (net.minecraft.world.entity.animal.Sheep candidate
                : level.getEntitiesOfClass(net.minecraft.world.entity.animal.Sheep.class,
                        this.getBoundingBox().inflate(48))) {
            if (!candidate.isAlive() || candidate.isBaby()) continue;
            sheepCount++;
            if (anySheep == null) anySheep = candidate;
            if (!candidate.readyForShearing()) continue;
            double d = this.distanceToSqr(candidate);
            if (d < bestD) { bestD = d; sheep = candidate; }
        }
        // Luogo pecore/lana registrato e condiviso in bacheca (throttle):
        // i compagni imparano dove tosare invece di cercare a caso.
        if (anySheep != null && now >= lastSheepRecordTick) {
            lastSheepRecordTick = now + 1200;
            rememberSpatial(level, SpatialMemory.PlaceKind.ANIMAL,
                    anySheep.blockPosition(), anySheep.blockPosition(),
                    SpatialMemory.DETAIL_SHEEP, sheepCount, true);
        }
        if (sheep == null) {
            // Nessuna pronta qui: torna al posto pecore noto (proprio o
            // dei compagni) prima di vagare; se li' non c'e' piu' nessuna
            // pecora, il ricordo si indebolisce.
            SpatialMemory.Place knownSheep = bestKnownPlace(level,
                    SpatialMemory.PlaceKind.ANIMAL, SpatialMemory.DETAIL_SHEEP, 96);
            if (knownSheep != null) {
                double distSqr = Math.pow(knownSheep.goalX() + 0.5 - this.getX(), 2)
                        + Math.pow(knownSheep.goalZ() + 0.5 - this.getZ(), 2);
                if (distSqr > 100.0) {
                    navigateTo(knownSheep.goalX() + 0.5, knownSheep.goalY(),
                            knownSheep.goalZ() + 0.5, 0.85, false);
                    return true;
                }
                if (anySheep == null) {
                    invalidateSpatialPlace(level, SpatialMemory.PlaceKind.ANIMAL,
                            new BlockPos(knownSheep.x(), knownSheep.y(), knownSheep.z()),
                            SpatialMemory.DETAIL_SHEEP);
                }
            }
            wanderNear(home, 24, 0.65);
            return true;
        }
        if (bestD > 2.2 * 2.2) {
            navigateToEntity(sheep, 0.85, false);
            return true;
        }
        stopNavigation();
        faceToward(sheep.getX(), sheep.getZ());
        equipFromInventory(EquipmentSlot.MAINHAND, Items.SHEARS);
        this.swing(InteractionHand.MAIN_HAND);
        setAnimAction(ANIM_WORK, 36);
        sheep.shear(net.minecraft.sounds.SoundSource.PLAYERS);
        pendingCollectUntilTick = now + 15;
        rememberSpatial(level, SpatialMemory.PlaceKind.ANIMAL,
                sheep.blockPosition(), sheep.blockPosition(),
                SpatialMemory.DETAIL_SHEEP, Math.max(1, sheepCount), true);
        brain.recordOutcome("gather", "lana", true, 0.6);
        return true;
    }

    /**
     * Migrazione leggera in uscita: raramente, di giorno e solo se il campo
     * resta abitato, un NPC decide di partire. Cammina davvero via dal campo
     * e sparisce solo quando e' lontano (o dopo timeout): niente teleport,
     * niente renderizzazione del viaggio lontano. Potra' "riapparire" come
     * viandante in arrivo in un altro campo (CampManager.maybeArrival).
     */
    private void maybeDecideMigration(ServerLevel level, long now) {
        if (now < nextMigrationCheckTick) return;
        nextMigrationCheckTick = now + 24000 + this.random.nextInt(24000); // ~1 controllo al giorno
        long dayTime = level.getDayTime() % 24000L;
        if (dayTime > 6000) return; // parte solo al mattino
        if (isPreDiscoverySlow()) return; // il campo ignoto non si svuota prima della scoperta
        if (family.stage().isMinor() || family.hasPartner()
                || family.isGrieving(now) || hasMinorChild(level)) return;
        if (economyData.ownedBusinessId != null || economyData.isEmployed()) return;
        if (this.random.nextDouble() > NpcLifeConfig.migrationChance) return;
        long population = level.getEntitiesOfClass(NpcEntity.class,
                this.getBoundingBox().inflate(48)).size();
        if (population <= 3) return; // il campo non resta vuoto
        migrating = true;
        migrateStartTick = now;
        double dx = this.getX() - home.getX(), dz = this.getZ() - home.getZ();
        migrateAngle = dx * dx + dz * dz > 16
                ? Math.atan2(dz, dx) : this.random.nextDouble() * Math.PI * 2;
        Player player = level.getNearestPlayer(this, 16.0);
        if (player != null) {
            player.sendSystemMessage(Component.literal(
                    "<" + this.getDisplayName().getString() + "> Ho deciso di partire: "
                            + "vado a cercare un nuovo posto dove vivere. Addio!"));
        }
    }

    /**
     * Cammina via a piccoli passi (14 blocchi) solo dentro chunk gia' caricati:
     * mai getHeight/pathfinding verso terreno da generare. Al confine del mondo
     * caricato si ferma; sparisce (discard) solo se nessun player lo sta guardando.
     * Timeout persistito in NBT (migrateStartTick): sopravvive al reload.
     */
    private void tickMigration(ServerLevel level, long now) {
        if (migrateStartTick < 0) migrateStartTick = now;
        if (Double.isNaN(migrateAngle)) migrateAngle = this.random.nextDouble() * Math.PI * 2;
        double distSqr = this.blockPosition().distSqr(home);
        Player watcher = level.getNearestPlayer(this, 64.0);
        boolean watched = watcher != null
                && (this.distanceToSqr(watcher) < 24 * 24 || this.hasLineOfSight(watcher));
        if ((distSqr > 96 * 96 || now - migrateStartTick > 12000) && !watched) {
            CampRegistry.get(level).recordDeadNpc(this.getUUID(), level.getDayTime() / 24000L);
            this.discard(); // lontano e non a vista: il viaggio continua fuori scena
            return;
        }
        if (swimAction != WaterNavigation.SwimAction.NONE || this.isInWater()
                || boatPhase != BOAT_PHASE_NONE) return;
        if (!this.getNavigation().isDone()) return;
        if (distSqr > 256) { // mantieni la rotta in allontanamento da casa
            migrateAngle = Math.atan2(this.getZ() - home.getZ(), this.getX() - home.getX());
        }
        int stepX = (int) Math.floor(this.getX() + Math.cos(migrateAngle) * 14);
        int stepZ = (int) Math.floor(this.getZ() + Math.sin(migrateAngle) * 14);
        int midX = (int) Math.floor(this.getX() + Math.cos(migrateAngle) * 7);
        int midZ = (int) Math.floor(this.getZ() + Math.sin(migrateAngle) * 7);
        if (!chunkLoaded(level, stepX, stepZ) || !chunkLoaded(level, midX, midZ)) {
            stopNavigation(); // confine terreno generato: fermo, non genera chunk
            if (!watched) {
                CampRegistry.get(level).recordDeadNpc(this.getUUID(), level.getDayTime() / 24000L);
                this.discard();
            }
            return;
        }
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, stepX, stepZ);
        navigateTo(stepX + 0.5, y, stepZ + 0.5, 0.8, false); // passo da viaggio, costante
    }

    // ================= Azioni player-like =================

    /**
     * Mangia dal proprio inventario se ha fame o e' ferito. Il cibo vero
     * (stack estratto dall'inventario, non una copia) va in mano per la
     * durata della posa ANIM_EAT; l'attrezzo precedente torna in inventario
     * e viene rimesso in mano da finishEating(). Fame/cura restano
     * applicate subito come prima: cambia solo la parte visibile.
     */
    private boolean tryEat(long now) {
        if (eatFoodItem != null) return true; // sta gia' mangiando: occupa il think
        if (foodLevel > 12 && this.getHealth() > 14) return false;
        Item[] foods = {Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                Items.SWEET_BERRIES, Items.CARROT, Items.BAKED_POTATO};
        for (Item food : foods) {
            ItemStack foodStack = extractFromInventory(food);
            if (foodStack.isEmpty()) continue;
            ItemStack prevHand = this.getMainHandItem().copy();
            this.setItemSlot(EquipmentSlot.MAINHAND, foodStack);
            if (!prevHand.isEmpty()) addOrDrop(prevHand);
            eatFoodItem = food;
            eatPrevHandItem = prevHand.isEmpty() ? null : prevHand.getItem();
            eatRestoreTick = now + 34;
            foodLevel = Math.min(20, foodLevel + 6);
            this.heal(2.0f);
            this.playSound(SoundEvents.GENERIC_EAT, 0.8f, 1.0f);
            setAnimAction(ANIM_EAT, 34);
            return true;
        }
        return false;
    }

    /**
     * Fine pasto: il cibo in mano e' consumato (slot svuotato). Se nel
     * frattempo un'altra azione ha rimesso un attrezzo in mano, il cibo
     * preservato in inventario viene consumato da li': niente cibo gratis
     * ne' duplicato. Poi rimette in mano l'attrezzo precedente se serve.
     */
    private void finishEating() {
        if (eatFoodItem == null) return;
        if (!this.level().isClientSide()) lastMealTick = this.level().getGameTime();
        Item food = eatFoodItem;
        Item prevHand = eatPrevHandItem;
        eatFoodItem = null;
        eatPrevHandItem = null;
        if (this.getMainHandItem().is(food)) {
            this.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        } else {
            consumeItem(food, 1);
        }
        if (prevHand != null && !this.getMainHandItem().is(prevHand)) {
            equipFromInventory(EquipmentSlot.MAINHAND, prevHand);
        }
    }

    /**
     * Raccoglie drop a terra vicini nel proprio inventario (come un player),
     * rispettando pickup delay e proprietario (Owner in NBT) e senza mai
     * prendere smeraldi: quelli sono valuta del player/portafoglio, non loot.
     */
    private void collectNearbyDrops(ServerLevel level) {
        for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class,
                this.getBoundingBox().inflate(3.5))) {
            ItemStack stack = drop.getItem();
            if (stack.isEmpty() || stack.is(Items.EMERALD)) continue;
            if (drop.hasPickUpDelay()) continue; // niente serializzazione NBT per questo
            CompoundTag tag = drop.saveWithoutId(new CompoundTag());
            if (tag.getShort("PickupDelay") > 0) continue; // appena caduto: non ancora raccoglibile
            if (tag.hasUUID("Owner") && !this.getUUID().equals(tag.getUUID("Owner"))) continue;
            // Inserimento parziale: il resto resta a terra.
            ItemStack leftover = inventory.addItem(stack.copy());
            if (leftover.isEmpty()) {
                drop.discard();
            } else if (leftover.getCount() < stack.getCount()) {
                drop.setItem(leftover);
            }
        }
    }

    /** Miglior arma posseduta (mano o inventario); la equipaggia se serve. Tier 0 = nessuna. */
    private int equipBestWeapon() {
        Item[] tiers = {Items.DIAMOND_SWORD, Items.IRON_SWORD, Items.DIAMOND_AXE,
                Items.STONE_SWORD, Items.IRON_AXE, Items.WOODEN_SWORD,
                Items.STONE_AXE, Items.WOODEN_AXE};
        for (int i = 0; i < tiers.length; i++) {
            if (this.getMainHandItem().is(tiers[i])) return tiers.length - i;
            if (equipFromInventory(EquipmentSlot.MAINHAND, tiers[i])) return tiers.length - i;
        }
        return 0;
    }

    private boolean hasShieldReady() {
        if (this.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD)) return true;
        return equipFromInventory(EquipmentSlot.OFFHAND, Items.SHIELD);
    }

    /** LOS vera tra due punti (collider): il test che conta contro le frecce. */
    private boolean losClear(ServerLevel level, Vec3 from, Vec3 to) {
        BlockHitResult hit = level.clip(new ClipContext(from, to,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        return hit.getType() == BlockHitResult.Type.MISS;
    }

    /** Riparo: candidato raggiungibile fuori LOS della minaccia, luce, verso casa. Cache 100 tick. */
    private BlockPos findShelter(ServerLevel level, Monster threat, long now) {
        if (shelterPos != null && now < shelterUntilTick
                && threat.getUUID().equals(shelterThreatId)) return shelterPos;
        BlockPos bestPos = null;
        double bestScore = -1e18;
        List<BlockPos> candidates = new ArrayList<>();
        BlockPos base = home != null ? home : this.blockPosition();
        for (int r : new int[]{3, 6, 9}) {
            for (int a = 0; a < 8; a++) {
                int x = base.getX() + (int) Math.round(Math.cos(a * Math.PI / 4) * r);
                int z = base.getZ() + (int) Math.round(Math.sin(a * Math.PI / 4) * r);
                if (!chunkLoaded(level, x, z)) continue;
                int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                candidates.add(new BlockPos(x, y, z));
            }
        }
        candidates.add(this.blockPosition());
        for (BlockPos cand : candidates) {
            if (!chunkLoaded(level, cand)) continue;
            if (!level.getBlockState(cand).getCollisionShape(level, cand).isEmpty()) continue;
            if (!level.getBlockState(cand.above()).getCollisionShape(level, cand.above()).isEmpty()) continue;
            if (level.getBlockState(cand.below()).getCollisionShape(level, cand.below()).isEmpty()) continue;
            boolean hidden = !losClear(level, threat.getEyePosition(),
                    Vec3.atCenterOf(cand).add(0, 0.6, 0));
            int light = level.getBrightness(LightLayer.BLOCK, cand);
            double score = (hidden ? 100 : 0) + light * 2.0
                    + Math.min(20, Math.sqrt(cand.distSqr(threat.blockPosition()))) * 1.5
                    - Math.sqrt(cand.distSqr(this.blockPosition())) * 2.0
                    - (home == null ? 0 : Math.sqrt(cand.distSqr(home)) * 0.5);
            if (score > bestScore) { bestScore = score; bestPos = cand; }
        }
        shelterPos = bestPos;
        shelterThreatId = threat.getUUID();
        shelterUntilTick = now + 100;
        return bestPos;
    }

    /** Va al riparo (o fugge pesando via-da-minaccia + verso casa). True se occupa il tick. */
    private boolean shelterFrom(ServerLevel level, Monster threat, long now) {
        BlockPos shelter = findShelter(level, threat, now);
        if (shelter != null) {
            if (this.blockPosition().distSqr(shelter) <= 2
                    && !losClear(level, threat.getEyePosition(), this.getEyePosition())) {
                stopNavigation(); // gia' nascosto: resta, mangia/cura qui
                return false;
            }
            navigateTo(shelter.getX() + 0.5, shelter.getY(), shelter.getZ() + 0.5, 1.15, true);
            return true;
        }
        fleeFrom(level, threat);
        return true;
    }

    /** Allarme ai compagni del campo (max 1 ogni 100 tick): rivalutano da soli. */
    private void raiseAlert(ServerLevel level, Monster threat, long now) {
        if (now < alertCooldownTick) return;
        alertCooldownTick = now + 100;
        for (NpcEntity ally : campNpcs(level, 24)) {
            if (ally == this || !ally.isAlive()) continue;
            ally.nextCombatScanTick = 0;
            ally.combatThreatId = threat.getUUID();
            ally.combatUntilTick = now + 200;
        }
    }

    /** Compagno: stesso campo, famiglia o player. Mai un bersaglio. */
    private boolean isAlly(net.minecraft.world.entity.Entity e) {
        if (e instanceof Player) return true;
        if (!(e instanceof NpcEntity other)) return false;
        if (other == this) return true;
        UUID id = other.getUUID();
        if (id.equals(family.partnerId) || id.equals(family.parentIds[0])
                || id.equals(family.parentIds[1]) || family.childIds.contains(id)) return true;
        return home != null && other.home != null && other.home.distSqr(home) <= 16;
    }

    @Override
    public boolean canAttack(net.minecraft.world.entity.LivingEntity target) {
        return target instanceof Monster && target.isAlive() && !isAlly(target);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // Niente friendly fire: colpo di un compagno = errore, danno
        // annullato, nessuna ritorsione a catena, scuse dell'aggressore.
        // Solo colpi senza motivo: se c'e' odio/offesa accumulata
        // (affinita' molto negativa) il conflitto resta possibile.
        if (!this.level().isClientSide() && source.getEntity() instanceof NpcEntity attacker
                && isAlly(attacker)
                && !it.alex.npclife.social.ConflictRules.hasMotive(
                        attacker.affinity.get(this.getUUID()), false)) {
            this.setLastHurtByMob(null);
            attacker.combatThreatId = null;
            long now = this.level().getGameTime();
            if (now - attacker.lastApologyTick > 1200) {
                attacker.lastApologyTick = now;
                attacker.announceNearby((ServerLevel) this.level(),
                        "<" + attacker.family.fullName() + "> Scusa, non volevo colpirti!", 24);
            }
            return false;
        }
        boolean ok = super.hurt(source, amount);
        if (ok && !this.level().isClientSide() && sleepingInBed) {
            wakeUp((ServerLevel) this.level(), this.level().getGameTime());
        }
        if (ok && !this.level().isClientSide() && source.getEntity() == null) {
            // Danno ambientale (fuoco/lava/caduta): punishment, impara il luogo.
            brain.recordDanger(this.blockPosition(), 0.9);
            brain.recordOutcome("avoid", "hazard", false, 0.8);
            this.clearFire();
        }
        if (ok && !this.level().isClientSide() && source.getEntity() instanceof Monster m) {
            ServerLevel level = (ServerLevel) this.level();
            long now = level.getGameTime();
            combatThreatId = m.getUUID();
            combatUntilTick = now + 200;
            nextCombatScanTick = 0;
            if (eatFoodItem != null) finishEating(); // niente pasto in campo aperto sotto tiro
            equipBestWeapon();
            brain.recordDanger(m.blockPosition(), 0.85);
            raiseAlert(level, m, now);
        }
        return ok;
    }

    /** Riflesso anti-arciere: strafe diagonale, inversione dopo il rilascio; scudo se carica. */
    private void tickCombatReflex(ServerLevel level, long now) {
        var e = level.getEntity(combatThreatId);
        if (!(e instanceof Monster threat) || !threat.isAlive()
                || this.distanceToSqr(threat) > 20 * 20) {
            combatThreatId = null;
            return;
        }
        if (!(threat instanceof AbstractSkeleton) || family.stage().isMinor()) return;
        if (!losClear(level, threat.getEyePosition(), this.getEyePosition())) return;
        double dist = Math.sqrt(this.distanceToSqr(threat));
        if (dist < 3 || dist > 18) return;
        boolean drawing = threat.isUsingItem();
        if (threatWasDrawing && !drawing) { // freccia partita: cambia lato subito
            strafeSign = -strafeSign;
            nextStrafeFlipTick = now + 12 + this.random.nextInt(8);
        }
        threatWasDrawing = drawing;
        if (drawing && hasShieldReady()) {
            faceToward(threat.getX(), threat.getZ());
            if (!this.isUsingItem()) this.startUsingItem(InteractionHand.OFF_HAND);
        } else if (this.isUsingItem() && this.getUsedItemHand() == InteractionHand.OFF_HAND) {
            this.stopUsingItem();
        }
        if (now >= nextStrafeFlipTick) {
            strafeSign = -strafeSign;
            nextStrafeFlipTick = now + 12 + this.random.nextInt(8);
        }
        Vec3 toThreat = threat.position().subtract(this.position());
        double len = Math.max(0.1, Math.sqrt(toThreat.x * toThreat.x + toThreat.z * toThreat.z));
        Vec3 fwd = new Vec3(toThreat.x / len, 0, toThreat.z / len);
        Vec3 side = new Vec3(-fwd.z, 0, fwd.x).scale(strafeSign);
        // Armato e in salute: avanza a zigzag; altrimenti arretra a zigzag verso riparo/casa.
        boolean advance = equipBestWeapon() > 0 && this.getHealth() > 8
                && family.stage().canFight && !family.stage().isMinor();
        Vec3 wp = this.position().add(fwd.scale(advance ? 3.0 : -2.0)).add(side.scale(2.4));
        int wx = (int) Math.floor(wp.x), wz = (int) Math.floor(wp.z);
        if (!chunkLoaded(level, wx, wz)) return;
        int wy = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz);
        if (Math.abs(wy - this.blockPosition().getY()) > 3) return; // niente burroni
        if (!level.getFluidState(new BlockPos(wx, wy, wz)).isEmpty()) return;
        navigateToForced(wx + 0.5, wy, wz + 0.5, 1.12);
    }

    /**
     * Difesa giro1: niente provocazione di mostri di passaggio, arma vera
     * dall'inventario, riparo con LOS invece del centro campo, strafe
     * anti-arciere nel riflesso, allarme ai compagni, isteresi ritirata.
     */
    private boolean allyInMeleeLine(ServerLevel level, Monster hostile) {
        Vec3 from = this.getEyePosition();
        Vec3 to = hostile.getEyePosition();
        double hostileDist = from.distanceTo(to);
        for (NpcEntity ally : campNpcs(level, 8)) {
            if (ally == this || !ally.isAlive()) continue;
            Vec3 c = ally.position().add(0, 0.9, 0);
            Vec3 ab = to.subtract(from);
            double t = ab.lengthSqr() == 0 ? 0
                    : Math.max(0, Math.min(1, c.subtract(from).dot(ab) / ab.lengthSqr()));
            Vec3 closest = from.add(ab.scale(t));
            if (t > 0.1 && t < 0.95 && closest.distanceTo(c) < 0.7
                    && from.distanceTo(c) < hostileDist) return true;
        }
        return false;
    }

    private boolean tickCombat(ServerLevel level, long now) {
        if (now < nextCombatScanTick) return false;
        nextCombatScanTick = now + 10;
        Monster hostile = null;
        Creeper creeper = null;
        double best = 16 * 16, bestCreeper = 10 * 10;
        boolean targetingMe = false, targetingAlly = false;
        int hostileCount = 0, rangedCount = 0;
        // Phantom e volanti: non si combatte allo scoperto, rifugio sotto tetto.
        for (net.minecraft.world.entity.monster.Phantom ph : level.getEntitiesOfClass(
                net.minecraft.world.entity.monster.Phantom.class, this.getBoundingBox().inflate(24))) {
            if (ph.isAlive() && home != null) {
                BlockPos shelter = home.offset(0, 0, -5);
                navigateTo(shelter.getX() + 0.5, shelter.getY(), shelter.getZ() + 0.5, 1.1, true);
                brain.recordDanger(ph.blockPosition(), 0.8);
                return true;
            }
        }
        for (Monster m : level.getEntitiesOfClass(Monster.class, this.getBoundingBox().inflate(16))) {
            double d = this.distanceToSqr(m);
            if (d < best) { best = d; hostile = m; }
            if (m instanceof Creeper c && d < bestCreeper) { bestCreeper = d; creeper = c; }
            if (m.getTarget() == this) targetingMe = true;
            if (m.getTarget() instanceof NpcEntity || m.getTarget() instanceof Player) targetingAlly = true;
            hostileCount++;
            if (m instanceof AbstractSkeleton) rangedCount++;
        }
        if (hostile == null) { combatThreatId = null; return false; }
        boolean relevant = targetingMe || targetingAlly || creeper != null
                || (home != null && hostile.blockPosition().distSqr(home) <= 12 * 12
                    && best <= 10 * 10 && this.hasLineOfSight(hostile));
        if (!relevant) {
            brain.recordDanger(hostile.blockPosition(), 0.4);
            return shelterFrom(level, hostile, now); // monitora al riparo, niente inseguimento
        }
        brain.recordDanger(hostile.blockPosition(), creeper != null ? 0.95 : 0.7);
        combatThreatId = hostile.getUUID();
        combatUntilTick = now + 200;
        raiseAlert(level, hostile, now);
        if (creeper != null) { fleeFrom(level, creeper); return true; }
        int weaponTier = equipBestWeapon();
        hasShieldReady();
        boolean adult = family.stage().canFight && !family.stage().isMinor();
        // Istinto di sopravvivenza: odds veri, non coraggio cieco.
        int armor = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack piece = this.getItemBySlot(slot);
            if (!piece.isEmpty()) armor += piece.is(Items.IRON_HELMET) || piece.is(Items.IRON_BOOTS) ? 2
                    : piece.is(Items.IRON_CHESTPLATE) ? 6 : piece.is(Items.IRON_LEGGINGS) ? 5 : 1;
        }
        int allies = 0;
        for (NpcEntity ally : campNpcs(level, 16)) {
            if (ally != this && ally.isAlive() && !ally.family.stage().isMinor()) allies++;
        }
        boolean targetingMinor = hostile.getTarget() instanceof NpcEntity t && t.family.stage().isMinor();
        CombatPolicy.Mode mode = CombatPolicy.decide(
                new CombatPolicy.Threat(hostileCount - rangedCount, rangedCount, false,
                        targetingMe, targetingAlly, targetingMinor, true),
                new CombatPolicy.Self(this.getHealth(), this.getMaxHealth(), foodLevel,
                        weaponTier, armor, hasShieldReady(), allies, adult,
                        (family.intelligence - 50) / 100.0, brain.dangerAt(this.blockPosition())),
                combatThreatId != null);
        boolean brave = mode == CombatPolicy.Mode.FIGHT || mode == CombatPolicy.Mode.PROTECT;
        if (!brave) {
            NpcEntity caregiver = family.stage().isMinor() ? nearestCaregiver(level) : null;
            if (caregiver != null && this.distanceToSqr(caregiver) > 9) {
                navigateToEntity(caregiver, 1.15, true);
            } else {
                shelterFrom(level, hostile, now);
            }
            return true;
        }
        lookAtEntity(hostile);
        if (best > 2.6 * 2.6) {
            // Contro arciere il riflesso fa lo strafe; qui path di base.
            if (!(hostile instanceof AbstractSkeleton)) navigateToEntity(hostile, 1.08, true);
            else if (this.getNavigation().isDone()) navigateToEntity(hostile, 1.08, true);
        } else if (now >= nextMeleeTick && this.hasLineOfSight(hostile)
                && allyInMeleeLine(level, hostile)) {
            nextMeleeTick = now + 10; // compagno in mezzo: trattieni il colpo
            return true;
        } else if (now >= nextMeleeTick && this.hasLineOfSight(hostile)) {
            nextMeleeTick = now + 12;
            faceToward(hostile.getX(), hostile.getZ());
            this.swing(InteractionHand.MAIN_HAND);
            setAnimAction(ANIM_ATTACK, 16);
            this.doHurtTarget(hostile);
            damageToolInHand();
            if (hostile.isDeadOrDying()) {
                CultureService.recordDefence(level, this, hostile.getName().getString());
                brain.recordOutcome("fight", "defence", true, 0.8); // reward
                combatThreatId = null;
            }
        }
        return true;
    }

    /** Fuga pesata: via dalla minaccia + verso casa/luce, mai cieca. */
    private void fleeFrom(ServerLevel level, Monster threat) {
        lookAtEntity(threat);
        double dx = this.getX() - threat.getX(), dz = this.getZ() - threat.getZ();
        double len = Math.max(0.1, Math.sqrt(dx * dx + dz * dz));
        double vx = dx / len, vz = dz / len;
        if (home != null) {
            double hx = home.getX() + 0.5 - this.getX(), hz = home.getZ() + 0.5 - this.getZ();
            double hl = Math.max(0.1, Math.sqrt(hx * hx + hz * hz));
            vx += hx / hl * 0.6;
            vz += hz / hl * 0.6;
            double vl = Math.max(0.1, Math.sqrt(vx * vx + vz * vz));
            vx /= vl; vz /= vl;
        }
        int x = (int) Math.floor(this.getX() + vx * 12);
        int z = (int) Math.floor(this.getZ() + vz * 12);
        int y = chunkLoaded(level, x, z)
                ? level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
                : this.blockPosition().getY();
        navigateTo(x + 0.5, y, z + 0.5, 1.15, true);
    }

    /** Blocco minabile adesso? Tipo giusto, niente block entity, hardness >= 0,
     *  mobGriefing attivo, chunk caricato, lontano dalle costruzioni, contesto
     *  naturale (niente stripped/travi orizzontali, niente vicini artificiali). */
    private boolean isValidMineTarget(ServerLevel level, BlockPos pos, String kind) {
        if (pos == null || kind == null || !chunkLoaded(level, pos) || !canModifyWorld(level)) {
            return false;
        }
        double dx = pos.getX() - home.getX(), dz = pos.getZ() - home.getZ();
        if (dx * dx + dz * dz <= 36) return false; // anti-griefing: mai vicino al centro campo
        BlockState state = level.getBlockState(pos);
        boolean match;
        if (kind.equals("terra")) {
            // Solo strato superficiale naturale fuori recinto, quota campo:
            // niente buche profonde, niente sotto costruzioni (vicini
            // artificiali = rifiuto), niente blocchi del player.
            match = (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)
                    || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.PODZOL)
                    || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY))
                    && Math.abs(pos.getY() - home.getY()) <= 2
                    && level.getBlockState(pos.above()).canBeReplaced();
            if (match) {
                for (Direction dir : Direction.values()) {
                    BlockPos n = pos.relative(dir);
                    if (chunkLoaded(level, n) && isArtificial(level.getBlockState(n))) {
                        match = false; break;
                    }
                }
            }
        } else if (kind.equals("log")) {
            match = state.is(BlockTags.LOGS) && !isStrippedLog(state);
            // Tronchi naturali verticali: travi player orizzontali escluse.
            if (match && state.hasProperty(net.minecraft.world.level.block.RotatedPillarBlock.AXIS)
                    && state.getValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS)
                            != Direction.Axis.Y) match = false;
        } else {
            match = state.is(Blocks.STONE) || state.is(Blocks.COAL_ORE) || state.is(Blocks.IRON_ORE);
            if (match) {
                // Parete player in stone ha vicini artificiali; scogliera no.
                for (Direction dir : Direction.values()) {
                    BlockPos n = pos.relative(dir);
                    if (!chunkLoaded(level, n)) continue;
                    if (isArtificial(level.getBlockState(n))) { match = false; break; }
                }
            }
        }
        return match && level.getBlockEntity(pos) == null
                && state.getDestroySpeed(level, pos) >= 0;
    }

    private boolean isStrippedLog(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return id.startsWith("stripped_");
    }

    private boolean isArtificial(BlockState state) {
        if (state.isAir()) return false;
        return state.is(BlockTags.PLANKS) || state.is(BlockTags.WOODEN_DOORS)
                || state.is(BlockTags.FENCES) || state.is(BlockTags.STAIRS)
                || state.is(BlockTags.SLABS) || state.is(Blocks.GLASS)
                || state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH)
                || state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.CHEST)
                || state.is(Blocks.FURNACE) || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.COBBLESTONE_WALL);
    }

    /** Ha un piccone (mano o inventario) adatto a questo blocco, tier incluso? */
    private boolean hasPickaxeFor(BlockState state) {
        Item[] picks = {Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE,
                Items.STONE_PICKAXE, Items.WOODEN_PICKAXE};
        for (Item pick : picks) {
            boolean owned = this.getMainHandItem().is(pick) || countItem(pick) > 0;
            if (owned && (!state.requiresCorrectToolForDrops()
                    || new ItemStack(pick).isCorrectToolForDrops(state))) return true;
        }
        return false;
    }

    private boolean mineBlacklisted(BlockPos pos, String kind, long now) {
        Long until = mineBlacklist.get(pos);
        if (until != null && now < until) return true;
        if (kind.equals("log")) {
            Long col = mineBlacklist.get(new BlockPos(pos.getX(), 0, pos.getZ()));
            if (col != null && now < col) return true;
        }
        return false;
    }

    private void blacklistMine(BlockPos pos, String kind, long now) {
        if (pos == null) return;
        if (mineBlacklist.size() > 64) mineBlacklist.entrySet().removeIf(e -> now >= e.getValue());
        mineBlacklist.put(pos.immutable(), now + 6000);
        if (kind != null && kind.equals("log")) {
            mineBlacklist.put(new BlockPos(pos.getX(), 0, pos.getZ()), now + 6000);
        }
    }

    /** Cella in piedi adiacente: piedi+testa liberi, pavimento solido, LOS al target. */
    private BlockPos findStandPos(ServerLevel level, BlockPos target) {
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            for (int dy = -2; dy <= 1; dy++) {
                BlockPos stand = target.relative(dir).above(dy);
                if (!chunkLoaded(level, stand)) continue;
                if (!level.getBlockState(stand).getCollisionShape(level, stand).isEmpty()) continue;
                if (!level.getBlockState(stand.above()).getCollisionShape(level, stand.above()).isEmpty()) continue;
                BlockPos floor = stand.below();
                if (level.getBlockState(floor).getCollisionShape(level, floor).isEmpty()) continue;
                if (floor.equals(target)) continue;
                Vec3 eye = new Vec3(stand.getX() + 0.5, stand.getY() + 1.62, stand.getZ() + 0.5);
                BlockHitResult hit = level.clip(new ClipContext(eye, Vec3.atCenterOf(target),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
                if (!hit.getBlockPos().equals(target)) continue; // niente attraverso i muri
                double d = stand.distSqr(this.blockPosition());
                if (d < bestD) { bestD = d; best = stand; }
            }
        }
        return best;
    }

    /** Dettaglio spaziale dal blocco vero minato (legno/pietra/carbone/ferro). */
    private int spatialDetailForBlock(ServerLevel level, BlockPos pos, String kind) {
        if ("log".equals(kind)) return SpatialMemory.DETAIL_LOG;
        BlockState state = level.getBlockState(pos);
        if (state.is(Blocks.COAL_ORE)) return SpatialMemory.DETAIL_COAL;
        if (state.is(Blocks.IRON_ORE)) return SpatialMemory.DETAIL_IRON;
        return SpatialMemory.DETAIL_STONE;
    }

    /** Stima risorsa rimasta intorno a un posto (scan piccolo, cappato). */
    private double estimateResourceAround(ServerLevel level, BlockPos center, String kind) {
        int count = 0;
        for (int dx = -3; dx <= 3 && count < 24; dx++) {
            for (int dz = -3; dz <= 3 && count < 24; dz++) {
                for (int dy = -2; dy <= 3 && count < 24; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (chunkLoaded(level, pos) && isValidMineTarget(level, pos, kind)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /**
     * Mining al posto noto: valida blocchi veri intorno al ricordo
     * (raggio 6), stand+path come la ricerca casuale. Se l'area e'
     * caricata e vuota, il ricordo si indebolisce (vuoto/esaurito) e
     * si passa alla ricerca casuale: niente inseguimento di fantasmi.
     */
    private boolean tryStartMiningAtKnownPlace(ServerLevel level, String kind, long now) {
        SpatialMemory.PlaceKind placeKind = "log".equals(kind)
                ? SpatialMemory.PlaceKind.WOOD : SpatialMemory.PlaceKind.MINING;
        int detail = "log".equals(kind) ? SpatialMemory.DETAIL_LOG
                : SpatialMemory.DETAIL_ANY;
        SpatialMemory.Place known = bestKnownPlace(level, placeKind, detail, 64);
        if (known == null) return false;
        BlockPos center = new BlockPos(known.x(), known.y(), known.z());
        if (!chunkLoaded(level, center)) return false; // ignoto, non vuoto
        List<BlockPos> candidates = new ArrayList<>();
        boolean allLoaded = true;
        outer:
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                int x = center.getX() + dx, z = center.getZ() + dz;
                if (!chunkLoaded(level, x, z)) { allLoaded = false; continue; }
                for (int dy = -4; dy <= 6; dy++) {
                    BlockPos pos = new BlockPos(x, center.getY() + dy, z);
                    if (!isValidMineTarget(level, pos, kind)) continue;
                    if (kind.equals("stone")) {
                        boolean exposed = level.getBlockState(pos.above()).isAir();
                        if (!exposed) {
                            for (Direction dir : Direction.Plane.HORIZONTAL) {
                                if (level.getBlockState(pos.relative(dir)).isAir()) {
                                    exposed = true; break;
                                }
                            }
                        }
                        if (!exposed || !hasPickaxeFor(level.getBlockState(pos))) continue;
                    }
                    if (!mineBlacklisted(pos, kind, now)
                            && brain.spatial().dangerAt(x, z, 8) <= 0.65
                            && !candidates.contains(pos)) {
                        candidates.add(pos);
                        if (candidates.size() >= 24) break outer;
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            if (allLoaded) {
                invalidateSpatialPlace(level, placeKind, center,
                        known.detailCode());
            }
            return false;
        }
        candidates.sort(Comparator.comparingDouble(c -> c.distSqr(this.blockPosition())));
        int pathChecks = 0;
        for (BlockPos cand : candidates) {
            if (pathChecks >= 3) break;
            BlockPos stand = findStandPos(level, cand);
            if (stand == null) { blacklistMine(cand, kind, now); continue; }
            pathChecks++;
            var path = this.getNavigation().createPath(stand, 0);
            boolean reachable = path != null && path.canReach();
            if (!reachable && insideHomeFence(this.blockPosition())
                    && !insideHomeFence(stand)) {
                BlockPos gate = resolveCampGate(level, now);
                BlockPos approach = gate == null ? null : gateApproach(level, gate, true);
                if (approach != null) {
                    var gatePath = this.getNavigation().createPath(approach, 0);
                    reachable = gatePath != null && gatePath.canReach();
                }
            }
            if (!reachable) { blacklistMine(cand, kind, now); continue; }
            mineTarget = cand.immutable();
            mineStandPos = stand.immutable();
            mineKind = kind;
            mineStartTick = now;
            mineProgress = 0;
            mineActiveTicks = 0;
            mineStuckSince = -1;
            lastMineTick = -1;
            equipToolFor(kind);
            metrics.knownPlaceReturns++;
            return true;
        }
        return false;
    }

    /**
     * Cerca un blocco da minare: candidati raccolti e ordinati per distanza,
     * validati con stand+LOS+path (max 3 path check), blacklist dei fallimenti.
     * Log: solo entro 2 dalla base raggiungibile (niente tronchi sospesi).
     * Stone: aria sopra O lato esposto, piccone giusto, niente buca 1x1.
     */
    private boolean startMining(ServerLevel level, String kind) {
        if (!canModifyWorld(level)) return false;
        long now = level.getGameTime();
        // Memoria spaziale: torna al posto di mining/legno noto (proprio
        // o imparato dai compagni) prima di cercare a caso.
        if (!kind.equals("terra") && tryStartMiningAtKnownPlace(level, kind, now)) return true;
        List<BlockPos> candidates = new ArrayList<>();
        // Raggio 48 dal campo (prima 20: in pianura senza alberi vicini
        // nessuno minava mai, prova distante rotti=0). Solo chunk gia'
        // caricati: nessuna generazione lontana, path validato dopo.
        for (int i = 0; i < 420 && candidates.size() < 12; i++) {
            int x = home.getX() + this.random.nextInt(97) - 48;
            int z = home.getZ() + this.random.nextInt(97) - 48;
            if (!chunkLoaded(level, x, z)) continue;
            double ndx = x - this.getX(), ndz = z - this.getZ();
            if (ndx * ndx + ndz * ndz > 56 * 56) continue;
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            int depth = kind.equals("log") ? -10 : kind.equals("terra") ? -2 : -8;
            BlockPos candidate = null;
            for (int dy = 0; dy >= depth; dy--) {
                BlockPos pos = new BlockPos(x, y + dy, z);
                if (!isValidMineTarget(level, pos, kind)) continue;
                if (kind.equals("log") || kind.equals("terra")) {
                    candidate = pos; // scende: vince il piu' basso nella finestra
                } else {
                    boolean exposed = level.getBlockState(pos.above()).isAir();
                    if (!exposed) {
                        for (Direction dir : Direction.Plane.HORIZONTAL) {
                            if (level.getBlockState(pos.relative(dir)).isAir()) { exposed = true; break; }
                        }
                    }
                    if (!exposed) continue;
                    if (!hasPickaxeFor(level.getBlockState(pos))) continue;
                    candidate = pos;
                    break;
                }
            }
            if (candidate != null && !mineBlacklisted(candidate, kind, now)
                    && !candidates.contains(candidate)
                    && brain.spatial().dangerAt(candidate.getX(), candidate.getZ(), 8) <= 0.65) {
                candidates.add(candidate);
            }
        }
        candidates.sort(Comparator.comparingDouble(c -> c.distSqr(this.blockPosition())));
        int pathChecks = 0;
        for (BlockPos cand : candidates) {
            BlockPos stand = findStandPos(level, cand);
            if (stand == null) { blacklistMine(cand, kind, now); continue; }
            if (pathChecks++ >= 5) break;
            var path = this.getNavigation().createPath(stand, 0);
            boolean reachable = path != null && path.canReach();
            if (!reachable && insideHomeFence(this.blockPosition())
                    && !insideHomeFence(stand)) {
                // Oltre il recinto: raggiungibile via cancello (rotta a tappe).
                BlockPos gate = resolveCampGate(level, now);
                BlockPos approach = gate == null ? null : gateApproach(level, gate, true);
                if (approach != null) {
                    var gatePath = this.getNavigation().createPath(approach, 0);
                    reachable = gatePath != null && gatePath.canReach();
                }
            }
            if (!reachable) { blacklistMine(cand, kind, now); continue; }
            mineTarget = cand.immutable();
            mineStandPos = stand.immutable();
            mineKind = kind;
            mineStartTick = now;
            mineProgress = 0;
            mineActiveTicks = 0;
            mineStuckSince = -1;
            lastMineTick = -1;
            equipToolFor(kind);
            return true;
        }
        return false;
    }

    /** Fallimento mining: ricordo del posto indebolito personale+bacheca. */
    private void recordMineFailure(ServerLevel level, BlockPos target, String kind) {
        int detail = spatialDetailForBlock(level, target, kind);
        brain.recordMined(target, null, detail, 0.0, false,
                this.getUUID().toString());
        CampRegistry.Camp camp = homeCamp(level);
        if (camp != null) {
            camp.spatialBoard.markEmpty(
                    NpcBrainComponent.spatialKindForDetail(detail),
                    target.getX(), target.getZ(), detail);
            CampRegistry.get(level).spatialBoardChanged();
        }
    }

    /**
     * Mining vero: va allo stand validato, colpisce con velocita' utensile
     * vera e tempo trascorso, crepe visive, abbandono rapido se fermo fuori
     * portata, catena di taglio sullo stesso albero. Timeout solo attivo.
     */
    private void tickMining(ServerLevel level, long now) {
        if (mineTarget == null) return;
        mineActiveTicks += 10;
        if (mineActiveTicks > (isPreDiscoverySlow() ? 6000 : 1200)) {
            blacklistMine(mineTarget, mineKind, now);
            recordMineFailure(level, mineTarget, mineKind);
            failSpatialJourney(level);
            clearMineTarget(level); return;
        }
        if (!isValidMineTarget(level, mineTarget, mineKind)) {
            // Posto cambiato/esaurito (minato da altri, blocco via):
            // il ricordo del posto si indebolisce, non si insegue.
            invalidateSpatialPlace(level,
                    "log".equals(mineKind) ? SpatialMemory.PlaceKind.WOOD
                            : SpatialMemory.PlaceKind.MINING,
                    mineTarget, spatialDetailForBlock(level, mineTarget, mineKind));
            clearMineTarget(level); return;
        }
        BlockState state = level.getBlockState(mineTarget);
        equipToolFor(mineKind); // anche log: ascia vera in mano
        ItemStack hand = this.getMainHandItem();
        boolean correct = !state.requiresCorrectToolForDrops()
                || hand.isCorrectToolForDrops(state);
        if (mineKind.equals("stone") && !correct) {
            blacklistMine(mineTarget, mineKind, now);
            clearMineTarget(level); return;
        }
        if (mineStandPos == null) mineStandPos = findStandPos(level, mineTarget);
        lookAtPoint(mineTarget.getX() + 0.5, mineTarget.getY() + 0.5, mineTarget.getZ() + 0.5);
        double eyeDistSqr = this.getEyePosition().distanceToSqr(Vec3.atCenterOf(mineTarget));
        // LOS verso il blocco: il clip al centro colpisce sempre il
        // target solido, quindi libero = MISS oppure primo hit = target
        // (come findStandPos). Prima losClear chiedeva MISS: inReach
        // sempre falso, nessuno rompeva mai niente (prova 22/12).
        BlockHitResult mineHit = level.clip(new ClipContext(
                this.getEyePosition(), Vec3.atCenterOf(mineTarget),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        boolean mineLos = mineHit.getType() == BlockHitResult.Type.MISS
                || mineHit.getBlockPos().equals(mineTarget);
        boolean inReach = eyeDistSqr <= 4.2 * 4.2
                && Math.abs(mineTarget.getY() - this.blockPosition().getY()) <= 3
                && mineLos;
        if (!inReach) {
            lastMineTick = -1;
            if (mineStandPos != null) {
                navigateTo(mineStandPos.getX() + 0.5, mineStandPos.getY(),
                        mineStandPos.getZ() + 0.5, 0.85, false);
            }
            if (this.getNavigation().isDone()) {
                if (mineStuckSince < 0) mineStuckSince = now;
                else if (now - mineStuckSince > 100) { // 5s fermo fuori portata: basta
                    blacklistMine(mineTarget, mineKind, now);
                    recordMineFailure(level, mineTarget, mineKind);
                    failSpatialJourney(level);
                    clearMineTarget(level);
                }
            } else {
                mineStuckSince = -1;
            }
            return;
        }
        mineStuckSince = -1;
        stopNavigation();
        faceToward(mineTarget.getX() + 0.5, mineTarget.getZ() + 0.5);
        this.swing(InteractionHand.MAIN_HAND);
        setAnimAction(ANIM_MINE, isPreDiscoverySlow() ? 160 : 26);
        double needed = MiningRules.neededTicks(state.getDestroySpeed(level, mineTarget), correct);
        long elapsed = lastMineTick < 0 ? 10 : Math.min(40, now - lastMineTick);
        lastMineTick = now;
        double pace = isPreDiscoverySlow() ? lifeSpeedFactor : 1.0;
        mineProgress += MiningRules.progressFor(elapsed, hand.getDestroySpeed(state), pace);
        int stage = (int) Math.min(9, mineProgress / needed * 10);
        level.destroyBlockProgress(this.getId(), mineTarget, stage); // crepe visive
        if (mineProgress >= needed) {
            BlockPos target = mineTarget;
            String kind = mineKind;
            BlockPos stand = mineStandPos;
            clearMineTarget(level);
            if (isValidMineTarget(level, target, kind)) {
                int detail = spatialDetailForBlock(level, target, kind);
                level.destroyBlock(target, true, this);
                metrics.blocksBroken++;
                if (kind.equals("terra")) {
                    // Cava superficiale: niente posto di mining in memoria,
                    // catena sul blocco accanto se ancora terra valida.
                    damageToolInHand();
                    pendingCollectUntilTick = now + 15;
                    return;
                }
                // Quel posto diventa "posto di mining/legno" ricordato
                // (con stima di quanto resta) e condiviso in bacheca.
                SpatialMemory.Place minedPlace = brain.recordMined(target, stand,
                        detail, estimateResourceAround(level, target, kind),
                        true, this.getUUID().toString());
                if (minedPlace != null) sharePlaceToBoard(level, minedPlace);
                damageToolInHand();
                // Fame da lavoro: -1 ogni 4 blocchi minati, non a ogni blocco.
                if (++minedSinceMeal >= 4) {
                    minedSinceMeal = 0;
                    foodLevel = Math.max(0, foodLevel - 1);
                }
                pendingCollectUntilTick = now + 15;
                // Catena di taglio: prossimo log sopra, se raggiungibile dallo stesso stand.
                if (kind.equals("log")) {
                    BlockPos above = target.above();
                    if (isValidMineTarget(level, above, "log")
                            && above.getY() - this.blockPosition().getY() <= 2
                            && findStandPos(level, above) != null) {
                        mineTarget = above.immutable();
                        mineStandPos = stand;
                        mineKind = "log";
                        mineProgress = 0;
                        mineActiveTicks = 0;
                        lastMineTick = -1;
                        equipToolFor("log");
                    }
                }
            }
        }
    }

    private void clearMineTarget(ServerLevel level) {
        if (mineTarget != null && level != null) {
            level.destroyBlockProgress(this.getId(), mineTarget, -1);
        }
        mineTarget = null;
        mineKind = null;
        mineStandPos = null;
        mineProgress = 0;
        mineStuckSince = -1;
        lastMineTick = -1;
    }

    /**
     * Equipaggia l'attrezzo migliore disponibile spostando lo stack vero
     * dall'inventario (danno incluso); il precedente torna in inventario o a
     * terra se pieno. Se in mano c'e' gia' un attrezzo pari/migliore, lo tiene.
     */
    private boolean equipToolFor(String kind) {
        Item[] tools = kind.equals("log")
                ? new Item[]{Items.DIAMOND_AXE, Items.IRON_AXE, Items.STONE_AXE, Items.WOODEN_AXE}
                : kind.equals("terra")
                ? new Item[]{Items.DIAMOND_SHOVEL, Items.IRON_SHOVEL,
                        Items.STONE_SHOVEL, Items.WOODEN_SHOVEL}
                : new Item[]{Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE,
                        Items.STONE_PICKAXE, Items.WOODEN_PICKAXE};
        int handTier = Integer.MAX_VALUE;
        for (int i = 0; i < tools.length; i++) {
            if (this.getMainHandItem().is(tools[i])) handTier = i;
        }
        for (int i = 0; i < tools.length && i < handTier; i++) {
            if (equipFromInventory(EquipmentSlot.MAINHAND, tools[i])) return true;
        }
        return handTier != Integer.MAX_VALUE;
    }

    private void damageToolInHand() {
        ItemStack tool = this.getMainHandItem();
        if (tool.isEmpty() || tool.getMaxDamage() <= 0) return;
        tool.setDamageValue(tool.getDamageValue() + 1);
        if (tool.getDamageValue() >= tool.getMaxDamage()) {
            this.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            this.playSound(SoundEvents.ITEM_BREAK, 0.8f, 1.0f);
            // Sostituzione: il crafting periodico ne rifara' uno se ha materiali.
        }
    }

    /**
     * Crafting + equipaggiamento progressivi (controllo periodico, leggero):
     * tronchi->assi->bastoni->attrezzi legno->pietra->ferro; armatura cuoio->ferro;
     * fusione ferro grezzo+carbone al campo. Indossa il meglio che ha.
     */
    /**
     * Manutenzione leggera periodica: fusione ferro al campo e
     * equipaggiamento di cio' che gia' possiede. Il craft vero
     * (assi/utensili/pane/letto) avviene al banco, visibile
     * (routine ROUTINE_BENCH); solo senza banco vicino resta il
     * fallback di sopravvivenza immediato.
     */
    private void maybeCraftAndEquip(ServerLevel level, long now) {
        if (now < nextCraftTick) return;
        nextCraftTick = now + 200 + this.random.nextInt(200);
        // Fusione: ferro grezzo + carbone -> lingotto (falo'/fornace del campo)
        if (countItem(Items.RAW_IRON) > 0 && countItem(Items.COAL) > 0
                && hasInventorySpaceFor(Items.IRON_INGOT, 1)
                && consumeItem(Items.RAW_IRON, 1) && consumeItem(Items.COAL, 1)) {
            addOrDrop(new ItemStack(Items.IRON_INGOT, 1));
            setAnimAction(ANIM_WORK, 24);
        }
        // Indossa il meglio che gia' possiede (craft armatura al banco).
        equipFromInventory(EquipmentSlot.HEAD, Items.IRON_HELMET);
        equipFromInventory(EquipmentSlot.CHEST, Items.IRON_CHESTPLATE);
        equipFromInventory(EquipmentSlot.LEGS, Items.IRON_LEGGINGS);
        equipFromInventory(EquipmentSlot.FEET, Items.IRON_BOOTS);
        if (!this.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD)) {
            equipFromInventory(EquipmentSlot.OFFHAND, Items.SHIELD);
        }
        // Senza banco raggiungibile (spawn da comando, campo distrutto):
        // craft di sopravvivenza sul posto, altrimenti aspetta il banco.
        if (findCampBench(level) == null && needsBenchCraft()) {
            doBenchCraft(level);
        }
    }

    private int ownedToolTier(Item... tiers) {
        for (int i = tiers.length - 1; i >= 0; i--) {
            if (countItem(tiers[i]) > 0 || this.getMainHandItem().is(tiers[i])) return i + 1;
        }
        return 0;
    }

    private void craftToolIfMissing(Item tool, Item material, int materialCount) {
        // Upgrade vero (memoria base): pietra batte legno, ferro batte pietra.
        int tier = tool == Items.IRON_PICKAXE || tool == Items.IRON_AXE || tool == Items.IRON_SWORD ? 3
                : tool == Items.STONE_PICKAXE || tool == Items.STONE_AXE || tool == Items.STONE_SWORD ? 2 : 1;
        int owned = tool == Items.IRON_PICKAXE || tool == Items.STONE_PICKAXE || tool == Items.WOODEN_PICKAXE
                ? ownedToolTier(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE)
                : tool == Items.IRON_AXE || tool == Items.STONE_AXE || tool == Items.WOODEN_AXE
                ? ownedToolTier(Items.WOODEN_AXE, Items.STONE_AXE, Items.IRON_AXE)
                : ownedToolTier(Items.WOODEN_SWORD, Items.STONE_SWORD, Items.IRON_SWORD);
        if (!BaseKnowledge.shouldUpgrade(owned, tier)) return;
        if (countItem(Items.STICK) < 2 || !hasInventorySpaceFor(tool, 1)) return;
        // Utensile di legno: mai sotto la riserva cantiere del costruttore.
        if (material == Items.OAK_PLANKS && !BuildRules.canSpendPlanks(job,
                countItem(Items.OAK_PLANKS), materialCount, buildLot != null,
                housesBuilt, effectiveHouseCap())) return;
        if (consumeItem(material, materialCount) && consumeItem(Items.STICK, 2)) {
            addOrDrop(new ItemStack(tool, 1));
        }
    }

    /**
     * Armatura ferro/cuoio: sposta stack veri dall'inventario (danno incluso)
     * o la crafta dai materiali; il pezzo precedente torna in inventario o a
     * terra se pieno. Mai sovrascritture con perdita.
     */
    private void equipArmor(EquipmentSlot slot, Item ironPiece, Item leatherPiece,
                            Item ironMat, int ironCost, Item leatherMat, int leatherCost) {
        ItemStack current = this.getItemBySlot(slot);
        if (current.is(ironPiece)) return;
        if (equipFromInventory(slot, ironPiece)) return;
        if (consumeItem(ironMat, ironCost)) {
            setEquipmentPreserving(slot, new ItemStack(ironPiece));
            return;
        }
        if (current.is(leatherPiece)) return;
        if (equipFromInventory(slot, leatherPiece)) return;
        if (consumeItem(leatherMat, leatherCost)) {
            setEquipmentPreserving(slot, new ItemStack(leatherPiece));
        }
    }

    // ================= Famiglia, geni creativi, interessi infantili =================

    /** Eta', fase/scala, gioco infantile, affinita' serale, controllo giornaliero. */
    private void familyTick(ServerLevel level, long now) {
        if (family.firstName.isEmpty() && this.getCustomName() != null) {
            family.firstName = this.getCustomName().getString().split(" ")[0];
        }
        initAdultIfNeeded();
        applyLifeStage();
        if (!FamilyConfig.familyEnabled) return; // sistema spento: niente eta'/coppie/nascite

        if (lastAgeTick < 0) lastAgeTick = now;
        long elapsed = Math.min(Math.max(0, now - lastAgeTick), 400); // niente catch-up
        lastAgeTick = now;
        LifeStage before = family.stage();
        family.ageDays += elapsed / (double) FamilyRules.TICKS_PER_DAY;
        LifeStage after = family.stage();
        applyLifeStage();
        updateGrowthScale(false); // crescita visibile graduale, niente scatti di fase
        if (after != before) onStageChanged(level, now, before, after);

        long dayTime = level.getDayTime() % 24000L;
        if ((after == LifeStage.CHILD || after == LifeStage.TEEN)
                && dayTime < 11000 && now >= nextPlayTick) {
            nextPlayTick = now + 4000 + this.random.nextInt(3000); // ~4-6 sessioni/giorno
            playSession(level);
        }
        if (dayTime >= 11000 && dayTime < 13000 && now - lastSocialTick >= 12000) {
            lastSocialTick = now;
            eveningSocial(level);
        }
        if (nextFamilyDayTick < 0) {
            nextFamilyDayTick = now + Math.floorMod(this.getUUID().hashCode(), 24000);
        }
        if (now >= nextFamilyDayTick) {
            nextFamilyDayTick = now + FamilyRules.TICKS_PER_DAY + this.random.nextInt(1200);
            dailyFamilyCheck(level, now);
        }
    }

    /** Velocita'/salute di fase: applicate solo al cambio fase. Scala: vedi sotto. */
    private void applyLifeStage() {
        LifeStage stage = family.stage();
        if (stage == appliedStage) return;
        appliedStage = stage;
        updateGrowthScale(true);
        var speed = this.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.setBaseValue(BASE_MOVEMENT_SPEED * stage.speedFactor);
        var health = this.getAttribute(Attributes.MAX_HEALTH);
        if (health != null) health.setBaseValue(stage.maxHealth);
        if (this.getHealth() > stage.maxHealth) this.setHealth((float) stage.maxHealth);
        this.refreshDimensions();
    }

    /**
     * Scala continua con l'eta' (curva continua ai confini di fase):
     * bebe' 0.42->0.58, bambino 0.58->0.74, adolescente 0.74->0.96,
     * adulto 0.96->1.0 nei primi 2 giorni, poi 1.0. Sostituisce i salti
     * 0.45/0.60/0.80/1.0 al cambio fase. L'attributo SCALE sincronizza
     * hitbox e render insieme; aggiornato solo a variazioni >= 0.01
     * (una manciata di pacchetti in tutta la crescita, niente spam LOD).
     */
    private double growthScale() {
        double age = Math.max(0.0, family.ageDays);
        double baby = FamilyConfig.babyDays;
        double child = FamilyConfig.childDays;
        double teen = FamilyConfig.teenDays;
        if (age < baby) return lerpScale(0.42, 0.58, age, 0.0, baby);
        if (age < child) return lerpScale(0.58, 0.74, age, baby, child);
        if (age < teen) return lerpScale(0.74, 0.96, age, child, teen);
        return lerpScale(0.96, 1.0, age, teen, teen + 2.0);
    }

    private static double lerpScale(double from, double to, double age,
                                    double start, double end) {
        if (!(end > start)) return to; // soglie config degenerate: niente NaN
        double t = Math.max(0.0, Math.min(1.0, (age - start) / (end - start)));
        return from + (to - from) * t;
    }

    private void updateGrowthScale(boolean force) {
        double target = growthScale();
        if (!force && Math.abs(target - appliedScale) < 0.01) return;
        appliedScale = target;
        var scale = this.getAttribute(Attributes.SCALE);
        if (scale != null && scale.getBaseValue() != target) {
            scale.setBaseValue(target);
            this.refreshDimensions();
        }
    }

    private void onStageChanged(ServerLevel level, long now, LifeStage before, LifeStage after) {
        if (after == LifeStage.TEEN || after == LifeStage.ADULT) {
            setAnimAction(ANIM_CELEBRATE, 60); // crescita festeggiata a braccia in alto
        }
        if (after == LifeStage.TEEN) {
            chooseTeenPath(level, now);
        } else if (after == LifeStage.ADULT) {
            ensureIdentity(); // ora si': kit del mestiere
            if (family.birthCamp != null) {
                CreativeGenius.NewProfession profession = family.profession();
                if (family.creativeGenius && profession != null) {
                    announceNearby(level, family.fullName() + " ora esercita come "
                            + CreativeGenius.labelIt(profession) + ": una professione nuova "
                            + "per tutto il villaggio, i giovani potranno impararla!", 48);
                } else {
                    announceNearby(level, family.fullName() + " e' diventato adulto: "
                            + "inizia la sua vita da " + job + ".", 48);
                }
                hearts(level, this);
            }
        }
    }

    /**
     * Inizio adolescenza: il genio inventa una professione nuova guidata dal
     * gioco infantile; il bambino normale fa l'apprendista (genitore o bisogno
     * del campo) e conserva l'interesse come hobby/persona.
     */
    private void chooseTeenPath(ServerLevel level, long now) {
        List<NpcEntity> camp = campNpcs(level, 48);
        if (family.creativeGenius) {
            Set<CreativeGenius.NewProfession> unlocked = EnumSet.noneOf(CreativeGenius.NewProfession.class);
            int activeGeniuses = 0;
            for (NpcEntity other : camp) {
                if (other == this || other.family.profession() == null) continue;
                unlocked.add(other.family.profession());
                if (other.family.creativeGenius && other.family.stage() == LifeStage.TEEN) activeGeniuses++;
            }
            CreativeGenius.NewProfession chosen;
            boolean invented = true;
            if (activeGeniuses >= FamilyConfig.maxActiveGeniusesPerCamp && !unlocked.isEmpty()) {
                // Troppi geni "in invenzione" insieme: impara quella esistente.
                chosen = unlocked.iterator().next();
                invented = false;
            } else {
                chosen = CreativeGenius.chooseProfession(
                        new CreativeGenius.Traits(family.creativity, family.intelligence, true),
                        family.childhoodInterests, unlocked, this.random);
            }
            family.setProfession(chosen);
            job = CreativeGenius.behaviorJob(chosen); // comportamento v2; la professione resta in family
            this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(professionItem(chosen)));
            boolean first = invented && !unlocked.contains(chosen);
            announceNearby(level, family.fullName() + " ha deciso: diventera' "
                    + CreativeGenius.labelIt(chosen)
                    + (first ? ", il primo del villaggio!" : "!"), 48);
            CultureService.record(level, home, first ? "primo_genio" : "genio",
                    family.fullName() + " ha inventato un mestiere nuovo: "
                            + CreativeGenius.labelIt(chosen) + ".");
            hearts(level, this);
            return;
        }
        NpcEntity caregiver = nearestCaregiver(level);
        String chosenJob = caregiver != null && !caregiver.family.stage().isMinor()
                ? caregiver.job : null;
        if (chosenJob == null || chosenJob.equals("nessuno")) chosenJob = leastCommonJob(camp);
        job = chosenJob;
        Item tool = switch (job) {
            case "costruttore" -> Items.WOODEN_AXE;
            case "raccoglitore" -> Items.WOODEN_HOE;
            case "mercante" -> Items.WOODEN_SWORD;
            default -> Items.WOODEN_PICKAXE;
        };
        this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(tool));
        if (family.birthCamp != null) {
            ChildhoodInterests.Interest interest = family.dominantInterest();
            announceNearby(level, family.fullName() + " inizia l'apprendistato da " + job
                    + (interest != null ? " (da piccolo amava " + ChildhoodInterests.labelIt(interest) + ")" : "")
                    + ".", 48);
        }
    }

    private String leastCommonJob(List<NpcEntity> camp) {
        String best = JOBS[0];
        int bestCount = Integer.MAX_VALUE;
        for (String candidate : JOBS) {
            int count = 0;
            for (NpcEntity other : camp) {
                if (!other.family.stage().isMinor() && candidate.equals(other.job)) count++;
            }
            if (count < bestCount) { bestCount = count; best = candidate; }
        }
        return best;
    }

    /** Una sessione di gioco: giocattolo visibile in mano + interesse che cresce. */
    private void playSession(ServerLevel level) {
        ChildhoodInterests.Interest interest = ChildhoodInterests.pickToyInterest(
                family.childhoodInterests, family.creativity, this.random);
        ChildhoodInterests.recordPlay(family.childhoodInterests, interest,
                family.creativeGenius, this.random);
        family.favoriteToy = ChildhoodInterests.defaultToyId(interest);
        setAnimAction(ANIM_CELEBRATE, 60); // gioca col giocattolo, braccia in alto
        if (family.profession() != null) {
            this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(professionItem(family.profession())));
        } else {
            this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(toyItem(interest)));
        }
        // Segnale leggero del genio: ogni tanto scintilla mentre gioca.
        if (family.creativeGenius && this.random.nextInt(4) == 0) {
            VisualEffects.emit(level, ParticleTypes.ENCHANT,
                    this.getX(), this.getY() + 1.2, this.getZ(), 2, 0.2, 0.02);
        }
    }

    private Item toyItem(ChildhoodInterests.Interest interest) {
        return switch (interest) {
            case MECHANICS -> Items.REDSTONE;
            case BUILDING -> Items.OAK_PLANKS;
            case NATURE -> Items.POPPY;
            case STUDY -> Items.BOOK;
            case EXPLORATION -> Items.COMPASS;
            case MINING -> Items.COBBLESTONE;
            case GUARD -> Items.WOODEN_SWORD;
            case COOKING -> Items.BREAD;
            case ART -> Items.RED_WOOL;
        };
    }

    private Item professionItem(CreativeGenius.NewProfession profession) {
        return switch (profession) {
            case ARCHITECT -> Items.OAK_PLANKS;
            case REDSTONE_ENGINEER -> Items.REDSTONE;
            case INVENTOR -> Items.PISTON;
            case ARTIST -> Items.RED_WOOL;
            case CARTOGRAPHER -> Items.COMPASS;
            case ALCHEMIST -> Items.GLASS_BOTTLE;
        };
    }

    /** Sera al falo': affinita' reciproca, una volta per coppia (iniziatore UUID minore). */
    private void eveningSocial(ServerLevel level) {
        if (home == null || this.blockPosition().distSqr(home) > 24 * 24) return;
        for (NpcEntity other : level.getEntitiesOfClass(NpcEntity.class,
                this.getBoundingBox().inflate(12))) {
            if (other == this || this.getUUID().compareTo(other.getUUID()) >= 0) continue;
            if (Genealogy.isCloseRelative(this.getUUID(), family, other.getUUID(), other.family)) continue;
            affinity.add(other.getUUID(), 3f);
            other.affinity.add(this.getUUID(), 3f);
            // Corteggiamento osservabile: cuoricini tra due adulti liberi che si piacciono.
            if (family.stage().canPartner && other.family.stage().canPartner
                    && !family.hasPartner() && !other.family.hasPartner()
                    && affinity.get(other.getUUID()) >= FamilyConfig.courtshipThreshold
                    && other.affinity.get(this.getUUID()) >= FamilyConfig.courtshipThreshold) {
                hearts(level, this);
                hearts(level, other);
            }
        }
    }

    /** Controllo giornaliero sfalsato: decadimento, cibo ai figli, vicinanza, coppia/nascita. */
    private void dailyFamilyCheck(ServerLevel level, long now) {
        CampRegistry registry = CampRegistry.get(level);
        if (family.partnerId != null && registry.isDeadNpc(family.partnerId)) {
            family.clearPartner();
            family.griefUntilTick = now + (long) (FamilyConfig.griefDays * FamilyRules.TICKS_PER_DAY);
        }
        if (family.courtshipPartnerId != null && registry.isDeadNpc(family.courtshipPartnerId)) {
            family.clearCourtship();
        }
        if (family.adoptiveParentId != null && registry.isDeadNpc(family.adoptiveParentId)) {
            family.adoptiveParentId = null;
            family.adoptiveParentName = "";
        }
        affinity.decayDaily();
        feedMinorChildren(level);
        List<NpcEntity> camp = campNpcs(level, 48);
        for (NpcEntity other : camp) {
            if (other == this || this.getUUID().compareTo(other.getUUID()) >= 0) continue;
            if (this.distanceToSqr(other) > 16 * 16) continue;
            if (Genealogy.isCloseRelative(this.getUUID(), family, other.getUUID(), other.family)) continue;
            float delta = 2f;
            ChildhoodInterests.Interest mine = family.dominantInterest();
            if (mine != null && mine == other.family.dominantInterest()) delta += 1f; // passione condivisa
            affinity.add(other.getUUID(), delta);
            other.affinity.add(this.getUUID(), delta);
        }
        if (!family.stage().canPartner) return;
        if (family.hasPartner()) {
            NpcEntity partner = findNpc(level, family.partnerId);
            // Un solo controllo nascita per coppia al giorno (iniziatore UUID minore).
            if (partner != null && this.getUUID().compareTo(partner.getUUID()) < 0) {
                tryHaveChild(level, now, partner, camp);
            }
        } else {
            tryCourtship(level, now, camp);
        }
    }

    /** I genitori danno cibo vero ai figli piccoli vicini (si vede dai cuoricini). */
    private void feedMinorChildren(ServerLevel level) {
        for (UUID childId : new ArrayList<>(family.childIds)) {
            NpcEntity child = findNpc(level, childId);
            if (child == null || !child.family.stage().isChild()) continue;
            if (child.foodLevel >= 14 || this.distanceToSqr(child) > 16 * 16) continue;
            Item[] foods = {Items.BREAD, Items.APPLE, Items.SWEET_BERRIES, Items.CARROT};
            for (Item food : foods) {
                if (consumeItem(food, 1)) {
                    child.foodLevel = Math.min(20, child.foodLevel + 6);
                    child.heal(1.0f);
                    brain.recordHelp(child.getUUID(), false, 45);
                    child.brain.recordHelp(this.getUUID(), true, 45);
                    hearts(level, child);
                    break;
                }
            }
        }
    }

    private void tryCourtship(ServerLevel level, long now, List<NpcEntity> camp) {
        if (family.isGrieving(now)) return;
        NpcEntity best = null;
        float bestScore = -1f;
        for (NpcEntity other : camp) {
            if (other == this || this.distanceToSqr(other) > 48 * 48) continue;
            if (other.family.courtshipPartnerId != null
                    && !other.family.courtshipPartnerId.equals(this.getUUID())) continue;
            float mine = affinity.get(other.getUUID());
            float theirs = other.affinity.get(this.getUUID());
            if (!FamilyRules.canCourt(this.getUUID(), family, mine,
                    other.getUUID(), other.family, theirs, now)) continue;
            float score = Math.min(mine, theirs);
            if (score > bestScore) { bestScore = score; best = other; }
        }
        if (best == null) {
            clearCourtshipBoth(level);
            return;
        }
        if (!best.getUUID().equals(family.courtshipPartnerId)) {
            clearCourtshipBoth(level);
            family.courtshipPartnerId = best.getUUID();
            family.courtshipPartnerName = best.family.firstName;
            family.courtshipSinceTick = now;
            best.family.courtshipPartnerId = this.getUUID();
            best.family.courtshipPartnerName = family.firstName;
            best.family.courtshipSinceTick = now;
            hearts(level, this);
            hearts(level, best);
            return;
        }
        long stableTicks = (long) (FamilyConfig.courtshipDays * FamilyRules.TICKS_PER_DAY);
        // Tiro unione una sola volta al giorno per coppia (iniziatore UUID minore).
        if (now - family.courtshipSinceTick >= stableTicks
                && this.getUUID().compareTo(best.getUUID()) < 0
                && this.random.nextDouble() < FamilyRules.unionChance(
                        affinity.get(best.getUUID()), best.affinity.get(this.getUUID()))) {
            formCouple(level, now, best);
        }
    }

    private void clearCourtshipBoth(ServerLevel level) {
        if (family.courtshipPartnerId != null) {
            NpcEntity old = findNpc(level, family.courtshipPartnerId);
            if (old != null && this.getUUID().equals(old.family.courtshipPartnerId)) {
                old.family.clearCourtship();
            }
        }
        family.clearCourtship();
    }

    private void formCouple(ServerLevel level, long now, NpcEntity partner) {
        if (family.hasPartner() || partner.family.hasPartner()) return;
        String surname = Genealogy.surnameForCouple(family, partner.family, this.random);
        family.surname = surname;
        partner.family.surname = surname;
        family.partnerId = partner.getUUID();
        family.partnerName = partner.family.firstName;
        family.coupleSinceTick = now;
        family.clearCourtship();
        partner.family.partnerId = this.getUUID();
        partner.family.partnerName = family.firstName;
        partner.family.coupleSinceTick = now;
        partner.family.clearCourtship();
        partner.home = this.home; // casa di famiglia condivisa (v2: home comune del campo)
        updateDisplayName();
        partner.updateDisplayName();
        hearts(level, this);
        hearts(level, partner);
        announceNearby(level, family.fullName() + " e " + partner.family.fullName()
                + " ora stanno insieme!", 48);
        CultureService.record(level, home, "prima_coppia",
                family.fullName() + " e " + partner.family.fullName()
                        + " sono la prima coppia del campo.");
    }

    private void tryHaveChild(ServerLevel level, long now, NpcEntity partner, List<NpcEntity> camp) {
        int population = camp.size(); // bambini inclusi: stesso conteggio degli arrivi
        int food = countFood() + partner.countFood();
        int freeBeds = countFreeSleepingSpots(level, population);
        boolean healthyAndFed = this.getHealth() >= 14 && partner.getHealth() >= 14
                && foodLevel >= 10 && partner.foodLevel >= 10;
        int populationCap = isPreDiscoverySlow()
                ? Math.min(NpcLifeConfig.maxNpcsPerCamp, NpcLifeConfig.preDiscoveryMaxPopulation)
                : NpcLifeConfig.maxNpcsPerCamp;
        FamilyRules.CampContext context = new FamilyRules.CampContext(
                population, populationCap, freeBeds, food);
        if (!FamilyRules.canHaveChild(this.getUUID(), family, partner.getUUID(), partner.family,
                now, context, healthyAndFed)) return;
        if (this.random.nextDouble() > 0.5) return; // non deterministico al giorno esatto
        spawnBaby(level, now, partner);
    }

    private int countFood() {
        Item[] foods = {Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                Items.SWEET_BERRIES, Items.CARROT, Items.BAKED_POTATO};
        int total = 0;
        for (Item food : foods) total += countItem(food);
        return total;
    }

    /** Proxy v2 dei posti letto: letti veri + giacigli di fieno entro 12 blocchi
     *  da casa, solo in chunk caricati (mai generare terreno per contare). */
    private int countFreeSleepingSpots(ServerLevel level, int population) {
        if (home == null) return 0;
        // Il chiamante usa solo la soglia "almeno 1 posto libero":
        // fermarsi appena la capacita' supera la popolazione (risultato
        // cappato alla soglia utile, esito identico per il gate nascite).
        int needed = population <= 1 ? 0 : (population - 2) / 3 + 1;
        if (needed == 0) return 1;
        int spots = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        outer:
        for (int x = home.getX() - 12; x <= home.getX() + 12; x++) {
            for (int z = home.getZ() - 12; z <= home.getZ() + 12; z++) {
                if (!chunkLoaded(level, x, z)) continue;
                for (int y = home.getY() - 2; y <= home.getY() + 4; y++) {
                    BlockState state = level.getBlockState(pos.set(x, y, z));
                    if (state.is(Blocks.HAY_BLOCK)) spots++;
                    else if (state.is(BlockTags.BEDS)
                            && state.getValue(BedBlock.PART) == BedPart.HEAD) spots++;
                    if (spots >= needed) break outer;
                }
            }
        }
        int capacity = 2 + spots * 3;
        return Math.max(0, capacity - population);
    }

    private void spawnBaby(ServerLevel level, long now, NpcEntity partner) {
        NpcEntity baby = NpcLifeMod.NPC.create(level);
        if (baby == null) return;
        if (family.surname.isEmpty()) {
            String surname = Genealogy.surnameForChild(family, partner.family, this.random);
            family.surname = surname;
            partner.family.surname = surname;
            updateDisplayName();
            partner.updateDisplayName();
        }
        String name = pickChildName(partner);
        baby.moveTo((this.getX() + partner.getX()) / 2, this.getY(),
                (this.getZ() + partner.getZ()) / 2, this.getYRot(), 0);
        baby.home = this.home;
        baby.setLifeSpeedFactor(this.lifeSpeedFactor); // nasce al ritmo del campo
        baby.job = "nessuno"; // niente mestiere ne' kit da minore (ensureIdentity lo sa)
        baby.foodLevel = 16;
        baby.family.initialized = true;
        baby.family.firstName = name;
        baby.family.surname = family.surname;
        baby.family.ageDays = 0;
        baby.family.birthCamp = home == null ? null : home.immutable();
        baby.family.setParents(this.getUUID(), family.firstName, family,
                partner.getUUID(), partner.family.firstName, partner.family);
        CreativeGenius.Traits traits = CreativeGenius.rollAtBirth(baby.getUUID());
        baby.family.creativity = traits.creativity();
        baby.family.intelligence = traits.intelligence();
        baby.family.creativeGenius = traits.genius();
        baby.setCustomName(Component.literal(baby.family.fullName(name)));
        baby.setCustomNameVisible(true);
        baby.applyLifeStage(); // scala bebe' gia' alla nascita
        level.addFreshEntity(baby);
        family.addChild(baby.getUUID(), name);
        partner.family.addChild(baby.getUUID(), name);
        family.lastChildTick = now;
        partner.family.lastChildTick = now;
        hearts(level, this);
        hearts(level, partner);
        hearts(level, baby);
        announceNearby(level, "E' arrivato un bebe': " + baby.family.fullName(name)
                + ", di " + family.fullName() + " e " + partner.family.fullName() + "!", 48);
        CultureService.record(level, home, "prima_nascita",
                "Primo bebe' nato qui: " + baby.family.fullName(name) + ", di "
                        + family.fullName() + " e " + partner.family.fullName() + ".");
    }

    private String pickChildName(NpcEntity partner) {
        for (int i = 0; i < 12; i++) {
            String name = FamilyData.CHILD_NAMES[this.random.nextInt(FamilyData.CHILD_NAMES.length)];
            if (!name.equals(family.firstName) && !name.equals(partner.family.firstName)) return name;
        }
        return FamilyData.CHILD_NAMES[this.random.nextInt(FamilyData.CHILD_NAMES.length)];
    }

    /** Bebe'/bambino di giorno: segue chi lo accudisce, gioca vicino a casa. */
    private void tickChild(ServerLevel level, long now, boolean far) {
        if (!far) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return; // minore: fugge, non combatte (§5d)
        }
        NpcEntity caregiver = nearestCaregiver(level);
        if (caregiver != null) {
            if (!far) lookAtEntity(caregiver); // segue guardando chi lo accudisce
            double distSqr = this.distanceToSqr(caregiver);
            double follow = family.stage() == LifeStage.BABY ? 3 : 6;
            if (distSqr > follow * follow) {
                // Recupero graduale: piu' e' rimasto indietro, piu' trotta
                // (il bebe' ha base 0.55x: a 1.0 non terrebbe il passo).
                double followSpeed = distSqr > 12 * 12 ? 1.1
                        : distSqr > (follow + 3) * (follow + 3) ? 1.05 : 0.95;
                if (!far || distSqr > 16 * 16) {
                    navigateToEntity(caregiver, followSpeed, distSqr > 12 * 12);
                }
            } else if (!far && this.random.nextInt(4) == 0) {
                wanderNear(home, 8, 0.55); // gioca intorno a casa col giocattolo in mano
            }
        } else if (!far) {
            wanderNear(home, 10, 0.65);
        } else if (this.blockPosition().distSqr(home) > 64) {
            moveHome(level, 0.75);
        }
    }

    /** Adolescente: apprendistato leggero, niente mining profondo/combattimento. */
    private void tickTeen(ServerLevel level, long now, boolean far) {
        if (!far) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return; // teen: fugge, non combatte (§5d)
            NpcEntity mentor = nearestCaregiver(level);
            if (mentor != null) lookAtEntity(mentor); // apprendista: occhi sul mentore
            if (mentor != null && this.distanceToSqr(mentor) > 8 * 8) {
                double mentorDistSqr = this.distanceToSqr(mentor);
                navigateToEntity(mentor, mentorDistSqr > 16 * 16 ? 1.0 : 0.85,
                        mentorDistSqr > 16 * 16);
            } else {
                wanderNear(home, 14, 0.65);
            }
        } else if (this.blockPosition().distSqr(home) > 64) {
            moveHome(level, 0.75);
        }
        if (now >= nextBuildTick) {
            nextBuildTick = now + scaledInterval(800, 800);
            if (job.equals("raccoglitore")) plantSomething(level);
            else if (job.equals("costruttore")) buildSmallThing(level); // mai case intere da teen
        }
    }

    private NpcEntity nearestCaregiver(ServerLevel level) {
        NpcEntity best = null;
        double bestDist = Double.MAX_VALUE;
        UUID[] candidates = {family.parentIds[0], family.parentIds[1], family.adoptiveParentId};
        for (UUID candidate : candidates) {
            NpcEntity npc = findNpc(level, candidate);
            if (npc == null || !npc.isAlive()) continue;
            double dist = this.distanceToSqr(npc);
            if (dist < bestDist) { bestDist = dist; best = npc; }
        }
        return best;
    }

    private boolean hasMinorChild(ServerLevel level) {
        for (UUID childId : family.childIds) {
            NpcEntity child = findNpc(level, childId);
            if (child != null && child.family.stage().isMinor()) return true;
        }
        return false;
    }

    private List<NpcEntity> campNpcs(ServerLevel level, int radius) {
        if (home == null) return List.of(this);
        return level.getEntitiesOfClass(NpcEntity.class, new AABB(home).inflate(radius));
    }

    private NpcEntity findNpc(ServerLevel level, UUID id) {
        if (id == null) return null;
        var entity = level.getEntity(id);
        return entity instanceof NpcEntity npc ? npc : null;
    }

    private void updateDisplayName() {
        refreshNameplate();
    }

    /**
     * Targhetta leggibile senza spam: "Nome Cognome · mestiere" (mestiere
     * in grigio), solo nome per bebe'/bambini. La cache evita di ri-sincronizzare
     * il nome a ogni pensiero: si aggiorna solo quando nome/mestiere/fase
     * cambiano davvero (coppia, apprendistato, professione inventata...).
     */
    private void refreshNameplate() {
        if (family.firstName.isEmpty()) return;
        String name = family.fullName();
        String label = ""; // nameplate solo nome, come i giocatori (ruolo in dialogo)
        if (label == null || label.isBlank() || label.equals("nessuno")) label = "";
        // Cache sugli input: niente costruzione stringhe a ogni think.
        if (name.equals(lastPlateName) && label.equals(lastPlateLabel)
                && this.getCustomName() != null) return;
        lastPlateName = name;
        lastPlateLabel = label;
        String plate = label.isEmpty() ? name : name + " \u00b7 " + label;
        if (plate.equals(lastNameplate)
                && this.getCustomName() != null
                && plate.equals(this.getCustomName().getString())) return;
        lastNameplate = plate;
        if (label.isEmpty()) {
            this.setCustomName(Component.literal(name).withStyle(ChatFormatting.WHITE));
        } else {
            this.setCustomName(Component.literal(name).withStyle(ChatFormatting.WHITE)
                    .append(Component.literal(" \u00b7 " + label)
                            .withStyle(ChatFormatting.GRAY)));
        }
        this.setCustomNameVisible(true);
    }

    /**
     * Particelle ambientali rare, solo a player vicino (chiamato solo se
     * non "far") e con cadenza sfalsata di 3-6 secondi per NPC: coppia
     * vicina = cuoricini (un solo emettitore per coppia), sera/notte al
     * falo' di casa = scintilla, giorno al lavoro = segnale del mestiere
     * (mining sempre, resto una volta su tre). VisualEffects aggiunge la
     * guardia dura dei 32 blocchi: oltre, nessun pacchetto.
     */
    private void tickVisuals(ServerLevel level, long now) {
        if (now < nextVisualTick) return;
        nextVisualTick = now + 60 + this.random.nextInt(60);
        long dayTime = level.getDayTime() % 24000L;
        boolean evening = dayTime >= 11000 && dayTime < 13000;
        boolean night = dayTime >= 13000 && dayTime < 23000;

        UUID partnerId = family.hasPartner() ? family.partnerId
                : family.courtshipPartnerId;
        if (partnerId != null && this.getUUID().compareTo(partnerId) < 0) {
            NpcEntity partner = findNpc(level, partnerId);
            if (partner != null && partner.isAlive()
                    && this.distanceToSqr(partner) <= 6.0 * 6.0
                    && (evening || this.random.nextInt(3) == 0)) {
                VisualEffects.heartsBetween(level, this, partner,
                        family.hasPartner() ? 2 : 1);
                return;
            }
        }
        if (evening || night) {
            if (home != null && this.blockPosition().distSqr(home) <= 12.0 * 12.0) {
                BlockPos fire = findCampfireNearHome(level);
                if (fire != null) VisualEffects.campfire(level, fire);
            }
            return;
        }
        if (mineTarget != null) {
            VisualEffects.miningHit(level, mineTarget);
        } else if (!migrating && !family.stage().isChild()
                && job != null && !job.equals("nessuno")
                && this.random.nextInt(3) == 0) {
            VisualEffects.work(level, this, job, 1);
        }
    }

    /** Falo' vero a casa o nelle 4 celle vicine (controllo piccolo e raro). */
    private BlockPos findCampfireNearHome(ServerLevel level) {
        int[][] offsets = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] offset : offsets) {
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos pos = home.offset(offset[0], dy, offset[1]);
                if (chunkLoaded(level, pos)
                        && level.getBlockState(pos).is(Blocks.CAMPFIRE)) return pos;
            }
        }
        return null;
    }

    /** Etichetta mestiere per dialoghi: professione inventata se c'e', altrimenti job v1. */
    private String jobLabel() {
        CreativeGenius.NewProfession profession = family.profession();
        if (profession != null) return CreativeGenius.labelIt(profession);
        return family.stage().isChild() ? family.stage().labelIt()
                : roleLabelIt(effectiveRole());
    }

    private void hearts(ServerLevel level, NpcEntity npc) {
        VisualEffects.hearts(level, npc, 5); // guardato: niente pacchetti da lontano
    }

    private void announceNearby(ServerLevel level, String message, double radius) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(this) <= radius * radius) {
                player.sendSystemMessage(Component.literal(message));
            }
        }
    }

    /** Click destro su un minore: dialogo suo + regalo-giocattolo del player. */
    private void minorInteract(Player player, ItemStack held, String name) {
        ServerLevel level = (ServerLevel) this.level();
        ChildhoodInterests.Interest gifted = ChildhoodInterests.interestOfToy(
                BuiltInRegistries.ITEM.getKey(held.getItem()).toString());
        if (gifted != null && family.stage() != LifeStage.BABY) {
            if (!player.getAbilities().instabuild) held.shrink(1);
            ChildhoodInterests.recordGift(family.childhoodInterests, gifted);
            family.favoriteToy = ChildhoodInterests.defaultToyId(gifted);
            if (family.profession() == null) {
                this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(toyItem(gifted)));
            }
            hearts(level, this);
            player.sendSystemMessage(Component.literal("<" + name + "> Grazie! "
                    + ChildhoodInterests.childPhrase(gifted)));
            this.playSound(SoundEvents.VILLAGER_YES, 1.0f, 1.0f);
            return;
        }
        int age = (int) Math.floor(family.ageDays);
        String parents = family.parentNames[0].isEmpty() ? ""
                : " I miei genitori sono " + family.parentNames[0]
                        + (family.parentNames[1].isEmpty() ? "" : " e " + family.parentNames[1]) + ".";
        String line = family.stage() == LifeStage.BABY
                ? " (guarda i genitori e sorride)"
                : "Ciao! Sono " + name + ", ho " + age + " giorni. "
                        + ChildhoodInterests.childPhrase(family.dominantInterest()) + parents;
        String culturalHello = family.stage() == LifeStage.BABY ? ""
                : CultureService.greetingPhrase(level, this);
        player.sendSystemMessage(Component.literal("<" + name + "> "
                + (culturalHello.isEmpty() ? "" : culturalHello + "! ") + line));
        this.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
    }

    /** Riga familiare per il dialogo adulto: partner, figli, passione, lutto. */
    private String familyLine() {
        StringBuilder line = new StringBuilder();
        if (family.hasPartner() && !family.partnerName.isEmpty()) {
            line.append(" Vivo qui con ").append(family.partnerName);
            if (!family.childNames.isEmpty()) {
                line.append(" e con ").append(String.join(", ", family.childNames));
            }
            line.append(".");
        } else if (!family.partnerName.isEmpty()) {
            line.append(" Vivevo qui con ").append(family.partnerName).append(", mi manca.");
        } else if (!family.childNames.isEmpty()) {
            line.append(" I miei figli: ").append(String.join(", ", family.childNames)).append(".");
        }
        if (this.level() instanceof ServerLevel level && !family.childIds.isEmpty()) {
            NpcEntity child = findNpc(level, family.childIds.get(0));
            if (child != null) {
                String phrase = ChildhoodInterests.parentPhrase(
                        child.family.firstName, child.family.dominantInterest());
                if (!phrase.isEmpty()) line.append(" ").append(phrase);
            }
        }
        ChildhoodInterests.Interest interest = family.dominantInterest();
        if (interest != null && family.profession() == null) {
            line.append(" Da piccolo amavo ").append(ChildhoodInterests.labelIt(interest))
                    .append(", e mi e' rimasto nel cuore.");
        }
        if (family.isGrieving(this.level().getGameTime())) {
            line.append(" Sono giorni tristi per la nostra famiglia.");
        }
        return line.toString();
    }

    /**
     * Cliente NPC con bisogno vero (design_economia §2): se ha fame, non ha
     * pane e ha smeraldi, compra un pacco di pane dal negozio del campo entro
     * 16 blocchi (niente camminata dedicata in v2: la farà il goal v3).
     * Valida anche contratti stantii (datore chiuso/morto) e li libera.
     */
    private void tickEconomyCustomer(ServerLevel level, long now) {
        if (now < nextEconomyTick) return;
        nextEconomyTick = now + 1200 + this.random.nextInt(600); // ~1 volta/minuto
        if (family.stage().isMinor()) return; // minori: non comprano (li nutrono i genitori)
        EconomyConfig cfg = NpcLifeConfig.economyConfig();
        if (!cfg.economyEnabled) return;
        CampRegistry registry = CampRegistry.get(level);

        if (economyData.isEmployed()) {
            BusinessData employer = registry.businessById(economyData.employerBusinessId);
            if (employer == null || !employer.isOpen() || !employer.isEmployee(this.getUUID())) {
                economyData.clearEmployment();
            }
        }
        if (economyData.ownedBusinessId != null) {
            BusinessData owned = registry.businessById(economyData.ownedBusinessId);
            if (owned == null || !owned.isOpen() || !this.getUUID().equals(owned.ownerId)) {
                economyData.ownedBusinessId = null;
            }
        }

        // Commercio interno al campo: bisogni veri contro surplus vero,
        // smeraldi veri, transazione atomica, niente duplicazione.
        tryInternalTrade(level, cfg);
        // Cassa comune: routine visibile vai-alla-cassa (tickChestRoutine).
        tryCollectGifts(level);
        if (foodLevel >= 10 || countItem(Items.BREAD) > 0) return;
        BusinessData shop = EconomyService.nearestOpenSelling(
                registry.businesses(), this.blockPosition(), Items.BREAD, 16.0 * 16.0);
        if (shop == null || this.getUUID().equals(shop.ownerId)) return;
        PriceCatalog.Offer bread = PriceCatalog.offerFor(shop.sector, Items.BREAD);
        if (bread == null || !hasInventorySpaceFor(Items.BREAD, bread.bundleSize)) return;
        if (EconomyService.npcCustomerBuy(economyData, shop, bread, level.getDayTime(), cfg)) {
            addToInventory(new ItemStack(Items.BREAD, bread.bundleSize));
            registry.businessChanged();
            if (shop.shopPos != null) {
                rememberSpatial(level, SpatialMemory.PlaceKind.TRADE, shop.shopPos,
                        findStandPos(level, shop.shopPos),
                        SpatialMemory.DETAIL_SHOP, 0.0, true);
            }
        }
    }

    private void tryInternalTrade(ServerLevel level, EconomyConfig cfg) {
        Item need = foodLevel < 12 && countItem(Items.BREAD) == 0 ? Items.BREAD
                : "costruttore".equals(job) && countItem(Items.OAK_PLANKS) < 8 ? Items.OAK_PLANKS
                : countItem(Items.IRON_INGOT) == 0 && countItem(Items.COAL) == 0 ? null : null;
        if (need == null || economyData.walletEmeralds < 2) return;
        int bundle = need == Items.BREAD ? 4 : 16;
        int price = 2;
        if (!hasInventorySpaceFor(need, bundle)) return;
        for (NpcEntity other : campNpcs(level, 20)) {
            if (other == this || !other.isAlive() || other.family.stage().isMinor()) continue;
            int surplus = other.countItem(need) - (need == Items.BREAD ? 4 : 16);
            if (surplus < bundle) continue;
            if (!other.economyData.canEarn(price, cfg)) continue;
            // Atomico: valida tutto, poi muovi beni e denaro insieme.
            if (!economyData.spend(price)) return;
            if (!other.consumeItem(need, bundle)) { economyData.earn(price, cfg); return; }
            other.economyData.earn(price, cfg);
            addToInventory(new ItemStack(need, bundle));
            brain.recordOutcome("trade", "internal", true, 0.5);
            other.brain.recordOutcome("trade", "internal", true, 0.5);
            setAnimAction(ANIM_WAVE, 30);
            return;
        }
    }

    /** Doni del giocatore vicino al falo'/cassa: raccolti, depositati/usati,
     *  grazie breve. Mai oggetti lontani dal campo, mai casse giocatore. */
    private void tryCollectGifts(ServerLevel level) {
        if (home == null || this.blockPosition().distSqr(home) > 144) return;
        for (net.minecraft.world.entity.item.ItemEntity drop : level.getEntitiesOfClass(
                net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(home).inflate(8))) {
            if (!drop.isAlive() || drop.hasPickUpDelay()) continue;
            ItemStack stack = drop.getItem();
            if (stack.isEmpty()) continue;
            addToInventory(stack.copy());
            drop.discard();
            brain.recordOutcome("gift", "player", true, 0.7);
            Player player = level.getNearestPlayer(this, 16);
            if (player != null) {
                player.sendSystemMessage(Component.literal(
                        "<" + family.fullName() + "> Grazie, ci serve davvero."));
            }
            return;
        }
    }

    private void greetNearbyPlayer(ServerLevel level, long now) {
        if (family.stage() == LifeStage.BABY) return;
        if (now - lastGreetTick < 6000) return; // saluta al massimo ogni 5 minuti
        Player player = level.getNearestPlayer(this, 6.0);
        if (player == null || !this.hasLineOfSight(player)) return; // niente saluti attraverso i muri
        lastGreetTick = now;
        long dayTime = level.getDayTime() % 24000L;
        String hello = dayTime < 6000 ? "Buongiorno" : dayTime < 12000 ? "Ciao" : "Buonasera";
        // Saluti brevi e chiari: niente frasi poetiche oscure in chat.
        String line = family.stage().isMinor()
                ? ChildhoodInterests.childPhrase(family.dominantInterest())
                : switch (effectiveRole()) {
            case "costruttore" -> "Faccio il costruttore: sto sistemando il campo.";
            case "taglialegna" -> "Faccio il taglialegna: legna per tutti.";
            case "minatore" -> "Faccio il minatore: pietra e ferro dall'affioramento.";
            case "contadino" -> "Faccio il contadino: orto e raccolto.";
            case "cacciatore" -> "Faccio il cacciatore, con rispetto per gli animali.";
            case "cuoco" -> "Faccio il cuoco: pane e carne cotta per il campo.";
            case "fabbro" -> "Faccio il fabbro: attrezzi e armature al banco.";
            case "custode" -> "Custodisco cassa e magazzino del campo.";
            case "guardia" -> "Faccio la guardia: di notte pattuglio il recinto.";
            case "curatore" -> "Faccio il curatore: erbe e aiuto a chi sta male.";
            case "mercante" -> "Faccio il mercante: se ti serve qualcosa, chiedi.";
            case "esploratore" -> "Faccio l'esploratore: sono appena tornato da un giro.";
            default -> "Sto raccogliendo qui intorno.";
        };
        player.sendSystemMessage(Component.literal(
                "<" + family.fullName() + "> " + hello + ", "
                        + player.getDisplayName().getString() + "! " + line));
        this.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
        // Saluto visibile: guarda il player e alza la mano, se non sta
        // lavorando/minando/mangiando (in quel caso non interrompe la posa).
        lookAtEntity(player);
        if (animAction == ANIM_NONE || animAction == ANIM_REST
                || animAction == ANIM_CELEBRATE) {
            if (this.getNavigation().isDone()) faceToward(player.getX(), player.getZ());
            setAnimAction(ANIM_WAVE, 44);
        }
    }

    @Override
    public InteractionResult interactAt(Player player, Vec3 hitPos, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (this.level().isClientSide()) return InteractionResult.SUCCESS;
        // Si volta verso chi gli parla e saluta, se non e' in piena azione.
        lookAtEntity(player);
        if (animAction == ANIM_NONE || animAction == ANIM_WAVE
                || animAction == ANIM_REST || animAction == ANIM_CELEBRATE) {
            faceToward(player.getX(), player.getZ());
            setAnimAction(ANIM_WAVE, 36);
        }
        ItemStack held = player.getItemInHand(hand);
        String name = this.getDisplayName().getString();
        if (family.stage().isMinor()) {
            minorInteract(player, held, name);
            return InteractionResult.CONSUME;
        }
        ensureIdentity(); // mestiere mai null per prezzi/dialoghi
        ServerLevel serverLevel = (ServerLevel) this.level();
        // Libro in mano = "raccontami di questo posto": cronaca del campo,
        // senza consumare il libro e senza bloccare il commercio normale.
        if (held.is(Items.BOOK) || held.is(Items.WRITABLE_BOOK)) {
            String chronicle = CultureService.chronicleText(serverLevel, this);
            if (!chronicle.isEmpty()) {
                player.sendSystemMessage(Component.literal("<" + name + "> " + chronicle));
                this.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
                return InteractionResult.CONSUME;
            }
        }
        CampRegistry registry = CampRegistry.get(serverLevel);
        // Specialita' di bioma: il player intermediario vende qui cio'
        // che manca (prezzo di scarsita') prima del commercio normale.
        String specialty = TradeService.playerSpecialtyTrade(serverLevel, player, this, held);
        if (specialty != null) {
            player.sendSystemMessage(Component.literal("<" + name + "> " + specialty));
            this.playSound(SoundEvents.VILLAGER_TRADE, 1.0f, 1.0f);
            registry.businessChanged();
            return InteractionResult.CONSUME;
        }
        BusinessData business = registry.businessByOwner(this.getUUID());
        if (business != null) {
            String message = EconomyService.playerTrade(player, business,
                    serverLevel.getGameTime(), serverLevel.getDayTime(),
                    serverLevel.getDayTime() / 24000L, NpcLifeConfig.economyConfig());
            player.sendSystemMessage(Component.literal("<" + name + "> " + message));
            this.playSound(SoundEvents.VILLAGER_TRADE, 1.0f, 1.0f);
            registry.businessChanged();
            return InteractionResult.CONSUME;
        }
        // Scambio v1 allineato al catalogo prezzi: pacco e prezzo del settore
        // del mestiere (assi 16=2, pane 4=2, ferro 2=2, bussola 1=3 smeraldi).
        Item goodsItem = switch (job) {
            case "costruttore" -> Items.OAK_PLANKS;
            case "raccoglitore" -> Items.BREAD;
            case "mercante" -> Items.IRON_INGOT;
            default -> Items.COMPASS;
        };
        PriceCatalog.Offer offer = PriceCatalog.offerFor(PriceCatalog.sectorForJob(job), goodsItem);
        int bundle = offer != null ? offer.bundleSize : 1;
        int price = offer != null
                ? Math.max(1, (int) Math.ceil(offer.baseUnitPrice * bundle)) : 1;
        if (held.is(Items.EMERALD)) {
            long now = serverLevel.getGameTime();
            if (now - lastTradeTick < NpcLifeConfig.economyConfig().playerTradeCooldownTicks) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> Un attimo, sto servendo un altro cliente."));
                return InteractionResult.CONSUME;
            }
            // Niente fabbrica infinita: la merce esce dall'inventario vero
            // dell'NPC; senza scorta gli smeraldi restano al player.
            if (countItem(goodsItem) < bundle) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> Non ho abbastanza " + goodsItem.getDescription().getString()
                                + " da venderti adesso, torna quando ne ho raccolto."));
                this.playSound(SoundEvents.VILLAGER_NO, 1.0f, 1.0f);
                return InteractionResult.CONSUME;
            }
            if (held.getCount() < price) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> " + bundle + "x " + goodsItem.getDescription().getString()
                                + " costa " + price + " smeraldi."));
                this.playSound(SoundEvents.VILLAGER_NO, 1.0f, 1.0f);
                return InteractionResult.CONSUME;
            }
            if (!economyData.earn(price, NpcLifeConfig.economyConfig())) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> Ho le tasche piene di smeraldi, torna più tardi!"));
                return InteractionResult.CONSUME;
            }
            held.shrink(price); // anche in creativa, come il trade d'impresa: scambio conservato
            consumeItem(goodsItem, bundle);
            lastTradeTick = now;
            ItemStack goods = new ItemStack(goodsItem, bundle);
            if (!player.getInventory().add(goods)) player.drop(goods, false);
            player.sendSystemMessage(Component.literal(
                    "<" + name + "> Affare fatto! " + bundle + "x "
                            + goodsItem.getDescription().getString() + " per " + price + " smeraldi."));
            this.playSound(SoundEvents.VILLAGER_YES, 1.0f, 1.0f);
        } else {
            String[] openings = {"Ciao. ", "Ehi, ciao. ", "Buongiorno a te. ", "Ah, sei tu. "};
            String opening = openings[Math.floorMod((int) (serverLevel.getGameTime() / 6000)
                    + this.getUUID().hashCode(), openings.length)];
            String need = "Faccio il " + jobLabel() + " qui al campo. "
                    + (foodLevel < 10 ? "A dire il vero ho una fame che non ci vedo. "
                    : countLogs() < 4 ? "Mi servirebbe legno, qui intorno scarseggia. "
                    : brain.spatial().countOfKind(SpatialMemory.PlaceKind.WOOD)
                            + brain.spatial().countOfKind(SpatialMemory.PlaceKind.MINING) > 0
                        ? "So dove trovare legno e pietra qui intorno, ci torno quando serve. "
                    : "Qui ce la caviamo, un giorno alla volta. ");
            player.sendSystemMessage(Component.literal(
                    "<" + family.fullName() + "> " + opening + need
                            + familyLine() + CultureService.dialogueLine(serverLevel, this)
                            + TradeService.dialogueLine(serverLevel, this) + " "
                            + "Se ti serve " + goodsItem.getDescription().getString()
                            + ", te ne do " + bundle + " per " + price + " smeraldi."));
            this.playSound(SoundEvents.VILLAGER_TRADE, 1.0f, 1.0f);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("NpcDataVersion", 1);
        brain.save(tag);
        tag.putString("NpcJob", job == null ? "" : job);
        tag.putInt("NpcBuilds", buildsDone);
        tag.putLong("NpcMetricBroken", metrics.blocksBroken);
        tag.putLong("NpcMetricPlaced", metrics.blocksPlaced);
        tag.putLong("NpcMetricDeposited", metrics.itemsDeposited);
        tag.putLong("NpcMetricWithdrawn", metrics.itemsWithdrawn);
        tag.putLong("NpcMetricCrafted", metrics.itemsCrafted);
        tag.putLong("NpcMetricPlaces", metrics.placesLearned);
        tag.putLong("NpcMetricReturns", metrics.knownPlaceReturns);
        tag.putLong("NpcMetricRoutes", metrics.routeReuses);
        if (vitality.initialized()) {
            tag.putDouble("NpcVitality", vitality.remainingTicks());
            tag.putDouble("NpcVitalityGrace", vitality.graceRemainingTicks());
            tag.putBoolean("NpcVitalityWarnedLow", vitality.warnedLow());
            tag.putBoolean("NpcVitalityWarnedCritical", vitality.warnedCritical());
        }
        tag.putLong("NpcSpatialShareDay", lastSpatialShareDay);
        tag.putString("NpcObjective", objectiveFocusId);
        tag.putString("NpcObjectiveTask", objectiveTask);
        tag.putInt("NpcHouses", housesBuilt);
        tag.putBoolean("NpcMigrating", migrating);
        tag.putInt("NpcCaravanPhase", caravanPhase);
        if (caravanDest != null) {
            tag.putInt("NpcCaravanDestX", caravanDest.getX());
            tag.putInt("NpcCaravanDestY", caravanDest.getY());
            tag.putInt("NpcCaravanDestZ", caravanDest.getZ());
        }
        if (caravanHome != null) {
            tag.putInt("NpcCaravanHomeX", caravanHome.getX());
            tag.putInt("NpcCaravanHomeY", caravanHome.getY());
            tag.putInt("NpcCaravanHomeZ", caravanHome.getZ());
        }
        tag.putString("NpcCaravanCargo", caravanCargoItemId == null ? "" : caravanCargoItemId);
        if (caravanGroupId != null) tag.putUUID("NpcCaravanGroup", caravanGroupId);
        tag.putBoolean("NpcCaravanLeader", caravanLeader);
        tag.putLong("NpcCaravanStart", caravanStartTick);
        tag.putLong("NpcMigrateStart", migrateStartTick);
        tag.putDouble("NpcMigrateAngle", migrateAngle);
        tag.putLong("NpcNextHunger", nextHungerTick);
        tag.putInt("NpcFood", foodLevel);
        tag.putBoolean("NpcKit", kitGiven);
        economyData.saveTo(tag);
        ListTag inv = new ListTag();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()) {
                CompoundTag slot = new CompoundTag();
                slot.putByte("Slot", (byte) i);
                slot.put("Stack", stack.save(this.level().registryAccess()));
                inv.add(slot);
            }
        }
        tag.put("NpcInventory", inv);
        if (eatFoodItem != null) {
            var foodId = BuiltInRegistries.ITEM.getKey(eatFoodItem);
            if (foodId != null) tag.putString("NpcEatFood", foodId.toString());
            if (eatPrevHandItem != null) {
                var prevId = BuiltInRegistries.ITEM.getKey(eatPrevHandItem);
                if (prevId != null) tag.putString("NpcEatPrevHand", prevId.toString());
            }
            long remaining = Math.max(1, Math.min(34,
                    eatRestoreTick - this.level().getGameTime()));
            tag.putLong("NpcEatRemaining", remaining);
        }
        // Checkpoint progresso visibile/impegno: letto, giaciglio, cantiere, bisogno.
        tag.putInt("NpcMinedSinceMeal", minedSinceMeal);
        tag.putString("NpcCampNeed", campNeedKind == null ? "" : campNeedKind);
        tag.putString("NpcRole", role == null ? "" : role);
        tag.putLong("NpcLastEveningDepositDay", lastEveningDepositDay);
        if (bedPos != null) {
            tag.putInt("NpcBedX", bedPos.getX());
            tag.putInt("NpcBedY", bedPos.getY());
            tag.putInt("NpcBedZ", bedPos.getZ());
        }
        if (sleepSpotPos != null) {
            tag.putInt("NpcSleepSpotX", sleepSpotPos.getX());
            tag.putInt("NpcSleepSpotY", sleepSpotPos.getY());
            tag.putInt("NpcSleepSpotZ", sleepSpotPos.getZ());
        }
        if (buildLot != null) {
            tag.putInt("NpcBuildLotX", buildLot.getX());
            tag.putInt("NpcBuildLotY", buildLot.getY());
            tag.putInt("NpcBuildLotZ", buildLot.getZ());
            tag.putInt("NpcBuildStage", buildStage);
            tag.putInt("NpcBuildMissing", buildMaterialsMissing);
        }
        family.save(tag);    // compound NpcFamily (eta', partner, figli, tratti, interessi)
        affinity.save(tag);  // lista NpcAffinity (max 24 voci)
        if (home != null) {
            tag.putInt("HomeX", home.getX());
            tag.putInt("HomeY", home.getY());
            tag.putInt("HomeZ", home.getZ());
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        brain.load(tag);
        job = null;
        home = null;
        foodLevel = 16;
        mineTarget = null;
        mineKind = null;
        mineProgress = 0;
        deathDropped = false;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            inventory.setItem(i, ItemStack.EMPTY);
        }
        if (tag.contains("NpcJob")) {
            String savedJob = tag.getString("NpcJob");
            job = savedJob.isBlank() ? null : savedJob; // null: ensureIdentity assegna a caso
        }
        buildsDone = Math.max(0, Math.min(100000, tag.getInt("NpcBuilds")));
        metrics.blocksBroken = Math.max(0, tag.getLong("NpcMetricBroken"));
        metrics.blocksPlaced = Math.max(0, tag.getLong("NpcMetricPlaced"));
        metrics.itemsDeposited = Math.max(0, tag.getLong("NpcMetricDeposited"));
        metrics.itemsWithdrawn = Math.max(0, tag.getLong("NpcMetricWithdrawn"));
        metrics.itemsCrafted = Math.max(0, tag.getLong("NpcMetricCrafted"));
        metrics.placesLearned = Math.max(0, tag.getLong("NpcMetricPlaces"));
        metrics.knownPlaceReturns = Math.max(0, tag.getLong("NpcMetricReturns"));
        metrics.routeReuses = Math.max(0, tag.getLong("NpcMetricRoutes"));
        // Vecchi save senza chiavi: timer pieno (restore), mai zero.
        vitality.restore(tag.contains("NpcVitality") ? tag.getDouble("NpcVitality") : -1,
                tag.contains("NpcVitalityGrace") ? tag.getDouble("NpcVitalityGrace") : -1,
                tag.getBoolean("NpcVitalityWarnedLow"),
                tag.getBoolean("NpcVitalityWarnedCritical"),
                NpcLifeConfig.vitalitySettings());
        vitalityBand = vitality.band(NpcLifeConfig.vitalitySettings());
        lastVitalityTick = -1;
        vitalitySnapshotReady = false;
        lastVitalityPos = null;
        movedAnchorPos = null;
        recoverySinceTick = -1;
        recoveryStartPos = null;
        lastSpatialShareDay = tag.contains("NpcSpatialShareDay")
                ? tag.getLong("NpcSpatialShareDay") : -1;
        objectiveFocusId = tag.getString("NpcObjective");
        objectiveTask = tag.getString("NpcObjectiveTask");
        housesBuilt = Math.max(0, Math.min(100000, tag.getInt("NpcHouses")));
        migrating = tag.getBoolean("NpcMigrating");
        caravanPhase = Math.max(CARAVAN_NONE,
                Math.min(CARAVAN_RETURN, tag.getInt("NpcCaravanPhase")));
        caravanDest = tag.contains("NpcCaravanDestX")
                ? new BlockPos(tag.getInt("NpcCaravanDestX"), tag.getInt("NpcCaravanDestY"),
                        tag.getInt("NpcCaravanDestZ")) : null;
        caravanHome = tag.contains("NpcCaravanHomeX")
                ? new BlockPos(tag.getInt("NpcCaravanHomeX"), tag.getInt("NpcCaravanHomeY"),
                        tag.getInt("NpcCaravanHomeZ")) : null;
        caravanCargoItemId = tag.getString("NpcCaravanCargo");
        caravanGroupId = tag.hasUUID("NpcCaravanGroup") ? tag.getUUID("NpcCaravanGroup") : null;
        caravanLeader = tag.getBoolean("NpcCaravanLeader");
        caravanStartTick = tag.contains("NpcCaravanStart") ? tag.getLong("NpcCaravanStart") : -1;
        if (caravanPhase != CARAVAN_NONE && (caravanDest == null || caravanHome == null
                || caravanDest.equals(caravanHome) || migrating)) {
            caravanPhase = CARAVAN_NONE; // stato incoerente: niente viaggio fantasma/doppio
            caravanCargoItemId = "";
            caravanGroupId = null;
            caravanLeader = false;
        }
        if (caravanPhase != CARAVAN_NONE && caravanGroupId == null) {
            caravanGroupId = UUID.randomUUID(); // salvataggi precedenti: gruppo singolo
            caravanLeader = true;
        }
        this.entityData.set(DATA_BACKPACK, caravanPhase != CARAVAN_NONE);
        migrateStartTick = tag.contains("NpcMigrateStart") ? tag.getLong("NpcMigrateStart") : -1;
        migrateAngle = tag.contains("NpcMigrateAngle")
                ? tag.getDouble("NpcMigrateAngle") : Double.NaN;
        nextHungerTick = tag.contains("NpcNextHunger") ? tag.getLong("NpcNextHunger") : 0;
        timersJittered = false; // timer sfalsati al primo pensiero dopo il reload
        if (tag.contains("NpcFood")) foodLevel = Math.max(0, Math.min(20, tag.getInt("NpcFood")));
        kitGiven = tag.getBoolean("NpcKit");
        economyData.loadFrom(tag); // tag v1 senza chiavi Eco*: default, tratto -1
        ListTag inv = tag.getList("NpcInventory", Tag.TAG_COMPOUND);
        for (int i = 0; i < inv.size() && i < 64; i++) {
            CompoundTag entry = inv.getCompound(i);
            if (entry.contains("Stack", Tag.TAG_COMPOUND)) {
                int slot = entry.getByte("Slot") & 0xFF;
                if (slot >= inventory.getContainerSize()) continue;
                ItemStack.parse(this.level().registryAccess(), entry.getCompound("Stack"))
                        .ifPresent(stack -> inventory.setItem(slot, stack));
            } else {
                ItemStack.parse(this.level().registryAccess(), entry)
                        .ifPresent(stack -> inventory.addItem(stack));
            }
        }
        minedSinceMeal = Math.max(0, Math.min(3, tag.getInt("NpcMinedSinceMeal")));
        campNeedKind = tag.getString("NpcCampNeed");
        role = tag.getString("NpcRole");
        if (!campNeedKind.equals("legno") && !campNeedKind.equals("pietra")
                && !campNeedKind.equals("cibo") && !campNeedKind.equals("ferro")
                && !campNeedKind.equals("lana")) campNeedKind = "";
        lastEveningDepositDay = tag.contains("NpcLastEveningDepositDay")
                ? tag.getLong("NpcLastEveningDepositDay") : -1;
        bedPos = tag.contains("NpcBedX")
                ? new BlockPos(tag.getInt("NpcBedX"), tag.getInt("NpcBedY"),
                        tag.getInt("NpcBedZ")) : null;
        sleepSpotPos = tag.contains("NpcSleepSpotX")
                ? new BlockPos(tag.getInt("NpcSleepSpotX"), tag.getInt("NpcSleepSpotY"),
                        tag.getInt("NpcSleepSpotZ")) : null;
        buildLot = tag.contains("NpcBuildLotX")
                ? new BlockPos(tag.getInt("NpcBuildLotX"), tag.getInt("NpcBuildLotY"),
                        tag.getInt("NpcBuildLotZ")) : null;
        buildStage = buildLot == null ? 0
                : Math.max(0, Math.min(200, tag.getInt("NpcBuildStage")));
        buildMaterialsMissing = Math.max(0, tag.getInt("NpcBuildMissing"));
        routinePhase = ROUTINE_NONE;
        sleepingInBed = false;
        sleepingOnHay = false;
        huntTargetId = null;
        if (!this.level().isClientSide()) this.setPose(Pose.STANDING);
        family.load(tag);    // chiave assente (mondo v1) = adulto single da inizializzare
        affinity.load(tag);
        appliedStage = null; // scala riapplicata al primo think
        appliedScale = -1.0;
        animAction = ANIM_NONE; // pose transienti: mai riprese da NBT
        eatFoodItem = null;
        eatPrevHandItem = null;
        if (tag.contains("NpcEatFood")) {
            var foodId = net.minecraft.resources.ResourceLocation.tryParse(tag.getString("NpcEatFood"));
            Item food = foodId == null ? null : BuiltInRegistries.ITEM.get(foodId);
            if (food != null && food != Items.AIR) {
                eatFoodItem = food;
                var prevId = net.minecraft.resources.ResourceLocation.tryParse(
                        tag.getString("NpcEatPrevHand"));
                Item prev = prevId == null ? null : BuiltInRegistries.ITEM.get(prevId);
                eatPrevHandItem = prev == Items.AIR ? null : prev;
                long remaining = Math.max(1, Math.min(34, tag.getLong("NpcEatRemaining")));
                eatRestoreTick = this.level().getGameTime() + remaining;
                animAction = ANIM_EAT;
            }
        }
        lastAgeTick = -1;
        nextFamilyDayTick = -1;
        if (tag.contains("HomeX")) {
            home = new BlockPos(tag.getInt("HomeX"), tag.getInt("HomeY"), tag.getInt("HomeZ"));
        }
    }

    @Override
    public void die(DamageSource source) {
        ServerLevel level = this.level() instanceof ServerLevel serverLevel ? serverLevel : null;
        if (level != null) {
            finishEating(); // cibo consumato, attrezzo rimesso: drop coerenti sotto
            setAnimAction(ANIM_NONE, 1); // niente posa sul corpo che cade
            if (sleepingInBed) wakeUp(level, level.getGameTime());
            if (bedPos != null) setBedOccupied(level, bedPos, false);
            endRoutine();
        }
        if (level != null) {
            CampRegistry.get(level).recordDeadNpc(this.getUUID(), level.getDayTime() / 24000L);
        }
        if (level != null && !deathDropped) {
            deathDropped = true;
            cleanupEconomyOnDeath(level); // prima: la cassa impresa rimborsa nel portafoglio
            // Inventario vero a terra, come un player.
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (!stack.isEmpty()) this.spawnAtLocation(stack.copy());
                inventory.setItem(i, ItemStack.EMPTY);
            }
            // Portafoglio in smeraldi veri (stack da 64).
            int wallet = economyData.walletEmeralds;
            economyData.walletEmeralds = 0;
            while (wallet > 0) {
                int amount = Math.min(64, wallet);
                this.spawnAtLocation(new ItemStack(Items.EMERALD, amount));
                wallet -= amount;
            }
        }
        super.die(source); // equipaggiamento: drop chance 1.0 dal costruttore
        if (level == null || !FamilyConfig.familyEnabled) return;
        long now = level.getGameTime();
        long griefUntil = now + (long) (FamilyConfig.griefDays * FamilyRules.TICKS_PER_DAY);
        List<NpcEntity> camp = campNpcs(level, 48);
        boolean hadFamily = family.hasPartner() || !family.childIds.isEmpty();
        // Corteggiamento in corso: libera l'altro lato.
        NpcEntity courted = findNpc(level, family.courtshipPartnerId);
        if (courted != null && this.getUUID().equals(courted.family.courtshipPartnerId)) {
            courted.family.clearCourtship();
        }
        for (NpcEntity other : camp) {
            if (other == this) continue;
            boolean partner = this.getUUID().equals(other.family.partnerId);
            boolean myChild = isChildOf(other, this.getUUID());
            boolean myParent = other.getUUID().equals(family.parentIds[0])
                    || other.getUUID().equals(family.parentIds[1])
                    || other.getUUID().equals(family.adoptiveParentId);
            if (partner) other.family.clearPartner(); // vedovo: nome in memoria, coppia chiusa
            if (partner || myChild || myParent) other.family.griefUntilTick = griefUntil;
        }
        family.clearPartner();
        family.clearCourtship();
        // Adozione: figli piccoli presenti senza l'altro genitore al campo.
        for (NpcEntity child : camp) {
            if (!child.family.stage().isChild() || !isChildOf(child, this.getUUID())) continue;
            boolean caregiverPresent = false;
            for (NpcEntity candidate : camp) {
                if (candidate == this || candidate == child) continue;
                if (candidate.family.stage().isMinor()) continue;
                if (candidate.getUUID().equals(child.family.parentIds[0])
                        || candidate.getUUID().equals(child.family.parentIds[1])
                        || candidate.getUUID().equals(child.family.adoptiveParentId)) {
                    caregiverPresent = true;
                    break;
                }
            }
            if (caregiverPresent) continue;
            NpcEntity adoptive = null;
            float bestAffinity = -Float.MAX_VALUE;
            for (NpcEntity candidate : camp) {
                if (candidate == this || candidate.family.stage().isMinor()) continue;
                float value = child.affinity.get(candidate.getUUID());
                if (value > bestAffinity) { bestAffinity = value; adoptive = candidate; }
            }
            if (adoptive != null) {
                child.family.adoptiveParentId = adoptive.getUUID();
                child.family.adoptiveParentName = adoptive.family.firstName;
                child.home = adoptive.home;
                announceNearby(level, child.family.fullName() + " verra' accudito da "
                        + adoptive.family.fullName() + ".", 48);
            }
        }
        if (hadFamily) {
            announceNearby(level, family.fullName() + " ci ha lasciato. "
                    + "La sua famiglia lo ricordera'.", 48);
        }
    }

    /**
     * Pulizia economia alla morte con i metodi esistenti: impresa propria chiusa
     * via EconomyService.closeBusiness (cassa rimborsata nel portafoglio fino al
     * tetto, dipendenti liberati), contratto da dipendente rimosso dall'impresa
     * datrice, riferimento fornitore azzerato. Merci in magazzino e cassa oltre
     * il tetto restano registrati nell'impresa chiusa (non duplicati ne' persi
     * dal registro, ma non droppati: servirebbe un metodo di drop stock).
     */
    private void cleanupEconomyOnDeath(ServerLevel level) {
        CampRegistry registry = CampRegistry.get(level);
        boolean changed = false;
        BusinessData owned = registry.businessByOwner(this.getUUID());
        if (owned == null && economyData.ownedBusinessId != null) {
            owned = registry.businessById(economyData.ownedBusinessId);
        }
        if (owned != null && owned.isOpen()) {
            List<UUID> exEmployees = EconomyService.closeBusiness(
                    owned, economyData, NpcLifeConfig.economyConfig());
            for (UUID exId : exEmployees) {
                NpcEntity ex = findNpc(level, exId);
                if (ex != null && owned.id.equals(ex.economyData.employerBusinessId)) {
                    ex.economyData.clearEmployment();
                }
            }
            changed = true;
        }
        economyData.ownedBusinessId = null;
        if (economyData.isEmployed()) {
            BusinessData employer = registry.businessById(economyData.employerBusinessId);
            if (employer != null) {
                employer.employees.removeIf(e -> this.getUUID().equals(e.npcId));
                changed = true;
            }
            economyData.clearEmployment();
        }
        for (BusinessData business : registry.businesses()) {
            if (business.removeSupplier(this.getUUID())) changed = true;
        }
        if (changed) registry.businessChanged();
    }

    private boolean isChildOf(NpcEntity child, UUID parentId) {
        return parentId != null && (parentId.equals(child.family.parentIds[0])
                || parentId.equals(child.family.parentIds[1])
                || parentId.equals(child.family.adoptiveParentId));
    }

    @Override
    protected SoundEvent getAmbientSound() { return SoundEvents.VILLAGER_AMBIENT; }
    @Override
    protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.VILLAGER_HURT; }
    @Override
    protected SoundEvent getDeathSound() { return SoundEvents.VILLAGER_DEATH; }
}
