package org.realisticworldgen.planet.riverform;

/**
 * Design section 3.5: discharge ramp along a head reach, and the width, depth and speed laws from the first block to the river.
 * Pure static functions, StrictMath only. The ONLY home of these formulas.
 *
 * <p>Units, used by every method: discharge {@code Q} and accumulation {@code acc} are in drainage-accumulation cells (the
 * unit of the {@code acc} in {@code RiverNetwork}); {@code bar} is the channel threshold in the same unit
 * ({@code 5 / riverDensity}); widths are HALF widths in blocks (the {@code h} of {@code RiverNetwork}; the full width is
 * {@code 2h}: a reach at {@code bar} is 6.7 blocks wide, half width 3.35); depths are blocks; {@code t} is the arc fraction
 * along a reach in [0, 1]; {@code character} is the per-reach rock, slope and climate width factor (dimensionless, about .5 to
 * 1.7, stored per reach).
 */
public final class HydraulicLaw {
    private HydraulicLaw() {}

    /** The law's leading coefficient and exponent: w = 1.15 Q^.54 (research A3, b about .5). */
    public static final double WIDTH_COEFF = 1.15, WIDTH_EXP = .54;
    /** The constant width term of today's law; the new law fades it in over {@link #Q_FULL_BARS} bars. */
    public static final double WIDTH_BASE = 2.4;
    /** The discharge, in bars, at which the law equals today's hydraulic width (and every factor is exactly 1). */
    public static final double Q_FULL_BARS = 3;
    /** The rill's own HALF-width floor, metres (a full width of 1.6). */
    public static final double H_RILL = .8;
    /** Water depth kept where a head is narrowest (one block over the bed) and the depth exponent {@code d ~ Q^.4}. */
    public static final double HEAD_DEPTH = 1.05, DEPTH_EXP = .4;
    /** Runoff share: {@code Qe = .05 bar} absolute. */
    public static final double RUNOFF_BARS = .05;
    /** Rapid pinch (the pinch at RiverNetwork :1028): never narrower than this half width, never wider than the reach. */
    public static final double RAPID_PINCH_FLOOR = 2.2, RAPID_PINCH = .28;

    /** The channel threshold {@code bar = 5 / riverDensity}. */
    public static double bar(double riverDensity) {
        return 5 / riverDensity;
    }

    /** Today's hydraulic half width {@code 2.4 + 1.15 acc^.54 character}, before the engine caps ({@code RiverNetwork.java:496}). */
    public static double legacyHalfWidth(double acc, double character) {
        return WIDTH_BASE + WIDTH_COEFF * StrictMath.pow(Math.max(acc, 0), WIDTH_EXP) * character;
    }

    /** {@code law(Q) = 1.15 Q^.54 character + 2.4 smooth(clamp(Q / Q_FULL, 0, 1))}: the hydraulic HALF width in blocks. For
     *  {@code Q >= 3 bar} it equals {@link #legacyHalfWidth}. */
    public static double halfWidth(double q, double character, double bar) {
        double qq = Math.max(q, 0);
        return WIDTH_COEFF * StrictMath.pow(qq, WIDTH_EXP) * character
                + WIDTH_BASE * RiverMath.smooth(qq / (Q_FULL_BARS * bar));
    }

    /** The runoff share {@code e = min(1, .05 bar / acc)} (3.2) of a head reach's accumulation. */
    public static double runoffShare(double acc, double bar) {
        return acc <= 0 ? 1 : Math.min(1, RUNOFF_BARS * bar / acc);
    }

    /** {@code Q_r(t) = Qe + (acc - Qe) t} on a head reach (no traced inflow), {@code Qe = e acc}. Every other reach uses {@code acc}. */
    public static double headDischarge(double t, double acc, double e) {
        double qe = e * acc;
        return qe + (acc - qe) * RiverMath.clamp(t, 0, 1);
    }

    /** On a fall reach the ramp completes before the lip: {@code t' = min(1, t reachMeters / max(2, toLip))}. */
    public static double plungeRamp(double t, double reachMeters, double toLip) {
        return Math.min(1, t * reachMeters / Math.max(2, toLip));
    }

    /** Rill flow: 0 at the source, {@code Qe} at the head: {@code Q = Qe k / n} for cell {@code k} of {@code n}. */
    public static double rillDischarge(double qe, int k, int n) {
        return n <= 0 ? qe : qe * RiverMath.clamp((double) k / n, 0, 1);
    }

    /** {@code clamp(law(Q) / chWidth, H_RILL / chWidth, 1)}: the fraction of the reach half width {@code chWidth} that is wet at
     *  discharge {@code q}. The lower bound is itself capped at 1 for a reach narrower than the rill floor. */
    public static double widthFactor(double q, double chWidth, double character, double bar) {
        double lo = Math.min(1, H_RILL / chWidth);
        return RiverMath.clamp(halfWidth(q, character, bar) / chWidth, lo, 1);
    }

    /** {@code f_start(r, t)} with {@code Q = Q_r(t)}: see {@link #widthFactor}. */
    public static double startFactor(double qrt, double chWidth, double character, double bar) {
        return widthFactor(qrt, chWidth, character, bar);
    }

    /** {@code f_end(r)}: the factor at the reach's own end, discharge {@code acc_r}. */
    public static double endFactor(double acc, double chWidth, double character, double bar) {
        return widthFactor(acc, chWidth, character, bar);
    }

    /** {@code f(r, t) = lerp(f_start(r, t), f_end(down(r)), smooth(t))}. {@code hw = width x f}. At {@code t = 1} it is exactly
     *  {@code fEndDown}, so with {@code width} tapering to the downstream width nothing steps at a node. */
    public static double factor(double fStart, double fEndDown, double t) {
        return RiverMath.lerp(fStart, fEndDown, RiverMath.smooth(t));
    }

    /** The rapid pinch {@code max(min(2.2, width), width (1 - .28 rapid))}: never widens a narrow creek. */
    public static double rapidPinch(double width, double rapid) {
        return Math.max(Math.min(RAPID_PINCH_FLOOR, width), width * (1 - RAPID_PINCH * rapid));
    }

    /** The depth multiplier of a head reach: {@code max(HEAD_DEPTH / depth, (Q_r(t) / acc_r)^.4)}. Multiply the reach depth by it. */
    public static double headDepthFactor(double depth, double qrt, double acc) {
        if (acc <= 0 || depth <= 0) return 1;
        return Math.max(HEAD_DEPTH / depth, StrictMath.pow(RiverMath.clamp(qrt / acc, 0, 1), DEPTH_EXP));
    }

    /** The one discharge: {@code discharge(e, t) = Q_r(t) x share(e, t)}. */
    public static double discharge(double qrt, double share) {
        return qrt * share;
    }
}
