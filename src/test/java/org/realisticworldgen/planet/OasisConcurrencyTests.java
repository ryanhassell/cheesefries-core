package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@Isolated
class OasisConcurrencyTests {
    @Test void distantPondCanFinishWhileFirstTileIsStillBeingBuilt() throws Exception {
        // A disk hit would bypass the erosion callback entirely.
        String cache = System.clearProperty("rwg.tileCache");
        var old = FineErosion.probe;
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var firstTile = new AtomicBoolean(true);
        try (var workers = Executors.newFixedThreadPool(3)) {
            var model = new PlanetModel(847, PlanetConfig.Size.SMALL.config());
            model.prepareSampler();
            var water = model.oases();
            var ponds = water.oases();
            // Generation 239 changes the first basin's spill height. Serial levels on Small 847 are 90, 84 and 91.
            assertEquals(3, ponds.size());
            FineErosion.probe = tile -> {
                if (!firstTile.compareAndSet(true, false)) return;
                started.countDown();
                try {
                    if (!resume.await(20, TimeUnit.SECONDS)) throw new AssertionError("Reader never resumed");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
            };
            var first = workers.submit(() -> water.level(ponds.get(0)));
            try {
                assertTrue(started.await(10, TimeUnit.SECONDS), "Expected a cold tile");
                var same = workers.submit(() -> water.level(ponds.get(0)));
                var distant = workers.submit(() -> water.level(ponds.get(1)));
                assertEquals(84, distant.get(5, TimeUnit.SECONDS));
                assertFalse(first.isDone());
                resume.countDown();
                assertEquals(90, same.get(5, TimeUnit.SECONDS));
            } finally {
                resume.countDown();
            }
            assertEquals(90, first.get(5, TimeUnit.SECONDS));
            assertEquals(91, water.level(ponds.get(2)));
            assertEquals(90, water.level(ponds.get(0)));
        } finally {
            FineErosion.probe = old;
            if (cache != null) System.setProperty("rwg.tileCache", cache);
        }
    }
}
