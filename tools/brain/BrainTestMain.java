import it.alex.npclife.brain.BrainCodec;
import it.alex.npclife.brain.DecisionCandidate;
import it.alex.npclife.brain.DecisionContext;
import it.alex.npclife.brain.DecisionEngine;
import it.alex.npclife.brain.ExperienceMemory;
import it.alex.npclife.brain.GoalKind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Verifica headless del package brain (logica pura, solo JDK).
 * Eseguire con tools/brain/run_brain_tests.sh. Esce con codice != 0
 * (AssertionError) al primo controllo fallito.
 *
 * Copertura: obiettivi concorrenti fame/viaggio/lavoro/famiglia/
 * sicurezza, urgenza quadratica, costi/rischi/veti, impegno/
 * interruzione/ripresa/backoff, memoria episodica/luoghi/aiuto/
 * pericoli/abilita'/preferenze con tetti e decadimento, niente
 * catch-up, serializzazione primitiva NBT-friendly.
 */
public final class BrainTestMain {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FALLITO: " + msg);
    }

    private static void near(double actual, double expected, double eps, String msg) {
        check(Double.isFinite(actual) && Math.abs(actual - expected) <= eps,
                msg + " (atteso ~" + expected + ", ottenuto " + actual + ")");
    }

    private static DecisionCandidate cand(String id, GoalKind kind) {
        return DecisionCandidate.builder(id, kind).build();
    }

    public static void main(String[] args) {
        testUrgencyAndCompetingGoals();
        testSafetyEmergencyAndVetoes();
        testCostsRisksAndPersonality();
        testCommitmentInterruptResume();
        testFailureBackoffAndExpiry();
        testNoCatchUpAndDeterminism();
        testCandidateCap();
        testEpisodicMemory();
        testPlaceMemory();
        testPersonHelpMemory();
        testSkillsAndPreferences();
        testMemoryBiasFeedsDecision();
        testSerialization();
        System.out.println("BrainTestMain: " + checks + " controlli OK");
    }

    // ---------- Decisione: obiettivi concorrenti ----------

    private static void testUrgencyAndCompetingGoals() {
        near(DecisionEngine.urgency(80, 1.0), 0.04, 1e-9, "urgenza a 80 quasi nulla");
        near(DecisionEngine.urgency(20, 1.0), 0.64, 1e-9, "urgenza quadratica a 20");
        near(DecisionEngine.urgency(0, 1.0), 1.0, 1e-9, "urgenza a zero satura");
        check(DecisionEngine.urgency(Double.NaN, 1.0) >= 0, "urgenza NaN sicura");

        List<DecisionCandidate> all = List.of(
                DecisionCandidate.builder("eat:bread", GoalKind.EAT)
                        .hungerRelief(0.95).opportunity(0.95).distanceBlocks(2).build(),
                DecisionCandidate.builder("work:mine_log", GoalKind.WORK)
                        .workProgress(0.85).projectFit(0.9).opportunity(0.8)
                        .distanceBlocks(18).timeTicks(2000).build(),
                DecisionCandidate.builder("travel:caravan_out", GoalKind.TRAVEL)
                        .travelProgress(0.9).projectFit(0.85).obligation(0.7)
                        .distanceBlocks(14).timeTicks(6000).build(),
                DecisionCandidate.builder("family:share_food", GoalKind.FAMILY)
                        .familyValue(0.9).socialGain(0.5).socialValue(0.9)
                        .opportunity(0.9).distanceBlocks(6).build(),
                DecisionCandidate.builder("safety:go_home", GoalKind.SAFETY)
                        .safetyGain(0.9).opportunity(0.9).distanceBlocks(10).build());

        // Sazio e tranquillo, pressione lavoro alta: vince il lavoro.
        var workDay = DecisionContext.builder().foodLevel(18).workPressure(0.9)
                .travelPressure(0.1).familyPressure(0.1).seed(42).build();
        var d1 = new DecisionEngine().decide(workDay, all);
        check(d1.chosen().id().equals("work:mine_log"),
                "giornata di lavoro -> lavoro, ottenuto " + d1.chosen().id());

        // Affamato (foodLevel 3 = soddisfazione 15, critico): vince mangiare.
        var hungry = DecisionContext.builder().foodLevel(3).workPressure(0.9)
                .travelPressure(0.8).familyPressure(0.5).seed(42).build();
        var d2 = new DecisionEngine().decide(hungry, all);
        check(d2.chosen().id().equals("eat:bread"),
                "fame critica batte lavoro/viaggio, ottenuto " + d2.chosen().id());
        check(d2.ranked().get(0).criticalBonus() >= 30, "bonus critico fame applicato");

        // Figlio in difficolta' (pressione famiglia massima): vince la famiglia.
        var familyCrisis = DecisionContext.builder().foodLevel(16).workPressure(0.6)
                .familyPressure(1.0).familySatisfaction(20).hasDependents(true)
                .familyOrientation(80).seed(42).build();
        var d3 = new DecisionEngine().decide(familyCrisis, all);
        check(d3.chosen().id().equals("family:share_food"),
                "crisi familiare batte lavoro, ottenuto " + d3.chosen().id());

        // Carovana in partenza (pressione viaggio + scadenza): vince il viaggio.
        List<DecisionCandidate> travelSoon = List.of(
                all.get(0), all.get(1),
                DecisionCandidate.builder("travel:caravan_out", GoalKind.TRAVEL)
                        .travelProgress(0.95).projectFit(1.0).obligation(0.95)
                        .opportunity(1.0).deadlineTicksRemaining(0)
                        .distanceBlocks(14).timeTicks(6000).build(),
                all.get(3), all.get(4));
        var caravan = DecisionContext.builder().foodLevel(17).workPressure(0.5)
                .travelPressure(1.0).familyPressure(0.1).seed(42).build();
        var d4 = new DecisionEngine().decide(caravan, travelSoon);
        check(d4.chosen().id().equals("travel:caravan_out"),
                "carovana in scadenza batte lavoro, ottenuto " + d4.chosen().id());

        // Minaccia moderata di notte, fuori casa: la sicurezza sale in testa
        // rispetto alla stessa situazione tranquilla.
        var calm = DecisionContext.builder().foodLevel(16).workPressure(0.5).seed(7).build();
        var threatened = DecisionContext.builder().foodLevel(16).workPressure(0.5)
                .threat(0.75, 12).night(true).darkness(0.9).fear(60).seed(7).build();
        double safetyCalm = scoreOf(new DecisionEngine().rank(calm, all), "safety:go_home");
        double safetyThreat = scoreOf(new DecisionEngine().rank(threatened, all), "safety:go_home");
        check(safetyThreat > safetyCalm + 15,
                "minaccia alza molto la sicurezza (" + safetyCalm + " -> " + safetyThreat + ")");
        double workThreat = scoreOf(new DecisionEngine().rank(threatened, all), "work:mine_log");
        check(safetyThreat > workThreat, "sotto minaccia sicurezza sopra lavoro");

        // Multi-beneficio: mangiare coi figli vale piu' che mangiare da solo
        // a parita' di fame (noisy-or, non somma piatta).
        var solo = DecisionCandidate.builder("eat:solo", GoalKind.EAT)
                .hungerRelief(0.9).opportunity(0.8).build();
        var together = DecisionCandidate.builder("eat:family", GoalKind.EAT)
                .hungerRelief(0.9).familyValue(0.8).socialGain(0.5)
                .socialValue(0.8).opportunity(0.8).build();
        var both = DecisionContext.builder().foodLevel(8).familyPressure(0.8)
                .familySatisfaction(30).socialSatisfaction(40).seed(1).build();
        var ranked = new DecisionEngine().rank(both, List.of(solo, together));
        check(ranked.get(0).candidateId().equals("eat:family"),
                "azione multi-beneficio premiata");
    }

    private static double scoreOf(List<DecisionEngine.ScoreBreakdown> ranked, String id) {
        for (var s : ranked) if (s.candidateId().equals(id)) return s.total();
        throw new AssertionError("candidata assente: " + id);
    }

    private static void testSafetyEmergencyAndVetoes() {
        var eat = DecisionCandidate.builder("eat:bread", GoalKind.EAT)
                .hungerRelief(0.95).opportunity(1).build();
        var flee = DecisionCandidate.builder("safety:flee", GoalKind.SAFETY)
                .safetyGain(0.95).opportunity(1).distanceBlocks(12).build();
        var work = cand("work:mine", GoalKind.WORK);

        // Creeper vicino + fame critica: prima si fugge, sempre.
        var emergency = DecisionContext.builder().foodLevel(2)
                .threat(0.9, 4).seed(3).build();
        check(DecisionEngine.isEmergency(emergency), "emergenza riconosciuta");
        var d = new DecisionEngine().decide(emergency, List.of(eat, work, flee));
        check(d.chosen().id().equals("safety:flee") && d.emergencySafety(),
                "emergenza: fuga batte fame critica");
        check(d.ranked().stream().filter(s -> !s.candidateId().equals("safety:flee"))
                        .allMatch(s -> !s.eligible()),
                "emergenza: non-sicurezza ineleggibile");

        // Emergenza senza candidata di sicurezza: il motore lo dichiara,
        // il chiamante fugge con la logica esistente.
        var d2 = new DecisionEngine().decide(emergency, List.of(eat, work));
        check(d2.transition() == DecisionEngine.Transition.EMERGENCY && d2.chosen() == null,
                "emergenza senza sicurezza dichiarata");

        // Soccorso familiare con forte guadagno sicurezza ammesso in emergenza.
        var rescue = DecisionCandidate.builder("family:rescue_child", GoalKind.FAMILY)
                .familyValue(1).safetyGain(0.85).opportunity(1).build();
        var d3 = new DecisionEngine().decide(emergency, List.of(eat, rescue));
        check(d3.chosen() != null && d3.chosen().id().equals("family:rescue_child"),
                "soccorso familiare ammesso in emergenza");

        // Veto duro: mai scelto, nemmeno da affamati.
        var stealImpossible = DecisionCandidate.builder("eat:steal", GoalKind.EAT)
                .hungerRelief(1).opportunity(1).hardVeto("nessun cibo raggiungibile").build();
        var starving = DecisionContext.builder().foodLevel(0).seed(3).build();
        var d4 = new DecisionEngine().decide(starving, List.of(stealImpossible, work));
        check(!d4.chosen().id().equals("eat:steal"), "veto duro mai superato");

        // Quasi-veto (rubare con testimoni) superabile in disperazione,
        // ma non da sazi: stessa candidata, esiti opposti.
        var stealRisky = DecisionCandidate.builder("eat:steal_bread", GoalKind.EAT)
                .hungerRelief(0.95).opportunity(0.9).vetoFactor(0.2).moralCost(0.8).build();
        var idle = DecisionCandidate.builder("social:chat", GoalKind.SOCIAL)
                .socialGain(0.6).opportunity(0.8).routine(0.6).build();
        var fed = DecisionContext.builder().foodLevel(19).socialSatisfaction(40)
                .honesty(80).seed(3).build();
        check(new DecisionEngine().decide(fed, List.of(stealRisky, idle))
                        .chosen().id().equals("social:chat"),
                "sazio e onesto: niente furto quasi-vetato");
        var desperate = DecisionContext.builder().foodLevel(1).socialSatisfaction(90)
                .honesty(80).seed(3).build();
        check(new DecisionEngine().decide(desperate, List.of(stealRisky, idle))
                        .chosen().id().equals("eat:steal_bread"),
                "disperato: quasi-veto superato per mangiare");
    }

    private static void testCostsRisksAndPersonality() {
        var nearSafe = DecisionCandidate.builder("work:near", GoalKind.WORK)
                .workProgress(0.8).projectFit(0.8).opportunity(0.8)
                .distanceBlocks(8).timeTicks(1000).risk(0.02, 0.3).build();
        var farDangerous = DecisionCandidate.builder("work:far", GoalKind.WORK)
                .workProgress(0.85).projectFit(0.85).opportunity(0.8)
                .distanceBlocks(220).timeTicks(9000).risk(0.5, 0.9)
                .knownDanger(0.8).build();
        var ctx = DecisionContext.builder().workPressure(0.8).seed(9).build();
        var ranked = new DecisionEngine().rank(ctx, List.of(farDangerous, nearSafe));
        check(ranked.get(0).candidateId().equals("work:near"),
                "costi/rischi: vicino e sicuro batte lontano pericoloso");
        check(ranked.get(1).riskCost() > 10, "costo rischio esplicito e grande");
        check(ranked.get(1).distanceCost() <= 12, "costo distanza cappato (log)");

        // Coraggioso vs prudente/spaventato: stesso rischio, costi diversi.
        var brave = DecisionContext.builder().workPressure(0.8)
                .courage(95).caution(10).fear(0).seed(9).build();
        var fearful = DecisionContext.builder().workPressure(0.8)
                .courage(10).caution(95).fear(90).seed(9).build();
        double braveRisk = new DecisionEngine().rank(brave, List.of(farDangerous)).get(0).riskCost();
        double fearfulRisk = new DecisionEngine().rank(fearful, List.of(farDangerous)).get(0).riskCost();
        check(fearfulRisk > braveRisk * 1.8,
                "personalita' modula il rischio (" + braveRisk + " vs " + fearfulRisk + ")");

        // Viaggio lungo non strutturalmente vetato dalla distanza:
        // costo distanza del viaggio < costo di un lavoro altrettanto lontano.
        var longTravel = DecisionCandidate.builder("travel:far_camp", GoalKind.TRAVEL)
                .travelProgress(0.9).distanceBlocks(500).timeTicks(20000).build();
        var longWork = DecisionCandidate.builder("work:far_site", GoalKind.WORK)
                .workProgress(0.9).distanceBlocks(500).timeTicks(20000).build();
        var r = new DecisionEngine().rank(ctx, List.of(longTravel, longWork));
        double travelDist = r.stream().filter(s -> s.candidateId().equals("travel:far_camp"))
                .findFirst().orElseThrow().distanceCost();
        double workDist = r.stream().filter(s -> s.candidateId().equals("work:far_site"))
                .findFirst().orElseThrow().distanceCost();
        check(travelDist < workDist && travelDist <= 12,
                "distanza viaggio scontata e cappata");

        // Input sporco: mai NaN/infiniti nei punteggi.
        var dirty = DecisionCandidate.builder("work:dirty", GoalKind.WORK)
                .workProgress(Double.NaN).distanceBlocks(Double.POSITIVE_INFINITY)
                .risk(Double.NaN, 5).memoryBias(99).build();
        var dirtyCtx = DecisionContext.builder().hungerSatisfaction(Double.NaN)
                .threat(Double.NaN, -5).build();
        var dirtyScore = new DecisionEngine().rank(dirtyCtx, List.of(dirty)).get(0);
        check(Double.isFinite(dirtyScore.total()), "punteggio finito con input sporco");
    }

    private static void testCommitmentInterruptResume() {
        DecisionEngine engine = new DecisionEngine();
        var work = DecisionCandidate.builder("work:build_house", GoalKind.WORK)
                .workProgress(0.9).projectFit(0.95).opportunity(0.85)
                .distanceBlocks(10).timeTicks(4000).minCommitmentTicks(200).build();
        var chat = DecisionCandidate.builder("social:chat", GoalKind.SOCIAL)
                .socialGain(0.85).socialValue(0.8).opportunity(0.95)
                .routine(0.7).distanceBlocks(4).build();
        var eat = DecisionCandidate.builder("eat:bread", GoalKind.EAT)
                .hungerRelief(0.95).opportunity(0.95).distanceBlocks(2).build();

        var morning = DecisionContext.builder().foodLevel(16).workPressure(0.85)
                .socialSatisfaction(45).seed(11).build();
        var start = engine.decide(morning, List.of(work, chat, eat));
        check(start.transition() == DecisionEngine.Transition.START
                && start.chosen().id().equals("work:build_house"), "inizio lavoro");
        check(engine.reportProgress("work:build_house", 0.45, "muri:2/4"),
                "progresso registrato");
        check(!engine.reportProgress("work:altro", 0.5, ""), "progresso altrui rifiutato");

        // Subito dopo, la chiacchiera punteggia un po' di piu' ma non
        // interrompe: tempo minimo + margine di cambio proteggono.
        engine.advanceLivedTicks(50);
        var tempted = DecisionContext.builder().foodLevel(16).workPressure(0.55)
                .socialSatisfaction(25).seed(11).build();
        var hold = engine.decide(tempted, List.of(work, chat, eat));
        check(hold.transition() == DecisionEngine.Transition.CONTINUE
                && hold.chosen().id().equals("work:build_house"),
                "impegno tiene contro sfidante ravvicinato, ottenuto " + hold.transition());

        // Fame critica: interrompe subito, lavoro sospeso con checkpoint.
        engine.advanceLivedTicks(50);
        var starving = DecisionContext.builder().foodLevel(3).workPressure(0.85)
                .seed(11).build();
        var interrupt = engine.decide(starving, List.of(work, chat, eat));
        check(interrupt.transition() == DecisionEngine.Transition.INTERRUPT
                && interrupt.chosen().id().equals("eat:bread"),
                "fame critica interrompe il lavoro");
        check(interrupt.suspendedNow() != null
                && interrupt.suspendedNow().id().equals("work:build_house")
                && interrupt.suspendedNow().checkpoint().equals("muri:2/4")
                && Math.abs(interrupt.suspendedNow().progress() - 0.45) < 1e-9,
                "lavoro sospeso con progresso e checkpoint");

        // Mangiato: si riprende il lavoro sospeso, non si ricomincia da zero.
        check(engine.reportCompleted("eat:bread"), "pasto completato");
        engine.advanceLivedTicks(100);
        var resume = engine.decide(morning, List.of(work, chat, eat));
        check(resume.transition() == DecisionEngine.Transition.RESUME
                && resume.chosen().id().equals("work:build_house"),
                "ripresa del lavoro sospeso, ottenuto " + resume.transition());
        check(engine.current() != null
                && Math.abs(engine.current().progress() - 0.45) < 1e-9
                && engine.current().checkpoint().equals("muri:2/4"),
                "ripresa conserva progresso/checkpoint");
        check(engine.suspended().isEmpty(), "pila sospesi svuotata dopo ripresa");

        // Emergenza durante il lavoro: sospensione immediata.
        engine.advanceLivedTicks(20);
        var flee = DecisionCandidate.builder("safety:flee", GoalKind.SAFETY)
                .safetyGain(0.95).opportunity(1).build();
        var emergency = DecisionContext.builder().foodLevel(16)
                .threat(0.95, 3).seed(11).build();
        var fled = engine.decide(emergency, List.of(work, flee));
        check(fled.chosen().id().equals("safety:flee")
                && engine.suspended().size() == 1,
                "emergenza sospende il lavoro e fugge");

        // Interruzione esterna esplicita.
        DecisionEngine e2 = new DecisionEngine();
        e2.decide(morning, List.of(work, chat));
        e2.reportProgress("work:build_house", 0.3, "fondamenta");
        var suspended = e2.interruptCurrent();
        check(suspended != null && e2.current() == null && e2.suspended().size() == 1,
                "interruptCurrent sospende");

        // Obiettivo non riprendibile senza progresso: abbandonato, non sospeso.
        DecisionEngine e3 = new DecisionEngine();
        var oneShot = DecisionCandidate.builder("social:wave", GoalKind.SOCIAL)
                .socialGain(0.9).opportunity(1).resumable(false).build();
        e3.decide(DecisionContext.builder().socialSatisfaction(20).seed(1).build(),
                List.of(oneShot));
        check(e3.interruptCurrent() == null && e3.suspended().isEmpty(),
                "one-shot senza progresso non occupa la pila");
    }

    private static void testFailureBackoffAndExpiry() {
        DecisionEngine engine = new DecisionEngine();
        var mine = DecisionCandidate.builder("work:mine_iron", GoalKind.WORK)
                .workProgress(0.9).projectFit(0.9).opportunity(0.9).build();
        var chat = DecisionCandidate.builder("social:chat", GoalKind.SOCIAL)
                .socialGain(0.7).opportunity(0.8).build();
        var ctx = DecisionContext.builder().workPressure(0.9)
                .socialSatisfaction(50).seed(5).build();
        engine.decide(ctx, List.of(mine, chat));
        engine.reportProgress("work:mine_iron", 0.2, "filone trovato");

        // Primo fallimento: sospeso con backoff, non riprovato subito.
        check(engine.reportFailed("work:mine_iron", 2000)
                == DecisionEngine.FailureOutcome.SUSPENDED_FOR_RETRY,
                "primo fallimento: retry con backoff");
        var duringBackoff = engine.decide(ctx, List.of(mine, chat));
        check(duringBackoff.chosen().id().equals("social:chat"),
                "in backoff si fa altro, niente loop sullo stesso passo");

        // Scaduto il backoff (tempo vissuto), la ripresa torna possibile.
        check(engine.reportCompleted("social:chat"), "chiacchiera finita");
        engine.advanceLivedTicks(2001);
        var retry = engine.decide(ctx, List.of(mine, chat));
        check(retry.chosen().id().equals("work:mine_iron")
                && retry.transition() == DecisionEngine.Transition.RESUME,
                "dopo backoff si riprova il lavoro");

        // Terzo fallimento complessivo: abbandono definitivo.
        engine.reportFailed("work:mine_iron", 100);
        engine.advanceLivedTicks(101);
        engine.decide(ctx, List.of(mine, chat));
        check(engine.reportFailed("work:mine_iron", 100)
                == DecisionEngine.FailureOutcome.ABANDONED,
                "terzo fallimento: abbandono");
        check(engine.suspended().isEmpty() && engine.current() == null,
                "abbandono pulisce lo stato");
        check(engine.reportFailed("work:mai_visto", 10)
                == DecisionEngine.FailureOutcome.UNKNOWN, "fallimento ignoto dichiarato");

        // Sospensione vecchia oltre 7 giorni vissuti: scade (se non quasi finita).
        DecisionEngine e2 = new DecisionEngine();
        e2.decide(ctx, List.of(mine, chat));
        e2.reportProgress("work:mine_iron", 0.3, "x");
        e2.interruptCurrent();
        check(e2.suspended().size() == 1, "sospeso prima della scadenza");
        for (int i = 0; i < 8; i++) e2.advanceLivedTicks(24_000);
        check(e2.suspended().isEmpty(), "sospensione scaduta dopo 7 giorni vissuti");
    }

    private static void testNoCatchUpAndDeterminism() {
        DecisionEngine engine = new DecisionEngine();
        check(engine.advanceLivedTicks(-500) == 0, "delta negativo ignorato");
        check(engine.advanceLivedTicks(10_000_000L)
                == DecisionEngine.MAX_LIVED_ADVANCE_PER_CALL,
                "avanzamento enorme clampato a un giorno: niente catch-up");
        check(engine.livedTick() == 24_000L, "orologio vissuto coerente");

        ExperienceMemory memory = new ExperienceMemory();
        check(memory.advanceLivedDays(365.0) == 1.0,
                "memoria: un anno in una chiamata = un giorno vissuto");
        check(memory.advanceLivedDays(-3) == 0.0 && memory.livedDay() == 1.0,
                "memoria: delta negativo ignorato");

        // Determinismo: stesso contesto/seme/stato -> stessa classifica.
        var a = DecisionCandidate.builder("work:a", GoalKind.WORK)
                .workProgress(0.8).opportunity(0.8).build();
        var b = DecisionCandidate.builder("social:b", GoalKind.SOCIAL)
                .socialGain(0.8).opportunity(0.8).build();
        var ctx = DecisionContext.builder().workPressure(0.6)
                .socialSatisfaction(45).seed(123).build();
        var r1 = new DecisionEngine().rank(ctx, List.of(a, b));
        var r2 = new DecisionEngine().rank(ctx, List.of(a, b));
        check(r1.equals(r2), "classifica deterministica a parita' di stato");
        var pick1 = new DecisionEngine().decide(ctx, List.of(a, b)).chosen().id();
        var pick2 = new DecisionEngine().decide(ctx, List.of(a, b)).chosen().id();
        check(pick1.equals(pick2), "scelta ravvicinata riproducibile (seme stabile)");
    }

    private static void testCandidateCap() {
        List<DecisionCandidate> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(DecisionCandidate.builder("work:task_" + i, GoalKind.WORK)
                    .workProgress(0.5).opportunity(0.5).build());
        }
        many.add(DecisionCandidate.builder("safety:flee", GoalKind.SAFETY)
                .safetyGain(0.95).opportunity(1).build());
        var emergency = DecisionContext.builder().threat(0.95, 3).seed(2).build();
        var ranked = new DecisionEngine().rank(emergency, many);
        check(ranked.size() <= DecisionEngine.MAX_CANDIDATES, "candidate cappate");
        check(ranked.get(0).candidateId().equals("safety:flee"),
                "sicurezza trattenuta oltre il tetto candidate");
    }

    // ---------- Memoria ----------

    private static void testEpisodicMemory() {
        ExperienceMemory memory = new ExperienceMemory();
        // Giornata normale: sotto soglia non diventa episodio.
        check(!memory.recordEpisode(ExperienceMemory.EpisodeKind.WORK_SUCCESS,
                "", 0, 64, 0, true, 0, 20, 30, ExperienceMemory.Source.LIVED),
                "evento banale non registrato");
        check(memory.episodeCount() == 0, "niente diario infinito");
        // Evento saliente: registrato. Ripetuto lo stesso giorno: dedup+rinforzo.
        check(memory.recordEpisode(ExperienceMemory.EpisodeKind.ATTACKED,
                "zombie", 10, 64, 10, true, 0, -80, 85, ExperienceMemory.Source.LIVED),
                "attacco registrato");
        double strengthBefore = memory.episodes().get(0).strength();
        check(memory.recordEpisode(ExperienceMemory.EpisodeKind.ATTACKED,
                "zombie", 11, 64, 10, true, 0, -70, 80, ExperienceMemory.Source.LIVED),
                "secondo attacco stesso luogo/giorno");
        check(memory.episodeCount() == 1
                && memory.episodes().get(0).repetitions() == 2
                && memory.episodes().get(0).strength() > strengthBefore,
                "dedup rinforza invece di duplicare");
        check(memory.feelingAbout("zombie") < -0.5, "sentimento verso l'aggressore negativo");
        check(memory.feelingAbout("mai_visto") == 0.0, "sconosciuto neutro");

        // Sempre memorabile anche a bassa intensita' dichiarata.
        check(memory.recordEpisode(ExperienceMemory.EpisodeKind.BIRTH,
                "figlio-uuid", 0, 64, 0, true, 0, 90, 40, ExperienceMemory.Source.LIVED),
                "nascita sempre memorabile");

        // Tetto duro con ritenzione: i permanenti restano, i deboli cadono.
        ExperienceMemory small = new ExperienceMemory(
                new ExperienceMemory.Caps(8, 8, 4, 4, 8));
        small.recordEpisode(ExperienceMemory.EpisodeKind.DEATH, "partner",
                0, 64, 0, true, 0, -100, 100, ExperienceMemory.Source.LIVED);
        for (int i = 0; i < 30; i++) {
            small.recordEpisode(ExperienceMemory.EpisodeKind.DISCOVERY, "luogo-" + i,
                    i * 20, 64, 0, true, i, 60, 60, ExperienceMemory.Source.LIVED);
        }
        check(small.episodeCount() <= 8, "tetto episodi rispettato");
        check(small.episodes().stream().anyMatch(e -> e.kind()
                        == ExperienceMemory.EpisodeKind.DEATH && e.permanent()),
                "episodio permanente mai sfrattato dai deboli");

        // Decadimento in giorni vissuti: debole svanisce, forte resta,
        // permanente ha un pavimento.
        ExperienceMemory decay = new ExperienceMemory();
        decay.recordEpisode(ExperienceMemory.EpisodeKind.MEETING, "player",
                0, 64, 0, true, 0, 50, 56, ExperienceMemory.Source.LIVED);
        decay.recordEpisode(ExperienceMemory.EpisodeKind.DEATH, "madre",
                0, 64, 0, true, 0, -100, 100, ExperienceMemory.Source.LIVED);
        for (int i = 0; i < 60; i++) decay.advanceLivedDays(1.0);
        check(decay.episodes().stream().noneMatch(e -> e.subjectKey().equals("player")),
                "ricordo debole dimenticato dopo settimane vissute");
        check(decay.episodes().stream().anyMatch(e -> e.subjectKey().equals("madre")
                        && e.strength() >= 0.5),
                "lutto permanente con pavimento di forza");

        // Consolidamento nel sonno: rafforza una volta, non all'infinito.
        ExperienceMemory sleep = new ExperienceMemory();
        sleep.recordEpisode(ExperienceMemory.EpisodeKind.GIFT_RECEIVED, "player",
                0, 64, 0, true, 0, 80, 70, ExperienceMemory.Source.LIVED);
        double before = sleep.episodes().get(0).strength();
        var result = sleep.consolidateOnSleep(1.0);
        double afterFirst = sleep.episodes().get(0).strength();
        sleep.consolidateOnSleep(1.0);
        double afterSecond = sleep.episodes().get(0).strength();
        check(result.strengthened() == 1 && afterFirst > before,
                "sonno consolida l'episodio del giorno");
        near(afterSecond, afterFirst, 1e-9, "secondo sonno non ri-rafforza");
        check(sleep.strongestRecentEpisode(2) != null, "episodio per sogni/racconti");
    }

    private static void testPlaceMemory() {
        ExperienceMemory memory = new ExperienceMemory();
        memory.rememberPlace(ExperienceMemory.PlaceKind.HOME, 0, 64, 0, 0,
                true, 0, 0, "");
        memory.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, 30, 64, 0, 7,
                true, 0.1, 24, ""); // dettaglio 7 = es. tronchi
        memory.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, -25, 64, 5, 7,
                true, 0.7, 24, ""); // stesso dettaglio, ma pericoloso
        var best = memory.bestPlace(ExperienceMemory.PlaceKind.RESOURCE, 7, 0, 0, 100);
        check(best != null && best.x() == 30,
                "miglior risorsa: sicura batte pericolosa a pari resa");
        check(memory.bestPlace(ExperienceMemory.PlaceKind.RESOURCE, 99, 0, 0, 100) == null,
                "dettaglio ignoto: nessun luogo inventato");

        // Risorsa vuota: indebolita, alla seconda dimenticata.
        check(!memory.markPlaceEmpty(ExperienceMemory.PlaceKind.RESOURCE, 30, 0, 7),
                "primo vuoto: luogo indebolito ma ricordato");
        check(memory.markPlaceEmpty(ExperienceMemory.PlaceKind.RESOURCE, 30, 0, 7),
                "secondo vuoto: luogo dimenticato");
        check(memory.places().stream().noneMatch(p -> p.x() == 30),
                "luogo vuoto rimosso");

        // Pericolo: registrato, contamina i vicini, decade in giorni.
        memory.recordDanger(-25, 64, 5, 0.9, "creeper", 0, true);
        check(memory.dangerAt(-25, 5, 24) > 0.5, "pericolo ricordato sul posto");
        check(memory.dangerAt(200, 200, 24) == 0.0, "lontano dal pericolo: zero");
        double dangerNow = memory.dangerAt(-25, 5, 24);
        for (int i = 0; i < 10; i++) memory.advanceLivedDays(1.0);
        check(memory.dangerAt(-25, 5, 24) < dangerNow * 0.5,
                "pericolo decade in giorni vissuti");
        // Casa fissata: non decade mai finche' esiste.
        check(memory.places().stream().anyMatch(p -> p.kind()
                == ExperienceMemory.PlaceKind.HOME && p.strength() >= 0.7),
                "casa non decade");
        // Risorsa non rivisitata: svanisce in settimane.
        for (int i = 0; i < 40; i++) memory.advanceLivedDays(1.0);
        check(memory.places().stream().noneMatch(p -> p.kind()
                        == ExperienceMemory.PlaceKind.RESOURCE),
                "risorse vecchie dimenticate");

        // Dimensioni isolate: stesse coordinate, luoghi diversi.
        ExperienceMemory dims = new ExperienceMemory();
        dims.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, 10, 64, 10, 7,
                0, true, 0.0, 20, "");
        dims.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, 10, 64, 10, 7,
                -1, true, 0.9, 20, "");
        check(dims.placeCount() == 2, "stesse coordinate in due dimensioni = due luoghi");
        check(dims.dangerAt(10, 10, 24, 0) == 0.0
                && dims.dangerAt(10, 10, 24, -1) > 0.4,
                "pericolo isolato per dimensione");
        check(dims.bestPlace(ExperienceMemory.PlaceKind.RESOURCE, 7, 0, 0, 100, -1) != null
                && dims.bestPlace(ExperienceMemory.PlaceKind.RESOURCE, 7, 0, 0, 100, -1)
                        .dimensionCode() == -1,
                "bestPlace filtrato per dimensione");
        ExperienceMemory dimsRestored = ExperienceMemory.fromMap(dims.toMap());
        check(dimsRestored.placeCount() == 2
                && dimsRestored.dangerAt(10, 10, 24, -1) > 0.4,
                "dimensione sopravvive al round-trip");

        // Tetto luoghi: i fissati restano.
        ExperienceMemory small = new ExperienceMemory(
                new ExperienceMemory.Caps(8, 8, 4, 4, 8));
        small.rememberPlace(ExperienceMemory.PlaceKind.HOME, 0, 64, 0, 0, true, 0, 0, "");
        for (int i = 0; i < 30; i++) {
            small.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE,
                    100 + i * 20, 64, 0, i, true, 0, 10, "");
        }
        check(small.placeCount() <= 8, "tetto luoghi rispettato");
        check(small.places().stream().anyMatch(p -> p.kind()
                == ExperienceMemory.PlaceKind.HOME), "casa mai sfrattata");
    }

    private static void testPersonHelpMemory() {
        ExperienceMemory memory = new ExperienceMemory();
        check(memory.trustOf("sconosciuto") == 50.0 && !memory.knowsPerson("sconosciuto"),
                "sconosciuto: fiducia neutra dichiarata");
        // Aiuto grande ricevuto: gratitudine e fiducia salgono.
        memory.recordHelp("player-uuid", true, 90, 5, 64, 5, true, false, 0);
        check(memory.gratitudeOf("player-uuid") > 30, "gratitudine da aiuto ricevuto");
        check(memory.trustOf("player-uuid") > 55, "fiducia da aiuto verificabile");
        check(memory.helpBalance("player-uuid") == 1, "bilancio aiuto in debito morale");
        // Ricambiare riduce il debito morale.
        memory.recordHelp("player-uuid", false, 60, 5, 64, 5, true, false, 0);
        check(memory.helpBalance("player-uuid") == 0, "aiuto ricambiato pareggia");
        // Tradimento: fiducia crolla piu' in fretta di quanto era salita.
        double trustBefore = memory.trustOf("player-uuid");
        memory.recordHarm("player-uuid", 90, true, 5, 64, 5, true);
        check(memory.trustOf("player-uuid") < trustBefore - 20,
                "tradimento abbatte la fiducia");
        check(memory.gratitudeOf("player-uuid") < 0, "gratitudine diventa rancore");
        check(memory.feelingAbout("player-uuid") < 0, "episodi colorano il sentimento");

        // Debito ricordato e persona fissata (famiglia) non sfrattabile.
        ExperienceMemory small = new ExperienceMemory(
                new ExperienceMemory.Caps(8, 8, 4, 4, 8));
        small.recordHelp("partner", true, 50, 0, 64, 0, true, true, 1);
        small.recordDebt("creditore", -20, false);
        for (int i = 0; i < 20; i++) {
            small.recordHelp("conoscente-" + i, true, 95, 0, 64, 0, true, false, 0);
        }
        check(small.personCount() <= 4, "tetto persone rispettato");
        check(small.knowsPerson("partner"), "famiglia mai dimenticata per tetto");
        check(small.knowsPerson("creditore"), "debito attivo mai dimenticato per tetto");

        // Gratitudine decade verso zero in giorni vissuti.
        ExperienceMemory decay = new ExperienceMemory();
        decay.recordHelp("amico", true, 80, 0, 64, 0, true, false, 0);
        double gratitude = decay.gratitudeOf("amico");
        for (int i = 0; i < 20; i++) decay.advanceLivedDays(1.0);
        check(decay.gratitudeOf("amico") < gratitude * 0.4
                && decay.gratitudeOf("amico") > 0,
                "gratitudine decade senza sparire di colpo");
    }

    private static void testSkillsAndPreferences() {
        ExperienceMemory memory = new ExperienceMemory();
        // Pratica riuscita fa crescere; fallimento insegna meno.
        for (int i = 0; i < 20; i++) {
            memory.recordOutcome("taglia", "bosco+giorno", "raccolta", true, 0.8,
                    ExperienceMemory.LearningMode.PRACTICE, 60, false, false);
        }
        double practiced = memory.skillLevel("raccolta");
        check(practiced > 15, "pratica fa crescere l'abilita': " + practiced);
        check(memory.skillEfficiency("raccolta") > 1.05, "efficienza cresce col livello");
        check(memory.preferenceFor("taglia", "bosco+giorno") > 0.3,
                "preferenza contestuale positiva dopo successi");
        check(memory.preferenceFor("taglia", "grotta+notte") == 0.0,
                "preferenza non generalizza a contesti ignoti");

        // Fallimenti ripetuti in un contesto: avversione appresa.
        for (int i = 0; i < 15; i++) {
            memory.recordOutcome("mina", "grotta+notte", "miniera", false, -0.9,
                    ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
        }
        check(memory.preferenceFor("mina", "grotta+notte") < -0.3,
                "fallimenti creano avversione contestuale");

        // Osservazione: impara, ma con tetto giornaliero anti-farm.
        ExperienceMemory observer = new ExperienceMemory();
        for (int i = 0; i < 50; i++) {
            observer.recordOutcome("forgia", "fucina", "artigianato", true, 0.8,
                    ExperienceMemory.LearningMode.OBSERVED, 80, false, false);
        }
        check(observer.skillLevel("artigianato") <= 1.5 + 1e-9,
                "osservazione cappata per giorno vissuto: "
                        + observer.skillLevel("artigianato"));
        observer.advanceLivedDays(1.0);
        observer.recordOutcome("forgia", "fucina", "artigianato", true, 0.8,
                ExperienceMemory.LearningMode.OBSERVED, 80, false, false);
        check(observer.skillLevel("artigianato") > 1.5,
                "giorno dopo si torna a imparare osservando");

        // Mentore e genio imparano piu' in fretta, a parita' di azioni.
        ExperienceMemory plain = new ExperienceMemory();
        ExperienceMemory mentored = new ExperienceMemory();
        ExperienceMemory genius = new ExperienceMemory();
        for (int i = 0; i < 10; i++) {
            plain.recordOutcome("costruisci", "cantiere", "costruzione", true, 0.7,
                    ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
            mentored.recordOutcome("costruisci", "cantiere", "costruzione", true, 0.7,
                    ExperienceMemory.LearningMode.MENTORED, 50, false, false);
            genius.recordOutcome("costruisci", "cantiere", "costruzione", true, 0.7,
                    ExperienceMemory.LearningMode.PRACTICE, 90, true, true);
        }
        check(mentored.skillLevel("costruzione") > plain.skillLevel("costruzione") * 1.4,
                "mentore accelera");
        check(genius.skillLevel("costruzione") > plain.skillLevel("costruzione") * 1.8,
                "genio nel dominio accelera molto");

        // Ruggine: dopo 14 giorni senza pratica cala piano, mai sotto
        // il 60% del picco.
        double peak = memory.skillLevel("raccolta");
        for (int i = 0; i < 120; i++) memory.advanceLivedDays(1.0);
        double rusted = memory.skillLevel("raccolta");
        check(rusted < peak && rusted >= peak * 0.6 - 1e-9,
                "ruggine lenta con pavimento 60% picco (" + peak + " -> " + rusted + ")");

        // Tetti abilita'/preferenze.
        ExperienceMemory small = new ExperienceMemory(
                new ExperienceMemory.Caps(8, 8, 4, 4, 8));
        for (int i = 0; i < 30; i++) {
            small.recordOutcome("azione-" + i, "contesto-" + i, "skill-" + i,
                    true, 0.5, ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
        }
        check(small.skillCount() <= 4 && small.preferenceCount() <= 8,
                "tetti abilita'/preferenze rispettati");
    }

    private static void testMemoryBiasFeedsDecision() {
        ExperienceMemory memory = new ExperienceMemory();
        // Il bosco a est: risorse buone ma attacco ricordato.
        memory.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, 40, 64, 0, 7,
                true, 0.0, 30, "");
        memory.recordDanger(40, 64, 0, 0.95, "creeper", 0, true);
        // Il bosco a ovest: risorse modeste, mai problemi.
        memory.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, -30, 64, 0, 7,
                true, 0.0, 14, "");
        memory.recordHelp("player-uuid", true, 85, 0, 64, 0, true, false, 0);
        for (int i = 0; i < 10; i++) {
            memory.recordOutcome("taglia", "bosco+giorno", "raccolta", true, 0.8,
                    ExperienceMemory.LearningMode.PRACTICE, 60, false, false);
        }

        var eastBias = memory.biasFor("", 40, 0, true, "raccolta",
                "taglia", "bosco+giorno");
        var westBias = memory.biasFor("", -30, 0, true, "raccolta",
                "taglia", "bosco+giorno");
        check(eastBias.danger() > 0.5, "bias: pericolo ricordato a est");
        check(westBias.total() > eastBias.total(),
                "bias: ovest sicuro preferito a est pericoloso");
        check(eastBias.skillFit() > 0 && eastBias.preference() > 0,
                "bias: abilita' e preferenza presenti");
        var playerBias = memory.biasFor("player-uuid", 0, 0, false, "", "", "");
        check(playerBias.person() > 0.2, "bias: gratitudine verso il benefattore");

        // Il bias entra davvero nella decisione: due raccolte identiche,
        // la memoria sposta la scelta verso il luogo sicuro.
        var east = DecisionCandidate.builder("work:taglia_est", GoalKind.WORK)
                .workProgress(0.85).projectFit(0.8).opportunity(0.85)
                .distanceBlocks(40).memoryBias(eastBias.total())
                .preferenceBias(eastBias.preference()).skillFit(eastBias.skillFit())
                .knownDanger(eastBias.danger()).target(40, 64, 0).build();
        var west = DecisionCandidate.builder("work:taglia_ovest", GoalKind.WORK)
                .workProgress(0.8).projectFit(0.8).opportunity(0.85)
                .distanceBlocks(30).memoryBias(westBias.total())
                .preferenceBias(westBias.preference()).skillFit(westBias.skillFit())
                .knownDanger(westBias.danger()).target(-30, 64, 0).build();
        var ctx = DecisionContext.builder().workPressure(0.85)
                .caution(70).courage(40).seed(21).build();
        var decision = new DecisionEngine().decide(ctx, List.of(east, west));
        check(decision.chosen().id().equals("work:taglia_ovest"),
                "memoria del pericolo sposta la scelta sul luogo sicuro");
    }

    // ---------- Serializzazione ----------

    private static void testSerialization() {
        ExperienceMemory memory = new ExperienceMemory();
        memory.advanceLivedDays(0.5);
        memory.recordEpisode(ExperienceMemory.EpisodeKind.ATTACKED, "zombie",
                10, 64, 10, true, 3, -80, 85, ExperienceMemory.Source.LIVED);
        memory.rememberPlace(ExperienceMemory.PlaceKind.HOME, 0, 64, 0, 0, true, 0, 0, "");
        memory.rememberPlace(ExperienceMemory.PlaceKind.RESOURCE, 30, 64, -5, 7,
                true, 0.2, 18, "");
        memory.recordHelp("player-uuid", true, 70, 2, 64, 2, true, false, 0);
        memory.recordDebt("mercante", -12, false);
        memory.recordOutcome("taglia", "bosco+giorno", "raccolta", true, 0.8,
                ExperienceMemory.LearningMode.PRACTICE, 60, false, false);

        Map<String, Object> map = memory.toMap();
        String bad = BrainCodec.findNonPrimitive(map, "memory");
        check(bad == null, "memoria serializzata solo primitiva, trovato: " + bad);

        ExperienceMemory restored = ExperienceMemory.fromMap(map);
        check(restored.episodeCount() == memory.episodeCount()
                && restored.placeCount() == memory.placeCount()
                && restored.personCount() == memory.personCount()
                && restored.skillCount() == memory.skillCount()
                && restored.preferenceCount() == memory.preferenceCount(),
                "round-trip memoria: conteggi conservati");
        near(restored.livedDay(), memory.livedDay(), 1e-9, "round-trip giorno vissuto");
        near(restored.gratitudeOf("player-uuid"), memory.gratitudeOf("player-uuid"),
                1e-9, "round-trip gratitudine");
        near(restored.skillLevel("raccolta"), memory.skillLevel("raccolta"),
                1e-9, "round-trip abilita'");
        check(restored.dangerAt(10, 10, 24) > 0, "round-trip pericolo episodico");

        // Motore: impegno corrente + sospeso sopravvivono al round-trip.
        DecisionEngine engine = new DecisionEngine();
        var work = DecisionCandidate.builder("work:build", GoalKind.WORK)
                .workProgress(0.9).projectFit(0.9).opportunity(0.9).build();
        var eat = DecisionCandidate.builder("eat:bread", GoalKind.EAT)
                .hungerRelief(0.95).opportunity(0.95).build();
        engine.decide(DecisionContext.builder().workPressure(0.9).seed(4).build(),
                List.of(work, eat));
        engine.reportProgress("work:build", 0.4, "tetto");
        engine.advanceLivedTicks(300);
        engine.decide(DecisionContext.builder().foodLevel(2).seed(4).build(),
                List.of(work, eat));
        Map<String, Object> engineMap = engine.toMap();
        check(BrainCodec.findNonPrimitive(engineMap, "engine") == null,
                "motore serializzato solo primitivo");
        DecisionEngine restoredEngine = DecisionEngine.fromMap(engineMap);
        check(restoredEngine.current() != null
                && restoredEngine.current().id().equals("eat:bread"),
                "round-trip impegno corrente");
        check(restoredEngine.suspended().size() == 1
                && restoredEngine.suspended().get(0).checkpoint().equals("tetto"),
                "round-trip sospeso con checkpoint");
        check(restoredEngine.livedTick() == engine.livedTick(),
                "round-trip orologio vissuto");

        // Dati sporchi/assenti: mai crash, stato pulito o clampato.
        check(ExperienceMemory.fromMap(null).episodeCount() == 0, "fromMap null pulito");
        check(DecisionEngine.fromMap(null).current() == null, "engine fromMap null pulito");
        Map<String, Object> dirty = new HashMap<>();
        dirty.put("livedDay", "non-un-numero");
        dirty.put("episodes", List.of(
                Map.of("kind", "KIND_FUTURO", "strength", 99.0, "intensity", 500.0),
                Map.of("kind", "ATTACKED", "strength", Double.NaN),
                "non-una-mappa"));
        dirty.put("persons", List.of(Map.of("subject", "", "trust", 9999.0)));
        ExperienceMemory dirtyRestored = ExperienceMemory.fromMap(dirty);
        check(dirtyRestored.livedDay() == 0.0, "giorno sporco clampato");
        check(dirtyRestored.episodeCount() == 1,
                "episodi sporchi filtrati/clampati: " + dirtyRestored.episodeCount());
        check(dirtyRestored.personCount() == 0, "persona senza chiave scartata");

        // Tetti riapplicati in caricamento anche con liste enormi.
        Map<String, Object> huge = new HashMap<>();
        List<Object> manyEpisodes = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            Map<String, Object> e = new HashMap<>();
            e.put("kind", "DISCOVERY");
            e.put("strength", 0.9);
            e.put("intensity", 80.0);
            e.put("subject", "luogo-" + i);
            manyEpisodes.add(e);
        }
        huge.put("episodes", manyEpisodes);
        ExperienceMemory capped = ExperienceMemory.fromMap(huge);
        check(capped.episodeCount() <= ExperienceMemory.Caps.defaults().episodes(),
                "tetto episodi riapplicato in caricamento");
    }
}
