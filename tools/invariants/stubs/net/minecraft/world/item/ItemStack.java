package net.minecraft.world.item;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * STUB headless di ItemStack: item + conteggio, semantica vanilla rilevante
 * (isEmpty se AIR o count<=0, shrink/grow senza clamp come vanilla).
 * save/parse: formato {id, count} come 1.21.1. Divergenza dichiarata: parse
 * di count fuori scala in vanilla puo' fallire nel codec; qui count>0 viene
 * accettato cosi' il clamp difensivo di ShopInventory.load resta testabile.
 */
public class ItemStack {
    public static final ItemStack EMPTY = new ItemStack(Items.AIR, 0);

    private Item item;
    private int count;

    public ItemStack(Item item) { this(item, 1); }

    public ItemStack(Item item, int count) {
        this.item = item == null ? Items.AIR : item;
        this.count = count;
    }

    public Item getItem() { return item; }
    public int getCount() { return count; }
    public void setCount(int count) { this.count = count; }
    public void grow(int amount) { count += amount; }
    public void shrink(int amount) { count -= amount; }
    public boolean isEmpty() { return item == Items.AIR || count <= 0; }
    public boolean is(Item other) { return item == other; }
    public int getMaxStackSize() { return item.stubMaxStackSize(); }

    public ItemStack copy() {
        return isEmpty() ? new ItemStack(Items.AIR, 0) : new ItemStack(item, count);
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", item.stubId());
        tag.putInt("count", count);
        return tag;
    }

    public static Optional<ItemStack> parse(HolderLookup.Provider registries, CompoundTag tag) {
        if (tag == null) return Optional.empty();
        ResourceLocation id = ResourceLocation.tryParse(tag.getString("id"));
        Item item = id == null ? null : BuiltInRegistries.ITEM.get(id);
        int count = tag.contains("count") ? tag.getInt("count") : 1;
        if (item == null || item == Items.AIR || count <= 0) return Optional.empty();
        return Optional.of(new ItemStack(item, count));
    }

    @Override public String toString() { return count + "x " + item; }
}
