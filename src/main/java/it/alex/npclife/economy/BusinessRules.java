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
        return cfg.economyEnabled
            && entrepreneurTrait >= cfg.entrepreneurTraitThreshold
            && walletEmeralds >= cfg.stallCapitalEmeralds
            && businessesInCamp >= 0
            && businessesInCamp < cfg.maxBusinessesPerCamp;
    }

    /** Bancarella -> negozio: riserva di cassa e reputazione non negativa. */
    public static boolean canUpgradeToShop(BusinessData b, EconomyConfig cfg) {
        return cfg.economyEnabled && b.isOpen() && b.stage == BusinessData.Stage.STALL
            && b.capitalEmeralds >= cfg.shopCapitalEmeralds && b.reputation >= 0;
    }

    /** v3: filiale in un altro campo conosciuto con domanda insoddisfatta. */
    public static boolean canOpenBranch(BusinessData b, boolean knownCampWithDemand,
                                        EconomyConfig cfg) {
        return b.isOpen() && b.stage == BusinessData.Stage.SHOP
            && b.shopCount() - 1 < cfg.maxBranchesPerBusiness
            && b.capitalEmeralds >= cfg.branchCapitalEmeralds
            && b.reputation >= 20 && knownCampWithDemand;
    }

    /** Assume solo se puo' pagare almeno una settimana di salario a tutti. */
    public static boolean canHire(BusinessData b, int dailySalary, EconomyConfig cfg) {
        if (!cfg.economyEnabled || !b.isOpen() || dailySalary <= 0) return false;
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
        if (!cfg.economyEnabled || !b.isOpen() || offer == null || bundles <= 0) return false;
        int retail = PriceEngine.retailBundleEmeralds(b.currentUnitPrice(offer), offer.bundleSize);
        int wholesale = PriceEngine.wholesaleBundleEmeralds(retail, cfg);
        if (wholesale >= retail) return false;
        long cost = (long) wholesale * bundles;
        if (b.capitalEmeralds < cost) return false;
        return b.stock.canPut(offer.item, offer.bundleSize * bundles, cfg);
    }

    /**
     * Chiusura per fallimento (design §6). In v2 la cassa non va mai sotto
     * zero (le transazioni rifiutano), quindi "in rosso" = cassa vuota e
     * scaffali vuoti per troppi giorni di fila: vedi EconomyService.dailyUpdate.
     */
    public static boolean shouldClose(BusinessData b, EconomyConfig cfg) {
        return b.isOpen() && b.capitalEmeralds <= 0 && b.stock.isEmpty()
            && b.daysInRed >= cfg.bankruptcyGraceDays;
    }

    /** v3: punteggio erede, tratto + esperienza nell'impresa; il migliore eredita. */
    public static int heirScore(int entrepreneurTrait, int yearsInBusiness, boolean isChild) {
        return entrepreneurTrait + yearsInBusiness * 5 + (isChild ? 10 : 0);
    }
}
