package org.realisticworldgen.planet;

import java.util.function.DoubleBinaryOperator;

/** Membership in the existing sections of a variable-width polyline, without changing its geometry. */
final class RiverSectionEnvelope {
    private RiverSectionEnvelope() {}

    /**
     * The minimum distance/radius over the perpendicular feet of the individual edges. Each edge's
     * contribution is continuous even when its foot clamps to an endpoint; taking their minimum
     * cannot introduce the jump caused by choosing an edge by distance before reading its width.
     *
     * Coordinates, distances and radii use the same units. The callback receives the original
     * hydraulic station and distance to that edge. It must return that section's existing radius,
     * bounded by {@code maximumRadius}; the radius is never averaged or increased here. The maximum
     * is only a conservative rejection bound. Ordinary geometric projection remains independent.
     */
    static double ratio(double[] station,double[] x,double[] z,double qx,double qz,
                        double maximumRadius,DoubleBinaryOperator radiusAt) {
        if(!(maximumRadius>0)||!Double.isFinite(maximumRadius))return Double.POSITIVE_INFINITY;
        double best=Double.POSITIVE_INFINITY;
        for(int i=0;i<x.length-1;i++) {
            double dx=x[i+1]-x[i],dz=z[i+1]-z[i],lengthSquared=dx*dx+dz*dz;
            double along=lengthSquared>0?Noise.clamp(((qx-x[i])*dx+(qz-z[i])*dz)/lengthSquared,0,1):0;
            double ex=qx-x[i]-along*dx,ez=qz-z[i]-along*dz,distanceSquared=ex*ex+ez*ez;
            double reject=best*maximumRadius;
            if(!Double.isFinite(distanceSquared)||distanceSquared>=reject*reject)continue;
            double distance=StrictMath.sqrt(distanceSquared),t=Noise.lerp(station[i],station[i+1],along);
            double radius=radiusAt.applyAsDouble(t,distance);
            if(radius>0&&Double.isFinite(radius))best=Math.min(best,distance/radius);
        }
        return best;
    }
}
