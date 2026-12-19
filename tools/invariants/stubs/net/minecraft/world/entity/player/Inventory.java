package net.minecraft.world.entity.player;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * STUB headless dell'inventario player: add() fonde nelle pile esistenti e
 * poi occupa slot liberi (36 come vanilla), ritorna true solo se entra
 * tutto; se non entra tutto, la parte inserita resta e il resto resta nella
 * pila passata (come vanilla). Serve ai controlli di conservazione di
 * EconomyService.playerTrade.
 */
public class Inventory {
    private final List<ItemStack> slots = new ArrayList<>();

    public boolean add(ItemStack stack) {
        if (stack.isEmpty()) return true;
        for (ItemStack s : slots) {
            if (stack.isEmpty()) break;
            if (s.is(stack.getItem()) && s.getCount() < s.getMaxStackSize()) {
                int move = Math.min(stack.getCount(), s.getMaxStackSize() - s.getCount());
                s.grow(move);
                stack.shrink(move);
            }
        }
        while (!stack.isEmpty() && slots.size() < 36) {
            int move = Math.min(stack.getCount(), stack.getMaxStackSize());
            slots.add(new ItemStack(stack.getItem(), move));
            stack.shrink(move);
        }
        return stack.isEmpty();
    }

    public int stubCount(Item item) {
        int total = 0;
        for (ItemStack s : slots) if (s.is(item)) total += s.getCount();
        return total;
    }
}
