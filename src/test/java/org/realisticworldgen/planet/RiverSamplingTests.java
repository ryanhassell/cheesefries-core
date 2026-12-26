package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverType;

import static org.junit.jupiter.api.Assertions.*;

class RiverSamplingTests {
    private static final class Fixture {
        static final PlanetModel MODEL = new PlanetModel(847, new PlanetConfig(
                8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
    }

    @Test
    void bedAxisUsesTheSameCopyOfTheReachAsTheProjection() {
        var m = Fixture.MODEL;
        int side = m.config.side(), half = side / 2, seam = 0;
        for (int cell = 0; cell < m.grid.count; cell++) {
            if (!m.rivers.contains(cell)) continue;
            for (double t : new double[]{0, .5, 1}) {
                var f = RiverTypes.frame(m, cell, t);
                int x = (int) Math.round(f[0]), z = (int) Math.round(f[1]);
                double expected = (x - f[0]) * f[2] + (z - f[1]) * f[3];
                int cx = Math.floorMod(x + half, side) - half;
                int cz = Math.floorMod(z + half, side) - half;
                if (cx != x || cz != z) seam++;
                assertEquals(expected, RiverTypes.lateral(m, cell, t, cx, cz), 1e-8);
                assertEquals(expected, RiverTypes.lateral(m, cell, t, x + side, z), 1e-8);
                assertEquals(expected, RiverTypes.lateral(m, cell, t, x, z - side), 1e-8);
            }
        }
        assertTrue(seam > 0);
    }

    @Test
    void widthRejectionPrecedesAllBedAndBankReadsEvenWhenOnlyTheEndIsWide() {
        var m = Fixture.MODEL;
        var cache = m.columnCache();
        for (int cell : new int[]{2227, 80}) {
            assertTrue(m.rivers.contains(cell));
            assertEquals(cell == 2227, 2 * m.rivers.width(cell, 0, 0) > RiverTypes.TUFA_MAX_WIDTH);
            assertTrue(2 * m.rivers.width(cell, 1, 0) > RiverTypes.TUFA_MAX_WIDTH);
            long reads = cache.hits() + cache.misses();
            var dams = RiverTypes.buildTufaDams(m, cell);
            assertTrue(dams.isEmpty());
            assertEquals(m.rivers.reachLength(cell), dams.length());
            // The isolated performance test also enables ColumnCache.STATS_PROPERTY.
            if (ColumnCache.statsEnabled()) assertEquals(reads, cache.hits() + cache.misses());
        }
    }

    @Test
    void riverReportRespectsTufaWidthAcrossTheWholeReach() {
        var m = Fixture.MODEL;
        var cache = m.columnCache();
        long reads = cache.hits() + cache.misses();
        // 2227 is already wide at the head. Reach 80 only widens downstream.
        for (int cell : new int[]{2227, 80})
            assertEquals("without tufa rims (reach too wide)", RiverTypes.bedDescription(RiverType.TUFA, m.rivers, cell));
        assertEquals("tufa", RiverTypes.bedDescription(RiverType.TUFA, m.rivers, 203));
        assertEquals("cobble", RiverTypes.bedDescription(RiverType.LAKE_CHAIN, m.rivers, 80));
        if (ColumnCache.statsEnabled()) assertEquals(reads, cache.hits() + cache.misses());
    }

    @Test
    void narrowReachKeepsItsRealDamSites() {
        var m = Fixture.MODEL;
        var dams = RiverTypes.buildTufaDams(m, 203);
        assertArrayEquals(new double[]{6.962282034, 42.768303924, 59.676703149, 75.669576522, 90.377793812},
                dams.sites(), 1e-8);
    }
}
