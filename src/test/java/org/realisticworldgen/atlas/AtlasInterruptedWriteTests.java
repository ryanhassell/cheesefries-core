package org.realisticworldgen.atlas;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AtlasInterruptedWriteTests {
    @TempDir Path root;

    private AtlasStore open() throws IOException {
        return new AtlasStore(root,4096,s->fail(s));
    }

    private static AtlasSample visit(int x,int floor,int color) {
        return new AtlasSample(x,0,63,floor,color,0,"minecraft:ocean",.4f,.5f,0,0,0,0,0,0,0,0,
                AtlasSample.WATER|(floor<63?AtlasSample.DEPTH_KNOWN:0));
    }

    // Stop a real flush at the tile publication boundary. Abandon the object without close(),
    // since close would retry the save that a stopped process never got to finish.
    private AtlasStore interrupt(String tile) throws IOException {
        var store=open();
        store.record(visit(0,63,0));
        store.flush();
        store.record(visit(0,41,0));
        store.record(visit(1,40,0));
        var obstruction=Files.createDirectory(root.resolve(tile+".tmp"));
        assertThrows(IOException.class,store::flush);
        Files.delete(obstruction);
        var committed=new ArrayList<AtlasSample>();
        var journal=new AtlasJournal(root.resolve("journal.rwj"),store.sideChunks);
        assertFalse(journal.replay(committed::add,s->fail(s)).torn());
        assertEquals(java.util.List.of(visit(0,63,0),visit(0,41,0),visit(1,40,0)),committed);
        return store;
    }

    @Test void interruptedDetailSaveRestoresDepthAndVisitThroughNormalRepairGate() throws IOException {
        interrupt("lod0/16_16.rwa");
        try(var store=open()) {
            if(store.repairDue()) store.rebuild();
            assertAll(()->assertEquals(2,store.explored()),
                    ()->assertEquals(visit(0,41,0),store.known(0,0)),
                    ()->assertEquals(visit(1,40,0),store.known(1,0)),
                    ()->assertNull(store.known(2,0)));
        }
        try(var store=open()) {
            assertFalse(store.repairDue());
            assertEquals(2,store.explored());
        }
    }

    @Test void interruptedOverviewSaveRecomputesEveryZoom() throws IOException {
        interrupt("lod8/0_0.rwa");
        try(var store=open()) {
            assertEquals(visit(1,40,0),store.known(1,0));
            if(store.repairDue()) store.rebuild();
            for(int level=0;level<=store.levels;level++)
                assertEquals(2,store.view(0,0,level).stream().mapToLong(AtlasStore.Cell::explored).sum(),"level "+level);
        }
    }

    @Test void firstPostRestartObservationCannotEraseCommittedSurvey() throws IOException {
        interrupt("lod0/16_16.rwa");
        try(var store=open()) {
            // The service accepts the first batch of visits before checking for repairs.
            store.record(visit(0,63,7));
            if(store.repairDue()) store.rebuild();
            assertEquals(visit(0,41,7),store.known(0,0));
            assertEquals(2,store.explored());
        }
    }

    @Test void successfulRetryClearsOnlyTemporaryRepairState() throws IOException {
        try(var store=interrupt("lod0/16_16.rwa")) {
            store.flush();
            assertFalse(store.repairDue());
        }
        try(var store=open()) {
            assertFalse(store.repairDue());
            assertEquals(2,store.explored());
            assertEquals(visit(0,41,0),store.known(0,0));
        }
    }

    @Test void dirtyEvictionAlsoCommitsBeforeTheOrdinaryFlush() throws IOException {
        var writer=open();
        writer.record(visit(0,41,0));
        writer.record(visit(1,40,0));
        for(int z=-128;z<128&&writer.journalBytes()==0;z+=8)
            for(int x=-128;x<128&&writer.journalBytes()==0;x+=8) writer.known(x,z);
        assertTrue(writer.journalBytes()>0);
        assertFalse(writer.repairDue(),"Ordinary eviction should not trigger live repair");
        try(var store=open()) {
            if(store.repairDue()) store.rebuild();
            assertEquals(2,store.explored());
            assertEquals(visit(0,41,0),store.known(0,0));
        }
    }

    @Test void retryAfterMidRecordEvictionCannotClearAnIncompleteOverview() throws IOException {
        try(var store=open()) {
            store.record(visit(0,41,0));
            int limit=AtlasStore.MAX_TILES-1;
            for(int z=-128;z<0&&store.cachedTiles()<limit;z+=8)
                for(int x=-128;x<0&&store.cachedTiles()<limit;x+=8) store.known(x,z);
            assertEquals(limit,store.cachedTiles());
            // The new detail tile fits. Its first parent needs an eviction after append.
            var obstruction=Files.createDirectories(root.resolve("lod0/16_16.rwa.tmp"));
            assertThrows(IOException.class,()->store.record(visit(64,40,0)));
            Files.delete(obstruction);
            assertTrue(store.journalBytes()>0);
            store.flush();
        }
        try(var store=open()) {
            if(store.repairDue()) store.rebuild();
            assertEquals(visit(64,40,0),store.known(64,0));
            assertEquals(2,store.explored());
        }
    }

    @Test void ordinaryEvictionAndFlushNeverRequireARebuild() throws IOException {
        try(var store=open()) {
            store.record(visit(0,41,0));
            store.view(0,0,0);
            for(int z=-128;z<0;z+=8)
                for(int x=-128;x<0;x+=8) store.known(x,z);
            assertTrue(store.journalBytes()>0);
            assertFalse(store.repairDue());
            store.record(visit(1,40,0));
            store.flush();
            assertFalse(store.repairDue());
        }
        try(var store=open()) {
            assertFalse(store.repairDue());
            assertEquals(2,store.explored());
        }
    }
}
