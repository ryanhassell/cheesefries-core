package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.MeanderGrowthLaw;
import org.realisticworldgen.planet.riverform.MeanderGrowthOptions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

final class SmallMeanders {
    /** Where the fields come from, in LOCAL block coordinates (grid coordinate times the cell width). */
    interface Bank {
        double hardness(double x, double z);
        double deposit(double x, double z);
        double moisture(double x, double z);
        /** 0 to 1. */
        double temperature(double x, double z);
        /** Stored incoming sediment / transport capacity, without sampling the live channel. */
        default double sedimentSupply(double x,double z) {return .4;}
    }
    /** The valley-floor half width F in blocks of the reach at {@code cell}, at {@code t} (0 to 1), on side 0 (left) or 1 (right). */
    interface Floors {
        double f(int cell, double t, int side);
    }

    /** One reach's served lateral and bend curvature at fine knots {@code t = k / (STEPS sub)}. */
    static final class Entry {
        final float[] lat, curv, gate, wf;
        final int sub;
        final double maxLat, meanGate;
        Entry(float[] lat, float[] curv, float[] gate, int sub) {this(lat, curv, gate, null, sub);}
        Entry(float[] lat, float[] curv, float[] gate, float[] wf, int sub) {
            this.lat = lat; this.curv = curv; this.gate = gate; this.wf = wf; this.sub = sub;
            double m = 0, g = 0;
            for (int i = 0; i < lat.length; i++) {m = Math.max(m, Math.abs(lat[i])); g += gate[i];}
            maxLat = m; meanGate = g / lat.length;
        }
        private static double at(float[] a, int sub, double t) {
            double j = Math.max(0, Math.min(1, t)) * RiverNetwork.STEPS * sub;
            int low = Math.min(a.length - 2, (int) j);
            double u = j - low;
            return a[low] + (a[low + 1] - a[low]) * u;
        }
        /** Lateral in grid units, positive along the left normal of the base segment. */
        double lateral(double t) {return at(lat, sub, t);}
        /** The normalised bend, + turning right (as the legacy curvature), -1 to 1. */
        double curvature(double t) {return at(curv, sub, t);}
        double gate(double t) {return at(gate, sub, t);}
        /** RT-R11. The factor on the wetted width at {@code t} (1 where the reach keeps the legacy width). */
        double widthFactor(double t) {return wf == null ? 1 : at(wf, sub, t);}
    }
    static final Entry NONE = new Entry(new float[2], new float[2], new float[2], 1);
    private static final Entry UNBUILT = new Entry(new float[2], new float[2], new float[2], 1);

    static double admittedWidth(double cellWidth) {return 1.05 * RiverNetwork.MEANDER_CAP * cellWidth;}
    /** RT-R11. W_R11, the widest wetted width (blocks) the served line rounds to the RG-8 floors. Two measures (RoundedChannelMeasure, REAL reaches):
     *  (1) the corner fit, 90 % of the legacy line's V corners of a width class need a fillet offset (radius W / (pi / 4), the 45 degree turn per
     *  width) within the scan bound: SMALL 847 48, SMALL user seed 32, MEDIUM 847 48; (2) the served lines: RG-8 turn p99 of the pooled class is
     *  at most 45 degrees and the straight share at most 40 % up to 24 on SMALL 847 (the 24-32 class has 3 runs and 46.4 degrees) and up to 32 on
     *  MEDIUM 847 (the 32-48 class reads 53.5). The production value is the smaller, the served-line one. These are measured values, not a
     *  formula: the corners' sharpness is the terrain's. LARGE is not served (the cost gate of {@link RiverNetwork#enableSmallMeanders}). */
    static double roundedWidth(double cellWidth) {return cellWidth <= 96 ? 24 : 32;}
    /** RT-R11. The least wetted width (half width times this, with the lateral, stays inside the scan bound): the widest widened half width. */
    static final double WIDEN_BOUND_CELLS = RiverNetwork.WIDE_CAP - RiverNetwork.MEANDER_CAP;
    /** The design's BELT_FITS admission (RiverTypeStations: W &lt;= 6, K_s &gt;= 1.3, rhoNeed x W / 2 &lt;= MEANDER_CAP x cell), as a width. */
    static double beltFitsWidth(double cellWidth) {
        return Math.min(W_SMALL, 2 * RiverNetwork.MEANDER_CAP * cellWidth / org.realisticworldgen.planet.riverform.RiverTypeLaw.rhoNeed(KS_FLOOR));
    }
    /** The design's small-stream width ceiling (blocks) and the least station sinuosity K_s of an admitted reach. */
    static final double W_SMALL = 6, KS_FLOOR = 1.3;
    /** The sinuosity the cap lets a bend of wetted width {@code w} reach (the inverse of {@link #admittedWidth}), at most 1.62. */
    static double fitSinuosity(double cellWidth, double w) {
        double a = .9 * .97 * RiverNetwork.MEANDER_CAP * cellWidth, x = Math.PI * a / (11 * w);
        return Math.min(1.62, 1 + x * x);
    }
    /** The slope (water fall per metre) above which a station is a step-pool or a cascade, not a meandering stream; full admission below FLAT. */
    static final double SLOPE_FLAT = .02, SLOPE_STEEP = .05;
    /** Heading limit of the served lateral against the base path, as a slope dy/ds (the projection narrows a channel by the cosine of its angle:
     *  1.3 allowed 39 % of the width lost, .45 allows 9 %). Measured on SMALL 847 (RG-3 apex Rc/W p50, containment violations on the 20 windows):
     *  1.3 gives 11.3 and 1480, .6 gives 5.6 and 1484, .45 gives 4.8 and 1459, .3 gives 5.5 and 1466, so .45 meets the RG-3 FIRM floor of 5. */
    static final double SLOPE_LIMIT = .45;
    private static final int SALT = 0x5A25;

