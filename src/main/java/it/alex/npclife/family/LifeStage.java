package it.alex.npclife.family;

/**
 * Fasi della vita di un NPC, derivate dall'eta' in giorni di gioco vissuti
 * (solo a chunk caricati: niente catch-up, coerente con design_vita_vera.md).
 * Vedi design_famiglia.md §2.
 *
 * Integrazione v2 (vedi integrazione_famiglia.patch.md): l'entita' applica
 * {@link #scale} all'attributo Mojang {@code Attributes.SCALE} (1.21.1) e
 * {@link #speedFactor} alla base di {@code Attributes.MOVEMENT_SPEED} solo al
 * cambio di fase, mai a ogni tick.
 */
public enum LifeStage {
    //          scala  velocita'  lavoro  combatte  coppia  figli   salute max
    BABY  (0.45f, 0.55f, false, false, false, false, 10.0),
    CHILD (0.60f, 0.85f, false, false, false, false, 14.0),
    TEEN  (0.80f, 0.95f, true,  false, false, false, 18.0),
    ADULT (1.00f, 1.00f, true,  true,  true,  true,  20.0),
    ELDER (1.00f, 0.75f, true,  true,  true,  false, 20.0);

    /** Scala visiva (attributo SCALE in 1.21.1). */
    public final float scale;
    /** Moltiplicatore velocita' di movimento rispetto all'adulto. */
    public final float speedFactor;
    /** Puo' svolgere compiti di lavoro (teen: solo leggeri/apprendistato). */
    public final boolean canWork;
    /** Puo' combattere i mob (bambini e teen fuggono verso i genitori/casa). */
    public final boolean canFight;
    /**
     * Puo' formare una coppia. Adulti e anziani: un vedovo anziano puo'
     * rifarsi una vita (design §8), ma vedi {@link #canHaveChildren}.
     */
    public final boolean canPartner;
    /**
     * Puo' avere figli: solo adulti. Separato da {@link #canPartner} apposta:
     * nello staging l'anziano ereditava anche le nascite a 60+ giorni.
     */
    public final boolean canHaveChildren;
    /** Salute massima di fase (attributo MAX_HEALTH, applicata al cambio fase). */
    public final double maxHealth;

    LifeStage(float scale, float speedFactor, boolean canWork, boolean canFight,
              boolean canPartner, boolean canHaveChildren, double maxHealth) {
        this.scale = scale;
        this.speedFactor = speedFactor;
        this.canWork = canWork;
        this.canFight = canFight;
        this.canPartner = canPartner;
        this.canHaveChildren = canHaveChildren;
        this.maxHealth = maxHealth;
    }

    /** Fase dall'eta' in giorni. Soglie da FamilyConfig (tarabili). */
    public static LifeStage fromAgeDays(double ageDays) {
        if (!Double.isFinite(ageDays)) return ADULT;
        if (ageDays < FamilyConfig.babyDays) return BABY;
        if (ageDays < FamilyConfig.childDays) return CHILD;
        if (ageDays < FamilyConfig.teenDays) return TEEN;
        if (ageDays < FamilyConfig.elderDays) return ADULT;
        return ELDER;
    }

    /** Bebe' o bambino: segue i genitori, gioca, non lavora ne' combatte. */
    public boolean isChild() {
        return this == BABY || this == CHILD;
    }

    /** Minore in senso lato (bebe'/bambino/adolescente): niente coppia/kit/migrazione da solo. */
    public boolean isMinor() {
        return this == BABY || this == CHILD || this == TEEN;
    }

    /** Etichetta italiana per dialoghi ("bambino", "adolescente", ...). */
    public String labelIt() {
        return switch (this) {
            case BABY -> "bebè";
            case CHILD -> "bambino";
            case TEEN -> "adolescente";
            case ADULT -> "adulto";
            case ELDER -> "anziano";
        };
    }
}
