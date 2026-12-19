package it.alex.npclife.brain;

/**
 * Decisioni pure di navigazione in acqua e anti-trappola barca.
 *
 * <p>Nessuna dipendenza Minecraft: {@code NpcEntity} raccoglie i fatti
 * dal mondo (larghezza dell'acqua verso la meta, riva piu' vicina,
 * aria, progresso, memoria) e qui si decide. Cosi' la logica che
 * evita l'oscillazione avanti-indietro e' verificabile headless
 * (tools/water) senza avviare il gioco.</p>
 *
 * <p>Principi:</p>
 * <ul>
 *   <li><b>Impegno (commitment).</b> Una volta scelto di attraversare
 *       verso la meta, non si torna indietro per un ripensamento:
 *       si abbandona solo per fallimento misurato (niente progresso,
 *       timeout proporzionato alla larghezza, aria/salute critiche).
 *       E' l'opposto del vecchio richiamo a casa ogni secondo, che
 *       combatteva con la meta di viaggio/esplorazione.</li>
 *   <li><b>Un fiume si nuota, un oceano no.</b> Larghezza massima
 *       personale: mestiere, eta', salute, fame, abilita' nuoto e
 *       preferenza appresa (reward/punishment in ExperienceMemory)
 *       la allargano o la stringono. Oltre, si esce alla riva vicina
 *       e si cerca una rotta di terra (waypoint lungo la costa),
 *       continuando viaggio/esplorazione invece di arrendersi.</li>
 *   <li><b>Aria prima di tutto.</b> Testa sott'acqua o aria bassa =
 *       risalita immediata, niente annegamento stupido.</li>
 *   <li><b>Barche altrui = trappola.</b> Senza intenzione dichiarata
 *       di navigare, un NPC passeggero scende appena puo' farlo in
 *       sicurezza; se la barca e' ferma scende comunque dopo pochi
 *       secondi, se qualcuno la guida aspetta che rallenti/arrivi ma
 *       con un timeout duro: mai passeggero per sempre.</li>
 * </ul>
 *
 * <p>Niente catch-up: tutti i tempi sono tick vissuti a chunk
 * caricati, passati dal chiamante.</p>
 */
public final class WaterNavigation {

    private WaterNavigation() {}

    /** Cosa fare in acqua adesso. */
    public enum SwimAction {
        /** Nuota in superficie verso la meta/uscita oltre l'acqua. */
        SWIM_TO_GOAL,
        /** Attraversamento non sensato/fallito: nuota alla riva vicina. */
        SWIM_TO_SHORE,
        /** Risali subito per aria (priorita' assoluta). */
        SURFACE_FOR_AIR,
        /** Fuori dall'acqua: rotta di terra alternativa verso la meta. */
        LAND_DETOUR,
        /** Nessuna azione acqua: navigazione normale. */
        NONE
    }

    /** Modo di attraversamento scelto prima/durante l'ingresso in acqua. */
    public enum CrossingMode {
        /** Nuota: acqua entro il limite personale. */
        SWIM,
        /** Barca vera: craft/posa/salita/guida/sbarco/recupero. */
        BOAT,
        /** Rotta di terra lungo la costa. */
        DETOUR
    }

    /**
     * Scelta del modo: fiume/lago entro il limite si nuota; acqua larga
     * o ignota con materiali (barca in inventario o 5 assi) e adulto si
     * attraversa in barca (lago largo, campo oltre l'acqua, commercio);
     * in fuga niente craft (si nuota, o barca gia' pronta se il chiamante
     * la trova); minori mai da soli in barca; dopo un fallimento in barca
     * cooldown e rotta di terra invece di loop craft-affonda-craft.
     */
    public static CrossingMode decideCrossingMode(boolean widthKnown, double width,
                                                  double maxSwimWidth,
                                                  boolean hasBoatMaterials,
                                                  boolean urgent, boolean minor,
                                                  boolean boatOnCooldown) {
        if (widthKnown && Double.isFinite(width) && width <= Math.max(6.0, maxSwimWidth)) {
            return CrossingMode.SWIM;
        }
        if (urgent) return CrossingMode.SWIM;
        if (!minor && hasBoatMaterials && !boatOnCooldown) return CrossingMode.BOAT;
        return CrossingMode.DETOUR;
    }

    /** Cosa fare da passeggero in barca. */
    public enum BoatAction {
        /** Resta a bordo (viaggio in barca voluto, o guida in corso). */
        STAY,
        /** Scendi ora: riva sicura vicina o barca ferma. */
        DISEMBARK,
        /** Timeout duro: scendi comunque, poi nuota (anti-trappola). */
        FORCE_DISEMBARK
    }

