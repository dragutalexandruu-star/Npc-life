package it.alex.npclife.family;

import java.util.Properties;

/**
 * Configurazione del sistema famiglia, stesse chiavi in
 * {@code config/npclife.properties} del resto della mod.
 *
 * Scelta di integrazione (per non gonfiare il file condiviso
 * {@code NpcLifeConfig} e non litigare con l'economia sulle stesse righe):
 * i campi restano qui, {@code NpcLifeConfig.load()} chiama solo
 * {@link #load(Properties)} dopo aver letto il file e
 * {@link #writeTo(Properties)} prima di riscriverlo. Snippet esatto in
 * {@code integrazione_famiglia.patch.md} §2. Senza quelle due righe valgono
 * comunque i default qui sotto (la famiglia funziona, non e' tarabile).
 *
 * Vedi design_famiglia.md §7, §11, §14.5, §15.
 */
public final class FamilyConfig {
    /** Interruttore generale del sistema famiglia. */
    public static boolean familyEnabled = true;

    // --- Fasi della vita (giorni di gioco vissuti a chunk caricati) ---
    /** Fine fase bebe' (0..babyDays). */
    public static double babyDays = 2;
    /** Fine fase bambino. */
    public static double childDays = 6;
    /** Fine adolescenza: da qui adulto a pieno titolo. */
    public static double teenDays = 12;
    /** Da qui anziano. */
    public static double elderDays = 60;
    /** Eta' casuale degli adulti spawnati (campo/viandante): min..max giorni. */
    public static int spawnAgeMinDays = 14;
    public static int spawnAgeMaxDays = 40;

    // --- Relazioni / coppie ---
    /** Affinita' reciproca minima per amicizia / simpatia-corteggiamento. */
    public static float friendshipThreshold = 30f;
    public static float courtshipThreshold = 60f;
    /** Giorni di corteggiamento stabile prima dell'unione. */
    public static double courtshipDays = 2;

    // --- Figli / popolazione ---
    /** Giorni minimi di coppia stabile prima del primo figlio. */
    public static double coupleStableDays = 3;
    /** Cooldown in giorni tra un figlio e l'altro della stessa coppia. */
    public static double childCooldownDays = 6;
    /** Massimo figli per coppia. */
    public static int maxChildrenPerCouple = 3;
    /**
     * Cibo minimo (pezzi commestibili negli inventari dei due genitori) per
     * permettere una nascita. 6 = i due kit iniziali (3 pani a testa): con 8
     * (staging) una coppia senza raccoglitore non arrivava quasi mai alla
     * soglia e le nascite restavano teoriche. Tarabile.
     */
    public static int minFoodForChild = 6;
    // Il tetto abitanti resta NpcLifeConfig.maxNpcsPerCamp (default 10):
    // conta tutti, bambini inclusi. Qui non si duplica.

    // --- Lutto ---
    /** Durata lutto in giorni dopo la morte di partner/genitore/figlio. */
    public static double griefDays = 3;

    // --- Geni creativi (design_famiglia.md §14) ---
    /** Probabilita' che un bambino nasca genio creativo: 0.08 = 4 su 50. */
    public static double geniusChance = 0.08;
    /** Max automazioni redstone attive per campo (performance, v3). */
    public static int maxAutomationsPerCamp = 6;
    /** Max geni "invenzione in corso" per campo contemporaneamente. */
    public static int maxActiveGeniusesPerCamp = 2;
    /**
     * Pity genio: dopo geniusPityStartBirths nascite consecutive senza un
     * genio, la probabilita' sale di geniusPityStep a nascita (fino a 1).
     * Serve un contatore nascite-per-campo tenuto dall'integrazione e
     * passato a CreativeGenius.rollAtBirth(rng, birthsSinceLastGenius):
     * senza contatore (chiamata attuale da NpcEntity) vale geniusChance.
     * 0 o negativo = pity disattivata.
     */
    public static int geniusPityStartBirths = 24;
    public static double geniusPityStep = 0.05;

