package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasReadAheadTests {
    @TempDir Path directory;

    private static AtlasSample sample(int x,int z) {
        return new AtlasSample(x,z,64,63,0xff158000,0xff198900,"minecraft:plains",.7f,.6f,0,0,0,0,0,0,0,0,0);
    }
    private static void seed(Path path,List<AtlasSample> points) throws IOException {
        try(var store=new AtlasStore(path,16384,m->fail(m))) {
            for(var point:points) store.record(point);
        }
    }
    private static List<AtlasSample> samples(List<AtlasStore.Cell> cells) {
        return cells.stream().map(AtlasStore.Cell::sample).toList();
    }

    @Test void partialWrappedPrefixCannotReadOrQuarantineATileInTheGap() throws Exception {
        var points=List.of(sample(-512,-32),sample(-510,-32),sample(451,-32),sample(511,-32));
        seed(directory,points);
        // The first three columns are 0..2. The next visible column is 963, not 8.
        Path hidden=directory.resolve("lod0/1_60.rwa");
        Files.write(hidden,new byte[]{42});
        try(var pool=new ForkJoinPool(1);var store=new AtlasStore(directory,16384,m->fail(m))) {
            assertEquals(963,AtlasStore.viewOrigin(1024,7728,0,0,true)[0]);
            var view=store.view(7728,0,0,true,pool);
            assertEquals(points,samples(view));
            assertEquals(view,store.view(7728,0,0,true));
            assertEquals(1+9*8,store.cachedTiles());
            assertFalse(store.repairDue());
            assertArrayEquals(new byte[]{42},Files.readAllBytes(hidden));
        }
    }

    @Test void readAheadPreservesDamagedAndFutureFilesAndRepairsFromTheJournalOnTheOwner() throws Exception {
        var points=List.of(sample(-32,-32),sample(-24,-32));
        Thread owner=Thread.currentThread();
        try(var pool=new ForkJoinPool(1)) {
            for(String kind:List.of("oversized","truncated","checksum","unsupported")) {
                Path path=directory.resolve(kind);
                seed(path,points);
                Path next=path.resolve("lod0/61_60.rwa");
                byte[] damage=Files.readAllBytes(next);
                switch(kind) {
                    case "oversized" -> damage=Arrays.copyOf(damage,AtlasStore.MAX_TILE_BYTES+1);
                    case "truncated" -> damage=Arrays.copyOf(damage,31);
                    case "checksum" -> damage[damage.length-1]^=1;
                    case "unsupported" -> ByteBuffer.wrap(damage).putInt(4,AtlasStore.FORMAT+1);
                }
                Files.write(next,damage);
                var warnings=new ArrayList<String>();
                try(var store=new AtlasStore(path,16384,m->{assertSame(owner,Thread.currentThread());warnings.add(m);})) {
                    assertEquals(points.subList(0,1),samples(store.view(0,0,0,true,pool)));
                    assertTrue(store.repairDue());
                    assertEquals(1,warnings.size());
                    String suffix=kind.equals("unsupported")?".unsupported-":".corrupt-";
                    try(var files=Files.list(next.getParent())) {
                        var backup=files.filter(p->p.toString().startsWith(next+suffix)).findFirst().orElseThrow();
                        assertArrayEquals(damage,Files.readAllBytes(backup));
                    }
                    assertEquals(2,store.rebuild().explored());
                    assertFalse(store.repairDue());
                    assertEquals(points,samples(store.view(0,0,0,true,pool)));
                }
            }
        }
    }

    @Test void aDirtyNeighbourIsNeverReplacedByOldBytesEvenAtTheCacheLimit() throws Exception {
        var a=sample(-32,-32);var b=sample(-24,-32);var extra=sample(-23,-32);
        seed(directory,List.of(a,b));
        try(var pool=new ForkJoinPool(1);var store=new AtlasStore(directory,16384,m->fail(m))) {
            store.view(2048,2048,0,true,pool);
            store.view(-2048,-2048,0,true,pool);
            store.record(extra);
            assertEquals(List.of(a,b,extra),samples(store.view(0,0,0,true,pool)));
            assertEquals(AtlasStore.MAX_TILES,store.cachedTiles());
        }
        try(var store=new AtlasStore(directory,16384,m->fail(m))) {
            assertEquals(extra,store.known(-23,-32));
        }
    }

    @Test void rejectedOrAbandonedSubmissionsCannotStrandTheOwner() throws Exception {
        var points=List.of(sample(-32,-32),sample(-24,-32));
        seed(directory,points);
        for(boolean reject:List.of(true,false)) {
            var submitted=new ArrayList<Runnable>();
            try(var pool=new ForkJoinPool(1) {
                    @Override public void execute(Runnable task) {
                        submitted.add(task);
                        if(reject) throw new RejectedExecutionException();
                    }
                };var store=new AtlasStore(directory,16384,m->fail(m))) {
                assertEquals(points,samples(store.view(0,0,0,false,pool)));
                assertFalse(submitted.isEmpty());
                if(!reject) for(var task:submitted) assertTrue(((Future<?>)task).isDone());
            }
        }
    }
}
