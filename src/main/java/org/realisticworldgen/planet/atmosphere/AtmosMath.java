package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Noise;

/**
 * Pure numeric helpers for the atmosphere model (design section 2 and 3.1): clamping, the saturation curve,
 * relative humidity, the wind rotations, stateless stream hashing and the inverse-CDF Poisson draw.
 *
 * <p>Imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Every transcendental call uses
 * {@link StrictMath}. Nothing in this class throws on a numeric range: out-of-range inputs are clamped or mapped to
 * a documented neutral value.
 */
public final class AtmosMath {
    private AtmosMath() {}

    /** Vapour-storage scale of the saturation curve (CAL, starting value 1.0). */
    public static final double KW = 1.0;

    /** Upper bound on the saturation ratio returned by {@link #rh}; supersaturation above this is not meaningful. */
    public static final double RH_MAX = 100.0;

    /** Largest count {@link #poissonInverse} can return. */
    public static final int POISSON_CAP = 64;

    /** Means at or above this return {@link #POISSON_CAP} directly (the probability mass below the cap is zero). */
    private static final double POISSON_MEAN_SATURATED = 700.0;

    /** Multiplier of the step index inside a hash key. */
    private static final long STEP_MULT = 0x9E3779B97F4A7C15L;

    /** Multiplier of the cell or candidate index inside a hash key. */
    private static final long INDEX_MULT = 0xC2B2AE3D27D4EB4FL;

    /** Hash streams (one per independent random draw in the model). Pairwise distinct. */
    public static final long SYS = 0x5A7F1C3E9B2D4801L;
    public static final long CELL = 0x1D8E6B04C7A93F12L;
    public static final long CAND = 0x7C2B9F5D0E4A6813L;
    public static final long LIFE = 0xB49E2A77D1C05E36L;
    public static final long RADIUS = 0x2F6D83C1A0B7E549L;
    public static final long SPLIT = 0xE3A17D52C98B0467L;
    public static final long FLASH = 0x9B0C4E8F21D67A3BL;
    public static final long DAUGHTER = 0x4C78A2E5FB13D09EL;
    public static final long LOBE = 0xD152F9B03A6E8C71L;
    public static final long PERT = 0x67E0B3D94C2F1A85L;

    /** A two-component horizontal vector (x east, z south). */
    public record Vec2(double x, double z) {}

    /**
     * Clamps {@code x} to [{@code lo}, {@code hi}]. NaN maps to {@code lo}, so the result is always in range
     * (provided {@code lo <= hi}).
     */
    public static double clamp(double x, double lo, double hi) {
        if (Double.isNaN(x)) {
            return lo;
        }
        if (x < lo) {
            return lo;
        }
        return x > hi ? hi : x;
    }

    /** {@code smooth(x) = Noise.smooth(clamp(x, 0, 1))}: the C2 smoothstep of the clamped argument. */
    public static double smooth(double x) {
        return Noise.smooth(clamp(x, 0, 1));
    }

    /**
     * Soft limit {@code cap * tanh(x / cap)}: odd, monotone, and strictly below {@code cap} in magnitude for finite
     * {@code x}. A NaN input or a non-positive cap gives 0. An infinite cap returns {@code x} unchanged.
     */
    public static double softLimit(double x, double cap) {
        if (Double.isNaN(x) || !(cap > 0)) {
            return 0;
        }
        if (Double.isInfinite(cap)) {
            return x;
        }
        return cap * StrictMath.tanh(x / cap);
    }

    /**
     * Saturation vapour capacity in ledger millimetres: {@code min(150, KW * 35 * exp(0.065 * (T - 15)))}.
     * Temperature is clamped to [-200, 200] °C first, so the result is always finite and positive for finite input.
     * NaN gives 0.
     */
    public static double qs(double tC) {
        if (Double.isNaN(tC)) {
            return 0;
        }
        double t = clamp(tC, -200, 200);
        return Math.min(150.0, KW * 35.0 * StrictMath.exp(0.065 * (t - 15.0)));
    }

    /**
     * Relative humidity {@code Q / qs(T)}, clamped to [0, {@link #RH_MAX}]. Negative vapour counts as 0. A NaN vapour
     * value or a non-positive capacity gives 0.
     */
    public static double rh(double q, double tC) {
        double cap = qs(tC);
        if (Double.isNaN(q) || !(cap > 0)) {
            return 0;
        }
        return clamp(Math.max(0, q) / cap, 0, RH_MAX);
    }

    /** Clockwise quarter turn in the horizontal plane: {@code (x, z) -> (-z, x)}. */
    public static Vec2 cw(double x, double z) {
        return new Vec2(-z, x);
    }

    /** Counter-clockwise quarter turn: {@code (x, z) -> (z, -x)}. Inverse of {@link #cw}. */
    public static Vec2 ccw(double x, double z) {
        return new Vec2(z, -x);
    }

    /**
     * Uniform draw in [0, 1) from {@code Noise.unit(seed ^ stream ^ step * K1 ^ index * K2)}. Stateless: the same
     * arguments always give the same value, and changing any single argument changes the hash input.
     */
    public static double unit(long seed, long stream, long step, long index) {
        return Noise.unit(key(seed, stream, step, index));
    }

    /** The 64-bit hash of the same key as {@link #unit}: {@code Noise.mix(seed ^ stream ^ step * K1 ^ index * K2)}. */
    public static long mixId(long seed, long stream, long step, long index) {
        return Noise.mix(key(seed, stream, step, index));
    }

    private static long key(long seed, long stream, long step, long index) {
        return seed ^ stream ^ (step * STEP_MULT) ^ (index * INDEX_MULT);
    }

    /**
     * Poisson count by inverse CDF: the smallest {@code k} with {@code F(k) >= u}, capped at {@link #POISSON_CAP}.
     * {@code u} is clamped to [0, 1); NaN gives 0. A mean that is not positive (or NaN) gives 0; a mean at or above
     * {@value #POISSON_MEAN_SATURATED} gives the cap.
     */
    public static int poissonInverse(double mean, double u) {
        if (Double.isNaN(mean) || mean <= 0) {
            return 0;
        }
        if (mean >= POISSON_MEAN_SATURATED) {
            return POISSON_CAP;
        }
        double uc = Double.isNaN(u) ? 0 : clamp(u, 0, Math.nextDown(1.0));
        double p = StrictMath.exp(-mean);
        double cdf = p;
        int k = 0;
        while (uc > cdf && k < POISSON_CAP) {
            k++;
            p *= mean / k;
            cdf += p;
        }
        return k;
    }
}
