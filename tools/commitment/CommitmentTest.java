// Test logica pura Commitment (niente Minecraft).
// javac -d /tmp/commitment-test src/main/java/it/alex/npclife/objective/Commitment.java tools/commitment/CommitmentTest.java
// java -cp /tmp/commitment-test CommitmentTest
import it.alex.npclife.objective.Commitment;
import it.alex.npclife.objective.Commitment.Band;
import it.alex.npclife.objective.Commitment.Candidate;
import it.alex.npclife.objective.Commitment.Outcome;
import it.alex.npclife.objective.Commitment.Recovery;
import it.alex.npclife.objective.Commitment.Transition;

import java.util.List;
import java.util.Map;

public class CommitmentTest {
    static int checks;
    static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }
    static Candidate c(String id, Band band, double utility) {
        return Candidate.of(id, band, utility);
    }

    public static void main(String[] args) {
        // 1) Utility SOLO dentro fascia: sociale 999 non batte progetto 0.
        check(Commitment.chooseBest(List.of(
                c("social", Band.SOCIAL, 999), c("build", Band.PROJECT, 0)))
                .id().equals("build"), "utility non scavalca fascia");
        check(Commitment.chooseBest(List.of(
                c("wood", Band.ROLE_WORK, 10), c("stone", Band.ROLE_WORK, 20)))
                .id().equals("stone"), "utility ordina dentro fascia");
        check(Commitment.chooseBest(List.of(
                c("b", Band.ROLE_WORK, 10), c("a", Band.ROLE_WORK, 10)))
                .id().equals("a"), "pareggio deterministico");

        // 2) Impegno: pari/sotto fascia rifiutati anche con utility enorme.
        Commitment m = new Commitment();
        check(m.offer(c("build", Band.PROJECT, 10)).transition() == Transition.START,
                "start progetto");
        check(m.offer(c("chest", Band.SUPPLY, 999)).transition() == Transition.REJECTED_BAND,
                "cassa 8 non interrompe cantiere 6");
        check(m.offer(c("mine", Band.ROLE_WORK, 999)).transition() == Transition.REJECTED_BAND,
                "lavoro 7 non interrompe cantiere 6");
        check(m.offer(c("other-build", Band.PROJECT, 999)).transition() == Transition.REJECTED_BAND,
                "pari fascia non ruba impegno");
        check(m.offer(c("build", Band.PROJECT, 0)).transition() == Transition.CONTINUE,
                "stessa id continua");
        check(m.active().id().equals("build"), "attivo resta build");

        // 3) Fascia superiore interrompe, checkpoint resta, ripresa automatica.
        check(m.progress("build", 0.5, "muri:2/4"), "progresso build");
        check(!m.progress("chest", 0.9, "x"), "progresso altrui rifiutato");
        check(m.offer(c("sleep", Band.NIGHT, 0)).transition() == Transition.INTERRUPT,
                "notte 4 interrompe cantiere 6");
        check(m.topSuspended().id().equals("build")
                && m.topSuspended().checkpoint().equals("muri:2/4"),
                "checkpoint sospeso");
        check(m.offer(c("build", Band.PROJECT, 999)).transition() == Transition.REJECTED_BAND,
                "progetto non interrompe notte");
        var done = m.finish("sleep", Outcome.SUCCESS);
        check(done.transition() == Transition.COMPLETED
                && done.activeId().equals("build"), "mattina: ripresa automatica progetto");
        check(m.active().progress() == 0.5, "progresso conservato alla ripresa");

        // 4) Pericolo/combattimento con motivo (fascia 1) interrompe tutto,
        //    poi si torna all'impegno: mai vietato, mai senza fascia.
        check(m.offer(c("fight:grievance-7", Band.DANGER, 0)).transition() == Transition.INTERRUPT,
                "pericolo interrompe progetto");
        m.finish("fight:grievance-7", Outcome.SUCCESS);
        check(m.active().id().equals("build"), "dopo pericolo riprende progetto");

        // 5) Fallimento retryable: cooldown, niente ri-scelta immediata,
        //    alternativa stessa fascia scelta da offerAll.
        Commitment f = new Commitment();
        f.offer(c("mine:stone@1,2", Band.ROLE_WORK, 50));
        f.progress("mine:stone@1,2", 0.2, "filone");
        check(f.finish("mine:stone@1,2", Outcome.FAILED_RETRYABLE).transition() == Transition.FAILED,
                "fallimento tipizzato");
        check(f.isCoolingDown("mine:stone@1,2") && f.failures("mine:stone@1,2") == 1,
                "cooldown+conteggio fallimenti");
        var pick = f.offerAll(List.of(
                c("mine:stone@1,2", Band.ROLE_WORK, 999),
                c("mine:wood", Band.ROLE_WORK, 1)));
        check(pick.activeId().equals("mine:wood"),
                "in cooldown si sceglie alternativa, non loop identico");
        f.finish("mine:wood", Outcome.SUCCESS);
        check(f.offer(c("mine:stone@1,2", Band.ROLE_WORK, 999)).transition()
                == Transition.REJECTED_COOLDOWN, "cooldown blocca rientro immediato");
        // Backoff esponenziale: 600 -> dopo scadenza secondo fallimento 1200.
        // advance e' cappato a 400/chiamata: il tempo vissuto si
        // accumula a passi, mai in un salto (anti catch-up).
        while (f.isCoolingDown("mine:stone@1,2")) {
            f.advanceLived(f.cooldownRemaining("mine:stone@1,2"));
        }
        check(!f.isCoolingDown("mine:stone@1,2"), "cooldown scade col tempo vissuto");
        check(f.offer(c("mine:stone@1,2", Band.ROLE_WORK, 50)).transition() == Transition.RESUME,
                "ripresa da checkpoint dopo cooldown");
        f.finish("mine:stone@1,2", Outcome.FAILED_RETRYABLE);
        check(f.cooldownRemaining("mine:stone@1,2") == 1200, "backoff raddoppia");

        // 6) FAILED_INVALID: cooldown lungo, successo azzera la storia.
        Commitment inv = new Commitment();
        inv.offer(c("chest@gone", Band.SUPPLY, 10));
        inv.finish("chest@gone", Outcome.FAILED_INVALID);
        check(inv.cooldownRemaining("chest@gone") >= 6000, "invalido: cooldown lungo");
        check(inv.active() == null, "invalido libera impegno");

        // 7) Watchdog: scala finita, heartbeat solo avvicinamento netto.
        Commitment w = new Commitment();
        w.offer(c("go:gate", Band.ROLE_WORK, 10));
        check(w.watchdog() == Recovery.NONE, "watchdog quieto all'inizio");
        check(!w.heartbeat("go:gate", 0.1), "micro-avvicinamento non e' progresso");
        w.advanceLived(Commitment.STALL_WINDOW_TICKS);
        check(w.watchdog() == Recovery.RECENTER, "stall 1: ricentra");
        check(w.heartbeat("go:gate", 1.5), "avvicinamento vero azzera watchdog");
        w.advanceLived(Commitment.STALL_WINDOW_TICKS - 1);
        check(w.watchdog() == Recovery.NONE, "finestra ripartita dopo progresso");
        Recovery[] ladder = {Recovery.RECENTER, Recovery.REPATH_TABOO,
                Recovery.RETURN_PORTAL, Recovery.CHANGE_STAND,
                Recovery.ABANDON_COOLDOWN};
        for (Recovery expected : ladder) {
            w.advanceLived(Commitment.STALL_WINDOW_TICKS);
            check(w.watchdog() == expected, "gradino " + expected);
        }
        check(w.active() == null && w.isCoolingDown("go:gate"),
                "abbandono garantito con cooldown, mai fermo infinito");

        // 8) Timeout di sessione dichiarato dal chiamante.
        Commitment t = new Commitment();
        t.offer(new Candidate("routine:chest", Band.SUPPLY, 10, true, 200, 600));
        t.advanceLived(201);
        check(t.watchdog() == Recovery.ABANDON_COOLDOWN, "timeout sessione abbandona");
        check(t.isCoolingDown("routine:chest"), "timeout lascia cooldown");

        // 9) Niente catch-up: delta enormi/negativi clampati.
        Commitment clock = new Commitment();
        check(clock.advanceLived(1_000_000) == Commitment.MAX_ADVANCE_PER_CALL,
                "advance clampato anti catch-up");
        check(clock.advanceLived(-500) == 0 && clock.livedTick() == 400,
                "delta negativo ignorato");

        // 10) INTERRUPTED sospende senza colpa; resume esplicito.
        Commitment s = new Commitment();
        s.offer(c("build", Band.PROJECT, 10));
        s.progress("build", 0.3, "fondamenta");
        check(s.finish("build", Outcome.INTERRUPTED).transition() == Transition.SUSPENDED,
                "interrotto sospeso");
        check(s.failures("build") == 0 && !s.isCoolingDown("build"),
                "interruzione senza colpa/cooldown");
        check(s.resumeSuspended().transition() == Transition.RESUME
                && s.active().checkpoint().equals("fondamenta"), "resume esplicito");

        // 11) Sospesi multipli: pericolo sopra famiglia sopra progetto,
        //     ripresa in ordine di fascia.
        Commitment stack = new Commitment();
        stack.offer(c("build", Band.PROJECT, 10));
        stack.progress("build", 0.4, "tetto");
        stack.offer(c("family", Band.FAMILY, 10));
        stack.offer(c("danger", Band.DANGER, 10));
        check(stack.suspendedCount() == 2, "due sospesi conservati");
        stack.finish("danger", Outcome.SUCCESS);
        check(stack.active().id().equals("family"), "riprende famiglia prima del progetto");
        stack.finish("family", Outcome.SUCCESS);
        check(stack.active().id().equals("build"), "poi riprende progetto");

        // 12) Roundtrip serializzazione + tolleranza dati sporchi.
        Commitment original = new Commitment();
        original.advanceLived(123);
        original.offer(c("build", Band.PROJECT, 10));
        original.progress("build", 0.6, "muri:3/4");
        original.offer(c("sleep", Band.NIGHT, 10));
        Commitment restored = Commitment.fromMap(original.toMap());
        check(restored.livedTick() == 123
                && restored.active().id().equals("sleep")
                && restored.topSuspended().checkpoint().equals("muri:3/4"),
                "roundtrip attivo+sospeso+checkpoint");
        check(Commitment.fromMap(null).active() == null, "null = stato pulito");
        check(Commitment.fromMap(Map.of("livedTick", "sporco")).livedTick() == 0,
                "dati sporchi clampati");

        // 13) Fascia 1-2 esente da cooldown (fuoco/pericolo non aspettano).
        Commitment hazard = new Commitment();
        hazard.offer(c("flee:fire", Band.HAZARD, 10));
        hazard.finish("flee:fire", Outcome.FAILED_RETRYABLE);
        check(hazard.isCoolingDown("flee:fire"), "hazard fallito in cooldown registrato");
        check(hazard.offer(c("flee:fire", Band.HAZARD, 10)).transition() == Transition.START,
                "hazard rientra subito nonostante cooldown");

        System.out.println("CommitmentTest OK (" + checks + " checks)");
    }
}
