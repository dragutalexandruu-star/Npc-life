package it.alex.npclife.client;

import it.alex.npclife.NpcEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;

/**
 * Modello NPC vanilla-style: estende {@link HumanoidModel} (stesso layer
 * PLAYER, stesse UV/texture del renderer) e aggiunge solo pose procedurali
 * leggere sopra l'animazione vanilla gia' presente in super.setupAnim:
 * camminata braccia/gambe, testa verso il target (yaw/pitch sincronizzati
 * dal lookControl server), swing d'attacco e posa dell'oggetto in mano
 * (ArmPose.ITEM) restano quelli Mojang.
 *
 * Le azioni (lavoro/mining/attacco/mangiare/saluto/festa/riposo) arrivano
 * da un solo byte sincronizzato su NpcEntity; qui si calcola solo qualche
 * seno per NPC visibile e solo quando un'azione e' attiva (o in fade-out
 * di 5 tick): da fermi/in camminata il costo extra e' quasi zero, niente
 * mappe/stato per-entita' nel modello (condiviso da tutti gli NPC: la fase
 * si ricava dal tick di inizio azione registrato sull'entita' client).
 *
 * Le pose modificano le stesse ModelPart del modello padre, quindi
 * HumanoidArmorLayer (copyPropertiesTo) e ItemInHandLayer (translateToHand)
 * seguono braccio/armatura/oggetto senza codice aggiuntivo.
 */
public class NpcModel<T extends NpcEntity> extends HumanoidModel<T> {

    public NpcModel(ModelPart root) {
        super(root);
    }

    @Override
    public void setupAnim(T entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);

        // Il modello e' condiviso tra tutti gli NPC: normalizza le rotazioni
        // che sotto modifichiamo in relativo e che super non riassegna sempre
        // (head.zRot; body.xRot fuori da crouch/nuoto/volo), cosi' nessuna
        // posa si accumula da un frame/entita' all'altro.
        this.head.zRot = 0.0f;
        if (!entity.isCrouching() && !entity.isVisuallySwimming()
                && entity.getFallFlyingTicks() <= 4) {
            this.body.xRot = 0.0f;
        }

        // Camminata: leggero busto in avanti in proporzione alla velocita'
        // (limbSwingAmount e' gia' interpolato da vanilla: niente scatti).
        // Da fermo: respiro appena visibile, come un player in idle.
        if (!entity.isCrouching() && !entity.isVisuallySwimming()) {
            if (limbSwingAmount > 0.05f) {
                this.body.xRot += limbSwingAmount * 0.07f;
            } else if (entity.getAnimAction() == NpcEntity.ANIM_NONE) {
                float breath = Mth.sin(ageInTicks * 0.06f + entity.getId() * 1.7f);
                this.rightArm.zRot += breath * 0.035f;
                this.leftArm.zRot -= breath * 0.035f;
                this.head.xRot += breath * 0.015f;
            }
        }

