package it.alex.npclife.objective;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Nucleo obiettivi generale (principio Alex, usato dappertutto):
 * obiettivo -> requisiti mancanti -> sotto-incarichi assegnati ->
 * progresso visibile -> completamento/ricompensa -> prossimo obiettivo.
 *
 * Logica pura, zero import Minecraft: gli adapter di ogni dominio
 * (individuo, famiglia, campo/villaggio/citta', lavoro, costruzione,
 * economia, commercio, difesa, cultura, esplorazione) forniscono le
 * metriche vere misurate nel mondo; il motore sceglie UN obiettivo
 * principale alla volta e il suo prossimo sotto-incarico concreto.
 * Anti-confusione: mai idle se un obiettivo incompleto ha un passo
 * eseguibile; cambio obiettivo solo per priorita' superiore o
 * completamento (isteresi sul focus corrente).
 */
public final class ObjectiveEngine {
    private ObjectiveEngine() {}

    public enum Scope { INDIVIDUAL, FAMILY, CAMP, VILLAGE, CITY, BUSINESS, GROUP }
    public enum Domain { SURVIVAL, FAMILY, SETTLEMENT, WORK, BUILDING,
        ECONOMY, TRADE, DEFENCE, CULTURE, EXPLORATION }

    /** Requisito misurabile: metrica vera >= target. taskKind = sotto-incarico. */
    public record Requirement(String metric, double target, String taskKind,
                              String label) {}

    /** Obiettivo verificabile con priorita' (piu' alta = prima). */
    public record Objective(String id, Scope scope, Domain domain, int priority,
                            String label, List<Requirement> requirements) {}

    /** Esito valutazione: obiettivo scelto, requisito mancante, progresso 0..1. */
    public record Focus(String objectiveId, String taskKind, String label,
                        double progress, boolean complete) {
        public static final Focus NONE = new Focus("", "", "", 1.0, true);
        public boolean hasTask() { return !taskKind.isEmpty(); }
    }

    /** Progresso 0..1: media dei requisiti clampati. */
    public static double progress(Objective objective, Map<String, Double> metrics) {
        if (objective.requirements().isEmpty()) return 1.0;
        double sum = 0.0;
        for (Requirement r : objective.requirements()) {
            double value = metrics.getOrDefault(r.metric(), 0.0);
            sum += r.target() <= 0 ? 1.0
                    : Math.max(0.0, Math.min(1.0, value / r.target()));
        }
        return sum / objective.requirements().size();
    }

    public static boolean isComplete(Objective objective, Map<String, Double> metrics) {
        for (Requirement r : objective.requirements()) {
            if (metrics.getOrDefault(r.metric(), 0.0) < r.target()) return false;
        }
        return true;
    }

    /** Primo requisito mancante = prossimo sotto-incarico concreto. */
    public static Requirement nextMissing(Objective objective, Map<String, Double> metrics) {
        for (Requirement r : objective.requirements()) {
            if (metrics.getOrDefault(r.metric(), 0.0) < r.target()) return r;
        }
        return null;
    }

    /**
     * Sceglie il focus: obiettivo incompleto a priorita' piu' alta.
     * Isteresi anti-confusione: il focus corrente resta se ancora
     * incompleto e nessun obiettivo lo supera di almeno hysteresis
     * punti di priorita' (cambio solo per priorita' superiore vera).
     */
    public static Focus chooseFocus(List<Objective> objectives,
                                    Map<String, Double> metrics,
                                    String currentObjectiveId, int hysteresis) {
        List<Objective> open = new ArrayList<>();
        for (Objective o : objectives) {
            if (!isComplete(o, metrics)) open.add(o);
        }
        if (open.isEmpty()) return Focus.NONE;
        open.sort(Comparator.comparingInt(Objective::priority).reversed());
        Objective best = open.get(0);
        Objective current = null;
        for (Objective o : open) {
            if (o.id().equals(currentObjectiveId)) { current = o; break; }
        }
        Objective chosen = current != null
                && best.priority() - current.priority() < Math.max(1, hysteresis)
                ? current : best;
        Requirement missing = nextMissing(chosen, metrics);
        return new Focus(chosen.id(),
                missing == null ? "" : missing.taskKind(),
                missing == null ? chosen.label() : missing.label(),
                progress(chosen, metrics), false);
    }

    /**
     * Tappe campo iniziali (adapter campo): letti per tutti, cibo,
     * legno, pietra, utensili, casa. Target scalati sulla popolazione.
     * Metriche attese: beds, population, food, wood, stone, tools, house.
     */
    public static List<Objective> campStarterObjectives(int population) {
        int pop = Math.max(1, population);
        return List.of(
            new Objective("camp_beds", Scope.CAMP, Domain.SETTLEMENT, 90,
                "Letti per tutti", List.of(
                    new Requirement("beds", pop, "lana", "lana per i letti"))),
            new Objective("camp_food", Scope.CAMP, Domain.SURVIVAL, 80,
                "Scorta di cibo", List.of(
                    new Requirement("food", pop * 3.0, "cibo", "cibo per il campo"))),
            new Objective("camp_wood", Scope.CAMP, Domain.WORK, 70,
                "Scorta di legno", List.of(
                    new Requirement("wood", 48, "legno", "legno per il campo"))),
            new Objective("camp_stone", Scope.CAMP, Domain.WORK, 60,
                "Scorta di pietra", List.of(
                    new Requirement("stone", 24, "pietra", "pietra per il campo"))),
            new Objective("camp_tools", Scope.CAMP, Domain.WORK, 50,
                "Utensili di pietra", List.of(
                    new Requirement("tools", pop, "pietra", "pietra per gli utensili"))),
            new Objective("camp_house", Scope.CAMP, Domain.BUILDING, 40,
                "Casa del campo", List.of(
                    new Requirement("house", 1, "costruzione", "costruire la casa"))));
    }
}
