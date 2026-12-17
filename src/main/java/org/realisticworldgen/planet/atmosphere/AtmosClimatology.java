package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.Winds;
import org.realisticworldgen.planet.Year;

import java.util.Objects;

/**
 * The atmosphere's climatology (ATMOSPHERE-DESIGN 2.1, task T6): the seasonal and diurnal climate that every step relaxes
 * toward, and the seasonal climatological wind {@code Vclim}.
 *
 * <p>Temperatures are degrees Celsius on the presentation scale {@code 15 + 20 * T_model}. {@link #tDay} reimplements
 * {@link SeasonalTemperature#weather} with {@link StrictMath} and {@code floorMod}, so negative weather ticks are valid
 * (the original throws on them). {@link #seasonalFactor} is the thermal-pressure factor of {@code LocalWind}, clamped to
 * [-1, 1] so it can never throw. {@link VclimCache} holds the seasonal wind per atmos cell, built at each day boundary and
 * interpolated linearly within the day.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. No method throws on a numeric value:
 * inputs are clamped (a NaN latitude or cloud fraction maps to a neutral value) and transcendental calls use
 * {@link StrictMath}. Only {@link VclimCache} construction refuses a mismatched planet, as {@link AtmosStatics} does.
 */
public final class AtmosClimatology {
    private AtmosClimatology() {}

    /** Offset of the presentation temperature scale, degrees Celsius: {@code 15 + 20 * T_model}. */
    public static final double TEMP_OFFSET_C = 15.0;
    /** Water-cell offset of the sea-surface climatology, degrees Celsius (2.1: {@code SSTclim = Tday + 1.5}, floored at
     *  {@link #SEA_ICE_C}). */
    public static final double SST_OFFSET_C = 1.5;
    /** Upper-air offset, degrees Celsius (2.1: {@code Taclim = Tday - 16}). */
    public static final double UPPER_OFFSET_C = 16.0;
    /** Diurnal amplitude over land and over open water, degrees Celsius (2.1: {@code Ad = 5 land + 0.8 (1 - land)}). */
    public static final double LAND_AMPLITUDE_C = 5.0, WATER_AMPLITUDE_C = 0.8;
    /** Low-cloud damping of the diurnal swing: {@code (1 - 0.6 cloudLow_prev)}. */
    public static final double CLOUD_DAMPING = 0.6;
    /** Fraction of a day at which the diurnal maximum falls: day tick 9,000 (15:00). */
    public static final double SUN_PEAK_FRACTION = 0.375;
    /**
     * The relative humidity of the vapour climatology (task T29d, a recorded deviation from 2.1):
     * {@code RHclim(m) = RH_DRY + (RH_WET − RH_DRY)·m^RH_SHAPE}, {@code Qclim = RHclim(m)·Qs(Tclim_s)}: 0.30 for a moisture
     * of 0, 0.33 at 0.13 (a target of 50 mm), 0.35 at 0.2, 0.54 at the moisture lift's pivot 0.55 (900 mm), 0.90 at 1
     * (3,000 mm). The wet end lies in the condensation regime (above {@code AtmosColumn.CRITICAL_RH} 0.85) and below
     * saturation; below the pivot the climatology is no wetter than the design's {@code 0.35 + 0.45 m}, and its convex rise
     * follows the {@code m²} of the rain map. The design's line sat below the condensation regime at every moisture, so the
     * nudge was a sink in every rain band and the surface RH was nearly the same (0.69 to 0.89) whatever the climate (T29d
     * evidence). Fix round 1 replaced round 0's concave {@code 0.30 + 0.65·√m} (0.53 at m 0.13, 0.95 at 1): it asked dry
     * land and the sea to hold more vapour than the design and doubled the share of saturated cell-steps (criterion 3).
     */
    public static final double RH_DRY = 0.30, RH_WET = 0.90, RH_SHAPE = 1.5;
    /** Latitude band over which the seasonal factor fades in from the equator (2.1, the rule of {@code LocalWind}). */
    public static final double SEASON_FADE_LATITUDE = 0.15;
    /** Ticks in a game day, as a {@code long} for the day arithmetic. */
    public static final long DAY_TICKS = Year.TICKS_A_DAY;

    /**
     * Seasonal air temperature {@code Tday} in degrees Celsius: {@code 15 + 20 * SW}, where {@code SW} is
     * {@link SeasonalTemperature#weather} with the same constants: baseline {@code Tm - 0.45 |lat|}, swing
     * {@code 0.70 min(1, |lat| / 0.45)} and the cosine peaking at the summer phase of the hemisphere.
     * The latitude is clamped to [-1, 1] (NaN gives 0); the weather tick may be negative (phase by {@code floorMod}).
     */
    public static double tDay(double tModel, double latC, long weatherTick) {
        double lat = latitude(latC);
        double m = finite(tModel, 0);
        double phase = Math.floorMod(weatherTick, Year.TICKS) / (double) Year.TICKS;
        double baseline = m - SeasonalTemperature.LATITUDE_BASELINE_COOLING * Math.abs(lat);
        double swing = SeasonalTemperature.FULL_SWING_MODEL_UNITS
                * Math.min(1.0, Math.abs(lat) / SeasonalTemperature.FULL_SWING_LATITUDE);
        double sw = baseline + swing * StrictMath.cos(2 * Math.PI * (phase - (lat >= 0 ? Year.SUMMER : Year.WINTER)));
        return TEMP_OFFSET_C + SeasonalTemperature.CELSIUS_PER_MODEL_UNIT * sw;
    }

