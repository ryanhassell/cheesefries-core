package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Noise;

/**
 * The gust ring of a mature convective cell and the placement of its daughters (ATMOSPHERE-DESIGN 2.8 items 11 and 12,
 * task T14). Pure functions over a {@link ConvectiveCell}: the stepper (T12) owns the ring's growth and decay, and the
 * sampler reads {@link #wind} and {@link #cooling} at each probe.
 *
 * <p>Geometry. The ring centre sits {@code 0.35 ro} ahead of the cell along its motion. Its radius {@code ro} grows at
 * {@link #growth} blocks per second. The gust front is a Gaussian ridge of outward wind of width 200 blocks at the ring
 * ({@code Gmax exp(-((d - ro)/200)^2)}), plus an outflow of {@code 0.4 Gmax} behind it, inside the ring. The wind is cut
 * to zero beyond {@code ro + 600} ({@link #REACH}). The temperature drop is {@code 3 + 6 coolN} degrees inside the ring
 * times the ring's {@link #presence}, ramped across 200 blocks so the front is continuous.
 *
 * <p>Life (T29a). A ring ramps in from zero ({@link #rampIn}) and, once its cell is dead, fades with τ 7,200 ticks; the
 * cell is kept as a remnant until the ring has faded, so no ring vanishes at full strength with its cell.
 *
 * <p>Conventions. {@code Gmax} is {@link ConvectiveCell#ringStrength}, which the stepper sets while the cell lives to
 * {@link #strength} times {@link #rampIn} and weakens after the cell dies; {@code coolN = clamp(cpool / 6, 0, 1)}. The motion sense used for
 * daughters is the right of the motion (the {@link AtmosMath#cw} turn) when {@code north >= 0} and the left when
 * {@code north < 0}, as the design specifies.
 *
 * <p>Imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Every transcendental call uses
 * {@link StrictMath}. Nothing here throws on a numeric value: non-finite fields read as zero, and negative radii or
 * strengths give no ring. A null cell gives zero or the origin.
 */
public final class GustRing {
    private GustRing() {}

    /** Ring growth at zero cold pool, blocks per second (2.8.11: {@code cs = 4 + 6 sqrt(coolN)}). */
    public static final double GROWTH_BASE = 4.0;

    /** Growth added at full cold pool, blocks per second. */
    public static final double GROWTH_COOL = 6.0;

    /** Ring strength {@code Gmax} at zero cold pool, m/s (2.8.11: {@code 8 + 14 coolN}). */
    public static final double STRENGTH_BASE = 8.0;

    /** Strength added at full cold pool, m/s. */
    public static final double STRENGTH_COOL = 14.0;

    /** Gaussian half-width of the gust front, blocks. */
    public static final double FRONT_WIDTH = 200.0;

    /** Share of {@code Gmax} carried by the outflow behind the ring (2.8.11: {@code 0.4 Gmax smooth(1 - d/ro)}). */
    public static final double BEHIND_SHARE = 0.4;

    /** The wind is zero beyond {@code ro + REACH} blocks. */
    public static final double REACH = 600.0;

    /** Cold drop behind the ring at zero cold pool, degrees Celsius (2.8.11). */
    public static final double COOL_BASE = 3.0;

    /** Cold drop added at full cold pool, degrees Celsius. */
    public static final double COOL_COOL = 6.0;

    /** Width of the temperature ramp across the ring, blocks: the full drop lies 100 blocks inside, none 100 outside. */
    public static final double COOL_RAMP = 200.0;

    /** Ring centre sits this fraction of {@code ro} ahead of the cell along its motion (2.8.11). */
    public static final double CENTRE_LEAD = 0.35;

    /** Cold pool at which {@code coolN} reaches 1, degrees Celsius (2.8.11: {@code coolN = clamp(cpool / 6)}). */
    public static final double COOL_POOL_FULL = 6.0;

    /** Radius cap of a ring: {@code 3 r + 4,000} blocks (2.8.11). */
    public static final double RADIUS_CAP_FACTOR = 3.0;

    /** Radius cap constant, blocks. */
    public static final double RADIUS_CAP_ADD = 4000.0;

    /** Daughter probability per sub-step at the reference strength, before the other factors (2.8.12: 0.02). */
    public static final double DAUGHTER_BASE = 0.02;

