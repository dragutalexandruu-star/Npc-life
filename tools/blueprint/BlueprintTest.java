import it.alex.npclife.objective.Blueprint;
import it.alex.npclife.objective.Blueprint.Cell;
import it.alex.npclife.objective.Blueprint.Decision;
import it.alex.npclife.objective.Blueprint.Diff;
import it.alex.npclife.objective.Blueprint.Phase;
import it.alex.npclife.objective.Blueprint.Pos;
import it.alex.npclife.objective.Blueprint.Rotation;
import it.alex.npclife.objective.Blueprint.WorkOrder;
import it.alex.npclife.objective.Blueprint.WorldCell;
import it.alex.npclife.objective.Blueprint.WorldKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test logica pura Blueprint/WorkOrder (giro 5/C): fasi, materiali dal
 * diff, anti-griefing, claim, persistenza. Solo JDK, niente Minecraft.
 * Mini-capanna 3x3: pavimento, muri con porta (1 item/2 celle), tetto,
 * torcia fragile opzionale con supporto.
 */
public class BlueprintTest {
    static int checks = 0;

    static void ok(boolean cond, String label) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + label);
    }

    static Blueprint hut() {
        List<Cell> cells = new ArrayList<>();
        for (int dx = 0; dx < 3; dx++) for (int dz = 0; dz < 3; dz++)
            cells.add(Cell.of(dx, 0, dz, "minecraft:oak_planks", Phase.FOUNDATION));
        for (int dx = 0; dx < 3; dx++) for (int dz = 0; dz < 3; dz++) {
            boolean wall = dx == 0 || dx == 2 || dz == 0 || dz == 2;
            if (!wall || (dx == 1 && dz == 2)) continue; // porta a sud
            cells.add(Cell.of(dx, 1, dz, "minecraft:oak_planks", Phase.SOLID));
        }
        cells.add(new Cell(1, 1, 2, "minecraft:oak_door[half=lower]",
                "minecraft:oak_door", 1, Phase.FUNCTIONAL, false, false, "door"));
        cells.add(new Cell(1, 2, 2, "minecraft:oak_door[half=upper]",
                "", 0, Phase.FUNCTIONAL, false, false, ""));
        for (int dx = 0; dx < 3; dx++) for (int dz = 0; dz < 3; dz++)
            cells.add(new Cell(dx, 3, dz, "minecraft:oak_slab",
                    "minecraft:oak_planks", dx % 2 == 0 ? 1 : 0,
                    Phase.WEAK, false, false, ""));
        // Torcia sul pavimento centrale: fragile, opzionale, supporto vero.
        cells.add(new Cell(1, 1, 1, "minecraft:torch", "minecraft:torch", 1,
                Phase.DECORATE, true, true, ""));
        return new Blueprint("hut_test", 1, 3, 4, 3, cells);
    }

    static Map<Pos, WorldCell> emptyWorld(Blueprint bp, Pos origin) {
        Map<Pos, WorldCell> world = new HashMap<>();
        for (Cell c : bp.cells())
            world.put(bp.worldPos(c, origin, Rotation.NONE, false), WorldCell.air());
        // Sotto il pavimento: terreno naturale (supporto fondazione).
        for (int dx = 0; dx < 3; dx++) for (int dz = 0; dz < 3; dz++)
            world.put(new Pos(origin.x() + dx, origin.y() - 1, origin.z() + dz),
                    new WorldCell("minecraft:grass_block", WorldKind.NATURAL_SOLID));
        return world;
    }

    public static void main(String[] args) {
        Blueprint bp = hut();
        Pos origin = new Pos(100, 64, -50);

        // Ordine canonico: fasi non decrescenti, fondazione prima del tetto.
        int lastPhase = -1;
        for (Cell c : bp.cells()) {
            ok(c.phase().ordinal() >= lastPhase, "fasi ordinate");
            lastPhase = c.phase().ordinal();
        }
        ok(bp.validate().isEmpty(), "blueprint sano: " + bp.validate());
        ok(bp.anchorWorld("door", origin, Rotation.NONE, false)
                .equals(new Pos(101, 65, -48)), "ancora porta");

        // Materiali: porta 1 item su 2 celle, lastre 1 asse ogni 2 colonne.
        Map<String, Integer> mats = bp.materials();
        ok(mats.get("minecraft:oak_door") == 1, "porta costa 1: " + mats);
        ok(mats.get("minecraft:oak_planks") == 9 + 7 + 6, "assi totali: " + mats);
        ok(bp.materials(Phase.FOUNDATION).get("minecraft:oak_planks") == 9,
                "bucket fondazione");

        // Rotazione/mirror restano dentro l'impronta ruotata.
        for (Rotation r : Rotation.values()) {
            for (boolean mirror : new boolean[]{false, true}) {
                var bounds = bp.bounds(origin, r, mirror);
                for (Cell c : bp.cells())
                    ok(bounds.contains(bp.worldPos(c, origin, r, mirror)),
                            "cella in bounds " + r + " mirror=" + mirror);
            }
        }
        ok(bp.transform(new Pos(0, 0, 0), Rotation.CW90, false).equals(new Pos(2, 0, 0)),
                "CW90 angolo");

        // Costruzione invalida: duplicati e fuori impronta rifiutati.
        try {
            new Blueprint("x", 1, 2, 2, 2, List.of(
                    Cell.of(0, 0, 0, "a", Phase.SOLID),
                    Cell.of(0, 0, 0, "b", Phase.SOLID)));
            ok(false, "duplicata doveva fallire");
        } catch (IllegalArgumentException expected) { checks++; }

        // Diff su mondo vuoto: tutto da fare, progresso 0.
        Map<Pos, WorldCell> world = emptyWorld(bp, origin);
        Diff diff = bp.diff(origin, Rotation.NONE, false, world);
        ok(diff.done().isEmpty(), "diff vuoto: niente fatto");
        // Tutto todo tranne la torcia fragile senza supporto (bloccata).
        ok(diff.todo().size() == bp.cells().size() - 1
                && diff.blocked().size() == 1, "diff vuoto: todo + torcia bloccata");
        ok(diff.requiredProgress() == 0.0, "progresso 0");

        // Anti-griefing: artificiale estraneo / block entity / fluido /
        // ignoto bloccano; terreno naturale solo in fondazione.
        Cell wall = bp.cells().stream()
                .filter(c -> c.phase() == Phase.SOLID).findFirst().orElseThrow();
        ok(Blueprint.decide(wall, new WorldCell("minecraft:stone_bricks",
                WorldKind.FOREIGN_ARTIFICIAL), true) == Decision.BLOCKED_FOREIGN,
                "estraneo bloccato");
        ok(Blueprint.decide(wall, new WorldCell("minecraft:chest",
                WorldKind.BLOCK_ENTITY), true) == Decision.BLOCKED_FOREIGN,
                "block entity bloccata");
        ok(Blueprint.decide(wall, new WorldCell("minecraft:water",
                WorldKind.FLUID), true) == Decision.BLOCKED_FLUID, "fluido bloccato");
        ok(Blueprint.decide(wall, WorldCell.unknown(), true)
                == Decision.BLOCKED_UNKNOWN, "ignoto bloccato (chunk scarico)");
        ok(Blueprint.decide(wall, new WorldCell("minecraft:dirt",
                WorldKind.NATURAL_SOLID), true) == Decision.BLOCKED_TERRAIN,
                "muro su terra piena: niente scavo silenzioso");
        Cell floor = bp.cells().get(0);
        ok(Blueprint.decide(floor, new WorldCell("minecraft:grass_block",
                WorldKind.NATURAL_SOLID), true) == Decision.REPLACE_ALLOWED,
                "fondazione sostituisce erba");
        ok(Blueprint.decide(wall, new WorldCell(wall.stateKey(), WorldKind.OWN), true)
                == Decision.DONE, "gia' corretto = fatto");

        // Fragile senza supporto: torcia bloccata finche' il pavimento
        // centrale non esiste davvero.
        int torchIndex = bp.cells().size() - 1;
        ok(diff.decisions().get(torchIndex) == Decision.BLOCKED_SUPPORT,
                "torcia senza supporto bloccata");
        Cell centerFloor = bp.cells().stream()
                .filter(c -> c.dx() == 1 && c.dy() == 0 && c.dz() == 1)
                .findFirst().orElseThrow();
        world.put(bp.worldPos(centerFloor, origin, Rotation.NONE, false),
                new WorldCell(centerFloor.stateKey(), WorldKind.OWN));
        Diff diff2 = bp.diff(origin, Rotation.NONE, false, world);
        ok(diff2.decisions().get(torchIndex) == Decision.PLACE,
                "torcia posabile col supporto");
        ok(diff2.done().size() == 1, "una cella fatta nel diff");

        // Work order: solo fase aperta (fondazione), claim esclusivo,
        // materiale cumulativo, niente tetto prima dei muri.
        WorkOrder order = new WorkOrder("ord-1", bp, origin, Rotation.NONE, false);
        order.syncWithDiff(bp, diff2);
        ok(order.progress(bp) > 0.0 && order.progress(bp) < 0.1, "progresso parziale");
        List<Integer> next = order.nextCells(bp, diff2, origin, 1000L, "npc-a", 4,
                Map.of("minecraft:oak_planks", 3));
        ok(next.size() == 3, "materiale limita il lotto a 3: " + next);
        for (int i : next)
            ok(bp.cells().get(i).phase() == Phase.FOUNDATION, "solo fondazione aperta");
        List<Integer> other = order.nextCells(bp, diff2, origin, 1000L, "npc-b", 4,
                Map.of("minecraft:oak_planks", 64));
        for (int i : other) ok(!next.contains(i), "claim esclusivo tra costruttori");

        // Senza materiale: stato e motivo espliciti, mai attesa muta.
        WorkOrder poor = new WorkOrder("ord-2", bp, origin, Rotation.NONE, false);
        List<Integer> none = poor.nextCells(bp, diff, origin, 0L, "npc-a", 4, Map.of());
        ok(none.isEmpty() && poor.status() == WorkOrder.Status.BLOCKED_MATERIAL,
                "bloccato materiali dichiarato");
        ok(poor.blockedReason().contains("oak_planks"), "motivo nomina il mancante");

        // Fallimenti: dopo MAX_ATTEMPTS la cella si blocca con motivo.
        WorkOrder flaky = new WorkOrder("ord-3", bp, origin, Rotation.NONE, false);
        ok(!flaky.markFailed(0, "supporto caduto"), "1o fallimento non blocca");
        ok(!flaky.markFailed(0, "supporto caduto"), "2o fallimento non blocca");
        ok(flaky.markFailed(0, "supporto caduto"), "3o fallimento blocca");
        ok(flaky.blockedCells().get(0).equals("supporto caduto"), "motivo salvato");
        flaky.unblock(0);
        ok(flaky.blockedCells().isEmpty(), "sblocco manuale");

        // Persistenza: encode/decode conserva progresso/bloccate/stato,
        // i claim NON si salvano (al reload si ri-prenota).
        order.markDone(next.get(0));
        order.markFailed(next.get(1), "entita' in mezzo");
        order.markFailed(next.get(1), "entita' in mezzo");
        order.markFailed(next.get(1), "entita' in mezzo | con separatori: si'");
        order.setPausedPermission(true);
        String encoded = order.encode();
        WorkOrder back = WorkOrder.decode(encoded);
        ok(back.orderId().equals("ord-1") && back.origin().equals(origin), "decode base");
        ok(back.doneCells().contains(next.get(0)), "decode progresso");
        ok(back.blockedCells().get(next.get(1)).contains("separatori"),
                "decode motivo con separatori");
        ok(back.status() == WorkOrder.Status.PAUSED_PERMISSION, "decode pausa permesso");
        ok(back.claims().isEmpty(), "claim non persistiti");
        ok(back.nextCells(bp, diff2, origin, 2000L, "npc-a", 4,
                Map.of("minecraft:oak_planks", 64)).isEmpty(),
                "in pausa permesso non assegna celle");
        back.setPausedPermission(false);
        ok(back.status() == WorkOrder.Status.ACTIVE, "ripresa dopo permesso");

        // Completamento dal diff (auto-riparante) e riapertura su danno.
        Map<Pos, WorldCell> built = emptyWorld(bp, origin);
        for (Cell c : bp.cells())
            if (!c.optional())
                built.put(bp.worldPos(c, origin, Rotation.NONE, false),
                        new WorldCell(c.stateKey(), WorldKind.OWN));
        WorkOrder doneOrder = new WorkOrder("ord-4", bp, origin, Rotation.NONE, false);
        doneOrder.syncWithDiff(bp, bp.diff(origin, Rotation.NONE, false, built));
        ok(doneOrder.status() == WorkOrder.Status.COMPLETE,
                "completo senza opzionali");
        ok(doneOrder.progress(bp) == 1.0, "progresso 1");
        built.put(bp.worldPos(wall, origin, Rotation.NONE, false), WorldCell.air());
        // Il progresso salvato non si perde da solo: e' l'adapter a
        // decidere la riparazione creando/riaprendo l'ordine sul diff.
        Diff damaged = bp.diff(origin, Rotation.NONE, false, built);
        ok(damaged.requiredProgress() < 1.0, "danno visibile nel diff");

        // Materiali residui dal diff + prenotazione.
        Map<String, Integer> remaining = bp.remainingMaterials(diff, false);
        ok(remaining.get("minecraft:oak_planks") == 22, "residui dal diff: " + remaining);
        var reservation = Blueprint.reserve(remaining,
                Map.of("minecraft:oak_planks", 22, "minecraft:oak_door", 0));
        ok(!reservation.complete()
                && reservation.missing().get("minecraft:oak_door") == 1,
                "prenotazione segnala porta mancante");

        // Audit fuori blueprint.
        List<Pos> placed = new ArrayList<>();
        for (Cell c : bp.cells()) placed.add(bp.worldPos(c, origin, Rotation.NONE, false));
        ok(bp.auditOutside(origin, Rotation.NONE, false, placed).isEmpty(),
                "audit pulito");
        placed.add(new Pos(origin.x() + 9, origin.y(), origin.z()));
        ok(bp.auditOutside(origin, Rotation.NONE, false, placed).size() == 1,
                "audit trova il blocco estraneo al progetto");

        // Lotti: buffer anti-griefing tra impronte vicine.
        var boundsA = bp.bounds(origin, Rotation.NONE, false);
        var boundsB = bp.bounds(new Pos(origin.x() + 5, origin.y(), origin.z()),
                Rotation.NONE, false);
        ok(boundsA.overlaps(boundsB, 3), "buffer 3: lotti troppo vicini");
        ok(!boundsA.overlaps(boundsB, 1), "buffer 1: lotti separati");

        System.out.println("BlueprintTest OK (" + checks + " controlli)");
    }
}
