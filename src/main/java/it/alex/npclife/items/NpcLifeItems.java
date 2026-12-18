package it.alex.npclife.items;

import it.alex.npclife.CampRegistry;
import it.alex.npclife.NpcEntity;
import it.alex.npclife.NpcLifeMod;
import it.alex.npclife.culture.CultureService;
import it.alex.npclife.economy.BusinessData;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemNameBlockItem;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * Item speciali NPC Life (Alex, 18/12/2026): un item con texture propria
 * per ogni funzione nuova che ne ha davvero bisogno, stile vanilla.
 * Solo item collegati a sistemi esistenti (v2): cura, cronaca, gioco
 * infantile, cultura, riparazioni, impresa. Monete lumi, lettere, chiavi
 * e distintivi restano rimandati ai sistemi v3 (valuta, posta, magazzini
 * chiusi, guardie) per non creare oggetti decorativi senza uso.
 *
 * Uso: click destro su un NPC con l'item in mano (UseEntityCallback,
 * prima dell'interazione normale: commercio e dialoghi restano intatti
 * per tutti gli altri oggetti). Il rimedio erboristico si puo' anche
 * usare su se stessi con click destro in aria.
 */
public final class NpcLifeItems {
    private NpcLifeItems() {}

    /** Rimedio erboristico: guarisce un NPC (o il player) e toglie veleno/debolezza/lentezza. */
    public static final Item HERBAL_REMEDY = register("herbal_remedy", new HerbalRemedyItem(
            new Item.Properties().stacksTo(16)));

    /** Libro della cronaca: click su NPC = storia del suo campo, senza consumare. */
    public static final Item CHRONICLE_BOOK = register("chronicle_book", new Item(
            new Item.Properties().stacksTo(1)));

    /** Trottola di legno: giocattolo da regalare ai bambini (interesse meccanica). */
    public static final Item TOY_TOP = register("toy_top", new Item(
            new Item.Properties().stacksTo(16)));

    /** Vessillo del campo: click su NPC = identita' culturale del suo posto. */
    public static final Item CULTURE_BANNER = register("culture_banner", new Item(
            new Item.Properties().stacksTo(1)));

    /** Cassetta degli attrezzi: ripara strumento/armatura equipaggiati dell'NPC, si consuma a usi. */
    public static final Item GENIUS_TOOLKIT = register("genius_toolkit", new Item(
            new Item.Properties().stacksTo(1).durability(12)));

    /** Zaino da viaggio: lo portano sulle spalle i gruppi che commerciano
     *  tra biomi (rendering schiena lato client, carico vero in inventario). */
    public static final Item BACKPACK = register("backpack", new Item(
            new Item.Properties().stacksTo(1)));

    /** Contratto commerciale: click sul titolare = stato vero della sua impresa. */
    public static final Item TRADE_CONTRACT = register("trade_contract", new Item(
            new Item.Properties().stacksTo(1)));

    /** Pianta di erba medicinale: natura (worldgen) + coltivazione dai semi. */
    public static final Block MEDICINAL_HERB_BLOCK = Registry.register(BuiltInRegistries.BLOCK,
            ResourceLocation.fromNamespaceAndPath(NpcLifeMod.MOD_ID, "medicinal_herb"),
            new MedicinalHerbBlock(BlockBehaviour.Properties.of()
                    .noCollission().instabreak().sound(SoundType.GRASS)));

    /** Foglie medicinali raccolte: ingrediente del rimedio erboristico. */
    public static final Item MEDICINAL_HERB = register("medicinal_herb_leaves", new Item(
            new Item.Properties().stacksTo(64)));

    /** Semi di erba medicinale: si piantano su terra, erba o terreno arato. */
    public static final Item MEDICINAL_SEEDS = register("medicinal_seeds",
            new ItemNameBlockItem(MEDICINAL_HERB_BLOCK, new Item.Properties()));

