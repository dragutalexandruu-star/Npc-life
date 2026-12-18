package it.alex.npclife.economy;

import it.alex.npclife.NpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Transazioni economia v2 base (design_economia.md §4-5, §8): fondazione
 * bancarella, upgrade negozio, assunzione/salario dipendente, fornitore
 * locale all'ingrosso, clienti NPC, scambio col player migliorato (compra a
 * pacchi con prezzi veri / vende all'ingrosso / info prezzi), prezzi
 * giornalieri, trasformazione merci, chiusura.
 *
 * Regole anti-duplicazione, valide per ogni metodo:
 * - solo server: il chiamante (hook) gira gia' lato server; qui si ricontrolla
 *   dove c'e' un'entita' coinvolta;
 * - validate-then-mutate: saldo, scorte, spazio e tetti si controllano tutti
 *   PRIMA di toccare qualsiasi cosa; un rifiuto non muta nulla;
 * - smeraldi: portafoglio NPC, cassa impresa e smeraldi-item del player si
 *   convertono 1:1, mai creati ne' distrutti (dotazione iniziale a parte,
 *   dichiarata in EconomyConfig.startingWalletEmeralds);
 * - merci: si muovono tra inventario NPC, magazzino negozio e inventario
 *   player in quantita' uguali; le trasformazioni consumano gli input veri.
 *
 * Frequenza: nessun metodo va chiamato ogni tick. Prezzi/salari/assunzioni
 * una volta al giorno di gioco (dailyUpdate/payDailySalaries sono idempotenti
 * per giorno e senza catch-up: un salto di piu' giorni fa un solo passo,
 * coerente col principio "vita vera, niente catch-up").
 */
public final class EconomyService {
    private EconomyService() {}

    // ---------- Prezzi e orari ----------

    public static boolean isOpenHours(BusinessData b, long dayTime, EconomyConfig cfg) {
        long t = ((dayTime % 24000L) + 24000L) % 24000L;
        long close = b.sector == BusinessData.Sector.INN ? cfg.innCloseDayTime : cfg.shopCloseDayTime;
        return t >= cfg.shopOpenDayTime && t < close;
    }

    public static int retailBundlePrice(BusinessData b, PriceCatalog.Offer offer) {
        return PriceEngine.retailBundleEmeralds(b.currentUnitPrice(offer), offer.bundleSize);
    }

    public static int wholesaleBundlePrice(BusinessData b, PriceCatalog.Offer offer, EconomyConfig cfg) {
        return PriceEngine.wholesaleBundleEmeralds(retailBundlePrice(b, offer), cfg);
    }

    // ---------- Fondazione e crescita ----------

    /**
     * Fonda una bancarella: il capitale iniziale si sposta dal portafoglio del
     * fondatore alla cassa impresa (conservato). Le prime merci le deposita
     * il chiamante dall'inventario vero del fondatore (depositFromNpc).
     * Ritorna null senza mutare nulla se le regole non lo permettono.
     */
    public static BusinessData foundStall(UUID ownerId, NpcEconomyData ownerData,
                                          String brandName, BusinessData.Sector sector,
                                          BlockPos campCenter, BlockPos shopPos,
                                          int businessesInCamp, long day, EconomyConfig cfg) {
        if (ownerId == null || ownerData == null || sector == null
                || campCenter == null || shopPos == null) return null;
        if (ownerData.ownedBusinessId != null || ownerData.isEmployed()) return null;
        if (!BusinessRules.canFoundStall(ownerData.entrepreneurTrait, ownerData.walletEmeralds,
                businessesInCamp, cfg)) return null;
        if (!ownerData.spend(cfg.stallCapitalEmeralds)) return null;

        BusinessData b = new BusinessData();
        b.brandName = brandName == null ? "" : brandName;
        b.sector = sector;
        b.stage = BusinessData.Stage.STALL;
        b.founderId = ownerId;
        b.ownerId = ownerId;
        b.campCenter = campCenter.immutable();
        b.shopPos = shopPos.immutable();
        b.capitalEmeralds = cfg.stallCapitalEmeralds;
        b.foundedDay = day;
        b.lastPriceUpdateDay = day;
        ownerData.ownedBusinessId = b.id;
        return b;
    }

