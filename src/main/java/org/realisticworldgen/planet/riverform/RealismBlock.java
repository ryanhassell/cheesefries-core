package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static org.realisticworldgen.planet.riverform.RiverShapeMetrics.*;

/**
 * RIVER-TYPES-V2 section 5 item 7 (revision 4) and card RT-R8: the REALISM block of the river-type census. Fed the same
 * {@link RiverTypeCensus.Stem} the VARIETY block is fed, it traces each run of a type (the stations' {@code point} polyline, chained
 * along the stem), measures the centreline rows of the REALISM table on it with RT-R0's {@link RiverShapeMetrics} (resampled at 1 W by
 * {@link RiverShapeMetrics#resample}; the FIRM verdicts are RT-R0's own {@code rgNFirm} gates, so the census and the gate cannot disagree) and prints, per row and per type, the TODAY column, the
 * FIRM / TARGET / PROVISIONAL flags, PASS or MISS against the FIRM floor (no gate at R0: terrain is unchanged and the block is printed
 * for the record), the share of the type's length the row covers, and the REALISM PICKS (3 per type: stem, stations, crop box and the
 * RG values there) that RT-R9a and RT-R9b crop.
 *
 * <p>Rows measured here: RG-1 to RG-5, RG-7, RG-8. RG-6 prints 0 (worlds have no cutoffs). RG-9 to RG-15 need cell masks, bed-feature
 * lists or floor widths that the stem does not carry; they print NOT MEASURED with the reason (RT-R0 has the mask metrics; the laws that
 * will make the features supply the masks). The category {@code ALL} is the chain of consecutive single-thread runs of any type, so the
 * untyped bend figures of the old crops (half-wavelength CV p50 .53 SMALL, .48 MEDIUM) can be compared.
 */
public final class RealismBlock {
    private static final int TYPES = RiverType.values().length;
    /** The pseudo category of cross-type single-thread chains. */
    private static final int ALL = TYPES;
    /** RG-1 and RG-2 apply to these types (5 item 7), RG-3 and RG-4 to the first two, RG-5 to those and T8's threads. */
    private static final RiverType[] BEND_TYPES = {RiverType.RIFFLE_POOL, RiverType.WANDERING, RiverType.MEANDERING, RiverType.CONFINED_MEANDER, RiverType.UNDERFIT};
    private static final RiverType[] RADIUS_TYPES = {RiverType.MEANDERING, RiverType.CONFINED_MEANDER};
    /** Shortest run (in W) that RG-7 and RG-8 read. */
    private static final double MIN_RUN_W = 12;
    public static final int PICKS = 3;

    private static final class Acc {
        double lenAll, lenChain, lenRun, straightLen, turnArc;
        int runs, chains;
        long bends, pairs, within10, rcBends, skewBends, skewed, skewedUp;
        final List<Double> cv = new ArrayList<>(), acf = new ArrayList<>(), rcP10 = new ArrayList<>(), rcP50 = new ArrayList<>(),
                rcP90 = new ArrayList<>(), reachP = new ArrayList<>(), bendSin = new ArrayList<>(), bendSpread = new ArrayList<>(),
                widthCv = new ArrayList<>(), turnP99 = new ArrayList<>(), turnW = new ArrayList<>();
    }

    /** The RT-R0 measures of one traced run. */
    private record Measure(double arcW, double W, WaveStats waves, double acf, RcStats rc, SkewStats skew, SinuosityStats sin,
                           double widthCv, TurnStats turn) {
        boolean isChain() {
            return waves.valid();
        }
    }

    /** A located example for RT-R9a and RT-R9b: the run, its crop box and the RG values measured there. */
    public record Pick(int stem, int from, int to, double x0, double z0, double x1, double z1, double W, long score, String values) {}

    private final Acc[] acc = new Acc[TYPES + 1];
    @SuppressWarnings("unchecked")
    private final List<Pick>[] picks = new List[TYPES];

