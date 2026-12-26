package org.realisticworldgen.planet;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class FlankMarginDistrictTests {
    @Test void firstTravelSkipsDistantChambersAndConcurrentVisitsKeepPlacementOrder() throws Exception {
        verify(new PlanetModel(847,config()),75,
                List.of(7684940672782475246L,876054583589636700L,7892253784516600926L));
    }

    @Test void preShelfDistrictsRetainTheirOriginalPlacementOrder() throws Exception {
        verify(new PlanetModel(847,config(),s->{},RiverFormOptions.PRODUCTION,false),65,
                List.of(7684940672782475246L,8936099596693596052L,-330056252644095495L));
    }

    private static PlanetConfig config() {
        return new PlanetConfig(4096,128,16,.52,1.15,.45,63,PlanetConfig.Topology.BOUNDED,true,2.5,.75);
    }

    private static void verify(PlanetModel model,int eastChunk,List<Long> expected) throws Exception {
        model.prepareSampler();
        PaleoBaseLevels.of(model);
        WaterTable.of(model);
        long start=model.fineErosion().tilesComputed();
        var caves=FlankMarginCaves.of(model);
        for(int x=1744;x<=1808;x+=16) {
            assertFalse(caves.touches(x,-1568));
            caves.forEachShielded(x,-1568,(a,b,c)->fail("unexpected shield on empty trip"));
        }
        assertEquals(start,model.fineErosion().tilesComputed(),"empty trip should not build distant tiles");

        // First and last occupied regions in reverse order, including two readers
        // of the same chamber. Coordinates and ids come from the eager census.
        var startVisits=new CountDownLatch(1);
        try(var workers=Executors.newFixedThreadPool(3)) {
            var east=workers.submit(()->{startVisits.await();return caves.nearChunk(eastChunk*16,40*16).getFirst();});
            var west=workers.submit(()->{startVisits.await();return caves.nearChunk(-24*16,-114*16).getFirst();});
            var again=workers.submit(()->{startVisits.await();return caves.nearChunk(eastChunk*16,40*16).getFirst();});
            startVisits.countDown();
            assertEquals(expected.getLast().longValue(),east.get().id());
            assertEquals(expected.getFirst().longValue(),west.get().id());
            assertSame(east.get(),again.get());
        }
        assertEquals(expected,caves.bodies().stream().map(FlankMarginCaves.Body::id).toList());
        for(var body:caves.bodies())for(long k:body.chunks())
            assertTrue(caves.nearChunk((int)(k>>32)*16,(int)k*16).contains(body));
    }
}
