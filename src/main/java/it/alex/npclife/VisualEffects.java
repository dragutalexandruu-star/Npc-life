package it.alex.npclife;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Effetti visivi leggeri (ambito 4): solo particelle vanilla, emesse dal
 * server e SOLO se un player e' entro {@link #VIEW_RADIUS} blocchi dal
 * punto di emissione. Lontano dal player (LOD/pre-scoperta/chunk in
 * forceload) non parte nessun pacchetto: la vita continua, gli effetti no.
 *
 * Nessun loop proprio: i chiamanti decidono quando (eventi rari o timer
 * sfalsati per NPC), qui si applicano solo guardia di distanza e tetti
 * al numero di particelle, cosi' nessuno puo' fare spam per sbaglio.
 */
public final class VisualEffects {
    /** Oltre questa distanza dal player piu' vicino non si emette nulla. */
    public static final double VIEW_RADIUS = 32.0;
    private static final double VIEW_RADIUS_SQR = VIEW_RADIUS * VIEW_RADIUS;
    /** Tetto duro per singola emissione, qualunque cosa chieda il chiamante. */
    private static final int MAX_COUNT = 8;

    private VisualEffects() {}

    /** true se almeno un player puo' davvero vedere il punto (x,y,z). */
    public static boolean playerCanSee(ServerLevel level, double x, double y, double z) {
        for (ServerPlayer player : level.players()) {
            double dx = player.getX() - x;
            double dy = player.getY() - y;
            double dz = player.getZ() - z;
            if (dx * dx + dy * dy + dz * dz <= VIEW_RADIUS_SQR) return true;
        }
        return false;
    }

    /**
     * Emissione guardata: niente player vicino = niente particelle e
     * niente pacchetti. Ritorna true solo se ha emesso davvero.
     */
    public static boolean emit(ServerLevel level, ParticleOptions particle,
                               double x, double y, double z,
                               int count, double spread, double speed) {
        if (level == null || particle == null || count <= 0) return false;
        if (!playerCanSee(level, x, y, z)) return false;
        emitChecked(level, particle, x, y, z, count, spread, speed);
        return true;
    }

    /** Emissione gia' guardata dal chiamante: niente seconda scansione player. */
    private static void emitChecked(ServerLevel level, ParticleOptions particle,
                                    double x, double y, double z,
                                    int count, double spread, double speed) {
        level.sendParticles(particle, x, y, z,
                Math.min(count, MAX_COUNT), spread, spread, spread, speed);
    }

    /** Cuoricini sopra la testa (coppie, corteggiamento, nascite, regali). */
    public static void hearts(ServerLevel level, NpcEntity npc, int count) {
        if (npc == null) return;
        emit(level, ParticleTypes.HEART, npc.getX(),
                npc.getY() + npc.getBbHeight() + 0.3, npc.getZ(), count, 0.3, 0.0);
    }

    /** Un cuore a meta' strada tra due NPC vicini (coppia che si incontra). */
    public static void heartsBetween(ServerLevel level, NpcEntity a, NpcEntity b, int count) {
        if (a == null || b == null) return;
        emit(level, ParticleTypes.HEART,
                (a.getX() + b.getX()) / 2.0,
                Math.max(a.getY(), b.getY()) + 2.0,
                (a.getZ() + b.getZ()) / 2.0, count, 0.25, 0.0);
    }

    /**
     * Segnale di lavoro secondo il mestiere: scintille d'attrezzo per chi
     * costruisce/esplora, verde compost per chi raccoglie/pianta, stelline
     * da villager per chi commercia. Poche particelle, mai a raffica:
     * la cadenza la decide il chiamante (timer sfalsato o evento singolo).
     */
    public static void work(ServerLevel level, NpcEntity npc, String job, int count) {
        if (npc == null) return;
        ParticleOptions particle = switch (job == null ? "" : job) {
            case "raccoglitore" -> ParticleTypes.COMPOSTER;
            case "mercante" -> ParticleTypes.HAPPY_VILLAGER;
            default -> ParticleTypes.CRIT; // costruttore, esploratore, apprendisti
        };
        emit(level, particle, npc.getX(), npc.getY() + 1.1, npc.getZ(),
                count, 0.3, 0.02);
    }

    /** Colpo d'attrezzo sul blocco minato (solo mentre mina davvero). */
    public static void miningHit(ServerLevel level, BlockPos target) {
        if (target == null) return;
        emit(level, ParticleTypes.CRIT, target.getX() + 0.5,
                target.getY() + 0.6, target.getZ() + 0.5, 2, 0.3, 0.05);
    }

    /**
     * Falo': il blocco vanilla fa gia' fumo e fiamme lato client, qui si
     * aggiunge solo una scintilla rara (chiamata a cadenza lenta) per
     * segnalare che intorno al fuoco c'e' vita sociale, non un blocco solo.
     */
    public static void campfire(ServerLevel level, BlockPos pos) {
        if (pos == null) return;
        double x = pos.getX() + 0.5, z = pos.getZ() + 0.5;
        if (!playerCanSee(level, x, pos.getY() + 0.6, z)) return;
        emitChecked(level, ParticleTypes.FLAME, x, pos.getY() + 0.6, z, 1, 0.2, 0.01);
        emitChecked(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, x, pos.getY() + 0.9, z, 1, 0.15, 0.01);
    }

    /** Festa del campo: note + stelline sopra un residente, una volta sola. */
    public static void festival(ServerLevel level, NpcEntity npc) {
        if (npc == null) return;
        double y = npc.getY() + npc.getBbHeight() + 0.3;
        if (!playerCanSee(level, npc.getX(), y, npc.getZ())) return;
        emitChecked(level, ParticleTypes.HAPPY_VILLAGER, npc.getX(), y, npc.getZ(), 3, 0.3, 0.0);
        emitChecked(level, ParticleTypes.NOTE, npc.getX(), y + 0.2, npc.getZ(), 1, 0.3, 0.0);
    }

    /** Vessillo/cultura: scintille d'incanto rare intorno allo stendardo. */
    public static void banner(ServerLevel level, BlockPos pos) {
        if (pos == null) return;
        emit(level, ParticleTypes.ENCHANT, pos.getX() + 0.5,
                pos.getY() + 1.2, pos.getZ() + 0.5, 3, 0.4, 0.02);
    }
}
