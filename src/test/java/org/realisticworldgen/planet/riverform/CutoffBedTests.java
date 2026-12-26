package org.realisticworldgen.planet.riverform;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CutoffBedTests {
    @Test void scourKeepsTheOriginalWindowAndTheStandalonePondStillFills() {
        float[] tile = new float[128 * 110];
        for (int z = 0; z < 110; z++) for (int x = 0; x < 128; x++)
            tile[z * 128 + x] = 100 + ((x + z) % 11) * .125f;
        double[] x = {36, 51.25, 69.5, 84}, z = {71, 51.75, 46, 71};
        var cut = WaterBodyLaw.cutoffBed(tile, 128, 110, x, z, 6, 847);
        var pond = WaterBodyLaw.cutoffPond(tile, 128, 110, x, z, 6, 847);

        // Pre-split result, including the cropped window origin and the actual spill.
        assertEquals(15, cut.ox());
        assertEquals(13, cut.oz());
        assertEquals(91, cut.w());
        assertEquals(91, cut.h());
        assertEquals(1082705005, Arrays.hashCode(cut.ground()));
        assertEquals(cut.ox(), pond.ox);
        assertEquals(cut.oz(), pond.oz);
        assertEquals(cut.w(), pond.w);
        assertEquals(cut.h(), pond.h);
        assertArrayEquals(cut.ground(), pond.ground);
        assertEquals(-34616353, Arrays.hashCode(pond.level));
        assertEquals(1, pond.bodies.size());
        assertEquals(100.125, pond.largest().level());
        assertEquals(2873, pond.largest().spillCell());
    }
}
