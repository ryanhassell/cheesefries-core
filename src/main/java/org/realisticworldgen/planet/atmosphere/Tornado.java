package org.realisticworldgen.planet.atmosphere;

/**
 * A tornado, waterspout or cyclone-band tornado (SEVERE-VORTICES 1.2, task SV-1): a parameterised vortex that holds no water
 * and never feeds the grid. Plain mutable data with no validation; {@link #copy()} is deep. The wobble has no field here: it
 * is a pure function of {@code idLow}, the age and the tick ({@link VortexPhase#wobbleOffset}).
 */
public final class Tornado {
    /** The kind; the record's kind byte is {@code ordinal + 1} (0 is a cyclone). */
    public enum Kind { TORNADO, WATERSPOUT, BAND_TORNADO, LANDSPOUT }

    /** Life-cycle stage, in record order. */
    public enum Stage { FORMING, MATURE, ROPE }

    public long id, parentId;
    public Kind kind = Kind.TORNADO;

    /** Centre (before the wobble) in blocks and motion in m/s. */
    public double x, z, vx, vz;

    /** Peak wind drawn once (29 to 95 m/s) and the current wind. */
    public double vPeak, v;

    /** Core radius, blocks (6 to 80). */
    public double rc;

    /** Age and lifetime in ticks. */
    public long age, life;

    /** The tick the tornado was born; a multiple of 4 so the client's {@code frame tick - 4 * ageQ} equals it exactly. */
    public long birthTick;

    public Stage stage = Stage.FORMING;

    /** +1 cyclonic, -1 anticyclonic. */
    public int sense = 1;

    /** The parent's cloud base, absolute Y. */
    public double baseY;

    /** Funnel reach as a share of the way from cloud to ground (0 to 1); the record's {@code eyeQ}. */
    public double funnelReach;

    public boolean touchdown, overWater, commanded;

    /** A deep copy. */
    public Tornado copy() {
        Tornado t = new Tornado();
        t.id = id;
        t.parentId = parentId;
        t.kind = kind;
        t.x = x;
        t.z = z;
        t.vx = vx;
        t.vz = vz;
        t.vPeak = vPeak;
        t.v = v;
        t.rc = rc;
        t.age = age;
        t.life = life;
        t.birthTick = birthTick;
        t.stage = stage;
        t.sense = sense;
        t.baseY = baseY;
        t.funnelReach = funnelReach;
        t.touchdown = touchdown;
        t.overWater = overWater;
        t.commanded = commanded;
        return t;
    }
}
