package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverMath;

import static org.junit.jupiter.api.Assertions.*;

class RiverStationInputsTests {
    private static SulfurFlats.Field field(int face, double x, double z, double radius, double heat) {
        return new SulfurFlats.Field(0, 0, face, 0, 0, x, z, radius, heat, .7,
                SulfurFlats.Source.MAGMATIC, 63, 847, List.of());
    }

    @Test void heatMatchesInclusiveRadialScanAcrossStripsAndFaces() {
        for (int edge : new int[] {-1024, -512, 0, 512, 1024}) {
            var fields = List.of(field(0, edge - 144, 0, 144, .85), field(0, edge + 64, 0, 64, .45),
                    field(1, edge, 0, 72, 1), field(0, edge + .25, 24, 24, .65));
            var sites = new RiverTypeStations.StationFields(List.of(), List.of(), fields);
            for (int face = 0; face <= 2; face++) {
                for (double x : new double[] {edge - 800, edge - 288, Math.nextDown((double) edge), edge,
                        Math.nextUp((double) edge), edge + .25, edge + 128, edge + 800}) {
                    for (double z : new double[] {-72, 0, 1, 24, 72}) {
                        double expected = 0;
                        for (var f : fields) {
                            if (face == f.face() && Math.hypot(x - f.x(), z - f.z()) <= f.radius())
                                expected = Math.max(expected, f.heat());
                        }
                        var band = sites.at(x);
                        assertEquals(expected, band == null ? 0 : band.heat(face, x, z));
                    }
                }
            }
        }
    }

    @Test void reachAndStationValuesSurviveNestedWalksAndSharedNodes() {
        var model = new PlanetModel(847, new PlanetConfig(4096, 32, 16, .55, 1.1, .45, 63,
                PlanetConfig.Topology.BOUNDED, true, 1.5, .75));
        int[] counts = new int[2];
        RiverTypeStations.walkWithoutHeat(model, (stem, cells, arc, stations) -> {
            if (counts[0]++ == 0) RiverTypeStations.walkWithoutHeat(model, (s, c, a, inner) -> {});
            if (cells.length > 1) counts[1]++;
            assertEquals(1 + cells.length * 16, stations.length);
            for (int i = 0; i < stations.length; i++) {
                int c = cells[i == 0 ? 0 : (i - 1) / 16];
                double t = i == 0 ? 0 : ((i - 1) % 16 + 1) / 16.0;
                var in = stations[i];
                assertEquals(RiverMath.unit(model.seed, c, 0, 0x6D3E), in.unitReach());
                assertEquals(model.rivers.moisture(c), in.moisture());
                assertEquals(model.temperature(c), in.temperature());
                assertEquals(model.rivers.terrace(c, t), in.terrace());
                assertEquals(model.rivers.canyon(c, t), in.canyon());
                assertEquals(0, in.heat());
                if (i > 0) assertNotSame(stations[i - 1], in);
            }
        });
        assertTrue(counts[0] > 1);
        assertTrue(counts[1] > 0);
    }
}
