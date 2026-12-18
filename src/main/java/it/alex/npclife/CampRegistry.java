package it.alex.npclife;

import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyService;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.List;

/**
 * Registro persistente degli accampamenti (salvato col mondo, data/npclife_camps.dat).
 * Serve a: non generare campi troppo vicini tra loro, sapere quali sono stati
 * scoperti dal player e quali chunk stiamo tenendo caricati (forceload limitato).
 */
public class CampRegistry extends SavedData {
    public static class Camp {
        public final BlockPos center;
        public boolean discovered;
        public boolean forced;
        public final long createdGameTime;

        Camp(BlockPos center, boolean discovered, boolean forced, long createdGameTime) {
            this.center = center.immutable();
            this.discovered = discovered;
            this.forced = forced;
            this.createdGameTime = createdGameTime;
        }
    }

    private static final SavedData.Factory<CampRegistry> FACTORY =
            new SavedData.Factory<>(CampRegistry::new, CampRegistry::load, null);

    private final List<Camp> camps = new ArrayList<>();
    private final List<BusinessData> businesses = new ArrayList<>();

    public List<BusinessData> businesses() { return businesses; }

    public void addBusiness(BusinessData business) {
        businesses.add(business);
        setDirty();
    }

    public BusinessData businessById(UUID id) {
        return EconomyService.byId(businesses, id);
    }

    public BusinessData businessByOwner(UUID ownerId) {
        return EconomyService.byOwner(businesses, ownerId);
    }

    /** Da chiamare dopo ogni mutazione di un'impresa (cassa, scorte, contratti). */
    public void businessChanged() { setDirty(); }

    public static CampRegistry get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "npclife_camps");
    }

    public List<Camp> camps() { return camps; }

    public Camp addCamp(BlockPos center, long gameTime) {
        Camp camp = new Camp(center, false, false, gameTime);
        camps.add(camp);
        setDirty();
        return camp;
    }

    public boolean isTooCloseToExistingCamp(BlockPos pos, int minDistance) {
        long minSqr = (long) minDistance * minDistance;
        for (Camp camp : camps) {
            long dx = camp.center.getX() - pos.getX();
            long dz = camp.center.getZ() - pos.getZ();
            if (dx * dx + dz * dz < minSqr) return true;
        }
        return false;
    }

    public Camp campNear(BlockPos pos, int radius) {
        Camp best = null;
        long bestSqr = (long) radius * radius;
        for (Camp camp : camps) {
            long dx = camp.center.getX() - pos.getX();
            long dz = camp.center.getZ() - pos.getZ();
            long d = dx * dx + dz * dz;
            if (d <= bestSqr) { bestSqr = d; best = camp; }
        }
        return best;
    }

    public void markDiscovered(Camp camp) {
        if (!camp.discovered) {
            camp.discovered = true;
            setDirty();
        }
    }

    public void markForced(Camp camp, boolean forced) {
        if (camp.forced != forced) {
            camp.forced = forced;
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Camp camp : camps) {
            CompoundTag c = new CompoundTag();
            c.putInt("X", camp.center.getX());
            c.putInt("Y", camp.center.getY());
            c.putInt("Z", camp.center.getZ());
            c.putBoolean("Discovered", camp.discovered);
            c.putBoolean("Forced", camp.forced);
            c.putLong("Created", camp.createdGameTime);
            list.add(c);
        }
        tag.put("Camps", list);
        ListTag biz = new ListTag();
        for (BusinessData business : businesses) {
            biz.add(business.save(registries));
        }
        tag.put("Businesses", biz);
        return tag;
    }

    public static CampRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        CampRegistry registry = new CampRegistry();
        ListTag list = tag.getList("Camps", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            registry.camps.add(new Camp(
                    new BlockPos(c.getInt("X"), c.getInt("Y"), c.getInt("Z")),
                    c.getBoolean("Discovered"),
                    c.getBoolean("Forced"),
                    c.getLong("Created")));
        }
        ListTag biz = tag.getList("Businesses", Tag.TAG_COMPOUND);
        for (int i = 0; i < biz.size(); i++) {
            registry.businesses.add(BusinessData.load(biz.getCompound(i), registries));
        }
        return registry;
    }
}
