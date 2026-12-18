package it.alex.npclife.trade;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Specializzazione territoriale dei campi/citta' NPC: cosa un territorio
 * produce in abbondanza (surplus esportabile, prezzo locale basso) e cosa
 * gli manca e desidera importare (prezzo locale alto).
 *
 * Logica PURA: nessuna dipendenza da Minecraft. Le merci sono id registro
 * vanilla come stringhe ("minecraft:spruce_log"); chi integra (in futuro
 * CampManager/EconomyService) le converte in Item con
 * PriceCatalog.itemById. Cosi' questo package compila e si testa headless
 * con il solo JDK.
 *
 * Le liste sono ordinate: la prima merce e' la piu' abbondante (o la piu'
 * desiderata) e riceve il fattore di scarsita' piu' estremo, le successive
 * fattori via via piu' morbidi (vedi {@link #scarcityFactor}).
 */
public final class BiomeSpecialty {
    private BiomeSpecialty() {}

    /** Territori commerciali riconosciuti. UNKNOWN = neutro, nessuna specialita'. */
    public enum Territory {
        TAIGA, PLAINS, DESERT, MOUNTAIN, COAST, SWAMP, SNOW, FOREST,
        JUNGLE, SAVANNA, BADLANDS, UNKNOWN
    }

    /**
     * Profilo di un territorio.
     *
     * @param territory     territorio
     * @param displayNameIt nome leggibile in italiano (per UI/dialoghi futuri)
     * @param abundant      merci locali abbondanti (surplus), in ordine di abbondanza
     * @param desired       merci scarse/desiderate (deficit), in ordine di desiderio
     */
    public record Profile(Territory territory, String displayNameIt,
                          List<String> abundant, List<String> desired) {
        public Profile {
            territory = territory == null ? Territory.UNKNOWN : territory;
            displayNameIt = displayNameIt == null || displayNameIt.isBlank()
                    ? "Territorio sconosciuto" : displayNameIt;
            abundant = abundant == null ? List.of() : List.copyOf(abundant);
            desired = desired == null ? List.of() : List.copyOf(desired);
        }
    }

    // Fattori di scarsita' per rango nella lista (indice 0 = estremo).
    // Abbondante < 1 (prezzo locale scontato), desiderata > 1 (premio).
    // Valori volutamente moderati: il differenziale taiga<->plains deve
    // rendere il viaggio conveniente senza prezzi assurdi (cap in TradePricing).
    private static final double[] ABUNDANT_FACTORS = {0.60, 0.70, 0.80, 0.88};
    private static final double[] DESIRED_FACTORS = {1.70, 1.55, 1.42, 1.30};

    private static final Map<Territory, Profile> PROFILES = buildProfiles();

