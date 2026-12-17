package org.realisticworldgen.planet.riverform;

import org.realisticworldgen.planet.riverform.RiverType.WaterClass;

/**
 * RIVER-TYPES-V2 section 2.2 (revision 3): the pure, per-STATION, scale-free river-type classifier. First matching rule wins;
 * the modifier bits and the water class are separate. Pure and stateless, {@code StrictMath} only, no planet needed.
 * {@link PatternClassifier} and {@link Label} are NOT changed: this class only calls {@link PatternClassifier#provisionalK}
 * with its own shift (the API already takes one, clamped to {@link PatternClassifier#MAX_SHIFT_LOG10}).
 *
 * <p>Units: distances ({@code springUp}, {@code W}, {@code D}) are in blocks, and a block is a metre in this mod, so 1 km is
 * {@link #KM} = 1000 blocks. {@code S} is the water slope in m/m. Fallbacks while a producer has not landed are the neutral
 * values of {@link Inputs.Builder}: {@code lossShare 0}, {@code swallet false}, {@code hasTread false}, a {@code rho} the caller
 * computes as {@code 2 belt / W}, and {@code floorWidth NaN} (UNDERFIT off without the floor tables).
 */
public final class RiverTypeLaw {
    private RiverTypeLaw() {}

    public static final double KM = 1000;
    /**
     * The braid-meander threshold at W = 20 blocks, m/m. SOURCE (docs lookup, first commit): Leopold and Wolman 1957 (USGS
     * Professional Paper 282-B) give the gravel-bed threshold {@code S = 0.060 Q^-0.44} with Q the discharge in cfs, braided
     * above and meandering below (seen quoted in a Colorado CWCB document, a secondary source; the primary paper was NOT read).
     * Converting cfs to m3/s (x 35.31) gives {@code S = 0.0125 Q^-0.44}, the design's {@code .012 Q^-.44}; at 10 m3/s that is
     * {@code .0044}. VERIFIED: the coefficient and exponent as quoted, and the unit conversion. STILL ESTIMATE: that a 20-block
     * river carries about 10 m3/s, and the {@code W ~ Q^.5} hydraulic geometry that turns the line into {@code (W/20)^-.88};
     * Xu (2004) found the line a weak discriminator over mixed beds. A PHYSICS constant, frozen with {@code R_LV} in VF-1's last
     * commit, never tuned to a bar.
     */
    public static final double S_C20 = .0044;
    /** Anastomosing ceiling at W = 20 and its clamp (2.2). ESTIMATE. */
    public static final double S_A20 = .0005, S_A_MIN = .0002, S_A_MAX = .003;
    /** Historical RT-6a threshold, retained for standalone transmission-loss diagnostics. It no longer removes river water. */
    public static final double Q_DRY = 3;
    /** Historical RT-6a aridity threshold; no active classifier rule uses it. */
    public static final double ARID_DRY = .75;
    /** The legacy gate the scale-free braid term replaced (a small stream could never braid); a test names what was removed. */
    public static final double LEGACY_BRAID_ACC = 8;

    /** The rule order of 2.2, first match wins. {@link RiverType#RIFFLE_POOL} is the last and always matches. */
    static final RiverType[] ORDER = {
            RiverType.FALL_STAIRS, RiverType.HANGING_FALLS, RiverType.LAKE_CHAIN, RiverType.KARST_SINK, RiverType.TUFA,
            RiverType.GEOTHERMAL, RiverType.LAVA_FLOW, RiverType.DELTA, RiverType.ESTUARY,
            RiverType.GORGE, RiverType.CASCADE, RiverType.STEP_POOL, RiverType.UNDERFIT, RiverType.BRAIDED,
            RiverType.ANASTOMOSING, RiverType.WANDERING, RiverType.TERRACED, RiverType.MEANDERING,
            RiverType.CONFINED_MEANDER, RiverType.PLANE_BED, RiverType.SAND_BED, RiverType.SPRING_CREEK,
            RiverType.RIFFLE_POOL};

