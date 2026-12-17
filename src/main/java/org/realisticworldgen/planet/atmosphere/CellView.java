package org.realisticworldgen.planet.atmosphere;

/**
 * One convective cell interpolated to a tick: everything a renderer, the sound engine or a command needs
 * (ATMOSPHERE-DESIGN 4.1, task T22). Built by {@link WeatherSampler#cells}; plain data, every field finite.
 *
 * <p>Heights are absolute Y and are not clamped to the build range (2.8 item 19, revision 2): the tower lies in
 * {@code [surfaceY, surfaceY + 563.3]} and inside the numeric guard {@link CloudGeometry#Y_MAX}. {@link #baseY} is the
 * visible base under the core, lowered by rain-cooled air ({@code baseY − 0.4·(baseY − surfaceY)·rainIntensity}).
 *
 * <p>Pure: imports only {@code java.*}.
 */
public final class CellView {
    /**
     * {@link #kind} of a virtual tropical-cyclone tower (SEVERE-VORTICES 3.2, SV-4): computed by the sampler from a vortex
     * record, not in the packet and not in the physics, never flashes. Above every {@link ConvectiveCell.Kind} ordinal.
     */
    public static final byte KIND_TC_TOWER = 16;

    /** Cell id, the low 32 bits of the stepper's id as an unsigned value (the wire record carries only those). */
    public long id;
    /** {@link ConvectiveCell.Kind} and {@link ConvectiveCell.Stage} ordinals. */
    public byte kind, stage;
    /** Centre (blocks), motion (m/s), core radius (blocks), age fraction 0..1 and updraft (m/s). */
    public float x, z, vx, vz, r, a, w;
    /** Delivered core rate (mm per tick), lightning rate (flashes per minute) and hail diameter (mm). */
    public float coreRate, flashPerMin, hailMm;
    /** Base (lowered under the core), tower top, equilibrium level and the anvil slab, absolute Y. */
    public float baseY, topY, elY, anvilBaseY, anvilTopY;
    /** Anvil reach downshear (blocks) and its unit direction (the cell's motion). */
    public float anvilRadius, anvilDirX, anvilDirZ;
    /** Gust-ring centre (blocks), radius (blocks), strength (m/s) and cold-pool share 0..1. */
    public float ringX, ringZ, ringRadius, ringStrength, coolN;
    /** The mean surface under the cell centre (the frame's {@code hMeanY}, B-spline), absolute Y. */
    public float surfaceY;
    /** Lineage generation 0..7. */
    public byte generation;
}
