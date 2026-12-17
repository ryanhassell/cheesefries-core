package org.realisticworldgen.planet.atmosphere;

/**
 * The phase helpers of the vortex records, shared by the stepper, the sampler and the client (SEVERE-VORTICES 1.1, 1.2 and
 * 4, task SV-1). Pure: no Minecraft imports, {@link StrictMath} for every transcendental call.
 *
 * <p><b>Band phase.</b> A cyclone's rainbands and virtual cells turn with the INTEGRATED phase {@code Φb}: the stepper adds
 * {@code ωb · Δt} each step ({@link #advance}) and never uses {@code ωb · t} with absolute {@code t}, so a change of
 * {@code vmax} or {@code rmw} changes the rotation rate going forward and never jumps the arms. The record carries
 * {@code Φb} mod 2π in {@code phaseQ} (256 steps, {@link #phaseQ}). The client unwraps it by id ({@link #unwrap}: continuity
 * between held frames, which advance by far less than half a turn), interpolates the unwrapped value
 * ({@link #interpolate}) and, past the newest frame {@code t_k}, extrapolates with {@code ωb · (t - t_k)}
 * ({@link #extrapolate}), {@code ωb} recomputed from the record's quantised {@code vmaxQ}, {@code sizeQ} and
 * {@code shapeQ} ({@link #omega(VortexRec)}).
 *
 * <p><b>Tornado wobble.</b> The wobble is a pure function of {@code idLow}, the age {@code t - birthTick} (an integer
 * difference, never absolute {@code t} in a float) and the core radius, in {@code double} with {@link StrictMath}:
 * {@link #wobbleOffset}. Its period (300 to 900 ticks) and phase come from {@code idLow} only. The stepper and the client use
 * the same radius, the record's quantised {@code sizeQ / 16}, so they agree to the bit.
 */
public final class VortexPhase {
    private VortexPhase() {}

    public static final double TWO_PI = 2.0 * StrictMath.PI;

    /** Steps of the quantised band phase. */
    public static final int PHASE_STEPS = 256;

    /** Wobble period range, ticks. */
    public static final int WOBBLE_PERIOD_MIN = 300, WOBBLE_PERIOD_MAX = 900;

    /** The band-rotation law: {@code ωb = BAND_OMEGA_SHARE * V(2 rmw) / (2 rmw)}. */
    public static final double BAND_OMEGA_SHARE = 0.3;

    private static final double TICKS_PER_SECOND = 20.0;

    // ---- band phase ----

    /**
     * The band angular rate, radians per TICK: {@code 0.3 * V(2 rmw) / (2 rmw)} with {@code V} the Holland profile, in the
     * model's m/s ≡ blocks per second (the sampler's units), divided by 20 ticks per second. Zero for non-positive input.
     */
    public static double bandOmega(double vmax, double rmw, double b) {
        if (!(vmax > 0) || !(rmw > 0) || !(b > 0)) return 0.0;
        double r = 2.0 * rmw;
        return BAND_OMEGA_SHARE * HollandProfile.speed(r, vmax, rmw, b) / r / TICKS_PER_SECOND;
    }

    /** {@code ωb} of a record, from its quantised {@code vmaxQ}, {@code sizeQ} and {@code shapeQ} (radians per tick). */
    public static double omega(VortexRec r) {
        return bandOmega(r.vmax(), r.rmw(), r.shapeB());
    }

    /** {@code phi} wrapped to [0, 2π). */
    public static double wrap(double phi) {
        if (!Double.isFinite(phi)) return 0.0;
        double w = phi - TWO_PI * StrictMath.floor(phi / TWO_PI);
        return w >= TWO_PI || w < 0 ? 0.0 : w;
    }

    /** The integrated phase after {@code ticks}: {@code wrap(phi + omega * ticks)}. The stepper calls it once per step. */
    public static double advance(double phi, double omegaPerTick, long ticks) {
        return wrap(phi + omegaPerTick * ticks);
    }

