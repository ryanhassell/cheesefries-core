package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RainReleaseTests {
    @Test
    void aClosedBandHoldsImportedCloudEvenInDryAir() {
        for (double m : new double[]{.05, .3, .375, .45, .8, 1}) {
            for (int span : new int[]{100, 400}) {
                for (double lift : new double[]{-.2, .025, .2}) {
                    for (double temperature : new double[]{-8, 18}) {
                        var col = column(m, 0, 8, lift, temperature);
                        checkBudget(col, span);
                        assertEquals(0, col.groundDrizzle);
                        assertEquals(0, col.groundStratiform);
                        assertTrue(col.c > 0);
                        col.releaseGate = AtmosColumn.releaseGateFor(1, m);
                        checkBudget(col, span);
                        assertTrue(col.groundDrizzle + col.groundStratiform > 0);
                    }
                }
            }
        }
    }

    @Test
    void aStalledBandCannotFillTheStoreWithoutLimit() {
        for (int span : new int[]{100, 400}) {
            var col = column(.7, 0, 0, .1, 18);
            double total = 0;
            for (int i = 0; i < 2000; i++) {
                col.c += 0.3;
                checkBudget(col, span);
                total += col.groundDrizzle + col.groundStratiform;
                assertTrue(col.c <= AtmosColumn.RELEASE_VALVE_FULL);
            }
            assertTrue(total > 450);
        }
    }

    private static AtmosColumn.Column column(double moisture, double band, double cloud, double lift, double temp) {
        var col = new AtmosColumn.Column();
        col.c = cloud;
        col.w = lift;
        col.ts = temp;
        col.ta = temp - 10;
        col.q = AtmosMath.qs(temp);
        col.bu = -2;
        col.moisture = moisture;
        col.condGain = AtmosColumn.condGainFor(band, AtmosColumn.bandDuty(moisture), moisture);
        col.releaseGate = AtmosColumn.releaseGateFor(band, moisture);
        col.releaseTicks = AtmosColumn.releaseTicksFor(moisture);
        return col;
    }

    private static void checkBudget(AtmosColumn.Column col, int span) {
        double before = col.q + col.c + col.h;
        AtmosColumn.condense(col, span);
        assertTrue(col.q >= 0 && col.c >= 0 && col.h >= 0);
        assertEquals(before, col.q + col.c + col.h + col.groundStratiform + col.groundDrizzle, 1e-10);
    }

    @Test
    void commandedPrecipitationUsesTheExistingRampsAndWrap() {
        var topo = AtmosTestPlanets.wrappedTopology();
        var state = new AtmosState(0, 100, topo.grid().count());
        for (var kind : new Perturbation.Kind[]{Perturbation.Kind.RAIN, Perturbation.Kind.FREEZING_RAIN,
                Perturbation.Kind.BLIZZARD, Perturbation.Kind.CLEAR}) {
            var p = Perturbations.command(kind, 1, 0, 4095, 0, 1, 2400, true);
            p.radius = 1000;
            state.perturbations.clear();
            state.perturbations.add(p);
            double peak = kind == Perturbation.Kind.CLEAR ? 0 : 1;
            assertEquals(0, Perturbations.rainBandAt(state, topo, -4095, 0, 0));
            assertEquals(.5 * peak, Perturbations.rainBandAt(state, topo, -4095, 0, 300));
            assertEquals(peak, Perturbations.rainBandAt(state, topo, -4095, 0, 1000));
            assertEquals(.5 * peak, Perturbations.rainBandAt(state, topo, 4095, 850, 1000), 1e-10);
            assertEquals(0, Perturbations.rainBandAt(state, topo, 4095, 1001, 1000));
            assertEquals(0, Perturbations.rainBandAt(state, topo, 4095, 0, 2400));
        }
    }

    @Test
    void aRainCommandOpensDryColumnsWithoutEmptyingMoistDecks() {
        var stepper = StepperRuns.stepper(true, 1);
        var state = StepperRuns.start(stepper, StepperRuns.SUMMER_NOON);
        Arrays.fill(state.c, 8);
        var p = Perturbations.command(Perturbation.Kind.RAIN, 1, state.step - 10, 0, 0, 1, 6000, true);
        p.radius = 10000;
        state.perturbations.add(p);
        var result = stepper.step(state, new StepInput(state.step, 100, 6000, List.of()));
        assertFalse(result.rejected(), stepper::lastRejection);
        var st = stepper.statics();
        boolean dry = false, moist = false;
        for (int i = 0; i < st.count(); i++) {
            double m = st.moisture(i);
            double b = AtmosColumn.rainBandFor(st.grid(), i, state.step, AtmosColumn.bandDuty(m),
                    AtmosColumn.bandDriftBlocks(state.step, 100));
            if (b > 0) continue;
            if (m <= AtmosColumn.BAND_MOISTURE_ON) {
                dry |= result.diag().precip[i] > 0;
            } else if (m >= AtmosColumn.BAND_MOISTURE_FULL) {
                assertEquals(0f, result.diag().precip[i]);
                moist = true;
            }
        }
        assertTrue(dry && moist);
    }

    @Test
    void aMovingCoreCrossesTheCameraOnceWithNoGridRainOrTrailingWash() {
        var timeline = new AtmosphereTimeline();
        var probe = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        var sample = new WeatherSample();
        timeline.offerClock(new WindowCodec.Clock(0, 0, 1));
        WeatherFrame previous = null;
        int showers = 0;
        float last = 0;
        for (int step = 0; step <= 20; step++) {
            var storm = SamplerTestFrames.storm(42, -1000 + 100 * step, 0, 20, 0);
            storm.r = storm.rTarget = 400;
            storm.age += 100L * step;
            var frame = new SamplerTestFrames.Grid(32, 512).cell(storm, .005).frame(step, 847);
            int start = Math.max(0, 100 * (step - 1));
            timeline.offerFrame(start, WeatherFrame.packetWindow(frame, 16, 16), null);
            for (int tick = start; tick < 100 * step; tick++) {
                var now = timeline.advance(tick, probe, probe);
                assertTrue(now.ready() && !now.holding());
                WeatherSampler.sample(previous, frame, 0, 65, 0, 63, tick, sample);
                float rain = now.camera().rain();
                assertEquals(sample.rainIntensity, rain, 1e-6);
                assertEquals(now.feet().rain(), rain);
                if (rain > .05 && last <= .05) showers++;
                assertTrue(Math.abs(rain - last) < .004);
                last = rain;
            }
            previous = frame;
        }
        assertEquals(1, showers);
        assertEquals(0f, last);
    }

    @Test
    void theLedgerReceivesStormStampsButTheFrameGridCarriesOnlyBackgroundRain() {
        var stepper = StepperRuns.stepper(false, 1);
        var state = StepperRuns.start(stepper, StepperRuns.SUMMER_NOON);
        long first = state.step;
        boolean stamped = false, core = false, background = false;
        for (int i = 0; i < 150; i++) {
            var result = stepper.step(state, StepperRuns.input(state, first));
            assertFalse(result.rejected(), stepper::lastRejection);
            assertEquals(0, result.sanitized());
            assertTrue(result.closureError() < 1e-8);
            state = result.next();
            var d = result.diag();
            for (double mm : result.precip().rawConvective()) stamped |= mm > 0;
            for (var cell : state.cells) core |= d.coreRate(cell.id) > 0;
            for (int j = 0; j < d.count; j++) {
                double amount = d.column.stratiformMm[j] + d.column.drizzleMm[j];
                double k = ClimateController.k(state.lnK[j]);
                assertEquals((float) (amount * k / d.span), d.precip[j]);
                background |= d.precip[j] > 0;
            }
        }
        assertTrue(stamped && core && background);
    }
}
