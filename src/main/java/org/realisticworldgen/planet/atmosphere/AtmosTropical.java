package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntToDoubleFunction;

/**
 * Tropical-cyclone physics, stepper item 7b: after the synoptic systems, before the cells (SEVERE-VORTICES 1.1, task SV-2).
 * A cyclone is a parameterised vortex stepped by the atmosphere, not a resolved mesocyclone.
 *
 * <p><b>Genesis</b> ({@link #genesis}): three seed sources (a cluster of at least 3 live THUNDER or SUPERCELL cells within
 * 4,000 blocks of their water-weighted centre; a synoptic LOW; a spontaneous disturbance at {@link #LAMBDA_S} per
 * warm-ocean atmos cell per step) and one gate set ({@link #blockedBy}): {@code SST >= 26.5}, {@code 0.10 <= |north| <=
 * 0.40}, shear {@code <= 10 m/s}, column {@code RH >= 0.70}, {@code CAPE >= 500}, open-water fetch {@code >= 0.75} within
 * 4,000 blocks, the centre over water, and no cyclone of the same hemisphere within 15,000 blocks (SV-18). Every seed point and
 * birth centre must be on the map, and natural genesis stops at {@link VortexParams#naturalCycloneLimit}. The chance per
 * qualifying seed per step is {@link #genesisChance}. Natural genesis runs on MEDIUM and larger maps only ({@link #MEDIUM_SIDE}).
 *
 * <p><b>Intensity</b> ({@link #potentialIntensity}, {@link #intensityStep}): {@code vmax} relaxes toward the potential
 * intensity with {@link #TAU_I} (intensifying) or {@link #TAU_D} (weakening), and over land toward 13 m/s with
 * {@link #TAU_L}, exactly (an exponential, so a long span lands where short ones would).
 *
 * <p><b>Wind and the base wind.</b> {@link #addWind} adds the resolved Holland part {@code Vg} to the stepper's already
 * soft-limited wind: {@code V_low = soft(V0) + Vg}, {@code V_steer = soft(V0) + 0.6 Vg}. The base wind is kept separately by
 * the stepper (advisor edit 4) and is what the frame stores; nothing is ever subtracted after the {@code tanh}. The sum of
 * base and vortex part is capped at {@link #SUM_CAP_MPS} (45 + 95). The advection step has no speed clamp or CFL limit
 * (it is semi-Lagrangian with a departure clamp of a few cells off the grid), so a sum of up to that cap cannot trip it.
 *
 * <p><b>Water.</b> The cyclone holds {@code M} ({@link TropicalCyclone#water}). Inflow from the cells within
 * {@code R_in} (in cell index order), rain {@code P = M (1 - exp(-sub / 2,400))} stamped through {@link PrecipStamp} over the
 * profile of {@link #rainPoints}, and the release of {@code M} on removal or hand-off all keep the water store closed: the
 * budget's store counts {@code Σ M} of the cyclones ({@link WaterBudget#store}). Bookings reuse the cell terms
 * ({@link WaterBudget.Term#CELL_INFLOW}, {@link WaterBudget.Term#CELL_DEPOSIT}, {@link WaterBudget.Term#CELL_REMAINDER}).
 *
 * <p>Everything here is {@link StrictMath} and index-ordered: no map iteration, no thread dependence, so the digest is the
 * same at any band count.
 */
public final class AtmosTropical {
    private AtmosTropical() {}

    // ---- numbers (CAL unless the design derives them) ------------------------------------------------------------------

    /** Genesis: probability scale per qualifying seed per step, and the spontaneous-seed rate per warm-ocean cell per step. */
    public static final double P0 = 1.0, LAMBDA_S = 2.0e-5;
    /**
     * Gates (SV-18, 3.4): {@code NORTH_MAX} 0.40 sits under the {@link #ET_NORTH} hand-off; the fetch is 0.75 water within 4,000
     * blocks; the spacing 15,000 is counted only over cyclones of the seed's own hemisphere ({@link #envAt}).
     */
    public static final double SST_MIN = 26.5, NORTH_MIN = 0.10, NORTH_MAX = 0.40, SHEAR_MAX = 10.0, RH_MIN = 0.70,
            CAPE_MIN = 500.0, FETCH_MIN = 0.75, FETCH_RADIUS = 4_000.0, SPACING = 15_000.0, LAND_MAX = 0.5;
    /** Convective cluster seed: cells within this radius of the water-weighted centre, and at least this many. */
    public static final double CLUSTER_RADIUS = 4_000.0;
    public static final int CLUSTER_MIN = 3;
    /** Natural genesis needs a map side of at least a MEDIUM planet (65,536 blocks). */
    public static final int MEDIUM_SIDE = 65_536;
    /** Intensity time constants, ticks, the land target, the removal wind, and the newborn's wind, m/s. */
    public static final double TAU_I = 18_000.0, TAU_D = 12_000.0, TAU_L = 14_400.0, LAND_TARGET = 13.0, REMNANT_VMAX = 12.0,
            BIRTH_VMAX = 14.0;
    /** Extratropical transition: the northness and SST thresholds, and the baroclinicity above which cold water hands off. */
    public static final double ET_NORTH = 0.45, ET_SST = 22.0, ET_BETA = 1.0;
    /** A DISTURBANCE is a newborn under this wind and age; a cyclone over land this long with this little wind is a remnant. */
    public static final double DISTURBANCE_VMAX = 15.0, LAND_REMNANT_VMAX = 15.0;
    public static final long DISTURBANCE_TICKS = 4_800L, LAND_REMNANT_TICKS = 14_400L;
    /** Rain time scale, ticks. */
    public static final double TAU_R = 2_400.0;
    /** The rain stamps of a cyclone go down every this many normal steps (20 s of game time), staggered by cyclone id. */
    static final int RAIN_EVERY = 4;
    /** Sea-surface cold wake per step per 100 ticks, and its floor below the climatology, degrees. */
    public static final double WAKE_RATE = 0.02, WAKE_FLOOR = -1.8;
    /** Beta drift (poleward, westward) and the speed range of the motion, m/s. */
    public static final double DRIFT_POLEWARD = 1.5, DRIFT_WESTWARD = 2.0, SPEED_MIN = 1.0, SPEED_MAX = 15.0;
    /** The outer steering ring never reaches past this (3.4 C6): a 20 km ring spans the whole Hadley band of a 65 km planet. */
    public static final double STEERING_R3_MAX = 8_000.0;
    /** The velocity relaxes toward the steering with this time constant, ticks (smooth motion for dead reckoning). */
    public static final double VELOCITY_TAU = 600.0;
    /** The steering wind's share of the vortex part, and the cap of base plus vortex part, m/s (45 + 95). */
    public static final double STEER_SHARE = 0.6, SUM_CAP_MPS = 140.0;
    /** Cyclone ids and draws: hash salts. */
    static final long ID_SALT = 0x6E3A5C91D2F40B78L, DRAW_SALT = 0x1F94B7C3A60D825EL, SPONT_SALT = 0x93D2E1A47B5C0F66L,
            SIZE_SALT = 0x4A7B1D93E5C2F801L,
            SPREAD_SALT = 0xD7603BA9F4128E5CL;

