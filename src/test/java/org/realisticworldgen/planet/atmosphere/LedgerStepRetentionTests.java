package org.realisticworldgen.planet.atmosphere;

import java.io.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LedgerStepRetentionTests {
    private static final long SLICE = LedgerSliceStore.SLICE_TICKS;
    private static final long DAY = LedgerSliceStore.DAY_TICKS;
    private static final long START = 28 * DAY;
    private static final long CUT = START + DAY - AtmosState.STEP_TICKS;

    private static void deposit(LedgerSliceStore store, long end, double water) {
        store.add(0, water, water / 2);
        assertNotNull(store.close(end));
    }

    private static LedgerSliceStore pendingDay() {
        var store = new LedgerSliceStore(1, 1);
        store.register("snow", 0);
        store.setCompactionAt(LedgerSliceStore.COMPACT_AT);
        // Twenty-eight coarse days plus nineteen fine slices. The only day eligible
        // for compaction is the last one, and only after the final step closes it.
        for (int i = 1; i <= 28; i++) deposit(store, i * DAY, 1);
        for (int i = 1; i <= 19; i++) deposit(store, START + i * SLICE, 2);
        assertEquals(47, store.retainedCount());
        return store;
    }

    private static void finish(LedgerSliceStore store, long end, boolean accepted) {
        store.beginStep(end - AtmosState.STEP_TICKS);
        deposit(store, end, accepted ? 4 : 90);
        store.finishStep(accepted);
    }

    private static LedgerSliceStore retry(LedgerSliceStore failed, long cut) {
        var next = new LedgerSliceStore(1, 1, cut, LedgerSliceStore.DEFAULT_KEEP_WITHOUT_CONSUMERS);
        long gap = next.adoptFrom(failed, cut);
        assertEquals(Math.floorDiv(cut, SLICE) * SLICE, gap, "Only the in-progress slice belongs to the gap");
        return next;
    }

    @Test void failedDayEndCannotConsumeNineteenEarlierRainAndSnowSlices() {
        var first = pendingDay();
        finish(first, START + DAY, false);
        var next = retry(first, CUT);
        assertEquals(new LedgerSliceStore.Delivered(38, 19, true), next.share(0, START, START + 19 * SLICE));
        assertEquals(first.consumersSnapshot(), next.consumersSnapshot());
        finish(next, START + DAY, true);
        assertEquals(new LedgerSliceStore.Delivered(42, 21, true), next.share(0, START, START + DAY));
        assertEquals(1, next.compactionCounters().compactions());
        assertEquals(29, next.retainedCount());
        var bytes = new ByteArrayOutputStream();
        assertNull(next.encode(new DataOutputStream(bytes)));
        var restored = new LedgerSliceStore(1, 1);
        assertNull(restored.decode(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        assertEquals(next.share(0, START, START + DAY), restored.share(0, START, START + DAY));
        assertEquals(next.consumersSnapshot(), restored.consumersSnapshot());
    }

    @Test void failedSeventhCloseKeepsTheDefaultSixUntilRetrySucceeds() {
        var first = new LedgerSliceStore(1, 1);
        for (int i = 1; i <= 6; i++) deposit(first, i * SLICE, 2);
        finish(first, 7 * SLICE, false);
        var next = retry(first, 7 * SLICE - AtmosState.STEP_TICKS);
        assertEquals(new LedgerSliceStore.Delivered(12, 6, true), next.share(0, 0, 6 * SLICE));
        finish(next, 7 * SLICE, true);
        assertEquals(6, next.retainedCount());
        assertEquals(new LedgerSliceStore.Delivered(14, 7, true), next.share(0, SLICE, 7 * SLICE));
    }

    @Test void catchUpCloseAtTheCutSurvivesARejectedStep() {
        var first = pendingDay();
        long cut = START + DAY;
        first.beginStep(cut);
        deposit(first, cut, 4);
        assertEquals(1, first.compactionCounters().compactions());
        first.finishStep(false);
        var next = retry(first, cut);
        assertEquals(29, next.retainedCount());
        assertEquals(new LedgerSliceStore.Delivered(42, 21, true), next.share(0, START, cut));
    }

    @Test void successfulDayEndStillCompactsImmediately() {
        var store = pendingDay();
        finish(store, START + DAY, true);
        assertEquals(29, store.retainedCount());
        assertEquals(1, store.compactionCounters().compactions());
        assertEquals(new LedgerSliceStore.Delivered(42, 21, true), store.share(0, START, START + DAY));
    }
}
