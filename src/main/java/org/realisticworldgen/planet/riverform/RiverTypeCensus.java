package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * RIVER-TYPES-V2 sections 2.3, 2.4 and 3.5: the pure aggregator behind the river-type census (RT-1). It is fed one
 * {@link Stem} at a time (the planet adapter classifies the stations; nothing here knows a planet) and prints the tables:
 * the share of river length per type with its FORM column and the OLD (revision 2 style) column, the VARIETY BAR rows
 * VB-1 to VB-9 of 2.4, the 3.5 block and the PICKS. Read-only: nothing here is read by generation.
 */
public final class RiverTypeCensus {
    /** Station flag bits of {@link Stem#flags}: meander candidate for the big-river planner (K_t >= 1.3, alluvial >= .25, W > 6) and
     *  whether it has room; the same for small streams (W <= 6, K_s >= 1.3, S < S_c); and whether the small-meander belt fits the scan bound. */
    public static final int CAND_M = 1, ROOM_M = 2, CAND_S = 4, ROOM_S = 8, BELT_FITS = 16;
    /** Binding-input codes of a W <= 6 station, set by the planet adapter in flag bits 5-7 (meander, {@link #WHY_M_SHIFT}) and 8-9
     *  (braid, {@link #WHY_B_SHIFT}); 0 = not recorded. Meander: K_s below 1.3 on loose banks (cohesion < .5), K_s below 1.3 on cohesive
     *  banks, K_s >= 1.3 but S >= S_c, rho below rho_need + 2, or every condition holds (so another rule of the order or the run pass
     *  took the station). Braid: the braid term below .35, the term met but rho below 8, or both met (outranked). */
    public static final int WHY_M_SHIFT = 5, WHY_B_SHIFT = 8;
    public static final int M_KS_LOOSE = 1, M_KS_COHESIVE = 2, M_SLOPE = 3, M_ROOM = 4, M_OUTRANKED = 5;
    public static final int B_TERM = 1, B_ROOM = 2, B_OUTRANKED = 3;
    public static final String[] WHY_M_NAMES = {"", "K_s < 1.3, loose banks (cohesion < .5)", "K_s < 1.3, cohesive banks (cohesion >= .5)",
            "K_s >= 1.3 but S >= S_c (too steep)", "K_s >= 1.3, S < S_c, but rho < rho_need + 2 (no room)", "every meander condition holds, another rule took it"};
    public static final String[] WHY_B_NAMES = {"", "braid term < .35", "braid term >= .35 but rho < 8 (no room)", "braid term >= .35 and rho >= 8, another rule took it"};
    /** The width classes of the WIDTH row (upper bounds in blocks). */
    public static final double[] WIDTH_EDGES = {4, 6, 12, 20};
    public static final String[] WIDTH_NAMES = {"W<=4", "4<W<=6", "6<W<=12", "12<W<=20", "W>20"};
    /** The VARIETY BAR thresholds of 2.4. */
    public static final double VB1_FORMS = 14, VB1_SHARE = .001, VB2_MAX = .40, VB3_MEANDER = .10, VB3B_MEANDER_CONFINED = .15,
            VB4_MEANDER = .05, VB4_BRAID = .005, VB4_ANABRANCH = .003, VB5_MIN_BLOCKS = 333, VB5_W = 25, VB6_STEM = 3000,
            VB6_SHARE = .70, VB7_SHARE = .70, VB7_JACCARD = .5, VB7_DISTANCE = 10_000, VB7_DELTA = .3, VB8_MAX = .05;
    public static final int VB6_FORMS = 4, VB9_TUFA = 3, VB9_GEOTHERMAL = 2, PICKS = 3;

