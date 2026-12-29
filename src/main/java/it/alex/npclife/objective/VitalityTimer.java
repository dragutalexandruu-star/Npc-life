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
     * Addebito anti-farm (inverso di un effetto gia' accreditato:
     * rompi-piazza, chest shuffle): riduce il timer ma mai sotto la
     * soglia bassa. L'addebito non e' una punizione corporea e non puo'
     * uccidere: al massimo riporta in banda LOW, da cui il lavoro vero
     * ricarica. Ritorna l'addebito effettivamente applicato. L'integratore
     * dovrebbe prima compensare l'addebito col credito pendente dello
     * stesso intervallo (vedi {@link CreditResult#netTicks()}).
     */
    public double debitCredit(double debitTicks, Settings settings) {
        if (!initialized() || !settings.enabled
                || !Double.isFinite(debitTicks) || debitTicks <= 0) {
            return 0.0;
        }
        double floor = settings.lowTicks();
        double applied = Math.min(debitTicks, Math.max(0.0, remainingTicks - floor));
        remainingTicks -= applied;
        return applied;
    }

    /**
     * Fattore di rendimento decrescente per unita' gia' accreditate
     * oggi sulla stessa sorgente (research_reward/02 R1.2): x1, x0.6,
     * x0.3, x0.1, poi 0. Stessa scala di RewardRules.unitFactor
     * (moduli indipendenti: tenere allineate).
     */
    public static double unitFactor(double unitsAlreadyToday, double fullUnits) {
        if (!Double.isFinite(unitsAlreadyToday) || !Double.isFinite(fullUnits)
                || fullUnits <= 0.0) {
            return 0.0;
        }
        double u = Math.max(0.0, unitsAlreadyToday);
        if (u < fullUnits) return 1.0;
        if (u < 2.0 * fullUnits) return 0.6;
        if (u < 4.0 * fullUnits) return 0.3;
        if (u < 8.0 * fullUnits) return 0.1;
        return 0.0;
    }

    /**
     * Unita' efficaci di un lotto, integrando le fasce di rendimento
     * decrescente: un burst enorme in un solo intervallo non aggira le
     * fasce applicando il fattore iniziale a tutto il lotto.
     */
    public static double effectiveUnits(double unitsAlreadyToday, double units,
                                        double fullUnits) {
        if (!Double.isFinite(units) || units <= 0.0
                || !Double.isFinite(fullUnits) || fullUnits <= 0.0) {
            return 0.0;
        }
        double already = Double.isFinite(unitsAlreadyToday)
                ? Math.max(0.0, unitsAlreadyToday) : 0.0;
        double[] bounds = {fullUnits, 2.0 * fullUnits, 4.0 * fullUnits,
                8.0 * fullUnits, Double.POSITIVE_INFINITY};
        double[] factors = {1.0, 0.6, 0.3, 0.1, 0.0};
        double effective = 0.0;
        double cursor = already;
        double left = units;
        for (int i = 0; i < bounds.length && left > 0; i++) {
            if (cursor >= bounds[i]) continue;
            double inTier = Math.min(left, bounds[i] - cursor);
            effective += inTier * factors[i];
            cursor += inTier;
            left -= inTier;
        }
        return effective;
    }

    /** Sorgenti di credito vitalita' con unita' piene giornaliere (R1.2/R1.5). */
    public enum CreditSource {
        BLOCK_BROKEN(24), BLOCK_PLACED(24), DEPOSIT(64), WITHDRAW(64),
        CRAFT(32), EXPLORE(4), RETURN(8), ROUTE(16), MOVE(384),
        MINE_PROGRESS(24), HELP(8), TRADE(4);

        /** Unita' al giorno vissuto accreditate a pieno; oltre, decrescente. */
        public final double fullUnitsPerDay;

        CreditSource(double fullUnitsPerDay) {
            this.fullUnitsPerDay = fullUnitsPerDay;
        }
    }

    /**
     * Ledger giornaliero dei crediti vitalita' per sorgente: rendimento
     * decrescente sulle ripetizioni del giorno vissuto e addebito
     * dell'inverso fino a concorrenza del concesso oggi. Chiude i loop
     * rompi-piazza / chest shuffle / craft spazzatura / pacing anche
     * se il gesto viene ripetuto lentamente tutto il giorno (il tetto
     * per intervallo da solo fermava solo il burst, R1.5).
     *
     * <p>Un'istanza per NPC. Il giorno e' quello vissuto: se non avanza
     * niente si resetta (niente catch-up), se regredisce (reload) i
     * tetti restano. Persistenza encode/decode tolleranti.</p>
     */
    public static final class CreditLedger {
        private final double[] unitsToday = new double[CreditSource.values().length];
        private final double[] grantedToday = new double[CreditSource.values().length];
        private long livedDay = Long.MIN_VALUE;

        public long livedDay() { return livedDay; }

        private void rollover(long day) {
            if (livedDay == Long.MIN_VALUE) {
                livedDay = day;
            } else if (day > livedDay) {
                java.util.Arrays.fill(unitsToday, 0.0);
                java.util.Arrays.fill(grantedToday, 0.0);
                livedDay = day;
            }
        }

        public double unitsToday(CreditSource source, long day) {
            rollover(day);
            return source == null ? 0.0 : unitsToday[source.ordinal()];
        }

        public double grantedToday(CreditSource source, long day) {
            rollover(day);
            return source == null ? 0.0 : grantedToday[source.ordinal()];
        }

        /** Fattore marginale corrente della sorgente (debug). */
        public double peekFactor(CreditSource source, long day) {
            rollover(day);
            return source == null ? 0.0
                    : unitFactor(unitsToday[source.ordinal()], source.fullUnitsPerDay);
        }

        /**
         * Accredita {@code units} unita' della sorgente a
         * {@code creditPerUnit} tick ciascuna, con rendimento
         * decrescente giornaliero. Ritorna i tick concessi (&gt;=0).
         */
        public double apply(CreditSource source, double units,
                            double creditPerUnit, long day) {
            rollover(day);
            if (source == null || !Double.isFinite(units) || units <= 0
                    || !Double.isFinite(creditPerUnit) || creditPerUnit <= 0) {
                return 0.0;
            }
            int i = source.ordinal();
            double granted = effectiveUnits(unitsToday[i], units,
                    source.fullUnitsPerDay) * creditPerUnit;
            unitsToday[i] += units;
            grantedToday[i] += granted;
            return granted;
        }

        /**
         * Addebita l'inverso di un effetto accreditato oggi sulla
         * sorgente (ritirare il deposito, rompere il proprio piazzato,
         * allontanarsi dalla meta): ritorna la magnitudine da sottrarre,
         * al massimo quanto concesso oggi. Le unita' si liberano, cosi'
         * rifare il lavoro vero riaccredita: il ciclo resta a somma
         * zero, il lavoro nuovo paga.
         */
        public double chargeInverse(CreditSource source, double units,
                                    double creditPerUnit, long day) {
            rollover(day);
            if (source == null || !Double.isFinite(units) || units <= 0
                    || !Double.isFinite(creditPerUnit) || creditPerUnit <= 0) {
                return 0.0;
            }
            int i = source.ordinal();
            double debit = Math.min(units * creditPerUnit, grantedToday[i]);
            grantedToday[i] -= debit;
            unitsToday[i] = Math.max(0.0, unitsToday[i] - units);
            return debit;
        }

        /** Formato: {@code giorno;unita,concesso;...} in ordine enum. */
        public String encode() {
            StringBuilder sb = new StringBuilder();
            sb.append(livedDay == Long.MIN_VALUE ? -1L : livedDay);
            for (int i = 0; i < unitsToday.length; i++) {
                sb.append(';').append(unitsToday[i]).append(',').append(grantedToday[i]);
            }
            return sb.toString();
        }

        public static CreditLedger decode(String encoded) {
            CreditLedger ledger = new CreditLedger();
            if (encoded == null || encoded.isBlank()) return ledger;
            String[] parts = encoded.split(";", -1);
            try {
                long day = Long.parseLong(parts[0].trim());
                if (day >= 0) ledger.livedDay = day;
            } catch (NumberFormatException ignored) {
                return ledger;
            }
            for (int i = 1; i < parts.length
                    && i - 1 < ledger.unitsToday.length; i++) {
                String[] pair = parts[i].split(",", -1);
                if (pair.length != 2) continue;
                try {
                    double units = Double.parseDouble(pair[0].trim());
                    double granted = Double.parseDouble(pair[1].trim());
                    if (Double.isFinite(units) && units > 0) {
                        ledger.unitsToday[i - 1] = Math.min(units, 1_000_000.0);
                    }
                    if (Double.isFinite(granted) && granted > 0) {
                        ledger.grantedToday[i - 1] = Math.min(granted, 10_000_000.0);
                    }
                } catch (NumberFormatException ignored) {
                    // sorgente sporca: resta a zero
                }
            }
            return ledger;
        }
    }

    /**
     * Lavoro verificato di un intervallo (delta netti, non gesti),
     * costruito dall'entita' dai contatori verificati di ActionMetrics
     * e dallo stato del mondo. Campi con segno dove l'inverso deve
     * addebitare: deposito netto negativo = ritiro che annulla,
     * movimento netto negativo = allontanamento dalla meta impegnata
     * (potenziale R7.1, non pacing).
     */
    public static final class VerifiedWork {
        /** Blocchi rotti con materiale nuovo (escluso proprio piazzato recente). */
        public long blocksBrokenNet;
        /** Blocchi piazzati in cella blueprint/lotto. */
        public long blocksPlacedBlueprint;
        /** Blocchi propri/del campo piazzati di recente e rotti: inverso. */
        public long ownBlocksBrokenRecent;
        /** Delta netto scorte cassa verso deficit, con segno (item). */
        public long itemsDepositedNet;
        /** Item ritirati per un uso impegnato (non shuffle). */
        public long itemsWithdrawnForUse;
        /** Craft che colma un deficit dichiarato. */
        public long itemsCraftedUseful;
        /** Craft fuori deficit: credito minimo decrescente. */
        public long itemsCraftedJunk;
        /** Fatti nuovi verificati (non coordinate nuove: anti noisy-TV). */
        public long placesLearnedNewFacts;
        /** Ritorni a posti noti che chiudono un viaggio con scopo. */
        public long knownReturnsPurposeful;
        /** Rotte riusate che chiudono un viaggio con scopo. */
        public long routeReusesPurposeful;
        /** Diminuzione netta distanza lungo il path alla meta, con segno. */
        public double netBlocksTowardGoal;
        /** Progresso mining parziale, in frazioni di blocco. */
        public double mineProgressDelta;
        public long helpCount;
        public long tradesCompleted;
    }

    /** Esito credito verificato: credito e addebito separati. */
    public static final class CreditResult {
        public double creditTicks;
        public double debitTicks;

        /** Netto da sommare al credito pendente (puo' essere negativo:
         *  l'eccesso va a {@link #debitCredit(double, Settings)}). */
        public double netTicks() {
            return creditTicks - debitTicks;
        }
    }

    /**
     * Credito vitalita' da lavoro verificato con ledger anti-farm:
     * delta netti, inversi addebitati, saturazione giornaliera per
     * sorgente, craft spazzatura a credito minimo. E' la via da usare
     * al posto di {@link #creditFor} quando l'entita' puo' fornire i
     * delta verificati; {@code creditFor} resta per compatibilita'.
     */
    public static CreditResult creditForVerified(VerifiedWork work,
                                                 CreditLedger ledger, long livedDay) {
        CreditResult result = new CreditResult();
        if (work == null || ledger == null) return result;
        result.creditTicks += ledger.apply(CreditSource.BLOCK_BROKEN,
                Math.max(0, work.blocksBrokenNet), CREDIT_BLOCK_BROKEN, livedDay);
        result.creditTicks += ledger.apply(CreditSource.BLOCK_PLACED,
                Math.max(0, work.blocksPlacedBlueprint), CREDIT_BLOCK_PLACED, livedDay);
        result.debitTicks += ledger.chargeInverse(CreditSource.BLOCK_PLACED,
                Math.max(0, work.ownBlocksBrokenRecent), CREDIT_BLOCK_PLACED, livedDay);
        if (work.itemsDepositedNet > 0) {
            result.creditTicks += ledger.apply(CreditSource.DEPOSIT,
                    work.itemsDepositedNet, CREDIT_ITEM_DEPOSITED, livedDay);
        } else if (work.itemsDepositedNet < 0) {
            result.debitTicks += ledger.chargeInverse(CreditSource.DEPOSIT,
                    -work.itemsDepositedNet, CREDIT_ITEM_DEPOSITED, livedDay);
        }
        result.creditTicks += ledger.apply(CreditSource.WITHDRAW,
                Math.max(0, work.itemsWithdrawnForUse), CREDIT_ITEM_WITHDRAWN, livedDay);
        result.creditTicks += ledger.apply(CreditSource.CRAFT,
                Math.max(0, work.itemsCraftedUseful), CREDIT_ITEM_CRAFTED, livedDay);
        // Craft spazzatura: un decimo, e consuma lo stesso budget CRAFT
        // giornaliero, cosi' inondare di bottoni satura anche se stesso.
        result.creditTicks += ledger.apply(CreditSource.CRAFT,
                Math.max(0, work.itemsCraftedJunk), CREDIT_ITEM_CRAFTED * 0.1, livedDay);
        result.creditTicks += ledger.apply(CreditSource.EXPLORE,
                Math.max(0, work.placesLearnedNewFacts), CREDIT_PLACE_LEARNED, livedDay);
        result.creditTicks += ledger.apply(CreditSource.RETURN,
                Math.max(0, work.knownReturnsPurposeful), CREDIT_KNOWN_RETURN, livedDay);
        result.creditTicks += ledger.apply(CreditSource.ROUTE,
                Math.max(0, work.routeReusesPurposeful), CREDIT_ROUTE_REUSE, livedDay);
        if (Double.isFinite(work.netBlocksTowardGoal)) {
            if (work.netBlocksTowardGoal > 0) {
                result.creditTicks += ledger.apply(CreditSource.MOVE,
                        Math.min(work.netBlocksTowardGoal, 128.0),
                        CREDIT_PER_BLOCK_MOVED, livedDay);
            } else if (work.netBlocksTowardGoal < 0) {
                result.debitTicks += ledger.chargeInverse(CreditSource.MOVE,
                        Math.min(-work.netBlocksTowardGoal, 128.0),
                        CREDIT_PER_BLOCK_MOVED, livedDay);
            }
        }
        if (Double.isFinite(work.mineProgressDelta) && work.mineProgressDelta > 0) {
            result.creditTicks += ledger.apply(CreditSource.MINE_PROGRESS,
                    Math.min(work.mineProgressDelta, 4.0),
                    CREDIT_MINE_PROGRESS_FULL, livedDay);
        }
        result.creditTicks += ledger.apply(CreditSource.HELP,
                Math.max(0, work.helpCount), CREDIT_HELP, livedDay);
        result.creditTicks += ledger.apply(CreditSource.TRADE,
                Math.max(0, work.tradesCompleted), CREDIT_TRADE, livedDay);
        return result;
    }

    /**
     * Credito totale da delta dei contatori ActionMetrics + progressi
     * parziali (via storica a gesti, per compatibilita': preferire
     * {@link #creditForVerified} con delta netti verificati).
     * Anti-burst per intervallo (R1.5): oltre le prime unita' il
     * credito marginale dimezza e oltre il doppio si azzera, cosi' un
     * intervallo con centinaia di gesti non riempie giorni di timer.
     * I conteggi item restano cappati: un deposito da 64 item e'
     * un'azione, non sessantaquattro.
     */
    public static double creditFor(long blocksBroken, long blocksPlaced,
                                   long itemsDeposited, long itemsWithdrawn,
                                   long itemsCrafted, long placesLearned,
                                   long knownReturns, long routeReuses,
                                   double blocksMovedTowardGoal,
                                   double mineProgressDelta) {
        double credit = 0.0;
        credit += burstUnits(Math.max(0, blocksBroken), 12) * CREDIT_BLOCK_BROKEN;
        credit += burstUnits(Math.max(0, blocksPlaced), 12) * CREDIT_BLOCK_PLACED;
        credit += Math.min(Math.max(0, itemsDeposited), 16) * CREDIT_ITEM_DEPOSITED;
        credit += Math.min(Math.max(0, itemsWithdrawn), 16) * CREDIT_ITEM_WITHDRAWN;
        credit += Math.min(Math.max(0, itemsCrafted), 8) * CREDIT_ITEM_CRAFTED;
        credit += burstUnits(Math.max(0, placesLearned), 2) * CREDIT_PLACE_LEARNED;
        credit += burstUnits(Math.max(0, knownReturns), 2) * CREDIT_KNOWN_RETURN;
        credit += burstUnits(Math.max(0, routeReuses), 4) * CREDIT_ROUTE_REUSE;
        if (Double.isFinite(blocksMovedTowardGoal) && blocksMovedTowardGoal > 0) {
            credit += Math.min(blocksMovedTowardGoal, 64.0) * CREDIT_PER_BLOCK_MOVED;
        }
        if (Double.isFinite(mineProgressDelta) && mineProgressDelta > 0) {
            credit += Math.min(mineProgressDelta, 1.0) * CREDIT_MINE_PROGRESS_FULL;
        }
        return credit;
    }

    /** Unita' efficaci anti-burst: pieno, x0.5, poi zero. */
    private static double burstUnits(double units, double fullUnits) {
        if (units <= 0) return 0.0;
        double effective = Math.min(units, fullUnits);
        double rest = units - fullUnits;
        if (rest > 0) effective += Math.min(rest, fullUnits) * 0.5;
        return effective;
    }

    private static double clampFinite(double v, double min, double max, double def) {
        if (!Double.isFinite(v)) return def;
        return Math.max(min, Math.min(max, v));
    }
}