    private static Map<Territory, Profile> buildProfiles() {
        Map<Territory, Profile> m = new LinkedHashMap<>();
        // Taiga: legno di abete, bacche dolci, pelli (lupi/volpi/conigli).
        // Gli mancano cereali/ortaggi da pianura, pesce e sabbia.
        add(m, Territory.TAIGA, "Taiga",
                List.of("minecraft:spruce_log", "minecraft:sweet_berries", "minecraft:leather"),
                List.of("minecraft:wheat", "minecraft:potato", "minecraft:cod", "minecraft:sand"));
        // Pianura: grano, patate, carote. Le mancano legno di abete, ferro, pesce, sabbia.
        add(m, Territory.PLAINS, "Pianura",
                List.of("minecraft:wheat", "minecraft:potato", "minecraft:carrot"),
                List.of("minecraft:spruce_log", "minecraft:raw_iron", "minecraft:cod", "minecraft:sand"));
        // Deserto: sabbia, cactus, arenaria. Gli mancano legno, cibo, ghiaccio.
        add(m, Territory.DESERT, "Deserto",
                List.of("minecraft:sand", "minecraft:cactus", "minecraft:sandstone"),
                List.of("minecraft:oak_log", "minecraft:wheat", "minecraft:ice", "minecraft:cod"));
        // Montagna: pietrisco, ferro grezzo, carbone, pietra. Le manca il cibo.
        add(m, Territory.MOUNTAIN, "Montagna",
                List.of("minecraft:cobblestone", "minecraft:raw_iron", "minecraft:coal", "minecraft:stone"),
                List.of("minecraft:wheat", "minecraft:bread", "minecraft:cod", "minecraft:sweet_berries"));
        // Costa/fiume/oceano: merluzzo, salmone, alghe. Le mancano grano, legno, ferro.
        add(m, Territory.COAST, "Costa",
                List.of("minecraft:cod", "minecraft:salmon", "minecraft:kelp"),
                List.of("minecraft:wheat", "minecraft:spruce_log", "minecraft:raw_iron", "minecraft:sweet_berries"));
        // Palude: funghi, argilla, ninfee. Le mancano grano, legno d'abete, sabbia, ferro.
        add(m, Territory.SWAMP, "Palude",
                List.of("minecraft:brown_mushroom", "minecraft:clay_ball", "minecraft:red_mushroom", "minecraft:lily_pad"),
                List.of("minecraft:wheat", "minecraft:spruce_log", "minecraft:sand", "minecraft:raw_iron"));
        // Neve: ghiaccio, ghiaccio compatto, palle di neve. Le mancano cibo e carbone.
        add(m, Territory.SNOW, "Neve",
                List.of("minecraft:ice", "minecraft:packed_ice", "minecraft:snowball"),
                List.of("minecraft:wheat", "minecraft:coal", "minecraft:cod", "minecraft:bread"));
        // Foresta: legno di quercia/betulla, mele. Le mancano ferro, sabbia, pesce.
        add(m, Territory.FOREST, "Foresta",
                List.of("minecraft:oak_log", "minecraft:apple", "minecraft:birch_log"),
                List.of("minecraft:raw_iron", "minecraft:sand", "minecraft:cod", "minecraft:wheat"));
        // Extra oltre i territori richiesti, stessa logica.
        add(m, Territory.JUNGLE, "Giungla",
                List.of("minecraft:jungle_log", "minecraft:cocoa_beans", "minecraft:melon_slice"),
                List.of("minecraft:raw_iron", "minecraft:wheat", "minecraft:ice"));
        add(m, Territory.SAVANNA, "Savana",
                List.of("minecraft:acacia_log", "minecraft:terracotta", "minecraft:coarse_dirt"),
                List.of("minecraft:spruce_log", "minecraft:cod", "minecraft:ice"));
        add(m, Territory.BADLANDS, "Calanchi",
                List.of("minecraft:red_sand", "minecraft:terracotta", "minecraft:raw_gold", "minecraft:cactus"),
                List.of("minecraft:oak_log", "minecraft:wheat", "minecraft:cod"));
        add(m, Territory.UNKNOWN, "Territorio sconosciuto", List.of(), List.of());
        return Map.copyOf(m);
    }

    private static void add(Map<Territory, Profile> m, Territory t, String name,
                            List<String> abundant, List<String> desired) {
        m.put(t, new Profile(t, name, abundant, desired));
    }

    /** Profilo del territorio; null -> UNKNOWN (mai null in uscita). */
    public static Profile profileFor(Territory territory) {
        if (territory == null) return PROFILES.get(Territory.UNKNOWN);
        return PROFILES.getOrDefault(territory, PROFILES.get(Territory.UNKNOWN));
    }

