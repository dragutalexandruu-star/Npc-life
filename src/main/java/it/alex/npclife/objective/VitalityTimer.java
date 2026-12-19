package it.alex.npclife.objective;

/**
 * Timer di vitalita' morbido (scelta Alex 2026-12-19): logica pura, niente
 * Minecraft, testabile da sola (tools/vitality/TestVitalityTimer.java).
 *
 * Idea: un NPC adulto sano che resta davvero fermo per giorni vissuti
 * (default 5 giorni Minecraft) senza completare nessuna azione si spegne.
 * Ogni azione completata ricarica in proporzione; mangiare/dormire
 * rallentano il decadimento; sotto soglia l'NPC rallenta e cerca
 * aiuto/lavoro semplice (comportamento in NpcEntity).
 *
 * Protezioni (mai morte per bug o blocco del sistema, vedi prova distante
 * 2026-12-19: campo congelato, incarico impossibile):
 * - tempo solo vissuto: l'entita' chiama update() solo mentre ticka a
 *   chunk caricato, con elapsed cappato; chunk scaricato = pausa,
 *   niente catch-up;
 * - bambini/teen/anziani/malati/viaggiatori/campi pre-scoperta: pavimento
 *   alla soglia bassa, mai morte da timer;
 * - lavoro lungo in corso (routine/mining/cantiere/combattimento):
 *   decadimento rallentato e pavimento, i progressi parziali contano;
 * - obiettivo assegnato ma bloccato/impossibile o lavoro semplice non
 *   disponibile o NPC incapace di muoversi (congelato da bug):
 *   decadimento in pausa o pavimento, mai morte;
 * - a zero serve ancora un periodo di grazia intero da adulto sano,
 *   libero, capace di muoversi e con lavoro semplice disponibile,
 *   dopo gli avvisi di soglia bassa e critica; qualsiasi azione
 *   completata nel frattempo lo salva.
 */
public final class VitalityTimer {
    public static final long TICKS_PER_DAY = 24000L;

    // Crediti per azione completata, in tick di vitalita' ricaricati.
    // Taratura morbida: una giornata di lavoro normale (decine di blocchi
    // rotti/piazzati, depositi, craft) ricarica ben oltre un giorno;
    // anche poche azioni al giorno tengono il timer lontano da zero
    // (~14 blocchi rotti/piazzati al giorno bastano a restare in pari).
    public static final double CREDIT_BLOCK_BROKEN = 1800.0;    // mining/raccolta
    public static final double CREDIT_BLOCK_PLACED = 1800.0;    // costruzione
    public static final double CREDIT_ITEM_DEPOSITED = 240.0;  // per item, cappato
    public static final double CREDIT_ITEM_WITHDRAWN = 120.0;   // per item, cappato
    public static final double CREDIT_ITEM_CRAFTED = 600.0;    // per item, cappato
    public static final double CREDIT_PLACE_LEARNED = 6000.0;  // esplorazione riuscita
    public static final double CREDIT_KNOWN_RETURN = 3000.0;   // ritorno a posto noto
    public static final double CREDIT_ROUTE_REUSE = 1200.0;    // rotta riusata
    public static final double CREDIT_HELP = 3000.0;           // aiuto dato/ricevuto
    public static final double CREDIT_TRADE = 6000.0;          // commercio completato
    /** Movimento verso un obiettivo/viaggio: credito parziale per blocco. */
    public static final double CREDIT_PER_BLOCK_MOVED = 40.0;
    /** Progresso parziale di mining (frazione 0..1 del blocco): credito. */
    public static final double CREDIT_MINE_PROGRESS_FULL = 900.0;

    public enum Band { OK, LOW, CRITICAL, EMPTY }

    /** Impostazioni da config, gia' clampate da NpcLifeConfig. */
    public static final class Settings {
        public final boolean enabled;
        public final double days;
        public final double lowFraction;
        public final boolean deathEnabled;
        public final double graceDays;
        public final double creditScale;

        public Settings(boolean enabled, double days, double lowFraction,
                        boolean deathEnabled, double graceDays, double creditScale) {
            this.enabled = enabled;
            this.days = clampFinite(days, 1.0, 30.0, 5.0);
            this.lowFraction = clampFinite(lowFraction, 0.05, 0.5, 0.20);
            this.deathEnabled = deathEnabled;
            this.graceDays = clampFinite(graceDays, 0.25, 5.0, 0.5);
            this.creditScale = clampFinite(creditScale, 0.25, 4.0, 1.0);
        }

        public double maxTicks() { return days * TICKS_PER_DAY; }
        public double lowTicks() { return maxTicks() * lowFraction; }
        public double criticalTicks() { return maxTicks() * 0.05; }
        public double graceTicks() { return graceDays * TICKS_PER_DAY; }
    }

