package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The land boulder body law, pure (BOULDERS.md 3.3 and 5.1): a body is a record of numbers ({@link Form}) made from a kind, a
 * width and a seed, and whether the voxel at body-local offset (i, j, k) is rock depends on that record and on (i, j, k) alone.
 * No model, no Minecraft, no chunk, no world coordinate: the warp noise is read in BODY-LOCAL offsets, so the same Form laid at
 * any world position, in either chunk of a border-crossing body or on both sides of a seam, is block for block the same body.
 *
 * <p>Local frame: i is x and k is z, in blocks from the centre column (the block the site stands on); j is y, where j = 0 is the
 * first block ABOVE the foot plane (the ground the body is seated on) and j &lt; 0 is buried. The stage adds (centreX, footY,
 * centreZ) and does the seating (3.5), the rock (4.1), the ore and the tops (3.6): none of that is here.
 *
 * <p>The shape: a warped superellipsoid in its own yawed and tilted frame, cut by facet planes and by a flat top, a one-block
 * joint gap for the corestone split, the centre column always rock, only the 6-connected components that hold at least a
 * quarter of the largest kept, and a chip pass that takes the corners off any body that would read as a box.
 */
public final class BoulderBody {
    private BoulderBody() {}

    public static final int MIN_WIDTH = 3, MAX_WIDTH = 13;
    /** Wavelength (blocks) of the fine warp noise; a second, coarser octave (about 2.4 x) makes big bodies lopsided. */
    public static final double NOISE_WAVELENGTH = 2.3;
    /** Warp never falls under this many blocks, so a 3-wide body still has a ragged outline (a fractional warp of .1 moves nothing at 1.5 blocks). */
    public static final double MIN_WARP_BLOCKS = .6;
    /** A component smaller than this share of the largest is a sliver and goes. */
    public static final double KEEP_SHARE = .25;
    public static final int LRU = 512;
    /** A body cut by a joint keeps both halves down to this share of the larger (the split is the point of the cut). */
    public static final double JOINT_KEEP_SHARE = .12;
    /** Outline lobing amplitude (a fraction of the radius) for a 13-wide body; a small body gets up to three times it. */
    public static final double LOBE = .08;
    // The chip pass holds the kind's fill bar strictly at every width (no slack): every body is at or under maxFill. The law
    // itself (exponent, facets, warp) must make the shape; BoulderBodyTests looks through the chip at the pre-chip fill.

    private static final long SALT = 0x6C616E64626F756CL; // "landboul"
    private static final long NOISE_SALT = 0x5F2A91C3D7E04B6FL;
    /** LB-4e: the facet planes are cut with a rough hand (about +-1.5 blocks), so an inclined plane is not a stair of straight parallel treads. */
    private static final long PLANE_SALT = 0x3B9E7A15C2D86F04L;
    /** LB-4e: the batter (a rock face leans back as it rises): per form, T in .15 to .30 of the lobe width lost at the top, hashed from the seed (no extra draw). */
    private static final long BATTER_SALT = 0x7D41E0B93A5C2F68L;
    static final double PLANE_NOISE = 1.5;

    /**
     * The knobs of the body law the guard tests turn to prove a rule fails when it breaks (production is {@link #REAL}; a test sets one for its own
     * thread through {@link #withLaw} and the voxel cache is bypassed while it is set). {@code solidify} is the final solid-lump guard of
     * {@link Voxels#compute}: a notch or pit in the plan is filled to the lower of the two heights that frame it. {@code rough} (LB-6c2, 6.1) is the last
     * step of compute: a bit of roughness on the tops of bodies of W &gt;= 7, after the strict guard.
     */
    public record Law(boolean solidify, boolean fadeTop, boolean crown, boolean ease, boolean rough) {
        /** The four-knob form every guard test uses: {@code rough} stays off, so a law built here is the body as LB-4e made it. */
        public Law(boolean solidify, boolean fadeTop, boolean crown, boolean ease) { this(solidify, fadeTop, crown, ease, false); }
        public static final Law REAL = new Law(true, true, true, true, true);
        /** LB-6c2: the LB-4e body, before the rough pass (the BASE of the trench rule, and the revert proof of the rough tops). */
        public static final Law NO_ROUGH = new Law(true, true, true, true, false);
        public static final Law NO_SOLID = new Law(false, true, true, true);
        /** The cause, put back: the warp reaches the top cap and dips the flat top and the dome (the revert proof of the fade). */
        public static final Law FULL_TOP_WARP = new Law(false, false, true, true);
        /** LB-4d: {@code crown} false puts back the pre-4d table (heights, exponents, flat share), the level bedding plane and the near-vertical facets: the slab (the revert proof of 2.3). */
        public static final Law OLD_SLAB = new Law(true, true, false, true);
        /** LB-4e: the LB-4d crown law without the stair cures ({@code ease} false: facets keep their steep-lean share, the planes are cut straight, no batter): the revert proof of the tread bars. */
        public static final Law LB4D_STAIR = new Law(true, true, true, false);
    }
    private static final ThreadLocal<Law> OVERRIDE = new ThreadLocal<>();
    static Law law() { var l = OVERRIDE.get(); return l == null ? Law.REAL : l; }
    /** The law a test set for this thread, or null on the game path and under REAL itself (RD-Z1g: {@link LandBoulders#cell} keeps a site cache per override law). */
    static Law overrideLaw() { var l = OVERRIDE.get(); return l == null || l.equals(Law.REAL) ? null : l; }
    /** Runs {@code body} with a different law on this thread (tests only; nothing computed under it is cached). */
    public static <T> T withLaw(Law law, java.util.function.Supplier<T> body) {
        var before = OVERRIDE.get();
        OVERRIDE.set(law);
        try { return body.get(); } finally { if (before == null) OVERRIDE.remove(); else OVERRIDE.set(before); }
    }

    /** The pre-LB-4d {hrLo, hrHi, expLo, expHi, flatTop} of a kind, for {@link Law#OLD_SLAB} (the slab). */
    private static double[] oldTable(Kind k) {
        return switch (k) {
            case ERRATIC -> new double[]{.40, .70, 2.2, 2.8, .35};
            case ROCKFALL -> new double[]{.50, .85, 2.9, 4.0, .20};
            case CORESTONE -> new double[]{.55, .80, 1.9, 2.3, .10};
            case LAG -> new double[]{.30, .55, 2.6, 3.4, .75};
        };
    }

    /** The four kinds of 2.1; LB-1's site law maps its own kinds onto these by name. */
    public enum Kind {
        // LB-4d (BOULDERS.md 3.2): the table of the crown law; {@link #oldTable} is the pre-4d one that {@link Law#OLD_SLAB} puts back.
        //                 hr      burial      aspect       tilt exp          planes  flat   warp         maxFill
        ERRATIC  (.40, .70, .15, .35, .55, .90, 12, 1.9, 2.4, 3, 6, .12, .10, .16, .90),
        ROCKFALL (.45, .70, .05, .20, .50, .90, 25, 2.3, 3.0, 5, 9, .10, .06, .12, .80),
        CORESTONE(.50, .68, .30, .50, .70, .95, 6,  1.9, 2.3, 0, 2, .10, .12, .20, .90),
        LAG      (.30, .55, .25, .45, .45, .80, 8,  2.0, 2.5, 2, 4, .20, .08, .14, .90);

        public final double hrLo, hrHi, burialLo, burialHi, aspectLo, aspectHi, tiltDeg, expLo, expHi, flatTop, warpLo, warpHi, maxFill;
        public final int planesLo, planesHi;

        Kind(double hrLo, double hrHi, double burialLo, double burialHi, double aspectLo, double aspectHi, double tiltDeg,
             double expLo, double expHi, int planesLo, int planesHi, double flatTop, double warpLo, double warpHi, double maxFill) {
            this.hrLo = hrLo; this.hrHi = hrHi; this.burialLo = burialLo; this.burialHi = burialHi;
            this.aspectLo = aspectLo; this.aspectHi = aspectHi; this.tiltDeg = tiltDeg; this.expLo = expLo; this.expHi = expHi;
            this.planesLo = planesLo; this.planesHi = planesHi; this.flatTop = flatTop; this.warpLo = warpLo; this.warpHi = warpHi;
            this.maxFill = maxFill;
        }
    }

    /**
     * A half-space cut: a point p (relative to the ellipsoid centre, world-aligned axes) is outside when {@code n . p > d}. When
     * {@code relative}, d is a fraction of the envelope's reach along n (so the cut keeps its place when the radii are scaled);
     * otherwise d is in blocks (the flat top).
     */
    public record Plane(double nx, double ny, double nz, double d, boolean relative) {
        double side(double x, double y, double z, double reach) { return nx * x + ny * y + nz * z - (relative ? d * reach : d); }
    }

