import it.alex.npclife.brain.CombatPolicy;
import it.alex.npclife.brain.CombatPolicy.*;
public class TestCombatPolicy {
    static int n=0;
    static void eq(Mode a,Mode b,String m){n++; if(a!=b) throw new AssertionError(m+" "+a+"!="+b);}
    public static void main(String[] x){
        Self wood=new Self(20,20,16,3,0,false,0,true,0,0);
        eq(CombatPolicy.decide(new Threat(1,0,false,true,false,false,false),wood,false),Mode.FIGHT,"1 zombie spada legno");
        eq(CombatPolicy.decide(new Threat(5,0,false,true,false,false,false),wood,false),Mode.FLEE,"5 zombie spada legno (esempio Alex)");
        Self iron=new Self(20,20,16,7,15,true,2,true,0,0);
        eq(CombatPolicy.decide(new Threat(5,0,false,true,false,false,false),iron,false),Mode.FIGHT,"5 zombie ferro+alleati");
        Self unarmed=new Self(20,20,16,0,0,false,0,true,0,0);
        eq(CombatPolicy.decide(new Threat(0,1,false,true,false,false,false),unarmed,false),Mode.SHELTER,"disarmato vs scheletro");
        Self hurt=new Self(8,20,16,4,0,false,0,true,0,0);
        eq(CombatPolicy.decide(new Threat(1,2,false,true,false,false,false),hurt,false),Mode.FLEE,"ferito vs 2 ranged+zombie");
        eq(CombatPolicy.decide(new Threat(1,0,false,false,false,false,false),wood,false),Mode.MONITOR,"mostro di passaggio");
        eq(CombatPolicy.decide(new Threat(0,0,true,true,false,false,false),iron,false),Mode.FLEE,"creeper sempre fuga");
        eq(CombatPolicy.decide(new Threat(2,0,false,false,false,true,false),wood,false),Mode.PROTECT,"difendi minore odds peggiori");
        eq(CombatPolicy.decide(new Threat(8,0,false,false,false,true,false),wood,false),Mode.SHELTER,"minore ma odds impossibili");
        Self child=new Self(20,20,16,3,0,false,0,false,0,0);
        eq(CombatPolicy.decide(new Threat(1,0,false,true,false,false,false),child,false),Mode.SHELTER,"minore mai combatte");
        System.out.println("CombatPolicy: "+n+" checks passed");
    }
}
