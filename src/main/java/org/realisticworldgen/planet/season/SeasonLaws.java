package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.Year;

/**
 * SN-3a: the constants of SEASONS 3.7 and the update laws of 4.1 as pure rates. Nothing here imports Minecraft, and
 * nothing here knows a slice length: every rule is a rate per weather day or season day, with the analytic diurnal
 * integrals {@link #ddPlus}, {@link #ddMinus} and {@link #frac} standing in for the time of day, so a day-long catch-up
 * slice integrates like the same day in twenty slices under a diurnal cosine.
 */
public final class SeasonLaws {
    private SeasonLaws() {}

    /** Thermal-time base, C. */
    public static final double TB = 0;
    /** Cold-snap leak: {@code g} falls by {@code LEAK DD-(T, A) dtS}. */
    public static final double LEAK = 0.3;
    /**
     * Spring flush starts at {@code tau = g / gRefCell}. SN-3c (user retune 2026-10-15): .18 to .06, the first degree-days
     * after the thaw (a day or two of real warmth); .18 left the crowns bare for days after the snow was gone.
     */
    public static final double LEAF_OUT_TAU = 0.06;
    /** Cap of {@code g} in multiples of {@code gRefCell}. */
    public static final double G_CAP_FACTOR = 3;
    /** Floor of {@code gRefCell}, C x season-day. */
    public static final double G_REF_FLOOR = 15;
    /** Land diurnal amplitude {@code Ad}, C (ATMOSPHERE-DESIGN 2.1). */
    public static final double AD_LAND = 5;
    /** Slices up to this long use {@code A = 0}; longer ones use {@code A = Ad}. */
    public static final long FINE_SLICE_TICKS = 2400;
    /** Ticks in a weather (or season) day. */
    public static final long DAY_TICKS = Year.TICKS_A_DAY;

    // ---- photoperiod and senescence
    public static final double CRITICAL_DAYLENGTH_H = 13.5;
    public static final double MAX_DECLINATION_DEG = 23.44;
    public static final double S_MAX = 1.25;
    public static final double S_BASE = 0.35, S_COOL = 0.85;
    /** Local phase window in which days shorten, [.375, .875); the reset is at its end. */
    public static final double SHORTEN_FROM = 0.375, RESET_PHASE = 0.875;
    /** Local phase in which it is spring for the leaves: from the turn of the northern spring (0) to the longest day. */
    public static final double SPRING_FROM = 0.0, SPRING_TO = SHORTEN_FROM;
    /** Frost rules only act from this local phase while days shorten. */
    public static final double FROST_WINDOW_FROM = 0.45;
    public static final double FROST_ACCEL_RATE = 1.6, FROST_ACCEL_C = -1;
    public static final double HARD_FREEZE_C = -3, KILLING_FREEZE_C = -7, FLOWER_KILL_C = -2;
    public static final double HARD_FREEZE_S = 0.85, KILLING_FREEZE_S = 1.0;
    public static final double WINTER_COMPLETE_S = 1.05, WINTER_COMPLETE_FROM = 0.6;
    public static final double COMPLETE_TAU_DAYS = 3;
    /** {@code s} must have crossed this while shortening before the autumn route is latched. */
    public static final double ANTH_LATCH_S = 0.15;

    // ---- spring nip
    public static final double NIP_C = -2, NIP_MIN_TAU = 0.05, NIP_DAYS = 1.5;

    // ---- hoar frost
    public static final double HOAR_CLOUD = 0.35, HOAR_WIND = 3, HOAR_MIN_C = 1.5, HOAR_NIGHT_SUN = 0.05;
    public static final double FROST_SUN_DECAY = 8, FROST_WARM_DECAY = 2, FROST_WARM_BASE_C = 1;

    // ---- ice
    public static final double ICE_A_CM = 3.5, ICE_SWE_MM = 40, ICE_MELT_PER_C = 1.2, ICE_RAIN_MELT = 0.1;
    public static final double ICE_MAX_CM = 300;