    /**
     * Territorio da id bioma vanilla, es. "minecraft:taiga",
     * "minecraft:snowy_plains", "minecraft:windswept_hills". Accetta anche
     * l'id senza namespace ("taiga") e maiuscole/spazi. Id sconosciuto o
     * null -> UNKNOWN (neutro: nessun bonus/malus, mai un crash).
     *
     * Nota: le varianti innevate (snowy_taiga ecc.) vanno in SNOW, non in
     * TAIGA: per il commercio conta la merce dominante (ghiaccio/neve).
     */
    public static Territory territoryForBiomeId(String biomeId) {
        if (biomeId == null) return Territory.UNKNOWN;
        String id = biomeId.trim().toLowerCase(Locale.ROOT);
        int colon = id.lastIndexOf(':');
        if (colon >= 0) id = id.substring(colon + 1);
        if (id.isEmpty()) return Territory.UNKNOWN;
        return switch (id) {
            case "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga" -> Territory.TAIGA;
            case "plains", "sunflower_plains", "meadow" -> Territory.PLAINS;
            case "desert" -> Territory.DESERT;
            case "windswept_hills", "windswept_gravelly_hills", "windswept_forest",
                 "stony_peaks", "jagged_peaks", "frozen_peaks", "grove",
                 "snowy_slopes" -> Territory.MOUNTAIN;
            case "beach", "stony_shore", "river", "ocean", "deep_ocean", "cold_ocean",
                 "deep_cold_ocean", "lukewarm_ocean", "deep_lukewarm_ocean",
                 "warm_ocean", "frozen_ocean", "deep_frozen_ocean",
                 "frozen_river" -> Territory.COAST;
            case "swamp", "mangrove_swamp" -> Territory.SWAMP;
            case "snowy_plains", "snowy_taiga", "snowy_beach", "ice_spikes" -> Territory.SNOW;
            case "forest", "flower_forest", "birch_forest", "old_growth_birch_forest",
                 "dark_forest", "cherry_grove", "pale_garden" -> Territory.FOREST;
            case "jungle", "sparse_jungle", "bamboo_jungle" -> Territory.JUNGLE;
            case "savanna", "savanna_plateau", "windswept_savanna" -> Territory.SAVANNA;
            case "badlands", "eroded_badlands", "wooded_badlands" -> Territory.BADLANDS;
            default -> Territory.UNKNOWN;
        };
    }

    /** Profilo direttamente da id bioma vanilla. */
    public static Profile profileForBiomeId(String biomeId) {
        return profileFor(territoryForBiomeId(biomeId));
    }

    /** Normalizza un id merce: minuscolo, namespace minecraft se assente; null se vuoto. */
    public static String normalizeItemId(String itemId) {
        if (itemId == null) return null;
        // Fast-path: id interni gia' normalizzati (minuscoli, con namespace).
        if (!itemId.isEmpty() && itemId.indexOf(':') > 0) {
            boolean normalized = true;
            for (int i = 0; i < itemId.length(); i++) {
                char ch = itemId.charAt(i);
                if (ch <= ' ' || (ch >= 'A' && ch <= 'Z')) { normalized = false; break; }
            }
            if (normalized) return itemId;
        }
        String id = itemId.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) return null;
        return id.indexOf(':') >= 0 ? id : "minecraft:" + id;
    }

    public static boolean isAbundant(Profile profile, String itemId) {
        String id = normalizeItemId(itemId);
        return profile != null && id != null && profile.abundant().contains(id);
    }

    public static boolean isDesired(Profile profile, String itemId) {
        String id = normalizeItemId(itemId);
        return profile != null && id != null && profile.desired().contains(id);
    }

    /**
     * Fattore di scarsita' locale di una merce in un territorio:
     * abbondante 0.60..0.88, neutra 1.0, desiderata 1.30..1.70
     * (per rango nella lista). Profilo/merce nulli o sconosciuti -> 1.0.
     * Se una merce fosse in entrambe le liste (non succede nei profili
     * attuali) vince "abbondante": la produzione locale batte il desiderio.
     */
    public static double scarcityFactor(Profile profile, String itemId) {
        String id = normalizeItemId(itemId);
        if (profile == null || id == null) return 1.0;
        int a = profile.abundant().indexOf(id);
        if (a >= 0) return ABUNDANT_FACTORS[Math.min(a, ABUNDANT_FACTORS.length - 1)];
        int d = profile.desired().indexOf(id);
        if (d >= 0) return DESIRED_FACTORS[Math.min(d, DESIRED_FACTORS.length - 1)];
        return 1.0;
    }

    /** Tutti i profili (mappa immutabile, chiave = territorio). */
    public static Map<Territory, Profile> allProfiles() {
        return PROFILES;
    }
}
