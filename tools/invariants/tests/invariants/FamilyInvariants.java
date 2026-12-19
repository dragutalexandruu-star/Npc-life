package invariants;

import it.alex.npclife.culture.CultureConfig;
import it.alex.npclife.culture.CultureProfile;
import it.alex.npclife.family.Affinity;
import it.alex.npclife.family.ChildhoodInterests;
import it.alex.npclife.family.CreativeGenius;
import it.alex.npclife.family.FamilyConfig;
import it.alex.npclife.family.FamilyData;
import it.alex.npclife.family.FamilyRules;
import it.alex.npclife.family.Genealogy;
import it.alex.npclife.family.LifeStage;
import net.minecraft.util.RandomSource;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static invariants.Harness.check;
import static invariants.Harness.checkEq;
import static invariants.Harness.probe;
import static invariants.Harness.section;

/** Famiglie coerenti: coppie uniche/simmetriche, parenti esclusi, nascite con freni. */
public final class FamilyInvariants {
    private FamilyInvariants() {}

    private static FamilyData adult() {
        FamilyData data = new FamilyData();
        data.initialized = true;
        data.ageDays = 20;
        return data;
    }

    private static FamilyData adultWithParents(UUID p0, UUID p1) {
        FamilyData data = adult();
        data.parentIds[0] = p0;
        data.parentIds[1] = p1;
        return data;
    }

