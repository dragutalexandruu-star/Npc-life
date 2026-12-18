package it.alex.npclife;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.phys.Vec3;
import it.alex.npclife.family.Affinity;
import it.alex.npclife.family.ChildhoodInterests;
import it.alex.npclife.family.CreativeGenius;
import it.alex.npclife.family.FamilyConfig;
import it.alex.npclife.family.FamilyData;
import it.alex.npclife.family.FamilyRules;
import it.alex.npclife.family.Genealogy;
import it.alex.npclife.family.LifeStage;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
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
    private int mineProgress = 0;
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
    private long migrateStartTick = -1;     // persistito: il timeout sopravvive al reload
    private double migrateAngle = Double.NaN; // direzione di partenza (persistita)
    private long nextMigrationCheckTick = 0;
    // --- Famiglia: eta'/relazioni/geni/interessi (design_famiglia.md) ---
    private final FamilyData family = new FamilyData();
    private final Affinity affinity = new Affinity();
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

    public NpcEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        // Come un player: sa passare/aprire le porte lungo il percorso.
        if (this.getNavigation() instanceof GroundPathNavigation groundNav) {
            groundNav.setCanOpenDoors(true);
            groundNav.setCanPassDoors(true);
        }
        this.setPathfindingMalus(PathType.DOOR_WOOD_CLOSED, 0.0f);
        // Player-like: alla morte lascia equipaggiamento, inventario e portafoglio.
        for (EquipmentSlot slot : EquipmentSlot.values()) this.setDropChance(slot, 1.0f);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.32)
                .add(Attributes.FOLLOW_RANGE, 32.0)
                .add(Attributes.ATTACK_DAMAGE, 1.0) // come un player a mani nude; l'arma aggiunge il suo
                .add(Attributes.SCALE, 1.0);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(8, new LookAtPlayerGoal(this, Player.class, 8.0f));
        this.goalSelector.addGoal(9, new RandomLookAroundGoal(this));
    }

    public String getJob() { return job; }
    /** Centro campo/casa (null finche' non assegnata): la usa la cultura. */
    public BlockPos getHome() { return home; }
    public int foodLevelValue() { return foodLevel; }
    public boolean isMigrating() { return migrating; }
    public void setJob(String job) { this.job = job; }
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
                return true;
            }
        }
        return false;
    }

    /** Va al punto di festa intorno al falo' (un solo pathfinding, evento raro). */
    public void celebrateAt(BlockPos pos) {
        if (pos != null) this.getNavigation().moveTo(
                pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.9);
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
            setEquipmentPreserving(EquipmentSlot.MAINHAND, new ItemStack(tool));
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
        return level.hasChunkAt(pos);
    }
    private boolean chunkLoaded(ServerLevel level, int x, int z) {
        return level.hasChunkAt(new BlockPos(x, 0, z));
    }
    private boolean canModifyWorld(ServerLevel level) {
        return level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
    }
    /** Va a casa solo se il chunk di casa e' caricato (niente pathfinding nel vuoto). */
    private void moveHome(ServerLevel level, double speed) {
        if (home == null || !chunkLoaded(level, home)) { this.getNavigation().stop(); return; }
        this.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, speed);
    }

    private int countLogs() {
        return countItem(Items.OAK_LOG) + countItem(Items.BIRCH_LOG) + countItem(Items.SPRUCE_LOG)
                + countItem(Items.JUNGLE_LOG) + countItem(Items.ACACIA_LOG) + countItem(Items.DARK_OAK_LOG);
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide()) return;
        ServerLevel level = (ServerLevel) this.level();
        long now = level.getGameTime();
        if (!timersJittered) jitterTimers(now); // spawn/reload: niente raffiche sincronizzate

        if (home == null) home = this.blockPosition();

        // LOD comportamentale: vicino al player AI completa; lontano (es. campo
        // in forceload) pensiero raro e azioni semplici, ma vita vera e graduale.
        // Niente catch-up: se i chunk sono scaricati, la vita e' in pausa (come vanilla).
        if (now < nextThinkTick) return;
        ensureIdentity(); // nome/mestiere casuale/kit se mancanti (idempotente)
        refreshLifeSpeedFactor(level); // lento solo in campo pre-generato ignoto
        boolean far = level.getNearestPlayer(this, NpcLifeConfig.lodFarDistance) == null;
        if (!far) greetNearbyPlayer(level, now);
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

        if (migrating) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return; // anche in viaggio: mangia e si difende/fugge
            tickMigration(level, now);
            return;
        }
        maybeDecideMigration(level, now);

        long dayTime = level.getDayTime() % 24000L;
        boolean night = dayTime >= 13000 && dayTime < 23000;
        boolean evening = dayTime >= 11000 && dayTime < 13000;

        if (night || evening) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return; // mai indifeso di notte; minori/creeper = fuga
        }
        if (night) {
            // Notte: torna a casa e riposa
            if (this.blockPosition().distSqr(home) > 9) {
                moveHome(level, 0.9);
            } else {
                this.getNavigation().stop();
                if (now % 40 == 0) {
                    level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                            this.getX(), this.getY() + 2.1, this.getZ(), 1, 0.1, 0.1, 0.1, 0.0);
                }
            }
            return;
        }
        if (evening) {
            // Sera: rientra verso l'accampamento, si accende il fuoco (se ha i materiali)
            moveHome(level, 0.8);
            maybePlaceCampfire(level, home);
            return;
        }

        if (family.stage().isChild()) { tickChild(level, now, far); return; }
        if (family.stage() == LifeStage.TEEN) { tickTeen(level, now, far); return; }
        // Pre-scoperta niente economia: imprese solo nei campi scoperti
        // (CampManager.tickEconomy li salta gia'), niente clienti a vuoto.
        if (!isPreDiscoverySlow()) tickEconomyCustomer(level, now);

        // Bisogni player-like prima del lavoro: mangiare, difendersi, craftare.
        if (!far) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return;
            maybeCraftAndEquip(level, now);
            collectNearbyDrops(level);
            // Se sta minando un blocco, continua finche' non lo rompe (azione vera).
            if (mineTarget != null) { tickMining(level, now); return; }
            // Appena minato: resta vicino finche' scade il pickup delay dei drop.
            if (now < pendingCollectUntilTick) { collectNearbyDrops(level); return; }
        }

        // Giorno: vita vera, secondo il mestiere.
        // Lontano dal player (LOD): niente vagabondaggio/pathfinding continuo,
        // resta al campo e fa solo il lavoro graduale (costruisce/pianta piano).
        if (far) {
            if (this.blockPosition().distSqr(home) > 64) moveHome(level, 0.8);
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
                            && this.random.nextInt(16) == 0) buildHouse(level);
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
                if (countItem(Items.OAK_PLANKS) + countLogs() * 4 < plankGoal
                        && now >= nextActionTick) {
                    nextActionTick = now + 100;
                    if (startMining(level, "log")) return;
                }
                wanderNear(home, 14, 0.7);
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(60)) {
                    nextBuildTick = now + scaledInterval(600, 600); // crescita graduale, visibile
                    if (housesBuilt < effectiveHouseCap() && countItem(Items.OAK_PLANKS) >= HOUSE_PLANK_COST
                            && this.random.nextInt(16) == 0) buildHouse(level);
                    else if (!savingForHouse()) buildSmallThing(level);
                }
            }
            case "raccoglitore" -> {
                if ((countLogs() < 4 || foodLevel < 10) && now >= nextActionTick) {
                    nextActionTick = now + 100;
                    if (startMining(level, "log")) return;
                }
                wanderNear(home, 24, 0.8);
                if (now >= nextBuildTick && buildsDone < effectiveBuildCap(80)) {
                    nextBuildTick = now + scaledInterval(400, 400);
                    plantSomething(level);
                }
            }
            case "mercante" -> wanderNear(home, 8, 0.6);
            default -> { // esploratore: cerca pietra/minerali in superficie, poi gira
                if (now >= nextActionTick && countItem(Items.COBBLESTONE) < 16) {
                    nextActionTick = now + 200;
                    if (startMining(level, "stone")) return;
                }
                wanderNear(home, 40, 0.9);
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
        return housesBuilt < effectiveHouseCap() && countItem(Items.OAK_PLANKS) >= 48
                && countItem(Items.OAK_PLANKS) < HOUSE_PLANK_COST;
    }

    private void wanderNear(BlockPos center, int radius, double speed) {
        if (!this.getNavigation().isDone() && this.random.nextInt(4) != 0) return;
        ServerLevel level = (ServerLevel) this.level();
        for (int i = 0; i < 6; i++) {
            int x = center.getX() + this.random.nextInt(radius * 2 + 1) - radius;
            int z = center.getZ() + this.random.nextInt(radius * 2 + 1) - radius;
            if (!chunkLoaded(level, x, z)) continue; // mai generare terreno nuovo
            int y = level.getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            this.getNavigation().moveTo(x + 0.5, y, z + 0.5, speed);
            return;
        }
    }

    /**
     * Costruisce piccole cose: lampione, panchina, muretto, sentiero.
     * Ogni cosa costa materiali veri controllati PRIMA di piazzare:
     * senza materiali non piazza nulla (niente blocchi dal nulla).
     */
    private void buildSmallThing(ServerLevel level) {
        if (!canModifyWorld(level)) return;
        if (buildsDone >= effectiveBuildCap(60)) return; // tetto strutture pre-scoperta
        BlockPos base = findFreeSpotNearHome(level, 12);
        if (base == null) return;
        // Tipi pagabili adesso: [tipo, item costo, quantita']
        List<int[]> affordable = new ArrayList<>();
        if (countItem(Items.OAK_PLANKS) >= 4 && level.getBlockState(base.above()).isAir()) {
            affordable.add(new int[]{0, 4}); // lampione: palo+lanterna ~4 assi
        }
        if (countItem(Items.OAK_PLANKS) >= 2) affordable.add(new int[]{1, 2}); // panchina
        if (countItem(Items.COBBLESTONE) >= 2) affordable.add(new int[]{2, 2}); // muretto
        if (level.getBlockState(base.below()).is(Blocks.GRASS_BLOCK)
                && (countItem(Items.COBBLESTONE) >= 1 || countItem(Items.OAK_PLANKS) >= 1)) {
            affordable.add(new int[]{3, 1}); // sentiero battuto
        }
        if (affordable.isEmpty()) return;
        int[] choice = affordable.get(this.random.nextInt(affordable.size()));
        boolean placed = false;
        Item costItem = Items.OAK_PLANKS;
        switch (choice[0]) {
            case 0 -> placed = placeIfAir(level, base, Blocks.OAK_FENCE.defaultBlockState())
                    && placeIfAir(level, base.above(), Blocks.LANTERN.defaultBlockState());
            case 1 -> placed = placeIfAir(level, base, Blocks.OAK_STAIRS.defaultBlockState());
            case 2 -> { costItem = Items.COBBLESTONE;
                    placed = placeIfAir(level, base, Blocks.COBBLESTONE_WALL.defaultBlockState()); }
            default -> {
                costItem = countItem(Items.COBBLESTONE) >= 1 ? Items.COBBLESTONE : Items.OAK_PLANKS;
                BlockPos ground = base.below();
                if (chunkLoaded(level, ground) && level.getBlockEntity(ground) == null
                        && level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) {
                    placed = level.setBlock(ground, Blocks.DIRT_PATH.defaultBlockState(), 3);
                }
            }
        }
        if (placed && consumeItem(costItem, choice[1])) {
            buildsDone++;
            foodLevel = Math.max(0, foodLevel - 1); // lavorare consuma fame, come un player
        }
    }

    /** Pianta solo semi/fiori/arboscelli veri che ha in inventario (consumati). */
    private void plantSomething(ServerLevel level) {
        if (!canModifyWorld(level)) return;
        if (buildsDone >= effectiveBuildCap(80)) return; // tetto strutture pre-scoperta
        Item[] items = {Items.POPPY, Items.DANDELION, Items.OAK_SAPLING,
                Items.BIRCH_SAPLING, Items.SWEET_BERRIES};
        BlockState[] plants = {
                Blocks.POPPY.defaultBlockState(), Blocks.DANDELION.defaultBlockState(),
                Blocks.OAK_SAPLING.defaultBlockState(), Blocks.BIRCH_SAPLING.defaultBlockState(),
                Blocks.SWEET_BERRY_BUSH.defaultBlockState()};
        List<Integer> owned = new ArrayList<>();
        for (int i = 0; i < items.length; i++) if (countItem(items[i]) > 0) owned.add(i);
        if (owned.isEmpty()) return; // senza semi veri non pianta nulla
        BlockPos base = findFreeSpotNearHome(level, 20);
        if (base == null) return;
        int pick = owned.get(this.random.nextInt(owned.size()));
        if (placeIfAir(level, base, plants[pick]) && consumeItem(items[pick], 1)) buildsDone++;
    }

    private BlockPos findFreeSpotNearHome(ServerLevel level, int radius) {
        for (int i = 0; i < 12; i++) {
            int x = home.getX() + this.random.nextInt(radius * 2 + 1) - radius;
            int z = home.getZ() + this.random.nextInt(radius * 2 + 1) - radius;
            if (!chunkLoaded(level, x, z)) continue; // mai generare terreno nuovo
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            BlockState ground = level.getBlockState(pos.below());
            if (level.getBlockState(pos).isAir() && level.getBlockEntity(pos.below()) == null
                    && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT) || ground.is(Blocks.PODZOL))) {
                return pos;
            }
        }
        return null;
    }

    private boolean placeIfAir(ServerLevel level, BlockPos pos, BlockState state) {
        if (!chunkLoaded(level, pos) || !canModifyWorld(level)) return false;
        if (!level.getBlockState(pos).isAir() || level.getBlockEntity(pos) != null) return false;
        return level.setBlock(pos, state, 3);
    }

    /**
     * Falo' serale vicino a casa: consuma un falo' vero, oppure la sua ricetta
     * (3 tronchi + carbone/carbonella + 3 bastoni). Senza materiali: niente fuoco.
     */
    private void maybePlaceCampfire(ServerLevel level, BlockPos near) {
        BlockPos pos = near.offset(1, 0, 0);
        if (!chunkLoaded(level, pos) || !canModifyWorld(level)) return;
        if (!level.getBlockState(pos).isAir() || level.getBlockEntity(pos) != null
                || !level.getBlockState(pos.below()).isSolidRender(level, pos.below())) return;
        boolean paid;
        if (countItem(Items.CAMPFIRE) > 0) {
            paid = consumeItem(Items.CAMPFIRE, 1);
        } else if (countLogs() >= 3 && countItem(Items.STICK) >= 3
                && (countItem(Items.COAL) > 0 || countItem(Items.CHARCOAL) > 0)) {
            paid = consumeAnyLog(3) && consumeItem(Items.STICK, 3)
                    && (consumeItem(Items.COAL, 1) || consumeItem(Items.CHARCOAL, 1));
        } else {
            return;
        }
        if (paid) level.setBlock(pos, Blocks.CAMPFIRE.defaultBlockState(), 3);
    }

    /**
     * Piccola casa 5x5: pareti legno, tetto, porta aperta, torcia se la ha.
     * Solo su terreno piatto libero: pavimento solo sopra erba/terra/podzol
     * senza block entity, volume senza blocchi ne' entita', chunk caricati.
     * Costo reale HOUSE_PLANK_COST assi (vedi costante), consumate davvero.
     */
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
            this.getNavigation().stop(); // confine terreno generato: fermo, non genera chunk
            if (!watched) this.discard();
            return;
        }
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, stepX, stepZ);
        this.getNavigation().moveTo(stepX + 0.5, y, stepZ + 0.5, 0.9);
    }

    // ================= Azioni player-like =================

    /** Mangia dal proprio inventario se ha fame o e' ferito. */
    private boolean tryEat(long now) {
        if (foodLevel > 12 && this.getHealth() > 14) return false;
        Item[] foods = {Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
                Items.SWEET_BERRIES, Items.CARROT, Items.BAKED_POTATO};
        for (Item food : foods) {
            if (consumeItem(food, 1)) {
                foodLevel = Math.min(20, foodLevel + 6);
                this.heal(2.0f);
                this.playSound(SoundEvents.GENERIC_EAT, 0.8f, 1.0f);
                return true;
            }
        }
        return false;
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

    /**
     * Difesa: combatte solo da adulto equipaggiato e in salute; minori,
     * disarmati e chiunque davanti a un creeper fuggono (mai melee col creeper).
     * Ritorna true se l'azione occupa il tick.
     */
    private boolean tickCombat(ServerLevel level, long now) {
        if (now < nextCombatScanTick) return false;
        nextCombatScanTick = now + 10;
        Monster hostile = null;
        Creeper creeper = null;
        double best = 16 * 16, bestCreeper = 10 * 10;
        for (Monster m : level.getEntitiesOfClass(Monster.class, this.getBoundingBox().inflate(16))) {
            double d = this.distanceToSqr(m);
            if (d < best) { best = d; hostile = m; }
            if (m instanceof Creeper c && d < bestCreeper) { bestCreeper = d; creeper = c; }
        }
        if (hostile == null) return false;
        if (creeper != null) { fleeFrom(level, creeper); return true; }
        ItemStack weapon = this.getMainHandItem();
        boolean armed = weapon.is(Items.WOODEN_SWORD) || weapon.is(Items.STONE_SWORD)
                || weapon.is(Items.IRON_SWORD) || weapon.is(Items.DIAMOND_SWORD)
                || weapon.is(Items.WOODEN_AXE) || weapon.is(Items.STONE_AXE)
                || weapon.is(Items.IRON_AXE) || weapon.is(Items.DIAMOND_AXE);
        boolean brave = family.stage().canFight && !family.stage().isMinor()
                && armed && this.getHealth() > 8 && foodLevel > 4;
        if (!brave) {
            // Minori da chi li accudisce, gli altri a casa/luce.
            NpcEntity caregiver = family.stage().isMinor() ? nearestCaregiver(level) : null;
            if (caregiver != null) this.getNavigation().moveTo(caregiver, 1.1);
            else moveHome(level, 1.1);
            return true;
        }
        if (best > 2.2 * 2.2) {
            this.getNavigation().moveTo(hostile, 1.0);
        } else {
            this.swing(InteractionHand.MAIN_HAND);
            this.doHurtTarget(hostile);
            damageToolInHand();
            if (hostile.isDeadOrDying()) {
                // Difesa vera del campo: cronaca + eroe locale (cooldown lungo).
                CultureService.recordDefence(level, this, hostile.getName().getString());
            }
        }
        return true;
    }

    /** Fuga in direzione opposta alla minaccia, senza leggere chunk non caricati. */
    private void fleeFrom(ServerLevel level, Monster threat) {
        double dx = this.getX() - threat.getX(), dz = this.getZ() - threat.getZ();
        double len = Math.max(0.1, Math.sqrt(dx * dx + dz * dz));
        int x = (int) Math.floor(this.getX() + dx / len * 12);
        int z = (int) Math.floor(this.getZ() + dz / len * 12);
        int y = chunkLoaded(level, x, z)
                ? level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
                : this.blockPosition().getY();
        this.getNavigation().moveTo(x + 0.5, y, z + 0.5, 1.2);
    }

    /** Blocco minabile adesso? Tipo giusto, niente block entity, hardness >= 0,
     *  mobGriefing attivo, chunk caricato, lontano (in orizzontale) dalle costruzioni. */
    private boolean isValidMineTarget(ServerLevel level, BlockPos pos, String kind) {
        if (pos == null || kind == null || !chunkLoaded(level, pos) || !canModifyWorld(level)) {
            return false;
        }
        double dx = pos.getX() - home.getX(), dz = pos.getZ() - home.getZ();
        if (dx * dx + dz * dz <= 36) return false; // anti-griefing: mai vicino al centro campo
        BlockState state = level.getBlockState(pos);
        boolean match = kind.equals("log")
                ? state.is(BlockTags.LOGS)
                : (state.is(Blocks.STONE) || state.is(Blocks.COAL_ORE) || state.is(Blocks.IRON_ORE));
        return match && level.getBlockEntity(pos) == null
                && state.getDestroySpeed(level, pos) >= 0;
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

    /**
     * Cerca un blocco da minare vicino a casa (campione limitato, solo chunk
     * caricati). Tronco: il piu' basso della colonna (base dell'albero, a
     * distanza orizzontale raggiungibile). Pietra/minerali esposti: scansione
     * fino a dy -8 sotto la superficie, solo con piccone adatto in dotazione.
     */
    private boolean startMining(ServerLevel level, String kind) {
        if (!canModifyWorld(level)) return false;
        for (int i = 0; i < 40; i++) {
            int x = home.getX() + this.random.nextInt(33) - 16;
            int z = home.getZ() + this.random.nextInt(33) - 16;
            if (!chunkLoaded(level, x, z)) continue; // mai generare terreno nuovo
            double ndx = x - this.getX(), ndz = z - this.getZ();
            if (ndx * ndx + ndz * ndz > 32 * 32) continue; // distanza orizzontale sensata
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            int depth = kind.equals("log") ? -10 : -8;
            BlockPos candidate = null;
            for (int dy = 0; dy >= depth; dy--) {
                BlockPos pos = new BlockPos(x, y + dy, z);
                if (!isValidMineTarget(level, pos, kind)) continue;
                if (kind.equals("log")) {
                    candidate = pos; // continua a scendere: vince il tronco piu' basso
                } else {
                    // Solo pietra esposta (aria sopra) e con piccone del tier giusto.
                    if (!level.getBlockState(pos.above()).isAir()) continue;
                    if (!hasPickaxeFor(level.getBlockState(pos))) continue;
                    candidate = pos;
                    break;
                }
            }
            if (candidate != null) {
                mineTarget = candidate.immutable();
                mineKind = kind;
                mineStartTick = level.getGameTime();
                mineProgress = 0;
                equipToolFor(kind);
                return true;
            }
        }
        return false;
    }

    /**
     * Mining vero: cammina al blocco, lo colpisce col tempo di rottura, raccoglie
     * i drop. Rivalida tutto a ogni pensiero (tipo, block entity, hardness,
     * mobGriefing, chunk, attrezzo) e abbandona dopo 30s di timeout.
     */
    private void tickMining(ServerLevel level, long now) {
        if (mineTarget == null) return;
        // Timeout: pensiero lento pre-scoperta (fino a 400 tick) non deve
        // far scadere il target prima di arrivare al blocco.
        if (now - mineStartTick > (isPreDiscoverySlow() ? 6000 : 600)) {
            clearMineTarget(); return;
        }
        if (!isValidMineTarget(level, mineTarget, mineKind)) { clearMineTarget(); return; }
        BlockState state = level.getBlockState(mineTarget);
        if (mineKind.equals("stone")) {
            // Pietra/minerali solo col piccone giusto in mano, altrimenti niente.
            equipToolFor("stone");
            ItemStack hand = this.getMainHandItem();
            boolean pickInHand = hand.is(Items.WOODEN_PICKAXE) || hand.is(Items.STONE_PICKAXE)
                    || hand.is(Items.IRON_PICKAXE) || hand.is(Items.DIAMOND_PICKAXE);
            if (!pickInHand || (state.requiresCorrectToolForDrops()
                    && !hand.isCorrectToolForDrops(state))) { clearMineTarget(); return; }
        }
        double dx = mineTarget.getX() + 0.5 - this.getX();
        double dz = mineTarget.getZ() + 0.5 - this.getZ();
        double horizSqr = dx * dx + dz * dz;
        if (horizSqr > 3.5 * 3.5 || Math.abs(mineTarget.getY() - this.blockPosition().getY()) > 3) {
            this.getNavigation().moveTo(mineTarget.getX() + 0.5, mineTarget.getY(),
                    mineTarget.getZ() + 0.5, 0.9);
            return; // irraggiungibile: ci pensa il timeout sopra
        }
        this.getNavigation().stop();
        this.swing(InteractionHand.MAIN_HAND);
        float hardness = Math.max(0.2f, state.getDestroySpeed(level, mineTarget));
        int neededTicks = (int) Math.ceil(hardness * 30);
        // Progresso per pensiero: ~10 tick vicino al player; al ritmo lento
        // il pensiero e' raro, quindi ogni colpo conta di piu' (ma i colpi
        // restano rari: e' la rotazione a dettare il ritmo vero).
        mineProgress += isPreDiscoverySlow() ? 30 : 10;
        if (mineProgress >= neededTicks) {
            BlockPos target = mineTarget;
            String kind = mineKind;
            clearMineTarget();
            if (isValidMineTarget(level, target, kind)) {
                level.destroyBlock(target, true, this); // drop veri a terra
                damageToolInHand();
                foodLevel = Math.max(0, foodLevel - 1);
                pendingCollectUntilTick = now + 40; // aspetta il pickup delay, poi raccoglie
            }
        }
    }

    private void clearMineTarget() {
        mineTarget = null;
        mineKind = null;
        mineProgress = 0;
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
        // Arco se ha filo (da ragni/drop): tappa base, uso in combattimento v2
        if (countItem(Items.BOW) == 0 && countItem(Items.STRING) >= 3 && countItem(Items.STICK) >= 3
                && hasInventorySpaceFor(Items.BOW, 1)
                && consumeItem(Items.STRING, 3) && consumeItem(Items.STICK, 3)) {
            addOrDrop(new ItemStack(Items.BOW, 1));
        }
    }

    private void craftToolIfMissing(Item tool, Item material, int materialCount) {
        if (countItem(tool) > 0 || this.getMainHandItem().is(tool)) return;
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

    /** Scala/velocita'/salute di fase: applicate solo al cambio fase. */
    private void applyLifeStage() {
        LifeStage stage = family.stage();
        if (stage == appliedStage) return;
        appliedStage = stage;
        var scale = this.getAttribute(Attributes.SCALE);
        if (scale != null) scale.setBaseValue(stage.scale);
        var speed = this.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.setBaseValue(0.32 * stage.speedFactor);
        var health = this.getAttribute(Attributes.MAX_HEALTH);
        if (health != null) health.setBaseValue(stage.maxHealth);
        if (this.getHealth() > stage.maxHealth) this.setHealth((float) stage.maxHealth);
        this.refreshDimensions();
    }

    private void onStageChanged(ServerLevel level, long now, LifeStage before, LifeStage after) {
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
        if (family.profession() != null) {
            this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(professionItem(family.profession())));
        } else {
            this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(toyItem(interest)));
        }
        // Segnale leggero del genio: ogni tanto scintilla mentre gioca.
        if (family.creativeGenius && this.random.nextInt(4) == 0) {
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                    this.getX(), this.getY() + 1.2, this.getZ(), 2, 0.2, 0.2, 0.2, 0.0);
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
        int spots = 0;
        for (int x = home.getX() - 12; x <= home.getX() + 12; x++) {
            for (int z = home.getZ() - 12; z <= home.getZ() + 12; z++) {
                if (!chunkLoaded(level, x, z)) continue;
                for (int y = home.getY() - 2; y <= home.getY() + 4; y++) {
                    BlockState state = level.getBlockState(new BlockPos(x, y, z));
                    if (state.is(Blocks.HAY_BLOCK)) spots++;
                    else if (state.is(BlockTags.BEDS)
                            && state.getValue(BedBlock.PART) == BedPart.HEAD) spots++;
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
                (this.getZ() + partner.getZ()) / 2, this.random.nextFloat() * 360f, 0);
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
            double distSqr = this.distanceToSqr(caregiver);
            double follow = family.stage() == LifeStage.BABY ? 3 : 6;
            if (distSqr > follow * follow) {
                if (!far || distSqr > 16 * 16) this.getNavigation().moveTo(caregiver, 1.0);
            } else if (!far && this.random.nextInt(4) == 0) {
                wanderNear(home, 8, 0.6); // gioca intorno a casa col giocattolo in mano
            }
        } else if (!far) {
            wanderNear(home, 10, 0.7);
        } else if (this.blockPosition().distSqr(home) > 64) {
            moveHome(level, 0.8);
        }
    }

    /** Adolescente: apprendistato leggero, niente mining profondo/combattimento. */
    private void tickTeen(ServerLevel level, long now, boolean far) {
        if (!far) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return; // teen: fugge, non combatte (§5d)
            NpcEntity mentor = nearestCaregiver(level);
            if (mentor != null && this.distanceToSqr(mentor) > 8 * 8) {
                this.getNavigation().moveTo(mentor, 0.9);
            } else {
                wanderNear(home, 14, 0.7);
            }
        } else if (this.blockPosition().distSqr(home) > 64) {
            moveHome(level, 0.8);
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
        if (!family.firstName.isEmpty()) {
            this.setCustomName(Component.literal(family.fullName()));
            this.setCustomNameVisible(true);
        }
    }

    /** Etichetta mestiere per dialoghi: professione inventata se c'e', altrimenti job v1. */
    private String jobLabel() {
        CreativeGenius.NewProfession profession = family.profession();
        if (profession != null) return CreativeGenius.labelIt(profession);
        return family.stage().isChild() ? family.stage().labelIt() : job;
    }

    private void hearts(ServerLevel level, NpcEntity npc) {
        level.sendParticles(ParticleTypes.HEART, npc.getX(),
                npc.getY() + npc.getBbHeight() + 0.3, npc.getZ(),
                5, 0.3, 0.3, 0.3, 0.0);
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

    private void greetNearbyPlayer(ServerLevel level, long now) {
        if (family.stage() == LifeStage.BABY) return;
        if (now - lastGreetTick < 6000) return; // saluta al massimo ogni 5 minuti
        Player player = level.getNearestPlayer(this, 6.0);
        if (player == null || !this.hasLineOfSight(player)) return; // niente saluti attraverso i muri
        lastGreetTick = now;
        long dayTime = level.getDayTime() % 24000L;
        String hello = dayTime < 6000 ? "Buongiorno" : dayTime < 12000 ? "Ciao" : "Buonasera";
        String culturalHello = CultureService.greetingPhrase(level, this);
        if (!culturalHello.isEmpty()) hello = culturalHello;
        String line = family.stage().isMinor()
                ? ChildhoodInterests.childPhrase(family.dominantInterest())
                : switch (job) {
            case "costruttore" -> "sto sistemando il nostro accampamento, un pezzo alla volta.";
            case "raccoglitore" -> "sto piantando e raccogliendo in giro, il mondo si riempie.";
            case "mercante" -> "se hai smeraldi, cliccami col destro: ho roba buona.";
            default -> "sono appena tornato da un giro, c'è tanto da vedere là fuori.";
        };
        player.sendSystemMessage(Component.literal(
                "<" + this.getDisplayName().getString() + " " + jobLabel() + "> " + hello + ", "
                        + player.getDisplayName().getString() + "! " + line));
        this.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
    }

    @Override
    public InteractionResult interactAt(Player player, Vec3 hitPos, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (this.level().isClientSide()) return InteractionResult.SUCCESS;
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
            player.sendSystemMessage(Component.literal(
                    "<" + name + " " + jobLabel() + "> Ciao! Vivo qui vicino e mi faccio la mia vita."
                            + familyLine() + CultureService.dialogueLine(serverLevel, this) + " "
                            + "In tasca ho " + countLogs() + " tronchi, " + countItem(Items.OAK_PLANKS)
                            + " assi, " + countItem(Items.COBBLESTONE) + " pietra, "
                            + countItem(Items.IRON_INGOT) + " ferro. "
                            + "Ho " + economyData.walletEmeralds + " smeraldi in tasca. "
                            + "Dammi " + price + " smeraldi (click destro con smeraldi in mano) e ti do "
                            + bundle + "x " + goodsItem.getDescription().getString() + "."));
            this.playSound(SoundEvents.VILLAGER_TRADE, 1.0f, 1.0f);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("NpcJob", job == null ? "" : job);
        tag.putInt("NpcBuilds", buildsDone);
        tag.putInt("NpcHouses", housesBuilt);
        tag.putBoolean("NpcMigrating", migrating);
        tag.putLong("NpcMigrateStart", migrateStartTick);
        tag.putDouble("NpcMigrateAngle", migrateAngle);
        tag.putLong("NpcNextHunger", nextHungerTick);
        tag.putInt("NpcFood", foodLevel);
        tag.putBoolean("NpcKit", kitGiven);
        economyData.saveTo(tag);
        ListTag inv = new ListTag();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()) inv.add(stack.save(this.level().registryAccess()));
        }
        tag.put("NpcInventory", inv);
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
        if (tag.contains("NpcJob")) {
            String savedJob = tag.getString("NpcJob");
            job = savedJob.isBlank() ? null : savedJob; // null: ensureIdentity assegna a caso
        }
        buildsDone = tag.getInt("NpcBuilds");
        housesBuilt = tag.getInt("NpcHouses");
        migrating = tag.getBoolean("NpcMigrating");
        migrateStartTick = tag.contains("NpcMigrateStart") ? tag.getLong("NpcMigrateStart") : -1;
        migrateAngle = tag.contains("NpcMigrateAngle")
                ? tag.getDouble("NpcMigrateAngle") : Double.NaN;
        nextHungerTick = tag.contains("NpcNextHunger") ? tag.getLong("NpcNextHunger") : 0;
        timersJittered = false; // timer sfalsati al primo pensiero dopo il reload
        if (tag.contains("NpcFood")) foodLevel = Math.max(0, Math.min(20, tag.getInt("NpcFood")));
        kitGiven = tag.getBoolean("NpcKit");
        economyData.loadFrom(tag); // tag v1 senza chiavi Eco*: default, tratto -1
        ListTag inv = tag.getList("NpcInventory", Tag.TAG_COMPOUND);
        for (int i = 0; i < inv.size() && i < inventory.getContainerSize(); i++) {
            ItemStack.parse(this.level().registryAccess(), inv.getCompound(i))
                    .ifPresent(stack -> inventory.addItem(stack));
        }
        family.load(tag);    // chiave assente (mondo v1) = adulto single da inizializzare
        affinity.load(tag);
        appliedStage = null; // scala riapplicata al primo think
        lastAgeTick = -1;
        nextFamilyDayTick = -1;
        if (tag.contains("HomeX")) {
            home = new BlockPos(tag.getInt("HomeX"), tag.getInt("HomeY"), tag.getInt("HomeZ"));
        }
    }

    @Override
    public void die(DamageSource source) {
        ServerLevel level = this.level() instanceof ServerLevel serverLevel ? serverLevel : null;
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
            if (business.supplier != null && this.getUUID().equals(business.supplier.npcId)) {
                business.supplier = null;
                changed = true;
            }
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
