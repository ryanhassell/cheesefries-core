package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PatternedGroundLookupTests {
    @Test void aRingStopsOnlyOnceEveryCompletionGivesTheSameDecision() {
        for(int mask=0;mask<256;mask++) {
            int good=0,reads=0;
            for(int a=0;a<8;a++) {
                if(PatternedGround.ringDecided(good,8-a,5)) continue;
                reads++;
                if((mask&(1<<a))!=0) good++;
            }
            assertEquals(Integer.bitCount(mask)>=8*.6,good>=5);
            if(mask==0) assertEquals(4,reads);
            if(mask==255) assertEquals(5,reads);
        }
        assertFalse(PatternedGround.ringDecided(4,1,5));
    }

    @Test void rejectedCentreAndOpenRingsPreserveTheSeededField() {
        var p=new PlanetModel(0L,new PlanetConfig(4096,32,16,.55,.65,.35,63,PlanetConfig.Topology.BOUNDED,true));
        var columns=p.columnCache();
        long start=columns.misses()+columns.hits();
        var pg=PatternedGround.of(p);
        long reads=columns.misses()+columns.hits()-start;
        assertEquals(1,pg.fields().size());
        var f=pg.fields().getFirst();
        assertEquals(-84.5,f.x());
        assertEquals(-1535.5,f.z());
        assertEquals(-8016739013421493611L,f.seed());
        // One rejected centre, then nine slope samples and five dry points on each ring.
        if(ColumnCache.statsEnabled()) assertEquals(20,reads);
    }
}
