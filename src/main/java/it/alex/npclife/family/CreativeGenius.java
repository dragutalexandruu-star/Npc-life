package it.alex.npclife.family;

import java.util.EnumSet;
import net.minecraft.util.RandomSource;
import java.util.Set;
import java.util.UUID;

/**
 * "Geni creativi" (idea di Alex, 18/12/2026): circa 4 bambini su 50 (8%)
 * nascono con un talento creativo fuori dal comune. Invece di ereditare il
 * mestiere dei genitori, in adolescenza INVENTANO un lavoro nuovo proprio e
 * fanno evolvere culturalmente il villaggio: nuove professioni sbloccate per
 * la comunita', edifici speciali, tecnologie (redstone/automazioni).
 * Vedi design_famiglia.md §14.
 *
 * Logica pura: l'integrazione chiama rollAtBirth alla nascita, sceglie la
 * professione a inizio adolescenza con chooseProfession guidata dagli
 * interessi infantili (§15), e in v2 ricava le professioni gia' sbloccate
 * scansionando gli NPC del campo (niente registro nuovo: vedi patch §6;
 * il registro villaggio persistente e' v3).
 */
public final class CreativeGenius {
    private CreativeGenius() {}

    /** Professioni nuove che un genio puo' inventare (oltre ai mestieri v1). Ordine stabile. */
    public enum NewProfession {
        ARCHITECT,          // case piu' belle/complesse, edifici speciali
        REDSTONE_ENGINEER,  // porte automatiche, fattorie automatiche, trappole, illuminazione
        INVENTOR,           // utensili/dispositivi nuovi per il campo
        ARTIST,             // decorazioni, statue, giardini, insegne
        CARTOGRAPHER,       // esplora e mappa: strade, segnali, mappe per il player
        ALCHEMIST           // pozioni, cura, fertilizzanti
    }

    /**
     * Tiro alla nascita: probabilita' configurabile (default 8% = 4 su 50).
     * Ritorna i tratti (creativita'/intelligenza 0..100) da salvare in
     * FamilyData; genio solo se entrambi alti.
     */
    public record Traits(int creativity, int intelligence, boolean genius) {}

    /**
     * Probabilita' genio effettiva con pity: dopo
     * FamilyConfig.geniusPityStartBirths nascite consecutive senza genio
     * sale di geniusPityStep a nascita fino a 1 (garanzia entro ~42
     * nascite coi default; a 8% puro, P(nessun genio in 50) ~1.5% e un
     * campo piccolo poteva non vederne mai uno). birthsSinceLastGenius
     * negativo/ignoto = probabilita' base.
     */
    public static double effectiveGeniusChance(int birthsSinceLastGenius) {
        double base = FamilyConfig.geniusChance;
        if (!Double.isFinite(base)) base = 0.08;
        base = Math.max(0.0, Math.min(1.0, base));
        int pityStart = FamilyConfig.geniusPityStartBirths;
        double step = FamilyConfig.geniusPityStep;
        if (pityStart <= 0 || !Double.isFinite(step) || step <= 0
                || birthsSinceLastGenius < pityStart) {
            return base;
        }
        return Math.min(1.0, base + (birthsSinceLastGenius - pityStart + 1) * step);
    }

    public static Traits rollAtBirth(RandomSource rng) {
        return rollAtBirth(rng, -1);
    }

    /**
     * Come {@link #rollAtBirth(RandomSource)} con pity: l'integrazione deve
     * tenere il contatore nascite-senza-genio per campo (registro campo,
     * file condiviso) e azzerarlo quando nasce un genio.
     */
    public static Traits rollAtBirth(RandomSource rng, int birthsSinceLastGenius) {
        if (rng == null) rng = RandomSource.create();
        boolean genius = rng.nextDouble() < effectiveGeniusChance(birthsSinceLastGenius);
        if (genius) {
            // Geni: tratti alti ma non identici (70..100).
            return new Traits(70 + rng.nextInt(31), 70 + rng.nextInt(31), true);
        }
        // Bambini normali: tratti distribuiti 10..80, possono comunque
        // essere bravi nel mestiere ereditato/assegnato.
        return new Traits(10 + rng.nextInt(71), 10 + rng.nextInt(71), false);
    }

    /**
     * Come {@link #rollAtBirth(RandomSource)} ma deterministico dall'UUID del
     * bambino: ricaricare il mondo non ri-tira il destino (design §14.1).
     * Da usare alla nascita; il risultato va comunque salvato in NBT.
     */
    public static Traits rollAtBirth(UUID childId, int birthsSinceLastGenius) {
        long seed = childId == null ? 0L
                : childId.getMostSignificantBits() ^ childId.getLeastSignificantBits()
                        ^ 0x4E50434C494645L;
        return rollAtBirth(RandomSource.create(seed), birthsSinceLastGenius);
    }

    public static Traits rollAtBirth(UUID childId) {
        long seed = childId == null ? 0L
                : childId.getMostSignificantBits() ^ childId.getLeastSignificantBits()
                        ^ 0x4E50434C494645L; // sale "NPCLIFE": niente correlazioni con altri tiri
        return rollAtBirth(RandomSource.create(seed));
    }

    /** Tratti di un adulto spawnato (campo/viandante): mai genio "a sorpresa" da adulto. */
    public static Traits rollForSpawnedAdult(RandomSource rng) {
        if (rng == null) rng = RandomSource.create();
        return new Traits(10 + rng.nextInt(71), 10 + rng.nextInt(71), false);
    }

