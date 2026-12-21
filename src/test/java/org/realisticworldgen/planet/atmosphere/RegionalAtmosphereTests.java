package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RegionalAtmosphereTests {
    @Test void deterministicAcrossCommandsSleepAndNormalTicks() {
        for (boolean wrapping : new boolean[] {false, true}) {
            var model = StepperRuns.model(wrapping);
            var a = RegionalAtmosphere.of(model, 847, 1);
            var b = RegionalAtmosphere.of(model, 847, 8);
            var x = a.climatology(StepperRuns.SUMMER_NOON, 6000);
            var first = x.step;
            var y = x.copy();
            for (int n = 0; n < 120; n++) {
                int span = n < 75 ? 100 : 400;
                var input = new StepInput(x.step, span, Math.floorMod(x.step * 100, 24000),
                        StepperRuns.commands(first, x.step), true);
                byte[] original = x.digest();
                var r = a.step(x, input);
                var q = b.step(y, input);
                assertFalse(r.rejected(), a.lastRejection());
                assertFalse(q.rejected(), b.lastRejection());
                assertArrayEquals(original, x.digest());
                assertEquals(x.step + span / 100, r.next().step);
                assertArrayEquals(r.next().digest(), q.next().digest());
                assertArrayEquals(r.diag().precip, q.diag().precip);
                assertArrayEquals(r.diag().windX, q.diag().windX);
                assertEquals(x.step * 100, r.precip().startTick());
                assertEquals(r.next().step * 100, r.precip().endTick());
                assertTrue(Double.isFinite(r.closureError()));
                for (int i = 0; i < r.diag().count; i++) {
                    assertTrue(r.diag().cloudLow[i] >= 0 && r.diag().cloudLow[i] <= 1);
                    assertTrue(r.diag().precip[i] >= 0);
                    assertTrue(r.next().soil[i] >= 0 && r.next().soil[i] <= 150);
                }
                x = r.next();
                y = q.next();
            }
        }
    }

    @Test void rejectsOutOfOrderWithoutTouchingHistory() {
        var sim = RegionalAtmosphere.of(StepperRuns.model(false), 847, 1);
        var state = sim.climatology(0, 0);
        var input = new StepInput(0, 100, 0, List.of());
        assertTrue(sim.step(state, new StepInput(1, 100, 0, List.of())).rejected());
        assertFalse(sim.lastRejectionCommittedLedger());
        assertNull(sim.ledger());
        var ok = sim.step(state, input);
        assertFalse(ok.rejected(), sim.lastRejection());
        assertTrue(sim.step(ok.next(), input).rejected());
        assertFalse(sim.lastRejectionCommittedLedger());
        assertEquals(1, sim.budget().steps());
    }
}