    // ---- the EMAs (days)
    public static final double TDAY_TAU = 1, TWEEK_TAU = 3, WET_TAU = 8, SENESCENCE_TAU = 1;

    // ---- the climate modes
    public static final byte TEMPERATE = 0, TROPICAL = 1, ASEASONAL = 2, POLAR = 3;
    public static final double TROPICAL_COLDEST_C = 10, ASEASONAL_RANGE_C = 6, POLAR_WARMEST_C = 3;

    // ---- the flag bits of the field
    public static final byte FLAG_FLUSHED = 1, FLAG_FROST_KILLED = 2, FLAG_ANTH_LATCHED = 4;

    // ---- diurnal integrals (the day mean of a cosine around a slice mean m with amplitude a)

    /** {@code DD+(m, A)}: mean over a day of {@code max(0, T - Tb)} for {@code T = m + A cos(wt)}. */
    public static double ddPlus(double m, double a) {
        double x = m - TB;
        if (a <= 1e-9) return Math.max(0, x);
        if (x >= a) return x;
        if (x <= -a) return 0;
        return (x * StrictMath.acos(-x / a) + StrictMath.sqrt(a * a - x * x)) / Math.PI;
    }

    /** {@code DD-(m, A) = DD+(m, A) - (m - Tb)}: mean over a day of {@code max(0, Tb - T)}. */
    public static double ddMinus(double m, double a) {
        return ddPlus(m, a) - (m - TB);
    }

    /** {@code frac(th; m, A)}: the fraction of the day with {@code T <= th}. */
    public static double frac(double th, double m, double a) {
        if (a <= 1e-9) return m <= th ? 1 : 0;
        double c = Math.max(-1, Math.min(1, (m - th) / a));
        return StrictMath.acos(c) / Math.PI;
    }

    /**
     * {@code DD+} of a FINE slice whose temperature moves linearly by {@code span} C across it (the slice mean is
     * {@code m}): the mean of {@code max(0, T - Tb)} for T uniform on [m - span/2, m + span/2]. With {@code span = 0}
     * this is {@code max(0, m - Tb)}, the plain {@code A = 0} rule.
     */
    public static double ddPlusRamp(double m, double span) {
        span = Math.abs(span);
        double lo = m - span / 2 - TB, hi = m + span / 2 - TB;
        if (span < 1e-9) return Math.max(0, m - TB);
        if (lo >= 0) return m - TB;
        if (hi <= 0) return 0;
        return hi * hi / (2 * span);
    }

    /** {@code frac} of a fine slice whose temperature moves linearly by {@code span} C across it. */
    public static double fracRamp(double th, double m, double span) {
        span = Math.abs(span);
        if (span < 1e-9) return m <= th ? 1 : 0;
        return Math.max(0, Math.min(1, (th - (m - span / 2)) / span));
    }

    // ---- the diurnal ripple of the EMAs

    /** The day fraction at which the climatological diurnal cosine peaks ({@code AtmosClimatology.tclimS}: tick 9,000). */
    public static final double DIURNAL_PEAK = 0.375;

    /**
     * The steady-state ripple that a diurnal cosine of amplitude {@code a} leaves in an exponential average with time
     * constant {@code tauDays}, at a weather tick: {@code a / sqrt(1 + (2 pi tau)^2) cos(2 pi (f - .375) - atan(2 pi tau))}.
     * A coarse slice removes the ripple of its start and adds the ripple of its end around an exact update of the
     * day-mean average, so a day-long slice leaves the same state as twenty fine ones.
     */
    public static double ripple(double a, double tauDays, long weatherTick) {
        double w = 2 * Math.PI * tauDays;
        double f = Math.floorMod(weatherTick, DAY_TICKS) / (double) DAY_TICKS;
        return a / StrictMath.sqrt(1 + w * w) * StrictMath.cos(2 * Math.PI * (f - DIURNAL_PEAK) - StrictMath.atan(w));
    }

