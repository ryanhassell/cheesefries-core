package org.realisticworldgen.planet.atmosphere;

/**
 * A convective cell: a Lagrangian storm object on top of the grid (ATMOSPHERE-DESIGN 1.4, task T7).
 *
 * <p>Plain mutable data with no validation: the physics that writes these fields clamps them (the record-level rule
 * of section 11 applies to records, not to these objects). {@link #copy()} is deep for every field; the object holds no
 * references to other objects. Field names follow 1.4, with the ledger's condensed water {@code M} and its peak
 * {@code Mpeak} written as {@link #water} and {@link #peakWater}.
 */
public final class ConvectiveCell {
    /** Set at birth, may upgrade (1.4). */
    public enum Kind { SHOWER, THUNDER, SUPERCELL, SNOW_SQUALL, COMMANDED }

    /** From the age fraction {@code a = age / life} (1.4). */
    public enum Stage { TOWERING, MATURE, DISSIPATING, MERGED }

    /** Lineage and identity. */
    public long id;
    public long parentId;
    public int generation;

    public Kind kind = Kind.SHOWER;
    public Stage stage = Stage.TOWERING;

    /** Centre in blocks, and motion in m/s. */
    public double x, z, vx, vz;

    /** Precipitation-core radius and its target, blocks. */
    public double r, rTarget;

    /** Updraft, m/s. */
    public double w;

    /** Condensed water held (ledger mm times block squared) and its peak. */
    public double water, peakWater;

    /** Age and lifetime in ticks. */
    public long age, life;

    /**
     * The step at which the cell was born or split off (set by the caller of the birth, the daughter and the split).
     * Of two merging cells the one with the smaller birth step survives (2.8 item 14).
     */
    public long birthStep;

    /** True once this cell has split (2.8 item 13): a split happens at most once per cell, and a child never splits. */
    public boolean hasSplit;

    /** True for the split child that moves to the left of the shear (2.8 item 13). */
    public boolean leftMover;

    /**
     * The tornado bookkeeping of this cell (SEVERE-VORTICES 1.2, SV-3), saved in bits 2 to 6 of the cell flags and so zero in
     * every state that never draws a tornado (the digest and the codec are unchanged): {@link #TOR_SUPER_DRAWN} the supercell
     * draw was made once, {@link #TOR_TORNADIC} it came out tornadic, {@link #TOR_FIRST} and {@link #TOR_SECOND} the
     * first and the cyclic second tornado were born, {@link #TOR_SPOUT_DRAWN} the landspout or waterspout draw (at MATURE) was made.
     */
    public int tornadoBits;
    public static final int TOR_SUPER_DRAWN = 1, TOR_TORNADIC = 2, TOR_FIRST = 4, TOR_SECOND = 8, TOR_SPOUT_DRAWN = 16,
            TOR_MASK = 31;

    /** Gust ring radius (blocks), its strength (m/s) and the cold pool (degrees Celsius). */
    public double ro, ringStrength, cpool;

    /** Lightning rate per minute and hail diameter in millimetres. */
    public double flashPerMin, hailMm;

    /** Shape variety, radians. */
    public double lobePhase;

    /** Cloud base, current tower top and equilibrium level, absolute Y in blocks. */
    public double baseY, topY, elY;

    /** A deep copy: every field is a value type. */
    public ConvectiveCell copy() {
        ConvectiveCell c = new ConvectiveCell();
        c.id = id;
        c.parentId = parentId;
        c.generation = generation;
        c.kind = kind;
        c.stage = stage;
        c.x = x;
        c.z = z;
        c.vx = vx;
        c.vz = vz;
        c.r = r;
        c.rTarget = rTarget;
        c.w = w;
        c.water = water;
        c.peakWater = peakWater;
        c.age = age;
        c.life = life;
        c.birthStep = birthStep;
        c.hasSplit = hasSplit;
        c.leftMover = leftMover;
        c.tornadoBits = tornadoBits;
        c.ro = ro;
        c.ringStrength = ringStrength;
        c.cpool = cpool;
        c.flashPerMin = flashPerMin;
        c.hailMm = hailMm;
        c.lobePhase = lobePhase;
        c.baseY = baseY;
        c.topY = topY;
        c.elY = elY;
        return c;
    }
}
