package it.alex.npclife.brain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aiuti di serializzazione "NBT-friendly" per il package brain.
 *
 * <p>Contratto: le strutture prodotte da {@code toMap()} contengono
 * SOLO {@code Map<String,Object>}, {@code List<Object>} e valori
 * primitivi inscatolati ({@code Integer}, {@code Long},
 * {@code Double}, {@code Boolean}, {@code String}). Niente oggetti
 * Java arbitrari, niente enum (si salvano come nome stringa, stabile
 * anche se l'ordine dell'enum cambia), niente array. Un futuro
 * adattatore in {@code NpcEntity} puo' tradurre meccanicamente
 * mappa -&gt; {@code CompoundTag} e lista -&gt; {@code ListTag}
 * senza conoscere la semantica, e {@code fromMap()} tollera chiavi
 * assenti, tipi sbagliati e valori fuori scala (NBT di versioni
 * vecchie/future o editato a mano non deve mai crashare).</p>
 *
 * <p>Logica pura, solo JDK.</p>
 */
public final class BrainCodec {
    private BrainCodec() {
    }

    /** Clamp con NaN/infinito trattati come il valore di ripiego. */
    public static double clamp(double value, double lo, double hi, double fallback) {
        if (!Double.isFinite(value)) return fallback;
        return Math.max(lo, Math.min(hi, value));
    }

    public static double clamp01(double value) {
        return clamp(value, 0.0, 1.0, 0.0);
    }

    public static int clampInt(int value, int lo, int hi) {
        return Math.max(lo, Math.min(hi, value));
    }

    /** Stringa sicura per NBT/log: mai null, tagliata a maxLen. */
    public static String sanitize(String value, int maxLen) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    // ---------- Lettura tollerante da mappe primitive ----------

    public static int getInt(Map<String, Object> map, String key, int fallback) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Number n) return n.intValue();
        return fallback;
    }

    public static long getLong(Map<String, Object> map, String key, long fallback) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Number n) return n.longValue();
        return fallback;
    }

    public static double getDouble(Map<String, Object> map, String key, double fallback) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : fallback;
        }
        return fallback;
    }

    public static boolean getBoolean(Map<String, Object> map, String key, boolean fallback) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        return fallback;
    }

    public static String getString(Map<String, Object> map, String key, String fallback) {
        Object v = map == null ? null : map.get(key);
        return v instanceof String s ? s : fallback;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> getMap(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Map ? (Map<String, Object>) v : Map.of();
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> getMapList(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        if (!(v instanceof List<?> list)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map) out.add((Map<String, Object>) item);
        }
        return out;
    }

    /** Nuova mappa ordinata (ordine di inserzione stabile nei test). */
    public static Map<String, Object> newMap() {
        return new LinkedHashMap<>();
    }

    /**
     * Verifica ricorsiva del contratto primitivo: utile nei test e
     * come guardia prima di scrivere in NBT. Ritorna il percorso del
     * primo valore non ammesso, oppure null se tutto e' primitivo.
     */
    public static String findNonPrimitive(Object value, String path) {
        if (value == null) return path + " (null)";
        if (value instanceof String || value instanceof Integer || value instanceof Long
                || value instanceof Double || value instanceof Boolean) {
            if (value instanceof Double d && !Double.isFinite(d)) return path + " (double non finito)";
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!(e.getKey() instanceof String)) return path + " (chiave non stringa)";
                String bad = findNonPrimitive(e.getValue(), path + "." + e.getKey());
                if (bad != null) return bad;
            }
            return null;
        }
        if (value instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                String bad = findNonPrimitive(list.get(i), path + "[" + i + "]");
                if (bad != null) return bad;
            }
            return null;
        }
        return path + " (" + value.getClass().getSimpleName() + ")";
    }
}
