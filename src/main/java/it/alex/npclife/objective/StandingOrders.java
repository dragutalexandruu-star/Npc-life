package it.alex.npclife.objective;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Standing orders del campo: scorte-obiettivo che generano lavori.
 *
 * <p>Principio (STRUTTURA_INTELLIGENZA.md §5, RICERCA_GENERALE.md §3):
 * cibo per N giorni, un letto a testa, materiali del prossimo edificio,
 * difesa minima. Il deficit genera automaticamente task in bacheca;
 * quando la scorta e' raggiunta i lavori si chiudono da soli. La
 * capacita' portante K = min(cibo, letti, lavoro) dice se il campo puo'
 * crescere e qual e' il collo: il collo di K e' il prossimo edificio.</p>
 *
 * <p>Unica fonte dei target: oggi gli stessi numeri vivono in due posti
 * e divergono (ObjectiveEngine.campStarterObjectives: cibo = pop*3;
 * NpcEntity.campNeedTarget: cibo = 12 fisso, legno 48, pietra 24,
 * ferro 6, lana 6). Qui i target sono derivati da popolazione e config,
 * e {@link #legacyCampNeedTarget} da' all'integratore un ponte con le
 * stesse chiavi stringa ("legno"/"pietra"/"cibo"/"ferro"/"lana").</p>
 *
 * <p>Logica pura: entra un {@link SettlementAudit} (fotografia vera),
 * escono deficit ordinati per priorita', obiettivi per ObjectiveEngine
 * e K. Isteresi anti-oscillazione: un ordine si APRE quando lo stock
 * scende sotto {@code openFraction} del target (come l'attuale
 * "nasce solo se manca davvero", stock &lt; target/2) e si CHIUDE solo
 * a target raggiunto; chi e' gia' aperto resta aperto fino in fondo.</p>
 *
 * <p>Anti doppio conteggio: le quantita' gia' in volo (task assegnati
 * in ReservationBoard.inFlightByKind) si sottraggono dal deficit da
 * pubblicare, cosi' due NPC non raccolgono per lo stesso buco.</p>
 */
public final class StandingOrders {
    private StandingOrders() {}

    /** Metriche note (stesse chiavi di SettlementAudit.metrics/campStock). */
    public static final String FOOD = "cibo";
    public static final String BEDS = "letti";
    public static final String WOOD = "legno";
    public static final String STONE = "pietra";
    public static final String IRON = "ferro";
    public static final String WOOL = "lana";
    public static final String TOOLS = "utensili";
    public static final String HOUSE = "casa";
    public static final String CHEST = "cassa";
    public static final String BENCH = "banco";

    /**
     * Configurazione scorte-obiettivo. Default allineati ai numeri
     * attuali del campo starter: cibo 3 giorni x 1 unita'/persona/giorno
     * (= pop*3 di ObjectiveEngine), legno 48, pietra 24, ferro 6,
     * lana 6 (= campNeedTarget), 1 letto a testa, utensile di pietra
     * per adulto, 1 cassa e 1 banco minimi.
     */
    public record Config(int foodDays, int foodPerPersonPerDay,
                         int bedsPerPerson, int woodBase, int stoneBase,
                         int ironBase, int woolBase, boolean toolsPerAdult,
                         int minChests, int minBenches, double openFraction) {
        public Config {
            foodDays = clamp(foodDays, 0, 30);
            foodPerPersonPerDay = clamp(foodPerPersonPerDay, 0, 16);
            bedsPerPerson = clamp(bedsPerPerson, 0, 4);
            woodBase = clamp(woodBase, 0, 4096);
            stoneBase = clamp(stoneBase, 0, 4096);
            ironBase = clamp(ironBase, 0, 1024);
            woolBase = clamp(woolBase, 0, 1024);
            minChests = clamp(minChests, 0, 64);
            minBenches = clamp(minBenches, 0, 64);
            openFraction = Double.isFinite(openFraction)
                    ? Math.max(0.0, Math.min(1.0, openFraction)) : 0.5;
        }
        public static Config defaults() {
            return new Config(3, 1, 1, 48, 24, 6, 6, true, 1, 1, 0.5);
        }
        private static int clamp(int v, int lo, int hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }

    /**
     * Prossimo edificio pianificato: materiali che servono davvero
     * (diff blueprint), per metrica. Il deficit materiali = piano -
     * stock - in volo. Nome libero per dialoghi/debug ("capanna 2").
     */
    public record BuildingPlan(String name, Map<String, Integer> materials,
                               int priority) {
        public BuildingPlan {
            name = name == null ? "" : name;
            materials = materials == null ? Map.of() : Map.copyOf(materials);
        }
    }

    /**
     * Deficit di un ordine permanente. missing = quanto manca allo
     * stock vero; toPost = quanto pubblicare in bacheca (missing meno
     * in volo, mai negativo). active = ordine aperto adesso (isteresi).
     */
    public record Deficit(String metric, String taskKind, int priority,
                          int target, int current, int missing, int toPost,
                          boolean active, String label) {
        public boolean satisfied() { return missing <= 0; }
    }

    /** Collo di bottiglia della capacita' portante. */
    public enum Bottleneck { FOOD, BEDS, WORK, NONE }

    /**
     * Capacita' portante K morbida = min(cibo, letti, lavoro)
     * (RICERCA_GENERALE.md, tema 10). kFood = persone nutribili per
     * foodDays giorni con lo stock attuale; kBeds = posti letto veri
     * (teste piazzate: la coppia condivide, quindi e' un minimo
     * prudente); kWork = slot di lavoro forniti dal chiamante
     * (ruoli/posti banco/cantiere), o gli adulti se non noto.
     */
    public record Capacity(int population, int kFood, int kBeds, int kWork,
                           int k, double foodDaysLeft, Bottleneck bottleneck) {
        /** Il campo puo' accogliere/crescere senza scendere sotto K. */
        public boolean canGrow() { return population < k; }
        /** Sopra K: prima scorte/letti/lavoro, niente nuove bocche. */
        public boolean overCapacity() { return population > k; }
        /** Prossimo edificio suggerito dal collo di K. */
        public String nextBuildingHint() {
            return switch (bottleneck) {
                case FOOD -> "colture/deposito cibo";
                case BEDS -> "casa/letti";
                case WORK -> "banco/officina/posti di lavoro";
                case NONE -> "nessun collo: crescita libera";
            };
        }
    }

    // Priorita' allineate a ObjectiveEngine.campStarterObjectives.
    public static final int PRIO_BEDS = 90;
    public static final int PRIO_FOOD = 80;
    public static final int PRIO_WOOD = 70;
    public static final int PRIO_STONE = 60;
    public static final int PRIO_TOOLS = 50;
    public static final int PRIO_BUILDING = 40;
    public static final int PRIO_IRON = 45;
    public static final int PRIO_CHEST_BENCH = 65;

    /**
     * Valuta tutti gli ordini permanenti contro l'audit vero.
     *
     * @param audit fotografia del campo (popolazione, letti, scorte)
     * @param config scorte-obiettivo
     * @param nextBuilding prossimo edificio pianificato, o null
     * @param inFlightByKind quantita' gia' assegnate per taskKind
     *                       (ReservationBoard.inFlightByKind), o null
     * @param alreadyOpen metriche con ordine gia' aperto (isteresi), o null
     * @return deficit attivi e soddisfatti, priorita' alta prima;
     *         i soddisfatti hanno missing=0 (chiusura automatica)
     */
    public static List<Deficit> evaluate(SettlementAudit audit, Config config,
                                         BuildingPlan nextBuilding,
                                         Map<String, Integer> inFlightByKind,
                                         Set<String> alreadyOpen) {
        if (audit == null) return List.of();
        Config cfg = config == null ? Config.defaults() : config;
        Map<String, Integer> inFlight = inFlightByKind == null
                ? Map.of() : inFlightByKind;
        Set<String> open = alreadyOpen == null ? Set.of() : alreadyOpen;
        int pop = Math.max(1, audit.population());
        int adults = Math.max(0, audit.adults());

        List<Deficit> out = new ArrayList<>();
        // Letti: il task e' la lana (3 a letto) finche' manca il letto
        // vero; current conta i letti assegnati/piazzati come in metrics().
        int bedsCurrent = Math.max(audit.bedsClaimed(),
                Math.min(audit.bedsPlaced(), pop));
        out.add(deficit(BEDS, WOOL, PRIO_BEDS, pop * cfg.bedsPerPerson(),
                bedsCurrent, inFlight, open, cfg, "letti per tutti"));
        out.add(deficit(FOOD, FOOD, PRIO_FOOD,
                pop * cfg.foodDays() * cfg.foodPerPersonPerDay(),
                audit.food(), inFlight, open, cfg,
                "cibo per " + cfg.foodDays() + " giorni"));
        out.add(deficit(CHEST, WOOD, PRIO_CHEST_BENCH, cfg.minChests(),
                audit.chests(), inFlight, open, cfg, "cassa comune"));
        out.add(deficit(BENCH, WOOD, PRIO_CHEST_BENCH, cfg.minBenches(),
                audit.benches(), inFlight, open, cfg, "banco da lavoro"));
        out.add(deficit(WOOD, WOOD, PRIO_WOOD, cfg.woodBase(),
                audit.wood(), inFlight, open, cfg, "scorta di legno"));
        out.add(deficit(STONE, STONE, PRIO_STONE, cfg.stoneBase(),
                audit.stone(), inFlight, open, cfg, "scorta di pietra"));
        out.add(deficit(IRON, IRON, PRIO_IRON, cfg.ironBase(),
                audit.iron(), inFlight, open, cfg, "scorta di ferro"));
        out.add(deficit(WOOL, WOOL, PRIO_BEDS - 5, cfg.woolBase(),
                audit.wool(), inFlight, open, cfg, "scorta di lana"));
        if (cfg.toolsPerAdult()) {
            out.add(deficit(TOOLS, STONE, PRIO_TOOLS, adults,
                    audit.toolsStonePlus(), inFlight, open, cfg,
                    "utensili di pietra per gli adulti"));
        }
        out.add(deficit(HOUSE, "costruzione", PRIO_BUILDING, 1,
                audit.houses() > 0 ? 1 : 0, inFlight, open, cfg,
                "casa del campo"));
        if (nextBuilding != null) {
            for (Map.Entry<String, Integer> e
                    : nextBuilding.materials().entrySet()) {
                String metric = e.getKey();
                int needed = e.getValue() == null ? 0 : e.getValue();
                if (metric == null || needed <= 0) continue;
                int current = stockOf(audit, metric);
                // Materiali edificio: si apre subito (il cantiere aspetta
                // i materiali, niente soglia meta'), priorita' del piano.
                out.add(new Deficit(metric, taskKindFor(metric),
                        nextBuilding.priority(), needed, current,
                        Math.max(0, needed - current),
                        Math.max(0, needed - current),
                        current < needed,
                        "materiali " + nextBuilding.name() + ": " + metric));
            }
        }
        out.sort(Comparator.comparingInt(Deficit::priority).reversed()
                .thenComparing(Deficit::metric));
        // Sottrazione in-volo una volta sola per taskKind, in ordine di
        // priorita': il deficit piu' urgente assorbe il lavoro gia'
        // assegnato, gli altri pubblicano solo il resto scoperto.
        Map<String, Integer> remainingInFlight = new LinkedHashMap<>(inFlight);
        List<Deficit> net = new ArrayList<>(out.size());
        for (Deficit d : out) {
            int flying = Math.max(0,
                    remainingInFlight.getOrDefault(d.taskKind(), 0));
            int absorbed = Math.min(flying, d.toPost());
            remainingInFlight.put(d.taskKind(), flying - absorbed);
            net.add(absorbed == 0 ? d : new Deficit(d.metric(), d.taskKind(),
                    d.priority(), d.target(), d.current(), d.missing(),
                    d.toPost() - absorbed, d.active(), d.label()));
        }
        return List.copyOf(net);
    }

    private static Deficit deficit(String metric, String taskKind, int priority,
                                   int target, int current,
                                   Map<String, Integer> inFlight,
                                   Set<String> alreadyOpen, Config cfg,
                                   String label) {
        int missing = Math.max(0, target - current);
        // Isteresi: apre sotto openFraction del target, chiude a target.
        boolean active = missing > 0 && (alreadyOpen.contains(metric)
                || current < target * cfg.openFraction()
                || target <= 1);
        // Il deficit letti si raccoglie in lana: 3 unita' per letto
        // mancante. In volo e' gia' in unita' del taskKind (lana).
        int missingInTaskUnits = BEDS.equals(metric) ? missing * 3 : missing;
        // Lordo: l'in-volo si sottrae una volta sola per taskKind in
        // evaluate(), altrimenti letti+lana lo conterebbero due volte.
        int toPost = active ? missingInTaskUnits : 0;
        return new Deficit(metric, taskKind, priority, target, current,
                missing, toPost, active, label);
    }

    /** Stock vero per metrica dall'audit (0 se metrica ignota). */
    public static int stockOf(SettlementAudit audit, String metric) {
        if (audit == null || metric == null) return 0;
        return switch (metric) {
            case FOOD -> audit.food();
            case WOOD -> audit.wood();
            case STONE -> audit.stone();
            case IRON -> audit.iron();
            case WOOL -> audit.wool();
            case BEDS -> audit.bedsPlaced();
            case TOOLS -> audit.toolsStonePlus();
            case HOUSE -> audit.houses();
            case CHEST -> audit.chests();
            case BENCH -> audit.benches();
            default -> 0;
        };
    }

    /** taskKind di raccolta per una metrica (chiavi campNeed esistenti). */
    public static String taskKindFor(String metric) {
        if (metric == null) return "";
        return switch (metric) {
            case BEDS, WOOL -> WOOL;
            case TOOLS -> STONE;
            case CHEST, BENCH -> WOOD;
            case HOUSE -> "costruzione";
            default -> metric;
        };
    }

    /**
     * Obiettivi per ObjectiveEngine derivati dagli standing orders:
     * sostituisce campStarterObjectives(pop) con target coerenti
     * (cibo a giorni, materiali prossimo edificio inclusi). Le metriche
     * sono quelle di SettlementAudit.metrics() piu' ferro/lana/casse/
     * banchi, che l'integratore aggiunge alla mappa metriche.
     */
    public static List<ObjectiveEngine.Objective> toObjectives(
            SettlementAudit audit, Config config, BuildingPlan nextBuilding) {
        List<Deficit> deficits = evaluate(audit, config, nextBuilding,
                Map.of(), Set.of());
        List<ObjectiveEngine.Objective> out = new ArrayList<>();
        for (Deficit d : deficits) {
            if (d.target() <= 0) continue;
            out.add(new ObjectiveEngine.Objective(
                    "standing_" + d.metric(),
                    ObjectiveEngine.Scope.CAMP,
                    d.metric().equals(FOOD)
                            ? ObjectiveEngine.Domain.SURVIVAL
                            : d.metric().equals(HOUSE)
                                ? ObjectiveEngine.Domain.BUILDING
                                : ObjectiveEngine.Domain.SETTLEMENT,
                    d.priority(), d.label(),
                    List.of(new ObjectiveEngine.Requirement(
                            metricKeyForEngine(d.metric()), d.target(),
                            d.taskKind(), d.label()))));
        }
        return List.copyOf(out);
    }

    /** Chiave metrica nella mappa di SettlementAudit.metrics(). */
    public static String metricKeyForEngine(String metric) {
        return switch (metric == null ? "" : metric) {
            case BEDS -> "beds";
            case FOOD -> "food";
            case WOOD -> "wood";
            case STONE -> "stone";
            case TOOLS -> "tools";
            case HOUSE -> "house";
            default -> metric; // ferro/lana/cassa/banco: da aggiungere in metrics()
        };
    }

    /**
     * Ponte col codice attuale: target per le chiavi campNeed
     * ("legno"/"pietra"/"cibo"/"ferro"/"lana"), derivato da pop e
     * config invece che fisso. Sostituisce NpcEntity.campNeedTarget
     * senza cambiare le chiavi: il cibo smette di essere 12 per un
     * campo da 3 come per uno da 20.
     */
    public static int legacyCampNeedTarget(String kind, int population,
                                           Config config) {
        Config cfg = config == null ? Config.defaults() : config;
        int pop = Math.max(1, population);
        return switch (kind == null ? "" : kind) {
            case WOOD -> cfg.woodBase();
            case STONE -> cfg.stoneBase();
            case FOOD -> pop * cfg.foodDays() * cfg.foodPerPersonPerDay();
            case IRON -> cfg.ironBase();
            case WOOL -> cfg.woolBase();
            default -> 0;
        };
    }

    /**
     * Capacita' portante K. workSlots &lt;= 0 = non noto, si usano gli
     * adulti (ognuno puo' lavorare). foodPerPersonPerDay 0 in config:
     * il cibo non limita (kFood = popolazione, collo mai FOOD).
     */
    public static Capacity carryingCapacity(SettlementAudit audit,
                                            Config config, int workSlots) {
        Config cfg = config == null ? Config.defaults() : config;
        int pop = audit == null ? 0 : Math.max(0, audit.population());
        int food = audit == null ? 0 : audit.food();
        int perDay = cfg.foodPerPersonPerDay();
        int kFood;
        double daysLeft;
        if (perDay <= 0 || cfg.foodDays() <= 0) {
            kFood = Math.max(pop, 1);
            daysLeft = Double.POSITIVE_INFINITY;
        } else {
            kFood = food / (perDay * cfg.foodDays());
            daysLeft = pop <= 0 ? Double.POSITIVE_INFINITY
                    : food / (double) (pop * perDay);
        }
        int kBeds = audit == null ? 0
                : Math.max(audit.bedsPlaced(), audit.bedsClaimed());
        int kWork = workSlots > 0 ? workSlots
                : Math.max(1, audit == null ? 1 : audit.adults());
        int k = Math.min(kFood, Math.min(kBeds, kWork));
        Bottleneck bottleneck;
        if (pop < k) bottleneck = Bottleneck.NONE;
        else if (k == kFood && kFood <= kBeds && kFood <= kWork) {
            bottleneck = Bottleneck.FOOD;
        } else if (k == kBeds && kBeds <= kWork) bottleneck = Bottleneck.BEDS;
        else bottleneck = Bottleneck.WORK;
        return new Capacity(pop, kFood, kBeds, kWork, k, daysLeft, bottleneck);
    }

    /**
     * Pubblica in bacheca i deficit attivi con toPost &gt; 0 (dedupe
     * per tipo+source in ReservationBoard.postTask) e restituisce i
     * task toccati. Source "standing" distingue dagli incarichi
     * personali/progetto. Chiamare a ogni audit (throttle esistente
     * ~600 tick): idempotente.
     */
    public static List<ReservationBoard.Task> publishToBoard(
            ReservationBoard board, List<Deficit> deficits, long now) {
        List<ReservationBoard.Task> out = new ArrayList<>();
        if (board == null || deficits == null) return out;
        // Aggrega per taskKind: letti (lana x3) e scorta lana sono lo
        // stesso lavoro di raccolta, un solo task con quantita' totale
        // e priorita' massima, non due task che si sovrascrivono.
        Map<String, Integer> qtyByKind = new LinkedHashMap<>();
        Map<String, Integer> prioByKind = new LinkedHashMap<>();
        for (Deficit d : deficits) {
            if (!d.active() || d.toPost() <= 0) continue;
            if ("costruzione".equals(d.taskKind())) continue; // cantiere, non raccolta
            qtyByKind.merge(d.taskKind(), d.toPost(), Integer::sum);
            prioByKind.merge(d.taskKind(), d.priority(), Math::max);
        }
        for (Map.Entry<String, Integer> e : qtyByKind.entrySet()) {
            ReservationBoard.Task task = board.postTask(e.getKey(),
                    prioByKind.get(e.getKey()), e.getValue(), "standing", now);
            if (task != null) out.add(task);
        }
        return out;
    }

    /** Metriche con ordine aperto adesso: da ripassare come alreadyOpen. */
    public static Set<String> openMetrics(List<Deficit> deficits) {
        Set<String> out = new java.util.LinkedHashSet<>();
        if (deficits != null) {
            for (Deficit d : deficits) if (d.active()) out.add(d.metric());
        }
        return out;
    }

    /** Riassunto debug una riga: deficit attivi + K. */
    public static String summary(SettlementAudit audit, Config config,
                                 BuildingPlan nextBuilding, int workSlots) {
        List<Deficit> deficits = evaluate(audit, config, nextBuilding,
                Map.of(), Set.of());
        StringBuilder sb = new StringBuilder("standing[");
        boolean first = true;
        for (Deficit d : deficits) {
            if (!d.active()) continue;
            if (!first) sb.append(' ');
            first = false;
            sb.append(d.metric()).append('=').append(d.current())
              .append('/').append(d.target());
        }
        Capacity cap = carryingCapacity(audit, config, workSlots);
        sb.append("] K=").append(cap.k())
          .append(" (cibo=").append(cap.kFood())
          .append(" letti=").append(cap.kBeds())
          .append(" lavoro=").append(cap.kWork())
          .append(") collo=").append(cap.bottleneck())
          .append(" giorniCibo=")
          .append(Double.isInfinite(cap.foodDaysLeft()) ? "inf"
                  : String.format(java.util.Locale.ROOT, "%.1f",
                          cap.foodDaysLeft()));
        return sb.toString();
    }

    /** Mappa target per metrica (debug/config): ordine di priorita'. */
    public static Map<String, Integer> targets(SettlementAudit audit,
                                               Config config,
                                               BuildingPlan nextBuilding) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Deficit d : evaluate(audit, config, nextBuilding,
                Map.of(), Set.of())) {
            out.put(d.metric(), d.target());
        }
        return out;
    }
}