    /** What a step of the tropical stepping did (counts and water, for the soak, the readout and the tests). */
    public static final class Report {
        public int bornCluster, bornLow, bornSpontaneous, handedOff, removedRemnant, removedLand, removedOutside,
                removedAgeGuard, seeds, gateBlocked;
        /** Water moved this step, ledger mm·block²: inflow into cyclones, rain stamped, released to the grid, lost off a bounded map. */
        public double inflow, rain, released, lost;
        /** The sum of the genesis chances of every seed that passed the gates this step (the expected births of the step; SV-13). */
        public double chanceSum;
        /** The genesis environment of every cyclone born this step (SV-13: the soak checks the birth gates against it). */
        public final List<Birth> births = new ArrayList<>();

        public int born() { return bornCluster + bornLow + bornSpontaneous; }

        /**
         * SV-17 meters (counts only; nothing here is read by the physics or the digest). {@code firstBlock[source][gate]} counts
         * the seeds of a source (0 cluster, 1 low, 2 spontaneous) whose FIRST failing gate in {@link #GATE_NAMES} order is
         * {@code gate}; {@code soleBlock} those where it is the ONLY failing gate. Seeds that pass every gate count in neither.
         */
        public final int[][] firstBlock = new int[3][GATE_NAMES.length], soleBlock = new int[3][GATE_NAMES.length];
        /** Cyclones born with the centre off the map; steps, and seeds evaluated, with the live count at the natural limit of the meter. */
        public int bornOffMap, stepsAtNaturalLimit, seedsAtNaturalLimit;
        /** One record per cyclone stepped this step (the steering meter). */
        public final List<CycloneStep> cycloneSteps = new ArrayList<>();
        /** The tornado physics' own report of the step (SV-17), carried here so the stepper's diagnostics reach it unchanged. */
        public final AtmosTornadoes.Report tornado = new AtmosTornadoes.Report();

        /** Counts one seed's failing-gate mask ({@link #gateFailMask}, plus the two meter-only bits) against its source. */
        public void countGates(int source, int mask) {
            if (mask == 0 || source < 0 || source >= firstBlock.length) return;
            firstBlock[source][Integer.numberOfTrailingZeros(mask)]++;
            if (Integer.bitCount(mask) == 1) soleBlock[source][Integer.numberOfTrailingZeros(mask)]++;
        }
    }

    /**
     * The steering meter's record of one cyclone step: the steering speed at the centre (before the 1 to 15 m/s clamp), whether
     * the relaxed speed sat on the 1 m/s floor, the distance moved, and where the centre was over land and at what wind.
     */
    public record CycloneStep(long id, double steer, boolean atFloor, double stepBlocks, boolean overLand, double vmax) {}

    /** Gate names in {@link #blockedBy} order, then the two meter-only gates (a seed off the map; the natural limit of 4 / 6 SV-18 adds). */
    public static final String[] GATE_NAMES = {"sst", "equator", "pole", "shear", "moisture", "instability", "fetch", "land",
        "spacing", "seed off map", "natural limit"};
    public static final int GATE_SEED_OFF_MAP = 9, GATE_NATURAL_LIMIT = 10, GATES_BLOCKING = 9;

    /** The natural cyclone limit (4 on MEDIUM, 6 on LARGE and larger): {@link VortexParams#naturalCycloneLimit}, enforced by {@code genesis}. */
    static int meterNaturalLimit(int side) {
        return VortexParams.naturalCycloneLimit(side);
    }

    /** Live cyclones that count against the natural limit: commanded ones do not (they may still reach {@code CYCLONE_CAP}). */
    private static int naturalCount(AtmosState st) {
        int n = 0;
        for (TropicalCyclone c : st.cyclones) if (c != null && !c.commanded) n++;
        return n;
    }

    /** One birth of the step: the cyclone id, its seed source (1 cluster, 2 low, 3 spontaneous) and the environment at the seed. */
    public record Birth(long id, int source, Env env) {}

    /** The genesis environment at a seed point. */
    public record Env(double sst, double north, double shear, double rh, double cape, double fetch, double land,
                      double nearestCyclone) {}

    // ---- pure laws -----------------------------------------------------------------------------------------------------

    /** Bit {@code g} is set when gate {@code g} (index into {@link #GATE_NAMES}, the first nine) fails in {@code e}; NaN fails. */
    public static int gateFailMask(Env e) {
        double an = Math.abs(e.north());
        int m = 0;
        if (!(e.sst() >= SST_MIN)) m |= 1;
        if (!(an >= NORTH_MIN)) m |= 1 << 1;
        if (!(an <= NORTH_MAX)) m |= 1 << 2;
        if (!(e.shear() <= SHEAR_MAX)) m |= 1 << 3;
        if (!(e.rh() >= RH_MIN)) m |= 1 << 4;
        if (!(e.cape() >= CAPE_MIN)) m |= 1 << 5;
        if (!(e.fetch() >= FETCH_MIN)) m |= 1 << 6;
        if (!(e.land() <= LAND_MAX)) m |= 1 << 7;
        if (!(e.nearestCyclone() >= SPACING)) m |= 1 << 8;
        return m;
    }

    /** Which gate blocks genesis in {@code e} (the first failing one in {@link #GATE_NAMES} order), or {@code null} when every gate holds. */
    public static String blockedBy(Env e) {
        int m = gateFailMask(e);
        return m == 0 ? null : GATE_NAMES[Integer.numberOfTrailingZeros(m)];
    }

    /**
     * The chance per qualifying seed per 100-tick step: {@code p0 smooth((SST - 26.5)/2) smooth((10 - shear)/5)
     * smooth((|north| - 0.10)/0.10) smooth((RH - 0.70)/0.15)}; 0 when any gate blocks.
     */
    public static double genesisChance(Env e) {
        if (blockedBy(e) != null) return 0.0;
        return P0 * AtmosMath.smooth((e.sst() - SST_MIN) / 2.0) * AtmosMath.smooth((SHEAR_MAX - e.shear()) / 5.0)
                * AtmosMath.smooth((Math.abs(e.north()) - NORTH_MIN) / 0.10) * AtmosMath.smooth((e.rh() - RH_MIN) / 0.15);
    }

    /** {@code Vpot = clamp(33 + 8 (SST - 26.5), 0, 85) (1 - 0.7 smooth((shear - 8)/12))}, m/s. */
    public static double potentialIntensity(double sst, double shear) {
        return AtmosMath.clamp(33.0 + 8.0 * (sst - SST_MIN), 0.0, 85.0)
                * (1.0 - 0.7 * AtmosMath.smooth((shear - 8.0) / 12.0));
    }