    /**
     * One stem, station by station in downstream order. All arrays have one entry per station.
     *
     * @param type   final type (after the run pass); {@code noHash} the same with the rarity hash {@code u = .5} (VB-8);
     *               {@code old} the revision 2 style per-reach type, for the record
     * @param len    blocks of river each station owns
     * @param W      channel width in blocks
     * @param reach  reach index of the station (for counting reaches)
     * @param bx,bz  block coordinates (for PICKS); {@code face} the cube face
     * @param flags  {@link #CAND_M} .. {@link #BELT_FITS}
     */
    public record Stem(int id, RiverType[] type, RiverType[] noHash, RiverType[] old, double[] len, double[] W, int[] reach,
                       double[] bx, double[] bz, int[] flags, int face, double hard, double arid, double endX, double endZ) {
        public int n() {
            return type.length;
        }
    }

    private static final int TYPES = RiverType.values().length;
    private final String preset;
    private final double sideBlocks;
    private double total, totalW, hashLength, candM, okM, candS, okS, fitsSmall, smallLength;
    private final double[] byType = new double[TYPES], byTypeOld = new double[TYPES], byWidth = new double[WIDTH_NAMES.length];
    private final long[] stations = new long[TYPES];
    private final java.util.Set<Long>[] reachesOf;
    private final double[] smallByType = new double[TYPES];
    private final double[][] typeByWidth = new double[TYPES][WIDTH_NAMES.length];
    private final double[] whyM = new double[WHY_M_NAMES.length], whyB = new double[WHY_B_NAMES.length];
    private final double[][] whyMBy = new double[WHY_M_NAMES.length][TYPES], whyBBy = new double[WHY_B_NAMES.length][TYPES];
    private double asMeander, asBraid;
    private final List<double[]> runs = new ArrayList<>();      // {length, meanW}
    private final List<Double> changesPerKm = new ArrayList<>();
    private final List<StemSummary> summaries = new ArrayList<>();
    private final List<Pick>[] picks;
    private int stemCount;
    private int stemsLong, stemsLongVaried;
    /** RT-R8: the REALISM block (rev 4), fed the same stems. */
    private final RealismBlock realism = new RealismBlock();

    private record StemSummary(int id, int face, double endX, double endZ, double hard, double arid, long formMask, int[] top3) {}

    /** A located example: block coordinates, the run's mean width and a stable score (lowest score wins). */
    public record Pick(double x, double z, double W, long score, int stem) {}

    @SuppressWarnings("unchecked")
    public RiverTypeCensus(String preset, double sideBlocks) {
        this.preset = preset;
        this.sideBlocks = sideBlocks;
        reachesOf = new java.util.Set[TYPES];
        picks = new List[TYPES];
        for (int i = 0; i < TYPES; i++) {
            reachesOf[i] = new java.util.HashSet<>();
            picks[i] = new ArrayList<>();
        }
    }

    // ---- accumulation -----------------------------------------------------------------------------------------------

