package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.Year;

/**
 * SN-3a: the season field of SEASONS 4.1, the state every seasonal effect reads. Eleven arrays over a dense land
 * index (ten {@code float32} values and one flag byte), plus per-cell statics rebuilt from the climatology and never
 * saved: {@code gRefCell}, {@code annualMean}, the climate mode, {@code wSeas} (and the daily mean rain and the
 * diurnal amplitude, which {@code wetRatio} and the coarse slices need).
 *
 * <p>The field is pure: it reads a {@link SeasonForcing.Slice} and a {@link Climate}, never the world. {@link #step}
 * applies the laws of {@link SeasonLaws} as rates, so one 24,000-tick slice lands where twenty 1,200-tick slices do.
 */
public final class SeasonField {

    /** The per-cell climatology the statics are built from (the model-backed one is in {@link ClimatologySeasonForcing}). */
    public interface Climate {
        /** Number of land cells. */
        int cells();

        /** Signed season latitude (-1..1), the {@code PlanetGrid.latitude} of the cell: negative is the far hemisphere. */
        double seasonLatitude(int cell);

        /** The climatological DAILY MEAN air temperature at the cell height at a season tick, C. */
        double dailyMeanC(int cell, long seasonTick);

        /** Annual rain of the cell, mm per year. */
        double annualRainMm(int cell);

        /** Diurnal amplitude {@code Ad} of the cell, C. */
        default double diurnalAmplitudeC(int cell) {
            return SeasonLaws.AD_LAND;
        }
    }

    final int n;
    private final Climate climate;
    // the eleven arrays
    final float[] tDay, tWeek, g, ng, s, anthCell, ice, frost, nip, wet;
    final byte[] flags;
    // statics
    private final float[] gRef, annualMean, wSeas, lat, dailyRain, ad;
    private final byte[] mode;

    /** A twin: its own dynamic state, the statics shared with {@code o} (SN-7a keeps a work, a backup and two published copies). */
    private SeasonField(SeasonField o) {
        this.climate = o.climate;
        this.n = o.n;
        tDay = new float[n]; tWeek = new float[n]; g = new float[n]; ng = new float[n]; s = new float[n];
        anthCell = new float[n]; ice = new float[n]; frost = new float[n]; nip = new float[n]; wet = new float[n];
        flags = new byte[n];
        gRef = o.gRef; annualMean = o.annualMean; wSeas = o.wSeas; lat = o.lat;
        dailyRain = o.dailyRain; ad = o.ad; mode = o.mode;
        clearState();
    }

    /** A field over the same land index that shares this one's statics and has its own (cleared) dynamic state. */
    public SeasonField twin() {
        return new SeasonField(this);
    }

    /** False when any dynamic value is NaN or infinite (the step failure check of SN-7a). */
    public boolean allFinite() {
        for (float[] a : new float[][] {tDay, tWeek, g, ng, s, anthCell, ice, frost, nip, wet}) {
            for (float v : a) if (!Float.isFinite(v)) return false;
        }
        return true;
    }

    public SeasonField(Climate climate) {
        this.climate = climate;
        this.n = climate.cells();
        if (n < 0) throw new IllegalArgumentException("negative land index");
        tDay = new float[n]; tWeek = new float[n]; g = new float[n]; ng = new float[n]; s = new float[n];
        anthCell = new float[n]; ice = new float[n]; frost = new float[n]; nip = new float[n]; wet = new float[n];
        flags = new byte[n];
        gRef = new float[n]; annualMean = new float[n]; wSeas = new float[n]; lat = new float[n];
        dailyRain = new float[n]; ad = new float[n]; mode = new byte[n];
        for (int i = 0; i < n; i++) buildStatics(i);
        clearState();
    }

    // ---- statics

