import it.alex.npclife.objective.BuildRules;

/**
 * Test puri fix costruzione (prova distante #177: piazzati 0,
 * incarico costruzione duplicato di notte). Solo JDK, -ea.
 * Scenario: Elena costruttore parte con le 8 assi del kit (soglia
 * esatta lotto nuovo), il leader la teneva su "legno" e nessuno
 * assegnava "costruzione". Ora: bisogno vero assegnabile solo al
 * costruttore, riserva assi protetta, sessione che parte alla soglia.
 */
public class BuildRulesTest {
    static int checks = 0;
    static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // --- Soglie sessione: confini esatti ---
        check(BuildRules.canStartBuild("costruttore", 8, false, 0, 6, 100, 100),
                "8 assi kit, niente lotto: sessione parte (giro5 +8)");
        check(!BuildRules.canStartBuild("costruttore", 7, false, 0, 6, 100, 0),
                "7 assi senza lotto: sotto soglia, niente sessione");
        check(BuildRules.canStartBuild("costruttore", 4, true, 0, 6, 100, 0),
                "4 assi con lotto: ripresa sessione");
        check(!BuildRules.canStartBuild("costruttore", 3, true, 0, 6, 100, 0),
                "3 assi con lotto: sotto soglia ripresa");
        check(!BuildRules.canStartBuild("raccoglitore", 64, false, 0, 6, 100, 0),
                "non costruttore: mai sessione cantiere casa");
        check(!BuildRules.canStartBuild("costruttore", 64, true, 6, 6, 100, 0),
                "tetto case raggiunto: niente sessione");
        check(!BuildRules.canStartBuild("costruttore", 64, true, 0, 6, 99, 100),
                "cooldown sessione non scaduto: aspetta");

        // --- Riserva assi: il banco non affama il cantiere ---
        check(!BuildRules.canSpendPlanks("costruttore", 8, 2, false, 0, 6),
                "8 assi kit: bastoni (2) vietati, scenderebbe a 6 < soglia");
        check(BuildRules.canSpendPlanks("costruttore", 10, 2, false, 0, 6),
                "10 assi: spendere 2 lascia la riserva 8");
        check(!BuildRules.canSpendPlanks("costruttore", 8, 6, false, 0, 6),
                "8 assi: scudo (6) vietato prima del lotto");
        check(BuildRules.canSpendPlanks("costruttore", 6, 2, true, 0, 6),
                "con lotto riserva 4: 6-2=4 ok");
        check(!BuildRules.canSpendPlanks("costruttore", 5, 2, true, 0, 6),
                "con lotto: 5-2=3 sotto riserva ripresa");
        check(BuildRules.canSpendPlanks("raccoglitore", 8, 8, false, 0, 6),
                "non costruttore: nessuna riserva cantiere");
        check(BuildRules.canSpendPlanks("costruttore", 8, 8, false, 6, 6),
                "case a tetto: riserva spenta");

        // --- Bisogno costruzione del leader ---
        check(BuildRules.constructionNeedOpen(true, 0, 6, false),
                "costruttore presente, case 0: bisogno aperto");
        check(!BuildRules.constructionNeedOpen(false, 0, 6, false),
                "nessun costruttore: bisogno non nasce (nessuno puo' eseguirlo)");
        check(!BuildRules.constructionNeedOpen(true, 6, 6, false),
                "case a tetto: bisogno chiuso");
        check(!BuildRules.constructionNeedOpen(true, 0, 6, true),
                "emergenza cibo: leader non apre il cantiere");
        check(BuildRules.LEADER_PRIORITY < 70 && BuildRules.LEADER_PRIORITY > 60,
                "priorita' sotto legno (70), sopra pietra (60)");

        // --- Claim unico: dedup incarico dichiarato ---
        check(BuildRules.canClaimConstruction("costruttore"),
                "costruttore puo' dichiarare costruzione");
        check(!BuildRules.canClaimConstruction("raccoglitore"),
                "raccoglitore non cade su camp_house (duplicato #177)");
        check(!BuildRules.canClaimConstruction(null),
                "job nullo: nessun claim");

        check(BuildRules.PROOF_MIN_PLACED >= 4,
                "soglia prova: sessione vera, non un blocco e stallo");

        System.out.println("BuildRulesTest OK (" + checks + " check)");
    }
}
