package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

/**
 * Sizing of the whole-planet atmosphere grid (ATMOSPHERE-DESIGN 1.2). The block spacing is fixed by the planet size
 * class, so a storm is the same size on every planet; the grid only gets more cells as the planet grows.
 *
 * <p>Cell index layout matches {@code PlanetGrid}: {@code (face * n + z) * n + x}, so row order runs along x. Model
 * cell indices use the same layout over the model resolution, {@code (face * res + z) * res + x} with
 * {@code res = n * modelPerAtmos}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. The canonical constructor clamps
 * out-of-range components instead of throwing, and keeps them consistent with each other: the model resolution
 * {@code n * modelPerAtmos} never exceeds {@link #MAX_MODEL_RESOLUTION}, so every index method stays inside {@code int}.
 * {@link #of} is the only producer used by the game and never clamps for a valid {@link PlanetConfig}. Counting
 * clamps is deferred to the service counters (T7/T19); until then the constructor clamps silently.
 */
public record AtmosGrid(int faces, int n, double cellWidth, int modelPerAtmos, int side, PlanetConfig.Topology topology) {
    /** Off-map reach of objects on a bounded map (1.2, 4.x): a storm can cross the edge from 32 km away. */
    public static final int HALO_BLOCKS = 32_000;

    static final int MIN_N = 8;
    static final int MAX_SIDE = 1_048_576;
    static final int MAX_N = 1024;
    static final int MAX_MODEL_PER_ATMOS = 1024;
    /** PlanetConfig's largest resolution; bounds {@code n * modelPerAtmos} so model indices fit in an int. */
    static final int MAX_MODEL_RESOLUTION = 1024;

    public AtmosGrid {
        faces = Math.clamp(faces, 1, 6);
        side = Math.clamp(side, 1, MAX_SIDE);
        n = Math.clamp(n, 1, MAX_N);
        modelPerAtmos = Math.clamp(modelPerAtmos, 1, Math.min(MAX_MODEL_PER_ATMOS, MAX_MODEL_RESOLUTION / n));
        if (!(cellWidth > 0) || !Double.isFinite(cellWidth)) cellWidth = side / (double) n;
        if (topology == null) topology = PlanetConfig.Topology.BOUNDED;
    }

    /**
     * Builds the atmos grid for a planet: target spacing 512, 1,024 or 2,048 blocks by size class (1.2). This is the
     * only producer that keeps {@code cellWidth == side / n} exactly; the constructor keeps a finite positive
     * {@code cellWidth} as given, so direct callers must pass a consistent one.
     */
    public static AtmosGrid of(PlanetConfig c) {
        int side = c.side();
        int delta = side <= 16_384 ? 512 : side <= 262_144 ? 1_024 : 2_048;
        double target = side / (double) delta;
        int resolution = c.resolution();
        int n = (int) Math.round(target);
        if (n < MIN_N || resolution % n != 0) n = nearestDivisor(resolution, target);
        return new AtmosGrid(c.faces(), n, side / (double) n, resolution / n, side, c.topology());
    }

    /**
     * The divisor of {@code resolution} closest to {@code target} among divisors of at least {@link #MIN_N}; ties go to
     * the larger divisor. Falls back to the whole resolution when no divisor qualifies (cannot happen for a valid
     * {@link PlanetConfig}, whose resolution is at least 32).
     */
    static int nearestDivisor(int resolution, double target) {
        int best = resolution;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int d = MIN_N; d <= resolution; d++) {
            if (resolution % d != 0) continue;
            double distance = Math.abs(d - target);
            if (distance <= bestDistance) {
                best = d;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** Model cells per side of the whole model grid, per face. */
    public int modelResolution() { return n * modelPerAtmos; }

    /** Number of atmos cells over all faces. */
    public int count() { return faces * n * n; }

    /** Atmos index of a cell. No wrapping: the caller ensures {@code 0 <= x, z < n} and a valid face. */
    public int index(int face, int x, int z) { return (face * n + z) * n + x; }

    public int face(int i) { return i / (n * n); }

    public int x(int i) { return i % n; }

    public int z(int i) { return i / n % n; }

    /** Horizontal area of one atmos cell, in square blocks. */
    public double areaBlocks2() { return cellWidth * cellWidth; }

    /** Horizontal area of one atmos cell in square kilometres (one block is one metre). */
    public double areaKm2() { return areaBlocks2() / 1.0e6; }

    /** Model-grid indices of the model cells inside one atmos cell, in row order (length {@code modelPerAtmos²}). */
    public int[] modelCellsOf(int atmosCell) {
        int res = modelResolution();
        int m = modelPerAtmos;
        int face = face(atmosCell), ax = x(atmosCell), az = z(atmosCell);
        int[] out = new int[m * m];
        int k = 0;
        for (int mz = az * m; mz < az * m + m; mz++) {
            for (int mx = ax * m; mx < ax * m + m; mx++) {
                out[k++] = (face * res + mz) * res + mx;
            }
        }
        return out;
    }

    /** The atmos cell that contains a model cell. */
    public int atmosOfModel(int modelCell) {
        int res = modelResolution();
        int perFace = res * res;
        int face = modelCell / perFace;
        int local = modelCell % perFace;
        int mz = local / res, mx = local % res;
        return index(face, mx / modelPerAtmos, mz / modelPerAtmos);
    }
}