    /**
     * Fatti raccolti dal mondo al momento di entrare in acqua.
     *
     * @param goalShoreDistance distanza della prima riva asciutta
     *        nella direzione della meta; negativo/NaN = nessuna riva
     *        entro la scansione (acqua troppo larga o ignota)
     * @param nearestShoreDistance distanza della riva asciutta piu'
     *        vicina in qualsiasi direzione; negativo = nessuna nota
     * @param goalDistance distanza orizzontale della meta finale
     * @param maxCrossingWidth larghezza massima che questo NPC e'
     *        disposto a nuotare (vedi {@link #maxCrossingWidth})
     * @param rememberedFailuresHere attraversamenti falliti ricordati
     *        vicino a questo punto d'ingresso (ExperienceMemory)
     * @param urgent fuga/pericolo: si nuota anche oltre il limite
     *        prudente pur di allontanarsi, ma non all'infinito
     */
    public record EntryFacts(double goalShoreDistance,
                             double nearestShoreDistance,
                             double goalDistance,
                             double maxCrossingWidth,
                             int rememberedFailuresHere,
                             boolean urgent) {}

    /**
     * Larghezza massima nuotabile per questo NPC adesso, in blocchi.
     * Base adulta sana ~44 (fiume/lago piccolo); esploratore e
     * mercante in viaggio osano di piu', minori/anziani/feriti/
     * affamati di meno. Abilita' nuoto e preferenza appresa muovono
     * il limite: chi ha attraversato bene allarga, chi ha fallito
     * stringe. Clamp duro [10, 72]: nessuno attraversa un oceano.
     */
    public static double maxCrossingWidth(boolean explorerOrMerchant,
                                          boolean minor, boolean elderly,
                                          double healthFraction, int foodLevel,
                                          double swimSkillLevel,
                                          double crossingPreference) {
        double width = 44.0;
        if (explorerOrMerchant) width += 10.0;
        if (minor) width *= 0.45;
        if (elderly) width *= 0.65;
        double health = clamp01(healthFraction);
        if (health < 0.5) width *= 0.55 + health;          // 0.55..1.05
        if (foodLevel <= 4) width *= 0.7;
        else if (foodLevel <= 8) width *= 0.85;
        width += clamp(swimSkillLevel, 0, 100) * 0.18;     // maestro +18
        width += clamp(crossingPreference, -1, 1) * 14.0;  // memoria +-14
        return clamp(width, 10.0, 72.0);
    }

    /**
     * Decisione all'ingresso in acqua: attraversare verso la meta o
     * uscire alla riva vicina e cercare rotta di terra.
     *
     * <p>Regole: se la meta e' gia' vicina (entro l'acqua) si nuota
     * a lei. Se la riva oltre l'acqua e' entro il limite personale
     * si attraversa, salvo fallimenti ricordati proprio qui con
     * acqua larga (allora rotta di terra: ha imparato). Se la riva
     * oltre e' ignota/troppo lontana si esce alla riva vicina: mai
     * partire per un oceano a nuoto. In fuga il limite si allunga
     * ma resta finito.</p>
     */
    public static SwimAction decideEntry(EntryFacts f) {
        if (f == null) return SwimAction.SWIM_TO_SHORE;
        double limit = Math.max(6.0, f.maxCrossingWidth());
        if (f.urgent()) limit *= 1.6;
        // Meta dentro/vicino all'acqua (es. caduto vicino alla meta):
        // nuota a lei, la riva oltre non serve.
        if (Double.isFinite(f.goalDistance()) && f.goalDistance() <= Math.min(limit, 24.0)
                && (f.goalShoreDistance() < 0 || f.goalDistance() <= f.goalShoreDistance() + 6.0)) {
            return SwimAction.SWIM_TO_GOAL;
        }
        boolean farShoreKnown = Double.isFinite(f.goalShoreDistance())
                && f.goalShoreDistance() >= 0;
        if (farShoreKnown && f.goalShoreDistance() <= limit) {
            // Ha gia' fallito qui e l'acqua non e' un ruscello:
            // ha imparato, cerca la rotta di terra invece di riprovare
            // identico. Acqua stretta (<=14) si riprova comunque:
            // il fallimento era probabilmente un ostacolo, non la larghezza.
            if (f.rememberedFailuresHere() >= 2 && f.goalShoreDistance() > 14.0
                    && !f.urgent()) {
                return SwimAction.SWIM_TO_SHORE;
            }
            if (f.rememberedFailuresHere() >= 1 && f.goalShoreDistance() > limit * 0.75
                    && !f.urgent()) {
                return SwimAction.SWIM_TO_SHORE;
            }
            return SwimAction.SWIM_TO_GOAL;
        }
        return SwimAction.SWIM_TO_SHORE;
    }

    /**
     * Aria: risalire subito se la testa e' sott'acqua da un po' o
     * l'aria scende sotto meta'. {@code airFraction} 1 = polmoni
     * pieni (airSupply/maxAirSupply), valori non finiti = pieni.
     */
    public static boolean mustSurface(boolean eyeInWater, double airFraction,
                                      long eyeUnderwaterTicks) {
        double air = Double.isFinite(airFraction) ? airFraction : 1.0;
        if (air < 0.55) return true;
        return eyeInWater && eyeUnderwaterTicks > 30;
    }