    private final RiverNetwork rn;
    final Bank bank;
    final Floors floors;
    /** TEST SEAMS (revert proofs): false drops the scan-bound clamp; fixedJoins makes every reach its own segment (a fixed node at every join). */
    volatile boolean clampOn = true;
    /** TEST SEAM (revert proof, containment diagnosis): false serves the lateral only and keeps the legacy width. */
    static volatile boolean widthLaw = true;
    /** The widest the width law may make a reach (a factor): 1.15, the largest cap that passes containment with the sinuosity gain on (1.3 read 2427 violations against the bar 2390). Containment, 20 windows of SMALL 847, violations:
     *  2096 at 1.0, 2069 at 1.15, 2244 at 1.3, 2569 at the law's own 1.6, against 2155 for the legacy channel (the bar is the legacy count x 1.10 + 20 = 2390).
     *  The reach index: ReachIndexCompletenessTests fails IDENTICALLY on the rt/w2 base (owner slot at -2721,3510 expected 46933 but NO_OWNER), so that failure is
     *  pre-existing and widening is not its cause; an earlier version of this note blamed it wrongly. Width CV p50 by class is .11 to .36. */
    static volatile double widenMax = 1.15;
    volatile boolean widthLawOn = widthLaw;
    final boolean fixedJoins;
    private final double cw, wAdm;
    /** RT-R11: the L1 run also serves rounded corners, irregular low bends and the width law up to {@link #roundedWidth}; false is RT-25a alone. */
    final boolean rounded;
    private final double wTop;
    private final int[] segOf;
    private final int[][] segSlots;
    private final AtomicReferenceArray<Entry> bySlot;
    private final Object[] locks;
    private final MeanderGrowthOptions options;
    /** Statistics of the build (a test and the report read them). */
    final java.util.concurrent.atomic.AtomicLong runNanos = new java.util.concurrent.atomic.AtomicLong(), runs = new java.util.concurrent.atomic.AtomicLong(),
            cutoffs = new java.util.concurrent.atomic.AtomicLong(), capHolds = new java.util.concurrent.atomic.AtomicLong();
    final java.util.concurrent.ConcurrentHashMap<Integer, MeanderGrowthLaw.Result> results = new java.util.concurrent.ConcurrentHashMap<>();
    volatile boolean keepResults;
    /** The neck and chute cutoffs of every segment's L1 run, stored beside the cache (RT-25c reads them): the loops in step order, in the
     *  segment's block frame (the base polylines of its slots laid end to end from the first slot's start). Deterministic per segment. */
    private final AtomicReferenceArray<List<MeanderGrowthLaw.Cutoff>> cutoffRecords;
    /** RT-25c. The steps each segment's run took (a run that converges stops there: its present is that step, not N_MAX). Read after {@link #cutoffRecords}. */
    private volatile int[] runSteps;

    SmallMeanders(RiverNetwork rn, Bank bank, Floors floors, MeanderGrowthOptions options) {
        this(rn, bank, floors, options, false);
    }

    SmallMeanders(RiverNetwork rn, Bank bank, Floors floors, MeanderGrowthOptions options, boolean fixedJoins) {
        this(rn, bank, floors, options, fixedJoins, PlanetModel.roundedChannels);
    }

    SmallMeanders(RiverNetwork rn, Bank bank, Floors floors, MeanderGrowthOptions options, boolean fixedJoins, boolean rounded) {
        this.fixedJoins = fixedJoins;
        this.rounded = rounded;
        this.rn = rn; this.bank = bank; this.floors = floors; this.options = options;
        this.cw = rn.smCellWidth();
        this.wAdm = admittedWidth(cw);
        this.wTop = rounded ? Math.max(wAdm, roundedWidth(cw)) : wAdm;
        int n = rn.smSlots();
        segOf = new int[n];
        Arrays.fill(segOf, -1);
        List<int[]> segs = new ArrayList<>();
        for (int r = 0; r < n; r++) {
            if (rn.smStemPrev(r) >= 0) continue; // not a head
            List<Integer> cur = new ArrayList<>();
            for (int s = r; s >= 0; s = rn.smStemNext(s)) {
                if (rn.smFall(s)||rn.smReservedAttachment(s)) {flush(segs, cur); continue;}
                cur.add(s);
                int next = rn.smStemNext(s);
                // a confluence: another channel runs into the node this reach ends at
                if (fixedJoins || next < 0 || rn.smFall(next) || rn.smFeeders(rn.smCell(next)) > 1) flush(segs, cur);
            }
            flush(segs, cur);
        }
        // reaches in a stem the walk did not start from (a loop in the data) stay legacy
        segSlots = segs.toArray(new int[0][]);
        for (int i = 0; i < segSlots.length; i++) for (int s : segSlots[i]) segOf[s] = i;
        bySlot = new AtomicReferenceArray<>(n);
        cutoffRecords = new AtomicReferenceArray<>(segSlots.length);
        runSteps = new int[segSlots.length];
        for (int r = 0; r < n; r++) bySlot.set(r, segOf[r] < 0 ? NONE : UNBUILT);
        locks = new Object[segSlots.length];
        for (int i = 0; i < locks.length; i++) locks[i] = new Object();
    }