    private void buildStatics(int i) {
        double lam = climate.seasonLatitude(i);
        double a = climate.diurnalAmplitudeC(i);
        lat[i] = (float) lam;
        ad[i] = (float) a;
        dailyRain[i] = (float) (climate.annualRainMm(i) / Year.DAYS);
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum = 0;
        for (int d = 0; d < Year.DAYS; d++) {
            double t = climate.dailyMeanC(i, d * SeasonLaws.DAY_TICKS + SeasonLaws.DAY_TICKS / 2);
            min = Math.min(min, t);
            max = Math.max(max, t);
            sum += t;
        }
        annualMean[i] = (float) (sum / Year.DAYS);
        byte m;
        if (min >= SeasonLaws.TROPICAL_COLDEST_C) m = SeasonLaws.TROPICAL;
        else if (max - min < SeasonLaws.ASEASONAL_RANGE_C) m = SeasonLaws.ASEASONAL;
        else if (max < SeasonLaws.POLAR_WARMEST_C) m = SeasonLaws.POLAR;
        else m = SeasonLaws.TEMPERATE;
        mode[i] = m;
        wSeas[i] = (float) SeasonLaws.wSeas(SeasonLaws.latDeg(lam));
        // gRefCell: the climatological integral of DD+(T, Ad) from local phase .875 to local midsummer .375 (16 days),
        // sampled four times a day, floor 15 C x season-day.
        double gr = 0;
        int samples = (Year.DAYS / 2) * 4;
        for (int k = 0; k < samples; k++) {
            double pl = (SeasonLaws.RESET_PHASE + (k + 0.5) / (samples * 2.0)) % 1.0;
            double gp = lam < 0 ? ((pl - 0.5) % 1.0 + 1.0) % 1.0 : pl;
            long st = Math.round(gp * Year.TICKS);
            gr += SeasonLaws.ddPlus(climate.dailyMeanC(i, st), a) * 0.25;
        }
        gRef[i] = (float) Math.max(SeasonLaws.G_REF_FLOOR, gr);
    }

    public int size() { return n; }
    public double gRefCell(int i) { return gRef[i]; }
    public double annualMean(int i) { return annualMean[i]; }
    public byte mode(int i) { return mode[i]; }
    public double wSeas(int i) { return wSeas[i]; }
    public double seasonLatitude(int i) { return lat[i]; }
    public double dailyRainMm(int i) { return dailyRain[i]; }

    // ---- state accessors
    public double tDay(int i) { return tDay[i]; }
    public double tWeek(int i) { return tWeek[i]; }
    public double g(int i) { return g[i]; }
    public double ng(int i) { return ng[i]; }
    public double s(int i) { return s[i]; }
    public double anthCell(int i) { return anthCell[i]; }
    public double ice(int i) { return ice[i]; }
    public double frost(int i) { return frost[i]; }
    /** Spring frost remaining in weather days. The save stores float days, but expiry is
     *  tick-aligned. Recover whole ticks on read so old rounding residue cannot close
     *  flowers for another slice, including immediately after loading a field. */
    public double nip(int i) {
        float days = nip[i];
        return days == 0 ? 0 : Math.round((double) days * SeasonLaws.DAY_TICKS) / (double) SeasonLaws.DAY_TICKS;
    }
    public double wet(int i) { return wet[i]; }
    public int flags(int i) { return flags[i]; }
    public boolean flushed(int i) { return (flags[i] & SeasonLaws.FLAG_FLUSHED) != 0; }
    public boolean frostKilled(int i) { return (flags[i] & SeasonLaws.FLAG_FROST_KILLED) != 0; }
    public boolean anthLatched(int i) { return (flags[i] & SeasonLaws.FLAG_ANTH_LATCHED) != 0; }
    public double tau(int i) { return g[i] / gRef[i]; }

    /** {@code wetRatio = wet / (P_ann/32 per day)}; 1 for a cell with no climatological rain. */
    public double wetRatio(int i) {
        return dailyRain[i] > 1e-6 ? wet[i] / dailyRain[i] : 1;
    }

