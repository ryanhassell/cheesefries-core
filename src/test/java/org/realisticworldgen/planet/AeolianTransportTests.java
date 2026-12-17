package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AeolianTransportTests {
    private static final AeolianTransport.Policy P=AeolianTransport.Policy.bounded();
    @Test void noSedimentSupplyMeansNoTransport(){var r=AeolianTransport.step(P,1,1,List.of(cell(0,0,0)),18,0);assertEquals(0,r.entrainedKg());assertEquals(0,r.closureErrorKg());}
    @Test void wetSurfaceRaisesThresholdAndPreventsLift(){var dry=AeolianTransport.step(P,1,1,List.of(cell(10,0,0)),12,0);var wet=AeolianTransport.step(P,1,1,List.of(cell(10,0,10)),12,0);assertTrue(dry.entrainedKg()>0);assertEquals(0,wet.entrainedKg());}
    @Test void strongWindMovesDrySupplyDownwindAndConservesMass(){var cells=List.of(cell(10,0,0),cell(0,0,0),cell(0,0,0));var r=AeolianTransport.step(P,3,1,cells,18,0);assertTrue(r.cells().get(1).looseKg()+r.cells().get(1).airborneKg()>0);assertEquals(10,total(r),1e-12);assertEquals(0,r.closureErrorKg(),1e-12);}
    @Test void boundaryCannotLeakAirborneMass(){var r=AeolianTransport.step(P,1,1,List.of(cell(2,3,0)),25,0);assertEquals(5,total(r),1e-12);assertEquals(0,r.cells().get(0).airborneKg());}
    @Test void rejectsNonFinitePolicyAndOverflowedShape(){assertThrows(IllegalArgumentException.class,()->new AeolianTransport.Policy(7,Double.NaN,.25,10));assertThrows(IllegalArgumentException.class,()->new AeolianTransport.Policy(7,20,Double.NaN,10));assertThrows(IllegalArgumentException.class,()->AeolianTransport.step(P,Integer.MAX_VALUE,2,List.of(cell(1,0,0)),1,0));}
    private static AeolianTransport.Cell cell(double loose,double air,double water){return new AeolianTransport.Cell(loose,air,1,water,10);}
    private static double total(AeolianTransport.Result r){return r.cells().stream().mapToDouble(c->c.looseKg()+c.airborneKg()).sum();}
}
