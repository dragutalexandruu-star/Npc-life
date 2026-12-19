package net.minecraft.nbt;

import java.util.ArrayList;
import java.util.List;

/** STUB headless: lista NBT omogenea semplificata (vedi Tag.java). */
public class ListTag implements Tag {
    private final List<Tag> list = new ArrayList<>();

    @Override public byte getId() { return TAG_LIST; }

    public boolean add(Tag tag) {
        if (tag == null) throw new NullPointerException("ListTag.add(null)");
        return list.add(tag);
    }

    public int size() { return list.size(); }
    public boolean isEmpty() { return list.isEmpty(); }

    /** Vanilla: elemento non-compound o fuori range = compound vuoto. */
    public CompoundTag getCompound(int index) {
        if (index < 0 || index >= list.size()) return new CompoundTag();
        Tag t = list.get(index);
        return t instanceof CompoundTag c ? c : new CompoundTag();
    }
}
