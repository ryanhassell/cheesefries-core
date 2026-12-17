package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.List;

/**
 * Design 4.0 L2 (RT-R3, revision 4): bars and islands as a MARKED HARD-CORE POINT PROCESS with heavy-tailed sizes, in place of
 * {@link BarField}'s teardrop lattice, its sine "kept-clear" band and its fixed alternating pitch ({@code BarField.java:47-62, 86-91,
 * 250-262}). Pure, StrictMath, no caller in generation (wave R0 is NEUTRAL: nothing reads this class yet; {@code BarField} is not edited).
 *
 * <p><b>Frame.</b> A {@link Segment} is the channel between two fixed nodes (confluences, knickpoints, wall contacts; a type change is
 * NOT a node, it only varies the inputs along the segment). The law works in the channel frame: {@code s} is the arc length from the
 * upstream node in blocks, {@code y} the signed lateral offset from the centreline in blocks, and the thread ENVELOPE (the room the
 * threads may use, which itself varies in width, 2.5 R5) is given per station as a half-width. A bar's heading is the local flow
 * direction (the {@code s} axis of the frame; a caller bends the frame with its centreline) plus a hashed few degrees.
 *
 * <p><b>Process.</b> Candidates are hashed in a fixed order ({@code unit(seed, segment, k, salt)}), each carrying its own marks, and are
 * accepted by sequential inhibition (a hard core on the SIZE-NORMALISED centre separation, so a big bar keeps a big gap and two
 * lobes may still overlap and MERGE into a compound bar) until the expected count for the braid-index target is reached. Marks
 * (design 4.0 L2; Ashmore 1991, Egozi and Ashmore 2008, Rosatti 2002):
 * <ul>
 * <li>area lognormal, {@code sigma_ln} .9 (p90/p10 = {@code exp(2 x 1.2816 x .9)}, about 10; the design asks 8 or more);</li>
 * <li>length/width lognormal with median 3 and a clamp of 2-5 (unit bars);</li>
 * <li>heading = flow direction + a hashed few degrees; an upstream-blunt asymmetry fraction drawn per bar.</li>
 * </ul>
 *
 * <p><b>Outline.</b> A bar is {@code {max_i (1 - r_i + amp_i fbm_i) > 0}}: the level set of its lobe field PLUS a three-octave fBm
 * of amplitude .25-.4 of its half-width (2.5 R1 (c)); the union of the lobes is what makes overlapping bars one compound bar. The
 * threads are the complement, so confluences and diffluences fall where the bars leave room. The lobe is a KERNEL of the process,
 * never the final shape. A bar that would close the envelope end to end is dropped (never trimmed), the largest first, so a
 * connected thread always exists.
 *
 * <p><b>Alternating bars</b> (plane bed): bar length 3-7 W (lognormal), spacing lognormal with mean 6 W and CV .35, the sides
 * ALTERNATING (that alternation is the physics, Lewin 1976; Ikeda 1984). <b>Islands</b> (anastomosing, wandering): fewer and
 * longer, length/width lognormal median 6 (3-20), vegetated; the branch widths come from a broken-stick split in which the
 * dominant branch takes 50-70 % (Makaske 2001).
 *
 * <p>Calibration (2.5 R4): the sizes, the 8-or-more area ratio, the aspect ratios, the 50-70 % dominant share and the 6 W mean
 * spacing are the design's own figures from the papers above. PROVISIONAL (printed, never gating anything else): the braid-index
 * law {@link #braidIndexTarget} (Ashmore 1991 and Egozi and Ashmore 2008 give BI rising with stream power and width/depth, not a
 * closed formula for these inputs) and the alternating-bar CV .35 (design figure, not confirmed against a table).
 */
public final class BarPatternLaw {
    private BarPatternLaw() {}

    /** What the segment's thread pattern is: braid bars, plane-bed alternating bars, or islands. */
    public enum Kind { BRAID, ALTERNATING, ISLANDS }

