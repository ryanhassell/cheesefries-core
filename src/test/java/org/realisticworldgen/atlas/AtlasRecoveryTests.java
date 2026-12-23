package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import static org.junit.jupiter.api.Assertions.*;

/** File format, migration, journal and rebuild behaviour of the explored atlas (R081, R019). */
class AtlasRecoveryTests {
    @TempDir Path directory;
    private static AtlasSample sample(int x,int z,int flags) {
        return new AtlasSample(x,z,90+x,72,0xff66bb88,0xff93ccaa,"example:surveyed",.3f,.8f,.4f,12,34,19,2,3,.2f,-.3f,Math.floorMod(x,7),Math.floorMod(z,4),flags);
    }
    private static Set<String> visitedGrid(AtlasStore store,int radius) throws IOException {
        var visited=new HashSet<String>();
        for(int x=-radius;x<=radius;x++) for(int z=-radius;z<=radius;z++) {store.record(sample(x*3,z*2,AtlasSample.RIVER));visited.add(x*3+":"+z*2);}
        return visited;
    }
    private static void assertOnlyVisited(AtlasStore store,Set<String> visited) throws IOException {
        for(int lod=0;lod<=store.levels;lod++) for(var cell:store.view(0,0,lod))
            assertTrue(visited.contains(cell.sample().chunkX()+":"+cell.sample().chunkZ()),"LOD "+lod+" revealed an unvisited chunk");
    }
    @Test void freezeAndThawReplaceOldLandSamplesWithoutLosingDepthOrInventingIceAtCoarseZoom() throws IOException {
        int water=AtlasSample.WATER|AtlasSample.LAKE;
        try(var store=new AtlasStore(directory,4096,m->fail(m))) {
            for(int x=0;x<2;x++) for(int z=0;z<2;z++) store.record(sample(x,z,AtlasSample.SNOW));
            // These two chunks represented dry snow on old clients. Replace their
            // observations and keep genuine bathymetry when the ice forms again.
            for(int x=0;x<2;x++) store.record(sample(x,0,water|AtlasSample.DEPTH_KNOWN));
            var open=store.view(0,0,1).getFirst().sample();
            assertTrue(open.has(AtlasSample.WATER));
            assertFalse(open.has(AtlasSample.SNOW));
            for(int x=0;x<2;x++) store.record(sample(x,0,water|AtlasSample.SNOW));
            var frozen=store.view(0,0,1).getFirst().sample();
            assertTrue(frozen.has(AtlasSample.WATER));
            assertTrue(frozen.has(AtlasSample.SNOW));
            assertTrue(frozen.has(AtlasSample.DEPTH_KNOWN));
            assertEquals(72,frozen.floor());
        }
        try(var store=new AtlasStore(directory,4096,m->fail(m))) {
            assertTrue(store.known(0,0).has(AtlasSample.SNOW));
            for(int x=0;x<2;x++) store.record(sample(x,0,water));
            assertFalse(store.view(0,0,1).getFirst().sample().has(AtlasSample.SNOW));
            assertEquals(4,store.explored());
        }
    }
    @Test void snowyBanksCannotFreezeANarrowOpenChannelOrThawAFrozenOne() {
        var dry=new AtlasStore.Cell(sample(0,0,0),1);
        var bank=new AtlasStore.Cell(sample(1,0,AtlasSample.SNOW),1);
        var stream=new AtlasStore.Cell(sample(0,1,AtlasSample.RIVER),1);
        var ice=new AtlasStore.Cell(sample(1,1,AtlasSample.RIVER|AtlasSample.SNOW),1);
        assertFalse(AtlasStore.summary(bank.sample(),List.of(bank,bank,bank,stream),false).has(AtlasSample.SNOW));
        assertTrue(AtlasStore.summary(dry.sample(),List.of(dry,dry,dry,ice),false).has(AtlasSample.SNOW));
    }
    @Test void samplesRoundTripBothWireVersionsAndRejectUndefinedFlags() throws IOException {
        var current=sample(5,-6,AtlasSample.WATER|AtlasSample.LAKE|AtlasSample.SNOW);
        var bytes=new ByteArrayOutputStream();current.write(new DataOutputStream(bytes));
        assertEquals(current,AtlasSample.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        var legacy=new AtlasSample(1,2,80,70,0xff112233,0xff445566,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,AtlasSample.WATER);
        bytes.reset();legacy.writeV1(new DataOutputStream(bytes));
        var read=AtlasSample.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),AtlasSample.WIRE_V1);
        assertEquals(legacy,read);assertEquals(-1,read.province());assertEquals(-1,read.boundary());
        assertThrows(IOException.class,()->current.writeV1(new DataOutputStream(new ByteArrayOutputStream())));
        assertThrows(IllegalArgumentException.class,()->new AtlasSample(0,0,0,0,0,0,"a:b",0,0,0,0,0,0,0,0,0,0,-1,-1,64));
        var scientific=sample(0,0,0).publicView();assertEquals(-1,scientific.province());assertEquals(-1,scientific.boundary());
    }
    /** Writes a genuine format-1 tile: the layout every atlas had before rivers, lakes, geology and boundaries were recorded. */
    private static void writeFormatOneTile(Path file,int sideChunks,List<AtlasSample> samples) throws IOException {
        var cells=new AtlasSample[64];
        for(var s:samples) {int x=s.chunkX()+sideChunks/2,z=s.chunkZ()+sideChunks/2;cells[(z&7)*8+(x&7)]=s;}
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        var first=samples.getFirst();
        out.writeInt(AtlasStore.MAGIC);out.writeInt(1);out.writeInt(sideChunks);out.writeInt(0);
        out.writeInt((first.chunkX()+sideChunks/2)>>3);out.writeInt((first.chunkZ()+sideChunks/2)>>3);
        for(var s:cells) {out.writeBoolean(s!=null);if(s!=null) {out.writeLong(1);s.writeV1(out);}}
        var crc=new CRC32();crc.update(bytes.toByteArray());out.writeLong(crc.getValue());
        Files.createDirectories(file.getParent());Files.write(file,bytes.toByteArray());
    }
    @Test void formatOneTilesMigrateSeedTheJournalAndRebuildTheirParents() throws IOException {
        int side=4096,sideChunks=256;
        var legacy=List.of(new AtlasSample(0,0,80,70,0xff112233,0xff445566,"minecraft:plains",.1f,.2f,.3f,4,5,6,7,1,0,0,AtlasSample.WATER|AtlasSample.DEPTH_KNOWN),
                new AtlasSample(1,0,81,81,0xff112233,0xff445566,"minecraft:plains",.1f,.2f,.3f,4,5,6,7,1,0,0,0));
        Path tile=directory.resolve("lod0/16_16.rwa");writeFormatOneTile(tile,sideChunks,legacy);
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(directory,side,warnings::add)) {
            assertTrue(Files.exists(directory.resolve("journal.rwj")),"A pre-journal store must be backfilled into a journal on open");
            assertEquals(1,store.migratedTiles());assertEquals(legacy.get(0),store.known(0,0));assertEquals(legacy.get(1),store.known(1,0));
            var report=store.rebuild();
            assertEquals(2,report.explored());assertEquals(2,store.explored());assertEquals(2,report.journalRecords());
        }
        assertTrue(warnings.isEmpty(),warnings.toString());
        try(var in=new DataInputStream(Files.newInputStream(tile))) {assertEquals(AtlasStore.MAGIC,in.readInt());assertEquals(AtlasStore.FORMAT,in.readInt());}
        try(var reopened=new AtlasStore(directory,side,s->fail(s))) {assertEquals(0,reopened.migratedTiles());assertEquals(legacy.get(0),reopened.known(0,0));}
    }
    /** A fully explored parent summarises its children so a coarse view keeps its coastline and river; a partly explored
     *  one stays exactly one visited child, and neither can be placed anywhere but a visited chunk. */
    @Test void fullyExploredParentsSummariseTheirChildren() throws IOException {
        int sea=AtlasSample.WATER|AtlasSample.DEPTH_KNOWN;
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            store.record(new AtlasSample(0,0,63,40,0xff3355aa,0xff3355aa,"minecraft:ocean",0,0,0,0,0,0,0,0,0,0,sea));
            store.record(new AtlasSample(1,0,63,44,0xff3355aa,0xff3355aa,"minecraft:ocean",0,0,0,0,0,0,0,0,0,0,sea));
            store.record(new AtlasSample(0,1,63,48,0xff3355aa,0xff3355aa,"minecraft:ocean",0,0,0,0,0,0,0,0,0,0,sea));
            var partial=store.view(0,0,1).stream().filter(c->c.sample().chunkX()<2&&c.sample().chunkZ()<2).findFirst().orElseThrow();
            assertEquals(3,partial.explored());assertEquals(40,partial.sample().floor(),1e-9,"A partial parent is one actual child");
            store.record(new AtlasSample(1,1,90,90,0xff66bb88,0xff66bb88,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,AtlasSample.RIVER));
            var full=store.view(0,0,1).stream().filter(c->c.sample().chunkX()<2&&c.sample().chunkZ()<2).findFirst().orElseThrow();
            assertEquals(4,full.explored());
            var s=full.sample();
            assertTrue(s.has(AtlasSample.WATER)&&s.has(AtlasSample.RIVER)&&s.has(AtlasSample.DEPTH_KNOWN),"Summary keeps majority water, the river inside, and known depth");
            assertEquals(63,s.height());assertEquals(44,s.floor());
            assertTrue(s.chunkX()<2&&s.chunkZ()<2&&!(s.chunkX()==1&&s.chunkZ()==1),"Placed at a visited water chunk");
            assertEquals(4,store.explored());
        }
    }
    @Test void unsupportedFutureFormatIsPreservedNotGuessed() throws IOException {
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(directory,4096,warnings::add)) {store.record(sample(0,0,0));}
        Path tile=directory.resolve("lod0/16_16.rwa");byte[] bytes=Files.readAllBytes(tile);
        ByteBuffer.wrap(bytes).putInt(4,AtlasStore.FORMAT+1);Files.write(tile,bytes);
        try(var store=new AtlasStore(directory,4096,warnings::add)) {
            assertNull(store.known(0,0));assertTrue(store.repairDue());
            try(var files=Files.list(directory.resolve("lod0"))) {assertTrue(files.anyMatch(f->f.getFileName().toString().contains(".unsupported-")));}
        }
        assertEquals(1,warnings.size());
    }
    @Test void rebuildRestoresCorruptLodZeroFromTheJournalWithoutRevealingAnything() throws IOException {
        Set<String> visited;long explored;
        try(var store=new AtlasStore(directory,16384,s->fail(s))) {visited=visitedGrid(store,4);explored=store.explored();}
        assertEquals(81,explored);
        Path tile=directory.resolve("lod0/64_64.rwa");assertTrue(Files.exists(tile));
        byte[] bytes=Files.readAllBytes(tile);bytes[60]^=0x55;Files.write(tile,bytes);
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(directory,16384,warnings::add)) {
            assertNull(store.known(0,0),"The corrupt tile must read as unknown before recovery");
            assertTrue(store.repairDue());
            var report=store.rebuild();
            assertFalse(store.repairDue());
            assertTrue(report.restoredCells()>0);assertEquals(explored,report.explored());assertEquals(explored,store.explored());
            assertEquals(sample(0,0,AtlasSample.RIVER),store.known(0,0));
            assertNull(store.known(1,1));assertNull(store.known(100,100));
            assertOnlyVisited(store,visited);
        }
        assertEquals(1,warnings.size());
    }
    @Test void quarantinedParentTilesAreRecomputedFromLodZero() throws IOException {
        Set<String> visited;
        try(var store=new AtlasStore(directory,65536,s->fail(s))) {visited=visitedGrid(store,3);}
        int levels;try(var store=new AtlasStore(directory,65536,s->fail(s))) {levels=store.levels;}
        Path root=directory.resolve("lod"+levels+"/0_0.rwa");byte[] bytes=Files.readAllBytes(root);bytes[bytes.length-3]^=1;Files.write(root,bytes);
        try(var files=Files.list(directory.resolve("lod3"))) {Files.delete(files.findFirst().orElseThrow());}
        try(var store=new AtlasStore(directory,65536,s->{})) {
            assertEquals(0,store.explored(),"A quarantined root reads as unexplored until repaired");
            store.rebuild();
            assertEquals(visited.size(),store.explored());
            assertOnlyVisited(store,visited);
        }
    }
    @Test void tornJournalTailIsTruncatedAndCompleteRecordsReplay() throws IOException {
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {for(int i=0;i<10;i++) store.record(sample(i,0,0));}
        Path journal=directory.resolve("journal.rwj");
        long intact=Files.size(journal);
        try(var out=Files.newOutputStream(journal,StandardOpenOption.APPEND)) {out.write(new byte[]{0,0,0,90,1,2,3});}
        deleteTree(directory.resolve("lod0"));
        var warnings=new ArrayList<String>();
        try(var store=new AtlasStore(directory,4096,warnings::add)) {
            var report=store.rebuild();
            assertTrue(report.tornJournal());assertEquals(10,report.journalRecords());assertEquals(10,store.explored());
            for(int i=0;i<10;i++) assertEquals(sample(i,0,0),store.known(i,0));
        }
        assertTrue(Files.size(journal)<=intact,"Compaction must not keep the torn bytes");
        assertFalse(warnings.isEmpty());
    }
    @Test void journalGrowthIsBoundedByCompaction() throws IOException {
        try(var store=new AtlasStore(directory,4096,s->fail(s))) {
            for(int round=0;round<40;round++) for(int i=0;i<50;i++) store.record(new AtlasSample(i,0,60+round,60+round,0,0,"a:b",0,0,0,0,0,0,0,0,0,0,0));
            store.flush();long grown=store.journalBytes();
            store.rebuild();
            assertTrue(store.journalBytes()*20<grown,"Rebuild compacts superseded journal records: "+store.journalBytes()+" of "+grown);
            assertEquals(50,store.explored());
        }
    }
    /** The largest planet, explored densely: a 128 x 128 chunk (2 km square) serpentine walk. Budgets from ARCHITECTURE.md:
     *  at most 256 bytes per visited chunk before LOD, bounded caches, and views that do not grow with exploration. */
    @Test void denseExplorationOnTheLargestPlanetStaysWithinStorageAndTimeBudgets() throws IOException {
        int side=128;long recordNanos,viewNanos=0;
        try(var store=new AtlasStore(directory,1_048_576,s->fail(s))) {
            long start=System.nanoTime();
            for(int z=0;z<side;z++) for(int i=0;i<side;i++) {
                int x=z%2==0?i:side-1-i;
                store.record(new AtlasSample(x-64,z-64,70+(x*z)%90,60,0xff7fa35f,0xff79c05a,"minecraft:plains",.1f,.2f,.3f,4,5,6,7,1,0,0,2,3,(x+z)%13==0?AtlasSample.WATER:0));
                assertTrue(store.cachedTiles()<=AtlasStore.MAX_TILES);
            }
            recordNanos=System.nanoTime()-start;
            for(int level=0;level<=store.levels;level++) {
                long t=System.nanoTime();var view=store.view(0,0,level);viewNanos=Math.max(viewNanos,System.nanoTime()-t);
                assertTrue(view.size()<=AtlasStore.MAX_POINTS);
            }
            assertEquals(side*side,store.explored());
        }
        long lod0=0;try(var files=Files.list(directory.resolve("lod0"))) {for(var f:files.toList()) lod0+=Files.size(f);}
        long journal=Files.size(directory.resolve("journal.rwj")),chunks=(long)side*side;
        System.out.printf(Locale.ROOT,"ATLAS DENSE side=1048576 chunks=%d record mean %.3f ms, slowest view %.2f ms, LOD0 %.1f B/chunk, journal %.1f B/chunk%n",
                chunks,recordNanos/1e6/chunks,viewNanos/1e6,lod0/(double)chunks,journal/(double)chunks);
        assertTrue(lod0<=256*chunks,"LOD 0 exceeds 256 bytes per explored chunk");
        assertTrue(journal<=256*chunks,"Journal exceeds 256 bytes per explored chunk");
        assertTrue(recordNanos/chunks<2_000_000L,"Mean record cost exceeds 2 ms");
    }
    private static void deleteTree(Path path) throws IOException {
        try(var walk=Files.walk(path)) {for(var p:walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);}
    }
}