    public static void run() {
        section("Famiglia: fasi di vita");
        check("soglie LifeStage in ordine e confini esatti",
                LifeStage.fromAgeDays(0) == LifeStage.BABY
                && LifeStage.fromAgeDays(FamilyConfig.babyDays) == LifeStage.CHILD
                && LifeStage.fromAgeDays(FamilyConfig.childDays) == LifeStage.TEEN
                && LifeStage.fromAgeDays(FamilyConfig.teenDays) == LifeStage.ADULT
                && LifeStage.fromAgeDays(FamilyConfig.elderDays) == LifeStage.ELDER
                && LifeStage.fromAgeDays(-5) == LifeStage.BABY);
        check("solo ADULT puo' avere figli; ELDER puo' fare coppia ma non figli",
                LifeStage.ADULT.canHaveChildren && LifeStage.ADULT.canPartner
                && LifeStage.ELDER.canPartner && !LifeStage.ELDER.canHaveChildren
                && !LifeStage.TEEN.canPartner && !LifeStage.CHILD.canWork
                && LifeStage.BABY.isChild() && LifeStage.CHILD.isChild()
                && LifeStage.TEEN.isMinor() && !LifeStage.TEEN.isChild()
                && !LifeStage.ADULT.isMinor());
        check("LifeStage.fromAgeDays(NaN) difensivo ADULT",
                LifeStage.fromAgeDays(Double.NaN) == LifeStage.ADULT);

        section("Famiglia: corteggiamento");
        UUID aId = UUID.randomUUID();
        UUID bId = UUID.randomUUID();
        FamilyData a = adult();
        FamilyData b = adult();
        check("canCourt adulti liberi con affinita' reciproca sopra soglia",
                FamilyRules.canCourt(aId, a, 80, bId, b, 80)
                && FamilyRules.canCourt(bId, b, 80, aId, a, 80));
        check("canCourt richiede consenso reciproco (entrambe le direzioni)",
                !FamilyRules.canCourt(aId, a, 80, bId, b, 10)
                && !FamilyRules.canCourt(aId, a, 10, bId, b, 80)
                && !FamilyRules.canCourt(aId, a, Float.NaN, bId, b, 80));
        check("canCourt se stesso rifiutato", !FamilyRules.canCourt(aId, a, 100, aId, a, 100));
        FamilyData teen = adult();
        teen.ageDays = FamilyConfig.childDays + 1;
        check("canCourt minore rifiutato", !FamilyRules.canCourt(aId, teen, 100, bId, b, 100));
        FamilyData elder = adult();
        elder.ageDays = FamilyConfig.elderDays + 10;
        check("canCourt anziano libero consentito",
                FamilyRules.canCourt(aId, elder, 80, bId, b, 80));
        FamilyData taken = adult();
        taken.partnerId = UUID.randomUUID();
        check("canCourt chi ha gia' un partner rifiutato (coppia unica)",
                !FamilyRules.canCourt(aId, taken, 100, bId, b, 100)
                && !FamilyRules.canCourt(aId, a, 100, bId, taken, 100));
        FamilyData grieving = adult();
        grieving.griefUntilTick = 100000;
        check("canCourt in lutto rifiutato con overload a tick",
                !FamilyRules.canCourt(aId, grieving, 100, bId, b, 100, 50000)
                && FamilyRules.canCourt(aId, grieving, 100, bId, b, 100, 100001));
        boolean familyWasEnabled = FamilyConfig.familyEnabled;
        try {
            FamilyConfig.familyEnabled = false;
            check("canCourt con sistema famiglia disattivato rifiutato",
                    !FamilyRules.canCourt(aId, a, 100, bId, b, 100));
        } finally {
            FamilyConfig.familyEnabled = familyWasEnabled;
        }
        FamilyData sameObject = adult();
        check("canCourt stesso FamilyData rifiutato",
                !FamilyRules.canCourt(UUID.randomUUID(), sameObject, 100,
                        UUID.randomUUID(), sameObject, 100));

        section("Famiglia: parenti stretti esclusi");
        UUID parentId = UUID.randomUUID();
        UUID otherParentId = UUID.randomUUID();
        FamilyData child = adultWithParents(parentId, otherParentId);
        FamilyData parent = adult();
        parent.childIds.add(aId);
        check("genitore-figlio parenti stretti (entrambe le direzioni)",
                Genealogy.isCloseRelative(aId, child, parentId, parent)
                && Genealogy.isCloseRelative(parentId, parent, aId, child)
                && !FamilyRules.canCourt(aId, child, 100, parentId, parent, 100));
        FamilyData sibling = adultWithParents(parentId, UUID.randomUUID());
        check("fratellastri (genitore in comune) parenti stretti",
                Genealogy.isCloseRelative(aId, child, bId, sibling));
        FamilyData adopted = adult();
        adopted.adoptiveParentId = parentId;
        check("fratelli adottivi/acquisiti parenti stretti",
                Genealogy.isCloseRelative(aId, child, bId, adopted));
        FamilyData grandchild = adult();
        grandchild.grandparentIds[0] = parentId;
        check("nonno-nipote parenti stretti",
                Genealogy.isCloseRelative(aId, grandchild, parentId, parent));
        FamilyData stepParent = adult();
        stepParent.partnerId = parentId;
        check("genitore acquisito (partner di un genitore) parente stretto",
                Genealogy.isCloseRelative(aId, child, bId, stepParent));
        check("sconosciuti non parenti; null/same-id trattati da parenti (fail-closed)",
                !Genealogy.isCloseRelative(aId, adult(), bId, adult())
                && Genealogy.isCloseRelative(null, a, bId, b)
                && Genealogy.isCloseRelative(aId, null, bId, b)
                && Genealogy.isCloseRelative(aId, a, aId, b));

        // Simmetria su grafi familiari casuali.
        Random rng = new Random(99);
        String symmetryViolation = null;
        for (int trial = 0; trial < 5000 && symmetryViolation == null; trial++) {
            UUID[] ids = new UUID[6];
            FamilyData[] people = new FamilyData[6];
            for (int i = 0; i < 6; i++) {
                ids[i] = UUID.randomUUID();
                people[i] = adult();
            }
            for (int i = 0; i < 6; i++) {
                if (rng.nextBoolean()) people[i].parentIds[0] = ids[rng.nextInt(6)];
                if (rng.nextBoolean()) people[i].parentIds[1] = ids[rng.nextInt(6)];
                if (rng.nextBoolean()) people[i].adoptiveParentId = ids[rng.nextInt(6)];
                if (rng.nextBoolean()) people[i].partnerId = ids[rng.nextInt(6)];
                if (rng.nextBoolean()) people[i].grandparentIds[0] = ids[rng.nextInt(6)];
                if (rng.nextBoolean()) people[i].childIds.add(ids[rng.nextInt(6)]);
            }
            for (int i = 0; i < 6 && symmetryViolation == null; i++) {
                for (int j = 0; j < 6; j++) {
                    boolean ab = Genealogy.isCloseRelative(ids[i], people[i], ids[j], people[j]);
                    boolean ba = Genealogy.isCloseRelative(ids[j], people[j], ids[i], people[i]);
                    if (ab != ba) {
                        symmetryViolation = "trial=" + trial + " i=" + i + " j=" + j
                                + " ab=" + ab + " ba=" + ba;
                        break;
                    }
                }
            }
        }
        check("fuzz 5000 grafi: isCloseRelative simmetrico", symmetryViolation == null,
                String.valueOf(symmetryViolation));

        section("Famiglia: nascite con freni");
        long day = FamilyRules.TICKS_PER_DAY;
        long now = 100 * day;
        FamilyData mother = adult();
        FamilyData father = adult();
        UUID motherId = UUID.randomUUID();
        UUID fatherId = UUID.randomUUID();
        mother.partnerId = fatherId;
        father.partnerId = motherId;
        mother.coupleSinceTick = now - 10 * day;
        father.coupleSinceTick = now - 10 * day;
        FamilyRules.CampContext campOk = new FamilyRules.CampContext(5, 10, 2, 20);
        check("canHaveChild coppia stabile con spazio/cibo/salute",
                FamilyRules.canHaveChild(motherId, mother, fatherId, father, now, campOk, true));
        FamilyData stranger = adult();
        stranger.partnerId = UUID.randomUUID();
        stranger.coupleSinceTick = now - 10 * day;
        check("canHaveChild partner non reciproco rifiutato (overload UUID)",
                !FamilyRules.canHaveChild(motherId, mother, UUID.randomUUID(), stranger,
                        now, campOk, true));
        check("canHaveChild coppia troppo recente rifiutato",
                !FamilyRules.canHaveChild(motherId, mother, fatherId, father,
                        mother.coupleSinceTick + day, campOk, true));
        mother.lastChildTick = now - day;
        check("canHaveChild in cooldown rifiutato",
                !FamilyRules.canHaveChild(motherId, mother, fatherId, father, now, campOk, true));
        mother.lastChildTick = -1;
        check("canHaveChild tetto popolazione/letti/cibo/salute rispettati",
                !FamilyRules.canHaveChild(motherId, mother, fatherId, father, now,
                        new FamilyRules.CampContext(10, 10, 2, 20), true)
                && !FamilyRules.canHaveChild(motherId, mother, fatherId, father, now,
                        new FamilyRules.CampContext(5, 10, 0, 20), true)
                && !FamilyRules.canHaveChild(motherId, mother, fatherId, father, now,
                        new FamilyRules.CampContext(5, 10, 2, FamilyConfig.minFoodForChild - 1), true)
                && !FamilyRules.canHaveChild(motherId, mother, fatherId, father, now, campOk, false));
        for (int i = 0; i < FamilyConfig.maxChildrenPerCouple; i++) {
            UUID kid = UUID.randomUUID();
            mother.addChild(kid, "Figlio" + i);
            father.addChild(kid, "Figlio" + i);
        }
        check("canHaveChild tetto figli della coppia raggiunto",
                !FamilyRules.canHaveChild(motherId, mother, fatherId, father, now, campOk, true)
                && FamilyRules.childrenOfCouple(mother, father)
                        == FamilyConfig.maxChildrenPerCouple);
        // Figli di una relazione precedente non bloccano la nuova coppia.
        FamilyData widower = adult();
        FamilyData newPartner = adult();
        UUID widowerId = UUID.randomUUID();
        UUID newPartnerId = UUID.randomUUID();
        widower.partnerId = newPartnerId;
        newPartner.partnerId = widowerId;
        widower.coupleSinceTick = now - 10 * day;
        newPartner.coupleSinceTick = now - 10 * day;
        for (int i = 0; i < FamilyConfig.maxChildrenPerCouple + 2; i++) {
            widower.addChild(UUID.randomUUID(), "Precedente" + i);
        }
        check("figli di relazione precedente non contano nel tetto della nuova coppia",
                FamilyRules.childrenOfCouple(widower, newPartner) == 0
                && FamilyRules.canHaveChild(widowerId, widower, newPartnerId, newPartner,
                        now, campOk, true));
        FamilyData elderPartner = adult();
        elderPartner.ageDays = FamilyConfig.elderDays + 5;
        elderPartner.partnerId = motherId;
        elderPartner.coupleSinceTick = now - 10 * day;
        FamilyData motherForElder = adult();
        motherForElder.partnerId = fatherId;
        motherForElder.coupleSinceTick = now - 10 * day;
        check("canHaveChild con partner anziano rifiutato",
                !FamilyRules.canHaveChild(motherId, motherForElder, fatherId, elderPartner,
                        now, campOk, true));
        check("childrenOfCouple deduplica e ignora null",
                FamilyRules.childrenOfCouple(null, father) == 0);
        FamilyData dupKidsA = adult();
        FamilyData dupKidsB = adult();
        UUID dupKid = UUID.randomUUID();
        dupKidsA.childIds.add(dupKid);
        dupKidsA.childIds.add(dupKid);
        dupKidsA.childIds.add(null);
        dupKidsB.childIds.add(dupKid);
        dupKidsB.childIds.add(dupKid);
        checkEq("childrenOfCouple conta ogni figlio una volta", 1,
                FamilyRules.childrenOfCouple(dupKidsA, dupKidsB));
        check("unionChance in [0,0.85], 0 sotto soglia/NaN, crescente con affinita'",
                FamilyRules.unionChance(10, 10) == 0
                && FamilyRules.unionChance(Float.NaN, 100) == 0
                && FamilyRules.unionChance(60, 60) > 0
                && FamilyRules.unionChance(100, 100) > FamilyRules.unionChance(60, 60)
                && FamilyRules.unionChance(100, 100) <= 0.85);

        section("Famiglia: FamilyData mutazioni");
        FamilyData parentData = adult();
        UUID kidId = UUID.randomUUID();
        parentData.addChild(kidId, "Luca");
        parentData.addChild(kidId, "Luca Rossi");
        parentData.addChild(null, "Nessuno");
        check("addChild deduplica, aggiorna nome, ignora null",
                parentData.childIds.size() == 1
                && parentData.childNames.equals(java.util.List.of("Luca Rossi")));
        FamilyData manyKids = adult();
        for (int i = 0; i < FamilyData.MAX_REMEMBERED_CHILDREN + 5; i++) {
            manyKids.addChild(UUID.randomUUID(), "F" + i);
        }
        checkEq("addChild tetto anti-bloat", FamilyData.MAX_REMEMBERED_CHILDREN,
                manyKids.childIds.size());
        FamilyData baby = new FamilyData();
        FamilyData grandmaSide = adultWithParents(UUID.randomUUID(), UUID.randomUUID());
        FamilyData grandpaSide = adultWithParents(UUID.randomUUID(), null);
        baby.setParents(motherId, "Mamma", grandmaSide, fatherId, "Papa'", grandpaSide);
        check("setParents cattura genitori e nonni noti",
                baby.parentIds[0].equals(motherId) && baby.parentIds[1].equals(fatherId)
                && baby.grandparentIds[0].equals(grandmaSide.parentIds[0])
                && baby.grandparentIds[2].equals(grandpaSide.parentIds[0])
                && baby.grandparentIds[3] == null);
        FamilyData widow = adult();
        widow.partnerId = UUID.randomUUID();
        widow.partnerName = "Giulia";
        widow.surname = "Rossi";
        widow.coupleSinceTick = 123;
        widow.courtshipPartnerId = UUID.randomUUID();
        widow.clearPartner();
        check("clearPartner chiude la coppia ma conserva memoria (nome/cognome)",
                widow.partnerId == null && widow.coupleSinceTick == -1
                && widow.courtshipPartnerId == null
                && widow.partnerName.equals("Giulia") && widow.surname.equals("Rossi")
                && !widow.hasPartner());
        check("surnameForChild preferisce cognome esistente, deterministico col seme",
                Genealogy.surnameForChild(widow, adult(), null).equals("Rossi")
                && Genealogy.surnameForChild(adult(), adult(), RandomSource.create(5))
                        .equals(Genealogy.surnameForChild(adult(), adult(),
                                RandomSource.create(5))));

        section("Famiglia: affinita'");
        Affinity affinity = new Affinity();
        UUID friend = UUID.randomUUID();
        affinity.add(friend, 1000f);
        check("affinity clampata a +100", affinity.get(friend) == Affinity.MAX);
        affinity.add(friend, -1000f);
        check("affinity clampata a -100", affinity.get(friend) == Affinity.MIN);
        affinity.add(friend, Float.NaN);
        affinity.add(null, 50f);
        check("affinity NaN/null ignorati", affinity.get(friend) == Affinity.MIN
                && affinity.get(null) == 0f);
        Affinity memory = new Affinity();
        for (int i = 0; i < Affinity.MAX_REMEMBERED; i++) {
            memory.add(UUID.randomUUID(), 10f + i);
        }
        UUID strongNew = UUID.randomUUID();
        memory.add(strongNew, 90f);
        check("affinity memoria piena: sfratta il legame piu' debole per uno forte",
                memory.size() == Affinity.MAX_REMEMBERED && memory.get(strongNew) == 90f);
        UUID weakNew = UUID.randomUUID();
        memory.add(weakNew, 1f);
        check("affinity memoria piena: legame debole nuovo non ricordato",
                memory.get(weakNew) == 0f && memory.size() == Affinity.MAX_REMEMBERED);
        Affinity decaying = new Affinity();
        UUID fading = UUID.randomUUID();
        decaying.add(fading, 2f);
        decaying.decayDaily();
        decaying.decayDaily();
        check("affinity decade verso 0 e dimentica i legami deboli",
                decaying.get(fading) == 0f && decaying.size() == 0);
        check("isFriend sopra soglia config",
                affinity.isFriend(friend) == (Affinity.MIN >= FamilyConfig.friendshipThreshold));

        section("Famiglia: interessi infantili e genio");
        int[] scores = new int[ChildhoodInterests.Interest.values().length];
        ChildhoodInterests.recordPlay(scores, ChildhoodInterests.Interest.MECHANICS,
                false, RandomSource.create(3));
        int normalGain = scores[ChildhoodInterests.Interest.MECHANICS.ordinal()];
        int[] geniusScores = new int[scores.length];
        ChildhoodInterests.recordPlay(geniusScores, ChildhoodInterests.Interest.MECHANICS,
                true, RandomSource.create(3));
        check("recordPlay fa crescere l'interesse giocato, genio almeno quanto normale",
                normalGain > 0
                && geniusScores[ChildhoodInterests.Interest.MECHANICS.ordinal()] >= normalGain);
        int[] capped = new int[scores.length];
        Arrays.fill(capped, 1000);
        ChildhoodInterests.recordPlay(capped, ChildhoodInterests.Interest.ART,
                true, RandomSource.create(1));
        check("recordPlay tetto 1000 e mai negativo",
                Arrays.stream(capped).allMatch(v -> v >= 0 && v <= 1000));
        int[] giftScores = new int[scores.length];
        for (int i = 0; i < 20; i++) {
            ChildhoodInterests.recordGift(giftScores, ChildhoodInterests.Interest.NATURE);
        }
        checkEq("recordGift tetto punti-regalo (niente forzatura col spam)",
                ChildhoodInterests.GIFT_SCORE_CAP,
                giftScores[ChildhoodInterests.Interest.NATURE.ordinal()]);
        FamilyData gifted = adult();
        check("recordGift con cooldown: secondo regalo ravvicinato senza effetto",
                ChildhoodInterests.recordGift(gifted, ChildhoodInterests.Interest.STUDY, 1000)
                && !ChildhoodInterests.recordGift(gifted, ChildhoodInterests.Interest.STUDY, 2000)
                && gifted.lastGiftTick == 1000);
        check("dominant solo sopra soglia minima",
                ChildhoodInterests.dominant(new int[scores.length]) == null
                && ChildhoodInterests.dominant(giftScores)
                        == ChildhoodInterests.Interest.NATURE);
        check("professionBonus in [0,60]",
                ChildhoodInterests.professionBonus(capped,
                        CreativeGenius.NewProfession.REDSTONE_ENGINEER) <= 60
                && ChildhoodInterests.professionBonus(null,
                        CreativeGenius.NewProfession.ARTIST) == 0);
        check("pickToyInterest deterministico col seme, null rng senza crash",
                ChildhoodInterests.pickToyInterest(giftScores, 50, RandomSource.create(9))
                        == ChildhoodInterests.pickToyInterest(giftScores, 50,
                                RandomSource.create(9))
                && ChildhoodInterests.pickToyInterest(giftScores, 50, null) != null);

        check("effectiveGeniusChance pity crescente e clampata a 1",
                CreativeGenius.effectiveGeniusChance(-1) == FamilyConfig.geniusChance
                && CreativeGenius.effectiveGeniusChance(
                        FamilyConfig.geniusPityStartBirths) > FamilyConfig.geniusChance
                && CreativeGenius.effectiveGeniusChance(100000) == 1.0);
        UUID childId = UUID.randomUUID();
        check("rollAtBirth da UUID deterministico (ricaricare non ri-tira il destino)",
                CreativeGenius.rollAtBirth(childId).equals(CreativeGenius.rollAtBirth(childId)));
        String traitsViolation = null;
        int geniuses = 0;
        for (int i = 0; i < 5000; i++) {
            CreativeGenius.Traits traits = CreativeGenius.rollAtBirth(
                    new UUID(i * 7919L, i * 104729L));
            if (traits.creativity() < 0 || traits.creativity() > 100
                    || traits.intelligence() < 0 || traits.intelligence() > 100
                    || (traits.genius() && (traits.creativity() < 70
                            || traits.intelligence() < 70))) {
                traitsViolation = "i=" + i + " traits=" + traits;
                break;
            }
            if (traits.genius()) geniuses++;
        }
        check("rollAtBirth tratti in range, genio solo con tratti alti",
                traitsViolation == null, String.valueOf(traitsViolation));
        check("frequenza genio vicina a geniusChance su 5000 nascite (3%-15%)",
                geniuses > 150 && geniuses < 750, "geni=" + geniuses);
        boolean spawnedGenius = false;
        for (int i = 0; i < 1000; i++) {
            if (CreativeGenius.rollForSpawnedAdult(RandomSource.create(i)).genius()) {
                spawnedGenius = true;
            }
        }
        check("adulto spawnato mai genio a sorpresa", !spawnedGenius);
        Set<CreativeGenius.NewProfession> unlocked = new HashSet<>(Set.of(
                CreativeGenius.NewProfession.ARCHITECT,
                CreativeGenius.NewProfession.ARTIST));
        CreativeGenius.NewProfession chosen = CreativeGenius.chooseProfession(
                new CreativeGenius.Traits(90, 90, true), null, unlocked,
                RandomSource.create(4));
        check("chooseProfession riempie un vuoto culturale se esiste",
                chosen != null && !unlocked.contains(chosen));
        Set<CreativeGenius.NewProfession> village = new HashSet<>();
        check("unlockForVillage idempotente (true solo la prima volta)",
                CreativeGenius.unlockForVillage(village, chosen)
                && !CreativeGenius.unlockForVillage(village, chosen)
                && !CreativeGenius.unlockForVillage(null, chosen));
        check("canBuildAutomation tetto per campo",
                CreativeGenius.canBuildAutomation(FamilyConfig.maxAutomationsPerCamp - 1)
                && !CreativeGenius.canBuildAutomation(FamilyConfig.maxAutomationsPerCamp));

        section("Cultura: profilo derivato e cronaca");
        String cultureViolation = null;
        for (String kind : new String[]{"costa", "montagna", "deserto", "foresta", "neve",
                "palude", "pianura", "sconosciuto", null}) {
            for (String job : new String[]{"costruttore", "mercante", "artist",
                    "redstone_engineer", "", null}) {
                int[] target = CultureProfile.targetValues(kind, job, 100, 100,
                        Set.of("difesa", "prima_impresa", "primo_genio", "festa"));
                for (int value : target) {
                    if (value < 0 || value > 100) {
                        cultureViolation = "kind=" + kind + " job=" + job
                                + " values=" + Arrays.toString(target);
                    }
                }
            }
        }
        check("targetValues sempre in [0,100]", cultureViolation == null,
                String.valueOf(cultureViolation));
        check("targetValues deterministico a parita' di fatti",
                Arrays.equals(CultureProfile.targetValues("costa", "mercante", 5, 1, Set.of()),
                        CultureProfile.targetValues("costa", "mercante", 5, 1, Set.of())));
        CultureProfile profile = new CultureProfile();
        int[] target = {100, 0, 50, 90, 10, 50};
        profile.driftToward(target, 2);
        check("driftToward muove al massimo step per valore",
                Arrays.equals(profile.values, new int[]{52, 48, 50, 52, 48, 50}));
        CultureProfile negativeStep = new CultureProfile();
        negativeStep.driftToward(new int[]{50, 50, 50, 50, 50, 50}, -2);
        check("driftToward step negativo no-op",
                Arrays.equals(negativeStep.values, new int[]{50, 50, 50, 50, 50, 50}));
        CultureProfile chronicle = new CultureProfile();
        check("cronaca: prime volte una volta sola",
                chronicle.record(1, "fondazione", "Fondato il campo", 24)
                && !chronicle.record(2, "fondazione", "Di nuovo", 24)
                && chronicle.chronicle.size() == 1);
        for (int i = 0; i < 30; i++) {
            chronicle.record(10 + i, "festa", "Festa " + i, 8);
        }
        check("cronaca: tetto rispettato, prime volte mai sfrattate",
                chronicle.chronicle.size() <= 8 && chronicle.hasKind("fondazione"));
        check("colorFor sempre un colore ammesso e deterministico",
                CultureProfile.COLORS.contains(CultureProfile.colorFor("costa", 12345))
                && CultureProfile.colorFor("costa", 12345)
                        .equals(CultureProfile.colorFor("costa", 12345)));

        section("Config: clamp e round-trip properties");
        Properties familyProps = new Properties();
        familyProps.setProperty("babyDays", "10");
        familyProps.setProperty("childDays", "5");   // sotto babyDays: deve salire
        familyProps.setProperty("teenDays", "NaN");
        familyProps.setProperty("geniusChance", "7");
        familyProps.setProperty("maxChildrenPerCouple", "-3");
        familyProps.setProperty("courtshipThreshold", "999");
        double babyWas = FamilyConfig.babyDays;
        double childWas = FamilyConfig.childDays;
        double teenWas = FamilyConfig.teenDays;
        double elderWas = FamilyConfig.elderDays;
        double geniusWas = FamilyConfig.geniusChance;
        int maxChildrenWas = FamilyConfig.maxChildrenPerCouple;
        float courtshipWas = FamilyConfig.courtshipThreshold;
        try {
            FamilyConfig.load(familyProps);
            check("FamilyConfig.load soglie eta' monotone e valori clampati",
                    FamilyConfig.babyDays < FamilyConfig.childDays
                    && FamilyConfig.childDays < FamilyConfig.teenDays
                    && FamilyConfig.teenDays < FamilyConfig.elderDays
                    && FamilyConfig.geniusChance <= 1.0
                    && FamilyConfig.maxChildrenPerCouple >= 0
                    && FamilyConfig.courtshipThreshold <= 100f);
            Properties written = new Properties();
            FamilyConfig.writeTo(written);
            double babyLoaded = FamilyConfig.babyDays;
            FamilyConfig.babyDays = 2;
            FamilyConfig.load(written);
            check("FamilyConfig writeTo/load round-trip",
                    FamilyConfig.babyDays == babyLoaded);
        } finally {
            FamilyConfig.babyDays = babyWas;
            FamilyConfig.childDays = childWas;
            FamilyConfig.teenDays = teenWas;
            FamilyConfig.elderDays = elderWas;
            FamilyConfig.geniusChance = geniusWas;
            FamilyConfig.maxChildrenPerCouple = maxChildrenWas;
            FamilyConfig.courtshipThreshold = courtshipWas;
        }
        Properties cultureProps = new Properties();
        cultureProps.setProperty("festivalIntervalDays", "1");
        cultureProps.setProperty("festivalAffinityBonus", "999");
        cultureProps.setProperty("chronicleMaxEntries", "garbage");
        int intervalWas = CultureConfig.festivalIntervalDays;
        int bonusWas = CultureConfig.festivalAffinityBonus;
        int chronicleWas = CultureConfig.chronicleMaxEntries;
        try {
            CultureConfig.load(cultureProps);
            check("CultureConfig.load clamp e valori malformati ignorati",
                    CultureConfig.festivalIntervalDays >= 7
                    && CultureConfig.festivalAffinityBonus <= 20
                    && CultureConfig.chronicleMaxEntries == chronicleWas);
        } finally {
            CultureConfig.festivalIntervalDays = intervalWas;
            CultureConfig.festivalAffinityBonus = bonusWas;
            CultureConfig.chronicleMaxEntries = chronicleWas;
        }
    }
}
