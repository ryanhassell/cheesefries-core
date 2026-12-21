package org.realisticworldgen.planet.season;

import java.util.function.LongUnaryOperator;

import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosClimatology;

/**
 * SN-3a: the forcing that needs nothing but the climatology (SEASONS 4.1). It is used on a GAP, on cube levels, during a
 * catch-up before the ledger forces the field, in spin-up and on any failure.
 *
 * <ul>
 *   <li>{@code T}: the climatological daily mean at the cell height at the season tick plus, on a fine slice, the
 *       diurnal cosine of the land amplitude (peak at day fraction .375, as {@code AtmosClimatology.tclimS}), exact as a
 *       slice MEAN; on a coarse slice the daily mean alone (the field applies {@code Ad}).</li>
 *   <li>{@code P}: {@code (P_ann / 32) m(phase)} mm per day, with a monsoon modulation {@code m} normalised to an annual
 *       mean of 1, so {@code wetRatio} stays near 1 and never falls to 0.</li>
 *   <li>{@code sun}: the analytic mean of {@code max(0, sin)} over the slice.</li>
 *   <li>clear calm nights ({@code cloudLow .25}, wind 2 m/s), so hoar frost can form, and {@code cloudLow .5}, wind 4 by
 *       day.</li>
 * </ul>
 */
public final class ClimatologySeasonForcing implements SeasonForcing {
    /** Night and day cloud and wind of the climatology (SEASONS 4.1). */
    public static final double NIGHT_CLOUD = 0.25, NIGHT_WIND = 2, DAY_CLOUD = 0.5, DAY_WIND = 4;
    /** Amplitude of the monsoon modulation and the latitude (model units) where it has faded out. */
    public static final double MONSOON_AMPLITUDE = 0.6, MONSOON_FADE_FROM = 0.30, MONSOON_FADE_TO = 0.45;

    /** A cell climate that also knows its rain modulation {@code m(phase)}. */
    public interface RainClimate extends SeasonField.Climate {
        /** Normalised rain modulation at a season tick: annual mean 1. */
        default double rainModulation(int cell, long seasonTick) {
            return 1;
        }
    }

    private final SeasonField.Climate climate;
    private final LongUnaryOperator seasonTick;

    /** @param seasonTick the calendar: weather tick to season tick (the identity before SN-1b lands) */
    public ClimatologySeasonForcing(SeasonField.Climate climate, LongUnaryOperator seasonTick) {
        this.climate = climate;
        this.seasonTick = seasonTick;
    }

    public ClimatologySeasonForcing(SeasonField.Climate climate) {
        this(climate, t -> t);
    }

    @Override
    public Slice slice(long fromTick, long toTick) {
        if (toTick <= fromTick) throw new IllegalArgumentException("empty slice");
        return new ClimSlice(fromTick, toTick);
    }

    private final class ClimSlice implements Slice {
        private final long from, to, sFrom, sTo, sMid;
        private final long coldOffset, sCold;
        private final boolean fine;
        private final double dtW, meanSun, diurnalFactor, dayFracMid;
        private final boolean night;

        ClimSlice(long from, long to) {
            this.from = from;
            this.to = to;
            this.sFrom = seasonTick.applyAsLong(from);
            this.sTo = seasonTick.applyAsLong(to);
            long mid = from + (to - from) / 2;
            this.sMid = seasonTick.applyAsLong(mid);
            // Resolve the cold hour once for both its temperature and its local season.
            // A rate change inside the day can put it across the frost boundary.
            long day = SeasonLaws.DAY_TICKS;
            this.coldOffset = Math.floorMod(Math.round(0.875 * day) - Math.floorMod(from, day), day);
            this.sCold = coldOffset < to - from ? seasonTick.applyAsLong(from + coldOffset) : sMid;
            this.fine = (to - from) <= SeasonLaws.FINE_SLICE_TICKS;
            this.dtW = (to - from) / (double) SeasonLaws.DAY_TICKS;
            this.meanSun = SeasonLaws.sunIntegralDays(from, to) / dtW;
            this.dayFracMid = Math.floorMod(mid, SeasonLaws.DAY_TICKS) / (double) SeasonLaws.DAY_TICKS;
            // the mean of cos(2 pi (f - .375)) over a slice of width w days is cos(2 pi (fMid - .375)) sinc(pi w)
            double x = Math.PI * dtW;
            this.diurnalFactor = x < 1e-9 ? 1 : Math.sin(x) / x;
            this.night = fine ? meanSun < SeasonLaws.HOAR_NIGHT_SUN : SeasonLaws.isNight(to);
        }