    /** Reference strength of the daughter factor {@code Gmax / 22}. */
    public static final double DAUGHTER_GMAX_REF = 22.0;

    /** CAPE scale of the daughter factor {@code smooth(CAPE_ahead / 1,000)}, J/kg. */
    public static final double DAUGHTER_CAPE_REF = 1000.0;

    /** Outflow is balanced by shear when {@code |Gmax - shear|} is below this, m/s (2.8.12: {@code rkw = 1}). */
    public static final double DAUGHTER_BALANCE_BAND = 5.0;

    /** Ticks in one sub-step: the probability of 2.8.12 is quoted per sub-step of this length. */
    public static final double SUB_STEP_TICKS = 20.0;

    /**
     * The ring ramps in over this radius, blocks (T29a): {@code Gmax = strength(coolN)·smooth(ro / 400)}. A gust front is a
     * ridge {@link #FRONT_WIDTH} wide on each side of the ring, so it has its full strength only once the ring has spread
     * that far; before T29a it appeared at full strength over the cell the moment the cell matured.
     */
    public static final double RAMP_RADIUS = 2.0 * FRONT_WIDTH;

    /** A cell of this generation spawns no daughters: a daughter is {@code generation + 1 <= 6} (2.8.12). */
    public static final int MAX_GENERATION = 6;

    /** Daughters lie on the arc from 30 degrees to 90 degrees to the side of the motion (2.8.12, the downwind-right arc). */
    private static final double ARC_MIN = Math.PI / 6.0;

    /** Span of the daughter arc, radians: 30 degrees to 90 degrees. */
    private static final double ARC_SPAN = Math.PI / 3.0;

    /** Below this speed the cell's motion has no direction and the ring centre is the cell itself. */
    private static final double MIN_SPEED = 1e-12;

    /** Distance below which the wind at the ring centre is zero (the outflow has no direction there). */
    private static final double CENTRE_EPSILON = 1e-9;

    private static final AtmosMath.Vec2 ZERO = new AtmosMath.Vec2(0, 0);

    /** The cold pool fraction {@code coolN = clamp(cpool / 6, 0, 1)}. NaN gives 0. */
    public static double coolN(double cpool) {
        return AtmosMath.clamp(cpool / COOL_POOL_FULL, 0, 1);
    }

    /** Ring growth rate {@code cs = 4 + 6 sqrt(coolN)} in blocks per second; {@code coolN} is clamped to [0, 1]. */
    public static double growth(double coolN) {
        return GROWTH_BASE + GROWTH_COOL * StrictMath.sqrt(AtmosMath.clamp(coolN, 0, 1));
    }

    /** Ring strength {@code Gmax = 8 + 14 coolN} in m/s; {@code coolN} is clamped to [0, 1]. */
    public static double strength(double coolN) {
        return STRENGTH_BASE + STRENGTH_COOL * AtmosMath.clamp(coolN, 0, 1);
    }

    /**
     * The ramp-in of a young ring, {@code smooth(ro / RAMP_RADIUS)}: 0 at {@code ro = 0}, 1 from {@code ro = 400} on. The
     * live ring's strength is {@code strength(coolN)·rampIn(ro)} (T29a), so it grows from zero as the outflow spreads.
     * A NaN or negative radius gives 0.
     */
    public static double rampIn(double ro) {
        return AtmosMath.smooth(ro / RAMP_RADIUS);
    }

    /**
     * How much of a ring is there, 0 to 1: {@code min(1, Gmax / strength(coolN))}. It is the ramp-in on a young ring and
     * falls to zero as a dead cell's ring fades (τ 7,200 ticks), so the cold-pool drop {@link #cooling} enters and leaves
     * with the wind instead of at full size (T29a). A commanded ring stronger than its cold pool's counts as 1.
     */
    public static double presence(ConvectiveCell cell) {
        if (cell == null) {
            return 0;
        }
        return AtmosMath.clamp(gmaxOf(cell) / strength(coolN(cell.cpool)), 0, 1);
    }

    /** The largest radius a ring may grow to: {@code 3 r + 4,000} blocks, with {@code r} clamped at zero. */
    public static double maxRadius(double r) {
        return RADIUS_CAP_FACTOR * Math.max(0, finite(r)) + RADIUS_CAP_ADD;
    }

