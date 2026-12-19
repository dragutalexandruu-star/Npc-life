package it.alex.npclife.brain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Sistema decisionale centrale: utility AI con impegno,
 * interruzione e ripresa.
 *
 * <p>Obiettivi concorrenti — fame, viaggio, lavoro, famiglia,
 * sicurezza, piu' riposo/socialita'/aiuto/esplorazione — vengono
 * punteggiati sullo stesso asse (design_cervello Parte B §5):</p>
 *
 * <pre>
 * U = (100 x (wB.B + wP.P + wS.S + wE.E + wO.O + wR.R)
 *      + memoria/preferenza/abilita' + bonus critico) x veto
 *     - costi (distanza, tempo, risorse, corpo, rischio, morale)
 *     + impegno/ripresa/scadenza + rumore deterministico
 * </pre>
 *
 * <p>{@code B} combina urgenze quadratiche dei bisogni e pressioni
 * di lungo orizzonte (lavoro/viaggio/famiglia) con le efficacie
 * dichiarate dalla candidata, in noisy-or: un'azione che sazia
 * fame <em>e</em> famiglia vale piu' di una che ne sazia una sola,
 * senza superare 1. I pesi base (0,34/0,22/0,14/0,10/0,10/0,10)
 * sono ridistribuiti dalla personalita' e rinormalizzati: i tratti
 * inclinano, non gonfiano i punteggi.</p>
 *
 * <p><b>Pericolo immediato fuori dalla utility.</b> Se la minaccia
 * percepita e' imminente, solo candidate di sicurezza (o soccorso
 * familiare con forte guadagno di sicurezza) sono eleggibili; se
 * non ce ne sono, il motore dice {@code EMERGENCY} e il chiamante
 * fugge con la logica esistente. Fuggire da uno zombie non e' una
 * preferenza da pesare, e la fame critica non batte la fuga.</p>
 *
 * <p><b>Impegno e interruzione.</b> L'obiettivo in corso ha un
 * tempo minimo, un progresso e un checkpoint. Uno sfidante lo
 * interrompe solo se: e' un rimedio critico, l'obiettivo corrente
 * e' diventato impossibile, il margine supera una soglia che cresce
 * con progresso/obbligo/non-riprendibilita', oppure l'occasione e'
 * eccezionale (+25). L'interrotto riprendibile finisce in una pila
 * cappata (max {@value #MAX_SUSPENDED}) e riceve un bonus di
 * ripresa che decade con l'eta' vissuta della sospensione;
 * fallimenti ripetuti (3) lo abbandonano con backoff intermedio.</p>
 *
 * <p><b>Niente catch-up.</b> Il motore possiede un orologio di tick
 * vissuti che avanza solo con {@link #advanceLivedTicks(long)}
 * (delta clampato): chunk scaricato o reload non fanno maturare
 * impegni, scadenze o decadenze. Il chiamante passa l'elapsed
 * cappato come gia' fa {@code familyTick} in {@code NpcEntity}
 * ({@code min(now-last, 400)}), mai il tempo assoluto del mondo.</p>
 *
 * <p>Costo: candidate cappate a {@value #MAX_CANDIDATES} (sicurezza
 * e rimedi critici trattenuti per primi), aritmetica semplice,
 * nessuna scansione del mondo, nessuna allocazione oltre alla
 * lista di punteggi restituita per debug/dialoghi.</p>
 */
public final class DecisionEngine {

    public static final int MAX_CANDIDATES = 24;
    public static final int MAX_SUSPENDED = 4;
    /** Tetto di avanzamento per chiamata: anti catch-up strutturale. */
    public static final long MAX_LIVED_ADVANCE_PER_CALL = 24_000L;
    /** Sospensioni piu' vecchie di cosi' (tick vissuti) scadono. */
    public static final long SUSPENDED_EXPIRY_TICKS = 7L * 24_000L;
    public static final int MAX_FAILURES = 3;

    /** Esito di una decisione: cosa deve fare il chiamante adesso. */
    public enum Transition {
        /** Nessun impegno prima: inizia la candidata scelta. */
        START,
        /** L'impegno in corso resta: continua (anche se sfidato). */
        CONTINUE,
        /** Lo sfidante interrompe: il vecchio e' sospeso o abbandonato. */
        INTERRUPT,
        /** Riprende un obiettivo sospeso (nessun impegno in corso). */
        RESUME,
        /** Interrompe il corrente per riprendere un sospeso. */
        INTERRUPT_AND_RESUME,
        /** Nessuna candidata eleggibile: resta fermo/in attesa. */
        NO_ELIGIBLE,
        /** Pericolo imminente senza candidata di sicurezza: fuggi tu. */
        EMERGENCY
    }

    public enum FailureOutcome { SUSPENDED_FOR_RETRY, ABANDONED, UNKNOWN }

    /**
     * Stato persistibile di un obiettivo impegnato/sospeso.
     * {@code deadlineLivedTick}/{@code backoffUntilLivedTick} sono
     * sull'orologio vissuto del motore, mai sul tempo del mondo.
     */
    public record GoalCommitment(
            String id, GoalKind kind, double progress, String checkpoint,
            long startedLivedTick, long lastProgressLivedTick,
            long minCommitmentTicks, boolean resumable, int failures,
            long backoffUntilLivedTick, long deadlineLivedTick,
            double obligation, long suspendedAtLivedTick, int interruptCount) {
        public GoalCommitment {
            id = BrainCodec.sanitize(id, 96);
            kind = kind == null ? GoalKind.WORK : kind;
            progress = BrainCodec.clamp01(progress);
            checkpoint = BrainCodec.sanitize(checkpoint, 96);
            failures = Math.max(0, failures);
            obligation = BrainCodec.clamp01(obligation);
            interruptCount = Math.max(0, interruptCount);
        }
    }

    /** Scomposizione leggibile del punteggio (debug e dialoghi). */
    public record ScoreBreakdown(
            String candidateId, GoalKind kind, double total, boolean eligible,
            String ineligibleReason, double benefit, double basePoints,
            double memoryPoints, double criticalBonus, double vetoFactor,
            double distanceCost, double timeCost, double resourceCost,
            double bodyCost, double riskCost, double moralCost,
            double commitmentBonus, double resumeBonus, double deadlineBonus,
            double noise) {
    }

    /**
     * Decisione applicata (o proposta, da {@link #rank}).
     * {@code ranked} e' ordinata per punteggio decrescente, ineleg-
     * gibili in fondo. {@code suspendedNow} e' l'impegno appena
     * sospeso da questa decisione, se c'e'.
     */
    public record Decision(
            Transition transition, DecisionCandidate chosen,
            List<ScoreBreakdown> ranked, String reason,
            GoalCommitment currentAfter, GoalCommitment suspendedNow,
            boolean emergencySafety) {
        public Decision {
            ranked = ranked == null ? List.of() : List.copyOf(ranked);
            reason = BrainCodec.sanitize(reason, 96);
        }
    }

    private GoalCommitment current;
    private final List<GoalCommitment> suspended = new ArrayList<>();
    private long livedTick;
    private long decisionCount;

    public DecisionEngine() {
    }

    public GoalCommitment current() { return current; }
    public List<GoalCommitment> suspended() { return List.copyOf(suspended); }
    public long livedTick() { return livedTick; }
    public long decisionCount() { return decisionCount; }

    /**
     * Avanza l'orologio vissuto. Chiamare a ogni pensiero con
     * l'elapsed cappato dal chiamante; delta negativi/assurdi sono
     * clampati, cosi' un reload non puo' simulare giorni passati.
     * Ritorna i tick effettivamente applicati.
     */
    public long advanceLivedTicks(long deltaTicks) {
        long applied = Math.max(0L, Math.min(MAX_LIVED_ADVANCE_PER_CALL, deltaTicks));
        livedTick += applied;
        pruneSuspended();
        return applied;
    }

    /** Urgenza quadratica da soddisfazione 0..100 (design §1.4). */
    public static double urgency(double satisfaction, double personalWeight) {
        double deficit = 1.0 - BrainCodec.clamp(satisfaction, 0, 100, 70) / 100.0;
        double weight = BrainCodec.clamp(personalWeight, 0.0, 2.0, 1.0);
        return Math.min(1.0, deficit * deficit * weight);
    }

    /** Pericolo imminente: fuori dalla utility (design §4-§5.3). */
    public static boolean isEmergency(DecisionContext ctx) {
        if (ctx == null) return false;
        if (ctx.threatLevel() >= 0.85) return true;
        if (ctx.threatLevel() >= 0.65 && ctx.threatDistanceBlocks() <= 6.0 && !ctx.sheltered()) {
            return true;
        }
        return ctx.healthFraction() < 0.2 && ctx.threatLevel() >= 0.5;
    }

    /**
     * Punteggia e ordina senza mutare lo stato. Utile per debug e
     * per mostrare "perche'" prima di applicare la decisione.
     */
    public List<ScoreBreakdown> rank(DecisionContext ctx, List<DecisionCandidate> candidates) {
        List<DecisionCandidate> capped = capCandidates(ctx, candidates);
        List<ScoreBreakdown> out = new ArrayList<>(capped.size());
        for (DecisionCandidate c : capped) out.add(score(ctx, c));
        out.sort(Comparator
                .comparing((ScoreBreakdown s) -> !s.eligible())
                .thenComparing(Comparator.comparingDouble(ScoreBreakdown::total).reversed())
                .thenComparing(ScoreBreakdown::candidateId));
        return out;
    }

    /**
     * Decide e applica la transizione di impegno. Il chiamante
     * esegue {@code chosen} con la sua FSM/azioni reali e riferisce
     * progresso/completamento/fallimento con i metodi report*.
     */
    public Decision decide(DecisionContext ctx, List<DecisionCandidate> candidates) {
        DecisionContext context = ctx == null ? DecisionContext.builder().build() : ctx;
        List<DecisionCandidate> capped = capCandidates(context, candidates);
        List<ScoreBreakdown> ranked = rank(context, capped);
        boolean emergency = isEmergency(context);

        DecisionCandidate best = null;
        ScoreBreakdown bestScore = null;
        for (ScoreBreakdown s : ranked) {
            if (!s.eligible()) break;
            best = find(capped, s.candidateId());
            bestScore = s;
            break;
        }

        if (best == null) {
            GoalCommitment suspendedNow = suspendOrAbandonCurrent();
            Transition t = emergency ? Transition.EMERGENCY : Transition.NO_ELIGIBLE;
            String reason = emergency ? "pericolo imminente, nessuna candidata di sicurezza"
                    : "nessuna candidata eleggibile";
            return new Decision(t, null, ranked, reason, current, suspendedNow, emergency);
        }

        // Nessun impegno in corso: scelta (quasi) migliore, ripresa se nota.
        if (current == null) {
            DecisionCandidate pick = pickAmongClose(context, capped, ranked, best, bestScore);
            GoalCommitment resumed = takeSuspended(pick.id());
            current = resumed != null
                    ? resumeCommitment(resumed, pick)
                    : newCommitment(pick);
            decisionCount++;
            return new Decision(resumed != null ? Transition.RESUME : Transition.START,
                    pick, ranked,
                    resumed != null ? "ripresa obiettivo sospeso" : "nuovo obiettivo",
                    current, null, emergency);
        }

        // Impegno in corso: la sua candidata puo' esserci o mancare.
        DecisionCandidate currentCandidate = find(capped, current.id());
        ScoreBreakdown currentScore = scoreOf(ranked, current.id());
        if (best.id().equals(current.id())) {
            return new Decision(Transition.CONTINUE, best, ranked,
                    "obiettivo in corso resta il migliore", current, null, emergency);
        }

        String interruptReason = interruptReason(context, best, bestScore,
                currentCandidate, currentScore, emergency);
        if (interruptReason == null) {
            // Lo sfidante non basta: si continua, senza oscillare.
            DecisionCandidate continuing = currentCandidate != null ? currentCandidate : best;
            return new Decision(Transition.CONTINUE, continuing, ranked,
                    "impegno in corso tiene (margine insufficiente)",
                    current, null, emergency);
        }

        GoalCommitment suspendedNow = suspendOrAbandonCurrent();
        GoalCommitment resumed = takeSuspended(best.id());
        current = resumed != null ? resumeCommitment(resumed, best) : newCommitment(best);
        decisionCount++;
        return new Decision(
                resumed != null ? Transition.INTERRUPT_AND_RESUME : Transition.INTERRUPT,
                best, ranked, interruptReason, current, suspendedNow, emergency);
    }

    /** Progresso reale dell'obiettivo (0..1) e checkpoint di ripresa. */
    public boolean reportProgress(String candidateId, double progress, String checkpoint) {
        if (current == null || !current.id().equals(candidateId)) return false;
        current = new GoalCommitment(current.id(), current.kind(),
                Math.max(current.progress(), BrainCodec.clamp01(progress)),
                checkpoint == null || checkpoint.isBlank() ? current.checkpoint() : checkpoint,
                current.startedLivedTick(), livedTick, current.minCommitmentTicks(),
                current.resumable(), current.failures(), current.backoffUntilLivedTick(),
                current.deadlineLivedTick(), current.obligation(), -1L,
                current.interruptCount());
        return true;
    }

    /** Obiettivo completato: libera impegno o sospensione omonima. */
    public boolean reportCompleted(String candidateId) {
        boolean removed = false;
        if (current != null && current.id().equals(candidateId)) {
            current = null;
            removed = true;
        }
        removed |= suspended.removeIf(g -> g.id().equals(candidateId));
        return removed;
    }

    /**
     * Fallimento reale (materiale finito, persona assente, prezzo
     * cambiato): backoff e riprova, al terzo abbandono. Mai loop
     * infiniti sullo stesso passo (design §3.5).
     */
    public FailureOutcome reportFailed(String candidateId, long backoffTicks) {
        GoalCommitment target = null;
        boolean wasCurrent = current != null && current.id().equals(candidateId);
        if (wasCurrent) target = current;
        else {
            for (GoalCommitment g : suspended) {
                if (g.id().equals(candidateId)) { target = g; break; }
            }
        }
        if (target == null) return FailureOutcome.UNKNOWN;
        int failures = target.failures() + 1;
        if (wasCurrent) current = null;
        suspended.removeIf(g -> g.id().equals(candidateId));
        if (failures >= MAX_FAILURES) return FailureOutcome.ABANDONED;
        long backoff = livedTick + Math.max(0L, Math.min(240_000L, backoffTicks));
        pushSuspended(new GoalCommitment(target.id(), target.kind(), target.progress(),
                target.checkpoint(), target.startedLivedTick(), target.lastProgressLivedTick(),
                target.minCommitmentTicks(), target.resumable(), failures, backoff,
                target.deadlineLivedTick(), target.obligation(), livedTick,
                target.interruptCount()));
        return FailureOutcome.SUSPENDED_FOR_RETRY;
    }

    /**
     * Interruzione esterna (combattimento, evento di mondo): sospende
     * il corrente se riprendibile, altrimenti lo abbandona. Ritorna
     * l'impegno sospeso, o null se abbandonato/nessuno.
     */
    public GoalCommitment interruptCurrent() {
        return suspendOrAbandonCurrent();
    }

    // ---------- Punteggio ----------

    private ScoreBreakdown score(DecisionContext ctx, DecisionCandidate c) {
        boolean emergency = isEmergency(ctx);
        boolean safetyCandidate = c.kind() == GoalKind.SAFETY
                || (c.kind() == GoalKind.FAMILY && c.safetyGain() >= 0.7);
        GoalCommitment suspendedMatch = findSuspended(c.id());
        boolean inBackoff = suspendedMatch != null && livedTick < suspendedMatch.backoffUntilLivedTick();

        double benefit = benefit(ctx, c);
        double[] w = weights(ctx);
        double base = 100.0 * (w[0] * benefit + w[1] * c.projectFit() + w[2] * c.socialValue()
                + w[3] * c.emotionFit() + w[4] * c.opportunity() + w[5] * c.routine());
        double memoryPoints = c.memoryBias() * 8.0 + c.preferenceBias() * 6.0
                + (c.skillFit() - 0.5) * 6.0;
        double critical = criticalBonus(ctx, c);

        double veto = effectiveVeto(ctx, c, emergency);
        double distanceCost = Math.min(12.0, 4.0 * Math.log1p(c.distanceBlocks() / 16.0));
        if (c.kind().isJourney()) distanceCost *= 0.55;
        if (c.kind() == GoalKind.SAFETY) distanceCost *= 0.5;
        double timeCost = Math.min(6.0, c.timeTicks() / 12_000.0 * 6.0);
        if (c.kind().isJourney()) timeCost *= 0.5;
        double resourceCost = c.resourceCost() * 6.0;
        double bodyCost = (c.energyCost() + c.hungerCost()) / 2.0 * 5.0;
        if (ctx.hungerSatisfaction() < 20) bodyCost += c.hungerCost() * 4.0;
        double riskAversion = BrainCodec.clamp(
                1.6 - ctx.courage() / 100.0 + ctx.caution() / 200.0 + ctx.fear() / 200.0,
                0.5, 2.2, 1.0);
        double riskCost = c.riskProbability() * c.riskSeverity() * 22.0 * riskAversion
                + c.knownDanger() * 8.0 * riskAversion
                        * (c.kind() == GoalKind.SAFETY ? 0.2 : 1.0);
        if (ctx.night() && !ctx.sheltered() && c.kind() != GoalKind.SAFETY
                && c.kind() != GoalKind.REST) {
            riskCost += ctx.darkness() * 4.0 * riskAversion;
        }
        double moralCost = c.moralCost() * (5.0 + ctx.honesty() / 10.0);

        double commitmentBonus = 0.0;
        if (current != null && current.id().equals(c.id())) {
            commitmentBonus = Math.min(12.0,
                    6.0 + current.progress() * 6.0 + current.obligation() * 4.0);
        }
        double resumeBonus = 0.0;
        if (suspendedMatch != null && (current == null || !current.id().equals(c.id()))) {
            double ageDays = Math.max(0.0,
                    (livedTick - suspendedMatch.suspendedAtLivedTick()) / 24_000.0);
            resumeBonus = Math.max(0.0,
                    (4.0 + suspendedMatch.progress() * 6.0 + suspendedMatch.obligation() * 3.0)
                            * Math.pow(0.5, ageDays / 3.0)
                            - suspendedMatch.failures() * 2.0);
        }
        double deadlineBonus = 0.0;
        if (c.deadlineTicksRemaining() >= 0) {
            double closeness = BrainCodec.clamp01(
                    1.0 - c.deadlineTicksRemaining() / 24_000.0);
            deadlineBonus = 12.0 * closeness * closeness;
        }
        double noise = deterministicNoise(ctx, c);

        boolean eligible = !c.hardVeto() && veto > 0.01;
        String ineligible = "";
        if (c.hardVeto()) ineligible = c.vetoReason().isEmpty() ? "veto duro" : c.vetoReason();
        else if (veto <= 0.01) ineligible = "veto quasi totale";
        if (emergency && !safetyCandidate) {
            eligible = false;
            ineligible = "pericolo imminente: solo sicurezza";
        }
        if (inBackoff && !emergency && critical <= 0) {
            eligible = false;
            ineligible = "backoff dopo fallimento";
        }

        double total = (base + memoryPoints + critical) * veto
                - distanceCost - timeCost - resourceCost - bodyCost
                - riskCost - moralCost
                + commitmentBonus + resumeBonus + deadlineBonus + noise;
        if (!eligible) total = -1000.0 + Math.min(0.0, total);
        return new ScoreBreakdown(c.id(), c.kind(), total, eligible, ineligible,
                benefit, base, memoryPoints, critical, veto, distanceCost, timeCost,
                resourceCost, bodyCost, riskCost, moralCost, commitmentBonus,
                resumeBonus, deadlineBonus, noise);
    }

    private double benefit(DecisionContext ctx, DecisionCandidate c) {
        double hungerU = urgency(ctx.hungerSatisfaction(), ctx.childOrSick() ? 1.3 : 1.0);
        double energyU = urgency(ctx.energySatisfaction(),
                1.2 - ctx.diligence() / 250.0);
        double socialU = urgency(ctx.socialSatisfaction(),
                0.6 + ctx.sociability() / 100.0);
        double familyDeficitU = urgency(ctx.familySatisfaction(),
                0.6 + ctx.familyOrientation() / 100.0);
        double familyU = Math.max(familyDeficitU,
                Math.pow(ctx.familyPressure(), 1.5)
                        * (ctx.hasDependents() ? 1.0 : 0.85));
        double safetyU = Math.min(1.0, ctx.threatLevel() * ctx.threatLevel()
                * (ctx.sheltered() ? 0.4 : 1.0)
                + (ctx.sheltered() ? 0.0 : ctx.darkness() * 0.15));
        double healthU = Math.pow(1.0 - ctx.healthFraction(), 2.0);
        double workU = pressureUrgency(Math.max(ctx.workPressure(),
                Math.max(ctx.competenceGap() * (0.5 + ctx.ambition() / 100.0),
                        ctx.wealthGap() * (0.4 + ctx.ambition() / 200.0))));
        double travelU = pressureUrgency(ctx.travelPressure());
        double comfortU = urgency(ctx.comfortSatisfaction(), 0.8);

        double[] terms = {
                hungerU * c.hungerRelief(),
                safetyU * c.safetyGain(),
                workU * c.workProgress(),
                travelU * c.travelProgress(),
                familyU * c.familyValue(),
                energyU * c.restGain(),
                socialU * c.socialGain(),
                healthU * Math.max(c.restGain(), c.safetyGain() * 0.5),
                comfortU * (c.kind() == GoalKind.WORK ? c.workProgress() * 0.5 : 0.0),
        };
        double miss = 1.0;
        for (double t : terms) miss *= 1.0 - BrainCodec.clamp01(t);
        return 1.0 - miss;
    }

    private static double pressureUrgency(double pressure) {
        double p = BrainCodec.clamp01(pressure);
        return p * (0.5 + 0.5 * p);
    }

    private double[] weights(DecisionContext ctx) {
        double[] w = {0.34, 0.22, 0.14, 0.10, 0.10, 0.10};
        w[0] *= 0.9 + ctx.ambition() / 500.0;
        w[1] *= 0.7 + ctx.diligence() / 100.0;
        w[2] *= 0.6 + ctx.sociability() / 100.0;
        w[3] *= 0.8 + ctx.activation() * 0.4;
        w[4] *= 0.6 + ctx.curiosity() / 100.0;
        w[5] *= 0.7 + (100 - ctx.curiosity()) / 200.0;
        double sum = 0;
        for (double v : w) sum += v;
        for (int i = 0; i < w.length; i++) w[i] /= sum;
        return w;
    }

    private double criticalBonus(DecisionContext ctx, DecisionCandidate c) {
        double bonus = 0.0;
        if (ctx.hungerSatisfaction() < 20 && c.hungerRelief() >= 0.5) bonus = Math.max(bonus, 30);
        if (ctx.energySatisfaction() < 15 && c.restGain() >= 0.5) bonus = Math.max(bonus, 30);
        if (ctx.socialSatisfaction() < 15 && c.socialGain() >= 0.5 && c.opportunity() > 0.3) {
            bonus = Math.max(bonus, 30);
        }
        if (ctx.familyPressure() >= 0.9 && c.familyValue() >= 0.5) bonus = Math.max(bonus, 30);
        if (ctx.threatLevel() >= 0.6 && c.safetyGain() >= 0.5) bonus = Math.max(bonus, 30);
        // Due critici insieme (mangiare coi figli da affamato) contano
        // un poco di piu', senza sommare due bonus pieni.
        boolean second = (ctx.hungerSatisfaction() < 20 && c.familyValue() >= 0.5
                && ctx.familyPressure() >= 0.9)
                || (ctx.energySatisfaction() < 15 && c.safetyGain() >= 0.5
                && ctx.threatLevel() >= 0.6);
        if (bonus > 0 && second) bonus += 5;
        return bonus;
    }

    private double effectiveVeto(DecisionContext ctx, DecisionCandidate c, boolean emergency) {
        if (c.hardVeto()) return 0.0;
        double veto = c.vetoFactor();
        // Quasi-veto superabile in disperazione: rubare pane per i
        // figli, uscire nel pericolo per soccorrere. Mai veto duro.
        if (ctx.hungerSatisfaction() < 10
                && (c.kind() == GoalKind.EAT || c.kind() == GoalKind.SEEK_FOOD)) {
            veto = Math.max(veto, 0.55);
        }
        if ((emergency || ctx.familyPressure() >= 0.95)
                && (c.kind() == GoalKind.SAFETY || c.kind() == GoalKind.FAMILY)) {
            veto = Math.max(veto, 0.7);
        }
        return veto;
    }

    private double deterministicNoise(DecisionContext ctx, DecisionCandidate c) {
        long dayBucket = livedTick / 24_000L;
        long h = ctx.seed() ^ (c.id().hashCode() * 0x9E3779B97F4A7C15L) ^ (dayBucket << 17);
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        double unit = ((h >>> 11) & ((1L << 53) - 1)) / (double) (1L << 53); // 0..1
        return (unit * 2.0 - 1.0) * 3.0 * (0.7 + ctx.activation() * 0.6);
    }

    // ---------- Interruzione / ripresa ----------

    private String interruptReason(DecisionContext ctx, DecisionCandidate best,
                                   ScoreBreakdown bestScore, DecisionCandidate currentCandidate,
                                   ScoreBreakdown currentScore, boolean emergency) {
        if (emergency) return "pericolo imminente interrompe tutto";
        if (currentCandidate == null || currentScore == null || !currentScore.eligible()) {
            return "obiettivo in corso non piu' possibile/presente";
        }
        boolean challengerCritical = bestScore.criticalBonus() > 0;
        boolean currentCritical = currentScore.criticalBonus() > 0;
        if (challengerCritical && !currentCritical) {
            return "bisogno critico interrompe l'impegno";
        }
        double margin = bestScore.total() - currentScore.total();
        double switchMargin = switchMargin();
        long elapsed = livedTick - current.startedLivedTick();
        if (elapsed >= current.minCommitmentTicks() && margin > switchMargin) {
            return "sfidante supera impegno+margine di cambio";
        }
        double exceptional = current.progress() >= 0.9 && !current.resumable() ? 35.0 : 25.0;
        if (margin > exceptional) return "occasione eccezionale interrompe";
        if (best.deadlineTicksRemaining() == 0 && best.obligation() >= 0.8 && margin > 4.0) {
            return "scadenza/obbligo urgente interrompe";
        }
        return null;
    }

    private double switchMargin() {
        double margin = 6.0 + current.progress() * 8.0
                + (current.resumable() ? 0.0 : 6.0)
                + current.obligation() * 4.0;
        if (current.progress() >= 0.85) margin += 8.0;
        if (suspended.size() >= MAX_SUSPENDED) margin -= 2.0;
        return Math.min(20.0, Math.max(4.0, margin));
    }

    private DecisionCandidate pickAmongClose(DecisionContext ctx,
                                             List<DecisionCandidate> capped,
                                             List<ScoreBreakdown> ranked,
                                             DecisionCandidate best, ScoreBreakdown bestScore) {
        if (bestScore.criticalBonus() > 0 || isEmergency(ctx)
                || best.deadlineTicksRemaining() == 0) {
            return best;
        }
        List<ScoreBreakdown> close = new ArrayList<>();
        for (ScoreBreakdown s : ranked) {
            if (!s.eligible() || close.size() >= 3) break;
            if (bestScore.total() - s.total() <= 8.0) close.add(s);
        }
        if (close.size() <= 1) return best;
        double temperature = ctx.activation() >= 0.7 ? 3.0 : 6.0;
        double sum = 0;
        double[] weights = new double[close.size()];
        for (int i = 0; i < close.size(); i++) {
            weights[i] = Math.exp((close.get(i).total() - bestScore.total()) / temperature);
            sum += weights[i];
        }
        long h = ctx.seed() ^ (decisionCount * 0x9E3779B97F4A7C15L) ^ best.id().hashCode();
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        double draw = (((h >>> 11) & ((1L << 53) - 1)) / (double) (1L << 53)) * sum;
        for (int i = 0; i < close.size(); i++) {
            draw -= weights[i];
            if (draw <= 0) {
                DecisionCandidate pick = find(capped, close.get(i).candidateId());
                return pick != null ? pick : best;
            }
        }
        return best;
    }

    private GoalCommitment newCommitment(DecisionCandidate c) {
        long deadline = c.deadlineTicksRemaining() >= 0
                ? livedTick + c.deadlineTicksRemaining() : -1L;
        return new GoalCommitment(c.id(), c.kind(), 0.0, "", livedTick, livedTick,
                c.minCommitmentTicks(), c.resumable(), 0, -1L, deadline,
                c.obligation(), -1L, 0);
    }

    private GoalCommitment resumeCommitment(GoalCommitment old, DecisionCandidate c) {
        long deadline = c.deadlineTicksRemaining() >= 0
                ? livedTick + c.deadlineTicksRemaining() : old.deadlineLivedTick();
        return new GoalCommitment(old.id(), c.kind(), old.progress(), old.checkpoint(),
                livedTick, livedTick, c.minCommitmentTicks(), c.resumable(),
                old.failures(), -1L, deadline, Math.max(old.obligation(), c.obligation()),
                -1L, old.interruptCount());
    }

    private GoalCommitment suspendOrAbandonCurrent() {
        if (current == null) return null;
        GoalCommitment old = current;
        current = null;
        boolean worthKeeping = old.resumable()
                && (old.progress() > 0.02 || !old.checkpoint().isEmpty()
                || old.obligation() > 0.0 || old.failures() > 0);
        if (!worthKeeping) return null;
        GoalCommitment suspendedNow = new GoalCommitment(old.id(), old.kind(), old.progress(),
                old.checkpoint(), old.startedLivedTick(), old.lastProgressLivedTick(),
                old.minCommitmentTicks(), old.resumable(), old.failures(),
                old.backoffUntilLivedTick(), old.deadlineLivedTick(), old.obligation(),
                livedTick, old.interruptCount() + 1);
        pushSuspended(suspendedNow);
        return suspendedNow;
    }

    private void pushSuspended(GoalCommitment goal) {
        suspended.removeIf(g -> g.id().equals(goal.id()));
        while (suspended.size() >= MAX_SUSPENDED) {
            int weakest = 0;
            for (int i = 1; i < suspended.size(); i++) {
                if (retention(suspended.get(i)) < retention(suspended.get(weakest))) weakest = i;
            }
            suspended.remove(weakest);
        }
        suspended.add(goal);
    }

    private double retention(GoalCommitment g) {
        double ageDays = Math.max(0.0, (livedTick - g.suspendedAtLivedTick()) / 24_000.0);
        return g.progress() * 2.0 + g.obligation() - ageDays * 0.1 - g.failures() * 0.3;
    }

    private void pruneSuspended() {
        suspended.removeIf(g -> g.failures() >= MAX_FAILURES
                || (g.suspendedAtLivedTick() >= 0
                && livedTick - g.suspendedAtLivedTick() > SUSPENDED_EXPIRY_TICKS
                && g.progress() < 0.9));
    }

    private GoalCommitment findSuspended(String id) {
        for (GoalCommitment g : suspended) if (g.id().equals(id)) return g;
        return null;
    }

    private GoalCommitment takeSuspended(String id) {
        GoalCommitment found = findSuspended(id);
        if (found != null) suspended.remove(found);
        return found;
    }

    private static DecisionCandidate find(List<DecisionCandidate> list, String id) {
        for (DecisionCandidate c : list) if (c.id().equals(id)) return c;
        return null;
    }

    private static ScoreBreakdown scoreOf(List<ScoreBreakdown> ranked, String id) {
        for (ScoreBreakdown s : ranked) if (s.candidateId().equals(id)) return s;
        return null;
    }

    /**
     * Tetto candidate con ritenzione prioritaria: sicurezza, rimedi
     * critici, impegno corrente e sospesi non vengono mai tagliati
     * da una lista generata male.
     */
    private List<DecisionCandidate> capCandidates(DecisionContext ctx,
                                                  List<DecisionCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        List<DecisionCandidate> clean = new ArrayList<>();
        for (DecisionCandidate c : candidates) if (c != null) clean.add(c);
        if (clean.size() <= MAX_CANDIDATES) return clean;
        DecisionContext context = ctx == null ? DecisionContext.builder().build() : ctx;
        List<DecisionCandidate> priority = new ArrayList<>();
        List<DecisionCandidate> rest = new ArrayList<>();
        for (DecisionCandidate c : clean) {
            boolean keep = c.kind() == GoalKind.SAFETY
                    || criticalBonus(context, c) > 0
                    || (current != null && current.id().equals(c.id()))
                    || findSuspended(c.id()) != null;
            (keep ? priority : rest).add(c);
        }
        List<DecisionCandidate> out = new ArrayList<>(priority);
        for (DecisionCandidate c : rest) {
            if (out.size() >= MAX_CANDIDATES) break;
            out.add(c);
        }
        return out.size() > MAX_CANDIDATES
                ? new ArrayList<>(out.subList(0, MAX_CANDIDATES)) : out;
    }

    // ---------- Serializzazione primitiva ----------

    /** Stato impegni/orologio vissuto come mappe/liste primitive. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = BrainCodec.newMap();
        map.put("version", 1);
        map.put("livedTick", livedTick);
        map.put("decisionCount", decisionCount);
        if (current != null) map.put("current", commitmentToMap(current));
        List<Object> list = new ArrayList<>();
        for (GoalCommitment g : suspended) list.add(commitmentToMap(g));
        map.put("suspended", list);
        return map;
    }

    /** Ricostruzione tollerante: chiavi assenti/sporche = stato pulito. */
    public static DecisionEngine fromMap(Map<String, Object> map) {
        DecisionEngine engine = new DecisionEngine();
        if (map == null) return engine;
        engine.livedTick = Math.max(0L, BrainCodec.getLong(map, "livedTick", 0L));
        engine.decisionCount = Math.max(0L, BrainCodec.getLong(map, "decisionCount", 0L));
        Map<String, Object> currentMap = BrainCodec.getMap(map, "current");
        if (!currentMap.isEmpty()) engine.current = commitmentFromMap(currentMap);
        for (Map<String, Object> entry : BrainCodec.getMapList(map, "suspended")) {
            GoalCommitment g = commitmentFromMap(entry);
            if (g != null && (engine.current == null || !g.id().equals(engine.current.id()))) {
                engine.pushSuspended(g);
            }
        }
        engine.pruneSuspended();
        return engine;
    }

    private static Map<String, Object> commitmentToMap(GoalCommitment g) {
        Map<String, Object> map = BrainCodec.newMap();
        map.put("id", g.id());
        map.put("kind", g.kind().name());
        map.put("progress", g.progress());
        map.put("checkpoint", g.checkpoint());
        map.put("started", g.startedLivedTick());
        map.put("lastProgress", g.lastProgressLivedTick());
        map.put("minCommitment", g.minCommitmentTicks());
        map.put("resumable", g.resumable());
        map.put("failures", g.failures());
        map.put("backoffUntil", g.backoffUntilLivedTick());
        map.put("deadline", g.deadlineLivedTick());
        map.put("obligation", g.obligation());
        map.put("suspendedAt", g.suspendedAtLivedTick());
        map.put("interrupts", g.interruptCount());
        return map;
    }

    private static GoalCommitment commitmentFromMap(Map<String, Object> map) {
        String id = BrainCodec.sanitize(BrainCodec.getString(map, "id", ""), 96);
        if (id.isEmpty()) return null;
        GoalKind kind;
        try {
            kind = GoalKind.valueOf(BrainCodec.getString(map, "kind", "WORK"));
        } catch (IllegalArgumentException e) {
            kind = GoalKind.WORK;
        }
        return new GoalCommitment(id, kind,
                BrainCodec.getDouble(map, "progress", 0.0),
                BrainCodec.getString(map, "checkpoint", ""),
                BrainCodec.getLong(map, "started", 0L),
                BrainCodec.getLong(map, "lastProgress", 0L),
                BrainCodec.getLong(map, "minCommitment", 200L),
                BrainCodec.getBoolean(map, "resumable", true),
                BrainCodec.getInt(map, "failures", 0),
                BrainCodec.getLong(map, "backoffUntil", -1L),
                BrainCodec.getLong(map, "deadline", -1L),
                BrainCodec.getDouble(map, "obligation", 0.0),
                BrainCodec.getLong(map, "suspendedAt", -1L),
                BrainCodec.getInt(map, "interrupts", 0));
    }
}
