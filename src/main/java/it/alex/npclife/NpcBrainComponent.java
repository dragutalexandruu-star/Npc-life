package it.alex.npclife;

import it.alex.npclife.brain.DecisionCandidate;
import it.alex.npclife.brain.DecisionContext;
import it.alex.npclife.brain.DecisionEngine;
import it.alex.npclife.brain.ExperienceMemory;
import it.alex.npclife.brain.GoalKind;
import it.alex.npclife.brain.SpatialMemory;
import it.alex.npclife.objective.Commitment;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Componente cervello di NpcEntity (refactor incrementale): decisione
 * centrale prioritaria + memoria esperienze, collegati a stati veri.
 * La cascata esistente resta esecutore/fallback: il motore sceglie tra
 * fame, sicurezza, famiglia, viaggio, lavoro, riposo e sociale con
 * urgenza/costi/rischi/interruzione/ripresa; niente catch-up, gli orologi
 * avanzano solo col tempo vissuto a chunk caricati.
 */
final class NpcBrainComponent {
    private DecisionEngine engine = new DecisionEngine();
    private ExperienceMemory memory = new ExperienceMemory();
    /** Memoria spaziale separata: strade percorse e posti tipizzati
     *  (mining, legno, cibo, acqua, deposito, letto, pericolo,
     *  commercio, portali). Vedi brain/SpatialMemory. */
    private SpatialMemory spatial = new SpatialMemory();
    /** Arbitro fascia/impegno (STRUTTURA_INTELLIGENZA): fascia decide,
     *  utility ordina solo dentro la fascia. */
    private Commitment commitment = new Commitment();
    private long lastLivedTick = -1;
    /** Tick di inizio dell'ultimo sonno gia' consolidato (anti-doppio). */
    private long lastConsolidatedSleepStartTick = -1;
    private GoalKind lastGoal = GoalKind.WORK;
    private String lastGoalId = "work";

    GoalKind lastGoal() { return lastGoal; }
    String lastGoalId() { return lastGoalId; }
    ExperienceMemory memory() { return memory; }
    SpatialMemory spatial() { return spatial; }
    Commitment commitment() { return commitment; }

    /** Snapshot onesto dello stato reale al momento del pensiero. */
    record Snapshot(int foodLevel, double healthFraction, boolean night, boolean evening,
                    boolean far, boolean travelling, boolean migrating, boolean hasFamily,
                    boolean childHungry, boolean hasFood, boolean employedOrOwner,
                    double distanceHome, double knownDangerHere, int intelligence,
                    int creativity, long seed) {}

