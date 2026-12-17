package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * RIVER-TYPES-V2 RT-19 (design 4.1a "Small braids", revision 4): the braid field a BRAIDED reach carries in the sampler. The thread
 * ENVELOPE comes from the station TYPE and the valley floor's room (the plan {@code BraidPlan} stores one half-envelope per station,
 * 0 where the station is not BRAIDED), never from {@code braidStrength} (which is 0 below accumulation 8); the BARS are
 * {@link BarPatternLaw}'s marked point process (lognormal sizes, merged compound bars, perturbed outlines, irregular confluences), laid
 * on that envelope in the reach's channel frame ({@code s} = arc station along the reach in blocks, {@code y} = signed lateral
 * offset from the centreline in blocks). No teardrop lattice, no sine band, no constant envelope.
 *
 * <p>Pure: a function of (seed, reach cell, the reach's station envelopes and length), StrictMath only, so two chunks agree across a
 * seam and a fresh planet equals a reloaded one. The envelope {@link #envelope} is the single definition the sampler's width and
 * this class's pattern both read, so a bar can never stand outside the width the sampler cuts the bed for.
 */
public final class BraidReach {
    /** The pattern grid pitch of the envelope profile, blocks. */
    public static final double DS = 2;
    /** Salts of this class (the law owns 0xB301..0xB30F). */
    static final int SALT_VAR = 0xB901, SALT_CREST = 0xB902;
    /** The along-reach correlation length of the envelope variation, blocks (two octaves). */
    static final double VAR_LEN = 38;
    /** The envelope never falls under this share of its station value, and reaches it where the variation is at its peak. */
    static final double VAR_MIN = .6;
    /** A station value under this half-width (blocks) is not a braided envelope (the law needs a full envelope of 5). */
    public static final double MIN_HALF = .5 * BarPatternLaw.MIN_ENVELOPE;

    private final long seed;
    private final int id;
    private final double length;
    private final float[] stations;
    private final int base;
    private final List<Run> runs;
    private final java.util.function.DoubleUnaryOperator localEnvelope;

    /** One contiguous braided stretch of the reach: the law needs an envelope from its first station to its last, so each run is its own segment. */
    private record Run(double s0, double s1, BarPatternLaw.Pattern pattern, BarPatternLaw.Bar[] bars, double[] reach, double maxReach) {}

    private BraidReach(long seed, int id, double length, float[] stations, int base, List<Run> runs,
                       java.util.function.DoubleUnaryOperator localEnvelope) {
        this.seed = seed;
        this.id = id;
        this.length = length;
        this.stations = stations;
        this.base = base;
        this.runs = runs;
        this.localEnvelope = localEnvelope;
    }

    private static Run run(double s0, double s1, BarPatternLaw.Pattern pattern) {
        List<BarPatternLaw.Bar> sorted = new ArrayList<>(pattern.bars());
        sorted.sort((a, b) -> Double.compare(a.s(), b.s()));
        BarPatternLaw.Bar[] bars = sorted.toArray(new BarPatternLaw.Bar[0]);
        double[] reach = new double[bars.length];
        double m = 0;
        for (int i = 0; i < bars.length; i++) {
            reach[i] = 1.3 * Math.max(bars[i].length(), bars[i].width()) + 3;
            m = Math.max(m, reach[i]);
        }
        return new Run(s0, s1, pattern, bars, reach, m);
    }

    // ---- the envelope ----------------------------------------------------------------------------------------------------

    /** Smooth 1-D value noise in [0, 1] along the reach, two octaves, keyed on the reach. */
    static double variation(long seed, int id, double s) {
        double a = octave(seed, id, s / VAR_LEN, 0), b = octave(seed, id, s / (.43 * VAR_LEN) + 7.3, 1);
        return RiverMath.clamp(.5 + .5 * (.7 * a + .3 * b), 0, 1);
    }

    private static double octave(long seed, int id, double x, int o) {
        double f = StrictMath.floor(x);
        long i = (long) f;
        double u = RiverMath.smooth(x - f);
        double a = 2 * RiverMath.unit(seed, id, i, SALT_VAR + o) - 1, b = 2 * RiverMath.unit(seed, id, i + 1, SALT_VAR + o) - 1;
        return RiverMath.lerp(a, b, u);
    }

    /** The station value of the plan at parameter {@code t} (linear between the 17 stations), before the variation. */
    public static double stationHalf(float[] stations, int base, double t) {
        double x = RiverMath.clamp(t, 0, 1) * 16;
        int k = Math.min(15, (int) x);
        return RiverMath.lerp(stations[base + k], stations[base + k + 1], x - k);
    }

    /**
     * The half-envelope of a braided reach at station {@code s} of a reach {@code length} blocks long: the plan's station value (linear
     * in {@code t}) times a variation in [{@link #VAR_MIN}, 1] with a 38-block correlation length. Zero where the stations are zero,
     * so the envelope tapers over a station spacing at the ends of a braided run. Never above the station value, hence never above
     * the cap the plan was built under.
     */
    public static double envelope(long seed, int id, float[] stations, int base, double length, double s) {
        double st = stationHalf(stations, base, length <= 0 ? 0 : s / length);
        if (st <= 0) return 0;
        return st * RiverMath.lerp(VAR_MIN, 1, variation(seed, id, s));
    }

    // ---- the pattern -----------------------------------------------------------------------------------------------------

    /** Whether any station of the reach slot carries an envelope. */
    public static boolean any(float[] stations, int base) {
        for (int k = 0; k <= 16; k++) if (stations[base + k] >= MIN_HALF) return true;
        return false;
    }

    /** The shortest braided stretch that carries bars, blocks. */
    static final double MIN_RUN = 24;

    /**
     * Builds the bars of one reach. {@code w} is the thread width the bars scale with (the channel's half width), {@code phi} the
     * reach's supply (the braid index target rises with it and with width/depth, {@link BarPatternLaw#braidIndexTarget}). Each
     * contiguous stretch where the envelope is at least {@link #MIN_HALF} is its own segment of the law.
     */
    public static BraidReach build(long seed, int id, float[] stations, int base, double length, double w, double phi) {
        return build(seed, id, stations, base, length, w, phi, Mode.BRAID);
    }

    /**
     * RT-25b. What a reach's field is: braid bars (RT-19), the islands of an ANASTOMOSING reach (2-3 arms, each island the L2 island
     * kind with the dominant branch at 50-70 % of the water, vegetated), or the occasional mid-channel bars of a WANDERING one (a braid
     * pattern with a braid index of 1.5 to 2.3, hashed per run: a main thread with bars that come and go).
     */
    public enum Mode {
        BRAID(BarPatternLaw.Kind.BRAID, 0), ARMS(BarPatternLaw.Kind.ISLANDS, 0xA2B3), WANDER(BarPatternLaw.Kind.BRAID, 0x7A9D);

        final BarPatternLaw.Kind kind;
        final long salt;

        Mode(BarPatternLaw.Kind kind, long salt) {
            this.kind = kind;
            this.salt = salt;
        }
    }

    /** Braid-index targets of an ANASTOMOSING run (they land on 2 to 3 channels per section: the inhibited process places about 0.75 of the target) and of a WANDERING run. */
    static final double ARMS_BI_LO = 2.7, ARMS_BI_HI = 3.7, WANDER_BI_LO = 1.5, WANDER_BI_HI = 2.3;
    static final int SALT_BI = 0xB903;

    /** The braid index (channels per section) a run of {@code mode} aims at. */
    static double biTarget(Mode mode, long seed, int id, int idx, double phi, double widthBlocks) {
        return switch (mode) {
            case BRAID -> BarPatternLaw.braidIndexTarget(RiverMath.clamp(phi, .6, 1), widthBlocks);
            case ARMS -> RiverMath.lerp(ARMS_BI_LO, ARMS_BI_HI, RiverMath.unit(seed, id, idx, SALT_BI));
            case WANDER -> RiverMath.lerp(WANDER_BI_LO, WANDER_BI_HI, RiverMath.unit(seed, id, idx, SALT_BI + 1));
        };
    }

    public static BraidReach build(long seed, int id, float[] stations, int base, double length, double w, double phi, Mode mode) {
        return build(seed,id,stations,base,length,w,phi,mode,null);
    }

    /**
     * A migrated reach supplies the same bounded local envelope that its sampler cuts. Both the
     * pattern grid and the live margin use that function, so islands cannot be sized from a larger
     * hidden pre-migration plan. Null preserves the original envelope and generation arithmetic.
     */
    public static BraidReach build(long seed, int id, float[] stations, int base, double length, double w, double phi, Mode mode,
                                   java.util.function.DoubleUnaryOperator localEnvelope) {
        List<Run> runs = new ArrayList<>();
        if (length >= MIN_RUN && any(stations, base)) {
            int n = (int) StrictMath.floor(length / DS) + 1;
            double[] e = new double[n];
            for (int i = 0; i < n; i++) e[i] = localEnvelope==null
                    ?envelope(seed,id,stations,base,length,i*DS):localEnvelope.applyAsDouble(i*DS);
            int i = 0, idx = 0;
            while (i < n) {
                if (e[i] < MIN_HALF) {
                    i++;
                    continue;
                }
                int j = i;
                while (j + 1 < n && e[j + 1] >= MIN_HALF) j++;
                if ((j - i) * DS >= MIN_RUN) {
                    double[] half = Arrays.copyOfRange(e, i, j + 1);
                    double sum = 0;
                    for (double h : half) sum += h;
                    double wd = RiverMath.clamp(2 * sum / half.length / 1.5, 5, 40);
                    double bi = biTarget(mode, seed, id, idx, phi, wd);
                    var seg = new BarPatternLaw.Segment(seed ^ mode.salt, id * 16 + Math.min(15, idx), mode.kind, Math.max(1, w), DS, half, bi);
                    runs.add(run(i * DS, j * DS, BarPatternLaw.generate(seg)));
                    idx++;
                }
                i = j + 1;
            }
        }
        return new BraidReach(seed, id, length, stations, base, runs,localEnvelope);
    }

    /** The patterns of the braided runs (each in its own frame, {@code s} counted from {@link #runStart}); tests and pictures read them. */
    public List<BarPatternLaw.Pattern> patterns() {
        List<BarPatternLaw.Pattern> out = new ArrayList<>();
        for (Run r : runs) out.add(r.pattern());
        return out;
    }

    public int runCount() {
        return runs.size();
    }

    public double runStart(int i) {
        return runs.get(i).s0();
    }

    public double envelopeAt(double s) {
        return localEnvelope==null?envelope(seed,id,stations,base,length,s):localEnvelope.applyAsDouble(s);
    }

    /**
     * The bar lift (0 to 1) under the column at station {@code s}, signed lateral offset {@code y}: the crest of the bar the column
     * stands on, sloping to its outline, faded to nothing over the outer fifth of the envelope so no bar stands against the margin.
     * Zero outside the envelope and wherever the pattern leaves water.
     */
    public double lift(double s, double y) {
        if (runs.isEmpty()) return 0;
        double e = envelopeAt(s);
        double ay = Math.abs(y);
        if (e < MIN_HALF || ay >= e) return 0;
        int ri = -1;
        for (int q = 0; q < runs.size(); q++) if (s >= runs.get(q).s0() && s <= runs.get(q).s1()) {
            ri = q;
            break;
        }
        if (ri < 0 || runs.get(ri).bars().length == 0) return 0;
        Run run = runs.get(ri);
        double sl = s - run.s0();
        BarPatternLaw.Bar[] bars = run.bars();
        // bars are sorted by s; the first candidate is the first whose reach can include the column
        int lo = 0, hi = bars.length;
        double from = sl - run.maxReach();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (bars[mid].s() < from) lo = mid + 1;
            else hi = mid;
        }
        double best = 0;
        for (int i = lo; i < bars.length; i++) {
            var b = bars[i];
            if (b.s() - sl > run.maxReach()) break;
            if (Math.abs(b.s() - sl) > run.reach()[i] || Math.abs(b.y() - y) > run.reach()[i]) continue;
            double f = run.pattern().fieldOf(b, sl, y);
            if (f <= 0) continue;
            double crest = .72 + .28 * RiverMath.unit(seed, id, b.index() + 4096L * ri, SALT_CREST);
            best = Math.max(best, crest * RiverMath.smooth(f / .35));
        }
        if (best <= 0) return 0;
        return best * (1 - RiverMath.smooth((ay / e - .8) / .16));
    }

    /** The number of separate water runs across the section at station {@code s}, sampled every {@code step} blocks, with the bar rule {@code lift >= gate}. */
    public int threads(double s, double step, double gate) {
        double e = envelopeAt(s);
        if (e < MIN_HALF) return 0;
        int count = 0;
        boolean prevWet = false;
        for (double y = -e + step / 2; y < e; y += step) {
            boolean wet = lift(s, y) < gate;
            if (wet && !prevWet) count++;
            prevWet = wet;
        }
        return count;
    }
}