    /**
     * Surface air temperature climatology {@code Tclim_s} in degrees Celsius: {@code Tday + Ad (1 - 0.6 cloudLow_prev)
     * cos(2 pi (sunFrac - 0.375))}, with {@code land} and {@code cloudLowPrev} clamped to [0, 1] and {@code sunFrac} the
     * sun tick's fraction of a day (by {@code floorMod}). The maximum falls at sun tick 9,000.
     */
    public static double tclimS(double tDay, double land, double cloudLowPrev, long sunTick) {
        double l = unit(land);
        double c = unit(cloudLowPrev);
        double ad = LAND_AMPLITUDE_C * l + WATER_AMPLITUDE_C * (1 - l);
        double base = Double.isFinite(tDay) ? tDay : TEMP_OFFSET_C;
        return base + ad * (1 - CLOUD_DAMPING * c) * StrictMath.cos(2 * Math.PI * (sunFraction(sunTick) - SUN_PEAK_FRACTION));
    }

    /** Upper-air climatology {@code Taclim = Tday - 16} in degrees Celsius. */
    public static double taClim(double tDay) {
        return (Double.isFinite(tDay) ? tDay : TEMP_OFFSET_C) - UPPER_OFFSET_C;
    }

    /**
     * Sea-surface climatology {@code SSTclim = max(−1.8, Tday + 1.5)} in degrees Celsius (water cells). Sea water freezes
     * at {@link #SEA_ICE_C}, so the climatology never asks the sea to be colder (T29a; the design's {@code Tday + 1.5}
     * reached −24 °C at a polar winter pole).
     */
    public static double sstClim(double tDay) {
        return Math.max(SEA_ICE_C, (Double.isFinite(tDay) ? tDay : TEMP_OFFSET_C) + SST_OFFSET_C);
    }

    /**
     * Freezing point of sea water, degrees Celsius: the floor of the sea-surface temperature (T29a, a recorded deviation
     * from 2.1). A sea at this floor is covered by ice ({@link #seaIce}).
     */
    public static final double SEA_ICE_C = -1.8;

    /**
     * The sea-surface temperature held at its freezing floor: {@code max(−1.8, sst)}. A sea cannot cool below freezing; the
     * heat it loses goes into ice. NaN stays NaN (the column's input check handles it).
     */
    public static double sstFloor(double sst) {
        return sst < SEA_ICE_C ? SEA_ICE_C : sst;
    }

    /**
     * The sea-ice flag of a sea-surface temperature: true at or below the freezing floor {@link #SEA_ICE_C} as the state
     * stores it (a {@code float}, so {@code (float) −1.8}, which is a hair above −1.8 in double, counts as ice). Ice turns the
     * ocean evaporation off (T29a). False for NaN.
     */
    public static boolean seaIce(double sst) {
        return sst <= (double) (float) SEA_ICE_C;
    }

    /**
     * Column vapour climatology {@code Qclim = RHclim(moisture)·Qs(Tclim_s)} in ledger millimetres ({@link #rhClim}, T29d).
     * Moisture is clamped to [0, 1]: the model's moisture field is already in that range, and the controller never enters
     * here.
     */
    public static double qClim(double moisture, double tclimS) {
        return rhClim(moisture) * AtmosMath.qs(tclimS);
    }

    /** {@code RHclim(m) = RH_DRY + (RH_WET − RH_DRY)·m^RH_SHAPE}, {@code m} clamped to [0, 1] (NaN gives the dry end; T29d). */    public static double rhClim(double moisture) {
        double m = unit(moisture);
        return RH_DRY + (RH_WET - RH_DRY) * StrictMath.pow(m, RH_SHAPE);
    }

    /**
     * The seasonal thermal-pressure factor {@code clamp(smooth(|lat| / 0.15) cos(2 pi (phase - ref)), -1, 1)}, where
     * {@code ref} is the summer phase in the north and the winter phase in the south (the rule of {@code LocalWind}).
     * The latitude is clamped to [-1, 1]; the result is always in [-1, 1].
     */
    public static double seasonalFactor(double latC, long weatherTick) {
        double lat = latitude(latC);
        double strength = AtmosMath.smooth(Math.abs(lat) / SEASON_FADE_LATITUDE);
        double phase = Math.floorMod(weatherTick, Year.TICKS) / (double) Year.TICKS;
        double f = strength * StrictMath.cos(2 * Math.PI * (phase - (lat >= 0 ? Year.SUMMER : Year.WINTER)));
        return AtmosMath.clamp(f, -1.0, 1.0);
    }

    /** The sun's height term {@code max(0, sin(2 pi sunFrac))}; zero at night. */
    public static double sun(long sunTick) {
        return Math.max(0, StrictMath.sin(2 * Math.PI * sunFraction(sunTick)));
    }

