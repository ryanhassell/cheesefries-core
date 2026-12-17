package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tornado, landspout, waterspout and band-tornado physics, stepper item 8b: right after the convective cells (SEVERE-VORTICES 1.2,
 * task SV-3). With {@link VortexParams#ENABLED} off (phase 2) {@link #step} does nothing, so every phase-1 and phase-2
 * output stays bit-identical; the physics itself is {@link #run}, which tests call directly.
 *
 * <p><b>Genesis.</b> A SUPERCELL is tested once per atmosphere step on the end-of-step state while it is not yet tornadic and its
 * age fraction is under {@link #HAZARD_WINDOW_END} (SV-18, 3.3 L3): tornadic when the same hashed draw {@code unit(seed, TOR, 0, id)}
 * is below {@link #pTor} now, so the cell is tornadic iff the draw is below the maximum hazard over the window; the result is kept in
 * {@link ConvectiveCell#tornadoBits}. {@link #pTor} is capped at {@link #P_TOR_CAP} (0.30) and never raised to make up for missing
 * supercells; a split child starts with no bits. A tornadic cell touches down when its age fraction reaches
 * {@link #touchdownFraction}; after the first tornado ropes out a second one (probability 0.4, only while {@code a < 0.8}) may
 * follow, at most two per cell. A SHOWER or THUNDER cell over open water draws a waterspout once, at MATURE.
 * On land a mature shower waits for thunder before drawing a landspout. The two spout types share a latch.
 * Band tornadoes (sub-part 3b) are drawn per step in a landfalling cyclone's right-front quadrant.
 *
 * <p><b>Time.</b> A tornado is born at the end of a step, at a tick that is a multiple of {@link AtmosState#STEP_TICKS}, so
 * {@link Tornado#birthTick} is a multiple of 4 and the client's {@code frame tick - 4 * ageQ} equals it exactly; its age grows
 * by the span of every later step. Its centre moves with the step, the wobble is added analytically and never stepped
 * ({@link #wobbleAt}). Radii are quantised to the record's 1/16 block, so the server and a decoded frame agree to the bit.
 */
final class AtmosTornadoes {
    private AtmosTornadoes() {}

    /** Hash salt of every tornado draw (a private stream; the index says which draw). */
    static final long TOR = 0x3E5C91A7D20B64F8L;

    /** Draw indices (see {@link #draw}); the cell draws use the cell id, the tornado draws the tornado id. */
    static final int D_TORNADIC = 0, D_TOUCHDOWN = 2, D_SECOND = 3, D_SENSE = 4, D_PEAK = 5, D_LIFE = 6, D_RADIUS = 7,
            D_SPOUT = 8, D_SPOUT_SENSE = 9, D_BAND = 10, D_BAND_ANGLE = 11, D_BAND_RADIUS = 12, D_ID = 13, D_LANDSPOUT = 14;

    // ---- numbers of section 1.2 ----

    public static final double P_TOR_PREFACTOR = 0.30, P_TOR_CAP = 0.30, LEFT_MOVER_FACTOR = 0.2;
    public static final double TOR_ZB0 = 110.0, TOR_ZB_SPAN = 40.0, TOR_SHEAR0 = 6.0, TOR_SHEAR_SPAN = 10.0,
            TOR_CAPE0 = 500.0, TOR_CAPE_SPAN = 1_500.0, LAND_GATE = 0.5;
    public static final double SECOND_PROB = 0.4, SECOND_MAX_AGE_FRACTION = 0.8, ANTICYCLONIC_PROB = 0.02;
    public static final double FORMING_END = 0.15;
    /** Touchdown age fraction {@code a_g = 0.20 + 0.30 u} (3.3 lower-{@code a_g} lever). */
    public static final double TOUCHDOWN_BASE = 0.20, TOUCHDOWN_SPAN = 0.30;
    public static final double V_MIN = 29.0, V_SPAN = 70.0, V_CAP = 95.0;
    public static final double LIFE_BASE = 1_200.0, LIFE_SPAN = 10_800.0;
    public static final double RC_BASE = 10.0, RC_SPAN = 50.0, RC_CAP = 80.0, RC_STEP = 1.0 / 16.0;
    public static final int ROPE_MIN_TORNADO = 600, ROPE_MIN_OTHER = 200;
    public static final double ROPE_LEFT_PUSH = 4.0;
    public static final double SLOPE0 = 0.15, SLOPE_SPAN = 0.3, SLOPE_LOSS = 0.3;
    public static final double WATER_FACTOR = 0.9, OPEN_WATER_REACH = 3_000.0, OPEN_WATER_TAU = 1_200.0;
    public static final double DEAD_PARENT_W = 10.0;
    /** Placement offsets of 1.2: {@code p = cell − 0.25 r v̂ + 0.30 r sgn CW(v̂)}. */
    public static final double PLACE_BACK = 0.25, PLACE_SIDE = 0.30;

    /** Waterspouts: the draw, the hard SST gate and the ranges. */
    public static final double P_WS = 0.03, WS_OPEN_WATER = 0.8, WS_SST_HARD = 18.0, WS_SENSE_PROB = 0.7, WS_LAND_TAU = 200.0;
    public static final double WS_V_MIN = 18.0, WS_V_MAX = 35.0, WS_LIFE_MIN = 600.0, WS_LIFE_SPAN = 1_800.0,
            WS_RC_MIN = 4.0, WS_RC_MAX = 10.0;

    /** Band tornadoes (3b): landfalling cyclone gate, quadrant annulus in radii of maximum wind, probability, ceilings. */
    public static final double BAND_VMAX_MIN = 33.0, BAND_R_MIN = 2.0, BAND_R_MAX = 6.0, BAND_PROB = 0.01,
            BAND_V_MAX = 49.0, BAND_LIFE_MAX = 3_600.0, BAND_LIFE_MIN = 600.0;

    /**
     * Meter-only numbers (SV-17, counts only, never read by the physics): the SHADOW law of 3.3 (ramps {@code (shear-6)/10} and
     * {@code (CAPE-500)/1500}, prefactor 0.25), which SV-18 has since installed as the live law (so the shadow and live columns now
     * agree at the starting prefactor); the end of the evaluation window of the hazard ({@code a < 0.75}) and the late-retry mark.
     */
    public static final double SHADOW_SHEAR0 = 6.0, SHADOW_SHEAR_SPAN = 10.0, SHADOW_CAPE0 = 500.0, SHADOW_CAPE_SPAN = 1_500.0,
            SHADOW_PREFACTOR = 0.25, HAZARD_WINDOW_END = 0.75, RETRY_LATE_A = 0.85;
    /** Weak, short-lived funnels under low thunderstorms with little shear. */
    public static final double P_LS = 0.02, LS_V_MAX = 38.0;
    public static final long LS_LIFE_MIN = 600, LS_LIFE_MAX = 1_800;

    /** What happened to a tornadic cell's touchdown, one event per step per path (each refusal counted at its own line). */
    public enum Outcome {
        SPAWNED_FIRST, SPAWNED_SECOND, PARENT_DEAD, RETRY_LATE, OFFSET_OFF_MAP, OFFSET_OVER_WATER, AT_CAP, SECOND_BLOCKED
    }

    /** One supercell evaluated this step ({@code a < 0.75}): its environment, the factors of the old and the shadow law, the bits. */
    public record Sample(long cellId, double a, double zb, double shear, double cape, double land, boolean leftMover,
                         int bitsBefore, boolean tornadicAfter, double pOld, double pShadow, double fZb, double fShearOld,
                         double fCapeOld, double fShearNew, double fCapeNew) {}

    /** One touchdown event of a tornadic cell; {@code n} 0 first / 1 second tornado; {@code centreLand}: the parent centre is over land. */
    public record Event(long cellId, Outcome outcome, double a, int n, boolean centreLand) {}

    /** The landspout hazard of a land THUNDER cell at a MATURE step (the aggregator keeps the first per id). */
    public record LandspoutSample(long cellId, double p) {}

    /**
     * What a step of the tornado physics did, for the soak and the tests (SV-17; counts only, not part of the state, the digest or
     * any frame). Lists are filled only while {@link #sampling} (the soak switches it on through {@link VortexParams#testMeters}).
     */
    public static final class Report {
        public boolean sampling = VortexParams.testMeters;
        public final List<Sample> supercells = new ArrayList<>();
        public final List<Event> events = new ArrayList<>();
        public final List<LandspoutSample> landspouts = new ArrayList<>();
        public final int[] outcomes = new int[Outcome.values().length];
        /** Waterspout draws made (a MATURE SHOWER or THUNDER cell over open water), cells refused for land, and for a cold sea. */
        public int spoutDraws, spoutLandFail, spoutSstFail, spoutSpawned;
        /** Band tornadoes: cyclones that passed the landfall gate, draws that succeeded, tornadoes born. */
        public int bandCandidates, bandDraws, bandSpawned;

        void event(long cellId, Outcome o, double a, int n, boolean centreLand) {
            outcomes[o.ordinal()]++;
            if (sampling) events.add(new Event(cellId, o, a, n, centreLand));
        }

        public int count(Outcome o) {
            return outcomes[o.ordinal()];
        }
    }

    // ---- pure laws ----

    /**
     * The tornadic probability of a supercell (SV-18, 3.3): {@code 0.25 smooth((110 − zb)/40) smooth((shear − 6)/10)
     * smooth((CAPE − 500)/1500) [land ≥ 0.5]}, left movers × 0.2, never above {@link #P_TOR_CAP}. {@code zb} is the cloud base
     * above the ground in blocks, {@code shear} in m/s, {@code cape} in J/kg.
     */
    static double pTor(double zb, double shear, double cape, double land, boolean leftMover) {
        return pTor(zb, shear, cape, land, leftMover, P_TOR_PREFACTOR);
    }

    /** {@link #pTor} with an explicit prefactor {@code A} (the soak's ratio-set and the cap test use it; the cap applies to any {@code A}). */
    static double pTor(double zb, double shear, double cape, double land, boolean leftMover, double prefactor) {
        if (!(land >= LAND_GATE)) return 0;
        double p = prefactor * AtmosMath.smooth((TOR_ZB0 - zb) / TOR_ZB_SPAN)
                * AtmosMath.smooth((shear - TOR_SHEAR0) / TOR_SHEAR_SPAN)
                * AtmosMath.smooth((cape - TOR_CAPE0) / TOR_CAPE_SPAN);
        if (leftMover) p *= LEFT_MOVER_FACTOR;
        return Math.min(P_TOR_CAP, p);
    }

    /** The shadow law of 3.3 at {@code A = 0.25} (meter only; SV-18 installs the real one): new ramps, left movers x 0.2, capped. */
    static double pTorShadow(double zb, double shear, double cape, double land, boolean leftMover) {
        if (!(land >= LAND_GATE)) return 0;
        double p = SHADOW_PREFACTOR * AtmosMath.smooth((TOR_ZB0 - zb) / TOR_ZB_SPAN)
                * AtmosMath.smooth((shear - SHADOW_SHEAR0) / SHADOW_SHEAR_SPAN)
                * AtmosMath.smooth((cape - SHADOW_CAPE0) / SHADOW_CAPE_SPAN);
        if (leftMover) p *= LEFT_MOVER_FACTOR;
        return Math.min(P_TOR_CAP, p);
    }

    /** The landspout hazard of 3.3 L6: {@code P_LS s((CAPE-500)/1000) s((12-shear)/6) s((90-zb)/40)}. */
    static double pLandspout(double zb, double shear, double cape) {
        return P_LS * AtmosMath.smooth((cape - 500.0) / 1_000.0) * AtmosMath.smooth((12.0 - shear) / 6.0)
                * AtmosMath.smooth((90.0 - zb) / 40.0);
    }

    /** The waterspout probability of a SHOWER or THUNDER cell at MATURE over open water; 0 below the hard SST gate. */
    static double pWaterspout(double sst, double lowSpeed) {
        if (!(sst >= WS_SST_HARD)) return 0;
        return P_WS * AtmosMath.smooth((sst - 20.0) / 4.0) * AtmosMath.smooth((8.0 - lowSpeed) / 4.0);
    }

    /** One hashed draw in [0, 1): stream {@link #TOR}, draw index {@code which}, object id {@code id}. */
    static double draw(long seed, int which, long id) {
        return AtmosMath.unit(seed, TOR, which, id);
    }

    /**
     * The age fraction of the parent at which the first tornado touches down: {@code 0.20 + 0.30 unit(id, 2)} (SV-18: the replay's
     * only never-spawn cause was the parent dying first, so the window opens earlier; was 0.30 + 0.35 u).
     */
    static double touchdownFraction(long seed, long cellId) {
        return TOUCHDOWN_BASE + TOUCHDOWN_SPAN * draw(seed, D_TOUCHDOWN, cellId);
    }

    /** {@code E = 0.5 smooth((CAPE − 1000)/3000) + 0.5 smooth((shear − 15)/15)}. */
    static double energy(double cape, double shear) {
        return 0.5 * AtmosMath.smooth((cape - 1_000.0) / 3_000.0) + 0.5 * AtmosMath.smooth((shear - 15.0) / 15.0);
    }

    /** Lower edge (m/s) of each EF class; the class above ends where the next begins, EF5 at {@link #V_CAP}. */
    static final double[] EF_LO = {29, 38, 50, 61, 74, 90};
    /** Cumulative-table class probabilities of 3.3 at {@code E = 0} and {@code E = 1}, interpolated linearly in {@code E}. */
    static final double[] EF_P0 = {0.720, 0.220, 0.050, 0.009, 0.001, 0.000};
    static final double[] EF_P1 = {0.420, 0.320, 0.150, 0.075, 0.030, 0.005};

    /** The probability of EF class {@code k} (0 to 5) at energy {@code e} (clamped to 0..1); the six sum to 1. */
    static double efClassProbability(int k, double e) {
        double x = AtmosMath.clamp(e, 0, 1);
        return EF_P0[k] + x * (EF_P1[k] - EF_P0[k]);
    }

    /**
     * The peak wind in m/s (SV-18, 3.3 EF table): the class is chosen from the cumulative class probabilities at energy {@code e}
     * by {@code u}, then the speed inside the class by the remainder of {@code u} (one draw, {@code D_PEAK}); monotone in
     * {@code u}, a class of probability 0 is never chosen, capped at {@link #V_CAP}.
     */
    static double peakWind(double u, double e) {
        double cum = 0;
        int last = 0;
        for (int k = 0; k < 6; k++) if (efClassProbability(k, e) > 0) last = k;
        for (int k = 0; k <= last; k++) {
            double p = efClassProbability(k, e);
            if (p <= 0) continue;
            double hi = cum + p;
            if (u < hi || k == last) {
                double f = AtmosMath.clamp((u - cum) / p, 0, 1);
                double lo = EF_LO[k], top = k < 5 ? EF_LO[k + 1] : V_CAP;
                return Math.min(V_CAP, lo + (top - lo) * f);
            }
            cum = hi;
        }
        return V_MIN;
    }

    /** The EF-like rating (0 to 5) of a 3-second gust in m/s; -1 below 29. */
    static int efRating(double v) {
        if (v >= 90) return 5;
        if (v >= 74) return 4;
        if (v >= 61) return 3;
        if (v >= 50) return 2;
        if (v >= 38) return 1;
        return v >= 29 ? 0 : -1;
    }

    /** The core radius: {@code 10 + 50 ((vPeak − 29)/66)^0.8 (0.6 + 0.8 u3)}, capped at 80, on the record's 1/16-block grid. */
    static double coreRadius(double vPeak, double u3) {
        double s = AtmosMath.clamp((vPeak - V_MIN) / 66.0, 0, 1);
        double rc = RC_BASE + RC_SPAN * StrictMath.pow(s, 0.8) * (0.6 + 0.8 * u3);
        return quantiseRc(Math.min(RC_CAP, rc));
    }

    /** A radius rounded to the record's 1/16 block (so the server and a decoded frame use the same number). */
    static double quantiseRc(double rc) {
        return StrictMath.rint(rc / RC_STEP) * RC_STEP;
    }

    /** The life in ticks: {@code 1200 + 10800 u₂² (0.4 + 0.6 vPeak/95)}. */
    static long lifeTicks(double u2, double vPeak) {
        return Math.round(LIFE_BASE + LIFE_SPAN * u2 * u2 * (0.4 + 0.6 * vPeak / V_CAP));
    }

    /** The minimum length of the ROPE stage of a kind, ticks (600 for a tornado). */
    static int ropeMin(Tornado.Kind kind) {
        return kind == Tornado.Kind.TORNADO ? ROPE_MIN_TORNADO : ROPE_MIN_OTHER;
    }

    /** The length of the ROPE stage of a tornado of this life: a quarter of it, at least {@link #ropeMin}. */
    static long ropeLength(Tornado.Kind kind, long life) {
        return Math.max(ropeMin(kind), life / 4);
    }

    /** The stage of a tornado of this age and life: FORMING under 0.15 of the life, ROPE over the last {@link #ropeLength}. */
    static Tornado.Stage stageOf(Tornado.Kind kind, long age, long life) {
        if (life <= 0 || age >= life - ropeLength(kind, life)) return Tornado.Stage.ROPE;
        return age < FORMING_END * life ? Tornado.Stage.FORMING : Tornado.Stage.MATURE;
    }

    /**
     * The wind factor of the stage envelope: {@code smooth(a/0.15)} while FORMING, 1 while MATURE, and
     * {@code 1 − smooth((age − ropeStart)/ropeLength)} in ROPE (the minimum of the two, so a short life stays continuous).
     */
    static double windFactor(Tornado.Kind kind, long age, long life) {
        if (life <= 0) return 0;
        double form = AtmosMath.smooth(age / (FORMING_END * life));
        long rl = ropeLength(kind, life);
        long ropeStart = life - rl;
        double rope = age < ropeStart ? 1.0 : 1.0 - AtmosMath.smooth((double) (age - ropeStart) / rl);
        return Math.min(form, rope);
    }

    /** How far the funnel has descended (0 to 1): {@code smooth(a/0.15)} while FORMING, then 1. */
    static double funnelReach(long age, long life) {
        if (life <= 0) return 0;
        return AtmosMath.smooth(age / (FORMING_END * life));
    }

    /** The loss of wind on a slope: {@code 1 − 0.3 smooth((|∇h| − 0.15)/0.3)}. */
    static double terrainFactor(double slope) {
        return 1.0 - SLOPE_LOSS * AtmosMath.smooth((slope - SLOPE0) / SLOPE_SPAN);
    }

    /** The life ({@code age + L}) a tornado gets when its parent dies at {@code age}: the ROPE starts at once and lasts the minimum. */
    static long ropeLifeOnDeath(Tornado.Kind kind, long age) {
        long len = Math.max(ropeMin(kind), (age + 2) / 3);
        return age + len;
    }

    /**
     * The funnel's half-width in blocks at height {@code h01} (0 at the ground, 1 at the cloud base) for the preview and the
     * renderer's stub: a cone that flares toward the cloud, thin in ROPE. {@code reach} is {@link #funnelReach}; above the
     * reach the funnel does not exist (0).
     */
    static double funnelRadius(double h01, double rc, double reach, double windFactor, Tornado.Stage stage) {
        if (!(h01 >= 0) || h01 > 1) return 0;
        double heightFromCloud = 1.0 - h01;
        if (heightFromCloud > reach + 1e-12) return 0;
        double thin = stage == Tornado.Stage.ROPE ? 0.25 + 0.30 * windFactor : 1.0;
        double ground = 0.45 * rc * thin;
        double top = 1.6 * rc * (stage == Tornado.Stage.ROPE ? 0.6 : 1.0);
        return ground + (top - ground) * StrictMath.pow(h01, 1.6);
    }

    /** {@code p = cell − 0.25 r v̂ + 0.30 r sgn CW(v̂)} (CW of east is south), mirrored for left movers. */
    static double[] placement(double cx, double cz, double r, double vx, double vz, double northSign, boolean leftMover) {
        double sp = StrictMath.hypot(vx, vz);
        double hx = sp > 1e-6 ? vx / sp : 1.0, hz = sp > 1e-6 ? vz / sp : 0.0;
        double sgn = (northSign < 0 ? -1.0 : 1.0) * (leftMover ? -1.0 : 1.0);
        double cwx = -hz, cwz = hx;
        return new double[] {cx - PLACE_BACK * r * hx + PLACE_SIDE * r * sgn * cwx,
                cz - PLACE_BACK * r * hz + PLACE_SIDE * r * sgn * cwz};
    }

    /** The wobbled centre offset of {@code t} at weather tick {@code tick}: a pure function of the record, the id and the tick. */
    static double[] wobbleAt(Tornado t, long tick) {
        return VortexPhase.wobbleOffset((int) t.id, tick, t.birthTick, t.rc);
    }

    /**
     * A new tornado: every number drawn from hashes of {@code (seed, id)} and the environment ({@code cape}, {@code shear}).
     * {@code birthTick} must be a multiple of 4. A WATERSPOUT draws {@code vPeak} 18 to 35, life 600 to 2,400 and {@code rc} 4
     * to 10, cyclonic with probability 0.7; a BAND_TORNADO is EF0 to EF1 with a life of at most 3,600 ticks. The wind starts at 0
     * (the funnel is still in the cloud) and is set by the first {@link #run}.
     */
    static Tornado born(long seed, long id, long parentId, Tornado.Kind kind, double x, double z, double vx, double vz,
                        double baseY, double cape, double shear, long birthTick) {
        Tornado t = new Tornado();
        t.id = id;
        t.parentId = parentId;
        t.kind = kind;
        t.x = x;
        t.z = z;
        t.vx = vx;
        t.vz = vz;
        t.baseY = baseY;
        t.birthTick = birthTick;
        t.age = 0;
        t.stage = Tornado.Stage.FORMING;
        double u = draw(seed, D_PEAK, id), u2 = draw(seed, D_LIFE, id), u3 = draw(seed, D_RADIUS, id);
        switch (kind) {
            case WATERSPOUT -> {
                t.vPeak = WS_V_MIN + (WS_V_MAX - WS_V_MIN) * u;
                t.life = Math.round(WS_LIFE_MIN + WS_LIFE_SPAN * u2);
                t.rc = quantiseRc(WS_RC_MIN + (WS_RC_MAX - WS_RC_MIN) * u3);
                t.sense = draw(seed, D_SPOUT_SENSE, id) < WS_SENSE_PROB ? 1 : -1;
                t.overWater = true;
            }
            case LANDSPOUT -> {
                t.vPeak = Math.min(LS_V_MAX, peakWind(u, energy(cape, shear)));
                t.life = Math.round(LS_LIFE_MIN + (LS_LIFE_MAX - LS_LIFE_MIN) * u2);
                t.rc = quantiseRc(0.5 * coreRadius(t.vPeak, u3));
                t.sense = 1;
            }
            case BAND_TORNADO -> {
                t.vPeak = V_MIN + (BAND_V_MAX - V_MIN) * u * u;
                t.life = Math.round(BAND_LIFE_MIN + (BAND_LIFE_MAX - BAND_LIFE_MIN) * u2);
                t.rc = coreRadius(t.vPeak, u3);
                t.sense = 1;
            }
            default -> {
                t.vPeak = peakWind(u, energy(cape, shear));
                t.life = lifeTicks(u2, t.vPeak);
                t.rc = coreRadius(t.vPeak, u3);
                t.sense = draw(seed, D_SENSE, id) < ANTICYCLONIC_PROB ? -1 : 1;
            }
        }
        t.v = 0;
        t.funnelReach = 0;
        t.touchdown = false;
        return t;
    }

    /**
     * A commanded tornado or waterspout (SV-12): {@link #born} with the hashed draws, then the peak wind set to {@code vPeak}
     * (the rating's mid value), the core radius redrawn for it and, when {@code life > 0}, the life replaced (never shortened
     * below the natural draw). Flagged {@code commanded}.
     */
    static Tornado bornCommanded(long seed, long id, long parentId, Tornado.Kind kind, double x, double z, double vx, double vz,
                                 double baseY, long birthTick, double vPeak, long life) {
        Tornado t = born(seed, id, parentId, kind, x, z, vx, vz, baseY, 0.0, 0.0, birthTick);
        t.commanded = true;
        t.vPeak = Math.min(V_CAP, vPeak);
        if (kind == Tornado.Kind.TORNADO) t.rc = coreRadius(t.vPeak, draw(seed, D_RADIUS, id));
        if (life > t.life) t.life = life;
        if (kind == Tornado.Kind.WATERSPOUT && t.life < 1_800L) t.life = 1_800L;
        return t;
    }

    // ---- the stepper seam ----

    /**
     * Steps the tornadoes of {@code ctx.work} by {@code ctx.span} ticks. A no-op while the vortex slot is disabled, and (SV-20)
     * an early return, before {@link #run} builds its per-step maps, when no tornado is alive, natural genesis is off and no
     * commanded cyclone is alive to throw a band tornado.
     */
    static void step(VortexStepContext ctx) {
        if (!VortexParams.enabled()) return;
        if (ctx.work.tornadoes.isEmpty() && !ctx.naturalGenesis && !anyCommandedCyclone(ctx.work)) return;
        run(ctx);
    }

    private static boolean anyCommandedCyclone(AtmosState s) {
        for (TropicalCyclone c : s.cyclones) if (c != null && c.commanded) return true;
        return false;
    }

    /** Test-only count of entries into {@link #run} past its guards (SV-20: an idle natural-off step must not enter it). */
    static final java.util.concurrent.atomic.LongAdder RUN_ENTRIES = new java.util.concurrent.atomic.LongAdder();

    /** The physics of one step (births, then motion and stages of the tornadoes already alive); tests call it directly. */
    static void run(VortexStepContext ctx) {
        if (ctx.env == null || ctx.span <= 0) return;
        RUN_ENTRIES.increment();
        AtmosState s = ctx.work;
        AtmosCells.Ctx cc = new AtmosCells.Ctx(s, ctx.env, ctx.seed, ctx.k, ctx.span, null, ctx.budget, ctx.stamps,
                ctx.cellsReport);
        long endTick = (ctx.k + ctx.span / AtmosState.STEP_TICKS) * (long) AtmosState.STEP_TICKS;

        Map<Long, ConvectiveCell> cells = new HashMap<>();
        for (ConvectiveCell c : s.cells) if (c != null) cells.put(c.id, c);
        Map<Long, TropicalCyclone> cyclones = new HashMap<>();
        for (TropicalCyclone c : s.cyclones) if (c != null) cyclones.put(c.id, c);

        // 1. the tornadoes alive at the start of the step (born earlier), in id order.
        List<Tornado> alive = new ArrayList<>(s.tornadoes);
        alive.sort(Comparator.comparingLong(t -> t.id));
        Map<Long, Integer> active = new HashMap<>();
        for (Tornado t : alive) {
            if (!stepOne(ctx, cc, t, cells, cyclones)) {
                s.tornadoes.remove(t);
            } else if (t.stage != Tornado.Stage.ROPE) {
                active.merge(t.parentId, 1, Integer::sum);
            }
        }

        // 2. births, cells in id order, then cyclones in id order.
        List<ConvectiveCell> order = new ArrayList<>(cells.values());
        order.sort(Comparator.comparingLong(c -> c.id));
        // SV-20 (V2 3.7): the flag gates BIRTHS only. The cell loop (supercell tornadoes, waterspouts, landspouts) runs only
        // with natural genesis; a band tornado needs it too unless its cyclone was commanded (then it is born commanded).
        // The tornadoes already alive were stepped above whatever the flag says; a command never passes through here.
        if (ctx.naturalGenesis) for (ConvectiveCell c : order) birthsOfCell(ctx, cc, c, endTick, active);
        List<TropicalCyclone> cycOrder = new ArrayList<>(cyclones.values());
        cycOrder.sort(Comparator.comparingLong(c -> c.id));
        for (TropicalCyclone c : cycOrder) if (ctx.naturalGenesis || c.commanded) bandBirth(ctx, cc, c, endTick);
        s.tornadoes.sort(Comparator.comparingLong(t -> t.id));
    }

    private static boolean parentDead(ConvectiveCell p) {
        return p == null || p.stage == ConvectiveCell.Stage.MERGED
                || (p.stage == ConvectiveCell.Stage.DISSIPATING && p.w < DEAD_PARENT_W);
    }

    private static boolean cycloneGone(TropicalCyclone c) {
        return c == null || c.stage == TropicalCyclone.Stage.REMNANT || c.stage == TropicalCyclone.Stage.EXTRATROPICAL;
    }

    /** Steps one tornado by the span; false when it is to be removed. */
    private static boolean stepOne(VortexStepContext ctx, AtmosCells.Ctx cc, Tornado t, Map<Long, ConvectiveCell> cells,
                                   Map<Long, TropicalCyclone> cyclones) {
        AtmosCells.Env env = ctx.env;
        int span = ctx.span;
        AtmosCells.Stencil st = cc.stencil(t.x, t.z);
        double land = st.of(env.land);
        double northSign = st.of(env.north) < 0 ? -1.0 : 1.0;

        // The parent: its death sends the tornado to ROPE at once, with the ROPE length of a life shortened to match.
        boolean dead;
        double pvx = t.vx, pvz = t.vz;
        if (t.kind == Tornado.Kind.BAND_TORNADO) {
            TropicalCyclone cy = cyclones.get(t.parentId);
            dead = cycloneGone(cy);
            if (!dead) {
                pvx = cy.vx;
                pvz = cy.vz;
            }
        } else {
            ConvectiveCell p = cells.get(t.parentId);
            dead = parentDead(p);
            if (!dead) {
                pvx = p.vx;
                pvz = p.vz;
                t.baseY = p.baseY;
            }
        }
        if (dead && t.stage != Tornado.Stage.ROPE) {
            t.life = ropeLifeOnDeath(t.kind, t.age);
            t.stage = Tornado.Stage.ROPE;
        }

        // Motion: the parent's while it lives; in ROPE 4 m/s to the left of the motion (north; mirrored south), spread over
        // the first 600 ticks of the ROPE, never as a jump (the velocity relaxes toward the parent's with a 100-tick constant).
        long ropeStart = t.life - ropeLength(t.kind, t.life);
        if (!dead) {
            // A living parent: relax to its velocity; once the tornado is in its natural ROPE the target also carries the
            // 4 m/s left turn, ramped in smoothly over the first 600 ticks of the ROPE so nothing ever jumps.
            double tx = pvx, tz = pvz;
            if (t.age >= ropeStart) {
                double ramp = AtmosMath.smooth(Math.min(1.0, (double) (t.age - ropeStart) / 600.0));
                double psp = StrictMath.hypot(pvx, pvz);
                if (psp > 0.1 && ramp > 0) {
                    tx += ROPE_LEFT_PUSH * ramp * northSign * (pvz / psp);
                    tz += ROPE_LEFT_PUSH * ramp * northSign * (-pvx / psp);
                }
            }
            double f = Math.min(1.0, span / 100.0);
            t.vx += (tx - t.vx) * f;
            t.vz += (tz - t.vz) * f;
        } else {
            long ropeAge = Math.max(0, t.age - ropeStart);
            double portion = (Math.min(ropeAge + span, 600L) - Math.min(ropeAge, 600L)) / 600.0;
            double sp = StrictMath.hypot(t.vx, t.vz);
            if (sp > 0.1 && portion > 0) {
                t.vx += ROPE_LEFT_PUSH * portion * northSign * (t.vz / sp);
                t.vz += ROPE_LEFT_PUSH * portion * northSign * (-t.vx / sp);
            }
        }
        // Weather motion (AtmosMotion): the tornado keeps its velocity (its parent's) and travels motionScale times it.
        double[] p = env.topo.wrap(t.x + t.vx * span / 20.0 * ctx.motionScale, t.z + t.vz * span / 20.0 * ctx.motionScale);
        t.x = p[0];
        t.z = p[1];
        if (!env.topo.inHalo(t.x, t.z)) return false;

        t.age += span;
        if (t.age >= t.life) return false;

        // Water and land: a tornado over water gets the waterspout look and 0.9 of its wind; far from land it decays with
        // tau 1,200 ticks; a waterspout over land decays with tau 200 ticks.
        AtmosCells.Stencil st2 = cc.stencil(t.x, t.z);
        land = st2.of(env.land);
        boolean over = land < LAND_GATE;
        t.overWater = over;
        if (t.kind == Tornado.Kind.WATERSPOUT) {
            if (!over) t.vPeak *= StrictMath.exp(-span / WS_LAND_TAU);
        } else if (over && farFromLand(cc, t.x, t.z)) {
            t.vPeak *= StrictMath.exp(-span / OPEN_WATER_TAU);
        }
        if (t.vPeak < 8.0) return false;

        t.stage = stageOf(t.kind, t.age, t.life);
        double slope = StrictMath.hypot(st2.of(env.gradX), st2.of(env.gradZ));
        double target = t.vPeak * windFactor(t.kind, t.age, t.life)
                * terrainFactor(slope) * (over && t.kind != Tornado.Kind.WATERSPOUT ? WATER_FACTOR : 1.0);
        target = Math.min(V_CAP, target);
        t.v = t.stage == Tornado.Stage.ROPE ? Math.min(t.v, target) : target;
        t.funnelReach = funnelReach(t.age, t.life);
        t.touchdown = t.funnelReach >= 1.0;
        return true;
    }

    /** True when the point and a ring of eight points 3,000 blocks round it are all water. */
    private static boolean farFromLand(AtmosCells.Ctx cc, double x, double z) {
        for (int k = 0; k < 8; k++) {
            double a = VortexPhase.TWO_PI * k / 8.0;
            double[] w = cc.env.topo.wrap(x + OPEN_WATER_REACH * StrictMath.cos(a), z + OPEN_WATER_REACH * StrictMath.sin(a));
            if (cc.stencil(w[0], w[1]).of(cc.env.land) >= LAND_GATE) return false;
        }
        return true;
    }

    private static long newId(VortexStepContext ctx, long parent, int n) {
        long id = AtmosMath.mixId(ctx.seed, TOR, ctx.k, parent * 4 + n);
        outer:
        while (true) {
            if (id != 0) {
                for (Tornado t : ctx.work.tornadoes) {
                    if (t.id == id) {
                        id = org.realisticworldgen.planet.Noise.mix(id + 1);
                        continue outer;
                    }
                }
                return id;
            }
            id = org.realisticworldgen.planet.Noise.mix(id + 1);
        }
    }

    private static void birthsOfCell(VortexStepContext ctx, AtmosCells.Ctx cc, ConvectiveCell c, long endTick,
                                     Map<Long, Integer> active) {
        if (c.stage == ConvectiveCell.Stage.MERGED || !Double.isFinite(c.x) || !Double.isFinite(c.z) || c.life <= 0) return;
        AtmosCells.Env env = ctx.env;
        AtmosCells.Stencil at = cc.stencil(c.x, c.z);
        double a = (double) c.age / (double) c.life;
        double lowX = at.of(env.lowX), lowZ = at.of(env.lowZ);
        double shear = StrictMath.hypot(at.of(env.steerX) - lowX, at.of(env.steerZ) - lowZ);
        double cape = Math.max(0, at.of(env.cape));
        double land = at.of(env.land);

        Report rp = ctx.tornadoReport;
        double zbNow = CloudGeometry.physicalDepth(c.baseY - at.of(env.surfaceY));
        if (c.kind == ConvectiveCell.Kind.SUPERCELL) {
            int bitsBefore = c.tornadoBits;
            // L3 (SV-18): the hazard is taken once per atmosphere step on the end-of-step state while the cell is not yet tornadic and
            // a < 0.75, with the SAME hashed number every step, so the cell is tornadic iff u < max P_tor over the window.
            c.tornadoBits |= ConvectiveCell.TOR_SUPER_DRAWN;
            if ((c.tornadoBits & ConvectiveCell.TOR_TORNADIC) == 0 && a < HAZARD_WINDOW_END
                    && draw(ctx.seed, D_TORNADIC, c.id) < pTor(zbNow, shear, cape, land, c.leftMover)) {
                c.tornadoBits |= ConvectiveCell.TOR_TORNADIC;
            }
            if (rp.sampling && a < HAZARD_WINDOW_END) {
                rp.supercells.add(new Sample(c.id, a, zbNow, shear, cape, land, c.leftMover, bitsBefore,
                        (c.tornadoBits & ConvectiveCell.TOR_TORNADIC) != 0, pTor(zbNow, shear, cape, land, c.leftMover),
                        pTorShadow(zbNow, shear, cape, land, c.leftMover), AtmosMath.smooth((TOR_ZB0 - zbNow) / TOR_ZB_SPAN),
                        AtmosMath.smooth((shear - TOR_SHEAR0) / TOR_SHEAR_SPAN),
                        AtmosMath.smooth((cape - TOR_CAPE0) / TOR_CAPE_SPAN),
                        AtmosMath.smooth((shear - SHADOW_SHEAR0) / SHADOW_SHEAR_SPAN),
                        AtmosMath.smooth((cape - SHADOW_CAPE0) / SHADOW_CAPE_SPAN)));
            }
            if ((c.tornadoBits & ConvectiveCell.TOR_TORNADIC) == 0) return;
            boolean first = (c.tornadoBits & ConvectiveCell.TOR_FIRST) != 0;
            boolean second = (c.tornadoBits & ConvectiveCell.TOR_SECOND) != 0;
            if (parentDead(c)) {
                if (!first) rp.event(c.id, Outcome.PARENT_DEAD, a, 0, false);
                return;
            }
            if (!first) {
                if (a >= touchdownFraction(ctx.seed, c.id)) {
                    if (a >= RETRY_LATE_A) rp.event(c.id, Outcome.RETRY_LATE, a, 0, false);
                    if (spawn(ctx, cc, c, at, 0, Tornado.Kind.TORNADO, cape, shear, endTick, true, active)) {
                        c.tornadoBits |= ConvectiveCell.TOR_FIRST;
                        rp.event(c.id, Outcome.SPAWNED_FIRST, a, 0, true);
                    }
                }
            } else if (!second && a < SECOND_MAX_AGE_FRACTION && draw(ctx.seed, D_SECOND, c.id) < SECOND_PROB) {
                if (active.getOrDefault(c.id, 0) != 0) {
                    rp.event(c.id, Outcome.SECOND_BLOCKED, a, 1, true);
                } else if (spawn(ctx, cc, c, at, 1, Tornado.Kind.TORNADO, cape, shear, endTick, true, active)) {
                    c.tornadoBits |= ConvectiveCell.TOR_SECOND;
                    rp.event(c.id, Outcome.SPAWNED_SECOND, a, 1, true);
                }
            }
        } else if ((c.kind == ConvectiveCell.Kind.SHOWER || c.kind == ConvectiveCell.Kind.THUNDER)
                && c.stage == ConvectiveCell.Stage.MATURE && (c.tornadoBits & ConvectiveCell.TOR_SPOUT_DRAWN) == 0) {
            if (land >= LAND_GATE) {
                rp.spoutLandFail++;
                // A shower can become thunder later. Only consume its draw when eligible.
                if (c.kind != ConvectiveCell.Kind.THUNDER) return;
                c.tornadoBits |= ConvectiveCell.TOR_SPOUT_DRAWN;
                double chance = pLandspout(zbNow, shear, cape);
                if (rp.sampling) rp.landspouts.add(new LandspoutSample(c.id, chance));
                if (draw(ctx.seed, D_LANDSPOUT, c.id) < chance) {
                    spawn(ctx, cc, c, at, 0, Tornado.Kind.LANDSPOUT, cape, shear, endTick, true, active);
                }
                return;
            }
            c.tornadoBits |= ConvectiveCell.TOR_SPOUT_DRAWN;
            if ((1.0 - land) < WS_OPEN_WATER) {
                rp.spoutLandFail++;
                return;
            }
            double sst = at.of(ctx.work.sst);
            if (sst < WS_SST_HARD) rp.spoutSstFail++;
            double p = pWaterspout(sst, StrictMath.hypot(lowX, lowZ));
            rp.spoutDraws++;
            if (draw(ctx.seed, D_SPOUT, c.id) < p) {
                if (spawn(ctx, cc, c, at, 0, Tornado.Kind.WATERSPOUT, cape, shear, endTick, false, active)) rp.spoutSpawned++;
            }
        }
    }

    private static boolean spawn(VortexStepContext ctx, AtmosCells.Ctx cc, ConvectiveCell c, AtmosCells.Stencil at, int n,
                                 Tornado.Kind kind, double cape, double shear, long endTick, boolean needLand,
                                 Map<Long, Integer> active) {
        Report rp = ctx.tornadoReport;
        double aNow = c.life > 0 ? (double) c.age / (double) c.life : 0.0;
        if (ctx.work.tornadoes.size() >= VortexParams.TORNADO_CAP) {
            if (kind == Tornado.Kind.TORNADO) rp.event(c.id, Outcome.AT_CAP, aNow, n, false);
            return false;
        }
        double[] p = placement(c.x, c.z, c.r, c.vx, c.vz, at.of(ctx.env.north), kind != Tornado.Kind.LANDSPOUT && c.leftMover);
        p = ctx.env.topo.wrap(p[0], p[1]);
        if (!ctx.env.topo.onMap(p[0], p[1])) {
            if (kind == Tornado.Kind.TORNADO) rp.event(c.id, Outcome.OFFSET_OFF_MAP, aNow, n, false);
            return false;
        }
        double landThere = cc.stencil(p[0], p[1]).of(ctx.env.land);
        if (needLand && landThere < LAND_GATE) {
            if (kind == Tornado.Kind.TORNADO) {
                rp.event(c.id, Outcome.OFFSET_OVER_WATER, aNow, n, cc.stencil(c.x, c.z).of(ctx.env.land) >= LAND_GATE);
            }
            return false;
        }
        long id = newId(ctx, c.id, n);
        Tornado t = born(ctx.seed, id, c.id, kind, p[0], p[1], c.vx, c.vz, c.baseY, cape, shear, endTick);
        t.overWater = landThere < LAND_GATE;
        ctx.work.tornadoes.add(t);
        active.merge(c.id, 1, Integer::sum);
        return true;
    }

    /** Sub-part 3b: a band tornado of a landfalling cyclone, drawn per step in the right-front quadrant over land. */
    private static void bandBirth(VortexStepContext ctx, AtmosCells.Ctx cc, TropicalCyclone cy, long endTick) {
        if (!(cy.vmax >= BAND_VMAX_MIN) || !(cy.rmw > 0) || cycloneGone(cy)) return;
        ctx.tornadoReport.bandCandidates++;
        if (!(draw(ctx.seed, D_BAND, ctx.k * 64L + cy.id) < BAND_PROB * ctx.span / (double) AtmosState.STEP_TICKS)) return;
        ctx.tornadoReport.bandDraws++;
        double sp = StrictMath.hypot(cy.vx, cy.vz);
        if (sp < 0.5 || ctx.work.tornadoes.size() >= VortexParams.TORNADO_CAP) return;
        AtmosCells.Env env = ctx.env;
        double hx = cy.vx / sp, hz = cy.vz / sp;
        double northSign = cc.stencil(cy.x, cy.z).of(env.north) < 0 ? -1.0 : 1.0;
        // Right-front quadrant: from straight ahead (0) to straight right (90 degrees), mirrored in the south.
        double ang = 0.5 * StrictMath.PI * draw(ctx.seed, D_BAND_ANGLE, ctx.k * 64L + cy.id);
        double r = cy.rmw * (BAND_R_MIN + (BAND_R_MAX - BAND_R_MIN) * draw(ctx.seed, D_BAND_RADIUS, ctx.k * 64L + cy.id));
        double cwx = -hz * northSign, cwz = hx * northSign;
        double[] pt = env.topo.wrap(cy.x + r * (StrictMath.cos(ang) * hx + StrictMath.sin(ang) * cwx),
                cy.z + r * (StrictMath.cos(ang) * hz + StrictMath.sin(ang) * cwz));
        if (!env.topo.onMap(pt[0], pt[1])) return;
        AtmosCells.Stencil st = cc.stencil(pt[0], pt[1]);
        if (st.of(env.land) < LAND_GATE) return;
        long id = newId(ctx, cy.id, 3);
        Tornado t = born(ctx.seed, id, cy.id, Tornado.Kind.BAND_TORNADO, pt[0], pt[1], cy.vx, cy.vz,
                st.of(env.surfaceY) + 60.0, 0, 0, endTick);
        t.commanded = cy.commanded;
        ctx.work.tornadoes.add(t);
        ctx.tornadoReport.bandSpawned++;
    }
}
