import it.alex.npclife.objective.ChestRoutineRules;
import it.alex.npclife.objective.ReservationBoard;
import it.alex.npclife.objective.ReservationBoard.ClaimResult;
import it.alex.npclife.objective.ReservationBoard.ResourceKey;
import java.util.UUID;

/**
 * Test puri fix deposito serale (prova strict jar #176: depositati 0).
 * Solo JDK, assert attivi con -ea. Scenario: Fabio inizia il deposito
 * serale, resta fuori dalla porta capanna oltre il raggio cassa;
 * prima teneva la prenotazione (lease 2400 > sera 2000) fino a notte
 * e Sofia non tentava mai. Ora: fail-fast ~300 tick senza progresso,
 * slot liberato la stessa sera, giorno serale segnato solo a
 * deposito reale, tappa porta verso il corridoio.
 */
public class ChestRoutineRulesTest {
    static int checks = 0;
    static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // --- Fail-fast: confini esatti ---
        long start = 11000; // inizio sera
        check(!ChestRoutineRules.shouldFailFast(start + 299, start, true, 3.0),
                "299 tick senza progresso: non ancora");
        check(ChestRoutineRules.shouldFailFast(start + 300, start, true, 3.0),
                "300 tick, navigazione finita, fuori raggio: fail-fast");
        check(!ChestRoutineRules.shouldFailFast(start + 900, start, false, 3.0),
                "navigazione in corso: mai mollare (sta camminando)");
        check(!ChestRoutineRules.shouldFailFast(start + 900, start, true, 2.8),
                "dentro il raggio 2.8: sta lavorando, niente fail-fast");
        check(!ChestRoutineRules.shouldFailFast(start + 900, start, true, 1.0),
                "al corridoio (distanza 1 dalla cassa): niente fail-fast");
        // Dentro il raggio ma fuori dalla capanna (porta chiusa, ~2.5):
        // non arrivato, il fail-fast deve scattare lo stesso.
        check(ChestRoutineRules.shouldFailFast(start + 300, start, true, 2.5, true),
                "2.5 fuori porta: fail-fast a 300 tick senza progresso");
        check(!ChestRoutineRules.shouldFailFast(start + 300, start, true, 2.5, false),
                "2.5 gia' dentro: niente fail-fast");

        // --- Progresso: miglioramento minimo 0.5 blocchi ---
        check(ChestRoutineRules.isProgress(6.0, 5.5), "6.0 -> 5.5 e' progresso");
        check(!ChestRoutineRules.isProgress(6.0, 5.6), "6.0 -> 5.6 non basta");
        check(!ChestRoutineRules.isProgress(6.0, 6.0), "fermo non e' progresso");
        check(!ChestRoutineRules.isProgress(6.0, 7.0), "allontanarsi non e' progresso");
        // Chi progredisce non fallisce mai: ultimo progresso recente.
        check(!ChestRoutineRules.shouldFailFast(start + 2000, start + 1900, true, 4.0),
                "progresso 100 tick fa: niente fail-fast anche a fine sera");

        // --- Giorno serale: solo a deposito reale, solo in serata ---
        check(ChestRoutineRules.eveningDayAfterTransfer(-1, 0, 11500, 0) == -1,
                "deposito 0 la sera: giorno NON segnato, si riprova");
        check(ChestRoutineRules.eveningDayAfterTransfer(-1, 0, 11500, 11) == 0,
                "deposito vero la sera: giorno segnato");
        check(ChestRoutineRules.eveningDayAfterTransfer(-1, 0, 6000, 11) == -1,
                "deposito diurno: giorno serale non segnato");
        check(ChestRoutineRules.eveningDayAfterTransfer(3, 4, 12999, 2) == 4,
                "ultimo tick di sera con deposito: segnato");
        check(ChestRoutineRules.eveningDayAfterTransfer(3, 4, 13000, 2) == 3,
                "notte: non e' deposito serale");
        check(ChestRoutineRules.isEvening(11000) && ChestRoutineRules.isEvening(12999)
                && !ChestRoutineRules.isEvening(10999)
                && !ChestRoutineRules.isEvening(13000), "finestra serale 11000-13000");

        // --- Layout capanna: porta/corridoio/cassa/sosta coerenti ---
        check(ChestRoutineRules.isHutLayoutChest(0, -5), "cassa layout (0,-5)");
        check(!ChestRoutineRules.isHutLayoutChest(3, 2), "banco (3,2) non e' cassa capanna");
        check(!ChestRoutineRules.isHutLayoutChest(0, -4), "corridoio non e' cassa");
        // Linea porta -> corridoio -> cassa, sosta fuori porta a sud.
        check(ChestRoutineRules.HUT_DOOR_DZ == -3
                && ChestRoutineRules.HUT_CORRIDOR_DZ == ChestRoutineRules.HUT_DOOR_DZ - 1
                && ChestRoutineRules.HUT_CHEST_DZ == ChestRoutineRules.HUT_CORRIDOR_DZ - 1
                && ChestRoutineRules.HUT_APPROACH_DZ == ChestRoutineRules.HUT_DOOR_DZ + 1,
                "porta -3, corridoio -4, cassa -5, sosta -2 in fila");
        // Distanze chiave: sosta fuori raggio (serve la tappa), corridoio dentro.
        double approachDist = Math.abs(ChestRoutineRules.HUT_APPROACH_DZ
                - ChestRoutineRules.HUT_CHEST_DZ);
        double corridorDist = Math.abs(ChestRoutineRules.HUT_CORRIDOR_DZ
                - ChestRoutineRules.HUT_CHEST_DZ);
        check(approachDist > ChestRoutineRules.CHEST_REACH,
                "dalla sosta fuori porta la cassa e' fuori raggio: niente deposito dal muro");
        check(corridorDist <= ChestRoutineRules.CHEST_REACH,
                "dal corridoio la cassa e' in raggio");
        check(ChestRoutineRules.insideHutInterior(0, -4)
                && ChestRoutineRules.insideHutInterior(-1, -5)
                && ChestRoutineRules.insideHutInterior(1, -4), "interno capanna");
        check(!ChestRoutineRules.insideHutInterior(0, -3)
                && !ChestRoutineRules.insideHutInterior(0, -2)
                && !ChestRoutineRules.insideHutInterior(2, -4), "porta/fuori/muro non interni");

