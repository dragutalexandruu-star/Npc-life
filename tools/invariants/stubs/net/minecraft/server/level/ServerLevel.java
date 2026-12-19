package net.minecraft.server.level;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.DimensionDataStorage;

import java.util.ArrayList;
import java.util.List;

/**
 * STUB headless: raccoglie le ItemEntity "droppate" cosi' i test possono
 * verificare la conservazione delle merci in EconomyService.dropStockAt /
 * dropAllStockAt senza un mondo.
 */
public class ServerLevel extends Level {
    private final DimensionDataStorage dataStorage = new DimensionDataStorage();
    private final List<ItemEntity> dropped = new ArrayList<>();

    public DimensionDataStorage getDataStorage() { return dataStorage; }

    public StubServer getServer() { return new StubServer(this); }

    public static final class StubServer {
        private final ServerLevel overworld;
        StubServer(ServerLevel overworld) { this.overworld = overworld; }
        public ServerLevel overworld() { return overworld; }
    }

    public boolean addFreshEntity(ItemEntity entity) {
        dropped.add(entity);
        return true;
    }

    public List<ItemEntity> stubDropped() { return dropped; }
}
