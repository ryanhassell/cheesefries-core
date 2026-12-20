package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeltaSetupTests {
    // A one-cell lake behind a sill, with two prescribed tributaries at the corner.
    static Deltas lake(PlanetGrid grid,RiverNetwork.Terrain terrain) {
        int n=grid.count,pond=grid.index(0,0,0);
        float[] h=new float[n],crust=new float[n],age=new float[n],zero=new float[n],temp=new float[n];
        byte[] boundary=new byte[n];
        Arrays.fill(crust,.8f);
        Arrays.fill(age,.3f);
        Arrays.fill(temp,.2f);
        Arrays.fill(boundary,(byte)PlateSystem.Boundary.PASSIVE.ordinal());
        Arrays.fill(h,62);
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) h[grid.neighbor(pond,dx,dz)]=83;
        h[grid.neighbor(pond,1,1)]=80;
        h[pond]=68;
        var drainage=new Drainage(grid,h,zero,63);
        for(int from:new int[]{grid.neighbor(pond,1,0),grid.neighbor(pond,0,1)}) {
            drainage.downstream[from]=pond;
            drainage.accumulation[from]=50;
        }
        var lakes=new LakeGraph(grid,h,drainage,63);
        var strength=new RockStrength(847,grid,crust,age,zero,boundary);
        var geology=new Geology(847,grid,h,crust,age,zero,boundary,zero,temp,drainage,strength);
        var rivers=new RiverNetwork(847,grid,drainage,lakes,geology,temp,zero,zero,age,boundary,
                (face,u,v)->grid.interpolateCubic(h,face,u,v));
        return new Deltas(847,grid,drainage,rivers,lakes,h,terrain);
    }

    @Test void openWaterNeedsNoCentreProbeBeforeTheMinimumRun() {
        var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        int[] centre={0};
        var deltas=lake(grid,(face,u,v)->{
            if(u==grid.u(0)&&v==grid.v(0)) centre[0]++;
            return 80; // At the waterline. The first twelve cells already saturate openness.
        });
        assertEquals(2,deltas.count());
        assertEquals(0,centre[0]);
    }

    @Test void eachMouthContributesOnceEvenWhenItsStampFoldsOntoItself() {
        for(var topology:PlanetConfig.Topology.values()) {
            var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.7,1,.45,63,topology,true));
            int[] probes={0};
            var deltas=lake(grid,(face,u,v)->{probes[0]++;return 79;});
            assertEquals(2,deltas.count(),topology.name());
            assertTrue(deltas.deltas().stream().allMatch(d->d.inland()&&!d.starved()&&d.level()==80),
                    topology+" "+deltas.deltas());
            probes[0]=0;
            assertNotNull(deltas.place(0,0,0));
            assertTrue(Double.isFinite(deltas.surface(0,0,0,68,63)));
            assertEquals(2,probes[0],topology.name());
        }
    }
}
