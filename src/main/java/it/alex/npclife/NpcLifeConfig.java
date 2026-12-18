package it.alex.npclife;

import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.family.FamilyConfig;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Configurazione semplice in config/npclife.properties (creata al primo avvio).
 * Tutti i limiti performance stanno qui: valori default pensati per un PC modesto.
 * Principio (nuova direzione): vita vera e graduale, niente catch-up del tempo passato.
 */
public final class NpcLifeConfig {
    // --- Accampamenti durante l'esplorazione ---
    /** Genera piccoli accampamenti appena cominciati mentre il player esplora. */
    public static boolean campSpawnEnabled = true;
    /** Ogni quanti tick server controllare se generare un accampamento (200 = 10s). */
    public static int campCheckIntervalTicks = 200;
    /** Distanza minima percorsa dal player dall'ultimo controllo riuscito/ancora. */
    public static int campMinTravelBlocks = 160;
    /** Probabilita' (0-1) di generare un campo a ogni controllo idoneo. */
    public static double campSpawnChance = 0.35;
    /** Distanza dal player a cui nasce il campo: abbastanza lontano da non vederlo
     *  apparire, abbastanza vicino che i chunk siano gia' generati/caricati. */
    public static int campMinDistanceFromPlayer = 56;
    public static int campMaxDistanceFromPlayer = 88;
    /** Distanza minima tra due accampamenti. */
    public static int campMinDistanceBetweenCamps = 256;
    public static int campMinNpcs = 2;
    public static int campMaxNpcs = 4;

    // --- Vita a distanza (leggera) ---
    /** Forza il caricamento dei chunk dei campi scoperti (vita vera anche lontano).
     *  Default OFF: si attiva solo se il PC regge; comunque con tetto massimo. */
    public static boolean forceLoadCamps = false;
    /** Massimo numero di accampamenti tenuti caricati in forceload. */
    public static int forceLoadMaxCamps = 1; // ricerca/QA: max 1 campo, 3x3 chunk
    /** Raggio in chunk intorno al centro campo da forzare (0 = solo chunk centrale, 1 = 3x3). */
    public static int forceLoadRadiusChunks = 1; // 3x3: 1 chunk solo congela gli NPC ai bordi

    // --- LOD comportamentale ---
    /** Oltre questa distanza dal player piu' vicino: AI ridotta (pensiero raro, niente saluti). */
    public static int lodFarDistance = 64;
    /** Intervallo pensiero NPC lontano (tick): azioni semplici e graduali. */
    public static int lodFarThinkTicks = 100;
    /** Intervallo pensiero NPC vicino (tick base, con jitter). */
    public static int lodNearThinkTicks = 10;

    // --- Popolazione / crescita graduale ---
    /** Tetto abitanti per accampamento (arrivi inclusi). */
    public static int maxNpcsPerCamp = 10;
    /** Ogni quanti tick un campo puo' ricevere un viandante in arrivo (72000 = ~1 ora di gioco... in tick: 72000/20=3600s). */
    public static int arrivalCheckTicks = 24000;
    public static double arrivalChance = 0.25;
    /** Probabilita' per controllo che un NPC decida di partire (migrazione), se il campo resta abitato. */
    public static double migrationChance = 0.02;

    // --- Varie ---
    /** Spawn naturale raro di NPC singoli (vecchia v1): default OFF, i campi sono la via principale. */
    public static boolean naturalSingleSpawn = false;
    /** Vecchio catch-up tempo passato: rimosso come meccanica; resta solo come opzione
     *  sperimentale disattivata e NON implementata nella v1 rivista. */
    public static boolean catchUpEnabled = false;

    // --- Economia/business v2 (design_economia.md) ---
    public static boolean economyEnabled = true;
    public static int maxBusinessesPerCamp = 4;
    public static int maxEmployeesPerShop = 3;
    public static int stallCapitalEmeralds = 8;
    public static int shopCapitalEmeralds = 32;
    public static int baseDailySalary = 2;
    public static int entrepreneurTraitThreshold = 65;
    /** Dotazione iniziale una tantum di un NPC nuovo (risparmi di viaggio). */
    public static int startingWalletEmeralds = 6;

