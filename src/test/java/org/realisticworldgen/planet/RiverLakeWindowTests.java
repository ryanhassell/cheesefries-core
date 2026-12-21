package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverTypeStations.LakeVisit;

import static org.junit.jupiter.api.Assertions.*;

class RiverLakeWindowTests {
    @Test void bothEndpointsAreInclusiveAndRepeatedVisitsCountOnce() {
        int[] active = new int[4];
        var visits = List.of(new LakeVisit(500, 0), new LakeVisit(1500, 1),
                new LakeVisit(2000, 0), new LakeVisit(3500, 2), new LakeVisit(3500, 3));
        double[] arc = {0, Math.nextDown(2000.0), 2000, Math.nextUp(2000.0),
                3000, Math.nextUp(3000.0), 3500, Math.nextUp(3500.0), 5000, Math.nextUp(5000.0)};
        assertArrayEquals(new int[]{2, 2, 4, 4, 4, 3, 3, 2, 2, 0},
                RiverTypeStations.lakeCounts(arc, visits, active));
        assertArrayEquals(new int[4], active);
    }

    @Test void consecutiveStemsAgreeWithFullScanEvenWhenLastWindowIsWet() {
        var random = new SplittableRandom(847);
        int[] active = new int[17];
        for (int stem = 0; stem < 100; stem++) {
            var visits = new ArrayList<LakeVisit>();
            double[] arc = new double[161];
            for (int i = 1; i < arc.length; i++) arc[i] = arc[i - 1] + random.nextDouble(125);
            for (int i = 0; i < 10; i++) {
                double midpoint = arc[16 * i + 8];
                visits.add(new LakeVisit(midpoint, random.nextInt(active.length)));
            }
            int[] counts = RiverTypeStations.lakeCounts(arc, visits, active);
            for (int i = 0; i < arc.length; i++) {
                var seen = new HashSet<Integer>();
                for (var v : visits) if (Math.abs(v.arc() - arc[i]) <= 1500) seen.add(v.id());
                assertEquals(seen.size(), counts[i]);
            }
            assertTrue(counts[arc.length - 1] > 0);
            assertArrayEquals(new int[active.length], active);
            assertNull(RiverTypeStations.lakeCounts(arc, List.of(), active));
        }
    }
}
