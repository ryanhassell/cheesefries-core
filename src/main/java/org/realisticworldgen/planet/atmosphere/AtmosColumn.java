package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetModel;

import java.util.Objects;

/**
 * Column physics of one step (ATMOSPHERE-DESIGN 2.3 to 2.6.1, task T10): the water fixer after advection, lift and
 * buoyancy, the sources and sinks of vapour, condensation with deep stratiform rain and warm-rain drizzle, the phase
 * helpers, and the per-cell diagnostics (dew point, condensation level, equilibrium level, tropopause, cloud types and
 * the layer stack of 2.6.1).
 *
 * <p>Three levels of entry point:
 * <ul>
 *   <li>{@link Column}: one atmos column as plain numbers, with {@link #buoyancy}, {@link #sources}, {@link #condense}
 *       and {@link #diagnose}. Everything is {@code double} and nothing is rounded, so a column conserves water exactly:
 *       {@code q + c + h + ground stratiform + ground drizzle} is unchanged by {@link #condense} up to the last bit of
 *       {@code double} arithmetic, and {@link #sources} adds exactly its booked ocean evaporation, ET and nudge.</li>
 *   <li>{@link #advect}: step 3 for the whole grid ({@code Ts}, {@code Q}, {@code A} by {@code V_low}; {@code Ta},
 *       {@code C} by {@code V_steer}; {@code H} by {@code 1.4·V_steer}) through {@link AtmosAdvection}, then the water
 *       fixer for {@code Q}, {@code C} and {@code H} (WRAPPED: one global factor to the pre-advection total; BOUNDED: to
 *       the pre-advection total plus the boundary inflow minus outflow).</li>
 *   <li>{@link #physics}: steps 4 to 6 for the whole grid: the lift {@code w} from convergence, terrain, fronts,
 *       synoptic systems and the subsidence rings of convective cells; then the column functions cell by cell in index
 *       order; the results are stored as {@code float32} and every change is booked in the {@link WaterBudget}.</li>
 * </ul>
 *
 * <p>The controller's multiplier is never read here (2.10): the column physics sets how much condenses, rains
 * and drizzles, the controller only scales deposits in the ledger (T16).
 *
 * <p>Phase-1 scope: perturbation lift (the {@code Σ w_pert} of 2.4, T18) is not added; the soil bucket's rain input
 * ({@link #soilRain}) is a helper the stepper calls with delivered deposits (T16), not part of {@link #physics}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Transcendental calls use
 * {@link StrictMath}. Nothing throws on a numeric value: non-finite state values are replaced by the climatology and
 * counted in {@link Diagnostics#invalid}; ranges are clamped. Only a caller bug (null argument, arrays of the wrong
 * size, a grid that does not match) throws.
 */
public final class AtmosColumn {
    private AtmosColumn() {}

    // ---- constants of 2.4 to 2.6 ----------------------------------------------------------------------------------

    /** Lapse to a column, °C per block: {@code PlanetModel.LAPSE_PER_METRE × 20 = 0.09} (1.1). */
    public static final double GAMMA = PlanetModel.LAPSE_PER_METRE * 20.0;

    /** Convergence lift: {@code 0.25·1000·(−div V_low)} m/s with the divergence in 1/s (2.4). */
    public static final double CONVERGENCE_LIFT = 250.0;
    /**
     * The share of the climatological wind's convergence kept in the forced lift {@code w} (task T29b1, a recorded deviation
     * from 2.4): the convergence term is {@code 250·(−div(V_low − (1 − CLIMATE_CONVERGENCE)·Vclim))·gRef scale}, so at 0 only
     * the convergence of the synoptic systems' wind, the thermal (sea and valley) breeze and the perturbations lifts air.
     * Evidence (T29f, {@code t29f-evidence-wls-classes.csv}, and T29b1 step 0): the climatological wind's convergence works
     * against the climate map (MEDIUM: ARID median +0.20 m/s, 65% of steps rising; HUMID_TEMPERATE −0.16), and it builds a
     * thin equatorial band of rising air, a few atmos rows wide, that stays in place in every season and strings the cells
     * along one line. Its large-scale rising and sinking is carried by the static moisture lift {@link #moistureLift}.
     * Applied only when the caller passes {@code Vclim} ({@link #physics} from the stepper); a caller with no climatological
     * wind gets the whole convergence of {@code V_low}, as 2.4 writes it. T29b1 removes it outright (0): on the 8-day
     * screens (seed 847, BOUNDED, {@code docs/atmosphere-previews/t29b1-*}) the term's own median over land was −0.18 m/s
     * (SMALL) and +0.05 (MEDIUM), with ARID +0.18 and HUMID_TEMPERATE −0.19 on MEDIUM, and the forced lift over HUMID_TROPICAL
     * fell from 1.12 to 0.61 m/s median without it; the share of land steps with {@code w > 0} rose over the wet classes
     * (MEDIUM HUMID_TEMPERATE 0.54 to 0.72, MARITIME 0.62 to 0.70) and fell over ARID (0.53 to 0.31).
     */
    public static final double CLIMATE_CONVERGENCE = 0.0;
    /** Frontal and warm-advection lift: {@code 30·|V_low · ∇Ts|} (CAL, 2.4). */
    public static final double FRONTAL_LIFT = 30.0;
    /**
     * The reference temperature gradient of the convergence and frontal lift, °C per km (task T29d, a recorded deviation
     * from 2.4): both terms are multiplied by {@code GREF_REFERENCE / gRef}, with {@code gRef} the planet's own median
     * mid-latitude gradient ({@link AtmosStatics#gRef}, the normaliser 2.7 already uses for {@code β}). The climatological
     * wind and the temperature field vary over the planet's own length, so their per-block divergence and gradient shrink
     * as the planet grows (the T29d size test: median |convergence lift| over land 1.13, 0.32 and 0.10 m/s on SMALL,
     * MEDIUM and LARGE, against gRef 7.10, 2.30 and 0.74); normalised, the same climate gives about the same lift on every
     * size. The value is the MEDIUM preset's {@code gRef} at seed 847, so MEDIUM keeps nearly the design's lift.
     */
    public static final double GREF_REFERENCE = 2.3;

    /**
     * The large-scale rising and sinking air of the moisture field (task T29d, candidate 4, a recorded deviation from 2.4):
     * {@code wm = MOISTURE_LIFT·(m² − MOISTURE_LIFT_M2)·land}, m/s, with {@code m} the atmos cell's mean model moisture
     * ({@link AtmosStatics#moisture}). The worldgen's rain map {@code 3,000·m²} stands for the circulation the model does
     * not resolve (the subsiding subtropics, the rising tropics and the wet slopes); without it the column's humidity follows
     * the advected ocean air (surface RH 0.76 to 0.89 in every rain band, T29d evidence) and raw rain did not follow the
     * climate. It acts through {@code w} only (condensation, deep autoconversion, cloud evaporation in sinking air, cell
     * births), never on the water directly. Zero over open water, where the moisture field describes no circulation. On
     * MEDIUM the convergence of the climatological wind had put rising air over the deserts (median +0.34 m/s at targets of
     * 50 to 100 mm) and none over the wet country (T29d evidence).
     *
     * <p>T29b1 (calibration within 0.25x to 4x of T29d's 2.0 and 0.3): 3.0 and 0.2. With the climatological convergence
     * taken out of {@code w} ({@link #CLIMATE_CONVERGENCE}) this field carries the large-scale rising and sinking alone. The
     * pivot {@code m² = 0.2} is a target of 600 mm: the land below it sinks and the land above it rises; the driest land
     * sinks at 0.6 m/s, as before, and the wettest rises at 2.4 m/s before the soft limit (2.0 after it). On the 8-day
     * screens 3.0 / 0.2 gave more land rain than 2.0 / 0.3 (SMALL land raw/target 0.169 against 0.150) and than 4.0 / 0.2
     * (MEDIUM 0.182 against 0.157).
     */
    public static final double MOISTURE_LIFT = 3.0, MOISTURE_LIFT_M2 = 0.2;

    /** The static lift {@code wm} of one atmos cell, m/s ({@link #MOISTURE_LIFT}). */
    public static double moistureLift(AtmosStatics statics, int cell) {
        double m = AtmosMath.clamp(finiteOr0(statics.moisture(cell)), 0, 1);
        double land = AtmosMath.clamp(finiteOr0(statics.landFrac(cell)), 0, 1);
        return MOISTURE_LIFT * (m * m - MOISTURE_LIFT_M2) * land;
    }

    /**
     * The weight of the land nudge's removal above {@code Qclim} (T29d fix round 1): {@code clamp((1 − m²)/(1 −
     * MOISTURE_LIFT_M2), 0, 1)}, so the land below the moisture lift's pivot ({@code m² ≤ MOISTURE_LIFT_M2}, where the static lift sinks)
     * loses its excess vapour at the full design rate {@code 1/τ_Q}, and only the wet country above the pivot keeps more of
     * it, down to none at {@code m = 1}. Round 0's {@code 1 − m} halved the removal over dry land and left sinking dry
     * columns saturated (the regression of criterion 3).
     */
    public static double landRemoval(double moisture) {
        double m = AtmosMath.clamp(finiteOr0(moisture), 0, 1);
        return AtmosMath.clamp((1 - m * m) / (1 - MOISTURE_LIFT_M2), 0, 1);
    }

    /**
     * The weight of the land nudge's removal (task T29b1): the land share of a column removes vapour above {@code Qclim} at
     * {@code LAND_REMOVAL_WEIGHT·landRemoval(m)·span/τ_Q}; 0 makes the land nudge import-only (the unresolved transport only
     * brings vapour in, and the land dries by its own rain, the exchange and cloud evaporation).
     *
     * <p>T29b1 sets 0, the import-only land nudge the design aimed at: the removal had been the land's main water sink (0.55
     * to 0.70 of raw land rain on the 8-day screens, 0.47 to 0.63 in the 2-year runs), a stand-in for the large-scale drying
     * the exchange of T29f now books. Without it the T10 cloud guard needs the faster deep autoconversion of
     * {@link #DEEP_TICKS} (15.26 mm of cloud water at the design's 1,200 ticks, limit 15; 8.4 mm at 600).
     */
    public static final double LAND_REMOVAL_WEIGHT = 0.0;

    /** {@code GREF_REFERENCE / gRef} of a planet (1 when {@code gRef} is not a positive finite number). */
    public static double gradientScale(AtmosStatics statics) {
        double g = statics.gRef();
        return g > 0 && Double.isFinite(g) ? GREF_REFERENCE / g : 1.0;
    }

    /** Soft limit of the forced lift {@code w = 3 tanh(w / 3)} (2.4), m/s. */
    public static final double LIFT_LIMIT = 3.0;
    /** Afternoon heating lift {@code 0.03·max(0, Ts − Tday)} over land (2.4), m/s per °C. */
    public static final double HEATING_LIFT = 0.03;
    /** Buoyancy proxy offset {@code Bu = (Ts − Ta) − 16 + 6·(RH − 0.7)} (2.4). */
    public static final double BU_OFFSET = 16.0, BU_RH_GAIN = 6.0, BU_RH_REF = 0.7;
    /** {@code CAPE = 180·max(0, Bu)} J/kg (2.4). */
    public static final double CAPE_PER_BU = 180.0;
    /** System lift (2.4): lows {@code +0.25·(|dp|/10)·G}, the dry slot {@code 0.15·(|dp|/10)·G·rear}, highs {@code −0.15·(dp/8)·G}. */
    public static final double LOW_LIFT = 0.25, DRY_SLOT = 0.15, HIGH_SINK = 0.15;
    /** Gaussians of the system lift are cut beyond this many core radii ({@code exp(−18)}, far below any output). */
    static final double SYSTEM_LIFT_CUTOFF_RM = 6.0;
    /** Compensating subsidence round each convective cell: {@code 0.3·ring(d; r, 2.5r)}, edges 300 blocks (2.4). */
    public static final double RING_SINK = 0.3, RING_OUTER = 2.5, RING_EDGE = 300.0;

    /** Ocean evaporation {@code (0.5 + |V|/10)·max(0, 0.9·Qs(SST) − Q)·span/2,400·water} (2.5). */
    public static final double OCEAN_TICKS = 2_400.0, OCEAN_SATURATION = 0.9;
    /** SST latent cooling per mm evaporated, wind-mixing cooling per step above 12 m/s, relaxation τ (2.5). */
    public static final double SST_LATENT = 0.004, SST_MIXING = 0.0002, SST_MIXING_WIND = 12.0, SST_TICKS = 192_000.0;
    /**
     * Land ET {@code (W/150)·daylight·max(0, ET_SATURATION·Qs(Ts) − Q)·span/4,800·land} (2.5). T29b1 raised the saturation
     * from 0.75 to 1.0 (lead-authorised up to 1.0): a transpiring leaf surface is saturated, so evapotranspiration stops only
     * when the air itself is saturated, not at RH 0.75. At 0.75 land ET was almost off (6.5% of raw land rain on SMALL, T29f
     * budget) because the median land RH is above 0.75, where real land returns about 60%. On the 8-day screens 1.0 lifted
     * MEDIUM land rain from 0.131 to 0.182 of target, and land ET to about a quarter of land rain on SMALL. {@code ET_TICKS}
     * stays at the design value: 2,400 gave less land rain (0.171) and no drier deserts.
     */
    public static final double ET_TICKS = 4_800.0, ET_SATURATION = 1.0;
    /** Soil bucket capacity, mm (1.3). */
    public static final double SOIL_MAX = 150.0;
    /**
     * Vapour relaxation τ_Q in ticks (CAL, 2.5): the open-water share of a column relaxes two-sided with it, and the land
     * share removes vapour above {@code Qclim} with it, weighted by {@link #landRemoval} ({@link #sources}, T29d).
     */
    public static final double NUDGE_TICKS = 12_000.0;
    /**
     * Time scale of the land import (task T29d, a recorded deviation from 2.5). The nudge stands for the moisture transport
     * the model does not resolve; over land it imports toward {@code Qclim} with this time scale, and removes vapour above
     * {@code Qclim} with {@code τ_Q} weighted by {@link #landRemoval}: dry interiors lose their excess at the design's
     * rate, the wet country keeps more of its vapour. The evidence: the design's two-sided {@code τ_Q} nudge removed 0.39
     * (SMALL) and 0.65 (MEDIUM) of raw land rain and added only 0.20 and 0.18, in every rain band alike. Fix round 1 set it
     * back to {@code τ_Q} (round 0 had 3,000 ticks): at 3,000 the import supplied most of the land's rain (positive nudge
     * 0.67 of raw land P on SMALL, as frequent stratiform rain), and on the 8-day screens it raised the share of saturated
     * cell-steps (0.085 against 0.077 at {@code τ_Q}, SMALL).
     */
    public static final double IMPORT_TICKS = 12_000.0;
    /**
     * The depth scale {@code H_W} of the large-scale moisture exchange (task T29f, a recorded deviation from 2.5), blocks
     * (metres at the kinematic scale of 1.1). Air sinking with the large-scale vertical motion {@code w_ls < 0} loses its
     * vapour above the dry free-tropospheric value at the rate {@code −w_ls/H_W}; air rising with {@code w_ls > 0} gathers
     * vapour at {@code w_ls/H_W·Q}, scaled each step so the planet's gain equals its loss ({@link #exchange}). It is set so
     * that at the median {@code |w_ls|} over land the exchange time scale {@code H_W/|w_ls|} equals {@code τ_Q} (12,000
     * ticks, 600 s). Evidence (T29f, seed 847, BOUNDED, land atmos cells with a land fraction above 0.5): the median
     * {@code |w_ls|} over every step of the 8-day screens (live systems) was 0.245 m/s on SMALL and 0.275 m/s on MEDIUM
     * (the static field at the solstices and equinoxes, 15:00 and 03:00: 0.245 and 0.276), so {@code 600 s × |w_ls|} is 147
     * and 165 blocks; 160 is their rounded mean. T29b may tune it within 0.25x to 4x.
     */
    public static final double EXCHANGE_HEIGHT = 160.0;

    /** Surface air relaxation τ over land and over water, upper air τ, ticks (1.3). */
    public static final double TS_LAND_TICKS = 6_000.0, TS_WATER_TICKS = 48_000.0, TA_TICKS = 72_000.0;