    /** Vista economia della config, con i default v2 per il resto. */
    public static EconomyConfig economyConfig() {
        EconomyConfig cfg = EconomyConfig.defaults();
        cfg.economyEnabled = economyEnabled;
        cfg.maxBusinessesPerCamp = maxBusinessesPerCamp;
        cfg.maxEmployeesPerShop = maxEmployeesPerShop;
        cfg.stallCapitalEmeralds = stallCapitalEmeralds;
        cfg.shopCapitalEmeralds = shopCapitalEmeralds;
        cfg.baseDailySalary = baseDailySalary;
        cfg.entrepreneurTraitThreshold = entrepreneurTraitThreshold;
        cfg.startingWalletEmeralds = startingWalletEmeralds;
        return cfg;
    }
    private NpcLifeConfig() {}

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("npclife.properties");
        Properties props = new Properties();
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                NpcLifeMod.LOGGER.warn("NPC Life: config non leggibile, uso i default", e);
            }
        }
        campSpawnEnabled = getBool(props, "campSpawnEnabled", campSpawnEnabled);
        campCheckIntervalTicks = clamp(getInt(props, "campCheckIntervalTicks", campCheckIntervalTicks), 20, 72000);
        campMinTravelBlocks = clamp(getInt(props, "campMinTravelBlocks", campMinTravelBlocks), 32, 4096);
        campSpawnChance = clamp01(getDouble(props, "campSpawnChance", campSpawnChance));
        campMinDistanceFromPlayer = clamp(getInt(props, "campMinDistanceFromPlayer", campMinDistanceFromPlayer), 24, 256);
        campMaxDistanceFromPlayer = Math.max(campMinDistanceFromPlayer,
                clamp(getInt(props, "campMaxDistanceFromPlayer", campMaxDistanceFromPlayer), 32, 320));
        campMinDistanceBetweenCamps = clamp(getInt(props, "campMinDistanceBetweenCamps", campMinDistanceBetweenCamps), 64, 8192);
        campMinNpcs = clamp(getInt(props, "campMinNpcs", campMinNpcs), 1, 8);
        campMaxNpcs = Math.max(campMinNpcs, clamp(getInt(props, "campMaxNpcs", campMaxNpcs), 1, 12));
        forceLoadCamps = getBool(props, "forceLoadCamps", forceLoadCamps);
        forceLoadMaxCamps = clamp(getInt(props, "forceLoadMaxCamps", forceLoadMaxCamps), 0, 4); // tetto rigido QA
        forceLoadRadiusChunks = clamp(getInt(props, "forceLoadRadiusChunks", forceLoadRadiusChunks), 0, 1); // max 3x3 per campo
        lodFarDistance = clamp(getInt(props, "lodFarDistance", lodFarDistance), 16, 256);
        lodFarThinkTicks = clamp(getInt(props, "lodFarThinkTicks", lodFarThinkTicks), 20, 12000);
        lodNearThinkTicks = clamp(getInt(props, "lodNearThinkTicks", lodNearThinkTicks), 2, 200);
        maxNpcsPerCamp = clamp(getInt(props, "maxNpcsPerCamp", maxNpcsPerCamp), 1, 32);
        arrivalCheckTicks = clamp(getInt(props, "arrivalCheckTicks", arrivalCheckTicks), 1200, 240000);
        arrivalChance = clamp01(getDouble(props, "arrivalChance", arrivalChance));
        migrationChance = clamp01(getDouble(props, "migrationChance", migrationChance));
        naturalSingleSpawn = getBool(props, "naturalSingleSpawn", naturalSingleSpawn);
        catchUpEnabled = getBool(props, "catchUpEnabled", catchUpEnabled);
        FamilyConfig.load(props); // chiavi famiglia/geni/interessi, clamp in FamilyConfig
        economyEnabled = getBool(props, "economyEnabled", economyEnabled);
        maxBusinessesPerCamp = clamp(getInt(props, "maxBusinessesPerCamp", maxBusinessesPerCamp), 0, 8);
        maxEmployeesPerShop = clamp(getInt(props, "maxEmployeesPerShop", maxEmployeesPerShop), 0, 3);
        stallCapitalEmeralds = clamp(getInt(props, "stallCapitalEmeralds", stallCapitalEmeralds), 1, 256);
        shopCapitalEmeralds = clamp(getInt(props, "shopCapitalEmeralds", shopCapitalEmeralds), 1, 1024);
        baseDailySalary = clamp(getInt(props, "baseDailySalary", baseDailySalary), 0, 64);
        entrepreneurTraitThreshold = clamp(getInt(props, "entrepreneurTraitThreshold", entrepreneurTraitThreshold), 0, 100);
        startingWalletEmeralds = clamp(getInt(props, "startingWalletEmeralds", startingWalletEmeralds), 0, 64);

        // Riscrive il file con tutti i valori correnti (cosi' Alex vede le opzioni).
        Properties out = new Properties();
        out.setProperty("campSpawnEnabled", Boolean.toString(campSpawnEnabled));
        out.setProperty("campCheckIntervalTicks", Integer.toString(campCheckIntervalTicks));
        out.setProperty("campMinTravelBlocks", Integer.toString(campMinTravelBlocks));
        out.setProperty("campSpawnChance", Double.toString(campSpawnChance));
        out.setProperty("campMinDistanceFromPlayer", Integer.toString(campMinDistanceFromPlayer));
        out.setProperty("campMaxDistanceFromPlayer", Integer.toString(campMaxDistanceFromPlayer));
        out.setProperty("campMinDistanceBetweenCamps", Integer.toString(campMinDistanceBetweenCamps));
        out.setProperty("campMinNpcs", Integer.toString(campMinNpcs));
        out.setProperty("campMaxNpcs", Integer.toString(campMaxNpcs));
        out.setProperty("forceLoadCamps", Boolean.toString(forceLoadCamps));
        out.setProperty("forceLoadMaxCamps", Integer.toString(forceLoadMaxCamps));
        out.setProperty("forceLoadRadiusChunks", Integer.toString(forceLoadRadiusChunks));
        out.setProperty("lodFarDistance", Integer.toString(lodFarDistance));
        out.setProperty("lodFarThinkTicks", Integer.toString(lodFarThinkTicks));
        out.setProperty("lodNearThinkTicks", Integer.toString(lodNearThinkTicks));
        out.setProperty("maxNpcsPerCamp", Integer.toString(maxNpcsPerCamp));
        out.setProperty("arrivalCheckTicks", Integer.toString(arrivalCheckTicks));
        out.setProperty("arrivalChance", Double.toString(arrivalChance));
        out.setProperty("migrationChance", Double.toString(migrationChance));
        out.setProperty("naturalSingleSpawn", Boolean.toString(naturalSingleSpawn));
        out.setProperty("catchUpEnabled", Boolean.toString(catchUpEnabled));
        FamilyConfig.writeTo(out);
        out.setProperty("economyEnabled", Boolean.toString(economyEnabled));
        out.setProperty("maxBusinessesPerCamp", Integer.toString(maxBusinessesPerCamp));
        out.setProperty("maxEmployeesPerShop", Integer.toString(maxEmployeesPerShop));
        out.setProperty("stallCapitalEmeralds", Integer.toString(stallCapitalEmeralds));
        out.setProperty("shopCapitalEmeralds", Integer.toString(shopCapitalEmeralds));
        out.setProperty("baseDailySalary", Integer.toString(baseDailySalary));
        out.setProperty("entrepreneurTraitThreshold", Integer.toString(entrepreneurTraitThreshold));
        out.setProperty("startingWalletEmeralds", Integer.toString(startingWalletEmeralds));
        try (OutputStream os = Files.newOutputStream(file)) {
            out.store(os, "NPC Life - limiti e comportamento. Vita vera graduale, niente catch-up tempo passato.");
        } catch (IOException e) {
            NpcLifeMod.LOGGER.warn("NPC Life: config non scrivibile", e);
        }
    }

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
    private static double clamp01(double v) { return Math.max(0.0, Math.min(1.0, v)); }
}
