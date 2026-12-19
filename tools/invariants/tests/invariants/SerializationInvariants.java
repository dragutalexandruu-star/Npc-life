package invariants;

import it.alex.npclife.CampRegistry;
import it.alex.npclife.culture.CultureProfile;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.NpcEconomyData;
import it.alex.npclife.economy.ShopInventory;
import it.alex.npclife.family.Affinity;
import it.alex.npclife.family.FamilyData;
import it.alex.npclife.trade.TradeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Items;

import java.util.Arrays;
import java.util.UUID;

import static invariants.Harness.check;
import static invariants.Harness.checkEq;
import static invariants.Harness.probe;
import static invariants.Harness.section;

/**
 * Round-trip save->load delle strutture persistite + lettura difensiva di
 * NBT corrotto/manomesso (clamp, dedupe, default v1). Nota: lo stub NBT non
 * fa serializzazione binaria; si testa la logica delle classi reali.
 */
public final class SerializationInvariants {
    private SerializationInvariants() {}

    public static void run() {
        EconomyConfig cfg = EconomyConfig.defaults();

        section("Serializzazione: NpcEconomyData");
        NpcEconomyData eco = new NpcEconomyData();
        eco.walletEmeralds = 37;
        eco.entrepreneurTrait = 72;
        eco.employerBusinessId = UUID.randomUUID();
        eco.role = BusinessData.Role.ARTISAN;
        eco.dailySalary = 3;
        eco.personalReputation = -12;
        eco.ownedBusinessId = UUID.randomUUID();
        CompoundTag ecoTag = new CompoundTag();
        eco.saveTo(ecoTag);
        NpcEconomyData ecoLoaded = new NpcEconomyData();
        ecoLoaded.loadFrom(ecoTag);
        check("round-trip completo portafoglio/contratto",
                ecoLoaded.walletEmeralds == 37 && ecoLoaded.entrepreneurTrait == 72
                && eco.employerBusinessId.equals(ecoLoaded.employerBusinessId)
                && ecoLoaded.role == BusinessData.Role.ARTISAN
                && ecoLoaded.dailySalary == 3 && ecoLoaded.personalReputation == -12
                && eco.ownedBusinessId.equals(ecoLoaded.ownedBusinessId));
        NpcEconomyData ecoDefaults = new NpcEconomyData();
        ecoDefaults.loadFrom(new CompoundTag());
        check("tag vuoto (mondo v1): default sicuri, tratto da assegnare",
                ecoDefaults.walletEmeralds == 0 && ecoDefaults.entrepreneurTrait == -1
                && !ecoDefaults.isEmployed() && ecoDefaults.dailySalary == 0);
        CompoundTag tamperedEco = new CompoundTag();
        tamperedEco.putInt("EcoWallet", -500);
        tamperedEco.putInt("EcoTrait", 9999);
        tamperedEco.putInt("EcoSalary", 9999);
        tamperedEco.putInt("EcoReputation", -9999);
        NpcEconomyData ecoClamped = new NpcEconomyData();
        ecoClamped.loadFrom(tamperedEco);
        check("NBT manomesso: wallet/salario/reputazione clampati, salario senza datore azzerato",
                ecoClamped.walletEmeralds == 0 && ecoClamped.entrepreneurTrait == 100
                && ecoClamped.dailySalary == 0 && ecoClamped.personalReputation == -100);
        CompoundTag badRole = new CompoundTag();
        badRole.putUUID("EcoEmployer", UUID.randomUUID());
        badRole.putString("EcoRole", "DIRETTORE_SUPREMO");
        badRole.putInt("EcoSalary", 2);
        NpcEconomyData ecoBadRole = new NpcEconomyData();
        ecoBadRole.loadFrom(badRole);
        check("ruolo sconosciuto in NBT ricade su CLERK senza crash",
                ecoBadRole.role == BusinessData.Role.CLERK && ecoBadRole.dailySalary == 2);

        section("Serializzazione: BusinessData");
        BusinessData business = new BusinessData();
        business.brandName = "Panetteria di Marco";
        business.sector = BusinessData.Sector.BAKERY;
        business.stage = BusinessData.Stage.SHOP;
        business.founderId = UUID.randomUUID();
        business.ownerId = business.founderId;
        business.campCenter = new BlockPos(10, 64, 20);
        business.shopPos = new BlockPos(12, 64, 22);
        business.capitalEmeralds = 123;
        business.reputation = 45;
        business.generation = 2;
        business.daysInRed = 1;
        business.foundedDay = 30;
        business.lastPriceUpdateDay = 44;
        business.lastPlayerTradeTick = 98765;
        business.salesTotal = 77;
        business.stock.put(Items.BREAD, 20, cfg);
        business.stock.put(Items.WHEAT, 9, cfg);
        UUID employeeId = UUID.randomUUID();
        BusinessData.EmployeeRecord record = new BusinessData.EmployeeRecord(
                employeeId, BusinessData.Role.HELPER, 2, 40);
        record.lastPaidDay = 44;
        record.owedEmeralds = 3;
        record.unpaidDays = 1;
        record.satisfaction = 15;
        business.employees.add(record);
        BusinessData.SupplierRecord supplier = new BusinessData.SupplierRecord();
        supplier.npcId = UUID.randomUUID();
        supplier.itemId = "minecraft:wheat";
        supplier.wholesaleBundleEmeralds = 1;
        supplier.lastDeliveryDay = 44;
        business.recordSupplier(supplier);
        business.priceByItemId.put("minecraft:bread", 0.75);
        business.addDemand("minecraft:bread", 4);
        business.addDemand("minecraft:wheat", 2); // domanda senza prezzo salvato
        BusinessData businessLoaded = BusinessData.load(business.save(null), null);
        check("round-trip impresa: identita', cassa, posizioni, contatori",
                business.id.equals(businessLoaded.id)
                && businessLoaded.brandName.equals("Panetteria di Marco")
                && businessLoaded.sector == BusinessData.Sector.BAKERY
                && businessLoaded.stage == BusinessData.Stage.SHOP
                && businessLoaded.capitalEmeralds == 123
                && businessLoaded.reputation == 45
                && businessLoaded.campCenter.equals(business.campCenter)
                && businessLoaded.shopPos.equals(business.shopPos)
                && businessLoaded.lastPlayerTradeTick == 98765
                && businessLoaded.salesTotal == 77);
        check("round-trip impresa: magazzino, dipendente con arretrati, fornitore",
                businessLoaded.stock.count(Items.BREAD) == 20
                && businessLoaded.stock.count(Items.WHEAT) == 9
                && businessLoaded.employees.size() == 1
                && businessLoaded.employee(employeeId).owedEmeralds == 3
                && businessLoaded.employee(employeeId).lastPaidDay == 44
                && businessLoaded.supplierFor(supplier.npcId) != null
                && businessLoaded.supplierFor(supplier.npcId).lastDeliveryDay == 44);
        check("round-trip impresa: prezzi e domanda (anche senza prezzo) conservati",
                businessLoaded.priceByItemId.get("minecraft:bread") == 0.75
                && businessLoaded.demandToday("minecraft:bread") == 4
                && businessLoaded.demandToday("minecraft:wheat") == 2);
        BusinessData businessTwice = BusinessData.load(businessLoaded.save(null), null);
        check("round-trip stabile al secondo giro (save/load/save/load)",
                businessTwice.capitalEmeralds == 123
                && businessTwice.stock.count(Items.BREAD) == 20
                && businessTwice.employees.size() == 1
                && businessTwice.demandToday("minecraft:bread") == 4);

        CompoundTag tamperedBiz = new CompoundTag();
        tamperedBiz.putString("Sector", "SETTORE_FALSO");
        tamperedBiz.putString("Stage", "STADIO_FALSO");
        tamperedBiz.putInt("Capital", -999);
        tamperedBiz.putInt("Reputation", 9999);
        tamperedBiz.putInt("Generation", 0);
        tamperedBiz.putInt("DaysInRed", -5);
        tamperedBiz.putInt("SalesTotal", -1);
        ListTag dupStaff = new ListTag();
        for (int i = 0; i < 3; i++) {
            CompoundTag e = new CompoundTag();
            e.putUUID("Id", employeeId);
            e.putString("Role", "CLERK");
            e.putInt("Salary", 2 + i);
            dupStaff.add(e);
        }
        tamperedBiz.put("Employees", dupStaff);
        BusinessData bizClamped = BusinessData.load(tamperedBiz, null);
        check("NBT impresa manomesso: clamp, enum fallback, dipendenti duplicati deduplicati",
                bizClamped.capitalEmeralds == 0 && bizClamped.reputation == 100
                && bizClamped.generation == 1 && bizClamped.daysInRed == 0
                && bizClamped.salesTotal == 0
                && bizClamped.sector == BusinessData.Sector.GENERAL
                && bizClamped.stage == BusinessData.Stage.STALL
                && bizClamped.employees.size() == 1
                && bizClamped.employee(employeeId).dailySalary == 2);
        CompoundTag hugeStaff = new CompoundTag();
        ListTag staffList = new ListTag();
        for (int i = 0; i < BusinessData.MAX_EMPLOYEES_LOADED + 20; i++) {
            CompoundTag e = new CompoundTag();
            e.putUUID("Id", UUID.randomUUID());
            staffList.add(e);
        }
        hugeStaff.put("Employees", staffList);
        checkEq("load dipendenti con tetto anti-bloat", BusinessData.MAX_EMPLOYEES_LOADED,
                BusinessData.load(hugeStaff, null).employees.size());
        // Vecchio formato: solo Supplier singolo, migra nella mappa.
        CompoundTag legacySupplier = new CompoundTag();
        CompoundTag legacy = new CompoundTag();
        UUID legacyId = UUID.randomUUID();
        legacy.putUUID("Npc", legacyId);
        legacy.putString("Item", "minecraft:wheat");
        legacy.putLong("LastDeliveryDay", 12);
        legacySupplier.put("Supplier", legacy);
        BusinessData migrated = BusinessData.load(legacySupplier, null);
        check("fornitore legacy singolo migra nella mappa per-UUID",
                migrated.supplierFor(legacyId) != null
                && migrated.supplierFor(legacyId).lastDeliveryDay == 12);

        BusinessData nullRole = new BusinessData();
        BusinessData.EmployeeRecord broken = new BusinessData.EmployeeRecord(
                UUID.randomUUID(), null, 2, 0);
        nullRole.employees.add(broken);
        boolean saveThrew = false;
        try {
            nullRole.save(null);
        } catch (NullPointerException e) {
            saveThrew = true;
        }
        check("BusinessData.save ruolo null difensivo", !saveThrew);

        section("Serializzazione: ShopInventory difensivo");
        ShopInventory inventory = new ShopInventory();
        inventory.put(Items.BREAD, 70, cfg); // 64 + 6 in due slot
        ShopInventory inventoryLoaded = new ShopInventory();
        inventoryLoaded.load(inventory.save(null), null);
        checkEq("round-trip magazzino multi-slot", 70, inventoryLoaded.count(Items.BREAD));
        ListTag hostile = new ListTag();
        hostile.add(stockEntry(0, "minecraft:bread", 10));
        hostile.add(stockEntry(0, "minecraft:bread", 64));   // slot duplicato
        hostile.add(stockEntry(1, "minecraft:emerald", 64)); // smeraldi vietati
        hostile.add(stockEntry(2, "minecraft:air", 64));
        hostile.add(stockEntry(3, "minecraft:item_inesistente", 64));
        hostile.add(stockEntry(4, "minecraft:bread", 9999)); // pila oltre maxStack
        hostile.add(stockEntry(5, "minecraft:bread", -5));   // conteggio negativo
        hostile.add(stockEntry(99, "minecraft:bread", 64));  // slot fuori range
        ShopInventory defended = new ShopInventory();
        defended.load(hostile, null);
        check("load magazzino ostile: primo slot vince, smeraldi/air/sconosciuti scartati, pila clampata",
                defended.count(Items.BREAD) == 10 + 64
                && defended.count(Items.EMERALD) == 0);
        ShopInventory cleared = new ShopInventory();
        cleared.put(Items.BREAD, 5, cfg);
        cleared.load(null, null);
        check("load null svuota senza crash", cleared.isEmpty());

        section("Serializzazione: FamilyData e Affinity");
        FamilyData family = new FamilyData();
        family.initialized = true;
        family.firstName = "Marco";
        family.ageDays = 25.5;
        family.surname = "Rossi";
        family.partnerId = UUID.randomUUID();
        family.partnerName = "Giulia";
        family.coupleSinceTick = 12345;
        family.lastChildTick = 999;
        family.parentIds[0] = UUID.randomUUID();
        family.parentNames[0] = "Papa'";
        family.grandparentIds[0] = UUID.randomUUID();
        family.adoptiveParentId = UUID.randomUUID();
        family.addChild(UUID.randomUUID(), "Luca");
        family.birthCamp = new BlockPos(1, 64, 2);
        family.creativity = 88;
        family.intelligence = 91;
        family.creativeGenius = true;
        family.inventedProfession = "ARTIST";
        family.childhoodInterests[0] = 42;
        family.favoriteToy = "minecraft:redstone";
        family.lastGiftTick = 555;
        family.griefUntilTick = -1;
        CompoundTag familyTag = new CompoundTag();
        family.save(familyTag);
        FamilyData familyLoaded = new FamilyData();
        familyLoaded.load(familyTag);
        check("round-trip famiglia completo",
                familyLoaded.initialized && familyLoaded.firstName.equals("Marco")
                && familyLoaded.ageDays == 25.5 && familyLoaded.surname.equals("Rossi")
                && family.partnerId.equals(familyLoaded.partnerId)
                && familyLoaded.coupleSinceTick == 12345
                && family.parentIds[0].equals(familyLoaded.parentIds[0])
                && family.grandparentIds[0].equals(familyLoaded.grandparentIds[0])
                && family.adoptiveParentId.equals(familyLoaded.adoptiveParentId)
                && familyLoaded.childIds.equals(family.childIds)
                && familyLoaded.birthCamp.equals(family.birthCamp)
                && familyLoaded.creativity == 88 && familyLoaded.creativeGenius
                && familyLoaded.profession() != null
                && familyLoaded.childhoodInterests[0] == 42
                && familyLoaded.lastGiftTick == 555);
        FamilyData reused = new FamilyData();
        reused.partnerId = UUID.randomUUID();
        reused.addChild(UUID.randomUUID(), "Vecchio");
        reused.load(new CompoundTag());
        check("load tag vuoto su oggetto riusato: reset completo, adulto v1",
                reused.partnerId == null && reused.childIds.isEmpty()
                && reused.ageDays == 20 && !reused.initialized);
        CompoundTag partial = new CompoundTag();
        CompoundTag partialFamily = new CompoundTag();
        partialFamily.putBoolean("Initialized", true); // niente AgeDays
        partial.put("NpcFamily", partialFamily);
        FamilyData partialLoaded = new FamilyData();
        partialLoaded.load(partial);
        check("compound parziale senza AgeDays non crea un bebe'",
                partialLoaded.ageDays == 20);
        CompoundTag nanAge = new CompoundTag();
        CompoundTag nanFamily = new CompoundTag();
        nanFamily.putDouble("AgeDays", Double.NaN);
        nanFamily.putInt("Creativity", 9999);
        nanFamily.putIntArray("ChildhoodInterests", new int[]{-5, 99999});
        nanAge.put("NpcFamily", nanFamily);
        FamilyData nanLoaded = new FamilyData();
        nanLoaded.load(nanAge);
        check("AgeDays NaN corretto, tratti/interessi clampati",
                nanLoaded.ageDays == 20 && nanLoaded.creativity == 100
                && nanLoaded.childhoodInterests[0] == 0
                && nanLoaded.childhoodInterests[1] == 1000);
        FamilyData widow = new FamilyData();
        widow.partnerName = "Giulia";
        widow.surname = "Rossi";
        CompoundTag widowTag = new CompoundTag();
        widow.save(widowTag);
        FamilyData widowLoaded = new FamilyData();
        widowLoaded.load(widowTag);
        check("vedovo: nome partner in memoria senza partnerId attivo",
                widowLoaded.partnerId == null && widowLoaded.partnerName.equals("Giulia"));
        CompoundTag manyKidsTag = new CompoundTag();
        CompoundTag manyKidsFamily = new CompoundTag();
        ListTag kids = new ListTag();
        UUID sameKid = UUID.randomUUID();
        for (int i = 0; i < FamilyData.MAX_REMEMBERED_CHILDREN + 10; i++) {
            CompoundTag kid = new CompoundTag();
            kid.putUUID("Id", i < 3 ? sameKid : UUID.randomUUID());
            kid.putString("Name", "F" + i);
            kids.add(kid);
        }
        manyKidsFamily.put("Children", kids);
        manyKidsTag.put("NpcFamily", manyKidsFamily);
        FamilyData manyKidsLoaded = new FamilyData();
        manyKidsLoaded.load(manyKidsTag);
        check("load figli: dedupe e tetto anti-bloat",
                manyKidsLoaded.childIds.size() == FamilyData.MAX_REMEMBERED_CHILDREN
                && manyKidsLoaded.childIds.stream().filter(sameKid::equals).count() == 1);

        Affinity affinity = new Affinity();
        UUID friendId = UUID.randomUUID();
        affinity.add(friendId, 55f);
        affinity.add(UUID.randomUUID(), -30f);
        CompoundTag affinityTag = new CompoundTag();
        affinity.save(affinityTag);
        Affinity affinityLoaded = new Affinity();
        affinityLoaded.load(affinityTag);
        check("round-trip affinita'",
                affinityLoaded.size() == 2 && affinityLoaded.get(friendId) == 55f);
        CompoundTag hostileAffinity = new CompoundTag();
        ListTag affinityList = new ListTag();
        for (int i = 0; i < Affinity.MAX_REMEMBERED + 10; i++) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", UUID.randomUUID());
            entry.putFloat("Value", 9999f);
            affinityList.add(entry);
        }
        CompoundTag weakEntry = new CompoundTag();
        weakEntry.putUUID("Id", UUID.randomUUID());
        weakEntry.putFloat("Value", 0.1f);
        affinityList.add(weakEntry);
        hostileAffinity.put("NpcAffinity", affinityList);
        Affinity affinityClamped = new Affinity();
        affinityClamped.load(hostileAffinity);
        check("load affinita' ostile: tetto memoria e clamp valori",
                affinityClamped.size() == Affinity.MAX_REMEMBERED);

