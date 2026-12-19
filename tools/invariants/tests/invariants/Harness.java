package invariants;

/**
 * Mini-harness senza dipendenze (niente JUnit: deve girare col solo JDK,
 * come tools/trade). Due tipi di esito:
 * - check: invariante che DEVE valere; se fallisce, exit code 1.
 * - probe: violazione nota/documentata (gap di difesa in profondita' o
 *   input incoerente che le API pure non rifiutano). Se una probe smette di
 *   riprodursi, il test fallisce apposta: vuol dire che il codice e'
 *   cambiato e il report audit_esterna/04_invarianti.md va aggiornato.
 */
public final class Harness {
    private static int passed;
    private static int failed;
    private static int probesObserved;
    private static int probesChanged;
    private static String section = "";

    private Harness() {}

    public static void section(String name) {
        section = name;
        System.out.println();
        System.out.println("== " + name + " ==");
    }

    public static void check(String name, boolean condition) {
        check(name, condition, "");
    }

    public static void check(String name, boolean condition, String detail) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL [" + section + "] " + name
                    + (detail.isEmpty() ? "" : " -- " + detail));
        }
    }

    public static void checkEq(String name, long expected, long actual) {
        check(name, expected == actual, "atteso=" + expected + " ottenuto=" + actual);
    }

    public static void checkEq(String name, Object expected, Object actual) {
        check(name, expected == null ? actual == null : expected.equals(actual),
                "atteso=" + expected + " ottenuto=" + actual);
    }

    /** Violazione nota: deve continuare a riprodursi finche' non viene corretta. */
    public static void probe(String id, String name, boolean violationObserved, String detail) {
        if (violationObserved) {
            probesObserved++;
            System.out.println("PROBE " + id + " [" + section + "] " + name + " -- " + detail);
        } else {
            probesChanged++;
            System.out.println("PROBE-CHANGED " + id + " [" + section + "] " + name
                    + " -- la violazione documentata NON si riproduce piu': "
                    + "aggiornare report e probe. Dettaglio atteso: " + detail);
        }
    }

    public static int summary() {
        System.out.println();
        System.out.println("== RIEPILOGO ==");
        System.out.println("invarianti passate: " + passed);
        System.out.println("invarianti fallite: " + failed);
        System.out.println("probe (violazioni note riprodotte): " + probesObserved);
        System.out.println("probe cambiate (da aggiornare): " + probesChanged);
        return (failed == 0 && probesChanged == 0) ? 0 : 1;
    }
}