    private void flush(List<int[]> segs, List<Integer> cur) {
        if (!cur.isEmpty()) {
            int[] a = new int[cur.size()];
            for (int i = 0; i < a.length; i++) a[i] = cur.get(i);
            segs.add(a);
            cur.clear();
        }
    }

    int segmentCount() {return segSlots.length;}
    int[] segmentSlots(int seg) {return segSlots[seg];}
    int segmentOf(int slot) {return segOf[slot];}

    /** The entry of a reach slot (built with its segment on first use); {@link #NONE} where the reach keeps the legacy swing. */
    Entry entry(int slot) {
        Entry e = bySlot.get(slot);
        if (e != UNBUILT) return e;
        int seg = segOf[slot];
        synchronized (locks[seg]) {
            if (bySlot.get(slot) == UNBUILT) build(seg);
        }
        return bySlot.get(slot);
    }

    /** The stored cutoffs of segment {@code seg} (built on first use); empty where the segment keeps the legacy swing or cut nothing off. */
    List<MeanderGrowthLaw.Cutoff> cutoffRecords(int seg) {
        entry(segSlots[seg][0]);
        var c = cutoffRecords.get(seg);
        return c == null ? List.of() : c;
    }

    /** RT-25c. The steps the L1 run of segment {@code seg} took (0 for a segment that keeps the legacy swing). Build the segment first. */
    int runSteps(int seg) {return runSteps[seg];}

    /** Builds every segment (a test, the census and the hash do this). */
    void buildAll() {
        for (int s = 0; s < segSlots.length; s++) entry(segSlots[s][0]);
    }

    /** A hash of every served lateral and curvature (the fresh-equals-reloaded test). */
    long hash() {
        buildAll();
        long h = 0xcbf29ce484222325L;
        for (int r = 0; r < bySlot.length(); r++) {
            Entry e = bySlot.get(r);
            h = (h ^ (e == NONE ? 1 : 2)) * 0x100000001b3L;
            if (e == NONE) continue;
            for (float v : e.lat) h = (h ^ Float.floatToIntBits(v)) * 0x100000001b3L;
            for (float v : e.curv) h = (h ^ Float.floatToIntBits(v)) * 0x100000001b3L;
            if (e.wf != null) for (float v : e.wf) h = (h ^ Float.floatToIntBits(v)) * 0x100000001b3L;
        }
        return h;
    }

    // ---------------------------------------------------------------------------------------------------------------- admission

    /** Admission 0..1 of the station {@code t} of slot {@code r}. */
    double admission(int r, double t, double w) {
        int cell = rn.smCell(r);
        if (rn.smFall(r) || rn.smEstuary(cell) > 0) return 0;
        double braid = rn.smBraid(r);
        double a = 1 - smooth((braid - .2) / .15);
        a *= 1 - smooth((rn.smAnastomosis(r) - .45) / .2);
        // RT-R11: a steep reach still rounds its corners (RG-8 gates every single-thread type), so the slope gate is RT-25a's alone
        if (!rounded) a *= 1 - smooth((rn.smSlope(cell) - SLOPE_FLAT) / (SLOPE_STEEP - SLOPE_FLAT));
        a *= rounded ? 1 - smooth((w - wTop) / (.25 * wTop)) : 1 - smooth((w - .85 * wTop) / (.15 * wTop)); // RT-R11: full service up to W_R11, then a fade
        return a;
    }
    private static double smooth(double x) {return Noise.smooth(Noise.clamp(x, 0, 1));}

    /** The sinuosity this reach is aiming at: soft, gentle ground that is not braiding grows the most. */
    private double target(int r) {
        int cell = rn.smCell(r);
        double flat = 1 - smooth(rn.smSlope(cell) / .04);
        double soft = Noise.clamp((.8 - rn.smHardness(cell)) / .55, 0, 1);
        double draw = Noise.unit(rn.smSeed() ^ (cell * 0x9E3779B97F4A7C15L) ^ SALT);
        double k = 1.08 + .55 * flat * soft * (1 - rn.smBraid(r)) * (.7 + .6 * draw);
        double fit = fitSinuosity(cw, Math.max(1.2, 2 * rn.legacyChannelWidth(cell, .5, 0)));
        double ks = Math.max(1.04, Math.min(k, fit));
        // RT-R11: the target is the larger of the station's and what the reach shows today, so a crooked reach is never straightened by the stop
        return rounded ? Math.max(ks, Math.min(1.62, todaySinuosity(r))) : ks;
    }

    /** RT-R11. The sinuosity of the legacy line of reach slot {@code r} (its path over its chord), sampled four times per base segment. */
    private double todaySinuosity(int r) {
        int cell = rn.smCell(r), per = 4 * RiverNetwork.STEPS;
        double len = 0, x0 = 0, z0 = 0, lx = 0, lz = 0;
        for (int k = 0; k <= per; k++) {
            var p = rn.legacyPoint(cell, k / (double) per);
            double px = p.x(), pz = p.z();
            if (k > 0) {px = RiverNetwork.unwrap(rn.smGrid(), px, lx); pz = RiverNetwork.unwrap(rn.smGrid(), pz, lz); len += Math.hypot(px - lx, pz - lz);} else {x0 = px; z0 = pz;}
            lx = px; lz = pz;
        }
        double chord = Math.hypot(lx - x0, lz - z0);
        return chord < 1e-9 ? 1 : Math.max(1, len / chord);
    }

