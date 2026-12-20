package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WindowDeliveryTests {
    private static WindowSchedule.Plan plan(WindowSchedule.State state, long source, long step, long game) {
        return WindowSchedule.plan(state, "overworld", source, step, game, 0, 0, 0);
    }

    private static void failSend(WindowSchedule.State state) {
        var failure = new IllegalStateException("queue refused");
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
                state.deliver(() -> { throw failure; })));
    }

    @Test void initialFailureRetriesTheSameStepWithoutFlooding() {
        var state = new WindowSchedule.State();
        assertTrue(plan(state, 847, 3, 100).resend());
        failSend(state);
        for (int t = 101; t < 100 + WindowSchedule.MIN_GAP_TICKS; t++) {
            assertFalse(plan(state, 847, 3, t).send());
        }
        var retry = plan(state, 847, 3, 100 + WindowSchedule.MIN_GAP_TICKS);
        assertTrue(retry.send() && retry.resend() && retry.far());
        assertEquals(Long.MIN_VALUE, retry.minStep());
        state.deliver(() -> {});
        assertFalse(plan(state, 847, 3, 141).send());
        assertEquals(4, plan(state, 847, 4, 202).minStep());
    }

    @Test void aLaterPublishedStepDoesNotSkipAPartiallySentBatch() {
        var state = new WindowSchedule.State();
        plan(state, 847, 3, 100);
        state.deliver(() -> {});
        assertEquals(4, plan(state, 847, 5, 201).minStep());
        var frame = new SamplerTestFrames.Grid(32, 512).frame(4, 847);
        assertThrows(IllegalStateException.class, () -> state.deliver(() -> {
            state.sentWindow(state.packetWindow(frame, 16, 16));
            throw new IllegalStateException("second frame refused");
        }));
        assertTrue(state.sentStep() < 5);
        assertFalse(plan(state, 847, 6, 202).send());
        var retry = plan(state, 847, 6, 221);
        assertTrue(retry.resend());
        assertEquals(Long.MIN_VALUE, retry.minStep());
        failSend(state);
        assertFalse(plan(state, 847, 7, 222).send());
        assertTrue(plan(state, 847, 7, 241).resend());
    }

    @Test void freshSourceReconnectAndRollbackAreNotBlockedByARetry() {
        var state = new WindowSchedule.State();
        plan(state, 847, 3, 100);
        failSend(state);
        assertTrue(plan(state, 848, 1, 101).resend());
        failSend(state);
        WindowSchedule.reset(state);
        assertTrue(plan(state, 848, 1, 102).resend());
        failSend(state);
        assertTrue(plan(state, 848, 1, 0).resend());
    }
}
