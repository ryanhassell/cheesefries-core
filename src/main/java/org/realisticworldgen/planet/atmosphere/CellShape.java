package org.realisticworldgen.planet.atmosphere;

/**
 * Shared footprint of a convective cell (design 2.8 item 4, task T15).
 *
 * <p>A cell is an ellipse stretched 1.25 times along its motion, with three-lobed and five-lobed wobbles of its radius and
 * a soft edge. The weight {@code S} is 1 at the core, 0 at and beyond the edge, and the core ends at {@code rho = 0.35}.
 * The same shape is used for the rain shaft (2.9), the moisture inflow and the cloud footprint (T12, T22).
 *
 * <p>Coordinates: {@code dxAlong} is the displacement from the cell centre along the motion, {@code dxAcross} is the
 * displacement across it, to the right of the motion (the {@link AtmosMath#cw} turn). Angles are measured in the
 * stretched frame {@code (along / 1.25, across)}, which is the frame in which the integral of {@code S} equals
 * {@link #A_EFF_FACTOR}{@code * r^2} exactly.
 *
 * <p>Imports only {@code java.*} and this package. Nothing here throws on a numeric value: a non-finite or non-positive
 * radius gives weight 0, and a non-finite phase is treated as 0.
 */
public final class CellShape {
    private CellShape() {}

    /** Along-motion stretch of the ellipse (2.8 item 4). */
    public static final double ALONG_STRETCH = 1.25;

    /** Three-lobe amplitude of the radius (2.8 item 4). */
    public static final double LOBE3_AMPLITUDE = 0.12;

    /** Five-lobe amplitude of the radius (2.8 item 4). */
    public static final double LOBE5_AMPLITUDE = 0.07;

    /** The core (S = 1) extends to this normalised radius. */
    public static final double CORE_RHO = 0.35;

    /** The edge reaches zero at this normalised radius. */
    public static final double EDGE_RHO = 1.0;

    /** Rain shaft centre sits this fraction of {@code r} behind the updraft, along the motion (2.8 item 4). */
    public static final double SHAFT_FRACTION = 0.2;

    /**
     * Effective area factor: the integral of {@code S} over the plane divided by {@code r^2}. The exact value for the
     * profile above is {@code 1.25 * I_S * pi * (2 + 0.0193)} with {@code I_S = 0.23782}, which is 1.88605 (ARITH: 1.886).
     */
    public static final double A_EFF_FACTOR = 1.886;

    /**
     * Normalised radius {@code rho} of a displacement: the stretched radial distance divided by {@code r_eff(theta)}.
     * Returns {@link Double#POSITIVE_INFINITY} for a non-finite displacement or a non-positive radius, which
     * {@link #profile(double)} maps to zero.
     */
    public static double rho(double dxAlong, double dxAcross, double r, double phi) {
        if (!finite(dxAlong) || !finite(dxAcross) || !(r > 0) || Double.isInfinite(r)) {
            return Double.POSITIVE_INFINITY;
        }
        double u = dxAlong / ALONG_STRETCH;
        double radial = StrictMath.hypot(u, dxAcross);
        double theta = StrictMath.atan2(dxAcross, u);
        return radial / (r * radiusScale(theta, phi));
    }

    /**
     * Radius scale {@code f(theta) = 1 + 0.12 sin(3 theta + phi) + 0.07 sin(5 theta - phi)} (so {@code r_eff = r f}).
     * It lies in [0.81, 1.19], so it is always positive. A non-finite phase is treated as 0.
     */
    public static double radiusScale(double theta, double phi) {
        double ph = finite(phi) ? phi : 0;
        return 1.0
                + LOBE3_AMPLITUDE * StrictMath.sin(3.0 * theta + ph)
                + LOBE5_AMPLITUDE * StrictMath.sin(5.0 * theta - ph);
    }

    /**
     * Profile of a normalised radius: 1 for {@code rho < 0.35}, {@code 0.5 (1 + cos(pi (rho - 0.35) / 0.65))} up to
     * {@code rho = 1}, and 0 at and beyond it. NaN gives 0.
     */
    public static double profile(double rho) {
        if (!(rho < EDGE_RHO)) {
            return 0;
        }
        if (rho < CORE_RHO) {
            return 1;
        }
        double x = StrictMath.PI * (rho - CORE_RHO) / (EDGE_RHO - CORE_RHO);
        return 0.5 * (1.0 + StrictMath.cos(x));
    }

    /**
     * The cell weight {@code S} in [0, 1] at a displacement from its centre, for a cell of radius {@code r} and lobe
     * phase {@code phi}. Zero when the displacement is non-finite or the radius is not positive.
     */
    public static double weight(double dxAlong, double dxAcross, double r, double phi) {
        return profile(rho(dxAlong, dxAcross, r, phi));
    }

    /**
     * Offset of the rain shaft centre along the motion: {@code -0.2 r}, that is behind the updraft. A non-finite or
     * non-positive radius gives 0.
     */
    public static double shaftOffset(double r) {
        if (!(r > 0) || Double.isInfinite(r)) {
            return 0;
        }
        return -SHAFT_FRACTION * r;
    }

    /**
     * Projects a horizontal displacement {@code (dx, dz)} onto a motion vector {@code (ux, uz)}, giving the along and
     * across components (across is to the right of the motion, the {@link AtmosMath#cw} turn). A zero, non-finite or
     * vanishing motion uses the unit vector {@code (1, 0)}. A non-finite displacement gives NaN components, which
     * {@link #weight} maps to 0.
     */
    public static AtmosMath.Vec2 alongAcross(double dx, double dz, double ux, double uz) {
        double len = StrictMath.hypot(ux, uz);
        double ax = 1.0;
        double az = 0.0;
        if (finite(len) && len > 1e-12) {
            ax = ux / len;
            az = uz / len;
        }
        AtmosMath.Vec2 right = AtmosMath.cw(ax, az);
        double along = dx * ax + dz * az;
        double across = dx * right.x() + dz * right.z();
        return new AtmosMath.Vec2(along, across);
    }

    private static boolean finite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }
}
