package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.LandBoulders.*;

class LandBoulderSearchTests {
    @Test void anAlignedChunkAsksOnlyThreeCellsPerAxis() {
        int m=searchMargin(1);
        for(int x=-128;x<=128;x+=16)
            assertEquals(3,Math.floorDiv(x+15+m,CELL)-Math.floorDiv(x-m,CELL)+1);
        assertEquals(REACH,searchMargin(1.5));
    }

    @Test void evenTheOutermostMemberCanBeFoundAtEitherBoxEdge() {
        int m=searchMargin(1);
        for(int side:new int[]{16384,65536,1048576}) for(int shift:new int[]{-side,0,side})
            for(int cell:new int[]{-side/(2*CELL),-1,0,side/(2*CELL)-1}) {
                int origin=cell*CELL,raw=cell+shift/CELL;
                for(double site:new double[]{origin,Math.nextDown((double)origin+CELL),origin+CELL})
                    for(double offset:new double[]{-SPREAD,0,SPREAD}) {
                        int centre=(int)Math.floor(site+offset)+shift;
                        for(int x:new int[]{centre-half(MAX_WIDTH),centre+half(MAX_WIDTH)-1}) {
                            assertTrue(Math.floorDiv(x-m,CELL)<=raw);
                            assertTrue(Math.floorDiv(x+m,CELL)>=raw);
                        }
                    }
            }
    }
}
