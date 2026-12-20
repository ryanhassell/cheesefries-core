package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class CoastalUpwellingTests {
    private static PlanetGrid grid(PlanetConfig.Topology topology) {
        return new PlanetGrid(new PlanetConfig(4096,32,16,.7,1,.45,63,topology,true));
    }

    @Test
    void oneHeightReadPerCellPreservesTheOriginalFloatPercentile() {
        for(var topology:PlanetConfig.Topology.values()) {
            var grid=grid(topology);
            var heights=new float[grid.count];
            var up=new double[grid.count];
            for(int i=0;i<grid.count;i++) {
                heights[i]=grid.x(i)<8||grid.z(i)>23?75:63;
                up[i]=i%13==0?Double.NaN:Noise.unit(847L^i)-.25;
            }
            int[] near=OceanFloor.shoreDistance(grid,heights,63,KelpForests.COAST_CELLS+1);
            var positive=new ArrayList<Float>();
            for(int i=0;i<grid.count;i++) {
                if(heights[i]<=63&&near[i]<=KelpForests.COAST_CELLS&&up[i]>0) positive.add((float)up[i]);
            }
            Collections.sort(positive);
            double expected=positive.get((int)Math.floor(.9*positive.size()));
            int[] reads=new int[grid.count];
            double actual=KelpForests.measureScale(grid,63,i->{reads[i]++;return heights[i];},i->{
                assertTrue(heights[i]<=63&&near[i]<=KelpForests.COAST_CELLS);
                return up[i];
            });
            assertEquals(expected,actual);
            for(int n:reads) assertEquals(1,n);
        }
    }

    @Test
    void noCoastNeverReadsUpwellingAndUsesTheNeutralScale() {
        var grid=grid(PlanetConfig.Topology.WRAPPED);
        for(int height:new int[]{42,88}) {
            assertEquals(1,KelpForests.measureScale(grid,63,i->height,i->fail("no coastal cells")));
        }
    }

    @Test
    void weakPositiveSamplesAndNoPositiveSamplesHaveDistinctFallbacks() {
        var grid=grid(PlanetConfig.Topology.BOUNDED);
        assertEquals(1e-4,KelpForests.measureScale(grid,63,i->i==0?70:55,i->1e-7));
        assertEquals(1,KelpForests.measureScale(grid,63,i->i==0?70:55,i->-1));
    }
}
