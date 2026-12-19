package it.alex.npclife.trade;

import it.alex.npclife.CampRegistry;
import it.alex.npclife.NpcEntity;
import it.alex.npclife.NpcLifeConfig;
import it.alex.npclife.NpcLifeMod;
import it.alex.npclife.culture.CultureService;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.PriceCatalog;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Commercio tra biomi, forma semplice (Alex): niente carovana grande.
 * Un piccolo gruppo (2 NPC con lo zaino sulle spalle) viaggia davvero
 * a piedi tra villaggi di territori diversi e vende le specialita'
 * locali dove mancano: taiga (abete/bacche/pelli) <-> pianura
 * (grano/patate/carote), costa (pesce) <-> montagna (ferro/carbone)...
 *
 * Regole oneste del mondo:
 * - Una rotta nasce solo da un incontro vero: il gruppo esplora e
 *   arriva fisicamente all'altro campo. Prima di allora i due villaggi
 *   non si conoscono e non commerciano.
 * - Le merci viaggiano nello zaino/inventario vero del capo gruppo:
 *   comprate dalle scorte vere di un'impresa (o raccolte), vendute a
 *   un'impresa vera dell'altro campo. Denaro sempre trasferito,
 *   mai creato. Niente teleport di merci.
 * - Viaggio solo in chunk caricati: se il terreno avanti non e'
 *   caricato il gruppo si ferma e aspetta (pausa come vanilla);
 *   mai generazione di terreno lontano, mai forceload extra.
 * - Prezzi da scarsita' locale + distanza (TradePricing): la
 *   specialita' lontana costa cara, anche per il player, che puo'
 *   fare da intermediario comprando dove abbonda e vendendo dove manca.
 * - Ogni scambio completato muove relazione e cronaca dei due campi:
 *   cultura e rapporti crescono dai fatti, non da un dado.
 */
public final class TradeService {
    private TradeService() {}

    // ---------- Profilo territoriale di un campo ----------