    /**
     * Bancarella -> negozio. La soglia di capitale e' una riserva, non una
     * spesa: nessun smeraldo sparisce. Il chiamante piazza il marcatore
     * fisico (cassa/insegna) e annuncia l'apertura.
     */
    public static boolean upgradeToShop(BusinessData b, EconomyConfig cfg) {
        if (!BusinessRules.canUpgradeToShop(b, cfg)) return false;
        b.stage = BusinessData.Stage.SHOP;
        b.reputation = Math.min(100, b.reputation + 5);
        return true;
    }

    /** Deposita merci vere dall'inventario di un NPC nel magazzino negozio. */
    public static boolean depositFromNpc(NpcEntity npc, BusinessData b, Item item,
                                         int amount, EconomyConfig cfg) {
        if (npc == null || npc.level().isClientSide() || !b.isOpen()) return false;
        if (amount <= 0 || npc.countItem(item) < amount) return false;
        if (!b.stock.canPut(item, amount, cfg)) return false;
        if (!npc.consumeItem(item, amount)) return false;
        if (!b.stock.put(item, amount, cfg)) {
            // Non dovrebbe succedere (canPut appena verificato): restituisci tutto.
            npc.addToInventory(new ItemStack(item, amount));
            return false;
        }
        return true;
    }

    /**
     * Svuota merci dal magazzino a terra davanti a un NPC (es. chiusura:
     * le scorte restano nel mondo, raccoglibili, invece di sparire o
     * duplicarsi in un inventario senza spazio garantito).
     */
    public static boolean dropStockAt(NpcEntity npc, BusinessData b, Item item, int amount) {
        if (npc == null || npc.level().isClientSide() || amount <= 0) return false;
        if (!b.stock.take(item, amount)) return false;
        ServerLevel level = (ServerLevel) npc.level();
        level.addFreshEntity(new ItemEntity(level, npc.getX(), npc.getY() + 0.5, npc.getZ(),
                new ItemStack(item, amount)));
        return true;
    }

    // ---------- Dipendenti e salari (design §5) ----------

    public static boolean hire(BusinessData b, UUID employeeId, NpcEconomyData employeeData,
                               BusinessData.Role role, int dailySalary, long day, EconomyConfig cfg) {
        if (employeeId == null || employeeData == null) return false;
        if (employeeId.equals(b.ownerId) || b.isEmployee(employeeId)) return false;
        if (employeeData.isEmployed() || employeeData.ownedBusinessId != null) return false;
        if (!BusinessRules.canHire(b, dailySalary, cfg)) return false;
        BusinessData.Role safeRole = role == null ? BusinessData.Role.CLERK : role;
        b.employees.add(new BusinessData.EmployeeRecord(employeeId, safeRole, dailySalary, day));
        employeeData.employerBusinessId = b.id;
        employeeData.role = safeRole;
        employeeData.dailySalary = dailySalary;
        return true;
    }

    /** Licenziamento/dimissioni: rimuove il contratto e libera l'NPC. */
    public static boolean endEmployment(BusinessData b, UUID employeeId, NpcEconomyData employeeData) {
        BusinessData.EmployeeRecord record = b.employee(employeeId);
        if (record == null) return false;
        b.employees.remove(record);
        if (employeeData != null && b.id.equals(employeeData.employerBusinessId)) {
            employeeData.clearEmployment();
        }
        return true;
    }

