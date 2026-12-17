package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * RT-R0: the realism measures of RIVER-TYPES-V2 5 item 7 (rows RG-1 to RG-15), pure functions with no caller in
 * generation. A centreline, a cell mask or a list of positions goes in; dimensionless statistics come out, and the
 * {@code rgNFirm} gates apply the FIRM floor of the table row to them. The FIRM floors are what a regular or stamped
 * shape cannot pass ("too circular and perfect"): a sine planform fails RG-1 and RG-2, a disc fails RG-11, a fixed
 * step series fails RG-12, a mirror fan fails RG-13, a 70 degree corner fails RG-8.
 *
 * <p>Conventions. A centreline is a polyline of (x, z) block coordinates oriented DOWNSTREAM with a width per vertex.
 * {@link Line} resamples it at uniform arc length (1 W by default, the sampling the census uses). Heading is
 * atan2(dz, dx); curvature is signed (turn per arc length), so a bend is the arc between two zero crossings of the
 * curvature (an inflection pair). Cell masks use integer cell centres as coordinates. Everything is StrictMath and
 * deterministic; no state.
 */
public final class RiverShapeMetrics {
    private RiverShapeMetrics() {}

    // ------------------------------------------------------------------ the table

    /**
     * One RG row of 5 item 7. {@code firm}: the row has a FIRM floor. {@code target}: it has a TARGET band from real
     * rivers. {@code provisional}: part of the TARGET band is PROVISIONAL (printed, never gates; see
     * {@link RiverShapeCalibration}), described in {@code provisionalNote}.
     */
    public record Row(String id, String metric, String appliesTo, String firmFloor, String targetBand,
                      boolean firm, boolean target, boolean provisional, String provisionalNote) {}

    private static Row row(String id, String metric, String applies, String firmFloor, String target,
                           boolean provisional, String note) {
        return new Row(id, metric, applies, firmFloor, target, true, true, provisional, note);
    }

    /** All fifteen rows, in table order. */
    public static final List<Row> ROWS = List.of(
            row("RG-1", "half-wavelength CV and share of successive pairs within 10 % (chains of 6+ bends)",
                    "T5 T7 T9 T10 T25", "CV p50 >= .20; pairs within 10 % <= 50 %",
                    "CV p50 .30-.70, pairs <= 35 % (Ferguson 1975; Howard and Hemberger 1991)", true,
                    "the CV band and the pair share"),
            row("RG-2", "heading ACF at a lag of 2 mean wavelengths (and an AR(2) fit)", "as RG-1",
                    "abs(ACF) <= .5", "damped over 1-3 wavelengths, bandwidth .3-.6 (Ferguson 1976)", false, ""),
            row("RG-3", "apex radius of curvature / W", "T9 T10", "p50 <= 5; p90/p10 >= 2",
                    "p50 2-3, lognormal 1.5-10 (Leopold and Wolman 1960; Hickin and Nanson 1975; Williams 1986)",
                    false, ""),
            row("RG-4", "bend skew share, upstream share of skewed, compound share", "T9 T10",
                    "skewed >= 40 %", "skewed >= 50 %, upstream 55-80 %, compound 10-40 % (Brice 1974; Carson and "
                    + "Lapointe 1983; Hooke and Harvey 1983)", true,
                    "upstream share (disputed: a 936-bend sample gives 50.8 %) and compound share"),
            row("RG-5", "reach sinuosity and per-bend sinuosity spread", "T9 T10 T8 threads",
                    "reach P >= 0.9 x station K_s; per-bend p90/p10 >= 1.5",
                    "T9 1.5-3, T10 1.2-2, braid threads 1.0-1.3 (Leopold and Wolman 1957; Schumm 1963)", false, ""),
            row("RG-6", "share of 20 W windows of an active belt with a cutoff", "T9 overlay K_s >= 2, M3 only",
                    ">= 40 %", ">= 60 % (Camporeale et al. 2005; Constantine and Dunne 2008)", false, ""),
            row("RG-7", "width CV along a single-thread reach, sampled every W", "single-thread types",
                    "p50 >= .08", "p50 .10-.30; wetted multi-thread .3-.6 (Eke, Parker and Shimizu 2014)", false, ""),
            row("RG-8", "turn over any 1 W step; share of length in straight runs of 8 W or more", "single-thread",
                    "turn p99 <= 45 degrees AND straight share <= 40 %", "straight share <= 25 % (ESTIMATE)",
                    false, ""),
            row("RG-9", "braiding index, bar L/B, bar area p90/p10, nearest-neighbour bar spacing CV", "T8",
                    "BI p50 >= 2; area p90/p10 >= 4; spacing CV >= .3",
                    "BI 2-5, L/B 2-5, heavy-tailed areas (Egozi and Ashmore 2008; Ashmore 1991; Rosatti 2002)",
                    false, ""),
            row("RG-10", "channels per section, dominant branch share, island L/W", "T11",
                    "2+ channels; island L/W p90/p10 >= 2",
                    "2-6 channels, dominant 50-70 %, L/W 3-20 (Makaske 2001; Nanson and Knighton 1996)", false, ""),
            row("RG-11", "shoreline development D_L by area doubling; ellipse residual", "lakes ponds pools kettles",
                    "ellipse residual <= 60 %; river-fed D_L p50 >= 1.25",
                    "lakes 1.5-3, beaver 3-10, kettles 1.1-1.6 (Wetzel 2001; Hutchinson 1957; Seekell et al. 2022)",
                    true, "the kettle D_L band"),
            row("RG-12", "spacing CV, equal successive spacings, size CV of repeated bed features",
                    "T1-T6 T15 T19", "spacing CV >= .2; equal successive spacings <= 40 %; size CV >= .2",
                    "pools .3-.5, steps .3-.7 (Keller and Melhorn 1978; Montgomery et al. 1995; Abrahams et al. "
                    + "1995); ripples .2-.3", true, "the ripple CV"),
            row("RG-13", "mirror IoU about the trunk axis; largest/smallest lobe", "T13 T20 T21",
                    "IoU <= .8; largest/smallest lobe >= 1.5", "lobate, avulsion-built (Jerolmack and Swenson 2007)",
                    false, ""),
            row("RG-14", "share of treads with an equal-height partner across the valley; riser sinuosity over 10 W",
                    "T12", "paired <= 60 %; riser sinuosity >= 1.1", "unpaired, fragmentary (Merritts et al. 1994)",
                    false, ""),
            row("RG-15", "gorge floor width CV along the gorge", "T1 T10 entrenched", ">= .15",
                    "width follows the rock", false, ""));