    /**
     * One relaxation of {@code vmax} over {@code ticks}: toward {@code vpot} with {@link #TAU_I} when {@code vpot > vmax},
     * with {@link #TAU_D} when it is below; over land toward {@link #LAND_TARGET} with {@link #TAU_L}. An exponential, so the
     * result is the exact solution of {@code dV/dt = (target - V)/tau}; the result stays in 0 to 85.
     */
    public static double intensityStep(double vmax, double vpot, boolean overLand, long ticks) {
        double target = overLand ? LAND_TARGET : vpot;
        double tau = overLand ? TAU_L : (vpot > vmax ? TAU_I : TAU_D);
        double v = target + (vmax - target) * StrictMath.exp(-ticks / tau);
        return AtmosMath.clamp(v, 0.0, 85.0);
    }

    /** The stage of a cyclone from its wind, age and remnant flag (Saffir-Simpson boundaries in m/s). */
    public static TropicalCyclone.Stage stageFor(double vmax, long age, boolean remnant) {
        if (remnant) return TropicalCyclone.Stage.REMNANT;
        if (vmax >= 33.0) return TropicalCyclone.Stage.HURRICANE;
        if (vmax >= 17.0) return TropicalCyclone.Stage.STORM;
        if (vmax < DISTURBANCE_VMAX && age < DISTURBANCE_TICKS) return TropicalCyclone.Stage.DISTURBANCE;
        return TropicalCyclone.Stage.DEPRESSION;
    }

    /** The speed soft clamp to 1 to 15 m/s: the identity between 4 and 12, smooth outside; the direction is kept ({@code fallback} at rest). */
    static double[] clampSpeed(double vx, double vz, double fallbackX, double fallbackZ) {
        double s = StrictMath.hypot(vx, vz);
        double ux, uz;
        if (s > 1e-9) {
            ux = vx / s;
            uz = vz / s;
        } else {
            double f = StrictMath.hypot(fallbackX, fallbackZ);
            if (f > 1e-9) {
                ux = fallbackX / f;
                uz = fallbackZ / f;
            } else {
                ux = -1.0;
                uz = 0.0;
            }
        }
        double t = s;
        if (s > 12.0) t = 12.0 + (SPEED_MAX - 12.0) * StrictMath.tanh((s - 12.0) / (SPEED_MAX - 12.0));
        else if (s < 4.0) t = 4.0 - (4.0 - SPEED_MIN) * StrictMath.tanh((4.0 - s) / (4.0 - SPEED_MIN));
        return new double[] {ux * t, uz * t};
    }

    /** The outer radius of the full-strength profile: {@code min(10,000, max(r17, 6 rmw))}; every field tapers to zero by 2.5 times it. */
    public static double outerRadius(double vmax, double rmw, double b) {
        return Math.min(HollandProfile.R17_MAX, Math.max(HollandProfile.r17(vmax, rmw, b), 6.0 * rmw));
    }

    /** 1 up to {@code outer}, smoothly to 0 at {@code 2.5 outer} (at most 25,000 blocks). */
    public static double taper(double r, double outer) {
        if (!(outer > 0)) return 0.0;
        if (r <= outer) return 1.0;
        return AtmosMath.smooth((2.5 * outer - r) / (1.5 * outer));
    }

    /** The reach of a cyclone's fields, blocks. */
    public static double reach(TropicalCyclone c) {
        return 2.5 * outerRadius(c.vmax, c.rmw, c.b);
    }

    /** The per-id spread of the Holland shape, in [-0.15, 0.15]. */
    public static double shapeSpread(long id) {
        return (AtmosMath.unit(id, SPREAD_SALT, 0, 0) - 0.5) * 0.30;
    }

    // ---- rain profile --------------------------------------------------------------------------------------------------

    /**
     * The rain profile {@code S_tc} of 1.1 as weighted stamp points, each {@code {dx, dz, weight, radius}} from the centre:
     * the eyewall ring (14 points at {@code rmw}, weight {@code 1.0} times the ring area), the rainbands (each arm a log
     * spiral {@code r = 2 rmw exp((θ - θk) tan 15°)} from {@code 2 rmw} to {@code 6 rmw}, 8 points per arm, weight
     * {@code 0.35} times the arm's segment area, {@code θk = bandPhase + 2πk/arms - Φb} with {@code Φb} the INTEGRATED
     * {@link TropicalCyclone#phi}), the shield (8 points at {@code 3.5 rmw}, {@code 0.15} out to {@code 6 rmw}), and a centre
     * point of {@code 0.15 (1 - eyeClear)} for a storm with no eye yet. The eye is empty by placement of the points. The
     * weights are masses (rate times area), and the caller normalises them.
     */
    public static List<double[]> rainPoints(TropicalCyclone c, int sense) {
        List<double[]> pts = new ArrayList<>();
        double rmw = c.rmw;
        if (!(rmw > 0)) return pts;
        double mirror = sense < 0 ? -1.0 : 1.0;
        int ew = 14;
        double ewWeight = 1.0 * (2.0 * StrictMath.PI * rmw / ew) * (0.35 * rmw * StrictMath.sqrt(StrictMath.PI));
        for (int j = 0; j < ew; j++) {
            double a = c.bandPhase + 2.0 * StrictMath.PI * j / ew;
            pts.add(new double[] {rmw * StrictMath.cos(a), mirror * rmw * StrictMath.sin(a), ewWeight, 0.5 * rmw});
        }
        int arms = Math.max(2, Math.min(4, c.arms));
        int perArm = 8;
        double tan15 = StrictMath.tan(StrictMath.toRadians(15.0));
        double cos15 = StrictMath.cos(StrictMath.toRadians(15.0));
        double lnSpan = StrictMath.log(3.0);
        double dTheta = lnSpan / perArm / tan15;
        for (int k = 0; k < arms; k++) {
            double thetaK = c.bandPhase + 2.0 * StrictMath.PI * k / arms - c.phi;
            for (int m = 0; m < perArm; m++) {
                double f = (m + 0.5) / perArm;
                double r = 2.0 * rmw * StrictMath.exp(f * lnSpan);
                double theta = thetaK + f * lnSpan / tan15;
                double ds = r / cos15 * dTheta;
                double width = StrictMath.sqrt(StrictMath.PI) * 0.25 * (2.0 * StrictMath.PI * r / arms);
                pts.add(new double[] {r * StrictMath.cos(theta), mirror * r * StrictMath.sin(theta), 0.35 * ds * width,
                        0.7 * ds});
            }
        }
        double shieldTotal = 0.15 * StrictMath.PI * 36.0 * rmw * rmw * 0.55;
        int sh = 8;
        for (int j = 0; j < sh; j++) {
            double a = c.bandPhase + 2.0 * StrictMath.PI * (j + 0.5) / sh;
            pts.add(new double[] {3.5 * rmw * StrictMath.cos(a), mirror * 3.5 * rmw * StrictMath.sin(a), shieldTotal / sh,
                    2.2 * rmw});
        }
        double clear = HollandProfile.eyeClear(c.vmax);
        if (clear < 1.0) {
            pts.add(new double[] {0.0, 0.0, 0.15 * StrictMath.PI * 2.25 * rmw * rmw * (1.0 - clear), 1.5 * rmw});
        }
        return pts;
    }

