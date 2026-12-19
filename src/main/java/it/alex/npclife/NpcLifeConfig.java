package it.alex.npclife;

import it.alex.npclife.culture.CultureConfig;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.family.FamilyConfig;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Configurazione semplice in config/npclife.properties (creata al primo avvio).
 * Tutti i limiti performance stanno qui: valori default pensati per un PC modesto.
 * Principio (nuova direzione): vita vera e graduale, niente catch-up del tempo passato.
 */
public final class NpcLifeConfig {
    // --- Preset hardware (scansione locale, nessun dato inviato) ---
    /** auto = scegli dal PC (RAM allocata a Minecraft, RAM fisica se
     *  leggibile, core CPU, disco libero); leggero/equilibrato/spinto =
     *  forza quel preset; manuale = nessun preset, valgono solo le
     *  chiavi sotto. Con un preset attivo le chiavi "gestite" (budget e
     *  campi pregen, chunk concorrenti/anelli/tetto, area attiva,
     *  popolazione) vengono impostate dal preset a ogni avvio: per
     *  personalizzarle mettere hardwarePreset=manuale. */
    public static String hardwarePreset = "auto";
    /** Preset effettivamente applicato dopo la scansione (o "manuale"). */
    public static String resolvedHardwarePreset = "equilibrato";
    /** Riassunto scansione per log/chat (solo locale, mai inviato). */
    public static String hardwareScanSummary = "scansione non ancora eseguita";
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
    public static int campMinNpcs = 4;
    public static int campMaxNpcs = 6;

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
    /** Pacing generazione: intervallo base tra due nuove richieste chunk.
     *  Il pacing e' ADATTIVO: con MSPT sano scende fino a 2 tick per usare
     *  il budget tempo, con MSPT/memoria sotto pressione sale molto oltre
     *  questo valore o si ferma (watchdog, vedi PREGEN.md). */
    public static int pregenChunkIntervalTicks = 20;
    /** Budget tempo di UNA sessione di pre-generazione, in minuti di
     *  generazione attiva (solo con player online). Default prudente 5,
     *  massimo rigido 60 (scelta utente), 0 = nessuna sessione. In quel
     *  tempo si genera il piu' possibile con priorita': campi -> anelli
     *  intorno ai campi -> collegamenti tra campi -> aree risorse.
     *  Il tempo usato e' persistito: chiudere/crashare NON azzera il
     *  budget. A budget esaurito si ferma (mondo giocabile con quanto
     *  generato); /npc pregen resume concede esplicitamente un nuovo
     *  budget. Alzare questo valore in config allunga la sessione. */
    public static int pregenBudgetMinutes = 5;
    /** Tetto ASSOLUTO chunk richiesti dalla pre-generazione in questo
     *  mondo (tutte le sessioni sommate): mai generazione infinita.
     *  Default 10000 (~200-400 MB stimati con dipendenze), max 30000.
     *  /npc pregen resume NON lo supera: per andare oltre va alzato qui. */
    public static int pregenMaxTotalChunks = 10000;
    /** Chunk in generazione contemporanea (ticket asincroni, lotti
     *  piccoli). Il watchdog lo riduce a 1 sotto pressione. Max rigido 8. */
    public static int pregenMaxConcurrentChunks = 4;
    /** Raggio anelli intorno a ogni campo, in chunk dal centro
     *  (6 = quadrato 13x13 chunk, ~96 blocchi; il 3x3 del campo e' gia'
     *  generato). Completato un anello su TUTTI i campi si passa al
     *  successivo; oltre questo raggio si passa ai collegamenti. */
    public static int pregenRingMaxRadiusChunks = 6;
    /** Raggio massimo aree risorse (ultima priorita'), in chunk dal
     *  centro campo: chunk sparsi (uno ogni due) oltre gli anelli. */
    public static int pregenResourceMaxRadiusChunks = 20;
    /** Spazio disco libero minimo (MB) sul volume del mondo: sotto
     *  questa soglia la pre-generazione si ferma e resta in pausa
     *  (resume manuale dopo aver liberato spazio). */
    public static int pregenMinFreeDiskMb = 1024;
    /** Bossbar di progresso per tutti i player durante la sessione
     *  (oltre a log e messaggi periodici agli operatori). */
    public static boolean pregenBossbar = true;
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
    public static int startingWalletEmeralds = 8;
    // --- Commercio tra biomi: gruppi con zaini tra villaggi (TradeService) ---
    public static boolean tradeEnabled = true;
    /** Distanza massima di un viaggio commerciale/esplorativo (blocchi). */
    public static int tradeMaxDistanceBlocks = 2400;
    /** Giorni minimi tra due viaggi sulla stessa rotta. */
    public static int tradeTripCooldownDays = 3;
    /** Probabilita' di partenza a ogni controllo raro (~1/min) se c'e' un affare. */
    public static double tradeDepartureChance = 0.25; // bootstrap: copre il capitale bancarella (8), cosi' un fondatore puo' partire

