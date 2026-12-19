package it.alex.npclife;

import it.alex.npclife.trade.TradeService;
import it.alex.npclife.culture.CultureService;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.BusinessRules;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.economy.NpcEconomyData;
import it.alex.npclife.economy.PriceCatalog;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.BossEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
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
 * - PRE-GENERAZIONE a budget tempo (idea Alex, vedi PREGEN.md): in
 *   background, ticket asincroni in lotti piccoli e pacing adattivo,
 *   priorita' campi sparsi intorno allo spawn -> anelli intorno ai
 *   campi -> collegamenti (solo chunk del percorso) -> aree risorse.
 *   Default prudente 5 minuti/sessione (max 60, preset hardware),
 *   bossbar + comandi /npc pregen stop|resume|status, watchdog
 *   MSPT/memoria/disco, tetto assoluto chunk, stato persistito.
 *   Prima della scoperta vivono MOLTO lentamente: area attiva a rotazione
 *   round-robin (UN campo pre-generato alla volta, mai tutti insieme) +
 *   ritmo NPC scalato (preDiscoverySpeedFactor) + tetti bassi. Alla
 *   scoperta: ritmo e area attiva normali (ultimo campo scoperto).
 */
public final class CampManager {
    private static final Map<UUID, BlockPos> LAST_ANCHOR = new HashMap<>();
    private static final String[] JOBS = {"costruttore", "mercante", "raccoglitore", "esploratore"};
    private static final int[][] SLOPE_CORNERS = {{-4, -4}, {4, -4}, {-4, 4}, {4, 4}};
    private static String lastPregenBossbarName = null;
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
    /** Ticket footprint fondazione esplicita (raggio 2 = entity ticking).
     *  MAI TicketType.FORCED: e' lo stesso ticket del /forceload vanilla e
     *  dell'area attiva (setChunkForced); rilasciarlo a fine costruzione
     *  cancellava il forceload altrui lasciando forcedChunks convinto che
     *  fosse attivo: campo appena fondato congelato fino al riavvio
     *  (prova distante 2026-12-19, delta 0, posizioni identiche). */
    private static final TicketType<ChunkPos> FOOTPRINT_TICKET =
            TicketType.create("npclife_footprint", java.util.Comparator.comparingLong(ChunkPos::toLong));
    /** Tetto tentativi candidato per campo da fondare (oltre: si rinuncia,
     *  persistito nel registro: niente generazione infinita in oceano). */
    private static final int PREGEN_MAX_ATTEMPTS_PER_CAMP = 12;
    /** Timeout generazione singolo chunk: oltre, candidato abbandonato. */
    private static final long PREGEN_CHUNK_TIMEOUT_TICKS = 1200; // 60s
    private static PregenCandidate pregenCandidate = null;
    private static long pregenNextChunkTick = 0;
    /** Chunk coda (anelli/collegamenti/risorse) in volo: packed -> tick richiesta. */
    private static final Map<Long, Long> pregenInFlight = new HashMap<>();
    /** Chunk gia' richiesti/completati in questa run (niente doppioni). */
    private static final Set<Long> pregenDoneThisRun = new HashSet<>();
    /** Tick dei completamenti recenti (velocita' chunk/min misurata). */
    private static final ArrayDeque<Long> pregenCompletionTicks = new ArrayDeque<>();
    private static ServerBossEvent pregenBossbar = null;
    private static boolean pregenAnnouncedThisRun = false;
    private static boolean pregenBudgetAnnounced = false;
    private static boolean pregenCapAnnounced = false;
    private static boolean pregenDoneAnnounced = false;
    private static boolean pregenDiskWarned = false;
    private static long pregenLastActiveNanos = 0;
    private static long pregenBudgetAccumNanos = 0;
    private static long pregenLastStateSaveTick = 0;
    private static long pregenLastProgressTick = 0;
    private static long pregenLastDiskCheckTick = 0;
    private static long pregenLastSlowHandlerLogTick = 0;
    private static long pregenFreeDiskMb = -1;
    private static boolean hardwareMessageSent = false;
    // Watchdog: estratto in ServerWatchdog (reset a SERVER_STARTING).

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
            pregenInFlight.clear();
            pregenDoneThisRun.clear();
            pregenCompletionTicks.clear();
            hidePregenBossbar();
            pregenAnnouncedThisRun = false;
            pregenBudgetAnnounced = false;
            pregenCapAnnounced = false;
            pregenDoneAnnounced = false;
            pregenDiskWarned = false;
            pregenLastActiveNanos = 0;
            pregenBudgetAccumNanos = 0;
            pregenLastStateSaveTick = 0;
            pregenLastProgressTick = 0;
            pregenLastDiskCheckTick = 0;
            pregenFreeDiskMb = -1;
            hardwareMessageSent = false;
            ServerWatchdog.reset();
            pregenLastSlowHandlerLogTick = 0;
            lastPregenBossbarName = null;
        });
        // Primo player: riassunto hardware/preset in chat (solo locale).
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (hardwareMessageSent) return;
            hardwareMessageSent = true;
            ServerPlayer player = handler.player;
            player.sendSystemMessage(Component.literal("[NPC Life] Hardware (solo locale, "
                    + "nessun dato inviato): " + NpcLifeConfig.hardwareScanSummary
                    + ". Preset " + NpcLifeConfig.resolvedHardwarePreset
                    + " (hardwarePreset=" + NpcLifeConfig.hardwarePreset + ")."));
            player.sendSystemMessage(Component.literal("[NPC Life] Pre-generazione: budget "
                    + NpcLifeConfig.pregenBudgetMinutes + " min, " + NpcLifeConfig.pregenCamps
                    + " campi, poi anelli/collegamenti/risorse. /npc pregen status|stop|resume "
                    + "(permesso 2). Per scegliere: hardwarePreset=auto|leggero|equilibrato|"
                    + "spinto|manuale in config/npclife.properties."));
        });
        // Chiusura pulita: stato pregen salvato subito (cursore/budget).
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            hidePregenBossbar();
            try {
                savePregenState(server.overworld());
            } catch (RuntimeException ignored) {
                // In chiusura non si deve mai bloccare lo stop del server.
            }
        });
    }

    /** Isolamento: un errore in un sottosistema non deve crashare il mondo a ogni ingresso. */
    private static void guard(String subsystem, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            NpcLifeMod.LOGGER.error("NPC Life: errore in {} (sottosistema saltato questo tick, mondo giocabile)", subsystem, e);
        }
    }

    private static void onServerTick(MinecraftServer server) {
        tickCounter++;
        ServerWatchdog.sample(tickCounter);
        ServerLevel overworld = server.overworld();

        // Pre-generazione progressiva: polling leggero ogni tick (un solo
        // chunk in volo), nuove richieste paced da config. Solo overworld.
        guard("pregen", () -> tickPregen(server, overworld));
        // Scoperta campi + area attiva: controllo leggero ogni 5 secondi.
        if (tickCounter % 100 == 0) {
            guard("scoperta campi", () -> checkDiscovery(server, overworld));
            guard("area attiva", () -> applyActiveAreas(server, overworld));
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
                guard("arrivi", () -> maybeArrival(server, overworld));
                nextArrivalGameTime = gameTime + arrivalInterval(overworld);
            }
        }
        // Economia v2: pensiero raro, un controllo al minuto.
        if (tickCounter % 1200 == 0) {
            guard("economia", () -> tickEconomy(server, overworld));
        }
        // Cultura leggera: stesso ritmo raro, sfalsato di mezzo minuto;
        // dentro, derivazione 1x/giorno/campo e feste con cooldown lungo.
        if (tickCounter % 1200 == 600) {
            guard("cultura", () -> CultureService.tick(server, overworld));
        }
        // Commercio tra biomi: stesso ritmo raro, sfalsato di un quarto
        // di minuto da economia/cultura; una partenza al massimo.
        if (tickCounter % 1200 == 300) {
            guard("commercio", () -> TradeService.tick(server, overworld));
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
            guard("spawn campo esplorazione", () -> trySpawnCampNear(overworld, player));
        }
    }

    /** Intervallo arrivi con jitter ±25%: la fase non resta mai la stessa. */
    private static long arrivalInterval(ServerLevel level) {
        long base = Math.max(1200, NpcLifeConfig.arrivalCheckTicks);
        return base * 3 / 4 + level.random.nextInt((int) Math.min(Integer.MAX_VALUE, base / 2 + 1));
    }

    /** Esito fondazione con messaggio chiaro per il comando manuale. */
    public record CampSpawnResult(boolean ok, String message) {}

    private static String lastBuildFailure = null;

    /** Fondazione naturale durante esplorazione: regole piene (256 tra campi). */
    public static boolean trySpawnCampNear(ServerLevel level, ServerPlayer player) {
        return trySpawnCamp(level, player, false).ok();
    }

    /**
     * Comando manuale /npc camp (richiesta Alex 2026-12-19): deve quasi
     * sempre riuscire in terreno normale. Cerca molti candidati a distanze
     * variabili intorno al player, prepara il terreno rimuovendo gli
     * ostacoli naturali nel footprint e prova piu' siti finche' uno riesce.
     * La separazione dai campi esistenti scende a 24 (niente sovrapposizione
     * dei recinti) invece dei 256 della scoperta naturale: chi usa il
     * comando sta testando vicino a dove si trova. Mai distruggere
     * costruzioni del giocatore, strutture artificiali o blocchi preziosi:
     * quei siti vengono scartati e si prova il successivo.
     */
    public static CampSpawnResult trySpawnCampManual(ServerLevel level, ServerPlayer player) {
        return trySpawnCamp(level, player, true);
    }

    /**
     * Comando esplicito (manuale/at): carica i chunk del footprint prima di
     * costruire. Causa esatta del fallimento superflat headless: centro
     * caricato ma chunk d'angolo del footprint no (simulation distance
     * bassa / nessun player vicino), piano rifiutato per "chunk non
     * caricato". Solo per comando esplicito: esplorazione naturale e pregen
     * restano su terreno gia' generato/caricato, niente generazione lontana.
     */
    private static void ensureFootprintChunksLoaded(ServerLevel level, BlockPos center) {
        for (int cx = (center.getX() - 8) >> 4; cx <= (center.getX() + 8) >> 4; cx++) {
            for (int cz = (center.getZ() - 8) >> 4; cz <= (center.getZ() + 8) >> 4; cz++) {
                ChunkPos chunk = new ChunkPos(cx, cz);
                // Ticket nostro raggio 2 (entity ticking): senza, getChunk
                // FULL non rende il chunk "presente" per hasChunk
                // (verificato headless superflat). Tipo proprio, non
                // FORCED: il rilascio non deve toccare /forceload del
                // player ne' area attiva (vedi FOOTPRINT_TICKET).
                level.getChunkSource().addRegionTicket(FOOTPRINT_TICKET, chunk, 2, chunk);
                level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true);
            }
        }
    }

    private static void releaseFootprintTickets(ServerLevel level, BlockPos center) {
        for (int cx = (center.getX() - 8) >> 4; cx <= (center.getX() + 8) >> 4; cx++) {
            for (int cz = (center.getZ() - 8) >> 4; cz <= (center.getZ() + 8) >> 4; cz++) {
                ChunkPos chunk = new ChunkPos(cx, cz);
                level.getChunkSource().removeRegionTicket(FOOTPRINT_TICKET, chunk, 2, chunk);
            }
        }
    }

    /** Chunk davvero presente (hasChunk puo' dire no a chunk appena caricati). */
    private static boolean chunkPresent(ServerLevel level, int cx, int cz) {
        return level.hasChunk(cx, cz)
                || level.getChunkSource().getChunkNow(cx, cz) != null;
    }

    /**
     * Fondazione a coordinate esplicite (/npc camp at x z, anche da console):
     * caso test obbligatorio superflat/headless. Stessa preparazione terreno
     * del comando manuale: il posto adatto lo crea il gioco livellando e
     * pulendo il footprint, non deve gia' esistere perfetto. Se il punto
     * esatto e' impossibile (costruzione giocatore, acqua profonda/lava,
     * pendenza estrema) cerca candidati vicini a spirale.
     */
    public static CampSpawnResult trySpawnCampAt(ServerLevel level, int targetX, int targetZ) {
        if (level.dimension() != Level.OVERWORLD) {
            return new CampSpawnResult(false, "Gli accampamenti esistono solo in overworld.");
        }
        CampRegistry registry = CampRegistry.get(level);
        if (registry.camps().size() >= CampRegistry.MAX_REGISTERED_CAMPS) {
            return new CampSpawnResult(false, "Registro campi pieno.");
        }
        int tried = 0;
        String firstFailure = null;
        for (int ring = 0; ring <= 64; ring += 8) {
            int steps = ring == 0 ? 1 : 16;
            for (int i = 0; i < steps; i++) {
                double angle = Math.PI * 2 * i / steps + ring * 0.37;
                int x = targetX + (int) Math.round(Math.cos(angle) * ring);
                int z = targetZ + (int) Math.round(Math.sin(angle) * ring);
                BlockPos spot = surfaceSpot(level, x, z, null);
                if (spot == null) continue;
                if (registry.isTooCloseToExistingCamp(spot, 24)) continue;
                tried++;
                ensureFootprintChunksLoaded(level, spot);
                boolean built = buildSmallCamp(level, spot);
                if (!built) {
                    if (firstFailure == null) firstFailure = spot.toShortString() + ": " + lastBuildFailure;
                    continue;
                }
                CampRegistry.Camp founded = registry.addCamp(spot, level.getGameTime());
                if (founded == null) {
                    releaseFootprintTickets(level, spot);
                    return new CampSpawnResult(false, "Registro campi pieno.");
                }
                // Comando esplicito: campo noto da subito, entra in area
                // attiva senza aspettare un player che lo "scopra".
                registry.markDiscovered(founded, level.getGameTime());
                int spawned = spawnCampNpcs(level, spot, false);
                registerGate(level, registry, founded, spot);
                releaseFootprintTickets(level, spot);
            CultureService.onCampFounded(level, founded);
                NpcLifeMod.LOGGER.info(
                        "NPC Life: campo a coordinate {} {} {} con {} fondatori",
                        spot.getX(), spot.getY(), spot.getZ(), spawned);
                return new CampSpawnResult(true,
                        "Accampamento fondato a " + spot.getX() + ", " + spot.getY()
                                + ", " + spot.getZ() + " con " + spawned + " abitanti.");
            }
        }
        return new CampSpawnResult(false, "Nessun campo fondato vicino a " + targetX
                + "," + targetZ + ": siti provati " + tried
                + (firstFailure != null ? ", primo motivo: " + firstFailure : "")
                + " (chunk caricati? costruzioni/acqua profonda/pendenza estrema?)");
    }


    /** Registra ingresso noto: cancello sud (0,+7), y dal terreno. */
    private static void registerGate(ServerLevel level, CampRegistry registry,
                                     CampRegistry.Camp camp, BlockPos center) {
        for (int dy = -4; dy <= 4; dy++) {
            BlockPos pos = center.offset(0, dy, 7);
            if (level.hasChunkAt(pos) && level.getBlockState(pos)
                    .is(net.minecraft.tags.BlockTags.FENCE_GATES)) {
                registry.setGate(camp, pos);
                return;
            }
        }
    }

    private static CampSpawnResult trySpawnCamp(ServerLevel level, ServerPlayer player,
                                                boolean manual) {
        if (level.dimension() != Level.OVERWORLD) {
            return new CampSpawnResult(false, "Gli accampamenti esistono solo in overworld.");
        }
        CampRegistry registry = CampRegistry.get(level);
        if (registry.camps().size() >= CampRegistry.MAX_REGISTERED_CAMPS) {
            return new CampSpawnResult(false, "Registro campi pieno ("
                    + CampRegistry.MAX_REGISTERED_CAMPS + " campi): niente nuove fondazioni.");
        }
        int minBetweenCamps = manual ? 24 : NpcLifeConfig.campMinDistanceBetweenCamps;
        int entityExclusion = manual ? 16 : 40;
        int playerExclusion = manual ? 16 : 48;
        // Candidati: manuale = anelli deterministici a distanze variabili
        // (decorrelati, passo angolare ampio); naturale = casuali 56-88.
        List<int[]> points = new ArrayList<>();
        if (manual) {
            int[] rings = {24, 32, 40, 48, 56, 72, 88, 104, 128};
            double phase = level.random.nextDouble() * Math.PI * 2;
            for (int ring = 0; ring < rings.length; ring++) {
                int steps = 16;
                for (int i = 0; i < steps; i++) {
                    double angle = phase + (Math.PI * 2 * i / steps) + ring * 0.37;
                    points.add(new int[]{
                            player.blockPosition().getX() + (int) Math.round(Math.cos(angle) * rings[ring]),
                            player.blockPosition().getZ() + (int) Math.round(Math.sin(angle) * rings[ring])});
                }
            }
        } else {
            for (int attempt = 0; attempt < 24; attempt++) {
                double angle = level.random.nextDouble() * Math.PI * 2;
                int dist = NpcLifeConfig.campMinDistanceFromPlayer
                        + level.random.nextInt(Math.max(1,
                                NpcLifeConfig.campMaxDistanceFromPlayer
                                        - NpcLifeConfig.campMinDistanceFromPlayer));
                points.add(new int[]{
                        player.blockPosition().getX() + (int) Math.round(Math.cos(angle) * dist),
                        player.blockPosition().getZ() + (int) Math.round(Math.sin(angle) * dist)});
            }
        }
        record Candidate(BlockPos spot, int score, double dist) {}
        List<Candidate> candidates = new ArrayList<>();
        int rejectedSurface = 0, rejectedClose = 0, rejectedEntities = 0;
        for (int[] point : points) {
            BlockPos spot = surfaceSpot(level, point[0], point[1], null);
            if (spot == null) { rejectedSurface++; continue; }
            if (registry.isTooCloseToExistingCamp(spot, minBetweenCamps)) {
                rejectedClose++; continue;
            }
            if (!level.getEntitiesOfClass(NpcEntity.class,
                    new AABB(spot).inflate(entityExclusion)).isEmpty()
                    || !level.getEntitiesOfClass(AbstractVillager.class,
                            new AABB(spot).inflate(entityExclusion)).isEmpty()) {
                rejectedEntities++; continue;
            }
            boolean playerTooClose = false;
            for (ServerPlayer other : level.players()) {
                if (other != player
                        && other.blockPosition().distSqr(spot) < (double) playerExclusion * playerExclusion) {
                    playerTooClose = true; break;
                }
            }
            if (playerTooClose) { rejectedEntities++; continue; }
            int score = CampResources.resourceScore(level, spot);
            double dist = Math.sqrt(player.blockPosition().distSqr(spot));
            candidates.add(new Candidate(spot, score, dist));
        }
        // Risorse essenziali vicino (regola Alex) ordinano, non bloccano:
        // si provano piu' siti in ordine finche' uno si costruisce davvero.
        candidates.sort(Comparator.comparingDouble(
                (Candidate c) -> c.score() * 4.0 - c.dist() / 16.0).reversed());
        int buildTried = 0;
        int maxBuilds = manual ? 20 : 8;
        for (Candidate candidate : candidates) {
            if (buildTried >= maxBuilds) break;
            // Due candidati vicini: se il primo fallisce per un albero, il
            // secondo a pochi blocchi fallirebbe uguale; ma con la
            // preparazione terreno gli ostacoli naturali si rimuovono, quindi
            // vale comunque provare i migliori.
            buildTried++;
            BlockPos spot = candidate.spot();
            if (manual) ensureFootprintChunksLoaded(level, spot);
            boolean built = buildSmallCamp(level, spot);
            if (!built) {
                if (manual) releaseFootprintTickets(level, spot);
                continue;
            }
            CampRegistry.Camp founded = registry.addCamp(spot, level.getGameTime());
            if (founded == null) {
                if (manual) releaseFootprintTickets(level, spot);
                return new CampSpawnResult(false, "Registro campi pieno.");
            }
            // Manuale = il player lo ha chiesto e sa dov'e': scoperto,
            // area attiva immediata. Naturale: scoperto solo avvicinandosi.
            if (manual) registry.markDiscovered(founded, level.getGameTime());
            int spawned = spawnCampNpcs(level, spot, false);
            registerGate(level, registry, founded, spot);
            if (manual) releaseFootprintTickets(level, spot);
            CultureService.onCampFounded(level, founded);
            NpcLifeMod.LOGGER.info(
                    "NPC Life: nuovo accampamento a {} {} {} con {} fondatori (manuale={})",
                    spot.getX(), spot.getY(), spot.getZ(), spawned, manual);
            return new CampSpawnResult(true,
                    "Accampamento fondato a " + spot.getX() + ", " + spot.getY() + ", "
                            + spot.getZ() + " (" + Math.round(candidate.dist())
                            + " blocchi da te) con " + spawned + " abitanti.");
        }
        String detail = "punti provati " + points.size()
                + ": terreno/acqua/pendenza/costruzioni " + rejectedSurface
                + ", troppo vicini a un campo esistente " + rejectedClose
                + ", persone/villaggi vicini " + rejectedEntities
                + ", siti validi ma non costruibili " + buildTried
                + (lastBuildFailure != null ? " (ultimo motivo: " + lastBuildFailure + ")" : "");
        NpcLifeMod.LOGGER.info("NPC Life: fondazione campo fallita (manuale={}): {}",
                manual, detail);
        return new CampSpawnResult(false,
                "Nessun campo fondato: " + detail
                        + ". Prova in pianura aperta, lontano da villaggi e costruzioni.");
    }

    // ================= Pre-generazione accampamenti =================

    // ================= Pre-generazione a budget tempo =================
    // Priorita' (idea Alex, vedi PREGEN.md): 1) campi pre-generati,
    // 2) anelli di chunk intorno ai campi (raggio crescente), 3)
    // collegamenti tra campi e spawn (SOLO generazione dei chunk del
    // percorso, nessuna strada fisica), 4) aree risorse sparse oltre
    // gli anelli. Budget tempo configurabile (default 5 min, max 60):
    // in quel tempo si genera il piu' possibile, poi ci si ferma e il
    // mondo resta giocabile con quanto generato (fallback parziale).
    // Sicurezza anti-crash: ticket asincroni vanilla in lotti piccoli
    // (max pregenMaxConcurrentChunks in volo), pacing adattivo su
    // MSPT/memoria misurati, watchdog che rallenta/ferma, controllo
    // disco, tetto assoluto chunk, stato persistito nel registro e
    // salvato spesso (ripresa dopo chiusura/crash senza rigenerare
    // tutto e senza azzerare il budget). Mai blocco lungo del main
    // thread: qui si aggiungono ticket e si fa polling leggero.

    private static String pregenPhaseName(int phase) {
        return switch (phase) {
            case CampRegistry.PREGEN_PHASE_CAMPS -> "campi";
            case CampRegistry.PREGEN_PHASE_RINGS -> "anelli intorno ai campi";
            case CampRegistry.PREGEN_PHASE_LINKS -> "collegamenti tra campi";
            case CampRegistry.PREGEN_PHASE_RESOURCES -> "aree risorse";
            default -> "completata";
        };
    }

    private static void tickPregen(MinecraftServer server, ServerLevel level) {
        long startNanos = System.nanoTime();
        try {
            tickPregenInner(server, level);
        } finally {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            if (elapsedMs > 15 && tickCounter - pregenLastSlowHandlerLogTick > 1200) {
                // Il nostro handler non deve mai bloccare il main thread:
                // se succede lo segnaliamo e rallentiamo le richieste.
                pregenLastSlowHandlerLogTick = tickCounter;
                pregenNextChunkTick = Math.max(pregenNextChunkTick, tickCounter + 200);
                NpcLifeMod.LOGGER.warn("NPC Life pregen: handler lento ({} ms), "
                        + "rallento le richieste chunk", elapsedMs);
            }
        }
    }

    private static void tickPregenInner(MinecraftServer server, ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        CampRegistry registry = CampRegistry.get(level);
        int target = NpcLifeConfig.pregenCamps;
        long budgetSeconds = (long) NpcLifeConfig.pregenBudgetMinutes * 60L;

        // Config alzata dopo il completamento (piu' campi richiesti):
        // si riapre la fase campi; budget/tetto restano quelli persistiti.
        if (registry.pregenPhase() == CampRegistry.PREGEN_PHASE_DONE
                && target > registry.pregeneratedCount() && !registry.pregenPaused()) {
            registry.setPregenPhase(CampRegistry.PREGEN_PHASE_CAMPS);
            pregenDoneAnnounced = false;
            NpcLifeMod.LOGGER.info("NPC Life pregen: target campi alzato a {}, "
                    + "riapro la fase campi (budget residuo {}s)",
                    target, Math.max(0, budgetSeconds - registry.pregenBudgetUsedSeconds()));
        }

        if (registry.pregenPhase() != CampRegistry.PREGEN_PHASE_DONE
                && registry.pregenPhase() != CampRegistry.PREGEN_PHASE_CAMPS
                && target > registry.pregeneratedCount()
                && registry.pregenExhaustedForTarget() < target
                && !registry.pregenPaused()) {
            // Target campi alzato a piano in corso: i campi hanno priorita'.
            registry.setPregenPhase(CampRegistry.PREGEN_PHASE_CAMPS);
            NpcLifeMod.LOGGER.info("NPC Life pregen: target campi {} sopra gli esistenti {}, "
                    + "torno alla fase campi", target, registry.pregeneratedCount());
        }
        boolean sessionPossible = target > 0 && budgetSeconds > 0
                && registry.pregenPhase() != CampRegistry.PREGEN_PHASE_DONE;
        if (!sessionPossible || registry.pregenPaused()) {
            releaseAllPregenTickets(level);
            hidePregenBossbar();
            pregenLastActiveNanos = 0;
            if (registry.pregenPhase() == CampRegistry.PREGEN_PHASE_DONE && !pregenDoneAnnounced
                    && pregenAnnouncedThisRun) {
                pregenDoneAnnounced = true;
                announcePregen(server, "Pre-generazione completata: " + registry.pregeneratedCount()
                        + " campi, " + registry.pregenChunksRequested() + " chunk richiesti in totale.");
                savePregenState(level);
            }
            return;
        }
        if (server.getPlayerList().getPlayers().isEmpty()) {
            // A server vuoto non si genera nulla, non si tengono chunk
            // caricati e il budget NON si consuma.
            releaseAllPregenTickets(level);
            hidePregenBossbar();
            pregenLastActiveNanos = 0;
            return;
        }
        if (registry.pregenChunksRequested() >= NpcLifeConfig.pregenMaxTotalChunks) {
            releaseAllPregenTickets(level);
            hidePregenBossbar();
            pregenLastActiveNanos = 0;
            if (!pregenCapAnnounced) {
                pregenCapAnnounced = true;
                announcePregen(server, "Pre-generazione fermata: tetto assoluto chunk raggiunto ("
                        + registry.pregenChunksRequested() + "/" + NpcLifeConfig.pregenMaxTotalChunks
                        + "). Mondo giocabile con quanto generato; alza pregenMaxTotalChunks "
                        + "in config (hardwarePreset=manuale) per continuare.");
                savePregenState(level);
            }
            return;
        }
        if (registry.pregenBudgetUsedSeconds() >= budgetSeconds) {
            releaseAllPregenTickets(level);
            hidePregenBossbar();
            pregenLastActiveNanos = 0;
            if (!pregenBudgetAnnounced) {
                pregenBudgetAnnounced = true;
                announcePregen(server, "Pre-generazione: budget tempo esaurito ("
                        + NpcLifeConfig.pregenBudgetMinutes + " min, fase "
                        + pregenPhaseName(registry.pregenPhase()) + ", "
                        + registry.pregenChunksRequested() + " chunk richiesti). "
                        + "Mondo giocabile con quanto generato; /npc pregen resume "
                        + "concede un nuovo budget, /npc pregen status per i dettagli.");
                savePregenState(level);
            }
            return;
        }

        // Watchdog disco/memoria critica: puo' mettere in pausa persistita.
        if (!checkPregenDiskAndMemory(server, level, registry)) {
            releaseAllPregenTickets(level);
            hidePregenBossbar();
            pregenLastActiveNanos = 0;
            return;
        }

        if (!pregenAnnouncedThisRun) {
            pregenAnnouncedThisRun = true;
            pregenLastProgressTick = tickCounter;
            long remainingBudget = budgetSeconds - registry.pregenBudgetUsedSeconds();
            long planChunks = estimatePregenPlanChunks(registry);
            announcePregen(server, "Pre-generazione avviata (preset " + NpcLifeConfig.resolvedHardwarePreset
                    + "): fase " + pregenPhaseName(registry.pregenPhase())
                    + ", budget residuo ~" + (remainingBudget / 60) + " min, piano residuo stimato ~"
                    + planChunks + " chunk (~" + diskEstimateText(planChunks) + " disco), disco libero "
                    + (pregenFreeDiskMb >= 0 ? pregenFreeDiskMb + " MB" : "ignoto")
                    + ". /npc pregen stop per interrompere, status per i dettagli.");
        }

        // Budget in tempo reale attivo (watchdog in cooldown duro escluso).
        boolean watchdogCooldown = ServerWatchdog.level() >= 2;
        if (!watchdogCooldown) {
            long now = System.nanoTime();
            if (pregenLastActiveNanos > 0) {
                pregenBudgetAccumNanos += Math.min(now - pregenLastActiveNanos, 250_000_000L);
                long wholeSeconds = pregenBudgetAccumNanos / 1_000_000_000L;
                if (wholeSeconds > 0) {
                    pregenBudgetAccumNanos -= wholeSeconds * 1_000_000_000L;
                    registry.setPregenBudgetUsedSeconds(
                            registry.pregenBudgetUsedSeconds() + wholeSeconds);
                }
            }
            pregenLastActiveNanos = now;
        } else {
            pregenLastActiveNanos = 0; // in cooldown il budget non si consuma
        }

        // Salvataggio frequente dello stato (file piccolo, ~ogni 30s):
        // dopo un crash si ripete al massimo l'ultimo lotto di chunk.
        if (tickCounter - pregenLastStateSaveTick >= 600) {
            pregenLastStateSaveTick = tickCounter;
            savePregenState(level);
        }
        if (tickCounter % 20 == 0) updatePregenBossbar(server, registry);
        if (tickCounter - pregenLastProgressTick >= 1200) {
            pregenLastProgressTick = tickCounter;
            announcePregen(server, pregenStatusText(server, registry));
        }

        if (watchdogCooldown) return; // niente nuove richieste sotto pressione

        // Avanzamento fasi con priorita': campi -> anelli -> collegamenti
        // -> risorse -> finito. Al massimo poche transizioni per tick.
        for (int transition = 0; transition < 4; transition++) {
            int phase = registry.pregenPhase();
            boolean phaseComplete;
            if (phase == CampRegistry.PREGEN_PHASE_CAMPS) {
                phaseComplete = tickPregenCamps(server, level, registry, target);
            } else if (phase == CampRegistry.PREGEN_PHASE_DONE) {
                return;
            } else {
                phaseComplete = tickPregenQueue(server, level, registry);
            }
            if (!phaseComplete) return;
            if (!pregenInFlight.isEmpty() || pregenCandidate != null) return;
            int next = phase + 1;
            // Senza campi pre-generati le fasi intorno ai campi non esistono.
            if (next != CampRegistry.PREGEN_PHASE_DONE && pregeneratedCampsSorted(registry).isEmpty()) {
                next = CampRegistry.PREGEN_PHASE_DONE;
            }
            registry.setPregenPhase(next);
            savePregenState(level);
            NpcLifeMod.LOGGER.info("NPC Life pregen: fase {} completata, passo a {} "
                            + "({} chunk richiesti, budget usato {}s)",
                    pregenPhaseName(phase), pregenPhaseName(next),
                    registry.pregenChunksRequested(), registry.pregenBudgetUsedSeconds());
            if (next == CampRegistry.PREGEN_PHASE_DONE) return;
        }
    }

    /**
     * Fase campi (logica storica): un candidato alla volta, un chunk
     * alla volta, controllo terreno precoce sul chunk centrale.
     * Ritorna true quando la fase e' finita (target raggiunto o
     * tentativi esauriti in modo persistito).
     */
    private static boolean tickPregenCamps(MinecraftServer server, ServerLevel level,
                                           CampRegistry registry, int target) {
        int existing = registry.pregeneratedCount();
        if (existing >= target) {
            if (pregenCandidate != null) abortPregenCandidate(level, "target raggiunto");
            return true;
        }
        if (registry.pregenExhaustedForTarget() >= target) {
            // Gia' rinunciato per questo target: si passa agli anelli
            // intorno ai campi esistenti (o si finisce se non ce ne sono).
            return true;
        }
        if (pregenCandidate == null) {
            if (tickCounter < pregenNextChunkTick) return false; // cooldown tra candidati
            if (registry.camps().size() >= CampRegistry.MAX_REGISTERED_CAMPS) {
                registry.markPregenExhausted(target);
                NpcLifeMod.LOGGER.warn("NPC Life pregen: registro campi pieno ({}), "
                                + "fase campi fermata a {}/{} campi",
                        CampRegistry.MAX_REGISTERED_CAMPS, existing, target);
                return true;
            }
            int maxAttempts = target * PREGEN_MAX_ATTEMPTS_PER_CAMP;
            if (registry.pregenAttempts() >= maxAttempts) {
                registry.markPregenExhausted(target);
                NpcLifeMod.LOGGER.warn("NPC Life pregen: {} tentativi candidato esauriti "
                                + "(terreno/biomi non idonei nell'anello {}-{}?), fermata a {}/{} campi. "
                                + "Alza pregenCamps in config per riprovare.",
                        maxAttempts, NpcLifeConfig.pregenMinDistanceFromSpawn,
                        NpcLifeConfig.pregenMaxRadius, existing, target);
                return true;
            }
            PregenCandidate candidate = pickPregenCandidate(level, registry, existing, target);
            registry.recordPregenAttempt(); // anche se nessun punto idoneo: budget finito
            if (candidate == null) {
                pregenNextChunkTick = tickCounter + 1200; // riprova tra un minuto, senza generare
                NpcLifeMod.LOGGER.debug("NPC Life pregen: nessun punto candidato idoneo "
                        + "(bioma/distanza/bordo), riprovo tra 60s");
                return false;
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
                recordPregenCompletion(pending);
                pregenNextChunkTick = tickCounter + ServerWatchdog.effectivePregenIntervalTicks();
                if (!candidate.centerChecked) {
                    candidate.centerChecked = true;
                    // Controllo precoce sul solo chunk centrale: oceano/montagna/
                    // struttura = si abbandona avendo generato 1 chunk, non 9.
                    if (surfaceSpot(level, candidate.centerX, candidate.centerZ, null, false) == null) {
                        abortPregenCandidate(level, "terreno centrale non idoneo");
                        return false;
                    }
                }
                if (candidate.nextChunkIndex >= candidate.chunks.size()) {
                    finishPregenCandidate(level, registry, candidate);
                }
            } else if (tickCounter - candidate.pendingSinceTick > PREGEN_CHUNK_TIMEOUT_TICKS) {
                abortPregenCandidate(level, "timeout generazione chunk " + pending);
            }
            return false;
        }
        if (candidate.nextChunkIndex >= candidate.chunks.size()) {
            finishPregenCandidate(level, registry, candidate);
            return false;
        }
        if (tickCounter < pregenNextChunkTick) return false; // pacing adattivo
        ChunkPos next = candidate.chunks.get(candidate.nextChunkIndex);
        if (!level.getWorldBorder().isWithinBounds(next)) {
            abortPregenCandidate(level, "chunk fuori dal bordo del mondo");
            return false;
        }
        if (registry.pregenChunksRequested() >= NpcLifeConfig.pregenMaxTotalChunks) return false;
        // Ticket raggio 0: quel chunk a status pieno, generazione asincrona
        // sui worker vanilla. Lo teniamo finche' il candidato e' finito,
        // poi lo rilasciamo: il chunk si scarica e si salva su disco.
        registry.addPregenChunksRequested(1);
        level.getChunkSource().addRegionTicket(PREGEN_TICKET, next, 0, next);
        candidate.heldTickets.add(next);
        candidate.pendingChunk = next;
        candidate.pendingSinceTick = tickCounter;
        return false;
    }

    /**
     * Fasi anelli/collegamenti/risorse: coda deterministica dal cursore
     * persistito, lotti piccoli di ticket asincroni. Il cursore avanza
     * alla richiesta: dopo stop/crash al massimo gli ultimi chunk in
     * volo (<=8) possono restare da generare (piccoli buchi, mai
     * corruzione) oppure risultare gia' generati e salvati da vanilla.
     * Ritorna true a coda esaurita e nessun chunk in volo.
     */
    private static boolean tickPregenQueue(MinecraftServer server, ServerLevel level,
                                           CampRegistry registry) {
        // Completamenti: ticket rilasciato subito, il chunk si scarica
        // e si salva una volta sola. Timeout: si salta, mai bloccati.
        for (Map.Entry<Long, Long> entry : new ArrayList<>(pregenInFlight.entrySet())) {
            long packed = entry.getKey();
            int cx = ChunkPos.getX(packed);
            int cz = ChunkPos.getZ(packed);
            ChunkPos chunkPos = new ChunkPos(cx, cz);
            if (level.hasChunk(cx, cz)) {
                level.getChunkSource().removeRegionTicket(PREGEN_TICKET, chunkPos, 0, chunkPos);
                pregenInFlight.remove(packed);
                recordPregenCompletion(new ChunkPos(cx, cz));
            } else if (tickCounter - entry.getValue() > PREGEN_CHUNK_TIMEOUT_TICKS) {
                level.getChunkSource().removeRegionTicket(PREGEN_TICKET, chunkPos, 0, chunkPos);
                pregenInFlight.remove(packed);
                NpcLifeMod.LOGGER.debug("NPC Life pregen: timeout chunk {} {}, saltato", cx, cz);
            }
        }
        int concurrency = ServerWatchdog.effectivePregenConcurrency();
        boolean queueExhausted = false;
        while (pregenInFlight.size() < concurrency && tickCounter >= pregenNextChunkTick) {
            if (registry.pregenChunksRequested() >= NpcLifeConfig.pregenMaxTotalChunks) break;
            ChunkPos next = null;
            // Salta chunk gia' fatti/caricati/fuori limiti, con tetto di
            // tentativi per tick: mai loop lunghi sul main thread.
            for (int attempt = 0; attempt < 40; attempt++) {
                ChunkPos candidate = nextPregenQueueChunk(level, registry);
                if (candidate == null) {
                    queueExhausted = true;
                    break;
                }
                long packed = ChunkPos.asLong(candidate.x, candidate.z);
                if (pregenDoneThisRun.contains(packed) || pregenInFlight.containsKey(packed)) continue;
                if (level.hasChunk(candidate.x, candidate.z)) {
                    pregenDoneThisRun.add(packed); // gia' generato/caricato: niente ticket
                    continue;
                }
                if (!level.getWorldBorder().isWithinBounds(candidate)) continue;
                if (!pregenChunkWithinRadius(level, candidate)) continue;
                next = candidate;
                break;
            }
            if (next == null) break;
            registry.addPregenChunksRequested(1);
            level.getChunkSource().addRegionTicket(PREGEN_TICKET, next, 0, next);
            pregenInFlight.put(ChunkPos.asLong(next.x, next.z), tickCounter);
            pregenDoneThisRun.add(ChunkPos.asLong(next.x, next.z));
            pregenNextChunkTick = tickCounter + ServerWatchdog.effectivePregenIntervalTicks();
        }
        return queueExhausted && pregenInFlight.isEmpty();
    }

    /** Mai oltre pregenMaxRadius dallo spawn (angolo lontano del chunk). */
    private static boolean pregenChunkWithinRadius(ServerLevel level, ChunkPos chunk) {
        BlockPos spawn = level.getSharedSpawnPos();
        int farX = Math.max(Math.abs(chunk.getMinBlockX() - spawn.getX()),
                Math.abs(chunk.getMaxBlockX() - spawn.getX()));
        int farZ = Math.max(Math.abs(chunk.getMinBlockZ() - spawn.getZ()),
                Math.abs(chunk.getMaxBlockZ() - spawn.getZ()));
        return (double) farX * farX + (double) farZ * farZ
                <= (double) NpcLifeConfig.pregenMaxRadius * NpcLifeConfig.pregenMaxRadius;
    }

    /**
     * Prossimo chunk della coda deterministica (avanza il cursore
     * persistito), null a fase esaurita. Anelli/risorse: raggio
     * crescente, poi campo per campo, poi perimetro. Collegamenti:
     * albero minimo (MST) tra campi pre-generati e spawn, un chunk
     * alla volta lungo la linea (solo generazione, niente strade).
     */
    private static ChunkPos nextPregenQueueChunk(ServerLevel level, CampRegistry registry) {
        List<CampRegistry.Camp> camps = pregeneratedCampsSorted(registry);
        if (camps.isEmpty()) return null;
        int phase = registry.pregenPhase();
        for (int guard = 0; guard < 512; guard++) {
            int a = registry.pregenCursorA();
            int b = registry.pregenCursorB();
            int c = registry.pregenCursorC();
            if (phase == CampRegistry.PREGEN_PHASE_LINKS) {
                List<int[]> pairs = pregenLinkPairs(level, camps);
                if (a >= pairs.size()) return null;
                int[] pair = pairs.get(a);
                int steps = Math.max(Math.abs(pair[2] - pair[0]), Math.abs(pair[3] - pair[1]));
                if (b > steps) {
                    registry.setPregenCursor(a + 1, 0, 0);
                    continue;
                }
                int cx = steps == 0 ? pair[0]
                        : pair[0] + (int) Math.round((double) (pair[2] - pair[0]) * b / steps);
                int cz = steps == 0 ? pair[1]
                        : pair[1] + (int) Math.round((double) (pair[3] - pair[1]) * b / steps);
                if (b >= steps) registry.setPregenCursor(a + 1, 0, 0);
                else registry.setPregenCursor(a, b + 1, 0);
                return new ChunkPos(cx, cz);
            }
            // Anelli e risorse condividono il perimetro quadrato.
            int minRadius = phase == CampRegistry.PREGEN_PHASE_RINGS
                    ? (NpcLifeConfig.pregenChunksPerCamp >= 9 ? 2 : 1)
                    : NpcLifeConfig.pregenRingMaxRadiusChunks + 1;
            int maxRadius = phase == CampRegistry.PREGEN_PHASE_RINGS
                    ? NpcLifeConfig.pregenRingMaxRadiusChunks
                    : NpcLifeConfig.pregenResourceMaxRadiusChunks;
            if (a == 0) {
                a = minRadius;
                b = 0;
                c = 0;
                registry.setPregenCursor(a, b, c);
            }
            if (a > maxRadius) return null;
            if (b >= camps.size()) {
                registry.setPregenCursor(a + 1, 0, 0);
                continue;
            }
            int perimeter = 8 * a;
            if (c >= perimeter) {
                registry.setPregenCursor(a, b + 1, 0);
                continue;
            }
            int[] offset = perimeterOffset(a, c);
            // Avanza il cursore prima di restituire (vedi tickPregenQueue).
            if (c + 1 >= perimeter) registry.setPregenCursor(a, b + 1, 0);
            else registry.setPregenCursor(a, b, c + 1);
            // Risorse sparse: un chunk ogni due sul perimetro.
            if (phase == CampRegistry.PREGEN_PHASE_RESOURCES
                    && (((offset[0] + offset[1]) & 1) != 0)) {
                continue;
            }
            CampRegistry.Camp camp = camps.get(b);
            return new ChunkPos((camp.center.getX() >> 4) + offset[0],
                    (camp.center.getZ() >> 4) + offset[1]);
        }
        return null; // guardia anti-loop: si riprova il tick dopo
    }

    /** Offset (dx,dz) dell'indice i sul perimetro quadrato di raggio r. */
    private static int[] perimeterOffset(int r, int i) {
        if (i < 2 * r) return new int[] {-r + i, -r};
        if (i < 4 * r) return new int[] {r, -r + (i - 2 * r)};
        if (i < 6 * r) return new int[] {r - (i - 4 * r), r};
        return new int[] {-r, r - (i - 6 * r)};
    }

    /**
     * Coppie di collegamenti (chunk x1,z1,x2,z2): albero di copertura
     * minimo tra i campi pre-generati e lo spawn, deterministico
     * (pareggi per indice). Pochi collegamenti, niente ragnatela.
     */
    private static List<int[]> pregenLinkPairs(ServerLevel level, List<CampRegistry.Camp> camps) {
        List<int[]> nodes = new ArrayList<>();
        BlockPos spawn = level.getSharedSpawnPos();
        nodes.add(new int[] {spawn.getX() >> 4, spawn.getZ() >> 4});
        for (CampRegistry.Camp camp : camps) {
            nodes.add(new int[] {camp.center.getX() >> 4, camp.center.getZ() >> 4});
        }
        List<int[]> pairs = new ArrayList<>();
        boolean[] inTree = new boolean[nodes.size()];
        inTree[0] = true;
        for (int added = 1; added < nodes.size(); added++) {
            long bestDist = Long.MAX_VALUE;
            int bestFrom = -1;
            int bestTo = -1;
            for (int from = 0; from < nodes.size(); from++) {
                if (!inTree[from]) continue;
                for (int to = 0; to < nodes.size(); to++) {
                    if (inTree[to]) continue;
                    long dx = nodes.get(from)[0] - nodes.get(to)[0];
                    long dz = nodes.get(from)[1] - nodes.get(to)[1];
                    long dist = dx * dx + dz * dz;
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestFrom = from;
                        bestTo = to;
                    }
                }
            }
            if (bestTo < 0) break;
            inTree[bestTo] = true;
            pairs.add(new int[] {nodes.get(bestFrom)[0], nodes.get(bestFrom)[1],
                    nodes.get(bestTo)[0], nodes.get(bestTo)[1]});
        }
        return pairs;
    }

    private static List<CampRegistry.Camp> pregeneratedCampsSorted(CampRegistry registry) {
        List<CampRegistry.Camp> camps = new ArrayList<>();
        for (CampRegistry.Camp camp : registry.camps()) {
            if (camp.pregenerated) camps.add(camp);
        }
        camps.sort(Comparator.comparingLong((CampRegistry.Camp camp) -> camp.createdGameTime)
                .thenComparingInt(camp -> camp.center.getX())
                .thenComparingInt(camp -> camp.center.getZ()));
        return camps;
    }

    // ---------- Watchdog, pacing adattivo, disco/memoria ----------

    /**
     * Controllo disco (volume del mondo) e memoria critica sostenuta.
     * Ritorna false se la sessione va messa in pausa persistita
     * (disco sotto soglia o memoria critica da >30s): si riparte solo
     * con /npc pregen resume dopo aver risolto. Avvisa anche se il
     * disco libero non copre stima piano + riserva.
     */
    private static boolean checkPregenDiskAndMemory(MinecraftServer server, ServerLevel level,
                                                    CampRegistry registry) {
        if (ServerWatchdog.memoryCriticalTicks() > 600) {
            registry.setPregenPaused(true);
            announcePregen(server, "Pre-generazione messa in PAUSA dal watchdog: memoria quasi "
                    + "esaurita (" + Math.round(ServerWatchdog.memoryUsedRatio() * 100) + "% usata). "
                    + "Mondo giocabile con quanto generato; libera RAM/assegna piu' memoria "
                    + "a Minecraft, poi /npc pregen resume.");
            savePregenState(level);
            return false;
        }
        if (tickCounter - pregenLastDiskCheckTick < 600 && pregenFreeDiskMb >= 0) return true;
        pregenLastDiskCheckTick = tickCounter;
        try {
            Path worldPath = server.getWorldPath(LevelResource.ROOT);
            long usable = Files.getFileStore(worldPath).getUsableSpace();
            pregenFreeDiskMb = usable / (1024 * 1024); // 0 = disco pieno vero: pausa sotto
        } catch (Exception e) {
            // Disco non leggibile: fail-closed, niente nuove richieste finche
            // non torna leggibile (mondo resta giocabile).
            NpcLifeMod.LOGGER.debug("NPC Life pregen: spazio disco non leggibile, richieste sospese", e);
            pregenFreeDiskMb = -1;
            return false;
        }
        if (pregenFreeDiskMb >= 0 && pregenFreeDiskMb < NpcLifeConfig.pregenMinFreeDiskMb) {
            registry.setPregenPaused(true);
            announcePregen(server, "Pre-generazione messa in PAUSA: disco libero " + pregenFreeDiskMb
                    + " MB sotto la soglia di sicurezza " + NpcLifeConfig.pregenMinFreeDiskMb
                    + " MB. Mondo giocabile con quanto generato; libera spazio, "
                    + "poi /npc pregen resume.");
            savePregenState(level);
            return false;
        }
        long planChunks = estimatePregenPlanChunks(registry);
        long estimateHighMb = Math.round(planChunks * 0.04);
        if (!pregenDiskWarned && pregenFreeDiskMb >= 0
                && pregenFreeDiskMb < NpcLifeConfig.pregenMinFreeDiskMb + estimateHighMb) {
            pregenDiskWarned = true;
            announcePregen(server, "Attenzione disco: liberi " + pregenFreeDiskMb + " MB, piano "
                    + "pregen residuo stimato ~" + diskEstimateText(planChunks)
                    + " piu' riserva " + NpcLifeConfig.pregenMinFreeDiskMb
                    + " MB: la generazione si fermera' da sola sotto soglia.");
        }
        return true;
    }

    /** Stima prudente chunk del piano residuo dalla fase corrente. */
    private static long estimatePregenPlanChunks(CampRegistry registry) {
        int camps = Math.max(registry.pregeneratedCount(), 1);
        long total = 0;
        int phase = registry.pregenPhase();
        if (phase <= CampRegistry.PREGEN_PHASE_CAMPS) {
            total += (long) Math.max(0, NpcLifeConfig.pregenCamps - registry.pregeneratedCount())
                    * NpcLifeConfig.pregenChunksPerCamp;
        }
        if (phase <= CampRegistry.PREGEN_PHASE_RINGS) {
            for (int r = 2; r <= NpcLifeConfig.pregenRingMaxRadiusChunks; r++) {
                total += 8L * r * camps;
            }
        }
        if (phase <= CampRegistry.PREGEN_PHASE_LINKS) {
            total += 40L * camps; // collegamenti MST: ordine di grandezza
        }
        if (phase <= CampRegistry.PREGEN_PHASE_RESOURCES) {
            for (int r = NpcLifeConfig.pregenRingMaxRadiusChunks + 1;
                 r <= NpcLifeConfig.pregenResourceMaxRadiusChunks; r++) {
                total += 4L * r * camps; // perimetro sparso: meta' chunk
            }
        }
        long capRemaining = Math.max(0,
                NpcLifeConfig.pregenMaxTotalChunks - registry.pregenChunksRequested());
        return Math.min(total, capRemaining);
    }

    /** Stima disco: chunk pieno + dipendenze ~20-40 KB effettivi. */
    private static String diskEstimateText(long chunks) {
        return String.format(Locale.ROOT, "%.0f-%.0f MB", chunks * 0.02, chunks * 0.04);
    }

    private static void recordPregenCompletion(ChunkPos chunk) {
        pregenCompletionTicks.addLast(tickCounter);
        while (!pregenCompletionTicks.isEmpty()
                && tickCounter - pregenCompletionTicks.peekFirst() > 1200) {
            pregenCompletionTicks.removeFirst();
        }
        pregenDoneThisRun.add(ChunkPos.asLong(chunk.x, chunk.z));
    }

    /** Velocita' misurata chunk/minuto (ultimo minuto, scalata all'inizio). */
    private static double pregenChunksPerMinute() {
        while (!pregenCompletionTicks.isEmpty()
                && tickCounter - pregenCompletionTicks.peekFirst() > 1200) {
            pregenCompletionTicks.removeFirst();
        }
        if (pregenCompletionTicks.isEmpty()) return 0;
        long spanTicks = Math.max(200, tickCounter - pregenCompletionTicks.peekFirst());
        return pregenCompletionTicks.size() * 1200.0 / spanTicks;
    }

    /**
     * Raggio anelli raggiungibile col budget residuo alla velocita'
     * misurata (o 150 chunk/min assunti prima della misura): adatta
     * le aspettative/stime alla macchina vera, in log/chat/status.
     */
    private static int projectedRingRadiusChunks(CampRegistry registry) {
        double speed = pregenChunksPerMinute();
        if (speed <= 0) speed = 150;
        long budgetSeconds = (long) NpcLifeConfig.pregenBudgetMinutes * 60L;
        double remainingMinutes = Math.max(0,
                budgetSeconds - registry.pregenBudgetUsedSeconds()) / 60.0;
        long affordable = (long) (speed * remainingMinutes);
        if (registry.pregenPhase() <= CampRegistry.PREGEN_PHASE_CAMPS) {
            affordable -= (long) Math.max(0,
                    NpcLifeConfig.pregenCamps - registry.pregeneratedCount())
                    * NpcLifeConfig.pregenChunksPerCamp;
        }
        int camps = Math.max(1, registry.pregeneratedCount());
        int radius = 1;
        long cumulative = 0;
        for (int r = 2; r <= NpcLifeConfig.pregenRingMaxRadiusChunks; r++) {
            cumulative += 8L * r * camps;
            if (cumulative <= affordable) radius = r;
            else break;
        }
        return radius;
    }

    // ---------- Bossbar, messaggi, comandi ----------

    private static void updatePregenBossbar(MinecraftServer server, CampRegistry registry) {
        if (!NpcLifeConfig.pregenBossbar) return;
        if (pregenBossbar == null) {
            pregenBossbar = new ServerBossEvent(Component.literal("Pre-generazione NPC Life"),
                    BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.PROGRESS);
        }
        long budgetSeconds = Math.max(1, (long) NpcLifeConfig.pregenBudgetMinutes * 60L);
        double fraction = Math.min(1.0,
                (double) registry.pregenBudgetUsedSeconds() / (double) budgetSeconds);
        long remainingSeconds = Math.max(0, budgetSeconds - registry.pregenBudgetUsedSeconds());
        if (Math.abs(pregenBossbar.getProgress() - (float) fraction) > 0.001f) {
            pregenBossbar.setProgress((float) fraction);
        }
        String bossbarName = String.format(Locale.ROOT,
                "Pre-generazione %s: %.0f%% budget, ~%d min rimasti, %.0f chunk/min, %d chunk",
                pregenPhaseName(registry.pregenPhase()), fraction * 100,
                remainingSeconds / 60, pregenChunksPerMinute(),
                registry.pregenChunksRequested());
        if (!bossbarName.equals(lastPregenBossbarName)) {
            lastPregenBossbarName = bossbarName;
            pregenBossbar.setName(Component.literal(bossbarName));
        }
        // Aggiungi chi e' online, rimuovi chi e' uscito.
        List<ServerPlayer> online = server.getPlayerList().getPlayers();
        Set<ServerPlayer> onlineSet = new HashSet<>(online);
        for (ServerPlayer player : new ArrayList<>(pregenBossbar.getPlayers())) {
            if (!onlineSet.contains(player)) pregenBossbar.removePlayer(player);
        }
        for (ServerPlayer player : online) {
            if (!pregenBossbar.getPlayers().contains(player)) pregenBossbar.addPlayer(player);
        }
        pregenBossbar.setVisible(true);
    }

    private static void hidePregenBossbar() {
        if (pregenBossbar != null) {
            lastPregenBossbarName = null;
            pregenBossbar.removeAllPlayers();
            pregenBossbar.setVisible(false);
            pregenBossbar = null;
        }
    }

    /** Log + chat agli operatori (permesso 2): mai spam a tutti. */
    private static void announcePregen(MinecraftServer server, String message) {
        NpcLifeMod.LOGGER.info("NPC Life pregen: {}", message);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.createCommandSourceStack().hasPermission(2)) {
                player.sendSystemMessage(Component.literal("[NPC Life] " + message));
            }
        }
    }

    /** Salva subito lo stato pregen (file piccolo del registro). */
    private static void savePregenState(ServerLevel level) {
        try {
            level.getDataStorage().save();
        } catch (RuntimeException e) {
            NpcLifeMod.LOGGER.warn("NPC Life pregen: salvataggio stato non riuscito "
                    + "(riprovo al prossimo giro)", e);
        }
    }

    /**
     * Rilascia ticket candidato + coda: i chunk si scaricano/salvano.
     * Il candidato campo resta sospeso in memoria (alla ripresa si
     * ri-richiedono i suoi chunk, gia' generati = solo caricamento,
     * e il controllo finale riverifica il posto): stop/resume non
     * spreca tentativi ne' cambia campo. Dopo un riavvio il candidato
     * si riparte da zero, ma tentativi/budget/cursore sono persistiti.
     */
    private static void releaseAllPregenTickets(ServerLevel level) {
        if (pregenCandidate != null) {
            releasePregenTickets(level, pregenCandidate);
            pregenCandidate.pendingChunk = null;
            pregenCandidate.nextChunkIndex = 0;
        }
        for (long packed : pregenInFlight.keySet()) {
            ChunkPos chunk = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
            level.getChunkSource().removeRegionTicket(PREGEN_TICKET, chunk, 0, chunk);
        }
        pregenInFlight.clear();
    }

    private static String pregenStatusText(MinecraftServer server, CampRegistry registry) {
        long budgetSeconds = (long) NpcLifeConfig.pregenBudgetMinutes * 60L;
        long used = registry.pregenBudgetUsedSeconds();
        double percent = budgetSeconds > 0 ? Math.min(100, used * 100.0 / budgetSeconds) : 100;
        int projectedRadius = projectedRingRadiusChunks(registry);
        return String.format(Locale.ROOT,
                "Pre-generazione: fase %s%s, budget %.0f%% (%ds/%ds, ~%d min rimasti), "
                        + "campi %d/%d, chunk richiesti %d/%d (stima disco totale %s), "
                        + "velocita' ~%.0f chunk/min, raggio anelli stimato col budget residuo "
                        + "~%d chunk (%d blocchi), periodo tick ~%.0f ms, memoria %d%%, "
                        + "disco libero %s, watchdog livello %d, preset %s.",
                pregenPhaseName(registry.pregenPhase()),
                registry.pregenPaused() ? " (IN PAUSA)" : "",
                percent, used, budgetSeconds, Math.max(0, budgetSeconds - used) / 60,
                registry.pregeneratedCount(), NpcLifeConfig.pregenCamps,
                registry.pregenChunksRequested(), NpcLifeConfig.pregenMaxTotalChunks,
                diskEstimateText(registry.pregenChunksRequested()),
                pregenChunksPerMinute(), projectedRadius, projectedRadius * 16,
                ServerWatchdog.tickPeriodEmaMs(), Math.round(ServerWatchdog.memoryUsedRatio() * 100),
                pregenFreeDiskMb >= 0 ? pregenFreeDiskMb + " MB" : "ignoto",
                ServerWatchdog.level(), NpcLifeConfig.resolvedHardwarePreset);
    }

    /** /npc pregen stop: interrompe sempre, stato persistito in pausa. */
    public static String pregenStop(MinecraftServer server) {
        ServerLevel level = server.overworld();
        CampRegistry registry = CampRegistry.get(level);
        registry.setPregenPaused(true);
        releaseAllPregenTickets(level);
        hidePregenBossbar();
        pregenLastActiveNanos = 0;
        savePregenState(level);
        String message = "Pre-generazione interrotta e messa in pausa (fase "
                + pregenPhaseName(registry.pregenPhase()) + ", "
                + registry.pregenChunksRequested() + " chunk richiesti). "
                + "Il mondo resta giocabile con quanto generato; "
                + "/npc pregen resume per riprendere da dove si era fermata.";
        NpcLifeMod.LOGGER.info("NPC Life pregen: {}", message);
        return message;
    }

    /**
     * /npc pregen resume: toglie la pausa; se il budget era esaurito
     * concede esplicitamente un nuovo budget (scelta utente). Non
     * supera mai il tetto assoluto chunk ne' la soglia disco: in quei
     * casi il watchdog la riferma e lo dice.
     */
    public static String pregenResume(MinecraftServer server) {
        ServerLevel level = server.overworld();
        CampRegistry registry = CampRegistry.get(level);
        if (registry.pregenPhase() == CampRegistry.PREGEN_PHASE_DONE
                && registry.pregeneratedCount() >= NpcLifeConfig.pregenCamps) {
            return "Pre-generazione gia' completata (" + registry.pregenChunksRequested()
                    + " chunk richiesti). Per generare di piu' alza pregenCamps/anelli/budget "
                    + "in config (hardwarePreset=manuale) e riavvia.";
        }
        long budgetSeconds = (long) NpcLifeConfig.pregenBudgetMinutes * 60L;
        boolean newBudget = budgetSeconds > 0
                && registry.pregenBudgetUsedSeconds() >= budgetSeconds;
        if (newBudget) {
            registry.setPregenBudgetUsedSeconds(0);
            pregenBudgetAccumNanos = 0;
        }
        registry.setPregenPaused(false);
        pregenBudgetAnnounced = false;
        pregenCapAnnounced = false;
        pregenDiskWarned = false;
        pregenLastDiskCheckTick = tickCounter - 600;
        pregenFreeDiskMb = -1;
        ServerWatchdog.clearMemoryCritical();
        savePregenState(level);
        String message = "Pre-generazione ripresa dalla fase "
                + pregenPhaseName(registry.pregenPhase())
                + (newBudget ? " con un nuovo budget di " + NpcLifeConfig.pregenBudgetMinutes + " min" : "")
                + ". /npc pregen stop per interrompere, status per i dettagli.";
        NpcLifeMod.LOGGER.info("NPC Life pregen: {}", message);
        return message;
    }

    /** /npc pregen status: fotografia completa, anche da ferma. */
    public static String pregenStatus(MinecraftServer server) {
        CampRegistry registry = CampRegistry.get(server.overworld());
        return pregenStatusText(server, registry)
                + " Hardware (solo locale): " + NpcLifeConfig.hardwareScanSummary + ".";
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
        if (!buildSmallCamp(level, spot)) {
            abortPregenCandidate(level,
                    "sito non costruibile in sicurezza (footprint bloccato/pendenza)");
            return;
        }
        CampRegistry.Camp camp = registry.addCamp(spot, level.getGameTime(), true);
        if (camp == null) {
            abortPregenCandidate(level, "registro campi pieno");
            return;
        }
        spawnCampNpcs(level, spot, true);
        registerGate(level, registry, camp, spot);
        CultureService.onCampFounded(level, camp); // cultura anche pre-scoperta
        releasePregenTickets(level, candidate);
        pregenCandidate = null;
        pregenNextChunkTick = tickCounter + ServerWatchdog.effectivePregenIntervalTicks();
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
        pregenNextChunkTick = tickCounter + ServerWatchdog.effectivePregenIntervalTicks();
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
        if (!level.hasChunk(x >> 4, z >> 4)) return null;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos pos = new BlockPos(x, y, z);
        // Suolo naturale qualsiasi (anche roccia affiorante, terracotta,
        // fango) o acqua bassa con fondo naturale: la preparazione terreno
        // livella/riempie. Erba alta/fiori/neve al centro sono rimovibili,
        // non un motivo di rifiuto; niente canSeeSky: sotto una chioma si
        // pulisce il footprint (richiesta Alex: rimuovere cio' che blocca).
        BlockState ground = level.getBlockState(pos.below());
        boolean goodGround = isNaturalSupport(ground)
                || (ground.getFluidState().isSource()
                        && ground.is(Blocks.WATER) && shallowWaterBottom(level, pos.below()) != null);
        if (!goodGround) return null;
        if (!isFreeOrClearable(level.getBlockState(pos))
                || !isFreeOrClearable(level.getBlockState(pos.above()))) return null;
        // Pendenza dolce: angoli entro 3 blocchi di altezza.
        for (int[] c : SLOPE_CORNERS) {
            if (requireNeighborChunks) {
                if (!level.hasChunk((x + c[0]) >> 4, (z + c[1]) >> 4)) return null;
            } else if (((x + c[0]) >> 4) != (x >> 4) || ((z + c[1]) >> 4) != (z >> 4)) {
                return null; // angolo fuori dal chunk centrale: non valutabile senza generare
            }
            int cy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + c[0], z + c[1]);
            if (Math.abs(cy - y) > 5) return null; // oltre: pendenza estrema
        }
        // Niente requisito chunk footprint qui: il comando esplicito li
        // carica prima di costruire (ensureFootprintChunksLoaded), la
        // fondazione naturale prova il candidato successivo se mancano.
        if (hasArtificialNear(level, pos, exemptCenter)) return null;
        return pos;
    }

    private static boolean hasArtificialNear(ServerLevel level, BlockPos center, BlockPos exemptCenter) {
        int radius = 9;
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
                for (int dy = -2; dy <= 5; dy++) {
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

    // Cache classificazione per tipo di blocco: le ~55 is() si pagano una
    // volta per Block, non per ogni cella scansionata. Tag e blocchi sono
    // statici a datapack caricato; stessa predicate, stesso risultato.
    private static final Map<net.minecraft.world.level.block.Block, Boolean> ARTIFICIAL_CACHE =
            new IdentityHashMap<>();

    /** Blocchi che in superficie significano "qui vive/costruisce qualcuno". */
    private static boolean isArtificial(BlockState state) {
        Boolean cached = ARTIFICIAL_CACHE.get(state.getBlock());
        if (cached != null) return cached;
        boolean result = isArtificialUncached(state);
        ARTIFICIAL_CACHE.put(state.getBlock(), result);
        return result;
    }

    private static boolean isArtificialUncached(BlockState state) {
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

    /** Quota superficie (puo' essere negativa: superflat y=-60), o MIN_VALUE se chunk assente. */
    private static int groundY(ServerLevel level, int x, int z) {
        return level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }

    // ================= Costruzione campo: validata, tutto-o-niente =================
    // Playtest (foto): restava solo lana/lastre galleggianti. Cause nel
    // vecchio codice: (1) placeIfAir accettava solo aria, ma groundY
    // (MOTION_BLOCKING_NO_LEAVES) punta alla cella occupata da erba
    // alta/fiori: muri, letti e recinto venivano saltati in silenzio,
    // mentre lana a y+1 e lastre a y+2 trovavano aria e restavano sospese;
    // (2) groundY veniva ricalcolato DOPO aver piazzato le assi, quindi
    // lana e tetto perimetrale salivano di livello a ogni passaggio
    // (tetto fino a y0+5) anche su terreno pulito; (3) il controllo
    // pendenza |y-centro|<=3 valeva solo per placeAtGround, non per
    // lana/tetto/letti/porta/lanterne, sospesi sulle pendenze. In piu' la
    // testa dei letti cadeva dentro il muro nord e il FACING era invertito
    // rispetto alla testa: letti a meta' destinati a sparire.
    // Ora: si fotografa la quota base di ogni colonna PRIMA di piazzare
    // qualsiasi blocco, si valida l'intero footprint senza toccare il
    // mondo (solo piante sostituibili naturali rimovibili, mai blocchi
    // artificiali, block entity, fluidi, tronchi o foglie), si livella con
    // fondamenta/rimozione di solo terreno naturale morbido, e si costruisce
    // con il tetto per ultimo. Se il sito non e' costruibile in sicurezza
    // non si piazza niente e il chiamante cerca un altro sito (fallback
    // pulito: niente campo registrato, niente NPC, niente tetti sospesi).
    // Se un piazzamento o la verifica finale falliscono, rollback completo
    // agli stati originali. Costo: ~120 colonne una tantum alla fondazione,
    // zero costo per tick, nessun catch-up.

    /** Un blocco pianificato: posizione e quota fotografate prima di piazzare. */
    private record CampPlacement(BlockPos pos, BlockState state) {}

    /** Piano completo del campo, costruito senza modificare il mondo. */
    private static final class CampPlan {
        /** Stato originale di ogni cella toccata, per il rollback. */
        final Map<BlockPos, BlockState> originals = new LinkedHashMap<>();
        /** Celle di vegetazione sostituibile da rimuovere prima di costruire. */
        final Set<BlockPos> clearCells = new LinkedHashSet<>();
        /** Livellamento: fondamenta, pavimento capanna, rimozione rilievi. */
        final List<CampPlacement> groundWork = new ArrayList<>();
        /** Struttura in ordine di piazzamento: il tetto e' sempre in coda. */
        final List<CampPlacement> structure = new ArrayList<>();
        /** Celle struttura gia' pianificate: doppioni = errore di progetto. */
        final Set<BlockPos> plannedCells = new HashSet<>();
        /** Erba da convertire in sentiero solo a campo verificato completo. */
        final Set<BlockPos> pathGround = new LinkedHashSet<>();
        String failure = null;

        boolean fail(String reason) {
            if (failure == null) failure = reason;
            return false;
        }

        void touch(ServerLevel level, BlockPos pos) {
            originals.putIfAbsent(pos.immutable(), level.getBlockState(pos));
        }
    }

    /**
     * Accampamento appena cominciato ma vero e completo: falo' centrale con
     * sedili a distanza di sicurezza, capanna chiusa a nord (muri assi/lana,
     * porta vera a sud, due letti interi, cassa, tetto a lastre), recinto
     * completo con cancello a sud che segue il terreno, tavolo, calderone,
     * lanterne su pali, sentiero. Ritorna false senza toccare il mondo se il
     * footprint non e' costruibile in sicurezza: il chiamante non deve
     * registrare il campo ne' spawnare NPC, deve cercare un altro sito.
     */
    private static boolean buildSmallCamp(ServerLevel level, BlockPos center) {
        int baseY = center.getY();
        CampPlan plan = new CampPlan();
        if (!planHut(level, plan, center, baseY)
                || !planCampCore(level, plan, center, baseY)
                || !planFence(level, plan, center, baseY)
                || !planHutRoof(level, plan, center, baseY)) {
            lastBuildFailure = plan.failure;
            NpcLifeMod.LOGGER.debug(
                    "NPC Life: sito campo {} rifiutato prima di costruire ({})",
                    center.toShortString(), plan.failure);
            return false;
        }
        planCampPath(level, plan, center, baseY); // cosmetico: mai bloccante
        if (!executeCampPlan(level, plan, center)) {
            lastBuildFailure = "esecuzione/rollback";
            return false;
        }
        CampResources.ensureEssentialResources(level, center);
        for (BlockPos ground : plan.pathGround) {
            if (level.hasChunkAt(ground)
                    && level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) {
                level.setBlock(ground, Blocks.DIRT_PATH.defaultBlockState(), 3);
            }
        }
        NpcLifeMod.LOGGER.debug(
                "NPC Life: campo costruito completo a {} ({} blocchi struttura, {} piante rimosse)",
                center.toShortString(), plan.structure.size(), plan.clearCells.size());
        return true;
    }

    /** Capanna 5x4 a nord (dx -2..2, dz -6..-3): pavimento, muri, porta, letti, cassa. */
    private static boolean planHut(ServerLevel level, CampPlan plan, BlockPos center, int baseY) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -6; dz <= -3; dz++) {
                if (!planFlatColumn(level, plan, center.getX() + dx, center.getZ() + dz,
                        baseY, true, baseY + 6)) return false;
            }
        }
        // Muri bassi in assi su tutto il perimetro, porta a sud (0,-3).
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -6; dz <= -3; dz++) {
                if (!isHutWall(dx, dz)) continue;
                if (!planStructure(level, plan,
                        new BlockPos(center.getX() + dx, baseY, center.getZ() + dz),
                        Blocks.OAK_PLANKS.defaultBlockState())) return false;
            }
        }
        // Porta vera apribile dagli NPC (pathfinding porte gia' attivo).
        BlockPos door = new BlockPos(center.getX(), baseY, center.getZ() - 3);
        if (!planStructure(level, plan, door, Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER))) return false;
        if (!planStructure(level, plan, door.above(), Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))) return false;
        // Due letti interi lungo le pareti laterali, corridoio centrale libero.
        if (!planBed(level, plan, center, baseY, -1)) return false;
        if (!planBed(level, plan, center, baseY, 1)) return false;
        if (!planStructure(level, plan,
                new BlockPos(center.getX(), baseY, center.getZ() - 5),
                Blocks.CHEST.defaultBlockState())) return false;
        // Muri alti in lana bianca: stessa quota fotografata, mai ricalcolata.
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -6; dz <= -3; dz++) {
                if (!isHutWall(dx, dz)) continue;
                if (!planStructure(level, plan,
                        new BlockPos(center.getX() + dx, baseY + 1, center.getZ() + dz),
                        Blocks.WHITE_WOOL.defaultBlockState())) return false;
            }
        }
        return true;
    }

    private static boolean isHutWall(int dx, int dz) {
        boolean perimeter = dx == -2 || dx == 2 || dz == -6 || dz == -3;
        boolean door = dx == 0 && dz == -3;
        return perimeter && !door;
    }

    /** Tetto a lastre pianificato per ultimo: mai senza muri sotto. */
    private static boolean planHutRoof(ServerLevel level, CampPlan plan, BlockPos center, int baseY) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -6; dz <= -3; dz++) {
                if (!planStructure(level, plan,
                        new BlockPos(center.getX() + dx, baseY + 2, center.getZ() + dz),
                        Blocks.OAK_SLAB.defaultBlockState())) return false;
            }
        }
        return true;
    }

    /** Letto intero: piede a dz=-4, testa a dz=-5, FACING verso la testa (nord). */
    private static boolean planBed(ServerLevel level, CampPlan plan, BlockPos center,
                                   int baseY, int dx) {
        BlockState foot = Blocks.WHITE_BED.defaultBlockState()
                .setValue(BedBlock.PART, BedPart.FOOT)
                .setValue(BedBlock.FACING, Direction.NORTH);
        BlockState head = Blocks.WHITE_BED.defaultBlockState()
                .setValue(BedBlock.PART, BedPart.HEAD)
                .setValue(BedBlock.FACING, Direction.NORTH);
        return planStructure(level, plan,
                        new BlockPos(center.getX() + dx, baseY, center.getZ() - 4), foot)
                && planStructure(level, plan,
                        new BlockPos(center.getX() + dx, baseY, center.getZ() - 5), head);
    }

    /** Falo', sedili, stazioni di lavoro e pali lanterna: quota piatta baseY. */
    private static boolean planCampCore(ServerLevel level, CampPlan plan, BlockPos center, int baseY) {
        int[][] columns = {{0, 0}, {2, 0}, {-2, 0}, {0, 2},
                {3, 2}, {3, -2}, {-3, -4}, {-3, 2}, {3, -3}};
        for (int[] c : columns) {
            if (!planFlatColumn(level, plan, center.getX() + c[0], center.getZ() + c[1],
                    baseY, false, baseY + 5)) return false;
        }
        if (!planAt(level, plan, center, 0, 0, baseY,
                Blocks.CAMPFIRE.defaultBlockState())) return false;
        // Sedili-tronco a 2 blocchi dal fuoco; a nord la porta resta libera.
        if (!planAt(level, plan, center, 2, 0, baseY,
                Blocks.OAK_LOG.defaultBlockState())) return false;
        if (!planAt(level, plan, center, -2, 0, baseY,
                Blocks.OAK_LOG.defaultBlockState())) return false;
        if (!planAt(level, plan, center, 0, 2, baseY,
                Blocks.OAK_LOG.defaultBlockState())) return false;
        if (!planAt(level, plan, center, 3, 2, baseY,
                Blocks.CRAFTING_TABLE.defaultBlockState())) return false;
        if (!planAt(level, plan, center, 3, -2, baseY,
                Blocks.CAULDRON.defaultBlockState())) return false;
        if (!planAt(level, plan, center, -3, -4, baseY,
                Blocks.HAY_BLOCK.defaultBlockState())) return false;
        // Pali in tronco (supporto pieno per la lanterna, non steccato).
        if (!planAt(level, plan, center, -3, 2, baseY,
                Blocks.OAK_LOG.defaultBlockState())) return false;
        if (!planAt(level, plan, center, -3, 2, baseY + 1,
                Blocks.LANTERN.defaultBlockState())) return false;
        if (!planAt(level, plan, center, 3, -3, baseY,
                Blocks.OAK_LOG.defaultBlockState())) return false;
        if (!planAt(level, plan, center, 3, -3, baseY + 1,
                Blocks.LANTERN.defaultBlockState())) return false;
        return true;
    }

    private static boolean planAt(ServerLevel level, CampPlan plan, BlockPos center,
                                  int dx, int dz, int y, BlockState state) {
        return planStructure(level, plan,
                new BlockPos(center.getX() + dx, y, center.getZ() + dz), state);
    }

    /**
     * Recinto completo raggio 7 con cancello a sud. Ogni colonna usa la
     * propria quota terreno fotografata prima di costruire (segue la
     * pendenza come i villaggi vanilla), ma con gli stessi controlli per
     * ogni cella: supporto naturale, cella libera o pianta sostituibile,
     * quota entro 3 dal centro e salto massimo di 1 tra colonne adiacenti
     * (oltre, resterebbe un varco: sito rifiutato, niente recinto bucato).
     */
    private static boolean planFence(ServerLevel level, CampPlan plan, BlockPos center, int baseY) {
        List<int[]> perimeter = new ArrayList<>(56);
        for (int d = -7; d <= 7; d++) perimeter.add(new int[]{d, -7});
        for (int d = -6; d <= 7; d++) perimeter.add(new int[]{7, d});
        for (int d = 6; d >= -7; d--) perimeter.add(new int[]{d, 7});
        for (int d = 6; d >= -6; d--) perimeter.add(new int[]{-7, d});
        int prevY = Integer.MIN_VALUE;
        for (int[] c : perimeter) {
            boolean gate = c[0] == 0 && c[1] == 7;
            int y = planFenceColumn(level, plan, center.getX() + c[0], center.getZ() + c[1],
                    baseY, prevY, gate ? Blocks.OAK_FENCE_GATE.defaultBlockState()
                            : Blocks.OAK_FENCE.defaultBlockState());
            if (y == Integer.MIN_VALUE) return false;
            prevY = y;
        }
        return true;
    }

    /**
     * Colonna recinto: la quota segue il terreno ma viene livellata verso
     * il vicino (salto massimo 1) riempiendo buche/acqua bassa o tagliando
     * rilievi naturali, invece di rifiutare il sito per un gradino.
     * Ritorna la quota scelta, o Integer.MIN_VALUE se impossibile
     * (acqua profonda, artificiale, pendenza estrema).
     */
    private static int planFenceColumn(ServerLevel level, CampPlan plan, int x, int z,
                                       int centerY, int prevY, BlockState state) {
        int surfaceY = groundY(level, x, z);
        if (surfaceY == Integer.MIN_VALUE) {
            plan.fail("chunk recinto non caricato a " + x + "," + z);
            return Integer.MIN_VALUE;
        }
        int y = Math.max(centerY - 4, Math.min(centerY + 4, surfaceY));
        if (prevY != Integer.MIN_VALUE) {
            y = Math.max(prevY - 1, Math.min(prevY + 1, y));
        }
        if (!planFlatColumn(level, plan, x, z, y, false, y + 3)) {
            return Integer.MIN_VALUE;
        }
        if (!planStructure(level, plan, new BlockPos(x, y, z), state)) {
            return Integer.MIN_VALUE;
        }
        return y;
    }

    /**
     * Prepara una colonna a quota piatta baseY senza toccare il mondo:
     * fotografa la superficie, rifiuta pendenze oltre 2, supporti non
     * naturali/artificiali e rilievi non livellabili; pianifica fondamenta
     * in terra nelle buche, rimozione di solo terreno naturale morbido sui
     * rilievi, pavimento in assi per la capanna e pulizia delle piante
     * sostituibili nel volume di costruzione.
     */
    private static boolean planFlatColumn(ServerLevel level, CampPlan plan, int x, int z,
                                          int baseY, boolean plankFloor, int clearTopY) {
        int surfaceY = groundY(level, x, z);
        if (surfaceY == Integer.MIN_VALUE) return plan.fail("chunk non caricato a " + x + "," + z);
        if (Math.abs(surfaceY - baseY) > 4) {
            return plan.fail("pendenza eccessiva a " + x + "," + z
                    + " (superficie " + surfaceY + ", base " + baseY + ")");
        }
        if (surfaceY > baseY) {
            // Rilievo: si taglia dall'alto solo natura (terreno morbido,
            // roccia naturale non preziosa, piante/tronchi/foglie). Mai
            // artificiali, block entity, minerali o lava: sito rifiutato.
            for (int y = surfaceY - 1; y >= baseY; y--) {
                BlockPos cell = new BlockPos(x, y, z);
                BlockState current = level.getBlockState(cell);
                if (!isNaturalSupport(current) && !isClearableObstacle(current)) {
                    return plan.fail("rilievo non livellabile (" + current.getBlock()
                            + ") a " + cell.toShortString());
                }
                plan.touch(level, cell);
                plan.groundWork.add(new CampPlacement(cell.immutable(),
                        Blocks.AIR.defaultBlockState()));
            }
        }
        // Supporto sotto la quota base: se e' acqua bassa, aria (buca),
        // pianta o tronco, si cerca il fondo naturale entro 5 blocchi e si
        // riempie con terra (fondamenta). Acqua profonda/lava/artificiale
        // = sito impossibile, si prova un altro candidato.
        BlockPos support = new BlockPos(x, baseY - 1, z);
        BlockState supportState = level.getBlockState(support);
        if (!isNaturalSupport(supportState)) {
            BlockPos bottom = null;
            for (int y = baseY - 1; y >= baseY - 5; y--) {
                BlockState cell = level.getBlockState(new BlockPos(x, y, z));
                if (isNaturalSupport(cell)) { bottom = new BlockPos(x, y, z); break; }
                if (!cell.isAir() && !isClearableObstacle(cell)
                        && !(cell.is(Blocks.WATER) && !cell.getFluidState().isEmpty())) {
                    return plan.fail("supporto non naturale (" + cell.getBlock()
                            + ") a " + x + "," + y + "," + z);
                }
            }
            if (bottom == null) {
                return plan.fail("acqua profonda o buca senza fondo a " + x + "," + z);
            }
            for (int y = bottom.getY() + 1; y < baseY; y++) {
                BlockPos cell = new BlockPos(x, y, z);
                plan.touch(level, cell);
                BlockState fill = plankFloor && y == baseY - 1
                        ? Blocks.OAK_PLANKS.defaultBlockState()
                        : Blocks.DIRT.defaultBlockState();
                plan.groundWork.add(new CampPlacement(cell.immutable(), fill));
            }
        } else if (surfaceY <= baseY) {
            // Fondamenta nelle buche sopra il supporto naturale.
            for (int y = surfaceY; y < baseY; y++) {
                BlockPos cell = new BlockPos(x, y, z);
                BlockState current = level.getBlockState(cell);
                if (!current.isAir() && !isClearableObstacle(current)
                        && !current.is(Blocks.WATER)) {
                    return plan.fail("fondamenta bloccata da " + current.getBlock()
                            + " a " + cell.toShortString());
                }
                plan.touch(level, cell);
                BlockState fill = plankFloor && y == baseY - 1
                        ? Blocks.OAK_PLANKS.defaultBlockState()
                        : Blocks.DIRT.defaultBlockState();
                plan.groundWork.add(new CampPlacement(cell.immutable(), fill));
            }
            if (surfaceY == baseY && plankFloor) {
                plan.touch(level, support);
                plan.groundWork.add(new CampPlacement(support.immutable(),
                        Blocks.OAK_PLANKS.defaultBlockState()));
            }
        }
        if (plankFloor && surfaceY > baseY) {
            plan.touch(level, support);
            plan.groundWork.add(new CampPlacement(support.immutable(),
                    Blocks.OAK_PLANKS.defaultBlockState()));
        }
        clearVegetation(level, plan, x, z, baseY, clearTopY);
        return true;
    }

    /** Pianifica un blocco struttura: cella aria o pianta sostituibile, mai altro. */
    private static boolean planStructure(ServerLevel level, CampPlan plan,
                                         BlockPos pos, BlockState state) {
        if (!plan.plannedCells.add(pos.immutable())) {
            return plan.fail("cella pianificata due volte a " + pos.toShortString());
        }
        BlockState current = level.getBlockState(pos);
        if (!current.isAir() && !isClearableObstacle(current)) {
            return plan.fail("cella occupata da " + current.getBlock()
                    + " a " + pos.toShortString());
        }
        plan.touch(level, pos);
        if (isClearableObstacle(current)) plan.clearCells.add(pos.immutable());
        plan.structure.add(new CampPlacement(pos.immutable(), state));
        return true;
    }

    /** Segna per la rimozione le piante sostituibili in una colonna (volume campo). */
    private static void clearVegetation(ServerLevel level, CampPlan plan,
                                        int x, int z, int fromY, int toY) {
        for (int y = fromY; y <= toY; y++) {
            BlockPos cell = new BlockPos(x, y, z);
            if (level.hasChunkAt(cell) && isClearableObstacle(level.getBlockState(cell))) {
                plan.touch(level, cell);
                plan.clearCells.add(cell.immutable());
            }
        }
    }

    /**
     * Sentiero calpestato (anello intorno al falo' + via al cancello sud):
     * solo conversione erba->sentiero a campo verificato e pulizia delle
     * piante sul tracciato. Cosmetico: colonne strane vengono saltate,
     * mai rifiutano il sito e mai toccano blocchi non-erba.
     */
    private static void planCampPath(ServerLevel level, CampPlan plan, BlockPos center, int baseY) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                planPathColumn(level, plan, center.getX() + dx, center.getZ() + dz, baseY, true);
            }
        }
        for (int dz = 3; dz <= 7; dz++) {
            planPathColumn(level, plan, center.getX(), center.getZ() + dz, baseY, false);
        }
    }

    private static void planPathColumn(ServerLevel level, CampPlan plan, int x, int z,
                                       int baseY, boolean flatOnly) {
        int surfaceY = groundY(level, x, z);
        if (surfaceY == Integer.MIN_VALUE || Math.abs(surfaceY - baseY) > 3) return;
        if (flatOnly && surfaceY != baseY) return;
        BlockPos ground = new BlockPos(x, surfaceY - 1, z);
        if (!level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) return;
        plan.pathGround.add(ground.immutable());
        clearVegetation(level, plan, x, z, surfaceY, surfaceY + 1);
    }

    /**
     * Esegue il piano validato: pulizia vegetazione dall'alto (niente drop
     * dalle metà alte), livellamento, struttura con tetto in coda, verifica
     * blocco per blocco. Qualsiasi fallimento = rollback completo.
     */
    private static boolean executeCampPlan(ServerLevel level, CampPlan plan, BlockPos center) {
        List<BlockPos> clear = new ArrayList<>(plan.clearCells);
        clear.sort(Comparator.<BlockPos>comparingInt(p -> p.getY()).reversed());
        for (BlockPos pos : clear) {
            if (!level.getBlockState(pos).isAir()
                    && !level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3)) {
                return rollbackCampPlan(level, plan, center, "pulizia vegetazione fallita");
            }
        }
        for (CampPlacement work : plan.groundWork) {
            if (!level.setBlock(work.pos(), work.state(), 3)) {
                return rollbackCampPlan(level, plan, center, "livellamento fallito");
            }
        }
        for (CampPlacement placement : plan.structure) {
            if (!level.setBlock(placement.pos(), placement.state(), 3)) {
                return rollbackCampPlan(level, plan, center, "piazzamento fallito");
            }
        }
        for (CampPlacement placement : plan.structure) {
            if (level.getBlockState(placement.pos()).getBlock() != placement.state().getBlock()) {
                return rollbackCampPlan(level, plan, center,
                        "verifica completezza fallita a " + placement.pos().toShortString());
            }
        }
        return true;
    }

    /** Ripristina ogni cella toccata allo stato originale: fallback pulito. */
    private static boolean rollbackCampPlan(ServerLevel level, CampPlan plan,
                                            BlockPos center, String why) {
        NpcLifeMod.LOGGER.warn(
                "NPC Life: costruzione campo a {} annullata e ripristinata ({})",
                center.toShortString(), why);
        List<BlockPos> touched = new ArrayList<>(plan.originals.keySet());
        touched.sort(Comparator.<BlockPos>comparingInt(p -> p.getY()).reversed());
        for (BlockPos pos : touched) {
            if (level.hasChunkAt(pos)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
        touched.sort(Comparator.<BlockPos>comparingInt(p -> p.getY()));
        for (BlockPos pos : touched) {
            BlockState original = plan.originals.get(pos);
            if (!original.isAir() && level.hasChunkAt(pos)) {
                level.setBlock(pos, original, 3);
            }
        }
        return false;
    }

    /**
     * Piante naturali sostituibili rimovibili nel footprint: erba, fiori,
     * felci, arbusti naturali, neve sottile e simili. Mai coltivazioni,
     * mai blocchi artificiali, block entity o fluidi: tutto il resto
     * blocca la cella e fa rifiutare il sito invece di essere distrutto.
     */
    static boolean isClearablePlant(BlockState state) {
        if (state.isAir() || state.hasBlockEntity()
                || !state.getFluidState().isEmpty() || isArtificial(state)) {
            return false;
        }
        if (state.is(BlockTags.FLOWERS) && !state.is(BlockTags.LEAVES)) return true;
        if (state.is(BlockTags.SAPLINGS)) return true;
        Block block = state.getBlock();
        return block == Blocks.SHORT_GRASS || block == Blocks.TALL_GRASS
                || block == Blocks.FERN || block == Blocks.LARGE_FERN
                || block == Blocks.DEAD_BUSH || block == Blocks.SWEET_BERRY_BUSH
                || block == Blocks.AZALEA || block == Blocks.FLOWERING_AZALEA
                || block == Blocks.SNOW || block == Blocks.VINE
                || block == Blocks.GLOW_LICHEN || block == Blocks.MOSS_CARPET
                || block == Blocks.PINK_PETALS || block == Blocks.BROWN_MUSHROOM
                || block == Blocks.RED_MUSHROOM || block == Blocks.MANGROVE_PROPAGULE
                || block == Blocks.BAMBOO_SAPLING || block == Blocks.NETHER_SPROUTS
                || block == Blocks.WARPED_ROOTS || block == Blocks.CRIMSON_ROOTS
                || block == Blocks.HANGING_ROOTS || block == Blocks.SMALL_DRIPLEAF
                || block == Blocks.SPORE_BLOSSOM;
    }

    /**
     * Ostacolo naturale rimovibile nel footprint (richiesta Alex: rimuovere
     * intorno tutto cio' che blocca il campo e piazzarlo comunque): piante
     * sostituibili, foglie, tronchi naturali, canna/bambu'/cactus e simili.
     * Mai artificiali, block entity, coltivazioni, minerali/preziosi, lava:
     * quelli fanno rifiutare il sito, non vengono distrutti. Un tronco di
     * casa del giocatore e' protetto dalla scansione artificiali intorno
     * (assi/porte/vetro entro raggio 9 fanno scartare il candidato).
     */
    static boolean isClearableObstacle(BlockState state) {
        if (isClearablePlant(state)) return true;
        if (state.isAir() || state.hasBlockEntity()
                || !state.getFluidState().isEmpty() || isArtificial(state)) {
            return false;
        }
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) return true;
        Block block = state.getBlock();
        return block == Blocks.SUGAR_CANE || block == Blocks.BAMBOO
                || block == Blocks.CACTUS || block == Blocks.KELP
                || block == Blocks.KELP_PLANT || block == Blocks.SEAGRASS
                || block == Blocks.TALL_SEAGRASS || block == Blocks.LILY_PAD
                || block == Blocks.BIG_DRIPLEAF || block == Blocks.BIG_DRIPLEAF_STEM
                || block == Blocks.CAVE_VINES || block == Blocks.CAVE_VINES_PLANT
                || block == Blocks.TWISTING_VINES || block == Blocks.TWISTING_VINES_PLANT
                || block == Blocks.WEEPING_VINES || block == Blocks.WEEPING_VINES_PLANT;
    }

    private static boolean isFreeOrClearable(BlockState state) {
        return state.isAir() || isClearableObstacle(state);
    }

    /** Fondo naturale sotto acqua bassa (max 3 blocchi), o null se profonda. */
    private static BlockPos shallowWaterBottom(ServerLevel level, BlockPos waterCell) {
        for (int y = waterCell.getY(); y >= waterCell.getY() - 3; y--) {
            BlockPos cell = new BlockPos(waterCell.getX(), y, waterCell.getZ());
            BlockState state = level.getBlockState(cell);
            if (isNaturalSupport(state)) return cell;
            if (!state.is(Blocks.WATER)) return null;
        }
        return null;
    }

    /** Terreno naturale morbido livellabile (mai sentieri/campi coltivati). */
    private static boolean isNaturalSoftGround(BlockState state) {
        Block block = state.getBlock();
        return block == Blocks.GRASS_BLOCK || block == Blocks.DIRT
                || block == Blocks.COARSE_DIRT || block == Blocks.PODZOL
                || block == Blocks.MYCELIUM || block == Blocks.ROOTED_DIRT
                || block == Blocks.SAND || block == Blocks.RED_SAND
                || block == Blocks.GRAVEL || block == Blocks.MOSS_BLOCK
                || block == Blocks.MUD || block == Blocks.CLAY
                || block == Blocks.SNOW_BLOCK;
    }

    /**
     * Supporto naturale pieno sotto una struttura: allowlist esplicita, così
     * costruzioni del giocatore (assi, cemento, pietra lavorata, sentieri,
     * tronchi/foglie di alberi) fanno rifiutare il sito invece di essere
     * usate o distrutte.
     */
    static boolean isNaturalSupport(BlockState state) {
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || isArtificial(state)) {
            return false;
        }
        if (isNaturalSoftGround(state)) return true;
        Block block = state.getBlock();
        return block == Blocks.STONE || block == Blocks.ANDESITE
                || block == Blocks.DIORITE || block == Blocks.GRANITE
                || block == Blocks.TUFF || block == Blocks.DEEPSLATE
                || block == Blocks.CALCITE || block == Blocks.DRIPSTONE_BLOCK
                || block == Blocks.SANDSTONE || block == Blocks.RED_SANDSTONE
                || block == Blocks.TERRACOTTA || block == Blocks.ICE
                || block == Blocks.PACKED_ICE || block == Blocks.BLUE_ICE
                || block == Blocks.BASALT || block == Blocks.BLACKSTONE
                || block == Blocks.MANGROVE_ROOTS || block == Blocks.MUDDY_MANGROVE_ROOTS
                || block == Blocks.SMOOTH_BASALT;
    }

    private static int spawnCampNpcs(ServerLevel level, BlockPos center, boolean pregenerated) {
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
            npc.setPersistenceRequired(); // mai despawn da lontano
            if (level.addFreshEntity(npc)) {
                spawned.add(npc);
            } else {
                NpcLifeMod.LOGGER.warn(
                        "NPC Life: fondatore non aggiunto al mondo a {}", center.toShortString());
            }
        }
        // Fondatori: hanno viaggiato insieme, si conoscono gia' (design §3/§4).
        for (int i = 0; i < spawned.size(); i++) {
            for (int j = i + 1; j < spawned.size(); j++) {
                spawned.get(i).affinityData().add(spawned.get(j).getUUID(), 30f);
                spawned.get(j).affinityData().add(spawned.get(i).getUUID(), 30f);
            }
        }
        return spawned.size();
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
                CultureService.recordDiscovery(level, camp); // cronaca: scoperta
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
        // Auto-degradazione watchdog: MSPT/memoria sotto pressione ->
        // area attiva ridotta (mai sotto un campo intero da 9 chunk se
        // il budget config lo permetteva), rotazione pre-scoperta ferma.
        int effectiveMaxCamps = ServerWatchdog.level() >= 2 ? 1 : NpcLifeConfig.activeAreaMaxCamps;
        int effectiveMaxChunks = switch (ServerWatchdog.level()) {
            case 1 -> Math.min(NpcLifeConfig.activeAreaMaxChunks,
                    Math.max(9, NpcLifeConfig.activeAreaMaxChunks / 2));
            case 2 -> Math.min(NpcLifeConfig.activeAreaMaxChunks, 9);
            default -> NpcLifeConfig.activeAreaMaxChunks;
        };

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
                if (selectedDiscovered.size() >= effectiveMaxCamps) break;
                Set<Long> coverage = coverageChunks(camp.center, NpcLifeConfig.activeAreaRadiusBlocks);
                // Budget globale: un campo entra solo intero (niente area a metà
                // che congela gli NPC sul bordo); se non ci sta, si prova il prossimo.
                if (desired.size() + coverage.size() > effectiveMaxChunks) continue;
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
                if (ServerWatchdog.level() < 2 && desired.size() + coverage.size() <= effectiveMaxChunks) {
                    selectedPregen = rotating;
                    selected.add(rotating);
                    desired.addAll(coverage);
                }
                // Budget insufficiente (es. 2 campi scoperti da 9 chunk):
                // la rotazione aspetta, i campi scoperti hanno priorita'.
            }
        }

        // Riparazione ticket: forcedChunks e' la verita' persistita; se un
        // ticket FORCED e' stato rimosso da altri (bug footprint pre-fix)
        // setChunkForced(true) non lo ricrea (il set contiene gia' il
        // chunk). Riasserirlo e' idempotente (ticket deduplicati) e non
        // resuscita forceload rimossi: quelli escono anche dal set.
        for (long packed : level.getForcedChunks()) {
            ChunkPos chunk = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
            level.getChunkSource().addRegionTicket(TicketType.FORCED, chunk, 2, chunk);
        }
        Set<Long> owned = registry.ownedForcedChunks();
        var actuallyForced = level.getForcedChunks();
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
                        effectiveMaxChunks);
            }
        }
        String key = selectedDiscovered.stream().map(camp -> camp.center.toShortString()).toList()
                + "|" + enabled + "|" + playersOnline + "|watchdog" + ServerWatchdog.level();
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
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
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
            CultureService.record(level, camp.center, "prima_impresa",
                    founder.getDisplayName().getString() + " ha aperto la prima impresa: "
                            + business.brandName + ".");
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
        if (!level.hasChunkAt(pos)) return false; // mai caricare/generare chunk in sincrono
        if (!level.getBlockState(pos).isAir()) return false;
        return level.setBlock(pos, state, 3);
    }
}
