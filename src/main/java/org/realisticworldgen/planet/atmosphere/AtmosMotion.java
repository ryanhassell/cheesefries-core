package org.realisticworldgen.planet.atmosphere;

/**
 * The weather-motion scale: how fast weather systems TRANSLATE across the world compared with the wind that carries them.
 *
 * <p>Physics runs on the real wind. Only the translation of weather is slowed: the displacement of convective cells,
 * synoptic systems, tropical cyclones and tornadoes per tick, the advection of cloud water, high cloud and upper-air
 * temperature ({@code C}, {@code H}, {@code Ta}) by the steering wind, and, on the client, the cloud cover's
 * interpolation between frames and the cloud drift. Everything else keeps the real wind: {@code V_low} (the wind a player
 * feels, the wisps, the readout), the advection of surface temperature and vapour ({@code Ts}, {@code Q}, {@code A}, the
 * climate's moisture transport), tornado and gust speeds, and every rate per tick (rain, snow, lightning, the ledger).</p>
 *
 * <p>The state keeps real velocities. A frame publishes the velocity a storm really moves with, {@code scale · v}, so a
 * client's dead reckoning, the arrival estimates and the server's own sampler agree with the integrated positions.
 * {@code scale == 1} is exactly the old behaviour, bit for bit (multiplying by 1.0 is exact), which is what every pure
 * test and soak uses; the mod sets the game rule's value at runtime ({@code realistic_worldgen:weather_speed}, percent).</p>
 */
public final class AtmosMotion {
    /** The rule's range in percent and its default (one third of the wind). */
    public static final int MIN_PERCENT = 5, MAX_PERCENT = 300, DEFAULT_PERCENT = 33;
    /** The scale a pure run uses until something sets one: the real wind. */
    public static final double UNSCALED = 1.0;

    private static volatile double scale = UNSCALED;

    private AtmosMotion() {}

    /** The process-wide scale the sampler and the client read (the stepper takes its own from the {@link StepInput}). */
    public static double scale() {return scale;}

    public static void set(double value) {scale = clamp(value);}

    public static void setPercent(int percent) {scale = fromPercent(percent);}

    /** A percent held to the rule's range, as a scale. */
    public static double fromPercent(int percent) {
        return Math.max(MIN_PERCENT, Math.min(MAX_PERCENT, percent)) / 100.0;
    }

    /** A scale held to [0.05, 3]; a non-finite one is the real wind. */
    public static double clamp(double value) {
        if (!Double.isFinite(value)) return UNSCALED;
        return Math.max(MIN_PERCENT / 100.0, Math.min(MAX_PERCENT / 100.0, value));
    }
}
