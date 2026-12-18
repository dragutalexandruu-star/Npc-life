package it.alex.npclife.economy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    public SupplierRecord supplier;         // null finche' non c'e' un fornitore locale
    /** Prezzo unitario corrente per id item; assente = prezzo base da catalogo. */
    public final Map<String, Double> priceByItemId = new HashMap<>();
    /** Domanda (pacchi richiesti/venduti) di oggi, azzerata a ogni dailyUpdate. */
    public final Map<String, Integer> demandTodayByItemId = new HashMap<>();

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
        Double p = priceByItemId.get(offer.itemId());
        return p != null && p > 0 ? p : offer.baseUnitPrice;
    }

    public int demandToday(String itemId) {
        return demandTodayByItemId.getOrDefault(itemId, 0);
    }

    public void addDemand(String itemId, int bundles) {
        demandTodayByItemId.merge(itemId, Math.max(0, bundles), Integer::sum);
    }

    // ---------- NBT: tollerante, mondi v1 senza imprese caricano coi default ----------

    public CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", id);
        tag.putString("Brand", brandName == null ? "" : brandName);
        tag.putString("Sector", sector.name());
        tag.putString("Stage", stage.name());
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
        tag.putInt("SalesTotal", salesTotal);
        tag.put("Stock", stock.save(registries));

        ListTag prices = new ListTag();
        for (Map.Entry<String, Double> e : priceByItemId.entrySet()) {
            CompoundTag p = new CompoundTag();
            p.putString("Item", e.getKey());
            p.putDouble("Price", e.getValue());
            p.putInt("Demand", demandToday(e.getKey()));
            prices.add(p);
        }
        tag.put("Prices", prices);

        ListTag staff = new ListTag();
        for (EmployeeRecord e : employees) {
            if (e.npcId == null) continue;
            CompoundTag t = new CompoundTag();
            t.putUUID("Id", e.npcId);
            t.putString("Role", e.role.name());
            t.putInt("Salary", e.dailySalary);
            t.putLong("HiredDay", e.hiredDay);
            t.putLong("LastPaidDay", e.lastPaidDay);
            t.putInt("UnpaidDays", e.unpaidDays);
            t.putInt("Satisfaction", e.satisfaction);
            staff.add(t);
        }
        tag.put("Employees", staff);

        if (supplier != null) {
            CompoundTag s = new CompoundTag();
            if (supplier.npcId != null) s.putUUID("Npc", supplier.npcId);
            s.putString("Item", supplier.itemId == null ? "" : supplier.itemId);
            s.putInt("Wholesale", supplier.wholesaleBundleEmeralds);
            s.putLong("LastDeliveryDay", supplier.lastDeliveryDay);
            tag.put("Supplier", s);
        }
        return tag;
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
        b.generation = Math.max(1, tag.getInt("Generation"));
        b.daysInRed = Math.max(0, tag.getInt("DaysInRed"));
        b.foundedDay = tag.contains("FoundedDay") ? tag.getLong("FoundedDay") : -1;
        b.lastPriceUpdateDay = tag.contains("LastPriceDay") ? tag.getLong("LastPriceDay") : -1;
        b.salesTotal = Math.max(0, tag.getInt("SalesTotal"));
        b.stock.load(tag.getList("Stock", Tag.TAG_COMPOUND), registries);

        ListTag prices = tag.getList("Prices", Tag.TAG_COMPOUND);
        for (int i = 0; i < prices.size(); i++) {
            CompoundTag p = prices.getCompound(i);
            String itemId = p.getString("Item");
            double price = p.getDouble("Price");
            if (!itemId.isEmpty() && price > 0 && !Double.isNaN(price)) {
                b.priceByItemId.put(itemId, price);
                int demand = p.getInt("Demand");
                if (demand > 0) b.demandTodayByItemId.put(itemId, demand);
            }
        }

        ListTag staff = tag.getList("Employees", Tag.TAG_COMPOUND);
        for (int i = 0; i < staff.size(); i++) {
            CompoundTag t = staff.getCompound(i);
            if (!t.hasUUID("Id")) continue;
            EmployeeRecord e = new EmployeeRecord();
            e.npcId = t.getUUID("Id");
            e.role = enumOr(Role.class, t.getString("Role"), Role.CLERK);
            e.dailySalary = clamp(t.getInt("Salary"), 0, 1000);
            e.hiredDay = t.getLong("HiredDay");
            e.lastPaidDay = t.contains("LastPaidDay") ? t.getLong("LastPaidDay") : e.hiredDay;
            e.unpaidDays = Math.max(0, t.getInt("UnpaidDays"));
            e.satisfaction = clamp(t.getInt("Satisfaction"), -100, 100);
            if (!b.isEmployee(e.npcId)) b.employees.add(e); // niente doppioni
        }

        if (tag.contains("Supplier", Tag.TAG_COMPOUND)) {
            CompoundTag s = tag.getCompound("Supplier");
            SupplierRecord supplier = new SupplierRecord();
            if (s.hasUUID("Npc")) supplier.npcId = s.getUUID("Npc");
            supplier.itemId = s.getString("Item");
            supplier.wholesaleBundleEmeralds = Math.max(0, s.getInt("Wholesale"));
            supplier.lastDeliveryDay = s.contains("LastDeliveryDay") ? s.getLong("LastDeliveryDay") : -1;
            b.supplier = supplier;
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
