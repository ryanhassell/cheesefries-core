package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class LedgerInterpolationTests {
    @Test void wetCellsMatchScalarPhaseAndControllerAcrossEdgesAndExactCentres() {
        for (var topology : new PlanetConfig.Topology[]{PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            var config = new PlanetConfig(4096, 48, 12, .70, 1, .45, 63, topology, true);
            var model = new PlanetModel(847, config);
            // Include single donors, odd ratios with coincident centres, non-binary weights and the usual 8.
            for (int mp : new int[]{1, 3, 6, 8}) check(model, mp);
        }
    }

    private static void check(PlanetModel model, int mp) {
        int res = model.config.resolution(), n = res / mp;
        var grid = new AtmosGrid(1, n, model.config.side() / (double) n, mp, model.config.side(), model.config.topology());
        var topo = AtmosTopology.of(grid, model.config);
        var statics = AtmosStatics.of(model, grid, topo);
        var ledger = PrecipitationLedger.of(statics, model, 0);
        var state = new AtmosState(0, 100, grid.count());
        double[] rain = new double[grid.count()];
        Arrays.fill(rain, .125);
        for (int a = 0; a < grid.count(); a++) {
            state.ts[a] = a % 11 == 1 ? Float.NaN : (a % 13 - 6) * .41f;
            state.ta[a] = a % 17 == 2 ? Float.NEGATIVE_INFINITY : -14 + a % 5;
            state.lnK[a] = a % 19 == 3 ? Float.NaN : (a % 9 - 4) * .12f;
        }
        var step = ledger.deposit(state, 0, 100, rain, null, null, null, null, .5);
        assertEquals(res * res, step.wetCells());
        int freezing = 0;
        double[] delivered = new double[grid.count()];
        for (int m = 0; m < step.wetCells(); m++) {
            assertEquals(m, step.cells()[m]);
            double x = (m % res + .5) / mp - .5, z = (m / res + .5) / mp - .5;
            int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
            double anchor = 0, diff = 0;
            double ts = 0, ta = 0, h = 0, ws = 0, wa = 0, wh = 0;
            for (int j = z0; j <= z0 + 1; j++) for (int i = x0; i <= x0 + 1; i++) {
                double w = (1 - Math.abs(x - i)) * (1 - Math.abs(z - j));
                int a = topo.cellOrMinusOne(i, j);
                if (w <= 0 || a < 0) continue;
                if (Float.isFinite(state.ts[a])) {
                    ts += w * state.ts[a];
                    ws += w;
                }
                if (Float.isFinite(state.ta[a])) {
                    ta += w * state.ta[a];
                    wa += w;
                }
                h += w * statics.surfaceY(a);
                double ln = Float.isFinite(state.lnK[a]) ? state.lnK[a] : 0;
                if (wh == 0) anchor = ln;
                diff += w * (ln - anchor);
                wh += w;
            }
            double t = (ws > 0 ? ts / ws : 0) + PrecipitationLedger.LAPSE_C_PER_BLOCK
                    * (h / wh - Math.max(model.height(m), statics.seaLevel()));
            double air = wa > 0 ? ta / wa : 0;
            if (AtmosColumn.freezing(air, t)) freezing++;
            double rawLiquid = step.raw()[m] * AtmosColumn.liquidFraction(air, t);
            double k = ClimateController.k(AtmosMath.clamp(anchor + diff / wh,
                    ClimateController.LN_MIN, ClimateController.LN_MAX));
            assertEquals(k, ledger.kAtModel(state, m));
            assertEquals(k, step.k()[m]);
            assertEquals(k * rawLiquid, step.liquid()[m]);
            assertEquals(k * (step.raw()[m] - rawLiquid), step.solid()[m]);
            delivered[grid.atmosOfModel(m)] += (step.liquid()[m] + step.solid()[m]) / (mp * mp);
        }
        assertEquals(freezing, step.freezingRainCells());
        assertArrayEquals(delivered, step.deliveredMm());
    }
}
