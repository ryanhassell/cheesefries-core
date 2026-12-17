package org.realisticworldgen.planet.atmosphere;

/**
 * One synoptic low or high interpolated to a tick (ATMOSPHERE-DESIGN 1.4 and 4.1, task T22). Built by
 * {@link WeatherSampler#systems}; plain data, every field finite.
 *
 * <p>Pure: imports only {@code java.*}.
 */
public final class SystemView {
    /** System id, the low 32 bits of the stepper's id as an unsigned value. */
    public long id;
    /** True for a high, false for a low. */
    public boolean high;
    /** Centre (blocks), motion (m/s) and core radius {@code Rm} (blocks). */
    public float x, z, vx, vz, coreRadius;
    /** Peak and latent pressure anomaly (hPa) and the current envelope {@code 20·tanh((dpPeak·sin²(π·age/life) + dpLatent)/20)}. */
    public float dpPeak, dpLatent, dp;
    /** Age and lifetime in ticks. */
    public float age, life;
}