    /**
     * The law's constants, one record so a test can make the law REGULAR (replace each draw by its mean) and show a floor failing.
     * Lengths in widths of the envelope or blocks as named.
     */
    public record Options(double sigmaLnArea, double aspectMedian, double aspectSigma, double aspectMin, double aspectMax,
                          double widthOfEnv, double fbmAmpLo, double fbmAmpHi, double headingDeg, double hardCore,
                          double altSpacingW, double altSpacingCv, double altLengthMedianW, double altLengthSigma,
                          double islandAspectMedian, double islandAspectSigma, double islandWidthOfEnv, double domLo,
                          double domHi) {
        public static final Options DEFAULT = new Options(.9, 3, .25, 2, 5, .22, .25, .4, 6, .62,
                6, .35, 4.6, .22, 6, .5, .22, .5, .7);

        /** The regular law: every area, aspect, spacing and amplitude draw replaced by its mean (the revert proof of the tests). */
        public Options regular() {
            return new Options(0, aspectMedian, 0, aspectMedian, aspectMedian, widthOfEnv, .5 * (fbmAmpLo + fbmAmpHi),
                    .5 * (fbmAmpLo + fbmAmpHi), 0, hardCore, altSpacingW, 0, altLengthMedianW, 0, islandAspectMedian, 0,
                    islandWidthOfEnv, .5 * (domLo + domHi), .5 * (domLo + domHi));
        }
    }

    /** The minimum bar width in blocks (a bar narrower than 3 blocks is not a feature at block resolution) and the minimum envelope. */
    public static final double MIN_BAR_BLOCKS = 3, MIN_ENVELOPE = 5;
    public static final int SALT_Z_AREA = 0xB301, SALT_Z_ASPECT = 0xB302, SALT_S = 0xB303, SALT_Y = 0xB304, SALT_HEAD = 0xB305,
            SALT_BLUNT = 0xB306, SALT_AMP = 0xB307, SALT_NOISE = 0xB308, SALT_SIDE = 0xB309, SALT_GAP = 0xB30A, SALT_LEN = 0xB30B,
            SALT_WID = 0xB30C, SALT_DOM = 0xB30D, SALT_DOMSIDE = 0xB30E, SALT_START = 0xB30F, SALT_NORMAL2 = 0x10000;

    /**
     * The segment the law runs on. {@code envHalf[i]} is the half width of the thread envelope at {@code s = i ds}; {@code w} the
     * channel width the bars scale with (the anabranch width); {@code biTarget} the braid index (mean channels per section) wanted.
     */
    public record Segment(long seed, int id, Kind kind, double w, double ds, double[] envHalf, double biTarget) {
        public double length() {
            return (envHalf.length - 1) * ds;
        }

        /** The FULL envelope width at arc station {@code s}, linearly interpolated. */
        public double envFull(double s) {
            double x = RiverMath.clamp(s / ds, 0, envHalf.length - 1);
            int i = Math.min((int) x, envHalf.length - 2);
            return 2 * RiverMath.lerp(envHalf[i], envHalf[i + 1], x - i);
        }

        public double maxHalf() {
            double m = 0;
            for (double h : envHalf) m = Math.max(m, h);
            return m;
        }
    }

    /** One bar or island: centre {@code (s, y)}, {@code length} along flow and {@code width} across, nominal {@code area}, heading (rad) off the flow, upstream-blunt fraction, fBm amplitude. */
    public record Bar(int index, double s, double y, double length, double width, double area, double heading, double blunt,
                      double amp, boolean vegetated) {}

    /** The result: the bars kept, with the segment and options that made them. */
    public record Pattern(Segment seg, Options opt, List<Bar> bars) {
        /** The lobe field of one bar at {@code (s, y)}: above 0 inside its outline; a large negative number beyond reach. */
        public double fieldOf(Bar b, double s, double y) {
            return lobe(seg, b, s, y);
        }

        /** The union field: the maximum over all bars. Above 0 is bar (or island). */
        public double field(double s, double y) {
            double best = -9;
            for (Bar b : bars) best = Math.max(best, lobe(seg, b, s, y));
            return best;
        }

        public boolean isBar(double s, double y) {
            return field(s, y) > 0;
        }