    /** True while the sun is above the horizon ({@code sun > 0}). */
    public static boolean daylight(long sunTick) {
        return sun(sunTick) > 0;
    }

    /** The fraction of a game day at a sun tick, by {@code floorMod}: 0 at sunrise, 0.25 at noon. */
    static double sunFraction(long sunTick) {
        return Math.floorMod(sunTick, DAY_TICKS) / (double) DAY_TICKS;
    }

    private static double latitude(double latC) {
        return Double.isNaN(latC) ? 0 : AtmosMath.clamp(latC, -1.0, 1.0);
    }

    private static double unit(double x) {
        return Double.isNaN(x) ? 0 : AtmosMath.clamp(x, 0.0, 1.0);
    }

    private static double finite(double x, double fallback) {
        return Double.isFinite(x) ? x : fallback;
    }

    /**
     * The seasonal climatological wind {@code Vclim} per atmos cell, in metres a second on the block axes
     * ({@code vx = speed cos(heading)}, {@code vz = speed sin(heading)}, as {@code planet/Winds.java} states it).
     *
     * <p>Values are computed at each day boundary: the table for day {@code d} is the field at boundary tick
     * {@code d * DAY_TICKS}, and the table for {@code d + 1} the next boundary. Within a day the wind is the linear
     * interpolation of the two by the day fraction, so the wind is continuous across every boundary and a reload that
     * recomputes the same tables gets the same numbers. Not thread-safe: the atmosphere worker owns one cache.
     */
    public static final class VclimCache {
        private final PlanetModel model;
        private final AtmosGrid grid;
        private final int count;
        private final double[] blockX, blockZ, latC;
        private long day = Long.MIN_VALUE;
        private double[] vx0, vz0, vx1, vz1;

        /**
         * Builds the cache for a plane planet. Refuses a cube planet and a grid that does not match the planet's side,
         * as {@link AtmosStatics#of} does; nothing else throws.
         */
        public VclimCache(PlanetModel model, AtmosGrid grid, AtmosTopology topology) {
            this.model = Objects.requireNonNull(model, "model");
            this.grid = Objects.requireNonNull(grid, "grid");
            Objects.requireNonNull(topology, "topology");
            if (model.config.topology() == PlanetConfig.Topology.CUBE || grid.faces() != 1) {
                throw new IllegalArgumentException("cube climatology is phase 6");
            }
            if (model.config.side() != grid.side()) {
                throw new IllegalArgumentException("atmos grid does not match the planet's side");
            }
            if (!topology.grid().equals(grid)) throw new IllegalArgumentException("topology is laid over another grid");
            this.count = grid.count();
            this.blockX = new double[count];
            this.blockZ = new double[count];
            this.latC = new double[count];
            for (int i = 0; i < count; i++) {
                blockX[i] = topology.blockX(grid.x(i));
                blockZ[i] = topology.blockZ(grid.z(i));
                latC[i] = topology.latitudeClimate(blockX[i], blockZ[i]);
            }
            this.vx0 = new double[count];
            this.vz0 = new double[count];
            this.vx1 = new double[count];
            this.vz1 = new double[count];
        }

        /** Number of atmos cells, the length of every table this cache fills. */
        public int count() {
            return count;
        }

        /**
         * Fills {@code vx[i]} and {@code vz[i]} (metres a second) with the climatological wind of every atmos cell at
         * {@code weatherTick}. Both arrays must have length {@link #count()}.
         */
        public void fill(long weatherTick, double[] vx, double[] vz) {
            if (vx.length < count || vz.length < count) throw new IllegalArgumentException("wind arrays are too short");
            long d = Math.floorDiv(weatherTick, DAY_TICKS);
            ensureDay(d);
            double frac = Math.floorMod(weatherTick, DAY_TICKS) / (double) DAY_TICKS;
            for (int i = 0; i < count; i++) {
                vx[i] = vx0[i] + (vx1[i] - vx0[i]) * frac;
                vz[i] = vz0[i] + (vz1[i] - vz0[i]) * frac;
            }
        }

        private void ensureDay(long d) {
            if (d == day) return;
            if (d == day + 1) {
                double[] tx = vx0, tz = vz0;
                vx0 = vx1;
                vz0 = vz1;
                vx1 = tx;
                vz1 = tz;
            } else {
                computeDay(d, vx0, vz0);
            }
            computeDay(d + 1, vx1, vz1);
            day = d;
        }

        private void computeDay(long d, double[] vx, double[] vz) {
            long boundary = d * DAY_TICKS;
            for (int i = 0; i < count; i++) {
                double factor = seasonalFactor(latC[i], boundary);
                var point = model.grid.facePoint(blockX[i], blockZ[i]);
                Winds.Seasonal w = Winds.seasonal(model, point.face(), point.u(), point.v(), factor);
                vx[i] = w.metresPerSecond() * StrictMath.cos(w.heading());
                vz[i] = w.metresPerSecond() * StrictMath.sin(w.heading());
            }
        }
    }
}