        section("Serializzazione: CultureProfile");
        CultureProfile culture = new CultureProfile();
        culture.initialized = true;
        culture.biomeKind = "costa";
        culture.dominantJob = "mercante";
        culture.color = "cyan";
        culture.values[0] = 80;
        culture.foundationDay = 3;
        culture.festivalCount = 5;
        culture.bannerPlaced = true;
        culture.heroName = "Marco";
        culture.record(3, "fondazione", "Fondato il campo", 24);
        culture.record(9, "festa", "Prima festa", 24);
        CultureProfile cultureLoaded = CultureProfile.load(culture.save());
        check("round-trip cultura completo",
                cultureLoaded.initialized && cultureLoaded.biomeKind.equals("costa")
                && cultureLoaded.color.equals("cyan") && cultureLoaded.values[0] == 80
                && cultureLoaded.festivalCount == 5 && cultureLoaded.bannerPlaced
                && cultureLoaded.chronicle.size() == 2
                && cultureLoaded.hasKind("fondazione"));
        CompoundTag hostileCulture = new CompoundTag();
        hostileCulture.putString("BiomeKind", "luna");
        hostileCulture.putString("Color", "trasparente");
        hostileCulture.putIntArray("Values", new int[]{-50, 500});
        hostileCulture.putInt("FestivalCount", -3);
        ListTag chronicleList = new ListTag();
        for (int i = 0; i < 80; i++) {
            CompoundTag entry = new CompoundTag();
            entry.putLong("Day", i);
            entry.putString("Kind", i < 5 ? "fondazione" : "festa");
            entry.putString("Text", "Voce " + i);
            chronicleList.add(entry);
        }
        hostileCulture.put("Chronicle", chronicleList);
        CultureProfile cultureClamped = CultureProfile.load(hostileCulture);
        check("load cultura ostile: fallback, clamp, cronaca deduplicata e con tetto",
                cultureClamped.biomeKind.equals("pianura")
                && cultureClamped.color.equals("yellow")
                && cultureClamped.values[0] == 0 && cultureClamped.values[1] == 100
                && cultureClamped.festivalCount == 0
                && cultureClamped.chronicle.size() <= 64
                && cultureClamped.chronicle.stream()
                        .filter(e -> e.kind().equals("fondazione")).count() == 1);
        check("load cultura tag null/vuoto: profilo da ri-derivare",
                !CultureProfile.load(null).initialized
                && !CultureProfile.load(new CompoundTag()).initialized);