    /**
     * Salari giornalieri: al massimo un giorno di salario per dipendente per
     * chiamata, niente catch-up dei giorni in cui il campo era scaricato.
     * Dipendenti non caricati (assenti da dataById) vengono saltati senza
     * penalita': la loro vita e' in pausa come tutto il resto.
     * Ritorna gli id di chi si e' licenziato per salari non pagati; il
     * chiamante li annuncia (i dati sono gia' stati liberati qui).
     */
    public static List<UUID> payDailySalaries(BusinessData b, Map<UUID, NpcEconomyData> dataById,
                                              long day, EconomyConfig cfg) {
        List<UUID> quit = new ArrayList<>();
        if (!b.isOpen() || dataById == null) return quit;
        for (BusinessData.EmployeeRecord e : new ArrayList<>(b.employees)) {
            if (day <= e.lastPaidDay) continue;
            NpcEconomyData data = dataById.get(e.npcId);
            if (data == null) continue; // non caricato: in pausa, nessuna penalita'
            e.lastPaidDay = day;        // questo giorno e' deciso, pagato o no
            if (e.dailySalary <= 0) continue;
            if (b.capitalEmeralds >= e.dailySalary && !data.canEarn(e.dailySalary, cfg)) {
                // Portafoglio pieno: salario accantonato in cassa, nessun torto.
                e.unpaidDays = 0;
                continue;
            }
            if (b.capitalEmeralds >= e.dailySalary && data.earn(e.dailySalary, cfg)) {
                b.capitalEmeralds -= e.dailySalary;
                e.unpaidDays = 0;
                e.satisfaction = Math.min(100, e.satisfaction + 2);
            } else {
                e.unpaidDays++;
                e.satisfaction = Math.max(-100, e.satisfaction - 10);
                b.reputation = Math.max(-100, b.reputation - 2);
                if (e.unpaidDays >= cfg.unpaidDaysBeforeQuit) {
                    endEmployment(b, e.npcId, data);
                    quit.add(e.npcId);
                }
            }
        }
        return quit;
    }

    // ---------- Fornitore locale (design §4) ----------

    /**
     * Consegna all'ingrosso da un produttore NPC del campo: merci dal suo
     * inventario vero al magazzino, smeraldi dalla cassa al suo portafoglio.
     * Al massimo una consegna al giorno dallo stesso fornitore. La vicinanza
     * al negozio la garantisce il chiamante (hook a bassa frequenza).
     */
    public static boolean restockFromSupplierNpc(BusinessData b, NpcEntity supplier,
                                                 NpcEconomyData supplierData,
                                                 PriceCatalog.Offer offer, int bundles,
                                                 long day, EconomyConfig cfg) {
        if (supplier == null || supplierData == null || supplier.level().isClientSide()) return false;
        if (supplier.getUUID().equals(b.ownerId)) return false;
        if (bundles <= 0 || bundles > cfg.supplierDeliveryBundles) return false;
        if (b.supplier != null && supplier.getUUID().equals(b.supplier.npcId)
                && b.supplier.lastDeliveryDay == day) return false;
        if (!BusinessRules.canRestock(b, offer, bundles, cfg)) return false;

        int quantity = offer.bundleSize * bundles;
        int cost = wholesaleBundlePrice(b, offer, cfg) * bundles;
        if (supplier.countItem(offer.item) < quantity) return false;
        if (!supplierData.canEarn(cost, cfg)) return false;

        // Da qui in poi tutto e' stato verificato: mutazioni in sequenza sicura.
        if (!supplier.consumeItem(offer.item, quantity)) return false;
        if (!b.stock.put(offer.item, quantity, cfg)) {
            supplier.addToInventory(new ItemStack(offer.item, quantity));
            return false;
        }
        b.capitalEmeralds -= cost;
        supplierData.earn(cost, cfg);

        BusinessData.SupplierRecord record = new BusinessData.SupplierRecord();
        record.npcId = supplier.getUUID();
        record.itemId = offer.itemId();
        record.wholesaleBundleEmeralds = wholesaleBundlePrice(b, offer, cfg);
        record.lastDeliveryDay = day;
        b.supplier = record;
        return true;
    }

    // ---------- Clienti NPC (design §2: bisogni veri) ----------

    /**
     * Un NPC cliente compra un pacco: portafoglio -> cassa, magazzino ->
     * (il chiamante mette subito il pacco nel suo inventario, dopo aver
     * verificato lo spazio con l'hook hasInventorySpaceFor: vedi patch).
     * Ritorna false senza mutare se chiuso, senza scorte o senza soldi.
     */
    public static boolean npcCustomerBuy(NpcEconomyData customerData, BusinessData b,
                                         PriceCatalog.Offer offer, long dayTime, EconomyConfig cfg) {
        if (customerData == null || offer == null || !offer.sellable) return false;
        if (!cfg.economyEnabled || !b.isOpen() || !isOpenHours(b, dayTime, cfg)) return false;
        int price = retailBundlePrice(b, offer);
        if (b.stock.count(offer.item) < offer.bundleSize) return false;
        if (!customerData.canSpend(price)) return false;
        if (b.capitalEmeralds + price > cfg.maxCapitalEmeralds) return false;

        if (!b.stock.take(offer.item, offer.bundleSize)) return false;
        customerData.spend(price);
        b.capitalEmeralds += price;
        registerSale(b, offer);
        return true;
    }

