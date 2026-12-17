package org.realisticworldgen.planet.atmosphere;

import java.util.Objects;

/**
 * Semi-Lagrangian advection of one atmos field (ATMOSPHERE-DESIGN 2.3, task T8). The kernel is field-agnostic: the
 * stepper uses it for temperatures, vapour, cloud, high cloud and the marine-air fraction alike.
 *
 * <p>For each cell the departure point comes from two midpoint iterations: the seed is {@code p − s·V(p)}, then each
 * iteration sets {@code p_d = p − s·V((p + p_d_prev)/2)}, where {@code s} is the step in seconds and {@code V} the wind
 * sampled bilinearly. Velocities are in blocks per second and are converted to grid units (cells per second) by the cell
 * width. The value is a Catmull-Rom bicubic over the 4 × 4 neighbourhood of the departure point, clipped to the minimum
 * and maximum of the four cells that surround it, so the kernel never creates a new extremum.
 *
 * <p>Reads outside a bounded map return {@code ghost[edge cell]} (the climatology of the clamped edge cell, a Dirichlet
 * inflow). A winding (WRAPPED) map folds positions onto the torus. Velocities off a bounded map are read at the nearest
 * edge cell. No mass fixer lives here (T10).
 *
 * <p>Each output cell depends only on the inputs, so a row-band parallel run writes the same bits as a sequential one.
 * Non-finite inputs are read as zero and counted; a negative or non-finite step is read as zero and counted. Nothing in
 * this class throws for a numeric value. Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}.
 */
public final class AtmosAdvection {
    /** Positions beyond this many cells are clamped before any arithmetic, so every int cast stays exact. */
    private static final double SAFE = 1.0e9;

    private AtmosAdvection() {}

    /**
     * Advects {@code src} into {@code dst} over {@code seconds}, on one thread. See {@link #advect(float[], float[],
     * double[], double[], double, AtmosTopology, float[], int)}.
     *
     * @return the number of non-finite or invalid inputs that were read as zero (0 for clean input)
     */
    public static int advect(float[] src, float[] dst, double[] vx, double[] vz, double seconds,
                             AtmosTopology topo, float[] ghost) {
        return advect(src, dst, vx, vz, seconds, topo, ghost, 1);
    }

    /**
     * Advects one atmos field.
     *
     * @param src     field values per atmos cell, length at least {@code grid.count()}
     * @param dst     output per atmos cell; may be the same array as {@code src} or as {@code ghost}. An aliased input
     *                is read from a private copy, so the output is the same as with separate arrays, at any thread count
     * @param vx      block-x wind per atmos cell, m/s (blocks/s), same length rule
     * @param vz      block-z wind per atmos cell, m/s
     * @param seconds step length in seconds; a negative or non-finite value is read as zero
     * @param topo    the topology the grid is laid over (plane only; cube is phase 6)
     * @param ghost   off-map values per atmos cell, read at the clamped edge cell; may be {@code null} (zeros)
     * @param threads row bands run in parallel; the result does not depend on it (clamped to {@code [1, n]})
     * @return the number of non-finite or invalid inputs read as zero; 0 for clean input. A non-zero count means the
     *         upstream state is bad and the caller should log it or check it
     * @throws NullPointerException     if {@code src}, {@code dst}, {@code vx}, {@code vz} or {@code topo} is null
     * @throws IllegalArgumentException if an array is shorter than the grid's cell count
     */
    public static int advect(float[] src, float[] dst, double[] vx, double[] vz, double seconds,
                             AtmosTopology topo, float[] ghost, int threads) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(dst, "dst");
        Objects.requireNonNull(vx, "vx");
        Objects.requireNonNull(vz, "vz");
        Objects.requireNonNull(topo, "topo");
        AtmosGrid grid = topo.grid();
        if (grid.faces() != 1) throw new UnsupportedOperationException("cube advection is phase 6");
        int count = grid.count();
        requireLength(src.length, count, "src");
        requireLength(dst.length, count, "dst");
        requireLength(vx.length, count, "vx");
        requireLength(vz.length, count, "vz");

