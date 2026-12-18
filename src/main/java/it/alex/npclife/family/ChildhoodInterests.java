package it.alex.npclife.family;

import java.util.Map;
import net.minecraft.util.RandomSource;

/**
 * Gioco infantile e interessi (idea di Alex, 18/12/2026): TUTTI i bambini
 * giocano con oggetti diversi trovati intorno a casa/campo (un pezzo di
 * redstone, blocchi di legno, fiori, un libro, una bussola...) e giocando
 * scoprono le loro passioni. L'interesse accumulato da piccolo influenza il
 * futuro: il genio creativo inventa il lavoro nuovo a partire da cio' con
 * cui giocava (redstone -> automazioni), il bambino normale eredita il
 * mestiere dei genitori ma l'interesse colora personalita', hobby e scelte.
 * Vedi design_famiglia.md §15.
 *
 * Logica pura: i punteggi vivono in FamilyData.childhoodInterests (array
 * indicizzato per Interest.ordinal()), il giocattolo corrente e' solo
 * visuale in mano (favoriteToy), niente entita'-oggetto nel mondo e mai
 * redstone vera accesa dai bambini.
 */
public final class ChildhoodInterests {
    private ChildhoodInterests() {}

    /** Domini di interesse scoperti giocando. Ordine = indici NBT: NON riordinare. */
    public enum Interest {
        MECHANICS,    // redstone, leve, pistoni -> ingegnere/inventore
        BUILDING,     // blocchi, assi -> architetto/costruttore
        NATURE,       // fiori, semi -> contadino/artista/alchimista
        STUDY,        // libri, carta -> alchimista/cartografo
        EXPLORATION,  // bussola, mappa -> esploratore-cartografo
        MINING,       // pietra, ferro -> minatore/fabbro
        GUARD,        // spada di legno -> guardiano
        COOKING,      // pane, ingredienti -> cuoco/mercante
        ART           // lana colorata, tinture -> artista/sarto
    }

    /**
     * Catalogo giocattoli: id oggetto Minecraft -> interesse che alimenta.
     * Usato per il regalo del player (click destro con l'oggetto in mano) e
     * come riferimento per cio' che un bambino puo' trovare intorno a casa.
     */
    public static final Map<String, Interest> TOYS = Map.ofEntries(
            Map.entry("minecraft:redstone", Interest.MECHANICS),
            Map.entry("npclife:toy_top", Interest.MECHANICS),
            Map.entry("minecraft:lever", Interest.MECHANICS),
            Map.entry("minecraft:piston", Interest.MECHANICS),
            Map.entry("minecraft:redstone_torch", Interest.MECHANICS),
            Map.entry("minecraft:oak_planks", Interest.BUILDING),
            Map.entry("minecraft:bricks", Interest.BUILDING),
            Map.entry("minecraft:poppy", Interest.NATURE),
            Map.entry("minecraft:wheat_seeds", Interest.NATURE),
            Map.entry("minecraft:sweet_berries", Interest.NATURE),
            Map.entry("minecraft:book", Interest.STUDY),
            Map.entry("minecraft:paper", Interest.STUDY),
            Map.entry("minecraft:compass", Interest.EXPLORATION),
            Map.entry("minecraft:map", Interest.EXPLORATION),
            Map.entry("minecraft:clock", Interest.EXPLORATION),
            Map.entry("minecraft:cobblestone", Interest.MINING),
            Map.entry("minecraft:iron_ingot", Interest.MINING),
            Map.entry("minecraft:coal", Interest.MINING),
            Map.entry("minecraft:wooden_sword", Interest.GUARD),
            Map.entry("minecraft:bread", Interest.COOKING),
            Map.entry("minecraft:cake", Interest.COOKING),
            Map.entry("minecraft:red_wool", Interest.ART),
            Map.entry("minecraft:blue_dye", Interest.ART));

