package it.alex.npclife.economy;

/**
 * Regole apertura/crescita/fallimento (design_economia.md §3-6), adattate da
 * staging_economia. Pure: decidono, non mutano. Le transazioni vere stanno in
 * EconomyService. canOpenBranch/heirScore sono regole v3 (catene/eredita'):
 * restano qui dallo staging ma nessun hook v2 le chiama.
 */
public final class BusinessRules {
    private BusinessRules() {}

    public static boolean canFoundStall(int entrepreneurTrait, int walletEmeralds,
                                        int businessesInCamp, EconomyConfig cfg) {
        if (cfg == null) return false;
        return cfg.economyEnabled
            && entrepreneurTrait >= cfg.entrepreneurTraitThreshold
            && walletEmeralds >= cfg.stallCapitalEmeralds
            && businessesInCamp >= 0
            && businessesInCamp < cfg.maxBusinessesPerCamp;
    }

    /** Bancarella -> negozio: riserva di cassa e reputazione non negativa. */
    public static boolean canUpgradeToShop(BusinessData b, EconomyConfig cfg) {
        if (b == null || cfg == null) return false;
        return cfg.economyEnabled && b.isOpen() && b.stage == BusinessData.Stage.STALL
            && b.capitalEmeralds >= cfg.shopCapitalEmeralds && b.reputation >= 0;
    }

    /** v3: filiale in un altro campo conosciuto con domanda insoddisfatta. */
    public static boolean canOpenBranch(BusinessData b, boolean knownCampWithDemand,
                                        EconomyConfig cfg) {
        // Guard completi: senza, b/cfg null crashavano e un'impresa senza
        // sede fisica (shopPos null, shopCount 0) passava il tetto filiali
        // con -1 < max. Filiale solo da un negozio vero, economia attiva.
        if (b == null || cfg == null || !cfg.economyEnabled) return false;
        if (!b.isOpen() || b.stage != BusinessData.Stage.SHOP) return false;
        if (b.shopPos == null || b.campCenter == null) return false;
        if (cfg.maxBranchesPerBusiness <= 0 || cfg.branchCapitalEmeralds <= 0) return false;
        int branches = Math.max(0, b.shopCount() - 1);
        return branches < cfg.maxBranchesPerBusiness
            && b.capitalEmeralds >= cfg.branchCapitalEmeralds
            && b.reputation >= 20 && knownCampWithDemand;
    }

    /** Assume solo se puo' pagare almeno una settimana di salario a tutti. */
    public static boolean canHire(BusinessData b, int dailySalary, EconomyConfig cfg) {
        if (b == null || cfg == null || !cfg.economyEnabled || !b.isOpen() || dailySalary <= 0) return false;
        if (b.employees.size() >= cfg.maxEmployeesPerShop) return false;
        long weeklyCost = (long) dailySalary * 7 * (b.employees.size() + 1);
        return b.capitalEmeralds >= weeklyCost;
    }

    /**
     * Rifornimento all'ingrosso sensato: margine positivo, cassa sufficiente,
     * spazio in magazzino. Se il prezzo di vendita e' crollato al minimo,
     * niente rifornimento (l'impresa svende quello che ha, non compra).
     */
    public static boolean canRestock(BusinessData b, PriceCatalog.Offer offer, int bundles,
                                     EconomyConfig cfg) {
        if (b == null || cfg == null || !cfg.economyEnabled || !b.isOpen()
                || offer == null || offer.item == null || bundles <= 0) return false;
        int retail = PriceEngine.retailBundleEmeralds(b.currentUnitPrice(offer), offer.bundleSize);
        int wholesale = PriceEngine.wholesaleBundleEmeralds(retail, cfg);
        // Margine strettamente positivo: niente rifornimento a pari/perdita
        // (wash-trading), anche con prezzo crollato al minimo di 1 smeraldo.
        if (wholesale <= 0 || wholesale >= retail) return false;
        long cost = (long) wholesale * bundles;
        if (b.capitalEmeralds < cost) return false;
        long quantity = (long) offer.bundleSize * bundles;
        if (quantity > Integer.MAX_VALUE) return false;
        return b.stock.canPut(offer.item, (int) quantity, cfg);
    }

    /**
     * Chiusura per fallimento (design §6). In v2 la cassa non va mai sotto
     * zero (le transazioni rifiutano), quindi "in rosso" = cassa vuota e
     * scaffali vuoti per troppi giorni di fila: vedi EconomyService.dailyUpdate.
     */
    public static boolean shouldClose(BusinessData b, EconomyConfig cfg) {
        if (b == null || cfg == null) return false;
        // "In rosso" = cassa vuota e niente di VENDIBILE sugli scaffali:
        // sole materie prime non vendibili (es. grano senza soldi per
        // trasformarlo/venderlo) non devono tenere in vita un'impresa
        // zombie per sempre. Le scorte residue alla chiusura vanno rimesse
        // nel mondo (EconomyService.dropAllStockAt), non cancellate.
        return b.isOpen() && b.capitalEmeralds <= 0 && !hasSellableStock(b)
            && b.daysInRed >= Math.max(0, cfg.bankruptcyGraceDays);
    }

    /** true se c'e' almeno un pacco vendibile in magazzino. */
    public static boolean hasSellableStock(BusinessData b) {
        if (b == null) return false;
        for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
            if (offer.sellable && b.stock.count(offer.item) >= offer.bundleSize) return true;
        }
        return false;
    }

    /** v3: punteggio erede, tratto + esperienza nell'impresa; il migliore eredita. */
    public static int heirScore(int entrepreneurTrait, int yearsInBusiness, boolean isChild) {
        int trait = Math.max(0, Math.min(100, entrepreneurTrait));
        int years = Math.max(0, Math.min(100, yearsInBusiness));
        return trait + years * 5 + (isChild ? 10 : 0);
    }
}