    /** The inputs of one station (2.2). Build with {@link Builder}; every default is the neutral value. */
    public record Inputs(
            double slope, double acc, double bar, double W, double D, double phi, double coarse, double hard, double carb,
            double relief, double rho, double moisture, double temperature, double arid, double springUp, boolean resurgenceUp,
            boolean glacier, double heat, boolean geyserBasin, boolean trough, double floorWidth, boolean lava, int falls1km,
            int lakes3km, boolean glacialFallBetween, boolean hangingFall, boolean swallet, double lossShare, double terrace,
            boolean hasTread, boolean mouth, boolean delta, double canyon, double slot, double braid, double anast, Label label,
            double shiftRR, double peat, double unitReach, double unitAn, double u, double u2, boolean frozen, boolean beaver) {

        public static Builder builder() {
            return new Builder();
        }

        public Builder toBuilder() {
            Builder b = new Builder();
            b.slope = slope; b.acc = acc; b.bar = bar; b.W = W; b.D = D; b.phi = phi; b.coarse = coarse; b.hard = hard;
            b.carb = carb; b.relief = relief; b.rho = rho; b.moisture = moisture; b.temperature = temperature; b.arid = arid;
            b.springUp = springUp; b.resurgenceUp = resurgenceUp; b.glacier = glacier; b.heat = heat; b.geyserBasin = geyserBasin;
            b.trough = trough; b.floorWidth = floorWidth; b.lava = lava; b.falls1km = falls1km; b.lakes3km = lakes3km;
            b.glacialFallBetween = glacialFallBetween; b.hangingFall = hangingFall; b.swallet = swallet; b.lossShare = lossShare;
            b.terrace = terrace; b.hasTread = hasTread; b.mouth = mouth; b.delta = delta; b.canyon = canyon; b.slot = slot;
            b.braid = braid; b.anast = anast; b.label = label; b.shiftRR = shiftRR; b.peat = peat; b.unitReach = unitReach;
            b.unitAn = unitAn; b.u = u; b.u2 = u2; b.frozen = frozen; b.beaver = beaver;
            return b;
        }

        /** The same station with the rarity hash replaced (the census re-classifies with {@code u = .5} for VB-8). */
        public Inputs withU(double newU) {
            return toBuilder().u(newU).build();
        }

        /** The {@link PatternClassifier} inputs of this station. */
        PatternClassifier.Inputs pattern() {
            return new PatternClassifier.Inputs(slope, W, D, acc, bar, braid, anast, hard, coarse, moisture, unitReach, unitAn);
        }

        /** Mutable builder; defaults are a neutral mid-slope gravel station that matches only RIFFLE_POOL. */
        public static final class Builder {
            double slope = .005, acc = 20, bar = 5, W = 10, D = 1, phi = .4, coarse = .5, hard = .3, carb = 0, relief = 0,
                    rho = 2, moisture = .5, temperature = .5, arid = 0, springUp = Double.POSITIVE_INFINITY, floorWidth = Double.NaN,
                    lossShare = 0, terrace = 0, canyon = 0, slot = 0, braid = 0, anast = 0, shiftRR = RiverPlanform.ANCHOR_SHIFT_LOG10,
                    peat = 0, unitReach = .5, unitAn = .9, u = .5, u2 = .5, heat = 0;
            boolean resurgenceUp, glacier, geyserBasin, trough, lava, glacialFallBetween, hangingFall, swallet, hasTread, mouth,
                    delta, frozen, beaver;
            int falls1km, lakes3km;
            Label label = Label.STRAIGHT;

            public Builder slope(double v) { slope = v; return this; }
            public Builder acc(double v) { acc = v; return this; }
            public Builder bar(double v) { bar = v; return this; }
            public Builder W(double v) { W = v; return this; }
            public Builder D(double v) { D = v; return this; }
            public Builder phi(double v) { phi = v; return this; }
            public Builder coarse(double v) { coarse = v; return this; }
            public Builder hard(double v) { hard = v; return this; }
            public Builder carb(double v) { carb = v; return this; }
            public Builder relief(double v) { relief = v; return this; }
            public Builder rho(double v) { rho = v; return this; }
            public Builder moisture(double v) { moisture = v; return this; }
            public Builder temperature(double v) { temperature = v; return this; }
            public Builder arid(double v) { arid = v; return this; }
            public Builder springUp(double v) { springUp = v; return this; }
            public Builder resurgenceUp(boolean v) { resurgenceUp = v; return this; }
            public Builder glacier(boolean v) { glacier = v; return this; }
            public Builder heat(double v) { heat = v; return this; }
            public Builder geyserBasin(boolean v) { geyserBasin = v; return this; }
            public Builder trough(boolean v) { trough = v; return this; }
            public Builder floorWidth(double v) { floorWidth = v; return this; }
            public Builder lava(boolean v) { lava = v; return this; }
            public Builder falls1km(int v) { falls1km = v; return this; }
            public Builder lakes3km(int v) { lakes3km = v; return this; }
            public Builder glacialFallBetween(boolean v) { glacialFallBetween = v; return this; }
            public Builder hangingFall(boolean v) { hangingFall = v; return this; }
            public Builder swallet(boolean v) { swallet = v; return this; }
            public Builder lossShare(double v) { lossShare = v; return this; }
            public Builder terrace(double v) { terrace = v; return this; }
            public Builder hasTread(boolean v) { hasTread = v; return this; }
            public Builder mouth(boolean v) { mouth = v; return this; }
            public Builder delta(boolean v) { delta = v; return this; }
            public Builder canyon(double v) { canyon = v; return this; }
            public Builder slot(double v) { slot = v; return this; }
            public Builder braid(double v) { braid = v; return this; }
            public Builder anast(double v) { anast = v; return this; }
            public Builder label(Label v) { label = v; return this; }
            public Builder shiftRR(double v) { shiftRR = v; return this; }
            public Builder peat(double v) { peat = v; return this; }
            public Builder unitReach(double v) { unitReach = v; return this; }
            public Builder unitAn(double v) { unitAn = v; return this; }
            public Builder u(double v) { u = v; return this; }
            public Builder u2(double v) { u2 = v; return this; }
            public Builder frozen(boolean v) { frozen = v; return this; }
            public Builder beaver(boolean v) { beaver = v; return this; }

            public Inputs build() {
                return new Inputs(slope, acc, bar, W, D, phi, coarse, hard, carb, relief, rho, moisture, temperature, arid,
                        springUp, resurgenceUp, glacier, heat, geyserBasin, trough, floorWidth, lava, falls1km, lakes3km,
                        glacialFallBetween, hangingFall, swallet, lossShare, terrace, hasTread, mouth, delta, canyon, slot, braid,
                        anast, label, shiftRR, peat, unitReach, unitAn, u, u2, frozen, beaver);
            }
        }
    }