        @Override public long fromTick() { return from; }
        @Override public long toTick() { return to; }
        @Override public long seasonFrom() { return sFrom; }
        @Override public long seasonTo() { return sTo; }

        @Override public double temperature(int cell) {
            double m = climate.dailyMeanC(cell, sMid);
            if (!fine) return m;
            return m + climate.diurnalAmplitudeC(cell) * diurnalFactor
                    * StrictMath.cos(2 * Math.PI * (dayFracMid - 0.375));
        }

        @Override public double slopeCPerDay(int cell) {
            if (!fine) return 0;
            return -climate.diurnalAmplitudeC(cell) * diurnalFactor * 2 * Math.PI
                    * StrictMath.sin(2 * Math.PI * (dayFracMid - 0.375));
        }

        @Override public double coldPosition() {
            return coldOffset < to - from ? coldOffset / (double) (to - from) : 0.5;
        }

        @Override public long seasonAtCold() { return sCold; }

        @Override public double minimumC(int cell, double amplitude) {
            double mean = coldOffset < to - from ? climate.dailyMeanC(cell, sCold)
                    : Math.min(climate.dailyMeanC(cell, sFrom), climate.dailyMeanC(cell, sTo));
            return mean - amplitude;
        }

        @Override public double precipitationMm(int cell) {
            double daily = climate.annualRainMm(cell) / Year.DAYS;
            double m = climate instanceof RainClimate rc ? rc.rainModulation(cell, sMid) : 1;
            return daily * m * dtW;
        }

        @Override public double meanSun(int cell) { return meanSun; }
        @Override public double cloudLow(int cell) { return night ? NIGHT_CLOUD : DAY_CLOUD; }
        @Override public double wind(int cell) { return night ? NIGHT_WIND : DAY_WIND; }
    }

    // ---- the model-backed climate

    /**
     * The climatology of a planet model over a land index: {@code SurfaceMicroclimate.airCelsius} at the season tick,
     * the model's annual rain, and the monsoon modulation from {@code AtmosClimatology.seasonalFactor} (NOT VERIFIED as
     * a rain proxy; it only matters in the tropics and fades out above latitude {@value #MONSOON_FADE_FROM}).
     */
    public static final class ModelClimate implements RainClimate {
        private final PlanetModel model;
        private final int[] cells;

        public ModelClimate(PlanetModel model, int[] landCells) {
            this.model = model;
            this.cells = landCells.clone();
        }

        @Override public int cells() { return cells.length; }
        @Override public double seasonLatitude(int i) { return model.grid.latitude(cells[i]); }

        @Override public double dailyMeanC(int i, long seasonTick) {
            return SurfaceMicroclimate.airCelsius(model, cells[i], Math.floorMod(seasonTick, Year.TICKS));
        }

        @Override public double annualRainMm(int i) {
            return AtmosphereInputs.annualRainMm(model.moisture(cells[i]));
        }

        @Override public double rainModulation(int i, long seasonTick) {
            double lat = model.grid.latitude(cells[i]);
            double fade = 1 - Math.max(0, Math.min(1, (Math.abs(lat) - MONSOON_FADE_FROM)
                    / (MONSOON_FADE_TO - MONSOON_FADE_FROM)));
            double f = AtmosClimatology.seasonalFactor(lat, Math.floorMod(seasonTick, Year.TICKS));
            return Math.max(0, 1 + MONSOON_AMPLITUDE * fade * f);
        }
    }
}
