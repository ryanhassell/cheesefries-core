package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class RegionalCommandBalanceTests {
    private static final PlanetModel MODEL = new PlanetModel(847,
            new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));

    @Test void commandedFreezingRainUsesTheCommittedTemperatures() {
        var engine = RegionalAtmosphere.of(MODEL, 847, 1);
        var state = engine.climatology(6000, 6000);
        var command = Perturbations.command(Perturbation.Kind.FREEZING_RAIN, 20, state.step,
                256, 256, 1, 12000, true);
        int wet = 0;
        for (int j = 0; j < 18; j++) {
            var input = new StepInput(state.step, 100, state.step * 100, j == 0 ? List.of(command) : List.of());
            var result = engine.step(state, input);
            assertFalse(result.rejected(), engine.lastRejection());
            state = result.next();
            for (int i = 0; i < state.count(); i++) {
                if (result.diag().precip[i] > 0) wet++;
                assertEquals(AtmosColumn.freezing(state.ta[i], state.ts[i]), result.diag().freezing[i]);
            }
        }
        assertTrue(wet > 0);
    }

    @Test void departingCycloneBooksWaterOnceAsBoundaryFlux() {
        var engine = RegionalAtmosphere.of(MODEL, 847, 1);
        var state = engine.climatology(6000, 6000);
        double edge = MODEL.config.side() * .5 + AtmosGrid.HALO_BLOCKS;
        var cyclone = AtmosTropical.born(22, 0, edge - 1, 0);
        cyclone.vx = 12;
        cyclone.water = 500000;
        state.cyclones.add(cyclone);
        var result = engine.step(state, new StepInput(state.step, 100, 6000, List.of()));
        assertFalse(result.rejected(), engine.lastRejection());
        assertEquals(500000, result.diag().tropical.lost);
        assertEquals(-500000, engine.budget().get(WaterBudget.Term.BOUNDARY_FLUX));
        assertTrue(result.closureError() < 1e-9);
        assertEquals(500000, state.cyclones.getFirst().water);
        assertTrue(result.next().cyclones.isEmpty());
    }
}