        int action = entity.getAnimAction();
        if (action != NpcEntity.ANIM_NONE) {
            float elapsed = Math.max(0.0f, ageInTicks - entity.getAnimActionStartTick());
            applyActionPose(action, elapsed, blendIn(elapsed));
            return;
        }
        // Fade-out breve dell'ultima azione: niente braccio che scatta a riposo.
        int previous = entity.getPrevAnimAction();
        if (previous != NpcEntity.ANIM_NONE) {
            float sinceEnd = ageInTicks - entity.getPrevAnimActionEndTick();
            if (sinceEnd >= 0.0f && sinceEnd < 5.0f) {
                float elapsed = Math.max(0.0f,
                        entity.getPrevAnimActionEndTick() - entity.getPrevAnimActionStartTick());
                applyActionPose(previous, elapsed, 1.0f - sinceEnd / 5.0f);
            }
        }
    }

    /** Entrata morbida in posa nei primi 4 tick (smoothstep). */
    private static float blendIn(float elapsed) {
        float t = Mth.clamp(elapsed / 4.0f, 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    /**
     * Posa dell'azione con peso w (0 = posa vanilla, 1 = posa piena).
     * elapsed in tick dall'inizio azione: fase continua, sincronizzata
     * tra i client che vedono lo stesso byte sincronizzato.
     */
    private void applyActionPose(int action, float elapsed, float w) {
        if (w <= 0.0f) return;
        switch (action) {
            case NpcEntity.ANIM_WORK -> chop(elapsed, 12.0f, 1.35f, w);
            case NpcEntity.ANIM_MINE -> chop(elapsed, 9.0f, 1.6f, w);
            case NpcEntity.ANIM_ATTACK -> chop(elapsed, 7.0f, 1.7f, w);
            case NpcEntity.ANIM_EAT -> {
                // Mano alla bocca con piccoli morsi; testa leggermente china.
                float bite = Mth.sin(elapsed * 0.85f) * 0.16f;
                this.rightArm.xRot = Mth.lerp(w, this.rightArm.xRot, -2.05f + bite);
                this.rightArm.yRot = Mth.lerp(w, this.rightArm.yRot, -0.25f);
                this.rightArm.zRot = Mth.lerp(w, this.rightArm.zRot, -0.15f);
                this.head.xRot += 0.18f * w + bite * 0.35f * w;
            }
            case NpcEntity.ANIM_WAVE -> {
                // Braccio destro alzato di lato che oscilla; testa verso il player
                // la gestisce gia' il lookControl server (netHeadYaw/headPitch).
                float wave = Mth.sin(elapsed * 0.55f) * 0.45f;
                this.rightArm.zRot = Mth.lerp(w, this.rightArm.zRot, 2.65f + wave);
                this.rightArm.xRot = Mth.lerp(w, this.rightArm.xRot, -0.1f);
                this.head.zRot += Mth.sin(elapsed * 0.55f) * 0.06f * w;
            }
            case NpcEntity.ANIM_CELEBRATE -> {
                // Entrambe le braccia in alto, rimbalzo allegro (festa/gioco bimbi).
                float bounce = Mth.abs(Mth.sin(elapsed * 0.35f));
                this.rightArm.zRot = Mth.lerp(w, this.rightArm.zRot, 2.8f - bounce * 0.35f);
                this.leftArm.zRot = Mth.lerp(w, this.leftArm.zRot, -2.8f + bounce * 0.35f);
                this.rightArm.xRot = Mth.lerp(w, this.rightArm.xRot, -0.2f);
                this.leftArm.xRot = Mth.lerp(w, this.leftArm.xRot, -0.2f);
                this.body.xRot -= bounce * 0.08f * w;
                this.head.xRot -= bounce * 0.1f * w;
            }
            case NpcEntity.ANIM_REST -> {
                // Notte a casa: testa china, braccia rilassate (niente Pose.SLEEPING:
                // cambierebbe hitbox/orientamento letto, fuori ambito).
                float breath = Mth.sin(elapsed * 0.05f) * 0.02f;
                this.head.xRot += (0.42f + breath) * w;
                this.rightArm.xRot = Mth.lerp(w, this.rightArm.xRot, 0.08f);
                this.leftArm.xRot = Mth.lerp(w, this.leftArm.xRot, 0.08f);
                this.body.xRot += 0.06f * w;
            }
            default -> {
                // Azione sconosciuta (versione futura): posa vanilla, niente crash.
            }
        }
    }

    /**
     * Colpo ripetuto braccio destro: si alza indietro e cala in avanti,
     * con leggero accompagnamento del busto. Sostituisce lo swing vanilla
     * (che arriverebbe solo ogni think server) con un ciclo continuo
     * finche' l'azione e' attiva: mining/lavoro/attacco leggibili.
     */
    private void chop(float elapsed, float periodTicks, float amplitude, float w) {
        float phase = elapsed * (Mth.TWO_PI / periodTicks);
        float swing = 0.5f - 0.5f * Mth.cos(phase); // 0 alzato -> 1 calato, morbido
        float targetX = -0.55f - amplitude + swing * amplitude;
        this.rightArm.xRot = Mth.lerp(w, this.rightArm.xRot, targetX);
        this.rightArm.yRot = Mth.lerp(w, this.rightArm.yRot, -0.12f);
        this.rightArm.zRot = Mth.lerp(w, this.rightArm.zRot, 0.08f);
        this.body.xRot += swing * 0.1f * w;
    }
}
