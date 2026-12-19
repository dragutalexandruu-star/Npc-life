// Test logica pura timer vitalita' morbido (niente Minecraft).
// Compilare con VitalityTimer.java e lanciare il main:
//   javac -d /tmp/vit src/main/java/it/alex/npclife/objective/VitalityTimer.java \
//         tools/vitality/TestVitalityTimer.java && java -cp /tmp/vit TestVitalityTimer
import it.alex.npclife.objective.VitalityTimer;

public class TestVitalityTimer {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    static VitalityTimer.Context idleHealthyAdult() {
        VitalityTimer.Context ctx = new VitalityTimer.Context();
        ctx.healthyAdult = true;
        ctx.simpleJobAvailable = true;
        ctx.movedRecently = true;
        return ctx;
    }

    /** Avanza a passi giornalieri (elapsed cappato a 1 giorno per update). */
    static VitalityTimer.Result advance(VitalityTimer t, double days, double creditPerDay,
                                        VitalityTimer.Context ctx,
                                        VitalityTimer.Settings s) {
        VitalityTimer.Result last = null;
        double left = days;
        while (left > 0) {
            double step = Math.min(1.0, left);
            last = t.update(step * VitalityTimer.TICKS_PER_DAY,
                    creditPerDay * step, ctx, s);
            left -= step;
        }
        return last;
    }