        /** The grid size {@code {stations, lateral cells}} for {@code cell}: column i is {@code s = i cell}, row j is {@code y = -maxHalf + j cell}. */
        public int[] grid(double cell) {
            return new int[] {(int) StrictMath.floor(seg.length() / cell) + 1, (int) StrictMath.floor(2 * seg.maxHalf() / cell) + 1};
        }

        /** Bar cells: {@code mask[i][j]} is true where a bar stands (envelope or not; callers clip with {@link #inEnvelope}). */
        public boolean[][] mask(double cell) {
            int[] g = grid(cell);
            boolean[][] m = new boolean[g[0]][g[1]];
            double ymax = seg.maxHalf();
            for (Bar b : bars) {
                double r = 1.7 * Math.max(b.length(), b.width());
                int i0 = Math.max(0, (int) StrictMath.floor((b.s() - r) / cell)), i1 = Math.min(g[0] - 1, (int) StrictMath.ceil((b.s() + r) / cell));
                int j0 = Math.max(0, (int) StrictMath.floor((b.y() + ymax - r) / cell)), j1 = Math.min(g[1] - 1, (int) StrictMath.ceil((b.y() + ymax + r) / cell));
                for (int i = i0; i <= i1; i++) for (int j = j0; j <= j1; j++)
                    if (!m[i][j] && lobe(seg, b, i * cell, -ymax + j * cell) > 0) m[i][j] = true;
            }
            return m;
        }

        public boolean inEnvelope(double cell, int i, int j) {
            return Math.abs(-seg.maxHalf() + j * cell) <= .5 * seg.envFull(i * cell);
        }

        /** Water cells: inside the envelope and not a bar. */
        public boolean[][] wet(double cell) {
            boolean[][] m = mask(cell);
            for (int i = 0; i < m.length; i++) for (int j = 0; j < m[i].length; j++) m[i][j] = !m[i][j] && inEnvelope(cell, i, j);
            return m;
        }
    }

    // ---- the lobe field ------------------------------------------------------------------------------------------------------

    private static double smooth(double t) {
        return RiverMath.smooth(t);
    }

    private static double vnoise(long key, double x, double y) {
        int ix = (int) StrictMath.floor(x), iy = (int) StrictMath.floor(y);
        double fx = smooth(x - ix), fy = smooth(y - iy);
        double a = RiverMath.unit(key, ix, iy, 0x77), b = RiverMath.unit(key, ix + 1, iy, 0x77);
        double c = RiverMath.unit(key, ix, iy + 1, 0x77), d = RiverMath.unit(key, ix + 1, iy + 1, 0x77);
        return RiverMath.lerp(RiverMath.lerp(a, b, fx), RiverMath.lerp(c, d, fx), fy);
    }

    /** Three octaves of value noise, scaled so that its peaks are about +-1 and clamped to +-1.2. */
    static double fbm(long key, double x, double y, double lam) {
        double sum = 0, amp = .55, norm = 0, l = lam;
        for (int o = 0; o < 3; o++) {
            sum += amp * (2 * vnoise(key + 0x1000L * o, x / l, y / l) - 1);
            norm += amp;
            amp *= .5;
            l *= .5;
        }
        return RiverMath.clamp(sum / (.55 * norm), -1.2, 1.2);
    }

    private static long barKey(Segment seg, Bar b) {
        return seg.seed() + RiverMath.mix(seg.id() * 4099L + b.index() + SALT_NOISE);
    }

