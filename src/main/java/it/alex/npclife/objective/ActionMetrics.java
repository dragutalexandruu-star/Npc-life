package it.alex.npclife.objective;

/**
 * Contatori azioni visibili per NPC: prova numerica che lavora davvero.
 *
 * <p>I primi contatori misurano il <b>gesto</b> (blocchi rotti/piazzati,
 * item mossi): restano per debug e compatibilita'. I contatori
 * {@code verified*}/{@code net*} misurano l'<b>effetto verificato</b>
 * (RICERCA_REWARD_PUNISHMENT.md §2, R1.1/R1.3): sono quelli che devono
 * alimentare reward e crediti vitalita' anti-farm, perche' un loop
 * rompi-piazza / chest shuffle / craft spazzatura gonfia i gesti ma
 * lascia gli effetti netti a zero e alza {@link #inverseActions}.</p>
 */
public final class ActionMetrics {
    public long blocksBroken;
    public long blocksPlaced;
    public long itemsDeposited;
    public long itemsWithdrawn;
    public long itemsCrafted;
    /** Memoria spaziale: posti imparati, ritorni a posti noti, rotte riusate. */
    public long placesLearned;
    public long knownPlaceReturns;
    public long routeReuses;

    // ---- Effetto verificato / anti-farm (additivi, default 0) ----
    /** Blocchi piazzati in cella di blueprint/lotto assegnato. */
    public long verifiedBlocksPlaced;
    /** Blocchi rotti con materiale nuovo entrato in inventario/cassa,
     *  esclusi quelli piazzati di recente da NPC del campo. */
    public long verifiedBlocksBroken;
    /** Azioni inverse addebitate: rompi il proprio piazzato recente,
     *  ritira il deposito appena fatto, smonta il craft appena pagato. */
    public long inverseActions;
    /** Item craftati che colmavano un deficit dichiarato. */
    public long itemsCraftedUseful;
    /** Item craftati fuori deficit (spazzatura: credito ~0). */
    public long itemsCraftedJunk;
    /** Delta netto scorte verso i deficit (con segno: puo' scendere
     *  quando un ritiro annulla un deposito). */
    public long netStockGain;
    /** Fatti nuovi verificati imparati esplorando (POI utili, pericoli):
     *  la curiosita' paga questi, non le coordinate nuove (R6.1/R6.2). */
    public long novelFactsLearned;
    /** Esiti reward registrati e somma (x1000) dopo i tetti giornalieri. */
    public long rewardOutcomes;
    public long rewardSumMilli;
    /** Esiti il cui reward e' stato tagliato dai tetti anti-farm. */
    public long rewardCappedOutcomes;

    public String summary() {
        return "rotti=" + blocksBroken + " piazzati=" + blocksPlaced
                + " depositati=" + itemsDeposited
                + " ritirati=" + itemsWithdrawn + " craftati=" + itemsCrafted
                + " luoghi=" + placesLearned + " ritorni=" + knownPlaceReturns
                + " rotte=" + routeReuses
                + " verificati[rotti=" + verifiedBlocksBroken
                + " piazzati=" + verifiedBlocksPlaced
                + " craftUtili=" + itemsCraftedUseful
                + " craftSpazzatura=" + itemsCraftedJunk
                + " nettoScorte=" + netStockGain
                + " inversi=" + inverseActions
                + " fattiNuovi=" + novelFactsLearned
                + " reward=" + rewardOutcomes + "/" + rewardSumMilli
                + " cappati=" + rewardCappedOutcomes + "]";
    }

    /** Totale gesti visibili (semantica storica: non include i verificati). */
    public long total() {
        return blocksBroken + blocksPlaced + itemsDeposited
                + itemsWithdrawn + itemsCrafted;
    }

    /** Totale effetti verificati utili (lavoro che ha cambiato lo stato). */
    public long verifiedTotal() {
        return verifiedBlocksBroken + verifiedBlocksPlaced
                + itemsCraftedUseful + novelFactsLearned;
    }

    /**
     * Quota di azioni inverse sui gesti totali, 0..1: red flag di
     * farming/loop (R1.6). Un NPC sano sta vicino a 0; sopra ~0,2 il
     * comportamento va guardato in debug, non punito alla cieca.
     */
    public double inverseRatio() {
        long gestures = total() + inverseActions;
        if (gestures <= 0) return 0.0;
        return (double) inverseActions / (double) gestures;
    }

    /**
     * Quota della sorgente di gesto dominante, 0..1 (R1.6: una sola
     * sorgente sopra ~60% dei crediti di un NPC sano e' un segnale di
     * loop monotono da ispezionare).
     */
    public double dominantGestureShare() {
        long t = total();
        if (t <= 0) return 0.0;
        long max = Math.max(blocksBroken, Math.max(blocksPlaced,
                Math.max(itemsDeposited, Math.max(itemsWithdrawn, itemsCrafted))));
        return (double) max / (double) t;
    }

    /**
     * Snapshot di tutti i contatori in ordine di dichiarazione, per
     * delta di intervallo senza array manuali nell'entita'. L'ordine e'
     * stabile: nuovi contatori si aggiungono solo in coda.
     */
    public long[] snapshot() {
        return new long[] {
                blocksBroken, blocksPlaced, itemsDeposited, itemsWithdrawn,
                itemsCrafted, placesLearned, knownPlaceReturns, routeReuses,
                verifiedBlocksPlaced, verifiedBlocksBroken, inverseActions,
                itemsCraftedUseful, itemsCraftedJunk, netStockGain,
                novelFactsLearned, rewardOutcomes, rewardSumMilli,
                rewardCappedOutcomes
        };
    }

    /**
     * Delta rispetto a uno snapshot precedente (stesso ordine di
     * {@link #snapshot()}). Snapshot corto/null = delta dai valori
     * assoluti correnti per le posizioni mancanti, mai crash.
     */
    public long[] deltaSince(long[] previous) {
        long[] now = snapshot();
        long[] delta = new long[now.length];
        for (int i = 0; i < now.length; i++) {
            long before = previous != null && i < previous.length ? previous[i] : 0L;
            delta[i] = now[i] - before;
        }
        return delta;
    }
}
