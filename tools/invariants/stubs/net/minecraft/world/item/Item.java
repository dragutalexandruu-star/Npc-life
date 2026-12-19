package net.minecraft.world.item;

import net.minecraft.network.chat.Component;

/** STUB headless: identita' per riferimento + id registro + max stack. */
public class Item {
    private final String id;
    private final int maxStackSize;

    Item(String id, int maxStackSize) {
        this.id = id;
        this.maxStackSize = maxStackSize;
    }

    public String stubId() { return id; }
    public int stubMaxStackSize() { return maxStackSize; }
    public Component getDescription() { return Component.literal(id); }
    @Override public String toString() { return id; }
}