    /** {@code rho = 2 belt / W}: the room ratio before VF-2a supplies it from the floor tables (belt is the half width). */
    public static double rhoFromBelt(double belt, double W) {
        return 2 * belt / Math.max(.5, W);
    }

    /** The scale-free terms of 2.2, computed once per station. */
    public record Terms(double c, double sC, double sA, double shiftW, double Ks, double braidS, double anastS) {}

    /** The classified station: the type, its modifier bits ({@code RiverType.MOD_*}) and its water class. */
    public record Result(RiverType type, int modifiers, WaterClass water) {
        public boolean has(int mod) {
            return (modifiers & mod) != 0;
        }
    }

    // ---- the scale-free terms ----------------------------------------------------------------------------------------

    /** {@code S_c(W) = S_C20 (W / 20)^-.88}: the stream's own braid line. */
    public static double sC(double W) {
        return S_C20 * StrictMath.pow(Math.max(.5, W) / 20, -.88);
    }

    /** {@code S_a(W) = clamp(.0005 (W / 20)^-.88, .0002, .003)}: the stream's own anastomosing ceiling. */
    public static double sA(double W) {
        return RiverMath.clamp(S_A20 * StrictMath.pow(Math.max(.5, W) / 20, -.88), S_A_MIN, S_A_MAX);
    }

