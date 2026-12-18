package it.alex.npclife.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import it.alex.npclife.NpcEntity;
import it.alex.npclife.items.NpcLifeItems;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;

/**
 * Zaino sulle spalle per i gruppi che commerciano tra biomi: quando
 * l'NPC viaggia (flag sincronizzato hasBackpack) lo zaino da viaggio
 * si vede sulla schiena, ancorato alla ModelPart del busto cosi'
 * segue camminata, pose e scala (bambini inclusi). Il carico vero
 * resta nell'inventario dell'NPC: qui e' solo il segno visivo.
 */
public class BackpackLayer extends RenderLayer<NpcEntity, NpcModel<NpcEntity>> {
    private final ItemRenderer itemRenderer;
    private final ItemStack backpack = new ItemStack(NpcLifeItems.BACKPACK);
    // Rotazioni precalcolate: niente allocazioni per frame per portatore.
    private static final Quaternionf ROT_Y_180 = Axis.YP.rotationDegrees(180.0f);
    private static final Quaternionf ROT_X_8 = Axis.XP.rotationDegrees(8.0f);

    public BackpackLayer(RenderLayerParent<NpcEntity, NpcModel<NpcEntity>> parent,
                         ItemRenderer itemRenderer) {
        super(parent);
        this.itemRenderer = itemRenderer;
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                       NpcEntity entity, float limbSwing, float limbSwingAmount,
                       float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        if (!entity.hasBackpack()) return;
        poseStack.pushPose();
        // Ancora al busto: segue rotazioni/pose del modello vanilla.
        this.getParentModel().body.translateAndRotate(poseStack);
        // Dietro la schiena (z positivo = retro nel modello umanoide),
        // a meta' busto, leggermente inclinato come uno zaino vero.
        poseStack.translate(0.0, 0.28, 0.24);
        poseStack.mulPose(ROT_Y_180);
        poseStack.mulPose(ROT_X_8);
        poseStack.scale(1.15f, 1.15f, 1.15f);
        this.itemRenderer.renderStatic(entity, backpack, ItemDisplayContext.FIXED,
                false, poseStack, buffer, entity.level(), packedLight,
                OverlayTexture.NO_OVERLAY, entity.getId());
        poseStack.popPose();
    }
}
