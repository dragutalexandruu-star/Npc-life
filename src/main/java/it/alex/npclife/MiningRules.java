package it.alex.npclife;

/** Regole pure mining (testabili senza Minecraft): tempi vanilla veri. */
public final class MiningRules {
    private MiningRules() {}

    /** Tick necessari: hardness*30 con utensile giusto, *100 senza (vanilla). */
    public static double neededTicks(float hardness, boolean correctTool) {
        return Math.max(0.2f, hardness) * (correctTool ? 30.0 : 100.0);
    }

    /** Progresso: tempo trascorso * velocita' utensile * ritmo vita. */
    public static double progressFor(long elapsedTicks, float digSpeed, double pace) {
        long capped = Math.max(0, Math.min(40, elapsedTicks));
        return capped * Math.max(1.0f, digSpeed) * Math.max(0.0, pace);
    }

    /** Abbandono rapido: fermo fuori portata oltre 100 tick. */
    public static boolean shouldAbandon(long stuckTicks, boolean navDone, boolean inReach) {
        return navDone && !inReach && stuckTicks > 100;
    }
}
