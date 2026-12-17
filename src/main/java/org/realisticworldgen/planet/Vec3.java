package org.realisticworldgen.planet;

public record Vec3(double x, double y, double z) {
    public Vec3 add(Vec3 b) { return new Vec3(x + b.x, y + b.y, z + b.z); }
    public Vec3 scale(double s) { return new Vec3(x * s, y * s, z * s); }
    public double dot(Vec3 b) { return x*b.x + y*b.y + z*b.z; }
    public Vec3 subtract(Vec3 b) { return new Vec3(x - b.x, y - b.y, z - b.z); }
    public Vec3 cross(Vec3 b) { return new Vec3(y*b.z-z*b.y, z*b.x-x*b.z, x*b.y-y*b.x); }
    public Vec3 normalized() {
        double length = Math.sqrt(dot(this));
        if (length < 1e-14) throw new IllegalArgumentException("Cannot normalize zero vector");
        return scale(1 / length);
    }
}
