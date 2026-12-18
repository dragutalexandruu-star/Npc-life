package it.alex.npclife.family;

import net.minecraft.util.RandomSource;
import java.util.UUID;

/**
 * Controlli genealogici puri sui FamilyData (niente entita'/mondo: testabili).
 * Regola chiave: i parenti stretti sono esclusi dal corteggiamento.
 * Vedi design_famiglia.md §6.
 */
public final class Genealogy {
    private Genealogy() {}

    /**
     * Parenti stretti tra A e B: genitore/figlio (anche adottivo), fratelli
     * (almeno un genitore noto in comune), nonno/nipote (nonni catturati alla
     * nascita in {@code FamilyData.grandparentIds}), partner/figli gia'
     * registrati. Zii/cugini NON sono rilevabili con i dati v2 (servirebbe
     * l'albero dei genitori): limite dichiarato, v3 col registro famiglie.
     */
    public static boolean isCloseRelative(UUID aId, FamilyData a, UUID bId, FamilyData b) {
        if (aId == null || bId == null || a == null || b == null) return true;
        if (aId.equals(bId)) return true;
        // Genitore/figlio, entrambe le direzioni (nascita e adozione).
        if (isParentOf(a, bId) || isParentOf(b, aId)) return true;
        if (bId.equals(a.adoptiveParentId) || aId.equals(b.adoptiveParentId)) return true;
        // Fratelli: condividono almeno un genitore noto.
        for (UUID pa : a.parentIds) {
            if (pa == null) continue;
            for (UUID pb : b.parentIds) {
                if (pa.equals(pb)) return true;
            }
        }
        // Nonno/nipote: B e' tra i nonni noti di A, o viceversa.
        for (UUID g : a.grandparentIds) {
            if (bId.equals(g)) return true;
        }
        for (UUID g : b.grandparentIds) {
            if (aId.equals(g)) return true;
        }
        // Gia' partner o figli registrati: comunque famiglia.
        if (aId.equals(b.partnerId) || bId.equals(a.partnerId)) return true;
        return a.childIds.contains(bId) || b.childIds.contains(aId);
    }

    private static boolean isParentOf(FamilyData child, UUID maybeParent) {
        if (child == null || maybeParent == null) return false;
        for (UUID p : child.parentIds) {
            if (maybeParent.equals(p)) return true;
        }
        return false;
    }

    /**
     * Cognome per un nuovo figlio: quello di famiglia dei genitori; se la coppia
     * non ne ha ancora uno, se ne sceglie uno nuovo (e va assegnato a entrambi).
     */
    public static String surnameForChild(FamilyData a, FamilyData b, RandomSource random) {
        if (a != null && a.surname != null && !a.surname.isEmpty()) return a.surname;
        if (b != null && b.surname != null && !b.surname.isEmpty()) return b.surname;
        return FamilyData.SURNAMES[random.nextInt(FamilyData.SURNAMES.length)];
    }

    /**
     * Cognome della nuova coppia all'unione: chi ne ha gia' uno (nato in una
     * famiglia) lo porta avanti; se entrambi, quello di {@code a} (l'iniziatore
     * del controllo giornaliero, deterministico); se nessuno, uno nuovo.
     */
    public static String surnameForCouple(FamilyData a, FamilyData b, RandomSource random) {
        return surnameForChild(a, b, random);
    }
}
