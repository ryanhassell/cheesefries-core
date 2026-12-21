package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.WeatherEventClassifier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The life cycle of convective cells (ATMOSPHERE-DESIGN 2.8 items 1 to 12 and 15 to 19, task T12): births from
 * instability, lift and moisture, the updraft, size and shape, the moisture inflow, rain and virga, the anvil, the grid
 * feedback, motion with the steering wind and propagation, kinds, the gust ring, daughters, lightning, hail, decay and
 * removal, the cloud base, tower top and equilibrium level of every cell, and split and merge (items 13 and 14, task T13).
 *
 * <p>One call of {@link #step} advances every cell through the 5 sub-steps of one step of {@code span} ticks (2.8, step 8
 * of section 2). In each sub-step the cells are processed in id order against the current grid, so two cells that
 * share an atmos cell cannot overdraw it, and their grid feedback is applied in id order. Births happen in sub-step 0,
 * daughters at the end of each sub-step. Each sub-step's rain leaves as a raw {@link PrecipStamp} (before the climate
 * controller, which only the ledger applies; nothing here reads {@code lnK}).
 *
 * <p>Water. Every transfer is exact: the amount drawn from or added to a {@code float32} grid field is the change the
 * stored float actually made, times the cell area, so the store {@code Σ A (Q + C + H) + Σ M} changes only by the
 * stamps' volumes (booked {@link WaterBudget.Term#CELL_DEPOSIT}), by water that leaves a BOUNDED map
 * ({@link WaterBudget.Term#BOUNDARY_FLUX}, negative) and by the float rounding of a removed cell's remainder added to
 * {@code H} ({@link WaterBudget.Term#ROUNDING}). Transfers are booked for the readout: {@link WaterBudget.Term#CELL_INFLOW},
 * {@link WaterBudget.Term#CELL_ANVIL}, {@link WaterBudget.Term#CELL_VIRGA}, {@link WaterBudget.Term#CELL_REMAINDER}.
 *
 * <p>Interpretations of the design, each documented where it is applied:
 * <ul>
 *   <li>The inflow point of item 19 is upstream of the cell in the storm-relative wind, {@code pos − 1.5·r·v̂_rel} with
 *       {@code v_rel = V_low − v_cell} (item 5's definition). Item 19 writes {@code pos + 1.5·r·v̂_rel}, but item 5 draws
 *       most of the inflow from the direction {@code −v_rel} and item 19 itself says the inflow point is "the air the
 *       updraft ingests, not the rain-cooled air under it": with the shaft behind the updraft, {@code +} would sit in the
 *       rain-cooled air. The tests pin the base for a uniform environment, where the sign does not matter.</li>
 *   <li>A SUPERCELL upgrade multiplies both {@code life} and {@code age} by 2.5, so the age fraction {@code a} and the
 *       stage do not jump back (the tower would otherwise shrink and the rain stop); the remaining life is 2.5 times
 *       longer, which is the design's "life × 2.5". The lobes turn with the age as it is lived (T29a: {@code lobePhase}
 *       advances by {@code 0.0005} per tick of age each sub-step and the stamp uses it as {@code φ}), so the rescale does
 *       not turn the stamp's shape; the frame's lobe is the same {@code φ}.</li>
 *   <li>Life after death (T29a). A cell is dead from {@code a = 1} (its age then stops at its life). It rains out its
 *       water (τ 1,500 ticks); at {@code 0.005·Mpeak} the rest goes to {@code H} and it is a dry <em>remnant</em>
 *       ({@link #isRemnant}): its radius shrinks toward zero (τ 2,000 ticks, item 4's relaxation), its ring keeps
 *       growing and weakens with τ 7,200 ticks, it moves with the wind and changes nothing in the grid. It is removed once
 *       its radius is at most {@link #R_GONE} and its ring at most {@link #RING_GONE}, so neither its rain, its cloud nor
 *       its gust front vanishes at full strength. A remnant is not a core: it holds no place under the cap, blocks no
 *       birth, does not merge, boosts no birth and has no daughters.</li>
 *   <li>Deviation from 2.8 items 14 and 17 (T29a). A cell absorbed in a merge (MERGED, no water) is not removed at the
 *       start of the next step while its gust ring or its cloud is still there ({@code ringStrength > RING_GONE} or
 *       {@code r > R_GONE}): it becomes a dry remnant where its survivor stood ({@code DISSIPATING}, {@code age = life}),
 *       keeping its {@code ro}, ring strength, cold pool and radius, so its ring fades with τ 7,200 ticks and its cloud
 *       shrinks with τ 2,000 ticks like any dead cell's. The survivor does not inherit the ring. Item 14 removed it at
 *       once, item 17 only removes a cell whose rain, cloud and ring have gone.</li>
 *   <li>A remnant takes no commanded hold (T29a): a held updraft or outflow ends when the cell has rained out, and a
 *       remnant never flashes or publishes hail ({@code flashPerMin = hailMm = 0}).</li>
 *   <li>Felt glitches (T29e2). A dead cell ({@code a = 1}, raining out or a remnant) takes no commanded hold, so its
 *       updraft relaxes as any dead cell's does (item 3) and its hail and lightning fall away smoothly, not in one step
 *       when it becomes a remnant. A dead cell moves with the steering wind alone: its velocity relaxes toward that with
 *       {@link #RADIUS_TICKS} (no deviation or propagation, which turned back and forth with the shear). An absorbed
 *       cell glides onto its survivor with the same relaxation instead of standing on it at once. The rain time scale
 *       moves from {@link #RAIN_TICKS_MATURE} to {@link #RAIN_TICKS_DISSIPATING} over the first {@link #RAIN_BLEND} of a
 *       life past {@link #MATURE_END}, so the lightning does not dip at a = 0.6. Dry remnants count against the cap
 *       ({@link #boundRemnants}), so the cell list stays within the codec's object limit. No constant is changed.</li>
 *   <li>Merged glide reaches the survivor (T29e3). A MERGED record moves toward its survivor at most
 *       {@link #MERGE_GLIDE_TICK} blocks per tick (criterion 9's object motion is 1.3 at most) and is settled as a dry remnant
 *       where the survivor stands when it arrives (a survivor moves under 0.9 blocks per tick, so the gap closes). Its
 *       survivor is named by its {@code parentId} while it glides; its ring and cloud fade meanwhile. Gliding records count
 *       against the cap with the remnants. No existing constant is changed.</li>
 *   <li>The live ring ramps in: {@code Gmax = strength(coolN)·smooth(ro/400)} ({@link GustRing#rampIn}).</li>
 *   <li>Lightning (T29a): one predicate on the cell-top temperature for the THUNDER upgrade and the flash rate
 *       ({@link #electrification}); see {@link #TA_LEVEL}.</li>
 *   <li>The birth score's upslope uses the gradient of the air's lower boundary at the point
 *       ({@link AtmosStatics#gradSx}, bilinear), not the model height: the statics keep no model heights.</li>
 *   <li>The birth gap (T29e, item 1 and item 12). The newborn's radius in the gap test is its own target
 *       ({@link #radiusTarget}, known from its hashed id and CAPE before the test), and an existing core counts at
 *       {@code max(r, rTarget)}: the gap is between the radii both cells will reach, so two cells born at the minimum gap
 *       never overlap once grown. The organised gap ({@link #GAP_ORGANISED}) needs a front to lie within two core radii
 *       of a live synoptic LOW, or a live gust ring within {@link #RING_NEAR}: a front with no system alive is not
 *       organised. Daughters use the same radius rule with the 600-block gap. No constant is changed.</li>
 *   <li>The anvil share goes to the atmos cell 1.5·r downshear ({@code V_steer − V_low}), or along the motion when there
 *       is no shear. The Ta feedback is spread over the atmos cells under the rain shaft's disc of radius {@code r}, by
 *       overlap area. The Ts feedback reaches atmos cells within 3·ro of the ring centre.</li>
 * </ul>
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Transcendental calls use
 * {@link StrictMath}; loops run in index or id order, so a step is deterministic. Nothing throws on a numeric value: a
 * cell with a non-finite field is skipped and counted (the stepper's sanitiser removes it), ranges are clamped. Only a
 * caller bug (a null argument, an environment over another grid) throws.
 */
public final class AtmosCells {
    private AtmosCells() {}

    // ---- constants of 2.8 ----------------------------------------------------------------------------------------

    /** Birth propensity scale {@code λ0} per km² per step (CAL, item 1). */
    public static final double LAMBDA0 = 1e-3;
    /** Instability scale of the birth propensity, J/kg: {@code smooth(CAPE / 1,000)}. */
    public static final double BIRTH_CAPE = 1_000.0;
    /** Lift against the cap: {@code smooth((w + wh − wcin − 0.05) / 0.3)}. */
    public static final double BIRTH_LIFT_OFFSET = 0.05, BIRTH_LIFT_SCALE = 0.3;
    /** Moisture: {@code smooth((RH − 0.55) / 0.25)}. */
    public static final double BIRTH_RH = 0.55, BIRTH_RH_SCALE = 0.25;
    /** Organisation: {@code (1 + 2·ringBoost)}. */
    public static final double RING_BOOST_GAIN = 2.0;
    /** A point within this many blocks of a live gust ring is "near a ring" (ringBoost, ring proximity, gap). */
    public static final double RING_NEAR = 300.0;
    /** Gap between a newborn core and an existing core, blocks, beyond both radii; near a ring or on a front 600. */
    public static final double GAP = 1_200.0, GAP_ORGANISED = 600.0;
    /** A front is a cell whose frontal diagnostic {@code F} lies above this percentile of the grid. */
    public static final double FRONT_PERCENTILE = 0.9;
    /** Birth-point score weights: {@code 1 + 0.5·upslope + 0.5·ringProximity + 0.3·(s_m − 1)}. */
    public static final double SCORE_UPSLOPE = 0.5, SCORE_RING = 0.5, SCORE_DOWNSCALE = 0.3;
    /** Hashed birth points tried per candidate. */
    public static final int BIRTH_POINTS = 3;

    /** Radius at birth and the radius bounds, blocks (1.4, item 4). */
    public static final double R_BIRTH = 500.0, R_MIN = 500.0, R_MAX = 2_000.0;
    /** Radius target {@code 500 + 1,500·clamp((CAPE − 300)/2,500, 0, 1)·sqrt(u)}. */
    public static final double R_TARGET_SPAN = 1_500.0, R_TARGET_CAPE0 = 300.0, R_TARGET_CAPE_SPAN = 2_500.0;
    /** Life range in ticks, and the supercell factor (1.4, item 10). */
    public static final long LIFE_MIN = 9_600, LIFE_MAX = 24_000;
    public static final double SUPERCELL_LIFE = 2.5;
    /** Updraft at birth, m/s. */
    public static final double W_BIRTH = 1.0;

    /** Stage bounds of the age fraction and the start of rain (item 2). */
    public static final double TOWERING_END = 0.2, MATURE_END = 0.6, RAIN_START = 0.15;
    /** Updraft relaxation and radius relaxation time scales, ticks (items 3, 4). */
    public static final double UPDRAFT_TICKS = 600.0, RADIUS_TICKS = 2_000.0;

    /** Inflow (item 5): disc of 2r, cap 0.4·Q·a, threshold 0.6·Qs, τ 3,000 ticks, updraft scale 10 m/s, alignment 0.5. */
    public static final double INFLOW_DISC = 2.0, INFLOW_CAP = 0.4, INFLOW_RH = 0.6, INFLOW_TICKS = 3_000.0;
    public static final double INFLOW_W_REF = 10.0, INFLOW_ALIGN = 0.5;
    /** Inflow point distance in radii (item 19). */
    public static final double INFLOW_POINT = 1.5;

    /** Rain time scales τR, ticks (item 6). */
    public static final double RAIN_TICKS_MATURE = 3_000.0, RAIN_TICKS_DISSIPATING = 1_500.0;
    /** Virga share {@code 0.3·(1 − RH)²}, cold pool per mm of virga, its cap and decay (item 6). */
    public static final double VIRGA_SHARE = 0.3, CPOOL_PER_MM = 0.5, CPOOL_MAX = 6.0, CPOOL_TICKS = 3_600.0;
    /** Anvil (item 7): share of the inflow and its distance downshear in radii. */
    public static final double ANVIL_SHARE = 0.15, ANVIL_REACH = 1.5;
    /** Grid feedback (item 8): upper-air warming per mm of convective rain, surface cooling time scale. */
    public static final double TA_PER_MM = 0.4, TS_COOL_TICKS = 600.0;
    /** Cooling reaches atmos cells within this many ring radii of the ring centre. */
    public static final double TS_COOL_REACH = 3.0;

    /** Motion (item 9): propagation, supercell deviation, soft speed bounds (m/s). */
    public static final double PROPAGATION = 1.5, SUPERCELL_DEVIATION = 7.5, SPEED_MIN = 2.0, SPEED_MAX = 18.0;
    /** Kinds (item 10): THUNDER from this updraft with an electrified top ({@link #THUNDER_E}). */
    public static final double THUNDER_W = 10.0;
    public static final double SUPERCELL_W = 15.0, SUPERCELL_CAPE = 1_500.0, SUPERCELL_SHEAR = 12.0;
    /** A dead cell's ring weakens with this time scale, ticks (item 11). */
    public static final double RING_DECAY_TICKS = 7_200.0;
    /**
     * Lightning (item 15, T29a): {@code 1.5·((w − 10)/5)²·e} per minute above 10 m/s, cap 30, with the electrification
     * {@code e} of the cell top ({@link #electrification}).
     */
    public static final double FLASH_GAIN = 1.5, FLASH_W0 = 10.0, FLASH_W_SCALE = 5.0, FLASH_CAP = 30.0;
    /**
     * The lightning predicate (T29a, a recorded deviation from 2.8 items 10 and 15, which gated on {@code Ta < −4}): the
     * cell-top temperature {@code Ttop = Ta − 0.09·(topY − (h̄c + 217))} ({@code Ta} is the air about 3 km up, 217 blocks
     * above the cell's mean surface; 0.09 °C per block is the design's lapse rate {@code Γ}); electrification
     * {@code e = smooth((−10 − Ttop)/10)}: none for a top warmer than −10 °C, full from −20 °C (charge separates where
     * graupel and ice meet). THUNDER needs {@code e ≥ 0.5} (a top at −15 °C).
     */
    public static final double TA_LEVEL = 217.0, TOP_LAPSE = 0.09, ELECTRIFY_T0 = -10.0, ELECTRIFY_SPAN = 10.0;
    public static final double THUNDER_E = 0.5;
    /** Hail forms from this updraft, m/s (item 16). */
    public static final double HAIL_W = 12.0;
    /** Starvation (item 17): inflow vapour below 0.4·Qs or CAPE below 50 J/kg ages the cell twice as fast. */
    public static final double STARVE_RH = 0.4, STARVE_CAPE = 50.0;
    /** A dead cell is removed below this share of its peak water (item 17). */
    public static final double REMOVE_WATER = 0.005;
    /** Slow rotation of the lobes, radians per tick of age (item 4). */
    public static final double LOBE_ROTATION = 0.0005;
    /** Split (item 13): age fraction window of the split, the hashed draw below which a cell splits, the share of water
     *  and cold pool the child takes, and the child's centre offset in radii (beyond the merge distance, so the pair
     *  does not merge in the sub-step it splits). */
    public static final double SPLIT_AGE_MIN = 0.35, SPLIT_AGE_MAX = 0.45, SPLIT_DRAW = 0.5;
    public static final double SPLIT_FRACTION = 0.4, SPLIT_SEPARATION = 1.5;
    /** Merge (item 14): centres closer than this fraction of {@code r1 + r2} merge. */
    public static final double MERGE_FRACTION = 0.7;
    /**
     * Glide of an absorbed record (T29e3): it moves at most this many blocks per tick toward its survivor's centre, so it
     * never moves faster than 1.3 blocks a tick (criterion 9's object-motion bound) and reaches the survivor in bounded
     * time. A survivor moves under {@code SPEED_MAX − 4 + 4 = 18} blocks per second, which is 0.9 blocks per tick, so the
     * gap always closes.
     */
    public static final double MERGE_GLIDE_TICK = 1.0;
    /** Sub-steps per step (2.8). */
    public static final int SUB_STEPS = 5;
    /** Ticks per second (1.1). */
    public static final double TICKS_PER_SECOND = 20.0;

    /**
     * A dry remnant (T29a) is removed once its radius is at most this many blocks and its ring at most {@link #RING_GONE}
     * m/s: nothing of it is left to see. The radius shrinks with {@link #RADIUS_TICKS} (the radius relaxation of item 4,
     * toward zero), so a cloud fades at a point by at most about 0.0012 of cover per tick.
     */
    public static final double R_GONE = 1.0;
    /**
     * Ring strength, m/s, below which a dry remnant's faded ring may go with it (T29a). The sampler drops a removed
     * record over one span (100 ticks): 0.5 m/s of ring is under 0.01 m/s of wind and 0.002 °C of cooling per tick.
     */
    public static final double RING_GONE = 0.5;
    /** Numeric guard of the updraft, m/s (the design's range is 0 to 35; the dome counts above 35). */
    static final double W_GUARD = 100.0;
    /** Hash stream of cell ids (distinct from the candidate draw, whose key is the same step and index). */
    static final long ID = 0x3B5D9E07A1C4F286L;
    /** Hash stream of a daughter's point on the ring arc. */
    static final long DAUGHTER_POINT = 0x8E61C0F3A72D4B59L;

    // ---- parameters, environment and report ----------------------------------------------------------------------

    /**
     * The calibratable numbers of a step: {@code λ0} and the cell cap. {@link #of} gives the design's values; the soak
     * (T29) and the tests pass others. Never throws: a NaN or negative {@code λ0} counts as 0 and a negative cap as 0.
     */
    public record Params(double lambda0, int cap) {
        public Params {
            if (!(lambda0 >= 0) || Double.isInfinite(lambda0)) lambda0 = 0;
            if (cap < 0) cap = 0;
        }

        /** {@link #LAMBDA0} and {@link #cap(AtmosGrid)}. */
        public static Params of(AtmosGrid grid) {
            return new Params(LAMBDA0, AtmosCells.cap(grid));
        }
    }

    /**
     * The cell cap of 1.4: {@code min(32,768, max(128, ⌈mapArea_km² / 8⌉))}, a memory and CPU guard, not a frequency
     * target (the soak fails if births are refused at it in more than 1% of steps).
     */
    public static int cap(AtmosGrid grid) {
        double km2 = grid.count() * grid.areaKm2();
        double c = Math.ceil(km2 / 8.0);
        if (!(c >= 128)) return 128;
        return (int) Math.min(32_768, c);
    }

    /**
     * What the cells read from the grid besides the state (per atmos cell, grid order): the air's lower boundary
     * {@code h̄} ({@link AtmosStatics#surfaceY}), the land fraction, the northness, the gradient of {@code h̄}; the column
     * diagnostics of the step (forced lift {@code w}, heating lift {@code wh}, cap {@code wcin}, RH, {@code Bu}, CAPE,
     * {@code Tday}, the frontal diagnostic {@code F = |∇Ts|·max(0, −div V_low)}); and the winds {@code V_low} and
     * {@code V_steer}. The state's {@code Ts}, {@code Ta}, {@code Q} and {@code H} are read live from the state, because
     * the cells change them.
     *
     * <p>{@link #of} builds it from the stepper's pieces; tests fill the public arrays directly. A new environment holds
     * sea-level ground, all land, no lift, no instability and no wind.
     */
    public static final class Env {
        public final AtmosTopology topo;
        public final AtmosGrid grid;
        public final int count;
        public final double[] surfaceY, land, north, gradX, gradZ;
        public final double[] w, wh, wcin, rh, bu, cape, tDay, front;
        public final double[] lowX, lowZ, steerX, steerZ;
        /** Source of the rain downscale factor {@code s_m} per model cell, or null for 1 everywhere. */
        public AtmosStatics statics;
        /**
         * Commanded floors by cell id (6.1, T19): the cells a hail, thundersnow or haboob command spawned keep their
         * commanded updraft or outflow while the command is active ({@link Perturbations#holds}). Empty holds nothing.
         */
        public final Map<Long, Hold> holds = new HashMap<>();
        /**
         * Atmos cells where no cell may start, births and daughters alike (the {@code /weather clear} block of 6.1,
         * {@link Perturbations#birthBlockMask}); null blocks nothing. A daughter is blocked when its point's nearest atmos
         * cell is.
         */
        public boolean[] birthBlocked;
        /** The weather-motion scale ({@link AtmosMotion}): cells travel this times their steering velocity. */
        public double motionScale = AtmosMotion.UNSCALED;

        public Env(AtmosTopology topo) {
            this.topo = Objects.requireNonNull(topo, "topology");
            this.grid = topo.grid();
            int n = grid.count();
            this.count = n;
            surfaceY = new double[n];
            Arrays.fill(surfaceY, CloudGeometry.SEA_Y);
            land = new double[n];
            Arrays.fill(land, 1.0);
            north = new double[n];
            gradX = new double[n];
            gradZ = new double[n];
            w = new double[n];
            wh = new double[n];
            wcin = new double[n];
            rh = new double[n];
            bu = new double[n];
            cape = new double[n];
            tDay = new double[n];
            front = new double[n];
            lowX = new double[n];
            lowZ = new double[n];
            steerX = new double[n];
            steerZ = new double[n];
        }

        /**
         * The environment of one step from the statics, the column diagnostics of step 6 and the diagnosed winds of
         * step 2 (each array of length at least {@code statics.count()}). The arrays are copied.
         */
        public static Env of(AtmosStatics statics, AtmosColumn.Diagnostics d, double[] lowX, double[] lowZ,
                             double[] steerX, double[] steerZ) {
            Objects.requireNonNull(statics, "statics");
            Objects.requireNonNull(d, "diagnostics");
            Env e = new Env(statics.topology());
            int n = e.count;
            if (d.count != n || lowX.length < n || lowZ.length < n || steerX.length < n || steerZ.length < n) {
                throw new IllegalArgumentException("arrays are laid over another grid");
            }
            e.statics = statics;
            for (int i = 0; i < n; i++) {
                e.surfaceY[i] = statics.surfaceY(i);
                e.land[i] = statics.landFrac(i);
                e.north[i] = statics.north(i);
                e.gradX[i] = statics.gradSx(i);
                e.gradZ[i] = statics.gradSz(i);
                e.w[i] = d.w[i];
                e.wh[i] = d.wh[i];
                e.wcin[i] = d.wcin[i];
                e.rh[i] = d.rh[i];
                e.bu[i] = d.bu[i];
                e.cape[i] = d.cape[i];
                e.tDay[i] = d.tDay[i];
                e.front[i] = (double) d.gradTs[i] * Math.max(0, -(double) d.divLow[i]);
                e.lowX[i] = lowX[i];
                e.lowZ[i] = lowZ[i];
                e.steerX[i] = steerX[i];
                e.steerZ[i] = steerZ[i];
            }
            return e;
        }
    }

    /**
     * A commanded floor on one convective cell (6.1, T19), applied in every sub-step while its command is active: the
     * updraft at least {@code w} (a thundersnow cell's 12 m/s), or at least the updraft that gives {@code hailMm} of hail at
     * the cell's own surface temperature and humidity ({@link Perturbations#solveHailUpdraft}, the inverse of
     * {@link #hail}); and the gust ring at least {@code ringStrength} m/s out to at least {@code ringRadius} blocks (a
     * haboob's outflow). A zero or non-finite field holds nothing. Once the command ends the floor is gone and the cell
     * relaxes as any other (item 3).
     */
    public record Hold(double w, double hailMm, double ringStrength, double ringRadius) {}

    /** What one {@link #step} did. Volumes in mm·block². Reset at the start of every step. */
    public static final class Report {
        /** Atmos cells that were birth candidates, births made, births skipped by the gap rule. */
        public int candidates, births, gapSkipped;
        /** Daughters drawn, daughters placed, daughters skipped by the gap rule, daughters blocked by a clear. */
        public int daughterDraws, daughters, daughterGapSkipped, daughterBlocked;
        /** Splits made (item 13) and merges made, the absorbed cell becoming MERGED (item 14). */
        public int splits, merges;
        /** Births and daughters refused because the cap was reached (criterion 17 of the soak). */
        public int refusedAtCap;
        /**
         * Cells removed (all causes), of them off a BOUNDED map's halo, of them by the age guard. Since T29a there is no
         * age guard (a dead cell rains out, then fades as a dry remnant and is removed only once it has tapered), so
         * {@code removedByGuard} stays 0; it is kept for the readout.
         */
        public int removed, removedOffMap, removedByGuard;
        /** Stamps emitted, kind upgrades, cells skipped for a non-finite field, inputs clamped. */
        public int stamps, upgrades, invalid, clamped;
        /**
         * From {@link CloudGeometry#cellColumn}: heights the tropopause lid or the dome cap moved, clamps (inputs plus the
         * numeric output guard), and the output guard's share of those.
         */
        public int heightsCapped, heightsClamped, heightsGuarded;
        /** Water drawn into cells, sent to the anvil, rained to the ground (raw), evaporated as virga. */
        public double inflow, anvil, deposits, virga;
        /** Removed cells' water to {@code H}, its float rounding, and water that left a BOUNDED map. */
        public double remainder, rounding, outflow;

        /**
         * SV-17 meters (counts only, per cell and sub-step; a step has {@link #SUB_STEPS} of them): for every SHOWER, THUNDER or
         * COMMANDED cell that fails the SUPERCELL upgrade, {@code upgradeFirstFail[ocean][test]} counts the first failing test
         * and {@code upgradeSoleFail} the cells where it is the only one; {@code [0]} is over land (land fraction at least 0.5),
         * {@code [1]} over water; the tests are 0 updraft {@code w}, 1 CAPE, 2 shear.
         */
        public final int[][] upgradeFirstFail = new int[2][3], upgradeSoleFail = new int[2][3];

        /** Counts one failed upgrade test set (nothing when all three pass). */
        public void countUpgradeFail(boolean overLand, boolean wOk, boolean capeOk, boolean shearOk) {
            int row = overLand ? 0 : 1;
            int first = !wOk ? 0 : !capeOk ? 1 : !shearOk ? 2 : -1;
            if (first < 0) return;
            upgradeFirstFail[row][first]++;
            if ((wOk ? 0 : 1) + (capeOk ? 0 : 1) + (shearOk ? 0 : 1) == 1) upgradeSoleFail[row][first]++;
        }

        /** True when a birth or a daughter was refused at the cap during the step. */
        public boolean capSaturated() {
            return refusedAtCap > 0;
        }

        void reset() {
            candidates = births = gapSkipped = daughterDraws = daughters = daughterGapSkipped = refusedAtCap = 0;
            daughterBlocked = 0;
            splits = merges = 0;
            removed = removedOffMap = removedByGuard = stamps = upgrades = invalid = clamped = 0;
            heightsCapped = heightsClamped = heightsGuarded = 0;
            inflow = anvil = deposits = virga = remainder = rounding = outflow = 0;
            for (int[] row : upgradeFirstFail) java.util.Arrays.fill(row, 0);
            for (int[] row : upgradeSoleFail) java.util.Arrays.fill(row, 0);
        }
    }

    // ---- the step ------------------------------------------------------------------------------------------------

    /**
     * Advances the cells of {@code state} through one step of {@code span} ticks (5 sub-steps) in the environment
     * {@code env}, step index {@code step} (the {@code k} of the hashes), and changes the state's {@code Q}, {@code H},
     * {@code Ta} and {@code Ts} by the inflow, anvil, virga and grid feedback. Each sub-step's rain is appended to
     * {@code stamps} (raw, before the controller); each cell's step-mean core rate (raw, mm per tick at the core) is set
     * in {@code diag} when it is not null. Transfers and deposits are booked in {@code budget}; {@code report} is reset
     * and filled. A span of 0 or less does nothing.
     */
    public static void step(AtmosState state, Env env, long seed, long step, int span, Params params,
                            WaterBudget budget, List<PrecipStamp> stamps, AtmosDiagnostics diag, Report report) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(env, "environment");
        Objects.requireNonNull(params, "params");
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(stamps, "stamps");
        Objects.requireNonNull(report, "report");
        if (state.count() != env.count) throw new IllegalArgumentException("environment is laid over another grid");
        report.reset();
        if (span <= 0) return;
        Ctx ctx = new Ctx(state, env, seed, step, span, params, budget, stamps, report);

        // A MERGED record still gliding onto its survivor continues its glide in every sub-step below; one that has arrived
        // is settled as a dry remnant (or removed) in the sub-step it arrives (T29e3, followSurvivors).
        for (int s = 0; s < SUB_STEPS; s++) {
            long ticks = ((long) span * (s + 1)) / SUB_STEPS - ((long) span * s) / SUB_STEPS;
            state.sortById();
            if (s == 0) births(ctx);
            ctx.liveParents.clear();
            for (ConvectiveCell c : state.cells) {
                if (c != null && c.stage != ConvectiveCell.Stage.MERGED && c.parentId != 0) ctx.liveParents.add(c.parentId);
            }
            ctx.pendingDaughters.clear();
            for (ConvectiveCell c : new ArrayList<>(state.cells)) {
                if (c == null || c.stage == ConvectiveCell.Stage.MERGED) continue;
                if (!finiteCell(c)) {
                    report.invalid++;
                    continue;
                }
                advance(ctx, c, s, ticks);
            }
            ctx.flushRemovals();
            placeDaughters(ctx, s);
            split(ctx, s);
            merge(ctx, s);
            ctx.flushRemovals();
            boundRemnants(ctx);
            ctx.flushRemovals();
        }
        state.sortById();

        if (diag != null) {
            for (ConvectiveCell c : state.cells) {
                if (c == null) continue;
                Double v = ctx.coreVolume.get(c.id);
                diag.setCoreRate(c.id, v == null ? 0.0 : v / span);
            }
        }
    }

    /**
     * T29e2, extended by T29e3: dry remnants and MERGED records (gliding absorbed cells) together count against the cap as
     * live cells do. Live cells and absorbed records together never exceed the cap (births, splits, daughters and commands
     * all stop at it), so with at most {@code cap} remnants and gliding records the cell list holds at most twice the cap,
     * which is within the codec's object limit ({@link AtmosCodec}). Above the cap the faintest go first: remnants before
     * gliding records (a gliding record still carries its ring and cloud to its survivor), then the smallest radius, the
     * weakest ring, the smallest id (deterministic). Removal is booked as any removal (their water is already in {@code H},
     * so no water moves; a gliding record holds none).
     */
    static void boundRemnants(Ctx ctx) {
        int cap = ctx.params.cap();
        List<ConvectiveCell> dry = new ArrayList<>();
        for (ConvectiveCell c : ctx.state.cells) {
            if (isRemnant(c) || (c != null && c.stage == ConvectiveCell.Stage.MERGED)) dry.add(c);
        }
        if (dry.size() <= cap) return;
        dry.sort(Comparator.comparingInt((ConvectiveCell c) -> c.stage == ConvectiveCell.Stage.MERGED ? 1 : 0)
                .thenComparingDouble(c -> c.r)
                .thenComparingDouble(c -> c.ringStrength)
                .thenComparingLong(c -> c.id));
        for (int i = 0; i < dry.size() - cap; i++) ctx.remove(dry.get(i), false);
    }

    /**
     * Split of 2.8 item 13. A SUPERCELL whose age fraction lies in [0.35, 0.45] and whose hashed draw
     * {@code unit(seed, SPLIT, 0, id)} is below 0.5 splits once ({@code hasSplit}). The child has id {@code mix(id ^ 1)},
     * the same kind, age, stage, radius and updraft as the parent (a copy), {@link #SPLIT_FRACTION} of the parent's water
     * and cold pool (design interpretation: 2.8 item 13 names only the water M, so the cold pool is shared by the same
     * fraction as an extensive quantity, and the parent's gust ring weakens to the remaining share), a fresh gust ring (it forms again within one sub-step), the parent's id as {@code parentId}, the
     * birth step of this step, and {@code leftMover} set. It stands {@link #SPLIT_SEPARATION} radii from the parent, on
     * the side opposite the parent's deviation, so the two do not merge in the sub-step they split. Water is conserved
     * exactly: the child's share is a whole number of units in the last place of the parent's water, so the parent's
     * remainder and the sum are exact doubles. A split is skipped (and retried at the next sub-step) when the child's
     * id is taken, the centre is off a BOUNDED map, the shear or the north sign is zero, or the cap is reached (counted).
     */
    static void split(Ctx ctx, int subStep) {
        AtmosState state = ctx.state;
        Env env = ctx.env;
        AtmosTopology topo = env.topo;
        for (ConvectiveCell c : new ArrayList<>(state.cells)) {
            if (c == null || c.stage == ConvectiveCell.Stage.MERGED || c.hasSplit || c.leftMover) continue;
            if (c.kind != ConvectiveCell.Kind.SUPERCELL || !finiteCell(c) || c.life <= 0) continue;
            double a = (double) c.age / (double) c.life;
            if (a < SPLIT_AGE_MIN || a > SPLIT_AGE_MAX) continue;
            if (!(AtmosMath.unit(ctx.seed, AtmosMath.SPLIT, 0, c.id) < SPLIT_DRAW)) continue;

            // The parent deviates to sgn·cw(ŝ) (see motion); the child goes the other way, so it is placed that way too.
            Stencil at = ctx.stencil(c.x, c.z);
            double shearX = at.of(env.steerX) - at.of(env.lowX), shearZ = at.of(env.steerZ) - at.of(env.lowZ);
            double sm = StrictMath.hypot(shearX, shearZ);
            double sgn = Math.signum(fin(at.of(env.north), 0));
            if (!(sm > 1e-9) || sgn == 0) continue;
            long childId = Noise.mix(c.id ^ 1);
            if (hasId(state, childId)) continue;
            if (liveCount(state) >= ctx.params.cap()) {
                ctx.report.refusedAtCap++;
                continue;
            }
            AtmosMath.Vec2 right = AtmosMath.cw(shearX / sm, shearZ / sm);
            double off = SPLIT_SEPARATION * c.r;
            double[] p = topo.wrap(c.x - sgn * off * right.x(), c.z - sgn * off * right.z());
            if (!topo.inHalo(p[0], p[1])) continue;

            double childWater = splitShare(c.water);
            double childCold = c.cpool * SPLIT_FRACTION;
            ConvectiveCell child = c.copy();
            child.id = childId;
            child.parentId = c.id;
            child.x = p[0];
            child.z = p[1];
            child.water = childWater;
            child.cpool = childCold;
            child.ro = 0;
            child.ringStrength = 0;
            child.birthStep = ctx.step;
            child.hasSplit = true;
            child.leftMover = true;
            child.tornadoBits = 0; // SV-18 L4: the child makes its own tornado draw (x 0.2 as a left mover)
            c.water -= childWater;
            c.cpool -= childCold;
            c.hasSplit = true;
            state.cells.add(child);
            ctx.report.splits++;
        }
        state.sortById();
    }

    /**
     * The child's share of a cell's water: {@link #SPLIT_FRACTION} of {@code m}, rounded to a whole number of units in
     * the last place of {@code m}. Then {@code m − share} is exact, so the parent keeps exactly what the child does not
     * take and the two sum to {@code m} in double. Zero for a non-positive or non-finite {@code m}.
     */
    static double splitShare(double m) {
        if (!(m > 0) || !Double.isFinite(m)) return 0;
        double q = Math.ulp(m);
        return Math.rint(SPLIT_FRACTION * m / q) * q;
    }

    /**
     * Merge of 2.8 item 14. Two cells that are not MERGED merge when their centres are closer than
     * {@link #MERGE_FRACTION}·(r1 + r2) (wrap-aware); the survivor is the older one (smaller birth step, then smaller id).
     * The survivor takes the sum of the water, the water-weighted velocity (equal weights when both hold none), the
     * updraft maximum, {@code rTarget = min(R_MAX, hypot(r1, r2))}, and the larger peak. The absorbed cell keeps its
     * centre and velocity, takes stage MERGED and no water, and names its survivor in {@code parentId} (T29e3). It glides
     * onto the survivor's centre in every sub-step ({@link #followSurvivors}) and is settled as a dry remnant (its ring and
     * cloud then fade) or removed (if both are already gone) in the sub-step it arrives (T29a, T29e3). Dry remnants (T29a)
     * neither merge nor absorb. The merge pass walks the
     * cells in id order, so a survivor can absorb several cells in one sub-step. The partners of a cell are found through
     * a {@link MergeIndex} (buckets, not every later cell); {@link #mergePairwise} is the all-pairs reference that gives
     * the same merges.
     */
    static void merge(Ctx ctx, int subStep) {
        AtmosState state = ctx.state;
        AtmosTopology topo = ctx.env.topo;
        state.sortById();
        List<ConvectiveCell> cells = state.cells;
        int n = cells.size();
        MergeIndex index = new MergeIndex(topo, cells);
        for (int i = 0; i < n; i++) {
            ConvectiveCell a = cells.get(i);
            if (!mergeable(a)) continue;
            int m = index.partnersAfter(i);
            int[] partners = index.partners();
            for (int k = 0; k < m; k++) {
                ConvectiveCell b = cells.get(partners[k]);
                if (!mergeable(b)) continue;
                double[] sep = topo.separation(a.x, a.z, b.x, b.z);
                if (!(StrictMath.hypot(sep[0], sep[1]) < MERGE_FRACTION * (a.r + b.r))) continue;
                ConvectiveCell survivor = olderOf(a, b);
                ConvectiveCell absorbedCell = survivor == a ? b : a;
                absorb(ctx, survivor, absorbedCell);
                if (absorbedCell == a) break;
            }
        }
        followSurvivors(ctx, subTicks(ctx.span, subStep));
    }

    /** The ticks of sub-step {@code s} of a step of {@code span} ticks (the split of {@link #step}). */
    static long subTicks(int span, int s) {
        return ((long) span * (s + 1)) / SUB_STEPS - ((long) span * s) / SUB_STEPS;
    }

    /**
     * The all-pairs reference of {@link #merge}: every later cell is tried for every cell in id order, O(n²). The tests
     * compare it with the bucketed pass, which must give the same merges, survivors and fields in double.
     */
    static void mergePairwise(Ctx ctx, int subStep) {
        AtmosState state = ctx.state;
        AtmosTopology topo = ctx.env.topo;
        state.sortById();
        List<ConvectiveCell> cells = state.cells;
        int n = cells.size();
        for (int i = 0; i < n; i++) {
            ConvectiveCell a = cells.get(i);
            if (!mergeable(a)) continue;
            for (int j = i + 1; j < n; j++) {
                ConvectiveCell b = cells.get(j);
                if (!mergeable(b)) continue;
                double[] sep = topo.separation(a.x, a.z, b.x, b.z);
                if (!(StrictMath.hypot(sep[0], sep[1]) < MERGE_FRACTION * (a.r + b.r))) continue;
                ConvectiveCell survivor = olderOf(a, b);
                ConvectiveCell absorbedCell = survivor == a ? b : a;
                absorb(ctx, survivor, absorbedCell);
                if (absorbedCell == a) break;
            }
        }
        followSurvivors(ctx, subTicks(ctx.span, subStep));
    }

    /**
     * The glide of every MERGED record, once per sub-step (item 14; T29e2 slid the record by 1% of the gap, T29e3 makes it
     * reach its survivor). Each gliding record moves toward its survivor's centre by at most {@link #MERGE_GLIDE_TICK} blocks
     * per tick, so it never moves faster than 1.3 blocks a tick, and it lands exactly on the survivor's centre in the
     * sub-step that closes the gap. Its velocity is the survivor's. While it glides its ring and cloud fade as a dead cell's
     * do ({@link #RING_DECAY_TICKS}, {@link #RADIUS_TICKS}). Its column is computed again where it now stands (T29a, carry
     * D.1): base, top and equilibrium level from the air and the mean surface at its new centre, with the MERGED tower
     * factor of its age band, so its top keeps under {@code h̄ + 563.3} of its own surface like every cell's. A record that
     * has arrived, or whose survivor is gone, is settled ({@link #settle}). A record that is not MERGED is never moved here.
     */
    private static void followSurvivors(Ctx ctx, long ticks) {
        AtmosState state = ctx.state;
        AtmosTopology topo = ctx.env.topo;
        double reach = MERGE_GLIDE_TICK * ticks;
        double ringShare = Math.min(1.0, ticks / RING_DECAY_TICKS);
        double radiusShare = Math.min(1.0, ticks / RADIUS_TICKS);
        // The list is not changed in this loop: a settled record is removed by flushRemovals below.
        for (ConvectiveCell g : state.cells) {
            if (g == null || g.stage != ConvectiveCell.Stage.MERGED) continue;
            ConvectiveCell s = survivorOf(state, g);
            boolean arrived = s == null || !finiteCell(s);
            if (!arrived) {
                double[] d = topo.separation(g.x, g.z, s.x, s.z);
                double dist = StrictMath.hypot(d[0], d[1]);
                if (!(dist > reach)) {
                    arrived = true;
                    g.x = s.x;
                    g.z = s.z;
                } else {
                    double k = reach / dist;
                    double[] p = topo.wrap(g.x + k * d[0], g.z + k * d[1]);
                    g.x = p[0];
                    g.z = p[1];
                }
                g.vx = s.vx;
                g.vz = s.vz;
            }
            g.ringStrength -= g.ringStrength * ringShare;
            if (!(g.ringStrength >= 0)) g.ringStrength = 0;
            g.r -= g.r * radiusShare;
            if (!(g.r >= 0)) g.r = 0;
            double a = g.life > 0 ? (double) g.age / (double) g.life : 1.0;
            heights(ctx, g, a, ctx.stencil(g.x, g.z));
            if (arrived) settle(ctx, g);
        }
        ctx.flushRemovals();
    }

    /**
     * The survivor a MERGED record glides onto: the record whose id is its {@code parentId} (absorb sets it), found by binary
     * search of the id-sorted cell list ({@link #merge} sorts it before the pass). Null when it is gone or is the record
     * itself.
     */
    private static ConvectiveCell survivorOf(AtmosState state, ConvectiveCell g) {
        List<ConvectiveCell> cells = state.cells;
        long id = g.parentId;
        int lo = 0, hi = cells.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            ConvectiveCell m = cells.get(mid);
            if (m == null || m.id < id) {
                lo = mid + 1;
            } else if (m.id > id) {
                hi = mid - 1;
            } else {
                return m == g ? null : m;
            }
        }
        return null;
    }

    /**
     * An absorbed record that has arrived (or lost its survivor) leaves the MERGED stage (T29e3): it becomes a dry remnant
     * where its survivor stands ({@code DISSIPATING}, {@code age = life}) while its ring or cloud remains, and is removed
     * otherwise (T29a). Its lineage ends with the merge ({@code parentId} is cleared, so a remnant never props up its old
     * parent).
     */
    private static void settle(Ctx ctx, ConvectiveCell g) {
        g.parentId = 0;
        if (g.life > 0 && (g.ringStrength > RING_GONE || g.r > R_GONE)) {
            g.stage = ConvectiveCell.Stage.DISSIPATING;
            g.age = g.life; // its water went to the survivor in absorb, so it is a remnant now
        } else {
            ctx.remove(g, false);
        }
    }

    /**
     * The spatial index of {@link #merge}. Two cells merge only when their centres are closer than
     * {@link #MERGE_FRACTION}·(r1 + r2) ≤ 2·{@link #MERGE_FRACTION}·R, with R the larger of R_MAX and the largest radius
     * of a cell that may merge. The buckets are squares of at least that side, so a cell's partners lie in its own bucket
     * or one of the eight around it. On a torus the buckets wrap: the map is cut into {@code floor(side / reach)} equal
     * buckets per axis (at least one), each at least {@code reach} wide, so the wrap-around neighbours are the minimum
     * image neighbours. A bounded map is not wrapped and its positions may lie in the halo; the buckets are unbounded.
     *
     * <p>Only the cells that may merge at the start of the pass are indexed. A cell that may not merge never does
     * (absorption only sets MERGED, and can only make a finite value infinite), and the pass rechecks each partner.
     * Positions and radii of indexed cells do not change during the pass, so the buckets are built once. Partners come
     * back in index (id) order, so the pass visits the same pairs in the same order as {@link #mergePairwise}.
     */
    static final class MergeIndex {
        /** Bucket coordinates are kept this far from the int limits, so a neighbour index never overflows. */
        private static final long CLAMP = 1L << 30;

        private int[] buffer = new int[16];
        private final Map<Long, Bucket> buckets = new HashMap<>();
        private final long[] ix, iz;
        private final AtmosTopology topo;
        private final boolean wrapped;
        private final double half, side, width;
        private final long perAxis;
        private final long[] seenKeys = new long[9];

        MergeIndex(AtmosTopology topo, List<ConvectiveCell> cells) {
            this.topo = topo;
            this.side = topo.grid().side();
            this.half = side / 2.0;
            this.wrapped = topo.wrapped();
            double rMax = R_MAX;
            for (ConvectiveCell c : cells) {
                if (mergeable(c) && c.r > rMax) rMax = c.r;
            }
            double reach = 2.0 * MERGE_FRACTION * rMax * (1.0 + 1e-6);
            if (wrapped) {
                this.perAxis = Math.max(1L, (long) Math.floor(side / reach));
                this.width = side / perAxis;
            } else {
                this.perAxis = 0;
                this.width = reach;
            }
            int n = cells.size();
            ix = new long[n];
            iz = new long[n];
            for (int i = 0; i < n; i++) {
                ConvectiveCell c = cells.get(i);
                if (!mergeable(c)) continue;
                double x = c.x, z = c.z;
                if (wrapped) {
                    double[] p = topo.wrap(x, z);
                    x = p[0];
                    z = p[1];
                }
                long bx = bucket(x), bz = bucket(z);
                if (wrapped) {
                    bx = Math.floorMod(bx, perAxis);
                    bz = Math.floorMod(bz, perAxis);
                }
                ix[i] = bx;
                iz[i] = bz;
                buckets.computeIfAbsent(key(bx, bz), k -> new Bucket()).add(i);
            }
        }

        /**
         * Fills {@link #partners} with the cells of index above {@code i} in its bucket and in the eight around it, in
         * ascending order, and returns how many. Each bucket is visited once even when the wrap makes two of the nine the
         * same (a torus of one or two buckets per axis).
         */
        int partnersAfter(int i) {
            int m = 0;
            int nSeen = 0;
            long cx = ix[i], cz = iz[i];
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long nx = cx + dx, nz = cz + dz;
                    if (wrapped) {
                        nx = Math.floorMod(nx, perAxis);
                        nz = Math.floorMod(nz, perAxis);
                    }
                    long key = key(nx, nz);
                    boolean seen = false;
                    for (int s = 0; s < nSeen; s++) {
                        if (seenKeys[s] == key) {
                            seen = true;
                            break;
                        }
                    }
                    if (seen) continue;
                    seenKeys[nSeen++] = key;
                    Bucket bucket = buckets.get(key);
                    if (bucket == null) continue;
                    for (int t = 0; t < bucket.size; t++) {
                        int j = bucket.ids[t];
                        if (j <= i) continue;
                        if (m == buffer.length) buffer = Arrays.copyOf(buffer, m * 2);
                        buffer[m++] = j;
                    }
                }
            }
            Arrays.sort(buffer, 0, m);
            return m;
        }

        /** The buffer of the last {@link #partnersAfter} call, valid up to its count. */
        int[] partners() {
            return buffer;
        }

        /** Bucket coordinate of one block coordinate (already folded on a torus), clamped to {@link #CLAMP}. */
        private long bucket(double v) {
            double f = Math.floor((v + half) / width);
            if (!(f >= -CLAMP)) return -CLAMP;
            if (f > CLAMP) return CLAMP;
            return (long) f;
        }

        /** A key of two bucket coordinates within ±2^30: distinct pairs give distinct keys. */
        private static long key(long bx, long bz) {
            return (bx << 32) + bz;
        }

        /** The cells of one bucket, in index order. */
        private static final class Bucket {
            int[] ids = new int[4];
            int size;

            void add(int id) {
                if (size == ids.length) ids = Arrays.copyOf(ids, size * 2);
                ids[size++] = id;
            }
        }
    }

    /** A cell that may merge: present, not already MERGED, not a dry remnant, and finite. */
    private static boolean mergeable(ConvectiveCell c) {
        return c != null && c.stage != ConvectiveCell.Stage.MERGED && !isRemnant(c) && finiteCell(c);
    }

    /**
     * A dry remnant (T29a): a dead cell ({@code age ≥ life}, not MERGED) that has rained out its water. It is kept, inert,
     * while its cloud shrinks and its gust ring fades, and removed when both are gone (see the class note). Meters that
     * count storms or cores should skip remnants: before T29a such a cell had already been removed.
     */
    public static boolean isRemnant(ConvectiveCell c) {
        return c != null && c.stage != ConvectiveCell.Stage.MERGED && c.life > 0 && c.age >= c.life && !(c.water > 0);
    }

    /** The older of two cells: the smaller birth step, then the smaller id (2.8 item 14). */
    static ConvectiveCell olderOf(ConvectiveCell a, ConvectiveCell b) {
        if (a.birthStep != b.birthStep) return a.birthStep < b.birthStep ? a : b;
        return a.id <= b.id ? a : b;
    }

    /** Folds {@code g} into {@code s} (2.8 item 14, see {@link #merge}). */
    private static void absorb(Ctx ctx, ConvectiveCell s, ConvectiveCell g) {
        double m1 = s.water, m2 = g.water;
        double total = m1 + m2;
        double w1 = total > 0 ? m1 / total : 0.5, w2 = total > 0 ? m2 / total : 0.5;
        s.vx = w1 * s.vx + w2 * g.vx;
        s.vz = w1 * s.vz + w2 * g.vz;
        s.rTarget = Math.min(R_MAX, StrictMath.hypot(s.r, g.r));
        s.w = Math.max(s.w, g.w);
        s.water = total;
        s.peakWater = Math.max(Math.max(s.peakWater, g.peakWater), total);
        g.water = 0;
        g.stage = ConvectiveCell.Stage.MERGED;
        g.parentId = s.id; // the survivor it glides onto (followSurvivors); a MERGED record's lineage is not used
        ctx.report.merges++;
    }

    /** A left-moving supercell (the split child of item 13) deviates to the left of the shear instead of the right. */
    static boolean isLeftMover(ConvectiveCell c) {
        return c.leftMover;
    }

    // ---- item 1: births --------------------------------------------------------------------------------------------

    /**
     * The birth propensity of item 1 per km² per step (revision 1, no controller factor):
     * {@code λ0·smooth(CAPE/1,000)·smooth((w + wh − wcin − 0.05)/0.3)·smooth((RH − 0.55)/0.25)·(1 + 2·ringBoost)}, with
     * {@code ringBoost} clamped to [0, 1]. A NaN argument gives 0.
     */
    public static double birthPropensity(double cape, double w, double wh, double wcin, double rh, double ringBoost,
                                         double lambda0) {
        double lift = w + wh - wcin - BIRTH_LIFT_OFFSET;
        double p = lambda0 * AtmosMath.smooth(cape / BIRTH_CAPE) * AtmosMath.smooth(lift / BIRTH_LIFT_SCALE)
                * AtmosMath.smooth((rh - BIRTH_RH) / BIRTH_RH_SCALE)
                * (1.0 + RING_BOOST_GAIN * AtmosMath.clamp(ringBoost, 0, 1));
        return Double.isFinite(p) && p > 0 ? p : 0.0;
    }

    /**
     * The radius target of a new cell (item 1): {@code 500 + 1,500·clamp((CAPE − 300)/2,500, 0, 1)·sqrt(unit(seed, RADIUS,
     * 0, id))}. A non-finite CAPE counts as 0, so the target is the birth radius. Package-private so a newborn's target
     * is known before its gap test (T29e).
     */
    static double radiusTarget(long seed, long id, double cape) {
        double capeShare = AtmosMath.clamp((fin(cape, 0) - R_TARGET_CAPE0) / R_TARGET_CAPE_SPAN, 0, 1);
        return R_BIRTH + R_TARGET_SPAN * capeShare * StrictMath.sqrt(AtmosMath.unit(seed, AtmosMath.RADIUS, 0, id));
    }

    /**
     * A new cell of item 1 at a point (also the constructor for commanded cells, T18): radius 500, the radius target
     * from the CAPE and a hashed root, a hashed life in [9,600, 24,000) ticks, a hashed lobe phase, updraft 1 m/s, no
     * water, SNOW_SQUALL below 1 °C surface air else SHOWER, stage TOWERING, moving at {@code (vx, vz)}. Its heights are
     * set by the first sub-step that advances it; until then they are the ground of sea level (finite).
     */
    public static ConvectiveCell newCell(long seed, long id, double x, double z, double cape, double ts, double vx,
                                         double vz) {
        ConvectiveCell c = new ConvectiveCell();
        c.id = id;
        c.x = x;
        c.z = z;
        c.vx = fin(vx, 0);
        c.vz = fin(vz, 0);
        c.r = R_BIRTH;
        c.rTarget = radiusTarget(seed, id, cape);
        c.life = LIFE_MIN + (long) Math.floor((LIFE_MAX - LIFE_MIN) * AtmosMath.unit(seed, AtmosMath.LIFE, 0, id));
        c.lobePhase = 2.0 * StrictMath.PI * AtmosMath.unit(seed, AtmosMath.LOBE, 0, id);
        c.w = W_BIRTH;
        c.kind = fin(ts, 15) < 1 ? ConvectiveCell.Kind.SNOW_SQUALL : ConvectiveCell.Kind.SHOWER;
        c.stage = ConvectiveCell.Stage.TOWERING;
        c.baseY = CloudGeometry.SEA_Y;
        c.topY = CloudGeometry.SEA_Y;
        c.elY = CloudGeometry.SEA_Y;
        return c;
    }

    /**
     * Births of sub-step 0 (item 1): candidates in index order by the hashed draw against {@code λ·area·span/100},
     * sorted by {@code (−λ, index)}, then placed in that order at the best of three hashed points until the cap; a birth
     * within the gap of an existing core is skipped. Package-private so the tests can call it alone.
     */
    static void births(Ctx ctx) {
        Env env = ctx.env;
        AtmosTopology topo = env.topo;
        AtmosGrid grid = env.grid;
        int n = env.count;
        double areaKm2 = grid.areaKm2();
        double spanFactor = ctx.span / (double) AtmosState.STEP_TICKS;
        // The draw is keyed by step and cell. Even a completely covered cell can receive at most
        // 1 + RING_BOOST_GAIN. Keep the original multiplication order, including at the strict cut.
        BitSet possible = new BitSet(n);
        for (int i = 0; i < n; i++) {
            double base = birthPropensity(env.cape[i], env.w[i], env.wh[i], env.wcin[i], env.rh[i], 0,
                    ctx.params.lambda0());
            if (base > 0 && AtmosMath.unit(ctx.seed, AtmosMath.CELL, ctx.step, i)
                    < base * (1.0 + RING_BOOST_GAIN) * areaKm2 * spanFactor) possible.set(i);
        }
        if (possible.isEmpty()) {
            ctx.state.sortById();
            return;
        }
        double[] boost = ringBoost(ctx, possible);
        List<double[]> cands = new ArrayList<>();
        for (int i = possible.nextSetBit(0); i >= 0; i = possible.nextSetBit(i + 1)) {
            double lam = birthPropensity(env.cape[i], env.w[i], env.wh[i], env.wcin[i], env.rh[i], boost[i],
                    ctx.params.lambda0());
            if (!(lam > 0)) continue;
            if (AtmosMath.unit(ctx.seed, AtmosMath.CELL, ctx.step, i) < lam * areaKm2 * spanFactor) {
                cands.add(new double[] {lam, i});
            }
        }
        ctx.report.candidates += cands.size();
        double frontLevel = cands.isEmpty() ? 0 : percentile(env.front, FRONT_PERCENTILE);
        cands.sort((a, b) -> {
            int byLam = Double.compare(b[0], a[0]);
            return byLam != 0 ? byLam : Double.compare(a[1], b[1]);
        });

        for (double[] cand : cands) {
            int i = (int) cand[1];
            if (liveCount(ctx.state) >= ctx.params.cap()) {
                ctx.report.refusedAtCap++;
                continue;
            }
            double gx = grid.x(i), gz = grid.z(i);
            double bestX = 0, bestZ = 0, bestScore = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < BIRTH_POINTS; j++) {
                double ux = AtmosMath.unit(ctx.seed, AtmosMath.CAND, ctx.step, 2L * (BIRTH_POINTS * (long) i + j));
                double uz = AtmosMath.unit(ctx.seed, AtmosMath.CAND, ctx.step, 2L * (BIRTH_POINTS * (long) i + j) + 1);
                double px = topo.blockX(gx - 0.5 + ux), pz = topo.blockZ(gz - 0.5 + uz);
                double score = birthScore(ctx, px, pz);
                if (score > bestScore) {
                    bestScore = score;
                    bestX = px;
                    bestZ = pz;
                }
            }
            boolean organised = organised(ctx, i, bestX, bestZ, frontLevel);
            double gap = organised ? GAP_ORGANISED : GAP;
            // T29e: the newborn's target radius is known before the gap test, so the gap is measured between the
            // radii the two cells will grow to, not the birth radius.
            long id = AtmosMath.mixId(ctx.seed, ID, ctx.step, i);
            Stencil st = ctx.stencil(bestX, bestZ);
            double cape = st.of(env.cape);
            double rTarget = radiusTarget(ctx.seed, id, cape);
            if (blockedByCore(ctx, bestX, bestZ, rTarget, gap)) {
                ctx.report.gapSkipped++;
                continue;
            }
            if (hasId(ctx.state, id)) continue;
            ConvectiveCell c = newCell(ctx.seed, id, bestX, bestZ, cape, st.of(ctx.state.ts),
                    st.of(env.steerX), st.of(env.steerZ));
            c.birthStep = ctx.step;
            ctx.state.cells.add(c);
            ctx.report.births++;
        }
        ctx.state.sortById();
    }

    /**
     * Whether a birth at a point of atmos cell {@code i} is organised, so the short gap {@link #GAP_ORGANISED} applies
     * (item 1, T29e). A live gust ring within {@link #RING_NEAR} of the point counts on its own. A front (the cell's
     * frontal diagnostic above {@code frontLevel}) counts only while a live synoptic LOW lies within two core radii of the
     * point ({@link #nearLiveLow}): with no system alive there is no organised birth from a front. No new constants.
     */
    static boolean organised(Ctx ctx, int i, double px, double pz, double frontLevel) {
        if (ringProximity(ctx, px, pz) > 0) return true;
        return ctx.env.front[i] > frontLevel && ctx.env.front[i] > 0 && nearLiveLow(ctx, px, pz);
    }

    /**
     * True when a live synoptic LOW lies within {@code 2·Rm} of the point, {@code Rm} being the system's core radius
     * (T29e). The state holds only live systems ({@link AtmosSystems} removes a system at the end of its life), and a
     * HIGH never organises a front. A system with a non-finite centre or radius does not count.
     */
    static boolean nearLiveLow(Ctx ctx, double px, double pz) {
        for (SynopticSystem s : ctx.state.systems) {
            if (s == null || s.sign != SynopticSystem.Sign.LOW) continue;
            if (!(Double.isFinite(s.x) && Double.isFinite(s.z) && Double.isFinite(s.coreRadius)
                    && s.coreRadius > 0)) continue;
            double[] sep = ctx.env.topo.separation(s.x, s.z, px, pz);
            if (StrictMath.hypot(sep[0], sep[1]) <= 2.0 * s.coreRadius) return true;
        }
        return false;
    }

    /** {@code 1 + 0.5·upslope + 0.5·ringProximity + 0.3·(s_m − 1)} at a point (item 1). */
    private static double birthScore(Ctx ctx, double px, double pz) {
        Env env = ctx.env;
        Stencil st = ctx.stencil(px, pz);
        double upslope = Math.max(0, st.of(env.lowX) * st.of(env.gradX) + st.of(env.lowZ) * st.of(env.gradZ));
        double s = 1 + SCORE_UPSLOPE * fin(upslope, 0) + SCORE_RING * ringProximity(ctx, px, pz)
                + SCORE_DOWNSCALE * (downscale(env, px, pz) - 1);
        return fin(s, 0);
    }

    /** The rain downscale factor {@code s_m} of the model cell under a point (1 without statics). */
    private static double downscale(Env env, double px, double pz) {
        AtmosStatics st = env.statics;
        if (st == null) return 1.0;
        AtmosGrid g = env.grid;
        int res = g.modelResolution();
        double width = g.side() / (double) res;
        double[] p = env.topo.wrap(px, pz);
        int mx = (int) AtmosMath.clamp(Math.floor((p[0] + g.side() / 2.0) / width), 0, res - 1);
        int mz = (int) AtmosMath.clamp(Math.floor((p[1] + g.side() / 2.0) / width), 0, res - 1);
        return fin(st.sDown(mz * res + mx), 1.0);
    }

    /**
     * The organisation term of item 1 per atmos cell: the fraction of the cell's area within 300 blocks of a live gust
     * ring (the annulus {@code |d − ro| ≤ 300} round each ring centre), summed over rings and clamped to [0, 1].
     * Only the requested cells are evaluated. Other entries stay zero.
     */
    static double[] ringBoost(Ctx ctx, BitSet possible) {
        Env env = ctx.env;
        AtmosGrid g = env.grid;
        double half = g.cellWidth() / 2, area = g.areaBlocks2();
        double[] out = new double[env.count];
        for (ConvectiveCell c : ctx.state.cells) {
            if (!liveRing(c)) continue;
            AtmosMath.Vec2 centre = GustRing.centre(c);
            double outer = c.ro + RING_NEAR, inner = Math.max(0, c.ro - RING_NEAR);
            for (int i : AtmosWind.candidates(env.topo, centre.x(), centre.z(), outer + half * 1.5)) {
                if (!possible.get(i)) continue;
                double[] sep = env.topo.separation(centre.x(), centre.z(), env.topo.blockX(g.x(i)),
                        env.topo.blockZ(g.z(i)));
                double x0 = sep[0] - half, x1 = sep[0] + half, z0 = sep[1] - half, z1 = sep[1] + half;
                double a = discRectArea(outer, x0, x1, z0, z1) - discRectArea(inner, x0, x1, z0, z1);
                out[i] += Math.max(0, a) / area;
            }
        }
        for (int i = possible.nextSetBit(0); i >= 0; i = possible.nextSetBit(i + 1))
            out[i] = AtmosMath.clamp(out[i], 0, 1);
        return out;
    }

    /** {@code max over live rings of clamp(1 − |d − ro| / 300, 0, 1)}: 1 on a ring, 0 beyond 300 blocks of every ring. */
    static double ringProximity(Ctx ctx, double px, double pz) {
        double best = 0;
        for (ConvectiveCell c : ctx.state.cells) {
            if (!liveRing(c)) continue;
            AtmosMath.Vec2 centre = GustRing.centre(c);
            double[] sep = ctx.env.topo.separation(centre.x(), centre.z(), px, pz);
            double d = StrictMath.hypot(sep[0], sep[1]);
            best = Math.max(best, AtmosMath.clamp(1 - Math.abs(d - c.ro) / RING_NEAR, 0, 1));
        }
        return best;
    }

    /**
     * True when an existing core lies within {@code rNew + max(r_j, rTarget_j) + gap} of the point, where {@code rNew} is
     * the newborn's target radius (T29e: the gap is measured between the radii both cells will reach, so two cells born
     * at the minimum gap never overlap once they have grown). MERGED cells and remnants are not cores.
     */
    static boolean blockedByCore(Ctx ctx, double px, double pz, double rNew, double gap) {
        for (ConvectiveCell c : ctx.state.cells) {
            if (c == null || c.stage == ConvectiveCell.Stage.MERGED || isRemnant(c) || !finiteCell(c)) continue;
            double[] sep = ctx.env.topo.separation(c.x, c.z, px, pz);
            if (StrictMath.hypot(sep[0], sep[1]) < rNew + Math.max(c.r, c.rTarget) + gap) return true;
        }
        return false;
    }

    /** A live cell's ring (a remnant's fading ring organises nothing: before T29a it had gone with its cell). */
    private static boolean liveRing(ConvectiveCell c) {
        return c != null && c.stage != ConvectiveCell.Stage.MERGED && !isRemnant(c) && c.ro > 0 && c.ringStrength > 0
                && Double.isFinite(c.ro) && Double.isFinite(c.ringStrength)
                && (c.stage == ConvectiveCell.Stage.MATURE || c.stage == ConvectiveCell.Stage.DISSIPATING);
    }

    // ---- items 2 to 19 for one cell and one sub-step --------------------------------------------------------------

    private static void advance(Ctx ctx, ConvectiveCell c, int s, long ticks) {
        Env env = ctx.env;
        AtmosState state = ctx.state;
        if (c.life <= 0) {
            c.life = LIFE_MIN;
            ctx.report.clamped++;
        }

        // Environment at the cell, the storm-relative wind and the inflow point (items 5, 17, 19).
        Stencil at = ctx.stencil(c.x, c.z);
        double lowX = at.of(env.lowX), lowZ = at.of(env.lowZ);
        double steerX = at.of(env.steerX), steerZ = at.of(env.steerZ);
        double relX = lowX - c.vx, relZ = lowZ - c.vz;
        double[] in = inflowPoint(c, relX, relZ);
        Stencil inSt = ctx.stencil(in[0], in[1]);
        boolean starving = rhAt(state, inSt) < STARVE_RH || fin(inSt.of(env.cape), 0) < STARVE_CAPE;

        // Item 2: age and stage. Item 17: a starving cell ages twice as fast. A dead cell's age stops at its life (T29a:
        // a remnant keeps a = 1, the last age fraction a frame can carry). Item 4's slow lobe rotation turns with the age
        // as it is lived, so the SUPERCELL rescale below does not turn the stamp's shape (T29a).
        long aged = starving ? 2 * ticks : ticks;
        c.lobePhase = turn(c.lobePhase + LOBE_ROTATION * aged);
        c.age = Math.min(c.age + aged, Math.max(c.age, c.life));
        double a = (double) c.age / (double) c.life;
        c.stage = stageOf(a);
        boolean remnant = isRemnant(c);
        // T29e2: a dead cell (a = 1, raining out or a remnant) takes no commanded hold, so its updraft relaxes like any dead
        // cell's (item 3). Before, the hold ended only at the remnant transition, and hail and lightning dropped in one step.
        boolean dead = c.age >= c.life;

        // Item 3: updraft toward 0.5·sqrt(2·CAPE)·stage(a).
        double capeEnv = Math.max(0, fin(at.of(env.cape), 0));
        double wStar = 0.5 * StrictMath.sqrt(2 * capeEnv) * stageFactor(a);
        c.w += (wStar - c.w) * Math.min(1.0, ticks / UPDRAFT_TICKS);
        c.w = clampCounted(c.w, 0, W_GUARD, ctx);
        // A dead cell takes no commanded hold (T29a, T29e2): a rained-out cell neither flashes nor hails from a clear sky.
        Hold hold = dead || env.holds.isEmpty() ? null : env.holds.get(c.id);
        if (hold != null) c.w = heldUpdraft(hold, c.w, state, at);

        // Item 4: radius toward its target. A dry remnant's target is zero: its cloud shrinks with the same time scale
        // until nothing is left (T29a).
        c.rTarget = clampCounted(c.rTarget, R_MIN, R_MAX, ctx);
        if (remnant) {
            c.r -= c.r * Math.min(1.0, ticks / RADIUS_TICKS);
            if (!(c.r >= 0)) c.r = 0;
            // The frame carries r in whole blocks and the sampler skips a record at r = 0, ring and all: while the ring
            // is still a gust front the cloud keeps one block, so the ring fades with its own time constant instead of
            // vanishing in a tick (T29a).
            if (c.ringStrength > RING_GONE) c.r = Math.max(c.r, R_GONE);
        } else {
            c.r += (c.rTarget - c.r) * Math.min(1.0, ticks / RADIUS_TICKS);
            c.r = clampCounted(c.r, R_MIN, R_MAX, ctx);
        }

        // Item 10: kinds may upgrade, never downgrade. THUNDER is decided with the flash rate below, from the heights of
        // this sub-step (one predicate, T29a).
        double shearX = steerX - lowX, shearZ = steerZ - lowZ;
        double shear = fin(StrictMath.hypot(shearX, shearZ), 0);
        boolean upgradeKind = c.kind == ConvectiveCell.Kind.SHOWER || c.kind == ConvectiveCell.Kind.THUNDER
                || c.kind == ConvectiveCell.Kind.COMMANDED;
        if (upgradeKind) {
            ctx.report.countUpgradeFail(fin(at.of(env.land), 0) >= 0.5, c.w >= SUPERCELL_W, capeEnv > SUPERCELL_CAPE,
                    shear > SUPERCELL_SHEAR);
        }
        if (upgradeKind && c.w >= SUPERCELL_W && capeEnv > SUPERCELL_CAPE && shear > SUPERCELL_SHEAR) {
            c.kind = ConvectiveCell.Kind.SUPERCELL;
            // Life × 2.5 once; the age scales with it so the stage does not jump back (see the class note).
            c.life = Math.round(c.life * SUPERCELL_LIFE);
            c.age = Math.round(c.age * SUPERCELL_LIFE);
            a = (double) c.age / (double) c.life;
            c.stage = stageOf(a);
            ctx.report.upgrades++;
        }

        // Items 5 and 7: inflow while towering or mature, 15% of it to the anvil downshear.
        if (c.stage == ConvectiveCell.Stage.TOWERING || c.stage == ConvectiveCell.Stage.MATURE) {
            inflow(ctx, c, ticks, relX, relZ, shearX, shearZ);
        }

        // Item 6: rain from a = 0.15, virga under the core, the cold pool, the stamp; item 8's Ta feedback.
        if (a >= RAIN_START && c.water > 0) rain(ctx, c, s, ticks);
        c.cpool -= c.cpool * Math.min(1.0, ticks / CPOOL_TICKS);
        if (!(c.cpool >= 0)) c.cpool = 0;

        // Item 9: motion with the steering wind plus propagation, soft-clamped speed.
        motion(ctx, c, steerX, steerZ, shearX, shearZ, at, ticks, dead);
        double seconds = ticks / TICKS_PER_SECOND;
        double[] p = env.topo.wrap(c.x + c.vx * seconds * env.motionScale, c.z + c.vz * seconds * env.motionScale);
        c.x = p[0];
        c.z = p[1];
        if (!env.topo.inHalo(c.x, c.z)) {
            ctx.remove(c, true);
            return;
        }

        // Item 11: the gust ring from the start of MATURE; item 8's Ts feedback behind it (not from a dry remnant, which
        // changes nothing in the grid). T29a: the live ring ramps in from zero as it spreads; a dead cell's ring fades
        // with τ 7,200 ticks; the radius never shrinks (its cap 3r + 4,000 would follow a remnant's shrinking cloud).
        if (c.stage == ConvectiveCell.Stage.MATURE || c.stage == ConvectiveCell.Stage.DISSIPATING) {
            double coolN = GustRing.coolN(c.cpool);
            double ro = Math.max(0, c.ro);
            c.ro = Math.max(ro, Math.min(GustRing.maxRadius(c.r), ro + GustRing.growth(coolN) * seconds));
            if (a < 1) {
                c.ringStrength = GustRing.strength(coolN) * GustRing.rampIn(c.ro);
            } else {
                c.ringStrength -= c.ringStrength * Math.min(1.0, ticks / RING_DECAY_TICKS);
            }
            if (!remnant) coolSurface(ctx, c, ticks);
        }
        if (hold != null) holdRing(hold, c);

        // Item 12: daughters on the ring's downwind-right arc (drawn now, placed after the sub-step).
        Stencil here = ctx.stencil(c.x, c.z);
        if (liveRing(c) && c.generation < GustRing.MAX_GENERATION) {
            double speed = StrictMath.hypot(c.vx, c.vz);
            AtmosMath.Vec2 centre = GustRing.centre(c);
            double ex = centre.x(), ez = centre.z();
            if (speed > 1e-9) {
                ex += c.ro * c.vx / speed;
                ez += c.ro * c.vz / speed;
            }
            double capeAhead = fin(ctx.stencil(ex, ez).of(env.cape), 0);
            double prob = GustRing.daughterProbability(c, capeAhead, shear, ticks);
            long key = ctx.step * SUB_STEPS + s;
            if (prob > 0 && AtmosMath.unit(ctx.seed, AtmosMath.DAUGHTER, key, c.id) < prob) {
                ctx.report.daughterDraws++;
                AtmosMath.Vec2 pt = GustRing.daughterPoint(c, fin(here.of(env.north), 0),
                        AtmosMath.mixId(ctx.seed, DAUGHTER_POINT, key, c.id));
                ctx.pendingDaughters.add(new Pending(c, pt.x(), pt.z(), s));
            }
        }

        // A held hail updraft is solved again where the hail is computed, so the commanded size is the size delivered.
        if (hold != null) c.w = heldUpdraft(hold, c.w, state, here);

        // Item 19: base from the inflow air's LCL, tower top by stage, equilibrium level and dome.
        heights(ctx, c, a, here);

        // Items 10 and 15 (T29a): one lightning predicate on the cell top of this sub-step, after the move. A SHOWER
        // becomes THUNDER (and stays THUNDER) when w ≥ 10 and its top is electrified (e ≥ 0.5); a flashing kind flashes
        // at 1.5·((w − 10)/5)²·e (soak criterion 14: only a flashing kind flashes). Item 16: hail.
        double e = electrification(fin(here.of(state.ta), 0), c.topY, fin(here.of(env.surfaceY), CloudGeometry.SEA_Y));
        if (c.kind == ConvectiveCell.Kind.SHOWER && thunder(c.w, e)) {
            c.kind = ConvectiveCell.Kind.THUNDER;
            ctx.report.upgrades++;
        }
        c.flashPerMin = flashes(c.kind) ? flashRate(c.w, e) : 0;
        c.hailMm = c.w >= HAIL_W ? hail(c.w, fin(here.of(state.ts), 15), rhAt(state, here)) : 0;

        // Item 17 (T29a): a dead cell rains out (τ 1,500 ticks); at 0.005·Mpeak the rest goes to H and the cell is a dry
        // remnant, removed once its cloud and its ring have faded (R_GONE, RING_GONE), never while it still rains.
        if (a >= 1) {
            if (c.water > 0 && c.water <= REMOVE_WATER * c.peakWater) ctx.dry(c);
            if (isRemnant(c)) {
                c.flashPerMin = 0;
                c.hailMm = 0;
                if (c.r <= R_GONE && c.ringStrength <= RING_GONE) ctx.remove(c, false);
            }
        }
    }

    /** The updraft with a commanded floor (see {@link Hold}); at most {@link #W_GUARD}. */
    private static double heldUpdraft(Hold h, double w, AtmosState state, Stencil at) {
        double floor = Double.isFinite(h.w()) ? Math.max(0, h.w()) : 0;
        if (h.hailMm() > 0 && Double.isFinite(h.hailMm())) {
            floor = Math.max(floor, Perturbations.solveHailUpdraft(h.hailMm(), fin(at.of(state.ts), 15), rhAt(state, at)));
        }
        return Math.min(W_GUARD, Math.max(w, floor));
    }

    /** The gust ring with a commanded floor (see {@link Hold}). */
    private static void holdRing(Hold h, ConvectiveCell c) {
        if (h.ringStrength() > 0 && Double.isFinite(h.ringStrength())) {
            c.ringStrength = Math.max(c.ringStrength, h.ringStrength());
        }
        if (h.ringRadius() > 0 && Double.isFinite(h.ringRadius())) c.ro = Math.max(c.ro, h.ringRadius());
    }

    /** Stage of an age fraction (item 2). */
    static ConvectiveCell.Stage stageOf(double a) {
        if (a < TOWERING_END) return ConvectiveCell.Stage.TOWERING;
        if (a < MATURE_END) return ConvectiveCell.Stage.MATURE;
        return ConvectiveCell.Stage.DISSIPATING;
    }

    /** {@code smooth(a/0.2)} towering, 1 mature, {@code 1 − smooth((a − 0.6)/0.4)} dissipating (item 3). */
    static double stageFactor(double a) {
        if (a < TOWERING_END) return AtmosMath.smooth(a / TOWERING_END);
        if (a < MATURE_END) return 1.0;
        return 1.0 - AtmosMath.smooth((a - MATURE_END) / (1.0 - MATURE_END));
    }

    /**
     * Whether a cell of this kind may flash at all: THUNDER, SUPERCELL, SNOW_SQUALL or COMMANDED (item 15, soak criterion 14).
     * A COMMANDED cell is a commanded storm ({@code /weather storm}, vanilla {@code /weather thunder}); it still flashes only
     * where {@link #flashRate} allows (w above 10 m/s and an electrified top, {@link #electrification}). A haboob's
     * COMMANDED cell is born with w = 0 and stays dark unless the environment lifts it that high.
     */
    public static boolean flashes(ConvectiveCell.Kind kind) {
        return kind == ConvectiveCell.Kind.THUNDER || kind == ConvectiveCell.Kind.SUPERCELL
                || kind == ConvectiveCell.Kind.SNOW_SQUALL || kind == ConvectiveCell.Kind.COMMANDED;
    }

    /**
     * The cell-top temperature of the lightning predicate (T29a), °C: {@code Ttop = Ta − 0.09·(topY − (h̄c + 217))}, with
     * {@code Ta} the air aloft at the cell, {@code topY} its tower top and {@code h̄c} the mean surface under it.
     */
    public static double cellTopTemperature(double ta, double topY, double surfaceY) {
        return ta - TOP_LAPSE * (topY - (surfaceY + TA_LEVEL));
    }

    /**
     * Electrification of a cell top (T29a), 0 to 1: {@code smooth((−10 − Ttop)/10)} with {@code Ttop} from
     * {@link #cellTopTemperature}. 0 for a top at −10 °C or warmer, 0.5 at −15 °C, 1 at −20 °C or colder; continuous in
     * every input, so the 0.4 °C per mm warming of item 8 changes the flash rate smoothly. A NaN input gives 0.
     */
    public static double electrification(double ta, double topY, double surfaceY) {
        double t = cellTopTemperature(ta, topY, surfaceY);
        if (Double.isNaN(t)) return 0;
        return AtmosMath.smooth((ELECTRIFY_T0 - t) / ELECTRIFY_SPAN);
    }

    /** The THUNDER upgrade of item 10 (T29a): {@code w ≥ 10} m/s and an electrified top, {@code e ≥ 0.5}. */
    public static boolean thunder(double w, double electrification) {
        return w >= THUNDER_W && electrification >= THUNDER_E;
    }

    /**
     * Flash rate per minute of item 15 (T29a): {@code 1.5·((w − 10)/5)²·e} above 10 m/s, cap 30, with {@code e} the
     * {@link #electrification} of the cell top (clamped to [0, 1]). Zero at or below 10 m/s and without electrification.
     */
    public static double flashRate(double w, double electrification) {
        if (!(w > FLASH_W0) || !(electrification > 0)) return 0;
        double x = (w - FLASH_W0) / FLASH_W_SCALE;
        return Math.min(FLASH_CAP, FLASH_GAIN * x * x * Math.min(1.0, electrification));
    }

    /** Hail of item 16 through {@link WeatherEventClassifier#hailDiameterMm}, with its inputs made valid first. */
    static double hail(double w, double ts, double rh) {
        double ww = AtmosMath.clamp(w, 0, W_GUARD);
        double t = Double.isFinite(ts) ? AtmosMath.clamp(ts, -100, 100) : 15;
        return WeatherEventClassifier.hailDiameterMm(ww, t, AtmosMath.clamp(rh, 0, 1));
    }

    /** The inflow point {@code pos − 1.5·r·v̂_rel} (upstream in the storm-relative wind; the cell itself in calm). */
    private static double[] inflowPoint(ConvectiveCell c, double relX, double relZ) {
        double m = StrictMath.hypot(relX, relZ);
        if (!(m > 1e-9) || !Double.isFinite(m)) return new double[] {c.x, c.z};
        double k = INFLOW_POINT * c.r / m;
        return new double[] {c.x - k * relX, c.z - k * relZ};
    }

    /**
     * Item 5: draw vapour from every atmos cell overlapping the disc of radius 2r, weighted toward the upstream side,
     * {@code ΔM_j = min(0.4·Q_j·a_j, (1 + 0.5 cos θ)(w/10)·max(0, Q_j − 0.6·Qs_j)·a_j·sub/3,000)}; item 7: 15% of the
     * draw goes to {@code H} of the atmos cell 1.5·r downshear. Exact: the amounts are the stored float changes.
     */
    private static void inflow(Ctx ctx, ConvectiveCell c, long ticks, double relX, double relZ, double shearX,
                               double shearZ) {
        Env env = ctx.env;
        AtmosState state = ctx.state;
        AtmosGrid g = env.grid;
        double half = g.cellWidth() / 2, area = g.areaBlocks2();
        double disc = INFLOW_DISC * c.r;
        double rel = StrictMath.hypot(relX, relZ);
        double rate = (c.w / INFLOW_W_REF) * ticks / INFLOW_TICKS;
        double drawn = 0;
        if (rate > 0) {
            for (int j : AtmosWind.candidates(env.topo, c.x, c.z, disc + half * 1.5)) {
                double[] sep = env.topo.separation(c.x, c.z, env.topo.blockX(g.x(j)), env.topo.blockZ(g.z(j)));
                double aj = discRectArea(disc, sep[0] - half, sep[0] + half, sep[1] - half, sep[1] + half);
                if (!(aj > 0)) continue;
                float qOld = state.q[j];
                if (!(qOld > 0) || !Float.isFinite(qOld)) continue;
                double d = StrictMath.hypot(sep[0], sep[1]);
                double cos = (d > 1e-9 && rel > 1e-9) ? -(sep[0] * relX + sep[1] * relZ) / (d * rel) : 0;
                double weight = 1 + INFLOW_ALIGN * cos;
                double qs = AtmosMath.qs(state.ts[j]);
                double want = Math.min(INFLOW_CAP * qOld * aj,
                        weight * rate * Math.max(0, qOld - INFLOW_RH * qs) * aj);
                if (!(want > 0)) continue;
                float qNew = (float) Math.max(0, qOld - want / area);
                double got = ((double) qOld - (double) qNew) * area;
                state.q[j] = qNew;
                drawn += got;
                AtmosColumn.tapInflow(j, got); // T29d: diagnostic only (the per-cell budget tap); changes no result
            }
        }
        if (!(drawn > 0)) return;
        ctx.budget.add(WaterBudget.Term.CELL_INFLOW, drawn);
        ctx.report.inflow += drawn;

        // Anvil: 15% to H downshear (along the motion without shear).
        double sx = shearX, sz = shearZ, sm = StrictMath.hypot(sx, sz);
        if (!(sm > 1e-9)) {
            sx = c.vx;
            sz = c.vz;
            sm = StrictMath.hypot(sx, sz);
        }
        double tx = c.x, tz = c.z;
        if (sm > 1e-9) {
            tx += ANVIL_REACH * c.r * sx / sm;
            tz += ANVIL_REACH * c.r * sz / sm;
        }
        double anvilWant = ANVIL_SHARE * drawn;
        int target = ctx.cellAt(tx, tz);
        double anvil;
        if (target >= 0 && Float.isFinite(state.h[target])) {
            float hOld = state.h[target];
            float hNew = (float) (hOld + anvilWant / area);
            anvil = ((double) hNew - (double) hOld) * area;
            state.h[target] = hNew;
            ctx.budget.add(WaterBudget.Term.CELL_ANVIL, anvil);
            ctx.report.anvil += anvil;
        } else {
            anvil = anvilWant;
            ctx.outflow(anvilWant);
        }
        c.water += drawn - anvil;
        if (c.water > c.peakWater) c.peakWater = c.water;
    }

    /** WX-4: smallest core rate (mm/tick, about 1 mm/h) at which a cell rains; below it the water waits (no trace deposits). */
    public static final double MIN_CORE_RATE = 1.5e-5;

    /**
     * Item 6: {@code P = M·(1 − exp(−sub/τR))}; virga {@code 0.3·(1 − RH)²} of it returns to {@code Q} under the core and
     * feeds the cold pool by 0.5 °C per mm over the core area; the rest becomes this sub-step's stamp. Item 8: the
     * upper air warms 0.4 °C per mm of the stamp, spread over the atmos cells under the shaft by overlap area.
     * WX-4c: a cell past its life whose core rate is under {@link #MIN_CORE_RATE} will not rain again (its water only
     * shrinks by raining), so its water goes to {@code H} by the dry path as at {@link #REMOVE_WATER}; before, such a cell
     * kept its water and stayed a live, rain-less cell for ever.
     */
    private static void rain(Ctx ctx, ConvectiveCell c, int s, long ticks) {
        Env env = ctx.env;
        AtmosState state = ctx.state;
        AtmosGrid g = env.grid;
        double area = g.areaBlocks2();
        double tau = rainTicks(c.age, c.life);
        // Release the stored water progressively as the tower reaches maturity. The age
        // fraction survives a supercell upgrade. Water awaiting release stays in the cell.
        double onset = AtmosMath.smooth(((double) c.age / c.life - RAIN_START) / (TOWERING_END - RAIN_START));
        double p = c.water * (1 - StrictMath.exp(-ticks * onset / tau));
        if (!(p > 0)) return;
        if (p / (CellShape.A_EFF_FACTOR * c.r * c.r * Math.max(1L, ticks)) < MIN_CORE_RATE) {
            if (c.life > 0 && c.age >= c.life) ctx.dry(c);
            return;
        }
        c.water -= p;

        double speed = StrictMath.hypot(c.vx, c.vz);
        double ux = speed > 1e-9 ? c.vx / speed : 1.0, uz = speed > 1e-9 ? c.vz / speed : 0.0;
        double off = speed > 1e-9 ? CellShape.shaftOffset(c.r) : 0.0;
        double coreX = c.x + off * ux, coreZ = c.z + off * uz;
        Stencil core = ctx.stencil(coreX, coreZ);
        double rhCore = Math.min(1.0, rhAt(state, core));
        double virgaWant = VIRGA_SHARE * (1 - rhCore) * (1 - rhCore) * p;
        int under = ctx.cellAt(coreX, coreZ);
        double virga = 0, ground;
        if (virgaWant > 0 && under >= 0 && Float.isFinite(state.q[under])) {
            float qOld = state.q[under];
            float qNew = (float) (qOld + virgaWant / area);
            virga = ((double) qNew - (double) qOld) * area;
            state.q[under] = qNew;
            ground = p - virga;
        } else {
            if (virgaWant > 0) ctx.outflow(virgaWant);
            ground = p - virgaWant;
        }
        double aEff = CellShape.A_EFF_FACTOR * c.r * c.r;
        c.cpool = Math.min(CPOOL_MAX, c.cpool + CPOOL_PER_MM * virgaWant / aEff);
        ctx.budget.add(WaterBudget.Term.CELL_VIRGA, virga);
        ctx.report.virga += virga;

        if (ground > 0) {
            // φ = lobePhase: the slow rotation 0.0005·age is integrated into it as the age is lived (T29a).
            double phi = c.lobePhase;
            ctx.stamps.add(new PrecipStamp(c.id, s, c.x, c.z, c.r, phi, speed > 1e-9 ? c.vx : 1.0,
                    speed > 1e-9 ? c.vz : 0.0, ground));
            ctx.report.stamps++;
            ctx.budget.add(WaterBudget.Term.CELL_DEPOSIT, ground);
            ctx.report.deposits += ground;
            ctx.coreVolume.merge(c.id, ground / aEff, Double::sum);
            warmAloft(ctx, coreX, coreZ, c.r, ground);
        }
    }

    /**
     * The rain time scale τR of item 6 at an age (T29e2). It is {@link #RAIN_TICKS_MATURE} until the cell reaches
     * {@link #MATURE_END} of its life, and {@link #RAIN_TICKS_DISSIPATING} once it has passed {@link #MATURE_END} +
     * {@link #RAIN_BLEND} of its life (a dead cell rains out at that scale). Between the two it blends smoothly, so the rain
     * rate and the warming of the air aloft do not double in one sub-step at the start of dissipation (the tropical flash
     * dip at a = 0.6). Continuous in the age; the endpoints are the old values.
     */
    static double rainTicks(long age, long life) {
        double since = (double) age - MATURE_END * (double) life;
        if (!(since > 0)) return RAIN_TICKS_MATURE;
        double f = AtmosMath.smooth(since / (RAIN_BLEND * (double) life));
        return RAIN_TICKS_MATURE + (RAIN_TICKS_DISSIPATING - RAIN_TICKS_MATURE) * f;
    }

    /**
     * T29e2: the share of a cell's life over which the rain time scale blends from its mature to its dissipating value
     * (see {@link #rainTicks}). 0.05 of a life is 480 to 1,200 ticks. A narrower blend (0.02) leaves a lightning step of
     * more than a tenth of the maximum at a = 0.6 (the tropical probe of T29e2); a wider one (0.1 and up) moves the tail of a
     * starving or dying cell's rain and its gust ring by about a percent. A new knob for the calibration, not a rain
     * frequency.
     */
    public static final double RAIN_BLEND = 0.05;

    /** Item 8: {@code Ta += 0.4 °C} per mm of convective rain, spread over the atmos cells under the shaft disc. */
    private static void warmAloft(Ctx ctx, double cx, double cz, double r, double volume) {
        Env env = ctx.env;
        AtmosGrid g = env.grid;
        double half = g.cellWidth() / 2, area = g.areaBlocks2();
        int[] near = AtmosWind.candidates(env.topo, cx, cz, r + half * 1.5);
        double[] share = new double[near.length];
        double total = 0;
        for (int k = 0; k < near.length; k++) {
            int j = near[k];
            double[] sep = env.topo.separation(cx, cz, env.topo.blockX(g.x(j)), env.topo.blockZ(g.z(j)));
            share[k] = discRectArea(r, sep[0] - half, sep[0] + half, sep[1] - half, sep[1] + half);
            total += share[k];
        }
        if (!(total > 0)) return;
        for (int k = 0; k < near.length; k++) {
            if (!(share[k] > 0)) continue;
            int j = near[k];
            double depth = volume * (share[k] / total) / area;
            ctx.state.ta[j] = (float) (ctx.state.ta[j] + TA_PER_MM * depth);
        }
    }

    /** Item 8: {@code Ts −= cpool·exp(−(d/ro)²)·sub/600} round the ring centre (within 3·ro). */
    private static void coolSurface(Ctx ctx, ConvectiveCell c, long ticks) {
        if (!(c.ro > 0) || !(c.cpool > 0)) return;
        Env env = ctx.env;
        AtmosGrid g = env.grid;
        AtmosMath.Vec2 centre = GustRing.centre(c);
        double reach = TS_COOL_REACH * c.ro;
        double k = c.cpool * ticks / TS_COOL_TICKS;
        for (int j : AtmosWind.candidates(env.topo, centre.x(), centre.z(), reach)) {
            double[] sep = env.topo.separation(centre.x(), centre.z(), env.topo.blockX(g.x(j)), env.topo.blockZ(g.z(j)));
            double d = StrictMath.hypot(sep[0], sep[1]);
            if (!(d <= reach)) continue;
            double q = d / c.ro;
            ctx.state.ts[j] = (float) (ctx.state.ts[j] - k * StrictMath.exp(-q * q));
        }
    }

    /**
     * Item 9: the steering wind at the cell, plus 1.5 m/s toward the strongest {@code CAPE·Q} gradient for multicells
     * (generation 1 or more, or a live daughter), or for a supercell {@code 7.5·sgn(north)·CW(ŝ)} to the right of the
     * shear (left movers mirror); the speed soft-clamped to [2, 18] m/s ({@link #softSpeed}).
     */
    private static void motion(Ctx ctx, ConvectiveCell c, double steerX, double steerZ, double shearX, double shearZ,
                               Stencil at, long ticks, boolean dead) {
        Env env = ctx.env;
        double vx = fin(steerX, 0), vz = fin(steerZ, 0);
        // T29e2: a dead cell has no updraft to deviate or to propagate. Its deviation and propagation followed the shear and
        // the CAPE gradient, so a dry remnant's heading turned back and forth every step; it drifts with the steering wind
        // alone, and its velocity relaxes to that with RADIUS_TICKS (item 4's relaxation time) instead of jumping.
        if (!dead && c.kind == ConvectiveCell.Kind.SUPERCELL) {
            double sm = StrictMath.hypot(shearX, shearZ);
            double north = fin(at.of(env.north), 0);
            double sgn = Math.signum(north) * (isLeftMover(c) ? -1 : 1);
            if (sm > 1e-9 && sgn != 0) {
                AtmosMath.Vec2 right = AtmosMath.cw(shearX / sm, shearZ / sm);
                vx += SUPERCELL_DEVIATION * sgn * right.x();
                vz += SUPERCELL_DEVIATION * sgn * right.z();
            }
        } else if (!dead && (c.generation >= 1 || ctx.liveParents.contains(c.id))) {
            double h = env.grid.cellWidth() / 2;
            double gx = (capeQ(ctx, c.x + h, c.z) - capeQ(ctx, c.x - h, c.z)) / (2 * h);
            double gz = (capeQ(ctx, c.x, c.z + h) - capeQ(ctx, c.x, c.z - h)) / (2 * h);
            double gm = StrictMath.hypot(gx, gz);
            if (gm > 0 && Double.isFinite(gm)) {
                vx += PROPAGATION * gx / gm;
                vz += PROPAGATION * gz / gm;
            }
        }
        double speed = StrictMath.hypot(vx, vz);
        double target = softSpeed(speed);
        double tvx, tvz;
        if (speed > 1e-9 && Double.isFinite(speed)) {
            tvx = vx * target / speed;
            tvz = vz * target / speed;
        } else {
            double prev = StrictMath.hypot(c.vx, c.vz);
            double dx = prev > 1e-9 ? c.vx / prev : 1.0, dz = prev > 1e-9 ? c.vz / prev : 0.0;
            tvx = dx * target;
            tvz = dz * target;
        }
        // T29e3: in calm steering (|steer| below the soft clamp's low knee, 2 × SPEED_MIN) a live cell's velocity relaxes toward
        // its target with RADIUS_TICKS, as a dead cell's does (T29e2). There the target is the propagation along the CAPE
        // gradient alone, and the gradient can turn between steps: set at once, the heading reversed in one step, the gust
        // ring's centre (0.35 ro ahead along the heading) swept about 2,200 blocks in a frame, and the sampler's gust front
        // rose in 1.9 s (a probe in the merge scenario). Windy cells keep their steering-set velocity. The relaxation keeps
        // every velocity between the old one and the target, so the speed clamp still holds.
        double steerSpeed = StrictMath.hypot(fin(steerX, 0), fin(steerZ, 0));
        boolean calm = !(steerSpeed >= 2 * SPEED_MIN);
        double k = dead || calm ? Math.min(1.0, ticks / RADIUS_TICKS) : 1.0;
        c.vx += (tvx - c.vx) * k;
        c.vz += (tvz - c.vz) * k;
    }

    private static double capeQ(Ctx ctx, double x, double z) {
        Stencil st = ctx.stencil(x, z);
        return fin(st.of(ctx.env.cape), 0) * fin(st.of(ctx.state.q), 0);
    }

    /**
     * The soft speed clamp of item 9: unchanged between 4 and 14 m/s; below 4 it bends to {@code 2 + s²/8} (2 at rest,
     * C1 at 4); above 14 it bends to {@code 14 + 4·tanh((s − 14)/4)} (C1 at 14, at most 18).
     */
    public static double softSpeed(double s) {
        double v = Double.isFinite(s) && s > 0 ? s : 0;
        double lowKnee = 2 * SPEED_MIN;
        double highKnee = SPEED_MAX - 4;
        if (v < lowKnee) return SPEED_MIN + v * v / (4 * SPEED_MIN);
        if (v > highKnee) return highKnee + 4 * StrictMath.tanh((v - highKnee) / 4);
        return v;
    }

    /** Item 19 through {@link CloudGeometry#cellColumn}, at the inflow point after this sub-step's motion. */
    private static void heights(Ctx ctx, ConvectiveCell c, double a, Stencil here) {
        Env env = ctx.env;
        double hc = fin(here.of(env.surfaceY), CloudGeometry.SEA_Y);
        double relX = here.of(env.lowX) - c.vx, relZ = here.of(env.lowZ) - c.vz;
        double[] in = inflowPoint(c, relX, relZ);
        Stencil inSt = ctx.stencil(in[0], in[1]);
        double rhIn = Math.min(1.0, rhAt(ctx.state, inSt));
        double tsIn = fin(inSt.of(ctx.state.ts), 15);
        double lcl = CloudGeometry.lclBlocks(tsIn, rhIn);
        // zEL is at most zTrop ≤ TROP_MAX; the smoothstep inside the tropopause proxy can overshoot TROP_MAX by an ulp
        // when Tday is within rounding of 25 °C (a bilinear Tday is), which the cell column would count as a guard clamp.
        double el = Math.min(CloudGeometry.TROP_MAX,
                CloudGeometry.equilibriumLevel(fin(inSt.of(env.bu), 0), fin(inSt.of(env.tDay), 15)));
        CloudGeometry.CellHeights out = ctx.heights;
        CloudGeometry.cellColumn(hc, lcl, el, c.stage.ordinal(), Math.min(1.0, Math.max(0, a)), c.w, out);
        c.baseY = out.baseY;
        c.topY = out.topY;
        c.elY = out.elY;
        ctx.report.heightsCapped += out.capped;
        ctx.report.heightsClamped += out.clamped;
        ctx.report.heightsGuarded += out.guarded;
    }

    /** Whether the nearest atmos cell of a block position is under {@link Env#birthBlocked}. */
    static boolean birthBlockedAt(Env env, double x, double z) {
        if (env.birthBlocked == null) return false;
        double gx = env.topo.gridX(x), gz = env.topo.gridZ(z);
        if (!Double.isFinite(gx) || !Double.isFinite(gz)) return false;
        int i = env.topo.cellOrMinusOne((int) Math.round(AtmosMath.clamp(gx, -1e9, 1e9)),
                (int) Math.round(AtmosMath.clamp(gz, -1e9, 1e9)));
        return i >= 0 && i < env.birthBlocked.length && env.birthBlocked[i];
    }

    /** Places the sub-step's daughters in parent id order: gap 600, the cap, a new id, generation + 1. */
    static void placeDaughters(Ctx ctx, int s) {
        for (Pending d : ctx.pendingDaughters) {
            ConvectiveCell parent = d.parent;
            if (liveCount(ctx.state) >= ctx.params.cap()) {
                ctx.report.refusedAtCap++;
                continue;
            }
            double[] p = ctx.env.topo.wrap(d.x, d.z);
            if (!ctx.env.topo.inHalo(p[0], p[1])) continue;
            if (birthBlockedAt(ctx.env, p[0], p[1])) {
                ctx.report.daughterBlocked++;
                continue;
            }
            // T29e: the daughter's target radius is known before the gap test (see births).
            long id = AtmosMath.mixId(ctx.seed, ID ^ AtmosMath.DAUGHTER, ctx.step * SUB_STEPS + d.subStep, parent.id);
            Stencil st = ctx.stencil(p[0], p[1]);
            double cape = st.of(ctx.env.cape);
            if (blockedByCore(ctx, p[0], p[1], radiusTarget(ctx.seed, id, cape), GAP_ORGANISED)) {
                ctx.report.daughterGapSkipped++;
                continue;
            }
            if (hasId(ctx.state, id)) continue;
            ConvectiveCell c = newCell(ctx.seed, id, p[0], p[1], cape, st.of(ctx.state.ts),
                    parent.vx, parent.vz);
            c.parentId = parent.id;
            c.generation = parent.generation + 1;
            c.birthStep = ctx.step;
            ctx.state.cells.add(c);
            ctx.report.daughters++;
        }
        ctx.pendingDaughters.clear();
        ctx.state.sortById();
    }

    // ---- geometry -------------------------------------------------------------------------------------------------

    /**
     * Exact area of the intersection of a disc of radius {@code radius} centred at the origin with the rectangle
     * {@code [x0, x1] × [z0, z1]} (blocks²). Zero for a non-positive radius or an empty rectangle.
     */
    public static double discRectArea(double radius, double x0, double x1, double z0, double z1) {
        if (!(radius > 0) || !(x1 > x0) || !(z1 > z0)) return 0;
        double a = (strip(radius, z1, x1) - strip(radius, z1, x0)) - (strip(radius, z0, x1) - strip(radius, z0, x0));
        return a > 0 ? a : 0;
    }

    /** {@code ∫_{−R}^{x} clamp(y, −h(t), h(t)) dt} with {@code h(t) = sqrt(R² − t²)}, {@code x} clamped to [−R, R]. */
    private static double strip(double r, double y, double x) {
        double xc = AtmosMath.clamp(x, -r, r);
        if (y >= r) return halfDisc(r, xc);
        if (y <= -r) return -halfDisc(r, xc);
        double t = StrictMath.sqrt(r * r - y * y);
        double sg = Math.signum(y);
        double left = halfDisc(r, Math.min(xc, -t));
        double mid = y * (AtmosMath.clamp(xc, -t, t) + t);
        double right = xc > t ? halfDisc(r, xc) - halfDisc(r, t) : 0;
        return sg * left + mid + sg * right;
    }

    /** {@code ∫_{−R}^{x} sqrt(R² − t²) dt = (R²·acos(−x/R) + x·sqrt(R² − x²))/2} for {@code x} in [−R, R]. */
    private static double halfDisc(double r, double x) {
        double xc = AtmosMath.clamp(x, -r, r);
        return 0.5 * (r * r * StrictMath.acos(AtmosMath.clamp(-xc / r, -1, 1))
                + xc * StrictMath.sqrt(Math.max(0, r * r - xc * xc)));
    }

    /** The value at {@code fraction} of the sorted finite values (nearest rank below), 0 for an empty array. */
    static double percentile(double[] values, double fraction) {
        double[] v = new double[values.length];
        int n = 0;
        for (double x : values) if (Double.isFinite(x)) v[n++] = x;
        if (n == 0) return 0;
        Arrays.sort(v, 0, n);
        return v[(int) Math.floor(AtmosMath.clamp(fraction, 0, 1) * (n - 1))];
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    /** Cells that hold a place under the cap: present, not MERGED, not a dry remnant (T29a). */
    static int liveCount(AtmosState state) {
        int n = 0;
        for (ConvectiveCell c : state.cells) {
            if (c != null && c.stage != ConvectiveCell.Stage.MERGED && !isRemnant(c)) n++;
        }
        return n;
    }

    private static boolean hasId(AtmosState state, long id) {
        for (ConvectiveCell c : state.cells) if (c != null && c.id == id) return true;
        return false;
    }

    /** RH at a stencil from the live state, bilinear over the corners' {@code Q / Qs(Ts)}, in [0, 100]. */
    private static double rhAt(AtmosState state, Stencil st) {
        double v = st.w00 * AtmosMath.rh(state.q[st.i00], state.ts[st.i00])
                + st.w10 * AtmosMath.rh(state.q[st.i10], state.ts[st.i10])
                + st.w01 * AtmosMath.rh(state.q[st.i01], state.ts[st.i01])
                + st.w11 * AtmosMath.rh(state.q[st.i11], state.ts[st.i11]);
        return fin(v, 0);
    }

    private static boolean finiteCell(ConvectiveCell c) {
        return Double.isFinite(c.x) && Double.isFinite(c.z) && Double.isFinite(c.vx) && Double.isFinite(c.vz)
                && Double.isFinite(c.r) && Double.isFinite(c.rTarget) && Double.isFinite(c.w)
                && Double.isFinite(c.water) && Double.isFinite(c.peakWater) && Double.isFinite(c.ro)
                && Double.isFinite(c.ringStrength) && Double.isFinite(c.cpool) && Double.isFinite(c.lobePhase);
    }

    private static double clampCounted(double v, double lo, double hi, Ctx ctx) {
        if (Double.isNaN(v) || v < lo || v > hi) {
            ctx.report.clamped++;
            return AtmosMath.clamp(v, lo, hi);
        }
        return v;
    }

    private static double fin(double v, double fallback) {
        return Double.isFinite(v) ? v : fallback;
    }

    /** An angle folded into [0, 2π) (the lobe phase; the shape is 2π-periodic in it). A non-finite angle is returned as is. */
    static double turn(double phase) {
        if (!Double.isFinite(phase)) return phase;
        double t = 2.0 * StrictMath.PI;
        double v = phase - t * Math.floor(phase / t);
        return v >= t ? 0.0 : v;
    }

    /** Bilinear corner indices and weights of a block position (BOUNDED: the edge cells extend outward). */
    static final class Stencil {
        int i00, i10, i01, i11;
        double w00, w10, w01, w11;

        double of(double[] f) {
            return w00 * f[i00] + w10 * f[i10] + w01 * f[i01] + w11 * f[i11];
        }

        double of(float[] f) {
            return w00 * f[i00] + w10 * f[i10] + w01 * f[i01] + w11 * f[i11];
        }
    }

    /** A daughter drawn in a sub-step, placed after it. */
    record Pending(ConvectiveCell parent, double x, double z, int subStep) {}

    /** The state of one {@link #step}: inputs, outputs and scratch. Package-private for T13's split and merge. */
    static final class Ctx {
        final AtmosState state;
        final Env env;
        final long seed, step;
        final int span;
        final Params params;
        final WaterBudget budget;
        final List<PrecipStamp> stamps;
        final Report report;
        final Set<Long> liveParents = new HashSet<>();
        final List<Pending> pendingDaughters = new ArrayList<>();
        final Map<Long, Double> coreVolume = new HashMap<>();
        final CloudGeometry.CellHeights heights = new CloudGeometry.CellHeights();
        /** Cells removed at the end of the sub-step, by identity: a bound may remove tens of thousands at once (T29e2). */
        private final Set<ConvectiveCell> removals = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        Ctx(AtmosState state, Env env, long seed, long step, int span, Params params, WaterBudget budget,
            List<PrecipStamp> stamps, Report report) {
            this.state = state;
            this.env = env;
            this.seed = seed;
            this.step = step;
            this.span = span;
            this.params = params;
            this.budget = budget;
            this.stamps = stamps;
            this.report = report;
        }

        /** Corner indices and weights at a block position. */
        Stencil stencil(double x, double z) {
            Stencil s = new Stencil();
            AtmosTopology topo = env.topo;
            int n = env.grid.n();
            double gx = AtmosMath.clamp(topo.gridX(fin(x, 0)), -1e9, 1e9);
            double gz = AtmosMath.clamp(topo.gridZ(fin(z, 0)), -1e9, 1e9);
            double fx0 = Math.floor(gx), fz0 = Math.floor(gz);
            double fx = gx - fx0, fz = gz - fz0;
            int x0 = (int) fx0, z0 = (int) fz0;
            s.i00 = index(topo, n, x0, z0);
            s.i10 = index(topo, n, x0 + 1, z0);
            s.i01 = index(topo, n, x0, z0 + 1);
            s.i11 = index(topo, n, x0 + 1, z0 + 1);
            s.w00 = (1 - fx) * (1 - fz);
            s.w10 = fx * (1 - fz);
            s.w01 = (1 - fx) * fz;
            s.w11 = fx * fz;
            return s;
        }

        private static int index(AtmosTopology topo, int n, int x, int z) {
            if (topo.wrapped()) return topo.cellOrMinusOne(x, z);
            return topo.cellOrMinusOne(Math.max(0, Math.min(n - 1, x)), Math.max(0, Math.min(n - 1, z)));
        }

        /** The atmos cell containing a block position, or −1 off a BOUNDED map. */
        int cellAt(double x, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(z)) return -1;
            double gx = AtmosMath.clamp(env.topo.gridX(x), -1e9, 1e9), gz = AtmosMath.clamp(env.topo.gridZ(z), -1e9, 1e9);
            return env.topo.cellOrMinusOne((int) Math.floor(gx + 0.5), (int) Math.floor(gz + 0.5));
        }

        /** Water that leaves a BOUNDED map: booked as a negative boundary flux. */
        void outflow(double volume) {
            budget.add(WaterBudget.Term.BOUNDARY_FLUX, -volume);
            report.outflow += volume;
        }

        /**
         * Removes a cell at the end of the sub-step. Its water goes to {@code H} of the atmos cell under it (the float
         * rounding booked), or leaves the map when the cell is off it ({@code offMap}, or no atmos cell under it).
         */
        void remove(ConvectiveCell c, boolean offMap) {
            if (!removals.add(c)) return;
            report.removed++;
            if (offMap) report.removedOffMap++;
            remainderToHigh(c, offMap);
        }

        /**
         * A dead cell's last water (at most 0.005·Mpeak) goes to {@code H} under it, booked as at removal; the cell stays as
         * a dry remnant (T29a). Before T29a this happened when the cell was removed.
         */
        void dry(ConvectiveCell c) {
            remainderToHigh(c, false);
        }

        /** Moves a cell's water to {@code H} of the atmos cell under it (the float rounding booked), or off the map. */
        private void remainderToHigh(ConvectiveCell c, boolean offMap) {
            double m = c.water;
            c.water = 0;
            if (!(m > 0) || !Double.isFinite(m)) return;
            int j = offMap ? -1 : cellAt(c.x, c.z);
            if (j < 0 || !Float.isFinite(state.h[j])) {
                outflow(m);
                return;
            }
            double area = env.grid.areaBlocks2();
            float hOld = state.h[j];
            float hNew = (float) (hOld + m / area);
            double added = ((double) hNew - (double) hOld) * area;
            state.h[j] = hNew;
            budget.add(WaterBudget.Term.CELL_REMAINDER, m);
            budget.add(WaterBudget.Term.ROUNDING, added - m);
            report.remainder += m;
            report.rounding += added - m;
        }

        void flushRemovals() {
            if (removals.isEmpty()) return;
            state.cells.removeIf(removals::contains);
            removals.clear();
        }
    }
}