    /**
     * Critical RH for a 1 km column {@code r_c} (CAL, 2.6). T29b1: 0.75 (0.88x the design value): without the land nudge's
     * removal the wet columns sat at RH 0.85 to 0.90 with little condensation, and their vapour was carried back out over
     * the sea. Large-scale condensation schemes use about 0.70 to 0.85 for coarse grid boxes. On the 8-day MEDIUM screens
     * (exchange height 80) 0.75 raised land rain from 0.132 to 0.155 of target; at the kept setting 0.70 gave 0.196 against
     * 0.182 but cut the convective share of land rain from 0.10 to 0.06, because the cells draw only the vapour above
     * {@code 0.6·Qs} ({@code AtmosCells.INFLOW_RH}); 0.80 with 375-tick condensation gave 0.160. The exchange's gain ceiling
     * {@code r_c·Qs(Ts)} follows it.
     */
    public static final double CRITICAL_RH = 0.75;
    /**
     * Condensation lift scale {@code w⁺/(w⁺ + 0.15)} and time scale (2.6). T29b1: 750 ticks (0.5x), so rising air above
     * {@code r_c} condenses within a few steps instead of being carried off (SMALL 8-day screen: land rain 0.150 to 0.159 of
     * target alone, and part of every combination kept).
     */
    public static final double CONDENSATION_W = 0.15, CONDENSATION_TICKS = 750.0;
    /** Below this upper-air temperature a tenth of the condensate goes to high cloud {@code H} (2.6). */
    public static final double ICE_TA = -10.0, ICE_SHARE = 0.1;
    /** Latent heating aloft per mm condensed, °C (2.6). */
    public static final double LATENT_HEATING = 0.08;
    /**
     * Deep autoconversion threshold (mm) and time scale (ticks) of {@code Pls} (2.6). WX-4: 300 ticks (heavier events: a cloud that the open rain band built rains out in a few steps, not for hours). T29b1: 600 ticks (0.5x). The import-only
     * land nudge ({@link #LAND_REMOVAL_WEIGHT}) leaves more vapour in rising columns, and at 1,200 ticks deep cloud settles
     * near {@code 0.4 + 12 × condensation}: the T10 cloud guard of {@code AtmosColumnTests} reached 15.26 mm (limit 15). At
     * 600 it peaks at 8.4 mm. 300 lowered land rain on the MEDIUM screen (0.171 against 0.182).
     * WX-4d: 100 ticks, one step: an open band rains the cloud above the threshold out in that step. WX-4e keeps 100 for the dry
     * columns, which the band never gated (the moisture ramp {@link #releaseTicksFor} takes a moist column to
     * {@link #RELEASE_TICKS}, 300: a shower of several steps), and the deep release is multiplied by the band's release gate
     * ({@link Column#releaseGate}), so the cloud is the store between showers.
     */
    public static final double DEEP_THRESHOLD = 0.4, DEEP_TICKS = 100.0;
    /**
     * Shallow precipitation (design deviation 5): ice-phase snow from cold cloud and showers from unstable shallow
     * cloud, {@code Psh = (1 − deep)·(1 − warm·stab)·max(0, C − Cdz)·span/900}. Threshold and time scale are the
     * drizzle's ({@code Cdz = 0.35 + 0.35·(1 − A)} mm, 900 ticks since WX-4, was 0.15 + 0.25·(1 − A) and 300 in 2.6), so
     * shallow cloud autoconverts at one rate, {@code (1 − deep)·max(0, C − Cdz)·span/900}, split by {@code warm·stab} into
     * drizzle and shallow precipitation.
     */
    public static final double SHALLOW_THRESHOLD_BASE = AtmosMicrophysics.DRIZZLE_THRESHOLD_BASE,
            SHALLOW_THRESHOLD_CONTINENTAL = AtmosMicrophysics.DRIZZLE_THRESHOLD_CONTINENTAL;
    public static final double SHALLOW_TICKS = AtmosMicrophysics.DRIZZLE_TICKS;
    /** Cloud water (mm) above which a warm shallow shower falls to the ground instead of returning to vapour (bounds the cloud). */
    public static final double SHALLOW_RAINOUT = 2.0;

    /**
     * Rain bands (WX-4, fewer and heavier rain events). Measured by the rain-time probe on the SMALL planet before this
     * change: the wet classes rained 0.90 to 0.99 of the time because lift never stops ({@code w} between 0.6 and 1.2 m/s at
     * the maritime, tropical, monsoon and lee probes), so a steady trace of 0.2 to 0.3 mm per step fell for days. Real rain is
     * organised in bands and cells that the grid cannot resolve; this is that organisation. A smooth, deterministic noise
     * field of space and time ({@link #rainBand}, correlation about {@link #BAND_BLOCKS} blocks and {@link #BAND_STEPS}
     * steps) opens and closes the <em>lifted condensation</em> of a column: closed, the lift condenses only {@code 1 - on} of its
     * steady rate, the floor of the moisture ramp ({@link #BAND_MOISTURE_ON}, {@link #BAND_MOISTURE_FULL}; zero above FULL, not
     * {@link #BAND_SOFT}, which is only the width of the band's soft edge in noise units) and the vapour
     * waits (the large-scale exchange stops importing into a column that is already above its critical humidity); open, the
     * lift condenses {@code band / duty} times faster ({@link Column#condGain}), so the long-run mean is unchanged and the same
     * water falls in fewer and heavier events. Nothing is removed by the gate, and the cloud never accumulates behind it (a
     * gate on the rain itself was tried first: water conservation then needs about 10 mm of cloud stored between events, so a
     * guard against 15 mm opens the gate all the time). Supersaturation ({@code Q > Qs}) still condenses at once. The share of
     * time a band is open (its duty) rises with the cell's model moisture ({@link #bandDuty}).
     *
     * <p>WX-4e: the gate on the rain itself that the paragraph above says was tried first is back, and now it works, because the
     * store is the cloud and not the vapour: all condensation (lifted and supersaturated) goes to {@code C}; the band gates only
     * the release of {@code C} to the ground ({@link #releaseGateFor}, {@link #RELEASE_TICKS}), so a moist column holds its water
     * under a thick deck while the band is closed and rains it out in a shower of several steps when the band opens.
     * {@link #BAND_STEPS} is the band's correlation time, so it sets the length of a shower (open run about 0.6 of it) and, with
     * the duty, the dry gap between showers (the deck holds 10 to 15 mm on average and tens of mm after the longest gaps).
     */
    public static final double BAND_BLOCKS = 5_120.0, BAND_STEPS = 10.0;
    /**
     * Width of the soft edge of a band in noise units (the noise runs about -0.8 to 0.8): a band opens over a few steps. It
     * is NOT a pass-through of the closed band: what the lift condenses while the band is closed is {@code condGain = 1 - on}
     * of the moisture ramp ({@link #BAND_MOISTURE_ON}, {@link #BAND_MOISTURE_FULL}, {@link #condGainFor}). WX-4d: 0.25.
     */
    public static final double BAND_SOFT = 0.25;
    /**
     * Share of time the band over a column is open at model moisture 0 and 1. WX-4d: wet 0.30 (was 0.12): the vapour behind a
     * closed band held only about 47 steps of supply, so the closed runs had to be short. WX-4e: wet 0.27 with the correlation time
     * {@link #BAND_STEPS} 10: the cloud holds the water now, so a closed run of a few hundred steps is stored (HUMID_TEMPERATE m
     * .48: duty .072; MARITIME m .87: .21), and the wet share of a column is its duty plus the soft edge, about 1.25 times
     * (column test {@code AtmosRainBandClockTests}: HUMID_TEMPERATE .09, MARITIME .23).
     */
    public static final double BAND_DUTY_DRY = 0.01, BAND_DUTY_WET = 0.27;
    /**
     * Largest factor an open band multiplies the lifted condensation by (band / duty, so the long-run mean is 1). The lifted
     * term is clipped at the whole excess ({@code min(1, condGain·span / CONDENSATION_TICKS)} in {@link #condense}) from
     * {@code condGain} = 7.5 at span 100, so 8 is already the clip: an open step condenses everything above 0.75 Qs, and the
     * cap cannot help a store that holds 6 to 9 mm (WX-4d: kept at 8, at least 7.5).
     */
    public static final double BAND_GAIN_MAX = 8.0;
    /**
     * Moisture ramp of the band gain (WX-4 fix): below {@code BAND_MOISTURE_ON} a column keeps the 2.6 steady condensation
     * (gain 1), above {@code BAND_MOISTURE_FULL} it gets the full band gain. The first version gave dry cells a gain of up to
     * 6 at a duty of 0.01, which made ARID and POLAR burst (0.000 to 0.130 and 0.065 to 0.138 rain time).
     * <p>The ramp's FLOOR is what a CLOSED band passes: {@code condGain = 1 - on}, {@code on = smooth((m - ON) / (FULL - ON))}
     * (WX-4d). With FULL 0.55 a column at m .48 (HUMID_TEMPERATE) kept 0.14 of the steady lift condensation through every
     * closed band, which at 0.13 mm a step needs a large excess to carry the supply, more than the 6.3 mm room below
     * saturation: it rained about 0.73 of the time in the column test. FULL 0.45 closes the band fully from m .45.
     */
    public static final double BAND_MOISTURE_ON = 0.30, BAND_MOISTURE_FULL = 0.45;
    /**
     * WX-4e: the cloud holds its water while the band is closed. The band gates the GROUND part of the rain, not only the lifted
     * condensation: {@code Pls} and {@code Psh} are multiplied by the release gate {@link Column#releaseGate} (see
     * {@link #releaseGateFor}), {@code RELEASE_FLOOR} while the band is closed and 1 while it is open, and every bit of
     * condensation, the lifted one and the supersaturation ({@code Q > Qs}, the sea source pushing the air past saturation)
     * alike, goes to {@code C}, which is the store between showers. Before WX-4e only the lift was gated; the supersaturation
     * term condensed every step and {@code Pls} passed it to the ground within a step, so the cold, small-store winters and the
     * sea-fed maritime air rained almost without a break. The floor is the light drizzle that still falls from a thick deck
     * between showers (under the probe's wet line and, with {@code C} up to a few mm, under the display knee).
     */
    public static final double RELEASE_FLOOR = 0.003;
    /**
     * WX-4e: time scale (ticks) with which an open band lets the stored cloud water out in a moist column (at full moisture
     * ramp; the dry ones keep {@link #DEEP_TICKS}). 300 ticks drains about a third of the water above the threshold per 100-tick
     * step, so a shower lasts several steps instead of one.
     */
    public static final double RELEASE_TICKS = 300.0;
    /**
     * WX-4e: the runaway bound of the store, NOT a design element. Above {@code RELEASE_VALVE_START} mm of cloud water the release
     * gate opens by a smooth ramp to full at {@code RELEASE_VALVE_FULL}, so a closed band that stays closed for many days cannot
     * build a deck without limit. Tried lower (24 to 55 mm): any release that is a stateless function of {@code C} pins {@code C}
     * where the release equals the supply, and then the supply (0.13 mm a step) falls as a steady trickle above the wet line for as
     * long as the band stays closed, which is the WX-4d failure again. So the valve sits above every deck the column test builds
     * (peak 70 mm after a 3,840-step run) and a deck over 25 mm only saturates the frame byte ({@link FrameQuantizer#WATER_X0}).
     */
    public static final double RELEASE_VALVE_START = 100.0, RELEASE_VALVE_FULL = 120.0;
    /**
     * The bands drift with the steering flow at this speed (m/s, along +x, the prevailing westerlies), WX-4 fix. A stateless
     * function can only stay coherent in time with a constant drift (advecting by the local wind needs an integrated
     * displacement per column, a state-format change); this is the logged deviation from per-column wind advection.
     */
    public static final double BAND_DRIFT_MPS = 8.0;
    private static final long BAND_SEED = 0x7D3A5E91C4B2F608L;
    /** Value noise quantiles {@code (share of time above, threshold)} (measured on 40,000 samples), duty to threshold. */
    private static final double[][] BAND_QUANTILES = {
            {0.02, 0.779}, {0.05, 0.662}, {0.10, 0.539}, {0.15, 0.447}, {0.20, 0.370}, {0.30, 0.236}, {0.50, 0.004}, {0.70, -0.236}};
    /** Virga share {@code 0.25·(1 − RH)²} and its surface cooling per mm (2.6). */
    public static final double VIRGA_SHARE = 0.25, VIRGA_COOLING = 0.3;
    /** Cloud evaporation in sinking air {@code C·(1 − RH)·span/1,200} and high-cloud decay τ (2.6). */
    public static final double CLOUD_EVAP_TICKS = 1_200.0, HIGH_DECAY_TICKS = 6_000.0;
    /** A column counts as over water or a coast for advection fog above this water fraction (choice, 2.6.1). */
    public static final double OVER_WATER = 0.05;

    /** Sanity bounds of the prognostic fields; an input outside is clamped and counted. */
    public static final double T_BOUND = 150.0, WATER_BOUND = 1_000.0;

    // ---- one column -----------------------------------------------------------------------------------------------

    /**
     * One atmos column as plain numbers. The caller fills the state, the statics and the climate, and the lift {@code w}
     * (and the low-level wind speed); the column functions fill the rest. Fields are public and mutable; a column can be
     * reused for every cell.
     */
    public static final class Column {
        // State, read and written.
        /** Surface air (°C), upper air (°C), vapour (mm), cloud water (mm), high cloud (mm). */
        public double ts, ta, q, c, h;
        /** Marine-air fraction {@code A}, soil bucket {@code W} (mm, 0 to 150), sea-surface temperature (°C). */
        public double air, soil, sst;

        // Statics and climate of the step, read only.
        /**
         * Land and open-water fractions, and the mean surface {@code h̄} as absolute Y: in the grid physics this is
         * {@link AtmosStatics#surfaceY}, the air's lower boundary (the water surface over the sea, not the sea floor).
         */
        public double land, water, hMeanY;
        /** The atmos cell's mean model moisture {@code m} (0 to 1), {@link AtmosStatics#moisture} (T29d). */
        public double moisture;
        /** Day-mean air temperature {@code Tday}, the surface climatology {@code Tclim_s}, {@code Taclim}, {@code Qclim}, {@code SSTclim}. */
        public double tDay, tclimS, taClim, qClim, sstClim;
        /** Low-level wind speed {@code |V_low|}, m/s. */
        public double wind;

        // Lift (2.4): w is an input (the grid computes it), the rest are written by buoyancy().
        /** Forced lift {@code w}, m/s (after the soft limit). */
        public double w;
        /** Heating lift, cap, relative humidity, buoyancy proxy, CAPE (J/kg). */
        public double wh, wcin, rh, bu, cape;

        /**
         * The large-scale moisture exchange of this step (T29f, {@link AtmosColumn#exchange}), mm over the column, signed: an
         * input the grid fills before {@link AtmosColumn#sources}, which adds it to {@code q} first. Zero leaves the column
         * bit-identical to a column without the exchange.
         */
        public double exchange;

        // Sources (2.5), written by sources(): mm over the whole column.
        public double oceanEvaporation, landEt, nudge;
        /** Surface air warming (°C, negative for cooling) from the open water's sensible heat this step. */
        public double sensibleHeat;

        // Condensation (2.6), written by condense(): mm.
        /** {@code psh}: the shallow precipitation of deviation 5 (cold or unstable shallow cloud), part of {@code groundStratiform}. */
        public double condensation, iceToHigh, pls, psh, virga, groundStratiform, pdz, drizzleEvaporation, groundDrizzle;
        public double cloudEvaporation, highDecay;
        /** True when the drizzle produced was limited by the cloud water left after {@code Pls}. */
        public boolean drizzleLimited;
        /**
         * Rain band opening in [0, 1] of this step ({@link AtmosColumn#rainBand}). It acts on the <em>lifted condensation
         * only</em>, through {@link #condGain} (WX-4c: this javadoc said it scaled {@code Pls} and {@code Psh}, which it never
         * did; {@link AtmosColumn#condense} reads {@code condGain}, not this field, and the rain itself is ungated). The grid
         * physics sets it per cell; 1 (always open) leaves a column as it was before WX-4.
         */
        public double rainBand = 1.0;
        /**
         * Gain of the lifted condensation this step (WX-4): {@code rainBand / bandDuty}, so condensation by lift runs mostly
         * while a rain band is open and faster by the inverse of the band's duty, and its long-run mean is unchanged. While the
         * band is closed it is {@code 1 - on}, the floor of the moisture ramp ({@link AtmosColumn#condGainFor}; 0 from
         * {@link AtmosColumn#BAND_MOISTURE_FULL} up). 1 (the 2.6 rate) for a column no band was set for.
         */
        public double condGain = 1.0;
        /**
         * WX-4e: share of the cloud water above the deep threshold that {@code Pls} and {@code Psh} may release this step,
         * {@link AtmosColumn#releaseGateFor}: {@link AtmosColumn#RELEASE_FLOOR} while the band is closed, 1 while it is open and
         * for every dry column. 1 (no gate, the WX-4d column) for a column no band was set for.
         */
        public double releaseGate = 1.0;
        /** WX-4e: time scale (ticks) of {@code Pls}, {@link AtmosColumn#releaseTicksFor}; {@link AtmosColumn#DEEP_TICKS} for a column no band was set for. */
        public double releaseTicks = DEEP_TICKS;
        /** State values the grid physics' input check replaced in this column (non-finite or beyond a sanity bound). */
        public int invalid;