    // ---- exact exponentials

    /** {@code 1 - exp(-dt/tau)}: the gain of an exponential relaxation over {@code dt} days. */
    public static double gain(double dtDays, double tauDays) {
        return 1 - StrictMath.exp(-dtDays / tauDays);
    }

    /** One step of {@code x += (target - x) (1 - exp(-dt/tau))}. */
    public static double relax(double x, double target, double dtDays, double tauDays) {
        return x + (target - x) * gain(dtDays, tauDays);
    }

    // ---- phases

    /** Local phase (0..1) at a season tick for a cell at the signed season latitude: south shifts half a year. */
    public static double localPhase(long seasonTick, double seasonLatitude) {
        double p = Math.floorMod(seasonTick, Year.TICKS) / (double) Year.TICKS;
        return seasonLatitude < 0 ? (p + 0.5) % 1.0 : p;
    }

    /** True while days shorten: local phase in [.375, .875). */
    public static boolean shortening(double localPhase) {
        return localPhase >= SHORTEN_FROM && localPhase < RESET_PHASE;
    }

    /** True in the leaves' spring: local phase in [0, .375) (the days lengthen and the winter has turned to spring). */
    public static boolean spring(double localPhase) {
        return localPhase >= SPRING_FROM && localPhase < SPRING_TO;
    }

    /** True in the frost window: shortening and local phase at least .45. */
    public static boolean inFrostWindow(double localPhase) {
        return localPhase >= FROST_WINDOW_FROM && localPhase < RESET_PHASE;
    }

    /** Time of day by the weather clock: night (no sun) from half a day to just after the dawn tick. */
    public static boolean isNight(long weatherTick) {
        double f = Math.floorMod(weatherTick, DAY_TICKS) / (double) DAY_TICKS;
        return f >= 0.5 || f < 0.0079;
    }

    /** Daylight (day fraction 0..0.5) overlapping [from, to), in days. */
    public static double daylightDays(long from, long to) {
        return wholeDays(from, to) * 0.5 + (daylightWithin(to) - daylightWithin(from));
    }

    /** Integral of {@code max(0, sin(2 pi f))} over [from, to), in days (the mean over a day is {@code 1/pi}). */
    public static double sunIntegralDays(long from, long to) {
        return wholeDays(from, to) / Math.PI + (sunWithin(to) - sunWithin(from));
    }

    // Remove whole days before converting to double. Near the long limits an
    // absolute day count can lose most of a 1,200-tick slice to rounding.
    private static long wholeDays(long from, long to) {
        return Math.floorDiv(to, DAY_TICKS) - Math.floorDiv(from, DAY_TICKS);
    }

    private static double daylightWithin(long t) {
        double f = Math.floorMod(t, DAY_TICKS) / (double) DAY_TICKS;
        return Math.min(f, 0.5);
    }

    private static double sunWithin(long t) {
        double f = Math.floorMod(t, DAY_TICKS) / (double) DAY_TICKS;
        return f <= 0.5 ? (1 - StrictMath.cos(2 * Math.PI * f)) / (2 * Math.PI) : 1 / Math.PI;
    }

    // ---- photoperiod

    /** {@code latDeg = min(89, 90 |lam|)}: 0.45 maps to 40.5 degrees. */
    public static double latDeg(double seasonLatitude) {
        return Math.min(89, 90 * Math.abs(seasonLatitude));
    }

    /** Solar declination in degrees at a local phase: {@code 23.44 sin(2 pi (phiL - 0.125))}. */
    public static double declinationDeg(double localPhase) {
        return MAX_DECLINATION_DEG * StrictMath.sin(2 * Math.PI * (localPhase - 0.125));
    }

