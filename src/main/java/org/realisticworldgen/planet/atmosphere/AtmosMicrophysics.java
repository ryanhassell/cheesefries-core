package org.realisticworldgen.planet.atmosphere;

/**
 * Warm rain, marine air, cap lift and the low and high cloud types (design sections 2.4 to 2.6, task T35).
 *
 * <p>Pure static functions of the column state: no clocks, no randomness, no Minecraft types. They import only
 * {@code java.*} and {@code org.realisticworldgen.planet.*} (through {@link AtmosMath}) and use {@link StrictMath} for
 * every transcendental call. Nothing throws on a numeric range: inputs are clamped to documented bounds, and a NaN
 * input gives the all-zero (dry, clear) result, so a bad value can never make rain or cloud appear from nothing.
 *
 * <p>Units follow the design: cloud water {@code c} and high cloud {@code h} are ledger millimetres, temperatures are
 * degrees Celsius, {@code w} is vertical velocity in m/s, {@code span} is ticks, {@code lcl} is blocks above the
 * cell's mean surface.
 */
public final class AtmosMicrophysics {
    private AtmosMicrophysics() {}

    /** Marine-air gain timescale (CAL, 2.5): an open-water column refills in about 1,200 ticks. */
    public static final double MARINE_GAIN_TICKS = 1_200.0;

    /** Marine-air decay timescale over land (CAL, 2.5): one e-folding is 12,000 ticks. */
    public static final double MARINE_DECAY_TICKS = 12_000.0;

    /** Largest step length accepted; longer spans are clamped to it. */
    public static final double SPAN_MAX = 1_000_000.0;

    /** Largest cloud water, high cloud and stratiform rate accepted, in ledger millimetres. */
    public static final double CLOUD_WATER_MAX = 1_000.0;

    /** Largest accepted absolute temperature or temperature difference, in °C. */
    public static final double TEMP_MAX = 200.0;

    /** Largest accepted absolute vertical velocity, in m/s. */
    public static final double VERTICAL_MAX = 100.0;

    /** Largest accepted horizontal wind speed, in m/s. */
    public static final double WIND_MAX = 200.0;

    /** Largest accepted lifting condensation level, in blocks (2.6.1 clamps to 400; this bound only prevents overflow). */
    public static final double LCL_MAX = 1_000.0;

    /** Vertical velocity scale of the deep-cloud share, m/s (2.6). */
    public static final double DEEP_SCALE = 0.05;

    /** Cap-lift rate per metre of cap, m/s (2.4, CAL). */
    public static final double CAP_LIFT_RATE = 0.05;

    /** Temperature gap over which the cap lift fades to zero, °C (2.4). */
    public static final double CAP_GAP_SPAN = 3.0;

    /** Bound on {@code ts - tDay} inside {@link #capLift}, °C; keeps the result finite for any finite input. */
    private static final double CAP_GAP_CLAMP = 100.0;

    /** Cloud-water scale of thin layered cloud (2.6 {@code cloudSt}). */
    private static final double STRATUS_WATER_SCALE = 0.3;

    /** Cloud-water scale of the mid-level cloud (2.6 {@code cloudMid}). */
    private static final double MID_WATER_SCALE = 0.5;

    /** High-cloud scale (2.6 {@code cloudHigh}). */
    private static final double HIGH_SCALE = 0.2;

    /** Cloud fractions at or below this count as no cloud of that kind for the low-type rule (2.6 uses 0.05 for cumulus). */
    public static final double CLOUD_TYPE_MIN = 0.05;

    /** Fog needs a relative humidity of at least this value (2.6). */
    public static final double FOG_RH = 0.97;

    /** Fog needs a horizontal wind below this speed in m/s (2.6). */
    public static final double FOG_WIND = 3.0;

    /** A layered cloud is reported as STRATUS (not STRATOCUMULUS) below this lifting condensation level, blocks (2.6). */
    public static final double STRATUS_LCL = 30.0;

