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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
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
import it.alex.npclife.brain.GoalKind;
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
    private Vec3 stuckCheckPos = null;       // watchdog incastro
    private long nextStuckCheckTick = 0;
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

    public NpcEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.paceFactor = 0.93 + ((this.getUUID().hashCode() & 0xFF) / 255.0) * 0.14;
        this.setPersistenceRequired();
        // Come un player: sa passare/aprire le porte lungo il percorso.
        if (this.getNavigation() instanceof GroundPathNavigation groundNav) {
            groundNav.setCanOpenDoors(true);
            groundNav.setCanPassDoors(true);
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
            TradeService.onArrived(level, this);
            return;
        }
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
        Item[] foods = {Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                Items.SWEET_BERRIES, Items.CARROT, Items.BAKED_POTATO};
        for (Item food : foods) {
            int count = countItem(food);
            if (count >= 2 || (count >= 1 && foodLevel >= 16)) {
                if (!consumeItem(food, 1)) continue;
                other.foodLevel = Math.min(20, other.foodLevel + 6);
                other.heal(1.0f);
                brain.recordHelp(other.getUUID(), false, 35);
                other.brain.recordHelp(this.getUUID(), true, 35);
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
        long now = this.level().getGameTime();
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
     * Watchdog incastro: path attivo ma quasi fermo per 2 secondi lontano
     * dalla meta = incastrato (porta bloccata, angolo, altro NPC). Ferma,
     * breve pausa se calmo, poi il think riprova con meta/path nuovi
     * invece di vibrare contro l'ostacolo. In acqua non interviene
     * (nuoto lento legittimo), in urgenza niente pausa.
     */
    private ServerLevel level0() { return (ServerLevel) this.level(); }

    private void stuckWatchdog(long now) {
        if (now < nextStuckCheckTick) return;
        nextStuckCheckTick = now + 40;
        Vec3 pos = this.position();
        boolean noProgress = stuckCheckPos != null
                && pos.distanceToSqr(stuckCheckPos) < 0.16
                && navTargetPos != null && pos.distanceToSqr(navTargetPos) > 4.0
                && now - lastNavIssueTick >= 40;
        if (noProgress && (!this.getNavigation().isDone() || this.isInWater()
                || this.getNavigation().isDone())) {
            // Contratto anti-stuck: abbandona meta, registra fallimento
            // (apprendimento), sceglie altro al prossimo think.
            brain.recordDanger(this.blockPosition(), 0.55);
            brain.recordOutcome("move", "blocked", false, 0.6);
            if (mineTarget != null) {
                blacklistMine(mineTarget, mineKind, now);
                clearMineTarget(level0());
            }
            stopNavigation();
            nextWanderTick = Math.max(nextWanderTick, now + 20 + this.random.nextInt(20));
            nextActionTick = Math.min(nextActionTick, now + 40);
            stuckCheckPos = null;
            return;
        }
        stuckCheckPos = pos;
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
            brain.recordDanger(this.blockPosition(), 0.95);
            brain.recordOutcome("avoid", "fire", false, 0.9);
            BlockPos spot = homeSpot(level);
            navigateToForced(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 1.2);
            return;
        }
        // In acqua: esci verso casa/riva, non galleggiare fermo.
        if (this.isInWater() && home != null && now % 20 == 0) {
            BlockPos spot = homeSpot(level);
            if (this.blockPosition().distSqr(spot) > 4) {
                navigateTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 1.0, true);
            }
        }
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
        // Dopo AI/movimento vanilla, prima del prossimo spostamento:
        // rotazioni limitate e controllo incastro, ogni tick (non solo think).
        smoothRotations(yawBefore, bodyYawBefore, headYawBefore, pitchBefore);
        ServerLevel level = (ServerLevel) this.level();
        long now = level.getGameTime();
        stuckWatchdog(now);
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
        ensureEconomyIdentity(); // v1/adulti: tratto+dotazione una tantum (minori esclusi)
        long brainDayTime = level.getDayTime() % 24000L;
        GoalKind brainGoal = decideBrain(level, now, far,
                brainDayTime >= 13000 && brainDayTime < 23000,
                brainDayTime >= 11000 && brainDayTime < 13000);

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

        long dayTime = level.getDayTime() % 24000L;
        boolean night = dayTime >= 13000 && dayTime < 23000;
        boolean evening = dayTime >= 11000 && dayTime < 13000;

        if (night || evening) {
            if (tickCombat(level, now)) return; // mai indifeso di notte; minori/creeper = fuga
            if (tryEat(now)) return;
        }
        if (night) {
            // Notte: dentro la capanna/rifugio a nord del falo', non esposto.
            BlockPos shelter = home.offset(Math.floorMod(this.getUUID().hashCode(), 3) - 1, 0, -5);
            if (this.blockPosition().distSqr(shelter) > 4) {
                if (chunkLoaded(level, shelter)) {
                    navigateTo(shelter.getX() + 0.5, shelter.getY(), shelter.getZ() + 0.5, 0.85, false);
                } else moveHome(level, 0.8);
            } else {
                stopNavigation();
                // Riposo a casa: testa china (rinnovato a ogni think, anche
                // lontano: durata sopra il think LOD far di default).
                if (animAction == ANIM_NONE || animAction == ANIM_REST) {
                    setAnimAction(ANIM_REST, 160);
                }
                if (now % 40 == 0) {
                    VisualEffects.emit(level, ParticleTypes.HAPPY_VILLAGER,
                            this.getX(), this.getY() + 2.1, this.getZ(), 1, 0.1, 0.0);
                }
            }
            return;
        }
        if (evening) {
            // Sera: rientra verso l'accampamento, si accende il fuoco (se ha i materiali)
            moveHome(level, 0.72);
            maybePlaceCampfire(level, home);
            return;
        }

        if (family.stage().isChild()) { tickChild(level, now, far); return; }
        if (family.stage() == LifeStage.TEEN) { tickTeen(level, now, far); return; }
        // Pre-scoperta niente economia: imprese solo nei campi scoperti
        // (CampManager.tickEconomy li salta gia'), niente clienti a vuoto.
        if (!isPreDiscoverySlow()) tickEconomyCustomer(level, now);
        if (brainGoal == GoalKind.FAMILY) {
            // Decisione centrale: figlio affamato/famiglia critica interrompe
            // lavoro/mining; il mining resta checkpoint e riprende dopo.
            feedMinorChildren(level);
            if (tryEat(now)) return;
            moveHome(level, 0.85);
            return;
        }
        if (brainGoal == GoalKind.SEEK_FOOD && foodLevel <= 8 && !far) {
            // Cerca cibo vero raccogliendo/minando secondo mestiere sotto;
            // niente cibo dal nulla, la cascata resta esecutore.
            collectNearbyDrops(level);
        }

        // Bisogni player-like prima del lavoro: mangiare, difendersi, craftare.
        if (!far) {
            if (tickCombat(level, now)) return;
            if (tryEat(now)) return;
            maybeCraftAndEquip(level, now);
            collectNearbyDrops(level);
            // Se sta minando un blocco, continua finche' non lo rompe (azione vera).
            if (mineTarget != null) { tickMining(level, now); return; }
            // Appena minato: resta vicino finche' scade il pickup delay dei drop.
            if (now < pendingCollectUntilTick) { return; } // collect gia' fatto sopra in questo think
        }

        // Giorno: vita vera, secondo il mestiere.
        // Lontano dal player (LOD): niente vagabondaggio/pathfinding continuo,
        // resta al campo e fa solo il lavoro graduale (costruisce/pianta piano).
        if (far) {
            if (this.blockPosition().distSqr(home) > 64) moveHome(level, 0.75);
            // Raccolta lenta pre-scoperta: senza, un campo mai visto non
            // accumulerebbe mai risorse (kit iniziale e basta) e le case
            // sarebbero impossibili. Solo al ritmo lento, timer scalati,
            // stessi guardrail mining (chunk caricati, anti-griefing).
            // Un mining iniziato vicino al player puo' finire anche da lontano.
            if (mineTarget != null) { tickMining(level, now); return; }
            if (now < pendingCollectUntilTick) { collectNearbyDrops(level); return; }
            if (isPreDiscoverySlow()) {
                maybeCraftAndEquip(level, now); // tronchi raccolti -> assi/attrezzi
                if (now >= nextActionTick && !job.equals("mercante")) {
                    String kind = job.equals("esploratore") ? "stone" : "log";
                    boolean needs = kind.equals("stone")
                            ? countItem(Items.COBBLESTONE) < 16
                            : countLogs() < 8 && countItem(Items.OAK_PLANKS) < HOUSE_PLANK_COST;
                    if (needs && startMining(level, kind)) {
                        // Timer scalato (scadenza in tempo di gioco: con la
                        // rotazione vale circa una raccolta a turno, a gocce).
                        nextActionTick = now + scaledInterval(2000, 2000);
                        return;
                    }
                    nextActionTick = now + scaledInterval(600, 600); // niente da raccogliere: riprova piano
                }
            }
            if (now >= nextBuildTick) {
                if (job.equals("costruttore") && buildsDone < effectiveBuildCap(60)) {
                    nextBuildTick = now + scaledInterval(600, 600);
                    if (housesBuilt < effectiveHouseCap()
                            && countItem(Items.OAK_PLANKS) >= HOUSE_PLANK_COST
                             ) buildHouse(level);
                    else if (!savingForHouse()) buildSmallThing(level);
                } else if (job.equals("raccoglitore") && buildsDone < effectiveBuildCap(80)) {
                    nextBuildTick = now + scaledInterval(600, 600);
                    plantSomething(level);
                }
            }
            return;
        }
        switch (job) {
            case "costruttore" -> {
                int plankGoal = housesBuilt < effectiveHouseCap() ? HOUSE_PLANK_COST : 16;
                if (countItem(Items.OAK_PLANKS) >= 16 && now >= nextBuildTick
                        && buildsDone < effectiveBuildCap(60)) {
                    nextBuildTick = now + scaledInterval(600, 600);
                    if (housesBuilt < effectiveHouseCap() && countItem(Items.OAK_PLANKS) >= HOUSE_PLANK_COST) buildHouse(level);
                    else if (!savingForHouse()) buildSmallThing(level);
                    return;
                }
                if (now >= nextActionTick
                        && countItem(Items.OAK_PLANKS) + countLogs() * 4 < plankGoal) {
                    nextActionTick = now + 100;
                    if (startMining(level, "log")) return;
                }
                if (now >= nextActionTick && countItem(Items.COBBLESTONE) < 8
                        && startMining(level, "stone")) { nextActionTick = now + 200; return; }
                wanderNear(home, 14, 0.62);
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(60)) {
                    nextBuildTick = now + scaledInterval(600, 600); // crescita graduale, visibile
                    if (housesBuilt < effectiveHouseCap() && countItem(Items.OAK_PLANKS) >= HOUSE_PLANK_COST
                             ) buildHouse(level);
                    else if (!savingForHouse()) buildSmallThing(level);
                }
            }
            case "raccoglitore" -> {
                if (now >= nextActionTick && (countLogs() < 4 || foodLevel < 10)) {
                    nextActionTick = now + 100;
                    if (startMining(level, "log")) return;
                }
                if (now >= nextActionTick && countItem(Items.COBBLESTONE) < 8
                        && startMining(level, "stone")) { nextActionTick = now + 200; return; }
                wanderNear(home, 24, 0.68);
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(80)) {
                    nextBuildTick = now + scaledInterval(400, 400);
                    plantSomething(level);
                }
            }
            case "mercante" -> wanderNear(home, 8, 0.55);
            default -> { // esploratore: cerca pietra/minerali in superficie, poi gira
                if (now >= nextActionTick && countItem(Items.COBBLESTONE) < 16) {
                    nextActionTick = now + 200;
                    if (startMining(level, "stone")) return;
                }
                wanderNear(home, 32, 0.78); // raggio entro follow range: path che arrivano
            }
        }
    }

    /** A spawn/reload i timer ripartono sfalsati: niente pensieri/build sincronizzati. */
    private void jitterTimers(long now) {
        timersJittered = true;
        nextThinkTick = now + this.random.nextInt(20);
        nextBuildTick = Math.max(nextBuildTick, now + this.random.nextInt(300));
        nextActionTick = now + this.random.nextInt(50);
        nextCraftTick = now + this.random.nextInt(200);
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

    /** Sta accumulando assi per una casa: non le spreca in piccole cose. */
    private boolean savingForHouse() {
        if (housesBuilt >= effectiveHouseCap()) return false;
        int planks = countItem(Items.OAK_PLANKS);
        return planks >= 48 && planks < HOUSE_PLANK_COST;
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
        if (!this.getNavigation().isDone()) return; // finisci dove stavi andando
        ServerLevel level = (ServerLevel) this.level();
        long now = level.getGameTime();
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

    private void buildHouse(ServerLevel level) {
        if (!canModifyWorld(level) || countItem(Items.OAK_PLANKS) < HOUSE_PLANK_COST) return;
        BlockPos spot = findFreeSpotNearHome(level, 20);
        if (spot == null) return;
        int x0 = spot.getX() - 2, z0 = spot.getZ() - 2, y = spot.getY();
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) {
            BlockPos floor = new BlockPos(x0 + dx, y - 1, z0 + dz);
            if (!chunkLoaded(level, floor) || level.getBlockEntity(floor) != null) return;
            BlockState ground = level.getBlockState(floor);
            if (!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT)
                    && !ground.is(Blocks.PODZOL)) return; // niente pavimento su roccia/acqua/costruzioni
            for (int dy = 0; dy < 4; dy++) {
                BlockPos pos = new BlockPos(x0 + dx, y + dy, z0 + dz);
                if (!chunkLoaded(level, pos) || level.getBlockEntity(pos) != null
                        || !level.getBlockState(pos).isAir()) return;
            }
        }
        // Nessuna entita' dentro il volume (player, NPC, animali, drop): rimanda.
        if (!level.getEntities((Entity) null,
                new AABB(x0, y, z0, x0 + 5, y + 4, z0 + 5)).isEmpty()) return;
        boolean glass = countItem(Items.GLASS_PANE) >= 4;
        boolean hay = countItem(Items.HAY_BLOCK) >= 1;
        boolean torch = countItem(Items.TORCH) >= 1
                || (countItem(Items.COAL) >= 1 && countItem(Items.STICK) >= 1);
        if (!consumeItem(Items.OAK_PLANKS, HOUSE_PLANK_COST)) return;
        if (glass) consumeItem(Items.GLASS_PANE, 4);
        if (hay) consumeItem(Items.HAY_BLOCK, 1);
        if (torch && !consumeItem(Items.TORCH, 1)) {
            consumeItem(Items.COAL, 1); consumeItem(Items.STICK, 1);
        }
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) {
            boolean wall = dx == 0 || dx == 4 || dz == 0 || dz == 4;
            level.setBlock(new BlockPos(x0 + dx, y - 1, z0 + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            if (wall) {
                for (int dy = 0; dy < 3; dy++) {
                    if (dz == 4 && dx == 2 && dy < 2) continue; // porta
                    boolean window = dy == 1 && ((dx == 2 && dz == 0) || (dz == 2 && (dx == 0 || dx == 4)));
                    if (window && !glass) continue; // finestra aperta senza vetro vero
                    level.setBlock(new BlockPos(x0 + dx, y + dy, z0 + dz),
                            window ? Blocks.GLASS_PANE.defaultBlockState()
                                   : Blocks.OAK_PLANKS.defaultBlockState(), 3);
                }
            }
            level.setBlock(new BlockPos(x0 + dx, y + 3, z0 + dz), Blocks.OAK_SLAB.defaultBlockState(), 3);
        }
        if (hay) level.setBlock(new BlockPos(x0 + 3, y, z0 + 3), Blocks.HAY_BLOCK.defaultBlockState(), 3);
        if (torch) level.setBlock(new BlockPos(x0 + 2, y, z0 + 2), Blocks.TORCH.defaultBlockState(), 3);
        level.setBlock(new BlockPos(x0 + 1, y, z0 + 1), Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
        housesBuilt++;
        buildsDone++;
        workAt(spot, 44); // lavoro lungo verso la casa appena tirata su
        VisualEffects.work(level, this, job, 5); // casa finita: piccolo segnale
        foodLevel = Math.max(0, foodLevel - 2);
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

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean ok = super.hurt(source, amount);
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
        if (kind.equals("log")) {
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

    /**
     * Cerca un blocco da minare: candidati raccolti e ordinati per distanza,
     * validati con stand+LOS+path (max 3 path check), blacklist dei fallimenti.
     * Log: solo entro 2 dalla base raggiungibile (niente tronchi sospesi).
     * Stone: aria sopra O lato esposto, piccone giusto, niente buca 1x1.
     */
    private boolean startMining(ServerLevel level, String kind) {
        if (!canModifyWorld(level)) return false;
        long now = level.getGameTime();
        List<BlockPos> candidates = new ArrayList<>();
        for (int i = 0; i < 60 && candidates.size() < 8; i++) {
            int x = home.getX() + this.random.nextInt(33) - 16;
            int z = home.getZ() + this.random.nextInt(33) - 16;
            if (!chunkLoaded(level, x, z)) continue;
            double ndx = x - this.getX(), ndz = z - this.getZ();
            if (ndx * ndx + ndz * ndz > 32 * 32) continue;
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            int depth = kind.equals("log") ? -10 : -8;
            BlockPos candidate = null;
            for (int dy = 0; dy >= depth; dy--) {
                BlockPos pos = new BlockPos(x, y + dy, z);
                if (!isValidMineTarget(level, pos, kind)) continue;
                if (kind.equals("log")) {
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
                    && !candidates.contains(candidate)) {
                candidates.add(candidate);
            }
        }
        candidates.sort(Comparator.comparingDouble(c -> c.distSqr(this.blockPosition())));
        int pathChecks = 0;
        for (BlockPos cand : candidates) {
            BlockPos stand = findStandPos(level, cand);
            if (stand == null) { blacklistMine(cand, kind, now); continue; }
            if (pathChecks++ >= 3) break;
            var path = this.getNavigation().createPath(stand, 0);
            if (path == null || !path.canReach()) { blacklistMine(cand, kind, now); continue; }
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
            brain.recordResource(mineTarget, mineKind, false);
            clearMineTarget(level); return;
        }
        if (!isValidMineTarget(level, mineTarget, mineKind)) {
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
        boolean inReach = eyeDistSqr <= 4.2 * 4.2
                && Math.abs(mineTarget.getY() - this.blockPosition().getY()) <= 3
                && losClear(level, this.getEyePosition(), Vec3.atCenterOf(mineTarget));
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
                    brain.recordResource(mineTarget, mineKind, false);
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
                level.destroyBlock(target, true, this);
                brain.recordResource(target, kind, true);
                damageToolInHand();
                foodLevel = Math.max(0, foodLevel - 1);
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
    private void maybeCraftAndEquip(ServerLevel level, long now) {
        if (now < nextCraftTick) return;
        nextCraftTick = now + 200 + this.random.nextInt(200);
        int inventoryBefore = 0; // per la posa: lavoro solo se cambia qualcosa
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            inventoryBefore += inventory.getItem(i).getCount();
        }
        // Assi e bastoni (il costruttore accumula fino al costo di una casa).
        // Spazio verificato prima di consumare: a inventario pieno non perde nulla.
        int plankStockGoal = "costruttore".equals(job) && housesBuilt < effectiveHouseCap() ? 96 : 16;
        if (countItem(Items.OAK_PLANKS) < plankStockGoal
                && hasInventorySpaceFor(Items.OAK_PLANKS, 4) && consumeAnyLog(1)) {
            addOrDrop(new ItemStack(Items.OAK_PLANKS, 4));
        }
        if (countItem(Items.STICK) < 4 && hasInventorySpaceFor(Items.STICK, 4)
                && consumeItem(Items.OAK_PLANKS, 2)) {
            addOrDrop(new ItemStack(Items.STICK, 4));
        }
        // Fusione: ferro grezzo + carbone -> lingotto (fornace/falo' del campo, semplificato)
        if (countItem(Items.RAW_IRON) > 0 && countItem(Items.COAL) > 0
                && hasInventorySpaceFor(Items.IRON_INGOT, 1)
                && consumeItem(Items.RAW_IRON, 1) && consumeItem(Items.COAL, 1)) {
            addOrDrop(new ItemStack(Items.IRON_INGOT, 1));
        }
        // Attrezzi/armi: ferro > pietra > legno, solo se manca o e' rotto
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
        // Armatura: ferro se puo', altrimenti cuoio; indossa visibilmente
        equipArmor(EquipmentSlot.HEAD, Items.IRON_HELMET, Items.LEATHER_HELMET, Items.IRON_INGOT, 5, Items.LEATHER, 5);
        equipArmor(EquipmentSlot.CHEST, Items.IRON_CHESTPLATE, Items.LEATHER_CHESTPLATE, Items.IRON_INGOT, 8, Items.LEATHER, 8);
        equipArmor(EquipmentSlot.LEGS, Items.IRON_LEGGINGS, Items.LEATHER_LEGGINGS, Items.IRON_INGOT, 7, Items.LEATHER, 7);
        equipArmor(EquipmentSlot.FEET, Items.IRON_BOOTS, Items.LEATHER_BOOTS, Items.IRON_INGOT, 4, Items.LEATHER, 4);
        // Scudo (6 assi + 1 lingotto, ricetta vanilla): difesa anti-freccia.
        if (countItem(Items.SHIELD) == 0
                && !this.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD)
                && countItem(Items.OAK_PLANKS) >= 6 && countItem(Items.IRON_INGOT) >= 1
                && hasInventorySpaceFor(Items.SHIELD, 1)
                && consumeItem(Items.OAK_PLANKS, 6) && consumeItem(Items.IRON_INGOT, 1)) {
            addOrDrop(new ItemStack(Items.SHIELD, 1));
            equipFromInventory(EquipmentSlot.OFFHAND, Items.SHIELD);
        }
        // Arco se ha filo (da ragni/drop): tappa base, uso in combattimento v2
        if (countItem(Items.BOW) == 0 && countItem(Items.STRING) >= 3 && countItem(Items.STICK) >= 3
                && hasInventorySpaceFor(Items.BOW, 1)
                && consumeItem(Items.STRING, 3) && consumeItem(Items.STICK, 3)) {
            addOrDrop(new ItemStack(Items.BOW, 1));
        }
        int inventoryAfter = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            inventoryAfter += inventory.getItem(i).getCount();
        }
        if (inventoryAfter != inventoryBefore) {
            setAnimAction(ANIM_WORK, 24); // ha craftato/equipaggiato davvero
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
        String label = family.stage().isChild() ? "" : jobLabel();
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
        return family.stage().isChild() ? family.stage().labelIt() : job;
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
        tryCampChest(level);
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

    /** Cassa comune del campo: deposita surplus, ritira cibo se affamato.
     *  Solo la cassa del proprio campo (posizione nota), mai casse player. */
    private void tryCampChest(ServerLevel level) {
        if (home == null) return;
        BlockPos chestPos = home.offset(2, 0, -4);
        if (this.blockPosition().distSqr(chestPos) > 64 || !chunkLoaded(level, chestPos)) return;
        if (!(level.getBlockEntity(chestPos) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest)) return;
        // Ritiro cibo se affamato e senza pane.
        if (foodLevel < 10 && countItem(Items.BREAD) == 0) {
            for (int i = 0; i < chest.getContainerSize(); i++) {
                ItemStack stack = chest.getItem(i);
                if (stack.is(Items.BREAD) && stack.getCount() > 0) {
                    ItemStack taken = chest.removeItem(i, Math.min(4, stack.getCount()));
                    addToInventory(taken);
                    chest.setChanged();
                    return;
                }
            }
        }
        // Deposito surplus: tronchi/assi oltre scorta personale.
        Item surplusItem = countLogs() > 24 ? Items.OAK_LOG
                : countItem(Items.OAK_PLANKS) > 48 ? Items.OAK_PLANKS : null;
        if (surplusItem == null) return;
        int amount = 16;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            ItemStack stack = chest.getItem(i);
            if (stack.isEmpty() || (stack.is(surplusItem) && stack.getCount() + amount <= 64)) {
                if (!consumeItem(surplusItem, amount)) return;
                if (stack.isEmpty()) chest.setItem(i, new ItemStack(surplusItem, amount));
                else stack.grow(amount);
                chest.setChanged();
                brain.recordOutcome("store", "chest", true, 0.4);
                return;
            }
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
                : switch (job) {
            case "costruttore" -> "Sto sistemando il campo.";
            case "raccoglitore" -> "Sto raccogliendo qui intorno.";
            case "mercante" -> "Se ti serve qualcosa, chiedi.";
            default -> "Sono appena tornato da un giro.";
        };
        player.sendSystemMessage(Component.literal(
                "<" + family.fullName() + " " + jobLabel() + "> " + hello + ", "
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
            String need = foodLevel < 10 ? "A dire il vero ho una fame che non ci vedo. "
                    : countLogs() < 4 ? "Mi servirebbe legno, qui intorno scarseggia. "
                    : "Qui ce la caviamo, un giorno alla volta. ";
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
