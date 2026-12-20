package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoastalShelfTests {
    private static final int SEA=63;
    // A 48-cell patch at the LARGE preset's exact cell width. Inland to the west,
    // open sea to the east. Only these input fields are prescribed.
    private static class Coast {
        final PlanetConfig config=new PlanetConfig(16384,48,8,.7,1,.45,SEA,PlanetConfig.Topology.BOUNDED,true);
        final PlanetGrid grid=new PlanetGrid(config);
        final float[] h=new float[grid.count];
        final OceanFloor floor;
        final ShoreForms forms;
        Coast(long seed,double slope) {
            int n=grid.count;
            float[] crust=new float[n],age=new float[n],zero=new float[n],temperature=new float[n];
            byte[] boundary=new byte[n];
            Arrays.fill(crust,.8f);
            Arrays.fill(age,.3f);
            Arrays.fill(temperature,.2f);
            Arrays.fill(boundary,(byte)PlateSystem.Boundary.PASSIVE.ordinal());
            for(int i=0;i<n;i++)h[i]=(float)Math.clamp(SEA+(23.3-grid.x(i))*slope,-100,145);
            var plates=new PlateSystem(seed,config);
            var currents=new OceanCirculation(seed,grid,h);
            var drainage=new Drainage(grid,h,zero,SEA);
            var lakes=new LakeGraph(grid,h,drainage,SEA);
            var strength=new RockStrength(seed,grid,crust,age,zero,boundary);
            var geology=new Geology(seed,grid,h,crust,age,zero,boundary,zero,temperature,drainage,strength);
            var rivers=new RiverNetwork(seed,grid,drainage,lakes,geology,temperature,zero,zero,age,boundary,
                    (f,u,v)->grid.interpolateCubic(h,f,u,v));
            floor=new OceanFloor(seed,grid,plates,h,crust,age,boundary,temperature,currents,drainage,rivers,zero);
            var deltas=new Deltas(seed,grid,drainage,rivers,lakes,h,this::surface);
            var landmarks=new Landmarks(seed,grid,drainage,lakes,geology,rivers,floor,h,zero,zero,crust,age,zero,null);
            forms=new ShoreForms(seed,grid,plates,h,Coasts.exposure(grid,h),temperature,currents,geology,drainage,
                    rivers,deltas,floor,landmarks);
        }
        double surface(int face,double u,double v) {
            double macro=grid.interpolateCubic(h,face,u,v);
            return macro+floor.relief(face,u,v,macro);
        }
        double bed(double x,double z) {
            return surface(0,2*(x+.5)/grid.n-1,2*(z+.5)/grid.n-1);
        }
    }

    @Test void aStraightShorePropagatesAcrossTheShelfAtLargeCellWidth() {
        var c=new Coast(847,32);
        var g=c.grid;
        assertEquals(PlanetConfig.Size.LARGE.config().cellWidth(),c.config.cellWidth());
        // The waterline is 0.3 cells past x=23. Bisection resolves it within 1/1024 cell.
        for(int x=24;x<=33;x++) {
            int i=g.index(0,x,24);
            assertEquals((x-23.3)*c.config.cellWidth(),c.floor.offshoreBlocks(0,g.u(i),g.v(i)),
                    c.config.cellWidth()/1024,"shore distance at x="+x);
        }
        assertTrue(SEA-c.bed(23.3+300/c.config.cellWidth(),24)<14);
    }
}
