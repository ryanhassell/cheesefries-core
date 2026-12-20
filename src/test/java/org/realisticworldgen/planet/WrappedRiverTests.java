package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WrappedRiverTests {
    private static final class Fixture {
        static final PlanetModel MODEL = new PlanetModel(847, new PlanetConfig(
                8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
    }

    @Test
    void wrappedBlockRangeIsHalfOpenAndOtherLayoutsAreUntouched() {
        for (var topology : PlanetConfig.Topology.values()) {
            var g = new PlanetGrid(new PlanetConfig(8192, 128, 32, .7, 1, .45, 63, topology, true));
            for (int x : new int[]{Integer.MIN_VALUE, -12289, -4097, -4096, 0, 4095, 4096, 12288, Integer.MAX_VALUE}) {
                int expected = topology == PlanetConfig.Topology.WRAPPED
                        ? (int) Math.floorMod(x + 4096L, 8192L) - 4096 : x;
                assertEquals(expected, g.wrapBlock(x));
            }
        }
    }

    @Test
    void rapidMaterialAndBoulderLiftUseTheTerrainCopyOfTheColumn() {
        var model = Fixture.MODEL;
        int side = model.config.side(), checked = 0, boulders = 0;
        for (int dx = -7; dx <= 7; dx++) for (int dz = -7; dz <= 7; dz++) {
            int x = -196 + dx, z = -2506 + dz;
            var sample = model.column(x, z);
            var bed = RiverRapidBeds.at(model, x, z, sample);
            if (!bed.present()) continue;
            checked++;
            if (bed.lift() >= 0) boulders++;
            assertEquals(sample.channelDistance(), bed.ratio(), 1e-8);
            assertEquals(model.rivers.boulderLift(model.seed, bed.reach(), bed.parameter(),
                    sample.channelDistance(), x, z), bed.lift());
            assertEquals(bed, RiverRapidBeds.at(model, x + side, z - side));
            assertEquals(bed, RiverRapidBeds.at(model, x - 2 * side, z, sample));
        }
        assertTrue(checked > 0 && boulders > 0);
    }

    @Test
    void translatedCurrentQueriesReuseTheOriginalChunk() {
        var m = Fixture.MODEL;
        var c = RiverCurrents.of(m);
        int side = m.config.side(), x = 704, z = -3984, wet = 0;
        c.column(x, z);
        c.flow(x, z);
        long misses = m.columnCache().misses();
        for (int i = 0; i < 256; i++) {
            int u = x + i % 16, v = z + i / 16;
            var current = c.column(u, v);
            var flow = c.flow(u, v);
            if (flow.present()) wet++;
            assertSame(current, c.column(u - side, v + side));
            assertSame(flow, c.flow(u + 2 * side, v - side));
        }
        assertTrue(wet > 0);
        if (ColumnCache.statsEnabled()) assertEquals(misses, m.columnCache().misses());
        var chunk = RiverFlowChunk.build((x + side) / 16, (z - side) / 16, 123, c);
        assertEquals((x + side) / 16, chunk.chunkX());
        assertEquals((z - side) / 16, chunk.chunkZ());
        assertEquals(wet, chunk.columnCount());
    }
}
