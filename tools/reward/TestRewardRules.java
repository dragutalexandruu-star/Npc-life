// Test logica pura reward/punishment anti-farm + esplorazione sicura
// (niente Minecraft). Compilare e lanciare:
//   javac -d /tmp/reward \
//     src/main/java/it/alex/npclife/brain/BrainCodec.java \
//     src/main/java/it/alex/npclife/brain/RewardRules.java \
//     src/main/java/it/alex/npclife/objective/ActionMetrics.java \
//     src/main/java/it/alex/npclife/objective/VitalityTimer.java \
//     tools/reward/TestRewardRules.java && java -cp /tmp/reward TestRewardRules
import it.alex.npclife.brain.RewardRules;
import it.alex.npclife.brain.RewardRules.DailyLedger;
import it.alex.npclife.brain.RewardRules.Drive;
import it.alex.npclife.brain.RewardRules.DriveState;
import it.alex.npclife.brain.RewardRules.ExploreContext;
import it.alex.npclife.brain.RewardRules.FailureKind;
import it.alex.npclife.brain.RewardRules.InverseGuard;
import it.alex.npclife.brain.RewardRules.Outcome;
import it.alex.npclife.objective.ActionMetrics;
import it.alex.npclife.objective.VitalityTimer;
import it.alex.npclife.objective.VitalityTimer.CreditLedger;
import it.alex.npclife.objective.VitalityTimer.CreditResult;
import it.alex.npclife.objective.VitalityTimer.CreditSource;
import it.alex.npclife.objective.VitalityTimer.VerifiedWork;

public class TestRewardRules {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    static void near(double actual, double expected, double eps, String msg) {
        if (!(Math.abs(actual - expected) <= eps)) {
            throw new AssertionError(msg + " atteso=" + expected + " ottenuto=" + actual);
        }
    }

