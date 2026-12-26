package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceMicroclimate;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The one read API of the atmosphere (ATMOSPHERE-DESIGN 4.1, task T22): every consumer, server or client, reads the
 * weather at a point through these four static methods over a pair of quantised frames {@code (a, b)} = frames
 * {@code k} and {@code k + 1}.
 *
 * <h2>Interpolation, so nothing steps</h2>
 * <ul>
 *   <li><b>Time.</b> {@code α = clamp((tick − a.tick) / span, 0, 1)}, {@code span = b.tick − a.tick}. Grid fields use
 *       advective interpolation {@code (1 − α)·F_k(p − α·span_s·V) + α·F_{k+1}(p + (1 − α)·span_s·V)} with {@code V} the
 *       frame wind at {@code p} (mean of both frames) and {@code span_s = span / 20} seconds, so a front slides instead of
 *       cross-fading. At {@code α = 1} this is exactly {@code F_{k+1}(p)}, which is also the value at {@code α = 0} of the
 *       next pair, so nothing jumps at a frame boundary. The mean surface {@code hMeanY} is static terrain and is
 *       interpolated in space only. The frame carries only the low-level wind {@code V_low}; it stands in for the
 *       steering wind of 4.1.</li>
 *   <li><b>Objects</b> are matched by id between the two frames and interpolated linearly (position by the minimum image
 *       on a torus). A cell present only in {@code b} is newborn: it starts at {@code r = 0} one span upstream; a cell
 *       present only in {@code a} (removed or MERGED: a merged cell already sits on its survivor) shrinks to
 *       {@code r = 0} with no rain, flashes or ring while drifting on its velocity. Discrete kind and stage come from the
 *       nearer frame. Past {@code b} cells dead-reckon on their velocity for up to {@link #DEAD_RECKON_TICKS}.
 *       Continuity (T29s, soak criterion 9): the heading (shape, rain shaft, anvil and ring lead) turns by the shorter
 *       arc between the two records' headings instead of following the interpolated velocity, so a velocity reversing
 *       through zero never flips them in one tick; a newborn's or a removed cell's ring keeps its radius and fades with
 *       its strength; the ring's cold drop scales with the ring's share of its starting strength
 *       ({@link GustRing#presence}, applied inside {@code GustRing.cooling}); the ring's wind tapers to zero at the ring's centre ({@link #RING_CORE}).
 *       T29s2: the ring centre (each record's {@code 0.35 ro} lead along its own heading) moves along the straight chord
 *       between the two records' centres; when that chord is longer than the front can be slid over in one pair without
 *       a larger per-tick change than fading it ({@link #RING_FADE_WIND} for the wind, {@link #RING_FADE_COOL} for the
 *       cold pool), the a-record's whole ring fades out where it was while the b-record's fades in where it is. Chords
 *       that long come from the stepper (a merged cell snapping onto its survivor, a heading that turns or reverses
 *       between steps under a large ring), not from a designed front, which moves about 110 blocks in a step.</li>
 *   <li><b>Space.</b> Uniform cubic B-spline over the grid (C2; the basis of {@code PlanetGrid.bspline}), on global grid
 *       indices, so a window ({@link WeatherFrame#window}) and the whole frame sample alike. Off-map indices read the
 *       clamped edge cell on a bounded map and wrap on a torus; a point outside a window reads the window's nearest edge
 *       cell. Object contributions are analytic: {@link CellShape} for rain and towers, {@link GustRing} for rings.</li>
 *   <li><b>Column height.</b> {@code airC = Ts − Γ·min(y − h̄, zTrop)} (isothermal above the tropopause, revision 2),
 *       {@code Γ = 0.09 °C per block}. The thermal reference is at least sea level in each contributing column.
 *       {@code y} is never clamped to the build range. {@code surfaceC} comes from
 *       {@code SurfaceMicroclimate.solve} through {@link AtmosphereInputs}.</li>
 *   <li><b>Sub-grid texture.</b> Two-octave value noise carried by the wind in two bounded-age copies (the pattern of
 *       {@code Pressure.synopticAt}, period {@link #TEXTURE_PERIOD} ticks, each copy weighted {@code sin²(π·age/period)}
 *       so a restart never shows). It multiplies cloud cover where cloud already exists, never creates any, never touches
 *       the precipitation rate, and adds the gust texture {@code 0.25·|V|·n}. The period is 1,200 ticks, not the 12,000 of
 *       4.1: a stateless copy moves by the current wind times its age, so a changing frame wind gives it a false drift of
 *       {@code dV/dt · age}, and only a short life bounds that (see {@link #TEXTURE_PERIOD}; a deviation for a ruling).</li>
 *   <li><b>Wind</b> = grid wind × the terrain and altitude factors of {@code LocalWind} (only when a {@link Surface} is
 *       given, see {@link #surfaceOf}) + the gust rings.</li>
 *   <li><b>Clouds</b> (revision 1 and 2): B-spline {@code hMeanY}, {@code lcl}, {@code el}; the 2.6.1 stack from
 *       {@link CloudGeometry#layers} at the point with the caller's {@code groundY} (NaN means {@code hMeanY}); valley fog
 *       from {@link CloudGeometry#valleyFog}; the tropopause lid with the frame's {@code tDay}; the numeric guard
 *       [{@code −64}, {@link CloudGeometry#Y_MAX}] and no build-range clamp.</li>
 * </ul>
 *
 * <h2>Conventions the frame does not state (recorded here for T19 and the reviewers)</h2>
 * <ul>
 *   <li>The grid's {@code precip} byte is the delivered stratiform plus drizzle rate; convective cells add their own
 *       delivered {@code coreRate} through the cell shape around the rain shaft. A stepper that also stamps cell rain into
 *       the grid byte would count it twice here. With surface inputs, warm regional rain is downscaled on dry land
 *       before computing intensity. This affects the sampled surface weather only, never the water ledger.</li>
 *   <li>The frame carries neither the marine-air fraction {@code A} nor the land fraction. {@link WeatherSample#marineAir}
 *       and the "over water" switch of the advection fog are a proxy from the mean surface: {@code smooth((63 + 4 − h̄)/8)},
 *       1 for a column at or below sea level, 0 from 4 blocks above it.</li>
 *   <li>{@link WeatherSample#buoyancy} is {@code CAPE / 180}, so it is never negative (the frame carries no negative Bu).</li>
 *   <li>{@link WeatherSample#tendencyHpaPerMin} is the frame-to-frame difference at the point; it is constant within a
 *       pair and may step at a frame boundary (it is a derivative, not a field).</li>
 * </ul>
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}; every transcendental call uses
 * {@link StrictMath}. Nothing throws on a numeric value: a NaN or infinite input (position, tick, frame float) reads as a
 * neutral value, and every output is sanitised (NaN → neutral, ranges clamped) and counted in
 * {@link WeatherSample#clamped}. The same frames and arguments always give bit-identical results; a per-thread cache
 * keeps the pairing and spatial index of the last frame pair and the cells interpolated at the last tick, which are pure
 * functions of their inputs.
 *
 * <h2>Cost (4.2: about 2 µs per sample)</h2>
 * A sample visits only the cells whose rain, tower or gust ring can reach it, the towers in a strip toward the sun
 * ({@link #SUN_REACH}), and the cells whose rain-shaft edge could be the nearest within {@link #NEAREST_REACH}; cells are
 * interpolated lazily, once per tick, when first visited. Beyond those reaches every cell's contribution is exactly zero,
 * so culled and full results are bit-identical, except that a nearest core farther than {@link #NEAREST_REACH} now
 * reads as no cell.
 */
public final class WeatherSampler {
    private WeatherSampler() {}

    /** Rain-rate scale of {@code rainIntensity = 1 − exp(−rate / P0)}, mm per tick (4.1, CAL; same as {@link CloudGeometry#P0}). */
    public static final double P0 = CloudGeometry.P0;

    /** Lapse rate of the column, °C per block (1.1). */
    public static final double GAMMA = 0.09;

    /** Ticks per second (1 m/s = 1 block/s = 0.05 blocks per tick). */
    public static final double TICKS_PER_SECOND = 20.0;

    /**
     * Period of the two-copy sub-grid texture, ticks: each copy lives one period (60 s), so the oldest copy carries at
     * most 1,200 ticks of age. Design 4.1 states 12,000 ticks; that is shortened here (T22 fix round 1, for a ruling).
     * A stateless texture can only move each copy by the current wind times its age, so a change of the frame wind
     * {@code dV} per step adds a false drift of {@code dV/step · age}: at 12,000 ticks a 1 m/s-per-step ramp already
     * broke the 0.0015 cover-per-tick contract, and a 10 m/s step change raced the pattern at about 30 blocks a tick
     * (cover 0.018 per tick). With 1,200 ticks, the wider lattices and the shallower depth below, a 3.3 m/s-per-step
     * ramp with one 10 m/s step change stays near 0.0006 per tick, and the cross-fade of the copies (about
     * {@code 2π·DEPTH·cover / period}) stays under 0.0007 per tick.
     */
    public static final double TEXTURE_PERIOD = 1_200.0;

    /**
     * Wavelength of the first and second texture octaves, blocks (was 1,600 and 700; doubled with the short period so
     * the residual drift above stays well inside the cover contract).
     */
    public static final double TEXTURE_SCALE = 3_200.0, TEXTURE_SCALE_2 = 1_400.0;

    /** Cloud cover is multiplied by {@code 1 + TEXTURE_DEPTH·(2n − 1)} with {@code n} the texture in [0, 1] (was 0.25). */
    public static final double TEXTURE_DEPTH = 0.15;

    /** Gust texture {@code 0.25·|V|·n} (4.1). */
    public static final double GUST_SHARE = 0.25;

    /** Cells dead-reckon on their velocity for at most this long past the newer frame (4.4: 60 s). */
    public static final double DEAD_RECKON_TICKS = 1_200.0;

    /** Towers this far from the point (blocks) can hide the sun (4.1). */
    public static final double SUN_REACH = 10_000.0;

    /** Tower footprint radius in core radii, for the convective cover, the sun and {@code inCloud}. */
    public static final double TOWER_RADIUS = 1.0;

    public static final double RING_CORE = 400.0;

    /**
     * The gust ring's wind is cross-faded instead of slid when its centre moves farther than this between the two records
     * of a pair, blocks (T29s2). Sliding a front of strength {@code G} over {@code D} blocks in a pair of {@code span} ticks
     * changes the wind at a fixed point by up to {@code G · D · s / span} per tick, with {@code s = √(2/e) / FRONT_WIDTH}
     * the Gaussian front's steepest slope per block; fading the old ring out where it was while the new one fades in
     * where it is changes it by at most {@code G / span}. The two meet at {@code D = 1 / s ≈ 233} blocks, whatever the span.
     * A record's ring centre moves that far in one step only when its record jumps (a merged cell snapping onto its
     * survivor) or its heading turns under a large ring's lead {@code 0.35 ro} (the stepper's velocity jitter): the
     * fastest designed front moves about 110 blocks in a step.
     */
    public static final double RING_FADE_WIND = GustRing.FRONT_WIDTH * StrictMath.sqrt(StrictMath.E / 2);

    /**
     * The ring's cold pool is cross-faded instead of slid when its centre moves farther than this between the two records,
     * blocks (T29s2): the same balance with the cooling ramp's steepest slope {@code COOL_RAMP_SLOPE / COOL_RAMP} per
     * block, {@code D = COOL_RAMP / COOL_RAMP_SLOPE ≈ 133} blocks.
     */
    public static final double RING_FADE_COOL = GustRing.COOL_RAMP / GustRing.COOL_RAMP_SLOPE;

    /** {@link WeatherSample#nearestCoreBlocks} when no cell's rain-shaft edge lies within {@link #NEAREST_REACH}. */
    public static final float NO_CELL_BLOCKS = 1.0e6f;

    /**
     * The nearest core is searched within this many blocks of rain-shaft edge (60 km); a farther cell reports
     * {@link #NO_CELL_BLOCKS}, id 0, bearing 0 and {@link #NOT_APPROACHING}, as an empty sky does.
     */
    public static final double NEAREST_REACH = 60_000.0;

    /** Target width of the buckets the cells of a frame pair are indexed in for culling, blocks. */
    static final double BUCKET_BLOCKS = 4_096.0;

    /** At most this many buckets along an axis (a bigger planet gets wider buckets). */
    static final int MAX_BUCKETS = 256;

    /** {@link WeatherSample#nearestCoreEtaTicks} when the nearest core is not approaching. */
    public static final float NOT_APPROACHING = -1f;

    /** Sea-level pressure the anomaly {@code p'} is added to, hPa. */
    public static final double SEA_LEVEL_HPA = 1013.25;

    /** Visibility range the extinction model starts from, blocks. */
    public static final double CLEAR_VISIBILITY = 4_096.0;

    /** Stream of the sub-grid texture's hash (distinct from the {@link AtmosMath} streams). */
    private static final long TEXTURE = 0x3E5A92C04B71D6F1L;

    /** The cell width used when a frame's own is not a positive finite number. */
    private static final double DEFAULT_CELL_WIDTH = 1_024.0;

    // ---- the per-point grid fields, in gather order ------------------------------------------------------------
    static final int F_CL = 0, F_CH = 1, F_CW = 2, F_PR = 3, F_RF = 4, F_FZ = 5, F_FOG = 6, F_RC = 7, F_DZ = 8,
            F_WX = 9, F_WZ = 10, F_TS = 11, F_RH = 12, F_CAPE = 13, F_PP = 14, F_HM = 15, F_LCL = 16, F_EL = 17,
            F_CM = 18, F_CU = 19, F_TDAY = 20, F_LIQUID = 21, F_WARM = 22, F_WARM_DZ = 23, F_PELLETS = 24, F_SLEET = 25,
            F_AIR_Y = 26, NF = 27;

    // The point packet carries local moisture and open-water share, but not the ledger's
    // regional tent average. Approximate its downscale against neutral ground, with the
    // same annual-rain curve and floor. Fade out across the column's moisture band and
    // towards open water. A missing surface (moisture .5) always keeps the regional rate.
    static double dryLandLoss(double moisture, double water) {
        if (!(moisture < AtmosColumn.BAND_MOISTURE_FULL) || !Double.isFinite(water)) return 0;
        double ratio = AtmosphereInputs.annualRainMm(moisture) / AtmosphereInputs.annualRainMm(.5);
        double damp = AtmosMath.smooth((moisture - AtmosColumn.BAND_MOISTURE_ON)
                / (AtmosColumn.BAND_MOISTURE_FULL - AtmosColumn.BAND_MOISTURE_ON));
        return (1 - Math.max(AtmosStatics.DOWNSCALE_FLOOR, ratio)) * (1 - damp) * (1 - AtmosMath.smooth(water));
    }

    /** Decoded log bytes (cloud water, rate), so a gather never calls {@code pow}. */
    private static final float[] WATER_TABLE = new float[256], RATE_TABLE = new float[256];
    // Refreezing threshold by upper temperature, from just inside a warm nose
    // to the top of the frame's temperature range. Reuse the ledger's law.
    private static final double MIN_NOSE = -11.75;
    private static final double[] PELLET_C = new double[79];

    static {
        for (int i = 0; i < 256; i++) {
            WATER_TABLE[i] = FrameQuantizer.logValue(i, FrameQuantizer.WATER_X0);
            RATE_TABLE[i] = FrameQuantizer.logValue(i, FrameQuantizer.RATE_X0);
        }
        for (int i = 0; i < PELLET_C.length; i++) {
            double cold = -100, warm = 0;
            for (int j = 0; j < 16; j++) {
                double mid = (cold + warm) * .5;
                if (AtmosColumn.sleet(MIN_NOSE + i, mid)) cold = mid;
                else warm = mid;
            }
            PELLET_C[i] = cold;
        }
    }

    /**
     * What the sampler needs from the ground that the frame does not carry: terrain wind factors and the skin inputs of
     * {@code SurfaceMicroclimate}. Supplied by the server (from the {@link PlanetModel}, {@link #surfaceOf}); without one
     * the factors are 1 and the skin uses neutral ground (moisture 0.5, open sky, the sea-level water proxy).
     * Implementations must be deterministic; a value that is not finite, or an exception, counts and reads as neutral.
     */
    public interface Surface {
        /** Terrain times altitude multiplier of the wind at a block column (1 is neutral). */
        double windFactor(double x, double z, double headingRad, double groundY);

        /** Ground moisture 0..1 at a block column. */
        double groundMoisture(double x, double z);

        /** Distance-weighted open-water share 0..1 around a block column. */
        double nearbyWater(double x, double z);

        /** Hemispheric sky fraction 0..1 at a block column. */
        double skyView(double x, double z);
    }

    /** One immutable interpolation patch per surface. A stationary player reuses the 5x5 water
     * and horizon scans. Concurrent callers may replace the patch but always read a local snapshot. */
    private record SkinPatch(int face, int x, int z, double[] water, double[] sky) {
        static SkinPatch read(PlanetModel model, int face, int x, int z) {
            double[] water = new double[4], sky = new double[4];
            for (int i = 0; i < 4; i++) {
                int cell = model.grid.index(face, x + i % 2, z + i / 2);
                water[i] = AtmosphereInputs.nearbyWater(model, cell);
                sky[i] = AtmosphereInputs.skyView(model, cell);
            }
            return new SkinPatch(face, x, z, water, sky);
        }
    }

    /**
     * The surface of a planet model: {@code LocalWind.terrainMultiplierAt} and {@code altitudeMultiplier} (kept, 4.1) and
     * the {@code SurfaceMicroclimate} ground inputs, all through {@link AtmosphereInputs}. The altitude factor uses the
     * caller's ground height. Deterministic and thread-safe (reads the immutable model only).
     */
    public static Surface surfaceOf(PlanetModel model) {
        return new Surface() {
            private volatile SkinPatch last;

            private double interpolate(double x, double z, boolean water) {
                var p = model.grid.facePoint(x, z);
                double gx = (p.u() + 1) * .5 * model.grid.n - .5, gz = (p.v() + 1) * .5 * model.grid.n - .5;
                int ix = (int) Math.floor(gx), iz = (int) Math.floor(gz);
                // Keep the local fractions, but reuse the four corners across all
                // copies of a wrapped patch, including a patch straddling both seams.
                double tx = gx - ix, tz = gz - iz;
                if (model.config.topology() == PlanetConfig.Topology.WRAPPED) {
                    if (ix < 0 || ix >= model.grid.n) ix = Math.floorMod(ix, model.grid.n);
                    if (iz < 0 || iz >= model.grid.n) iz = Math.floorMod(iz, model.grid.n);
                }
                SkinPatch patch = last;
                if (patch == null || patch.face != p.face() || patch.x != ix || patch.z != iz) {
                    patch = SkinPatch.read(model, p.face(), ix, iz);
                    last = patch;
                }
                double[] a = water ? patch.water : patch.sky;
                return Noise.lerp(Noise.lerp(a[0], a[1], tx), Noise.lerp(a[2], a[3], tx), tz);
            }

            @Override
            public double windFactor(double x, double z, double headingRad, double groundY) {
                var p = model.grid.facePoint(x, z);
                double terrain = AtmosphereInputs.terrainMultiplierAt(model, p.face(), p.u(), p.v(), headingRad);
                return terrain * AtmosphereInputs.altitudeMultiplier(groundY, model.config.seaLevel(), terrain);
            }

            @Override
            public double groundMoisture(double x, double z) {
                var p = model.grid.facePoint(x, z);
                return model.grid.interpolate(model.moistureField(), p.face(), p.u(), p.v());
            }

            @Override
            public double nearbyWater(double x, double z) {
                return interpolate(x, z, true);
            }

            @Override
            public double skyView(double x, double z) {
                return interpolate(x, z, false);
            }
        };
    }

    // ===================================================================================================== the API

    /** {@link #sample(WeatherFrame, WeatherFrame, double, double, double, double, double, Surface, WeatherSample)} without a surface. */
    public static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY,
                                       double tick, WeatherSample out) {
        return sample(a, b, x, y, z, groundY, tick, null, out);
    }

    /**
     * Fills {@code out} (a new sample when null) with the weather at block {@code (x, y, z)} and {@code tick}.
     * {@code groundY} is the caller's ground height at {@code (x, z)}; NaN means "the frame's mean surface". It refines
     * precipitation phase at landing, valley fog, base clamping and {@code inCloud}. {@code y} may be any height.
     * {@code b} may be null (then {@code a} is used for both); with {@code a} null the sample is the neutral calm, clear
     * sea-level day. {@code surface} may be null.
     */
    public static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY,
                                       double tick, Surface surface, WeatherSample out) {
        return sample(a, b, x, y, z, groundY, tick, surface, out, null);
    }

    /**
     * The advecting grid wind at {@code (x, z)} and {@code tick} (P2-5: what the cloud cover itself moves with, so the
     * clouds' drift follows the cover under them): the pair's {@code F_WX}/{@code F_WZ} after the advective time
     * interpolation, before the terrain factor and the gust rings' outflow. {@code outXZ} gets (x, z) in m/s, 0 for no
     * frame. The same wind {@code sample} sums from, so cover and steering never disagree on hills or near a storm.
     */
    public static void gridWind(WeatherFrame a, WeatherFrame b, double x, double z, double tick, double extrapolateTicks,
                                double[] outXZ) {
        if (a == null && b == null) {
            outXZ[0] = outXZ[1] = 0;
            return;
        }
        Parts parts = new Parts();
        sample(a, b, x, 0, z, Double.NaN, tick, null, new WeatherSample(), parts, extrapolateTicks);
        // The clouds travel at the weather-motion scale (AtmosMotion) times the wind, like the cover under them.
        double motion = (b == null ? a : b).motionScale;
        outXZ[0] = parts.gridWx * motion;
        outXZ[1] = parts.gridWz * motion;
    }

    /**
     * {@link #sample(WeatherFrame, WeatherFrame, double, double, double, double, double, Surface, WeatherSample)} that also
     * fills {@code parts} (when not null) with the contributions the sample was summed from (T29s2: the attribution of
     * per-tick jumps, {@code SamplerJumpAttributionMain}). The sample itself is the same with or without {@code parts}.
     */
    static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY,
                                double tick, Surface surface, WeatherSample out, Parts parts) {
        return sample(a, b, x, y, z, groundY, tick, surface, out, parts, 0);
    }

    /**
     * {@link #sample(WeatherFrame, WeatherFrame, double, double, double, double, double, Surface, WeatherSample)} for a
     * {@code tick} past the newer frame (P2-3, the client's late-frame extrapolation, plan section 1 option B): the grid
     * gathers of the newer frame are shifted upwind by {@code extrapolateTicks / 20 s} of the pair's mean wind at the point
     * (semi-Lagrangian), so a front keeps moving past its last frame; cells already dead-reckon on their velocity up to
     * {@link #DEAD_RECKON_TICKS}. Only the grid gather moves; time, sun and texture follow {@code tick}. A value that is
     * not positive (or NaN) is exactly the plain sample, bit for bit.
     */
    public static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY,
                                       double tick, Surface surface, WeatherSample out, double extrapolateTicks) {
        return sample(a, b, x, y, z, groundY, tick, surface, out, null, extrapolateTicks);
    }

    static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY,
                                double tick, Surface surface, WeatherSample out, Parts parts, double extrapolateTicks) {
        return sample(a, b, x, y, z, groundY, tick, surface, out, parts, extrapolateTicks, Double.NaN);
    }

    // Only the two player probes supply an eased local loss during a change of surface.
    static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY,
                                double tick, Surface surface, WeatherSample out, Parts parts, double extrapolateTicks,
                                double localLoss) {
        WeatherSample s = out == null ? new WeatherSample() : out;
        s.clamped = 0;
        if (parts != null) parts.reset();
        if (a == null && b == null) {
            neutral(s);
            return s;
        }
        if (a == null) a = b;
        if (b == null) b = a;
        try (Ctx c = queryContext()) {
            c.pair(a, b);
            c.at(tick);
            new Point(c, a, b, x, y, z, groundY, tick, surface, s, parts, extrapolateTicks).run(localLoss);
            return s;
        }
    }

    /**
     * The parts one sample was summed from (T29s2, diagnostics only): the grid's own values after the advective time
     * interpolation, the terrain factor, the summed gust-ring wind and the strongest ring cooling, the cells' rain and
     * tower cover, fog, and per contributing cell its share. {@link #ringZone} is criterion 9's ring zone of the threshold
     * ruling: a record whose interpolated ring is stronger than {@link AtmosCells#RING_GONE} puts the point within
     * {@code [ro − 300, ro + 600]} of its ring centre, or within {@link #RING_CORE} of that centre.
     */
    static final class Parts {
        /** At most this many contributing cells are listed (the rest still count in the sums). */
        static final int MAX_CELLS = 24;
        double alpha, gridWx, gridWz, factor, ringWx, ringWz, ringCool, gridTs, lowRaw, texMul, gridRate, cellRate,
                rainFrac, gridLiquid, cellLiquid, convective, fog;
        boolean ringZone;
        /** The point lies within the reach of a vortex with a positive presence (SV-4); outside it the sample is exactly the vortex-free one. */
        boolean vortexZone;
        int count;
        final long[] id = new long[MAX_CELLS];
        final int[] index = new int[MAX_CELLS];
        final double[] rain = new double[MAX_CELLS], ringWind = new double[MAX_CELLS], cool = new double[MAX_CELLS],
                ringDist = new double[MAX_CELLS], ringR = new double[MAX_CELLS], ringG = new double[MAX_CELLS],
                tower = new double[MAX_CELLS];

        void reset() {
            alpha = gridWx = gridWz = ringWx = ringWz = ringCool = gridTs = lowRaw = gridRate = cellRate = rainFrac = 0;
            convective = fog = 0;
            gridLiquid = cellLiquid = 0;
            factor = texMul = 1;
            ringZone = false;
            vortexZone = false;
            count = 0;
        }

        /** The list slot of cell {@code i} (added on first use), or -1 when the list is full. */
        int slot(int i, long cellId) {
            for (int k = 0; k < count; k++) if (index[k] == i) return k;
            if (count == MAX_CELLS) return -1;
            int k = count++;
            index[k] = i;
            id[k] = cellId;
            rain[k] = ringWind[k] = cool[k] = tower[k] = 0;
            ringDist[k] = ringR[k] = ringG[k] = Double.NaN;
            return k;
        }
    }

    /**
     * The interpolated convective cells whose centre lies within {@code radius} blocks of {@code (x, z)} (minimum image on
     * a torus), sorted by id, into {@code out} (cleared first). A non-finite or negative radius selects none; an infinite
     * one selects all.
     */
    public static void cells(WeatherFrame a, WeatherFrame b, double x, double z, double radius, double tick,
                             List<CellView> out) {
        out.clear();
        if (a == null && b == null) return;
        if (a == null) a = b;
        if (b == null) b = a;
        if (!(radius >= 0)) return;
        try (Ctx c = queryContext()) {
            c.pair(a, b);
            c.at(tick);
            double px = fin(x), pz = fin(z);
            c.beginQuery();
            if (c.cull && Double.isFinite(radius)) c.collectBox(px - radius, px + radius, pz - radius, pz + radius);
            else c.collectAll();
            c.sortCandidates();
            for (int j = 0; j < c.candCount; j++) {
                Live l = c.liveAt(c.cand[j]);
                if (!(l.r > 0) && !l.hasRing()) continue;
                double d = c.distance(l.x, l.z, px, pz);
                if (d <= radius) {
                    c.finish(l);
                    out.add(l.view());
                }
            }
            if (c.vf.any()) c.vf.virtualCells(c, px, pz, radius, tick, out);
        }
    }

    /**
     * The interpolated severe vortices (tropical cyclones, tornadoes, waterspouts) whose centre lies within {@code radius}
     * blocks of {@code (x, z)} (minimum image on a torus), sorted by id and kind, into {@code out} (cleared first). A
     * newcomer or a record dropped by the packet's caps ramps its {@link VortexView#presence} over the pair; past the
     * newer frame a vortex dead-reckons for at most {@link #DEAD_RECKON_TICKS}.
     */
    public static void vortices(WeatherFrame a, WeatherFrame b, double x, double z, double radius, double tick,
                                List<VortexView> out) {
        out.clear();
        if (a == null && b == null) return;
        if (a == null) a = b;
        if (b == null) b = a;
        if (!(radius >= 0)) return;
        try (Ctx c = queryContext()) {
            c.pair(a, b);
            double px = fin(x), pz = fin(z);
            for (VortexView v : c.vf.at(c, tick)) {
                double cx = v.isCyclone() ? v.x : v.cx, cz = v.isCyclone() ? v.z : v.cz;
                if (c.distance(cx, cz, px, pz) <= radius) out.add(v);
            }
        }
    }

    /** The interpolated synoptic systems within {@code radius} blocks of {@code (x, z)}, sorted by id, into {@code out}. */
    public static void systems(WeatherFrame a, WeatherFrame b, double x, double z, double radius, double tick,
                               List<SystemView> out) {
        out.clear();
        if (a == null && b == null) return;
        if (a == null) a = b;
        if (b == null) b = a;
        if (!(radius >= 0)) return;
        try (Ctx c = queryContext()) {
            c.pair(a, b);
            double alpha = c.alpha(tick);
            double extra = c.extra(tick);
            double px = fin(x), pz = fin(z);
            for (int i = 0; i < c.sysA.length; i++) {
                SystemView v = c.systemAt(i, alpha, extra);
                if (v != null && c.distance(v.x, v.z, px, pz) <= radius) out.add(v);
            }
        }
    }

    /**
     * The lightning flashes of 4.6 with a tick in {@code [fromTick, toTick)} within {@code radius} blocks of
     * {@code (x, z)}, from the quantised records only ({@link FlashGenerator}). Appends to {@code out} after clearing it.
     */
    public static void flashes(WeatherFrame a, WeatherFrame b, double x, double z, double radius, long fromTick,
                               long toTick, List<FlashEvent> out) {
        CTX.get().flashes.generate(a, b, x, z, radius, fromTick, toTick, out);
    }

    /**
     * CL-9, client cloud source: the cover multiplier of a sub-grid texture that holds still in CLOUD space. It is the same
     * two-octave lattice as the renewing texture, keyed by the source id, evaluated at the cloud-space point
     * ({@code world - drift}) and never renewed, so a cover the wind carries keeps its pattern as it moves, where the renewing
     * texture cross-faded to a new one every 60 s (a 0.041 step at a cloud-fixed point). The wrap sides are the planet's, or 0
     * for a bounded map. Pure; the server never calls it (it reads the renewing texture through {@link #sample}).
     *
     * @return {@code 1 + TEXTURE_DEPTH * (2n - 1)} with {@code n} in [0, 1]
     */
    public static double staticTextureMultiplier(long sourceId, double cloudX, double cloudZ, double sideX, double sideZ) {
        long key = sourceId ^ TEXTURE;
        boolean wrapped = sideX > 0 && sideZ > 0;
        double n1 = Point.lattice(key, cloudX, cloudZ, TEXTURE_SCALE, wrapped, sideX, sideZ);
        double n2 = Point.lattice(key ^ 0x5DEECE66DL, cloudX, cloudZ, TEXTURE_SCALE_2, wrapped, sideX, sideZ);
        double n = AtmosMath.clamp(0.5 + 0.5 * (0.65 * n1 + 0.35 * n2), 0, 1);
        return 1 + TEXTURE_DEPTH * (2 * n - 1);
    }

    /** The planet's wrap period of the frame in blocks into {@code out[0..1]}; false (and {@code out} untouched) when it does not wrap. */
    public static boolean wrapSides(WeatherFrame f, double[] out) {
        if (f == null || f.topology != PlanetConfig.Topology.WRAPPED || f.globalCellsX <= 0 || f.globalCellsZ <= 0) return false;
        double cw = cellWidth(f);
        out[0] = f.globalCellsX * cw;
        out[1] = f.globalCellsZ * cw;
        return true;
    }

    // ====================================================================================== per-thread pair cache

    private static final ThreadLocal<Ctx> CTX = ThreadLocal.withInitial(Ctx::new);

    /** This thread's working state (tests switch its culling off to compare against the full loop). */
    static Ctx context() {
        return CTX.get();
    }

    private static Ctx queryContext() {
        Ctx c = CTX.get();
        // A surface callback or output list can itself query weather. Leave the outer pair intact.
        return c.a == null ? c : new Ctx();
    }

    /** The neutral sample: a calm, clear 15 °C day at sea level. */
    private static void neutral(WeatherSample s) {
        s.airC = 15;
        s.surfaceC = 15;
        s.rh = 0.5f;
        s.dewpointC = (float) CloudGeometry.dewPoint(15, 0.5);
        s.pressureHpa = (float) SEA_LEVEL_HPA;
        s.tendencyHpaPerMin = 0;
        s.windX = s.windZ = s.gust = 0;
        s.rainMmPerTick = s.snowMmPerTick = s.rainIntensity = s.snowIntensity = 0;
        s.sleet = s.freezingRain = s.hailMm = s.virga = s.drizzle = s.marineAir = 0;
        s.cloudLow = s.cloudMid = s.cloudHigh = s.cloudConvective = 0;
        float sea = (float) CloudGeometry.SEA_Y;
        s.cloudBaseY = s.cloudTopY = sea;
        s.skyDarkness = s.sunOcclusion = 0;
        s.lowType = 0;
        s.lclY = sea;
        s.elY = sea;
        s.tropY = (float) (CloudGeometry.SEA_Y + CloudGeometry.tropopause(15));
        s.lowBaseY = s.lowTopY = s.midBaseY = s.midTopY = s.highBaseY = s.highTopY = sea;
        s.fogDensity = 0;
        s.fogTopY = sea;
        s.inCloud = 0;
        s.visibilityBlocks = (float) CLEAR_VISIBILITY;
        s.lightningPotential = s.cape = s.buoyancy = s.coldPool = 0;
        s.nearestCellId = 0;
        s.nearestCoreBlocks = NO_CELL_BLOCKS;
        s.nearestCoreBearingDeg = 0;
        s.nearestCoreEtaTicks = NOT_APPROACHING;
    }

    /** One decoded cell record, or an interpolated cell (the derived fields are filled for the latter). */
    static final class Live {
        long id;
        int kind, stage, generation;
        double x, z, vx, vz, r, a, w, core, flash, hail, base, top, el, ro, ring, cool, lobe;
        // derived at a tick
        double ux, uz, shaftX, shaftZ, surfaceY, baseLow, anvilBase, anvilRadius, coreIntensity;
        /**
         * The gust-ring centre (T29s2): {@code 0.35 ro} ahead of the cell along its heading in each record (on the cell
         * when it is still), and between the records the straight chord from one record's centre to the other's, so a
         * turning heading moves it the shortest way. The view's ring, and the ring the wind or the cold pool is slid with.
         */
        double ringX, ringZ;
        /**
         * Whether the ring's wind ({@link #RING_FADE_WIND}) or its cold pool ({@link #RING_FADE_COOL}) is cross-faded in
         * this pair: part A, the a-record's whole ring weighted {@code 1 − fade}, stays where that record put it; part B,
         * the b-record's whole ring weighted {@code fade}, stays where that record puts it ({@code fade = α}). Both are
         * exact at the frames, and the blend is linear in the two records' winds and cold drops.
         */
        boolean windFade, coolFade;
        double aRingX, aRingZ, aRo, aRing, aCool, bRingX, bRingZ, bRo, bRing, bCool, fade;
        /** A decoded record's heading (radians from +x toward +z, 0 when still), its unit vector and 1 when it moves. */
        double head, headX = 1, headZ, moving;
        /** The tick stamp the grid-derived parts were filled at ({@link Ctx#finish}). */
        long finishedAt = -1;

        void copyRecord(Live o) {
            id = o.id;
            kind = o.kind;
            stage = o.stage;
            generation = o.generation;
            x = o.x;
            z = o.z;
            vx = o.vx;
            vz = o.vz;
            r = o.r;
            a = o.a;
            w = o.w;
            core = o.core;
            flash = o.flash;
            hail = o.hail;
            base = o.base;
            top = o.top;
            el = o.el;
            ro = o.ro;
            ring = o.ring;
            cool = o.cool;
            lobe = o.lobe;
        }

        CellView view() {
            CellView v = new CellView();
            v.id = id;
            v.kind = (byte) kind;
            v.stage = (byte) stage;
            v.generation = (byte) generation;
            v.x = (float) x;
            v.z = (float) z;
            v.vx = (float) vx;
            v.vz = (float) vz;
            v.r = (float) r;
            v.a = (float) a;
            v.w = (float) w;
            v.coreRate = (float) core;
            v.flashPerMin = (float) flash;
            v.hailMm = (float) hail;
            v.baseY = heightFloat(baseLow);
            v.topY = heightFloat(top);
            v.elY = heightFloat(el);
            v.anvilBaseY = heightFloat(anvilBase);
            v.anvilTopY = heightFloat(el);
            v.anvilRadius = (float) anvilRadius;
            v.anvilDirX = (float) ux;
            v.anvilDirZ = (float) uz;
            // GustRing.centre: 0.35 ro ahead along the heading in each record (a still cell's ring is centred on the
            // cell), the chord between the records' centres in between; while the ring is cross-faded the view keeps
            // that chord (T29s2).
            v.ringX = (float) ringX;
            v.ringZ = (float) ringZ;
            v.ringRadius = (float) ro;
            v.ringStrength = (float) ring;
            v.coolN = (float) cool;
            v.surfaceY = (float) surfaceY;
            return v;
        }

        /** The ring centre of a decoded record: {@code 0.35 ro} ahead along its heading, on the cell when it is still. */
        double recordRingX() {
            return x + GustRing.CENTRE_LEAD * ro * moving * headX;
        }

        double recordRingZ() {
            return z + GustRing.CENTRE_LEAD * ro * moving * headZ;
        }

        /** Whether the cell carries a gust ring (radius and strength both positive). */
        boolean hasRing() {
            return ro > 0 && ring > 0;
        }

    }

    /** Decodes a cell record into game units; false when its position is not finite (the record is skipped). */
    static boolean decode(CellRec r, Live out) {
        if (!Float.isFinite(r.x()) || !Float.isFinite(r.z())) return false;
        out.id = r.idLow() & 0xFFFF_FFFFL;
        out.kind = r.kindOrdinal();
        out.stage = r.stageOrdinal();
        out.generation = r.generation();
        out.x = r.x();
        out.z = r.z();
        out.vx = r.vx() * FrameQuantizer.CELL_VELOCITY_STEP;
        out.vz = r.vz() * FrameQuantizer.CELL_VELOCITY_STEP;
        out.r = r.r();
        out.a = r.ageQ() * FrameQuantizer.COVER_STEP;
        out.w = r.wQ() * FrameQuantizer.UPDRAFT_STEP;
        out.core = RATE_TABLE[r.coreQ()];
        out.flash = r.flashQ() * FrameQuantizer.FLASH_STEP;
        // Updrafts can outlive their water. Gate each source before interpolation so rain from
        // another frame, another cell or the background cannot deliver a dry cell's hail.
        out.hail = out.core > 0 ? r.hailQ() * FrameQuantizer.HAIL_STEP : 0;
        out.base = r.baseY();
        out.top = r.topY();
        out.el = r.elY();
        out.ro = r.ringR();
        out.ring = r.ringQ() * FrameQuantizer.RING_STEP;
        out.cool = r.coolQ() * FrameQuantizer.COVER_STEP;
        out.lobe = r.lobeQ() * (2 * StrictMath.PI / 256.0);
        // The record's own heading and its unit vector, once per pairing (a still record reads heading 0, +x).
        boolean moving = StrictMath.hypot(out.vx, out.vz) > Pairing.STILL;
        out.head = moving ? StrictMath.atan2(out.vz, out.vx) : 0;
        out.headX = StrictMath.cos(out.head);
        out.headZ = StrictMath.sin(out.head);
        out.moving = moving ? 1 : 0;
        return true;
    }

    /**
     * The pairing of one frame pair: cell and system records matched by their 32-bit id, plus the geometry of each frame.
     * Shared by the sampler and {@link FlashGenerator}; a pure function of the two frames.
     */
    static class Pairing implements AutoCloseable {
        // Keep the decoded index across samples, but never pin full grids on an idle worker.
        // Weak identity keys distinguish replacement snapshots at the same source and tick.
        private WeakReference<WeatherFrame> keyA, keyB;
        /** Strong only during the query, including any lazily sampled grid reads. */
        WeatherFrame a, b;
        boolean wrapped;
        double sideX, sideZ;
        double span;
        /** Matched cells sorted by id: {@code cellA[i]} or {@code cellB[i]} is null for a newborn or a removed cell. */
        Live[] cellA = new Live[0], cellB = new Live[0];
        SysRec[] sysA = new SysRec[0], sysB = new SysRec[0];

        final void pair(WeatherFrame fa, WeatherFrame fb) {
            a = fa;
            b = fb;
            if (keyA != null && keyA.refersTo(fa) && keyB.refersTo(fb)) return;
            keyA = keyB = null; // A failed rebuild must not leave a valid cache key.
            rebuild(fa, fb);
            keyA = new WeakReference<>(fa);
            keyB = fa == fb ? keyA : new WeakReference<>(fb);
        }

        @Override public final void close() {
            a = b = null;
        }

        void rebuild(WeatherFrame fa, WeatherFrame fb) {
            wrapped = fa.topology == PlanetConfig.Topology.WRAPPED;
            double cw = cellWidth(fa);
            sideX = fa.globalCellsX * cw;
            sideZ = fa.globalCellsZ * cw;
            long ticks = fb.tick - fa.tick;
            span = ticks > 0 ? ticks : AtmosState.STEP_TICKS;

            Map<Long, Live> inA = new HashMap<>();
            for (CellRec r : fa.cells) {
                Live l = new Live();
                if (decode(r, l)) inA.putIfAbsent(l.id, l);
            }
            Map<Long, Live> inB = new HashMap<>();
            for (CellRec r : fb.cells) {
                Live l = new Live();
                if (decode(r, l)) inB.putIfAbsent(l.id, l);
            }
            Long[] ids = idsOf(inA.keySet(), inB.keySet());
            cellA = new Live[ids.length];
            cellB = new Live[ids.length];
            for (int i = 0; i < ids.length; i++) {
                cellA[i] = inA.get(ids[i]);
                cellB[i] = inB.get(ids[i]);
            }

            Map<Long, SysRec> sa = new HashMap<>();
            for (SysRec r : fa.systems) if (Float.isFinite(r.x()) && Float.isFinite(r.z())) sa.putIfAbsent(r.idLow() & 0xFFFF_FFFFL, r);
            Map<Long, SysRec> sb = new HashMap<>();
            for (SysRec r : fb.systems) if (Float.isFinite(r.x()) && Float.isFinite(r.z())) sb.putIfAbsent(r.idLow() & 0xFFFF_FFFFL, r);
            Long[] sids = idsOf(sa.keySet(), sb.keySet());
            sysA = new SysRec[sids.length];
            sysB = new SysRec[sids.length];
            for (int i = 0; i < sids.length; i++) {
                sysA[i] = sa.get(sids[i]);
                sysB[i] = sb.get(sids[i]);
            }
        }

        private static Long[] idsOf(java.util.Set<Long> x, java.util.Set<Long> y) {
            java.util.TreeSet<Long> all = new java.util.TreeSet<>(x);
            all.addAll(y);
            return all.toArray(new Long[0]);
        }

        /** {@code α = clamp((tick − a.tick) / span, 0, 1)}; a NaN tick reads as {@code a.tick}. */
        double alpha(double tick) {
            double t = Double.isNaN(tick) ? a.tick : tick;
            if (a == b) return 0;
            return AtmosMath.clamp((t - a.tick) / span, 0, 1);
        }

        /** Ticks past {@code b} that cells dead-reckon, at most {@link #DEAD_RECKON_TICKS}. */
        double extra(double tick) {
            if (Double.isNaN(tick)) return 0;
            return AtmosMath.clamp(tick - b.tick, 0, DEAD_RECKON_TICKS);
        }

        /** Distance between two block positions, by the minimum image on a torus. */
        double distance(double ax, double az, double bx, double bz) {
            double dx = sepX(ax, bx), dz = sepZ(az, bz);
            return StrictMath.hypot(dx, dz);
        }

        double sepX(double from, double to) {
            return wrapped && sideX > 0 ? wrappedDelta(from, to, sideX) : to - from;
        }

        double sepZ(double from, double to) {
            return wrapped && sideZ > 0 ? wrappedDelta(from, to, sideZ) : to - from;
        }

        private static double wrappedDelta(double from, double to, double side) {
            double d = to - from;
            d -= side * Math.rint(d / side);
            // At half a world, ties-to-even reverses direction every other turn. Use the
            // canonical endpoints' order so aliases sample the same side of a rainband.
            if (Math.abs(d) == side * .5) return Math.copySign(d, fold(to, side) - fold(from, side));
            return d;
        }

        /**
         * The record-level state of matched cell {@code i} at {@code α} (plus {@code extra} dead-reckoned ticks) into
         * {@code out}: position, motion, radius, rates and heights from the quantised records alone.
         */
        void cellAt(int i, double alpha, double extra, Live out) {
            Live ra = cellA[i], rb = cellB[i];
            double spanS = span / TICKS_PER_SECOND;
            if (ra != null && rb != null) {
                out.copyRecord(alpha < 0.5 ? ra : rb);
                double dx = sepX(ra.x, rb.x), dz = sepZ(ra.z, rb.z);
                out.x = alpha >= 1 ? rb.x : ra.x + alpha * dx;
                out.z = alpha >= 1 ? rb.z : ra.z + alpha * dz;
                out.vx = lerp(ra.vx, rb.vx, alpha);
                out.vz = lerp(ra.vz, rb.vz, alpha);
                out.r = lerp(ra.r, rb.r, alpha);
                out.a = lerp(ra.a, rb.a, alpha);
                out.w = lerp(ra.w, rb.w, alpha);
                out.core = lerp(ra.core, rb.core, alpha);
                out.flash = lerp(ra.flash, rb.flash, alpha);
                out.hail = lerp(ra.hail, rb.hail, alpha);
                out.base = lerp(ra.base, rb.base, alpha);
                out.top = lerp(ra.top, rb.top, alpha);
                out.el = lerp(ra.el, rb.el, alpha);
                out.ro = lerp(ra.ro, rb.ro, alpha);
                out.ring = lerp(ra.ring, rb.ring, alpha);
                out.cool = lerp(ra.cool, rb.cool, alpha);
                double turn = 2 * StrictMath.PI;
                double dl = rb.lobe - ra.lobe;
                dl -= turn * Math.rint(dl / turn);
                out.lobe = alpha >= 1 ? rb.lobe : ra.lobe + alpha * dl;
                // The heading turns through the step by the shorter arc (T29s): a velocity that reverses through zero
                // between the frames no longer flips the shape, the rain shaft and the ring centre in one tick.
                double dh = rb.head - ra.head;
                dh -= turn * Math.rint(dh / turn);
                if (alpha >= 1) {
                    out.ux = rb.headX;
                    out.uz = rb.headZ;
                } else if (alpha <= 0 || dh == 0) {
                    out.ux = ra.headX;
                    out.uz = ra.headZ;
                } else {
                    double h = ra.head + alpha * dh;
                    out.ux = StrictMath.cos(h);
                    out.uz = StrictMath.sin(h);
                }

                double cax = ra.recordRingX(), caz = ra.recordRingZ(), cbx = rb.recordRingX(), cbz = rb.recordRingZ();
                double dcx = sepX(cax, cbx), dcz = sepZ(caz, cbz);
                out.ringX = alpha >= 1 ? cbx : cax + alpha * dcx;
                out.ringZ = alpha >= 1 ? cbz : caz + alpha * dcz;
                double chord = StrictMath.hypot(dcx, dcz);
                out.windFade = chord > RING_FADE_WIND;
                out.coolFade = chord > RING_FADE_COOL;
                if (out.windFade || out.coolFade) {
                    out.aRingX = cax;
                    out.aRingZ = caz;
                    out.aRo = ra.ro;
                    out.aRing = ra.ring;
                    out.aCool = ra.cool;
                    out.bRingX = cbx;
                    out.bRingZ = cbz;
                    out.bRo = rb.ro;
                    out.bRing = rb.ring;
                    out.bCool = rb.cool;
                    out.fade = alpha;
                }
            } else if (rb != null) {
                // Newborn: the b record grown from r = 0 one span upstream (4.1), with no rain or flashes yet. A ring it
                // is born with keeps its radius and fades in with its strength and cold pool (T29s).
                out.copyRecord(rb);
                double back = (1 - alpha) * spanS;
                out.x = rb.x - rb.vx * back;
                out.z = rb.z - rb.vz * back;
                out.r = alpha * rb.r;
                out.core = alpha * rb.core;
                out.flash = alpha * rb.flash;
                out.hail = alpha * rb.hail;
                out.ring = alpha * rb.ring;
                out.cool = alpha * rb.cool;
                out.ux = rb.headX;
                out.uz = rb.headZ;
                double lead = GustRing.CENTRE_LEAD * rb.ro * rb.moving;
                out.ringX = out.x + lead * rb.headX;
                out.ringZ = out.z + lead * rb.headZ;
                out.windFade = out.coolFade = false;
            } else {
                // Removed or merged (a merged record already sits on its survivor): shrinks to r = 0 while drifting. Its
                // ring keeps its radius and fades out with its strength and cold pool instead of collapsing onto the
                // cell, which swept the gust front inward hundreds of blocks per tick (T29s).
                out.copyRecord(ra);
                double ahead = alpha * spanS;
                double keep = 1 - alpha;
                out.x = ra.x + ra.vx * ahead;
                out.z = ra.z + ra.vz * ahead;
                out.r = keep * ra.r;
                out.core = keep * ra.core;
                out.flash = keep * ra.flash;
                out.hail = keep * ra.hail;
                out.ring = keep * ra.ring;
                out.cool = keep * ra.cool;
                out.ux = ra.headX;
                out.uz = ra.headZ;
                double lead = GustRing.CENTRE_LEAD * ra.ro * ra.moving;
                out.ringX = out.x + lead * ra.headX;
                out.ringZ = out.z + lead * ra.headZ;
                out.windFade = out.coolFade = false;
            }
            if (extra > 0) {
                double s = extra / TICKS_PER_SECOND;
                out.x += out.vx * s;
                out.z += out.vz * s;
                out.ringX += out.vx * s;
                out.ringZ += out.vz * s;
                out.bRingX += out.vx * s;
                out.bRingZ += out.vz * s;
            }
            if (wrapped) {
                out.x = fold(out.x, sideX);
                out.z = fold(out.z, sideZ);
                out.ringX = fold(out.ringX, sideX);
                out.ringZ = fold(out.ringZ, sideZ);
                out.aRingX = fold(out.aRingX, sideX);
                out.aRingZ = fold(out.aRingZ, sideZ);
                out.bRingX = fold(out.bRingX, sideX);
                out.bRingZ = fold(out.bRingZ, sideZ);
            }
            double back = CellShape.shaftOffset(out.r);
            out.shaftX = out.x + back * out.ux;
            out.shaftZ = out.z + back * out.uz;
        }

        /** Below this speed (m/s) a record has no heading: it reads as heading 0 (+x) with its ring on itself. */
        static final double STILL = 1e-9;

        /** The interpolated system {@code i}, or null when neither record is usable. */
        SystemView systemAt(int i, double alpha, double extra) {
            SysRec ra = sysA[i], rb = sysB[i];
            if (ra == null && rb == null) return null;
            double spanS = span / TICKS_PER_SECOND;
            SystemView v = new SystemView();
            SysRec n = alpha < 0.5 ? (ra != null ? ra : rb) : (rb != null ? rb : ra);
            v.id = n.idLow() & 0xFFFF_FFFFL;
            v.high = n.sign() == 1;
            double x, z, vx, vz, rm, dpPeak, dpLatent, age, life;
            if (ra != null && rb != null) {
                x = ra.x() + alpha * sepX(ra.x(), rb.x());
                z = ra.z() + alpha * sepZ(ra.z(), rb.z());
                vx = lerp(ra.vx(), rb.vx(), alpha) * FrameQuantizer.SYSTEM_VELOCITY_STEP;
                vz = lerp(ra.vz(), rb.vz(), alpha) * FrameQuantizer.SYSTEM_VELOCITY_STEP;
                rm = lerp(ra.coreR(), rb.coreR(), alpha);
                dpPeak = lerp(ra.dpPeakQ(), rb.dpPeakQ(), alpha) * FrameQuantizer.SYSTEM_DP_STEP;
                dpLatent = lerp(ra.dpLatentQ(), rb.dpLatentQ(), alpha) * FrameQuantizer.SYSTEM_DP_STEP;
                age = lerp(ra.ageQ(), rb.ageQ(), alpha) * FrameQuantizer.SYSTEM_TICK_STEP;
                life = lerp(ra.lifeQ(), rb.lifeQ(), alpha) * FrameQuantizer.SYSTEM_TICK_STEP;
            } else {
                SysRec r = ra != null ? ra : rb;
                vx = r.vx() * FrameQuantizer.SYSTEM_VELOCITY_STEP;
                vz = r.vz() * FrameQuantizer.SYSTEM_VELOCITY_STEP;
                double shift = ra != null ? alpha * spanS : -(1 - alpha) * spanS;
                x = r.x() + vx * shift;
                z = r.z() + vz * shift;
                rm = r.coreR();
                dpPeak = r.dpPeakQ() * FrameQuantizer.SYSTEM_DP_STEP;
                dpLatent = r.dpLatentQ() * FrameQuantizer.SYSTEM_DP_STEP;
                age = Math.max(0, r.ageQ() * FrameQuantizer.SYSTEM_TICK_STEP + shift * TICKS_PER_SECOND);
                life = r.lifeQ() * FrameQuantizer.SYSTEM_TICK_STEP;
                // A system seen in one frame only fades in or out with the step instead of popping.
                double fade = ra != null ? 1 - alpha : alpha;
                dpPeak *= fade;
                dpLatent *= fade;
            }
            if (extra > 0) {
                x += vx * extra / TICKS_PER_SECOND;
                z += vz * extra / TICKS_PER_SECOND;
            }
            if (wrapped) {
                x = fold(x, sideX);
                z = fold(z, sideZ);
            }
            double phase = life > 0 ? StrictMath.sin(StrictMath.PI * AtmosMath.clamp(age / life, 0, 1)) : 0;
            double dp = 20 * StrictMath.tanh((dpPeak * phase * phase + dpLatent) / 20);
            v.x = (float) x;
            v.z = (float) z;
            v.vx = (float) vx;
            v.vz = (float) vz;
            v.coreRadius = (float) rm;
            v.dpPeak = (float) dpPeak;
            v.dpLatent = (float) dpLatent;
            v.dp = (float) dp;
            v.age = (float) age;
            v.life = (float) life;
            return v;
        }
    }

    /**
     * Per-thread working state: the pairing, a spatial index of its cells, the cells interpolated lazily at the current
     * tick, and scratch for one point.
     *
     * <h3>Spatial culling</h3>
     * Once per pair every matched cell is registered in the buckets of a coarse block grid ({@link #BUCKET_BLOCKS}
     * wide, at most {@link #MAX_BUCKETS} per axis) that its centre can visit anywhere in the pair: the box of its
     * positions at {@code α = 0} and {@code 1} and after the longest dead reckoning. A query visits only the buckets
     * within the reach of an effect, so a sample costs the cells near it, not every cell on the planet. Cells are
     * interpolated (and their grid-derived parts computed) only when first visited at a tick; the results are the same
     * numbers the full loop computed, and candidates are visited in id order, so every sum is bit-identical.
     */
    static final class Ctx extends Pairing {
        // ---- per pair: the spatial index
        int nbx = 1, nbz = 1;
        double bucketX = Double.POSITIVE_INFINITY, bucketZ = Double.POSITIVE_INFINITY;
        int[] bucketStart = new int[2];
        int[] bucketItems = new int[0];
        /** Largest core radius any cell reaches in the pair, blocks. */
        double rMaxAll;
        /** Largest centre distance at which any cell's rain, tower or gust ring can reach a point, blocks. */
        double nearReach;
        /** How much closer than its centre a cell's rain-shaft edge can be: {@code r + |shaft offset| + 1}. */
        double coreSlack;
        // ---- per (pair, tick): cells interpolated on first use
        Live[] at = new Live[0];
        long[] atStamp = new long[0];
        long stamp;
        double curTick = Double.NaN, curAlpha, curExtra;
        boolean tickValid;
        /** Per cell: the centre, half-size of its registration box, and the reach of its rain, tower or ring. */
        double[] boxCx = new double[0], boxCz = new double[0], boxHx = new double[0], boxHz = new double[0];
        double[] cellNear = new double[0], cellSide = new double[0];
        // ---- per query: candidate cell indices, deduplicated
        long[] seen = new long[0];
        long seenStamp;
        // ---- the nearest-core search: its own visited set and its result
        long[] seenNear = new long[0];
        long nearStamp;
        /** Index of the nearest live cell (lowest id among equal edges), or -1 when none lies within reach. */
        int nearIdx = -1;
        double nearEdge;
        int[] cand = new int[64];
        int candCount;
        private final Live scratch = new Live();
        /** False makes every query visit every cell (the reference the culled queries are tested against). */
        boolean cull = true;

        final double[] ga = new double[NF], gb = new double[NF], pa = new double[NF], pb = new double[NF];
        final double[] bx = new double[4], bz = new double[4];
        final CloudGeometry.Layers layers = new CloudGeometry.Layers();
        final CloudGeometry.Fog fog = new CloudGeometry.Fog();
        final ConvectiveCell ringCell = new ConvectiveCell();
        final FlashGenerator flashes = new FlashGenerator();
        /** The severe vortices of the pair (SV-4); empty and free while neither frame holds one. */
        final VortexField vf = new VortexField();

        @Override
        void rebuild(WeatherFrame fa, WeatherFrame fb) {
            super.rebuild(fa, fb);
            tickValid = false;
            buildIndex();
            vf.pair(this);
        }

        /** Sets the tick the cells are read at (cached while the pair and the tick are unchanged). */
        void at(double tick) {
            if (tickValid && Double.compare(tick, curTick) == 0) return;
            curAlpha = alpha(tick);
            curExtra = extra(tick);
            curTick = tick;
            stamp++;
            tickValid = true;
        }

        /**
         * Matched cell {@code i} at the current tick, from its records alone; {@link #finish} adds the grid-derived parts
         * when an effect needs them.
         */
        Live liveAt(int i) {
            Live l = at[i];
            if (l == null) l = at[i] = new Live();
            if (atStamp[i] != stamp) {
                cellAt(i, curAlpha, curExtra, l);
                atStamp[i] = stamp;
            }
            return l;
        }

        /** Fills the grid-derived parts of a live cell once per tick (the heights guarded by the surface under it). */
        void finish(Live l) {
            if (l.finishedAt == stamp) return;
            finishCell(l, curAlpha);
            l.finishedAt = stamp;
        }

        /** The number of buckets along an axis of {@code side} blocks. */
        private static int axisBuckets(double side) {
            if (!(side > 0) || !Double.isFinite(side)) return 1;
            return (int) Math.max(1, Math.min(MAX_BUCKETS, Math.ceil(side / BUCKET_BLOCKS)));
        }

        /** Registers every matched cell in the buckets its centre can visit during the pair. */
        private void buildIndex() {
            int m = cellA.length;
            if (at.length < m) {
                at = Arrays.copyOf(at, m);
                atStamp = new long[m];
                seen = new long[m];
                seenNear = new long[m];
                boxCx = new double[m];
                boxCz = new double[m];
                boxHx = new double[m];
                boxHz = new double[m];
                cellNear = new double[m];
                cellSide = new double[m];
            }
            nbx = axisBuckets(sideX);
            nbz = axisBuckets(sideZ);
            bucketX = nbx > 1 ? sideX / nbx : Double.POSITIVE_INFINITY;
            bucketZ = nbz > 1 ? sideZ / nbz : Double.POSITIVE_INFINITY;
            int[] sx = new int[m], cx = new int[m], sz = new int[m], cz = new int[m];
            int[] counts = new int[nbx * nbz + 1];
            rMaxAll = 0;
            nearReach = 0;
            Live t = scratch;
            double[] alphas = {1, 0, 1};
            double[] extras = {0, DEAD_RECKON_TICKS, DEAD_RECKON_TICKS};
            for (int i = 0; i < m; i++) {
                cellAt(i, 0, 0, t);
                double x0 = t.x, z0 = t.z, lx = 0, hx = 0, lz = 0, hz = 0;
                for (int k = 0; k < 3; k++) {
                    cellAt(i, alphas[k], extras[k], t);
                    double dx = sepX(x0, t.x), dz = sepZ(z0, t.z);
                    lx = Math.min(lx, dx);
                    hx = Math.max(hx, dx);
                    lz = Math.min(lz, dz);
                    hz = Math.max(hz, dz);
                }
                long[] rx = range(col(x0 + lx), col(x0 + hx), nbx, wrapped);
                long[] rz = range(row(z0 + lz), row(z0 + hz), nbz, wrapped);
                sx[i] = (int) rx[0];
                cx[i] = (int) rx[1];
                sz[i] = (int) rz[0];
                cz[i] = (int) rz[1];
                for (int v = 0; v < cz[i]; v++) {
                    int bz = (sz[i] + v) % nbz;
                    for (int u = 0; u < cx[i]; u++) counts[bz * nbx + (sx[i] + u) % nbx]++;
                }
                double r = Math.max(positive(cellA[i] == null ? 0 : cellA[i].r), positive(cellB[i] == null ? 0 : cellB[i].r));
                double ro = Math.max(positive(cellA[i] == null ? 0 : cellA[i].ro), positive(cellB[i] == null ? 0 : cellB[i].ro));
                rMaxAll = Math.max(rMaxAll, r);
                double rain = 1.5 * r + Math.abs(CellShape.shaftOffset(r));
                double tower = 1.5 * r * TOWER_RADIUS;
                double ring = (1 + GustRing.CENTRE_LEAD) * ro + GustRing.REACH;
                cellNear[i] = Math.max(rain, Math.max(tower, ring)) + 1;
                cellSide[i] = Math.max(1, r * TOWER_RADIUS) + 1;
                nearReach = Math.max(nearReach, cellNear[i]);
                boxCx[i] = x0 + (lx + hx) / 2;
                boxCz[i] = z0 + (lz + hz) / 2;
                boxHx[i] = (hx - lx) / 2 + 1;
                boxHz[i] = (hz - lz) / 2 + 1;
            }
            coreSlack = rMaxAll + Math.abs(CellShape.shaftOffset(rMaxAll)) + 1;
            // Prefix sums, then fill each bucket in ascending cell index.
            int total = 0;
            for (int k = 0; k < counts.length; k++) {
                int n = counts[k];
                counts[k] = total;
                total += n;
            }
            bucketStart = counts.clone();
            bucketItems = new int[total];
            for (int i = 0; i < m; i++) {
                for (int v = 0; v < cz[i]; v++) {
                    int bz = (sz[i] + v) % nbz;
                    for (int u = 0; u < cx[i]; u++) bucketItems[counts[bz * nbx + (sx[i] + u) % nbx]++] = i;
                }
            }
        }

        private static double positive(double v) {
            return v > 0 ? v : 0;
        }

        /** Unwrapped bucket column of block x (0 when the axis has one bucket). */
        long col(double x) {
            return nbx == 1 ? 0 : cell(x, sideX, bucketX);
        }

        /** Unwrapped bucket row of block z. */
        long row(double z) {
            return nbz == 1 ? 0 : cell(z, sideZ, bucketZ);
        }

        private static long cell(double v, double side, double width) {
            double u = Math.floor((v + side / 2) / width);
            if (Double.isNaN(u)) return 0;
            return (long) Math.max(-1e12, Math.min(1e12, u));
        }

        /**
         * The buckets from unwrapped index {@code u0} to {@code u1} as {@code {start, count}}: on a torus wrapped (all of
         * them once the range spans the axis), on a bounded map clamped to the map (cells off the map sit in the edge
         * bucket, and so do queries off the map, so clamping keeps every query conservative).
         */
        static long[] range(long u0, long u1, int n, boolean wrap) {
            if (u1 < u0) u1 = u0;
            if (wrap) {
                if (u1 - u0 + 1 >= n) return new long[]{0, n};
                return new long[]{Math.floorMod(u0, n), u1 - u0 + 1};
            }
            long s = Math.clamp(u0, 0, n - 1), e = Math.clamp(u1, 0, n - 1);
            return new long[]{s, e - s + 1};
        }

        /** Starts a query: no cell is a candidate yet. */
        void beginQuery() {
            seenStamp++;
            candCount = 0;
        }

        /** Adds every cell registered in a bucket that meets the block box to the candidates. */
        void collectBox(double x0, double x1, double z0, double z1) {
            long[] rx = range(col(x0), col(x1), nbx, wrapped);
            long[] rz = range(row(z0), row(z1), nbz, wrapped);
            for (long v = 0; v < rz[1]; v++) {
                int bz = (int) ((rz[0] + v) % nbz);
                for (long u = 0; u < rx[1]; u++) collectBucket((int) ((rx[0] + u) % nbx), bz);
            }
        }

        /** Adds the cells of one bucket; returns the index in {@link #cand} the new ones start at. */
        int collectBucket(int bx, int bz) {
            int from = candCount;
            int k = bz * nbx + bx;
            for (int j = bucketStart[k], e = bucketStart[k + 1]; j < e; j++) {
                int i = bucketItems[j];
                if (seen[i] == seenStamp) continue;
                seen[i] = seenStamp;
                if (candCount == cand.length) cand = Arrays.copyOf(cand, cand.length * 2);
                cand[candCount++] = i;
            }
            return from;
        }

        /** Every matched cell is a candidate (an unbounded query). */
        void collectAll() {
            for (int i = 0; i < cellA.length; i++) {
                if (seen[i] == seenStamp) continue;
                seen[i] = seenStamp;
                if (candCount == cand.length) cand = Arrays.copyOf(cand, Math.max(cand.length * 2, cellA.length));
                cand[candCount++] = i;
            }
        }

        /** Sorts the candidates by index, which is id order (the order the sums were always taken in). */
        void sortCandidates() {
            Arrays.sort(cand, 0, candCount);
        }

        /** The rain-shaft edge distance of a live cell from {@code (px, pz)} (the nearest-core metric). */
        double edgeOf(Live l, double px, double pz) {
            double sx = sepX(px, l.shaftX), sz = sepZ(pz, l.shaftZ);
            return Math.max(0, StrictMath.hypot(sx, sz) - l.r);
        }

        /**
         * Whether cell {@code i} can reach {@code (px, pz)} with its rain, tower or ring, or (with the sun up) shade it,
         * judged from its registration box alone, so no interpolation is spent on a cell that cannot.
         */
        boolean mayReach(int i, double px, double pz, boolean sunUp) {
            double dx = Math.max(0, Math.abs(sepX(px, boxCx[i])) - boxHx[i]);
            double dz = Math.max(0, Math.abs(sepZ(pz, boxCz[i])) - boxHz[i]);
            if (dx <= cellNear[i] && dz <= cellNear[i]) return true;
            return sunUp && dz <= cellSide[i] && dx <= SUN_REACH + cellSide[i] + 51;
        }

        /**
         * The nearest core: the live cell with the smallest rain-shaft edge distance within {@link #NEAREST_REACH} (the
         * lowest id among equals, as the full loop chose), into {@link #nearIdx} and {@link #nearEdge}. Searches rings
         * of buckets in growing Chebyshev distance {@code k} and stops once a ring's lower bound
         * {@code (k - 1)·bucket - coreSlack} exceeds the best edge so far (ties are still visited) or the reach.
         */
        void nearestCore(double px, double pz) {
            nearStamp++;
            nearIdx = -1;
            nearEdge = Double.POSITIVE_INFINITY;
            double best = Double.POSITIVE_INFINITY;
            if (!cull) {
                for (int i = 0; i < cellA.length; i++) best = nearCandidate(i, px, pz, best);
                return;
            }
            long pu = col(px), pv = row(pz);
            if (!wrapped) {
                pu = Math.clamp(pu, 0, nbx - 1);
                pv = Math.clamp(pv, 0, nbz - 1);
            }
            double width = Math.min(bucketX, bucketZ);
            long last = wrapped ? Math.max(nbx, nbz) / 2 + 1
                    : Math.max(Math.max(pu, nbx - 1 - pu), Math.max(pv, nbz - 1 - pv));
            for (long k = 0; k <= last; k++) {
                if (k >= 2) {
                    double bound = (k - 1) * width - coreSlack;
                    if (bound > Math.min(best, NEAREST_REACH)) break;
                }
                for (long dv = -k; dv <= k; dv++) {
                    boolean edgeRow = dv == -k || dv == k;
                    for (long du = -k; du <= k; du += edgeRow ? 1 : Math.max(1, 2 * k)) {
                        long u = pu + du, v = pv + dv;
                        if (wrapped) {
                            u = Math.floorMod(u, nbx);
                            v = Math.floorMod(v, nbz);
                        } else if (u < 0 || u >= nbx || v < 0 || v >= nbz) {
                            continue;
                        }
                        int bk = (int) v * nbx + (int) u;
                        for (int j = bucketStart[bk], e = bucketStart[bk + 1]; j < e; j++) {
                            best = nearCandidate(bucketItems[j], px, pz, best);
                        }
                    }
                }
            }
        }

        /** Offers cell {@code i} to the nearest-core search; returns the smallest edge seen (any distance). */
        private double nearCandidate(int i, double px, double pz, double best) {
            if (seenNear[i] == nearStamp) return best;
            seenNear[i] = nearStamp;
            Live l = liveAt(i);
            if (!(l.r > 0)) return best;
            double e = edgeOf(l, px, pz);
            if (e <= NEAREST_REACH && (e < nearEdge || (e == nearEdge && i < nearIdx))) {
                nearEdge = e;
                nearIdx = i;
            }
            return e < best ? e : best;
        }

        /** Grid-derived parts of a cell: the surface under it, the guarded heights, the lowered base and the anvil. */
        private void finishCell(Live l, double alpha) {
            double ha = hMean(a, l.x, l.z), hb = hMean(b, l.x, l.z);
            double h = AtmosMath.clamp((1 - alpha) * ha + alpha * hb, CloudGeometry.MIN_Y, CloudGeometry.TOP_Y);
            l.surfaceY = h;
            double lid = Math.min(h + CloudGeometry.TROP_MAX + CloudGeometry.ABOVE_TROP, CloudGeometry.Y_MAX);
            l.base = AtmosMath.clamp(l.base, CloudGeometry.MIN_Y, lid);
            l.top = AtmosMath.clamp(l.top, l.base, lid);
            l.el = AtmosMath.clamp(l.el, l.base, lid);
            l.coreIntensity = 1 - StrictMath.exp(-Math.max(0, l.core) / P0);
            l.baseLow = l.base - 0.4 * Math.max(0, l.base - h) * l.coreIntensity;
            l.anvilBase = CloudGeometry.anvilBase(l.el, l.w, l.base);
            l.anvilRadius = l.r * CloudGeometry.anvilSpread(l.a);
        }

        /** Grid column and row of the last {@link #locate}, the first of the four B-spline taps less one. */
        private int gix, giz;
        private double fracX, fracZ;

        /**
         * Sets {@link #gix}, {@link #giz} and the basis weights {@link #bx}, {@link #bz} of block {@code (x, z)} in frame
         * {@code f}; false when the frame holds no usable grid.
         */
        private boolean locate(WeatherFrame f, double x, double z) {
            double cw = cellWidth(f);
            int nx = f.globalCellsX, nz = f.globalCellsZ;
            boolean wrap = f.topology == PlanetConfig.Topology.WRAPPED;
            double gx = (fin(x) + nx * cw / 2) / cw - 0.5;
            double gz = (fin(z) + nz * cw / 2) / cw - 0.5;
            if (wrap) {
                gx -= nx * Math.floor(gx / nx);
                gz -= nz * Math.floor(gz / nz);
            } else {
                gx = AtmosMath.clamp(gx, -3, nx + 2);
                gz = AtmosMath.clamp(gz, -3, nz + 2);
            }
            gix = (int) Math.floor(gx);
            giz = (int) Math.floor(gz);
            fracX = gx - gix;
            fracZ = gz - giz;
            basis(fracX, bx);
            basis(fracZ, bz);
            return !(f.cellsX <= 0 || f.cellsZ <= 0 || f.grid.length < f.cellsX * f.cellsZ * WeatherFrame.CELL_BYTES);
        }

        /**
         * The mean surface of a frame at a block position (B-spline, space only): the {@code hMeanY} part of
         * {@link #gather} alone, with the same taps in the same order, so the same bits.
         */
        double hMean(WeatherFrame f, double x, double z) {
            if (!locate(f, x, z)) return 0;
            int nx = f.globalCellsX, nz = f.globalCellsZ;
            boolean wrap = f.topology == PlanetConfig.Topology.WRAPPED;
            byte[] g = f.grid;
            double h = 0;
            for (int j = 0; j < 4; j++) {
                int lz = localAxis(giz - 1 + j, f.originZ, f.cellsZ, nz, wrap);
                for (int i = 0; i < 4; i++) {
                    int lx = localAxis(gix - 1 + i, f.originX, f.cellsX, nx, wrap);
                    double wgt = bx[i] * bz[j];
                    int o = (lz * f.cellsX + lx) * WeatherFrame.CELL_BYTES;
                    h += wgt * (short) (((g[o + 12] & 0xFF) << 8) | (g[o + 13] & 0xFF));
                }
            }
            return h;
        }

        /** B-spline of every grid field of frame {@code f} at block {@code (x, z)} into {@code acc}. */
        void gather(WeatherFrame f, double x, double z, double[] acc) {
            Arrays.fill(acc, 0);
            if (!locate(f, x, z)) return;
            int nx = f.globalCellsX, nz = f.globalCellsZ;
            boolean wrap = f.topology == PlanetConfig.Topology.WRAPPED;
            int ix = gix, iz = giz;
            byte[] g = f.grid;
            for (int j = 0; j < 4; j++) {
                int lz = localAxis(iz - 1 + j, f.originZ, f.cellsZ, nz, wrap);
                for (int i = 0; i < 4; i++) {
                    int lx = localAxis(ix - 1 + i, f.originX, f.cellsX, nx, wrap);
                    double wgt = bx[i] * bz[j];
                    int o = (lz * f.cellsX + lx) * WeatherFrame.CELL_BYTES;
                    int flags = g[o + 5];
                    int type = g[o + 17] & 0xFF;
                    acc[F_CL] += wgt * (g[o] & 0xFF) * FrameQuantizer.COVER_STEP;
                    acc[F_CH] += wgt * (g[o + 1] & 0xFF) * FrameQuantizer.COVER_STEP;
                    acc[F_CW] += wgt * WATER_TABLE[g[o + 2] & 0xFF];
                    // Interpolate delivered water by phase. A warm dry neighbour has a phase
                    // fraction but supplies no liquid to a snow shower, and vice versa.
                    double rate = wgt * RATE_TABLE[g[o + 3] & 0xFF];
                    acc[F_PR] += rate;
                    double liquid = rate * ((g[o + 4] & 0xFF) * FrameQuantizer.COVER_STEP);
                    acc[F_LIQUID] += liquid;
                    if ((flags & (1 << WeatherFrame.FLAG_SLEET)) != 0) {
                        acc[F_PELLETS] += rate - liquid;
                        acc[F_SLEET] += wgt * (1 - (g[o + 4] & 0xFF) * FrameQuantizer.COVER_STEP);
                    }
                    if ((flags & (1 << WeatherFrame.FLAG_FREEZING)) == 0) {
                        acc[F_WARM] += liquid;
                        acc[F_WARM_DZ] += liquid * ((flags >> WeatherFrame.FLAG_DRIZZLE) & 1);
                    }
                    acc[F_RF] += wgt * (g[o + 4] & 0xFF) * FrameQuantizer.COVER_STEP;
                    acc[F_FZ] += wgt * ((flags >> WeatherFrame.FLAG_FREEZING) & 1);
                    acc[F_FOG] += wgt * ((flags >> WeatherFrame.FLAG_FOG) & 1);
                    acc[F_RC] += wgt * ((flags >> WeatherFrame.FLAG_RING_COOLING) & 1);
                    // The flag describes the delivered rate. A dry neighbour (including
                    // a rate rounded to zero on the wire) cannot change the drop type.
                    acc[F_DZ] += rate * ((flags >> WeatherFrame.FLAG_DRIZZLE) & 1);
                    acc[F_WX] += wgt * g[o + 6] * FrameQuantizer.WIND_STEP;
                    acc[F_WZ] += wgt * g[o + 7] * FrameQuantizer.WIND_STEP;
                    acc[F_TS] += wgt * FrameQuantizer.tsValue(g[o + 8], g[o + 18]);
                    acc[F_RH] += wgt * (g[o + 9] & 0xFF) * FrameQuantizer.COVER_STEP;
                    acc[F_CAPE] += wgt * (g[o + 10] & 0xFF) * FrameQuantizer.CAPE_STEP;
                    acc[F_PP] += wgt * g[o + 11] * FrameQuantizer.PPRIME_STEP;
                    int height = (short) (((g[o + 12] & 0xFF) << 8) | (g[o + 13] & 0xFF));
                    acc[F_HM] += wgt * height;
                    // Clamp before interpolation: a deep seabed must not cancel an adjacent hillside.
                    acc[F_AIR_Y] += wgt * Math.max(CloudGeometry.SEA_Y, height);
                    acc[F_LCL] += wgt * (g[o + 14] & 0xFF) * FrameQuantizer.LCL_STEP;
                    acc[F_EL] += wgt * (g[o + 15] & 0xFF) * FrameQuantizer.EL_STEP;
                    acc[F_CM] += wgt * (g[o + 16] & 0xFF) * FrameQuantizer.COVER_STEP;
                    // Share of the low cloud drawn with cumulus geometry: CUMULUS and NONE (a trace of cumulus, 2.6).
                    boolean cu = type == AtmosMicrophysics.LowType.CUMULUS.ordinal()
                            || type == AtmosMicrophysics.LowType.NONE.ordinal();
                    acc[F_CU] += cu ? wgt : 0;
                    acc[F_TDAY] += wgt * g[o + 18] * FrameQuantizer.TDAY_STEP;
                }
            }
        }

        /** The low-cloud type byte of the cell nearest to block {@code (x, z)} in frame {@code f}. */
        int lowTypeAt(WeatherFrame f, double x, double z) {
            double cw = cellWidth(f);
            int nx = f.globalCellsX, nz = f.globalCellsZ;
            boolean wrap = f.topology == PlanetConfig.Topology.WRAPPED;
            double gx = (fin(x) + nx * cw / 2) / cw - 0.5;
            double gz = (fin(z) + nz * cw / 2) / cw - 0.5;
            if (wrap) {
                gx -= nx * Math.floor(gx / nx);
                gz -= nz * Math.floor(gz / nz);
            } else {
                gx = AtmosMath.clamp(gx, -3, nx + 2);
                gz = AtmosMath.clamp(gz, -3, nz + 2);
            }
            if (f.cellsX <= 0 || f.cellsZ <= 0 || f.grid.length < f.cellsX * f.cellsZ * WeatherFrame.CELL_BYTES) return 0;
            int lx = localAxis((int) Math.round(gx), f.originX, f.cellsX, nx, wrap);
            int lz = localAxis((int) Math.round(gz), f.originZ, f.cellsZ, nz, wrap);
            int t = f.grid[(lz * f.cellsX + lx) * WeatherFrame.CELL_BYTES + 17] & 0xFF;
            return Math.min(t, AtmosMicrophysics.LowType.values().length - 1);
        }
    }

    /** The four uniform cubic B-spline weights at {@code t} in [0, 1) (the basis of {@code PlanetGrid.bspline}). */
    static void basis(double t, double[] w) {
        double s = 1 - t;
        w[0] = s * s * s / 6;
        w[1] = (3 * t * t * t - 6 * t * t + 4) / 6;
        w[2] = (-3 * t * t * t + 3 * t * t + 3 * t + 1) / 6;
        w[3] = t * t * t / 6;
    }

    /**
     * The local index along one axis of global index {@code g} in a frame whose window starts at {@code origin} and is
     * {@code size} cells wide on a planet of {@code global} cells. Bounded: the global index is clamped to the map (the
     * ghost ring), then to the window. Wrapped: the index wraps; one outside the window reads its nearer window edge.
     */
    static int localAxis(int g, int origin, int size, int global, boolean wrapped) {
        if (!wrapped) {
            int gc = Math.clamp(g, 0, Math.max(0, global - 1));
            return Math.clamp((long) gc - origin, 0, size - 1);
        }
        int l = Math.floorMod(g - origin, Math.max(1, global));
        if (l < size) return l;
        int past = l - (size - 1);
        int before = global - l;
        return past <= before ? size - 1 : 0;
    }

    /** The frame's cell width, or {@link #DEFAULT_CELL_WIDTH} when it is not a positive finite number. */
    static double cellWidth(WeatherFrame f) {
        double cw = f.cellWidth;
        return cw > 0 && Double.isFinite(cw) ? cw : DEFAULT_CELL_WIDTH;
    }

    /** Folds a coordinate into {@code [−side/2, side/2)}. */
    static double fold(double v, double side) {
        if (!(side > 0)) return v;
        double h = side / 2;
        double y = v + h;
        double f = y - side * Math.floor(y / side);
        if (!(f >= 0) || f >= side) f = 0;
        return f - h;
    }

    static double lerp(double p, double q, double t) {
        return (1 - t) * p + t * q;
    }

    /** A non-finite value reads as 0 (the map centre). */
    static double fin(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }

    // ========================================================================================== one point's work

    /** The work of one {@link #sample} call; a short-lived object so the steps read as named parts. */
    private static final class Point {
        final Ctx c;
        final WeatherFrame a, b;
        final double x, z, tick;
        final double yIn, groundIn;
        final Surface surface;
        final WeatherSample s;
        /** The breakdown to fill, or null (the normal case). */
        final Parts parts;
        int clamped;
        /** The summed gust-ring wind and the strongest ring cooling at the point. */
        double ringWx, ringWz, ringCool;

        // Same four thermal donors as PrecipitationLedger. The spline spreads
        // neighbouring mountain and valley temperatures across the snowline.
        // Only read them for wet ground. Missing codes retain the old split.
        private double known, upperSum, groundSum;

        private void thermalColumn(WeatherFrame frame, double share, double ground, double fromX, double fromZ) {
            if (share <= 0 || !c.locate(frame, fromX, fromZ)) return;
            boolean wrap = frame.topology == PlanetConfig.Topology.WRAPPED;
            byte[] g = frame.grid;
            for (int j = 0; j < 2; j++) {
                int iz = localAxis(c.giz + j, frame.originZ, frame.cellsZ, frame.globalCellsZ, wrap);
                double row = share * (j == 0 ? 1 - c.fracZ : c.fracZ);
                for (int i = 0; i < 2; i++) {
                    int ix = localAxis(c.gix + i, frame.originX, frame.cellsX, frame.globalCellsX, wrap);
                    int o = (iz * frame.cellsX + ix) * WeatherFrame.CELL_BYTES;
                    double upper = FrameQuantizer.upperValue(g[o + 5], g[o + 18]);
                    if (Double.isNaN(upper)) continue;
                    double w = row * (i == 0 ? 1 - c.fracX : c.fracX);
                    int h = (short) (((g[o + 12] & 255) << 8) | (g[o + 13] & 255));
                    double temp = FrameQuantizer.tsValue(g[o + 8], g[o + 18]);
                    groundSum += w * AtmosColumn.columnTemperature(temp, Math.max(h, CloudGeometry.SEA_Y), ground);
                    upperSum += w * upper;
                    known += w;
                }
            }
        }

        /** Ticks the newer frame's grid gather is advected upwind (0 normally). */
        final double extrapolate;

        Point(Ctx c, WeatherFrame a, WeatherFrame b, double x, double y, double z, double groundY, double tick,
              Surface surface, WeatherSample s, Parts parts, double extrapolateTicks) {
            this.parts = parts;
            this.extrapolate = extrapolateTicks > 0 ? Math.min(extrapolateTicks, DEAD_RECKON_TICKS) : 0;
            this.c = c;
            this.a = a;
            this.b = b;
            this.x = fin(x);
            this.z = fin(z);
            this.yIn = y;
            this.groundIn = groundY;
            this.tick = Double.isNaN(tick) ? a.tick : tick;
            this.surface = surface;
            this.s = s;
            if (!Double.isFinite(x) || !Double.isFinite(z)) clamped++;
        }

        void run(double localLoss) {
            double alpha = c.alpha(tick);
            double spanS = c.span / TICKS_PER_SECOND;

            // The wind at p (mean of both frames) carries the departure points; hMeanY is static terrain (space only).
            c.gather(a, x, z, c.pa);
            c.gather(b, x, z, c.pb);
            // The cover and everything in the grid travel at the weather-motion scale (AtmosMotion) times the wind; the wind
            // itself (f[F_WX], below) stays real.
            double motion = b.motionScale;
            double vx = 0.5 * (c.pa[F_WX] + c.pb[F_WX]) * motion;
            double vz = 0.5 * (c.pa[F_WZ] + c.pb[F_WZ]) * motion;
            double hm = AtmosMath.clamp(lerp(c.pa[F_HM], c.pb[F_HM], alpha), CloudGeometry.MIN_Y, CloudGeometry.TOP_Y);
            // Keep the exact departure points for the four thermal taps too. With
            // only one window alpha is zero, so A carries the late grid by itself.
            double fromA = a == b ? extrapolate / TICKS_PER_SECOND : alpha * spanS;
            double ax = x - fromA * vx, az = z - fromA * vz;
            double bx = x + (1 - alpha) * spanS * vx, bz = z + (1 - alpha) * spanS * vz;
            if (extrapolate > 0) {
                double es = extrapolate / TICKS_PER_SECOND;
                bx -= es * vx;
                bz -= es * vz;
            }
            c.gather(a, ax, az, c.ga);
            c.gather(b, bx, bz, c.gb);
            double[] f = new double[NF];
            for (int i = 0; i < NF; i++) f[i] = (1 - alpha) * c.ga[i] + alpha * c.gb[i];

            double ground = Double.isFinite(groundIn)
                    ? AtmosMath.clamp(groundIn, CloudGeometry.MIN_Y, CloudGeometry.TOP_Y) : hm;
            if (Double.isInfinite(groundIn)) clamped++;
            double y = Double.isNaN(yIn) ? ground : AtmosMath.clamp(yIn, -1e7, 1e7);
            if (Double.isNaN(yIn)) clamped++;

            double sunFrac = sunFrac(alpha);
            double sunTick = sunFrac * 24_000.0;
            double sun = Math.max(0, StrictMath.sin(2 * StrictMath.PI * sunFrac));
            double water = AtmosMath.smooth((CloudGeometry.SEA_Y + 4 - hm) / 8);
            long seed = a.sourceId;

            // ---- grid values at the point
            double rh = AtmosMath.clamp(f[F_RH], 0, 1);
            double cape = Math.max(0, f[F_CAPE]);
            double bu = cape / 180.0;
            double tDay = f[F_TDAY];
            double lcl = AtmosMath.clamp(f[F_LCL], 0, CloudGeometry.LCL_MAX);
            double el = AtmosMath.clamp(f[F_EL], 0, CloudGeometry.TROP_MAX);
            double gridP = Math.max(0, f[F_PR]);
            double rainFrac = AtmosMath.clamp(f[F_RF], 0, 1);
            double drizzleRate = AtmosMath.clamp(f[F_DZ], 0, gridP);
            double stratRate = gridP - drizzleRate;
            double cuShare = AtmosMath.clamp(f[F_CU], 0, 1);
            double fogShare = AtmosMath.clamp(f[F_FOG], 0, 1);
            double cloudW = Math.max(0, f[F_CW]);
            double lowRaw = AtmosMath.clamp(f[F_CL], 0, 1);
            double midRaw = AtmosMath.clamp(f[F_CM], 0, 1);
            double highRaw = AtmosMath.clamp(f[F_CH], 0, 1);
            // Severe vortices (SV-4): the full analytic fields on top of the quantised base. Nothing here runs, and no
            // value below changes, while neither frame holds a vortex.
            VortexField.Acc va = null;
            if (c.vf.any()) {
                VortexView[] vs = c.vf.at(c, tick);
                if (vs.length > 0) {
                    va = c.vf.accumulate(c, vs, x, z);
                    if (va.zone) {
                        lowRaw = Math.max(lowRaw, va.low);
                        midRaw = Math.max(midRaw, va.mid);
                        highRaw = Math.max(highRaw, va.high);
                        cloudW = Math.max(cloudW, 0.4 * va.cover);
                        lowRaw *= 1 - 0.95 * va.eye;
                        midRaw *= 1 - 0.7 * va.eye;
                        highRaw *= 1 - 0.92 * va.eye;
                    } else {
                        va = null;
                    }
                }
            }
            if (parts != null) parts.vortexZone = va != null;
            double highWater = -0.2 * StrictMath.log(Math.max(1e-6, 1 - Math.min(highRaw, 0.999)));

            // ---- texture (never creates cloud, never changes a rate). It is carried by the wind at p interpolated in
            // time, which is continuous across frame boundaries (the departure points use the pair's mean instead).
            double tvx = lerp(c.pa[F_WX], c.pb[F_WX], alpha) * motion, tvz = lerp(c.pa[F_WZ], c.pb[F_WZ], alpha) * motion;
            // CL-9: the client cloud source asks for the covers without it and applies a static cloud-space texture itself.
            double tex = texture(seed, x, z, tvx, tvz); // the gust texture below still reads it
            double texMul = s.textureless ? 1 : 1 + TEXTURE_DEPTH * (2 * tex - 1);
            double windGrid = StrictMath.hypot(f[F_WX], f[F_WZ]);

            // ---- wind: grid wind at the departure points, terrain factors, gust rings
            double wx = f[F_WX], wz = f[F_WZ];
            double factor = 1;
            double moisture = 0.5, nearWater = water, sky = 1;
            if (surface != null) {
                double heading = StrictMath.atan2(wz, wx);
                factor = callSurface(() -> surface.windFactor(x, z, heading, ground), 1, 0, 3);
                moisture = callSurface(() -> surface.groundMoisture(x, z), 0.5, 0, 1);
                nearWater = callSurface(() -> surface.nearbyWater(x, z), water, 0, 1);
                sky = callSurface(() -> surface.skyView(x, z), 1, 0, 1);
            }
            wx *= factor;
            wz *= factor;
            double vWx = 0, vWz = 0;
            if (va != null) {
                // the vortex part: terrain factor, then the 95 m/s cap of the profiles
                vWx = va.wx * factor;
                vWz = va.wz * factor;
                double vm = StrictMath.hypot(vWx, vWz);
                if (vm > VortexParams.WIND_CAP) {
                    double k = VortexParams.WIND_CAP / vm;
                    vWx *= k;
                    vWz *= k;
                }
            }

            // ---- cells: rain, towers, rings, sun, nearest core
            double sunCos = StrictMath.cos(2 * StrictMath.PI * sunFrac);
            double sunSin = StrictMath.sin(2 * StrictMath.PI * sunFrac);
            double cellRain = 0, virgaRate = 0, hail = 0, convective = 0, cellOptical = 0, lightningSum = 0;
            double towerOcc = 0;
            ringCool = ringWx = ringWz = 0;
            double cellBase = Double.POSITIVE_INFINITY, cellTop = Double.NEGATIVE_INFINITY, cellIn = 0;
            double nearest = Double.POSITIVE_INFINITY, nearBearing = 0, nearEta = NOT_APPROACHING;
            long nearId = 0;
            double virgaShare = 0.3 * (1 - rh) * (1 - rh);
            // Candidates (4.2 budget): cells whose rain, tower or ring can reach the point, and towers in the strip toward
            // the sun. Every other cell's contribution to every sum below is exactly zero, and the candidates are
            // visited in id order, so the sums are bit-identical to a loop over every cell.
            c.beginQuery();
            double near = c.nearReach;
            if (!c.cull) c.collectAll();
            else if (Double.isFinite(near)) c.collectBox(x - near, x + near, z - near, z + near);
            else c.collectAll();
            if (sunSin > 0) {
                double side = Math.max(1, c.rMaxAll * TOWER_RADIUS) + 1;
                double ahead = SUN_REACH + side, behind = side + 51;
                if (sunCos >= 0) c.collectBox(x - behind, x + ahead, z - side, z + side);
                else c.collectBox(x - ahead, x + behind, z - side, z + side);
            }
            c.sortCandidates();
            for (int j = 0; j < c.candCount; j++) {
                int ci = c.cand[j];
                if (c.cull && !c.mayReach(ci, x, z, sunSin > 0)) continue;
                Live l = c.liveAt(ci);
                boolean body = l.r > 0;
                // A record with a ring and no core radius (a ring outliving its cell) still blows and cools.
                if (!body && !l.hasRing()) continue;
                double cx = c.sepX(x, l.x), cz = c.sepZ(z, l.z); // cell centre relative to the point
                double d = StrictMath.hypot(cx, cz);
                double reach = body ? 1.5 * l.r : 0;

                // Rain shaft, centred 0.2 r behind the updraft.
                double sx = c.sepX(x, l.shaftX), sz = c.sepZ(z, l.shaftZ);
                double ds = StrictMath.hypot(sx, sz);
                if (body && ds < reach) {
                    AtmosMath.Vec2 aa = CellShape.alongAcross(-sx, -sz, l.ux, l.uz);
                    double sh = CellShape.weight(aa.x(), aa.z(), l.r, l.lobe);
                    cellRain += l.core * sh;
                    virgaRate += l.core * sh * virgaShare / Math.max(1e-6, 1 - virgaShare);
                    hail = Math.max(hail, l.hail * sh * (va == null ? 1 : 1 - va.eye));
                    if (parts != null && sh > 0) {
                        int k = parts.slot(ci, l.id);
                        if (k >= 0) parts.rain[k] = l.core * sh;
                    }
                }
                // Tower footprint around the updraft.
                double st = 0;
                if (body && d < reach * TOWER_RADIUS) {
                    AtmosMath.Vec2 aa = CellShape.alongAcross(-cx, -cz, l.ux, l.uz);
                    st = CellShape.weight(aa.x(), aa.z(), l.r * TOWER_RADIUS, l.lobe);
                }
                if (st > 0) {
                    c.finish(l);
                    if (parts != null) {
                        int k = parts.slot(ci, l.id);
                        if (k >= 0) parts.tower[k] = st;
                    }
                    convective = Math.max(convective, st);
                    cellOptical += 12 * st * l.w / 15;
                    lightningSum += l.flash * st;
                    double rainHere = 1 - StrictMath.exp(-l.core * st / P0);
                    double baseHere = l.base - 0.4 * Math.max(0, l.base - ground) * rainHere;
                    cellBase = Math.min(cellBase, baseHere);
                    cellTop = Math.max(cellTop, l.top);
                    cellIn = Math.max(cellIn, inside(y, baseHere, l.top) * coverIn(st));
                }
                // Gust ring: measured in the frame of the point (the ring centre placed by the minimum image), so wrapping
                // is exact. The ring slides along the chord between its records' centres, or, where that is too fast for
                // the front, the a-record's ring fades out where it was while the b-record's fades in where it is, the
                // wind and the cold pool each by its own threshold (T29s2, RING_FADE_WIND and RING_FADE_COOL).
                if (l.hasRing()) {
                    boolean slideWind = !l.windFade, slideCool = !l.coolFade;
                    // The cold drop of one cell: its slid ring's, or the sum of its two fading parts (each carries its
                    // share of the strength, so the sum blends the two records' drops; their maximum would dip to half).
                    double cellCool = 0;
                    if (slideWind || slideCool) {
                        cellCool += ring(ci, l, c.sepX(x, l.ringX), c.sepZ(z, l.ringZ), l.ro, l.ring, l.cool, 1,
                                slideWind, slideCool);
                    }
                    if (l.windFade || l.coolFade) {
                        cellCool += ring(ci, l, c.sepX(x, l.aRingX), c.sepZ(z, l.aRingZ), l.aRo, l.aRing, l.aCool,
                                1 - l.fade, l.windFade, l.coolFade);
                        cellCool += ring(ci, l, c.sepX(x, l.bRingX), c.sepZ(z, l.bRingZ), l.bRo, l.bRing, l.bCool,
                                l.fade, l.windFade, l.coolFade);
                    }
                    ringCool = Math.max(ringCool, cellCool);
                    if (parts != null && cellCool > 0) {
                        int k = parts.slot(ci, l.id);
                        if (k >= 0) parts.cool[k] = cellCool;
                    }
                }
                // Towers between the point and the sun (4.1: within 10 km).
                if (body && sunSin > 0 && d < SUN_REACH + reach) {
                    towerOcc = Math.max(towerOcc, towerShade(l, cx, cz, y, sunCos, sunSin));
                }
            }
            // Nearest rain-shaft edge, by its own bounded search.
            c.nearestCore(x, z);
            if (c.nearIdx >= 0) {
                Live l = c.liveAt(c.nearIdx);
                double sx = c.sepX(x, l.shaftX), sz = c.sepZ(z, l.shaftZ);
                double ds = StrictMath.hypot(sx, sz);
                double edge = Math.max(0, ds - l.r);
                nearest = edge;
                nearId = l.id;
                nearBearing = bearing(sx, sz);
                double closing = ds > 1e-9 ? -(l.vx * sx + l.vz * sz) / ds : 0;
                nearEta = closing > 0.1 ? edge / closing * TICKS_PER_SECOND : NOT_APPROACHING;
            }

            // ---- temperatures
            double ts = f[F_TS] - ringCool;
            double zTrop = CloudGeometry.tropopause(tDay);
            // Ts is measured at the donor's elevation. Transport that reference with
            // Ts before lapsing to the stationary receiver's y and ground height.
            double boundary = AtmosMath.clamp(f[F_AIR_Y], CloudGeometry.SEA_Y, CloudGeometry.TOP_Y);
            double airC = ts - GAMMA * Math.min(y - boundary, zTrop);
            double lapse = Double.isFinite(groundIn) ? GAMMA * (boundary - Math.max(CloudGeometry.SEA_Y, ground)) : 0;
            double groundAir = ts + lapse;

            // ---- precipitation
            // The moving cores and vortex rates are evaluated here, so they still use the
            // local phase even over a completely dry grid. The grid already carries its split.
            double total = gridP + cellRain;
            double rain = f[F_LIQUID] + cellRain * rainFrac;
            if (va != null) {
                total = total * (1 - va.eye) + va.rain;
                rain = rain * (1 - va.eye) + va.rain * rainFrac;
                drizzleRate *= 1 - va.eye;
            }
            rain = AtmosMath.clamp(rain, 0, total);
            double snow = total - rain;
            // Remove only the warm grid contribution that survived the eye. Leave snow,
            // freezing sources, moving cores, vortex rain and the cloud geometry intact.
            double loss = Double.isNaN(localLoss) ? dryLandLoss(moisture, nearWater) : localLoss;
            double gridLoss = f[F_WARM] * loss;
            if (gridLoss > 0) {
                double outsideEye = va == null ? 1 : 1 - va.eye;
                rain = Math.max(0, rain - gridLoss * outsideEye);
                total = rain + snow;
                drizzleRate = AtmosMath.clamp(drizzleRate - f[F_WARM_DZ] * loss * outsideEye, 0, total);
            }
            double stratVirga = 0.25 * (1 - rh) * (1 - rh);
            virgaRate += stratRate * stratVirga / Math.max(1e-6, 1 - stratVirga);
            double drizzle = total > 0 ? drizzleRate / total : 0;
            // A dry column can carry the warm-nose flag. It must not turn a neighbour's
            // warm drizzle into freezing rain. Cap the flag by the eligible liquid left
            // after the eye and dry-land loss. Locally evaluated storms keep their phase.
            double freezing = f[F_FZ];
            if (freezing > 0 && rain > 0 && f[F_WARM] > 0) {
                double outsideEye = va == null ? 1 : 1 - va.eye;
                double coldGrid = (f[F_LIQUID] - f[F_WARM]) * outsideEye;
                double localRain = (cellRain * outsideEye + (va == null ? 0 : va.rain)) * rainFrac;
                freezing = Math.min(freezing, (coldGrid + localRain * freezing) / rain);
            }

            double outside = va == null ? 1 : 1 - va.eye;
            double local = cellRain * outside + (va == null ? 0 : va.rain);
            double pellets = outside * f[F_PELLETS] + local * f[F_SLEET];
            double gridLiquid = f[F_LIQUID] - gridLoss;
            double weight = 0;
            if (total > 0 && Math.abs(lapse) > 1e-6) {
                weight = AtmosMath.smooth(Math.abs(lapse) / 2);
                // Ease into the ledger's +/-2 C transition after the eye and dry-land losses
                // so changing altitude cannot change delivered water.
                double liquid = AtmosColumn.rainFraction(groundAir);
                // A warm regional surface has neither ice flag, even when a higher
                // slope is in a shallow cold layer. RegionalAir relaxes Ta toward
                // day - 16. Where that profile still supports melted drops, keep
                // incoming liquid without inventing a freezing-rain hazard.
                if (lapse < 0 && groundAir < 2 && tDay > 2) {
                    double warm = AtmosMath.smooth((tDay - 2) / 4);
                    liquid = lerp(liquid, 1, warm * (1 - refrozenShare(tDay - 16, groundAir)));
                }
                // Older packets identify inversions but omit upper-air temperature. Preserve
                // their liquid on a cold slope unless even RegionalAir's warmest upper layer
                // refreezes it. Existing pellets melt only on the warm side of the snowline.
                double refreeze = freezing > 0 && lapse < 0 ? refrozenShare(tDay + 2, groundAir) : 0;
                double melt = lapse > 0 ? AtmosMath.smooth(groundAir / 2) : 0;
                double gridIce = Math.max(0, f[F_LIQUID] - f[F_WARM]);
                double localIce = rainFrac * f[F_FZ];
                gridLiquid = terrainLiquid(gridP - gridLoss, gridLiquid, gridIce, f[F_PELLETS],
                        weight, liquid, refreeze, melt, lapse);
                rainFrac = terrainLiquid(1, rainFrac, localIce, f[F_SLEET], weight, liquid, refreeze, melt, lapse);
                rain = AtmosMath.clamp(outside * gridLiquid + local * rainFrac, 0, total);
                snow = total - rain;
                double frozen = outside * gridIce + local * localIce;
                double converted = refreeze * weight * frozen;
                pellets = pellets * (1 - weight * melt) + converted;
                freezing = rain > 0 ? Math.min(freezing, (frozen - converted) / rain) * (1 - weight * melt) : 0;
            }
            if (weight > 0 || (Double.isFinite(groundIn)
                    && ((groundAir > 2 && snow > 0) || (groundAir < -2 && rain > 0)))) {
                double surfaceY = Math.max(ground, CloudGeometry.SEA_Y);
                thermalColumn(a, 1 - alpha, surfaceY, ax, az);
                thermalColumn(b, alpha, surfaceY, bx, bz);
                if (known > 0) {
                    // Smooth the ledger's -12 C melt threshold across a quantization
                    // step. Ice pellets belong to the solid budget exactly once.
                    double ta = upperSum / known, column = groundSum / known;
                    double nose = AtmosMath.smooth((ta + 12) / 2.5 + .5) * AtmosMath.smooth(1 - column);
                    double solidIce = nose * refrozenShare(ta, column);
                    double liquidIce = nose - solidIce;
                    double share = (1 - nose) * AtmosColumn.rainFraction(column) + liquidIce;
                    // A wet neighbour's phase can dominate even at mean height. When both
                    // local temperatures are beyond the same edge of the mixed band, use
                    // the same 2 C easing there too. Keep warm-nose inversions separate.
                    if (weight < 1) {
                        double beyond = groundAir > 0 ? Math.min(groundAir, column) : -Math.max(groundAir, column);
                        weight = Math.max(weight, AtmosMath.smooth((beyond - 2) / 2) * (1 - nose));
                    }
                    double blend = Math.min(1, known) * weight;
                    double glaze = lerp(freezing * rain, total * liquidIce * AtmosMath.smooth(-column), blend);
                    gridLiquid = lerp(gridLiquid, (gridP - gridLoss) * share, blend);
                    rainFrac = lerp(rainFrac, share, blend);
                    rain = lerp(rain, total * share, blend);
                    snow = total - rain;
                    pellets = lerp(pellets, total * solidIce, blend);
                    freezing = rain > 0 ? glaze / rain : 0;
                }
            }
            double rainI = 1 - StrictMath.exp(-rain / P0);
            double snowI = 1 - StrictMath.exp(-snow / P0);

            // ---- covers with texture
            double cloudLow = AtmosMath.clamp(lowRaw * texMul, 0, 1);
            double cloudMid = AtmosMath.clamp(midRaw * texMul, 0, 1);
            double cloudHigh = AtmosMath.clamp(highRaw * texMul, 0, 1);

            // ---- the 2.6.1 stack: nominal heights for every deck at once (covers only switch decks on and off)
            double lclEff = CloudGeometry.lclEffective(lcl, gridP);
            CloudGeometry.Layers L = c.layers;
            // A flat sea surface is still at sea level after the 16-tap gather
            // and frame interpolation. Roundoff here otherwise switches the
            // entire 30-block advection fog layer on and off at a fixed point.
            boolean overWater = hm <= CloudGeometry.SEA_Y + 32 * Math.ulp(CloudGeometry.SEA_Y);
            CloudGeometry.layers(hm, lcl, lclEff, cloudW, highWater, bu, 1, 1, 1, 1, stratRate, tDay, fogShare, rh,
                    ground, overWater, L);
            clamped += L.clamped;
            double lowB = lerp(L.stratusBaseY, L.cumulusBaseY, cuShare);
            double lowT = lerp(L.stratusTopY, L.cumulusTopY, cuShare);
            boolean lowOn = lowRaw > 0, midOn = midRaw > 0, highOn = highRaw > 0;
            double lowBase = lowOn ? lowB : ground, lowTop = lowOn ? lowT : ground;
            double midBase = midOn ? L.midBaseY : ground, midTop = midOn ? L.midTopY : ground;
            double highBase = highOn ? L.highBaseY : ground, highTop = highOn ? L.highTopY : ground;

            // ---- fog: frame fog and the valley refinement with the caller's ground
            CloudGeometry.valleyFog(rh, hm, ground, windGrid, lowRaw + midRaw, sunTick, c.fog);
            clamped += c.fog.clamped;
            // Evaluate each bank at its own top. Combining maximum density and
            // maximum height first would extend a dense ground fog to the top
            // of even the faintest regional bank as soon as it arrives.
            double fogTop = Math.max(L.fogTopY, c.fog.topY);
            double bankHere = L.fogTopY > ground ? inside(y, ground - 64, L.fogTopY) : 0;
            double valleyHere = c.fog.active ? inside(y, ground - 64, c.fog.topY) : 0;
            double fogExtinction = Math.max(bankHere * fogShare, valleyHere * c.fog.density);
            double fogDensity = Math.max(fogShare, c.fog.density);
            if (fogShare > 0 && c.fog.active && bankHere != valleyHere) {
                // The sky's layer rule needs the density at this height before
                // the outer two-block edge fade, already in fogExtinction.
                fogDensity = fogExtinction / Math.max(bankHere, valleyHere);
            }

            // ---- overhead base and top, inCloud
            double base = Double.POSITIVE_INFINITY, top = Double.NEGATIVE_INFINITY;
            if (lowOn) {
                base = Math.min(base, lowBase);
                top = Math.max(top, lowTop);
            }
            if (midOn) {
                base = Math.min(base, midBase);
                top = Math.max(top, midTop);
            }
            if (highOn) {
                base = Math.min(base, highBase);
                top = Math.max(top, highTop);
            }
            if (cellTop > Double.NEGATIVE_INFINITY) {
                base = Math.min(base, cellBase);
                top = Math.max(top, cellTop);
            }
            if (base == Double.POSITIVE_INFINITY) {
                base = ground;
                top = ground;
            }
            double inCloud = cellIn;
            inCloud = Math.max(inCloud, inside(y, lowBase, lowTop) * coverIn(lowRaw));
            inCloud = Math.max(inCloud, inside(y, midBase, midTop) * coverIn(midRaw));
            inCloud = Math.max(inCloud, inside(y, highBase, highTop) * coverIn(highRaw));
            // Keep the column fog for the renderer below the observer. Its contribution
            // to local visibility must end at the same soft edge as immersion in it.
            inCloud = Math.max(inCloud, bankHere * coverIn(fogShare));
            inCloud = Math.max(inCloud, valleyHere * coverIn(c.fog.density));

            // ---- light
            double gridOptical = 4 * cloudW + 1.5 * highWater;
            if (va != null) gridOptical += va.optical;
            double optical = gridOptical + cellOptical;
            double skyDarkness = 1 - StrictMath.exp(-optical / 3);
            double deckOcc = 1 - StrictMath.exp(-gridOptical / 3);
            double sunOcc = 1 - (1 - deckOcc) * (1 - towerOcc);
            double shortwave = 850 * sun * sky * (1 - 0.8 * skyDarkness);

            // ---- wind and gust totals
            double outWx = wx + ringWx, outWz = wz + ringWz;
            if (va != null) {
                outWx += vWx;
                outWz += vWz;
                // physics-debt 6.7: the cap holds on the SUM of base wind, ring wind and vortex term, as
                // StormDamagePolicy.tornadoWind (the damage law) caps it; capping only the vortex term let
                // the sampler report winds above WIND_CAP.
                double sumM = StrictMath.hypot(outWx, outWz);
                if (sumM > VortexParams.WIND_CAP) {
                    double k = VortexParams.WIND_CAP / sumM;
                    outWx *= k;
                    outWz *= k;
                }
            }
            double gust = GUST_SHARE * StrictMath.hypot(outWx, outWz) * tex;
            double speed = StrictMath.hypot(outWx, outWz);

            double surfaceC = skin(groundAir, moisture, nearWater, sky, shortwave, speed, rainI);
            double visibility = 1 / (1 / CLEAR_VISIBILITY + rainI / 220 + snowI / 70 + fogExtinction / 20 + inCloud / 10);

            // ---- publish, sanitised
            s.airC = out(airC, 15, -150, 150);
            s.surfaceC = out(surfaceC, s.airC, -150, 150);
            s.rh = out(rh, 0.5, 0, 1);
            s.dewpointC = out(CloudGeometry.dewPoint(airC, rh), s.airC, -300, 150);
            double pressure = SEA_LEVEL_HPA + f[F_PP];
            if (va != null) pressure += va.dp;
            s.pressureHpa = out(pressure, SEA_LEVEL_HPA, 800, 1200);
            // Compare both frames at this station. The departure points can straddle a
            // pressure gradient even when there is only one frame.
            s.tendencyHpaPerMin = out((c.pb[F_PP] - c.pa[F_PP]) * 1_200.0 / c.span, 0, -100, 100);
            s.windX = out(outWx, 0, -120, 120);
            s.windZ = out(outWz, 0, -120, 120);
            s.gust = out(gust, 0, 0, 60);
            s.rainMmPerTick = out(rain, 0, 0, 10);
            s.snowMmPerTick = out(snow, 0, 0, 10);
            s.rainIntensity = out(rainI, 0, 0, 1);
            s.snowIntensity = out(snowI, 0, 0, 1);
            s.freezingRain = out(freezing * smoothRain(rain), 0, 0, 1);
            s.sleet = snow > 0 ? out(snowI * pellets / snow, 0, 0, snowI) : 0;
            s.hailMm = out(hail, 0, 0, 200);
            s.virga = out(1 - StrictMath.exp(-virgaRate / P0), 0, 0, 1);
            s.drizzle = out(drizzle, 0, 0, 1);
            s.marineAir = out(water, 0, 0, 1);
            s.cloudLow = out(cloudLow, 0, 0, 1);
            s.cloudMid = out(cloudMid, 0, 0, 1);
            s.cloudHigh = out(cloudHigh, 0, 0, 1);
            s.cloudConvective = out(convective, 0, 0, 1);
            s.cloudBaseY = height(base, ground);
            s.cloudTopY = height(top, ground);
            s.skyDarkness = out(skyDarkness, 0, 0, 1);
            s.sunOcclusion = out(sunOcc, 0, 0, 1);
            // The nearest frame's type travels with its deck, including late and single-window reads.
            s.lowType = (byte) (alpha < 0.5 ? c.lowTypeAt(a, ax, az) : c.lowTypeAt(b, bx, bz));
            s.lclY = height(hm + lcl, ground);
            s.elY = height(hm + el, ground);
            s.tropY = height(hm + zTrop, ground);
            s.lowBaseY = height(lowBase, ground);
            s.lowTopY = height(lowTop, ground);
            s.midBaseY = height(midBase, ground);
            s.midTopY = height(midTop, ground);
            s.highBaseY = height(highBase, ground);
            s.highTopY = height(highTop, ground);
            s.fogDensity = out(fogDensity, 0, 0, 1);
            s.fogTopY = height(fogTop, ground);
            s.inCloud = out(inCloud, 0, 0, 1);
            s.visibilityBlocks = out(visibility, CLEAR_VISIBILITY, 1, CLEAR_VISIBILITY);
            s.lightningPotential = out(1 - StrictMath.exp(-lightningSum / 3), 0, 0, 1);
            s.cape = out(cape, 0, 0, 10_000);
            s.buoyancy = out(bu, 0, 0, 60);
            s.coldPool = out(ringCool, 0, 0, 20);
            s.nearestCellId = nearId;
            s.nearestCoreBlocks = nearest == Double.POSITIVE_INFINITY ? NO_CELL_BLOCKS : out(nearest, 0, 0, NO_CELL_BLOCKS);
            s.nearestCoreBearingDeg = out(nearBearing, 0, 0, 360);
            s.nearestCoreEtaTicks = out(nearEta, NOT_APPROACHING, NOT_APPROACHING, 1e9);
            s.clamped = clamped;
            if (parts != null) {
                parts.alpha = alpha;
                parts.gridWx = wx;
                parts.gridWz = wz;
                parts.factor = factor;
                parts.ringWx = ringWx;
                parts.ringWz = ringWz;
                parts.ringCool = ringCool;
                parts.gridTs = f[F_TS];
                parts.lowRaw = lowRaw;
                parts.texMul = texMul;
                parts.gridRate = gridP - gridLoss;
                parts.cellRate = cellRain;
                parts.gridLiquid = gridLiquid;
                parts.cellLiquid = cellRain * rainFrac;
                parts.rainFrac = total > 0 ? rain / total : rainFrac;
                parts.convective = convective;
                parts.fog = fogDensity;
            }
        }

        /**
         * One gust ring of cell {@code ci} (the whole ring, or one part of a cross-fade) with its centre at
         * {@code (rx, rz)} from the point: adds its wind when {@code wind} and returns its cooling when {@code cool} (0
         * otherwise), both times {@code weight} (1, or a cross-faded part's share). The ring zone of {@link Parts} is
         * judged with the ring's own strength, unweighted (the ruling's "record with a live ring"). Beyond
         * {@code ro + REACH} of the centre both are exactly zero. The ring is placed still at its centre, so GustRing
         * measures from there; its wind tapers to zero at the centre ({@link #RING_CORE}). The cold drop's share of the
         * ring's starting strength is {@code GustRing.presence} inside {@code GustRing.cooling} (T29a; applied there once).
         */
        private double ring(int ci, Live l, double rx, double rz, double ro, double strength, double cool,
                            double weight, boolean wind, boolean cooling) {
            if (!(ro > 0) || !(strength > 0)) return 0;
            if (parts != null && strength > AtmosCells.RING_GONE) {
                double d = StrictMath.hypot(rx, rz);
                if ((d >= ro - 300 && d <= ro + 600) || d <= RING_CORE) parts.ringZone = true;
            }
            if (!(weight > 0)) return 0;
            double dr = StrictMath.hypot(rx, rz);
            if (!(dr <= ro + GustRing.REACH + 1)) return 0;
            ConvectiveCell rc = c.ringCell;
            rc.x = rx;
            rc.z = rz;
            rc.vx = 0;
            rc.vz = 0;
            rc.ro = ro;
            rc.ringStrength = strength;
            rc.cpool = cool * GustRing.COOL_POOL_FULL;
            double windHere = 0, coolHere = 0;
            if (wind) {
                AtmosMath.Vec2 gw = GustRing.wind(rc, 0, 0, BOUNDED_FRAME);
                double taper = ringCoreTaper(dr) * weight;
                ringWx += gw.x() * taper;
                ringWz += gw.z() * taper;
                windHere = StrictMath.hypot(gw.x(), gw.z()) * taper;
            }
            if (cooling) coolHere = GustRing.cooling(rc, 0, 0) * weight;
            if (parts != null) {
                int k = parts.slot(ci, l.id);
                if (k >= 0) {
                    parts.ringWind[k] += windHere;
                    parts.ringDist[k] = Double.isNaN(parts.ringDist[k]) ? dr : Math.min(parts.ringDist[k], dr);
                    parts.ringR[k] = ro;
                    parts.ringG[k] = Double.isNaN(parts.ringG[k]) ? strength * weight
                            : parts.ringG[k] + strength * weight;
                }
            }
            return coolHere;
        }

        /** The sun's fraction of the day at {@code α}: the frames' values joined across midnight. NaN reads as 0. */
        private double sunFrac(double alpha) {
            double sa = Float.isFinite(a.sunFrac) ? a.sunFrac : 0;
            double sb = Float.isFinite(b.sunFrac) ? b.sunFrac : sa;
            if (!Float.isFinite(a.sunFrac) || !Float.isFinite(b.sunFrac)) clamped++;
            double d = sb - sa;
            d -= Math.rint(d);
            double v = sa + alpha * d;
            return v - Math.floor(v);
        }

        /** The lattice noise of {@link #latticeNoise}, with the planet's wrap passed in (the same arithmetic). */
        static double lattice(long key, double px, double pz, double scale, boolean wrapped, double sideX, double sideZ) {
            double cx = scale, cz = scale;
            long mx = 0, mz = 0;
            if (wrapped && sideX > 0 && sideZ > 0) {
                mx = Math.max(1, Math.round(sideX / scale));
                mz = Math.max(1, Math.round(sideZ / scale));
                cx = sideX / mx;
                cz = sideZ / mz;
            }
            double u = px / cx, v = pz / cz;
            if (!Double.isFinite(u) || !Double.isFinite(v) || Math.abs(u) > 1e15 || Math.abs(v) > 1e15) return 0;
            long iu = (long) Math.floor(u), iv = (long) Math.floor(v);
            double fu = Noise.smooth(u - iu), fv = Noise.smooth(v - iv);
            double c00 = corner(key, iu, iv, mx, mz), c10 = corner(key, iu + 1, iv, mx, mz);
            double c01 = corner(key, iu, iv + 1, mx, mz), c11 = corner(key, iu + 1, iv + 1, mx, mz);
            return Noise.lerp(Noise.lerp(c00, c10, fu), Noise.lerp(c01, c11, fu), fv);
        }

        /** The two-copy advected texture in [0, 1] (4.1, the pattern of {@code Pressure.synopticAt}). */
        private double texture(long seed, double px, double pz, double vx, double vz) {
            double total = 0;
            for (int k = 0; k < 2; k++) {
                double shifted = tick + k * TEXTURE_PERIOD / 2;
                double epoch = Math.floor(shifted / TEXTURE_PERIOD);
                double age = shifted - epoch * TEXTURE_PERIOD;
                double weight = StrictMath.sin(StrictMath.PI * age / TEXTURE_PERIOD);
                weight *= weight;
                double travelled = age / TICKS_PER_SECOND;
                double tx = px - vx * travelled, tz = pz - vz * travelled;
                long key = seed ^ TEXTURE ^ ((long) epoch * 0x9E3779B97F4A7C15L) ^ ((long) k * 0xC2B2AE3D27D4EB4FL);
                double n1 = latticeNoise(key, tx, tz, TEXTURE_SCALE);
                double n2 = latticeNoise(key ^ 0x5DEECE66DL, tx, tz, TEXTURE_SCALE_2);
                total += weight * (0.65 * n1 + 0.35 * n2);
            }
            return AtmosMath.clamp(0.5 + 0.5 * total, 0, 1);
        }

        /**
         * Value noise in [−1, 1] on a lattice of about {@code scale} blocks. On a torus the lattice is a whole number of
         * cells across the planet and its corners wrap, so the texture has no seam at the map edge.
         */
        private double latticeNoise(long key, double px, double pz, double scale) {
            return lattice(key, px, pz, scale, c.wrapped, c.sideX, c.sideZ);
        }

        private static double corner(long key, long iu, long iv, long mx, long mz) {
            long a = mx > 0 ? Math.floorMod(iu, mx) : iu;
            long b = mz > 0 ? Math.floorMod(iv, mz) : iv;
            return Noise.unit(key ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0x632BE59BD9B4E019L)) * 2 - 1;
        }

        /** How much of the sun a tower hides from the point: the sun ray's run through the tower's height range. */
        private double towerShade(Live l, double cx, double cz, double y, double sunCos, double sunSin) {
            double dir = sunCos >= 0 ? 1 : -1; // the sun crosses the sky along x: east (+x) in the morning
            double along = cx * dir;
            double across = Math.abs(cz);
            double radius = Math.max(1, l.r * TOWER_RADIUS);
            if (across >= radius || along - radius > SUN_REACH || !(along + radius > -50)) return 0;
            c.finish(l); // the heights below are the guarded ones
            if (l.top <= y) return 0;
            double cot = Math.abs(sunCos) / Math.max(1e-6, sunSin);
            double sMin = Math.max(0, l.baseLow - y) * cot;
            double sMax = Math.max(0, l.top - y) * cot;
            double lo = Math.max(sMin, along - radius), hi = Math.min(sMax, along + radius);
            if (along - radius > SUN_REACH) return 0;
            double overlap = hi - lo;
            if (!(overlap > -50)) return 0;
            return 0.9 * AtmosMath.smooth(1 - across / radius) * AtmosMath.smooth((overlap + 50) / 100);
        }

        /** A surface value, or {@code neutral} (counted) when it is not finite or the surface throws. */
        private double callSurface(java.util.function.DoubleSupplier f, double neutral, double lo, double hi) {
            double v;
            try {
                v = f.getAsDouble();
            } catch (RuntimeException e) {
                clamped++;
                return neutral;
            }
            if (!Double.isFinite(v)) {
                clamped++;
                return neutral;
            }
            return AtmosMath.clamp(v, lo, hi);
        }

        /** The skin temperature of {@code SurfaceMicroclimate.solve}; the air temperature when it refuses its inputs. */
        private double skin(double air, double moisture, double water, double sky, double shortwave, double wind,
                            double rainI) {
            if (!Double.isFinite(air) || !Double.isFinite(shortwave) || !Double.isFinite(wind)) {
                clamped++;
                return Double.isFinite(air) ? air : 15;
            }
            try {
                SurfaceMicroclimate.Sample k = AtmosphereInputs.solveSkin(air, moisture, water, sky, shortwave, wind,
                        AtmosMath.clamp(rainI, 0, 1));
                return k.surfaceCelsius();
            } catch (RuntimeException e) {
                clamped++;
                return air;
            }
        }

        /** Sanitises one output: NaN takes {@code neutral}, the range is clamped, each replacement counts. */
        private float out(double v, double neutral, double lo, double hi) {
            if (Double.isNaN(v)) {
                clamped++;
                return (float) neutral;
            }
            if (v < lo) {
                clamped++;
                return (float) lo;
            }
            if (v > hi) {
                clamped++;
                return (float) hi;
            }
            return (float) v;
        }

        /**
         * An output height: the numeric guard [−64, {@link CloudGeometry#Y_MAX}], NaN takes the ground. Rounded down to a
         * float, so the float never lies above the double it came from (Y_MAX itself rounds up as a float).
         */
        private float height(double v, double ground) {
            return floorFloat(out(v, ground, CloudGeometry.MIN_Y, CloudGeometry.Y_MAX), v);
        }
    }

    /** A bounded plane used to measure gust rings in the point's own frame (plain differences). */
    private static final AtmosTopology BOUNDED_FRAME = new PlaneTopology(
            new AtmosGrid(1, 8, 1_024, 1, 8_192, PlanetConfig.Topology.BOUNDED), PlanetConfig.Topology.BOUNDED);

    /** {@code f} (a float rounding of a height), stepped one float down when the rounding went above {@code v}. */
    static float floorFloat(float f, double v) {
        double target = Double.isNaN(v) ? f : Math.min(v, CloudGeometry.Y_MAX);
        return f > target ? Math.nextDown(f) : f;
    }

    /** A height as the largest float not above it (used for the cell views). */
    static float heightFloat(double v) {
        return floorFloat((float) v, v);
    }

    /** 1 well inside {@code [base, top]}, 0 outside, a 2-block ramp at each face (so a deck has a soft edge). */
    static double inside(double y, double base, double top) {
        if (!(top > base)) return 0;
        double d = Math.min(y - base, top - y);
        return AtmosMath.clamp(d / 2 + 0.5, 0, 1);
    }

    /** The share of the gust-ring wind kept at {@code d} blocks from the ring's centre (see {@link #RING_CORE}). */
    static double ringCoreTaper(double d) {
        return AtmosMath.smooth(d / RING_CORE);
    }

    /** "Cover above 0.5" (4.1) as a narrow ramp from 0.45 to 0.55. */
    static double coverIn(double cover) {
        return AtmosMath.smooth((cover - 0.45) / 0.1);
    }

    /** Blend over two degrees so a moving front cannot flip a whole shower in one tick. */
    private static double refrozenShare(double upper, double ground) {
        double x = AtmosMath.clamp(upper - MIN_NOSE, 0, PELLET_C.length - 1);
        int i = Math.min((int) x, PELLET_C.length - 2);
        double threshold = lerp(PELLET_C[i], PELLET_C[i + 1], x - i);
        return AtmosMath.smooth((threshold - ground + 1) / 2);
    }

    /** Keep ordinary rain and snow separate from liquid and solid inversion products. */
    private static double terrainLiquid(double total, double rain, double glaze, double pellets, double weight,
                                        double liquid, double refreeze, double melt, double lapse) {
        double ordinary = Math.max(0, total - glaze - pellets) * liquid;
        double target = ordinary + (1 - refreeze) * glaze + melt * pellets;
        return lerp(rain, lapse < 0 ? Math.min(rain, target) : Math.max(rain, target), weight);
    }

    /** Freezing rain needs rain: a share that ramps in with the first trace of rain. */
    static double smoothRain(double rainRate) {
        return AtmosMath.smooth(rainRate / (0.05 * P0));
    }

    /** Compass bearing of a displacement in degrees: 0 north (−z), 90 east (+x). */
    static double bearing(double dx, double dz) {
        double deg = StrictMath.toDegrees(StrictMath.atan2(dx, -dz));
        if (deg < 0) deg += 360;
        return deg >= 360 ? 0 : deg;
    }
}
