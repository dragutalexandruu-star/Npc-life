package it.alex.npclife.culture;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Profilo culturale di un campo (design_cultura.md §1): pochi tratti
 * DERIVATI da fatti veri — bioma, mestieri dominanti, storia registrata
 * nella cronaca — mai assegnati a caso. Deterministico: a parità di fatti
 * (e di centro campo, usato come seme stabile per colore/frasi) il profilo
 * è lo stesso; i valori si muovono piano (max 2/giorno) verso il bersaglio
 * derivato, così la cultura cambia con la storia, non a scatti.
 *
 * Persistito nel registro campi (tag {@code Culture} dentro ogni campo):
 * mondi precedenti senza il tag = profilo non inizializzato, derivato al
 * primo controllo giornaliero a chunk caricati. Un downgrade ignora il tag
 * (al ritorno la cultura si ri-deriva; cronaca e flag vessillo ripartono).
 * Nessuna entità/blocco nuovo registrato: il vessillo è uno stendardo
 * vanilla del colore del campo.
 */
public final class CultureProfile {
    // Indici valori (0..100).
    public static final int OSPITALITA = 0;
    public static final int LAVORO = 1;
    public static final int TRADIZIONE = 2;
    public static final int INNOVAZIONE = 3;
    public static final int ORGOGLIO = 4;
    public static final int PRUDENZA = 5;
    private static final String[] VALUE_NAMES = {
            "ospitalità", "lavoro", "tradizione", "innovazione", "orgoglio", "prudenza"};

