import it.alex.npclife.objective.LeaderBoard;
import it.alex.npclife.objective.LeaderBoard.AssignReason;
import it.alex.npclife.objective.LeaderBoard.Candidate;
import it.alex.npclife.objective.LeaderBoard.Duty;
import it.alex.npclife.objective.LeaderBoard.Election;
import it.alex.npclife.objective.LeaderBoard.ElectionReason;
import it.alex.npclife.objective.LeaderBoard.Need;
import it.alex.npclife.objective.LeaderBoard.Plan;
import it.alex.npclife.objective.LeaderBoard.Worker;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Test puri leader/vice/successione/assegnazioni (solo JDK, -ea). */
public class LeaderBoardTest {
    static int checks = 0;
    static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }
    static void advance(LeaderBoard b, long ticks) {
        while (ticks > 0) ticks -= b.advanceLived(ticks);
    }
    static Candidate cand(UUID id, int trait) {
        return Candidate.builder(id).intelligence(trait).diligence(trait)
                .sociability(trait).courage(trait).creativity(trait).build();
    }
    static Worker worker(UUID id, String role) {
        return Worker.builder(id).role(role).build();
    }

    public static void main(String[] args) {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        UUID d = UUID.randomUUID(), e = UUID.randomUUID();

        // --- Scoring candidato ---
        Candidate strong = Candidate.builder(a).intelligence(90).diligence(90)
                .sociability(80).courage(70).creativity(60)
                .experience(30).successes(20).failures(2).build();
        Candidate weak = cand(b, 30);
        check(LeaderBoard.scoreOf(strong).total()
                > LeaderBoard.scoreOf(weak).total() + 30, "forte >> debole");
        check(LeaderBoard.scoreOf(strong).eligible(), "forte idoneo");
        Candidate elderSame = Candidate.builder(c).intelligence(90).diligence(90)
                .sociability(80).courage(70).creativity(60)
                .experience(30).successes(20).failures(2)
                .elder(true).ageDays(65).build();
        check(LeaderBoard.scoreOf(strong).total()
                - LeaderBoard.scoreOf(elderSame).total() > 15,
                "anzianita' penalizza");
        check(LeaderBoard.scoreOf(elderSame).eligible(),
                "anziano resta idoneo se serve");
        check(!LeaderBoard.isEligible(
                Candidate.builder(d).adult(false).ageDays(8).build()),
                "teen/bambino non guida");
        check(!LeaderBoard.isEligible(
                Candidate.builder(d).health01(0.1).build()),
                "salute critica non guida");
        check(!LeaderBoard.isEligible(
                Candidate.builder(d).present(false).build()), "assente non guida");
        // Storico: successi verificati battono fallimenti, neutro a meta'.
        double proven = LeaderBoard.scoreOf(Candidate.builder(a)
                .successes(10).failures(0).build()).trackRecord();
        double neutral = LeaderBoard.scoreOf(cand(a, 50)).trackRecord();
        double failed = LeaderBoard.scoreOf(Candidate.builder(a)
                .successes(0).failures(10).build()).trackRecord();
        check(proven > neutral && neutral > failed, "storico successi ordina");
        check(LeaderBoard.scoreOf(Candidate.builder(a).experience(1000).build())
                .experience() == 15.0, "esperienza satura");
        check(LeaderBoard.scoreOf(null).total() == 0
                && !LeaderBoard.isEligible(null), "null sicuro");

        // --- Prima elezione: leader + vice, deterministica ---
        LeaderBoard board = new LeaderBoard();
        Election el = board.elect(List.of(cand(b, 50), strong, cand(c, 60)),
                Set.of());
        check(el.leaderId().equals(a) && el.viceId().equals(c)
                && el.actingId().equals(a) && el.changed()
                && el.reason() == ElectionReason.FIRST_ELECTION,
                "prima elezione leader+vice: " + el);
        Election again = board.elect(List.of(cand(c, 60), strong, cand(b, 50)),
                Set.of());
        check(!again.changed() && again.leaderId().equals(a)
                && again.viceId().equals(c), "rie elezione stabile, ordine irrilevante");

        // --- Isteresi: sfidante poco migliore non scalza, nemmeno dopo mandato ---
        LeaderBoard hyst = new LeaderBoard();
        hyst.elect(List.of(cand(a, 50), cand(b, 40)), Set.of());
        Candidate slight = Candidate.builder(b).intelligence(70).diligence(50)
                .sociability(50).courage(50).creativity(50).build();
        advance(hyst, LeaderBoard.MIN_TENURE_TICKS + 400);
        Election kept = hyst.elect(List.of(cand(a, 50), slight), Set.of());
        check(kept.leaderId().equals(a) && !kept.changed()
                && kept.reason() == ElectionReason.KEPT,
                "sfidante entro margine: leader resta");

        // Sfidante molto migliore: prima del mandato resta, dopo vince.
        LeaderBoard chal = new LeaderBoard();
        chal.elect(List.of(cand(a, 50), cand(b, 40)), Set.of());
        advance(chal, 1_200);
        Election early = chal.elect(List.of(cand(a, 50), cand(b, 95)), Set.of());
        check(early.leaderId().equals(a), "mandato minimo protegge il leader");
        advance(chal, LeaderBoard.MIN_TENURE_TICKS);
        Election won = chal.elect(List.of(cand(a, 50), cand(b, 95)), Set.of());
        check(won.leaderId().equals(b) && won.changed()
                && won.reason() == ElectionReason.CHALLENGER_WON
                && won.viceId().equals(a), "sfidante oltre margine vince, ex vice");

        // --- Successione: leader morto, il vice subentra (continuita') ---
        LeaderBoard succ = new LeaderBoard();
        succ.elect(List.of(cand(a, 80), cand(b, 55)), Set.of()); // vice = b
        // c appena migliore di b: vice resta b (isteresi vice).
        Election viceKept = succ.elect(
                List.of(cand(a, 80), cand(b, 55), cand(c, 58)), Set.of());
        check(viceKept.viceId().equals(b), "vice stabile entro margine");
        Election promoted = succ.elect(List.of(cand(b, 55), cand(c, 58)),
                Set.of(a));
        check(promoted.leaderId().equals(b)
                && promoted.reason() == ElectionReason.LEADER_GONE
                && promoted.viceId().equals(c),
                "vice promosso anche se c vale poco di piu': " + promoted);

        // Vice troppo debole rispetto a un rientrato forte: vince il migliore.
        LeaderBoard succ2 = new LeaderBoard();
        succ2.elect(List.of(cand(a, 80), cand(b, 30)), Set.of());
        Election bestWins = succ2.elect(List.of(cand(b, 30), cand(c, 95)),
                Set.of(a));
        check(bestWins.leaderId().equals(c), "vice debole: succede il migliore");

        // --- Assenza: vice agisce subito, successione solo dopo grazia ---
        LeaderBoard absent = new LeaderBoard();
        absent.elect(List.of(cand(a, 80), cand(b, 60), cand(c, 50)), Set.of());
        Election acting = absent.elect(List.of(cand(b, 60), cand(c, 50)),
                Set.of());
        check(acting.leaderId().equals(a) && acting.actingId().equals(b)
                && !acting.changed(), "leader assente: vice agisce, carica resta");
        check(absent.actingLeaderId(List.of(cand(b, 60), cand(c, 50)))
                .equals(b), "actingLeaderId senza rieleggere");
        advance(absent, LeaderBoard.ABSENT_GRACE_TICKS - 400);
        Election stillGrace = absent.elect(List.of(cand(b, 60), cand(c, 50)),
                Set.of());
        check(stillGrace.leaderId().equals(a), "entro grazia niente successione");
        // Rientro: timer azzerato.
        Election back = absent.elect(
                List.of(cand(a, 80), cand(b, 60), cand(c, 50)), Set.of());
        check(back.actingId().equals(a) && absent.leaderAbsentTicks() == 0,
                "rientro azzera assenza");
        absent.elect(List.of(cand(b, 60), cand(c, 50)), Set.of());
        advance(absent, LeaderBoard.ABSENT_GRACE_TICKS);
        Election timedOut = absent.elect(List.of(cand(b, 60), cand(c, 50)),
                Set.of());
        check(timedOut.leaderId().equals(b)
                && timedOut.reason() == ElectionReason.LEADER_ABSENT_TIMEOUT,
                "assenza oltre grazia: successione al vice");

        // Presente ma salute critica: successione immediata, senza grazia.
        LeaderBoard sick = new LeaderBoard();
        sick.elect(List.of(cand(a, 80), cand(b, 60)), Set.of());
        Election sickEl = sick.elect(List.of(
                Candidate.builder(a).intelligence(80).diligence(80)
                        .sociability(80).courage(80).creativity(80)
                        .health01(0.1).build(), cand(b, 60)), Set.of());
        check(sickEl.leaderId().equals(b)
                && sickEl.reason() == ElectionReason.LEADER_INELIGIBLE,
                "leader in salute critica sostituito subito");

        // --- Ritiro anziano con successore adulto valido ---
        Candidate elderLeader = Candidate.builder(a).intelligence(80)
                .diligence(80).sociability(80).courage(80).creativity(80)
                .experience(30).successes(10).elder(true).ageDays(65).build();
        Candidate adultSucc = Candidate.builder(b).intelligence(60)
                .diligence(60).sociability(60).courage(60).creativity(60)
                .experience(10).successes(5).failures(1).build();
        LeaderBoard retire = new LeaderBoard();
        Election elderEl = retire.elect(List.of(elderLeader, adultSucc), Set.of());
        check(elderEl.leaderId().equals(a), "anziano esperto puo' guidare");
        advance(retire, 1_200);
        check(retire.elect(List.of(elderLeader, adultSucc), Set.of())
                .leaderId().equals(a), "ritiro non istantaneo");
        advance(retire, LeaderBoard.MIN_TENURE_TICKS);
        Election retired = retire.elect(List.of(elderLeader, adultSucc), Set.of());
        check(retired.leaderId().equals(b)
                && retired.reason() == ElectionReason.LEADER_RETIRED_ELDER
                && retired.viceId().equals(a),
                "anziano si ritira, resta vice/consigliere");
        // Solo anziani: niente vuoto di comando.
        LeaderBoard eldersOnly = new LeaderBoard();
        eldersOnly.elect(List.of(elderLeader), Set.of());
        advance(eldersOnly, LeaderBoard.MIN_TENURE_TICKS + 400);
        check(eldersOnly.elect(List.of(elderLeader), Set.of())
                .leaderId().equals(a), "solo anziani: anziano resta");

        // --- Nessun idoneo: vacante, poi si riempie ---
        LeaderBoard vacant = new LeaderBoard();
        Election none = vacant.elect(List.of(
                Candidate.builder(a).adult(false).ageDays(8).build()), Set.of());
        check(none.leaderId() == null && none.actingId() == null
                && none.reason() == ElectionReason.NO_ELIGIBLE, "carica vacante");
        check(vacant.elect(List.of(cand(b, 50)), Set.of()).leaderId().equals(b),
                "adulto idoneo riempie la vacante");

        // --- Assegnazioni: ruolo, priorita', uno a testa, leader fuori ---
        LeaderBoard assign = new LeaderBoard();
        assign.elect(List.of(cand(a, 80), cand(b, 60), cand(c, 50), cand(d, 50)),
                Set.of()); // leader a, vice b
        Plan plan = assign.assign(
                List.of(Need.of("legno", 70, "taglialegna"),
                        Need.of("cibo", 80, "cacciatore")),
                List.of(worker(a, "taglialegna"), worker(b, "cacciatore"),
                        Worker.builder(c).role("taglialegna")
                                .distanceBlocks(30).build(),
                        worker(d, "raccoglitore")),
                a, false);
        check(plan.assignments().size() == 2 && !plan.leaderWorking(),
                "due incarichi, leader coordina");
        check(plan.assignments().get(0).kind().equals("cibo")
                && plan.assignments().get(0).workerId().equals(b),
                "priorita' alta prima, vice lavora normalmente");
        check(plan.assignments().get(1).workerId().equals(c)
                && plan.assignments().get(1).reason() == AssignReason.ROLE_FIT,
                "ruolo adatto batte leader escluso e generico vicino");
        check(plan.assignments().get(0).orderTextIt().contains("cibo"),
                "ordine breve per tipo");
        check(assign.assignedKindOf(b).equals("cibo"), "incarico registrato");

        // Vicinanza/carico/abilita' ordinano a parita' di ruolo.
        Plan near = new LeaderBoard().assign(
                List.of(Need.of("legno", 70, "taglialegna")),
                List.of(Worker.builder(b).role("taglialegna")
                                .distanceBlocks(60).load(2).build(),
                        Worker.builder(c).role("taglialegna")
                                .distanceBlocks(5).skill01(0.9).build()),
                a, false);
        check(near.assignments().get(0).workerId().equals(c),
                "vicino, abile e scarico vince");
        // Indisponibili esclusi: dorme/mangia (available=false), carico pieno.
        Plan busy = new LeaderBoard().assign(
                List.of(Need.of("legno", 70, "taglialegna")),
                List.of(Worker.builder(b).role("taglialegna")
                                .available(false).build(),
                        Worker.builder(c).role("taglialegna")
                                .load(LeaderBoard.MAX_LOAD).build(),
                        worker(d, "raccoglitore")),
                a, false);
        check(busy.assignments().get(0).workerId().equals(d),
                "indisponibili saltati, generico disponibile lavora");
        // Slot multipli: due lavoratori sullo stesso bisogno.
        Plan slots = new LeaderBoard().assign(
                List.of(new Need("legno", 70, 2, "taglialegna", false)),
                List.of(worker(b, "taglialegna"), worker(c, "taglialegna"),
                        worker(d, "taglialegna")),
                a, false);
        check(slots.assignments().size() == 2
                && !slots.assignments().get(0).workerId()
                        .equals(slots.assignments().get(1).workerId()),
                "slot paralleli a persone diverse");

        // Campo da 4: 3 bisogni = leader coordina; 4 bisogni = lavora anche lui
        // sul bisogno scoperto meno urgente, nessuno resta scoperto.
        List<Worker> camp4 = List.of(worker(a, "custode"), worker(b, "taglialegna"),
                worker(c, "cacciatore"), worker(d, "minatore"));
        Plan three = new LeaderBoard().assign(
                List.of(Need.of("cibo", 80, "cacciatore"),
                        Need.of("legno", 70, "taglialegna"),
                        Need.of("pietra", 60, "minatore")),
                camp4, a, false);
        check(three.assignments().size() == 3 && !three.leaderWorking(),
                "campo da 4, 3 bisogni: leader non si sporca le mani");
        Plan four = new LeaderBoard().assign(
                List.of(Need.of("cibo", 80, "cacciatore"),
                        Need.of("legno", 70, "taglialegna"),
                        Need.of("pietra", 60, "minatore"),
                        Need.of("lana", 50, "raccoglitore")),
                camp4, a, false);
        check(four.assignments().size() == 4 && four.leaderWorking()
                && four.unassignedKinds().isEmpty(),
                "campo da 4, 4 bisogni: nessuno scoperto");
        check(four.assignments().stream()
                .filter(x -> x.leaderWorking()).findFirst().orElseThrow()
                .kind().equals("lana"), "leader prende il bisogno residuo");
        check(four.assignments().stream()
                .filter(x -> x.leaderWorking()).findFirst().orElseThrow()
                .reason() == AssignReason.LEADER_ONLY_OPTION, "motivo only-option");

        // Emergenza: leader lavora, ma prima gli altri se pari; se e' l'unico
        // col ruolo giusto, va lui.
        Plan emergEqual = new LeaderBoard().assign(
                List.of(Need.of("difesa", 90, "guardia").asEmergency()),
                List.of(worker(a, "guardia"), worker(b, "guardia")), a, false);
        check(emergEqual.assignments().get(0).workerId().equals(b)
                && !emergEqual.leaderWorking(),
                "emergenza a pari merito: prima il cittadino");
        Plan emergFit = new LeaderBoard().assign(
                List.of(Need.of("difesa", 90, "guardia").asEmergency()),
                List.of(worker(a, "guardia"), worker(b, "cuoco")), a, false);
        check(emergFit.assignments().get(0).workerId().equals(a)
                && emergFit.assignments().get(0).reason()
                        == AssignReason.LEADER_EMERGENCY,
                "emergenza, unico col ruolo: leader in prima linea");
        Plan emergGlobal = new LeaderBoard().assign(
                List.of(Need.of("cibo", 80, "cacciatore")),
                List.of(worker(a, "cacciatore")), a, true);
        check(emergGlobal.leaderWorking(), "emergenza generale: leader lavora");

        // --- Fallimenti: memoria, cooldown, riassegnazione a un altro ---
        LeaderBoard fail = new LeaderBoard();
        Plan first = fail.assign(List.of(Need.of("legno", 70, "taglialegna")),
                List.of(worker(b, "taglialegna"), worker(c, "taglialegna")),
                a, false);
        UUID firstWorker = first.assignments().get(0).workerId();
        long cd1 = fail.reportFailure(firstWorker, "legno", "alberi irraggiungibili");
        check(cd1 == LeaderBoard.FAILURE_COOLDOWN_BASE_TICKS
                && fail.failureCooldownRemaining(firstWorker, "legno") == cd1,
                "cooldown base dopo fallimento");
        Plan reassigned = fail.assign(
                List.of(Need.of("legno", 70, "taglialegna")),
                List.of(worker(b, "taglialegna"), worker(c, "taglialegna")),
                a, false);
        check(!reassigned.assignments().get(0).workerId().equals(firstWorker),
                "riassegnato a un altro, non allo stesso");
        long cd2 = fail.reportFailure(firstWorker, "legno", "di nuovo");
        check(cd2 == cd1 * 2, "cooldown esponenziale");
        advance(fail, cd2);
        check(fail.failureCooldownRemaining(firstWorker, "legno") == 0,
                "cooldown scade in tick vissuti");
        fail.reportSuccess(firstWorker, "legno");
        check(fail.failureCount(firstWorker, "legno") == 0,
                "successo azzera memoria");

        // Tipo fallito da tutti: cooldown di campo, nessuno rimandato a vuoto.
        LeaderBoard kindFail = new LeaderBoard();
        kindFail.reportFailure(b, "lana", "niente pecore");
        kindFail.reportFailure(c, "lana", "niente pecore");
        check(!kindFail.kindOnCooldown("lana"), "2 fallimenti: ancora si prova");
        kindFail.reportFailure(d, "lana", "niente pecore");
        check(kindFail.kindOnCooldown("lana"), "3 fallimenti: tipo in cooldown");
        Plan blocked = kindFail.assign(List.of(Need.of("lana", 85, "raccoglitore")),
                List.of(worker(a, "raccoglitore"), worker(e, "raccoglitore")),
                a, false);
        check(blocked.assignments().isEmpty()
                && blocked.unassignedKinds().equals(List.of("lana"))
                && blocked.unassignedReasons().get("lana").contains("cooldown"),
                "bisogno bloccato con motivo, leader non rimanda nessuno");
        kindFail.reportSuccess(e, "lana");
        check(!kindFail.kindOnCooldown("lana"), "successo sblocca il tipo");

        // --- Controllo incarichi fermi ---
        LeaderBoard stale = new LeaderBoard();
        stale.assign(List.of(Need.of("pietra", 60, "minatore")),
                List.of(worker(b, "minatore")), a, false);
        advance(stale, 2_000);
        check(stale.staleAssignments(1_200).size() == 1
                && stale.staleAssignments(1_200).get(0).workerId().equals(b),
                "incarico fermo rilevato");
        check(stale.markProgress(b) && stale.staleAssignments(1_200).isEmpty(),
                "progresso vero resetta il controllo");
        check(!stale.markProgress(c), "progresso solo dell'incaricato");

        // --- Routine ispezione: mai fermo, problemi prima ---
        LeaderBoard duty = new LeaderBoard();
        check(duty.nextDuty(false, false) == Duty.INSPECT_STORES, "routine casse");
        advance(duty, LeaderBoard.DUTY_TICKS);
        check(duty.nextDuty(false, false) == Duty.CHECK_WORKERS, "routine controllo");
        advance(duty, LeaderBoard.DUTY_TICKS);
        check(duty.nextDuty(false, false) == Duty.INSPECT_SITE, "routine cantiere");
        advance(duty, LeaderBoard.DUTY_TICKS);
        check(duty.nextDuty(false, false) == Duty.PLAN_NEXT, "routine piano");
        check(duty.nextDuty(true, false) == Duty.ASSIGN_ORDERS,
                "bisogni scoperti interrompono la routine");
        check(duty.nextDuty(true, true) == Duty.CHECK_WORKERS,
                "fermi/falliti prima di tutto");

        // --- Niente catch-up ---
        LeaderBoard clock = new LeaderBoard();
        check(clock.advanceLived(1_000_000L) == LeaderBoard.MAX_ADVANCE_PER_CALL
                && clock.livedTick() == LeaderBoard.MAX_ADVANCE_PER_CALL,
                "avanzamento clampato anti catch-up");
        check(clock.advanceLived(-50) == 0, "tempo non torna indietro");

        // --- Persistenza a primitivi ---
        LeaderBoard persist = new LeaderBoard();
        persist.elect(List.of(cand(a, 80), cand(b, 60), cand(c, 50)), Set.of());
        persist.assign(List.of(Need.of("legno", 70, "taglialegna")),
                List.of(worker(b, "taglialegna"), worker(c, "taglialegna")),
                a, false);
        persist.reportFailure(c, "ferro", "niente ferro");
        advance(persist, 800);
        Map<String, Object> map = persist.toMap();
        LeaderBoard restored = LeaderBoard.fromMap(map);
        check(restored.leaderId().equals(a) && restored.viceId().equals(b),
                "leader/vice sopravvivono al reload");
        check(restored.livedTick() == persist.livedTick()
                && restored.leaderTenureTicks() == persist.leaderTenureTicks(),
                "mandato in tick vissuti, niente tempo regalato");
        check(restored.failureCooldownRemaining(c, "ferro")
                == persist.failureCooldownRemaining(c, "ferro"),
                "cooldown fallimento sopravvive");
        check("legno".equals(restored.assignedKindOf(b))
                || "legno".equals(restored.assignedKindOf(c)),
                "incarico in corso sopravvive");
        Election afterReload = restored.elect(
                List.of(cand(a, 80), cand(b, 60), cand(c, 50)), Set.of());
        check(!afterReload.changed() && afterReload.leaderId().equals(a),
                "reload non cambia leader");
        // Dati sporchi/futuri: clamp e salta, mai eccezioni.
        LeaderBoard dirty = LeaderBoard.fromMap(Map.of(
                "livedTick", 100L, "leader", "non-un-uuid", "vice", a.toString(),
                "leaderSince", 999_999L, "absentSince", 999_999L,
                "failures", List.of(
                        Map.of("worker", "x", "kind", "legno", "count", 2),
                        Map.of("worker", b.toString(), "kind", "legno",
                                "count", 500, "until", 5_000L)),
                "assignments", List.of(
                        Map.of("worker", b.toString(), "kind", "cibo",
                                "issued", 999_999L, "lastProgress", 999_999L))));
        check(dirty.leaderId() == null && dirty.failureCount(b, "legno") == 99
                && dirty.staleAssignments(0).isEmpty(),
                "dati sporchi clampati, tempi futuri tagliati");
        check(LeaderBoard.fromMap(null).leaderId() == null, "mappa null sicura");
        check(persist.summary().contains("leader["), "summary debug");

        System.out.println("LeaderBoardTest OK (" + checks + " controlli)");
    }
}