    /** Day length in hours at a latitude (degrees, 0..89) and a declination (degrees). */
    public static double dayLengthHours(double latDeg, double declinationDeg) {
        double cosH = -StrictMath.tan(Math.toRadians(latDeg)) * StrictMath.tan(Math.toRadians(declinationDeg));
        cosH = Math.max(-1, Math.min(1, cosH));
        return 24 * StrictMath.acos(cosH) / Math.PI;
    }

    /** Day length in hours at a latitude and a local phase. */
    public static double dayLengthHoursAtPhase(double latDeg, double localPhase) {
        return dayLengthHours(latDeg, declinationDeg(localPhase));
    }

    /** {@code wSeas = clamp((rangeD - 1 h) / 2 h, 0, 1)}: 0 within about 9 degrees of the equator, 1 beyond about 25. */
    public static double wSeas(double latDeg) {
        double range = dayLengthHours(latDeg, MAX_DECLINATION_DEG) - dayLengthHours(latDeg, -MAX_DECLINATION_DEG);
        return Math.max(0, Math.min(1, (range - 1) / 2));
    }

    /** {@code pd = wSeas clamp((13.5 - D) / 3, 0, 1)} (applied only while days shorten). */
    public static double photoperiodPd(double wSeas, double dayLengthHours) {
        return wSeas * Math.max(0, Math.min(1, (CRITICAL_DAYLENGTH_H - dayLengthHours) / 3));
    }

    /** {@code S* = clamp(pd (0.35 + 0.85 cool), 0, 1.25)}, {@code cool = clamp((14 - tWeek)/12, 0, 1.5)}. */
    public static double senescenceTarget(double pd, double tWeek) {
        double cool = Math.max(0, Math.min(1.5, (14 - tWeek) / 12));
        return Math.max(0, Math.min(S_MAX, pd * (S_BASE + S_COOL * cool)));
    }

    // ---- ice, frost

    /** The Stefan coefficient {@code a = 3.5 / (1 + swe/40)} in cm per sqrt(C day). */
    public static double iceCoefficient(double sweMm) {
        return ICE_A_CM / (1 + Math.max(0, sweMm) / ICE_SWE_MM);
    }

    /**
     * Ice thickness after one slice: Stefan growth {@code h^2 += a^2 DD- dtW} (once {@code tDay < 0}, or while ice
     * exists), then melt {@code 1.2 DD+ dtW} plus {@code 0.1 rain_mm} when the slice mean is above 0 C, clamped to
     * 0..300 cm.
     */
    public static double iceStep(double h, double tDay, double sliceMeanC, double ddPlus, double ddMinus, double dtW,
                                 double sweMm, double rainMm) {
        double a = iceCoefficient(sweMm);
        if (tDay < 0 || h > 0) h = StrictMath.sqrt(h * h + a * a * ddMinus * dtW);
        double melt = ICE_MELT_PER_C * ddPlus * dtW + (sliceMeanC > 0 ? ICE_RAIN_MELT * rainMm : 0);
        return Math.max(0, Math.min(ICE_MAX_CM, h - melt));
    }

    /** Whether the hoar rule holds: a clear calm night whose minimum is at or below 1.5 C. */
    public static boolean hoarForms(double cloudLow, double windMps, double nightMinC) {
        return cloudLow < HOAR_CLOUD && windMps < HOAR_WIND && nightMinC <= HOAR_MIN_C;
    }

    /**
     * The decay of frost over one slice: {@code exp(-(8 sunIntegral + 2 max(0, T-1) dtW'))}, where
     * {@code sunIntegral} is the integral of the sun term over the slice (days) and {@code dtW'} the daylight time.
     */
    public static double frostDecay(double frost, double sunIntegralDays, double tC, double daylightDays) {
        return frost * StrictMath.exp(-(FROST_SUN_DECAY * sunIntegralDays
                + FROST_WARM_DECAY * Math.max(0, tC - FROST_WARM_BASE_C) * daylightDays));
    }
}
