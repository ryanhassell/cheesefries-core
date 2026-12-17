package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.List;

/**
 * RIVER-TYPES-V2 RT-7, the tufa-dam law (T15; design 4.0 L4 and 4.1, rev 4): a rim of {@code TRAVERTINE} across the channel every
 * 6 to 20 blocks, 1 to 2 blocks over the bed upstream, with a pool held behind it. PURE: a function of the arrays of one reach (arc
 * positions, bed elevation along the thalweg, the lowest bank across the channel at each position, channel width) and a seed, in
 * {@code StrictMath}. It calls no model, so two chunks, two builds and a fresh and a reloaded planet agree (2.5 R6).
 *
 * <p>NOTHING HERE IS DRAWN. The sites, heights and crest plans are {@link BedRhythmLaw#tufaDams} (renewal spacing with a mean of
 * {@code clamp(4 W, 6, 20)} and CV .45, snapped to the real bed's grade maxima; crest heights lognormal in [1, 2]; the crest plan the front of a lip
 * growth that advances faster where the flow is fast, so it bows downstream in lobes; a pool never above the lowest bank less one
 * block, and a dam that cannot be built that way is not placed). What this class adds is the QUERY a painter needs: the height of
 * the rim at any (arc position, lateral position) and the level of the pool at any arc position, both pure functions of the reach.
 *
 * <p>The rim's cross-section along the flow has a flat crest, a long gentle upstream face (the pool shoals into it) and a short
 * steeper downstream face (the riser), each a smoothstep, with the edge of both faces wandering by a value noise of (lateral,
 * arc) so no rim is a ruled band: the rim is round-shouldered, never a sine or an ellipse (2.5 R1). The lateral extent is the crest
 * plan itself: zero offset at both banks, a downstream bow between.
 *
 * <p>Units: blocks. {@code s} runs down the reach from its upstream end, {@code u} is the lateral position from the thalweg,
 * positive to the left bank, as {@link BedRhythmLaw} has it.
 */
public final class TufaDamLaw {
    private TufaDamLaw() {}

    /** The rim's upstream and downstream face half-lengths are {@code FACE_UP + FACE_UP_H h} and {@code FACE_DOWN + FACE_DOWN_H h}
     *  blocks (ESTIMATES, tuned on pictures: a rim is 2 to 4 blocks across the flow, the upstream face the longer). */
    static final double FACE_UP = 1.2, FACE_UP_H = .8, FACE_DOWN = .9, FACE_DOWN_H = .3;
    /** Share of a face that the flat crest covers before the smoothstep begins. */
    static final double CREST_FLAT = .25;
    /** How far the edge of a face wanders (fraction of its length) with the noise, and the noise wavelength in blocks. */
    static final double EDGE_WANDER = .35, EDGE_LAMBDA_U = 2.2, EDGE_LAMBDA_S = 3.1;
    /** A rim is a block deep where it stands at least this high (half a block: heights round to the nearest whole block). */
    public static final double BLOCK_ROUND = .5;
    /** The bank is read at samples a couple of blocks apart and interpolated between them; this slack (blocks) keeps a pool below the bank
     *  between two samples too. */
    public static final double BANK_SLACK = .25;
    private static final int SALT_EDGE = 0x3180;

    /** The dams of one reach and their queries. Immutable. */
    public static final class Dams {
        private final long seed;
        private final long key;
        private final double length;
        private final List<BedRhythmLaw.Dam> dams;
        private final double[] bed, poolLength;
        private final double[] sites;

        Dams(long seed, long key, double length, List<BedRhythmLaw.Dam> dams, double[] poolLength) {
            this.seed = seed;
            this.key = key;
            this.length = length;
            this.dams = List.copyOf(dams);
            this.poolLength = poolLength;
            this.bed = new double[dams.size()];
            this.sites = new double[dams.size()];
            for (int i = 0; i < bed.length; i++) {
                bed[i] = dams.get(i).poolLevel() - dams.get(i).height();
                sites[i] = dams.get(i).s();
            }
        }

