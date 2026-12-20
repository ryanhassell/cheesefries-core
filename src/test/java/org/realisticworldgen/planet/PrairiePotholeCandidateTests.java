package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrairiePotholeCandidateTests {
    @Test
    void everyBinOfASnappedFieldSurvivesTheCoarseCheck() {
        for(double radius:new double[]{58.5,130,193.125,430}) {
            for(double x:new double[]{-1024.1,-128,-.01,0,127.99,1023.99}) {
                double z=-x-17.4;
                var bins=new PrairiePotholes.CandidateBins();
                bins.add(x,z,radius);
                // Independent reference for the original 128-block field index, including its halo.
                int span=(int)Math.ceil(radius*PrairiePotholes.REACH)+16;
                int cx=(int)Math.floor(x),cz=(int)Math.floor(z);
                for(int bx=-14;bx<=14;bx++) for(int bz=-14;bz<=14;bz++) {
                    boolean expected=bx*128<=cx+span&&bx*128+127>=cx-span
                            &&bz*128<=cz+span&&bz*128+127>=cz-span;
                    assertEquals(expected,bins.overlaps(bx*128,bz*128,bx*128,bz*128));
                }
            }
        }
    }

    @Test
    void laterAttemptsCannotEraseEarlierBinsOrTheChunkHalo() {
        var bins=new PrairiePotholes.CandidateBins();
        assertFalse(bins.overlaps(-100,-100,100,100));
        // Last bit of the negative word and first bit of the positive word.
        bins.add(-100,-100,58.5);
        bins.add(100,100,58.5);
        bins.add(900,900,58.5);
        assertTrue(bins.overlaps(-1,-1,-1,-1));
        assertTrue(bins.overlaps(0,0,0,0));
        assertTrue(bins.overlaps(1023,1023,1023,1023));
        assertFalse(bins.overlaps(1024,1024,1039,1039));
        assertTrue(bins.overlaps(1023,1023,1040,1040));
        assertFalse(bins.overlaps(400,400,415,415));
    }

    @Test
    void allDrawsUseTheSameCellAsTheOrderedWalk() {
        double[] weights={0,.25,.25,.25,.75,1,1};
        for(double w:weights) for(double pick:new double[]{Math.nextDown(w),w,Math.nextUp(w)}) {
            int k=0;
            while(k<weights.length-1&&weights[k]<pick) k++;
            assertEquals(k,PrairiePotholes.drawIndex(weights,pick));
        }
        assertEquals(0,PrairiePotholes.drawIndex(new double[]{1},.5));
    }
}