    public static void main(String[] args) {
        // ---------- 1) Reward da effetto verificato: formula e clamp ----------
        Outcome good = Outcome.verified(1.0, 1.0, 1.0, 100, 100, 0.0);
        // 0.45+0.30+0.15-0.25 = 0.65 (research_reward/01 §8)
        near(RewardRules.reward(good), 0.65, 1e-9, "formula reward pieno");
        Outcome fast = Outcome.verified(1.0, 1.0, 1.0, 10, 100, 0.0);
        check(RewardRules.reward(fast) > RewardRules.reward(good),
                "successo rapido vale piu' di uno lento");
        Outcome slow = Outcome.verified(1.0, 1.0, 1.0, 100000, 100, 0.0);
        near(RewardRules.breakdown(slow).time, -0.25, 1e-9, "costo tempo cappato");
        Outcome harmful = Outcome.verified(1.0, 1.0, 1.0, 0, 100, 1.0);
        near(RewardRules.reward(harmful), 0.90 - 0.60, 1e-9, "danno addebita forte");
        Outcome worst = Outcome.verified(-1.0, -1.0, -1.0, 100, 100, 1.0);
        check(RewardRules.reward(worst) == -1.0, "clamp inferiore -1");
        check(RewardRules.clampReward(99) == 1.0 && RewardRules.clampReward(-99) == -1.0,
                "clampReward [-1,1]");
        check(RewardRules.clampBiasPoints(99) == 6.0
                && RewardRules.clampBiasPoints(-99) == -6.0, "bias cappato +-6");

        // Gesto senza effetto verificato: non paga (aprire la cassa = 0).
        Outcome gesture = Outcome.verified(1.0, 1.0, 1.0, 0, 100, 0.0);
        gesture.verifiedEffect = false;
        check(RewardRules.reward(gesture) == 0.0, "proxy senza effetto: reward 0");
        gesture.harm = 0.5;
        check(RewardRules.reward(gesture) < 0.0, "danno conta anche senza effetto");

        // Dati sporchi: NaN/infiniti non creano reward ne' punizione.
        Outcome dirty = Outcome.verified(Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NaN, 0, Double.NaN);
        check(RewardRules.reward(dirty) == 0.0, "NaN/infiniti -> reward 0");
        check(RewardRules.reward(null) == 0.0, "outcome null -> 0");

        // Fallimento informativo vs colpevole.
        Outcome informative = Outcome.verified(0, -0.8, 0, 100, 100, 0.0);
        informative.failure = FailureKind.INFORMATIVE;
        near(RewardRules.reward(informative), -0.05, 1e-9,
                "fallimento informativo: pavimento -0.05");
        check(RewardRules.breakdown(informative).informativeFloorApplied,
                "pavimento informativo segnalato in breakdown");
        Outcome culpable = Outcome.verified(0, -0.8, 0, 100, 100, 0.0);
        culpable.failure = FailureKind.CULPABLE;
        check(RewardRules.reward(culpable) < -0.4,
                "fallimento colpevole: punizione piena");
        Outcome informativeHarm = Outcome.verified(0, -0.8, 0, 100, 100, 0.5);
        informativeHarm.failure = FailureKind.INFORMATIVE;
        check(RewardRules.reward(informativeHarm) < -0.4,
                "informativo con danno vero: niente pavimento");

        // ---------- 2) Potenziale scorte: delta netto, saturazione, inverso ----------
        check(RewardRules.stockPotential(0, 64) == 0.0, "Phi(0)=0");
        check(RewardRules.stockPotential(64, 64) == 1.0, "Phi(target)=1");
        check(RewardRules.stockPotential(640, 64) == 1.0, "sopra target satura");
        check(RewardRules.stockPotential(10, 0) == 0.0,
                "nessun deficit dichiarato: Phi=0 (craft spazzatura)");
        double first = RewardRules.stockDelta(0, 8, 64);
        double later = RewardRules.stockDelta(56, 64, 64);
        check(first > later && later > 0, "rendimenti decrescenti scorte");
        check(RewardRules.stockDelta(64, 128, 64) == 0.0,
                "depositare sopra scorta-obiettivo vale 0");
        // Chest shuffle: deposita e ritira la stessa quantita' = somma 0.
        double shuffle = RewardRules.stockDelta(10, 26, 64)
                + RewardRules.stockDelta(26, 10, 64);
        near(shuffle, 0.0, 1e-12, "chest shuffle somma zero");
        check(RewardRules.stockDelta(26, 10, 64) < 0, "inverso addebitato");
        near(RewardRules.deficitFraction(16, 64), 0.75, 1e-9, "deficit residuo");
        check(RewardRules.deficitFraction(128, 64) == 0.0, "deficit zero sopra target");

        // Bisogni: mangiare da sazi paga ~0, da affamati paga.
        near(RewardRules.needDelta(0.2, 0.9), 0.7, 1e-9, "delta bisogno vero");
        check(RewardRules.needDelta(1.0, 1.0) == 0.0, "sazio: delta zero");
        check(RewardRules.needDelta(0.9, 0.2) < 0, "bisogno peggiorato addebita");

        // Scala rendimenti decrescenti per sorgente (R1.2).
        check(RewardRules.unitFactor(0, 24) == 1.0, "fattore pieno");
        check(RewardRules.unitFactor(24, 24) == 0.6, "fattore 0.6");
        check(RewardRules.unitFactor(48, 24) == 0.3, "fattore 0.3");
        check(RewardRules.unitFactor(96, 24) == 0.1, "fattore 0.1");
        check(RewardRules.unitFactor(192, 24) == 0.0, "fattore 0 a saturazione");

        // ---------- 3) Tetti giornalieri per chiave ----------
        DailyLedger ledger = new DailyLedger();
        double sum = 0;
        for (int i = 0; i < 200; i++) sum += ledger.apply("gather|log", 1.0, 5);
        near(sum, RewardRules.DAILY_POSITIVE_BUDGET, 1e-9,
                "budget positivo giornaliero duro per chiave");
        check(ledger.apply("gather|log", 1.0, 5) == 0.0, "budget esaurito: 0");
        check(ledger.apply("gather|stone", 1.0, 5) == 1.0,
                "altra chiave non toccata dal tetto");
        // Dimezzamento per ripetizione prima del budget.
        DailyLedger halves = new DailyLedger();
        for (int i = 0; i < RewardRules.FREE_OUTCOMES_PER_DAY; i++) {
            check(halves.apply("work|day", 0.1, 1) == 0.1, "prime ripetizioni piene");
        }
        near(halves.apply("work|day", 0.1, 1), 0.05, 1e-9, "nona ripetizione dimezzata");
        near(halves.apply("work|day", 0.1, 1), 0.025, 1e-9, "decima a un quarto");
        // Ciclo azione/inverso a budget: mai netto positivo.
        DailyLedger cycle = new DailyLedger();
        double cycleSum = 0;
        for (int i = 0; i < 100; i++) {
            cycleSum += cycle.apply("build|wall", 0.8, 2);
            cycleSum += cycle.apply("build|wall", -0.8, 2);
        }
        check(cycleSum <= 1e-9, "ciclo azione/inverso mai positivo: " + cycleSum);
        // Giorno vissuto nuovo resetta; regressione no; stesso giorno no.
        check(ledger.apply("gather|log", 1.0, 6) == 1.0, "nuovo giorno vissuto resetta");
        DailyLedger regress = new DailyLedger();
        for (int i = 0; i < 10; i++) regress.apply("a|b", 1.0, 10);
        check(regress.apply("a|b", 1.0, 3) == 0.0,
                "giorno regredito (reload) non resetta i tetti");
        // Encode/decode round-trip + sporco tollerato.
        DailyLedger restored = DailyLedger.decode(ledger.encode());
        check(restored.livedDay() == 6, "ledger decode giorno");
        near(restored.positiveToday("gather|log", 6), 1.0, 1e-9, "ledger decode somme");
        check(DailyLedger.decode("spazzatura\n;;;\n").size() == 0, "decode sporco tollerato");
        check(DailyLedger.decode(null).apply("x|y", 0.5, 0) == 0.5, "decode null sicuro");
        // Tetto chiavi.
        DailyLedger many = new DailyLedger();
        for (int i = 0; i < 500; i++) many.apply("k" + i + "|c", 0.1, 1);
        check(many.size() <= 96, "tetto chiavi ledger: " + many.size());

        // ---------- 4) Guardia inverso su target ----------
        InverseGuard guard = new InverseGuard(24000, 4.0);
        guard.credit("pos:10,64,10", 0.8, 1000);
        near(guard.chargeInverse("pos:10,64,10", 0.8, 2000), 0.8, 1e-9,
                "rompi il piazzato recente: addebito pieno");
        check(guard.chargeInverse("pos:10,64,10", 0.8, 3000) == 0.0,
                "niente doppio addebito");
        guard.credit("chest:iron", 1.0, 1000);
        near(guard.chargeInverse("chest:iron", 0.4, 2000), 0.4, 1e-9,
                "ritiro parziale addebita parziale");
        near(guard.peek("chest:iron", 2000), 0.6, 1e-9, "residuo annullabile");
        // Fuori finestra: effetto reale, niente addebito (demolizione vecchia).
        check(guard.chargeInverse("chest:iron", 0.6, 1000 + 24001) == 0.0,
                "finestra scaduta: niente addebito");
        // Tick regredito: niente scadenza gratis.
        guard.credit("pos:1,2,3", 1.0, 50000);
        near(guard.chargeInverse("pos:1,2,3", 1.0, 10), 1.0, 1e-9,
                "tick regredito non fa scadere la guardia");
        guard.credit("cap", 100.0, 0);
        near(guard.peek("cap", 0), 4.0, 1e-9, "credito per target cappato");
        InverseGuard guard2 = InverseGuard.decode(guard.encode(), 24000, 4.0);
        near(guard2.peek("cap", 0), 4.0, 1e-9, "guard encode/decode");
        check(InverseGuard.decode("rotto", 24000, 4.0).size() == 0,
                "guard decode sporco tollerato");

        // ---------- 5) UCB mascherato cap 3.5 ----------
        ExploreContext calm = new ExploreContext();
        // Valori research_reward/01 §5.3: N=20 mai provata ~2.1, 9 prove ~0.7.
        near(RewardRules.explorationBonus(1.0, 20, 0, calm), 2.11, 0.02,
                "UCB mai provata N=20");
        near(RewardRules.explorationBonus(1.0, 20, 9, calm), 0.67, 0.02,
                "UCB 9 prove");
        check(RewardRules.explorationBonus(1.0, 20, 50, calm)
                < RewardRules.explorationBonus(1.0, 20, 9, calm),
                "bonus cala con le prove");
        check(RewardRules.explorationBonus(1.5, 100000, 0, calm) == 3.5,
                "cap assoluto 3.5 anche curiosita' bambino");
        check(RewardRules.explorationBonus(0.0, 20, 0, calm) == 0.0,
                "curiosita' zero: bonus zero");
        check(RewardRules.explorationBonus(Double.NaN, 20, 0, calm) == 0.0,
                "curiosita' NaN: bonus zero");
        // Maschere: zero esatto in emergenza/notte/rischio e gli altri.
        String[] maskNames = {"emergenza", "bisogno critico", "notte fuori riparo",
                "rischio alto", "irreversibile", "fascia diversa"};
        for (int i = 0; i < maskNames.length; i++) {
            ExploreContext ctx = new ExploreContext();
            switch (i) {
                case 0 -> ctx.emergency = true;
                case 1 -> ctx.criticalNeed = true;
                case 2 -> ctx.night = true;
                case 3 -> ctx.risk = 0.26;
                case 4 -> ctx.irreversible = true;
                case 5 -> ctx.sameBand = false;
            }
            check(RewardRules.explorationBonus(1.5, 20, 0, ctx) == 0.0,
                    "UCB zero in " + maskNames[i]);
            check(!RewardRules.explorationMaskReason(ctx).isEmpty(),
                    "motivo maschera per " + maskNames[i]);
        }
        ExploreContext shelteredNight = new ExploreContext();
        shelteredNight.night = true;
        shelteredNight.sheltered = true;
        check(RewardRules.explorationBonus(1.0, 20, 0, shelteredNight) > 0,
                "notte al riparo: esplorazione lecita");
        ExploreContext edgeRisk = new ExploreContext();
        edgeRisk.risk = 0.25;
        check(RewardRules.explorationBonus(1.0, 20, 0, edgeRisk) > 0,
                "rischio al limite 0.25: ancora lecita");

        // ---------- 6) Drive intrinseci con sazieta' ----------
        DriveState drives = new DriveState(0.0);
        near(drives.points(Drive.SOCIAL, 6.0, calm), 6.0, 1e-9,
                "digiuno sociale: punti pieni");
        double delta1 = drives.satisfy(Drive.SOCIAL, 0.8);
        double delta2 = drives.satisfy(Drive.SOCIAL, 0.8);
        check(delta1 > delta2 && delta2 > 0, "sazieta' a rendimenti decrescenti");
        drives.satisfy(Drive.SOCIAL, 1.0);
        drives.satisfy(Drive.SOCIAL, 1.0);
        check(drives.points(Drive.SOCIAL, 6.0, calm) < 0.1,
                "sazio di chiacchiere: punti ~0, torna al lavoro");
        // Decadimento: emivita social 12000 tick vissuti.
        near(RewardRules.satietyAfter(1.0, 12000, Drive.SOCIAL), 0.5, 1e-9,
                "emivita sazieta' social");
        near(RewardRules.satietyAfter(1.0, 10_000_000, Drive.SOCIAL),
                RewardRules.satietyAfter(1.0, 24000, Drive.SOCIAL), 1e-12,
                "elapsed cappato a un giorno: niente catch-up drive");
        DriveState decayed = new DriveState(1.0);
        decayed.decay(24000);
        check(decayed.hunger(Drive.SOCIAL) > 0.7, "dopo un giorno torna la fame sociale");
        // Maschere drive: emergenza azzera tutto; notte solo explore/play.
        ExploreContext emergency = new ExploreContext();
        emergency.emergency = true;
        check(drives.points(Drive.PLAY, 6.0, emergency) == 0.0,
                "drive zero in emergenza");
        ExploreContext night = new ExploreContext();
        night.night = true;
        DriveState hungry = new DriveState(0.0);
        check(hungry.points(Drive.EXPLORATION, 6.0, night) == 0.0,
                "esplorazione zero di notte fuori riparo");
        check(hungry.points(Drive.SOCIAL, 6.0, night) > 0,
                "socialita' al falo' di notte lecita");
        // Curiosita' esauribile anti noisy-TV.
        check(RewardRules.explorationCredit(0) == 0.0, "zero fatti nuovi: zero credito");
        check(RewardRules.explorationCredit(-3) == 0.0, "fatti negativi: zero");
        check(RewardRules.explorationCredit(1) > 0
                && RewardRules.explorationCredit(100) <= 1.0,
                "credito curiosita' cappato");
        check(RewardRules.explorationCredit(2) - RewardRules.explorationCredit(1)
                > RewardRules.explorationCredit(100) - RewardRules.explorationCredit(99),
                "credito curiosita' decrescente");
        DriveState restoredDrives = DriveState.decode(drives.encode());
        near(restoredDrives.satiety(Drive.SOCIAL), drives.satiety(Drive.SOCIAL), 1e-12,
                "drive encode/decode");
        check(DriveState.decode("rotto,,").satiety(Drive.PLAY) == 0.3,
                "drive decode sporco: default");

        // ---------- 7) Punizioni mai cibo/letto/sicurezza/corpo ----------
        check(RewardRules.isProtectedSanctionTarget("food"), "cibo protetto");
        check(RewardRules.isProtectedSanctionTarget("letto_campo"), "letto protetto");
        check(RewardRules.isProtectedSanctionTarget("sicurezza"), "sicurezza protetta");
        check(RewardRules.isProtectedSanctionTarget("cura_medica"), "cura protetta");
        check(RewardRules.isProtectedSanctionTarget(null), "target nullo protetto");
        check(!RewardRules.isProtectedSanctionTarget("privilegio_falo"),
                "privilegio sociale sanzionabile");
        check(RewardRules.punishmentBiasPoints(1.0, true) == 0.0,
                "bias punizione zero su target protetto");
        near(RewardRules.punishmentBiasPoints(1.0, false), -2.0, 1e-9,
                "bias punizione cappato a -2");
        near(RewardRules.punishmentBiasPoints(0.5, false), -1.0, 1e-9,
                "bias punizione proporzionale");

        // ---------- 8) Crediti vitalita' verificati anti-farm ----------
        // Rompi-piazza: piazza in blueprint (paga), rompe il proprio (addebita).
        CreditLedger vit = new CreditLedger();
        VerifiedWork place = new VerifiedWork();
        place.blocksPlacedBlueprint = 4;
        CreditResult placed = VitalityTimer.creditForVerified(place, vit, 3);
        near(placed.creditTicks, 4 * VitalityTimer.CREDIT_BLOCK_PLACED, 1e-9,
                "piazzato in blueprint paga");
        VerifiedWork unplace = new VerifiedWork();
        unplace.ownBlocksBrokenRecent = 4;
        CreditResult unplaced = VitalityTimer.creditForVerified(unplace, vit, 3);
        near(unplaced.debitTicks, placed.creditTicks, 1e-9,
                "rompi il proprio piazzato: addebito uguale");
        check(placed.netTicks() + unplaced.netTicks() == 0.0,
                "ciclo rompi-piazza somma zero");
        // Chest shuffle: deposito netto +16 poi -16.
        VerifiedWork deposit = new VerifiedWork();
        deposit.itemsDepositedNet = 16;
        CreditResult dep = VitalityTimer.creditForVerified(deposit, vit, 3);
        VerifiedWork withdrawAll = new VerifiedWork();
        withdrawAll.itemsDepositedNet = -16;
        CreditResult wd = VitalityTimer.creditForVerified(withdrawAll, vit, 3);
        check(dep.netTicks() + wd.netTicks() == 0.0, "chest shuffle somma zero");
        // Craft spazzatura: un decimo e satura il budget CRAFT.
        CreditLedger craftLedger = new CreditLedger();
        VerifiedWork junk = new VerifiedWork();
        junk.itemsCraftedJunk = 8;
        CreditResult junkResult = VitalityTimer.creditForVerified(junk, craftLedger, 1);
        near(junkResult.creditTicks, 8 * VitalityTimer.CREDIT_ITEM_CRAFTED * 0.1, 1e-9,
                "craft spazzatura credito minimo");
        VerifiedWork junkFlood = new VerifiedWork();
        junkFlood.itemsCraftedJunk = 100000;
        CreditResult flood = VitalityTimer.creditForVerified(junkFlood, craftLedger, 1);
        double craftDayCap = VitalityTimer.effectiveUnits(0, 100000,
                CreditSource.CRAFT.fullUnitsPerDay) * VitalityTimer.CREDIT_ITEM_CRAFTED * 0.1;
        check(flood.creditTicks <= craftDayCap + 1e-9,
                "inondazione craft cappata dal ledger giornaliero");
        // Pacing: avanti-indietro netto zero; allontanamento addebita.
        CreditLedger moveLedger = new CreditLedger();
        VerifiedWork toward = new VerifiedWork();
        toward.netBlocksTowardGoal = 50;
        CreditResult towardResult = VitalityTimer.creditForVerified(toward, moveLedger, 1);
        VerifiedWork away = new VerifiedWork();
        away.netBlocksTowardGoal = -50;
        CreditResult awayResult = VitalityTimer.creditForVerified(away, moveLedger, 1);
        check(towardResult.netTicks() + awayResult.netTicks() == 0.0,
                "pacing avanti-indietro somma zero");
        // Rendimento decrescente giornaliero per sorgente con integrazione fasce.
        CreditLedger mineLedger = new CreditLedger();
        VerifiedWork mineDay = new VerifiedWork();
        mineDay.blocksBrokenNet = 24;
        near(VitalityTimer.creditForVerified(mineDay, mineLedger, 1).creditTicks,
                24 * VitalityTimer.CREDIT_BLOCK_BROKEN, 1e-9, "prime 24 unita' piene");
        check(mineLedger.peekFactor(CreditSource.BLOCK_BROKEN, 1) == 0.6,
                "oltre le unita' piene fattore 0.6");
        VerifiedWork mineMore = new VerifiedWork();
        mineMore.blocksBrokenNet = 24;
        near(VitalityTimer.creditForVerified(mineMore, mineLedger, 1).creditTicks,
                24 * 0.6 * VitalityTimer.CREDIT_BLOCK_BROKEN, 1e-9,
                "seconda fascia 0.6 integrata");
        check(VitalityTimer.creditForVerified(mineDay, mineLedger, 2).creditTicks
                == 24 * VitalityTimer.CREDIT_BLOCK_BROKEN,
                "nuovo giorno vissuto: ledger resetta");
        // Lavoro vero quotidiano resta ben sopra il pareggio (24000 tick/giorno).
        CreditLedger worker = new CreditLedger();
        VerifiedWork day = new VerifiedWork();
        day.blocksBrokenNet = 12;
        day.blocksPlacedBlueprint = 6;
        day.itemsDepositedNet = 16;
        day.itemsCraftedUseful = 4;
        day.netBlocksTowardGoal = 80;
        check(VitalityTimer.creditForVerified(day, worker, 1).netTicks() > 24000,
                "giornata di lavoro vero sopra il pareggio vitalita'");
        // Encode/decode ledger + sporco.
        CreditLedger vitRestored = CreditLedger.decode(vit.encode());
        check(vitRestored.livedDay() == 3, "credit ledger decode giorno");
        check(CreditLedger.decode("rotto").livedDay() == Long.MIN_VALUE,
                "credit ledger decode sporco tollerato");
        check(VitalityTimer.creditForVerified(null, vit, 3).netTicks() == 0.0,
                "lavoro nullo: credito zero");

        // Addebito sul timer: pavimento alla soglia bassa, mai morte.
        VitalityTimer.Settings settings = new VitalityTimer.Settings(
                true, 5.0, 0.20, true, 0.5, 1.0);
        VitalityTimer timer = new VitalityTimer();
        VitalityTimer.Context idle = new VitalityTimer.Context();
        idle.healthyAdult = true;
        idle.simpleJobAvailable = true;
        idle.movedRecently = true;
        timer.update(0, 0, idle, settings); // inizializza pieno
        double applied = timer.debitCredit(1_000_000, settings);
        near(timer.remainingTicks(), settings.lowTicks(), 1e-9,
                "addebito fermo alla soglia bassa");
        check(applied > 0 && timer.debitCredit(1000, settings) == 0.0,
                "sotto soglia bassa nessun addebito ulteriore");
        check(timer.band(settings) == VitalityTimer.Band.LOW,
                "addebito mai in banda critica/vuota");

        // creditFor storico: valori piccoli invariati, burst cappato.
        near(VitalityTimer.creditFor(4, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                4 * VitalityTimer.CREDIT_BLOCK_BROKEN, 1e-9,
                "creditFor piccolo invariato");
        double burst = VitalityTimer.creditFor(100000, 100000, 0, 0, 0,
                100000, 100000, 100000, 0, 0);
        check(burst < 5 * VitalityTimer.TICKS_PER_DAY,
                "burst gesti cappato sotto 5 giorni: " + burst);

        // ---------- 9) ActionMetrics verificati ----------
        ActionMetrics metrics = new ActionMetrics();
        metrics.blocksBroken = 10;
        metrics.blocksPlaced = 10;
        metrics.verifiedBlocksBroken = 8;
        metrics.verifiedBlocksPlaced = 9;
        metrics.inverseActions = 2;
        metrics.itemsCraftedUseful = 3;
        metrics.itemsCraftedJunk = 20;
        metrics.netStockGain = -4;
        check(metrics.total() == 20, "total storico solo gesti");
        check(metrics.verifiedTotal() == 8 + 9 + 3, "verifiedTotal effetti utili");
        near(metrics.inverseRatio(), 2.0 / 22.0, 1e-9, "quota inversi red flag");
        near(metrics.dominantGestureShare(), 0.5, 1e-9, "sorgente dominante");
        long[] snap = metrics.snapshot();
        metrics.blocksBroken += 5;
        metrics.inverseActions += 1;
        long[] delta = metrics.deltaSince(snap);
        check(delta[0] == 5 && delta[10] == 1, "delta snapshot ordine stabile");
        check(metrics.deltaSince(null).length == snap.length,
                "delta da snapshot nullo sicuro");
        check(metrics.summary().contains("inversi=3"), "summary mostra verificati");
        check(new ActionMetrics().inverseRatio() == 0.0, "metriche vuote ratio 0");

        System.out.println("TestRewardRules OK");
    }
}