        public boolean isEmpty() {
            return dams.isEmpty();
        }

        public int count() {
            return dams.size();
        }

        public double length() {
            return length;
        }

        public BedRhythmLaw.Dam dam(int i) {
            return dams.get(i);
        }

        /** The bed elevation under dam {@code i} before the rim was built (pool level minus height). */
        public double bed(int i) {
            return bed[i];
        }

        /** Along-channel extent of the pool behind dam {@code i}, blocks. */
        public double poolLength(int i) {
            return poolLength[i];
        }

        /** Arc positions of the dam sites, ascending. */
        public double[] sites() {
            return sites.clone();
        }

        /** The position along the channel of dam {@code i}'s crest line at lateral position {@code u}. */
        public double crestAt(int i, double u) {
            var d = dams.get(i);
            return d.s() + BedRhythmLaw.interp(d.u(), d.offset(), u);
        }

        /**
         * The height of the rim, in blocks over the upstream bed, at arc position {@code s} and lateral position {@code u}: the
         * greatest over the dams that reach it, 0 where none does. At the crest line of dam {@code i} it is exactly that
         * dam's height, so the crest level is the pool level.
         */
        public double rimHeight(double s, double u) {
            if (dams.isEmpty()) return 0;
            double best = 0;
            int first = lowerBound(s - 12);
            for (int i = first; i < dams.size() && sites[i] <= s + 12; i++) best = Math.max(best, rimOf(i, s, u));
            return best;
        }

        /** The rim in whole blocks at the column: its height rounded half up, so a 1.0-1.49 rim is one block and 1.5-2 is two. */
        public int rimBlocks(double s, double u) {
            return (int) Math.floor(rimHeight(s, u) + BLOCK_ROUND);
        }

        private double rimOf(int i, double s, double u) {
            var d = dams.get(i);
            double h = d.height();
            double crest = d.s() + BedRhythmLaw.interp(d.u(), d.offset(), u);
            double along = s - crest;
            double up = FACE_UP + FACE_UP_H * h, down = FACE_DOWN + FACE_DOWN_H * h;
            // the edge of both faces wanders with a smooth noise of (lateral, arc): a rim is not a ruled band
            double wander = 1 + EDGE_WANDER * BedRhythmLaw.noise2(seed, key * 131 + i, u / EDGE_LAMBDA_U, s / EDGE_LAMBDA_S, SALT_EDGE);
            double e = along < 0 ? -along / (up * wander) : along / (down * wander);
            if (e >= 1) return 0;
            if (e <= CREST_FLAT) return h;
            return h * (1 - RiverMath.smooth((e - CREST_FLAT) / (1 - CREST_FLAT)));
        }

        /**
         * The level of the pool at arc position {@code s}: the pool level (crest level) of the next dam downstream when {@code s} lies in
         * its pool, NaN where no pool stands. The pool is the reach of bed the dam drowns: {@code h / grade} long, never longer than
         * the gap to the dam above it.
         */
        public double poolLevel(double s) {
            int i = lowerBound(s);
            if (i >= dams.size()) return Double.NaN;
            return s >= sites[i] - poolLength[i] ? dams.get(i).poolLevel() : Double.NaN;
        }

        /** Index of the first dam whose site is at or after {@code s}. */
        private int lowerBound(double s) {
            int lo = 0, hi = sites.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (sites[mid] < s) lo = mid + 1; else hi = mid;
            }
            return lo;
        }

        /** Arc-position gaps between successive dam sites (the spacing RG-12 reads). */
        public double[] gaps() {
            double[] g = new double[Math.max(0, sites.length - 1)];
            for (int i = 0; i < g.length; i++) g[i] = sites[i + 1] - sites[i];
            return g;
        }

