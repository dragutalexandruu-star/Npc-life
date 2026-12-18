package it.alex.npclife.economy;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Catalogo prezzi base v2 (design_economia.md §2): poche merci vere, quelle
 * che gli NPC v1 sanno davvero produrre/raccogliere (pane, assi, tronchi,
 * pietra, ferro, carbone) o che il player puo' fornire all'ingrosso.
 * Settori senza merci producibili in v2 (alchimia, redstone) ricadono su
 * GENERAL: niente scaffali di merci inventate; si allargano in v3.
 *
 * Prezzi: unitario frazionario interno, vendita a pacchi in smeraldi interi
 * (es. pane 0.5 x4 = 2 smeraldi; assi 0.125 x16 = 2). Le merci "input"
 * (grano, tronchi, ferro grezzo) si comprano all'ingrosso e vengono
 * trasformate in magazzino da EconomyService.processStock (3 grano -> 1
 * pane, 1 tronco -> 4 assi, ferro grezzo + carbone -> lingotto), come il
 * crafting NPC v1: merci vere che si trasformano, niente dal nulla.
 */
public final class PriceCatalog {
    private PriceCatalog() {}

    public static final class Offer {
        public final Item item;
        public final double baseUnitPrice;
        public final int bundleSize;
        public final int idealStock;
        /** true: vendibile ai clienti. false: solo materia prima da fornitore. */
        public final boolean sellable;

        Offer(Item item, double baseUnitPrice, int bundleSize, int idealStock, boolean sellable) {
            this.item = item;
            this.baseUnitPrice = baseUnitPrice;
            this.bundleSize = bundleSize;
            this.idealStock = idealStock;
            this.sellable = sellable;
        }

        private String cachedItemId = null;

        public String itemId() {
            // Cache pigra: niente lookup registro + toString a ogni chiamata.
            if (cachedItemId == null) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
                cachedItemId = id == null ? "" : id.toString();
            }
            return cachedItemId;
        }
    }

    private static Offer sell(Item item, double unit, int bundle, int ideal) {
        return new Offer(item, unit, bundle, ideal, true);
    }

    private static Offer input(Item item, double unit, int bundle, int ideal) {
        return new Offer(item, unit, bundle, ideal, false);
    }

    private static final List<Offer> BAKERY = List.of(
            sell(Items.BREAD, 0.5, 4, 32),
            sell(Items.BAKED_POTATO, 0.5, 4, 16),
            input(Items.WHEAT, 0.25, 8, 48));

    private static final List<Offer> BUILDING = List.of(
            sell(Items.OAK_PLANKS, 0.125, 16, 128),
            sell(Items.COBBLESTONE, 0.125, 16, 64),
            sell(Items.TORCH, 0.25, 8, 32),
            input(Items.OAK_LOG, 0.5, 4, 32));

    private static final List<Offer> HARDWARE = List.of(
            sell(Items.IRON_INGOT, 1.0, 2, 16),
            sell(Items.COAL, 0.5, 4, 32),
            sell(Items.STONE_PICKAXE, 2.0, 1, 4),
            input(Items.RAW_IRON, 0.5, 4, 16));

    private static final List<Offer> GENERAL = List.of(
            sell(Items.BREAD, 0.5, 4, 16),
            sell(Items.OAK_PLANKS, 0.125, 16, 64),
            sell(Items.IRON_INGOT, 1.0, 2, 8),
            sell(Items.COMPASS, 3.0, 1, 2));

    private static final List<Offer> INN = List.of(
            sell(Items.BREAD, 0.5, 4, 32),
            sell(Items.BAKED_POTATO, 0.5, 4, 16),
            sell(Items.APPLE, 0.5, 4, 16));

    private static final List<Offer> ARMORY = List.of(
            sell(Items.IRON_SWORD, 4.0, 1, 2),
            sell(Items.LEATHER_CHESTPLATE, 4.0, 1, 2),
            input(Items.LEATHER, 0.5, 4, 16),
            input(Items.IRON_INGOT, 1.0, 2, 16));

    private static final List<Offer> CARTOGRAPHY = List.of(
            sell(Items.COMPASS, 3.0, 1, 4),
            sell(Items.MAP, 2.0, 1, 4),
            input(Items.PAPER, 0.25, 8, 32));

    public static List<Offer> offersFor(BusinessData.Sector sector) {
        if (sector == null) return GENERAL;
        return switch (sector) {
            case BAKERY -> BAKERY;
            case BUILDING -> BUILDING;
            case HARDWARE -> HARDWARE;
            case INN -> INN;
            case ARMORY -> ARMORY;
            case CARTOGRAPHY -> CARTOGRAPHY;
            // ALCHEMY/REDSTONE: merci vere in v3; in v2 ricadono su GENERAL.
            case ALCHEMY, REDSTONE, GENERAL -> GENERAL;
        };
    }

    /** Prima merce vendibile del settore: quella che la bancarella espone. */
    public static Offer primaryOffer(BusinessData.Sector sector) {
        for (Offer offer : offersFor(sector)) {
            if (offer.sellable) return offer;
        }
        return GENERAL.get(0);
    }

    /** Offerta del settore per questo item, o null se il negozio non lo tratta. */
    public static Offer offerFor(BusinessData.Sector sector, Item item) {
        if (item == null) return null;
        for (Offer offer : offersFor(sector)) {
            if (offer.item == item) return offer;
        }
        return null;
    }

    /** Settore che nasce dal mestiere v1 del fondatore (design §3). */
    public static BusinessData.Sector sectorForJob(String job) {
        if (job == null) return BusinessData.Sector.GENERAL;
        return switch (job) {
            case "costruttore" -> BusinessData.Sector.BUILDING;
            case "raccoglitore" -> BusinessData.Sector.BAKERY;
            case "mercante" -> BusinessData.Sector.GENERAL;
            case "esploratore" -> BusinessData.Sector.CARTOGRAPHY;
            default -> BusinessData.Sector.GENERAL;
        };
    }

    /** Marchio leggibile dal player (design §3): "Panetteria di Marco". */
    public static String brandName(String ownerName, BusinessData.Sector sector) {
        String kind = switch (sector == null ? BusinessData.Sector.GENERAL : sector) {
            case BAKERY -> "Panetteria";
            case BUILDING -> "Materiali";
            case HARDWARE -> "Ferramenta";
            case INN -> "Locanda";
            case ARMORY -> "Armeria";
            case CARTOGRAPHY -> "Cartografia";
            case ALCHEMY -> "Alchimia";
            case REDSTONE -> "Officina";
            case GENERAL -> "Bancarella";
        };
        // La targhetta NPC e' "Nome \u00b7 mestiere": nel marchio va solo il nome.
        String clean = ownerName == null ? "" : ownerName.split(" \u00b7 ")[0].trim();
        String owner = clean.isBlank() ? "del campo" : "di " + clean;
        return kind + " " + owner;
    }

    /** Item da id registro salvato in NBT; null se sconosciuto (mai AIR). */
    public static Item itemById(String itemId) {
        if (itemId == null || itemId.isEmpty()) return null;
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null) return null;
        Item item = BuiltInRegistries.ITEM.get(id);
        return item == null || item == Items.AIR ? null : item;
    }
}