    public void add(Stem s) {
        int n = s.n();
        if (n == 0) return;
        stemCount++;
        realism.add(s);
        double stemLen = 0;
        double[] formLen = new double[TYPES];
        for (int i = 0; i < n; i++) {
            double l = s.len[i];
            RiverType t = s.type[i];
            stemLen += l;
            total += l;
            byType[t.ordinal()] += l;
            byTypeOld[s.old[i].ordinal()] += l;
            stations[t.ordinal()]++;
            reachesOf[t.ordinal()].add(((long) s.id << 32) | (s.reach[i] & 0xFFFFFFFFL));
            totalW += l * s.W[i];
            byWidth[widthClass(s.W[i])] += l;
            typeByWidth[t.ordinal()][widthClass(s.W[i])] += l;
            if (s.noHash[i] != t) hashLength += l;
            if (s.W[i] <= 6) {
                smallLength += l;
                smallByType[t.ordinal()] += l;
                if ((s.flags[i] & BELT_FITS) != 0) fitsSmall += l;
            }
            int f = s.flags[i];
            if (s.W[i] <= 6) {
                int wm = (f >> WHY_M_SHIFT) & 7, wb = (f >> WHY_B_SHIFT) & 3;
                if (t == RiverType.MEANDERING) asMeander += l;
                else if (wm > 0 && wm < whyM.length) { whyM[wm] += l; whyMBy[wm][t.ordinal()] += l; }
                if (t == RiverType.BRAIDED) asBraid += l;
                else if (wb > 0 && wb < whyB.length) { whyB[wb] += l; whyBBy[wb][t.ordinal()] += l; }
            }
            if ((f & CAND_M) != 0) { candM += l; if ((f & ROOM_M) != 0) okM += l; }
            if ((f & CAND_S) != 0) { candS += l; if ((f & ROOM_S) != 0) okS += l; }
            if (t.countsAsForm(false)) formLen[t.ordinal()] += l;
        }
        // runs along the stem (VB-5) and the picks
        int changes = 0;
        for (RiverTypeRuns.Run r : RiverTypeRuns.runs(s.type)) {
            double rl = 0, wsum = 0;
            for (int i = r.from(); i <= r.to(); i++) { rl += s.len[i]; wsum += s.len[i] * s.W[i]; }
            double mw = rl > 0 ? wsum / rl : s.W[r.from()];
            runs.add(new double[] {rl, mw});
            if (r.from() > 0) changes++;
            int mid = (r.from() + r.to()) >>> 1;
            long score = RiverMath.mix(((long) s.id << 20) ^ (mid * 0x9E3779B97F4A7C15L) ^ r.type().ordinal());
            offerPick(r.type(), new Pick(s.bx[mid], s.bz[mid], s.W[mid], score, s.id));
        }
        if (stemLen >= 1000) changesPerKm.add(changes / (stemLen / 1000));
        long mask = 0;
        for (int t = 0; t < TYPES; t++) if (formLen[t] > 0) mask |= 1L << t;
        if (stemLen >= VB6_STEM) {
            stemsLong++;
            if (Long.bitCount(mask) >= VB6_FORMS) stemsLongVaried++;
        }
        summaries.add(new StemSummary(s.id, s.face, s.endX, s.endZ, s.hard, s.arid, mask, top3(formLen)));
    }

    /** Keeps {@link #PICKS} per type: the lowest-scoring pick with W <= 6 first where one exists, then the lowest scores of the rest. */
    void offerPick(RiverType t, Pick p) {
        List<Pick> list = picks[t.ordinal()];
        list.add(p);
        list.sort(Comparator.comparingLong(Pick::score));
        List<Pick> keep = new ArrayList<>();
        for (Pick q : list) if (q.W() <= 6) { keep.add(q); break; }
        for (Pick q : list) if (keep.size() < PICKS && !keep.contains(q)) keep.add(q);
        keep.sort(Comparator.comparingLong(Pick::score));
        list.clear();
        list.addAll(keep);
    }

    /** The PICKS of a type (RT-R1: public so that the tools can load the real crop of a pick). */
    public List<Pick> picksOf(RiverType t) {
        return List.copyOf(picks[t.ordinal()]);
    }

    private static int[] top3(double[] formLen) {
        Integer[] idx = new Integer[TYPES];
        for (int i = 0; i < TYPES; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> formLen[a] != formLen[b] ? Double.compare(formLen[b], formLen[a]) : Integer.compare(a, b));
        int[] out = new int[3];
        Arrays.fill(out, -1);
        for (int k = 0; k < 3; k++) if (formLen[idx[k]] > 0) out[k] = idx[k];
        return out;
    }

    public static int widthClass(double W) {
        int c = 0;
        while (c < WIDTH_EDGES.length && W > WIDTH_EDGES[c]) c++;
        return c;
    }

    // ---- measures (pure, tested) --------------------------------------------------------------------------------------

    /** The length-weighted median of a list of run lengths: the run length at which half of all river length is in runs at most this long. */
    public static double weightedMedian(double[] runLengths) {
        double[] a = runLengths.clone();
        Arrays.sort(a);
        double total = 0;
        for (double v : a) total += v;
        if (total <= 0) return 0;
        double acc = 0;
        for (double v : a) {
            acc += v;
            if (acc >= total / 2) return v;
        }
        return a[a.length - 1];
    }

    public static double jaccard(int[] a, int[] b) {
        int inter = 0, sizeA = 0, sizeB = 0;
        for (int x : a) if (x >= 0) sizeA++;
        for (int x : b) if (x >= 0) sizeB++;
        for (int x : a) if (x >= 0) for (int y : b) if (x == y) inter++;
        int union = sizeA + sizeB - inter;
        return union == 0 ? 1 : (double) inter / union;
    }