    /** The row of an id such as {@code "RG-4"}, or null. */
    public static Row row(String id) {
        for (Row r : ROWS) {
            if (r.id().equals(id)) return r;
        }
        return null;
    }

    // ------------------------------------------------------------------ small statistics

    /** Linear-interpolated percentile {@code q} in [0, 1] of the finite values; NaN when none. */
    public static double percentile(double[] v, double q) {
        int n = 0;
        double[] c = new double[v.length];
        for (double d : v) {
            if (!Double.isNaN(d)) c[n++] = d;
        }
        if (n == 0) return Double.NaN;
        Arrays.sort(c, 0, n);
        double p = q * (n - 1);
        int i = (int) StrictMath.floor(p);
        int j = Math.min(n - 1, i + 1);
        return c[i] + (c[j] - c[i]) * (p - i);
    }

    private static double mean(double[] v) {
        if (v.length == 0) return Double.NaN;
        double s = 0;
        for (double d : v) s += d;
        return s / v.length;
    }

    /** Population coefficient of variation, std / mean; NaN for fewer than 2 values or a zero mean. */
    public static double cv(double[] v) {
        if (v.length < 2) return Double.NaN;
        double m = mean(v);
        if (m == 0) return Double.NaN;
        double s = 0;
        for (double d : v) s += (d - m) * (d - m);
        return StrictMath.sqrt(s / v.length) / StrictMath.abs(m);
    }

    private static double wrap(double a) {
        while (a > StrictMath.PI) a -= 2 * StrictMath.PI;
        while (a < -StrictMath.PI) a += 2 * StrictMath.PI;
        return a;
    }

    // ------------------------------------------------------------------ the centreline

    /** A downstream centreline resampled at uniform arc length {@code step}; {@code w} is the width per vertex. */
    public record Line(double[] x, double[] z, double[] w, double step) {
        public int n() {
            return x.length;
        }

        public double meanWidth() {
            return mean(w);
        }
    }

    /**
     * Resamples a raw polyline (width per vertex, or null for width 1) at uniform arc length. {@code step <= 0} means
     * 1 W, the mean width. Samples run from s = 0 to the last whole step.
     */
    public static Line resample(double[] x, double[] z, double[] w, double step) {
        int n = x.length;
        double[] ww = w;
        if (ww == null) {
            ww = new double[n];
            Arrays.fill(ww, 1.0);
        }
        double st = step > 0 ? step : mean(ww);
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) {
            cum[i] = cum[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        }
        int m = n < 2 ? 1 : (int) StrictMath.floor(cum[n - 1] / st + 1e-9) + 1;
        double[] ox = new double[m];
        double[] oz = new double[m];
        double[] ow = new double[m];
        int seg = 0;
        for (int k = 0; k < m; k++) {
            double s = k * st;
            while (seg < n - 2 && cum[seg + 1] < s) seg++;
            double len = n < 2 ? 0 : cum[seg + 1] - cum[seg];
            double t = len <= 0 ? 0 : Math.min(1.0, Math.max(0.0, (s - cum[seg]) / len));
            int j = Math.min(n - 1, seg + 1);
            ox[k] = x[seg] + (x[j] - x[seg]) * t;
            oz[k] = z[seg] + (z[j] - z[seg]) * t;
            ow[k] = ww[seg] + (ww[j] - ww[seg]) * t;
        }
        return new Line(ox, oz, ow, st);
    }

    /** The line resampled at 1 W (its mean width). */
    public static Line at1W(double[] x, double[] z, double[] w) {
        return resample(x, z, w, 0);
    }

    /** Unwrapped heading of each segment, length n - 1. */
    public static double[] headings(Line l) {
        int n = l.n();
        if (n < 2) return new double[0];
        double[] h = new double[n - 1];
        double prev = 0;
        for (int i = 0; i < n - 1; i++) {
            double a = StrictMath.atan2(l.z()[i + 1] - l.z()[i], l.x()[i + 1] - l.x()[i]);
            if (i > 0) a = prev + wrap(a - prev);
            h[i] = a;
            prev = a;
        }
        return h;
    }

    /** Signed curvature at each vertex (turn per block), 3-point filtered; the end vertices are 0. */
    public static double[] curvature(Line l) {
        int n = l.n();
        double[] k = new double[n];
        if (n < 3) return k;
        double[] raw = new double[n];
        for (int i = 1; i < n - 1; i++) {
            double a0 = StrictMath.atan2(l.z()[i] - l.z()[i - 1], l.x()[i] - l.x()[i - 1]);
            double a1 = StrictMath.atan2(l.z()[i + 1] - l.z()[i], l.x()[i + 1] - l.x()[i]);
            raw[i] = wrap(a1 - a0) / l.step();
        }
        for (int i = 1; i < n - 1; i++) {
            double lo = i > 1 ? raw[i - 1] : raw[i];
            double hi = i < n - 2 ? raw[i + 1] : raw[i];
            k[i] = 0.25 * lo + 0.5 * raw[i] + 0.25 * hi;
        }
        return k;
    }