    // ---------------------------------------------------------------------------------------------------------------- the build

    private void build(int seg) {
        int[] slots = segSlots[seg];
        int S = RiverNetwork.STEPS;
        // 1. the descent path: the base polylines of the reaches in order, in local block coordinates
        int nv = slots.length * S + 1;
        double[] px = new double[nv], pz = new double[nv], u = new double[nv], w = new double[nv], adm = new double[nv], kt = new double[nv];
        int p = 0;
        double shiftX = 0, shiftZ = 0, lastX = Double.NaN, lastZ = Double.NaN;
        for (int i = 0; i < slots.length; i++) {
            int r = slots[i];
            double x0 = rn.smX(r, 0), z0 = rn.smZ(r, 0);
            if (i > 0) {shiftX = RiverNetwork.unwrap(rn.smGrid(), x0, lastX / cw) - x0; shiftZ = RiverNetwork.unwrap(rn.smGrid(), z0, lastZ / cw) - z0;}
            double target = target(r);
            for (int j = i == 0 ? 0 : 1; j <= S; j++) {
                px[p] = (rn.smX(r, j) + shiftX) * cw;
                pz[p] = (rn.smZ(r, j) + shiftZ) * cw;
                double t = (double) j / S;
                w[p] = Math.max(1.2, 2 * rn.legacyChannelWidth(rn.smCell(r), t, 0));
                adm[p] = admission(r, t, w[p]);
                kt[p] = target;
                p++;
            }
            lastX = px[p - 1]; lastZ = pz[p - 1];
        }
        if (i0(adm) < 0) {markNone(slots); return;}
        for (int i = 1; i < nv; i++) u[i] = u[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        if (u[nv - 1] < 8) {markNone(slots); return;}
        double[] ks = new double[nv];
        for (int i = 0; i < nv; i++) ks[i] = 1.04 + (kt[i] - 1.04) * Noise.clamp(adm[i], 0, 1);
        // 2. the floor reference: samples of the legacy line with the floor half widths, hashed for floorMargin
        Floor floor = new Floor(slots, px, pz, u);
        // 3. the run
        double[] wf = w, kf = ks, uf = u;
        MeanderGrowthLaw.Station st = new MeanderGrowthLaw.Station() {
            public double width(double s) {return interp(uf, wf, s);}
            public double sinuosity(double s) {return interp(uf, kf, s);}
        };
        MeanderGrowthLaw.Bank b = new MeanderGrowthLaw.Bank() {
            public double hardness(double x, double z) {return bank.hardness(x, z);}
            public double deposit(double x, double z) {return bank.deposit(x, z);}
            public double moisture(double x, double z) {return bank.moisture(x, z);}
            public double temperature(double x, double z) {return bank.temperature(x, z);}
            public double floorMargin(double x, double z) {return floor.margin(x, z);}
        };
        long seedL = rn.smSeed() ^ (rn.smCell(slots[0]) * 0x9E3779B97F4A7C15L) ^ (SALT * 31L);
        long t0 = System.nanoTime();
        var res = MeanderGrowthLaw.grow(new MeanderGrowthLaw.Segment(px, pz, seedL), st, b, options);
        runNanos.addAndGet(System.nanoTime() - t0);
        runs.incrementAndGet();
        cutoffs.addAndGet(res.cutoffs().size());
        capHolds.addAndGet(res.capHolds());
        runSteps[seg] = res.steps();
        cutoffRecords.set(seg, List.copyOf(res.cutoffs()));
        if (keepResults) results.put(seg, res);
        // 4. y(s) at the fine knots of every reach
        int[] sub = new int[slots.length];
        int total = 0;
        for (int i = 0; i < slots.length; i++) {
            double len = Math.max(1, rn.smReachMeters(rn.smCell(slots[i])));
            sub[i] = Math.max(1, Math.min(48, (int) Math.ceil(len / (S * 1.5))));
            total += S * sub[i] + (i == 0 ? 1 : 0);
        }
        double[] kx = new double[total], kz = new double[total], tx = new double[total], tz = new double[total], ku = new double[total];
        double[] kw = new double[total], ka = new double[total];
        int k = 0;
        for (int i = 0; i < slots.length; i++) {
            int M = S * sub[i];
            for (int q = i == 0 ? 0 : 1; q <= M; q++) {
                int j = Math.min(S - 1, q / sub[i]);
                int vi = i * S + j;
                double f = (double) (q - j * sub[i]) / sub[i];
                double vx = px[vi + 1] - px[vi], vz = pz[vi + 1] - pz[vi], len = Math.max(1e-9, Math.hypot(vx, vz));
                kx[k] = px[vi] + vx * f; kz[k] = pz[vi] + vz * f;
                double[] nn = rn.smNormal(slots[i], j, f); // the served lateral is laid along the continuous normal (see RiverNetwork.smoothNormal)
                tx[k] = nn[1]; tz[k] = -nn[0];
                ku[k] = u[vi] + len * f;
                kw[k] = w[vi] + (w[vi + 1] - w[vi]) * f;
                ka[k] = adm[vi] + (adm[vi + 1] - adm[vi]) * f;
                k++;
            }
        }
        // slot i owns knot indices [start_i, start_i + M_i] where start_i = (i == 0 ? 0 : start_{i-1} + M_{i-1})
        int[] start = new int[slots.length];
        for (int i = 1; i < slots.length; i++) start[i] = start[i - 1] + S * sub[i - 1];
        double[] y = lateralOffsets(res.x(), res.z(), kx, kz, tx, tz);
        // slope limiter (forward then backward) and the soft clamp to the scan bound
        double ymax = RiverNetwork.MEANDER_CAP * cw * .97;
        for (int pass = 0; pass < 2; pass++) {
            for (int q = 1; q < total; q++) {double d = SLOPE_LIMIT * (ku[q] - ku[q - 1]); y[q] = Noise.clamp(y[q], y[q - 1] - d, y[q - 1] + d);}
            for (int q = total - 2; q >= 0; q--) {double d = SLOPE_LIMIT * (ku[q + 1] - ku[q]); y[q] = Noise.clamp(y[q], y[q + 1] - d, y[q + 1] + d);}
        }
        if (rounded && clampOn) scaleToBound(y, ku, kw, ymax);
        for (int q = 0; clampOn && q < total; q++) {
            double a = Math.abs(y[q]), knee = .8 * ymax;
            if (a > knee) y[q] = Math.signum(y[q]) * (knee + (ymax - knee) * Math.tanh((a - knee) / (ymax - knee)));
        }
        // admission weight g: the box mean of the admission over a few widths, shaped
        double[] g = new double[total];
        int lo = 0, hi = 0;
        double[] pre = new double[total + 1];
        for (int q = 0; q < total; q++) pre[q + 1] = pre[q] + ka[q];
        for (int q = 0; q < total; q++) {
            double rad = Math.max(6, 3 * kw[q]);
            while (lo < q && ku[lo] < ku[q] - rad) lo++;
            if (hi < q) hi = q;
            while (hi < total - 1 && ku[hi + 1] <= ku[q] + rad) hi++;
            double mean = (pre[hi + 1] - pre[lo]) / (hi - lo + 1);
            g[q] = smooth((mean - .25) / .5);
        }
        // 5. the lateral served: the blend of the legacy swing and y, then the bend curvature of what is served
        double[] lat = new double[total];
        for (int i = 0; i < slots.length; i++) {
            int M = S * sub[i];
            for (int q = 0; q <= M; q++) {
                int idx = start[i] + q;
                double legacy = rn.smLegacyLateral(slots[i], (double) q / M) * cw;
                lat[idx] = (1 - g[idx]) * legacy + g[idx] * y[idx];
            }
        }
        // RT-R11: the lateral eases to zero over three widths at either end of the segment, where the run meets a fall, a confluence or a head: the
        // neighbouring reach there keeps the legacy line, and a lateral left at the end breaks the line by that much (3.3 blocks measured before this)
        if (rounded) for (int q = 0; q < total; q++) lat[q] *= smooth(Math.min(ku[q], ku[total - 1] - ku[q]) / (3 * Math.max(1.2, kw[q])));
        double cap = RiverNetwork.MEANDER_CAP * cw * .995;
        // RT-R11: the amplitude the slope limiter, the bound scale, the knee and the taper took is given back where the reach would otherwise show less
        // sinuosity than its target (never less than the legacy line's own), as far as the scan bound allows
        if (rounded && clampOn && boost) boostSinuosity(lat, kx, kz, tx, tz, ku, kw, start, sub, slots, g, cap);
        for (int q = 0; clampOn && q < total; q++) lat[q] = Noise.clamp(lat[q], -cap, cap);
        // curvature (+ turning right) of the displaced fine polyline, averaged over about a width, normalised to a tight bend
        double[] cx = new double[total], cz = new double[total];
        for (int q = 0; q < total; q++) {cx[q] = kx[q] - tz[q] * lat[q]; cz[q] = kz[q] + tx[q] * lat[q];}
        double[] kappa = new double[total];
        for (int q = 1; q + 1 < total; q++) {
            double ax = cx[q] - cx[q - 1], az = cz[q] - cz[q - 1], bx = cx[q + 1] - cx[q], bz = cz[q + 1] - cz[q];
            double la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
            if (la < 1e-9 || lb < 1e-9) continue;
            double turn = Math.atan2(ax * bz - az * bx, ax * bx + az * bz);
            kappa[q] = -turn / (.5 * (la + lb)) * 2.5 * kw[q]; // ccw positive in L1; legacy + is turning right
        }
        double[] cn = new double[total];
        lo = 0; hi = 0;
        for (int q = 0; q < total; q++) {
            double rad = Math.max(1.5, .5 * kw[q]);
            while (lo < q && ku[lo] < ku[q] - rad) lo++;
            if (hi < q) hi = q;
            while (hi < total - 1 && ku[hi + 1] <= ku[q] + rad) hi++;
            double s2 = 0;
            for (int m = lo; m <= hi; m++) s2 += kappa[m];
            cn[q] = Noise.clamp(s2 / (hi - lo + 1), -1, 1);
        }
        double[] wfK = rounded ? widthFactors(res, ku, kw, g, total) : null;
        for (int i = 0; i < slots.length; i++) {
            int M = S * sub[i];
            float[] la = new float[M + 1], ca = new float[M + 1], ga = new float[M + 1], wa = rounded ? new float[M + 1] : null;
            double gmax = 0;
            for (int q = 0; q <= M; q++) {
                int idx = start[i] + q;
                double t = (double) q / M;
                la[q] = (float) (lat[idx] / cw);
                ga[q] = (float) g[idx];
                if (wa != null) wa[q] = (float) wfK[idx];
                gmax = Math.max(gmax, g[idx]);
                double legacyC = rn.smLegacyCurvature(slots[i], t);
                ca[q] = (float) (g[idx] * cn[idx] + (1 - g[idx]) * legacyC);
            }
            bySlot.set(slots[i], gmax > 0 ? new Entry(la, ca, ga, wa, sub[i]) : NONE);
        }
    }

    /** RT-R11. Scales y down smoothly where its local amplitude would pass the scan bound, keeping its shape (a hard clip would flatten the
     *  apexes of a wide river's seed, whose amplitude grows with W while the bound does not). The factor is the minimum of {@code .9 ymax / |y|}
     *  over 1.5 half wavelengths, box-smoothed over half of one, so it never exceeds the factor any knot within a half wavelength needs. */
    private static void scaleToBound(double[] y, double[] ku, double[] kw, double ymax) {
        int total = y.length, stride = 6;
        int m = (total + stride - 1) / stride;
        double[] cu = new double[m], raw = new double[m], rad = new double[m];
        for (int c = 0; c < m; c++) {
            int q = Math.min(total - 1, c * stride);
            cu[c] = ku[q];
            raw[c] = Math.min(1, .9 * ymax / Math.max(1e-9, Math.abs(y[q])));
            for (int d = 1; d < stride && q + d < total && c * stride + d < total; d++) raw[c] = Math.min(raw[c], Math.min(1, .9 * ymax / Math.max(1e-9, Math.abs(y[q + d]))));
            rad[c] = Math.max(8, 5.5 * kw[q]);
        }
        double[] mn = new double[m];
        for (int c = 0; c < m; c++) {
            double v = 1;
            for (int k = c; k >= 0 && cu[c] - cu[k] <= 1.5 * rad[c]; k--) v = Math.min(v, raw[k]);
            for (int k = c + 1; k < m && cu[k] - cu[c] <= 1.5 * rad[c]; k++) v = Math.min(v, raw[k]);
            mn[c] = v;
        }
        double[] sc = new double[m];
        for (int c = 0; c < m; c++) {
            double sum = 0; int n = 0;
            for (int k = c; k >= 0 && cu[c] - cu[k] <= .5 * rad[c]; k--) {sum += mn[k]; n++;}
            for (int k = c + 1; k < m && cu[k] - cu[c] <= .5 * rad[c]; k++) {sum += mn[k]; n++;}
            sc[c] = sum / n;
        }
        for (int q = 0; q < total; q++) {
            double f = (double) q / stride;
            int lo = Math.min(m - 1, (int) f), hi = Math.min(m - 1, lo + 1);
            double s = sc[lo] + (sc[hi] - sc[lo]) * (f - lo);
            y[q] *= Math.min(s, Math.min(1, .9 * ymax / Math.max(1e-9, Math.abs(y[q]))));
        }
    }

    /** RT-R11. The width law of the run as a factor on the legacy wetted width at every knot: {@code W(s) / W_k(s)} from the run, 1 at the ends of the
     *  segment (eased over four widths), weighted by the served share {@code g}, never above what keeps the widened half width inside the scan bound
     *  ({@link #WIDEN_BOUND_CELLS} of a cell; a narrowing is always inside). */
    private double[] widthFactors(MeanderGrowthLaw.Result res, double[] ku, double[] kw, double[] g, int total) {
        double[] st = res.station(), rw = res.width();
        double[] wfac = new double[total];
        double len = ku[total - 1];
        double halfMax = WIDEN_BOUND_CELLS * cw;
        int n = st.length;
        for (int q = 0; q < total; q++) {
            double base = Math.max(1.2, kw[q]);
            double wv = n < 2 ? base : interp(st, rw, ku[q]);
            double f = Noise.clamp(wv / base, .6, widenMax);
            double ramp = smooth(Math.min(ku[q], len - ku[q]) / (4 * base));
            f = 1 + (f - 1) * ramp * g[q];
            double fmax = Math.max(1, halfMax / (.5 * base));
            wfac[q] = Math.min(f, fmax);
            if (!clampOn) wfac[q] = f;
            if (!widthLawOn) wfac[q] = 1;
        }
        return wfac;
    }

    /** TEST SEAM (revert proof): false skips the sinuosity gain. */
    static volatile boolean boost = true;
    private static final double TURN_LIMIT = 45;
    /** RT-R11. Per slot, a gain G (at least 1) on the served lateral such that the slot's served path over chord reaches {@code 1 + (K target - 1) x mean admission}
     *  (K target is at least the legacy line's own sinuosity), within the cap. The slot gains are joined linearly between slot centres so the line stays continuous.
     *  Path length grows with the square of the amplitude, so the update is G x sqrt(wanted excess / present excess), four rounds. */
    private void boostSinuosity(double[] lat, double[] kx, double[] kz, double[] tx, double[] tz, double[] ku, double[] kw, int[] start, int[] sub, int[] slots, double[] g, double cap) {
        int n = slots.length, S = RiverNetwork.STEPS, total = lat.length;
        double[] want = new double[n], gain = new double[n], centre = new double[n], ceil = new double[n];
        boolean any = false;
        for (int i = 0; i < n; i++) {
            int a = start[i], b = a + S * sub[i];
            double gm = 0;
            for (int q = a; q <= b; q++) gm += g[q];
            gm /= b - a + 1;
            want[i] = 1 + (target(slots[i]) - 1) * gm;
            gain[i] = 1;
            ceil[i] = 3;
            centre[i] = .5 * (a + b);
            if (want[i] > 1.005) any = true;
        }
        if (!any) return;
        double[] gk = new double[total];
        for (int round = 0; round < 6; round++) {
            gainProfile(gain, centre, gk);
            boolean changed = false;
            for (int i = 0; i < n; i++) {
                if (want[i] <= 1.005) continue;
                int a = start[i], b = a + S * sub[i];
                double len = 0, lx = 0, lz = 0, x0 = 0, z0 = 0;
                for (int q = a; q <= b; q++) {
                    double l = Noise.clamp(lat[q] * gk[q], -cap, cap);
                    double px = kx[q] - l * tz[q], pz = kz[q] + l * tx[q];
                    if (q > a) len += Math.hypot(px - lx, pz - lz); else {x0 = px; z0 = pz;}
                    lx = px; lz = pz;
                }
                double chord = Math.hypot(lx - x0, lz - z0);
                if (chord < 1e-6) continue;
                double have = Math.max(1e-4, len / chord - 1), need = want[i] - 1;
                double ng = Noise.clamp(gain[i] * Math.sqrt(need / have), 1, ceil[i]);
                if (Math.abs(ng - gain[i]) > .005) changed = true;
                gain[i] = ng;
            }
            // the turn limit: the gain never makes a 1 W turn of the slot sharper than TURN_LIMIT (RG-8 gates the p99 at 45 degrees)
            gainProfile(gain, centre, gk);
            double[] qx = new double[total], qz = new double[total];
            for (int q = 0; q < total; q++) {double l = Noise.clamp(lat[q] * gk[q], -cap, cap); qx[q] = kx[q] - l * tz[q]; qz[q] = kz[q] + l * tx[q];}
            for (int i = 0; i < n; i++) {
                int a = start[i], b = a + S * sub[i];
                double worst = 0;
                for (int q = a; q <= b; q++) {
                    double w = Math.max(1.2, kw[q]);
                    int qa = q, qb = q;
                    while (qa > 0 && ku[q] - ku[qa] < w) qa--;
                    while (qb < total - 1 && ku[qb] - ku[q] < w) qb++;
                    if (ku[q] - ku[qa] < .8 * w || ku[qb] - ku[q] < .8 * w) continue;
                    double h0 = Math.atan2(qz[q] - qz[qa], qx[q] - qx[qa]), h1 = Math.atan2(qz[qb] - qz[q], qx[qb] - qx[q]);
                    double d = Math.abs(h1 - h0);
                    if (d > Math.PI) d = 2 * Math.PI - d;
                    worst = Math.max(worst, Math.toDegrees(d));
                }
                if (worst > TURN_LIMIT && gain[i] > 1) {
                    gain[i] = Math.max(1, gain[i] * TURN_LIMIT / worst);
                    ceil[i] = gain[i];
                    changed = true;
                }
            }
            if (!changed) break;
        }
        gainProfile(gain, centre, gk);
        for (int q = 0; q < total; q++) lat[q] *= gk[q];
    }

    private static void gainProfile(double[] gain, double[] centre, double[] gk) {
        int n = gain.length, i = 0;
        for (int q = 0; q < gk.length; q++) {
            while (i + 1 < n && centre[i + 1] <= q) i++;
            if (q <= centre[0] || i + 1 >= n) gk[q] = gain[Math.min(i, n - 1)];
            else gk[q] = gain[i] + (gain[i + 1] - gain[i]) * (q - centre[i]) / (centre[i + 1] - centre[i]);
        }
    }

    private int i0(double[] adm) {
        for (int i = 0; i < adm.length; i++) if (adm[i] > .05) return i;
        return -1;
    }
    private void markNone(int[] slots) {for (int s : slots) bySlot.set(s, NONE);}

    private static double interp(double[] xs, double[] ys, double x) {
        int n = xs.length;
        if (x <= xs[0]) return ys[0];
        if (x >= xs[n - 1]) return ys[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {int mid = (lo + hi) >>> 1; if (xs[mid] <= x) lo = mid; else hi = mid;}
        double f = (x - xs[lo]) / Math.max(1e-12, xs[hi] - xs[lo]);
        return ys[lo] + (ys[hi] - ys[lo]) * f;
    }

    /** The signed offset along each knot's left normal at which the line {@code (nx, nz)} crosses the normal line through the knot. */
    static double[] lateralOffsets(double[] nx, double[] nz, double[] kx, double[] kz, double[] tx, double[] tz) {
        int m = nx.length;
        double[] y = new double[kx.length];
        int ptr = 0;
        for (int k = 0; k < kx.length; k++) {
            while (ptr + 1 < m - 1 && (nx[ptr + 1] - kx[k]) * tx[k] + (nz[ptr + 1] - kz[k]) * tz[k] < 0) ptr++;
            double f0 = (nx[ptr] - kx[k]) * tx[k] + (nz[ptr] - kz[k]) * tz[k];
            double f1 = (nx[ptr + 1] - kx[k]) * tx[k] + (nz[ptr + 1] - kz[k]) * tz[k];
            double s = Math.abs(f1 - f0) < 1e-12 ? 0 : Noise.clamp(-f0 / (f1 - f0), 0, 1);
            double qx = nx[ptr] + (nx[ptr + 1] - nx[ptr]) * s, qz = nz[ptr] + (nz[ptr + 1] - nz[ptr]) * s;
            y[k] = (qx - kx[k]) * -tz[k] + (qz - kz[k]) * tx[k];
        }
        return y;
    }

    // ---------------------------------------------------------------------------------------------------------------- the floor edge

    /** The legacy line's samples with the floor half widths, hashed on a coarse grid, answering L1's {@code floorMargin}. */
    private final class Floor {
        final double[] sx, sz, snx, snz, lleg, fl, fr;
        final double hs;
        final HashMap<Long, int[]> grid = new HashMap<>();
        final int reach;
        Floor(int[] slots, double[] px, double[] pz, double[] u) {
            int S = RiverNetwork.STEPS;
            List<double[]> rows = new ArrayList<>();
            for (int i = 0; i < slots.length; i++) {
                int r = slots[i], cell = rn.smCell(r);
                double wm = 2 * rn.legacyChannelWidth(cell, .5, 0);
                double step = Math.max(2, .5 * wm);
                for (int j = 0; j < S; j++) {
                    int vi = i * S + j;
                    double vx = px[vi + 1] - px[vi], vz = pz[vi + 1] - pz[vi], len = Math.max(1e-9, Math.hypot(vx, vz));
                    int n = Math.max(1, (int) Math.ceil(len / step));
                    for (int q = 0; q < n; q++) {
                        double f = (double) q / n, t = (j + f) / S;
                        double nx = -vz / len, nz = vx / len;
                        double legacy = rn.smLegacyLateral(r, t) * cw;
                        double fL = floors == null ? 1e9 : floors.f(cell, t, 0), fR = floors == null ? 1e9 : floors.f(cell, t, 1);
                        rows.add(new double[]{px[vi] + vx * f, pz[vi] + vz * f, nx, nz, legacy, fL, fR});
                    }
                }
            }
            int n = rows.size();
            sx = new double[n]; sz = new double[n]; snx = new double[n]; snz = new double[n]; lleg = new double[n]; fl = new double[n]; fr = new double[n];
            for (int i = 0; i < n; i++) {
                double[] a = rows.get(i);
                sx[i] = a[0]; sz[i] = a[1]; snx[i] = a[2]; snz[i] = a[3]; lleg[i] = a[4]; fl[i] = a[5]; fr[i] = a[6];
            }
            reach = 2;
            hs = Math.max(8, .75 * (RiverNetwork.MEANDER_CAP * cw + 6));
            HashMap<Long, List<Integer>> tmp = new HashMap<>();
            for (int i = 0; i < n; i++) tmp.computeIfAbsent(key(sx[i], sz[i]), kk -> new ArrayList<>()).add(i);
            for (var e : tmp.entrySet()) {
                int[] a = new int[e.getValue().size()];
                for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
                grid.put(e.getKey(), a);
            }
        }
        long key(double x, double z) {return cellKey((long) Math.floor(x / hs), (long) Math.floor(z / hs));}
        long cellKey(long cx, long cz) {return (cx << 32) ^ ((cz + 0x40000000L) & 0xffffffffL);}
        /** Distance in blocks from the point to the floor edge, positive inside (the offset is taken from the legacy line the tables were measured on). */
        /** The last nearest sample: L1 asks for neighbouring nodes one after the other, so a walk along the path from the last answer finds the
         *  nearest sample in a few steps (a segment is built under its lock by one thread). The hash is the fallback when the walk ends far. */
        private int hint = -1;
        private double d2(int i, double x, double z) {double dx = x - sx[i], dz = z - sz[i]; return dx * dx + dz * dz;}
        double margin(double x, double z) {
            if (floors == null) return Double.POSITIVE_INFINITY;
            int bi = -1;
            double best = Double.POSITIVE_INFINITY;
            if (hint >= 0) {
                int i = hint;
                best = d2(i, x, z);
                for (int guard = 0; guard < 64; guard++) {
                    double up = i + 1 < sx.length ? d2(i + 1, x, z) : Double.POSITIVE_INFINITY, down = i > 0 ? d2(i - 1, x, z) : Double.POSITIVE_INFINITY;
                    if (up < best && up <= down) {i++; best = up;} else if (down < best) {i--; best = down;} else break;
                }
                double near = RiverNetwork.MEANDER_CAP * cw + 6;
                if (best <= near * near) bi = i;
            }
            if (bi < 0) {
                long cx = (long) Math.floor(x / hs), cz = (long) Math.floor(z / hs);
                best = Double.POSITIVE_INFINITY;
                for (int a = -reach; a <= reach; a++) for (int b = -reach; b <= reach; b++) {
                    int[] list = grid.get(cellKey(cx + a, cz + b));
                    if (list == null) continue;
                    for (int i : list) {double d = d2(i, x, z); if (d < best) {best = d; bi = i;}}
                }
            }
            hint = bi;
            if (bi < 0) return 0;
            double off = (x - sx[bi]) * snx[bi] + (z - sz[bi]) * snz[bi] - lleg[bi];
            double f = off >= 0 ? fl[bi] : fr[bi];
            return f - Math.abs(off) - 1;
        }
    }
}
