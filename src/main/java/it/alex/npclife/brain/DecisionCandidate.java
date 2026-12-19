package it.alex.npclife.brain;

/**
 * Un'azione candidata concreta ("mangia il pane in inventario",
 * "mina il tronco a est", "parti con la carovana", "porta cibo a
 * tua figlia"), descritta solo con numeri normalizzati.
 *
 * <p>Il chiamante genera poche candidate (design: 8-12) dalle
 * sorgenti reali — bisogni, prossimo passo del progetto, obblighi,
 * opportunita' percepite, abitudini — e dichiara onestamente
 * efficacia, costi e rischi. Il motore non interroga il mondo:
 * niente onniscienza, niente scansioni. Se una cosa e' impossibile
 * (niente cibo ne' soldi ne' mercato) va marcata {@code hardVeto}
 * o trasformata nella candidata possibile ("cerca cibo").</p>
 *
 * <p>Scale: efficacie/fit/opportunita'/routine/obbligo/costo morale
 * 0..1; bias memoria/preferenza -1..1; {@code distanceBlocks} e'
 * la distanza del <em>prossimo tratto</em> (nei viaggi reali il
 * movimento avviene a passi, es. 14 blocchi), non necessariamente
 * della destinazione finale; {@code timeTicks} durata stimata;
 * {@code resourceCost}/{@code energyCost}/{@code hungerCost}
 * normalizzati 0..1; rischio = probabilita' x gravita', piu'
 * {@code knownDanger} dalla memoria dei luoghi;
 * {@code deadlineTicksRemaining} -1 = nessuna scadenza, 0 = scaduta
 * adesso. Tutti i valori vengono clampati e resi finiti: input
 * sporco non produce mai NaN nel punteggio.</p>
 */
