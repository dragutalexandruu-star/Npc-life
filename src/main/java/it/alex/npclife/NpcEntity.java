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
import net.minecraft.world.entity.EntityType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.item.ItemEntity;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.phys.Vec3;

/**
 * NPC autonomo v1: ha un nome, un mestiere e una casa (accampamento).
 * Routine: giorno lavora/esplora/costruisce piccole cose, sera torna a casa,
 * notte riposa. Saluta il player vicino e scambia 1 smeraldo con un prodotto
 * del suo mestiere (click destro con smeraldo in mano).
 */
public class NpcEntity extends PathfinderMob {
    private static final String[] NAMES = {
            "Marco", "Giulia", "Luca", "Sofia", "Alessandro", "Chiara", "Matteo", "Elena",
            "Davide", "Francesca", "Simone", "Valentina", "Andrea", "Martina", "Fabio", "Laura"};
    private static final String[] JOBS = {"costruttore", "raccoglitore", "mercante", "esploratore"};

    private String job = JOBS[0];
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
    private int mineProgress = 0;
    private long nextActionTick = 0;
    private long nextCraftTick = 0;
    private long nextCombatScanTick = 0;
    private boolean kitGiven = false;
    private boolean migrating = false;      // ha deciso di partire: cammina via dal campo
    private long migrateStartTick = -1;
    private long nextMigrationCheckTick = 0;

