package org.realisticworldgen.planet.atmosphere;

/**
 * One weather day of the precipitation ledger (ATMOSPHERE-DESIGN 5.1): the ordered {@code double} sum of the day's
 * retained slices, per model cell, plus the tick-weighted mean of every atmos cell over those slices.
 *
 * <p>{@code cells} is ascending; {@code liquid[k]} and {@code solid[k]} belong to {@code cells[k]}. A mean is
 * {@code NaN} where no slice of the day sampled that atmos cell. Built on demand by {@link LedgerSliceStore#day}, so
 * the arrays are fresh copies owned by the caller. Pure: imports only {@code java.*}.
 */
public record LedgerDay(int day, long startTick, long endTick, int slices, int[] cells, double[] liquid, double[] solid,
                        double[] meanTs, double[] meanRh, double[] meanVx, double[] meanVz, double[] meanSun,
                        double[] meanCloudLow) {
}