    private static void registerSale(BusinessData b, PriceCatalog.Offer offer) {
        b.addDemand(offer.itemId(), 1);
        b.salesTotal++;
        if (b.salesTotal % 10 == 0) b.reputation = Math.min(100, b.reputation + 1);
    }

    // ---------- Scambio col player migliorato (design §8) ----------

    /**
     * Click destro sul titolare, senza GUI (v2):
     * - smeraldi in mano: compra 1 pacco della prima merce vendibile in scorta
     *   al prezzo corrente;
     * - merce del settore in mano: vende 1 pacco al negozio all'ingrosso
     *   (player fornitore);
     * - altro: listino prezzi e scorte.
     * Ritorna il messaggio da mostrare al player. Cooldown anti-spam per
     * impresa; in creativa lo scambio avviene comunque con shrink/pagamento
     * veri (testabile, conservato), a differenza dello scambio v1.
     */
    public static String playerTrade(Player player, BusinessData b, long nowTick,
                                     long dayTime, long day, EconomyConfig cfg) {
        if (!cfg.economyEnabled) return b.brandName + ": l'economia e' disattivata.";
        if (!b.isOpen()) return b.brandName + " ha chiuso.";
        if (nowTick - b.lastPlayerTradeTick < cfg.playerTradeCooldownTicks) {
            return b.brandName + ": un attimo, sto servendo un altro cliente.";
        }
        if (!isOpenHours(b, dayTime, cfg)) {
            return b.brandName + " e' chiusa adesso. Torna di giorno!";
        }
        ItemStack held = player.getMainHandItem();

        if (held.is(Items.EMERALD)) {
            for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
                if (!offer.sellable || b.stock.count(offer.item) < offer.bundleSize) continue;
                int price = retailBundlePrice(b, offer);
                if (held.getCount() < price) {
                    return b.brandName + ": " + offer.bundleSize + "x "
                            + offer.item.getDescription().getString() + " costa " + price
                            + " smeraldi. " + priceList(b);
                }
                if (b.capitalEmeralds + price > cfg.maxCapitalEmeralds) {
                    return b.brandName + ": la cassa e' piena, non posso vendere adesso.";
                }
                if (!b.stock.take(offer.item, offer.bundleSize)) break;
                held.shrink(price);
                b.capitalEmeralds += price;
                b.lastPlayerTradeTick = nowTick;
                registerSale(b, offer);
                ItemStack goods = new ItemStack(offer.item, offer.bundleSize);
                if (!player.getInventory().add(goods)) player.drop(goods, false);
                return b.brandName + ": affare fatto! " + offer.bundleSize + "x "
                        + offer.item.getDescription().getString() + " per " + price + " smeraldi.";
            }
            return b.brandName + ": scaffali vuoti per ora, stiamo aspettando il fornitore.";
        }

        PriceCatalog.Offer offer = PriceCatalog.offerFor(b.sector, held.getItem());
        if (offer != null && !held.isEmpty()) {
            int wholesale = wholesaleBundlePrice(b, offer, cfg);
            if (held.getCount() < offer.bundleSize) {
                return b.brandName + ": compro pacchi da " + offer.bundleSize + "x "
                        + offer.item.getDescription().getString() + " a " + wholesale + " smeraldi.";
            }
            if (b.capitalEmeralds < wholesale) {
                return b.brandName + ": non ho abbastanza smeraldi in cassa per comprare.";
            }
            if (!b.stock.canPut(offer.item, offer.bundleSize, cfg)) {
                return b.brandName + ": magazzino pieno di questa merce, grazie comunque.";
            }
            held.shrink(offer.bundleSize);
            b.stock.put(offer.item, offer.bundleSize, cfg);
            b.capitalEmeralds -= wholesale;
            b.lastPlayerTradeTick = nowTick;
            if (b.supplier == null || b.supplier.npcId == null) {
                BusinessData.SupplierRecord record = new BusinessData.SupplierRecord();
                record.npcId = null; // fornitore player
                record.itemId = offer.itemId();
                record.wholesaleBundleEmeralds = wholesale;
                record.lastDeliveryDay = day;
                b.supplier = record;
            }
            ItemStack payment = new ItemStack(Items.EMERALD, wholesale);
            if (!player.getInventory().add(payment)) player.drop(payment, false);
            return b.brandName + ": comprati " + offer.bundleSize + "x "
                    + offer.item.getDescription().getString() + " per " + wholesale
                    + " smeraldi. Torna quando vuoi!";
        }

