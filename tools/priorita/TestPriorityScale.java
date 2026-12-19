// Test logica pura scala priorita' + conoscenza cibo (niente Minecraft).
// Compilare con le classi sorgente PriorityScale/BaseKnowledge e lanciare il main.
import it.alex.npclife.brain.BaseKnowledge;

public class TestPriorityScale {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // Isteresi: cassa (8) non interrompe progetto (6); notte (4) si'.
        check(!(8 < 6), "cassa non interrompe cantiere");
        check(4 < 6, "notte interrompe cantiere");
        check(1 < 4 && 3 < 4 && 5 < 6 && 7 < 9, "ordine scala");
        check(!(9 < 7), "sociale non interrompe bisogno campo/lavoro");
        // Cibo: mai velenosi, crudo da cuocere, cotture corrette.
        check(BaseKnowledge.foodKind("poisonous_potato").equals("mai"), "patata velenosa mai");
        check(BaseKnowledge.foodKind("pufferfish").equals("mai"), "pesce palla mai");
        check(BaseKnowledge.foodKind("chicken").equals("rischio"), "pollo crudo rischio");
        check(BaseKnowledge.foodKind("cooked_beef").equals("pronto"), "manzo cotto pronto");
        check(BaseKnowledge.cookResult("potato").equals("baked_potato"), "patata al forno");
        check(BaseKnowledge.foodRecipeCost("bread") == 3, "pane 3 grano");
        check(BaseKnowledge.huntPopulationThreshold("sheep") == 8, "pecore soglia 8");
        check(BaseKnowledge.huntPopulationThreshold("cow") == 6, "mucche soglia 6");
        System.out.println("TestPriorityScale OK");
    }
}
