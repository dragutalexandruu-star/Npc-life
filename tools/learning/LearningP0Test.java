import it.alex.npclife.brain.ExperienceMemory;

import java.util.List;
import java.util.Map;

/**
 * Test puri P0 reward/punishment (RICERCA_REWARD_PUNISHMENT):
 * bug di segno, alpha pavimento + trials efficaci decadenti,
 * skill per dominio (niente alias "survival"), preferenceBiasFor
 * clampato, consolidamento sonno, round-trip effectiveTrials.
 * Solo logica pura (ExperienceMemory+BrainCodec), niente Minecraft:
 * il cablaggio in NpcBrainComponent.decide/consolidateAfterSleep
 * usa queste stesse API ed e' verificato a compilazione.
 * Eseguire con tools/learning/run_learning_tests.sh.
 */
public final class LearningP0Test {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FALLITO: " + msg);
    }

    private static void near(double actual, double expected, double eps, String msg) {
        check(Double.isFinite(actual) && Math.abs(actual - expected) <= eps,
                msg + " (atteso ~" + expected + ", ottenuto " + actual + ")");
    }

    private static void outcome(ExperienceMemory m, String action, String context,
                                String skill, boolean success, double reward) {
        m.recordOutcome(action, context, skill, success, reward,
                ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
    }

    public static void main(String[] args) {
        testSignBug();
        testAlphaFloorAndEffectiveDecay();
        testPreferenceBiasFor();
        testSkillDomains();
        testConsolidation();
        testSerialization();
        System.out.println("LearningP0Test OK (" + checks + " controlli)");
    }

    private static void testSignBug() {
        // I due bug P0 storici: gather fallito +0.4, work fallito +0.35.
        ExperienceMemory m = new ExperienceMemory();
        outcome(m, "gather", "stone", "work", false, 0.4);
        check(m.preferenceFor("gather", "stone") < 0,
                "gather fallito con magnitudine positiva punisce: "
                        + m.preferenceFor("gather", "stone"));
        outcome(m, "work", "day", "work", false, 0.35);
        check(m.preferenceFor("work", "day") < 0,
                "work fallito con magnitudine positiva punisce: "
                        + m.preferenceFor("work", "day"));

        // Fallimento gia' firmato: non viene ribaltato in premio.
        ExperienceMemory signed = new ExperienceMemory();
        outcome(signed, "gather", "log", "work", false, -0.4);
        check(signed.preferenceFor("gather", "log") < 0,
                "fallimento gia' negativo resta negativo");

        // Successo premia; fallimenti ripetuti abbassano monotonicamente.
        ExperienceMemory seq = new ExperienceMemory();
        for (int i = 0; i < 5; i++) outcome(seq, "work", "day", "work", true, 0.65);
        double afterSuccess = seq.preferenceFor("work", "day");
        check(afterSuccess > 0.2, "successi alzano work|day: " + afterSuccess);
        double prev = afterSuccess;
        for (int i = 0; i < 5; i++) {
            outcome(seq, "work", "day", "work", false, 0.35);
            double now = seq.preferenceFor("work", "day");
            check(now < prev, "ogni fallimento abbassa work|day (" + prev + "->" + now + ")");
            prev = now;
        }

        // Successo costoso (reward netto negativo) resta possibile:
        // la guardia corregge solo il fallimento premiato.
        ExperienceMemory costly = new ExperienceMemory();
        outcome(costly, "swim", "crossing", "nuoto", true, -0.2);
        check(costly.preferenceFor("swim", "crossing") < 0,
                "successo costoso puo' avere reward negativo");
    }

    private static void testAlphaFloorAndEffectiveDecay() {
        // Fossilizzazione: 500 prove non azzerano alpha.
        ExperienceMemory old = new ExperienceMemory();
        for (int i = 0; i < 500; i++) outcome(old, "work", "day", "work", true, 0.65);
        double alpha = old.learningRateFor("work", "day", 50);
        check(alpha >= ExperienceMemory.ALPHA_FLOOR - 1e-12,
                "alpha mai sotto il pavimento 0.035: " + alpha);
        near(alpha, ExperienceMemory.ALPHA_FLOOR, 1e-9,
                "a 500 prove alpha e' al pavimento, non ~0.015");
        double before = old.preferenceFor("work", "day");
        outcome(old, "work", "day", "work", false, -0.35);
        check(before - old.preferenceFor("work", "day") > 0.02,
                "anziano reimpara: un fallimento muove ancora il valore ("
                        + before + "->" + old.preferenceFor("work", "day") + ")");

        // Trials efficaci decadono con emivita 21 giorni vissuti,
        // insieme al valore; i trials storici restano.
        ExperienceMemory m = new ExperienceMemory();
        for (int i = 0; i < 40; i++) outcome(m, "gather", "log", "raccolta", true, 0.7);
        near(m.effectiveTrialsFor("gather", "log"), 40.0, 1e-9,
                "trials efficaci = prove recenti");
        double valueBefore = m.preferenceFor("gather", "log");
        double alphaBefore = m.learningRateFor("gather", "log", 50);
        for (int i = 0; i < 21; i++) m.advanceLivedDays(1.0);
        near(m.effectiveTrialsFor("gather", "log"), 20.0, 0.01,
                "dopo 21 giorni vissuti i trials efficaci dimezzano");
        near(m.preferenceFor("gather", "log"), valueBefore * 0.5, 0.01,
                "valore dimezza con la stessa emivita");
        check(m.learningRateFor("gather", "log", 50) > alphaBefore,
                "alpha risale quando la certezza decade");
        check(m.preferences().stream().anyMatch(p -> p.trials() == 40),
                "trials storici conservati per debug");

        // Niente catch-up: senza giorni vissuti niente decadimento.
        ExperienceMemory frozen = new ExperienceMemory();
        outcome(frozen, "work", "day", "work", true, 0.65);
        double eff = frozen.effectiveTrialsFor("work", "day");
        frozen.advanceLivedDays(0.0);
        near(frozen.effectiveTrialsFor("work", "day"), eff, 1e-12,
                "delta zero: nessun decadimento");
    }

    private static void testPreferenceBiasFor() {
        ExperienceMemory m = new ExperienceMemory();
        check(m.preferenceBiasFor("hunt|food", "harvest|food") == 0.0,
                "nessuna chiave presente -> bias neutro 0");
        check(!m.hasPreference("hunt", "food"), "chiave ignota distinta da neutra");

        for (int i = 0; i < 10; i++) outcome(m, "hunt", "food", "cibo", true, 0.7);
        double huntOnly = m.preferenceBiasFor("hunt|food", "harvest|food",
                "harvest|berries", "milk|cow", "gather|cibo");
        near(huntOnly, m.preferenceFor("hunt", "food"), 1e-12,
                "chiavi ignote non diluiscono la media");
        check(huntOnly > 0, "bias seek-food positivo dopo caccia riuscita");

        for (int i = 0; i < 10; i++) outcome(m, "harvest", "food", "cibo", false, 0.6);
        double mixed = m.preferenceBiasFor("hunt|food", "harvest|food");
        near(mixed, (m.preferenceFor("hunt", "food")
                + m.preferenceFor("harvest", "food")) / 2.0, 1e-12,
                "media delle sole chiavi presenti");

        // Clamp: anche saturando tutto, bias in [-1,1] => ±6 punti max.
        ExperienceMemory sat = new ExperienceMemory();
        String[] keys = {"work|day", "gather|log", "build|house", "craft|bench"};
        for (String k : keys) {
            String[] parts = k.split("\\|");
            for (int i = 0; i < 200; i++) outcome(sat, parts[0], parts[1], "work", true, 1.0);
        }
        double bias = sat.preferenceBiasFor(keys);
        check(bias <= 1.0 && bias * ExperienceMemory.MAX_PREFERENCE_BIAS_POINTS <= 6.0,
                "bias clampato a +6 punti utility: " + bias);
        ExperienceMemory satNeg = new ExperienceMemory();
        for (int i = 0; i < 200; i++) outcome(satNeg, "move", "blocked", "movimento", false, 1.0);
        double biasNeg = satNeg.preferenceBiasFor("move|blocked", "move|gate");
        check(biasNeg >= -1.0
                        && biasNeg * ExperienceMemory.MAX_PREFERENCE_BIAS_POINTS >= -6.0,
                "bias clampato a -6 punti utility: " + biasNeg);
    }

    private static void testSkillDomains() {
        // Mappa azione reale -> dominio.
        check(ExperienceMemory.skillDomainFor("build", "house").equals("costruzione"), "build->costruzione");
        check(ExperienceMemory.skillDomainFor("craft", "bench").equals("artigianato"), "craft->artigianato");
        check(ExperienceMemory.skillDomainFor("cook", "food").equals("cibo"), "cook->cibo");
        check(ExperienceMemory.skillDomainFor("hunt", "food").equals("cibo"), "hunt->cibo");
        check(ExperienceMemory.skillDomainFor("gather", "stone").equals("miniera"), "gather stone->miniera");
        check(ExperienceMemory.skillDomainFor("gather", "ferro").equals("miniera"), "gather ferro->miniera");
        check(ExperienceMemory.skillDomainFor("gather", "log").equals("raccolta"), "gather log->raccolta");
        check(ExperienceMemory.skillDomainFor("gather", "lana").equals("raccolta"), "gather lana->raccolta");
        check(ExperienceMemory.skillDomainFor("gather", "cibo").equals("cibo"), "gather cibo->cibo");
        check(ExperienceMemory.skillDomainFor("move", "gate").equals("movimento"), "move->movimento");
        check(ExperienceMemory.skillDomainFor("avoid", "fire").equals("movimento"), "avoid->movimento");
        check(ExperienceMemory.skillDomainFor("fight", "defence").equals("difesa"), "fight->difesa");
        check(ExperienceMemory.skillDomainFor("trade", "internal").equals("sociale"), "trade->sociale");
        check(ExperienceMemory.skillDomainFor("gift", "player").equals("sociale"), "gift->sociale");
        check(ExperienceMemory.skillDomainFor("swim", "crossing").equals("nuoto"), "swim->nuoto");
        check(ExperienceMemory.skillDomainFor("work", "day").equals("work"), "work->work");
        check(ExperienceMemory.skillDomainFor("store", "chest").equals("work"), "store->work");
        check(ExperienceMemory.skillDomainFor("qualcosa", "nuovo").equals("survival"),
                "azione ignota -> survival (fallback precedente)");

        // Alias legacy risolti anche se il chiamante passa survival/work.
        ExperienceMemory m = new ExperienceMemory();
        outcome(m, "build", "house", "survival", true, 0.9);
        outcome(m, "gather", "stone", "work", true, 0.7);
        outcome(m, "gather", "log", "survival", true, 0.7);
        check(m.skillLevel("costruzione") > 0, "build allena costruzione");
        check(m.skillLevel("miniera") > 0, "gather stone allena miniera");
        check(m.skillLevel("raccolta") > 0, "gather log allena raccolta");
        check(m.skillLevel("survival") == 0, "niente piu' tutto in survival");
        check(m.skillLevel("work") == 0, "gather non gonfia work generico");

        // Skill specifica dichiarata resta; work|day resta work.
        outcome(m, "swim", "crossing", "nuoto", true, 0.7);
        outcome(m, "work", "day", "work", true, 0.65);
        check(m.skillLevel("nuoto") > 0, "nuoto specifico conservato");
        check(m.skillLevel("work") > 0, "work|day allena work");

        // skillFitFor: neutro senza skill, dominio piu' forte, clamp.
        ExperienceMemory fresh = new ExperienceMemory();
        near(fresh.skillFitFor("cibo", "raccolta"), 0.5, 1e-12, "skillFit neutro 0.5");
        double fit = m.skillFitFor("work", "costruzione", "raccolta", "miniera");
        check(fit > 0.5 && fit <= 0.9, "skillFit dal dominio piu' forte, clamp 0.9: " + fit);
    }

    private static void testConsolidation() {
        ExperienceMemory m = new ExperienceMemory();
        m.recordEpisode(ExperienceMemory.EpisodeKind.GIFT_RECEIVED, "player",
                0, 64, 0, true, 0, 80, 70, ExperienceMemory.Source.LIVED);
        double before = m.episodes().get(0).strength();
        var result = m.consolidateOnSleep(1.0);
        check(result.strengthened() == 1, "sonno pieno consolida episodio recente");
        check(m.episodes().get(0).strength() > before, "forza aumenta col sonno");
        check(m.episodes().get(0).consolidated(), "flag consolidated");
        var again = m.consolidateOnSleep(1.0);
        check(again.strengthened() == 0, "secondo sonno non ri-rafforza lo stesso episodio");

        ExperienceMemory interrupted = new ExperienceMemory();
        interrupted.recordEpisode(ExperienceMemory.EpisodeKind.GIFT_RECEIVED, "player",
                0, 64, 0, true, 0, 80, 70, ExperienceMemory.Source.LIVED);
        check(interrupted.consolidateOnSleep(0.0).strengthened() == 0,
                "qualita' zero (risveglio immediato): nessun consolidamento");
    }

    @SuppressWarnings("unchecked")
    private static void testSerialization() {
        ExperienceMemory m = new ExperienceMemory();
        for (int i = 0; i < 10; i++) outcome(m, "work", "day", "work", true, 0.65);
        for (int i = 0; i < 21; i++) m.advanceLivedDays(1.0);
        double effBefore = m.effectiveTrialsFor("work", "day");
        ExperienceMemory restored = ExperienceMemory.fromMap(m.toMap());
        near(restored.effectiveTrialsFor("work", "day"), effBefore, 1e-9,
                "effectiveTrials sopravvive al round-trip");
        near(restored.preferenceFor("work", "day"), m.preferenceFor("work", "day"), 1e-12,
                "valore sopravvive al round-trip");

        // Save vecchio senza effectiveTrials: fallback ai trials storici.
        Map<String, Object> legacy = m.toMap();
        List<Object> prefs = (List<Object>) legacy.get("preferences");
        for (Object o : prefs) ((Map<String, Object>) o).remove("effectiveTrials");
        ExperienceMemory legacyRestored = ExperienceMemory.fromMap(legacy);
        near(legacyRestored.effectiveTrialsFor("work", "day"), 10.0, 1e-9,
                "save legacy: effectiveTrials = trials storici");
        check(legacyRestored.learningRateFor("work", "day", 50)
                        >= ExperienceMemory.ALPHA_FLOOR,
                "save legacy: alpha comunque sopra il pavimento");
    }
}
