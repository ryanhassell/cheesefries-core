package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FineTileIOTests {
    private static final FineErosion.Tile EMPTY=new FineErosion.Tile(null,null,null,null);
    private FineTileStore store;
    private Path outside,shard;

    @BeforeEach void setup(@TempDir Path tmp) throws Exception {
        // Exercise only disposable paths, without running a sweep or changing the global cache root.
        Path root=tmp.toRealPath();
        outside=Files.createDirectory(root.resolve("outside"));
        var dir=Files.createDirectory(root.resolve("planet"));
        shard=Files.createDirectory(dir.resolve("f0_0_0"));
        var ctor=FineTileStore.class.getDeclaredConstructor(Path.class);
        ctor.setAccessible(true);
        store=ctor.newInstance(dir);
    }

    @Test void missesCannotDeleteOrReplaceAnUnrecognizedOccupant() throws Exception {
        Path read=Files.writeString(shard.resolve("t0_0.bin"),"unrelated");
        Path write=Files.writeString(shard.resolve("t1_0.bin"),"report".repeat(12));
        Path folder=Files.createDirectory(shard.resolve("t2_0.bin"));
        Path nested=Files.writeString(folder.resolve("report"),"keep");
        assertNull(store.load(0,0,0));
        assertEquals("unrelated",Files.readString(read));
        for(int i=0;i<=2;i++) store.save(0,i,0,EMPTY);
        assertEquals("unrelated",Files.readString(read));
        assertEquals("report".repeat(12),Files.readString(write));
        assertEquals("keep",Files.readString(nested));
        assertEquals(0,store.stored.get());
        store.save(0,3,0,EMPTY);
        assertEquals(EMPTY,store.load(0,3,0));
    }

    @Test void oversizedFilesAreSkippedAndLeftIntact() throws Exception {
        Path file=shard.resolve("t0_0.bin");
        long size=1024+20L*FineErosion.SIDE*FineErosion.SIDE;
        try(var channel=Files.newByteChannel(file,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
            channel.position(size-1);
            channel.write(ByteBuffer.wrap(new byte[]{1}));
        }
        assertNull(store.load(0,0,0));
        store.save(0,0,0,EMPTY);
        assertEquals(size,Files.size(file));
    }

    @Test void recognizableDamageIsRepairedOnlyWhenTheReplacementIsReady() throws Exception {
        Path file=shard.resolve("t0_0.bin");
        var tile=new FineErosion.Tile(new float[FineErosion.SIDE*FineErosion.SIDE],null,null,null);
        store.save(0,0,0,tile);
        byte[] expected=Files.readAllBytes(file);
        for(int offset:new int[]{12,32,expected.length-1,-1}) {
            byte[] damaged=offset<0?Arrays.copyOf(expected,21):expected.clone();
            if(offset>=0) damaged[offset]^=1;
            Files.write(file,damaged);
            assertNull(store.load(0,0,0));
            assertArrayEquals(damaged,Files.readAllBytes(file));
            store.save(0,0,0,tile);
            assertArrayEquals(expected,Files.readAllBytes(file));
            assertArrayEquals(tile.change(),store.load(0,0,0).change());
        }
    }

    @Test void anUnrelatedHardLinkRemainsLinkedToItsOriginalFile() throws Exception {
        Path other=Files.writeString(outside.resolve("source"),"untouched");
        Path link=shard.resolve("t0_0.bin");
        try {Files.createLink(link,other);}
        catch(UnsupportedOperationException|IOException e) {assumeTrue(false,e.toString());}
        assertNull(store.load(0,0,0));
        store.save(0,0,0,EMPTY);
        assertTrue(Files.isSameFile(link,other));
        assertEquals("untouched",Files.readString(other));
    }

    @Test void aLinkedTileOrRedirectedShardCannotServeOrReceiveData() throws Exception {
        store.save(0,0,0,EMPTY);
        Path original=Files.move(shard.resolve("t0_0.bin"),outside.resolve("t0_0.bin"));
        Path linked=shard.resolve("t0_0.bin");
        try {Files.createSymbolicLink(linked,original);}
        catch(UnsupportedOperationException|IOException e) {assumeTrue(false,e.toString());}
        assertNull(store.load(0,0,0));
        store.save(0,0,0,EMPTY);
        assertTrue(Files.isSymbolicLink(linked));
        Files.delete(linked);
        Files.delete(shard);
        Files.createSymbolicLink(shard,outside);
        assertNull(store.load(0,0,0));
        store.save(0,1,0,EMPTY);
        assertTrue(Files.notExists(outside.resolve("t1_0.bin")));
        assertTrue(Files.exists(original));
    }
}
