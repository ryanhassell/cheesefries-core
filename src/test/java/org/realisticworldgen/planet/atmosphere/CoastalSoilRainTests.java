package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoastalSoilRainTests {
    @Test void boundedCoastOnlyReceivesWaterDepositedOnLand() {
        check(false);
    }

    @Test void wrappedCoastOnlyReceivesWaterDepositedOnLand() {
        check(true);
    }

    private static void check(boolean wrapped) {
        var model = StepperRuns.model(wrapped);
        var worker = AtmosphereStepper.of(model, AtmosTestPlanets.SEED, 1);
        var st = worker.statics();
        var grid = st.grid();
        int[] land = new int[grid.count()];
        for (int m = 0; m < st.modelCount(); m++) {
            if (model.height(m) > st.seaLevel()) land[grid.atmosOfModel(m)]++;
        }
        var state = worker.climatology(0, 0);
        Arrays.fill(state.c, 8);
        int mixed = 0, interior = 0, ocean = 0, dryLand = 0;
        for (int k = 0; k < 24; k++) {
            int span = k < 12 ? 100 : 400;
            // No initial soil means no ET or runoff before the new deposit.
            Arrays.fill(state.soil, 0);
            var r = worker.step(state, new StepInput(state.step, span, state.step * 100, List.of()));
            assertFalse(r.rejected(), worker::lastRejection);
            assertEquals(0, r.sanitized());
            var p = r.precip();
            double[] depth = new double[grid.count()];
            double volume = 0;
            for (int j = 0; j < p.cells().length; j++) {
                int m = p.cells()[j];
                if (model.height(m) <= st.seaLevel()) continue;
                double mm = p.liquid()[j] + p.solid()[j];
                depth[grid.atmosOfModel(m)] += mm;
                volume += mm * model.config.cellWidth() * model.config.cellWidth();
            }
            state = r.next();
            for (int a = 0; a < grid.count(); a++) {
                double wanted = land[a] == 0 ? 0 : depth[a] / land[a];
                assertEquals((float) wanted, state.soil[a], "soil at cell " + a + " after step " + state.step);
                if (p.deliveredMm()[a] == 0) continue;
                if (land[a] == 0) ocean++;
                else if (st.landFrac(a) == 1) interior++;
                else {
                    if (wanted == 0) dryLand++;
                    if (Math.abs(wanted - p.deliveredMm()[a]) > 1e-7) mixed++;
                }
            }
            assertEquals(volume, worker.budget().get(WaterBudget.Term.SOIL_RAIN), Math.max(1, volume) * 1e-10);
            assertEquals(0, worker.budget().soilClosureError(), Math.max(1, volume) * 1e-10);
        }
        assertTrue(mixed > 0 && interior > 0 && ocean > 0,
                "mixed=" + mixed + " interior=" + interior + " ocean=" + ocean);
        assertTrue(dryLand > 0, "rain over water with no land deposit");
    }
}