        /** Crest heights, in dam order. */
        public double[] heights() {
            double[] h = new double[dams.size()];
            for (int i = 0; i < h.length; i++) h[i] = dams.get(i).height();
            return h;
        }
    }

    /** The reach holds no dam. */
    public static Dams none(long seed, long key, double length) {
        return new Dams(seed, key, length, List.of(), new double[0]);
    }

    /**
     * The dams of one reach. {@code s} ascends along the reach; {@code bedZ} is the bed elevation at each position, {@code bankZ} the
     * lowest bank across the channel there and {@code width} the channel width. {@code obstacles} are arc positions that nucleate a
     * dam (a fallen log, a boulder); may be empty.
     */
    public static Dams build(long seed, long key, double[] s, double[] bedZ, double[] bankZ, double[] width, double[] obstacles) {
        int n = s.length;
        double length = n == 0 ? 0 : s[n - 1];
        if (n < 3) return none(seed, key, length);
        List<BedRhythmLaw.Dam> raw = BedRhythmLaw.tufaDams(seed, key, s, bedZ, bankZ, width, obstacles);
        if (raw.isEmpty()) return none(seed, key, length);
        List<BedRhythmLaw.Dam> sorted = new ArrayList<>(raw);
        sorted.sort((x, y) -> Double.compare(x.s(), y.s()));
        // The pond a dam drowns is the stretch of bed upstream that lies below its pool level, no longer than 90 percent of the gap to the dam
        // above (the law's own window is a grade estimate; this one is the real bed). The pool must stand a block below the lowest bank along
        // that pond, so a dam whose pond meets a low bank is lowered to fit it, and refused when no block of pool is left (5 item 7).
        List<BedRhythmLaw.Dam> dams = new ArrayList<>();
        List<Double> ponds = new ArrayList<>();
        double previous = Double.NEGATIVE_INFINITY;
        for (var d : sorted) {
            double bed = d.poolLevel() - d.height();
            double gap = Double.isInfinite(previous) ? d.s() - s[0] : d.s() - previous;
            double limit = Math.max(s[0], d.s() - Math.max(0, Math.min(.9 * gap, 6 * BedRhythmLaw.DAM_SPACING_MAX)));
            double height = d.height();
            double pond = 0;
            for (int pass = 0; pass < 2; pass++) {
                double level = bed + height;
                double lo = d.s(), lowest = BedRhythmLaw.interp(s, bankZ, d.s());
                for (int k = n - 1; k >= 0; k--) {
                    if (s[k] > d.s()) continue;
                    if (s[k] < limit) break;
                    lo = s[k];
                    lowest = Math.min(lowest, bankZ[k]);
                    if (bedZ[k] >= level) break;
                }
                pond = d.s() - lo;
                height = Math.min(height, lowest - BedRhythmLaw.DAM_BANK_FREEBOARD - BANK_SLACK - bed);
                if (height < 1) break;
            }
            if (height < 1) continue;
            dams.add(height == d.height() ? d : new BedRhythmLaw.Dam(d.s(), height, bed + height, d.u(), d.offset()));
            ponds.add(pond);
            previous = d.s();
        }
        if (dams.isEmpty()) return none(seed, key, length);
        double[] pool = new double[dams.size()];
        for (int i = 0; i < pool.length; i++) pool[i] = ponds.get(i);
        return new Dams(seed, key, length, dams, pool);
    }

    /**
     * Containment (design 5 item 7): the pool of every dam stands at least {@link BedRhythmLaw#DAM_BANK_FREEBOARD} below the lowest bank
     * along its pond. Returns the worst margin in blocks (lowest bank minus pool level minus the freeboard); a negative result is a
     * breach.
     */
    public static double worstMargin(Dams dams, double[] s, double[] bankZ) {
        double worst = Double.POSITIVE_INFINITY;
        for (int i = 0; i < dams.count(); i++) {
            var d = dams.dam(i);
            double lo = d.s() - dams.poolLength(i);
            double lowest = BedRhythmLaw.interp(s, bankZ, d.s());
            for (int k = 0; k < s.length; k++) if (s[k] >= lo && s[k] <= d.s()) lowest = Math.min(lowest, bankZ[k]);
            worst = Math.min(worst, lowest - d.poolLevel() - BedRhythmLaw.DAM_BANK_FREEBOARD);
        }
        return worst;
    }
}
