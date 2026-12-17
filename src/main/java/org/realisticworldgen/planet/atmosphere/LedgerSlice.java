package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;

/**
 * One closed precipitation-ledger slice (ATMOSPHERE-DESIGN 5.1): the deposits of {@code [startTick, endTick)}, plus the
 * slice-mean state of every atmos cell.
 *
 * <p>{@code cells} lists only the model cells with a nonzero deposit, in ascending order; {@code liquid[k]} and
 * {@code solid[k]} are the float32 deposits of {@code cells[k]} (ledger mm). The mean arrays are dense over the atmos
 * cells. A mean that is {@code NaN} marks an atmos cell that received no sample during the slice, so a consumer can
 * tell "no data" from a real zero (night sun, dry air).
 *
 * <p>The record takes ownership of its arrays: the {@link LedgerSliceStore} that closes a slice never touches them
 * again. Accessors return the arrays themselves, so callers must not write to them. Pure: imports only {@code java.*}.
 */
public record LedgerSlice(long startTick, long endTick, int[] cells, float[] liquid, float[] solid,
                          float[] meanTs, float[] meanRh, float[] meanVx, float[] meanVz, float[] meanSun,
                          float[] meanCloudLow) {

    /** Ticks covered by the slice ({@code endTick - startTick}). */
    public long durationTicks() {
        return endTick - startTick;
    }

    /**
     * Retained memory in bytes, counted as the design's bound does: 12 bytes per wet cell (int index, two floats) and
     * 24 bytes per atmos cell (six float means).
     */
    public long bytes() {
        return 12L * cells.length + 24L * meanTs.length;
    }

    /**
     * Whether two slices hold the same values: same ticks and bit-identical arrays (so NaN means compare equal).
     * Records compare arrays by reference, which is why this exists.
     */
    public boolean sameValues(LedgerSlice o) {
        return o != null
                && startTick == o.startTick
                && endTick == o.endTick
                && Arrays.equals(cells, o.cells)
                && Arrays.equals(liquid, o.liquid)
                && Arrays.equals(solid, o.solid)
                && Arrays.equals(meanTs, o.meanTs)
                && Arrays.equals(meanRh, o.meanRh)
                && Arrays.equals(meanVx, o.meanVx)
                && Arrays.equals(meanVz, o.meanVz)
                && Arrays.equals(meanSun, o.meanSun)
                && Arrays.equals(meanCloudLow, o.meanCloudLow);
    }
}