        section("Serializzazione: registri campo/commercio");
        CampRegistry registry = new CampRegistry();
        CampRegistry.Camp campA = registry.addCamp(new BlockPos(0, 64, 0), 100);
        registry.markDiscovered(campA, 200);
        campA.culture.initialized = true;
        campA.culture.biomeKind = "montagna";
        registry.addCamp(new BlockPos(1000, 64, 0), 300, true);
        registry.addBusiness(business);
        registry.recordPregenAttempt();
        registry.setPregenBudgetUsedSeconds(42);
        registry.addOwnedForcedChunk(123456789L);
        CampRegistry registryLoaded = CampRegistry.load(registry.save(new CompoundTag(), null), null);
        check("round-trip registro campi: campi, cultura, imprese, pregen, chunk",
                registryLoaded.camps().size() == 2
                && registryLoaded.camps().get(0).discovered
                && registryLoaded.camps().get(0).culture.biomeKind.equals("montagna")
                && registryLoaded.camps().get(1).pregenerated
                && registryLoaded.businesses().size() == 1
                && registryLoaded.businesses().get(0).capitalEmeralds == 123
                && registryLoaded.pregenAttempts() == 1
                && registryLoaded.pregenBudgetUsedSeconds() == 42
                && registryLoaded.ownedForcedChunks().contains(123456789L));
        // Doppioni nel salvataggio: fonde i flag, un solo campo per centro.
        CompoundTag dupCamps = new CompoundTag();
        ListTag campList = new ListTag();
        campList.add(campEntry(0, 64, 0, false, false));
        campList.add(campEntry(0, 64, 0, true, true));
        dupCamps.put("Camps", campList);
        CampRegistry deduped = CampRegistry.load(dupCamps, null);
        check("load campi duplicati: un solo campo, flag fusi",
                deduped.camps().size() == 1 && deduped.camps().get(0).discovered
                && deduped.camps().get(0).forced);
        // Compatibilita' v1: niente OwnedForcedChunks, campo forced -> 3x3 rivendicato.
        CompoundTag v1 = new CompoundTag();
        ListTag v1Camps = new ListTag();
        v1Camps.add(campEntry(32, 64, 48, true, true));
        v1.put("Camps", v1Camps);
        CampRegistry v1Loaded = CampRegistry.load(v1, null);
        check("mondo v1: chunk forzati ricostruiti 3x3, default pregen sicuri",
                v1Loaded.ownedForcedChunks().size() == 9
                && v1Loaded.pregenAttempts() == 0
                && v1Loaded.camps().get(0).lastDiscoveredGameTime == 100);
        // Imprese duplicate per id nel salvataggio: una sola sopravvive.
        CompoundTag dupBiz = new CompoundTag();
        ListTag bizList = new ListTag();
        bizList.add(business.save(null));
        bizList.add(business.save(null));
        dupBiz.put("Businesses", bizList);
        checkEq("load imprese duplicate per id deduplicate", 1,
                CampRegistry.load(dupBiz, null).businesses().size());
        CompoundTag hostilePregen = new CompoundTag();
        hostilePregen.putInt("PregenAttempts", -5);
        hostilePregen.putInt("PregenPhase", 99);
        hostilePregen.putLong("PregenBudgetUsedSeconds", -100);
        hostilePregen.putLong("PregenChunksRequested", -100);
        hostilePregen.putInt("PregenCursorA", -1);
        CampRegistry pregenClamped = CampRegistry.load(hostilePregen, null);
        check("load pregen manomesso: contatori mai negativi, fase clampata",
                pregenClamped.pregenAttempts() == 0
                && pregenClamped.pregenPhase() == CampRegistry.PREGEN_PHASE_DONE
                && pregenClamped.pregenBudgetUsedSeconds() == 0
                && pregenClamped.pregenChunksRequested() == 0
                && pregenClamped.pregenCursorA() == 0);

