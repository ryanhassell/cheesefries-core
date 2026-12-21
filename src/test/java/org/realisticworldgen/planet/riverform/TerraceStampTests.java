package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.riverform.TerraceFragmentLaw.*;

class TerraceStampTests {
    // Independent forward scan. Allow every later hit to replace the date, with
    // no early exits or raster window optimizations.
    private static int[] forward(Input in) {
        var g = in.grid();
        int[] date = new int[g.size()];
        Arrays.fill(date, -1);
        for (int k = 0; k < in.history().size(); k++) {
            var s = in.history().get(k);
            double sum = 0;
            for (double w : s.width()) sum += w;
            double wl = EDGE_WAVELENGTH_WIDTHS * (sum / s.width().length);
            for (int iy = 0; iy < g.ny(); iy++) for (int ix = 0; ix < g.nx(); ix++) {
                double x = g.cx(ix), y = g.cy(iy);
                double scale = 1 + EDGE_NOISE * noise(in.seed(), x / wl, y / wl);
                for (int i = 0; i < s.x().length; i++) {
                    double dx = x - s.x()[i], dy = y - s.y()[i];
                    double r = REWORK_HALF_WIDTHS * s.width()[i] * scale;
                    if (dx * dx + dy * dy <= r * r) date[iy * g.nx() + ix] = k;
                }
            }
        }
        return date;
    }

    @Test void newestCoverWinsIncludingRepeatedNodesAndUncoveredGround() {
        var grid = new Grid(-4, -4, 8, 16, 10);
        double[] x = {0, 8, 8, 16}, w = {10, 10, 10, 10};
        var old = new Snapshot(1, x, new double[4], w);
        var displaced = new Snapshot(4, x, new double[]{40, 40, 40, 40}, w);
        var returning = new Snapshot(9, x, new double[4], w);
        var in = new Input(grid, new float[grid.size()], List.of(old, displaced, returning),
                new double[]{6, 3, 0}, new double[4], 847);
        var date = compute(in).date();
        assertEquals(2, date[0]);
        assertEquals(1, date[5 * grid.nx()]);
        assertEquals(-1, date[grid.size() - 1]);
        assertArrayEquals(forward(in), date);
    }

    @Test void migratingBeltsKeepAllTerracesAndRisers() {
        var grid = new Grid(-80.5, -60.25, 4, 40, 32);
        int treads = 0, risers = 0;
        for (long seed : new long[]{0, 847, -8017371772679740918L}) for (boolean vary : new boolean[]{false, true}) {
            var history = new ArrayList<Snapshot>();
            double[] incision = new double[16];
            for (int k = 0; k < 16; k++) {
                double[] x = new double[21], y = new double[21], w = new double[21];
                for (int i = 0; i < x.length; i++) {
                    x[i] = -80 + i * 8;
                    y[i] = 36 - k * 4 + 8 * StrictMath.sin(i * .4 + k * .1);
                    w[i] = 9 + i % 5 + (vary ? k % 4 : 0);
                }
                history.add(new Snapshot(3 * k, x, y, w));
                incision[k] = k < 10 ? 5 : 0;
            }
            float[] ground = new float[grid.size()];
            Arrays.fill(ground, 120);
            var in = new Input(grid, ground, history, incision, new double[21], seed);
            var expected = compute(in, TerraceStampTests::forward);
            var actual = compute(in);
            assertArrayEquals(expected.date(), actual.date());
            assertArrayEquals(expected.level(), actual.level());
            assertArrayEquals(expected.surface(), actual.surface());
            assertArrayEquals(expected.riser(), actual.riser());
            assertArrayEquals(expected.patchId(), actual.patchId());
            assertEquals(expected.patches(), actual.patches());
            treads += actual.treadCells();
            for (boolean r : actual.riser()) if (r) risers++;
        }
        assertTrue(treads > 0 && risers > 0);
    }
}