    // --- Gioco infantile e interessi (design_famiglia.md §15) ---
    /** Punti interesse per sessione di gioco col giocattolo. */
    public static double interestGainPerPlay = 4.0;
    /** I geni accumulano interesse piu' in fretta/profondita'. */
    public static double geniusInterestMultiplier = 2.0;
    /** Probabilita' di decadimento (-1) degli altri interessi a sessione. */
    public static double interestDecayChance = 0.25;
    /** Spinta all'interesse quando il player regala un giocattolo. */
    public static int giftInterestBoost = 15;
    /** Sotto questa soglia un interesse e' solo un capriccio passeggero. */
    public static int minInterestToMatter = 20;
    /**
     * Pausa minima tra due regali-giocattolo efficaci allo stesso bambino
     * (tick di gioco; 24000 = 1 giorno). Applicata da
     * ChildhoodInterests.recordGift(FamilyData, Interest, long): il vecchio
     * recordGift(int[], Interest) resta protetto dal tetto punti-regalo.
     */
    public static long giftCooldownTicks = 24000L;

    /** Morte naturale degli anziani: default OFF (tono leggero), v3. */
    public static boolean naturalDeathEnabled = false;

    private FamilyConfig() {}

    /**
     * Legge le chiavi famiglia dalle properties gia' caricate da
     * {@code NpcLifeConfig.load()}, con gli stessi clamp difensivi del resto
     * della config. Chiavi assenti o malformate = default correnti.
     */
    public static void load(Properties props) {
        if (props == null) return;
        familyEnabled = getBool(props, "familyEnabled", familyEnabled);
        babyDays = clamp(getDouble(props, "babyDays", babyDays), 0.1, 30);
        childDays = clamp(getDouble(props, "childDays", childDays), babyDays + 0.1, 60);
        teenDays = clamp(getDouble(props, "teenDays", teenDays), childDays + 0.1, 120);
        elderDays = clamp(getDouble(props, "elderDays", elderDays), teenDays + 0.1, 1000);
        spawnAgeMinDays = clamp(getInt(props, "spawnAgeMinDays", spawnAgeMinDays), 0, 365);
        spawnAgeMaxDays = Math.max(spawnAgeMinDays,
                clamp(getInt(props, "spawnAgeMaxDays", spawnAgeMaxDays), 0, 730));
        friendshipThreshold = (float) clamp(getDouble(props, "friendshipThreshold", friendshipThreshold), 0, 100);
        courtshipThreshold = (float) clamp(getDouble(props, "courtshipThreshold", courtshipThreshold), 0, 100);
        courtshipDays = clamp(getDouble(props, "courtshipDays", courtshipDays), 0, 60);
        coupleStableDays = clamp(getDouble(props, "coupleStableDays", coupleStableDays), 0, 120);
        childCooldownDays = clamp(getDouble(props, "childCooldownDays", childCooldownDays), 0, 365);
        maxChildrenPerCouple = clamp(getInt(props, "maxChildrenPerCouple", maxChildrenPerCouple), 0, 16);
        minFoodForChild = clamp(getInt(props, "minFoodForChild", minFoodForChild), 0, 256);
        griefDays = clamp(getDouble(props, "griefDays", griefDays), 0, 60);
        geniusChance = clamp01(getDouble(props, "geniusChance", geniusChance));
        geniusPityStartBirths = clamp(getInt(props, "geniusPityStartBirths", geniusPityStartBirths), 0, 10000);
        geniusPityStep = clamp01(getDouble(props, "geniusPityStep", geniusPityStep));
        maxAutomationsPerCamp = clamp(getInt(props, "maxAutomationsPerCamp", maxAutomationsPerCamp), 0, 64);
        maxActiveGeniusesPerCamp = clamp(getInt(props, "maxActiveGeniusesPerCamp", maxActiveGeniusesPerCamp), 0, 16);
        interestGainPerPlay = clamp(getDouble(props, "interestGainPerPlay", interestGainPerPlay), 0, 100);
        geniusInterestMultiplier = clamp(getDouble(props, "geniusInterestMultiplier", geniusInterestMultiplier), 0, 10);
        interestDecayChance = clamp01(getDouble(props, "interestDecayChance", interestDecayChance));
        giftInterestBoost = clamp(getInt(props, "giftInterestBoost", giftInterestBoost), 0, 1000);
        minInterestToMatter = clamp(getInt(props, "minInterestToMatter", minInterestToMatter), 0, 1000);
        giftCooldownTicks = clamp(getInt(props, "giftCooldownTicks", (int) Math.min(Integer.MAX_VALUE, giftCooldownTicks)), 0, 24000 * 30);
        naturalDeathEnabled = getBool(props, "naturalDeathEnabled", naturalDeathEnabled);
    }

