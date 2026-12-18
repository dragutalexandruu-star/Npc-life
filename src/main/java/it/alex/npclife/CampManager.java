package it.alex.npclife;

import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.BusinessRules;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.economy.NpcEconomyData;
import it.alex.npclife.economy.PriceCatalog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * Cuore della direzione "vita vera e leggera":
 * - Viaggiando, il player trova piccoli accampamenti APPENA cominciati
 *   (tenda, falò, 2-4 NPC): niente lavoro finto già fatto, la vita inizia da lì.
 * - I campi nascono solo in chunk già generati/caricati vicino al percorso del
 *   player: non generiamo/renderizziamo mondo lontano.
 * - AREA ATTIVA (regola di Alex): il terreno già generato è dove il player è
 *   già passato, salvato anche se non caricato. Il player può allontanarsi
 *   10.000 blocchi: gli NPC dell'ultimo campo scoperto vivono davvero in una
 *   piccola area attiva condivisa (~±12 blocchi dal centro, budget chunk
 *   globale), SENZA generare terreno nuovo (si forzano solo chunk di campi
 *   già scoperti, quindi già generati). Niente catch-up del tempo passato:
 *   fuori dall'area attiva e dai chunk caricati la vita è in pausa, come i
 *   villager vanilla.
 * - Arrivi di viandanti a piedi dal bordo del campo (migrazione leggera).
 */
public final class CampManager {
    private static final Map<UUID, BlockPos> LAST_ANCHOR = new HashMap<>();
    private static final String[] JOBS = {"costruttore", "mercante", "raccoglitore", "esploratore"};
    /** Riprova arrivi dopo la notte: mai una fase bloccata sul periodo. */
    private static final long ARRIVAL_NIGHT_RETRY_TICKS = 600;
    private static long tickCounter = 0;
    private static long nextArrivalGameTime = -1;
    private static String lastActiveAreaKey = null;