    /**
     * Ring centre {@code pos + 0.35 ro v-hat}, where {@code v-hat} is the unit motion. A stationary cell, or a cell with
     * no ring, is centred on itself. A null cell gives the origin.
     */
    public static AtmosMath.Vec2 centre(ConvectiveCell cell) {
        if (cell == null) {
            return ZERO;
        }
        double x = finite(cell.x);
        double z = finite(cell.z);
        double vx = finite(cell.vx);
        double vz = finite(cell.vz);
        double speed = StrictMath.hypot(vx, vz);
        double ro = radius(cell);
        if (!(speed > MIN_SPEED) || !(ro > 0)) {
            return new AtmosMath.Vec2(x, z);
        }
        double k = CENTRE_LEAD * ro / speed;
        return new AtmosMath.Vec2(x + k * vx, z + k * vz);
    }

    /**
     * Ground wind added by the gust ring at a block position (m/s), outward from the ring centre. The magnitude is
     * {@code Gmax exp(-((d - ro)/200)^2) + 0.4 Gmax smooth(1 - d/ro)}, where {@code d} is the distance from the centre
     * found by {@code topo} (minimum image on a torus) and {@code Gmax} is {@link ConvectiveCell#ringStrength}. It is zero
     * beyond {@code ro + 600}, with no ring ({@code ro} or {@code Gmax} not positive), and at the centre itself.
     */
    public static AtmosMath.Vec2 wind(ConvectiveCell cell, double px, double pz, AtmosTopology topo) {
        if (cell == null || topo == null) {
            return ZERO;
        }
        double ro = radius(cell);
        double gmax = gmaxOf(cell);
        if (!(ro > 0) || !(gmax > 0)) {
            return ZERO;
        }
        AtmosMath.Vec2 c = centre(cell);
        double[] sep = topo.separation(c.x(), c.z(), px, pz);
        double dx = sep[0];
        double dz = sep[1];
        double d = StrictMath.hypot(dx, dz);
        if (!(d > CENTRE_EPSILON) || !(d <= ro + REACH)) {
            return ZERO;
        }
        double g = (d - ro) / FRONT_WIDTH;
        double front = StrictMath.exp(-g * g);
        double behind = BEHIND_SHARE * AtmosMath.smooth(1.0 - d / ro);
        double magnitude = gmax * (front + behind);
        return new AtmosMath.Vec2(magnitude * dx / d, magnitude * dz / d);
    }

    /**
     * Temperature drop at a block position from the cold pool behind the ring, in degrees Celsius and non-negative: the
     * full {@code (3 + 6 coolN)·presence} inside the ring, half at the ring edge, zero 100 blocks outside it. Distance is plain
     * Euclidean from the ring centre, so use it on a bounded map or on a torus with the point already unwrapped near
     * the centre. On a torus use {@link #cooling(ConvectiveCell, double, double, AtmosTopology)}.
     */
    public static double cooling(ConvectiveCell cell, double px, double pz) {
        if (cell == null) {
            return 0;
        }
        AtmosMath.Vec2 c = centre(cell);
        double dx = finite(px) - c.x();
        double dz = finite(pz) - c.z();
        return coolingAt(cell, StrictMath.hypot(dx, dz));
    }

    /** The same as {@link #cooling(ConvectiveCell, double, double)} with the distance measured by {@code topo}. */
    public static double cooling(ConvectiveCell cell, double px, double pz, AtmosTopology topo) {
        if (cell == null || topo == null) {
            return 0;
        }
        AtmosMath.Vec2 c = centre(cell);
        double[] sep = topo.separation(c.x(), c.z(), px, pz);
        return coolingAt(cell, StrictMath.hypot(sep[0], sep[1]));
    }

