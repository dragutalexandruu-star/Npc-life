package it.alex.npclife.objective;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Impegno unico anti-thrashing (fondazione, STRUTTURA_INTELLIGENZA §4-5):
 * UNA intenzione attiva alla volta, scelta per FASCIA rigida di
 * priorita' (scala 1-10 di PRIORITA_NPC.md); l'utility ordina SOLO
 * dentro la stessa fascia e solo al confine di scelta. Un'attivita'
 * in corso si interrompe solo per fascia strettamente superiore,
 * completamento o fallimento tipizzato: mai per utility piu' alta
 * a parita'/sotto fascia (niente avanti/indietro).
 *
 * <p>Gli interrotti riprendibili restano sospesi con checkpoint
 * (max {@value #MAX_SUSPENDED}) e riprendono da soli quando chi li
 * ha interrotti finisce (notte -&gt; progetto la mattina). I
 * fallimenti danno cooldown esponenziale per id: mai ri-scelta
 * immediata identica. Il watchdog di progresso ha una scala di
 * recovery finita con deadline per gradino e termina in abbandono
 * con cooldown: terminazione garantita, non arrivo impossibile.</p>
 *
 * <p><b>Niente catch-up.</b> Orologio di tick VISSUTI interno:
 * avanza solo con {@link #advanceLived(long)}, delta clampato a
 * {@value #MAX_ADVANCE_PER_CALL} per chiamata. Chunk scaricato o
 * reload non fanno maturare cooldown, timeout o stall: il chiamante
 * avanza di 1 a ogni tick server dell'NPC (o con l'elapsed cappato
 * al think), mai col tempo assoluto del mondo.</p>
 *
 * <p>Logica pura, zero import Minecraft. Non sostituisce
 * {@code DecisionEngine} (utility/personality) ne' la cascata
 * esecutrice: e' l'arbitro di fascia/impegno che entrambi devono
 * rispettare. Il combattimento con motivo resta fascia
 * {@link Band#DANGER}: questo arbitro non lo vieta ne' lo crea,
 * richiede solo che chi lo propone lo dichiari in quella fascia.</p>
 */
public final class Commitment {

    /** Tetto di avanzamento per chiamata: anti catch-up strutturale. */
    public static final long MAX_ADVANCE_PER_CALL = 400L;
    public static final int MAX_SUSPENDED = 4;
    public static final int MAX_TRACKED = 16;
    /** Finestra senza progresso prima del primo gradino di recovery. */
    public static final long STALL_WINDOW_TICKS = 80L;
    /** Avvicinamento netto minimo (blocchi) che conta come progresso. */
    public static final double MIN_GOAL_PROGRESS = 0.6;
    /** Fallimenti retryable prima del cooldown lungo. */
    public static final int MAX_FAILURES = 3;

    /** Fasce rigide, stessa scala di PriorityScale/PRIORITA_NPC.md. */
    public enum Band {
        DANGER(1), HAZARD(2), CRITICAL_NEED(3), NIGHT(4), FAMILY(5),
        PROJECT(6), ROLE_WORK(7), SUPPLY(8), SOCIAL(9), IDLE(10);

        private final int rank;
        Band(int rank) { this.rank = rank; }
        public int rank() { return rank; }
        /** true solo se strettamente piu' urgente di {@code other}. */
        public boolean interrupts(Band other) {
            return other == null || rank < other.rank;
        }
        public static Band ofRank(int rank) {
            for (Band b : values()) if (b.rank == rank) return b;
            return rank < 1 ? DANGER : IDLE;
        }
    }

    /** Esito tipizzato di un toil/job: mai booleani muti. */
    public enum Outcome {
        SUCCESS, FAILED_RETRYABLE, FAILED_INVALID, INTERRUPTED;
        public boolean isFailure() {
            return this == FAILED_RETRYABLE || this == FAILED_INVALID;
        }
    }

    /** Scala di recovery finita del watchdog (un gradino per stall). */
    public enum Recovery {
        NONE, RECENTER, REPATH_TABOO, RETURN_PORTAL, CHANGE_STAND,
        ABANDON_COOLDOWN
    }

    public enum Transition {
        START, CONTINUE, INTERRUPT, RESUME, COMPLETED, FAILED,
        SUSPENDED, REJECTED_BAND, REJECTED_COOLDOWN, NO_ACTIVE
    }

    /**
     * Candidata dichiarata dal chiamante. {@code timeoutTicks} 0 =
     * nessun tetto di sessione; {@code baseCooldownTicks} e' la base
     * del backoff dopo fallimento (raddoppia, cappato).
     */
    public record Candidate(String id, Band band, double utility,
                            boolean resumable, long timeoutTicks,
                            long baseCooldownTicks) {
        public Candidate {
            id = sanitize(id);
            band = band == null ? Band.IDLE : band;
            utility = Double.isFinite(utility)
                    ? Math.max(-1000.0, Math.min(1000.0, utility)) : 0.0;
            timeoutTicks = Math.max(0L, Math.min(240_000L, timeoutTicks));
            baseCooldownTicks = Math.max(0L, Math.min(240_000L, baseCooldownTicks));
        }
        public static Candidate of(String id, Band band, double utility) {
            return new Candidate(id, band, utility, true, 0L, 600L);
        }
    }

    /** Vista immutabile dell'impegno attivo/sospeso (debug, dialoghi). */
    public record Active(String id, Band band, double progress,
                         String checkpoint, int failures, int recoveryStep,
                         long startedLivedTick, long lastProgressLivedTick) {}

    /** Esito di offer/finish: cosa deve eseguire il chiamante adesso. */
    public record Decision(Transition transition, String activeId,
                           String suspendedId, String reason) {}

    private static final class Slot {
        Candidate candidate;
        double progress;
        String checkpoint = "";
        int failures;
        int recoveryStep;
        long startedLivedTick;
        long lastProgressLivedTick;
        Slot(Candidate c, long now, int failures) {
            candidate = c;
            startedLivedTick = now;
            lastProgressLivedTick = now;
            this.failures = failures;
        }
        Active view() {
            return new Active(candidate.id(), candidate.band(), progress,
                    checkpoint, failures, recoveryStep,
                    startedLivedTick, lastProgressLivedTick);
        }
    }

    private long livedTick;
    private Slot active;
    private final List<Slot> suspended = new ArrayList<>();
    private final Map<String, Long> cooldownUntil = new LinkedHashMap<>();
    private final Map<String, Integer> failuresById = new LinkedHashMap<>();

    public long livedTick() { return livedTick; }
    public Active active() { return active == null ? null : active.view(); }
    public int suspendedCount() { return suspended.size(); }
    public Active topSuspended() {
        Slot s = bestSuspended(false);
        return s == null ? null : s.view();
    }
    public int failures(String id) {
        return failuresById.getOrDefault(sanitize(id), 0);
    }
    public long cooldownRemaining(String id) {
        Long until = cooldownUntil.get(sanitize(id));
        return until == null ? 0L : Math.max(0L, until - livedTick);
    }
    public boolean isCoolingDown(String id) { return cooldownRemaining(id) > 0; }

    /**
     * Avanza l'orologio vissuto. Chiamare 1 volta per tick server
     * dell'NPC con delta 1, oppure al think con l'elapsed cappato:
     * MAI in entrambi i posti (doppio conteggio). Ritorna l'applicato.
     */
    public long advanceLived(long deltaTicks) {
        long applied = Math.max(0L, Math.min(MAX_ADVANCE_PER_CALL, deltaTicks));
        livedTick += applied;
        cooldownUntil.entrySet().removeIf(e -> e.getValue() <= livedTick);
        return applied;
    }

    /**
     * Scelta pura tra candidate: fascia piu' urgente vince SEMPRE,
     * utility solo dentro la fascia, pareggio deterministico per id.
     * Non guarda cooldown/impegno: per quello c'e' {@link #offerAll}.
     */
    public static Candidate chooseBest(List<Candidate> candidates) {
        Candidate best = null;
        if (candidates != null) {
            for (Candidate c : candidates) {
                if (c == null || c.id().isEmpty()) continue;
                if (best == null
                        || c.band().rank() < best.band().rank()
                        || (c.band() == best.band()
                            && (c.utility() > best.utility()
                                || (c.utility() == best.utility()
                                    && c.id().compareTo(best.id()) < 0)))) {
                    best = c;
                }
            }
        }
        return best;
    }

    /**
     * Offre una lista: scarta le candidate in cooldown (fasce 1-2
     * esenti: pericolo/fuoco non aspettano un backoff), sceglie per
     * fascia+utility e la sottopone all'impegno corrente.
     */
    public Decision offerAll(List<Candidate> candidates) {
        List<Candidate> eligible = new ArrayList<>();
        boolean anyCooling = false;
        if (candidates != null) {
            for (Candidate c : candidates) {
                if (c == null || c.id().isEmpty()) continue;
                if (active != null && c.id().equals(active.candidate.id())) {
                    eligible.add(c);
                } else if (c.band().rank() > Band.HAZARD.rank()
                        && isCoolingDown(c.id())) {
                    anyCooling = true;
                } else {
                    eligible.add(c);
                }
            }
        }
        Candidate best = chooseBest(eligible);
        if (best == null) {
            return decision(anyCooling ? Transition.REJECTED_COOLDOWN
                    : Transition.NO_ACTIVE, anyCooling ? "cooldown" : "nessuna candidata");
        }
        return offer(best);
    }

    /**
     * Sottopone una candidata all'impegno: da libero parte; stessa id
     * continua; fascia superiore interrompe (il vecchio riprendibile
     * viene sospeso con checkpoint); pari/sotto fascia rifiutata
     * qualunque sia l'utility.
     */
    public Decision offer(Candidate c) {
        if (c == null || c.id().isEmpty()) {
            return decision(Transition.NO_ACTIVE, "candidata vuota");
        }
        if (active != null && c.id().equals(active.candidate.id())) {
            return decision(Transition.CONTINUE, "gia' in corso");
        }
        if (c.band().rank() > Band.HAZARD.rank() && isCoolingDown(c.id())) {
            return decision(Transition.REJECTED_COOLDOWN, "cooldown dopo fallimento");
        }
        if (active == null) {
            Slot resumed = takeSuspended(c.id());
            active = resumed != null ? resumed
                    : new Slot(c, livedTick, failures(c.id()));
            restartSession(active, c);
            return decision(resumed != null ? Transition.RESUME
                    : Transition.START, resumed != null ? "ripresa da checkpoint" : "nuovo impegno");
        }
        if (!c.band().interrupts(active.candidate.band())) {
            return decision(Transition.REJECTED_BAND,
                    "fascia pari/inferiore: l'impegno tiene");
        }
        Slot old = active;
        active = null;
        if (old.candidate.resumable()) pushSuspended(old);
        Slot resumed = takeSuspended(c.id());
        active = resumed != null ? resumed
                : new Slot(c, livedTick, failures(c.id()));
        restartSession(active, c);
        return decision(Transition.INTERRUPT,
                "fascia superiore interrompe, checkpoint salvato");
    }

    /**
     * Progresso vero (0..1 monotono) + checkpoint: azzera watchdog e
     * scala di recovery. Solo per l'impegno attivo.
     */
    public boolean progress(String id, double progress, String checkpoint) {
        if (active == null || !active.candidate.id().equals(sanitize(id))) return false;
        if (Double.isFinite(progress)) {
            active.progress = Math.max(active.progress,
                    Math.max(0.0, Math.min(1.0, progress)));
        }
        if (checkpoint != null && !checkpoint.isBlank()) {
            active.checkpoint = sanitize(checkpoint);
        }
        active.lastProgressLivedTick = livedTick;
        active.recoveryStep = 0;
        return true;
    }

    /**
     * Heartbeat di movimento: conta SOLO l'avvicinamento netto alla
     * meta. Lo spostamento laterale/circolare non e' progresso
     * (bug OR del watchdog attuale): una deviazione legittima deve
     * dichiarare una meta intermedia e chiamare {@link #progress}.
     */
    public boolean heartbeat(String id, double goalProgressBlocks) {
        if (active == null || !active.candidate.id().equals(sanitize(id))) return false;
        if (!Double.isFinite(goalProgressBlocks)
                || goalProgressBlocks < MIN_GOAL_PROGRESS) return false;
        active.lastProgressLivedTick = livedTick;
        active.recoveryStep = 0;
        return true;
    }

    /**
     * Watchdog: da chiamare a ogni think/tick vissuto. Ogni finestra
     * senza progresso sale un gradino di recovery (deadline per
     * gradino); l'ultimo abbandona con cooldown e riprende il
     * sospeso migliore. Timeout di sessione = abbandono diretto.
     */
    public Recovery watchdog() {
        if (active == null) return Recovery.NONE;
        long timeout = active.candidate.timeoutTicks();
        if (timeout > 0 && livedTick - active.startedLivedTick > timeout) {
            finish(active.candidate.id(), Outcome.FAILED_RETRYABLE);
            return Recovery.ABANDON_COOLDOWN;
        }
        if (livedTick - active.lastProgressLivedTick < STALL_WINDOW_TICKS) {
            return Recovery.NONE;
        }
        active.recoveryStep++;
        active.lastProgressLivedTick = livedTick;
        return switch (active.recoveryStep) {
            case 1 -> Recovery.RECENTER;
            case 2 -> Recovery.REPATH_TABOO;
            case 3 -> Recovery.RETURN_PORTAL;
            case 4 -> Recovery.CHANGE_STAND;
            default -> {
                finish(active.candidate.id(), Outcome.FAILED_RETRYABLE);
                yield Recovery.ABANDON_COOLDOWN;
            }
        };
    }

    /**
     * Chiude l'impegno attivo con esito tipizzato e, se possibile,
     * riprende subito il sospeso migliore non in cooldown.
     * SUCCESS azzera fallimenti/cooldown; FAILED_INVALID cooldown
     * lungo (target non valido: non riprovare uguale); FAILED_RETRYABLE
     * backoff esponenziale e sospensione se riprendibile con
     * progresso/checkpoint; INTERRUPTED sospende senza colpa.
     */
    public Decision finish(String id, Outcome outcome) {
        if (active == null || outcome == null
                || !active.candidate.id().equals(sanitize(id))) {
            return decision(Transition.NO_ACTIVE, "nessun impegno con questo id");
        }
        Slot done = active;
        active = null;
        String doneId = done.candidate.id();
        Transition transition;
        String reason;
        switch (outcome) {
            case SUCCESS -> {
                failuresById.remove(doneId);
                cooldownUntil.remove(doneId);
                suspended.removeIf(s -> s.candidate.id().equals(doneId));
                transition = Transition.COMPLETED;
                reason = "completato";
            }
            case INTERRUPTED -> {
                if (done.candidate.resumable()) pushSuspended(done);
                transition = Transition.SUSPENDED;
                reason = "interrotto, checkpoint salvato";
                return decision(transition, reason);
            }
            case FAILED_INVALID, FAILED_RETRYABLE -> {
                int failures = failures(doneId) + 1;
                putCapped(failuresById, doneId, failures);
                long base = Math.max(100L, done.candidate.baseCooldownTicks());
                long cooldown = outcome == Outcome.FAILED_INVALID
                        ? Math.min(240_000L, Math.max(6_000L, base * 4L))
                        : Math.min(240_000L,
                                base << Math.min(4, failures - 1));
                if (failures >= MAX_FAILURES) {
                    cooldown = Math.min(240_000L, Math.max(cooldown, base * 8L));
                }
                putCapped(cooldownUntil, doneId, livedTick + cooldown);
                done.failures = failures;
                if (outcome == Outcome.FAILED_RETRYABLE
                        && done.candidate.resumable()
                        && (done.progress > 0.02 || !done.checkpoint.isEmpty())) {
                    pushSuspended(done);
                }
                transition = Transition.FAILED;
                reason = outcome == Outcome.FAILED_INVALID
                        ? "target invalido, cooldown lungo"
                        : "fallito, backoff e riprova altro";
            }
            default -> throw new IllegalStateException("outcome " + outcome);
        }
        resumeBestSuspended();
        return decision(transition, reason);
    }

    /** Riprende il sospeso migliore se libero e fuori cooldown. */
    public Decision resumeSuspended() {
        if (active != null) return decision(Transition.CONTINUE, "impegno attivo");
        return resumeBestSuspended()
                ? decision(Transition.RESUME, "ripresa da checkpoint")
                : decision(Transition.NO_ACTIVE, "niente da riprendere");
    }

    // ---------- interni ----------

    private void restartSession(Slot slot, Candidate c) {
        slot.candidate = c;
        slot.startedLivedTick = livedTick;
        slot.lastProgressLivedTick = livedTick;
        slot.recoveryStep = 0;
        slot.failures = failures(c.id());
    }

    private boolean resumeBestSuspended() {
        if (active != null) return false;
        Slot best = bestSuspended(true);
        if (best == null) return false;
        suspended.remove(best);
        active = best;
        restartSession(active, best.candidate);
        return true;
    }

    private Slot bestSuspended(boolean skipCooling) {
        Slot best = null;
        for (Slot s : suspended) {
            if (skipCooling && s.candidate.band().rank() > Band.HAZARD.rank()
                    && isCoolingDown(s.candidate.id())) continue;
            if (best == null
                    || s.candidate.band().rank() < best.candidate.band().rank()
                    || (s.candidate.band() == best.candidate.band()
                        && s.progress > best.progress)) {
                best = s;
            }
        }
        return best;
    }

    private Slot takeSuspended(String id) {
        for (Slot s : suspended) {
            if (s.candidate.id().equals(id)) {
                suspended.remove(s);
                return s;
            }
        }
        return null;
    }

    private void pushSuspended(Slot slot) {
        suspended.removeIf(s -> s.candidate.id().equals(slot.candidate.id()));
        while (suspended.size() >= MAX_SUSPENDED) {
            int weakest = 0;
            for (int i = 1; i < suspended.size(); i++) {
                Slot a = suspended.get(i), b = suspended.get(weakest);
                if (a.candidate.band().rank() > b.candidate.band().rank()
                        || (a.candidate.band() == b.candidate.band()
                            && a.progress < b.progress)) weakest = i;
            }
            suspended.remove(weakest);
        }
        suspended.add(slot);
    }

    private Decision decision(Transition t, String reason) {
        Slot top = bestSuspended(false);
        return new Decision(t,
                active == null ? "" : active.candidate.id(),
                top == null ? "" : top.candidate.id(), reason);
    }

    private static <V> void putCapped(Map<String, V> map, String key, V value) {
        map.remove(key);
        while (map.size() >= MAX_TRACKED) {
            map.remove(map.keySet().iterator().next());
        }
        map.put(key, value);
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > 96 ? t.substring(0, 96) : t;
    }

    // ---------- serializzazione primitiva (adapter NBT) ----------

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("version", 1);
        map.put("livedTick", livedTick);
        if (active != null) map.put("active", slotToMap(active));
        List<Object> list = new ArrayList<>();
        for (Slot s : suspended) list.add(slotToMap(s));
        map.put("suspended", list);
        List<Object> cooldowns = new ArrayList<>();
        cooldownUntil.forEach((id, until) -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", id);
            e.put("until", until);
            cooldowns.add(e);
        });
        map.put("cooldowns", cooldowns);
        List<Object> failures = new ArrayList<>();
        failuresById.forEach((id, n) -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", id);
            e.put("count", n);
            failures.add(e);
        });
        map.put("failures", failures);
        return map;
    }

    /** Ricostruzione tollerante: dati sporchi = stato pulito/clampato. */
    @SuppressWarnings("unchecked")
    public static Commitment fromMap(Map<String, Object> map) {
        Commitment c = new Commitment();
        if (map == null) return c;
        c.livedTick = Math.max(0L, getLong(map, "livedTick", 0L));
        if (map.get("cooldowns") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> e) {
                    String id = sanitize(String.valueOf(e.get("id")));
                    long until = getLong((Map<String, Object>) e, "until", 0L);
                    if (!id.isEmpty() && until > c.livedTick) {
                        putCapped(c.cooldownUntil, id, until);
                    }
                }
            }
        }
        if (map.get("failures") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> e) {
                    String id = sanitize(String.valueOf(e.get("id")));
                    int n = (int) getLong((Map<String, Object>) e, "count", 0L);
                    if (!id.isEmpty() && n > 0) {
                        putCapped(c.failuresById, id, Math.min(99, n));
                    }
                }
            }
        }
        if (map.get("suspended") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> e) {
                    Slot s = slotFromMap((Map<String, Object>) e, c.livedTick);
                    if (s != null) c.pushSuspended(s);
                }
            }
        }
        if (map.get("active") instanceof Map<?, ?> e) {
            c.active = slotFromMap((Map<String, Object>) e, c.livedTick);
            if (c.active != null) {
                String id = c.active.candidate.id();
                c.suspended.removeIf(s -> s.candidate.id().equals(id));
            }
        }
        return c;
    }

    private static Map<String, Object> slotToMap(Slot s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", s.candidate.id());
        map.put("band", s.candidate.band().rank());
        map.put("utility", s.candidate.utility());
        map.put("resumable", s.candidate.resumable());
        map.put("timeout", s.candidate.timeoutTicks());
        map.put("cooldown", s.candidate.baseCooldownTicks());
        map.put("progress", s.progress);
        map.put("checkpoint", s.checkpoint);
        map.put("failures", s.failures);
        map.put("recoveryStep", s.recoveryStep);
        map.put("started", s.startedLivedTick);
        map.put("lastProgress", s.lastProgressLivedTick);
        return map;
    }

    private static Slot slotFromMap(Map<String, Object> map, long livedTick) {
        String id = sanitize(String.valueOf(map.getOrDefault("id", "")));
        if (id.isEmpty() || "null".equals(id)) return null;
        Candidate candidate = new Candidate(id,
                Band.ofRank((int) getLong(map, "band", Band.IDLE.rank())),
                getDouble(map, "utility", 0.0),
                Boolean.TRUE.equals(map.get("resumable")),
                getLong(map, "timeout", 0L),
                getLong(map, "cooldown", 600L));
        Slot slot = new Slot(candidate, livedTick,
                (int) Math.max(0L, getLong(map, "failures", 0L)));
        double p = getDouble(map, "progress", 0.0);
        slot.progress = Double.isFinite(p)
                ? Math.max(0.0, Math.min(1.0, p)) : 0.0;
        slot.checkpoint = sanitize(
                String.valueOf(map.getOrDefault("checkpoint", "")));
        if ("null".equals(slot.checkpoint)) slot.checkpoint = "";
        slot.recoveryStep = (int) Math.max(0L, Math.min(4L,
                getLong(map, "recoveryStep", 0L)));
        // Tempi mai nel futuro rispetto all'orologio vissuto salvato:
        // un reload non puo' regalare o rubare tempo all'impegno.
        slot.startedLivedTick = Math.min(livedTick,
                Math.max(0L, getLong(map, "started", livedTick)));
        slot.lastProgressLivedTick = Math.min(livedTick,
                Math.max(0L, getLong(map, "lastProgress", livedTick)));
        return slot;
    }

    private static long getLong(Map<String, Object> map, String key, long fallback) {
        Object v = map.get(key);
        return v instanceof Number n ? n.longValue() : fallback;
    }

    private static double getDouble(Map<String, Object> map, String key, double fallback) {
        Object v = map.get(key);
        return v instanceof Number n ? n.doubleValue() : fallback;
    }
}
