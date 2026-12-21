package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import static org.junit.jupiter.api.Assertions.*;

class RegionalStormHeightTests {
    @Test void loadedStormTracksAirInterfaceOffshoreAndOnLand() {
        var config = new PlanetConfig(16384, 32, 8, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true);
        var sim = RegionalAtmosphere.of(new PlanetModel(847, config), 847, 1);
        var terrain = sim.statics();
        var grid = terrain.grid();
        int ocean = 0, land = 0;
        for (int i = 1; i < terrain.count(); i++) {
            if (terrain.hMeanY(i) < terrain.hMeanY(ocean)) ocean = i;
            if (terrain.hMeanY(i) > terrain.hMeanY(land)) land = i;
        }
        assertTrue(terrain.hMeanY(ocean) < terrain.seaLevel() - CloudGeometry.CLOUD_LIFT);
        assertEquals(terrain.seaLevel(), terrain.surfaceY(ocean));
        assertTrue(terrain.hMeanY(land) > terrain.seaLevel());
        assertEquals(terrain.hMeanY(land), terrain.surfaceY(land));
        for (int i : new int[]{ocean, land}) {
            var state = sim.climatology(6600, 6600);
            var d = new AtmosDiagnostics(terrain.count());
            d.hMeanY[i] = terrain.hMeanY(i);
            d.el[i] = 510;
            d.lcl[i] = 24;
            var c = new ConvectiveCell();
            c.id = 42;
            c.kind = ConvectiveCell.Kind.SHOWER;
            c.x = terrain.topology().blockX(grid.x(i));
            c.z = terrain.topology().blockZ(grid.z(i));
            c.life = 12000;
            c.rTarget = 700;
            c.baseY = 60;
            state.cells.add(c);
            new RegionalStorms().advance(terrain, 847, new StepInput(state.step, 100, 6600, List.of(), false),
                    state, d, new ArrayList<>());
            var expected = new CloudGeometry.CellHeights();
            CloudGeometry.cellColumn(terrain.surfaceY(i), d.lcl[i], d.el[i], c.stage.ordinal(),
                    (double) c.age / c.life, c.w, expected);
            assertEquals(expected.baseY, c.baseY);
            assertEquals(expected.topY, c.topY);
            assertEquals(expected.elY, c.elY);
        }
    }
}
