package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class CutoffIndexTests {
    private static final PlanetConfig WRAPPED = new PlanetConfig(
            8192, 80, 32, .7, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true);

    @Test void wrappedCutoffKeepsWidthAndCoverageAcrossNegativeBuckets() {
        // The original segment belongs to the pre-shelf terrain recovered for existing saves.
        var model = new PlanetModel(-8017371772679740918L, WRAPPED, s -> {}, RiverFormOptions.PRODUCTION, false);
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

    @Test void currentWrappedCutoffIndexesEveryHollowAndKeepsTheNegativeBucketGap() {
        var model = new PlanetModel(9L, WRAPPED);
        var meanders = model.rivers.smallMeanders();
        long runs = meanders.runs.get();
        var index = CutoffLoops.of(model);
        assertEquals(runs, meanders.runs.get(), "building the index must not run new channel simulations");

        // A wet neck cutoff on a present-day planet, sampled at its deepest column.
        var found = index.near(-1859, 1198);
        assertEquals(1, found.size());
        var loop = found.getFirst();
        assertTrue(loop.pond());
        assertFalse(loop.chute());
        assertEquals(38, loop.seg());
        assertEquals(0, loop.index());
        assertEquals(0x402c5d8b0cc99594L, Double.doubleToRawLongBits(loop.width()));

        var ponds = CutoffPonds.of(model);
        var pond = ponds.at(-1859, 1198);
        assertNotNull(pond);
        assertSame(loop, pond.loop);
        assertEquals(74.0, pond.water(-1859, 1198));
        assertEquals(73.0, Math.floor(pond.floor(-1859, 1198)));
        assertEquals(39, pond.wetCells());
        assertEquals(163, pond.hollowCells());

        // Two blocks of margin around the padded box. Its 9 x 24 corner falls in
        // bucket (-31, 17), just outside the channel belt. No hollow may be lost there.
        int matches = 0;
        for (int z = 1126; z <= 1247; z++) for (int x = -1931; x <= -1809; x++) {
            if (pond.hollow(x, z)) assertSame(pond, ponds.at(x, z));
            var near = index.near(x, z);
            boolean inBox = x >= -1929 && x <= -1811 && z >= 1128 && z <= 1245;
            if (!inBox || (x < -1920 && z < 1152)) {
                assertTrue(near.isEmpty());
            } else {
                assertEquals(1, near.size());
                assertSame(loop, near.getFirst());
                matches++;
            }
        }
        assertEquals(13826, matches);
        assertArrayEquals(new int[]{1, 0}, index.census());
    }
}
