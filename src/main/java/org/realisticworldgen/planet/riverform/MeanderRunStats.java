package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The run's own realism statistics of a centreline (design RIVER-TYPES-V2 5 item 7: RG-1 to RG-5, RG-7, RG-8), computed by
 * {@link MeanderGrowthLaw} on its output. Pure, StrictMath.
 *
 * <p>This is a SMALL local implementation made so that RT-R2a does not depend on RT-R0's {@code RiverShapeMetrics} (which had not
 * merged when this card ran). The census (RT-R8) must use RT-R0's metrics, and the integrator should compare the two on the same
 * centrelines. Definitions used here: the line is resampled at the mean width W; headings come from central differences;
 * curvature is the heading change per W, smoothed twice by 1-2-1; a BEND is the stretch between two zero crossings of curvature
 * (lobes whose peak |kappa| W is under {@link #LOBE_MIN} are noise and merge into their neighbours); the first and last stretch
 * are partial and dropped.
 *
 * <p>Values that cannot be measured (fewer than six bends, a lag longer than the series) are NaN.
 *
 * @param bends           number of complete bends measured
 * @param halfWavelengthsW arc length of each complete bend, in W
 * @param apexRcW         apex radius of curvature of each complete bend, in W (RG-3's sample)
 * @param bendSinuosity   arc over chord of each complete bend (RG-5's sample)
 * @param rg1Cv           RG-1: CV of the half-wavelengths
 * @param rg1Within10     RG-1: share of successive pairs within 10 % of each other (relative to the larger)
 * @param rg2Acf          RG-2: absolute autocorrelation of the heading at a lag of two mean wavelengths
 * @param rg3RcP50        RG-3: median apex radius of curvature over W
 * @param rg3RcP90OverP10 RG-3: p90 over p10 of the apex radius over W
 * @param rg4Skewed       RG-4: share of bends whose apex lies more than 0.1 of the bend arc from the bend's midpoint
 * @param rg4Upstream     RG-4: share of the skewed bends whose apex is upstream of the midpoint
 * @param rg5ReachP       RG-5: reach sinuosity, arc over chord
 * @param rg5BendP90OverP10 RG-5: p90 over p10 of the per-bend sinuosity (arc over chord of each bend)
 * @param rg7WidthCv      RG-7: CV of the width sampled every W
 * @param rg8StraightShare RG-8: share of length in runs of 8 W or more with |kappa| under 1/(20 W)
 * @param rg8TurnP99Deg   RG-8: p99 of the turn between successive 1 W steps, degrees
 * @param rg8TurnMaxDeg   RG-8: the largest such turn, degrees
 */
public record MeanderRunStats(int bends, double[] halfWavelengthsW, double[] apexRcW, double[] bendSinuosity, double rg1Cv, double rg1Within10, double rg2Acf,
                              double rg3RcP50, double rg3RcP90OverP10, double rg4Skewed, double rg4Upstream, double rg5ReachP,
                              double rg5BendP90OverP10, double rg7WidthCv, double rg8StraightShare, double rg8TurnP99Deg,
                              double rg8TurnMaxDeg) {
    /** Lobes whose peak |kappa| W is below this are noise (hysteresis of the zero crossings). */
    public static final double LOBE_MIN = .04;

    public static MeanderRunStats empty() {
        double n = Double.NaN;
        return new MeanderRunStats(0, new double[0], new double[0], new double[0], n, n, n, n, n, n, n, n, n, n, n, n, n);
    }

    /** Statistics of a centreline given as nodes with their widths. */
    public static MeanderRunStats of(double[] x, double[] z, double[] w) {
        int n = x.length;
        if (n < 4) return empty();
        double[] arc = new double[n];
        for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        double total = arc[n - 1], meanW = 0;
        for (double v : w) meanW += v;
        meanW /= n;
        if (!(total > 4 * meanW) || !(meanW > 0)) return empty();
        // resample at W (arc-length uniform), widths interpolated
        int m = (int) (total / meanW) + 1;
        double[] px = new double[m], pz = new double[m], pw = new double[m];
        int j = 0;
        for (int k = 0; k < m; k++) {
            double a = Math.min(k * meanW, total);
            while (j < n - 2 && arc[j + 1] < a) j++;
            double span = arc[j + 1] - arc[j], t = span > 0 ? (a - arc[j]) / span : 0;
            px[k] = x[j] + (x[j + 1] - x[j]) * t;
            pz[k] = z[j] + (z[j + 1] - z[j]) * t;
            pw[k] = w[j] + (w[j + 1] - w[j]) * t;
        }
        // headings of the edges, unwrapped
        double[] edge = new double[m - 1];
        for (int k = 0; k < m - 1; k++) edge[k] = StrictMath.atan2(pz[k + 1] - pz[k], px[k + 1] - px[k]);
        for (int k = 1; k < m - 1; k++) {
            while (edge[k] - edge[k - 1] > Math.PI) edge[k] -= 2 * Math.PI;
            while (edge[k] - edge[k - 1] < -Math.PI) edge[k] += 2 * Math.PI;
        }
        // curvature at the interior points, per W: turn between the two edges
        double[] kappa = new double[m];
        for (int k = 1; k < m - 1; k++) kappa[k] = edge[k] - edge[k - 1];
        smooth121(kappa, 2);
        // RG-8
        double[] turns = new double[m - 2];
        for (int k = 1; k < m - 1; k++) turns[k - 1] = Math.abs(edge[k] - edge[k - 1]) * 180 / Math.PI;
        double[] sortedTurns = turns.clone();
        Arrays.sort(sortedTurns);
        double turnP99 = quantile(sortedTurns, .99), turnMax = sortedTurns[sortedTurns.length - 1];
        int run = 0, straight = 0;
        for (int k = 1; k < m - 1; k++) {
            if (Math.abs(kappa[k]) < 1 / 20.0) run++;
            else {
                if (run >= 8) straight += run;
                run = 0;
            }
        }
        if (run >= 8) straight += run;
        double straightShare = straight / (double) (m - 2);

        // bends: zero crossings with hysteresis
        List<Double> cross = new ArrayList<>();
        for (int k = 1; k < m - 2; k++) {
            if (kappa[k] == 0 || kappa[k] * kappa[k + 1] < 0) {
                double t = kappa[k] == kappa[k + 1] ? 0 : kappa[k] / (kappa[k] - kappa[k + 1]);
                cross.add(k + Math.max(0, Math.min(1, t)));
            }
        }
        boolean changed = true;
        while (changed && cross.size() >= 2) {
            changed = false;
            for (int c = 0; c + 1 < cross.size(); c++) {
                double peak = 0;
                int lo = (int) Math.ceil(cross.get(c)), hi = (int) Math.floor(cross.get(c + 1));
                for (int k = lo; k <= hi && k < m; k++) peak = Math.max(peak, Math.abs(kappa[k]));
                if (peak < LOBE_MIN) {
                    // a noise lobe: drop both of its crossings (and, at the line's end, only the inner one)
                    cross.remove(c + 1);
                    cross.remove(c);
                    changed = true;
                    break;
                }
            }
        }
        int bends = Math.max(0, cross.size() - 1);
        double[] half = new double[bends], rc = new double[bends], bendP = new double[bends];
        int skewed = 0, up = 0;
        for (int c = 0; c < bends; c++) {
            double a = cross.get(c), b = cross.get(c + 1);
            half[c] = b - a;
            int lo = (int) Math.ceil(a), hi = (int) Math.floor(b);
            double peak = 0, at = (a + b) / 2;
            for (int k = lo; k <= hi && k < m - 1; k++) {
                if (Math.abs(kappa[k]) > peak) {
                    peak = Math.abs(kappa[k]);
                    at = k;
                }
            }
            rc[c] = peak > 1e-9 ? 1 / peak : Double.POSITIVE_INFINITY;
            double mid = (a + b) / 2;
            if (Math.abs(at - mid) > .1 * (b - a)) {
                skewed++;
                if (at < mid) up++;
            }
            double ax = at2(px, a), az = at2(pz, a), bx = at2(px, b), bz = at2(pz, b);
            double chord = StrictMath.hypot(bx - ax, bz - az);
            bendP[c] = chord > 1e-9 ? (b - a) * meanW / chord : Double.NaN;
        }
        double cv = Double.NaN, within = Double.NaN, rcP50 = Double.NaN, rcSpread = Double.NaN, skew = Double.NaN, upShare = Double.NaN;
        double bendSpread = Double.NaN, acf = Double.NaN;
        if (bends >= 6) {
            cv = cv(half);
            int pairs = 0, close = 0;
            for (int c = 0; c + 1 < bends; c++) {
                pairs++;
                if (Math.abs(half[c] - half[c + 1]) <= .1 * Math.max(half[c], half[c + 1])) close++;
            }
            within = close / (double) pairs;
            double[] r = finite(rc);
            Arrays.sort(r);
            if (r.length >= 4) {
                rcP50 = quantile(r, .5);
                rcSpread = quantile(r, .1) > 0 ? quantile(r, .9) / quantile(r, .1) : Double.NaN;
            }
            skew = skewed / (double) bends;
            upShare = skewed > 0 ? up / (double) skewed : Double.NaN;
            double[] bp = finite(bendP);
            Arrays.sort(bp);
            if (bp.length >= 4) bendSpread = quantile(bp, .1) > 0 ? quantile(bp, .9) / quantile(bp, .1) : Double.NaN;
            double meanWave = 2 * mean(half);
            int lag = (int) Math.round(2 * meanWave);
            double[] series = Arrays.copyOf(edge, edge.length);
            if (lag > 0 && lag < series.length / 2) acf = Math.abs(autocorrelation(series, lag));
        }
        double chordAll = StrictMath.hypot(x[n - 1] - x[0], z[n - 1] - z[0]);
        double reachP = chordAll > 1e-9 ? total / chordAll : Double.NaN;
        double wcv = cv(pw);
        return new MeanderRunStats(bends, half, rc, bendP, cv, within, acf, rcP50, rcSpread, skew, upShare, reachP, bendSpread, wcv,
                straightShare, turnP99, turnMax);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    private static double at2(double[] v, double t) {
        int i = (int) Math.floor(t);
        if (i < 0) return v[0];
        if (i >= v.length - 1) return v[v.length - 1];
        return v[i] + (v[i + 1] - v[i]) * (t - i);
    }

    static void smooth121(double[] a, int passes) {
        double[] t = new double[a.length];
        for (int p = 0; p < passes; p++) {
            for (int i = 1; i < a.length - 1; i++) t[i] = .25 * a[i - 1] + .5 * a[i] + .25 * a[i + 1];
            for (int i = 1; i < a.length - 1; i++) a[i] = t[i];
        }
    }

    static double mean(double[] v) {
        double s = 0;
        for (double d : v) s += d;
        return v.length == 0 ? Double.NaN : s / v.length;
    }

    /** Sample CV (standard deviation over the mean). */
    static double cv(double[] v) {
        if (v.length < 2) return Double.NaN;
        double m = mean(v), s = 0;
        for (double d : v) s += (d - m) * (d - m);
        return m > 0 ? StrictMath.sqrt(s / (v.length - 1)) / m : Double.NaN;
    }

    static double[] finite(double[] v) {
        return Arrays.stream(v).filter(d -> !Double.isNaN(d) && !Double.isInfinite(d)).toArray();
    }

    /** Linear-interpolated quantile of an ascending array. */
    static double quantile(double[] sorted, double q) {
        if (sorted.length == 0) return Double.NaN;
        double pos = q * (sorted.length - 1);
        int lo = (int) Math.floor(pos), hi = Math.min(sorted.length - 1, lo + 1);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
    }

    /** Biased autocorrelation of the mean-removed series at a lag. */
    static double autocorrelation(double[] v, int lag) {
        double m = mean(v), den = 0, num = 0;
        for (double d : v) den += (d - m) * (d - m);
        for (int i = 0; i + lag < v.length; i++) num += (v[i] - m) * (v[i + lag] - m);
        return den > 0 ? num / den : Double.NaN;
    }
}
