package it.alex.npclife.economy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Dati di un'impresa NPC v2 base (design_economia.md §9), adattata da
 * staging_economia e resa persistente: serializzazione NBT completa per il
 * registro campo (CampRegistry, hook in integrazione_economia.patch.md).
 *
 * Deviazione dichiarata dallo staging: niente shopCampIds (i campi v1 non
 * hanno un id); la sede e' identificata dal centro campo (BlockPos, come in
 * CampRegistry.Camp) e la bancarella/negozio dalla sua posizione fisica.
 * Filiali/catena restano v3.
 *
 * Denaro: capitalEmeralds e' la cassa impresa in smeraldi interi. Ogni
 * movimento e' un trasferimento da/verso un portafoglio NPC o gli
 * smeraldi-item del player (1:1, vedi EconomyService): mai generato.
 * Merci: stock (ShopInventory) con item veri.
 */
public final class BusinessData {
    public enum Stage { STALL, SHOP, CHAIN, CLOSED }
    public enum Sector { BAKERY, HARDWARE, INN, ARMORY, ALCHEMY, CARTOGRAPHY, BUILDING, REDSTONE, GENERAL }
    public enum Role { CLERK, HELPER, ARTISAN }

    /** Contratto di un dipendente (design §5). */
    public static final class EmployeeRecord {
        public UUID npcId;
        public Role role = Role.CLERK;
        public int dailySalary;
        public long hiredDay;
        public long lastPaidDay = -1;
        public int unpaidDays;
        public int satisfaction; // -100..100
        /**
         * Salario maturato ma non ancora versato (portafoglio pieno o
         * pagamento parziale): resta dovuto e viene pagato appena c'e'
         * spazio/cassa, invece di perdersi. Persistito, con tetto.
         */
        public int owedEmeralds;

        public EmployeeRecord() {}
        public EmployeeRecord(UUID npcId, Role role, int dailySalary, long hiredDay) {
            this.npcId = npcId;
            this.role = role;
            this.dailySalary = dailySalary;
            this.hiredDay = hiredDay;
            this.lastPaidDay = hiredDay; // il primo salario matura il giorno dopo
        }
    }

    /** Fornitore locale all'ingrosso (design §4): uno per impresa in v2. */
    public static final class SupplierRecord {
        public UUID npcId;          // null se fornitore occasionale/player
        public String itemId = "";  // id registro, es. "minecraft:wheat"
        public int wholesaleBundleEmeralds;
        public long lastDeliveryDay = -1;
    }

    public UUID id = UUID.randomUUID();
    public String brandName = "";           // es. "Panetteria di Marco"
    public Sector sector = Sector.GENERAL;
    public Stage stage = Stage.STALL;
    public UUID founderId;
    public UUID ownerId;
    public BlockPos campCenter;             // identita' del campo sede
    public BlockPos shopPos;                // bancarella/negozio fisico (cassa marcatore)
    public int capitalEmeralds;             // cassa impresa (smeraldi veri)
    public int reputation;                  // -100..100
    public int generation = 1;              // dinastia (v3): 1a, 2a generazione...
    public int daysInRed;                   // giorni consecutivi senza cassa/scorte
    public long foundedDay = -1;
    public long lastPriceUpdateDay = -1;
    public long lastPlayerTradeTick = -100000;
    public int salesTotal;
    public final ShopInventory stock = new ShopInventory();
    public final List<EmployeeRecord> employees = new ArrayList<>();
    /** Ultimo fornitore (compatibilita'/display); la verita' e' la mappa sotto. */
    public SupplierRecord supplier;         // null finche' non c'e' un fornitore locale
    /**
     * Fornitori per UUID (NPC produttori e player), persistiti: il limite
     * "una consegna al giorno per fornitore" va controllato qui, non sul
     * solo ultimo fornitore (alternando A-B-A si bypassava il limite).
     */
    public final Map<UUID, SupplierRecord> suppliersByNpcId = new LinkedHashMap<>();
    /** Tetto fornitori ricordati (anti-bloat NBT). */
    public static final int MAX_SUPPLIERS = 64;
    /** Tetto dipendenti caricati da NBT (anti-bloat). */
    public static final int MAX_EMPLOYEES_LOADED = 64;
    /** Prezzo unitario corrente per id item; assente = prezzo base da catalogo. */
    public final Map<String, Double> priceByItemId = new HashMap<>();
    /** Domanda (pacchi richiesti/venduti) di oggi, azzerata a ogni dailyUpdate. */
    public final Map<String, Integer> demandTodayByItemId = new HashMap<>();
    /** Giorno della domanda persistita: pausa lunga != domanda di ieri. */
    public long demandDay = -1;

    public boolean isOpen() { return stage != Stage.CLOSED; }

