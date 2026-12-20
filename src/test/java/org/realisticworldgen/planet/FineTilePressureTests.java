package org.realisticworldgen.planet;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import static org.junit.jupiter.api.Assertions.*;

@Isolated
class FineTilePressureTests {
    // Use disposable paths only. Bypass the global cache root and its scheduled sweep.
    private static FineTileStore store(Path dir) throws Exception {
        var ctor=FineTileStore.class.getDeclaredConstructor(Path.class);
        ctor.setAccessible(true);
        return ctor.newInstance(dir);
    }

    @Test void unwritableStoreStillPublishesTheGeneratedTileOnce(@TempDir Path root) throws Exception {
        String old=System.clearProperty("rwg.tileCache");
        try {
            var p=new PlanetModel(847,new PlanetConfig(4096,32,8,.9,1,.45,63,
                    PlanetConfig.Topology.BOUNDED,true,.25,.75));
            var reference=new FineErosion(p).tileAt(0,2,0);
            var fine=new FineErosion(p);
            var blocker=Files.writeString(root.resolve("cache"),"untouched");
            var store=store(blocker);
            var field=FineErosion.class.getDeclaredField("store");
            field.setAccessible(true);
            field.set(fine,store);

            var actual=fine.tileAt(0,2,0);
            assertNotNull(reference.change());
            assertArrayEquals(reference.change(),actual.change());
            sameSparse(reference.deposit(),actual.deposit());
            sameSparse(reference.talus(),actual.talus());
            sameSparse(reference.planed(),actual.planed());
            for(int i=0;i<256;i++) assertSame(actual,fine.tileAt(0,2,0));
            assertEquals(1,fine.tilesComputed());
            assertEquals(0,fine.tilesLoaded());
            assertEquals(0,store.stored.get());
            assertEquals(1,store.misses.get());
            assertEquals("untouched",Files.readString(blocker));
        } finally {
            if(old!=null) System.setProperty("rwg.tileCache",old);
        }
    }

    private static void sameSparse(FineErosion.Sparse expected,FineErosion.Sparse actual) {
        if(expected==null) {assertNull(actual);return;}
        assertNotNull(actual);
        assertArrayEquals(expected.marked,actual.marked);
        assertArrayEquals(expected.before,actual.before);
        assertArrayEquals(expected.values,actual.values);
    }

    @Test void failedAtomicMoveLeavesNoPartialTileOrLostOutput(@TempDir Path root) throws Exception {
        var store=store(root);
        var shard=root.resolve("f0_0_0");
        var occupied=Files.createDirectories(shard.resolve("t2_0.bin"));
        var existing=Files.writeString(occupied.resolve("output"),"keep");
        var tile=new FineErosion.Tile(null,null,null,null);
        store.save(0,2,0,tile);
        assertEquals(0,store.stored.get());
        assertEquals("keep",Files.readString(existing));
        try(var files=Files.list(shard)) {
            assertEquals(1,files.count(),"temporary write leaked");
        }
        store.save(0,3,0,tile);
        assertEquals(tile,store.load(0,3,0));
    }
}
