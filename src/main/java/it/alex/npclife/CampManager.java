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
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BiomeTags;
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
 * - PRE-GENERAZIONE (idea Alex, vedi PREGEN.md): all'avvio del mondo, in
 *   background e un chunk alla volta, nascono campi gia' spawnati sparsi in
 *   un anello intorno allo spawn (default 12, max 30), generando subito
 *   ~3x3 chunk ciascuno: caricamento iniziale piu' lento, dopo meno fatica.
 *   Prima della scoperta vivono MOLTO lentamente: area attiva a rotazione
 *   round-robin (UN campo pre-generato alla volta, mai tutti insieme) +
 *   ritmo NPC scalato (preDiscoverySpeedFactor) + tetti bassi. Alla
 *   scoperta: ritmo e area attiva normali (ultimo campo scoperto).
 */
public final class CampManager {
    private static final Map<UUID, BlockPos> LAST_ANCHOR = new HashMap<>();
    private static final String[] JOBS = {"costruttore", "mercante", "raccoglitore", "esploratore"};
    /** Riprova arrivi dopo la notte: mai una fase bloccata sul periodo. */
    private static final long ARRIVAL_NIGHT_RETRY_TICKS = 600;
    private static long tickCounter = 0;
    private static long nextArrivalGameTime = -1;
    private static String lastActiveAreaKey = null;
    private static String lastPregenActiveKey = null;

    // --- Stato pre-generazione (transiente: il progresso vero e' nel registro) ---
    /** Ticket nostro per tenere/generare i chunk del candidato in corso.
     *  Raggio 0 = solo quel chunk a livello pieno (33), niente ticking:
     *  la generazione resta progressiva, un chunk alla volta. Senza timeout:
     *  lo rimuoviamo noi a candidato finito/abbandonato. */
    private static final TicketType<ChunkPos> PREGEN_TICKET =
            TicketType.create("npclife_pregen", java.util.Comparator.comparingLong(ChunkPos::toLong));
    /** Tetto tentativi candidato per campo da fondare (oltre: si rinuncia,
     *  persistito nel registro: niente generazione infinita in oceano). */
    private static final int PREGEN_MAX_ATTEMPTS_PER_CAMP = 12;
    /** Timeout generazione singolo chunk: oltre, candidato abbandonato. */
    private static final long PREGEN_CHUNK_TIMEOUT_TICKS = 1200; // 60s
    private static PregenCandidate pregenCandidate = null;
    private static long pregenNextChunkTick = 0;
    private static boolean pregenEstimateLogged = false;
    private static boolean pregenDoneLogged = false;

    /** Candidato campo pre-generato in costruzione (uno alla volta). */
    private static final class PregenCandidate {
        final int slot;                 // indice campo da fondare (settore angolare)
        final int centerX;
        final int centerZ;
        final List<ChunkPos> chunks;    // chunk da generare, centro per primo
        final List<ChunkPos> heldTickets = new ArrayList<>();
        int nextChunkIndex = 0;
        ChunkPos pendingChunk = null;   // chunk richiesto, in generazione
        long pendingSinceTick = 0;
        boolean centerChecked = false;  // controllo terreno sul chunk centrale fatto