    /** Contesto vissuto dell'NPC in questo intervallo (costruito dall'entita'). */
    public static final class Context {
        /** Bambino/teen/anziano/malato/campo pre-scoperta: mai morte da timer. */
        public boolean protectedCategory;
        /** Adulto in salute (salute e fame decenti): unico candidato alla morte. */
        public boolean healthyAdult;
        /** Migrazione/carovana: viaggio vero, mai morte da timer. */
        public boolean travelling;
        /** Routine/mining/cantiere/combattimento in corso: lavoro lungo. */
        public boolean engaged;
        /** Obiettivo assegnato ma bloccato/impossibile (bug o sistema):
         *  decadimento in pausa finche' non si sblocca o si ripiega su
         *  lavoro semplice. */
        public boolean blockedObjective;
        public boolean sleeping;
        /** Sta mangiando o ha mangiato da poco. */
        public boolean eating;
        /** Esiste un lavoro semplice raggiungibile (cassa/drop/compagno/casa). */
        public boolean simpleJobAvailable;
        /** Si e' mosso davvero di recente: non e' congelato da un bug. */
        public boolean movedRecently;
    }

    /** Esito di un update: transizioni da loggare/annunciare, morte dovuta. */
    public static final class Result {
        public Band bandBefore;
        public Band bandAfter;
        public boolean enteredLow;
        public boolean enteredCritical;
        public boolean enteredEmpty;
        public boolean recovered;
        public boolean deathDue;
    }

    private double remainingTicks = -1.0; // <0 = mai inizializzato (spawn/vecchio save)
    private double graceRemainingTicks = -1.0; // <0 = grazia non in corso
    private boolean warnedLow;
    private boolean warnedCritical;

    public boolean initialized() { return remainingTicks >= 0; }
    public double remainingTicks() { return remainingTicks; }
    public double graceRemainingTicks() { return graceRemainingTicks; }
    public boolean warnedLow() { return warnedLow; }
    public boolean warnedCritical() { return warnedCritical; }

    /** Ripristino da NBT: valori sporchi/assenti = timer pieno, mai zero. */
    public void restore(double remaining, double grace, boolean low, boolean critical,
                        Settings settings) {
        if (!Double.isFinite(remaining) || remaining < 0) {
            remainingTicks = settings.maxTicks();
            graceRemainingTicks = -1.0;
            warnedLow = false;
            warnedCritical = false;
            return;
        }
        remainingTicks = Math.min(remaining, settings.maxTicks());
        graceRemainingTicks = Double.isFinite(grace) && grace >= 0
                ? Math.min(grace, settings.graceTicks()) : -1.0;
        warnedLow = low;
        warnedCritical = critical;
    }

    public Band band(Settings settings) {
        if (!initialized()) return Band.OK;
        if (remainingTicks <= 0) return Band.EMPTY;
        if (remainingTicks <= settings.criticalTicks()) return Band.CRITICAL;
        if (remainingTicks <= settings.lowTicks()) return Band.LOW;
        return Band.OK;
    }

    public double fraction(Settings settings) {
        if (!initialized() || settings.maxTicks() <= 0) return 1.0;
        return Math.max(0.0, Math.min(1.0, remainingTicks / settings.maxTicks()));
    }

    /** Fattore di decadimento: 1 = un tick vissuto, un tick di timer. */
    public static double decayFactor(Context ctx) {
        if (ctx.blockedObjective) return 0.0; // blocco sistema: pausa, non colpa sua
        double factor = 1.0;
        if (ctx.travelling) factor *= 0.15;
        if (ctx.engaged) factor *= 0.35;
        if (ctx.sleeping) factor *= 0.25;
        if (ctx.eating) factor *= 0.5;
        if (ctx.protectedCategory) factor *= 0.5;
        return factor;
    }

    /**
     * Pavimento sotto cui il decadimento non puo' scendere in questo
     * contesto. Chi non puo' morire da timer si ferma alla soglia bassa
     * (rallenta e cerca aiuto, ma non si spegne).
     */
    public static double floorTicks(Context ctx, Settings settings) {
        if (!settings.deathEnabled || ctx.protectedCategory || ctx.travelling
                || ctx.engaged || ctx.blockedObjective || !ctx.healthyAdult
                || !ctx.simpleJobAvailable || !ctx.movedRecently) {
            return settings.lowTicks();
        }
        return 0.0;
    }

    /** Morte possibile solo da adulto sano, libero, capace e avvisato. */
    public boolean canDie(Context ctx, Settings settings) {
        return settings.enabled && settings.deathEnabled && ctx.healthyAdult
                && !ctx.protectedCategory && !ctx.travelling && !ctx.engaged
                && !ctx.blockedObjective && ctx.simpleJobAvailable
                && ctx.movedRecently && warnedLow && warnedCritical;
    }