    /** v2: una sola sede. Le filiali (stage CHAIN) sono v3. */
    public int shopCount() { return isOpen() && shopPos != null ? 1 : 0; }

    public EmployeeRecord employee(UUID npcId) {
        if (npcId == null) return null;
        for (EmployeeRecord e : employees) {
            if (npcId.equals(e.npcId)) return e;
        }
        return null;
    }

    public boolean isEmployee(UUID npcId) { return employee(npcId) != null; }

    public double currentUnitPrice(PriceCatalog.Offer offer) {
        if (offer == null) return 0.01;
        Double p = priceByItemId.get(offer.itemId());
        // Finito e positivo: un Infinity da NBT/config non deve diventare
        // un prezzo pacco overflowato.
        if (p != null && Double.isFinite(p) && p > 0) {
            return Math.min(p, PriceEngine.MAX_UNIT_PRICE);
        }
        double base = offer.baseUnitPrice;
        return Double.isFinite(base) && base > 0 ? base : 0.01;
    }

    /** Record fornitore per UUID, null se mai consegnato. */
    public SupplierRecord supplierFor(UUID npcId) {
        return npcId == null ? null : suppliersByNpcId.get(npcId);
    }

    /**
     * Registra/aggiorna un fornitore nella mappa persistita e come ultimo
     * fornitore. Oltre MAX_SUPPLIERS si scarta il piu' vecchio per ultima
     * consegna (mai quello appena registrato).
     */
    public void recordSupplier(SupplierRecord record) {
        if (record == null) return;
        supplier = record;
        if (record.npcId == null) return;
        suppliersByNpcId.put(record.npcId, record);
        while (suppliersByNpcId.size() > MAX_SUPPLIERS) {
            UUID oldestId = null;
            long oldestDay = Long.MAX_VALUE;
            for (Map.Entry<UUID, SupplierRecord> e : suppliersByNpcId.entrySet()) {
                if (e.getKey().equals(record.npcId)) continue;
                long day = e.getValue() == null ? -1 : e.getValue().lastDeliveryDay;
                if (day < oldestDay) { oldestDay = day; oldestId = e.getKey(); }
            }
            if (oldestId == null) break;
            suppliersByNpcId.remove(oldestId);
        }
    }

    public boolean removeSupplier(UUID npcId) {
        if (npcId == null) return false;
        boolean removed = suppliersByNpcId.remove(npcId) != null;
        if (supplier != null && npcId.equals(supplier.npcId)) {
            supplier = null;
            for (SupplierRecord r : suppliersByNpcId.values()) {
                if (supplier == null || r.lastDeliveryDay > supplier.lastDeliveryDay) supplier = r;
            }
            removed = true;
        }
        return removed;
    }

    public int demandToday(String itemId) {
        return demandTodayByItemId.getOrDefault(itemId, 0);
    }

    public void addDemand(String itemId, int bundles, long day) {
        if (demandDay < 0 || day > demandDay + 1) { demandTodayByItemId.clear(); demandDay = day; }
        addDemand(itemId, bundles);
    }

    public void addDemand(String itemId, int bundles) {
        if (itemId == null || itemId.isEmpty() || bundles <= 0) return;
        long next = (long) demandToday(itemId) + bundles;
        // Tetto anti-overflow: la domanda muove solo i prezzi giornalieri.
        demandTodayByItemId.put(itemId, (int) Math.max(0, Math.min(100000, next)));
    }

    /** Riduce la domanda di oggi (es. player rivende: niente pump dei prezzi). */
    public void reduceDemand(String itemId, int bundles) {
        if (itemId == null || bundles <= 0) return;
        int next = demandToday(itemId) - bundles;
        if (next <= 0) demandTodayByItemId.remove(itemId);
        else demandTodayByItemId.put(itemId, next);
    }

    // ---------- NBT: tollerante, mondi v1 senza imprese caricano coi default ----------

    public CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("DataVersion", 1);
        tag.putUUID("Id", id == null ? UUID.randomUUID() : id);
        tag.putString("Brand", brandName == null ? "" : brandName);
        tag.putString("Sector", sector == null ? Sector.GENERAL.name() : sector.name());
        tag.putString("Stage", stage == null ? Stage.STALL.name() : stage.name());
        if (founderId != null) tag.putUUID("Founder", founderId);
        if (ownerId != null) tag.putUUID("Owner", ownerId);
        if (campCenter != null) {
            tag.putInt("CampX", campCenter.getX());
            tag.putInt("CampY", campCenter.getY());
            tag.putInt("CampZ", campCenter.getZ());
        }
        if (shopPos != null) {
            tag.putInt("ShopX", shopPos.getX());
            tag.putInt("ShopY", shopPos.getY());
            tag.putInt("ShopZ", shopPos.getZ());
        }
        tag.putInt("Capital", capitalEmeralds);
        tag.putInt("Reputation", reputation);
        tag.putInt("Generation", generation);
        tag.putInt("DaysInRed", daysInRed);
        tag.putLong("FoundedDay", foundedDay);
        tag.putLong("LastPriceDay", lastPriceUpdateDay);
        // Persistito: senza, ricaricare il mondo azzerava il cooldown
        // anti-spam dello scambio col player.
        tag.putLong("LastPlayerTradeTick", lastPlayerTradeTick);
        tag.putInt("SalesTotal", salesTotal);
        tag.putLong("DemandDay", demandDay);
        tag.put("Stock", stock.save(registries));

