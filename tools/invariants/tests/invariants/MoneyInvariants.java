package invariants;

import it.alex.npclife.NpcEntity;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.BusinessRules;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.economy.NpcEconomyData;
import it.alex.npclife.economy.PriceCatalog;
import it.alex.npclife.economy.PriceEngine;
import it.alex.npclife.economy.ShopInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Random;
import java.util.UUID;

import static invariants.Harness.check;
import static invariants.Harness.checkEq;
import static invariants.Harness.probe;
import static invariants.Harness.section;

/** Risorse/casse/portafogli mai negativi, conservazione, prezzi sani. */
public final class MoneyInvariants {
    private MoneyInvariants() {}

    private static BusinessData business(BusinessData.Sector sector, int capital) {
        BusinessData b = new BusinessData();
        b.sector = sector;
        b.stage = BusinessData.Stage.SHOP;
        b.brandName = "Test";
        b.ownerId = UUID.randomUUID();
        b.campCenter = new BlockPos(0, 64, 0);
        b.shopPos = new BlockPos(2, 64, 2);
        b.capitalEmeralds = capital;
        return b;
    }

    public static void run() {
        section("Denaro: portafoglio");
        EconomyConfig cfg = EconomyConfig.defaults();
        NpcEconomyData wallet = new NpcEconomyData();
        check("spend a saldo 0 rifiutato", !wallet.spend(1) && wallet.walletEmeralds == 0);
        check("spend 0/negativo rifiutato", !wallet.spend(0) && !wallet.spend(-5));
        check("earn 0/negativo rifiutato", !wallet.earn(0, cfg) && !wallet.earn(-1, cfg));
        check("earn null cfg rifiutato", !wallet.earn(1, null));
        check("earn fino al tetto", wallet.earn(cfg.maxWalletEmeralds, cfg)
                && wallet.walletEmeralds == cfg.maxWalletEmeralds);
        check("earn oltre tetto tutto-o-niente", !wallet.earn(1, cfg)
                && wallet.walletEmeralds == cfg.maxWalletEmeralds);
        check("spend tutto il saldo", wallet.spend(cfg.maxWalletEmeralds)
                && wallet.walletEmeralds == 0);
        wallet.walletEmeralds = Integer.MAX_VALUE;
        check("earn con wallet enorme: niente overflow", !wallet.canEarn(1, cfg)
                && !wallet.earn(Integer.MAX_VALUE, cfg)
                && wallet.walletEmeralds == Integer.MAX_VALUE);
        checkEq("walletRoom con wallet oltre tetto = 0", 0, wallet.walletRoom(cfg));
        wallet.walletEmeralds = -50;
        check("walletRoom mai negativo con wallet negativo",
                wallet.walletRoom(cfg) == cfg.maxWalletEmeralds);
        check("canSpend con wallet negativo sempre false", !wallet.canSpend(1));

        // Fuzz portafoglio: mai negativo, mai sopra tetto partendo da valido.
        Random rng = new Random(42);
        NpcEconomyData fuzzWallet = new NpcEconomyData();
        String walletViolation = null;
        for (int i = 0; i < 20000 && walletViolation == null; i++) {
            int amount = rng.nextInt(300) - 50;
            if (rng.nextBoolean()) fuzzWallet.earn(amount, cfg);
            else fuzzWallet.spend(amount);
            if (fuzzWallet.walletEmeralds < 0
                    || fuzzWallet.walletEmeralds > cfg.maxWalletEmeralds) {
                walletViolation = "i=" + i + " amount=" + amount
                        + " wallet=" + fuzzWallet.walletEmeralds;
            }
        }
        check("fuzz 20k earn/spend: 0 <= wallet <= tetto", walletViolation == null,
                String.valueOf(walletViolation));

        section("Denaro: prezzi");
        double[] bases = {0.01, 0.125, 0.5, 1, 2, 4, 100, 10000, -1, 0,
                Double.NaN, Double.POSITIVE_INFINITY};
        double[] currents = {0.01, 0.5, 1, 3, 100, 99999, -5, 0,
                Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY};
        String priceViolation = null;
        for (double base : bases) {
            for (double current : currents) {
                for (int stock : new int[]{-10, 0, 5, 1000}) {
                    for (int demand : new int[]{-3, 0, 8, 100000}) {
                        double next = PriceEngine.dailyPrice(current, base, stock, 32, demand, cfg);
                        if (!Double.isFinite(next) || next < 0.01
                                || next > PriceEngine.MAX_UNIT_PRICE) {
                            priceViolation = "base=" + base + " current=" + current
                                    + " stock=" + stock + " demand=" + demand + " next=" + next;
                        }
                    }
                }
            }
        }
        check("dailyPrice sempre finito in [0.01, MAX] anche con NaN/infiniti",
                priceViolation == null, String.valueOf(priceViolation));
        check("dailyPrice cfg null non crasha e resta in range",
                PriceEngine.dailyPrice(1, 1, 0, 32, 0, null) >= 0.01);
        // Passo giornaliero limitato quando il prezzo e' dentro l'ancora [base/2, base*3].
        String stepViolation = null;
        for (double current = 1.0; current <= 6.0; current += 0.25) {
            for (int stock : new int[]{0, 16, 32, 200}) {
                for (int demand : new int[]{0, 4, 50}) {
                    double next = PriceEngine.dailyPrice(current, 2.0, stock, 32, demand, cfg);
                    double ratio = next / current;
                    if (ratio < 1 - cfg.priceStepPerDay - 1e-9
                            || ratio > 1 + cfg.priceStepPerDay + 1e-9) {
                        stepViolation = "current=" + current + " next=" + next;
                    }
                }
            }
        }
        check("dailyPrice varia al massimo priceStepPerDay al giorno",
                stepViolation == null, String.valueOf(stepViolation));

        String retailViolation = null;
        for (double unit : new double[]{-1, 0, 0.001, 0.5, 4, 1e9, Double.NaN,
                Double.POSITIVE_INFINITY}) {
            for (int bundle : new int[]{-1, 0, 1, 4, 64, 100000}) {
                int retail = PriceEngine.retailBundleEmeralds(unit, bundle);
                if (retail < 1 || retail > PriceEngine.MAX_BUNDLE_EMERALDS) {
                    retailViolation = "unit=" + unit + " bundle=" + bundle + " retail=" + retail;
                }
            }
        }
        check("retailBundleEmeralds sempre in [1, MAX]", retailViolation == null,
                String.valueOf(retailViolation));

        String wholesaleViolation = null;
        for (double fraction : new double[]{-1, 0, 0.6, 0.95, 1.0, 5.0, Double.NaN,
                Double.POSITIVE_INFINITY}) {
            EconomyConfig c = EconomyConfig.defaults();
            c.wholesaleFraction = fraction;
            for (int retail = 2; retail <= 1000; retail++) {
                int wholesale = PriceEngine.wholesaleBundleEmeralds(retail, c);
                if (wholesale < 1 || wholesale >= retail) {
                    wholesaleViolation = "fraction=" + fraction + " retail=" + retail
                            + " wholesale=" + wholesale;
                }
            }
        }
        check("wholesale < retail per retail>=2, qualunque frazione config (anti wash-trading)",
                wholesaleViolation == null, String.valueOf(wholesaleViolation));
        checkEq("wholesale con retail=1 resta 1 (margine impossibile, rifiuto a carico dei chiamanti)",
                1, PriceEngine.wholesaleBundleEmeralds(1, cfg));

        section("Risorse: magazzino negozio");
        ShopInventory stock = new ShopInventory();
        check("put smeraldi/air rifiutati (la cassa denaro non e' magazzino)",
                !stock.put(Items.EMERALD, 1, cfg) && !stock.put(Items.AIR, 1, cfg)
                && stock.isEmpty());
        check("put amount<=0 rifiutato", !stock.put(Items.BREAD, 0, cfg)
                && !stock.put(Items.BREAD, -3, cfg));
        check("put oltre tetto per-mercanzia rifiutato senza mutare",
                !stock.put(Items.BREAD, cfg.maxStockPerItem + 1, cfg) && stock.isEmpty());
        check("put fino al tetto", stock.put(Items.BREAD, cfg.maxStockPerItem, cfg)
                && stock.count(Items.BREAD) == cfg.maxStockPerItem);
        check("put oltre tetto a magazzino pieno rifiutato",
                !stock.put(Items.BREAD, 1, cfg)
                && stock.count(Items.BREAD) == cfg.maxStockPerItem);
        check("take oltre scorte rifiutato senza mutare",
                !stock.take(Items.BREAD, cfg.maxStockPerItem + 1)
                && stock.count(Items.BREAD) == cfg.maxStockPerItem);
        check("take parziale", stock.take(Items.BREAD, 100)
                && stock.count(Items.BREAD) == cfg.maxStockPerItem - 100);
        // Item con maxStack=1: il limite fisico e' 27 slot.
        ShopInventory tools = new ShopInventory();
        check("27 picconi (maxStack 1) entrano, il 28o no",
                tools.put(Items.STONE_PICKAXE, 27, cfg)
                && !tools.put(Items.STONE_PICKAXE, 1, cfg)
                && tools.count(Items.STONE_PICKAXE) == 27);
        // drainAll: conservazione totale, magazzino vuoto dopo.
        ShopInventory drain = new ShopInventory();
        drain.put(Items.BREAD, 100, cfg);
        drain.put(Items.COAL, 37, cfg);
        int drainedTotal = drain.drainAll().stream().mapToInt(ItemStack::getCount).sum();
        check("drainAll restituisce tutto e svuota", drainedTotal == 137 && drain.isEmpty());
        check("snapshot non muta", drain.put(Items.BREAD, 5, cfg)
                && drain.snapshot().size() == 1 && drain.count(Items.BREAD) == 5);

        // Fuzz magazzino: conteggi mai negativi, mai sopra tetto, conservazione.
        ShopInventory fuzzStock = new ShopInventory();
        int expectedBread = 0;
        String stockViolation = null;
        for (int i = 0; i < 20000 && stockViolation == null; i++) {
            int amount = rng.nextInt(80) - 10;
            if (rng.nextBoolean()) {
                if (fuzzStock.put(Items.BREAD, amount, cfg)) expectedBread += amount;
            } else {
                if (fuzzStock.take(Items.BREAD, amount)) expectedBread -= amount;
            }
            int actual = fuzzStock.count(Items.BREAD);
            if (actual != expectedBread || actual < 0 || actual > cfg.maxStockPerItem) {
                stockViolation = "i=" + i + " amount=" + amount + " atteso=" + expectedBread
                        + " ottenuto=" + actual;
            }
        }
        check("fuzz 20k put/take: conteggio esatto, mai negativo/sopra tetto",
                stockViolation == null, String.valueOf(stockViolation));

        section("Denaro: fondazione/upgrade/chiusura");
        NpcEconomyData founder = new NpcEconomyData();
        founder.walletEmeralds = 20;
        founder.entrepreneurTrait = 90;
        UUID founderId = UUID.randomUUID();
        BusinessData stall = EconomyService.foundStall(founderId, founder, "Panetteria",
                BusinessData.Sector.BAKERY, new BlockPos(0, 64, 0), new BlockPos(2, 64, 2),
                0, 10, cfg);
        check("foundStall sposta il capitale wallet->cassa (conservato)",
                stall != null && founder.walletEmeralds == 20 - cfg.stallCapitalEmeralds
                && stall.capitalEmeralds == cfg.stallCapitalEmeralds
                && stall.id.equals(founder.ownedBusinessId));
        check("foundStall seconda impresa per lo stesso proprietario rifiutata",
                EconomyService.foundStall(founderId, founder, "Altra",
                        BusinessData.Sector.BAKERY, new BlockPos(0, 64, 0),
                        new BlockPos(3, 64, 3), 1, 10, cfg) == null);
        NpcEconomyData poor = new NpcEconomyData();
        poor.walletEmeralds = cfg.stallCapitalEmeralds - 1;
        poor.entrepreneurTrait = 100;
        check("foundStall senza capitale rifiutata senza mutare",
                EconomyService.foundStall(UUID.randomUUID(), poor, "X",
                        BusinessData.Sector.BAKERY, new BlockPos(0, 64, 0),
                        new BlockPos(2, 64, 2), 0, 10, cfg) == null
                && poor.walletEmeralds == cfg.stallCapitalEmeralds - 1
                && poor.ownedBusinessId == null);
        NpcEconomyData employed = new NpcEconomyData();
        employed.walletEmeralds = 100;
        employed.entrepreneurTrait = 100;
        employed.employerBusinessId = UUID.randomUUID();
        check("foundStall da dipendente rifiutata",
                EconomyService.foundStall(UUID.randomUUID(), employed, "X",
                        BusinessData.Sector.BAKERY, new BlockPos(0, 64, 0),
                        new BlockPos(2, 64, 2), 0, 10, cfg) == null);
        check("foundStall a campo pieno rifiutata",
                !BusinessRules.canFoundStall(100, 100, cfg.maxBusinessesPerCamp, cfg)
                && BusinessRules.canFoundStall(100, 100, cfg.maxBusinessesPerCamp - 1, cfg));

        BusinessData upgrade = business(BusinessData.Sector.BAKERY, cfg.shopCapitalEmeralds);
        upgrade.stage = BusinessData.Stage.STALL;
        upgrade.reputation = 99;
        check("upgradeToShop una volta, reputazione clampata a 100, cassa intatta",
                EconomyService.upgradeToShop(upgrade, cfg)
                && upgrade.stage == BusinessData.Stage.SHOP
                && upgrade.reputation == 100
                && upgrade.capitalEmeralds == cfg.shopCapitalEmeralds
                && !EconomyService.upgradeToShop(upgrade, cfg));

        BusinessData closing = business(BusinessData.Sector.BAKERY, 50);
        closing.employees.add(new BusinessData.EmployeeRecord(
                UUID.randomUUID(), BusinessData.Role.CLERK, 2, 0));
        NpcEconomyData owner = new NpcEconomyData();
        owner.walletEmeralds = cfg.maxWalletEmeralds - 10;
        owner.ownedBusinessId = closing.id;
        List<UUID> exEmployees = EconomyService.closeBusiness(closing, owner, cfg);
        check("closeBusiness rimborsa fino al tetto wallet, resto resta in cassa (conservato)",
                owner.walletEmeralds == cfg.maxWalletEmeralds
                && closing.capitalEmeralds == 40
                && closing.stage == BusinessData.Stage.CLOSED
                && owner.ownedBusinessId == null
                && exEmployees.size() == 1 && closing.employees.isEmpty());
        check("closeBusiness seconda volta no-op",
                EconomyService.closeBusiness(closing, owner, cfg).isEmpty()
                && closing.capitalEmeralds == 40);
        BusinessData negativeCapital = business(BusinessData.Sector.BAKERY, -30);
        EconomyService.closeBusiness(negativeCapital, new NpcEconomyData(), cfg);
        check("closeBusiness con cassa negativa la clamp a 0",
                negativeCapital.capitalEmeralds == 0);

        section("Denaro: vendite NPC e player");
        BusinessData shop = business(BusinessData.Sector.BAKERY, 10);
        shop.stock.put(Items.BREAD, 8, cfg);
        PriceCatalog.Offer bread = PriceCatalog.offerFor(BusinessData.Sector.BAKERY, Items.BREAD);
        NpcEconomyData customer = new NpcEconomyData();
        customer.walletEmeralds = 10;
        int moneyBefore = customer.walletEmeralds + shop.capitalEmeralds;
        check("npcCustomerBuy: wallet->cassa e scorte-1 pacco, denaro conservato",
                EconomyService.npcCustomerBuy(customer, shop, bread, 1000, cfg)
                && customer.walletEmeralds + shop.capitalEmeralds == moneyBefore
                && shop.stock.count(Items.BREAD) == 8 - bread.bundleSize);
        NpcEconomyData broke = new NpcEconomyData();
        int stockBefore = shop.stock.count(Items.BREAD);
        check("npcCustomerBuy senza soldi rifiutato senza mutare",
                !EconomyService.npcCustomerBuy(broke, shop, bread, 1000, cfg)
                && shop.stock.count(Items.BREAD) == stockBefore);
        check("npcCustomerBuy di notte rifiutato",
                !EconomyService.npcCustomerBuy(customer, shop, bread, 20000, cfg));
        PriceCatalog.Offer wheat = PriceCatalog.offerFor(BusinessData.Sector.BAKERY, Items.WHEAT);
        shop.stock.put(Items.WHEAT, 16, cfg);
        check("npcCustomerBuy materie prime (non sellable) rifiutato",
                !EconomyService.npcCustomerBuy(customer, shop, wheat, 1000, cfg));
        BusinessData fullTill = business(BusinessData.Sector.BAKERY, cfg.maxCapitalEmeralds);
        fullTill.stock.put(Items.BREAD, 8, cfg);
        check("npcCustomerBuy con cassa piena rifiutato senza mutare",
                !EconomyService.npcCustomerBuy(customer, fullTill, bread, 1000, cfg)
                && fullTill.stock.count(Items.BREAD) == 8
                && fullTill.capitalEmeralds == cfg.maxCapitalEmeralds);
        // Probe: il servizio non esclude il proprietario (lo fa il chiamante in NpcEntity).
        BusinessData ownShop = business(BusinessData.Sector.BAKERY, 10);
        ownShop.stock.put(Items.BREAD, 64, cfg);
        NpcEconomyData ownWallet = new NpcEconomyData();
        ownWallet.walletEmeralds = 100;
        ownWallet.ownedBusinessId = ownShop.id;
        for (int i = 0; i < 10; i++) {
            EconomyService.npcCustomerBuy(ownWallet, ownShop, bread, 1000, cfg);
        }
        check("npcCustomerBuy esclude il proprietario: niente auto-acquisti",
                ownShop.salesTotal == 0 && ownShop.demandToday(bread.itemId()) == 0
                        && ownWallet.walletEmeralds == 100);

        // playerTrade acquisto: conservazione smeraldi e merci.
        BusinessData playerShop = business(BusinessData.Sector.BAKERY, 10);
        playerShop.stock.put(Items.BREAD, 8, cfg);
        Player buyer = new Player();
        buyer.stubSetMainHand(new ItemStack(Items.EMERALD, 5));
        String buyMsg = EconomyService.playerTrade(buyer, playerShop, 100000, 1000, 5, cfg);
        int buyerEmeralds = buyer.getMainHandItem().getCount()
                + buyer.getInventory().stubCount(Items.EMERALD);
        check("playerTrade compra: smeraldi conservati (mano+inventario+cassa), pane consegnato",
                buyerEmeralds + playerShop.capitalEmeralds == 15
                && buyer.getInventory().stubCount(Items.BREAD) == bread.bundleSize
                && playerShop.stock.count(Items.BREAD) == 8 - bread.bundleSize
                && buyMsg.contains("affare fatto"), buyMsg);
        int capitalAfterBuy = playerShop.capitalEmeralds;
        EconomyService.playerTrade(buyer, playerShop, 100001, 1000, 5, cfg);
        check("playerTrade in cooldown non muta nulla",
                playerShop.capitalEmeralds == capitalAfterBuy
                && buyer.getMainHandItem().getCount() == 3);
        // playerTrade vendita all'ingrosso.
        BusinessData sellShop = business(BusinessData.Sector.BAKERY, 10);
        Player seller = new Player();
        seller.stubSetMainHand(new ItemStack(Items.WHEAT, 8));
        EconomyService.playerTrade(seller, sellShop, 100000, 1000, 5, cfg);
        check("playerTrade vende all'ingrosso: merce in magazzino, smeraldi conservati",
                seller.getMainHandItem().getCount() == 0
                && sellShop.stock.count(Items.WHEAT) == 8
                && sellShop.capitalEmeralds + seller.getInventory().stubCount(Items.EMERALD) == 10);
        // Wash-trading: prezzo crollato a 1 smeraldo/pacco = niente acquisto ingrosso.
        BusinessData cheapShop = business(BusinessData.Sector.BAKERY, 10);
        cheapShop.priceByItemId.put(bread.itemId(), 0.1);
        Player washer = new Player();
        washer.stubSetMainHand(new ItemStack(Items.BREAD, 4));
        EconomyService.playerTrade(washer, cheapShop, 100000, 1000, 5, cfg);
        check("playerTrade anti wash-trading a retail=1: rifiutato senza mutare",
                washer.getMainHandItem().getCount() == 4
                && cheapShop.capitalEmeralds == 10
                && cheapShop.stock.count(Items.BREAD) == 0);

        section("Risorse: trasformazione e giorno economico");
        BusinessData bakery = business(BusinessData.Sector.BAKERY, 0);
        bakery.stock.put(Items.WHEAT, 10, cfg);
        int converted = EconomyService.processStock(bakery, cfg);
        check("processStock panetteria 3 grano->1 pane, input consumati davvero",
                converted == 3 && bakery.stock.count(Items.WHEAT) == 1
                && bakery.stock.count(Items.BREAD) == 3);
        BusinessData building = business(BusinessData.Sector.BUILDING, 0);
        building.stock.put(Items.OAK_LOG, 2, cfg);
        EconomyService.processStock(building, cfg);
        check("processStock materiali 1 tronco->4 assi",
                building.stock.count(Items.OAK_LOG) == 0
                && building.stock.count(Items.OAK_PLANKS) == 8);
        BusinessData hardware = business(BusinessData.Sector.HARDWARE, 0);
        hardware.stock.put(Items.RAW_IRON, 1, cfg);
        check("processStock ferramenta senza carbone: nessuna conversione dal nulla",
                EconomyService.processStock(hardware, cfg) == 0
                && hardware.stock.count(Items.RAW_IRON) == 1
                && hardware.stock.count(Items.IRON_INGOT) == 0);
        hardware.stock.put(Items.COAL, 1, cfg);
        check("processStock ferramenta ferro+carbone->lingotto",
                EconomyService.processStock(hardware, cfg) == 1
                && hardware.stock.count(Items.IRON_INGOT) == 1);

        BusinessData daily = business(BusinessData.Sector.BAKERY, 0);
        daily.lastPriceUpdateDay = 5;
        daily.addDemand(bread.itemId(), 3);
        check("dailyUpdate stesso giorno idempotente (niente doppio passo)",
                !EconomyService.dailyUpdate(daily, 5, cfg)
                && daily.demandToday(bread.itemId()) == 3);
        check("dailyUpdate giorno passato no-op",
                !EconomyService.dailyUpdate(daily, 4, cfg));
        check("dailyUpdate giorno nuovo: domanda azzerata, prezzo registrato e in range",
                EconomyService.dailyUpdate(daily, 6, cfg)
                && daily.demandToday(bread.itemId()) == 0
                && daily.lastPriceUpdateDay == 6
                && daily.currentUnitPrice(bread) >= 0.01
                && daily.currentUnitPrice(bread) <= PriceEngine.MAX_UNIT_PRICE);
        check("dailyUpdate ripetuto lo stesso giorno non ri-applica (daysInRed fermo)",
                daily.daysInRed == 1 && !EconomyService.dailyUpdate(daily, 6, cfg)
                && daily.daysInRed == 1);
        daily.capitalEmeralds = 5;
        EconomyService.dailyUpdate(daily, 7, cfg);
        checkEq("daysInRed azzerato quando la cassa torna positiva", 0, daily.daysInRed);
        BusinessData closedDaily = business(BusinessData.Sector.BAKERY, 0);
        closedDaily.stage = BusinessData.Stage.CLOSED;
        check("dailyUpdate su impresa chiusa no-op",
                !EconomyService.dailyUpdate(closedDaily, 99, cfg));

        section("Denaro: regole impresa");
        BusinessData hireCheck = business(BusinessData.Sector.BAKERY, 14);
        check("canHire richiede una settimana di salario per tutti",
                BusinessRules.canHire(hireCheck, 2, cfg)
                && !BusinessRules.canHire(hireCheck, 3, cfg));
        hireCheck.employees.add(new BusinessData.EmployeeRecord(
                UUID.randomUUID(), BusinessData.Role.CLERK, 2, 0));
        check("canHire con un dipendente conta anche il suo salario",
                !BusinessRules.canHire(hireCheck, 2, cfg));
        BusinessData restock = business(BusinessData.Sector.BAKERY, 100);
        check("canRestock con margine positivo e cassa sufficiente",
                BusinessRules.canRestock(restock, bread, 1, cfg));
        restock.priceByItemId.put(bread.itemId(), 0.1);
        check("canRestock rifiutato a prezzo crollato (niente margine)",
                !BusinessRules.canRestock(restock, bread, 1, cfg));
        BusinessData red = business(BusinessData.Sector.BAKERY, 0);
        red.daysInRed = cfg.bankruptcyGraceDays;
        check("shouldClose: cassa vuota, scaffali vuoti, grazia scaduta",
                BusinessRules.shouldClose(red, cfg));
        red.stock.put(Items.WHEAT, 8, cfg);
        check("shouldClose: sole materie prime non salvano l'impresa zombie",
                BusinessRules.shouldClose(red, cfg));
        red.stock.put(Items.BREAD, 4, cfg);
        check("shouldClose: merce vendibile in scorta tiene aperta",
                !BusinessRules.shouldClose(red, cfg));
        check("heirScore limitato e monotono",
                BusinessRules.heirScore(1000, 1000, true) == 100 + 500 + 10
                && BusinessRules.heirScore(-5, -5, false) == 0);

        // Domanda: mai negativa, tetto anti-overflow.
        BusinessData demand = business(BusinessData.Sector.BAKERY, 0);
        demand.addDemand("minecraft:bread", Integer.MAX_VALUE);
        checkEq("addDemand con tetto anti-overflow", 100000,
                demand.demandToday("minecraft:bread"));
        demand.reduceDemand("minecraft:bread", Integer.MAX_VALUE);
        checkEq("reduceDemand mai sotto zero", 0, demand.demandToday("minecraft:bread"));
        demand.addDemand(null, 5);
        demand.addDemand("minecraft:bread", -5);
        checkEq("addDemand input invalidi ignorati", 0, demand.demandToday("minecraft:bread"));

        // Fornitori: mappa per-UUID con tetto, mai sfrattato l'ultimo registrato.
        BusinessData suppliers = business(BusinessData.Sector.BAKERY, 0);
        UUID lastSupplier = null;
        for (int i = 0; i < BusinessData.MAX_SUPPLIERS + 10; i++) {
            BusinessData.SupplierRecord record = new BusinessData.SupplierRecord();
            record.npcId = UUID.randomUUID();
            record.lastDeliveryDay = i;
            suppliers.recordSupplier(record);
            lastSupplier = record.npcId;
        }
        check("recordSupplier tetto MAX_SUPPLIERS, ultimo registrato mai sfrattato",
                suppliers.suppliersByNpcId.size() == BusinessData.MAX_SUPPLIERS
                && suppliers.supplierFor(lastSupplier) != null);
        BusinessData.SupplierRecord same = new BusinessData.SupplierRecord();
        same.npcId = lastSupplier;
        same.lastDeliveryDay = 999;
        suppliers.recordSupplier(same);
        check("recordSupplier stesso UUID aggiorna senza duplicare",
                suppliers.suppliersByNpcId.size() == BusinessData.MAX_SUPPLIERS
                && suppliers.supplierFor(lastSupplier).lastDeliveryDay == 999);

        // Prezzo corrente difensivo.
        BusinessData pricey = business(BusinessData.Sector.BAKERY, 0);
        pricey.priceByItemId.put(bread.itemId(), Double.POSITIVE_INFINITY);
        check("currentUnitPrice Infinity da NBT ricade sul prezzo base",
                pricey.currentUnitPrice(bread) == bread.baseUnitPrice);
        pricey.priceByItemId.put(bread.itemId(), 1e9);
        check("currentUnitPrice oltre tetto clampato",
                pricey.currentUnitPrice(bread) == PriceEngine.MAX_UNIT_PRICE);

        // Deposito/drop merci con NPC stub: conservazione inventario<->magazzino.
        NpcEntity npc = new NpcEntity();
        npc.stubGive(Items.WHEAT, 10);
        BusinessData depositShop = business(BusinessData.Sector.BAKERY, 0);
        check("depositFromNpc sposta merci vere inventario->magazzino",
                EconomyService.depositFromNpc(npc, depositShop, Items.WHEAT, 6, cfg)
                && npc.countItem(Items.WHEAT) == 4
                && depositShop.stock.count(Items.WHEAT) == 6);
        check("depositFromNpc oltre inventario rifiutato senza mutare",
                !EconomyService.depositFromNpc(npc, depositShop, Items.WHEAT, 99, cfg)
                && npc.countItem(Items.WHEAT) == 4
                && depositShop.stock.count(Items.WHEAT) == 6);
        check("dropStockAt rimette le merci nel mondo (registrate dallo stub)",
                EconomyService.dropStockAt(npc, depositShop, Items.WHEAT, 6)
                && depositShop.stock.count(Items.WHEAT) == 0
                && npc.stubLevel().stubDropped().stream()
                        .mapToInt(e -> e.stubStack().getCount()).sum() == 6);
    }
}
