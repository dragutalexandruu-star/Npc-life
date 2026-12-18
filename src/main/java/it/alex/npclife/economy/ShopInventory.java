package it.alex.npclife.economy;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Magazzino/cassa merci di una bancarella o negozio v2: 27 slot veri
 * (SimpleContainer, come l'inventario NPC v1), serializzato in NBT dentro
 * BusinessData (SavedData del registro campo). E' l'UNICA fonte di verita'
 * per le scorte: la cassa fisica piazzata al campo e' solo il marcatore
 * visivo del negozio, non un secondo inventario da sincronizzare (niente
 * doppioni). Gli smeraldi NON stanno qui: la cassa denaro e' il capitale
 * intero di BusinessData, convertito 1:1 con gli smeraldi-item del player.
 *
 * Solo item "semplici" da catalogo (senza componenti/incantesimi): tutte le
 * operazioni sono tutto-o-niente e controllate prima di mutare, cosi' una
 * transazione rifiutata non crea ne' distrugge nulla.
 */
public final class ShopInventory {
    public static final int SIZE = 27;

    private final SimpleContainer container = new SimpleContainer(SIZE);

    public int count(Item item) {
        if (item == null) return 0;
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack s = container.getItem(i);
            if (s.is(item)) total += s.getCount();
        }
        return total;
    }

    public boolean isEmpty() {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (!container.getItem(i).isEmpty()) return false;
        }
        return true;
    }

    /**
     * Quanti item semplici di questo tipo entrano ancora, rispettando anche
     * il tetto per-mercanzia di config. Calcolo esplicito sugli slot: niente
     * inserimenti parziali da dover annullare.
     */
    public int spaceFor(Item item, EconomyConfig cfg) {
        if (item == null || cfg == null || item == Items.AIR || item == Items.EMERALD) return 0;
        int maxStack = new ItemStack(item).getMaxStackSize();
        int space = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack s = container.getItem(i);
            if (s.isEmpty()) space += maxStack;
            else if (s.is(item)) space += Math.max(0, maxStack - s.getCount());
        }
        int capRoom = Math.max(0, cfg.maxStockPerItem - count(item));
        return Math.min(space, capRoom);
    }

    public boolean canPut(Item item, int amount, EconomyConfig cfg) {
        return amount > 0 && spaceFor(item, cfg) >= amount;
    }

    /** Inserisce amount unita' semplici. false (senza mutare) se non ci stanno. */
    public boolean put(Item item, int amount, EconomyConfig cfg) {
        if (!canPut(item, amount, cfg)) return false;
        int maxStack = new ItemStack(item).getMaxStackSize();
        int left = amount;
        for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
            ItemStack s = container.getItem(i);
            if (s.is(item) && s.getCount() < maxStack) {
                int add = Math.min(left, maxStack - s.getCount());
                s.grow(add);
                left -= add;
            }
        }
        for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
            if (container.getItem(i).isEmpty()) {
                int add = Math.min(left, maxStack);
                container.setItem(i, new ItemStack(item, add));
                left -= add;
            }
        }
        return left == 0; // garantito da canPut; se mai fosse false, il chiamante non deve pagare
    }

    /** Toglie amount unita'. false (senza mutare) se le scorte non bastano. */
    public boolean take(Item item, int amount) {
        if (item == null || amount <= 0 || count(item) < amount) return false;
        int left = amount;
        for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
            ItemStack s = container.getItem(i);
            if (s.is(item)) {
                int remove = Math.min(left, s.getCount());
                s.shrink(remove);
                left -= remove;
            }
        }
        return left == 0;
    }

    // ---------- NBT (stesso pattern dell'inventario NPC v1, con slot) ----------

    public ListTag save(HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty()) continue;
            CompoundTag entry = new CompoundTag();
            entry.putByte("Slot", (byte) i);
            entry.put("Stack", stack.save(registries));
            list.add(entry);
        }
        return list;
    }

    /** Copia di tutte le pile presenti (per chiusura/drop, senza mutare). */
    public java.util.List<ItemStack> snapshot() {
        java.util.List<ItemStack> stacks = new java.util.ArrayList<>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack s = container.getItem(i);
            if (!s.isEmpty()) stacks.add(s.copy());
        }
        return stacks;
    }

    /**
     * Svuota il magazzino restituendo le pile: alla chiusura le merci
     * tornano nel mondo (drop) invece di restare intrappolate in
     * un'impresa chiusa o sparire. Chi chiama deve droppare TUTTO cio'
     * che ritorna, anche merci fuori catalogo.
     */
    public java.util.List<ItemStack> drainAll() {
        java.util.List<ItemStack> stacks = snapshot();
        for (int i = 0; i < container.getContainerSize(); i++) {
            container.setItem(i, ItemStack.EMPTY);
        }
        return stacks;
    }

    public void load(ListTag list, HolderLookup.Provider registries) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            container.setItem(i, ItemStack.EMPTY);
        }
        if (list == null) return;
        // Slot duplicati in NBT (corrotto/manomesso): vince la prima entry,
        // le successive si scartano invece di sovrascrivere/duplicare merci.
        boolean[] seenSlot = new boolean[container.getContainerSize()];
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            int slot = entry.getByte("Slot") & 0xFF;
            if (slot >= container.getContainerSize() || seenSlot[slot]) continue;
            seenSlot[slot] = true;
            ItemStack.parse(registries, entry.getCompound("Stack"))
                    .ifPresent(stack -> {
                        // Difesa anti-duplicazione: mai smeraldi-item o aria
                        // in magazzino, mai pile oltre lo stack massimo.
                        if (stack.isEmpty() || stack.is(Items.AIR) || stack.is(Items.EMERALD)) return;
                        if (stack.getCount() > stack.getMaxStackSize()) {
                            stack.setCount(stack.getMaxStackSize());
                        }
                        container.setItem(slot, stack);
                    });
        }
    }
}
