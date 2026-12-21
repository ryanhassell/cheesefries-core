package org.realisticworldgen.planet.riverform;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MeanderConvergenceTests {
    // Fixed-length production arithmetic before the convergence guards.
    private static double series(double x) {
        double q = -x * x / 4, term = 1, sum = 1;
        for (int k = 1; k < 40; k++) {
            term *= q / ((double) k * k);
            sum += term;
        }
        return sum;
    }

    private static double invert(double k) {
        if (!(k > 1)) return 0;
        double lo = 0, hi = 2.404;
        for (int i = 0; i < 60; i++) {
            double mid = .5 * (lo + hi);
            if (series(mid) > 1 / k) lo = mid;
            else hi = mid;
        }
        return .5 * (lo + hi);
    }

    private static void checkSeries(double x) {
        assertEquals(Double.doubleToRawLongBits(series(x)), Double.doubleToRawLongBits(MeanderLaw.j0(x)),
                () -> "J0 at " + x);
    }

    private static void checkAngle(double k) {
        assertEquals(Double.doubleToRawLongBits(invert(k)), Double.doubleToRawLongBits(MeanderLaw.omegaOf(k)),
                () -> "sinuosity " + k);
    }

    @Test void roundedSumMatchesEveryTermThroughAndBeyondTheInversionInterval() {
        for (int i = -8192; i <= 8192; i++) checkSeries(i / 2048.);
        for (double x : new double[]{0, 1e-8, 1.202, 2.404, Math.sqrt(6), 4}) {
            checkSeries(Math.nextDown(x));
            checkSeries(x);
            checkSeries(Math.nextUp(x));
        }
    }

    @Test void angleMatchesAllSixtyRoundsAtStraightReachesAndRoundingBoundaries() {
        for (double k : new double[]{0, 1, MeanderLaw.K_MIN, 2, 3, 1 / series(2.404), Double.MAX_VALUE}) {
            checkAngle(Math.nextDown(k));
            checkAngle(k);
            checkAngle(Math.nextUp(k));
        }
        for (int i = 1; i <= 2048; i++) checkAngle(1 + i / 1024.);
        // Exact comparisons at the J0 values of dyadic bisection points.
        for (int i = 1; i < 256; i++) {
            double k = 1 / series(2.404 * i / 256);
            checkAngle(Math.nextDown(k));
            checkAngle(k);
            checkAngle(Math.nextUp(k));
        }
    }
}
