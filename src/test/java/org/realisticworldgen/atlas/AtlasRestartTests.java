package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AtlasRestartTests {
    @TempDir Path root;

    private static AtlasSample water(int x, boolean surveyed) {
        return new AtlasSample(x,0,63,surveyed ? 41 : 63,0,0,"minecraft:ocean",
                .4f,.5f,0,0,0,0,0,0,0,0,AtlasSample.WATER | (surveyed ? AtlasSample.DEPTH_KNOWN : 0));
    }

    @Test void rebuildAfterRestartKeepsNewDepthAndRecoversNewVisits() throws IOException {
        var warnings=new ArrayList<String>();
        try(var first=new AtlasStore(root,4096,warnings::add)) {
            first.record(water(0,false));
        }
        Files.write(root.resolve("journal.rwj"),new byte[]{0,0,0,90,1,2,3},StandardOpenOption.APPEND);
        try(var resumed=new AtlasStore(root,4096,warnings::add)) {
            resumed.record(water(0,true));
            resumed.record(water(8,true));
        }
        // Force the normal quarantine and repair path for the second tile only.
        Files.write(root.resolve("lod0/17_16.rwa"),new byte[]{1},StandardOpenOption.TRUNCATE_EXISTING);
        try(var repaired=new AtlasStore(root,4096,warnings::add)) {
            assertEquals(water(0,true),repaired.known(0,0));
            assertNull(repaired.known(8,0));
            assertTrue(repaired.repairDue());
            var report=repaired.rebuild();
            assertAll(
                    ()->assertEquals(3,report.journalRecords()),
                    ()->assertEquals(water(0,true),repaired.known(0,0)),
                    ()->assertEquals(water(8,true),repaired.known(8,0)),
                    ()->assertEquals(2,repaired.explored()),
                    ()->assertNull(repaired.known(7,0)));
        }
        assertEquals(1,warnings.stream().filter(w->w.contains("torn tail")).count());
        try(var next=new AtlasStore(root,4096,s->fail(s))) {
            assertEquals(water(0,true),next.known(0,0));
            assertEquals(water(8,true),next.known(8,0));
        }
    }

    @Test void badFinalChecksumDoesNotHideFreshRecordsAfterReopening() throws IOException {
        Path path=root.resolve("journal.rwj");
        var first=new AtlasJournal(path,256);
        first.append(water(0,false));
        first.append(water(1,false));
        first.flush(s->fail(s));
        byte[] bytes=Files.readAllBytes(path);
        bytes[bytes.length-1]^=1;
        Files.write(path,bytes);

        var warnings=new ArrayList<String>();
        var resumed=new AtlasJournal(path,256);
        resumed.append(water(2,true));
        resumed.flush(warnings::add);
        resumed.append(water(3,true));
        resumed.flush(warnings::add);
        var samples=new ArrayList<AtlasSample>();
        var replay=new AtlasJournal(path,256).replay(samples::add,warnings::add);
        assertEquals(List.of(water(0,false),water(2,true),water(3,true)),samples);
        assertFalse(replay.torn());
        assertEquals(1,warnings.size());
    }
}