    /**
     * The rain stamps of {@code volume} (mm·block²): {@link #rainPoints} normalised to the volume, each placed so the
     * ledger's shaft offset ({@link CellShape#shaftOffset}, along +x here) lands it on the point. The volumes sum to
     * {@code volume} (the last takes the remainder). The stamp ids are {@code (cyclone id, point index)}.
     */
    static List<PrecipStamp> rainStamps(TropicalCyclone c, int sense, double volume) {
        List<double[]> pts = rainPoints(c, sense);
        List<PrecipStamp> out = new ArrayList<>(pts.size());
        double total = 0;
        for (double[] p : pts) total += p[2];
        if (!(total > 0) || !(volume > 0)) return out;
        double sum = 0;
        for (int j = 0; j < pts.size(); j++) {
            double[] p = pts.get(j);
            double v = j == pts.size() - 1 ? volume - sum : volume * (p[2] / total);
            if (!(v > 0)) continue;
            sum += v;
            double r = p[3];
            out.add(new PrecipStamp(c.id, j, c.x + p[0] - CellShape.shaftOffset(r), c.z + p[1], r, 0.0, 1.0, 0.0, v, true));
        }
        return out;
    }

    // ---- the wind ------------------------------------------------------------------------------------------------------

    /**
     * Adds the resolved vortex part of every cyclone of {@code state} to the soft-limited wind arrays, AFTER the limit:
     * {@code V_low += Vg}, {@code V_steer += 0.6 Vg} with {@code Vg = taper * resolvedWind} (solid-body inside
     * {@code 1.5 Δ}). The sum is capped at {@link #SUM_CAP_MPS}. Cyclones are applied in list (id) order; one thread.
     */
    static void addWind(AtmosState state, AtmosStatics statics, AtmosTopology topo, double[] lx, double[] lz,
                        double[] sx, double[] sz) {
        AtmosGrid grid = topo.grid();
        double rg = 1.5 * grid.cellWidth();
        for (TropicalCyclone c : state.cyclones) {
            if (c == null || !AtmosState.finite(c) || !(c.vmax > 0) || !(c.rmw > 0)) continue;
            int sense = senseOf(c, topo);
            double outer = outerRadius(c.vmax, c.rmw, c.b);
            double reach = 2.5 * outer;
            for (int i : AtmosWind.candidates(topo, c.x, c.z, reach)) {
                if (i < 0) continue;
                double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
                double d = StrictMath.hypot(sep[0], sep[1]);
                double t = taper(d, outer);
                if (!(t > 0)) continue;
                double[] w = HollandProfile.resolvedWind(sep[0], sep[1], c.vmax, c.rmw, c.b, rg, sense, c.overWater, c.vx, c.vz);
                double gx = t * w[0], gz = t * w[1];
                capSum(lx, lz, i, gx, gz);
                capSum(sx, sz, i, STEER_SHARE * gx, STEER_SHARE * gz);
            }
        }
    }

    private static void capSum(double[] vx, double[] vz, int i, double ax, double az) {
        double x = vx[i] + ax, z = vz[i] + az;
        double m = StrictMath.hypot(x, z);
        if (m > SUM_CAP_MPS) {
            double s = SUM_CAP_MPS / m;
            x *= s;
            z *= s;
        }
        vx[i] = x;
        vz[i] = z;
    }

    static int senseOf(TropicalCyclone c, AtmosTopology topo) {
        int s = HollandProfile.sense(topo.north(c.x, c.z));
        return c.anticyclonic ? -s : s;
    }

    /**
     * Blocks convective births within {@code 2 rmw} of every cyclone (the eyewall belongs to the cyclone; births stay allowed
     * in the bands). The radius is at least {@code 0.75 Δ}, so the cell the eye sits in is always blocked.
     */
    static void markBirthBlock(AtmosState state, AtmosTopology topo, boolean[] mask) {
        if (state.cyclones.isEmpty()) return;
        AtmosGrid grid = topo.grid();
        for (TropicalCyclone c : state.cyclones) {
            if (c == null || !AtmosState.finite(c)) continue;
            double radius = Math.max(2.0 * c.rmw, 0.75 * grid.cellWidth());
            for (int i : AtmosWind.candidates(topo, c.x, c.z, radius)) {
                if (i < 0 || i >= mask.length) continue;
                double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
                if (StrictMath.hypot(sep[0], sep[1]) <= radius) mask[i] = true;
            }
        }
    }

    // ---- stepping ------------------------------------------------------------------------------------------------------

    /**
     * Steps the cyclones of {@code ctx.work} by {@code ctx.span} ticks, then runs genesis only when the switch is on and the
     * step allows natural genesis ({@link VortexStepContext#naturalGenesis}, SV-20). A no-op with no cyclone alive and no
     * genesis to run: it returns before building anything.
     */
    public static void step(VortexStepContext ctx) {
        AtmosState st = ctx.work;
        boolean on = VortexParams.enabled();
        boolean genesis = on && ctx.naturalGenesis;
        if (!genesis && st.cyclones.isEmpty()) return;
        List<TropicalCyclone> list = new ArrayList<>(st.cyclones);
        list.sort(Comparator.comparingLong(c -> c.id));
        st.cyclones.clear();
        for (TropicalCyclone c : list) {
            if (stepOne(ctx, c)) st.cyclones.add(c);
        }
        if (genesis) genesis(ctx);
        st.cyclones.sort(Comparator.comparingLong(c -> c.id));
        TropicalClouds.project(st, ctx.topo, ctx.diag);
    }

    /** Bilinear nodes of a block position (the stencil of {@link AtmosSystems#steering}): clamped at a bounded edge. */
    private static final class Nodes {
        final int[] idx = new int[4];
        final double[] w = new double[4];

        Nodes(AtmosTopology topo, double px, double pz) {
            AtmosGrid g = topo.grid();
            int n = g.n();
            boolean wrapped = topo.wrapped();
            double gx = topo.gridX(px), gz = topo.gridZ(pz);
            if (!wrapped) {
                gx = AtmosMath.clamp(gx, 0, n - 1);
                gz = AtmosMath.clamp(gz, 0, n - 1);
            }
            double fx = Math.floor(gx), fz = Math.floor(gz);
            double tx = gx - fx, tz = gz - fz;
            int x0 = (int) fx, z0 = (int) fz;
            int x1 = wrapped ? x0 + 1 : Math.min(n - 1, x0 + 1);
            int z1 = wrapped ? z0 + 1 : Math.min(n - 1, z0 + 1);
            idx[0] = topo.cellOrMinusOne(x0, z0);
            idx[1] = topo.cellOrMinusOne(x1, z0);
            idx[2] = topo.cellOrMinusOne(x0, z1);
            idx[3] = topo.cellOrMinusOne(x1, z1);
            w[0] = (1 - tx) * (1 - tz);
            w[1] = tx * (1 - tz);
            w[2] = (1 - tx) * tz;
            w[3] = tx * tz;
        }

