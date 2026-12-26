package org.realisticworldgen.planet.riverform;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Design RIVER-TYPES-V2 4.0 L3 (RT-R4): water bodies are the REAL ground flood-filled to its spill level, after a process scour.
 * Pure static functions of a height tile and a seed, StrictMath, fixed loop counts, every draw a {@link RiverMath#unit} hash; nothing
 * in generation calls it yet (wave R0 is neutral: the sheets, the census and the later painters RT-8, RT-11b, RT-23, RT-25c use it).
 *
 * <h2>The fill</h2>
 * {@link #fill}: the priority-flood of Barnes, Lehman and Mulla (2014), "Priority-flood: an optimal depression-filling and
 * watershed-labeling algorithm for digital elevation models", Computers and Geosciences 62, 117-127 (the plain variant, no epsilon
 * gradient). Cells leave a queue ordered by (level, cell index), so ties break by index and the result is deterministic. Water
 * cannot stand above its lowest rim: a body is the connected set of cells whose ground is below the spill level of the minimal-pass
 * route to an outlet, and every cell of one body has one level.
 *
 * <h2>The five scours, each a kernel SUMMED along a short hashed path (2.5 R1: a disc is allowed as a kernel of a process, never as
 * the stamped result)</h2>
 * <ul>
 * <li>{@link #plungePool}: the jet path wanders and lengthens downstream (1.5-2.5 x the across size); rock joints from a hashed
 *     fracture field make the rim uneven.</li>
 * <li>{@link #springHead}: 2-5 vents at hashed sites, each a small scour cone; their union, then the fill.</li>
 * <li>{@link #kettle}: 1-5 buried ice blocks per hollow, lognormal sizes, random elongation and bearing; the hollow is their union.</li>
 * <li>{@link #cutoffPond}: the oxbow's own bed along a given centreline, plugged at both ends by a deposition ramp of 1-2 W drawn
 *     separately for each end, so the arms come out uneven.</li>
 * <li>{@link #beaverPond}: a hashed wandering dam crest raised on the real ground (as {@code fabric/BeaverPond} fills above a
 *     {@code BeaverWorks} crest), then the fill above it.</li>
 * </ul>
 * Every scour lowers or raises the ground by at most {@link #MAX_FEATURE} blocks (design 8.0: bed and bank features of 3 blocks or
 * less); none touches a valley-scale height.
 *
 * <h2>PROVISIONAL: the plunge-scour depth scaling (RT-R4 first commit)</h2>
 * Design: "depth from the drop and the unit discharge (ESTIMATE scaling, RT-R4's first commit names its source or marks it
 * PROVISIONAL)". LOOKUP (2026-10-19, web): the free-jet scour literature (Mason and Arumugam 1985, J. Hydraul. Eng. 111(2), 220-235:
 * ultimate depth from unit discharge q and head drop H with a tailwater term; abstract confirmed, the coefficients and the exponent
 * of H could NOT be read, a secondary source garbles them; and its data range is q 2.4-220 m2/s, H 16-109 m, far above creek
 * falls) was reached but its numbers were not confirmed. So {@link #plungeDepth} uses the FORM {@code d = K q^0.6 H^0.1}
 * (q^0.6 is the one exponent seen in two sources) with {@code K} a PROVISIONAL look value, clamped to 1..{@link #MAX_FEATURE}
 * blocks. It gates nothing; RG-11 gates the SHAPE, which does not depend on K.
 *
 * <h2>Units</h2>
 * Lengths are blocks (one block is one metre), heights are metres; the tile is row-major {@code index = z * w + x}.
 */
public final class WaterBodyLaw {
    private WaterBodyLaw() {}

    /** A cell is wet where the water is deeper than this (metres). */
    public static final double WET_EPS = 0.02;
    /** The largest height change any scour makes (design 8.0: bed and bank features of 3 blocks or less). */
    public static final double MAX_FEATURE = 3.0;
    /**
     * Bodies of fewer cells than this are not water the law reports: a 1-3 cell satellite speck is a fill artefact of a rim that
     * sits a hair under the level (RT-R4 review), not a pond, and leaving them in meets "too perfect" with noise rather than shape.
     * The scours drop them (their cells go dry); the bare {@link #fill} keeps every body, being the priority-flood itself.
     */
    public static final int MIN_BODY_CELLS = 4;
    /** The most columns a beaver pond may hold: {@code fabric/BeaverPond.POND_MOST}, the cap its painter walks to (900). */
    public static final int BEAVER_POND_MOST = 900;
    /** PROVISIONAL scale K of {@link #plungeDepth} (see the class comment). */
    public static final double PLUNGE_K = 1.2;

    private static final int SALT_PLUNGE = 4101;
    private static final int SALT_SPRING = 4201;
    private static final int SALT_KETTLE = 4301;
    private static final int SALT_CUTOFF = 4401;
    private static final int SALT_BEAVER = 4501;
    private static final int SALT_JOINT = 4601;

    /** One body of water: a 4-connected set of wet cells at one level. {@code spillCell} is the pour cell its level equals. */
    public record Body(int id, double level, int[] cells, int spillCell, double maxDepth) {
        public int area() {
            return cells.length;
        }
    }

    /** A filled window: the ground after the scour, the water surface, the bodies; {@code ox, oz} is the window's origin in the tile. */
    public static final class Result {
        public final int w;
        public final int h;
        public final int ox;
        public final int oz;
        /** Ground heights after the scour (window coordinates). */
        public final double[] ground;
        /** Water surface; equal to {@code ground} where dry. */
        public final double[] level;
        public final List<Body> bodies;

        Result(int w, int h, int ox, int oz, double[] ground, double[] level, List<Body> bodies) {
            this.w = w;
            this.h = h;
            this.ox = ox;
            this.oz = oz;
            this.ground = ground;
            this.level = level;
            this.bodies = Collections.unmodifiableList(bodies);
        }

        public double depth(int i) {
            return level[i] - ground[i];
        }

        public boolean wet(int i) {
            return level[i] - ground[i] > WET_EPS;
        }

        /**
         * True when the body is cut off by the window: a wet cell lies on the ring next to the frame, or its pour cell is on the
         * frame (the frame is the outlet, so a pond the window clips always spills there). A painter calling a law cannot see the
         * cut-off otherwise.
         */
        public boolean touchesBorder(Body b) {
            int sx = b.spillCell() % w;
            int sz = b.spillCell() / w;
            if (sx == 0 || sz == 0 || sx == w - 1 || sz == h - 1) return true;
            for (int c : b.cells()) {
                int x = c % w;
                int z = c / w;
                if (x <= 1 || z <= 1 || x >= w - 2 || z >= h - 2) return true;
            }
            return false;
        }

        /** The largest body by area (lowest id on a tie), or null. */
        public Body largest() {
            Body best = null;
            for (Body b : bodies) {
                if (best == null || b.area() > best.area()) best = b;
            }
            return best;
        }
    }

    // ---- the fill --------------------------------------------------------------------------------------------------------------

    /**
     * Priority-flood of {@code ground} (w x h, row-major) from the outlet set (null: every cell of the window border). Returns the
     * water surface and the bodies. 4-connected, ties by cell index.
     *
     * @throws IllegalArgumentException when the outlet set is empty
     */
    public static Result fill(double[] ground, int w, int h, boolean[] outlet) {
        return fill(ground, w, h, outlet, 0, 0);
    }

    static Result fill(double[] ground, int w, int h, boolean[] outlet, int ox, int oz) {
        return fill(ground, w, h, outlet, ox, oz, 0);
    }

    static Result fill(double[] ground, int w, int h, boolean[] outlet, int ox, int oz, int minCells) {
        int n = w * h;
        double[] level = new double[n];
        int[] parent = new int[n];
        boolean[] seen = new boolean[n];
        java.util.Arrays.fill(parent, -1);
        PriorityQueue<Integer> q = new PriorityQueue<>(
                (a, b) -> {
                    int c = Double.compare(level[a], level[b]);
                    return c != 0 ? c : Integer.compare(a, b);
                });
        int outlets = 0;
        for (int i = 0; i < n; i++) {
            int x = i % w;
            int z = i / w;
            boolean isOut = outlet != null ? outlet[i] : (x == 0 || z == 0 || x == w - 1 || z == h - 1);
            if (isOut) {
                seen[i] = true;
                level[i] = ground[i];
                q.add(i);
                outlets++;
            }
        }
        if (outlets == 0) throw new IllegalArgumentException("no outlet");
        while (!q.isEmpty()) {
            int c = q.poll();
            int x = c % w;
            int z = c / w;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0);
                int nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0);
                if (nx < 0 || nz < 0 || nx >= w || nz >= h) continue;
                int m = nz * w + nx;
                if (seen[m]) continue;
                seen[m] = true;
                level[m] = StrictMath.max(ground[m], level[c]);
                parent[m] = c;
                q.add(m);
            }
        }
        // bodies: 4-connected components of wet cells, scanned in index order
        List<Body> bodies = new ArrayList<>();
        boolean[] done = new boolean[n];
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (done[i] || level[i] - ground[i] <= WET_EPS) continue;
            List<Integer> cells = new ArrayList<>();
            double maxDepth = 0;
            done[i] = true;
            stack.push(i);
            while (!stack.isEmpty()) {
                int c = stack.pop();
                cells.add(c);
                maxDepth = StrictMath.max(maxDepth, level[c] - ground[c]);
                int x = c % w;
                int z = c / w;
                for (int d = 0; d < 4; d++) {
                    int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0);
                    int nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    if (nx < 0 || nz < 0 || nx >= w || nz >= h) continue;
                    int m = nz * w + nx;
                    if (done[m] || level[m] - ground[m] <= WET_EPS) continue;
                    done[m] = true;
                    stack.push(m);
                }
            }
            if (cells.size() < minCells) {
                for (int c : cells) level[c] = ground[c]; // a speck: dry (no other component is adjacent to these cells)
                continue;
            }
            Collections.sort(cells);
            int[] arr = new int[cells.size()];
            for (int k = 0; k < arr.length; k++) arr[k] = cells.get(k);
            // the pour cell: follow the discovery chain from the lowest-index cell until the ground meets the level
            int s = arr[0];
            int guard = 0;
            while (level[s] - ground[s] > WET_EPS && parent[s] >= 0 && guard++ < n) s = parent[s];
            bodies.add(new Body(bodies.size(), level[i], arr, s, maxDepth));
        }
        return new Result(w, h, ox, oz, ground, level, bodies);
    }

    // ---- the plunge pool ---------------------------------------------------------------------------------------------------------

    /**
     * PROVISIONAL (class comment): the scour depth of a plunge pool in blocks, from the drop (m) and the unit discharge q (m2/s).
     * {@code d = K q^0.6 H^0.1}, clamped to 1..{@link #MAX_FEATURE}.
     */
    public static double plungeDepth(double dropM, double unitQ) {
        double d = PLUNGE_K * StrictMath.pow(StrictMath.max(unitQ, 0.01), 0.6) * StrictMath.pow(StrictMath.max(dropM, 0.5), 0.1);
        return RiverMath.clamp(d, 1.0, MAX_FEATURE);
    }

    /**
     * A plunge pool below a fall: the jet lands at {@code (jx, jz)} (tile coordinates) and the flow leaves along {@code (fdx, fdz)}.
     * {@code across} is the stream's width (blocks). The impact path starts under the fall and wanders 1.5-2.5 x {@code across}
     * downstream; each step sums one kernel whose radius is bent by a hashed rock-joint field; the depth is the saturated sum, at
     * most {@link #plungeDepth}. The pool is the part of the scoured ground below the lowest rim.
     */
    public static Result plungePool(float[] tile, int tw, int th, double jx, double jz, double fdx, double fdz,
                                    double dropM, double unitQ, double across, long seed) {
        double fl = StrictMath.sqrt(fdx * fdx + fdz * fdz);
        double ux = fdx / fl;
        double uz = fdz / fl;
        int r = (int) StrictMath.ceil(across * 4.0) + 8;
        Win win = window(tile, tw, th, jx, jz, r);
        double dmax = plungeDepth(dropM, unitQ);
        double rad0 = 0.5 * across;
        double len = across * (1.5 + RiverMath.unit(seed, 1, 0, SALT_PLUNGE));
        double ds = 0.5;
        int steps = StrictMath.max(4, (int) StrictMath.ceil(len / ds));
        double[] depth = new double[win.w * win.h];
        double x = jx - 0.6 * rad0 * ux;
        double z = jz - 0.6 * rad0 * uz;
        double base = StrictMath.atan2(uz, ux);
        double phi = 0;
        for (int k = 0; k <= steps; k++) {
            double s = k / (double) steps;
            phi = 0.85 * phi + 0.22 * gauss(seed, k, 2, SALT_PLUNGE);
            phi = RiverMath.clamp(phi, -0.9, 0.9);
            double joint = noise2(seed, x, z, 3.0, SALT_JOINT);
            double rad = rad0 * (1 + 0.35 * joint) * (1 - 0.25 * s);
            double weight = dmax * (1 - 0.6 * s) * ds / (KERNEL_NORM * rad);
            addKernel(depth, win, x, z, rad, weight, 0.25, 2.5, false, seed + 17L);
            double ang = base + phi;
            x += ds * StrictMath.cos(ang);
            z += ds * StrictMath.sin(ang);
        }
        for (int i = 0; i < depth.length; i++) win.ground[i] -= StrictMath.min(depth[i], dmax);
        return fill(win.ground, win.w, win.h, null, win.ox, win.oz, MIN_BODY_CELLS);
    }

    // ---- the spring head ---------------------------------------------------------------------------------------------------------

    /**
     * The pool at a spring head: 2-5 vents at hashed sites around {@code (cx, cz)} (the first at the site itself), each a scour cone of
     * lognormal radius about {@code size} / 2 and depth 1-2.5; the hollow is their union and the water stands to the lowest rim, which
     * is the creek's first bed cell when the creek leaves the head.
     */
    public static Result springHead(float[] tile, int tw, int th, double cx, double cz, double size, long seed) {
        int r = (int) StrictMath.ceil(size * 3.0) + 8;
        Win win = window(tile, tw, th, cx, cz, r);
        int vents = 2 + (int) (RiverMath.unit(seed, 0, 0, SALT_SPRING) * 4);
        double[] hollow = new double[win.w * win.h];
        for (int i = 0; i < vents; i++) {
            double vx = cx;
            double vz = cz;
            if (i > 0) {
                double a = 2 * StrictMath.PI * RiverMath.unit(seed, i, 1, SALT_SPRING);
                double rr = size * 1.1 * StrictMath.sqrt(RiverMath.unit(seed, i, 2, SALT_SPRING));
                vx += rr * StrictMath.cos(a);
                vz += rr * StrictMath.sin(a);
            }
            double radius = size * 0.55 * StrictMath.exp(0.3 * gauss(seed, i, 3, SALT_SPRING));
            double depth = 1.0 + 1.5 * RiverMath.unit(seed, i, 4, SALT_SPRING);
            addKernel(hollow, win, vx, vz, radius, depth, 0.35, 2.5, true, seed + i);
        }
        for (int i = 0; i < hollow.length; i++) win.ground[i] -= StrictMath.min(hollow[i], MAX_FEATURE);
        return fill(win.ground, win.w, win.h, null, win.ox, win.oz, MIN_BODY_CELLS);
    }

    // ---- the kettle --------------------------------------------------------------------------------------------------------------

    /**
     * A kettle hollow: 1-5 buried ice blocks around {@code (cx, cz)}, each with a lognormal half-length about {@code scale}, a random
     * elongation of 1-2.5 and a random bearing, melting out a hollow of depth about half its half-length (1..3); the hollow is the
     * union and the water stands to the lowest rim.
     */
    public static Result kettle(float[] tile, int tw, int th, double cx, double cz, double scale, long seed) {
        int r = (int) StrictMath.ceil(scale * 6.0) + 8;
        Win win = window(tile, tw, th, cx, cz, r);
        int blocks = 1 + (int) (RiverMath.unit(seed, 0, 0, SALT_KETTLE) * 5);
        double[] hollow = new double[win.w * win.h];
        double bx = cx;
        double bz = cz;
        for (int i = 0; i < blocks; i++) {
            if (i > 0) {
                double a = 2 * StrictMath.PI * RiverMath.unit(seed, i, 1, SALT_KETTLE);
                double rr = scale * (0.6 + 0.8 * RiverMath.unit(seed, i, 2, SALT_KETTLE));
                bx += rr * StrictMath.cos(a);
                bz += rr * StrictMath.sin(a);
            }
            double a = scale * StrictMath.exp(0.4 * gauss(seed, i, 3, SALT_KETTLE));
            double elong = 1.0 + 1.5 * RiverMath.unit(seed, i, 4, SALT_KETTLE);
            double bearing = StrictMath.PI * RiverMath.unit(seed, i, 5, SALT_KETTLE);
            double depth = RiverMath.clamp(0.5 * a, 1.0, MAX_FEATURE);
            addAnisoKernel(hollow, win, bx, bz, a, a / elong, bearing, depth, seed + 31L * i);
        }
        for (int i = 0; i < hollow.length; i++) win.ground[i] -= StrictMath.min(hollow[i], MAX_FEATURE);
        return fill(win.ground, win.w, win.h, null, win.ox, win.oz, MIN_BODY_CELLS);
    }

    // ---- the cutoff pond ---------------------------------------------------------------------------------------------------------

    /**
     * A cutoff pond on the oxbow's own bed. {@code px, pz} is the abandoned centreline (tile coordinates, at least 2 points) and
     * {@code width} the channel width W. The bed is cut below the local bank level (the mean ground of the channel's banks) by 1..3
     * with a hashed depth that varies along the path (pools and shoals), and both ends are plugged by a deposition ramp of 1-2 W, drawn
     * separately, over which the cut shoals to nothing. The pond is the part of the bed below the lowest rim.
     */
    public static Result cutoffPond(float[] tile, int tw, int th, double[] px, double[] pz, double width, long seed) {
        var bed = cutoffBed(tile, tw, th, px, pz, width, seed);
        return fill(bed.ground, bed.w, bed.h, null, bed.ox, bed.oz, MIN_BODY_CELLS);
    }

    /** The scoured window before filling, with its origin in the input tile. */
    public record CutoffBed(int w, int h, int ox, int oz, double[] ground) {}

    /** Cut just the bed for callers that must protect occupied columns before finding the spill. */
    public static CutoffBed cutoffBed(float[] tile, int tw, int th, double[] px, double[] pz, double width, long seed) {
        double minx = Double.MAX_VALUE, maxx = -Double.MAX_VALUE, minz = Double.MAX_VALUE, maxz = -Double.MAX_VALUE;
        for (int i = 0; i < px.length; i++) {
            minx = StrictMath.min(minx, px[i]);
            maxx = StrictMath.max(maxx, px[i]);
            minz = StrictMath.min(minz, pz[i]);
            maxz = StrictMath.max(maxz, pz[i]);
        }
        int margin = (int) StrictMath.ceil(width * 2.5) + 6;
        Win win = window(tile, tw, th, 0.5 * (minx + maxx), 0.5 * (minz + maxz),
                (int) StrictMath.ceil(0.5 * StrictMath.max(maxx - minx, maxz - minz)) + margin);
        double[] cut = new double[win.w * win.h];
        double[] bank = new double[win.w * win.h];
        java.util.Arrays.fill(bank, Double.NaN);
        double total = 0;
        for (int i = 1; i < px.length; i++) total += StrictMath.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        double plug1 = width * (1 + RiverMath.unit(seed, 1, 0, SALT_CUTOFF));
        double plug2 = width * (1 + RiverMath.unit(seed, 2, 0, SALT_CUTOFF));
        double d0 = RiverMath.clamp(0.5 * width, 1.0, MAX_FEATURE);
        double ds = 0.5;
        double acc = 0;
        int seg = 1;
        double sx = px[0];
        double sz = pz[0];
        double segLen = StrictMath.hypot(px[1] - px[0], pz[1] - pz[0]);
        for (double s = 0; s <= total; s += ds) {
            while (seg < px.length - 1 && s > acc + segLen) {
                acc += segLen;
                seg++;
                sx = px[seg - 1];
                sz = pz[seg - 1];
                segLen = StrictMath.hypot(px[seg] - px[seg - 1], pz[seg] - pz[seg - 1]);
            }
            double t = segLen > 0 ? RiverMath.clamp((s - acc) / segLen, 0, 1) : 0;
            double x = sx + (px[seg] - sx) * t;
            double z = sz + (pz[seg] - sz) * t;
            // ramp: 0 at each end, 1 beyond the plug (deposition shoals the cut)
            double ramp = StrictMath.min(RiverMath.clamp(s / plug1, 0, 1), RiverMath.clamp((total - s) / plug2, 0, 1));
            double bedNoise = 0.6 + 0.8 * (0.5 + 0.5 * noise1(seed, s, 7.0, SALT_CUTOFF));
            double hw = 0.5 * width * (0.8 + 0.4 * (0.5 + 0.5 * noise1(seed, s, 9.0, SALT_CUTOFF + 1)));
            double ref = bankLevel(win, x, z, 1.5 * width);
            double weight = d0 * bedNoise * ramp * ds / (KERNEL_NORM * hw);
            addKernel(cut, win, x, z, hw, weight);
            stampBank(bank, win, x, z, hw, ref);
        }
        for (int i = 0; i < cut.length; i++) {
            if (cut[i] <= 0 || Double.isNaN(bank[i])) continue;
            double c = StrictMath.min(cut[i], MAX_FEATURE);
            win.ground[i] = StrictMath.max(StrictMath.min(win.ground[i], bank[i] - c), win.ground[i] - MAX_FEATURE);
        }
        return new CutoffBed(win.w, win.h, win.ox, win.oz, win.ground);
    }

    // ---- the beaver pond ---------------------------------------------------------------------------------------------------------

    /**
     * A beaver pond: the channel crosses the tile at {@code (cx, cz)} flowing along {@code (fdx, fdz)}; the dam crest is a hashed
     * wandering line across the flow, raised to {@code ground + crestRaise} (1..3, the crest of {@code BeaverWorks}) with a hashed
     * sag so its lowest point is the spill, and it runs until the valley wall stands above the crest. The pond is the fill above it.
     */
    public static Result beaverPond(float[] tile, int tw, int th, double cx, double cz, double fdx, double fdz,
                                    double crestRaise, long seed) {
        Result r = null;
        for (int radius : BEAVER_WINDOWS) {
            r = beaverPond(tile, tw, th, cx, cz, fdx, fdz, crestRaise, seed, radius);
            Body b = r.largest();
            if (b != null && b.area() > BEAVER_POND_MOST && crestRaise > 1.0) { // over the painter's cap: the lowest crest BeaverWorks builds
                r = beaverPond(tile, tw, th, cx, cz, fdx, fdz, 1.0, seed, radius);
                b = r.largest();
            }
            if (b == null || !r.touchesBorder(b)) break; // the window held the pond; otherwise widen it and fill again
        }
        return r;
    }

    /** Window radii tried by {@link #beaverPond}: the window's frame is the outlet, so a pond that reaches it was clipped. */
    private static final int[] BEAVER_WINDOWS = {64, 96, 128};
    /** The widest window, for tests that fill one window directly. */
    static final int BEAVER_WINDOW_FOR_TESTS = 128;

    static Result beaverPond(float[] tile, int tw, int th, double cx, double cz, double fdx, double fdz,
                                     double crestRaise, long seed, int r) {
        return beaverPond(tile, tw, th, cx, cz, fdx, fdz, crestRaise, seed, r, ARM_DEPTH);
    }

    /** As above with the arm cut depth given (0: no arms; the tests compare the two). */
    static Result beaverPond(float[] tile, int tw, int th, double cx, double cz, double fdx, double fdz,
                             double crestRaise, long seed, int r, double armDepth) {
        double fl = StrictMath.sqrt(fdx * fdx + fdz * fdz);
        double px = -fdz / fl;
        double pz = fdx / fl;
        Win win = window(tile, tw, th, cx, cz, r);
        floorTexture(win, seed);
        int ci = (int) StrictMath.round(cz) - win.oz;
        int cj = (int) StrictMath.round(cx) - win.ox;
        double crest = win.ground[ci * win.w + cj] + RiverMath.clamp(crestRaise, 1.0, MAX_FEATURE);
        double[] raise = new double[win.w * win.h];
        double ds = 0.5;
        // the crest bows (a beaver dam is a curve, usually convex downstream) and wanders: a persistent turn plus an AR(1) heading
        double bow = RiverMath.clamp(0.03 + 0.03 * gauss(seed, 0, 8, SALT_BEAVER), -0.04, 0.09);
        for (int side = -1; side <= 1; side += 2) {
            double x = cx;
            double z = cz;
            double phi = 0;
            double base = StrictMath.atan2(pz * side, px * side);
            int wall = 0;
            for (int k = 0; k < 160 && wall < 4; k++) {
                phi = 0.88 * phi + 0.2 * gauss(seed, k, side + 3, SALT_BEAVER);
                phi = RiverMath.clamp(phi, -1.2, 1.2);
                double rad = 1.3 * (0.8 + 0.4 * (0.5 + 0.5 * noise1(seed, k * ds + side * 1000, 4.0, SALT_BEAVER + 1)));
                addKernel(raise, win, x, z, rad, ds / (KERNEL_NORM * rad));
                double ang = base + phi + side * bow * k * ds * 0.35;
                x += ds * StrictMath.cos(ang);
                z += ds * StrictMath.sin(ang);
                int gi = (int) StrictMath.round(z) - win.oz;
                int gj = (int) StrictMath.round(x) - win.ox;
                if (gi < 0 || gj < 0 || gi >= win.h || gj >= win.w) break;
                wall = win.ground[gi * win.w + gj] >= crest + 0.3 ? wall + 1 : 0;
            }
        }
        for (int i = 0; i < raise.length; i++) {
            if (raise[i] < 0.45) continue;
            int x = i % win.w + win.ox;
            int z = i / win.w + win.oz;
            double sag = 0.35 * (0.5 + 0.5 * noise2(seed, x, z, 5.0, SALT_BEAVER + 2));
            win.ground[i] = StrictMath.max(win.ground[i], StrictMath.min(crest - sag, win.ground[i] + MAX_FEATURE));
        }
        clampToTile(win);
        Result first = fill(win.ground.clone(), win.w, win.h, null, win.ox, win.oz, MIN_BODY_CELLS);
        Body main = first.largest();
        if (armDepth > 0 && main != null && !first.touchesBorder(main)) {
            digArms(win, first, main, seed, armDepth);
            clampToTile(win);
            Result second = fill(win.ground, win.w, win.h, null, win.ox, win.oz, MIN_BODY_CELLS);
            Body sb = second.largest();
            // an arm that breaches the pond into the next valley (the water now reaches the frame) is not built
            // nor one that floods the pond past the painter's cap
            if (sb == null || (!second.touchesBorder(sb) && sb.area() <= StrictMath.max(BEAVER_POND_MOST, main.area()))) return second;
        }
        return first;
    }

    private static void clampToTile(Win win) { // the textured ground stays within a feature's height of the tile's
        for (int i = 0; i < win.ground.length; i++) {
            win.ground[i] = RiverMath.clamp(win.ground[i], win.orig[i] - MAX_FEATURE, win.orig[i] + MAX_FEATURE);
        }
    }

    /**
     * The arms of a beaver pond: 4-8 swales and canals that leave the shore, each a flow line that grows down the local ground (a
     * heading drawn toward the lowest of five candidate steps, plus a hashed jitter) and is cut {@link #ARM_DEPTH} below it, so it
     * floods wherever the ground along it stands within that of the pond's level. Beavers cut canals from their ponds, and a flooded
     * floor drains by old channels and side gullies; both branch. This is what makes the shore dendritic (design: D_L 3-10) rather than
     * a contour of a smooth floor.
     */
    private static void digArms(Win win, Result first, Body main, long seed, double armDepth) {
        List<Integer> shore = new ArrayList<>();
        for (int c : main.cells()) {
            int x = c % first.w;
            int z = c / first.w;
            if ((x > 0 && !first.wet(c - 1)) || (x < first.w - 1 && !first.wet(c + 1)) || (z > 0 && !first.wet(c - first.w))
                    || (z < first.h - 1 && !first.wet(c + first.w))) shore.add(c);
        }
        if (shore.isEmpty()) return;
        double mx = 0;
        double mz = 0;
        for (int c : main.cells()) {
            mx += c % first.w;
            mz += c / first.w;
        }
        mx /= main.cells().length;
        mz /= main.cells().length;
        int arms = 4 + (int) (RiverMath.unit(seed, 0, 21, SALT_BEAVER) * 5);
        double[] cut = new double[win.w * win.h];
        for (int a = 0; a < arms; a++) {
            int c = shore.get((int) (RiverMath.unit(seed, a, 22, SALT_BEAVER) * shore.size()));
            double x = c % first.w;
            double z = c / first.w;
            double ang = StrictMath.atan2(z - mz, x - mx);
            int steps = 18 + (int) (30 * RiverMath.unit(seed, a, 23, SALT_BEAVER));
            double rad = 0.9 + 0.7 * RiverMath.unit(seed, a, 24, SALT_BEAVER);
            for (int k = 0; k < steps; k++) {
                addKernelPlain(cut, win, x, z, rad, armDepth);
                double bestA = ang;
                double bestV = Double.MAX_VALUE;
                for (int j = -2; j <= 2; j++) {
                    double aa = ang + 0.3 * j;
                    int gi = (int) StrictMath.round(z + 3 * StrictMath.sin(aa));
                    int gj = (int) StrictMath.round(x + 3 * StrictMath.cos(aa));
                    if (gi < 0 || gj < 0 || gi >= win.h || gj >= win.w) continue;
                    double v = win.ground[gi * win.w + gj] + 0.25 * gauss(seed, a * 97 + k, j + 30, SALT_BEAVER + 3);
                    if (v < bestV) {
                        bestV = v;
                        bestA = aa;
                    }
                }
                ang = bestA;
                x += StrictMath.cos(ang);
                z += StrictMath.sin(ang);
                if (x < 1 || z < 1 || x > win.w - 2 || z > win.h - 2) break;
            }
        }
        // an arm never cuts below the pond's own level (less ARM_BREACH): a canal that went deeper through the rim would drain the pond
        // into whatever lies beyond it, which is a breach, not an arm
        double floor = main.level() - ARM_BREACH;
        for (int i = 0; i < cut.length; i++) {
            if (cut[i] > 0) win.ground[i] = StrictMath.min(win.ground[i], StrictMath.max(win.ground[i] - StrictMath.min(cut[i], armDepth), floor));
        }
    }

    /**
     * PARITY DEBT (RT-R12 / painter): the arms and the textured valley floor exist ONLY in this law. {@code fabric/BeaverPond} digs no
     * canals, so a painter that adopts the law's shapes gets shorelines that world ponds do not have until BeaverPond gains canals
     * (or the arms are dropped). Do not claim world parity. ARM_DEPTH and ARM_BREACH were tuned on seeds 0..49 of the test tiles; on held-out
     * seeds the D_L median is lower (see WaterBodyLawTests.beaverDevelopmentOnHeldOutSeedsIsReported).
     */
    /** How far below the ground a beaver arm is cut (blocks). */
    static final double ARM_DEPTH = 3.0;
    /** How far below the pond's level an arm may cut: a canal may lower the rim a little (beavers do), not drain the pond. */
    static final double ARM_BREACH = 0.4;

    /** Union (max) biweight kernel: the cut of a canal is as deep as its deepest pass, not the sum of its overlapping steps. */
    private static void addKernelPlain(double[] field, Win win, double cx, double cz, double radius, double depth) {
        int x0 = StrictMath.max(0, (int) StrictMath.floor(cx - radius));
        int x1 = StrictMath.min(win.w - 1, (int) StrictMath.ceil(cx + radius));
        int z0 = StrictMath.max(0, (int) StrictMath.floor(cz - radius));
        int z1 = StrictMath.min(win.h - 1, (int) StrictMath.ceil(cz + radius));
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x - cx;
                double dz = z - cz;
                double k = biweight((dx * dx + dz * dz) / (radius * radius)) * depth;
                if (k > field[z * win.w + x]) field[z * win.w + x] = k;
            }
        }
    }

    /**
     * The valley floor's own texture, a few decimetres at 2-16 block scales: swales, levees, old channel scars and tree-throw mounds.
     * A tile is a smoothed surface (hillslope diffusion, one block per cell) and a dam's fill on a perfectly graded floor stops on a
     * contour that follows the cell grid; real beaver flats are pitted and lobed, which is what makes a pond's shore dendritic. Each
     * octave is a hashed value noise on its own rotated lattice, so no edge follows the tile's axes. The result stays within {@link #MAX_FEATURE} of the tile.
     */
    private static void floorTexture(Win win, long seed) {
        double[] cell = {3.0, 7.0, 16.0};
        double[] amp = {FLOOR_TEXTURE * 0.45, FLOOR_TEXTURE * 0.8, FLOOR_TEXTURE * 1.0};
        for (int o = 0; o < cell.length; o++) {
            double ang = 2 * StrictMath.PI * RiverMath.unit(seed, o, 11, SALT_BEAVER + 9);
            double ca = StrictMath.cos(ang);
            double sa = StrictMath.sin(ang);
            for (int z = 0; z < win.h; z++) {
                for (int x = 0; x < win.w; x++) {
                    double wx = x + win.ox;
                    double wz = z + win.oz;
                    win.ground[z * win.w + x] += amp[o] * noise2(seed + 101L * o, wx * ca - wz * sa, wx * sa + wz * ca, cell[o], SALT_BEAVER + 5 + o);
                }
            }
        }
    }

    /** Peak amplitude (blocks) of the valley-floor texture of {@link #floorTexture}. */
    static final double FLOOR_TEXTURE = 0.35;

    // ---- helpers -----------------------------------------------------------------------------------------------------------------

    /** Integral of the biweight kernel {@code (1 - t^2)^2} over the line through its centre, per unit radius: 16/15. */
    private static final double KERNEL_NORM = 16.0 / 15.0;

    /** A window of the tile, copied to doubles. */
    private static final class Win {
        final int ox, oz, w, h;
        final double[] ground;
        /** The ground as the tile gave it (a dam and its floor texture stay within a feature's height of it). */
        final double[] orig;

        Win(int ox, int oz, int w, int h, double[] ground) {
            this.ox = ox;
            this.oz = oz;
            this.w = w;
            this.h = h;
            this.ground = ground;
            this.orig = ground.clone();
        }
    }

    private static Win window(float[] tile, int tw, int th, double cx, double cz, int r) {
        int ox = StrictMath.max(0, (int) StrictMath.floor(cx) - r);
        int oz = StrictMath.max(0, (int) StrictMath.floor(cz) - r);
        int x1 = StrictMath.min(tw, (int) StrictMath.floor(cx) + r + 1);
        int z1 = StrictMath.min(th, (int) StrictMath.floor(cz) + r + 1);
        int w = x1 - ox;
        int h = z1 - oz;
        double[] g = new double[w * h];
        for (int z = 0; z < h; z++) {
            for (int x = 0; x < w; x++) g[z * w + x] = tile[(oz + z) * tw + (ox + x)];
        }
        return new Win(ox, oz, w, h, g);
    }

    /** Sums {@code weight * (1 - d^2 / radius^2)^2} into {@code field}. */
    private static void addKernel(double[] field, Win win, double cx, double cz, double radius, double weight) {
        addKernel(field, win, cx, cz, radius, weight, 0.0, 0.0, false, 0L);
    }

    /** Union (max) kernel when {@code union}, summed kernel otherwise; the radius is bent by a hashed joint field of amplitude {@code amp}. */
    private static void addKernel(double[] field, Win win, double cx, double cz, double radius, double weight, double amp, double cell,
                                  boolean union, long seed) {
        double reach = radius * (1 + StrictMath.abs(amp)) + 1;
        int x0 = StrictMath.max(0, (int) StrictMath.floor(cx - win.ox - reach));
        int x1 = StrictMath.min(win.w - 1, (int) StrictMath.ceil(cx - win.ox + reach));
        int z0 = StrictMath.max(0, (int) StrictMath.floor(cz - win.oz - reach));
        int z1 = StrictMath.min(win.h - 1, (int) StrictMath.ceil(cz - win.oz + reach));
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x + win.ox - cx;
                double dz = z + win.oz - cz;
                double rr = radius;
                if (amp != 0.0) rr = radius * (1 + amp * noise2(seed, x + win.ox, z + win.oz, cell, SALT_JOINT));
                double t2 = (dx * dx + dz * dz) / (rr * rr);
                double k = biweight(t2) * weight;
                if (k <= 0) continue;
                int i = z * win.w + x;
                field[i] = union ? StrictMath.max(field[i], k) : field[i] + k;
            }
        }
    }

    /** Union kernel of an elongated block: half-length {@code a} along {@code bearing}, half-width {@code b}; rim bent by the joint field. */
    private static void addAnisoKernel(double[] field, Win win, double cx, double cz, double a, double b, double bearing, double depth,
                                       long seed) {
        double reach = a * 1.5 + 1;
        double cb = StrictMath.cos(bearing);
        double sb = StrictMath.sin(bearing);
        int x0 = StrictMath.max(0, (int) StrictMath.floor(cx - win.ox - reach));
        int x1 = StrictMath.min(win.w - 1, (int) StrictMath.ceil(cx - win.ox + reach));
        int z0 = StrictMath.max(0, (int) StrictMath.floor(cz - win.oz - reach));
        int z1 = StrictMath.min(win.h - 1, (int) StrictMath.ceil(cz - win.oz + reach));
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x + win.ox - cx;
                double dz = z + win.oz - cz;
                double u = dx * cb + dz * sb;
                double v = -dx * sb + dz * cb;
                double bend = 1 + 0.2 * noise2(seed, x + win.ox, z + win.oz, 3.0, SALT_KETTLE + 7);
                double t2 = (u * u / (a * a) + v * v / (b * b)) / (bend * bend);
                double k = biweight(t2) * depth;
                if (k <= 0) continue;
                int i = z * win.w + x;
                field[i] = StrictMath.max(field[i], k);
            }
        }
    }

    private static double biweight(double t2) {
        if (t2 >= 1) return 0;
        double q = 1 - t2;
        return q * q;
    }

    /** The mean ground of the cells on the two banks of the path at {@code (x, z)}, the bank level the cut is measured from. */
    private static double bankLevel(Win win, double x, double z, double reach) {
        double sum = 0;
        int n = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int gi = (int) StrictMath.round(z + dz * reach) - win.oz;
                int gj = (int) StrictMath.round(x + dx * reach) - win.ox;
                if (gi < 0 || gj < 0 || gi >= win.h || gj >= win.w) continue;
                sum += win.ground[gi * win.w + gj];
                n++;
            }
        }
        return n == 0 ? 0 : sum / n;
    }

    /** Records the bank level of the nearest path sample in every cell within the kernel (the last sample wins; samples are ordered). */
    private static void stampBank(double[] bank, Win win, double cx, double cz, double hw, double ref) {
        int x0 = StrictMath.max(0, (int) StrictMath.floor(cx - win.ox - hw));
        int x1 = StrictMath.min(win.w - 1, (int) StrictMath.ceil(cx - win.ox + hw));
        int z0 = StrictMath.max(0, (int) StrictMath.floor(cz - win.oz - hw));
        int z1 = StrictMath.min(win.h - 1, (int) StrictMath.ceil(cz - win.oz + hw));
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x + win.ox - cx;
                double dz = z + win.oz - cz;
                if (dx * dx + dz * dz <= hw * hw) bank[z * win.w + x] = ref;
            }
        }
    }

    /** A hashed standard normal (Box-Muller). */
    static double gauss(long seed, long a, long b, int salt) {
        double u1 = RiverMath.unit(seed, a, b, salt);
        double u2 = RiverMath.unit(seed, a, b, salt + 977);
        return StrictMath.sqrt(-2 * StrictMath.log(1 - u1)) * StrictMath.cos(2 * StrictMath.PI * u2);
    }

    /** Smooth 2-D value noise in [-1, 1] on a hashed lattice of spacing {@code cell}: the fracture (joint) field. */
    static double noise2(long seed, double x, double z, double cell, int salt) {
        double fx = x / cell;
        double fz = z / cell;
        long ix = (long) StrictMath.floor(fx);
        long iz = (long) StrictMath.floor(fz);
        double tx = RiverMath.smooth(fx - ix);
        double tz = RiverMath.smooth(fz - iz);
        double a = RiverMath.unit(seed, ix, iz, salt) * 2 - 1;
        double b = RiverMath.unit(seed, ix + 1, iz, salt) * 2 - 1;
        double c = RiverMath.unit(seed, ix, iz + 1, salt) * 2 - 1;
        double d = RiverMath.unit(seed, ix + 1, iz + 1, salt) * 2 - 1;
        return RiverMath.lerp(RiverMath.lerp(a, b, tx), RiverMath.lerp(c, d, tx), tz);
    }

    /** Smooth 1-D value noise in [-1, 1] along a path coordinate. */
    static double noise1(long seed, double s, double cell, int salt) {
        double f = s / cell;
        long i = (long) StrictMath.floor(f);
        double t = RiverMath.smooth(f - i);
        return RiverMath.lerp(RiverMath.unit(seed, i, 0, salt) * 2 - 1, RiverMath.unit(seed, i + 1, 0, salt) * 2 - 1, t);
    }
}