        return priceList(b);
    }

    /** Listino leggibile: merci vendibili, pacco, prezzo, scorte in pacchi. */
    public static String priceList(BusinessData b) {
        StringBuilder sb = new StringBuilder();
        sb.append(b.brandName).append(b.stage == BusinessData.Stage.SHOP ? " (negozio)" : " (bancarella)")
                .append(" - ");
        boolean first = true;
        for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
            if (!offer.sellable) continue;
            if (!first) sb.append("; ");
            first = false;
            sb.append(offer.bundleSize).append("x ").append(offer.item.getDescription().getString())
                    .append(" = ").append(retailBundlePrice(b, offer)).append(" smeraldi (")
                    .append(b.stock.count(offer.item) / offer.bundleSize).append(" pacchi)");
        }
        sb.append(". Smeraldi in mano per comprare, merce in mano per vendermi all'ingrosso.");
        return sb.toString();
    }

    // ---------- Giorno economico: prezzi, trasformazione, fallimento ----------

    /**
     * Aggiornamento giornaliero (idempotente per giorno, un solo passo anche
     * dopo una lunga pausa: niente catch-up). Trasforma le materie prime,
     * muove i prezzi con domanda/offerta lenta, aggiorna reputazione e
     * giorni in rosso. Ritorna true se ha fatto qualcosa.
     */
    public static boolean dailyUpdate(BusinessData b, long day, EconomyConfig cfg) {
        if (!cfg.economyEnabled || !b.isOpen() || day <= b.lastPriceUpdateDay) return false;
        processStock(b, cfg);

        int totalDemand = 0;
        boolean anySellableStock = false;
        for (PriceCatalog.Offer offer : PriceCatalog.offersFor(b.sector)) {
            int demand = b.demandToday(offer.itemId());
            totalDemand += demand;
            int stock = b.stock.count(offer.item);
            if (offer.sellable && stock >= offer.bundleSize) anySellableStock = true;
            double next = PriceEngine.dailyPrice(b.currentUnitPrice(offer), offer.baseUnitPrice,
                    stock, offer.idealStock, demand, cfg);
            b.priceByItemId.put(offer.itemId(), next);
        }
        b.demandTodayByItemId.clear();

        if (totalDemand > 0) b.reputation = Math.min(100, b.reputation + 1);
        else if (!anySellableStock) b.reputation = Math.max(-100, b.reputation - 2);

        if (b.capitalEmeralds <= 0 && b.stock.isEmpty()) b.daysInRed++;
        else b.daysInRed = 0;

        b.lastPriceUpdateDay = day;
        return true;
    }

    /**
     * Trasformazione in magazzino con input veri, tetto giornaliero:
     * panetteria 3 grano -> 1 pane; materiali 1 tronco -> 4 assi;
     * ferramenta 1 ferro grezzo + 1 carbone -> 1 lingotto.
     */
    public static int processStock(BusinessData b, EconomyConfig cfg) {
        if (!b.isOpen()) return 0;
        int done = 0;
        while (done < cfg.processingPerDay) {
            boolean converted = switch (b.sector) {
                case BAKERY -> convert(b, cfg, Items.WHEAT, 3, Items.BREAD, 1);
                case BUILDING -> convert(b, cfg, Items.OAK_LOG, 1, Items.OAK_PLANKS, 4);
                case HARDWARE -> convertTwo(b, cfg, Items.RAW_IRON, 1, Items.COAL, 1, Items.IRON_INGOT, 1);
                default -> false;
            };
            if (!converted) break;
            done++;
        }
        return done;
    }

    private static boolean convert(BusinessData b, EconomyConfig cfg,
                                   Item input, int inputAmount, Item output, int outputAmount) {
        if (b.stock.count(input) < inputAmount) return false;
        if (!b.stock.canPut(output, outputAmount, cfg)) return false;
        if (!b.stock.take(input, inputAmount)) return false;
        return b.stock.put(output, outputAmount, cfg);
    }

    private static boolean convertTwo(BusinessData b, EconomyConfig cfg,
                                      Item inputA, int amountA, Item inputB, int amountB,
                                      Item output, int outputAmount) {
        if (b.stock.count(inputA) < amountA || b.stock.count(inputB) < amountB) return false;
        if (!b.stock.canPut(output, outputAmount, cfg)) return false;
        if (!b.stock.take(inputA, amountA)) return false;
        if (!b.stock.take(inputB, amountB)) {
            b.stock.put(inputA, amountA, cfg); // ripristina: niente sparisce
            return false;
        }
        return b.stock.put(output, outputAmount, cfg);
    }

    /**
     * Chiusura (fallimento o scelta): la cassa torna al proprietario fino al
     * tetto del portafoglio (il resto resta registrato nell'impresa chiusa,
     * non duplicato), i dipendenti vengono liberati, le merci restano in
     * magazzino finche' il chiamante le rimette nel mondo (dropStockAt).
     * Ritorna gli id degli ex dipendenti.
     */
    public static List<UUID> closeBusiness(BusinessData b, NpcEconomyData ownerData, EconomyConfig cfg) {
        List<UUID> exEmployees = new ArrayList<>();
        if (!b.isOpen()) return exEmployees;
        b.stage = BusinessData.Stage.CLOSED;
        for (BusinessData.EmployeeRecord e : b.employees) exEmployees.add(e.npcId);
        b.employees.clear();
        if (ownerData != null) {
            int room = Math.max(0, cfg.maxWalletEmeralds - ownerData.walletEmeralds);
            int refund = Math.min(b.capitalEmeralds, room);
            if (refund > 0 && ownerData.earn(refund, cfg)) {
                b.capitalEmeralds -= refund;
            }
            if (b.id.equals(ownerData.ownedBusinessId)) ownerData.ownedBusinessId = null;
        }
        return exEmployees;
    }

    // ---------- Ricerche su lista (registro campo) ----------

    public static BusinessData byId(List<BusinessData> businesses, UUID id) {
        if (businesses == null || id == null) return null;
        for (BusinessData b : businesses) {
            if (id.equals(b.id)) return b;
        }
        return null;
    }

    public static BusinessData byOwner(List<BusinessData> businesses, UUID ownerId) {
        if (businesses == null || ownerId == null) return null;
        for (BusinessData b : businesses) {
            if (b.isOpen() && ownerId.equals(b.ownerId)) return b;
        }
        return null;
    }

    /** Imprese aperte con sede in questo campo (centro campo esatto). */
    public static int countOpenInCamp(List<BusinessData> businesses, BlockPos campCenter) {
        if (businesses == null || campCenter == null) return 0;
        int count = 0;
        for (BusinessData b : businesses) {
            if (b.isOpen() && campCenter.equals(b.campCenter)) count++;
        }
        return count;
    }

    /** Negozio aperto piu' vicino che vende questa merce, entro maxDistSqr. */
    public static BusinessData nearestOpenSelling(List<BusinessData> businesses, BlockPos from,
                                                  Item item, double maxDistSqr) {
        if (businesses == null || from == null || item == null) return null;
        BusinessData best = null;
        double bestDist = maxDistSqr;
        for (BusinessData b : businesses) {
            if (!b.isOpen() || b.shopPos == null) continue;
            PriceCatalog.Offer offer = PriceCatalog.offerFor(b.sector, item);
            if (offer == null || !offer.sellable) continue;
            if (b.stock.count(item) < offer.bundleSize) continue;
            double d = b.shopPos.distSqr(from);
            if (d <= bestDist) {
                bestDist = d;
                best = b;
            }
        }
        return best;
    }
}
