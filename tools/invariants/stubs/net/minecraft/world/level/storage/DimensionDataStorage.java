package net.minecraft.world.level.storage;

import net.minecraft.world.level.saveddata.SavedData;

/** STUB headless: presente solo per compilare CampRegistry/TradeRegistry.get(). */
public class DimensionDataStorage {
    public <T extends SavedData> T computeIfAbsent(SavedData.Factory<T> factory, String name) {
        throw new UnsupportedOperationException("stub headless: niente mondo");
    }
}
