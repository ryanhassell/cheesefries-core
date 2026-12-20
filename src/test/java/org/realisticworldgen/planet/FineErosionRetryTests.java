package org.realisticworldgen.planet;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import static org.junit.jupiter.api.Assertions.*;

@Isolated
class FineErosionRetryTests {
    private static PlanetModel model(int side) {
        return new PlanetModel(847,new PlanetConfig(side,32,8,.9,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true,.25,.75));
    }

    // Check what is visible at notification. Looking only after the builder exits misses stale retries.
    private static void observeFailure(FineErosion erosion,String name,AtomicBoolean retired) {
        try {
            var field=FineErosion.class.getDeclaredField(name);
            field.setAccessible(true);
            var map=(Map<?,?>)field.get(erosion);
            var entry=map.entrySet().iterator().next();
            var future=entry.getValue().getClass().getDeclaredField("future");
            future.setAccessible(true);
            ((CompletableFuture<?>)future.get(entry.getValue())).whenComplete((tile,error)->
                    retired.set(error!=null&&map.get(entry.getKey())!=entry.getValue()));
        } catch(ReflectiveOperationException e) {throw new AssertionError(e);}
    }

    @Test void failedGroundAndTileAreWithdrawnBeforeWakingReaders() {
        String old=System.clearProperty("rwg.tileCache");
        try {
            var model=model(4096);
            var fine=model.fineErosion();
            var failure=new IllegalStateException("ground");
            var tile=new AtomicBoolean();
            var block=new AtomicBoolean();
            var first=new AtomicBoolean(true);
            model.lithology.bind(i->{
                if(first.getAndSet(false)) {
                    observeFailure(fine,"cache",tile);
                    if(FineErosion.BLOCKED) observeFailure(fine,"blocks",block);
                    throw failure;
                }
                return .5;
            },i->0,model::height);
            Throwable thrown=assertThrows(RuntimeException.class,()->fine.tileAt(0,2,0));
            while(thrown.getCause()!=null) thrown=thrown.getCause();
            assertSame(failure,thrown);
            assertFalse(FineErosion.computing());
            assertEquals(0,fine.tileBytes());
            assertTrue(tile.get(),"failed tile still visible");
            if(FineErosion.BLOCKED) assertTrue(block.get(),"failed ground still visible");
            assertSame(fine.tileAt(0,2,0),fine.tileAt(0,2,0));
            assertEquals(1,fine.tilesComputed());
        } finally {
            if(old!=null) System.setProperty("rwg.tileCache",old);
        }
    }

    @Test void reportingFailureCannotUnpublishAnAlreadyCountedTile() throws Exception {
        String old=System.clearProperty("rwg.tileCache");
        var prior=PlanetModel.diagnostics;
        try {
            var fine=model(65536).fineErosion();
            var open=FineErosion.class.getDeclaredMethod("open",int.class,int.class,int.class);
            open.setAccessible(true);
            var failure=new IllegalStateException("diagnostics");
            PlanetModel.diagnostics=line->{throw failure;};
            for(int z=0;z<128;z++) for(int x=0;x<128;x++) {
                if(!(boolean)open.invoke(fine,0,x,z)) continue;
                if(fine.tilesComputed()<255) {fine.tileAt(0,x,z);continue;}
                int tx=x,tz=z;
                assertSame(failure,assertThrows(IllegalStateException.class,()->fine.tileAt(0,tx,tz)));
                long bytes=fine.tileBytes();
                fine.tileAt(0,x,z);
                assertEquals(256,fine.tilesComputed());
                assertEquals(bytes,fine.tileBytes());
                return;
            }
            fail("expected 256 open sea tiles");
        } finally {
            PlanetModel.diagnostics=prior;
            if(old!=null) System.setProperty("rwg.tileCache",old);
        }
    }
}
