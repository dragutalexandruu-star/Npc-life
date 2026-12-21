import it.alex.npclife.objective.ReservationBoard;
import it.alex.npclife.objective.ReservationBoard.ClaimResult;
import it.alex.npclife.objective.ReservationBoard.Kind;
import it.alex.npclife.objective.ReservationBoard.ResourceKey;
import it.alex.npclife.objective.ReservationBoard.Task;
import it.alex.npclife.objective.ReservationBoard.TaskState;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Test puri prenotazioni + task board (solo JDK, assert attivi con -ea). */
public class ReservationBoardTest {
    static int checks = 0;
    static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        ReservationBoard board = new ReservationBoard();
        long now = 1000;

        // Cassa esclusiva: uno passa, l'altro sceglie altro.
        ResourceKey chest = ResourceKey.chest(10, 64, 10);
        check(board.claim(chest, a, now) == ClaimResult.GRANTED, "cassa ad A");
        check(board.claim(chest, b, now) == ClaimResult.DENIED_FULL, "cassa negata a B");
        check(board.claim(chest, a, now + 100) == ClaimResult.RENEWED, "rinnovo proprio");
        check(board.freeSlots(chest, now) == 0, "cassa piena");
        check(board.holdersOf(chest, now).equals(List.of(a)), "titolare cassa");

        // Scadenza lease: dopo 2400 tick dal rinnovo la cassa si libera.
        check(board.claim(chest, b, now + 100 + 2400) == ClaimResult.GRANTED,
                "cassa scaduta riassegnata");
        check(!board.isHeldBy(chest, a, now + 2500), "A non tiene piu' la cassa");

        // Banco: una sola prenotazione per tipo, cambio atomico.
        ResourceKey bench1 = ResourceKey.bench(1, 64, 1);
        ResourceKey bench2 = ResourceKey.bench(2, 64, 2);
        check(board.claim(bench1, a, now) == ClaimResult.GRANTED, "banco1 ad A");
        check(board.claim(bench2, a, now) == ClaimResult.GRANTED, "banco2 ad A (spostamento)");
        check(board.freeSlots(bench1, now) == 1, "banco1 liberato dallo spostamento");
        // Se il nuovo banco e' pieno, il vecchio resta mio.
        check(board.claim(bench1, c, now) == ClaimResult.GRANTED, "banco1 a C");
        check(board.claim(bench1, a, now) == ClaimResult.DENIED_FULL, "banco1 pieno per A");
        check(board.isHeldBy(bench2, a, now), "A conserva banco2");

        // Letto capacita' 2 (coppia), terzo escluso, niente scadenza.
        ResourceKey bed = ResourceKey.bed(5, 64, 5);
        check(board.claim(bed, a, now) == ClaimResult.GRANTED, "letto ad A");
        check(board.claim(bed, b, now) == ClaimResult.GRANTED, "letto condiviso con B");
        check(board.claim(bed, c, now) == ClaimResult.DENIED_FULL, "terzo sul letto negato");
        check(board.isHeldBy(bed, a, now + 10_000_000L), "letto non scade");
        check(board.reservationOfKind(a, Kind.BED, now) != null, "letto di A ritrovato");

        // Bersaglio: stesso albero uno solo; alberi diversi in parallelo.
        ResourceKey tree = ResourceKey.target(20, 64, 20, "log");
        ResourceKey tree2 = ResourceKey.target(24, 64, 20, "log");
        check(board.claim(tree, a, now) == ClaimResult.GRANTED, "albero ad A");
        check(board.claim(tree, b, now) == ClaimResult.DENIED_FULL, "stesso albero negato a B");
        check(board.claim(tree2, b, now) == ClaimResult.GRANTED, "altro albero a B");
        // Heartbeat col progresso: rinnova solo il proprietario.
        check(board.renew(tree, a, now + 1000, 1200), "heartbeat A");
        check(!board.renew(tree, b, now + 1000, 1200), "heartbeat non proprietario");
        check(board.claim(tree, c, now + 1300) == ClaimResult.DENIED_FULL,
                "heartbeat ha esteso il lease");
        check(board.release(tree, a), "rilascio albero");
        check(!board.release(tree, a), "rilascio idempotente");

