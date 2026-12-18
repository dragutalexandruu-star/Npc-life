package it.alex.npclife.trade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Valutazione delle opportunita' di scambio tra due insediamenti (campi o
 * citta'): una rotta ha senso solo se il surplus di A coincide col deficit
 * di B (merce abbondante/in eccesso da A, scarsa/desiderata e sotto scorta
 * ideale in B) E il profitto netto unitario di TradePricing e' positivo
 * oltre una soglia minima.
 *
 * Logica PURA (solo JDK): gli insediamenti sono descritti da nome, profilo
 * territoriale e scorte per id merce; chi integra fornisce le scorte vere
 * (magazzino campo/negozio) e la distanza reale tra i due centri.
 *
 * Quantita' per rotta: min(surplus A, deficit B), con tetto per viaggio
 * (MAX_UNITS_PER_TRIP) cosi' una sola carovana non svuota un magazzino ne'
 * satura un mercato; arrotondata per difetto a pacchi interi quando il
 * surplus lo consente (almeno 1 pacco se c'e' surplus e deficit).
 */
public final class TradeOpportunity {
    private TradeOpportunity() {}

    /** Tetto unita' trasportate per rotta/viaggio. */
    public static final int MAX_UNITS_PER_TRIP = 128;
    /** Profitto unitario minimo (smeraldi frazionari) perche' la rotta valga il viaggio. */
    public static final double MIN_PROFIT_PER_UNIT = 0.05;
    /** Tetto scorte considerate (anti-overflow con NBT manomesso). */
    public static final int MAX_STOCK_CONSIDERED = 1_000_000;

    // Scorte ideali di ripiego quando l'insediamento non le dichiara:
    // un territorio vuole tenere piu' scorta di cio' che desidera importare
    // e meno di cio' che produce (il surplus abbondante si esporta).
    private static final int IDEAL_ABUNDANT = 32;
    private static final int IDEAL_DESIRED = 64;
    private static final int IDEAL_NEUTRAL = 16;

    /**
     * Insediamento ai fini del commercio.
     *
     * @param name       nome leggibile (campo/citta'), mai null
     * @param profile    profilo territoriale (BiomeSpecialty)
     * @param stock      scorte attuali per id merce (valori negativi = 0)
     * @param idealStock scorte ideali per id merce; le merci assenti usano
     *                   il ripiego da profilo (abbondante 32, desiderata 64,
     *                   neutra 16)
     */
    public record Settlement(String name, BiomeSpecialty.Profile profile,
                             Map<String, Integer> stock,
                             Map<String, Integer> idealStock) {
        public Settlement {
            name = name == null || name.isBlank() ? "Insediamento" : name;
            profile = profile == null
                    ? BiomeSpecialty.profileFor(BiomeSpecialty.Territory.UNKNOWN) : profile;
            stock = sanitize(stock);
            idealStock = sanitize(idealStock);
        }

        private static Map<String, Integer> sanitize(Map<String, Integer> in) {
            if (in == null || in.isEmpty()) return Map.of();
            Map<String, Integer> out = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> e : in.entrySet()) {
                String id = BiomeSpecialty.normalizeItemId(e.getKey());
                if (id == null || e.getValue() == null) continue;
                out.put(id, Math.max(0, Math.min(MAX_STOCK_CONSIDERED, e.getValue())));
            }
            return Map.copyOf(out);
        }

        /** Insediamento con scorte ideali derivate dal solo profilo territoriale. */
        public static Settlement of(String name, BiomeSpecialty.Profile profile,
                                    Map<String, Integer> stock) {
            return new Settlement(name, profile, stock, Map.of());
        }

        public int stockOf(String itemId) {
            String id = BiomeSpecialty.normalizeItemId(itemId);
            return id == null ? 0 : stock.getOrDefault(id, 0);
        }

        public int idealOf(String itemId) {
            String id = BiomeSpecialty.normalizeItemId(itemId);
            if (id == null) return 0;
            Integer declared = idealStock.get(id);
            if (declared != null) return declared;
            if (BiomeSpecialty.isDesired(profile, id)) return IDEAL_DESIRED;
            if (BiomeSpecialty.isAbundant(profile, id)) return IDEAL_ABUNDANT;
            return IDEAL_NEUTRAL;
        }

        /** Eccesso esportabile: scorte sopra l'ideale (0 se non c'e'). */
        public int surplusOf(String itemId) {
            return Math.max(0, stockOf(itemId) - idealOf(itemId));
        }