    /** Overwrites one cell's dynamic state (tests and the SN-7a catch-up use it). */
    public void setState(int i, double tDay, double tWeek, double g, double ng, double s, double anthCell, double ice,
                         double frost, double nip, double wet, int flags) {
        this.tDay[i] = (float) tDay; this.tWeek[i] = (float) tWeek; this.g[i] = (float) g; this.ng[i] = (float) ng;
        this.s[i] = (float) s; this.anthCell[i] = (float) anthCell; this.ice[i] = (float) ice;
        this.frost[i] = (float) frost; this.nip[i] = (float) nip; this.wet[i] = (float) wet;
        this.flags[i] = (byte) flags;
    }

    /** Clears the dynamic state to the climatological annual mean temperature and the mean daily rain. */
    public void clearState() {
        for (int i = 0; i < n; i++) {
            tDay[i] = tWeek[i] = annualMean[i];
            g[i] = ng[i] = s[i] = anthCell[i] = ice[i] = frost[i] = nip[i] = 0;
            wet[i] = dailyRain[i];
            flags[i] = 0;
        }
    }

    /** Copies the dynamic state of another field over the same land index. */
    public void copyStateFrom(SeasonField o) {
        if (o.n != n) throw new IllegalArgumentException("land index length differs");
        System.arraycopy(o.tDay, 0, tDay, 0, n); System.arraycopy(o.tWeek, 0, tWeek, 0, n);
        System.arraycopy(o.g, 0, g, 0, n); System.arraycopy(o.ng, 0, ng, 0, n);
        System.arraycopy(o.s, 0, s, 0, n); System.arraycopy(o.anthCell, 0, anthCell, 0, n);
        System.arraycopy(o.ice, 0, ice, 0, n); System.arraycopy(o.frost, 0, frost, 0, n);
        System.arraycopy(o.nip, 0, nip, 0, n); System.arraycopy(o.wet, 0, wet, 0, n);
        System.arraycopy(o.flags, 0, flags, 0, n);
    }

    // ---- spin-up

    /**
     * Spin-up (3.3): the 32 days (one year) before {@code nowTick} integrated from the forcing, 31 day-long coarse
     * slices and then the last day in 20 fine slices of 1,200 ticks (51 steps; the design counted the last day twice).
     */
    public void spinUp(SeasonForcing forcing, long nowTick) {
        long day = SeasonLaws.DAY_TICKS;
        long start = Math.subtractExact(nowTick, Year.DAYS * day);
        clearState();
        var first = forcing.slice(start, start + day);
        for (int i = 0; i < n; i++) {
            tDay[i] = tWeek[i] = (float) first.temperature(i);
        }
        for (int d = 0; d < Year.DAYS - 1; d++) step(forcing.slice(start + d * day, start + (d + 1) * day));
        long last = nowTick - day;
        for (int k = 0; k < 20; k++) step(forcing.slice(last + k * 1200L, last + (k + 1) * 1200L));
    }

    // ---- the step

    /** Where a hemisphere's local phase stands over one slice. */
    private record Phase(double start, double mid, double end, boolean crossed, double after) {
        static double wrap(double x) {
            double w = x % 1.0;
            return w < 0 ? w + 1 : w;
        }

        static Phase of(long start, double duration, double shift) {
            // Keep the end relative to the start so a crossing still advances
            // through New Year, without rounding away the local time of day.
            double xs = start / (double) Year.TICKS + shift;
            double xe = (start + duration) / Year.TICKS + shift;
            double mid = ((xs + xe) / 2) % 1.0;
            if (mid < 0) mid += 1;
            long ke = (long) Math.floor(xe - SeasonLaws.RESET_PHASE);
            long ks = (long) Math.floor(xs - SeasonLaws.RESET_PHASE);
            if (ke > ks && xe > xs) {
                double after = (xe - (ke + SeasonLaws.RESET_PHASE)) / (xe - xs);
                return new Phase(wrap(xs), mid, wrap(xe), true, Math.max(0, Math.min(1, after)));
            }
            return new Phase(wrap(xs), mid, wrap(xe), false, 1);
        }
    }

