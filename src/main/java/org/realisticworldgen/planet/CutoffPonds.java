package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.WaterBodyLaw;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RIVER-TYPES-V2 RT-25c (design 4.1a): the cut-off ponds and scars of the small-stream meanders.
 *
 * <p>A pond is an abandoned loop of RT-25a's L1 run ({@link CutoffLoops}) cut into the REAL ground by {@link WaterBodyLaw#cutoffPond}
 * (the loop's own bed along its centreline, plugged at both ends by a deposition ramp drawn separately for each end, so the arms come out
 * uneven) and flooded by the priority-flood of L3 to its spill. A loop younger than the oxbow life is a POND (at most {@link #POND_DEPTH}
 * deep); an older one is a SCAR, a wet swale (hollowed at most {@link #SCAR_DEPTH}) that holds water only where the ground makes a pit.
 *
 * <p>Rules (design 8.0, 4.1a): LOWERING only; every wet or hollow cell is dry land of the sampler (no river, lake or sea water of its own), at
 * least {@link #CHANNEL_CLEAR} blocks from the live channel, and inside the valley floor ({@code |lateral| <= F - 1}, F the smaller side).
 * The cells that fail are put back to the sampler's ground and the fill is run again, so the water never stands above a rim the mask opened.
 * The answer is a pure function of (seed, loop, the sampler's columns), so two chunks agree on a pond that straddles them.
 */
public final class CutoffPonds {
    /** The deepest water of a pond, and the deepest hollow of a scar (blocks). */
    public static final double POND_DEPTH = 2, SCAR_DEPTH = 1;
    /** Cells this near the live channel (Euclidean, blocks) are left as they were. */
    public static final double CHANNEL_CLEAR = 2;
    /** A cell is hollow where the ground was lowered by at least this much. */
    private static final double HOLLOW_MIN = .5;
    /** A hollow smaller than this (connected cells) is a smudge between two braid arms or a fill speck, not a pond or a scar: it is dropped. */
    public static final int MIN_HOLLOW_CELLS = 12;

    /** One pond or scar: a raster over its box. {@code floor} is the lowered ground (NaN where the cell is untouched); {@code water} the surface (NaN where dry). */
    public static final class Pond {
        public final CutoffLoops.Loop loop;
        public final int x0, z0, w, h;
        final float[] floor, water;
        final int wet, hollow;
        private double maxDepth;

        /** Public so a test can hand-build a pond (RT-25b). */
        public Pond(CutoffLoops.Loop loop, int x0, int z0, int w, int h, float[] floor, float[] water) {
            this.loop = loop; this.x0 = x0; this.z0 = z0; this.w = w; this.h = h; this.floor = floor; this.water = water;
            int a = 0, b = 0;
            for (int i = 0; i < floor.length; i++) {
                if (!Float.isNaN(floor[i])) b++;
                if (!Float.isNaN(water[i])) {a++; maxDepth = Math.max(maxDepth, water[i] - floor[i]);}
            }
            wet = a; hollow = b;
        }

        int index(int x, int z) {
            int i = x - x0, j = z - z0;
            return i < 0 || j < 0 || i >= w || j >= h ? -1 : j * w + i;
        }

        public boolean isPond() {return loop.pond();}
        /** True when the cell is hollowed (water or a swale). */
        public boolean hollow(int x, int z) {int i = index(x, z); return i >= 0 && !Float.isNaN(floor[i]);}
        /** The lowered ground of the cell, or NaN. */
        public double floor(int x, int z) {int i = index(x, z); return i < 0 ? Double.NaN : floor[i];}
        /** The water surface of the cell, or NaN where it holds none. */
        public double water(int x, int z) {int i = index(x, z); return i < 0 ? Double.NaN : water[i];}
        public int wetCells() {return wet;}
        public int hollowCells() {return hollow;}
        public double maxDepth() {return maxDepth;}
        boolean isEmpty() {return hollow == 0;}
        /** A hash of the whole raster (two builds of one loop must agree). */
        public long hash() {
            long h = 0xcbf29ce484222325L;
            for (int i = 0; i < floor.length; i++) {
                h = (h ^ Float.floatToIntBits(floor[i])) * 0x100000001b3L;
                h = (h ^ Float.floatToIntBits(water[i])) * 0x100000001b3L;
            }
            return h ^ ((long) x0 << 20) ^ z0;
        }
    }

    private static final Pond[] NO_PONDS = new Pond[0];
    private final PlanetModel model;
    private final CutoffLoops loops;
    private final ConcurrentHashMap<Long, Pond> built = new ConcurrentHashMap<>();

    public static CutoffPonds of(PlanetModel model) {
        return model.deriveOnce(CutoffPonds.class, () -> new CutoffPonds(model));
    }

    private CutoffPonds(PlanetModel model) {
        this.model = model;
        this.loops = CutoffLoops.of(model);
    }

    public CutoffLoops loops() {return loops;}

    /** The pond of one loop (built on first use; deterministic). */
    public Pond pond(CutoffLoops.Loop loop) {
        long key = ((long) loop.seg() << 24) ^ loop.index();
        Pond p = built.get(key);
        if (p == null) {
            p = build(model, loops, loop);
            Pond prior = built.putIfAbsent(key, p);
            if (prior != null) p = prior;
        }
        return p;
    }

    /** The pond or scar that hollows the block column, or null (one hash lookup for a column that no loop's box touches). */
    public Pond at(int x, int z) {
        var near = loops.near(x, z);
        if (near.isEmpty()) return null;
        for (var l : near) {
            Pond p = pond(l);
            if (p.hollow(x, z)) return p;
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------------------------- the build

    /** Builds the pond of one loop from scratch (the cached {@link #pond} calls this once; tests call it again to compare two builds). */
    public static Pond build(PlanetModel m, CutoffLoops loops, CutoffLoops.Loop loop) {
        int tw = loop.maxX() - loop.minX() + 1, th = loop.maxZ() - loop.minZ() + 1, n = tw * th;
        float[] tile = new float[n];
        boolean[] owned = new boolean[n], channel = new boolean[n];
        float[] chw = new float[n]; // the water plane of the live channel (NaN off the channel): the groundwater table the pond is connected to
        Arrays.fill(chw, Float.NaN);
        for (int j = 0; j < th; j++) for (int i = 0; i < tw; i++) {
            var c = m.column(loop.minX() + i, loop.minZ() + j);
            tile[j * tw + i] = (float) c.height();
            boolean water = Double.isFinite(c.water());
            owned[j * tw + i] = water;
            channel[j * tw + i] = water && c.channelDistance() < 1;
            if (channel[j * tw + i]) chw[j * tw + i] = (float) c.water();
        }
        double[] px = new double[loop.x().length], pz = new double[px.length];
        for (int i = 0; i < px.length; i++) {
            px[i] = loop.x()[i] - loop.minX();
            pz[i] = loop.z()[i] - loop.minZ();
        }
        double cap = loop.pond() ? POND_DEPTH : SCAR_DEPTH;
        var res = WaterBodyLaw.cutoffBed(tile, tw, th, px, pz, loop.width(), loop.seed());
        int rw = res.w(), rh = res.h(), ox = res.ox(), oz = res.oz();
        double[] ground = new double[rw * rh], orig = new double[rw * rh];
        boolean[] ok = new boolean[rw * rh];
        for (int j = 0; j < rh; j++) for (int i = 0; i < rw; i++) {
            int ri = j * rw + i, ti = (oz + j) * tw + ox + i;
            orig[ri] = tile[ti];
            double g = Math.max(res.ground()[ri], orig[ri] - cap); // the hollow is at most `cap` deep
            ground[ri] = Math.min(g, orig[ri]);                  // lowering only
            ok[ri] = !owned[ti] && ground[ri] < orig[ri] - 1e-9 && clear(channel, tw, th, ox + i, oz + j);
        }
        // inside the valley floor: only the cells that are hollowed need the lookup
        for (int j = 0; j < rh; j++) for (int i = 0; i < rw; i++) {
            int ri = j * rw + i;
            if (ok[ri] && !insideFloor(m, loops, loop.minX() + ox + i, loop.minZ() + oz + j)) ok[ri] = false;
        }
        for (int ri = 0; ri < ground.length; ri++) if (!ok[ri]) ground[ri] = orig[ri];
        int x0 = loop.minX() + ox, z0 = loop.minZ() + oz;
        float[] floor = new float[rw * rh], water = new float[rw * rh];
        Arrays.fill(floor, Float.NaN);
        Arrays.fill(water, Float.NaN);
        int hollow = 0;
        for (int ri = 0; ri < floor.length; ri++) if (ok[ri] && orig[ri] - ground[ri] >= HOLLOW_MIN) {
            floor[ri] = (float) ground[ri];
            hollow++;
        }
        // Filling can only wet existing hollow cells. If even their total is too small for
        // one component, groundwater would clear them all, including any dry scars.
        if (hollow < MIN_HOLLOW_CELLS) {
            if (hollow != 0) Arrays.fill(floor, Float.NaN);
            return new Pond(loop, x0, z0, rw, rh, floor, water);
        }
        var filled = WaterBodyLaw.fill(ground, rw, rh, null);
        for (var body : filled.bodies) {
            if (body.area() < WaterBodyLaw.MIN_BODY_CELLS) continue; // a 1-3 cell speck is a fill artefact, not a pond
            double level = Math.floor(body.level());
            for (int c : body.cells()) {
                if (!ok[c] || Float.isNaN(floor[c])) continue; // water over ground this pond did not hollow is not this pond's
                double depth = level - floor[c];
                if (depth <= WaterBodyLaw.WET_EPS) continue;
                if (depth > cap) {
                    // the spill stands more than `cap` over this cell: raise the cell back toward the level, never above the sampler's ground
                    double g = Math.min(orig[c], level - cap);
                    if (level - g > cap + 1e-9) continue;
                    floor[c] = (float) g;
                }
                water[c] = (float) level;
            }
        }
        groundwater(floor, water, orig, chw, tw, ox, oz, rw, rh, cap);
        // a cell whose neighbour is wet and lower than its own floor would leak, so such a wet cell is dry (the rim of a pond is ground at or
        // over the level)
        sealRim(floor, water, orig, rw, rh);
        return new Pond(loop, x0, z0, rw, rh, floor, water);
    }

    /**
     * Gives every hollow its water and drops the smudges. A hollow is a connected set of hollowed cells; one under {@link #MIN_HOLLOW_CELLS}
     * cells is removed. The water of a hollow stands at the level of the groundwater it is connected to: the water plane of the nearest live
     * channel cells (the abandoned loop's two ends were the stream a moment ago, and an alluvial floor holds its water table at the river's plane),
     * or at its spill when that is higher; floored to a whole block, one level for the whole hollow. A cell the level stands over by more than
     * {@code cap} has its floor put back up to {@code level - cap} (never above the ground: lowering only); a cell whose ground is itself more
     * than {@code cap} under the level is left dry (and {@link #sealRim} dries whatever it would leak into).
     */
    private static void groundwater(float[] floor, float[] water, double[] orig, float[] chw, int tw, int ox, int oz, int rw, int rh, double cap) {
        int cn = 0;
        for (float v : chw) if (!Float.isNaN(v)) cn++;
        int[] cx = new int[cn], cz = new int[cn];
        float[] cl = new float[cn];
        for (int k = 0, t = 0; k < chw.length; k++) if (!Float.isNaN(chw[k])) {cx[t] = k % tw; cz[t] = k / tw; cl[t++] = chw[k];}
        int[] comp = new int[rw * rh];
        Arrays.fill(comp, -1);
        int[] stack = new int[rw * rh];
        for (int start = 0; start < comp.length; start++) {
            if (comp[start] >= 0 || Float.isNaN(floor[start])) continue;
            int sp = 0, size = 0;
            stack[sp++] = start;
            comp[start] = start;
            int[] members = new int[64];
            while (sp > 0) {
                int c = stack[--sp];
                if (size == members.length) members = Arrays.copyOf(members, size * 2);
                members[size++] = c;
                int i = c % rw, j = c / rw;
                if (i > 0 && comp[c - 1] < 0 && !Float.isNaN(floor[c - 1])) {comp[c - 1] = start; stack[sp++] = c - 1;}
                if (i + 1 < rw && comp[c + 1] < 0 && !Float.isNaN(floor[c + 1])) {comp[c + 1] = start; stack[sp++] = c + 1;}
                if (j > 0 && comp[c - rw] < 0 && !Float.isNaN(floor[c - rw])) {comp[c - rw] = start; stack[sp++] = c - rw;}
                if (j + 1 < rh && comp[c + rw] < 0 && !Float.isNaN(floor[c + rw])) {comp[c + rw] = start; stack[sp++] = c + rw;}
            }
            if (size < MIN_HOLLOW_CELLS) {
                for (int q = 0; q < size; q++) {floor[members[q]] = Float.NaN; water[members[q]] = Float.NaN;}
                continue;
            }
            double table = Double.POSITIVE_INFINITY, spill = Double.NEGATIVE_INFINITY;
            for (int q = 0; q < size; q++) {
                int c = members[q];
                if (!Float.isNaN(water[c])) spill = Math.max(spill, water[c]);
                double best = Double.MAX_VALUE, plane = Double.NaN;
                int px = ox + c % rw, pz = oz + c / rw;
                for (int t = 0; t < cn; t++) {
                    double d = (cx[t] - px) * (double) (cx[t] - px) + (cz[t] - pz) * (double) (cz[t] - pz);
                    if (d < best) {best = d; plane = cl[t];}
                }
                if (!Double.isNaN(plane)) table = Math.min(table, plane);
            }
            double level = Math.max(Double.isInfinite(table) ? Double.NEGATIVE_INFINITY : Math.floor(table), spill);
            for (int q = 0; q < size; q++) {
                int c = members[q];
                water[c] = Float.NaN;
                if (Double.isInfinite(level)) continue;
                double depth = level - floor[c];
                if (depth <= WaterBodyLaw.WET_EPS) continue;
                if (depth > cap) {
                    double g = level - cap;
                    if (g > orig[c] + 1e-9) continue; // the ground is itself under the level by more than the cap: dry
                    floor[c] = (float) g;
                }
                water[c] = (float) level;
            }
        }
    }

    /** A wet cell's four neighbours must hold the water: hollow neighbours at or under the level are wet too (the fill made them), and any
     *  other neighbour is ground at or over the level. A neighbour that is neither (a lower dry cell) makes the cell dry. Repeats until stable. */
    private static void sealRim(float[] floor, float[] water, double[] orig, int w, int h) {
        boolean changed = true;
        int guard = 0;
        while (changed && guard++ < 64) {
            changed = false;
            for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
                int c = j * w + i;
                if (Float.isNaN(water[c])) continue;
                int[][] nb = {{i - 1, j}, {i + 1, j}, {i, j - 1}, {i, j + 1}};
                for (int[] q : nb) {
                    if (q[0] < 0 || q[1] < 0 || q[0] >= w || q[1] >= h) {water[c] = Float.NaN; changed = true; break;}
                    int d = q[1] * w + q[0];
                    double ground = Float.isNaN(floor[d]) ? orig[d] : floor[d];
                    if (!Float.isNaN(water[d])) {
                        if (Math.abs(water[d] - water[c]) > 1e-4) {water[c] = Float.NaN; changed = true; break;}
                    } else if (ground < water[c] - 1e-4) {water[c] = Float.NaN; changed = true; break;}
                }
            }
        }
    }

    private static boolean clear(boolean[] channel, int tw, int th, int x, int z) {
        int k = (int) Math.ceil(CHANNEL_CLEAR);
        for (int j = Math.max(0, z - k); j <= Math.min(th - 1, z + k); j++) for (int i = Math.max(0, x - k); i <= Math.min(tw - 1, x + k); i++) {
            if (channel[j * tw + i] && (i - x) * (i - x) + (j - z) * (j - z) <= CHANNEL_CLEAR * CHANNEL_CLEAR) return false;
        }
        return true;
    }

    /** Whether the column lies inside the valley floor of the reach that owns it: {@code |lateral| <= F - 1}, F the smaller of its two sides. */
    static boolean insideFloor(PlanetModel m, CutoffLoops loops, int x, int z) {
        var at = RiverTypes.whereWithin(m, x, z, 60);
        if (at == null) return false;
        double u = RiverTypes.lateral(m, at.cell(), at.t(), x, z);
        double f = loops.floorHalfWidth(at.cell(), at.t());
        return Math.abs(u) <= f - 1;
    }
}