    /**
     * Scelta del nuovo mestiere a inizio adolescenza: pesata sui tratti e su
     * cio' che il villaggio NON ha ancora (un genio riempie un vuoto
     * culturale). alreadyUnlocked = professioni gia' presenti nel campo
     * (null = nessuna). Non ritorna mai null.
     */
    public static NewProfession chooseProfession(Traits t, Set<NewProfession> alreadyUnlocked, RandomSource rng) {
        return chooseProfession(t, null, alreadyUnlocked, rng);
    }

    /**
     * Variante guidata dal gioco infantile (§15): la professione inventata
     * nasce da cio' con cui il bambino giocava. Chi giocava con la redstone
     * tende a diventare ingegnere redstone; tratti e vuoto culturale del
     * villaggio restano fattori, ma la passione infantile pesa di piu'.
     */
    public static NewProfession chooseProfession(Traits t, int[] childhoodInterests,
                                                 Set<NewProfession> alreadyUnlocked, RandomSource rng) {
        if (rng == null) rng = RandomSource.create();
        Traits traits = t == null ? new Traits(40, 40, false) : t;
        Set<NewProfession> unlocked = alreadyUnlocked == null ? Set.of() : alreadyUnlocked;
        EnumSet<NewProfession> missing = EnumSet.allOf(NewProfession.class);
        missing.removeAll(unlocked);
        // Se il villaggio ha gia' tutto, il genio raffina una professione
        // esistente (livello superiore) invece di duplicarla a vuoto.
        Set<NewProfession> pool = missing.isEmpty() ? unlocked : missing;
        if (pool.isEmpty()) pool = EnumSet.allOf(NewProfession.class);
        NewProfession best = null;
        double bestScore = -1;
        for (NewProfession p : pool) {
            double score = switch (p) {
                case ARCHITECT, ARTIST -> traits.creativity() * 1.2 + traits.intelligence() * 0.4;
                case REDSTONE_ENGINEER, INVENTOR, ALCHEMIST -> traits.intelligence() * 1.2 + traits.creativity() * 0.6;
                case CARTOGRAPHER -> (traits.creativity() + traits.intelligence()) * 0.7;
            };
            score += ChildhoodInterests.professionBonus(childhoodInterests, p);
            score += rng.nextDouble() * 25; // personalita': non sempre prevedibile
            if (score > bestScore) { bestScore = score; best = p; }
        }
        return best == null ? NewProfession.ARCHITECT : best;
    }

    /**
     * Lo sblocco culturale: quando un genio adulto esercita la nuova
     * professione nel campo, quella professione diventa disponibile per la
     * comunita' (apprendisti normali possono impararla, edifici/tecnologie
     * associati si sbloccano). Ritorna true solo la prima volta (annuncio
     * al player: "Giulia ha inventato l'ingegneria redstone!").
     * In v2 il set e' derivato dagli NPC del campo a ogni controllo raro;
     * la persistenza storica ("l'ha portata Giulia, seconda generazione")
     * arriva col registro villaggio v3.
     */
    public static boolean unlockForVillage(Set<NewProfession> villageProfessions, NewProfession p) {
        return villageProfessions != null && p != null && villageProfessions.add(p);
    }

    // ---------- Testi / mapping v2 ----------

    /** Nome italiano della professione, per annunci e dialoghi. */
    public static String labelIt(NewProfession p) {
        if (p == null) return "";
        return switch (p) {
            case ARCHITECT -> "architetto";
            case REDSTONE_ENGINEER -> "ingegnere redstone";
            case INVENTOR -> "inventore";
            case ARTIST -> "artista";
            case CARTOGRAPHER -> "esploratore-cartografo";
            case ALCHEMIST -> "alchimista";
        };
    }

    /**
     * Mestiere-comportamento v1 che il genio esercita in v2 mentre la sua
     * professione nuova e' ancora soprattutto identita'/annuncio/sblocco:
     * le automazioni redstone vere, le mappe e le pozioni sono v3 (design
     * §14.4). La professione inventata resta in FamilyData.inventedProfession
     * e NON va scritta nel campo {@code job} (lo switch di tick() v1 manda
     * ogni job ignoto nel ramo esploratore).
     */
    public static String behaviorJob(NewProfession p) {
        if (p == null) return "costruttore";
        return switch (p) {
            case ARCHITECT, REDSTONE_ENGINEER, INVENTOR, ARTIST -> "costruttore";
            case CARTOGRAPHER -> "esploratore";
            case ALCHEMIST -> "raccoglitore";
        };
    }

    /** Oggetto-simbolo in mano del giovane genio (id oggetto, solo visuale). */
    public static String symbolItemId(NewProfession p) {
        if (p == null) return "";
        return switch (p) {
            case ARCHITECT -> "minecraft:oak_planks";
            case REDSTONE_ENGINEER -> "minecraft:redstone";
            case INVENTOR -> "minecraft:piston";
            case ARTIST -> "minecraft:red_wool";
            case CARTOGRAPHER -> "minecraft:compass";
            case ALCHEMIST -> "minecraft:glass_bottle";
        };
    }

    // --- Limiti performance redstone/automazioni (design §14.5, v3) ---
    /** Max dispositivi redstone attivi per campo (porte/fattorie/trap). */
    public static boolean canBuildAutomation(int activeAutomationsInCamp) {
        return activeAutomationsInCamp < FamilyConfig.maxAutomationsPerCamp;
    }
}