    public NpcEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        // Come un player: sa passare/aprire le porte lungo il percorso.
        if (this.getNavigation() instanceof GroundPathNavigation groundNav) {
            groundNav.setCanOpenDoors(true);
            groundNav.setCanPassDoors(true);
        }
        this.setPathfindingMalus(PathType.DOOR_WOOD_CLOSED, 0.0f);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.32)
                .add(Attributes.FOLLOW_RANGE, 48.0);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(8, new LookAtPlayerGoal(this, Player.class, 8.0f));
        this.goalSelector.addGoal(9, new RandomLookAroundGoal(this));
    }

    public String getJob() { return job; }
    public void setJob(String job) { this.job = job; }
    public void setHome(BlockPos pos) { this.home = pos.immutable(); }

    /** Nome e mestiere se non ancora assegnati (spawn da campo/comando/uovo). */
    public void ensureIdentity() {
        if (this.getCustomName() == null) {
            String name = NAMES[this.random.nextInt(NAMES.length)];
            this.setCustomName(Component.literal(name));
            this.setCustomNameVisible(true);
        }
        if (!kitGiven) {
            kitGiven = true;
            // Kit iniziale da sopravvivenza: attrezzo del mestiere + cibo.
            Item tool = switch (job) {
                case "costruttore" -> Items.WOODEN_AXE;
                case "raccoglitore" -> Items.WOODEN_HOE;
                case "mercante" -> Items.WOODEN_SWORD;
                default -> Items.WOODEN_PICKAXE;
            };
            this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(tool));
            addToInventory(new ItemStack(Items.BREAD, 3));
            addToInventory(new ItemStack(Items.OAK_PLANKS, 8));
        }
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

        if (home == null) {
            home = this.blockPosition();
            if (this.getCustomName() == null) {
                job = JOBS[this.random.nextInt(JOBS.length)];
            }
            ensureIdentity();
        }

        // LOD comportamentale: vicino al player AI completa; lontano (es. campo
        // in forceload) pensiero raro e azioni semplici, ma vita vera e graduale.
        // Niente catch-up: se i chunk sono scaricati, la vita e' in pausa (come vanilla).
        if (now < nextThinkTick) return;
        boolean far = level.getNearestPlayer(this, NpcLifeConfig.lodFarDistance) == null;
        if (!far) greetNearbyPlayer(level, now);
        nextThinkTick = now + (far
                ? NpcLifeConfig.lodFarThinkTicks + this.random.nextInt(40)
                : NpcLifeConfig.lodNearThinkTicks + this.random.nextInt(10));

        if (migrating) {
            tickMigration(level, now);
            return;
        }
        maybeDecideMigration(level, now);

        long dayTime = level.getDayTime() % 24000L;
        boolean night = dayTime >= 13000 && dayTime < 23000;
        boolean evening = dayTime >= 11000 && dayTime < 13000;

        if (night) {
            // Notte: torna a casa e riposa
            if (this.blockPosition().distSqr(home) > 9) {
                this.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 0.9);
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
            // Sera: rientra verso l'accampamento, si accende il fuoco
            this.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 0.8);
            maybePlace(level, home, Blocks.CAMPFIRE.defaultBlockState(), now, true);
            return;
        }

        // Bisogni player-like prima del lavoro: mangiare, difendersi, craftare.
        if (!far) {
            if (tryEat(now)) return;
            if (tickCombat(level, now)) return;
            maybeCraftAndEquip(level, now);
            collectNearbyDrops(level);
            // Se sta minando un blocco, continua finche' non lo rompe (azione vera).
            if (mineTarget != null) { tickMining(level, now); return; }
        }

        // Giorno: vita vera, secondo il mestiere.
        // Lontano dal player (LOD): niente vagabondaggio/pathfinding continuo,
        // resta al campo e fa solo il lavoro graduale (costruisce/pianta piano).
        if (far) {
            if (this.blockPosition().distSqr(home) > 64) {
                this.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 0.8);
            }
            if (now >= nextBuildTick) {
                if (job.equals("costruttore") && buildsDone < 60) {
                    nextBuildTick = now + 600 + this.random.nextInt(600);
                    if (housesBuilt < 6 && this.random.nextInt(16) == 0) buildHouse(level);
                    else buildSmallThing(level);
                } else if (job.equals("raccoglitore") && buildsDone < 80) {
                    nextBuildTick = now + 600 + this.random.nextInt(600);
                    plantSomething(level);
                }
            }
            return;
        }
        switch (job) {
            case "costruttore" -> {
                if (countItem(Items.OAK_PLANKS) < 16 && now >= nextActionTick) {
                    nextActionTick = now + 100;
                    if (startMining(level, "log")) return;
                }
                wanderNear(home, 14, 0.7);
                if (now >= nextBuildTick && buildsDone < 60) {
                    nextBuildTick = now + 600 + this.random.nextInt(600); // crescita graduale, visibile
                    if (housesBuilt < 6 && this.random.nextInt(16) == 0) buildHouse(level);
                    else buildSmallThing(level);
                }
            }
            case "raccoglitore" -> {
                if ((countLogs() < 4 || foodLevel < 10) && now >= nextActionTick) {
                    nextActionTick = now + 100;
                    if (startMining(level, "log")) return;
                }
                wanderNear(home, 24, 0.8);
                if (now >= nextBuildTick && buildsDone < 80) {
                    nextBuildTick = now + 400 + this.random.nextInt(400);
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

    private void wanderNear(BlockPos center, int radius, double speed) {
        if (!this.getNavigation().isDone() && this.random.nextInt(4) != 0) return;
        int x = center.getX() + this.random.nextInt(radius * 2 + 1) - radius;
        int z = center.getZ() + this.random.nextInt(radius * 2 + 1) - radius;
        BlockPos target = new BlockPos(x, this.level().getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        this.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, speed);
    }

    /** Costruisce piccole cose: lampione, panchina, fioriera, sentiero. Solo su aria libera. */
    private void buildSmallThing(ServerLevel level) {
        // Costruisce con materiali veri: senza assi/pietra in inventario, non piazza nulla.
        boolean hasWood = countItem(Items.OAK_PLANKS) >= 2 || countLogs() >= 1;
        if (!hasWood && countItem(Items.COBBLESTONE) < 2) return;
        BlockPos base = findFreeSpotNearHome(level, 12);
        if (base == null) return;
        int kind = this.random.nextInt(4);
        boolean placed = false;
        switch (kind) {
            case 0 -> { // lampione: palo + lanterna
                placed = placeIfAir(level, base, Blocks.OAK_FENCE.defaultBlockState())
                        & placeIfAir(level, base.above(), Blocks.LANTERN.defaultBlockState());
            }
            case 1 -> placed = placeIfAir(level, base, Blocks.OAK_STAIRS.defaultBlockState()); // panchina
            case 2 -> placed = placeIfAir(level, base, Blocks.COBBLESTONE_WALL.defaultBlockState());
            default -> { // sentiero: trasforma erba in terra battuta, senza distruggere costruzioni
                BlockPos ground = base.below();
                if (level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) {
                    level.setBlock(ground, Blocks.DIRT_PATH.defaultBlockState(), 3);
                    placed = true;
                }
            }
        }
        if (placed) {
            buildsDone++;
            if (!consumeItem(Items.OAK_PLANKS, 2)) consumeItem(Items.COBBLESTONE, 2);
            foodLevel = Math.max(0, foodLevel - 1); // lavorare consuma fame, come un player
        }
    }

    private void plantSomething(ServerLevel level) {
        BlockPos base = findFreeSpotNearHome(level, 20);
        if (base == null) return;
        BlockState[] plants = {
                Blocks.POPPY.defaultBlockState(), Blocks.DANDELION.defaultBlockState(),
                Blocks.OAK_SAPLING.defaultBlockState(), Blocks.BIRCH_SAPLING.defaultBlockState(),
                Blocks.SWEET_BERRY_BUSH.defaultBlockState()};
        if (placeIfAir(level, base, plants[this.random.nextInt(plants.length)])) buildsDone++;
    }

    private BlockPos findFreeSpotNearHome(ServerLevel level, int radius) {
        for (int i = 0; i < 12; i++) {
            int x = home.getX() + this.random.nextInt(radius * 2 + 1) - radius;
            int z = home.getZ() + this.random.nextInt(radius * 2 + 1) - radius;
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            BlockState ground = level.getBlockState(pos.below());
            if (level.getBlockState(pos).isAir()
                    && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT) || ground.is(Blocks.PODZOL))) {
                return pos;
            }
        }
        return null;
    }

    private boolean placeIfAir(ServerLevel level, BlockPos pos, BlockState state) {
        if (!level.getBlockState(pos).isAir()) return false;
        return level.setBlock(pos, state, 3);
    }

    private void maybePlace(ServerLevel level, BlockPos near, BlockState state, long now, boolean once) {
        BlockPos pos = near.offset(1, 0, 0);
        if (level.getBlockState(pos).isAir()
                && level.getBlockState(pos.below()).isSolidRender(level, pos.below())) {
            level.setBlock(pos, state, 3);
        }
    }


    /** Piccola casa 5x5: pareti legno, tetto, porta aperta, torcia. Solo su terreno libero. */
    private void buildHouse(ServerLevel level) {
        // Una casetta richiede materiali raccolti veri (~32 assi): niente magia.
        if (countItem(Items.OAK_PLANKS) < 32) return;
        BlockPos spot = findFreeSpotNearHome(level, 20);
        if (spot == null) return;
        int x0 = spot.getX() - 2, z0 = spot.getZ() - 2, y = spot.getY();
        // controllo area libera
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) for (int dy = 0; dy < 4; dy++) {
            if (!level.getBlockState(new BlockPos(x0 + dx, y + dy, z0 + dz)).isAir()) return;
        }
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 5; dz++) {
            boolean wall = dx == 0 || dx == 4 || dz == 0 || dz == 4;
            level.setBlock(new BlockPos(x0 + dx, y - 1, z0 + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            if (wall) {
                for (int dy = 0; dy < 3; dy++) {
                    if (dz == 4 && dx == 2 && dy < 2) continue; // porta
                    if (dy == 1 && ((dx == 2 && dz == 0) || (dz == 2 && (dx == 0 || dx == 4)))) {
                        level.setBlock(new BlockPos(x0 + dx, y + dy, z0 + dz), Blocks.GLASS_PANE.defaultBlockState(), 3);
                    } else {
                        level.setBlock(new BlockPos(x0 + dx, y + dy, z0 + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    }
                }
            }
            level.setBlock(new BlockPos(x0 + dx, y + 3, z0 + dz), Blocks.OAK_SLAB.defaultBlockState(), 3);
        }
        level.setBlock(new BlockPos(x0 + 2, y, z0 + 2), Blocks.TORCH.defaultBlockState(), 3);
        level.setBlock(new BlockPos(x0 + 1, y, z0 + 1), Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
        consumeItem(Items.OAK_PLANKS, 32);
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
        if (this.random.nextDouble() > NpcLifeConfig.migrationChance) return;
        long population = level.getEntitiesOfClass(NpcEntity.class,
                this.getBoundingBox().inflate(48)).size();
        if (population <= 3) return; // il campo non resta vuoto
        migrating = true;
        migrateStartTick = now;
        Player player = level.getNearestPlayer(this, 16.0);
        if (player != null) {
            player.sendSystemMessage(Component.literal(
                    "<" + this.getDisplayName().getString() + "> Ho deciso di partire: "
                            + "vado a cercare un nuovo posto dove vivere. Addio!"));
        }
    }

    private void tickMigration(ServerLevel level, long now) {
        if (migrateStartTick < 0) migrateStartTick = now;
        double distSqr = this.blockPosition().distSqr(home);
        if (distSqr > 96 * 96 || now - migrateStartTick > 12000) {
            this.discard(); // lontano abbastanza: il viaggio continua fuori scena
            return;
        }
        if (this.getNavigation().isDone()) {
            double angle = Math.atan2(this.getZ() - home.getZ(), this.getX() - home.getX());
            if (distSqr < 16) angle = this.random.nextDouble() * Math.PI * 2;
            int x = home.getX() + (int) Math.round(Math.cos(angle) * 128);
            int z = home.getZ() + (int) Math.round(Math.sin(angle) * 128);
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            this.getNavigation().moveTo(x + 0.5, y, z + 0.5, 0.9);
        }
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

    /** Raccoglie drop a terra vicini nel proprio inventario (come un player). */
    private void collectNearbyDrops(ServerLevel level) {
        for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class,
                this.getBoundingBox().inflate(2.5))) {
            ItemStack stack = drop.getItem();
            if (!stack.isEmpty() && addToInventory(stack)) {
                drop.discard();
            }
        }
    }

    /**
     * Difesa: se un mob ostile e' vicino, combatte se equipaggiato e in salute,
     * altrimenti fugge verso casa/luce. Ritorna true se l'azione occupa il tick.
     */
    private boolean tickCombat(ServerLevel level, long now) {
        if (now < nextCombatScanTick) return false;
        nextCombatScanTick = now + 10;
        Monster hostile = null;
        double best = 16 * 16;
        for (Monster m : level.getEntitiesOfClass(Monster.class, this.getBoundingBox().inflate(16))) {
            double d = this.distanceToSqr(m);
            if (d < best) { best = d; hostile = m; }
        }
        if (hostile == null) return false;
        ItemStack weapon = this.getMainHandItem();
        boolean armed = weapon.is(Items.WOODEN_SWORD) || weapon.is(Items.STONE_SWORD)
                || weapon.is(Items.IRON_SWORD) || weapon.is(Items.DIAMOND_SWORD)
                || weapon.is(Items.WOODEN_AXE) || weapon.is(Items.STONE_AXE)
                || weapon.is(Items.IRON_AXE) || weapon.is(Items.DIAMOND_AXE);
        boolean brave = armed && this.getHealth() > 8 && foodLevel > 4;
        if (!brave) {
            // Fugge a casa (luce/riparo): niente eroe senza equipaggiamento.
            this.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 1.1);
            return true;
        }
        if (best > 2.2 * 2.2) {
            this.getNavigation().moveTo(hostile, 1.0);
        } else {
            this.swing(InteractionHand.MAIN_HAND);
            this.doHurtTarget(hostile);
            damageToolInHand();
        }
        return true;
    }

    /** Cerca un blocco da minare vicino a casa (campione limitato, niente scansioni enormi). */
    private boolean startMining(ServerLevel level, String kind) {
        for (int i = 0; i < 40; i++) {
            int x = home.getX() + this.random.nextInt(33) - 16;
            int z = home.getZ() + this.random.nextInt(33) - 16;
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            for (int dy = 0; dy >= -3; dy--) {
                BlockPos pos = new BlockPos(x, y + dy, z);
                BlockState state = level.getBlockState(pos);
                boolean match = kind.equals("log")
                        ? state.is(BlockTags.LOGS)
                        : (state.is(Blocks.STONE) || state.is(Blocks.COAL_ORE) || state.is(Blocks.IRON_ORE));
                // Anti-griefing: mai blocchi piazzati vicino al centro campo/costruzioni.
                if (match && pos.distSqr(home) > 36) {
                    mineTarget = pos.immutable();
                    mineProgress = 0;
                    equipToolFor(kind);
                    return true;
                }
            }
        }
        return false;
    }

    /** Mining vero: cammina al blocco, lo colpisce col tempo di rottura, raccoglie i drop. */
    private void tickMining(ServerLevel level, long now) {
        BlockState state = level.getBlockState(mineTarget);
        if (state.isAir()) { mineTarget = null; return; }
        double distSqr = this.blockPosition().distSqr(mineTarget);
        if (distSqr > 9) {
            this.getNavigation().moveTo(mineTarget.getX() + 0.5, mineTarget.getY(),
                    mineTarget.getZ() + 0.5, 0.9);
            if (this.getNavigation().isDone() && distSqr > 25) mineTarget = null; // irraggiungibile
            return;
        }
        this.getNavigation().stop();
        this.swing(InteractionHand.MAIN_HAND);
        float hardness = Math.max(0.2f, state.getDestroySpeed(level, mineTarget));
        int neededTicks = (int) Math.ceil(hardness * 30); // attrezzo giusto = piu' veloce in pratica
        mineProgress += 10; // pensiero ogni ~10 tick vicino al player
        if (mineProgress >= neededTicks) {
            level.destroyBlock(mineTarget, true, this); // drop veri a terra
            damageToolInHand();
            foodLevel = Math.max(0, foodLevel - 1);
            mineTarget = null;
            mineProgress = 0;
            collectNearbyDrops(level);
        }
    }

    private void equipToolFor(String kind) {
        Item[] axes = {Items.DIAMOND_AXE, Items.IRON_AXE, Items.STONE_AXE, Items.WOODEN_AXE};
        Item[] picks = {Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE, Items.STONE_PICKAXE, Items.WOODEN_PICKAXE};
        for (Item tool : kind.equals("log") ? axes : picks) {
            if (countItem(tool) > 0 && consumeItem(tool, 1)) {
                ItemStack old = this.getMainHandItem();
                if (!old.isEmpty()) addToInventory(old);
                this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(tool));
                return;
            }
        }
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
        // Assi e bastoni
        if (countItem(Items.OAK_PLANKS) < 16 && consumeAnyLog(1)) {
            addToInventory(new ItemStack(Items.OAK_PLANKS, 4));
        }
        if (countItem(Items.STICK) < 4 && consumeItem(Items.OAK_PLANKS, 2)) {
            addToInventory(new ItemStack(Items.STICK, 4));
        }
        // Fusione: ferro grezzo + carbone -> lingotto (fornace/falo' del campo, semplificato)
        if (countItem(Items.RAW_IRON) > 0 && countItem(Items.COAL) > 0
                && consumeItem(Items.RAW_IRON, 1) && consumeItem(Items.COAL, 1)) {
            addToInventory(new ItemStack(Items.IRON_INGOT, 1));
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
                && consumeItem(Items.STRING, 3) && consumeItem(Items.STICK, 3)) {
            addToInventory(new ItemStack(Items.BOW, 1));
        }
    }

    private void craftToolIfMissing(Item tool, Item material, int materialCount) {
        if (countItem(tool) > 0 || this.getMainHandItem().is(tool)) return;
        if (countItem(Items.STICK) < 2) return;
        if (consumeItem(material, materialCount) && consumeItem(Items.STICK, 2)) {
            addToInventory(new ItemStack(tool, 1));
        }
    }

    private void equipArmor(EquipmentSlot slot, Item ironPiece, Item leatherPiece,
                            Item ironMat, int ironCost, Item leatherMat, int leatherCost) {
        ItemStack current = this.getItemBySlot(slot);
        if (current.is(ironPiece)) return;
        if (countItem(ironPiece) > 0 && consumeItem(ironPiece, 1)) {
            if (!current.isEmpty()) addToInventory(current);
            this.setItemSlot(slot, new ItemStack(ironPiece));
            return;
        }
        if (consumeItem(ironMat, ironCost)) {
            if (!current.isEmpty()) addToInventory(current);
            this.setItemSlot(slot, new ItemStack(ironPiece));
            return;
        }
        if (current.is(leatherPiece)) return;
        if (countItem(leatherPiece) > 0 && consumeItem(leatherPiece, 1)) {
            this.setItemSlot(slot, new ItemStack(leatherPiece));
        } else if (consumeItem(leatherMat, leatherCost)) {
            this.setItemSlot(slot, new ItemStack(leatherPiece));
        }
    }

    private void greetNearbyPlayer(ServerLevel level, long now) {
        if (now - lastGreetTick < 6000) return; // saluta al massimo ogni 5 minuti
        Player player = level.getNearestPlayer(this, 6.0);
        if (player == null) return;
        lastGreetTick = now;
        long dayTime = level.getDayTime() % 24000L;
        String hello = dayTime < 6000 ? "Buongiorno" : dayTime < 12000 ? "Ciao" : "Buonasera";
        String line = switch (job) {
            case "costruttore" -> "sto sistemando il nostro accampamento, un pezzo alla volta.";
            case "raccoglitore" -> "sto piantando e raccogliendo in giro, il mondo si riempie.";
            case "mercante" -> "se hai uno smeraldo, cliccami col destro: ho roba buona.";
            default -> "sono appena tornato da un giro, c'è tanto da vedere là fuori.";
        };
        player.sendSystemMessage(Component.literal(
                "<" + this.getDisplayName().getString() + " il " + job + "> " + hello + ", "
                        + player.getDisplayName().getString() + "! " + line));
        this.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
    }

    @Override
    public InteractionResult interactAt(Player player, Vec3 hitPos, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (this.level().isClientSide()) return InteractionResult.SUCCESS;
        ItemStack held = player.getItemInHand(hand);
        String name = this.getDisplayName().getString();
        if (held.is(Items.EMERALD)) {
            if (!player.getAbilities().instabuild) held.shrink(1);
            ItemStack goods = switch (job) {
                case "costruttore" -> new ItemStack(Items.OAK_PLANKS, 16);
                case "raccoglitore" -> new ItemStack(Items.BREAD, 4);
                case "mercante" -> new ItemStack(Items.IRON_INGOT, 2);
                default -> new ItemStack(Items.COMPASS, 1);
            };
            if (!player.getInventory().add(goods)) player.drop(goods, false);
            player.sendSystemMessage(Component.literal(
                    "<" + name + "> Affare fatto! Grazie dello smeraldo."));
            this.playSound(SoundEvents.VILLAGER_YES, 1.0f, 1.0f);
        } else {
            player.sendSystemMessage(Component.literal(
                    "<" + name + " il " + job + "> Ciao! Vivo qui vicino e mi faccio la mia vita. "
                            + "In tasca ho " + countLogs() + " tronchi, " + countItem(Items.OAK_PLANKS)
                            + " assi, " + countItem(Items.COBBLESTONE) + " pietra, "
                            + countItem(Items.IRON_INGOT) + " ferro. "
                            + "Dammi 1 smeraldo (click destro con smeraldo in mano) e ti do qualcosa del mio mestiere."));
            this.playSound(SoundEvents.VILLAGER_TRADE, 1.0f, 1.0f);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("NpcJob", job);
        tag.putInt("NpcBuilds", buildsDone);
        tag.putInt("NpcHouses", housesBuilt);
        tag.putBoolean("NpcMigrating", migrating);
        tag.putInt("NpcFood", foodLevel);
        tag.putBoolean("NpcKit", kitGiven);
        ListTag inv = new ListTag();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()) inv.add(stack.save(this.level().registryAccess()));
        }
        tag.put("NpcInventory", inv);
        if (home != null) {
            tag.putInt("HomeX", home.getX());
            tag.putInt("HomeY", home.getY());
            tag.putInt("HomeZ", home.getZ());
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("NpcJob")) job = tag.getString("NpcJob");
        buildsDone = tag.getInt("NpcBuilds");
        housesBuilt = tag.getInt("NpcHouses");
        migrating = tag.getBoolean("NpcMigrating");
        if (tag.contains("NpcFood")) foodLevel = tag.getInt("NpcFood");
        kitGiven = tag.getBoolean("NpcKit");
        ListTag inv = tag.getList("NpcInventory", Tag.TAG_COMPOUND);
        for (int i = 0; i < inv.size() && i < inventory.getContainerSize(); i++) {
            ItemStack.parse(this.level().registryAccess(), inv.getCompound(i))
                    .ifPresent(stack -> inventory.addItem(stack));
        }
        if (tag.contains("HomeX")) {
            home = new BlockPos(tag.getInt("HomeX"), tag.getInt("HomeY"), tag.getInt("HomeZ"));
        }
    }

    @Override
    protected SoundEvent getAmbientSound() { return SoundEvents.VILLAGER_AMBIENT; }
    @Override
    protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.VILLAGER_HURT; }
    @Override
    protected SoundEvent getDeathSound() { return SoundEvents.VILLAGER_DEATH; }
}