    GoalKind decide(Snapshot s, long nowTick) {
        if (lastLivedTick >= 0) {
            long delta = Math.max(0, Math.min(400, nowTick - lastLivedTick));
            engine.advanceLivedTicks(delta);
            memory.advanceLivedDays(delta / 24000.0);
            spatial.advanceLivedDays(delta / 24000.0);
            commitment.advanceLived(delta);
        }
        lastLivedTick = nowTick;

        DecisionContext ctx = DecisionContext.builder()
                .foodLevel(s.foodLevel())
                .healthFraction(s.healthFraction())
                .energySatisfaction(s.night() ? 25 : s.evening() ? 45 : 75)
                .socialSatisfaction(s.hasFamily() ? 65 : 45)
                .familySatisfaction(s.childHungry() ? 25 : 70)
                .comfortSatisfaction(s.distanceHome() < 16 ? 75 : 45)
                .workPressure(s.employedOrOwner() ? 0.55 : 0.35)
                .travelPressure(s.travelling() || s.migrating() ? 0.85 : 0.1)
                .familyPressure(s.childHungry() ? 0.95 : s.hasFamily() ? 0.35 : 0.05)
                .wealthGap(0.3)
                .threat(s.knownDangerHere() > 0.6 ? 0.45 : 0.0, 12)
                .darkness(s.night() ? 0.9 : s.evening() ? 0.5 : 0.0)
                .sheltered(s.distanceHome() < 9)
                .night(s.night())
                .hasDependents(s.hasFamily())
                .fear(s.knownDangerHere() * 60)
                .intelligence(s.intelligence())
                .curiosity(Math.max(20, Math.min(95, s.creativity())))
                .familyOrientation(s.hasFamily() ? 70 : 45)
                .seed(s.seed())
                .build();

        // P0 anti write-only: le preferenze imparate vengono lette qui,
        // per le chiavi azione|contesto davvero scritte da
        // NpcEntity/recordMined/recordWorkOutcome (non chiavi inventate).
        // preferenceBiasFor = media delle sole chiavi presenti, clamp
        // [-1,1] -> in DecisionEngine al massimo ±6 punti utility, e il
        // filtro fasce qui sotto avviene prima dell'engine: il bias
        // ordina dentro la fascia, non scavalca fasce/bisogni/veti.
        // Niente memoryBias aggiuntivo (varrebbe altri ±8: doppio conto).
        // eat/rest/safety-home/family-care restano senza bias: nessuna
        // chiave reale li descrive (avoid|fire/hazard e' un danno subito,
        // non "andare a casa e' andato male": leggerla dritta su
        // safety-home avrebbe segno semantico invertito; role|<ruolo> e'
        // un'assegnazione una-tantum, non un esito ripetuto). SkillFit
        // solo su attivita' (seek-food/travel/work): sonno, sicurezza e
        // cura famiglia non vengono distorti da una competenza.
        List<DecisionCandidate> candidates = new ArrayList<>(8);
        candidates.add(DecisionCandidate.builder("eat", GoalKind.EAT)
                .hungerRelief(0.9).routine(0.4)
                .vetoFactor(s.hasFood() ? 1.0 : 0.0)
                .minCommitmentTicks(40).build());
        candidates.add(DecisionCandidate.builder("seek-food", GoalKind.SEEK_FOOD)
                .hungerRelief(0.65).distanceBlocks(14).timeTicks(600)
                .skillFit(memory.skillFitFor("cibo", "raccolta"))
                .preferenceBias(memory.preferenceBiasFor(
                        "hunt|food", "harvest|food", "harvest|berries",
                        "milk|cow", "gather|cibo"))
                .knownDanger(s.knownDangerHere()).build());
        candidates.add(DecisionCandidate.builder("safety-home", GoalKind.SAFETY)
                .safetyGain(0.9).distanceBlocks(Math.min(14, s.distanceHome()))
                .obligation(s.night() ? 0.9 : 0.2).build()); // scala: notte=4, sicurezza alta
        candidates.add(DecisionCandidate.builder("family-care", GoalKind.FAMILY)
                .familyValue(s.childHungry() ? 1.0 : 0.55).socialGain(0.4)
                .obligation(s.childHungry() ? 0.95 : 0.3)
                .vetoFactor(s.hasFamily() ? 1.0 : 0.0).build());
        candidates.add(DecisionCandidate.builder("travel", GoalKind.TRAVEL)
                .travelProgress(0.9).distanceBlocks(14).timeTicks(1200)
                .skillFit(memory.skillFitFor("movimento", "nuoto"))
                .preferenceBias(memory.preferenceBiasFor(
                        "move|gate", "move|blocked", "swim|crossing",
                        "boat|crossing", "boat|passenger", "boat|disembark"))
                .obligation(s.travelling() || s.migrating() ? 0.9 : 0.0)
                .knownDanger(s.knownDangerHere())
                .vetoFactor(s.travelling() || s.migrating() ? 1.0 : 0.0).build());
        candidates.add(DecisionCandidate.builder("work", GoalKind.WORK)
                .workProgress(0.8).projectFit(0.65).routine(0.6)
                .skillFit(memory.skillFitFor("work", "costruzione", "raccolta",
                        "miniera", "artigianato", "cibo"))
                .preferenceBias(memory.preferenceBiasFor(
                        "work|" + (s.night() ? "night" : "day"),
                        "gather|log", "gather|stone", "gather|legno",
                        "gather|pietra", "gather|ferro", "gather|lana",
                        "gather|cibo", "build|path", "build|lamp", "build|house",
                        "craft|bench", "store|chest", "cook|food"))
                .knownDanger(s.knownDangerHere())
                .vetoFactor(s.night() ? 0.0 : 1.0).build());
        // Scala priorita' (PRIORITA_NPC.md): lavoro vietato di notte (4>7),
        // riposo obbligato di notte, famiglia affamata (5) sopra lavoro.
        candidates.add(DecisionCandidate.builder("rest", GoalKind.REST)
                .restGain(0.9).routine(s.night() ? 0.9 : 0.1)
                .vetoFactor(s.night() || s.evening() ? 1.0 : 0.0).build());
        candidates.add(DecisionCandidate.builder("social", GoalKind.SOCIAL)
                .socialGain(0.75).routine(s.evening() ? 0.8 : 0.25)
                .preferenceBias(memory.preferenceBiasFor(
                        "trade|internal", "gift|player"))
                .build());

        // Fasce rigide: tieni solo la fascia piu' urgente tra le eleggibili;
        // l'utility dell'engine ordina dentro quella fascia, mai sopra.
        java.util.Map<String, Commitment.Band> bands = new java.util.HashMap<>();
        for (DecisionCandidate c : candidates) bands.put(c.id(), bandFor(c.id(), s));
        int minRank = candidates.stream()
                .filter(c -> c.vetoFactor() > 0.0 && !c.hardVeto())
                .mapToInt(c -> bands.get(c.id()).rank()).min().orElse(10);
        candidates.removeIf(c -> bands.get(c.id()).rank() > minRank);
        DecisionEngine.Decision decision = engine.decide(ctx, candidates);
        if (decision != null && decision.chosen() != null) {
            commitment.offer(Commitment.Candidate.of(decision.chosen().id(),
                    bands.getOrDefault(decision.chosen().id(), Commitment.Band.IDLE), 0.0));
        }
        if (decision != null && decision.chosen() != null) {
            lastGoal = decision.chosen().kind();
            lastGoalId = decision.chosen().id();
        }
        return lastGoal;
    }

