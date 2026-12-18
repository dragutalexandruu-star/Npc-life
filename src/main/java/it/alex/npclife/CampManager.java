package it.alex.npclife;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Cuore della nuova direzione "vita vera e leggera":
 * - Viaggiando, il player trova piccoli accampamenti APPENA cominciati
 *   (tenda, falò, 2-4 NPC): niente lavoro finto già fatto, la vita inizia da lì.
 * - I campi nascono solo in chunk già generati/caricati vicino al percorso del
 *   player: non generiamo/renderizziamo mondo lontano.
 * - Da scoperti, gli NPC vivono davvero (routine/costruzione graduale) mentre
 *   i chunk sono caricati; opzionale forceload mirato con tetto massimo.
 * - Arrivi di viandanti a piedi dal bordo del campo (migrazione leggera in entrata).
 * Niente catch-up del tempo passato: se nessuno carica i chunk, la vita è in pausa,
 * come per i villager vanilla.
 */
public final class CampManager {
    private static final Map<UUID, BlockPos> LAST_ANCHOR = new HashMap<>();
    private static long tickCounter = 0;

    private CampManager() {}

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(CampManager::onServerTick);
    }

    private static void onServerTick(MinecraftServer server) {
        tickCounter++;
        ServerLevel overworld = server.overworld();

        // Scoperta campi + forceload: controllo leggero ogni 5 secondi.
        if (tickCounter % 100 == 0) {
            checkDiscovery(server, overworld);
            applyForceloads(overworld);
        }
        // Arrivi viandanti: controllo raro e sfalsato.
        // controllo raro vero (QA)
        if (tickCounter % Math.max(1200, NpcLifeConfig.arrivalCheckTicks) == 0) {
            maybeArrival(overworld);
        }
        // Generazione campi durante esplorazione.
        if (!NpcLifeConfig.campSpawnEnabled) return;
        if (tickCounter % Math.max(20, NpcLifeConfig.campCheckIntervalTicks) != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            BlockPos pos = player.blockPosition();
            BlockPos anchor = LAST_ANCHOR.get(player.getUUID());
            if (anchor == null) {
                LAST_ANCHOR.put(player.getUUID(), pos.immutable());
                continue;
            }
            double travelled = Math.sqrt(pos.distSqr(anchor));
            if (travelled < NpcLifeConfig.campMinTravelBlocks) continue;
            LAST_ANCHOR.put(player.getUUID(), pos.immutable());
            if (overworld.random.nextDouble() > NpcLifeConfig.campSpawnChance) continue;
            trySpawnCampNear(overworld, player);
        }
    }

    /** Cerca un punto idoneo già generato/caricato e fonda un piccolo accampamento. */
    public static boolean trySpawnCampNear(ServerLevel level, ServerPlayer player) {
        CampRegistry registry = CampRegistry.get(level);
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = level.random.nextDouble() * Math.PI * 2;
            int dist = NpcLifeConfig.campMinDistanceFromPlayer
                    + level.random.nextInt(Math.max(1,
                            NpcLifeConfig.campMaxDistanceFromPlayer - NpcLifeConfig.campMinDistanceFromPlayer));
            int x = player.blockPosition().getX() + (int) Math.round(Math.cos(angle) * dist);
            int z = player.blockPosition().getZ() + (int) Math.round(Math.sin(angle) * dist);
            BlockPos spot = surfaceSpot(level, x, z);
            if (spot == null) continue;
            if (registry.isTooCloseToExistingCamp(spot, NpcLifeConfig.campMinDistanceBetweenCamps)) continue;
            // Niente campi dentro/accanto a villaggi o NPC esistenti.
            if (!level.getEntitiesOfClass(NpcEntity.class, new AABB(spot).inflate(40)).isEmpty()) continue;
            buildSmallCamp(level, spot);
            registry.addCamp(spot, level.getGameTime());
            spawnCampNpcs(level, spot);
            NpcLifeMod.LOGGER.info("NPC Life: nuovo accampamento a {} {} {}", spot.getX(), spot.getY(), spot.getZ());
            return true;
        }
        return false;
    }

    /** Punto in superficie idoneo, solo se il chunk è già caricato (mondo già generato). */
    private static BlockPos surfaceSpot(ServerLevel level, int x, int z) {
        if (!level.hasChunkAt(new BlockPos(x, 0, z))) return null;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos pos = new BlockPos(x, y, z);
        BlockState ground = level.getBlockState(pos.below());
        boolean goodGround = ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT)
                || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.PODZOL)
                || ground.is(Blocks.SAND) || ground.is(Blocks.GRAVEL)
                || ground.is(Blocks.SNOW_BLOCK) || ground.is(Blocks.MOSS_BLOCK);
        if (!goodGround) return null;
        if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()) return null;
        if (!level.canSeeSky(pos)) return null;
        // Pendenza dolce: angoli entro 3 blocchi di altezza.
        int[][] corners = {{-4, -4}, {4, -4}, {-4, 4}, {4, 4}};
        for (int[] c : corners) {
            if (!level.hasChunkAt(new BlockPos(x + c[0], 0, z + c[1]))) return null;
            int cy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + c[0], z + c[1]);
            if (Math.abs(cy - y) > 3) return null;
        }
        return pos;
    }

    /**
     * Accampamento appena cominciato: falò, tronchi-sedile, piccola tenda,
     * tavolo da lavoro, cassa, lanterna. Solo su aria libera, niente distruzione.
     */
    private static void buildSmallCamp(ServerLevel level, BlockPos center) {
        placeIfAir(level, center, Blocks.CAMPFIRE.defaultBlockState());
        placeIfAir(level, center.offset(2, 0, 0), Blocks.OAK_LOG.defaultBlockState());
        placeIfAir(level, center.offset(-2, 0, 0), Blocks.OAK_LOG.defaultBlockState());
        placeIfAir(level, center.offset(0, 0, 2), Blocks.OAK_LOG.defaultBlockState());
        placeIfAir(level, center.offset(3, 0, 2), Blocks.CRAFTING_TABLE.defaultBlockState());
        placeIfAir(level, center.offset(3, 0, -2), Blocks.CHEST.defaultBlockState());
        placeIfAir(level, center.offset(-3, 0, 2), Blocks.OAK_FENCE.defaultBlockState());
        placeIfAir(level, center.offset(-3, 1, 2), Blocks.LANTERN.defaultBlockState());
        // Tenda semplice: 4 pali + tetto di lana bianca 3x3 a 2 blocchi d'altezza.
        BlockPos tent = center.offset(0, 0, -4);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                placeIfAir(level, tent.offset(dx, 2, dz), Blocks.WHITE_WOOL.defaultBlockState());
            }
        }
        placeIfAir(level, tent.offset(-1, 0, -1), Blocks.OAK_FENCE.defaultBlockState());
        placeIfAir(level, tent.offset(1, 0, -1), Blocks.OAK_FENCE.defaultBlockState());
        placeIfAir(level, tent.offset(-1, 1, -1), Blocks.OAK_FENCE.defaultBlockState());
        placeIfAir(level, tent.offset(1, 1, -1), Blocks.OAK_FENCE.defaultBlockState());
        placeIfAir(level, tent, Blocks.HAY_BLOCK.defaultBlockState());
        // Piccola radura battuta intorno al falò (solo erba -> sentiero).
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos ground = center.offset(dx, -1, dz);
                if (level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) {
                    level.setBlock(ground, Blocks.DIRT_PATH.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void spawnCampNpcs(ServerLevel level, BlockPos center) {
        int count = NpcLifeConfig.campMinNpcs
                + level.random.nextInt(Math.max(1, NpcLifeConfig.campMaxNpcs - NpcLifeConfig.campMinNpcs + 1));
        String[] jobOrder = {"costruttore", "mercante", "raccoglitore", "esploratore"};
        for (int i = 0; i < count; i++) {
            NpcEntity npc = NpcLifeMod.NPC.create(level);
            if (npc == null) continue;
            double angle = (Math.PI * 2 / Math.max(1, count)) * i;
            npc.moveTo(center.getX() + 0.5 + Math.cos(angle) * 2.5, center.getY(),
                    center.getZ() + 0.5 + Math.sin(angle) * 2.5, level.random.nextFloat() * 360f, 0);
            npc.setHome(center);
            npc.setJob(jobOrder[i % jobOrder.length]);
            npc.ensureIdentity();
            level.addFreshEntity(npc);
        }
    }

    private static void checkDiscovery(MinecraftServer server, ServerLevel level) {
        CampRegistry registry = CampRegistry.get(level);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            CampRegistry.Camp camp = registry.campNear(player.blockPosition(), 40);
            if (camp != null && !camp.discovered) {
                registry.markDiscovered(camp);
                player.sendSystemMessage(Component.literal(
                        "Hai scoperto un piccolo accampamento: qualcuno ha appena iniziato a vivere qui."));
            }
        }
    }

    /**
     * Forceload mirato e limitato (opzionale, default OFF): tiene caricati solo
     * i primi N campi scoperti, cosi' la loro vita continua davvero anche lontano.
     * Se disattivato, rimuove i forceload messi da noi.
     */
    private static void applyForceloads(ServerLevel level) {
        CampRegistry registry = CampRegistry.get(level);
        int forcedCount = 0;
        for (CampRegistry.Camp camp : registry.camps()) {
            boolean shouldForce = NpcLifeConfig.forceLoadCamps && camp.discovered
                    && forcedCount < NpcLifeConfig.forceLoadMaxCamps;
            if (shouldForce) forcedCount++;
            if (shouldForce != camp.forced) {
                int cx = camp.center.getX() >> 4;
                int cz = camp.center.getZ() >> 4;
                int r = NpcLifeConfig.forceLoadRadiusChunks;
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        level.setChunkForced(cx + dx, cz + dz, shouldForce);
                    }
                }
                registry.markForced(camp, shouldForce);
            }
        }
    }

    /**
     * Arrivo leggero: ogni tanto un viandante compare al bordo di un campo
     * scoperto e carico e ci cammina dentro (niente teleport nel mezzo,
     * niente simulazione del viaggio lontano).
     */
    private static void maybeArrival(ServerLevel level) {
        long dayTime = level.getDayTime() % 24000L;
        if (dayTime > 11000) return; // solo di giorno
        CampRegistry registry = CampRegistry.get(level);
        for (CampRegistry.Camp camp : registry.camps()) {
            if (!camp.discovered) continue;
            if (!level.hasChunkAt(camp.center)) continue;
            if (level.random.nextDouble() > NpcLifeConfig.arrivalChance) continue;
            long population = level.getEntitiesOfClass(NpcEntity.class,
                    new AABB(camp.center).inflate(48)).size();
            if (population == 0 || population >= NpcLifeConfig.maxNpcsPerCamp) continue;
            double angle = level.random.nextDouble() * Math.PI * 2;
            int x = camp.center.getX() + (int) Math.round(Math.cos(angle) * 28);
            int z = camp.center.getZ() + (int) Math.round(Math.sin(angle) * 28);
            BlockPos spot = surfaceSpot(level, x, z);
            if (spot == null) continue;
            NpcEntity newcomer = NpcLifeMod.NPC.create(level);
            if (newcomer == null) continue;
            newcomer.moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0, 0);
            newcomer.setHome(camp.center);
            newcomer.ensureIdentity();
            level.addFreshEntity(newcomer);
            return; // al massimo un arrivo per controllo, in tutto il mondo
        }
    }

    private static boolean placeIfAir(ServerLevel level, BlockPos pos, BlockState state) {
        if (!level.getBlockState(pos).isAir()) return false;
        return level.setBlock(pos, state, 3);
    }
}