        TradeRegistry trade = new TradeRegistry();
        BlockPos routeA = new BlockPos(0, 64, 0);
        BlockPos routeB = new BlockPos(500, 64, 0);
        TradeRegistry.Route route = trade.recordMeeting(routeA, routeB, 10);
        route.relation = 35;
        route.completedTrips = 4;
        route.lastTripDay = 20;
        route.lastTradeDay = 21;
        TradeRegistry tradeLoaded = TradeRegistry.load(trade.save(new CompoundTag(), null), null);
        check("round-trip rotta commerciale",
                tradeLoaded.routes().size() == 1
                && tradeLoaded.routeBetween(routeB, routeA) != null
                && tradeLoaded.routeBetween(routeA, routeB).relation == 35
                && tradeLoaded.routeBetween(routeA, routeB).completedTrips == 4
                && tradeLoaded.routeBetween(routeA, routeB).lastTripDay == 20);
        CompoundTag hostileRoutes = new CompoundTag();
        ListTag routeList = new ListTag();
        routeList.add(routeEntry(0, 0, 500, 0, 9999, -5));
        routeList.add(routeEntry(500, 0, 0, 0, 0, 0));   // duplicato invertito
        routeList.add(routeEntry(9, 9, 9, 9, 0, 0));     // auto-rotta
        hostileRoutes.put("Routes", routeList);
        TradeRegistry routesClamped = TradeRegistry.load(hostileRoutes, null);
        check("load rotte ostili: dedupe invertito, auto-rotta scartata, clamp",
                routesClamped.routes().size() == 1
                && routesClamped.routes().get(0).relation == 100
                && routesClamped.routes().get(0).completedTrips == 0);
        check("array NBT round-trip (valori cultura)",
                Arrays.equals(culture.values, CultureProfile.load(culture.save()).values));
        check("tag compound annidato leggibile (NpcFamily)",
                familyTag.contains("NpcFamily", Tag.TAG_COMPOUND));
    }

    private static CompoundTag stockEntry(int slot, String itemId, int count) {
        CompoundTag entry = new CompoundTag();
        entry.putByte("Slot", (byte) slot);
        CompoundTag stack = new CompoundTag();
        stack.putString("id", itemId);
        stack.putInt("count", count);
        entry.put("Stack", stack);
        return entry;
    }

    private static CompoundTag campEntry(int x, int y, int z, boolean discovered, boolean forced) {
        CompoundTag entry = new CompoundTag();
        entry.putInt("X", x);
        entry.putInt("Y", y);
        entry.putInt("Z", z);
        entry.putBoolean("Discovered", discovered);
        entry.putBoolean("Forced", forced);
        entry.putLong("Created", 100);
        return entry;
    }

    private static CompoundTag routeEntry(int ax, int az, int bx, int bz,
                                          int relation, int trips) {
        CompoundTag entry = new CompoundTag();
        entry.putInt("AX", ax);
        entry.putInt("AY", 64);
        entry.putInt("AZ", az);
        entry.putInt("BX", bx);
        entry.putInt("BY", 64);
        entry.putInt("BZ", bz);
        entry.putLong("KnownDay", 1);
        entry.putInt("Relation", relation);
        entry.putInt("Trips", trips);
        return entry;
    }
}
