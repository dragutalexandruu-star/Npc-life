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

    // --- Pre-generazione accampamenti + evoluzione lenta pre-scoperta ---
    // Idea Alex: campi gia' spawnati sparsi intorno allo spawn, terreno
    // generato una volta (progressivo, in background) e salvato; prima della
    // scoperta vivono MOLTO lentamente a rotazione (un campo alla volta),
    // con tetti bassi. Default prudenti: 12 campi, NON 30 (vedi PREGEN.md
    // per costi disco/tempo: 30 campi x 9 chunk = 270 chunk pieni + dipendenze).
    /** Quanti accampamenti pre-generare intorno allo spawn (0 = spento, max 30). */
    public static int pregenCamps = 12;
    /** Distanza minima del centro campo dallo spawn del mondo (blocchi). */
    public static int pregenMinDistanceFromSpawn = 320;
    /** Raggio massimo dallo spawn: mai generare oltre (centro campo + margine chunk). */
    public static int pregenMaxRadius = 2400;
    /** Chunk pieni generati per campo (9 = 3x3 intorno al centro, max 10). */
    public static int pregenChunksPerCamp = 9;
    /** Pacing generazione: al massimo un nuovo chunk richiesto ogni X tick
     *  (20 = 1 chunk/secondo, uno alla volta: mai blocco di minuti). */
    public static int pregenChunkIntervalTicks = 20;
    /** Ritmo di vita pre-scoperta rispetto al normale (0.15 = ~15%):
     *  scala l'intervallo di pensiero e i timer di costruzione/raccolta.
     *  Si somma alla rotazione round-robin (un campo attivo alla volta). */
    public static double preDiscoverySpeedFactor = 0.15;
    /** Durata del turno di un campo pre-generato non scoperto nell'area
     *  attiva a rotazione (1200 tick = 60 secondi, poi tocca al prossimo). */
    public static int preDiscoveryTurnTicks = 1200;
    /** Tetto popolazione di un campo prima della scoperta (nascite incluse). */
    public static int preDiscoveryMaxPopulation = 6;
    /** Tetto case intere per costruttore prima della scoperta. */
    public static int preDiscoveryMaxHousesPerBuilder = 1;
    /** Tetto piccole costruzioni/piante per NPC prima della scoperta. */
    public static int preDiscoveryMaxBuildsPerNpc = 12;

    // --- Area attiva: vita vera nelle zone gia' generate (regola di Alex) ---
    // Il terreno gia' generato e' dove il player e' gia' passato: un campo
    // scoperto resta "vivo" in una piccola area attiva condivisa (~+/-12
    // blocchi dal centro) anche se il player si allontana di 10.000 blocchi.
    // Si forzano SOLO i chunk che coprono centro+/-raggio di campi gia'
    // scoperti (quindi gia' generati): niente terreno nuovo, budget globale.
    /** Area attiva accesa (default ON). */
    public static boolean activeAreaEnabled = true;
    /** Raggio in blocchi dell'area attiva intorno al centro campo (clamp 8..16). */
    public static int activeAreaRadiusBlocks = 12;
    /** Massimo numero di campi attivi contemporaneamente (clamp 0..2). */
    public static int activeAreaMaxCamps = 1;
    /** Budget globale: massimo chunk forzati in totale da noi (clamp 0..18). */
    public static int activeAreaMaxChunks = 18;
    /** Se true, l'area attiva si spegne (rilasciando i nostri chunk) quando
     *  nessun player e' online: a server vuoto non si simula nulla. */
    public static boolean activeAreaOnlyWithPlayers = true;

    // Alias storici forceLoad* (config vecchie / downgrade): letti solo se le
    // chiavi activeArea* sono assenti, riscritti come specchio dei valori nuovi.
    /** @deprecated alias di {@link #activeAreaEnabled}. */
    @Deprecated
    public static boolean forceLoadCamps = true;
    /** @deprecated alias di {@link #activeAreaMaxCamps}. */
    @Deprecated
    public static int forceLoadMaxCamps = 1;
    /** @deprecated vecchio raggio in chunk; l'area attiva usa i blocchi. */
    @Deprecated
    public static int forceLoadRadiusChunks = 1;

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
    public static int startingWalletEmeralds = 8; // bootstrap: copre il capitale bancarella (8), cosi' un fondatore puo' partire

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
        campSpawnChance = clamp01(getDouble(props, "campSpawnChance", campSpawnChance), campSpawnChance);
        campMinDistanceFromPlayer = clamp(getInt(props, "campMinDistanceFromPlayer", campMinDistanceFromPlayer), 24, 256);
        campMaxDistanceFromPlayer = Math.max(campMinDistanceFromPlayer,
                clamp(getInt(props, "campMaxDistanceFromPlayer", campMaxDistanceFromPlayer), 32, 320));
        campMinDistanceBetweenCamps = clamp(getInt(props, "campMinDistanceBetweenCamps", campMinDistanceBetweenCamps), 64, 8192);
        campMinNpcs = clamp(getInt(props, "campMinNpcs", campMinNpcs), 1, 8);
        campMaxNpcs = Math.max(campMinNpcs, clamp(getInt(props, "campMaxNpcs", campMaxNpcs), 1, 12));
        pregenCamps = clamp(getInt(props, "pregenCamps", pregenCamps), 0, 30); // tetto rigido
        pregenMinDistanceFromSpawn = clamp(getInt(props, "pregenMinDistanceFromSpawn",
                pregenMinDistanceFromSpawn), 128, 4096);
        // Il raggio massimo deve lasciare spazio all'anello + margine chunk (64):
        // un anello vuoto farebbe solo tentativi a vuoto e chunk sprecati.
        pregenMaxRadius = Math.max(pregenMinDistanceFromSpawn + 64,
                clamp(getInt(props, "pregenMaxRadius", pregenMaxRadius), 256, 8192));
        pregenChunksPerCamp = clamp(getInt(props, "pregenChunksPerCamp", pregenChunksPerCamp), 1, 10);
        pregenChunkIntervalTicks = clamp(getInt(props, "pregenChunkIntervalTicks",
                pregenChunkIntervalTicks), 5, 1200);
        preDiscoverySpeedFactor = clampRange(getDouble(props, "preDiscoverySpeedFactor",
                preDiscoverySpeedFactor), 0.01, 1.0, preDiscoverySpeedFactor);
        preDiscoveryTurnTicks = clamp(getInt(props, "preDiscoveryTurnTicks",
                preDiscoveryTurnTicks), 200, 12000);
        preDiscoveryMaxPopulation = clamp(getInt(props, "preDiscoveryMaxPopulation",
                preDiscoveryMaxPopulation), 1, 12);
        preDiscoveryMaxHousesPerBuilder = clamp(getInt(props, "preDiscoveryMaxHousesPerBuilder",
                preDiscoveryMaxHousesPerBuilder), 0, 6);
        preDiscoveryMaxBuildsPerNpc = clamp(getInt(props, "preDiscoveryMaxBuildsPerNpc",
                preDiscoveryMaxBuildsPerNpc), 0, 80);
        // Area attiva: chiavi nuove vincono, vecchie forceLoad* sono alias.
        activeAreaEnabled = getBoolAlias(props, "activeAreaEnabled", "forceLoadCamps", activeAreaEnabled);
        activeAreaRadiusBlocks = clamp(getIntAlias(props, "activeAreaRadiusBlocks", "activeAreaRadius",
                // alias storico: raggio 0 chunk -> area minima 8, >=1 -> default 12
                props.getProperty("forceLoadRadiusChunks") != null
                        && getInt(props, "forceLoadRadiusChunks", 1) <= 0 ? 8 : activeAreaRadiusBlocks), 8, 16);
        activeAreaMaxCamps = clamp(getIntAlias(props, "activeAreaMaxCamps", "forceLoadMaxCamps",
                activeAreaMaxCamps), 0, 2); // tetto rigido QA
        activeAreaMaxChunks = clamp(getIntAlias(props, "activeAreaMaxChunks", "forceLoadMaxChunks",
                activeAreaMaxChunks), 0, 18); // budget globale chunk forzati da noi
        activeAreaOnlyWithPlayers = getBoolAlias(props, "activeAreaOnlyWithPlayers",
                "forceLoadOnlyWithPlayers", activeAreaOnlyWithPlayers);
        // Specchio alias storici (compat config vecchie e downgrade).
        forceLoadCamps = activeAreaEnabled;
        forceLoadMaxCamps = activeAreaMaxCamps;
        forceLoadRadiusChunks = 1;
        lodFarDistance = clamp(getInt(props, "lodFarDistance", lodFarDistance), 16, 256);
        lodFarThinkTicks = clamp(getInt(props, "lodFarThinkTicks", lodFarThinkTicks), 20, 12000);
        lodNearThinkTicks = clamp(getInt(props, "lodNearThinkTicks", lodNearThinkTicks), 2, 200);
        maxNpcsPerCamp = clamp(getInt(props, "maxNpcsPerCamp", maxNpcsPerCamp), 1, 32);
        arrivalCheckTicks = clamp(getInt(props, "arrivalCheckTicks", arrivalCheckTicks), 1200, 240000);
        arrivalChance = clamp01(getDouble(props, "arrivalChance", arrivalChance), arrivalChance);
        migrationChance = clamp01(getDouble(props, "migrationChance", migrationChance), migrationChance);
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
        startingWalletEmeralds = clamp(getIntAlias(props, "startingWalletEmeralds", "startingWallet",
                startingWalletEmeralds), 0, 64);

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
        out.setProperty("pregenCamps", Integer.toString(pregenCamps));
        out.setProperty("pregenMinDistanceFromSpawn", Integer.toString(pregenMinDistanceFromSpawn));
        out.setProperty("pregenMaxRadius", Integer.toString(pregenMaxRadius));
        out.setProperty("pregenChunksPerCamp", Integer.toString(pregenChunksPerCamp));
        out.setProperty("pregenChunkIntervalTicks", Integer.toString(pregenChunkIntervalTicks));
        out.setProperty("preDiscoverySpeedFactor", Double.toString(preDiscoverySpeedFactor));
        out.setProperty("preDiscoveryTurnTicks", Integer.toString(preDiscoveryTurnTicks));
        out.setProperty("preDiscoveryMaxPopulation", Integer.toString(preDiscoveryMaxPopulation));
        out.setProperty("preDiscoveryMaxHousesPerBuilder", Integer.toString(preDiscoveryMaxHousesPerBuilder));
        out.setProperty("preDiscoveryMaxBuildsPerNpc", Integer.toString(preDiscoveryMaxBuildsPerNpc));
        out.setProperty("activeAreaEnabled", Boolean.toString(activeAreaEnabled));
        out.setProperty("activeAreaRadiusBlocks", Integer.toString(activeAreaRadiusBlocks));
        out.setProperty("activeAreaMaxCamps", Integer.toString(activeAreaMaxCamps));
        out.setProperty("activeAreaMaxChunks", Integer.toString(activeAreaMaxChunks));
        out.setProperty("activeAreaOnlyWithPlayers", Boolean.toString(activeAreaOnlyWithPlayers));
        // Alias storici come specchio (le chiavi activeArea* vincono in lettura).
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
        out.setProperty("startingWallet", Integer.toString(startingWalletEmeralds)); // alias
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
        try {
            String v = p.getProperty(k);
            if (v == null) return def;
            double parsed = Double.parseDouble(v.trim());
            // NaN/Infinity in config (es. "NaN", "1e999") non devono passare:
            // con NaN ogni confronto chance fallirebbe nel verso sbagliato.
            return Double.isFinite(parsed) ? parsed : def;
        } catch (NumberFormatException e) { return def; }
    }
    /** Legge la chiave nuova; se assente, l'alias storico; altrimenti il default. */
    private static boolean getBoolAlias(Properties p, String key, String alias, boolean def) {
        if (p.getProperty(key) != null) return getBool(p, key, def);
        if (p.getProperty(alias) != null) return getBool(p, alias, def);
        return def;
    }
    private static int getIntAlias(Properties p, String key, String alias, int def) {
        if (p.getProperty(key) != null) return getInt(p, key, def);
        if (p.getProperty(alias) != null) return getInt(p, alias, def);
        return def;
    }
    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    private static double clamp01(double v, double def) {
        if (!Double.isFinite(v)) return def; // NaN guard
        return Math.max(0.0, Math.min(1.0, v));
    }
    private static double clampRange(double v, double min, double max, double def) {
        if (!Double.isFinite(v)) return def; // NaN guard
        return Math.max(min, Math.min(max, v));
    }
}