    // --- Timer vitalita' morbido (scelta Alex 2026-12-19, VITALITA.md) ---
    /** Timer acceso: adulto sano fermo per giorni vissuti senza azioni si spegne. */
    public static boolean vitalityEnabled = true;
    /** Giorni Minecraft vissuti di inattivita' totale prima di zero (clamp 1..30). */
    public static double vitalityDays = 5.0;
    /** Soglia bassa (frazione del timer): sotto rallenta e cerca aiuto/lavoro semplice. */
    public static double vitalityLowFraction = 0.20;
    /** Morte a zero+grazia per il solo adulto sano davvero fermo; false = si ferma alla soglia. */
    public static boolean vitalityDeathEnabled = true;
    /** Giorni di grazia a zero prima della morte (clamp 0.25..5): un'azione salva. */
    public static double vitalityGraceDays = 0.5;
    /** Moltiplicatore crediti per azione completata (clamp 0.25..4). */
    public static double vitalityCreditScale = 1.0;

    /** Vista timer vitalita' della config (clamp anche in VitalityTimer). */
    public static it.alex.npclife.objective.VitalityTimer.Settings vitalitySettings() {
        return new it.alex.npclife.objective.VitalityTimer.Settings(
                vitalityEnabled, vitalityDays, vitalityLowFraction,
                vitalityDeathEnabled, vitalityGraceDays, vitalityCreditScale);
    }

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

