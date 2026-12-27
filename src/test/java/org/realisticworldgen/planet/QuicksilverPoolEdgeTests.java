package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.QuicksilverDress.*;

class QuicksilverPoolEdgeTests {
    // Small 847 region 8. Keep the sampled two quart heights, the real roll and
    // a full horizontal weight. Use an enclosed test hollow, not a generated pool.
    private static final int X=-5680,Y=126,Z=3984;
    private static final long SEED=-4804359752025473048L;
    private final QuicksilverDress dress=new QuicksilverDress(SEED,1.136054,.8);

    private static byte hollow(int x,int y,int z) {
        return (x==X+3||x==X+4)&&z==Z+5&&(y==Y||y==Y+1)?AIR:ROCK;
    }

    @Test void theSecondSourceCanFallOutsideAllSixteenPassingSamples() {
        var flat=QuicksilverRegions.fixture(X,Z,382,1.136054,.8,SEED,220);
        var edge=new QuicksilverRegions(flat.regions(),(x,z)->z==Z+4&&x==X+4?242.833313690:
                z==Z+4&&x==X?240.171946820:220);
        assertTrue(neighbourhoodHolds(edge,X,Z,Y));
        assertEquals(.818896890,edge.membership(X+3,Y,Z+5),1e-8);
        assertEquals(.346014085,edge.membership(X+4,Y,Z+5),1e-8);
        assertFalse(edge.claims(X+6,Y,Z+6));
        for(var r:new QuicksilverRegions[]{flat,edge}) {
            var pools=dress.pools(QuicksilverPoolEdgeTests::hollow,X,Z,Y,Y,
                    (x,y,z)->fade(r.membership(x,y,z)),y->neighbourhoodHolds(r,X,Z,y),DAM_SWITCH);
            assertEquals(r==flat?1:0,pools.size());
        }
    }

    @Test void rimAndDamMustMeetTheSameInclusiveCutoff() {
        for(boolean gap:new boolean[]{false,true}) {
            Cells room=(x,y,z)->gap&&x==X+5&&z==Z+5&&y==Y?AIR:hollow(x,y,z);
            for(double m:new double[]{.699,.70}) {
                var pools=dress.pools(room,X,Z,Y,Y,(x,y,z)->x==X+5&&z==Z+5?fade(m):1,y->true,true);
                if(m<.70)assertTrue(pools.isEmpty());
                else {
                    assertEquals(1,pools.size());
                    assertEquals(2,pools.getFirst().cells().size());
                    assertEquals(gap?1:0,pools.getFirst().dams().size());
                }
            }
        }
    }

    @Test void rejectedNeighbourhoodStopsBeforeCheckingTheFootprint() {
        var calls=new int[1];
        assertTrue(dress.pools(QuicksilverPoolEdgeTests::hollow,X,Z,Y,Y,
                (x,y,z)->{calls[0]++;return 1;},y->false,true).isEmpty());
        assertEquals(1,calls[0]);
    }
}
