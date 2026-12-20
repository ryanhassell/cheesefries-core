package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.OwnerScan;

import static org.junit.jupiter.api.Assertions.*;

class RiverJunctionTests {
    private static final class Fixture {
        static final PlanetModel MODEL = new PlanetModel(847, new PlanetConfig(
                8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
    }

    @Test
    void currentsFollowTheReachThatCutTheSharedPool() {
        var m = Fixture.MODEL;
        var currents = RiverCurrents.of(m);
        // The last point is a widened reach whose old envelope gave the other branch priority.
        for (int[] p : new int[][]{{-2719, -1951, 4245}, {-2719, -1950, 4373}, {-2718, -1951, 4245},
                {2906, -1250, 5741}}) {
            int x = p[0], z = p[1], reach = p[2];
            assertEquals(reach, m.channelOwner(x, z));
            var current = currents.column(x, z);
            var flow = currents.flow(x, z);
            assertTrue(current.present() && flow.present());
            assertEquals(reach, current.reach());
            assertEquals(reach, flow.channelKey());
            assertEquals(reach, flow.scaleKey());
            assertEquals(current.parameter(), flow.t());
            assertEquals(current.directionX(), flow.dirX());
            assertEquals(current.directionZ(), flow.dirZ());
            assertEquals(reach, RiverTypes.where(m, x, z).cell());
            assertEquals(reach, RiverTypes.whereWithin(m, x, z, 1).cell());
            assertEquals(reach, RiverTypes.whereEnvelope(m, x, z).cell());
        }
    }

    @Test
    void rapidCoverReachesTheWidenedBedAndUsesItsTerrainRatio() {
        var m = Fixture.MODEL;
        for (int[] p : new int[][]{{2889, -1268}, {2889, -1267}, {2906, -1279}}) {
            int x = p[0], z = p[1];
            var sample = m.column(x, z);
            assertEquals(5741, m.channelOwner(x, z));
            assertTrue(sample.rapid() > 0 && sample.channelDistance() < 1);
            var cover = RiverRapidBeds.at(m, x, z, sample);
            assertTrue(cover.present(), () -> x + "," + z);
            assertEquals(5741, cover.reach());
            assertEquals(sample.channelDistance(), cover.ratio());
            assertEquals(RiverTypes.where(m, x, z).t(), cover.parameter());
            assertEquals(cover, RiverRapidBeds.at(m, x, z));
        }
    }

    @Test
    void onlyTheNearestTrunkOnTheSameWaterPlaneCanReceiveThePool() {
        assertEquals(1, OwnerScan.poolYield(75.1, .4, 75.9, .5, 74.8));
        assertEquals(0, OwnerScan.poolYield(75.1, .4, 74.9, .5, 75.8));
        assertEquals(0, OwnerScan.poolYield(75.1, OwnerScan.YIELD, 75.1, 1, 75.1));
    }

    @Test
    void lookupAndBedQueriesMatchTheTerrainScanAtConfluences() {
        var m = Fixture.MODEL;
        var currents = RiverCurrents.of(m);
        int count = 0, tributaries = 0;
        for (int cell = 0; cell < m.grid.count && count < 20; cell++) {
            if (!m.rivers.contains(cell) || m.rivers.trunkReach(cell, 0) < 0) continue;
            count++;
            var end = RiverTypes.frame(m, cell, 1);
            for (int dx = -6; dx <= 6; dx++) for (int dz = -6; dz <= 6; dz++) {
                int x = (int) Math.round(end[0]) + dx, z = (int) Math.round(end[1]) + dz;
                double gx = x / 64. + 63.5, gz = z / 64. + 63.5;
                var owner = OwnerScan.scan(m.channels, 0, (int) Math.round(gx), (int) Math.round(gz),
                        gx, gz, 64, m.seed, x, z, false);
                if (!owner.found || owner.nearest >= 1) continue;
                if (owner.reach() == cell) tributaries++;
                assertEquals(owner.reach(), currents.governingReach(x, z), () -> x + "," + z);
                assertEquals(owner.reach(), RiverTypes.whereWithin(m, x, z, 1).cell());
                assertEquals(owner.reach(), RiverTypes.whereEnvelope(m, x, z).cell());
            }
        }
        assertEquals(20, count);
        assertTrue(tributaries > 0, "the tributary still owns columns outside the receiving pool");
    }
}
