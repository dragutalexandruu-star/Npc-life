package it.alex.npclife;

/**
 * Scala di priorita' esplicita anti avanti/indietro (regola Alex,
 * vedi PRIORITA_NPC.md). Numero piu' basso = piu' urgente.
 * Isteresi forte: un'attivita' in corso viene interrotta SOLO da una
 * priorita' strettamente superiore, oppure finisce da sola
 * (progetto completato, materiali finiti, sessione conclusa).
 * A parita' o sotto, la nuova idea aspetta: niente oscillazioni.
 * Logica pura, testabile senza Minecraft.
 */
final class PriorityScale {
    private PriorityScale() {}

    static final int DANGER = 1;        // pericolo / fuga / combattimento
    static final int HAZARD = 2;        // fuoco, acqua, annegamento
    static final int CRITICAL_NEED = 3; // fame critica, salute bassa
    static final int NIGHT = 4;         // notte: letto o rifugio
    static final int FAMILY = 5;        // bambini / famiglia con bisogno vero
    static final int PROJECT = 6;       // progetto in corso da finire (cantiere)
    static final int ROLE_WORK = 7;     // lavoro del mestiere (raccolta, mining)
    static final int SUPPLY = 8;        // cassa, banco, rifornimento
    static final int SOCIAL = 9;        // sociale, esplorazione
    static final int IDLE = 10;         // riposo, gioco, passeggiata

    /** true solo se il candidato e' strettamente piu' urgente dell'attivita' corrente. */
    static boolean canInterrupt(int currentPriority, int candidatePriority) {
        return candidatePriority < currentPriority;
    }

    /** true se si puo' iniziare una nuova attivita': da fermi sempre,
     *  da occupati solo se la nuova e' piu' urgente (isteresi). */
    static boolean canStart(int currentPriority, int candidatePriority) {
        return currentPriority >= IDLE || canInterrupt(currentPriority, candidatePriority);
    }
}
