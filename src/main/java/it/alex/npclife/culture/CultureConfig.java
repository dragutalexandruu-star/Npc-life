package it.alex.npclife.culture;

import java.util.Properties;

/**
 * Configurazione cultura leggera (design_cultura.md), stesse chiavi in
 * {@code config/npclife.properties} del resto della mod. Pattern identico a
 * FamilyConfig: i campi vivono qui, {@code NpcLifeConfig.load()} chiama
 * {@link #load(Properties)} e {@link #writeTo(Properties)}.
 *
 * Frequenze volutamente basse: profilo ricalcolato 1 volta/giorno per campo
 * (solo a chunk caricati), feste rare con cooldown lungo.
 */
public final class CultureConfig {
    /** Interruttore generale: tratti, vessillo, frasi, cronaca, feste. */
    public static boolean cultureEnabled = true;
    /** Feste del campo (annuncio, falò, affinità, cibo condiviso). */
    public static boolean festivalsEnabled = true;
    /**
     * Giorni di gioco minimi tra una festa e l'altra dello stesso campo
     * (la prima cade almeno così tanti giorni dopo la fondazione).
     * Default 21 = rara ma visibile in una partita lunga; 365 = solo
     * anniversario annuale come nel design v3.
     */
    public static int festivalIntervalDays = 21;
    /** Affinità reciproca guadagnata dai residenti a ogni festa. */
    public static int festivalAffinityBonus = 6;
    /** Tetto voci di cronaca per campo (le "prime volte" non si perdono). */
    public static int chronicleMaxEntries = 24;

    private CultureConfig() {}

    public static void load(Properties props) {
        if (props == null) return;
        cultureEnabled = getBool(props, "cultureEnabled", cultureEnabled);
        festivalsEnabled = getBool(props, "festivalsEnabled", festivalsEnabled);
        festivalIntervalDays = clamp(getInt(props, "festivalIntervalDays", festivalIntervalDays), 7, 365);
        festivalAffinityBonus = clamp(getInt(props, "festivalAffinityBonus", festivalAffinityBonus), 0, 20);
        chronicleMaxEntries = clamp(getInt(props, "chronicleMaxEntries", chronicleMaxEntries), 4, 64);
    }

    public static void writeTo(Properties out) {
        if (out == null) return;
        out.setProperty("cultureEnabled", Boolean.toString(cultureEnabled));
        out.setProperty("festivalsEnabled", Boolean.toString(festivalsEnabled));
        out.setProperty("festivalIntervalDays", Integer.toString(festivalIntervalDays));
        out.setProperty("festivalAffinityBonus", Integer.toString(festivalAffinityBonus));
        out.setProperty("chronicleMaxEntries", Integer.toString(chronicleMaxEntries));
    }

    private static boolean getBool(Properties p, String k, boolean def) {
        String v = p.getProperty(k);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }
    private static int getInt(Properties p, String k, int def) {
        try { String v = p.getProperty(k); return v == null ? def : Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { return def; }
    }
    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
}
