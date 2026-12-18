package it.alex.npclife.culture;

import it.alex.npclife.CampRegistry;
import it.alex.npclife.NpcEntity;
import it.alex.npclife.NpcLifeMod;
import it.alex.npclife.VisualEffects;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.family.CreativeGenius;
import it.alex.npclife.family.Genealogy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/**
 * Cultura leggera in azione (design_cultura.md, forma v2+): tratti derivati
 * 1 volta/giorno per campo a chunk caricati, vessillo vanilla piazzato una
 * sola volta se sicuro, feste rare serali al falò, frasi tipiche nei
 * dialoghi, cronaca/eroi da eventi veri. Nessun loop caldo: il controllo
 * gira ogni 1200 tick (come l'economia, sfalsato) e per la quasi totalità
 * dei campi esce subito senza scansioni (profilo già derivato oggi e
 * nessuna festa dovuta). Nessuna entità/blocco nuovo registrato.
 */
public final class CultureService {
    /** Residenti considerati per derivazione/festa (tetto anti-scan). */
    private static final int MAX_RESIDENTS = 32;
    /** Giorni minimi tra due voci di difesa in cronaca (niente spam). */
    private static final long DEFENCE_CHRONICLE_COOLDOWN_DAYS = 7;

    private CultureService() {}

    private static long dayOf(ServerLevel level) {
        return level.getDayTime() / 24000L;
    }

    // ---------- Controllo giornaliero / feste ----------

    /**
     * Chiamato da CampManager ogni 1200 tick. Per ogni campo a chunk
     * caricati: deriva il profilo se è un nuovo giorno; la sera, se la
     * festa è dovuta (cooldown lungo) e il campo è scoperto, la celebra.
     */
    public static void tick(MinecraftServer server, ServerLevel level) {
        if (!CultureConfig.cultureEnabled || level.dimension() != Level.OVERWORLD) return;
        long day = dayOf(level);
        long dayTime = level.getDayTime() % 24000L;
        boolean festivalWindow = dayTime >= 9000 && dayTime < 13000; // tardo pomeriggio/sera
        CampRegistry registry = CampRegistry.get(level);
        for (CampRegistry.Camp camp : registry.camps()) {
            if (!level.hasChunkAt(camp.center)) continue; // mai caricare terreno
            CultureProfile profile = camp.culture;
            boolean needDerive = !profile.initialized || profile.lastDerivedDay < day;
            boolean festivalDue = CultureConfig.festivalsEnabled && camp.discovered
                    && festivalWindow && profile.initialized && isFestivalDue(profile, day);
            sparkleBannerIfPlayerNear(level, camp);
            if (!needDerive && !festivalDue) continue;
            List<NpcEntity> residents = residentsOf(level, camp);
            if (needDerive) {
                derive(level, registry, camp, residents, day);
                // La derivazione di oggi può rendere dovuta la festa stasera.
                festivalDue = CultureConfig.festivalsEnabled && camp.discovered
                        && festivalWindow && isFestivalDue(camp.culture, day);
            }
            if (festivalDue && residents.size() >= 2) {
                celebrate(server, level, registry, camp, residents, day);
            }
        }
    }

    /** Campo appena fondato: profilo/cronaca/vessillo subito, senza aspettare il controllo giornaliero. */
    public static void onCampFounded(ServerLevel level, CampRegistry.Camp camp) {
        if (!CultureConfig.cultureEnabled || camp == null
                || level.dimension() != Level.OVERWORLD || !level.hasChunkAt(camp.center)) return;
        CampRegistry registry = CampRegistry.get(level);
        derive(level, registry, camp, residentsOf(level, camp), dayOf(level));
    }

    private static boolean isFestivalDue(CultureProfile profile, long day) {
        if (profile.foundationDay < 0) return false;
        long since = day - Math.max(profile.foundationDay, profile.lastFestivalDay);
        return since >= CultureConfig.festivalIntervalDays;
    }

