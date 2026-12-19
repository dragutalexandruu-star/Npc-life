import it.alex.npclife.brain.BrainCodec;
import it.alex.npclife.brain.SpatialMemory;

import java.util.HashMap;
import java.util.Map;

/**
 * Verifica headless memoria spaziale separata (logica pura, solo JDK).
 * Eseguire con tools/spatial/run_spatial_tests.sh.
 * Copertura: luoghi tipizzati e fusione aree, ritorno al posto noto,
 * vuoto/esaurito e invalidazione, pericolo evitato, strada percorsa
 * -> rotta con portale riusata nei due sensi, fallimento rotta,
 * condivisione personale<->bacheca (raccontato vale meno), decay
 * solo tempo vissuto, tetti duri, serializzazione primitiva e
 * tolleranza dati sporchi (mondi vecchi/futuri).
 */
public final class SpatialMemoryTest {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FALLITO: " + msg);
    }

    public static void main(String[] args) {
        SpatialMemory m = new SpatialMemory();
        var home = m.rememberPlace(SpatialMemory.PlaceKind.HOME, 0, 64, 0,
                3, 64, 0, true, SpatialMemory.DETAIL_CAMP, true, 0, 0, "me");
        var wood = m.rememberPlace(SpatialMemory.PlaceKind.WOOD, 24, 64, 6,
                23, 64, 6, true, SpatialMemory.DETAIL_LOG, true, 0, 12, "me");
        check(home != null && wood != null && home.id() != wood.id(), "luoghi creati");
        // Fusione area: stesso bosco a 4 blocchi = stesso luogo, rinforzato.
        var wood2 = m.rememberPlace(SpatialMemory.PlaceKind.WOOD, 27, 64, 8,
                26, 64, 8, true, SpatialMemory.DETAIL_LOG, true, 0, 9, "me");
        check(wood2.id() == wood.id() && m.placeCount() == 2, "fusione area legno");
        check(wood2.successes() == 2 && wood2.strength() > wood.strength(),
                "successo rinforza");
        // Mining tipizzato per dettaglio.
        m.rememberPlace(SpatialMemory.PlaceKind.MINING, -18, 62, 10,
                -17, 63, 10, true, SpatialMemory.DETAIL_IRON, true, 0, 3, "me");
        check(m.bestPlace(SpatialMemory.PlaceKind.MINING,
                SpatialMemory.DETAIL_IRON, 0, 0, 64) != null, "posto ferro noto");
        check(m.bestPlace(SpatialMemory.PlaceKind.MINING,
                SpatialMemory.DETAIL_COAL, 0, 0, 64) == null, "carbone mai visto: null");

        // Strada percorsa con portale -> rotta riusabile nei due sensi.
        m.beginJourney(home.id(), wood.id(), 3, 64, 0);
        for (int x = 3; x <= 23; x += 2) {
            m.addTrailPoint(x, 64, x / 4, x == 11); // cancello a x=11
        }
        var route = m.finishJourney(true);
        check(route != null && route.familiarity() >= 0.4, "rotta imparata");
        check(route.waypoints().stream().anyMatch(w -> w.portal()),
                "portale nella rotta");
        var reuse = m.reusableRoute(home.id(), wood.id(), 0.35);
        check(reuse != null && !reuse.waypointsFrom(wood.id()).isEmpty(),
                "rotta riusata al ritorno");
        check(reuse.waypointsFrom(wood.id()).get(0).x()
                >= reuse.waypointsFrom(home.id()).get(0).x(), "waypoint invertiti");
        // Secondo viaggio riuscito: familiarita' sale.
        m.beginJourney(wood.id(), home.id(), 23, 64, 6);
        for (int x = 23; x >= 3; x -= 2) m.addTrailPoint(x, 64, x / 4, x == 11);
        var route2 = m.finishJourney(true);
        check(route2.familiarity() > route.familiarity()
                && route2.successes() == 2, "familiarita' cresce");
        // Fallimento: familiarita' giu', pericolo su.
        m.beginJourney(home.id(), wood.id(), 3, 64, 0);
        m.addTrailPoint(8, 64, 2, false);
        var failed = m.finishJourney(false);
        check(failed.familiarity() < route2.familiarity() && failed.danger() > 0,
                "fallimento ricordato");

        // Condivisione: personale -> bacheca -> compagno (forza scalata).
        SpatialMemory board = new SpatialMemory(SpatialMemory.Caps.campBoard());
        for (var p : m.exportShareable(16)) board.importShared(p, "me");
        check(board.countOfKind(SpatialMemory.PlaceKind.WOOD) == 1,
                "bacheca ha il bosco");
        check(board.countOfKind(SpatialMemory.PlaceKind.HOME) == 0,
                "casa personale non in bacheca");
        SpatialMemory mate = new SpatialMemory();
        boolean learned = false;
        for (var p : board.exportShareable(16)) {
            learned |= mate.importShared(p, p.discoverer());
        }
        check(learned, "compagno impara dalla bacheca");
        var mateWood = mate.bestPlace(SpatialMemory.PlaceKind.WOOD,
                SpatialMemory.DETAIL_LOG, 0, 0, 64);
        check(mateWood != null && mateWood.source() == SpatialMemory.Source.TOLD
                && mateWood.strength() < wood2.strength(),
                "raccontato vale meno di vissuto");
        check(mateWood.successes() == 0, "imparare non e' successo vissuto");

        // Vuoto/esaurito: prima volta indebolisce, seconda dimentica.
        check(!m.markEmpty(SpatialMemory.PlaceKind.WOOD, 27, 8,
                SpatialMemory.DETAIL_LOG), "primo vuoto: resta debole");
        check(m.markEmpty(SpatialMemory.PlaceKind.WOOD, 27, 8,
                SpatialMemory.DETAIL_LOG), "secondo vuoto: dimenticato");
        check(m.bestPlace(SpatialMemory.PlaceKind.WOOD, 0, 0, 0, 64) == null,
                "posto esaurito non inseguito");
        check(m.routeBetween(home.id(), wood.id()) == null,
                "rotte del luogo dimenticato cadono");

        // Pericolo ricordato ed evitato nelle query.
        m.recordDanger(10, 64, 10, 0.9, "me");
        check(m.dangerAt(10, 10, 10) > 0.5, "pericolo ricordato");
        check(m.dangerAt(60, 60, 10) == 0.0, "lontano dal pericolo: zero");

        // Decay solo tempo vissuto: delta cappato a 1 giorno/chiamata.
        SpatialMemory decay = new SpatialMemory();
        decay.rememberPlace(SpatialMemory.PlaceKind.FOOD, 5, 64, 5, 5, 64, 5,
                true, SpatialMemory.DETAIL_BERRY, true, 0, 3, "x");
        decay.rememberPlace(SpatialMemory.PlaceKind.BED, 1, 64, 1, 2, 64, 1,
                true, SpatialMemory.DETAIL_ANY, true, 0, 0, "x");
        check(decay.advanceLivedDays(30) == 1.0, "niente catch-up: cap 1 giorno");
        for (int i = 0; i < 40; i++) decay.advanceLivedDays(1);
        check(decay.countOfKind(SpatialMemory.PlaceKind.FOOD) == 0,
                "cibo dimenticato dopo settimane vissute");
        check(decay.countOfKind(SpatialMemory.PlaceKind.BED) == 1,
                "letto fissato non decade");

        // Tetti duri.
        SpatialMemory cap = new SpatialMemory(new SpatialMemory.Caps(8, 4));
        for (int i = 0; i < 40; i++) {
            cap.rememberPlace(SpatialMemory.PlaceKind.MINING, i * 20, 60, 0,
                    i * 20, 60, 1, true, SpatialMemory.DETAIL_STONE,
                    true, 0, 5, "x");
        }
        check(cap.placeCount() <= 8, "tetto luoghi duro");

        // Serializzazione primitiva + roundtrip + dati sporchi.
        Map<String, Object> map = m.toMap();
        check(BrainCodec.findNonPrimitive(map, "root") == null,
                "contratto primitivo NBT");
        SpatialMemory back = SpatialMemory.fromMap(map);
        check(back.placeCount() == m.placeCount()
                && back.routeCount() == m.routeCount(), "roundtrip conteggi");
        check(SpatialMemory.fromMap(null).placeCount() == 0, "null tollerato");
        check(SpatialMemory.fromMap(Map.of()).placeCount() == 0,
                "mondo vecchio senza tag: vuoto");
        Map<String, Object> dirty = new HashMap<>();
        dirty.put("places", java.util.List.of(
                Map.of("kind", "FUTURE_KIND", "x", 1, "z", 2),
                Map.of("kind", "WOOD", "x", "sporco", "strength", 99.0)));
        SpatialMemory cleaned = SpatialMemory.fromMap(dirty);
        check(cleaned.placeCount() == 1
                && cleaned.places().get(0).strength() <= 1.0,
                "dati sporchi clampati, tipi futuri saltati");

        System.out.println("SpatialMemoryTest OK (" + checks + " controlli)");
    }
}
