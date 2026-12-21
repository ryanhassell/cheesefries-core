package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.List;

/**
 * L6 of the river-types realism program (design RIVER-TYPES-V2 4.0, card RT-R7): terraces as what lateral migration during
 * incision leaves. Pure, {@code StrictMath}, no caller in generation (wave R0 is neutral).
 *
 * <p>Inputs: the migrating centreline's history snapshots (oldest first, one per {@code N_MAX / 16} steps, from L1), the
 * incision series {@code Z_t[k]} (how far the bed stood above the final bed when snapshot {@code k} was taken; never a hash),
 * the height of the ACTIVE floor along the final centreline, and the ground to be lowered.
 *
 * <p>Process, not a drawing: at every snapshot the migrating belt reworks the ground within a reach of its centreline
 * (a disc KERNEL swept along the path, its edge perturbed by value noise, so the belt edge scallops with the meander that
 * made it). A cell is DATED by the last snapshot whose belt covered it. A cell last reworked while the bed stood
 * {@code Z_t[k] - Z_t[last]} above the final bed is left standing that far above the final floor: older patches stand higher.
 * The patch is a tread cut into the ground at that height. Where the ground is already lower (a gully, a later channel, a
 * low swale) the tread is simply absent, so the treads are FRAGMENTS, and they are UNPAIRED across the valley because the
 * belt that returned to one side did not return to the other. The risers follow the old belt edges, so they scallop.
 *
 * <p>LOWERING ONLY: a tread level is never above the input ground. A reach whose incision is below {@link #MIN_RISE} blocks
 * gets no treads at all (its patches are the floor).
 *
 * <p>Sources: Merritts, Vincent and Wohl (1994) for unpaired, fragmentary terraces from lateral migration during incision;
 * Leopold and Wolman (1957) for the floodplain a migrating channel leaves behind. Constants marked PROVISIONAL are estimates
 * that gate nothing in generation until RT-R0's calibration commit confirms them.
 *
 * <p><b>NOT VALIDATED ON REAL INPUT</b> ({@link #VALIDATED_ON_REAL_INPUT} is false). Every number this law has been measured
 * to give (RG-14 paired share, riser sinuosity) comes from {@code TerraceFixture}, a test-source stand-in (an AR(2) centreline
 * and a hand-built plain-and-walls ground), because RT-R1 (SyntheticErodedTile) and RT-R2b (L1 history snapshots) are not in
 * rt/real yet: {@link Snapshot} and {@link Input} are a guess at L1's shape. Nothing in generation may call this law, and the
 * RG-14 gate must be re-run on a real eroded tile with real L1 snapshots (adapting the records) before it is called passed.
 */
public final class TerraceFragmentLaw {
    private TerraceFragmentLaw() {}

    /** False until TerraceFragmentLawTests has been re-run on SyntheticErodedTile with real L1 snapshots (see the class doc). */
    public static final boolean VALIDATED_ON_REAL_INPUT = false;
    /** A tread must stand at least this many blocks above the final floor, or it is the floor (zero incision gives none). */
    public static final double MIN_RISE = 1.0;
    /**
     * PROVISIONAL (ESTIMATE, not calibrated on L1 output): half-width of the reworked belt about a snapshot's centreline, in
     * channel widths. Derived, not measured: a migrating channel reworks its own half width plus the point bar and cut bank
     * it sweeps in one snapshot interval, about one channel width each side (Leopold and Wolman 1957, 1960: bend radius 2 to 3 W,
     * so a snapshot-to-snapshot shift well under one radius), so 1.5 W. The citation gives the order of magnitude only.
     */
    public static final double REWORK_HALF_WIDTHS = 1.5;
    /**
     * PROVISIONAL (ESTIMATE, uncited): relative perturbation of the belt edge by value noise (fraction of the reach). Chosen so
     * a belt edge wanders by about a third of its reach, the size of the scrolls and scars on a point bar; no source gives it.
     */
    public static final double EDGE_NOISE = .35;
    /**
     * PROVISIONAL (ESTIMATE, uncited): wavelength of the edge noise in channel widths, several per bend (meander wavelength
     * is 10 to 14 W, Leopold and Wolman 1960), so the edge scallops inside a bend. The ratio is a design choice, not a measurement.
     */
    public static final double EDGE_WAVELENGTH_WIDTHS = 2.2;
    /**
     * PROVISIONAL (ESTIMATE, uncited): a tread patch smaller than this many cells is dropped (it would not survive hillslope
     * erosion). Depends on the raster cell size (the fixture uses the generation tile's), so it must be re-derived in blocks
     * once L1's raster is known; the RG-14 tests also assert the measurable-run share so a change here cannot pass by thinning
     * the runs that have a riser to measure.
     */
    public static final int MIN_PATCH_CELLS = 12;
    /** A riser is a tread edge that drops at least this many blocks to a younger surface. */
    public static final double MIN_RISER_DROP = 1.0;

