package org.realisticworldgen.planet.riverform;

/**
 * The floodplain switches and the four LOOK knobs of design RIVER-REALISM-FLOODPLAIN 3.2, as a pure value. Production code never reads
 * a system property: a candidate look is built by a tool through {@link #withHExtra}, {@link #withBluff}, {@link #withRimApproachEll}
 * and {@link #withLeveeCap}, and handed down as data.
 *
 * <p>Units: {@code hExtra} and {@code leveeCap} are METRES (one block = one metre); {@code bluff} is a share in [0, 1];
 * {@code rimApproachEll} is a length in bend lengths ({@code ell}, the half wavelength of the stem's bends; dimensionless).
 *
 * @param floodplainRoom the planner reads the floodplain room (4.1): {@code F_fp}, {@code H_r} in {@code open} and the apex check
 * @param plateauRim     the plateau rule keeps only the rim pinned (4.4); its own switch, judged separately from the floodplain
 * @param hExtra         allowance above today's 6 m at {@code gx = 1} (3.2 {@code H_EXTRA}; default 6 m, so 12 m at most; candidate 3 m)
 * @param bluff          share of the margin removed at a bend's outer apex (3.3; default .8; candidate 0, a smooth edge)
 * @param rimApproachEll the rim approach above the lip, in bend lengths (4.4; default 1.5; {@code +infinity} means the legacy
 *                       8-reach approach: {@code entrenchment >= .05} alone)
 * @param leveeCap       levee crest cap in metres on extension reaches (3.6, RRF-5; default 1.5; {@code NaN} means no cap, 2.6 m today)
 */
public record FloodplainOptions(boolean floodplainRoom, boolean plateauRim, double hExtra, double bluff, double rimApproachEll,
        double leveeCap) {
    /** Production default of {@code hExtra}, metres. */
    public static final double H_EXTRA = 6;
    /** Production default of {@code bluff}. */
    public static final double BLUFF = .8;
    /** Production default of {@code rimApproachEll}, in bend lengths. */
    public static final double RIM_APPROACH_ELL = 1.5;
    /** Production default of {@code leveeCap}, metres. */
    public static final double LEVEE_CAP = 1.5;

    /** Both switches off, default knobs: the planner reads RR-3d's room and rule exactly. */
    public static final FloodplainOptions OFF = new FloodplainOptions(false, false, H_EXTRA, BLUFF, RIM_APPROACH_ELL, LEVEE_CAP);
    /** Both switches on, the 3.2 defaults. */
    public static final FloodplainOptions ON = new FloodplainOptions(true, true, H_EXTRA, BLUFF, RIM_APPROACH_ELL, LEVEE_CAP);

    public FloodplainOptions {
        if (!(hExtra >= 0) || Double.isInfinite(hExtra)) throw new IllegalArgumentException("hExtra must be finite and >= 0: " + hExtra);
        if (!(bluff >= 0 && bluff <= 1)) throw new IllegalArgumentException("bluff must be in [0, 1]: " + bluff);
        if (!(rimApproachEll > 0)) throw new IllegalArgumentException("rimApproachEll must be > 0 (or +infinity): " + rimApproachEll);
        if (!Double.isNaN(leveeCap) && !(leveeCap >= 0 && !Double.isInfinite(leveeCap)))
            throw new IllegalArgumentException("leveeCap must be NaN (no cap) or finite and >= 0: " + leveeCap);
    }

    /** {@link #ON} when {@code on}, else {@link #OFF}. */
    public static FloodplainOptions of(boolean on) {
        return on ? ON : OFF;
    }

    /** Both switches set to {@code on} with the given look knobs left as they are. */
    public FloodplainOptions withSwitches(boolean room, boolean rim) {
        return new FloodplainOptions(room, rim, hExtra, bluff, rimApproachEll, leveeCap);
    }

    public FloodplainOptions withHExtra(double metres) {
        return new FloodplainOptions(floodplainRoom, plateauRim, metres, bluff, rimApproachEll, leveeCap);
    }

    public FloodplainOptions withBluff(double share) {
        return new FloodplainOptions(floodplainRoom, plateauRim, hExtra, share, rimApproachEll, leveeCap);
    }

    public FloodplainOptions withRimApproachEll(double bendLengths) {
        return new FloodplainOptions(floodplainRoom, plateauRim, hExtra, bluff, bendLengths, leveeCap);
    }

    /** {@code NaN} for no cap. */
    public FloodplainOptions withLeveeCap(double metres) {
        return new FloodplainOptions(floodplainRoom, plateauRim, hExtra, bluff, rimApproachEll, metres);
    }

    /** Whether the levee cap applies at all. */
    public boolean leveeCapped() {
        return !Double.isNaN(leveeCap);
    }
}
