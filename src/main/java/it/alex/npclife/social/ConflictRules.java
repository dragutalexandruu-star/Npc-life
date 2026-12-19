package it.alex.npclife.social;

/**
 * Violenza tra NPC: mai casuale, mai vietata in assoluto.
 * Rissa rara e mirata solo con motivo accumulato leggibile (antipatia
 * forte, offesa/furto recenti). Per banale antipatia si ferma prima
 * del pericolo vero; escalation solo con odio estremo + provocazione.
 * Puro, testabile.
 */
public final class ConflictRules {
    private ConflictRules() {}

    /** Sotto questa affinita' il colpo di un compagno non e' "errore". */
    public static final float MOTIVE_AFFINITY = -40f;
    /** Rissa spontanea: serve antipatia ancora piu' forte. */
    public static final float BRAWL_AFFINITY = -60f;
    /** Odio estremo: escalation possibile. */
    public static final float ESCALATION_AFFINITY = -85f;

    public static boolean hasMotive(float affinity, boolean recentOffence) {
        return affinity <= MOTIVE_AFFINITY || (recentOffence && affinity <= -20f);
    }

    public static boolean canStartBrawl(float affinity, boolean recentOffence,
                                        boolean bothAdults, boolean sameFamily,
                                        double distance) {
        if (!bothAdults || sameFamily || distance > 3.0) return false;
        return affinity <= BRAWL_AFFINITY
                || (recentOffence && affinity <= MOTIVE_AFFINITY);
    }

    /** Ferma la rissa: vita bassa, durata finita, o separati da terzi. */
    public static boolean shouldStop(float victimHealth, float affinity,
                                     long brawlTicks, boolean separated) {
        if (separated || brawlTicks > 400) return true;
        float floor = affinity <= ESCALATION_AFFINITY ? 2f : 8f;
        return victimHealth <= floor;
    }

    public static boolean lethalAllowed(float affinity, boolean recentOffence) {
        return affinity <= ESCALATION_AFFINITY && recentOffence;
    }

    public static String motiveLabel(float affinity, boolean recentOffence) {
        if (recentOffence) return "offesa recente";
        if (affinity <= ESCALATION_AFFINITY) return "odio accumulato";
        if (affinity <= BRAWL_AFFINITY) return "antipatia forte";
        return "rivalita'";
    }
}
