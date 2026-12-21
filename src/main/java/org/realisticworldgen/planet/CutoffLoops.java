package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.MeanderGrowthLaw;
import org.realisticworldgen.planet.riverform.MeanderGrowthOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * RIVER-TYPES-V2 RT-25c (design 4.1a): the cut-off loops of the small-stream meanders, in world block coordinates.
 *
 * <p>RT-25a's L1 runs record every neck and chute cutoff beside the per-segment cache ({@link SmallMeanders#cutoffRecords}), in the
 * segment's own block frame. This class puts them on the planet: it indexes every segment by the 64-block buckets its base path (plus the
 * belt the cap allows) touches, so a column asks for the loops near it with one hash lookup and builds only the segments it needs (the
 * same segments the sampler's lateral builds for a river column). Every answer is a pure function of the stored fields and the seed, so a
 * fresh and a reloaded planet, and any two chunks, agree.
 */
public final class CutoffLoops {
    /** One abandoned loop. {@code pond} is true while the loop is younger than the oxbow life (a neck cutoff's lake, a chute loop's pool), else
     *  it is a scar; {@code x, z} are the loop's centreline points in world block units (the L1 line before it was cut off); {@code width} is
     *  the wetted width of the stream at the loop; the box is the loop's bounds padded by everything a pond or scar may cover. */
    public record Loop(int seg, int index, boolean pond, boolean chute, int step, double[] x, double[] z, double width,
                       int minX, int minZ, int maxX, int maxZ, long seed) {
        public boolean boxContains(int bx, int bz) {return bx >= minX && bx <= maxX && bz >= minZ && bz <= maxZ;}
    }

    /** Loops bigger than this (blocks, either side of the padded box) are not turned into water: a window that big is not a small-stream pond. */
    public static final int MOST_EXTENT = 220;
    private static final int BUCKET = 64;
    private static final List<Loop> NONE = List.of();

    private final PlanetModel model;
    private final SmallMeanders sm;
    private final double cw, side;
    private final boolean wrapped;
    private final Map<Long, int[]> buckets;
    private final AtomicReferenceArray<List<Loop>> bySeg;

    public static CutoffLoops of(PlanetModel model) {
        return model.deriveOnce(CutoffLoops.class, () -> new CutoffLoops(model));
    }

    private CutoffLoops(PlanetModel model) {
        this.model = model;
        this.sm = model.rivers.smallMeanders();
        this.cw = model.config.cellWidth();
        this.side = model.config.side();
        this.wrapped = model.config.topology() == PlanetConfig.Topology.WRAPPED;
        int n = sm == null ? 0 : sm.segmentCount();
        bySeg = new AtomicReferenceArray<>(n);
        if (sm == null) {buckets = Map.of(); return;}
        double reach = RiverNetwork.MEANDER_CAP * cw + 48;
        Map<Long, List<Integer>> tmp = new HashMap<>();
        for (int seg = 0; seg < n; seg++) {
            double[][] p = path(seg, false);
            int prevX0 = 0, prevX1 = -1, prevZ0 = 0, prevZ1 = -1;
            for (int i = 0; i < p[0].length; i++) {
                double[] w = world(seg, p[0][i], p[1][i]);
                int b0x = Math.floorDiv((int) Math.floor(w[0] - reach), BUCKET), b1x = Math.floorDiv((int) Math.floor(w[0] + reach), BUCKET);
                int b0z = Math.floorDiv((int) Math.floor(w[1] - reach), BUCKET), b1z = Math.floorDiv((int) Math.floor(w[1] + reach), BUCKET);
                // The previous point already registered this segment throughout the overlap.
                // Keep the tail check for nonconsecutive returns, including across the wrap.
                if (b0x == prevX0 && b1x == prevX1 && b0z == prevZ0 && b1z == prevZ1) continue;
                for (int bz = b0z; bz <= b1z; bz++) for (int bx = b0x; bx <= b1x; bx++) {
                    if (bx >= prevX0 && bx <= prevX1 && bz >= prevZ0 && bz <= prevZ1) continue;
                    var list = tmp.computeIfAbsent(key(bx, bz), k -> new ArrayList<>(2));
                    if (list.isEmpty() || list.get(list.size() - 1) != seg) list.add(seg);
                }
                prevX0 = b0x; prevX1 = b1x; prevZ0 = b0z; prevZ1 = b1z;
            }
        }
        buckets = HashMap.newHashMap(tmp.size());
        for (var e : tmp.entrySet()) {
            var list = e.getValue();
            int[] ids = new int[list.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = list.get(i);
            buckets.put(e.getKey(), ids);
        }
    }

    // Spread adjacent X coordinates before Long.hashCode XORs the halves. Odd multiplication is bijective.
    private static long key(int bx, int bz) {return ((long) (bx * 0x9E3779B9) << 32) ^ (bz & 0xFFFFFFFFL);}

    /** The number of L1 segments of the planet's small-meander cache. */
    public int segmentCount() {return sm == null ? 0 : sm.segmentCount();}

    /** True when this planet serves small meanders at all. */
    public boolean any() {return sm != null;}

    /** The segment's base path in its block frame: {x[], z[]} with optional {u[], w[]} (the frame the cutoff records are in). */
    private double[][] path(int seg, boolean withWidths) {
        int[] slots = sm.segmentSlots(seg);
        int S = RiverNetwork.STEPS;
        int nv = slots.length * S + 1;
        double[] px = new double[nv], pz = new double[nv];
        double[] w = withWidths ? new double[nv] : null;
        var rn = model.rivers;
        int p = 0;
        double shiftX = 0, shiftZ = 0, lastX = Double.NaN, lastZ = Double.NaN;
        for (int i = 0; i < slots.length; i++) {
            int r = slots[i];
            double x0 = rn.smX(r, 0), z0 = rn.smZ(r, 0);
            if (i > 0) {
                shiftX = RiverNetwork.unwrap(rn.smGrid(), x0, lastX / cw) - x0;
                shiftZ = RiverNetwork.unwrap(rn.smGrid(), z0, lastZ / cw) - z0;
            }
            for (int j = i == 0 ? 0 : 1; j <= S; j++) {
                px[p] = (rn.smX(r, j) + shiftX) * cw;
                pz[p] = (rn.smZ(r, j) + shiftZ) * cw;
                if (withWidths) w[p] = Math.max(1.2, 2 * rn.legacyChannelWidth(rn.smCell(r), (double) j / S, 0));
                p++;
            }
            lastX = px[p - 1];
            lastZ = pz[p - 1];
        }
        // Bucket coverage needs only coordinates. Only an actual cutoff uses width by station.
        if (!withWidths) return new double[][] {px, pz};
        double[] u = new double[nv];
        for (int i = 1; i < nv; i++) u[i] = u[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        return new double[][] {px, pz, u, w};
    }

    /** A point of the segment frame in world block units (wrapped planets: shifted into the canonical range). */
    private double[] world(int seg, double lx, double lz) {
        int face = model.grid.face(model.rivers.smCell(sm.segmentSlots(seg)[0]));
        double[] b = model.grid.block(face, lx / cw, lz / cw);
        if (wrapped) {
            b[0] -= side * Math.floor((b[0] + side / 2) / side);
            b[1] -= side * Math.floor((b[1] + side / 2) / side);
        }
        return b;
    }

    /** The loops near the block column, in segment and record order (empty for almost every column). */
    public List<Loop> near(int x, int z) {
        if (sm == null) return NONE;
        int[] segs = buckets.get(key(Math.floorDiv(x, BUCKET), Math.floorDiv(z, BUCKET)));
        if (segs == null) return NONE;
        List<Loop> out = null;
        for (int seg : segs) {
            for (Loop l : loops(seg)) {
                if (!l.boxContains(x, z)) continue;
                if (out == null) out = new ArrayList<>(2);
                out.add(l);
            }
        }
        return out == null ? NONE : out;
    }

    /** Every loop of segment {@code seg} that is small enough to be a pond (built with the segment on first use). */
    public List<Loop> loops(int seg) {
        if (sm == null) return NONE;
        var got = bySeg.get(seg);
        if (got != null) return got;
        List<Loop> built = new ArrayList<>();
        var records = sm.cutoffRecords(seg);
        if (!records.isEmpty()) {
            double[][] p = path(seg, true);
            int k = 0, steps = sm.runSteps(seg), maxSteps = MeanderGrowthOptions.DEFAULT.maxSteps();
            for (MeanderGrowthLaw.Cutoff c : records) {
                int idx = k++;
                if (c.x().length < 3) continue;
                double wid = widthAt(p, c.station());
                double[] xs = new double[c.x().length], zs = new double[c.x().length];
                double x0 = Double.POSITIVE_INFINITY, z0 = x0, x1 = Double.NEGATIVE_INFINITY, z1 = x1;
                int face = model.grid.face(model.rivers.smCell(sm.segmentSlots(seg)[0]));
                double[] b0 = model.grid.block(face, c.x()[0] / cw, c.z()[0] / cw);
                // the whole loop shares the wrap shift of its first point, so it stays one connected line
                double dx = wrapped ? -side * Math.floor((b0[0] + side / 2) / side) : 0, dz = wrapped ? -side * Math.floor((b0[1] + side / 2) / side) : 0;
                for (int i = 0; i < xs.length; i++) {
                    double[] b = model.grid.block(face, c.x()[i] / cw, c.z()[i] / cw);
                    xs[i] = b[0] + dx;
                    zs[i] = b[1] + dz;
                    x0 = Math.min(x0, xs[i]); x1 = Math.max(x1, xs[i]);
                    z0 = Math.min(z0, zs[i]); z1 = Math.max(z1, zs[i]);
                }
                int pad = (int) Math.ceil(2.5 * wid) + 10;
                int minX = (int) Math.floor(x0) - pad, minZ = (int) Math.floor(z0) - pad, maxX = (int) Math.ceil(x1) + pad, maxZ = (int) Math.ceil(z1) + pad;
                if (maxX - minX > MOST_EXTENT || maxZ - minZ > MOST_EXTENT) continue;
                long seed = model.seed ^ (seg * 0x9E3779B97F4A7C15L) ^ (idx * 0xC2B2AE3D27D4EB4FL) ^ 0x25C0FFL;
                // young: cut in the last OXBOW_LIFE of the run as it ran (a run that converged stopped at `steps`, its present; a chute's life is half)
                boolean young = steps - c.step() < MeanderGrowthLaw.OXBOW_LIFE * maxSteps * (c.chute() ? .5 : 1);
                built.add(new Loop(seg, idx, young, c.chute(), c.step(), xs, zs, wid, minX, minZ, maxX, maxZ, seed));
            }
        }
        List<Loop> done = built.isEmpty() ? NONE : List.copyOf(built);
        bySeg.compareAndSet(seg, null, done);
        return bySeg.get(seg);
    }

    private static double widthAt(double[][] p, double station) {
        double[] u = p[2], w = p[3];
        if (station <= u[0]) return w[0];
        for (int i = 1; i < u.length; i++) {
            if (station <= u[i]) {
                double f = (station - u[i - 1]) / Math.max(1e-9, u[i] - u[i - 1]);
                return w[i - 1] + (w[i] - w[i - 1]) * f;
            }
        }
        return w[w.length - 1];
    }

    /** Builds every segment (tests and the census): the number of loops, ponds and scars. */
    public int[] census() {
        int ponds = 0, scars = 0;
        if (sm != null) for (int s = 0; s < sm.segmentCount(); s++) for (Loop l : loops(s)) {if (l.pond()) ponds++; else scars++;}
        return new int[] {ponds, scars};
    }

    /** The floor half width F (blocks) of the reach at {@code t}, the smaller of its two sides (0 where the planet has no floor tables). */
    public double floorHalfWidth(int cell, double t) {
        if (sm == null || sm.floors == null) return 0;
        return Math.min(sm.floors.f(cell, t, 0), sm.floors.f(cell, t, 1));
    }
}
