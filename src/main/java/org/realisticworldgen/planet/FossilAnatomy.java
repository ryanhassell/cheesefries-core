package org.realisticworldgen.planet;

import java.util.*;

public final class FossilAnatomy {
    private FossilAnatomy() {}

    /** The most bone cells one body may have: the deposit layer lays the whole set. */
    public static final int MAX_CELLS = 5000;
    /** The most cells one grid axis may have (horizontal), and the vertical one. */
    public static final int MAX_HORIZONTAL = 80, MAX_VERTICAL = 16;

    /** The creatures, with the design's length range (developed head to tail tip, blocks) and vertebra count range. */
    public enum Creature {
        BASILOSAURID(15, 18, 64, 76), BALEEN_WHALE(18, 24, 52, 64), TITANOSAUR(26, 34, 55, 72),
        ICHTHYOSAUR(14, 21, 80, 100), MOSASAUR(12, 16, 105, 135);
        public final double minLength, maxLength;
        public final int minVertebrae, maxVertebrae;
        Creature(double minLength, double maxLength, int minVertebrae, int maxVertebrae) {
            this.minLength = minLength; this.maxLength = maxLength; this.minVertebrae = minVertebrae; this.maxVertebrae = maxVertebrae;
        }
    }

    /** What a bone cell is part of. The skull, the orbit rings and the vertebrae are never lost to taphonomy. */
    public enum Part {NONE, SKULL, JAW, ORBIT, VERTEBRA, PROCESS, RIB, LIMB, GIRDLE, FLUKE}

    public enum State {PRESENT, DISPLACED, MISSING}

    /** One named bone (or run of bones sharing a name): its part, its side (-1 / +1, 0 on the midline), its fate and the cells it owns. */
    public record Bone(String tag, Part part, int side, State state, int cells) {}

    /** A finished skeleton in its body-local grid. */
    public static final class Body {
        public final Creature creature;
        public final long seed;
        /** Developed length head to tail tip in blocks (what the design's table is about). */
        public final double length;
        /** Logical vertebra count, and the cervical share of it (sauropod only; 0 elsewhere). */
        public final int vertebrae, cervical;
        public final int nx, ny, nz;
        /** Heading of the body x axis in the horizontal (x, z) grid plane, radians. */
        public final double yaw;
        public final List<Bone> bones;
        /** Share of the non-protected bones that taphonomy touched, and of the bones that are gone altogether. */
        public final double affectedShare, missingShare;
        private final byte[] part, axis;
        private final short[] owner;
        private final int cells;

