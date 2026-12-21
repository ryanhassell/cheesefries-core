package org.realisticworldgen.planet;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import static org.junit.jupiter.api.Assertions.*;

@Isolated
class SpawnRegionTests {
    private static PlanetGrid grid(PlanetConfig.Topology type,int n) {
        return new PlanetGrid(new PlanetConfig(4128,n,8,.7,1,.45,63,type,true));
    }

    private static boolean exhaustive(PlanetGrid g,float[] h,double x,double z,int radius) {
        int side=g.config.side();
        for(int i=0;i<g.count;i++) {
            if(h[i]<=g.config.seaLevel()+4) continue;
            var at=g.block(g.face(i),g.x(i),g.z(i));
            double dx=at[0]-x,dz=at[1]-z;
            if(g.config.topology()==PlanetConfig.Topology.WRAPPED) {
                dx-=side*Math.rint(dx/side);
                dz-=side*Math.rint(dz/side);
            }
            if(dx*dx+dz*dz<=(double)radius*radius) return true;
        }
        return false;
    }

    @Test void clippedSearchMatchesCellCenterScanAcrossSeamsFacesAndOversizedRadii() {
        var random=new SplittableRandom(847);
        for(var type:PlanetConfig.Topology.values()) for(int n:new int[]{32,47}) {
            var g=grid(type,n);
            var p=PlanetProgress.open(g.config,s->{});
            try {
                var h=new float[g.count];
                p.planet(g,h,null,null,null,null,null);
                for(int i=0;i<h.length;i++) h[i]=random.nextInt(73)==0?68:67;
                for(int i=0;i<96;i++) {
                    int cell=random.nextInt(g.count);
                    var at=g.block(g.face(cell),g.x(cell),g.z(cell));
                    double x=at[0]+random.nextDouble(-220,220),z=at[1]+random.nextDouble(-220,220);
                    for(int radius:new int[]{0,65,512,2048,5000})
                        assertEquals(exhaustive(g,h,x,z,radius),p.spawnRegionHasLand(x,z,radius));
                }
            } finally {p.close();}
        }
    }

    @Test void repeatedWrappedPicksAndLiveHeightChangesAgree() {
        var g=grid(PlanetConfig.Topology.WRAPPED,32);
        var p=PlanetProgress.open(g.config,s->{});
        try {
            assertEquals(PlanetProgress.Refusal.NOT_READY,p.canSpawnAt(0,0));
            var h=new float[g.count];
            p.planet(g,h,null,null,null,null,null);
            int i=g.index(0,0,31);
            var at=g.block(0,0,31);
            assertEquals(PlanetProgress.Refusal.OCEAN,p.canSpawnAt(at[0],at[1]));
            h[i]=68;
            for(int k=-3;k<=3;k++) {
                double x=at[0]+k*g.config.side(),z=at[1]-k*g.config.side();
                assertTrue(p.spawnRegionHasLand(x,z,0));
                assertTrue(p.spawnRegionHasLand(x-512,z,512));
                assertFalse(p.spawnRegionHasLand(x-512,z,511));
                assertEquals(PlanetProgress.Refusal.NONE,p.canSpawnAt(x,z));
            }
            h[i]=67;
            assertEquals(PlanetProgress.Refusal.OCEAN,p.canSpawnAt(at[0],at[1]));
        } finally {p.close();}
    }

    @Test void hoverTracksClimateWithoutChangingOtherStages() {
        var g=grid(PlanetConfig.Topology.BOUNDED,32);
        var p=PlanetProgress.open(g.config,s->{});
        try {
            var h=new float[g.count];
            h[g.cellAt(0,0)]=80;
            p.planet(g,h,null,null,null,null,null);
            assertEquals(PlanetProgress.Ground.UNKNOWN,p.site(0,0).ground());
            p.begin(PlanetProgress.Stage.CLIMATE);
            assertEquals(PlanetProgress.Ground.UNKNOWN,p.site(0,0).ground());
            p.finish(PlanetProgress.Stage.CLIMATE);
            assertEquals(PlanetProgress.Ground.PLAINS,p.site(0,0).ground());
            assertEquals(PlanetProgress.Refusal.OUTSIDE_BORDER,p.canSpawnAt(g.config.side(),0));
        } finally {p.close();}
    }
}
