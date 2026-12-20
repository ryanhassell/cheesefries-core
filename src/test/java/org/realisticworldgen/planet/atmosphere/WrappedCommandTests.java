package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WrappedCommandTests {
    private static final long SEED = AtmosTestPlanets.SEED;
    private static final long START = StepperRuns.SUMMER_NOON;

    @Test
    void queuedRainAtTheSameWrappedPositionFollowsOneTrackAfterRestore() {
        var local = StepperRuns.stepper(true, 1);
        var resumed = StepperRuns.stepper(true, 1);
        var a = StepperRuns.start(local, START);
        local.useLedger(PrecipitationLedger.of(local.statics(), StepperRuns.model(true), START));
        int side = local.statics().grid().side();
        var rain = Perturbations.command(Perturbation.Kind.RAIN, 77, a.step, 512, -2048, 1, 4000, true);
        var copy = Perturbations.command(Perturbation.Kind.RAIN, 77, a.step, 512 + side, -2048 + side, 1, 4000, true);
        var queued = new StepInput(a.step, 400, StepperRuns.sun(START), List.of(copy));
        var saved = AtmosCodec.encode(a, queued, local.ledger(), queued.newPerturbations(),
                AtmosCodec.ServiceCounters.fresh(), SEED);
        assertNotNull(saved);
        var restored = AtmosCodec.decode(saved, SEED).parts();
        var ledger = PrecipitationLedger.of(resumed.statics(), StepperRuns.model(true), START);
        assertNull(restored.restoreLedger(ledger));
        resumed.useLedger(ledger);
        var b = restored.state();
        for (int i = 0; i < 16; i++) {
            long sun = StepperRuns.sun(a.step * 100);
            var x = local.step(a, new StepInput(a.step, 400, sun, i == 0 ? List.of(rain) : List.of(), false, 3));
            var y = resumed.step(b, new StepInput(b.step, 400, sun,
                    i == 0 ? restored.next().newPerturbations() : List.of(), false, 3));
            assertFalse(x.rejected() || y.rejected());
            a = x.next();
            b = y.next();
            if (i == 0) {
                assertEquals(1, b.systems.size());
                assertEquals(512, b.systems.getFirst().x);
                assertEquals(-2048, b.systems.getFirst().z);
            }
            assertArrayEquals(a.digest(), b.digest());
            assertEquals(x.precip().deliveredVolume(), y.precip().deliveredVolume());
            assertArrayEquals(x.precip().cells(), y.precip().cells());
            assertArrayEquals(x.precip().liquid(), y.precip().liquid());
        }
        assertEquals(512 + side, restored.next().newPerturbations().getFirst().x);
    }

    @Test
    void anAlreadySpawnedLowFromAnOlderSaveUsesTheWrappedLatitudeOnItsFirstMove() {
        var local = StepperRuns.stepper(true, 1);
        var resumed = StepperRuns.stepper(true, 1);
        var initial = StepperRuns.start(local, START);
        var cmd = Perturbations.command(Perturbation.Kind.RAIN, 77, initial.step, 512, -2048, 1, 4000, true);
        var original = local.step(initial, new StepInput(initial.step, 400, StepperRuns.sun(START),
                List.of(cmd), false, 3)).next();
        // Prior builds wrapped the command as it drifted but saved the newborn
        // low on the player's copy until the next step moved it.
        var previous = original.copy();
        previous.systems.getFirst().x += 8192;
        previous.systems.getFirst().z += 8192;
        var next = new StepInput(previous.step, 400, StepperRuns.sun(START + 400), List.of(), false, 3);
        var bytes = AtmosCodec.encode(previous, next, local.ledger(), List.of(),
                AtmosCodec.ServiceCounters.fresh(), SEED);
        assertNotNull(bytes);
        var old = AtmosCodec.decode(bytes, SEED).parts();
        assertArrayEquals(previous.digest(), old.state().digest());
        var ledger = PrecipitationLedger.of(resumed.statics(), StepperRuns.model(true), START + 400);
        assertNull(old.restoreLedger(ledger));
        resumed.useLedger(ledger);
        var a = local.step(original, next);
        var b = resumed.step(old.state(), next);
        assertFalse(a.rejected() || b.rejected());
        assertEquals(a.next().systems.getFirst().z, b.next().systems.getFirst().z);
        assertArrayEquals(a.next().digest(), b.next().digest());
        assertArrayEquals(previous.digest(), old.state().digest(), "the loaded save must stay intact");
    }

    @Test
    void allLocalCommandsUseTheSameWrappedCenterAndBoundedCommandsKeepTheirHalo() {
        for (boolean wrap : new boolean[]{true, false}) {
            var st = StepperRuns.statics(wrap);
            var wind = new double[st.count()];
            for (var kind : List.of(Perturbation.Kind.CLEAR, Perturbation.Kind.RAIN,
                    Perturbation.Kind.SANDSTORM, Perturbation.Kind.THUNDERSNOW, Perturbation.Kind.HAIL)) {
                var s = new AtmosState(0, 100, st.count());
                var cmd = Perturbations.command(kind, 77, 0, -16384, 4096, 1, 6000, true);
                var in = new StepInput(0, 100, 0, List.of(cmd));
                Perturbations.apply(s, st, st.topology(), in, wind, wind, SEED);
                assertEquals(1, s.cells.size() + s.systems.size());
                assertEquals(wrap ? 0 : -16384, s.cells.isEmpty() ? s.systems.getFirst().x : s.cells.getFirst().x);
                assertEquals(wrap ? -4096 : 4096, s.cells.isEmpty() ? s.systems.getFirst().z : s.cells.getFirst().z);
                assertEquals(-16384, in.newPerturbations().getFirst().x);
            }
        }
    }
}
