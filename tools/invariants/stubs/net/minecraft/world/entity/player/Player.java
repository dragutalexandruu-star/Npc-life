package net.minecraft.world.entity.player;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** STUB headless: mano principale, inventario e drop registrati. */
public class Player {
    private final UUID uuid = UUID.randomUUID();
    private final Inventory inventory = new Inventory();
    private final List<ItemStack> dropped = new ArrayList<>();
    private ItemStack mainHand = ItemStack.EMPTY;

    public UUID getUUID() { return uuid; }
    public Inventory getInventory() { return inventory; }
    public ItemStack getMainHandItem() { return mainHand; }
    public void stubSetMainHand(ItemStack stack) { mainHand = stack; }

    public ItemStack drop(ItemStack stack, boolean throwRandomly) {
        dropped.add(stack);
        return stack;
    }

    public List<ItemStack> stubDropped() { return dropped; }
}
