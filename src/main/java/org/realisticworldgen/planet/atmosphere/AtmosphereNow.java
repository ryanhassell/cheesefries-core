package org.realisticworldgen.planet.atmosphere;

import java.util.List;

/**
 * What the live atmosphere says at one client (or server) tick (phase-2 plan P2-3): one immutable object per tick, built by
 * {@link AtmosphereTimeline#advance}, so any thread may read the last one. Pure: no Minecraft imports.
 *
 * <p>{@link #camera} and {@link #feet} are the displayed player scalars: the sampled truth with the surface fade, the stale
 * fade and the intro ramp applied, the 20-tick correction of every late frame, point packet and hold added, and the 100-tick
 * jump blend mixed in. Wind is in blocks per tick. {@link #jumpBlend} is the weight of the held pre-jump state (1 at the
 * moment the new clock takes over, 0 after {@link AtmosphereTimeline#BLEND_TICKS}).
 *
 * @param ready          true once a frame and a clock anchor are held (false: draw nothing, rain 0, sky as clear)
 * @param generation     bumped on forget, on a new source and on every jump (a hold that ends), for the cloud tiles
 * @param weatherTick    the displayed weather tick at this tick's start (no partial tick)
 * @param holding        true while the newest pair is held at its end (a jump or a packet more than 200 ticks late)
 * @param frameA         the frame pair the sample came from, {@code alpha} the position between them (past 1 = extrapolating)
 * @param extrapolateTicks ticks past the newest frame, 0 when interpolating or holding
 * @param cells          the interpolated convective cells within {@link AtmosphereTimeline#CELL_RADIUS} blocks of the camera
 * @param flashes        the lightning flashes with a tick in this advance's {@code [from, to)}, same radius
 */
public record AtmosphereNow(boolean ready, long sourceId, long generation, long gameTime, double weatherTick,
                            double jumpBlend, double introRamp, double staleFactor, boolean holding,
                            WeatherFrame frameA, WeatherFrame frameB, double alpha, double extrapolateTicks,
                            Player camera, Player feet, List<CellView> cells, List<FlashEvent> flashes) {

    /** The state before any frame: nothing ready, clear sky. */
    public static final AtmosphereNow EMPTY = new AtmosphereNow(false, 0, 0, 0, 0, 0, 0, 1, false, null, null, 0, 0,
            Player.CALM, Player.CALM, List.of(), List.of());

    /**
     * The scalars of one point. Intensities 0..1, {@code hailMm} the diameter, covers 0..1, wind in blocks per tick (x east,
     * z south), {@code rainMm} and {@code snowMm} the delivered ledger rates per tick.
     */
    public record Player(float rain, float snow, float hailMm, float windX, float windZ, float skyDarkness,
                         float cloudLow, float cloudMid, float cloudHigh, float cloudConvective, float lightningPotential,
                         float freezingRain, float fogDensity, float sunOcclusion, float rainMm, float snowMm,
                         float virga, float sleet) {
        /** Compatible constructor for existing render and probe callers. */
        public Player(float rain, float snow, float hailMm, float windX, float windZ, float skyDarkness,
                         float cloudLow, float cloudMid, float cloudHigh, float cloudConvective, float lightningPotential,
                         float freezingRain, float fogDensity, float sunOcclusion, float rainMm, float snowMm,
                         float virga) {
            this(rain, snow, hailMm, windX, windZ, skyDarkness, cloudLow, cloudMid, cloudHigh, cloudConvective, lightningPotential, freezingRain, fogDensity, sunOcclusion, rainMm, snowMm, virga, 0);
        }
        /** Number of scalars of {@link #toVector}. */
        public static final int SIZE = 18;
        public static final Player CALM = new Player(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        /** The scalars in declaration order. */
        public float[] toVector() {
            return new float[] {rain, snow, hailMm, windX, windZ, skyDarkness, cloudLow, cloudMid, cloudHigh,
                    cloudConvective, lightningPotential, freezingRain, fogDensity, sunOcclusion, rainMm, snowMm, virga, sleet};
        }

        /** The inverse of {@link #toVector}. */
        public static Player of(float[] v) {
            return new Player(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13],
                    v[14], v[15], v[16], v.length > 17 ? Math.clamp(v[17], 0, Math.max(0, v[1])) : 0);
        }

        /** Wind speed, blocks per tick. */
        public double windSpeed() {
            return StrictMath.hypot(windX, windZ);
        }
    }
}