    /** The raster the law works on: {@code nx * ny} cells of {@code cell} blocks, row-major with {@code i = iy * nx + ix}. */
    public record Grid(double x0, double y0, double cell, int nx, int ny) {
        public double cx(int ix) { return x0 + (ix + .5) * cell; }
        public double cy(int iy) { return y0 + (iy + .5) * cell; }
        public int size() { return nx * ny; }
    }

    /** One history snapshot of the centreline: node positions in blocks and the channel width at each node. */
    public record Snapshot(int step, double[] x, double[] y, double[] width) {}

    /**
     * @param history   snapshots, oldest first, with strictly increasing {@code step}
     * @param incision  {@code Z_t[k]} per snapshot: height of the bed above the final bed at that time, non-increasing in k
     * @param floorAt   height of the ACTIVE floor at each node of the LAST snapshot (the grade the terraces dip with)
     */
    public record Input(Grid grid, float[] ground, List<Snapshot> history, double[] incision, double[] floorAt, long seed) {}

    /**
     * Package-private seam for the revert proofs: a dating rule gives each cell the index of the snapshot that dated it (-1
     * for none). The ablation rules live in TEST source only; a test scans the main tree to keep it that way.
     */
    interface DateRule { int[] dates(Input in); }

    /** A connected tread of one date. */
    public record Patch(int id, int date, int cells, double rise, double meanLevel, double uMin, double uMax, int side) {}

    /**
     * The active belt (and any date that stood under {@link #MIN_RISE} above the final bed) is the FLOOR: it has a level
     * (the floor, still lowering only) but no patch. {@code treadCells()} counts patch cells only.
     *
     * <p><b>For VF-5 (and any consumer):</b> a cell with {@code patchId < 0} and a non-NaN {@code level} is FLOOR, not tread:
     * it was reworked but stood under {@link #MIN_RISE} above the final bed, or belonged to a patch dropped as a sliver.
     * Only {@code patchId >= 0} is a tread. Use {@link #isTread(int)} and {@link #isFloor(int)} rather than testing
     * {@code level} alone, which is non-NaN for both.
     *
     * @param date    per cell: index of the last snapshot whose belt covered it, or -1 (never reworked)
     * @param level   per cell: tread level, or NaN where there is no tread; never above the ground
     * @param surface per cell: the ground with the treads cut in (min of ground and level)
     * @param riser   per cell: the lip of a tread above a younger, lower surface
     * @param patchId per cell: id of its tread patch, or -1
     */
    public record Result(Grid grid, int[] date, float[] level, float[] surface, boolean[] riser, int[] patchId, List<Patch> patches) {
        public boolean isTread(int i) { return patchId[i] >= 0; }

        /** Level without a patch: the floor (or a dropped sliver), never a tread. */
        public boolean isFloor(int i) { return patchId[i] < 0 && !Float.isNaN(level[i]); }

        public int treadCells() {
            int n = 0;
            for (int id : patchId) if (id >= 0) n++;
            return n;
        }
    }

    public static Result compute(Input in) {
        return compute(in, TerraceFragmentLaw::lastReworked);
    }

