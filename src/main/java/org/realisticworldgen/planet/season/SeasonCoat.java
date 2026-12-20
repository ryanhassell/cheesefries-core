package org.realisticworldgen.planet.season;

/**
 * SMALL FAUNA 2.0.4 item 6 (SF2-6). The rabbit's winter-coat window ({@link RabbitCoatRule}) generalised for any animal that
 * changes coat with the year (the ptarmigan, SF2-19). Pure: it imports nothing from Minecraft.
 *
 * <p>The coat is one of three discrete states, in the order a {@code skin} byte stores them:
 * {@link Coat#SUMMER} (outside the window), {@link Coat#MOULT} (within {@link RabbitCoatRule#JITTER} either side of either edge
 * of the window: the half-and-half plumage of a bird in the middle of changing) and {@link Coat#WINTER} (inside the window and
 * clear of both edges). The band sits on the animal's OWN shifted edges, so a flock does not moult on one tick. A cell whose
 * coldest daily mean is {@code >= 0 C} (no snow-country winter) keeps SUMMER all year: the coat follows the rabbit's rule.
 */
public final class SeasonCoat {
    /** The three coats, in the order of the synced {@code skin} byte. */
    public enum Coat {SUMMER, MOULT, WINTER}

    /** Half-width of the MOULT band round each edge of the window, in local phase. */
    public static final double MOULT_BAND = RabbitCoatRule.JITTER;

    private SeasonCoat() {}

    /** True while {@code localPhase}, moved back by {@code offset}, lies in the window that begins at {@code from} and ends at
     *  {@code until} (both local phases; the window may wrap the new year, as the rabbit's does). */
    public static boolean inWindow(double localPhase, double offset, double from, double until) {
        double p = localPhase - offset;
        p -= Math.floor(p);
        return from < until ? p >= from && p < until : p >= from || p < until;
    }

    /** Distance on the phase circle, in [0, .5]. */
    static double circular(double a, double b) {
        double d = Math.abs(a - b);
        d -= Math.floor(d);
        return Math.min(d, 1 - d);
    }

    /** True when {@code localPhase} is within {@link #MOULT_BAND} of either edge of the shifted window. */
    public static boolean inMoult(double localPhase, double offset, double from, double until) {
        return circular(localPhase, from + offset) < MOULT_BAND || circular(localPhase, until + offset) < MOULT_BAND;
    }

    /** The coat at a local phase, for a window {@code from..until}. */
    public static Coat coatAt(double localPhase, double coldestDailyMeanC, double offset, double from, double until) {
        if (!RabbitCoatRule.snowCountry(coldestDailyMeanC)) return Coat.SUMMER;
        if (inMoult(localPhase, offset, from, until)) return Coat.MOULT;
        return inWindow(localPhase, offset, from, until) ? Coat.WINTER : Coat.SUMMER;
    }

    /** The coat on the rabbit's window ({@link RabbitCoatRule#WHITE_FROM} to {@link RabbitCoatRule#WHITE_UNTIL}). */
    public static Coat coatAt(double localPhase, double coldestDailyMeanC, double offset) {
        return coatAt(localPhase, coldestDailyMeanC, offset, RabbitCoatRule.WHITE_FROM, RabbitCoatRule.WHITE_UNTIL);
    }

    /** The coat for one animal, shifted by its own {@link RabbitCoatRule#offsetOf(long) identity offset}. */
    public static Coat coatFor(double localPhase, double coldestDailyMeanC, long identityBits) {
        return coatAt(localPhase, coldestDailyMeanC, RabbitCoatRule.offsetOf(identityBits));
    }
}
