package it.alex.npclife.objective;

/** Contatori azioni visibili per NPC: prova numerica che lavora davvero. */
public final class ActionMetrics {
    public long blocksBroken;
    public long blocksPlaced;
    public long itemsDeposited;
    public long itemsWithdrawn;
    public long itemsCrafted;

    public String summary() {
        return "rotti=" + blocksBroken + " piazzati=" + blocksPlaced
                + " depositati=" + itemsDeposited
                + " ritirati=" + itemsWithdrawn + " craftati=" + itemsCrafted;
    }

    public long total() {
        return blocksBroken + blocksPlaced + itemsDeposited
                + itemsWithdrawn + itemsCrafted;
    }
}
