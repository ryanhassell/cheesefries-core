package org.realisticworldgen.atlas;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class AtlasSeamTests {
    private static AtlasSample sample(int x,int z) {
        return new AtlasSample(x,z,64,63,0xff158000,0xff198900,"minecraft:plains",.7f,.6f,0,0,0,0,0,0,0,0,0);
    }

    @Test void sparseCornerSurvivesReopenWithoutExpandingExploration(@TempDir Path dir) throws Exception {
        try(var store=new AtlasStore(dir,16384,msg->fail(msg))) {
            for(int z:new int[]{511,-512}) for(int x:new int[]{511,-512}) store.record(sample(x,z));
            store.record(sample(0,0));
        }
        try(var store=new AtlasStore(dir,16384,msg->fail(msg))) {
            var expected=List.of(sample(-512,-512),sample(511,-512),sample(-512,511),sample(511,511));
            for(int x:new int[]{-8192,8191}) for(int z:new int[]{-8192,8191}) {
                var recorded=store.view(x,z,0,true);
                assertEquals(expected,recorded.stream().map(AtlasStore.Cell::sample).toList());
                assertSame(recorded,AtlasReveal.window(recorded,new AtlasReveal(),1024,0,x,z,true,(a,b)->fail()));
                assertEquals(1,store.view(x,z,0).size());
                assertEquals(store.view(x,z,0),store.view(x,z,0,false));
            }
            assertEquals(5,store.explored());
        }
    }

    @Test void grantAcrossCornerRevealsOnlyItsActualFootprint() {
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(-512,-512,-512,-512));
        var held=new AtlasStore.Cell(sample(510,510),4);
        var cells=AtlasReveal.window(List.of(held),grant,1024,1,8180,8180,true,AtlasSeamTests::sample);
        assertEquals(List.of(new AtlasStore.Cell(sample(-512,-512),1),held),cells);
        assertEquals(List.of(held),AtlasReveal.window(List.of(held),grant,1024,1,8180,8180,AtlasSeamTests::sample));
    }

    @Test void nearTheSeamRetainTheLargerPartialCellAtFullWidth() {
        for(int level=0;level<=3;level++) {
            int n=1024>>level;
            assertArrayEquals(new int[]{n-32,n-32},AtlasStore.viewOrigin(1024,8191,-8192,level,true));
            assertArrayEquals(new int[]{n-33,n-31},AtlasStore.viewOrigin(1024,8192-(16<<level),-8192+(16<<level),level,true));
        }
    }

    @Test void cacheKeysAndSortedWindowsAgreeAtEveryLevel() {
        for(int chunks:new int[]{1024,1030,4096,16384,65536}) for(int level=0;level<=10;level++) {
            int size=1<<level,n=(chunks+size-1)/size,half=chunks*8;
            for(int x:new int[]{-half,-half+16,-1,0,half-1}) {
                int[] key=AtlasStore.viewOrigin(chunks,x,0,level,true);
                assertArrayEquals(key,AtlasStore.viewOrigin(chunks,x+2*half,0,level,true));
                int start=(x+half)/16/size-32;
                if(n>64&&start>=0&&start<n-64) assertEquals(start,key[0]);
                int previous=-1;
                for(int i=0;i<Math.min(n,64);i++) {
                    int cell=AtlasStore.viewIndex(key[0],n,i);
                    assertTrue(cell>previous&&cell<n);
                    assertTrue(n<=64||Math.floorMod(cell-key[0],n)<64);
                    previous=cell;
                }
                if(n<=64) assertArrayEquals(new int[]{0,0},key);
            }
        }
    }
}
