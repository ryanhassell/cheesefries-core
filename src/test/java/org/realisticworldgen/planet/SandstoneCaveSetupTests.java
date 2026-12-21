package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class SandstoneCaveSetupTests {
    private static PlanetModel model(PlanetConfig.Topology topology) {
        return new PlanetModel(-8017371772679740918L,new PlanetConfig(4096,32,16,.60,1,.45,63,topology,true));
    }

    @Test void allNineteenWeakBedsMissTheDrawWithoutLoadingTerrain() {
        var m=model(PlanetConfig.Topology.WRAPPED);
        WaterTable.of(m);
        long tiles=m.fineErosion().tilesComputed();
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses();
        assertTrue(SandstoneCaves.of(m).bodies().isEmpty());
        assertEquals(tiles,m.fineErosion().tilesComputed());
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());
    }

    @Test void concurrentFirstReadersShareTheThreeSurvivingColumnChecks() throws Exception {
        var m=model(PlanetConfig.Topology.BOUNDED);
        WaterTable.of(m);
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses();
        var start=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var other=pool.submit(()->{start.await();return SandstoneCaves.of(m);});
            start.await();
            var caves=SandstoneCaves.of(m);
            assertSame(caves,other.get());
            assertSame(caves,m.derived(SandstoneCaves.class));
            assertTrue(caves.bodies().isEmpty());
            if(ColumnCache.statsEnabled()) assertEquals(3,cache.hits()+cache.misses()-reads);
        }
    }
}
