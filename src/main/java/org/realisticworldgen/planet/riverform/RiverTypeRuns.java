package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.List;

/**
 * RIVER-TYPES-V2 section 2.2a: the run pass. A stem is typed station by station by {@link RiverTypeLaw}; this class removes the
 * blips so that a type change is a real change. Pure: the station sequence (downstream order, with each station's arc position
 * along the stem in blocks) is the whole input, so the result does not depend on the order in which stems are processed.
 *
 * <ul>
 *   <li>a run is a maximal sequence of stations with one type;</li>
 *   <li>{@code MIN_RUN}: bed forms {@code max(32 blocks, 6 W)}, planforms {@code max(64, 12 W)}, TUFA {@code 3 L_d}; site forms
 *       are exempt;</li>
 *   <li>a run shorter than its minimum takes, station by station, the runner-up rule (its own rule masked, and every rule it already gave up); the pass runs at
 *       most twice, then any remaining short run joins the longer neighbour (ties: the upstream one; a non-site neighbour is
 *       preferred over a site-form neighbour, so a 1-station waterfall site is never grown by a neighbour's blip).</li>
 * </ul>
 */
public final class RiverTypeRuns {
    private RiverTypeRuns() {}

    /** Bed form minimum run: blocks and channel widths. A LOOK knob in {@code RiverTypes.knobs} later, bounded to these ranges. */
    public static final double BED_MIN_BLOCKS = 32, BED_MIN_W = 6;
    /** Planform minimum run (about one meander wavelength). */
    public static final double PLAN_MIN_BLOCKS = 64, PLAN_MIN_W = 12;
    /** The tufa dam spacing used for the 3-dam minimum, blocks (the 6-20 block range of T15, mid value). ESTIMATE. */
    public static final double TUFA_DAM_SPACING = 13;
    /** The runner-up pass runs at most this many times. */
    public static final int MAX_PASSES = 2;

    /** A run: stations {@code [from, to]} inclusive. */
    public record Run(int from, int to, RiverType type) {
        public int count() {
            return to - from + 1;
        }
    }

    /** The block length each station owns: half the gap to each neighbour (an end station owns half its one gap). */
    public static double[] stationLengths(double[] arc) {
        int n = arc.length;
        double[] len = new double[n];
        if (n == 1) return len;
        for (int i = 0; i < n; i++) {
            double a = i > 0 ? arc[i] - arc[i - 1] : 0, b = i + 1 < n ? arc[i + 1] - arc[i] : 0;
            len[i] = .5 * (a + b);
        }
        return len;
    }

    /** The maximal runs of a type sequence, in order. */
    public static List<Run> runs(RiverType[] t) {
        List<Run> out = new ArrayList<>();
        int s = 0;
        for (int i = 1; i <= t.length; i++) {
            if (i == t.length || t[i] != t[s]) {
                if (t.length > 0) out.add(new Run(s, i - 1, t[s]));
                s = i;
            }
        }
        return out;
    }

    /** The minimum run length in blocks of a run of {@code type} over channel width {@code meanW}; 0 for a site form. */
    public static double minRun(RiverType type, double meanW) {
        if (type.site()) return 0;
        if (type == RiverType.TUFA) return 3 * TUFA_DAM_SPACING;
        if (type.planform()) return Math.max(PLAN_MIN_BLOCKS, PLAN_MIN_W * meanW);
        return Math.max(BED_MIN_BLOCKS, BED_MIN_W * meanW);
    }

    private static double runLength(Run r, double[] len) {
        double s = 0;
        for (int i = r.from; i <= r.to; i++) s += len[i];
        return s;
    }

    private static double meanW(Run r, RiverTypeLaw.Inputs[] st) {
        double s = 0;
        for (int i = r.from; i <= r.to; i++) s += st[i].W();
        return s / r.count();
    }

    private static boolean isShort(Run r, RiverTypeLaw.Inputs[] st, double[] len) {
        double min = minRun(r.type, meanW(r, st));
        return min > 0 && runLength(r, len) < min;
    }

    /**
     * The final type of every station of one stem. {@code st} is in downstream order, {@code arc} the arc position of each
     * station along the stem in blocks (ascending).
     */
    public static RiverType[] apply(RiverTypeLaw.Inputs[] st, double[] arc) {
        int n = st.length;
        if (arc.length != n) throw new IllegalArgumentException("arc and stations differ in length");
        RiverType[] t = new RiverType[n];
        RiverTypeLaw.Terms[] terms = new RiverTypeLaw.Terms[n];
        for (int i = 0; i < n; i++) {
            terms[i] = RiverTypeLaw.terms(st[i]);
            t[i] = RiverTypeLaw.type(st[i], terms[i], 0L);
        }
        if (n < 2) return t;
        double[] len = stationLengths(arc);
        long[] mask = new long[n]; // every type a station has already given up: the runner-up never goes back to one
        for (int pass = 0; pass < MAX_PASSES; pass++) {
            RiverType[] next = t.clone();
            boolean changed = false;
            for (Run r : runs(t)) {
                if (!isShort(r, st, len)) continue;
                for (int i = r.from; i <= r.to; i++) {
                    mask[i] |= 1L << r.type.ordinal();
                    RiverType alt = RiverTypeLaw.type(st[i], terms[i], mask[i]);
                    if (alt != next[i]) {
                        next[i] = alt;
                        changed = true;
                    }
                }
            }
            t = next;
            if (!changed) break;
        }
        join(t, st, len);
        return t;
    }

    /** Any remaining short run joins the longer neighbour, shortest first (ties: the earlier run). */
    private static void join(RiverType[] t, RiverTypeLaw.Inputs[] st, double[] len) {
        while (true) {
            List<Run> rs = runs(t);
            if (rs.size() < 2) return;
            int pick = -1;
            double best = Double.POSITIVE_INFINITY;
            for (int k = 0; k < rs.size(); k++) {
                Run r = rs.get(k);
                if (!isShort(r, st, len)) continue;
                double l = runLength(r, len);
                if (l < best) {
                    best = l;
                    pick = k;
                }
            }
            if (pick < 0) return;
            Run r = rs.get(pick);
            Run prev = pick > 0 ? rs.get(pick - 1) : null, nxt = pick + 1 < rs.size() ? rs.get(pick + 1) : null;
            Run into;
            if (prev == null) into = nxt;
            else if (nxt == null) into = prev;
            else if (prev.type.site() != nxt.type.site()) into = prev.type.site() ? nxt : prev;
            else into = runLength(nxt, len) > runLength(prev, len) ? nxt : prev;
            for (int i = r.from; i <= r.to; i++) t[i] = into.type;
        }
    }

    /** Final results (type, modifiers, water class) of one stem: the run pass, then the modifiers of the final types. */
    public static RiverTypeLaw.Result[] classifyStem(RiverTypeLaw.Inputs[] st, double[] arc) {
        RiverType[] t = apply(st, arc);
        RiverTypeLaw.Result[] out = new RiverTypeLaw.Result[t.length];
        for (int i = 0; i < t.length; i++) out[i] = RiverTypeLaw.decorate(st[i], t[i]);
        return out;
    }
}