    private CampManager() {}

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(CampManager::onServerTick);
        // Ancora esplorazione: logout e cambio dimensione la azzerano, cosi'
        // rientro/teletrasporto non contano come "viaggio" per un nuovo campo.
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                LAST_ANCHOR.remove(handler.player.getUUID()));
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register(
                (player, origin, destination) -> LAST_ANCHOR.remove(player.getUUID()));
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            LAST_ANCHOR.clear();
            tickCounter = 0;
            nextArrivalGameTime = -1;
            lastActiveAreaKey = null;
        });
    }

    private static void onServerTick(MinecraftServer server) {
        tickCounter++;
        ServerLevel overworld = server.overworld();

        // Scoperta campi + area attiva: controllo leggero ogni 5 secondi.
        if (tickCounter % 100 == 0) {
            checkDiscovery(server, overworld);
            applyActiveAreas(server, overworld);
        }
        // Arrivi viandanti: scadenza con jitter, di notte riprova presto
        // (un periodo multiplo del giorno non deve bloccare la fase di notte).
        long gameTime = overworld.getGameTime();
        if (nextArrivalGameTime < 0) {
            nextArrivalGameTime = gameTime + arrivalInterval(overworld);
        } else if (gameTime >= nextArrivalGameTime) {
            if ((overworld.getDayTime() % 24000L) > 11000) {
                nextArrivalGameTime = gameTime + ARRIVAL_NIGHT_RETRY_TICKS;
            } else {
                maybeArrival(server, overworld);
                nextArrivalGameTime = gameTime + arrivalInterval(overworld);
            }
        }
        // Economia v2: pensiero raro, un controllo al minuto.
        if (tickCounter % 1200 == 0) {
            tickEconomy(server, overworld);
        }
        // Generazione campi durante esplorazione.
        if (tickCounter % Math.max(20, NpcLifeConfig.campCheckIntervalTicks) != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) {
                LAST_ANCHOR.remove(player.getUUID()); // dimensione: ancora azzerata
                continue;
            }
            if (!NpcLifeConfig.campSpawnEnabled) continue;
            BlockPos pos = player.blockPosition();
            BlockPos anchor = LAST_ANCHOR.get(player.getUUID());
            if (anchor == null) {
                LAST_ANCHOR.put(player.getUUID(), pos.immutable());
                continue;
            }
            double travelled = Math.sqrt(pos.distSqr(anchor));
            if (travelled > 1024) { // teletrasporto: non e' esplorazione
                LAST_ANCHOR.put(player.getUUID(), pos.immutable());
                continue;
            }
            if (travelled < NpcLifeConfig.campMinTravelBlocks) continue;
            LAST_ANCHOR.put(player.getUUID(), pos.immutable());
            if (overworld.random.nextDouble() > NpcLifeConfig.campSpawnChance) continue;
            trySpawnCampNear(overworld, player);
        }
    }

    /** Intervallo arrivi con jitter ±25%: la fase non resta mai la stessa. */
    private static long arrivalInterval(ServerLevel level) {
        long base = Math.max(1200, NpcLifeConfig.arrivalCheckTicks);
        return base * 3 / 4 + level.random.nextInt((int) Math.min(Integer.MAX_VALUE, base / 2 + 1));
    }

    /** Cerca un punto idoneo già generato/caricato e fonda un piccolo accampamento. */
    public static boolean trySpawnCampNear(ServerLevel level, ServerPlayer player) {
        if (level.dimension() != Level.OVERWORLD) return false; // campi solo overworld
        CampRegistry registry = CampRegistry.get(level);
        if (registry.camps().size() >= CampRegistry.MAX_REGISTERED_CAMPS) {
            NpcLifeMod.LOGGER.debug("NPC Life: tetto campi registrati ({}) raggiunto, "
                    + "niente nuove fondazioni", CampRegistry.MAX_REGISTERED_CAMPS);
            return false;
        }
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = level.random.nextDouble() * Math.PI * 2;
            int dist = NpcLifeConfig.campMinDistanceFromPlayer
                    + level.random.nextInt(Math.max(1,
                            NpcLifeConfig.campMaxDistanceFromPlayer - NpcLifeConfig.campMinDistanceFromPlayer));
            int x = player.blockPosition().getX() + (int) Math.round(Math.cos(angle) * dist);
            int z = player.blockPosition().getZ() + (int) Math.round(Math.sin(angle) * dist);
            BlockPos spot = surfaceSpot(level, x, z, null);
            if (spot == null) continue;
            if (registry.isTooCloseToExistingCamp(spot, NpcLifeConfig.campMinDistanceBetweenCamps)) continue;
            // Niente campi dentro/accanto a villaggi, NPC esistenti o altri player
            // (niente pop-in davanti a qualcuno).
            if (!level.getEntitiesOfClass(NpcEntity.class, new AABB(spot).inflate(40)).isEmpty()) continue;
            if (!level.getEntitiesOfClass(AbstractVillager.class, new AABB(spot).inflate(40)).isEmpty()) continue;
            boolean playerTooClose = false;
            for (ServerPlayer other : level.players()) {
                if (other.blockPosition().distSqr(spot) < 48.0 * 48.0) { playerTooClose = true; break; }
            }
            if (playerTooClose) continue;
            buildSmallCamp(level, spot);
            if (registry.addCamp(spot, level.getGameTime()) == null) return false; // tetto (race impossibile, difesa)
            spawnCampNpcs(level, spot);
            NpcLifeMod.LOGGER.info("NPC Life: nuovo accampamento a {} {} {}", spot.getX(), spot.getY(), spot.getZ());
            return true;
        }
        return false;
    }

    /**
     * Punto in superficie idoneo, solo se il chunk è già caricato (mondo già
     * generato). Rifiuta se nel raggio di 12 blocchi ci sono block entity o
     * blocchi artificiali (base del player, villaggio, struttura): il campo
     * nasce in natura, non dentro casa di qualcuno. Le colonne vicine a
     * {@code exemptCenter} (il campo stesso, per gli arrivi) sono esenti.
     * Scansiona solo chunk già caricati: mai caricare/generare terreno nuovo.
     */
    private static BlockPos surfaceSpot(ServerLevel level, int x, int z, BlockPos exemptCenter) {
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
        if (hasArtificialNear(level, pos, exemptCenter)) return null;
        return pos;
    }

    private static boolean hasArtificialNear(ServerLevel level, BlockPos center, BlockPos exemptCenter) {
        int radius = 12;
        int minCx = (center.getX() - radius) >> 4;
        int maxCx = (center.getX() + radius) >> 4;
        int minCz = (center.getZ() - radius) >> 4;
        int maxCz = (center.getZ() + radius) >> 4;
        boolean[][] chunkLoaded = new boolean[maxCx - minCx + 1][maxCz - minCz + 1];
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunkLoaded[cx - minCx][cz - minCz] = level.hasChunk(cx, cz);
            }
        }
        BlockPos.MutableBlockPos scan = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                int x = center.getX() + dx;
                int z = center.getZ() + dz;
                if (!chunkLoaded[(x >> 4) - minCx][(z >> 4) - minCz]) continue; // mai caricare chunk nuovi
                if (exemptCenter != null) {
                    long ex = x - exemptCenter.getX();
                    long ez = z - exemptCenter.getZ();
                    if (ex * ex + ez * ez <= 8L * 8L) continue; // strutture del campo stesso (tenda, negozi a ±5,±5)
                }
                for (int dy = -4; dy <= 6; dy++) {
                    scan.set(x, center.getY() + dy, z);
                    BlockState state = level.getBlockState(scan);
                    if (state.isAir()) continue;
                    if (state.hasBlockEntity()) return true;
                    if (isArtificial(state)) return true;
                }
            }
        }
        return false;
    }

    /** Blocchi che in superficie significano "qui vive/costruisce qualcuno". */
    private static boolean isArtificial(BlockState state) {
        if (state.is(BlockTags.PLANKS) || state.is(BlockTags.DOORS)
                || state.is(BlockTags.TRAPDOORS) || state.is(BlockTags.FENCE_GATES)
                || state.is(BlockTags.FENCES) || state.is(BlockTags.BEDS)
                || state.is(BlockTags.STAIRS) || state.is(BlockTags.SLABS)
                || state.is(BlockTags.WALLS) || state.is(BlockTags.WOOL)
                || state.is(BlockTags.BUTTONS) || state.is(BlockTags.PRESSURE_PLATES)
                || state.is(BlockTags.ALL_SIGNS) || state.is(BlockTags.RAILS)
                || state.is(BlockTags.CANDLES) || state.is(BlockTags.FLOWER_POTS)
                || state.is(BlockTags.BANNERS) || state.is(BlockTags.SHULKER_BOXES)
                || state.is(BlockTags.CAMPFIRES) || state.is(BlockTags.ANVIL)
                || state.is(BlockTags.CAULDRONS)) {
            return true;
        }
        return state.is(Blocks.GLASS) || state.is(Blocks.GLASS_PANE)
                || state.is(Blocks.TINTED_GLASS) || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.MOSSY_COBBLESTONE) || state.is(Blocks.STONE_BRICKS)
                || state.is(Blocks.MOSSY_STONE_BRICKS) || state.is(Blocks.CRACKED_STONE_BRICKS)
                || state.is(Blocks.CHISELED_STONE_BRICKS) || state.is(Blocks.BRICKS)
                || state.is(Blocks.DIRT_PATH) || state.is(Blocks.FARMLAND)
                || state.is(Blocks.HAY_BLOCK) || state.is(Blocks.CRAFTING_TABLE)
                || state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH)
                || state.is(Blocks.LANTERN) || state.is(Blocks.SOUL_LANTERN)
                || state.is(Blocks.SOUL_TORCH) || state.is(Blocks.SOUL_WALL_TORCH)
                || state.is(Blocks.BOOKSHELF) || state.is(Blocks.COMPOSTER)
                || state.is(Blocks.BELL) || state.is(Blocks.GRINDSTONE)
                || state.is(Blocks.SMITHING_TABLE) || state.is(Blocks.STONECUTTER)
                || state.is(Blocks.LOOM) || state.is(Blocks.CARTOGRAPHY_TABLE)
                || state.is(Blocks.FLETCHING_TABLE) || state.is(Blocks.BEACON)
                || state.is(Blocks.NETHER_BRICKS) || state.is(Blocks.SMOOTH_STONE);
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
        List<NpcEntity> spawned = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            NpcEntity npc = NpcLifeMod.NPC.create(level);
            if (npc == null) continue;
            double angle = (Math.PI * 2 / Math.max(1, count)) * i;
            npc.moveTo(center.getX() + 0.5 + Math.cos(angle) * 2.5, center.getY(),
                    center.getZ() + 0.5 + Math.sin(angle) * 2.5, level.random.nextFloat() * 360f, 0);
            npc.setHome(center);
            npc.setJob(JOBS[i % JOBS.length]);
            npc.ensureIdentity();
            level.addFreshEntity(npc);
            spawned.add(npc);
        }
        // Fondatori: hanno viaggiato insieme, si conoscono gia' (design §3/§4).
        for (int i = 0; i < spawned.size(); i++) {
            for (int j = i + 1; j < spawned.size(); j++) {
                spawned.get(i).affinityData().add(spawned.get(j).getUUID(), 30f);
                spawned.get(j).affinityData().add(spawned.get(i).getUUID(), 30f);
            }
        }
    }

    private static void checkDiscovery(MinecraftServer server, ServerLevel level) {
        CampRegistry registry = CampRegistry.get(level);
        long gameTime = level.getGameTime();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            CampRegistry.Camp camp = registry.campNear(player.blockPosition(), 40);
            if (camp == null) continue;
            // In grotta sotto il campo non lo hai "scoperto": serve vicinanza vera.
            if (Math.abs(player.blockPosition().getY() - camp.center.getY()) > 32) continue;
            boolean firstDiscovery = !camp.discovered;
            // Aggiorna l'ultimo passaggio (area attiva segue l'ultimo campo),
            // con throttle per non sporcare il salvataggio ogni 5 secondi.
            if (firstDiscovery || gameTime - camp.lastDiscoveredGameTime >= 1200) {
                registry.markDiscovered(camp, gameTime);
            }
            if (firstDiscovery) {
                player.sendSystemMessage(Component.literal(
                        "Hai scoperto un piccolo accampamento: qualcuno ha appena iniziato a vivere qui."));
            }
        }
    }

    /**
     * Area attiva: seleziona gli ultimi campi scoperti (max config, budget
     * chunk globale) e forza solo i chunk che coprono centro±raggio. Campi
     * scoperti = terreno già generato dal passaggio del player: forzare quei
     * chunk li ricarica dal disco, non genera terreno nuovo, anche a 10.000
     * blocchi di distanza.
     *
     * Proprietà: forziamo/rilasciamo solo i chunk nostri (ownedForcedChunks
     * persistiti). Un chunk già forzato dal player (/forceload) non viene
     * rivendicato né mai spento da noi. Diff a ogni controllo: chunk nostri
     * non più desiderati vengono rilasciati, desiderati spenti a mano vengono
     * ri-forzati.
     */
    private static void applyActiveAreas(MinecraftServer server, ServerLevel level) {
        CampRegistry registry = CampRegistry.get(level);
        boolean playersOnline = !server.getPlayerList().getPlayers().isEmpty();
        boolean enabled = NpcLifeConfig.activeAreaEnabled
                && NpcLifeConfig.activeAreaMaxCamps > 0
                && NpcLifeConfig.activeAreaMaxChunks > 0
                && (!NpcLifeConfig.activeAreaOnlyWithPlayers || playersOnline);

        List<CampRegistry.Camp> selected = new ArrayList<>();
        Set<Long> desired = new LinkedHashSet<>();
        if (enabled) {
            List<CampRegistry.Camp> candidates = new ArrayList<>();
            for (CampRegistry.Camp camp : registry.camps()) {
                if (camp.discovered) candidates.add(camp); // solo già generati/scoperti
            }
            // Ultimo campo scoperto/visitato per primo.
            candidates.sort(Comparator
                    .comparingLong((CampRegistry.Camp camp) -> camp.lastDiscoveredGameTime).reversed()
                    .thenComparing(Comparator.comparingLong(
                            (CampRegistry.Camp camp) -> camp.createdGameTime).reversed())
                    .thenComparingInt(camp -> camp.center.getX())
                    .thenComparingInt(camp -> camp.center.getZ()));
            for (CampRegistry.Camp camp : candidates) {
                if (selected.size() >= NpcLifeConfig.activeAreaMaxCamps) break;
                Set<Long> coverage = coverageChunks(camp.center, NpcLifeConfig.activeAreaRadiusBlocks);
                // Budget globale: un campo entra solo intero (niente area a metà
                // che congela gli NPC sul bordo); se non ci sta, si prova il prossimo.
                if (desired.size() + coverage.size() > NpcLifeConfig.activeAreaMaxChunks) continue;
                selected.add(camp);
                desired.addAll(coverage);
            }
        }

        Set<Long> owned = registry.ownedForcedChunks();
        var actuallyForced = level.getForceLoadedChunks();
        // Rilascia i nostri chunk non più desiderati (mai quelli del player:
        // non sono in owned, quindi non li tocchiamo).
        for (long packed : owned) {
            if (!desired.contains(packed)) {
                level.setChunkForced(ChunkPos.getX(packed), ChunkPos.getZ(packed), false);
                registry.removeOwnedForcedChunk(packed);
            }
        }
        // Forza i desiderati: se già forzato e non nostro è del player/altro,
        // lo lasciamo suo; se nostro ma spento a mano, lo ri-forziamo.
        for (long packed : desired) {
            if (owned.contains(packed)) {
                if (!actuallyForced.contains(packed)) {
                    level.setChunkForced(ChunkPos.getX(packed), ChunkPos.getZ(packed), true);
                }
            } else if (!actuallyForced.contains(packed)) {
                level.setChunkForced(ChunkPos.getX(packed), ChunkPos.getZ(packed), true);
                registry.addOwnedForcedChunk(packed);
            }
        }
        for (CampRegistry.Camp camp : registry.camps()) {
            registry.markForced(camp, selected.contains(camp));
        }

        String key = selected.stream().map(camp -> camp.center.toShortString()).toList()
                + "|" + desired.size() + "|" + registry.ownedForcedChunks().size();
        if (!key.equals(lastActiveAreaKey)) {
            lastActiveAreaKey = key;
            if (selected.isEmpty()) {
                NpcLifeMod.LOGGER.info("NPC Life: area attiva spenta (enabled={}, player online={}, "
                                + "chunk nostri rilasciati, restano {} forzati da noi)",
                        NpcLifeConfig.activeAreaEnabled, playersOnline,
                        registry.ownedForcedChunks().size());
            } else {
                NpcLifeMod.LOGGER.info("NPC Life: area attiva su {} campo/i {} raggio ±{} blocchi, "
                                + "chunk desiderati {}, forzati da noi {}/{} budget",
                        selected.size(),
                        selected.stream().map(camp -> camp.center.toShortString()).toList(),
                        NpcLifeConfig.activeAreaRadiusBlocks, desired.size(),
                        registry.ownedForcedChunks().size(), NpcLifeConfig.activeAreaMaxChunks);
            }
        }
    }

    /** Chunk che coprono il quadrato centro±raggio (area attiva condivisa del campo). */
    private static Set<Long> coverageChunks(BlockPos center, int radiusBlocks) {
        int minCx = Math.floorDiv(center.getX() - radiusBlocks, 16);
        int maxCx = Math.floorDiv(center.getX() + radiusBlocks, 16);
        int minCz = Math.floorDiv(center.getZ() - radiusBlocks, 16);
        int maxCz = Math.floorDiv(center.getZ() + radiusBlocks, 16);
        Set<Long> chunks = new LinkedHashSet<>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks.add(ChunkPos.asLong(cx, cz));
            }
        }
        return chunks;
    }

    /**
     * Arrivo leggero: ogni tanto un viandante compare al bordo di un campo
     * scoperto e carico e ci cammina dentro (niente teleport nel mezzo,
     * niente simulazione del viaggio lontano). Campo vuoto = ripopolabile:
     * un viandante può rifondare la vita dove non è rimasto nessuno.
     * Distanza di spawn: 13 blocchi (dentro l'area attiva) se nessun player
     * è vicino, 28 se un player è vicino (niente pop-in in vista).
     */
    private static void maybeArrival(MinecraftServer server, ServerLevel level) {
        long dayTime = level.getDayTime() % 24000L;
        if (dayTime > 11000) return; // solo di giorno (lo scheduler riprova presto)
        CampRegistry registry = CampRegistry.get(level);
        List<CampRegistry.Camp> camps = new ArrayList<>(registry.camps());
        camps.sort(Comparator.comparingLong(
                (CampRegistry.Camp camp) -> camp.lastDiscoveredGameTime).reversed());
        for (CampRegistry.Camp camp : camps) {
            if (!camp.discovered) continue;
            if (!level.hasChunkAt(camp.center)) continue;
            if (level.random.nextDouble() > NpcLifeConfig.arrivalChance) continue;
            long population = level.getEntitiesOfClass(NpcEntity.class,
                    new AABB(camp.center).inflate(48)).size();
            if (population >= NpcLifeConfig.maxNpcsPerCamp) continue; // vuoto (0) ok: ripopolabile

            boolean playerNear = false;
            for (ServerPlayer player : level.players()) {
                if (player.blockPosition().distSqr(camp.center) <= 64.0 * 64.0) {
                    playerNear = true;
                    break;
                }
            }
            int spawnDistance = playerNear ? 28 : 13;
            BlockPos spot = null;
            for (int attempt = 0; attempt < 8 && spot == null; attempt++) {
                double angle = level.random.nextDouble() * Math.PI * 2;
                int x = camp.center.getX() + (int) Math.round(Math.cos(angle) * spawnDistance);
                int z = camp.center.getZ() + (int) Math.round(Math.sin(angle) * spawnDistance);
                BlockPos candidate = surfaceSpot(level, x, z, camp.center);
                if (candidate == null) continue;
                // Con player vicino, mai comparire a meno di 32 blocchi da lui.
                boolean tooCloseToPlayer = false;
                for (ServerPlayer player : level.players()) {
                    if (player.blockPosition().distSqr(candidate) < 32.0 * 32.0) {
                        tooCloseToPlayer = true;
                        break;
                    }
                }
                if (!tooCloseToPlayer) spot = candidate;
            }
            if (spot == null) continue;
            NpcEntity newcomer = NpcLifeMod.NPC.create(level);
            if (newcomer == null) continue;
            newcomer.moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0, 0);
            newcomer.setHome(camp.center);
            newcomer.setJob(JOBS[level.random.nextInt(JOBS.length)]); // mestiere casuale
            newcomer.ensureIdentity();
            level.addFreshEntity(newcomer);
            // Il viandante si presenta: prima conoscenza coi residenti.
            for (NpcEntity resident : level.getEntitiesOfClass(NpcEntity.class,
                    new AABB(camp.center).inflate(48))) {
                if (resident == newcomer) continue;
                newcomer.affinityData().add(resident.getUUID(), 10f);
                resident.affinityData().add(newcomer.getUUID(), 10f);
            }
            NpcLifeMod.LOGGER.info("NPC Life: viandante {} ({}) arrivato al campo {} (popolazione prima: {})",
                    newcomer.getDisplayName().getString(), newcomer.getJob(),
                    camp.center.toShortString(), population);
            return; // al massimo un arrivo per controllo, in tutto il mondo
        }
    }

    /**
     * Economia v2 a bassa frequenza (design_economia §11): solo campi scoperti
     * e chunk caricati, una scansione NPC per campo, al massimo una fondazione,
     * un'assunzione e un rifornimento per impresa a controllo. Prezzi e salari
     * sono idempotenti per giorno di gioco e senza catch-up.
     * Campo vuoto/morto: le imprese tickano comunque (giorni in rosso, chiusura
     * e pulizia record) anche senza NPC presenti, finché il chunk è caricato.
     */
    private static void tickEconomy(MinecraftServer server, ServerLevel level) {
        EconomyConfig cfg = NpcLifeConfig.economyConfig();
        if (!cfg.economyEnabled) return;
        CampRegistry registry = CampRegistry.get(level);
        long day = level.getDayTime() / 24000L;
        boolean daytime = (level.getDayTime() % 24000L) < 11000;

        int pruned = registry.pruneClosedEmptyBusinesses();
        if (pruned > 0) {
            NpcLifeMod.LOGGER.info("NPC Life: pulite {} imprese chiuse vuote dal registro", pruned);
        }

        for (CampRegistry.Camp camp : registry.camps()) {
            if (!camp.discovered || !level.hasChunkAt(camp.center)) continue;
            List<NpcEntity> npcs = level.getEntitiesOfClass(NpcEntity.class,
                    new AABB(camp.center).inflate(48));
            // Niente skip su campo vuoto: le imprese devono poter chiudere/pulirsi.

            Map<UUID, NpcEconomyData> dataById = new HashMap<>();
            Map<UUID, NpcEntity> npcById = new HashMap<>();
            for (NpcEntity npc : npcs) {
                npc.ensureEconomyIdentity();
                NpcEconomyData data = npc.getEconomyData();
                // Pulizia riferimenti stantii: impresa chiusa/rimossa mentre
                // l'NPC era lontano non deve bloccarlo per sempre.
                if (data.ownedBusinessId != null) {
                    BusinessData owned = registry.businessById(data.ownedBusinessId);
                    if (owned == null || !owned.isOpen()) data.ownedBusinessId = null;
                }
                if (data.employerBusinessId != null) {
                    BusinessData employer = registry.businessById(data.employerBusinessId);
                    if (employer == null || !employer.isOpen()
                            || !employer.isEmployee(npc.getUUID())) {
                        data.clearEmployment();
                    }
                }
                dataById.put(npc.getUUID(), data);
                npcById.put(npc.getUUID(), npc);
            }

            List<BusinessData> campBusinesses = new ArrayList<>();
            for (BusinessData b : registry.businesses()) {
                if (b.isOpen() && camp.center.equals(b.campCenter)) campBusinesses.add(b);
            }

            for (BusinessData b : campBusinesses) {
                EconomyService.dailyUpdate(b, day, cfg);
                for (UUID quitId : EconomyService.payDailySalaries(b, dataById, day, cfg)) {
                    NpcEntity quit = npcById.get(quitId);
                    if (quit != null) {
                        announceNear(server, camp.center, "<" + quit.getDisplayName().getString()
                                + "> Non mi pagano da giorni: lascio il lavoro da " + b.brandName + ".");
                    }
                }
                if (!npcs.isEmpty() && EconomyService.upgradeToShop(b, cfg)) {
                    announceNear(server, camp.center,
                            b.brandName + " è diventata un vero negozio!");
                }
                if (BusinessRules.shouldClose(b, cfg)) {
                    NpcEntity owner = npcById.get(b.ownerId);
                    List<UUID> exEmployees = EconomyService.closeBusiness(
                            b, dataById.get(b.ownerId), cfg);
                    for (UUID exId : exEmployees) {
                        NpcEconomyData exData = dataById.get(exId);
                        if (exData != null) exData.clearEmployment();
                    }
                    if (owner != null) {
                        for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
                            int left = b.stock.count(offer.item);
                            if (left > 0) EconomyService.dropStockAt(owner, b, offer.item, left);
                        }
                    } else {
                        // Proprietario assente/morto o campo vuoto: le merci
                        // restano nel mondo davanti alla bancarella, non spariscono.
                        dropStockAtShop(level, b);
                    }
                    announceNear(server, camp.center, b.brandName + " ha chiuso: affari andati male.");
                    continue;
                }
                if (!daytime || npcs.isEmpty()) continue;

                // Assunzione: fino al massimo dipendenti da config, uno a controllo.
                if (b.stage == BusinessData.Stage.SHOP
                        && b.employees.size() < cfg.maxEmployeesPerShop) {
                    for (NpcEntity candidate : npcs) {
                        if (candidate.familyData().stage().isMinor()) continue; // minori: niente lavoro
                        if (candidate.getUUID().equals(b.ownerId)) continue;
                        // Un fornitore dell'impresa non diventa suo dipendente.
                        if (b.supplierFor(candidate.getUUID()) != null) continue;
                        if (b.supplier != null && candidate.getUUID().equals(b.supplier.npcId)) continue;
                        if (EconomyService.hire(b, candidate.getUUID(), candidate.getEconomyData(),
                                BusinessData.Role.CLERK, cfg.baseDailySalary, day, cfg)) {
                            announceNear(server, camp.center, "<"
                                    + candidate.getDisplayName().getString() + "> Da oggi lavoro da "
                                    + b.brandName + "!");
                            break;
                        }
                    }
                }

                // Fornitore locale: prima merce sotto metà scorta ideale che un
                // produttore del campo ha davvero in inventario.
                restockOnce(b, npcs, day, cfg);
            }

            if (daytime && !npcs.isEmpty()) {
                foundStallOnce(server, level, registry, camp, npcs, day, cfg);
            }
            if (!campBusinesses.isEmpty()) registry.businessChanged();
        }

        pruned = registry.pruneClosedEmptyBusinesses();
        if (pruned > 0) {
            NpcLifeMod.LOGGER.info("NPC Life: pulite {} imprese chiuse vuote dal registro", pruned);
        }
    }

    /** Svuota le scorte a terra alla bancarella (chunk già caricato, campo attivo/presente). */
    private static void dropStockAtShop(ServerLevel level, BusinessData b) {
        if (b.shopPos == null || !level.hasChunkAt(b.shopPos)) return;
        for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
            int left = b.stock.count(offer.item);
            if (left > 0 && b.stock.take(offer.item, left)) {
                level.addFreshEntity(new ItemEntity(level,
                        b.shopPos.getX() + 0.5, b.shopPos.getY() + 0.5, b.shopPos.getZ() + 0.5,
                        new ItemStack(offer.item, left)));
            }
        }
    }

    private static void restockOnce(BusinessData b, List<NpcEntity> npcs, long day, EconomyConfig cfg) {
        for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
            if (b.stock.count(offer.item) >= offer.idealStock / 2) continue;
            int bundles = Math.min(cfg.supplierDeliveryBundles,
                    Math.max(1, (offer.idealStock - b.stock.count(offer.item)) / offer.bundleSize));
            for (NpcEntity supplier : npcs) {
                if (supplier.familyData().stage().isMinor()) continue; // minori: niente commercio
                if (supplier.getUUID().equals(b.ownerId)) continue; // niente auto-fornitura
                if (b.isEmployee(supplier.getUUID())) continue; // dipendenti non sono fornitori
                if (supplier.countItem(offer.item) < offer.bundleSize) continue;
                if (EconomyService.restockFromSupplierNpc(b, supplier, supplier.getEconomyData(),
                        offer, bundles, day, cfg)) {
                    return;
                }
            }
        }
    }

    private static void foundStallOnce(MinecraftServer server, ServerLevel level,
                                       CampRegistry registry, CampRegistry.Camp camp,
                                       List<NpcEntity> npcs, long day, EconomyConfig cfg) {
        int inCamp = EconomyService.countOpenInCamp(registry.businesses(), camp.center);
        if (inCamp >= cfg.maxBusinessesPerCamp) return;
        int[][] offsets = {{5, 5}, {-5, 5}, {5, -5}, {-5, -5}};
        for (NpcEntity founder : npcs) {
            if (founder.familyData().stage().isMinor()) continue; // minori: niente impresa
            NpcEconomyData data = founder.getEconomyData();
            if (data.ownedBusinessId != null || data.isEmployed()) continue;
            // Wallet bootstrap: tratto+dotazione una tantum (startingWallet,
            // default 8 = capitale bancarella) prima del gate di fondazione.
            founder.ensureEconomyIdentity();
            if (!BusinessRules.canFoundStall(data.entrepreneurTrait, data.walletEmeralds, inCamp, cfg)) {
                continue;
            }
            BusinessData.Sector sector = PriceCatalog.sectorForJob(founder.getJob());
            // Gate seme >= 1: basta un item vendibile del settore per partire
            // (preferendo la merce primaria), non un pacco intero.
            PriceCatalog.Offer seedOffer = null;
            PriceCatalog.Offer primary = PriceCatalog.primaryOffer(sector);
            if (founder.countItem(primary.item) >= 1) {
                seedOffer = primary;
            } else {
                for (PriceCatalog.Offer offer : PriceCatalog.offersFor(sector)) {
                    if (offer.sellable && founder.countItem(offer.item) >= 1) {
                        seedOffer = offer;
                        break;
                    }
                }
            }
            if (seedOffer == null) continue;

            BlockPos shopPos = null;
            for (int[] offset : offsets) {
                int x = camp.center.getX() + offset[0];
                int z = camp.center.getZ() + offset[1];
                if (!level.hasChunkAt(new BlockPos(x, 0, z))) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                BlockPos pos = new BlockPos(x, y, z);
                if (level.getBlockState(pos).isAir()
                        && level.getBlockState(pos.below()).isSolidRender(level, pos.below())) {
                    shopPos = pos;
                    break;
                }
            }
            if (shopPos == null) continue;

            BusinessData business = EconomyService.foundStall(founder.getUUID(), data,
                    PriceCatalog.brandName(founder.getDisplayName().getString(), sector),
                    sector, camp.center, shopPos, inCamp, day, cfg);
            if (business == null) continue;
            // Marcatore fisico: cassa (visiva; le scorte vere stanno in
            // ShopInventory, unica fonte di verità) + palo con lanterna.
            placeIfAir(level, shopPos, Blocks.CHEST.defaultBlockState());
            placeIfAir(level, shopPos.offset(1, 0, 0), Blocks.OAK_FENCE.defaultBlockState());
            placeIfAir(level, shopPos.offset(1, 1, 0), Blocks.LANTERN.defaultBlockState());
            int seed = Math.min(founder.countItem(seedOffer.item), seedOffer.bundleSize * 4);
            if (seed < 1 || !EconomyService.depositFromNpc(founder, business, seedOffer.item, seed, cfg)) {
                NpcLifeMod.LOGGER.warn("NPC Life: fondazione {} senza seme depositato (seed={})",
                        business.brandName, seed);
            }
            registry.addBusiness(business);
            announceNear(server, camp.center, "<" + founder.getDisplayName().getString()
                    + "> Mo faccio business: apro " + business.brandName + "!");
            return; // una fondazione per campo a controllo
        }
    }

    /** Annunci solo ai player in overworld vicino al campo (mai in altre dimensioni). */
    private static void announceNear(MinecraftServer server, BlockPos pos, String message) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            if (player.blockPosition().distSqr(pos) <= 64.0 * 64.0) {
                player.sendSystemMessage(Component.literal(message));
            }
        }
    }

    private static boolean placeIfAir(ServerLevel level, BlockPos pos, BlockState state) {
        if (!level.getBlockState(pos).isAir()) return false;
        return level.setBlock(pos, state, 3);
    }
}