        PregenCandidate(int slot, int centerX, int centerZ, List<ChunkPos> chunks) {
            this.slot = slot;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.chunks = chunks;
        }
    }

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
            lastPregenActiveKey = null;
            // I ticket pregen sono transienti (muoiono col server): lo stato
            // candidato riparte pulito, progresso/tentativi sono nel registro.
            pregenCandidate = null;
            pregenNextChunkTick = 0;
            pregenEstimateLogged = false;
            pregenDoneLogged = false;
        });
    }

    private static void onServerTick(MinecraftServer server) {
        tickCounter++;
        ServerLevel overworld = server.overworld();

        // Pre-generazione progressiva: polling leggero ogni tick (un solo
        // chunk in volo), nuove richieste paced da config. Solo overworld.
        tickPregen(server, overworld);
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
            spawnCampNpcs(level, spot, false);
            NpcLifeMod.LOGGER.info("NPC Life: nuovo accampamento a {} {} {}", spot.getX(), spot.getY(), spot.getZ());
            return true;
        }
        return false;
    }

    // ================= Pre-generazione accampamenti =================

    /**
     * Generazione progressiva in background: un candidato alla volta, un
     * chunk alla volta (ticket raggio 0, generazione asincrona vanilla sui
     * worker thread), pacing da config. Mai blocco del server thread, mai
     * oltre pregenMaxRadius, solo overworld, solo con player online.
     * Il terreno generato si salva da solo allo scarico dei chunk (ticket
     * rimossi a candidato finito) e non viene mai rigenerato: al riavvio
     * il registro sa quanti campi esistono e quanti tentativi sono stati
     * spesi. Vedi PREGEN.md per costi/benefici onesti.
     */
    private static void tickPregen(MinecraftServer server, ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        int target = NpcLifeConfig.pregenCamps;
        if (target <= 0) {
            if (pregenCandidate != null) abortPregenCandidate(level, "pregenCamps=0 in config");
            return;
        }
        CampRegistry registry = CampRegistry.get(level);
        int existing = registry.pregeneratedCount();
        if (existing >= target) {
            if (pregenCandidate != null) abortPregenCandidate(level, "target raggiunto");
            if (!pregenDoneLogged && pregenEstimateLogged) {
                pregenDoneLogged = true;
                NpcLifeMod.LOGGER.info("NPC Life pregen: completata, {} campi pre-generati "
                        + "intorno allo spawn ({} tentativi candidato). Vivono lentamente "
                        + "a rotazione finche' non li scopri.", existing, registry.pregenAttempts());
            }
            return;
        }
        if (registry.pregenExhaustedForTarget() >= target) return; // gia' rinunciato per questo target
        if (server.getPlayerList().getPlayers().isEmpty()) {
            // A server vuoto non si genera nulla e non si tengono chunk caricati.
            if (pregenCandidate != null) abortPregenCandidate(level, "nessun player online");
            return;
        }
        if (!pregenEstimateLogged) {
            pregenEstimateLogged = true;
            int remaining = target - existing;
            int chunks = remaining * NpcLifeConfig.pregenChunksPerCamp;
            long pacingSeconds = (long) chunks * NpcLifeConfig.pregenChunkIntervalTicks / 20L;
            // Stima disco onesta: chunk pieno overworld compresso ~10-25 KB,
            // piu' chunk di dipendenza a status parziale intorno a ogni campo.
            NpcLifeMod.LOGGER.info("NPC Life pregen: {} campi da pre-generare intorno allo spawn "
                            + "(anello {}-{} blocchi, {} chunk pieni/campo = {} chunk, uno ogni {} tick: "
                            + "almeno ~{}s di pacing, in pratica alcuni minuti). Disco stimato ~{}-{} MB "
                            + "piu' dipendenze. pregenCamps=0 per spegnere.",
                    remaining, NpcLifeConfig.pregenMinDistanceFromSpawn, NpcLifeConfig.pregenMaxRadius,
                    NpcLifeConfig.pregenChunksPerCamp, chunks, NpcLifeConfig.pregenChunkIntervalTicks,
                    pacingSeconds,
                    String.format(java.util.Locale.ROOT, "%.1f", chunks * 10.0 / 1024.0),
                    String.format(java.util.Locale.ROOT, "%.1f", chunks * 25.0 / 1024.0));
        }
        if (pregenCandidate == null) {
            if (tickCounter < pregenNextChunkTick) return; // cooldown tra candidati
            if (registry.camps().size() >= CampRegistry.MAX_REGISTERED_CAMPS) {
                registry.markPregenExhausted(target);
                NpcLifeMod.LOGGER.warn("NPC Life pregen: registro campi pieno ({}), "
                        + "pre-generazione fermata a {}/{} campi",
                        CampRegistry.MAX_REGISTERED_CAMPS, existing, target);
                return;
            }
            int maxAttempts = target * PREGEN_MAX_ATTEMPTS_PER_CAMP;
            if (registry.pregenAttempts() >= maxAttempts) {
                registry.markPregenExhausted(target);
                NpcLifeMod.LOGGER.warn("NPC Life pregen: {} tentativi candidato esauriti "
                                + "(terreno/biomi non idonei nell'anello {}-{}?), fermata a {}/{} campi. "
                                + "Alza pregenCamps in config per riprovare.",
                        maxAttempts, NpcLifeConfig.pregenMinDistanceFromSpawn,
                        NpcLifeConfig.pregenMaxRadius, existing, target);
                return;
            }
            PregenCandidate candidate = pickPregenCandidate(level, registry, existing, target);
            registry.recordPregenAttempt(); // anche se nessun punto idoneo: budget finito
            if (candidate == null) {
                pregenNextChunkTick = tickCounter + 1200; // riprova tra un minuto, senza generare
                NpcLifeMod.LOGGER.debug("NPC Life pregen: nessun punto candidato idoneo "
                        + "(bioma/distanza/bordo), riprovo tra 60s");
                return;
            }
            pregenCandidate = candidate;
            NpcLifeMod.LOGGER.info("NPC Life pregen: candidato campo {}/{} a {} {} "
                            + "(genero {} chunk, uno alla volta)",
                    existing + 1, target, candidate.centerX, candidate.centerZ, candidate.chunks.size());
        }
        PregenCandidate candidate = pregenCandidate;
        if (candidate.pendingChunk != null) {
            ChunkPos pending = candidate.pendingChunk;
            if (level.hasChunk(pending.x, pending.z)) {
                candidate.pendingChunk = null;
                candidate.nextChunkIndex++;
                pregenNextChunkTick = tickCounter + NpcLifeConfig.pregenChunkIntervalTicks;
                if (!candidate.centerChecked) {
                    candidate.centerChecked = true;
                    // Controllo precoce sul solo chunk centrale: oceano/montagna/
                    // struttura = si abbandona avendo generato 1 chunk, non 9.
                    if (surfaceSpot(level, candidate.centerX, candidate.centerZ, null, false) == null) {
                        abortPregenCandidate(level, "terreno centrale non idoneo");
                        return;
                    }
                }
                if (candidate.nextChunkIndex >= candidate.chunks.size()) {
                    finishPregenCandidate(level, registry, candidate);
                }
            } else if (tickCounter - candidate.pendingSinceTick > PREGEN_CHUNK_TIMEOUT_TICKS) {
                abortPregenCandidate(level, "timeout generazione chunk " + pending);
            }
            return;
        }
        if (candidate.nextChunkIndex >= candidate.chunks.size()) {
            finishPregenCandidate(level, registry, candidate);
            return;
        }
        if (tickCounter < pregenNextChunkTick) return; // pacing: un chunk ogni X tick
        ChunkPos next = candidate.chunks.get(candidate.nextChunkIndex);
        if (!level.getWorldBorder().isWithinBounds(next)) {
            abortPregenCandidate(level, "chunk fuori dal bordo del mondo");
            return;
        }
        // Ticket raggio 0: quel chunk a status pieno, generazione asincrona.
        // Lo teniamo finche' il candidato e' finito, poi lo rilasciamo:
        // il chunk si scarica e si salva su disco una volta sola.
        level.getChunkSource().addRegionTicket(PREGEN_TICKET, next, 0, next);
        candidate.heldTickets.add(next);
        candidate.pendingChunk = next;
        candidate.pendingSinceTick = tickCounter;
    }

    /**
     * Sceglie un punto candidato nell'anello intorno allo spawn SENZA
     * generare nulla: settore angolare per slot (campi sparsi, non a grappolo),
     * raggio uniforme, distanza minima dagli altri campi, bioma
     * pre-filtrato via noise (niente oceano/fiume/spiaggia), bordo mondo,
     * nessun player vicino. Il centro e' allineato all'interno del chunk
     * centrale cosi' il controllo terreno precoce resta in quel chunk.
     * Margine 64 blocchi dal raggio massimo: anche i chunk di dipendenza
     * generati da vanilla intorno ai nostri restano dentro pregenMaxRadius.
     */
    private static PregenCandidate pickPregenCandidate(ServerLevel level, CampRegistry registry,
                                                       int slot, int target) {
        BlockPos spawn = level.getSharedSpawnPos();
        int minDist = NpcLifeConfig.pregenMinDistanceFromSpawn;
        int maxDist = NpcLifeConfig.pregenMaxRadius - 64;
        if (maxDist <= minDist) return null;
        int[][] offsets = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                {1, 1}, {1, -1}, {-1, 1}, {-1, -1}, {2, 0}};
        for (int sample = 0; sample < 64; sample++) {
            // Prima meta' campioni nel settore dello slot (campi sparsi in
            // cerchio), seconda meta' liberi nell'anello: un settore tutto
            // oceano non deve bloccare la fondazione (distanza minima tra
            // campi resta comunque rispettata).
            double sectorFrac = (sample * 0.6180339887 + level.random.nextDouble() * 0.25) % 1.0;
            double angle = sample < 32
                    ? Math.PI * 2 * (slot + sectorFrac) / Math.max(1, target)
                    : level.random.nextDouble() * Math.PI * 2;
            double radius = minDist + level.random.nextDouble() * (maxDist - minDist);
            int rawX = spawn.getX() + (int) Math.round(Math.cos(angle) * radius);
            int rawZ = spawn.getZ() + (int) Math.round(Math.sin(angle) * radius);
            int centerChunkX = rawX >> 4;
            int centerChunkZ = rawZ >> 4;
            int centerX = centerChunkX * 16 + 8 + level.random.nextInt(7) - 3;
            int centerZ = centerChunkZ * 16 + 8 + level.random.nextInt(7) - 3;
            double dx = centerX - spawn.getX();
            double dz = centerZ - spawn.getZ();
            double distSqr = dx * dx + dz * dz;
            if (distSqr < (double) minDist * minDist || distSqr > (double) maxDist * maxDist) continue;
            if (!level.getWorldBorder().isWithinBounds(centerX, centerZ)) continue;
            if (registry.isTooCloseToExistingCamp(new BlockPos(centerX, 0, centerZ),
                    NpcLifeConfig.campMinDistanceBetweenCamps)) continue;
            // Pre-filtro bioma dal noise: nessun chunk generato per scartare oceani.
            var biome = level.getUncachedNoiseBiome(centerX >> 2, level.getSeaLevel() >> 2, centerZ >> 2);
            if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN)
                    || biome.is(BiomeTags.IS_RIVER) || biome.is(BiomeTags.IS_BEACH)) continue;
            boolean playerNear = false;
            for (ServerPlayer player : level.players()) {
                double pdx = player.getX() - centerX;
                double pdz = player.getZ() - centerZ;
                if (pdx * pdx + pdz * pdz < 64.0 * 64.0) { playerNear = true; break; }
            }
            if (playerNear) continue;
            List<ChunkPos> chunks = new ArrayList<>();
            boolean chunksOk = true;
            for (int i = 0; i < NpcLifeConfig.pregenChunksPerCamp; i++) {
                ChunkPos chunk = new ChunkPos(centerChunkX + offsets[i][0],
                        centerChunkZ + offsets[i][1]);
                if (!level.getWorldBorder().isWithinBounds(chunk)) { chunksOk = false; break; }
                // Mai oltre il raggio config: anche l'angolo piu' lontano del
                // chunk richiesto deve restare dentro pregenMaxRadius.
                int farX = Math.max(Math.abs(chunk.getMinBlockX() - spawn.getX()),
                        Math.abs(chunk.getMaxBlockX() - spawn.getX()));
                int farZ = Math.max(Math.abs(chunk.getMinBlockZ() - spawn.getZ()),
                        Math.abs(chunk.getMaxBlockZ() - spawn.getZ()));
                if ((double) farX * farX + (double) farZ * farZ
                        > (double) NpcLifeConfig.pregenMaxRadius * NpcLifeConfig.pregenMaxRadius) {
                    chunksOk = false;
                    break;
                }
                chunks.add(chunk);
            }
            if (chunksOk) return new PregenCandidate(slot, centerX, centerZ, chunks);
        }
        return null;
    }

    /** Chunk generati: controllo completo, fondazione, spawn NPC lenti, rilascio ticket. */
    private static void finishPregenCandidate(ServerLevel level, CampRegistry registry,
                                              PregenCandidate candidate) {
        BlockPos spot = surfaceSpot(level, candidate.centerX, candidate.centerZ, null);
        if (spot == null) {
            abortPregenCandidate(level, "terreno/strutture non idonei a generazione completa");
            return;
        }
        if (registry.isTooCloseToExistingCamp(spot, NpcLifeConfig.campMinDistanceBetweenCamps)) {
            abortPregenCandidate(level, "troppo vicino a un campo fondato nel frattempo");
            return;
        }
        // Niente pop-in: se qualcuno e' arrivato qui mentre generavamo, si rinuncia.
        if (!level.getEntitiesOfClass(NpcEntity.class, new AABB(spot).inflate(40)).isEmpty()
                || !level.getEntitiesOfClass(AbstractVillager.class, new AABB(spot).inflate(40)).isEmpty()) {
            abortPregenCandidate(level, "NPC/villager gia' presenti sul posto");
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (player.blockPosition().distSqr(spot) < 48.0 * 48.0) {
                abortPregenCandidate(level, "player arrivato sul posto durante la generazione");
                return;
            }
        }
        if (registry.camps().size() >= CampRegistry.MAX_REGISTERED_CAMPS) {
            abortPregenCandidate(level, "registro campi pieno");
            return;
        }
        buildSmallCamp(level, spot);
        CampRegistry.Camp camp = registry.addCamp(spot, level.getGameTime(), true);
        if (camp == null) {
            abortPregenCandidate(level, "registro campi pieno");
            return;
        }
        spawnCampNpcs(level, spot, true);
        releasePregenTickets(level, candidate);
        pregenCandidate = null;
        pregenNextChunkTick = tickCounter + NpcLifeConfig.pregenChunkIntervalTicks;
        NpcLifeMod.LOGGER.info("NPC Life pregen: campo {}/{} fondato a {} {} {} "
                        + "(non scoperto: vita lenta a rotazione, ritmo x{})",
                registry.pregeneratedCount(), NpcLifeConfig.pregenCamps,
                spot.getX(), spot.getY(), spot.getZ(), NpcLifeConfig.preDiscoverySpeedFactor);
    }

    private static void abortPregenCandidate(ServerLevel level, String reason) {
        PregenCandidate candidate = pregenCandidate;
        if (candidate == null) return;
        releasePregenTickets(level, candidate);
        pregenCandidate = null;
        pregenNextChunkTick = tickCounter + NpcLifeConfig.pregenChunkIntervalTicks;
        NpcLifeMod.LOGGER.info("NPC Life pregen: candidato a {} {} abbandonato ({})",
                candidate.centerX, candidate.centerZ, reason);
    }

    /** Rilascia solo i ticket nostri: i chunk si scaricano e si salvano su disco. */
    private static void releasePregenTickets(ServerLevel level, PregenCandidate candidate) {
        for (ChunkPos chunk : candidate.heldTickets) {
            level.getChunkSource().removeRegionTicket(PREGEN_TICKET, chunk, 0, chunk);
        }
        candidate.heldTickets.clear();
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
        return surfaceSpot(level, x, z, exemptCenter, true);
    }

    /**
     * Come sopra; con {@code requireNeighborChunks=false} (controllo precoce
     * pre-generazione, solo chunk centrale generato) gli angoli di pendenza
     * devono cadere nello stesso chunk e la scansione artificiali salta i
     * chunk non caricati. Il controllo completo si rifa' a generazione finita.
     */
    private static BlockPos surfaceSpot(ServerLevel level, int x, int z, BlockPos exemptCenter,
                                        boolean requireNeighborChunks) {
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
            if (requireNeighborChunks) {
                if (!level.hasChunkAt(new BlockPos(x + c[0], 0, z + c[1]))) return null;
            } else if (((x + c[0]) >> 4) != (x >> 4) || ((z + c[1]) >> 4) != (z >> 4)) {
                return null; // angolo fuori dal chunk centrale: non valutabile senza generare
            }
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

    private static void spawnCampNpcs(ServerLevel level, BlockPos center, boolean pregenerated) {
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
            // Campo pre-generato ignoto: ritmo lento da subito (poi lo
            // ricalcola da solo dal registro a ogni pensiero).
            if (pregenerated) npc.setLifeSpeedFactor(NpcLifeConfig.preDiscoverySpeedFactor);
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
                // Ritmo normale da subito: sveglia gli NPC dal pensiero lento.
                for (NpcEntity npc : level.getEntitiesOfClass(NpcEntity.class,
                        new AABB(camp.center).inflate(48))) {
                    npc.setLifeSpeedFactor(1.0);
                }
                player.sendSystemMessage(Component.literal(camp.pregenerated
                        ? "Hai scoperto un accampamento: qualcuno vive qui da un po', in silenzio."
                        : "Hai scoperto un piccolo accampamento: qualcuno ha appena iniziato a vivere qui."));
                if (camp.pregenerated) {
                    NpcLifeMod.LOGGER.info("NPC Life pregen: campo pre-generato a {} scoperto, "
                            + "ritmo normale e area attiva da ultimo campo visitato",
                            camp.center.toShortString());
                }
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
     * Rotazione pre-scoperta: in piu', UN campo pre-generato non scoperto
     * alla volta (round-robin deterministico sul tempo di gioco, turno
     * preDiscoveryTurnTicks) entra nell'area attiva se il budget chunk lo
     * permette, senza mai rubare il posto ai campi scoperti. Mai 12/30 aree
     * insieme: al massimo 1 campo scoperto (default) + 1 in rotazione,
     * entro lo stesso budget globale (default 18 chunk = 9+9).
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
        List<CampRegistry.Camp> selectedDiscovered = new ArrayList<>();
        CampRegistry.Camp selectedPregen = null;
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
                if (selectedDiscovered.size() >= NpcLifeConfig.activeAreaMaxCamps) break;
                Set<Long> coverage = coverageChunks(camp.center, NpcLifeConfig.activeAreaRadiusBlocks);
                // Budget globale: un campo entra solo intero (niente area a metà
                // che congela gli NPC sul bordo); se non ci sta, si prova il prossimo.
                if (desired.size() + coverage.size() > NpcLifeConfig.activeAreaMaxChunks) continue;
                selectedDiscovered.add(camp);
                selected.add(camp);
                desired.addAll(coverage);
            }
            // Rotazione lenta pre-scoperta: un solo campo pre-generato ignoto
            // alla volta. Slot dal tempo di gioco: equo, sopravvive ai
            // riavvii, nessun campo resta attivo per sempre ne' dimenticato.
            List<CampRegistry.Camp> undiscovered = new ArrayList<>();
            for (CampRegistry.Camp camp : registry.camps()) {
                if (camp.pregenerated && !camp.discovered) undiscovered.add(camp);
            }
            if (!undiscovered.isEmpty()) {
                undiscovered.sort(Comparator
                        .comparingLong((CampRegistry.Camp camp) -> camp.createdGameTime)
                        .thenComparingInt(camp -> camp.center.getX())
                        .thenComparingInt(camp -> camp.center.getZ()));
                long turn = Math.max(200, NpcLifeConfig.preDiscoveryTurnTicks);
                int slot = (int) Math.floorMod(level.getGameTime() / turn, undiscovered.size());
                CampRegistry.Camp rotating = undiscovered.get(slot);
                Set<Long> coverage = coverageChunks(rotating.center,
                        NpcLifeConfig.activeAreaRadiusBlocks);
                if (desired.size() + coverage.size() <= NpcLifeConfig.activeAreaMaxChunks) {
                    selectedPregen = rotating;
                    selected.add(rotating);
                    desired.addAll(coverage);
                }
                // Budget insufficiente (es. 2 campi scoperti da 9 chunk):
                // la rotazione aspetta, i campi scoperti hanno priorita'.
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

        // Log info solo per l'area attiva "vera" (campi scoperti): la
        // rotazione pre-scoperta cambia ogni turno, va in debug.
        String pregenKey = selectedPregen == null ? "nessuno"
                : selectedPregen.center.toShortString() + "|" + desired.size();
        if (!pregenKey.equals(lastPregenActiveKey)) {
            lastPregenActiveKey = pregenKey;
            if (selectedPregen != null) {
                NpcLifeMod.LOGGER.debug("NPC Life pregen: turno di vita lenta al campo {} "
                                + "(chunk desiderati totali {}/{})",
                        selectedPregen.center.toShortString(), desired.size(),
                        NpcLifeConfig.activeAreaMaxChunks);
            }
        }
        String key = selectedDiscovered.stream().map(camp -> camp.center.toShortString()).toList()
                + "|" + enabled + "|" + playersOnline;
        if (!key.equals(lastActiveAreaKey)) {
            lastActiveAreaKey = key;
            if (selectedDiscovered.isEmpty()) {
                NpcLifeMod.LOGGER.info("NPC Life: nessun campo scoperto in area attiva "
                                + "(enabled={}, player online={}, forzati da noi {} "
                                + "- eventuale rotazione pre-scoperta inclusa)",
                        NpcLifeConfig.activeAreaEnabled, playersOnline,
                        registry.ownedForcedChunks().size());
            } else {
                NpcLifeMod.LOGGER.info("NPC Life: area attiva su {} campo/i scoperti {} raggio ±{} blocchi, "
                                + "chunk desiderati {} (rotazione pre-scoperta inclusa), "
                                + "forzati da noi {}/{} budget",
                        selectedDiscovered.size(),
                        selectedDiscovered.stream().map(camp -> camp.center.toShortString()).toList(),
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
