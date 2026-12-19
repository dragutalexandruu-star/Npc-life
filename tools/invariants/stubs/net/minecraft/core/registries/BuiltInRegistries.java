package net.minecraft.core.registries;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * STUB headless: registro item costruito dai campi di Items (stub).
 * get() di id sconosciuto = null (in vanilla il registro ritorna AIR per
 * get() e null per getOptional: PriceCatalog.itemById tratta entrambi come
 * "sconosciuto", quindi l'invariante testata non cambia).
 */
public final class BuiltInRegistries {
    private BuiltInRegistries() {}

    public static final class ItemRegistry {
        private Map<String, Item> byId;

        private Map<String, Item> map() {
            if (byId == null) {
                byId = new HashMap<>();
                for (Field f : Items.class.getFields()) {
                    try {
                        if (f.get(null) instanceof Item item) byId.put(item.stubId(), item);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            return byId;
        }

        public ResourceLocation getKey(Item item) {
            return item == null ? null : ResourceLocation.tryParse(item.stubId());
        }

        public Item get(ResourceLocation id) {
            return id == null ? null : map().get(id.toString());
        }
    }

    public static final ItemRegistry ITEM = new ItemRegistry();
}
