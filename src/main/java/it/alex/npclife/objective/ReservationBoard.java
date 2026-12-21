package it.alex.npclife.objective;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bacheca del campo: prenotazioni esclusive con scadenza + task board.
 *
 * <p>Principio (STRUTTURA_INTELLIGENZA.md §4.5, §5): scelto un job, le
 * prenotazioni si fanno PRIMA di partire, in un unico posto autoritativo
 * per campo. Chi prenota lo slot ci va, gli altri scelgono altro:
 * niente magnete su cassa/banco/letto/albero, niente code, niente
 * incarico fantasma (ogni prenotazione scade, ogni task bloccato ha
 * un motivo e un retry).</p>
 *
 * <p>Logica pura, zero import Minecraft: le posizioni sono coordinate
 * intere, il tempo e' il gameTime in tick passato dal chiamante, i
 * proprietari sono UUID. Un'istanza per campo (mai statica globale:
 * la chiave dimensione+centro dell'attuale CAMP_NEEDS sparisce).</p>
 *
 * <p>Capacita': letto 2 (coppia, come CampRegistry.claimBed), cassa/
 * banco/bersaglio/task 1. Il letto e' un'assegnazione di lungo periodo
 * (niente scadenza: si libera per morte/partenza/distruzione, vedi
 * {@link #releaseOrphans}); tutto il resto e' un lease che va rinnovato
 * col progresso ({@link #renew}) o scade da solo.</p>
 *
 * <p>Persistenza: {@link #toMap()}/{@link #fromMap(Map)} solo mappe,
 * liste e primitivi (contratto BrainCodec/BrainNbt, come SpatialMemory):
 * l'integratore lo salva in un tag per campo nel SavedData esistente
 * senza che questa classe conosca NBT. Dati sporchi/futuri: clampati
 * o saltati, mai eccezioni.</p>
 */
public final class ReservationBoard {

    /** Cosa si puo' prenotare. TARGET = blocco/entita' di raccolta o caccia. */
    public enum Kind { BED, CHEST, BENCH, TARGET, TASK, BUILD_CELL }

    /** Esito di un tentativo di prenotazione. */
    public enum ClaimResult {
        /** Nuova prenotazione concessa. */
        GRANTED,
        /** Era gia' mia: scadenza rinnovata. */
        RENEWED,
        /** Capacita' piena: scegli un altro slot/bersaglio. */
        DENIED_FULL,
        /** Ho gia' troppe prenotazioni (o una dello stesso tipo non sostituibile). */
        DENIED_OWNER_LIMIT,
        /** Argomenti non validi (owner nullo, lease <= 0 dove serve). */
        DENIED_INVALID
    }

    /** Stato di un lavoro in bacheca (STRUTTURA_INTELLIGENZA.md §5). */
    public enum TaskState { OPEN, CLAIMED, IN_PROGRESS, BLOCKED, DONE }

    /** Lease di default in tick, allineati ai timeout gia' in NpcEntity. */
    public static final long NO_EXPIRY = -1L;
    public static final long LEASE_CHEST_BENCH_TICKS = 2400L;   // routine cassa/banco
    public static final long LEASE_TARGET_TICKS = 1200L;        // mining attivo
    public static final long LEASE_TASK_TICKS = 6000L;          // CAMP_NEED_TIMEOUT_TICKS
    public static final long LEASE_BUILD_CELL_TICKS = 6000L;

    /** Tetti duri (BrainNbt tronca le liste a 256: restiamo sotto). */
    public static final int MAX_RESERVATIONS = 128;
    public static final int MAX_TASKS = 64;
    /** Prenotazioni simultanee per NPC: letto + task + slot + bersaglio + margine. */
    public static final int MAX_PER_OWNER = 6;

    /**
     * Risorsa prenotabile: tipo + posizione + dettaglio libero
     * (per TASK il taskKind, per TARGET il tipo di raccolta "log"/"stone").
     * Due NPC sullo stesso albero = stessa chiave = uno solo passa.
     */
    public record ResourceKey(Kind kind, int x, int y, int z, String detail) {
        public ResourceKey {
            if (kind == null) kind = Kind.TARGET;
            detail = detail == null ? "" : detail;
            if (detail.length() > 64) detail = detail.substring(0, 64);
        }
        public static ResourceKey bed(int x, int y, int z) {
            return new ResourceKey(Kind.BED, x, y, z, "");
        }
        public static ResourceKey chest(int x, int y, int z) {
            return new ResourceKey(Kind.CHEST, x, y, z, "");
        }
        public static ResourceKey bench(int x, int y, int z) {
            return new ResourceKey(Kind.BENCH, x, y, z, "");
        }
        public static ResourceKey target(int x, int y, int z, String detail) {
            return new ResourceKey(Kind.TARGET, x, y, z, detail);
        }
        public static ResourceKey task(String taskKind) {
            return new ResourceKey(Kind.TASK, 0, 0, 0, taskKind);
        }
        /** Capacita' di default del tipo (letto = coppia). */
        public int defaultCapacity() { return kind == Kind.BED ? 2 : 1; }
        /** Lease di default del tipo. */
        public long defaultLeaseTicks() {
            return switch (kind) {
                case BED -> NO_EXPIRY;
                case CHEST, BENCH -> LEASE_CHEST_BENCH_TICKS;
                case TARGET -> LEASE_TARGET_TICKS;
                case TASK -> LEASE_TASK_TICKS;
                case BUILD_CELL -> LEASE_BUILD_CELL_TICKS;
            };
        }
    }

    /** Prenotazione viva. expiresTick == NO_EXPIRY: assegnazione stabile (letto). */
    public record Reservation(ResourceKey resource, UUID owner, long claimedTick,
                              long expiresTick, int capacity) {
        public boolean expiredAt(long now) {
            return expiresTick != NO_EXPIRY && now >= expiresTick;
        }
    }

    /**
     * Lavoro in bacheca. quantity = quanto manca in totale (deficit),
     * doneVerified = quanto e' arrivato DAVVERO (stock misurato, non
     * promesso): la chiusura e' verificata nel mondo, mai dichiarata.
     */
    public record Task(long id, String kind, int priority, int quantity,
                       int doneVerified, TaskState state, UUID assignee,
                       long createdTick, long claimExpiresTick,
                       long lastProgressTick, String blockedReason,
                       long retryAfterTick, String source) {
        public int remaining() { return Math.max(0, quantity - doneVerified); }
        public boolean claimableAt(long now) {
            return (state == TaskState.OPEN
                    || (state == TaskState.BLOCKED && now >= retryAfterTick))
                    && remaining() > 0;
        }
    }

    private final List<Reservation> reservations = new ArrayList<>();
    private final Map<Long, Task> tasks = new LinkedHashMap<>();
    private long nextTaskId = 1L;

    // ---------------------------------------------------------------
    // Prenotazioni
    // ---------------------------------------------------------------

    /**
     * Prenota con capacita'/lease di default del tipo. Per BED/CHEST/
     * BENCH/TASK un NPC ne tiene una sola per tipo: prenotarne una nuova
     * rilascia atomicamente la vecchia dello stesso tipo (cambio letto
     * senza finestre in cui il vecchio risulta libero per altri mentre
     * il nuovo non e' ancora mio: se il nuovo e' pieno, il vecchio resta).
     */
    public ClaimResult claim(ResourceKey resource, UUID owner, long now) {
        if (resource == null) return ClaimResult.DENIED_INVALID;
        return claim(resource, owner, now, resource.defaultCapacity(),
                resource.defaultLeaseTicks());
    }

    public ClaimResult claim(ResourceKey resource, UUID owner, long now,
                             int capacity, long leaseTicks) {
        if (resource == null || owner == null || capacity < 1
                || (leaseTicks != NO_EXPIRY && leaseTicks <= 0)) {
            return ClaimResult.DENIED_INVALID;
        }
        purgeExpired(now);
        for (int i = 0; i < reservations.size(); i++) {
            Reservation r = reservations.get(i);
            if (r.resource().equals(resource) && r.owner().equals(owner)) {
                reservations.set(i, new Reservation(resource, owner,
                        r.claimedTick(), expiry(now, leaseTicks), capacity));
                return ClaimResult.RENEWED;
            }
        }
        long holders = reservations.stream()
                .filter(r -> r.resource().equals(resource)).count();
        if (holders >= capacity) return ClaimResult.DENIED_FULL;
        boolean singlePerKind = resource.kind() != Kind.TARGET
                && resource.kind() != Kind.BUILD_CELL;
        List<Reservation> mine = reservationsOf(owner);
        boolean replacing = singlePerKind && mine.stream()
                .anyMatch(r -> r.resource().kind() == resource.kind());
        if (!replacing && mine.size() >= MAX_PER_OWNER) {
            return ClaimResult.DENIED_OWNER_LIMIT;
        }
        if (!replacing && reservations.size() >= MAX_RESERVATIONS) {
            return ClaimResult.DENIED_OWNER_LIMIT;
        }
        if (replacing) {
            reservations.removeIf(r -> r.owner().equals(owner)
                    && r.resource().kind() == resource.kind());
        }
        reservations.add(new Reservation(resource, owner, now,
                expiry(now, leaseTicks), capacity));
        return ClaimResult.GRANTED;
    }

    private static long expiry(long now, long leaseTicks) {
        return leaseTicks == NO_EXPIRY ? NO_EXPIRY : now + leaseTicks;
    }

    /** Rinnova col progresso vero (heartbeat): solo il proprietario. */
    public boolean renew(ResourceKey resource, UUID owner, long now, long leaseTicks) {
        if (resource == null || owner == null || leaseTicks <= 0) return false;
        purgeExpired(now);
        for (int i = 0; i < reservations.size(); i++) {
            Reservation r = reservations.get(i);
            if (r.resource().equals(resource) && r.owner().equals(owner)) {
                if (r.expiresTick() == NO_EXPIRY) return true; // letto: stabile
                reservations.set(i, new Reservation(resource, owner,
                        r.claimedTick(), now + leaseTicks, r.capacity()));
                return true;
            }
        }
        return false;
    }

    /** Rilascio idempotente (cleanup di ogni esito job): true se c'era. */
    public boolean release(ResourceKey resource, UUID owner) {
        if (resource == null || owner == null) return false;
        return reservations.removeIf(r -> r.resource().equals(resource)
                && r.owner().equals(owner));
    }

    /** Rilascio di tutto cio' che un NPC tiene (morte, partenza, interruzione). */
    public int releaseAll(UUID owner) {
        if (owner == null) return 0;
        int before = reservations.size();
        reservations.removeIf(r -> r.owner().equals(owner));
        for (Map.Entry<Long, Task> e : tasks.entrySet()) {
            Task t = e.getValue();
            if (owner.equals(t.assignee())
                    && (t.state() == TaskState.CLAIMED
                        || t.state() == TaskState.IN_PROGRESS)) {
                e.setValue(withState(t, TaskState.OPEN, null, -1L, ""));
            }
        }
        return before - reservations.size();
    }

    /**
     * Pulizia orfani al caricamento/periodica: rilascia le prenotazioni
     * (letti inclusi) di chi non e' piu' vivo/membro del campo e riapre
     * i suoi task. Distingue morto da chunk scaricato: il chiamante
     * passa solo UUID confermati morti/partiti (tombstone CampRegistry),
     * mai "non visto adesso".
     */
    public int releaseOrphans(Set<UUID> confirmedGone) {
        if (confirmedGone == null || confirmedGone.isEmpty()) return 0;
        int released = 0;
        for (UUID gone : confirmedGone) released += releaseAll(gone);
        return released;
    }

    /** Scadenze: rimuove e restituisce le prenotazioni scadute (per log/debug). */
    public List<Reservation> purgeExpired(long now) {
        List<Reservation> expired = new ArrayList<>();
        reservations.removeIf(r -> {
            if (r.expiredAt(now)) { expired.add(r); return true; }
            return false;
        });
        // Task il cui lease e' scaduto senza progresso: torna aperto.
        for (Map.Entry<Long, Task> e : tasks.entrySet()) {
            Task t = e.getValue();
            if ((t.state() == TaskState.CLAIMED || t.state() == TaskState.IN_PROGRESS)
                    && t.claimExpiresTick() != NO_EXPIRY
                    && now >= t.claimExpiresTick()) {
                e.setValue(withState(t, TaskState.OPEN, null, -1L, ""));
                if (t.assignee() != null) {
                    release(ResourceKey.task(t.kind()), t.assignee());
                }
            }
        }
        return expired;
    }

    public boolean isHeldBy(ResourceKey resource, UUID owner, long now) {
        if (resource == null || owner == null) return false;
        purgeExpired(now);
        return reservations.stream().anyMatch(r -> r.resource().equals(resource)
                && r.owner().equals(owner));
    }

    /** Chi tiene la risorsa adesso (vuoto = libera). Per debug/dialoghi. */
    public List<UUID> holdersOf(ResourceKey resource, long now) {
        purgeExpired(now);
        List<UUID> out = new ArrayList<>();
        for (Reservation r : reservations) {
            if (r.resource().equals(resource)) out.add(r.owner());
        }
        return out;
    }

    /** Posti liberi sulla risorsa (capacita' - titolari vivi). */
    public int freeSlots(ResourceKey resource, long now) {
        if (resource == null) return 0;
        purgeExpired(now);
        int capacity = resource.defaultCapacity();
        int held = 0;
        for (Reservation r : reservations) {
            if (r.resource().equals(resource)) {
                held++;
                capacity = Math.max(capacity, r.capacity());
            }
        }
        return Math.max(0, capacity - held);
    }

    public List<Reservation> reservationsOf(UUID owner) {
        List<Reservation> out = new ArrayList<>();
        if (owner == null) return out;
        for (Reservation r : reservations) {
            if (r.owner().equals(owner)) out.add(r);
        }
        return out;
    }

    /** La prenotazione di un tipo per un NPC (es. il suo letto), o null. */
    public Reservation reservationOfKind(UUID owner, Kind kind, long now) {
        purgeExpired(now);
        for (Reservation r : reservations) {
            if (r.owner().equals(owner) && r.resource().kind() == kind) return r;
        }
        return null;
    }

    public int reservationCount() { return reservations.size(); }

    // ---------------------------------------------------------------
    // Task board
    // ---------------------------------------------------------------

    /**
     * Pubblica un lavoro. Dedupe: un solo task aperto/assegnato per
     * (kind, source) — gli standing orders rigenerano i deficit a ogni
     * audit senza duplicare la bacheca; se esiste gia', aggiorna
     * quantita'/priorita' al deficit corrente e lo restituisce.
     */
    public Task postTask(String kind, int priority, int quantity,
                         String source, long now) {
        if (kind == null || kind.isBlank() || quantity <= 0) return null;
        purgeExpired(now);
        String src = source == null ? "" : source;
        for (Map.Entry<Long, Task> e : tasks.entrySet()) {
            Task t = e.getValue();
            if (t.kind().equals(kind) && t.source().equals(src)
                    && t.state() != TaskState.DONE) {
                Task updated = new Task(t.id(), kind, priority,
                        Math.max(quantity, t.doneVerified()), t.doneVerified(),
                        t.state(), t.assignee(), t.createdTick(),
                        t.claimExpiresTick(), t.lastProgressTick(),
                        t.blockedReason(), t.retryAfterTick(), src);
                e.setValue(updated);
                return updated;
            }
        }
        if (tasks.size() >= MAX_TASKS) pruneDone();
        if (tasks.size() >= MAX_TASKS) return null;
        Task task = new Task(nextTaskId++, kind, priority, quantity, 0,
                TaskState.OPEN, null, now, NO_EXPIRY, now, "", 0L, src);
        tasks.put(task.id(), task);
        return task;
    }

    /**
     * Prende in carico un task: prenotazione esclusiva TASK + stato
     * CLAIMED con lease. Un NPC, un task alla volta (come campNeedKind).
     */
    public boolean claimTask(long taskId, UUID owner, long now) {
        Task t = tasks.get(taskId);
        if (t == null || owner == null) return false;
        purgeExpired(now);
        t = tasks.get(taskId);
        if (t == null || !t.claimableAt(now)) return false;
        if (taskOf(owner, now) != null) return false;
        ClaimResult result = claim(ResourceKey.task(t.kind()), owner, now);
        if (result != ClaimResult.GRANTED && result != ClaimResult.RENEWED) {
            return false;
        }
        tasks.put(taskId, new Task(t.id(), t.kind(), t.priority(), t.quantity(),
                t.doneVerified(), TaskState.CLAIMED, owner, t.createdTick(),
                now + LEASE_TASK_TICKS, now, "", 0L, t.source()));
        return true;
    }

    /**
     * Punteggio di idoneita' (contract-net semplificato, §5): ruolo
     * adatto domina, poi skill, poi vicinanza, carico penalizza.
     * Puro: il chiamante fornisce i fatti veri dell'NPC.
     */
    public static double suitability(boolean roleFits, double skill01,
                                     double distanceBlocks, int currentLoad) {
        double score = roleFits ? 100.0 : 0.0;
        score += 40.0 * Math.max(0.0, Math.min(1.0, skill01));
        score -= Math.min(60.0, Math.max(0.0, distanceBlocks) * 0.75);
        score -= 25.0 * Math.max(0, currentLoad);
        return score;
    }

    /** Task aperti prendibili, priorita' alta prima, poi i piu' vecchi. */
    public List<Task> openTasks(long now) {
        purgeExpired(now);
        List<Task> out = new ArrayList<>();
        for (Task t : tasks.values()) if (t.claimableAt(now)) out.add(t);
        out.sort(Comparator.comparingInt(Task::priority).reversed()
                .thenComparingLong(Task::createdTick));
        return out;
    }

    /** Il task che un NPC sta eseguendo, o null. */
    public Task taskOf(UUID owner, long now) {
        if (owner == null) return null;
        purgeExpired(now);
        for (Task t : tasks.values()) {
            if (owner.equals(t.assignee())
                    && (t.state() == TaskState.CLAIMED
                        || t.state() == TaskState.IN_PROGRESS)) {
                return t;
            }
        }
        return null;
    }

    /**
     * Progresso verificato: doneVerified = stock vero misurato adesso
     * (mai decrementa). Rinnova il lease: chi progredisce non scade.
     * A quantita' raggiunta il task si chiude DONE e libera la prenotazione.
     */
    public Task reportProgress(long taskId, UUID owner, int verifiedTotal, long now) {
        Task t = tasks.get(taskId);
        if (t == null || owner == null || !owner.equals(t.assignee())) return t;
        int done = Math.max(t.doneVerified(), Math.max(0, verifiedTotal));
        boolean complete = done >= t.quantity();
        Task updated = new Task(t.id(), t.kind(), t.priority(), t.quantity(),
                done, complete ? TaskState.DONE : TaskState.IN_PROGRESS,
                complete ? null : owner, t.createdTick(),
                complete ? NO_EXPIRY : now + LEASE_TASK_TICKS,
                now, "", 0L, t.source());
        tasks.put(taskId, updated);
        if (complete) release(ResourceKey.task(t.kind()), owner);
        else renew(ResourceKey.task(t.kind()), owner, now, LEASE_TASK_TICKS);
        return updated;
    }

    /**
     * Bloccato con motivo (es. "lana senza pecore ne' ferro"): memoria
     * negativa del campo fino a retryAfterTick, incaricato libero subito.
     * E' l'attuale retryAfterTick di CampNeed, ma con motivo leggibile.
     */
    public Task blockTask(long taskId, UUID owner, String reason,
                          long retryAfterTick, long now) {
        Task t = tasks.get(taskId);
        if (t == null || owner == null || !owner.equals(t.assignee())) return t;
        Task updated = new Task(t.id(), t.kind(), t.priority(), t.quantity(),
                t.doneVerified(), TaskState.BLOCKED, null, t.createdTick(),
                NO_EXPIRY, t.lastProgressTick(),
                reason == null ? "" : reason.substring(0, Math.min(96, reason.length())),
                Math.max(now, retryAfterTick), t.source());
        tasks.put(taskId, updated);
        release(ResourceKey.task(t.kind()), owner);
        return updated;
    }

    /** True se il tipo e' in memoria negativa (obiettivo da saltare). */
    public boolean kindOnCooldown(String kind, long now) {
        if (kind == null) return false;
        for (Task t : tasks.values()) {
            if (t.kind().equals(kind) && t.state() == TaskState.BLOCKED
                    && t.retryAfterTick() > now) return true;
        }
        return false;
    }

    /**
     * Quantita' gia' "in volo" per tipo: task assegnati non ancora
     * verificati. Gli standing orders la sottraggono dal deficit cosi'
     * due NPC non raccolgono entrambi per lo stesso buco.
     */
    public Map<String, Integer> inFlightByKind(long now) {
        purgeExpired(now);
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Task t : tasks.values()) {
            if (t.state() == TaskState.CLAIMED
                    || t.state() == TaskState.IN_PROGRESS) {
                out.merge(t.kind(), t.remaining(), Integer::sum);
            }
        }
        return out;
    }

    public List<Task> tasks() { return new ArrayList<>(tasks.values()); }
    public int taskCount() { return tasks.size(); }

    private void pruneDone() {
        tasks.values().removeIf(t -> t.state() == TaskState.DONE);
    }

    private static Task withState(Task t, TaskState state, UUID assignee,
                                  long claimExpiresTick, String blockedReason) {
        return new Task(t.id(), t.kind(), t.priority(), t.quantity(),
                t.doneVerified(), state, assignee, t.createdTick(),
                claimExpiresTick, t.lastProgressTick(), blockedReason,
                t.retryAfterTick(), t.source());
    }

    /** Riassunto debug una riga (per /npc debug camp). */
    public String summary(long now) {
        purgeExpired(now);
        long open = tasks.values().stream().filter(t -> t.claimableAt(now)).count();
        long active = tasks.values().stream().filter(t ->
                t.state() == TaskState.CLAIMED
                        || t.state() == TaskState.IN_PROGRESS).count();
        long blocked = tasks.values().stream()
                .filter(t -> t.state() == TaskState.BLOCKED).count();
        return "bacheca[prenotazioni=" + reservations.size()
                + " task aperti=" + open + " inCorso=" + active
                + " bloccati=" + blocked + "]";
    }

    // ---------------------------------------------------------------
    // Persistenza a primitivi (contratto BrainCodec/BrainNbt)
    // ---------------------------------------------------------------

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("v", 1);
        map.put("nextTaskId", nextTaskId);
        List<Object> res = new ArrayList<>();
        for (Reservation r : reservations) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", r.resource().kind().name());
            m.put("x", r.resource().x());
            m.put("y", r.resource().y());
            m.put("z", r.resource().z());
            m.put("detail", r.resource().detail());
            m.put("owner", r.owner().toString());
            m.put("claimed", r.claimedTick());
            m.put("expires", r.expiresTick());
            m.put("capacity", r.capacity());
            res.add(m);
        }
        map.put("reservations", res);
        List<Object> taskList = new ArrayList<>();
        for (Task t : tasks.values()) {
            if (t.state() == TaskState.DONE) continue; // fatto = storia, non stato
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.id());
            m.put("kind", t.kind());
            m.put("priority", t.priority());
            m.put("quantity", t.quantity());
            m.put("done", t.doneVerified());
            m.put("state", t.state().name());
            m.put("assignee", t.assignee() == null ? "" : t.assignee().toString());
            m.put("created", t.createdTick());
            m.put("claimExpires", t.claimExpiresTick());
            m.put("lastProgress", t.lastProgressTick());
            m.put("blockedReason", t.blockedReason());
            m.put("retryAfter", t.retryAfterTick());
            m.put("source", t.source());
            taskList.add(m);
        }
        map.put("tasks", taskList);
        return map;
    }

    /**
     * Ricostruisce da mappa (anche sporca/futura: salta e clampa).
     * Al reload i lease gia' scaduti rispetto a {@code now} cadono
     * subito; i task CLAIMED/IN_PROGRESS il cui lease e' scaduto
     * tornano OPEN (l'incaricato si riassegna o lo prende un altro:
     * mai incarico fantasma dopo un riavvio). I letti restano.
     */
    public static ReservationBoard fromMap(Map<String, Object> map, long now) {
        ReservationBoard board = new ReservationBoard();
        if (map == null) return board;
        board.nextTaskId = Math.max(1L, getLong(map, "nextTaskId", 1L));
        for (Map<String, Object> m : getMapList(map, "reservations")) {
            if (board.reservations.size() >= MAX_RESERVATIONS) break;
            Kind kind = parseKind(getString(m, "kind", ""));
            UUID owner = parseUuid(getString(m, "owner", ""));
            if (kind == null || owner == null) continue;
            ResourceKey key = new ResourceKey(kind, getInt(m, "x", 0),
                    getInt(m, "y", 0), getInt(m, "z", 0),
                    getString(m, "detail", ""));
            long expires = getLong(m, "expires", NO_EXPIRY);
            if (expires != NO_EXPIRY && now >= expires) continue;
            int capacity = Math.max(1, Math.min(8, getInt(m, "capacity", 1)));
            // Niente doppioni e niente sovra-capacita' da salvataggi manomessi.
            long holders = board.reservations.stream()
                    .filter(r -> r.resource().equals(key)).count();
            boolean duplicate = board.reservations.stream().anyMatch(r ->
                    r.resource().equals(key) && r.owner().equals(owner));
            if (duplicate || holders >= capacity) continue;
            board.reservations.add(new Reservation(key, owner,
                    Math.max(0L, getLong(m, "claimed", 0L)), expires, capacity));
        }
        for (Map<String, Object> m : getMapList(map, "tasks")) {
            if (board.tasks.size() >= MAX_TASKS) break;
            long id = getLong(m, "id", -1L);
            String kind = getString(m, "kind", "");
            int quantity = getInt(m, "quantity", 0);
            if (id <= 0 || kind.isBlank() || quantity <= 0
                    || board.tasks.containsKey(id)) continue;
            TaskState state = parseState(getString(m, "state", "OPEN"));
            UUID assignee = parseUuid(getString(m, "assignee", ""));
            long claimExpires = getLong(m, "claimExpires", NO_EXPIRY);
            if (state == TaskState.DONE) continue;
            if ((state == TaskState.CLAIMED || state == TaskState.IN_PROGRESS)
                    && (assignee == null
                        || (claimExpires != NO_EXPIRY && now >= claimExpires))) {
                state = TaskState.OPEN;
                assignee = null;
                claimExpires = NO_EXPIRY;
            }
            if (state == TaskState.OPEN || state == TaskState.BLOCKED) {
                assignee = null;
            }
            board.tasks.put(id, new Task(id, kind,
                    getInt(m, "priority", 0), quantity,
                    Math.max(0, Math.min(quantity, getInt(m, "done", 0))),
                    state, assignee,
                    Math.max(0L, getLong(m, "created", 0L)), claimExpires,
                    Math.max(0L, getLong(m, "lastProgress", 0L)),
                    getString(m, "blockedReason", ""),
                    Math.max(0L, getLong(m, "retryAfter", 0L)),
                    getString(m, "source", "")));
            board.nextTaskId = Math.max(board.nextTaskId, id + 1);
        }
        return board;
    }

    // --- Lettura difensiva primitivi (stesso contratto di BrainCodec) ---

    private static int getInt(Map<String, Object> map, String key, int fallback) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Number n ? n.intValue() : fallback;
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

    private static Kind parseKind(String name) {
        try { return Kind.valueOf(name); } catch (RuntimeException e) { return null; }
    }

    private static TaskState parseState(String name) {
        try { return TaskState.valueOf(name); }
        catch (RuntimeException e) { return TaskState.OPEN; }
    }

    private static UUID parseUuid(String text) {
        if (text == null || text.isBlank()) return null;
        try { return UUID.fromString(text); } catch (RuntimeException e) { return null; }
    }
}
