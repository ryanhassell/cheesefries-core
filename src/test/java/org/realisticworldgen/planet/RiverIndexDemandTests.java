package org.realisticworldgen.planet;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverIndexDemandTests {
    @SuppressWarnings("unchecked")
    private static Map<Long,CompletableFuture<?>> cache(CaveRivers r,String name) throws Exception {
        var f=CaveRivers.class.getDeclaredField(name);
        f.setAccessible(true);
        return (Map<Long,CompletableFuture<?>>)f.get(r);
    }

    private static void square(Set<Long> keys,int cx,int cz,int radius) {
        for(int z=cz-radius;z<=cz+radius;z++)for(int x=cx-radius;x<=cx+radius;x++)
            keys.add((long)x<<21|z);
    }

    @Test void adjacentEmptyColumnsSkipTheOuterHaloWithoutCertifyingAnOwner() throws Exception {
        var m=new PlanetModel(847,new PlanetConfig(10240,32,8,.9,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true,.25,.75));
        var r=m.caveRivers();
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{barrier.await();return r.column(-512,-512);});
            var b=pool.submit(()->{barrier.await();return r.mayHaveHabitat(512,-512);});
            assertNull(a.get());
            assertFalse(b.get());
        }
        var expected=new HashSet<Long>();
        square(expected,4,4,CaveRivers.INDEX_TILES);
        square(expected,5,4,CaveRivers.INDEX_TILES);
        var raw=cache(r,"raw");
        assertEquals(expected,raw.keySet());
        assertTrue(cache(r,"built").isEmpty());
        // Explicit inventory must still prepare its entire halo before neighbours
        // may use that owner's successful future as a coverage certificate.
        assertTrue(r.tileRivers(0,4,4).isEmpty());
        square(expected,4,4,3);
        assertEquals(expected,raw.keySet());
        assertTrue(raw.values().stream().allMatch(f->f.state()==CompletableFuture.State.SUCCESS));
    }
}