    /**
     * {@code 1 - r + amp fbm} of one bar, with {@code r} the normalised distance in the bar's own frame (rotated by its heading;
     * the upstream half shorter than the downstream half, and the downstream half tapering to a tail). Beyond {@code r = 1.7}
     * it is -9 (the noise amplitude is at most .48, so the outline can never reach there).
     */
    static double lobe(Segment seg, Bar b, double s, double y) {
        double dx = s - b.s(), dy = y - b.y();
        double ch = StrictMath.cos(b.heading()), sh = StrictMath.sin(b.heading());
        double u = dx * ch + dy * sh, v = -dx * sh + dy * ch;
        double lu = Math.max(1e-6, .5 * b.length() * 2 * b.blunt()), ld = Math.max(1e-6, .5 * b.length() * 2 * (1 - b.blunt()));
        double hw = .5 * b.width();
        double taper = u > 0 ? Math.max(.35, 1 - .5 * u / ld) : 1;
        double r = StrictMath.sqrt(sq(u / (u < 0 ? lu : ld)) + sq(v / (hw * taper)));
        if (r >= 1.7) return -9;
        double lam = Math.max(2, hw);
        return 1 - r + b.amp() * fbm(barKey(seg, b), s, y, lam);
    }

    private static double sq(double x) {
        return x * x;
    }

    // ---- marks ---------------------------------------------------------------------------------------------------------------

    /** A standard normal draw from two hashes (Box-Muller; StrictMath). */
    static double normal(long seed, long a, long b, int salt) {
        double u1 = Math.max(1e-12, RiverMath.unit(seed, a, b, salt)), u2 = RiverMath.unit(seed, a, b, salt + SALT_NORMAL2);
        return StrictMath.sqrt(-2 * StrictMath.log(u1)) * StrictMath.cos(2 * StrictMath.PI * u2);
    }

    /**
     * The braid index (mean channels per cross-section) the process aims at, from the braiding strength {@code phi} in [0, 1] and
     * width/depth. PROVISIONAL: Ashmore 1991 and Egozi and Ashmore 2008 report BI rising with stream power and with width/depth
     * (2-5, to 8-15 on big rivers) but no closed form for these two inputs; this is the monotone map used here (phi .7 and W/D 12
     * give 2.7). The census prints the measured BI, and the tests gate only the design's floors on it.
     */
    public static double braidIndexTarget(double phi, double widthOverDepth) {
        return 1 + RiverMath.clamp(phi, 0, 1) * (1 + .12 * RiverMath.clamp(widthOverDepth, 5, 40));
    }

    /**
     * The broken-stick branch split of design L2 (Makaske 2001): {@code n} branch shares summing to 1, the dominant one drawn in
     * {@code [domLo, domHi]} and the rest a broken stick (uniform cuts) of what is left. The dominant share comes first.
     */
    public static double[] branchShares(long seed, int id, int n, double domLo, double domHi) {
        double[] out = new double[Math.max(1, n)];
        if (n <= 1) {
            out[0] = 1;
            return out;
        }
        double dom = RiverMath.lerp(domLo, domHi, RiverMath.unit(seed, id, n, SALT_DOM));
        out[0] = dom;
        double[] cuts = new double[n - 2];
        for (int i = 0; i < cuts.length; i++) cuts[i] = RiverMath.unit(seed, id, i + 100L * n, SALT_DOM + 1);
        java.util.Arrays.sort(cuts);
        double prev = 0;
        for (int i = 0; i < n - 1; i++) {
            double c = i < cuts.length ? cuts[i] : 1;
            out[i + 1] = (1 - dom) * (c - prev);
            prev = c;
        }
        return out;
    }

    // ---- generation ----------------------------------------------------------------------------------------------------------

    /** Runs the law on a segment with {@link Options#DEFAULT}. */
    public static Pattern generate(Segment seg) {
        return generate(seg, Options.DEFAULT);
    }

    public static Pattern generate(Segment seg, Options opt) {
        List<Bar> bars = seg.kind() == Kind.ALTERNATING ? alternating(seg, opt) : pointProcess(seg, opt);
        return ensureThread(new Pattern(seg, opt, bars));
    }

    private static double headingOf(Segment seg, int k, Options opt) {
        return RiverMath.clamp(normal(seg.seed(), seg.id(), k, SALT_HEAD) * .5 * opt.headingDeg(), -opt.headingDeg(), opt.headingDeg()) * StrictMath.PI / 180;
    }

