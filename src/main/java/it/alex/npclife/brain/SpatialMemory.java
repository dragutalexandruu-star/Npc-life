package it.alex.npclife.brain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Memoria spaziale separata di un NPC (richiesta Alex 2026-12-19):
 * le strade prese e i posti dove ha trovato qualcosa da fare.
 *
 * <p>Due magazzini con tetto duro, distinti dalla memoria episodica
 * ({@link ExperienceMemory}, che resta proprietaria di episodi,
 * persone, abilita' e preferenze):</p>
 * <ul>
 *   <li><b>Luoghi tipizzati</b>: casa, letto, deposito/cassa, banco
 *       di lavoro, posto di mining (pietra/carbone/ferro), legno,
 *       cibo, acqua, pericolo, commercio, portale (cancello/porta).
 *       Ogni luogo ricorda posizione, cella in piedi da cui lo si usa
 *       davvero, dettaglio (quale risorsa), forza, successi,
 *       fallimenti, volte trovato vuoto, pericolo, stima risorsa
 *       rimasta, provenienza (vissuto/osservato/raccontato) e chi lo
 *       ha scoperto. Le decisioni tornano al posto noto migliore
 *       invece di cercare a caso; se arrivando e' vuoto, il ricordo
 *       si indebolisce e alla seconda volta si dimentica.</li>
 *   <li><b>Rotte percorse</b>: quando un viaggio tra due luoghi noti
 *       riesce, la strada davvero percorsa (briciole campionate
 *       durante il cammino, compresse in waypoint con i portali
 *       cancello/porta marcati) diventa una rotta con familiarita'
 *       crescente, riusata nei viaggi successivi e percorribile in
 *       entrambi i sensi. I fallimenti (incastro, timeout, meta'
 *       irraggiungibile) abbassano familiarita' e alzano il pericolo
 *       ricordato: quella strada si evita finche' esperienze buone
 *       non la riabilitano.</li>
 * </ul>
 *
 * <p>La stessa classe fa da <b>bacheca del campo</b> (tetti piu'
 * larghi): uno scopre un posto o una strada, lo scrive in bacheca,
 * i compagni lo imparano (forza scalata: raccontato vale meno di
 * vissuto) e lo usano nelle loro decisioni. Personale e bacheca
 * restano separati: la bacheca e' la conoscenza della comunita',
 * la memoria personale e' cio' che il singolo ha vissuto o imparato.</p>
 *
 * <p><b>Niente catch-up.</b> Il decadimento avanza solo con
 * {@link #advanceLivedDays(double)} (delta clampato a un giorno per
 * chiamata), invocato col tempo vissuto a chunk caricati. A chunk
 * scaricato nulla decade e nulla si impara.</p>
 *
 * <p><b>Performance.</b> Query solo ai confini decisionali (inizio
 * mining, ricerca cassa/letto, raccolta, scelta meta), mai per tick:
 * liste corte (tetti 48 luoghi / 24 rotte personali, 64/32 in
 * bacheca, max 8 waypoint per rotta), scansioni lineari banali.
 * La traccia del viaggio in corso e' transiente e cappata.</p>
 *
 * <p><b>Serializzazione.</b> {@link #toMap()} produce solo mappe,
 * liste e primitivi (contratto {@link BrainCodec}); {@link #fromMap}
 * tollera dati assenti/sporchi e riapplica tetti e clamp. Chiavi
 * nuove e distinte: mondi vecchi partono con memoria spaziale
 * vuota, un downgrade ignora i tag nuovi.</p>
 */
public final class SpatialMemory {

    /** Tipo di luogo: cosa ci si fa li', non solo dove sta. */
    public enum PlaceKind {
        HOME, BED, STORAGE, WORK, MINING, WOOD, FOOD, WATER,
        DANGER, TRADE, PORTAL, ANIMAL
    }

    /** Come si sa: vissuto vale piu' di raccontato. */
    public enum Source { LIVED, OBSERVED, TOLD }

    /** Dettagli risorsa stabili (detailCode dei luoghi MINING/WOOD/FOOD). */
    public static final int DETAIL_ANY = 0;
    public static final int DETAIL_LOG = 1;
    public static final int DETAIL_STONE = 2;
    public static final int DETAIL_COAL = 3;
    public static final int DETAIL_IRON = 4;
    public static final int DETAIL_CROP = 5;
    public static final int DETAIL_BERRY = 6;
    public static final int DETAIL_CHEST = 7;
    public static final int DETAIL_BENCH = 8;
    public static final int DETAIL_COOK = 9;
    public static final int DETAIL_GATE = 10;
    public static final int DETAIL_DOOR = 11;
    public static final int DETAIL_SHOP = 12;
    public static final int DETAIL_CAMP = 13;
    public static final int DETAIL_HAY = 14;
    public static final int DETAIL_CROSSING = 15;
    public static final int DETAIL_SHEEP = 16;
    public static final int DETAIL_WOOL = 17;

    /** Tetti duri. Personale 48/24, bacheca campo 64/32. */
    public record Caps(int places, int routes) {
        public Caps {
            places = BrainCodec.clampInt(places, 8, 96);
            routes = BrainCodec.clampInt(routes, 4, 48);
        }
        public static Caps personal() { return new Caps(48, 24); }
        public static Caps campBoard() { return new Caps(64, 32); }
    }

    /**
     * Luogo noto. {@code stand*} e' la cella in piedi validata da cui
     * lo si usa (davanti alla cassa, accanto al tronco): tornare li'
     * e' meta' del pathfinding gia' risolto. {@code discoverer} e'
     * la chiave di chi lo ha scoperto (UUID NPC o ""), per la
     * condivisione sociale e i dialoghi futuri.
     */
    public record Place(int id, PlaceKind kind, int x, int y, int z,
                        int standX, int standY, int standZ, boolean hasStand,
                        int detailCode, double strength, double lastVisitDay,
                        int successes, int failures, int emptyCount,
                        double danger, double resourceEstimate, boolean pinned,
                        Source source, String discoverer, int dimensionCode) {
        public int goalX() { return hasStand ? standX : x; }
        public int goalY() { return hasStand ? standY : y; }
        public int goalZ() { return hasStand ? standZ : z; }
    }

    /** Punto di passaggio di una rotta; portal = cancello/porta da aprire. */
    public record Waypoint(int x, int y, int z, boolean portal) {}

    /**
     * Strada percorsa con successo tra due luoghi noti (non orientata:
     * si riusa anche al ritorno, waypoint invertiti). Familiarita'
     * 0..1 cresce a ogni viaggio riuscito, crolla coi fallimenti.
     */
    public record Route(int fromId, int toId, List<Waypoint> waypoints,
                        double familiarity, int successes, int failures,
                        double danger, double lastUsedDay) {
        public Route {
            waypoints = waypoints == null ? List.of() : List.copyOf(waypoints);
        }
        public boolean connects(int a, int b) {
            return (fromId == a && toId == b) || (fromId == b && toId == a);
        }
        /** Waypoint nell'ordine di percorrenza da {@code from} a {@code to}. */
        public List<Waypoint> waypointsFrom(int from) {
            if (fromId == from) return waypoints;
            List<Waypoint> reversed = new ArrayList<>(waypoints.size());
            for (int i = waypoints.size() - 1; i >= 0; i--) reversed.add(waypoints.get(i));
            return reversed;
        }
    }

    private static final double FORGET_STRENGTH = 0.08;
    private static final int MAX_WAYPOINTS = 8;
    private static final int MAX_TRAIL_CRUMBS = 96;

    private final Caps caps;
    private double livedDay;
    private int nextId = 1;
    private final List<Place> places = new ArrayList<>();
    private final List<Route> routes = new ArrayList<>();

    // Traccia del viaggio in corso (transiente, mai in NBT).
    private int journeyFromId = -1;
    private int journeyToId = -1;
    private final List<Waypoint> trail = new ArrayList<>();

    public SpatialMemory() { this(Caps.personal()); }

    public SpatialMemory(Caps caps) {
        this.caps = caps == null ? Caps.personal() : caps;
    }

    public Caps caps() { return caps; }
    public double livedDay() { return livedDay; }
    public int placeCount() { return places.size(); }
    public int routeCount() { return routes.size(); }
    public List<Place> places() { return List.copyOf(places); }
    public List<Route> routes() { return List.copyOf(routes); }

    public int countOfKind(PlaceKind kind) {
        int n = 0;
        for (Place p : places) if (p.kind() == kind) n++;
        return n;
    }

    public Place placeById(int id) {
        for (Place p : places) if (p.id() == id) return p;
        return null;
    }

    // ---------- Tempo vissuto e decadimento ----------

    /**
     * Avanza i giorni vissuti e applica il decadimento (emivita:
     * risorse/cibo/acqua 7 giorni, pericolo 4, deposito/banco/
     * commercio 21, portale 30, casa/letto fissati mai; rotte:
     * familiarita' 21 giorni, pericolo 4). Delta clampato a [0,1]
     * giorno per chiamata: niente catch-up da tempo trascorso a
     * chunk scaricato.
     */
    public double advanceLivedDays(double deltaDays) {
        double delta = BrainCodec.clamp(deltaDays, 0.0, 1.0, 0.0);
        if (delta <= 0) return 0.0;
        livedDay += delta;
        for (int i = places.size() - 1; i >= 0; i--) {
            Place p = places.get(i);
            if (p.pinned()) continue;
            double halfLife = switch (p.kind()) {
                case HOME, BED -> Double.POSITIVE_INFINITY;
                case DANGER -> 4.0;
                case MINING, WOOD, FOOD, WATER, ANIMAL -> 7.0;
                case STORAGE, WORK, TRADE -> 21.0;
                case PORTAL -> 30.0;
            };
            double strength = Double.isInfinite(halfLife) ? p.strength()
                    : p.strength() * Math.pow(0.5, delta / halfLife);
            double danger = p.danger() * Math.pow(0.5, delta / 3.0);
            if (strength < FORGET_STRENGTH
                    || (p.kind() == PlaceKind.DANGER && danger < 0.05 && strength < 0.2)) {
                removePlaceAt(i);
            } else {
                places.set(i, copyPlace(p, strength, danger));
            }
        }
        for (int i = routes.size() - 1; i >= 0; i--) {
            Route r = routes.get(i);
            double familiarity = r.familiarity() * Math.pow(0.5, delta / 21.0);
            double danger = r.danger() * Math.pow(0.5, delta / 4.0);
            if (familiarity < 0.05 && r.successes() < 2) {
                routes.remove(i);
            } else {
                routes.set(i, new Route(r.fromId(), r.toId(), r.waypoints(),
                        familiarity, r.successes(), r.failures(), danger, r.lastUsedDay()));
            }
        }
        return delta;
    }

    private Place copyPlace(Place p, double strength, double danger) {
        return new Place(p.id(), p.kind(), p.x(), p.y(), p.z(),
                p.standX(), p.standY(), p.standZ(), p.hasStand(), p.detailCode(),
                strength, p.lastVisitDay(), p.successes(), p.failures(),
                p.emptyCount(), danger, p.resourceEstimate(), p.pinned(),
                p.source(), p.discoverer(), p.dimensionCode());
    }

    private void removePlaceAt(int index) {
        int id = places.get(index).id();
        places.remove(index);
        routes.removeIf(r -> r.fromId() == id || r.toId() == id);
    }

    // ---------- Luoghi: registrazione e aggiornamento ----------

    /** Raggio di fusione: un bosco/affioramento e' un'area, una cassa un punto. */
    private static double mergeRadiusSqr(PlaceKind kind) {
        return switch (kind) {
            case MINING, WOOD, FOOD, ANIMAL -> 36.0; // 6 blocchi: stessa area risorsa
            case DANGER, WATER -> 64.0;        // 8 blocchi: stessa zona
            case HOME, TRADE -> 100.0;         // 10 blocchi: stesso campo/negozio
            default -> 9.0;                    // 3 blocchi: cassa/letto/banco/portale
        };
    }

    /**
     * Ricorda/aggiorna un luogo vissuto. Luoghi vicini dello stesso
     * tipo+dettaglio si fondono (l'area di mining si sposta man mano
     * che si scava). Casa/letto sono fissati (non decadono finche'
     * esistono; se distrutti si invalidano con {@link #markGone}).
     * Ritorna il luogo risultante, o null se il tetto lo ha respinto
     * perche' troppo debole rispetto a cio' che gia' ricorda.
     */
    public Place rememberPlace(PlaceKind kind, int x, int y, int z,
                               int standX, int standY, int standZ, boolean hasStand,
                               int detailCode, boolean success, double danger,
                               double resourceEstimate, String discoverer) {
        return rememberPlace(kind, x, y, z, standX, standY, standZ, hasStand,
                detailCode, 0, success, danger, resourceEstimate, discoverer,
                Source.LIVED, success ? 0.75 : 0.35);
    }

    public Place rememberPlace(PlaceKind kind, int x, int y, int z,
                               int standX, int standY, int standZ, boolean hasStand,
                               int detailCode, int dimensionCode, boolean success,
                               double danger, double resourceEstimate,
                               String discoverer, Source source, double baseStrength) {
        PlaceKind k = kind == null ? PlaceKind.WORK : kind;
        String who = BrainCodec.sanitize(discoverer, 64);
        Source src = source == null ? Source.LIVED : source;
        double mergeSqr = mergeRadiusSqr(k);
        for (int i = 0; i < places.size(); i++) {
            Place p = places.get(i);
            if (p.kind() == k && p.detailCode() == detailCode
                    && p.dimensionCode() == dimensionCode
                    && distSqr(p.x(), p.z(), x, z) <= mergeSqr) {
                // Vissuto batte raccontato: la provenienza si aggiorna
                // solo verso il piu' diretto, mai il contrario.
                Source mergedSource = src.ordinal() < p.source().ordinal() ? src : p.source();
                Place updated = new Place(p.id(), k,
                        success ? x : p.x(), success ? y : p.y(), success ? z : p.z(),
                        hasStand ? standX : p.standX(), hasStand ? standY : p.standY(),
                        hasStand ? standZ : p.standZ(), hasStand || p.hasStand(),
                        detailCode,
                        success ? Math.min(1.0, Math.max(p.strength(), baseStrength) + 0.2)
                                : Math.max(0.0, p.strength() * 0.65),
                        livedDay,
                        p.successes() + (success ? 1 : 0),
                        p.failures() + (success ? 0 : 1),
                        success ? 0 : p.emptyCount(),
                        success ? Math.max(p.danger() * 0.6, BrainCodec.clamp01(danger))
                                : Math.max(p.danger(), BrainCodec.clamp01(danger)),
                        success ? BrainCodec.clamp(resourceEstimate, 0, 100000, 0)
                                : p.resourceEstimate(),
                        p.pinned() || k == PlaceKind.HOME || k == PlaceKind.BED,
                        mergedSource,
                        who.isEmpty() ? p.discoverer() : who, dimensionCode);
                places.set(i, updated);
                return updated;
            }
        }
        Place fresh = new Place(nextId++, k, x, y, z, standX, standY, standZ,
                hasStand, detailCode, BrainCodec.clamp(baseStrength, 0.05, 1.0, 0.5),
                livedDay, success ? 1 : 0, success ? 0 : 1, 0,
                BrainCodec.clamp01(danger),
                BrainCodec.clamp(resourceEstimate, 0, 100000, 0),
                k == PlaceKind.HOME || k == PlaceKind.BED, src, who, dimensionCode);
        if (places.size() >= caps.places()) {
            int weakest = weakestPlaceIndex();
            if (weakest < 0) return null;
            if (placeRetention(fresh) <= placeRetention(places.get(weakest))) return null;
            removePlaceAt(weakest);
        }
        places.add(fresh);
        return fresh;
    }

    /**
     * Risorsa trovata vuota/esaurita arrivando sul posto: forza
     * dimezzata e stima azzerata, alla seconda volta il luogo si
     * dimentica (e le sue rotte cadono). Ritorna true se cancellato.
     */
    public boolean markEmpty(PlaceKind kind, int x, int z, int detailCode) {
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < places.size(); i++) {
            Place p = places.get(i);
            if (p.kind() != kind || p.pinned()) continue;
            if (detailCode != DETAIL_ANY && p.detailCode() != detailCode) continue;
            double d = distSqr(p.x(), p.z(), x, z);
            if (d < bestDist && d <= 100.0) { bestDist = d; best = i; }
        }
        if (best < 0) return false;
        Place p = places.get(best);
        int empty = p.emptyCount() + 1;
        if (empty >= 2) {
            removePlaceAt(best);
            return true;
        }
        places.set(best, new Place(p.id(), p.kind(), p.x(), p.y(), p.z(),
                p.standX(), p.standY(), p.standZ(), p.hasStand(), p.detailCode(),
                p.strength() * 0.5, livedDay, p.successes(), p.failures() + 1,
                empty, p.danger(), 0.0, p.pinned(), p.source(), p.discoverer(),
                p.dimensionCode()));
        return false;
    }

    /** Posto cambiato/distrutto (cassa rimossa, letto rotto, cancello via):
     *  invalidazione immediata, anche se fissato. */
    public boolean markGone(int placeId) {
        for (int i = 0; i < places.size(); i++) {
            if (places.get(i).id() == placeId) {
                removePlaceAt(i);
                return true;
            }
        }
        return false;
    }

    /** Fallimento sul posto (irraggiungibile, incastro li'): si ricorda e si evita. */
    public void recordFailureAt(PlaceKind kind, int x, int y, int z, int detailCode) {
        rememberPlace(kind, x, y, z, x, y, z, false, detailCode,
                false, 0.25, 0.0, "");
    }

    /** Pericolo vissuto in un punto: luogo DANGER + contaminazione vicini. */
    public void recordDanger(int x, int y, int z, double severity, String discoverer) {
        double sev = BrainCodec.clamp01(severity);
        rememberPlace(PlaceKind.DANGER, x, y, z, x, y, z, false, DETAIL_ANY,
                true, sev, 0.0, discoverer);
        for (int i = 0; i < places.size(); i++) {
            Place p = places.get(i);
            if (p.kind() != PlaceKind.DANGER && distSqr(p.x(), p.z(), x, z) <= 64.0) {
                places.set(i, copyPlace(p, p.strength(),
                        Math.max(p.danger(), sev * 0.8)));
            }
        }
    }

    private double placeRetention(Place p) {
        double ageDays = Math.max(0.0, livedDay - p.lastVisitDay());
        return p.strength() * (1.0 + p.danger()) * Math.pow(0.5, ageDays / 30.0)
                * (p.pinned() ? 100.0 : 1.0);
    }

    private int weakestPlaceIndex() {
        int weakest = -1;
        double weakestScore = Double.MAX_VALUE;
        for (int i = 0; i < places.size(); i++) {
            if (places.get(i).pinned()) continue;
            double score = placeRetention(places.get(i));
            if (score < weakestScore) {
                weakestScore = score;
                weakest = i;
            }
        }
        return weakest;
    }

    // ---------- Luoghi: query per le decisioni ----------

    /**
     * Miglior posto noto di un tipo (dettaglio 0 = qualsiasi) entro
     * distanza: forza, stima risorsa, successi e familiarita' della
     * rotta da {@code fromPlaceId} (se noto) contro distanza,
     * pericolo, vuoti e fallimenti. Null se nessuno e' credibile
     * (forza &lt; 0,15 o punteggio negativo): meglio cercare che
     * inseguire un ricordo quasi svanito come fosse certezza.
     */
    public Place bestPlace(PlaceKind kind, int detailCode, int fromX, int fromZ,
                           double maxDistanceBlocks, int fromPlaceId) {
        Place best = null;
        double bestScore = 0.0;
        for (Place p : places) {
            if (p.kind() != kind) continue;
            if (detailCode != DETAIL_ANY && p.detailCode() != detailCode) continue;
            if (p.strength() < 0.15) continue;
            double d = Math.sqrt(distSqr(p.goalX(), p.goalZ(), fromX, fromZ));
            if (d > maxDistanceBlocks) continue;
            double score = p.strength() * 2.0
                    + Math.min(1.0, p.resourceEstimate() / 24.0) * 0.6
                    + Math.min(5, p.successes()) * 0.06
                    - p.danger() * 1.6
                    - p.emptyCount() * 0.3
                    - Math.min(4, p.failures()) * 0.12
                    - Math.log1p(d / 16.0) * 0.35;
            if (fromPlaceId > 0 && fromPlaceId != p.id()) {
                Route route = routeBetween(fromPlaceId, p.id());
                if (route != null) {
                    score += route.familiarity() * 0.7 - route.danger() * 0.8;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    public Place bestPlace(PlaceKind kind, int detailCode, int fromX, int fromZ,
                           double maxDistanceBlocks) {
        return bestPlace(kind, detailCode, fromX, fromZ, maxDistanceBlocks, -1);
    }

    /** Luoghi di un tipo, dal piu' forte: per raccolta/condivisione/debug. */
    public List<Place> placesOfKind(PlaceKind kind) {
        List<Place> out = new ArrayList<>();
        for (Place p : places) if (p.kind() == kind) out.add(p);
        out.sort(Comparator.comparingDouble(Place::strength).reversed());
        return out;
    }

    /** Luogo noto piu' vicino a un punto (per ancorare partenze/arrivi). */
    public Place nearestPlace(int x, int z, double maxDistanceBlocks) {
        Place best = null;
        double bestDist = maxDistanceBlocks * maxDistanceBlocks;
        for (Place p : places) {
            double d = distSqr(p.goalX(), p.goalZ(), x, z);
            if (d <= bestDist) { bestDist = d; best = p; }
        }
        return best;
    }

    /** Pericolo ricordato in un punto, 0..1 (luoghi DANGER + contaminati). */
    public double dangerAt(int x, int z, double radiusBlocks) {
        double radius = Math.max(1.0, radiusBlocks);
        double danger = 0.0;
        for (Place p : places) {
            if (p.danger() <= 0.0) continue;
            double d = Math.sqrt(distSqr(p.x(), p.z(), x, z));
            if (d > radius) continue;
            double proximity = 1.0 - d / radius;
            danger = Math.max(danger,
                    p.danger() * Math.max(0.3, p.strength()) * (0.4 + 0.6 * proximity));
        }
        return BrainCodec.clamp01(danger);
    }

    // ---------- Rotte: traccia, commit, riuso, fallimenti ----------

    public Route routeBetween(int a, int b) {
        if (a <= 0 || b <= 0 || a == b) return null;
        for (Route r : routes) if (r.connects(a, b)) return r;
        return null;
    }

    /** Rotta nota verso un luogo da un altro, se abbastanza familiare da riusare. */
    public Route reusableRoute(int fromId, int toId, double minFamiliarity) {
        Route route = routeBetween(fromId, toId);
        if (route == null || route.familiarity() < minFamiliarity
                || route.waypoints().isEmpty()) return null;
        return route;
    }

    /**
     * Inizia a tracciare un viaggio tra due luoghi noti (-1 = ancoraggio
     * ignoto: la traccia si scarta a fine viaggio, niente rotte fantasma).
     */
    public void beginJourney(int fromPlaceId, int toPlaceId, int x, int y, int z) {
        journeyFromId = fromPlaceId;
        journeyToId = toPlaceId;
        trail.clear();
        trail.add(new Waypoint(x, y, z, false));
    }

    public boolean journeyActive() { return journeyFromId > 0 || journeyToId > 0; }
    public int journeyFromId() { return journeyFromId; }
    public int journeyToId() { return journeyToId; }

    /** Aggiorna la destinazione del viaggio in corso (meta' chiarita in cammino). */
    public void retargetJourney(int toPlaceId) {
        if (journeyActive()) journeyToId = toPlaceId;
    }

    /**
     * Briciola di strada: campionata dal chiamante quando l'NPC si e'
     * spostato abbastanza; qui si tiene solo se dista almeno ~3,5
     * blocchi dall'ultima (i portali entrano sempre: sono i punti
     * che contano). Tetto duro sulla traccia transiente.
     */
    public void addTrailPoint(int x, int y, int z, boolean portal) {
        if (!journeyActive()) return;
        if (trail.size() >= MAX_TRAIL_CRUMBS) {
            // Viaggio lungo (carovana): dimezza le briciole non-portale
            // invece di smettere di ricordare la seconda meta' di strada.
            for (int i = trail.size() - 2; i >= 1; i -= 2) {
                if (!trail.get(i).portal()) trail.remove(i);
            }
            if (trail.size() >= MAX_TRAIL_CRUMBS) return;
        }
        Waypoint last = trail.get(trail.size() - 1);
        double d2 = distSqr(last.x(), last.z(), x, z);
        if (portal) {
            if (d2 <= 2.25 && last.portal()) return; // stesso portale, una volta
            trail.add(new Waypoint(x, y, z, true));
        } else if (d2 >= 12.25) {
            trail.add(new Waypoint(x, y, z, false));
        }
    }

    /**
     * Chiude il viaggio: successo = la strada percorsa diventa rotta
     * (o rinforza quella nota, waypoint aggiornati all'ultimo
     * percorso vero); fallimento = familiarita' giu', pericolo su,
     * la strada si evita. Ritorna la rotta aggiornata o null.
     */
    public Route finishJourney(boolean success) {
        int from = journeyFromId;
        int to = journeyToId;
        List<Waypoint> crumbs = new ArrayList<>(trail);
        journeyFromId = -1;
        journeyToId = -1;
        trail.clear();
        if (from <= 0 || to <= 0 || from == to) return null;
        if (placeById(from) == null || placeById(to) == null) return null;
        Route existing = routeBetween(from, to);
        if (!success) {
            if (existing == null) {
                // Fallimento senza rotta nota: si ricorda come strada
                // cattiva senza waypoint (niente da riusare, da evitare).
                return storeRoute(new Route(from, to, List.of(), 0.1,
                        0, 1, 0.5, livedDay));
            }
            return storeRoute(new Route(existing.fromId(), existing.toId(),
                    existing.waypoints(),
                    Math.max(0.0, existing.familiarity() * 0.55),
                    existing.successes(), existing.failures() + 1,
                    Math.min(1.0, existing.danger() + 0.35), livedDay));
        }
        List<Waypoint> waypoints = compressTrail(crumbs, from, to);
        if (existing == null) {
            return storeRoute(new Route(from, to, waypoints, 0.45,
                    1, 0, 0.0, livedDay));
        }
        // Orientamento coerente con la rotta esistente.
        List<Waypoint> oriented = existing.fromId() == from
                ? waypoints : reversed(waypoints);
        return storeRoute(new Route(existing.fromId(), existing.toId(), oriented,
                Math.min(1.0, existing.familiarity() + 0.25),
                existing.successes() + 1, existing.failures(),
                existing.danger() * 0.5, livedDay));
    }

    public void cancelJourney() {
        journeyFromId = -1;
        journeyToId = -1;
        trail.clear();
    }

    private Route storeRoute(Route route) {
        for (int i = 0; i < routes.size(); i++) {
            if (routes.get(i).connects(route.fromId(), route.toId())) {
                routes.set(i, route);
                return route;
            }
        }
        if (routes.size() >= caps.routes()) {
            int weakest = -1;
            double weakestScore = Double.MAX_VALUE;
            for (int i = 0; i < routes.size(); i++) {
                Route r = routes.get(i);
                double score = r.familiarity() + Math.min(5, r.successes()) * 0.1
                        - r.danger();
                if (score < weakestScore) { weakestScore = score; weakest = i; }
            }
            if (weakest < 0) return null;
            double freshScore = route.familiarity()
                    + Math.min(5, route.successes()) * 0.1 - route.danger();
            if (freshScore <= weakestScore && route.successes() == 0) return null;
            routes.remove(weakest);
        }
        routes.add(route);
        return route;
    }

    /**
     * Comprime le briciole in waypoint riusabili: portali sempre,
     * cambi di direzione netti e punti ogni ~12 blocchi; estremi
     * vicino ai luoghi esclusi (li' comanda il pathfinding locale).
     * Tetto 8: cadono prima i punti non-portale in mezzo.
     */
    private List<Waypoint> compressTrail(List<Waypoint> crumbs, int fromId, int toId) {
        Place from = placeById(fromId);
        Place to = placeById(toId);
        List<Waypoint> kept = new ArrayList<>();
        Waypoint lastKept = null;
        for (int i = 0; i < crumbs.size(); i++) {
            Waypoint c = crumbs.get(i);
            if (from != null && distSqr(c.x(), c.z(), from.goalX(), from.goalZ()) <= 9.0
                    && !c.portal()) continue;
            if (to != null && distSqr(c.x(), c.z(), to.goalX(), to.goalZ()) <= 9.0
                    && !c.portal()) continue;
            if (lastKept == null) {
                kept.add(c);
                lastKept = c;
                continue;
            }
            double spacing = Math.sqrt(distSqr(lastKept.x(), lastKept.z(), c.x(), c.z()));
            boolean turn = false;
            if (i + 1 < crumbs.size() && spacing >= 4.0) {
                Waypoint next = crumbs.get(i + 1);
                double ax = c.x() - lastKept.x(), az = c.z() - lastKept.z();
                double bx = next.x() - c.x(), bz = next.z() - c.z();
                double la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
                if (la > 0 && lb > 0) {
                    double cos = (ax * bx + az * bz) / (la * lb);
                    turn = cos < 0.64; // svolta oltre ~50 gradi
                }
            }
            if (c.portal() || spacing >= 12.0 || turn) {
                kept.add(c);
                lastKept = c;
            }
        }
        while (kept.size() > MAX_WAYPOINTS) {
            int drop = -1;
            for (int i = 1; i < kept.size() - 1; i++) {
                if (!kept.get(i).portal()) { drop = i; break; }
            }
            if (drop < 0) drop = kept.size() / 2;
            kept.remove(drop);
        }
        return kept;
    }

    private static List<Waypoint> reversed(List<Waypoint> waypoints) {
        List<Waypoint> out = new ArrayList<>(waypoints.size());
        for (int i = waypoints.size() - 1; i >= 0; i--) out.add(waypoints.get(i));
        return out;
    }

    // ---------- Condivisione sociale (bacheca <-> personale) ----------

    /** Luoghi condivisibili: niente letto/casa personali in bacheca. */
    public List<Place> exportShareable(int maxPlaces) {
        List<Place> out = new ArrayList<>();
        for (Place p : places) {
            if (p.kind() == PlaceKind.BED || p.kind() == PlaceKind.HOME) continue;
            if (p.strength() < 0.25) continue;
            out.add(p);
        }
        out.sort(Comparator.comparingDouble(Place::strength).reversed());
        return out.size() <= maxPlaces ? out : new ArrayList<>(out.subList(0, maxPlaces));
    }

    /**
     * Impara un luogo da un compagno/bacheca: forza scalata (0,6:
     * raccontato), provenienza TOLD se non l'ha gia' vissuto.
     * Ritorna true se e' conoscenza nuova o sensibilmente rafforzata.
     */
    public boolean importShared(Place other, String tellerKey) {
        if (other == null || other.kind() == PlaceKind.BED) return false;
        Place before = null;
        for (Place p : places) {
            if (p.kind() == other.kind() && p.detailCode() == other.detailCode()
                    && distSqr(p.x(), p.z(), other.x(), other.z())
                            <= mergeRadiusSqr(other.kind())) {
                before = p;
                break;
            }
        }
        double scaled = Math.max(0.2, other.strength() * 0.6);
        Place learned = rememberPlace(other.kind(), other.x(), other.y(), other.z(),
                other.standX(), other.standY(), other.standZ(), other.hasStand(),
                other.detailCode(), other.dimensionCode(), true,
                other.danger(), other.resourceEstimate(),
                other.discoverer().isEmpty() ? tellerKey : other.discoverer(),
                Source.TOLD, scaled);
        if (learned == null) return false;
        // Imparare da racconti non conta come successo vissuto.
        for (int i = 0; i < places.size(); i++) {
            if (places.get(i).id() == learned.id()) {
                Place p = places.get(i);
                places.set(i, new Place(p.id(), p.kind(), p.x(), p.y(), p.z(),
                        p.standX(), p.standY(), p.standZ(), p.hasStand(),
                        p.detailCode(),
                        before == null ? Math.min(p.strength(), scaled + 0.1)
                                : Math.max(before.strength(),
                                        Math.min(p.strength(), scaled + 0.15)),
                        p.lastVisitDay(),
                        before == null ? 0 : before.successes(),
                        before == null ? 0 : before.failures(),
                        before == null ? 0 : before.emptyCount(),
                        Math.max(p.danger(), other.danger()),
                        Math.max(p.resourceEstimate(), other.resourceEstimate()),
                        p.pinned(), p.source(), p.discoverer(), p.dimensionCode()));
                break;
            }
        }
        return before == null;
    }

    /** Rotte condivisibili verso/dai luoghi esportati (id locali del mittente). */
    public List<Route> exportRoutes() {
        return List.copyOf(routes);
    }

    /**
     * Importa una rotta imparata da un compagno/bacheca (endpoint gia'
     * tradotti negli id locali): familiarita' scalata, mai sopra quella
     * di chi l'ha percorsa davvero.
     */
    public Route importRoute(int fromId, int toId, List<Waypoint> waypoints,
                             double familiarity) {
        if (fromId <= 0 || toId <= 0 || fromId == toId) return null;
        if (placeById(fromId) == null || placeById(toId) == null) return null;
        Route existing = routeBetween(fromId, toId);
        double scaled = BrainCodec.clamp01(familiarity * 0.7);
        List<Waypoint> wp = waypoints == null ? List.of()
                : waypoints.subList(0, Math.min(MAX_WAYPOINTS, waypoints.size()));
        if (existing == null) {
            return storeRoute(new Route(fromId, toId, wp,
                    Math.max(0.15, scaled), 0, 0, 0.0, livedDay));
        }
        if (scaled <= existing.familiarity()) return existing;
        List<Waypoint> oriented = existing.fromId() == fromId ? wp : reversed(wp);
        return storeRoute(new Route(existing.fromId(), existing.toId(),
                oriented.isEmpty() ? existing.waypoints() : oriented,
                scaled, existing.successes(), existing.failures(),
                existing.danger(), livedDay));
    }

    /** Fallimento di una rotta nota fuori da un viaggio tracciato. */
    public void recordRouteFailure(int fromId, int toId) {
        Route existing = routeBetween(fromId, toId);
        if (existing == null) return;
        storeRoute(new Route(existing.fromId(), existing.toId(),
                existing.waypoints(),
                Math.max(0.0, existing.familiarity() * 0.55),
                existing.successes(), existing.failures() + 1,
                Math.min(1.0, existing.danger() + 0.35), livedDay));
    }

    // ---------- Serializzazione primitiva ----------

    public Map<String, Object> toMap() {
        Map<String, Object> map = BrainCodec.newMap();
        map.put("version", 1);
        map.put("livedDay", livedDay);
        map.put("nextId", nextId);
        Map<String, Object> capsMap = BrainCodec.newMap();
        capsMap.put("places", caps.places());
        capsMap.put("routes", caps.routes());
        map.put("caps", capsMap);

        List<Object> placeList = new ArrayList<>();
        for (Place p : places) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("id", p.id());
            m.put("kind", p.kind().name());
            m.put("x", p.x()); m.put("y", p.y()); m.put("z", p.z());
            m.put("sx", p.standX()); m.put("sy", p.standY()); m.put("sz", p.standZ());
            m.put("hasStand", p.hasStand());
            m.put("detail", p.detailCode());
            m.put("strength", p.strength());
            m.put("lastVisit", p.lastVisitDay());
            m.put("successes", p.successes());
            m.put("failures", p.failures());
            m.put("empty", p.emptyCount());
            m.put("danger", p.danger());
            m.put("resource", p.resourceEstimate());
            m.put("pinned", p.pinned());
            m.put("source", p.source().name());
            m.put("discoverer", p.discoverer());
            m.put("dim", p.dimensionCode());
            placeList.add(m);
        }
        map.put("places", placeList);

        List<Object> routeList = new ArrayList<>();
        for (Route r : routes) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("from", r.fromId());
            m.put("to", r.toId());
            m.put("familiarity", r.familiarity());
            m.put("successes", r.successes());
            m.put("failures", r.failures());
            m.put("danger", r.danger());
            m.put("lastUsed", r.lastUsedDay());
            List<Object> wpList = new ArrayList<>();
            for (Waypoint w : r.waypoints()) {
                Map<String, Object> wm = BrainCodec.newMap();
                wm.put("x", w.x()); wm.put("y", w.y()); wm.put("z", w.z());
                wm.put("portal", w.portal());
                wpList.add(wm);
            }
            m.put("waypoints", wpList);
            routeList.add(m);
        }
        map.put("routes", routeList);
        return map;
    }

    public static SpatialMemory fromMap(Map<String, Object> map) {
        return fromMap(map, null);
    }

    /** {@code forcedCaps} non null vince sui tetti salvati (bacheca campo). */
    public static SpatialMemory fromMap(Map<String, Object> map, Caps forcedCaps) {
        Map<String, Object> capsMap = BrainCodec.getMap(map, "caps");
        Caps caps = forcedCaps != null ? forcedCaps : new Caps(
                BrainCodec.getInt(capsMap, "places", 48),
                BrainCodec.getInt(capsMap, "routes", 24));
        SpatialMemory memory = new SpatialMemory(caps);
        if (map == null || map.isEmpty()) return memory;
        memory.livedDay = BrainCodec.clamp(
                BrainCodec.getDouble(map, "livedDay", 0), 0, 1_000_000, 0);
        int maxId = 0;
        for (Map<String, Object> m : BrainCodec.getMapList(map, "places")) {
            if (memory.places.size() >= caps.places()) break;
            PlaceKind kind = parseEnum(PlaceKind.class,
                    BrainCodec.getString(m, "kind", ""), null);
            if (kind == null) continue; // tipo ignoto (versione futura): salta
            int id = BrainCodec.getInt(m, "id", 0);
            if (id <= 0 || memory.placeById(id) != null) id = ++maxId;
            maxId = Math.max(maxId, id);
            boolean pinned = BrainCodec.getBoolean(m, "pinned", false)
                    || kind == PlaceKind.HOME || kind == PlaceKind.BED;
            memory.places.add(new Place(id, kind,
                    BrainCodec.getInt(m, "x", 0), BrainCodec.getInt(m, "y", 0),
                    BrainCodec.getInt(m, "z", 0),
                    BrainCodec.getInt(m, "sx", 0), BrainCodec.getInt(m, "sy", 0),
                    BrainCodec.getInt(m, "sz", 0),
                    BrainCodec.getBoolean(m, "hasStand", false),
                    BrainCodec.getInt(m, "detail", 0),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "strength", 0.5), 0, 1, 0.5),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "lastVisit", 0), 0, 1_000_000, 0),
                    Math.max(0, BrainCodec.getInt(m, "successes", 0)),
                    Math.max(0, BrainCodec.getInt(m, "failures", 0)),
                    Math.max(0, BrainCodec.getInt(m, "empty", 0)),
                    BrainCodec.clamp01(BrainCodec.getDouble(m, "danger", 0)),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "resource", 0), 0, 100000, 0),
                    pinned,
                    parseEnum(Source.class, BrainCodec.getString(m, "source", ""),
                            Source.LIVED),
                    BrainCodec.sanitize(BrainCodec.getString(m, "discoverer", ""), 64),
                    BrainCodec.getInt(m, "dim", 0)));
        }
        memory.nextId = Math.max(maxId + 1,
                BrainCodec.clampInt(BrainCodec.getInt(map, "nextId", maxId + 1),
                        maxId + 1, 1_000_000));
        for (Map<String, Object> m : BrainCodec.getMapList(map, "routes")) {
            if (memory.routes.size() >= caps.routes()) break;
            int from = BrainCodec.getInt(m, "from", 0);
            int to = BrainCodec.getInt(m, "to", 0);
            if (from == to || memory.placeById(from) == null
                    || memory.placeById(to) == null) continue;
            if (memory.routeBetween(from, to) != null) continue;
            List<Waypoint> waypoints = new ArrayList<>();
            for (Map<String, Object> wm : BrainCodec.getMapList(m, "waypoints")) {
                if (waypoints.size() >= MAX_WAYPOINTS) break;
                waypoints.add(new Waypoint(
                        BrainCodec.getInt(wm, "x", 0), BrainCodec.getInt(wm, "y", 0),
                        BrainCodec.getInt(wm, "z", 0),
                        BrainCodec.getBoolean(wm, "portal", false)));
            }
            memory.routes.add(new Route(from, to, waypoints,
                    BrainCodec.clamp01(BrainCodec.getDouble(m, "familiarity", 0)),
                    Math.max(0, BrainCodec.getInt(m, "successes", 0)),
                    Math.max(0, BrainCodec.getInt(m, "failures", 0)),
                    BrainCodec.clamp01(BrainCodec.getDouble(m, "danger", 0)),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "lastUsed", 0), 0, 1_000_000, 0)));
        }
        return memory;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return fallback;
        }
    }

    private static double distSqr(int x1, int z1, int x2, int z2) {
        double dx = (double) x1 - x2;
        double dz = (double) z1 - z2;
        return dx * dx + dz * dz;
    }

    /** Riassunto debug compatto: conteggi per tipo + rotte. */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("luoghi=").append(places.size())
          .append(" rotte=").append(routes.size());
        for (PlaceKind kind : PlaceKind.values()) {
            int n = countOfKind(kind);
            if (n > 0) sb.append(' ').append(kind.name().toLowerCase()).append('=').append(n);
        }
        return sb.toString();
    }
}
