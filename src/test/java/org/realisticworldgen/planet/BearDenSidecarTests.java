package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class BearDenSidecarTests {
    @TempDir Path dir;
    private static final PlanetModel MODEL=new PlanetModel(847,new PlanetConfig(4096,32,8,.9,1,.45,63,
            PlanetConfig.Topology.BOUNDED,true,.25,.75));

    private static BearDens scan(Path path) {
        return BearDens.sitedOrCached(MODEL,path,0,0,0,0);
    }

    @Test void cachesNewFileAndRepairsRecognizableCorruption() throws Exception {
        Path p=dir.resolve("new/planet.beardens");
        var cold=scan(p);
        assertFalse(cold.fromCache());
        assertTrue(scan(p).fromCache());
        byte[] good=Files.readAllBytes(p);
        byte[] broken=good.clone();
        broken[broken.length-1]^=1;
        Files.write(p,broken);
        var repaired=scan(p);
        assertFalse(repaired.fromCache());
        assertEquals(cold.census(),repaired.census());
        assertArrayEquals(good,Files.readAllBytes(p));
        assertTrue(scan(p).fromCache());
        assertFalse(BearDens.sitedOrCached(MODEL,p,0,0,0,1).fromCache());
        assertTrue(BearDens.sitedOrCached(MODEL,p,0,0,0,1).fromCache());
    }

    @Test void preservesForeignAndUnidentifiedHeaders() throws Exception {
        Path p=dir.resolve("planet.beardens");
        String census=scan(p).census();
        byte[] good=Files.readAllBytes(p);
        // Valid checksum, different magic, format, algorithm, seed or fingerprint.
        for(int i:new int[]{0,4,8,12,20}) {
            byte[] other=good.clone();
            other[i]^=1;
            var crc=new java.util.zip.CRC32();
            crc.update(other,0,other.length-Long.BYTES);
            java.nio.ByteBuffer.wrap(other).putLong(other.length-Long.BYTES,crc.getValue());
            Files.write(p,other);
            var result=scan(p);
            assertFalse(result.fromCache());
            assertEquals(census,result.census());
            assertArrayEquals(other,Files.readAllBytes(p));
        }
        byte[] truncated=java.util.Arrays.copyOf(good,27);
        Files.write(p,truncated);
        assertFalse(scan(p).fromCache());
        assertArrayEquals(truncated,Files.readAllBytes(p));
    }

    @Test void preservesDirectoriesAndNotes() throws Exception {
        Path folder=Files.createDirectory(dir.resolve("folder.beardens"));
        Path notes=Files.writeString(folder.resolve("notes"),"keep");
        assertFalse(scan(folder).fromCache());
        assertEquals("keep",Files.readString(notes));
        assertFalse(scan(notes).fromCache());
        assertEquals("keep",Files.readString(notes));
    }

    @Test void leavesHardLinkedNotesIntact() throws Exception {
        Path notes=Files.writeString(dir.resolve("notes"),"keep");
        Path p=dir.resolve("planet.beardens");
        try { Files.createLink(p,notes); }
        catch(IOException|UnsupportedOperationException e) {assumeTrue(false,"Hard links unavailable: "+e);}
        assertFalse(scan(p).fromCache());
        assertTrue(Files.isSameFile(p,notes));
        assertEquals("keep",Files.readString(notes));
    }

    @Test void ignoresRedirectedFilesAndAncestorsOnReadAndWrite() throws Exception {
        Path target=Files.createDirectory(dir.resolve("target"));
        Path good=target.resolve("planet.beardens");
        var cold=scan(good);
        byte[] original=Files.readAllBytes(good);
        Path folder=dir.resolve("folder"),file=dir.resolve("file.beardens");
        try {
            Files.createSymbolicLink(folder,target);
            Files.createSymbolicLink(file,good);
        } catch(IOException|UnsupportedOperationException e) {assumeTrue(false,"Symbolic links unavailable: "+e);}
        for(Path p:new Path[]{file,folder.resolve("planet.beardens"),folder.resolve("missing/new.beardens")}) {
            var local=scan(p);
            assertFalse(local.fromCache());
            assertEquals(cold.census(),local.census());
        }
        assertFalse(Files.exists(target.resolve("missing")));
        assertTrue(Files.isSymbolicLink(file));
        assertArrayEquals(original,Files.readAllBytes(good));
    }
}
