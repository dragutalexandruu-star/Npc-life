package it.alex.npclife.brain;

/**
 * Istinto di sopravvivenza: valutazione minaccia vs capacita' (pura, testabile).
 * Combatti solo con odds ragionevoli o per difendere deboli senza alternativa;
 * altrimenti fuga intelligente. Personalita' modula il coraggio, non suicidio.
 */
public final class CombatPolicy {
    private CombatPolicy() {}

    public enum Mode { MONITOR, FIGHT, FLEE, SHELTER, PROTECT }

    public record Threat(int meleeCount, int rangedCount, boolean creeperNear,
                         boolean targetingMe, boolean targetingAlly,
                         boolean targetingMinor, boolean inPerimeter) {}

    public record Self(double health, double maxHealth, int food, int weaponTier,
                       int armorPoints, boolean shield, int braveAllies,
                       boolean adult, double courage, double learnedCaution) {}

    /** Potenza propria stimata. weaponTier 0..8, armorPoints 0..20. */
    public static double ownPower(Self s) {
        if (!s.adult()) return 0;
        double hp = s.maxHealth() <= 0 ? 0 : Math.max(0, s.health() / s.maxHealth());
        double power = s.weaponTier() * 1.6 + s.armorPoints() * 0.55
                + (s.shield() ? 2.5 : 0) + hp * 6.0
                + (s.food() > 10 ? 1.0 : s.food() > 4 ? 0.0 : -2.0)
                + s.braveAllies() * 5.0;
        return Math.max(0, power);
    }

    /** Minaccia stimata: il numero pesa, ranged e creeper pesano di piu'. */
    public static double threatPower(Threat t) {
        double melee = t.meleeCount() * 4.0;
        double ranged = t.rangedCount() * 5.5;
        double numbers = Math.max(0, t.meleeCount() + t.rangedCount() - 1) * 1.5;
        return melee + ranged + numbers + (t.creeperNear() ? 9.0 : 0);
    }

    public static Mode decide(Threat t, Self s, boolean alreadyFighting) {
        if (t.meleeCount() + t.rangedCount() == 0 && !t.creeperNear()) return Mode.MONITOR;
        if (t.creeperNear()) return Mode.FLEE;
        boolean relevant = t.targetingMe() || t.targetingAlly() || t.targetingMinor() || t.inPerimeter();
        if (!relevant) return Mode.MONITOR;
        if (!s.adult() || s.weaponTier() <= 0) return Mode.SHELTER;
        double own = ownPower(s);
        double threat = threatPower(t);
        // Coraggio personale e prudenza appresa modulano la soglia (clampati).
        double courage = Math.max(-1, Math.min(1, s.courage()));
        double caution = Math.max(0, Math.min(1, s.learnedCaution()));
        double threshold = 0.95 - courage * 0.15 + caution * 0.25;
        if (alreadyFighting) threshold -= 0.15; // isteresi: non mollare al primo graffio
        if (t.targetingMinor()) {
            // Difendere un bambino: si rischia di piu', ma non contro tutto.
            return own >= threat * (threshold - 0.35) ? Mode.PROTECT : Mode.SHELTER;
        }
        if (s.health() <= 6) return Mode.FLEE;
        return own >= threat * threshold ? Mode.FIGHT : Mode.FLEE;
    }
}