    /** Residenti veri del campo (home al centro), tetto {@link #MAX_RESIDENTS}. */
    private static List<NpcEntity> residentsOf(ServerLevel level, CampRegistry.Camp camp) {
        List<NpcEntity> residents = new ArrayList<>();
        for (NpcEntity npc : level.getEntitiesOfClass(NpcEntity.class,
                new AABB(camp.center).inflate(48))) {
            BlockPos home = npc.getHome();
            if (home != null && home.distSqr(camp.center) > 48.0 * 48.0) continue;
            residents.add(npc);
            if (residents.size() >= MAX_RESIDENTS) break;
        }
        return residents;
    }

    /**
     * Deriva/aggiorna il profilo dai fatti: bioma del centro, mestiere
     * dominante degli adulti presenti (professione genio pesa doppio),
     * imprese aperte, cronaca. Colore scelto una volta dal seme-centro e
     * poi stabile; valori a deriva lenta (prima volta: diretti).
     */
    private static void derive(ServerLevel level, CampRegistry registry,
                               CampRegistry.Camp camp, List<NpcEntity> residents, long day) {
        CultureProfile profile = camp.culture;
        boolean first = !profile.initialized;
        profile.biomeKind = classifyBiome(level, camp.center);
        String dominant = dominantJob(residents);
        if (!dominant.isEmpty()) profile.dominantJob = dominant;
        if (first) {
            long seed = camp.center.getX() * 341873128712L + camp.center.getZ() * 132897987541L;
            profile.color = CultureProfile.colorFor(profile.biomeKind, seed);
            if (profile.foundationDay < 0) {
                // Campi vecchi: la fondazione nota è il createdGameTime.
                profile.foundationDay = Math.min(day, camp.createdGameTime / 24000L);
            }
            profile.record(profile.foundationDay, "fondazione",
                    "Qui è nato il nostro accampamento, " + profile.biomeLabelIt() + ".",
                    CultureConfig.chronicleMaxEntries);
        }
        int openBusinesses = 0;
        for (BusinessData business : registry.businesses()) {
            if (business.isOpen() && camp.center.equals(business.campCenter)) openBusinesses++;
        }
        int[] target = CultureProfile.targetValues(profile.biomeKind, profile.dominantJob,
                residents.size(), openBusinesses, profile.chronicleKinds());
        if (first) {
            System.arraycopy(target, 0, profile.values, 0, target.length);
        } else {
            profile.driftToward(target, 2); // cambia piano, con la storia
        }
        profile.initialized = true;
        profile.lastDerivedDay = day;
        maybePlaceBanner(level, camp);
        registry.cultureChanged();
    }

    /** Mestiere dominante deterministico: conteggio pesato, pareggi a ordine fisso. */
    private static String dominantJob(List<NpcEntity> residents) {
        Map<String, Integer> counts = new HashMap<>();
        for (NpcEntity npc : residents) {
            if (npc.familyData().stage().isMinor()) continue;
            CreativeGenius.NewProfession profession = npc.familyData().profession();
            if (profession != null) {
                counts.merge(profession.name().toLowerCase(Locale.ROOT), 2, Integer::sum);
            } else if (npc.getJob() != null && !npc.getJob().isBlank()
                    && !"nessuno".equals(npc.getJob())) {
                counts.merge(npc.getJob(), 1, Integer::sum);
            }
        }
        String[] order = {"costruttore", "raccoglitore", "mercante", "esploratore",
                "architect", "redstone_engineer", "inventor", "artist",
                "cartographer", "alchemist"};
        String best = "";
        int bestCount = 0;
        for (String candidate : order) {
            int count = counts.getOrDefault(candidate, 0);
            if (count > bestCount) { bestCount = count; best = candidate; }
        }
        return best;
    }

