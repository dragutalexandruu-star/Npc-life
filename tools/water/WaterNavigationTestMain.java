import it.alex.npclife.brain.ExperienceMemory;
import it.alex.npclife.brain.WaterNavigation;

/** Verifica headless acqua/barche (logica pura + memoria, solo JDK).
 *  Eseguire con tools/water/run_water_tests.sh. */
public final class WaterNavigationTestMain {
    private static int checks = 0;
    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FALLITO: " + msg);
    }

    public static void main(String[] args) {
        // Larghezza personale: esploratore > adulto > minore/ferito; memoria muove.
        double adult = WaterNavigation.maxCrossingWidth(false, false, false, 1, 16, 0, 0);
        double explorer = WaterNavigation.maxCrossingWidth(true, false, false, 1, 16, 0, 0);
        double child = WaterNavigation.maxCrossingWidth(false, true, false, 1, 16, 0, 0);
        double hurt = WaterNavigation.maxCrossingWidth(false, false, false, 0.3, 3, 0, 0);
        double learned = WaterNavigation.maxCrossingWidth(false, false, false, 1, 16, 50, 0.8);
        double burned = WaterNavigation.maxCrossingWidth(false, false, false, 1, 16, 0, -0.8);
        check(explorer > adult && adult > child, "esploratore osa piu', minore meno");
        check(hurt < adult, "ferito/affamato stringe il limite");
        check(learned > adult && burned < adult, "abilita'/preferenza muovono il limite");
        check(WaterNavigation.maxCrossingWidth(true, false, false, 1, 20, 100, 1) <= 72,
                "nessuno attraversa un oceano: clamp 72");

        // Decisione ingresso: fiume si nuota, oceano/ignoto no, meta vicina si.
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                18, 3, 60, adult, 0, false)) == WaterNavigation.SwimAction.SWIM_TO_GOAL,
                "fiume 18 blocchi: attraversa verso meta");
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                -1, 3, 200, adult, 0, false)) == WaterNavigation.SwimAction.SWIM_TO_SHORE,
                "riva oltre ignota (oceano): esce alla riva vicina");
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                90, 3, 200, adult, 0, false)) == WaterNavigation.SwimAction.SWIM_TO_SHORE,
                "acqua 90 blocchi oltre limite: rotta di terra");
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                30, 3, 60, adult, 2, false)) == WaterNavigation.SwimAction.SWIM_TO_SHORE,
                "gia' fallito qui 2 volte, acqua larga: ha imparato");
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                10, 3, 60, adult, 2, false)) == WaterNavigation.SwimAction.SWIM_TO_GOAL,
                "ruscello stretto si riprova nonostante fallimenti");
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                -1, 3, 8, adult, 0, false)) == WaterNavigation.SwimAction.SWIM_TO_GOAL,
                "meta vicina in acqua: nuota a lei");
        check(WaterNavigation.decideEntry(new WaterNavigation.EntryFacts(
                60, 3, 200, adult, 2, true)) == WaterNavigation.SwimAction.SWIM_TO_GOAL,
                "in fuga il limite si allunga");

        // Aria: testa sotto a lungo o aria bassa = risalita.
        check(WaterNavigation.mustSurface(true, 0.9, 40), "testa sott'acqua: risali");
        check(WaterNavigation.mustSurface(false, 0.4, 0), "aria bassa: risali");
        check(!WaterNavigation.mustSurface(true, 0.95, 5), "breve immersione ok");
        check(!WaterNavigation.mustSurface(false, 1.0, 0), "in superficie ok");

        // Abbandono solo per fallimento misurato, non ripensamento.
        check(!WaterNavigation.shouldAbandonSwim(200, 30, 20, 1.0),
                "nuoto normale non si abbandona");
        check(WaterNavigation.shouldAbandonSwim(200, 30, 120, 1.0),
                "6s senza progresso: abbandona");
        check(WaterNavigation.shouldAbandonSwim(100000, 30, 0, 1.0),
                "timeout proporzionato alla larghezza");
        check(!WaterNavigation.shouldAbandonSwim(1000, 60, 0, 1.0),
                "lago largo ha budget piu' lungo");
        check(WaterNavigation.shouldAbandonSwim(10, 30, 0, 0.2),
                "salute crollata: abbandona");

        // Reward/punishment con segno vero.
        check(WaterNavigation.crossingReward(true, 40) > 0.5, "successo largo premia");
        check(WaterNavigation.crossingReward(false, 40) < -0.5, "fallimento punisce (negativo)");
        check(WaterNavigation.crossingReward(true, 8) < WaterNavigation.crossingReward(true, 60),
                "ruscello insegna meno di un lago");

        // Detour: perpendicolare, offset crescente, lato alternato, arretrato.
        double[] d1 = WaterNavigation.detourWaypoint(0, 0, 100, 0, 1, 0);
        double[] d2 = WaterNavigation.detourWaypoint(0, 0, 100, 0, 2, 0);
        double[] d3 = WaterNavigation.detourWaypoint(0, 0, 100, 0, 3, 0);
        check(Math.abs(d1[1]) >= 19 && d1[0] < 0, "waypoint costiero arretrato verso terra");
        check(Math.signum(d1[1]) != Math.signum(d2[1]), "lato alternato a ogni fallimento");
        check(Math.abs(d3[1]) > Math.abs(d1[1]), "offset cresce coi fallimenti");

        // Barca: trappola scende, guida player aspetta ma timeout duro.
        check(WaterNavigation.decideBoat(10, 0, false, true, false, false)
                == WaterNavigation.BoatAction.STAY, "grazia breve appena salito");
        check(WaterNavigation.decideBoat(100, 0, false, false, false, false)
                == WaterNavigation.BoatAction.DISEMBARK, "barca ferma: scende");
        check(WaterNavigation.decideBoat(100, 0.2, true, false, false, false)
                == WaterNavigation.BoatAction.STAY, "player guida in movimento: aspetta");
        check(WaterNavigation.decideBoat(100, 0.01, true, true, false, false)
                == WaterNavigation.BoatAction.DISEMBARK, "arrivato a riva: scende");
        check(WaterNavigation.decideBoat(20L * 60, 0.2, true, false, false, false)
                == WaterNavigation.BoatAction.FORCE_DISEMBARK, "timeout duro anti-trappola");
        check(WaterNavigation.decideBoat(100, 0, false, false, true, false)
                == WaterNavigation.BoatAction.STAY, "viaggio voluto: resta a bordo");
        check(WaterNavigation.decideBoat(100, 0, false, true, true, true)
                == WaterNavigation.BoatAction.DISEMBARK, "viaggio voluto arrivato: scende");

        // Memoria: punishment abbassa la preferenza, successo la alza,
        // luogo WATER ricorda i fallimenti (consultati all'ingresso).
        ExperienceMemory mem = new ExperienceMemory();
        mem.recordOutcome("swim", "crossing", "nuoto", false,
                WaterNavigation.crossingReward(false, 50),
                ExperienceMemory.LearningMode.PRACTICE, 60, false, false);
        check(mem.preferenceFor("swim", "crossing") < 0, "fallimento -> preferenza negativa");
        mem.rememberPlace(ExperienceMemory.PlaceKind.WATER, 10, 62, 10, 1,
                false, 0.35, 0, "crossing");
        check(mem.places().stream().anyMatch(pl ->
                pl.kind() == ExperienceMemory.PlaceKind.WATER && pl.failures() == 1),
                "luogo WATER ricorda il fallimento");
        double before = mem.preferenceFor("swim", "crossing");
        for (int i = 0; i < 5; i++) {
            mem.recordOutcome("swim", "crossing", "nuoto", true,
                    WaterNavigation.crossingReward(true, 40),
                    ExperienceMemory.LearningMode.PRACTICE, 60, false, false);
        }
        check(mem.preferenceFor("swim", "crossing") > before, "successi riabilitano");
        check(mem.skillLevel("nuoto") > 0, "abilita' nuoto cresce con la pratica");

        // Modo attraversamento: nuoto / barca vera / rotta di terra.
        check(WaterNavigation.decideCrossingMode(true, 18, adult, false, false, false, false)
                == WaterNavigation.CrossingMode.SWIM, "fiume stretto: nuoto");
        check(WaterNavigation.decideCrossingMode(true, 80, adult, true, false, false, false)
                == WaterNavigation.CrossingMode.BOAT, "lago largo con assi: barca");
        check(WaterNavigation.decideCrossingMode(false, -1, adult, true, false, false, false)
                == WaterNavigation.CrossingMode.BOAT, "acqua ignota con assi: barca");
        check(WaterNavigation.decideCrossingMode(true, 80, adult, false, false, false, false)
                == WaterNavigation.CrossingMode.DETOUR, "lago largo senza assi: costa");
        check(WaterNavigation.decideCrossingMode(true, 80, adult, true, true, false, false)
                == WaterNavigation.CrossingMode.SWIM, "fuga: niente craft, nuoto");
        check(WaterNavigation.decideCrossingMode(true, 80, adult, true, false, true, false)
                == WaterNavigation.CrossingMode.DETOUR, "minore mai solo in barca");
        check(WaterNavigation.decideCrossingMode(true, 80, adult, true, false, false, true)
                == WaterNavigation.CrossingMode.DETOUR, "cooldown dopo fallimento barca");

        System.out.println("WaterNavigationTestMain: " + checks + " controlli OK");
    }
}
