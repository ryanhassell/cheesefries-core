package org.realisticworldgen.planet.riverform;

/**
 * The knobs of {@link MeanderGrowthLaw} (design RIVER-TYPES-V2 4.0 L1, RT-R2a), as a pure value. The physics constants of the law
 * (Omega, Gamma, lambda0 = 11 W, the 75 degree cap, the 0.2 W step) are the design's numbers; the LOOK knobs are the seed
 * sinuosity, the spectral bandwidth, the migration rate, the width law's sigma and the step cap.
 *
 * <p>Sources (R4): Ferguson 1976 (disturbed periodic model: the AR(2) direction series), Leopold and Wolman 1960 (lambda0 = 11 W),
 * Howard and Knutson 1984 and Ikeda, Parker and Sawai 1981 (Omega -1, Gamma 2.5, the exponential kernel G), Eke, Parker and
 * Shimizu 2014 (wider at bends, width variability), Lewin and Brindle 1977 (a wall the channel bends against).
 *
 * @param lambdaW        seed wavelength lambda0 in channel widths (Leopold and Wolman 1960: 11)
 * @param bandwidth      relative spectral bandwidth of the AR(2) seed (Ferguson 1976: 0.3 to 0.6)
 * @param seedSinuosity  sinuosity of the seed, descent path plus disturbance (design: 1.05 to 1.1)
 * @param omega          local-curvature coefficient of R1 (Howard and Knutson 1984: -1)
 * @param gamma          upstream-convolution coefficient of R1 (Howard and Knutson 1984: 2.5)
 * @param friction       Darcy-type friction coefficient Cf of the kernel {@code G = exp(-2 Cf xi / D)}
 * @param widthToDepth   W/D of the reach, so the kernel's decay length is {@code D / (2 Cf) = W / (2 Cf W/D)}
 * @param kernelW        the design's kernel truncation, in channel widths (20). VALIDATED ONLY: the exponential kernel is evaluated by its
 *                       exact recursion (no truncation), so the value is not read by the law; kept so a caller can state the design's number
 * @param rate           migration rate: the displacement of a fully erodible straight-forward node per step, in W per unit R1
 * @param stepCapW       the largest displacement of any node in one step, in W (design: 0.2)
 * @param stopMoveW      the run stops when no node moved more than this in a step, in W (design: 0.01)
 * @param stopBand       width of the local stop's smoothstep on {@code K_s - k_loc} (design: 0.1)
 * @param maxSteps       N_MAX (design: 400)
 * @param nodeSpacingW   node spacing in W (design: 0.5)
 * @param seedSmooth     passes of the 1-2-1 smoothing of the descent path (removes the grid's own kinks)
 * @param taperNodes     nodes over which the seed disturbance rises from zero at either end of a segment
 * @param widthA         bend widening coefficient {@code a} of the width law (design: about 0.3)
 * @param widthCorrW     correlation length of the width AR(1), in W (design: 2 to 4)
 * @param widthSigma     sigma_w of the width law's lognormal factor (sized for an along-reach CV of 0.1 to 0.3)
 * @param widthMin       lower clamp of the width, in W_k (design: 0.6)
 * @param widthMax       upper clamp of the width, in W_k (design: 1.6)
 * @param singleValued   the single-valued mode of the legacy channel: the heading to the segment chord is capped
 * @param capDegrees     that cap (design: 75)
 * @param bankSigma      sigma of the lognormal sub-cell heterogeneity of the bank erodibility (the stored fields are coarse cells
 *                       of 10 to 50 W; clay plugs, root mats and cemented gravel vary bank strength by factors of several
 *                       within one: Thorne 1990, Motta et al. 2012). A LOOK knob, PROVISIONAL: 0 gives uniform banks
 * @param bankCorrW      correlation length of that heterogeneity, in W
 * @param easeRadiusW    apex radius in W above which migration is unimpeded (the roll-off runs smoothly from tightRadiusW to this)
 * @param seedAmplitudeSigma sigma of the lognormal wander of the seed's innovation size along the segment (PROVISIONAL LOOK)
 * @param seedWavelengthSigma sigma of the lognormal wander of the seed's dominant wavelength (PROVISIONAL LOOK)
 * @param seedCorrW      correlation length of both wanders, in W
 * @param tightRadiusW   apex radius in W at which migration has fallen to zero (Hickin and Nanson 1975: the rate peaks at 2 to 3 W
 *                       and declines for tighter bends; a LOOK knob inside that finding)
 * @param cutoffs        RT-R2b: neck and chute cutoffs, dated loop records and the 16 history snapshots. {@code false} is exactly
 *                       part 1 (RT-R2a): a node that would close a neck is held, a bend at the single-valued cap is held, and the
 *                       cutoff and snapshot lists stay empty (the revert proof of the cutoffs)
 * @param chuteRate      the law's chute probability per step for a bend of sinuosity 2.25 or more on banks of E 1 and supply
 *                       Phi .5 (Constantine and Dunne 2008; Micheli and Larsen 2011). PROVISIONAL (R4): never raised to pass RG-6
 */
