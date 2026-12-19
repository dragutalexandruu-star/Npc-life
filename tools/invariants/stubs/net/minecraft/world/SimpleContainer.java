package net.minecraft.world;

import net.minecraft.world.item.ItemStack;

import java.util.Arrays;

/** STUB headless: array di slot, EMPTY di default come vanilla. */
public class SimpleContainer {
    private final ItemStack[] items;

    public SimpleContainer(int size) {
        items = new ItemStack[size];
        Arrays.fill(items, ItemStack.EMPTY);
    }

    public int getContainerSize() { return items.length; }
    public ItemStack getItem(int slot) { return items[slot]; }
    public void setItem(int slot, ItemStack stack) {
        items[slot] = stack == null ? ItemStack.EMPTY : stack;
    }
}