    public double share(RiverType t) {
        return total > 0 ? byType[t.ordinal()] / total : 0;
    }

    public double totalLength() {
        return total;
    }

    public double sharesSum() {
        double s = 0;
        for (double v : byType) s += v;
        return total > 0 ? s / total : 0;
    }

    /** Length-weighted median run length over all runs, blocks (VB-5). */
    public double medianRun() {
        double[] r = new double[runs.size()];
        for (int i = 0; i < r.length; i++) r[i] = runs.get(i)[0];
        return weightedMedian(r);
    }

    public int formsAtLeast(double shareMin) {
        int c = 0;
        for (RiverType t : RiverType.values()) if (t.countsAsForm(false) && share(t) >= shareMin) c++;
        return c;
    }

    public double largestFormShare() {
        double m = 0;
        for (RiverType t : RiverType.values()) m = Math.max(m, share(t));
        return m;
    }

    public double meanWidth() {
        return total > 0 ? totalW / total : 0;
    }

    public double hashShare() {
        return total > 0 ? hashLength / total : 0;
    }

    public long reaches(RiverType t) {
        return reachesOf[t.ordinal()].size();
    }

    /** VB-7 over all stem pairs whose end points lie on one face within 10 km and whose hard or arid differ by 0.3 or more:
     *  {pairs, pairsWhoseTop3Differ}. */
    public long[] neighbourPairs() {
        List<StemSummary> list = summaries;
        double cell = VB7_DISTANCE;
        java.util.Map<Long, List<Integer>> bins = new java.util.HashMap<>();
        for (int i = 0; i < list.size(); i++) {
            StemSummary s = list.get(i);
            long key = bin(s.face, Math.floor(s.endX / cell), Math.floor(s.endZ / cell));
            bins.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
        }
        long pairs = 0, differ = 0;
        for (int i = 0; i < list.size(); i++) {
            StemSummary a = list.get(i);
            long bx = (long) Math.floor(a.endX / cell), bz = (long) Math.floor(a.endZ / cell);
            for (long dx = -1; dx <= 1; dx++) for (long dz = -1; dz <= 1; dz++) {
                List<Integer> near = bins.get(bin(a.face, bx + dx, bz + dz));
                if (near == null) continue;
                for (int j : near) {
                    if (j <= i) continue;
                    StemSummary b = list.get(j);
                    if (Math.hypot(a.endX - b.endX, a.endZ - b.endZ) > VB7_DISTANCE) continue;
                    if (Math.abs(a.hard - b.hard) < VB7_DELTA && Math.abs(a.arid - b.arid) < VB7_DELTA) continue;
                    pairs++;
                    if (jaccard(a.top3, b.top3) <= VB7_JACCARD) differ++;
                }
            }
        }
        return new long[] {pairs, differ};
    }

    private static long bin(int face, double x, double z) {
        return ((long) face << 56) ^ ((long) x << 28) ^ ((long) z & 0xFFFFFFFL);
    }

    private static long bin(int face, long x, long z) {
        return bin(face, (double) x, (double) z);
    }

    private void appendWhy(StringBuilder b, String what, double is, String isName, String[] names, double[] why, double[][] by) {
        b.append(String.format(Locale.ROOT, "  %s: station IS %s %s;%n", what, isName, pct(smallLength > 0 ? is / smallLength : 0)));
        for (int k = 1; k < names.length; k++) {
            b.append(String.format(Locale.ROOT, "    %-62s %9s", names[k], pct(smallLength > 0 ? why[k] / smallLength : 0)));
            if (why[k] > 0) {
                RiverType[] order = RiverType.values().clone();
                final double[] row = by[k];
                Arrays.sort(order, (x, y) -> Double.compare(row[y.ordinal()], row[x.ordinal()]));
                b.append("  became:");
                for (int q = 0; q < 3 && row[order[q].ordinal()] > 0; q++)
                    b.append(String.format(Locale.ROOT, " %s %.0f %%", order[q].name(), 100 * row[order[q].ordinal()] / why[k]));
            }
            b.append('\n');
        }
    }

