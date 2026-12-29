package org.realisticworldgen.atlas;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AtlasParentTests {
    @TempDir Path root;

    private static AtlasSample plain(int x,int z,int color) {
        return new AtlasSample(x,z,64,64,color,0,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,0);
    }

    @Test void partialEdgeTilesKeepTheSameVisitedRepresentativesAfterRebuild() throws IOException {
        // 258 chunks. Level one ends with a single row and column in its last tile.
        try(var store=new AtlasStore(root,4112,m->fail(m))) {
            for(int z=125;z<=128;z++) for(int x=125;x<=128;x++) store.record(plain(x,z,1));
            store.record(plain(-129,-129,2));
            var windows=new ArrayList<List<AtlasStore.Cell>>();
            for(int level=0;level<=store.levels;level++) {
                var cells=store.view(2048,2048,level,true);
                assertEquals(17,cells.stream().mapToLong(AtlasStore.Cell::explored).sum());
                windows.add(cells);
            }
            assertEquals(List.of(new AtlasStore.Cell(plain(-129,-129,2),1),new AtlasStore.Cell(plain(125,125,1),4),
                    new AtlasStore.Cell(plain(127,125,1),4),new AtlasStore.Cell(plain(125,127,1),4),
                    new AtlasStore.Cell(plain(127,127,1),4)),windows.get(1));
            assertEquals(17,store.rebuild().explored());
            for(int level=0;level<=store.levels;level++) assertEquals(windows.get(level),store.view(2048,2048,level,true));
            assertNull(store.known(129,128));
            assertNull(store.known(124,125));
        }
    }

    @Test void changedDetailStillFindsDamageAboveAnUnchangedParent() throws IOException {
        try(var store=new AtlasStore(root,4096,m->fail(m))) {
            store.record(plain(0,0,1));
            store.record(plain(1,0,1));
        }
        Files.write(root.resolve("lod2/4_4.rwa"),new byte[]{42});
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(root,4096,warnings::add)) {
            // This recolor cannot change the representative (0,0) at level one.
            store.record(plain(1,0,2));
            assertTrue(store.repairDue());
            assertEquals(1,warnings.size());
            assertEquals(List.of(new AtlasStore.Cell(plain(0,0,1),2)),store.view(0,0,1));
            assertEquals(2,store.rebuild().explored());
            assertFalse(store.repairDue());
            assertEquals(plain(1,0,2),store.known(1,0));
            assertNull(store.known(0,1));
        }
    }
}
