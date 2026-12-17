package org.realisticworldgen.planet.atmosphere;

/**
 * A synoptic low or high: a travelling pressure system of 8 to 15 km core (ATMOSPHERE-DESIGN 1.4, task T7).
 *
 * <p>Plain mutable data with no validation; {@link #copy()} is deep (all fields are value types).
 */
public final class SynopticSystem {
    /** LOW or HIGH (1.4). */
    public enum Sign { LOW, HIGH }

    public long id;
    public Sign sign = Sign.LOW;

    /** Centre in blocks and velocity in m/s. */
    public double x, z, vx, vz;

    /** Core radius {@code Rm} in blocks (lows 8,000 to 15,000; highs 1.5 times). */
    public double coreRadius;

    /** Peak pressure anomaly in hPa (lows -4 to -12, highs +3 to +10) and the latent part of it. */
    public double dpPeak, dpLatent;

    /** Age and lifetime in ticks. */
    public long age, life;

    /** A deep copy. */
    public SynopticSystem copy() {
        SynopticSystem s = new SynopticSystem();
        s.id = id;
        s.sign = sign;
        s.x = x;
        s.z = z;
        s.vx = vx;
        s.vz = vz;
        s.coreRadius = coreRadius;
        s.dpPeak = dpPeak;
        s.dpLatent = dpLatent;
        s.age = age;
        s.life = life;
        return s;
    }
}
