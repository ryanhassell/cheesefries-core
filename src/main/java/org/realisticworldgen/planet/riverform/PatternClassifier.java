package org.realisticworldgen.planet.riverform;

/**
 * Design section 4.1: one continuum of channel pattern with ten labels. Pure and stateless; StrictMath only. The classifier turns
 * the existing per-reach inputs into four CONTINUOUS scores (planned sinuosity {@code K_t}, anabranching {@code an}, wandering
 * {@code wd}, islands {@code isl}); geometry reads only those, and the {@link Label} is for tests, pictures, fauna and commands.
 *
 * <p>Units: {@code slope} is the SMOOTHED water-surface slope in metres per metre (the caller smooths the node-grade fall along the
 * stem, +-2 reaches, weights 1 2 3 2 1); {@code W} and {@code D} are the FULL channel width ({@code 2 h}) and the depth in blocks;
 * {@code acc} and {@code bar} are in drainage-accumulation cells; every other input is the dimensionless 0 to 1 score of its
 * source ({@code braid}, {@code anast}, {@code hard}, {@code coarse}, {@code moisture}).
 */
public final class PatternClassifier {
    private PatternClassifier() {}

    /** The inputs of one reach. {@code unitReach} and {@code unitAn} are the hashed draws in [0, 1) of the reach ({@code m_r} and the
     *  anabranching event gate); they are inputs so the scores stay pure functions of their arguments. */
    public record Inputs(double slope, double W, double D, double acc, double bar, double braid, double anast, double hard,
                         double coarse, double moisture, double unitReach, double unitAn) {}

    /** The four continuous scores and the label of the UNSMOOTHED reach ({@link RiverPlanform} smooths along the stem and
     *  relabels with {@link #label}). */
    public record Scores(double Kt, double an, double wd, double isl, Label label) {}

    /** The research F11 anchors: {@code (S, K)} pairs, S descending. K is {@code 1.05} above the first and {@code 2.5} below the last. */
    public static final double[] ANCHOR_S = {.02, .01, .003, .001, .0003, .0001};
    public static final double[] ANCHOR_K = {1.05, 1.25, 1.5, 1.8, 2.3, 2.5};
    /** The slope floor of the classifier. */
    public static final double S_MIN = 1e-5;
    /** The most the anchor table may shift in log10 S (a factor 3). */
    public static final double MAX_SHIFT_LOG10 = StrictMath.log10(3);

    /** {@code Kfree(S)}: piecewise linear in log10 S through the anchors, with the whole table shifted by {@code shiftLog10}
     *  (a positive shift moves every anchor to a larger S, so a given S reads the K of a gentler slope). */
    public static double kFree(double slope, double shiftLog10) {
        double ls = StrictMath.log10(Math.max(S_MIN, slope)) - shiftLog10;
        int n = ANCHOR_S.length;
        double first = StrictMath.log10(ANCHOR_S[0]), last = StrictMath.log10(ANCHOR_S[n - 1]);
        if (ls >= first) return ANCHOR_K[0];
        if (ls <= last) return ANCHOR_K[n - 1];
        for (int i = 0; i + 1 < n; i++) {
            double a = StrictMath.log10(ANCHOR_S[i]), b = StrictMath.log10(ANCHOR_S[i + 1]);
            if (ls <= a && ls >= b) return RiverMath.lerp(ANCHOR_K[i], ANCHOR_K[i + 1], (a - ls) / (a - b));
        }
        return ANCHOR_K[n - 1];
    }

    /** Bank cohesion {@code c = clamp(.5 (1 - coarse) + .5 smooth((moisture - .35) / .35), 0, 1)}: fines and roots. */
    public static double cohesion(double coarse, double moisture) {
        return RiverMath.clamp(.5 * (1 - coarse) + .5 * RiverMath.smooth((moisture - .35) / .35), 0, 1);
    }

    /** Bedrock keeps rivers straight: {@code 1 - smooth((hard - .55) / .30)}. */
    public static double hardFactor(double hard) {
        return 1 - RiverMath.smooth((hard - .55) / .30);
    }

    /** The hashed per-reach multiplier {@code m_r = .75 + .90 u^3}, .75 to 1.65, median .86. */
    public static double reachMultiplier(double unitReach) {
        return .75 + .90 * unitReach * unitReach * unitReach;
    }

    /** {@code bump(S; lo, hi)}: 0 below {@code lo / 2}, rising smoothly to 1 at {@code lo}, 1 up to {@code hi}, falling smoothly to 0 at
     *  {@code 1.5 hi}. (The design names the function without defining it; this is the one smooth plateau of that range.) */
    public static double bump(double s, double lo, double hi) {
        return RiverMath.smooth((s - .5 * lo) / (.5 * lo)) * (1 - RiverMath.smooth((s - hi) / (.5 * hi)));
    }

    /** The planned sinuosity of a reach BEFORE smoothing along its stem; this is the {@code provisionalK} of RR-12 (same formula, the
     *  provisional inputs it has before the channel is traced). Always at least 1. */
    public static double provisionalK(Inputs in, double shiftLog10) {
        double c = cohesion(in.coarse, in.moisture);
        double kfree = kFree(in.slope, shiftLog10);
        double k = 1 + (kfree - 1) * (.55 + .45 * c) * hardFactor(in.hard) * (1 - in.braid) * (1 - .5 * in.anast)
                * reachMultiplier(in.unitReach);
        return Math.max(1, k);
    }

    /** All four scores and the label of one reach, unsmoothed. */
    public static Scores classify(Inputs in, double shiftLog10) {
        double c = cohesion(in.coarse, in.moisture);
        double kt = provisionalK(in, shiftLog10);
        double an = (1 - in.braid) * (1 - in.anast) * RiverMath.smooth((c - .4) / .3) * bump(in.slope, .0005, .004)
                * RiverMath.smooth((in.acc / in.bar - 10) / 30) * (in.unitAn < .4 ? 1 : 0);
        double wd = RiverMath.smooth((in.braid - .15) / .1) * (1 - RiverMath.smooth((in.braid - .35) / .1))
                * RiverMath.smooth((kt - 1.15) / .2);
        double isl = RiverMath.smooth((in.moisture - .45) / .15) * (.4 + .6 * c);
        return new Scores(kt, an, wd, isl, label(in, kt, an, wd, isl));
    }

    /** The label of the table in 4.1 (first match), from scores that may have been smoothed along the stem. A pinned reach is
     *  labelled STRAIGHT by the caller. {@code kt} stands for the REALISED K until the planform is built; the bands are
     *  {@code < 1.05} STRAIGHT, {@code < 1.3} SINUOUS, {@code < 2.0} MEANDERING, else TORTUOUS. */
    public static Label label(Inputs in, double kt, double an, double wd, double isl) {
        if (in.braid >= .35) return isl >= .3 ? Label.ISLAND_BRAIDED : Label.BRAIDED;
        if (in.anast >= .3) return Label.ANASTOMOSED;
        if (an >= .3) return Label.ANABRANCHING;
        if (wd >= .3) return Label.WANDERING;
        if (kt < 1.15 && in.D > 0 && in.W / in.D > 20 && in.coarse >= .4) return Label.ALTERNATING_BARS;
        if (kt < 1.05) return Label.STRAIGHT;
        if (kt < 1.3) return Label.SINUOUS;
        if (kt < 2.0) return Label.MEANDERING;
        return Label.TORTUOUS;
    }
}