    /** Territorio dal nome del bioma (+ temperatura): robusto e deterministico. */
    private static String classifyBiome(ServerLevel level, BlockPos center) {
        var holder = level.getBiome(center);
        String path = holder.unwrapKey().map(key -> key.location().getPath()).orElse("");
        if (path.contains("ocean") || path.contains("beach") || path.contains("river")
                || path.contains("shore") || path.contains("coast")) return "costa";
        if (path.contains("desert") || path.contains("badlands") || path.contains("mesa")) return "deserto";
        if (path.contains("swamp") || path.contains("mangrove")) return "palude";
        if (path.contains("snow") || path.contains("frozen") || path.contains("ice")) return "neve";
        if (path.contains("mountain") || path.contains("peaks") || path.contains("hills")
                || path.contains("windswept") || path.contains("stony")) return "montagna";
        if (path.contains("forest") || path.contains("taiga") || path.contains("jungle")
                || path.contains("grove") || path.contains("birch") || path.contains("cherry")) return "foresta";
        if (holder.value().getBaseTemperature() <= 0.2f) return "neve";
        return "pianura";
    }

    // ---------- Vessillo ----------

    private static Block bannerBlock(String color) {
        return switch (color == null ? "" : color) {
            case "white" -> Blocks.WHITE_BANNER;
            case "orange" -> Blocks.ORANGE_BANNER;
            case "magenta" -> Blocks.MAGENTA_BANNER;
            case "light_blue" -> Blocks.LIGHT_BLUE_BANNER;
            case "yellow" -> Blocks.YELLOW_BANNER;
            case "lime" -> Blocks.LIME_BANNER;
            case "pink" -> Blocks.PINK_BANNER;
            case "gray" -> Blocks.GRAY_BANNER;
            case "light_gray" -> Blocks.LIGHT_GRAY_BANNER;
            case "cyan" -> Blocks.CYAN_BANNER;
            case "purple" -> Blocks.PURPLE_BANNER;
            case "blue" -> Blocks.BLUE_BANNER;
            case "brown" -> Blocks.BROWN_BANNER;
            case "green" -> Blocks.GREEN_BANNER;
            case "red" -> Blocks.RED_BANNER;
            case "black" -> Blocks.BLACK_BANNER;
            default -> Blocks.YELLOW_BANNER;
        };
    }

