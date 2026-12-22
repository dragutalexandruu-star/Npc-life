package it.alex.npclife.objective;

/**
 * Regole pure della routine cassa (fix deposito serale, prova strict
 * jar #176: depositati 0). Zero import Minecraft: coordinate intere,
 * distanze in blocchi, tempo in tick dal chiamante. Test in
 * tools/chest/ChestRoutineRulesTest.java.
 *
 * <p>Tre difetti corretti qui, in forma verificabile:</p>
 * <ol>
 *   <li><b>Fail-fast senza progresso</b>: se la navigazione e' finita,
 *       l'NPC e' fuori dal raggio cassa e da ~300 tick la distanza
 *       dalla cassa non migliora, la routine fallisce subito e libera
 *       la prenotazione (capacita' 1) nella stessa sera, invece di
 *       rinavigare contro la porta fino a notte tenendo il lease
 *       (2400 tick &gt; sera 2000) e bloccando i compagni.</li>
 *   <li><b>Giorno serale solo a trasferimento reale</b>:
 *       {@code lastEveningDepositDay} si segna solo quando item veri
 *       sono entrati in cassa, non all'inizio della routine: un
 *       fallimento resta visibile e riprovabile la stessa sera.</li>
 *   <li><b>Tappa porta verso il corridoio</b>: la cassa di layout sta
 *       dentro la capanna (porta a sud, corridoio centrale tra i
 *       letti, cassa in fondo). Come per il cancello del recinto, la
 *       rotta passa da un punto di sosta fuori dalla porta, la porta
 *       si apre esplicitamente e si punta il corridoio: niente raggio
 *       allargato attraverso il muro.</li>
 * </ol>
 */
public final class ChestRoutineRules {

    private ChestRoutineRules() {}

    /** Raggio di interazione con la cassa (invariato: mai attraverso il muro). */
    public static final double CHEST_REACH = 2.8;
    /** Tick senza progresso (navigazione finita, fuori raggio) prima di mollare. */
    public static final long NO_PROGRESS_TICKS = 300L;
    /** Miglioramento minimo della distanza per contare come progresso. */
    public static final double PROGRESS_EPSILON = 0.5;
    /** Pausa del solo NPC fallito: un compagno puo' tentare subito. */
    public static final long FAIL_COOLDOWN_TICKS = 200L;
    /** Finestra serale (dayTime): deposito una volta al giorno. */
    public static final long EVENING_START = 11000L;
    public static final long EVENING_END = 13000L;

    // Fasi della tappa porta (come GATE_TO_APPROACH/GATE_THROUGH).
    public static final int DOOR_NONE = 0;       // da valutare
    public static final int DOOR_TO_APPROACH = 1; // vai al punto fuori porta
    public static final int DOOR_THROUGH = 2;     // porta aperta, vai al corridoio
    public static final int DOOR_DONE = 3;        // dentro: punta lo stand cassa

    /** Arrivo al punto fuori porta: vicino al punto o gia' alla porta. */
    public static final double APPROACH_ARRIVE_DIST = 1.7;
    public static final double DOOR_ADJACENT_DIST_SQR = 4.0;
    /** Arrivo al corridoio: abbastanza dentro da puntare lo stand. */
    public static final double CORRIDOR_ARRIVE_DIST = 1.4;

    // Layout capanna rispetto al centro campo (CampManager.planHut):
    // capanna dx -2..2, dz -6..-3; porta (0,-3), corridoio (0,-4),
    // cassa (0,-5), letti dx +-1 dz -4/-5, punto fuori porta (0,-2).
    public static final int HUT_DOOR_DX = 0, HUT_DOOR_DZ = -3;
    public static final int HUT_CORRIDOR_DX = 0, HUT_CORRIDOR_DZ = -4;
    public static final int HUT_CHEST_DX = 0, HUT_CHEST_DZ = -5;
    public static final int HUT_APPROACH_DX = 0, HUT_APPROACH_DZ = -2;

