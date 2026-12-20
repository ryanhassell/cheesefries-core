package org.realisticworldgen.planet.atmosphere;

/**
 * One tropical cyclone, tornado, waterspout or band tornado interpolated to a tick: what a renderer, the sound engine, a
 * warning or a command needs (SEVERE-VORTICES 1, 3 and 4, task SV-4). Built by {@link WeatherSampler#vortices}; plain data,
 * every field finite.
 *
 * <p>Records are matched by id between the two frames of a pair and interpolated linearly (position by the minimum image on
 * a torus). A record present only in the newer frame is a newcomer: it comes in over the pair ({@link #presence} rises
 * {@code smooth(alpha)} from 0), one span upstream; a record only in the older frame (removed, or dropped by the packet's
 * nearest-4 and nearest-12 caps) goes out the same way. Past the newer frame the vortex dead-reckons on its velocity (at
 * most {@link WeatherSampler#DEAD_RECKON_TICKS}); {@link #funnelAlpha} fades to 0 between 20 and 40 s of staleness.
 * {@link #phase} is the INTEGRATED band phase, unwrapped between the two frames and advanced past the newer one with
 * {@code omega * (t - t_k)}.
 *
 * <p>Pure: imports only {@code java.*}.
 */
public final class VortexView {
    /** The record's low 32 bits as an unsigned value (the id of the cell views derived from it adds high bits). */
    public long id;
    /** {@link VortexRec} kind (0 cyclone, 1 tornado, 2 waterspout, 3 band tornado, 4 landspout) and stage ordinal. */
    public byte kind, stage;
    /** +1 turns counter-clockwise on the map (cyclonic in the north), -1 clockwise. See {@link VortexRec#anticyclonic}. */
    public byte sense = 1;
    public boolean overWater, commanded, touchdown;
    /** 1 over water, 0 over land, lerped between the frames so the inflow angle never snaps. */
    public double overWaterFrac;
    /** The track centre (blocks) and, for a tornado, the wobbled centre the wind field is centred on. */
    public float x, z, cx, cz;
    /** Travel velocity in m/s, including the generating frame's motion scale. */
    public float vx, vz;
    /** Physical carried wind in m/s. Ordinary packet records estimate this from quantised travel. */
    public double carryX, carryZ;
    /** A cyclone's maximum wind or a tornado's current wind, m/s (before {@link #presence}). */
    public float vmax;
    /** Radius of maximum wind: a cyclone's {@code rmw} or a tornado's core radius {@code rc}, blocks. */
    public float radius;
    /** A cyclone's gale radius, Holland shape {@code b} and eye radius (blocks); 0 for a tornado. */
    public float r17, shapeB, eyeRadius;
    /** Core pressure deficit, hPa (before {@link #presence}). */
    public float deficitHpa;
    /** The integrated band phase (radians, unwrapped between the frames; only its value modulo 2 pi means anything) and its rate, radians per tick. */
    public double phase, omega;
    /** Age (ticks) and the tick the object was born (weather ticks): the wobble is a pure function of these and the id. */
    public long ageTicks, birthTick;
    /** How much of the vortex is present, 0 to 1: newcomers and dropped records ramp over a pair, never pop. */
    public float presence = 1;
    /** A tornado's funnel reach 0 to 1 (the record's) and its opacity factor from staleness (1 until 20 s, 0 from 40 s). */
    public float funnelReach, funnelAlpha = 1;
    /** The cloud base of the parent (absolute Y), from the record. */
    public float baseY;
    /** Ticks past the newer frame (0 inside the pair). */
    public float staleTicks;

    /** True for a tropical cyclone. */
    public boolean isCyclone() {
        return kind == VortexRec.KIND_CYCLONE;
    }
}