    /** Applies one slice of forcing to every cell. */
    public void step(SeasonForcing.Slice sl) {
        long len = sl.lengthTicks();
        if (len <= 0) throw new IllegalArgumentException("empty slice");
        double dtW = len / (double) SeasonLaws.DAY_TICKS;
        long from = sl.seasonFrom(), to = sl.seasonTo();
        long elapsed = to - from;
        double duration = to <= from ? 0 : elapsed >= 0 ? elapsed : (double) to - from;
        double dtS = duration / SeasonLaws.DAY_TICKS;
        boolean fine = sl.fine();
        boolean endsAtNight = sl.endsAtNight();
        double daylight = SeasonLaws.daylightDays(sl.fromTick(), sl.toTick());
        long start = Math.floorMod(from, Year.TICKS);
        Phase north = Phase.of(start, duration, 0), south = Phase.of(start, duration, 0.5);
        // A coarse day's minimum can fall in a different season from its midpoint.
        // Shift in whole ticks so both hemispheres include the exact .45 boundary.
        long cold = fine ? 0 : Math.floorMod(sl.seasonAtCold(), Year.TICKS);
        boolean northFrost = SeasonLaws.inFrostWindow(cold / (double) Year.TICKS);
        boolean southFrost = SeasonLaws.inFrostWindow(((cold + Year.TICKS / 2) % Year.TICKS) / (double) Year.TICKS);
        double gainDay = SeasonLaws.gain(dtW, SeasonLaws.TDAY_TAU);
        double gainWeek = SeasonLaws.gain(dtW, SeasonLaws.TWEEK_TAU);
        double gainWet = SeasonLaws.gain(dtW, SeasonLaws.WET_TAU);
        for (int i = 0; i < n; i++) {
            double T = sl.temperature(i), P = sl.precipitationMm(i);
            double A = fine ? 0 : ad[i];
            double tmin = fine ? T : sl.minimumC(i, A);
            double span = fine ? sl.slopeCPerDay(i) * dtW : 0;
            double ddp = fine ? SeasonLaws.ddPlusRamp(T, span) : SeasonLaws.ddPlus(T, A);
            double ddm = ddp - (T - SeasonLaws.TB);
            // the cold-half mean the frost integrals use on a coarse slice (the drift of the daily mean included)
            double mCold = fine ? T : tmin + A;
            // the EMAs
            // a coarse slice keeps the diurnal ripple of the two averages: remove the start's, update the day-mean
            // average exactly, add the end's (fine slices carry the real ripple themselves)
            double rd0 = 0, rd1 = 0, rw0 = 0, rw1 = 0;
            if (A > 0) {
                rd0 = SeasonLaws.ripple(A, SeasonLaws.TDAY_TAU, sl.fromTick());
                rd1 = SeasonLaws.ripple(A, SeasonLaws.TDAY_TAU, sl.toTick());
                rw0 = SeasonLaws.ripple(A, SeasonLaws.TWEEK_TAU, sl.fromTick());
                rw1 = SeasonLaws.ripple(A, SeasonLaws.TWEEK_TAU, sl.toTick());
            }
            double td0 = tDay[i] - rd0;
            double td = td0 + (T - td0) * gainDay;
            double tw0 = tWeek[i] - rw0;
            double tw = tw0 + (T - tw0) * gainWeek;
                        double twBase1 = tw;
            td += rd1;
            tw += rw1;
            tDay[i] = (float) td;
            tWeek[i] = (float) tw;
            wet[i] = (float) (wet[i] + (P / dtW - wet[i]) * gainWet);
            // ice
            ice[i] = (float) SeasonLaws.iceStep(ice[i], td, T, ddp, ddm, dtW, sl.sweMm(i), P);
            // hoar frost
            boolean night = fine ? sl.meanSun(i) < SeasonLaws.HOAR_NIGHT_SUN : endsAtNight;
            if (night && SeasonLaws.hoarForms(sl.cloudLow(i), sl.wind(i), tmin)) frost[i] = 1;
            else frost[i] = (float) SeasonLaws.frostDecay(frost[i], sl.meanSun(i) * dtW, T, fine ? dtW : daylight);
            // spring nip counts down (a new nip is set below)
            double nip0 = nip(i);
            nip[i] = (float) Math.max(0, nip0 - dtW);
            byte md = mode[i];
            if (md == SeasonLaws.TROPICAL || md == SeasonLaws.ASEASONAL) {
                s[i] = (float) (s[i] * StrictMath.exp(-dtS));
                continue;
            }
            Phase ph = lat[i] < 0 ? south : north;
            int fl = flags[i];
            if (ph.crossed()) {
                g[i] = 0; ng[i] = 0; // the reset: thermal time restarts at local midwinter (flags below, between the portions)
            }
            // thermal time (not while nip > 0: the nip covers the first nip0 days of the slice), then the leak
            double growth = dtS * ph.after() * (dtW - Math.min(nip0, dtW)) / dtW;
            double gg = g[i] + ddp * growth;
            gg = Math.max(0, gg - SeasonLaws.LEAK * ddm * dtS * ph.after());
            gg = Math.min(gg, SeasonLaws.G_CAP_FACTOR * gRef[i]);
            g[i] = (float) gg;
            ng[i] = (float) (ng[i] + (1 - (fine ? SeasonLaws.fracRamp(0, T, span) : SeasonLaws.frac(0, T, A))) * growth);
            double tau = gg / gRef[i];
            double sv = s[i];
            // A slice that contains the reset is split there: the part before is the shortening regime, the part after
            // the lengthening one (flags are cleared between them, so nothing latches again after the reset).
            double w1 = ph.crossed() ? 1 - ph.after() : 1;
            for (int part = 0; part < (ph.crossed() ? 2 : 1); part++) {
                double w = part == 0 ? w1 : ph.after();
                if (w <= 1e-12) {
                    if (part == 0 && ph.crossed()) fl &= ~(SeasonLaws.FLAG_FLUSHED | SeasonLaws.FLAG_FROST_KILLED | SeasonLaws.FLAG_ANTH_LATCHED);
                    continue;
                }
                double dtSp = dtS * w, dtWp = dtW * w;
                double ps = part == 0 ? ph.start() : SeasonLaws.RESET_PHASE;
                double pe = part == 0 && ph.crossed() ? SeasonLaws.RESET_PHASE : ph.end();
                double pm = ph.crossed() ? (part == 0 ? (ps + pe) / 2 : (ps + (pe < ps ? pe + 1 : pe)) / 2 % 1.0) : ph.mid();
                double f0 = part == 0 ? 0 : w1, f1 = part == 0 ? w1 : 1;
                double twS = tw0 + (twBase1 - tw0) * f0, twE = tw0 + (twBase1 - tw0) * f1;
                if (SeasonLaws.shortening(pm)) {
                    // the target is piecewise linear over the portion and s relaxes toward it with tau 1:
                    // s' = S1 - r tau + (s - S0 + r tau) exp(-dtS), exact for a linear target; the rise is never undone
                    double lat0 = SeasonLaws.latDeg(lat[i]);
                    double pdS = SeasonLaws.photoperiodPd(wSeas[i], SeasonLaws.dayLengthHoursAtPhase(lat0, ps));
                    double pdE = SeasonLaws.photoperiodPd(wSeas[i], SeasonLaws.dayLengthHoursAtPhase(lat0, pe));
                    double S0 = SeasonLaws.senescenceTarget(pdS, twS);
                    double S1 = SeasonLaws.senescenceTarget(pdE, twE);
                    boolean frostWindow = fine ? SeasonLaws.inFrostWindow(pm) : (lat[i] < 0 ? southFrost : northFrost);
                    // frost acceleration is an added rate: 1.6 frac(-1 C) per weather day
                    double accel = !frostWindow ? 0 : SeasonLaws.FROST_ACCEL_RATE
                            * (fine ? SeasonLaws.fracRamp(SeasonLaws.FROST_ACCEL_C, T, span)
                                    : SeasonLaws.frac(SeasonLaws.FROST_ACCEL_C, mCold, A)) * dtWp;
                    // the relaxation toward the (linear) target first; the acceleration is an impulse at the cold hour
                    // of the slice and decays with what is left of the slice (the fine path adds it at each slice end)
                    double relaxed = sv;
                    if (dtSp > 1e-9 && Math.max(S0, S1) > sv) {
                        double lag = (S1 - S0) / dtSp * SeasonLaws.SENESCENCE_TAU;
                        double ramp = S1 - lag + (sv - S0 + lag) * StrictMath.exp(-dtSp / SeasonLaws.SENESCENCE_TAU);
                        if (ramp > relaxed) relaxed = ramp;
                    }
                    double left = fine ? 0 : Math.max(0, w - sl.coldPosition() * w) * dtS;
                    sv = relaxed + accel * (relaxed > sv ? StrictMath.exp(-left / SeasonLaws.SENESCENCE_TAU) : 1);
                    if (frostWindow) {
                        if (tmin <= SeasonLaws.HARD_FREEZE_C) sv = Math.max(sv, SeasonLaws.HARD_FREEZE_S);
                        if (tmin <= SeasonLaws.KILLING_FREEZE_C) sv = Math.max(sv, SeasonLaws.KILLING_FREEZE_S);
                        if (tmin <= SeasonLaws.FLOWER_KILL_C) fl |= SeasonLaws.FLAG_FROST_KILLED;
                    }
                    sv = Math.min(sv, SeasonLaws.S_MAX);
                    if ((fl & SeasonLaws.FLAG_ANTH_LATCHED) == 0 && sv >= SeasonLaws.ANTH_LATCH_S) {
                        double wr = dailyRain[i] > 1e-6 ? wet[i] / dailyRain[i] : 1;
                        anthCell[i] = (float) (Math.max(0, Math.min(1, (10 - tw) / 8))
                                * Math.max(0, Math.min(1, 1.3 - wr)));
                        fl |= SeasonLaws.FLAG_ANTH_LATCHED;
                    }
                } else {
                    if ((fl & SeasonLaws.FLAG_FLUSHED) != 0) sv = 0;
                    else {
                        if (sv >= SeasonLaws.WINTER_COMPLETE_FROM)
                            sv += (SeasonLaws.WINTER_COMPLETE_S - sv) * SeasonLaws.gain(dtSp, SeasonLaws.COMPLETE_TAU_DAYS);
                        else sv *= StrictMath.exp(-dtSp);
                        if (tau >= SeasonLaws.LEAF_OUT_TAU) {
                            fl |= SeasonLaws.FLAG_FLUSHED;
                            sv = 0;
                        }
                    }
                    if (tau >= SeasonLaws.NIP_MIN_TAU && tmin <= SeasonLaws.NIP_C) nip[i] = (float) SeasonLaws.NIP_DAYS;
                }
                if (part == 0 && ph.crossed()) {
                    anthCell[i] = 0;
                    fl &= ~(SeasonLaws.FLAG_FLUSHED | SeasonLaws.FLAG_FROST_KILLED | SeasonLaws.FLAG_ANTH_LATCHED);
                }
            }
            s[i] = (float) sv;
            flags[i] = (byte) fl;
        }
    }
}
