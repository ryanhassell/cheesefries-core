package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * L4 of the river-types v2 realism design (section 4.0): the rhythm of the bed. Where pools, riffles, steps, tufa dams, falls,
 * potholes and ripples sit along a reach, and how big each one is, come from a process (a curvature maximum, a keystone
 * boulder, a grade maximum, a profile drop) or from a renewal law with a stated coefficient of variation, never from a fixed
 * period. Nothing here is a circle, an ellipse, a sine, a ruled line or a mirror (2.5 R1, R2).
 *
 * <p>The law is PURE and NEUTRAL: every method is a function of arrays the caller passes (arc positions, curvature, boulder
 * list, bed profile, bank profile, grade, width) and a seed, in {@code StrictMath}, with draws from {@link RiverMath#unit}
 * hashes only. It never calls {@code RiverNetwork}, so two chunks, two builds and a fresh and a reloaded planet agree (2.5 R6).
 * Nothing in generation calls it yet: it replaces, at a later card, the {@code sin^2} pool phase (RiverNetwork poolRiffle and
 * poolPhase), the periodic step cycle (RiverNetwork stepPool), the fixed 13-block tufa spacing
 * ({@link RiverTypeRuns#TUFA_DAM_SPACING}), the equal thirds of a world waterfall and the hand-placed {@code r = 1.7} potholes
 * of the type sheet.
 *
 * <p>Units: arc positions {@code s}, widths, heights, radii, lateral offsets {@code u} (blocks from the thalweg, positive to
 * the left bank) are all blocks; grades are blocks per block, positive downstream-down.
 *
 * <p>Every stochastic law names its source and its target statistic (2.5 R4); a number not confirmed from a source is marked
 * PROVISIONAL, and the calibration commit of RT-R0 either confirms or replaces it.
 */
public final class BedRhythmLaw {
    private BedRhythmLaw() {}

    // ---------------------------------------------------------------------------------------------- laws and numbers

    /** Pool spacing in straight runs: lognormal, mean 6 channel widths, CV .4 (Keller and Melhorn 1978; Montgomery et al. 1995
     *  give 5 to 7 W). Target statistic: spacing CV .3-.5 (RG-12). */
    public static final double POOL_SPACING_W = 6, POOL_SPACING_CV = .4;
    /** A bend pool needs W|kappa| of at least this (a radius of curvature of 20 W or less) to count as a bend (ESTIMATE). */
    public static final double BEND_MIN = .05;
    /** Two bend pools lie at least this many channel widths apart: pools recur every 5 to 7 W (Keller and Melhorn 1978;
     *  Montgomery et al. 1995), so noisy curvature must not flood a reach with a pool every 2 to 3 W; the stronger maximum wins. */
    public static final double BEND_SEPARATION_W = 4;
    /** Bend pool depth over the mean depth: {@code 1 + BEND_GAIN min(W |kappa|, .6)}: scour grows with W/R (Ikeda 1984;
     *  Dietrich and Smith 1984 measure a pool of about 2 to 3 times the mean depth at W/R .4-.6). */
    public static final double BEND_GAIN = 2.5;
    /** A boulder this wide (blocks) or wider forces a scour pool just downstream (Montgomery et al. 1995, forced pools). */
    public static final double FORCED_MIN_D = 2;
    /** Riffle (shoal) depth factor, median; the old law spanned .62 to 1.62 around a mean of 1.1. */
    public static final double RIFFLE_FACTOR = .62;

    /** Step heights: lognormal, median 1.4 blocks, clamped to [1, 2]; spacing {@code L = H / (c S)} with {@code c} drawn
     *  uniformly in [1, 2] (Abrahams, Li and Atkinson 1995: step-pools adjust to {@code H / (L S)} of 1 to 2; the same
     *  relation holds from flume to field). Target: the mean of H / (L S) in [1, 2]; spacing CV .3-.7 (RG-12). */
    public static final double STEP_H_MEDIAN = 1.4, STEP_H_SIGMA = .4, STEP_C_MIN = 1, STEP_C_MAX = 2;
    /** Below this grade a reach has no step-pools (Montgomery and Buffington 1997: step-pool 3-10 percent; the lower edge is an ESTIMATE). */
    public static final double STEP_MIN_GRADE = .03;

    /** Tufa dam spacing: lognormal, mean {@code clamp(4 W, 6, 20)} blocks, CV .45 (design 4.0; the CV floor is .4 or more).
     *  Crest heights 1 to 2 blocks (Pentecost 2005; Arp et al. 1999 describe dams of centimetres to metres, scaled here). */
    public static final double DAM_SPACING_W = 4, DAM_SPACING_MIN = 6, DAM_SPACING_MAX = 20, DAM_SPACING_CV = .45;
    /** A pool behind a dam never reaches above the lowest bank, less this many blocks. */
    public static final double DAM_BANK_FREEBOARD = 1;
    /** Dam crest height before clamping to [1, 2]: lognormal, median 1.4, sigma .4 (ESTIMATE; gives a size CV near .25, RG-12). */
    public static final double DAM_H_MEDIAN = 1.4, DAM_H_SIGMA = .4;

    /** Falls: a drop of {@code N} tiers is split by a stick-breaking partition (Beta(1, alpha) breaks, alpha 1.5), never in
     *  equal parts (design 4.0; the Beta(1, alpha) break is the standard stick-breaking process, Sethuraman 1994). */
    public static final double FALL_ALPHA = 1.5, FALL_SINGLE = .4;
    public static final int FALL_MAX_TIERS = 4;

    /** Pothole radius: lognormal, median 1.5 blocks, CV .25, clamped to [1, 2.2] (design 4.0 says 1-2; Whipple et al. 2000
     *  describe potholes as scour in a jointed bed where flow is energetic). Depth 1 to 3 blocks. */
    public static final double POTHOLE_RADIUS_MEDIAN = 1.5, POTHOLE_RADIUS_CV = .25;
    /** Scour gain: the acceptance rate of a hashed site is {@code gain x flow x joint} (ESTIMATE; the census sets it). */
    public static final double POTHOLE_GAIN = .9;
    public static final int POTHOLE_CELL = 4;

    public static final double RIPPLE_SPACING = 4, RIPPLE_SPACING_CV = .4;
    /** RT-8b irregular ripples: mean line spacing and CV (dunes in 1.6 to 4 blocks of water are wider than 4), the patch noise cell along the flow
     *  and across the bed (blocks), and the noise level above which a rippled patch lies (a little under 0 so about half of the bed is rippled). */
    public static final double IRREG_SPACING = 5.0, IRREG_SPACING_CV = .45, PATCH_S = 32, PATCH_U = 30, RIPPLE_GAP = 2.0, PATCH_THRESHOLD = -.05;

    private static final int SALT_POOL = 0x1100, SALT_RUN = 0x1140, SALT_FORCED = 0x1180, SALT_RIFFLE = 0x11C0,
            SALT_STEP = 0x2100, SALT_DAM = 0x3100, SALT_FALL = 0x4100, SALT_HOLE = 0x5100, SALT_RIPPLE = 0x6100;

    // ---------------------------------------------------------------------------------------------- records

    /** A pool or riffle site. {@code size} is a depth factor over the mean depth (a pool 1.1-3, a riffle .5-.9); {@code length}
     *  is the along-channel extent; {@code side} is +1 left, -1 right, 0 for a riffle. */
    public record Site(Kind kind, double s, double size, double length, int side) {}

    public enum Kind { BEND_POOL, RUN_POOL, FORCED_POOL, RIFFLE }

    /** Boulders along a reach: arc position, lateral offset (blocks) and diameter (blocks). The arrays are parallel; a
     *  boulder list from {@code RiverBoulderLayout} is converted by the caller. */
    public record Boulders(double[] s, double[] u, double[] d) {
        public Boulders {
            if (s.length != u.length || s.length != d.length) throw new IllegalArgumentException("boulder arrays differ in length");
        }
        public static final Boulders NONE = new Boulders(new double[0], new double[0], new double[0]);
        public int count() { return s.length; }
    }

    /** A step: crest arc position, height, the index of its keystone boulder (-1 when it rests on a sill with no boulder), the
     *  crest line as {@code {u, offset}} pairs sorted by u (offset along the channel from {@code s}; this is the line the
     *  boulders make, so it curves), {@code H / (L S)} for the spacing from the previous crest, and the window
     *  {@code [windowLo, windowHi]} the keystone was chosen from (the largest boulder in it). */
    public record Step(double s, double height, int keystone, double[][] line, double ratio, double windowLo, double windowHi) {
        /** The crest's along-channel offset at lateral position {@code u} (linear between the line's points, held beyond). */
        public double offsetAt(double u) {
            return interp(column(line, 0), column(line, 1), u);
        }
    }

    /** A tufa dam: crest arc position, crest height over the bed (1 to 2), pool level (bed + height), and the crest plan as
     *  offsets downstream of {@code s} at the lateral positions {@code u} (zero at both banks). */
    public record Dam(double s, double height, double poolLevel, double[] u, double[] offset) {}

    /** One tier of a split fall: arc position and drop in blocks. */
    public record Tier(double s, int drop) {}

    /** The plan of one fall tier's lip: offsets along the channel (blocks, positive downstream) at lateral positions {@code u}
     *  from bank to bank. A knickpoint wanders, and the lip is notched upstream where the flow concentrates. */
    public record Crest(double[] u, double[] offset) {
        public double offsetAt(double x) { return interp(u, offset, x); }
    }

    /** A fall site found on a profile: position, drop in blocks over the window, and whether a lithology contact sits there. */
    public record FallSite(double s, double drop, boolean contact) {}

    /** A pothole: centre, radius, depth (blocks), and the short wandering drill path as offsets from the centre. */
    public record Pothole(double s, double u, double radius, int depth, double[][] path) {
        /** Depth of the cut at an offset {@code (ds, du)} from the centre: the summed kernel of the drill path, capped at the
         *  pothole's depth. A kernel summed along a path, never a stamped disc (2.5 R1). */
        public double depthAt(double ds, double du) {
            double sum = 0;
            for (double[] p : path) {
                double dx = ds - p[0], dy = du - p[1], q = (dx * dx + dy * dy) / (radius * radius);
                if (q < 1) {
                    double w = 1 - q;
                    sum += w * w * (1 + .6 * w);
                }
            }
            return depth * Math.min(1, sum);
        }
    }

    /** A ripple crest: nominal arc position, relief (blocks), and its line as offsets at lateral positions {@code u}. A crest
     *  that covers only part of the width is a bifurcation end (a defect): {@code u[0] > -width/2} or the last above
     *  {@code width/2}. */
    public record Ripple(double s, double height, boolean partial, double[] u, double[] offset) {}

    // ---------------------------------------------------------------------------------------------- pools and riffles

    private static final class Tmp {
        Kind kind;
        double s, size, length;
        int side;
        Tmp(Kind kind, double s, double size, double length, int side) {
            this.kind = kind; this.s = s; this.size = size; this.length = length; this.side = side;
        }
    }

    /**
     * Pool and riffle sites of a segment. Bend pools sit at the curvature maxima of the given centreline with depth from
     * {@code W |kappa|}; forced pools sit just downstream of the largest boulders; in the straight runs between them pools
     * come from a renewal process (lognormal spacing, mean 6 W, CV .4); one riffle lies between each pair of successive pools
     * at a drawn fraction of the gap, with its own shoal depth.
     *
     * @param s     arc positions (increasing)
     * @param kappa signed curvature at each position (positive turns left), 1/blocks
     * @param width channel width at each position
     * @return sites sorted by arc position
     */
    public static List<Site> pools(long seed, long key, double[] s, double[] kappa, double[] width, Boulders boulders) {
        int n = s.length;
        check(n >= 2 && kappa.length == n && width.length == n, "pool arrays");
        long sd = seed ^ RiverMath.mix(key + 0x7001L);
        double s0 = s[0], s1 = s[n - 1];
        List<Tmp> anchors = new ArrayList<>();

        // bend pools: curvature maxima of W |kappa|
        List<Integer> cand = new ArrayList<>();
        double[] k = new double[n];
        for (int i = 0; i < n; i++) k[i] = Math.abs(kappa[i]) * width[i];
        for (int i = 1; i < n - 1; i++) if (k[i] >= BEND_MIN && k[i] >= k[i - 1] && k[i] > k[i + 1]) cand.add(i);
        cand.sort(Comparator.comparingDouble((Integer i) -> -k[i]).thenComparingInt(i -> i));
        for (int i : cand) {
            boolean free = true;
            for (Tmp a : anchors) if (Math.abs(a.s - s[i]) < BEND_SEPARATION_W * width[i]) { free = false; break; }
            if (!free) continue;
            double z = normal(sd, i, 0, SALT_POOL);
            double size = (1 + BEND_GAIN * Math.min(k[i], .6)) * logNormal(1, .15, z);
            double len = width[i] * logNormal(2.4, .3, normal(sd, i, 1, SALT_POOL));
            anchors.add(new Tmp(Kind.BEND_POOL, s[i], size, len, kappa[i] > 0 ? -1 : 1));
        }

        // forced pools at the largest boulders
        int[] order = sortedByS(boulders.s);
        for (int j : order) {
            if (boulders.d[j] < FORCED_MIN_D) continue;
            double w = interp(s, width, boulders.s[j]);
            double at = boulders.s[j] + .5 * boulders.d[j] + .5;
            if (at < s0 || at > s1) continue;
            boolean free = true;
            for (Tmp a : anchors) if (Math.abs(a.s - at) < 1.5 * w) { free = false; break; }
            if (!free) continue;
            double size = Math.min(2.6, 1 + .35 * boulders.d[j] * logNormal(1, .2, normal(sd, j, 2, SALT_FORCED)));
            double len = w * logNormal(1.6, .3, normal(sd, j, 3, SALT_FORCED));
            anchors.add(new Tmp(Kind.FORCED_POOL, at, size, len, boulders.u[j] >= 0 ? 1 : -1));
        }
        anchors.sort(Comparator.comparingDouble(a -> a.s));

        // renewal pools in the runs between anchors (and before the first, after the last)
        List<Tmp> all = new ArrayList<>(anchors);
        int region = 0;
        for (int r = 0; r <= anchors.size(); r++, region++) {
            double a = r == 0 ? s0 : anchors.get(r - 1).s;
            double b = r == anchors.size() ? s1 : anchors.get(r).s;
            double p = a;
            for (int m = 0; m < 4096; m++) {
                double w = interp(s, width, p);
                double mean = POOL_SPACING_W * w;
                double gap = Math.max(2 * w, logNormal(mean, POOL_SPACING_CV, normal(sd, region * 8191L + m, 4, SALT_RUN)));
                if (r == 0 && m == 0) gap *= RiverMath.unit(sd, region, m, SALT_RUN + 8); // renewal in the stationary state: residual life
                p += gap;
                double wb = interp(s, width, p);
                if (p > b - 2 * wb) break;
                double size = logNormal(1.4, .35, normal(sd, region * 8191L + m, 5, SALT_RUN));
                double len = wb * logNormal(2.0, .3, normal(sd, region * 8191L + m, 6, SALT_RUN));
                all.add(new Tmp(Kind.RUN_POOL, p, Math.max(1.05, size), len, 0));
            }
        }
        all.sort(Comparator.comparingDouble(a -> a.s));
        // run pools alternate sides (alternate bars are the physics), with a drawn lapse
        int prev = RiverMath.unit(sd, 1, 1, SALT_RUN + 9) < .5 ? 1 : -1;
        int idx = 0;
        for (Tmp t : all) {
            if (t.side == 0) {
                t.side = RiverMath.unit(sd, idx, 2, SALT_RUN + 10) < .8 ? -prev : prev;
            }
            prev = t.side;
            idx++;
        }
        List<Site> out = new ArrayList<>(all.size() * 2);
        for (Tmp t : all) out.add(new Site(t.kind, t.s, t.size, t.length, t.side));
        // one riffle between each pair of pools at a drawn fraction of the gap
        for (int i = 0; i + 1 < all.size(); i++) {
            Tmp a = all.get(i), b = all.get(i + 1);
            double f = .3 + .4 * RiverMath.unit(sd, i, 3, SALT_RIFFLE);
            double at = a.s + f * (b.s - a.s);
            double w = interp(s, width, at);
            double size = clamp(logNormal(RIFFLE_FACTOR + .05, .15, normal(sd, i, 7, SALT_RIFFLE)), .45, .9);
            out.add(new Site(Kind.RIFFLE, at, size, Math.max(w, .4 * (b.s - a.s)), 0));
        }
        out.sort(Comparator.comparingDouble(Site::s));
        return out;
    }

    /**
     * Depth factor over the mean depth at arc position {@code s}, from the sites: the shoal level (from the riffles, linear
     * between them) raised to each pool's size by an asymmetric scour kernel (short on the upstream lip, longer on the
     * downstream tail). This replaces the {@code .62 + sin^2} factor of RiverNetwork.poolRiffle, which ran from .62 to 1.62 at
     * a fixed spacing.
     */
    public static double depthFactor(List<Site> sites, double s) {
        double[] rs = new double[sites.size()], rv = new double[sites.size()];
        int n = 0;
        for (Site t : sites) if (t.kind() == Kind.RIFFLE) { rs[n] = t.s(); rv[n++] = t.size(); }
        double base = n == 0 ? RIFFLE_FACTOR : interp(Arrays.copyOf(rs, n), Arrays.copyOf(rv, n), s);
        double f = base;
        for (Site t : sites) {
            if (t.kind() == Kind.RIFFLE) continue;
            double x = (s - t.s()) / Math.max(1e-6, t.length());
            double kern = x < 0 ? RiverMath.smooth(1 + x / .5) : 1 - RiverMath.smooth(x / 1.0);
            f = Math.max(f, base + (t.size() - base) * kern);
        }
        return f;
    }

    // ---------------------------------------------------------------------------------------------- steps

    /**
     * Step crests of a steep reach. The cursor walks downstream; at each step it draws a height {@code H} (lognormal, median
     * 1.4, clamped to [1, 2]) and {@code c} in [1, 2], so the spacing is {@code L = H / (c S)}. The crest is the largest
     * boulder in the window {@code [p + .6 L, p + 1.4 L]} (the keystone); the boulders in a band around it make the crest
     * line, which therefore curves. With no boulder in the window the crest rests on a sill at a drawn place in the window.
     *
     * @param grade bed grade at each position (blocks per block, positive down)
     */
    public static List<Step> steps(long seed, long key, double[] s, double[] grade, double[] width, Boulders b) {
        int n = s.length;
        check(n >= 2 && grade.length == n && width.length == n, "step arrays");
        long sd = seed ^ RiverMath.mix(key + 0x7002L);
        double s1 = s[n - 1];
        int[] order = sortedByS(b.s);
        List<Step> out = new ArrayList<>();
        double p = s[0], prevCrest = Double.NaN;
        for (int m = 0; m < 4096 && p < s1; m++) {
            double w = interp(s, width, p), g = interp(s, grade, p);
            if (g < STEP_MIN_GRADE) { p += 2 * w; continue; }
            double h = clamp(STEP_H_MEDIAN * StrictMath.exp(STEP_H_SIGMA * normal(sd, m, 0, SALT_STEP)), 1, 2);
            double c = STEP_C_MIN + (STEP_C_MAX - STEP_C_MIN) * RiverMath.unit(sd, m, 1, SALT_STEP);
            double l = Math.max(1.5, h / (c * g));
            double lo = p + .6 * l, hi = p + 1.4 * l;
            int key0 = -1;
            for (int j : order) {
                if (b.s[j] < lo) continue;
                if (b.s[j] > hi) break;
                if (key0 < 0 || b.d[j] > b.d[key0]) key0 = j;
            }
            double crest = key0 >= 0 ? b.s[key0] : lo + (hi - lo) * (.25 + .5 * RiverMath.unit(sd, m, 2, SALT_STEP));
            if (crest > s1) break;
            double half = w / 2;
            // boulders in a band around the crest make the line; the banks close it with a hashed wander
            double band = 1.5 + .5 * (key0 >= 0 ? b.d[key0] : 1);
            List<double[]> pts = new ArrayList<>();
            for (int j : order) {
                if (Math.abs(b.s[j] - crest) > band) continue;
                if (Math.abs(b.u[j]) > half + 1) continue;
                pts.add(new double[] {b.u[j], b.s[j] - crest});
            }
            pts.add(new double[] {0, 0});
            pts.sort(Comparator.comparingDouble(q -> q[0]));
            // a duplicate lateral position keeps the first point
            List<double[]> uniq = new ArrayList<>();
            for (double[] q : pts) if (uniq.isEmpty() || q[0] - uniq.get(uniq.size() - 1)[0] > 1e-9) uniq.add(q);
            double[] first = uniq.get(0), last = uniq.get(uniq.size() - 1);
            double wl = (RiverMath.unit(sd, m, 3, SALT_STEP) - .5) * .8 * w * .35, wr = (RiverMath.unit(sd, m, 4, SALT_STEP) - .5) * .8 * w * .35;
            List<double[]> line = new ArrayList<>();
            if (first[0] > -half) line.add(new double[] {-half, first[1] + wl});
            line.addAll(uniq);
            if (last[0] < half) line.add(new double[] {half, last[1] + wr});
            double spacing = Double.isNaN(prevCrest) ? crest - p : crest - prevCrest;
            double ratio = h / (Math.max(1e-6, spacing) * g);
            out.add(new Step(crest, h, key0, line.toArray(new double[0][]), ratio, lo, hi));
            prevCrest = crest;
            p = crest;
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------- tufa dams

    /**
     * Tufa dams along a bed profile. Sites are renewal draws (lognormal, mean {@code clamp(4 W, 6, 20)}, CV .45) that snap to
     * the nearest local maximum of the real bed grade (degassing) or to a given obstacle when one lies within a third of the
     * gap; on a constant grade there is nothing to snap to and the renewal alone gives the irregular spacing. A dam's crest is
     * 1 to 2 blocks high and its pool level is never above the lowest bank along the pond less
     * {@link #DAM_BANK_FREEBOARD}; a dam that cannot be built that way is not placed. The crest plan is a front of lip
     * growth, advancing faster where the flow is fast and smoothed along the crest, so it bows downstream in lobes.
     *
     * @param bedZ      bed elevation along the thalweg
     * @param bankZ     lowest bank elevation across the channel at each position
     * @param obstacles arc positions of obstacles that nucleate a dam (may be empty)
     */
    public static List<Dam> tufaDams(long seed, long key, double[] s, double[] bedZ, double[] bankZ, double[] width, double[] obstacles) {
        int n = s.length;
        check(n >= 3 && bedZ.length == n && bankZ.length == n && width.length == n, "dam arrays");
        long sd = seed ^ RiverMath.mix(key + 0x7003L);
        double s0 = s[0], s1 = s[n - 1];
        // real bed grade, central differences smoothed over three points; maxima are the degassing sites
        double[] g = new double[n];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 1), c = Math.min(n - 1, i + 1);
            g[i] = (bedZ[a] - bedZ[c]) / Math.max(1e-9, s[c] - s[a]);
        }
        double[] gs = new double[n];
        double mean = 0;
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 1), c = Math.min(n - 1, i + 1);
            gs[i] = (g[a] + g[i] + g[c]) / 3;
            mean += gs[i] / n;
        }
        List<Double> maxima = new ArrayList<>();
        for (int i = 1; i < n - 1; i++) if (gs[i] > gs[i - 1] && gs[i] >= gs[i + 1] && gs[i] > Math.max(0, mean)) maxima.add(s[i]);
        List<Dam> out = new ArrayList<>();
        double p = s0, last = -1e18;
        for (int m = 0; m < 4096; m++) {
            double w = interp(s, width, p);
            double spacing = clamp(DAM_SPACING_W * w, DAM_SPACING_MIN, DAM_SPACING_MAX);
            double gap = Math.max(.3 * spacing, logNormal(spacing, DAM_SPACING_CV, normal(sd, m, 0, SALT_DAM)));
            if (m == 0) gap *= RiverMath.unit(sd, m, 9, SALT_DAM); // residual life of the first interval
            double target = p + gap, site = target, bestD = .3 * gap;
            for (double o : obstacles) if (Math.abs(o - target) < bestD) { bestD = Math.abs(o - target) - 1e-9; site = o; }
            if (site == target) for (double q : maxima) if (Math.abs(q - target) < bestD) { bestD = Math.abs(q - target); site = q; }
            if (site >= s1) break;
            p = site;
            if (site < s0 || site - last < .5 * spacing) continue;
            double want = clamp(DAM_H_MEDIAN * StrictMath.exp(DAM_H_SIGMA * normal(sd, m, 1, SALT_DAM)), 1, 2);
            double bed = interp(s, bedZ, site);
            double gr = Math.max(.01, interp(s, g, site));
            double span = Math.min(6 * spacing, want / gr);
            double lowest = interp(s, bankZ, site);
            for (int i = 0; i < n; i++) if (s[i] >= site - span && s[i] <= site) lowest = Math.min(lowest, bankZ[i]);
            double height = Math.min(want, lowest - DAM_BANK_FREEBOARD - bed);
            if (height < 1) continue;
            double[][] plan = crestPlan(sd, m, w);
            out.add(new Dam(site, height, bed + height, plan[0], plan[1]));
            last = site;
        }
        return out;
    }

    private static double[][] crestPlan(long sd, int m, double w) {
        int nu = 17;
        double half = w / 2;
        double u0 = (RiverMath.unit(sd, m, 2, SALT_DAM) - .5) * w * .6;
        double[] x = new double[nu], v = new double[nu], us = new double[nu];
        for (int i = 0; i < nu; i++) {
            us[i] = -half + w * i / (nu - 1);
            double near = 1 - Math.abs(us[i] - u0) / Math.max(1e-6, half + Math.abs(u0));
            v[i] = clamp(.35 + .65 * RiverMath.smooth(near) + .7 * noise2(sd, m, us[i] / 2.5, 0, SALT_DAM + 3), .1, 1.6);
        }
        int iters = 24;
        double dt = 1.0 / iters, diff = 2;
        for (int t = 0; t < iters; t++) {
            double[] nx = new double[nu];
            for (int i = 1; i < nu - 1; i++) nx[i] = x[i] + dt * (v[i] + diff * (x[i - 1] - 2 * x[i] + x[i + 1]));
            x = nx; // both ends stay pinned to the banks
        }
        double max = 0;
        for (double q : x) max = Math.max(max, q);
        double amp = clamp(.35 * w, 1, 4);
        if (max > 0) for (int i = 0; i < nu; i++) x[i] *= amp / max;
        return new double[][] {us, x};
    }

    // ---------------------------------------------------------------------------------------------- falls

    /**
     * Fall sites on a profile: where the profile drops at least {@code minDrop} within {@code window} blocks (a knickpoint),
     * the drop being the local maximum of the windowed drop, and a lithology contact where {@code hardness} (optional, null for
     * none) falls by .2 or more at the site (a hard cap over a soft bed).
     */
    public static List<FallSite> fallSites(double[] s, double[] z, double[] hardness, double minDrop, double window) {
        int n = s.length;
        check(n >= 2 && z.length == n && (hardness == null || hardness.length == n), "fall arrays");
        double[] drop = new double[n];
        int[] to = new int[n];
        int j = 0;
        for (int i = 0; i < n; i++) {
            j = Math.max(j, i);
            while (j < n - 1 && s[j] < s[i] + window) j++;
            to[i] = j;
            drop[i] = z[i] - z[j];
        }
        List<Integer> maxima = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (drop[i] < minDrop) continue;
            if (i > 0 && drop[i] < drop[i - 1]) continue;
            if (i < n - 1 && drop[i] <= drop[i + 1]) continue;
            maxima.add(i);
        }
        List<FallSite> out = new ArrayList<>();
        double lastS = -1e18;
        for (int i : maxima) {
            if (s[i] - lastS < window) continue;
            boolean contact = hardness != null && hardness[i] - hardness[to[i]] >= .2;
            out.add(new FallSite(s[i], drop[i], contact));
            lastS = s[i];
        }
        return out;
    }

    /**
     * Splits a fall of {@code drop} blocks over {@code run} blocks of channel starting at {@code s0} into tiers by a
     * stick-breaking partition. Every tier drops at least {@code minTier}; the heights sum to {@code drop}; no two tiers are
     * equal (a pair is moved one block apart, or the split loses a tier when it cannot be); the tiers' positions are a
     * stick-breaking partition of the run, so neither heights nor gaps come in equal thirds or halves.
     */
    public static List<Tier> splitFall(long seed, long key, double s0, double run, int drop, int minTier) {
        check(minTier >= 1 && drop >= minTier, "fall drop");
        long sd = seed ^ RiverMath.mix(key + 0x7004L);
        int maxN = Math.min(FALL_MAX_TIERS, drop / minTier);
        int n = 1;
        if (maxN >= 2 && RiverMath.unit(sd, 0, 0, SALT_FALL) >= FALL_SINGLE) {
            n = 2 + (int) Math.min(maxN - 2, Math.floor(RiverMath.unit(sd, 0, 1, SALT_FALL) * (maxN - 1)));
        }
        int[] h = partition(sd, drop, n, minTier);
        while (hasEqual(h) && n > 1) {
            // try to move one block between an equal pair, otherwise lose the smallest tier into its neighbour
            if (!separate(sd, h, minTier)) {
                n--;
                h = mergeSmallest(h);
            }
        }
        // a hashed permutation sets the order from the top
        for (int i = h.length - 1; i > 0; i--) {
            int j = (int) Math.floor(RiverMath.unit(sd, i, 2, SALT_FALL) * (i + 1));
            int t = h[i]; h[i] = h[j]; h[j] = t;
        }
        double[] gap = stickBreak(sd, 3, h.length, run);
        List<Tier> out = new ArrayList<>(h.length);
        double at = s0;
        for (int i = 0; i < h.length; i++) {
            out.add(new Tier(at, h[i]));
            at += gap[i];
        }
        return out;
    }

    /**
     * The plan of the lip of tier {@code tier} of a fall {@code width} blocks wide: a hashed knickpoint wander (long
     * lateral waves plus a short ragged one, amplitude growing with the width) and a notch where the flow concentrates, a
     * hashed place in the middle 60 percent of the channel, where the lip sags back upstream (a horseshoe, as real lips
     * retreat fastest where the water is deepest). Never a ruled line: the wander is zero-mean noise, not a bow.
     */
    public static Crest fallCrest(long seed, long key, int tier, double width) {
        long sd = seed ^ RiverMath.mix(key + 0x7008L) ^ RiverMath.mix(tier + 0x77L);
        int nu = Math.max(6, (int) Math.round(width / 1.0) + 1);
        double half = width / 2;
        double uc = (RiverMath.unit(sd, 1, 0, SALT_FALL + 20) - .5) * .6 * width;
        double sag = (.35 + .55 * RiverMath.unit(sd, 2, 0, SALT_FALL + 20)) * Math.min(3, .2 * width + .8);
        double sig = Math.max(1.2, width * (.12 + .1 * RiverMath.unit(sd, 3, 0, SALT_FALL + 20)));
        double amp = Math.min(1.6, .12 * width + .5);
        double[] us = new double[nu], off = new double[nu];
        for (int i = 0; i < nu; i++) {
            us[i] = -half + width * i / (nu - 1);
            double q = (us[i] - uc) / sig;
            off[i] = amp * noise2(sd, 4, us[i] / Math.max(3, .45 * width), 0, SALT_FALL + 21)
                    + .45 * amp * noise2(sd, 5, us[i] / 1.6, 0, SALT_FALL + 22)
                    - sag * Math.exp(-q * q);
        }
        return new Crest(us, off);
    }

    private static int[] partition(long sd, int drop, int n, int minTier) {
        double[] w = stickBreak(sd, 1, n, 1);
        int extra = drop - n * minTier;
        int[] h = new int[n];
        double[] rem = new double[n];
        int used = 0;
        for (int i = 0; i < n; i++) {
            double e = extra * w[i];
            int f = (int) Math.floor(e);
            h[i] = minTier + f;
            rem[i] = e - f;
            used += f;
        }
        for (int left = extra - used; left > 0; left--) {
            int best = 0;
            for (int i = 1; i < n; i++) if (rem[i] > rem[best]) best = i;
            h[best]++;
            rem[best] = -1;
        }
        return h;
    }

    private static double[] stickBreak(long sd, int tag, int n, double total) {
        double[] w = new double[n];
        double rest = 1;
        for (int i = 0; i < n - 1; i++) {
            double v = 1 - StrictMath.pow(1 - RiverMath.unit(sd, tag * 977L + i, 5, SALT_FALL), 1 / FALL_ALPHA);
            w[i] = rest * v;
            rest -= w[i];
        }
        w[n - 1] = rest;
        for (int i = 0; i < n; i++) w[i] *= total;
        return w;
    }

    private static boolean hasEqual(int[] h) {
        for (int i = 0; i < h.length; i++) for (int j = i + 1; j < h.length; j++) if (h[i] == h[j]) return true;
        return false;
    }

    private static boolean separate(long sd, int[] h, int minTier) {
        for (int round = 0; round < 8; round++) {
            int a = -1, b = -1;
            outer:
            for (int i = 0; i < h.length; i++) for (int j = i + 1; j < h.length; j++) if (h[i] == h[j]) { a = i; b = j; break outer; }
            if (a < 0) return true;
            if (RiverMath.unit(sd, round, 6, SALT_FALL) < .5) { int t = a; a = b; b = t; }
            if (h[a] - 1 < minTier) { int t = a; a = b; b = t; }
            if (h[a] - 1 < minTier) return false;
            h[a]--;
            h[b]++;
        }
        return !hasEqual(h);
    }

    private static int[] mergeSmallest(int[] h) {
        int a = 0;
        for (int i = 1; i < h.length; i++) if (h[i] < h[a]) a = i;
        int nb = a == 0 ? 1 : a == h.length - 1 ? a - 1 : (h[a - 1] <= h[a + 1] ? a - 1 : a + 1);
        int[] out = new int[h.length - 1];
        int o = 0;
        for (int i = 0; i < h.length; i++) {
            if (i == a) continue;
            out[o++] = h[i] + (i == nb ? h[a] : 0);
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------- potholes

    /**
     * Potholes on a rock bed. A scour field (flow strength from the grade and the width, times a hashed rock-joint field)
     * is read at one hashed site per cell of {@code POTHOLE_CELL} blocks along the channel and across it; a site holds a
     * pothole where {@code POTHOLE_GAIN x flow x joint} passes the site's own hashed threshold. Each pothole is the summed
     * kernel along a short wandering drill path (see {@link Pothole#depthAt}) with a lognormal radius. Two potholes never
     * overlap.
     *
     * @param hardness 0 to 1: how rocky the bed is (1 is bedrock); soft beds scour no potholes
     * @return potholes sorted by arc position
     */
    public static List<Pothole> potholes(long seed, long key, double[] s, double[] grade, double[] width, double hardness) {
        int n = s.length;
        check(n >= 2 && grade.length == n && width.length == n, "pothole arrays");
        long sd = seed ^ RiverMath.mix(key + 0x7005L);
        double s0 = s[0], s1 = s[n - 1];
        List<Pothole> out = new ArrayList<>();
        if (hardness <= 0) return out;
        int cells = (int) Math.floor((s1 - s0) / POTHOLE_CELL);
        for (int ci = 0; ci < cells; ci++) {
            double w = interp(s, width, s0 + (ci + .5) * POTHOLE_CELL);
            int rows = Math.max(1, (int) Math.floor((w - 2) / POTHOLE_CELL));
            for (int r = 0; r < rows; r++) {
                long id = ci * 64L + r;
                double ps = s0 + (ci + RiverMath.unit(sd, id, 0, SALT_HOLE)) * POTHOLE_CELL;
                double pw = interp(s, width, ps);
                double lane = (r + RiverMath.unit(sd, id, 1, SALT_HOLE)) / rows;
                double pu = (lane - .5) * Math.max(0, pw - 2);
                double g = interp(s, grade, ps);
                double flow = StrictMath.sqrt(RiverMath.smooth((g - .01) / .07)) * clamp(.35 + 4 / Math.max(1, pw), 0, 1);
                double joint = clamp(.5 + .6 * noise2(sd, 11, ps / 5.0, pu / 5.0, SALT_HOLE + 4), 0, 1);
                double strength = POTHOLE_GAIN * hardness * flow * joint;
                if (strength <= RiverMath.unit(sd, id, 2, SALT_HOLE)) continue;
                double radius = clamp(logNormal(POTHOLE_RADIUS_MEDIAN, POTHOLE_RADIUS_CV, normal(sd, id, 3, SALT_HOLE)), 1, 2.2);
                int depth = 1 + (int) Math.floor(Math.min(.999, strength * 1.2 * (.4 + RiverMath.unit(sd, id, 5, SALT_HOLE))) * 3);
                depth = Math.max(1, Math.min(3, depth));
                int k = 3 + (int) Math.floor(3 * RiverMath.unit(sd, id, 6, SALT_HOLE));
                double[][] path = new double[k][2];
                double heading = 2 * StrictMath.PI * RiverMath.unit(sd, id, 7, SALT_HOLE), px = 0, py = 0;
                for (int i = 1; i < k; i++) {
                    heading += (RiverMath.unit(sd, id, 8 + i, SALT_HOLE) - .5) * 2.2;
                    px += .4 * radius * StrictMath.cos(heading);
                    py += .4 * radius * StrictMath.sin(heading);
                    path[i][0] = px;
                    path[i][1] = py;
                }
                Pothole ph = new Pothole(ps, pu, radius, depth, path);
                boolean clear = true;
                for (Pothole o : out) {
                    double dx = o.s() - ph.s(), dy = o.u() - ph.u(), rr = o.radius() + ph.radius() + 1.5;
                    if (dx * dx + dy * dy < rr * rr) { clear = false; break; }
                }
                if (clear) out.add(ph);
            }
        }
        out.sort(Comparator.comparingDouble(Pothole::s));
        return out;
    }

    // ---------------------------------------------------------------------------------------------- ripples

    /**
     * Ripple crests on a sand bed from {@code s0} to {@code s1}: spacing lognormal (mean 4, CV .4), each crest a line
     * displaced across the channel by a shared coherent noise (so neighbours follow each other without crossing) and its
     * own small wander; in a fraction of the gaps a partial crest, a bifurcation end, covers 30 to 70 percent of the width.
     * Relief is lognormal per crest.
     */
    public static List<Ripple> ripples(long seed, long key, double s0, double s1, double width) {
        long sd = seed ^ RiverMath.mix(key + 0x7006L);
        int nu = Math.max(5, (int) Math.round(width / 1.5) + 1);
        double half = width / 2;
        List<Ripple> out = new ArrayList<>();
        double p = s0 + RiverMath.unit(sd, 0, 9, SALT_RIPPLE) * RIPPLE_SPACING;
        double amp = .3 * RIPPLE_SPACING;
        for (int m = 0; m < 8192 && p < s1; m++) {
            double[] us = new double[nu], off = new double[nu];
            for (int i = 0; i < nu; i++) {
                us[i] = -half + width * i / (nu - 1);
                off[i] = amp * noise2(sd, 21, p / (3 * RIPPLE_SPACING), us[i] / Math.max(2, .7 * width), SALT_RIPPLE + 4)
                        + .14 * RIPPLE_SPACING * noise2(sd, 22 + m, us[i] / 2.5, 0, SALT_RIPPLE + 5);
            }
            double h = clamp(logNormal(.7, .35, normal(sd, m, 0, SALT_RIPPLE)), .25, 1.3);
            out.add(new Ripple(p, h, false, us, off));
            double gap = Math.max(1.8, logNormal(RIPPLE_SPACING, RIPPLE_SPACING_CV, normal(sd, m, 1, SALT_RIPPLE)));
            if (RiverMath.unit(sd, m, 2, SALT_RIPPLE) < .3 && p + gap < s1) {
                double at = p + (.35 + .3 * RiverMath.unit(sd, m, 3, SALT_RIPPLE)) * gap;
                double frac = .3 + .4 * RiverMath.unit(sd, m, 4, SALT_RIPPLE);
                double from = -half + (width * (1 - frac)) * RiverMath.unit(sd, m, 5, SALT_RIPPLE);
                int a = 0, b = nu - 1;
                for (int i = 0; i < nu; i++) { if (us[i] >= from) { a = i; break; } }
                for (int i = nu - 1; i >= 0; i--) { if (us[i] <= from + frac * width) { b = i; break; } }
                if (b - a >= 2) {
                    double[] pu = Arrays.copyOfRange(us, a, b + 1), po = new double[b - a + 1];
                    for (int i = a; i <= b; i++) {
                        po[i - a] = amp * noise2(sd, 21, at / (3 * RIPPLE_SPACING), us[i] / Math.max(2, .7 * width), SALT_RIPPLE + 4)
                                + .14 * RIPPLE_SPACING * noise2(sd, 23 + m, us[i] / 2.5, 0, SALT_RIPPLE + 5);
                    }
                    out.add(new Ripple(at, clamp(h * .8, .25, 1.3), true, pu, po));
                }
            }
            p += gap;
        }
        return out;
    }

    /**
     * RT-8b: the ripple lines of a decor reach, IRREGULAR. {@link #ripples} gives every crest one shared offset field, so each line copies its
     * neighbour and the painted troughs read as evenly spaced parallel dash rows. Here every line has its own wander (independent phase,
     * amplitude, wavelength across the bed and tilt), the spacing is lognormal about {@link #IRREG_SPACING} blocks (4-block bedforms in
     * 1.6 to 4 blocks of water are dunes, so the mean is wider than {@link #RIPPLE_SPACING}), a line exists only where its own position lies
     * in a ripple patch (a 2-D noise, so there are bare flats between rippled patches) and is cut short at random (it ends inside the bed),
     * and some lines fork: a branch leaves the line at a point and diverges from it. Lines may cross, which is how real ripple fields
     * merge and split. Each line is a {@link Ripple}: {@code s + offset(u)} over its own {@code u} range.
     */
    public static List<Ripple> irregularRipples(long seed, long key, double s0, double s1, double width) {
        long sd = seed ^ RiverMath.mix(key + 0x7016L);
        int nu = Math.max(5, (int) Math.round(width) + 1);
        double half = width / 2, du = width / (nu - 1), sp = IRREG_SPACING;
        double[] us = new double[nu];
        for (int i = 0; i < nu; i++) us[i] = -half + du * i;
        List<Ripple> out = new ArrayList<>();
        double p = s0 - 8 + RiverMath.unit(sd, 0, 9, SALT_RIPPLE) * sp;
        for (int m = 0; m < 8192 && p < s1 + 8; m++) {
            int prior = out.size();
            double amp = sp * clamp(logNormal(1.8, .4, normal(sd, m, 10, SALT_RIPPLE)), .6, 3.0);
            double lam = sp * (1.0 + 1.4 * RiverMath.unit(sd, m, 11, SALT_RIPPLE));
            double phase = 64 * RiverMath.unit(sd, m, 12, SALT_RIPPLE);
            double tilt = (.2 + .6 * RiverMath.unit(sd, m, 13, SALT_RIPPLE)) * (RiverMath.unit(sd, m, 24, SALT_RIPPLE) < .5 ? -1 : 1);
            double h = clamp(logNormal(.8, .3, normal(sd, m, 0, SALT_RIPPLE)), .3, 1.3);
            double[] off = new double[nu];
            boolean[] on = new boolean[nu];
            for (int i = 0; i < nu; i++) {
                off[i] = amp * noise2(sd, 100 + m, us[i] / lam + phase, .5, SALT_RIPPLE + 4) + tilt * us[i];
                on[i] = noise2(sd, 31, (p + off[i]) / PATCH_S, us[i] / PATCH_U, SALT_RIPPLE + 6) > PATCH_THRESHOLD;
            }
            blockNearLines(out, prior, p, us, off, on);
            for (int a = 0; a < nu; ) {
                if (!on[a]) { a++; continue; }
                int b = a;
                while (b + 1 < nu && on[b + 1]) b++;
                int len = b - a + 1;
                int from = a, to = b;
                if (RiverMath.unit(sd, m * 64L + a, 14, SALT_RIPPLE) < .4) from += (int) Math.floor(len * .3 * RiverMath.unit(sd, m * 64L + a, 15, SALT_RIPPLE));
                if (RiverMath.unit(sd, m * 64L + a, 16, SALT_RIPPLE) < .4) to -= (int) Math.floor(len * .3 * RiverMath.unit(sd, m * 64L + a, 17, SALT_RIPPLE));
                if (to - from + 1 >= 4) {
                    out.add(new Ripple(p, h, false, Arrays.copyOfRange(us, from, to + 1), Arrays.copyOfRange(off, from, to + 1)));
                    if (to - from + 1 >= 8 && RiverMath.unit(sd, m * 64L + a, 18, SALT_RIPPLE) < .2) {
                        int k = from + 2 + (int) Math.floor((to - from - 3) * RiverMath.unit(sd, m * 64L + a, 19, SALT_RIPPLE));
                        int dir = RiverMath.unit(sd, m * 64L + a, 20, SALT_RIPPLE) < .5 ? -1 : 1;
                        int blen = 6 + (int) Math.floor(7 * RiverMath.unit(sd, m * 64L + a, 21, SALT_RIPPLE));
                        double diverge = (.35 + .4 * RiverMath.unit(sd, m * 64L + a, 22, SALT_RIPPLE)) * (RiverMath.unit(sd, m * 64L + a, 23, SALT_RIPPLE) < .5 ? -1 : 1);
                        int lo = dir > 0 ? k : Math.max(0, k - blen), hi = dir > 0 ? Math.min(nu - 1, k + blen) : k;
                        if (hi - lo >= 3) {
                            double[] bo = new double[hi - lo + 1];
                            for (int i = lo; i <= hi; i++) {
                                bo[i - lo] = off[k] + diverge * Math.abs(i - k) * du + .5 * noise2(sd, 200 + m, us[i] / 3.0, .5, SALT_RIPPLE + 7);
                            }
                            boolean[] bon = new boolean[bo.length];
                            Arrays.fill(bon, true);
                            blockNearLines(out, prior, p, Arrays.copyOfRange(us, lo, hi + 1), bo, bon);
                            int bs = 0;
                            while (bs < bon.length && bon[bs]) bs++; // the branch stops where it would touch another line
                            if (bs >= 4) out.add(new Ripple(p, clamp(h * .85, .25, 1.3), true, Arrays.copyOfRange(us, lo, lo + bs), Arrays.copyOf(bo, bs)));
                        }
                    }
                }
                a = b + 1;
            }
            p += Math.max(2.2, logNormal(sp, IRREG_SPACING_CV, normal(sd, m, 1, SALT_RIPPLE)));
        }
        return out;
    }

    /**
     * Clears {@code on[i]} where the line {@code p + off[i]} at {@code us[i]} would come within {@link #RIPPLE_GAP} blocks (measured square to the line) of
     * a line of {@code out[0..prior)}: ripple crests do not cross, a crest that meets another ends there (a T-junction), so independent wander makes
     * a fish-scale field of ends and forks and never a net.
     */
    private static void blockNearLines(List<Ripple> out, int prior, double p, double[] us, double[] off, boolean[] on) {
        for (int q = prior - 1; q >= 0; q--) {
            Ripple r = out.get(q);
            if (Math.abs(r.s() - p) > 40) { if (r.s() < p - 40) break; continue; }
            double[] ru = r.u(), ro = r.offset();
            for (int i = 0; i < us.length; i++) {
                if (!on[i] || us[i] < ru[0] - 1e-9 || us[i] > ru[ru.length - 1] + 1e-9) continue;
                double slope = (off[Math.min(us.length - 1, i + 1)] - off[Math.max(0, i - 1)]) / Math.max(1e-9, us[Math.min(us.length - 1, i + 1)] - us[Math.max(0, i - 1)]);
                double d = Math.abs(p + off[i] - (r.s() + interp(ru, ro, us[i]))) / StrictMath.sqrt(1 + slope * slope);
                if (d < RIPPLE_GAP) on[i] = false;
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- helpers

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalArgumentException("bad input: " + what);
    }

    private static double clamp(double x, double lo, double hi) {
        return RiverMath.clamp(x, lo, hi);
    }

    /** Standard normal from two hashes (Box-Muller); pure in its key. */
    static double normal(long seed, long a, long b, int salt) {
        double u1 = Math.max(1e-12, RiverMath.unit(seed, a, b, salt)), u2 = RiverMath.unit(seed, a, b, salt + 1);
        return StrictMath.sqrt(-2 * StrictMath.log(u1)) * StrictMath.cos(2 * StrictMath.PI * u2);
    }

    /** A lognormal with the given mean and coefficient of variation, from a standard normal {@code z}. */
    static double logNormal(double mean, double cv, double z) {
        double sigma2 = StrictMath.log(1 + cv * cv), mu = StrictMath.log(mean) - sigma2 / 2;
        return StrictMath.exp(mu + StrictMath.sqrt(sigma2) * z);
    }

    /** Smooth 2-D value noise in [-1, 1] on an integer lattice of hashes. */
    static double noise2(long seed, long key, double x, double y, int salt) {
        double fx = StrictMath.floor(x), fy = StrictMath.floor(y);
        long ix = (long) fx, iy = (long) fy;
        double tx = RiverMath.smooth(x - fx), ty = RiverMath.smooth(y - fy);
        long sd = seed ^ RiverMath.mix(key + 0x51ED27L);
        double a = 2 * RiverMath.unit(sd, ix, iy, salt) - 1, b = 2 * RiverMath.unit(sd, ix + 1, iy, salt) - 1;
        double c = 2 * RiverMath.unit(sd, ix, iy + 1, salt) - 1, d = 2 * RiverMath.unit(sd, ix + 1, iy + 1, salt) - 1;
        return RiverMath.lerp(RiverMath.lerp(a, b, tx), RiverMath.lerp(c, d, tx), ty);
    }

    /** Piecewise-linear interpolation of {@code ys} over increasing {@code xs}, held constant beyond the ends. */
    static double interp(double[] xs, double[] ys, double x) {
        int n = xs.length;
        if (n == 0) return 0;
        if (x <= xs[0]) return ys[0];
        if (x >= xs[n - 1]) return ys[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (xs[mid] <= x) lo = mid; else hi = mid;
        }
        double t = (x - xs[lo]) / (xs[hi] - xs[lo]);
        return ys[lo] + (ys[hi] - ys[lo]) * t;
    }

    private static double[] column(double[][] a, int c) {
        double[] out = new double[a.length];
        for (int i = 0; i < a.length; i++) out[i] = a[i][c];
        return out;
    }

    private static int[] sortedByS(double[] s) {
        Integer[] idx = new Integer[s.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingDouble((Integer i) -> s[i]).thenComparingInt(i -> i));
        int[] out = new int[idx.length];
        for (int i = 0; i < out.length; i++) out[i] = idx[i];
        return out;
    }
}
