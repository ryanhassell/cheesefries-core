package org.realisticworldgen.atlas;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AtlasPendingRepairTests {
    @TempDir Path directory;

    private static AtlasSample visit(int x) {
        return new AtlasSample(x,0,63,41,0,0,"minecraft:ocean",.4f,.5f,0,0,0,0,0,0,0,0,
                AtlasSample.WATER|AtlasSample.DEPTH_KNOWN);
    }

    @Test void oversizedJournalKeepsUnflushedVisitsAndQuarantinedTiles() throws IOException {
        var path=directory.resolve("journal.rwj");
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            store.record(visit(-1));
            store.record(visit(0));
            store.flush();
            // A crash between journal and tile writes leaves the newest visit only in the journal.
            var journal=new AtlasJournal(path,store.sideChunks);
            var oldVisit=visit(-1);
            while(journal.size()<=AtlasStore.JOURNAL_SLACK_BYTES) {
                for(int i=0;i<8192;i++) journal.append(oldVisit);
                journal.flush(s->fail(s));
            }
            journal.append(visit(1));
            journal.flush(s->fail(s));
        }
        // The overview tile remains readable. The damaged detail tile is first read by compaction.
        Files.write(directory.resolve("lod0/16_16.rwa"),new byte[]{1},StandardOpenOption.TRUNCATE_EXISTING);
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(directory,4096,warnings::add)) {
            if(store.repairDue()) store.rebuild();
            assertEquals(3,store.explored());
            assertTrue(store.journalBytes()<1024);
            assertEquals(1,warnings.size());
        }
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            for(int x=-1;x<=1;x++) assertEquals(visit(x),store.known(x,0));
            assertFalse(store.repairDue());
        }
    }

    @Test void closingAfterQuarantineKeepsOnlyTheAffectedStoreDueForRepair() throws IOException {
        var shared=directory.resolve("shared");
        var personal=directory.resolve("personal");
        try(var store=new AtlasStore(shared,4096,s->fail(s))) {
            store.record(visit(0));
            store.record(visit(-1));
        }
        Files.write(shared.resolve("lod0/16_16.rwa"),new byte[]{1},StandardOpenOption.TRUNCATE_EXISTING);
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(shared,4096,warnings::add)) {
            assertNull(store.known(0,0));
            assertTrue(store.repairDue());
            assertEquals(2,store.explored());
            assertEquals(1,store.view(0,0,0).size());
        }
        assertEquals(1,warnings.size());
        try(var other=new AtlasStore(personal,4096,s->fail(s))) {
            assertFalse(other.repairDue());
            assertNull(other.known(0,0));
            other.record(visit(1));
        }
        try(var store=new AtlasStore(shared,4096,s->fail(s))) {
            assertTrue(store.repairDue(),"The service only retries repairs flagged on the reopened store");
            assertEquals(1,store.rebuild().restoredCells());
            assertFalse(store.repairDue());
        }
        try(var store=new AtlasStore(shared,4096,s->fail(s))) {
            assertFalse(store.repairDue(),"Preserved quarantine files must not trigger another rebuild");
            assertEquals(2,store.explored());
            assertEquals(2,store.view(0,0,0).size());
            assertEquals(visit(0),store.known(0,0));
            assertEquals(visit(-1),store.known(-1,0));
            assertNull(store.known(1,0));
        }
    }

    @Test void failedManualRebuildRetriesAfterRestartEvenWithoutQuarantine() throws IOException {
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            store.record(visit(0));
            store.flush();
            // A save stopped between journal flush and tile write. Replay restores this visit first.
            var journal=new AtlasJournal(directory.resolve("journal.rwj"),store.sideChunks);
            journal.append(visit(1));
            journal.flush(s->fail(s));
            // Fail deletion at level two after level one has already been regenerated.
            var obstacle=Files.createDirectory(directory.resolve("lod2/blocked.rwa.tmp"));
            Files.createFile(obstacle.resolve("child"));
            assertThrows(IOException.class,store::rebuild);
            Files.delete(obstacle.resolve("child"));
            Files.delete(obstacle);
        }
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            assertEquals(2,store.view(0,0,0).size());
            assertEquals(1,store.explored(),"The root still describes the old map");
            assertTrue(store.repairDue(),"An interrupted rebuild must be retried");
            assertEquals(2,store.rebuild().explored());
            for(int level=0;level<=store.levels;level++) {
                assertEquals(2,store.view(0,0,level).stream().mapToLong(AtlasStore.Cell::explored).sum());
            }
            assertFalse(store.repairDue());
        }
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            assertFalse(store.repairDue());
            assertEquals(visit(0),store.known(0,0));
            assertEquals(visit(1),store.known(1,0));
        }
    }
}