    private static List<Bar> pointProcess(Segment seg, Options opt) {
        double len = seg.length();
        boolean islands = seg.kind() == Kind.ISLANDS;
        double bi = Math.max(1, seg.biTarget());
        double eMean = 0;
        for (double h : seg.envHalf()) eMean += 2 * h;
        eMean /= seg.envHalf().length;
        if (eMean < MIN_ENVELOPE || bi <= 1) return new ArrayList<>();
        double bNom = Math.max(MIN_BAR_BLOCKS, (islands ? opt.islandWidthOfEnv() : opt.widthOfEnv()) * eMean);
        double lNom = bNom * (islands ? opt.islandAspectMedian() : opt.aspectMedian());
        int m = (int) RiverMath.clamp(StrictMath.ceil(8 * (bi - 1) * len / lNom), 12, 6000);
        List<Bar> cand = new ArrayList<>();
        double sumLen = 0;
        for (int k = 0; k < m; k++) {
            double s0 = RiverMath.unit(seg.seed(), seg.id(), k, SALT_S) * len;
            double e0 = seg.envFull(s0);
            if (e0 < MIN_ENVELOPE) continue;
            double z1 = normal(seg.seed(), seg.id(), k, SALT_Z_AREA), z2 = normal(seg.seed(), seg.id(), k, SALT_Z_ASPECT);
            double width, length;
            if (islands) {
                double rho = RiverMath.clamp(opt.islandAspectMedian() * StrictMath.exp(opt.islandAspectSigma() * z2), 3, 20);
                width = RiverMath.clamp(opt.islandWidthOfEnv() * e0 * StrictMath.exp(.35 * z1 * (opt.sigmaLnArea() > 0 ? 1 : 0)), MIN_BAR_BLOCKS, Math.max(MIN_BAR_BLOCKS, .45 * e0));
                length = Math.min(rho * width, .5 * len);
            } else {
                double bMed = Math.max(MIN_BAR_BLOCKS, opt.widthOfEnv() * e0);
                double aMed = opt.aspectMedian() * bMed * bMed;
                double area = aMed * StrictMath.exp(opt.sigmaLnArea() * z1);
                double rho = RiverMath.clamp(opt.aspectMedian() * StrictMath.exp(opt.aspectSigma() * z2), opt.aspectMin(), opt.aspectMax());
                width = RiverMath.clamp(StrictMath.sqrt(area / rho), MIN_BAR_BLOCKS, Math.max(MIN_BAR_BLOCKS, .6 * e0));
                length = Math.min(width * rho, .45 * len);
            }
            if (length < 1.5 * width * .5 || length > len * .55) continue;
            double s = RiverMath.clamp(s0, .55 * length, len - .55 * length);
            if (len < 1.1 * length) continue;
            double e = seg.envFull(s);
            if (e < MIN_ENVELOPE) continue;
            double y;
            if (islands) {
                double[] sh = branchShares(seg.seed(), k, 2, opt.domLo(), opt.domHi());
                double side = RiverMath.unit(seg.seed(), seg.id(), k, SALT_DOMSIDE) < .5 ? -1 : 1;
                // the dominant branch (share sh[0] of the water) lies on `side`; the island is pushed to the minor side
                double dom = sh[0] * Math.max(0, e - width);
                y = side * (.5 * e - dom - .5 * width);
            } else {
                double room = .5 * e - .35 * width;
                y = room <= 0 ? 0 : (2 * RiverMath.unit(seg.seed(), seg.id(), k, SALT_Y) - 1) * room;
            }
            double amp = RiverMath.lerp(opt.fbmAmpLo(), opt.fbmAmpHi(), RiverMath.unit(seg.seed(), seg.id(), k, SALT_AMP));
            double blunt = RiverMath.lerp(.28, .45, RiverMath.unit(seg.seed(), seg.id(), k, SALT_BLUNT));
            cand.add(new Bar(k, s, y, length, width, length * width, headingOf(seg, k, opt), blunt, amp, islands));
            sumLen += length;
        }
        if (cand.isEmpty()) return cand;
        int target = Math.max(1, (int) StrictMath.round((bi - 1) * len / (sumLen / cand.size())));
        List<Bar> kept = new ArrayList<>();
        for (Bar c : cand) {
            if (kept.size() >= target) break;
            boolean ok = true;
            for (Bar a : kept) {
                double du = (c.s() - a.s()) / (.5 * (c.length() + a.length())), dv = (c.y() - a.y()) / (.5 * (c.width() + a.width()));
                if (du * du + dv * dv < opt.hardCore() * opt.hardCore()) {
                    ok = false;
                    break;
                }
            }
            if (ok) kept.add(c);
        }
        return kept;
    }

