package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class ColumnCollisionTests {
    private static final class Fixture {
        static final PlanetModel MODEL = new PlanetModel(847, new PlanetConfig(
                12288, 64, 16, .52, 1.15, .45, 63, PlanetConfig.Topology.WRAPPED, true, 2.5, .75));
    }

    // Three columns in one travel neighbourhood with the same low 16 hash bits.
    private static final int[] X = {-4416, -4396, -4356};
    private static final int[] Z = {4426, 4413, 4444};

    @Test void twoCollidingColumnsSurviveAlternatingSurfaceAndOwnerReads() {
        var m = Fixture.MODEL;
        for (int capacity : new int[]{ColumnCache.MIN_SIZE, ColumnCache.DEFAULT_SIZE}) {
            var cache = new ColumnCache(capacity);
            var first = cache.get(X[0], Z[0], m);
            var second = cache.get(X[1], Z[1], m);
            assertNotSame(first, second);
            for (int i = 0; i < 10; i++) {
                assertEquals(m.channelOwner(X[0], Z[0]), cache.owner(X[0], Z[0], m));
                assertSame(first, cache.get(X[0] + m.config.side(), Z[0], m));
                assertSame(second, cache.get(X[1], Z[1] - m.config.side(), m));
            }
            if (ColumnCache.statsEnabled()) assertEquals(2, cache.misses());
            assertEquals(capacity, cache.size());
        }
    }

    @Test void evictionUnderContentionPreservesEachSampleAndOwner() throws Exception {
        var m = Fixture.MODEL;
        var cache = new ColumnCache(ColumnCache.MIN_SIZE);
        var expected = new PlanetModel.Sample[3];
        long[] owner = new long[3], out = new long[1];
        for (int i = 0; i < 3; i++) {
            expected[i] = m.sample(X[i], Z[i], out);
            owner[i] = out[0];
        }
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<?>>();
        try (var pool = Executors.newFixedThreadPool(3)) {
            for (int worker = 0; worker < 3; worker++) {
                int offset = worker;
                results.add(pool.submit(() -> {
                    start.await();
                    for (int step = 0; step < 150; step++) {
                        int i = (step + offset) % 3;
                        assertEquals(expected[i], cache.get(X[i], Z[i], m));
                        assertEquals(owner[i], cache.owner(X[i], Z[i], m));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var result : results) result.get();
        }
    }
}
