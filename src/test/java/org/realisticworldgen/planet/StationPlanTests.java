package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverPlanform;
import org.realisticworldgen.planet.riverform.RiverTypeLaw;

import static org.junit.jupiter.api.Assertions.*;

class StationPlanTests {
    @Test void stationOnlyWalkMatchesFullGeometryAndDoesNotReplaceIt() {
        for (var topology : PlanetConfig.Topology.values()) {
            var m = new PlanetModel(847, new PlanetConfig(4096, 32, 12, .52, 1, .45, 63, topology, true, 2.5, .75));
            var shortPlan = RiverPlanform.buildStations(m);
            var full = RiverPlanform.build(m);
            assertTrue(full.reachCount() > 0);
            assertEquals(full.reachCount(), shortPlan.reachCount());
            assertEquals(full.stemCount(), shortPlan.stemCount());
            for (int r = 0; r < full.reachCount(); r++) {
                int c = full.cell(r);
                assertEquals(c, shortPlan.cell(r));
                assertEquals(r, shortPlan.index(c));
                assertTrue(shortPlan.has(c));
                assertEquals(full.label(c), shortPlan.label(c));
                assertEquals(full.reachLength(c), shortPlan.reachLength(c));
                assertEquals(full.stationOf(c), shortPlan.stationOf(c));
                assertEquals(full.kt(c), shortPlan.kt(c));
                assertEquals(full.alluvial(c), shortPlan.alluvial(c));
                assertEquals(RiverPlanform.STATIONS, full.thetaTable(c).length);
            }

            var expected = new RiverTypeLaw.Inputs[full.stemCount()][];
            RiverTypeStations.walkWithoutHeat(m, full, (stem, cells, arc, st) -> expected[stem] = st);
            int[] visited = {0};
            RiverTypeStations.walkWithoutHeat(m, (stem, cells, arc, st) -> {
                assertArrayEquals(full.reachCells(stem), cells);
                assertEquals(full.stem(stem).endKind(), shortPlan.stem(stem).endKind());
                assertArrayEquals(expected[stem], st);
                visited[0]++;
            });
            assertEquals(full.stemCount(), visited[0]);
            var again = RiverPlanform.build(m);
            assertEquals(full.hash(), again.hash());
            assertEquals(full.arms(), again.arms());
            assertEquals(full.joins(), again.joins());
        }
    }
}