        // Unione delle chiavi prezzo+domanda: la domanda di una merce senza
        // prezzo salvato (mai aggiornata dal dailyUpdate) non deve perdersi
        // al salvataggio. Prezzo assente/invalido = chiave Price omessa.
        ListTag prices = new ListTag();
        Set<String> pricedItems = new LinkedHashSet<>();
        pricedItems.addAll(priceByItemId.keySet());
        pricedItems.addAll(demandTodayByItemId.keySet());
        for (String itemId : pricedItems) {
            if (itemId == null || itemId.isEmpty()) continue;
            CompoundTag p = new CompoundTag();
            p.putString("Item", itemId);
            Double price = priceByItemId.get(itemId);
            if (price != null && Double.isFinite(price) && price > 0) {
                p.putDouble("Price", Math.min(price, PriceEngine.MAX_UNIT_PRICE));
            }
            p.putInt("Demand", Math.max(0, Math.min(100000, demandToday(itemId))));
            prices.add(p);
        }
        tag.put("Prices", prices);

        ListTag staff = new ListTag();
        for (EmployeeRecord e : employees) {
            if (e.npcId == null) continue;
            CompoundTag t = new CompoundTag();
            t.putUUID("Id", e.npcId);
            t.putString("Role", e.role == null ? Role.CLERK.name() : e.role.name());
            t.putInt("Salary", e.dailySalary);
            t.putLong("HiredDay", e.hiredDay);
            t.putLong("LastPaidDay", e.lastPaidDay);
            t.putInt("UnpaidDays", e.unpaidDays);
            t.putInt("Satisfaction", e.satisfaction);
            t.putInt("Owed", Math.max(0, e.owedEmeralds));
            staff.add(t);
        }
        tag.put("Employees", staff);