        /** Mancanza da importare: scorte sotto l'ideale (0 se non c'e'). */
        public int deficitOf(String itemId) {
            return Math.max(0, idealOf(itemId) - stockOf(itemId));
        }
    }

    /**
     * Una rotta vantaggiosa valutata.
     *
     * @param itemId          merce trasportata
     * @param fromName        insediamento di partenza (surplus)
     * @param toName          insediamento di arrivo (deficit)
     * @param quantity        unita' da trasportare in questo viaggio
     * @param buyUnitPrice    costo unitario di acquisto all'origine (ingrosso)
     * @param sellUnitPrice   prezzo unitario di vendita a destinazione
     * @param transportPerUnit costo trasporto unitario
     * @param profitPerUnit   profitto netto unitario
     * @param totalProfit     profitto netto totale del viaggio (frazionario)
     * @param marginRatio     profitto / costo totale
     * @param score           punteggio di ordinamento (= totalProfit, con
     *                        piccolo bonus se la merce e' desiderata a
     *                        destinazione: riempie prima i bisogni veri)
     */
    public record Opportunity(String itemId, String fromName, String toName,
                              int quantity, double buyUnitPrice, double sellUnitPrice,
                              double transportPerUnit, double profitPerUnit,
                              double totalProfit, double marginRatio, double score) {}

    /**
     * Rotte vantaggiose da {@code from} a {@code to} a {@code distanceBlocks}
     * di distanza, ordinate per score decrescente. Lista vuota se nessun
     * surplus incontra un deficit con profitto sufficiente, o se gli
     * insediamenti sono nulli/lo stesso territorio senza differenziale.
     *
     * Merci candidate: unione di abbondanti+desiderate dei due profili e
     * delle merci con scorte dichiarate da entrambi: cosi' anche una merce
     * neutra ma in forte eccesso da A e in mancanza da B puo' viaggiare,
     * se il prezzo (premio distanza) copre i costi.
     */
    public static List<Opportunity> evaluate(Settlement from, Settlement to,
                                             double distanceBlocks) {
        if (from == null || to == null) return List.of();
        Set<String> candidates = new LinkedHashSet<>();
        candidates.addAll(from.profile().abundant());
        candidates.addAll(from.profile().desired());
        candidates.addAll(to.profile().abundant());
        candidates.addAll(to.profile().desired());
        candidates.addAll(from.stock().keySet());
        candidates.addAll(to.stock().keySet());

        List<Opportunity> out = new ArrayList<>();
        for (String itemId : candidates) {
            int surplus = from.surplusOf(itemId);
            int deficit = to.deficitOf(itemId);
            if (surplus <= 0 || deficit <= 0) continue;

            double profit = TradePricing.profitPerUnit(
                    from.profile(), to.profile(), itemId, distanceBlocks);
            if (!(profit >= MIN_PROFIT_PER_UNIT)) continue; // copre anche NaN

            int quantity = tripQuantity(surplus, deficit, itemId);
            if (quantity <= 0) continue;

            double total = profit * quantity;
            double score = total * (BiomeSpecialty.isDesired(to.profile(), itemId) ? 1.25 : 1.0);
            out.add(new Opportunity(
                    itemId, from.name(), to.name(), quantity,
                    TradePricing.acquisitionUnitPrice(from.profile(), itemId),
                    TradePricing.deliveredUnitPrice(to.profile(), itemId, distanceBlocks),
                    TradePricing.transportCostPerUnit(distanceBlocks),
                    profit, total,
                    TradePricing.marginRatio(from.profile(), to.profile(), itemId, distanceBlocks),
                    score));
        }
        out.sort(Comparator.comparingDouble(Opportunity::score).reversed()
                .thenComparing(Opportunity::itemId));
        return List.copyOf(out);
    }

    /**
     * Rotte in entrambe le direzioni (andata e ritorno della stessa
     * carovana), ordinate insieme per score: e' la vista che serve a chi
     * decide se far partire un mercante tra due insediamenti.
     */
    public static List<Opportunity> evaluatePair(Settlement a, Settlement b,
                                                 double distanceBlocks) {
        List<Opportunity> all = new ArrayList<>(evaluate(a, b, distanceBlocks));
        all.addAll(evaluate(b, a, distanceBlocks));
        all.sort(Comparator.comparingDouble(Opportunity::score).reversed()
                .thenComparing(Opportunity::itemId));
        return List.copyOf(all);
    }

    /** Migliore rotta A->B, o null se nessuna e' vantaggiosa. */
    public static Opportunity best(Settlement from, Settlement to, double distanceBlocks) {
        List<Opportunity> list = evaluate(from, to, distanceBlocks);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * Quantita' del viaggio: min(surplus, deficit, tetto), arrotondata per
     * difetto a pacchi interi; se l'arrotondamento azzererebbe tutto ma
     * surplus e deficit esistono, viaggia 1 pacco (o il surplus, se minore
     * di un pacco: meglio poco che niente, il profitto e' gia' verificato).
     */
    static int tripQuantity(int surplus, int deficit, String itemId) {
        int raw = Math.min(Math.min(surplus, deficit), MAX_UNITS_PER_TRIP);
        if (raw <= 0) return 0;
        int bundle = TradePricing.bundleSize(itemId);
        int rounded = (raw / bundle) * bundle;
        if (rounded > 0) return rounded;
        return Math.min(surplus, bundle);
    }
}