    /** Interesse alimentato da un oggetto, null se non e' un giocattolo noto. */
    public static Interest interestOfToy(String itemId) {
        return itemId == null ? null : TOYS.get(itemId);
    }

    /** Giocattolo-simbolo mostrato in mano per un interesse (id oggetto). */
    public static String defaultToyId(Interest interest) {
        if (interest == null) return "";
        return switch (interest) {
            case MECHANICS -> "minecraft:redstone";
            case BUILDING -> "minecraft:oak_planks";
            case NATURE -> "minecraft:poppy";
            case STUDY -> "minecraft:book";
            case EXPLORATION -> "minecraft:compass";
            case MINING -> "minecraft:cobblestone";
            case GUARD -> "minecraft:wooden_sword";
            case COOKING -> "minecraft:bread";
            case ART -> "minecraft:red_wool";
        };
    }

    /** Punteggio sicuro (array null/corto da NBT vecchio o editato = 0). */
    public static int score(int[] scores, Interest interest) {
        if (scores == null || interest == null || interest.ordinal() >= scores.length) return 0;
        return Math.max(0, scores[interest.ordinal()]);
    }

    /**
     * Una sessione di gioco: l'interesse del giocattolo cresce, gli altri
     * decadono lentamente (le passioni vere restano, i capricci passano).
     * I geni accumulano piu' in fretta e in profondita': e' cosi' che il
     * player li riconosce, dal gioco quotidiano, non da un'etichetta.
     * Chiamata poche volte al giorno dal tick esistente: costo ~zero.
     */
    public static void recordPlay(int[] scores, Interest played, boolean genius, RandomSource rng) {
        if (scores == null || played == null || rng == null) return;
        if (played.ordinal() >= scores.length) return;
        double gain = FamilyConfig.interestGainPerPlay;
        if (!Double.isFinite(gain) || gain < 0) gain = 0;
        if (genius) {
            double mult = FamilyConfig.geniusInterestMultiplier;
            gain *= Double.isFinite(mult) && mult > 0 ? mult : 1.0;
        }
        gain *= 0.8 + rng.nextDouble() * 0.4; // giornate diverse
        for (int i = 0; i < scores.length; i++) {
            if (i == played.ordinal()) {
                scores[i] = Math.min(1000, Math.max(0, scores[i]) + (int) Math.round(gain));
            } else if (scores[i] > 0 && rng.nextDouble() < FamilyConfig.interestDecayChance) {
                scores[i]--;
            }
        }
    }

    /**
     * Tetto punti raggiungibile coi soli regali: oltre, deve confermare il
     * gioco vero. Senza, il player poteva spammare giocattoli (+15 l'uno)
     * e forzare interesse dominante e professione del genio.
     */
    public static final int GIFT_SCORE_CAP = 60;

    /**
     * Regalo-giocattolo del player: spinta dolce, mai forzatura del destino.
     * Ritorna true se il regalo ha avuto effetto (sotto il tetto-regali).
     * Nota: la firma storica senza tick non puo' applicare un cooldown
     * temporale; per quello usare l'overload con FamilyData.
     */
    public static boolean recordGift(int[] scores, Interest gifted) {
        if (scores == null || gifted == null || gifted.ordinal() >= scores.length) return false;
        int i = gifted.ordinal();
        int current = Math.max(0, scores[i]);
        if (current >= GIFT_SCORE_CAP) return false;
        int boost = Math.max(0, FamilyConfig.giftInterestBoost);
        scores[i] = Math.min(GIFT_SCORE_CAP, current + boost);
        return boost > 0;
    }

