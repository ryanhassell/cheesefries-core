package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.TerraceFragmentLaw;
import org.realisticworldgen.planet.riverform.ValleyFloorLaw;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * RIVER-TYPES-V2 VF-5 (T12 terraced, design 4.1 and L6 of 4.0): WHERE the older floor's tread stands on one reach. The height is
 * {@code held + Z_t} ({@link ValleyFloorLaw#treadRise}); the place is what {@link TerraceFragmentLaw} (L6) dates from a migration history:
 * a patch last reworked before the incision ended stays standing, the belt that came back to a place after it is the floor, so the
 * treads are fragments, unpaired across the valley, with risers that follow the old belt edges.
 *
 * <p><b>The history is a stand-in.</b> L6 is specified on L1 history snapshots (design 4.0, {@code MeanderGrowthLaw.Result.snapshots()}), and L1
 * stores them in worlds only for small streams (RT-25a's per-segment cache); the full-mode adapter that would store them for every reach is
 * RT-R20 (wave 3, not launched). So here the {@link #K} snapshots are the reach's own final line with a lateral wander that is bounded by the
 * room the floor tables measured beside the channel ({@code F - 3 half}: the old channel stood somewhere in the floor) and that shrinks to
 * nothing at the final snapshot; the incision series is two stands, {@code Z_t} before snapshot {@link #OLD} and 0 after it. The wander is a
 * function of the arc length and the reach slot (value noise from {@link Noise}), the same for every tile that sees the reach. When L1
 * history exists the only change is where {@link #history} gets its snapshots. {@link TerraceFragmentLaw#VALIDATED_ON_REAL_INPUT} stays false.
 *
 * <p>Nothing here depends on the tile or on the ground: the law is run with an infinite ground, so every dated cell has a level, and
 * the caller keeps only the cells where the level is BELOW the ground (lowering only). The patches are therefore the same in every tile
 * that sees the reach.
 */
final class TerraceTreads {
    /** Snapshots of the history, the number that stand before the incision ended (their incision is {@code Z_t}), and the node spacing in blocks. */
    static final int K = 16, OLD = 10;
    static final double NODE = 8;
    /** Largest raster the law is run on (cells); a longer reach gets no treads rather than a slow tile. */
    static final int MAX_CELLS = 250_000;

    private final TerraceFragmentLaw.Grid grid;
    private final float[] level;
    private final TerraceFragmentLaw.Result result;

    private TerraceTreads(TerraceFragmentLaw.Grid grid, float[] level, TerraceFragmentLaw.Result result) {
        this.grid = grid; this.level = level; this.result = result;
    }

    /** The law's result (patches, risers), for the census and the tests. */
    TerraceFragmentLaw.Result result() {return result;}

    /** The tread level, metres, at a tile-frame point, or NaN where no tread stands (floor, undated, outside the reach's raster). */
    double level(double x, double z) {
        int ix = (int) Math.floor((x - grid.x0()) / grid.cell()), iy = (int) Math.floor((z - grid.y0()) / grid.cell());
        if (ix < 0 || iy < 0 || ix >= grid.nx() || iy >= grid.ny()) return Double.NaN;
        return level[iy * grid.nx() + ix];
    }

    /** The reach's terrace reading at station coordinate {@code at} in 0..16 (linear between the stations). */
    static double terraceAt(FloorPlaning.Reach r, double at) {
        int s = Math.max(0, Math.min(FloorPlaning.STATIONS - 2, (int) at));
        double w = Math.max(0, Math.min(1, at - s));
        return r.terrace[s] + (r.terrace[s + 1] - r.terrace[s]) * w;
    }

    /** The weight in 0..1 with which the tread tier replaces the plain floor rule at station coordinate {@code at} ({@code terrace >= .4}, faded in over .2). */
    static double gate(FloorPlaning.Reach r, double at) {
        double x = (terraceAt(r, at) - ValleyFloorLaw.TERRACE_MIN) / .2;
        x = Math.max(0, Math.min(1, x));
        return x * x * x * (x * (6 * x - 15) + 10);
    }

    /** The tread field of a reach, or null where the reach has no tread tier ({@code Z_t = 0}, no station with {@code terrace >= .4}, or a raster too big). */
    static TerraceTreads build(FloorPlaning.Reach r) {
        if (!(r.tread > 0) || r.terrace == null) return null;
        double top = 0;
        for (double t : r.terrace) top = Math.max(top, t);
        if (top < ValleyFloorLaw.TERRACE_MIN) return null;
        // nodes every NODE blocks along the 17-point line
        List<double[]> nodes = new ArrayList<>(); // x, z, station coordinate, arc, normal x, normal z
        double arc = 0;
        for (int s = 0; s < FloorPlaning.STATIONS - 1; s++) {
            double dx = r.px[s + 1] - r.px[s], dz = r.pz[s + 1] - r.pz[s], len = Math.hypot(dx, dz);
            if (len <= 1e-9) continue;
            int m = Math.max(1, (int) Math.ceil(len / NODE));
            for (int j = 0; j < m; j++) {
                double w = j / (double) m;
                nodes.add(new double[]{r.px[s] + dx * w, r.pz[s] + dz * w, s + w, arc + len * w, -dz / len, dx / len});
            }
            arc += len;
        }
        int last = FloorPlaning.STATIONS - 1, prev = FloorPlaning.STATIONS - 2;
        double ldx = r.px[last] - r.px[prev], ldz = r.pz[last] - r.pz[prev], llen = Math.hypot(ldx, ldz);
        if (llen <= 1e-9 || nodes.size() < 2) return null;
        nodes.add(new double[]{r.px[last], r.pz[last], last, arc, -ldz / llen, ldx / llen});
        double cell = FineErosion.CELL;
        double pad = r.fMax + 2 * cell, minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (double[] n : nodes) {
            minX = Math.min(minX, n[0]); maxX = Math.max(maxX, n[0]); minZ = Math.min(minZ, n[1]); maxZ = Math.max(maxZ, n[1]);
        }
        var grid = new TerraceFragmentLaw.Grid(minX - pad, minZ - pad, cell, (int) Math.ceil((maxX - minX + 2 * pad) / cell) + 1,
                (int) Math.ceil((maxZ - minZ + 2 * pad) / cell) + 1);
        if ((long) grid.nx() * grid.ny() > MAX_CELLS) return null;
        float[] ground = new float[grid.size()];
        Arrays.fill(ground, Float.POSITIVE_INFINITY);
        var input = history(r, nodes, grid, ground);
        var result = TerraceFragmentLaw.compute(input);
        float[] level = new float[grid.size()];
        for (int i = 0; i < level.length; i++) level[i] = result.isTread(i) ? result.level()[i] : Float.NaN;
        return new TerraceTreads(grid, level, result);
    }

    /** The stand-in migration history of the reach (see the class comment). */
    private static TerraceFragmentLaw.Input history(FloorPlaning.Reach r, List<double[]> nodes, TerraceFragmentLaw.Grid grid, float[] ground) {
        int n = nodes.size();
        double[] room = new double[n], width = new double[n], floorAt = new double[n];
        double halfSum = 0;
        for (int i = 0; i < n; i++) {
            double at = nodes.get(i)[2];
            int s = Math.max(0, Math.min(FloorPlaning.STATIONS - 2, (int) at));
            double w = Math.max(0, Math.min(1, at - s));
            double half = r.half[s] + (r.half[s + 1] - r.half[s]) * w;
            double fl = r.f[2 * s] + (r.f[2 * s + 2] - r.f[2 * s]) * w, fr = r.f[2 * s + 1] + (r.f[2 * s + 3] - r.f[2 * s + 1]) * w;
            room[i] = Math.max(0, Math.min(fl, fr) - 3 * half);
            width[i] = 2 * half;
            floorAt[i] = r.held[s] + (r.held[s + 1] - r.held[s]) * w;
            halfSum += half;
        }
        double lambda = Math.max(48, 22 * halfSum / n), bendWave = Math.max(24, 10 * halfSum / n);
        long seed = 0x7E44ACE5L ^ (long) r.slot * 0x9E3779B97F4A7C15L;
        var snaps = new ArrayList<TerraceFragmentLaw.Snapshot>();
        double[] incision = new double[K];
        for (int k = 0; k < K; k++) {
            double reach = 1 - k / (double) (K - 1); // the oldest channel stood the furthest from the final one; the last is the final line
            long sk = seed ^ (k + 1) * 0xC2B2AE3D27D4EB4FL;
            double[] x = new double[n], z = new double[n];
            for (int i = 0; i < n; i++) {
                double[] nd = nodes.get(i);
                // one wandering path (the channel migrating, so every older line is the same wander further out) with a smaller change per snapshot:
                // at any place the old belts lie on ONE side of the final line, which is what leaves the treads unpaired across the valley
                double wander = .8 * Noise.value(seed, nd[3] / lambda, 0, 0) + .35 * Noise.value(sk, nd[3] / (.6 * lambda), 0, 0);
                // and the bends of the old channel (a wavelength of about 5 W, a few channel widths of lateral swing, mostly shared by the snapshots, a little new in each), which
                // is what scallops the edge of the union of the belts
                double bends = .6 * Math.min(room[i], 30) * (.8 * Noise.value(seed ^ 0x5DEECE66DL, nd[3] / bendWave, 0, 0) + .3 * Noise.value(sk ^ 0x5DEECE66DL, nd[3] / bendWave, 0, 0));
                double o = reach * room[i] * StrictMath.tanh(2.2 * wander) + (k == K - 1 ? 0 : (.35 + .65 * reach) * bends);
                x[i] = nd[0] + nd[4] * o;
                z[i] = nd[1] + nd[5] * o;
            }
            snaps.add(new TerraceFragmentLaw.Snapshot(k + 1, x, z, width.clone()));
            incision[k] = k < OLD ? r.tread : 0;
        }
        return new TerraceFragmentLaw.Input(grid, ground, snaps, incision, floorAt, seed);
    }
}
