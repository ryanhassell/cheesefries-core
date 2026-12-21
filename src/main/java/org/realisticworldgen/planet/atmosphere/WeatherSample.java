package org.realisticworldgen.planet.atmosphere;

/**
 * Everything the atmosphere says about one point at one tick (ATMOSPHERE-DESIGN 4.1, task T22). Filled by
 * {@link WeatherSampler#sample}; mutable and reusable, so a caller that samples every tick keeps one instance.
 *
 * <p>Never validates and never throws: the sampler sanitises every field before it returns, so every float is finite and
 * inside the range stated beside it. Heights are absolute Y in blocks and may lie above the build top (revision 2); they
 * stay inside the numeric guard [{@link CloudGeometry#MIN_Y}, {@link CloudGeometry#Y_MAX}]. A layer with no cover has
 * {@code base == top} (the ground). Temperatures are °C, winds m/s (x east, z south), rates ledger mm per tick.
 *
 * <p>Pure: imports only {@code java.*}.
 */
public final class WeatherSample {
    /** Air temperature at the sampled height, and the skin temperature of the ground below it, °C. */
    public float airC, surfaceC;
    /** Surface relative humidity 0..1 and the dew point of the air at the sampled height, °C. */
    public float rh, dewpointC;
    /** Sea-level-reduced pressure (1013.25 + p'), hPa, and its change between the two frames, hPa per minute. */
    public float pressureHpa, tendencyHpaPerMin;
    /** Wind (grid wind, terrain factors and gust rings), m/s, and the gust texture added on top of it, m/s (≥ 0). */
    public float windX, windZ, gust;
    /** Delivered precipitation reaching the ground, mm per tick, split by phase. */
    public float rainMmPerTick, snowMmPerTick;
    /** {@code 1 − exp(−rate / P0)} of the rain and the snow rate (0..1). */
    public float rainIntensity, snowIntensity;
    /** Freezing-rain share 0..1 (warm layer aloft over freezing ground), hail diameter mm, virga intensity 0..1. */
    public float freezingRain, hailMm, virga;
    /** Refrozen ice pellet intensity, included in snowIntensity. */
    public float sleet;
    /** Drizzle share of the rate (0..1) and the marine-air fraction (0..1; a proxy until the frame carries A, see the sampler). */
    public float drizzle, marineAir;
    /** Cloud covers 0..1: low, mid, high and the convective towers overhead. */
    public float cloudLow, cloudMid, cloudHigh, cloudConvective;
    /** Lowest cloud base and highest cloud top overhead, decks and towers (both the ground when the sky is clear). */
    public float cloudBaseY, cloudTopY;
    /** Sky darkening 0..1 from the optical depth overhead, and the share of the sun hidden by cloud 0..1. */
    public float skyDarkness, sunOcclusion;
    /** Low-cloud type ordinal of {@link AtmosMicrophysics.LowType}: NONE, FOG, STRATUS, STRATOCUMULUS, CUMULUS. */
    public byte lowType;
    /** Lifting condensation level, equilibrium level and tropopause of the column, absolute Y. */
    public float lclY, elY, tropY;
    /** The three decks of 2.6.1, absolute Y; a deck with no cover has base = top = the ground. */
    public float lowBaseY, lowTopY, midBaseY, midTopY, highBaseY, highTopY;
    /** Fog density 0..1 (radiation, advection and valley fog), fog top Y, and 1 when the point is inside a deck or fog. */
    public float fogDensity, fogTopY, inCloud;
    /** Horizontal visibility in blocks, lightning potential 0..1, CAPE J/kg, buoyancy °C (≥ 0) and the cold-pool drop °C. */
    public float visibilityBlocks, lightningPotential, cape, buoyancy, coldPool;
    /** The nearest convective cell: its id (low 32 bits, unsigned; 0 when none). */
    public long nearestCellId;
    /**
     * Distance to the nearest rain-shaft edge in blocks (0 inside it; {@link WeatherSampler#NO_CELL_BLOCKS} when there is
     * no cell), its compass bearing in degrees (0 north = −z, 90 east = +x) and the ticks until it arrives at the
     * point's current closing speed ({@link WeatherSampler#NOT_APPROACHING} when it is not approaching).
     */
    public float nearestCoreBlocks, nearestCoreBearingDeg, nearestCoreEtaTicks;
    /**
     * INPUT, not an output (CL-9, client cloud source only): when set before the call, the sampler leaves the renewing two-copy
     * sub-grid texture out of the cloud covers, so {@link #cloudLow}, {@link #cloudMid} and {@link #cloudHigh} are the covers
     * the grid and the cells give, and holds still in cloud space when only the wind carries them. The sampler never sets or
     * clears it, so the server (which never sets it) reads bit-identical values.
     */
    public boolean textureless;
    /** Outputs the sanitiser replaced or clamped during the last fill (0 for healthy frames). */
    public int clamped;
}