    /** {@code shift_W = .88 log10(20 / W)}: the same line as a shift of the K anchors. */
    public static double shiftW(double W) {
        return .88 * StrictMath.log10(20 / Math.max(.5, W));
    }

    /** The room a K needs, in channel widths: {@code 1 + 9 (K - 1)} up to K 2, then 10 (the belt of a sine-generated curve of
     *  wavelength 11 W). {@code MeanderLaw} exposes no belt function of (K, W) alone (its belt takes a class cap, a room and
     *  edge clamps), so this closed form is used, as 2.2 allows; there is no function to log a difference against. */
    public static double rhoNeed(double K) {
        return K >= 2 ? 10 : 1 + 9 * (K - 1);
    }

    public static Terms terms(Inputs in) {
        return terms(in, in.W);
    }

    /** The scale-free terms with the stream size they are read against replaced by {@code scaleW}. {@code terms(in)} is
     *  {@code terms(in, in.W)}. The census calls it with {@code scaleW = 20} for its OLD column: a classifier whose braid line
     *  and K anchors do not move with the stream's size (the revision 2 behaviour), for the record only. */
    public static Terms terms(Inputs in, double scaleW) {
        double W = Math.max(.5, scaleW);
        double c = PatternClassifier.cohesion(in.coarse, in.moisture);
        double sC = sC(W), sA = sA(W), shiftW = shiftW(W);
        double shift = RiverMath.clamp(in.shiftRR + shiftW, -PatternClassifier.MAX_SHIFT_LOG10, PatternClassifier.MAX_SHIFT_LOG10);
        double Ks = PatternClassifier.provisionalK(in.pattern(), shift);
        double S = Math.max(PatternClassifier.S_MIN, in.slope);
        double braidS = Math.max(in.braid, RiverMath.smooth((StrictMath.log10(S / sC) + .15) / .3) * (1 - c)
                * RiverMath.smooth((in.phi - .35) / .3));
        double anastS = Math.max(in.anast, (1 - RiverMath.smooth(S / sA)) * RiverMath.smooth((c - .55) / .2)
                * RiverMath.smooth((in.moisture - .5) / .2));
        return new Terms(c, sC, sA, shiftW, Ks, braidS, anastS);
    }

    // ---- the rules ----------------------------------------------------------------------------------------------------

    private static boolean matches(RiverType t, Inputs in, Terms k) {
        double S = in.slope, W = in.W;
        switch (t) {
            case FALL_STAIRS: return in.falls1km >= 3;
            case HANGING_FALLS: return in.hangingFall;
            case LAKE_CHAIN: return in.lakes3km >= 3 && in.temperature < .35 && in.glacialFallBetween;
            case KARST_SINK: return in.swallet;
            case TUFA: return in.carb >= .6 && (in.springUp <= 5 * KM || in.resurgenceUp) && in.temperature >= .45
                    && S >= .004 && S <= .06 && in.moisture >= .35 && in.u < .35;
            case GEOTHERMAL: return in.heat >= .5 || in.geyserBasin;
            case LAVA_FLOW: return in.lava;
            case EPHEMERAL: return false; // retired; aridity and transmission loss no longer dry the river
            case DELTA: return in.mouth && in.delta;
            case ESTUARY: return in.mouth && !in.delta && S < .0005 && in.phi < .3;
            case GORGE: return Math.max(in.canyon, in.slot) >= .5;
            case CASCADE: return S >= .08 || (S >= .025 && W > 16);
            case STEP_POOL: return S >= .025;
            case UNDERFIT: return in.trough && !Double.isNaN(in.floorWidth) && W < .1 * in.floorWidth;
            case BRAIDED: return (k.braidS >= .35 || (in.glacier && S >= .5 * k.sC && in.phi >= .5)
                    || (in.arid >= .5 && in.phi >= .6 && S >= .7 * k.sC)) && in.rho >= 8;
            case ANASTOMOSING: return (k.anastS >= .3 || in.label == Label.ANABRANCHING) && S < k.sA && in.rho >= 10;
            case WANDERING: return (in.label == Label.WANDERING || k.braidS >= .15) && in.rho >= 4;
            case TERRACED: return in.terrace >= .4 && in.hasTread;
            case MEANDERING: return k.Ks >= 1.3 && S < k.sC && in.rho >= rhoNeed(k.Ks) + 2;
            case CONFINED_MEANDER: return k.Ks >= 1.3;
            case PLANE_BED: return S >= .01;
            case SAND_BED: return in.coarse < .3 && S < .002;
            case SPRING_CREEK: return in.springUp <= 3 * KM && in.carb >= .4 && S < .01;
            case RIFFLE_POOL: return true;
            default: return false;
        }
    }