        // --- Tappa porta: transizioni ---
        int none = ChestRoutineRules.DOOR_NONE;
        int toApproach = ChestRoutineRules.DOOR_TO_APPROACH;
        int through = ChestRoutineRules.DOOR_THROUGH;
        int done = ChestRoutineRules.DOOR_DONE;
        check(ChestRoutineRules.doorPhaseAfter(none, 8, 64, 9, false) == toApproach,
                "fuori capanna: prima la sosta fuori porta");
        check(ChestRoutineRules.doorPhaseAfter(none, 8, 64, 9, true) == done,
                "gia' dentro: niente tappa, dritto allo stand");
        check(ChestRoutineRules.doorPhaseAfter(none, 8, 64, 1.0, false) == done,
                "gia' al corridoio: niente tappa");
        check(ChestRoutineRules.doorPhaseAfter(toApproach, 5, 36, 6, false) == toApproach,
                "in viaggio verso la sosta: resta in fase");
        check(ChestRoutineRules.doorPhaseAfter(toApproach, 1.0, 1, 2.0, false) == through,
                "arrivato alla sosta: apri porta e vai al corridoio");
        check(ChestRoutineRules.doorPhaseAfter(toApproach, 2.5, 4, 3.0, false) == through,
                "adiacente alla porta anche se non sulla sosta: attraverso");
        check(ChestRoutineRules.doorPhaseAfter(toApproach, 2.5, 5, 3.0, false) == toApproach,
                "non ancora alla porta: resta in avvicinamento");
        check(ChestRoutineRules.doorPhaseAfter(through, 3, 1, 1.0, false) == done,
                "corridoio raggiunto: tappa finita");
        check(ChestRoutineRules.doorPhaseAfter(through, 3, 1, 2.5, true) == done,
                "dentro la capanna: tappa finita");
        check(ChestRoutineRules.doorPhaseAfter(through, 3, 1, 2.5, false) == through,
                "ancora in attraversamento");
        check(ChestRoutineRules.doorPhaseAfter(done, 9, 81, 9, false) == done,
                "done resta done");

        // --- Claim: fail-fast libera lo slot la stessa sera ---
        // Scenario #176: Fabio prenota a inizio sera e si incastra
        // fuori porta; Sofia con surplus aspetta. Col fail-fast a
        // +300 e rilascio, Sofia prenota ben dentro la sera (2000).
        ReservationBoard board = new ReservationBoard();
        UUID fabio = UUID.randomUUID(), sofia = UUID.randomUUID();
        ResourceKey chest = ResourceKey.chest(0, 64, -5);
        long eveningStart = 11000;
        check(board.claim(chest, fabio, eveningStart) == ClaimResult.GRANTED,
                "Fabio prenota la cassa a inizio sera");
        check(board.claim(chest, sofia, eveningStart + 120) == ClaimResult.DENIED_FULL,
                "capacita' 1: Sofia aspetta finche' Fabio tiene lo slot");
        long failTick = eveningStart + ChestRoutineRules.NO_PROGRESS_TICKS;
        check(ChestRoutineRules.shouldFailFast(failTick, eveningStart, true, 3.0),
                "Fabio incastrato fuori porta: fail-fast a +300");
        check(board.release(chest, fabio), "fail-fast rilascia la prenotazione");
        check(board.claim(chest, sofia, failTick + 120) == ClaimResult.GRANTED,
                "Sofia prenota la stessa sera dopo il rilascio");
        check(failTick + 120 < eveningStart + 2000,
                "resta tempo in serata per il secondo tentativo");
        check(ChestRoutineRules.FAIL_COOLDOWN_TICKS
                < 2000 - ChestRoutineRules.NO_PROGRESS_TICKS,
                "pausa di chi fallisce piu' corta della sera residua: retry possibile");
        // Il lease da solo non bastava (2400 > sera 2000): resta come
        // rete di sicurezza, non come meccanismo di rilascio.
        check(ReservationBoard.LEASE_CHEST_BENCH_TICKS > 2000,
                "lease 2400 oltre la sera: senza fail-fast lo slot restava bloccato");

        System.out.println("ChestRoutineRulesTest OK (" + checks + " check)");
    }
}
