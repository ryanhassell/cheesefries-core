package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.riverform.MeanderGrowthLaw.*;

class NeckSelectionTests {
    private static final Station UNIFORM = new Station() {
        public double width(double u) { return 1; }
        public double sinuosity(double u) { return 1.2; }
    };

    // The exhaustive r62 walk, including first-winner ties.
    private static int[] winner(double[] x, double[] z, double[] u, Station st) {
        int n = x.length;
        if (n < 12) return null;
        double[] arc = new double[n];
        for (int i = 1; i < n; i++)
            arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        double best = NECK_GAP_W * NECK_GAP_W;
        int[] pair = null;
        for (int i = 1; i <= n - 3; i++) {
            double width = st.width(u[i]);
            for (int j = i + 1; j <= n - 2; j++) {
                if (arc[j] - arc[i] <= NECK_ARC_W * width || !st.cutoffAllowed(u[i], u[j])) continue;
                double dx = x[j] - x[i], dz = z[j] - z[i];
                double r = (dx * dx + dz * dz) / (width * width);
                if (r < best) {
                    best = r;
                    pair = new int[]{i, j};
                }
            }
        }
        return pair;
    }

    private static int check(double[] x, double[] z, Station st) {
        double[] u = new double[x.length];
        for (int i = 0; i < u.length; i++) u[i] = i;
        var expected = new ArrayList<Pending>();
        var actual = new ArrayList<Pending>();
        double[][] stations = {u};
        var result = cutNecks(x, z, u, st, 31, actual, (step, chute, px, pz) -> {
            double[] old = stations[0];
            int[] pair = winner(px, pz, old, st);
            assertNotNull(pair);
            int a = pair[0], b = pair[1];
            expected.add(new Pending(31, false, old[(a + b) / 2],
                    Arrays.copyOfRange(px, a, b + 1), Arrays.copyOfRange(pz, a, b + 1)));
            double[] next = Arrays.copyOf(old, old.length - (b - a - 1));
            System.arraycopy(old, b, next, a + 1, old.length - b);
            stations[0] = next;
        });
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            var a = expected.get(i);
            var b = actual.get(i);
            assertEquals(a.step(), b.step());
            assertFalse(b.chute());
            assertEquals(a.station(), b.station());
            assertArrayEquals(a.x(), b.x());
            assertArrayEquals(a.z(), b.z());
        }
        if (result == null) {
            assertTrue(actual.isEmpty());
            assertNull(winner(x, z, u, st));
        } else {
            assertArrayEquals(stations[0], result[2]);
            if (actual.size() < 64) assertNull(winner(result[0], result[1], result[2], st));
        }
        return actual.size();
    }

    @Test void strictGapAtTheLastEligibleNodeAndTiesAcrossGroups() {
        double[] x = new double[61], z = new double[61];
        for (int i = 0; i < x.length; i++) x[i] = (i - 1) * 5;
        x[59] = 1;
        assertEquals(0, check(x, z, UNIFORM));
        x[59] = Math.nextDown(1.);
        assertEquals(1, check(x, z, UNIFORM));
        x[59] = .5; x[18] = -.5;
        assertTrue(check(x, z, UNIFORM) > 0);
    }

    @Test void repeatedRoundedCutsWithNonuniformWidthsAndProtectedJoins() {
        var station = new Station() {
            public double width(double u) { return .4 + (u % 7) * .22; }
            public double sinuosity(double u) { return 1.8; }
            public boolean cutoffAllowed(double a, double b) { return !(a < 26 && 26 < b); }
        };
        Random random = new Random(847);
        int total = 0;
        for (int n : new int[]{11, 12, 47, 48, 49, 50, 51, 52, 63, 64, 65, 123, 177, 384}) {
            for (int trial = 0; trial < 6; trial++) {
                double[] x = new double[n], z = new double[n];
                for (int i = 0; i < n; i++) {
                    x[i] = 20014 + 9 * StrictMath.sin(i * .32) + random.nextDouble();
                    z[i] = -17423 + 5 * StrictMath.cos(i * .64) + random.nextDouble();
                }
                total += check(x, z, station);
            }
        }
        assertTrue(total > 100);
    }
}