        // Argomenti invalidi e tetto per proprietario.
        check(board.claim(null, a, now) == ClaimResult.DENIED_INVALID, "resource null");
        check(board.claim(chest, null, now) == ClaimResult.DENIED_INVALID, "owner null");
        ReservationBoard board2 = new ReservationBoard();
        for (int i = 0; i < ReservationBoard.MAX_PER_OWNER; i++) {
            check(board2.claim(ResourceKey.target(i, 64, 0, "stone"), a, now)
                    == ClaimResult.GRANTED, "bersaglio " + i);
        }
        check(board2.claim(ResourceKey.target(99, 64, 0, "stone"), a, now)
                == ClaimResult.DENIED_OWNER_LIMIT, "tetto per proprietario");

        // Orfani: solo UUID confermati morti/partiti perdono tutto.
        // (cassa/albero di B sono gia' scaduti dai purge a tempo futuro
        // qui sopra: resta il letto, che non scade mai da solo)
        int released = board.releaseOrphans(Set.of(b));
        check(released == 1, "orfano B rilascia il letto: " + released);
        check(board.freeSlots(bed, now) == 1, "posto letto libero dopo orfano");

        // --- Task board ---
        ReservationBoard tb = new ReservationBoard();
        Task wool = tb.postTask("lana", 90, 12, "standing", now);
        Task woolAgain = tb.postTask("lana", 90, 9, "standing", now + 600);
        check(wool.id() == woolAgain.id() && woolAgain.quantity() == 9,
                "dedupe task standing: aggiorna quantita'");
        Task food = tb.postTask("cibo", 80, 15, "standing", now);
        check(tb.openTasks(now).get(0).kind().equals("lana"), "priorita' alta prima");
        check(tb.postTask("", 1, 5, "standing", now) == null, "kind vuoto rifiutato");
        check(tb.postTask("legno", 70, 0, "standing", now) == null, "quantita' 0 rifiutata");

        check(tb.claimTask(wool.id(), a, now), "A prende lana");
        check(!tb.claimTask(wool.id(), b, now), "lana esclusiva");
        check(!tb.claimTask(food.id(), a, now), "un task a testa");
        check(tb.claimTask(food.id(), b, now), "B prende cibo");
        check(tb.inFlightByKind(now).equals(Map.of("lana", 9, "cibo", 15)),
                "in volo per tipo: " + tb.inFlightByKind(now));

        // Progresso verificato: non decrementa, rinnova, chiude a target.
        Task prog = tb.reportProgress(wool.id(), a, 4, now + 1000);
        check(prog.state() == TaskState.IN_PROGRESS && prog.remaining() == 5,
                "progresso parziale");
        prog = tb.reportProgress(wool.id(), a, 2, now + 1100);
        check(prog.doneVerified() == 4, "progresso non decrementa");
        check(tb.reportProgress(wool.id(), b, 9, now + 1100).doneVerified() == 4,
                "progresso solo dal titolare");
        prog = tb.reportProgress(wool.id(), a, 9, now + 1200);
        check(prog.state() == TaskState.DONE && prog.assignee() == null, "chiusura verificata");
        check(tb.taskOf(a, now + 1200) == null, "A libero dopo chiusura");

        // Bloccato con motivo + memoria negativa + retry.
        Task wood = tb.postTask("legno", 70, 48, "standing", now);
        check(tb.claimTask(wood.id(), a, now), "A prende legno");
        Task blocked = tb.blockTask(wood.id(), a, "niente alberi raggiungibili",
                now + 12000, now + 3000);
        check(blocked.state() == TaskState.BLOCKED
                && blocked.blockedReason().contains("alberi"), "bloccato con motivo");
        check(tb.kindOnCooldown("legno", now + 4000), "cooldown attivo");
        check(!tb.claimTask(wood.id(), b, now + 4000), "non prendibile in cooldown");
        check(tb.claimTask(wood.id(), b, now + 12000), "prendibile dopo retry");
        check(!tb.kindOnCooldown("legno", now + 12000), "cooldown scaduto");