    private static List<Bar> alternating(Segment seg, Options opt) {
        double len = seg.length(), w = seg.w();
        List<Bar> out = new ArrayList<>();
        double cv = opt.altSpacingCv();
        double sig = StrictMath.sqrt(StrictMath.log(1 + cv * cv));
        double mu = StrictMath.log(opt.altSpacingW() * w) - .5 * sig * sig;
        double s = RiverMath.unit(seg.seed(), seg.id(), 0, SALT_START) * opt.altSpacingW() * w;
        double side = RiverMath.unit(seg.seed(), seg.id(), 0, SALT_SIDE) < .5 ? -1 : 1;
        for (int k = 0; s < len && k < 4000; k++) {
            double e = seg.envFull(s);
            double zl = normal(seg.seed(), seg.id(), k, SALT_LEN), zw = normal(seg.seed(), seg.id(), k, SALT_WID);
            double lenW = RiverMath.clamp(opt.altLengthMedianW() * StrictMath.exp(opt.altLengthSigma() * zl), 3, 7);
            double length = lenW * w;
            if (e >= MIN_ENVELOPE) {
                // at most .4 of the envelope, so two bars overlapping in s from opposite banks still leave a thread
                double cap = .4 * e;
                double width = RiverMath.clamp(.33 * e * StrictMath.exp(.25 * zw * (opt.altLengthSigma() > 0 ? 1 : 0)), Math.min(MIN_BAR_BLOCKS, cap), cap);
                double y = side * (.5 * e - .4 * width);
                double amp = RiverMath.lerp(opt.fbmAmpLo(), opt.fbmAmpHi(), RiverMath.unit(seg.seed(), seg.id(), k, SALT_AMP));
                double blunt = RiverMath.lerp(.28, .45, RiverMath.unit(seg.seed(), seg.id(), k, SALT_BLUNT));
                out.add(new Bar(k, s, y, length, width, length * width, headingOf(seg, k, opt), blunt, amp, false));
                side = -side;
            }
            double zg = normal(seg.seed(), seg.id(), k, SALT_GAP);
            s += RiverMath.clamp(StrictMath.exp(mu + sig * zg), 2.2 * w, 14 * w);
        }
        return out;
    }

    /** After a bar is dropped the sides alternate again (the alternation is the physics), keeping each bar's distance from the centreline. */
    private static void realternate(List<Bar> bars) {
        if (bars.isEmpty()) return;
        double side = bars.get(0).y() < 0 ? -1 : 1;
        for (int i = 0; i < bars.size(); i++) {
            Bar b = bars.get(i);
            bars.set(i, new Bar(b.index(), b.s(), side * Math.abs(b.y()), b.length(), b.width(), b.area(), b.heading(), b.blunt(), b.amp(), b.vegetated()));
            side = -side;
        }
    }

    // ---- the thread guarantee ------------------------------------------------------------------------------------------------

    /**
     * Flood the water cells (4-connected) from every wet cell of the first station; returns -1 when the last station is reached,
     * else the last station index the flood reached (or -1 stations reached: {@code Integer.MIN_VALUE}).
     */
    static int floodStop(boolean[][] wet) {
        int ns = wet.length, ny = wet[0].length;
        boolean[][] seen = new boolean[ns][ny];
        int[] stack = new int[ns * ny];
        int sp = 0, reach = Integer.MIN_VALUE;
        for (int j = 0; j < ny; j++) if (wet[0][j]) {
            seen[0][j] = true;
            stack[sp++] = j;
            reach = 0;
        }
        while (sp > 0) {
            int cur = stack[--sp], i = cur / ny, j = cur % ny;
            reach = Math.max(reach, i);
            if (i == ns - 1) return -1;
            int[][] nb = {{i + 1, j}, {i - 1, j}, {i, j + 1}, {i, j - 1}};
            for (int[] n : nb) {
                if (n[0] < 0 || n[0] >= ns || n[1] < 0 || n[1] >= ny || seen[n[0]][n[1]] || !wet[n[0]][n[1]]) continue;
                seen[n[0]][n[1]] = true;
                stack[sp++] = n[0] * ny + n[1];
            }
        }
        return reach;
    }