        Body(Creature creature, long seed, double length, int vertebrae, int cervical, int nx, int ny, int nz, double yaw, List<Bone> bones,
             double affectedShare, double missingShare, byte[] part, byte[] axis, short[] owner, int cells) {
            this.creature = creature; this.seed = seed; this.length = length; this.vertebrae = vertebrae; this.cervical = cervical;
            this.nx = nx; this.ny = ny; this.nz = nz; this.yaw = yaw; this.bones = List.copyOf(bones);
            this.affectedShare = affectedShare; this.missingShare = missingShare;
            this.part = part; this.axis = axis; this.owner = owner; this.cells = cells;
        }
        private int idx(int x, int y, int z) {return (x * ny + y) * nz + z;}
        public boolean inside(int x, int y, int z) {return x >= 0 && y >= 0 && z >= 0 && x < nx && y < ny && z < nz;}
        public boolean isBone(int x, int y, int z) {return inside(x, y, z) && part[idx(x, y, z)] != 0;}
        public Part part(int x, int y, int z) {return inside(x, y, z) ? Part.values()[part[idx(x, y, z)]] : Part.NONE;}
        /** The grid axis (0 x, 1 y, 2 z) the bone at this cell runs along: the block axis of its bone_block. */
        public int axis(int x, int y, int z) {return axis[idx(x, y, z)];}
        /** Index into {@link #bones} of the bone owning this cell, or -1. */
        public int boneIndex(int x, int y, int z) {return inside(x, y, z) ? owner[idx(x, y, z)] - 1 : -1;}
        public int boneCells() {return cells;}
        /** Cells from the lowest to the highest bone cell on the vertical axis. */
        public int verticalExtent() {
            int lo = Integer.MAX_VALUE, hi = -1;
            for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++)
                if (part[idx(x, y, z)] != 0) {lo = Math.min(lo, y); hi = Math.max(hi, y);}
            return hi < 0 ? 0 : hi - lo + 1;
        }
        /** The longest horizontal span of the bone cells along the heading or across it, in blocks. */
        public double horizontalSpan() {
            double c = Math.cos(yaw), s = Math.sin(yaw), a0 = 1e9, a1 = -1e9, b0 = 1e9, b1 = -1e9;
            for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++)
                if (part[idx(x, y, z)] != 0) {
                    double u = (x + .5) * c + (z + .5) * s, v = -(x + .5) * s + (z + .5) * c;
                    a0 = Math.min(a0, u); a1 = Math.max(a1, u); b0 = Math.min(b0, v); b1 = Math.max(b1, v);
                }
            return cells == 0 ? 0 : Math.max(a1 - a0, b1 - b0) + 1;
        }
        public int count(Part p, int side, boolean presentOnly) {
            int n = 0;
            for (var b : bones) if (b.part() == p && (side == 0 || b.side() == side) && (!presentOnly || b.state() != State.MISSING)) n++;
            return n;
        }
    }

    // ------------------------------------------------------------------ hashing (stable, no static state)
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31);
    }
    static double u(long seed, long salt) {
        return (mix(seed * 0x9E3779B97F4A7C15L + salt * 0xD1B54A32D192ED03L + 0x632BE59BD9B4E019L) >>> 11) * 0x1.0p-53;
    }
    private static long strHash(String t) {long h = 1125899906842597L; for (int i = 0; i < t.length(); i++) h = 31 * h + t.charAt(i); return h;}

    // ------------------------------------------------------------------ weathering (design 6.3): depth is the deposit layer's
    /** Share of bone cells kept at a depth below the sampled ground: under 3 blocks 40%, 3 to 8 70%, deeper all, so canyon rims are
     *  fragments and cave walls and deep walls are nearly complete. */
    public static double keepShare(int depth) {return depth < 3 ? 0.40 : depth < 8 ? 0.70 : 1.0;}
    /** Whether the cell at body-local (x, y, z) survives at this depth: a patchy 2x2x2 clump hash, so fragments are chunks, not dust. */
    public static boolean keep(int depth, int x, int y, int z, long seed) {
        long h = mix(mix((x >> 1) * 73856093L ^ (y >> 1) * 19349663L ^ (z >> 1) * 83492791L) ^ seed * 2654435761L);
        return (h >>> 11) * 0x1.0p-53 < keepShare(depth);
    }

    // ------------------------------------------------------------------ primitives and the skeleton builder (body frame, metres)
    private static final class Prim {
        final boolean cap; final String tag; final Part part; final int side; final double loss;
        double[] a, b, c, r; double r0, r1;
        Prim(boolean cap, String tag, Part part, int side, double loss) {this.cap = cap; this.tag = tag; this.part = part; this.side = side; this.loss = loss;}
        Prim copy() {
            var p = new Prim(cap, tag, part, side, loss);
            p.a = a == null ? null : a.clone(); p.b = b == null ? null : b.clone(); p.c = c == null ? null : c.clone(); p.r = r == null ? null : r.clone();
            p.r0 = r0; p.r1 = r1; return p;
        }
        void move(double dx, double dy, double dz) {
            for (var v : new double[][]{a, b, c}) if (v != null) {v[0] += dx; v[1] += dy; v[2] += dz;}
        }
        void scale(double s, double flat) {
            for (var v : new double[][]{a, b, c}) if (v != null) {v[0] *= s; v[1] *= s; v[2] *= s * flat;}
            r0 *= s; r1 *= s;
            if (r != null) {r[0] *= s; r[1] *= s; r[2] *= s * flat;}
        }
    }
    private static double[] p(double x, double y, double z) {return new double[]{x, y, z};}

    private static Part partOf(String t) {
        if (t.startsWith("skull")) return Part.SKULL;
        if (t.startsWith("jaw")) return Part.JAW;
        if (t.startsWith("orbit")) return Part.ORBIT;
        if (t.length() > 1 && t.charAt(0) == 'v' && Character.isDigit(t.charAt(1))) return Part.VERTEBRA;
        if (t.startsWith("ns") || t.startsWith("dns") || t.startsWith("crib") || t.startsWith("carch") || t.startsWith("hv") || t.startsWith("chev")) return Part.PROCESS;
        if (t.startsWith("rib") || t.startsWith("gast")) return Part.RIB;
        if (t.startsWith("fluke")) return Part.FLUKE;
        if (t.startsWith("sacrum") || t.startsWith("ilium") || t.startsWith("pelvis") || t.startsWith("scap")) return Part.GIRDLE;
        return Part.LIMB;
    }
    private static boolean protectedPart(Part x) {return x == Part.SKULL || x == Part.ORBIT || x == Part.VERTEBRA;}

    /** Accumulates a skeleton's primitives, its centreline (head to tail tip) and its vertebra counts. */
    private static final class Sk {
        final List<Prim> prims = new ArrayList<>();
        final List<double[]> centre = new ArrayList<>();
        int vertebrae, cervical, side;
        final long seed;
        Sk(long seed) {this.seed = seed;}
        void cap(double[] a, double[] b, double r0, double r1, String tag, double loss) {
            var q = new Prim(true, tag, partOf(tag), side, loss); q.a = a; q.b = b; q.r0 = r0; q.r1 = r1; prims.add(q);
        }
        void ell(double[] c, double[] r, String tag, double loss) {
            var q = new Prim(false, tag, partOf(tag), side, loss); q.c = c; q.r = r; prims.add(q);
        }
        /** A bone drawn as a chain of capsules through the points, radius tapering r0 to r1; one tag per {@code every} segments. */
        void chain(List<double[]> pts, double r0, double r1, String tag, double loss, int every) {
            int n = pts.size() - 1;
            for (int i = 0; i < n; i++)
                cap(pts.get(i), pts.get(i + 1), r0 + (r1 - r0) * i / Math.max(1, n), r0 + (r1 - r0) * (i + 1) / Math.max(1, n), tag + (i / every), loss);
        }
        /** The vertebral column along a path: {@code n} centra of uneven length (so no equal steps), radius tapering r0 to r1. Returns the end. */
        void column(List<double[]> path, int n, double r0, double r1, long salt) {
            int m = path.size();
            double[] cum = new double[m];
            for (int i = 1; i < m; i++) cum[i] = cum[i - 1] + dist(path.get(i - 1), path.get(i));
            double total = cum[m - 1], sumW = 0;
            double[] w = new double[n];
            for (int i = 0; i < n; i++) {w[i] = 0.7 + 0.6 * u(seed, salt + i); sumW += w[i];}
            double s = 0;
            double[] prev = at(path, cum, 0);
            for (int i = 0; i < n; i++) {
                double s1 = s + w[i] / sumW * total;
                double[] nxt = at(path, cum, s1);
                cap(prev, nxt, r0 + (r1 - r0) * (s / total), r0 + (r1 - r0) * (s1 / total), "v" + (vertebrae + i), 0);
                prev = nxt; s = s1;
            }
            vertebrae += n;
        }
        private static double[] at(List<double[]> path, double[] cum, double s) {
            int m = path.size(), i = 1;
            while (i < m - 1 && cum[i] < s) i++;
            double span = cum[i] - cum[i - 1], t = span < 1e-9 ? 0 : Math.max(0, Math.min(1, (s - cum[i - 1]) / span));
            var a = path.get(i - 1); var b = path.get(i);
            return p(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t);
        }
    }
    private static double dist(double[] a, double[] b) {return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));}
    private static String sd(int side) {return side > 0 ? "R" : "L";}
    private static int countIn(Creature c, long seed, long salt) {
        return c.minVertebrae + (int) Math.floor(u(seed, salt) * (c.maxVertebrae - c.minVertebrae + 1));
    }

    private static Sk basilosaurid(long seed, SplittableRandom rng) {
        var k = new Sk(seed);
        double gap = 0.2 + 0.5 * rng.nextDouble();
        k.cap(p(0, 0, 0), p(1.25, 0, 0), .24, .36, "skull", .06);
        k.ell(p(1.6, 0, 0), p(.9, .75, .5), "skull", .06);
        k.cap(p(.35, -.42 - gap, 0), p(1.85, -.38 - gap * .5, 0), .17, .22, "jaw", .2);
        java.util.function.DoubleUnaryOperator sy = x -> 0.55 * Math.sin((x - 2) / 15.0 * Math.PI * 1.25);
        var path = new ArrayList<double[]>();
        for (int i = 0; i < 11; i++) {double x = 2.0 + i * 1.5; path.add(p(x, sy.applyAsDouble(x), 0));}
        path.add(p(16.9, sy.applyAsDouble(16.9), 0));
        k.centre.add(p(0, 0, 0)); k.centre.addAll(path); k.centre.add(p(17.6, sy.applyAsDouble(17.6), 0));
        k.column(path, countIn(Creature.BASILOSAURID, seed, 1), .45, .26, 100);
        double x = 2.6;
        while (x < 16.2) {
            double h = 1.0 + 0.5 * Math.sin(x * .6), y = sy.applyAsDouble(x);
            k.cap(p(x, y + .3, 0), p(x - .35, y + .3 + h, 0), .13, .08, "ns" + (int) x, .04);
            x += 2.0 + .6 * rng.nextDouble();
        }
        double col = rng.nextDouble() * .8;
        for (int i = 0; i < 8; i++) {
            double xr = 4.2 + i * 1.3, L = 2.5 * (.55 + .45 * Math.sin((i + 1) / 9.0 * Math.PI));
            for (int side : new int[]{1, -1}) {
                double c = side > 0 ? col : col * .3, bow = .8 * (1 - .85 * c);
                var pr = new ArrayList<double[]>();
                for (int j = 0; j < 6; j++) {
                    double t = j / 5.0;
                    pr.add(p(xr - .15 * t + c * .5 * L * t, sy.applyAsDouble(xr) - .35 - L * t, side * bow * Math.sin(Math.PI * t * .92)));
                }
                k.side = side; k.chain(pr, .15, .09, "rib" + i + sd(side), .18, 99);
            }
        }
        for (int side : new int[]{1, -1}) {
            k.side = side;
            k.cap(p(4.1, sy.applyAsDouble(4.1) - .4, side * .4), p(4.4, sy.applyAsDouble(4.4) - 1.25, side * .65), .22, .18, "flip" + sd(side), .22);
            k.ell(p(4.85, sy.applyAsDouble(4.6) - 1.95, side * .65), p(.55, .3, .13), "flip" + sd(side), .22);
            k.cap(p(11.3, sy.applyAsDouble(11.3) - .5, side * .35), p(11.6, sy.applyAsDouble(11.6) - 1.05, side * .35), .11, .09, "hind" + sd(side), .3);
        }
        k.side = 0;
        k.cap(p(10.5, sy.applyAsDouble(10.5) - .45, 0), p(11.2, sy.applyAsDouble(11.2) - .7, 0), .1, .1, "pelvis", .3);
        for (int side : new int[]{1, -1}) {k.side = side; k.ell(p(17.6, sy.applyAsDouble(17.6) - .2, side * .9), p(.6, .95, .3), "fluke" + sd(side), .12);}
        k.side = 0;
        return k;
    }

    private static Sk baleen(long seed, SplittableRandom rng) {
        var k = new Sk(seed);
        k.ell(p(2.7, 0, 0), p(2.7, .8, 1.55), "skull", .04);
        k.cap(p(.2, 0, 0), p(4.6, 0, 0), .35, .55, "skull", .04);
        for (int side : new int[]{1, -1}) {
            var pts = new ArrayList<double[]>();
            for (int j = 0; j < 7; j++) {double t = j / 6.0; pts.add(p(.4 + 5.4 * t, -.85 - .15 * t, side * (.4 + 1.55 * Math.sin(Math.PI * t * .95))));}
            k.side = side; k.chain(pts, .3, .22, "jaw" + sd(side) + "_", .2, 3);
        }
        k.side = 0;
        java.util.function.DoubleUnaryOperator sy = x -> 0.5 * Math.sin((x - 5) / 16.0 * Math.PI * 1.2);
        var path = new ArrayList<double[]>();
        for (int i = 0; i < 11; i++) {double x = 5.0 + i * 1.6; path.add(p(x, sy.applyAsDouble(x), 0));}
        path.add(p(21.0, sy.applyAsDouble(21.0), 0));
        k.centre.add(p(.2, 0, 0)); k.centre.addAll(path); k.centre.add(p(21.8, sy.applyAsDouble(21.8), 0));
        k.column(path, countIn(Creature.BALEEN_WHALE, seed, 1), .75, .25, 100);
        double x = 5.6;
        while (x < 20.3) {
            double h = 0.9 + 0.6 * Math.sin(x * .45), y = sy.applyAsDouble(x);
            k.cap(p(x, y + .5, 0), p(x - .3, y + .5 + h, 0), .14, .09, "ns" + (int) x, .05);
            x += 2.2 + .6 * rng.nextDouble();
        }
        double col = rng.nextDouble() * .7;
        for (int i = 0; i < 8; i++) {
            double xr = 7.0 + i * 1.5, L = 2.55 * (.5 + .5 * Math.sin((i + 1) / 9.0 * Math.PI));
            for (int side : new int[]{1, -1}) {
                double c = side > 0 ? col : col * .3, bow = 1.2 * (1 - .85 * c);
                var pr = new ArrayList<double[]>();
                for (int j = 0; j < 7; j++) {
                    double t = j / 6.0;
                    pr.add(p(xr - .2 * t + c * .5 * L * t, sy.applyAsDouble(xr) - .5 - L * t, side * bow * Math.sin(Math.PI * t * .9)));
                }
                k.side = side; k.chain(pr, .2, .12, "rib" + i + sd(side), .15, 99);
            }
        }
        for (int side : new int[]{1, -1}) {
            k.side = side;
            String f = "flip" + sd(side);
            k.cap(p(6.2, sy.applyAsDouble(6.2) - .6, side * .8), p(6.6, sy.applyAsDouble(6.6) - 1.8, side * 1.0), .3, .25, f, .2);
            k.cap(p(6.6, sy.applyAsDouble(6.6) - 1.8, side * 1.0), p(7.1, sy.applyAsDouble(7.1) - 3.0, side * 1.0), .25, .2, f, .2);
            // a four-digit flipper: four finger rays fanned from the wrist
            for (int d = 0; d < 4; d++) {
                double fan = (d - 1.5) * .22;
                k.cap(p(7.1, sy.applyAsDouble(7.1) - 3.0, side * 1.0), p(7.1 + fan * 1.1, sy.applyAsDouble(7.1) - 4.1 - (d == 1 || d == 2 ? .25 : 0), side * 1.0), .14, .1, f, .2);
            }
        }
        k.side = 0;
        k.cap(p(15.0, sy.applyAsDouble(15) - .7, 0), p(15.6, sy.applyAsDouble(15.6) - 1.0, 0), .12, .1, "pelvis", .3);
        for (int side : new int[]{1, -1}) {k.side = side; k.ell(p(21.8, sy.applyAsDouble(21.8) - .2, side * 1.2), p(.8, 1.2, .35), "fluke" + sd(side), .1);}
        k.side = 0;
        return k;
    }

    private static Sk titanosaur(long seed, SplittableRandom rng) {
        var k = new Sk(seed);
        // the death pose: neck arched back over the body; the arch (0.7 to 1.0 of full) varies per body
        double arch = 0.7 + 0.3 * rng.nextDouble();
        double[][] neck = {{9.0, 2.0, 0}, {7.0, 3.2, 0}, {5.4, 5.0, 0}, {5.6, 7.3, 0}, {7.6, 8.4, 0}, {9.8, 8.0, 0}, {10.9, 7.0, 0}};
        for (var n : neck) n[1] = 2.0 + (n[1] - 2.0) * arch;
        var path = new ArrayList<double[]>();
        for (int i = 0; i < neck.length - 1; i++) {
            var a = neck[i]; var b = neck[i + 1];
            for (int j = 0; j < 2; j++) path.add(p(a[0] + (b[0] - a[0]) * j / 2, a[1] + (b[1] - a[1]) * j / 2, 0));
        }
        path.add(neck[neck.length - 1].clone());
        int cerv = 12 + (u(seed, 2) < .5 ? 0 : 1);
        k.column(path, cerv, .75, .42, 100);
        k.cervical = cerv;
        for (int i = 0; i < path.size() - 1; i++) {
            var a = path.get(i); var b = path.get(i + 1);
            double mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2, dx = b[0] - a[0], dy = b[1] - a[1];
            double nl = Math.sqrt(dx * dx + dy * dy) + 1e-9, nx = -dy / nl, ny = dx / nl;
            k.cap(p(mx - nx * .45, my - ny * .45, 0), p(mx - nx * .45 + dx * 1.6, my - ny * .45 + dy * 1.6, 0), .1, .08, "crib" + i, .25);
            k.cap(p(mx + nx * .4, my + ny * .4, 0), p(mx + nx * 1.0, my + ny * 1.0, 0), .14, .1, "carch" + i, .2);
        }
        k.ell(p(11.7, 6.5 * arch + 2 * (1 - arch), 0), p(.5, .3, .26), "skull", .12);
        var dors = new ArrayList<double[]>();
        for (int i = 0; i < 11; i++) dors.add(p(9.0 + i * 1.05, 1.0 + .25 * Math.sin(i / 9.0 * Math.PI), 0));
        k.column(dors, 10 + (u(seed, 3) < .5 ? 0 : 1), .72, .7, 200);
        for (int i = 0; i < 10; i++) {
            double x = dors.get(i)[0], y = dors.get(i)[1];
            k.cap(p(x, y + .5, 0), p(x - .3, y + 2.1, 0), .16, .1, "dns" + i, .06);
        }
        for (int i = 0; i < 7; i++) {
            double xr = 9.4 + i * 1.6;
            for (int side : new int[]{1, -1}) {
                double c = (side > 0 ? .2 : .0) + rng.nextDouble() * .15;
                var pr = new ArrayList<double[]>();
                for (int j = 0; j < 6; j++) {
                    double t = j / 5.0;
                    pr.add(p(xr - .15 * t + c * .6 * t, 1.0 - .5 - 2.6 * t, side * 1.35 * (1 - .8 * c) * Math.sin(Math.PI * t * .85)));
                }
                k.side = side; k.chain(pr, .2, .13, "rib" + i + sd(side), .15, 99);
            }
        }
        k.side = 0;
        k.ell(p(19.2, 1.4, 0), p(1.3, .75, .5), "sacrum", .05);
        k.vertebrae += 5;                       // the fused sacral vertebrae
        double[][] tl = {{19.5, 1.0, 0}, {21.5, 1.3, 0}, {23.5, 1.0, 0}, {25.5, .4, 0}, {27.4, -.1, 0}, {29.2, -.2, 0}, {30.8, .1, 0}};
        var tail = new ArrayList<double[]>();
        for (var t : tl) tail.add(t.clone());
        k.column(tail, 32 + (int) Math.floor(u(seed, 4) * 9), .8, .14, 300);
        for (int i = 1; i < tl.length - 2; i++) {
            var a = tl[i];
            k.cap(p(a[0], a[1] - .4, 0), p(a[0] - .3, a[1] - 1.1 + i * .12, 0), .12, .08, "chev" + i, .25);
        }
        // centreline head to tail tip: skull, neck back to the shoulder, trunk, tail
        k.centre.add(p(11.7, 6.5 * arch + 2 * (1 - arch), 0));
        for (int i = path.size() - 1; i >= 0; i--) k.centre.add(path.get(i));
        k.centre.addAll(dors); k.centre.addAll(tail);
        for (int side : new int[]{1, -1}) {
            k.side = side;
            String s = sd(side);
            k.ell(p(9.1, .3, side * 1.3), p(1.7, .35, .15), "scap" + s, .15);
            k.cap(p(9.5, -.2, side * 1.0), p(9.55, -1.9, side * 1.0), .42, .46, "hum" + s, .2);
            k.cap(p(9.55, -1.9, side * 1.0), p(9.6, -3.2, side * .8), .26, .22, "rad" + s, .22);
            k.cap(p(9.55, -1.9, side * 1.3), p(9.5, -3.2, side * 1.3), .22, .2, "ulna" + s, .22);
            k.ell(p(9.65, -3.5, side * 1.0), p(.75, .26, .42), "manus" + s, .3);
            k.ell(p(19.0, 1.4, side * 1.4), p(1.2, .85, .2), "ilium" + s, .12);
            k.cap(p(19.2, .2, side * 1.2), p(19.0, -2.0, side * 1.2), .5, .42, "fem" + s, .15);
            k.cap(p(19.0, -2.0, side * 1.2), p(19.1, -3.3, side * 1.1), .26, .22, "tib" + s, .22);
            k.ell(p(19.2, -3.6, side * 1.1), p(.8, .26, .45), "pes" + s, .3);
        }
        k.side = 0;
        return k;
    }

    private static Sk ichthyosaur(long seed, SplittableRandom rng) {
        var k = new Sk(seed);
        k.cap(p(0, 0, 0), p(2.5, .05, 0), .2, .34, "skull", .04);
        k.ell(p(3.2, 0, 0), p(.85, .68, .52), "skull", .04);
        k.cap(p(.3, -.5, 0), p(3.1, -.6, 0), .15, .24, "jaw", .1);
        for (int j = 0; j < 12; j++) {                      // the sclerotic ring: plates round a big orbit, both sides
            double a = j / 12.0 * 2 * Math.PI;
            for (int side : new int[]{1, -1}) {
                k.side = side;
                k.ell(p(2.75 + .95 * Math.cos(a), .2 + .95 * Math.sin(a), side * .5), p(.25, .25, .2), "orbit" + sd(side) + j, 0);
            }
        }
        k.side = 0;
        var all = new ArrayList<double[]>();
        for (int i = 0; i < 11; i++) all.add(p(4.1 + i * .9, -.45 * Math.sin(i / 10.0 * Math.PI * .5) * .4, 0));
        double[][] bend = {{13.1, -.5, 0}, {14.3, -1.1, 0}, {15.1, -2.3, 0}, {15.3, -3.7, 0}, {15.1, -5.1, 0}};
        for (var b : bend) all.add(b.clone());
        k.centre.add(p(0, 0, 0)); k.centre.addAll(all);
        k.column(all, countIn(Creature.ICHTHYOSAUR, seed, 1), .5, .13, 100);
        for (int i = 1; i < all.size() - 1; i++) {
            double x = all.get(i)[0], y = all.get(i)[1];
            k.cap(p(x, y + .3, 0), p(x - .25, y + .3 + Math.max(.35, .9 - i * .06), 0), .1, .07, "ns" + i, .06);
            if (i > 9) k.cap(p(x, y - .3, 0), p(x - .1, y - .3 - .9, 0), .1, .07, "hv" + i, .1);
        }
        double col = rng.nextDouble() * .7;
        for (int i = 0; i < 8; i++) {
            double xr = 5.4 + i * 1.0;
            for (int side : new int[]{1, -1}) {
                double c = side > 0 ? col : col * .3;
                var pr = new ArrayList<double[]>();
                for (int j = 0; j < 5; j++) {
                    double t = j / 4.0;
                    pr.add(p(xr - .1 * t + c * .4 * t, -.15 - 1.55 * t, side * 1.1 * (1 - .8 * c) * Math.sin(Math.PI * t * .85)));
                }
                k.side = side; k.chain(pr, .11, .08, "rib" + i + sd(side), .22, 99);
            }
        }
        for (int side : new int[]{1, -1}) {
            k.side = side;
            k.cap(p(6.0, -1.7, side * .9), p(10.2, -1.75, side * .9), .12, .12, "gast" + sd(side), .25);
            k.cap(p(5.0, -.4, side * .5), p(5.3, -1.2, side * .7), .24, .2, "foreflip" + sd(side), .15);
            k.ell(p(5.6, -2.5, side * .7), p(.95, 1.55, .2), "foreflip" + sd(side), .15);
            k.cap(p(9.7, -.5, side * .5), p(9.9, -1.0, side * .6), .18, .15, "hindflip" + sd(side), .2);
            k.ell(p(10.1, -1.7, side * .6), p(.6, .85, .15), "hindflip" + sd(side), .2);
        }
        k.side = 0;
        return k;
    }

    private static Sk mosasaur(long seed, SplittableRandom rng) {
        var k = new Sk(seed);
        k.cap(p(0, 0, 0), p(2.4, .05, 0), .22, .4, "skull", .04);
        k.ell(p(2.8, 0, 0), p(.8, .62, .48), "skull", .04);
        k.cap(p(.2, -.5, 0), p(2.6, -.58, 0), .14, .24, "jaw", .1);
        var all = new ArrayList<double[]>();
        for (int i = 0; i < 12; i++) all.add(p(3.6 + i * .75, -.15 * Math.sin(i / 11.0 * Math.PI), 0));
        double[][] tl = {{12.1, -.2, 0}, {13.1, -.5, 0}, {14.0, -1.0, 0}, {14.8, -1.9, 0}, {15.3, -3.0, 0}, {15.4, -4.2, 0}};
        for (var t : tl) all.add(t.clone());
        k.centre.add(p(0, 0, 0)); k.centre.addAll(all);
        k.column(all, countIn(Creature.MOSASAUR, seed, 1), .5, .12, 100);
        for (int i = 1; i < all.size() - 1; i++) {
            double x = all.get(i)[0], y = all.get(i)[1];
            k.cap(p(x, y + .3, 0), p(x - .2, y + .3 + Math.max(.3, .8 - i * .04), 0), .09, .07, "ns" + i, .08);
            if (i > 11) k.cap(p(x, y - .3, 0), p(x - .1, y - .3 - .7, 0), .09, .07, "hv" + i, .1);
        }
        double col = rng.nextDouble() * .6;
        for (int i = 0; i < 9; i++) {                  // nine pairs shown, spaced so the barrel reads as ribs and not a slab at one-metre cells
            double xr = 4.4 + i * .85, L = 1.55 * (.6 + .4 * Math.sin((i + 1) / 10.0 * Math.PI));
            for (int side : new int[]{1, -1}) {
                double c = side > 0 ? col : col * .3;
                var pr = new ArrayList<double[]>();
                for (int j = 0; j < 5; j++) {
                    double t = j / 4.0;
                    pr.add(p(xr - .1 * t + c * .3 * t, -.15 - L * t, side * 1.2 * (1 - .8 * c) * Math.sin(Math.PI * t * .85)));
                }
                k.side = side; k.chain(pr, .1, .07, "rib" + i + sd(side), .2, 99);
            }
        }
        for (int side : new int[]{1, -1}) {
            k.side = side;
            k.cap(p(3.7, -.4, side * .5), p(3.95, -1.1, side * .7), .2, .17, "foreflip" + sd(side), .15);
            k.ell(p(4.2, -1.9, side * .7), p(.55, 1.0, .15), "foreflip" + sd(side), .15);
            k.cap(p(9.4, -.4, side * .5), p(9.6, -.9, side * .6), .17, .14, "hindflip" + sd(side), .2);
            k.ell(p(9.8, -1.5, side * .6), p(.5, .8, .13), "hindflip" + sd(side), .2);
        }
        k.side = 0;
        k.ell(p(15.45, -4.3, 0), p(.45, 1.25, .2), "fluke", .1);
        return k;
    }

    // ------------------------------------------------------------------ build
    /** The skeleton of one animal: length, pose, taphonomy and yaw all a stable function of (creature, seed). */
    public static Body build(Creature creature, long seed) {return build(creature, seed, 1.0, Double.NaN);}

    /** As {@link #build(Creature, long)} with the length scaled by {@code lengthFactor} (a test seam: the revert proof for the length
     *  guard) and the yaw forced when {@code yawOverride} is not NaN (the studio draws bodies square to the page). */
    static Body build(Creature creature, long seed, double lengthFactor, double yawOverride) {
        long cs = mix(seed * 31 + creature.ordinal() + 1);
        var rng = new SplittableRandom(cs);
        var sk = switch (creature) {
            case BASILOSAURID -> basilosaurid(cs, rng);
            case BALEEN_WHALE -> baleen(cs, rng);
            case TITANOSAUR -> titanosaur(cs, rng);
            case ICHTHYOSAUR -> ichthyosaur(cs, rng);
            case MOSASAUR -> mosasaur(cs, rng);
        };
        // length: a draw inside the design range; every coordinate and radius scales uniformly to reach it
        double nominal = 0;
        for (int i = 1; i < sk.centre.size(); i++) nominal += dist(sk.centre.get(i - 1), sk.centre.get(i));
        double target = (creature.minLength + (creature.maxLength - creature.minLength) * u(cs, 11)) * lengthFactor;
        double s = target / nominal, flat = 0.72 + 0.2 * u(cs, 12);
        double yaw = Double.isNaN(yawOverride) ? 2 * Math.PI * u(cs, 13) : yawOverride;

        // taphonomy: 0 to 40% of the bones displaced or missing, the most fragile first; never skull, orbits, vertebrae; >= 2 ribs per side
        var order = new LinkedHashMap<String, Prim>();
        var tagLoss = new HashMap<String, Double>();
        for (var q : sk.prims) {order.putIfAbsent(q.tag, q); tagLoss.merge(q.tag, q.loss, Math::max);}
        var movable = new ArrayList<String>();
        for (var e : order.entrySet()) if (!protectedPart(e.getValue().part)) movable.add(e.getKey());
        movable.sort(Comparator.comparingDouble((String t) -> u(cs, strHash(t)) / (tagLoss.get(t) + .02)).thenComparing(t -> t));
        int budget = (int) Math.floor(0.4 * u(cs, 14) * order.size());
        var state = new HashMap<String, State>();
        int[] ribsLeft = {0, 0};            // side -1 -> [0], +1 -> [1]
        for (var e : order.entrySet()) if (e.getValue().part == Part.RIB && e.getValue().side != 0 && e.getKey().startsWith("rib")) ribsLeft[e.getValue().side > 0 ? 1 : 0]++;
        int affected = 0, missing = 0;
        for (var t : movable) {
            if (affected >= budget) break;
            var q = order.get(t);
            boolean miss = u(cs, strHash(t) + 7) < .55;
            if (q.part == Part.RIB && q.tag.startsWith("rib") && q.side != 0 && miss) {
                if (ribsLeft[q.side > 0 ? 1 : 0] <= 2) miss = false; else ribsLeft[q.side > 0 ? 1 : 0]--;
            }
            state.put(t, miss ? State.MISSING : State.DISPLACED);
            affected++; if (miss) missing++;
        }

        // the placed primitives
        var placed = new ArrayList<Prim>();
        for (var q : sk.prims) {
            var st = state.getOrDefault(q.tag, State.PRESENT);
            if (st == State.MISSING) continue;
            var c = q.copy();
            if (st == State.DISPLACED) {
                double ang = 2 * Math.PI * u(cs, strHash(q.tag) + 3), d = 1.0 + 2.0 * u(cs, strHash(q.tag) + 5);
                c.move(Math.cos(ang) * d, Math.sin(ang) * d, 0);
            }
            c.scale(s, flat);
            placed.add(c);
        }

        // grid: the world bbox of the rotated body box
        double cy = Math.cos(yaw), sy = Math.sin(yaw);
        double[] lo = {1e9, 1e9, 1e9}, hi = {-1e9, -1e9, -1e9};
        for (var q : placed) {
            double[] bb = primBox(q);
            for (int i = 0; i < 8; i++) {
                double bx = (i & 1) == 0 ? bb[0] : bb[3], by = (i & 2) == 0 ? bb[1] : bb[4], bz = (i & 4) == 0 ? bb[2] : bb[5];
                double wx = bx * cy - by * sy, wy = bz, wz = bx * sy + by * cy;
                lo[0] = Math.min(lo[0], wx); hi[0] = Math.max(hi[0], wx);
                lo[1] = Math.min(lo[1], wy); hi[1] = Math.max(hi[1], wy);
                lo[2] = Math.min(lo[2], wz); hi[2] = Math.max(hi[2], wz);
            }
        }
        double ox = 1 - lo[0], oy = 1 - lo[1], oz = 1 - lo[2];
        int nx = (int) Math.ceil(hi[0] - lo[0]) + 3, ny = (int) Math.ceil(hi[1] - lo[1]) + 3, nz = (int) Math.ceil(hi[2] - lo[2]) + 3;
        var best = new float[nx * ny * nz];
        Arrays.fill(best, 1e9f);
        var part = new byte[best.length]; var axis = new byte[best.length]; var owner = new short[best.length];
        var tagIndex = new LinkedHashMap<String, Integer>();
        for (var q : sk.prims) tagIndex.putIfAbsent(q.tag, tagIndex.size() + 1);

        for (var q : placed) {
            int ti = tagIndex.get(q.tag);
            double[] bb = primBox(q);
            double wlo0 = 1e9, wlo1 = 1e9, wlo2 = 1e9, whi0 = -1e9, whi1 = -1e9, whi2 = -1e9;
            for (int i = 0; i < 8; i++) {
                double bx = (i & 1) == 0 ? bb[0] : bb[3], by = (i & 2) == 0 ? bb[1] : bb[4], bz = (i & 4) == 0 ? bb[2] : bb[5];
                double wx = bx * cy - by * sy + ox, wy = bz + oy, wz = bx * sy + by * cy + oz;
                wlo0 = Math.min(wlo0, wx); whi0 = Math.max(whi0, wx); wlo1 = Math.min(wlo1, wy); whi1 = Math.max(whi1, wy); wlo2 = Math.min(wlo2, wz); whi2 = Math.max(whi2, wz);
            }
            // world direction of the bone's long axis
            double[] dir = q.cap ? new double[]{q.b[0] - q.a[0], q.b[1] - q.a[1], q.b[2] - q.a[2]} : longAxis(q.r);
            double dwx = dir[0] * cy - dir[1] * sy, dwy = dir[2], dwz = dir[0] * sy + dir[1] * cy;
            byte ax = (byte) (Math.abs(dwx) >= Math.abs(dwy) && Math.abs(dwx) >= Math.abs(dwz) ? 0 : Math.abs(dwy) >= Math.abs(dwz) ? 1 : 2);
            boolean thin = q.cap && Math.max(q.r0, q.r1) <= .55;
            if (thin) {
                double L = dist(q.a, q.b);
                int steps = (int) (L / .2) + 2;
                for (int i = 0; i < steps; i++) {
                    double t = (double) i / (steps - 1);
                    double bx = q.a[0] + t * (q.b[0] - q.a[0]), by = q.a[1] + t * (q.b[1] - q.a[1]), bz = q.a[2] + t * (q.b[2] - q.a[2]);
                    int gx = (int) Math.floor(bx * cy - by * sy + ox), gy = (int) Math.floor(bz + oy), gz = (int) Math.floor(bx * sy + by * cy + oz);
                    if (gx < 0 || gy < 0 || gz < 0 || gx >= nx || gy >= ny || gz >= nz) continue;
                    int id = (gx * ny + gy) * nz + gz;
                    if (claims(part[id], best[id], q.part, -1f)) {best[id] = -1f; part[id] = (byte) q.part.ordinal(); axis[id] = ax; owner[id] = (short) ti;}
                }
                continue;
            }
            int x0 = Math.max(0, (int) Math.floor(wlo0)), x1 = Math.min(nx - 1, (int) Math.ceil(whi0));
            int y0 = Math.max(0, (int) Math.floor(wlo1)), y1 = Math.min(ny - 1, (int) Math.ceil(whi1));
            int z0 = Math.max(0, (int) Math.floor(wlo2)), z1 = Math.min(nz - 1, (int) Math.ceil(whi2));
            for (int gx = x0; gx <= x1; gx++) for (int gy = y0; gy <= y1; gy++) for (int gz = z0; gz <= z1; gz++) {
                double dx = gx + .5 - ox, dy = gy + .5 - oy, dz = gz + .5 - oz;
                double bx = dx * cy + dz * sy, by = -dx * sy + dz * cy, bz = dy;
                double d = signed(q, bx, by, bz);
                int id = (gx * ny + gy) * nz + gz;
                if (d <= 0 && claims(part[id], best[id], q.part, d)) {best[id] = (float) d; part[id] = (byte) q.part.ordinal(); axis[id] = ax; owner[id] = (short) ti;}
            }
            // a bone is never lost to the grid: one that fell between cell centres takes the cell its middle stands in
            boolean any = false;
            for (int gx = x0; gx <= x1 && !any; gx++) for (int gy = y0; gy <= y1 && !any; gy++) for (int gz = z0; gz <= z1 && !any; gz++)
                any = owner[(gx * ny + gy) * nz + gz] == ti;
            if (!any) {
                double mx = q.cap ? (q.a[0] + q.b[0]) / 2 : q.c[0], my = q.cap ? (q.a[1] + q.b[1]) / 2 : q.c[1], mz = q.cap ? (q.a[2] + q.b[2]) / 2 : q.c[2];
                int gx = Math.max(0, Math.min(nx - 1, (int) Math.floor(mx * cy - my * sy + ox)));
                int gy = Math.max(0, Math.min(ny - 1, (int) Math.floor(mz + oy)));
                int gz = Math.max(0, Math.min(nz - 1, (int) Math.floor(mx * sy + my * cy + oz)));
                int id = (gx * ny + gy) * nz + gz;
                if (claims(part[id], best[id], q.part, -.5)) {best[id] = -.5f; part[id] = (byte) q.part.ordinal(); axis[id] = ax; owner[id] = (short) ti;}
            }
        }

        int cells = 0;
        var perTag = new int[tagIndex.size() + 1];
        for (int i = 0; i < part.length; i++) if (part[i] != 0) {cells++; perTag[owner[i]]++;}
        var bones = new ArrayList<Bone>();
        for (var e : tagIndex.entrySet()) {
            var q = order.get(e.getKey());
            bones.add(new Bone(e.getKey(), q.part, q.side, state.getOrDefault(e.getKey(), State.PRESENT), perTag[e.getValue()]));
        }
        double all = Math.max(1, order.size());
        return new Body(creature, seed, target, sk.vertebrae, sk.cervical, nx, ny, nz, yaw, bones, affected / all, missing / all, part, axis, owner, cells);
    }

    /** Who owns a cell two bones both reach: the skull first, then the vertebral column (so a cut shows its ring end faces), then the nearer bone. */
    private static boolean claims(byte oldPart, float oldD, Part nw, double d) {
        if (oldPart == 0) return true;
        int po = prio(Part.values()[oldPart]), pn = prio(nw);
        return pn != po ? pn > po : d < oldD;
    }
    private static int prio(Part x) {return x == Part.SKULL ? 3 : x == Part.VERTEBRA ? 2 : 1;}

    private static double[] longAxis(double[] r) {
        int k = r[0] >= r[1] && r[0] >= r[2] ? 0 : r[1] >= r[2] ? 1 : 2;
        var v = new double[3]; v[k] = 1; return v;
    }
    /** Body-frame box (minX, minY, minZ, maxX, maxY, maxZ) of a primitive including the one-voxel floor on thin features. */
    private static double[] primBox(Prim q) {
        if (q.cap) {
            double m = Math.max(Math.max(q.r0, q.r1), .62);
            return new double[]{Math.min(q.a[0], q.b[0]) - m, Math.min(q.a[1], q.b[1]) - m, Math.min(q.a[2], q.b[2]) - m,
                    Math.max(q.a[0], q.b[0]) + m, Math.max(q.a[1], q.b[1]) + m, Math.max(q.a[2], q.b[2]) + m};
        }
        double rx = Math.max(q.r[0], .62), ry = Math.max(q.r[1], .62), rz = Math.max(q.r[2], .62);
        return new double[]{q.c[0] - rx, q.c[1] - ry, q.c[2] - rz, q.c[0] + rx, q.c[1] + ry, q.c[2] + rz};
    }
    /** Signed distance (negative inside) of a body-frame point to a primitive; every axis of a bone is at least one voxel thick. */
    private static double signed(Prim q, double bx, double by, double bz) {
        if (q.cap) {
            double abx = q.b[0] - q.a[0], aby = q.b[1] - q.a[1], abz = q.b[2] - q.a[2];
            double t = Math.max(0, Math.min(1, ((bx - q.a[0]) * abx + (by - q.a[1]) * aby + (bz - q.a[2]) * abz) / Math.max(1e-9, abx * abx + aby * aby + abz * abz)));
            double px = q.a[0] + t * abx - bx, py = q.a[1] + t * aby - by, pz = q.a[2] + t * abz - bz;
            return Math.sqrt(px * px + py * py + pz * pz) - Math.max(q.r0 + (q.r1 - q.r0) * t, .62);
        }
        double rx = Math.max(q.r[0], .62), ry = Math.max(q.r[1], .62), rz = Math.max(q.r[2], .62);
        double qx = (bx - q.c[0]) / rx, qy = (by - q.c[1]) / ry, qz = (bz - q.c[2]) / rz;
        return (Math.sqrt(qx * qx + qy * qy + qz * qz) - 1) * Math.min(rx, Math.min(ry, rz));
    }

    // ------------------------------------------------------------------ ammonite pavement
    /** One bedding plane of ammonites: shells of 1 to 3 blocks (the real 0.3 to 2.5 m; the 3-block ones are the rare large kind),
     *  spiral rings with a core cell, and a few belemnite rostra. {@code kind}: 0 none, 1 shell ring, 2 core, 3 belemnite; indexed
     *  {@code x * h + y}; {@code axis} is the bone axis of a belemnite (0 along x, 1 along y). */
    public record Pavement(int w, int h, byte[] kind, byte[] axis, int objects) {
        public int kindAt(int x, int y) {return kind[x * h + y];}
    }
    public static final int PAVEMENT_W = 34, PAVEMENT_H = 22;

    public static Pavement pavement(long seed) {return pavement(seed, PAVEMENT_W, PAVEMENT_H);}

    public static Pavement pavement(long seed, int w, int h) {
        long cs = mix(seed * 31 + 77);
        var rng = new SplittableRandom(cs);
        int want = 30 + (int) Math.floor(u(cs, 1) * 121);          // 30 to 150 objects on the plane
        var kind = new byte[w * h]; var axis = new byte[w * h]; var occ = new boolean[w * h];
        char[][][] spirals = {null, {{'S'}}, {{'S', 'S'}, {'S', 'K'}}, {{'S', 'S', 'S'}, {'S', 'K', 'S'}, {'S', 'S', '.'}}};
        int placed = 0, tries = 0;
        while (placed < want && tries < 6000) {
            tries++;
            double r = rng.nextDouble();
            int d = r < .08 ? 3 : r < .45 ? 2 : 1;
            if (rng.nextDouble() < .07) {                         // a belemnite rostrum, 3 or 4 blocks, any bearing along x or y
                int len = 3 + rng.nextInt(2); boolean horiz = rng.nextBoolean();
                int x = rng.nextInt(w - (horiz ? len : 1) + 1), y = rng.nextInt(h - (horiz ? 1 : len) + 1);
                boolean clash = false;
                for (int i = 0; i < len && !clash; i++) clash = near(occ, w, h, horiz ? x + i : x, horiz ? y : y + i);
                if (clash) continue;
                for (int i = 0; i < len; i++) {
                    int cx = horiz ? x + i : x, cy = horiz ? y : y + i;
                    kind[cx * h + cy] = 3; axis[cx * h + cy] = (byte) (horiz ? 0 : 1); occ[cx * h + cy] = true;
                }
                placed++; continue;
            }
            var pat = new char[d][];
            for (int j = 0; j < d; j++) pat[j] = spirals[d][j].clone();
            for (int q = rng.nextInt(4); q > 0; q--) pat = rot(pat);
            if (rng.nextBoolean()) for (int j = 0; j < d; j++) {var row = pat[j]; for (int i = 0; i < d / 2; i++) {char t = row[i]; row[i] = row[d - 1 - i]; row[d - 1 - i] = t;}}
            int x = rng.nextInt(w - d + 1), y = rng.nextInt(h - d + 1);
            boolean clash = false;
            for (int j = 0; j < d && !clash; j++) for (int i = 0; i < d && !clash; i++) clash = occ[(x + i) * h + y + j];
            if (!clash && d > 1 && tries < 2500)
                for (int j = -1; j <= d && !clash; j++) for (int i = -1; i <= d && !clash; i++)
                    { int cx = x + i, cy = y + j; clash = cx >= 0 && cy >= 0 && cx < w && cy < h && occ[cx * h + cy]; }
            if (clash) continue;
            for (int j = 0; j < d; j++) for (int i = 0; i < d; i++) {
                char c = pat[j][i];
                if (c == 'S') kind[(x + i) * h + y + j] = 1; else if (c == 'K') kind[(x + i) * h + y + j] = 2;
                occ[(x + i) * h + y + j] = true;
            }
            placed++;
        }
        return new Pavement(w, h, kind, axis, placed);
    }
    private static boolean near(boolean[] occ, int w, int h, int x, int y) {
        for (int i = Math.max(0, x - 1); i <= Math.min(w - 1, x + 1); i++) for (int j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++) if (occ[i * h + j]) return true;
        return false;
    }
    private static char[][] rot(char[][] a) {
        int n = a.length; var r = new char[n][n];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) r[i][n - 1 - j] = a[j][i];
        return r;
    }
}