    /**
     * One body, as numbers. {@code rUp} and {@code centreY} are in blocks over the foot plane (a negative {@code centreY} puts the
     * centre underground). {@code planes} are the facet cuts and the flat top (the last plane when {@code flatTop}); {@code joint}
     * is the corestone split (a one-block gap), or null.
     */
    public record Form(Kind kind, int width, int visibleHeight, double rAlong, double rAcross, double rUp, double centreY,
                       double offX, double offZ, double yaw, double tiltX, double tiltZ, double exponent, double warp, long seed,
                       List<Plane> planes, boolean flatTop, Plane joint, double lobeA, double phaseA, double lobeB, double phaseB, double lobeC, double phaseC) {
        public Form withExponent(double e) { return new Form(kind, width, visibleHeight, rAlong, rAcross, rUp, centreY, offX, offZ, yaw, tiltX, tiltZ, e, warp, seed, planes, flatTop, joint, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC); }
        public Form withWarp(double w) { return new Form(kind, width, visibleHeight, rAlong, rAcross, rUp, centreY, offX, offZ, yaw, tiltX, tiltZ, exponent, w, seed, planes, flatTop, joint, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC); }
        public Form withRadii(double along, double across, double up) { return new Form(kind, width, visibleHeight, along, across, up, centreY, offX, offZ, yaw, tiltX, tiltZ, exponent, warp, seed, planes, flatTop, joint, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC); }
        public Form withPlanes(List<Plane> p) { return new Form(kind, width, visibleHeight, rAlong, rAcross, rUp, centreY, offX, offZ, yaw, tiltX, tiltZ, exponent, warp, seed, List.copyOf(p), false, joint, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC); }
        public Form withJoint(Plane j) { return new Form(kind, width, visibleHeight, rAlong, rAcross, rUp, centreY, offX, offZ, yaw, tiltX, tiltZ, exponent, warp, seed, planes, flatTop, j, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC); }
        public Form withSeed(long s) { return new Form(kind, width, visibleHeight, rAlong, rAcross, rUp, centreY, offX, offZ, yaw, tiltX, tiltZ, exponent, warp, s, planes, flatTop, joint, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC); }
        /** The warp amplitude actually used (a fraction of the radius): the table value, but never under {@link #MIN_WARP_BLOCKS} blocks. */
        /** The horizontal lobing of the outline (a first and a second harmonic with their own phases): no mirror axis survives it. */
        public double lobe(double px, double pz) {
            double th = Math.atan2(pz, px);
            return lobeA * Math.cos(th - phaseA) + lobeB * Math.cos(2 * th - phaseB) + lobeC * Math.cos(3 * th - phaseC);
        }
        public double amplitude() { return Math.min(.45, Math.max(warp, MIN_WARP_BLOCKS / Math.min(rAcross, rUp))); }
    }

    // ------------------------------------------------------------------------------------------------------------------
    // The Form: a pure function of (kind, width, seed)
    // ------------------------------------------------------------------------------------------------------------------

    /** A counter-based stream: draw n is a function of (seed, n), so the stream is the same however a caller branches on its results. */
    private static final class Draws {
        private final long seed; private int n;
        Draws(long seed) { this.seed = seed; }
        double u() { return Noise.unit(seed + (++n) * 0x9E3779B97F4A7C15L); }
        double in(double lo, double hi) { return lo + (hi - lo) * u(); }
    }

    /** From this width up, a footprint that mirrors onto itself better than {@link #MIRROR_MAX} is drawn again (a boulder is not symmetric). */
    public static final int MIRROR_FROM_WIDTH = 6;
    public static final double MIRROR_MAX = .88;
    public static final int REDRAWS = 6;

