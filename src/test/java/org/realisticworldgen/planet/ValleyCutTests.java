package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ValleyCutTests {
    record Terrain(Orogens mountains, boolean[] traced, Drainage rivers) {}

    // Short chains on both edges of a small ridge, with the same cell size as Medium.
    static Terrain ridge(PlanetConfig.Topology topology, long seed, int side) {
        var grid=new PlanetGrid(new PlanetConfig(side,32,8,.70,1,.45,63,topology,true));
        int n=grid.count;
        float[] height=new float[n],rain=new float[n],uplift=new float[n],crust=new float[n];
        for(int i=0;i<n;i++) {
            int x=grid.x(i),z=grid.z(i);
            height[i]=x==1?62:72+3*Math.floorMod(x-1,32)+z%3;
            rain[i]=.75f;
            crust[i]=.9f;
            uplift[i]=Math.max(0,220-4*(x-16)*(x-16));
        }
        Drainage rivers=new Drainage(grid,height,rain,63);
        boolean[] traced=new boolean[n];
        for(int i=0;i<n;i++) {
            int to=rivers.downstream[i];
            traced[i]=to>=0&&grid.face(i)==grid.face(to)&&grid.z(i)%7==0;
            if(traced[i]) rivers.accumulation[i]=200+(32-grid.x(i))*20;
        }
        return new Terrain(new Orogens(seed,grid,uplift,crust),traced,rivers);
    }

    private static double[] samples(Orogens mountains,int faces) {
        double[] output=new double[faces*32*32*11],terms=new double[10];
        int k=0;
        for(int face=0;face<faces;face++) for(int z=0;z<32;z++) for(int x=0;x<32;x++) {
            double u=x==0?-1:x==31?1:(x+.375)/16-1;
            double v=z==0?-1:z==31?1:(z+.625)/16-1;
            Arrays.fill(terms,0);
            output[k++]=mountains.relief(face,u,v,.85,180,.8,.7,.6,terms);
            for(double term:terms) output[k++]=term;
        }
        return output;
    }

    @Test void reachBoundCoversTheRoundedSegmentsAtLargeCoordinates() {
        // A second curve in the packed arrays. Use valleyLine's float deltas, including in 3D.
        float[] x=new float[18],y=new float[18],z=new float[18];
        for(int j=0;j<=8;j++) {
            x[9+j]=(float)(1048576-153.15*j);
            y[9+j]=(float)(-340000+6.3*j*j);
            z[9+j]=(float)(95000+124.75*j);
        }
        double reach=1.05*1024;
        float limit=Orogens.cutLimitSquared(x,y,z,9,1024);
        assertTrue(limit<3000*3000);
        for(int i=9;i<17;i++) for(int step=0;step<=16;step++) {
            double t=step/16.;
            double dx=x[i]+t*(x[i+1]-x[i])-x[13];
            double dy=y[i]+t*(y[i+1]-y[i])-y[13];
            double dz=z[i]+t*(z[i+1]-z[i])-z[13];
            double farthest=Math.sqrt(dx*dx+dy*dy+dz*dz)+reach;
            assertTrue(farthest*farthest<=limit);
        }
    }

    @Test void cutAndAllReliefTermsAgreeWithFullScanIncludingEdges() throws ReflectiveOperationException {
        var limits=Orogens.class.getDeclaredField("curveLimitSquared");
        limits.setAccessible(true);
        for(var topology:PlanetConfig.Topology.values()) {
            int faces=topology==PlanetConfig.Topology.CUBE?6:1;
            Terrain terrain=ridge(topology,847,4096);
            var mountains=terrain.mountains();
            double[] unbound=samples(mountains,faces);
            mountains.bindChannels(terrain.traced(),terrain.rivers());
            double[] filtered=samples(mountains,faces);
            assertFalse(Arrays.equals(unbound,filtered),topology.name());
            // Disable only the coarse distance rejection on this private fixture.
            Arrays.fill((float[])limits.get(mountains),Float.POSITIVE_INFINITY);
            assertArrayEquals(samples(mountains,faces),filtered,topology.name());
            mountains.bindChannels(new boolean[terrain.traced().length],terrain.rivers());
            assertEquals(0,((float[])limits.get(mountains)).length);
            assertArrayEquals(unbound,samples(mountains,faces),topology.name());
        }
    }
}
