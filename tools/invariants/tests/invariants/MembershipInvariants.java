package invariants;

import it.alex.npclife.CampRegistry;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.economy.NpcEconomyData;
import it.alex.npclife.trade.TradeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

import static invariants.Harness.check;
import static invariants.Harness.checkEq;
import static invariants.Harness.probe;
import static invariants.Harness.section;

/**
 * Appartenenze uniche testabili headless: un campo per centro, una rotta per
 * coppia di campi, un datore per NPC, un'impresa per proprietario.
 * Carovana/migrazione vivono in NpcEntity (entita' vera): non testabili qui,
 * vedi report per analisi statica e hook proposto.
 */
public final class MembershipInvariants {
    private MembershipInvariants() {}

    public static void run() {
        section("Appartenenze: registro campi");
        CampRegistry registry = new CampRegistry();
        BlockPos center = new BlockPos(100, 64, 200);
        CampRegistry.Camp camp = registry.addCamp(center, 1000);
        check("addCamp registra il campo", camp != null && registry.camps().size() == 1);
        CampRegistry.Camp again = registry.addCamp(new BlockPos(100, 64, 200), 2000);
        check("addCamp stesso centro: niente doppioni, ritorna l'esistente",
                again == camp && registry.camps().size() == 1);
        check("isTooCloseToExistingCamp / campNear coerenti",
                registry.isTooCloseToExistingCamp(new BlockPos(110, 64, 200), 32)
                && !registry.isTooCloseToExistingCamp(new BlockPos(500, 64, 200), 32)
                && registry.campNear(new BlockPos(105, 64, 200), 32) == camp
                && registry.campNear(new BlockPos(500, 64, 200), 32) == null);
        registry.markDiscovered(camp, 5000);
        registry.markDiscovered(camp, 3000);
        check("markDiscovered monotono: lastDiscovered non torna indietro",
                camp.discovered && camp.lastDiscoveredGameTime == 5000);

        CampRegistry full = new CampRegistry();
        for (int i = 0; i < CampRegistry.MAX_REGISTERED_CAMPS; i++) {
            full.addCamp(new BlockPos(i * 1000, 64, 0), i);
        }
        check("tetto MAX_REGISTERED_CAMPS rispettato",
                full.camps().size() == CampRegistry.MAX_REGISTERED_CAMPS
                && full.addCamp(new BlockPos(999999, 64, 0), 0) == null
                && full.addCamp(new BlockPos(0, 64, 0), 0) != null); // esistente ok anche a pieno

        section("Appartenenze: contatori pre-generazione mai negativi");
        CampRegistry pregen = new CampRegistry();
        pregen.setPregenBudgetUsedSeconds(-100);
        checkEq("budget pregen clampato a >= 0", 0, pregen.pregenBudgetUsedSeconds());
        pregen.setPregenBudgetUsedSeconds(50);
        pregen.addPregenChunksRequested(-10);
        pregen.addPregenChunksRequested(7);
        check("chunk richiesti: solo incrementi positivi",
                pregen.pregenChunksRequested() == 7 && pregen.pregenBudgetUsedSeconds() == 50);
        pregen.setPregenCursor(3, 4, 5);
        pregen.setPregenPhase(99);
        check("fase pregen clampata e cursore azzerato al cambio fase",
                pregen.pregenPhase() == CampRegistry.PREGEN_PHASE_DONE
                && pregen.pregenCursorA() == 0 && pregen.pregenCursorB() == 0
                && pregen.pregenCursorC() == 0);
        pregen.setPregenPhase(-5);
        checkEq("fase pregen clampata anche sotto", CampRegistry.PREGEN_PHASE_CAMPS,
                pregen.pregenPhase());

        section("Appartenenze: imprese nel registro");
        CampRegistry bizRegistry = new CampRegistry();
        BusinessData open = new BusinessData();
        open.ownerId = UUID.randomUUID();
        open.campCenter = center;
        open.shopPos = new BlockPos(102, 64, 200);
        BusinessData closedEmpty = new BusinessData();
        closedEmpty.stage = BusinessData.Stage.CLOSED;
        BusinessData closedRich = new BusinessData();
        closedRich.ownerId = UUID.randomUUID();
        closedRich.stage = BusinessData.Stage.CLOSED;
        closedRich.capitalEmeralds = 10;
        BusinessData closedStock = new BusinessData();
        closedStock.stage = BusinessData.Stage.CLOSED;
        closedStock.stock.put(Items.BREAD, 4,
                it.alex.npclife.economy.EconomyConfig.defaults());
        bizRegistry.addBusiness(open);
        bizRegistry.addBusiness(closedEmpty);
        bizRegistry.addBusiness(closedRich);
        bizRegistry.addBusiness(closedStock);
        check("businessById/businessByOwner trovano solo l'impresa giusta/aperta",
                bizRegistry.businessById(open.id) == open
                && bizRegistry.businessByOwner(open.ownerId) == open
                && bizRegistry.businessByOwner(closedRich.ownerId) == null);
        int pruned = bizRegistry.pruneClosedEmptyBusinesses();
        check("prune rimuove solo chiuse senza cassa ne' scorte (niente denaro/merci persi)",
                pruned == 1 && bizRegistry.businesses().size() == 3
                && bizRegistry.businesses().contains(closedRich)
                && bizRegistry.businesses().contains(closedStock));
        check("countOpenInCamp conta solo aperte di quel campo",
                EconomyService.countOpenInCamp(bizRegistry.businesses(), center) == 1
                && EconomyService.countOpenInCamp(bizRegistry.businesses(),
                        new BlockPos(0, 64, 0)) == 0);

        // Un NPC, un solo ruolo economico: proprietario XOR dipendente XOR libero.
        BusinessData shopA = new BusinessData();
        shopA.stage = BusinessData.Stage.SHOP;
        shopA.capitalEmeralds = 100;
        shopA.ownerId = UUID.randomUUID();
        BusinessData shopB = new BusinessData();
        shopB.stage = BusinessData.Stage.SHOP;
        shopB.capitalEmeralds = 100;
        shopB.ownerId = UUID.randomUUID();
        UUID npcId = UUID.randomUUID();
        NpcEconomyData npcData = new NpcEconomyData();
        var cfg = it.alex.npclife.economy.EconomyConfig.defaults();
        check("un NPC non puo' essere dipendente di due imprese (via hire)",
                EconomyService.hire(shopA, npcId, npcData, BusinessData.Role.CLERK, 2, 0, cfg)
                && !EconomyService.hire(shopB, npcId, npcData, BusinessData.Role.CLERK, 2, 0, cfg)
                && shopB.employees.isEmpty());
        npcData.walletEmeralds = 100;
        npcData.entrepreneurTrait = 100;
        check("un dipendente non puo' fondare un'impresa (niente doppio ruolo)",
                EconomyService.foundStall(npcId, npcData, "X", BusinessData.Sector.BAKERY,
                        center, new BlockPos(1, 64, 1), 0, 0, cfg) == null);

        section("Appartenenze: rotte commerciali");
        TradeRegistry trade = new TradeRegistry();
        BlockPos a = new BlockPos(0, 64, 0);
        BlockPos b = new BlockPos(500, 64, 0);
        BlockPos c = new BlockPos(0, 64, 500);
        TradeRegistry.Route route = trade.recordMeeting(a, b, 10);
        check("recordMeeting crea la rotta una volta sola, anche invertita",
                route != null && trade.routes().size() == 1
                && trade.recordMeeting(b, a, 11) == route
                && trade.recordMeeting(a, b, 12) == route
                && trade.routes().size() == 1);
        check("routeBetween simmetrico, knows coerente",
                trade.routeBetween(a, b) == route && trade.routeBetween(b, a) == route
                && trade.knows(a, b) && !trade.knows(a, c)
                && trade.routeBetween(null, b) == null);
        check("routesFrom elenca solo le rotte del campo",
                trade.routesFrom(a).size() == 1 && trade.routesFrom(c).isEmpty());
        check("Route.connects/other/distance coerenti",
                route.connects(a, b) && route.connects(b, a) && !route.connects(a, c)
                && route.other(a).equals(b) && route.other(b).equals(a)
                && route.distance() == 500.0);

        TradeRegistry manyRoutes = new TradeRegistry();
        for (int i = 0; i < TradeRegistry.MAX_ROUTES; i++) {
            manyRoutes.recordMeeting(new BlockPos(i * 10, 64, 0),
                    new BlockPos(i * 10, 64, 1000), i);
        }
        check("tetto MAX_ROUTES rispettato, rotte esistenti ancora ritornate",
                manyRoutes.routes().size() == TradeRegistry.MAX_ROUTES
                && manyRoutes.recordMeeting(new BlockPos(999999, 64, 0),
                        new BlockPos(999999, 64, 1000), 0) == null
                && manyRoutes.recordMeeting(new BlockPos(0, 64, 0),
                        new BlockPos(0, 64, 1000), 0) != null);

        // Probe: auto-rotta creabile in memoria, scartata al load.
        TradeRegistry selfRoute = new TradeRegistry();
        TradeRegistry.Route self = selfRoute.recordMeeting(a, a, 1);
        CompoundTag saved = selfRoute.save(new CompoundTag(), null);
        TradeRegistry reloaded = TradeRegistry.load(saved, null);
        check("recordMeeting(pos,pos) rifiutato",
                self == null && selfRoute.routes().isEmpty() && reloaded.routes().isEmpty());

        // Probe: chunk forzati oltre 64 troncati in silenzio al load.
        CampRegistry chunks = new CampRegistry();
        for (long i = 0; i < 100; i++) chunks.addOwnedForcedChunk(i);
        CampRegistry chunksReloaded = CampRegistry.load(chunks.save(new CompoundTag(), null), null);
        check("ownedForcedChunks tetto 64 anche in memoria",
                chunks.ownedForcedChunks().size() == 64
                        && chunksReloaded.ownedForcedChunks().size() == 64);
        check("ownedForcedChunks add/remove deduplicato",
                chunks.removeOwnedForcedChunk(0)
                && chunks.addOwnedForcedChunk(1000) && !chunks.addOwnedForcedChunk(1000)
                && chunks.removeOwnedForcedChunk(1000)
                && !chunks.removeOwnedForcedChunk(1000));
        List<BusinessData> none = List.of();
        check("ricerche su liste vuote/null senza crash",
                EconomyService.byId(none, UUID.randomUUID()) == null
                && EconomyService.byOwner(null, UUID.randomUUID()) == null
                && EconomyService.countOpenInCamp(null, center) == 0
                && EconomyService.nearestOpenSelling(none, center, Items.BREAD, 100) == null);
    }
}
