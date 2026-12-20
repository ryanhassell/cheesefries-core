package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class LedgerSaveLimitTests {
    @Test
    void dryInputsCannotChangeWhetherAnOpenSliceCanAdvanceAcrossReload() {
        var store = new LedgerSliceStore(1, 1);
        for (int i = 0; i < 4096; i++) store.add(0, 0, -0.0);
        store.add(0, -1, Double.NaN);
        assertEquals(2, store.counters().clampedValues());
        assertEquals(0, store.openSnapshot().cells().length);
        var restored = roundTrip(store);
        assertTrue(store.openEmpty());
        assertTrue(store.skipTo(LedgerSliceStore.SLICE_TICKS));
        assertTrue(restored.skipTo(LedgerSliceStore.SLICE_TICKS));
    }

    @Test
    void realWaterOrARecordedDryAtmosphereStillPreventsSkipping() {
        for (int kind = 0; kind < 3; kind++) {
            var store = new LedgerSliceStore(1, 1);
            if (kind == 0) store.add(0, Double.MIN_VALUE, 0);
            if (kind == 1) store.add(0, 0, 1);
            if (kind == 2) store.addMeans(0, 100, 0, 0, 0, 0, 0, 0);
            store.add(0, 0, 0);
            var restored = roundTrip(store);
            assertFalse(store.openEmpty());
            assertFalse(store.skipTo(LedgerSliceStore.SLICE_TICKS));
            assertFalse(restored.skipTo(LedgerSliceStore.SLICE_TICKS));
        }
    }

    @Test
    void evenDryVeryLargeSlicesCanExceedTheReadLimitBeforeCompaction() {
        // Simulate the six dense float means without allocating 258 MiB.
        long drySlice = 24L * 512 * 512;
        assertNull(LedgerSliceStore.saveLimitFailure(1, 42, 42 * drySlice));
        assertNotNull(LedgerSliceStore.saveLimitFailure(1, 43, 43 * drySlice));
        assertNull(LedgerSliceStore.saveLimitFailure(1, 20, LedgerSliceStore.MAX_DECODE_BYTES));
        assertNotNull(LedgerSliceStore.saveLimitFailure(1, 20, LedgerSliceStore.MAX_DECODE_BYTES + 1));
    }

    @Test
    void anExtraConsumerRefusesTheSaveBeforeWriting() {
        var store = new LedgerSliceStore(1, 1);
        for (int i = 0; i < LedgerSliceStore.MAX_CONSUMERS; i++) store.register("reader" + i, 0);
        roundTrip(store);
        store.register("extra", 0);
        assertRefused(store);
    }

    @Test
    void excessSlicesStayAvailableUntilTheReaderAcknowledgesThem() {
        var store = new LedgerSliceStore(1, 1);
        store.register("reader", 0);
        for (int i = 0; i < LedgerSliceStore.MAX_DECODE_SLICES; i++) {
            assertNotNull(store.close(store.openStartTick() + LedgerSliceStore.SLICE_TICKS));
        }
        roundTrip(store);
        store.add(0, 3, 2);
        assertNotNull(store.close(store.openStartTick() + LedgerSliceStore.SLICE_TICKS));
        store.add(0, 4, 1);
        assertRefused(store);
        assertEquals(4, store.openLiquid(0));
        assertEquals(1, store.openSolid(0));
        store.acknowledge("reader", LedgerSliceStore.SLICE_TICKS);
        roundTrip(store);
    }

    private static void assertRefused(LedgerSliceStore store) {
        var bytes = new ByteArrayOutputStream();
        var history = store.retained();
        var consumers = store.consumersSnapshot();
        assertNotNull(store.encode(new DataOutputStream(bytes)));
        assertEquals(0, bytes.size());
        assertEquals(history, store.retained());
        assertEquals(consumers, store.consumersSnapshot());
    }

    private static LedgerSliceStore roundTrip(LedgerSliceStore store) {
        var bytes = new ByteArrayOutputStream();
        assertNull(store.encode(new DataOutputStream(bytes)));
        var restored = new LedgerSliceStore(1, 1);
        assertNull(restored.decode(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        assertEquals(store.retainedCount(), restored.retainedCount());
        assertEquals(store.retainedBytes(), restored.retainedBytes());
        assertEquals(store.consumersSnapshot(), restored.consumersSnapshot());
        assertEquals(store.openLiquid(0), restored.openLiquid(0));
        assertEquals(store.openSolid(0), restored.openSolid(0));
        assertEquals(store.openEmpty(), restored.openEmpty());
        return restored;
    }
}
