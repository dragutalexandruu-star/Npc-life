package it.alex.npclife.brain;

/**
 * Istantanea dello stato interno dell'NPC al momento di decidere.
 *
 * <p>Convenzioni (design_cervello Parte B): bisogni 0..100 con
 * 100 = soddisfatto. La fame reale di {@code NpcEntity} e'
 * {@code foodLevel} 0..20: il chiamante passa
 * {@code hungerSatisfaction = foodLevel * 5}. Le "pressioni"
 * (lavoro/viaggio/famiglia) e i gap (ricchezza/competenza) sono
 * 0..1 e rappresentano gli orizzonti lunghi: turno che scade,
 * carovana che parte, figlio affamato, capitale da accumulare.
 * La minaccia e' percepita, non onnisciente: livello 0..1 e
 * distanza stimata del pericolo noto.</p>
 *
 * <p>Il tempo NON sta qui: il motore tiene il suo orologio di tick
 * <em>vissuti</em> ({@link DecisionEngine#advanceLivedTicks}), cosi'
 * un reload o un chunk scaricato non possono far "passare" impegni
 * e scadenze. Niente catch-up, per costruzione.</p>
 *
 * <p>Tratti 0..100 (50 = medio): inclinano i pesi, non comandano.
 * {@code seed} stabile per NPC (es. hash UUID) rende rumore e
 * scelte ravvicinate riproducibili tra reload.</p>
 */
public record DecisionContext(
        double hungerSatisfaction,
        double energySatisfaction,
        double socialSatisfaction,
        double familySatisfaction,
        double comfortSatisfaction,
        double healthFraction,
        double workPressure,
        double travelPressure,
        double familyPressure,
        double wealthGap,
        double competenceGap,
        double threatLevel,
        double threatDistanceBlocks,
        double darkness,
        boolean sheltered,
        boolean night,
        boolean childOrSick,
        boolean hasDependents,
        double fear,
        double activation,
        int diligence,
        int sociability,
        int courage,
        int curiosity,
        int familyOrientation,
        int ambition,
        int caution,
        int honesty,
        int intelligence,
        long seed) {

    public DecisionContext {
        hungerSatisfaction = BrainCodec.clamp(hungerSatisfaction, 0, 100, 70);
        energySatisfaction = BrainCodec.clamp(energySatisfaction, 0, 100, 70);
        socialSatisfaction = BrainCodec.clamp(socialSatisfaction, 0, 100, 70);
        familySatisfaction = BrainCodec.clamp(familySatisfaction, 0, 100, 70);
        comfortSatisfaction = BrainCodec.clamp(comfortSatisfaction, 0, 100, 70);
        healthFraction = BrainCodec.clamp(healthFraction, 0, 1, 1);
        workPressure = BrainCodec.clamp01(workPressure);
        travelPressure = BrainCodec.clamp01(travelPressure);
        familyPressure = BrainCodec.clamp01(familyPressure);
        wealthGap = BrainCodec.clamp01(wealthGap);
        competenceGap = BrainCodec.clamp01(competenceGap);
        threatLevel = BrainCodec.clamp01(threatLevel);
        threatDistanceBlocks = BrainCodec.clamp(threatDistanceBlocks, 0, 1_000_000, 999);
        darkness = BrainCodec.clamp01(darkness);
        fear = BrainCodec.clamp(fear, 0, 100, 0);
        activation = BrainCodec.clamp01(activation);
        diligence = BrainCodec.clampInt(diligence, 0, 100);
        sociability = BrainCodec.clampInt(sociability, 0, 100);
        courage = BrainCodec.clampInt(courage, 0, 100);
        curiosity = BrainCodec.clampInt(curiosity, 0, 100);
        familyOrientation = BrainCodec.clampInt(familyOrientation, 0, 100);
        ambition = BrainCodec.clampInt(ambition, 0, 100);
        caution = BrainCodec.clampInt(caution, 0, 100);
        honesty = BrainCodec.clampInt(honesty, 0, 100);
        intelligence = BrainCodec.clampInt(intelligence, 0, 100);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Costruttore con default neutri: si dichiara solo cio' che conta. */
    public static final class Builder {
        private double hunger = 70, energy = 70, social = 70, family = 70, comfort = 70;
        private double health = 1.0;
        private double workPressure, travelPressure, familyPressure;
        private double wealthGap, competenceGap;
        private double threatLevel, threatDistance = 999, darkness;
        private boolean sheltered, night, childOrSick, hasDependents;
        private double fear, activation;
        private int diligence = 50, sociability = 50, courage = 50, curiosity = 50;
        private int familyOrientation = 50, ambition = 50, caution = 50;
        private int honesty = 50, intelligence = 50;
        private long seed;

        public Builder hungerSatisfaction(double v) { hunger = v; return this; }
        /** Comodita' per l'hook reale: foodLevel player-like 0..20. */
        public Builder foodLevel(int foodLevel0to20) {
            hunger = BrainCodec.clampInt(foodLevel0to20, 0, 20) * 5.0; return this;
        }
        public Builder energySatisfaction(double v) { energy = v; return this; }
        public Builder socialSatisfaction(double v) { social = v; return this; }
        public Builder familySatisfaction(double v) { family = v; return this; }
        public Builder comfortSatisfaction(double v) { comfort = v; return this; }
        public Builder healthFraction(double v) { health = v; return this; }
        public Builder workPressure(double v) { workPressure = v; return this; }
        public Builder travelPressure(double v) { travelPressure = v; return this; }
        public Builder familyPressure(double v) { familyPressure = v; return this; }
        public Builder wealthGap(double v) { wealthGap = v; return this; }
        public Builder competenceGap(double v) { competenceGap = v; return this; }
        public Builder threat(double level, double distanceBlocks) {
            threatLevel = level; threatDistance = distanceBlocks; return this;
        }
        public Builder darkness(double v) { darkness = v; return this; }
        public Builder sheltered(boolean v) { sheltered = v; return this; }
        public Builder night(boolean v) { night = v; return this; }
        public Builder childOrSick(boolean v) { childOrSick = v; return this; }
        public Builder hasDependents(boolean v) { hasDependents = v; return this; }
        public Builder fear(double v) { fear = v; return this; }
        public Builder activation(double v) { activation = v; return this; }
        public Builder diligence(int v) { diligence = v; return this; }
        public Builder sociability(int v) { sociability = v; return this; }
        public Builder courage(int v) { courage = v; return this; }
        public Builder curiosity(int v) { curiosity = v; return this; }
        public Builder familyOrientation(int v) { familyOrientation = v; return this; }
        public Builder ambition(int v) { ambition = v; return this; }
        public Builder caution(int v) { caution = v; return this; }
        public Builder honesty(int v) { honesty = v; return this; }
        public Builder intelligence(int v) { intelligence = v; return this; }
        public Builder seed(long v) { seed = v; return this; }

        public DecisionContext build() {
            return new DecisionContext(hunger, energy, social, family, comfort, health,
                    workPressure, travelPressure, familyPressure, wealthGap, competenceGap,
                    threatLevel, threatDistance, darkness, sheltered, night, childOrSick,
                    hasDependents, fear, activation, diligence, sociability, courage, curiosity,
                    familyOrientation, ambition, caution, honesty, intelligence, seed);
        }
    }
}
