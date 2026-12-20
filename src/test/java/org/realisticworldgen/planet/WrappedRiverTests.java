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
    void currentAndFlowChunksAgreeWithTheWetBedAcrossTheWorldEdge() {
        var m = Fixture.MODEL;
        var c = RiverCurrents.of(m);
        int half = m.config.side() / 2;
        int wet = 0, pairs = 0;
        for (int x0 : new int[]{576, 944}) {
            var south = RiverFlowChunk.build(x0 / 16, half / 16 - 1, 1, c);
            var north = RiverFlowChunk.build(x0 / 16, -half / 16, 1, c);
            for (int x = x0; x < x0 + 16; x++) {
                for (int dz = -2; dz < 2; dz++) {
                    int z = half + dz;
                    var s = m.column(x, z);
                    var f = c.flow(x, z);
                    var cur = c.column(x, z);
                    int local = Math.floorMod(z, 16) * 16 + x - x0;
                    var chunk = dz < 0 ? south : north;
                    assertEquals(s, m.column(x, z - m.config.side()));
                    assertEquals(f, c.flow(x, z - m.config.side()));
                    assertEquals(f.present(), cur.present());
                    assertEquals(f.present(), chunk.present(local));
                    // Both small reaches have no lakes or falls in this window.
                    boolean water = s.channelDistance() < 1 && s.top(63) < Math.floor(s.riverWater());
                    assertEquals(water, f.present(), () -> x0 + "," + z);
                    if (!water) continue;
                    wet++;
                    assertEquals(m.channelOwner(x, z), f.channelKey());
                    assertEquals(cur.reach(), chunk.scaleKey(local));
                    assertEquals(s.top(63) + 1, chunk.minY(local));
                    assertEquals((int) Math.floor(s.riverWater()), chunk.maxY(local));
                    assertEquals(f.dirX(), chunk.dirX(local), .00006);
                    assertEquals(f.dirZ(), chunk.dirZ(local), .00006);
                }
                var a = c.flow(x, half - 1);
                var b = c.flow(x, -half);
                if (!a.present() || !b.present()) continue;
                pairs++;
                assertEquals(a.channelKey(), b.channelKey());
                assertTrue(a.dirX() * b.dirX() + a.dirZ() * b.dirZ() > .95);
            }
        }
        assertEquals(32, wet);
        assertEquals(8, pairs);
    }

    @Test
    void translatedColumnsAndOwnersShareOneEntryAtTheSeam() {
        var m = Fixture.MODEL;
        int side = m.config.side();
        for (int z = -4096; z < -4092; z++) {
            var s = m.column(580, z);
            long owner = m.channelOwner(580, z);
            long misses = m.columnCache().misses();
            assertEquals(owner, m.channelOwner(580 - side, z + side));
            assertSame(s, m.column(580 + side, z - side));
            if (ColumnCache.statsEnabled()) assertEquals(misses, m.columnCache().misses());
        }
    }

    @Test
    void integerAliasesAreFoldedBeforeDivisionEvenOnCustomWorldSizes() {
        int side = 8208;
        var m = new PlanetModel(847, new PlanetConfig(
                side, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
        int x = 576, z = 4102;
        var expected = m.sample(x, z);
        int u = x + 2 * side, v = z - 2 * side;
        assertEquals(expected, m.sample(u, v));
        long[] owner = new long[1];
        assertEquals(expected, m.sample(u, v, owner));
        // Fill from the distant copy first. Its coordinates cannot change the canonical result.
        var copy = m.column(u, v);
        assertEquals(expected, copy);
        assertSame(copy, m.column(x, z));
        assertEquals(owner[0], m.channelOwner(u, v));
        assertEquals(m.channelOwner(x, z), m.channelOwner(u, v));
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