        // Lease task scaduto senza progresso: torna aperto, niente fantasma.
        // (cibo di B: claim a now, lease 6000)
        check(tb.taskOf(b, now + 5999) != null, "cibo ancora di B prima scadenza");
        // B ha anche legno dal retry: taskOf puo' dare uno dei due; dopo
        // now+6000 cibo deve essere di nuovo aperto.
        List<Task> open = tb.openTasks(now + 6001);
        check(open.stream().anyMatch(t -> t.kind().equals("cibo")),
                "task scaduto riaperto");

        // Idoneita': ruolo domina, distanza e carico penalizzano.
        check(ReservationBoard.suitability(true, 0.0, 50, 0)
                > ReservationBoard.suitability(false, 1.0, 0, 0), "ruolo domina");
        check(ReservationBoard.suitability(true, 0.5, 0, 0)
                > ReservationBoard.suitability(true, 0.5, 40, 1), "distanza+carico");

        // --- Persistenza a primitivi ---
        ReservationBoard pb = new ReservationBoard();
        pb.claim(ResourceKey.bed(3, 64, 3), a, now);
        pb.claim(ResourceKey.chest(4, 64, 4), b, now);
        Task iron = pb.postTask("ferro", 45, 6, "standing", now);
        pb.claimTask(iron.id(), c, now);
        Map<String, Object> map = pb.toMap();
        ReservationBoard restored = ReservationBoard.fromMap(map, now + 100);
        check(restored.isHeldBy(ResourceKey.bed(3, 64, 3), a, now + 100),
                "letto sopravvive al reload");
        check(restored.isHeldBy(ResourceKey.chest(4, 64, 4), b, now + 100),
                "cassa sopravvive entro lease");
        check(restored.taskOf(c, now + 100) != null, "task assegnato sopravvive");
        // Reload molto dopo: lease scaduti cadono, task riaperto, letto resta.
        ReservationBoard late = ReservationBoard.fromMap(map, now + 100_000);
        check(late.isHeldBy(ResourceKey.bed(3, 64, 3), a, now + 100_000),
                "letto resta dopo reload tardivo");
        check(late.freeSlots(ResourceKey.chest(4, 64, 4), now + 100_000) == 1,
                "cassa scaduta al reload");
        check(late.openTasks(now + 100_000).stream()
                .anyMatch(t -> t.kind().equals("ferro")), "task riaperto al reload");
        // Dati sporchi/futuri: niente eccezioni, salta e clampa.
        ReservationBoard dirty = ReservationBoard.fromMap(Map.of(
                "reservations", List.of(
                        Map.of("kind", "FUTURO", "owner", a.toString()),
                        Map.of("kind", "BED", "owner", "non-un-uuid"),
                        Map.of("kind", "BED", "x", 1, "y", 2, "z", 3,
                                "owner", a.toString(), "capacity", 99),
                        Map.of("kind", "BED", "x", 1, "y", 2, "z", 3,
                                "owner", a.toString(), "capacity", 99)),
                "tasks", List.of(
                        Map.of("id", -5, "kind", "legno", "quantity", 10),
                        Map.of("id", 7, "kind", "legno", "quantity", 10,
                                "state", "STATO_FUTURO", "done", 999))),
                now);
        check(dirty.reservationCount() == 1, "doppioni/sconosciuti saltati");
        check(dirty.tasks().size() == 1 && dirty.tasks().get(0).doneVerified() == 10,
                "done clampato a quantity");
        check(ReservationBoard.fromMap(null, now).reservationCount() == 0, "mappa null");

        System.out.println("ReservationBoardTest OK (" + checks + " controlli)");
    }
}