    /** Package-private: only the tests pass another rule (the ablations). */
    static Result compute(Input in, DateRule dating) {
        validate(in);
        Grid g = in.grid();
        int n = g.size();
        int last = in.history().size() - 1;
        Snapshot fin = in.history().get(last);
        int[] date = dating.dates(in);

        // tread levels: the active floor beside the cell (interpolated along the final centreline) plus the rise of its date.
        // A date that stood less than MIN_RISE above the final bed is the FLOOR (rise 0); a reach whose largest rise is below
        // MIN_RISE has no treads at all, so zero incision changes nothing.
        float[] level = new float[n];
        java.util.Arrays.fill(level, Float.NaN);
        double zLast = in.incision()[last];
        boolean any = in.incision()[0] - zLast >= MIN_RISE;
        double[] riseOf = new double[last + 1];
        for (int k = 0; k <= last; k++) {
            double rise = in.incision()[k] - zLast;
            riseOf[k] = rise < MIN_RISE ? 0 : rise;
        }
        for (int iy = 0; iy < g.ny() && any; iy++) for (int ix = 0; ix < g.nx(); ix++) {
            int i = iy * g.nx() + ix;
            int k = date[i];
            if (k < 0) continue;
            double lv = floorBeside(in, fin, g.cx(ix), g.cy(iy)) + riseOf[k];
            if (lv < in.ground()[i]) level[i] = (float) lv; // lowering only
        }

        // fragments: connected treads of one date; drop slivers
        int[] patchId = new int[n];
        java.util.Arrays.fill(patchId, -1);
        List<int[]> comps = new ArrayList<>();
        int[] stack = new int[n];
        boolean[] seen = new boolean[n];
        for (int s = 0; s < n; s++) {
            if (Float.isNaN(level[s]) || riseOf[date[s]] == 0 || seen[s]) continue;
            int sp = 0;
            stack[sp++] = s;
            seen[s] = true;
            List<Integer> cells = new ArrayList<>();
            while (sp > 0) {
                int c = stack[--sp];
                cells.add(c);
                int cx = c % g.nx(), cy = c / g.nx();
                for (int d = 0; d < 4; d++) {
                    int nx = cx + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = cy + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (nx < 0 || ny < 0 || nx >= g.nx() || ny >= g.ny()) continue;
                    int m = ny * g.nx() + nx;
                    if (seen[m] || Float.isNaN(level[m]) || riseOf[date[m]] != riseOf[date[s]]) continue;
                    seen[m] = true;
                    stack[sp++] = m;
                }
            }
            if (cells.size() < MIN_PATCH_CELLS) {
                for (int c : cells) level[c] = Float.NaN;
            } else {
                int[] a = new int[cells.size()];
                for (int q = 0; q < a.length; q++) a[q] = cells.get(q);
                comps.add(a);
            }
        }

        // valley axis: the chord of the final centreline; u along it, v across it, side relative to the centreline's mid-line
        double[] ax = axis(fin);
        double vMid = 0;
        for (int i = 0; i < fin.x().length; i++) vMid += across(ax, fin.x()[i], fin.y()[i]);
        vMid /= fin.x().length;
        List<Patch> patches = new ArrayList<>();
        for (int[] cells : comps) {
            int id = patches.size();
            double sumL = 0, sumV = 0, u0 = Double.MAX_VALUE, u1 = -Double.MAX_VALUE;
            for (int c : cells) {
                patchId[c] = id;
                double px = g.cx(c % g.nx()), py = g.cy(c / g.nx());
                sumL += level[c];
                sumV += across(ax, px, py);
                double u = along(ax, px, py);
                if (u < u0) u0 = u;
                if (u > u1) u1 = u;
            }
            int k = Integer.MAX_VALUE;
            for (int c : cells) k = Math.min(k, date[c]);
            patches.add(new Patch(id, k, cells.length, riseOf[k], sumL / cells.length, u0, u1,
                    sumV / cells.length - vMid >= 0 ? 1 : -1));
        }

        float[] surface = new float[n];
        for (int i = 0; i < n; i++) surface[i] = Float.isNaN(level[i]) ? in.ground()[i] : Math.min(in.ground()[i], level[i]);

        // risers: a tread cell with a 4-neighbour of a younger date whose surface is lower by at least MIN_RISER_DROP
        boolean[] riser = new boolean[n];
        for (int iy = 0; iy < g.ny(); iy++) for (int ix = 0; ix < g.nx(); ix++) {
            int i = iy * g.nx() + ix;
            if (Float.isNaN(level[i]) || patchId[i] < 0) continue;
            for (int d = 0; d < 4 && !riser[i]; d++) {
                int nx = ix + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = iy + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= g.nx() || ny >= g.ny()) continue;
                int m = ny * g.nx() + nx;
                if (date[m] >= 0 && riseOf[date[m]] < riseOf[date[i]] && surface[i] - surface[m] >= MIN_RISER_DROP) riser[i] = true;
            }
        }
        return new Result(g, date, level, surface, riser, patchId, patches);
    }

    /** The law's dating rule: each cell is dated by the last snapshot whose belt covered it. */
    private static int[] lastReworked(Input in) {
        int[] date = new int[in.grid().size()];
        java.util.Arrays.fill(date, -1);
        // The last covering snapshot wins. Visit newest first so a cell already
        // covered by this or a later belt never needs another edge-noise sample.
        for (int k = in.history().size() - 1; k >= 0; k--) stamp(in, in.history().get(k), k, date);
        return date;
    }

    // ---- belt stamping ------------------------------------------------------------------------------------------

    private static void stamp(Input in, Snapshot s, int k, int[] date) {
        Grid g = in.grid();
        double wl = EDGE_WAVELENGTH_WIDTHS * meanWidth(s);
        for (int i = 0; i < s.x().length; i++) {
            double reach = REWORK_HALF_WIDTHS * s.width()[i];
            double rMax = reach * (1 + EDGE_NOISE);
            int ix0 = (int) Math.floor((s.x()[i] - rMax - g.x0()) / g.cell()), ix1 = (int) Math.ceil((s.x()[i] + rMax - g.x0()) / g.cell());
            int iy0 = (int) Math.floor((s.y()[i] - rMax - g.y0()) / g.cell()), iy1 = (int) Math.ceil((s.y()[i] + rMax - g.y0()) / g.cell());
            for (int iy = Math.max(0, iy0); iy <= Math.min(g.ny() - 1, iy1); iy++) {
                for (int ix = Math.max(0, ix0); ix <= Math.min(g.nx() - 1, ix1); ix++) {
                    int cell = iy * g.nx() + ix;
                    if (date[cell] >= 0) continue;
                    double dx = g.cx(ix) - s.x()[i], dy = g.cy(iy) - s.y()[i];
                    double d2 = dx * dx + dy * dy;
                    if (d2 > rMax * rMax) continue;
                    // the edge noise is a property of the ground position (a level set of kernel x noise), so successive
                    // snapshots perturb the same place the same way
                    double r = reach * (1 + EDGE_NOISE * noise(in.seed(), g.cx(ix) / wl, g.cy(iy) / wl));
                    if (d2 <= r * r) date[cell] = k;
                }
            }
        }
    }

    /** Two-octave value noise in [-1, 1] from {@link RiverMath#unit} lattice hashes. */
    static double noise(long seed, double x, double y) {
        return .65 * value(seed, x, y, 1) + .35 * value(seed, x * 2.3 + 17.1, y * 2.3 - 9.3, 2);
    }

    private static double value(long seed, double x, double y, int salt) {
        long ix = (long) StrictMath.floor(x), iy = (long) StrictMath.floor(y);
        double fx = RiverMath.smooth(x - ix), fy = RiverMath.smooth(y - iy);
        double a = RiverMath.unit(seed, ix, iy, salt), b = RiverMath.unit(seed, ix + 1, iy, salt);
        double c = RiverMath.unit(seed, ix, iy + 1, salt), d = RiverMath.unit(seed, ix + 1, iy + 1, salt);
        return 2 * RiverMath.lerp(RiverMath.lerp(a, b, fx), RiverMath.lerp(c, d, fx), fy) - 1;
    }

    // ---- geometry helpers ---------------------------------------------------------------------------------------

    private static double meanWidth(Snapshot s) {
        double w = 0;
        for (double v : s.width()) w += v;
        return w / s.width().length;
    }

    /** {index of the nearest node, its distance}. */
    private static double[] nearestNode(Snapshot s, double px, double py) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < s.x().length; i++) {
            double dx = px - s.x()[i], dy = py - s.y()[i], d = dx * dx + dy * dy;
            if (d < bd) { bd = d; best = i; }
        }
        return new double[] {best, StrictMath.sqrt(bd)};
    }

    /** Active floor height beside a point: interpolated between the two nearest final nodes along the arc. */
    private static double floorBeside(Input in, Snapshot fin, double px, double py) {
        int i = (int) nearestNode(fin, px, py)[0];
        int j = i;
        // the neighbour on the side the point projects to
        if (i > 0 && i < fin.x().length - 1) {
            double dPrev = dist2(px, py, fin.x()[i - 1], fin.y()[i - 1]), dNext = dist2(px, py, fin.x()[i + 1], fin.y()[i + 1]);
            j = dPrev < dNext ? i - 1 : i + 1;
        } else j = i == 0 ? Math.min(1, fin.x().length - 1) : i - 1;
        if (j == i) return in.floorAt()[i];
        double ex = fin.x()[j] - fin.x()[i], ey = fin.y()[j] - fin.y()[i];
        double len2 = ex * ex + ey * ey;
        double t = len2 == 0 ? 0 : RiverMath.clamp(((px - fin.x()[i]) * ex + (py - fin.y()[i]) * ey) / len2, 0, 1);
        return RiverMath.lerp(in.floorAt()[i], in.floorAt()[j], t);
    }

    private static double dist2(double ax, double ay, double bx, double by) {
        return (ax - bx) * (ax - bx) + (ay - by) * (ay - by);
    }

    /** Unit chord of the final centreline and its origin: {dx, dy, ox, oy}. */
    static double[] axis(Snapshot fin) {
        int m = fin.x().length - 1;
        double dx = fin.x()[m] - fin.x()[0], dy = fin.y()[m] - fin.y()[0];
        double len = StrictMath.sqrt(dx * dx + dy * dy);
        return new double[] {dx / len, dy / len, fin.x()[0], fin.y()[0]};
    }

    static double along(double[] ax, double px, double py) {
        return (px - ax[2]) * ax[0] + (py - ax[3]) * ax[1];
    }

    static double across(double[] ax, double px, double py) {
        return (px - ax[2]) * ax[1] - (py - ax[3]) * ax[0];
    }

    private static void validate(Input in) {
        List<Snapshot> h = in.history();
        if (h == null || h.size() < 2) throw new IllegalArgumentException("need at least two history snapshots");
        if (in.incision().length != h.size()) throw new IllegalArgumentException("one incision value per snapshot");
        if (in.ground().length != in.grid().size()) throw new IllegalArgumentException("ground does not match the grid");
        for (int k = 0; k < h.size(); k++) {
            Snapshot s = h.get(k);
            if (s.x().length != s.y().length || s.x().length != s.width().length || s.x().length < 2)
                throw new IllegalArgumentException("snapshot " + k + " arrays differ");
            if (k > 0 && s.step() <= h.get(k - 1).step()) throw new IllegalArgumentException("snapshot steps must increase");
            if (k > 0 && in.incision()[k] > in.incision()[k - 1] + 1e-9)
                throw new IllegalArgumentException("incision must not rise with time");
        }
        if (in.floorAt().length != h.get(h.size() - 1).x().length)
            throw new IllegalArgumentException("one floor height per node of the last snapshot");
    }
}