    /**
     * Regalo con cooldown temporale (FamilyConfig.giftCooldownTicks),
     * persistito in FamilyData.lastGiftTick: al massimo un regalo efficace
     * per periodo, anche ricaricando il mondo. Ritorna false (senza mutare
     * nulla) se in cooldown o gia' al tetto-regali: l'integrazione puo'
     * usarlo per NON consumare l'oggetto del player.
     */
    public static boolean recordGift(FamilyData data, Interest gifted, long nowTick) {
        if (data == null || gifted == null) return false;
        long cooldown = Math.max(0L, FamilyConfig.giftCooldownTicks);
        if (data.lastGiftTick >= 0 && nowTick - data.lastGiftTick < cooldown) return false;
        if (!recordGift(data.childhoodInterests, gifted)) return false;
        data.lastGiftTick = nowTick;
        return true;
    }

    /** Interesse dominante (la passione emersa dal gioco), null se nessuno. */
    public static Interest dominant(int[] scores) {
        Interest best = null;
        int bestScore = FamilyConfig.minInterestToMatter;
        for (Interest in : Interest.values()) {
            int s = score(scores, in);
            if (s > bestScore) {
                bestScore = s;
                best = in;
            }
        }
        return best;
    }

    /**
     * Con cosa gioca oggi il bambino: pesato sugli interessi gia' accumulati
     * (chi ama la redstone la cerca di nuovo), con la curiosita'/creativita'
     * che appiattisce i pesi (prova cose nuove). E' il meccanismo che rende
     * la passione OSSERVABILE: stesso giocattolo in mano, giorno dopo giorno.
     */
    public static Interest pickToyInterest(int[] scores, int creativity, RandomSource rng) {
        Interest[] all = Interest.values();
        if (rng == null) {
            Interest dominant = dominant(scores);
            return dominant != null ? dominant : all[0];
        }
        double curiosity = Math.max(0, Math.min(100, creativity)) / 100.0;
        double total = 0;
        double[] weights = new double[all.length];
        for (int i = 0; i < all.length; i++) {
            // Peso ripido (superlineare) sulla passione accumulata: con il
            // vecchio score/12 lineare, ~20 sessioni prima dell'adolescenza
            // (4-6/giorno) non bastavano a far emergere una passione vera
            // (base curiosita' ~2.7 a testa su 9 interessi schiacciava il
            // segnale) e la professione del genio restava quasi casuale.
            // Ora: score 30 -> ~+9, 60 -> ~+36, 100 -> ~+100 sopra la
            // base: chi gioca 3-4 volte con la stessa cosa la cerca di
            // nuovo, e la passione si vede in mano giorno dopo giorno.
            // Simulazione 20 sessioni: dominante medio genio ~41 (vecchio)
            // -> ~68 (nuovo), bambino normale ~18 -> ~23.
            double passion = Math.pow(score(scores, all[i]) / 10.0, 2.0);
            weights[i] = 0.6 + curiosity * 1.6 + passion;
            total += weights[i];
        }
        double roll = rng.nextDouble() * total;
        for (int i = 0; i < all.length; i++) {
            roll -= weights[i];
            if (roll <= 0) return all[i];
        }
        return all[all.length - 1];
    }

    /**
     * Peso dell'interesse infantile su una professione nuova del genio:
     * chi giocava con la redstone tende a diventare ingegnere redstone.
     * Ritorna 0..60 da sommare allo score in CreativeGenius.chooseProfession.
     */
    public static double professionBonus(int[] scores, CreativeGenius.NewProfession p) {
        if (p == null) return 0;
        Interest linked = switch (p) {
            case REDSTONE_ENGINEER, INVENTOR -> Interest.MECHANICS;
            case ARCHITECT -> Interest.BUILDING;
            case ARTIST -> Interest.ART;
            case CARTOGRAPHER -> Interest.EXPLORATION;
            case ALCHEMIST -> Interest.STUDY;
        };
        // Anche interessi "cugini" contano un po' (natura->alchimista, ecc.).
        double main = score(scores, linked);
        double cousin = switch (p) {
            case ALCHEMIST -> score(scores, Interest.NATURE) * 0.5;
            case ARCHITECT -> score(scores, Interest.ART) * 0.4;
            case ARTIST -> score(scores, Interest.NATURE) * 0.4;
            case INVENTOR -> score(scores, Interest.MINING) * 0.4;
            case CARTOGRAPHER -> score(scores, Interest.STUDY) * 0.4;
            case REDSTONE_ENGINEER -> score(scores, Interest.BUILDING) * 0.3;
        };
        // Taratura: con il peso quadratico in pickToyInterest un genio
        // arriva a inizio adolescenza con dominante ~65-80 punti ->
        // bonus ~35-45, sopra il rumore (25) e le differenze di tratto
        // tra professioni affini: la passione decide, come da design
        // §15.4. Con 0.35 il bonus era ~24 e il destino restava incerto.
        return Math.min(60.0, (main + cousin) * 0.5);
    }