    /**
     * Avanza il timer di elapsedTicks vissuti (gia' cappati dall'entita':
     * niente catch-up) applicando i crediti delle azioni completate
     * nell'intervallo e il decadimento col pavimento del contesto.
     */
    public Result update(double elapsedTicks, double creditTicks,
                         Context ctx, Settings settings) {
        Result result = new Result();
        if (!initialized()) {
            remainingTicks = settings.maxTicks();
        }
        result.bandBefore = band(settings);
        if (!settings.enabled) {
            result.bandAfter = result.bandBefore;
            return result;
        }
        double elapsed = Double.isFinite(elapsedTicks)
                ? Math.max(0.0, Math.min(elapsedTicks, TICKS_PER_DAY)) : 0.0;
        double credit = Double.isFinite(creditTicks)
                ? Math.max(0.0, creditTicks) * settings.creditScale : 0.0;
        // Decadimento poi crediti: chi lavora non perde credito contro il
        // tetto, e un'azione completata nell'intervallo che azzera il
        // timer salva comunque (la grazia si annulla sotto).
        double factor = decayFactor(ctx);
        double decay = elapsed * factor;
        double remainingBeforeDecay = remainingTicks;
        if (decay > 0 && remainingTicks > 0) {
            double floor = floorTicks(ctx, settings);
            // Se e' gia' sotto il pavimento (diventato protetto dopo),
            // il decadimento si ferma dov'e': mai spinto piu' giu'.
            double effectiveFloor = Math.min(remainingTicks, floor);
            remainingTicks = Math.max(effectiveFloor, remainingTicks - decay);
        }
        if (credit > 0) {
            remainingTicks = Math.min(settings.maxTicks(), remainingTicks + credit);
            if (remainingTicks > 0) graceRemainingTicks = -1.0; // salvato da un'azione
        }
        // Avvisi di soglia: una volta per discesa, reset a recupero pieno.
        if (remainingTicks > settings.lowTicks()) {
            warnedLow = false;
            warnedCritical = false;
        } else {
            if (!warnedLow) { warnedLow = true; result.enteredLow = true; }
            if (remainingTicks <= settings.criticalTicks() && !warnedCritical) {
                warnedCritical = true;
                result.enteredCritical = true;
            }
        }
        // Grazia a zero: morte solo se resta davvero fermo e libero per
        // tutto il periodo di grazia; qualsiasi credito la annulla sopra.
        if (remainingTicks <= 0) {
            remainingTicks = 0.0;
            if (graceRemainingTicks < 0) {
                graceRemainingTicks = settings.graceTicks();
                result.enteredEmpty = true;
            }
            if (canDie(ctx, settings)) {
                // La grazia consuma solo il tempo vissuto DOPO l'arrivo a
                // zero: l'intervallo che azzera il timer non la brucia.
                double graceElapsed = elapsed;
                if (result.enteredEmpty && factor > 0) {
                    graceElapsed = Math.max(0.0,
                            elapsed - remainingBeforeDecay / factor);
                }
                graceRemainingTicks -= graceElapsed;
                if (graceRemainingTicks <= 0) result.deathDue = true;
            }
            // Se non puo' morire (protetto/bloccato/fermo da bug) la grazia
            // resta congelata: mai morte silenziosa o ingiusta.
        }
        result.bandAfter = band(settings);
        result.recovered = result.bandBefore != Band.OK && result.bandAfter == Band.OK;
        return result;
    }

    /**
     * Credito totale da delta dei contatori ActionMetrics + progressi
     * parziali. I conteggi item sono cappati per intervallo: un deposito
     * da 64 item e' un'azione, non sessantaquattro.
     */
    public static double creditFor(long blocksBroken, long blocksPlaced,
                                   long itemsDeposited, long itemsWithdrawn,
                                   long itemsCrafted, long placesLearned,
                                   long knownReturns, long routeReuses,
                                   double blocksMovedTowardGoal,
                                   double mineProgressDelta) {
        double credit = 0.0;
        credit += Math.max(0, blocksBroken) * CREDIT_BLOCK_BROKEN;
        credit += Math.max(0, blocksPlaced) * CREDIT_BLOCK_PLACED;
        credit += Math.min(Math.max(0, itemsDeposited), 16) * CREDIT_ITEM_DEPOSITED;
        credit += Math.min(Math.max(0, itemsWithdrawn), 16) * CREDIT_ITEM_WITHDRAWN;
        credit += Math.min(Math.max(0, itemsCrafted), 8) * CREDIT_ITEM_CRAFTED;
        credit += Math.max(0, placesLearned) * CREDIT_PLACE_LEARNED;
        credit += Math.max(0, knownReturns) * CREDIT_KNOWN_RETURN;
        credit += Math.max(0, routeReuses) * CREDIT_ROUTE_REUSE;
        if (Double.isFinite(blocksMovedTowardGoal) && blocksMovedTowardGoal > 0) {
            credit += Math.min(blocksMovedTowardGoal, 64.0) * CREDIT_PER_BLOCK_MOVED;
        }
        if (Double.isFinite(mineProgressDelta) && mineProgressDelta > 0) {
            credit += Math.min(mineProgressDelta, 1.0) * CREDIT_MINE_PROGRESS_FULL;
        }
        return credit;
    }

    private static double clampFinite(double v, double min, double max, double def) {
        if (!Double.isFinite(v)) return def;
        return Math.max(min, Math.min(max, v));
    }
}