    /** Low-cloud type, stored as a byte in the frame with this ordinal (4.1). */
    public enum LowType {
        NONE, FOG, STRATUS, STRATOCUMULUS, CUMULUS
    }

    /** Output holder for {@link #drizzle}: produced, evaporated and ground drizzle in ledger millimetres. */
    public static final class Drizzle {
        private double produced;
        private double evaporated;
        private double ground;

        /** Drizzle produced this step before evaporation, mm. */
        public double produced() {
            return produced;
        }

        /** Part of the produced drizzle that evaporates in dry air and returns to vapour, mm. */
        public double evaporated() {
            return evaporated;
        }

        /** Drizzle that reaches the ground, mm: {@code produced - evaporated}. */
        public double ground() {
            return ground;
        }

        void set(double produced, double evaporated, double ground) {
            this.produced = produced;
            this.evaporated = evaporated;
            this.ground = ground;
        }
    }

    /** Output holder for {@link #cloudTypes}: the cloud fractions of 2.6, each in [0, 1]. */
    public static final class CloudTypes {
        private double cloudSt;
        private double cloudCu;
        private double cloudLow;
        private double cloudMid;
        private double cloudHigh;
        private boolean fog;
        private LowType lowType = LowType.NONE;

        /** Stratus or stratocumulus fraction (low, layered). */
        public double cloudSt() {
            return cloudSt;
        }

        /** Fair-weather cumulus fraction. */
        public double cloudCu() {
            return cloudCu;
        }

        /** The larger of {@link #cloudSt} and {@link #cloudCu}. */
        public double cloudLow() {
            return cloudLow;
        }

        /** Altostratus or nimbostratus fraction. */
        public double cloudMid() {
            return cloudMid;
        }

        /** Cirrus, cirrostratus and anvil debris fraction. */
        public double cloudHigh() {
            return cloudHigh;
        }

        /** True when the column is in fog (2.6). */
        public boolean fog() {
            return fog;
        }

        /** The low-cloud type of 2.6. */
        public LowType lowType() {
            return lowType;
        }

        void clear() {
            set(0, 0, 0, 0, 0, false, LowType.NONE);
        }

        void set(double st, double cu, double mid, double high, double low, boolean fogOn, LowType type) {
            this.cloudSt = AtmosMath.clamp(st, 0, 1);
            this.cloudCu = AtmosMath.clamp(cu, 0, 1);
            this.cloudLow = AtmosMath.clamp(low, 0, 1);
            this.cloudMid = AtmosMath.clamp(mid, 0, 1);
            this.cloudHigh = AtmosMath.clamp(high, 0, 1);
            this.fog = fogOn;
            this.lowType = type;
        }
    }

    /**
     * Marine air (2.5): {@code clamp(a + waterFrac·(1 − a)·span/1,200 − (1 − waterFrac)·a·span/12,000, 0, 1)}.
     * {@code a} and {@code waterFrac} are clamped to [0, 1] and {@code span} to [0, {@link #SPAN_MAX}]. A NaN input
     * gives 0.
     */
    public static double marineAir(double a, double waterFrac, double span) {
        if (Double.isNaN(a) || Double.isNaN(waterFrac) || Double.isNaN(span)) {
            return 0;
        }
        double air = AtmosMath.clamp(a, 0, 1);
        double water = AtmosMath.clamp(waterFrac, 0, 1);
        double ticks = AtmosMath.clamp(span, 0, SPAN_MAX);
        double next = air + water * (1 - air) * ticks / MARINE_GAIN_TICKS
                - (1 - water) * air * ticks / MARINE_DECAY_TICKS;
        return AtmosMath.clamp(next, 0, 1);
    }

