package org.realisticworldgen.planet;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SabkhaClimateTests {
    // The independent single-field passes used before sharing the grid lookups.
    private static float[] reference(PlanetGrid grid,float[] field,int radius,boolean alongX) {
        float[] out=new float[grid.count];
        for(int i=0;i<grid.count;i++) {
            double sum=0;
            for(int d=-radius;d<=radius;d++)
                sum+=field[alongX?grid.neighbor(i,d,0):grid.neighbor(i,0,d)];
            out[i]=(float)(sum/(2*radius+1));
        }
        return out;
    }

    private static void compare(PlanetGrid grid,long seed,int radius) {
        var rng=new SplittableRandom(seed);
        var fields=new float[3][grid.count];
        for(int i=0;i<grid.count;i++) {
            float weight=rng.nextDouble()<.7?.02f:1;
            fields[0][i]=weight;
            fields[1][i]=weight*rng.nextFloat();
            fields[2][i]=weight*(2*rng.nextFloat()-1);
        }
        var expected=new float[3][];
        for(int f=0;f<3;f++) expected[f]=reference(grid,reference(grid,fields[f],radius,true),radius,false);
        Sabkhas.blurClimate(grid,fields[0],fields[1],fields[2],radius);
        for(int f=0;f<3;f++) for(int i=0;i<grid.count;i++) {
            if(Float.floatToRawIntBits(expected[f][i])!=Float.floatToRawIntBits(fields[f][i]))
                fail(grid.config.topology()+" radius "+radius+" field "+f+" cell "+i);
        }
    }

    @Test void sharedTapsKeepBothRoundingStepsAtEdgesAndCorners() {
        for(var topology:PlanetConfig.Topology.values()) {
            var grid=new PlanetGrid(new PlanetConfig(4096,32,16,.7,1,.45,63,topology,true));
            for(int radius:new int[]{1,2,5,24}) compare(grid,847L+radius,radius);
        }
    }

    @Test void switchingPlanetsKeepsEachCoastAndItsOriginalField() {
        var small=new PlanetModel(-848,new PlanetConfig(4096,32,16,.90,.25,.45,96,PlanetConfig.Topology.BOUNDED,true));
        var large=new PlanetModel(847,new PlanetConfig(8192,40,16,.90,.25,.45,96,PlanetConfig.Topology.WRAPPED,true));
        var a=Sabkhas.of(small);
        double inland=a.inland(-2048,2047);
        var b=Sabkhas.of(large);
        assertNotSame(a,b);
        assertEquals(b.inland(-4096,-4096),b.inland(4096,4096));
        for(int i=0;i<8;i++) {
            assertSame(a,Sabkhas.of(small));
            assertEquals(inland,a.inland(-2048,2047));
            assertSame(b,Sabkhas.of(large));
        }
    }
}