    /**
     * Abbandono di un attraversamento impegnato: solo fallimento
     * misurato, mai ripensamento. Timeout proporzionato alla
     * larghezza stimata (nuoto ~0.11 blocchi/tick prudente, fattore
     * 2.2 di margine + 10s), niente progresso verso l'uscita per
     * 6 secondi pieni, o salute crollata. Il progresso si misura
     * sulla distanza dall'uscita, non sullo spostamento grezzo:
     * nuotare in cerchio non conta come progresso.
     */
    public static boolean shouldAbandonSwim(long ticksSwimming,
                                            double estimatedWidth,
                                            long ticksWithoutProgress,
                                            double healthFraction) {
        if (healthFraction < 0.25) return true;
        if (ticksWithoutProgress >= 120) return true; // 6s senza avvicinarsi
        double width = Double.isFinite(estimatedWidth) && estimatedWidth > 0
                ? estimatedWidth : 32.0;
        long budget = (long) (width / 0.11 * 2.2) + 200;
        return ticksSwimming > budget;
    }

    /**
     * Reward normalizzato -1..1 per ExperienceMemory.recordOutcome:
     * successo proporzionato alla larghezza (attraversare un lago
     * insegna piu' di un ruscello), fallimento sempre negativo vero
     * (punishment), piu' pesante se l'acqua era larga/ignota.
     */
    public static double crossingReward(boolean success, double width) {
        double w = Double.isFinite(width) && width > 0 ? width : 32.0;
        if (success) return clamp(0.35 + w / 90.0, 0.35, 0.9);
        return -clamp(0.55 + w / 120.0, 0.55, 0.95);
    }

    /**
     * Waypoint di rotta di terra: dal punto di ingresso fallito si
     * costeggia perpendicolarmente alla direzione della meta, con
     * offset crescente a ogni fallimento (20, 36, 52, poi 68) e
     * lato alternato a ogni tentativo (se a sinistra non si passa,
     * si prova a destra: esplorazione vera, non loop). Il waypoint
     * resta un po' indietro verso terra (componente contraria alla
     * meta pari a 1/4 dell'offset) per non rientrare subito in acqua.
     *
     * @return {x, z} del waypoint
     */
    public static double[] detourWaypoint(double entryX, double entryZ,
                                          double goalX, double goalZ,
                                          int failureCount, int sideSeed) {
        double dx = goalX - entryX, dz = goalZ - entryZ;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (!(len > 0.001)) { dx = 1.0; dz = 0.0; len = 1.0; }
        double ux = dx / len, uz = dz / len;
        int failures = Math.max(1, failureCount);
        double offset = 20.0 + Math.min(3, failures - 1) * 16.0;
        int side = ((sideSeed & 1) == 0) ? 1 : -1;
        if ((failures & 1) == 0) side = -side; // alterna a ogni fallimento
        // Perpendicolare (-uz, ux) * lato, piu' arretramento -u*offset/4.
        double wx = entryX + (-uz * side) * offset - ux * offset * 0.25;
        double wz = entryZ + (ux * side) * offset - uz * offset * 0.25;
        return new double[]{wx, wz};
    }

    /**
     * Decisione barca. Senza viaggio voluto ({@code intentionalRide}
     * falso, il caso di oggi: salito per collisione su una barca
     * esistente) si scende appena la barca e' ferma/lenta da qualche
     * secondo o c'e' riva sicura vicina; se un player la sta guidando
     * si aspetta che rallenti (non si tuffa a meta' lago per capriccio)
     * ma il timeout duro di 60s vissuti da passeggero forza la discesa
     * in ogni caso: poi decide il nuoto. Con viaggio voluto si resta
     * finche' non si e' arrivati/fermi vicino a riva, timeout piu'
     * lungo come rete di sicurezza anti-blocco.
     */
    public static BoatAction decideBoat(long ticksPassenger, double boatSpeed,
                                        boolean playerDriving,
                                        boolean safeShoreNear,
                                        boolean intentionalRide,
                                        boolean arrived) {
        long hardTimeout = intentionalRide ? 20L * 60 * 5 : 20L * 60; // 5min / 60s
        if (ticksPassenger >= hardTimeout) return BoatAction.FORCE_DISEMBARK;
        if (arrived) return BoatAction.DISEMBARK;
        boolean slow = !(boatSpeed > 0.03); // ferma o quasi (blocchi/tick)
        if (intentionalRide) {
            return (slow && safeShoreNear && ticksPassenger > 40)
                    ? BoatAction.DISEMBARK : BoatAction.STAY;
        }
        // Salito per caso: grazia breve (evita scendi-sali istantaneo
        // se la collisione e' appena avvenuta), poi giu'.
        if (ticksPassenger < 40) return BoatAction.STAY;
        if (safeShoreNear && slow) return BoatAction.DISEMBARK;
        if (slow && !playerDriving) return BoatAction.DISEMBARK;
        if (slow && ticksPassenger > 20L * 15) return BoatAction.DISEMBARK;
        return BoatAction.STAY;
    }

    private static double clamp01(double v) {
        return Double.isFinite(v) ? Math.max(0.0, Math.min(1.0, v)) : 0.0;
    }

    private static double clamp(double v, double lo, double hi) {
        return Double.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
    }
}
