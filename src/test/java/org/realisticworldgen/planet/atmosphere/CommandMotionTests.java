package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandMotionTests {
    private final AtmosStatics statics = AtmosTestPlanets.boundedStatics();
    private final AtmosState state = new AtmosState(0, 100, statics.count());
    private final double[] steerX = new double[statics.count()];
    private final double[] steerZ = new double[statics.count()];

    private Perturbations.Report apply(int percent, int span, Perturbation... commands) {
        StepInput in = new StepInput(state.step, span, 0, List.of(commands), false, AtmosMotion.fromPercent(percent));
        var report = Perturbations.apply(state, statics, statics.topology(), in, steerX, steerZ, AtmosTestPlanets.SEED);
        state.step += span / AtmosState.STEP_TICKS;
        return report;
    }

    @Test
    void expiredWindKeepsOnlyItsControllerFootprintEvenAfterReload() {
        var wind = Perturbations.command(Perturbation.Kind.WIND, 7, 0, 0, 0, 1, 12_000, true, 14, 0);
        long end = wind.endStep * AtmosState.STEP_TICKS;
        assertEquals(27_000, end);
        assertEquals(1, Perturbations.windFactor(wind, 3_000));
        assertEquals(StrictMath.exp(-(end - 1 - 12_000) / 3000.0), Perturbations.windFactor(wind, end - 1));
        state.step = wind.endStep;
        state.perturbations.add(wind);
        var ledger = new PrecipitationLedger(statics, new float[statics.modelCount()], end);
        var in = new StepInput(state.step, 100, 3000, List.of());
        var bytes = AtmosCodec.encode(state, in, ledger, List.of(), AtmosCodec.ServiceCounters.fresh(), AtmosTestPlanets.SEED);
        assertNotNull(bytes);
        var restored = AtmosCodec.decode(bytes, AtmosTestPlanets.SEED).parts().state();
        var worker = AtmosphereStepper.of(AtmosTestPlanets.bounded(), AtmosTestPlanets.SEED, 1);
        for (var s : List.of(state, restored)) {
            assertTrue(Perturbations.footprintMask(s, statics.topology())[statics.grid().index(0, 8, 8)]);
            for (long tick : new long[]{end, end + 50, end + 200, end + 23_999}) {
                assertEquals(0, Perturbations.windFactor(s.perturbations.getFirst(), tick));
                assertEquals(0, Perturbations.windAt(s, statics.topology(), 0, 0, tick).x());
                var low = new double[statics.count()];
                var calm = low.clone();
                worker.addPerturbationWind(s, tick, low, calm.clone(), steerX, steerZ);
                assertArrayEquals(calm, low);
                assertArrayEquals(calm, steerX);
            }
        }
    }

    @Test
    void speedChangesAffectActiveFootprintsButLeaveWindAndExpiryAlone() {
        Arrays.fill(steerX, 6);
        Arrays.fill(steerZ, -8);
        var wind = Perturbations.command(Perturbation.Kind.WIND, 1, 0, 0, 0, 1, 12_000, true, 14, 0);
        apply(100, 100, wind);
        var p = state.perturbations.getFirst();
        assertEquals(30, p.x);
        assertEquals(-40, p.z);
        apply(33, 100);
        assertEquals(39.9, p.x, 1e-9);
        assertEquals(-53.2, p.z, 1e-9);
        apply(5, 100);
        assertEquals(41.4, p.x, 1e-9);
        assertEquals(-55.2, p.z, 1e-9);
        apply(300, 100);
        apply(33, 400);
        assertEquals(171, p.x, 1e-9);
        assertEquals(-228, p.z, 1e-9);
        assertEquals(wind.endStep, p.endStep);
        var anomaly = Perturbations.windAt(state, statics.topology(), p.x, p.z, 3_000);
        assertEquals(14, anomaly.x());
        assertEquals(0, anomaly.z());
    }

    // At 10 m/s, 5% falls below the 3 m/s travel floor. Seed 847 and command 4 give a natural
    // lifetime below the minimum, so the test observes the travel estimate for both placements.
    @Test
    void tornadoLifetimeUsesTravelSpeedWhileItsParentKeepsRealWind() {
        Arrays.fill(steerX, 10);
        checkLifetimes(100, 1600, 17600);
        checkLifetimes(33, 3499, 50086);
        checkLifetimes(5, 3823, 54934);
        checkLifetimes(300, 1334, 6934);
    }

    private void checkLifetimes(int percent, long near, long far) {
        for (boolean here : new boolean[] {true, false}) {
            state.cells.clear();
            state.tornadoes.clear();
            state.perturbations.clear();
            var command = Perturbations.command(Perturbation.Kind.TORNADO, 4, state.step, 2500, 0, 1, 12_000, here);
            assertEquals(1, apply(percent, 100, command).vortexSpawned);
            Tornado t = state.tornadoes.getFirst();
            assertEquals(here ? near : far, t.life, "speed " + percent + "% here=" + here);
            assertEquals(10, t.vx, 1e-9);
            assertEquals(10, state.cells.getFirst().vx, 1e-9);
        }
    }

    @Test
    void newerClearFadesOnlyTheOlderRainInsideItsFootprint() {
        var rain = Perturbations.command(Perturbation.Kind.RAIN, 3, 0, 0, 0, 1, 12_000, true);
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 1, 10, 0, 0, 1, 2400, true);
        clear.radius = 1000;
        state.perturbations.addAll(List.of(clear, rain));
        var topo = statics.topology();
        for (long tick : new long[]{1000, 1300, 1600, 3100, 3400}) {
            double keep = 1 - Perturbations.ramp(clear, tick);
            assertEquals(keep, Perturbations.rainBandAt(state, topo, 0, 0, tick), 1e-9);
            assertEquals(keep * Perturbations.RAIN_LIFT_PER_I, Perturbations.liftAt(state, topo, 0, 0, tick), 1e-9);
            assertEquals(1, Perturbations.rainBandAt(state, topo, 1000, 0, tick), 1e-9);
        }
        assertEquals(.5, Perturbations.rainBandAt(state, topo, 850, 0, 1600), 1e-9);
        state.step = 16;
        apply(33, 100);
        var grid = statics.grid();
        int centre = grid.n() / 2 * grid.n() + grid.n() / 2;
        assertEquals(0, state.q[centre]);
        assertEquals(0, state.c[centre]);
        assertTrue(state.c[centre + 3] > 0);
        assertEquals(2, state.perturbations.size());
        var later = Perturbations.command(Perturbation.Kind.RAIN, 2, 18, 0, 0, 1, 12_000, true);
        state.perturbations.add(later);
        assertEquals(1, Perturbations.rainBandAt(state, topo, 0, 0, 2400), 1e-9);
    }

    @Test
    void commandIdBreaksTiesWhenBothWereQueuedForTheSameStep() {
        var topo = statics.topology();
        var rain = Perturbations.command(Perturbation.Kind.RAIN, 3, 10, 0, 0, 1, 6000, true);
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 4, 10, 0, 0, 1, 6000, true);
        state.perturbations.addAll(List.of(clear, rain));
        assertEquals(0, Perturbations.rainBandAt(state, topo, 0, 0, 1600));
        assertEquals(0, Perturbations.liftAt(state, topo, 0, 0, 1600));
        rain.id = 5;
        assertEquals(1, Perturbations.rainBandAt(state, topo, 0, 0, 1600));
        assertEquals(Perturbations.RAIN_LIFT_PER_I, Perturbations.liftAt(state, topo, 0, 0, 1600));
    }

    @Test
    void olderSnowAndFreezingRainAlsoStopReplenishingCloudWaterUnderClear() {
        var topo = statics.topology();
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 1, 10, 0, 0, 1, 6000, true);
        for (var kind : List.of(Perturbation.Kind.BLIZZARD, Perturbation.Kind.FREEZING_RAIN)) {
            state.perturbations.clear();
            state.perturbations.add(Perturbations.command(kind, 2, 0, 0, 0, 1, 12_000, true));
            state.perturbations.add(clear);
            assertEquals(1, Perturbations.rainBandAt(state, topo, 0, 0, 1000));
            assertEquals(0, Perturbations.rainBandAt(state, topo, 0, 0, 1600));
            state.step = 16;
            apply(33, 100);
            for (float q : state.q) assertEquals(0, q);
            for (float c : state.c) assertEquals(0, c);
        }
    }

    @Test
    void newerClearStopsOlderStormForcingLocallyWithoutTurningStormIntoARainBand() {
        var topo = statics.topology();
        double x = topo.blockX(8), z = topo.blockZ(8);
        int centre = statics.grid().index(0, 8, 8);
        var storm = Perturbations.command(Perturbation.Kind.STORM, 3, 0, x, z, 1, 12_000, true);
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 1, 10, x, z, 1, 6000, true);
        clear.radius = 1000;
        state.perturbations.addAll(List.of(clear, storm));
        state.step = 16;
        apply(33, 100);
        assertEquals(0, state.q[centre]);
        assertEquals(0, state.ta[centre]);
        assertTrue(state.q[centre + 2] > 0, "the old storm continues outside the clear");
        assertEquals(0, Perturbations.rainBandAt(state, topo, x + 1024, z, 1650));

        // Compare the same time and cell with the clear edge overhead and with a newer storm.
        clear.x += 850;
        state.step = 17;
        apply(33, 100);
        float partial = state.q[centre];
        assertTrue(partial > 0);
        state.q[centre] = 0;
        clear.x = x;
        storm.applyStep = 11;
        state.step = 17;
        apply(33, 100);
        assertEquals(2 * partial, state.q[centre], 1e-7);
        assertEquals(0, Perturbations.rainBandAt(state, topo, x, z, 1750));
    }

    @Test
    void clearDissipatesTheSurvivorWithoutReactivatingAMergedCell() {
        var survivor = AtmosCells.newCell(847, 1, 0, 0, 1200, 20, 0, 0);
        var merged = AtmosCells.newCell(847, 2, 100, 0, 1200, 20, 0, 0);
        merged.stage = ConvectiveCell.Stage.MERGED;
        merged.parentId = survivor.id;
        state.cells.add(survivor);
        state.cells.add(merged);
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 3, 0, 0, 0, 1, 12_000, true);
        assertEquals(1, apply(33, 100, clear).dissipated);
        assertEquals(ConvectiveCell.Stage.DISSIPATING, survivor.stage);
        assertEquals(ConvectiveCell.Stage.MERGED, merged.stage);
        assertEquals(0, merged.age);
        assertEquals(1, AtmosCells.liveCount(state));
    }
}