    /** The first matching type of the rule order. */
    public static RiverType type(Inputs in) {
        return type(in, terms(in), 0L);
    }

    /** The first matching type whose bit ({@code 1L << ordinal}) is not in {@code mask} (the runner-up of the run pass). RIFFLE_POOL,
     *  the final fallback, is never masked, so a station always has a type. */
    public static RiverType type(Inputs in, Terms k, long mask) {
        for (RiverType t : ORDER) {
            if ((mask & (1L << t.ordinal())) != 0 && t != RiverType.RIFFLE_POOL) continue;
            if (matches(t, in, k)) return t;
        }
        return RiverType.RIFFLE_POOL;
    }

    /** Type, modifiers and water class of one station (before the run pass). */
    public static Result classify(Inputs in) {
        return decorate(in, type(in));
    }

    /** The runner-up of a station: the first rule that matches with {@code masked}'s own rule masked. */
    public static Result classifyWithout(Inputs in, RiverType masked) {
        return decorate(in, type(in, terms(in), 1L << masked.ordinal()));
    }

    /** The modifier bits and water class of a station whose FINAL type (after the run pass) is {@code type}. The AUFEIS bit
     *  depends on the final type, which is why this is separate from {@link #type}. */
    public static Result decorate(Inputs in, RiverType type) {
        int mod = 0;
        if (in.frozen) {
            mod |= RiverType.MOD_FROZEN;
            if ((in.springUp <= 3 * KM || type == RiverType.BRAIDED || type == RiverType.WANDERING) && in.u2 < .4) {
                mod |= RiverType.MOD_AUFEIS;
            }
        }
        if (in.beaver) mod |= RiverType.MOD_BEAVER;
        if (type == RiverType.CONFINED_MEANDER && in.hard >= .6 && in.relief >= 20) mod |= RiverType.MOD_ENTRENCHED;
        if (type == RiverType.GORGE && in.slot >= .5 && in.slot >= in.canyon) mod |= RiverType.MOD_SLOT;
        return new Result(type, mod, water(in, type));
    }

    /** The water-colour class (2.1). ESTIMATE thresholds, RT-22 owns the colours; first match: TURQUOISE (tufa), MILKY (glacial
     *  flour), BLACK (peat, wet), CLEAR (spring or karst fed, low supply), MUDDY (high supply, fine, flat). */
    static WaterClass water(Inputs in, RiverType type) {
        if (type == RiverType.TUFA) return WaterClass.TURQUOISE;
        if (in.glacier) return WaterClass.MILKY;
        if (in.peat >= .5 && in.moisture >= .7) return WaterClass.BLACK;
        if ((in.springUp <= 3 * KM || in.carb >= .6) && in.phi < .3) return WaterClass.CLEAR;
        if (in.phi >= .5 && in.coarse < .4 && in.slope < .003) return WaterClass.MUDDY;
        return WaterClass.VANILLA;
    }
}
