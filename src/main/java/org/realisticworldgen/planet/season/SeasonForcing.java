package org.realisticworldgen.planet.season;

/**
 * SN-3a: what drives the season field for one slice of weather time. Three implementations exist over time: the
 * climatology ({@link ClimatologySeasonForcing}, spin-up, gaps and failures), the live atmosphere frame (SN-7a) and the
 * closed ledger slice (SN-19). A forcing builds immutable slices; the field reads a slice cell by cell, once.
 */
public interface SeasonForcing {

    /** The slice between two weather ticks ({@code fromTick < toTick}; ticks may be negative during spin-up). */
    Slice slice(long fromTick, long toTick);

    /**
     * One slice of forcing over the land index. {@code temperature} is the slice-MEAN air temperature at the cell
     * height, so a fine slice (at most {@link SeasonLaws#FINE_SLICE_TICKS}) already is a time of day, and a coarse
     * slice is a day mean on which the field puts the diurnal amplitude.
     */
    interface Slice {
        long fromTick();

        long toTick();

        /** The season ticks at the two ends; their difference over the weather difference is the rate. */
        long seasonFrom();

        long seasonTo();

        /** Slice-mean air temperature at the cell height, C. */
        double temperature(int cell);

        /** Liquid plus solid precipitation over the whole slice, mm. */
        double precipitationMm(int cell);

        /**
         * How fast the temperature changes across a FINE slice, C per weather day (0 when unknown). The climatology
         * knows its diurnal slope; with it the thresholds of a fine slice see the fraction of the slice below a
         * temperature instead of a whole slice in or out, which is what makes twenty fine slices agree with one
         * coarse one (SEASONS 4.1).
         */
        default double slopeCPerDay(int cell) {
            return 0;
        }

        /**
         * Where the coldest hour sits within the slice, 0 (start) to 1 (end); used to time the frost acceleration of a
         * coarse slice. Defaults to the middle.
         */
        default double coldPosition() {
            return 0.5;
        }

        /** Season tick of the coarse minimum. Linear unless the forcing has the actual calendar. */
        default long seasonAtCold() {
            return seasonFrom() + Math.round((seasonTo() - seasonFrom()) * coldPosition());
        }

        /**
         * The coldest air temperature of a COARSE slice given the diurnal amplitude the field applies: by default the
         * day mean minus the amplitude; a forcing that knows the temperature at the coldest hour of the slice (the
         * climatology, whose daily mean drifts across the day) returns that instead, so a threshold falls on the same
         * day as it would under twenty fine slices. Fine slices use their own mean.
         */
        default double minimumC(int cell, double amplitude) {
            return temperature(cell) - amplitude;
        }

        /** Slice-mean of the sun term {@code max(0, sin)}, 0..1 (fine slices decide "night" from it). */
        double meanSun(int cell);

        /** Low cloud fraction 0..1 governing the night radiative frost of the slice. */
        double cloudLow(int cell);

        /** Wind, m/s, governing the night radiative frost of the slice. */
        double wind(int cell);

        /** Snow water equivalent over the cell, mm (insulates ice); 0 until the snowpack is wired. */
        default double sweMm(int cell) {
            return 0;
        }

        /** Whether the slice ends at night by the weather clock (coarse slices decide the hoar rule from it). */
        default boolean endsAtNight() {
            return SeasonLaws.isNight(toTick());
        }

        /** The slice length in ticks. */
        default long lengthTicks() {
            return toTick() - fromTick();
        }

        /** True for slices of at most {@link SeasonLaws#FINE_SLICE_TICKS}: they use {@code A = 0}. */
        default boolean fine() {
            return lengthTicks() <= SeasonLaws.FINE_SLICE_TICKS;
        }
    }
}