    /**
     * Probability that a daughter is born in one window of {@code subTicks} ticks (2.8.12):
     * {@code 0.02 (Gmax / 22) smooth(CAPE_ahead / 1,000) (1 + rkw) (subTicks / 20)}, with {@code rkw = 1} when
     * {@code |Gmax - shear| < 5}. Zero unless the cell is MATURE or DISSIPATING with {@code generation < 6}, and zero for
     * a non-positive window or CAPE of zero. The result is clamped to [0, 1].
     */
    public static double daughterProbability(ConvectiveCell cell, double capeAhead, double shear, double subTicks) {
        if (cell == null) {
            return 0;
        }
        if (cell.stage != ConvectiveCell.Stage.MATURE && cell.stage != ConvectiveCell.Stage.DISSIPATING) {
            return 0;
        }
        if (cell.generation >= MAX_GENERATION) {
            return 0;
        }
        if (!(subTicks > 0) || Double.isInfinite(subTicks)) {
            return 0;
        }
        double gmax = gmaxOf(cell);
        double strengthFactor = gmax / DAUGHTER_GMAX_REF;
        double instability = AtmosMath.smooth(capeAhead / DAUGHTER_CAPE_REF);
        double rkw = Math.abs(gmax - shear) < DAUGHTER_BALANCE_BAND ? 1.0 : 0.0;
        double p = DAUGHTER_BASE * strengthFactor * instability * (1.0 + rkw) * (subTicks / SUB_STEP_TICKS);
        return AtmosMath.clamp(p, 0, 1);
    }

    /**
     * A daughter's birth point (2.8.12): on the ring's circle of radius {@code ro}, at an angle of 30 to 90 degrees from
     * the motion toward the right ({@code north >= 0}) or the left ({@code north < 0}). {@code hash} selects the angle
     * through {@link Noise#unit(long)}, so the same hash always gives the same point. With no ring the point is the
     * centre.
     */
    public static AtmosMath.Vec2 daughterPoint(ConvectiveCell cell, double north, long hash) {
        if (cell == null) {
            return ZERO;
        }
        AtmosMath.Vec2 c = centre(cell);
        double ro = radius(cell);
        double vx = finite(cell.vx);
        double vz = finite(cell.vz);
        double speed = StrictMath.hypot(vx, vz);
        double ux = 1.0;
        double uz = 0.0;
        if (speed > MIN_SPEED) {
            ux = vx / speed;
            uz = vz / speed;
        }
        AtmosMath.Vec2 side = north < 0 ? AtmosMath.ccw(ux, uz) : AtmosMath.cw(ux, uz);
        double angle = ARC_MIN + ARC_SPAN * Noise.unit(hash);
        double cs = StrictMath.cos(angle);
        double sn = StrictMath.sin(angle);
        double dx = cs * ux + sn * side.x();
        double dz = cs * uz + sn * side.z();
        return new AtmosMath.Vec2(c.x() + ro * dx, c.z() + ro * dz);
    }

    private static double coolingAt(ConvectiveCell cell, double d) {
        double ro = radius(cell);
        if (!(ro > 0) || !Double.isFinite(d)) {
            return 0;
        }
        double drop = (COOL_BASE + COOL_COOL * coolN(cell.cpool)) * presence(cell);
        double ramp = coolRamp(0.5 + (ro - d) / COOL_RAMP);
        return drop * ramp;
    }

    /**
     * Steepest slope of the cooling ramp's step, {@code max d/dt} of {@link #coolRamp} (T29s2): the cubic smoothstep's 1.5.
     * The cold front of the fastest designed ring (a 9 °C drop, the cell at 18 blocks/s plus the ring's growth of 10) then
     * cools a fixed point by {@code 9 × 1.5 / 200 × 1.4 ≈ 0.095 °C} per tick, inside the ring-zone bound of 0.10 that the
     * phase-1 threshold ruling derived from this same slope. The quintic step the ramp used before (slope 1.875) gave 0.118.
     */
    public static final double COOL_RAMP_SLOPE = 1.5;

    /**
     * The step of the cooling ramp across the ring: the cubic smoothstep {@code t²(3 − 2t)} of {@code t} clamped to [0, 1]
     * (T29s2; it was the quintic {@code AtmosMath.smooth}). Same ends, same half at the ring edge and the same support, so
     * where the cooling is positive is unchanged; its steepest slope is {@link #COOL_RAMP_SLOPE}. NaN gives 0.
     */
    static double coolRamp(double t) {
        double u = AtmosMath.clamp(t, 0, 1);
        if (Double.isNaN(u)) {
            return 0;
        }
        return u * u * (3 - 2 * u);
    }

    private static double radius(ConvectiveCell cell) {
        return Math.max(0, finite(cell.ro));
    }

    private static double gmaxOf(ConvectiveCell cell) {
        return Math.max(0, finite(cell.ringStrength));
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }
}
