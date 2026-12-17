package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * RIVER-TYPES-V2 RT-8: the pure laws behind the decor family (ripples on a sand bed, the spring-head pool of a spring creek). Both are
 * functions of stored fields and a seed in {@code StrictMath}; neither calls the network, so two chunks, two builds and a fresh and a
 * reloaded planet agree.
 *
 * <p><b>Ripples (T6, RT-8b).</b> The ripple lines are {@link BedRhythmLaw#irregularRipples}: each line has its own wander, the spacing is wide and
 * uneven, the lines lie in patches with bare flats between, end inside the bed and fork. A column on a line (a strip about two blocks wide) is
 * lowered one block where the line's relief says so; the bed between lines keeps the terrain. Lowering only, one block, in shallow water: never a built-up bar.
 *
 * <p><b>The spring-head pool (T23).</b> {@link WaterBodyLaw#springHead} scours 2 to 5 vents into the real ground (a kernel sum, never a
 * disc); this class takes that hollow, keeps the part of it that lies below the creek's first water plane, removes every cell
 * whose neighbour would let the water out (so the pool stands in the ground, no rim is built), and keeps the one connected body at the
 * head. The pool is the footprint of the hollow, so it is as irregular as the ground and the scour.
 */
public final class RiverDecorLaw {
    private RiverDecorLaw() {}

    // ---------------------------------------------------------------------------------------------------- ripples

    /** A ripple line of full relief is lowered within this many blocks (perpendicular to the line) of its axis; a fainter line is narrower (.65 to 1). */
    public static final double TROUGH_HALF = 1.0;
    /** A line of less relief than this (blocks) is not lowered at all: ripples are fainter in places. */
    public static final double MIN_RELIEF = .45;
    /** Ripples lie in water this deep (blocks, bed to surface): at least 1.6 so a lowered trough keeps water over it, at most 4 (a pool). */
    public static final double MIN_DEPTH = 1.6, MAX_DEPTH = 4;
    /** Ripples keep this many blocks off the channel edge. */
    public static final double EDGE_MARGIN = 1.5;

    /**
     * The ripple lines of one reach (RT-8b), searchable by (arc position, lateral position). A line is the AXIS OF A TROUGH ({@code s + offset(u)}
     * over its own {@code u} range); the bed between two lines is the crest and keeps the bed as the terrain made it.
     */
    public static final class Ripples {
        private final BedRhythmLaw.Ripple[] lines;
        private final double[] nominal, lo, hi;
        private final double spanBelow, spanAbove;
        private final double length;

        Ripples(List<BedRhythmLaw.Ripple> list, double length) {
            BedRhythmLaw.Ripple[] a = list.toArray(new BedRhythmLaw.Ripple[0]);
            Arrays.sort(a, (p, q) -> Double.compare(p.s(), q.s()));
            this.lines = a;
            this.nominal = new double[a.length];
            this.lo = new double[a.length];
            this.hi = new double[a.length];
            double below = 0, above = 0;
            for (int i = 0; i < a.length; i++) {
                nominal[i] = a[i].s();
                double mn = Double.POSITIVE_INFINITY, mx = Double.NEGATIVE_INFINITY;
                for (double o : a[i].offset()) { mn = Math.min(mn, o); mx = Math.max(mx, o); }
                lo[i] = nominal[i] + mn;
                hi[i] = nominal[i] + mx;
                below = Math.max(below, -mn);
                above = Math.max(above, mx);
            }
            this.spanBelow = below;
            this.spanAbove = above;
            this.length = length;
        }

        public int count() { return lines.length; }

        public double length() { return length; }

        /** Blocks the bed is lowered at (s, u): 1 on a ripple line of enough relief (its axis, a strip about two blocks wide), else 0. */
        public int lowering(double s, double u) {
            // a line lies at nominal + offset, offset in [-spanBelow, spanAbove]: its nominal is in [s - spanAbove - 2, s + spanBelow + 2]
            int from = Arrays.binarySearch(nominal, s - spanAbove - 2);
            if (from < 0) from = -from - 1;
            for (int i = from; i < lines.length && nominal[i] <= s + spanBelow + 2; i++) {
                BedRhythmLaw.Ripple c = lines[i];
                if (c.height() < MIN_RELIEF || s < lo[i] - 2 || s > hi[i] + 2) continue;
                double[] us = c.u();
                if (u < us[0] || u > us[us.length - 1]) continue;
                double[] off = c.offset();
                double slope = interp(us, off, u + .5) - interp(us, off, u - .5);
                double d = Math.abs(s - (c.s() + interp(us, off, u))) / Math.sqrt(1 + slope * slope);
                double half = TROUGH_HALF * (.65 + .35 * Math.min(1, c.height()));
                if (d <= half) return 1;
            }
            return 0;
        }

        /** Line positions along the flow at lateral position {@code u}, ascending (the sites a test reads for spacing). */
        public double[] sitesAt(double u) {
            List<Double> out = new ArrayList<>();
            for (BedRhythmLaw.Ripple c : lines) {
                double[] us = c.u();
                if (c.height() < MIN_RELIEF || u < us[0] || u > us[us.length - 1]) continue;
                out.add(c.s() + interp(us, c.offset(), u));
            }
            double[] r = new double[out.size()];
            for (int i = 0; i < r.length; i++) r[i] = out.get(i);
            Arrays.sort(r);
            return r;
        }
    }

    /** The ripples of the reach keyed {@code key} over {@code length} blocks of {@code fullWidth} blocks of channel. */
    public static Ripples ripples(long seed, long key, double length, double fullWidth) {
        return new Ripples(BedRhythmLaw.irregularRipples(seed, key, 0, length, Math.max(2, fullWidth)), length);
    }

    private static double interp(double[] xs, double[] ys, double x) {
        int n = xs.length;
        if (x <= xs[0]) return ys[0];
        if (x >= xs[n - 1]) return ys[n - 1];
        int i = Arrays.binarySearch(xs, x);
        if (i >= 0) return ys[i];
        i = -i - 2;
        double f = (x - xs[i]) / (xs[i + 1] - xs[i]);
        return ys[i] + f * (ys[i + 1] - ys[i]);
    }

    // ---------------------------------------------------------------------------------------------------- spring pool

    /** The rim of the pool stands at least this many blocks over its water plane (the containment rule of 8.0: the lowest bank minus 1). */
    public static final double CLEARANCE = 1;
    /** The deepest the pool floor goes under its water plane, blocks. */
    public static final double POOL_MAX_DEPTH = 4;
    /** The scour kernel is cut off where it is thin, so the visible pool is about this much narrower than the law's nominal size; the call widens the law by it. */
    public static final double SIZE_GAIN = 1.0;
    /** The scour reaches its full lowering where it is this share of its deepest (a wide bowl: the pool takes most of the scour footprint). */
    public static final double BOWL = .15;
    /** A cell is in the hollow when the scour is at least this deep (blocks). */
    public static final double HOLLOW_MIN = .2;
    /** The hollow may reach into ground at most this far over the pool's water plane (it is a pool in a bank, not a pit in a hill). */
    public static final double BANK_OVER = 3;

    /**
     * One spring-head pool on a tile of block columns. {@link #lowered} is the pool floor (NaN outside the pool), {@link #level} the water
     * plane. Everything is indexed by block coordinates; {@code (x0, z0)} is the block of tile cell (0, 0).
     */
    public static final class Pool {
        public final int x0, z0, w, h;
        public final double level;
        final double[] lowered;
        final boolean[] vent;
        final int cells, vents;
        final double maxDepth;

        Pool(int x0, int z0, int w, int h, double level, double[] lowered, boolean[] vent, int cells, int vents, double maxDepth) {
            this.x0 = x0; this.z0 = z0; this.w = w; this.h = h; this.level = level;
            this.lowered = lowered; this.vent = vent; this.cells = cells; this.vents = vents; this.maxDepth = maxDepth;
        }

        public static Pool none(int x0, int z0, double level) {
            return new Pool(x0, z0, 0, 0, level, new double[0], new boolean[0], 0, 0, 0);
        }

        public boolean isEmpty() { return cells == 0; }

        public int area() { return cells; }

        public int ventCount() { return vents; }

        /** The deepest floor under the water plane, blocks. */
        public double maxDepth() { return maxDepth; }

        private int index(int x, int z) {
            int i = x - x0, j = z - z0;
            return i < 0 || j < 0 || i >= w || j >= h ? -1 : j * w + i;
        }

        /** The floor height of the pool at block column (x, z), or NaN when the column is not in the pool. */
        public double floor(int x, int z) {
            int i = index(x, z);
            return i < 0 ? Double.NaN : lowered[i];
        }

        public boolean inPool(int x, int z) { return !Double.isNaN(floor(x, z)); }

        public boolean vent(int x, int z) {
            int i = index(x, z);
            return i >= 0 && vent[i];
        }

        /** Block columns of the vents. */
        public int[][] ventColumns() {
            int[][] out = new int[vents][];
            int n = 0;
            for (int i = 0; i < vent.length && n < vents; i++) if (vent[i]) out[n++] = new int[] {x0 + i % w, z0 + i / w};
            return out;
        }

        /** The columns of the pool, as {x, z} pairs. */
        public List<int[]> columns() {
            List<int[]> out = new ArrayList<>();
            for (int i = 0; i < lowered.length; i++) if (!Double.isNaN(lowered[i])) out.add(new int[] {x0 + i % w, z0 + i / w});
            return out;
        }
    }

    /**
     * The spring-head pool at {@code (cx, cz)} (tile coordinates) of a tile of {@code tw x th} columns whose cell (0, 0) is block
     * {@code (x0, z0)}. {@code orig} are the ground heights, {@code rawWet} the columns the planet already waters (the creek's channel),
     * {@code level} the water plane of the creek's first cells and {@code size} the pool's nominal width (5 to 9 blocks).
     */
    public static Pool springPool(long seed, long key, double[] orig, boolean[] rawWet, int tw, int th, int x0, int z0, double cx, double cz,
                                  double size, double level) {
        return springPool(seed, key, orig, rawWet, tw, th, x0, z0, cx, cz, size, level, false);
    }

    /**
     * {@link #springPool(long, long, double[], boolean[], int, int, int, int, double, double, double, double)} with {@code inChannel}: the
     * scour may also deepen the columns the planet already waters (RT-11b, the resurgence of a whole river: its head is the river itself,
     * so the pool is a hollow in the river's own bed, not a basin beside a creek). The water plane is the river's and does not move, so
     * a hollow in a wet column only lowers its floor; the columns that were dry keep the containment rule.
     */
    public static Pool springPool(long seed, long key, double[] orig, boolean[] rawWet, int tw, int th, int x0, int z0, double cx, double cz,
                                  double size, double level, boolean inChannel) {
        float[] tile = new float[orig.length];
        for (int i = 0; i < tile.length; i++) tile[i] = (float) orig[i];
        long sd = seed ^ RiverMath.mix(key + 0x5B01L);
        WaterBodyLaw.Result res = WaterBodyLaw.springHead(tile, tw, th, cx, cz, size * SIZE_GAIN, sd);
        boolean[] wet = new boolean[tw * th];
        double[] hollow = new double[tw * th];
        double deepest = 0;
        for (int j = 0; j < res.h; j++) for (int i = 0; i < res.w; i++) deepest = Math.max(deepest, orig[(res.oz + j) * tw + res.ox + i] - res.ground[j * res.w + i]);
        for (int j = 0; j < res.h; j++) for (int i = 0; i < res.w; i++) {
            int t = (res.oz + j) * tw + res.ox + i;
            // the rock's joints bend the edge: a smooth hashed field of half a block over the scour, 2.5 blocks across (never a smooth disc)
            double raw = orig[t] - res.ground[j * res.w + i] + (orig[t] - res.ground[j * res.w + i] > 0 ? .45 * WaterBodyLaw.noise2(sd, x0 + res.ox + i, z0 + res.oz + j, 2.5, 0x77) : 0);
            // the scour's bell, steepened to a bowl: the full lowering (3 blocks) where the scour reaches 15 percent of its deepest, so a
            // pool of the law's size has walls and a floor, not a point
            double hol = raw >= HOLLOW_MIN && deepest > 0 ? WaterBodyLaw.MAX_FEATURE * RiverMath.smooth(Math.min(1, raw / (BOWL * deepest))) : 0;
            hollow[t] = hol;
            // the creek's own channel columns keep their bed: the pool is the hollow BESIDE and round the head, joined to the creek by its water
            if ((inChannel || !rawWet[t]) && hol >= HOLLOW_MIN && orig[t] - hol < level - .5 && (rawWet[t] || orig[t] <= level + BANK_OVER)) wet[t] = true;
        }
        // water must not leave: every neighbour of a pool cell is a pool cell, already water, or ground at or over the plane
        boolean changed = true;
        for (int pass = 0; pass < 24 && changed; pass++) {
            changed = false;
            for (int z = 0; z < th; z++) for (int x = 0; x < tw; x++) {
                int t = z * tw + x;
                if (!wet[t]) continue;
                boolean ok = x > 0 && z > 0 && x < tw - 1 && z < th - 1;
                if (ok) {
                    int[] nb = {t - 1, t + 1, t - tw, t + tw};
                    for (int n : nb) if (!(wet[n] || rawWet[n] || orig[n] >= level + CLEARANCE)) { ok = false; break; }
                }
                if (!ok) { wet[t] = false; changed = true; }
            }
        }
        // the body at the head: of the connected bodies, the largest one that comes within 6 blocks of the head
        boolean[] keep = new boolean[tw * th];
        boolean[] seen = new boolean[tw * th];
        int[] stack = new int[tw * th];
        int bestSize = 0;
        List<Integer> bestBody = null;
        for (int start = 0; start < wet.length; start++) {
            if (!wet[start] || seen[start]) continue;
            List<Integer> body = new ArrayList<>();
            double near = Double.POSITIVE_INFINITY;
            int sp = 0;
            stack[sp++] = start;
            seen[start] = true;
            while (sp > 0) {
                int t = stack[--sp];
                int x = t % tw, z = t / tw;
                body.add(t);
                near = Math.min(near, (x + .5 - cx) * (x + .5 - cx) + (z + .5 - cz) * (z + .5 - cz));
                if (x > 0 && wet[t - 1] && !seen[t - 1]) { seen[t - 1] = true; stack[sp++] = t - 1; }
                if (x < tw - 1 && wet[t + 1] && !seen[t + 1]) { seen[t + 1] = true; stack[sp++] = t + 1; }
                if (z > 0 && wet[t - tw] && !seen[t - tw]) { seen[t - tw] = true; stack[sp++] = t - tw; }
                if (z < th - 1 && wet[t + tw] && !seen[t + tw]) { seen[t + tw] = true; stack[sp++] = t + tw; }
            }
            if (near <= 36 && body.size() > bestSize) { bestSize = body.size(); bestBody = body; }
        }
        if (bestBody == null) return Pool.none(x0, z0, level);
        for (int t : bestBody) keep[t] = true;
        double[] lowered = new double[tw * th];
        Arrays.fill(lowered, Double.NaN);
        int cells = 0;
        double maxHollow = 0, maxDepth = 0;
        for (int t = 0; t < keep.length; t++) {
            if (!keep[t]) continue;
            lowered[t] = Math.min(orig[t] - hollow[t], level - 1);
            cells++;
            maxHollow = Math.max(maxHollow, hollow[t]);
            maxDepth = Math.max(maxDepth, level - lowered[t]);
        }
        // vents: the scour maxima of the kept hollow (strictly deepest within 2 blocks), at least 60 percent of the deepest, at most 5
        boolean[] vent = new boolean[tw * th];
        int vents = 0;
        List<int[]> cand = new ArrayList<>();
        for (int z = 0; z < th; z++) for (int x = 0; x < tw; x++) {
            int t = z * tw + x;
            if (!keep[t] || hollow[t] < .6 * maxHollow) continue;
            boolean top = true;
            for (int dz = -2; dz <= 2 && top; dz++) for (int dx = -2; dx <= 2 && top; dx++) {
                int xx = x + dx, zz = z + dz;
                if ((dx == 0 && dz == 0) || xx < 0 || zz < 0 || xx >= tw || zz >= th) continue;
                int n = zz * tw + xx;
                if (keep[n] && (hollow[n] > hollow[t] || (hollow[n] == hollow[t] && n < t))) top = false;
            }
            if (top) cand.add(new int[] {t});
        }
        cand.sort((p, q) -> Double.compare(hollow[q[0]], hollow[p[0]]));
        for (int i = 0; i < cand.size() && vents < 5; i++) { vent[cand.get(i)[0]] = true; vents++; }
        return new Pool(x0, z0, tw, th, level, lowered, vent, cells, vents, maxDepth);
    }
}
