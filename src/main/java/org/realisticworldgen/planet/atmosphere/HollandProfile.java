package org.realisticworldgen.planet.atmosphere;

/**
 * The Holland (1980) tropical-cyclone profile and its size laws (SEVERE-VORTICES 1.1, task SV-1). Pure: no Minecraft
 * imports, {@link StrictMath} for every transcendental call, so the server, the sampler and the client agree to the bit.
 *
 * <p>With {@code x = (rmw / r)^b}: tangential wind {@code V(r) = vmax * sqrt(x * exp(1 - x))} (calm at the centre, exactly
 * {@code vmax} at {@code r = rmw}), core deficit {@code dp = rho e vmax^2 / b} and anomaly {@code p'(r) = -dp (1 - exp(-x))}.
 * Distances are blocks, winds m/s, pressures hPa. The tangential sense is cyclonic: {@code sgn(north)}, anticyclonic never.
 *
 * <p>Vector convention: x east, z south, so north lies toward -z (the {@code WindField} convention). Counter-clockwise on the
 * map, seen from above with north up, is {@code CCW(rhat) = (rhat.z, -rhat.x)}; a sense of +1 turns that way.
 */
public final class HollandProfile {
    private HollandProfile() {}

    /** The largest {@code r17} the size law returns, so every field tapers to zero by {@code 2.5 * r17 = 25,000} blocks. */
    public static final double R17_MAX = 10_000.0;

    /** Inflow angle (degrees) over water and over land: the wind is turned toward the centre by this much. */
    public static final double INFLOW_WATER_DEG = 20.0, INFLOW_LAND_DEG = 35.0;

    /** Share of the storm's own motion added to the surface wind (the right-hand side is the stronger one in the north). */
    public static final double MOTION_SHARE = 0.55;

    private static final double E = StrictMath.E;

    /** The cyclonic sense for a northness: {@code +1} for {@code north >= 0}, {@code -1} otherwise. */
    public static int sense(double north) {
        return north >= 0 ? 1 : -1;
    }

    /** {@code x = (rmw / r)^b}. Needs {@code r > 0}. */
    private static double x(double r, double rmw, double b) {
        return StrictMath.pow(rmw / r, b);
    }

    /** Tangential wind {@code V(r)}, m/s, at radius {@code r}; 0 at the centre and for a non-positive or non-finite input. */
    public static double speed(double r, double vmax, double rmw, double b) {
        if (!(r > 0) || !(vmax > 0) || !(rmw > 0) || !(b > 0)) return 0.0;
        double x = x(r, rmw, b);
        double v = vmax * StrictMath.sqrt(x * StrictMath.exp(1.0 - x));
        return Double.isFinite(v) ? v : 0.0;
    }

    /**
     * The part the grid can resolve, used inside the stepper: {@code Vg(r) = V(max(r, rg)) * min(1, r / rg)}, solid-body
     * inside {@code rg} (1.5 atmos cells) so nothing unresolved spikes.
     */
    public static double resolvedSpeed(double r, double vmax, double rmw, double b, double rg) {
        if (!(r > 0) || !(rg > 0)) return 0.0;
        return speed(StrictMath.max(r, rg), vmax, rmw, b) * StrictMath.min(1.0, r / rg);
    }

    /** Core pressure deficit {@code dp = rho e vmax^2 / b}, hPa (Cat 1 at b 1.0: 34; Cat 3 at b 1.5: 52; Cat 5 at b 1.8: 85). */
    public static double coreDeficit(double vmax, double b) {
        if (!(vmax > 0) || !(b > 0)) return 0.0;
        return VortexParams.RHO * E * vmax * vmax / b / 100.0;
    }

    /** Pressure anomaly {@code p'(r) = -dp (1 - exp(-x))}, hPa (negative; 0 far away, {@code -dp} at the centre). */
    public static double pressureAnomaly(double r, double deficitHpa, double rmw, double b) {
        if (!(deficitHpa > 0) || !(rmw > 0) || !(b > 0)) return 0.0;
        if (!(r > 0)) return -deficitHpa;
        return -deficitHpa * (1.0 - StrictMath.exp(-x(r, rmw, b)));
    }

