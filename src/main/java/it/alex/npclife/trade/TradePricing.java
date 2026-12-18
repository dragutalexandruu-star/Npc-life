package it.alex.npclife.trade;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Prezzi del commercio tra territori. Logica PURA (solo JDK, id merce come
 * stringhe), allineata alle convenzioni di economy/PriceEngine e
 * PriceCatalog: prezzo unitario interno frazionario in "smeraldi", vendita
 * a pacchi in smeraldi interi, tetti anti-prezzi-assurdi e anti-overflow.
 *
 * Formula centrale:
 *   prezzo = prezzoBase * fattoreScarsitaLocale * fattoreDistanza
 * - scarsita': da BiomeSpecialty (abbondante &lt;1, desiderata &gt;1);
 * - distanza: premio di trasporto asintotico, +0% a distanza 0 e mai
 *   oltre +75% (vedi {@link #distanceFactor}): raddoppiare la strada non
 *   raddoppia mai il prezzo, cosi' le rotte lunghe restano sensate;
 * - il moltiplicatore totale e' comunque ancorato a [0.30x, 4.0x] del
 *   prezzo base: niente prezzi assurdi nemmeno con input manomessi.
 *
 * Margini: chi trasporta compra al prezzo locale dell'origine scontato
 * (WHOLESALE_FACTOR, ingrosso) e rivende al prezzo locale della
 * destinazione piu' il premio distanza, pagando un costo di trasporto
 * per unita' crescente con la distanza. Il profitto cresce col
 * differenziale di scarsita' (abbondante -> desiderata e' la rotta
 * migliore); anche tra territori uguali una merce in surplus verso un
 * deficit vero puo' rendere, perche' la destinazione paga il premio
 * distanza come costo di consegna. A impedire il ping-pong infinito
 * (compra di qua, rivendi di la') sono i cancelli surplus/deficit di
 * TradeOpportunity: dopo la consegna il deficit si chiude e il surplus
 * si esaurisce, quindi chi integra DEVE aggiornare le scorte vere.
 */
public final class TradePricing {
    private TradePricing() {}

    /** Tetti allineati a PriceEngine (stessa scala di smeraldi). */
    public static final double MAX_UNIT_PRICE = 10000.0;
    public static final int MAX_BUNDLE_EMERALDS = 100000;
    /** Ancora del moltiplicatore totale rispetto al prezzo base. */
    public static final double MIN_MULTIPLIER = 0.30;
    public static final double MAX_MULTIPLIER = 4.0;
    /** Sconto ingrosso all'acquisto nell'origine (il venditore locale vende in blocco). */
    public static final double WHOLESALE_FACTOR = 0.90;
    /** Premio distanza massimo asintotico: +75%. */
    public static final double MAX_DISTANCE_PREMIUM = 0.75;
    /** Scala distanza (blocchi) del premio: a 3000 blocchi si e' a ~63% del massimo. */
    public static final double DISTANCE_SCALE_BLOCKS = 3000.0;
    /** Costo trasporto per unita' e per 1000 blocchi, in smeraldi frazionari. */
    public static final double TRANSPORT_PER_UNIT_PER_1000 = 0.02;
    /** Tetto costo trasporto unitario (rotte lunghissime non azzerano tutto). */
    public static final double MAX_TRANSPORT_PER_UNIT = 0.50;
    /** Distanza massima considerata (oltre, valori clampati: niente overflow). */
    public static final double MAX_DISTANCE_BLOCKS = 1_000_000.0;
    /** Prezzo base di ripiego per merci fuori catalogo. */
    public static final double DEFAULT_BASE_PRICE = 0.50;
    public static final int DEFAULT_BUNDLE_SIZE = 4;

    /**
     * Catalogo prezzi base unitari (smeraldi frazionari) per tutte le merci
     * dei profili BiomeSpecialty. I valori delle merci gia' in PriceCatalog
     * sono identici (grano 0.25, tronchi 0.5, ferro grezzo 0.5, carbone 0.5,
     * pietrisco 0.125, pane 0.5, cuoio 0.5, mela 0.5): stessa economia,
     * nessuna seconda scala di prezzi.
     */
    private static final Map<String, Double> BASE_PRICES = buildBasePrices();
    private static final Map<String, Integer> BUNDLE_SIZES = buildBundleSizes();

    private static Map<String, Double> buildBasePrices() {
        Map<String, Double> m = new LinkedHashMap<>();
        m.put("minecraft:spruce_log", 0.50);
        m.put("minecraft:oak_log", 0.50);
        m.put("minecraft:birch_log", 0.50);
        m.put("minecraft:jungle_log", 0.50);
        m.put("minecraft:acacia_log", 0.50);
        m.put("minecraft:sweet_berries", 0.25);
        m.put("minecraft:leather", 0.50);
        m.put("minecraft:wheat", 0.25);
        m.put("minecraft:potato", 0.25);
        m.put("minecraft:carrot", 0.25);
        m.put("minecraft:bread", 0.50);
        m.put("minecraft:apple", 0.50);
        m.put("minecraft:sand", 0.125);
        m.put("minecraft:red_sand", 0.125);
        m.put("minecraft:cactus", 0.50);
        m.put("minecraft:sandstone", 0.25);
        m.put("minecraft:cobblestone", 0.125);
        m.put("minecraft:stone", 0.25);
        m.put("minecraft:raw_iron", 0.50);
        m.put("minecraft:raw_gold", 1.00);
        m.put("minecraft:coal", 0.50);
        m.put("minecraft:cod", 0.50);
        m.put("minecraft:salmon", 0.75);
        m.put("minecraft:kelp", 0.125);
        m.put("minecraft:brown_mushroom", 0.50);
        m.put("minecraft:red_mushroom", 0.50);
        m.put("minecraft:clay_ball", 0.25);
        m.put("minecraft:lily_pad", 0.50);
        m.put("minecraft:ice", 0.50);
        m.put("minecraft:packed_ice", 1.00);
        m.put("minecraft:snowball", 0.125);
        m.put("minecraft:cocoa_beans", 0.25);
        m.put("minecraft:melon_slice", 0.25);
        m.put("minecraft:terracotta", 0.25);
        m.put("minecraft:coarse_dirt", 0.125);
        return Map.copyOf(m);
    }

    private static Map<String, Integer> buildBundleSizes() {
        // Pacchi scelti perche' prezzoBase x pacco = smeraldi interi (o quasi):
        // stessa regola di PriceCatalog, niente frazioni di smeraldo perse.
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String id : BASE_PRICES.keySet()) {
            double base = BASE_PRICES.get(id);
            int bundle = base <= 0.125 ? 16 : base <= 0.25 ? 8 : base <= 0.75 ? 4 : 2;
            m.put(id, bundle);
        }
        return Map.copyOf(m);
    }

    private static boolean finitePositive(double v) {
        return Double.isFinite(v) && v > 0;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Distanza ripulita: NaN/negativa -> 0, +infinito/enorme -> tetto. */
    public static double sanitizeDistance(double distanceBlocks) {
        if (Double.isNaN(distanceBlocks) || distanceBlocks < 0) return 0.0;
        return Math.min(distanceBlocks, MAX_DISTANCE_BLOCKS);
    }

    /** Prezzo base unitario della merce (catalogo o ripiego 0.50). */
    public static double basePrice(String itemId) {
        String id = BiomeSpecialty.normalizeItemId(itemId);
        if (id == null) return DEFAULT_BASE_PRICE;
        return BASE_PRICES.getOrDefault(id, DEFAULT_BASE_PRICE);
    }

    /** True se la merce e' nel catalogo prezzi del commercio. */
    public static boolean isKnownGood(String itemId) {
        String id = BiomeSpecialty.normalizeItemId(itemId);
        return id != null && BASE_PRICES.containsKey(id);
    }

    /** Dimensione pacco di vendita della merce. */
    public static int bundleSize(String itemId) {
        String id = BiomeSpecialty.normalizeItemId(itemId);
        if (id == null) return DEFAULT_BUNDLE_SIZE;
        return BUNDLE_SIZES.getOrDefault(id, DEFAULT_BUNDLE_SIZE);
    }

    /**
     * Premio distanza: 1.0 a distanza 0, cresce con rendimenti decrescenti
     * fino a 1.75 asintotico. Esempi: 500 blocchi ~1.12, 1000 ~1.21,
     * 3000 ~1.47, 10000 ~1.72.
     */
    public static double distanceFactor(double distanceBlocks) {
        double d = sanitizeDistance(distanceBlocks);
        return 1.0 + MAX_DISTANCE_PREMIUM * (1.0 - Math.exp(-d / DISTANCE_SCALE_BLOCKS));
    }

    /** Costo di trasporto per unita' trasportata (smeraldi frazionari, con tetto). */
    public static double transportCostPerUnit(double distanceBlocks) {
        double d = sanitizeDistance(distanceBlocks);
        return Math.min(MAX_TRANSPORT_PER_UNIT,
                TRANSPORT_PER_UNIT_PER_1000 * d / 1000.0);
    }

    /**
     * Prezzo unitario generico: base * scarsita' * distanza, con
     * moltiplicatore ancorato a [0.30x, 4.0x] e prezzo a [0.01, 10000].
     * Input invalidi (NaN/infiniti/negativi) ricadono su valori neutri,
     * mai su NaN/Infinity: sicuro anche con config/NBT manomessi.
     */
    public static double unitPrice(double basePrice, double scarcityFactor,
                                   double distanceBlocks) {
        double base = finitePositive(basePrice)
                ? clamp(basePrice, 0.01, MAX_UNIT_PRICE) : DEFAULT_BASE_PRICE;
        double scarcity = finitePositive(scarcityFactor) ? scarcityFactor : 1.0;
        double multiplier = clamp(scarcity * distanceFactor(distanceBlocks),
                MIN_MULTIPLIER, MAX_MULTIPLIER);
        double price = base * multiplier;
        return Double.isFinite(price) ? clamp(price, 0.01, MAX_UNIT_PRICE) : base;
    }

    /** Prezzo locale unitario di una merce in un territorio (distanza 0). */
    public static double localUnitPrice(BiomeSpecialty.Profile profile, String itemId) {
        return unitPrice(basePrice(itemId),
                BiomeSpecialty.scarcityFactor(profile, itemId), 0.0);
    }

    /**
     * Prezzo unitario di vendita a destinazione: scarsita' della
     * destinazione + premio distanza dall'origine.
     */
    public static double deliveredUnitPrice(BiomeSpecialty.Profile destination,
                                            String itemId, double distanceBlocks) {
        return unitPrice(basePrice(itemId),
                BiomeSpecialty.scarcityFactor(destination, itemId), distanceBlocks);
    }

    /**
     * Costo unitario di acquisto all'origine per chi trasporta: prezzo
     * locale dell'origine con sconto ingrosso. E' il "buy" del margine.
     */
    public static double acquisitionUnitPrice(BiomeSpecialty.Profile origin, String itemId) {
        return clamp(localUnitPrice(origin, itemId) * WHOLESALE_FACTOR,
                0.01, MAX_UNIT_PRICE);
    }

    /**
     * Profitto unitario netto di una rotta origine->destinazione:
     * vendita a destinazione - acquisto all'origine - trasporto.
     * Puo' essere negativo (rotta da non fare): il segno e' l'informazione.
     */
    public static double profitPerUnit(BiomeSpecialty.Profile origin,
                                       BiomeSpecialty.Profile destination,
                                       String itemId, double distanceBlocks) {
        double sell = deliveredUnitPrice(destination, itemId, distanceBlocks);
        double buy = acquisitionUnitPrice(origin, itemId);
        double profit = sell - buy - transportCostPerUnit(distanceBlocks);
        return Double.isFinite(profit) ? profit : 0.0;
    }

    /** Margine lordo relativo: profitto / costo totale (acquisto+trasporto). 0 se costo nullo. */
    public static double marginRatio(BiomeSpecialty.Profile origin,
                                     BiomeSpecialty.Profile destination,
                                     String itemId, double distanceBlocks) {
        double cost = acquisitionUnitPrice(origin, itemId)
                + transportCostPerUnit(distanceBlocks);
        if (!finitePositive(cost)) return 0.0;
        double ratio = profitPerUnit(origin, destination, itemId, distanceBlocks) / cost;
        return Double.isFinite(ratio) ? clamp(ratio, -10.0, 10.0) : 0.0;
    }

    /**
     * Prezzo di un pacco in smeraldi interi (minimo 1, tetto 100000),
     * stessa regola di PriceEngine.retailBundleEmeralds.
     */
    public static int bundleEmeralds(double unitPrice, int bundleSize) {
        if (!finitePositive(unitPrice) || bundleSize <= 0) return 1;
        double total = clamp(unitPrice, 0.01, MAX_UNIT_PRICE)
                * Math.min(bundleSize, 4096);
        if (!Double.isFinite(total)) return MAX_BUNDLE_EMERALDS;
        return Math.max(1, Math.min(MAX_BUNDLE_EMERALDS, (int) Math.round(total)));
    }

    /**
     * Rapporto di baratto: quante unita' di {@code itemB} (valutate al
     * prezzo locale di {@code profileB}) equivalgono a 1 unita' di
     * {@code itemA} venduta in quel territorio dopo {@code distanceBlocks}.
     * Esempio: 1 tronco d'abete della taiga vale ~4 grano in pianura.
     * Ritorna 0 se i prezzi non sono validi.
     */
    public static double barterRatio(String itemA, BiomeSpecialty.Profile profileB,
                                     String itemB, double distanceBlocks) {
        double valueA = deliveredUnitPrice(profileB, itemA, distanceBlocks);
        double valueB = localUnitPrice(profileB, itemB);
        if (!finitePositive(valueA) || !finitePositive(valueB)) return 0.0;
        double ratio = valueA / valueB;
        return Double.isFinite(ratio) ? clamp(ratio, 0.0, 1000.0) : 0.0;
    }
}