    /** Scrive i valori correnti nelle properties in uscita (cosi' Alex li vede). */
    public static void writeTo(Properties out) {
        if (out == null) return;
        out.setProperty("familyEnabled", Boolean.toString(familyEnabled));
        out.setProperty("babyDays", Double.toString(babyDays));
        out.setProperty("childDays", Double.toString(childDays));
        out.setProperty("teenDays", Double.toString(teenDays));
        out.setProperty("elderDays", Double.toString(elderDays));
        out.setProperty("spawnAgeMinDays", Integer.toString(spawnAgeMinDays));
        out.setProperty("spawnAgeMaxDays", Integer.toString(spawnAgeMaxDays));
        out.setProperty("friendshipThreshold", Float.toString(friendshipThreshold));
        out.setProperty("courtshipThreshold", Float.toString(courtshipThreshold));
        out.setProperty("courtshipDays", Double.toString(courtshipDays));
        out.setProperty("coupleStableDays", Double.toString(coupleStableDays));
        out.setProperty("childCooldownDays", Double.toString(childCooldownDays));
        out.setProperty("maxChildrenPerCouple", Integer.toString(maxChildrenPerCouple));
        out.setProperty("minFoodForChild", Integer.toString(minFoodForChild));
        out.setProperty("griefDays", Double.toString(griefDays));
        out.setProperty("geniusChance", Double.toString(geniusChance));
        out.setProperty("geniusPityStartBirths", Integer.toString(geniusPityStartBirths));
        out.setProperty("geniusPityStep", Double.toString(geniusPityStep));
        out.setProperty("maxAutomationsPerCamp", Integer.toString(maxAutomationsPerCamp));
        out.setProperty("maxActiveGeniusesPerCamp", Integer.toString(maxActiveGeniusesPerCamp));
        out.setProperty("interestGainPerPlay", Double.toString(interestGainPerPlay));
        out.setProperty("geniusInterestMultiplier", Double.toString(geniusInterestMultiplier));
        out.setProperty("interestDecayChance", Double.toString(interestDecayChance));
        out.setProperty("giftInterestBoost", Integer.toString(giftInterestBoost));
        out.setProperty("minInterestToMatter", Integer.toString(minInterestToMatter));
        out.setProperty("giftCooldownTicks", Long.toString(giftCooldownTicks));
        out.setProperty("naturalDeathEnabled", Boolean.toString(naturalDeathEnabled));
    }

    // Stessi helper difensivi di NpcLifeConfig (duplicati apposta: niente
    // dipendenza dal file condiviso, che il coordinatore puo' toccare).
    private static boolean getBool(Properties p, String k, boolean def) {
        String v = p.getProperty(k);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }
    private static int getInt(Properties p, String k, int def) {
        try { String v = p.getProperty(k); return v == null ? def : Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { return def; }
    }
    private static double getDouble(Properties p, String k, double def) {
        try { String v = p.getProperty(k); return v == null ? def : Double.parseDouble(v.trim()); }
        catch (NumberFormatException e) { return def; }
    }
    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    private static double clamp(double v, double min, double max) {
        return Double.isNaN(v) ? min : Math.max(min, Math.min(max, v));
    }
    private static double clamp01(double v) { return clamp(v, 0.0, 1.0); }
}
