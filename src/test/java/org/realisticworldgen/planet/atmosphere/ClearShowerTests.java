package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.Perturbation.Kind.*;

class ClearShowerTests {
    private static final long SEED = 847;

    @Test void oldHailDoesNotKeepAForcedUpdraftThroughClearAndReload() {
        var model = AtmosTestPlanets.bounded();
        var worker = AtmosphereStepper.of(model, SEED, 1);
        var state = worker.climatology(6000, 6000);
        var hail = Perturbations.command(HAIL, 123, state.step, 0, 0, 1, 24000, true, 35);
        var clear = Perturbations.command(CLEAR, 124, state.step + 30, 0, 0, 1, 18000, true);
        for (int k = 0; k < 60; k++) {
            var commands = k == 0 ? List.of(hail) : k == 30 ? List.of(clear) : List.<Perturbation>of();
            state = step(worker, state, commands).next();
        }
        long tick = state.step * 100;
        var next = new StepInput(state.step, 100, tick, List.of(), true, .33);
        var bytes = AtmosCodec.encode(state, next, worker.ledger(), List.of(), AtmosCodec.ServiceCounters.fresh(), SEED);
        assertNotNull(bytes);
        var parts = AtmosCodec.decode(bytes, SEED).parts();
        var restored = AtmosphereStepper.of(model, SEED, 1);
        var ledger = PrecipitationLedger.of(restored.statics(), model, tick);
        assertNull(parts.restoreLedger(ledger));
        restored.useLedger(ledger);
        var replay = parts.state();
        for (int k = 60; k <= 120; k++) {
            var r = step(worker, state, List.of());
            state = r.next();
            replay = step(restored, replay, List.of()).next();
            assertArrayEquals(state.digest(), replay.digest());
            if (k == 120) {
                var f = WeatherStepCost.frame(r, worker.statics().grid(), SEED);
                var w = WeatherSampler.sample(f, f, 0, 65, 0, 63, f.tick(), null);
                assertTrue(w.rainIntensity < .05 && w.snowIntensity < .05);
                assertEquals(0, w.hailMm);
            }
        }
    }

    private static StepResult step(AtmosphereStepper worker, AtmosState state, List<Perturbation> commands) {
        var r = worker.step(state, new StepInput(state.step, 100, state.step * 100 % 24000, commands, true, .33));
        assertFalse(r.rejected(), worker::lastRejection);
        assertEquals(0, r.sanitized());
        return r;
    }

    @Test void holdsFollowTheCellAcrossTheSeamRespectOrderAndResumeOnExpiry() {
        var st = AtmosTestPlanets.wrappedStatics();
        var topo = st.topology();
        for (var kind : List.of(HAIL, THUNDERSNOW, SANDSTORM)) {
            var s = new AtmosState(0, 100, st.count());
            var event = Perturbations.command(kind, 2, 0, 0, 0, 1, 12000, true);
            var zero = new double[st.count()];
            Perturbations.apply(s, st, topo, new StepInput(0, 100, 0, List.of(event)), zero, zero, SEED);
            var cell = s.cells.getFirst();
            var full = Perturbations.holds(s, SEED).get(cell.id);
            assertNotNull(full);
            var clear = Perturbations.command(CLEAR, 3, 0, 4000, 0, 1, 6000, true);
            clear.radius = 1000;
            s.perturbations.add(clear);
            s.step = 10;
            assertEquals(full, Perturbations.holds(s, SEED, topo, 1050).get(cell.id));
            cell.x = -4000;
            if (kind == SANDSTORM) {
                assertEquals(full, Perturbations.holds(s, SEED, topo, 1050).get(cell.id));
                continue;
            }
            assertFalse(Perturbations.holds(s, SEED, topo, 1050).containsKey(cell.id));
            clear.id = 1;
            assertEquals(full, Perturbations.holds(s, SEED, topo, 1050).get(cell.id));
            clear.id = 3;
            cell.x = 3150;
            var half = Perturbations.holds(s, SEED, topo, 1050).get(cell.id);
            assertEquals(full.w() / 2, half.w(), 1e-9);
            assertEquals(full.hailMm() / 2, half.hailMm(), 1e-9);
            cell.x = -4000;
            s.step = clear.endStep;
            assertEquals(full, Perturbations.holds(s, SEED, topo, 6050).get(cell.id));
        }
    }

    @Test void olderThundersnowStopsCoolingOnlyWhereTheClearOverlaps() {
        var st = AtmosTestPlanets.wrappedStatics();
        var topo = st.topology();
        var zero = new double[st.count()];
        double x = topo.blockX(0), z = topo.blockZ(8);
        int centre = st.grid().index(0, 0, 8);
        for (boolean newer : new boolean[]{false, true}) {
            var s = new AtmosState(20, 100, st.count());
            var snow = Perturbations.command(THUNDERSNOW, newer ? 3 : 1, 10, x, z, 1, 12000, true);
            var clear = Perturbations.command(CLEAR, 2, 10, topo.blockX(15), z, 1, 6000, true);
            clear.radius = 1000;
            s.perturbations.addAll(List.of(snow, clear));
            s.ts[centre] = s.ts[centre + 2] = -20;
            Perturbations.apply(s, st, topo, new StepInput(s.step, 100, 2000, List.of()), zero, zero, SEED);
            assertNotEquals(-20f, s.ts[centre + 2]);
            if (newer) assertNotEquals(-20f, s.ts[centre]);
            else assertEquals(-20f, s.ts[centre]);
        }
    }
}