        // Diagnostics (2.6.1), written by diagnose().
        /** Dew point (°C), {@code zLCL}, rain-lowered {@code zLCLeff}, {@code zEL}, {@code zTrop} (blocks above {@code h̄}). */
        public double td, lcl, lclEff, el, trop;
        /** The cloud covers and types of 2.6. */
        public final AtmosMicrophysics.CloudTypes types = new AtmosMicrophysics.CloudTypes();
        /** The layer stack of 2.6.1 (absolute Y, no build-range clamp), with its lid and guard counts. */
        public final CloudGeometry.Layers layers = new CloudGeometry.Layers();

        /** The water held by the column, {@code q + c + h}, mm. */
        public double water() {
            return q + c + h;
        }
    }

    /**
     * Lift and buoyancy of 2.4 for a column whose {@code w} is already set: {@code RH = Q/Qs(Ts)}, the heating lift
     * {@code wh = 0.03·max(0, Ts − Tday)·land}, the cap {@code wcin} ({@link AtmosMicrophysics#capLift}),
     * {@code Bu = (Ts − Ta) − 16 + 6·(RH − 0.7)} and {@code CAPE = 180·max(0, Bu)}. RH enters {@code Bu} clamped to
     * [0, 1] (supersaturation is condensed in the same step), so {@code Bu} rises strictly with {@code Ts − Ta}.
     */
    public static void buoyancy(Column col) {
        double rhRaw = AtmosMath.rh(col.q, col.ts);
        col.rh = rhRaw;
        double rh1 = Math.min(1.0, rhRaw);
        double land = AtmosMath.clamp(col.land, 0, 1);
        col.wh = HEATING_LIFT * Math.max(0, col.ts - col.tDay) * land;
        col.wcin = AtmosMicrophysics.capLift(col.ts, col.tDay);
        col.bu = (col.ts - col.ta) - BU_OFFSET + BU_RH_GAIN * (rh1 - BU_RH_REF);
        if (!Double.isFinite(col.bu)) col.bu = 0;
        col.cape = CAPE_PER_BU * Math.max(0, col.bu);
    }

    /**
     * Sources and sinks of vapour for one step of {@code span} ticks (2.5), in this order: the large-scale moisture exchange
     * {@code exchange} the grid computed for this column (T29f, {@link #exchange}; it continues the transport of step 3, so
     * the sources below see the column it leaves); ocean and lake evaporation
     * with the SST's latent cooling, wind mixing and relaxation; land ET from the soil bucket (by day); the vapour
     * relaxation (nudge) toward {@code Qclim} (T29d: {@code N = land·(max(0, d)·span/IMPORT_TICKS + min(0, d)·landRemoval(m)·span/τ_Q)
     * + (1 − land)·d·span/τ_Q} with {@code d = Qclim − Q}); the temperature relaxations of 1.3 ({@code Ts} toward {@code Tclim_s},
     * τ 6,000 ticks over land and 48,000 over water, blended by the land fraction; {@code Ta} toward {@code Taclim},
     * τ 72,000); the open water's sensible heat, which warms air colder than the sea toward {@code SST} with the
     * evaporation's bulk transfer {@code (0.5 + |V|/10)·span/2,400·water} (an addition to 2.5, after 2.4's "over cool
     * water Ts is held near SST": without it an air mass advected off cold land onto a warm sea stays tens of degrees
     * colder than the water, evaporation pours into supersaturated air and the latent heating aloft builds a runaway
     * inversion; it acts only upward, because warm air over a cold sea is a stable layer);
     * and the marine-air source and decay ({@link AtmosMicrophysics#marineAir}). Every rate factor is capped at
     * 1, so no source can overshoot its target. The amounts are written to {@code oceanEvaporation}, {@code landEt} and
     * {@code nudge} (mm over the column); {@code q} changes by exactly their sum plus {@code exchange}.
     */
    public static void sources(Column col, int span, boolean daylight) {
        double ticks = Math.max(0, span);
        double land = AtmosMath.clamp(col.land, 0, 1);
        double water = AtmosMath.clamp(col.water, 0, 1);
        double wind = Math.max(0, col.wind);

        if (col.exchange != 0) col.q += col.exchange;

        double eo = 0;
        // Sea ice (T29a): a sea at its freezing floor is covered and does not evaporate.
        if (water > 0 && !AtmosClimatology.seaIce(col.sst)) {
            double rate = Math.min(1.0, (0.5 + wind / 10.0) * ticks / OCEAN_TICKS);
            eo = rate * Math.max(0, OCEAN_SATURATION * AtmosMath.qs(col.sst) - col.q) * water;
        }
        col.q += eo;
        col.sst -= SST_LATENT * eo;
        col.sst -= SST_MIXING * Math.max(0, wind - SST_MIXING_WIND) * ticks / AtmosState.STEP_TICKS;
        col.sst += (col.sstClim - col.sst) * Math.min(1.0, ticks / SST_TICKS);
        col.sst = AtmosClimatology.sstFloor(col.sst);
        col.oceanEvaporation = eo;

        double et = 0;
        if (daylight && land > 0 && col.soil > 0) {
            double rate = Math.min(1.0, ticks / ET_TICKS);
            double soil = Math.min(SOIL_MAX, col.soil);
            et = (soil / SOIL_MAX) * Math.max(0, ET_SATURATION * AtmosMath.qs(col.ts) - col.q) * rate * land;
            et = Math.min(et, col.soil * land);
            col.soil -= et / land;
            if (col.soil < 0) col.soil = 0;
        }
        col.q += et;
        col.landEt = et;

        // The nudge (T29d, deviation to 2.5): on the land share it imports toward Qclim with IMPORT_TICKS and removes with τ_Q
        // weighted by landRemoval(m) (full below the moisture lift's pivot); the open-water share keeps the design's
        // two-sided τ_Q relaxation. T29f kept this land nudge unchanged: without its removal the T10 cloud guard of
        // AtmosColumnTests fails even with the exchange off (a column-only run on the test planet from tick 0 reaches 15.08 mm
        // of cloud water at step 49, cell 122, limit 15), and with the committed exchange and an import-only land nudge it
        // reaches 15.16 mm at step 42, cell 122 (a transient about 1% over, from a tick-0 climatology start); the 16.6 to
        // 19.4 mm range belongs to the convergence, uncapped and Qs(Ta) exchange variants. The 8-day screens without the
        // convergence term also fail criterion 3 without the land removal (S2 import-only 0.102, S7 no land nudge 0.105,
        // against 0.0807 before the exchange), so the paired-rows rule keeps it too; see
        // docs/atmosphere-previews/t29f-deviations.md. T29b1 made it import-only (LAND_REMOVAL_WEIGHT 0): with the
        // climatological convergence out of w, deep autoconversion at 600 ticks and condensation from r_c 0.75, the guard
        // peaks at 8.4 mm and criterion 3 on the 8-day screens is 0.033 (SMALL) and 0.018 (MEDIUM), below the screens without
        // the change (0.079, 0.020); see docs/atmosphere-previews/t29b1-calibration.md.
        double deficit = col.qClim - col.q;
        double nudge = land * (Math.max(0, deficit) * Math.min(1.0, ticks / IMPORT_TICKS)
                + Math.min(0, deficit) * (LAND_REMOVAL_WEIGHT * landRemoval(col.moisture)) * Math.min(1.0, ticks / NUDGE_TICKS))
                + (1 - land) * deficit * Math.min(1.0, ticks / NUDGE_TICKS);
        col.q += nudge;
        col.nudge = nudge;

        double tsRate = land / TS_LAND_TICKS + (1 - land) / TS_WATER_TICKS;
        col.ts += (col.tclimS - col.ts) * Math.min(1.0, ticks * tsRate);
        // Sensible heat from open water: the same bulk transfer as the evaporation, so cold air over a warm sea warms
        // within a few steps. Only upward (a sea warmer than its air mixes the air; warm air over a cold sea forms a
        // stable layer that the climatology relaxation and advection fog of 2.6 handle).
        if (water > 0 && col.sst > col.ts) {
            double rate = Math.min(1.0, (0.5 + wind / 10.0) * ticks / OCEAN_TICKS) * water;
            col.sensibleHeat = (col.sst - col.ts) * rate;
            col.ts += col.sensibleHeat;
        } else {
            col.sensibleHeat = 0;
        }
        col.ta += (col.taClim - col.ta) * Math.min(1.0, ticks / TA_TICKS);

        col.air = AtmosMicrophysics.marineAir(col.air, water, ticks);
    }

    /**
     * Share of time the rain band over a column of model moisture {@code m} is open (WX-4): from {@link #BAND_DUTY_DRY} at
     * m = 0 to {@link #BAND_DUTY_WET} at m = 1, on {@code m^2} so only the wet climates rain often. A NaN gives the dry duty.
     */
    public static double bandDuty(double m) {
        double x = Double.isNaN(m) ? 0 : AtmosMath.clamp(m, 0, 1);
        return BAND_DUTY_DRY + (BAND_DUTY_WET - BAND_DUTY_DRY) * x * x;
    }

    /**
     * The rain band opening over atmos cell ({@code xBlocks}, {@code zBlocks}) of {@code face} at {@code step}, in [0, 1] (WX-4).
     * Smooth value noise of space and time, a pure function of its arguments (no state, so a step is deterministic and
     * identical for any thread layout). It is open (1) where the noise is above the threshold that leaves the band open a
     * share {@code duty} of the time and closed (0) below, with a soft edge of {@link #BAND_SOFT}; NaN arguments give 1 (open).
     */
    public static double rainBand(int face, double xBlocks, double zBlocks, long step, double duty) {
        return rainBand(face, xBlocks, zBlocks, step, duty, 0.0, 0.0);
    }

    /**
     * The band on a flat face, drifted {@code driftBlocks} along +x. With {@code periodBlocks > 0} (a WRAPPED planet's side)
     * the noise lattice is periodic over that length in both x and z, so the band is continuous across the wrap seam.
     */
    public static double rainBand(int face, double xBlocks, double zBlocks, long step, double duty, double driftBlocks,
                                  double periodBlocks) {
        if (Double.isNaN(xBlocks) || Double.isNaN(zBlocks) || Double.isNaN(duty) || Double.isNaN(driftBlocks)) return 1.0;
        long seed = BAND_SEED ^ (face * 0x9E3779B97F4A7C15L);
        double xs = xBlocks - driftBlocks;
        double n;
        if (periodBlocks > 0 && Double.isFinite(periodBlocks)) {
            int cells = (int) Math.max(1, Math.round(periodBlocks / BAND_BLOCKS));
            double k = cells / periodBlocks;
            n = periodicValue(seed, xs * k, step / BAND_STEPS, zBlocks * k, cells);
        } else {
            n = org.realisticworldgen.planet.Noise.value(seed, xs / BAND_BLOCKS, step / BAND_STEPS, zBlocks / BAND_BLOCKS);
        }
        return openness(n, duty);
    }

    /**
     * The band on a cube face at face coordinates ({@code u}, {@code v}) in [-1, 1]: a function of the unit direction only, so
     * two faces agree on their shared edge and the band has no cube seam. Time is a cross-fade of two spatial fields.
     * <p>No drift (WX-4c, logged deviation, no code): the field is a function of the direction on the sphere, and advecting
     * it along a steady +x would need a rotation of the sampling direction about an axis that the cube grid does not have
     * (the flat branches drift along +x by {@link #bandDriftBlocks}). On a CUBE planet the bands therefore only evolve in
     * time and do not travel; the rain-time probes run on BOUNDED planets, so this is not measured.
     */
    public static double rainBandCube(int face, double u, double v, long step, double duty, double sideBlocks) {
        if (Double.isNaN(u) || Double.isNaN(v) || Double.isNaN(duty)) return 1.0;
        org.realisticworldgen.planet.Vec3 d = org.realisticworldgen.planet.CubeProjection.direction(face, u, v);
        double k = (2.0 * sideBlocks / Math.PI) / BAND_BLOCKS;
        double t = step / BAND_STEPS;
        long j = (long) Math.floor(t);
        double f = org.realisticworldgen.planet.Noise.smooth(t - j);
        double a = org.realisticworldgen.planet.Noise.value(BAND_SEED ^ (j * 0x9E3779B97F4A7C15L), d.x() * k, d.y() * k, d.z() * k);
        double b = org.realisticworldgen.planet.Noise.value(BAND_SEED ^ ((j + 1) * 0x9E3779B97F4A7C15L), d.x() * k, d.y() * k, d.z() * k);
        return openness(org.realisticworldgen.planet.Noise.lerp(a, b, f), duty);
    }

    /**
     * The band over atmos cell {@code i} of a grid: cube directions, a periodic lattice (WRAPPED, period = the side) or the
     * flat noise (BOUNDED, no period). {@code driftBlocks} moves the two flat branches along +x and is IGNORED on the cube
     * branch (see {@link #rainBandCube}: no drift there, a logged deviation).
     */
    static double rainBandFor(AtmosGrid g, int i, long step, double duty, double driftBlocks) {
        if (g.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.CUBE || g.faces() != 1) {
            double u = (g.x(i) + 0.5) / g.n() * 2 - 1, v = (g.z(i) + 0.5) / g.n() * 2 - 1;
            return rainBandCube(g.face(i), u, v, step, duty, g.side());
        }
        double period = g.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED ? g.side() : 0.0;
        return rainBand(0, g.x(i) * g.cellWidth(), g.z(i) * g.cellWidth(), step, duty, driftBlocks, period);
    }

    /**
     * Drift of the bands along +x at step index {@code step} (WX-4c): {@link #BAND_DRIFT_MPS} for {@link AtmosState#STEP_TICKS}
     * ticks (20 ticks a second) a step index, 40 blocks a step. {@code span} is the ticks the step being computed covers
     * and does NOT enter: the band field is indexed by step number ({@code step / BAND_STEPS}), so a fast step is still one
     * index of the field and the drift must stay a function of the index alone, else the pattern jumps when the
     * scheduler changes spans. Before this fix the drift was multiplied by {@code span} too.
     */
    public static double bandDriftBlocks(long step, int span) {
        return BAND_DRIFT_MPS * step * AtmosState.STEP_TICKS / 20.0;
    }

    /**
     * Gain of the lifted condensation: {@code band / duty} (at most {@link #BAND_GAIN_MAX}) blended to 1 for dry columns by a
     * smooth ramp on the model moisture from {@link #BAND_MOISTURE_ON} to {@link #BAND_MOISTURE_FULL}. A NaN moisture gives 1.
     */
    public static double condGainFor(double band, double duty, double moisture) {
        if (Double.isNaN(moisture) || Double.isNaN(band) || !(duty > 0)) return 1.0;
        double on = AtmosMath.smooth((moisture - BAND_MOISTURE_ON) / (BAND_MOISTURE_FULL - BAND_MOISTURE_ON));
        double g = Math.min(BAND_GAIN_MAX, band / duty);
        return 1.0 + (g - 1.0) * on;
    }