    /**
     * Arc positions of the curvature zero crossings (inflections), linearly interpolated. A crossing counts only when
     * the sign flips to a curvature beyond a dead band of 0.1 x the rms, so noise on a straight run is not a bend.
     */
    public static double[] inflections(Line l) {
        double[] k = curvature(l);
        int n = k.length;
        if (n < 4) return new double[0];
        double ss = 0;
        for (double d : k) ss += d * d;
        double db = 0.1 * StrictMath.sqrt(ss / n);
        if (db <= 0) return new double[0];
        List<Double> out = new ArrayList<>();
        int state = 0;
        int lastIdx = -1;
        for (int i = 1; i < n - 1; i++) {
            if (StrictMath.abs(k[i]) <= db) continue;
            int sg = k[i] > 0 ? 1 : -1;
            if (state != 0 && sg != state) {
                List<Double> cands = new ArrayList<>();
                for (int j = lastIdx; j < i; j++) {
                    if ((k[j] > 0) != (k[j + 1] > 0) || k[j] == 0) {
                        double t = k[j] == k[j + 1] ? 0 : k[j] / (k[j] - k[j + 1]);
                        cands.add((j + t) * l.step());
                    }
                }
                if (cands.isEmpty()) cands.add((lastIdx + i) * 0.5 * l.step());
                out.add(cands.get(cands.size() / 2));
            }
            state = sg;
            lastIdx = i;
        }
        double[] r = new double[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** Arc lengths between successive inflections (half-wavelengths of the complete bends). */
    public static double[] halfWavelengths(Line l) {
        double[] c = inflections(l);
        if (c.length < 2) return new double[0];
        double[] h = new double[c.length - 1];
        for (int i = 0; i < h.length; i++) h[i] = c[i + 1] - c[i];
        return h;
    }

    // ------------------------------------------------------------------ RG-1 and RG-2

    /** RG-1: half-wavelength statistics of one chain; {@code valid} needs 6 or more bends. */
    public record WaveStats(int n, double meanHalf, double cv, double pairShare10, boolean valid) {}

    public static final int CHAIN_MIN_BENDS = 6;

    public static WaveStats waveStats(double[] halfWaves) {
        int n = halfWaves.length;
        if (n < 2) return new WaveStats(n, n == 1 ? halfWaves[0] : Double.NaN, Double.NaN, Double.NaN, false);
        int close = 0;
        for (int i = 0; i + 1 < n; i++) {
            double a = halfWaves[i];
            double b = halfWaves[i + 1];
            if (StrictMath.abs(a - b) <= 0.1 * Math.max(a, b)) close++;
        }
        return new WaveStats(n, mean(halfWaves), cv(halfWaves), close / (double) (n - 1), n >= CHAIN_MIN_BENDS);
    }

    public static WaveStats waveStats(Line l) {
        return waveStats(halfWavelengths(l));
    }

    /**
     * RG-2: autocorrelation of the (mean-removed) heading series at {@code lagWavelengths} mean wavelengths (one
     * wavelength is two half-wavelengths), normalised by the number of pairs so that a pure sine gives about 1.
     * NaN when the line is too short for the lag.
     */
    public static double headingAcf(Line l, double lagWavelengths) {
        double[] hw = halfWavelengths(l);
        if (hw.length < 2) return Double.NaN;
        double[] h = headings(l);
        int lag = (int) StrictMath.round(lagWavelengths * 2 * mean(hw) / l.step());
        if (lag < 1 || lag > h.length - 8) return Double.NaN;
        return acf(h, lag);
    }

    private static double acf(double[] h, int lag) {
        int n = h.length;
        double m = mean(h);
        double var = 0;
        for (double d : h) var += (d - m) * (d - m);
        var /= n;
        if (var <= 0) return Double.NaN;
        double c = 0;
        for (int i = 0; i + lag < n; i++) c += (h[i] - m) * (h[i + lag] - m);
        return c / (n - lag) / var;
    }

    /** An AR(2) fit y_t = phi1 y_{t-1} + phi2 y_{t-2} + e by Yule-Walker; {@code sigma2} is the innovation variance. */
    public record Ar2(double phi1, double phi2, double sigma2) {}

    public static Ar2 fitAr2(double[] y) {
        int n = y.length;
        double m = mean(y);
        double c0 = 0;
        double c1 = 0;
        double c2 = 0;
        for (int i = 0; i < n; i++) {
            double a = y[i] - m;
            c0 += a * a;
            if (i + 1 < n) c1 += a * (y[i + 1] - m);
            if (i + 2 < n) c2 += a * (y[i + 2] - m);
        }
        c0 /= n;
        c1 /= n;
        c2 /= n;
        if (c0 <= 0) return new Ar2(Double.NaN, Double.NaN, Double.NaN);
        double r1 = c1 / c0;
        double r2 = c2 / c0;
        double den = 1 - r1 * r1;
        double p1 = r1 * (1 - r2) / den;
        double p2 = (r2 - r1 * r1) / den;
        return new Ar2(p1, p2, c0 * (1 - p1 * r1 - p2 * r2));
    }

    /** The AR(2) fit of the heading increments of a line (the series Ferguson 1976 fits). */
    public static Ar2 fitAr2OfHeading(Line l) {
        return fitAr2(headings(l));
    }

    // ------------------------------------------------------------------ bends: RG-3, RG-4, RG-5

    /** A bend between two inflections, with its apex (parabola refined) and curvature lobes. */
    private record Bend(double s0, double s1, double apexS, double apexK, int lobes) {}

    private static List<Bend> bends(Line l) {
        double[] c = inflections(l);
        double[] k = curvature(l);
        double st = l.step();
        List<Bend> out = new ArrayList<>();
        for (int b = 0; b + 1 < c.length; b++) {
            int i0 = (int) StrictMath.ceil(c[b] / st);
            int i1 = (int) StrictMath.floor(c[b + 1] / st);
            if (i1 - i0 < 2) continue;
            int ap = i0;
            for (int i = i0; i <= i1; i++) {
                if (StrictMath.abs(k[i]) > StrictMath.abs(k[ap])) ap = i;
            }
            double apexS = ap * st;
            double apexK = StrictMath.abs(k[ap]);
            if (ap > i0 && ap < i1) {
                double ym = StrictMath.abs(k[ap - 1]);
                double yp = StrictMath.abs(k[ap + 1]);
                double d = ym - 2 * apexK + yp;
                if (d < 0) {
                    double off = 0.5 * (ym - yp) / d;
                    apexS = (ap + Math.max(-0.5, Math.min(0.5, off))) * st;
                    apexK = apexK - 0.25 * (ym - yp) * off;
                }
            }
            out.add(new Bend(c[b], c[b + 1], apexS, apexK, lobes(k, i0, i1)));
        }
        return out;
    }

    /** Distinct curvature lobes in k[i0..i1]: peaks of at least half the maximum, parted by a dip below 0.75 of the lower. */
    private static int lobes(double[] k, int i0, int i1) {
        double max = 0;
        for (int i = i0; i <= i1; i++) max = Math.max(max, StrictMath.abs(k[i]));
        if (max <= 0) return 0;
        List<Integer> peaks = new ArrayList<>();
        for (int i = i0; i <= i1; i++) {
            double a = StrictMath.abs(k[i]);
            double lo = i > i0 ? StrictMath.abs(k[i - 1]) : -1;
            double hi = i < i1 ? StrictMath.abs(k[i + 1]) : -1;
            if (a >= 0.5 * max && a >= lo && a > hi) peaks.add(i);
        }
        int count = 0;
        int prev = -1;
        for (int p : peaks) {
            if (prev < 0) {
                count = 1;
            } else {
                double dip = Double.MAX_VALUE;
                for (int i = prev; i <= p; i++) dip = Math.min(dip, StrictMath.abs(k[i]));
                double lowPeak = Math.min(StrictMath.abs(k[prev]), StrictMath.abs(k[p]));
                if (dip <= 0.75 * lowPeak) count++;
            }
            prev = p;
        }
        return count;
    }

    /** RG-3: radius of curvature at the apex over the local width, p10, p50 and p90 over bends. */
    public record RcStats(int n, double p10, double p50, double p90) {
        public double ratio() {
            return p90 / p10;
        }
    }

    public static RcStats apexRcOverW(Line l) {
        List<Bend> bs = bends(l);
        double[] r = new double[bs.size()];
        for (int i = 0; i < r.length; i++) {
            Bend b = bs.get(i);
            int vi = (int) Math.min(l.n() - 1, StrictMath.round(b.apexS() / l.step()));
            r[i] = (1.0 / b.apexK()) / l.w()[vi];
        }
        return new RcStats(r.length, percentile(r, 0.1), percentile(r, 0.5), percentile(r, 0.9));
    }

    /** RG-4: share of bends whose apex is off the bend midpoint by more than .1 of the arc; upstream and compound shares. */
    public record SkewStats(int bends, double skewedShare, double upstreamShare, double compoundShare) {}

    public static SkewStats skew(Line l) {
        List<Bend> bs = bends(l);
        int skewed = 0;
        int up = 0;
        int compound = 0;
        for (Bend b : bs) {
            double mid = 0.5 * (b.s0() + b.s1());
            double sk = (b.apexS() - mid) / (b.s1() - b.s0());
            if (StrictMath.abs(sk) > 0.1) {
                skewed++;
                if (sk < 0) up++;
            }
            if (b.lobes() >= 2) compound++;
        }
        int n = bs.size();
        return new SkewStats(n, n == 0 ? Double.NaN : skewed / (double) n,
                skewed == 0 ? Double.NaN : up / (double) skewed, n == 0 ? Double.NaN : compound / (double) n);
    }

    /** RG-5: reach sinuosity (path / end-to-end chord) and the per-bend sinuosity median and p90/p10. */
    public record SinuosityStats(double reachP, double bendP50, double bendSpread) {}

    private static double[] pointAt(Line l, double s) {
        double f = s / l.step();
        int i = (int) Math.max(0, Math.min(l.n() - 2, StrictMath.floor(f)));
        double t = f - i;
        return new double[] {l.x()[i] + (l.x()[i + 1] - l.x()[i]) * t, l.z()[i] + (l.z()[i + 1] - l.z()[i]) * t};
    }

    public static SinuosityStats sinuosity(Line l) {
        int n = l.n();
        if (n < 2) return new SinuosityStats(Double.NaN, Double.NaN, Double.NaN);
        double chord = StrictMath.hypot(l.x()[n - 1] - l.x()[0], l.z()[n - 1] - l.z()[0]);
        double reach = chord <= 0 ? Double.NaN : (n - 1) * l.step() / chord;
        List<Bend> bs = bends(l);
        double[] p = new double[bs.size()];
        for (int i = 0; i < p.length; i++) {
            Bend b = bs.get(i);
            double[] a = pointAt(l, b.s0());
            double[] c = pointAt(l, b.s1());
            double ch = StrictMath.hypot(c[0] - a[0], c[1] - a[1]);
            p[i] = ch <= 0 ? Double.NaN : (b.s1() - b.s0()) / ch;
        }
        return new SinuosityStats(reach, percentile(p, 0.5), percentile(p, 0.9) / percentile(p, 0.1));
    }

    /** Median over every window of {@code window} blocks of path length / chord (RG-14 riser sinuosity over 10 W). */
    public static double windowSinuosity(Line l, double window) {
        int len = (int) StrictMath.round(window / l.step());
        int n = l.n();
        if (len < 1 || n <= len) return Double.NaN;
        double[] v = new double[n - len];
        for (int i = 0; i + len < n; i++) {
            double chord = StrictMath.hypot(l.x()[i + len] - l.x()[i], l.z()[i + len] - l.z()[i]);
            v[i] = chord <= 0 ? Double.NaN : len * l.step() / chord;
        }
        return percentile(v, 0.5);
    }

    // ------------------------------------------------------------------ RG-7, RG-8, RG-15, RG-6

    /** RG-7 and RG-15: width CV of widths sampled every W (a gorge floor passes its own widths). */
    public static double widthCv(double[] w) {
        return cv(w);
    }

    /** RG-8: p99 of the turn over any 1 W step in degrees, and the share of length in straight runs of 8 W or more. */
    public record TurnStats(double turnP99Deg, double straightShare) {}

    public static final int STRAIGHT_RUN_W = 8;

    /**
     * Turn: heading of the chord of the last 1 W against the chord of the next 1 W, at every W/4 along the line, so a
     * corner is seen at full size wherever it falls between samples. Straight run: consecutive 1 W samples whose
     * curvature is under 1/(20 W), 8 or more in a row, as a share of length.
     */
    public static TurnStats turnStats(double[] x, double[] z, double[] w) {
        double mw = w == null ? 1.0 : mean(w);
        Line fine = resample(x, z, w, mw / 4);
        int n = fine.n();
        double[] turns = new double[Math.max(0, n - 8)];
        for (int i = 4; i + 4 < n; i++) {
            double a0 = StrictMath.atan2(fine.z()[i] - fine.z()[i - 4], fine.x()[i] - fine.x()[i - 4]);
            double a1 = StrictMath.atan2(fine.z()[i + 4] - fine.z()[i], fine.x()[i + 4] - fine.x()[i]);
            turns[i - 4] = StrictMath.abs(StrictMath.toDegrees(wrap(a1 - a0)));
        }
        Line one = resample(x, z, w, mw);
        double[] k = curvature(one);
        int m = one.n();
        int run = 0;
        int straightPts = 0;
        for (int i = 1; i < m - 1; i++) {
            boolean straight = StrictMath.abs(k[i]) < 1.0 / (20.0 * one.w()[i]);
            if (straight) {
                run++;
            } else {
                if (run >= STRAIGHT_RUN_W) straightPts += run;
                run = 0;
            }
        }
        if (run >= STRAIGHT_RUN_W) straightPts += run;
        return new TurnStats(percentile(turns, 0.99), m < 3 ? Double.NaN : straightPts / (double) (m - 2));
    }

    /** RG-6: share of 20 W windows of a belt of {@code beltLength} blocks holding at least one cutoff position. */
    public static double cutoffWindowShare(double[] cutoffS, double beltLength, double w) {
        double win = 20 * w;
        int nw = (int) StrictMath.floor(beltLength / win);
        if (nw < 1) return Double.NaN;
        boolean[] hit = new boolean[nw];
        for (double s : cutoffS) {
            int i = (int) StrictMath.floor(s / win);
            if (i >= 0 && i < nw) hit[i] = true;
        }
        int c = 0;
        for (boolean b : hit) {
            if (b) c++;
        }
        return c / (double) nw;
    }

    // ------------------------------------------------------------------ RG-12 and RG-14: lists of features

    /** RG-12: spacing CV, share of successive spacing pairs equal within 1 block, size CV (NaN when no sizes). */
    public record SpacingStats(int n, double spacingCv, double equalPairShare, double sizeCv) {}

    public static SpacingStats spacing(double[] pos, double[] size) {
        double[] p = pos.clone();
        Arrays.sort(p);
        int n = p.length;
        double sizeCv = size == null ? Double.NaN : cv(size);
        if (n < 3) return new SpacingStats(n, Double.NaN, Double.NaN, sizeCv);
        double[] sp = new double[n - 1];
        for (int i = 0; i < sp.length; i++) sp[i] = p[i + 1] - p[i];
        int eq = 0;
        for (int i = 0; i + 1 < sp.length; i++) {
            if (StrictMath.abs(sp[i + 1] - sp[i]) <= 1.0) eq++;
        }
        return new SpacingStats(n, cv(sp), sp.length < 2 ? Double.NaN : eq / (double) (sp.length - 1), sizeCv);
    }

    /** One terrace tread: position along the valley, height, and side (-1 left, +1 right). */
    public record Tread(double along, double height, int side) {}

    /** RG-14: share of treads with an opposite-side tread within +-1 block of height and {@code window} along. */
    public static double terracePairedShare(List<Tread> treads, double window) {
        if (treads.isEmpty()) return Double.NaN;
        int paired = 0;
        for (Tread a : treads) {
            for (Tread b : treads) {
                if (a.side() != b.side() && StrictMath.abs(a.height() - b.height()) <= 1.0
                        && StrictMath.abs(a.along() - b.along()) <= window) {
                    paired++;
                    break;
                }
            }
        }
        return paired / (double) treads.size();
    }

    /** RG-9: nearest-neighbour spacing CV of point centroids (bars). */
    public static double nearestNeighbourCv(double[] xs, double[] zs) {
        int n = xs.length;
        if (n < 3) return Double.NaN;
        double[] d = new double[n];
        for (int i = 0; i < n; i++) {
            double best = Double.MAX_VALUE;
            for (int j = 0; j < n; j++) {
                if (j != i) best = Math.min(best, StrictMath.hypot(xs[i] - xs[j], zs[i] - zs[j]));
            }
            d[i] = best;
        }
        return cv(d);
    }

    // ------------------------------------------------------------------ cell masks: RG-9, RG-10, RG-11, RG-13

    /** A boolean cell mask; cell (x, y) has its centre at (x, y). */
    public record Mask(int w, int h, boolean[] c) {
        public boolean get(int x, int y) {
            return x >= 0 && y >= 0 && x < w && y < h && c[y * w + x];
        }

        public int area() {
            int a = 0;
            for (boolean b : c) {
                if (b) a++;
            }
            return a;
        }

        public static Mask of(int w, int h, java.util.function.BiPredicate<Integer, Integer> in) {
            boolean[] c = new boolean[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) c[y * w + x] = in.test(x, y);
            }
            return new Mask(w, h, c);
        }
    }

    /** Equal-moment ellipse of a set of cells: centre, SEMI-axes {@code a >= b} and the angle of the major axis. */
    public record Fit(double cx, double cy, double a, double b, double theta) {}

    private static Fit fit(Mask m, int[] cells) {
        int n = cells.length;
        double cx = 0;
        double cy = 0;
        for (int id : cells) {
            cx += id % m.w();
            cy += id / m.w();
        }
        cx /= n;
        cy /= n;
        double xx = 0;
        double xy = 0;
        double yy = 0;
        for (int id : cells) {
            double dx = id % m.w() - cx;
            double dy = id / m.w() - cy;
            xx += dx * dx;
            xy += dx * dy;
            yy += dy * dy;
        }
        xx = xx / n + 1.0 / 12;
        yy = yy / n + 1.0 / 12;
        xy /= n;
        double tr = 0.5 * (xx + yy);
        double rad = StrictMath.sqrt(0.25 * (xx - yy) * (xx - yy) + xy * xy);
        return new Fit(cx, cy, 2 * StrictMath.sqrt(tr + rad), 2 * StrictMath.sqrt(Math.max(1e-9, tr - rad)),
                0.5 * StrictMath.atan2(2 * xy, xx - yy));
    }

    private static int[] cellsOf(Mask m) {
        int[] t = new int[m.c().length];
        int k = 0;
        for (int i = 0; i < t.length; i++) {
            if (m.c()[i]) t[k++] = i;
        }
        return Arrays.copyOf(t, k);
    }

    /** The equal-moment ellipse of all filled cells. */
    public static Fit ellipseFit(Mask m) {
        return fit(m, cellsOf(m));
    }

    /** The shoreline as marching-squares segments of the lightly blurred mask: total length and segment midpoints. */
    public record Shore(double length, double[] mx, double[] my, double[] len) {}

    private static final int[][][] MS_CASES = {
            {}, {{3, 0}}, {{0, 1}}, {{3, 1}}, {{1, 2}}, {}, {{0, 2}}, {{3, 2}},
            {{3, 2}}, {{0, 2}}, {}, {{1, 2}}, {{3, 1}}, {{0, 1}}, {{3, 0}}, {}};

    public static Shore shore(Mask m) {
        int pad = 2;
        int fw = m.w() + 2 * pad;
        int fh = m.h() + 2 * pad;
        double[] f = new double[fw * fh];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) f[y * fw + x] = m.get(x - pad, y - pad) ? 1 : 0;
        }
        double[] g = new double[f.length];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                double l = x > 0 ? f[y * fw + x - 1] : 0;
                double r = x < fw - 1 ? f[y * fw + x + 1] : 0;
                g[y * fw + x] = 0.25 * l + 0.5 * f[y * fw + x] + 0.25 * r;
            }
        }
        double[] hh = new double[f.length];
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                double u = y > 0 ? g[(y - 1) * fw + x] : 0;
                double d = y < fh - 1 ? g[(y + 1) * fw + x] : 0;
                hh[y * fw + x] = 0.25 * u + 0.5 * g[y * fw + x] + 0.25 * d;
            }
        }
        List<double[]> segs = new ArrayList<>();
        double total = 0;
        for (int y = 0; y < fh - 1; y++) {
            for (int x = 0; x < fw - 1; x++) {
                double a = hh[y * fw + x];
                double b = hh[y * fw + x + 1];
                double c = hh[(y + 1) * fw + x + 1];
                double d = hh[(y + 1) * fw + x];
                int idx = (a >= 0.5 ? 1 : 0) | (b >= 0.5 ? 2 : 0) | (c >= 0.5 ? 4 : 0) | (d >= 0.5 ? 8 : 0);
                if (idx == 0 || idx == 15) continue;
                int[][] cs = MS_CASES[idx];
                if (idx == 5 || idx == 10) {
                    boolean centreIn = 0.25 * (a + b + c + d) >= 0.5;
                    cs = (idx == 5) == centreIn ? new int[][] {{0, 1}, {3, 2}} : new int[][] {{3, 0}, {1, 2}};
                }
                for (int[] e : cs) {
                    double[] p = edgePoint(e[0], x, y, a, b, c, d);
                    double[] q = edgePoint(e[1], x, y, a, b, c, d);
                    double len = StrictMath.hypot(p[0] - q[0], p[1] - q[1]);
                    total += len;
                    segs.add(new double[] {0.5 * (p[0] + q[0]) - pad, 0.5 * (p[1] + q[1]) - pad, len});
                }
            }
        }
        double[] mx = new double[segs.size()];
        double[] my = new double[segs.size()];
        double[] ln = new double[segs.size()];
        for (int i = 0; i < mx.length; i++) {
            mx[i] = segs.get(i)[0];
            my[i] = segs.get(i)[1];
            ln[i] = segs.get(i)[2];
        }
        return new Shore(total, mx, my, ln);
    }

    private static double[] edgePoint(int e, int x, int y, double a, double b, double c, double d) {
        switch (e) {
            case 0: return new double[] {x + (0.5 - a) / (b - a), y};
            case 1: return new double[] {x + 1, y + (0.5 - b) / (c - b)};
            case 2: return new double[] {x + (0.5 - d) / (c - d), y + 1};
            default: return new double[] {x, y + (0.5 - a) / (d - a)};
        }
    }

    /** RG-11: shoreline development D_L = P / (2 sqrt(pi A)), P the sub-cell shoreline length, A the cell count. */
    public static double shorelineDevelopment(Mask m) {
        int a = m.area();
        if (a == 0) return Double.NaN;
        return shore(m).length() / (2 * StrictMath.sqrt(StrictMath.PI * a));
    }

    /**
     * RG-11: share of the shoreline (by length) within 1 block of the equal-moment ellipse, by the first-order
     * (Sampson) distance. A disc scores about 1; a ragged lake much less.
     */
    public static double ellipseShare(Mask m) {
        if (m.area() < 4) return Double.NaN;
        Fit f = ellipseFit(m);
        Shore s = shore(m);
        double ca = StrictMath.cos(f.theta());
        double sa = StrictMath.sin(f.theta());
        double ha = f.a();
        double hb = f.b();
        double near = 0;
        for (int i = 0; i < s.len().length; i++) {
            double dx = s.mx()[i] - f.cx();
            double dy = s.my()[i] - f.cy();
            double u = dx * ca + dy * sa;
            double v = -dx * sa + dy * ca;
            double fv = (u / ha) * (u / ha) + (v / hb) * (v / hb) - 1;
            double gx = 2 * u / (ha * ha);
            double gy = 2 * v / (hb * hb);
            double dist = StrictMath.abs(fv) / Math.max(1e-9, StrictMath.hypot(gx, gy));
            if (dist <= 1.0) near += s.len()[i];
        }
        return near / s.length();
    }

    /** RG-13: IoU of a mask with its mirror image about the axis through (px, py) at angle {@code phi}. */
    public static double mirrorIou(Mask m, double px, double py, double phi) {
        double ux = StrictMath.cos(phi);
        double uy = StrictMath.sin(phi);
        boolean[] r = new boolean[m.c().length];
        for (int id : cellsOf(m)) {
            double dx = id % m.w() - px;
            double dy = id / m.w() - py;
            double pr = dx * ux + dy * uy;
            int rx = (int) StrictMath.round(px + 2 * pr * ux - dx);
            int ry = (int) StrictMath.round(py + 2 * pr * uy - dy);
            if (rx >= 0 && ry >= 0 && rx < m.w() && ry < m.h()) r[ry * m.w() + rx] = true;
        }
        int inter = 0;
        int union = 0;
        for (int i = 0; i < r.length; i++) {
            if (m.c()[i] && r[i]) inter++;
            if (m.c()[i] || r[i]) union++;
        }
        return union == 0 ? Double.NaN : inter / (double) union;
    }

    /** A 4-connected component: area, centroid, and the full axes of its equal-moment ellipse (length, breadth). */
    public record Component(int area, double cx, double cy, double length, double breadth) {}

    /** RG-9 to RG-13: 4-connected components of the filled cells, in row-major discovery order. */
    public static List<Component> components(Mask m) {
        int w = m.w();
        int[] label = new int[m.c().length];
        List<Component> out = new ArrayList<>();
        int[] stack = new int[m.c().length];
        int next = 0;
        for (int start = 0; start < label.length; start++) {
            if (!m.c()[start] || label[start] != 0) continue;
            next++;
            int sp = 0;
            int cnt = 0;
            stack[sp++] = start;
            label[start] = next;
            int[] cells = new int[label.length];
            while (sp > 0) {
                int id = stack[--sp];
                cells[cnt++] = id;
                int x = id % w;
                int y = id / w;
                int[] nb = {x > 0 ? id - 1 : -1, x < w - 1 ? id + 1 : -1, y > 0 ? id - w : -1,
                        y < m.h() - 1 ? id + w : -1};
                for (int q : nb) {
                    if (q >= 0 && m.c()[q] && label[q] == 0) {
                        label[q] = next;
                        stack[sp++] = q;
                    }
                }
            }
            Fit f = fit(m, Arrays.copyOf(cells, cnt));
            out.add(new Component(cnt, f.cx(), f.cy(), 2 * f.a(), 2 * f.b()));
        }
        return out;
    }

    public static double[] areas(List<Component> cs) {
        double[] a = new double[cs.size()];
        for (int i = 0; i < a.length; i++) a[i] = cs.get(i).area();
        return a;
    }

    /** Largest / smallest area (RG-13 lobes); NaN for fewer than 2. */
    public static double lobeRatio(List<Component> cs) {
        if (cs.size() < 2) return Double.NaN;
        double lo = Double.MAX_VALUE;
        double hi = 0;
        for (Component c : cs) {
            lo = Math.min(lo, c.area());
            hi = Math.max(hi, c.area());
        }
        return hi / lo;
    }

    /** RG-9 / RG-10: p90/p10 of the component areas (bar areas, island areas). */
    public static double areaSpread(List<Component> cs) {
        double[] a = areas(cs);
        return percentile(a, 0.9) / percentile(a, 0.1);
    }

    /** RG-10: p90/p10 of component length / breadth (island L/W). */
    public static double elongationSpread(List<Component> cs) {
        double[] r = new double[cs.size()];
        for (int i = 0; i < r.length; i++) r[i] = cs.get(i).length() / cs.get(i).breadth();
        return percentile(r, 0.9) / percentile(r, 0.1);
    }

    /** RG-9 / RG-10: runs of water per section (a column when {@code sectionsAlongX}, else a row). */
    public record Sections(double channelsP50, double dominantShareP50) {}

    public static Sections sections(Mask water, boolean columns) {
        int ns = columns ? water.w() : water.h();
        int len = columns ? water.h() : water.w();
        List<Double> counts = new ArrayList<>();
        List<Double> dom = new ArrayList<>();
        for (int s = 0; s < ns; s++) {
            int runs = 0;
            int total = 0;
            int widest = 0;
            int cur = 0;
            for (int t = 0; t <= len; t++) {
                boolean on = t < len && (columns ? water.get(s, t) : water.get(t, s));
                if (on) {
                    cur++;
                    total++;
                } else if (cur > 0) {
                    runs++;
                    widest = Math.max(widest, cur);
                    cur = 0;
                }
            }
            if (runs > 0) counts.add((double) runs);
            if (runs >= 2) dom.add(widest / (double) total);
        }
        return new Sections(percentile(toArray(counts), 0.5), percentile(toArray(dom), 0.5));
    }

    private static double[] toArray(List<Double> l) {
        double[] a = new double[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    /** D_L p50 per area doubling bin starting at {@code minArea}: element [bin] = {binLowArea, p50, count}. */
    public static List<double[]> binByDoubling(double[] areas, double[] values, double minArea) {
        List<List<Double>> bins = new ArrayList<>();
        for (int i = 0; i < areas.length; i++) {
            if (areas[i] < minArea) continue;
            int b = (int) StrictMath.floor(StrictMath.log(areas[i] / minArea) / StrictMath.log(2));
            while (bins.size() <= b) bins.add(new ArrayList<>());
            bins.get(b).add(values[i]);
        }
        List<double[]> out = new ArrayList<>();
        for (int b = 0; b < bins.size(); b++) {
            if (bins.get(b).isEmpty()) continue;
            out.add(new double[] {minArea * StrictMath.pow(2, b), percentile(toArray(bins.get(b)), 0.5),
                    bins.get(b).size()});
        }
        return out;
    }

    // ------------------------------------------------------------------ FIRM gates (5 item 7)

    public static boolean rg1Firm(WaveStats s) {
        return s.valid() && s.cv() >= 0.20 && s.pairShare10() <= 0.50;
    }

    public static boolean rg2Firm(double acf) {
        return !Double.isNaN(acf) && StrictMath.abs(acf) <= 0.5;
    }

    public static boolean rg3Firm(RcStats r) {
        return r.n() >= 3 && r.p50() <= 5 && r.ratio() >= 2;
    }

    public static boolean rg4Firm(SkewStats s) {
        return s.bends() > 0 && s.skewedShare() >= 0.40;
    }

    public static boolean rg5Firm(SinuosityStats s, double stationKs) {
        return s.reachP() >= 0.9 * stationKs && s.bendSpread() >= 1.5;
    }

    public static boolean rg6Firm(double windowShare) {
        return windowShare >= 0.40;
    }

    public static boolean rg7Firm(double widthCv) {
        return widthCv >= 0.08;
    }

    public static boolean rg8Firm(TurnStats s) {
        return s.turnP99Deg() <= 45 && s.straightShare() <= 0.40;
    }

    public static boolean rg9Firm(double biP50, double areaSpread, double spacingCv) {
        return biP50 >= 2 && areaSpread >= 4 && spacingCv >= 0.3;
    }

    public static boolean rg10Firm(double channelsP50, double islandLwSpread) {
        return channelsP50 >= 2 && islandLwSpread >= 2;
    }

    public static boolean rg11Firm(double ellipseShare, double riverFedDlP50) {
        return ellipseShare <= 0.60 && riverFedDlP50 >= 1.25;
    }

    /** A NaN size CV means sizes were not measured and is not checked. */
    public static boolean rg12Firm(SpacingStats s) {
        return s.spacingCv() >= 0.2 && s.equalPairShare() <= 0.40 && (Double.isNaN(s.sizeCv()) || s.sizeCv() >= 0.2);
    }

    public static boolean rg13Firm(double mirrorIou, double lobeRatio) {
        return mirrorIou <= 0.8 && lobeRatio >= 1.5;
    }

    public static boolean rg14Firm(double pairedShare, double riserSinuosity) {
        return pairedShare <= 0.60 && riserSinuosity >= 1.1;
    }

    public static boolean rg15Firm(double floorWidthCv) {
        return floorWidthCv >= 0.15;
    }
}