    /**
     * Vessillo del colore del campo accanto al falò, una sola volta nella
     * vita del campo e solo se sicuro: mobGriefing attivo, falò ancora
     * presente vicino al centro (il campo è ancora un campo, non una base
     * del player), celle libere senza block entity, suolo solido sotto.
     * Sta su un palo di tronco (supporto pieno: lo stendardo non cade e
     * si vede da lontano sopra le teste). Se il player lo rimuove non
     * viene ripiazzato (flag persistito).
     */
    private static void maybePlaceBanner(ServerLevel level, CampRegistry.Camp camp) {
        CultureProfile profile = camp.culture;
        if (profile.bannerPlaced) return;
        if (!level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) return;
        boolean campfireNear = false;
        for (int dx = -3; dx <= 3 && !campfireNear; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos pos = camp.center.offset(dx, dy, dz);
                    if (level.hasChunkAt(pos) && level.getBlockState(pos).is(Blocks.CAMPFIRE)) {
                        campfireNear = true;
                        break;
                    }
                }
            }
        }
        if (!campfireNear) return; // riprova domani: niente griefing alla cieca
        int[][] offsets = {{2, -1}, {-2, -1}, {1, -2}, {-1, 2}, {3, 0}, {-3, 0}, {0, 3}, {2, 3}, {-2, 3}};
        for (int[] offset : offsets) {
            BlockPos pos = camp.center.offset(offset[0], 0, offset[1]);
            BlockPos top = pos.above();
            if (!level.hasChunkAt(pos) || !level.hasChunkAt(top)) continue;
            if (!level.getBlockState(pos).isAir() || level.getBlockEntity(pos) != null) continue;
            if (!level.getBlockState(top).isAir() || level.getBlockEntity(top) != null) continue;
            BlockPos below = pos.below();
            if (level.getBlockEntity(below) != null
                    || !level.getBlockState(below).isSolidRender(level, below)) continue;
            if (!level.setBlock(pos, Blocks.OAK_LOG.defaultBlockState(), 3)) continue;
            if (level.setBlock(top, bannerBlock(profile.color).defaultBlockState(), 3)) {
                profile.bannerPlaced = true;
                VisualEffects.banner(level, top); // segnale se il player guarda
                return;
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3); // niente pali orfani
        }
    }

    /** Stendardo vero vicino al centro (vecchi mondi: a terra; nuovi: sul palo). */
    private static BlockPos findBannerNear(ServerLevel level, BlockPos center) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (level.hasChunkAt(pos)
                            && level.getBlockState(pos).is(BlockTags.BANNERS)) return pos;
                }
            }
        }
        return null;
    }

    /**
     * Scintilla culturale sul vessillo: gira col controllo esistente
     * (ogni 1200 tick), solo campi scoperti e solo se un player e' vicino
     * abbastanza da vederla (la guardia e' in VisualEffects). La scansione
     * 7x7x3 parte solo dopo il controllo di distanza.
     */
    private static void sparkleBannerIfPlayerNear(ServerLevel level, CampRegistry.Camp camp) {
        if (!camp.discovered || !camp.culture.bannerPlaced) return;
        if (!VisualEffects.playerCanSee(level,
                camp.center.getX() + 0.5, camp.center.getY() + 1.0,
                camp.center.getZ() + 0.5)) return;
        BlockPos banner = findBannerNear(level, camp.center);
        if (banner != null) VisualEffects.banner(level, banner);
    }

    // ---------- Festa ----------

    /**
     * Festa rara serale: annuncio ai player vicini, falò riacceso se manca
     * (solo cella libera + mobGriefing), residenti intorno al fuoco,
     * affinità reciproca, cibo vero condiviso con chi ha fame, cronaca.
     * Un solo giro, tetto residenti, cooldown lungo persistito.
     */
    private static void celebrate(MinecraftServer server, ServerLevel level,
                                  CampRegistry registry, CampRegistry.Camp camp,
                                  List<NpcEntity> residents, long day) {
        CultureProfile profile = camp.culture;
        String festival = profile.festivalName();
        profile.lastFestivalDay = day;
        profile.festivalCount++;
        profile.record(day, "festa", "Abbiamo celebrato la " + festival + " intorno al falò.",
                CultureConfig.chronicleMaxEntries);
        registry.cultureChanged();

        if (level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                && level.getBlockState(camp.center).isAir()
                && level.getBlockEntity(camp.center) == null
                && level.getBlockState(camp.center.below())
                        .isSolidRender(level, camp.center.below())) {
            level.setBlock(camp.center, Blocks.CAMPFIRE.defaultBlockState(), 3);
        }
        int bonus = CultureConfig.festivalAffinityBonus;
        for (int i = 0; i < residents.size(); i++) {
            NpcEntity npc = residents.get(i);
            double angle = Math.PI * 2 * i / Math.max(1, residents.size());
            BlockPos spot = camp.center.offset(
                    (int) Math.round(Math.cos(angle) * 3), 0,
                    (int) Math.round(Math.sin(angle) * 3));
            if (level.hasChunkAt(spot)) npc.celebrateAt(spot);
            VisualEffects.festival(level, npc); // note+stelline, solo se viste
            if (bonus <= 0) continue;
            for (int j = i + 1; j < residents.size(); j++) {
                NpcEntity other = residents.get(j);
                if (Genealogy.isCloseRelative(npc.getUUID(), npc.familyData(),
                        other.getUUID(), other.familyData())) continue;
                npc.affinityData().add(other.getUUID(), bonus);
                other.affinityData().add(npc.getUUID(), bonus);
            }
        }
        int shared = 0;
        for (NpcEntity hungry : residents) {
            if (hungry.foodLevelValue() >= 14) continue;
            for (NpcEntity donor : residents) {
                if (donor.shareFoodWith(hungry)) { shared++; break; }
            }
        }
        VisualEffects.campfire(level, camp.center);
        BlockPos banner = findBannerNear(level, camp.center);
        if (banner != null) VisualEffects.banner(level, banner);
        String hero = profile.heroName.isEmpty() ? ""
                : " Si ricorda anche " + profile.heroName + ", che ci ha difesi.";
        announceNear(server, camp.center, "[Festa] " + festival + " all'accampamento: "
                + profile.biomeLabelIt() + ", vessillo " + CultureProfile.colorLabelIt(profile.color)
                + ", " + profile.stapleFoodLabelIt() + " per tutti."
                + (shared > 0 ? " Cibo condiviso con " + shared + " residenti." : "")
                + hero);
        NpcLifeMod.LOGGER.info("NPC Life cultura: {} al campo {} ({} residenti, cibo condiviso {})",
                festival, camp.center.toShortString(), residents.size(), shared);
    }

    private static void announceNear(MinecraftServer server, BlockPos pos, String message) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            if (player.blockPosition().distSqr(pos) <= 64.0 * 64.0) {
                player.sendSystemMessage(Component.literal(message));
            }
        }
    }

    // ---------- Cronaca da eventi veri ----------

    /**
     * Registra un evento memorabile nel campo di casa dell'NPC (prima
     * coppia/nascita/genio/impresa...). NPC senza campo registrato
     * (uovo/comando): nessuna cronaca, nessun errore.
     */
    public static void record(ServerLevel level, BlockPos home, String kind, String text) {
        if (!CultureConfig.cultureEnabled || home == null
                || level.dimension() != Level.OVERWORLD) return;
        CampRegistry registry = CampRegistry.get(level);
        CampRegistry.Camp camp = registry.campNear(home, 48);
        if (camp == null) return;
        if (camp.culture.record(dayOf(level), kind, text, CultureConfig.chronicleMaxEntries)) {
            registry.cultureChanged();
        }
    }

    /** Difesa riuscita vicino a casa: eroe locale + voce di cronaca (cooldown). */
    public static void recordDefence(ServerLevel level, NpcEntity defender, String threatName) {
        if (!CultureConfig.cultureEnabled || defender.getHome() == null
                || level.dimension() != Level.OVERWORLD) return;
        if (defender.blockPosition().distSqr(defender.getHome()) > 32.0 * 32.0) return;
        CampRegistry registry = CampRegistry.get(level);
        CampRegistry.Camp camp = registry.campNear(defender.getHome(), 48);
        if (camp == null) return;
        long day = dayOf(level);
        CultureProfile profile = camp.culture;
        if (day - profile.lastDefenceDay < DEFENCE_CHRONICLE_COOLDOWN_DAYS) return;
        profile.lastDefenceDay = day;
        String name = defender.familyData().fullName();
        if (name.isBlank()) name = defender.getDisplayName().getString();
        profile.heroName = name;
        profile.record(day, "difesa",
                name + " ha difeso il campo da " + threatName + ".",
                CultureConfig.chronicleMaxEntries);
        registry.cultureChanged();
    }

    /** Scoperta del campo da parte del player: entra in cronaca una volta. */
    public static void recordDiscovery(ServerLevel level, CampRegistry.Camp camp) {
        if (!CultureConfig.cultureEnabled || camp == null) return;
        CampRegistry registry = CampRegistry.get(level);
        if (camp.culture.record(dayOf(level), "scoperta",
                "Un viandante ci ha scoperti e si è fermato a salutarci.",
                CultureConfig.chronicleMaxEntries)) {
            registry.cultureChanged();
        }
    }

    // ---------- Dialoghi ----------

    /** Profilo del campo dell'NPC, derivato al volo solo se mai derivato. */
    private static CultureProfile profileFor(ServerLevel level, NpcEntity npc) {
        if (!CultureConfig.cultureEnabled || npc.getHome() == null
                || level.dimension() != Level.OVERWORLD) return null;
        CampRegistry registry = CampRegistry.get(level);
        CampRegistry.Camp camp = registry.campNear(npc.getHome(), 48);
        if (camp == null) return null;
        if (!camp.culture.initialized && level.hasChunkAt(camp.center)) {
            derive(level, registry, camp, residentsOf(level, camp), dayOf(level));
        }
        return camp.culture.initialized ? camp.culture : null;
    }

    private static long dialogueSeed(ServerLevel level, NpcEntity npc) {
        return dayOf(level) * 31L + npc.getUUID().hashCode();
    }

    /** Saluto tipico del campo ("" se cultura spenta o NPC senza campo). */
    public static String greetingPhrase(ServerLevel level, NpcEntity npc) {
        CultureProfile profile = profileFor(level, npc);
        return profile == null ? "" : profile.greetingFor(dialogueSeed(level, npc));
    }

    /**
     * Riga culturale per il dialogo adulto: identità, valore dominante,
     * proverbio e un ricordo di cronaca che ruota col giorno. Inizia con
     * uno spazio, pronta da appendere. "" se cultura spenta/senza campo.
     */
    public static String dialogueLine(ServerLevel level, NpcEntity npc) {
        CultureProfile profile = profileFor(level, npc);
        if (profile == null) return "";
        long seed = dialogueSeed(level, npc);
        StringBuilder line = new StringBuilder();
        line.append(" Siamo ").append(profile.biomeLabelIt());
        String jobLabel = CultureProfile.jobLabelIt(profile.dominantJob);
        if (!jobLabel.isEmpty()) line.append(", soprattutto ").append(jobLabel);
        line.append(": qui conta ").append(profile.dominantValueName())
                .append(", il nostro vessillo è ").append(CultureProfile.colorLabelIt(profile.color))
                .append(" e a tavola va forte ").append(profile.stapleFoodLabelIt()).append(". ");
        line.append(profile.sayingFor(seed));
        CultureProfile.ChronicleEntry memory = profile.entryFor(seed);
        if (memory != null) {
            line.append(" Ricordiamo ancora: ").append(memory.text())
                    .append(" (giorno ").append(memory.day()).append(").");
        }
        if (!profile.heroName.isEmpty()) {
            line.append(" Il nostro eroe è ").append(profile.heroName).append(".");
        }
        line.append(" Portami un libro e ti racconto la nostra cronaca.");
        return line.toString();
    }

    /** Cronaca raccontata (libro in mano): fondazione + voci recenti, max 4. */
    public static String chronicleText(ServerLevel level, NpcEntity npc) {
        CultureProfile profile = profileFor(level, npc);
        if (profile == null || profile.chronicle.isEmpty()) return "";
        StringBuilder text = new StringBuilder();
        text.append("La cronaca di ").append(profile.biomeLabelIt())
                .append(" (vessillo ").append(CultureProfile.colorLabelIt(profile.color)).append("): ");
        List<CultureProfile.ChronicleEntry> entries = profile.chronicle;
        int from = Math.max(0, entries.size() - 3);
        // La fondazione si racconta sempre, anche se è vecchia o se una
        // "prima volta" è stata registrata prima della prima derivazione.
        if (from > 0) {
            for (CultureProfile.ChronicleEntry entry : entries) {
                if ("fondazione".equals(entry.kind())) {
                    text.append("Giorno ").append(entry.day()).append(": ")
                            .append(entry.text()).append(" ");
                    break;
                }
            }
        }
        for (int i = from; i < entries.size(); i++) {
            CultureProfile.ChronicleEntry entry = entries.get(i);
            text.append("Giorno ").append(entry.day()).append(": ").append(entry.text()).append(" ");
        }
        if (profile.festivalCount > 0) {
            text.append("Abbiamo già celebrato ").append(profile.festivalCount)
                    .append(profile.festivalCount == 1 ? " festa" : " feste")
                    .append(", l'ultima la ").append(profile.lastFestivalName()).append(".");
        }
        return text.toString().trim();
    }
}
