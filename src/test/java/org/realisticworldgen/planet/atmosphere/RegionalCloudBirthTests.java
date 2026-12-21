package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class RegionalCloudBirthTests {
    private static RegionalAtmosphere engine() {
        var config = new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true);
        return RegionalAtmosphere.of(new PlanetModel(847, config), 847, 1);
    }

    @Test void commandedFunnelAndParentStartOnTheSameElevatedDeck() {
        var engine = engine();
        for (var kind : List.of(Perturbation.Kind.TORNADO, Perturbation.Kind.WATERSPOUT)) {
            var state = engine.climatology(3600, 3600);
            var command = Perturbations.command(kind, 4, state.step, 1200, -1980, 3, 12000, true);
            var initial = state.digest();
            var birth = engine.step(state, new StepInput(state.step, 100, 3600, List.of(command)));
            assertFalse(birth.rejected(), engine.lastRejection());
            assertArrayEquals(initial, state.digest());
            var next = birth.next();
            var grid = engine.statics().grid();
            var first = FrameQuantizer.build(next, birth.diag(), grid, 42, 0, .2f, 0);
            assertEquals(1, first.cells().length);
            assertEquals(1, first.vortices().length);
            var parent = first.cells()[0];
            assertTrue(parent.baseY() > 142, kind + " started below the replay camera");
            assertTrue(parent.topY() > parent.baseY());
            assertEquals(parent.baseY(), first.vortices()[0].baseY());
            var step = engine.step(next, new StepInput(next.step, 100, 3700, List.of()));
            assertFalse(step.rejected(), engine.lastRejection());
            var second = FrameQuantizer.build(step.next(), step.diag(), grid, 42, 0, .2f, 0);
            assertEquals(parent.baseY(), second.cells()[0].baseY(), 12, "first forecast interval");
        }
    }

    @Test void everyNewColumnUsesItsOwnTerrainAndFinalCommandStage() {
        var engine = engine();
        var state = engine.climatology(3600, 3600);
        var command = Perturbations.command(Perturbation.Kind.STORM, 4, state.step, 1200, -1980, 3, 12000, true);
        var result = engine.step(state, new StepInput(state.step, 100, 3600, List.of(command)));
        assertFalse(result.rejected(), engine.lastRejection());
        assertTrue(result.next().cells.size() > 1);
        var terrain = engine.statics();
        var topo = terrain.topology();
        int last = terrain.grid().n() - 1;
        for (var cell : result.next().cells) {
            int i = terrain.grid().index(0, Math.clamp(Math.round(topo.gridX(cell.x)), 0, last),
                    Math.clamp(Math.round(topo.gridZ(cell.z)), 0, last));
            var expected = new CloudGeometry.CellHeights();
            CloudGeometry.cellColumn(terrain.surfaceY(i), result.diag().lcl[i], result.diag().el[i],
                    cell.stage.ordinal(), (double) cell.age / cell.life, cell.w, expected);
            assertEquals(expected.baseY, cell.baseY);
            assertEquals(expected.topY, cell.topY);
            assertEquals(expected.elY, cell.elY);
        }
    }
}