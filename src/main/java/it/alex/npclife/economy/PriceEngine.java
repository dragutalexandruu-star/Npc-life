package it.alex.npclife.economy;

/**
 * Prezzi domanda/offerta lenti (design_economia.md §2). Puro, una volta al
 * giorno di gioco per impresa: mai oscillazioni da borsa, mai sotto il minimo.
 * Adattata da staging_economia, con prezzi a pacco in smeraldi interi.
 *
 * Il prezzo interno e' per unita' e puo' essere frazionario (es. pane 0.5);
 * player e NPC pagano sempre pacchi interi in smeraldi interi, quindi non
 * esistono frazioni di smeraldo da creare o perdere per arrotondamento.
 *
 * Validazioni difensive: config/prezzi NaN, infiniti o fuori scala (NBT
 * manomesso, config editata male) non devono produrre prezzi infiniti,
 * negativi o overflow negli smeraldi interi.
 */
public final class PriceEngine {
    private PriceEngine() {}

    /** Tetto prezzo unitario interno (catalogo vero: max 4.0). */
    public static final double MAX_UNIT_PRICE = 10000.0;
    /** Tetto prezzo pacco in smeraldi (casse/portafogli veri: centinaia). */
    public static final int MAX_BUNDLE_EMERALDS = 100000;

    private static boolean finitePositive(double v) {
        return Double.isFinite(v) && v > 0;
    }

    private static double clampPrice(double v) {
        return Math.max(0.01, Math.min(MAX_UNIT_PRICE, v));
    }

    /**
     * Nuovo prezzo unitario dopo un giorno: scorte basse + domanda alta = sale,
     * scorte piene + domanda bassa = scende. Variazione limitata a
     * cfg.priceStepPerDay, ancorata tra meta' e 3x il prezzo base.
     * Input invalidi (base/current NaN o infiniti, cfg null) ricadono sul
     * prezzo base ripulito, mai su NaN/Infinity.
     */
    public static double dailyPrice(double current, double basePrice,
                                    int stock, int idealStock, int demandToday,
                                    EconomyConfig cfg) {
        double base = finitePositive(basePrice) ? clampPrice(basePrice) : 0.01;
        if (!finitePositive(current)) {
            return base;
        }
        double cur = clampPrice(current);
        double stepCap = cfg == null ? 0.15 : cfg.priceStepPerDay;
        if (!Double.isFinite(stepCap)) stepCap = 0.15;
        stepCap = Math.max(0.0, Math.min(0.9, stepCap));
        int safeStock = Math.max(0, stock);
        double scarcity = idealStock <= 0 ? 0 : 1.0 - (double) safeStock / idealStock;
        scarcity = Math.max(-1.0, Math.min(1.0, scarcity));
        double demandPull = Math.min(1.0, Math.max(0, demandToday) / 8.0);
        double pressure = scarcity * 0.7 + demandPull * 0.3 - 0.35; // -1.05..0.65
        double step = Math.max(-stepCap, Math.min(stepCap, pressure * stepCap));
        double next = cur * (1.0 + step);
        if (!Double.isFinite(next)) return base;
        return clampPrice(Math.max(base * 0.5, Math.min(base * 3.0, next)));
    }

    /** Prezzo al dettaglio di un pacco, in smeraldi interi (minimo 1, con tetto). */
    public static int retailBundleEmeralds(double unitPrice, int bundleSize) {
        if (!finitePositive(unitPrice) || bundleSize <= 0) return 1;
        double total = clampPrice(unitPrice) * Math.min(bundleSize, 4096);
        if (!Double.isFinite(total)) return MAX_BUNDLE_EMERALDS;
        return Math.max(1, Math.min(MAX_BUNDLE_EMERALDS, (int) Math.round(total)));
    }

    /**
     * Prezzo all'ingrosso di un pacco (fornitore locale / player fornitore):
     * sconto sul dettaglio. Con dettaglio >= 2 e' SEMPRE strettamente minore
     * del dettaglio (niente wash-trading compra/vendi a pari), qualunque sia
     * wholesaleFraction in config. Con dettaglio == 1 ritorna 1 = nessun
     * margine possibile: i chiamanti devono rifiutare l'acquisto all'ingrosso
     * quando wholesale >= retail (BusinessRules.canRestock e
     * EconomyService.playerTrade lo fanno), invece di inventare denaro.
     */
    public static int wholesaleBundleEmeralds(int retailBundleEmeralds, EconomyConfig cfg) {
        if (retailBundleEmeralds <= 1) return 1;
        int retail = Math.min(retailBundleEmeralds, MAX_BUNDLE_EMERALDS);
        double fraction = cfg == null ? 0.6 : cfg.wholesaleFraction;
        if (!Double.isFinite(fraction)) fraction = 0.6;
        fraction = Math.max(0.0, Math.min(0.95, fraction));
        int wholesale = (int) Math.round(retail * fraction);
        return Math.max(1, Math.min(retail - 1, wholesale));
    }
}