        double mix(IntToDoubleFunction f) {
            double s = 0, ws = 0;
            for (int q = 0; q < 4; q++) {
                if (idx[q] < 0 || !(w[q] > 0)) continue;
                double v = f.applyAsDouble(idx[q]);
                if (!Double.isFinite(v)) continue;
                s += w[q] * v;
                ws += w[q];
            }
            return ws > 0 ? s / ws : 0.0;
        }

        int nearest() {
            int best = -1;
            double bw = -1;
            for (int q = 0; q < 4; q++) {
                if (idx[q] >= 0 && w[q] > bw) {
                    bw = w[q];
                    best = idx[q];
                }
            }
            return best;
        }
    }

    private static double[] baseOr(double[] base, double[] fallback) {
        return base != null ? base : fallback;
    }

    /** The shear {@code |V_steer - V_low|} of the BASE wind at a point, m/s. */
    private static double shearAt(VortexStepContext ctx, Nodes nd) {
        double[] lx = baseOr(ctx.baseLowX, ctx.lowX), lz = baseOr(ctx.baseLowZ, ctx.lowZ);
        double[] sx = baseOr(ctx.baseSteerX, ctx.steerX), sz = baseOr(ctx.baseSteerZ, ctx.steerZ);
        double dx = nd.mix(i -> sx[i]) - nd.mix(i -> lx[i]);
        double dz = nd.mix(i -> sz[i]) - nd.mix(i -> lz[i]);
        return StrictMath.hypot(dx, dz);
    }

