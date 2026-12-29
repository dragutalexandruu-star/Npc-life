package it.alex.npclife.brain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Regole pure di reward/punishment anti-farm (RICERCA_REWARD_PUNISHMENT.md
 * §1-2, research_reward/01 §5.3+§8, 02 R1/R6/R7). Solo JDK, niente
 * Minecraft: testabile da sola (tools/reward/TestRewardRules.java).
 *
 * <p>Principi, in ordine:</p>
 * <ul>
 *   <li><b>Pagare l'effetto verificato, non il gesto</b> (R1.1): il reward
 *       nasce da delta di bisogni/scorte/socialita' misurati prima/dopo.
 *       Senza effetto verificato i componenti positivi valgono zero:
 *       aprire una cassa, raggiungere un punto, iniziare un'azione non
 *       pagano mai.</li>
 *   <li><b>Delta netto e inverso addebitato</b> (R1.3/R7): le scorte sono
 *       un potenziale {@code Phi(stock,target)}; depositare verso il
 *       deficit paga, ritirare sotto target addebita, sopra target
 *       satura a zero (R1.4). Nessun ciclo azione/inverso puo' generare
 *       reward netto positivo senza migliorare davvero lo stato.</li>
 *   <li><b>Rendimenti decrescenti e tetti giornalieri per chiave</b>
 *       (R1.2/R1.5): oltre le prime ripetizioni del giorno vissuto il
 *       reward si dimezza a ogni ripetizione e il totale positivo (e
 *       negativo) per chiave/giorno ha un budget duro.</li>
 *   <li><b>Esplorazione mascherata</b> (01 §5.3): bonus UCB cappato a
 *       3,5 punti utility, esattamente zero in emergenza, bisogno
 *       critico, notte fuori riparo, rischio alto, azione irreversibile
 *       o fascia diversa. L'apprendimento sceglie solo tra opzioni gia'
 *       sicure: mai sopra fasce, bisogni critici o veti duri.</li>
 *   <li><b>Drive intrinseci con sazieta' propria</b> (R6.4): socialita',
 *       gioco, esplorazione e mestiere hanno sazieta' che decade col
 *       tempo vissuto; a vitalita' piena l'NPC non si spegne, e sazio
 *       torna al lavoro senza punizioni. Curiosita' esauribile e solo
 *       su fatti nuovi verificati (anti noisy-TV, R6.1/R6.2).</li>
 *   <li><b>Punizione mai su cibo/letto/sicurezza/corpo</b> (invariante
 *       duro): il canale appreso e' solo un bias piccolo e cappato;
 *       non sottrae mai bisogni primari ne' sicurezza, niente punizione
 *       corporea. Vedi {@link #isProtectedSanctionTarget(String)} e
 *       {@link #punishmentBiasPoints(double, boolean)}.</li>
 * </ul>
 *
 * <p>Questo modulo non decide e non ricorda: produce numeri clampati che
 * l'integratore passa a {@code ExperienceMemory.recordOutcome} (reward
 * [-1,1]) e al punteggio utility (bonus/bias in punti). Stato: solo i
 * ledger giornalieri/inverso/drive qui sotto, con encode/decode
 * tolleranti per la persistenza NBT dell'integratore.</p>
 */
public final class RewardRules {
    private RewardRules() {
    }

    // ---- Reward da effetto verificato (research_reward/01 §8) ----
    public static final double REWARD_MIN = -1.0;
    public static final double REWARD_MAX = 1.0;
    public static final double WEIGHT_NEED = 0.45;
    public static final double WEIGHT_STOCK = 0.30;
    public static final double WEIGHT_SOCIAL = 0.15;
    public static final double WEIGHT_TIME = 0.25;
    public static final double WEIGHT_HARM = 0.60;
    /** Fallimento informativo (mondo cambiato, non colpa sua): pavimento. */
    public static final double INFORMATIVE_FAILURE_FLOOR = -0.05;
    /** Bias da preferenza appresa: mai oltre +-6 punti utility. */
    public static final double MAX_BIAS_POINTS = 6.0;
    /** Bias negativo da punizione: piccolo per costruzione (02 §3). */
    public static final double MAX_PUNISHMENT_BIAS_POINTS = 2.0;

    // ---- Esplorazione UCB mascherata (01 §5.3) ----
    public static final double UCB_CAP_POINTS = 3.5;
    public static final double UCB_COEFFICIENT = 1.2;
    /** Sopra questo rischio dell'azione il bonus e' zero. */
    public static final double UCB_MAX_RISK = 0.25;
    /** Curiosita' massima (bambini nel gioco sicuro): il cap resta 3,5. */
    public static final double MAX_CURIOSITY = 1.5;

    // ---- Tetti giornalieri per chiave (R1.5) ----
    /** Ripetizioni a pieno reward per chiave/giorno vissuto. */
    public static final int FREE_OUTCOMES_PER_DAY = 8;
    /** Budget duro di reward positivo per chiave/giorno vissuto. */
    public static final double DAILY_POSITIVE_BUDGET = 3.0;
    /** Budget duro di reward negativo (magnitudine) per chiave/giorno. */
    public static final double DAILY_NEGATIVE_BUDGET = 3.0;

    public enum FailureKind {
        /** Nessun fallimento (o successo): reward pieno da effetto. */
        NONE,
        /** Mondo cambiato / sistema: aggiorna la memoria spaziale,
         *  punisce pochissimo la preferenza (niente superstizione). */
        INFORMATIVE,
        /** Scelta sbagliata sua (senza attrezzo, meta' nota vuota):
         *  il reward negativo conta per intero. */
        CULPABLE
    }

    /**
     * Esito misurato di un'opzione (prima/dopo), costruito dall'entita'.
     * Tutti i delta sono variazioni verificate, mai intenzioni:
     * {@code needDelta} soddisfazione bisogno -1..1 (usare
     * {@link #needDelta(double, double)}), {@code stockDelta} potenziale
     * scorte -1..1 (usare {@link #stockDelta(double, double, double)}),
     * {@code socialDelta} relazione/debito verificato -1..1 (valore per
     * chi riceve, non per chi dona: niente filantropia di spazzatura).
     * Per i drive intrinseci l'integratore puo' mappare la sazieta'
     * guadagnata su {@code needDelta}: e' una riduzione di drive vera.
     */
    public static final class Outcome {
        public double needDelta;
        public double stockDelta;
        public double socialDelta;
        /** Durata reale in tick vissuti; {@code expectedTicks} durata
         *  attesa generosa per quell'opzione (es. p75): a parita' il
         *  costo tempo e' pieno, piu' lento non peggiora oltre il cap. */
        public double durationTicks;
        public double expectedTicks;
        /** Override diretto del costo tempo 0..1; &lt;0 = calcolalo. */
        public double timeCost = -1.0;
        /** Danno subito o inflitto ingiustificato, 0..1. Mai pagato:
         *  il combattimento paga solo l'obiettivo verificato (R1.7). */
        public double harm;
        /** False = nessun effetto verificato nel mondo: i componenti
         *  bisogno/scorte/sociale valgono zero, restano tempo e danno. */
        public boolean verifiedEffect = true;
        public FailureKind failure = FailureKind.NONE;

        public static Outcome verified(double needDelta, double stockDelta,
                                       double socialDelta, double durationTicks,
                                       double expectedTicks, double harm) {
            Outcome o = new Outcome();
            o.needDelta = needDelta;
            o.stockDelta = stockDelta;
            o.socialDelta = socialDelta;
            o.durationTicks = durationTicks;
            o.expectedTicks = expectedTicks;
            o.harm = harm;
            return o;
        }
    }

    /** Scomposizione del reward per debug ("perche' questo numero"). */
    public static final class Breakdown {
        public double need;
        public double stock;
        public double social;
        public double time;
        public double harm;
        public double rawTotal;
        public double total;
        public boolean informativeFloorApplied;
    }

    public static double clampReward(double reward) {
        return BrainCodec.clamp(reward, REWARD_MIN, REWARD_MAX, 0.0);
    }

    /** Bias in punti utility da preferenza appresa, cappato a +-6. */
    public static double clampBiasPoints(double points) {
        return BrainCodec.clamp(points, -MAX_BIAS_POINTS, MAX_BIAS_POINTS, 0.0);
    }

    /**
     * Reward da effetto verificato, clampato [-1,1]:
     * {@code 0.45*dNeed + 0.30*dStock + 0.15*dSocial - 0.25*timeCost
     * - 0.60*harm}. NaN/infiniti valgono zero componente per componente:
     * un dato sporco non crea ne' reward ne' punizione.
     */
    public static Breakdown breakdown(Outcome o) {
        Breakdown b = new Breakdown();
        if (o == null) return b;
        if (o.verifiedEffect) {
            b.need = WEIGHT_NEED * BrainCodec.clamp(o.needDelta, -1, 1, 0);
            b.stock = WEIGHT_STOCK * BrainCodec.clamp(o.stockDelta, -1, 1, 0);
            b.social = WEIGHT_SOCIAL * BrainCodec.clamp(o.socialDelta, -1, 1, 0);
        }
        b.time = -WEIGHT_TIME * timeCost01(o);
        b.harm = -WEIGHT_HARM * BrainCodec.clamp01(o.harm);
        b.rawTotal = b.need + b.stock + b.social + b.time + b.harm;
        double total = b.rawTotal;
        // Fallimento informativo senza danno: quasi nessuna punizione
        // della preferenza (l'informazione va in memoria spaziale).
        // Con danno vero il pavimento non si applica.
        if (o.failure == FailureKind.INFORMATIVE
                && BrainCodec.clamp01(o.harm) <= 0.0
                && total < INFORMATIVE_FAILURE_FLOOR) {
            total = INFORMATIVE_FAILURE_FLOOR;
            b.informativeFloorApplied = true;
        }
        b.total = clampReward(total);
        return b;
    }

    public static double reward(Outcome o) {
        return breakdown(o).total;
    }

    /** Costo tempo 0..1: durata/attesa cappato a 1 (01 §8). */
    public static double timeCost01(Outcome o) {
        if (o == null) return 0.0;
        if (Double.isFinite(o.timeCost) && o.timeCost >= 0.0) {
            return BrainCodec.clamp01(o.timeCost);
        }
        if (!Double.isFinite(o.durationTicks) || !Double.isFinite(o.expectedTicks)
                || o.expectedTicks <= 0.0 || o.durationTicks <= 0.0) {
            return 0.0;
        }
        return BrainCodec.clamp01(o.durationTicks / o.expectedTicks);
    }

    // ---- Potenziali delta-netto (R7): pagare la variazione, non il gesto ----

    /**
     * Delta di soddisfazione di un bisogno, -1..1. Soddisfazioni 0..1
     * gia' cappate dal chiamante: mangiare da sazi da' delta ~0 da solo
     * (saturazione da bisogno pieno), restare affamati addebita.
     */
    public static double needDelta(double satisfactionBefore, double satisfactionAfter) {
        double before = BrainCodec.clamp01(satisfactionBefore);
        double after = BrainCodec.clamp01(satisfactionAfter);
        return BrainCodec.clamp(after - before, -1, 1, 0);
    }

    /**
     * Potenziale scorte Phi(stock,target) in [0,1]: logaritmico
     * (rendimenti decrescenti: il primo tronco in carestia vale molto,
     * il decimo a scorta piena ~0) e saturato al target dello standing
     * order (sopra target Phi resta 1: depositare oltre non paga).
     * Target &lt;=0 = nessun deficit dichiarato: Phi sempre 0, quindi
     * craft/deposito fuori deficit non paga reward (craft spazzatura).
     */
    public static double stockPotential(double stock, double target) {
        if (!Double.isFinite(stock) || !Double.isFinite(target) || target <= 0.0) {
            return 0.0;
        }
        double s = Math.max(0.0, stock);
        if (s >= target) return 1.0;
        return Math.log1p(s) / Math.log1p(target);
    }

    /**
     * Delta potenziale scorte -1..1: positivo solo verso il deficit,
     * negativo quando si scende sotto target (l'inverso addebita,
     * R1.3: ritirare cio' che si era depositato annulla il guadagno).
     * Depositare e ritirare la stessa quantita' somma ~0 per costruzione.
     */
    public static double stockDelta(double stockBefore, double stockAfter, double target) {
        return BrainCodec.clamp(
                stockPotential(stockAfter, target) - stockPotential(stockBefore, target),
                -1, 1, 0);
    }

    /** Frazione di deficit residuo 0..1 (1 = scorta vuota, 0 = a target). */
    public static double deficitFraction(double stock, double target) {
        if (!Double.isFinite(stock) || !Double.isFinite(target) || target <= 0.0) {
            return 0.0;
        }
        return BrainCodec.clamp01(1.0 - Math.max(0.0, stock) / target);
    }

    /**
     * Fattore di rendimento decrescente per unita' gia' accreditate
     * oggi sulla stessa sorgente (R1.2): x1, x0.6, x0.3, x0.1, poi 0.
     * Il lavoro vero e' vario; il loop e' monotono: si tassa la monotonia.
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

    // ---- Tetti giornalieri per chiave ----

    /**
     * Ledger giornaliero per chiave {@code action|context}: applica
     * dimezzamento per ripetizione e budget duro positivo/negativo per
     * giorno vissuto. Chiude il farming anche se un loop sfuggisse alle
     * altre regole. Il giorno e' quello vissuto dall'NPC (niente
     * catch-up: se il giorno non avanza, i tetti non si resettano; un
     * giorno che regredisce, es. reload, non resetta nulla).
     *
     * <p>Un'istanza per NPC. Persistenza: {@link #encode()} /
     * {@link #decode(String)} tolleranti.</p>
     */
    public static final class DailyLedger {
        private static final int MAX_KEYS = 96;

        private static final class Entry {
            int count;
            double positiveSum;
            double negativeSum; // magnitudine
        }

        private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
        private long livedDay = Long.MIN_VALUE;

        public long livedDay() { return livedDay; }
        public int size() { return entries.size(); }

        private void rollover(long day) {
            if (livedDay == Long.MIN_VALUE) {
                livedDay = day;
            } else if (day > livedDay) {
                entries.clear();
                livedDay = day;
            }
            // day < livedDay: regressione (reload/orologio): nessun reset,
            // altrimenti ricaricare azzererebbe i tetti anti-farm.
        }

        /** Fattore di ripetizione per la prossima applicazione sulla chiave. */
        public double peekFactor(String key, long day) {
            rollover(day);
            Entry e = entries.get(cleanKey(key));
            return factorFor(e == null ? 0 : e.count);
        }

        private static double factorFor(int countBefore) {
            if (countBefore < FREE_OUTCOMES_PER_DAY) return 1.0;
            return Math.pow(0.5, countBefore - FREE_OUTCOMES_PER_DAY + 1);
        }

        /**
         * Applica tetti al reward grezzo e registra l'esito. Ritorna il
         * reward da passare a recordOutcome: stesso segno (o zero), mai
         * amplificato. Positivo e negativo hanno budget separati cosi'
         * un ciclo azione/inverso resta a somma &lt;=0 anche a budget
         * esauriti (0/0), e un giorno storto non fossilizza avversione.
         */
        public double apply(String key, double rawReward, long day) {
            rollover(day);
            double raw = clampReward(rawReward);
            if (raw == 0.0) return 0.0;
            String k = cleanKey(key);
            Entry e = entries.get(k);
            if (e == null) {
                if (entries.size() >= MAX_KEYS) evictWeakest();
                e = new Entry();
                entries.put(k, e);
            }
            double adjusted = raw * factorFor(e.count);
            e.count++;
            if (adjusted > 0.0) {
                adjusted = Math.min(adjusted,
                        Math.max(0.0, DAILY_POSITIVE_BUDGET - e.positiveSum));
                e.positiveSum += adjusted;
            } else {
                adjusted = -Math.min(-adjusted,
                        Math.max(0.0, DAILY_NEGATIVE_BUDGET - e.negativeSum));
                e.negativeSum += -adjusted;
            }
            return clampReward(adjusted);
        }

        /** Reward positivo gia' concesso oggi sulla chiave (debug). */
        public double positiveToday(String key, long day) {
            rollover(day);
            Entry e = entries.get(cleanKey(key));
            return e == null ? 0.0 : e.positiveSum;
        }

        private void evictWeakest() {
            String weakest = null;
            double weakestScore = Double.MAX_VALUE;
            for (Map.Entry<String, Entry> en : entries.entrySet()) {
                double score = en.getValue().count
                        + en.getValue().positiveSum + en.getValue().negativeSum;
                if (score < weakestScore) {
                    weakestScore = score;
                    weakest = en.getKey();
                }
            }
            if (weakest != null) entries.remove(weakest);
        }

        private static String cleanKey(String key) {
            String k = BrainCodec.sanitize(key, 97)
                    .replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
            return k.isEmpty() ? "?" : k;
        }

        /** Formato: prima riga giorno, poi {@code chiave\tcount\tpos\tneg}. */
        public String encode() {
            StringBuilder sb = new StringBuilder();
            sb.append(livedDay == Long.MIN_VALUE ? -1L : livedDay);
            for (Map.Entry<String, Entry> en : entries.entrySet()) {
                Entry e = en.getValue();
                sb.append('\n').append(en.getKey()).append('\t').append(e.count)
                        .append('\t').append(e.positiveSum)
                        .append('\t').append(e.negativeSum);
            }
            return sb.toString();
        }

        /** Decodifica tollerante: righe sporche saltate, valori clampati. */
        public static DailyLedger decode(String encoded) {
            DailyLedger ledger = new DailyLedger();
            if (encoded == null || encoded.isBlank()) return ledger;
            String[] lines = encoded.split("\n");
            try {
                long day = Long.parseLong(lines[0].trim());
                if (day >= 0) ledger.livedDay = day;
            } catch (NumberFormatException ignored) {
                return ledger;
            }
            for (int i = 1; i < lines.length && ledger.entries.size() < MAX_KEYS; i++) {
                String[] parts = lines[i].split("\t", -1);
                if (parts.length != 4) continue;
                try {
                    Entry e = new Entry();
                    e.count = Math.max(0, Math.min(100000, Integer.parseInt(parts[1].trim())));
                    e.positiveSum = BrainCodec.clamp(
                            Double.parseDouble(parts[2].trim()), 0, DAILY_POSITIVE_BUDGET, 0);
                    e.negativeSum = BrainCodec.clamp(
                            Double.parseDouble(parts[3].trim()), 0, DAILY_NEGATIVE_BUDGET, 0);
                    ledger.entries.put(cleanKey(parts[0]), e);
                } catch (NumberFormatException ignored) {
                    // riga sporca: si salta, mai crash da NBT editato
                }
            }
            return ledger;
        }
    }

    // ---- Inverso addebitato su target (rompi-piazza, chest shuffle) ----

    /**
     * Guardia azione/inverso sullo stesso target: ricorda quanto e'
     * stato accreditato di recente per un target (posizione blocco,
     * item+cassa, ricetta) e addebita l'inverso fino a concorrenza.
     * Rompere un blocco appena piazzato, ritirare un deposito appena
     * fatto, smontare un craft appena pagato: l'addebito annulla il
     * guadagno (R1.3). Fuori finestra l'effetto e' considerato reale
     * (il blocco ha servito, il deposito e' stato usato) e non si
     * addebita piu': demolire una vecchia costruzione non e' farming.
     *
     * <p>Unita' libere (reward o tick di credito): un'istanza per tipo
     * di unita'. Un'istanza per NPC.</p>
     */
    public static final class InverseGuard {
        public static final long DEFAULT_WINDOW_TICKS = 24000L; // 1 giorno vissuto
        private static final int MAX_TARGETS = 128;

        private static final class Entry {
            double credited;
            long tick;
        }

        private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
        private final long windowTicks;
        private final double maxStoredPerTarget;

        public InverseGuard() {
            this(DEFAULT_WINDOW_TICKS, 4.0);
        }

        public InverseGuard(long windowTicks, double maxStoredPerTarget) {
            this.windowTicks = Math.max(0L, windowTicks);
            this.maxStoredPerTarget = Double.isFinite(maxStoredPerTarget)
                    && maxStoredPerTarget > 0 ? maxStoredPerTarget : 4.0;
        }

        public int size() { return entries.size(); }

        /** Registra un credito concesso sul target (solo positivo). */
        public void credit(String target, double amount, long tick) {
            if (!Double.isFinite(amount) || amount <= 0.0) return;
            String k = cleanTarget(target);
            Entry e = entries.get(k);
            if (e == null) {
                if (entries.size() >= MAX_TARGETS) evictOldest();
                e = new Entry();
                entries.put(k, e);
            }
            if (expired(e, tick)) e.credited = 0.0;
            e.credited = Math.min(maxStoredPerTarget, e.credited + amount);
            e.tick = tick;
        }

        /**
         * Addebita l'inverso: ritorna la magnitudine da sottrarre
         * (&gt;=0), al massimo quanto accreditato di recente sul target.
         * Zero se niente da annullare o finestra scaduta.
         */
        public double chargeInverse(String target, double amount, long tick) {
            if (!Double.isFinite(amount) || amount <= 0.0) return 0.0;
            String k = cleanTarget(target);
            Entry e = entries.get(k);
            if (e == null) return 0.0;
            if (expired(e, tick)) {
                entries.remove(k);
                return 0.0;
            }
            double debit = Math.min(amount, e.credited);
            e.credited -= debit;
            if (e.credited <= 0.0) entries.remove(k);
            return debit;
        }

        /** Credito recente ancora annullabile sul target (debug). */
        public double peek(String target, long tick) {
            Entry e = entries.get(cleanTarget(target));
            if (e == null || expired(e, tick)) return 0.0;
            return e.credited;
        }

        private boolean expired(Entry e, long tick) {
            // tick che regredisce (reload): eta' zero, mai scadenza gratis
            return tick >= e.tick && tick - e.tick > windowTicks;
        }

        private void evictOldest() {
            String oldest = null;
            long oldestTick = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> en : entries.entrySet()) {
                if (en.getValue().tick < oldestTick) {
                    oldestTick = en.getValue().tick;
                    oldest = en.getKey();
                }
            }
            if (oldest != null) entries.remove(oldest);
        }

        private static String cleanTarget(String target) {
            String k = BrainCodec.sanitize(target, 97)
                    .replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
            return k.isEmpty() ? "?" : k;
        }

        /** Formato: righe {@code target\tcredited\ttick}. */
        public String encode() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Entry> en : entries.entrySet()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(en.getKey()).append('\t').append(en.getValue().credited)
                        .append('\t').append(en.getValue().tick);
            }
            return sb.toString();
        }

        public static InverseGuard decode(String encoded, long windowTicks,
                                          double maxStoredPerTarget) {
            InverseGuard guard = new InverseGuard(windowTicks, maxStoredPerTarget);
            if (encoded == null || encoded.isBlank()) return guard;
            for (String line : encoded.split("\n")) {
                if (guard.entries.size() >= MAX_TARGETS) break;
                String[] parts = line.split("\t", -1);
                if (parts.length != 3) continue;
                try {
                    double credited = Double.parseDouble(parts[1].trim());
                    long tick = Long.parseLong(parts[2].trim());
                    if (!Double.isFinite(credited) || credited <= 0.0) continue;
                    Entry e = new Entry();
                    e.credited = Math.min(guard.maxStoredPerTarget, credited);
                    e.tick = tick;
                    guard.entries.put(cleanTarget(parts[0]), e);
                } catch (NumberFormatException ignored) {
                    // riga sporca: si salta
                }
            }
            return guard;
        }
    }

    // ---- Esplorazione sicura: UCB mascherato ----

    /**
     * Contesto di sicurezza per esplorazione/drive, costruito
     * dall'entita' a ogni decisione. Default = tranquillo e sicuro:
     * l'integratore alza i flag di pericolo, mai il contrario.
     */
    public static final class ExploreContext {
        public boolean emergency;
        public boolean criticalNeed;
        public boolean night;
        /** Al riparo (casa/campo illuminato): la notte non maschera. */
        public boolean sheltered;
        /** Rischio stimato dell'azione 0..1; sopra 0,25 bonus zero. */
        public double risk;
        /** Azione irreversibile/costosa (costruire, beni rari, attaccare). */
        public boolean irreversible;
        /** Stessa fascia di priorita' delle alternative: l'esplorazione
         *  non scavalca mai una fascia superiore. */
        public boolean sameBand = true;
    }

    /** Motivo per cui l'esplorazione e' mascherata, "" se libera (debug). */
    public static String explorationMaskReason(ExploreContext ctx) {
        if (ctx == null) return "";
        if (ctx.emergency) return "emergenza";
        if (ctx.criticalNeed) return "bisogno-critico";
        if (!ctx.sameBand) return "fascia-diversa";
        if (ctx.irreversible) return "irreversibile";
        if (ctx.night && !ctx.sheltered) return "notte-fuori-riparo";
        if (Double.isFinite(ctx.risk) && ctx.risk > UCB_MAX_RISK) return "rischio";
        return "";
    }

    /**
     * Bonus di incertezza UCB in punti utility:
     * {@code curiosity * min(3.5, 1.2*sqrt(ln(2+N)/(1+n)))} con cap
     * assoluto 3,5 anche per curiosita' 1,5 (bambini). Zero esatto se
     * mascherato (emergenza/bisogno critico/notte fuori riparo/rischio
     * &gt;0,25/irreversibile/fascia diversa). Deterministico: niente
     * epsilon-greedy, spiegabile in debug ("bonus +2.1, mai provata").
     *
     * @param curiosity        tratto/eta' 0..1,5 (prudenti 0,4-0,7,
     *                         adulti curiosi 1,0-1,2, bambini 1,5)
     * @param totalTrialsContext prove efficaci tra le azioni concorrenti
     * @param trialsThisAction   prove efficaci di questa azione/contesto
     */
    public static double explorationBonus(double curiosity, double totalTrialsContext,
                                          double trialsThisAction, ExploreContext ctx) {
        if (!explorationMaskReason(ctx).isEmpty()) return 0.0;
        double c = BrainCodec.clamp(curiosity, 0.0, MAX_CURIOSITY, 0.0);
        if (c <= 0.0) return 0.0;
        double n = Double.isFinite(totalTrialsContext)
                ? Math.max(0.0, totalTrialsContext) : 0.0;
        double t = Double.isFinite(trialsThisAction)
                ? Math.max(0.0, trialsThisAction) : 0.0;
        double bonus = c * UCB_COEFFICIENT * Math.sqrt(Math.log(2.0 + n) / (1.0 + t));
        return Math.min(UCB_CAP_POINTS, bonus);
    }

    // ---- Drive intrinseci con sazieta' (R6) ----

    public enum Drive {
        SOCIAL(12000L),
        PLAY(12000L),
        EXPLORATION(24000L),
        MASTERY(48000L);

        /** Emivita della sazieta' in tick vissuti. */
        public final long satietyHalfLifeTicks;

        Drive(long satietyHalfLifeTicks) {
            this.satietyHalfLifeTicks = satietyHalfLifeTicks;
        }
    }

    /** Sazieta' dopo tempo vissuto: decadimento esponenziale, niente catch-up. */
    public static double satietyAfter(double satiety, double elapsedTicks, Drive drive) {
        double s = BrainCodec.clamp01(satiety);
        if (drive == null || !Double.isFinite(elapsedTicks) || elapsedTicks <= 0.0) {
            return s;
        }
        // Elapsed cappato a un giorno per chiamata, come la vitalita':
        // chunk scaricato = pausa, il gap al reload non svuota i drive.
        double elapsed = Math.min(elapsedTicks, 24000.0);
        return s * Math.pow(0.5, elapsed / drive.satietyHalfLifeTicks);
    }

    /**
     * Punti utility di un drive in fascia bassa: fame del drive
     * (1-sazieta') con rendimento decrescente, cappati a 6. Sazio = 0:
     * torna al lavoro senza punizione. Mascherato in emergenza/bisogno
     * critico per tutti i drive; esplorazione e gioco anche di notte
     * fuori riparo e a rischio alto (la socialita' al falo' di notte
     * resta lecita). La fascia la decide l'integratore: questi punti
     * non devono mai scavalcare bisogni critici o commitment.
     */
    public static double drivePoints(Drive drive, double satiety, double maxPoints,
                                     ExploreContext ctx) {
        if (drive == null) return 0.0;
        if (ctx != null) {
            if (ctx.emergency || ctx.criticalNeed) return 0.0;
            if (drive == Drive.EXPLORATION || drive == Drive.PLAY) {
                if (ctx.night && !ctx.sheltered) return 0.0;
                if (Double.isFinite(ctx.risk) && ctx.risk > UCB_MAX_RISK) return 0.0;
            }
        }
        double hunger = 1.0 - BrainCodec.clamp01(satiety);
        double cap = BrainCodec.clamp(maxPoints, 0.0, MAX_BIAS_POINTS, 0.0);
        return cap * Math.pow(hunger, 1.5);
    }

    /**
     * Credito di curiosita' esauribile (R6.1/R6.2): paga solo fatti
     * nuovi verificati (nuovo POI utile, pericolo scoperto, risorsa
     * trovata), con rendimenti decrescenti. Zero fatti = zero: cascate,
     * fuoco, spawner e coordinate nuove senza contenuto non pagano
     * (anti noisy-TV). Ritorna sazieta' da aggiungere al drive
     * EXPLORATION via {@link DriveState#satisfy(Drive, double)}.
     */
    public static double explorationCredit(int newFactsVerified) {
        if (newFactsVerified <= 0) return 0.0;
        return Math.min(1.0, 0.45 * Math.log1p(newFactsVerified) / Math.log(2.0));
    }

    /**
     * Stato sazieta' dei drive di un NPC. {@code satisfy} ha rendimenti
     * decrescenti (sazio guadagna poco), {@code decay} consuma solo
     * tempo vissuto cappato. Persistenza encode/decode tolleranti.
     */
    public static final class DriveState {
        private final double[] satiety = new double[Drive.values().length];

        /** Sazieta' iniziale moderata: ne' affamato ne' sazio di vita. */
        public DriveState() {
            this(0.3);
        }

        public DriveState(double initialSatiety) {
            double s = BrainCodec.clamp01(initialSatiety);
            for (int i = 0; i < satiety.length; i++) satiety[i] = s;
        }

        public double satiety(Drive drive) {
            return drive == null ? 1.0 : satiety[drive.ordinal()];
        }

        public double hunger(Drive drive) {
            return 1.0 - satiety(drive);
        }

        /**
         * Soddisfa un drive di {@code amount} 0..1 con rendimenti
         * decrescenti; ritorna il delta reale di sazieta' (da mappare
         * su needDelta se si registra la preferenza dell'azione).
         */
        public double satisfy(Drive drive, double amount) {
            if (drive == null) return 0.0;
            double a = BrainCodec.clamp01(amount);
            int i = drive.ordinal();
            double delta = a * (1.0 - satiety[i]);
            satiety[i] = BrainCodec.clamp01(satiety[i] + delta);
            return delta;
        }

        /** Decadimento su tempo vissuto (cappato a un giorno/chiamata). */
        public void decay(double elapsedTicks) {
            for (Drive d : Drive.values()) {
                satiety[d.ordinal()] = satietyAfter(satiety[d.ordinal()], elapsedTicks, d);
            }
        }

        public double points(Drive drive, double maxPoints, ExploreContext ctx) {
            return drivePoints(drive, satiety(drive), maxPoints, ctx);
        }

        /** Formato: sazieta' separate da virgola, ordine enum stabile. */
        public String encode() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < satiety.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(satiety[i]);
            }
            return sb.toString();
        }

        public static DriveState decode(String encoded) {
            DriveState state = new DriveState();
            if (encoded == null || encoded.isBlank()) return state;
            String[] parts = encoded.split(",", -1);
            for (int i = 0; i < Math.min(parts.length, state.satiety.length); i++) {
                try {
                    state.satiety[i] = BrainCodec.clamp01(
                            Double.parseDouble(parts[i].trim()));
                } catch (NumberFormatException ignored) {
                    // valore sporco: resta il default
                }
            }
            return state;
        }
    }

    // ---- Invariante punizioni: mai cibo/letto/sicurezza/corpo ----

    /**
     * True se la chiave nomina un bene protetto che nessuna sanzione o
     * punizione puo' sottrarre: cibo, letto/sonno, sicurezza/protezione,
     * corpo/cura. Controllo conservativo per sottostringa (it/en):
     * nel dubbio protegge. L'integratore sociale deve rifiutare
     * qualunque sanzione il cui target risulti protetto.
     */
    public static boolean isProtectedSanctionTarget(String resourceKey) {
        if (resourceKey == null) return true;
        String k = resourceKey.toLowerCase(java.util.Locale.ROOT);
        return k.contains("food") || k.contains("cibo") || k.contains("mangia")
                || k.contains("meal") || k.contains("fame")
                || k.contains("bed") || k.contains("letto") || k.contains("dorm")
                || k.contains("sleep") || k.contains("sonno")
                || k.contains("safety") || k.contains("sicurezza")
                || k.contains("protez") || k.contains("shelter") || k.contains("riparo")
                || k.contains("body") || k.contains("corpo") || k.contains("salute")
                || k.contains("health") || k.contains("heal") || k.contains("cura");
    }

    /**
     * Bias negativo da punizione in punti utility: piccolo e cappato
     * (max -2), esattamente zero su target protetti. La gerarchia resta
     * masking &gt; rimozione guadagno &gt; saturazione &gt; bias piccolo,
     * sempre con un'alternativa rinforzata pronta (mai estinzione nuda).
     */
    public static double punishmentBiasPoints(double severity01, boolean protectedTarget) {
        if (protectedTarget) return 0.0;
        return -MAX_PUNISHMENT_BIAS_POINTS * BrainCodec.clamp01(severity01);
    }
}
