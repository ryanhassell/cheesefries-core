package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.BedRhythmLaw;
import org.realisticworldgen.planet.riverform.BedRhythmLaw.Kind;
import org.realisticworldgen.planet.riverform.BedRhythmLaw.Site;
import org.realisticworldgen.planet.riverform.BedRhythmLaw.Step;
import org.realisticworldgen.planet.riverform.RiverMath;

import java.util.Arrays;
import java.util.List;

/**
 * RIVER-TYPES-V2 RT-R10: the bed rhythm of one river STEM (the chain of reaches that follows the major inflow, the same stems as
 * {@code RiverPlanform}), read at the arc station {@code s} (blocks from the stem's head). It holds the sites of
 * {@link BedRhythmLaw#pools} (bend pools at curvature maxima, forced pools, renewal pools in the straight runs, one riffle between
 * each pair) and the step crests of {@link BedRhythmLaw#steps}, drawn ONCE for the whole stem from stored fields only, so two
 * chunks, two builds and a fresh and a reloaded planet read the same sites, and the rhythm runs across every reach join of the
 * stem instead of restarting (and tapering to nothing) at each of them, which is what the periodic {@code sin^2} cycle of the legacy
 * {@code RiverNetwork.poolRiffle} did.
 *
 * <p>Immutable once built; every query is a binary search and a few multiplications, so the sampler may ask per column.
 */
final class StemRhythm {
    /** The legacy depth factor ran from {@code .62} (riffle) to {@code 1.62} (pool); the law's pools can be 3 times the mean depth,
     *  so a pool's excess over the riffle level is linear to a knee and then saturated towards the same ceiling (slope never above 1): depth amplitudes stay in the legacy range. */
    static final double MAX_SLOPE = .6;
    static final double FLOOR = .55, RIFFLE = .62, KNEE = .6, HEADROOM = .4;
    /** The legacy half width of the thalweg wander, in half-widths of the channel. */
    static final double THALWEG = .24;

    final long key;
    /** Pool sites (all kinds but RIFFLE), ascending by arc. */
    final double[] poolS, poolLen, poolSize;
    final int[] poolSide;
    final Kind[] poolKind;
    final double maxLen;
    /** Riffle sites, ascending by arc. */
    final double[] riffS, riffV;
    /** Step crests, ascending, and their heights (blocks). */
    final double[] crestS, crestH;
    /** RT-5. The step crests as the law drew them (position, height, crest line), ascending; the STEP_LINE boulders and bed follow their lines. */
    final Step[] steps;
    /** The stem stations the step gate is read from. */
    private final double[] gateS, gate;
    final double length;

    StemRhythm(long key, List<Site> sites, List<Step> steps, double[] gateS, double[] gate, double length) {
        this.key = key;
        int np = 0, nr = 0;
        for (Site t : sites) if (t.kind() == Kind.RIFFLE) nr++; else np++;
        poolS = new double[np]; poolLen = new double[np]; poolSize = new double[np]; poolSide = new int[np]; poolKind = new Kind[np];
        riffS = new double[nr]; riffV = new double[nr];
        int ip = 0, ir = 0;
        double ml = 1;
        for (Site t : sites) {
            if (t.kind() == Kind.RIFFLE) { riffS[ir] = t.s(); riffV[ir++] = t.size(); continue; }
            // A short, deep draw of the law (a 2.5 pool over 4 blocks) would be a cliff in a voxel bed: the pool's length is floored so
            // the upstream lip's slope (1.5 x excess / (length / 2)) never exceeds MAX_SLOPE factor units per block.
            double len = Math.max(t.length(), 3 * Math.max(0, t.size() - RIFFLE) / MAX_SLOPE);
            poolS[ip] = t.s(); poolLen[ip] = len; poolSize[ip] = t.size(); poolSide[ip] = t.side(); poolKind[ip++] = t.kind();
            ml = Math.max(ml, len);
        }
        maxLen = ml;
        this.steps = steps.toArray(new Step[0]);
        crestS = new double[steps.size()]; crestH = new double[steps.size()];
        for (int i = 0; i < crestS.length; i++) { crestS[i] = steps.get(i).s(); crestH[i] = steps.get(i).height(); }
        this.gateS = gateS; this.gate = gate; this.length = length;
    }

    /** The law's own depth factor at {@code s} ({@link BedRhythmLaw#depthFactor}), evaluated with binary searches: the shoal level
     *  from the riffles (linear between them) raised to each nearby pool's size by the asymmetric scour kernel. */
    double lawFactor(double s) {
        double base = riffS.length == 0 ? BedRhythmLaw.RIFFLE_FACTOR : interp(riffS, riffV, s);
        double f = base;
        int i = lowerBound(poolS, s - maxLen);
        for (; i < poolS.length && poolS[i] <= s + .5 * maxLen; i++) {
            double x = (s - poolS[i]) / Math.max(1e-6, poolLen[i]);
            double kern = x < 0 ? RiverMath.smooth(1 + x / .5) : 1 - RiverMath.smooth(x / 1.0);
            f = Math.max(f, base + (poolSize[i] - base) * kern);
        }
        return f;
    }

