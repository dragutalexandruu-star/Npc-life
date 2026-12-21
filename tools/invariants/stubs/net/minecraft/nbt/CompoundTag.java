package net.minecraft.nbt;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * STUB headless di CompoundTag con semantica vanilla per le operazioni usate
 * dalle classi reali sotto test:
 * - chiave assente o tipo incompatibile: getInt/getLong/getFloat/getDouble=0,
 *   getString="", getBoolean=false, getCompound/getList=vuoti, array vuoti;
 * - getInt su un long (e viceversa) in vanilla legge il valore numerico
 *   (NumericTag): qui i numeri sono Number e vengono convertiti;
 * - UUID salvato come int[4] in vanilla: qui come valore dedicato, ma
 *   hasUUID/getUUID si comportano allo stesso modo (presente solo se scritto
 *   con putUUID);
 * - put con valore null: NullPointerException, come in vanilla.
 * Divergenza dichiarata: niente serializzazione binaria NBT; il round-trip
 * testato e' save()->load() sullo stesso grafo di oggetti-tag, che e' cio'
 * che le classi reali controllano (clamp, dedupe, default).
 */
public class CompoundTag implements Tag {
    private record UuidValue(UUID uuid) {}
    private final Map<String, Object> map = new LinkedHashMap<>();

    @Override public byte getId() { return TAG_COMPOUND; }

    public boolean isEmpty() { return map.isEmpty(); }
    public Set<String> getAllKeys() { return map.keySet(); }
    public Tag get(String key) {
        Object v = map.get(key);
        if (v == null) return null;
        if (v instanceof Tag t) return t;
        byte id = typeOf(v);
        return () -> id;
    }
    public boolean contains(String key) { return map.containsKey(key); }

    public boolean contains(String key, int type) {
        Object v = map.get(key);
        if (v == null) return false;
        return typeOf(v) == type;
    }

    private static byte typeOf(Object v) {
        if (v instanceof Byte) return TAG_BYTE;
        if (v instanceof Integer) return TAG_INT;
        if (v instanceof Long) return TAG_LONG;
        if (v instanceof Float) return TAG_FLOAT;
        if (v instanceof Double) return TAG_DOUBLE;
        if (v instanceof String) return TAG_STRING;
        if (v instanceof ListTag) return TAG_LIST;
        if (v instanceof CompoundTag) return TAG_COMPOUND;
        if (v instanceof int[]) return TAG_INT_ARRAY;
        if (v instanceof long[]) return TAG_LONG_ARRAY;
        if (v instanceof UuidValue) return TAG_INT_ARRAY; // vanilla: UUID = int[4]
        return TAG_END;
    }

    public Tag put(String key, Tag value) {
        if (value == null) throw new NullPointerException("put null tag: " + key);
        map.put(key, value);
        return value;
    }

    public void putByte(String key, byte v) { map.put(key, v); }
    public void putInt(String key, int v) { map.put(key, v); }
    public void putLong(String key, long v) { map.put(key, v); }
    public void putFloat(String key, float v) { map.put(key, v); }
    public void putDouble(String key, double v) { map.put(key, v); }
    public void putBoolean(String key, boolean v) { map.put(key, (byte) (v ? 1 : 0)); }

    public void putString(String key, String v) {
        if (v == null) throw new NullPointerException("putString null: " + key);
        map.put(key, v);
    }

    public void putUUID(String key, UUID v) {
        if (v == null) throw new NullPointerException("putUUID null: " + key);
        map.put(key, new UuidValue(v));
    }

    public void putIntArray(String key, int[] v) {
        if (v == null) throw new NullPointerException("putIntArray null: " + key);
        map.put(key, v.clone());
    }

    public void putLongArray(String key, long[] v) {
        if (v == null) throw new NullPointerException("putLongArray null: " + key);
        map.put(key, v.clone());
    }

    private Number num(String key) {
        Object v = map.get(key);
        return v instanceof Number n ? n : null;
    }

    public byte getByte(String key) { Number n = num(key); return n == null ? 0 : n.byteValue(); }
    public int getInt(String key) { Number n = num(key); return n == null ? 0 : n.intValue(); }
    public long getLong(String key) { Number n = num(key); return n == null ? 0L : n.longValue(); }
    public float getFloat(String key) { Number n = num(key); return n == null ? 0f : n.floatValue(); }
    public double getDouble(String key) { Number n = num(key); return n == null ? 0d : n.doubleValue(); }
    public boolean getBoolean(String key) { return getByte(key) != 0; }

    public String getString(String key) {
        Object v = map.get(key);
        return v instanceof String s ? s : "";
    }

    public boolean hasUUID(String key) { return map.get(key) instanceof UuidValue; }

    public UUID getUUID(String key) {
        Object v = map.get(key);
        return v instanceof UuidValue u ? u.uuid() : new UUID(0L, 0L);
    }

    public int[] getIntArray(String key) {
        Object v = map.get(key);
        return v instanceof int[] a ? a.clone() : new int[0];
    }

    public long[] getLongArray(String key) {
        Object v = map.get(key);
        return v instanceof long[] a ? a.clone() : new long[0];
    }

    public CompoundTag getCompound(String key) {
        Object v = map.get(key);
        return v instanceof CompoundTag c ? c : new CompoundTag();
    }

    public ListTag getList(String key, int elementType) {
        Object v = map.get(key);
        return v instanceof ListTag l ? l : new ListTag();
    }
}
