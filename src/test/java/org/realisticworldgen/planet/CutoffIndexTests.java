package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CutoffIndexTests {
    @Test void wrappedCutoffKeepsWidthAndCoverageAcrossNegativeBuckets() {
        var model = new PlanetModel(-8017371772679740918L, new PlanetConfig(
                8192, 80, 32, .7, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
        var meanders = model.rivers.smallMeanders();
        long runs = meanders.runs.get();
        var index = CutoffLoops.of(model);
        assertEquals(runs, meanders.runs.get(), "building the index must not run new channel simulations");
        var found = index.near(-1715, 3247);
        assertEquals(1, found.size());
        var loop = found.getFirst();
        assertTrue(loop.pond());
        assertEquals(40, loop.seg());
        assertEquals(0, loop.index());
        assertEquals(0x403266ec95010fa0L, Double.doubleToRawLongBits(loop.width()));

        // Preserve the original bucket coverage, including the unindexed corner of the padded box.
        int matches = 0;
        for (int z = 3245; z <= 3400; z++) for (int x = -1717; x <= -1568; x++) {
            var near = index.near(x, z);
            if (near.isEmpty()) continue;
            assertEquals(1, near.size());
            assertSame(loop, near.getFirst());
            matches++;
        }
        assertEquals(21975, matches);
        assertArrayEquals(new int[]{1, 0}, index.census());
    }
}
