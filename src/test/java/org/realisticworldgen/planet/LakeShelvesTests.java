package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LakeShelvesTests {
    private static final PlanetGrid GRID = new PlanetGrid(new PlanetConfig(4096, 64, 8, .7, 1, .45, 63,
            PlanetConfig.Topology.BOUNDED, true));
    private static final int CENTRE = GRID.index(0, 33, 32);

    private static float[] field(float value) {
        float[] a = new float[GRID.count];
        Arrays.fill(a, value);
        return a;
    }

    // An inland valley with one low pass to the western sea, and a tributary from the east.
    private static float[] valley(int radius, int level, boolean flat) {
        float[] h = field(level + 27);
        for (int i = 0; i < h.length; i++) {
            int x = GRID.x(i), z = GRID.z(i);
            double r = Math.hypot(x - 33, z - 32) / radius;
            if (x < 5) h[i] = 58;
            else if (r < 1) h[i] = (float)(level - Math.min(44, level - 64) * (flat ? 1 : 1 - r * r));
            else if (z == 32) h[i] = x < 33 ? Math.max(64, level - (33 - radius - x)) : level + (x - 33 - radius) * 2;
        }
        return h;
    }

    @Test void banksDrainAndTheLakeStillSpillsThroughItsOriginalPass() {
        var h = valley(13, 121, false);
        var original = h.clone();
        var moisture = field(.65f);
        var cold = field(-.6f);
        var before = new LakeGraph(GRID, h, new Drainage(GRID, h, moisture, 63, true), 63);
        var lake = before.lakes().get(before.lake(CENTRE));

        LakeShelves.shape(GRID, h, moisture, cold);
        var repeated = original.clone();
        LakeShelves.shape(GRID, repeated, moisture, cold);
        assertArrayEquals(h, repeated);
        var drainage = new Drainage(GRID, h, moisture, 63, true);
        var after = new LakeGraph(GRID, h, drainage, 63);
        var pool = after.lakes().get(after.lake(CENTRE));
        assertEquals(lake.outlet(), pool.outlet());
        assertEquals(lake.level(), pool.level());
        assertTrue(pool.area() > .25 * lake.area() && pool.area() < .42 * lake.area());
        assertTrue(h[CENTRE] < pool.level() - 5);
        int banks = 0;
        for (int i = 0; i < GRID.count; i++) {
            if (before.lake(i) != lake.id() || original[i] >= lake.level()) {
                assertEquals(original[i], h[i], "Moved dry land or ocean");
                continue;
            }
            assertTrue(h[i] >= original[i], "Excavated the old lake");
            if (h[i] > pool.level() + 2) {
                banks++;
                assertTrue(h[drainage.downstream(i)] < h[i], "Raised a local sink");
            }
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int j = GRID.neighbor(i, dx, dz);
                if (before.lake(j) == lake.id() && original[j] < lake.level())
                    assertTrue(Math.abs(h[j] - h[i]) <= .45 * GRID.config.cellWidth());
            }
        }
        assertTrue(banks > lake.area() / 4, "Expected exposed sloping banks");
    }

    @Test void aFlatBedKeepsItsInteriorAndDrainsAtTheEdge() {
        var h = valley(13, 121, true);
        LakeShelves.shape(GRID, h, field(.65f), field(-.6f));
        assertTrue(h[CENTRE] < 121);
        assertTrue(h[GRID.neighbor(CENTRE, 0, -12)] > 122);
    }

    @Test void smallCoastalAndClosedLakesAreUnchanged() {
        for (var h : new float[][]{valley(4, 121, false), valley(13, 68, false)}) {
            var before = h.clone();
            LakeShelves.shape(GRID, h, field(.65f), field(-.6f));
            assertArrayEquals(before, h);
        }
        var h = valley(13, 121, false);
        var before = h.clone();
        LakeShelves.shape(GRID, h, field(.10f), field(.5f));
        assertArrayEquals(before, h);
    }
}
