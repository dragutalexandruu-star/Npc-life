package it.alex.npclife.objective;

/** Contatori azioni visibili per NPC: prova numerica che lavora davvero. */
public final class ActionMetrics {
    public long blocksBroken;
    public long blocksPlaced;
    public long itemsDeposited;
    public long itemsWithdrawn;
    public long itemsCrafted;
    /** Memoria spaziale: posti imparati, ritorni a posti noti, rotte riusate. */
    public long placesLearned;
    public long knownPlaceReturns;
    public long routeReuses;

    public String summary() {
        return "rotti=" + blocksBroken + " piazzati=" + blocksPlaced
                + " depositati=" + itemsDeposited
                + " ritirati=" + itemsWithdrawn + " craftati=" + itemsCrafted
                + " luoghi=" + placesLearned + " ritorni=" + knownPlaceReturns
                + " rotte=" + routeReuses;
    }

    public long total() {
        return blocksBroken + blocksPlaced + itemsDeposited
                + itemsWithdrawn + itemsCrafted;
    }
}
