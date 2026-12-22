package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverCurrentSamplingTests {
    @Test
    void aNearbyRiverDoesNotForceTerrainForAnUnownedChunk() {
        var model = new PlanetModel(847, new PlanetConfig(
                8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
        var currents = RiverCurrents.of(model);
        var cache = model.columnCache();
        int[] plans = {0};
        model.rivers.attachBraid(() -> {
            plans[0]++;
            return BraidPlan.build(model);
        });
        int x = 768, z = -3920;
        assertTrue(currents.mayHaveRiver(x / 16, z / 16));
        long tiles = model.fineErosion().tilesComputed();
        long misses = cache.misses();
        for (int i = 0; i < 256; i++) {
            int u = x + i % 16, v = z + i / 16;
            assertEquals(-1, currents.governingReach(u, v));
            assertSame(RiverCurrents.Current.NONE, currents.column(u, v));
            assertSame(RiverCurrents.Flow.NONE, currents.flow(u, v));
        }
        assertEquals(tiles, model.fineErosion().tilesComputed());
        if (ColumnCache.statsEnabled()) assertEquals(misses, cache.misses());
        assertEquals(0, plans[0], "distant reaches must not build the planet's braid plan");

        // Nearby channel hits still need the terrain exclusions and authored Y range.
        int wet = 0, excluded = 0;
        for (int i = 0; i < 256; i++) {
            int u = 704 + i % 16, v = -3984 + i / 16;
            var base = currents.column(u, v);
            var flow = currents.flow(u, v);
            assertEquals(base.present(), flow.present());
            if (!base.present()) {
                if (currents.governingReach(u, v) >= 0) excluded++;
                continue;
            }
            wet++;
            assertEquals(base.minY(), flow.minY());
            assertEquals(base.maxY(), flow.maxY());
            assertEquals(base, currents.column(u + 8192, v - 8192));
            assertEquals(flow, currents.flow(u + 8192, v - 8192));
        }
        assertEquals(47, wet);
        assertEquals(15, excluded);
        assertEquals(1, plans[0]);

        // A dry chunk sharing slot 226 with the wet one must never supply its eligibility.
        int dryX = -1008, dryZ = 720;
        assertFalse(currents.mayHaveRiver(dryX >> 4, dryZ >> 4));
        assertEquals(Noise.mix((long) dryX << 32 ^ (dryZ & 0xffffffffL)) & 255,
                Noise.mix(704L << 32 ^ (-3984L & 0xffffffffL)) & 255);
        for (boolean flowFirst : new boolean[]{true, false}) {
            assertFalse(currents.column(dryX, dryZ).present());
            assertFalse(currents.flow(dryX, dryZ).present());
            if (flowFirst) currents.flow(704, -3984);
            else currents.column(704, -3984);
            long reads = cache.hits() + cache.misses();
            int present = 0;
            for (int i = 0; i < 256; i++) {
                int u = 704 + i % 16, v = -3984 + i / 16;
                var current = currents.column(u - 8192, v);
                var flow = currents.flow(u, v + 8192);
                assertEquals(current.present(), flow.present());
                if (!current.present()) continue;
                present++;
                assertEquals(current.reach(), flow.channelKey());
                assertEquals(current.directionX(), flow.dirX());
                assertEquals(current.directionZ(), flow.dirZ());
                assertEquals(current.minY(), flow.minY());
                assertEquals(current.maxY(), flow.maxY());
            }
            assertEquals(wet, present);
            if (ColumnCache.statsEnabled()) assertTrue(cache.hits() + cache.misses() - reads <= wet,
                    "the second reader visited an excluded column");
        }
    }
}
