package it.alex.npclife.objective;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Leader del campo: un NPC il cui unico lavoro e' l'evoluzione del
 * villaggio e la sopravvivenza dei cittadini, delegando i lavori.
 *
 * <p>Il leader NON raccoglie/costruisce di routine: ispeziona (casse,
 * cantiere, lavoratori), assegna i bisogni della bacheca / scorte-
 * obiettivo ({@link StandingOrders}) per ruolo, abilita', vicinanza e
 * carico, controlla chi e' fermo e riassegna i falliti con memoria.
 * Mangia, dorme e si difende come tutti: quelle sono fasce superiori
 * di {@link Commitment} e restano fuori da qui; questo modulo decide
 * solo chi coordina e chi fa cosa. In emergenza (o se non c'e' nessun
 * altro disponibile per un bisogno scoperto) il leader lavora anche
 * lui: in un campo da 4, perdere un lavoratore su 3 bisogni scoperti
 * non e' accettabile, ma con 2 bisogni il leader coordina e basta.</p>
 *
 * <p><b>Protezioni dai rischi noti.</b> Punto unico di guasto: c'e'
 * sempre un vice eletto che agisce subito se il leader e' assente e
 * subentra (successione) se il leader e' morto/partito, assente oltre
 * la grazia, non piu' idoneo o anziano con un successore adulto
 * valido; se mancano entrambi, il migliore idoneo agisce comunque
 * (mai campo senza coordinatore finche' c'e' un adulto in piedi).
 * Leader fermo che sembra rotto: {@link #nextDuty} da' una routine di
 * ispezione a rotazione deterministica, mai "sta li'". Cambio leader
 * continuo: elezione con isteresi — lo sfidante deve battere il leader
 * di {@value #CHALLENGE_MARGIN} punti dopo un mandato minimo di
 * {@value #MIN_TENURE_TICKS} tick vissuti.</p>
 *
 * <p><b>Niente catch-up.</b> Orologio di tick VISSUTI interno come
 * {@link Commitment}: avanza solo con {@link #advanceLived(long)},
 * delta clampato a {@value #MAX_ADVANCE_PER_CALL} per chiamata.
 * Mandati, grazia di assenza e cooldown dei fallimenti maturano solo
 * a campo caricato; un reload non fa scattare successioni ne' scade
 * cooldown. Logica pura, zero import Minecraft: un'istanza per campo,
 * fatti veri forniti dal chiamante, stato a primitivi con
 * {@link #toMap()}/{@link #fromMap(Map)} per l'adapter NBT.</p>
 */
public final class LeaderBoard {

    /** Tetto di avanzamento per chiamata: anti catch-up strutturale. */
    public static final long MAX_ADVANCE_PER_CALL = 400L;
    /** Mandato minimo prima che uno sfidante possa scalzare il leader. */
    public static final long MIN_TENURE_TICKS = 24_000L;      // 1 giorno vissuto
    /** Margine di punteggio per scalzare un leader in carica (isteresi). */
    public static final double CHALLENGE_MARGIN = 12.0;
    /** Margine per sostituire un vice ancora valido (isteresi minore). */
    public static final double VICE_CHALLENGE_MARGIN = 6.0;
    /** Assenza tollerata prima della successione (il vice agisce subito). */
    public static final long ABSENT_GRACE_TICKS = 6_000L;
    /** Il vice subentra se entro questo scarto dal migliore: continuita'. */
    public static final double VICE_PROMOTION_TOLERANCE = 15.0;
    /** L'anziano si ritira se un adulto valido e' entro questo scarto. */
    public static final double RETIRE_TOLERANCE = 10.0;
    /** Penalita' di punteggio per anzianita' (l'esperienza compensa in parte). */
    public static final double ELDER_PENALTY = 18.0;
    /** Sotto questa salute (0..1) non si e' idonei a guidare. */
    public static final double MIN_LEADER_HEALTH = 0.20;
    /** Durata di un turno di ispezione nella routine del leader. */
    public static final long DUTY_TICKS = 1_200L;
    /** Penalita' del leader in emergenza: prima gli altri, poi lui. */
    public static final double LEADER_EMERGENCY_PENALTY = 30.0;
    /** Carico oltre il quale un lavoratore non riceve altri incarichi. */
    public static final int MAX_LOAD = 3;
    /** Cooldown base dopo un fallimento (raddoppia, cappato). */
    public static final long FAILURE_COOLDOWN_BASE_TICKS = 1_200L;
    public static final long FAILURE_COOLDOWN_MAX_TICKS = 19_200L;
    /** Fallimenti sullo stesso tipo (chiunque) = risorsa probabilmente assente. */
    public static final int KIND_FAILURE_THRESHOLD = 3;
    public static final long KIND_COOLDOWN_TICKS = 6_000L;
    /** Tetti duri di memoria (BrainNbt tronca le liste a 256). */
    public static final int MAX_FAILURE_ENTRIES = 64;
    public static final int MAX_ASSIGNMENTS = 64;

    // ---------------------------------------------------------------
    // Candidato leader
    // ---------------------------------------------------------------

    /**
     * Fatti veri di un possibile leader, forniti dal chiamante.
     * Tratti 0..100 come nel resto del codice (intelligence/creativity
     * da FamilyData, diligence/sociability/courage da DecisionContext).
     * experience = lavori completati o giorni al campo (scala libera,
     * satura); successes/failures = incarichi chiusi bene/male
     * verificati. present = vivo, membro del campo e raggiungibile
     * adesso (chunk caricato): chi e' lontano in carovana e' assente,
     * non morto — per morto/partito confermato c'e' il parametro
     * confirmedGone di {@link #elect}.
     */
    public record Candidate(UUID id, boolean adult, boolean elder,
                            double ageDays, double health01,
                            int intelligence, int diligence, int sociability,
                            int courage, int creativity,
                            int experience, int successes, int failures,
                            boolean present) {
        public Candidate {
            ageDays = Double.isFinite(ageDays) ? Math.max(0.0, ageDays) : 20.0;
            health01 = Double.isFinite(health01)
                    ? Math.max(0.0, Math.min(1.0, health01)) : 1.0;
            intelligence = clampTrait(intelligence);
            diligence = clampTrait(diligence);
            sociability = clampTrait(sociability);
            courage = clampTrait(courage);
            creativity = clampTrait(creativity);
            experience = Math.max(0, experience);
            successes = Math.max(0, successes);
            failures = Math.max(0, failures);
        }
        private static int clampTrait(int v) {
            return Math.max(0, Math.min(100, v));
        }
        public static Builder builder(UUID id) { return new Builder(id); }

        /** Default sensati: adulto presente, salute piena, tratti 50. */
        public static final class Builder {
            private final UUID id;
            private boolean adult = true, elder = false, present = true;
            private double ageDays = 25.0, health01 = 1.0;
            private int intelligence = 50, diligence = 50, sociability = 50;
            private int courage = 50, creativity = 50;
            private int experience, successes, failures;
            private Builder(UUID id) { this.id = id; }
            public Builder adult(boolean v) { adult = v; return this; }
            public Builder elder(boolean v) { elder = v; return this; }
            public Builder present(boolean v) { present = v; return this; }
            public Builder ageDays(double v) { ageDays = v; return this; }
            public Builder health01(double v) { health01 = v; return this; }
            public Builder intelligence(int v) { intelligence = v; return this; }
            public Builder diligence(int v) { diligence = v; return this; }
            public Builder sociability(int v) { sociability = v; return this; }
            public Builder courage(int v) { courage = v; return this; }
            public Builder creativity(int v) { creativity = v; return this; }
            public Builder experience(int v) { experience = v; return this; }
            public Builder successes(int v) { successes = v; return this; }
            public Builder failures(int v) { failures = v; return this; }
            public Candidate build() {
                return new Candidate(id, adult, elder, ageDays, health01,
                        intelligence, diligence, sociability, courage,
                        creativity, experience, successes, failures, present);
            }
        }
    }

    /** Scomposizione del punteggio (debug, dialoghi, /npc debug camp). */
    public record Score(double total, double traits, double experience,
                        double trackRecord, double age, double health,
                        double elderPenalty, boolean eligible, String reason) {}

    /**
     * Punteggio candidato, scala ~0..100: tratti 55 (intelligenza e
     * diligenza pesano piu' di coraggio/creativita': guidare e'
     * decidere e seguire, non combattere), esperienza 15 saturante,
     * storico successi 20 con smoothing (chi non ha mai provato sta
     * a meta', non a zero), eta' matura 5, salute 5, anzianita' -18.
     * Non idonei: non adulti, assenti, salute critica. Deterministico.
     */
    public static Score scoreOf(Candidate c) {
        if (c == null || c.id() == null) {
            return new Score(0, 0, 0, 0, 0, 0, 0, false, "candidato assente");
        }
        double traits = 0.20 * c.intelligence() + 0.17 * c.diligence()
                + 0.11 * c.sociability() + 0.04 * c.courage()
                + 0.03 * c.creativity();
        double experience = Math.min(15.0, c.experience() * 0.5);
        double track = 20.0 * (c.successes() + 2.0)
                / (c.successes() + c.failures() + 4.0);
        double age = agePoints(c);
        double health = 5.0 * c.health01();
        double elderPenalty = c.elder() ? ELDER_PENALTY : 0.0;
        double total = Math.max(0.0, traits + experience + track + age
                + health - elderPenalty);
        String reason = "";
        boolean eligible = true;
        if (!c.adult()) { eligible = false; reason = "non adulto"; }
        else if (!c.present()) { eligible = false; reason = "assente"; }
        else if (c.health01() < MIN_LEADER_HEALTH) {
            eligible = false; reason = "salute critica";
        }
        return new Score(total, traits, experience, track, age, health,
                elderPenalty, eligible, reason);
    }

    /** Eta' matura: sale fino ai ~20 giorni, plateau, cala verso l'anzianita'. */
    private static double agePoints(Candidate c) {
        if (!c.adult()) return 0.0;
        double d = c.ageDays();
        if (d < 20.0) return 2.0 + 3.0 * Math.max(0.0, (d - 12.0) / 8.0);
        if (d <= 50.0) return 5.0;
        if (d >= 60.0) return 3.0;
        return 5.0 - 2.0 * (d - 50.0) / 10.0;
    }

    public static boolean isEligible(Candidate c) {
        return scoreOf(c).eligible();
    }

    // ---------------------------------------------------------------
    // Elezione, vice, successione
    // ---------------------------------------------------------------

    public enum ElectionReason {
        /** Nessun cambiamento: leader e vice confermati (isteresi). */
        KEPT,
        FIRST_ELECTION,
        /** Leader morto/partito confermato: successione immediata. */
        LEADER_GONE,
        /** Leader assente oltre la grazia: il vice (o il migliore) subentra. */
        LEADER_ABSENT_TIMEOUT,
        /** Leader presente ma non piu' idoneo (salute critica, non adulto). */
        LEADER_INELIGIBLE,
        /** Leader anziano con successore adulto valido: ritiro ordinato. */
        LEADER_RETIRED_ELDER,
        /** Sfidante oltre margine dopo mandato minimo. */
        CHALLENGER_WON,
        /** Nessun adulto idoneo: carica vacante, si riprova alla prossima. */
        NO_ELIGIBLE
    }

    /**
     * Esito di un'elezione. actingId = chi coordina ADESSO (leader se
     * disponibile, altrimenti vice, altrimenti migliore idoneo): e' lui
     * che l'integratore fa ispezionare/assegnare e che resta fuori dai
     * lavori ordinari. changed = leader diverso da prima.
     */
    public record Election(UUID leaderId, UUID viceId, UUID actingId,
                           boolean changed, ElectionReason reason,
                           double leaderScore, double viceScore) {}

    private long livedTick;
    private UUID leaderId;
    private UUID viceId;
    private long leaderSinceLived;
    private long lastElectionLived = -1L;
    private long leaderAbsentSinceLived = -1L;

    public long livedTick() { return livedTick; }
    public UUID leaderId() { return leaderId; }
    public UUID viceId() { return viceId; }
    public long leaderTenureTicks() {
        return leaderId == null ? 0L : Math.max(0L, livedTick - leaderSinceLived);
    }
    /** Tick vissuti di assenza continua del leader (0 se presente/ignoto). */
    public long leaderAbsentTicks() {
        return leaderAbsentSinceLived < 0 ? 0L
                : Math.max(0L, livedTick - leaderAbsentSinceLived);
    }

    /**
     * Avanza l'orologio vissuto. Chiamare 1 volta per tick server a
     * campo caricato con delta 1, oppure al think/audit con l'elapsed
     * cappato: MAI in entrambi i posti (doppio conteggio).
     */
    public long advanceLived(long deltaTicks) {
        long applied = Math.max(0L, Math.min(MAX_ADVANCE_PER_CALL, deltaTicks));
        livedTick += applied;
        return applied;
    }

    /**
     * Elezione/successione deterministica. Chiamare all'audit del campo
     * (cadenza esistente ~600 tick) e all'alba: l'isteresi rende
     * innocue anche chiamate frequenti, ma la grazia di assenza si
     * misura dalla prima osservazione, quindi non chiamare una volta
     * al giorno. confirmedGone = UUID confermati morti/partiti
     * (tombstone), mai "non visto adesso": quelli sono assenti e il
     * vice agisce durante la grazia senza scalzarli subito.
     */
    public Election elect(List<Candidate> candidates, Set<UUID> confirmedGone) {
        Set<UUID> gone = confirmedGone == null ? Set.of() : confirmedGone;
        Map<UUID, Candidate> byId = new LinkedHashMap<>();
        List<Candidate> eligible = new ArrayList<>();
        if (candidates != null) {
            for (Candidate c : candidates) {
                if (c == null || c.id() == null || gone.contains(c.id())) continue;
                byId.putIfAbsent(c.id(), c);
                if (isEligible(c)) eligible.add(c);
            }
        }
        eligible.sort(Comparator
                .comparingDouble((Candidate c) -> scoreOf(c).total()).reversed()
                .thenComparing(c -> c.id().toString()));
        lastElectionLived = livedTick;

        UUID previousLeader = leaderId;
        ElectionReason reason = ElectionReason.KEPT;
        Candidate leader = leaderId == null ? null : byId.get(leaderId);
        boolean leaderGone = leaderId != null && gone.contains(leaderId);
        boolean leaderAvailable = leader != null && isEligible(leader);

        if (leaderId != null && !leaderAvailable && !leaderGone) {
            // Assente o non idoneo: parte (o continua) il timer di grazia.
            // Presente ma inidoneo (salute critica) non ha grazia lunga:
            // successione subito, lui si cura e potra' ricandidarsi.
            boolean presentButIneligible = leader != null && leader.present();
            if (presentButIneligible) {
                reason = ElectionReason.LEADER_INELIGIBLE;
                leaderId = null;
            } else {
                if (leaderAbsentSinceLived < 0) leaderAbsentSinceLived = livedTick;
                if (leaderAbsentTicks() >= ABSENT_GRACE_TICKS) {
                    reason = ElectionReason.LEADER_ABSENT_TIMEOUT;
                    leaderId = null;
                }
            }
        } else if (leaderAvailable) {
            leaderAbsentSinceLived = -1L;
        }
        if (leaderGone) {
            reason = ElectionReason.LEADER_GONE;
            leaderId = null;
            leaderAbsentSinceLived = -1L;
        }
        if (viceId != null && gone.contains(viceId)) viceId = null;

        if (leaderId == null) {
            if (eligible.isEmpty()) {
                viceId = null;
                return election(null, null, null, previousLeader,
                        ElectionReason.NO_ELIGIBLE, byId);
            }
            Candidate chosen = chooseSuccessor(eligible, byId);
            leaderId = chosen.id();
            leaderSinceLived = livedTick;
            leaderAbsentSinceLived = -1L;
            if (reason == ElectionReason.KEPT) {
                reason = previousLeader == null
                        ? ElectionReason.FIRST_ELECTION : reason;
            }
            if (chosen.id().equals(viceId)) viceId = null;
        } else if (!leaderAvailable) {
            // Leader assente entro la grazia: resta in carica, il vice
            // agisce (actingId sotto). Niente sfide/ritiri a vuoto.
        } else {
            // Leader in carica e disponibile: isteresi, ritiro, sfida.
            double leaderScore = scoreOf(leader).total();
            Candidate bestChallenger = null;
            Candidate bestAdultSuccessor = null;
            for (Candidate c : eligible) {
                if (c.id().equals(leaderId)) continue;
                if (bestChallenger == null) bestChallenger = c;
                if (!c.elder() && bestAdultSuccessor == null) {
                    bestAdultSuccessor = c;
                }
            }
            boolean tenureDone = leaderTenureTicks() >= MIN_TENURE_TICKS;
            if (leader.elder() && tenureDone && bestAdultSuccessor != null
                    && scoreOf(bestAdultSuccessor).total()
                            >= leaderScore - RETIRE_TOLERANCE) {
                leaderId = bestAdultSuccessor.id();
                leaderSinceLived = livedTick;
                reason = ElectionReason.LEADER_RETIRED_ELDER;
            } else if (tenureDone && bestChallenger != null
                    && scoreOf(bestChallenger).total()
                            >= leaderScore + CHALLENGE_MARGIN) {
                leaderId = bestChallenger.id();
                leaderSinceLived = livedTick;
                reason = ElectionReason.CHALLENGER_WON;
            }
            if (leaderId.equals(viceId)) viceId = null;
        }

        updateVice(eligible, byId);
        UUID acting = actingId(eligible, byId);
        return election(leaderId, viceId, acting, previousLeader, reason, byId);
    }

    /**
     * Successore: il vice subentra se ancora idoneo e non troppo piu'
     * debole del migliore (continuita' del comando), altrimenti vince
     * il punteggio migliore. Pareggi deterministici per UUID.
     */
    private Candidate chooseSuccessor(List<Candidate> eligible,
                                      Map<UUID, Candidate> byId) {
        Candidate best = eligible.get(0);
        if (viceId != null && !viceId.equals(leaderId)) {
            Candidate vice = byId.get(viceId);
            if (vice != null && isEligible(vice)
                    && scoreOf(vice).total()
                            >= scoreOf(best).total() - VICE_PROMOTION_TOLERANCE) {
                return vice;
            }
        }
        return best;
    }

    /** Vice = migliore idoneo non leader, con isteresi minore. */
    private void updateVice(List<Candidate> eligible, Map<UUID, Candidate> byId) {
        Candidate best = null;
        for (Candidate c : eligible) {
            if (!c.id().equals(leaderId)) { best = c; break; }
        }
        if (best == null) { viceId = null; return; }
        Candidate current = viceId == null ? null : byId.get(viceId);
        if (current != null && isEligible(current)
                && !current.id().equals(leaderId)
                && scoreOf(best).total()
                        < scoreOf(current).total() + VICE_CHALLENGE_MARGIN) {
            return; // vice confermato: niente flip a ogni audit
        }
        viceId = best.id();
    }

    /** Chi coordina adesso: leader, o vice, o migliore idoneo. */
    private UUID actingId(List<Candidate> eligible, Map<UUID, Candidate> byId) {
        Candidate leader = leaderId == null ? null : byId.get(leaderId);
        if (leader != null && isEligible(leader)) return leaderId;
        Candidate vice = viceId == null ? null : byId.get(viceId);
        if (vice != null && isEligible(vice)) return viceId;
        return eligible.isEmpty() ? null : eligible.get(0).id();
    }

    /**
     * Chi coordina adesso senza rieleggere (per assegnazioni tra un
     * audit e l'altro): leader se tra i presenti idonei, altrimenti
     * vice, altrimenti null (l'integratore chiama {@link #elect}).
     */
    public UUID actingLeaderId(List<Candidate> candidates) {
        Map<UUID, Candidate> byId = new LinkedHashMap<>();
        if (candidates != null) {
            for (Candidate c : candidates) {
                if (c != null && c.id() != null) byId.putIfAbsent(c.id(), c);
            }
        }
        Candidate leader = leaderId == null ? null : byId.get(leaderId);
        if (leader != null && isEligible(leader)) return leaderId;
        Candidate vice = viceId == null ? null : byId.get(viceId);
        if (vice != null && isEligible(vice)) return viceId;
        return null;
    }

    private Election election(UUID leader, UUID vice, UUID acting,
                              UUID previousLeader, ElectionReason reason,
                              Map<UUID, Candidate> byId) {
        double ls = leader != null && byId.containsKey(leader)
                ? scoreOf(byId.get(leader)).total() : 0.0;
        double vs = vice != null && byId.containsKey(vice)
                ? scoreOf(byId.get(vice)).total() : 0.0;
        boolean changed = leader == null ? previousLeader != null
                : !leader.equals(previousLeader);
        return new Election(leader, vice, acting, changed, reason, ls, vs);
    }

    // ---------------------------------------------------------------
    // Assegnazione lavori
    // ---------------------------------------------------------------

    /**
     * Bisogno da delegare (da StandingOrders.Deficit o bacheca).
     * kind = chiavi esistenti ("legno"/"cibo"/"lana"/"costruzione"...),
     * priority alta = prima (scala StandingOrders 40..90), slots =
     * quanti lavoratori servono in parallelo su questo bisogno,
     * preferredRole = ruolo ideale ("taglialegna") o "" se chiunque,
     * emergency = sopravvivenza adesso (il leader puo' lavorare).
     */
    public record Need(String kind, int priority, int slots,
                       String preferredRole, boolean emergency) {
        public Need {
            kind = sanitize(kind);
            slots = Math.max(1, Math.min(16, slots));
            preferredRole = sanitize(preferredRole);
        }
        public static Need of(String kind, int priority, String preferredRole) {
            return new Need(kind, priority, 1, preferredRole, false);
        }
        public Need asEmergency() {
            return new Need(kind, priority, slots, preferredRole, true);
        }
    }

    /**
     * Lavoratore delegabile. available = libero adesso secondo le fasce
     * superiori (non dorme/mangia/combatte, nessun task bacheca attivo:
     * lo decide l'integratore con Commitment). load = incarichi leggeri
     * gia' in coda (penalizza, tetto {@value #MAX_LOAD}).
     * distanceBlocks = distanza dal bisogno/bersaglio, non dal leader.
     */
    public record Worker(UUID id, String role, Set<String> compatibleRoles,
                         double skill01, double distanceBlocks, int load,
                         boolean available, boolean canWork, double health01) {
        public Worker {
            role = sanitize(role);
            compatibleRoles = compatibleRoles == null
                    ? Set.of() : Set.copyOf(compatibleRoles);
            skill01 = Double.isFinite(skill01)
                    ? Math.max(0.0, Math.min(1.0, skill01)) : 0.5;
            distanceBlocks = Double.isFinite(distanceBlocks)
                    ? Math.max(0.0, distanceBlocks) : 0.0;
            load = Math.max(0, load);
            health01 = Double.isFinite(health01)
                    ? Math.max(0.0, Math.min(1.0, health01)) : 1.0;
        }
        public static Builder builder(UUID id) { return new Builder(id); }
        boolean roleFits(String preferredRole) {
            return preferredRole != null && !preferredRole.isEmpty()
                    && (preferredRole.equals(role)
                        || compatibleRoles.contains(preferredRole));
        }
        public static final class Builder {
            private final UUID id;
            private String role = "";
            private Set<String> compatibleRoles = Set.of();
            private double skill01 = 0.5, distanceBlocks = 0.0, health01 = 1.0;
            private int load = 0;
            private boolean available = true, canWork = true;
            private Builder(UUID id) { this.id = id; }
            public Builder role(String v) { role = v; return this; }
            public Builder compatibleRoles(Set<String> v) {
                compatibleRoles = v; return this;
            }
            public Builder skill01(double v) { skill01 = v; return this; }
            public Builder distanceBlocks(double v) {
                distanceBlocks = v; return this;
            }
            public Builder load(int v) { load = v; return this; }
            public Builder available(boolean v) { available = v; return this; }
            public Builder canWork(boolean v) { canWork = v; return this; }
            public Builder health01(double v) { health01 = v; return this; }
            public Worker build() {
                return new Worker(id, role, compatibleRoles, skill01,
                        distanceBlocks, load, available, canWork, health01);
            }
        }
    }

    public enum AssignReason {
        ROLE_FIT, BEST_AVAILABLE,
        /** Leader al lavoro: emergenza dichiarata. */
        LEADER_EMERGENCY,
        /** Leader al lavoro: nessun altro disponibile per questo bisogno. */
        LEADER_ONLY_OPTION
    }

    /** Incarico deciso: l'integratore lo traduce in task bacheca/ordine. */
    public record Assignment(String kind, UUID workerId, double score,
                             boolean leaderWorking, AssignReason reason,
                             String orderTextIt) {}

    /**
     * Piano completo: assegnazioni diverse (un incarico a testa),
     * bisogni rimasti scoperti con motivo, e se il leader sta lavorando.
     */
    public record Plan(List<Assignment> assignments,
                       List<String> unassignedKinds,
                       Map<String, String> unassignedReasons,
                       boolean leaderWorking) {}

    /**
     * Assegna i bisogni ai lavoratori. Ordine: priorita' del bisogno,
     * poi idoneita' ({@link ReservationBoard#suitability}: ruolo domina,
     * poi abilita', vicinanza, carico). Chi coordina (acting leader)
     * e' escluso dai lavori ordinari; entra solo se il bisogno e'
     * emergenza (con penalita': prima gli altri) o se per un bisogno
     * scoperto non resta nessun altro disponibile. Il vice lavora
     * normalmente finche' non sta facendo da leader. Chi ha fallito
     * di recente quel tipo e' in cooldown (memoria) e viene saltato;
     * un tipo fallito da tutti e' in cooldown di campo.
     *
     * @param actingId chi coordina adesso (da elect/actingLeaderId), o null
     * @param emergency emergenza generale del campo (attacco, fame critica)
     */
    public Plan assign(List<Need> needs, List<Worker> workers,
                       UUID actingId, boolean emergency) {
        List<Need> sortedNeeds = new ArrayList<>();
        if (needs != null) {
            for (Need n : needs) {
                if (n != null && !n.kind().isEmpty()) sortedNeeds.add(n);
            }
        }
        sortedNeeds.sort(Comparator.comparingInt(Need::priority).reversed()
                .thenComparing(Need::kind));
        List<Worker> pool = new ArrayList<>();
        if (workers != null) {
            for (Worker w : workers) {
                if (w != null && w.id() != null && w.available() && w.canWork()
                        && w.load() < MAX_LOAD
                        && w.health01() >= MIN_LEADER_HEALTH) pool.add(w);
            }
        }

        List<Assignment> assignments = new ArrayList<>();
        List<String> unassigned = new ArrayList<>();
        Map<String, String> unassignedReasons = new LinkedHashMap<>();
        Set<UUID> taken = new LinkedHashSet<>();
        // Bisogni scoperti in prima passata: il leader li valuta dopo,
        // in ordine di priorita', e ne prende al massimo uno.
        List<Need> uncovered = new ArrayList<>();

        for (Need need : sortedNeeds) {
            if (kindOnCooldown(need.kind())) {
                unassigned.add(need.kind());
                unassignedReasons.put(need.kind(),
                        "tipo in cooldown: fallito da piu' lavoratori");
                continue;
            }
            boolean needEmergency = emergency || need.emergency();
            int filled = 0;
            for (int slot = 0; slot < need.slots(); slot++) {
                Worker best = null;
                double bestScore = Double.NEGATIVE_INFINITY;
                for (Worker w : pool) {
                    if (taken.contains(w.id())) continue;
                    boolean isLeader = w.id().equals(actingId);
                    if (isLeader && !needEmergency) continue;
                    if (failureCooldownRemaining(w.id(), need.kind()) > 0) continue;
                    double score = ReservationBoard.suitability(
                            w.roleFits(need.preferredRole()), w.skill01(),
                            w.distanceBlocks(), w.load());
                    if (isLeader) score -= LEADER_EMERGENCY_PENALTY;
                    if (best == null || score > bestScore
                            || (score == bestScore
                                && w.id().toString()
                                        .compareTo(best.id().toString()) < 0)) {
                        best = w;
                        bestScore = score;
                    }
                }
                if (best == null) break;
                taken.add(best.id());
                filled++;
                boolean isLeader = best.id().equals(actingId);
                assignments.add(new Assignment(need.kind(), best.id(), bestScore,
                        isLeader,
                        isLeader ? AssignReason.LEADER_EMERGENCY
                                : best.roleFits(need.preferredRole())
                                        ? AssignReason.ROLE_FIT
                                        : AssignReason.BEST_AVAILABLE,
                        orderTextIt(need.kind())));
            }
            if (filled < need.slots()) {
                uncovered.add(new Need(need.kind(), need.priority(),
                        need.slots() - filled, need.preferredRole(),
                        need.emergency()));
            }
        }

        boolean leaderWorking = assignments.stream()
                .anyMatch(Assignment::leaderWorking);
        if (!leaderWorking && actingId != null && !uncovered.isEmpty()) {
            // Nessun altro disponibile per il bisogno scoperto piu'
            // urgente: il leader lavora lui (campo piccolo incluso).
            Worker leaderWorker = null;
            for (Worker w : pool) {
                if (w.id().equals(actingId) && !taken.contains(w.id())) {
                    leaderWorker = w;
                    break;
                }
            }
            if (leaderWorker != null) {
                for (Need need : uncovered) {
                    if (failureCooldownRemaining(actingId, need.kind()) > 0) {
                        continue;
                    }
                    double score = ReservationBoard.suitability(
                            leaderWorker.roleFits(need.preferredRole()),
                            leaderWorker.skill01(),
                            leaderWorker.distanceBlocks(), leaderWorker.load());
                    assignments.add(new Assignment(need.kind(), actingId, score,
                            true, AssignReason.LEADER_ONLY_OPTION,
                            orderTextIt(need.kind())));
                    taken.add(actingId);
                    leaderWorking = true;
                    uncovered.remove(need);
                    if (need.slots() > 1) {
                        uncovered.add(0, new Need(need.kind(), need.priority(),
                                need.slots() - 1, need.preferredRole(),
                                need.emergency()));
                    }
                    break; // un incarico a testa, anche per il leader
                }
            }
        }
        for (Need need : uncovered) {
            if (!unassigned.contains(need.kind())) {
                unassigned.add(need.kind());
                unassignedReasons.put(need.kind(),
                        "nessun lavoratore disponibile");
            }
        }
        for (Assignment a : assignments) {
            recordAssignment(a.workerId(), a.kind());
        }
        return new Plan(List.copyOf(assignments), List.copyOf(unassigned),
                Map.copyOf(unassignedReasons), leaderWorking);
    }

    /** Ordine breve detto dal leader (dialogo/bolla), per tipo di bisogno. */
    public static String orderTextIt(String kind) {
        return switch (kind == null ? "" : kind) {
            case "legno" -> "Tu: legno, poi tutto in cassa.";
            case "pietra" -> "Tu: pietra, ci serve per costruire.";
            case "cibo" -> "Tu: cibo. Prima le scorte, poi il resto.";
            case "lana" -> "Tu: lana, servono letti per tutti.";
            case "ferro" -> "Tu: ferro, con calma e attento.";
            case "costruzione" -> "Tu: al cantiere, segui il progetto.";
            case "acqua" -> "Tu: acqua per il campo.";
            case "difesa" -> "Tu: guardia al campo, occhi aperti.";
            default -> "Tu: " + sanitize(kind) + ", poi riferisci a me.";
        };
    }

    // ---------------------------------------------------------------
    // Controllo, fallimenti, riassegnazione
    // ---------------------------------------------------------------

    private record FailureEntry(UUID workerId, String kind, int failures,
                                long cooldownUntilLived, String reason) {}

    private record Issued(UUID workerId, String kind, long issuedLived,
                          long lastProgressLived) {}

    /** Incarico fermo da controllare/riassegnare. */
    public record Stale(UUID workerId, String kind, long ageTicks) {}

    private final Map<String, FailureEntry> failureMemory = new LinkedHashMap<>();
    private final Map<String, Integer> kindFailures = new LinkedHashMap<>();
    private final Map<String, Long> kindCooldownUntil = new LinkedHashMap<>();
    private final Map<UUID, Issued> issued = new LinkedHashMap<>();

    private void recordAssignment(UUID workerId, String kind) {
        issued.remove(workerId);
        while (issued.size() >= MAX_ASSIGNMENTS) {
            issued.remove(issued.keySet().iterator().next());
        }
        issued.put(workerId, new Issued(workerId, kind, livedTick, livedTick));
    }

    /** Progresso vero dell'incaricato: il controllo del leader si resetta. */
    public boolean markProgress(UUID workerId) {
        Issued i = workerId == null ? null : issued.get(workerId);
        if (i == null) return false;
        issued.put(workerId, new Issued(i.workerId(), i.kind(),
                i.issuedLived(), livedTick));
        return true;
    }

    /** Incarico corrente di un lavoratore secondo il leader, o null. */
    public String assignedKindOf(UUID workerId) {
        Issued i = workerId == null ? null : issued.get(workerId);
        return i == null ? null : i.kind();
    }

    /**
     * Incarichi senza progresso da oltre timeoutTicks vissuti: il leader
     * va a controllare e, se serve, riassegna (reportFailure + assign).
     */
    public List<Stale> staleAssignments(long timeoutTicks) {
        List<Stale> out = new ArrayList<>();
        for (Issued i : issued.values()) {
            long age = livedTick - i.lastProgressLived();
            if (age > Math.max(0L, timeoutTicks)) {
                out.add(new Stale(i.workerId(), i.kind(), age));
            }
        }
        out.sort(Comparator.comparingLong(Stale::ageTicks).reversed());
        return out;
    }

    /**
     * Fallimento verificato: memoria negativa per (lavoratore, tipo)
     * con cooldown esponenziale e, dopo {@value #KIND_FAILURE_THRESHOLD}
     * fallimenti sullo stesso tipo, cooldown di campo (probabile
     * risorsa assente: il leader ispeziona invece di rimandare gente).
     * Ritorna il cooldown applicato in tick vissuti. Poi l'integratore
     * richiama {@link #assign}: il bisogno va a un altro.
     */
    public long reportFailure(UUID workerId, String kind, String reason) {
        if (workerId == null || sanitize(kind).isEmpty()) return 0L;
        String k = sanitize(kind);
        String key = workerId + "|" + k;
        FailureEntry old = failureMemory.remove(key);
        int failures = (old == null ? 0 : old.failures()) + 1;
        long cooldown = Math.min(FAILURE_COOLDOWN_MAX_TICKS,
                FAILURE_COOLDOWN_BASE_TICKS << Math.min(4, failures - 1));
        while (failureMemory.size() >= MAX_FAILURE_ENTRIES) {
            failureMemory.remove(failureMemory.keySet().iterator().next());
        }
        failureMemory.put(key, new FailureEntry(workerId, k, failures,
                livedTick + cooldown, sanitize(reason)));
        Issued current = issued.get(workerId);
        if (current != null && current.kind().equals(k)) issued.remove(workerId);
        int kindCount = kindFailures.merge(k, 1, Integer::sum);
        if (kindCount >= KIND_FAILURE_THRESHOLD) {
            kindCooldownUntil.put(k, livedTick + KIND_COOLDOWN_TICKS);
        }
        return cooldown;
    }

    /** Successo verificato: azzera memoria negativa di lavoratore e tipo. */
    public void reportSuccess(UUID workerId, String kind) {
        if (workerId == null) return;
        String k = sanitize(kind);
        failureMemory.remove(workerId + "|" + k);
        kindFailures.remove(k);
        kindCooldownUntil.remove(k);
        Issued current = issued.get(workerId);
        if (current != null && current.kind().equals(k)) issued.remove(workerId);
    }

    public long failureCooldownRemaining(UUID workerId, String kind) {
        if (workerId == null) return 0L;
        FailureEntry e = failureMemory.get(workerId + "|" + sanitize(kind));
        return e == null ? 0L : Math.max(0L, e.cooldownUntilLived() - livedTick);
    }

    public int failureCount(UUID workerId, String kind) {
        if (workerId == null) return 0;
        FailureEntry e = failureMemory.get(workerId + "|" + sanitize(kind));
        return e == null ? 0 : e.failures();
    }

    public boolean kindOnCooldown(String kind) {
        Long until = kindCooldownUntil.get(sanitize(kind));
        return until != null && until > livedTick;
    }

    // ---------------------------------------------------------------
    // Routine di ispezione (il leader non sta fermo)
    // ---------------------------------------------------------------

    public enum Duty {
        /** Bisogni scoperti: assegna e dai ordini brevi. */
        ASSIGN_ORDERS,
        /** Incarichi fermi/falliti: vai a controllare e riassegna. */
        CHECK_WORKERS,
        /** Controlla casse e scorte-obiettivo. */
        INSPECT_STORES,
        /** Controlla cantiere/prossimo edificio. */
        INSPECT_SITE,
        /** Valuta K e prossimo passo di evoluzione del villaggio. */
        PLAN_NEXT
    }

    /**
     * Prossimo dovere del leader: prima i problemi veri (fermi, poi
     * scoperti), altrimenti rotazione di ispezione ogni
     * {@value #DUTY_TICKS} tick vissuti. Mangiare/dormire/difendersi
     * restano fasce superiori dell'integratore e interrompono la
     * routine: qui non si decide mai di saltare un pasto o la notte.
     */
    public Duty nextDuty(boolean hasUnassignedNeeds, boolean hasStaleOrFailed) {
        if (hasStaleOrFailed) return Duty.CHECK_WORKERS;
        if (hasUnassignedNeeds) return Duty.ASSIGN_ORDERS;
        Duty[] rotation = {Duty.INSPECT_STORES, Duty.CHECK_WORKERS,
                Duty.INSPECT_SITE, Duty.PLAN_NEXT};
        return rotation[(int) ((livedTick / DUTY_TICKS) % rotation.length)];
    }

    /** Riassunto debug una riga (per /npc debug camp). */
    public String summary() {
        return "leader[" + shortId(leaderId) + " vice=" + shortId(viceId)
                + " mandato=" + leaderTenureTicks()
                + " assenteDa=" + leaderAbsentTicks()
                + " incarichi=" + issued.size()
                + " memorieFallimento=" + failureMemory.size() + "]";
    }

    private static String shortId(UUID id) {
        return id == null ? "-" : id.toString().substring(0, 8);
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > 96 ? t.substring(0, 96) : t;
    }

    // ---------------------------------------------------------------
    // Persistenza a primitivi (contratto BrainCodec/BrainNbt)
    // ---------------------------------------------------------------

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("v", 1);
        map.put("livedTick", livedTick);
        map.put("leader", leaderId == null ? "" : leaderId.toString());
        map.put("vice", viceId == null ? "" : viceId.toString());
        map.put("leaderSince", leaderSinceLived);
        map.put("lastElection", lastElectionLived);
        map.put("absentSince", leaderAbsentSinceLived);
        List<Object> failures = new ArrayList<>();
        for (FailureEntry e : failureMemory.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("worker", e.workerId().toString());
            m.put("kind", e.kind());
            m.put("count", e.failures());
            m.put("until", e.cooldownUntilLived());
            m.put("reason", e.reason());
            failures.add(m);
        }
        map.put("failures", failures);
        List<Object> kinds = new ArrayList<>();
        kindFailures.forEach((kind, count) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", kind);
            m.put("count", count);
            m.put("until", kindCooldownUntil.getOrDefault(kind, 0L));
            kinds.add(m);
        });
        map.put("kindFailures", kinds);
        List<Object> assignments = new ArrayList<>();
        for (Issued i : issued.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("worker", i.workerId().toString());
            m.put("kind", i.kind());
            m.put("issued", i.issuedLived());
            m.put("lastProgress", i.lastProgressLived());
            assignments.add(m);
        }
        map.put("assignments", assignments);
        return map;
    }

    /**
     * Ricostruzione tollerante: dati sporchi/futuri saltati o clampati,
     * mai eccezioni. Tempi mai oltre l'orologio vissuto salvato: un
     * reload non regala mandato ne' fa maturare assenze/cooldown.
     */
    public static LeaderBoard fromMap(Map<String, Object> map) {
        LeaderBoard board = new LeaderBoard();
        if (map == null) return board;
        board.livedTick = Math.max(0L, getLong(map, "livedTick", 0L));
        board.leaderId = parseUuid(getString(map, "leader", ""));
        board.viceId = parseUuid(getString(map, "vice", ""));
        if (board.viceId != null && board.viceId.equals(board.leaderId)) {
            board.viceId = null;
        }
        board.leaderSinceLived = clampPast(getLong(map, "leaderSince", 0L),
                board.livedTick);
        board.lastElectionLived = getLong(map, "lastElection", -1L) < 0 ? -1L
                : clampPast(getLong(map, "lastElection", -1L), board.livedTick);
        long absent = getLong(map, "absentSince", -1L);
        board.leaderAbsentSinceLived = absent < 0 || board.leaderId == null
                ? -1L : clampPast(absent, board.livedTick);
        for (Map<String, Object> m : getMapList(map, "failures")) {
            if (board.failureMemory.size() >= MAX_FAILURE_ENTRIES) break;
            UUID worker = parseUuid(getString(m, "worker", ""));
            String kind = sanitize(getString(m, "kind", ""));
            int count = (int) Math.max(0L, Math.min(99L,
                    getLong(m, "count", 0L)));
            if (worker == null || kind.isEmpty() || count <= 0) continue;
            long until = Math.max(0L, getLong(m, "until", 0L));
            board.failureMemory.put(worker + "|" + kind, new FailureEntry(
                    worker, kind, count, until,
                    sanitize(getString(m, "reason", ""))));
        }
        for (Map<String, Object> m : getMapList(map, "kindFailures")) {
            String kind = sanitize(getString(m, "kind", ""));
            int count = (int) Math.max(0L, Math.min(99L,
                    getLong(m, "count", 0L)));
            if (kind.isEmpty() || count <= 0) continue;
            board.kindFailures.put(kind, count);
            long until = Math.max(0L, getLong(m, "until", 0L));
            if (until > board.livedTick) board.kindCooldownUntil.put(kind, until);
        }
        for (Map<String, Object> m : getMapList(map, "assignments")) {
            if (board.issued.size() >= MAX_ASSIGNMENTS) break;
            UUID worker = parseUuid(getString(m, "worker", ""));
            String kind = sanitize(getString(m, "kind", ""));
            if (worker == null || kind.isEmpty()) continue;
            board.issued.put(worker, new Issued(worker, kind,
                    clampPast(getLong(m, "issued", board.livedTick),
                            board.livedTick),
                    clampPast(getLong(m, "lastProgress", board.livedTick),
                            board.livedTick)));
        }
        return board;
    }

    private static long clampPast(long value, long livedTick) {
        return Math.max(0L, Math.min(livedTick, value));
    }

    private static long getLong(Map<String, Object> map, String key, long fallback) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Number n ? n.longValue() : fallback;
    }

    private static String getString(Map<String, Object> map, String key, String fallback) {
        Object v = map == null ? null : map.get(key);
        return v instanceof String s ? s : fallback;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> getMapList(
            Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object e : list) {
                if (e instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
                if (out.size() >= 256) break;
            }
        }
        return out;
    }

    private static UUID parseUuid(String text) {
        if (text == null || text.isBlank()) return null;
        try { return UUID.fromString(text); } catch (RuntimeException e) { return null; }
    }
}
