package it.alex.npclife.family;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Regole pure del sistema famiglia: chi puo' corteggiare chi, quando una coppia
 * puo' avere un figlio. Nessuna dipendenza da entita'/mondo: l'integrazione
 * passa i numeri veri (popolazione campo, cibo, posti letto) e applica l'esito.
 * Freni anti-sovrappopolazione: design_famiglia.md §5 e §7.
 */
public final class FamilyRules {
    private FamilyRules() {}

    public static final long TICKS_PER_DAY = 24000L;

    /**
     * Corteggiamento possibile: entrambi in eta' da coppia, liberi, non
     * parenti stretti, affinita' reciproca sopra soglia. Consenso = entrambe
     * le direzioni. (Senza {@code nowTick}: non controlla il lutto; in gioco
     * usare l'overload con tick.)
     */
    public static boolean canCourt(UUID aId, FamilyData a, float aLikesB,
                                   UUID bId, FamilyData b, float bLikesA) {
        if (!FamilyConfig.familyEnabled) return false;
        if (a == null || b == null || a == b) return false;
        if (!a.stage().canPartner || !b.stage().canPartner) return false;
        if (a.hasPartner() || b.hasPartner()) return false;
        if (Genealogy.isCloseRelative(aId, a, bId, b)) return false;
        return aLikesB >= FamilyConfig.courtshipThreshold
                && bLikesA >= FamilyConfig.courtshipThreshold;
    }

    /** Come {@link #canCourt} ma esclude chi e' in lutto (design §8). */
    public static boolean canCourt(UUID aId, FamilyData a, float aLikesB,
                                   UUID bId, FamilyData b, float bLikesA, long nowTick) {
        if (a != null && isEmotionallyBusy(a, nowTick)) return false;
        if (b != null && isEmotionallyBusy(b, nowTick)) return false;
        return canCourt(aId, a, aLikesB, bId, b, bLikesA);
    }

    /**
     * Probabilita' che il corteggiamento diventi unione al controllo giornaliero,
     * dopo courtshipDays di stabilita'. Cresce con l'affinita' media.
     */
    public static double unionChance(float aLikesB, float bLikesA) {
        double avg = (aLikesB + bLikesA) / 2.0;
        if (!Double.isFinite(avg) || avg < FamilyConfig.courtshipThreshold) return 0;
        // 60 -> 0.25/giorno, 100 -> 0.65/giorno: giorni, non secondi.
        return Math.min(0.85, 0.25 + (avg - FamilyConfig.courtshipThreshold) / 100.0);
    }

    /**
     * Contesto del campo al momento del controllo nascita (numeri veri
     * dall'integrazione). {@code freeBeds} in v2 e' un proxy osservabile
     * (posti-letto/giacigli contati intorno alla casa, vedi patch §5): le case
     * v1 non hanno letti veri ne' un registro case.
     */
    public record CampContext(int population, int populationCap, int freeBeds, int foodAvailable) {}

    /**
     * Una coppia puo' avere un figlio adesso? Tutte le condizioni insieme:
     * coppia stabile, cooldown rispettato, tetto figli, popolazione sotto il
     * tetto del campo, un posto letto libero, cibo sufficiente, entrambi in
     * salute (foodLevel/health passati dall'integrazione come booleani).
     * Versione senza UUID: non verifica che a e b siano partner TRA LORO;
     * in gioco usare l'overload con gli UUID.
     */
    public static boolean canHaveChild(FamilyData a, FamilyData b, long nowTick,
                                       CampContext camp, boolean bothHealthyAndFed) {
        if (!FamilyConfig.familyEnabled) return false;
        if (a == null || b == null || camp == null) return false;
        if (!a.hasPartner() || !b.hasPartner()) return false;
        // Solo adulti in eta' fertile: un anziano puo' rifarsi una coppia
        // (canPartner) ma non avere figli (canHaveChildren, vedi LifeStage).
        if (!a.stage().canHaveChildren || !b.stage().canHaveChildren) return false;
        if (isEmotionallyBusy(a, nowTick) || isEmotionallyBusy(b, nowTick)) return false;
        if (!bothHealthyAndFed) return false;
        long stableTicks = (long) (FamilyConfig.coupleStableDays * TICKS_PER_DAY);
        if (a.coupleSinceTick < 0 || nowTick - a.coupleSinceTick < stableTicks) return false;
        if (b.coupleSinceTick < 0 || nowTick - b.coupleSinceTick < stableTicks) return false;
        long cooldownTicks = (long) (FamilyConfig.childCooldownDays * TICKS_PER_DAY);
        if (a.lastChildTick >= 0 && nowTick - a.lastChildTick < cooldownTicks) return false;
        if (b.lastChildTick >= 0 && nowTick - b.lastChildTick < cooldownTicks) return false;
        // Tetto figli DELLA COPPIA CORRENTE (config: "per coppia"): contano
        // solo i figli registrati a entrambi i genitori. Figli di una
        // relazione precedente (vedovo che si risposa) non bloccano per
        // sempre le nascite con il nuovo partner; il tetto popolazione del
        // campo resta il freno anti-sovrappopolazione.
        if (childrenOfCouple(a, b) >= FamilyConfig.maxChildrenPerCouple) return false;
        // Anti-sovrappopolazione: tetto campo (bambini inclusi), letti, cibo.
        if (camp.population() >= camp.populationCap()) return false;
        if (camp.freeBeds() < 1) return false;
        return camp.foodAvailable() >= FamilyConfig.minFoodForChild;
    }

    /**
     * Come {@link #canHaveChild(FamilyData, FamilyData, long, CampContext, boolean)}
     * ma verifica anche che i due siano davvero partner l'uno dell'altro
     * (niente nascite da dati NBT incoerenti o partner scaricato/morto).
     */
    public static boolean canHaveChild(UUID aId, FamilyData a, UUID bId, FamilyData b,
                                       long nowTick, CampContext camp,
                                       boolean bothHealthyAndFed) {
        if (a == null || b == null || aId == null || bId == null) return false;
        if (!bId.equals(a.partnerId) || !aId.equals(b.partnerId)) return false;
        return canHaveChild(a, b, nowTick, camp, bothHealthyAndFed);
    }

    /**
     * Figli della coppia corrente: id presenti in entrambe le liste
     * (alla nascita addChild viene chiamato su entrambi i genitori).
     * Deduplicato; 0 se uno dei due dati manca.
     */
    public static int childrenOfCouple(FamilyData a, FamilyData b) {
        if (a == null || b == null) return 0;
        Set<UUID> aChildren = new HashSet<>(a.childIds);
        aChildren.remove(null);
        int count = 0;
        Set<UUID> counted = new HashSet<>();
        for (UUID childId : b.childIds) {
            if (childId != null && aChildren.contains(childId) && counted.add(childId)) count++;
        }
        return count;
    }

    /** In lutto: niente nuove decisioni familiari pesanti (coppie, nascite). */
    public static boolean isEmotionallyBusy(FamilyData data, long nowTick) {
        return data != null && data.isGrieving(nowTick);
    }
}