    /** The pool-riffle depth factor, in the legacy range (about {@code .55} to below {@code 1.62}). */
    double poolRiffle(double s) {
        double f = lawFactor(s);
        double x = f - RIFFLE;
        double out = x <= 0 ? f : x <= KNEE ? RIFFLE + x : RIFFLE + KNEE + HEADROOM * (1 - StrictMath.exp(-(x - KNEE) / HEADROOM));
        return Math.max(FLOOR, out);
    }

    /** Where the deepest line lies across the channel, in {@code [-1, 1]} (positive towards the left bank): the side of the nearest
     *  pools, crossing at the riffle between two pools on opposite banks (the pools alternate, an alternate-bar river), and holding
     *  its bank when two successive pools lie on the same one. */
    double side(double s) {
        int n = poolS.length;
        if (n == 0) return 0;
        int b = lowerBound(poolS, s); // first pool at or after s
        int a = b - 1;
        if (a < 0) return poolSide[b] * RiverMath.smooth(Math.max(0, Math.min(1, 1 - (poolS[b] - s) / (2 * Math.max(1e-6, poolLen[b])))));
        if (b >= n) return poolSide[a] * (1 - RiverMath.smooth(Math.max(0, Math.min(1, (s - poolS[a]) / (2 * Math.max(1e-6, poolLen[a]))))));
        double u = RiverMath.smooth(Math.max(0, Math.min(1, (s - poolS[a]) / Math.max(1e-6, poolS[b] - poolS[a]))));
        return poolSide[a] * (1 - u) + poolSide[b] * u;
    }

    /** The boulder step factor (1 on a gentle reach): the legacy shape, a crest at {@code .55} and a plunge pool of up to {@code 1.5}
     *  just below it shoaling back to the next crest, but on the law's crests (each its own height and gap), blended in by the grade gate. */
    double stepFactor(double s) {
        int n = crestS.length;
        if (n == 0) return 1;
        double g = interp(gateS, gate, s);
        if (g <= 0) return 1;
        int k = upperBound(crestS, s) - 1; // last crest at or before s
        double c, gap, h;
        if (k < 0) {
            gap = n > 1 ? crestS[1] - crestS[0] : 20;
            c = crestS[0] - gap;
            h = crestH[0];
        } else {
            c = crestS[k];
            h = crestH[k];
            gap = k + 1 < n ? crestS[k + 1] - c : (k > 0 ? c - crestS[k - 1] : 20);
        }
        gap = Math.max(1.5, gap);
        double f = (s - c) / gap;
        if (f > 1) return 1;
        double drop = Math.max(.12, 1.2 / gap);
        double pool = f < drop ? RiverMath.smooth(Math.max(0, f) / drop) : 1 - RiverMath.smooth((f - drop) / (1 - drop));
        double peak = Math.min(1.62, .55 + .95 * (.8 + .4 * Math.max(0, Math.min(1, h - 1))));
        return RiverMath.lerp(1, .55 + (peak - .55) * pool, g);
    }

    private static double interp(double[] xs, double[] ys, double x) {
        int n = xs.length;
        if (n == 0) return 0;
        if (x <= xs[0]) return ys[0];
        if (x >= xs[n - 1]) return ys[n - 1];
        int hi = lowerBound(xs, x);
        if (xs[hi] == x) return ys[hi];
        int lo = hi - 1;
        double u = (x - xs[lo]) / (xs[hi] - xs[lo]);
        return ys[lo] + (ys[hi] - ys[lo]) * u;
    }

    /** First index with {@code a[i] >= v}. */
    static int lowerBound(double[] a, double v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] < v) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    /** First index with {@code a[i] > v}. */
    static int upperBound(double[] a, double v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] <= v) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    int poolCount() { return poolS.length; }

    /** Arc positions and sizes of the pools, for the metrics of the tests and tools. */
    double[] poolPositions() { return poolS.clone(); }

    double[] poolSizes() { return poolSize.clone(); }

    double[] crestPositions() { return crestS.clone(); }

    double[] crestHeights() { return crestH.clone(); }

    @Override public String toString() {
        return "StemRhythm[" + key + ": " + poolS.length + " pools, " + riffS.length + " riffles, " + crestS.length + " crests, "
                + Arrays.toString(new double[] {length}) + " blocks]";
    }
}
