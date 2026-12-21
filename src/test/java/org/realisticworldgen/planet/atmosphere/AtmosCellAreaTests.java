package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtmosCellAreaTests {
    @Test void fullRingBoostPreservesTheStrictDrawCut() {
        var w = new CellTestWorld(CellTestWorld.BOUNDED, 80, 23, 6, .89, 1250, 21, 0, 0);
        for (int j = 1; j <= 4; j++) {
            var c = w.add(j, 2048, 512);
            c.stage = ConvectiveCell.Stage.MATURE;
            c.ro = 1536;
            c.ringStrength = 10;
        }
        int i = w.env.grid.index(0, 32, 32);
        w.env.w[i] = .6; // only this cell has lift
        double area = w.env.grid.areaKm2();
        double draw = AtmosMath.unit(847, AtmosMath.CELL, 42, i);
        double cut = draw / area / 3;
        boolean accepted = false, rejected = false;
        for (double rate : new double[] {Math.nextDown(cut), cut, Math.nextUp(cut)}) {
            var report = new AtmosCells.Report();
            var ctx = new AtmosCells.Ctx(w.state, w.env, 847, 42, AtmosphereStepper.NORMAL_SPAN,
                    new AtmosCells.Params(rate, 0), w.budget, w.stamps, report);
            BitSet requested = new BitSet();
            requested.set(i);
            assertEquals(1, AtmosCells.ringBoost(ctx, requested)[i]);
            AtmosCells.births(ctx);
            boolean wins = draw < rate * 3 * area;
            assertEquals(wins ? 1 : 0, report.candidates);
            accepted |= wins;
            rejected |= !wins;
        }
        assertTrue(accepted && rejected);
    }

    @Test void screenedBirthsMatchFullOverlapAtBothCadencesAndSeams() {
        for (var config : List.of(CellTestWorld.BOUNDED, CellTestWorld.WRAPPED)) {
            var w = new CellTestWorld(config, 80, 23, 6, .89, 1250, 21, 4, -1);
            Arrays.fill(w.env.w, .6);
            for (int j = 0; j < 4; j++) {
                var c = w.add(j + 1, 32600 - j * 400, 30000);
                c.stage = ConvectiveCell.Stage.MATURE;
                c.ro = 1900 + j * 300;
                c.ringStrength = 10;
            }
            BitSet all = new BitSet(w.env.count);
            all.set(0, w.env.count);
            for (int span : new int[] {AtmosphereStepper.NORMAL_SPAN, AtmosphereStepper.FAST_SPAN}) {
                var params = new AtmosCells.Params(.04, 0); // count every candidate without placing it
                var report = new AtmosCells.Report();
                var ctx = new AtmosCells.Ctx(w.state, w.env, 847, 42, span, params, w.budget, w.stamps, report);
                var boost = AtmosCells.ringBoost(ctx, all);
                int expected = 0;
                for (int i = 0; i < w.env.count; i++) {
                    double lam = AtmosCells.birthPropensity(w.env.cape[i], w.env.w[i], w.env.wh[i], w.env.wcin[i],
                            w.env.rh[i], boost[i], params.lambda0());
                    if (AtmosMath.unit(ctx.seed, AtmosMath.CELL, ctx.step, i)
                            < lam * w.env.grid.areaKm2() * (span / (double) AtmosState.STEP_TICKS)) expected++;
                }
                assertTrue(expected > 0);
                AtmosCells.births(ctx);
                assertEquals(expected, report.candidates);
                assertEquals(expected, report.refusedAtCap);
            }
        }
    }

    @Test void sparseAreaKeepsExactOverlapAndSkipsUnrequestedCells() {
        var w = new CellTestWorld(CellTestWorld.WRAPPED, 80, 23, 6, .89, 1250, 21, 0, 0);
        var c = w.add(9, 32760, 512);
        c.stage = ConvectiveCell.Stage.MATURE;
        c.ro = 1500;
        c.ringStrength = 10;
        var ctx = new AtmosCells.Ctx(w.state, w.env, 847, 10, 400, w.params, w.budget, w.stamps, w.report);
        BitSet mask = new BitSet(w.env.count);
        int requested = ctx.cellAt(-31232, 512), skipped = ctx.cellAt(31232, 512);
        mask.set(requested);
        double[] sparse = AtmosCells.ringBoost(ctx, mask);
        mask.set(0, w.env.count);
        double[] full = AtmosCells.ringBoost(ctx, mask);
        assertTrue(full[requested] > 0 && full[skipped] > 0);
        assertEquals(full[requested], sparse[requested]);
        assertEquals(0, sparse[skipped]);
    }
}