        // Each output cell reads a 4 x 4 stencil of src and ghost while other cells write dst, so an input that is
        // the same array as dst must be read from a copy. Taking the copy first keeps the bits identical to the
        // separate-array run. vx and vz are double arrays and cannot alias the float output.
        float[] input = dst == src ? src.clone() : src;
        float[] off = dst == ghost ? ghost.clone() : ghost;

        int invalid = 0;
        for (int i = 0; i < count; i++) {
            if (!Float.isFinite(input[i])) invalid++;
            if (!Double.isFinite(vx[i])) invalid++;
            if (!Double.isFinite(vz[i])) invalid++;
        }
        if (off != null) {
            for (int i = 0, end = Math.min(count, off.length); i < end; i++) {
                if (!Float.isFinite(off[i])) invalid++;
            }
        }
        double dt = seconds;
        if (!(Double.isFinite(dt) && dt >= 0)) {
            invalid++;
            dt = 0;
        }

        Field f = new Field(topo, grid.n(), input, dst, vx, vz, off, dt);
        // Row bands on the reused workers of RowBands (T29p); the band boundaries are the same as before.
        RowBands.run(f.n, threads, f::rows);
        return invalid;
    }

    private static void requireLength(int actual, int count, String name) {
        if (actual < count) throw new IllegalArgumentException(name + " must hold " + count + " atmos cells, has " + actual);
    }

    /** Catmull-Rom cubic through four equally spaced samples at parameter {@code t} in [0, 1]. */
    static double catmullRom(double p0, double p1, double p2, double p3, double t) {
        return p1 + 0.5 * t * (p2 - p0 + t * (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3 + t * (3.0 * (p1 - p2) + p3 - p0)));
    }

    /** Per-call state shared by the row bands. Read-only except {@code dst}, which each band writes in its own rows. */
    private static final class Field {
        final AtmosTopology topo;
        final int n;
        final boolean wrapped;
        final float[] value;
        final float[] dst;
        final double[] vx;
        final double[] vz;
        final float[] ghost;
        final double invWidth;
        final double seconds;

        Field(AtmosTopology topo, int n, float[] value, float[] dst, double[] vx, double[] vz,
              float[] ghost, double seconds) {
            this.topo = topo;
            this.n = n;
            this.wrapped = topo.wrapped();
            this.value = value;
            this.dst = dst;
            this.vx = vx;
            this.vz = vz;
            this.ghost = ghost;
            this.invWidth = 1.0 / topo.grid().cellWidth();
            this.seconds = seconds;
        }

        /** Advects the rows {@code z0 <= z < z1}; each cell writes only its own {@code dst} entry. */
        void rows(int z0, int z1) {
            double[] v = new double[2];
            for (int z = z0; z < z1; z++) {
                for (int x = 0; x < n; x++) {
                    double px = x, pz = z;
                    velocityAt(px, pz, v);
                    double dx = px - seconds * v[0];
                    double dz = pz - seconds * v[1];
                    for (int k = 0; k < 2; k++) {
                        velocityAt(0.5 * (px + dx), 0.5 * (pz + dz), v);
                        dx = px - seconds * v[0];
                        dz = pz - seconds * v[1];
                    }
                    int i = topo.cellOrMinusOne(x, z);
                    dst[i] = (float) interpolate(foldDeparture(dx), foldDeparture(dz));
                }
            }
        }

        /** Bilinear wind at a grid position, in cells per second, into {@code out[0]} (x) and {@code out[1]} (z). */
        void velocityAt(double qx, double qz, double[] out) {
            qx = safe(qx);
            qz = safe(qz);
            if (wrapped) {
                qx = fold(qx);
                qz = fold(qz);
            } else {
                qx = AtmosMath.clamp(qx, 0, n - 1);
                qz = AtmosMath.clamp(qz, 0, n - 1);
            }
            double fx = Math.floor(qx), fz = Math.floor(qz);
            double tx = qx - fx, tz = qz - fz;
            int i0 = (int) fx, j0 = (int) fz;
            int i1 = i0 + 1, j1 = j0 + 1;
            if (!wrapped) {
                i1 = Math.min(i1, n - 1);
                j1 = Math.min(j1, n - 1);
            }
            int c00 = topo.cellOrMinusOne(i0, j0), c10 = topo.cellOrMinusOne(i1, j0);
            int c01 = topo.cellOrMinusOne(i0, j1), c11 = topo.cellOrMinusOne(i1, j1);
            out[0] = bilinear(vx, c00, c10, c01, c11, tx, tz) * invWidth;
            out[1] = bilinear(vz, c00, c10, c01, c11, tx, tz) * invWidth;
        }

        private double bilinear(double[] field, int c00, int c10, int c01, int c11, double tx, double tz) {
            double a = finiteOr0(field[c00]), b = finiteOr0(field[c10]);
            double c = finiteOr0(field[c01]), d = finiteOr0(field[c11]);
            return (1 - tx) * (1 - tz) * a + tx * (1 - tz) * b + (1 - tx) * tz * c + tx * tz * d;
        }

        /** Catmull-Rom bicubic at a departure point, clipped to the four cells that surround it. */
        private double interpolate(double gx, double gz) {
            int ix = (int) Math.floor(gx), iz = (int) Math.floor(gz);
            double tx = gx - Math.floor(gx), tz = gz - Math.floor(gz);
            double r0 = column(ix, iz - 1, tx);
            double r1 = column(ix, iz, tx);
            double r2 = column(ix, iz + 1, tx);
            double r3 = column(ix, iz + 2, tx);
            double value = catmullRom(r0, r1, r2, r3, tz);
            // The bracketing cells. An axis whose fraction is exactly zero has no second cell with weight, so its
            // neighbour does not bound the result (keeps a zero-wind axis symmetric and a zero step exact).
            int ix1 = tx > 0 ? ix + 1 : ix;
            int iz1 = tz > 0 ? iz + 1 : iz;
            double s00 = read(ix, iz), s10 = read(ix1, iz);
            double s01 = read(ix, iz1), s11 = read(ix1, iz1);
            double lo = Math.min(Math.min(s00, s10), Math.min(s01, s11));
            double hi = Math.max(Math.max(s00, s10), Math.max(s01, s11));
            return AtmosMath.clamp(value, lo, hi);
        }

        private double column(int ix, int jz, double tx) {
            return catmullRom(read(ix - 1, jz), read(ix, jz), read(ix + 1, jz), read(ix + 2, jz), tx);
        }

        /** One stencil read: the field on the map, the ghost climatology of the edge cell off a bounded map. */
        private double read(int ix, int iz) {
            int c = topo.cellOrMinusOne(ix, iz);
            if (c >= 0) return finiteOr0(value[c]);
            int edge = topo.cellOrMinusOne(Math.max(0, Math.min(n - 1, ix)), Math.max(0, Math.min(n - 1, iz)));
            if (ghost == null || edge >= ghost.length) return 0;
            return finiteOr0(ghost[edge]);
        }

        /** A departure coordinate folded onto the torus, or clamped to the one-cell margin of a bounded map. */
        private double foldDeparture(double d) {
            d = safe(d);
            if (wrapped) return fold(d);
            return AtmosMath.clamp(d, -n - 3, 2.0 * n + 2);
        }

        /** Folds a grid coordinate into {@code [0, n)}; the result is finite. */
        private double fold(double g) {
            double f = g - n * Math.floor(g / n);
            if (!(f >= 0 && f < n)) f = 0;
            return f;
        }

        private static double safe(double g) {
            if (Double.isNaN(g)) return 0;
            return Math.max(-SAFE, Math.min(SAFE, g));
        }

        private static double finiteOr0(double v) {
            return Double.isFinite(v) ? v : 0;
        }
    }
}
