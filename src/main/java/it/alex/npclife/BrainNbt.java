package it.alex.npclife;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Adattatore mappe primitive cervello <-> NBT, difensivo e con tetti. */
final class BrainNbt {
    private BrainNbt() {}

    static CompoundTag toTag(Map<String, Object> map) {
        CompoundTag tag = new CompoundTag();
        if (map == null) return tag;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String key = e.getKey();
            Object v = e.getValue();
            if (key == null || key.isEmpty() || v == null) continue;
            if (v instanceof Integer i) tag.putInt(key, i);
            else if (v instanceof Long l) tag.putLong(key, l);
            else if (v instanceof Double d) tag.putDouble(key, Double.isFinite(d) ? d : 0.0);
            else if (v instanceof Boolean b) tag.putBoolean(key, b);
            else if (v instanceof String s) tag.putString(key, s.length() > 256 ? s.substring(0, 256) : s);
            else if (v instanceof Map<?, ?> m) tag.put(key, toTag(castMap(m)));
            else if (v instanceof List<?> list) tag.put(key, toList(list));
        }
        return tag;
    }

    private static ListTag toList(List<?> list) {
        ListTag out = new ListTag();
        int n = 0;
        for (Object v : list) {
            if (n++ >= 256 || v == null) break;
            if (v instanceof Map<?, ?> m) out.add(toTag(castMap(m)));
            else {
                CompoundTag wrap = new CompoundTag();
                wrap.put("v", toTag(Map.of("v", v)).get("v"));
                out.add(wrap);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getKey() instanceof String k) out.put(k, e.getValue());
        }
        return out;
    }

    static Map<String, Object> fromTag(CompoundTag tag) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (tag == null) return out;
        for (String key : tag.getAllKeys()) {
            Tag v = tag.get(key);
            if (v == null) continue;
            switch (v.getId()) {
                case Tag.TAG_INT -> out.put(key, tag.getInt(key));
                case Tag.TAG_LONG -> out.put(key, tag.getLong(key));
                case Tag.TAG_DOUBLE -> out.put(key, tag.getDouble(key));
                case Tag.TAG_BYTE -> out.put(key, tag.getBoolean(key));
                case Tag.TAG_STRING -> out.put(key, tag.getString(key));
                case Tag.TAG_COMPOUND -> out.put(key, fromTag(tag.getCompound(key)));
                case Tag.TAG_LIST -> out.put(key, fromList(tag.getList(key, Tag.TAG_COMPOUND)));
                default -> { /* tipi ignoti: ignorati, mai crash */ }
            }
        }
        return out;
    }

    private static List<Object> fromList(ListTag list) {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < Math.min(list.size(), 256); i++) {
            CompoundTag c = list.getCompound(i);
            if (c.getAllKeys().size() == 1 && c.contains("v") && !c.contains("v", Tag.TAG_COMPOUND)) {
                Map<String, Object> wrap = fromTag(c);
                out.add(wrap.get("v"));
            } else {
                out.add(fromTag(c));
            }
        }
        return out;
    }
}
