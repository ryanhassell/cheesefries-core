package org.realisticworldgen.planet.season;

import java.util.function.DoubleSupplier;

/**
 * Crop growth by season (SEASONS.md 3.7 and 4.9 E12, SN-17). Pure rule, no Minecraft types: a crop or stem random tick that
 * would grow the plant is skipped with probability {@code 1 - p}, where {@code p} is {@link #growthChance(double)} of the
 * air temperature at the crop. At or below {@link #BASE_C} the chance is zero, so a temperate winter (about a week or more
 * of daily means under 5 C) stops growth, villager farms included. The rule only ever SKIPS a growth tick: it never kills a
 * crop and never removes a stage, so nothing a player built is undone by a season.
 *
 * <p>Greenhouse (E12): where sky light at the crop is below {@link #GREENHOUSE_SKY_BELOW} or block light is at least
 * {@link #GREENHOUSE_BLOCK_AT} the plant counts as sheltered and the air reads {@link #GREENHOUSE_BONUS_C} warmer.
 * A snow layer on or above the crop stops growth outright.</p>
 */
public final class CropSeason {
    /** Air temperature at or below which the growth chance is zero (C). */
    public static final double BASE_C = 5;
    /** Air temperature at or above which crops grow at the vanilla rate (C). */
    public static final double FULL_C = 15;
    /** Sky light at the crop under which the crop counts as roofed. */
    public static final int GREENHOUSE_SKY_BELOW = 10;
    /** Block light at the crop from which the crop counts as heated. */
    public static final int GREENHOUSE_BLOCK_AT = 12;
    /** Warmth a greenhouse adds (C). */
    public static final double GREENHOUSE_BONUS_C = 8;
    /** Game ticks the per-chunk-section temperature read is kept (server side). */
    public static final long CACHE_TICKS = 200;

    private CropSeason() {}

    /** The chance a growth tick is kept: {@code clamp((T - 5)/10, 0, 1)}; NaN reads as no growth. */
    public static double growthChance(double airCelsius) {
        if (!(airCelsius > BASE_C)) return 0;
        return Math.min(1, (airCelsius - BASE_C) / (FULL_C - BASE_C));
    }

    /** True when the light at the crop marks a greenhouse: roofed (sky light below 10) or heated (block light 12 or more). */
    public static boolean greenhouse(int skyLight, int blockLight) {
        return skyLight < GREENHOUSE_SKY_BELOW || blockLight >= GREENHOUSE_BLOCK_AT;
    }

    /** The temperature the crop feels: the air plus the greenhouse bonus. */
    public static double effectiveCelsius(double airCelsius, int skyLight, int blockLight) {
        return greenhouse(skyLight, blockLight) ? airCelsius + GREENHOUSE_BONUS_C : airCelsius;
    }

    /**
     * Whether a growth tick is skipped. {@code roll} is a uniform draw in [0, 1) and is read only when the chance is
     * neither 0 nor 1. Snow covering the crop always skips.
     */
    public static boolean skipsGrowth(double airCelsius, int skyLight, int blockLight, boolean snowCovered, DoubleSupplier roll) {
        if (snowCovered) return true;
        double p = growthChance(effectiveCelsius(airCelsius, skyLight, blockLight));
        if (p <= 0) return true;
        if (p >= 1) return false;
        return roll.getAsDouble() >= p;
    }
}
