package it.alex.npclife.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import it.alex.npclife.NpcEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Texture skin dinamiche per NPC: generate una volta (procedurali, vedi
 * {@link NpcSkinGenerator}), registrate nel TextureManager e riusate da una
 * cache LRU limitata. Seme stabile = UUID dell'entita' (sincronizzato dal
 * server, persistente nel mondo): stesso NPC, stessa skin, su ogni client.
 *
 * <p>Cosa il client sa davvero (dati sincronizzati vanilla): UUID, nome
 * custom, scala (attributo SCALE sincronizzato: bebe'/bimbo/teen/adulto),
 * equipaggiamento. Mestiere, eta' esatta, sesso e cultura NON sono
 * sincronizzati da NpcEntity, quindi qui si ricavano proxy onesti:
 * sesso dal nome proprio (liste nomi di NpcEntity/FamilyData), fascia
 * d'eta' dalla scala, mestiere dall'attrezzo in mano (kit iniziale:
 * ascia=costruttore, zappa=raccoglitore, spada=mercante,
 * piccone=esploratore; cambia se cambia attrezzo, la persona resta la
 * stessa). Anziano e adulto hanno la stessa scala 1.0: indistinguibili
 * lato client. Per varianti esatte serve un SynchedEntityData su
 * NpcEntity (fuori ambito renderer).</p>
 *
 * <p>Sicurezza avvio: nessuna generazione all'init; la prima avviene al
 * primo render di un NPC, dentro try/catch: a qualsiasi errore si usa la
 * texture statica di fallback nel repo e non si riprova per quella chiave
 * (niente spam/costi a ogni frame). Cache max {@value #MAX_CACHED}
 * texture 64x64 (~16KB GPU l'una): l'espulsione LRU rilascia la texture
 * dal TextureManager; se l'NPC torna visibile viene rigenerata identica
 * dal seme.</p>
 */
final class NpcSkinTextures {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_CACHED = 512; // anti-thrash oltre 128 NPC visibili (~8MB GPU)

    // Fallback vanilla sempre presente: nessuno asset binario da distribuire,
    // nessun missing-texture se la generazione procedurale fallisse.
    private static final ResourceLocation FALLBACK =
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");

    /** Nomi femminili delle liste in NpcEntity.NAMES / FamilyData.CHILD_NAMES. */
    private static final Set<String> FEMALE_NAMES = Set.of(
            "Giulia", "Sofia", "Chiara", "Elena", "Francesca",
            "Valentina", "Martina", "Laura", "Anna", "Maria");
    private static final Set<String> MALE_NAMES = Set.of(
            "Marco", "Luca", "Alessandro", "Matteo", "Davide",
            "Simone", "Andrea", "Fabio", "Paolo", "Stefano");

    /** LRU: ordine di accesso, espulsione della meno recente oltre il tetto. */
    private static final Map<String, ResourceLocation> CACHE =
            new LinkedHashMap<>(64, 0.75f, true);
    private static final Set<String> FAILED = new HashSet<>();

    private NpcSkinTextures() {
    }

    /**
     * Texture per questo NPC (mai null). Chiamata dal render thread a ogni
     * frame per NPC visibile: a cache calda e' una get su mappa.
     */
    static synchronized ResourceLocation textureFor(NpcEntity entity) {
        String key = null;
        try {
            UUID uuid = entity.getUUID();
            long seed = uuid.getMostSignificantBits()
                    ^ (uuid.getLeastSignificantBits() * 0x9E3779B97F4A7C15L);
            boolean female = isFemale(entity, seed);
            int age = ageBand(entity);
            // Da bambino il mestiere non entra nella skin: chiave stabile
            // anche se cambia giocattolo in mano.
            int job = age == NpcSkinGenerator.AGE_CHILD
                    ? NpcSkinGenerator.JOB_GENERIC : jobProxy(entity);
            key = uuid + "|" + (female ? 'f' : 'm') + age + job;

            ResourceLocation cached = CACHE.get(key);
            if (cached != null) return cached;
            if (FAILED.contains(key)) return FALLBACK;

            int[] argb = NpcSkinGenerator.generate(seed, female, age, job);
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("npclife",
                    "dynamic/npc_skin/" + uuid + "_" + (female ? 'f' : 'm') + age + job);
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, 64, 64, false);
            for (int y = 0; y < 64; y++) {
                for (int x = 0; x < 64; x++) {
                    int p = argb[y * 64 + x];
                    // NativeImage vuole ABGR, il generatore produce ARGB.
                    int abgr = (p & 0xFF000000)
                            | ((p & 0x000000FF) << 16)
                            | (p & 0x0000FF00)
                            | ((p >> 16) & 0x000000FF);
                    image.setPixelRGBA(x, y, abgr);
                }
            }
            DynamicTexture texture = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            texture.upload();

            CACHE.put(key, id);
            evictOverflow();
            return id;
        } catch (Throwable t) {
            // Mai rompere il render/avvio per una skin: fallback statico.
            // La chiave fallita non viene ritentata (niente log/costi a
            // ogni frame); se l'errore e' sistematico il fallback copre
            // tutti gli NPC.
            if (key != null) FAILED.add(key);
            LOGGER.warn("NPC Life: generazione skin fallita, uso fallback", t);
            return FALLBACK;
        }
    }

    private static void evictOverflow() {
        while (CACHE.size() > MAX_CACHED) {
            Iterator<Map.Entry<String, ResourceLocation>> it = CACHE.entrySet().iterator();
            Map.Entry<String, ResourceLocation> eldest = it.next();
            it.remove();
            try {
                Minecraft.getInstance().getTextureManager().release(eldest.getValue());
            } catch (Throwable ignored) {
                // Texture gia' rilasciata (es. reload risorse): la rigenerazione
                // dal seme la ricrea identica se l'NPC torna visibile.
            }
        }
        if (FAILED.size() > 512) FAILED.clear();
    }

    private static boolean isFemale(NpcEntity entity, long seed) {
        if (entity.getCustomName() != null) {
            String full = entity.getCustomName().getString();
            int space = full.indexOf(' ');
            String first = space < 0 ? full : full.substring(0, space);
            if (FEMALE_NAMES.contains(first)) return true;
            if (MALE_NAMES.contains(first)) return false;
        }
        // Nome sconosciuto/rinominato: presentazione stabile dal seme.
        return (seed & 1L) != 0L;
    }

    private static int ageBand(NpcEntity entity) {
        float scale = entity.getScale(); // LifeStage: 0.45/0.60 bimbi, 0.80 teen, 1.0 adulto
        if (scale < 0.70f) return NpcSkinGenerator.AGE_CHILD;
        if (scale < 0.92f) return NpcSkinGenerator.AGE_TEEN;
        return NpcSkinGenerator.AGE_ADULT;
    }

    /** Mestiere approssimato dall'attrezzo in mano (equipaggiamento sincronizzato). */
    private static int jobProxy(NpcEntity entity) {
        ItemStack hand = entity.getMainHandItem();
        if (hand.isEmpty()) return NpcSkinGenerator.JOB_GENERIC;
        if (isAny(hand, Items.WOODEN_AXE, Items.STONE_AXE, Items.IRON_AXE,
                Items.GOLDEN_AXE, Items.DIAMOND_AXE, Items.NETHERITE_AXE,
                Items.OAK_PLANKS)) {
            return NpcSkinGenerator.JOB_BUILDER;
        }
        if (isAny(hand, Items.WOODEN_HOE, Items.STONE_HOE, Items.IRON_HOE,
                Items.GOLDEN_HOE, Items.DIAMOND_HOE, Items.NETHERITE_HOE)) {
            return NpcSkinGenerator.JOB_GATHERER;
        }
        if (isAny(hand, Items.WOODEN_SWORD, Items.STONE_SWORD, Items.IRON_SWORD,
                Items.GOLDEN_SWORD, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD)) {
            return NpcSkinGenerator.JOB_MERCHANT;
        }
        if (isAny(hand, Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE,
                Items.GOLDEN_PICKAXE, Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE,
                Items.WOODEN_SHOVEL, Items.STONE_SHOVEL, Items.IRON_SHOVEL,
                Items.GOLDEN_SHOVEL, Items.DIAMOND_SHOVEL, Items.NETHERITE_SHOVEL,
                Items.COMPASS, Items.BOW)) {
            return NpcSkinGenerator.JOB_EXPLORER;
        }
        return NpcSkinGenerator.JOB_GENERIC;
    }

    private static boolean isAny(ItemStack stack, Item... items) {
        Item held = stack.getItem();
        for (Item item : items) {
            if (held == item) return true; // identita': stessi item, niente tag lookup
        }
        return false;
    }
}
