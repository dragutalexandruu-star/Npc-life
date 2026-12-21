package it.alex.npclife.objective;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Blueprint + work order di costruzione graduale (ricerca 03, giro 5/C).
 *
 * Logica pura, zero import Minecraft: l'adapter nel mondo traduce
 * BlockState/item in chiavi stringa stabili (es. "minecraft:oak_planks",
 * con proprieta' se servono: "minecraft:oak_door[half=lower]") e fornisce
 * una fotografia delle celle del lotto. Qui stanno le regole che non
 * devono dipendere dal mondo:
 *
 * - blueprint immutabile: celle relative classificate per fase, costo
 *   materiale esplicito per cella (porta/letto = 1 item su 2 celle: la
 *   seconda cella costa 0), ancore semantiche (porta, letto, cassa...);
 * - ordine deterministico: fase, poi dal basso, poi riga/colonna; mai
 *   decorazioni fragili prima del supporto;
 * - diff blueprint/mondo anti-griefing: si posa solo su aria, piante
 *   sostituibili naturali o blocchi propri; artificiale estraneo, block
 *   entity, fluido o cella sconosciuta (chunk non caricato) = bloccato
 *   con motivo, mai demolito/"corretto";
 * - work order persistibile (encode/decode in una stringa per NBT):
 *   progresso, celle bloccate, tentativi; le prenotazioni di cella
 *   (claim con scadenza) sono transienti e non si salvano: al reload il
 *   diff ri-sincronizza il progresso dal mondo vero (auto-riparante);
 * - materiali dal diff, non dal totale: bucket per fase e mancanti
 *   calcolati sulle sole celle ancora da fare.
 *
 * Contratto per l'integratore: ogni blocco posato deve rispondere a
 * ordine + cella + materiale prenotato; auditOutside() deve dare 0
 * (impalcature temporanee registrate a parte, fuori da questo conteggio).
 */
public final class Blueprint {

    /** Fasi di cantiere in ordine di esecuzione (adattate da MineColonies). */
    public enum Phase { CLEAR, FOUNDATION, SOLID, WEAK, FUNCTIONAL, DECORATE }

    /** Rotazione dell'impronta, vista dall'alto (+x est, +z sud). */
    public enum Rotation { NONE, CW90, CW180, CW270 }

    /** Posizione intera: relativa al blueprint o assoluta nel mondo. */
    public record Pos(int x, int y, int z) {
        public Pos plus(Pos other) {
            return new Pos(x + other.x, y + other.y, z + other.z);
        }
        public Pos below() { return new Pos(x, y - 1, z); }
        public long distSqr(Pos other) {
            long dx = (long) x - other.x, dy = (long) y - other.y, dz = (long) z - other.z;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    /**
     * Una cella del progetto finito.
     *
     * @param stateKey       stato obiettivo (chiave adapter, con proprieta')
     * @param materialKey    item pagato alla posa ("" se materialCost == 0,
     *                       es. meta' superiore di porta/letto, lastra pari)
     * @param materialCost   quanti item consuma QUESTA cella
     * @param optional       se manca il materiale si puo' saltare senza
     *                       bloccare il completamento (torcia, giaciglio)
     * @param needsSupportBelow fragile: posa solo con supporto vero sotto
     * @param anchorRole     ruolo semantico ("door", "bed_head", "chest",
     *                       "bench"...) o "" se cella ordinaria
     */
    public record Cell(int dx, int dy, int dz, String stateKey, String materialKey,
                       int materialCost, Phase phase, boolean optional,
                       boolean needsSupportBelow, String anchorRole) {
        public Cell {
            Objects.requireNonNull(stateKey, "stateKey");
            Objects.requireNonNull(phase, "phase");
            materialKey = materialKey == null ? "" : materialKey;
            anchorRole = anchorRole == null ? "" : anchorRole;
            if (stateKey.isBlank()) throw new IllegalArgumentException("stateKey vuota");
            if (materialCost < 0) throw new IllegalArgumentException("materialCost < 0");
            if (materialCost > 0 && materialKey.isBlank())
                throw new IllegalArgumentException("costo senza materialKey: " + stateKey);
        }
        public Pos relative() { return new Pos(dx, dy, dz); }
        /** Cella ordinaria obbligatoria, costo 1 dell'item omonimo. */
        public static Cell of(int dx, int dy, int dz, String stateKey, Phase phase) {
            return new Cell(dx, dy, dz, stateKey, stateKey, 1, phase, false, false, "");
        }
    }

    /** Classificazione adapter della cella attuale nel mondo. */
    public enum WorldKind {
        AIR, REPLACEABLE_NATURAL, NATURAL_SOLID, OWN,
        FOREIGN_ARTIFICIAL, BLOCK_ENTITY, FLUID, UNKNOWN
    }

    /** Fotografia di una cella del mondo (stateKey "" se aria/sconosciuta). */
    public record WorldCell(String stateKey, WorldKind kind) {
        public WorldCell {
            stateKey = stateKey == null ? "" : stateKey;
            Objects.requireNonNull(kind, "kind");
        }
        public static WorldCell air() { return new WorldCell("", WorldKind.AIR); }
        public static WorldCell unknown() { return new WorldCell("", WorldKind.UNKNOWN); }
    }

    /** Decisione anti-griefing per una cella del diff. */
    public enum Decision {
        DONE, PLACE, REPLACE_ALLOWED, BLOCKED_FOREIGN,
        BLOCKED_FLUID, BLOCKED_UNKNOWN, BLOCKED_SUPPORT, BLOCKED_TERRAIN
    }

    /** Esito diff: indici in cells(), decisioni per cella, progresso 0..1. */
    public record Diff(List<Integer> done, List<Integer> todo, List<Integer> blocked,
                       Map<Integer, Decision> decisions, double requiredProgress) {}

    /** Ingombro nel mondo (min/max inclusi), per lotti esclusivi e buffer. */
    public record Bounds(Pos min, Pos max) {
        public boolean overlaps(Bounds other, int buffer) {
            return min.x - buffer <= other.max.x && other.min.x - buffer <= max.x
                    && min.y - buffer <= other.max.y && other.min.y - buffer <= max.y
                    && min.z - buffer <= other.max.z && other.min.z - buffer <= max.z;
        }
        public boolean contains(Pos pos) {
            return pos.x >= min.x && pos.x <= max.x && pos.y >= min.y && pos.y <= max.y
                    && pos.z >= min.z && pos.z <= max.z;
        }
    }

    /** Prenotazione materiali: riservati dai disponibili + mancanti veri. */
    public record Reservation(Map<String, Integer> reserved, Map<String, Integer> missing) {
        public boolean complete() { return missing.isEmpty(); }
    }

    private final String id;
    private final int version;
    private final int sizeX, sizeY, sizeZ;
    private final List<Cell> cells;
    private final Map<String, Pos> anchors;

    public Blueprint(String id, int version, int sizeX, int sizeY, int sizeZ,
                     List<Cell> cells) {
        this(id, version, sizeX, sizeY, sizeZ, cells, Map.of());
    }

    public Blueprint(String id, int version, int sizeX, int sizeY, int sizeZ,
                     List<Cell> cells, Map<String, Pos> extraAnchors) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("id vuoto");
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0)
            throw new IllegalArgumentException("dimensioni non positive");
        Objects.requireNonNull(cells, "cells");
        if (cells.isEmpty()) throw new IllegalArgumentException("blueprint senza celle");
        this.id = id;
        this.version = version;
        this.sizeX = sizeX; this.sizeY = sizeY; this.sizeZ = sizeZ;
        List<Cell> sorted = new ArrayList<>(cells);
        // Ordine canonico stabile: gli indici del work order si riferiscono
        // a questa lista; cambiare celle = nuova version del blueprint.
        sorted.sort(Comparator.comparingInt((Cell c) -> c.phase().ordinal())
                .thenComparingInt(Cell::dy).thenComparingInt(Cell::dz)
                .thenComparingInt(Cell::dx));
        Set<Pos> seen = new TreeSet<>(Comparator.comparingInt(Pos::x)
                .thenComparingInt(Pos::y).thenComparingInt(Pos::z));
        Map<String, Pos> foundAnchors = new LinkedHashMap<>();
        for (Cell cell : sorted) {
            if (cell.dx < 0 || cell.dx >= sizeX || cell.dy < 0 || cell.dy >= sizeY
                    || cell.dz < 0 || cell.dz >= sizeZ)
                throw new IllegalArgumentException("cella fuori impronta: " + cell);
            if (!seen.add(cell.relative()))
                throw new IllegalArgumentException("cella duplicata: " + cell.relative());
            if (!cell.anchorRole.isEmpty()
                    && foundAnchors.putIfAbsent(cell.anchorRole, cell.relative()) != null)
                throw new IllegalArgumentException("ancora duplicata: " + cell.anchorRole);
        }
        if (extraAnchors != null) {
            for (Map.Entry<String, Pos> e : extraAnchors.entrySet()) {
                Pos p = Objects.requireNonNull(e.getValue(), "ancora " + e.getKey());
                if (p.x < 0 || p.x >= sizeX || p.y < 0 || p.y >= sizeY
                        || p.z < 0 || p.z >= sizeZ)
                    throw new IllegalArgumentException("ancora fuori impronta: " + e.getKey());
                if (foundAnchors.putIfAbsent(e.getKey(), p) != null)
                    throw new IllegalArgumentException("ancora duplicata: " + e.getKey());
            }
        }
        this.cells = List.copyOf(sorted);
        this.anchors = Map.copyOf(foundAnchors);
    }

    public String id() { return id; }
    public int version() { return version; }
    public int sizeX() { return sizeX; }
    public int sizeY() { return sizeY; }
    public int sizeZ() { return sizeZ; }
    public List<Cell> cells() { return cells; }
    public Map<String, Pos> anchors() { return anchors; }

    /**
     * Problemi di progetto rilevabili senza mondo (vuoto = sano).
     * Regola ricerca 03: mai fragili appese a celle che il blueprint non
     * costruisce (loop di posa Structurize #427); a dy==0 il supporto e'
     * il terreno/fondazione e lo verifica il diff nel mondo.
     */
    public List<String> validate() {
        List<String> problems = new ArrayList<>();
        Set<Pos> positions = new TreeSet<>(Comparator.comparingInt(Pos::x)
                .thenComparingInt(Pos::y).thenComparingInt(Pos::z));
        for (Cell c : cells) positions.add(c.relative());
        for (Cell c : cells) {
            if (c.needsSupportBelow && c.dy > 0
                    && !positions.contains(c.relative().below()))
                problems.add("fragile senza supporto nel blueprint: " + c.relative()
                        + " " + c.stateKey);
        }
        return problems;
    }

    /** Dimensioni dell'impronta dopo rotazione (mirror non le cambia). */
    public Pos rotatedSize(Rotation rotation) {
        return switch (rotation) {
            case NONE, CW180 -> new Pos(sizeX, sizeY, sizeZ);
            case CW90, CW270 -> new Pos(sizeZ, sizeY, sizeX);
        };
    }

    /** Coordinata relativa trasformata (mirror sull'asse x, poi rotazione). */
    public Pos transform(Pos relative, Rotation rotation, boolean mirror) {
        int x = mirror ? sizeX - 1 - relative.x : relative.x;
        int z = relative.z;
        return switch (rotation) {
            case NONE -> new Pos(x, relative.y, z);
            case CW90 -> new Pos(sizeZ - 1 - z, relative.y, x);
            case CW180 -> new Pos(sizeX - 1 - x, relative.y, sizeZ - 1 - z);
            case CW270 -> new Pos(z, relative.y, sizeX - 1 - x);
        };
    }

    public Pos worldPos(Cell cell, Pos origin, Rotation rotation, boolean mirror) {
        return origin.plus(transform(cell.relative(), rotation, mirror));
    }

    /** Posizione mondo di un'ancora, o null se il ruolo non esiste. */
    public Pos anchorWorld(String role, Pos origin, Rotation rotation, boolean mirror) {
        Pos relative = anchors.get(role);
        return relative == null ? null : origin.plus(transform(relative, rotation, mirror));
    }

    public Bounds bounds(Pos origin, Rotation rotation, boolean mirror) {
        Pos size = rotatedSize(rotation);
        return new Bounds(origin, new Pos(origin.x + size.x - 1,
                origin.y + size.y - 1, origin.z + size.z - 1));
    }

    /** Conto materiali totale del progetto finito. */
    public Map<String, Integer> materials() {
        return materialsOf(cells);
    }

    /** Bucket materiali di una fase (richiesta prima di iniziarla). */
    public Map<String, Integer> materials(Phase phase) {
        List<Cell> inPhase = new ArrayList<>();
        for (Cell c : cells) if (c.phase == phase) inPhase.add(c);
        return materialsOf(inPhase);
    }

    private static Map<String, Integer> materialsOf(Collection<Cell> subset) {
        Map<String, Integer> total = new TreeMap<>();
        for (Cell c : subset) {
            if (c.materialCost > 0) total.merge(c.materialKey, c.materialCost, Integer::sum);
        }
        return total;
    }

    /**
     * Decisione per una cella: cuore anti-griefing. In dubbio non si
     * tocca: artificiale estraneo e block entity restano, il fluido si
     * aggira con un altro lotto, l'ignoto (chunk scarico) aspetta.
     */
    public static Decision decide(Cell cell, WorldCell world, boolean supportPresent) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(world, "world");
        if (!world.stateKey.isEmpty() && world.stateKey.equals(cell.stateKey))
            return Decision.DONE;
        return switch (world.kind) {
            case UNKNOWN -> Decision.BLOCKED_UNKNOWN;
            case FLUID -> Decision.BLOCKED_FLUID;
            case FOREIGN_ARTIFICIAL, BLOCK_ENTITY -> Decision.BLOCKED_FOREIGN;
            case AIR, REPLACEABLE_NATURAL -> cell.needsSupportBelow && !supportPresent
                    ? Decision.BLOCKED_SUPPORT : Decision.PLACE;
            case OWN -> Decision.REPLACE_ALLOWED;
            case NATURAL_SOLID -> (cell.phase == Phase.CLEAR
                    || cell.phase == Phase.FOUNDATION)
                    ? Decision.REPLACE_ALLOWED : Decision.BLOCKED_TERRAIN;
        };
    }

    /**
     * Diff col mondo. world deve contenere le celle del lotto (chiave =
     * posizione assoluta); una cella assente e' UNKNOWN, mai "aria".
     * Il supporto di una fragile e' presente se la cella sotto e' gia'
     * quella del blueprint oppure la fotografia la mostra solida
     * naturale/propria.
     */
    public Diff diff(Pos origin, Rotation rotation, boolean mirror,
                     Map<Pos, WorldCell> world) {
        Objects.requireNonNull(world, "world");
        Map<Pos, Integer> indexByRelative = new LinkedHashMap<>();
        for (int i = 0; i < cells.size(); i++) indexByRelative.put(cells.get(i).relative(), i);
        List<Integer> done = new ArrayList<>(), todo = new ArrayList<>(), blocked = new ArrayList<>();
        Map<Integer, Decision> decisions = new LinkedHashMap<>();
        int requiredTotal = 0, requiredDone = 0;
        for (int i = 0; i < cells.size(); i++) {
            Cell cell = cells.get(i);
            Pos at = worldPos(cell, origin, rotation, mirror);
            WorldCell current = world.getOrDefault(at, WorldCell.unknown());
            boolean support = true;
            if (cell.needsSupportBelow) {
                Integer belowIndex = indexByRelative.get(cell.relative().below());
                if (belowIndex != null) {
                    Cell below = cells.get(belowIndex);
                    WorldCell belowWorld = world.getOrDefault(
                            worldPos(below, origin, rotation, mirror), WorldCell.unknown());
                    support = below.stateKey.equals(belowWorld.stateKey);
                } else {
                    WorldCell belowWorld = world.getOrDefault(at.below(), WorldCell.unknown());
                    support = belowWorld.kind == WorldKind.NATURAL_SOLID
                            || belowWorld.kind == WorldKind.OWN;
                }
            }
            Decision decision = decide(cell, current, support);
            decisions.put(i, decision);
            if (!cell.optional) {
                requiredTotal++;
                if (decision == Decision.DONE) requiredDone++;
            }
            switch (decision) {
                case DONE -> done.add(i);
                case PLACE, REPLACE_ALLOWED -> todo.add(i);
                default -> blocked.add(i);
            }
        }
        double progress = requiredTotal == 0 ? 1.0
                : (double) requiredDone / requiredTotal;
        return new Diff(List.copyOf(done), List.copyOf(todo), List.copyOf(blocked),
                Map.copyOf(decisions), progress);
    }

    /** Materiali ancora da pagare sulle celle non fatte (dal diff). */
    public Map<String, Integer> remainingMaterials(Diff diff, boolean includeOptional) {
        Map<String, Integer> total = new TreeMap<>();
        for (int i : diff.todo) {
            Cell c = cells.get(i);
            if (c.optional && !includeOptional) continue;
            if (c.materialCost > 0) total.merge(c.materialKey, c.materialCost, Integer::sum);
        }
        for (int i : diff.blocked) {
            Cell c = cells.get(i);
            if (c.optional && !includeOptional) continue;
            if (c.materialCost > 0) total.merge(c.materialKey, c.materialCost, Integer::sum);
        }
        return total;
    }

    /** Riserva dai disponibili cio' che serve; il resto e' mancante vero. */
    public static Reservation reserve(Map<String, Integer> needed,
                                      Map<String, Integer> available) {
        Map<String, Integer> reserved = new TreeMap<>(), missing = new TreeMap<>();
        for (Map.Entry<String, Integer> e : needed.entrySet()) {
            int have = Math.max(0, available.getOrDefault(e.getKey(), 0));
            int take = Math.min(have, e.getValue());
            if (take > 0) reserved.put(e.getKey(), take);
            if (take < e.getValue()) missing.put(e.getKey(), e.getValue() - take);
        }
        return new Reservation(Map.copyOf(reserved), Map.copyOf(missing));
    }

    /**
     * Audit "blocchi fuori blueprint": posizioni posate dall'ordine che
     * non sono celle del progetto. Obiettivo 0; impalcature registrate a
     * parte vanno escluse dal chiamante prima dell'audit.
     */
    public List<Pos> auditOutside(Pos origin, Rotation rotation, boolean mirror,
                                  Collection<Pos> placedByOrder) {
        Set<Pos> expected = new TreeSet<>(Comparator.comparingInt(Pos::x)
                .thenComparingInt(Pos::y).thenComparingInt(Pos::z));
        for (Cell c : cells) expected.add(worldPos(c, origin, rotation, mirror));
        List<Pos> outside = new ArrayList<>();
        for (Pos pos : placedByOrder) if (!expected.contains(pos)) outside.add(pos);
        outside.sort(Comparator.comparingInt(Pos::x).thenComparingInt(Pos::y)
                .thenComparingInt(Pos::z));
        return outside;
    }

    // ================= Work order persistente =================

    /**
     * Ordine di lavoro: costruisci/migliora/ripara = stesso motore
     * "porta queste celle a questo stato" su blueprint diversi.
     * Il progresso vive qui, non nella testa dell'NPC: capocantiere
     * morto/dormiente = ordine riassegnabile senza perdere nulla.
     */
    public static final class WorkOrder {
        public enum Status { ACTIVE, PAUSED_PERMISSION, BLOCKED_MATERIAL,
                             BLOCKED_FOREIGN, COMPLETE, CANCELLED }

        /** Prenotazione esclusiva temporanea di una cella. */
        public record Claim(String owner, long expiryTick) {}

        public static final int MAX_ATTEMPTS = 3;
        public static final long CLAIM_TICKS = 600L;

        private final String orderId;
        private final String blueprintId;
        private final int blueprintVersion;
        private final Pos origin;
        private final Rotation rotation;
        private final boolean mirror;
        private Status status = Status.ACTIVE;
        private String blockedReason = "";
        private final Set<Integer> done = new TreeSet<>();
        private final Map<Integer, String> blockedCells = new TreeMap<>();
        private final Map<Integer, Integer> attempts = new TreeMap<>();
        private final Map<Integer, Claim> claims = new TreeMap<>();

        public WorkOrder(String orderId, Blueprint blueprint, Pos origin,
                         Rotation rotation, boolean mirror) {
            if (orderId == null || orderId.isBlank())
                throw new IllegalArgumentException("orderId vuoto");
            Objects.requireNonNull(blueprint, "blueprint");
            this.orderId = orderId;
            this.blueprintId = blueprint.id;
            this.blueprintVersion = blueprint.version;
            this.origin = Objects.requireNonNull(origin, "origin");
            this.rotation = Objects.requireNonNull(rotation, "rotation");
            this.mirror = mirror;
        }

        private WorkOrder(String orderId, String blueprintId, int blueprintVersion,
                          Pos origin, Rotation rotation, boolean mirror) {
            this.orderId = orderId;
            this.blueprintId = blueprintId;
            this.blueprintVersion = blueprintVersion;
            this.origin = origin;
            this.rotation = rotation;
            this.mirror = mirror;
        }

        public String orderId() { return orderId; }
        public String blueprintId() { return blueprintId; }
        public int blueprintVersion() { return blueprintVersion; }
        public Pos origin() { return origin; }
        public Rotation rotation() { return rotation; }
        public boolean mirror() { return mirror; }
        public Status status() { return status; }
        public String blockedReason() { return blockedReason; }
        public Set<Integer> doneCells() { return Set.copyOf(done); }
        public Map<Integer, String> blockedCells() { return Map.copyOf(blockedCells); }
        public Map<Integer, Claim> claims() { return Map.copyOf(claims); }

        private void checkBlueprint(Blueprint blueprint) {
            if (!blueprint.id.equals(blueprintId) || blueprint.version != blueprintVersion)
                throw new IllegalArgumentException("blueprint " + blueprint.id + " v"
                        + blueprint.version + " != ordine " + blueprintId + " v"
                        + blueprintVersion);
        }

        /**
         * Ri-sincronizza dal mondo vero (reload, danno, aiuto altrui):
         * celle gia' corrette = fatte, anche se l'indice salvato era
         * impreciso. Completamento = tutte le obbligatorie fatte.
         */
        public void syncWithDiff(Blueprint blueprint, Diff diff) {
            checkBlueprint(blueprint);
            if (status == Status.CANCELLED) return;
            done.addAll(diff.done);
            for (int i : diff.done) {
                blockedCells.remove(i);
                attempts.remove(i);
                claims.remove(i);
            }
            boolean requiredLeft = false;
            for (int i = 0; i < blueprint.cells.size(); i++) {
                if (!blueprint.cells.get(i).optional && !done.contains(i)) {
                    requiredLeft = true;
                    break;
                }
            }
            if (!requiredLeft) {
                status = Status.COMPLETE;
                blockedReason = "";
                claims.clear();
            } else if (status == Status.COMPLETE) {
                status = Status.ACTIVE; // danno dopo il completamento: riapre
            }
        }

        public double progress(Blueprint blueprint) {
            checkBlueprint(blueprint);
            int total = 0, made = 0;
            for (int i = 0; i < blueprint.cells.size(); i++) {
                if (blueprint.cells.get(i).optional) continue;
                total++;
                if (done.contains(i)) made++;
            }
            return total == 0 ? 1.0 : (double) made / total;
        }

        /** mobGriefing=false / permesso negato: pausa, progresso conservato. */
        public void setPausedPermission(boolean paused) {
            if (status == Status.COMPLETE || status == Status.CANCELLED) return;
            status = paused ? Status.PAUSED_PERMISSION : Status.ACTIVE;
            blockedReason = paused ? "permesso di modifica mondo negato" : "";
            if (paused) claims.clear();
        }

        public void cancel() {
            status = Status.CANCELLED;
            claims.clear();
        }

        /**
         * Prossime celle lavorabili per un costruttore, gia' prenotate a
         * suo nome. Regole: solo la fase piu' bassa con lavoro obbligatorio
         * aperto (niente tetto prima dei muri); dentro la fase dal basso e
         * vicino al lavoratore (cluster in portata, niente path per cella);
         * celle reclamate da altri o bloccate escluse; materiale pagabile
         * coi disponibili, cumulativo sul lotto scelto. Se la fase aperta
         * ha solo celle bloccate estranee l'ordine si dichiara
         * BLOCKED_FOREIGN; se manca solo materiale, BLOCKED_MATERIAL con
         * il mancante nel motivo (mai attesa silenziosa).
         */
        public List<Integer> nextCells(Blueprint blueprint, Diff diff, Pos workerAt,
                                       long now, String owner, int maxCells,
                                       Map<String, Integer> availableMaterials) {
            checkBlueprint(blueprint);
            if (status != Status.ACTIVE && status != Status.BLOCKED_MATERIAL
                    && status != Status.BLOCKED_FOREIGN) return List.of();
            if (maxCells <= 0) return List.of();
            claims.entrySet().removeIf(e -> e.getValue().expiryTick <= now
                    || done.contains(e.getKey()));
            Phase openPhase = null;
            for (int i : diff.todo) {
                Cell c = blueprint.cells.get(i);
                if (!c.optional && !done.contains(i)) { openPhase = c.phase; break; }
            }
            if (openPhase == null) {
                for (int i : diff.blocked) {
                    Cell c = blueprint.cells.get(i);
                    if (!c.optional && !done.contains(i)) { openPhase = c.phase; break; }
                }
            }
            if (openPhase == null) return List.of(); // solo opzionali: sync chiude
            List<Integer> candidates = new ArrayList<>();
            boolean anyBlockedRequired = false;
            for (int i : diff.blocked) {
                Cell c = blueprint.cells.get(i);
                if (c.phase == openPhase && !c.optional && !done.contains(i))
                    anyBlockedRequired = true;
            }
            for (int i : diff.todo) {
                Cell c = blueprint.cells.get(i);
                if (c.phase != openPhase || done.contains(i) || blockedCells.containsKey(i))
                    continue;
                Claim claim = claims.get(i);
                if (claim != null && !claim.owner.equals(owner)) continue;
                candidates.add(i);
            }
            if (candidates.isEmpty()) {
                if (anyBlockedRequired) {
                    status = Status.BLOCKED_FOREIGN;
                    blockedReason = "celle " + openPhase + " occupate da blocchi "
                            + "estranei/ignoti: lotto da spostare o verificare";
                }
                return List.of();
            }
            candidates.sort(Comparator
                    .comparingInt((Integer i) -> blueprint.cells.get(i).dy)
                    .thenComparingLong(i -> workerAt == null ? 0L
                            : blueprint.worldPos(blueprint.cells.get(i), origin,
                                    rotation, mirror).distSqr(workerAt))
                    .thenComparingInt(i -> i));
            Map<String, Integer> wallet = new TreeMap<>();
            if (availableMaterials != null) wallet.putAll(availableMaterials);
            List<Integer> chosen = new ArrayList<>();
            Map<String, Integer> missing = new TreeMap<>();
            for (int i : candidates) {
                if (chosen.size() >= maxCells) break;
                Cell c = blueprint.cells.get(i);
                if (c.materialCost > 0
                        && wallet.getOrDefault(c.materialKey, 0) < c.materialCost) {
                    missing.merge(c.materialKey,
                            c.materialCost - wallet.getOrDefault(c.materialKey, 0),
                            Integer::sum);
                    continue;
                }
                if (c.materialCost > 0)
                    wallet.merge(c.materialKey, -c.materialCost, Integer::sum);
                chosen.add(i);
                claims.put(i, new Claim(owner, now + CLAIM_TICKS));
            }
            if (chosen.isEmpty() && !missing.isEmpty()) {
                status = Status.BLOCKED_MATERIAL;
                blockedReason = "materiali mancanti: " + missing;
            } else if (!chosen.isEmpty()) {
                status = Status.ACTIVE;
                blockedReason = "";
            }
            return List.copyOf(chosen);
        }

        /** Cella posata davvero: l'adapter ha gia' consumato il materiale. */
        public void markDone(int cellIndex) {
            done.add(cellIndex);
            blockedCells.remove(cellIndex);
            attempts.remove(cellIndex);
            claims.remove(cellIndex);
        }

        /**
         * Posa fallita (supporto caduto, entita' in mezzo...): dopo
         * MAX_ATTEMPTS la cella va in bloccate con motivo e si prosegue
         * col resto, mai loop infinito sulla stessa cella.
         * @return true se la cella e' ora bloccata
         */
        public boolean markFailed(int cellIndex, String reason) {
            claims.remove(cellIndex);
            int count = attempts.merge(cellIndex, 1, Integer::sum);
            if (count >= MAX_ATTEMPTS) {
                blockedCells.put(cellIndex, reason == null ? "posa fallita" : reason);
                return true;
            }
            return false;
        }

        /** Sblocca manualmente una cella (verifica umana/nuovo tentativo). */
        public void unblock(int cellIndex) {
            blockedCells.remove(cellIndex);
            attempts.remove(cellIndex);
            if (status == Status.BLOCKED_FOREIGN) {
                status = Status.ACTIVE;
                blockedReason = "";
            }
        }

        public void releaseClaims(String owner) {
            claims.entrySet().removeIf(e -> e.getValue().owner.equals(owner));
        }

        // --- Persistenza compatta (una stringa NBT; claim esclusi) ---

        private static String enc(String value) {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }

        private static String dec(String value) {
            return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
        }

        public String encode() {
            StringBuilder sb = new StringBuilder("v1");
            sb.append('|').append(enc(orderId)).append('|').append(enc(blueprintId))
                    .append('|').append(blueprintVersion)
                    .append('|').append(origin.x).append(',').append(origin.y)
                    .append(',').append(origin.z)
                    .append('|').append(rotation.name()).append('|').append(mirror ? 1 : 0)
                    .append('|').append(status.name()).append('|').append(enc(blockedReason));
            sb.append('|');
            String sep = "";
            for (int i : done) { sb.append(sep).append(i); sep = ","; }
            sb.append('|');
            sep = "";
            for (Map.Entry<Integer, String> e : blockedCells.entrySet()) {
                sb.append(sep).append(e.getKey()).append(':')
                        .append(attempts.getOrDefault(e.getKey(), MAX_ATTEMPTS))
                        .append(':').append(enc(e.getValue()));
                sep = ",";
            }
            sb.append('|');
            sep = "";
            for (Map.Entry<Integer, Integer> e : attempts.entrySet()) {
                if (blockedCells.containsKey(e.getKey())) continue;
                sb.append(sep).append(e.getKey()).append(':').append(e.getValue());
                sep = ",";
            }
            return sb.toString();
        }

        public static WorkOrder decode(String encoded) {
            String[] parts = encoded.split("\\|", -1);
            if (parts.length != 12 || !"v1".equals(parts[0]))
                throw new IllegalArgumentException("work order non riconosciuto");
            String[] o = parts[4].split(",");
            WorkOrder order = new WorkOrder(dec(parts[1]), dec(parts[2]),
                    Integer.parseInt(parts[3]),
                    new Pos(Integer.parseInt(o[0]), Integer.parseInt(o[1]),
                            Integer.parseInt(o[2])),
                    Rotation.valueOf(parts[5]), "1".equals(parts[6]));
            order.status = Status.valueOf(parts[7]);
            order.blockedReason = dec(parts[8]);
            if (!parts[9].isEmpty())
                for (String i : parts[9].split(",")) order.done.add(Integer.parseInt(i));
            if (!parts[10].isEmpty()) {
                for (String entry : parts[10].split(",")) {
                    String[] f = entry.split(":", 3);
                    int index = Integer.parseInt(f[0]);
                    order.attempts.put(index, Integer.parseInt(f[1]));
                    order.blockedCells.put(index, dec(f[2]));
                }
            }
            if (!parts[11].isEmpty()) {
                for (String entry : parts[11].split(",")) {
                    String[] f = entry.split(":", 2);
                    order.attempts.put(Integer.parseInt(f[0]), Integer.parseInt(f[1]));
                }
            }
            return order;
        }
    }
}