    // ---- report -------------------------------------------------------------------------------------------------------

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.2f %%", 100 * v);
    }

    private static String pass(boolean ok) {
        return ok ? "PASS" : "MISS";
    }

    private long seed = 847;

    /** RT-4 (W2-A2): the seed the first line of the report prints (default 847, the census seed). */
    public RiverTypeCensus seed(long seed) {
        this.seed = seed;
        return this;
    }

    /** The full census text. {@code preface} lines (GAP, DEPOSIT) come FIRST, then WIDTH, then the rest. */
    public String report(List<String> preface, List<String> coverage) {
        return report(preface, coverage, false);
    }

    /** As {@link #report(List, List)}; {@code floorMode} (VF-0: rho read from the valley floor tables) words the 3.5 block for the floor rules. */
    public String report(List<String> preface, List<String> coverage, boolean floorMode) {
        StringBuilder b = new StringBuilder();
        b.append("RIVER TYPE CENSUS ").append(preset).append(" seed ").append(seed).append(" side ").append((long) sideBlocks).append(" blocks, stems ")
                .append(stemCount).append(", river length ").append(String.format(Locale.ROOT, "%.0f", total)).append(" blocks\n");
        b.append("(every active reach, W >= 2.4; per station after the run pass; classifier alone, today's terrain, no wave-2 producers)\n\n");
        for (String l : preface) b.append(l).append('\n');
        b.append("\nWIDTH share of river length by width class:");
        for (int c = 0; c < WIDTH_NAMES.length; c++) b.append(String.format(Locale.ROOT, "  %s %s", WIDTH_NAMES[c], pct(total > 0 ? byWidth[c] / total : 0)));
        b.append(String.format(Locale.ROOT, "%nWIDTH W<=6 length %s of all; share of it whose small-meander belt fits the scan bound (.18 cell): %s%n",
                pct(total > 0 ? smallLength / total : 0), pct(smallLength > 0 ? fitsSmall / smallLength : 0)));

        b.append("\nTYPE TABLE (2.3). FORM = a distinct form (T4 plane-bed never; T6 only after RT-8). OLD = revision 2 style per reach (approximation, see COVERAGE)\n");
        b.append(String.format(Locale.ROOT, "%-4s %-18s %-5s %9s %9s %9s %8s%n", "T", "type", "FORM", "SHARE", "OLD", "stations", "reaches"));
        double shareSum = 0;
        for (RiverType t : RiverType.values()) {
            double s = share(t), o = total > 0 ? byTypeOld[t.ordinal()] / total : 0;
            shareSum += s;
            b.append(String.format(Locale.ROOT, "T%-3d %-18s %-5s %9s %9s %9d %8d%n", t.t, t.name(), t.countsAsForm(false) ? "yes" : "no",
                    pct(s), pct(o), stations[t.ordinal()], reaches(t)));
        }
        b.append(String.format(Locale.ROOT, "SUM of shares %s%n", pct(shareSum)));
        b.append("note: FROZEN, BEAVER_MEADOW, NATURAL_BRIDGE are modifiers or set by later cards and are never returned by the classifier; modifier FROZEN share is in COVERAGE.\n");

        b.append("\nTYPE x WIDTH CLASS (share of ALL river length; the row sums to the type's SHARE):\n");
        b.append(String.format(Locale.ROOT, "%-18s", "type"));
        for (String n : WIDTH_NAMES) b.append(String.format(Locale.ROOT, " %9s", n));
        b.append('\n');
        for (RiverType t : RiverType.values()) {
            if (byType[t.ordinal()] <= 0) continue;
            b.append(String.format(Locale.ROOT, "%-18s", t.name()));
            for (int c = 0; c < WIDTH_NAMES.length; c++) b.append(String.format(Locale.ROOT, " %9s", pct(total > 0 ? typeByWidth[t.ordinal()][c] / total : 0)));
            b.append('\n');
        }
        b.append("\nBINDING INPUTS of the small-stream bars (VB-3, VB-4; W <= 6 length ").append(String.format(Locale.ROOT, "%.0f", smallLength))
                .append(" blocks = ").append(pct(total > 0 ? smallLength / total : 0)).append(" of all). Shares are of the W <= 6 length. A neutral input (see COVERAGE) is not a rule decision.\n");
        appendWhy(b, "meander", asMeander, "MEANDERING", WHY_M_NAMES, whyM, whyMBy);
        appendWhy(b, "braid", asBraid, "BRAIDED", WHY_B_NAMES, whyB, whyBBy);
        b.append("  forms that took the small-stream length (share of W <= 6 length):");
        for (RiverType t : RiverType.values()) if (smallByType[t.ordinal()] > 0) b.append(String.format(Locale.ROOT, "  %s %s", t.name(), pct(smallLength > 0 ? smallByType[t.ordinal()] / smallLength : 0)));
        b.append('\n');

        b.append("\nVARIETY BLOCK (2.4), ").append(preset).append(", classifier alone (the GAP column of the design):\n");
        int forms = formsAtLeast(VB1_SHARE);
        b.append(String.format(Locale.ROOT, "VB-1  forms each at 0.1 %% of length or more: %d (bar >= 14)  %s%n", forms, pass(forms >= VB1_FORMS)));
        StringBuilder missing = new StringBuilder();
        for (RiverType t : RiverType.values()) if (t.classified && t.countsAsForm(false) && stations[t.ordinal()] == 0) missing.append(' ').append(t.name());
        b.append("VB-1b forms never located (waits on wave-2 producers or the allow-list of RT-4):").append(missing.length() == 0 ? " none" : missing.toString()).append('\n');
        double top = largestFormShare();
        RiverType topType = RiverType.RIFFLE_POOL;
        for (RiverType t : RiverType.values()) if (share(t) == top) topType = t;
        b.append(String.format(Locale.ROOT, "VB-2  largest single form %s %s (bar <= 40 %%)  %s%n", topType.name(), pct(top), pass(top <= VB2_MAX)));
        double m = share(RiverType.MEANDERING), mc = m + share(RiverType.CONFINED_MEANDER);
        b.append(String.format(Locale.ROOT, "VB-3  T9 meandering %s (bar >= 10 %%)  %s%n", pct(m), pass(m >= VB3_MEANDER)));
        b.append(String.format(Locale.ROOT, "VB-3b T9 + T10 %s (bar >= 15 %%)  %s%n", pct(mc), pass(mc >= VB3B_MEANDER_CONFINED)));
        double sm = total > 0 ? smallByType[RiverType.MEANDERING.ordinal()] / total : 0;
        double sb = total > 0 ? smallByType[RiverType.BRAIDED.ordinal()] / total : 0;
        double sa = total > 0 ? (smallByType[RiverType.ANASTOMOSING.ordinal()] + smallByType[RiverType.WANDERING.ordinal()]) / total : 0;
        b.append(String.format(Locale.ROOT, "VB-4  small streams W<=6, share of ALL length: meanders %s (>= 5 %%) %s, braids %s (>= .5 %%) %s, anabranches+wandering %s (>= .3 %%) %s%n",
                pct(sm), pass(sm >= VB4_MEANDER), pct(sb), pass(sb >= VB4_BRAID), pct(sa), pass(sa >= VB4_ANABRANCH)));
        double med = medianRun(), limit = Math.max(VB5_MIN_BLOCKS, VB5_W * meanWidth());
        double[] cpk = changesPerKm.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        double medCpk = cpk.length == 0 ? 0 : cpk[cpk.length / 2];
        b.append(String.format(Locale.ROOT, "VB-5  length-weighted median run %.0f blocks (bar <= max(333, 25 W) = %.0f at mean W %.1f)  %s;  runs %d; median type changes per km over stems >= 1 km: %.2f (lead goal >= 3)%n",
                med, limit, meanWidth(), pass(med <= limit), runs.size(), medCpk));
        double v6 = stemsLong > 0 ? (double) stemsLongVaried / stemsLong : 0;
        b.append(String.format(Locale.ROOT, "VB-6  stems >= 3 km carrying >= 4 distinct forms: %d of %d = %s (bar >= 70 %%)  %s%n", stemsLongVaried, stemsLong, pct(v6), pass(v6 >= VB6_SHARE)));
        long[] np = neighbourPairs();
        double v7 = np[0] > 0 ? (double) np[1] / np[0] : 0;
        b.append(String.format(Locale.ROOT, "VB-7  neighbour stems (ends within 10 km, same face, hard or arid differ >= .3): %d pairs, top-3 form sets differ (Jaccard <= .5) in %d = %s (bar >= 70 %%)  %s%n",
                np[0], np[1], pct(v7), np[0] == 0 ? "NO PAIRS" : pass(v7 >= VB7_SHARE)));
        b.append(String.format(Locale.ROOT, "VB-8  share of length whose form the hash u decided (re-classified with u = .5): %s (bar <= 5 %%)  %s%n", pct(hashShare()), pass(hashShare() <= VB8_MAX)));
        long tufa = reaches(RiverType.TUFA), geo = reaches(RiverType.GEOTHERMAL);
        b.append(String.format(Locale.ROOT, "VB-9  TUFA reaches %d (bar >= 3) %s, GEOTHERMAL reaches %d (bar >= 2) %s%n", tufa, pass(tufa >= VB9_TUFA), geo, pass(geo >= VB9_GEOTHERMAL)));

        b.append(realism.report(preset));

        b.append(floorMode ? "\n3.5 BLOCK (floor mode: rho = (F+ + F-) / W from the valley floor tables of VF-2a/2b, W as in the WIDTH line):\n"
                : "\n3.5 BLOCK (today column, classifier on today's terrain; rho = 2 belt / W):\n");
        b.append(String.format(Locale.ROOT, "ROOM_M  meander candidates (K_t >= 1.3, alluvial >= .25, W > 6) with %s: %s of %.0f blocks of candidate length (bar >= 30 %% MEDIUM/LARGE, wave 3)%n",
                floorMode ? "rho >= rho_need + 2 and neither side stopped on CAP" : "rho >= rho_need + 2", pct(candM > 0 ? okM / candM : 0), candM));
        b.append(String.format(Locale.ROOT, "ROOM_S  small-stream candidates (W <= 6, K_s >= 1.3, S < S_c(W)) with %s: %s of %.0f blocks of candidate length (bar >= 30 %% every preset, RT-25a GO)%n",
                floorMode ? "(rho >= rho_need + 2 OR a side that stopped on REACH) and neither side stopped on CAP" : "rho >= rho_need + 2", pct(candS > 0 ? okS / candS : 0), candS));
        if (floorMode) b.append("STOP, FLOOR_LAND, MERGE, CUT, ISOL, M_fp': printed in the VF-0 ROOM BLOCK at the end of this file (floor mode supersedes the coarse-belt note that reads 'not printed'); RELOAD is not measured here.\n");
        else b.append("STOP, FLOOR_LAND, MERGE, CUT, ISOL, RELOAD, M_fp': not printed before VF-2a / VF-3 (they need the floor tables); M_fp' measured by RRF at 0 / 2.9 / 3.9 % on SMALL / MEDIUM / LARGE, not recomputed here.\n");

        b.append("\nPICKS (block coordinates x z, run mid station; 3 per form: the lowest-scoring W <= 6 one where one exists, then the lowest scores):\n");
        for (RiverType t : RiverType.values()) {
            if (picks[t.ordinal()].isEmpty()) continue;
            b.append(String.format(Locale.ROOT, "  %-18s", t.name()));
            for (Pick p : picks[t.ordinal()]) b.append(String.format(Locale.ROOT, "  (%.0f, %.0f, W %.1f)", p.x(), p.z(), p.W()));
            b.append('\n');
        }
        b.append("\nCOVERAGE (which station inputs are real and which are neutral in this run):\n");
        for (String l : coverage) b.append("  ").append(l).append('\n');
        return b.toString();
    }
}
