package org.realisticworldgen.planet;

import java.lang.management.ManagementFactory;
import java.util.concurrent.FutureTask;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverHabitatDemandTests {
    @Test void emptyAreaAvoidsAllFeatureLocksOnColdAndAdjacentChunkQueries() throws Exception {
        var m=new PlanetModel(847,new PlanetConfig(10240,32,8,.9,1,.45,63,PlanetConfig.Topology.BOUNDED,true,.25,.75));
        var habitats=RiverCaveHabitats.of(m);
        Object[] monitors={RiverEntrenchedMeanders.of(m),RiverSumpAirBells.of(m),
                RiverCaveCascades.of(m),RiverCaveFeatures.of(m)};
        var threads=ManagementFactory.getThreadMXBean();
        for(int i=0;i<monitors.length;i++) {
            int x=-512+16*i;
            var result=new FutureTask<>(()->habitats.at(x,34,-512));
            var worker=Thread.ofPlatform().unstarted(result);
            boolean blocked=false;
            synchronized(monitors[i]) {
                worker.start();
                while(!result.isDone()) {
                    var info=threads.getThreadInfo(worker.threadId());
                    if(info!=null&&info.getThreadState()==Thread.State.BLOCKED
                            &&info.getLockOwnerId()==Thread.currentThread().threadId()) {
                        blocked=true;
                        break;
                    }
                    Thread.yield();
                }
            }
            worker.join();
            assertFalse(result.get().present());
            assertFalse(blocked,monitors[i].getClass().getSimpleName());
        }
        assertEquals(0,RiverCaveFeatures.of(m).stats().ownerTiles());
    }

    @Test void adjacentOwnerStillCountsWhenNoSegmentProjectsIntoTheQueryTile() {
        var m=new PlanetModel(847,new PlanetConfig(12288,64,16,.52,1.15,.45,63,
                PlanetConfig.Topology.BOUNDED,true,2.5,.75));
        var rivers=m.caveRivers();
        var course=rivers.tileRivers(0,6,1).getFirst();
        // Tile (4,0) is two owners west of this river. A blank projected
        // index is insufficient to rule out an extended feature.
        assertTrue(rivers.mayHaveHabitat(-1536,-5632));
        // Empty tile (3,5) shares slot 4 with (4,0). Replacing either result
        // must leave the other tile's answer intact.
        assertFalse(rivers.mayHaveHabitat(-2560,-512));
        assertTrue(rivers.mayHaveHabitat(-1536,-5632));
        assertFalse(rivers.mayHaveHabitat(-2560,-512));
        var habitats=RiverCaveHabitats.of(m);
        boolean found=false;
        for(int i=0;i<course.vertices();i++) {
            int x=(int)Math.floor(course.x(i))-6144,z=(int)Math.floor(course.z(i))-6144;
            if(habitats.at(x,course.level(i),z).present()) {found=true;break;}
        }
        assertTrue(found);
    }
}