    @SuppressWarnings("unchecked")
    public RealismBlock() {
        for (int i = 0; i <= TYPES; i++) acc[i] = new Acc();
        for (int i = 0; i < TYPES; i++) {
            picks[i] = new ArrayList<>();
        }
    }

    /** A single-thread channel type: RG-7 and RG-8 apply (all but braided, anastomosing, the site forms and the modifiers). */
    static boolean singleThread(RiverType t) {
        return t.classified && !t.site() && t != RiverType.BRAIDED && t != RiverType.ANASTOMOSING;
    }

    private static boolean in(RiverType t, RiverType[] set) {
        for (RiverType u : set) if (u == t) return true;
        return false;
    }

    // ---- accumulation -----------------------------------------------------------------------------------------------------------

    public void add(RiverTypeCensus.Stem s) {
        List<RiverTypeRuns.Run> runs = RiverTypeRuns.runs(s.type());
        int i = 0;
        while (i < runs.size()) {
            RiverTypeRuns.Run r = runs.get(i);
            if (singleThread(r.type())) {
                // the chain of consecutive single-thread runs, for the cross-type ALL category
                int j = i;
                while (j + 1 < runs.size() && singleThread(runs.get(j + 1).type())) j++;
                if (j > i) measure(s, runs.get(i).from(), runs.get(j).to(), null);
                else measure(s, r.from(), r.to(), null);
                i = j + 1;
            } else i++;
        }
        for (RiverTypeRuns.Run r : runs) measure(s, r.from(), r.to(), r.type());
    }

    /** Traces stations {@code [from, to]} and files the measures under {@code type} (or ALL when null). A run is split where the
     *  polyline jumps (a station step far larger than its own length: a face change or a gap). */
    private void measure(RiverTypeCensus.Stem s, int from, int to, RiverType type) {
        int cat = type == null ? ALL : type.ordinal();
        int start = from;
        for (int k = from + 1; k <= to + 1; k++) {
            boolean cut = k > to;
            if (!cut) {
                double step = Math.hypot(s.bx()[k] - s.bx()[k - 1], s.bz()[k] - s.bz()[k - 1]);
                double own = Math.max(1, .5 * (s.len()[k] + s.len()[k - 1]));
                cut = step > 6 * own + 8;
            }
            if (cut) {
                if (k - 1 > start) piece(s, start, k - 1, cat, type);
                start = k;
            }
        }
    }

    private void piece(RiverTypeCensus.Stem s, int from, int to, int cat, RiverType type) {
        int n = to - from + 1;
        double[] px = new double[n], pz = new double[n], pw = new double[n];
        int m = 0;
        for (int i = from; i <= to; i++) {
            if (m > 0 && px[m - 1] == s.bx()[i] && pz[m - 1] == s.bz()[i]) continue;
            px[m] = s.bx()[i];
            pz[m] = s.bz()[i];
            pw[m] = s.W()[i];
            m++;
        }
        if (m < 3) return;
        px = java.util.Arrays.copyOf(px, m);
        pz = java.util.Arrays.copyOf(pz, m);
        pw = java.util.Arrays.copyOf(pw, m);
        Acc a = acc[cat];
        double polyArc = 0;
        for (int i = 1; i < m; i++) polyArc += Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        a.lenAll += polyArc;
        a.runs++;
        Measure an = measureOf(px, pz, pw);
        if (an == null) return;
        boolean bendRow = cat == ALL || in(type, BEND_TYPES) || in(type, RADIUS_TYPES);
        if (an.isChain() && bendRow) {
            WaveStats ws = an.waves();
            a.lenChain += polyArc;
            a.chains++;
            a.bends += ws.n();
            a.cv.add(ws.cv());
            a.pairs += ws.n() - 1;
            a.within10 += Math.round(ws.pairShare10() * (ws.n() - 1));
            if (!Double.isNaN(an.acf())) a.acf.add(Math.abs(an.acf()));
            if (!Double.isNaN(an.sin().reachP())) a.reachP.add(an.sin().reachP());
            if (!Double.isNaN(an.sin().bendP50())) a.bendSin.add(an.sin().bendP50());
            if (!Double.isNaN(an.sin().bendSpread())) a.bendSpread.add(an.sin().bendSpread());
            if (an.rc().n() > 0) {
                a.rcBends += an.rc().n();
                a.rcP10.add(an.rc().p10());
                a.rcP50.add(an.rc().p50());
                a.rcP90.add(an.rc().p90());
            }
            SkewStats sk = an.skew();
            if (sk.bends() > 0) {
                long skewed = Math.round(sk.skewedShare() * sk.bends());
                a.skewBends += sk.bends();
                a.skewed += skewed;
                if (skewed > 0) a.skewedUp += Math.round(sk.upstreamShare() * skewed);
            }
        }
        if (an.arcW() >= MIN_RUN_W && (cat == ALL || singleThread(type))) {
            a.lenRun += polyArc;
            if (!Double.isNaN(an.widthCv())) a.widthCv.add(an.widthCv());
            if (!Double.isNaN(an.turn().turnP99Deg()) && !Double.isNaN(an.turn().straightShare())) {
                a.turnP99.add(an.turn().turnP99Deg());
                a.turnW.add(an.arcW());
                a.straightLen += an.turn().straightShare() * an.arcW();
                a.turnArc += an.arcW();
            }
        }
        if (type != null && an.arcW() >= MIN_RUN_W) offerPick(type, s, from, to, px, pz, an);
    }

