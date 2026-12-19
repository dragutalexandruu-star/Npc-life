package it.alex.npclife.brain;

/**
 * Categoria di un obiettivo candidato nel sistema decisionale centrale.
 *
 * <p>La categoria non decide da sola: serve a (a) riconoscere i rimedi
 * critici (mangiare da affamati, mettersi al sicuro sotto minaccia,
 * soccorrere un familiare), (b) applicare costi sensati per tipo
 * (un viaggio lungo non va punito come una deviazione inutile),
 * (c) rendere leggibili debug e dialoghi futuri. La scelta resta
 * sempre il punteggio di {@link DecisionEngine}.</p>
 *
 * <p>Logica pura: nessuna dipendenza da Minecraft. Il chiamante
 * (in futuro {@code NpcEntity}) traduce i suoi stati reali in
 * candidate di queste categorie: {@code tryEat} -&gt; {@link #EAT},
 * {@code tickCombat}/fuga -&gt; {@link #SAFETY}, lavoro per mestiere
 * e imprese -&gt; {@link #WORK}, carovana/migrazione -&gt;
 * {@link #TRAVEL}, condivisione cibo/cura figli/serata familiare
 * -&gt; {@link #FAMILY}, riposo notturno -&gt; {@link #REST}.</p>
 */
public enum GoalKind {
    /** Mangiare cibo gia' posseduto o immediatamente disponibile. */
    EAT,
    /** Cercare/comprare/chiedere cibo: rimedio alla fame, piu' lento. */
    SEEK_FOOD,
    /** Lavoro per mestiere, impresa, raccolta, costruzione, commercio. */
    WORK,
    /** Viaggio con destinazione: carovana, migrazione, trasferimento. */
    TRAVEL,
    /** Esplorazione senza destinazione obbligata (curiosita'). */
    EXPLORE,
    /** Partner, figli, genitori: cura, presenza, soccorso, provviste. */
    FAMILY,
    /** Fuga, riparo, luce, casa, difesa: riduzione del pericolo. */
    SAFETY,
    /** Dormire/riposare per recuperare energia. */
    REST,
    /** Compagnia non familiare: falo', chiacchiere, visite. */
    SOCIAL,
    /** Aiutare qualcuno fuori dalla famiglia (o chiedere aiuto). */
    HELP;

    /** Rimedi che possono interrompere quasi tutto se critici. */
    public boolean isSurvivalRemedy() {
        return this == EAT || this == SEEK_FOOD || this == SAFETY || this == REST;
    }

    /** Obiettivi di spostamento: la distanza e' parte dello scopo. */
    public boolean isJourney() {
        return this == TRAVEL || this == EXPLORE;
    }
}
