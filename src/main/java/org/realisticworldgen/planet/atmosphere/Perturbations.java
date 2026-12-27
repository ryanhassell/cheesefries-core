package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.season.SeasonCalendar;

import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * The command perturbations of ATMOSPHERE-DESIGN 6.1 as pure state changes (task T18): ramp, drift, tendencies with a 30%
 * soft edge, spawning through the T11 and T12 constructors, the {@code /weather clear} birth block, expiry, the cap of 16,
 * and the footprint mask for the controller (2.10).
 *
 * <p>Parameter layout of {@link Perturbation#parameters} (written by {@link #command}, read here):
 * <ul>
 * <li>{@code p[0]}: 1 when the command says {@code here} (the objects and the footprint sit on the player), else 0;</li>
 * <li>HAIL: {@code p[1]} the requested hail diameter in millimetres;</li>
 * <li>SANDSTORM: {@code p[1]} the dust flag (1 for dust);</li>
 * <li>WIND: {@code p[1]} speed in m/s, {@code p[2]} the heading it blows toward in radians ({@code x = cos}, {@code z = sin}),
 * {@code p[3]} the plateau duration in ticks.</li>
 * </ul>
 *
 * <p>Timing: a perturbation is active from {@code applyStep} up to but excluding {@code endStep}. Tendencies use the
 * midpoint of the active part of the step. Expiry removes it once {@code k >= endStep + 240} (one game day after its
 * end, the footprint's extra day). Upwind objects are placed at an anchor 6 km or 25 km upwind of the command point (upwind is
 * opposite to {@code V_steer} there; west when the wind is calm), and the perturbation's centre moves to that anchor, so its
 * footprint and tendencies travel with its objects. {@link #apply} is the step-9 entry point. The wind term of 2.2 is
 * exposed as {@link #windAt}, the lift term of 2.4 as {@link #liftAt} and the commanded cells' floors as {@link #holds};
 * the stepper (T19) adds them to the step.
 *
 * <p>Magnitudes: every anomaly is driven toward its commanded value at {@link #ANOMALY_TAU_TICKS} (not at the slow natural
 * rates), so a 12,000-tick command delivers its size: storm {@code Ta} 4i below climatology, freezing rain {@code Ta} 6 above,
 * blizzard {@code Ts} and {@code Ta} 8i below, and {@code Q} to the targets. A storm's cells are COMMANDED and
 * {@link AtmosCells#flashes} counts that kind as flashing, so a storm can produce lightning and upgrade like a thunder cell.
 *
 * <p>Consumers: {@link AtmosphereStepper} (T19) adds {@link #windAt} to {@code V_low} and {@code V_steer} in step 2, adds
 * {@link #liftAt} (the {@code here} rain's {@code w += 0.3i}) to the lift of 2.4 before its soft limit, holds the commanded
 * updraft of hail and thundersnow cells and the outflow of a haboob ({@link #holds}, through {@link AtmosCells.Hold}) while
 * the command is active, and blocks births and daughters under {@link #birthBlockMask} in step 8.
 *
 * <p>Pure: imports only {@code java.*}, the package and {@code org.realisticworldgen.planet.Year}. No method throws on a
 * numeric value: out-of-range values are clamped and counted in a {@link Report}. Transcendental calls use {@link StrictMath}.
 */
public final class Perturbations {
    private Perturbations() {}

    /** The most perturbations held at once (6.1). The oldest is removed when another arrives. */
    public static final int CAP = 16;

    /** Soft edge: full weight inside {@code 0.7 R}, a cosine fall to zero at {@code R} (6.1). */
    public static final double SOFT_EDGE = 0.30;

    /** Steps in one game day (the footprint lasts this long after the end). */
    public static final long DAY_STEPS = Year.TICKS_A_DAY / AtmosState.STEP_TICKS;

    /** Duration of a command when none is given, ticks (6.1: the old {@code DEFAULT_DURATION}). */
    public static final long DEFAULT_DURATION_TICKS = 12_000L;

    /** Intensity range; a command's {@code i} above this is clamped and counted. */
    public static final double INTENSITY_MAX = 4.0;

    /** Upwind anchors, blocks (6.1). */
    public static final double UPWIND_CELL_M = 6_000.0, UPWIND_LOW_M = 25_000.0;

    /** Radii by kind, blocks (6.1: the storm, clear, blizzard and freezing-rain radii are the ones the table names). */
    public static final double STORM_RADIUS_M = 6_000.0, CLEAR_RADIUS_M = 15_000.0, CLEAR_DISSIPATE_M = 10_000.0;
    public static final double BLIZZARD_RADIUS_M = 20_000.0, FREEZING_RADIUS_M = 15_000.0, LOW_RM_M = 10_000.0;
    public static final double HIGH_RM_M = 12_000.0, DEFAULT_RADIUS_M = 6_000.0;
    /** Hard limits of a radius after clamping, blocks. */
    public static final double RADIUS_MIN_M = 500.0, RADIUS_MAX_M = 60_000.0;

    /** Ramp-in of a wind anomaly, ticks (120 s); its decay e-folds with {@code duration/4} after the plateau (6.1). */
    public static final double WIND_RAMP_TICKS = 2_400.0, WIND_DECAY_DIVISOR = 4.0;

    /**
     * Relaxation time of every commanded anomaly and vapour target, ticks (about 25 s). It is fast on purpose: the natural
     * rates (Ta 72,000, Ts over water 48,000, the Q nudge 12,000) would give a command a sixth of its size within its 120-step
     * window. With this value the anomaly reaches about 94% of its target inside the 600-tick ramp plus ten full steps.
     */
    public static final double ANOMALY_TAU_TICKS = 500.0;
    /** Relaxation times of cloud, ticks: under clear (6.1, also the vapour fall), under rain (C ramp over 60 s). */
    public static final double TAU_C_CLEAR_TICKS = 600.0, TAU_C_RAIN_TICKS = 1_200.0;

    /** Vapour targets as multiples of the climatology or of {@code Qs} (6.1). */
    public static final double Q_STORM = 1.3, Q_RAIN = 1.05, Q_CLEAR = 0.6, Q_BLIZZARD = 1.05;

    /**
     * Anomaly sizes in °C, each the target offset from the climatology: the storm's upper-air cooling per unit intensity
     * (6.1 writes it as {@code Bu += 4i}; the grid carries it as {@code Ta}), the freezing-rain upper-air warming, the
     * blizzard's cold at full intensity (surface and air), and the thundersnow surface cold.
     */
    public static final double STORM_COLD_PER_I = 4.0, FREEZING_RAIN_TA = 6.0, BLIZZARD_MAX_COLD = 8.0, THUNDERSNOW_COLD = 6.0;
    /** Rain's cloud target per unit intensity under {@code here} (C ramp, mm). */
    public static final double RAIN_C_PER_I = 0.5;
    /** Rain's lift per unit intensity under {@code here}, m/s ({@code w += 0.3i}, 6.1; added before the 2.4 soft limit). */
    public static final double RAIN_LIFT_PER_I = 0.3;

    /** Synoptic depths, hPa: a rain low is {@code -(6 + 6i)}, a blizzard low {@code -8i}, a clear high {@code +8}. */
    public static final double RAIN_DP_BASE = 6.0, RAIN_DP_PER_I = 6.0, BLIZZARD_DP_PER_I = 8.0, CLEAR_DP = 8.0;

    /** Commanded cells: CAPE for the radius target (T12 constructor), age fraction at birth, and the thundersnow updraft. */
    public static final double COMMANDED_CAPE = 1_200.0, BIRTH_AGE_FRACTION = 0.15, DISSIPATING_AGE_FRACTION = 0.6;
    public static final double THUNDERSNOW_W = 12.0;
    /** Spacing of commanded storm cells across the wind, blocks. */
    public static final double CELL_SPACING_M = 2_000.0;

    /** Haboob: outflow {@code 20 + 10i} m/s and an outflow ring of this radius, blocks. */
    public static final double HABOOB_BASE_MPS = 20.0, HABOOB_PER_I = 10.0, HABOOB_RING_M = 3_000.0;

    /** Default hail diameter when a command gives none, mm. */
    public static final double DEFAULT_HAIL_MM = 25.0;

    /** Winds below this steering speed use the default upwind direction (west), m/s. */
    public static final double CALM_MPS = 0.5;

    /** One tick is 0.05 s, so a metre per second is 0.05 blocks per tick (1.1). */
    static final double BLOCKS_PER_TICK_PER_MPS = 0.05;

    /** Hash stream of the objects a command spawns (ids are {@code mixId(seed, STREAM, perturbation id, index)}). */
    static final long STREAM = 0x5E7A9B1C3D2F4E61L;

    /** Layout indices of {@link Perturbation#parameters}. */
    static final int P_HERE = 0, P_HAIL_MM = 1, P_DUST = 1, P_WIND_SPEED = 1, P_WIND_TOWARD = 2, P_WIND_DURATION = 3;

    /**
     * Severe-vortex commands (SV-12): the parameters are {@code [here, level, exact]}. {@code level} is the hurricane category
     * (1 to 5) or the tornado rating (0 to 5); {@code exact} is 1 when the command point is already the placement (the server
     * thread searched for the ocean or the water), so the worker does not move it.
     */
    static final int P_LEVEL = 1, P_EXACT = 2;

    /** A commanded hurricane's distances upwind, blocks: 30 km (ocean search start) and, with {@code here}, 12 km. */
    public static final double UPWIND_TC_M = 30_000.0, UPWIND_TC_HERE_M = 12_000.0;
    /** The ocean search of {@code /weather hurricane}: the farthest the chosen point may be from the player, blocks. */
    public static final double TC_SEARCH_MAX_M = 60_000.0;
    /** The controller-exclusion footprint of a commanded cyclone (the perturbation-footprint rule), blocks: its rain field reaches that far. */
    public static final double TC_RADIUS_M = 25_000.0;
    /** A commanded tornado with {@code here} touches down this far upwind of the player, blocks; the waterspout search reach. */
    public static final double TORNADO_HERE_M = 400.0, WATERSPOUT_REACH_M = 500.0;
    /** A commanded cyclone's {@code Vpot} is the category's mid value for this many ticks of its life, and it starts at this wind (a DEPRESSION). */
    public static final long COMMANDED_TC_TICKS = 60_000L;
    public static final double TC_START_VMAX = 16.0;
    /** The mid wind (m/s) of hurricane categories 1 to 5 (Cat 5 is 70 to the model cap of 85). */
    private static final double[] CATEGORY_MID = {37.5, 46.0, 53.5, 63.5, 77.5};
    /** The mid 3-second gust (m/s) of tornado ratings EF0 to EF5 (EF5 is 90 and above, capped at 95). */
    private static final double[] EF_MID = {33.0, 43.5, 55.0, 67.0, 81.5, 92.5};
    /** A commanded tornado's cell is placed with the tornado already touched down (age fraction a = 0.3). */
    public static final double COMMANDED_TOUCHDOWN_A = 0.3;
    /** Commanded tornadoes reserve time after their estimated arrival before the ROPE stage. */
    private static final double TORNADO_MATURE_SHARE = 0.75;
    private static final long TORNADO_PASS_NEAR_TICKS = 200L, TORNADO_PASS_FAR_TICKS = 1_200L, TORNADO_HERE_MIN_LIFE = 1_334L;
    /** The slowest steering used for an arrival estimate, blocks per tick (3 m/s). */
    private static final double MIN_TRAVEL_BLOCKS_PER_TICK = 0.15;

    /** Counts of one call. Never throws; a clamp or a refused object is counted here. */
    public static final class Report {
        public int spawned, cellsSpawned, systemsSpawned;
        public int refusedCells, refusedSystems, refusedDuplicate;
        public int evicted, expired, clamped, invalid;
        /** SV-12: vortices spawned by a command, and the commands refused (vortex slot off, a cap, no cell room). */
        public int vortexSpawned, refusedVortices;
        /** Cells moved into DISSIPATING by a clear (counted each time a cell changes). */
        public int dissipated;
        /**
         * The ids of the perturbations whose cell or system the cap refused, once per refused object (LW-4: the command
         * path reports each to the operator as a follow-up line). Report data only; it is not part of any state.
         */
        public final List<Long> refusedIds = new ArrayList<>();
    }

    // ---- constructing a command ----------------------------------------------------------------------------------

    /**
     * The perturbation a command appends (the journal's entry, 3.6): kind, id, the step it applies at, the command point,
     * intensity {@code i} (clamped to [0, 4]), a duration in ticks ({@link #DEFAULT_DURATION_TICKS} when not positive) and
     * the {@code here} flag. {@code extra} holds the kind's numbers: HAIL {@code [mm]}, WIND {@code [m/s, heading rad]},
     * SANDSTORM {@code [dust flag]} (absent means dust), and nothing for the others. The radius is {@link #defaultRadius}.
     */
    public static Perturbation command(Perturbation.Kind kind, long id, long applyStep, double x, double z, double intensity,
                                       long durationTicks, boolean here, double... extra) {
        Objects.requireNonNull(kind, "kind");
        double[] ex = extra == null ? new double[0] : extra;
        Perturbation p = new Perturbation();
        p.id = id;
        p.kind = kind;
        p.x = finiteOr(x, 0.0);
        p.z = finiteOr(z, 0.0);
        p.intensity = clamp(finiteOr(intensity, 0.0), 0.0, INTENSITY_MAX);
        p.radius = defaultRadius(kind);
        long dur = durationTicks > 0 ? durationTicks : DEFAULT_DURATION_TICKS;
        // The cyclone's journal entry must outlive its Vpot override, which reads the entry's category.
        if (kind == Perturbation.Kind.TROPICAL_CYCLONE) dur = Math.max(dur, COMMANDED_TC_TICKS);
        double here01 = here ? 1.0 : 0.0;
        if (kind == Perturbation.Kind.WIND) {
            // The plateau, then five e-folds of decay (duration/4 each) before the window closes.
            double total = dur * (1.0 + 5.0 / WIND_DECAY_DIVISOR);
            p.endStep = applyStep + (long) Math.ceil(total / AtmosState.STEP_TICKS);
            p.parameters = new double[] {here01, finiteOr(ex.length > 0 ? ex[0] : 0.0, 0.0),
                    finiteOr(ex.length > 1 ? ex[1] : 0.0, 0.0), dur};
        } else {
            p.endStep = applyStep + (long) Math.ceil(dur / (double) AtmosState.STEP_TICKS);
            if (kind == Perturbation.Kind.HAIL) {
                p.parameters = new double[] {here01, finiteOr(ex.length > 0 ? ex[0] : DEFAULT_HAIL_MM, DEFAULT_HAIL_MM)};
            } else if (kind == Perturbation.Kind.SANDSTORM) {
                p.parameters = new double[] {here01, ex.length > 0 ? finiteOr(ex[0], 1.0) : 1.0};
            } else if (kind == Perturbation.Kind.TROPICAL_CYCLONE || kind == Perturbation.Kind.TORNADO
                    || kind == Perturbation.Kind.WATERSPOUT) {
                p.parameters = new double[] {here01, finiteOr(ex.length > 0 ? ex[0] : 0.0, 0.0),
                        ex.length > 1 && finiteOr(ex[1], 0.0) > 0.5 ? 1.0 : 0.0};
            } else {
                p.parameters = new double[] {here01};
            }
        }
        p.applyStep = applyStep;
        return p;
    }

    /** Radius of a command by kind, blocks (6.1). */
    public static double defaultRadius(Perturbation.Kind kind) {
        return switch (kind) {
            case CLEAR -> CLEAR_RADIUS_M;
            case BLIZZARD -> BLIZZARD_RADIUS_M;
            case FREEZING_RAIN -> FREEZING_RADIUS_M;
            case TROPICAL_CYCLONE -> TC_RADIUS_M;
            default -> DEFAULT_RADIUS_M;
        };
    }

    // ---- ramp, weights and envelopes -----------------------------------------------------------------------------

    /**
     * The ramp of a perturbation at a weather tick: {@code clamp(min(t − start, end − t)/600, 0, 1)}, with {@code start} the
     * tick of its {@code applyStep} and {@code end} the tick of its {@code endStep}. It is 0.5 at {@code start + 300}.
     */
    public static double ramp(Perturbation p, long tick) {
        double start = (double) p.applyStep * AtmosState.STEP_TICKS;
        double end = (double) p.endStep * AtmosState.STEP_TICKS;
        double v = Math.min(tick - start, end - tick) / (double) Perturbation.RAMP_TICKS;
        return clamp(finiteOr(v, 0.0), 0.0, 1.0);
    }

    /**
     * The soft-edged weight at a normalised distance {@code rho = d/R}: 1 up to {@code 0.7}, {@code 0.5(1 + cos(pi (rho − 0.7)/0.3))}
     * down to 0 at 1, and 0 beyond. A NaN weighs 0.
     */
    public static double edgeWeight(double rho) {
        if (Double.isNaN(rho) || rho < 0) return 0.0;
        double core = 1.0 - SOFT_EDGE;
        if (rho <= core) return 1.0;
        if (rho >= 1.0) return 0.0;
        return 0.5 * (1.0 + StrictMath.cos(StrictMath.PI * (rho - core) / SOFT_EDGE));
    }

    /**
     * The wind anomaly's envelope at a tick: 0 before its start, a ramp of {@link #WIND_RAMP_TICKS} to 1, the plateau, then an
     * exponential decay with e-folding {@code duration/4} after the plateau. Zero from the exclusive end step,
     * even while the controller retains the footprint. Zero for kinds other than WIND.
     */
    public static double windFactor(Perturbation p, long tick) {
        if (p.kind != Perturbation.Kind.WIND) return 0.0;
        double start = (double) p.applyStep * AtmosState.STEP_TICKS;
        double dur = windDuration(p);
        double plateauEnd = start + dur;
        double t = tick;
        if (t < start || t >= (double) p.endStep * AtmosState.STEP_TICKS) return 0.0;
        if (t < plateauEnd) return clamp(finiteOr((t - start) / WIND_RAMP_TICKS, 0.0), 0.0, 1.0);
        return StrictMath.exp(-(t - plateauEnd) / (dur / WIND_DECAY_DIVISOR));
    }

    private static double windDuration(Perturbation p) {
        double d = p.parameters.length > P_WIND_DURATION ? p.parameters[P_WIND_DURATION] : DEFAULT_DURATION_TICKS;
        return d > 0 && Double.isFinite(d) ? d : DEFAULT_DURATION_TICKS;
    }

    // ---- masks and read-only queries -----------------------------------------------------------------------------

    // Callers need the exact distance only within the clamped command radius.
    // Keep a block of slack around the squared-off rejection test so boundary
    // rounding, soft edges and inclusive controller footprints still use hypot.
    private static double distanceWithin(AtmosTopology topo, Perturbation p, double x, double z, double radius) {
        if (topo instanceof PlaneTopology plane) {
            double dx = plane.axisDelta(p.x, x);
            if (Math.abs(dx) > radius + 1) return Double.POSITIVE_INFINITY;
            double dz = plane.axisDelta(p.z, z);
            if (Math.abs(dz) > radius + 1) return Double.POSITIVE_INFINITY;
            return StrictMath.hypot(dx, dz);
        }
        double[] sep = topo.separation(p.x, p.z, x, z);
        return StrictMath.hypot(sep[0], sep[1]);
    }

    private static double weightAt(AtmosTopology topo, Perturbation p, double x, double z, double radius) {
        return edgeWeight(distanceWithin(topo, p, x, z, radius) / radius);
    }

    private static final AtmosMath.Vec2 CALM = new AtmosMath.Vec2(0, 0);

    /**
     * The controller's exclusion flags of state {@code state.step} (2.10): every atmos cell within a perturbation's radius
     * while it is active or within one day after its end. Distances are from the perturbation's current centre.
     */
    public static boolean[] footprintMask(AtmosState state, AtmosTopology topo) {
        boolean[] mask = new boolean[state.count()];
        long k = state.step;
        for (Perturbation p : state.perturbations) {
            if (k < p.applyStep || k >= p.endStep + DAY_STEPS) continue;
            markWithin(p, topo, mask, p.radius);
        }
        return mask;
    }

    /**
     * The atmos cells where births are blocked (the {@code /weather clear} birth block): inside the radius of every CLEAR
     * that is active at the state's step. The stepper (T19) caps these cells' births and hands the mask to
     * {@link AtmosCells.Env#birthBlocked}, which also blocks daughters there.
     */
    public static boolean[] birthBlockMask(AtmosState state, AtmosTopology topo) {
        boolean[] mask = new boolean[state.count()];
        long k = state.step;
        for (Perturbation p : state.perturbations) {
            if (p.kind != Perturbation.Kind.CLEAR || k < p.applyStep || k >= p.endStep) continue;
            markWithin(p, topo, mask, p.radius);
        }
        return mask;
    }

    /**
     * The dry air of the commanded sandstorms, per atmos cell: for every SANDSTORM perturbation active at the state's step
     * ({@code applyStep <= k < endStep}) the soft-edged weight ({@link #edgeWeight}) of the cell inside its radius, the largest
     * over the commands; {@code null} when none is active. A haboob is dry: the stepper scales the delivered precipitation of the
     * frame by {@code 1 - weight}, so a sandstorm commanded in the rain stops the rain for its whole duration (the earlier frames
     * of it were all in rain 0.95 to 1.0, because the event did not clear what the atmosphere simulation was already raining).
     */
    public static double[] dryAirWeights(AtmosState state, AtmosTopology topo) {
        double[] out = null;
        long k = state.step;
        AtmosGrid grid = topo.grid();
        for (Perturbation p : state.perturbations) {
            if (p == null || p.kind != Perturbation.Kind.SANDSTORM || k < p.applyStep || k >= p.endStep) continue;
            double r = clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M);
            if (out == null) out = new double[state.count()];
            for (int c = 0; c < out.length; c++) {
                out[c] = Math.max(out[c], weightAt(topo, p, topo.blockX(grid.x(c)), topo.blockZ(grid.z(c)), r));
            }
        }
        return out;
    }

    /**
     * The dry-air weight of the commanded sandstorms at one block position (the same soft edge as {@link #dryAirWeights}, the
     * largest over the active commands); 0 when none covers it. The stepper uses it for the convective cells, whose rain core
     * sits at a block position of its own and not on an atmos cell.
     */
    public static double dryAirWeightAt(AtmosState state, AtmosTopology topo, double x, double z) {
        double out = 0;
        long k = state.step;
        for (Perturbation p : state.perturbations) {
            if (p == null || p.kind != Perturbation.Kind.SANDSTORM || k < p.applyStep || k >= p.endStep) continue;
            double r = clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M);
            out = Math.max(out, weightAt(topo, p, x, z, r));
        }
        return out;
    }

    /**
     * The wind anomaly of the WIND perturbations at a block position and tick, in m/s, with the soft edge. Zero when there is
     * none. This is the {@code sum Vpert} of 2.2; the stepper adds it to {@code V_low} and {@code V_steer} under the single
     * 45 m/s soft limit.
     */
    public static AtmosMath.Vec2 windAt(AtmosState state, AtmosTopology topo, double x, double z, long tick) {
        double vx = 0, vz = 0;
        for (int j = 0; j < state.perturbations.size(); j++) {
            Perturbation p = state.perturbations.get(j);
            if (p.kind != Perturbation.Kind.WIND) continue;
            double f = windFactor(p, tick);
            if (f <= 0) continue;
            double w = weightAt(topo, p, x, z, clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M));
            if (w <= 0) continue;
            double speed = p.parameters.length > P_WIND_SPEED ? p.parameters[P_WIND_SPEED] : 0.0;
            double to = p.parameters.length > P_WIND_TOWARD ? p.parameters[P_WIND_TOWARD] : 0.0;
            if (!Double.isFinite(speed) || !Double.isFinite(to)) continue;
            double a = speed * f * w;
            vx += a * StrictMath.cos(to);
            vz += a * StrictMath.sin(to);
        }
        return vx == 0 && vz == 0 ? CALM : new AtmosMath.Vec2(finiteOr(vx, 0.0), finiteOr(vz, 0.0));
    }

    private static boolean requestsPrecipitation(Perturbation p) {
        return p.kind == Perturbation.Kind.RAIN || p.kind == Perturbation.Kind.FREEZING_RAIN
                || p.kind == Perturbation.Kind.BLIZZARD;
    }

    /** A newer clear fades older precipitation forcing only inside its moving footprint. The existing
     * water and storm cells still rain out through the usual physics. No command is deleted. */
    private static double remainingForcing(AtmosState state, AtmosTopology topo, Perturbation wet,
                                           double x, double z, long tick) {
        double keep = 1;
        for (int j = 0; j < state.perturbations.size(); j++) {
            Perturbation clear = state.perturbations.get(j);
            if (clear == null || clear.kind != Perturbation.Kind.CLEAR || !earlier(wet, clear)) continue;
            double strength = ramp(clear, tick);
            if (strength <= 0) continue;
            double radius = clamp(clear.radius, RADIUS_MIN_M, RADIUS_MAX_M);
            keep = Math.min(keep, 1 - strength * weightAt(topo, clear, x, z, radius));
        }
        return keep;
    }

    /** Extra condensation is confined to the moving cores of an active storm, never the whole command footprint.
     * Match the ordinary spawn ids only. A rare collision keeps the existing unboosted rate. */
    static double stormFeed(AtmosState state, long seed, AtmosTopology topo, ConvectiveCell cell, long tick) {
        if (cell.kind != ConvectiveCell.Kind.COMMANDED) return 0;
        for (Perturbation p : state.perturbations) {
            if (p.kind != Perturbation.Kind.STORM || state.step < p.applyStep || state.step >= p.endStep) continue;
            int count = 1 + (int) Math.round(2 * clamp(finiteOr(p.intensity, 0), 0, INTENSITY_MAX));
            for (int index = 0; index < count; index++) {
                if (cell.id != AtmosMath.mixId(seed, STREAM, p.id, index)) continue;
                return ramp(p, tick) * Math.min(1, p.intensity) * weightAt(topo, p, cell.x, cell.z, clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M))
                        * remainingForcing(state, topo, p, cell.x, cell.z, tick);
            }
        }
        return 0;
    }

    /** A requested shower can release available water even if the local natural band stays closed. */
    static double rainBandAt(AtmosState state, AtmosTopology topo, double x, double z, long tick) {
        double band = 0;
        for (int j = 0; j < state.perturbations.size(); j++) {
            Perturbation p = state.perturbations.get(j);
            if (p == null || !requestsPrecipitation(p)) continue;
            double r = ramp(p, tick) * clamp(finiteOr(p.intensity, 0), 0, 1);
            if (r <= 0) continue;
            double radius = clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M);
            double weight = weightAt(topo, p, x, z, radius);
            if (weight > 0) band = Math.max(band, r * weight * remainingForcing(state, topo, p, x, z, tick));
        }
        return band;
    }

    /**
     * The lift of the perturbations at a block position and tick, m/s: the {@code Σ_pert w_pert} of 2.4. Only a RAIN command
     * with {@code here} lifts ({@code w += 0.3i}, 6.1): {@code 0.3·i·ramp·edgeWeight(d/R)} from its current centre; zero
     * when there is none. The stepper adds it to the forced lift before the soft limit {@code 3·tanh(w/3)}.
     */
    public static double liftAt(AtmosState state, AtmosTopology topo, double x, double z, long tick) {
        double w = 0;
        for (Perturbation p : state.perturbations) {
            if (p == null || p.kind != Perturbation.Kind.RAIN) continue;
            if (!(p.parameters.length > P_HERE && p.parameters[P_HERE] > 0.5)) continue;
            double r = ramp(p, tick);
            if (r <= 0) continue;
            double e = weightAt(topo, p, x, z, clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M));
            if (e <= 0) continue;
            w += RAIN_LIFT_PER_I * clamp(finiteOr(p.intensity, 0.0), 0.0, INTENSITY_MAX) * r * e
                    * remainingForcing(state, topo, p, x, z, tick);
        }
        return finiteOr(w, 0.0);
    }

    /**
     * The commanded floors of state {@code state.step} by cell id (6.1, T19): for every HAIL, THUNDERSNOW or SANDSTORM
     * perturbation active at the step ({@code applyStep <= k < endStep}), the cell it spawned keeps the updraft that gives
     * the requested hail, the thundersnow's {@link #THUNDERSNOW_W}, or the haboob's outflow ({@code 20 + 10i} m/s over
     * {@link #HABOOB_RING_M}). The cell is found by the ids {@link #spawn} derives from the perturbation's id (the first of
     * {@code mixId(seed, STREAM, id, 0)}, then the ids past a taken one, that a cell of the state holds). A command whose cell
     * was refused or has gone holds nothing. No state field is added, so the codec is unchanged.
     */
    public static java.util.Map<Long, AtmosCells.Hold> holds(AtmosState state, long seed) {
        return holds(state, seed, null, 0);
    }

    /** The stepper applies a newer clear at the moving cell, which can drift away from its command centre. */
    static java.util.Map<Long, AtmosCells.Hold> holds(AtmosState state, long seed, AtmosTopology topo, long tick) {
        java.util.Map<Long, AtmosCells.Hold> out = new java.util.HashMap<>();
        long k = state.step;
        for (Perturbation p : state.perturbations) {
            if (p == null || k < p.applyStep || k >= p.endStep) continue;
            AtmosCells.Hold hold = switch (p.kind) {
                case HAIL -> new AtmosCells.Hold(0, p.parameters.length > P_HAIL_MM
                        ? finiteOr(p.parameters[P_HAIL_MM], DEFAULT_HAIL_MM) : DEFAULT_HAIL_MM, 0, 0);
                case THUNDERSNOW -> new AtmosCells.Hold(THUNDERSNOW_W, 0, 0, 0);
                case SANDSTORM -> new AtmosCells.Hold(0, 0, HABOOB_BASE_MPS + HABOOB_PER_I * p.intensity, HABOOB_RING_M);
                default -> null;
            };
            if (hold == null) continue;
            ConvectiveCell cell = spawnedCell(state, seed, p.id);
            if (cell == null || cell.id == 0) continue;
            if (topo != null && (p.kind == Perturbation.Kind.HAIL || p.kind == Perturbation.Kind.THUNDERSNOW)) {
                double keep = remainingForcing(state, topo, p, cell.x, cell.z, tick);
                if (keep <= 0) continue;
                if (keep < 1) hold = new AtmosCells.Hold(hold.w() * keep, hold.hailMm() * keep, 0, 0);
            }
            out.put(cell.id, hold);
        }
        return out;
    }

    /** Tries of the id sequence {@link #freshId} walks, when looking a command's cell up again. */
    private static final int SPAWN_ID_TRIES = 8;

    /** The id of the first cell of the state that {@link #freshId} could have given the command's object 0; 0 when none. */
    static long spawnedCellId(AtmosState s, long seed, long key) {
        ConvectiveCell cell = spawnedCell(s, seed, key);
        return cell == null ? 0 : cell.id;
    }

    private static ConvectiveCell spawnedCell(AtmosState s, long seed, long key) {
        long idx = 0;
        for (int t = 0; t < SPAWN_ID_TRIES; t++, idx += 1_000_003L) {
            long id = AtmosMath.mixId(seed, STREAM, key, idx);
            for (ConvectiveCell c : s.cells) {
                if (c != null && c.id == id) return c;
            }
        }
        return null;
    }

    /**
     * The hail updraft that gives a requested diameter at a surface temperature and humidity: the inverse of
     * {@link AtmosCells#hail}, which rises with the updraft. Solved by bisection over [{@link AtmosCells#HAIL_W}, 100] m/s;
     * a request beyond that range gives the nearer end.
     */
    public static double solveHailUpdraft(double requestedMm, double ts, double rh) {
        double req = finiteOr(requestedMm, DEFAULT_HAIL_MM);
        double lo = AtmosCells.HAIL_W, hi = 100.0;
        if (AtmosCells.hail(lo, ts, rh) >= req) return lo;
        if (AtmosCells.hail(hi, ts, rh) < req) return hi;
        for (int it = 0; it < 60; it++) {
            double mid = 0.5 * (lo + hi);
            if (AtmosCells.hail(mid, ts, rh) < req) lo = mid; else hi = mid;
        }
        return 0.5 * (lo + hi);
    }

    // ---- the step ------------------------------------------------------------------------------------------------

    /**
     * Step 9 of 2 on {@code state} (state {@code k}, {@code k = state.step}), in this order: expire the perturbations a day
     * past their end; add {@code in.newPerturbations()} (duplicates refused, the oldest removed past {@link #CAP}) and spawn
     * their objects; apply each active perturbation's grid tendencies and the CLEAR dissipation of the cells; move each
     * active centre with {@code V_steer} there. {@code steerX} and {@code steerZ} are the step's diagnosed {@code V_steer} per
     * atmos cell (m/s). Only displacement and travel estimates use {@code in.motionScale()}. The state's {@code step}
     * is not changed here: the stepper advances it.
     *
     * @throws IllegalArgumentException when the state, statics or topology are laid over different grids, the steering arrays
     *                                  are too short, or the step input is for another step
     */
    public static Report apply(AtmosState state, AtmosStatics statics, AtmosTopology topo, StepInput in, double[] steerX,
                               double[] steerZ, long seed) {
        return apply(state, statics, topo, in, steerX, steerZ, seed, null);
    }

    static Report apply(AtmosState state, AtmosStatics statics, AtmosTopology topo, StepInput in, double[] steerX,
                        double[] steerZ, long seed, AtmosDiagnostics sky) {
        return apply(state, statics, topo, in, steerX, steerZ, seed, sky, SeasonCalendar.identity());
    }

    static Report apply(AtmosState state, AtmosStatics statics, AtmosTopology topo, StepInput in, double[] steerX,
                        double[] steerZ, long seed, AtmosDiagnostics sky, SeasonCalendar calendar) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(statics, "statics");
        Objects.requireNonNull(topo, "topology");
        Objects.requireNonNull(in, "input");
        int n = state.count();
        if (statics.count() != n || topo.grid().count() != n) {
            throw new IllegalArgumentException("state is laid over another grid");
        }
        if (steerX == null || steerZ == null || steerX.length < n || steerZ.length < n) {
            throw new IllegalArgumentException("steering arrays are too short");
        }
        if (in.step() != state.step) throw new IllegalArgumentException("step input is for another step");

        Report r = new Report();
        long k = state.step;
        int span = in.span();
        long startTick = k * AtmosState.STEP_TICKS;

        // Expiry: dropped once the footprint's day after the end has passed.
        for (Iterator<Perturbation> it = state.perturbations.iterator(); it.hasNext(); ) {
            Perturbation p = it.next();
            if (k >= p.endStep + DAY_STEPS) {
                it.remove();
                r.expired++;
            }
        }

        // Additions: sanitised copies, duplicates refused, the cap held by removing the oldest.
        List<Perturbation> fresh = new ArrayList<>();
        for (Perturbation raw : in.newPerturbations()) {
            Perturbation p = sanitize(raw, r);
            if (findId(state.perturbations, p.id) != null) {
                r.refusedDuplicate++;
                continue;
            }
            // Local commands can arrive on any copy of a wrapped map. A newborn
            // low reads latitude for poleward drift before its first move wraps it.
            if (topo.wrapped() && !topo.onMap(p.x, p.z)) moveCentre(p, topo.wrap(p.x, p.z));
            state.perturbations.add(p);
            fresh.add(p);
        }
        while (state.perturbations.size() > CAP) {
            Perturbation old = oldest(state.perturbations);
            state.perturbations.remove(old);
            fresh.remove(old);
            r.evicted++;
        }
        long endTick = (k + span / AtmosState.STEP_TICKS) * (long) AtmosState.STEP_TICKS;
        int cellsBefore = state.cells.size(), vorticesBefore = state.tornadoes.size();
        for (Perturbation p : fresh) {
            spawn(state, topo, p, steerX, steerZ, seed, endTick, in.motionScale(), r);
        }
        if (sky != null && state.cells.size() > cellsBefore) {
            // Only fresh command births are appended here. Sorting loses that boundary.
            RegionalStorms.commandHeights(statics, sky, state, cellsBefore, vorticesBefore);
        }
        state.sortById();

        // All overlapping tendencies use the same centres before drift, regardless of command id.
        for (Perturbation p : state.perturbations) {
            int active = activeTicks(p, startTick, span);
            if (active == 0) continue;
            long mid = Math.max(startTick, p.applyStep * AtmosState.STEP_TICKS) + active / 2;
            double rampNow = ramp(p, mid);
            if (p.kind == Perturbation.Kind.CLEAR && rampNow > 0) {
                r.dissipated += dissipate(state, topo, p);
            }
            if (rampNow > 0 && hasGridTendency(p.kind)) {
                tend(state, statics, topo, p, rampNow, active, mid, in.sunTick(), calendar.seasonTick(mid), r);
            }
        }
        for (Perturbation p : state.perturbations) {
            int active = activeTicks(p, startTick, span);
            if (active > 0) drift(p, topo, steerX, steerZ, active, in.motionScale());
        }
        state.sortById();
        return r;
    }

    // ---- spawning ------------------------------------------------------------------------------------------------

    /**
     * The objects of a newly added perturbation. Upwind kinds compute the upwind unit vector at the command point first,
     * then move the centre to the anchor; the cells of a storm line up across that wind.
     */
    private static void spawn(AtmosState s, AtmosTopology topo, Perturbation p, double[] steerX,
                              double[] steerZ, long seed, long endTick, double motionScale, Report r) {
        boolean here = p.parameters.length > P_HERE && p.parameters[P_HERE] > 0.5;
        double i = p.intensity;
        double[] up = upwind(p.x, p.z, topo, steerX, steerZ);
        switch (p.kind) {
            case STORM -> {
                double[] anchor = anchor(p.x, p.z, up, topo, UPWIND_CELL_M, here);
                moveCentre(p, anchor);
                int count = 1 + (int) Math.round(2.0 * i);
                for (int c = 0; c < count; c++) {
                    double[] pos = crosswind(anchor, up, topo, (c - (count - 1) / 2.0) * CELL_SPACING_M);
                    ConvectiveCell cell = commandedCell(s, topo, seed, p, pos, steerX, steerZ, c, r);
                    if (cell != null) {
                        cell.kind = ConvectiveCell.Kind.COMMANDED;
                        cell.stage = ConvectiveCell.Stage.TOWERING;
                        cell.age = Math.round(BIRTH_AGE_FRACTION * cell.life);
                    }
                }
            }
            case THUNDERSNOW -> {
                double[] anchor = anchor(p.x, p.z, up, topo, UPWIND_CELL_M, here);
                moveCentre(p, anchor);
                ConvectiveCell cell = commandedCell(s, topo, seed, p, anchor, steerX, steerZ, 0, r);
                if (cell != null) {
                    cell.kind = ConvectiveCell.Kind.SNOW_SQUALL;
                    cell.w = THUNDERSNOW_W;
                }
            }
            case HAIL -> {
                double[] anchor = anchor(p.x, p.z, up, topo, UPWIND_CELL_M, here);
                moveCentre(p, anchor);
                double req = p.parameters.length > P_HAIL_MM ? p.parameters[P_HAIL_MM] : DEFAULT_HAIL_MM;
                double ts = sampleFloat(s.ts, topo, anchor[0], anchor[1], 15.0);
                ConvectiveCell cell = commandedCell(s, topo, seed, p, anchor, steerX, steerZ, 0, r);
                if (cell != null) {
                    cell.kind = ConvectiveCell.Kind.SUPERCELL;
                    cell.w = solveHailUpdraft(req, ts, 0.8);
                    cell.life = Math.round(cell.life * 2.5);
                }
            }
            case SANDSTORM -> {
                double[] anchor = anchor(p.x, p.z, up, topo, UPWIND_CELL_M, here);
                moveCentre(p, anchor);
                ConvectiveCell cell = commandedCell(s, topo, seed, p, anchor, steerX, steerZ, 0, r);
                if (cell != null) {
                    cell.kind = ConvectiveCell.Kind.COMMANDED;
                    cell.w = 0.0;
                    cell.ringStrength = HABOOB_BASE_MPS + HABOOB_PER_I * i;
                    cell.ro = HABOOB_RING_M;
                }
            }
            case RAIN -> {
                double[] anchor = anchor(p.x, p.z, up, topo, UPWIND_LOW_M, here);
                moveCentre(p, anchor);
                system(s, topo, seed, p, anchor, SynopticSystem.Sign.LOW, LOW_RM_M, -(RAIN_DP_BASE + RAIN_DP_PER_I * i), r);
            }
            case BLIZZARD -> {
                double[] anchor = anchor(p.x, p.z, up, topo, UPWIND_LOW_M, here);
                moveCentre(p, anchor);
                system(s, topo, seed, p, anchor, SynopticSystem.Sign.LOW, LOW_RM_M, -BLIZZARD_DP_PER_I * i, r);
            }
            case CLEAR -> system(s, topo, seed, p, new double[] {p.x, p.z}, SynopticSystem.Sign.HIGH, HIGH_RM_M, CLEAR_DP, r);
            case FREEZING_RAIN, WIND -> {
                // No objects: freezing rain is upper-air warming (a tendency) and wind is a term of the wind field.
            }
            case TROPICAL_CYCLONE, TORNADO, WATERSPOUT -> {
                if (!spawnVortex(s, topo, p, steerX, steerZ, seed, endTick, up, here, motionScale, r)) return;
            }
        }
        r.spawned++;
    }

    // ---- severe vortices (SV-12) -------------------------------------------------------------------------------------

    /** The mid 1-minute wind of hurricane category {@code cat} (clamped to 1..5), m/s. */
    public static double categoryMid(int cat) {
        return CATEGORY_MID[Math.max(1, Math.min(5, cat)) - 1];
    }

    /** The mid 3-second gust of tornado rating {@code ef} (clamped to 0..5), m/s. */
    public static double efMid(int ef) {
        return EF_MID[Math.max(0, Math.min(5, ef))];
    }

    /** The level (category or rating) a commanded perturbation carries, clamped to {@code lo..hi}. */
    static int levelOf(Perturbation p, int lo, int hi, int fallback) {
        double v = p.parameters.length > P_LEVEL ? p.parameters[P_LEVEL] : fallback;
        return Math.max(lo, Math.min(hi, (int) Math.round(v)));
    }

    /**
     * The {@code Vpot} a commanded hurricane is held to (SV-12): the mid wind of the category its command named, for the
     * cyclone's first {@link #COMMANDED_TC_TICKS} ticks, found through the journal entry the cyclone's {@code parentId}
     * points at. Any other cyclone (and a commanded one whose entry was evicted or whose first 60,000 ticks are over) keeps
     * {@code natural}, so with no commanded cyclone alive every step is unchanged.
     */
    static double commandedVpot(AtmosState s, TropicalCyclone c, double natural) {
        if (!c.commanded || c.age >= COMMANDED_TC_TICKS) return natural;
        for (Perturbation p : s.perturbations) {
            if (p.id == c.parentId && p.kind == Perturbation.Kind.TROPICAL_CYCLONE) return categoryMid(levelOf(p, 1, 5, 3));
        }
        return natural;
    }

    /** A hashed id unused by any cell, system, cyclone or tornado; {@code index} spreads the ids of one command. */
    private static long freshVortexId(AtmosState s, long seed, long key, int index) {
        long idx = 100L + index;
        while (true) {
            long id = AtmosMath.mixId(seed, STREAM, key, idx);
            if (id != 0 && !takenById(s, id) && !takenByVortex(s, id)) return id;
            idx += 1_000_003L;
        }
    }

    private static boolean takenByVortex(AtmosState s, long id) {
        for (TropicalCyclone c : s.cyclones) if (c.id == id) return true;
        for (Tornado t : s.tornadoes) if (t.id == id) return true;
        return false;
    }

    /** The steering wind at a point, m/s {x, z}. */
    private static double[] steerAt(AtmosTopology topo, double[] steerX, double[] steerZ, double x, double z) {
        return new double[] {sampleDouble(steerX, topo, x, z), sampleDouble(steerZ, topo, x, z)};
    }

    /**
     * Spawns the objects of a commanded hurricane, tornado or waterspout into the work state, at the END of the step being
     * computed (the vortex stepping of this step has already run, so a newborn has age 0 and {@code birthTick = endTick}, as
     * a natural one). False when nothing was made: the vortex slot is off, a cap is full, or a cell cannot be placed.
     */
    private static boolean spawnVortex(AtmosState s, AtmosTopology topo, Perturbation p, double[] steerX, double[] steerZ,
                                       long seed, long endTick, double[] up, boolean here, double motionScale, Report r) {
        if (!VortexParams.enabled()) return refuseVortex(p, r);
        boolean exact = p.parameters.length > P_EXACT && p.parameters[P_EXACT] > 0.5;
        switch (p.kind) {
            case TROPICAL_CYCLONE -> {
                if (s.cyclones.size() >= VortexParams.CYCLONE_CAP) return refuseVortex(p, r);
                double[] anchor = exact ? topo.wrap(p.x, p.z)
                        : anchor(p.x, p.z, up, topo, here ? UPWIND_TC_HERE_M : UPWIND_TC_M, false);
                moveCentre(p, anchor);
                TropicalCyclone c = AtmosTropical.born(freshVortexId(s, seed, p.id, 0), p.id, anchor[0], anchor[1]);
                c.commanded = true;
                c.vmax = TC_START_VMAX;
                c.stage = TropicalCyclone.Stage.DEPRESSION;
                c.rmw = HollandProfile.rmwFor(c.vmax, c.sizeFactor);
                c.b = HollandProfile.shapeB(c.vmax, AtmosTropical.shapeSpread(c.id));
                double[] steer = steerAt(topo, steerX, steerZ, anchor[0], anchor[1]);
                double[] v = AtmosTropical.clampSpeed(steer[0], steer[1], -up[0], -up[1]);
                c.vx = v[0];
                c.vz = v[1];
                s.cyclones.add(c);
                r.vortexSpawned++;
                return true;
            }
            case TORNADO -> {
                return spawnTornado(s, topo, p, steerX, steerZ, seed, endTick, up, here, exact, motionScale, r);
            }
            default -> {
                return spawnWaterspout(s, topo, p, steerX, steerZ, seed, endTick, r);
            }
        }
    }

    /**
     * A commanded supercell with a tornado already touched down (age fraction {@link #COMMANDED_TOUCHDOWN_A}). The tornado's
     * wind peak is the rating's mid value; the cell's own tornado draws are marked made so the natural path adds no second
     * tornado. Without {@code here} the cell is 6 km upwind of the command point (or exactly there); with {@code here} the
     * tornado stands {@link #TORNADO_HERE_M} upwind of the player, on the track of the steering wind through the player. The
     * lifetime estimate uses the initial travel speed, floored at 3 m/s to bound the lifetime in slow or calm weather.
     */
    private static boolean spawnTornado(AtmosState s, AtmosTopology topo, Perturbation p, double[] steerX, double[] steerZ,
                                        long seed, long endTick, double[] up, boolean here, boolean exact,
                                        double motionScale, Report r) {
        if (s.tornadoes.size() >= VortexParams.TORNADO_CAP || AtmosCells.liveCount(s) >= AtmosCells.cap(topo.grid())) {
            return refuseVortex(p, r);
        }
        int ef = levelOf(p, 0, 5, 2);
        double distance = here ? TORNADO_HERE_M : UPWIND_CELL_M;
        double[] target; // where the tornado stands at birth
        double[] cellAt;
        double rBirth = AtmosCells.R_BIRTH;
        if (here) {
            target = topo.wrap(p.x + up[0] * TORNADO_HERE_M, p.z + up[1] * TORNADO_HERE_M);
            double[] sv = steerAt(topo, steerX, steerZ, target[0], target[1]);
            double[] off = AtmosTornadoes.placement(0, 0, rBirth, sv[0], sv[1], topo.north(target[0], target[1]), false);
            cellAt = topo.wrap(target[0] - off[0], target[1] - off[1]);
        } else {
            cellAt = exact ? topo.wrap(p.x, p.z) : anchor(p.x, p.z, up, topo, UPWIND_CELL_M, false);
            double[] sv = steerAt(topo, steerX, steerZ, cellAt[0], cellAt[1]);
            double[] off = AtmosTornadoes.placement(0, 0, rBirth, sv[0], sv[1], topo.north(cellAt[0], cellAt[1]), false);
            target = topo.wrap(cellAt[0] + off[0], cellAt[1] + off[1]);
        }
        moveCentre(p, here ? target : cellAt);
        ConvectiveCell cell = commandedCell(s, topo, seed, p, cellAt, steerX, steerZ, 0, r);
        if (cell == null) {
            r.refusedVortices++;
            return false;
        }
        double ts = sampleFloat(s.ts, topo, cellAt[0], cellAt[1], 15.0);
        cell.kind = ConvectiveCell.Kind.SUPERCELL;
        cell.w = solveHailUpdraft(DEFAULT_HAIL_MM, ts, 0.8);
        cell.leftMover = false;
        cell.tornadoBits = ConvectiveCell.TOR_SUPER_DRAWN | ConvectiveCell.TOR_TORNADIC | ConvectiveCell.TOR_FIRST
                | ConvectiveCell.TOR_SECOND;
        double travelSpeed = StrictMath.hypot(cell.vx, cell.vz) * motionScale;
        long life = here ? hereTornadoLife(travelSpeed)
                : Math.max(3_600L, matureLife(travelTicks(distance, travelSpeed) + TORNADO_PASS_FAR_TICKS));
        Tornado t = AtmosTornadoes.bornCommanded(seed, freshVortexId(s, seed, p.id, 1), cell.id, Tornado.Kind.TORNADO,
                target[0], target[1], cell.vx, cell.vz, cell.baseY, endTick, efMid(ef), life);
        t.overWater = false;
        s.tornadoes.add(t);
        keepParentAlive(cell, t.life);
        r.vortexSpawned++;
        return true;
    }

    /** Ticks to cover {@code distance} blocks at {@code speedMps} (never slower than the minimum travel rate). */
    private static long travelTicks(double distance, double speedMps) {
        return Math.round(distance / Math.max(MIN_TRAVEL_BLOCKS_PER_TICK, speedMps / 20.0));
    }

    /**
     * Minimum life in ticks for {@code /weather tornado here}. The caller supplies the travel speed in m/s,
     * including the weather motion scale. The natural draw may give the tornado a longer life.
     */
    public static long hereTornadoLife(double speedMps) {
        return Math.max(TORNADO_HERE_MIN_LIFE, matureLife(travelTicks(TORNADO_HERE_M, speedMps) + TORNADO_PASS_NEAR_TICKS));
    }

    /** Estimated descent time in seconds at the given travel speed, including the weather motion scale. */
    public static double hereDescentSeconds(double speedMps) {
        return AtmosTornadoes.FORMING_END * hereTornadoLife(speedMps) / 20.0;
    }

    /**
     * The shortest life of a tornado that is still MATURE {@code needTicks} after its birth: the ROPE (the last
     * {@code max(600, life / 4)} ticks) must not start before then.
     */
    static long matureLife(long needTicks) {
        long short1 = needTicks + AtmosTornadoes.ROPE_MIN_TORNADO;
        if (short1 < 2_400L) return short1;
        return (long) Math.ceil(needTicks / TORNADO_MATURE_SHARE);
    }

    /**
     * A commanded vortex refused before any object was made (vortex switch off, vortex cap or cell cap full): counted, and its
     * id reported like a cap-refused cell (LW-4 {@link Report#refusedIds}) so the command path tells the operator. Always false.
     */
    private static boolean refuseVortex(Perturbation p, Report r) {
        r.refusedVortices++;
        r.refusedIds.add(p.id);
        return false;
    }

    /** A commanded waterspout at the command point (the server thread found the water) under a cell that lives as long. */
    private static boolean spawnWaterspout(AtmosState s, AtmosTopology topo, Perturbation p, double[] steerX, double[] steerZ,
                                           long seed, long endTick, Report r) {
        if (s.tornadoes.size() >= VortexParams.TORNADO_CAP || AtmosCells.liveCount(s) >= AtmosCells.cap(topo.grid())) {
            return refuseVortex(p, r);
        }
        double[] at = topo.wrap(p.x, p.z);
        moveCentre(p, at);
        ConvectiveCell cell = commandedCell(s, topo, seed, p, at, steerX, steerZ, 0, r);
        if (cell == null) {
            r.refusedVortices++;
            return false;
        }
        cell.kind = ConvectiveCell.Kind.COMMANDED;
        cell.tornadoBits = ConvectiveCell.TOR_SPOUT_DRAWN;
        Tornado t = AtmosTornadoes.bornCommanded(seed, freshVortexId(s, seed, p.id, 1), cell.id, Tornado.Kind.WATERSPOUT,
                at[0], at[1], cell.vx, cell.vz, cell.baseY, endTick, 0.5 * (AtmosTornadoes.WS_V_MIN + AtmosTornadoes.WS_V_MAX), 0);
        t.overWater = true;
        s.tornadoes.add(t);
        keepParentAlive(cell, t.life);
        r.vortexSpawned++;
        return true;
    }

    /**
     * Sets a commanded parent cell to the touchdown age fraction and gives it a life long enough that it is still short of
     * DISSIPATING (age fraction {@link #DISSIPATING_AGE_FRACTION}) when the tornado of {@code tornadoLife} ticks ropes out.
     */
    private static void keepParentAlive(ConvectiveCell cell, long tornadoLife) {
        long need = Math.round(tornadoLife / (DISSIPATING_AGE_FRACTION - COMMANDED_TOUCHDOWN_A - 0.02));
        cell.life = Math.max(cell.life, need);
        cell.age = Math.round(COMMANDED_TOUCHDOWN_A * cell.life);
        cell.stage = ConvectiveCell.Stage.MATURE;
    }

    private static void moveCentre(Perturbation p, double[] to) {
        p.x = to[0];
        p.z = to[1];
    }

    /** A commanded cell (the T12 constructor) at a point; null when the cell cap refuses it. Its velocity is V_steer there. */
    private static ConvectiveCell commandedCell(AtmosState s, AtmosTopology topo, long seed, Perturbation p, double[] pos,
                                                double[] steerX, double[] steerZ, int index, Report r) {
        // The cells that hold a place under the cap (T29a: a dry remnant, fading after its death, does not).
        if (AtmosCells.liveCount(s) >= AtmosCells.cap(topo.grid())) {
            r.refusedCells++;
            r.refusedIds.add(p.id);
            return null;
        }
        long id = freshId(s, seed, p.id, index);
        double vx = sampleDouble(steerX, topo, pos[0], pos[1]);
        double vz = sampleDouble(steerZ, topo, pos[0], pos[1]);
        double ts = sampleFloat(s.ts, topo, pos[0], pos[1], 15.0);
        ConvectiveCell cell = AtmosCells.newCell(seed, id, pos[0], pos[1], COMMANDED_CAPE, ts, vx, vz);
        s.cells.add(cell);
        r.cellsSpawned++;
        return cell;
    }

    /** A synoptic system (the T11 constructor) with the command's core radius and depth; refused at the system cap. */
    private static void system(AtmosState s, AtmosTopology topo, long seed, Perturbation p, double[] pos,
                               SynopticSystem.Sign sign, double rm, double dp, Report r) {
        if (s.systems.size() >= AtmosSystems.cap(topo)) {
            r.refusedSystems++;
            r.refusedIds.add(p.id);
            return;
        }
        long id = freshId(s, seed, p.id, 0);
        SynopticSystem sys = AtmosSystems.newborn(id, sign, pos[0], pos[1]);
        sys.coreRadius = rm;
        sys.dpPeak = dp;
        sys.dpLatent = 0.0;
        s.systems.add(sys);
        r.systemsSpawned++;
    }

    /** A hashed id unused by any object of the state; {@code index} advances past taken ids. */
    private static long freshId(AtmosState s, long seed, long key, int index) {
        long idx = index;
        while (true) {
            long id = AtmosMath.mixId(seed, STREAM, key, idx);
            if (!takenById(s, id)) return id;
            idx += 1_000_003L;
        }
    }

    private static boolean takenById(AtmosState s, long id) {
        for (ConvectiveCell c : s.cells) if (c.id == id) return true;
        for (SynopticSystem q : s.systems) if (q.id == id) return true;
        return false;
    }

    /** The unit vector upwind of a point: opposite to the steering wind there, west when it is calm. */
    static double[] upwind(double x, double z, AtmosTopology topo, double[] steerX, double[] steerZ) {
        double vx = sampleDouble(steerX, topo, x, z);
        double vz = sampleDouble(steerZ, topo, x, z);
        double sp = StrictMath.hypot(vx, vz);
        if (!(sp >= CALM_MPS)) return new double[] {-1.0, 0.0};
        return new double[] {-vx / sp, -vz / sp};
    }

    /** The anchor of an upwind command: {@code distance} upwind of the command point, or the point itself with {@code here}. */
    private static double[] anchor(double x, double z, double[] up, AtmosTopology topo, double distance, boolean here) {
        if (here) return new double[] {x, z};
        return topo.wrap(x + up[0] * distance, z + up[1] * distance);
    }

    /** A point across the wind from an anchor, {@code offset} blocks along the crosswind unit vector. */
    private static double[] crosswind(double[] anchor, double[] up, AtmosTopology topo, double offset) {
        double cx = -up[1], cz = up[0];
        return topo.wrap(anchor[0] + cx * offset, anchor[1] + cz * offset);
    }

    // ---- tendencies and drift ------------------------------------------------------------------------------------

    private static boolean hasGridTendency(Perturbation.Kind kind) {
        return switch (kind) {
            case STORM, RAIN, CLEAR, BLIZZARD, THUNDERSNOW, FREEZING_RAIN -> true;
            default -> false;
        };
    }

    /**
     * The grid tendencies of one perturbation in one step, for every atmos cell inside its radius, scaled by the ramp and the
     * soft-edge weight {@code f}. Each anomaly is driven toward its commanded value (the cell's climatology plus the offset, or
     * a vapour target) at the fast rate {@code alpha = span·f/ANOMALY_TAU_TICKS}, so a command reaches its size inside its
     * ramp and holds it for the rest of its window. Cloud keeps the rates of 6.1. Freezing rain warms only the air aloft and
     * leaves the surface alone. Ts is never changed by a kind that does not name it.
     */
    private static void tend(AtmosState s, AtmosStatics st, AtmosTopology topo, Perturbation p, double ramp, int span,
                             long tick, long sunTick, long seasonTick, Report r) {
        int n = s.count();
        double radius = clamp(p.radius, RADIUS_MIN_M, RADIUS_MAX_M);
        double i = p.intensity;
        boolean here = p.parameters.length > P_HERE && p.parameters[P_HERE] > 0.5;
        AtmosGrid grid = topo.grid();
        for (int c = 0; c < n; c++) {
            double w = weightAt(topo, p, topo.blockX(grid.x(c)), topo.blockZ(grid.z(c)), radius);
            if (w <= 0) continue;
            double f = ramp * w;
            // Fade storm moisture and cooling under a newer clear without giving
            // storms or thundersnow the rain command's direct release band.
            if (requestsPrecipitation(p) || p.kind == Perturbation.Kind.STORM || p.kind == Perturbation.Kind.THUNDERSNOW) {
                f *= remainingForcing(s, topo, p, topo.blockX(grid.x(c)), topo.blockZ(grid.z(c)), tick);
                if (f <= 0) continue;
            }
            float ts = s.ts[c], ta = s.ta[c], q = s.q[c], cloud = s.c[c];
            if (!(Float.isFinite(ts) && Float.isFinite(ta) && Float.isFinite(q) && Float.isFinite(cloud))) {
                r.invalid++;
                continue;
            }
            double land = clamp(st.landFrac(c), 0.0, 1.0);
            double tDay = AtmosClimatology.tDay(st.tModel(c), st.latC(c), seasonTick);
            double tclim = AtmosClimatology.tclimS(tDay, land, 0.0, sunTick);
            double taClim = AtmosClimatology.taClim(tDay);
            double qclim = AtmosClimatology.qClim(st.moisture(c), tclim);
            double qs = AtmosMath.qs(ts);
            double alpha = span * f / ANOMALY_TAU_TICKS;
            switch (p.kind) {
                case STORM -> {
                    approach(s.ta, c, taClim - STORM_COLD_PER_I * i, alpha);
                    raiseTo(s.q, c, Q_STORM * qclim, alpha);
                }
                case RAIN -> {
                    raiseTo(s.q, c, Q_RAIN * qs, alpha);
                    if (here) approach(s.c, c, RAIN_C_PER_I * i, span * f / TAU_C_RAIN_TICKS);
                }
                case CLEAR -> {
                    lowerTo(s.q, c, Q_CLEAR * qs, span * f / TAU_C_CLEAR_TICKS);
                    approach(s.c, c, 0.0, span * f / TAU_C_CLEAR_TICKS);
                }
                case BLIZZARD -> {
                    double cold = BLIZZARD_MAX_COLD * clamp(i, 0.0, 1.0);
                    approach(s.ts, c, tclim - cold, alpha);
                    approach(s.ta, c, taClim - cold, alpha);
                    raiseTo(s.q, c, Q_BLIZZARD * qs, alpha);
                }
                case THUNDERSNOW -> approach(s.ts, c, tclim - THUNDERSNOW_COLD, alpha);
                case FREEZING_RAIN -> {
                    approach(s.ta, c, taClim + FREEZING_RAIN_TA, alpha);
                    raiseTo(s.q, c, Q_RAIN * qs, alpha);
                    if (here) approach(s.c, c, RAIN_C_PER_I * i, span * f / TAU_C_RAIN_TICKS);
                }
                default -> {
                }
            }
        }
    }

    /** Raises {@code arr[c]} toward {@code target} by {@code rate} (clamped to [0, 1]); never lowers it. */
    private static void raiseTo(float[] arr, int c, double target, double rate) {
        double x = arr[c];
        if (target > x) arr[c] = (float) (x + (target - x) * clamp(rate, 0.0, 1.0));
    }

    /** Lowers {@code arr[c]} toward {@code target} by {@code rate} (clamped to [0, 1]); never raises it. */
    private static void lowerTo(float[] arr, int c, double target, double rate) {
        double x = arr[c];
        if (target < x) arr[c] = (float) (x + (target - x) * clamp(rate, 0.0, 1.0));
    }

    /** Moves {@code arr[c]} toward {@code target} by {@code rate} (clamped to [0, 1]). */
    private static void approach(float[] arr, int c, double target, double rate) {
        double x = arr[c];
        arr[c] = (float) (x + (target - x) * clamp(rate, 0.0, 1.0));
    }

    /**
     * The CLEAR dissipation (6.1): every live cell within 10 km of the centre enters DISSIPATING. Its age is kept at or past 0.6 of
     * its life so the stage the T12 advance recomputes stays DISSIPATING while the clear is active. Returns the cells changed.
     */
    private static int dissipate(AtmosState s, AtmosTopology topo, Perturbation p) {
        int changed = 0;
        for (ConvectiveCell c : s.cells) {
            if (c.stage == ConvectiveCell.Stage.MERGED) continue;
            if (distanceWithin(topo, p, c.x, c.z, CLEAR_DISSIPATE_M) > CLEAR_DISSIPATE_M) continue;
            long floor = Math.round(DISSIPATING_AGE_FRACTION * c.life);
            if (c.stage != ConvectiveCell.Stage.DISSIPATING || c.age < floor) {
                c.stage = ConvectiveCell.Stage.DISSIPATING;
                if (c.age < floor) c.age = floor;
                changed++;
            }
        }
        return changed;
    }

    /** A catch-up step consumes four journal slots. A short command can fit entirely inside one. */
    private static int activeTicks(Perturbation p, long startTick, int span) {
        long from = Math.max(startTick, p.applyStep * AtmosState.STEP_TICKS);
        long to = Math.min(startTick + span, p.endStep * AtmosState.STEP_TICKS);
        return to > from ? (int) (to - from) : 0;
    }

    /** Move the command footprint at the same weather speed as its storm. */
    private static void drift(Perturbation p, AtmosTopology topo, double[] steerX, double[] steerZ,
                              int active, double motionScale) {
        double dt = BLOCKS_PER_TICK_PER_MPS * active * motionScale;
        double vx = sampleDouble(steerX, topo, p.x, p.z);
        double vz = sampleDouble(steerZ, topo, p.x, p.z);
        double[] w = topo.wrap(p.x + vx * dt, p.z + vz * dt);
        p.x = w[0];
        p.z = w[1];
    }

    // ---- helpers -------------------------------------------------------------------------------------------------

    private static void markWithin(Perturbation p, AtmosTopology topo, boolean[] mask, double radius) {
        AtmosGrid grid = topo.grid();
        double r = clamp(radius, RADIUS_MIN_M, RADIUS_MAX_M);
        // The controller keeps expired footprints for another day. On the plane
        // their Z offset is constant across a whole row, including wrapped rows.
        for (int row = 0; row < mask.length; row += grid.n()) {
            double z = topo.blockZ(grid.z(row));
            if (topo instanceof PlaneTopology plane && Math.abs(plane.axisDelta(p.z, z)) > r + 1) continue;
            int end = Math.min(row + grid.n(), mask.length);
            for (int c = row; c < end; c++) {
                if (distanceWithin(topo, p, topo.blockX(grid.x(c)), z, r) <= r) mask[c] = true;
            }
        }
    }

    private static Perturbation sanitize(Perturbation raw, Report r) {
        Perturbation p = raw.copy();
        if (!Double.isFinite(p.x) || !Double.isFinite(p.z)) {
            p.x = finiteOr(p.x, 0.0);
            p.z = finiteOr(p.z, 0.0);
            r.invalid++;
        }
        if (!Double.isFinite(p.intensity) || p.intensity < 0 || p.intensity > INTENSITY_MAX) {
            p.intensity = clamp(finiteOr(p.intensity, 0.0), 0.0, INTENSITY_MAX);
            r.clamped++;
        }
        if (!Double.isFinite(p.radius) || p.radius < RADIUS_MIN_M || p.radius > RADIUS_MAX_M) {
            p.radius = clamp(finiteOr(p.radius, DEFAULT_RADIUS_M), RADIUS_MIN_M, RADIUS_MAX_M);
            r.clamped++;
        }
        if (p.endStep <= p.applyStep) {
            p.endStep = p.applyStep + 1;
            r.clamped++;
        }
        for (int j = 0; j < p.parameters.length; j++) {
            if (!Double.isFinite(p.parameters[j])) {
                p.parameters[j] = 0.0;
                r.invalid++;
            }
        }
        return p;
    }

    private static Perturbation findId(List<Perturbation> list, long id) {
        for (Perturbation p : list) if (p.id == id) return p;
        return null;
    }

    // Several commands can share a scheduled step. The service assigns increasing ids in queue order.
    private static boolean earlier(Perturbation a, Perturbation b) {
        return a.applyStep < b.applyStep || (a.applyStep == b.applyStep && a.id < b.id);
    }

    private static Perturbation oldest(List<Perturbation> list) {
        Perturbation best = null;
        for (Perturbation p : list) {
            if (best == null || earlier(p, best)) best = p;
        }
        return best;
    }

    /** Bilinear sample of a per-cell double field at a block position (clamped to the edge off a bounded map). */
    private static double sampleDouble(double[] field, AtmosTopology topo, double x, double z) {
        return finiteOr(AtmosSystems.bilinear(field, topo, x, z), 0.0);
    }

    private static double sampleFloat(float[] field, AtmosTopology topo, double x, double z, double fallback) {
        double v = AtmosSystems.bilinear(field, topo, x, z);
        return Double.isFinite(v) ? v : fallback;
    }

    private static double clamp(double x, double lo, double hi) {
        return AtmosMath.clamp(x, lo, hi);
    }

    private static double finiteOr(double x, double fallback) {
        return Double.isFinite(x) ? x : fallback;
    }
}