    /**
     * Cap lift (2.4): {@code 0.05·max(0, 3 − (ts − tDay))} in m/s. It is 0.15 when the surface is at the day mean
     * and 0 once it is 3 °C above it. The gap is clamped to ±100 °C; a NaN input gives 0.
     */
    public static double capLift(double ts, double tDay) {
        double gap = ts - tDay;
        if (Double.isNaN(gap)) {
            return 0;
        }
        double bounded = AtmosMath.clamp(gap, -CAP_GAP_CLAMP, CAP_GAP_CLAMP);
        return CAP_LIFT_RATE * Math.max(0, CAP_GAP_SPAN - bounded);
    }

    /**
     * Drizzle threshold {@code Cdz = 0.35 + 0.35 (1 - A)} mm, time scale 900 ticks and the humidity above which any of it
     * reaches the ground (WX-4: fewer, heavier rain events; was {@code 0.15 + 0.25 (1 - A)} mm, 300 ticks, RH 0.8 in 2.6). A
     * thin or dry-air cloud now holds its water instead of wetting the ground with a trace every step.
     */
    public static final double DRIZZLE_THRESHOLD_BASE = 0.35, DRIZZLE_THRESHOLD_CONTINENTAL = 0.35;
    public static final double DRIZZLE_TICKS = 900.0, DRIZZLE_GROUND_RH = 0.9;

    /** Share of cloud water in rising, deep (layered) cloud (2.6): {@code smooth(w / 0.05)}, in [0, 1]. */
    public static double deepShare(double w) {
        return AtmosMath.smooth(w / DEEP_SCALE);
    }

    /**
     * Warm-rain drizzle from shallow stratus and stratocumulus (2.6). Writes {@code produced}, {@code evaporated} and
     * {@code ground} into {@code out}; {@code produced = ground + evaporated} by construction.
     *
     * <p>Inputs are clamped first: {@code c} to [0, {@link #CLOUD_WATER_MAX}], {@code rh} to [0, 1], {@code ts} and
     * {@code bu} to ±{@link #TEMP_MAX}, {@code a} to [0, 1], {@code w} to ±{@link #VERTICAL_MAX}, {@code span} to
     * [0, {@link #SPAN_MAX}]. A NaN input, or a null {@code out}, leaves {@code out} at zero (a null {@code out} is
     * ignored).
     */
    public static void drizzle(double c, double rh, double ts, double bu, double a, double w, double span, Drizzle out) {
        if (out == null) {
            return;
        }
        out.set(0, 0, 0);
        if (Double.isNaN(c) || Double.isNaN(rh) || Double.isNaN(ts) || Double.isNaN(bu)
                || Double.isNaN(a) || Double.isNaN(w) || Double.isNaN(span)) {
            return;
        }
        double cloud = AtmosMath.clamp(c, 0, CLOUD_WATER_MAX);
        double humid = AtmosMath.clamp(rh, 0, 1);
        double surface = AtmosMath.clamp(ts, -TEMP_MAX, TEMP_MAX);
        double stability = AtmosMath.clamp(bu, -TEMP_MAX, TEMP_MAX);
        double air = AtmosMath.clamp(a, 0, 1);
        double vertical = AtmosMath.clamp(w, -VERTICAL_MAX, VERTICAL_MAX);
        double ticks = AtmosMath.clamp(span, 0, SPAN_MAX);

        double warm = AtmosMath.smooth((surface - 1) / 3);
        double stab = 1 - AtmosMath.smooth((stability + 1) / 3);
        double cdz = DRIZZLE_THRESHOLD_BASE + DRIZZLE_THRESHOLD_CONTINENTAL * (1 - air);
        double formed = (1 - deepShare(vertical)) * warm * stab * Math.max(0, cloud - cdz) * ticks / DRIZZLE_TICKS;
        // Snap the evaporating share to exactly 1 at and below RH 0.9, so 10 * (1 - rh) cannot leave a rounding residue.
        double share = humid <= DRIZZLE_GROUND_RH ? 1.0 : Math.min(1.0, 10 * (1 - humid));
        double evaporated = formed * share;
        double ground = formed - evaporated;
        // Store produced as ground + evaporated, so the ledger identity holds exactly in floating point.
        out.set(ground + evaporated, evaporated, ground);
    }