        if (supplier != null) {
            tag.put("Supplier", saveSupplier(supplier));
        }
        // Mappa fornitori per UUID (la verita' per il limite giornaliero).
        ListTag suppliers = new ListTag();
        for (SupplierRecord record : suppliersByNpcId.values()) {
            if (record == null || record.npcId == null) continue;
            suppliers.add(saveSupplier(record));
            if (suppliers.size() >= MAX_SUPPLIERS) break;
        }
        tag.put("Suppliers", suppliers);
        return tag;
    }

    private static CompoundTag saveSupplier(SupplierRecord record) {
        CompoundTag s = new CompoundTag();
        if (record.npcId != null) s.putUUID("Npc", record.npcId);
        s.putString("Item", record.itemId == null ? "" : record.itemId);
        s.putInt("Wholesale", Math.max(0, record.wholesaleBundleEmeralds));
        s.putLong("LastDeliveryDay", record.lastDeliveryDay);
        return s;
    }

    private static SupplierRecord loadSupplier(CompoundTag s) {
        SupplierRecord record = new SupplierRecord();
        if (s.hasUUID("Npc")) record.npcId = s.getUUID("Npc");
        record.itemId = s.getString("Item");
        record.wholesaleBundleEmeralds = clamp(s.getInt("Wholesale"), 0, PriceEngine.MAX_BUNDLE_EMERALDS);
        record.lastDeliveryDay = s.contains("LastDeliveryDay") ? s.getLong("LastDeliveryDay") : -1;
        return record;
    }

    public static BusinessData load(CompoundTag tag, HolderLookup.Provider registries) {
        BusinessData b = new BusinessData();
        if (tag.hasUUID("Id")) b.id = tag.getUUID("Id");
        b.brandName = tag.getString("Brand");
        b.sector = enumOr(Sector.class, tag.getString("Sector"), Sector.GENERAL);
        b.stage = enumOr(Stage.class, tag.getString("Stage"), Stage.STALL);
        if (tag.hasUUID("Founder")) b.founderId = tag.getUUID("Founder");
        if (tag.hasUUID("Owner")) b.ownerId = tag.getUUID("Owner");
        if (tag.contains("CampX")) {
            b.campCenter = new BlockPos(tag.getInt("CampX"), tag.getInt("CampY"), tag.getInt("CampZ"));
        }
        if (tag.contains("ShopX")) {
            b.shopPos = new BlockPos(tag.getInt("ShopX"), tag.getInt("ShopY"), tag.getInt("ShopZ"));
        }
        // Clamp difensivi: un NBT corrotto/manomesso non crea denaro.
        b.capitalEmeralds = clamp(tag.getInt("Capital"), 0, 100000);
        b.reputation = clamp(tag.getInt("Reputation"), -100, 100);
        b.generation = clamp(tag.getInt("Generation"), 1, 1000);
        b.daysInRed = clamp(tag.getInt("DaysInRed"), 0, 100000);
        b.foundedDay = tag.contains("FoundedDay") ? tag.getLong("FoundedDay") : -1;
        b.lastPriceUpdateDay = tag.contains("LastPriceDay") ? tag.getLong("LastPriceDay") : -1;
        b.lastPlayerTradeTick = tag.contains("LastPlayerTradeTick")
                ? tag.getLong("LastPlayerTradeTick") : -100000;
        b.salesTotal = clamp(tag.getInt("SalesTotal"), 0, 100000000);
        b.demandDay = tag.contains("DemandDay") ? tag.getLong("DemandDay") : -1;
        b.stock.load(tag.getList("Stock", Tag.TAG_COMPOUND), registries);

        ListTag prices = tag.getList("Prices", Tag.TAG_COMPOUND);
        for (int i = 0; i < prices.size(); i++) {
            CompoundTag p = prices.getCompound(i);
            String itemId = p.getString("Item");
            if (itemId.isEmpty()) continue;
            // Prezzo e domanda indipendenti: la domanda si carica anche
            // senza prezzo valido; prezzo solo se finito, con tetto.
            // Duplicati: vince la prima entry (niente somma domanda).
            if (p.contains("Price") && !b.priceByItemId.containsKey(itemId)) {
                double price = p.getDouble("Price");
                if (Double.isFinite(price) && price > 0) {
                    b.priceByItemId.put(itemId, Math.min(price, PriceEngine.MAX_UNIT_PRICE));
                }
            }
            int demand = clamp(p.getInt("Demand"), 0, 100000);
            if (demand > 0 && !b.demandTodayByItemId.containsKey(itemId)) {
                b.demandTodayByItemId.put(itemId, demand);
            }
        }

        ListTag staff = tag.getList("Employees", Tag.TAG_COMPOUND);
        for (int i = 0; i < staff.size() && b.employees.size() < MAX_EMPLOYEES_LOADED; i++) {
            CompoundTag t = staff.getCompound(i);
            if (!t.hasUUID("Id")) continue;
            EmployeeRecord e = new EmployeeRecord();
            e.npcId = t.getUUID("Id");
            e.role = enumOr(Role.class, t.getString("Role"), Role.CLERK);
            e.dailySalary = clamp(t.getInt("Salary"), 0, 1000);
            e.hiredDay = t.getLong("HiredDay");
            e.lastPaidDay = t.contains("LastPaidDay") ? t.getLong("LastPaidDay") : e.hiredDay;
            e.unpaidDays = clamp(t.getInt("UnpaidDays"), 0, 100000);
            e.satisfaction = clamp(t.getInt("Satisfaction"), -100, 100);
            e.owedEmeralds = clamp(t.getInt("Owed"), 0, 100000);
            if (!b.isEmployee(e.npcId)) b.employees.add(e); // niente doppioni
        }

        // Fornitori per UUID; il vecchio singolo Supplier (mondi precedenti)
        // migra nella mappa se ha un UUID. Duplicati: vince il primo.
        ListTag suppliers = tag.getList("Suppliers", Tag.TAG_COMPOUND);
        for (int i = 0; i < suppliers.size() && b.suppliersByNpcId.size() < MAX_SUPPLIERS; i++) {
            SupplierRecord record = loadSupplier(suppliers.getCompound(i));
            if (record.npcId != null) b.suppliersByNpcId.putIfAbsent(record.npcId, record);
        }
        if (tag.contains("Supplier", Tag.TAG_COMPOUND)) {
            SupplierRecord last = loadSupplier(tag.getCompound("Supplier"));
            if (last.npcId != null) b.suppliersByNpcId.putIfAbsent(last.npcId, last);
            // Stessa istanza della mappa: niente doppia verita' fornitore.
            b.supplier = last.npcId == null ? last : b.suppliersByNpcId.get(last.npcId);
        } else if (!b.suppliersByNpcId.isEmpty()) {
            // Ultimo fornitore derivato: consegna piu' recente in mappa.
            for (SupplierRecord record : b.suppliersByNpcId.values()) {
                if (b.supplier == null || record.lastDeliveryDay > b.supplier.lastDeliveryDay) {
                    b.supplier = record;
                }
            }
        }
        return b;
    }

    private static <E extends Enum<E>> E enumOr(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return fallback;
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
