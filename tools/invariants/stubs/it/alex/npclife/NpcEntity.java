package it.alex.npclife;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * STUB headless di NpcEntity: SOLO la superficie che EconomyService usa
 * (level/countItem/consumeItem/addToInventory/getUUID/getX/Y/Z), con la
 * stessa semantica del vero NpcEntity (consume tutto-o-niente,
 * addToInventory true solo se entra tutto). L'entita' vera (AI, carovana,
 * migrazione, famiglia in gioco) NON e' testabile qui: vedi report.
 */
public class NpcEntity {
    private final UUID uuid = UUID.randomUUID();
    private final ServerLevel level = new ServerLevel();
    private final Map<Item, Integer> inventory = new HashMap<>();
    private int inventorySlotsUsed = 0;

    public UUID getUUID() { return uuid; }
    public Level level() { return level; }
    public ServerLevel stubLevel() { return level; }
    public double getX() { return 0; }
    public double getY() { return 64; }
    public double getZ() { return 0; }

    public int countItem(Item item) { return inventory.getOrDefault(item, 0); }

    public boolean consumeItem(Item item, int amount) {
        if (countItem(item) < amount) return false;
        inventory.put(item, countItem(item) - amount);
        return true;
    }

    /** Come il vero: true solo se la pila entra tutta (27 slot, max stack). */
    public boolean addToInventory(ItemStack stack) {
        if (stack.isEmpty()) return true;
        Item item = stack.getItem();
        int maxStack = stack.getMaxStackSize();
        int current = countItem(item);
        int slotsForItem = (current + maxStack - 1) / maxStack;
        int freeInLast = slotsForItem == 0 ? 0 : slotsForItem * maxStack - current;
        int needNewSlots = Math.max(0, (stack.getCount() - freeInLast + maxStack - 1) / maxStack);
        if (inventorySlotsUsed + needNewSlots > 27) return false;
        inventorySlotsUsed += needNewSlots;
        inventory.put(item, current + stack.getCount());
        return true;
    }

    /** Pre-carica inventario per i test (conta anche gli slot occupati). */
    public void stubGive(Item item, int amount) {
        addToInventory(new ItemStack(item, amount));
    }
}