    /**
     * Low, mid and high cloud fractions, the fog flag and the low-cloud type of 2.6.
     *
     * <p>{@code c} is cloud water and {@code h} high cloud, both in mm; {@code rh} is clamped to [0, 1]; {@code bu} is
     * the lifted-index proxy in °C; {@code w} the vertical velocity in m/s; {@code land} the land fraction in [0, 1];
     * {@code windMps} the low-level wind speed; {@code stratiformRate} the ground stratiform rate; {@code lcl} the
     * lifting condensation level in blocks. {@code daylight}, {@code night} and {@code sstBelowTs} are the boolean
     * flags of 2.5 and 2.6.
     *
     * <p>The low type follows 2.6 with one addition: STRATUS and STRATOCUMULUS need a stratus fraction above
     * {@link #CLOUD_TYPE_MIN}, so a clear sky with a low lifting level reads NONE rather than an empty STRATUS. A NaN
     * numeric input, or a null {@code out}, gives a clear result (NONE, no fog) and a null {@code out} is ignored.
     */
    public static void cloudTypes(double c, double rh, double bu, double w, double h, boolean daylight, double land,
            double windMps, boolean night, boolean sstBelowTs, double stratiformRate, double lcl, CloudTypes out) {
        if (out == null) {
            return;
        }
        out.clear();
        if (Double.isNaN(c) || Double.isNaN(rh) || Double.isNaN(bu) || Double.isNaN(w) || Double.isNaN(h)
                || Double.isNaN(land) || Double.isNaN(windMps) || Double.isNaN(stratiformRate)
                || Double.isNaN(lcl)) {
            return;
        }
        double cloud = AtmosMath.clamp(c, 0, CLOUD_WATER_MAX);
        double humid = AtmosMath.clamp(rh, 0, 1);
        double stability = AtmosMath.clamp(bu, -TEMP_MAX, TEMP_MAX);
        double vertical = AtmosMath.clamp(w, -VERTICAL_MAX, VERTICAL_MAX);
        double high = AtmosMath.clamp(h, 0, CLOUD_WATER_MAX);
        double coverLand = AtmosMath.clamp(land, 0, 1);
        double wind = AtmosMath.clamp(windMps, 0, WIND_MAX);
        double stratiform = AtmosMath.clamp(stratiformRate, 0, CLOUD_WATER_MAX);
        double baseLcl = AtmosMath.clamp(lcl, 0, LCL_MAX);

        double deep = deepShare(vertical);
        double cloudSt = Math.max((1 - deep) * (1 - StrictMath.exp(-cloud / STRATUS_WATER_SCALE)),
                0.6 * AtmosMath.smooth((humid - 0.72) / 0.25));
        double cloudCu = 0.35 * AtmosMath.smooth((stability + 2) / 4) * (daylight ? 1 : 0) * coverLand * (1 - cloudSt);
        double cloudLow = Math.max(cloudSt, cloudCu);
        double cloudMid = deep * (1 - StrictMath.exp(-cloud / MID_WATER_SCALE));
        double cloudHigh = 1 - StrictMath.exp(-high / HIGH_SCALE);
        boolean fog = humid >= FOG_RH && wind < FOG_WIND && (night || sstBelowTs || stratiform > 0);

        LowType type;
        if (fog) {
            type = LowType.FOG;
        } else if (cloudSt > CLOUD_TYPE_MIN && cloudSt >= cloudCu) {
            type = baseLcl < STRATUS_LCL ? LowType.STRATUS : LowType.STRATOCUMULUS;
        } else if (cloudCu > CLOUD_TYPE_MIN) {
            type = LowType.CUMULUS;
        } else {
            type = LowType.NONE;
        }
        out.set(cloudSt, cloudCu, cloudMid, cloudHigh, cloudLow, fog, type);
    }
}