    /**
     * The gale radius {@code r17}: the outer radius where {@code V(r) = 17 m/s}, found by bisection on
     * {@code x * exp(1 - x) = (17 / vmax)^2} over {@code x} in (0, 1] (the function is increasing there), then
     * {@code r = rmw * x^(-1/b)}. Zero for {@code vmax <= 17} (no gales), at most {@link #R17_MAX}.
     */
    public static double r17(double vmax, double rmw, double b) {
        if (!(vmax > 17.0) || !(rmw > 0) || !(b > 0)) return 0.0;
        double target = (17.0 / vmax) * (17.0 / vmax);
        double lo = 0.0, hi = 1.0;
        for (int i = 0; i < 80; i++) {
            double mid = 0.5 * (lo + hi);
            if (mid * StrictMath.exp(1.0 - mid) < target) lo = mid;
            else hi = mid;
        }
        double x = 0.5 * (lo + hi);
        if (!(x > 0)) return R17_MAX;
        double r = rmw * StrictMath.exp(-StrictMath.log(x) / b);
        return StrictMath.min(R17_MAX, r);
    }

    /** Eye radius, blocks: {@code 0.5 * rmw} once {@code vmax >= 30}, else 0 (no eye yet). */
    public static double eyeRadius(double vmax, double rmw) {
        return vmax >= 30.0 && rmw > 0 ? 0.5 * rmw : 0.0;
    }

    /** How far the eye has cleared, {@code smooth((vmax - 30) / 10)}: 0 below 30 m/s, 1 from 40. */
    public static double eyeClear(double vmax) {
        return AtmosMath.smooth((vmax - 30.0) / 10.0);
    }

    /** Radius of maximum wind {@code sizeFactor * (600 + 1,400 * exp(-(vmax - 17) / 25))}, clamped to 500 to 2,600 blocks. */
    public static double rmwFor(double vmax, double sizeFactor) {
        double r = sizeFactor * (600.0 + 1_400.0 * StrictMath.exp(-(vmax - 17.0) / 25.0));
        return AtmosMath.clamp(r, 500.0, 2_600.0);
    }

    /** Holland shape {@code b = 1 + 0.8 * smooth((vmax - 33) / 37) + spread}, clamped to 1.0 to 2.0 (spread is hashed, +-0.15). */
    public static double shapeB(double vmax, double spread) {
        return AtmosMath.clamp(1.0 + 0.8 * AtmosMath.smooth((vmax - 33.0) / 37.0) + spread, 1.0, 2.0);
    }

    /** The inflow angle in radians: 20 degrees over water, 35 over land. */
    public static double inflowAngle(boolean overWater) {
        return StrictMath.toRadians(overWater ? INFLOW_WATER_DEG : INFLOW_LAND_DEG);
    }

    /**
     * The surface wind vector {@code {wx, wz}} of the full profile at offset {@code (dx, dz)} from the centre: the tangential
     * wind {@code V(r)} turned toward the centre by the inflow angle, plus {@code 0.55 * (vx, vz)} of the storm's motion.
     * At the centre only the motion part remains. The caller applies the terrain multipliers and the 95 m/s cap.
     */
    public static double[] surfaceWind(double dx, double dz, double vmax, double rmw, double b, int sense,
                                       boolean overWater, double vx, double vz) {
        return vector(speed(StrictMath.sqrt(dx * dx + dz * dz), vmax, rmw, b), dx, dz, sense, overWater, vx, vz);
    }

    /** As {@link #surfaceWind}, with the resolved profile {@link #resolvedSpeed} the stepper uses (solid-body inside {@code rg}). */
    public static double[] resolvedWind(double dx, double dz, double vmax, double rmw, double b, double rg, int sense,
                                        boolean overWater, double vx, double vz) {
        double r = StrictMath.sqrt(dx * dx + dz * dz);
        return vector(resolvedSpeed(r, vmax, rmw, b, rg), dx, dz, sense, overWater, vx, vz);
    }

    private static double[] vector(double speed, double dx, double dz, int sense, boolean overWater, double vx, double vz) {
        double r = StrictMath.sqrt(dx * dx + dz * dz);
        double wx = MOTION_SHARE * vx, wz = MOTION_SHARE * vz;
        if (!(r > 0) || !(speed > 0)) return new double[] {wx, wz};
        double rx = dx / r, rz = dz / r;
        double tx = sense * rz, tz = -sense * rx;       // the cyclonic tangent: CCW(rhat) for sense +1
        double a = inflowAngle(overWater);
        double c = StrictMath.cos(a), s = StrictMath.sin(a);
        wx += speed * (c * tx - s * rx);
        wz += speed * (c * tz - s * rz);
        return new double[] {wx, wz};
    }
}