    private static Commitment.Band bandFor(String id, Snapshot s) {
        return switch (id) {
            case "eat", "seek-food" -> s.foodLevel() <= 6
                    ? Commitment.Band.CRITICAL_NEED : Commitment.Band.SUPPLY;
            case "safety-home", "rest" -> s.night()
                    ? Commitment.Band.NIGHT : Commitment.Band.IDLE;
            case "family-care" -> s.childHungry()
                    ? Commitment.Band.FAMILY : Commitment.Band.SOCIAL;
            case "travel", "work" -> Commitment.Band.ROLE_WORK;
            case "social" -> Commitment.Band.SOCIAL;
            default -> Commitment.Band.IDLE;
        };
    }

    /**
     * Reward/punishment leggero: esito vero -> valore azione+contesto.
     * La magnitudine e' sempre positiva in ingresso, il segno lo mette
     * l'esito: successo premia, fallimento punisce. (Prima il clamp a
     * positivo premiava anche i fallimenti; ora anche
     * ExperienceMemory forza il segno negativo sui fallimenti.)
     * La skill allenata e' il dominio vero dell'azione
     * (costruzione/cibo/raccolta/...), non piu' tutto in "survival".
     */
    void recordOutcome(String action, String context, boolean success, double magnitude) {
        double signed = Math.max(0.05, Math.min(1.0, Math.abs(magnitude)));
        memory.recordOutcome(action, context,
                ExperienceMemory.skillDomainFor(action, context), success,
                success ? signed : -signed,
                ExperienceMemory.LearningMode.PRACTICE, 60, false, false);
    }

    /**
     * Hook consolidamento sonno, pronto per l'integratore (NpcEntity):
     * chiamare UNA volta a fine sonno vero, es. dentro
     * {@code wakeUp(level, now)} prima di azzerare {@code sleepSinceTick},
     * passando {@code sleepSinceTick} e {@code now}. Copre cosi' tutti i
     * risvegli (alba, pericolo, letto sparito, fuoco) con un solo punto.
     *
     * <p>Qualita' dalla durata vissuta: ~6000 tick (un buon tratto di
     * notte) = consolidamento pieno, risveglio dopo pochi secondi =
     * quasi niente. Stesso {@code sleepStartTick} gia' consolidato ->
     * no-op (ritorna 0/0), anche dopo reload (guardia persistita).
     * Niente catch-up: consolida solo episodi gia' vissuti e recenti.</p>
     */
    ExperienceMemory.ConsolidationResult consolidateAfterSleep(
            long sleepStartTick, long wakeTick) {
        if (sleepStartTick < 0 || wakeTick < sleepStartTick) {
            return new ExperienceMemory.ConsolidationResult(0, 0);
        }
        double quality = Math.max(0.0, Math.min(1.0,
                (wakeTick - sleepStartTick) / 6000.0));
        return consolidateAfterSleep(quality, sleepStartTick);
    }

    /** Come sopra, con qualita' esplicita 0..1 (es. letto vs fieno). */
    ExperienceMemory.ConsolidationResult consolidateAfterSleep(
            double sleepQuality, long sleepStartTick) {
        if (sleepStartTick >= 0
                && sleepStartTick == lastConsolidatedSleepStartTick) {
            return new ExperienceMemory.ConsolidationResult(0, 0);
        }
        if (sleepStartTick >= 0) lastConsolidatedSleepStartTick = sleepStartTick;
        return memory.consolidateOnSleep(sleepQuality);
    }

    void recordDanger(BlockPos pos, double severity) {
        if (pos == null) return;
        memory.recordDanger(pos.getX(), pos.getY(), pos.getZ(), severity, "", 0, true);
        spatial.recordDanger(pos.getX(), pos.getY(), pos.getZ(), severity, "");
    }

    void recordResource(BlockPos pos, String kind, boolean success) {
        recordMined(pos, null, spatialDetailForKind(kind), 0.0, success, "");
    }

    /** Dettaglio spaziale stabile dal tipo di mining esistente. */
    static int spatialDetailForKind(String kind) {
        return "log".equals(kind) ? SpatialMemory.DETAIL_LOG
                : SpatialMemory.DETAIL_STONE;
    }

