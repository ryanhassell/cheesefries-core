package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FloorFieldTests {
    private static double[] fill(int n, double value) {
        double[] a = new double[n];
        Arrays.fill(a, value);
        return a;
    }

    private static FloorPlaning.Reach reach(double[] x, double[] widths) {
        return new FloorPlaning.Reach(0, x, new double[17], fill(17, 70), fill(17, 2),
                widths, fill(34, 8), new double[34], .5, .9, 0);
    }

    private static double sample(FloorPlaning.Reach r, double x, double z, int expectedReads) {
        int[] reads = new int[2];
        double[] start = {Double.POSITIVE_INFINITY};
        FloorPlaning.row(r, 0, 0, 0, x, z, 8, new double[]{70}, new double[]{Double.NaN},
                new double[]{Double.POSITIVE_INFINITY}, new boolean[1],
                (lx, lz) -> { reads[0]++; return .25; }, (lx, lz) -> { reads[1]++; return 1; },
                start, new double[1], new double[1], new double[1], new double[1], 1);
        assertArrayEquals(new int[]{expectedReads, expectedReads}, reads);
        return start[0];
    }

    @Test void overlappingSegmentsShareOnlyTheCellFields() {
        double[] x = new double[17];
        for (int k = 0; k <= 16; k++) x[k] = (k - 8) * 2;
        var r = reach(x, fill(34, 12));
        assertTrue(Double.isFinite(sample(r, 0, -2, 1)));
        assertTrue(Double.isFinite(sample(r, 0, 12, 1)));
        assertEquals(Double.POSITIVE_INFINITY, sample(r, 0, Math.nextUp(12.), 0));
    }

    @Test void finalSegmentAndWiderSideSurviveAtTheInclusiveBoundary() {
        double[] x = fill(17, -32);
        x[16] = -16;
        double[] widths = fill(34, 2);
        widths[32] = 123.0625;
        var r = reach(x, widths);
        assertTrue(Double.isFinite(sample(r, -16, widths[32], 1)));
        assertEquals(Double.POSITIVE_INFINITY, sample(r, -16, -3, 0));
        assertEquals(Double.POSITIVE_INFINITY, sample(r, -16, Math.nextUp(widths[32]), 0));
    }
}
