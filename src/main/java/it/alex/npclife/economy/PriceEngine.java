package it.alex.npclife.economy;

/**
 * Prezzi domanda/offerta lenti (design_economia.md §2). Puro, una volta al
 * giorno di gioco per impresa: mai oscillazioni da borsa, mai sotto il minimo.
 * Adattata da staging_economia, con prezzi a pacco in smeraldi interi.
 *
 * Il prezzo interno e' per unita' e puo' essere frazionario (es. pane 0.5);
 * player e NPC pagano sempre pacchi interi in smeraldi interi, quindi non
 * esistono frazioni di smeraldo da creare o perdere per arrotondamento.
 */
public final class PriceEngine {
    private PriceEngine() {}

    /**
     * Nuovo prezzo unitario dopo un giorno: scorte basse + domanda alta = sale,
     * scorte piene + domanda bassa = scende. Variazione limitata a
     * cfg.priceStepPerDay, ancorata tra meta' e 3x il prezzo base.
     */
    public static double dailyPrice(double current, double basePrice,
                                    int stock, int idealStock, int demandToday,
                                    EconomyConfig cfg) {
        if (!(basePrice > 0) || Double.isNaN(current) || current <= 0) {
            return Math.max(0.01, basePrice);
        }
        double scarcity = idealStock <= 0 ? 0 : 1.0 - (double) stock / idealStock;
        scarcity = Math.max(-1.0, Math.min(1.0, scarcity));
        double demandPull = Math.min(1.0, Math.max(0, demandToday) / 8.0);
        double pressure = scarcity * 0.7 + demandPull * 0.3 - 0.35; // -1.05..0.65
        double step = Math.max(-cfg.priceStepPerDay,
                        Math.min(cfg.priceStepPerDay, pressure * cfg.priceStepPerDay));
        double next = current * (1.0 + step);
        return Math.max(basePrice * 0.5, Math.min(basePrice * 3.0, next));
    }

    /** Prezzo al dettaglio di un pacco, in smeraldi interi (minimo 1). */
    public static int retailBundleEmeralds(double unitPrice, int bundleSize) {
        if (!(unitPrice > 0) || bundleSize <= 0) return 1;
        return Math.max(1, (int) Math.round(unitPrice * bundleSize));
    }

    /**
     * Prezzo all'ingrosso di un pacco (fornitore locale / player fornitore):
     * sconto sul dettaglio. Puo' risultare uguale al dettaglio quando il
     * dettaglio e' gia' al minimo: in quel caso BusinessRules blocca il
     * rifornimento (niente margine, niente affare), invece di inventare denaro.
     */
    public static int wholesaleBundleEmeralds(int retailBundleEmeralds, EconomyConfig cfg) {
        if (retailBundleEmeralds <= 1) return 1;
        int wholesale = (int) Math.round(retailBundleEmeralds * cfg.wholesaleFraction);
        return Math.max(1, Math.min(retailBundleEmeralds - 1, wholesale));
    }
}
