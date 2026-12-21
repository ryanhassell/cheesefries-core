package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverStationFieldTests {
    static GeyserBasins.Field basin(int face, double x, double z, double radius) {
        return new GeyserBasins.Field(0, face, 0, 0, x, z, .8, .9, SulfurFlats.Source.MAGMATIC,
                .4, radius, 63, 0, 0, 0, GeyserBasins.AxisSource.BED, 63,
                List.of(), List.of(), new int[0], x - radius, x + radius, z - radius, z + radius, 847);
    }

    static PeatBogs.Bog bog(int face, double x, double z, double radius) {
        return new PeatBogs.Bog(0, 0, PeatBogs.Kind.BLANKET, face, x, z, radius, 63, 2, .8, .4, 847);
    }

    static int direct(List<GeyserBasins.Field> geysers, List<PeatBogs.Bog> bogs, int face, double x, double z) {
        int bits = 0;
        for (var f : geysers) {
            if (f.face() != face) continue;
            if (Math.hypot(x - f.x(), z - f.z()) - f.radius() <= 96) { bits = 1; break; }
        }
        for (var b : bogs) {
            if (b.face() == face && Math.hypot(x - b.x(), z - b.z()) <= b.radius()) { bits |= 2; break; }
        }
        return bits;
    }

    static int indexed(RiverTypeStations.StationFields sites, int face, double x, double z) {
        var band = sites.at(x);
        if (band == null) return 0;
        return (band.basin(face, x, z) ? 1 : 0) | (band.peat(face, x, z) ? 2 : 0);
    }

    @Test void inclusiveEdgesAcrossStripBoundariesAndDifferentFaces() {
        for (double edge : new double[]{-1048576, -512, 0, 512, 1048576}) for (int sign : new int[]{-1, 1}) {
            var geysers = List.of(basin(4, edge + sign * 155.75, -30, 59.75));
            var bogs = List.of(bog(4, edge + sign * 240, -30, 240));
            var sites = new RiverTypeStations.StationFields(geysers, bogs);
            assertEquals(3, indexed(sites, 4, edge, -30));
            assertEquals(0, indexed(sites, 5, edge, -30));
            assertEquals(0, indexed(sites, 4, edge - sign * .01, -30));
            for (double x : new double[]{Math.nextDown(edge), edge, Math.nextUp(edge), edge + sign * 250})
                for (double z : new double[]{-30, -29.99, 60, 210})
                    assertEquals(direct(geysers, bogs, 4, x, z), indexed(sites, 4, x, z));
        }
        assertNull(new RiverTypeStations.StationFields(List.of(), List.of()).at(0));
    }

    @Test void independentWalksMatchOriginalSameFaceScan() {
        var random = new SplittableRandom(847);
        var geysers = new ArrayList<GeyserBasins.Field>();
        var bogs = new ArrayList<PeatBogs.Bog>();
        for (int i = 0; i < 64; i++) {
            geysers.add(basin(i % 6, random.nextDouble(-2048, 2048), random.nextDouble(-2048, 2048), 70));
            bogs.add(bog(i % 6, random.nextDouble(-2048, 2048), random.nextDouble(-2048, 2048), 200));
        }
        var sites = new RiverTypeStations.StationFields(geysers, bogs);
        var withoutPeat = new RiverTypeStations.StationFields(geysers, List.of());
        int seen = 0;
        for (int i = 0; i < 4096; i++) {
            int face = i % 6;
            double x = random.nextDouble(-2304, 2304), z = random.nextDouble(-2304, 2304);
            int expected = direct(geysers, bogs, face, x, z);
            assertEquals(expected & 1, indexed(withoutPeat, face, x, z));
            assertEquals(expected, indexed(sites, face, x, z));
            seen |= expected;
        }
        assertEquals(3, seen);
    }
}
