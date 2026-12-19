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

    // --- Cibo: commestibile, cottura, ricette, procurarsi cibo ---

    /**
     * Classificazione cibo: "pronto" sicuro, "crudo" da cuocere,
     * "rischio" fame/veleno se crudo, "mai" non mangiare mai,
     * "ingrediente" non si mangia cosi'.
     */
    public static String foodKind(String item) {
        return switch (item) {
            case "bread", "apple", "cooked_beef", "cooked_porkchop",
                 "cooked_chicken", "cooked_mutton", "cooked_rabbit",
                 "cooked_cod", "cooked_salmon", "baked_potato",
                 "sweet_berries", "carrot", "melon_slice", "cookie",
                 "pumpkin_pie", "mushroom_stew", "dried_kelp" -> "pronto";
            case "beef", "porkchop", "mutton", "rabbit", "cod", "salmon",
                 "potato" -> "crudo";
            case "chicken", "rotten_flesh", "spider_eye" -> "rischio";
            case "poisonous_potato", "pufferfish" -> "mai";
            case "wheat", "egg", "milk_bucket", "sugar", "cocoa_beans",
                 "wheat_seeds", "beetroot_seeds" -> "ingrediente";
            default -> "sconosciuto";
        };
    }

    /** Risultato cottura (fornace/fumicatore/falo'), "" se non si cuoce. */
    public static String cookResult(String item) {
        return switch (item) {
            case "beef" -> "cooked_beef";
            case "porkchop" -> "cooked_porkchop";
            case "chicken" -> "cooked_chicken";
            case "mutton" -> "cooked_mutton";
            case "rabbit" -> "cooked_rabbit";
            case "potato" -> "baked_potato";
            case "cod" -> "cooked_cod";
            case "salmon" -> "cooked_salmon";
            default -> "";
        };
    }

    /** Ricette cibo essenziali: ingrediente principale e quantita'. */
    public static int foodRecipeCost(String food) {
        return switch (food) {
            case "bread" -> 3;        // 3 grano
            case "cake" -> 3;         // 3 grano + 3 latte + 2 zucchero + 1 uovo
            case "cookie" -> 2;       // 2 grano + 1 cacao -> 8
            case "pumpkin_pie" -> 1;  // zucca + zucchero + uovo
            case "mushroom_stew" -> 2; // fungo rosso + marrone + ciotola
            case "bucket" -> 3;       // 3 lingotti, per mungitura
            case "shears" -> 2;       // 2 lingotti, per tosatura
            default -> 0;
        };
    }

    /** Dove procurarsi cibo, in ordine di preferenza rispettosa. */
    public static String foodSource(String need) {
        return switch (need) {
            case "carne" -> "caccia solo se popolazione sopra soglia, lascia riproduttori, mai cuccioli";
            case "latte" -> "secchio sulla mucca; latte toglie veleno ed effetti";
            case "lana" -> "tosatura pecora con cesoie, non ucciderla per la lana";
            case "uova" -> "raccogli uova cadute vicino ai polli";
            case "bacche" -> "cespuglio maturo, lascia ricrescere";
            case "mele" -> "raccogli mele cadute dalle foglie";
            case "orto" -> "carote/patate/grano/barbabietole maturi, ripianta semi";
            case "pane" -> "3 grano al banco da lavoro";
            case "cottura" -> "falo senza combustibile, fornace/fumicatore con carbone o legno";
            default -> "cassa comune, compagni, raccolta";
        };
    }

    /** Soglia popolazione per cacciare una specie (riproduttori salvi). */
    public static int huntPopulationThreshold(String species) {
        return switch (species) {
            case "sheep" -> 8; // la pecora serve viva per la lana
            case "cow", "pig", "chicken" -> 6;
            default -> Integer.MAX_VALUE; // altre specie: non cacciare
        };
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
