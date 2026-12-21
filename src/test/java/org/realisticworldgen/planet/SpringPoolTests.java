package org.realisticworldgen.planet;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpringPoolTests {
    private static final long SEED=-8017371772679740918L;

    @Test void reportedCenterAndNearbyRollsAreThinnedBeforeTerrainReads() {
        var grid=new PlanetGrid(PlanetConfig.Size.MEDIUM.config());
        assertNull(SubBiomes.springCandidate(SEED,grid,16864,11824));
        int old=0,kept=0;
        for(int j=-32;j<32;j++) for(int i=-32;i<32;i++) {
            int x=16864+16*i,z=11824+16*j;
            int cx=x+6+(int)(SubBiomes.roll(SEED,x,z,0x61A2L)*4);
            int cz=z+6+(int)(SubBiomes.roll(SEED,x,z,0x61A3L)*4);
            if(SubBiomes.roll(SEED,cx,cz,0x5F21A6L)<=.18) old++;
            var pool=SubBiomes.springCandidate(SEED,grid,x,z);
            if(pool==null) continue;
            kept++;
            assertEquals(cx,pool.x);
            assertEquals(cz,pool.z);
            for(int b=-32;b<=32;b+=16) for(int a=-32;a<=32;a+=16) {
                if(a==0&&b==0) continue;
                var other=SubBiomes.springCandidate(SEED,grid,x+a,z+b);
                if(other!=null) assertTrue(Math.hypot(pool.x-other.x,pool.z-other.z)>=40);
            }
        }
        assertTrue(kept>old/10&&kept<old/3);
    }

    @Test void wrappedSeamRepeatsThePoolAndRespectsSpacing() {
        var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        int seen=0;
        for(int z=-2048;z<2048;z+=16) {
            var left=SubBiomes.springCandidate(SEED,grid,-2048,z);
            var right=SubBiomes.springCandidate(SEED,grid,2048,z);
            if(left==null) {assertNull(right);continue;}
            seen++;
            assertEquals(left.x+4096,right.x);
            assertEquals(left.z,right.z);
            for(int x=-5;x<=5;x++) for(int dz=-5;dz<=5;dz++) {
                assertEquals(left.springWater(x,dz),right.springWater(x,dz));
                assertEquals(left.springTop(100,x,dz),right.springTop(100,x,dz));
            }
            for(int i=1;i<=2;i++) for(int j=-2;j<=2;j++) {
                var p=SubBiomes.springCandidate(SEED,grid,2048-i*16,z+j*16);
                if(p!=null) assertTrue(Math.hypot(right.x-p.x,right.z-p.z)>=40);
            }
        }
        assertTrue(seen>0);
    }

    @Test void connectedIrregularPoolsHaveAnUnbrokenBank() {
        var shapes=new HashSet<String>();
        for(int n=0;n<512;n++) {
            var pool=new SubBiomes.SpringPool(SEED+n,16872,11833);
            var again=new SubBiomes.SpringPool(SEED+n,16872,11833);
            var shape=new StringBuilder();
            int wet=0,minX=0,maxX=0,minZ=0,maxZ=0;
            assertTrue(pool.springWater(0,0));
            for(int z=-5;z<=5;z++) for(int x=-5;x<=5;x++) {
                boolean water=pool.springWater(x,z);
                assertEquals(water,again.springWater(x,z));
                shape.append(water?'~':'.');
                if(!water) continue;
                minX=Math.min(minX,x);maxX=Math.max(maxX,x);
                minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);
                wet++;
                assertEquals(101,pool.springTop(100,x,z));
                for(int d:new int[]{-1,1}) {
                    assertTrue(pool.contains(x+d,z)&&pool.springTop(100,x+d,z)>=101);
                    assertTrue(pool.contains(x,z+d)&&pool.springTop(100,x,z+d)>=101);
                }
            }
            assertTrue(wet>4&&wet<(maxX-minX+1)*(maxZ-minZ+1));
            assertEquals(wet,flood(pool,new boolean[121],0,0,true));
            assertEquals(121-wet,flood(pool,new boolean[121],-5,-5,false));
            shapes.add(shape.toString());
        }
        assertTrue(shapes.size()>350);
    }

    private static int flood(SubBiomes.SpringPool pool,boolean[] seen,int x,int z,boolean water) {
        if(Math.abs(x)>5||Math.abs(z)>5||pool.springWater(x,z)!=water) return 0;
        int index=(z+5)*11+x+5;
        if(seen[index]) return 0;
        seen[index]=true;
        return 1+flood(pool,seen,x-1,z,water)+flood(pool,seen,x+1,z,water)
                +flood(pool,seen,x,z-1,water)+flood(pool,seen,x,z+1,water);
    }
}
