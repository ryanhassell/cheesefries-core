package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.List;

/**
 * RIVER-TYPES-V2 RT-5 (T1 gorge, T2 cascade, T3 step-pool): what a mountain bed is made of, as PURE decisions over the L4
 * {@link BedRhythmLaw} sites. Three family laws, all functions of (reach, arc position, lateral position) so two chunks agree on a
 * feature that crosses their border (4.3), none of them a lattice, a cylinder, a constant spacing or a sine (2.5 R1, R2):
 *
 * <ul>
 *   <li>POTHOLES of a gorge: {@link BedRhythmLaw#potholes} sites where a scour field (grade, width, joints, rock hardness) passes its
 *       hashed threshold, each the summed kernel of a short wandering drill path ({@link BedRhythmLaw.Pothole#depthAt}), radius
 *       lognormal 1 to 2.2, depth 1 to 3, cut into the wetted bed under water. {@link Potholes#cut} answers the blocks cut at a column.</li>
 *   <li>STEP LINES of a step-pool: the step crests of {@link BedRhythmLaw#steps} (the very crests RT-R10's legacy depth factor uses,
 *       W2-A6), each a line of touching boulders across the wetted width that follows the crest line the law drew, so it curves.
 *       {@link StepLines#lineAt} says which column lies on a line; {@link #waterDrop} is the one block the water surface falls over a
 *       crest, only where the grade fall since the previous crest is at least a block.</li>
 *   <li>CASCADE rock: the bed of a cascade shows the rock between its boulders on a share of its columns, drawn per column from a
 *       hash, and its boulders are laid at twice the density ({@link #CASCADE_DENSITY}) by {@code RiverBoulderLayout}.</li>
 * </ul>
 *
 * <p>Units: arcs {@code s}, widths, lateral offsets {@code u} (blocks from the thalweg) in blocks; {@code half} is the channel
 * HALF width. Every bed feature here changes the bed by three blocks or less (design 8.0: allowed bed and bank features); no valley
 * term. Nothing here reads a planet, so a fresh and a reloaded planet agree.
 */
public final class MountainBedLaw {
    private MountainBedLaw() {}

    /** The deepest a pothole cuts the bed (blocks). */
    public static final int MAX_CUT = 3;
    /** A pothole's kernel reaches at most this far (blocks) from its centre: radius 2.2 plus the drill path's extent. */
    public static final double POTHOLE_REACH = 8;
    /** Half the thickness (blocks) of a step line along the channel: a line of boulders one to two blocks thick. */
    public static final double LINE_HALF = .75;
    /** The boulder density of a CASCADE reach over the legacy rapid and scatter density (design 4.1 T2: doubled). */
    public static final double CASCADE_DENSITY = 2;
    /** The share of a CASCADE bed's top blocks that show rock between the boulders (ESTIMATE, judged on the pictures). */
    public static final double CASCADE_ROCK = .55;
    /** A water surface drops over a crest only where the grade fall since the previous crest is at least this many blocks. */
    public static final double DROP_MIN_FALL = 1;

    // ---------------------------------------------------------------------------------------------- potholes

    /** The potholes of one reach, sorted by arc position. */
    public static final class Potholes {
        public static final Potholes NONE = new Potholes(List.of());
        private final BedRhythmLaw.Pothole[] holes;
        private final double[] s;

        Potholes(List<BedRhythmLaw.Pothole> list) {
            holes = list.toArray(new BedRhythmLaw.Pothole[0]);
            s = new double[holes.length];
            for (int i = 0; i < s.length; i++) s[i] = holes[i].s();
        }

        public int count() { return holes.length; }

        public BedRhythmLaw.Pothole hole(int i) { return holes[i]; }

        /** Arc positions of the potholes. */
        public double[] positions() { return s.clone(); }

        /** Radii of the potholes (the size the RG-12 size CV reads). */
        public double[] radii() {
            double[] r = new double[holes.length];
            for (int i = 0; i < r.length; i++) r[i] = holes[i].radius();
            return r;
        }

