package it.alex.npclife.brain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Memoria episodica ed esperienziale limitata di un NPC.
 *
 * <p>Cinque magazzini con tetto duro e decadimento, come nel design
 * cervello Parte A §5/§8, ristretti all'ambito decisione/memoria:</p>
 * <ul>
 *   <li><b>Episodi</b>: solo eventi salienti (intensita' &ge;55 o
 *       tipi sempre memorabili). Una giornata normale produce 0-3
 *       episodi; il resto diventa aggregati, non diario infinito.
 *       Dedup entro un giorno vissuto: "mi ha attaccato di nuovo"
 *       rinforza invece di duplicare.</li>
 *   <li><b>Luoghi</b>: casa/letto/lavoro, risorse e cibo, acqua,
 *       pericoli, negozi, falo', grotte, portali, casa di familiari,
 *       punti di aiuto. Risorse trovate vuote si indeboliscono e
 *       alla seconda volta si dimenticano; pericoli decadono in
 *       pochi giorni; casa/letto fissati non decadono.</li>
 *   <li><b>Persone (aiuto/fiducia)</b>: chi ha aiutato, chi ha
 *       danneggiato, gratitudine, fiducia, rispetto, debiti. Non
 *       duplica {@code Affinity}/{@code FamilyData} esistenti, che
 *       restano proprietari di affinita' e parentela: qui sta lo
 *       strato esperienziale che alimenta le decisioni.</li>
 *   <li><b>Abilita'</b>: livello 0..100 per dominio, crescita con
 *       pratica/osservazione/mentore, ruggine lenta mai sotto il
 *       60% del picco.</li>
 *   <li><b>Preferenze/valori d'azione</b>: bandit contestuale
 *       leggero azione+contesto -&gt; rendimento atteso -1..1,
 *       aggiornato dagli esiti veri con tasso che cala coi tentativi.</li>
 * </ul>
 *
 * <p><b>Niente catch-up.</b> La memoria possiede un orologio di
 * giorni <em>vissuti</em> che avanza solo con
 * {@link #advanceLivedDays(double)} (delta clampato a un giorno per
 * chiamata, da invocare al controllo giornaliero sfalsato o a
 * frazioni a ogni pensiero). A chunk scaricato nulla decade,
 * nulla si consolida, nulla si impara: il tempo reale e il tempo
 * del mondo non entrano mai in questa classe.</p>
 *
 * <p><b>Serializzazione.</b> {@link #toMap()} produce solo mappe,
 * liste e primitivi (vedi {@link BrainCodec}); {@link #fromMap}
 * tollera dati assenti/sporchi e riapplica tetti e clamp.
 * I tetti di default seguono lo staging cervello
 * ({@code episodicMemoryCap=32}) e il design (luoghi 32, persone
 * 24, abilita' 12, valori d'azione 64); il conflitto 48 vs 24
 * episodi tra Parte A e Parte B va risolto in integrazione, qui e'
 * configurabile.</p>
 */
public final class ExperienceMemory {

    public enum EpisodeKind {
        HELPED_BY, HELPED_OTHER, HARMED_BY, BETRAYED_BY, ATTACKED, DANGER_SEEN,
        FOUND_RESOURCE, RESOURCE_EMPTY, TRADE_SUCCESS, TRADE_FAILURE,
        WORK_SUCCESS, WORK_FAILURE, GIFT_RECEIVED, GIFT_GIVEN, MEETING,
        BIRTH, DEATH, UNION, DISCOVERY, PROMISE_KEPT, PROMISE_BROKEN,
        TRAVEL_ARRIVED, LOST, CELEBRATION, PROJECT_DONE, PROJECT_ABANDONED;

        /** Tipi che entrano in memoria anche sotto soglia di intensita'. */
        public boolean alwaysMemorable() {
            return this == BIRTH || this == DEATH || this == UNION
                    || this == BETRAYED_BY || this == PROJECT_DONE;
        }
    }

    public enum PlaceKind {
        HOME, BED, WORK, RESOURCE, FOOD, WATER, DANGER, SHOP, CAMPFIRE,
        CAVE, PORTAL, FAMILY_HOME, HELP_POINT
    }

    /** Come si sa una cosa: le voci valgono meno dell'esperienza. */
    public enum Source { LIVED, OBSERVED, TAUGHT, TOLD }

    /** Come si impara: pratica, osservazione (bambini), mentore. */
    public enum LearningMode { PRACTICE, OBSERVED, MENTORED }

    /** Tetti duri, clampati a intervalli sensati. */
    public record Caps(int episodes, int places, int persons, int skills, int preferences) {
        public Caps {
            episodes = BrainCodec.clampInt(episodes, 8, 64);
            places = BrainCodec.clampInt(places, 8, 64);
            persons = BrainCodec.clampInt(persons, 4, 48);
            skills = BrainCodec.clampInt(skills, 4, 24);
            preferences = BrainCodec.clampInt(preferences, 8, 128);
        }
        public static Caps defaults() { return new Caps(32, 32, 24, 12, 64); }
    }

    public record Episode(EpisodeKind kind, double livedDay, String subjectKey,
                          int x, int y, int z, boolean hasPos, int detailCode,
                          double valence, double intensity, double strength,
                          Source source, int repetitions, boolean consolidated,
                          boolean permanent, int dimensionCode) {
    }

    public record Place(PlaceKind kind, int x, int y, int z, int detailCode,
                        double strength, double lastVisitDay, int successes,
                        int failures, int emptyCount, double danger,
                        double resourceEstimate, boolean pinned, String subjectKey,
                        int dimensionCode) {
    }

    public record Person(String subjectKey, double trust, double respect,
                         double gratitude, int helpReceived, int helpGiven,
                         int harmCount, int debt, double lastSeenDay,
                         int x, int y, int z, boolean hasPos,
                         boolean pinned, int relationCode) {
    }

    public record Skill(String skillKey, double level, double peakLevel,
                        int practiceCount, int successes, int failures,
                        double lastPracticedDay, double observedDay,
                        double observedGainToday) {
    }

    /**
     * Preferenza appresa azione+contesto.
     *
     * <p>{@code trials}/{@code successes}/{@code failures} sono conteggi
     * storici (debug/osservabilita'); {@code effectiveTrials} e' il
     * conteggio <em>efficace</em> che regola alpha: decade con la stessa
     * emivita del valore (21 giorni vissuti), cosi' un NPC anziano con
     * centinaia di prove vecchie non resta fossilizzato — se smette di
     * fare una cosa, la sua certezza su quella cosa svanisce e puo'
     * reimparare. Vedi {@link #ALPHA_FLOOR}.</p>
     */
    public record Preference(String actionKey, String contextKey, double value,
                             int trials, int successes, int failures,
                             double lastUsedDay, double effectiveTrials) {
        /** Costruttore compatibile (save/test precedenti): efficaci = storici. */
        public Preference(String actionKey, String contextKey, double value,
                          int trials, int successes, int failures,
                          double lastUsedDay) {
            this(actionKey, contextKey, value, trials, successes, failures,
                    lastUsedDay, Math.max(0, trials));
        }
    }

    /** Bias di memoria scomposto, pronto per una candidata. */
    public record MemoryBias(double total, double person, double place,
                             double danger, double skillFit, double preference) {
    }

    public record ConsolidationResult(int strengthened, int pruned) {
    }

    private static final double SALIENCE_THRESHOLD = 55.0;
    private static final double FORGET_STRENGTH = 0.08;

    /**
     * Pavimento del tasso di apprendimento delle preferenze (P0
     * anti-fossilizzazione, RICERCA_REWARD_PUNISHMENT): alpha cala coi
     * trials efficaci ma non scende mai sotto 0,035, quindi anche dopo
     * 500 prove un esito contrario muove ancora il valore in modo
     * visibile (~3,5% della distanza dal reward).
     */
    public static final double ALPHA_FLOOR = 0.035;
    /** Emivita (giorni vissuti) di valore e trials efficaci. */
    public static final double PREFERENCE_HALF_LIFE_DAYS = 21.0;
    /**
     * Tetto del contributo di preferenza in decisione, in punti utility:
     * {@code preferenceBias} resta in [-1,1] e DecisionEngine lo moltiplica
     * per 6, quindi mai oltre ±6 e mai sopra fasce/veti (il filtro fasce
     * avviene prima, nel componente cervello).
     */
    public static final double MAX_PREFERENCE_BIAS_POINTS = 6.0;

    private final Caps caps;
    private double livedDay;
    private final List<Episode> episodes = new ArrayList<>();
    private final List<Place> places = new ArrayList<>();
    private final Map<String, Person> persons = new LinkedHashMap<>();
    private final Map<String, Skill> skills = new LinkedHashMap<>();
    private final Map<String, Preference> preferences = new LinkedHashMap<>();

    public ExperienceMemory() {
        this(Caps.defaults());
    }

    public ExperienceMemory(Caps caps) {
        this.caps = caps == null ? Caps.defaults() : caps;
    }

    public Caps caps() { return caps; }
    public double livedDay() { return livedDay; }
    public int episodeCount() { return episodes.size(); }
    public int placeCount() { return places.size(); }
    public int personCount() { return persons.size(); }
    public int skillCount() { return skills.size(); }
    public int preferenceCount() { return preferences.size(); }
    public List<Episode> episodes() { return List.copyOf(episodes); }
    public List<Place> places() { return List.copyOf(places); }
    public List<Person> persons() { return List.copyOf(persons.values()); }
    public List<Skill> skills() { return List.copyOf(skills.values()); }
    public List<Preference> preferences() { return List.copyOf(preferences.values()); }

    // ---------- Tempo vissuto e decadimento ----------

    /**
     * Avanza i giorni vissuti e applica il decadimento. Delta
     * clampato a [0,1] giorno per chiamata: chiamare una volta al
     * giorno vissuto (controllo sfalsato esistente) o a frazioni a
     * ogni pensiero. Ritorna il delta applicato.
     */
    public double advanceLivedDays(double deltaDays) {
        double delta = BrainCodec.clamp(deltaDays, 0.0, 1.0, 0.0);
        if (delta <= 0) return 0.0;
        livedDay += delta;
        decayEpisodes(delta);
        decayPlaces(delta);
        decayPersons(delta);
        decaySkills(delta);
        decayPreferences(delta);
        return delta;
    }

    private void decayEpisodes(double delta) {
        for (int i = episodes.size() - 1; i >= 0; i--) {
            Episode e = episodes.get(i);
            double halfLife = episodeHalfLife(e);
            double strength = e.strength() * Math.pow(0.5, delta / halfLife);
            if (e.permanent()) strength = Math.max(0.5, strength);
            if (strength < FORGET_STRENGTH && !e.permanent()) {
                episodes.remove(i);
            } else {
                episodes.set(i, copyEpisode(e, strength, e.consolidated()));
            }
        }
    }

    private static double episodeHalfLife(Episode e) {
        double base = e.intensity() >= 70 ? 30.0 : e.intensity() >= 55 ? 12.0 : 5.0;
        double sourceFactor = switch (e.source()) {
            case LIVED -> 1.0;
            case OBSERVED -> 0.8;
            case TAUGHT -> 0.9;
            case TOLD -> 0.6;
        };
        return base * sourceFactor * (0.7 + Math.min(4, e.repetitions()) * 0.15);
    }

    private void decayPlaces(double delta) {
        for (int i = places.size() - 1; i >= 0; i--) {
            Place p = places.get(i);
            if (p.pinned()) continue;
            double halfLife = switch (p.kind()) {
                case HOME, BED -> Double.POSITIVE_INFINITY;
                case DANGER -> 4.0;
                case RESOURCE, FOOD, WATER -> 7.0;
                case WORK, SHOP, HELP_POINT -> 14.0;
                case CAVE, PORTAL -> 21.0;
                case CAMPFIRE, FAMILY_HOME -> 30.0;
            };
            double strength = Double.isInfinite(halfLife) ? p.strength()
                    : p.strength() * Math.pow(0.5, delta / halfLife);
            double danger = p.danger() * Math.pow(0.5, delta / 3.0);
            if (strength < FORGET_STRENGTH
                    || (p.kind() == PlaceKind.DANGER && danger < 0.05 && strength < 0.2)) {
                places.remove(i);
            } else {
                places.set(i, new Place(p.kind(), p.x(), p.y(), p.z(), p.detailCode(),
                        strength, p.lastVisitDay(), p.successes(), p.failures(),
                        p.emptyCount(), danger, p.resourceEstimate(), p.pinned(),
                        p.subjectKey(), p.dimensionCode()));
            }
        }
    }

    private void decayPersons(double delta) {
        for (Map.Entry<String, Person> entry : new ArrayList<>(persons.entrySet())) {
            Person p = entry.getValue();
            double rate = p.pinned() ? 0.5 : 1.0;
            double gratitude = p.gratitude() * Math.pow(0.5, delta * rate / 10.0);
            double trust = 50.0 + (p.trust() - 50.0) * Math.pow(0.5, delta * rate / 60.0);
            double respect = 50.0 + (p.respect() - 50.0) * Math.pow(0.5, delta / 90.0);
            Person decayed = new Person(p.subjectKey(), trust, respect, gratitude,
                    p.helpReceived(), p.helpGiven(), p.harmCount(), p.debt(),
                    p.lastSeenDay(), p.x(), p.y(), p.z(), p.hasPos(), p.pinned(),
                    p.relationCode());
            boolean forgettable = !p.pinned() && p.debt() == 0
                    && Math.abs(gratitude) < 2.0 && Math.abs(trust - 50.0) < 3.0
                    && livedDay - p.lastSeenDay() > 30.0;
            if (forgettable) persons.remove(entry.getKey());
            else persons.put(entry.getKey(), decayed);
        }
    }

    private void decaySkills(double delta) {
        for (Map.Entry<String, Skill> entry : skills.entrySet()) {
            Skill s = entry.getValue();
            if (livedDay - s.lastPracticedDay() <= 14.0) continue;
            double floor = s.peakLevel() * 0.6;
            double level = Math.max(floor, s.level() - delta / 7.0);
            if (level != s.level()) {
                entry.setValue(new Skill(s.skillKey(), level, s.peakLevel(),
                        s.practiceCount(), s.successes(), s.failures(),
                        s.lastPracticedDay(), s.observedDay(), s.observedGainToday()));
            }
        }
    }

    private void decayPreferences(double delta) {
        // Valore E trials efficaci decadono insieme (emivita 21 giorni
        // vissuti): prima i trials storici non calavano mai, alpha
        // tendeva a ~0,015 a 500 prove e l'anziano non reimparava.
        // I conteggi storici restano per debug, non regolano alpha.
        double factor = Math.pow(0.5, delta / PREFERENCE_HALF_LIFE_DAYS);
        preferences.values().removeIf(p -> Math.abs(p.value() * factor) < 0.02
                && livedDay - p.lastUsedDay() > 30.0);
        for (Map.Entry<String, Preference> entry : preferences.entrySet()) {
            Preference p = entry.getValue();
            entry.setValue(new Preference(p.actionKey(), p.contextKey(),
                    p.value() * factor,
                    p.trials(), p.successes(), p.failures(), p.lastUsedDay(),
                    Math.max(0.0, p.effectiveTrials() * factor)));
        }
    }

    /**
     * Consolidamento nel sonno (design §5.5): gli episodi recenti
     * non ancora consolidati si rafforzano in proporzione alla
     * qualita' del sonno, i ricordi sotto soglia si potano. Ripetere
     * il sonno non rafforza all'infinito: il flag consolidated e il
     * tetto 1 lo impediscono. Sonno interrotto = qualita' bassa.
     */
    public ConsolidationResult consolidateOnSleep(double sleepQuality) {
        double quality = BrainCodec.clamp01(sleepQuality);
        int strengthened = 0;
        int pruned = 0;
        for (int i = episodes.size() - 1; i >= 0; i--) {
            Episode e = episodes.get(i);
            if (e.strength() < FORGET_STRENGTH && !e.permanent()) {
                episodes.remove(i);
                pruned++;
                continue;
            }
            if (!e.consolidated() && livedDay - e.livedDay() <= 1.5 && quality > 0) {
                double strength = Math.min(1.0,
                        e.strength() + (1.0 - e.strength()) * 0.18 * quality);
                episodes.set(i, copyEpisode(e, strength, true));
                strengthened++;
            }
        }
        return new ConsolidationResult(strengthened, pruned);
    }

    /** Episodio forte recente per sogni/racconti, o null. */
    public Episode strongestRecentEpisode(double withinDays) {
        Episode best = null;
        for (Episode e : episodes) {
            if (livedDay - e.livedDay() > withinDays) continue;
            if (best == null || e.strength() * e.intensity()
                    > best.strength() * best.intensity()) {
                best = e;
            }
        }
        return best;
    }

    // ---------- Registrazione esperienze ----------

    /**
     * Registra un episodio se saliente. Ritorna true se conservato
     * (o rinforzato per dedup). Sotto soglia ritorna false: l'evento
     * deve comunque aggiornare luoghi/persone/abilita' tramite i
     * metodi dedicati, ma non diventa un ricordo narrativo.
     */
    public boolean recordEpisode(EpisodeKind kind, String subjectKey,
                                 int x, int y, int z, boolean hasPos, int detailCode,
                                 double valence, double intensity, Source source) {
        return recordEpisode(kind, subjectKey, x, y, z, hasPos, detailCode, 0,
                valence, intensity, source);
    }

    /** Come sopra, con codice dimensione (0=overworld, -1=nether, 1=end, o id custom). */
    public boolean recordEpisode(EpisodeKind kind, String subjectKey,
                                 int x, int y, int z, boolean hasPos, int detailCode,
                                 int dimensionCode,
                                 double valence, double intensity, Source source) {
        EpisodeKind k = kind == null ? EpisodeKind.MEETING : kind;
        double inten = BrainCodec.clamp(intensity, 0, 100, 0);
        if (inten < SALIENCE_THRESHOLD && !k.alwaysMemorable()) return false;
        String subject = BrainCodec.sanitize(subjectKey, 64);
        Source src = source == null ? Source.LIVED : source;
        double val = BrainCodec.clamp(valence, -100, 100, 0);

        for (int i = 0; i < episodes.size(); i++) {
            Episode e = episodes.get(i);
            boolean samePlace = e.dimensionCode() == dimensionCode
                    && ((!e.hasPos() && !hasPos)
                    || (e.hasPos() && hasPos && distSqr(e.x(), e.z(), x, z) <= 16));
            if (e.kind() == k && e.subjectKey().equals(subject) && samePlace
                    && livedDay - e.livedDay() <= 1.0) {
                double strength = Math.min(1.0, e.strength() + 0.15);
                double mergedValence = (e.valence() * e.repetitions() + val)
                        / (e.repetitions() + 1.0);
                episodes.set(i, new Episode(k, livedDay, subject, x, y, z, hasPos,
                        detailCode, mergedValence, Math.max(e.intensity(), inten),
                        strength, src, e.repetitions() + 1, false,
                        e.permanent() || isPermanent(k, inten), dimensionCode));
                return true;
            }
        }

        double strength = BrainCodec.clamp01(0.35 + inten / 200.0
                + switch (src) {
                    case LIVED -> 0.1;
                    case OBSERVED -> 0.0;
                    case TAUGHT -> 0.02;
                    case TOLD -> -0.15;
                });
        Episode fresh = new Episode(k, livedDay, subject, x, y, z, hasPos, detailCode,
                val, inten, strength, src, 1, false, isPermanent(k, inten), dimensionCode);
        if (episodes.size() >= caps.episodes()) {
            int weakest = weakestEpisodeIndex();
            if (weakest >= 0 && retention(fresh) <= retention(episodes.get(weakest))) {
                return false;
            }
            if (weakest >= 0) episodes.remove(weakest);
        }
        episodes.add(fresh);
        return true;
    }

    private static boolean isPermanent(EpisodeKind kind, double intensity) {
        return intensity >= 90 && (kind == EpisodeKind.BIRTH || kind == EpisodeKind.DEATH
                || kind == EpisodeKind.UNION);
    }

    private double retention(Episode e) {
        double ageDays = Math.max(0.0, livedDay - e.livedDay());
        return e.strength() * (0.5 + e.intensity() / 100.0)
                * Math.pow(0.5, ageDays / 30.0)
                * (e.permanent() ? 10.0 : 1.0);
    }

    private int weakestEpisodeIndex() {
        int weakest = -1;
        double weakestScore = Double.MAX_VALUE;
        for (int i = 0; i < episodes.size(); i++) {
            if (episodes.get(i).permanent()) continue;
            double score = retention(episodes.get(i));
            if (score < weakestScore) {
                weakestScore = score;
                weakest = i;
            }
        }
        if (weakest < 0 && !episodes.isEmpty()) {
            // Tutti permanenti: il tetto resta duro, cade il piu' debole.
            weakest = 0;
            for (int i = 1; i < episodes.size(); i++) {
                if (retention(episodes.get(i)) < retention(episodes.get(weakest))) weakest = i;
            }
        }
        return weakest;
    }

    /**
     * Ricorda/aggiorna un luogo. Luoghi vicini dello stesso tipo e
     * dettaglio si fondono (raggio 3 blocchi). Casa/letto sono
     * fissati di default. Ritorna il luogo risultante, o null se il
     * tetto lo ha respinto perche' troppo debole.
     */
    public Place rememberPlace(PlaceKind kind, int x, int y, int z, int detailCode,
                               boolean success, double danger, double resourceEstimate,
                               String subjectKey) {
        return rememberPlace(kind, x, y, z, detailCode, 0, success, danger,
                resourceEstimate, subjectKey);
    }

    /** Come sopra, con codice dimensione: stesse coordinate in dimensioni
     *  diverse sono luoghi diversi e non si fondono mai. */
    public Place rememberPlace(PlaceKind kind, int x, int y, int z, int detailCode,
                               int dimensionCode,
                               boolean success, double danger, double resourceEstimate,
                               String subjectKey) {
        PlaceKind k = kind == null ? PlaceKind.RESOURCE : kind;
        String subject = BrainCodec.sanitize(subjectKey, 64);
        for (int i = 0; i < places.size(); i++) {
            Place p = places.get(i);
            if (p.kind() == k && p.detailCode() == detailCode
                    && p.dimensionCode() == dimensionCode
                    && distSqr(p.x(), p.z(), x, z) <= 9) {
                Place updated = new Place(k, x, y, z, detailCode,
                        success ? Math.min(1.0, p.strength() + 0.25)
                                : Math.max(0.0, p.strength() * 0.6),
                        livedDay,
                        p.successes() + (success ? 1 : 0),
                        p.failures() + (success ? 0 : 1),
                        success ? 0 : p.emptyCount(),
                        Math.max(p.danger() * 0.7, BrainCodec.clamp01(danger)),
                        success ? BrainCodec.clamp(resourceEstimate, 0, 100000, 0)
                                : p.resourceEstimate(),
                        p.pinned() || k == PlaceKind.HOME || k == PlaceKind.BED,
                        subject.isEmpty() ? p.subjectKey() : subject, dimensionCode);
                places.set(i, updated);
                return updated;
            }
        }
        Place fresh = new Place(k, x, y, z, detailCode, success ? 0.7 : 0.35,
                livedDay, success ? 1 : 0, success ? 0 : 1, 0,
                BrainCodec.clamp01(danger),
                BrainCodec.clamp(resourceEstimate, 0, 100000, 0),
                k == PlaceKind.HOME || k == PlaceKind.BED, subject, dimensionCode);
        if (places.size() >= caps.places()) {
            int weakest = weakestPlaceIndex();
            if (weakest < 0) return null;
            if (placeRetention(fresh) <= placeRetention(places.get(weakest))) return null;
            places.remove(weakest);
        }
        places.add(fresh);
        return fresh;
    }

    /**
     * Risorsa trovata vuota: forza dimezzata, alla seconda volta il
     * luogo si dimentica (design §5.4). Ritorna true se cancellato.
     */
    public boolean markPlaceEmpty(PlaceKind kind, int x, int z, int detailCode) {
        return markPlaceEmpty(kind, x, z, detailCode, 0);
    }

    public boolean markPlaceEmpty(PlaceKind kind, int x, int z, int detailCode,
                                  int dimensionCode) {
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < places.size(); i++) {
            Place p = places.get(i);
            if (p.kind() != kind || p.detailCode() != detailCode
                    || p.dimensionCode() != dimensionCode || p.pinned()) continue;
            double d = distSqr(p.x(), p.z(), x, z);
            if (d < bestDist && d <= 64) {
                bestDist = d;
                best = i;
            }
        }
        if (best < 0) return false;
        Place p = places.get(best);
        int empty = p.emptyCount() + 1;
        if (empty >= 2) {
            places.remove(best);
            return true;
        }
        places.set(best, new Place(p.kind(), p.x(), p.y(), p.z(), p.detailCode(),
                p.strength() * 0.5, livedDay, p.successes(), p.failures() + 1,
                empty, p.danger(), 0.0, p.pinned(), p.subjectKey(), p.dimensionCode()));
        return false;
    }

    private double placeRetention(Place p) {
        double ageDays = Math.max(0.0, livedDay - p.lastVisitDay());
        return p.strength() * (1.0 + p.danger()) * Math.pow(0.5, ageDays / 30.0)
                * (p.pinned() ? 100.0 : 1.0);
    }

    private int weakestPlaceIndex() {
        int weakest = -1;
        double weakestScore = Double.MAX_VALUE;
        for (int i = 0; i < places.size(); i++) {
            if (places.get(i).pinned()) continue;
            double score = placeRetention(places.get(i));
            if (score < weakestScore) {
                weakestScore = score;
                weakest = i;
            }
        }
        return weakest;
    }

    /**
     * Pericolo vissuto/osservato in un punto: luogo di pericolo,
     * episodi se grave, e contaminazione dei luoghi noti vicini
     * (il bosco delle bacche diventa "bosco dove mi hanno attaccato").
     */
    public void recordDanger(int x, int y, int z, double severity,
                             String subjectKey, int detailCode, boolean attacked) {
        recordDanger(x, y, z, severity, subjectKey, detailCode, attacked, 0);
    }

    public void recordDanger(int x, int y, int z, double severity,
                             String subjectKey, int detailCode, boolean attacked,
                             int dimensionCode) {
        double sev = BrainCodec.clamp01(severity);
        rememberPlace(PlaceKind.DANGER, x, y, z, detailCode, dimensionCode,
                true, sev, 0, subjectKey);
        for (int i = 0; i < places.size(); i++) {
            Place p = places.get(i);
            if (p.kind() != PlaceKind.DANGER && p.dimensionCode() == dimensionCode
                    && distSqr(p.x(), p.z(), x, z) <= 64) {
                places.set(i, new Place(p.kind(), p.x(), p.y(), p.z(), p.detailCode(),
                        p.strength(), p.lastVisitDay(), p.successes(), p.failures(),
                        p.emptyCount(), Math.max(p.danger(), sev * 0.8),
                        p.resourceEstimate(), p.pinned(), p.subjectKey(),
                        p.dimensionCode()));
            }
        }
        recordEpisode(attacked ? EpisodeKind.ATTACKED : EpisodeKind.DANGER_SEEN,
                subjectKey, x, y, z, true, detailCode, dimensionCode,
                -40.0 - sev * 60.0, 40.0 + sev * 60.0, Source.LIVED);
    }

    /**
     * Aiuto ricevuto o dato: fiducia/gratitudine si muovono su fatti
     * verificabili, con saturazione. {@code magnitude} 0..100
     * (pane condiviso piccolo, salvataggio enorme).
     */
    public Person recordHelp(String subjectKey, boolean received, double magnitude,
                             int x, int y, int z, boolean hasPos,
                             boolean pinnedFamily, int relationCode) {
        double mag = BrainCodec.clamp(magnitude, 0, 100, 0);
        Person p = personOrCreate(subjectKey, mag);
        if (p == null) return null;
        double saturation = 1.0 - Math.abs(p.gratitude()) / 150.0;
        double gratitude = received
                ? BrainCodec.clamp(p.gratitude() + mag * 0.6 * saturation, -100, 100, 0)
                : BrainCodec.clamp(p.gratitude() + mag * 0.15, -100, 100, 0);
        double trust = received
                ? BrainCodec.clamp(p.trust() + mag * 0.12, 0, 100, 50)
                : p.trust();
        Person updated = new Person(p.subjectKey(), trust, p.respect(), gratitude,
                p.helpReceived() + (received ? 1 : 0),
                p.helpGiven() + (received ? 0 : 1),
                p.harmCount(), p.debt(), livedDay, x, y, z, hasPos,
                p.pinned() || pinnedFamily,
                relationCode != 0 ? relationCode : p.relationCode());
        persons.put(updated.subjectKey(), updated);
        recordEpisode(received ? EpisodeKind.HELPED_BY : EpisodeKind.HELPED_OTHER,
                subjectKey, x, y, z, hasPos, 0, received ? mag : mag * 0.5,
                mag, Source.LIVED);
        return updated;
    }

    /** Danno/tradimento subito: fiducia crolla piu' in fretta di quanto sale. */
    public Person recordHarm(String subjectKey, double magnitude, boolean betrayal,
                             int x, int y, int z, boolean hasPos) {
        double mag = BrainCodec.clamp(magnitude, 0, 100, 0);
        Person p = personOrCreate(subjectKey, mag);
        if (p == null) return null;
        Person updated = new Person(p.subjectKey(),
                BrainCodec.clamp(p.trust() - mag * (betrayal ? 0.35 : 0.2), 0, 100, 50),
                p.respect(),
                BrainCodec.clamp(p.gratitude() - mag * (betrayal ? 0.95 : 0.7),
                        -100, 100, 0),
                p.helpReceived(), p.helpGiven(), p.harmCount() + 1, p.debt(),
                livedDay, x, y, z, hasPos, p.pinned(), p.relationCode());
        persons.put(updated.subjectKey(), updated);
        recordEpisode(betrayal ? EpisodeKind.BETRAYED_BY : EpisodeKind.HARMED_BY,
                subjectKey, x, y, z, hasPos, 0, -mag, Math.max(mag, betrayal ? 70 : 0),
                Source.LIVED);
        return updated;
    }

    /** Debito verso/da una persona (smeraldi: + mi deve, - gli devo). */
    public Person recordDebt(String subjectKey, int deltaEmeralds, boolean pinnedFamily) {
        Person p = personOrCreate(subjectKey, Math.abs(deltaEmeralds));
        if (p == null) return null;
        Person updated = new Person(p.subjectKey(), p.trust(), p.respect(), p.gratitude(),
                p.helpReceived(), p.helpGiven(), p.harmCount(),
                BrainCodec.clampInt(p.debt() + deltaEmeralds, -100000, 100000),
                livedDay, p.x(), p.y(), p.z(), p.hasPos(),
                p.pinned() || pinnedFamily, p.relationCode());
        persons.put(updated.subjectKey(), updated);
        return updated;
    }

    private Person personOrCreate(String subjectKey, double incomingWeight) {
        String key = BrainCodec.sanitize(subjectKey, 64);
        if (key.isEmpty()) return null;
        Person existing = persons.get(key);
        if (existing != null) return existing;
        if (persons.size() >= caps.persons()) {
            String weakestKey = null;
            double weakestScore = Double.MAX_VALUE;
            for (Person p : persons.values()) {
                if (p.pinned() || p.debt() != 0) continue;
                double score = personRetention(p);
                if (score < weakestScore) {
                    weakestScore = score;
                    weakestKey = p.subjectKey();
                }
            }
            if (weakestKey == null) return null;
            if (incomingWeight <= weakestScore) return null;
            persons.remove(weakestKey);
        }
        Person fresh = new Person(key, 50, 50, 0, 0, 0, 0, 0, livedDay,
                0, 0, 0, false, false, 0);
        persons.put(key, fresh);
        return fresh;
    }

    private double personRetention(Person p) {
        double ageDays = Math.max(0.0, livedDay - p.lastSeenDay());
        return Math.abs(p.gratitude()) + Math.abs(p.trust() - 50.0)
                + (p.helpReceived() + p.helpGiven()) * 5.0
                - ageDays * 0.5;
    }

    /**
     * Dominio di abilita' per un'azione reale, invece del generico
     * {@code "survival"} in cui prima finiva tutto (aliasing invisibile:
     * costruire case rendeva "bravi a sopravvivere" quanto scappare dal
     * fuoco). Domini volutamente pochi e larghi — con {@code work} e
     * {@code nuoto} gia' esistenti sono 10, dentro il tetto skill (12)
     * anche contando un eventuale {@code survival} legacy nei save.
     * Azione ignota -&gt; {@code "survival"} (comportamento precedente).
     *
     * <p>Chiavi azione/contesto sono quelle davvero scritte oggi da
     * NpcEntity/NpcBrainComponent (move, avoid, build, gather, craft,
     * store, cook, hunt, harvest, milk, fight, trade, gift, role,
     * swim/boat, work).</p>
     */
    public static String skillDomainFor(String actionKey, String contextKey) {
        String action = BrainCodec.sanitize(actionKey, 48).toLowerCase(Locale.ROOT);
        String context = BrainCodec.sanitize(contextKey, 48).toLowerCase(Locale.ROOT);
        return switch (action) {
            case "build" -> "costruzione";
            case "craft" -> "artigianato";
            case "cook", "hunt", "harvest", "milk" -> "cibo";
            case "gather" -> switch (context) {
                case "stone", "pietra", "ferro" -> "miniera";
                case "cibo" -> "cibo";
                default -> "raccolta"; // log, legno, lana, costruzione...
            };
            case "move", "avoid" -> "movimento";
            case "fight" -> "difesa";
            case "trade", "gift", "role" -> "sociale";
            case "swim", "boat" -> "nuoto";
            case "work", "store" -> "work";
            default -> "survival";
        };
    }

    /**
     * Risolve la skill da allenare: una skill specifica dichiarata dal
     * chiamante (es. {@code nuoto}) resta; gli alias generici legacy
     * {@code survival}/{@code work} vengono risolti nel dominio vero
     * dell'azione, cosi' nessun chiamante puo' piu' riversare tutto
     * nello stesso secchio per distrazione. {@code work|day} resta
     * {@code work}: e' il dominio generico del lavoro, non un alias.
     */
    static String resolveSkillKey(String actionKey, String contextKey, String skillKey) {
        String skill = BrainCodec.sanitize(skillKey, 48);
        if (skill.isEmpty()) return skill;
        String lower = skill.toLowerCase(Locale.ROOT);
        if (lower.equals("survival") || lower.equals("work")) {
            return skillDomainFor(actionKey, contextKey);
        }
        return skill;
    }

    /** Alpha del prossimo aggiornamento per una chiave (osservabilita'/test). */
    public double learningRateFor(String actionKey, String contextKey, int intelligence) {
        Preference p = preferences.get(BrainCodec.sanitize(actionKey, 48)
                + "|" + BrainCodec.sanitize(contextKey, 48));
        return alphaFor(p == null ? 0.0 : p.effectiveTrials(), intelligence);
    }

    /** Trials efficaci (decadenti) di una chiave; 0 se mai vista. */
    public double effectiveTrialsFor(String actionKey, String contextKey) {
        Preference p = preferences.get(BrainCodec.sanitize(actionKey, 48)
                + "|" + BrainCodec.sanitize(contextKey, 48));
        return p == null ? 0.0 : p.effectiveTrials();
    }

    static double alphaFor(double effectiveTrials, int intelligence) {
        int intel = BrainCodec.clampInt(intelligence, 0, 100);
        double eff = Double.isFinite(effectiveTrials)
                ? Math.max(0.0, effectiveTrials) : 0.0;
        double alpha = 0.15 * (0.6 + intel / 100.0) / (1.0 + eff * 0.02);
        // Pavimento anti-fossilizzazione: mai sotto ALPHA_FLOOR.
        return Math.max(ALPHA_FLOOR, alpha);
    }

    /**
     * Esito di un'azione: aggiorna preferenza contestuale e, se
     * dichiarato, abilita'. {@code reward} -1..1 normalizzato dal
     * chiamante (bisogni soddisfatti + oggetti - tempo/rischio).
     * Osservazione con tetto giornaliero anti-farm; mentore x1,8;
     * interesse infantile x1,3; genio nel dominio x2,2 (design §8.2).
     *
     * <p><b>Segno (bug P0).</b> Un fallimento non puo' mai ricevere
     * reward positivo: se {@code success == false} e il chiamante passa
     * una magnitudine positiva (come facevano gather +0,4 e work +0,35),
     * qui diventa negativa. Un successo con reward negativo resta
     * possibile (successo costoso: P1 reward da effetto verificato puo'
     * essere netto negativo pur riuscendo).</p>
     */
    public void recordOutcome(String actionKey, String contextKey, String skillKey,
                              boolean success, double reward, LearningMode mode,
                              int intelligence, boolean childhoodInterest,
                              boolean geniusDomain) {
        String action = BrainCodec.sanitize(actionKey, 48);
        String context = BrainCodec.sanitize(contextKey, 48);
        LearningMode learning = mode == null ? LearningMode.PRACTICE : mode;
        int intel = BrainCodec.clampInt(intelligence, 0, 100);
        double signedReward = BrainCodec.clamp(reward, -1, 1, 0);
        if (!success && signedReward > 0) signedReward = -signedReward;
        if (!action.isEmpty()) {
            String key = action + "|" + context;
            Preference old = preferences.get(key);
            if (old == null && preferences.size() >= caps.preferences()) {
                evictWeakestPreference();
                old = preferences.get(key);
            }
            double value = old == null ? 0.0 : old.value();
            int trials = old == null ? 0 : old.trials();
            double effective = old == null ? 0.0 : old.effectiveTrials();
            double alpha = alphaFor(effective, intel);
            value = BrainCodec.clamp(
                    value + alpha * (signedReward - value), -1, 1, 0);
            preferences.put(key, new Preference(action, context, value, trials + 1,
                    (old == null ? 0 : old.successes()) + (success ? 1 : 0),
                    (old == null ? 0 : old.failures()) + (success ? 0 : 1),
                    livedDay, effective + 1.0));
        }
        String skill = resolveSkillKey(action, context, skillKey);
        if (skill.isEmpty()) return;
        Skill old = skills.get(skill);
        if (old == null && skills.size() >= caps.skills()) {
            evictWeakestSkill();
            old = skills.get(skill);
        }
        double level = old == null ? 0.0 : old.level();
        double modeFactor = switch (learning) {
            case PRACTICE -> 1.0;
            case OBSERVED -> 0.4;
            case MENTORED -> 1.8;
        };
        double gain = (success ? 1.6 : 0.5) * (1.0 - level / 130.0)
                * (0.7 + intel / 100.0) * modeFactor
                * (childhoodInterest ? 1.3 : 1.0)
                * (geniusDomain ? 2.2 : 1.0);
        double observedDay = old == null ? -1 : old.observedDay();
        double observedGain = old == null ? 0 : old.observedGainToday();
        if (learning == LearningMode.OBSERVED) {
            if (Math.floor(livedDay) != Math.floor(observedDay)) {
                observedDay = livedDay;
                observedGain = 0;
            }
            double allowed = Math.max(0.0, 1.5 - observedGain);
            gain = Math.min(gain, allowed);
            observedGain += gain;
        }
        double newLevel = BrainCodec.clamp(level + gain, 0, 100, 0);
        skills.put(skill, new Skill(skill, newLevel,
                Math.max(old == null ? 0 : old.peakLevel(), newLevel),
                (old == null ? 0 : old.practiceCount()) + 1,
                (old == null ? 0 : old.successes()) + (success ? 1 : 0),
                (old == null ? 0 : old.failures()) + (success ? 0 : 1),
                livedDay, observedDay, observedGain));
    }

    private void evictWeakestPreference() {
        String weakestKey = null;
        double weakestScore = Double.MAX_VALUE;
        for (Map.Entry<String, Preference> e : preferences.entrySet()) {
            Preference p = e.getValue();
            // Trials efficaci, non storici: una preferenza antica e
            // mai piu' usata non deve occupare il tetto per sempre.
            double score = Math.abs(p.value()) * 10.0
                    + Math.min(20.0, p.effectiveTrials())
                    - Math.max(0.0, livedDay - p.lastUsedDay()) * 0.2;
            if (score < weakestScore) {
                weakestScore = score;
                weakestKey = e.getKey();
            }
        }
        if (weakestKey != null) preferences.remove(weakestKey);
    }

    private void evictWeakestSkill() {
        String weakestKey = null;
        double weakestScore = Double.MAX_VALUE;
        for (Skill s : skills.values()) {
            double score = s.level() + s.practiceCount() * 0.5;
            if (score < weakestScore) {
                weakestScore = score;
                weakestKey = s.skillKey();
            }
        }
        if (weakestKey != null) skills.remove(weakestKey);
    }

    // ---------- Query per le decisioni ----------

    /** Sentimento episodico verso un soggetto, -1..1. */
    public double feelingAbout(String subjectKey) {
        String key = BrainCodec.sanitize(subjectKey, 64);
        double sum = 0, weight = 0;
        for (Episode e : episodes) {
            if (!e.subjectKey().equals(key)) continue;
            // Asimmetria umana: tradimenti e danni pesano piu' degli
            // aiuti a parita' di intensita' (la fiducia cade in fretta).
            double kindWeight = switch (e.kind()) {
                case BETRAYED_BY -> 2.0;
                case HARMED_BY, ATTACKED, DEATH -> 1.5;
                default -> 1.0;
            };
            double w = e.strength() * (e.intensity() / 100.0) * kindWeight;
            sum += (e.valence() / 100.0) * w;
            weight += w;
        }
        return weight == 0 ? 0.0 : BrainCodec.clamp(sum / weight, -1, 1, 0);
    }

    public boolean knowsPerson(String subjectKey) {
        return persons.containsKey(BrainCodec.sanitize(subjectKey, 64));
    }

    /** Fiducia 0..100; sconosciuto = neutro 50 (vedi knowsPerson). */
    public double trustOf(String subjectKey) {
        Person p = persons.get(BrainCodec.sanitize(subjectKey, 64));
        return p == null ? 50.0 : p.trust();
    }

    public double gratitudeOf(String subjectKey) {
        Person p = persons.get(BrainCodec.sanitize(subjectKey, 64));
        return p == null ? 0.0 : p.gratitude();
    }

    /** Aiuti ricevuti meno dati: positivo = in debito morale. */
    public int helpBalance(String subjectKey) {
        Person p = persons.get(BrainCodec.sanitize(subjectKey, 64));
        return p == null ? 0 : p.helpReceived() - p.helpGiven();
    }

    public double skillLevel(String skillKey) {
        Skill s = skills.get(BrainCodec.sanitize(skillKey, 48));
        return s == null ? 0.0 : s.level();
    }

    /** Moltiplicatore velocita'/qualita': maestro ~1,36x (design §8.2). */
    public double skillEfficiency(String skillKey) {
        return 1.0 + skillLevel(skillKey) * 0.004;
    }

    public double preferenceFor(String actionKey, String contextKey) {
        Preference p = preferences.get(BrainCodec.sanitize(actionKey, 48)
                + "|" + BrainCodec.sanitize(contextKey, 48));
        return p == null ? 0.0 : p.value();
    }

    /** True se la chiave e' stata davvero vissuta (0 neutro != ignota). */
    public boolean hasPreference(String actionKey, String contextKey) {
        return preferences.containsKey(BrainCodec.sanitize(actionKey, 48)
                + "|" + BrainCodec.sanitize(contextKey, 48));
    }

    /**
     * Bias di preferenza per una candidata da piu' chiavi reali
     * {@code "azione|contesto"}: media delle sole chiavi presenti
     * (le ignote non diluiscono), clamp [-1,1]. In DecisionEngine
     * vale quindi al massimo {@link #MAX_PREFERENCE_BIAS_POINTS}
     * punti utility, dentro la fascia gia' filtrata: l'apprendimento
     * ordina tra opzioni sicure, non scavalca fasce/bisogni/veti.
     * Nessuna chiave presente -&gt; 0 (neutro, nessuna invenzione).
     */
    public double preferenceBiasFor(String... actionContextKeys) {
        if (actionContextKeys == null) return 0.0;
        double sum = 0.0;
        int present = 0;
        for (String key : actionContextKeys) {
            if (key == null) continue;
            int sep = key.indexOf('|');
            if (sep < 0) continue;
            Preference p = preferences.get(
                    BrainCodec.sanitize(key.substring(0, sep), 48) + "|"
                            + BrainCodec.sanitize(key.substring(sep + 1), 48));
            if (p == null) continue;
            sum += p.value();
            present++;
        }
        return present == 0 ? 0.0
                : BrainCodec.clamp(sum / present, -1.0, 1.0, 0.0);
    }

    /**
     * SkillFit 0,5..0,9 per una candidata dai suoi domini veri:
     * conta il dominio piu' forte (lo specialista e' adatto al lavoro
     * anche se non sa fare tutto), stessa scala storica di
     * {@code 0.5 + skillEfficiency - 1}. Nessuna skill -&gt; 0,5 neutro.
     */
    public double skillFitFor(String... skillKeys) {
        double best = 0.0;
        if (skillKeys != null) {
            for (String key : skillKeys) {
                if (key != null) best = Math.max(best, skillLevel(key));
            }
        }
        return BrainCodec.clamp(0.5 + best * 0.004, 0.5, 0.9, 0.5);
    }

    /**
     * Pericolo ricordato in un punto, 0..1: luoghi di pericolo ed
     * episodi negativi vicini, pesati per forza e distanza. Un luogo
     * con attacchi ripetuti resta evitato anche quando il pericolo
     * "fresco" e' decaduto, finche' esperienze sicure non lo
     * riabilitano (rememberPlace success abbassa il danger).
     */
    public double dangerAt(int x, int z, double radiusBlocks) {
        return dangerAt(x, z, radiusBlocks, 0);
    }

    public double dangerAt(int x, int z, double radiusBlocks, int dimensionCode) {
        double radius = Math.max(1.0, radiusBlocks);
        double danger = 0.0;
        for (Place p : places) {
            if (p.dimensionCode() != dimensionCode) continue;
            double d = Math.sqrt(distSqr(p.x(), p.z(), x, z));
            if (d > radius) continue;
            double proximity = 1.0 - d / radius;
            danger = Math.max(danger, p.danger() * p.strength() * (0.4 + 0.6 * proximity));
        }
        for (Episode e : episodes) {
            if (!e.hasPos() || e.dimensionCode() != dimensionCode
                    || e.valence() >= -30) continue;
            if (e.kind() != EpisodeKind.ATTACKED && e.kind() != EpisodeKind.DANGER_SEEN
                    && e.kind() != EpisodeKind.HARMED_BY) continue;
            double d = Math.sqrt(distSqr(e.x(), e.z(), x, z));
            if (d > radius) continue;
            double proximity = 1.0 - d / radius;
            // Il ricordo resta forte a lungo (dialoghi, sentimento),
            // ma il pericolo *fresco* decade in pochi giorni vissuti;
            // attacchi ripetuti nello stesso posto ("posto maledetto")
            // lo fanno decadere piu' piano.
            double ageDays = Math.max(0.0, livedDay - e.livedDay());
            double freshness = Math.pow(0.5,
                    ageDays / (3.0 + Math.min(3, e.repetitions()) * 2.0));
            danger = Math.max(danger,
                    e.strength() * (e.intensity() / 100.0)
                            * (0.3 + 0.7 * proximity) * freshness);
        }
        return BrainCodec.clamp01(danger);
    }

    /**
     * Miglior luogo noto di un tipo/dettaglio entro distanza:
     * punteggio = forza e successi contro distanza, pericolo e
     * vuoti recenti. Ritorna null se nessuno e' abbastanza credibile
     * (forza minima 0,15): meglio cercare che inseguire un ricordo
     * quasi svanito come fosse certezza.
     */
    public Place bestPlace(PlaceKind kind, int detailCode, int fromX, int fromZ,
                           double maxDistanceBlocks) {
        return bestPlace(kind, detailCode, fromX, fromZ, maxDistanceBlocks, 0);
    }

    public Place bestPlace(PlaceKind kind, int detailCode, int fromX, int fromZ,
                           double maxDistanceBlocks, int dimensionCode) {
        Place best = null;
        double bestScore = 0.0;
        for (Place p : places) {
            if (p.kind() != kind || p.dimensionCode() != dimensionCode) continue;
            if (detailCode != 0 && p.detailCode() != detailCode) continue;
            if (p.strength() < 0.15) continue;
            double d = Math.sqrt(distSqr(p.x(), p.z(), fromX, fromZ));
            if (d > maxDistanceBlocks) continue;
            double score = p.strength() * 2.0
                    + Math.min(1.0, p.resourceEstimate() / 32.0) * 0.5
                    + Math.min(5, p.successes()) * 0.05
                    - p.danger() * 1.5
                    - p.emptyCount() * 0.4
                    - Math.log1p(d / 16.0) * 0.35;
            if (best == null || score > bestScore) {
                best = p;
                bestScore = score;
            }
        }
        return best;
    }

    /**
     * Bias completo per una candidata: persona coinvolta, luogo di
     * destinazione, pericolo ricordato, abilita' e preferenza
     * appresa. Il chiamante lo copia in
     * {@code DecisionCandidate.memoryBias/preferenceBias/skillFit/
     * knownDanger} (o usa i componenti separati).
     */
    public MemoryBias biasFor(String subjectKey, int targetX, int targetZ, boolean hasTarget,
                              String skillKey, String actionKey, String contextKey) {
        return biasFor(subjectKey, targetX, targetZ, hasTarget, skillKey,
                actionKey, contextKey, 0);
    }

    public MemoryBias biasFor(String subjectKey, int targetX, int targetZ, boolean hasTarget,
                              String skillKey, String actionKey, String contextKey,
                              int dimensionCode) {
        double person = 0.0;
        String subject = BrainCodec.sanitize(subjectKey, 64);
        if (!subject.isEmpty()) {
            person = BrainCodec.clamp(
                    gratitudeOf(subject) / 100.0 * 0.55
                            + (trustOf(subject) - 50.0) / 50.0 * 0.3
                            + feelingAbout(subject) * 0.35,
                    -1, 1, 0);
        }
        double place = 0.0;
        double danger = 0.0;
        if (hasTarget) {
            danger = dangerAt(targetX, targetZ, 24.0, dimensionCode);
            for (Place p : places) {
                if (p.dimensionCode() != dimensionCode) continue;
                double d = Math.sqrt(distSqr(p.x(), p.z(), targetX, targetZ));
                if (d > 16.0) continue;
                double proximity = 1.0 - d / 16.0;
                double sign = p.kind() == PlaceKind.DANGER ? -1.0 : 1.0;
                double value = sign * p.strength() * proximity
                        * (1.0 - Math.min(0.8, p.emptyCount() * 0.4));
                if (Math.abs(value) > Math.abs(place)) place = value;
            }
        }
        double skillFit = skillLevel(skillKey) / 100.0;
        double preference = preferenceFor(actionKey, contextKey);
        double total = BrainCodec.clamp(
                person * 0.35 + place * 0.25 - danger * 0.45
                        + preference * 0.25 + (skillFit - 0.5) * 0.2,
                -1, 1, 0);
        return new MemoryBias(total, person, place, danger, skillFit, preference);
    }

    // ---------- Serializzazione primitiva ----------

    public Map<String, Object> toMap() {
        Map<String, Object> map = BrainCodec.newMap();
        map.put("version", 1);
        map.put("livedDay", livedDay);
        Map<String, Object> capsMap = BrainCodec.newMap();
        capsMap.put("episodes", caps.episodes());
        capsMap.put("places", caps.places());
        capsMap.put("persons", caps.persons());
        capsMap.put("skills", caps.skills());
        capsMap.put("preferences", caps.preferences());
        map.put("caps", capsMap);

        List<Object> episodeList = new ArrayList<>();
        for (Episode e : episodes) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("kind", e.kind().name());
            m.put("day", e.livedDay());
            m.put("subject", e.subjectKey());
            m.put("x", e.x()); m.put("y", e.y()); m.put("z", e.z());
            m.put("hasPos", e.hasPos());
            m.put("detail", e.detailCode());
            m.put("valence", e.valence());
            m.put("intensity", e.intensity());
            m.put("strength", e.strength());
            m.put("source", e.source().name());
            m.put("repetitions", e.repetitions());
            m.put("consolidated", e.consolidated());
            m.put("permanent", e.permanent());
            m.put("dim", e.dimensionCode());
            episodeList.add(m);
        }
        map.put("episodes", episodeList);

        List<Object> placeList = new ArrayList<>();
        for (Place p : places) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("kind", p.kind().name());
            m.put("x", p.x()); m.put("y", p.y()); m.put("z", p.z());
            m.put("detail", p.detailCode());
            m.put("strength", p.strength());
            m.put("lastVisit", p.lastVisitDay());
            m.put("successes", p.successes());
            m.put("failures", p.failures());
            m.put("empty", p.emptyCount());
            m.put("danger", p.danger());
            m.put("resource", p.resourceEstimate());
            m.put("pinned", p.pinned());
            m.put("subject", p.subjectKey());
            m.put("dim", p.dimensionCode());
            placeList.add(m);
        }
        map.put("places", placeList);

        List<Object> personList = new ArrayList<>();
        for (Person p : persons.values()) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("subject", p.subjectKey());
            m.put("trust", p.trust());
            m.put("respect", p.respect());
            m.put("gratitude", p.gratitude());
            m.put("helpReceived", p.helpReceived());
            m.put("helpGiven", p.helpGiven());
            m.put("harm", p.harmCount());
            m.put("debt", p.debt());
            m.put("lastSeen", p.lastSeenDay());
            m.put("x", p.x()); m.put("y", p.y()); m.put("z", p.z());
            m.put("hasPos", p.hasPos());
            m.put("pinned", p.pinned());
            m.put("relation", p.relationCode());
            personList.add(m);
        }
        map.put("persons", personList);

        List<Object> skillList = new ArrayList<>();
        for (Skill s : skills.values()) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("skill", s.skillKey());
            m.put("level", s.level());
            m.put("peak", s.peakLevel());
            m.put("practice", s.practiceCount());
            m.put("successes", s.successes());
            m.put("failures", s.failures());
            m.put("lastPracticed", s.lastPracticedDay());
            m.put("observedDay", s.observedDay());
            m.put("observedGain", s.observedGainToday());
            skillList.add(m);
        }
        map.put("skills", skillList);

        List<Object> preferenceList = new ArrayList<>();
        for (Preference p : preferences.values()) {
            Map<String, Object> m = BrainCodec.newMap();
            m.put("action", p.actionKey());
            m.put("context", p.contextKey());
            m.put("value", p.value());
            m.put("trials", p.trials());
            m.put("effectiveTrials", p.effectiveTrials());
            m.put("successes", p.successes());
            m.put("failures", p.failures());
            m.put("lastUsed", p.lastUsedDay());
            preferenceList.add(m);
        }
        map.put("preferences", preferenceList);
        return map;
    }

    /** Ricostruzione tollerante con riapplicazione di clamp e tetti. */
    public static ExperienceMemory fromMap(Map<String, Object> map) {
        if (map == null) return new ExperienceMemory();
        Map<String, Object> capsMap = BrainCodec.getMap(map, "caps");
        Caps caps = capsMap.isEmpty() ? Caps.defaults() : new Caps(
                BrainCodec.getInt(capsMap, "episodes", 32),
                BrainCodec.getInt(capsMap, "places", 32),
                BrainCodec.getInt(capsMap, "persons", 24),
                BrainCodec.getInt(capsMap, "skills", 12),
                BrainCodec.getInt(capsMap, "preferences", 64));
        ExperienceMemory memory = new ExperienceMemory(caps);
        memory.livedDay = BrainCodec.clamp(
                BrainCodec.getDouble(map, "livedDay", 0.0), 0, 1_000_000, 0);

        for (Map<String, Object> m : BrainCodec.getMapList(map, "episodes")) {
            if (memory.episodes.size() >= caps.episodes()) break;
            EpisodeKind kind = parseEnum(EpisodeKind.class,
                    BrainCodec.getString(m, "kind", ""), EpisodeKind.MEETING);
            Source source = parseEnum(Source.class,
                    BrainCodec.getString(m, "source", ""), Source.LIVED);
            double strength = BrainCodec.clamp01(BrainCodec.getDouble(m, "strength", 0));
            boolean permanent = BrainCodec.getBoolean(m, "permanent", false);
            if (strength < FORGET_STRENGTH && !permanent) continue;
            memory.episodes.add(new Episode(kind,
                    BrainCodec.clamp(BrainCodec.getDouble(m, "day", 0), 0, 1_000_000, 0),
                    BrainCodec.sanitize(BrainCodec.getString(m, "subject", ""), 64),
                    BrainCodec.getInt(m, "x", 0), BrainCodec.getInt(m, "y", 0),
                    BrainCodec.getInt(m, "z", 0),
                    BrainCodec.getBoolean(m, "hasPos", false),
                    BrainCodec.getInt(m, "detail", 0),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "valence", 0), -100, 100, 0),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "intensity", 0), 0, 100, 0),
                    permanent ? Math.max(0.5, strength) : strength,
                    source,
                    Math.max(1, BrainCodec.getInt(m, "repetitions", 1)),
                    BrainCodec.getBoolean(m, "consolidated", false),
                    permanent,
                    BrainCodec.getInt(m, "dim", 0)));
        }
        for (Map<String, Object> m : BrainCodec.getMapList(map, "places")) {
            if (memory.places.size() >= caps.places()) break;
            PlaceKind kind = parseEnum(PlaceKind.class,
                    BrainCodec.getString(m, "kind", ""), PlaceKind.RESOURCE);
            double strength = BrainCodec.clamp01(BrainCodec.getDouble(m, "strength", 0));
            boolean pinned = BrainCodec.getBoolean(m, "pinned", false)
                    || kind == PlaceKind.HOME || kind == PlaceKind.BED;
            if (strength < FORGET_STRENGTH && !pinned) continue;
            memory.places.add(new Place(kind,
                    BrainCodec.getInt(m, "x", 0), BrainCodec.getInt(m, "y", 0),
                    BrainCodec.getInt(m, "z", 0),
                    BrainCodec.getInt(m, "detail", 0), strength,
                    BrainCodec.clamp(BrainCodec.getDouble(m, "lastVisit", 0), 0, 1_000_000, 0),
                    Math.max(0, BrainCodec.getInt(m, "successes", 0)),
                    Math.max(0, BrainCodec.getInt(m, "failures", 0)),
                    Math.max(0, BrainCodec.getInt(m, "empty", 0)),
                    BrainCodec.clamp01(BrainCodec.getDouble(m, "danger", 0)),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "resource", 0), 0, 100000, 0),
                    pinned,
                    BrainCodec.sanitize(BrainCodec.getString(m, "subject", ""), 64),
                    BrainCodec.getInt(m, "dim", 0)));
        }
        for (Map<String, Object> m : BrainCodec.getMapList(map, "persons")) {
            if (memory.persons.size() >= caps.persons()) break;
            String subject = BrainCodec.sanitize(BrainCodec.getString(m, "subject", ""), 64);
            if (subject.isEmpty()) continue;
            memory.persons.put(subject, new Person(subject,
                    BrainCodec.clamp(BrainCodec.getDouble(m, "trust", 50), 0, 100, 50),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "respect", 50), 0, 100, 50),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "gratitude", 0), -100, 100, 0),
                    Math.max(0, BrainCodec.getInt(m, "helpReceived", 0)),
                    Math.max(0, BrainCodec.getInt(m, "helpGiven", 0)),
                    Math.max(0, BrainCodec.getInt(m, "harm", 0)),
                    BrainCodec.clampInt(BrainCodec.getInt(m, "debt", 0), -100000, 100000),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "lastSeen", 0), 0, 1_000_000, 0),
                    BrainCodec.getInt(m, "x", 0), BrainCodec.getInt(m, "y", 0),
                    BrainCodec.getInt(m, "z", 0),
                    BrainCodec.getBoolean(m, "hasPos", false),
                    BrainCodec.getBoolean(m, "pinned", false),
                    BrainCodec.getInt(m, "relation", 0)));
        }
        for (Map<String, Object> m : BrainCodec.getMapList(map, "skills")) {
            if (memory.skills.size() >= caps.skills()) break;
            String skill = BrainCodec.sanitize(BrainCodec.getString(m, "skill", ""), 48);
            if (skill.isEmpty()) continue;
            double level = BrainCodec.clamp(BrainCodec.getDouble(m, "level", 0), 0, 100, 0);
            memory.skills.put(skill, new Skill(skill, level,
                    Math.max(level, BrainCodec.clamp(
                            BrainCodec.getDouble(m, "peak", level), 0, 100, level)),
                    Math.max(0, BrainCodec.getInt(m, "practice", 0)),
                    Math.max(0, BrainCodec.getInt(m, "successes", 0)),
                    Math.max(0, BrainCodec.getInt(m, "failures", 0)),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "lastPracticed", 0), 0, 1_000_000, 0),
                    BrainCodec.getDouble(m, "observedDay", -1),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "observedGain", 0), 0, 100, 0)));
        }
        for (Map<String, Object> m : BrainCodec.getMapList(map, "preferences")) {
            if (memory.preferences.size() >= caps.preferences()) break;
            String action = BrainCodec.sanitize(BrainCodec.getString(m, "action", ""), 48);
            if (action.isEmpty()) continue;
            String context = BrainCodec.sanitize(BrainCodec.getString(m, "context", ""), 48);
            int trials = Math.max(0, BrainCodec.getInt(m, "trials", 0));
            // Save vecchi senza effectiveTrials: parte dai trials storici
            // (alpha ha comunque il pavimento, e da li' decade vivendo).
            double effective = BrainCodec.clamp(
                    BrainCodec.getDouble(m, "effectiveTrials", trials),
                    0, 100_000, trials);
            memory.preferences.put(action + "|" + context, new Preference(action, context,
                    BrainCodec.clamp(BrainCodec.getDouble(m, "value", 0), -1, 1, 0),
                    trials,
                    Math.max(0, BrainCodec.getInt(m, "successes", 0)),
                    Math.max(0, BrainCodec.getInt(m, "failures", 0)),
                    BrainCodec.clamp(BrainCodec.getDouble(m, "lastUsed", 0), 0, 1_000_000, 0),
                    effective));
        }
        return memory;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return fallback;
        }
    }

    private Episode copyEpisode(Episode e, double strength, boolean consolidated) {
        return new Episode(e.kind(), e.livedDay(), e.subjectKey(), e.x(), e.y(), e.z(),
                e.hasPos(), e.detailCode(), e.valence(), e.intensity(), strength,
                e.source(), e.repetitions(), consolidated, e.permanent(),
                e.dimensionCode());
    }

    private static double distSqr(int x1, int z1, int x2, int z2) {
        double dx = (double) x1 - x2;
        double dz = (double) z1 - z2;
        return dx * dx + dz * dz;
    }
}
