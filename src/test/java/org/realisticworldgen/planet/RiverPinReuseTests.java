package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.FineErosion.*;

class RiverPinReuseTests {
    @Test void wholeTileRejectsOnlyWhenEveryEdgeProjectionRejects() {
        double x = -252, z = 3844, span = (N - 1) * CELL;
        double last = x + span + OUTSIDE + 1;
        assertTrue(point(last, z).reachesTile(x, z, OUTSIDE));
        assertFalse(point(Math.nextUp(last), z).reachesTile(x, z, OUTSIDE));
        assertTrue(point(Double.NaN, z).reachesTile(x, z, OUTSIDE));
        var random = new SplittableRandom(847);
        var out = new double[2];
        int rejected = 0;
        for (int i = 0; i < 512; i++) {
            double a = x + random.nextDouble(-span, 2 * span);
            double b = z + random.nextDouble(-span, 2 * span);
            var chain = new Chain(new double[]{a, a + 111}, new double[]{b, b - 89});
            if (chain.reachesTile(x, z, OUTSIDE)) continue;
            rejected++;
            for (int k = 0; k < N; k++) {
                assertFalse(chain.project(x, z + k * CELL, OUTSIDE, out));
                assertFalse(chain.project(x + span, z + k * CELL, OUTSIDE, out));
                assertFalse(chain.project(x + k * CELL, z, OUTSIDE, out));
                assertFalse(chain.project(x + k * CELL, z + span, OUTSIDE, out));
            }
        }
        assertTrue(rejected > 0);
    }

    private static Chain point(double x, double z) {
        return new Chain(new double[]{x, x}, new double[]{z, z});
    }

    private static double[] fill(double v) {
        double[] a = new double[N * N];
        Arrays.fill(a, v);
        return a;
    }

    @Test void wrappedTileEdgesAgreeWithIndependentReconstruction() throws ReflectiveOperationException {
        var model = new PlanetModel(-8017371772679740918L, new PlanetConfig(4096, 32, 16,
                .52, 1.1, .45, 63, PlanetConfig.Topology.WRAPPED, true, 2.5, .75));
        var erosion = new FineErosion(model);
        var prepare = FineErosion.class.getDeclaredMethod("riverPins", int.class, double.class, double.class,
                double[].class, double[].class, double[].class, float[].class, float[].class, double[].class);
        var edge = FineErosion.class.getDeclaredMethod("boundaryCones", int.class, double.class, double.class,
                double[].class, double[].class, float[].class, double[].class, Map.class);
        prepare.setAccessible(true);
        edge.setAccessible(true);
        int hits = 0, pinned = 0;
        for (int tx : new int[]{0, 7}) {
            double x = tx * TILE - MARGIN + CELL * .5, z = -MARGIN + CELL * .5;
            double[] ground = fill(1024);
            float[] slopes = new float[N * N];
            Arrays.fill(slopes, .75f);
            var map = (Map<?, ?>) prepare.invoke(erosion, 0, x, z, fill(Double.NaN),
                    fill(Double.NEGATIVE_INFINITY), fill(Double.POSITIVE_INFINITY), slopes, new float[N * N], ground);
            hits += map.size();
            double[] rebuilt = fill(Double.NaN), reused = fill(Double.NaN);
            edge.invoke(erosion, 0, x, z, rebuilt, ground, slopes, fill(0), Map.of());
            edge.invoke(erosion, 0, x, z, reused, ground, slopes, fill(0), map);
            for (int i = 0; i < rebuilt.length; i++) {
                assertEquals(Double.doubleToRawLongBits(rebuilt[i]), Double.doubleToRawLongBits(reused[i]));
                if (Double.isFinite(reused[i])) pinned++;
            }
        }
        assertTrue(hits > 0 && pinned > 0);
    }
}
