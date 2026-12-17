package org.realisticworldgen.planet;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodRoutingTests {
    private static CaveRiverFloodRouting.Reach reach(){return new CaveRiverFloodRouting.Reach(1,2,99,40,160,120,200,List.of(80,110,150),new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,10,50,20,2,false,List.of(4,7,10,12)));}
    @Test void baselineFlowPassesThroughWithoutInventingStorage(){var r=reach();var s=CaveRiverFloodRouting.advance(r,new CaveRiverFloodRouting.State(0),0,20_000,0,-1,0);assertEquals(0,s.storage());assertEquals(s.inflow(),s.outflow(),1e-9);assertEquals(0,s.exported(),1e-9);assertEquals(0,s.balanceError(),1e-9);}
    @Test void dryRecessionEmptiesTheLastFractionWithoutResidualWetCells() {
        var r=reach();
        var result=CaveRiverFloodRouting.advance(r,new CaveRiverFloodRouting.State(.01),0,4000,0,-1,0);
        assertEquals(0,result.storage());
        assertEquals(.01+result.inflow(),result.outflow(),1e-9);
        assertEquals(0,result.balanceError(),1e-9);
    }
    @Test void stormStorageOutflowAndRecessionConserveEveryBlockVolume(){var r=reach();var wet=CaveRiverFloodRouting.advance(r,new CaveRiverFloodRouting.State(0),0,70_200,0,70_000,1);assertTrue(wet.storage()>0&&wet.storage()<=r.capacity());assertTrue(wet.outflow()>0);assertEquals(0,wet.balanceError(),1e-8);var falling=CaveRiverFloodRouting.advance(r,new CaveRiverFloodRouting.State(wet.storage()),70_200,160_000,0,70_000,1);assertTrue(falling.storage()<wet.storage());assertEquals(0,falling.balanceError(),1e-8);}
    @Test void travelLagRunsFromUpstreamSinkTowardDownstreamControl(){var r=reach();CaveRiverFloodRouting.Result before=CaveRiverFloodRouting.advance(r,new CaveRiverFloodRouting.State(0),0,r.lagTicks(),0,-1,1),after=CaveRiverFloodRouting.advance(r,new CaveRiverFloodRouting.State(0),0,r.lagTicks()+4000,0,-1,1);assertEquals(0,before.storage(),1e-9);assertTrue(after.storage()>0);assertTrue(r.upstreamArc()>r.downstreamArc());}
}
