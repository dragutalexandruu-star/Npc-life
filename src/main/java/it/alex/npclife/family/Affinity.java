package it.alex.npclife.family;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Affinita' sociale di un NPC verso gli NPC che conosce: -100..+100.
 * Memoria limitata (max 24 voci): le relazioni deboli decadono e si
 * dimenticano. Niente scansioni globali: si aggiorna solo da eventi veri
 * (falo' serale, lavoro insieme, regali, aiuto). Vedi design_famiglia.md §3.
 *
 * NBT: lista {@code NpcAffinity} di {@code {Id: UUID, Value: float}}.
 * Mondo v1 senza la chiave = nessuna relazione nota (load pulito).
 */
public final class Affinity {
    public static final int MAX_REMEMBERED = 24;
    public static final float MIN = -100f;
    public static final float MAX = 100f;

    private final Map<UUID, Float> values = new HashMap<>();

    public float get(UUID other) {
        return other == null ? 0f : values.getOrDefault(other, 0f);
    }

    public boolean isFriend(UUID other) {
        return get(other) >= FamilyConfig.friendshipThreshold;
    }

    public int size() {
        return values.size();
    }

    /** Aggiunge delta (clampato). Se la memoria e' piena, dimentica il legame piu' debole. */
    public void add(UUID other, float delta) {
        if (other == null || delta == 0f || Float.isNaN(delta)) return;
        float next = clamp(get(other) + delta);
        if (!values.containsKey(other) && values.size() >= MAX_REMEMBERED) {
            UUID weakest = null;
            float weakestAbs = Float.MAX_VALUE;
            for (Map.Entry<UUID, Float> e : values.entrySet()) {
                if (Math.abs(e.getValue()) < weakestAbs) {
                    weakestAbs = Math.abs(e.getValue());
                    weakest = e.getKey();
                }
            }
            if (weakest != null && Math.abs(next) <= weakestAbs) return; // non vale ricordarlo
            if (weakest != null) values.remove(weakest);
        }
        if (Math.abs(next) < 0.5f) values.remove(other);
        else values.put(other, next);
    }

    /**
     * Decadimento giornaliero verso 0 (i legami familiari NON stanno qui:
     * sono in FamilyData). Chiamato una volta al giorno dal controllo sociale
     * sfalsato: chi vive insieme guadagna piu' di quanto decade (+5/-1),
     * chi si allontana viene dimenticato piano (design §3).
     */
    public void decayDaily() {
        values.replaceAll((id, v) -> v > 0 ? Math.max(0f, v - 1f) : Math.min(0f, v + 1f));
        values.values().removeIf(v -> Math.abs(v) < 0.5f);
    }

    public void forget(UUID other) {
        if (other != null) values.remove(other);
    }

    private static float clamp(float v) {
        return Float.isNaN(v) ? 0f : Math.max(MIN, Math.min(MAX, v));
    }

    // ---------- NBT ----------
    public void save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Float> e : values.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", e.getKey());
            entry.putFloat("Value", e.getValue());
            list.add(entry);
        }
        tag.put("NpcAffinity", list);
    }

    public void load(CompoundTag tag) {
        values.clear();
        ListTag list = tag.getList("NpcAffinity", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && values.size() < MAX_REMEMBERED; i++) {
            CompoundTag entry = list.getCompound(i);
            if (entry.hasUUID("Id")) {
                float value = clamp(entry.getFloat("Value"));
                if (Math.abs(value) >= 0.5f) {
                    values.put(entry.getUUID("Id"), value);
                }
            }
        }
    }
}
