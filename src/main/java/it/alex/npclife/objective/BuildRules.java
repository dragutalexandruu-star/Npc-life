package it.alex.npclife.objective;

/**
 * Regole pure del cantiere casa (fix locale 2026-12-22, piazzati=0 in
 * prova distante #177). Diagnosi provata: "costruzione" non era un
 * incarico assegnabile (esclusa dal registro campNeeds, mai assegnata
 * dal leader), il costruttore restava su "legno" tutto il giorno e le
 * 8 assi del kit iniziale — esattamente la soglia per scegliere il
 * lotto — potevano essere spese al banco/in piccole cose prima della
 * prima sessione. Queste regole tengono soglie e riserva in un posto
 * solo, testabile senza Minecraft (tools/build).
 */
public final class BuildRules {
    private BuildRules() {}

    /** Assi per scegliere un lotto nuovo e aprire il cantiere. */
    public static final int PLANKS_FOR_NEW_LOT = 8;
    /** Assi per riprendere una sessione su lotto gia' scelto. */
    public static final int PLANKS_FOR_EXISTING_LOT = 4;
    /** Priorita' leader del bisogno costruzione: sotto cibo/lana/legno
     *  (sopravvivenza e materiale), sopra pietra/ferro. */
    public static final int LEADER_PRIORITY = 65;
    /** Piazzati minimi per dichiarare la costruzione dimostrata in
     *  prova: una sessione cantiere ne piazza 6-10, 1 potrebbe essere
     *  un blocco di fondazione e poi stallo. */
    public static final int PROOF_MIN_PLACED = 4;

    public static boolean isBuilder(String job) {
        return "costruttore".equals(job);
    }

    /** Soglia assi per partire adesso, secondo lo stato del lotto. */
    public static int plankThreshold(boolean hasLot) {
        return hasLot ? PLANKS_FOR_EXISTING_LOT : PLANKS_FOR_NEW_LOT;
    }

    /** Il costruttore puo' aprire/riprendere una sessione cantiere. */
    public static boolean canStartBuild(String job, int planks, boolean hasLot,
            int housesBuilt, int houseCap, long now, long nextSessionTick) {
        return isBuilder(job)
                && housesBuilt < houseCap
                && now >= nextSessionTick
                && planks >= plankThreshold(hasLot);
    }

    /**
     * Riserva assi da non spendere (banco: bastoni/utensili legno/
     * scudo; piccole costruzioni) finche' la casa non e' a tetto:
     * senza lotto si proteggono le 8 della soglia, con lotto le 4
     * della ripresa. Chi non e' costruttore non ha riserva cantiere.
     */
    public static int plankReserve(String job, boolean hasLot,
            int housesBuilt, int houseCap) {
        if (!isBuilder(job) || housesBuilt >= houseCap) return 0;
        return plankThreshold(hasLot);
    }

    /** Spendere {@code cost} assi lascia intatta la riserva cantiere? */
    public static boolean canSpendPlanks(String job, int planks, int cost,
            boolean hasLot, int housesBuilt, int houseCap) {
        return planks - cost >= plankReserve(job, hasLot, housesBuilt, houseCap);
    }

    /**
     * Il bisogno "costruzione" e' aperto per il leader/self-assign:
     * serve un costruttore nel campo e case sotto il tetto. In
     * emergenza cibo il leader non lo apre (prima sopravvivere).
     */
    public static boolean constructionNeedOpen(boolean hasBuilder,
            int housesBuilt, int houseCap, boolean foodEmergency) {
        return hasBuilder && housesBuilt < houseCap && !foodEmergency;
    }

    /** Solo il costruttore dichiara/esegue l'incarico costruzione:
     *  gli altri non devono cadere su camp_house in duplicato. */
    public static boolean canClaimConstruction(String job) {
        return isBuilder(job);
    }
}
