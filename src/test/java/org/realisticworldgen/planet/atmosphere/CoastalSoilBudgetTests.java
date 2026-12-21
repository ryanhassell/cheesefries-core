package org.realisticworldgen.planet.atmosphere;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
class CoastalSoilBudgetTests {
 @Test void nonemptySoilConservesLandWater() {
  for(boolean wrap : new boolean[]{false,true}){
   var model=StepperRuns.model(wrap);
   var atm=AtmosphereStepper.of(model,AtmosTestPlanets.SEED,1);
   var st=atm.statics();
   var state=atm.climatology(0,0);
   var grid=st.grid();
   for(int a=0;a<grid.count();a++) {
    state.soil[a]=st.landFrac(a)==0?0:(a%2==0?150f:75f);
    state.c[a]=10;
   }
   double area=grid.areaBlocks2();
   double px=model.config.cellWidth();
   int coast=0;
   double flow=0;
   for(int i=0;i<36;i++){
    double before=WaterBudget.soilStore(state,st,area);
    var r=atm.step(state,new StepInput(state.step,100,state.step*100,List.of()));
    assertFalse(r.rejected());assertEquals(0,r.sanitized());
    var ledger=atm.budget();
    var precip=r.precip();
    double land=0;
    for(int j=0;j<precip.cells().length;j++){
     int m=precip.cells()[j];
     if(model.height(m)<=st.seaLevel()) continue;
     double vol=(precip.liquid()[j]+precip.solid()[j])*px*px;
     if(vol>0 && st.landFrac(grid.atmosOfModel(m))<1) coast++;
     land+=vol;
    }
    state=r.next();
    double after=WaterBudget.soilStore(state,st,area);
    double evap=ledger.get(WaterBudget.Term.SOIL_ET), runoff=ledger.get(WaterBudget.Term.SOIL_RUNOFF);
    flow+=runoff;
    assertEquals(land,ledger.get(WaterBudget.Term.SOIL_RAIN),Math.max(1,land)*1e-9);
    assertEquals(before+land-evap-runoff+ledger.get(WaterBudget.Term.SOIL_ROUNDING),after,Math.max(before,1)*1e-10);
   }
   System.out.println("COASTAL_WATER wrapped="+wrap+" deposits="+coast+" runoff="+flow);
   assertTrue(coast>0&&flow>0);
  }
 }
}
