package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.LedgerSnowForcing;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;

import static org.junit.jupiter.api.Assertions.*;

class CoastalSnowlineTests {
    @Test void boundedCoastalSlopesFollowTheAirTemperature() { check(false, 4.5, false); }
    @Test void wrappedPeaksAndShorelinesAgreeAcrossTheSeam() { check(true, 9, false); }
    @Test void warmLayerAloftCanDeliverLiquidOrRefrozenPellets() { check(true, 1.5, true); }

    private static void check(boolean wrapped, double seaC, boolean warmNose) {
        var model = StepperRuns.model(wrapped);
        var st = StepperRuns.statics(wrapped);
        var ledger = PrecipitationLedger.of(st, model, 0);
        var forcing = LedgerSnowForcing.of(st, model);
        var state = new AtmosState(0, 100, st.count());
        var diagnostics = new AtmosDiagnostics(st.count());
        double[] depths = new double[st.count()];
        Arrays.fill(depths, 1.5);
        double lapse = AtmosColumn.GAMMA;
        // Constant sea-level equivalent. The lapse up to the air boundary and
        // the lapse back down must cancel for every tent, including at the coast.
        for (int a = 0; a < st.count(); a++) {
            state.ts[a] = (float) (seaC - lapse * (st.surfaceY(a) - st.seaLevel()));
            state.ta[a] = warmNose ? -8 : -25;
        }
        PrecipStep step = null;
        for (int k = 0; k < 12; k++)
            step = ledger.deposit(state, k, 100, depths, null, null, null, diagnostics, .5);
        var slice = step.closedSlice();
        var full = forcing.prepare(slice);
        var sparse = forcing.lookup(slice);
        double[] mean = new double[st.count()];
        for (int a = 0; a < mean.length; a++) mean[a] = slice.meanTs()[a];
        double[] out = new double[1];
        double[][] fields = new double[0][];
        int slopes = 0, submerged = 0, snowy = 0, freezing = 0;
        for (int k = 0; k < step.wetCells(); k++) {
            int m = step.cells()[k];
            double h = model.height(m);
            double expected = seaC - lapse * Math.max(0, h - st.seaLevel());
            if (h >= 96) slopes++;
            if (h < st.seaLevel()) submerged++;
            assertEquals(h, forcing.modelHeight(m));
            assertEquals(expected, full.columnCelsius(m), 1e-5, "column " + m);
            assertEquals(full.cell(m), sparse.day(m));
            forcing.sample(mean, fields, m, out);
            assertEquals(full.columnCelsius(m), out[0]);
            if (warmNose && Math.abs(expected) < 1e-5) continue;
            double liquid = AtmosColumn.liquidFraction(warmNose ? -8 : -25, expected);
            double total = step.liquid()[k] + step.solid()[k];
            assertEquals(step.raw()[k] * step.k()[k], total, 1e-10);
            assertEquals(liquid, step.liquid()[k] / total, 1e-5, "phase " + m);
            assertEquals(liquid, full.rainFraction(m), 1e-5);
            if (h <= st.seaLevel()) continue;
            if (warmNose && expected < 0) freezing++;
            var policy = SurfaceSnowBudget.Policy.temperate();
            var start = SurfaceSnowBudget.initial(847, 1, m, policy, 0);
            var pack = SurfaceSnowBudget.advance(policy, start, 1200,
                    full.cell(m).precipitation(), full.columnCelsius(m)).state();
            if (warmNose && AtmosColumn.sleet(-8, expected)) assertTrue(pack.storedSweMm() > 0);
            if (expected > 2 || (warmNose && expected < 0 && !AtmosColumn.sleet(-8, expected)))
                assertEquals(0, pack.storedSweMm(), 1e-8);
            if (expected < -2 && !warmNose && SurfaceSnowVisualLedger.layersFor(pack) > 0) snowy++;
        }
        assertTrue(slopes > 0 && submerged > 0);
        assertTrue(warmNose ? freezing > 0 : snowy > 0);
    }
}
