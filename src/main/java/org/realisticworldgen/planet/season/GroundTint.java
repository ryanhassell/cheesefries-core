package org.realisticworldgen.planet.season;

import java.util.List;

public final class GroundTint {
    private GroundTint() {}

    /** The week temperature at and below which the grass is fully straw (SN-3c tuning, a function of {@code tWeek}). */
    public static final double GRASS_STRAW_TWEEK_C = -8.5;
    /** Width of the ramp above {@link #GRASS_STRAW_TWEEK_C} over which the straw fades out, in C. */
    public static final double DORMANCY_RAMP_C = 1.0;
    /** The drought law: none at this wetRatio and above, full {@link #DROUGHT_RAMP} below it. */
    public static final double DROUGHT_WET_ONSET = 0.5, DROUGHT_RAMP = 0.35;
    /** Discrete steps of each amount (0, 1/4, 1/2, 3/4, 1). */
    public static final int STEPS = 4;

    /** The savanna dry-season khaki the drought steps the grass toward. */
    public static final int KHAKI_RGB = 0xBCA45E;
    /** SN-15b spring flush: the fresh green the grass steps toward, the share of the way at full flush, and the tau window (SN-3c scale). */
    public static final int FLUSH_RGB = 0x7CCB4A;
    public static final double FLUSH_MIX = 0.40;
    /** The flush starts above {@code FLUSH_FROM_TAU} (the first degree-days after the thaw, the bud guard of the flowers), is full from {@code +FLUSH_RAMP_TAU} to {@code FLUSH_TO_TAU - FLUSH_RAMP_TAU} and ends at {@code FLUSH_TO_TAU} (the leaves' own flush end). */
    public static final double FLUSH_FROM_TAU = 0.05, FLUSH_TO_TAU = 0.25, FLUSH_RAMP_TAU = 0.05;
    /** SN-15b hoar frost: the share of the way toward the palette's hoar colour while the frost bit holds. */
    public static final double HOAR_MIX = 0.55;
    /** The vanilla grass colour at the default (plains) climate, used by the pictures and tests as a stand-in base. */
    public static final int PLAINS_GRASS_RGB = 0x91BD59;

    public enum StrawPalette {
        A(0xC2AE6A, 0xDCE6EA), B(0xB39C5C, 0xCFDCE3), C(0xD1BF7E, 0xE8F0F2);

        public final int rgb;
        /** The hoar frost colour of this pick (SN-15b, the design's A, B, C pairing). */
        public final int hoar;

        StrawPalette(int rgb, int hoar) {
            this.rgb = rgb;
            this.hoar = hoar;
        }
    }

    public static final StrawPalette ACTIVE = StrawPalette.A;

    /** The vanilla blocks whose tint source this task replaces (the grass family of 4.9 E10), in registry id form. */
    public static final List<String> REGISTERED_IDS = List.of(
            "minecraft:grass_block", "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern",
            "minecraft:large_fern", "minecraft:bush");

    /**
     * What one position shows: the amounts, each in {@code [0, 1]} on the {@link #STEPS} steps ({@code hoar} is 0 or 1: a bit).
     * The two-amount constructor is the SN-15a display (no flush, no frost).
     */
    public record Display(double dormancy, double drought, double flush, double hoar) {
        public Display(double dormancy, double drought) {
            this(dormancy, drought, 0, 0);
        }

        public boolean isVanilla() {
            return dormancy == 0 && drought == 0 && flush == 0 && hoar == 0;
        }
    }

    public static final Display VANILLA = new Display(0, 0);

    /** {@code clamp((GRASS_STRAW_TWEEK_C + RAMP - tWeek)/RAMP, 0, 1)}: 1 at and below -8.5 C, 0 from -7.5 C. */
    public static double dormancy(double tWeek) {
        return clamp((GRASS_STRAW_TWEEK_C + DORMANCY_RAMP_C - tWeek) / DORMANCY_RAMP_C, 0, 1);
    }

    /** {@code clamp((0.5 - wetRatio)/0.35, 0, 1)}: the dry-season amount. */
    public static double drought(double wetRatio) {
        return clamp((DROUGHT_WET_ONSET - wetRatio) / DROUGHT_RAMP, 0, 1);
    }

    /** The spring flush amount at a thermal time: a trapezoid over [{@link #FLUSH_FROM_TAU}, {@link #FLUSH_TO_TAU}], 0 outside. */
    public static double flush(double tau) {
        return clamp(Math.min(tau - FLUSH_FROM_TAU, FLUSH_TO_TAU - tau) / FLUSH_RAMP_TAU, 0, 1);
    }

    /** Whether the spring flush is a law of this climate mode: the temperate and polar cells have a spring, the others none. */
    public static boolean flushApplies(byte mode) {
        return mode == SeasonLaws.TEMPERATE || mode == SeasonLaws.POLAR;
    }

    /** Whether the drought applies in a climate mode: the savanna dry season is a tropical and aseasonal law. */
    public static boolean droughtApplies(byte mode) {
        return mode == SeasonLaws.TROPICAL || mode == SeasonLaws.ASEASONAL;
    }

    /** Snaps an amount to the {@link #STEPS} steps. */
    public static double step(double v) {
        return Math.round(clamp(v, 0, 1) * STEPS) / (double) STEPS;
    }