    /** Specialita' del campo: bioma vero se chunk caricato, cultura come ripiego. */
    public static BiomeSpecialty.Profile profileAt(ServerLevel level, CampRegistry.Camp camp) {
        if (camp == null) return BiomeSpecialty.profileFor(null);
        if (level.hasChunk(camp.center.getX() >> 4, camp.center.getZ() >> 4)) {
            String biomeId = level.getBiome(camp.center).unwrapKey()
                    .map(key -> key.location().toString()).orElse("");
            BiomeSpecialty.Profile profile = BiomeSpecialty.profileForBiomeId(biomeId);
            if (profile.territory() != BiomeSpecialty.Territory.UNKNOWN) return profile;
        }
        return switch (camp.culture.biomeKind) {
            case "costa" -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.COAST);
            case "montagna" -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.MOUNTAIN);
            case "deserto" -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.DESERT);
            case "foresta" -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.FOREST);
            case "neve" -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.SNOW);
            case "palude" -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.SWAMP);
            default -> BiomeSpecialty.profileFor(BiomeSpecialty.Territory.PLAINS);
        };
    }

    // ---------- Pensiero raro: partenze dei gruppi con zaino ----------

    /**
     * Chiamato da CampManager ogni ~60s sfalsato, dentro guard("commercio").
     * Al massimo una partenza per controllo in tutto il mondo: i viaggi
     * sono eventi, non traffico continuo.
     */
    public static void tick(MinecraftServer server, ServerLevel level) {
        if (!NpcLifeConfig.tradeEnabled || !NpcLifeConfig.economyEnabled) return;
        if (level.dimension() != Level.OVERWORLD) return;
        long dayTime = level.getDayTime() % 24000L;
        if (dayTime >= 11000) return; // si parte di giorno
        long day = level.getDayTime() / 24000L;
        CampRegistry registry = CampRegistry.get(level);
        TradeRegistry trade = TradeRegistry.get(level);

        // Memo profili per questo controllo: un profilo per campo, non per coppia.
        Map<BlockPos, BiomeSpecialty.Profile> profileMemo = new HashMap<>();
        for (CampRegistry.Camp camp : registry.camps()) {
            if (!camp.discovered || !level.hasChunk(camp.center.getX() >> 4, camp.center.getZ() >> 4)) continue;
            // Destinazione (pura) prima della query entita': niente scansione
            // NPC per campi senza meta possibile. Ordine RNG invariato:
            // il tiro di probabilita' resta dopo entrambi i gate.
            CampRegistry.Camp destination = chooseDestination(level, registry, trade, camp, day, profileMemo);
            if (destination == null) continue;
            List<NpcEntity> npcs = adultsAt(level, camp.center);
            if (npcs.size() < 4) continue; // il campo non si svuota per commerciare
            boolean travelling = false;
            for (NpcEntity npc : npcs) if (npc.isCaravanTravelling()) { travelling = true; break; }
            if (travelling) continue;
            if (level.random.nextDouble() > NpcLifeConfig.tradeDepartureChance) continue;
            if (tryDepart(server, level, registry, trade, camp, destination, npcs, day)) {
                return; // una partenza per controllo
            }
        }
    }

    private static List<NpcEntity> adultsAt(ServerLevel level, BlockPos center) {
        List<NpcEntity> out = new ArrayList<>();
        for (NpcEntity npc : level.getEntitiesOfClass(NpcEntity.class,
                new AABB(center).inflate(48))) {
            if (npc.familyData().stage().isMinor()) continue;
            if (npc.isMigrating()) continue;
            if (center.distSqr(npc.getHome() == null ? center : npc.getHome()) > 32 * 32) continue;
            out.add(npc);
        }
        return out;
    }

    /**
     * Destinazione: prima le rotte conosciute con un affare vero
     * (surplus locale desiderato la'), poi l'esplorazione verso un
     * campo sconosciuto di territorio diverso entro la distanza max.
     */
    private static CampRegistry.Camp chooseDestination(ServerLevel level, CampRegistry registry,
                                                       TradeRegistry trade,
                                                       CampRegistry.Camp origin, long day,
                                                       Map<BlockPos, BiomeSpecialty.Profile> profileMemo) {
        BiomeSpecialty.Profile originProfile = profileMemo.computeIfAbsent(
                origin.center, k -> profileAt(level, origin));
        CampRegistry.Camp bestKnown = null;
        double bestScore = 0;
        CampRegistry.Camp nearestUnknown = null;
        double nearestUnknownDist = Double.MAX_VALUE;
        for (CampRegistry.Camp other : registry.camps()) {
            if (other == origin || !other.discovered) continue;
            double dist = Math.sqrt(origin.center.distSqr(other.center));
            if (dist < 96 || dist > NpcLifeConfig.tradeMaxDistanceBlocks) continue;
            BiomeSpecialty.Profile otherProfile = profileMemo.computeIfAbsent(
                    other.center, k -> profileAt(level, other));
            if (otherProfile.territory() == originProfile.territory()) continue;
            TradeRegistry.Route route = trade.routeBetween(origin.center, other.center);
            if (route == null) {
                if (dist < nearestUnknownDist) {
                    nearestUnknownDist = dist;
                    nearestUnknown = other;
                }
                continue;
            }
            if (day - route.lastTripDay < NpcLifeConfig.tradeTripCooldownDays) continue;
            double score = 0;
            for (String itemId : originProfile.abundant()) {
                if (BiomeSpecialty.isDesired(otherProfile, itemId)) {
                    score += TradePricing.profitPerUnit(originProfile, otherProfile, itemId, dist);
                }
            }
            if (score > bestScore) { bestScore = score; bestKnown = other; }
        }
        if (bestKnown != null && bestScore > 0) return bestKnown;
        return nearestUnknown; // esplorazione: primo incontro possibile
    }

    private static boolean tryDepart(MinecraftServer server, ServerLevel level,
                                     CampRegistry registry, TradeRegistry trade,
                                     CampRegistry.Camp origin, CampRegistry.Camp destination,
                                     List<NpcEntity> npcs, long day) {
        // Capo gruppo: mercante o esploratore adulto, non dipendente.
        NpcEntity leader = null;
        NpcEntity companion = null;
        for (NpcEntity npc : npcs) {
            if (npc.getEconomyData().isEmployed()) continue;
            if ("mercante".equals(npc.getJob()) || "esploratore".equals(npc.getJob())) {
                if (leader == null) leader = npc;
                else if (companion == null) companion = npc;
            }
        }
        if (leader == null) return false;
        if (companion == null) {
            for (NpcEntity npc : npcs) {
                if (npc != leader && !npc.getEconomyData().isEmployed()) { companion = npc; break; }
            }
        }
        if (companion == null) return false;

        BiomeSpecialty.Profile originProfile = profileAt(level, origin);
        BiomeSpecialty.Profile destProfile = profileAt(level, destination);
        double dist = Math.sqrt(origin.center.distSqr(destination.center));

        // Carico: specialita' locale desiderata la', da scorte vere.
        String cargoId = null;
        int cargoCount = 0;
        for (String itemId : originProfile.abundant()) {
            if (!BiomeSpecialty.isDesired(destProfile, itemId)
                    && trade.knows(origin.center, destination.center)) continue;
            Item item = PriceCatalog.itemById(itemId);
            if (item == null) continue;
            int bundle = TradePricing.bundleSize(itemId);
            int loaded = loadCargo(level, registry, leader, origin, originProfile, item, bundle * 2);
            if (loaded >= bundle) { cargoId = itemId; cargoCount = loaded; break; }
        }
        boolean scouting = !trade.knows(origin.center, destination.center);
        if (cargoId == null && !scouting) return false; // rotta nota senza merce: niente viaggio a vuoto

        UUID groupId = UUID.randomUUID();
        if (!leader.startCaravan(destination.center, origin.center,
                cargoId == null ? "" : cargoId, groupId, true)) return false;
        if (!companion.startCaravan(destination.center, origin.center, "", groupId, false)) {
            leader.finishCaravan();
            return false;
        }
        TradeRegistry.Route route = trade.routeBetween(origin.center, destination.center);
        if (route != null) { route.lastTripDay = day; trade.routeChanged(); }

        String cargoText = cargoId == null ? "per esplorare e conoscere gente nuova"
                : "con " + cargoCount + "x "
                + PriceCatalog.itemById(cargoId).getDescription().getString()
                + " negli zaini, da vendere dove manca";
        announce(server, origin.center, "<" + leader.getDisplayName().getString() + "> Partiamo "
                + cargoText + ". Destinazione: gente di "
                + destProfile.displayNameIt().toLowerCase() + ".");
        NpcLifeMod.LOGGER.info("NPC Life commercio: gruppo di {} parte da {} verso {} ({})",
                leader.getDisplayName().getString(), origin.center, destination.center,
                scouting ? "esplorazione" : "rotta conosciuta");
        return true;
    }

    /**
     * Carica merce vera nello zaino del capo: prima compra dalle scorte
     * di un'impresa del campo al prezzo locale (portafoglio -> cassa),
     * altrimenti usa cio' che ha gia' raccolto in inventario.
     * Ritorna quante unita' sono davvero nello zaino.
     */
    private static int loadCargo(ServerLevel level, CampRegistry registry, NpcEntity leader,
                                 CampRegistry.Camp origin, BiomeSpecialty.Profile originProfile,
                                 Item item, int wanted) {
        int already = leader.countItem(item);
        if (already >= wanted) return wanted;
        int need = wanted - already;
        if (!leader.hasInventorySpaceFor(item, need)) return already;
        EconomyConfig cfg = NpcLifeConfig.economyConfig();
        for (BusinessData b : registry.businesses()) {
            if (!b.isOpen() || !origin.center.equals(b.campCenter)) continue;
            if (b.ownerId != null && b.ownerId.equals(leader.getUUID())) {
                // La sua impresa: merce sua, si sposta senza pagare se stesso.
                int take = Math.min(need, b.stock.count(item));
                if (take > 0 && b.stock.take(item, take)
                        && leader.addToInventory(new ItemStack(item, take))) {
                    registry.businessChanged();
                    return already + take;
                }
                continue;
            }
            int take = Math.min(need, b.stock.count(item));
            if (take <= 0) continue;
            int price = Math.max(1, (int) Math.ceil(
                    TradePricing.acquisitionUnitPrice(originProfile, itemIdOf(item)) * take));
            if (!leader.getEconomyData().canSpend(price)) continue;
            if (b.capitalEmeralds > cfg.maxCapitalEmeralds - price) continue;
            if (!b.stock.take(item, take)) continue;
            if (!leader.addToInventory(new ItemStack(item, take))) {
                b.stock.put(item, take, cfg); // ripristina: niente sparisce
                continue;
            }
            leader.getEconomyData().spend(price);
            b.capitalEmeralds += price;
            registry.businessChanged();
            return already + take;
        }
        return already;
    }

    private static String itemIdOf(Item item) {
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
        return id == null ? "" : id.toString();
    }

    // ---------- Arrivo: incontro, scambio vero, ritorno ----------

    /** Chiamato da NpcEntity quando un viaggiatore arriva a destinazione. */
    public static void onArrived(ServerLevel level, NpcEntity npc) {
        if (level.dimension() != Level.OVERWORLD) { npc.finishCaravan(); return; }
        CampRegistry registry = CampRegistry.get(level);
        TradeRegistry trade = TradeRegistry.get(level);
        long day = level.getDayTime() / 24000L;
        BlockPos here = npc.caravanDestination();
        BlockPos home = npc.caravanHome();
        if (here == null || home == null) { npc.finishCaravan(); return; }
        CampRegistry.Camp hereCamp = registry.campNear(here, 16);
        CampRegistry.Camp homeCamp = registry.campNear(home, 16);
        if (!npc.caravanLeader()) {
            if (npc.caravanPhase() == NpcEntity.CARAVAN_OUT) npc.turnCaravanHome();
            else npc.finishCaravan();
            return;
        }
        if (hereCamp == null || homeCamp == null
                || hereCamp.center.distSqr(homeCamp.center)
                        > (double) NpcLifeConfig.tradeMaxDistanceBlocks
                                * NpcLifeConfig.tradeMaxDistanceBlocks) {
            if (npc.caravanPhase() == NpcEntity.CARAVAN_OUT) npc.turnCaravanHome();
            else npc.finishCaravan();
            return;
        }

        if (npc.caravanPhase() == NpcEntity.CARAVAN_OUT) {
            boolean firstMeeting = !trade.knows(home, here);
            TradeRegistry.Route route = trade.recordMeeting(home, here, day);
            if (route != null) { route.lastTripDay = day; trade.routeChanged(); }
            if (firstMeeting && hereCamp != null && homeCamp != null) {
                String text = "Viaggiatori con gli zaini da "
                        + profileAt(level, homeCamp).displayNameIt().toLowerCase()
                        + " sono arrivati a piedi: primo incontro tra i nostri popoli.";
                CultureService.record(level, here, "primo_incontro", text);
                CultureService.record(level, home, "primo_incontro",
                        "I nostri viaggiatori hanno raggiunto gente di "
                                + profileAt(level, hereCamp).displayNameIt().toLowerCase()
                                + ": una nuova rotta e' aperta.");
                announce(level.getServer(), here, "Un gruppo con gli zaini e' arrivato da lontano: "
                        + npc.getDisplayName().getString() + " e compagni, gente di "
                        + profileAt(level, homeCamp).displayNameIt().toLowerCase() + ".");
            }
            // Vende il carico e compra la specialita' di qui per il ritorno.
            boolean traded = exchangeAt(level, registry, npc, hereCamp, homeCamp);
            if (traded && route != null) {
                route.relation = Math.min(100, route.relation + 4);
                route.lastTradeDay = day;
                trade.routeChanged();
            }
            npc.turnCaravanHome();
        } else {
            // Ritorno a casa: vende la specialita' lontana QUI (here =
            // campo di casa dopo l'inversione di turnCaravanHome).
            boolean traded = exchangeAt(level, registry, npc, hereCamp, homeCamp);
            TradeRegistry.Route route = trade.routeBetween(home, here);
            if (route != null) {
                route.completedTrips++;
                if (traded) {
                    route.relation = Math.min(100, route.relation + 4);
                    route.lastTradeDay = day;
                }
                trade.routeChanged();
            }
            if (traded) {
                CultureService.record(level, here, "commercio",
                        "Il gruppo con gli zaini e' tornato con merci di terre lontane.");
            }
            npc.finishCaravan();
        }
    }

    /**
     * Scambio vero al campo di arrivo: vende il carico del capo a
     * un'impresa locale al prezzo di scarsita'+distanza, poi compra
     * la specialita' locale per il viaggio di ritorno. Solo il capo
     * (chi ha il carico) scambia; il compagno segue e basta.
     */
    private static boolean exchangeAt(ServerLevel level, CampRegistry registry, NpcEntity leader,
                                      CampRegistry.Camp hereCamp, CampRegistry.Camp otherCamp) {
        if (hereCamp == null || otherCamp == null) return false;
        String cargoId = leader.caravanCargoItemId();
        if (cargoId == null || cargoId.isEmpty()) {
            // Compagno senza carico, o esplorazione a zaino vuoto:
            // prova comunque a comprare la specialita' locale.
            return buyLocalSpecialty(level, registry, leader, hereCamp, otherCamp);
        }
        Item cargo = PriceCatalog.itemById(cargoId);
        if (cargo == null) { leader.setCaravanCargo(""); return false; }
        int count = leader.countItem(cargo);
        if (count <= 0) { leader.setCaravanCargo(""); return false; }
        BiomeSpecialty.Profile hereProfile = profileAt(level, hereCamp);
        double dist = Math.sqrt(hereCamp.center.distSqr(otherCamp.center));
        int bundle = TradePricing.bundleSize(cargoId);
        int bundles = count / bundle;
        if (bundles <= 0) return false;
        int unitBundlesPrice = TradePricing.bundleEmeralds(
                TradePricing.deliveredUnitPrice(hereProfile, cargoId, dist), bundle);
        EconomyConfig cfg = NpcLifeConfig.economyConfig();
        boolean traded = false;
        for (BusinessData b : registry.businesses()) {
            if (!b.isOpen() || !hereCamp.center.equals(b.campCenter)) continue;
            if (b.ownerId != null && b.ownerId.equals(leader.getUUID())) continue;
            int sellBundles = Math.min(bundles, b.capitalEmeralds / Math.max(1, unitBundlesPrice));
            sellBundles = Math.min(sellBundles,
                    b.stock.spaceFor(cargo, cfg) / bundle);
            if (sellBundles <= 0) continue;
            int amount = sellBundles * bundle;
            int price = sellBundles * unitBundlesPrice;
            if (!leader.getEconomyData().canEarn(price, cfg)) continue;
            if (!b.stock.put(cargo, amount, cfg)) continue;
            if (!leader.consumeItem(cargo, amount)) {
                b.stock.take(cargo, amount); // ripristina
                continue;
            }
            b.capitalEmeralds -= price;
            leader.getEconomyData().earn(price, cfg);
            b.addDemand(cargoId, sellBundles, level.getDayTime() / 24000L);
            registry.businessChanged();
            traded = true;
            announce(level.getServer(), hereCamp.center,
                    "<" + leader.getDisplayName().getString() + "> Affare fatto: "
                            + amount + "x " + cargo.getDescription().getString()
                            + " per " + price + " smeraldi. Da noi abbonda, qui mancava!");
            break;
        }
        if (leader.countItem(cargo) < bundle) leader.setCaravanCargo("");
        boolean bought = buyLocalSpecialty(level, registry, leader, hereCamp, otherCamp);
        return traded || bought;
    }

    /** Compra la specialita' locale desiderata a casa, per il ritorno. */
    private static boolean buyLocalSpecialty(ServerLevel level, CampRegistry registry,
                                             NpcEntity leader, CampRegistry.Camp hereCamp,
                                             CampRegistry.Camp homeCamp) {
        if (!leader.caravanCargoItemId().isEmpty()) return false; // zaino gia' carico
        BiomeSpecialty.Profile hereProfile = profileAt(level, hereCamp);
        BiomeSpecialty.Profile homeProfile = profileAt(level, homeCamp);
        for (String itemId : hereProfile.abundant()) {
            if (!BiomeSpecialty.isDesired(homeProfile, itemId)) continue;
            Item item = PriceCatalog.itemById(itemId);
            if (item == null) continue;
            int bundle = TradePricing.bundleSize(itemId);
            int loaded = loadCargo(level, registry, leader, hereCamp, hereProfile, item, bundle * 2);
            if (loaded >= bundle) {
                leader.setCaravanCargo(itemId);
                return true;
            }
        }
        return false;
    }

    // ---------- Player intermediario / specialita' lontane ----------

    /**
     * Scambio player <-> NPC sulle specialita' di bioma, prima del
     * commercio normale. Ritorna il messaggio, o null se non e' un
     * affare di specialita' (il chiamante prosegue col trade normale).
     * Player intermediario: compra dove abbonda (prezzo locale basso
     * via impresa), vende dove manca a prezzo di scarsita'.
     */
    public static String playerSpecialtyTrade(ServerLevel level, Player player, NpcEntity npc,
                                              ItemStack held) {
        if (!NpcLifeConfig.tradeEnabled || npc.getHome() == null
                || level.dimension() != Level.OVERWORLD) return null;
        CampRegistry registry = CampRegistry.get(level);
        CampRegistry.Camp camp = registry.campNear(npc.getHome(), 32);
        if (camp == null) return null;
        BiomeSpecialty.Profile profile = profileAt(level, camp);
        String heldId = itemIdOf(held.getItem());
        if (!held.is(Items.EMERALD) && BiomeSpecialty.isDesired(profile, heldId)) {
            int bundle = TradePricing.bundleSize(heldId);
            int price = TradePricing.bundleEmeralds(
                    TradePricing.localUnitPrice(profile, heldId), bundle);
            if (held.getCount() < bundle) {
                return "Qui " + held.getItem().getDescription().getString()
                        + " manca davvero: ti compro pacchi da " + bundle + " a " + price
                        + " smeraldi. Portamene da dove abbonda!";
            }
            EconomyConfig cfg = NpcLifeConfig.economyConfig();
            BusinessData business = registry.businessByOwner(npc.getUUID());
            if (business != null && business.isOpen()
                    && business.capitalEmeralds >= price
                    && business.stock.canPut(held.getItem(), bundle, cfg)) {
                held.shrink(bundle);
                if (!business.stock.put(held.getItem(), bundle, cfg)) {
                    held.grow(bundle);
                    return "Magazzino pieno, grazie comunque.";
                }
                business.capitalEmeralds -= price;
                registry.businessChanged();
                giveEmeralds(player, price);
                return "Affare fatto! " + bundle + "x "
                        + held.getItem().getDescription().getString() + " per " + price
                        + " smeraldi: qui e' merce rara.";
            }
            if (npc.getEconomyData().canSpend(price)
                    && npc.hasInventorySpaceFor(held.getItem(), bundle)) {
                held.shrink(bundle);
                npc.addToInventory(new ItemStack(held.getItem(), bundle));
                npc.getEconomyData().spend(price);
                giveEmeralds(player, price);
                return "Affare fatto! " + bundle + "x "
                        + held.getItem().getDescription().getString() + " per " + price
                        + " smeraldi: qui e' merce rara.";
            }
            return "Vorrei comprartela, ma non ho abbastanza smeraldi adesso.";
        }
        return null;
    }

    private static void giveEmeralds(Player player, int amount) {
        ItemStack payment = new ItemStack(Items.EMERALD, amount);
        if (!player.getInventory().add(payment)) player.drop(payment, false);
    }

    /** Riga di dialogo: cosa abbonda e cosa manca qui. */
    public static String dialogueLine(ServerLevel level, NpcEntity npc) {
        if (!NpcLifeConfig.tradeEnabled || npc.getHome() == null
                || level.dimension() != Level.OVERWORLD) return "";
        CampRegistry.Camp camp = CampRegistry.get(level).campNear(npc.getHome(), 32);
        if (camp == null) return "";
        BiomeSpecialty.Profile profile = profileAt(level, camp);
        if (profile.abundant().isEmpty()) return "";
        StringBuilder sb = new StringBuilder(" Qui abbonda ");
        sb.append(itemName(profile.abundant().get(0)));
        if (!profile.desired().isEmpty()) {
            sb.append(", ma ci manca ").append(itemName(profile.desired().get(0)))
                    .append(": chi ce lo porta da lontano fa un affare");
        }
        sb.append(".");
        return sb.toString();
    }

    private static String itemName(String itemId) {
        Item item = PriceCatalog.itemById(itemId);
        return item == null ? itemId : item.getDescription().getString().toLowerCase();
    }

    // ---------- Diagnostica console-safe ----------

    public static String status(MinecraftServer server) {
        ServerLevel level = server.overworld();
        CampRegistry registry = CampRegistry.get(level);
        TradeRegistry trade = TradeRegistry.get(level);
        StringBuilder sb = new StringBuilder();
        sb.append("Commercio tra biomi: ").append(NpcLifeConfig.tradeEnabled ? "attivo" : "disattivato")
                .append(", campi scoperti ").append(
                        registry.camps().stream().filter(c -> c.discovered).count())
                .append(", rotte conosciute ").append(trade.routes().size()).append(".");
        for (TradeRegistry.Route r : trade.routes()) {
            sb.append(" [").append(r.a.toShortString()).append(" <-> ")
                    .append(r.b.toShortString()).append(", ")
                    .append(Math.round(r.distance())).append(" blocchi, relazione ")
                    .append(r.relation).append(", viaggi ").append(r.completedTrips).append("]");
        }
        return sb.toString();
    }

    private static void announce(MinecraftServer server, BlockPos pos, String message) {
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            if (player.blockPosition().distSqr(pos) <= 64.0 * 64.0) {
                player.sendSystemMessage(Component.literal(message));
            }
        }
    }
}
