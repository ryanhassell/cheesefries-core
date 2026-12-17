package org.realisticworldgen.planet.atmosphere;

import java.util.List;

/**
 * What one atmosphere step deposited on the ground (ATMOSPHERE-DESIGN 2.9, 2.11, task T16): the input volume, where it
 * went, and how the controller scaled it.
 *
 * <p>Volumes are ledger mm·block². The water identity of the step is
 * {@code producedVolume = rawVolume + offMapVolume + lostVolume} (to rounding), and
 * {@code deliveredVolume = rawVolume + controllerSource}. {@code controllerSource = Σ_m (K_m − 1)·raw_m·A_m} is signed and
 * is the term the water budget books (2.11); {@code offMapVolume} is rain that fell outside a BOUNDED map from a cell in
 * the halo, a boundary outflow; {@code lostVolume} is the finite volume of stamps that could not be placed (a non-finite
 * position), counted in {@code rejectedStamps}.
 *
 * <p>Per wet model cell (ascending {@code cells}): {@code raw} depth in mm before the controller, its convective and
 * drizzle parts ({@code rawConvective}, {@code rawDrizzle}; the rest is stratiform), the controller multiplier {@code k},
 * and the delivered {@code liquid} and {@code solid} depths ({@code liquid + solid = k·raw}).
 *
 * <p>Per atmos cell: {@code deliveredMm} is the area mean of the delivered depths of its model cells, the value handed to
 * {@link ClimateController#afterDeposit}; {@code deliveredLiquidMm}, {@code deliveredSolidMm} and {@code drizzleMm} split it
 * for the frame's precipitation rate, rain fraction and drizzle share (divide by {@code span} for mm per tick).
 *
 * <p>{@code closedSlices} are the slices this step closed, oldest first: none, one, or two when the step jumped past
 * the open slice's edge (a gap, closed before the step) and then ended on or straddled the next edge. {@code splitAt}
 * is the edge tick where the step's deposits were split linearly between two slices, or {@link Long#MIN_VALUE} when
 * they were not split. The record owns its arrays; callers must not write to them. It never validates (pure data).
 */
public record PrecipStep(long startTick, long endTick, int span,
                         double producedVolume, double rawVolume, double deliveredVolume, double controllerSource,
                         double offMapVolume, double lostVolume,
                         int[] cells, double[] raw, double[] rawConvective, double[] rawDrizzle, double[] k,
                         double[] liquid, double[] solid,
                         double[] deliveredMm, double[] deliveredLiquidMm, double[] deliveredSolidMm, double[] drizzleMm,
                         int stamps, int rejectedStamps, int nearestFallbacks, int freezingRainCells,
                         int controllerReplaced, List<LedgerSlice> closedSlices, long splitAt) {

    /** Number of model cells that received water this step. */
    public int wetCells() {
        return cells.length;
    }

    /** The newest slice this step closed, or {@code null} when it closed none. */
    public LedgerSlice closedSlice() {
        return closedSlices == null || closedSlices.isEmpty() ? null : closedSlices.get(closedSlices.size() - 1);
    }
}
