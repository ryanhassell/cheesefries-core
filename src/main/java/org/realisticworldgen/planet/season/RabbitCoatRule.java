package org.realisticworldgen.planet.season;

/**
 * The rabbit's winter coat (SEASONS 3.7 and 4.9 E11, SN-16c), in its pure form. In a cell whose coldest daily mean is below
 * {@link #COLD_CELL_C} a rabbit wears the white coat from local phase {@code .70} (early winter) through {@code .12} (the next
 * spring), the whole window shifted by up to {@link #JITTER} per rabbit so a warren does not change in one tick. Only rabbits
 * that are BROWN or WHITE are touched; the coat a rabbit was born with is kept so it can be put back. Imports nothing from
 * Minecraft: the variants are the strings {@link #BROWN} and {@link #WHITE} (their serialized names).
 */
public final class RabbitCoatRule {
    /** A cell whose coldest daily mean is below this has snow country winters. */
    public static final double COLD_CELL_C = 0;
    /** The white coat begins here (local phase), shifted per rabbit. */
    public static final double WHITE_FROM = .70;
    /** The white coat ends here (local phase), shifted per rabbit. */
    public static final double WHITE_UNTIL = .12;
    /** Per-rabbit shift of the window, either way. */
    public static final double JITTER = .04;
    /** Game ticks between one rabbit's checks. */
    public static final int CHECK_TICKS = 1200;

    public static final String BROWN = "brown", WHITE = "white";

    /** What to do with a rabbit. */
    public enum Action {
        /** Leave the rabbit as it is. */
        KEEP,
        /** Turn it white and remember its coat. */
        TURN_WHITE,
        /** Put its remembered coat back and forget it. */
        RESTORE,
        /** Forget a remembered coat (the rabbit is no longer brown or white; leave its variant alone). */
        FORGET
    }

    private RabbitCoatRule() {}

    /** The rabbit's own shift of the window, in [-JITTER, JITTER], from 64 bits of its identity. */
    public static double offsetOf(long identityBits) {
        long h = identityBits * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        double unit = ((h >>> 11) & ((1L << 53) - 1)) / (double) (1L << 53);
        return (unit * 2 - 1) * JITTER;
    }

    /** True while a rabbit with this shift is inside its white-coat window at this local phase. */
    public static boolean inWindow(double localPhase, double offset) {
        return SeasonCoat.inWindow(localPhase, offset, WHITE_FROM, WHITE_UNTIL);
    }

    /** True when the cell is cold enough for a white winter. */
    public static boolean snowCountry(double coldestDailyMeanC) {return coldestDailyMeanC < COLD_CELL_C;}

    /** Whether a rabbit should wear white now. */
    public static boolean wantsWhite(double localPhase, double coldestDailyMeanC, double offset) {
        return snowCountry(coldestDailyMeanC) && inWindow(localPhase, offset);
    }

    /**
     * @param variant  the rabbit's variant by serialized name
     * @param original the remembered original coat, or null/empty when the mod never changed this rabbit
     */
    public static Action decide(String variant, String original, boolean wantsWhite) {
        boolean tagged = original != null && !original.isEmpty();
        boolean brown = BROWN.equals(variant), white = WHITE.equals(variant);
        if (!brown && !white) return tagged ? Action.FORGET : Action.KEEP;
        if (wantsWhite) return brown ? Action.TURN_WHITE : Action.KEEP;
        // not white now: only a rabbit this mod whitened goes back; a born-white rabbit stays white
        if (white && tagged) return Action.RESTORE;
        return tagged ? Action.FORGET : Action.KEEP;
    }

    /** The coat to put back: the remembered one when it is brown or white, else brown. */
    public static String restoredCoat(String original) {return WHITE.equals(original) ? WHITE : BROWN;}
}
