package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.ForkJoinPool;

import static org.junit.jupiter.api.Assertions.*;

class AtlasWindowMergeTests {
    private static AtlasSample point(int x,int z) {
        return new AtlasSample(x,z,64,60,0xff558811,0xff667722,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,0);
    }

    @Test void fullSurveyWinsInRowOrderEvenWithOverlappingGrants() {
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(-512,-512,511,511));
        var shared=AtlasReveal.union(grant,grant);
        var recorded=new ArrayList<AtlasStore.Cell>();
        for(int z=-32;z<32;z++) for(int x=-32;x<32;x++)
            recorded.add(new AtlasStore.Cell(point(x,z),1));
        var expected=List.copyOf(recorded);
        Collections.reverse(recorded);
        var out=AtlasReveal.window(recorded,shared,1024,0,0,0,(x,z)->fail("already explored"));
        assertEquals(expected,out);
        assertThrows(UnsupportedOperationException.class,out::clear);
    }

    @Test void everyWrappedSplitKeepsItsObservedSlotsAndExcludesTheGap() {
        int n=1024;
        var remote=new AtlasReveal();
        remote.add(new AtlasReveal.Region(200,200,201,201));
        for(int split=0;split<64;split++) {
            int cx=(split+n/2-32)*16,cz=(n/2+31-split)*16;
            int[] start=AtlasStore.viewOrigin(n,cx,cz,0,true);
            var expected=new ArrayList<AtlasStore.Cell>();
            for(int i=0;i<64;i++) {
                int x=AtlasStore.viewIndex(start[0],n,i)-n/2;
                int z=AtlasStore.viewIndex(start[1],n,i)-n/2;
                expected.add(new AtlasStore.Cell(point(x,z),1));
            }
            var held=new ArrayList<>(expected);
            held.add(new AtlasStore.Cell(point((start[0]+64)%n-n/2,expected.getFirst().sample().chunkZ()),1));
            Collections.reverse(held);
            assertEquals(expected,AtlasReveal.window(held,remote,n,0,cx,cz,true,(x,z)->fail("outside grant")));
        }
    }

    @Test void partialSurveyKeepsItsOwnSampleUntilTheEntireFootprintIsGranted() {
        var held=new AtlasStore.Cell(point(0,0),1);
        var left=new AtlasReveal();
        left.add(new AtlasReveal.Region(0,0,1,3));
        var overlap=AtlasReveal.union(left,left);
        var area=new AtlasReveal.Region(0,0,3,3);
        assertEquals(8,overlap.covered(area));
        assertEquals(List.of(held),AtlasReveal.window(List.of(held),overlap,1024,2,0,0,(x,z)->fail()));
        var right=new AtlasReveal();
        right.add(new AtlasReveal.Region(2,0,3,3));
        var both=AtlasReveal.union(overlap,right);
        assertEquals(16,both.covered(area));
        try(var worker=new ForkJoinPool(1)) {
            var out=worker.submit(()->AtlasReveal.window(List.of(held),both,1024,2,0,0,AtlasWindowMergeTests::point)).join();
            assertEquals(List.of(new AtlasStore.Cell(point(1,1),16)),out);
        }
    }
}
