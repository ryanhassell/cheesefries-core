package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.*;

/** Display-only placement of planet surface coordinates on a rotating cube.
 *
 *  BOUNDED and WRAPPED squares use an equirectangular wrap: longitude = 2 pi X / side, latitude = -pi Z / side.
 *  Angles advance uniformly along the principal axes of each face. The six drawn faces retain
 *  {@link CubeProjection}'s face frames. A six-face planet needs no wrap at all: its samples already carry a face and
 *  face coordinates, so the display places them with {@link CubeProjection#direction} and every edge and corner
 *  inherits the same canonical transforms the terrain sampler uses. That is what keeps markers and rivers aligned. */
public final class MapProjection {
    private MapProjection() {}
    /** How a topology's block coordinates reach a display direction, and back. */
    public interface Surface {
        Vec3 direction(double x,double z);
        /** Block X/Z of a display direction, or null where the topology has no surface there. */
        double[] world(Vec3 direction);
        int side();
        /** True where crossing an edge continues the planet rather than meeting a border. */
        boolean wrapsX();
        boolean wrapsZ();
        default boolean bordered() {return !wrapsX()&&!wrapsZ();}
        /** True for the equirectangular wrap, whose equator, prime meridian and edge meridian can be drawn. */
        default boolean latitudeLongitude() {return true;}
    }
    /** Block coordinates to face coordinates for a six-face planet. Implemented by the playable cube topology's atlas. */
    public interface CubeLayout {
        CubeProjection.FacePoint locate(double blockX,double blockZ);
        double[] block(CubeProjection.FacePoint point);
    }
    public static Surface bounded(int side) {return new Equirectangular(side,false);}
    public static Surface wrapped(int side) {return new Equirectangular(side,true);}
    public static Surface cube(int side,CubeLayout layout) {return new CubeFaces(side,layout);}
    /** Topology ordinals follow {@link PlanetConfig.Topology}. A cube without a layout cannot be placed and is refused. */
    public static Surface of(int topology,int side,CubeLayout layout) {
        return switch(PlanetConfig.Topology.values()[topology]) {
            case BOUNDED -> bounded(side);
            case WRAPPED -> wrapped(side);
            case CUBE -> {
                if(layout==null) throw new IllegalArgumentException("A six-face planet needs its topology's cube layout to be displayed");
                yield cube(side,layout);
            }
        };
    }
    private record Equirectangular(int side,boolean wraps) implements Surface {
        @Override public Vec3 direction(double x,double z) {return MapProjection.direction(x,z,side);}
        @Override public double[] world(Vec3 p) {return MapProjection.world(p,side);}
        @Override public boolean wrapsX() {return wraps;}
        @Override public boolean wrapsZ() {return wraps;}
    }
    private record CubeFaces(int side,CubeLayout layout) implements Surface {
        @Override public Vec3 direction(double x,double z) {var p=layout.locate(x,z);return CubeProjection.direction(p.face(),p.u(),p.v());}
        @Override public double[] world(Vec3 p) {return layout.block(CubeProjection.project(p));}
        @Override public boolean wrapsX() {return true;}
        @Override public boolean wrapsZ() {return true;}
        @Override public boolean latitudeLongitude() {return false;}
    }
    public static Vec3 direction(double blockX,double blockZ,int side) {
        double longitude=blockX/side*Math.PI*2,latitude=-blockZ/side*Math.PI;
        double x=Math.sin(longitude)*Math.cos(latitude),y=Math.sin(latitude),z=Math.cos(longitude)*Math.cos(latitude);
        double d=Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
        double a=Math.atan(x/d)*(4/Math.PI),b=Math.atan(y/d)*(4/Math.PI),c=Math.atan(z/d)*(4/Math.PI);
        if(Math.abs(y)==d) return invert(a,c,y,1);
        if(Math.abs(x)==d) return invert(b,c,x,0);
        return invert(a,b,z,2);
    }
    // Meridians and the equator on the central face keep their equal angular
    // steps. Compress the surplus transverse length around the four folds.
    // Both incident faces use the same varying coordinate at every edge.
    // At the middle of a fold, a latitude increment loses a factor of sqrt(2).
    // The polynomial supplies 1.2 there. A smooth correction supplies the rest
    // near the principal axes and dies away before the diagonal. The factors
    // x, y^2 and 1-x^2 leave the axes and the constant edge coordinates exact.
    private static final double FOLD=Math.sqrt(2)-1.2;
    private static double correction(double r) {
        double r2=r*r,r4=r2*r2,r8=r4*r4;
        return FOLD*(r8*r8)*r8;
    }
    // Reduce oblique stretch in the outer tenth of each face. Fit to the two
    // local angular scales, constraining both solid angle and displacement.
    // u and v are squared face coordinates. The u*v^2*(1-v) envelope
    // preserves the centre slopes and every shared edge in the original wrap.
    private static double shoulder(double u,double v) {
        return .667+u*(.7455+.1075*u-1.4761*v)+v*(-1.0834+.4253*v);
    }
    private static double profile(double u,double v,double correction) {
        return -.22-.13*u+v*(.40-.06*u+.02*v)+correction+u*v*v*(1-v)*shoulder(u,v);
    }
    // The inverse uses the derivatives of the same profile. Include the
    // outer (1-u) in the first one to avoid division near a shared edge.
    private static double along(double u,double v,double cr) {
        double ds=.7455+.215*u-1.4761*v;
        return (1-u)*(-.13-.06*v+v*v*(1-v)*(shoulder(u,v)+u*ds))-24*cr;
    }
    private static double across(double u,double v) {
        double ds=-1.0834+.8506*v-1.4761*u;
        return .40-.06*u+.04*v+u*v*((2-3*v)*shoulder(u,v)+v*(1-v)*ds);
    }
    static double warp(double x,double y) {
        double u=x*x,v=y*y,r=1-u;
        return x*(1+v*r*profile(u,v,correction(r)));
    }
    /** Solve the two coupled face coordinates when placing markers. */
    private static Vec3 invert(double a,double b,double normal,int axis) {
        double x=a,y=b;
        for(int i=0;i<8;i++) {
            double u=x*x,v=y*y,r=1-u,s=1-v;
            double cr=correction(r),cs=correction(s);
            double p=profile(u,v,cr),q=profile(v,u,cs);
            double dx=x*(1+v*r*p)-a,dy=y*(1+u*s*q)-b;
            if(Math.max(Math.abs(dx),Math.abs(dy))<=1e-15) break;
            // Analytic derivatives of warp. Fold the r and s factors into
            // the derivatives of the correction so no division at a seam.
            double xx=1+v*((1-3*u)*p+2*u*along(u,v,cr));
            double yy=1+u*((1-3*v)*q+2*v*along(v,u,cs));
            double xy=2*x*y*r*(p+v*across(u,v));
            double yx=2*x*y*s*(q+u*across(v,u));
            double inv=1/(xx*yy-xy*yx);
            x=Math.clamp(x-(yy*dx-xy*dy)*inv,-1,1);
            y=Math.clamp(y-(xx*dy-yx*dx)*inv,-1,1);
        }
        double n=Math.copySign(1,normal);
        return (axis==0?new Vec3(n,x,y):axis==1?new Vec3(x,n,y):new Vec3(x,y,n)).normalized();
    }
    /** Recover a geographic ray from a display ray. Its scale is immaterial. */
    public static Vec3 geographic(Vec3 display) {
        return geographic(display.x(),display.y(),display.z());
    }
    public static Vec3 geographic(double x,double y,double z) {
        double d=Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
        // Keep Y/X/Z tie priority. Sharing the two angle calls and one
        // result lets the cloud raster avoid a temporary vector per pixel.
        boolean pole=Math.abs(y)==d,side=!pole&&Math.abs(x)==d;
        double a=(side?y:x)/d,b=(pole||side?z:y)/d;
        double u=angle(a,b),v=angle(b,a);
        return new Vec3(side?Math.copySign(1,x):u,pole?Math.copySign(1,y):side?u:v,
                pole||side?v:Math.copySign(1,z));
    }
    private static double angle(double a,double b) {
        return geographicAxis(warp(a,b),1);
    }
    /** One component of the inverse transform for the allocation-free paint loop.
     * The ninth convergent of Lambert's tangent fraction on [-pi/4,pi/4]
     * keeps the two faces of every fold identical even at a three-way corner. */
    public static double geographicAxis(double component,double dominant) {
        if(Math.abs(component)==dominant) return Math.copySign(1,component);
        double x=component/dominant*(Math.PI/4),t=x*x;
        double numerator=34459425+t*(-4729725+t*(135135+t*(-990+t)));
        double denominator=34459425+t*(-16216200+t*(945945+t*(-13860+45*t)));
        return x*numerator/denominator;
    }
    /** A direction pushed out to the cube surface, raised by relief in cube half-widths. */
    public static Vec3 onCube(Vec3 direction,double relief) {
        var face=CubeProjection.project(direction);
        var normal=CubeProjection.direction(face.face(),face.u(),face.v());
        return normal.scale((1+relief)/Math.max(Math.abs(normal.x()),Math.max(Math.abs(normal.y()),Math.abs(normal.z()))));
    }
    public static Vec3 cube(double x,double z,int side,double relief) {return onCube(direction(x,z,side),relief);}
    public static double[] world(Vec3 p,int side) {
        p=geographic(p);
        return new double[]{Math.atan2(p.x(),p.z())/(Math.PI*2)*side,
                -Math.atan2(p.y(),Math.hypot(p.x(),p.z()))/Math.PI*side};
    }
    /** Unit normal of a display face, in CubeProjection's face order. */
    public static Vec3 faceNormal(int face) {return CubeProjection.direction(face,0,0);}
    /** Display names for the bounded wrap: face 4 is centred on the world origin, face 5 on the planet edge. */
    public static final String[] FACE_NAMES={"East","West","North","South","Origin","Edge"};
}