    static SpatialMemory.PlaceKind spatialKindForDetail(int detail) {
        return detail == SpatialMemory.DETAIL_LOG
                ? SpatialMemory.PlaceKind.WOOD : SpatialMemory.PlaceKind.MINING;
    }

    /**
     * Esito mining nella memoria spaziale separata: successo = quel
     * posto diventa "posto di mining/legno" con cella in piedi e
     * stima di quanto resta intorno; fallimento/vuoto = il ricordo
     * si indebolisce e alla seconda volta si dimentica. Ritorna il
     * luogo aggiornato (per condividerlo in bacheca campo) o null.
     */
    SpatialMemory.Place recordMined(BlockPos pos, BlockPos stand, int detail,
                                    double resourceEstimate, boolean success,
                                    String discoverer) {
        if (pos == null) return null;
        SpatialMemory.PlaceKind kind = spatialKindForDetail(detail);
        String label = detail == SpatialMemory.DETAIL_LOG ? "log" : "stone";
        if (success) {
            SpatialMemory.Place place = spatial.rememberPlace(kind,
                    pos.getX(), pos.getY(), pos.getZ(),
                    stand == null ? pos.getX() : stand.getX(),
                    stand == null ? pos.getY() : stand.getY(),
                    stand == null ? pos.getZ() : stand.getZ(),
                    stand != null, detail, true, 0.0, resourceEstimate, discoverer);
            memory.recordOutcome("gather", label,
                    ExperienceMemory.skillDomainFor("gather", label), true, 0.7,
                    ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
            return place;
        }
        spatial.markEmpty(kind, pos.getX(), pos.getZ(), detail);
        // Bug segno P0: era +0.4 anche fallendo (la preferenza saliva).
        memory.recordOutcome("gather", label,
                ExperienceMemory.skillDomainFor("gather", label), false, -0.4,
                ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
        return null;
    }

    void recordHelp(UUID who, boolean received, double magnitude) {
        if (who != null) memory.recordHelp(who.toString(), received, magnitude, 0, 0, 0, false, false, 0);
    }

    void recordWorkOutcome(boolean success) {
        // Bug segno P0: era +0.35 anche fallendo, e work|day e' letta
        // in decisione: fallire rendeva il lavoro piu' attraente.
        memory.recordOutcome("work", "day", "work", success,
                success ? 0.65 : -0.35,
                ExperienceMemory.LearningMode.PRACTICE, 50, false, false);
    }

    double dangerAt(BlockPos pos) {
        return pos == null ? 0 : memory.dangerAt(pos.getX(), pos.getZ(), 24);
    }

    void save(CompoundTag tag) {
        tag.put("NpcBrainDecision", BrainNbt.toTag(engine.toMap()));
        tag.put("NpcBrainMemory", BrainNbt.toTag(memory.toMap()));
        tag.put("NpcSpatialMemory", BrainNbt.toTag(spatial.toMap()));
        tag.put("NpcCommitment", BrainNbt.toTag(commitment.toMap()));
        tag.putString("NpcBrainGoal", lastGoal.name());
        tag.putString("NpcBrainGoalId", lastGoalId);
        tag.putLong("NpcBrainConsolidatedSleepStart", lastConsolidatedSleepStartTick);
    }

    void load(CompoundTag tag) {
        engine = tag.contains("NpcBrainDecision")
                ? DecisionEngine.fromMap(BrainNbt.fromTag(tag.getCompound("NpcBrainDecision")))
                : new DecisionEngine();
        memory = tag.contains("NpcBrainMemory")
                ? ExperienceMemory.fromMap(BrainNbt.fromTag(tag.getCompound("NpcBrainMemory")))
                : new ExperienceMemory();
        // Mondi precedenti senza tag: memoria spaziale vuota, si riempie vivendo.
        spatial = tag.contains("NpcSpatialMemory")
                ? SpatialMemory.fromMap(BrainNbt.fromTag(tag.getCompound("NpcSpatialMemory")))
                : new SpatialMemory();
        commitment = tag.contains("NpcCommitment")
                ? Commitment.fromMap(BrainNbt.fromTag(tag.getCompound("NpcCommitment")))
                : new Commitment();
        lastLivedTick = -1;
        lastConsolidatedSleepStartTick = tag.contains("NpcBrainConsolidatedSleepStart")
                ? tag.getLong("NpcBrainConsolidatedSleepStart") : -1;
        try {
            lastGoal = GoalKind.valueOf(tag.getString("NpcBrainGoal"));
        } catch (RuntimeException e) {
            lastGoal = GoalKind.WORK;
        }
        String id = tag.getString("NpcBrainGoalId");
        lastGoalId = id == null || id.isBlank() ? "work" : id;
    }
}
