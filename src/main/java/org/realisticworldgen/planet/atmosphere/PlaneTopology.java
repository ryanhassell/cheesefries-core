package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

import java.util.Objects;

/**
 * The flat planet's topology: one face, BOUNDED (a ghost ring beyond the edge, positions may sit in the 32 km halo) or
 * WRAPPED (a torus, the minimum image for every separation). See {@link AtmosTopology}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Non-finite inputs are read as the map
 * centre by the distance, grid and latitude methods, so those return a finite value for any input; {@code onMap} and
 * {@code inHalo} answer false for a non-finite position, which is not a place on any map.
 */
final class PlaneTopology implements AtmosTopology {
    private final AtmosGrid grid;
    private final boolean wrapped;
    private final double side;
    private final double half;
    private final double cellWidth;
    private final int n;

    PlaneTopology(AtmosGrid grid, PlanetConfig.Topology topology) {
        this.grid = Objects.requireNonNull(grid, "grid");
        if (topology == PlanetConfig.Topology.CUBE) throw new UnsupportedOperationException("cube atmosphere is phase 6");
        this.wrapped = topology == PlanetConfig.Topology.WRAPPED;
        this.side = grid.side();
        this.half = side / 2.0;
        this.cellWidth = grid.cellWidth();
        this.n = grid.n();
    }

    @Override public AtmosGrid grid() { return grid; }

    @Override public boolean wrapped() { return wrapped; }

    @Override public int cellOrMinusOne(int x, int z) {
        if (wrapped) return grid.index(0, Math.floorMod(x, n), Math.floorMod(z, n));
        if (x < 0 || z < 0 || x >= n || z >= n) return -1;
        return grid.index(0, x, z);
    }

    @Override public double gridX(double blockX) { return (finite(blockX) + half) / cellWidth - 0.5; }

    @Override public double gridZ(double blockZ) { return (finite(blockZ) + half) / cellWidth - 0.5; }

    @Override public double blockX(double gx) { return (finite(gx) + 0.5) * cellWidth - half; }

    @Override public double blockZ(double gz) { return (finite(gz) + 0.5) * cellWidth - half; }

    @Override public double[] separation(double ax, double az, double bx, double bz) {
        double dx = finite(bx) - finite(ax);
        double dz = finite(bz) - finite(az);
        if (wrapped) {
            dx -= side * Math.rint(dx / side);
            dz -= side * Math.rint(dz / side);
        }
        return new double[] {dx, dz};
    }

    @Override public double[] wrap(double x, double z) {
        if (!wrapped) return new double[] {finite(x), finite(z)};
        return new double[] {foldAxis(finite(x)), foldAxis(finite(z))};
    }

    @Override public boolean onMap(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) return false;
        return x >= -half && x < half && z >= -half && z < half;
    }

    @Override public boolean inHalo(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) return false;
        if (wrapped) return true;
        double outX = Math.max(0, Math.max(-half - x, x - half));
        double outZ = Math.max(0, Math.max(-half - z, z - half));
        return outX <= AtmosGrid.HALO_BLOCKS && outZ <= AtmosGrid.HALO_BLOCKS;
    }

    @Override public double latitudeClimate(double x, double z) {
        double lat = 2.0 * (finite(z) + half) / side - 1.0;
        return Math.max(-1.0, Math.min(1.0, lat));
    }

    @Override public double north(double x, double z) {
        return -latitudeClimate(x, z);
    }

    /** Folds one block coordinate into {@code [-half, half)}; the result is always finite and never equals {@code half}. */
    private double foldAxis(double v) {
        double y = v + half;
        double f = y - side * Math.floor(y / side);
        if (!(f >= 0) || f >= side) f = 0;
        return f - half;
    }

    /** Non-finite values are read as zero (the map centre); finite values pass unchanged. */
    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }
}
