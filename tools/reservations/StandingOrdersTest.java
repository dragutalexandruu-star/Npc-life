import it.alex.npclife.objective.ObjectiveEngine;
import it.alex.npclife.objective.ReservationBoard;
import it.alex.npclife.objective.SettlementAudit;
import it.alex.npclife.objective.StandingOrders;
import it.alex.npclife.objective.StandingOrders.BuildingPlan;
import it.alex.npclife.objective.StandingOrders.Capacity;
import it.alex.npclife.objective.StandingOrders.Config;
import it.alex.npclife.objective.StandingOrders.Deficit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Test puri standing orders + K (solo JDK, assert attivi con -ea). */
public class StandingOrdersTest {
    static int checks = 0;
    static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }
    static Deficit byMetric(List<Deficit> ds, String metric) {
        return ds.stream().filter(d -> d.metric().equals(metric)).findFirst()
                .orElseThrow(() -> new AssertionError("manca " + metric));
    }
    // audit: pop, adulti, lettiClaimed, lettiPlaced, cibo, legno, pietra,
    // ferro, lana, utensili, case, casse, banchi, recinto, cancello, raggio
    static SettlementAudit audit(int pop, int bedsClaimed, int bedsPlaced,
                                 int food, int wood, int stone) {
        return new SettlementAudit(pop, pop, bedsClaimed, bedsPlaced, food,
                wood, stone, 0, 0, 0, 0, 1, 1, true, true, 8);
    }

    public static void main(String[] args) {
        Config cfg = Config.defaults();

        // Campo nuovo da 5: niente letti/cibo/legno/pietra.
        List<Deficit> ds = StandingOrders.evaluate(audit(5, 0, 0, 0, 0, 0),
                cfg, null, Map.of(), Set.of());
        check(byMetric(ds, "letti").target() == 5
                && byMetric(ds, "letti").missing() == 5, "1 letto a testa");
        check(byMetric(ds, "letti").toPost() == 15, "letti mancanti = lana x3");
        check(byMetric(ds, "cibo").target() == 15, "cibo 3 giorni x 5 persone");
        check(byMetric(ds, "legno").target() == 48
                && byMetric(ds, "pietra").target() == 24, "scorte base attuali");
        check(ds.get(0).metric().equals("letti"), "letti priorita' massima");
        check(byMetric(ds, "cassa").satisfied()
                && byMetric(ds, "banco").satisfied(), "cassa/banco minimi ok");

        // Ponte legacy: cibo scala con la popolazione, non 12 fisso.
        check(StandingOrders.legacyCampNeedTarget("cibo", 5, cfg) == 15, "legacy cibo pop5");
        check(StandingOrders.legacyCampNeedTarget("cibo", 20, cfg) == 60, "legacy cibo pop20");
        check(StandingOrders.legacyCampNeedTarget("legno", 20, cfg) == 48, "legacy legno");
        check(StandingOrders.legacyCampNeedTarget("ignoto", 5, cfg) == 0, "legacy ignoto");

        // Isteresi: stock a meta' target non apre da solo, ma resta
        // aperto se era gia' aperto, e si chiude solo a target.
        SettlementAudit half = audit(5, 5, 5, 15, 30, 24); // legno 30/48
        List<Deficit> closed = StandingOrders.evaluate(half, cfg, null,
                Map.of(), Set.of());
        check(!byMetric(closed, "legno").active(), "30/48 non apre (soglia meta')");
        List<Deficit> stillOpen = StandingOrders.evaluate(half, cfg, null,
                Map.of(), Set.of("legno"));
        check(byMetric(stillOpen, "legno").active()
                && byMetric(stillOpen, "legno").toPost() == 18,
                "gia' aperto resta fino a target");
        SettlementAudit low = audit(5, 5, 5, 15, 10, 24);
        check(byMetric(StandingOrders.evaluate(low, cfg, null, Map.of(),
                Set.of()), "legno").active(), "10/48 apre");

        // In volo sottratto una volta sola: lana in volo copre prima i
        // letti (priorita' 90), la scorta lana pubblica il resto.
        List<Deficit> flying = StandingOrders.evaluate(audit(5, 0, 0, 15, 48, 24),
                cfg, null, Map.of("lana", 15), Set.of());
        check(byMetric(flying, "letti").toPost() == 0, "lana in volo copre i letti");
        check(byMetric(flying, "lana").toPost() == 6, "scorta lana resta da pubblicare");

        // Prossimo edificio: materiali dal piano meno stock.
        BuildingPlan hut = new BuildingPlan("capanna 2",
                Map.of("legno", 96, "pietra", 32), 40);
        List<Deficit> withHut = StandingOrders.evaluate(
                audit(5, 5, 5, 15, 48, 24), cfg, hut, Map.of(), Set.of());
        List<Deficit> hutWood = withHut.stream()
                .filter(d -> d.label().contains("capanna")).toList();
        check(hutWood.size() == 2, "due materiali edificio");
        check(hutWood.stream().anyMatch(d -> d.metric().equals("legno")
                && d.missing() == 48 && d.active()), "legno capanna: 96-48 stock");
        check(hutWood.stream().anyMatch(d -> d.metric().equals("pietra")
                && d.missing() == 8), "pietra capanna: 32-24 stock");

        // Pubblicazione in bacheca: aggrega per taskKind, dedupe, e
        // ripubblicare lo stesso audit non duplica.
        ReservationBoard board = new ReservationBoard();
        List<Deficit> starter = StandingOrders.evaluate(audit(5, 0, 0, 0, 0, 0),
                cfg, null, Map.of(), Set.of());
        List<ReservationBoard.Task> posted = StandingOrders.publishToBoard(
                board, starter, 1000);
        check(posted.stream().anyMatch(t -> t.kind().equals("lana")
                && t.quantity() == 21), "lana aggregata letti+scorta=15+6");
        check(posted.stream().noneMatch(t -> t.kind().equals("costruzione")),
                "costruzione non e' task di raccolta");
        int before = board.taskCount();
        StandingOrders.publishToBoard(board, starter, 1600);
        check(board.taskCount() == before, "ripubblicazione idempotente");
        // Chi prende il task lo mette in volo: il prossimo audit
        // pubblica solo il resto scoperto.
        UUID npc = UUID.randomUUID();
        ReservationBoard.Task lana = posted.stream()
                .filter(t -> t.kind().equals("lana")).findFirst().orElseThrow();
        check(board.claimTask(lana.id(), npc, 1600), "NPC prende lana");
        List<Deficit> next = StandingOrders.evaluate(audit(5, 0, 0, 0, 0, 0),
                cfg, null, board.inFlightByKind(1600),
                StandingOrders.openMetrics(starter));
        check(byMetric(next, "letti").toPost() == 0
                && byMetric(next, "lana").toPost() == 0,
                "in volo copre tutto il deficit lana");

        // Obiettivi per ObjectiveEngine: target coerenti, focus sui letti.
        List<ObjectiveEngine.Objective> objectives = StandingOrders.toObjectives(
                audit(5, 0, 0, 0, 0, 0), cfg, null);
        ObjectiveEngine.Focus focus = ObjectiveEngine.chooseFocus(objectives,
                Map.of("beds", 0.0, "food", 0.0, "wood", 0.0, "stone", 0.0,
                        "tools", 0.0, "house", 0.0, "cassa", 1.0, "banco", 1.0,
                        "ferro", 0.0, "lana", 0.0),
                "", 15);
        check(focus.objectiveId().equals("standing_letti")
                && focus.taskKind().equals("lana"), "focus letti/lana: " + focus);

        // K: collo cibo, letti, lavoro, crescita libera, sopra K.
        Capacity foodBound = StandingOrders.carryingCapacity(
                audit(5, 5, 5, 15, 48, 24), cfg, 0);
        check(foodBound.kFood() == 5 && foodBound.k() == 5
                && foodBound.foodDaysLeft() == 3.0, "K cibo=5, 3 giorni");
        check(!foodBound.canGrow() && !foodBound.overCapacity(), "a K esatto");
        Capacity bedBound = StandingOrders.carryingCapacity(
                audit(5, 2, 2, 90, 48, 24), cfg, 0);
        check(bedBound.k() == 2
                && bedBound.bottleneck() == StandingOrders.Bottleneck.BEDS
                && bedBound.overCapacity(), "collo letti, sopra K");
        check(bedBound.nextBuildingHint().contains("letti"), "hint prossimo edificio");
        Capacity workBound = StandingOrders.carryingCapacity(
                audit(5, 5, 5, 90, 48, 24), cfg, 3);
        check(workBound.k() == 3
                && workBound.bottleneck() == StandingOrders.Bottleneck.WORK,
                "collo lavoro (slot forniti)");
        Capacity free = StandingOrders.carryingCapacity(
                audit(3, 5, 5, 90, 48, 24), cfg, 5);
        check(free.canGrow()
                && free.bottleneck() == StandingOrders.Bottleneck.NONE,
                "sotto K: crescita libera");
        // Config cibo a 0 giorni: il cibo non limita K.
        Config noFoodLimit = new Config(0, 1, 1, 48, 24, 6, 6, true, 1, 1, 0.5);
        check(StandingOrders.carryingCapacity(audit(5, 5, 5, 0, 0, 0),
                noFoodLimit, 0).k() == 5, "cibo non limita se giorni=0");

        // Config sporca clampata, audit nullo sicuro.
        Config dirty = new Config(-5, 999, -1, -10, 0, 0, 0, true, -1, 0,
                Double.NaN);
        check(dirty.foodDays() == 0 && dirty.foodPerPersonPerDay() == 16
                && dirty.openFraction() == 0.5, "config clampata");
        check(StandingOrders.evaluate(null, cfg, null, null, null).isEmpty(),
                "audit nullo");
        check(StandingOrders.summary(audit(5, 0, 0, 0, 0, 0), cfg, null, 0)
                .contains("K="), "summary debug");

        System.out.println("StandingOrdersTest OK (" + checks + " controlli)");
    }
}
