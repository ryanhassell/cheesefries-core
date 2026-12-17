package org.realisticworldgen.planet.riverform;

/**
 * RIVER-TYPES-V2 section 2.2 station helpers, pure: the water slope over a window along a stem and the {@code springUp} pass.
 * Read-only support for the census (RT-1) and, later, the type store (RT-4). Nothing here is read by generation.
 */
public final class StationMath {
    private StationMath() {}

    /** Number of stations the classifier runs at on one reach: {@code t = k / 16}, {@code k = 0..16} (2.2). */
    public static final int STATIONS = 17;

    /** The water level at arc position {@code a} of a profile ({@code arc} ascending, ties allowed), linear between stations
     *  and clamped to the ends. */
    public static double waterAt(double[] arc, double[] water, double a) {
        int n = arc.length;
        if (n == 1 || a <= arc[0]) return water[0];
        if (a >= arc[n - 1]) return water[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (arc[mid] <= a) lo = mid; else hi = mid;
        }
        double span = arc[hi] - arc[lo];
        return span <= 0 ? water[lo] : water[lo] + (water[hi] - water[lo]) * (a - arc[lo]) / span;
    }

    /**
     * The water slope (m per m, never negative) over a window of {@code window} blocks centred on station {@code i} of a stem
     * profile, read along the stem across reach joins. Near an end the window slides inwards to keep its length, and it
     * shrinks only when the whole stem is shorter than the window.
     */
    public static double windowSlope(double[] arc, double[] water, int i, double window) {
        int n = arc.length;
        if (n < 2) return 0;
        double lo = arc[0], hi = arc[n - 1], total = hi - lo;
        if (total <= 0) return 0;
        double w = Math.min(Math.max(window, 1e-9), total);
        double a0 = arc[i] - w / 2, a1 = arc[i] + w / 2;
        if (a0 < lo) { a0 = lo; a1 = lo + w; }
        if (a1 > hi) { a1 = hi; a0 = hi - w; }
        double drop = waterAt(arc, water, a0) - waterAt(arc, water, a1);
        return Math.max(0, drop / (a1 - a0));
    }

    /** The window of 2.2: {@code max(3 stations, 10 W)}, with the station spacing taken locally. */
    public static double windowBlocks(double spacing, double W) {
        return Math.max(3 * spacing, 10 * W);
    }

    /**
     * The {@code springUp} pass (2.2): per reach, the channel distance in blocks from the nearest SPRING head upstream to the
     * START of the reach, {@link Double#POSITIVE_INFINITY} if there is none. Distances propagate down the network once, taking
     * the minimum over the reaches that feed a reach.
     *
     * @param down        index of the reach each reach flows into, or -1
     * @param length      reach length in blocks
     * @param springHead  true for a reach with no feeder whose source is a spring
     * @param upstreamFirst reach indices ordered so that every reach comes after all of its feeders
     */
    public static double[] springUpStart(int[] down, double[] length, boolean[] springHead, int[] upstreamFirst) {
        int n = down.length;
        double[] start = new double[n];
        for (int r = 0; r < n; r++) start[r] = springHead[r] ? 0 : Double.POSITIVE_INFINITY;
        for (int r : upstreamFirst) {
            int d = down[r];
            if (d >= 0) start[d] = Math.min(start[d], start[r] + length[r]);
        }
        return start;
    }
}
