package it.alex.npclife.client;

import it.alex.npclife.NpcEntity;
import it.alex.npclife.NpcLifeMod;
import it.alex.npclife.items.NpcLifeItems;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.minecraft.client.renderer.RenderType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;

public class NpcLifeClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(NpcLifeMod.NPC, NpcRenderer::new);
        // Erba medicinale: modello cross con alpha, serve cutout o sfondo nero.
        BlockRenderLayerMap.INSTANCE.putBlock(NpcLifeItems.MEDICINAL_HERB_BLOCK, RenderType.cutout());
    }

    static class NpcRenderer extends MobRenderer<NpcEntity, NpcModel<NpcEntity>> {

        NpcRenderer(EntityRendererProvider.Context context) {
            // NpcModel: HumanoidModel vanilla + pose azioni (vedi NpcModel.java).
            super(context, new NpcModel<>(context.bakeLayer(ModelLayers.PLAYER)), 0.5f);
            // Equipaggiamento visibile come un player: armatura + oggetto in mano.
            this.addLayer(new HumanoidArmorLayer<>(this,
                    new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                    new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                    context.getModelManager()));
            this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
            // Zaino sulle spalle dei gruppi commercio tra biomi.
            this.addLayer(new BackpackLayer(this, context.getItemRenderer()));
        }

        @Override
        public ResourceLocation getTextureLocation(NpcEntity entity) {
            // Skin procedurale unica per NPC (seme UUID), layout player
            // 64x64 coerente col modello: niente piu' texture villager
            // (UV incompatibili col modello player). Cache LRU + fallback
            // statico in NpcSkinTextures/NpcSkinGenerator.
            return NpcSkinTextures.textureFor(entity);
        }
    }
}