    /** The environment of a genesis seed at a block position. */
    private static Env envAt(VortexStepContext ctx, double x, double z) {
        AtmosState st = ctx.work;
        AtmosStatics stat = ctx.statics;
        AtmosTopology topo = ctx.topo;
        Nodes nd = new Nodes(topo, x, z);
        double sst = nd.mix(i -> st.sst[i]);
        double land = nd.mix(i -> stat.landFrac(i));
        double rh = nd.mix(i -> ctx.col.rh[i]);
        double cape = nd.mix(i -> ctx.col.cape[i]);
        double shear = shearAt(ctx, nd);
        AtmosGrid grid = topo.grid();
        double wsum = 0;
        int cnt = 0;
        double fetchRadius = VortexParams.testFetchRadius > 0 ? VortexParams.testFetchRadius : FETCH_RADIUS;
        for (int i : AtmosWind.candidates(topo, x, z, fetchRadius)) {
            if (i < 0) continue;
            double[] sep = topo.separation(x, z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
            if (StrictMath.hypot(sep[0], sep[1]) > fetchRadius) continue;
            wsum += AtmosMath.clamp(stat.waterFrac(i), 0, 1);
            cnt++;
        }
        double fetch = cnt > 0 ? wsum / cnt : 0.0;
        double near = Double.MAX_VALUE;
        // C2 (SV-18): the spacing is counted only over cyclones of the seed's own hemisphere (the sign of north).
        boolean seedSouth = topo.north(x, z) < 0;
        for (TropicalCyclone o : st.cyclones) {
            if ((topo.north(o.x, o.z) < 0) != seedSouth) continue;
            double[] sep = topo.separation(x, z, o.x, o.z);
            near = Math.min(near, StrictMath.hypot(sep[0], sep[1]));
        }
        return new Env(sst, topo.north(x, z), shear, rh, cape, fetch, land, near);
    }

    /** The outer steering ring (3.4 C6): {@code min(8,000, max(2 r17, 4 rmw))} blocks. */
    static double steeringOuterRing(double r17, double rmw) {
        return Math.min(STEERING_R3_MAX, Math.max(2.0 * r17, 4.0 * rmw));
    }

    /** The steering velocity of a cyclone, m/s: the BASE steering wind averaged over rings in {@code [2 rmw, 2 r17]}, plus the beta drift. */
    static double[] steering(VortexStepContext ctx, TropicalCyclone c) {
        AtmosTopology topo = ctx.topo;
        double[] sx = baseOr(ctx.baseSteerX, ctx.steerX), sz = baseOr(ctx.baseSteerZ, ctx.steerZ);
        double r17 = HollandProfile.r17(c.vmax, c.rmw, c.b);
        double r1 = 2.0 * c.rmw;
        double r3 = steeringOuterRing(r17, c.rmw);
        double[] radii = {r1, 0.5 * (r1 + r3), r3};
        double ax = 0, az = 0;
        int points = 8;
        for (double radius : radii) {
            for (int j = 0; j < points; j++) {
                double a = 2.0 * StrictMath.PI * j / points;
                Nodes nd = new Nodes(topo, c.x + radius * StrictMath.cos(a), c.z + radius * StrictMath.sin(a));
                ax += nd.mix(i -> sx[i]);
                az += nd.mix(i -> sz[i]);
            }
        }
        ax /= radii.length * points;
        az /= radii.length * points;
        double north = topo.north(c.x, c.z);
        double sign = north >= 0 ? 1.0 : -1.0;
        // Poleward is toward larger |north|; north > 0 lies toward -z (the WindField convention).
        az -= sign * DRIFT_POLEWARD;
        ax -= DRIFT_WESTWARD;
        return new double[] {ax, az};
    }

    /** The local baroclinicity {@code β} at a cell of the cyclone (central differences of {@code θa} like the systems'). */
    private static double betaAt(VortexStepContext ctx, TropicalCyclone c) {
        AtmosTopology topo = ctx.topo;
        AtmosGrid g = topo.grid();
        int i = new Nodes(topo, c.x, c.z).nearest();
        if (i < 0) return 0.0;
        AtmosState st = ctx.work;
        AtmosSystems.Terrain t = ctx.terrain;
        int x = g.x(i), z = g.z(i);
        double step = g.cellWidth();
        double gx = slope(st, t, i, topo.cellOrMinusOne(x - 1, z), topo.cellOrMinusOne(x + 1, z), step);
        double gz = slope(st, t, i, topo.cellOrMinusOne(x, z - 1), topo.cellOrMinusOne(x, z + 1), step);
        return AtmosSystems.baroclinicity(gx, gz, t.gRef);
    }

    private static double theta(AtmosState st, AtmosSystems.Terrain t, int i) {
        return st.ta[i] + AtmosColumn.GAMMA * (Float.isFinite(t.surfaceY[i]) ? t.surfaceY[i] : 0.0);
    }

    private static double slope(AtmosState st, AtmosSystems.Terrain t, int self, int lo, int hi, double step) {
        if (lo >= 0 && hi >= 0) return (theta(st, t, hi) - theta(st, t, lo)) / (2 * step);
        if (hi >= 0) return (theta(st, t, hi) - theta(st, t, self)) / step;
        if (lo >= 0) return (theta(st, t, self) - theta(st, t, lo)) / step;
        return 0;
    }

    /**
     * Steps one cyclone. Returns false when it left the list (handed off, removed or left the map); its water has then gone
     * to the grid (or off a bounded map) with the bookings made.
     */
    private static boolean stepOne(VortexStepContext ctx, TropicalCyclone c) {
        AtmosState st = ctx.work;
        AtmosTopology topo = ctx.topo;
        AtmosStatics stat = ctx.statics;
        AtmosGrid grid = topo.grid();
        int span = ctx.span;
        Report rep = ctx.report;

        // The environment at the centre (state k, before it moves).
        Nodes nd = new Nodes(topo, c.x, c.z);
        double land = nd.mix(i -> stat.landFrac(i));
        double sst = nd.mix(i -> st.sst[i]);
        double shear = shearAt(ctx, nd);
        boolean overLand = land > LAND_MAX;
        c.overWater = !overLand;

        // Intensity, size and the integrated band phase.
        // A commanded cyclone is held to its category's mid Vpot for its first 60,000 ticks (SV-12); any other is natural.
        c.vmax = intensityStep(c.vmax, Perturbations.commandedVpot(st, c, potentialIntensity(sst, shear)), overLand, span);
        if (overLand) c.landTicks += span;
        c.rmw = HollandProfile.rmwFor(c.vmax, c.sizeFactor);
        c.b = HollandProfile.shapeB(c.vmax, shapeSpread(c.id));
        c.phi = VortexPhase.advance(c.phi, VortexPhase.bandOmega(c.vmax, c.rmw, c.b), span);

        // Motion: relax toward the steering, soft-clamp to 1 to 15 m/s, move.
        double[] target = steering(ctx, c);
        double k = 1.0 - StrictMath.exp(-span / VELOCITY_TAU);
        // The target is soft-clamped first, so a weak steering settles at its clamped speed (stalls are possible), and the
        // relaxed velocity then stays inside 1 to 15 m/s by construction; a hard bound catches opposed directions.
        double[] tv = clampSpeed(target[0], target[1], c.vx, c.vz);
        double nx = c.vx + (tv[0] - c.vx) * k, nz = c.vz + (tv[1] - c.vz) * k;
        double sp = StrictMath.hypot(nx, nz);
        if (sp > SPEED_MAX) {
            nx *= SPEED_MAX / sp;
            nz *= SPEED_MAX / sp;
        } else if (sp < SPEED_MIN) {
            double[] u = clampSpeed(nx, nz, tv[0], tv[1]);
            double s2 = StrictMath.hypot(u[0], u[1]);
            nx = u[0] * SPEED_MIN / s2;
            nz = u[1] * SPEED_MIN / s2;
        }
        c.vx = nx;
        c.vz = nz;
        double seconds = span / 20.0;
        // Weather motion (AtmosMotion): the cyclone keeps its steering velocity, and travels motionScale times it.
        double[] p = topo.wrap(c.x + c.vx * seconds * ctx.motionScale, c.z + c.vz * seconds * ctx.motionScale);
        c.x = p[0];
        c.z = p[1];
        rep.cycloneSteps.add(new CycloneStep(c.id, StrictMath.hypot(target[0], target[1]),
                StrictMath.hypot(c.vx, c.vz) <= SPEED_MIN + 1e-6, StrictMath.hypot(c.vx, c.vz) * seconds * ctx.motionScale,
                overLand, c.vmax));
        if (!topo.inHalo(c.x, c.z)) {
            rep.removedOutside++;
            releaseWater(ctx, c, 0.0);
            return false;
        }

        coldWake(ctx, c);
        waterAndRain(ctx, c);

        long ageBefore = c.age;
        c.age += span;
        if (ageBefore / VortexParams.TRACK_INTERVAL_TICKS != c.age / VortexParams.TRACK_INTERVAL_TICKS) {
            c.track.add(new double[] {c.x, c.z});
            while (c.track.size() > VortexParams.TRACK_MAX) c.track.remove(0);
        }

        // Transitions and removal.
        double north = topo.north(c.x, c.z);
        Nodes at = new Nodes(topo, c.x, c.z);
        double sstNow = at.mix(i -> st.sst[i]);
        if (Math.abs(north) > ET_NORTH || (sstNow < ET_SST && betaAt(ctx, c) > ET_BETA)) {
            handOff(ctx, c);
            return false;
        }
        if (c.age >= VortexParams.CYCLONE_AGE_GUARD_TICKS) {
            rep.removedAgeGuard++;
            releaseWater(ctx, c, 0.5);
            return false;
        }
        double landNow = at.mix(i -> stat.landFrac(i));
        boolean landRemnant = landNow > LAND_MAX && c.landTicks >= LAND_REMNANT_TICKS && c.vmax < LAND_REMNANT_VMAX;
        if (c.vmax < REMNANT_VMAX || landRemnant) {
            if (c.stage == TropicalCyclone.Stage.REMNANT || landRemnant) {
                if (landRemnant && c.vmax >= REMNANT_VMAX) rep.removedLand++;
                else rep.removedRemnant++;
                releaseWater(ctx, c, 0.5);
                return false;
            }
            c.stage = TropicalCyclone.Stage.REMNANT;
        } else {
            c.stage = stageFor(c.vmax, c.age, false);
        }
        return true;
    }

    /** {@code SST -= 0.02 smooth((vmax - 33)/30)} per 100 ticks within {@code 2 rmw}, never below {@code sstClim - 1.8}. */
    private static void coldWake(VortexStepContext ctx, TropicalCyclone c) {
        double rate = WAKE_RATE * AtmosMath.smooth((c.vmax - 33.0) / 30.0) * ctx.span / 100.0;
        if (!(rate > 0) || ctx.sstClim == null) return;
        AtmosTopology topo = ctx.topo;
        AtmosGrid grid = topo.grid();
        AtmosState st = ctx.work;
        double radius = Math.max(2.0 * c.rmw, 0.75 * grid.cellWidth());
        for (int i : AtmosWind.candidates(topo, c.x, c.z, radius)) {
            if (i < 0) continue;
            double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
            double d = StrictMath.hypot(sep[0], sep[1]);
            double w = AtmosMath.smooth((radius - d) / (0.25 * radius)) * AtmosMath.clamp(ctx.statics.waterFrac(i), 0, 1);
            if (!(w > 0)) continue;
            double floor = ctx.sstClim[i] + WAKE_FLOOR;
            double now = st.sst[i];
            double next = Math.max(now - rate * w, floor);
            if (next < now) st.sst[i] = (float) next;
        }
    }

    /** The inflow radius {@code R_in = min(1.5 r17, 12,000)}; a storm below gale strength uses {@code 4 rmw} for its r17. */
    static double inflowRadius(TropicalCyclone c) {
        double r17 = HollandProfile.r17(c.vmax, c.rmw, c.b);
        return Math.min(1.5 * Math.max(r17, 4.0 * c.rmw), 12_000.0);
    }

    /** Inflow from the cells, then rain, in the 5 sub-steps of the cells; the stamps of the step go to the ledger once. */
    private static void waterAndRain(VortexStepContext ctx, TropicalCyclone c) {
        AtmosState st = ctx.work;
        AtmosTopology topo = ctx.topo;
        AtmosGrid grid = topo.grid();
        double area = grid.areaBlocks2();
        double rIn = inflowRadius(c);
        List<Integer> near = new ArrayList<>();
        for (int i : AtmosWind.candidates(topo, c.x, c.z, rIn)) {
            if (i < 0) continue;
            double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
            if (StrictMath.hypot(sep[0], sep[1]) <= rIn) near.add(i);
        }
        near.sort(Integer::compare);
        double inflow = 0, rain = 0;
        // The rain stamps are the dearest part of a cyclone (47 stamps over a large part of the map). They are placed every
        // RAIN_EVERY-th normal step (staggered by cyclone id, so the cost spreads), releasing M for that many steps at once; M
        // only waits in the store meanwhile, so the water books close exactly as before. A fast step always stamps.
        boolean stampNow = ctx.span != AtmosState.STEP_TICKS || Math.floorMod(ctx.k + c.id, (long) RAIN_EVERY) == 0;
        double releaseScale = ctx.span == AtmosState.STEP_TICKS ? RAIN_EVERY : 1.0;
        for (int s = 0; s < AtmosCells.SUB_STEPS; s++) {
            long ticks = AtmosCells.subTicks(ctx.span, s);
            double rate = (c.vmax / 30.0) * ticks / 2_400.0;
            for (int i : near) {
                float qOld = st.q[i];
                if (!(qOld > 0)) continue;
                double qs = AtmosMath.qs(st.ts[i]);
                double want = Math.min(0.3 * qOld * area, rate * Math.max(0.0, qOld - 0.7 * qs) * area);
                if (!(want > 0)) continue;
                float qNew = (float) Math.max(0.0, qOld - want / area);
                double drawn = ((double) qOld - (double) qNew) * area;
                if (!(drawn > 0)) continue;
                st.q[i] = qNew;
                c.water += drawn;
                inflow += drawn;
            }
            double p = stampNow ? c.water * (1.0 - StrictMath.exp(-ticks * releaseScale / TAU_R)) : 0.0;
            if (p > 0) {
                c.water -= p;
                rain += p;
            }
        }
        ctx.budget.add(WaterBudget.Term.CELL_INFLOW, inflow);
        ctx.report.inflow += inflow;
        if (rain > 0) {
            List<PrecipStamp> stamps = rainStamps(c, senseOf(c, topo), rain);
            double booked = 0;
            for (PrecipStamp s : stamps) {
                ctx.stamps.add(s);
                booked += s.volume();
            }
            ctx.budget.add(WaterBudget.Term.CELL_DEPOSIT, booked);
            // The water left M as {@code rain}; what was stamped differs only by rounding (or all of it if no stamp fits).
            ctx.budget.add(WaterBudget.Term.ROUNDING, booked - rain);
            ctx.report.rain += booked;
        }
    }

    /**
     * Gives the cyclone's water {@code M} to the atmos cells under it: weighted by {@code smooth((R - d)/(0.5 R))} over
     * {@code R = max(2 rmw, Δ)}, a share {@code hShare} to {@code H} and the rest to {@code C}. What float32 storage changes is
     * booked as rounding; water with no cell to land on (off a bounded map) is booked as a boundary outflow. {@code M} is 0
     * after.
     */
    private static void releaseWater(VortexStepContext ctx, TropicalCyclone c, double hShare) {
        double m = c.water;
        c.water = 0.0;
        if (!(m > 0)) return;
        AtmosState st = ctx.work;
        AtmosTopology topo = ctx.topo;
        AtmosGrid grid = topo.grid();
        double area = grid.areaBlocks2();
        double radius = Math.max(2.0 * c.rmw, grid.cellWidth());
        int[] cand = AtmosWind.candidates(topo, c.x, c.z, radius);
        double[] wgt = new double[cand.length];
        double total = 0;
        for (int j = 0; j < cand.length; j++) {
            int i = cand[j];
            if (i < 0) continue;
            double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
            double d = StrictMath.hypot(sep[0], sep[1]);
            double w = AtmosMath.smooth((radius - d) / (0.5 * radius));
            if (w > 0) {
                wgt[j] = w;
                total += w;
            }
        }
        ctx.budget.add(WaterBudget.Term.CELL_REMAINDER, m);
        if (!(total > 0)) {
            ctx.budget.add(WaterBudget.Term.BOUNDARY_FLUX, -m);
            ctx.report.lost += m;
            return;
        }
        double put = 0;
        for (int j = 0; j < cand.length; j++) {
            if (!(wgt[j] > 0)) continue;
            int i = cand[j];
            double share = m * (wgt[j] / total);
            double toH = share * hShare, toC = share - toH;
            if (toC > 0) {
                float old = st.c[i];
                float next = (float) (old + toC / area);
                st.c[i] = next;
                put += ((double) next - (double) old) * area;
            }
            if (toH > 0) {
                float old = st.h[i];
                float next = (float) (old + toH / area);
                st.h[i] = next;
                put += ((double) next - (double) old) * area;
            }
        }
        ctx.budget.add(WaterBudget.Term.ROUNDING, put - m);
        ctx.report.released += put;
    }

    /**
     * Extratropical transition: the cyclone becomes a synoptic LOW with the same id, {@code dpPeak = -min(12, dp/3)},
     * {@code coreRadius = clamp(3 rmw, 8,000, 15,000)} and 36,000 ticks of life left. The system is made at the PEAK of its
     * {@code sin^2} envelope ({@code life = 72,000}, {@code age = 36,000}), so it carries on from full strength and fades,
     * rather than growing from zero. Its water {@code M} goes to {@code C} of the cells under it.
     */
    private static void handOff(VortexStepContext ctx, TropicalCyclone c) {
        ctx.report.handedOff++;
        releaseWater(ctx, c, 0.0);
        ctx.work.systems.add(extratropical(c));
        ctx.work.systems.sort(Comparator.comparingLong(s -> s.id));
    }

    /** The synoptic LOW a cyclone hands off to (pure; see {@link #handOff}). */
    static SynopticSystem extratropical(TropicalCyclone c) {
        SynopticSystem s = new SynopticSystem();
        s.id = c.id;
        s.sign = SynopticSystem.Sign.LOW;
        s.x = c.x;
        s.z = c.z;
        s.vx = c.vx;
        s.vz = c.vz;
        s.coreRadius = AtmosMath.clamp(3.0 * c.rmw, 8_000.0, 15_000.0);
        double dp = HollandProfile.coreDeficit(c.vmax, c.b);
        s.dpPeak = -Math.min(12.0, dp / 3.0);
        s.dpLatent = 0.0;
        s.life = 72_000L;
        s.age = 36_000L;
        return s;
    }

    // ---- genesis -------------------------------------------------------------------------------------------------------

    private record Seed(int source, long parent, long index, double x, double z) {}

    private static void genesis(VortexStepContext ctx) {
        AtmosState st = ctx.work;
        AtmosTopology topo = ctx.topo;
        AtmosGrid grid = topo.grid();
        if (!(VortexParams.testGenesisAnySize || grid.side() >= MEDIUM_SIDE)) return;
        int meterLimit = meterNaturalLimit(grid.side());
        if (naturalCount(st) >= meterLimit) ctx.report.stepsAtNaturalLimit++;
        if (st.cyclones.size() >= VortexParams.CYCLONE_CAP) return;
        double scale = ctx.span / 100.0 * VortexParams.testGenesisScale;
        List<Seed> seeds = new ArrayList<>();

        // 1. convective clusters: at least 3 live THUNDER or SUPERCELL cells within 4,000 blocks of their water-weighted centre.
        List<ConvectiveCell> hot = new ArrayList<>();
        for (ConvectiveCell cell : st.cells) {
            if (cell == null || cell.stage == ConvectiveCell.Stage.MERGED) continue;
            if (cell.kind != ConvectiveCell.Kind.THUNDER && cell.kind != ConvectiveCell.Kind.SUPERCELL) continue;
            if (!Double.isFinite(cell.x) || !Double.isFinite(cell.z)) continue;
            hot.add(cell);
        }
        if (hot.size() >= CLUSTER_MIN) {
            List<double[]> centres = new ArrayList<>();
            for (ConvectiveCell lead : hot) {
                double sw = 0, sx = 0, sz = 0;
                for (ConvectiveCell o : hot) {
                    double[] sep = topo.separation(lead.x, lead.z, o.x, o.z);
                    if (StrictMath.hypot(sep[0], sep[1]) > CLUSTER_RADIUS) continue;
                    double w = Math.max(o.water, 1e-9);
                    sw += w;
                    sx += w * sep[0];
                    sz += w * sep[1];
                }
                double[] centre = topo.wrap(lead.x + sx / sw, lead.z + sz / sw);
                int members = 0;
                for (ConvectiveCell o : hot) {
                    double[] sep = topo.separation(centre[0], centre[1], o.x, o.z);
                    if (StrictMath.hypot(sep[0], sep[1]) <= CLUSTER_RADIUS) members++;
                }
                if (members < CLUSTER_MIN) continue;
                boolean dup = false;
                for (double[] prev : centres) {
                    double[] sep = topo.separation(prev[0], prev[1], centre[0], centre[1]);
                    if (StrictMath.hypot(sep[0], sep[1]) <= CLUSTER_RADIUS) {
                        dup = true;
                        break;
                    }
                }
                if (dup) continue;
                centres.add(centre);
                seeds.add(new Seed(1, lead.id, lead.id, centre[0], centre[1]));
            }
        }
        // 2. synoptic lows.
        for (SynopticSystem sys : st.systems) {
            if (sys != null && sys.sign == SynopticSystem.Sign.LOW && Double.isFinite(sys.x) && Double.isFinite(sys.z)) {
                seeds.add(new Seed(2, sys.id, sys.id, sys.x, sys.z));
            }
        }
        // 3. spontaneous disturbances: a hashed draw per warm-ocean atmos cell.
        int n = grid.count();
        for (int i = 0; i < n; i++) {
            if (!(st.sst[i] >= SST_MIN) || !(ctx.statics.waterFrac(i) > 0.5)) continue;
            if (!(AtmosMath.unit(ctx.seed, SPONT_SALT, ctx.k, i) < LAMBDA_S * scale)) continue;
            seeds.add(new Seed(3, 0L, (3L << 40) + i, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i))));
        }

