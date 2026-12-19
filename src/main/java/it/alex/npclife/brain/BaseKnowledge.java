package it.alex.npclife.brain;

/**
 * Memoria base innata, uguale per tutti, NON duplicata in NBT per NPC.
 * Solo basi di sopravvivenza Minecraft. Nether, portali e avanzato NON
 * sono qui: vanno scoperti nel mondo (esperienza, geni, cultura).
 * L'esperienza personale (reward/punishment, luoghi, relazioni) la modula.
 * Bambini: base parziale che cresce con eta'/insegnamento (knowledgeLevel).
 */
public final class BaseKnowledge {
    private BaseKnowledge() {}

    /** Catena materiali: legno -> pietra -> ferro. Tier 1/2/3. */
    public static int toolTier(String material) {
        return switch (material) {
            case "wood" -> 1; case "stone" -> 2; case "iron" -> 3; default -> 0;
        };
    }

    /** Vale la pena craftare questo tier avendo gia' currentTier? */
    public static boolean shouldUpgrade(int currentTier, int availableTier) {
        return availableTier > currentTier;
    }

    /** Attrezzo giusto per blocco: 0 mano,1 ascia,2 piccone,3 pala,4 spada. */
    public static int rightTool(String blockKind) {
        return switch (blockKind) {
            case "log", "planks" -> 1;
            case "stone", "coal", "iron", "ore" -> 2;
            case "dirt", "sand", "gravel" -> 3;
            default -> 0;
        };
    }

    /** Ricette essenziali: materiale principale e quantita' per attrezzo. */
    public static int toolMaterialCost(String tool) {
        return switch (tool) {
            case "pickaxe", "axe" -> 3;
            case "sword" -> 2;
            case "shovel" -> 1;
            case "shield" -> 6; // assi + 1 ferro
            case "bed" -> 3;    // lana + 3 assi
            case "door" -> 6;
            case "fence" -> 4;
            case "chest" -> 8;
            case "crafting_table" -> 4;
            case "furnace" -> 8; // cobblestone
            case "torch" -> 1;   // carbone + bastone -> 4
            default -> 0;
        };
    }

    /** Pericoli noti e risposta base. */
    public static String dangerResponse(String danger) {
        return switch (danger) {
            case "fire", "lava", "cactus" -> "allontanati subito, anello di sicurezza";
            case "creeper" -> "fuggi, mai corpo a corpo";
            case "skeleton", "phantom" -> "scudo alzato, strafe, riparo sotto tetto";
            case "zombie" -> "combatti solo con odds buone, altrimenti casa/luce";
            case "deep_water" -> "esci verso riva/casa";
            case "night" -> "rientra, luce, letto, porta chiusa";
            case "hunger" -> "mangia, condividi, cassa comune";
            default -> "osserva, prudenza, impara";
        };
    }

    /** Livello conoscenza per eta': bambino parziale, adulto pieno. */
    public static double knowledgeLevel(boolean minor, boolean teen) {
        return minor ? 0.35 : teen ? 0.7 : 1.0;
    }

    /** Schema insediamento per fase (vedi design_modelli_insediamento). */
    public static String settlementSchema(String phase) {
        return switch (phase) {
            case "campo" -> "falo centrale, capanne intorno, cassa/banco comuni, recinto, orto, sentiero";
            case "villaggio" -> "piazza, case lungo sentieri, negozi sulla piazza, magazzino, pozzo, campi fuori";
            case "citta" -> "quartieri, mercato centrale, mura/porte, edifici pubblici, strade";
            case "grande_citta" -> "distretti specializzati, viali, infrastrutture";
            default -> "campo";
        };
    }
}
