package net.minecraft.world.entity.item;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** STUB headless: registra la pila droppata per i controlli di conservazione. */
public class ItemEntity {
    private final ItemStack stack;

    public ItemEntity(Level level, double x, double y, double z, ItemStack stack) {
        this.stack = stack;
    }

    public ItemStack stubStack() { return stack; }
}
