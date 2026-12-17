package org.realisticworldgen.planet.riverform;

/**
 * Small pure helpers shared by every class in {@code planet/riverform}. Everything here is exact integer or
 * IEEE arithmetic plus {@code StrictMath}, so results are bit-identical across machines and JVMs.
 */
public final class RiverMath {
    private RiverMath() {}

    /** Cubic smoothstep {@code t^2 (3 - 2t)} of {@code t} clamped to [0, 1]. This is the {@code smooth} of the river-realism design
     *  (not {@code Noise.smooth}, which is the quintic): the numbers of design section 3.5 are reproduced with it. */
    public static double smooth(double t) {
        double k = t < 0 ? 0 : t > 1 ? 1 : t;
        return k * k * (3 - 2 * k);
    }

    public static double clamp(double x, double min, double max) {
        return x < min ? min : x > max ? max : x;
    }

    public static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** SplitMix64 finaliser: a bijective, well-mixed 64-bit hash. */
    public static long mix(long v) {
        long z = v;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** A deterministic uniform draw in [0, 1) from a seed, two integer keys and a salt. Pure, order independent. */
    public static double unit(long seed, long a, long b, int salt) {
        long h = mix(seed + mix(a * 0x9E3779B97F4A7C15L + mix(b * 0xC2B2AE3D27D4EB4FL + salt)));
        return (h >>> 11) * 0x1.0p-53;
    }
}