        ctx.report.seeds += seeds.size();
        for (Seed sd : seeds) {
            if (st.cyclones.size() >= VortexParams.CYCLONE_CAP) break;
            Env env = envAt(ctx, sd.x(), sd.z());
            // SV-17 meter (counts only): every failing gate of the seed, plus the two meter-only gates.
            int failMask = gateFailMask(env);
            if (!topo.onMap(sd.x(), sd.z())) failMask |= 1 << GATE_SEED_OFF_MAP;
            // Recounted per seed: a birth earlier in this loop adds to st.cyclones, so the limit cannot be overshot inside one step.
            if (naturalCount(st) >= meterLimit) {
                failMask |= 1 << GATE_NATURAL_LIMIT;
                ctx.report.seedsAtNaturalLimit++;
            }
            ctx.report.countGates(sd.source() - 1, failMask);
            // C1 and the natural limit (SV-18) are enforced: a seed off the map or at the limit never becomes a cyclone (counted above).
            if ((failMask & ((1 << GATE_SEED_OFF_MAP) | (1 << GATE_NATURAL_LIMIT))) != 0) {
                ctx.report.gateBlocked++;
                continue;
            }
            double chance = genesisChance(env) * scale;
            if (!(chance > 0)) {
                ctx.report.gateBlocked++;
                continue;
            }
            ctx.report.chanceSum += Math.min(1.0, chance);
            double u = AtmosMath.unit(ctx.seed, DRAW_SALT, ctx.k, sd.index());
            if (!(u < chance)) continue;
            long id = AtmosMath.mixId(ctx.seed, ID_SALT, ctx.k, sd.index());
            boolean taken = false;
            for (TropicalCyclone o : st.cyclones) {
                if (o.id == id) {
                    taken = true;
                    break;
                }
            }
            if (taken) continue;
            TropicalCyclone c = born(id, sd.parent(), sd.x(), sd.z());
            double[] t = steering(ctx, c);
            double[] v = clampSpeed(t[0], t[1], t[0], t[1]);
            c.vx = v[0];
            c.vz = v[1];
            c.track.add(new double[] {c.x, c.z});
            st.cyclones.add(c);
            ctx.report.births.add(new Birth(id, sd.source(), env));
            if (!topo.onMap(sd.x(), sd.z())) ctx.report.bornOffMap++;
            if (sd.source() == 1) ctx.report.bornCluster++;
            else if (sd.source() == 2) ctx.report.bornLow++;
            else ctx.report.bornSpontaneous++;
        }
    }

    /** A newborn DISTURBANCE: size factor, arms, band phase and the shape spread hashed from its id. */
    public static TropicalCyclone born(long id, long parentId, double x, double z) {
        TropicalCyclone c = new TropicalCyclone();
        c.id = id;
        c.parentId = parentId;
        c.x = x;
        c.z = z;
        c.vmax = BIRTH_VMAX;
        c.sizeFactor = 0.8 + 0.5 * AtmosMath.unit(id, SIZE_SALT, 0, 0);
        // Share the packet's low-id spiral with the sky, virtual towers and local rain.
        c.arms = VortexField.arms((int) id);
        c.bandPhase = VortexField.bandPhase0((int) id);
        c.rmw = HollandProfile.rmwFor(c.vmax, c.sizeFactor);
        c.b = HollandProfile.shapeB(c.vmax, shapeSpread(id));
        c.stage = TropicalCyclone.Stage.DISTURBANCE;
        c.overWater = true;
        c.phi = 0.0;
        return c;
    }
}
