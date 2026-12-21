package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.FineErosion.*;

class EdgeFloorTests {
    private static void same(double[] expected, double[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++)
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]));
    }

    @Test void edgeDatumMatchesFullPlanationAndSkippedAxesMissEveryPerimeterCell() {
        var m = new PlanetModel(-8017371772679740918L, new PlanetConfig(4096, 32, 16,
                .52, 1.1, .45, 63, PlanetConfig.Topology.WRAPPED, true, 2.5, .75));
        var erosion = new FineErosion(m);
        int skipped = 0, kept = 0, hits = 0;
        double[] near = new double[2], where = new double[4], light = new double[2], result = new double[4];
        for (int tx : new int[] {0, 7}) {
            double lo = tx * TILE - MARGIN, loZ = -MARGIN;
            for (int slot = 0; slot < m.valleyFloors.reachCount(); slot++) {
                var full = erosion.reachForTile(slot, 0, tx, 0);
                var edge = erosion.edgeFloor(slot, 0, lo, lo + N * CELL, loZ, loZ + N * CELL);
                assertNotNull(full);
                if (edge == null) skipped++;
                else {
                    kept++;
                    same(full.held, edge.held());
                    same(full.f, edge.f());
                    same(full.chain.px, edge.chain().px);
                    same(full.chain.pz, edge.chain().pz);
                }
                for (int side = 0; side < 4; side++) for (int q = 0; q < N; q++) {
                    double x = lo + CELL * .5 + CELL * (side < 2 ? q : (side - 2) * (N - 1));
                    double z = loZ + CELL * .5 + CELL * (side < 2 ? side * (N - 1) : q);
                    boolean expected = FloorPlaning.locate(full, x, z, OUTSIDE, near, where);
                    assertEquals(expected, edge != null && FloorPlaning.locate(edge.chain(), x, z, OUTSIDE, light, result));
                    if (expected) {
                        hits++;
                        same(near, light);
                        same(where, result);
                    }
                }
            }
        }
        assertTrue(skipped > 0 && kept > 0 && hits > 0);
    }
}
