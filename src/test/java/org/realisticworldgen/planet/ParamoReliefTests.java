package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParamoReliefTests {
    @Test
    void everyFaceAndCornerKeepTheJointOffsetOfTheOriginalStencil() {
        for(var topology:PlanetConfig.Topology.values()) {
            compare(topology,32);
            compare(topology,53);
        }
    }

    @Test
    void integerDivisionOfTheReachKeepsItsOriginalSpacing() {
        compare(PlanetConfig.Topology.BOUNDED,121); // reach 3, repeated offsets
        compare(PlanetConfig.Topology.WRAPPED,201); // reach 5, nonuniform offsets
    }

    private static void compare(PlanetConfig.Topology topology,int n) {
        var grid=new PlanetGrid(new PlanetConfig(8192,n,16,.7,1,.45,63,topology,true));
        float[] heights=new float[grid.count],foot=new float[grid.count],crest=new float[grid.count];
        for(int i=0;i<grid.count;i++) {
            heights[i]=(float)(Noise.unit(847L^i)*400-20);
            if(grid.x(i)<n/4&&grid.z(i)<n/4) heights[i]=-12;
        }
        int[] reads={0};
        Paramos.mountainBounds(grid,i->{reads[0]++;return heights[i];},foot,crest);
        int reach=Paramos.reach(grid);
        for(int i=0;i<grid.count;i++) {
            float lo=Float.MAX_VALUE,hi=-Float.MAX_VALUE;
            for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++) {
                float h=heights[grid.neighbor(i,dx*reach/4,dz*reach/4)];
                lo=Math.min(lo,h);hi=Math.max(hi,h);
            }
            assertEquals(Math.max(lo,63),foot[i]);
            assertEquals(hi,crest[i]);
        }
        assertTrue(reads[0]<12*grid.count,"should reuse horizontal extrema");
    }
}