    // ---------- Testi osservabili (dialoghi) ----------

    /** Etichetta italiana dell'interesse, per dialoghi e annunci. */
    public static String labelIt(Interest interest) {
        if (interest == null) return "";
        return switch (interest) {
            case MECHANICS -> "la meccanica e la redstone";
            case BUILDING -> "costruire";
            case NATURE -> "le piante e i fiori";
            case STUDY -> "i libri";
            case EXPLORATION -> "esplorare e le mappe";
            case MINING -> "la pietra e il ferro";
            case GUARD -> "fare la guardia";
            case COOKING -> "cucinare e commerciare";
            case ART -> "colori e decorazioni";
        };
    }

    /** Frase del bambino sul suo giocattolo/passione (click destro, saluti). */
    public static String childPhrase(Interest interest) {
        if (interest == null) return "Sto giocando vicino a casa!";
        return switch (interest) {
            case MECHANICS -> "Guarda: accendo e spengo la lucina con la redstone! Da grande faccio le porte che si aprono da sole!";
            case BUILDING -> "Ho impilato i blocchi fino a fare una torretta. Da grande costruisco case vere!";
            case NATURE -> "Ho piantato fiori tutto intorno a casa. Crescono, li hai visti?";
            case STUDY -> "Sto leggendo un libro tutto mio. Ci sono dentro cose incredibili!";
            case EXPLORATION -> "La bussola gira sempre da quella parte. Da grande vado a vedere cosa c'è laggiù!";
            case MINING -> "Questa pietra l'ho trovata io. Dentro la montagna c'è il ferro, lo so!";
            case GUARD -> "Faccio la guardia al campo con la mia spada di legno. Nessun mostro passa!";
            case COOKING -> "Aiuto a preparare il pane. Da grande apro una bottega tutta mia!";
            case ART -> "Ho mescolato i colori e fatto una bandiera per la nostra casa!";
        };
    }

    /** Frase di un genitore sulla passione del figlio (dialogo adulto). */
    public static String parentPhrase(String childName, Interest interest) {
        if (interest == null || childName == null || childName.isEmpty()) return "";
        return switch (interest) {
            case MECHANICS -> childName + " non molla quel pezzo di redstone da giorni: smonta tutto per capire come funziona!";
            case BUILDING -> childName + " impila blocchi tutto il giorno: le sue torrette diventano sempre più alte.";
            case NATURE -> childName + " ha piantato fiori in tutto il giardino, uno per uno.";
            case STUDY -> childName + " legge ovunque, anche a tavola. Divora i libri.";
            case EXPLORATION -> childName + " segue la bussola in cerchio e chiede sempre cosa c'è oltre le colline.";
            case MINING -> childName + " raccoglie pietre e le ordina per tipo. Conosce già il ferro.";
            case GUARD -> childName + " fa la guardia al campo con la spada di legno. Serissimo.";
            case COOKING -> childName + " vuole sempre aiutare col pane e conta le monete come un mercante.";
            case ART -> childName + " colora tutto: lana, bandiere, persino la porta di casa.";
        };
    }
}