    /** The display at a local state; a null state (no land cell, no season window) shows vanilla. */
    public static Display display(SeasonLocal.Local l) {
        if (l == null) return VANILLA;
        double d = step(dormancy(l.tWeek()));
        double dr = droughtApplies(l.mode()) ? step(drought(l.wetRatio())) : 0;
        // the flush is a spring law: only while the days lengthen (a high block's low tau in autumn is not a spring)
        double fl = flushApplies(l.mode()) && !l.shortening() ? step(flush(l.tau())) : 0;
        double ho = l.frost() ? 1 : 0;
        return d == 0 && dr == 0 && fl == 0 && ho == 0 ? VANILLA : new Display(d, dr, fl, ho);
    }

    /** {@code (1 - t) a + t b} per channel, rounded. */
    public static int mix(int a, int b, double t) {
        int out = 0;
        for (int sh = 16; sh >= 0; sh -= 8) {
            double ca = (a >> sh) & 0xFF, cb = (b >> sh) & 0xFF;
            out = (out << 8) | (int) Math.max(0, Math.min(255, Math.round(ca + (cb - ca) * t)));
        }
        return out;
    }

    /** The tint RGB of a display over the vanilla grass colour {@code baseRgb}: the flush, the straw, the khaki, then the hoar frost on top. */
    public static int tint(StrawPalette p, Display d, int baseRgb) {
        int rgb = baseRgb & 0xFFFFFF;
        if (d == null || d.isVanilla()) return rgb;
        if (d.flush() > 0) rgb = mix(rgb, FLUSH_RGB, FLUSH_MIX * d.flush());
        if (d.dormancy() > 0) rgb = mix(rgb, p.rgb, d.dormancy());
        if (d.drought() > 0) rgb = mix(rgb, KHAKI_RGB, d.drought());
        if (d.hoar() > 0) rgb = mix(rgb, p.hoar, HOAR_MIX * d.hoar());
        return rgb;
    }

    /** The tint RGB at a local state over the vanilla colour: the one call the client source makes. */
    public static int tint(SeasonLocal.Local l, int baseRgb) {
        return tint(ACTIVE, display(l), baseRgb);
    }

    /** The relief (blocks above or below its cell's mean height) the ground key still follows; higher or lower blocks lag until the next key change. */
    public static final double GROUND_RELIEF_BLOCKS = 150;

    /**
     * The remesh key of the ground display of a cell: the week bucket clamped to the range in which a block within
     * {@link #GROUND_RELIEF_BLOCKS} of the cell mean can still be in the dormancy ramp (a block {@code dT} colder is in it when
     * {@code tWeek + dT <= -7.5}), and, only in the tropical and aseasonal cells, the wet bucket below the drought onset. A cell
     * whose ground key is unchanged leaves every grass-only section alone (the leaf key moves far more often).
     *
     * <p>SN-15b: the key also carries the frost bit and, only while a spring flush is possible at some block within the relief
     * (TEMPERATE or POLAR, days lengthening, and the cell's tau shifted by up to {@code dtau/dT * LAPSE * relief} reaching the flush
     * window), the tau bucket and the lapse-rate bucket that correct it; outside that window every block shows no flush, so the
     * part is 0 and a tau step rebuilds nothing.
     */
    public static int groundKey(SeasonLocal.Cell c) {
        int lapse = (int) Math.ceil(SeasonLocal.LAPSE_C_PER_BLOCK * GROUND_RELIEF_BLOCKS);
        int hi = (int) Math.ceil(GRASS_STRAW_TWEEK_C + DORMANCY_RAMP_C + lapse);
        int lo = (int) Math.floor(GRASS_STRAW_TWEEK_C) - lapse;
        int t = Math.max(lo, Math.min(hi, c.tWeekQ())) - lo;
        int wet = droughtApplies(c.mode()) ? Math.min(c.wetQ(), (int) Math.floor(DROUGHT_WET_ONSET * SeasonLocal.WET_Q)) : 0;
        return ((t * 16 + wet) * 2 + (c.frost() ? 1 : 0)) * FLUSH_PART_RANGE + flushPart(c);
    }

    /** Distinct values of {@link #flushPart}: 0 plus {@code tauQ (< 64, tau 2.5 and a tau bucket above that shares a key)} times {@link #DTAU_KEY} plus the lapse bucket. */
    private static final int TAU_KEY = 64, DTAU_KEY = 400, FLUSH_PART_RANGE = 1 + TAU_KEY * DTAU_KEY;

    /** 0 while no block of the cell within the relief can show a flush; else 1 + the tau and lapse buckets that decide it. */
    static int flushPart(SeasonLocal.Cell c) {
        if (!flushApplies(c.mode()) || c.shortening()) return 0;
        double reach = c.dtauPerC() * SeasonLocal.LAPSE_C_PER_BLOCK * GROUND_RELIEF_BLOCKS;
        if (c.tau() + reach <= FLUSH_FROM_TAU || c.tau() - reach >= FLUSH_TO_TAU) return 0;
        return 1 + Math.min(c.tauQ(), TAU_KEY - 1) * DTAU_KEY + Math.min(c.dtauQ(), DTAU_KEY - 1);
    }

    /** Whether a registered block id is shown by the ground tint (plain or namespaced id). */
    public static boolean registered(String blockId) {
        return REGISTERED_IDS.contains(blockId.contains(":") ? blockId : "minecraft:" + blockId);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
