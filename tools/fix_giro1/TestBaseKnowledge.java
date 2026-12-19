import it.alex.npclife.brain.BaseKnowledge;
public class TestBaseKnowledge {
 public static void main(String[] a){
  int n=0;
  if(!BaseKnowledge.shouldUpgrade(1,2)) throw new AssertionError("legno->pietra"); n++;
  if(!BaseKnowledge.shouldUpgrade(2,3)) throw new AssertionError("pietra->ferro"); n++;
  if(BaseKnowledge.shouldUpgrade(2,1)) throw new AssertionError("no downgrade"); n++;
  if(BaseKnowledge.rightTool("log")!=1||BaseKnowledge.rightTool("iron")!=2) throw new AssertionError("tool"); n++;
  if(BaseKnowledge.toolMaterialCost("shield")!=6) throw new AssertionError("shield"); n++;
  if(BaseKnowledge.knowledgeLevel(true,false)>=1) throw new AssertionError("bambino parziale"); n++;
  System.out.println("BaseKnowledge: "+n+" checks passed");
 }
}
