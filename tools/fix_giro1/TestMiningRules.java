import it.alex.npclife.MiningRules;
public class TestMiningRules {
    static int n=0;
    static void eq(double a,double b,String m){ n++; if(Math.abs(a-b)>1e-9) throw new AssertionError(m+" "+a+"!="+b); }
    static void ok(boolean c,String m){ n++; if(!c) throw new AssertionError(m); }
    public static void main(String[] a){
        eq(MiningRules.neededTicks(2.0f,true),60,"log needed");
        eq(MiningRules.neededTicks(1.5f,true),45,"stone needed");
        eq(MiningRules.neededTicks(3.0f,false),300,"ore wrong tool");
        // log ascia legno digSpeed2: 30 tick; ferro 6: 10 tick (come player)
        eq(MiningRules.neededTicks(2f,true)/MiningRules.progressFor(1,2f,1),30,"log wood axe time");
        eq(MiningRules.neededTicks(2f,true)/MiningRules.progressFor(1,6f,1),10,"log iron axe time");
        eq(MiningRules.progressFor(1000,2f,1),80,"elapsed cap 40");
        eq(MiningRules.progressFor(10,0.5f,1),10,"dig speed floor 1");
        ok(MiningRules.shouldAbandon(101,true,false),"abandon stuck");
        ok(!MiningRules.shouldAbandon(100,true,false),"not yet");
        ok(!MiningRules.shouldAbandon(200,false,false),"nav active");
        ok(!MiningRules.shouldAbandon(200,true,true),"in reach");
        System.out.println("MiningRules: "+n+" checks passed");
    }
}
