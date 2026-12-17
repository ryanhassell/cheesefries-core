package org.realisticworldgen.planet.atmosphere;

/**
 * The modified Rankine vortex of a tornado or waterspout, with inflow and a core updraft (SEVERE-VORTICES 1.2, task SV-1).
 * Pure: no Minecraft imports, {@link StrictMath} for every transcendental call.
 *
 * <p>{@code Vt(r) = v r / rc} inside the core and {@code v (rc / r)^0.6} outside, tapered to zero by {@code 12 * rc}
 * (the taper runs over {@code 6 rc} to {@code 12 rc}, so the damaging radius of a strong tornado is untouched).
 * {@code Vr(r) = -0.5 Vt smooth(r / rc - 0.5)} is the inflow (negative: toward the centre), {@code w(r)} the core updraft
 * (used only to lift entities, never by the grid) and {@code dp = rho v^2 / 100} hPa. {@code r} is measured from the WOBBLED
 * centre; the sampler adds the terrain factor. Vector convention as {@link HollandProfile}: x east, z south, a sense of +1
 * turns counter-clockwise on the map.
 */
public final class RankineProfile {
    private RankineProfile() {}

    /** The taper starts at this many core radii and reaches zero at {@link #TAPER_END_RC}. */
    public static final double TAPER_START_RC = 6.0, TAPER_END_RC = 12.0;

    /** Tangential wind {@code Vt(r)}, m/s, with the outer taper; 0 for bad input. */
    public static double tangential(double r, double v, double rc) {
        if (!(r >= 0) || !(v > 0) || !(rc > 0)) return 0.0;
        if (r <= rc) return v * r / rc;
        double outer = v * StrictMath.pow(rc / r, 0.6);
        double taper = 1.0 - AtmosMath.smooth((r / rc - TAPER_START_RC) / (TAPER_END_RC - TAPER_START_RC));
        return outer * taper;
    }

    /** Radial wind {@code Vr(r) = -0.5 Vt smooth(r / rc - 0.5)}, m/s: zero on the axis, inward (negative) from the core out. */
    public static double radial(double r, double v, double rc) {
        if (!(rc > 0)) return 0.0;
        return -0.5 * tangential(r, v, rc) * AtmosMath.smooth(r / rc - 0.5);
    }

    /** Core updraft {@code w(r) = 0.6 v exp(-(r / (1.5 rc))^2)}, m/s (for lifting entities only). */
    public static double updraft(double r, double v, double rc) {
        if (!(r >= 0) || !(v > 0) || !(rc > 0)) return 0.0;
        double q = r / (1.5 * rc);
        return 0.6 * v * StrictMath.exp(-q * q);
    }

    /** Core pressure deficit {@code rho v^2 / 100}, hPa (EF3 at 65 m/s: 48.6). */
    public static double coreDeficit(double v) {
        return v > 0 ? VortexParams.RHO * v * v / 100.0 : 0.0;
    }

    /** Radius where {@code Vt = threshold} outside the core, {@code rc (v / threshold)^(1/0.6)} (EF3, rc 60, 29 m/s: about 230). */
    public static double damagingRadius(double v, double rc, double threshold) {
        if (!(v > threshold) || !(threshold > 0) || !(rc > 0)) return 0.0;
        return rc * StrictMath.pow(v / threshold, 1.0 / 0.6);
    }

    /**
     * The surface wind vector {@code {wx, wz}} at offset {@code (dx, dz)} from the wobbled centre:
     * {@code sense * Vt * CCW(rhat) + Vr * rhat + (vx, vz)}, scaled down to at most {@link VortexParams#WIND_CAP} m/s. On the
     * axis only the translation remains.
     */
    public static double[] surfaceWind(double dx, double dz, double v, double rc, int sense, double vx, double vz) {
        double r = StrictMath.sqrt(dx * dx + dz * dz);
        double wx = vx, wz = vz;
        if (r > 0) {
            double rx = dx / r, rz = dz / r;
            double vt = tangential(r, v, rc), vr = radial(r, v, rc);
            wx += sense * vt * rz + vr * rx;
            wz += -sense * vt * rx + vr * rz;
        }
        double m = StrictMath.sqrt(wx * wx + wz * wz);
        if (m > VortexParams.WIND_CAP) {
            double k = VortexParams.WIND_CAP / m;
            wx *= k;
            wz *= k;
        }
        return new double[] {wx, wz};
    }
}
