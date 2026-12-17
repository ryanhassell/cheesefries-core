package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

/**
 * The one place that knows how the atmosphere's horizontal space wraps, ends and measures distance (ATMOSPHERE-DESIGN
 * 1.2). Every stencil and every object goes through this interface, so a bounded map, a torus and later a cube are
 * different implementations and nothing else branches on the topology.
 *
 * <p>Two coordinate systems meet here. <em>Block</em> coordinates are metres from the planet centre, x and z in
 * {@code [-side/2, side/2]} on the map. <em>Grid</em> coordinates are fractional atmos cell indices, cell centres at
 * integer values, the inverse of {@code blockX = (gx + 0.5) * cellWidth - side/2} as in {@code PlanetGrid.block}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. No method throws on a numeric value:
 * non-finite inputs are read as the map centre, except that {@code onMap} and {@code inHalo} answer false for them.
 * Numeric ranges are clamped, never rejected.
 */
public interface AtmosTopology {

    /** Builds the topology of a planet. BOUNDED and WRAPPED are plane topologies; CUBE is phase 6 and is refused here. */
    static AtmosTopology of(AtmosGrid grid, PlanetConfig config) {
        if (config.topology() == PlanetConfig.Topology.CUBE) {
            throw new UnsupportedOperationException("cube atmosphere is phase 6");
        }
        return new PlaneTopology(grid, config.topology());
    }

    /** The grid this topology is laid over. */
    AtmosGrid grid();

    /** True on a torus (WRAPPED); false on a bounded map. */
    boolean wrapped();

    /**
     * The atmos cell index of integer grid coordinates on face 0: {@code grid.index(0, x, z)}. WRAPPED reduces both
     * coordinates modulo {@code n}; BOUNDED returns {@code -1} for an off-map coordinate.
     */
    int cellOrMinusOne(int x, int z);

    /** Fractional grid x of a block x: cell centres at integers, {@code (blockX + side/2)/cellWidth - 0.5}. */
    double gridX(double blockX);

    /** Fractional grid z of a block z. */
    double gridZ(double blockZ);

    /** Block x of a fractional grid x (inverse of {@link #gridX}). */
    double blockX(double gx);

    /** Block z of a fractional grid z (inverse of {@link #gridZ}). */
    double blockZ(double gz);

    /**
     * The vector {@code b - a} as {@code {dx, dz}}. WRAPPED returns the minimum image on each axis, so the result is never
     * longer than half the side; BOUNDED is the plain difference.
     */
    double[] separation(double ax, double az, double bx, double bz);

    /** The position folded into the map: WRAPPED into {@code [-side/2, side/2)} per axis; BOUNDED is the identity. */
    double[] wrap(double x, double z);

    /** True when a block position lies on the map ({@code [-side/2, side/2)} per axis, so a WRAPPED position is on it once wrapped). */
    boolean onMap(double x, double z);

    /**
     * True when a block position is on the map or within {@link AtmosGrid#HALO_BLOCKS} outside it on each axis. BOUNDED
     * only: WRAPPED is always true, because a torus has no outside.
     */
    boolean inHalo(double x, double z);

    /**
     * Latitude climate at a block position: {@code clamp(2·(z + side/2)/side − 1, −1, 1)}, the {@code PlanetGrid.latitude}
     * convention (plus z is north on a plane). Clamped, so a position far off the map stays finite.
     */
    double latitudeClimate(double x, double z);

    /**
     * Northness at a block position, {@code −latitudeClimate}: the {@code WindField.northness} convention, which the
     * rotation sense uses. The two conventions disagree on a flat planet by design (1.2, risk R7).
     */
    double north(double x, double z);
}
