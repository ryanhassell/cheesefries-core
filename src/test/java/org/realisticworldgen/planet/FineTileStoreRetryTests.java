package org.realisticworldgen.planet;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class FineTileStoreRetryTests {
    private static final FineErosion.Tile EMPTY=new FineErosion.Tile(null,null,null,null);

    // Use an isolated shard root without changing rwg.tileCache or running the host cache sweep.
    private static FineTileStore store(Path dir) throws Exception {
        var constructor=FineTileStore.class.getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        return constructor.newInstance(dir);
    }

    @Test void failedDirectoryCreationDoesNotDisableLaterTiles(@TempDir Path root) throws Exception {
        var store=store(root);
        Path blocked=root.resolve("f0_0_0");
        Files.writeString(blocked,"not a directory");
        store.save(0,0,0,EMPTY);
        assertEquals(0,store.stored.get());
        Files.delete(blocked);
        store.save(0,1,1,EMPTY);
        assertEquals(EMPTY,store.load(0,1,1));
    }

    @Test void anActiveWriterRecoversAfterTheShardIsSwept(@TempDir Path root) throws Exception {
        var store=store(root);
        store.save(0,32,0,EMPTY);
        assertEquals(EMPTY,store.load(0,32,0));
        Files.move(root.resolve("f0_1_0"),root.resolve("old"));
        store.save(0,33,0,EMPTY);
        assertEquals(EMPTY,store.load(0,33,0));
    }
}