    /** RT-R0's measures of a polyline ({@code null} when it is shorter than 4 W): resampled at 1 W, then RG-1 to RG-5, RG-7 and RG-8. */
    static Measure measureOf(double[] px, double[] pz, double[] pw) {
        double arc = 0, mw = 0;
        for (int i = 1; i < px.length; i++) arc += Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        for (double v : pw) mw += v;
        double W = Math.max(.5, mw / pw.length);
        if (arc < 4 * W) return null;
        Line l = resample(px, pz, pw, W);
        if (l.n() < 4) return null;
        WaveStats ws = waveStats(l);
        boolean chain = ws.valid();
        double acf = chain ? headingAcf(l, 2) : Double.NaN;
        RcStats rc = chain ? apexRcOverW(l) : new RcStats(0, Double.NaN, Double.NaN, Double.NaN);
        SkewStats sk = chain ? skew(l) : new SkewStats(0, Double.NaN, Double.NaN, Double.NaN);
        SinuosityStats sin = chain ? sinuosity(l) : new SinuosityStats(Double.NaN, Double.NaN, Double.NaN);
        double wcv = l.n() >= 9 ? widthCv(l.w()) : Double.NaN;
        return new Measure(arc / W, W, ws, acf, rc, sk, sin, wcv, turnStats(px, pz, pw));
    }

    private void offerPick(RiverType t, RiverTypeCensus.Stem s, int from, int to, double[] px, double[] pz, Measure an) {
        double x0 = Double.MAX_VALUE, z0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, z1 = -Double.MAX_VALUE;
        for (int i = 0; i < px.length; i++) {
            x0 = Math.min(x0, px[i]); x1 = Math.max(x1, px[i]);
            z0 = Math.min(z0, pz[i]); z1 = Math.max(z1, pz[i]);
        }
        // the crop is 10 to 40 W across (never a fixed 128): the run's box plus 2 W each side, centred on it
        double side = Math.max(10 * an.W(), Math.min(40 * an.W(), Math.max(x1 - x0, z1 - z0) + 4 * an.W()));
        double cx = .5 * (x0 + x1), cz = .5 * (z0 + z1);
        StringBuilder v = new StringBuilder();
        v.append(String.format(Locale.ROOT, "run %.0f W", an.arcW()));
        if (an.isChain()) {
            v.append(String.format(Locale.ROOT, ", bends %d, RG-1 CV %.2f pairs<=10%% %.0f%%, RG-2 ACF %s", an.waves().n(), an.waves().cv(),
                    100.0 * an.waves().pairShare10(), fmt(an.acf())));
            v.append(String.format(Locale.ROOT, ", RG-3 Rc/W p50 %s, RG-5 P %s", fmt(an.rc().p50()), fmt(an.sin().reachP())));
        }
        v.append(String.format(Locale.ROOT, ", RG-7 widthCV %s, RG-8 straight %s", fmt(an.widthCv()), pc(an.turn().straightShare())));
        long score = RiverMath.mix(((long) s.id() << 24) ^ (from * 0x9E3779B97F4A7C15L) ^ t.ordinal());
        // a run with a measurable chain ranks before one without (the sheet needs bends to look at), then by the hash
        Pick p = new Pick(s.id(), from, to, Math.rint(cx - side / 2), Math.rint(cz - side / 2), Math.rint(cx + side / 2), Math.rint(cz + side / 2),
                an.W(), (an.isChain() ? 0L : 1L << 62) + (score >>> 2), v.toString());
        List<Pick> list = picks[t.ordinal()];
        list.add(p);
        list.sort(Comparator.comparingLong(Pick::score).thenComparingInt(Pick::stem).thenComparingInt(Pick::from));
        while (list.size() > PICKS) list.remove(list.size() - 1);
    }