    /** Whether a connected water thread runs from the first station to the last (1-block grid). */
    public static boolean hasThread(Pattern p) {
        return floodStop(p.wet(1)) == -1;
    }

    private static Pattern ensureThread(Pattern p) {
        List<Bar> bars = new ArrayList<>(p.bars());
        for (int it = 0; it <= p.bars().size(); it++) {
            Pattern q = new Pattern(p.seg(), p.opt(), bars);
            boolean[][] wet = q.wet(1);
            if (wet.length < 2 || wet[0].length < 1) return q;
            int stop = floodStop(wet);
            if (stop == -1 || bars.isEmpty()) return q;
            int col = stop == Integer.MIN_VALUE ? 0 : Math.min(wet.length - 1, stop + 1);
            int pick = -1;
            double bestScore = -1;
            double ymax = q.seg().maxHalf();
            for (int bi = 0; bi < bars.size(); bi++) {
                Bar b = bars.get(bi);
                int hits = 0;
                for (int j = 0; j < wet[col].length; j++) if (q.inEnvelope(1, col, j) && lobe(q.seg(), b, col, -ymax + j) > 0) hits++;
                double score = hits > 0 ? 1e6 * hits + b.area() : -Math.abs(b.s() - col);
                if (pick < 0 || score > bestScore) {
                    pick = bi;
                    bestScore = score;
                }
            }
            bars.remove(pick);
            if (p.seg().kind() == Kind.ALTERNATING) realternate(bars);
        }
        return new Pattern(p.seg(), p.opt(), bars);
    }

    // ---- measures shared by the tests and the picture tool (RiverShapeMetrics, RT-R0, will own the final copies) ----------------

    /** The number of separate water runs across the envelope at station column {@code i}. */
    public static int wetRuns(boolean[][] wet, int i) {
        int runs = 0;
        boolean prev = false;
        for (int j = 0; j < wet[i].length; j++) {
            if (wet[i][j] && !prev) runs++;
            prev = wet[i][j];
        }
        return runs;
    }

    /** The areas (cells) of the 4-connected components of {@code cells}, restricted to cells where {@code only} is true when it is not null. */
    public static List<Integer> componentAreas(boolean[][] cells, boolean[][] only) {
        int ns = cells.length, ny = cells[0].length;
        boolean[][] seen = new boolean[ns][ny];
        List<Integer> areas = new ArrayList<>();
        int[] stack = new int[ns * ny];
        for (int i0 = 0; i0 < ns; i0++) for (int j0 = 0; j0 < ny; j0++) {
            if (seen[i0][j0] || !cells[i0][j0] || (only != null && !only[i0][j0])) continue;
            int sp = 0, n = 0;
            seen[i0][j0] = true;
            stack[sp++] = i0 * ny + j0;
            while (sp > 0) {
                int cur = stack[--sp], i = cur / ny, j = cur % ny;
                n++;
                int[][] nb = {{i + 1, j}, {i - 1, j}, {i, j + 1}, {i, j - 1}};
                for (int[] nn : nb) {
                    if (nn[0] < 0 || nn[0] >= ns || nn[1] < 0 || nn[1] >= ny || seen[nn[0]][nn[1]] || !cells[nn[0]][nn[1]]) continue;
                    if (only != null && !only[nn[0]][nn[1]]) continue;
                    seen[nn[0]][nn[1]] = true;
                    stack[sp++] = nn[0] * ny + nn[1];
                }
            }
            areas.add(n);
        }
        return areas;
    }
}
