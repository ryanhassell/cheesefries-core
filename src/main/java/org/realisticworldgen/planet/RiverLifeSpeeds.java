package org.realisticworldgen.planet;

/**
 * River-life speed thresholds in blocks per tick (design 3.9). Pure constants; thread safe.
 *
 * <p>Generation input from RL-38 on (duckweed and lily placement read {@link #DUCK_GROW} and {@link #LILY_MAX}): a change
 * needs an ALGORITHM_VERSION bump.</p>
 */
public final class RiverLifeSpeeds {
    public static final double LEAF_STILL=.004;
    public static final double DUCK_GROW=.010;
    public static final double DUCK_WASH=.016;
    public static final double LILY_MAX=.030;
    public static final double FISH_EASY=.030;
    public static final double FISH_HARD=.055;
    public static final double OTTER_CHASE_MAX=.085;
    public static final double OTTER_RIDE_MIN=.030;
    public static final double OTTER_RIDE_MAX=.085;
    /** Shelter factor e(s) for shelter class s = 0..3 (C18). */
    private static final double[] SHELTER_FACTOR={1.0,.80,.60,.40};

    private RiverLifeSpeeds() {}

    /** Shelter class {@code min(3, floor(shelter / .25))}; non-finite or negative shelter is class 0. */
    public static int shelterClass(double shelter) {
        if(!(shelter>0))return 0;
        return (int)Math.min(3,Math.floor(shelter/.25));
    }

    /** Shelter factor e(s); the class is clamped to 0..3. */
    public static double shelterFactor(int shelterClass) {
        return SHELTER_FACTOR[Math.max(0,Math.min(3,shelterClass))];
    }
}