    /** The u8 code of a phase: {@code round(wrap(phi) / (2π / 256))} mod 256. */
    public static int phaseQ(double phi) {
        long q = Math.round(wrap(phi) / (TWO_PI / PHASE_STEPS));
        return (int) (q & (PHASE_STEPS - 1));
    }

    /** The phase of a code, radians in [0, 2π). */
    public static double phaseOfQ(int q) {
        return (q & (PHASE_STEPS - 1)) * (TWO_PI / PHASE_STEPS);
    }

    /**
     * Unwraps the code {@code q} against the previous unwrapped value of the same id: the value congruent to the code that
     * lies within half a turn of {@code previousUnwrapped}. Continuous as long as frames advance by under half a turn.
     */
    public static double unwrap(double previousUnwrapped, int q) {
        double base = phaseOfQ(q);
        double k = Math.rint((previousUnwrapped - base) / TWO_PI);
        return base + TWO_PI * k;
    }

    /** Linear interpolation of two unwrapped phases, {@code f} in [0, 1]. */
    public static double interpolate(double unwrapped0, double unwrapped1, double f) {
        return unwrapped0 + (unwrapped1 - unwrapped0) * f;
    }

    /** Past the newest frame: {@code unwrappedK + omega * (t - t_k)}, with {@code dtTicks = t - t_k}. */
    public static double extrapolate(double unwrappedK, double omegaPerTick, double dtTicks) {
        return unwrappedK + omegaPerTick * dtTicks;
    }

    // ---- tornado wobble ----

    /** A 32-bit mix of an id (the murmur3 finaliser), so a period and a phase can be drawn from {@code idLow} alone. */
    static int mix32(int id) {
        int h = id;
        h ^= h >>> 16;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        h *= 0xC2B2AE35;
        h ^= h >>> 16;
        return h;
    }

    /** The wobble period, ticks, 300 to 900, from {@code idLow} only. */
    public static int wobblePeriod(int idLow) {
        int span = WOBBLE_PERIOD_MAX - WOBBLE_PERIOD_MIN + 1;
        return WOBBLE_PERIOD_MIN + Math.floorMod(mix32(idLow ^ 0x5BD1E995), span);
    }

    /** The wobble phase, radians in [0, 2π), from {@code idLow} only. */
    public static double wobblePhase(int idLow) {
        int h = mix32(idLow ^ 0x1B873593) >>> 16;
        return h * (TWO_PI / 65_536.0);
    }

    /**
     * The wobble offset {@code {dx, dz}} in blocks: {@code 0.5 * rc * (sin(2π age / P + φ), cos(2π age / P + φ))} with
     * {@code age = t - birthTick} taken as an integer difference first and reduced modulo the period, so the argument stays
     * small however long the world has run. {@code rc} is the core radius in blocks (the record's quantised one, on both
     * sides).
     */
    public static double[] wobbleOffset(int idLow, long t, long birthTick, double rc) {
        return wobbleOffsetOfAge(idLow, t - birthTick, rc);
    }

    /** As {@link #wobbleOffset}, from the age in ticks. */
    public static double[] wobbleOffsetOfAge(int idLow, long ageTicks, double rc) {
        int period = wobblePeriod(idLow);
        long inPeriod = Math.floorMod(ageTicks, (long) period);
        double angle = TWO_PI * inPeriod / period + wobblePhase(idLow);
        double amp = 0.5 * rc;
        return new double[] {amp * StrictMath.sin(angle), amp * StrictMath.cos(angle)};
    }

    /** The wobble offset of a tornado record at weather tick {@code t} of a frame whose tick is {@code frameTick}: age {@code 4 * ageQ + (t - frameTick)}. */
    public static double[] wobbleOffset(VortexRec r, long frameTick, long t) {
        long birthTick = frameTick - (long) (r.ageQ() * VortexRec.TICK_STEP);
        return wobbleOffset(r.idLow(), t, birthTick, r.rc());
    }
}