    /**
     * WX-4e: the share of stored cloud water the ground rain may release this step: {@link #RELEASE_FLOOR} + (1 - floor)·band in
     * a moist column, blended to 1 for dry columns by the same moisture ramp as {@link #condGainFor} (a dry column keeps the
     * 2.6 rain, which the band never gated). A NaN moisture or band gives 1.
     */
    public static double releaseGateFor(double band, double moisture) {
        if (Double.isNaN(moisture) || Double.isNaN(band)) return 1.0;
        double on = AtmosMath.smooth((moisture - BAND_MOISTURE_ON) / (BAND_MOISTURE_FULL - BAND_MOISTURE_ON));
        double b = AtmosMath.clamp(band, 0, 1);
        double open = RELEASE_FLOOR + (1.0 - RELEASE_FLOOR) * b * b;
        return 1.0 + (open - 1.0) * on;
    }

    /** WX-4e: the time scale of {@code Pls}, {@link #DEEP_TICKS} for a dry column and {@link #RELEASE_TICKS} for a moist one. */
    public static double releaseTicksFor(double moisture) {
        if (Double.isNaN(moisture)) return DEEP_TICKS;
        double on = AtmosMath.smooth((moisture - BAND_MOISTURE_ON) / (BAND_MOISTURE_FULL - BAND_MOISTURE_ON));
        return DEEP_TICKS + (RELEASE_TICKS - DEEP_TICKS) * on;
    }

    private static double openness(double n, double duty) {
        double t = bandThreshold(AtmosMath.clamp(duty, 0, 1));
        return AtmosMath.smooth((n - t) / BAND_SOFT + 0.5);
    }

    private static double lattice(long seed, int ix, int iy, int iz, int period) {
        int x = Math.floorMod(ix, period), z = Math.floorMod(iz, period);
        return org.realisticworldgen.planet.Noise.unit(seed ^ (x * 0x9e3779b97f4a7c15L) ^ (iy * 0x632be59bd9b4e019L) ^ (z * 0x85157af5d66d8415L)) * 2 - 1;
    }