        /**
         * Whole blocks the bed is cut at arc {@code s}, lateral {@code u}, where the channel half width is {@code half}: 0 to
         * {@link #MAX_CUT}, and 0 outside the wetted bed (beyond {@code half - 1} of the thalweg, where the bank begins).
         */
        public int cut(double arc, double u, double half) {
            if (holes.length == 0 || Math.abs(u) > half - 1) return 0;
            int i = lowerBound(s, arc - POTHOLE_REACH);
            double best = 0;
            for (; i < s.length && s[i] <= arc + POTHOLE_REACH; i++) best = Math.max(best, holes[i].depthAt(arc - s[i], u - holes[i].u()));
            return Math.min(MAX_CUT, (int) Math.floor(best + .5));
        }
    }

    /**
     * The potholes of a reach: {@link BedRhythmLaw#potholes} over the reach's arcs, bed grade and full channel widths.
     *
     * @param hardness 0 to 1: how rocky the bed is (a soft bed scours none)
     */
    public static Potholes potholes(long seed, long key, double[] s, double[] grade, double[] width, double hardness) {
        if (s.length < 2) return Potholes.NONE;
        return new Potholes(BedRhythmLaw.potholes(seed, key, s, grade, width, hardness));
    }

    // ---------------------------------------------------------------------------------------------- step lines

    /** The step lines of a reach: one per crest of {@link BedRhythmLaw#steps}, in reach arc coordinates. */
    public static final class StepLines {
        public static final StepLines NONE = new StepLines(List.of());
        private final double[] s;
        private final double[] height;
        private final int[] drop;
        private final double[][][] line;

        StepLines(List<BedRhythmLaw.Step> steps) {
            int n = steps.size();
            s = new double[n];
            height = new double[n];
            drop = new int[n];
            line = new double[n][][];
            for (int i = 0; i < n; i++) {
                var st = steps.get(i);
                s[i] = st.s();
                height[i] = st.height();
                drop[i] = waterDrop(st);
                line[i] = bowed(st.s(), st.height(), st.line());
            }
        }

        public int count() { return s.length; }

        public double crest(int i) { return s[i]; }

        public double height(int i) { return height[i]; }

        /** Blocks the water falls over crest {@code i} (0 or 1). */
        public int drop(int i) { return drop[i]; }

        /** The along-channel position of crest {@code i}'s line at lateral {@code u} (the crest plus the line's offset). */
        public double lineAt(int i, double u) {
            double[][] l = line[i];
            if (l.length == 0) return s[i];
            if (u <= l[0][0]) return s[i] + l[0][1];
            if (u >= l[l.length - 1][0]) return s[i] + l[l.length - 1][1];
            int lo = 0, hi = l.length - 1;
            while (hi - lo > 1) {
                int mid = (lo + hi) >>> 1;
                if (l[mid][0] <= u) lo = mid; else hi = mid;
            }
            double t = (u - l[lo][0]) / (l[hi][0] - l[lo][0]);
            return s[i] + l[lo][1] + (l[hi][1] - l[lo][1]) * t;
        }

        /** The crest whose line passes within {@link #LINE_HALF} of arc {@code arc} at lateral {@code u}, inside the wetted width
         *  ({@code |u| <= half - .5}), or -1. */
        public int onLine(double arc, double u, double half) {
            if (s.length == 0 || Math.abs(u) > half - .5) return -1;
            int i = lowerBound(s, arc - 6);
            for (; i < s.length && s[i] <= arc + 6; i++) if (Math.abs(arc - lineAt(i, u)) <= LINE_HALF) return i;
            return -1;
        }

        /** True when the line of crest {@code i} spans the wetted width: it has a point at or beyond each bank. */
        public boolean spans(int i, double half) {
            double[][] l = line[i];
            return l.length >= 2 && l[0][0] <= -half + 1e-9 && l[l.length - 1][0] >= half - 1e-9;
        }
    }

    /** A smooth bump on [0, 1] that is 0 at both ends and 1 at {@code p} (two quadratic arms, so it is lopsided when p is off centre). */
    private static double bump(double x, double p) {
        double d = x < p ? (p - x) / p : (x - p) / (1 - p);
        return Math.max(0, 1 - d * d);
    }