    /** La distanza e' migliorata abbastanza da contare come progresso? */
    public static boolean isProgress(double bestDist, double dist) {
        return dist <= bestDist - PROGRESS_EPSILON;
    }

    /**
     * Fail-fast: navigazione finita, fuori dal raggio cassa e nessun
     * progresso da almeno {@link #NO_PROGRESS_TICKS}. Mentre la
     * navigazione e' in corso non si molla mai (sta ancora camminando,
     * anche se la distanza in linea d'aria non scende: giro intorno
     * alla capanna). Dentro il raggio non si molla: sta lavorando.
     */
    public static boolean shouldFailFast(long now, long lastProgressTick,
                                         boolean navigationDone, double distToChest) {
        return shouldFailFast(now, lastProgressTick, navigationDone,
                distToChest, distToChest > CHEST_REACH);
    }

    /**
     * Come sopra, ma "non arrivato" puo' valere anche dentro il
     * raggio: mezzo passo fuori dalla porta chiusa e' a ~2.5 dalla
     * cassa, dentro il raggio ma fuori dalla capanna. Senza questo,
     * un NPC incastrato li' terrebbe lo slot tutta la sera.
     */
    public static boolean shouldFailFast(long now, long lastProgressTick,
                                         boolean navigationDone, double distToChest,
                                         boolean notArrived) {
        return navigationDone
                && notArrived
                && now - lastProgressTick >= NO_PROGRESS_TICKS;
    }

    /** E' la finestra serale del deposito? */
    public static boolean isEvening(long dayTime) {
        long t = Math.floorMod(dayTime, 24000L);
        return t >= EVENING_START && t < EVENING_END;
    }

    /**
     * Giorno serale dopo un trasferimento: segnato solo se item veri
     * sono stati depositati nella finestra serale. Deposito 0 (cassa
     * piena, surplus sparito, solo ritiro) o deposito diurno lasciano
     * il giorno non segnato: la sera si puo' (ri)tentare.
     */
    public static long eveningDayAfterTransfer(long currentDay, long today,
                                               long dayTime, int deposited) {
        if (deposited > 0 && isEvening(dayTime)) return today;
        return currentDay;
    }

    /** La cassa e' quella di layout dentro la capanna? (dx/dz dal centro) */
    public static boolean isHutLayoutChest(int dxFromHome, int dzFromHome) {
        return dxFromHome == HUT_CHEST_DX && dzFromHome == HUT_CHEST_DZ;
    }

    /** Interno capanna (celle libere tra i letti): dx -1..1, dz -5..-4. */
    public static boolean insideHutInterior(int dxFromHome, int dzFromHome) {
        return dxFromHome >= -1 && dxFromHome <= 1
                && dzFromHome >= -5 && dzFromHome <= -4;
    }

    /**
     * Transizione della tappa porta. {@code distApproach}/{@code
     * distCorridor} in blocchi, {@code doorDistSqr} al quadrato,
     * {@code insideInterior} = gia' dentro la capanna. L'avanzamento
     * di fase conta come progresso per il fail-fast (il chiamante
     * azzera il timer a ogni cambio di fase).
     */
    public static int doorPhaseAfter(int phase, double distApproach,
                                     double doorDistSqr, double distCorridor,
                                     boolean insideInterior) {
        return switch (phase) {
            case DOOR_NONE -> insideInterior || distCorridor < CORRIDOR_ARRIVE_DIST
                    ? DOOR_DONE : DOOR_TO_APPROACH;
            case DOOR_TO_APPROACH -> insideInterior
                    || distCorridor < CORRIDOR_ARRIVE_DIST ? DOOR_DONE
                    : distApproach < APPROACH_ARRIVE_DIST
                            || doorDistSqr <= DOOR_ADJACENT_DIST_SQR
                            ? DOOR_THROUGH : DOOR_TO_APPROACH;
            case DOOR_THROUGH -> insideInterior
                    || distCorridor < CORRIDOR_ARRIVE_DIST
                    ? DOOR_DONE : DOOR_THROUGH;
            default -> DOOR_DONE;
        };
    }
}
