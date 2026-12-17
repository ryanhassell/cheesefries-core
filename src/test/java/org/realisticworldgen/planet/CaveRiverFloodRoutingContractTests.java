package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Independent contracts for persistence input, event timing, and the named receiver of exported water. */
class CaveRiverFloodRoutingContractTests {
    @Test void invalidPersistedStateAndNonfiniteForcingFailClosed() {
        var reach=reach(control(7,false));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.State(-1));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.State(Double.NaN));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.State(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,
                new CaveRiverFloodRouting.State(reach.capacity()+1),0,20,0,20,1));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,
                new CaveRiverFloodRouting.State(0),0,20,0,20,Double.NaN));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,
                new CaveRiverFloodRouting.State(0),0,20,0,20,-.01));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.Control(
                CaveRiverFloodRouting.ControlKind.HEAD_STEP,0,0,0,7,false,List.of(4,3)),
                "cumulative wetted throat area cannot narrow as the stage rises");
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.Control(
                null,0,0,0,7,false,List.of(1,1)));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.Reach(
                1,7,99,Double.NaN,160,1,0,List.of(1),control(7,false)));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodRouting.Reach(
                1,7,99,0,1,1,0,List.of(Integer.MAX_VALUE,1),
                new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,0,0,0,7,false,List.of(1,1,1))));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.rating(reach,Double.NaN));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.rating(reach,reach.capacity()+1));
    }

    @Test void malformedOrOverflowingTickIntervalsFailBeforeNumericalRouting() {
        var reach=reach(control(7,false));var empty=new CaveRiverFloodRouting.State(0);
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,empty,-1,20,0,20,1));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,empty,0,20,10,5,1));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,empty,0,20,0,-2,1));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodRouting.advance(reach,empty,0,20,
                Long.MAX_VALUE-reach.lagTicks()+1,-1,1));
    }

    @Test void oneAdvanceMatchesExplicitSplitsAtArrivalAndDeparture() {
        var reach=reach(control(7,false));long stormStart=37,stormEnd=311;
        long arrival=stormStart+reach.lagTicks(),departure=stormEnd+reach.lagTicks();
        var whole=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(0),0,900,stormStart,stormEnd,.8);
        var a=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(0),0,arrival,stormStart,stormEnd,.8);
        var b=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(a.storage()),arrival,departure,stormStart,stormEnd,.8);
        var c=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(b.storage()),departure,900,stormStart,stormEnd,.8);
        assertEquals(whole.storage(),c.storage(),1e-9);
        assertEquals(whole.inflow(),a.inflow()+b.inflow()+c.inflow(),1e-9);
        assertEquals(whole.outflow(),a.outflow()+b.outflow()+c.outflow(),1e-9);
        assertEquals(whole.exported(),a.exported()+b.exported()+c.exported(),1e-9);
        assertEquals(0,whole.balanceError(),1e-10);
    }

    @Test void boundedRainCannotNumericallyOvershootCapacityAndControlsNameValidReceivers() {
        assertThrows(IllegalArgumentException.class,()->reach(control(99,false)),
                "an internal control cannot export into an unrelated river");
        var internal=reach(control(7,false));var exterior=reach(control(99,true));
        var bounded=CaveRiverFloodRouting.advance(internal,new CaveRiverFloodRouting.State(0),0,200_000,0,-1,1);
        assertEquals(0,bounded.exported(),1e-9,
                "peak bounded inflow only equals the full-layer rating; export here is an integration overshoot");
        var internalFlood=CaveRiverFloodRouting.advance(internal,new CaveRiverFloodRouting.State(0),0,200_000,0,-1,3);
        var exteriorFlood=CaveRiverFloodRouting.advance(exterior,new CaveRiverFloodRouting.State(0),0,200_000,0,-1,3);
        assertTrue(internalFlood.exported()>0,"forcing above the full-throat rating did not reach its named receiver");
        assertTrue(exteriorFlood.exported()>0,"forcing above the full-throat rating did not leave through the exterior control");
        assertTrue(internalFlood.storage()>=0&&internalFlood.storage()<=internal.capacity());
        assertTrue(exteriorFlood.storage()>=0&&exteriorFlood.storage()<=exterior.capacity());
        assertEquals(internal.riverId(),internal.outlet().receiverRiverId());assertFalse(internal.outlet().exterior());
        assertTrue(exterior.outlet().exterior());
        assertEquals(0,internalFlood.balanceError(),1e-8);assertEquals(0,exteriorFlood.balanceError(),1e-8);
    }

    @Test void ratingIsContinuousAtLayerBoundariesAndImplicitStepSatisfiesItsEquation() {
        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,10,50,20,
                7,false,List.of(4,7,10,12));
        var reach=new CaveRiverFloodRouting.Reach(1,7,99,40,160,120,0,List.of(80,110,150),control);
        double epsilon=1e-7,left=CaveRiverFloodRouting.rating(reach,80-epsilon),right=CaveRiverFloodRouting.rating(reach,80+epsilon);
        assertEquals(left,right,1e-7,"wetted outlet area jumps when an infinitesimal volume enters the next layer");

        double initial=80,dt=20,excessFlow=1.5;
        var result=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(initial),0,(long)dt,0,-1,excessFlow);
        double base=reach.discharge()*CaveRiverFloodRouting.VOLUME_PER_PROXY_TICK;
        double available=initial+base*(1+excessFlow)*dt;
        assertEquals(0,result.exported(),1e-12);
        assertEquals(available,result.storage()+CaveRiverFloodRouting.rating(reach,result.storage())*dt,1e-8,
                "implicit storage does not satisfy S1 + Qout(S1) dt = available water");
    }

    @Test void representablePositiveStorageStaysInItsLayerAndConstantForcingRisesMonotonically() {
        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,10,50,20,
                7,false,List.of(4,7,10,12));
        var reach=new CaveRiverFloodRouting.Reach(1,7,99,40,160,120,0,List.of(80,110,150),control);
        double prior=CaveRiverFloodRouting.rating(reach,0);
        for(double storage:new double[]{Math.ulp(1.0),1e-12,1e-9,1e-6,.01,1,40,79.999999,80,80.000001}) {
            double rating=CaveRiverFloodRouting.rating(reach,storage);
            assertTrue(rating>=prior,"rating fell at storage "+storage);
            prior=rating;
        }
        double storage=0;
        for(long from=0;from<4_000;from+=40) {
            var next=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(storage),from,from+40,0,-1,.75);
            assertTrue(next.storage()+1e-11>=storage,"constant forcing lost storage at tick "+(from+40));
            storage=next.storage();
        }
    }

    private static CaveRiverFloodRouting.Control control(long receiver,boolean exterior) {
        return new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,10,50,20,
                receiver,exterior,List.of(1,1));
    }
    private static CaveRiverFloodRouting.Reach reach(CaveRiverFloodRouting.Control control) {
        return new CaveRiverFloodRouting.Reach(1,7,99,40,160,2400,83,List.of(1),control);
    }
}