public record MeanderGrowthOptions(double lambdaW, double bandwidth, double seedSinuosity, double omega, double gamma, double friction,
                                   double widthToDepth, double kernelW, double rate, double stepCapW, double stopMoveW,
                                   double stopBand, int maxSteps, double nodeSpacingW, int seedSmooth, int taperNodes,
                                   double widthA, double widthCorrW, double widthSigma, double widthMin, double widthMax,
                                   boolean singleValued, double capDegrees, double tightRadiusW, double bankSigma,
                                   double bankCorrW, double easeRadiusW, double seedAmplitudeSigma, double seedWavelengthSigma,
                                   double seedCorrW, boolean cutoffs, double chuteRate) {
    /** The law's chute probability, per step per bend at the reference sinuosity, E and supply (PROVISIONAL, see {@code chuteRate}). */
    public static final double CHUTE_RATE = .004;

    /** The production knobs, single-valued mode (the legacy channel). */
    public static final MeanderGrowthOptions DEFAULT = new MeanderGrowthOptions(11, .3, 1.07, -1, 2.5, .01, 20, 20, .1, .2, .01,
            .1, 400, .5, 6, 12, .3, 3, .2, .6, 1.6, true, 75, 1.8, 0, 6, 2.8, .4, .15, 12, true, CHUTE_RATE);

    /**
     * The full mode (no single-valued cap: loops, necks and cutoffs, the wave-3 overlay) with a migration clock of .3. The clock
     * is a LOOK knob: with .1, 400 steps of the law end young (measured, 50 seeds, K_s 2.4: reach sinuosity 1.65 and 1 cutoff
     * per segment at p50; .3 gives 2.7 and 14), so the lines keep their seed's small-scale wobble and the dominant bend
     * wavelength never takes over. The single-valued mode keeps .1: faster, its bends crowd the tight-bend limit and RG-3 fails.
     */
    public static final MeanderGrowthOptions FULL = DEFAULT.withSingleValued(false).withRate(.3);

    public MeanderGrowthOptions {
        if (!(lambdaW > 2) || !(bandwidth > .05 && bandwidth < 1.5) || !(seedSinuosity >= 1 && seedSinuosity < 1.5))
            throw new IllegalArgumentException("lambdaW, bandwidth or seedSinuosity out of range");
        if (!(friction > 0) || !(widthToDepth > 0) || !(kernelW >= 2) || !(rate >= 0) || !(stepCapW > 0) || !(stopMoveW >= 0))
            throw new IllegalArgumentException("friction, widthToDepth, kernelW, rate, stepCapW or stopMoveW out of range");
        if (!(stopBand > 0) || maxSteps < 0 || !(nodeSpacingW >= .25 && nodeSpacingW <= 2) || seedSmooth < 0 || taperNodes < 1)
            throw new IllegalArgumentException("stopBand, maxSteps, nodeSpacingW, seedSmooth or taperNodes out of range");
        if (!(widthMin > 0 && widthMin <= 1) || !(widthMax >= 1) || !(widthSigma >= 0) || !(widthCorrW > 0) || !(widthA >= 0)
                || !(capDegrees > 0 && capDegrees < 90) || !(tightRadiusW >= 1 && tightRadiusW < 4) || !(bankSigma >= 0) || !(bankCorrW > 0) || !(easeRadiusW > tightRadiusW) || !(seedAmplitudeSigma >= 0) || !(seedWavelengthSigma >= 0)
                || !(seedCorrW > 0) || !(chuteRate >= 0 && chuteRate <= 1))
            throw new IllegalArgumentException("width law or cap out of range");
    }

    /** Same knobs with a different step budget ({@code 0} freezes migration: the revert proof of the growth). */
    public MeanderGrowthOptions withMaxSteps(int steps) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, steps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma, seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with another seed sinuosity (1 draws no disturbance: relaxation only, the revert proof of the seeded bends). */
    public MeanderGrowthOptions withSeedSinuosity(double k) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, k, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma, seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with a different local-curvature coefficient (with {@code withGamma(0)}: the local-only revert proof). */
    public MeanderGrowthOptions withOmega(double o) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, o, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma,
                seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with a different convolution coefficient ({@code 0} drops the upstream term). */
    public MeanderGrowthOptions withGamma(double g) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, g, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma, seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    public MeanderGrowthOptions withSingleValued(boolean single) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, single, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma, seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    public MeanderGrowthOptions withWidthSigma(double sigma) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, sigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma, seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with a different wander of the seed's innovation size and wavelength (0, 0: a stationary AR(2) seed). */
    public MeanderGrowthOptions withSeedWander(double amplitudeSigma, double wavelengthSigma) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, amplitudeSigma,
                wavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with a different sub-cell bank heterogeneity (0: the four stored field terms alone make E). */
    public MeanderGrowthOptions withBankSigma(double sigma) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, sigma, bankCorrW, easeRadiusW, seedAmplitudeSigma,
                seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with a different relative spectral bandwidth of the AR(2) seed. */
    public MeanderGrowthOptions withBandwidth(double b) {
        return new MeanderGrowthOptions(lambdaW, b, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma,
                seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with a different migration rate. */
    public MeanderGrowthOptions withRate(double r) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, r,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma,
                seedWavelengthSigma, seedCorrW, cutoffs, chuteRate);
    }

    /** Same knobs with the cutoffs, records and snapshots switched (false: exactly part 1, the revert proof of RT-R2b). */
    public MeanderGrowthOptions withCutoffs(boolean on) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma,
                seedWavelengthSigma, seedCorrW, on, chuteRate);
    }

    /** Same knobs with a different chute probability (a test knob: the production law is {@link #CHUTE_RATE}). */
    public MeanderGrowthOptions withChuteRate(double rate) {
        return new MeanderGrowthOptions(lambdaW, bandwidth, seedSinuosity, omega, gamma, friction, widthToDepth, kernelW, this.rate,
                stepCapW, stopMoveW, stopBand, maxSteps, nodeSpacingW, seedSmooth, taperNodes, widthA, widthCorrW, widthSigma,
                widthMin, widthMax, singleValued, capDegrees, tightRadiusW, bankSigma, bankCorrW, easeRadiusW, seedAmplitudeSigma,
                seedWavelengthSigma, seedCorrW, cutoffs, rate);
    }
}