    /** {@link org.realisticworldgen.planet.Noise#value} with the x and z lattice indices wrapped to {@code period}. */
    private static double periodicValue(long seed, double x, double y, double z, int period) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        double u = org.realisticworldgen.planet.Noise.smooth(x - ix), v = org.realisticworldgen.planet.Noise.smooth(y - iy), w = org.realisticworldgen.planet.Noise.smooth(z - iz);
        double a = org.realisticworldgen.planet.Noise.lerp(org.realisticworldgen.planet.Noise.lerp(lattice(seed, ix, iy, iz, period), lattice(seed, ix + 1, iy, iz, period), u),
                org.realisticworldgen.planet.Noise.lerp(lattice(seed, ix, iy + 1, iz, period), lattice(seed, ix + 1, iy + 1, iz, period), u), v);
        double b = org.realisticworldgen.planet.Noise.lerp(org.realisticworldgen.planet.Noise.lerp(lattice(seed, ix, iy, iz + 1, period), lattice(seed, ix + 1, iy, iz + 1, period), u),
                org.realisticworldgen.planet.Noise.lerp(lattice(seed, ix, iy + 1, iz + 1, period), lattice(seed, ix + 1, iy + 1, iz + 1, period), u), v);
        return org.realisticworldgen.planet.Noise.lerp(a, b, w);
    }

    /** The noise threshold above which the band is open a share {@code duty} of the time (linear between the table's points). */
    static double bandThreshold(double duty) {
        double[][] q = BAND_QUANTILES;
        if (duty <= q[0][0]) return q[0][1] + (q[0][0] - duty) * 4.0;
        for (int i = 1; i < q.length; i++) {
            if (duty <= q[i][0]) {
                double f = (duty - q[i - 1][0]) / (q[i][0] - q[i - 1][0]);
                return q[i - 1][1] + f * (q[i][1] - q[i - 1][1]);
            }
        }
        return q[q.length - 1][1] - (duty - q[q.length - 1][0]) * 2.0;
    }

    /**
     * Condensation, stratiform precipitation, drizzle and cloud decay of 2.6 for one step of {@code span} ticks, using the
     * column's {@code w} and {@code bu} (from {@link #buoyancy}):
     * <pre>
     * Cond  = max(0, Q − 0.85·Qs(Ts))·w⁺/(w⁺ + 0.15)·span/1,500 + max(0, Q − Qs(Ts))     (at most Q)
     * Q −= Cond;  C += 0.9 or 1.0 of it, H += the rest (Ta &lt; −10);  Ta += 0.08·Cond
     * Pls   = smooth(w/0.05)·max(0, C − 0.4)·span/300;   virga = Pls·0.25·(1 − RH)² → Q;  Ts −= 0.3·virga
     * Pdz   = drizzle of T35 (shallow, stable, warm cloud; threshold lowered by marine air), at most C − Pls;
     *         edz → Q
     * Psh   = (1 − deep)·(1 − warm·stab)·max(0, C − Cdz)·span/300, at most C − Pls − Pdz   (deviation 5)
     * C −= Pls + Pdz + Psh;  ground stratiform = Pls − virga + Psh;  ground drizzle = Pdz − edz
     * w ≤ 0: Ec = C·(1 − RH)·span/1,200 → Q;   H −= H·span/6,000 → Q
     * </pre>
     * {@code RH} is taken once, after condensation, clamped to [0, 1]. Every removal is limited by what is there, so
     * {@code q + c + h + groundStratiform + groundDrizzle} is conserved.
     */
    public static void condense(Column col, int span) {
        double ticks = Math.max(0, span);
        double qs = AtmosMath.qs(col.ts);
        double wPlus = Math.max(0, col.w);

        double cond = Math.max(0, col.q - CRITICAL_RH * qs) * wPlus / (wPlus + CONDENSATION_W)
                * Math.min(1.0, col.condGain * ticks / CONDENSATION_TICKS)
                + Math.max(0, col.q - qs);
        cond = Math.min(cond, Math.max(0, col.q));
        double toHigh = col.ta < ICE_TA ? ICE_SHARE * cond : 0;
        col.q -= cond;
        col.c += cond - toHigh;
        col.h += toHigh;
        col.ta += LATENT_HEATING * cond;
        col.condensation = cond;
        col.iceToHigh = toHigh;

        double rh = AtmosMath.clamp(AtmosMath.rh(col.q, col.ts), 0, 1);
        double dry = 1 - rh;
        double deep = AtmosMicrophysics.deepShare(col.w);
        double gate = Math.max(col.releaseGate, AtmosMath.smooth((col.c - RELEASE_VALVE_START) / (RELEASE_VALVE_FULL - RELEASE_VALVE_START)));
        double pls = deep * Math.max(0, col.c - DEEP_THRESHOLD) * gate * Math.min(1.0, ticks / col.releaseTicks);
        double virga = pls * VIRGA_SHARE * dry * dry;
        col.ts -= VIRGA_COOLING * virga;

        AtmosMicrophysics.Drizzle d = new AtmosMicrophysics.Drizzle();
        // WX-4e: the drizzle is cloud water leaving to the ground too, so the band's release gate holds it (its formation is linear in
        // the span). Found by the first probe: a calm, stable winter deck (no Pls, no Psh) drizzled at the wet line with the band closed.
        // The moist column's shower drains at the release time scale, not the drizzle's 900 ticks, or a calm deck (no Pls) would hold
        // tens of mm: showerRate is 1 for a column no band was set for and for a dry one (releaseTicks = DEEP_TICKS).
        double onRelease = AtmosMath.clamp((col.releaseTicks - DEEP_TICKS) / (RELEASE_TICKS - DEEP_TICKS), 0, 1);
        double showerRate = 1 + onRelease * (AtmosMicrophysics.DRIZZLE_TICKS / RELEASE_TICKS - 1);
        AtmosMicrophysics.drizzle(col.c, rh, col.ts, col.bu, col.air, col.w, ticks * gate * showerRate, d);
        double produced = d.produced(), evaporated = d.evaporated();
        double room = Math.max(0, col.c - pls);
        col.drizzleLimited = false;
        if (produced > room) {
            double scale = produced > 0 ? room / produced : 0;
            evaporated *= scale;
            produced = room;
            col.drizzleLimited = true;
        }
        double ground = produced - evaporated;

        // Shallow precipitation (design deviation 5): ice-phase snow from cold cloud and showers from unstable shallow
        // cloud, the complement of the drizzle's warm·stab gate. Without it a saturated column that does not rise and
        // is either below freezing or unstable has no sink at all (Pls needs w > 0, drizzle needs warm and stable
        // cloud, Ec is zero at RH 1), so the nudge and advection keep it supersaturated and its cloud water grows
        // without bound. Same threshold Cdz as the drizzle; limited to the cloud left after Pls and Pdz; booked with
        // the ground stratiform, so its phase is decided at deposit time like any stratiform.
        double warm = AtmosMath.smooth((AtmosMath.clamp(col.ts, -T_BOUND, T_BOUND) - 1) / 3);
        double stab = 1 - AtmosMath.smooth((AtmosMath.clamp(col.bu, -T_BOUND, T_BOUND) + 1) / 3);
        double cdz = SHALLOW_THRESHOLD_BASE + SHALLOW_THRESHOLD_CONTINENTAL * (1 - AtmosMath.clamp(col.air, 0, 1));
        double psh = (1 - deep) * (1 - warm * stab) * Math.max(0, col.c - cdz) * gate * Math.min(1.0, ticks * showerRate / SHALLOW_TICKS);
        psh = Math.min(psh, Math.max(0, col.c - pls - produced));
        if (!(psh > 0)) psh = 0;

        // WX-4: shallow precipitation evaporates to vapour unless the column is deep or the cloud is ice-phase (cold): only
        // snow from cold shallow cloud and the deep columns' water reach the ground; a warm shallow shower returns to Q.
        double pshGround = psh * Math.max(Math.max(1 - warm, deep), AtmosMath.smooth((col.c - SHALLOW_RAINOUT) / 1.0));
        double pshVapour = psh - pshGround;
        col.c = Math.max(0, col.c - pls - produced - psh);
        col.q += virga + evaporated + pshVapour;
        col.pls = pls;
        col.psh = pshGround;
        col.virga = virga;
        col.groundStratiform = pls - virga + pshGround;
        col.pdz = produced;
        col.drizzleEvaporation = evaporated;
        col.groundDrizzle = ground;

        double ec = 0;
        if (col.w <= 0) {
            ec = col.c * dry * Math.min(1.0, ticks / CLOUD_EVAP_TICKS);
            col.c -= ec;
            col.q += ec;
        }
        col.cloudEvaporation = ec;

        double hd = col.h * Math.min(1.0, ticks / HIGH_DECAY_TICKS);
        col.h -= hd;
        col.q += hd;
        col.highDecay = hd;
    }

    /**
     * The per-cell diagnostics of 2.6 and 2.6.1 from the column after {@link #condense}: {@code RH} (end of step), the dew
     * point, {@code zLCL}, {@code zLCLeff} (lowered by the ground stratiform plus drizzle rate), {@code zTrop},
     * {@code zEL} (from the step's {@code Bu}), the cloud covers and low type ({@link AtmosMicrophysics#cloudTypes}) and the
     * layer stack ({@link CloudGeometry#layers}) at the mean surface. Heights are absolute Y with no build-range clamp; the
     * stack goes through the tropopause lid, and {@code layers.capped} counts the heights it moved.
     *
     * <p>Choices the design leaves open: the fog strength passed to the layer table is 1 while the fog flag of 2.6 holds
     * (the layer depth comes from RH inside {@link CloudGeometry#layers}); a column is "over water or a coast" for
     * advection fog when its water fraction exceeds {@link #OVER_WATER}; the server has no local ground, so the stack is
     * built with the ground at the mean surface ({@code groundY = h̄}, the value the layer table takes for NaN, passed
     * explicitly so that {@code layers.clamped} counts real clamps only).
     */
    public static void diagnose(Column col, int span, boolean daylight) {
        double ticks = Math.max(1, span);
        double rh = AtmosMath.rh(col.q, col.ts);
        col.rh = rh;
        col.td = CloudGeometry.dewPoint(col.ts, rh);
        col.lcl = CloudGeometry.lclBlocks(col.ts, rh);
        double stratRate = Math.max(0, col.groundStratiform) / ticks;
        double rate = stratRate + Math.max(0, col.groundDrizzle) / ticks;
        col.lclEff = CloudGeometry.lclEffective(col.lcl, rate);
        col.trop = CloudGeometry.tropopause(col.tDay);
        col.el = CloudGeometry.equilibriumLevel(col.bu, col.tDay);
        boolean sstBelowTs = col.water > OVER_WATER && col.sst < col.ts;
        AtmosMicrophysics.cloudTypes(col.c, rh, col.bu, col.w, col.h, daylight, col.land, col.wind, !daylight,
                sstBelowTs, stratRate, col.lcl, col.types);
        AtmosMicrophysics.CloudTypes t = col.types;
        CloudGeometry.layers(col.hMeanY, col.lcl, col.lclEff, col.c, col.h, col.bu, t.cloudSt(), t.cloudCu(),
                t.cloudMid(), t.cloudHigh(), stratRate, col.tDay, t.fog() ? 1.0 : 0.0, rh, col.hMeanY,
                col.water > OVER_WATER, col.layers);
    }

    // ---- phase helpers (2.6) ---------------------------------------------------------------------------------------

    /**
     * The column temperature at a model cell {@code Tcol = Ts + Γ·(h̄ − h_m)} (2.6): the surface air carried from the
     * cell's mean surface to the model cell's height with the lapse {@link #GAMMA}.
     */
    public static double columnTemperature(double tsBilinear, double hMeanBilinear, double modelHeight) {
        return tsBilinear + GAMMA * (hMeanBilinear - modelHeight);
    }

    /** Rain fraction {@code fr = smooth((Tcol + 2)/4)}: snow below −2 °C, rain above +2 °C (2.6). NaN gives 0. */
    public static double rainFraction(double tcol) {
        return AtmosMath.smooth((tcol + 2) / 4);
    }

    /**
     * The warm-nose freezing-rain flag {@code fz = (Ta + 13 > 1) ∧ (Tcol < 0)} (2.6): a warm layer aloft over freezing
     * ground. {@code taBilinear} is the upper air at the point, {@code Ta + 13} the warm layer's temperature. False for NaN.
     */
    public static boolean freezing(double taBilinear, double tcol) {
        return taBilinear + 13 > 1 && tcol < 0;
    }

    /** The liquid fraction at deposit time: 1 under freezing rain, else {@link #rainFraction} (2.6). */
    public static double liquidFraction(double taBilinear, double tcol) {
        return freezing(taBilinear, tcol) ? 1.0 : rainFraction(tcol);
    }

    // ---- climate of a step ------------------------------------------------------------------------------------------

    /** The climatology of 2.1 per atmos cell for one step. */
    public static final class Climate {
        public final double[] tDay, tclimS, taClim, qClim, sstClim;
        /** The weather tick and sun tick the climate was taken at. */
        public final long weatherTick, sunTick;

        private Climate(int n, long weatherTick, long sunTick) {
            tDay = new double[n];
            tclimS = new double[n];
            taClim = new double[n];
            qClim = new double[n];
            sstClim = new double[n];
            this.weatherTick = weatherTick;
            this.sunTick = sunTick;
        }

        /**
         * The climate at {@code weatherTick} and {@code sunTick}. {@code cloudLowPrev} damps the diurnal swing (2.1); null
         * means no low cloud.
         */
        public static Climate of(AtmosStatics statics, long weatherTick, long sunTick, float[] cloudLowPrev) {
            return of(statics, weatherTick, sunTick, cloudLowPrev, 1);
        }

        /** {@link #of(AtmosStatics, long, long, float[])} in {@code threads} row bands (each cell is independent). */
        public static Climate of(AtmosStatics statics, long weatherTick, long sunTick, float[] cloudLowPrev,
                                 int threads) {
            Objects.requireNonNull(statics, "statics");
            int n = statics.count();
            Climate k = new Climate(n, weatherTick, sunTick);
            int rowLength = statics.grid().n();
            RowBands.run(statics.grid().n(), threads, (z0, z1) -> {
                for (int i = z0 * rowLength; i < Math.min(n, z1 * rowLength); i++) {
                    double tDay = AtmosClimatology.tDay(statics.tModel(i), statics.latC(i), weatherTick);
                    double low = cloudLowPrev == null || i >= cloudLowPrev.length ? 0 : cloudLowPrev[i];
                    double tcs = AtmosClimatology.tclimS(tDay, statics.landFrac(i), low, sunTick);
                    k.tDay[i] = tDay;
                    k.tclimS[i] = tcs;
                    k.taClim[i] = AtmosClimatology.taClim(tDay);
                    k.qClim[i] = AtmosClimatology.qClim(statics.moisture(i), tcs);
                    k.sstClim[i] = AtmosClimatology.sstClim(tDay);
                }
            });
            return k;
        }
    }

    // ---- step 3: advection and the water fixer -----------------------------------------------------------------------

    /** What {@link #advect} did: the fixer's scale factors (1 when nothing changed) and the invalid-input count. */
    public record AdvectionReport(double scaleQ, double scaleC, double scaleH, double boundaryFlux,
                                  double fixerCorrection, int invalid, int unreachable) {}

    /**
     * Step 3 of 2: advects {@code Ts}, {@code Q} and {@code A} by {@code V_low}, {@code Ta} and {@code C} by
     * {@code V_steer}, {@code H} by {@code 1.4·V_steer}, for {@code span/20} seconds. The two temperatures travel as
     * {@code T + Γ·surfaceY} (their sea-level equivalents with the lapse of 1.1) and are converted back at the arrival
     * cell, so air leaving a plateau warms by the lapse instead of chilling the lowland it reaches, with the ghost climatology at a
     * BOUNDED edge ({@code Tclim_s}, {@code Qclim}, the edge cell's water fraction for {@code A}, {@code Taclim}, 0 for
     * {@code C} and {@code H}). Then the water fixer scales {@code Q}, {@code C} and {@code H} separately to their targets
     * ({@link #boundaryFlux}, {@link #fix}) and books {@link WaterBudget.Term#BOUNDARY_FLUX},
     * {@link WaterBudget.Term#FIXER_CORRECTION} and {@link WaterBudget.Term#FIXER_RESIDUAL}.
     */
    public static AdvectionReport advect(AtmosState state, AtmosStatics statics, Climate clim, double[] lowX,
                                         double[] lowZ, double[] steerX, double[] steerZ, int span,
                                         WaterBudget budget, int threads) {
        return advect(state, statics, clim, lowX, lowZ, steerX, steerZ, span, budget, threads, AtmosMotion.UNSCALED);
    }

    /**
     * {@link #advect} with the weather-motion scale (AtmosMotion): {@code C}, {@code H} (1.4 times) and {@code Ta} travel
     * with {@code motionScale · V_steer}; {@code Ts}, {@code Q} and {@code A} keep {@code V_low}. A scale of exactly 1
     * is the unscaled step.
     */
    public static AdvectionReport advect(AtmosState state, AtmosStatics statics, Climate clim, double[] lowX,
                                         double[] lowZ, double[] steerX, double[] steerZ, int span,
                                         WaterBudget budget, int threads, double motionScale) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(statics, "statics");
        Objects.requireNonNull(clim, "clim");
        Objects.requireNonNull(budget, "budget");
        AtmosTopology topo = statics.topology();
        AtmosGrid grid = statics.grid();
        int n = grid.count();
        if (state.count() != n || clim.tDay.length != n) throw new IllegalArgumentException("state is laid over another grid");
        double seconds = Math.max(0, span) / 20.0;
        double area = grid.areaBlocks2();
        if (motionScale != 1.0) {
            double[] mx = new double[n], mz = new double[n];
            for (int i = 0; i < n; i++) {
                mx[i] = motionScale * steerX[i];
                mz[i] = motionScale * steerZ[i];
            }
            steerX = mx;
            steerZ = mz;
        }
        double[] hx = new double[n], hz = new double[n];
        for (int i = 0; i < n; i++) {
            hx[i] = 1.4 * steerX[i];
            hz[i] = 1.4 * steerZ[i];
        }
        float[] gTs = toFloat(clim.tclimS), gTa = toFloat(clim.taClim), gQ = toFloat(clim.qClim);
        float[] gAir = new float[n];
        for (int i = 0; i < n; i++) gAir[i] = (float) AtmosMath.clamp(statics.waterFrac(i), 0, 1);

        // Temperatures travel as their sea-level equivalents T + Γ·surfaceY, so air that crosses a ridge or leaves a plateau
        // warms or cools with the lapse of 1.1 instead of carrying a mountain's surface temperature to the sea.
        double[] lapse = new double[n];
        for (int i = 0; i < n; i++) lapse[i] = GAMMA * statics.surfaceY(i);
        int invalid = 0;
        invalid += advectLapsed(state.ts, gTs, lapse, lowX, lowZ, seconds, topo, threads);
        invalid += advectLapsed(state.ta, gTa, lapse, steerX, steerZ, seconds, topo, threads);
        invalid += AtmosAdvection.advect(state.air, state.air, lowX, lowZ, seconds, topo, gAir, threads);

        double[] scale = new double[3];
        double flux = 0, correction = 0;
        int unreachable = 0;
        float[][] fields = {state.q, state.c, state.h};
        float[][] ghosts = {gQ, null, null};
        double[][] ux = {lowX, steerX, hx}, uz = {lowZ, steerZ, hz};
        float[] tmp = new float[n];
        BudgetTap tap = TAP.get();
        double[][] tapAdv = null, tapOut = null;
        if (tap != null && tap.count == n) {
            tapAdv = new double[][] {tap.advQ, tap.advC, tap.advH};
            tapOut = new double[][] {tap.edgeOutQ, tap.edgeOutC, tap.edgeOutH};
            java.util.Arrays.fill(tap.edgeInQ, 0.0);
            for (int f = 0; f < 3; f++) {
                java.util.Arrays.fill(tapOut[f], 0.0);
                for (int i = 0; i < n; i++) tapAdv[f][i] = fields[f][i];
            }
        }
        for (int f = 0; f < 3; f++) {
            float[] field = fields[f];
            double pre = total(field, area);
            if (tapAdv != null) {
                edgeFlux(field, ghosts[f], ux[f], uz[f], seconds, topo, area, f == 0 ? tap.edgeInQ : null, tapOut[f]);
            }
            double inflow = boundaryFlux(field, ghosts[f], ux[f], uz[f], seconds, topo);
            invalid += AtmosAdvection.advect(field, tmp, ux[f], uz[f], seconds, topo, ghosts[f], threads);
            double post = total(tmp, area);
            double target = pre + inflow;
            Fixed fx = fix(tmp, target, area);
            System.arraycopy(tmp, 0, field, 0, n);
            double stored = total(field, area);
            if (!fx.reached()) unreachable++;
            scale[f] = fx.scale();
            flux += inflow;
            correction += fx.target() - post;
            budget.add(WaterBudget.Term.BOUNDARY_FLUX, inflow);
            budget.add(WaterBudget.Term.FIXER_CORRECTION, fx.target() - post);
            // What the fixer could not deliver: the stored total against pre + inflow (float32 storage, a target below 0
            // or a field with nothing to scale).
            budget.add(WaterBudget.Term.FIXER_RESIDUAL, stored - (pre + inflow));
            if (tapAdv != null) for (int i = 0; i < n; i++) tapAdv[f][i] = field[i] - tapAdv[f][i];
        }
        return new AdvectionReport(scale[0], scale[1], scale[2], flux, correction, invalid, unreachable);
    }

    /** Advects a temperature as {@code T + lapse} (ghost likewise) and converts it back, in place. */
    private static int advectLapsed(float[] field, float[] ghost, double[] lapse, double[] vx, double[] vz,
                                    double seconds, AtmosTopology topo, int threads) {
        int n = lapse.length;
        float[] theta = new float[n], ghostTheta = new float[n];
        for (int i = 0; i < n; i++) {
            theta[i] = (float) (field[i] + lapse[i]);
            ghostTheta[i] = (float) (ghost[i] + lapse[i]);
        }
        int invalid = AtmosAdvection.advect(theta, theta, vx, vz, seconds, topo, ghostTheta, threads);
        for (int i = 0; i < n; i++) field[i] = (float) (theta[i] - lapse[i]);
        return invalid;
    }

    /** What {@link #fix} did: the target it aimed for (never negative), the factor it applied, and whether it got there. */
    public record Fixed(double target, double scale, boolean reached) {}

    /**
     * The water fixer of 2.3 for one field, in place: scales every value by {@code target / total} so the field's total
     * ({@code area · Σ}) equals {@code target}. A negative target is taken as 0; a field with no water (or a non-finite
     * total) cannot be scaled and is left as it is ({@code reached} false). Values are stored as {@code float32}; the
     * caller measures the stored total.
     */
    public static Fixed fix(float[] field, double target, double area) {
        double t = target;
        boolean reached = true;
        if (!(t >= 0)) {
            t = 0;
            reached = false;
        }
        double now = total(field, area);
        if (!(now > 0) || !Double.isFinite(now)) {
            return new Fixed(t, 1.0, reached && t == now);
        }
        double s = t / now;
        if (s == 1.0) return new Fixed(t, 1.0, reached);
        for (int i = 0; i < field.length; i++) field[i] = (float) (field[i] * s);
        return new Fixed(t, s, reached);
    }

    /**
     * Net inflow (mm·block²) of one water field across the edges of a BOUNDED map during {@code seconds}:
     * {@code Σ_edge V_n·X·Δ·seconds}, where {@code V_n} is the inward normal wind of an edge cell's outer face, {@code X}
     * the edge cell's value when the air leaves (outflow) and the ghost climatology when it enters (inflow; a null ghost
     * is 0). A corner cell has two outer faces. Zero on a WRAPPED map.
     */
    public static double boundaryFlux(float[] field, float[] ghost, double[] vx, double[] vz, double seconds,
                                      AtmosTopology topo) {
        if (topo.wrapped()) return 0;
        AtmosGrid g = topo.grid();
        int n = g.n();
        double width = g.cellWidth();
        double flux = 0;
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                if (x != 0 && x != n - 1 && z != 0 && z != n - 1) continue;
                int i = topo.cellOrMinusOne(x, z);
                double inside = finiteOr0(field[i]);
                double outside = ghost == null ? 0 : finiteOr0(ghost[i]);
                double u = finiteOr0(vx[i]), v = finiteOr0(vz[i]);
                if (x == 0) flux += faceFlux(u, inside, outside);        // inward normal +x
                if (x == n - 1) flux += faceFlux(-u, inside, outside);   // inward normal -x
                if (z == 0) flux += faceFlux(v, inside, outside);        // inward normal +z
                if (z == n - 1) flux += faceFlux(-v, inside, outside);   // inward normal -z
            }
        }
        return flux * width * Math.max(0, seconds);
    }

    /** Upwind flux through one outer face with inward normal speed {@code vin}: inflow carries the ghost value. */
    private static double faceFlux(double vin, double inside, double outside) {
        return vin > 0 ? vin * outside : vin * inside;
    }

    /** {@code area · Σ field} in index order, in {@code double}. */
    public static double total(float[] field, double area) {
        double s = 0;
        for (float v : field) s += v;
        return s * area;
    }

    // ---- the budget tap (task T29d) -------------------------------------------------------------------------------

    /**
     * An opt-in, write-only record of the per-cell water and lift terms of one step that the step does not otherwise keep
     * (task T29d, the evidence of {@code AtmosWaterBudgetMain}): the change of {@code Q}, {@code C} and {@code H} by step 3
     * (advection plus the water fixer), the BOUNDED edge flux of each, the vapour each atmos cell gave to convective cells,
     * the step's {@code Qclim}, and the terms of the forced lift of 2.4 before the soft limit. Installed on the stepping
     * thread with {@link #tap(BudgetTap)}; while none is installed (every real run) nothing is recorded and no result
     * changes, and with one installed no result changes either: the step only writes into it, never reads it.
     *
     * <p>Water amounts are mm over the atmos cell (the depth), except {@link #inflowVolume}, which is mm·block² as the
     * cells book it. Lift terms are m/s. {@link #clear} zeroes every array; the advection, edge, {@code Qclim} and lift
     * arrays are overwritten by each step, the inflow is added to.
     */
    public static final class BudgetTap {
        public final int count;
        /** Change of {@code Q}, {@code C}, {@code H} by advection and the fixer (step 3), mm over the cell. */
        public final double[] advQ, advC, advH;
        /**
         * BOUNDED edge flux during step 3, mm over the cell: the vapour that entered with the ghost climatology, and the
         * vapour, cloud water and high cloud that left (zero inside the map and on a WRAPPED map).
         */
        public final double[] edgeInQ, edgeOutQ, edgeOutC, edgeOutH;
        /** {@code Qclim} of the step (2.1), mm. */
        public final double[] qClim;
        /**
         * The forced-lift terms of 2.4 before the soft limit, m/s: convergence {@code 250·(−div V_low)}, orographic
         * {@code V_low·∇h̃}, frontal {@code 30·|V_low·∇θs|}, the synoptic systems {@code Σ Lsys}, the subsidence rings of the
         * convective cells, the perturbations, and the static lift of the moisture field ({@link #moistureLift}).
         */
        public final double[] wConv, wOro, wFront, wSys, wRing, wPert, wMoist;
        /** Vapour drawn into convective cells from each atmos cell (2.8 item 5), mm·block². */
        public final double[] inflowVolume;
        /**
         * The column's vapour (mm) and surface air (°C) as the column physics loads them (after advection), and both after
         * the sources of 2.5, just before {@link #condense}: the evidence of which source took {@code Q} over
         * {@code Qs(Ts)} (T29d fix round 1).
         */
        public final double[] qLoad, tsLoad, qSources, tsSources;
        /** The large-scale vertical motion {@code w_ls} of the moisture exchange after the soft limit, m/s (T29f). */
        public final double[] wLs;
        /**
         * The convergence lift split (T29b1 evidence), m/s, {@code gRef}-scaled like {@link #wConv}: the climatological
         * wind's part {@code 250·(−div Vclim)} and the rest {@code 250·(−div(V_low − Vclim))} (systems, thermal breeze,
         * perturbations). Whether or not the climatological part is in {@code w} ({@link #CLIMATE_CONVERGENCE}); without a
         * {@code Vclim} the whole convergence is the rest.
         */
        public final double[] wConvClim, wConvRest;

        public BudgetTap(int count) {
            int n = Math.max(0, count);
            this.count = n;
            advQ = new double[n];
            advC = new double[n];
            advH = new double[n];
            edgeInQ = new double[n];
            edgeOutQ = new double[n];
            edgeOutC = new double[n];
            edgeOutH = new double[n];
            qClim = new double[n];
            wConv = new double[n];
            wOro = new double[n];
            wFront = new double[n];
            wSys = new double[n];
            wRing = new double[n];
            wPert = new double[n];
            wMoist = new double[n];
            inflowVolume = new double[n];
            qLoad = new double[n];
            tsLoad = new double[n];
            qSources = new double[n];
            tsSources = new double[n];
            wLs = new double[n];
            wConvClim = new double[n];
            wConvRest = new double[n];
        }

        /** Zeroes every array. */
        public void clear() {
            for (double[] a : new double[][] {advQ, advC, advH, edgeInQ, edgeOutQ, edgeOutC, edgeOutH, qClim, wConv, wOro,
                    wFront, wSys, wRing, wPert, wMoist, inflowVolume, qLoad, tsLoad, qSources, tsSources, wLs, wConvClim,
                    wConvRest}) {
                java.util.Arrays.fill(a, 0.0);
            }
        }
    }

    private static final ThreadLocal<BudgetTap> TAP = new ThreadLocal<>();

    /** Installs {@code tap} on the calling thread (null removes it). Only a diagnostic tool installs one. */
    public static void tap(BudgetTap tap) {
        if (tap == null) TAP.remove(); else TAP.set(tap);
    }

    /** The tap installed on the calling thread, or null. */
    static BudgetTap tap() {
        return TAP.get();
    }

    /**
     * Records {@code volume} (mm·block²) of vapour drawn from atmos cell {@code cell} into a convective cell, when a tap is
     * installed on the calling thread and the cell is inside it; otherwise does nothing. Called by {@link AtmosCells} at
     * its inflow update (the one diagnostic line T29d may add there).
     */
    static void tapInflow(int cell, double volume) {
        BudgetTap t = TAP.get();
        if (t != null && cell >= 0 && cell < t.count) t.inflowVolume[cell] += volume;
    }

    /** The per-cell BOUNDED edge flux of one field for the tap, mm over the cell (inflow carries the ghost value). */
    private static void edgeFlux(float[] field, float[] ghost, double[] vx, double[] vz, double seconds,
                                 AtmosTopology topo, double area, double[] in, double[] outflow) {
        if (topo.wrapped()) return;
        AtmosGrid g = topo.grid();
        int n = g.n();
        double k = g.cellWidth() * Math.max(0, seconds) / area;
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                if (x != 0 && x != n - 1 && z != 0 && z != n - 1) continue;
                int i = topo.cellOrMinusOne(x, z);
                double inside = finiteOr0(field[i]);
                double outside = ghost == null ? 0 : finiteOr0(ghost[i]);
                double u = finiteOr0(vx[i]), v = finiteOr0(vz[i]);
                double[] vin = {x == 0 ? u : Double.NaN, x == n - 1 ? -u : Double.NaN,
                        z == 0 ? v : Double.NaN, z == n - 1 ? -v : Double.NaN};
                for (double s : vin) {
                    if (Double.isNaN(s)) continue;
                    if (s > 0) {
                        if (in != null) in[i] += s * outside * k;
                    } else {
                        outflow[i] += -s * inside * k;
                    }
                }
            }
        }
    }

    // ---- steps 4 to 6 over the grid ------------------------------------------------------------------------------

    /**
     * Per-cell diagnostics written by {@link #physics} (1.3, 2.4 to 2.6.1). Float arrays per atmos cell in grid order.
     * Heights are absolute Y with no build-range clamp (revision 2); {@code capped} is the per-cell count of heights the
     * tropopause lid moved ({@code Layers.capped}) and {@code clamped} the per-cell guard count, both kept for the soak.
     */
    public static final class Diagnostics {
        public final int count;
        /** Forced lift, heating lift, cap (m/s); RH (end of step, unclamped ratio); {@code Bu} (°C); CAPE (J/kg). */
        public final float[] w, wh, wcin, rh, bu, cape;
        /**
         * Divergence of {@code V_low} (1/s) and {@code |∇(Ts + Γ·surfaceY)|} (°C per block, the sea-level-equivalent
         * gradient the frontal lift uses), for the frontal diagnostic of 2.7.
         */
        public final float[] divLow, gradTs;
        /** Dew point (°C); {@code zLCL}, {@code zLCLeff}, {@code zEL}, {@code zTrop} in blocks above {@code h̄}. */
        public final float[] td, lcl, lclEff, el, trop;
        /** {@code Tday} (°C, 4.3) and the column's tropopause lid {@code h̄ + zTrop + 30} (absolute Y). */
        public final float[] tDay, lidY;
        /** Cloud covers of 2.6, each in [0, 1]. */
        public final float[] cloudSt, cloudCu, cloudLow, cloudMid, cloudHigh;
        /** Ground stratiform and ground drizzle of the step (mm over the cell, raw, before the controller). */
        public final float[] stratiform, drizzle;
        /**
         * The same ground stratiform and drizzle in {@code double}, exactly the amounts booked in the water budget, so the
         * ledger receives the very water the column lost (the float arrays above are for display).
         */
        public final double[] stratiformMm, drizzleMm;
        /**
         * The vapour relaxation {@code N = (Qclim − Q)·span/τ_Q} of 2.5 (signed, mm over the cell), exactly the amount
         * booked as {@link WaterBudget.Term#NUDGE} (task T29m: the soak's nudge share of criterion 2 over land). A
         * diagnostic only: nothing in the step reads it.
         */
        public final double[] nudgeMm;
        /**
         * Ocean and lake evaporation {@code E_o} and land evapotranspiration {@code ET} of 2.5 (mm over the cell), exactly the
         * amounts booked as {@link WaterBudget.Term#OCEAN_EVAPORATION} and {@link WaterBudget.Term#LAND_ET} (task T29d: the
         * per-cell water budget of {@code AtmosWaterBudgetMain}). Diagnostics only: nothing in the step reads them.
         */
        public final double[] evaporationMm, etMm;
        /**
         * The large-scale moisture exchange of the step (T29f, signed, mm over the cell), exactly the amount booked as
         * {@link WaterBudget.Term#EXCHANGE}. A diagnostic: nothing in the step reads it.
         */
        public final double[] exchangeMm;
        /** What the exchange of the step did over the whole grid (null before the first step). */
        public Exchange exchange;
        /**
         * Condensation, deep autoconversion {@code Pls}, the shallow precipitation {@code Psh} (deviation 5), drizzle
         * produced {@code Pdz}, virga, cloud evaporation (mm).
         */
        public final float[] condensation, pls, psh, pdz, virga, cloudEvaporation;
        /** Cell-mean phase ({@code Tcol = Ts}): rain fraction and the freezing-rain flag. */
        public final float[] rainFrac;
        public final boolean[] freezing, fog;
        public final AtmosMicrophysics.LowType[] lowType;
        /** The layer stack of 2.6.1, absolute Y; an absent layer has base = top = the mean surface. */
        public final float[] fogBaseY, fogTopY, stratusBaseY, stratusTopY, cumulusBaseY, cumulusTopY;
        public final float[] midBaseY, midTopY, highBaseY, highTopY;
        /** Layer presence bits: {@link #FOG_ON}, {@link #STRATUS_ON}, {@link #CUMULUS_ON}, {@link #MID_ON}, {@link #NIMBO}, {@link #HIGH_ON}. */
        public final byte[] layerFlags;
        /**
         * Per-cell lid moves, clamps (inputs plus the numeric output guard, {@code Layers.clamped}) and the guard's share of
         * those ({@code Layers.guarded}) of the layer stack.
         */
        public final int[] capped, clamped, guarded;
        /**
         * Step totals: lid moves, clamps (inputs and guard), guard clamps alone, non-finite or out-of-range inputs
         * replaced, drizzle limited by cloud.
         */
        public int cappedTotal, clampedTotal, guardedTotal, invalid, drizzleLimited;
        /** The span of the step the arrays describe, ticks. */
        public int span;

        public static final byte FOG_ON = 1, STRATUS_ON = 2, CUMULUS_ON = 4, MID_ON = 8, NIMBO = 16, HIGH_ON = 32;

        public Diagnostics(int count) {
            int n = Math.max(0, count);
            this.count = n;
            w = new float[n];
            wh = new float[n];
            wcin = new float[n];
            rh = new float[n];
            bu = new float[n];
            cape = new float[n];
            divLow = new float[n];
            gradTs = new float[n];
            td = new float[n];
            lcl = new float[n];
            lclEff = new float[n];
            el = new float[n];
            trop = new float[n];
            tDay = new float[n];
            lidY = new float[n];
            cloudSt = new float[n];
            cloudCu = new float[n];
            cloudLow = new float[n];
            cloudMid = new float[n];
            cloudHigh = new float[n];
            stratiform = new float[n];
            drizzle = new float[n];
            stratiformMm = new double[n];
            drizzleMm = new double[n];
            nudgeMm = new double[n];
            evaporationMm = new double[n];
            etMm = new double[n];
            exchangeMm = new double[n];
            condensation = new float[n];
            pls = new float[n];
            psh = new float[n];
            pdz = new float[n];
            virga = new float[n];
            cloudEvaporation = new float[n];
            rainFrac = new float[n];
            freezing = new boolean[n];
            fog = new boolean[n];
            lowType = new AtmosMicrophysics.LowType[n];
            java.util.Arrays.fill(lowType, AtmosMicrophysics.LowType.NONE);
            fogBaseY = new float[n];
            fogTopY = new float[n];
            stratusBaseY = new float[n];
            stratusTopY = new float[n];
            cumulusBaseY = new float[n];
            cumulusTopY = new float[n];
            midBaseY = new float[n];
            midTopY = new float[n];
            highBaseY = new float[n];
            highTopY = new float[n];
            layerFlags = new byte[n];
            capped = new int[n];
            clamped = new int[n];
            guarded = new int[n];
        }

        /** Ground stratiform plus drizzle rate of cell {@code i}, mm per tick (raw). */
        public double rate(int i) {
            return (stratiform[i] + (double) drizzle[i]) / Math.max(1, span);
        }

        /**
         * Copies the column's share of the frame diagnostics (4.3) into {@code out}: the cloud covers, RH (clamped to
         * [0, 1]), CAPE, the mean surface (the air's lower boundary {@link AtmosStatics#surfaceY}, which every height of
         * the column is measured from), {@code zLCL}, {@code zEL}, {@code Tday}, the fog flag, the low type, the
         * cell-mean rain fraction and freezing flag, and the column's drizzle share. The delivered precipitation, the wind
         * and the pressure are the stepper's (T19), which also folds convective cells into the rates.
         */
        public void copyInto(AtmosDiagnostics out, AtmosStatics statics) {
            int n = Math.min(count, out.count);
            for (int i = 0; i < n; i++) {
                out.cloudLow[i] = cloudLow[i];
                out.cloudMid[i] = cloudMid[i];
                out.cloudHigh[i] = cloudHigh[i];
                out.rh[i] = (float) AtmosMath.clamp(rh[i], 0, 1);
                out.cape[i] = cape[i];
                out.hMeanY[i] = statics.surfaceY(i);
                out.lcl[i] = lcl[i];
                out.el[i] = el[i];
                out.tDay[i] = tDay[i];
                out.fog[i] = fog[i];
                out.lowType[i] = lowType[i];
                out.rainFrac[i] = rainFrac[i];
                out.freezing[i] = freezing[i];
                double total = (double) stratiform[i] + drizzle[i];
                out.drizzleShare[i] = total > 0 ? (float) (drizzle[i] / total) : 0f;
            }
        }
    }

    /**
     * Steps 4 to 6 of 2 over the grid, after {@link #advect}: the lift field, then for each atmos cell in index order the
     * column's buoyancy, sources, condensation and diagnostics; the results are stored in the state as {@code float32}.
     * Books ocean evaporation, land ET, nudge, the raw stratiform and drizzle deposits, the float32 rounding of
     * {@code Q + C + H}, every transfer, and the soil bucket's ET and rounding in {@code budget}.
     *
     * @param lowX  {@code V_low} x per atmos cell, m/s (from {@link AtmosWind#diagnose})
     * @param lowZ  {@code V_low} z per atmos cell, m/s
     * @param span  ticks of the step (100, or 400 in fast catch-up)
     */
    public static void physics(AtmosState state, AtmosStatics statics, Climate clim, double[] lowX, double[] lowZ,
                               int span, WaterBudget budget, Diagnostics out) {
        physics(state, statics, clim, lowX, lowZ, span, budget, out, 1);
    }

    /** The water-budget terms one column books, in the order it books them (slots 0 and 1 only when they apply). */
    private static final WaterBudget.Term[] BOOKED = {
            WaterBudget.Term.SANITIZED, WaterBudget.Term.SOIL_ROUNDING,
            WaterBudget.Term.OCEAN_EVAPORATION, WaterBudget.Term.LAND_ET, WaterBudget.Term.NUDGE, WaterBudget.Term.SOIL_ET,
            WaterBudget.Term.STRATIFORM_DEPOSIT, WaterBudget.Term.DRIZZLE_DEPOSIT, WaterBudget.Term.CONDENSATION,
            WaterBudget.Term.ICE_TO_HIGH, WaterBudget.Term.VIRGA, WaterBudget.Term.DRIZZLE_EVAPORATION,
            WaterBudget.Term.CLOUD_EVAPORATION, WaterBudget.Term.HIGH_DECAY,
            WaterBudget.Term.ROUNDING, WaterBudget.Term.SOIL_ROUNDING, WaterBudget.Term.EXCHANGE};
    private static final int SLOTS = BOOKED.length;
    /** Per-cell flags of the banded run: the two conditional bookings and the drizzle limit. */
    private static final byte BOOK_SANITIZED = 1, BOOK_SOIL_LOAD = 2, DRIZZLE_LIMITED = 4;

    /**
     * {@link #physics(AtmosState, AtmosStatics, Climate, double[], double[], int, WaterBudget, Diagnostics)} with the
     * columns computed in {@code threads} row bands (T19, 3.2). Each column reads and writes only its own cell, so the
     * bands are independent; every booking is recorded per cell and added to {@code budget} afterwards, sequentially in
     * index order and in the order one column books its terms, so every term is the same sum of the same numbers in the
     * same order whatever the band count, and the state, the diagnostics and the budget are bit-identical.
     */
    public static void physics(AtmosState state, AtmosStatics statics, Climate clim, double[] lowX, double[] lowZ,
                               int span, WaterBudget budget, Diagnostics out, int threads) {
        physics(state, statics, clim, lowX, lowZ, span, budget, out, threads, null);
    }

    /**
     * {@link #physics(AtmosState, AtmosStatics, Climate, double[], double[], int, WaterBudget, Diagnostics, int)} with the
     * perturbations' lift {@code Σ_pert w_pert} of 2.4 per atmos cell (m/s; the stepper fills it from
     * {@link Perturbations#liftAt}). It is added to the forced lift before the soft limit {@code 3·tanh(w/3)}; null, or a
     * zero entry, leaves that cell bit-identical to the call without it.
     */
    public static void physics(AtmosState state, AtmosStatics statics, Climate clim, double[] lowX, double[] lowZ,
                               int span, WaterBudget budget, Diagnostics out, int threads, double[] wPert) {
        physics(state, statics, clim, lowX, lowZ, span, budget, out, threads, wPert, null, null);
    }

    /**
     * {@link #physics(AtmosState, AtmosStatics, Climate, double[], double[], int, WaterBudget, Diagnostics, int, double[])}
     * with the step's climatological wind {@code Vclim} per atmos cell (m/s, the wind {@link AtmosWind#diagnose} built
     * {@code V_low} from; the stepper passes its {@link AtmosClimatology.VclimCache} values at the step's tick). The forced
     * lift then counts only {@link #CLIMATE_CONVERGENCE} of the climatological wind's convergence (T29b1). Null arrays give
     * the whole convergence of {@code V_low}.
     */
    public static void physics(AtmosState state, AtmosStatics statics, Climate clim, double[] lowX, double[] lowZ,
                               int span, WaterBudget budget, Diagnostics out, int threads, double[] wPert,
                               double[] climX, double[] climZ) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(statics, "statics");
        Objects.requireNonNull(clim, "clim");
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(out, "diagnostics");
        AtmosTopology topo = statics.topology();
        AtmosGrid grid = statics.grid();
        int n = grid.count();
        if (state.count() != n || clim.tDay.length != n || out.count != n || lowX.length < n || lowZ.length < n) {
            throw new IllegalArgumentException("arrays are laid over another grid");
        }
        double area = grid.areaBlocks2();
        boolean daylight = AtmosClimatology.daylight(clim.sunTick);
        out.span = span;
        out.cappedTotal = 0;
        out.clampedTotal = 0;
        out.guardedTotal = 0;
        out.invalid = 0;
        out.drizzleLimited = 0;

        double[] w = new double[n];
        double[] div = new double[n], gts = new double[n], wLs = new double[n];
        out.invalid += lift(state, statics, lowX, lowZ, wPert, w, div, gts, wLs, climX, climZ);
        BudgetTap installed = TAP.get();
        BudgetTap tap = installed != null && installed.count == n ? installed : null;
        if (tap != null) System.arraycopy(clim.qClim, 0, tap.qClim, 0, n);

        // The large-scale moisture exchange (T29f): a grid-wide pass before the columns, from the vapour and upper air as the
        // columns load them, so the planet's gain equals its loss; each column adds its share first in sources().
        // Sinking air dries toward RH_DRY·Qs(Ta); rising air gathers vapour up to r_c·Qs(Ts) (see exchange()).
        double[] qx = new double[n], qDry = new double[n], qWet = new double[n];
        for (int i = 0; i < n; i++) {
            qx[i] = loaded(state.q[i], 0, WATER_BOUND, clim.qClim[i]);
            qDry[i] = AtmosClimatology.RH_DRY * AtmosMath.qs(loaded(state.ta[i], -T_BOUND, T_BOUND, clim.taClim[i]));
            qWet[i] = CRITICAL_RH * AtmosMath.qs(loaded(state.ts[i], -T_BOUND, T_BOUND, clim.tclimS[i]));
        }
        double[] ex = out.exchangeMm;
        out.exchange = exchange(qx, qDry, qWet, wLs, span, ex);

        double[] book = new double[n * SLOTS];
        byte[] flags = new byte[n];
        int[] invalid = new int[n];
        int rowLength = grid.n();
        RowBands.run(grid.n(), threads, (z0, z1) -> {
            Column col = new Column();
            for (int i = z0 * rowLength; i < z1 * rowLength; i++) {
                column(col, i, state, statics, clim, lowX, lowZ, w, div, gts, ex, span, daylight, area, out, book, flags,
                        invalid, tap);
            }
        });
        // The reductions, sequentially in index order: each term sums the same numbers in the same order as a single
        // band would.
        for (int i = 0; i < n; i++) {
            int b = i * SLOTS;
            if ((flags[i] & BOOK_SANITIZED) != 0) budget.add(BOOKED[0], book[b]);
            if ((flags[i] & BOOK_SOIL_LOAD) != 0) budget.add(BOOKED[1], book[b + 1]);
            for (int s = 2; s < SLOTS; s++) budget.add(BOOKED[s], book[b + s]);
            if ((flags[i] & DRIZZLE_LIMITED) != 0) out.drizzleLimited++;
            out.invalid += invalid[i];
            out.cappedTotal += out.capped[i];
            out.clampedTotal += out.clamped[i];
            out.guardedTotal += out.guarded[i];
        }
    }

    /** One column of {@link #physics}: reads and writes cell {@code i} only; its bookings go to {@code book}. */
    private static void column(Column col, int i, AtmosState state, AtmosStatics statics, Climate clim, double[] lowX,
                               double[] lowZ, double[] w, double[] div, double[] gts, double[] ex, int span,
                               boolean daylight, double area, Diagnostics out, double[] book, byte[] flags, int[] invalid,
                               BudgetTap tap) {
        int b = i * SLOTS;
        double waterStored = (double) state.q[i] + (double) state.c[i] + (double) state.h[i];
        double soilStored = state.soil[i];
        col.invalid = 0;
        load(col, state, statics, clim, i);
        invalid[i] = col.invalid;
        AtmosGrid g = statics.grid();
        double duty = bandDuty(col.moisture);
        col.rainBand = rainBandFor(g, i, state.step, duty, bandDriftBlocks(state.step, span));
        col.condGain = condGainFor(col.rainBand, duty, col.moisture);
        col.releaseGate = releaseGateFor(col.rainBand, col.moisture);
        col.releaseTicks = releaseTicksFor(col.moisture);
        byte f = 0;
        // A stored value the input check replaced (non-finite or beyond its sanity bound) changes the water the step
        // starts from; book the change so the closure still holds (a non-finite start makes the closure NaN anyway).
        double waterLoaded = col.q + col.c + col.h;
        if (waterLoaded != waterStored) {
            book[b] = (waterLoaded - waterStored) * area;
            f |= BOOK_SANITIZED;
        }
        if (col.soil != soilStored) {
            book[b + 1] = (col.soil - soilStored) * col.land * area;
            f |= BOOK_SOIL_LOAD;
        }
        col.wind = StrictMath.hypot(finiteOr0(lowX[i]), finiteOr0(lowZ[i]));
        col.w = w[i];
        buoyancy(col);
        out.w[i] = (float) col.w;
        out.wh[i] = (float) col.wh;
        out.wcin[i] = (float) col.wcin;
        out.bu[i] = (float) col.bu;
        out.cape[i] = (float) col.cape;
        out.divLow[i] = (float) div[i];
        out.gradTs[i] = (float) gts[i];

        if (tap != null) {
            tap.qLoad[i] = col.q;
            tap.tsLoad[i] = col.ts;
        }
        col.exchange = ex[i];
        sources(col, span, daylight);
        if (tap != null) {
            tap.qSources[i] = col.q;
            tap.tsSources[i] = col.ts;
        }
        book[b + 16] = col.exchange * area;
        book[b + 2] = col.oceanEvaporation * area;
        book[b + 3] = col.landEt * area;
        book[b + 4] = col.nudge * area;
        book[b + 5] = col.landEt * area;
        out.nudgeMm[i] = col.nudge;
        out.evaporationMm[i] = col.oceanEvaporation;
        out.etMm[i] = col.landEt;

        condense(col, span);
        book[b + 6] = col.groundStratiform * area;
        book[b + 7] = col.groundDrizzle * area;
        book[b + 8] = col.condensation * area;
        book[b + 9] = col.iceToHigh * area;
        book[b + 10] = col.virga * area;
        book[b + 11] = col.drizzleEvaporation * area;
        book[b + 12] = col.cloudEvaporation * area;
        book[b + 13] = col.highDecay * area;
        if (col.drizzleLimited) f |= DRIZZLE_LIMITED;

        diagnose(col, span, daylight);
        store(col, state, statics, i, book, b, area);
        record(col, out, i);
        flags[i] = f;
    }

    /** Loads cell {@code i} of the state into the column; a non-finite or wild state value takes the climatology. */
    private static void load(Column col, AtmosState s, AtmosStatics st, Climate clim, int i) {
        col.land = AtmosMath.clamp(st.landFrac(i), 0, 1);
        col.water = AtmosMath.clamp(st.waterFrac(i), 0, 1);
        col.hMeanY = st.surfaceY(i);
        col.moisture = AtmosMath.clamp(finiteOr0(st.moisture(i)), 0, 1);
        col.tDay = clim.tDay[i];
        col.tclimS = clim.tclimS[i];
        col.taClim = clim.taClim[i];
        col.qClim = clim.qClim[i];
        col.sstClim = clim.sstClim[i];
        col.ts = checked(s.ts[i], -T_BOUND, T_BOUND, clim.tclimS[i], col);
        col.ta = checked(s.ta[i], -T_BOUND, T_BOUND, clim.taClim[i], col);
        col.q = checked(s.q[i], 0, WATER_BOUND, clim.qClim[i], col);
        col.c = checked(s.c[i], 0, WATER_BOUND, 0, col);
        col.h = checked(s.h[i], 0, WATER_BOUND, 0, col);
        col.air = checked(s.air[i], 0, 1, col.water, col);
        col.soil = checked(s.soil[i], 0, SOIL_MAX, 0, col);
        col.sst = checked(s.sst[i], -T_BOUND, T_BOUND, clim.sstClim[i], col);
    }

    /**
     * Stores the column into the state as float32 and records the rounding of the water and of the soil bucket in the
     * column's last two booking slots.
     */
    private static void store(Column col, AtmosState s, AtmosStatics st, int i, double[] book, int b, double area) {
        float q = (float) col.q, c = (float) col.c, h = (float) col.h;
        double rounding = ((double) q - col.q) + ((double) c - col.c) + ((double) h - col.h);
        book[b + 14] = rounding * area;
        s.q[i] = q;
        s.c[i] = c;
        s.h[i] = h;
        s.ts[i] = (float) col.ts;
        s.ta[i] = (float) col.ta;
        s.air[i] = (float) col.air;
        s.sst[i] = (float) col.sst;
        double land = AtmosMath.clamp(st.landFrac(i), 0, 1);
        float soil = (float) col.soil;
        book[b + 15] = ((double) soil - col.soil) * land * area;
        s.soil[i] = soil;
    }

    private static void record(Column col, Diagnostics out, int i) {
        out.rh[i] = (float) col.rh;
        out.td[i] = (float) col.td;
        out.lcl[i] = (float) col.lcl;
        out.lclEff[i] = (float) col.lclEff;
        out.el[i] = (float) col.el;
        out.trop[i] = (float) col.trop;
        out.tDay[i] = (float) col.tDay;
        AtmosMicrophysics.CloudTypes t = col.types;
        out.cloudSt[i] = (float) t.cloudSt();
        out.cloudCu[i] = (float) t.cloudCu();
        out.cloudLow[i] = (float) t.cloudLow();
        out.cloudMid[i] = (float) t.cloudMid();
        out.cloudHigh[i] = (float) t.cloudHigh();
        out.fog[i] = t.fog();
        out.lowType[i] = t.lowType();
        out.stratiform[i] = (float) col.groundStratiform;
        out.drizzle[i] = (float) col.groundDrizzle;
        out.stratiformMm[i] = col.groundStratiform;
        out.drizzleMm[i] = col.groundDrizzle;
        out.condensation[i] = (float) col.condensation;
        out.pls[i] = (float) col.pls;
        out.psh[i] = (float) col.psh;
        out.pdz[i] = (float) col.pdz;
        out.virga[i] = (float) col.virga;
        out.cloudEvaporation[i] = (float) col.cloudEvaporation;
        out.rainFrac[i] = (float) liquidFraction(col.ta, col.ts);
        out.freezing[i] = freezing(col.ta, col.ts);
        CloudGeometry.Layers l = col.layers;
        out.lidY[i] = (float) l.lidY;
        out.fogBaseY[i] = (float) l.fogBaseY;
        out.fogTopY[i] = (float) l.fogTopY;
        out.stratusBaseY[i] = (float) l.stratusBaseY;
        out.stratusTopY[i] = (float) l.stratusTopY;
        out.cumulusBaseY[i] = (float) l.cumulusBaseY;
        out.cumulusTopY[i] = (float) l.cumulusTopY;
        out.midBaseY[i] = (float) l.midBaseY;
        out.midTopY[i] = (float) l.midTopY;
        out.highBaseY[i] = (float) l.highBaseY;
        out.highTopY[i] = (float) l.highTopY;
        int flags = (l.fogOn ? Diagnostics.FOG_ON : 0) | (l.stratusOn ? Diagnostics.STRATUS_ON : 0)
                | (l.cumulusOn ? Diagnostics.CUMULUS_ON : 0) | (l.midOn ? Diagnostics.MID_ON : 0)
                | (l.midNimbo ? Diagnostics.NIMBO : 0) | (l.highOn ? Diagnostics.HIGH_ON : 0);
        out.layerFlags[i] = (byte) flags;
        out.capped[i] = l.capped;
        out.clamped[i] = l.clamped;
        out.guarded[i] = l.guarded;
    }

    /** The value {@link #checked} gives a stored value, without counting: the column's loaded value. */
    private static double loaded(float v, double lo, double hi, double fallback) {
        if (!Float.isFinite(v)) return fallback;
        if (v < lo || v > hi) return AtmosMath.clamp(v, lo, hi);
        return v;
    }

    private static double checked(float v, double lo, double hi, double fallback, Column col) {
        if (!Float.isFinite(v)) {
            col.invalid++;
            return fallback;
        }
        if (v < lo || v > hi) {
            col.invalid++;
            return AtmosMath.clamp(v, lo, hi);
        }
        return v;
    }

    // ---- step 4: the lift field ---------------------------------------------------------------------------------------

    /**
     * The forced lift {@code w} of 2.4 for every atmos cell, after the soft limit {@code 3·tanh(w/3)}:
     * {@code 250·(−div V_low) + V_low·∇h̃ + 30·|V_low·∇θs| + Σ_sys Lsys − Σ_cells 0.3·ring(d; r, 2.5r)}, with
     * {@code ∇h̃} the gradient of the smoothed air surface ({@link AtmosStatics#gradSx}: the sea floor lifts no air) and
     * {@code θs = Ts + Γ·surfaceY} the sea-level-equivalent surface air (design deviation 4: the raw {@code Ts} carries
     * the terrain lapse, whose gradient would swamp the orographic term and lift every lee slope, so no rain shadow could
     * form). Also writes the divergence and {@code |∇θs|}. Derivatives are central differences per block, one-sided at a
     * BOUNDED edge (as {@link AtmosWind}). Returns the number of non-finite inputs read as zero.
     */
    public static int lift(AtmosState state, AtmosStatics statics, double[] lowX, double[] lowZ, double[] outW,
                           double[] outDiv, double[] outGradTs) {
        return lift(state, statics, lowX, lowZ, null, outW, outDiv, outGradTs);
    }

    /**
     * {@link #lift(AtmosState, AtmosStatics, double[], double[], double[], double[], double[])} with the perturbations'
     * term {@code + Σ_pert w_pert} of 2.4 (m/s per atmos cell, or null for none). A non-zero finite entry is added to the
     * cell's lift before the soft limit; a zero entry is not added at all, so the cell is bit-identical to the call without
     * it; a non-finite entry is read as zero and counted.
     */
    public static int lift(AtmosState state, AtmosStatics statics, double[] lowX, double[] lowZ, double[] wPert,
                           double[] outW, double[] outDiv, double[] outGradTs) {
        return lift(state, statics, lowX, lowZ, wPert, outW, outDiv, outGradTs, null);
    }

    /**
     * {@link #lift(AtmosState, AtmosStatics, double[], double[], double[], double[], double[], double[])} that also writes
     * the large-scale vertical motion {@code w_ls} of the moisture exchange (T29f) into {@code outLs} when it is not null:
     * the synoptic systems' lift {@code Σ Lsys} plus the static moisture lift {@link #moistureLift}, after the soft limit
     * {@code 3·tanh(w/3)}. Left out, as the design says: the orographic and frontal terms, the rings and the perturbations,
     * which move air across terrain and fronts rather than converge it.
     *
     * <p>The design also names the {@code gRef}-scaled convergence term; it is left out with these numbers (T29f evidence,
     * seed 847, {@code docs/atmosphere-previews/t29f-evidence-*}). Risk H5 holds: the climatological wind's convergence is
     * anti-correlated with the climate the moisture field describes, rising over the driest land and sinking over the wet
     * country (MEDIUM: median +0.55 m/s, 86% rising, at targets of 25 to 50 mm and +0.20 m/s over the ARID class, against
     * −0.19 m/s over HUMID_TEMPERATE; SMALL −0.29 and −0.19 over HUMID_TEMPERATE and MARITIME), and it builds an equatorial
     * band 3 (SMALL) to 6 (MEDIUM) atmos cells wide that does not move with the season, which the exchange then feeds with
     * the planet's sinking-air vapour. With the convergence in {@code w_ls} the T10 cloud guard of {@code AtmosColumnTests}
     * fails (a column-only run on the test planet from tick 0 reaches 17.8 to 19.4 mm of cloud water in that band, limit 15,
     * whatever the land nudge), and on the 8-day MEDIUM screen the arid surface RH median rose to 0.795 (0.768 without the
     * exchange). Smoothing {@code w_ls} with one or three 3 × 3 binomial passes does not save the guard (18.4, 16.8 mm), and
     * leaving out only the climatological wind's part lowers the SMALL slope (0.57). The systems' own convergence is in
     * {@code Lsys}. {@code outW} is unchanged by {@code outLs}.
     */
    static int lift(AtmosState state, AtmosStatics statics, double[] lowX, double[] lowZ, double[] wPert,
                    double[] outW, double[] outDiv, double[] outGradTs, double[] outLs) {
        return lift(state, statics, lowX, lowZ, wPert, outW, outDiv, outGradTs, outLs, null, null);
    }

    /**
     * {@link #lift(AtmosState, AtmosStatics, double[], double[], double[], double[], double[], double[], double[])} with the
     * climatological wind {@code Vclim} (m/s per atmos cell, both arrays or neither): the convergence term of {@code w} is
     * then {@code 250·(−div(V_low − (1 − CLIMATE_CONVERGENCE)·Vclim))·scale} (T29b1, {@link #CLIMATE_CONVERGENCE}), the
     * convergence of the systems' wind, the thermal breeze and the perturbations. {@code outDiv} stays the divergence of the
     * whole {@code V_low} (the frontal diagnostic of 2.7). A non-finite {@code Vclim} entry reads as zero and is counted.
     * The soft limit of {@code V_low} (2.2) is applied to the sum, so {@code V_low − Vclim} also holds the limit's small
     * trim of {@code Vclim} where the wind is strong; that trim is left in.
     * The pre-advection climate pass needs only outW and omits the divergence and gradient outputs.
     */
    static int lift(AtmosState state, AtmosStatics statics, double[] lowX, double[] lowZ, double[] wPert,
                    double[] outW, double[] outDiv, double[] outGradTs, double[] outLs, double[] climX,
                    double[] climZ) {
        AtmosTopology topo = statics.topology();
        AtmosGrid grid = statics.grid();
        int n = grid.count();
        int bad = 0;
        double[] ux = new double[n], uz = new double[n], ts = new double[n];
        boolean hasClim = climX != null && climZ != null && climX.length >= n && climZ.length >= n;
        // The convergence field: V_low less the removed share of Vclim. At CLIMATE_CONVERGENCE = 1 (or without Vclim) it is
        // V_low itself, bit for bit (x − 0.0·v = x for finite v).
        double[] kx = ux, kz = uz, cx = null, cz = null;
        if (hasClim) {
            kx = new double[n];
            kz = new double[n];
            cx = new double[n];
            cz = new double[n];
        }
        double removed = 1.0 - CLIMATE_CONVERGENCE;
        for (int i = 0; i < n; i++) {
            if (Double.isFinite(lowX[i])) ux[i] = lowX[i]; else bad++;
            if (Double.isFinite(lowZ[i])) uz[i] = lowZ[i]; else bad++;
            if (hasClim) {
                if (Double.isFinite(climX[i])) cx[i] = climX[i]; else bad++;
                if (Double.isFinite(climZ[i])) cz[i] = climZ[i]; else bad++;
                kx[i] = ux[i] - removed * cx[i];
                kz[i] = uz[i] - removed * cz[i];
            }
            // The frontal gradient is taken on the sea-level equivalent Ts + Γ·surfaceY (the field advect() carries), so
            // the terrain lapse is not read as a front: with the raw Ts every slope has |∇Ts| ≈ Γ·|∇h|, the frontal term
            // ≈ 2.7·|V·∇h| outweighs the orographic V·∇h and lifts lee slopes too (design deviation 4).
            double base = Float.isFinite(state.ts[i]) ? state.ts[i] : 0;
            if (!Float.isFinite(state.ts[i])) bad++;
            ts[i] = base + GAMMA * finiteOr0(statics.surfaceY(i));
        }
        double step = grid.cellWidth();
        double scale = gradientScale(statics);
        double[] lift = new double[n];
        BudgetTap tap = TAP.get();
        if (tap != null && tap.count != n) tap = null;
        if (tap != null) {
            java.util.Arrays.fill(tap.wSys, 0.0);
            java.util.Arrays.fill(tap.wRing, 0.0);
            java.util.Arrays.fill(tap.wPert, 0.0);
        }
        for (int i = 0; i < n; i++) {
            int x = grid.x(i), z = grid.z(i);
            int xm = topo.cellOrMinusOne(x - 1, z), xp = topo.cellOrMinusOne(x + 1, z);
            int zm = topo.cellOrMinusOne(x, z - 1), zp = topo.cellOrMinusOne(x, z + 1);
            double div = slope(ux, i, xm, xp, step) + slope(uz, i, zm, zp, step);
            double gx = slope(ts, i, xm, xp, step), gz = slope(ts, i, zm, zp, step);
            if (outDiv != null) outDiv[i] = div;
            if (outGradTs != null) outGradTs[i] = StrictMath.hypot(gx, gz);
            double oro = ux[i] * finiteOr0(statics.gradSx(i)) + uz[i] * finiteOr0(statics.gradSz(i));
            double front = FRONTAL_LIFT * Math.abs(ux[i] * gx + uz[i] * gz) * scale;
            double divK = hasClim ? slope(kx, i, xm, xp, step) + slope(kz, i, zm, zp, step) : div;
            double conv = CONVERGENCE_LIFT * (-divK) * scale;
            double wm = moistureLift(statics, i);
            lift[i] = conv + oro + front + wm;
            if (outLs != null) outLs[i] = wm;
            if (tap != null) {
                tap.wMoist[i] = wm;
                tap.wConv[i] = conv;
                tap.wOro[i] = oro;
                tap.wFront[i] = front;
                if (hasClim) {
                    double divC = slope(cx, i, xm, xp, step) + slope(cz, i, zm, zp, step);
                    tap.wConvClim[i] = CONVERGENCE_LIFT * (-divC) * scale;
                    tap.wConvRest[i] = CONVERGENCE_LIFT * (-(div - divC)) * scale;
                } else {
                    tap.wConvClim[i] = 0;
                    tap.wConvRest[i] = CONVERGENCE_LIFT * (-div) * scale;
                }
            }
        }
        for (SynopticSystem s : state.systems) {
            if (s == null || !finiteSystem(s) || !(s.coreRadius > 0)) {
                if (s == null || !finiteSystem(s)) bad++;
                continue;
            }
            double reach = SYSTEM_LIFT_CUTOFF_RM * s.coreRadius;
            for (int i : AtmosWind.candidates(topo, s.x, s.z, reach)) {
                double px = topo.blockX(grid.x(i)), pz = topo.blockZ(grid.z(i));
                double l = systemLift(s, px, pz, statics.north(i), topo);
                lift[i] += l;
                if (outLs != null) outLs[i] += l;
                if (tap != null) tap.wSys[i] += l;
            }
        }
        for (ConvectiveCell c : state.cells) {
            if (c == null || !Double.isFinite(c.x) || !Double.isFinite(c.z) || !Double.isFinite(c.r)) {
                bad++;
                continue;
            }
            // A dry remnant (T29a) is a fading view of a dead cell: it has no updraft to compensate.
            if (!(c.r > 0) || AtmosCells.isRemnant(c)) continue;
            double reach = RING_OUTER * c.r + RING_EDGE;
            for (int i : AtmosWind.candidates(topo, c.x, c.z, reach)) {
                double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
                double d = StrictMath.hypot(sep[0], sep[1]);
                double sink = RING_SINK * ring(d, c.r, RING_OUTER * c.r);
                lift[i] -= sink;
                if (tap != null) tap.wRing[i] -= sink;
            }
        }
        if (wPert != null) {
            for (int i = 0; i < Math.min(n, wPert.length); i++) {
                double v = wPert[i];
                if (v == 0) continue;
                if (Double.isFinite(v)) {
                    lift[i] += v;
                    if (tap != null) tap.wPert[i] = v;
                } else {
                    bad++;
                }
            }
        }
        for (int i = 0; i < n; i++) outW[i] = AtmosMath.softLimit(lift[i], LIFT_LIMIT);
        if (outLs != null) {
            for (int i = 0; i < n; i++) outLs[i] = AtmosMath.softLimit(outLs[i], LIFT_LIMIT);
            if (tap != null) System.arraycopy(outLs, 0, tap.wLs, 0, n);
        }
        return bad;
    }

    /**
     * The lift of one synoptic system at a block position (2.4), m/s. Lows: {@code +0.25·(|dp|/10)·G} minus the dry slot
     * {@code 0.15·(|dp|/10)·G·rear}; highs: {@code −0.15·(dp/8)·G}; {@code G = exp(−d²/(2Rm²))}, {@code dp} the current
     * envelope ({@link AtmosWind#systemDp}). {@code rear} is 1 in the quadrant 180 to 270 degrees anticlockwise (seen from
     * above) from the system's motion, mirrored (clockwise) where {@code north < 0}, with 30-degree smooth edges, and 0 for
     * a system that does not move. Zero beyond six core radii.
     */
    public static double systemLift(SynopticSystem s, double px, double pz, double north, AtmosTopology topo) {
        double rm = s.coreRadius;
        if (!(rm > 0) || !Double.isFinite(rm)) return 0;
        double[] sep = topo.separation(s.x, s.z, px, pz);
        double d2 = sep[0] * sep[0] + sep[1] * sep[1];
        if (!(d2 <= SYSTEM_LIFT_CUTOFF_RM * SYSTEM_LIFT_CUTOFF_RM * rm * rm)) return 0;
        double g = StrictMath.exp(-d2 / (2 * rm * rm));
        double dp = AtmosWind.systemDp(s);
        if (s.sign == SynopticSystem.Sign.HIGH) return -HIGH_SINK * (dp / 8.0) * g;
        double strength = Math.abs(dp) / 10.0;
        return LOW_LIFT * strength * g - DRY_SLOT * strength * g * rear(s, sep[0], sep[1], north);
    }

    /** The dry-slot weight of 2.4 for a point at separation {@code (dx, dz)} from a system. */
    static double rear(SynopticSystem s, double dx, double dz, double north) {
        double vx = finiteOr0(s.vx), vz = finiteOr0(s.vz);
        if (!(vx * vx + vz * vz > 0) || !(dx * dx + dz * dz > 0)) return 0;
        // Anticlockwise seen from above (x east, z south): the planar cross product with north = -z.
        double cross = -(vx * dz - vz * dx);
        double dot = vx * dx + vz * dz;
        double deg = Math.toDegrees(StrictMath.atan2(cross, dot));
        if (north < 0) deg = -deg;
        if (deg < 0) deg += 360;
        return AtmosMath.smooth((deg - 165) / 30) * (1 - AtmosMath.smooth((deg - 255) / 30));
    }

    /** {@code ring(d; a, b)}: 1 between {@code a} and {@code b}, 300-block smooth edges centred on each (2.4). */
    public static double ring(double d, double a, double b) {
        double half = RING_EDGE / 2;
        return AtmosMath.smooth((d - (a - half)) / RING_EDGE) * (1 - AtmosMath.smooth((d - (b - half)) / RING_EDGE));
    }

    // ---- the large-scale moisture exchange (T29f) --------------------------------------------------------------------

    /** What {@link #exchange} did in one step: the potential loss and gain (mm summed over cells) and the two scales applied. */
    public record Exchange(double loss, double gain, double lossScale, double gainScale, double moved) {}

    /**
     * The large-scale moisture exchange of one step (task T29f, a recorded deviation from 2.5): water follows the rising and
     * sinking air. Per cell {@code i}, with {@code s = span/20} seconds and {@code H_W} = {@link #EXCHANGE_HEIGHT}:
     * <pre>
     * w_ls &lt; 0 (sinking):  loss_i = min(1, −w_ls·s/H_W)·max(0, Q_i − Qdry_i)          vapour above the dry value
     * w_ls &gt; 0 (rising):   gain_i = min(min(1, w_ls·s/H_W)·Q_i, max(0, Qwet_i − Q_i))  in proportion to the vapour there,
     *                                                                                up to the condensation threshold
     * </pre>
     * then the gains are scaled by {@code Σloss/Σgain} so the planet's total gain equals its total loss (water moves from
     * sinking to rising air and is conserved); when the potential loss exceeds the potential gain, the losses are scaled by
     * {@code Σgain/Σloss} instead, so no rate ever exceeds its own physical value (a choice: the design names only the gain
     * scaling, which would amplify the gains above {@code w_ls/H_W} in that case). With no loss or no gain anywhere nothing
     * moves. Sums run in index order (deterministic). {@code out[i]} receives the signed change of cell {@code i} (mm over
     * the cell): it never takes a cell below its {@code Qdry}, below 0, or a gaining cell above its {@code Qwet}. A
     * non-finite input reads as no exchange for that cell. Every cell has the same area on a plane grid, so mm sums are
     * volume sums.
     *
     * <p>The grid ({@link #physics}) passes {@code Qdry = RH_DRY·Qs(Ta)} and {@code Qwet = r_c·Qs(Ts)}. Air subsiding from
     * the level {@code Ta} represents (about 178 blocks up, 2.6.1) brings at most that level's saturation vapour, and the
     * free troposphere is dry, so the climatology's own dry-end relative humidity {@link AtmosClimatology#RH_DRY} (0.30) of
     * it is the value sinking air dries toward (no new constant; on the 8-day SMALL screens with {@code Qs(Ta)} alone the
     * arid surface RH median stayed at 0.82, with the dry end 0.73). Rising air gathers vapour up to the critical humidity
     * {@link #CRITICAL_RH} where 2.6's lift-driven condensation takes over; above it the convergence is condensation, which
     * the lift {@code w} already makes, and an exchange that pushed vapour into the cap's instant condensation fed cloud the
     * column cannot rain out (the T10 cloud guard of {@code AtmosColumnTests}, a column-only run on the test planet from tick
     * 0: max cloud water 12.1 mm with the cap, 14.3 without, limit 15).
     *
     * @param q    each cell's vapour (mm) as the column physics loads it
     * @param qDry each cell's dry free-tropospheric vapour (mm), the floor of a loss
     * @param qWet each cell's vapour at the condensation threshold (mm), the ceiling of a gain
     * @param wLs  each cell's large-scale vertical motion (m/s, after the soft limit)
     */
    public static Exchange exchange(double[] q, double[] qDry, double[] qWet, double[] wLs, int span, double[] out) {
        int n = out.length;
        double rate = Math.max(0, span) / 20.0 / EXCHANGE_HEIGHT;
        double loss = 0, gain = 0;
        for (int i = 0; i < n; i++) {
            double w = wLs[i], qi = q[i], qd = qDry[i];
            double v = 0;
            if (Double.isFinite(w) && Double.isFinite(qi) && qi > 0) {
                if (w < 0) {
                    double excess = Double.isFinite(qd) ? Math.max(0, qi - Math.max(0, qd)) : 0;
                    v = -Math.min(1.0, -w * rate) * excess;
                    loss -= v;
                } else if (w > 0) {
                    double room = Double.isFinite(qWet[i]) ? Math.max(0, qWet[i] - qi) : 0;
                    v = Math.min(Math.min(1.0, w * rate) * qi, room);
                    gain += v;
                }
            }
            out[i] = v;
        }
        if (!(loss > 0) || !(gain > 0)) {
            java.util.Arrays.fill(out, 0.0);
            return new Exchange(Math.max(0, loss), Math.max(0, gain), 0, 0, 0);
        }
        double lossScale = loss <= gain ? 1.0 : gain / loss;
        double gainScale = loss <= gain ? loss / gain : 1.0;
        double moved = 0;
        for (int i = 0; i < n; i++) {
            double v = out[i];
            if (v > 0) {
                v *= gainScale;
                moved += v;
            } else if (v < 0) {
                v *= lossScale;
            }
            out[i] = v;
        }
        return new Exchange(loss, gain, lossScale, gainScale, moved);
    }

    // ---- soil (2.5) -----------------------------------------------------------------------------------------------

    /**
     * The soil bucket after delivered rain on the land of one atmos cell (2.5): {@code W += P − R}, runoff
     * {@code R = P·(W/150)²} with {@code W} before the rain, the bucket capped at 150 (the excess runs off). {@code pLand}
     * is the delivered depth on the land part (mm); a negative or non-finite depth counts as 0. Books
     * {@link WaterBudget.Term#SOIL_RAIN}, {@link WaterBudget.Term#SOIL_RUNOFF} and the float32 rounding. Returns the
     * runoff depth (mm on the land part). The atmosphere's water budget is not touched: runoff leaves it (rivers get water
     * from the ledger in phase 3).
     */
    public static double soilRain(AtmosState state, AtmosStatics statics, int cell, double pLand, WaterBudget budget) {
        double p = Double.isFinite(pLand) && pLand > 0 ? pLand : 0;
        double land = AtmosMath.clamp(statics.landFrac(cell), 0, 1);
        double area = statics.grid().areaBlocks2();
        double w = Float.isFinite(state.soil[cell]) ? AtmosMath.clamp(state.soil[cell], 0, SOIL_MAX) : 0;
        double frac = w / SOIL_MAX;
        double runoff = p * frac * frac;
        double next = w + p - runoff;
        if (next > SOIL_MAX) {
            runoff += next - SOIL_MAX;
            next = SOIL_MAX;
        }
        float stored = (float) next;
        if (budget != null) {
            budget.add(WaterBudget.Term.SOIL_RAIN, p * land * area);
            budget.add(WaterBudget.Term.SOIL_RUNOFF, runoff * land * area);
            double replaced = Float.isFinite(state.soil[cell]) ? w - state.soil[cell] : 0;
            budget.add(WaterBudget.Term.SOIL_ROUNDING, ((double) stored - next + replaced) * land * area);
        }
        state.soil[cell] = stored;
        return runoff;
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    private static double slope(double[] field, int self, int lo, int hi, double step) {
        if (lo >= 0 && hi >= 0) return (field[hi] - field[lo]) / (2 * step);
        if (hi >= 0) return (field[hi] - field[self]) / step;
        if (lo >= 0) return (field[self] - field[lo]) / step;
        return 0;
    }

    private static boolean finiteSystem(SynopticSystem s) {
        return Double.isFinite(s.x) && Double.isFinite(s.z) && Double.isFinite(s.coreRadius)
                && Double.isFinite(s.dpPeak) && Double.isFinite(s.dpLatent);
    }

    private static float[] toFloat(double[] a) {
        float[] f = new float[a.length];
        for (int i = 0; i < a.length; i++) f[i] = (float) a[i];
        return f;
    }

    private static double finiteOr0(double v) {
        return Double.isFinite(v) ? v : 0;
    }
}