public record DecisionCandidate(
        String id,
        GoalKind kind,
        double hungerRelief,
        double safetyGain,
        double workProgress,
        double travelProgress,
        double familyValue,
        double restGain,
        double socialGain,
        double projectFit,
        double socialValue,
        double emotionFit,
        double opportunity,
        double routine,
        double memoryBias,
        double preferenceBias,
        double skillFit,
        double distanceBlocks,
        double timeTicks,
        double resourceCost,
        double energyCost,
        double hungerCost,
        double riskProbability,
        double riskSeverity,
        double knownDanger,
        double vetoFactor,
        boolean hardVeto,
        String vetoReason,
        double obligation,
        double moralCost,
        boolean resumable,
        long minCommitmentTicks,
        long deadlineTicksRemaining,
        String subjectKey,
        String skillKey,
        String contextKey,
        int targetX,
        int targetY,
        int targetZ,
        boolean hasTarget,
        int targetDimensionCode) {

    public DecisionCandidate {
        id = BrainCodec.sanitize(id, 96);
        if (id.isEmpty()) id = "unnamed";
        kind = kind == null ? GoalKind.WORK : kind;
        hungerRelief = BrainCodec.clamp01(hungerRelief);
        safetyGain = BrainCodec.clamp01(safetyGain);
        workProgress = BrainCodec.clamp01(workProgress);
        travelProgress = BrainCodec.clamp01(travelProgress);
        familyValue = BrainCodec.clamp01(familyValue);
        restGain = BrainCodec.clamp01(restGain);
        socialGain = BrainCodec.clamp01(socialGain);
        // Se il chiamante dichiara solo la categoria, l'efficacia tipica
        // viene dedotta: una candidata EAT senza hungerRelief sarebbe
        // un errore silenzioso, non una scelta di design.
        if (hungerRelief == 0 && safetyGain == 0 && workProgress == 0 && travelProgress == 0
                && familyValue == 0 && restGain == 0 && socialGain == 0) {
            switch (kind) {
                case EAT -> hungerRelief = 0.9;
                case SEEK_FOOD -> hungerRelief = 0.6;
                case SAFETY -> safetyGain = 0.9;
                case WORK -> workProgress = 0.8;
                case TRAVEL -> travelProgress = 0.8;
                case EXPLORE -> travelProgress = 0.4;
                case FAMILY -> { familyValue = 0.8; socialGain = 0.4; }
                case REST -> restGain = 0.9;
                case SOCIAL -> socialGain = 0.8;
                case HELP -> { familyValue = 0.4; socialGain = 0.5; }
            }
        }
        projectFit = BrainCodec.clamp01(projectFit);
        socialValue = BrainCodec.clamp01(socialValue);
        emotionFit = BrainCodec.clamp01(emotionFit);
        opportunity = BrainCodec.clamp01(opportunity);
        routine = BrainCodec.clamp01(routine);
        memoryBias = BrainCodec.clamp(memoryBias, -1.0, 1.0, 0.0);
        preferenceBias = BrainCodec.clamp(preferenceBias, -1.0, 1.0, 0.0);
        skillFit = BrainCodec.clamp01(skillFit);
        distanceBlocks = BrainCodec.clamp(distanceBlocks, 0.0, 1_000_000.0, 0.0);
        timeTicks = BrainCodec.clamp(timeTicks, 0.0, 10_000_000.0, 0.0);
        resourceCost = BrainCodec.clamp01(resourceCost);
        energyCost = BrainCodec.clamp01(energyCost);
        hungerCost = BrainCodec.clamp01(hungerCost);
        riskProbability = BrainCodec.clamp01(riskProbability);
        riskSeverity = BrainCodec.clamp01(riskSeverity);
        knownDanger = BrainCodec.clamp01(knownDanger);
        vetoFactor = BrainCodec.clamp01(vetoFactor);
        vetoReason = BrainCodec.sanitize(vetoReason, 64);
        obligation = BrainCodec.clamp01(obligation);
        moralCost = BrainCodec.clamp01(moralCost);
        minCommitmentTicks = Math.max(0L, Math.min(240_000L, minCommitmentTicks));
        deadlineTicksRemaining = deadlineTicksRemaining < 0 ? -1L
                : Math.min(10_000_000L, deadlineTicksRemaining);
        subjectKey = BrainCodec.sanitize(subjectKey, 64);
        skillKey = BrainCodec.sanitize(skillKey, 48);
        contextKey = BrainCodec.sanitize(contextKey, 48);
    }

    public static Builder builder(String id, GoalKind kind) {
        return new Builder(id, kind);
    }

    /** Costruttore leggibile: i default sono quelli "neutri" del design. */
    public static final class Builder {
        private final String id;
        private final GoalKind kind;
        private double hungerRelief, safetyGain, workProgress, travelProgress;
        private double familyValue, restGain, socialGain;
        private double projectFit = 0.2, socialValue = 0.0, emotionFit = 0.5;
        private double opportunity = 0.5, routine = 0.0;
        private double memoryBias = 0.0, preferenceBias = 0.0, skillFit = 0.5;
        private double distanceBlocks = 0.0, timeTicks = 0.0;
        private double resourceCost = 0.0, energyCost = 0.0, hungerCost = 0.0;
        private double riskProbability = 0.0, riskSeverity = 0.0, knownDanger = 0.0;
        private double vetoFactor = 1.0;
        private boolean hardVeto = false;
        private String vetoReason = "";
        private double obligation = 0.0, moralCost = 0.0;
        private boolean resumable = true;
        private long minCommitmentTicks = 200L;
        private long deadlineTicksRemaining = -1L;
        private String subjectKey = "", skillKey = "", contextKey = "";
        private int targetX, targetY, targetZ;
        private boolean hasTarget = false;
        private int targetDimensionCode = 0;

        private Builder(String id, GoalKind kind) {
            this.id = id;
            this.kind = kind;
        }

        public Builder hungerRelief(double v) { hungerRelief = v; return this; }
        public Builder safetyGain(double v) { safetyGain = v; return this; }
        public Builder workProgress(double v) { workProgress = v; return this; }
        public Builder travelProgress(double v) { travelProgress = v; return this; }
        public Builder familyValue(double v) { familyValue = v; return this; }
        public Builder restGain(double v) { restGain = v; return this; }
        public Builder socialGain(double v) { socialGain = v; return this; }
        public Builder projectFit(double v) { projectFit = v; return this; }
        public Builder socialValue(double v) { socialValue = v; return this; }
        public Builder emotionFit(double v) { emotionFit = v; return this; }
        public Builder opportunity(double v) { opportunity = v; return this; }
        public Builder routine(double v) { routine = v; return this; }
        public Builder memoryBias(double v) { memoryBias = v; return this; }
        public Builder preferenceBias(double v) { preferenceBias = v; return this; }
        public Builder skillFit(double v) { skillFit = v; return this; }
        public Builder distanceBlocks(double v) { distanceBlocks = v; return this; }
        public Builder timeTicks(double v) { timeTicks = v; return this; }
        public Builder resourceCost(double v) { resourceCost = v; return this; }
        public Builder energyCost(double v) { energyCost = v; return this; }
        public Builder hungerCost(double v) { hungerCost = v; return this; }
        public Builder risk(double probability, double severity) {
            riskProbability = probability; riskSeverity = severity; return this;
        }
        public Builder knownDanger(double v) { knownDanger = v; return this; }
        public Builder vetoFactor(double v) { vetoFactor = v; return this; }
        public Builder hardVeto(String reason) { hardVeto = true; vetoReason = reason; return this; }
        public Builder obligation(double v) { obligation = v; return this; }
        public Builder moralCost(double v) { moralCost = v; return this; }
        public Builder resumable(boolean v) { resumable = v; return this; }
        public Builder minCommitmentTicks(long v) { minCommitmentTicks = v; return this; }
        public Builder deadlineTicksRemaining(long v) { deadlineTicksRemaining = v; return this; }
        public Builder subjectKey(String v) { subjectKey = v; return this; }
        public Builder skillKey(String v) { skillKey = v; return this; }
        public Builder contextKey(String v) { contextKey = v; return this; }
        public Builder target(int x, int y, int z) {
            return target(x, y, z, 0);
        }
        /** Destinazione con dimensione (0=overworld, -1=nether, 1=end). */
        public Builder target(int x, int y, int z, int dimensionCode) {
            targetX = x; targetY = y; targetZ = z; hasTarget = true;
            targetDimensionCode = dimensionCode; return this;
        }

        public DecisionCandidate build() {
            return new DecisionCandidate(id, kind, hungerRelief, safetyGain, workProgress,
                    travelProgress, familyValue, restGain, socialGain, projectFit, socialValue,
                    emotionFit, opportunity, routine, memoryBias, preferenceBias, skillFit,
                    distanceBlocks, timeTicks, resourceCost, energyCost, hungerCost,
                    riskProbability, riskSeverity, knownDanger, vetoFactor, hardVeto, vetoReason,
                    obligation, moralCost, resumable, minCommitmentTicks, deadlineTicksRemaining,
                    subjectKey, skillKey, contextKey, targetX, targetY, targetZ, hasTarget,
                    targetDimensionCode);
        }
    }
}
