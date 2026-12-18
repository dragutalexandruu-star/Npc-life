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
     * Parenti stretti tra A e B, con tutti i dati che FamilyData contiene:
     * genitore/figlio di nascita E adottivo, genitore acquisito (partner di
     * un genitore di nascita/adottivo: il "figliastro" visto dall'altro
     * lato), fratelli pieni/metri'/adottivi/acquisiti (genitore noto in
     * comune includendo l'adottivo, oppure uno adottato nella famiglia
     * dell'altro), nonno/nipote di nascita, adottivo (genitore del genitore
     * adottivo, rilevato da childIds) e acquisito (partner di un nonno),
     * partner/figli gia' registrati. Zii/cugini restano fuori per scelta di
     * design (non "stretti"): v3 col registro famiglie se Alex li vuole.
     */
    public static boolean isCloseRelative(UUID aId, FamilyData a, UUID bId, FamilyData b) {
        if (aId == null || bId == null || a == null || b == null) return true;
        if (aId.equals(bId)) return true;
        // Niente HashSet per coppia: confronti diretti sui max 3 genitori
        // noti (2 di nascita + adottivo), stesse regole di prima.
        if (isParentOf(a, bId) || isParentOf(b, aId)) return true;
        if (a.childIds.contains(bId) || b.childIds.contains(aId)) return true;
        if (a.partnerId != null && isParentOf(b, a.partnerId)) return true;
        if (b.partnerId != null && isParentOf(a, b.partnerId)) return true;
        // Fratelli: almeno un genitore noto in comune, adottivo incluso.
        for (UUID p : a.parentIds) {
            if (p != null && isParentOf(b, p)) return true;
        }
        if (a.adoptiveParentId != null && isParentOf(b, a.adoptiveParentId)) return true;
        // Nonno/nipote di nascita (nonni catturati alla nascita).
        for (UUID g : a.grandparentIds) {
            if (bId.equals(g)) return true;
        }
        for (UUID g : b.grandparentIds) {
            if (aId.equals(g)) return true;
        }
        // Nonno adottivo/acquisito: B e' genitore (childIds) di un genitore
        // di A, oppure partner di un nonno noto di A (e viceversa).
        if (isGrandparentOf(b, a)) return true;
        if (isGrandparentOf(a, b)) return true;
        // Gia' partner: comunque famiglia.
        return aId.equals(b.partnerId) || bId.equals(a.partnerId);
    }

    /** id e' un genitore noto (nascita o adottivo) di data? */
    private static boolean isParentOf(FamilyData data, UUID id) {
        if (id == null) return false;
        for (UUID p : data.parentIds) {
            if (id.equals(p)) return true;
        }
        return id.equals(data.adoptiveParentId);
    }

    /**
     * {@code maybeGrandparent} e' nonno (anche adottivo/acquisito) di
     * {@code child}: ha tra i figli registrati un genitore del bambino,
     * oppure e' il partner di un suo nonno noto.
     */
    private static boolean isGrandparentOf(FamilyData maybeGrandparent, FamilyData child) {
        for (UUID parent : child.parentIds) {
            if (parent != null && maybeGrandparent.childIds.contains(parent)) return true;
        }
        if (child.adoptiveParentId != null
                && maybeGrandparent.childIds.contains(child.adoptiveParentId)) return true;
        if (maybeGrandparent.partnerId != null) {
            for (UUID g : child.grandparentIds) {
                if (maybeGrandparent.partnerId.equals(g)) return true;
            }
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
        if (random == null) return FamilyData.SURNAMES[0];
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
