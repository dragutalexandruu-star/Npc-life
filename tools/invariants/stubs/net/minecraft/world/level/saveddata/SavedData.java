package net.minecraft.world.level.saveddata;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

import java.util.function.BiFunction;
import java.util.function.Supplier;

/** STUB headless: setDirty + Factory + save astratta, come la superficie usata. */
public abstract class SavedData {
    private boolean dirty;

    public void setDirty() { dirty = true; }
    public boolean stubIsDirty() { return dirty; }

    public abstract CompoundTag save(CompoundTag tag, HolderLookup.Provider registries);

    public static final class Factory<T extends SavedData> {
        public Factory(Supplier<T> constructor,
                       BiFunction<CompoundTag, HolderLookup.Provider, T> deserializer,
                       Object dataFixType) {
            // Solo compile-time: i test non passano da DimensionDataStorage.
        }
    }
}
