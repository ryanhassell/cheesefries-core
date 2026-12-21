package org.realisticworldgen.planet;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SandstoneReachTests {
    private static PlanetModel fixture() {
        var model=new PlanetModel(-8017371772679740918L,
                new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        WaterTable.of(model);
        return model;
    }

    @Test void remoteCarveShieldAndRepairLeaveTheThreeDistantCliffsCold() {
        var m=fixture();
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses(),tiles=m.fineErosion().tilesComputed();
        var caves=SandstoneCaves.of(m);
        for(int x=-16;x<=16;x+=16) for(int z=-16;z<=16;z+=16) {
            assertFalse(caves.touches(x,z));
            assertTrue(caves.nearChunk(x,z).isEmpty());
            caves.forEachShielded(x,z,(i,y,k)->fail("unexpected shield"));
        }
        assertFalse(caves.claims(0,40,0));
        assertFalse(caves.owns(0,40,0));
        assertEquals(0,caves.hollowSpans(0,0).length);
        assertThrows(IllegalArgumentException.class,()->caves.touches(1,0));
        assertEquals(tiles,m.fineErosion().tilesComputed(),"remote cliff tiles");
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());

        // Cell 551 is centred at (-1088,192). Even its outer potential chunk must
        // resolve the complete ordered inventory before deciding that the cliff fails.
        assertFalse(caves.touches(-1120,208));
        assertTrue(m.fineErosion().tilesComputed()>tiles);
        assertTrue(caves.bodies().isEmpty());
        if(ColumnCache.statsEnabled()) assertEquals(3,cache.hits()+cache.misses()-reads);
    }

    @Test void possibleCliffAndInventoryShareOneValidation() throws Exception {
        var m=fixture();
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses();
        var caves=SandstoneCaves.of(m);
        var start=new CyclicBarrier(2);
        try(var pool=Executors.newSingleThreadExecutor()) {
            var other=pool.submit(()->{start.await();return caves.bodies();});
            start.await();
            assertFalse(caves.touches(704,192));
            assertSame(other.get(),caves.bodies());
        }
        if(ColumnCache.statsEnabled()) assertEquals(3,cache.hits()+cache.misses()-reads);
    }
}
