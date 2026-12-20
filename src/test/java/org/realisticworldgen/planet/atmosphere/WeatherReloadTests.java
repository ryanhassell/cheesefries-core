package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;

import static org.junit.jupiter.api.Assertions.*;

class WeatherReloadTests {
    private static final long SOURCE = 847;
    private static final long NOON = StepperRuns.SUMMER_NOON;

    @Test
    void dayRewindsDoNotReplayStormsAndFrozenSunStillAdvancesWeather() {
        var policy = WeatherClock.Policy.climatology(1200);
        var source = new WeatherClock.Source(1, 2, SOURCE, 243);
        var clock = WeatherClock.initial(policy, source, NOON, 0);
        var back = WeatherClock.advance(policy, source, clock, NOON - 6000, 1);
        assertEquals(WeatherClock.Observation.REANCHORED, back.observation());
        assertEquals(clock.targetWeatherTick(), back.state().targetWeatherTick());
        var stopped = WeatherClock.advance(policy, source, back.state(), NOON - 6000, 101);
        assertEquals(WeatherClock.Observation.FROZEN, stopped.observation());
        assertEquals(100, stopped.accruedTicks());
        var state = AtmosphereScheduler.State.start(NOON / 100, NOON);
        var in = new AtmosphereScheduler.Input(stopped.state().targetWeatherTick(), NOON - 6000,
                stopped.observation(), 101);
        var step = AtmosphereScheduler.decide(state, in).action();
        assertEquals(0, step.sunTick());
        assertEquals(100, step.span());
        var jumped = WeatherClock.advance(policy, source, stopped.state(), NOON - 6000 + 48_000, 102);
        assertEquals(WeatherClock.Observation.JUMPED, jumped.observation());
        assertEquals(48_000, jumped.accruedTicks());
        assertEquals(46_800, jumped.state().pendingTicks());
        assertEquals((NOON + 48_100) / 100 + 2, AtmosphereScheduler.journalApplyStep(state.committedStep(),
                jumped.state().targetWeatherTick()));
    }

    @Test
    void restoringAtNormalAndFastStepsPreservesStormsLedgerAndQueuedClear() {
        for (boolean wrapped : new boolean[]{false, true}) {
            var worker = StepperRuns.stepper(wrapped, 1);
            var s = StepperRuns.start(worker, NOON);
            long first = s.step;
            for (int k = 0; k < 36; k++) {
                var input = StepperRuns.input(s, first);
                var r = worker.step(s, new StepInput(s.step, 100, input.sunTick(), input.newPerturbations(), true, .33));
                check(r);
                s = r.next();
            }
            assertFalse(s.cells.isEmpty());
            long tick = s.step * 100;
            var queued = List.of(Perturbations.command(Perturbation.Kind.CLEAR, 99, s.step, 0, 0, 1, 12000, true));
            for (int span : new int[]{100, 400}) {
                long target = tick + (span == 400 ? 48_000 : 0);
                var clock = new AtmosphereScheduler.Input(target, target, WeatherClock.Observation.JUMPED, 3600);
                var pos = AtmosphereScheduler.State.start(s.step, tick);
                var step = AtmosphereScheduler.decide(pos, clock).action();
                assertEquals(span, step.span());
                var saved = new StepInput(s.step, span, step.sunTick(), queued, true, .33);
                var bytes = AtmosCodec.encode(s, saved, worker.ledger(), queued, AtmosCodec.ServiceCounters.fresh(), SOURCE);
                assertNotNull(bytes);
                var parts = AtmosCodec.decode(bytes, SOURCE).parts();
                assertArrayEquals(s.digest(), parts.state().digest());
                assertEquals(step, AtmosphereScheduler.decide(pos.afterRestart(), clock).action());
                assertEquals(1, parts.journal().size());
                // The service owns rule binding. Neither rule belongs to the persisted input.
                assertFalse(parts.next().naturalGenesis());
                assertEquals(1, parts.next().motionScale());
                for (int percent : new int[]{5, 33, 100, 300}) {
                    var direct = StepperRuns.stepper(wrapped, 1);
                    var resumed = StepperRuns.stepper(wrapped, 1);
                    for (var w : List.of(direct, resumed)) {
                        var ledger = PrecipitationLedger.of(w.statics(), StepperRuns.model(wrapped), tick);
                        assertNull(parts.restoreLedger(ledger));
                        w.useLedger(ledger);
                    }
                    var original = s;
                    var restored = parts.state();
                    for (int i = 0; i < 8; i++) {
                        var next = i == 0 ? saved : new StepInput(original.step, span,
                                StepperRuns.sun(original.step * 100), List.of());
                        var decoded = i == 0 ? parts.next() : next;
                        var a = direct.step(original, bind(next, percent));
                        var b = resumed.step(restored, bind(decoded, percent));
                        check(a);
                        check(b);
                        assertArrayEquals(a.next().digest(), b.next().digest());
                        assertArrayEquals(window(a, direct), window(b, resumed));
                        assertEquals(a.precip().deliveredVolume(), b.precip().deliveredVolume());
                        assertEquals(0, resumed.ledger().counters().discontinuities());
                        original = a.next();
                        restored = b.next();
                    }
                    assertEquals(1, restored.perturbations.stream().filter(p -> p.id == 99).count());
                    assertEquals(tick + 8L * span, resumed.ledger().ledgerTick());
                    assertTrue(Arrays.equals(bytes, AtmosCodec.encode(s, saved, worker.ledger(), queued,
                            AtmosCodec.ServiceCounters.fresh(), SOURCE)));
                }
            }
        }
    }

    private static StepInput bind(StepInput input, int percent) {
        return new StepInput(input.step(), input.span(), input.sunTick(), input.newPerturbations(), true,
                AtmosMotion.fromPercent(percent));
    }

    private static void check(StepResult r) {
        assertFalse(r.rejected());
        assertEquals(0, r.sanitized());
        assertTrue(r.closureError() < 1e-5);
    }

    private static byte[] window(StepResult r, AtmosphereStepper worker) {
        var f = WeatherStepCost.frame(r, worker.statics().grid(), SOURCE);
        return WindowCodec.encode(WeatherFrame.packetWindow(f, 8, 8), FarWindow.of(f, 8, 8),
                new WindowCodec.Clock(0, f.tick(), 1));
    }
}