    List<Pick> picksOf(RiverType t) {
        return List.copyOf(picks[t.ordinal()]);
    }

    // ---- the text ---------------------------------------------------------------------------------------------------------------

    /** Quantile over the finite values of {@code v}; NaN when none. */
    private static double quantile(List<Double> v, double q) {
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        return percentile(a, q);
    }

    /** The smallest value whose cumulative weight reaches {@code q} of the total (values and weights parallel). */
    static double weightedQuantile(List<Double> v, List<Double> w, double q) {
        Integer[] idx = new Integer[v.size()];
        double total = 0;
        for (int i = 0; i < idx.length; i++) {
            idx[i] = i;
            total += w.get(i);
        }
        java.util.Arrays.sort(idx, Comparator.comparingDouble(v::get));
        double run = 0;
        for (int i : idx) {
            run += w.get(i);
            if (run >= q * total - 1e-12) return v.get(i);
        }
        return Double.NaN;
    }

    private static String fmt(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.2f", v);
    }

    private static String pc(double v) {
        return String.format(Locale.ROOT, "%.0f%%", 100 * v);
    }

    private static String verdict(boolean ok) {
        return ok ? "PASS" : "MISS";
    }

    private static String name(int cat) {
        if (cat == ALL) return "ALL single-thread chains";
        RiverType t = RiverType.values()[cat];
        return "T" + t.t + " " + t.name();
    }

    private String cover(Acc a, double covered) {
        return String.format(Locale.ROOT, "covers %s of the type's %.0f blocks", pc(a.lenAll > 0 ? covered / a.lenAll : 0), a.lenAll);
    }

