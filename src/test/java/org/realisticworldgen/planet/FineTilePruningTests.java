package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FineTilePruningTests {
    private static final String SUFFIX="-0123456789abcdefabcd";
    private Path base,mine;

    @BeforeEach void setup(@TempDir Path tmp) throws IOException {
        base=Files.createDirectory(tmp.toRealPath().resolve("cache"));
        mine=planet(847,1);
    }

    private Path planet(long seed,long used) throws IOException {
        var dir=Files.createDirectory(base.resolve("4096x32-"+seed+SUFFIX));
        Files.writeString(dir.resolve(".used"),Long.toString(used));
        return dir;
    }

    // Use real serialized tiles and no global cache setting.
    private static Path tile(Path dir,int x) throws Exception {
        var ctor=FineTileStore.class.getDeclaredConstructor(Path.class);
        ctor.setAccessible(true);
        var store=ctor.newInstance(dir);
        store.save(0,x,0,new FineErosion.Tile(null,null,null,null));
        var file=dir.resolve("f0_"+Math.floorDiv(x,32)+"_0").resolve("t"+x+"_0.bin");
        assertTrue(Files.isRegularFile(file));
        return file;
    }

    @Test void onlyCacheTilesInsideOwnedShardsCanBeRemoved() throws Exception {
        var current=tile(mine,0);
        var old=planet(-42,2);
        var stale=tile(old,-1);
        var sibling=Files.writeString(stale.resolveSibling("report.csv"),"keep");
        var lookalike=Files.writeString(stale.resolveSibling("t-2_0.bin"),"keep".repeat(20));
        var renamed=Files.copy(stale,stale.resolveSibling("t-3_0.bin"));
        var nested=Files.copy(stale,Files.createDirectories(stale.getParent().resolve("export/sub")).resolve("t-1_0.bin"));
        var misplaced=Files.copy(stale,Files.createDirectory(old.resolve("f0_0_0")).resolve("t-1_0.bin"));
        var unrelated=Files.createDirectory(base.resolve("reports"));
        Files.writeString(unrelated.resolve(".used"),"1");
        var report=tile(unrelated,0);
        var unmarked=tile(Files.createDirectory(base.resolve("4096x32-13"+SUFFIX)),0);
        var malformed=planet(99,3);
        Files.writeString(malformed.resolve(".used"),"invalid");
        var invalid=tile(malformed,0);
        var badKey=Files.createDirectory(base.resolve("4097x32-13"+SUFFIX));
        Files.writeString(badKey.resolve(".used"),"2");
        var outOfRange=tile(badKey,0);
        FineTileStore.prune(base,mine,0);
        assertFalse(Files.exists(stale));
        for(var kept:List.of(current,sibling,lookalike,renamed,nested,misplaced,report,unmarked,invalid,outOfRange))
            assertTrue(Files.isRegularFile(kept),kept.toString());
        assertEquals("keep",Files.readString(sibling));
    }

    @Test void unrelatedBytesDoNotCreatePressureAndTheOldestEligiblePlanetGoesFirst() throws Exception {
        var active=tile(mine,0);
        var oldest=tile(planet(Long.MIN_VALUE,2),0);
        var recent=tile(planet(0,3),0);
        long bytes=Files.size(active);
        var unrelated=Files.writeString(recent.resolveSibling("t1_0.bin"),"foreign".repeat(64));
        FineTileStore.prune(base,mine,3*bytes);
        assertTrue(Files.exists(oldest));
        FineTileStore.prune(base,mine,3*bytes-1);
        assertFalse(Files.exists(oldest));
        assertTrue(Files.exists(recent));
        assertTrue(Files.exists(active));
        assertTrue(Files.exists(unrelated));
    }

    private static Path link(Path path,Path target) throws IOException {
        try {return Files.createSymbolicLink(path,target);}
        catch(UnsupportedOperationException|IOException e) {
            assumeTrue(false,"Cannot create symbolic links here: "+e);
            throw e;
        }
    }

    @Test void linksAtTheRootPlanetMarkerShardAndFileAreNeverFollowed() throws Exception {
        var outside=Files.createDirectory(base.getParent().resolve("outside"));
        var target=outside.resolve("target");
        Files.createDirectory(target);
        var mark=Files.writeString(target.resolve(".used"),"5");
        var data=tile(target,0);
        var planetLink=link(base.resolve("4096x32-10"+SUFFIX),target);
        var other=planet(20,2);
        Files.delete(other.resolve(".used"));
        var markerLink=link(other.resolve(".used"),mark);
        var protectedTile=tile(other,0);
        var shardLink=link(planet(30,3).resolve("f0_0_0"),data.getParent());
        var fileLink=link(Files.createDirectory(planet(40,4).resolve("f0_0_0")).resolve("t0_0.bin"),data);
        var stale=tile(planet(50,5),0);
        var rootLink=link(outside.resolve("redirect"),base);
        FineTileStore.prune(rootLink,rootLink.resolve(mine.getFileName()),0);
        assertTrue(Files.exists(stale));
        FineTileStore.prune(base,mine,0);
        assertFalse(Files.exists(stale));
        for(var path:List.of(rootLink,planetLink,markerLink,shardLink,fileLink))
            assertTrue(Files.isSymbolicLink(path),path.toString());
        assertTrue(Files.exists(data));
        assertTrue(Files.exists(protectedTile));
        assertEquals("5",Files.readString(mark));
    }
}
