package it.alex.npclife;

import java.util.Locale;

/**
 * Watchdog server estratto da CampManager (refactor incrementale, comportamento
 * identico): campiona periodo tick (EMA) e memoria, livello 0 normale,
 * 1 rallenta (pacing x4, 1 chunk in volo, area attiva dimezzata),
 * 2 cooldown (niente nuove richieste pregen, area attiva minima).
 * Il periodo tick include l'attesa per i 20 TPS: ~50ms = sano,
 * sopra 60/90ms il server e' sotto pressione vera.
 * Stato statico transiente: reset() a ogni SERVER_STARTING, niente residui
 * tra mondi nella stessa JVM.
 */
final class ServerWatchdog {
    private static long lastTickNanos = 0;
    private static double tickPeriodEmaMs = 50.0;
    private static double memoryUsedRatio = 0;
    private static long memoryFreeMb = Long.MAX_VALUE;
    private static long memoryCriticalTicks = 0;
    private static int level = 0;
    private static long lastLogTick = 0;

    private ServerWatchdog() {}

    static void reset() {
        lastTickNanos = 0;
        tickPeriodEmaMs = 50.0;
        memoryUsedRatio = 0;
        memoryFreeMb = Long.MAX_VALUE;
        memoryCriticalTicks = 0;
        level = 0;
        lastLogTick = 0;
    }

    static int level() { return level; }
    static double tickPeriodEmaMs() { return tickPeriodEmaMs; }
    static double memoryUsedRatio() { return memoryUsedRatio; }
    static long memoryCriticalTicks() { return memoryCriticalTicks; }
    static void clearMemoryCritical() { memoryCriticalTicks = 0; }

    static void sample(long tickCounter) {
        long now = System.nanoTime();
        if (lastTickNanos > 0) {
            double periodMs = Math.min(250.0, (now - lastTickNanos) / 1_000_000.0);
            if (periodMs > 0 && periodMs < 5000) {
                tickPeriodEmaMs = tickPeriodEmaMs * 0.95 + periodMs * 0.05;
            }
        }
        lastTickNanos = now;
        if (tickCounter % 20 == 0) {
            Runtime runtime = Runtime.getRuntime();
            long max = runtime.maxMemory();
            long used = runtime.totalMemory() - runtime.freeMemory();
            memoryUsedRatio = max > 0 ? (double) used / (double) max : 0;
            memoryFreeMb = Math.max(0, (max - used) / (1024 * 1024));
            if (memoryUsedRatio > 0.97) memoryCriticalTicks += 20;
            else memoryCriticalTicks = 0;
        }
        int newLevel = 0;
        if (tickPeriodEmaMs > 60 || memoryUsedRatio > 0.88) newLevel = 1;
        if (tickPeriodEmaMs > 90 || memoryUsedRatio > 0.95
                || (memoryFreeMb < 64 && memoryUsedRatio > 0.90)) newLevel = 2;
        if (newLevel != level) {
            level = newLevel;
            if (tickCounter - lastLogTick > 600) {
                lastLogTick = tickCounter;
                NpcLifeMod.LOGGER.info("NPC Life watchdog: livello {} (periodo tick ~{} ms, "
                                + "memoria {}% usata, {} MB liberi): {}",
                        level, String.format(Locale.ROOT, "%.0f", tickPeriodEmaMs),
                        Math.round(memoryUsedRatio * 100), memoryFreeMb,
                        level == 0 ? "ritmo normale"
                                : level == 1 ? "rallento pregen e area attiva"
                                : "pausa richieste pregen, area attiva minima");
            }
        }
    }

    /** Intervallo adattivo tra nuove richieste chunk (tick). */
    static int effectivePregenIntervalTicks() {
        int base = NpcLifeConfig.pregenChunkIntervalTicks;
        return switch (level) {
            case 1 -> Math.min(400, base * 4);
            case 2 -> Math.min(1200, base * 20);
            default -> Math.max(2, base); // ritmo sano = valore config, mai 10x piu veloce
        };
    }

    static int effectivePregenConcurrency() {
        return switch (level) {
            case 1 -> 1;
            case 2 -> 0;
            default -> NpcLifeConfig.pregenMaxConcurrentChunks;
        };
    }
}