    public String report(String preset) {
        StringBuilder b = new StringBuilder();
        b.append("\nREALISM BLOCK (rev 4, 2.5 and 5 item 7), ").append(preset).append(", TODAY column on real traced reaches. No gate at R0 (terrain unchanged): PASS or MISS is against the FIRM floor, printed for the record.\n");
        b.append("(centreline = the stem's chained point polyline per run of a type, resampled at 1 W by RiverShapeMetrics.resample; a bend lies between two curvature inflections; chains of 6+ complete bends, one value per chain, the median over chains printed; FIRM verdicts are RiverShapeMetrics.rgNFirm; ALL = consecutive single-thread runs of any type; FIRM never lowered to pass; PROVISIONAL bands gate nothing)\n");
        b.append("RG-1 half-wavelength CV and pairs within 10 %  [FIRM CV p50 >= .20 and pairs <= 50 % | TARGET CV .30-.70, pairs <= 35 % PROVISIONAL]\n");
        for (int c : cats(BEND_TYPES, true)) {
            Acc a = acc[c];
            if (a.chains == 0) { b.append(String.format(Locale.ROOT, "  %-26s no chain of 6+ bends (runs %d)%n", name(c), a.runs)); continue; }
            double cv = quantile(a.cv, .5), pr = (double) a.within10 / Math.max(1, a.pairs);
            WaveStats agg = new WaveStats((int) a.bends, Double.NaN, cv, pr, true);
            b.append(String.format(Locale.ROOT, "  %-26s chains %d bends %d  CV p50 %s  pairs %s  %s  (%s)%n", name(c), a.chains, a.bends, fmt(cv), pc(pr),
                    verdict(rg1Firm(agg)), cover(a, a.lenChain)));
        }
        b.append("RG-2 heading ACF at a lag of 2 mean wavelengths  [FIRM abs(ACF) p50 <= .5 | TARGET damped by 1-3 wavelengths, bandwidth .3-.6]\n");
        for (int c : cats(BEND_TYPES, true)) {
            Acc a = acc[c];
            if (a.acf.isEmpty()) { b.append(String.format(Locale.ROOT, "  %-26s no chain long enough for a 2-wavelength lag%n", name(c))); continue; }
            double v = quantile(a.acf, .5);
            b.append(String.format(Locale.ROOT, "  %-26s chains %d  abs(ACF) p50 %s  %s%n", name(c), a.acf.size(), fmt(v), verdict(rg2Firm(v))));
        }
        b.append("RG-3 bend apex radius of curvature / W  [FIRM p50 <= 5 and p90/p10 >= 2 | TARGET p50 2-3, lognormal 1.5-10]\n");
        for (int c : cats(RADIUS_TYPES, true)) {
            Acc a = acc[c];
            if (a.rcBends == 0) { b.append(String.format(Locale.ROOT, "  %-26s no bends%n", name(c))); continue; }
            RcStats rc = new RcStats((int) a.rcBends, quantile(a.rcP10, .5), quantile(a.rcP50, .5), quantile(a.rcP90, .5));
            b.append(String.format(Locale.ROOT, "  %-26s bends %d  Rc/W p50 %s  p90/p10 %s  %s%n", name(c), a.rcBends, fmt(rc.p50()), fmt(rc.ratio()), verdict(rg3Firm(rc))));
        }
        b.append("RG-4 bend skew (apex more than .1 of the arc from the midpoint; upstream = apex nearer the upstream inflection)  [FIRM skewed >= 40 % | TARGET >= 50 %, upstream 55-80 % PROVISIONAL, compound loops 10-40 % PROVISIONAL, overlay only: not measured]\n");
        for (int c : cats(RADIUS_TYPES, true)) {
            Acc a = acc[c];
            if (a.skewBends == 0) { b.append(String.format(Locale.ROOT, "  %-26s no bends%n", name(c))); continue; }
            double sk = (double) a.skewed / a.skewBends;
            SkewStats ss = new SkewStats((int) a.skewBends, sk, a.skewed > 0 ? (double) a.skewedUp / a.skewed : Double.NaN, Double.NaN);
            b.append(String.format(Locale.ROOT, "  %-26s bends %d  skewed %s  upstream share of those %s  %s%n", name(c), a.skewBends, pc(sk),
                    a.skewed > 0 ? pc(ss.upstreamShare()) : "n/a", verdict(rg4Firm(ss))));
        }
        b.append("RG-5 sinuosity: chain P and per-bend (arc / chord between inflections)  [FIRM per-bend p90/p10 >= 1.5 and T9 reach P p50 >= 0.9 x K_s | TARGET T9 1.5-3, T10 1.2-2]\n");
        for (int c : cats(RADIUS_TYPES, true)) {
            Acc a = acc[c];
            if (a.reachP.isEmpty()) { b.append(String.format(Locale.ROOT, "  %-26s no chain%n", name(c))); continue; }
            double sp = quantile(a.bendSpread, .5);
            // the P floor needs K_s (stationKs 0 here), so this verdict is the per-bend floor alone
            SinuosityStats sn = new SinuosityStats(quantile(a.reachP, .5), quantile(a.bendSin, .5), sp);
            b.append(String.format(Locale.ROOT, "  %-26s chains %d  P p50 %s  per-bend p50 %s p90/p10 (median over chains) %s  %s on the per-bend floor; the P floor needs K_s, which the stem does not carry: NOT EVALUATED here (M2 gate)%n",
                    name(c), a.reachP.size(), fmt(sn.reachP()), fmt(sn.bendP50()), fmt(sp), verdict(rg5Firm(sn, 0))));
        }
        b.append("RG-6 cutoff density: 0 cutoffs in worlds (the legacy channel never cuts off); window share 0 %, MISS against the M3 floor of 40 %; printed, never gated at R0.\n");
        b.append("RG-7 width CV along a single-thread reach, sampled every W  [FIRM p50 >= .08 | TARGET p50 .10-.30]\n");
        for (int c : cats(null, false)) {
            Acc a = acc[c];
            if (a.widthCv.isEmpty()) continue;
            double v = quantile(a.widthCv, .5);
            b.append(String.format(Locale.ROOT, "  %-26s runs >= 12 W %d  width CV p50 %s  %s  (%s)%n", name(c), a.widthCv.size(), fmt(v), verdict(rg7Firm(v)), cover(a, a.lenRun)));
        }
        b.append("RG-8 straight runs and kinks (per run by RiverShapeMetrics.turnStats; a type's turn p99 is the arc-weighted 99th percentile of its runs' p99, the straight share the arc-weighted mean)  [FIRM chord-heading change over 1 W p99 <= 45 degrees AND straight share (runs of 8 W or more, curvature under 1/(20 W)) <= 40 % | TARGET straight <= 25 %]\n");
        for (int c : cats(null, false)) {
            Acc a = acc[c];
            if (a.turnArc == 0) continue;
            TurnStats ts = new TurnStats(weightedQuantile(a.turnP99, a.turnW, .99), a.straightLen / a.turnArc);
            b.append(String.format(Locale.ROOT, "  %-26s turn p99 %.1f deg  straight share %s  %s  (%s)%n", name(c), ts.turnP99Deg(), pc(ts.straightShare()), verdict(rg8Firm(ts)), cover(a, a.lenRun)));
        }
        b.append("NOT MEASURED (no input on the stem): RG-9 braid and RG-10 anastomosing (cell masks of the threads and islands), RG-11 water bodies (shoreline and ellipse residual of lakes and ponds), RG-12 bed-feature spacing (pools, steps, dams, potholes; the legacy pool and step factors are periodic by construction, RN:1328-1331, 1365-1374), RG-13 symmetry of fans, deltas and estuaries, RG-14 terrace pairing, RG-15 gorge floor width. RT-R0 has their mask and list metrics; the laws that make the features must feed them; the stem carries only the centreline and its width.\n");
        b.append("\nREALISM PICKS (3 per type: stem, stations, crop box x0 z0 x1 z1 in blocks, W, and the RG values there; runs of 12 W or more, a run with a measurable bend chain first):\n");
        for (RiverType t : RiverType.values()) {
            if (picks[t.ordinal()].isEmpty()) continue;
            b.append(String.format(Locale.ROOT, "  %s%n", name(t.ordinal())));
            for (Pick p : picks[t.ordinal()])
                b.append(String.format(Locale.ROOT, "    stem %d stations %d-%d box (%.0f, %.0f)-(%.0f, %.0f) W %.1f: %s%n", p.stem(), p.from(), p.to(), p.x0(), p.z0(), p.x1(), p.z1(), p.W(), p.values()));
        }
        return b.toString();
    }

    /** Categories to print: the listed types that occur, in enum order, then ALL (if {@code withAll}); for null, every single-thread type. */
    private List<Integer> cats(RiverType[] set, boolean withAll) {
        List<Integer> out = new ArrayList<>();
        for (RiverType t : RiverType.values()) {
            boolean applies = set == null ? singleThread(t) : in(t, set);
            if (applies && acc[t.ordinal()].runs > 0) out.add(t.ordinal());
        }
        if (acc[ALL].runs > 0 && (withAll || set == null)) out.add(ALL);
        return out;
    }
}