    public static void main(String[] args) {
        VitalityTimer.Settings soft = new VitalityTimer.Settings(
                true, 5.0, 0.20, true, 0.5, 1.0);

        // 1) Adulto sano davvero fermo: avvisi, zero dopo 5 giorni, morte
        //    solo dopo l'intero periodo di grazia (0.5 giorni).
        VitalityTimer t = new VitalityTimer();
        VitalityTimer.Context idle = idleHealthyAdult();
        VitalityTimer.Result r = advance(t, 4.0, 0, idle, soft);
        check(t.band(soft) == VitalityTimer.Band.LOW, "a 4 giorni fermo: banda LOW");
        check(t.warnedLow(), "avviso soglia bassa emesso");
        r = advance(t, 1.0, 0, idle, soft);
        check(t.remainingTicks() == 0, "a 5 giorni fermo: timer a zero");
        check(t.warnedCritical(), "avviso critica emesso");
        check(!r.deathDue, "niente morte immediata a zero: prima la grazia");
        r = advance(t, 0.4, 0, idle, soft);
        check(!r.deathDue, "grazia non ancora finita");
        r = advance(t, 0.2, 0, idle, soft);
        check(r.deathDue, "morte solo dopo grazia intera da fermo");

        // 2) Un'azione completata in grazia salva e ricarica in proporzione.
        VitalityTimer t2 = new VitalityTimer();
        advance(t2, 5.0, 0, idle, soft);
        check(t2.remainingTicks() == 0, "t2 a zero");
        double credit = VitalityTimer.creditFor(4, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        r = t2.update(0, credit, idle, soft);
        check(t2.remainingTicks() == 4 * VitalityTimer.CREDIT_BLOCK_BROKEN,
                "4 blocchi rotti ricaricano in proporzione");
        check(t2.graceRemainingTicks() < 0, "grazia annullata dall'azione");
        check(!r.deathDue, "salvato dall'azione");

        // 3) Lavoro normale quotidiano: il timer non scende mai in banda bassa.
        VitalityTimer t3 = new VitalityTimer();
        double dailyWork = VitalityTimer.creditFor(10, 5, 8, 4, 2, 0, 0, 0, 40, 0);
        advance(t3, 30.0, dailyWork, idle, soft);
        check(t3.band(soft) == VitalityTimer.Band.OK, "chi lavora resta OK");
        check(t3.fraction(soft) > 0.9, "chi lavora resta quasi pieno");

        // 4) Protezioni: bambino/anziano/malato (protectedCategory),
        //    viaggiatore, lavoro lungo, obiettivo bloccato, lavoro
        //    semplice assente, NPC congelato: mai sotto soglia, mai morte.
        String[] names = {"protetto", "viaggiatore", "lavoro lungo",
                "obiettivo bloccato", "niente lavoro semplice", "congelato"};
        for (int i = 0; i < names.length; i++) {
            VitalityTimer tp = new VitalityTimer();
            VitalityTimer.Context ctx = idleHealthyAdult();
            switch (i) {
                case 0 -> { ctx.protectedCategory = true; ctx.healthyAdult = false; }
                case 1 -> ctx.travelling = true;
                case 2 -> ctx.engaged = true;
                case 3 -> ctx.blockedObjective = true;
                case 4 -> ctx.simpleJobAvailable = false;
                case 5 -> ctx.movedRecently = false;
            }
            VitalityTimer.Result rp = advance(tp, 60.0, 0, ctx, soft);
            check(!rp.deathDue, names[i] + ": mai morte da timer");
            check(tp.remainingTicks() >= soft.lowTicks() - 0.001,
                    names[i] + ": pavimento alla soglia bassa");
        }

        // 5) Obiettivo bloccato (campo congelato): decadimento in pausa.
        VitalityTimer t5 = new VitalityTimer();
        VitalityTimer.Context blocked = idleHealthyAdult();
        blocked.blockedObjective = true;
        advance(t5, 10.0, 0, blocked, soft);
        check(t5.remainingTicks() == soft.maxTicks(),
                "bloccato da sistema: timer in pausa, pieno");

        // 6) Mangiare/dormire rallentano, non ricaricano da soli.
        VitalityTimer t6 = new VitalityTimer();
        VitalityTimer.Context sleep = idleHealthyAdult();
        sleep.sleeping = true;
        advance(t6, 4.0, 0, sleep, soft);
        check(t6.remainingTicks() == soft.maxTicks() - 4 * 24000 * 0.25,
                "dormire: decadimento a un quarto");
        VitalityTimer t6b = new VitalityTimer();
        VitalityTimer.Context eat = idleHealthyAdult();
        eat.eating = true;
        advance(t6b, 2.0, 0, eat, soft);
        check(t6b.remainingTicks() == soft.maxTicks() - 2 * 24000 * 0.5,
                "mangiare: decadimento a meta'");

        // 7) Progressi parziali contano: movimento verso obiettivo e
        //    mining parziale ricaricano senza completamenti.
        double partial = VitalityTimer.creditFor(0, 0, 0, 0, 0, 0, 0, 0, 20, 0.5);
        check(partial == 20 * VitalityTimer.CREDIT_PER_BLOCK_MOVED
                        + 0.5 * VitalityTimer.CREDIT_MINE_PROGRESS_FULL,
                "progressi parziali accreditati");

        // 8) Crediti item cappati: un deposito enorme non riempie da solo.
        double capped = VitalityTimer.creditFor(0, 0, 640, 640, 640, 0, 0, 0, 0, 0);
        check(capped < soft.maxTicks() * 0.1, "crediti item cappati per intervallo");

        // 9) Disattivato / morte disattivata: niente decadimento letale.
        VitalityTimer.Settings off = new VitalityTimer.Settings(
                false, 5.0, 0.20, true, 0.5, 1.0);
        VitalityTimer t9 = new VitalityTimer();
        r = advance(t9, 30.0, 0, idle, off);
        check(!r.deathDue && t9.remainingTicks() == off.maxTicks(),
                "timer disattivato: nessun decadimento");
        VitalityTimer.Settings noDeath = new VitalityTimer.Settings(
                true, 5.0, 0.20, false, 0.5, 1.0);
        VitalityTimer t9b = new VitalityTimer();
        r = advance(t9b, 30.0, 0, idle, noDeath);
        check(!r.deathDue && t9b.remainingTicks() >= noDeath.lowTicks() - 0.001,
                "morte disattivata: pavimento alla soglia bassa");

        // 10) Config sporca: clamp sicuri, mai NaN/zero letale.
        VitalityTimer.Settings dirty = new VitalityTimer.Settings(
                true, Double.NaN, 99.0, true, -5.0, Double.POSITIVE_INFINITY);
        check(dirty.days == 5.0 && dirty.lowFraction == 0.5
                        && dirty.graceDays == 0.25 && dirty.creditScale == 1.0,
                "clamp config sporca");
        VitalityTimer t10 = new VitalityTimer();
        t10.restore(Double.NaN, Double.NaN, false, false, soft);
        check(t10.remainingTicks() == soft.maxTicks(),
                "NBT assente/sporco: timer pieno, mai zero");
        t10.restore(1000.0, -1, true, false, soft);
        check(t10.remainingTicks() == 1000.0 && t10.warnedLow(),
                "restore NBT valido");

        // 11) Chunk scaricato = pausa: elapsed enorme cappato a un giorno
        //     per update (l'entita' passa solo tick vissuti cappati).
        VitalityTimer t11 = new VitalityTimer();
        t11.update(100.0 * VitalityTimer.TICKS_PER_DAY, 0, idle, soft);
        check(t11.remainingTicks() >= soft.maxTicks() - VitalityTimer.TICKS_PER_DAY,
                "niente catch-up: elapsed cappato");

        // 12) Diventato protetto sotto soglia: non viene spinto piu' giu'.
        VitalityTimer t12 = new VitalityTimer();
        advance(t12, 4.9, 0, idle, soft);
        double before = t12.remainingTicks();
        VitalityTimer.Context sick = idleHealthyAdult();
        sick.protectedCategory = true;
        sick.healthyAdult = false;
        r = advance(t12, 30.0, 0, sick, soft);
        check(!r.deathDue && t12.remainingTicks() == before,
                "malato sotto soglia: decadimento fermo, mai morte");

        System.out.println("TestVitalityTimer OK");
    }
}
