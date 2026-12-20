package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class WrappedScheduleTests {
    private static final double HALF = 8192;

    private static WindowSchedule.State join(boolean wrapped, double x, double z) {
        var grid = new SamplerTestFrames.Grid(32, 512);
        if (wrapped) grid.topology = PlanetConfig.Topology.WRAPPED;
        var f = grid.frame(3, 847);
        var state = new WindowSchedule.State();
        assertTrue(WindowSchedule.plan(state, "a", 847, 3, 100, 0, x, z).resend());
        state.sentWindow(state.packetWindow(f, f.globalColumnOf(x), f.globalRowOf(z)));
        return state;
    }

    @Test void walkingAcrossEitherSeamKeepsTheOrdinaryStagger() {
        for (int axis = 1; axis <= 3; axis++) {
            double x = (axis & 1) == 0 ? 0 : HALF - .5;
            double z = (axis & 2) == 0 ? 0 : HALF - .5;
            var state = join(true, x, z);
            assertFalse(WindowSchedule.plan(state, "a", 847, 3, 101, 5, -x, -z).send());
            assertFalse(WindowSchedule.plan(state, "a", 847, 4, 200, 5, -x, -z).send());
            var next = WindowSchedule.plan(state, "a", 847, 4, 205, 5, -x, -z);
            assertTrue(next.send() && next.far() && !next.resend());
            assertEquals(4, next.minStep());
            assertTrue(WindowSchedule.plan(join(false, x, z), "a", 847, 3, 101, 5, -x, -z).resend());
        }
    }

    @Test void teleportThresholdUsesTheShortestTwoDimensionalDistanceFromLastSend() {
        var state = join(true, 0, 0);
        double copy = 6 * HALF;
        assertFalse(WindowSchedule.plan(state, "a", 847, 3, 101, 0, copy + 2048, -copy).send());
        assertTrue(WindowSchedule.plan(state, "a", 847, 3, 102, 0, copy + 2048, -copy + 1).resend());
    }

    @Test void oldMapGeometryCannotSuppressAJoinOrRetry() {
        var state = join(true, HALF - .5, 0);
        assertTrue(WindowSchedule.plan(state, "b", 847, 3, 101, 0, .5 - HALF, 0).resend());
        assertTrue(WindowSchedule.plan(state, "b", 848, 3, 102, 0, HALF - .5, 0).resend());
        var bounded = new SamplerTestFrames.Grid(32, 512).frame(3, 848);
        state.sentWindow(state.packetWindow(bounded, 31, 16));
        assertTrue(WindowSchedule.plan(state, "b", 848, 3, 103, 0, .5 - HALF, 0).resend());
        var retry = join(true, HALF - .5, 0);
        assertThrows(IllegalStateException.class, () -> retry.deliver(() -> { throw new IllegalStateException(); }));
        assertFalse(WindowSchedule.plan(retry, "a", 847, 3, 101, 0, .5 - HALF, 0).send());
        assertTrue(WindowSchedule.plan(retry, "a", 847, 3, 120, 0, .5 - HALF, 0).resend());
        WindowSchedule.reset(retry);
        assertTrue(WindowSchedule.plan(retry, "a", 847, 3, 121, 0, HALF - .5, 0).resend());
    }
}
