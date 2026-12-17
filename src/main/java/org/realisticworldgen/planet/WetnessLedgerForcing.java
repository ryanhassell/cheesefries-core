package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

/**
 * Forcing of the surface, root-zone and groundwater ledger on a LEDGER level (PHASE3-TASKS P3-8, rule D1). A 200-tick
 * wetness interval takes its water from the CLOSED slice that contains it, spread uniformly over the slice's own length,
 * and its sun, wind and temperature from that slice's means. Nothing here reads the watched ring: the ring's sub-slice
 * timing differs between a run and its reload (the watch set follows players), a slice does not, so replaying a slice
 * gives bit-identical soil.
 *
 * <p>Pure: imports only {@code java.*} and the planet package.
 */
public final class WetnessLedgerForcing {
    /** The wetness interval the soil ledger steps over. */
    public static final long INTERVAL_TICKS = 200;

    /** One interval of one model cell. {@code temperatureC} is NaN where no step sampled the atmos cell. */
    public record Interval(double liquidMm, double solidMm, double temperatureC, double windMetresPerSecond,
                           double solarFraction, boolean temperatureKnown, boolean sunKnown) {}

    private WetnessLedgerForcing() {}

    /**
     * The closed slice that answers {@code [from, to)}: the 1,200-tick slice that starts at or before {@code from}, or the
     * coarse day slice a compaction made of it. Null when the ledger holds neither yet (the consumer waits).
     */
    public static LedgerSlice covering(PrecipitationRouter router, long from, long to) {
        if (router == null || from < 0 || to <= from) return null;
        long sliceStart = Math.floorDiv(from, PrecipitationRouter.SLICE) * PrecipitationRouter.SLICE;
        LedgerSlice s = router.slice(sliceStart);
        if (s == null) s = router.slice(Math.floorDiv(from, PrecipitationRouter.DAY) * PrecipitationRouter.DAY);
        return s != null && s.startTick() <= from && s.endTick() >= to ? s : null;
    }

    /**
     * The interval's forcing. Liquid and solid are the slice's deposit scaled by {@code (to - from) / slice length}, so
     * the intervals of one slice add up to its deposit; a cell the slice did not wet gets zero.
     */
    public static Interval interval(LedgerSlice slice, AtmosGrid grid, int modelCell, long from, long to) {
        if (slice == null || grid == null || modelCell < 0 || from < slice.startTick() || to > slice.endTick() || to <= from)
            throw new IllegalArgumentException("invalid wetness slice interval");
        double share = (double) (to - from) / (double) slice.durationTicks();
        int k = java.util.Arrays.binarySearch(slice.cells(), modelCell);
        double liquid = k < 0 ? 0 : slice.liquid()[k] * share, solid = k < 0 ? 0 : slice.solid()[k] * share;
        int a = grid.atmosOfModel(modelCell);
        double ts = slice.meanTs()[a];
        double vx = slice.meanVx()[a], vz = slice.meanVz()[a];
        double wind = Double.isFinite(vx) && Double.isFinite(vz) ? Math.min(45, Math.hypot(vx, vz)) : 0;
        double sun = slice.meanSun()[a];
        boolean sunKnown = Double.isFinite(sun);
        return new Interval(Math.max(0, liquid), Math.max(0, solid), Double.isFinite(ts) ? ts : Double.NaN, wind,
                sunKnown ? Math.clamp(sun, 0, 1) : 0, Double.isFinite(ts), sunKnown);
    }
}
