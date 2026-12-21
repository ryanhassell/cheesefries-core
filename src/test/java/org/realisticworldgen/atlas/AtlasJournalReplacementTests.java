package org.realisticworldgen.atlas;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AtlasJournalReplacementTests {
    @TempDir Path root;

    private Path path() {return root.resolve("journal.rwj");}
    private AtlasJournal journal() {return new AtlasJournal(path(),256);}
    private static AtlasSample visit(int x) {
        return new AtlasSample(x,0,63,41,0,0,"minecraft:ocean",.4f,.5f,0,0,0,0,0,0,0,0,
                AtlasSample.WATER|AtlasSample.DEPTH_KNOWN);
    }

    private void seed() throws IOException {
        try(var store=new AtlasStore(root,4096,s->fail(s))) {store.record(visit(0));}
    }

    private void assertPreserved(byte[] original) throws IOException {
        try(var files=Files.list(root)) {
            var copies=files.filter(p->p.getFileName().toString().startsWith("journal.rwj.corrupt-")).toList();
            assertEquals(1,copies.size(),"Keep exactly one copy of the unreadable journal");
            assertArrayEquals(original,Files.readAllBytes(copies.getFirst()));
        }
        var samples=new ArrayList<AtlasSample>();
        assertTrue(journal().replay(samples::add,s->fail(s)).headerValid());
        assertEquals(List.of(visit(0)),samples);
    }

    @Test void rebuildPreservesFutureJournalWithoutImportingForeignObservations() throws IOException {
        seed();
        journal().rewrite(List.of(visit(8)));
        var future=Files.readAllBytes(path());
        ByteBuffer.wrap(future).putInt(4,AtlasJournal.FORMAT+1);
        Files.write(path(),future);
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(root,4096,warnings::add)) {
            assertEquals(0,store.rebuild().journalRecords());
            assertNull(store.known(8,0));
            assertEquals(visit(0),store.known(0,0));
        }
        assertFalse(warnings.isEmpty());
        assertPreserved(future);
    }

    @Test void sameFormatOtherPlanetSizeRemainsRecoverable() throws IOException {
        var other=new AtlasJournal(path(),512);
        other.rewrite(List.of(visit(8)));
        var bytes=Files.readAllBytes(path());
        journal().rewrite(List.of(visit(0)));
        assertPreserved(bytes);
    }

    @Test void seedingFromLegacyTilesPreservesATruncatedHeader() throws IOException {
        seed();
        var partial=ByteBuffer.allocate(8).putInt(AtlasJournal.MAGIC).putInt(AtlasJournal.FORMAT).array();
        Files.write(path(),partial);
        try(var store=new AtlasStore(root,4096,s->fail(s))) {
            assertEquals(visit(0),store.known(0,0));
        }
        assertPreserved(partial);
    }

    @Test void abortedRewritePreservesLiveJournalAndPreviousStagingFile() throws IOException {
        seed();
        var before=Files.readAllBytes(path());
        var staged=root.resolve("journal.rwj.tmp");
        new AtlasJournal(staged,256).rewrite(List.of(visit(8)));
        var pending=Files.readAllBytes(staged);
        var writer=journal();
        writer.append(visit(1));
        assertThrows(IllegalStateException.class,()->writer.rewrite(()->{throw new IllegalStateException("interrupted tile scan");}));
        assertEquals(1,writer.pendingRecords());
        assertArrayEquals(before,Files.readAllBytes(path()));
        assertArrayEquals(pending,Files.readAllBytes(staged));
        try(var files=Files.list(root)) {
            assertEquals(List.of(staged),files.filter(p->p.toString().endsWith(".tmp")).toList());
        }
        writer.flush(s->fail(s));
        var replay=new ArrayList<AtlasSample>();
        journal().replay(replay::add,s->fail(s));
        assertEquals(List.of(visit(0),visit(1)),replay);
    }

    @Test void interruptedScanCannotMoveTheOriginalEvenWithAnUnknownHeader() throws IOException {
        var original=new byte[]{4,3,2,1};
        Files.write(path(),original);
        assertThrows(IllegalStateException.class,()->journal().rewrite(()->{throw new IllegalStateException("scan");}));
        assertArrayEquals(original,Files.readAllBytes(path()));
        try(var files=Files.list(root)) {assertEquals(List.of(path()),files.toList());}
    }

    @Test void validCompactionOnlyReplacesTheJournal() throws IOException {
        seed();
        assertEquals(2,journal().rewrite(List.of(visit(0),visit(1))));
        var samples=new ArrayList<AtlasSample>();
        assertEquals(2,journal().replay(samples::add,s->fail(s)).records());
        assertEquals(List.of(visit(0),visit(1)),samples);
        try(var files=Files.list(root)) {
            assertEquals(List.of(path()),files.filter(p->Files.isRegularFile(p)).toList());
        }
    }

    @Test void appendStillPreservesAnUnreadableFile() throws IOException {
        var original=new byte[]{1,2,3};
        Files.write(path(),original);
        var writer=journal();
        writer.append(visit(0));
        var warnings=new ArrayList<String>();
        writer.flush(warnings::add);
        assertEquals(1,warnings.size());
        assertPreserved(original);
    }

    @Test void unrelatedDirectoryAtTheJournalPathIsNeverMoved() throws IOException {
        Files.createDirectory(path());
        var sentinel=Files.writeString(path().resolve("notes"),"keep");
        var writer=journal();
        writer.append(visit(0));
        assertThrows(IOException.class,()->writer.flush(s->{}));
        assertThrows(IOException.class,()->writer.rewrite(List.of(visit(1))));
        assertEquals("keep",Files.readString(sentinel));
        assertEquals(1,writer.pendingRecords());
        try(var files=Files.list(root)) {assertEquals(List.of(path()),files.toList());}
    }

    @Test void oldStagingNameLinkedToLiveJournalCannotTruncateIt() throws IOException {
        seed();
        var original=Files.readAllBytes(path());
        var alias=root.resolve("journal.rwj.tmp");
        try {Files.createLink(alias,path());}
        catch(IOException|UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("File system does not allow hard links");
        }
        assertThrows(IllegalStateException.class,()->journal().rewrite(()->{throw new IllegalStateException("scan");}));
        assertArrayEquals(original,Files.readAllBytes(path()));
        assertTrue(Files.isSameFile(alias,path()));
    }
}