    private static Item register(String name, Item item) {
        return Registry.register(BuiltInRegistries.ITEM,
                ResourceLocation.fromNamespaceAndPath(NpcLifeMod.MOD_ID, name), item);
    }

    public static void registerAll() {
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> {
                    entries.accept(HERBAL_REMEDY);
                    entries.accept(CHRONICLE_BOOK);
                    entries.accept(TOY_TOP);
                    entries.accept(CULTURE_BANNER);
                    entries.accept(GENIUS_TOOLKIT);
                    entries.accept(TRADE_CONTRACT);
                    entries.accept(BACKPACK);
                    entries.accept(MEDICINAL_HERB);
                    entries.accept(MEDICINAL_SEEDS);
                });
        // Generazione naturale erba medicinale: solo chunk nuovi, prati e
        // foreste temperate, rara (rarity_filter nel placed feature).
        // Mondi esistenti: nessun chunk gia' generato viene toccato.
        BiomeModifications.addFeature(
                BiomeSelectors.includeByKey(Biomes.PLAINS, Biomes.SUNFLOWER_PLAINS,
                        Biomes.FOREST, Biomes.BIRCH_FOREST, Biomes.FLOWER_FOREST,
                        Biomes.MEADOW),
                GenerationStep.Decoration.VEGETAL_DECORATION,
                ResourceKey.create(Registries.PLACED_FEATURE,
                        ResourceLocation.fromNamespaceAndPath(NpcLifeMod.MOD_ID, "medicinal_herb_patch")));
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (hand != InteractionHand.MAIN_HAND || !(entity instanceof NpcEntity npc)) {
                return InteractionResult.PASS;
            }
            ItemStack held = player.getItemInHand(hand);
            if (!isSpecialItem(held)) return InteractionResult.PASS;
            // La trottola passa dall'interazione normale coi minori
            // (regalo-giocattolo gia' implementato in NpcEntity).
            if (held.is(TOY_TOP)) return InteractionResult.PASS;
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            return useOnNpc(player, (ServerLevel) level, held, npc)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
        });
    }

    private static boolean isSpecialItem(ItemStack stack) {
        return stack.is(HERBAL_REMEDY) || stack.is(CHRONICLE_BOOK) || stack.is(TOY_TOP)
                || stack.is(CULTURE_BANNER) || stack.is(GENIUS_TOOLKIT) || stack.is(TRADE_CONTRACT);
    }

    private static boolean useOnNpc(Player player, ServerLevel level, ItemStack held, NpcEntity npc) {
        String name = npc.getDisplayName().getString();
        if (held.is(HERBAL_REMEDY)) {
            boolean hurt = npc.getHealth() < npc.getMaxHealth();
            boolean ill = npc.hasEffect(MobEffects.POISON) || npc.hasEffect(MobEffects.WEAKNESS)
                    || npc.hasEffect(MobEffects.MOVEMENT_SLOWDOWN);
            if (!hurt && !ill) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> Sto bene, grazie: tienilo per chi ne ha bisogno."));
                npc.playSound(SoundEvents.VILLAGER_NO, 1.0f, 1.0f);
                return true; // non consumato: niente sprechi
            }
            npc.heal(6.0f);
            npc.removeEffect(MobEffects.POISON);
            npc.removeEffect(MobEffects.WEAKNESS);
            npc.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
            npc.affinityData().add(player.getUUID(), 4.0f);
            level.sendParticles(ParticleTypes.HEART,
                    npc.getX(), npc.getY() + 1.6, npc.getZ(), 6, 0.3, 0.3, 0.3, 0.0);
            npc.playSound(SoundEvents.VILLAGER_YES, 1.0f, 1.0f);
            player.sendSystemMessage(Component.literal(
                    "<" + name + "> Grazie, mi sento gia' meglio."));
            if (!player.getAbilities().instabuild) held.shrink(1);
            return true;
        }
        if (held.is(CHRONICLE_BOOK)) {
            String chronicle = CultureService.chronicleText(level, npc);
            player.sendSystemMessage(Component.literal("<" + name + "> " + (chronicle.isEmpty()
                    ? "La nostra storia e' appena cominciata: torna tra qualche giorno."
                    : chronicle)));
            npc.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
            return true;
        }
        if (held.is(CULTURE_BANNER)) {
            String line = CultureService.dialogueLine(level, npc).trim();
            player.sendSystemMessage(Component.literal("<" + name + "> " + (line.isEmpty()
                    ? "Non abbiamo ancora un vessillo: il nostro campo e' giovane."
                    : line)));
            npc.playSound(SoundEvents.VILLAGER_AMBIENT, 1.0f, 1.0f);
            return true;
        }
        if (held.is(GENIUS_TOOLKIT)) {
            int repaired = 0;
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                ItemStack gear = npc.getItemBySlot(slot);
                if (!gear.isEmpty() && gear.isDamageableItem() && gear.getDamageValue() > 0) {
                    gear.setDamageValue(0);
                    repaired++;
                }
            }
            if (repaired == 0) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> I miei attrezzi sono a posto, grazie."));
                npc.playSound(SoundEvents.VILLAGER_NO, 1.0f, 1.0f);
                return true; // nessun uso consumato
            }
            npc.affinityData().add(player.getUUID(), 2.0f);
            npc.playSound(SoundEvents.ANVIL_USE, 0.6f, 1.2f);
            player.sendSystemMessage(Component.literal(
                    "<" + name + "> Perfetto, " + repaired
                            + (repaired == 1 ? " attrezzo rimesso a nuovo." : " attrezzi rimessi a nuovi.")));
            if (!player.getAbilities().instabuild) {
                held.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
            }
            return true;
        }
        if (held.is(TRADE_CONTRACT)) {
            BusinessData business = CampRegistry.get(level).businessByOwner(npc.getUUID());
            if (business == null || !business.isOpen()) {
                player.sendSystemMessage(Component.literal(
                        "<" + name + "> Non ho un'impresa mia, per ora lavoro per il campo."));
                npc.playSound(SoundEvents.VILLAGER_NO, 1.0f, 1.0f);
                return true;
            }
            String stage = switch (business.stage) {
                case STALL -> "bancarella";
                case SHOP -> "negozio";
                case CHAIN -> "catena di negozi";
                case CLOSED -> "chiusa";
            };
            player.sendSystemMessage(Component.literal(
                    "<" + name + "> " + business.brandName + " (" + stage + "): cassa "
                            + business.capitalEmeralds + " smeraldi, "
                            + business.employees.size()
                            + (business.employees.size() == 1 ? " dipendente" : " dipendenti")
                            + ", reputazione " + business.reputation
                            + ", vendite totali " + business.salesTotal + "."));
            npc.playSound(SoundEvents.VILLAGER_TRADE, 1.0f, 1.0f);
            return true;
        }
        return false;
    }

    /** Rimedio erboristico usato su se stessi: cura leggera, niente duplicati di pozione. */
    private static final class HerbalRemedyItem extends Item {
        HerbalRemedyItem(Properties properties) { super(properties); }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            boolean hurt = player.getHealth() < player.getMaxHealth();
            boolean ill = player.hasEffect(MobEffects.POISON) || player.hasEffect(MobEffects.WEAKNESS)
                    || player.hasEffect(MobEffects.MOVEMENT_SLOWDOWN);
            if (!hurt && !ill) return InteractionResultHolder.pass(stack);
            if (!level.isClientSide()) {
                player.heal(4.0f);
                player.removeEffect(MobEffects.POISON);
                player.removeEffect(MobEffects.WEAKNESS);
                player.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
                player.playSound(SoundEvents.GENERIC_DRINK, 0.8f, 1.1f);
                if (!player.getAbilities().instabuild) stack.shrink(1);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
    }
}