    /**
     * The body of {@code kind} that is {@code width} blocks long (3..13), the same body for the same arguments anywhere. From
     * {@link #MIRROR_FROM_WIDTH} up, a body whose footprint has a mirror axis (best IoU over 30 axes above {@link #MIRROR_MAX})
     * is drawn again from a derived seed, at most {@link #REDRAWS} times, and the least symmetric draw wins.
     */
    public static Form form(Kind kind, int width, long seed) {
        int w = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, width));
        // the joint split is decided once, from the caller's seed, so a redraw cannot favour split bodies (they are the least symmetric)
        boolean joint = kind == Kind.CORESTONE && w >= 6 && Noise.unit(seed ^ 0x4A01C7B3L) < .35;
        Form f = build(kind, w, seed, joint);
        if (w < MIRROR_FROM_WIDTH) return f;
        Form best = f; double bestIo = mirrorIoU(Voxels.of(f).footprint());
        for (int attempt = 1; attempt < REDRAWS && bestIo > MIRROR_MAX; attempt++) {
            Form g = build(kind, w, Noise.mix(seed ^ (attempt * 0x9E3779B97F4A7C15L)), joint);
            double io = mirrorIoU(Voxels.of(g).footprint());
            if (io < bestIo) { best = g; bestIo = io; }
        }
        return best;
    }

    /** Best mirror IoU of a footprint (columns as {i, k}) over 30 axes through its centroid. */
    public static double mirrorIoU(int[][] fp) {
        if (fp.length == 0) return 1;
        double cx = 0, cz = 0;
        for (var c : fp) { cx += c[0]; cz += c[1]; }
        cx /= fp.length; cz /= fp.length;
        java.util.Set<Long> cells = new java.util.HashSet<>();
        for (var c : fp) cells.add(pack(c[0], 0, c[1]));
        double best = 0;
        for (int a = 0; a < 30; a++) {
            double th = (a + .5) * Math.PI / 30, cs = Math.cos(2 * th), sn = Math.sin(2 * th);
            java.util.Set<Long> mirrored = new java.util.HashSet<>();
            for (var c : fp) {
                double x = c[0] - cx, z = c[1] - cz;
                mirrored.add(pack((int) Math.round(cx + cs * x + sn * z), 0, (int) Math.round(cz + sn * x - cs * z)));
            }
            int inter = 0;
            for (long m : mirrored) if (cells.contains(m)) inter++;
            best = Math.max(best, inter / (double) (cells.size() + mirrored.size() - inter));
        }
        return best;
    }

    private static Form build(Kind kind, int w, long seed, boolean wantJoint) {
        var d = new Draws(Noise.mix(seed ^ SALT ^ (kind.ordinal() * 0x9E3779B97F4A7C15L) ^ (w * 0xC2B2AE3D27D4EB4FL)));
        boolean crown = law().crown();
        double[] old = oldTable(kind);
        double yaw = d.in(0, Math.PI), aspect = d.in(kind.aspectLo, kind.aspectHi), hr = crown ? d.in(kind.hrLo, kind.hrHi) : d.in(old[0], old[1]);
        double burial = d.in(kind.burialLo, kind.burialHi);
        double tilt = Math.toRadians(kind.tiltDeg) * Math.pow(d.u(), .7), tiltDir = d.in(0, 2 * Math.PI);
        double exponent = crown ? d.in(kind.expLo, kind.expHi) : d.in(old[2], old[3]), warp = d.in(kind.warpLo, kind.warpHi);
        int nPlanes = kind.planesLo + (int) Math.floor(d.u() * (kind.planesHi - kind.planesLo + 1) * .999999);
        boolean flat = d.u() < (crown ? kind.flatTop : old[4]);
        // LB-4d: the flat top is a BEDDING PLANE, tilted 14..24 degrees (the card says 10..24; the lower 4 degrees left a lid of a 5 x 5 window on 2 of 1,034 flat-plane bodies of W7: 4 columns x tan 14 = one block), so a cut top falls across the body in steps and is never a lid
        double flatFrac = crown ? d.in(.78, .92) : d.in(.70, .90);
        double flatTilt = crown ? Math.toRadians(14 + 10 * d.u()) : Math.toRadians(8) * Math.pow(d.u(), .7), flatDir = d.in(0, 2 * Math.PI);
        double offX = d.in(-.5, .5), offZ = d.in(-.5, .5);
        d.u(); // (the joint decision is made by the caller; the draw keeps the stream as it was)
        double jointAz = d.in(0, 2 * Math.PI), jointTilt = d.in(-.12, .12), jointOff = d.in(.04, .14);
        boolean jointSide = d.u() < .5;
        // nine facet slots are always drawn, so the stream does not depend on how many are used
        double[][] slot = new double[9][4];
        for (var s : slot) { s[0] = d.u(); s[1] = d.u(); s[2] = d.u(); s[3] = d.in(.55, .90); }
        // three harmonics with their own phases: a mirror axis can null one of them, never all three. A small body needs more of it (a cell is a big share of its outline)
        double lobe = LOBE * (1 + 1.2 * (MAX_WIDTH - Math.max(w, 6)) / MAX_WIDTH);
        double lobeA = lobe * d.in(.9, 1.3), phaseA = d.in(0, 2 * Math.PI), lobeB = lobe * d.in(.9, 1.3), phaseB = d.in(0, 2 * Math.PI);
        double lobeC = lobe * d.in(.9, 1.3), phaseC = d.in(0, 2 * Math.PI);

        int hv = Math.max(2, Math.min(9, (int) Math.round(w * hr)));
        double visible = flat ? hv / flatFrac : hv;
        double ht = visible / (1 - burial);
        double rUp = ht / 2, cy = ht * (.5 - burial);
        double rAlong = w / 2.0, rAcross = rAlong * aspect;
        double tx = tilt * Math.cos(tiltDir), tz = tilt * Math.sin(tiltDir);

        // facet normals (world-aligned), kind by kind
        // a small body cannot take as many or as deep cuts: the facets thin out and sit nearer the tips as the width falls
        double size = Math.min(1, (w - 2) / 8.0);
        if (nPlanes > 0) nPlanes = Math.max(1, (int) Math.round(nPlanes * Math.max(.35, size)));
        for (var sl : slot) sl[3] += (1 - sl[3]) * (1 - size);
        List<double[]> normals = new ArrayList<>();
        for (int i = 0; i < nPlanes; i++) normals.add(facetNormal(kind, slot[i], crown));
        // the support along each normal, in the body frame, sets how far in the cut sits
        double[][] rot = rotation(yaw, tx, tz);
        List<Plane> planes = new ArrayList<>();
        for (int i = 0; i < nPlanes; i++) {
            double[] n = normals.get(i);
            planes.add(new Plane(n[0], n[1], n[2], slot[i][3], true));
        }
        if (flat) {
            double ft = flatTilt;
            double nx = Math.sin(ft) * Math.cos(flatDir), nz = Math.sin(ft) * Math.sin(flatDir), ny = Math.cos(ft);
            planes.add(new Plane(nx, ny, nz, ny * (hv - cy), false));
        }
        Plane joint = null;
        if (wantJoint) {
            double nx = Math.cos(jointAz) * Math.cos(jointTilt), nz = Math.sin(jointAz) * Math.cos(jointTilt), ny = Math.sin(jointTilt);
            double[] n = {nx, ny, nz};
            joint = new Plane(nx, ny, nz, (jointSide ? 1 : -1) * jointOff, true);
        }
        var f = new Form(kind, w, hv, rAlong, rAcross, rUp, cy, offX, offZ, yaw, tx, tz, exponent, warp, seed, List.copyOf(planes), flat, joint, lobeA, phaseA, lobeB, phaseB, lobeC, phaseC);
        return calibrate(f);
    }

    /** An outward facet normal for slot values u0..u2 in [0,1): ROCKFALL near-vertical or near-horizontal joints, LAG mostly vertical slab sides, the rest any. */
    private static double[] facetNormal(Kind kind, double[] s, boolean crown) {
        double az = s[0] * 2 * Math.PI, ny;
        if (crown) {
            // LB-4d: facets always lean back, no facet stands vertical or undercuts (a vertical cut is a straight wall of the slab)
            switch (kind) {
                case ROCKFALL -> ny = s[1] < .6 ? .15 + s[2] * .30 : .55 + s[2] * .35;
                case LAG -> ny = s[1] < .7 ? .20 + s[2] * .35 : .55 + s[2] * .35;
                default -> ny = .12 + s[1] * .80 + (s[2] - .5) * .1;
            }
            // LB-4e: a facet leaning up past ny .5 cuts the top into a long straight tread (a stair of parallel strips); the steep share of the lean is flattened to .20 to .49
            if (ny > .5 && law().ease()) ny = .2 + (ny - .5) * .6;
            ny = Math.max(-.45, Math.min(.98, ny));
            double h = Math.sqrt(1 - ny * ny);
            return new double[]{h * Math.cos(az), ny, h * Math.sin(az)};
        }
        switch (kind) {
            case ROCKFALL -> ny = s[1] < .6 ? (s[2] - .5) * .30 : .86 + s[2] * .12;
            case LAG -> ny = s[1] < .7 ? (s[2] - .5) * .24 : .55 + s[2] * .35;
            default -> ny = -.3 + s[1] * 1.2 + (s[2] - .5) * .1;
        }
        ny = Math.max(-.45, Math.min(.98, ny));
        double h = Math.sqrt(1 - ny * ny);
        return new double[]{h * Math.cos(az), ny, h * Math.sin(az)};
    }

    private static double support(double[] n, double[][] rot, double ra, double ru, double rc) {
        // body-frame components of n: R^T n
        double bx = rot[0][0] * n[0] + rot[1][0] * n[1] + rot[2][0] * n[2];
        double by = rot[0][1] * n[0] + rot[1][1] * n[1] + rot[2][1] * n[2];
        double bz = rot[0][2] * n[0] + rot[1][2] * n[1] + rot[2][2] * n[2];
        return Math.sqrt((ra * bx) * (ra * bx) + (ru * by) * (ru * by) + (rc * bz) * (rc * bz));
    }

    /** R = Ry(yaw) Rx(tiltX) Rz(tiltZ): body axes to world axes (x along, y up, z across). */
    static double[][] rotation(double yaw, double tx, double tz) {
        double cy = Math.cos(yaw), sy = Math.sin(yaw), cx = Math.cos(tx), sx = Math.sin(tx), cz = Math.cos(tz), sz = Math.sin(tz);
        double[][] ry = {{cy, 0, sy}, {0, 1, 0}, {-sy, 0, cy}}, rx = {{1, 0, 0}, {0, cx, -sx}, {0, sx, cx}}, rz = {{cz, -sz, 0}, {sz, cz, 0}, {0, 0, 1}};
        return mul(mul(ry, rx), rz);
    }

    private static double[][] mul(double[][] a, double[][] b) {
        double[][] c = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) for (int k = 0; k < 3; k++) c[i][j] += a[i][k] * b[k][j];
        return c;
    }

    /**
     * Scales the radii so the visible footprint's longest extent lands on the width. Two quick rounds on the noise-free shape
     * (a few rows sampled) get close; then the real voxel set is measured and the radii rescaled until the extent is within
     * the band [W - .6, W + .8] (at most six real passes; the closest pass is kept, and it is also what the cache holds).
     * The cuts, the lobes and the noise take area away or add it, so the ellipse radius alone would not hit W.
     */
    private static Form calibrate(Form f) {
        double target = f.width() + .3;
        for (int round = 0; round < 2; round++) {
            var fr = new Frame(f, 0, 0, 0, true);
            double m = fr.sampledFeret();
            if (m <= 1.01) { f = f.withRadii(f.rAlong() * 1.5, f.rAcross() * 1.5, f.rUp()); continue; }
            double s = Math.max(.6, Math.min(1.8, (target - 1) / (m - 1)));
            if (Math.abs(s - 1) < .03) break;
            f = f.withRadii(f.rAlong() * s, f.rAcross() * s, f.rUp());
        }
        Form best = f; Voxels bestV = null; double bestDev = Double.MAX_VALUE;
        for (int pass = 0; pass < 6; pass++) {
            Voxels v = Voxels.compute(f, KEEP_SHARE);
            double e = v.longExtent(), dev = Math.abs(e - (f.width() + .2));
            if (dev < bestDev) { best = f; bestV = v; bestDev = dev; }
            if (e >= f.width() - .6 && e <= f.width() + .8) break;
            double s = e <= 1.01 ? 1.5 : Math.max(.6, Math.min(1.6, (target - 1) / (e - 1)));
            if (pass >= 2) s = 1 + .6 * (s - 1); // the extent is quantised: damp, then keep the closest pass
            f = f.withRadii(f.rAlong() * s, f.rAcross() * s, f.rUp());
        }
        f = best;
        Voxels v = bestV;
        Voxels.remember(f, v);
        return f;
    }

    // ------------------------------------------------------------------------------------------------------------------
    // Membership
    // ------------------------------------------------------------------------------------------------------------------

    /** The compiled form: trig and thresholds done once for a loop of {@code inside} calls. */
    static final class Frame {
        final Form f; final double[][] rot; final double amp, hi, hiK, loK, ra, rc, ru, k;
        final int nox, noy, noz; final boolean noNoise; final boolean fadeTop = law().fadeTop();
        final Plane[] planes; final Plane joint; final double[] reach; final double jointReach;
        /** LB-4e (crown law only): the batter T and the plane-roughness switch. */
        final double batter; final boolean roughPlanes; final long planeSeed;

        Frame(Form f, int nox, int noy, int noz, boolean noNoise) {
            this.f = f; this.nox = nox; this.noy = noy; this.noz = noz; this.noNoise = noNoise;
            rot = rotation(f.yaw(), f.tiltX(), f.tiltZ());
            amp = noNoise ? 0 : f.amplitude();
            hi = (1 + Math.abs(f.lobeA()) + Math.abs(f.lobeB()) + Math.abs(f.lobeC())) * (1 + amp); k = f.exponent();
            hiK = Math.pow(1 + amp, k); loK = Math.pow(1 - amp, k);
            ra = f.rAlong(); rc = f.rAcross(); ru = f.rUp();
            planes = f.planes().toArray(new Plane[0]); joint = f.joint();
            reach = new double[planes.length];
            for (int i = 0; i < planes.length; i++) reach[i] = planeReach(planes[i]);
            jointReach = joint == null ? 0 : planeReach(joint);
            boolean crown = law().crown();
            batter = crown && law().ease() ? .15 + .15 * ((Noise.mix(f.seed() ^ BATTER_SALT) >>> 11) * 0x1.0p-53) : 0;
            roughPlanes = crown && law().ease() && !noNoise && planes.length > 0;
            planeSeed = f.seed() ^ PLANE_SALT;
        }

        private double planeReach(Plane p) { return support(new double[]{p.nx(), p.ny(), p.nz()}, rot, ra, ru, rc); }

        /** Whether column (i, k) is cut by the joint gap at some height (the gap is a seam of the shape, not a hole in it). */
        boolean inGap(int i, int k) {
            if (joint == null) return false;
            double span = f.rUp() * 1.5 + 2;
            for (int j = (int) Math.floor(f.centreY() - span); j <= (int) Math.ceil(f.centreY() + span); j++)
                if (Math.abs(jointSide(i - f.offX(), j + .5 - f.centreY(), k - f.offZ())) < .5) return true;
            return false;
        }

        /** Signed distance of a centre-relative point from the joint plane (negative side is the near piece). */
        double jointSide(double px, double py, double pz) { return joint.side(px, py, pz, jointReach); }

        /** The raw rule at block (i,j,k) (centre at i, j + .5, k): the envelope, the planes and the joint gap; no centre-column or component rule. */
        boolean inside(int i, int j, int kk) {
            double px = i - f.offX(), py = j + .5 - f.centreY(), pz = kk - f.offZ();
            double qa = rot[0][0] * px + rot[1][0] * py + rot[2][0] * pz;
            double qu = rot[0][1] * px + rot[1][1] * py + rot[2][1] * pz;
            double qc = rot[0][2] * px + rot[1][2] * py + rot[2][2] * pz;
            double b = Math.abs(qu / ru);
            if (b > 1 + amp) return false;
            double a = Math.abs(qa / ra), c = Math.abs(qc / rc);
            if (a > hi || c > hi) return false;
            // the lobing widens or narrows the OUTLINE only: the height stays the table's
            double m = Math.max(.35, 1 + f.lobe(px, pz)) * (1 - batter * Math.max(0, qu / ru));
            double v = Math.pow(a / m, k) + Math.pow(c / m, k) + Math.pow(b, k);
            if (v > hiK) return false;
            if (v > loK) {
                double w = warpAt(i + nox, j + noy, kk + noz);
                // LB-4b, the cause of the pits and planter tops: the warp (down to 1.1 blocks wide) used to reach the cap too, so it dipped a flat top
                // and a dome under their own plane and left a trench with a rim round it. Where the envelope faces up (the vertical term is most of v)
                // the warp fades out, so the outline stays ragged and the top stays whole.
                if (fadeTop) { double up = Math.pow(b, k) / v; w *= 1 - up * up; }
                if (v > Math.pow(1 + amp * w, k)) return false;
            }
            double rough = roughPlanes ? PLANE_NOISE * Noise.value(planeSeed, (i + nox) / 3.3, (j + noy) / 4.0, (kk + noz) / 3.3) : 0;
            for (int q = 0; q < planes.length; q++) if (planes[q].side(px, py, pz, reach[q]) > rough) return false;
            if (joint != null && Math.abs(jointSide(px, py, pz)) < .5) return false;
            return true;
        }

        double warpAt(int x, int y, int z) {
            long s = f.seed() ^ NOISE_SALT;
            // horizontal wavelengths 2.3 and 1.1 (the ragged cell-by-cell outline of a block rock), vertical 3.2 and 4: a dome is not a field of stubs
            double fine = Noise.value(s, x / NOISE_WAVELENGTH, y / 3.2, z / NOISE_WAVELENGTH);
            double coarse = Noise.value(s + 0x632be59bd9b4e019L, x / 5.6, y / 5.6, z / 5.6);
            double cell = Noise.value(s + 0x2545F4914F6CDD1DL, x / 1.1, y / 4.0, z / 1.1);
            return (fine + .6 * coarse + .8 * cell) / 2.4;
        }

        /** Conservative local box: {minI, maxI, minJ, maxJ, minK, maxK}. */
        int[] box() {
            double tilt = Math.hypot(f.tiltX(), f.tiltZ());
            double rh = Math.max(ra, rc) * hi, rv = ru * (1 + amp);
            double h = rh + rv * Math.sin(tilt) + 1.5, v = rv + rh * Math.sin(tilt) + 1.5;
            int r = (int) Math.ceil(h);
            return new int[]{-r, r, (int) Math.floor(f.centreY() - v), (int) Math.ceil(f.centreY() + v), -r, r};
        }

        /** Feret extent (block centres' projection range + 1, max over 12 directions) of the columns holding rock at a few rows over the foot plane. */
        double sampledFeret() {
            int[] b = box();
            int[] rows = {0, Math.max(0, (int) Math.floor(f.centreY())), Math.max(0, f.visibleHeight() / 2), Math.max(0, f.visibleHeight() - 1)};
            int n = 0;
            int[] is = new int[(b[1] - b[0] + 1) * (b[5] - b[4] + 1)], ks = new int[is.length];
            for (int i = b[0]; i <= b[1]; i++) for (int kk = b[4]; kk <= b[5]; kk++) {
                boolean any = false;
                for (int j : rows) if (inside(i, j, kk)) { any = true; break; }
                if (any) { is[n] = i; ks[n] = kk; n++; }
            }
            return feret(is, ks, n);
        }
    }

    /** The share of the largest component a piece needs to be kept, for this Form. */
    public static double keepShare(Form f) { return f.joint() != null ? JOINT_KEEP_SHARE : KEEP_SHARE; }

    /** Block-for-block membership of the raw rule (envelope, planes, flat top, joint gap) with the warp noise anchored at {@code noiseOrigin}: (0,0,0) for every real caller. */
    public static boolean inside(Form f, int di, int dj, int dk, int noiseOriginI, int noiseOriginJ, int noiseOriginK) {
        return new Frame(f, noiseOriginI, noiseOriginJ, noiseOriginK, false).inside(di, dj, dk);
    }

    /** Whether column (i, k) of a corestone split lies in the one-block joint gap at some height (the gap is a seam of the shape, not a hole in it). */
    public static boolean inJointGap(Form f, int i, int k) {
        return f != null && f.joint() != null && new Frame(f, 0, 0, 0, true).inGap(i, k);
    }

    /** {@link #inside(Form, int, int, int, int, int, int)} with the body-local noise origin. */
    public static boolean inside(Form f, int di, int dj, int dk) { return inside(f, di, dj, dk, 0, 0, 0); }

    /** Longest projected extent over 12 directions of a set of columns: range of the block centres' projection plus one block. */
    public static double feret(int[] is, int[] ks, int n) {
        if (n == 0) return 0;
        double best = 0;
        for (int a = 0; a < 12; a++) {
            double th = a * Math.PI / 12, c = Math.cos(th), s = Math.sin(th), lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (int q = 0; q < n; q++) { double p = is[q] * c + ks[q] * s; if (p < lo) lo = p; if (p > hi) hi = p; }
            best = Math.max(best, hi - lo + 1);
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------------------------
    // The voxel set
    // ------------------------------------------------------------------------------------------------------------------

    /** Sentinel for "no rock in this column". */
    public static final int NONE = Integer.MIN_VALUE;

    /** The kept voxels of one Form, in body-local offsets. Immutable after construction. */
    public static final class Voxels {
        private final int minI, minJ, minK, si, sj, sk, count, maxJ;
        private final BitSet bits;
        private final int[] lowest, highest;
        // Built lazily and shared through the static LRU between worldgen threads: each is built into a local and published once
        // through a volatile write, so a reader never sees a half-built array (two threads may both build; the results are equal).
        private volatile int[][] topCells, shellCells;
        private volatile int[] depth;
        /** LB-6c2b: the body before the rough pass (the LB-4e body), for the strict gully rule; null when the pass changed nothing (then this body is its own). */
        private Voxels pre;

        private Voxels(int minI, int minJ, int minK, int si, int sj, int sk, BitSet bits) {
            this.minI = minI; this.minJ = minJ; this.minK = minK; this.si = si; this.sj = sj; this.sk = sk; this.bits = bits;
            lowest = new int[si * sk]; highest = new int[si * sk];
            Arrays.fill(lowest, NONE); Arrays.fill(highest, NONE);
            int top = Integer.MIN_VALUE, n = 0;
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) {
                int y = minJ + x % sj, col = x / sj;
                n++;
                if (lowest[col] == NONE || y < lowest[col]) lowest[col] = y;
                if (highest[col] == NONE || y > highest[col]) highest[col] = y;
                if (y > top) top = y;
            }
            maxJ = top; count = n;
        }

        private int index(int i, int j, int k) { return ((i - minI) * sk + (k - minK)) * sj + (j - minJ); }
        private int col(int i, int k) { return (i - minI) * sk + (k - minK); }

        public boolean contains(int i, int j, int k) {
            if (i < minI || i >= minI + si || j < minJ || j >= minJ + sj || k < minK || k >= minK + sk) return false;
            return bits.get(index(i, j, k));
        }
        public int count() { return count; }
        public int minI() { return minI; }
        public int maxI() { return minI + si - 1; }
        public int minJ() { return minJ; }
        public int maxJ() { return maxJ; }
        public int minK() { return minK; }
        public int maxK() { return minK + sk - 1; }
        /** Lowest rock j in the column, or {@link #NONE}. */
        public int lowest(int i, int k) {
            if (i < minI || i >= minI + si || k < minK || k >= minK + sk) return NONE;
            return lowest[col(i, k)];
        }
        /** Highest rock j in the column, or {@link #NONE}. */
        public int highest(int i, int k) {
            if (i < minI || i >= minI + si || k < minK || k >= minK + sk) return NONE;
            return highest[col(i, k)];
        }
        /** Visible height: blocks of rock over the foot plane at the tallest column (maxJ + 1, at least 0). */
        public int visibleHeight() { return Math.max(0, maxJ + 1); }

        /** Columns holding rock at j &gt;= 0 (the footprint a player sees), as {i, k} pairs. */
        public int[][] footprint() {
            List<int[]> out = new ArrayList<>();
            for (int i = minI; i < minI + si; i++) for (int k = minK; k < minK + sk; k++) if (highest(i, k) != NONE && highest(i, k) >= 0) out.add(new int[]{i, k});
            return out.toArray(new int[0][]);
        }
        /** Longest horizontal extent of the visible footprint ({@link BoulderBody#feret}). */
        public double longExtent() {
            var fp = footprint();
            int[] is = new int[fp.length], ks = new int[fp.length];
            for (int q = 0; q < fp.length; q++) { is[q] = fp[q][0]; ks[q] = fp[q][1]; }
            return feret(is, ks, fp.length);
        }
        /** Fill ratio: voxels over the volume of their bounding box. */
        public double fill() {
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE, c = Integer.MAX_VALUE, d = Integer.MIN_VALUE, e = Integer.MAX_VALUE, g = Integer.MIN_VALUE;
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) {
                int y = minJ + x % sj, cc = x / sj, i = minI + cc / sk, k = minK + cc % sk;
                a = Math.min(a, i); b = Math.max(b, i); c = Math.min(c, y); d = Math.max(d, y); e = Math.min(e, k); g = Math.max(g, k);
            }
            return count / (double) ((b - a + 1) * (d - c + 1) * (g - e + 1));
        }
        /** Share of the voxels that lie under the foot plane (j &lt; 0). */
        public double buriedShare() {
            int n = 0;
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) if (minJ + x % sj < 0) n++;
            return count == 0 ? 0 : n / (double) count;
        }

        /**
         * A top cell (3.6): a voxel at j &gt;= 0 with air above it whose four neighbour columns' tops are within one block of it. A
         * neighbour column with no rock counts as ground (top at j = -1), so the lip of a tall body is never a top cell. As {i, j, k}.
         */
        public int[][] topCells() {
            int[][] cached = topCells;
            if (cached != null) return cached;
            List<int[]> out = new ArrayList<>();
            for (int i = minI; i < minI + si; i++) for (int k = minK; k < minK + sk; k++) for (int j = Math.max(0, lowest(i, k) == NONE ? 0 : lowest(i, k)); j <= (highest(i, k) == NONE ? -1 : highest(i, k)); j++)
                if (isTopCell(i, j, k)) out.add(new int[]{i, j, k});
            return topCells = out.toArray(new int[0][]);
        }
        /**
         * The top faces (LB-4d): for every footprint column, the cell just above its highest rock voxel, as {i, j, k} with j &gt;= 1. Outline columns and step tops
         * are included (unlike {@link #topCells()}, whose rule drops every column that falls off the body, so a dressing over it always has a bare ring).
         */
        public int[][] topFaces() {
            List<int[]> out = new ArrayList<>();
            for (int i = minI; i < minI + si; i++) for (int k = minK; k < minK + sk; k++) {
                int t = highest(i, k);
                if (t != NONE && t >= 0) out.add(new int[]{i, t + 1, k});
            }
            return out.toArray(new int[0][]);
        }
        public boolean isTopCell(int i, int j, int k) {
            if (j < 0 || !contains(i, j, k) || contains(i, j + 1, k)) return false;
            return near(highest(i + 1, k), j) && near(highest(i - 1, k), j) && near(highest(i, k + 1), j) && near(highest(i, k - 1), j);
        }
        private static boolean near(int top, int j) { return Math.abs((top == NONE ? -1 : top) - j) <= 1; }

        /** The surface shell: voxels at j &gt;= 0 with air above or at a side (the bottom face is ground). As {i, j, k}. */
        public int[][] shellCells() {
            int[][] cached = shellCells;
            if (cached != null) return cached;
            List<int[]> out = new ArrayList<>();
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) {
                int j = minJ + x % sj, cc = x / sj, i = minI + cc / sk, k = minK + cc % sk;
                if (isShell(i, j, k)) out.add(new int[]{i, j, k});
            }
            return shellCells = out.toArray(new int[0][]);
        }
        public boolean isShell(int i, int j, int k) {
            return j >= 0 && contains(i, j, k) && (!contains(i, j + 1, k) || !contains(i + 1, j, k) || !contains(i - 1, j, k) || !contains(i, j, k + 1) || !contains(i, j, k - 1));
        }
        /** Steps (6-connected, inside the body) from the nearest shell voxel: 0 on the shell, 1 one block in; -1 outside the body. */
        public int depth(int i, int j, int k) {
            if (!contains(i, j, k)) return -1;
            int[] dep = depth;
            if (dep == null) {
                dep = new int[si * sj * sk];
                Arrays.fill(dep, -1);
                int[] queue = new int[count]; int head = 0, tail = 0;
                for (var c : shellCells()) { dep[index(c[0], c[1], c[2])] = 0; queue[tail++] = index(c[0], c[1], c[2]); }
                int[][] d = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
                while (head < tail) {
                    int x = queue[head++], y = x % sj, cc = x / sj, ci = cc / sk, ck = cc % sk;
                    for (var o : d) {
                        int ni = ci + o[0], nj = y + o[1], nk = ck + o[2];
                        if (ni < 0 || ni >= si || nj < 0 || nj >= sj || nk < 0 || nk >= sk) continue;
                        int idx = (ni * sk + nk) * sj + nj;
                        if (bits.get(idx) && dep[idx] < 0) { dep[idx] = dep[x] + 1; queue[tail++] = idx; }
                    }
                }
                depth = dep; // published once, fully built
            }
            return dep[index(i, j, k)];
        }

        /** The voxels as packed longs ((i + 512) &lt;&lt; 40 | (j + 512) &lt;&lt; 20 | (k + 512)), for set comparisons in tests and previews. */
        public long[] packed() {
            long[] out = new long[count]; int n = 0;
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) {
                int j = minJ + x % sj, cc = x / sj, i = minI + cc / sk, k = minK + cc % sk;
                out[n++] = pack(i, j, k);
            }
            Arrays.sort(out);
            return out;
        }

        private static final Map<Form, Voxels> CACHE = new LinkedHashMap<>(LRU, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Form, Voxels> e) { return size() > LRU; }
        };

        /** The kept voxel set of the Form, computed once and cached (LRU {@value #LRU}). */
        public static Voxels of(Form f) {
            if (OVERRIDE.get() != null) return compute(f, KEEP_SHARE);
            synchronized (CACHE) { var hit = CACHE.get(f); if (hit != null) return hit; }
            var v = compute(f, KEEP_SHARE);
            synchronized (CACHE) { CACHE.put(f, v); }
            return v;
        }

        /** Puts a set computed for the Form into the cache. */
        static void remember(Form f, Voxels v) {
            if (OVERRIDE.get() != null) return;
            synchronized (CACHE) { CACHE.put(f, v); }
        }

        /**
         * The voxel set of the Form laid with its centre column at world (wx, wy = foot plane, wz). The body is the same wherever it
         * is laid: the world position moves the body and never reaches the noise (BOULDERS.md 5.4), so this is {@link #of}.
         */
        public static Voxels at(Form f, int wx, int wy, int wz) { return of(f); }

        /** Uncached. {@code keepShare} 0 keeps every component (a revert-proof knob; real callers use {@link #KEEP_SHARE}). */
        public static Voxels compute(Form f, double keepShare) { return compute(f, keepShare, 0, 0, 0); }

        /** Uncached, with the warp noise anchored at an origin (always (0,0,0) for a real caller: body-local noise). */
        public static Voxels compute(Form f, double keepShare, int nox, int noy, int noz) { return compute(f, keepShare, nox, noy, noz, true); }

        /** The body as the law alone makes it: no chip pass (for the test that looks through the chip at the exponent, facets and warp). */
        public static Voxels computeUnchipped(Form f) { return compute(f, KEEP_SHARE, 0, 0, 0, false); }

        private static Voxels compute(Form f, double keepShare, int nox, int noy, int noz, boolean chipIt) {
            var fr = new Frame(f, nox, noy, noz, false);
            keepShare = keepShare > 0 && f.joint() != null ? Math.min(keepShare, JOINT_KEEP_SHARE) : keepShare;
            int[] b = fr.box();
            int si = b[1] - b[0] + 1, sj = b[3] - b[2] + 1, sk = b[5] - b[4] + 1;
            BitSet raw = new BitSet(si * sj * sk);
            for (int i = b[0]; i <= b[1]; i++) for (int k = b[4]; k <= b[5]; k++) for (int j = b[2]; j <= b[3]; j++)
                if (fr.inside(i, j, k)) raw.set(((i - b[0]) * sk + (k - b[4])) * sj + (j - b[2]));
            // the centre column is always rock between its lowest and highest raw voxel (a joint gap may still take it)
            int cLo = Integer.MAX_VALUE, cHi = Integer.MIN_VALUE;
            for (int j = b[2]; j <= b[3]; j++) if (raw.get(((0 - b[0]) * sk + (0 - b[4])) * sj + (j - b[2]))) { cLo = Math.min(cLo, j); cHi = Math.max(cHi, j); }
            if (cLo == Integer.MAX_VALUE) { cLo = cHi = (int) Math.floor(f.centreY()); }
            for (int j = cLo; j <= cHi; j++) if (f.joint() == null || Math.abs(fr.jointSide(-f.offX(), j + .5 - f.centreY(), -f.offZ())) >= .5) raw.set(((0 - b[0]) * sk + (0 - b[4])) * sj + (j - b[2]));
            BitSet kept = keepComponents(raw, si, sj, sk, keepShare);
            boolean solid = chipIt && law().solidify();
            if (solid) kept = solidify(kept, si, sj, sk, b[0], b[2], b[4], fr);
            if (chipIt) kept = chip(kept, si, sj, sk, b[0], b[2], b[4], f);
            kept = keepComponents(kept, si, sj, sk, keepShare);
            if (solid) kept = solidify(kept, si, sj, sk, b[0], b[2], b[4], fr);
            if (keepShare > 0 && f.joint() == null) ensureCentre(kept, si, sj, sk, b[0], b[2], b[4]);
            BitSet smooth = kept;
            if (chipIt && law().rough()) kept = roughen(kept, si, sj, sk, b[0], b[2], b[4], f);
            var out = new Voxels(b[0], b[2], b[4], si, sj, sk, kept).trimmed();
            if (kept != smooth) out.pre = new Voxels(b[0], b[2], b[4], si, sj, sk, smooth).trimmed();   // the pre-rough body rides on the result (trimmed() makes a new one, so it is set here)
            return out;
        }

        /** The body before the rough pass: the LB-4e voxels. The body itself when the pass left it alone (W &lt;= 6, a body left at base, or the rough law off). */
        public Voxels preRough() { return pre == null ? this : pre; }

        /** Same voxels in a tight box (the scratch box is the analytic bound and mostly empty). */
        private Voxels trimmed() {
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE, c = Integer.MAX_VALUE, d = Integer.MIN_VALUE, e = Integer.MAX_VALUE, g = Integer.MIN_VALUE;
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) {
                int y = minJ + x % sj, cc = x / sj, i = minI + cc / sk, k = minK + cc % sk;
                a = Math.min(a, i); b = Math.max(b, i); c = Math.min(c, y); d = Math.max(d, y); e = Math.min(e, k); g = Math.max(g, k);
            }
            if (a == Integer.MAX_VALUE) return this;
            int ni = b - a + 1, nj = d - c + 1, nk = g - e + 1;
            BitSet nb = new BitSet(ni * nj * nk);
            for (int x = bits.nextSetBit(0); x >= 0; x = bits.nextSetBit(x + 1)) {
                int y = minJ + x % sj, cc = x / sj, i = minI + cc / sk, k = minK + cc % sk;
                nb.set(((i - a) * nk + (k - e)) * nj + (y - c));
            }
            return new Voxels(a, c, e, ni, nj, nk, nb);
        }
    }

    /**
     * The solid-lump guard (LB-4b): a boulder is a lump, never a ring, a C or a planter. Over the bounding rectangle of the visible footprint, with a
     * column's top the highest rock j >= 0 (-1 for none), a column that lies at least one block below the highest column on BOTH sides of it along its
     * plan row, or along its plan column, is raised to the lower of the two (a notch in the outline, a pit, a trench). Raised columns are filled solid
     * from their old top up (an empty column from the lowest rock beside it), so nothing floats; joint-gap columns are left alone (the split is the
     * shape). It only adds voxels, only inside the rectangle, and runs to a fixed point (raising a column can only lift the others' bounds).
     */
    private static BitSet solidify(BitSet kept, int si, int sj, int sk, int minI, int minJ, int minK, Frame fr) {
        int[][] top = new int[si][sk], hi = new int[si][sk], lo = new int[si][sk];
        int ri0 = Integer.MAX_VALUE, ri1 = Integer.MIN_VALUE, rk0 = Integer.MAX_VALUE, rk1 = Integer.MIN_VALUE;
        for (int i = 0; i < si; i++) for (int k = 0; k < sk; k++) {
            int base = (i * sk + k) * sj;
            int first = kept.nextSetBit(base);
            if (first < 0 || first >= base + sj) { hi[i][k] = Integer.MIN_VALUE; lo[i][k] = Integer.MAX_VALUE; top[i][k] = -1; continue; }
            hi[i][k] = minJ + kept.previousSetBit(base + sj - 1) - base; lo[i][k] = minJ + first - base;
            top[i][k] = hi[i][k] >= 0 ? hi[i][k] : -1;
            if (top[i][k] >= 0) { ri0 = Math.min(ri0, i); ri1 = Math.max(ri1, i); rk0 = Math.min(rk0, k); rk1 = Math.max(rk1, k); }
        }
        if (ri0 > ri1) return kept;
        boolean[][] gap = new boolean[si][sk];
        if (fr.joint != null) for (int i = ri0; i <= ri1; i++) for (int k = rk0; k <= rk1; k++) gap[i][k] = fr.inGap(minI + i, minK + k);
        BitSet cur = (BitSet) kept.clone();
        int[] need = new int[Math.max(ri1 - ri0, rk1 - rk0) + 1];
        for (int pass = 0; pass < 64; pass++) {
            boolean changed = false;
            int[][] want = new int[si][sk];
            for (var r : want) Arrays.fill(r, -1);
            for (int k = rk0; k <= rk1; k++) {                      // rows (along i)
                int run = -1;
                for (int i = ri0; i <= ri1; i++) { need[i - ri0] = run; run = Math.max(run, top[i][k]); }
                run = -1;
                for (int i = ri1; i >= ri0; i--) { want[i][k] = Math.max(want[i][k], Math.min(need[i - ri0], run)); run = Math.max(run, top[i][k]); }
            }
            for (int i = ri0; i <= ri1; i++) {                      // columns (along k)
                int run = -1;
                for (int k = rk0; k <= rk1; k++) { need[k - rk0] = run; run = Math.max(run, top[i][k]); }
                run = -1;
                for (int k = rk1; k >= rk0; k--) { want[i][k] = Math.max(want[i][k], Math.min(need[k - rk0], run)); run = Math.max(run, top[i][k]); }
            }
            for (int i = ri0; i <= ri1; i++) for (int k = rk0; k <= rk1; k++) {
                if (gap[i][k] || want[i][k] <= top[i][k]) continue;
                int from;
                if (hi[i][k] != Integer.MIN_VALUE) from = hi[i][k] + 1;
                else {
                    int low = 0;
                    int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                    for (var o : nb) { int ni = i + o[0], nk = k + o[1]; if (ni >= 0 && nk >= 0 && ni < si && nk < sk && lo[ni][nk] != Integer.MAX_VALUE) low = Math.min(low, lo[ni][nk]); }
                    from = low;
                    lo[i][k] = low;
                }
                int base = (i * sk + k) * sj;
                for (int j = Math.max(from, minJ); j <= want[i][k]; j++) cur.set(base + j - minJ);
                hi[i][k] = want[i][k]; top[i][k] = want[i][k];
                changed = true;
            }
            if (!changed) break;
        }
        return cur;
    }

    // ---- LB-6c2: rough tops (BOULDERS.md 6.1) ---------------------------------------------------------------------------

    /** Bodies narrower than this keep the LB-4e voxels exactly (12% of bodies are W &gt;= 7). */
    public static final int ROUGH_MIN_WIDTH = 7;
    private static final long ROUGH_SALT = 0x2D7B5E91C4A38F16L;
    /** The share of the eligible columns the pass moves (half up, half down): .24 at W 7-8, .32 at W 9-10, .40 at W 11-13. */
    public static double roughShare(int w) { return w >= 11 ? .40 : w >= 9 ? .32 : .24; }
    /** The roughDips bars (6.1 rule 2, final map): a line dip at most this deep, a 4-connected dip component at most this many cells, all dip cells at most this share of the footprint. */
    public static final int DIP_MAX_DEPTH = 1, DIP_MAX_COMPONENT = 6;
    public static final double DIP_MAX_SHARE = .15;

    /**
     * The rough pass (6.1). Works on the top map of the footprint's bounding rectangle, up-facing surfaces only: a column goes up or down one block, or stays.
     * (a) the ups and downs by a body-local value field, (b) a priority flood raises any enclosed column to its spill level, (c) while the net voxels are
     * above zero the weakest up goes and the flood runs again, (d) while the final map breaks the roughDips bars the largest offending dip component goes back
     * to base; a body that still fails stays at base, (e) the net is asserted. Flanks, outline and foot are untouched.
     * Deviation from 6.1 (LB-6c2b, recorded): an up keeps one under the top course (t0 + 1 &lt; top j, not t0 + 1 &lt;= top j), so the top course never widens and noBoxOrSlabSilhouette keeps its bar.
     */
    private static BitSet roughen(BitSet kept, int si, int sj, int sk, int minI, int minJ, int minK, Form f) {
        if (f.width() < ROUGH_MIN_WIDTH) return kept;
        int[][] hiAll = new int[si][sk];
        int ri0 = Integer.MAX_VALUE, ri1 = Integer.MIN_VALUE, rk0 = Integer.MAX_VALUE, rk1 = Integer.MIN_VALUE, topJ = -1;
        for (int i = 0; i < si; i++) for (int k = 0; k < sk; k++) {
            int base = (i * sk + k) * sj, last = kept.previousSetBit(base + sj - 1);
            int hi = last < base ? -1 : minJ + last - base;
            hiAll[i][k] = hi;
            if (hi >= 0) { ri0 = Math.min(ri0, i); ri1 = Math.max(ri1, i); rk0 = Math.min(rk0, k); rk1 = Math.max(rk1, k); topJ = Math.max(topJ, hi); }
        }
        if (ri0 > ri1) return kept;
        final int w = ri1 - ri0 + 1, h = rk1 - rk0 + 1;
        int[][] t0 = new int[w][h]; boolean[][] gap = new boolean[w][h];
        Frame fr = f.joint() == null ? null : new Frame(f, 0, 0, 0, true);
        int cols = 0;
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) {
            t0[i][k] = hiAll[ri0 + i][rk0 + k];
            if (fr != null) gap[i][k] = fr.inGap(minI + ri0 + i, minK + rk0 + k);
            if (t0[i][k] >= 0 && !gap[i][k]) cols++;
        }
        // the field, over body-local columns
        long s1 = f.seed() ^ ROUGH_SALT, s2 = Noise.mix(s1 + 0x632be59bd9b4e019L);
        double[][] fld = new double[w][h];
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) {
            double x = minI + ri0 + i, z = minK + rk0 + k;
            fld[i][k] = .7 * Noise.value(s1, x / 3.2, 0, z / 3.2) + .3 * Noise.value(s2, x / 1.7, 0, z / 1.7);
        }
        // eligible columns: every neighbour inside the footprint is within 2 of it (a neighbour outside does not count, so the rim moves); no joint gap on or beside it
        int[][] n8 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        List<int[]> elig = new ArrayList<>();
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) {
            if (t0[i][k] < 0 || gap[i][k]) continue;
            boolean ok = true;
            for (var o : n8) {
                int a = i + o[0], b = k + o[1];
                if (a < 0 || b < 0 || a >= w || b >= h) continue;
                if (gap[a][b] && (o[0] == 0 || o[1] == 0)) { ok = false; break; }
                if (t0[a][b] >= 0 && Math.abs(t0[a][b] - t0[i][k]) > 2) { ok = false; break; }
            }
            if (ok) elig.add(new int[]{i, k});
        }
        long[] tie = new long[w * h];
        for (int q = 0; q < tie.length; q++) tie[q] = Noise.mix(s1 ^ (q * 0x9E3779B97F4A7C15L));
        elig.sort((p, q) -> { int c = Double.compare(fld[p[0]][p[1]], fld[q[0]][q[1]]); return c != 0 ? c : Long.compare(tie[p[0] * h + p[1]], tie[q[0] * h + q[1]]); });
        int n = (int) Math.round(roughShare(f.width()) / 2 * elig.size());
        int[][] delta = new int[w][h];
        List<int[]> ups = new ArrayList<>();
        for (int q = elig.size() - 1; q >= 0 && ups.size() < n; q--) {
            var c = elig.get(q);
            if (t0[c[0]][c[1]] + 1 < topJ) { delta[c[0]][c[1]] = 1; ups.add(c); }   // an up stays under the top course: the top course never widens (BoulderBodyTests.noBoxOrSlabSilhouette keeps its bar)
        }
        for (int q = 0, downs = 0; q < elig.size() && downs < n; q++) {
            var c = elig.get(q);
            int i = c[0], k = c[1], t = t0[i][k];
            if (delta[i][k] != 0 || t < 1 || !kept.get(((ri0 + i) * sk + rk0 + k) * sj + (t - 1 - minJ))) continue;
            boolean skip = false;
            for (int d = 0; d < 4; d++) {
                int a = i + n8[d][0], b = k + n8[d][1];
                if (a < 0 || b < 0 || a >= w || b >= h) continue;
                if (delta[a][b] > 0) skip = true;                       // a down beside an up is skipped
                // a neighbour whose voxel at this height hangs from this column (nothing under it) would be cut off
                if (t0[a][b] >= t && !kept.get(((ri0 + a) * sk + rk0 + b) * sj + (t - 1 - minJ))) skip = true;
            }
            if (skip) continue;
            delta[i][k] = -1; downs++;
        }
        // at least one column stays at the top j
        int[] keep = null; boolean anyTop = false;
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) if (t0[i][k] == topJ) {
            if (delta[i][k] >= 0) anyTop = true;
            else if (keep == null || fld[i][k] > fld[keep[0]][keep[1]]) keep = new int[]{i, k};
        }
        if (!anyTop && keep != null) delta[keep[0]][keep[1]] = 0;

        int[][] fin = settle(t0, delta, ups, gap, w, h, fld);
        boolean good = false;
        for (int guard = 0; guard < 80 && !good; guard++) {
            var bad = badDips(fin, gap, w, h, cols);
            if (bad == null) { good = true; break; }
            for (var c : bad) delta[c[0]][c[1]] = 0;
            fin = settle(t0, delta, ups, gap, w, h, fld);
        }
        if (!good) fin = t0;
        int net = 0;
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) if (t0[i][k] >= 0) net += fin[i][k] - t0[i][k];
        if (net > 0) fin = t0;                                       // (e): the fill bars hold
        BitSet out = apply(kept, t0, fin, w, h, ri0, rk0, sj, sk, minJ);
        if (fin != t0 && components(out, si, sj, sk) != components(kept, si, sj, sk)) out = kept;   // a down never cuts a piece off
        return out;
    }

    private static BitSet apply(BitSet kept, int[][] t0, int[][] fin, int w, int h, int ri0, int rk0, int sj, int sk, int minJ) {
        BitSet out = (BitSet) kept.clone();
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) {
            if (t0[i][k] < 0 || fin[i][k] == t0[i][k]) continue;
            int base = ((ri0 + i) * sk + rk0 + k) * sj;
            if (fin[i][k] > t0[i][k]) for (int j = t0[i][k] + 1; j <= fin[i][k]; j++) out.set(base + j - minJ);
            else for (int j = fin[i][k] + 1; j <= t0[i][k]; j++) out.clear(base + j - minJ);
        }
        return out;
    }

    /** Steps (b) and (c): base plus the deltas, flooded; while the net is above zero the weakest up (the lowest field) goes and the flood runs again. */
    private static int[][] settle(int[][] t0, int[][] delta, List<int[]> ups, boolean[][] gap, int w, int h, double[][] fld) {
        while (true) {
            int[][] t = new int[w][h];
            for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) t[i][k] = t0[i][k] < 0 ? -1 : t0[i][k] + delta[i][k];
            int[][] level = spill(t, w, h);
            int net = 0;
            for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) {
                if (t0[i][k] < 0) continue;
                if (!gap[i][k] && level[i][k] > t[i][k]) t[i][k] = level[i][k];
                net += t[i][k] - t0[i][k];
            }
            if (net <= 0) return t;
            int[] weakest = null;
            for (var c : ups) if (delta[c[0]][c[1]] > 0 && (weakest == null || fld[c[0]][c[1]] < fld[weakest[0]][weakest[1]])) weakest = c;
            if (weakest == null) return t;
            delta[weakest[0]][weakest[1]] = 0;
        }
    }

    /** The water level a priority flood from the border of the rectangle gives every column (an empty column counts as -1). */
    private static int[][] spill(int[][] t, int w, int h) {
        int[][] level = new int[w][h];
        for (var r : level) Arrays.fill(r, Integer.MAX_VALUE);
        var pq = new java.util.PriorityQueue<int[]>((a, b) -> Integer.compare(a[0], b[0]));
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) if (i == 0 || k == 0 || i == w - 1 || k == h - 1) { level[i][k] = t[i][k]; pq.add(new int[]{t[i][k], i, k}); }
        int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        boolean[][] done = new boolean[w][h];
        while (!pq.isEmpty()) {
            var c = pq.poll();
            if (done[c[1]][c[2]]) continue;
            done[c[1]][c[2]] = true;
            for (var o : d) {
                int i = c[1] + o[0], k = c[2] + o[1];
                if (i < 0 || k < 0 || i >= w || k >= h || done[i][k]) continue;
                int lv = Math.max(t[i][k], c[0]);
                if (lv < level[i][k]) { level[i][k] = lv; pq.add(new int[]{lv, i, k}); }
            }
        }
        return level;
    }

    /**
     * The roughDips bars on a top map (6.1 rule 2). A line dip is a cell with a cell at least one block higher on both sides along its plan row or its plan column; its depth is the
     * lower of the two higher sides over the cell. Null when the map holds: no dip deeper than {@link #DIP_MAX_DEPTH}, no 4-connected dip component over {@link #DIP_MAX_COMPONENT} cells,
     * dip cells at most {@link #DIP_MAX_SHARE} of the {@code footprint} columns. Otherwise the cells of the largest offending component.
     */
    static List<int[]> badDips(int[][] t, boolean[][] gap, int w, int h, int footprint) {
        int[][] depth = new int[w][h];
        for (int k = 0; k < h; k++) {
            int[] line = new int[w];
            for (int i = 0; i < w; i++) line[i] = t[i][k];
            int[] dd = lineDepth(line);
            for (int i = 0; i < w; i++) if (!gap[i][k]) depth[i][k] = Math.max(depth[i][k], dd[i]);
        }
        for (int i = 0; i < w; i++) {
            int[] dd = lineDepth(t[i]);
            for (int k = 0; k < h; k++) if (!gap[i][k]) depth[i][k] = Math.max(depth[i][k], dd[k]);
        }
        int dips = 0;
        boolean[][] seen = new boolean[w][h];
        List<int[]> worst = null, largest = null;
        int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) {
            if (depth[i][k] == 0) continue;
            dips++;
            if (seen[i][k]) continue;
            List<int[]> comp = new ArrayList<>(); comp.add(new int[]{i, k}); seen[i][k] = true;
            boolean deep = false;
            for (int q = 0; q < comp.size(); q++) {
                var c = comp.get(q);
                if (depth[c[0]][c[1]] > DIP_MAX_DEPTH) deep = true;
                for (var o : d) {
                    int a = c[0] + o[0], b = c[1] + o[1];
                    if (a >= 0 && b >= 0 && a < w && b < h && depth[a][b] > 0 && !seen[a][b]) { seen[a][b] = true; comp.add(new int[]{a, b}); }
                }
            }
            if (largest == null || comp.size() > largest.size()) largest = comp;
            if ((deep || comp.size() > DIP_MAX_COMPONENT) && (worst == null || comp.size() > worst.size())) worst = comp;
        }
        if (worst != null) return worst;
        if (dips > DIP_MAX_SHARE * footprint) return largest;
        return null;
    }

    private static int[] lineDepth(int[] line) {
        int n = line.length;
        int[] left = new int[n], right = new int[n], out = new int[n];
        int run = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) { left[i] = run; run = Math.max(run, line[i]); }
        run = Integer.MIN_VALUE;
        for (int i = n - 1; i >= 0; i--) { right[i] = run; run = Math.max(run, line[i]); }
        for (int i = 0; i < n; i++) if (left[i] != Integer.MIN_VALUE && right[i] != Integer.MIN_VALUE && left[i] >= line[i] + 1 && right[i] >= line[i] + 1) out[i] = Math.min(left[i], right[i]) - line[i];
        return out;
    }

    /**
     * The centre column is rock (the stage seats on the ground at the body's centre). The noise can carve the middle out of a
     * very small body and the sliver rule then drops the lone forced block; a column empty after all that is filled between the
     * rows its rock neighbours share, so it joins the body instead of floating beside it.
     */
    private static void ensureCentre(BitSet kept, int si, int sj, int sk, int minI, int minJ, int minK) {
        int ci = -minI, ck = -minK;
        java.util.function.IntBinaryOperator idx = (i, k) -> (i * sk + k) * sj;
        int base = idx.applyAsInt(ci, ck);
        if (kept.nextSetBit(base) >= 0 && kept.nextSetBit(base) < base + sj) return;
        int lo = Integer.MIN_VALUE, hi = Integer.MAX_VALUE, found = 0, sum = 0;
        int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (var o : nb) {
            int b = idx.applyAsInt(ci + o[0], ck + o[1]);
            int first = kept.nextSetBit(b);
            if (first < 0 || first >= b + sj) continue;
            int last = kept.previousSetBit(b + sj - 1);
            found++; lo = Math.max(lo, first - b); hi = Math.min(hi, last - b); sum += (first - b + last - b) / 2;
        }
        if (found == 0) return;
        if (lo > hi) { lo = hi = sum / found; }
        for (int j = lo; j <= hi; j++) kept.set(base + j);
    }

    public static long pack(int i, int j, int k) { return ((long) (i + 512) << 40) | ((long) (j + 512) << 20) | (k + 512); }

    /**
     * Keeps the 6-connected components whose size is at least {@code share} of the largest (share 0: all). Public for the sliver
     * test; index layout ((i * sk + k) * sj + j) over an {si, sj, sk} grid.
     */
    public static BitSet keepComponents(BitSet raw, int si, int sj, int sk, double share) {
        if (share <= 0 || raw.isEmpty()) return (BitSet) raw.clone();
        int[] comp = new int[si * sj * sk]; // 0 = none
        List<Integer> sizes = new ArrayList<>(); sizes.add(0);
        int[] queue = new int[raw.cardinality()];
        for (int s = raw.nextSetBit(0); s >= 0; s = raw.nextSetBit(s + 1)) {
            if (comp[s] != 0) continue;
            int id = sizes.size(), head = 0, tail = 0, n = 0;
            comp[s] = id; queue[tail++] = s;
            while (head < tail) {
                int x = queue[head++]; n++;
                int j = x % sj, cc = x / sj, k = cc % sk, i = cc / sk;
                if (j + 1 < sj) tail = visit(raw, comp, x + 1, id, queue, tail);
                if (j > 0) tail = visit(raw, comp, x - 1, id, queue, tail);
                if (k + 1 < sk) tail = visit(raw, comp, x + sj, id, queue, tail);
                if (k > 0) tail = visit(raw, comp, x - sj, id, queue, tail);
                if (i + 1 < si) tail = visit(raw, comp, x + sk * sj, id, queue, tail);
                if (i > 0) tail = visit(raw, comp, x - sk * sj, id, queue, tail);
            }
            sizes.add(n);
        }
        int largest = 0;
        for (int n : sizes) largest = Math.max(largest, n);
        BitSet out = new BitSet(si * sj * sk);
        for (int s = raw.nextSetBit(0); s >= 0; s = raw.nextSetBit(s + 1)) if (sizes.get(comp[s]) >= share * largest) out.set(s);
        return out;
    }

    /** The number of 6-connected components of a voxel set (index layout as {@link #keepComponents}). */
    private static int components(BitSet set, int si, int sj, int sk) {
        BitSet seen = new BitSet(si * sj * sk);
        int n = 0;
        int[] queue = new int[set.cardinality() + 1];
        for (int s = set.nextSetBit(0); s >= 0; s = set.nextSetBit(s + 1)) {
            if (seen.get(s)) continue;
            n++;
            int head = 0, tail = 0;
            queue[tail++] = s; seen.set(s);
            while (head < tail) {
                int x = queue[head++];
                int j = x % sj, cc = x / sj, k = cc % sk, i = cc / sk;
                int[] nb = {j + 1 < sj ? x + 1 : -1, j > 0 ? x - 1 : -1, k + 1 < sk ? x + sj : -1, k > 0 ? x - sj : -1, i + 1 < si ? x + sk * sj : -1, i > 0 ? x - sk * sj : -1};
                for (int y : nb) if (y >= 0 && set.get(y) && !seen.get(y)) { seen.set(y); queue[tail++] = y; }
            }
        }
        return n;
    }

    private static int visit(BitSet raw, int[] comp, int x, int id, int[] queue, int tail) {
        if (raw.get(x) && comp[x] == 0) { comp[x] = id; queue[tail++] = x; }
        return tail;
    }

    /**
     * The chip pass: a body whose voxels fill more than the kind's {@code maxFill} of their bounding box reads as a crate, so the
     * voxels with the fewest rock neighbours (the corners first, then the edges) go one by one, ties broken by a hash of the
     * Form seed and the position, until the fill is under the bar. The centre column stays.
     */
    private static BitSet chip(BitSet set, int si, int sj, int sk, int minI, int minJ, int minK, Form f) {
        BitSet cur = (BitSet) set.clone();
        for (int guard = 0; guard < 2000; guard++) {
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE, c = Integer.MAX_VALUE, d = Integer.MIN_VALUE, e = Integer.MAX_VALUE, g = Integer.MIN_VALUE, n = 0;
            for (int x = cur.nextSetBit(0); x >= 0; x = cur.nextSetBit(x + 1)) {
                int j = x % sj, cc = x / sj, k = cc % sk, i = cc / sk;
                a = Math.min(a, i); b = Math.max(b, i); c = Math.min(c, j); d = Math.max(d, j); e = Math.min(e, k); g = Math.max(g, k); n++;
            }
            if (n == 0) return cur;
            double fill = n / (double) ((b - a + 1) * (d - c + 1) * (g - e + 1));
            if (fill <= f.kind().maxFill) return cur;
            int best = -1, bestN = 99; long bestH = Long.MAX_VALUE;
            for (int x = cur.nextSetBit(0); x >= 0; x = cur.nextSetBit(x + 1)) {
                int j = x % sj, cc = x / sj, k = cc % sk, i = cc / sk;
                if (i + minI == 0 && k + minK == 0) continue;
                int nb = 0;
                if (j + 1 < sj && cur.get(x + 1)) nb++;
                if (j > 0 && cur.get(x - 1)) nb++;
                if (k + 1 < sk && cur.get(x + sj)) nb++;
                if (k > 0 && cur.get(x - sj)) nb++;
                if (i + 1 < si && cur.get(x + sk * sj)) nb++;
                if (i > 0 && cur.get(x - sk * sj)) nb++;
                long h = Noise.mix(f.seed() ^ (x * 0x9E3779B97F4A7C15L));
                if (nb < bestN || (nb == bestN && h < bestH)) { best = x; bestN = nb; bestH = h; }
            }
            if (best < 0) return cur;
            cur.clear(best);
        }
        return cur;
    }
}
