package org.realisticworldgen.planet;

/** Right-handed face frames; dominant-axis ties always choose X, then Y, then Z. */
public final class CubeProjection {
    private CubeProjection() {}
    private static final Vec3[] NORMAL = {v(1,0,0),v(-1,0,0),v(0,1,0),v(0,-1,0),v(0,0,1),v(0,0,-1)};
    private static final Vec3[] RIGHT = {v(0,0,-1),v(0,0,1),v(1,0,0),v(1,0,0),v(1,0,0),v(-1,0,0)};
    private static final Vec3[] DOWN = {v(0,-1,0),v(0,-1,0),v(0,0,1),v(0,0,-1),v(0,-1,0),v(0,-1,0)};
    public record FacePoint(int face, double u, double v) {}
    private static Vec3 v(double x,double y,double z) { return new Vec3(x,y,z); }
    public static Vec3 direction(int face, double u, double v) {
        return NORMAL[face].add(RIGHT[face].scale(u)).add(DOWN[face].scale(v)).normalized();
    }
    public static FacePoint project(Vec3 p) {
        double ax=Math.abs(p.x()), ay=Math.abs(p.y()), az=Math.abs(p.z());
        int f = ax >= ay && ax >= az ? (p.x() >= 0 ? 0 : 1) :
                ay >= az ? (p.y() >= 0 ? 2 : 3) : (p.z() >= 0 ? 4 : 5);
        double d = p.dot(NORMAL[f]);
        if (d == 0) throw new IllegalArgumentException("Cannot project zero vector");
        return new FacePoint(f, p.dot(RIGHT[f])/d, p.dot(DOWN[f])/d);
    }
    /** A direction's coordinates on one face's plane, past that face's edges where the direction lies beyond them: the
     *  central projection onto that face alone, for a direction in its hemisphere. */
    public static double[] onFace(int face, Vec3 p) {
        double d = p.dot(NORMAL[face]);
        return new double[] {p.dot(RIGHT[face])/d, p.dot(DOWN[face])/d};
    }
    /** Whether a direction lies in a face's hemisphere, where {@link #onFace} is defined. */
    public static boolean facing(int face, Vec3 p) { return p.dot(NORMAL[face]) > 1e-9; }
    public static FacePoint canonical(int face, double u, double v) {
        return project(direction(face,u,v));
    }
    public static Vec3 tangent(int face, double du, double dv) {
        return RIGHT[face].scale(du).add(DOWN[face].scale(dv));
    }
    public static double[] localTangent(int face, Vec3 tangent) {
        return new double[] {tangent.dot(RIGHT[face]), tangent.dot(DOWN[face])};
    }
}