    private static double hashUnit(long h, int k) {
        long z = h + k * 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 11) * 0x1.0p-53;
    }

    /**
     * RT-5. The crest line the law drew, given a real bow: a step crest in a real channel is a lobed plan (it arches downstream where the
     * water is deepest and trails at the banks, with a second lobe off the first), never a tilted ruled segment. Two lopsided bumps of
     * hashed sign, size and peak place, scaled by the wetted width, are added to the law's offsets at points about every 1.5 blocks. The
     * points keep the law's lateral ends, so the line still reaches both banks. A pure function of the crest (its arc and height), so the
     * painter, the boulder row and the tests all see the same line.
     */
    public static double[][] bowed(double s, double height, double[][] line) {
        if (line.length < 2) return line;
        double lo = line[0][0], hi = line[line.length - 1][0], w = hi - lo;
        if (!(w >= 2)) return line;
        long h = Double.doubleToLongBits(s) * 0x9E3779B97F4A7C15L ^ Double.doubleToLongBits(height) * 0xC2B2AE3D27D4EB4FL ^ 0x5EB0A11L;
        double amp = Math.max(.7, Math.min(2.4, .16 * w));
        double sign = hashUnit(h, 1) < .5 ? -1 : 1;
        double a1 = sign * (.65 + .35 * hashUnit(h, 2)), p1 = .25 + .5 * hashUnit(h, 3);
        double a2 = (hashUnit(h, 4) < .5 ? -1 : 1) * (.30 + .30 * hashUnit(h, 5)), p2 = Math.max(.1, Math.min(.9, p1 + (p1 < .5 ? 1 : -1) * (.25 + .2 * hashUnit(h, 6))));
        int n = (int) Math.max(4, Math.ceil(w / 1.5));
        double[][] out = new double[n + 1][];
        double[] us = new double[line.length], os = new double[line.length];
        for (int i = 0; i < line.length; i++) {us[i] = line[i][0]; os[i] = line[i][1];}
        for (int k = 0; k <= n; k++) {
            double x = k / (double) n, u = lo + w * x;
            out[k] = new double[] {u, interp(us, os, u) + amp * (a1 * bump(x, p1) + a2 * bump(x, p2))};
        }
        return out;
    }

    private static double interp(double[] xs, double[] ys, double x) {
        if (x <= xs[0]) return ys[0];
        int n = xs.length;
        if (x >= xs[n - 1]) return ys[n - 1];
        int i = 1;
        while (xs[i] < x) i++;
        double f = (x - xs[i - 1]) / (xs[i] - xs[i - 1]);
        return ys[i - 1] + (ys[i] - ys[i - 1]) * f;
    }

    /** The step lines of a reach from the law's steps (arcs already in reach coordinates, lines as the law drew them). */
    public static StepLines stepLines(List<BedRhythmLaw.Step> steps) {
        return steps.isEmpty() ? StepLines.NONE : new StepLines(new ArrayList<>(steps));
    }

    /**
     * Blocks the water surface falls over a crest: 1 where the grade fall since the previous crest ({@code height / ratio}, the step
     * height over its {@code H / (L S)}, which is {@code L S}) is at least {@link #DROP_MIN_FALL}, else 0.
     */
    public static int waterDrop(BedRhythmLaw.Step step) {
        return waterDrop(step.height() / Math.max(1e-6, step.ratio()));
    }

    /** {@link #waterDrop(BedRhythmLaw.Step)} from the grade fall (blocks) itself. */
    public static int waterDrop(double gradeFall) {
        return gradeFall >= DROP_MIN_FALL ? 1 : 0;
    }

    // ---------------------------------------------------------------------------------------------- the painters' decisions

    /** What one bed block of a mountain column is. */
    public enum Lay {WATER_CUT, ROCK, LEGACY}

    /** GORGE: the bed is the province's rock; a pothole cuts {@code cut} blocks of it to water. */
    public static Lay gorge(int cut, int depth) {
        return depth < cut ? Lay.WATER_CUT : Lay.ROCK;
    }

    /** STEP_POOL: the top block of a step line is rock (a boulder row), two deep where the water falls over it. */
    public static Lay stepPool(boolean onLine, int drop, int depth) {
        return onLine && depth < 1 + drop ? Lay.ROCK : Lay.LEGACY;
    }

    /** CASCADE: the top block shows rock where the column's rock field (in [0, 1), {@code MountainBeds.cascadeField}) is below {@link #CASCADE_ROCK}, else the legacy bed. */
    public static Lay cascade(double field, int depth) {
        return depth == 0 && field < CASCADE_ROCK ? Lay.ROCK : Lay.LEGACY;
    }

    // ---------------------------------------------------------------------------------------------- helpers

    private static int lowerBound(double[] a, double v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] < v) lo = mid + 1; else hi = mid;
        }
        return lo;
    }
}
