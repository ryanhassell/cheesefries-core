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
    }
}