    /**
     * Scansione hardware SOLO locale (niente invio dati): RAM allocata a
     * Minecraft (Runtime.maxMemory/totalMemory), RAM fisica via
     * OperatingSystemMXBean se disponibile (reflection, mai crash se
     * assente), core CPU (availableProcessors), disco libero sul volume
     * di config/gioco (File.getUsableSpace). Il preset auto e' il
     * fattore piu' debole: RAM minuscola, disco pieno o 1 core =>
     * leggero sicuro. Valori ignoti/estremi non fanno mai crashare.
     */
    private static String scanHardwareAndResolvePreset(Path configFile) {
        long maxHeapMb = 0;
        long totalHeapMb = 0;
        int cores = 1;
        long physicalRamMb = -1;
        long freeDiskMb = -1;
        try {
            Runtime runtime = Runtime.getRuntime();
            maxHeapMb = runtime.maxMemory() / (1024 * 1024);
            totalHeapMb = runtime.totalMemory() / (1024 * 1024);
            cores = Math.max(1, runtime.availableProcessors());
        } catch (RuntimeException | Error ignored) {
            // Valori prudenti di default qui sopra: preset leggero.
        }
        try {
            Object osBean = ManagementFactory.getOperatingSystemMXBean();
            // com.sun.management.OperatingSystemMXBean: getTotalMemorySize
            // (Java 14+) o il vecchio getTotalPhysicalMemorySize.
            for (String method : new String[] {"getTotalMemorySize", "getTotalPhysicalMemorySize"}) {
                try {
                    Object value = osBean.getClass().getMethod(method).invoke(osBean);
                    if (value instanceof Number number && number.longValue() > 0) {
                        physicalRamMb = number.longValue() / (1024 * 1024);
                        break;
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // MXBean non disponibile su questa JVM: si ignora.
                }
            }
        } catch (RuntimeException | Error ignored) {
            physicalRamMb = -1;
        }
        try {
            File configDir = configFile.toAbsolutePath().getParent().toFile();
            long usable = configDir.getUsableSpace();
            File gameDir = FabricLoader.getInstance().getGameDir().toFile();
            long gameUsable = gameDir.getUsableSpace();
            if (gameUsable > 0) usable = usable > 0 ? Math.min(usable, gameUsable) : gameUsable;
            if (usable > 0) freeDiskMb = usable / (1024 * 1024);
        } catch (RuntimeException | Error ignored) {
            freeDiskMb = -1;
        }
        // Tier per fattore: 0 leggero, 1 equilibrato, 2 spinto. Vince il minimo.
        int tier = 2;
        tier = Math.min(tier, maxHeapMb < 1536 ? 0 : maxHeapMb < 3072 ? 1 : 2);
        tier = Math.min(tier, cores <= 2 ? 0 : cores <= 4 ? 1 : 2);
        if (physicalRamMb > 0) {
            tier = Math.min(tier, physicalRamMb < 6144 ? 0 : physicalRamMb < 12288 ? 1 : 2);
        }
        if (freeDiskMb >= 0) {
            tier = Math.min(tier, freeDiskMb < 5120 ? 0 : freeDiskMb < 20480 ? 1 : 2);
        }
        String auto = tier == 0 ? "leggero" : tier == 1 ? "equilibrato" : "spinto";
        hardwareScanSummary = String.format(Locale.ROOT,
                "RAM Minecraft max %d MB (allocata %d MB)%s, core %d, disco libero %s",
                maxHeapMb, totalHeapMb,
                physicalRamMb > 0 ? ", RAM fisica " + physicalRamMb + " MB" : "",
                cores,
                freeDiskMb >= 0 ? freeDiskMb + " MB" : "ignoto");
        return switch (hardwarePreset) {
            case "leggero", "equilibrato", "spinto" -> hardwarePreset;
            case "manuale" -> "manuale";
            default -> auto; // "auto" e valori non riconosciuti
        };
    }

    /**
     * Applica un preset alle chiavi gestite. Valori prudenti: anche
     * "spinto" resta sotto i tetti rigidi (budget 15 min, non 60: i
     * 60 si scelgono solo a mano con hardwarePreset=manuale).
     */
    private static void applyHardwarePreset(String preset, Properties props) {
        // Uno zero esplicito in config e' una scelta dell'utente (pregen
        // spenta / tetto zero): il preset non la riaccende mai.
        boolean campsOff = getInt(props, "pregenCamps", -1) == 0;
        boolean budgetOff = getInt(props, "pregenBudgetMinutes", -1) == 0;
        boolean capOff = getInt(props, "pregenMaxTotalChunks", -1) == 0;
        boolean areaCampsOff = getInt(props, "activeAreaMaxCamps", -1) == 0;
        boolean areaChunksOff = getInt(props, "activeAreaMaxChunks", -1) == 0;
        switch (preset) {
            case "leggero" -> {
                pregenBudgetMinutes = 3;
                pregenCamps = 6;
                pregenMaxConcurrentChunks = 1;
                pregenRingMaxRadiusChunks = 3;
                pregenResourceMaxRadiusChunks = 10;
                pregenMaxTotalChunks = 2000;
                activeAreaMaxCamps = 1;
                activeAreaMaxChunks = 9;
                activeAreaRadiusBlocks = 8;
                maxNpcsPerCamp = 6;
                preDiscoveryMaxPopulation = 4;
                lodFarThinkTicks = 200;
            }
            case "spinto" -> {
                pregenBudgetMinutes = 15;
                pregenCamps = 20;
                pregenMaxConcurrentChunks = 6;
                pregenRingMaxRadiusChunks = 8;
                pregenResourceMaxRadiusChunks = 24;
                pregenMaxTotalChunks = 15000;
                activeAreaMaxCamps = 2;
                activeAreaMaxChunks = 18;
                activeAreaRadiusBlocks = 16;
                maxNpcsPerCamp = 14;
                preDiscoveryMaxPopulation = 8;
                lodFarThinkTicks = 60;
            }
            default -> { // equilibrato: i default prudenti storici
                pregenBudgetMinutes = 5;
                pregenCamps = 12;
                pregenMaxConcurrentChunks = 3;
                pregenRingMaxRadiusChunks = 6;
                pregenResourceMaxRadiusChunks = 20;
                pregenMaxTotalChunks = 10000;
                activeAreaMaxCamps = 1;
                activeAreaMaxChunks = 18;
                activeAreaRadiusBlocks = 12;
                maxNpcsPerCamp = 10;
                preDiscoveryMaxPopulation = 6;
                lodFarThinkTicks = 100;
            }
        }
        if (campsOff) pregenCamps = 0;
        if (budgetOff) pregenBudgetMinutes = 0;
        if (capOff) pregenMaxTotalChunks = 0;
        if (areaCampsOff) activeAreaMaxCamps = 0;
        if (areaChunksOff) activeAreaMaxChunks = 0;
        // Specchio alias storici dopo l'override del preset.
        forceLoadMaxCamps = activeAreaMaxCamps;
    }

    private static boolean configLoadFailed;

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("npclife.properties");
        Properties props = new Properties();
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException | IllegalArgumentException e) {
                // Escape unicode malformato o file illeggibile: mai crash
                // all'avvio, default prudenti e file originale intatto.
                NpcLifeMod.LOGGER.warn("NPC Life: config non leggibile ({}), uso i default senza sovrascriverla",
                        e.getMessage());
                configLoadFailed = true;
            }
        }
        String presetSetting = props.getProperty("hardwarePreset", hardwarePreset);
        hardwarePreset = presetSetting == null ? "auto"
                : presetSetting.trim().toLowerCase(Locale.ROOT);
        if (!hardwarePreset.equals("auto") && !hardwarePreset.equals("leggero")
                && !hardwarePreset.equals("equilibrato") && !hardwarePreset.equals("spinto")
                && !hardwarePreset.equals("manuale")) {
            hardwarePreset = "auto"; // valore ignoto: mai crash, si va di auto
        }
        resolvedHardwarePreset = scanHardwareAndResolvePreset(file);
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
                pregenChunkIntervalTicks), 2, 1200);
        pregenBudgetMinutes = clamp(getInt(props, "pregenBudgetMinutes",
                pregenBudgetMinutes), 0, 60); // tetto rigido: max 60 minuti/sessione
        pregenMaxTotalChunks = clamp(getInt(props, "pregenMaxTotalChunks",
                pregenMaxTotalChunks), 0, 30000); // tetto assoluto chunk/mondo
        pregenMaxConcurrentChunks = clamp(getInt(props, "pregenMaxConcurrentChunks",
                pregenMaxConcurrentChunks), 1, 8);
        pregenRingMaxRadiusChunks = clamp(getInt(props, "pregenRingMaxRadiusChunks",
                pregenRingMaxRadiusChunks), 1, 16);
        pregenResourceMaxRadiusChunks = Math.max(pregenRingMaxRadiusChunks + 1,
                clamp(getInt(props, "pregenResourceMaxRadiusChunks",
                        pregenResourceMaxRadiusChunks), 2, 32));
        pregenMinFreeDiskMb = clamp(getInt(props, "pregenMinFreeDiskMb",
                pregenMinFreeDiskMb), 256, 10240);
        pregenBossbar = getBool(props, "pregenBossbar", pregenBossbar);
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
        CultureConfig.load(props); // chiavi cultura/feste/cronaca, clamp in CultureConfig
        economyEnabled = getBool(props, "economyEnabled", economyEnabled);
        maxBusinessesPerCamp = clamp(getInt(props, "maxBusinessesPerCamp", maxBusinessesPerCamp), 0, 8);
        maxEmployeesPerShop = clamp(getInt(props, "maxEmployeesPerShop", maxEmployeesPerShop), 0, 3);
        stallCapitalEmeralds = clamp(getInt(props, "stallCapitalEmeralds", stallCapitalEmeralds), 1, 256);
        shopCapitalEmeralds = clamp(getInt(props, "shopCapitalEmeralds", shopCapitalEmeralds), 1, 1024);
        baseDailySalary = clamp(getInt(props, "baseDailySalary", baseDailySalary), 0, 64);
        entrepreneurTraitThreshold = clamp(getInt(props, "entrepreneurTraitThreshold", entrepreneurTraitThreshold), 0, 100);
        startingWalletEmeralds = clamp(getIntAlias(props, "startingWalletEmeralds", "startingWallet",
                startingWalletEmeralds), 0, 64);
        tradeEnabled = getBool(props, "tradeEnabled", tradeEnabled);
        tradeMaxDistanceBlocks = clamp(getInt(props, "tradeMaxDistanceBlocks",
                tradeMaxDistanceBlocks), 128, 20000);
        tradeTripCooldownDays = clamp(getInt(props, "tradeTripCooldownDays",
                tradeTripCooldownDays), 0, 365);
        tradeDepartureChance = clamp01(getDouble(props, "tradeDepartureChance",
                tradeDepartureChance), tradeDepartureChance);
        vitalityEnabled = getBool(props, "vitalityEnabled", vitalityEnabled);
        vitalityDays = clampRange(getDouble(props, "vitalityDays", vitalityDays),
                1.0, 30.0, vitalityDays);
        vitalityLowFraction = clampRange(getDouble(props, "vitalityLowFraction",
                vitalityLowFraction), 0.05, 0.5, vitalityLowFraction);
        vitalityDeathEnabled = getBool(props, "vitalityDeathEnabled", vitalityDeathEnabled);
        vitalityGraceDays = clampRange(getDouble(props, "vitalityGraceDays",
                vitalityGraceDays), 0.25, 5.0, vitalityGraceDays);
        vitalityCreditScale = clampRange(getDouble(props, "vitalityCreditScale",
                vitalityCreditScale), 0.25, 4.0, vitalityCreditScale);

        // Preset hardware: se attivo vince sulle chiavi gestite (per
        // personalizzarle: hardwarePreset=manuale). Log chiaro con
        // scansione, consiglio e come cambiare: solo locale.
        if (!resolvedHardwarePreset.equals("manuale")) {
            applyHardwarePreset(resolvedHardwarePreset, props);
        }
        NpcLifeMod.LOGGER.info("NPC Life hardware (solo locale, nessun dato inviato): {}. "
                        + "Preset {} (hardwarePreset={}): pregen budget {} min, {} campi, "
                        + "{} chunk concorrenti, anelli raggio {} chunk, tetto {} chunk; "
                        + "area attiva max {} campi/{} chunk raggio {} blocchi, max {} NPC/campo. "
                        + "Per cambiare: hardwarePreset=auto|leggero|equilibrato|spinto|manuale "
                        + "in config/npclife.properties (manuale = valori tuoi, fino a 60 min).",
                hardwareScanSummary, resolvedHardwarePreset, hardwarePreset,
                pregenBudgetMinutes, pregenCamps, pregenMaxConcurrentChunks,
                pregenRingMaxRadiusChunks, pregenMaxTotalChunks,
                activeAreaMaxCamps, activeAreaMaxChunks, activeAreaRadiusBlocks,
                maxNpcsPerCamp);

        // Riscrive il file con tutti i valori correnti (cosi' Alex vede le opzioni).
        Properties out = new Properties();
        out.setProperty("hardwarePreset", hardwarePreset);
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
        out.setProperty("pregenBudgetMinutes", Integer.toString(pregenBudgetMinutes));
        out.setProperty("pregenMaxTotalChunks", Integer.toString(pregenMaxTotalChunks));
        out.setProperty("pregenMaxConcurrentChunks", Integer.toString(pregenMaxConcurrentChunks));
        out.setProperty("pregenRingMaxRadiusChunks", Integer.toString(pregenRingMaxRadiusChunks));
        out.setProperty("pregenResourceMaxRadiusChunks", Integer.toString(pregenResourceMaxRadiusChunks));
        out.setProperty("pregenMinFreeDiskMb", Integer.toString(pregenMinFreeDiskMb));
        out.setProperty("pregenBossbar", Boolean.toString(pregenBossbar));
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
        CultureConfig.writeTo(out);
        out.setProperty("economyEnabled", Boolean.toString(economyEnabled));
        out.setProperty("maxBusinessesPerCamp", Integer.toString(maxBusinessesPerCamp));
        out.setProperty("maxEmployeesPerShop", Integer.toString(maxEmployeesPerShop));
        out.setProperty("stallCapitalEmeralds", Integer.toString(stallCapitalEmeralds));
        out.setProperty("shopCapitalEmeralds", Integer.toString(shopCapitalEmeralds));
        out.setProperty("baseDailySalary", Integer.toString(baseDailySalary));
        out.setProperty("entrepreneurTraitThreshold", Integer.toString(entrepreneurTraitThreshold));
        out.setProperty("startingWalletEmeralds", Integer.toString(startingWalletEmeralds));
        out.setProperty("startingWallet", Integer.toString(startingWalletEmeralds)); // alias
        out.setProperty("tradeEnabled", Boolean.toString(tradeEnabled));
        out.setProperty("tradeMaxDistanceBlocks", Integer.toString(tradeMaxDistanceBlocks));
        out.setProperty("tradeTripCooldownDays", Integer.toString(tradeTripCooldownDays));
        out.setProperty("tradeDepartureChance", Double.toString(tradeDepartureChance));
        out.setProperty("vitalityEnabled", Boolean.toString(vitalityEnabled));
        out.setProperty("vitalityDays", Double.toString(vitalityDays));
        out.setProperty("vitalityLowFraction", Double.toString(vitalityLowFraction));
        out.setProperty("vitalityDeathEnabled", Boolean.toString(vitalityDeathEnabled));
        out.setProperty("vitalityGraceDays", Double.toString(vitalityGraceDays));
        out.setProperty("vitalityCreditScale", Double.toString(vitalityCreditScale));
        if (configLoadFailed) return; // mai distruggere una config illeggibile
        // Scrittura atomica: temp + rename, un crash non tronca la config.
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (OutputStream os = Files.newOutputStream(tmp)) {
                out.store(os, "NPC Life - limiti e comportamento. Vita vera graduale, niente catch-up tempo passato.");
            }
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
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