    /** Tipi di territorio riconosciuti dal bioma del centro campo. */
    public static final Set<String> BIOME_KINDS = Set.of(
            "costa", "montagna", "deserto", "foresta", "pianura", "neve", "palude");
    /** Colori vessillo ammessi (nomi DyeColor vanilla). */
    public static final Set<String> COLORS = Set.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
            "gray", "light_gray", "cyan", "purple", "blue", "brown", "green",
            "red", "black");
    /** Voci di cronaca "prime volte": una sola per campo, mai sfrattate. */
    private static final Set<String> UNIQUE_KINDS = Set.of(
            "fondazione", "scoperta", "prima_coppia", "prima_nascita",
            "primo_genio", "prima_impresa");

    /** Una voce di cronaca orale: giorno di gioco, tipo, testo breve. */
    public record ChronicleEntry(long day, String kind, String text) {}

    public boolean initialized = false;
    public String biomeKind = "pianura";
    /** Chiave mestiere/professione dominante (es. "costruttore", "artist"). */
    public String dominantJob = "";
    public String color = "yellow";
    public final int[] values = {50, 50, 50, 50, 50, 50};
    public long foundationDay = -1;
    public long lastDerivedDay = -1;
    public long lastFestivalDay = -1;
    public long lastDefenceDay = -1;
    public int festivalCount = 0;
    /** Vessillo già piazzato una volta: se il player lo toglie, non torna. */
    public boolean bannerPlaced = false;
    /** Ultimo difensore del campo ricordato dalla cronaca ("" = nessuno). */
    public String heroName = "";
    public final List<ChronicleEntry> chronicle = new ArrayList<>();

    // ---------- Derivazione deterministica ----------

    /** Palette vessillo per territorio: il seme (centro campo) sceglie dentro. */
    private static String[] palette(String kind) {
        return switch (kind) {
            case "costa" -> new String[]{"blue", "cyan", "light_blue"};
            case "montagna" -> new String[]{"gray", "light_gray", "brown"};
            case "deserto" -> new String[]{"orange", "yellow", "red"};
            case "foresta" -> new String[]{"green", "lime", "brown"};
            case "neve" -> new String[]{"white", "light_blue", "light_gray"};
            case "palude" -> new String[]{"green", "purple", "brown"};
            default -> new String[]{"yellow", "lime", "orange"}; // pianura
        };
    }

    public static String colorFor(String kind, long seed) {
        String[] options = palette(kind);
        return options[Math.floorMod(seed, options.length)];
    }

    public static String colorLabelIt(String color) {
        return switch (color == null ? "" : color) {
            case "white" -> "bianco";
            case "orange" -> "arancione";
            case "magenta" -> "magenta";
            case "light_blue" -> "azzurro";
            case "yellow" -> "giallo";
            case "lime" -> "verde chiaro";
            case "pink" -> "rosa";
            case "gray" -> "grigio";
            case "light_gray" -> "grigio chiaro";
            case "cyan" -> "ciano";
            case "purple" -> "viola";
            case "blue" -> "blu";
            case "brown" -> "marrone";
            case "green" -> "verde";
            case "red" -> "rosso";
            case "black" -> "nero";
            default -> "giallo";
        };
    }

    public String biomeLabelIt() {
        return switch (biomeKind) {
            case "costa" -> "gente di costa";
            case "montagna" -> "gente di montagna";
            case "deserto" -> "gente del deserto";
            case "foresta" -> "gente di foresta";
            case "neve" -> "gente delle nevi";
            case "palude" -> "gente di palude";
            default -> "gente di pianura";
        };
    }

    /** Piatto tipico (solo identità/dialogo in v2: niente item nuovi). */
    public String stapleFoodLabelIt() {
        return switch (biomeKind) {
            case "costa" -> "pesce alla brace";
            case "montagna" -> "patate al fuoco";
            case "deserto" -> "pane secco e acqua fresca";
            case "foresta" -> "bacche dolci e funghi";
            case "neve" -> "zuppa calda";
            case "palude" -> "stufato di erbe";
            default -> "pane del raccolto";
        };
    }

    public static String jobLabelIt(String jobKey) {
        return switch (jobKey == null ? "" : jobKey) {
            case "costruttore" -> "costruttori";
            case "raccoglitore" -> "raccoglitori";
            case "mercante" -> "mercanti";
            case "esploratore" -> "esploratori";
            case "architect" -> "architetti";
            case "redstone_engineer" -> "ingegneri redstone";
            case "inventor" -> "inventori";
            case "artist" -> "artisti";
            case "cartographer" -> "cartografi";
            case "alchemist" -> "alchimisti";
            default -> "";
        };
    }

    /**
     * Valori bersaglio derivati dai fatti: base dal territorio, spinta dal
     * mestiere dominante, impronta della storia (cronaca) e della taglia.
     * Puro e deterministico: stessi fatti, stesso bersaglio.
     */
    public static int[] targetValues(String kind, String dominantJob, int population,
                                     int openBusinesses, Set<String> chronicleKinds) {
        int[] v = {50, 50, 50, 50, 50, 50};
        switch (kind == null ? "" : kind) {
            case "costa" -> { v[OSPITALITA] += 20; v[PRUDENZA] += 5; v[TRADIZIONE] += 5; }
            case "montagna" -> { v[PRUDENZA] += 20; v[LAVORO] += 15; v[ORGOGLIO] += 10; }
            case "deserto" -> { v[PRUDENZA] += 25; v[OSPITALITA] += 10; v[TRADIZIONE] += 10; }
            case "foresta" -> { v[TRADIZIONE] += 15; v[PRUDENZA] += 10; v[OSPITALITA] += 5; }
            case "neve" -> { v[PRUDENZA] += 20; v[OSPITALITA] += 15; v[LAVORO] += 10; }
            case "palude" -> { v[TRADIZIONE] += 10; v[PRUDENZA] += 15; v[INNOVAZIONE] += 5; }
            default -> { v[OSPITALITA] += 15; v[LAVORO] += 10; } // pianura
        }
        switch (dominantJob == null ? "" : dominantJob) {
            case "costruttore" -> { v[LAVORO] += 20; v[ORGOGLIO] += 5; }
            case "raccoglitore" -> { v[TRADIZIONE] += 10; v[OSPITALITA] += 5; }
            case "mercante" -> { v[OSPITALITA] += 15; v[INNOVAZIONE] += 10; }
            case "esploratore" -> { v[INNOVAZIONE] += 10; v[ORGOGLIO] += 5; v[PRUDENZA] -= 5; }
            case "architect" -> { v[INNOVAZIONE] += 15; v[ORGOGLIO] += 10; v[LAVORO] += 10; }
            case "redstone_engineer", "inventor" -> v[INNOVAZIONE] += 30;
            case "artist" -> { v[INNOVAZIONE] += 20; v[OSPITALITA] += 10; }
            case "cartographer" -> { v[INNOVAZIONE] += 15; v[ORGOGLIO] += 5; }
            case "alchemist" -> { v[INNOVAZIONE] += 20; v[PRUDENZA] += 5; }
            default -> { }
        }
        if (chronicleKinds != null) {
            if (chronicleKinds.contains("difesa")) { v[ORGOGLIO] += 10; v[PRUDENZA] += 10; }
            if (chronicleKinds.contains("prima_impresa")) { v[LAVORO] += 10; v[OSPITALITA] += 5; }
            if (chronicleKinds.contains("primo_genio")) v[INNOVAZIONE] += 10;
            if (chronicleKinds.contains("prima_coppia") || chronicleKinds.contains("prima_nascita")) {
                v[TRADIZIONE] += 5; v[OSPITALITA] += 5;
            }
            if (chronicleKinds.contains("festa")) v[OSPITALITA] += 5;
        }
        if (openBusinesses > 0) v[OSPITALITA] += Math.min(10, openBusinesses * 3);
        if (population >= 8) v[ORGOGLIO] += 5;
        for (int i = 0; i < v.length; i++) v[i] = Math.max(0, Math.min(100, v[i]));
        return v;
    }

    /** Muove i valori verso il bersaglio: al massimo {@code step} per valore. */
    public void driftToward(int[] target, int step) {
        step = Math.max(0, step);
        for (int i = 0; i < values.length && i < target.length; i++) {
            int delta = target[i] - values[i];
            values[i] += Math.max(-step, Math.min(step, delta));
            values[i] = Math.max(0, Math.min(100, values[i]));
        }
    }

    public int dominantValueIndex() {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (values[i] > values[best]) best = i;
        }
        return best;
    }

    public String dominantValueName() {
        return VALUE_NAMES[dominantValueIndex()];
    }

    /** Nome della festa: dal territorio, ruota col numero di feste fatte. */
    public String festivalName() {
        String[] names = switch (biomeKind) {
            case "costa" -> new String[]{"Festa del Vento", "Festa delle Reti", "Festa della Marea"};
            case "montagna" -> new String[]{"Festa della Pietra", "Festa del Fuoco Alto", "Festa delle Vette"};
            case "deserto" -> new String[]{"Festa dell'Acqua", "Festa dell'Ombra", "Festa delle Carovane"};
            case "foresta" -> new String[]{"Festa del Bosco", "Festa delle Bacche", "Festa dell'Albero Vecchio"};
            case "neve" -> new String[]{"Festa del Focolare", "Festa della Prima Neve", "Festa delle Luci"};
            case "palude" -> new String[]{"Festa delle Erbe", "Festa delle Lucciole", "Festa dell'Acqua Lenta"};
            default -> new String[]{"Festa del Raccolto", "Festa del Pane", "Festa del Falò"};
        };
        return names[Math.floorMod(festivalCount, names.length)];
    }

    /** Nome dell'ultima festa celebrata ("" se nessuna). */
    public String lastFestivalName() {
        if (festivalCount <= 0) return "";
        // festivalName() usa festivalCount come indice della PROSSIMA:
        // l'ultima celebrata e' quella dell'indice precedente.
        int current = festivalCount;
        festivalCount = current - 1;
        String name = festivalName();
        festivalCount = current;
        return name;
    }

    // ---------- Frasi tipiche (saluti/proverbi per territorio e mestiere) ----------

    private static String[] greetings(String kind) {
        return switch (kind) {
            case "costa" -> new String[]{
                    "Che il vento ti spinga", "Marea buona a te", "Sale e vento, viandante",
                    "Che la corrente ti porti a casa"};
            case "montagna" -> new String[]{
                    "Pietra dura, cuore saldo", "Passo fermo, viandante", "Che la vetta ti guardi",
                    "Fuoco caldo e tetto solido a te"};
            case "deserto" -> new String[]{
                    "Acqua e ombra a te", "Che le dune ti siano lievi", "Pozzo pieno, cuore leggero",
                    "Il sole picchia, ma noi reggiamo"};
            case "foresta" -> new String[]{
                    "Che il bosco ti guardi", "Radici forti, viandante", "Ombra fresca a te",
                    "Il bosco ascolta chi passa piano"};
            case "neve" -> new String[]{
                    "Fuoco e zuppa calda a te", "Che la neve ti sia lieve", "Stivali asciutti, viandante",
                    "Qui il freddo si vince insieme"};
            case "palude" -> new String[]{
                    "Passo leggero sull'acqua lenta", "Che le lucciole ti guidino",
                    "Erbe buone e piedi asciutti a te", "La palude dà a chi sa aspettare"};
            default -> new String[]{
                    "Buon raccolto, viandante", "Pane caldo e cielo sereno a te",
                    "Che i campi ti siano generosi", "Qui si semina e si spera insieme"};
        };
    }

    private static String[] proverbs(String kind) {
        return switch (kind) {
            case "costa" -> new String[]{
                    "Chi guarda solo la riva non impara il mare.",
                    "La rete si ripara insieme, o si strappa da soli.",
                    "Vento in faccia oggi, vento in poppa domani."};
            case "montagna" -> new String[]{
                    "La montagna non si sposta: si impara a salirla.",
                    "Un muro fatto bene parla per chi l'ha alzato.",
                    "Chi ha scorte per l'inverno dorme tranquillo."};
            case "deserto" -> new String[]{
                    "L'acqua si divide, o il deserto vince.",
                    "Chi spreca l'ombra a mezzogiorno la cerca la sera.",
                    "Una carovana arriva dove un uomo solo si perde."};
            case "foresta" -> new String[]{
                    "L'albero vecchio si lascia stare: ci guarda da prima di noi.",
                    "Chi taglia tutto oggi, domani cammina nel sole.",
                    "Il bosco restituisce a chi lo rispetta."};
            case "neve" -> new String[]{
                    "Nessuno passa l'inverno da solo.",
                    "La legna si spacca d'estate, si ringrazia d'inverno.",
                    "Vicino al fuoco c'è posto per tutti."};
            case "palude" -> new String[]{
                    "L'acqua lenta nasconde le cose buone.",
                    "Chi corre nella palude affonda: si va piano e insieme.",
                    "Le erbe giuste curano, quelle sbagliate insegnano."};
            default -> new String[]{
                    "Chi semina insieme raccoglie insieme.",
                    "Un campo curato nutre anche chi passa.",
                    "La festa si fa col pane di tutti."};
        };
    }

    private static String jobPhrase(String jobKey) {
        return switch (jobKey == null ? "" : jobKey) {
            case "costruttore" -> "Qui si costruisce piano, ma per restare.";
            case "raccoglitore" -> "La terra dà, se la tratti bene.";
            case "mercante" -> "Un buon affare lascia contenti tutti e due.";
            case "esploratore" -> "La strada insegna più del focolare, a volte.";
            case "architect" -> "Una casa bella tiene insieme una famiglia.";
            case "redstone_engineer" -> "Se si muove da solo, abbiamo lavorato bene.";
            case "inventor" -> "Ogni problema è un invito a inventare.";
            case "artist" -> "Anche un muro merita un po' di colore.";
            case "cartographer" -> "Chi sa dove va, torna sempre a casa.";
            case "alchemist" -> "Mescola piano: la fretta rovina le pozioni.";
            default -> "";
        };
    }

    /** Saluto tipico deterministico per seme (giorno + NPC): stabile, non a caso. */
    public String greetingFor(long seed) {
        String[] options = greetings(biomeKind);
        return options[Math.floorMod(seed, options.length)];
    }

    /** Proverbio/frase di mestiere deterministico per seme. */
    public String sayingFor(long seed) {
        String phrase = jobPhrase(dominantJob);
        String[] options = proverbs(biomeKind);
        // Una volta su tre parla il mestiere dominante, se ce n'è uno.
        if (!phrase.isEmpty() && Math.floorMod(seed, 3) == 0) return phrase;
        return options[Math.floorMod(seed, options.length)];
    }

    // ---------- Cronaca ----------

    public boolean hasKind(String kind) {
        for (ChronicleEntry entry : chronicle) {
            if (entry.kind().equals(kind)) return true;
        }
        return false;
    }

    public Set<String> chronicleKinds() {
        java.util.HashSet<String> kinds = new java.util.HashSet<>();
        for (ChronicleEntry entry : chronicle) kinds.add(entry.kind());
        return kinds;
    }

    /**
     * Registra un evento memorabile. Le "prime volte" (fondazione, prima
     * coppia/nascita/genio/impresa, scoperta) entrano una volta sola e non
     * vengono mai sfrattate dal tetto; le voci ripetibili (festa, difesa)
     * ruotano via le più vecchie non uniche. Ritorna true se ha scritto.
     */
    public boolean record(long day, String kind, String text, int maxEntries) {
        if (kind == null || kind.isBlank() || text == null || text.isBlank()) return false;
        String cleanKind = kind.length() > 32 ? kind.substring(0, 32) : kind;
        String cleanText = text.length() > 160 ? text.substring(0, 160) : text;
        if (UNIQUE_KINDS.contains(cleanKind) && hasKind(cleanKind)) return false;
        chronicle.add(new ChronicleEntry(day, cleanKind, cleanText));
        int cap = Math.max(4, maxEntries);
        while (chronicle.size() > cap) {
            int evict = -1;
            for (int i = 0; i < chronicle.size(); i++) {
                if (!UNIQUE_KINDS.contains(chronicle.get(i).kind())) { evict = i; break; }
            }
            if (evict < 0) break; // solo prime volte: restano tutte (max 6)
            chronicle.remove(evict);
        }
        return true;
    }

    /** Voce di cronaca deterministica per seme (dialoghi che ruotano al giorno). */
    public ChronicleEntry entryFor(long seed) {
        if (chronicle.isEmpty()) return null;
        return chronicle.get(Math.floorMod(seed, chronicle.size()));
    }

    // ---------- NBT (dentro il tag del campo nel registro) ----------

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Init", initialized);
        tag.putString("BiomeKind", biomeKind);
        tag.putString("DominantJob", dominantJob);
        tag.putString("Color", color);
        tag.putIntArray("Values", values.clone());
        tag.putLong("FoundationDay", foundationDay);
        tag.putLong("LastDerivedDay", lastDerivedDay);
        tag.putLong("LastFestivalDay", lastFestivalDay);
        tag.putLong("LastDefenceDay", lastDefenceDay);
        tag.putInt("FestivalCount", festivalCount);
        tag.putBoolean("BannerPlaced", bannerPlaced);
        tag.putString("HeroName", heroName);
        ListTag list = new ListTag();
        for (ChronicleEntry entry : chronicle) {
            CompoundTag e = new CompoundTag();
            e.putLong("Day", entry.day());
            e.putString("Kind", entry.kind());
            e.putString("Text", entry.text());
            list.add(e);
        }
        tag.put("Chronicle", list);
        return tag;
    }

    /** Lettura difensiva: tag assente/manomesso = profilo da ri-derivare. */
    public static CultureProfile load(CompoundTag tag) {
        CultureProfile profile = new CultureProfile();
        if (tag == null || tag.isEmpty()) return profile;
        profile.initialized = tag.getBoolean("Init");
        String kind = tag.getString("BiomeKind");
        profile.biomeKind = BIOME_KINDS.contains(kind) ? kind : "pianura";
        String job = tag.getString("DominantJob");
        profile.dominantJob = job.length() <= 32 ? job : "";
        String color = tag.getString("Color");
        profile.color = COLORS.contains(color) ? color : "yellow";
        int[] saved = tag.getIntArray("Values");
        for (int i = 0; i < profile.values.length && i < saved.length; i++) {
            profile.values[i] = Math.max(0, Math.min(100, saved[i]));
        }
        profile.foundationDay = tag.contains("FoundationDay") ? tag.getLong("FoundationDay") : -1;
        profile.lastDerivedDay = tag.contains("LastDerivedDay") ? tag.getLong("LastDerivedDay") : -1;
        profile.lastFestivalDay = tag.contains("LastFestivalDay") ? tag.getLong("LastFestivalDay") : -1;
        profile.lastDefenceDay = tag.contains("LastDefenceDay") ? tag.getLong("LastDefenceDay") : -1;
        profile.festivalCount = Math.max(0, tag.getInt("FestivalCount"));
        profile.bannerPlaced = tag.getBoolean("BannerPlaced");
        String hero = tag.getString("HeroName");
        profile.heroName = hero.length() <= 48 ? hero : "";
        ListTag list = tag.getList("Chronicle", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && profile.chronicle.size() < 64; i++) {
            CompoundTag e = list.getCompound(i);
            String entryKind = e.getString("Kind");
            String entryText = e.getString("Text");
            if (entryKind.isBlank() || entryText.isBlank()) continue;
            if (UNIQUE_KINDS.contains(entryKind) && profile.hasKind(entryKind)) continue;
            profile.chronicle.add(new ChronicleEntry(e.getLong("Day"),
                    entryKind.length() > 32 ? entryKind.substring(0, 32) : entryKind,
                    entryText.length() > 160 ? entryText.substring(0, 160) : entryText));
        }
        return profile;
    }
}
