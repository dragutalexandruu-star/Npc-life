package it.alex.npclife.trade;

import it.alex.npclife.NpcLifeMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Registro persistente del commercio tra biomi (data/npclife_trade.dat).
 * Una rotta esiste solo dopo un incontro vero: un esploratore/mercante
 * con lo zaino e' arrivato fisicamente all'altro campo (niente conoscenza
 * a distanza, niente merci teleportate). Relazione -100..100 mossa solo
 * da scambi reali completati.
 *
 * Mondi vecchi: file assente = nessuna rotta. Lettura difensiva con
 * tetti: salvataggio corrotto non blocca l'ingresso nel mondo.
 */
public class TradeRegistry extends SavedData {
    public static final int MAX_ROUTES = 256;

    public static class Route {
        public final BlockPos a;
        public final BlockPos b;
        public long knownDay;
        public int relation;        // -100..100
        public int completedTrips;
        public long lastTripDay = -1;   // ultimo viaggio partito (entrambe direzioni)
        public long lastTradeDay = -1;  // ultimo scambio completato

        Route(BlockPos a, BlockPos b, long knownDay) {
            this.a = a.immutable();
            this.b = b.immutable();
            this.knownDay = knownDay;
        }

        public boolean connects(BlockPos x, BlockPos y) {
            return (a.equals(x) && b.equals(y)) || (a.equals(y) && b.equals(x));
        }

        public BlockPos other(BlockPos x) {
            return a.equals(x) ? b : a;
        }

        public double distance() {
            double dx = a.getX() - b.getX();
            double dz = a.getZ() - b.getZ();
            return Math.sqrt(dx * dx + dz * dz);
        }
    }

    private static final SavedData.Factory<TradeRegistry> FACTORY =
            new SavedData.Factory<>(TradeRegistry::new, TradeRegistry::load, null);

    private final List<Route> routes = new ArrayList<>();
    // Indice ricerche: routeBetween O(1) invece di scansione lineare.
    // La lista resta la verita' per salvataggio/iterazione.
    private final Map<BlockPos, Map<BlockPos, Route>> routeIndex = new HashMap<>();

    private void indexRoute(Route r) {
        routeIndex.computeIfAbsent(r.a, k -> new HashMap<>()).put(r.b, r);
        routeIndex.computeIfAbsent(r.b, k -> new HashMap<>()).put(r.a, r);
    }

    public static TradeRegistry get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "npclife_trade");
    }

    public List<Route> routes() { return routes; }

    public Route routeBetween(BlockPos x, BlockPos y) {
        if (x == null || y == null) return null;
        Map<BlockPos, Route> byOther = routeIndex.get(x);
        return byOther == null ? null : byOther.get(y);
    }

    public boolean knows(BlockPos x, BlockPos y) {
        return routeBetween(x, y) != null;
    }

    /** Registra l'incontro vero tra due campi. Ritorna la rotta (nuova o esistente). */
    public Route recordMeeting(BlockPos x, BlockPos y, long day) {
        if (x == null || y == null || x.equals(y)) return null;
        Route existing = routeBetween(x, y);
        if (existing != null) return existing;
        if (routes.size() >= MAX_ROUTES) return null;
        Route route = new Route(x, y, day);
        routes.add(route);
        indexRoute(route);
        setDirty();
        return route;
    }

    public List<Route> routesFrom(BlockPos camp) {
        List<Route> out = new ArrayList<>();
        for (Route r : routes) if (r.a.equals(camp) || r.b.equals(camp)) out.add(r);
        return out;
    }

    public void routeChanged() { setDirty(); }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("DataVersion", 1);
        ListTag list = new ListTag();
        for (Route r : routes) {
            CompoundTag c = new CompoundTag();
            c.putInt("AX", r.a.getX()); c.putInt("AY", r.a.getY()); c.putInt("AZ", r.a.getZ());
            c.putInt("BX", r.b.getX()); c.putInt("BY", r.b.getY()); c.putInt("BZ", r.b.getZ());
            c.putLong("KnownDay", r.knownDay);
            c.putInt("Relation", r.relation);
            c.putInt("Trips", r.completedTrips);
            c.putLong("LastTripDay", r.lastTripDay);
            c.putLong("LastTradeDay", r.lastTradeDay);
            list.add(c);
        }
        tag.put("Routes", list);
        return tag;
    }

    public static TradeRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        TradeRegistry registry = new TradeRegistry();
        ListTag list = tag.getList("Routes", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), MAX_ROUTES); i++) {
            try {
                CompoundTag c = list.getCompound(i);
                BlockPos a = new BlockPos(c.getInt("AX"), c.getInt("AY"), c.getInt("AZ"));
                BlockPos b = new BlockPos(c.getInt("BX"), c.getInt("BY"), c.getInt("BZ"));
                if (a.equals(b)) continue;
                if (registry.routeBetween(a, b) != null) continue; // doppione
                Route r = new Route(a, b, Math.max(0, c.getLong("KnownDay")));
                r.relation = Math.max(-100, Math.min(100, c.getInt("Relation")));
                r.completedTrips = Math.max(0, Math.min(100000, c.getInt("Trips")));
                r.lastTripDay = c.contains("LastTripDay") ? c.getLong("LastTripDay") : -1;
                r.lastTradeDay = c.contains("LastTradeDay") ? c.getLong("LastTradeDay") : -1;
                registry.routes.add(r);
                registry.indexRoute(r);
            } catch (RuntimeException e) {
                NpcLifeMod.LOGGER.warn("NPC Life: rotta commerciale {} illeggibile, saltata", i, e);
            }
        }
        return registry;
    }
}
