package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** R248. A reveal records only the grant, persists it safely, and fills a view window from on-demand samples without ever
 *  touching the store; a viewer without a grant sees exactly the recorded view (R019's privacy). */
class AtlasRevealTests {
    @TempDir Path directory;
    private static AtlasSample observed(int x,int z) {
        return new AtlasSample(x,z,90,72,0xff66bb88,0xff93ccaa,"example:surveyed",.3f,.8f,.4f,12,34,19,2,3,.2f,-.3f,0);
    }
    private static AtlasSample modelled(int x,int z) {
        return new AtlasSample(x,z,70,70,0xff7fb238,0xff7fb238,"example:revealed",.1f,.5f,.2f,1,2,3,4,1,0,0,0);
    }

    @Test void regionsStayCompactAndTheSetIsCappedRatherThanWidened() {
        var grant=new AtlasReveal();
        assertTrue(grant.isEmpty());
        assertTrue(grant.add(new AtlasReveal.Region(0,0,9,9)));
        assertTrue(grant.add(new AtlasReveal.Region(2,2,5,5)));// inside: dropped
        assertEquals(1,grant.regions().size());
        assertTrue(grant.add(new AtlasReveal.Region(-10,-10,20,20)));// swallows the first
        assertEquals(List.of(new AtlasReveal.Region(-10,-10,20,20)),grant.regions());
        for(int i=1;i<AtlasReveal.MAX_REGIONS;i++) assertTrue(grant.add(new AtlasReveal.Region(100*i,0,100*i+3,3)));
        assertEquals(AtlasReveal.MAX_REGIONS,grant.regions().size());
        var before=grant.regions();
        assertFalse(grant.add(new AtlasReveal.Region(-5000,-5000,-4990,-4990)),"a reveal past the cap is refused");
        assertEquals(before,grant.regions(),"and changes nothing");
        assertTrue(grant.add(new AtlasReveal.Region(0,0,1,1)),"a square already covered is accepted without a new entry");
        assertFalse(grant.covers(-5000,-5000));assertTrue(grant.covers(20,-10));assertFalse(grant.covers(21,-10));
        grant.revealAll();
        assertTrue(grant.all());assertTrue(grant.regions().isEmpty());assertTrue(grant.covers(-5000,-5000));
        grant.clear();
        assertTrue(grant.isEmpty());assertFalse(grant.covers(0,0));
    }

    @Test void coverageCountsOverlapsOnceAndPicksTheRevealedChunkNearestTheCentre() {
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(0,0,9,9));
        grant.add(new AtlasReveal.Region(5,5,14,14));
        var footprint=new AtlasReveal.Region(0,0,15,15);
        assertEquals(100+100-25,grant.covered(footprint));
        assertEquals(25,grant.covered(new AtlasReveal.Region(5,5,9,9)));
        assertEquals(0,grant.covered(new AtlasReveal.Region(20,20,30,30)));
        assertNull(grant.representative(new AtlasReveal.Region(20,20,30,30)));
        int[] at=grant.representative(new AtlasReveal.Region(-8,-8,7,7));
        assertTrue(grant.covers(at[0],at[1]));
        assertArrayEquals(new int[]{0,0},at);
        assertEquals(256,AtlasReveal.everything().covered(footprint));
        var union=AtlasReveal.union(grant,new AtlasReveal());
        assertEquals(grant.covered(footprint),union.covered(footprint));
        assertTrue(AtlasReveal.union(grant,AtlasReveal.everything()).all());
    }

    @Test void theGrantPersistsAtomicallyAndAnEmptyGrantLeavesNoFile() throws Exception {
        Path file=directory.resolve("dimension/owner").resolve(AtlasReveal.FILE);
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(-3,-4,5,6));grant.add(new AtlasReveal.Region(100,100,120,140));
        grant.write(file);
        assertTrue(Files.exists(file));assertFalse(Files.exists(file.resolveSibling(AtlasReveal.FILE+".tmp")));
        String text=Files.readString(file);
        assertFalse(text.contains("\r"),"LF only");
        assertTrue(text.length()<200,"a grant is a few lines, whatever it reveals: "+text.length());
        var warnings=new ArrayList<String>();
        var read=AtlasReveal.read(file,warnings::add);
        assertEquals(grant.regions(),read.regions());assertFalse(read.all());assertTrue(warnings.isEmpty());

        var whole=new AtlasReveal();whole.revealAll();whole.write(file);
        read=AtlasReveal.read(file,warnings::add);
        assertTrue(read.all());assertTrue(read.regions().isEmpty());
        assertTrue(Files.size(file)<40,"the whole planet is one flag, not one record per cell");

        new AtlasReveal().write(file);
        assertFalse(Files.exists(file),"back to explored-only removes the grant");
        assertTrue(AtlasReveal.read(file,warnings::add).isEmpty());
        assertTrue(warnings.isEmpty());
    }

    @Test void aDamagedGrantRevealsNothing() throws Exception {
        Path file=directory.resolve(AtlasReveal.FILE);
        var warnings=new ArrayList<String>();
        Files.writeString(file,"format=1\nall=false\nregion.00=1,2,3\n");
        assertTrue(AtlasReveal.read(file,warnings::add).isEmpty());
        Files.writeString(file,"format=9\nall=true\n");
        assertTrue(AtlasReveal.read(file,warnings::add).isEmpty(),"an unknown format is not guessed at");
        Files.writeString(file,"format=1\nall=false\nregion.00=5,5,1,1\n");
        assertTrue(AtlasReveal.read(file,warnings::add).isEmpty(),"an inverted rectangle is refused");
        assertEquals(3,warnings.size());
    }

    @Test void withoutAGrantTheWindowIsExactlyTheRecordedView() throws Exception {
        try(var atlas=new AtlasStore(directory,16384,s->fail(s))) {
            for(int x=-2;x<=2;x++) for(int z=-2;z<=2;z++) atlas.record(observed(x,z));
            var calls=new AtomicInteger();
            for(int lod=0;lod<=3;lod++) {
                var recorded=atlas.view(0,0,lod);
                var window=AtlasReveal.window(recorded,new AtlasReveal(),atlas.sideChunks,lod,0,0,(x,z)->{calls.incrementAndGet();return modelled(x,z);});
                assertEquals(recorded,window);
            }
            assertEquals(0,calls.get(),"nothing is sampled for a viewer with no grant");
        }
    }

    @Test void aWholePlanetRevealFillsEveryCellOfTheWindowAndWritesNothing() throws Exception {
        try(var atlas=new AtlasStore(directory,16384,s->fail(s))) {
            atlas.record(observed(0,0));atlas.flush();
            long journal=atlas.journalBytes();
            int lod=4,size=1<<lod;
            var recorded=atlas.view(0,0,lod);
            var window=AtlasReveal.window(recorded,AtlasReveal.everything(),atlas.sideChunks,lod,0,0,AtlasRevealTests::modelled);
            int n=(atlas.sideChunks+size-1)/size;
            assertEquals(Math.min(64,n)*Math.min(64,n),window.size(),"every cell of the window");
            assertTrue(window.size()<=AtlasStore.MAX_POINTS);
            int half=atlas.sideChunks/2;var cells=new HashSet<Long>();
            for(var cell:window) {
                assertEquals((long)size*size,cell.explored(),"drawn whole");
                long key=(((long)(cell.sample().chunkX()+half)>>lod)<<32)|((cell.sample().chunkZ()+half)>>lod);
                assertTrue(cells.add(key),"one sample per cell, inside its own cell");
            }
            atlas.flush();
            assertEquals(journal,atlas.journalBytes(),"a reveal never enters the journal");
            assertEquals(1,atlas.explored(),"or the explored count");
            assertEquals(recorded,atlas.view(0,0,lod),"or the tiles");
        }
    }

    @Test void aSquareRevealShowsOnlyItsSquareAndObservedCellsWin() throws Exception {
        try(var atlas=new AtlasStore(directory,16384,s->fail(s))) {
            atlas.record(observed(20,20));// outside the square but inside the window: stays as recorded
            atlas.record(observed(1,1));// inside: the observation beats the model
            var grant=new AtlasReveal();grant.add(new AtlasReveal.Region(-3,-3,3,3));
            var window=AtlasReveal.window(atlas.view(0,0,0),grant,atlas.sideChunks,0,0,0,AtlasRevealTests::modelled);
            int revealed=0;boolean sawObservedInside=false,sawObservedOutside=false;
            for(var cell:window) {
                var s=cell.sample();
                if(s.biome().equals("example:revealed")) {revealed++;assertTrue(grant.covers(s.chunkX(),s.chunkZ()),"nothing outside the grant is revealed");}
                if(s.chunkX()==1&&s.chunkZ()==1) {assertEquals(observed(1,1),s);sawObservedInside=true;}
                if(s.chunkX()==20&&s.chunkZ()==20) {assertEquals(observed(20,20),s);sawObservedOutside=true;}
            }
            assertEquals(49-1,revealed);
            assertTrue(sawObservedInside);
            assertTrue(sawObservedOutside);

            // At a coarse level a partly revealed cell carries one revealed chunk and is not drawn whole.
            int lod=3,size=1<<lod;
            var coarse=AtlasReveal.window(atlas.view(0,0,lod),grant,atlas.sideChunks,lod,0,0,AtlasRevealTests::modelled);
            for(var cell:coarse) if(cell.sample().biome().equals("example:revealed")) {
                assertTrue(cell.explored()<(long)size*size,"a 7x7 square cannot fill an 8x8 cell");
                assertTrue(grant.covers(cell.sample().chunkX(),cell.sample().chunkZ()));
            }
        }
    }
}
