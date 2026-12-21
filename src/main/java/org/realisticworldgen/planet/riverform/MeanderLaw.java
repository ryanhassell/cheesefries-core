package org.realisticworldgen.planet.riverform;

/**
 * Design section 4.2: the ONLY home of the meander formulas. Pure static functions, StrictMath only. Nothing outside this class
 * (and {@link MeanderTemplates}, {@link HydraulicLaw}) implements the {@code ell} law, the lattice-density noise, {@code omega(K)},
 * {@code H}, {@code omega_max(W)}, belt and room, {@code B_loc}, the lattice and angle jitter, the skew and flatness draws or the
 * drift; RR-2, RR-3a, RR-3b and {@code SyntheticAxis} call these.
 *
 * <p>Units (FROZEN): angles {@code omega} are RADIANS; lengths ({@code W}, {@code B}, {@code ell}, {@code room}, {@code F},
 * {@code s}) are BLOCKS (one block = one metre); {@code W} is the full WETTED width at mid reach; curvature is 1 / block; {@code K}
 * is sinuosity (arc over axial length, dimensionless); {@code Theta} is the continuous bend lattice coordinate (bend {@code j} spans
 * {@code Theta = j + delta_j} to {@code j + 1 + delta_(j+1)}); {@code u} is the arc fraction of a half-bend; {@code E} is the
 * envelope pin in [0, 1]. Salted hashes are order independent: {@code unit(seed, a, b, salt)} depends on nothing else.
 */
public final class MeanderLaw {
    private MeanderLaw() {}

    // ---- constants of the design (4.2) --------------------------------------------------------------------------------

    /** Floor of the half-wavelength {@code ell}: {@code ell >= 16} blocks ({@code L >= 32}). */
    public static final double ELL_MIN = 16;
    /** Overlay bends exist only on channels at least this wide (full wetted width, blocks); full strength from {@code W_FULL}. */
    public static final double W_THREAD = 3, W_FULL = 6;
    /** Below {@code W_FULL} the angle is floored, not faded, at this many radians (35 degrees, K about 1.1). */
    public static final double OMEGA_NARROW_FLOOR = 35 * MeanderTemplates.DEG;
    /** The smallest sinuosity that gets overlay bends. */
    public static final double K_MIN = 1.1;
    /** FineErosion's flood rise (blocks): the relief scale of {@code open}. */
    public static final double FLOOD_RISE = 6;
    /** The river outer-bank factor: {@code OUTER = 3.5} of {@code RiverNetwork} (the scan stamps {@code (OUTER + 1) effW}). */
    public static final double OUTER = 3.5;
    /** Belt class caps in units of W (4.2). */
    public static final double CLASS_CAP_BEDFORM = 1.5, CLASS_CAP_ARMED = 3.5, CLASS_CAP_BASE = 2.5, CLASS_CAP_RISE = 3.0;
    /** The curvature guard: {@code B_loc kappa <= .45} so the curvilinear frame never folds. */
    public static final double FRAME_GUARD = .45;
    /** Lattice jitter, angle jitter, skew and flatness constants. */
    public static final double LATTICE_JITTER = .25, ANGLE_JITTER = .40, SKEW_STEM_MAX = .04, SKEW_BEND_ADD = .02,
            SKEW_FLIP = .15, FLAT_FRACTION = .15, FLAT_VALUE = .15, FLAT_MIN_K = 2.0;
    /** Skew sign persistence is remembered over this many bends (order independence: closed form in the bend index). */
    public static final int SKEW_WINDOW = 16;
    /** Wavelength-noise amplitude and its two periods in units of {@code ell0}. */
    public static final double NU_AMPLITUDE = .22, NU_PERIOD_A = 3.7, NU_PERIOD_B = 6.1;
    /** Drift periods in units of {@code Theta}, and its slope cap. */
    public static final double DRIFT_PERIOD_A = 5.3, DRIFT_PERIOD_B = 8.9;

    // Salts of the hashed draws (distinct per purpose; the design names 0x0E6A for the angle jitter).
    public static final int SALT_ANGLE = 0x0E6A, SALT_LATTICE = 0xB0D1, SALT_SKEW_STEM = 0x5C3A, SALT_SKEW_FLIP = 0x5C3F,
            SALT_SKEW_ADD = 0x5C41, SALT_FLAT = 0xF1A7, SALT_FLAT_SIGN = 0xF1A9, SALT_PHASE = 0x9A5E, SALT_RHO = 0x7B07;

    // ---- Bessel J0, K(omega) and omega(K) -----------------------------------------------------------------------------

    /** The Bessel function {@code J0(x)} by its power series (exact arithmetic, no transcendental; |x| up to 4 is converged). */
    public static double j0(double x) {
        double q = -x * x / 4, term = 1, sum = 1;
        for (int k = 1; k < 40; k++) {
            term *= q / ((double) k * k);
            double previous = sum;
            sum += term;
            // In the inversion range each following term is at most 1.5/4
            // as large. Once an addition rounds away, even the smaller gap
            // on the other side of a power of two cannot be crossed.
            if (sum == previous && sum > 0 && q >= -1.5) break;
        }
        return sum;
    }

    /** The sine-generated curve's sinuosity {@code K = 1 / J0(omega)} (omega in radians, below the first zero 137.8 degrees). */
    public static double sinuosityOf(double omega) {
        return 1 / j0(omega);
    }

    /** {@code omega(K)}: the turning angle (radians) of the sine-generated curve of sinuosity {@code K}, by bisection of
     *  {@code J0(omega) = 1 / K} on [0, first zero). {@code K <= 1} gives 0. */
    public static double omegaOf(double k) {
        if (!(k > 1)) return 0;
        double lo = 0, hi = 2.404;
        for (int i = 0; i < 60; i++) {
            double mid = .5 * (lo + hi);
            // The next bracket would be identical or collapse to this endpoint.
            if (mid == lo || mid == hi) return mid;
            if (j0(mid) > 1 / k) lo = mid;
            else hi = mid;
        }
        return .5 * (lo + hi);
    }

    /** {@code H(omega)}: the nominal half amplitude over the axial length of a bend of turning angle {@code omega} (table). */
    public static double h(double omega) {
        return MeanderTemplates.nominalH(omega);
    }

    /** {@code H^-1(x)}: the largest table angle (radians, at most 120 degrees) whose nominal half amplitude is at most {@code x}. */
    public static double hInverse(double x) {
        if (x <= 0) return 0;
        double lo = 0, hi = MeanderTemplates.OMEGA_TABLE_MAX;
        if (h(hi) <= x) return hi;
        for (int i = 0; i < 50; i++) {
            double mid = .5 * (lo + hi);
            if (h(mid) <= x) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    /** {@code omega_max(W)} (radians): the largest 2-degree table angle whose worst neck clears {@code W + max(3 blocks, .5 W)}. */
    public static double omegaMax(double widthBlocks) {
        return MeanderTemplates.omegaMax(widthBlocks);
    }

    /** The non-adjacent clearance centreline to centreline, blocks: {@code W + max(3, .5 W)}. */
    public static double clearance(double widthBlocks) {
        return widthBlocks + Math.max(3, .5 * widthBlocks);
    }

    // ---- wavelength ---------------------------------------------------------------------------------------------------

    /** The bend radius over W, before jitter: {@code clamp(2.3 + 1.5 max(0, 1.3 - K) / .3, 2.0, 3.6)}. */
    public static double rho(double k) {
        return MeanderTemplates.rhoLaw(k);
    }

    /** The per-stem radius jitter factor {@code .9 + .2 unit}. */
    public static double rhoJitter(double unit) {
        return .9 + .2 * unit;
    }

    /** Arc per full wave {@code M = 2 pi omega rho W} (blocks). {@code rhoFull} is {@code rho(K) x rhoJitter(unit)}. */
    public static double arcPerWave(double omega, double rhoFull, double widthBlocks) {
        return 2 * StrictMath.PI * omega * rhoFull * widthBlocks;
    }

    /** The axis half wavelength {@code ell0 = M / (2 K)} (blocks) of a reach of sinuosity {@code kt}, wetted width {@code W} and
     *  hashed radius jitter {@code unit} in [0, 1); {@code L = 2 ell0}. Not floored: see {@link #ell}. */
    public static double ell0(double kt, double widthBlocks, double unit) {
        double omega = omegaOf(kt);
        return arcPerWave(omega, rho(kt) * rhoJitter(unit), widthBlocks) / (2 * kt);
    }

    /** The lattice-density noise {@code nu(s) = .6 sin(2 pi s / (3.7 ell0) + phi3) + .4 sin(2 pi s / (6.1 ell0) + phi4)} in [-1, 1];
     *  {@code s} in blocks along the stem, phases in radians. */
    public static double nu(double s, double ell0, double phi3, double phi4) {
        return .6 * StrictMath.sin(2 * StrictMath.PI * s / (NU_PERIOD_A * ell0) + phi3)
                + .4 * StrictMath.sin(2 * StrictMath.PI * s / (NU_PERIOD_B * ell0) + phi4);
    }

    /** {@code ell(s) = max(ELL_MIN, ell0 exp(.22 nu(s)))}: the local half wavelength in blocks. */
    public static double ell(double s, double ell0, double phi3, double phi4) {
        return Math.max(ELL_MIN, ell0 * StrictMath.exp(NU_AMPLITUDE * nu(s, ell0, phi3, phi4)));
    }

    /** Trapezoidal increment of {@code Theta} over a stretch {@code ds} (blocks) whose ends have half wavelengths {@code ellA}
     *  and {@code ellB}: {@code ds (1/ellA + 1/ellB) / 2} (monotone). Tabulate it cumulatively at the 33 frame stations. */
    public static double thetaStep(double ds, double ellA, double ellB) {
        return ds * (1 / ellA + 1 / ellB) * .5;
    }

    // ---- turning angle, belt and room ---------------------------------------------------------------------------------

    /** Whether a reach carries overlay bends at all (its {@code intent}): {@code K >= 1.1}, {@code W_wet >= 3}, {@code B >= W},
     *  and not pinned (plateau-carried, fall or lake). Computed from provisional values by RR-12. */
    public static boolean intent(double provisionalK, double wWet, double belt, boolean pinned) {
        return !pinned && provisionalK >= K_MIN && wWet >= W_THREAD && belt >= wWet;
    }

    /** The base angle of a reach (radians): {@code max(omega(K_t) smooth((W - 3) / 3), min(omega(K_t), 35 deg))}. */
    public static double baseAngle(double kt, double wWet) {
        double om = omegaOf(kt);
        return Math.max(om * RiverMath.smooth((wWet - W_THREAD) / (W_FULL - W_THREAD)), Math.min(om, OMEGA_NARROW_FLOOR));
    }

    /** Belt class cap in units of W: single-thread {@code 2.5 + 3 smooth((K_t - 1.3) / 1.2)}; 3.5 where arms are planned; 1.5 for
     *  braided and alternating-bar reaches. */
    public static double classCapFactor(Label label, double kt) {
        if (label.bedForm()) return CLASS_CAP_BEDFORM;
        if (label.armed()) return CLASS_CAP_ARMED;
        return CLASS_CAP_BASE + CLASS_CAP_RISE * RiverMath.smooth((kt - 1.3) / 1.2);
    }

    /** {@code open = 1 - smooth(relief / FLOOD_RISE)}, relief in metres. */
    public static double open(double relief) {
        return 1 - RiverMath.smooth(relief / FLOOD_RISE);
    }

    /** {@code room = max(F - effW - 2, open classCap W)}: {@code floorHalf} is the valley floor half width F, {@code effW} the
     *  effective (envelope) width, {@code classCapBlocks} is {@code classCap x W}; blocks. */
    public static double room(double floorHalf, double effW, double open, double classCapBlocks) {
        return Math.max(floorHalf - effW - 2, open * classCapBlocks);
    }

    /** {@code edgeClamp}: blocks from the axis to the cube-face edge or bounded world edge, minus {@code (OUTER + 1) effW + 4}. */
    public static double edgeClamp(double distanceToEdge, double effW) {
        return distanceToEdge - (OUTER + 1) * effW - 4;
    }

    /** The belt half width (centreline swing): {@code B = min(classCap W, room, edgeClamp, 4 cell)}, at least 0; blocks. */
    public static double belt(double classCapBlocks, double room, double edgeClamp, double cellBlocks) {
        return Math.max(0, Math.min(Math.min(classCapBlocks, room), Math.min(edgeClamp, 4 * cellBlocks)));
    }

    /** {@code B_loc = min(B, .45 / kappa)} for the largest axis curvature {@code kappaMax} (1/block) over a bend's span. */
    public static double bLoc(double belt, double kappaMax) {
        return kappaMax > 1e-12 ? Math.min(belt, FRAME_GUARD / kappaMax) : belt;
    }

    /** The realised base angle {@code omega_r = min(omega(K_t), H^-1(B_loc / ell), omega_max(W))} (radians). {@code omegaBase}
     *  is {@link #baseAngle} (or {@code omega(K_t)}). */
    public static double realisedAngle(double omegaBase, double bLoc, double ell, double widthBlocks) {
        return Math.min(Math.min(omegaBase, hInverse(bLoc / ell)), omegaMax(widthBlocks));
    }

    // ---- irregularity -------------------------------------------------------------------------------------------------

    /** Lattice jitter {@code delta_k = .25 (2 unit(stem, k) - 1)} in [-.25, .25]. */
    public static double delta(long stemSeed, long k) {
        return LATTICE_JITTER * (2 * RiverMath.unit(stemSeed, k, 0, SALT_LATTICE) - 1);
    }

    /** Bend {@code j} spans {@code Theta = j + delta_j} to {@code j + 1 + delta_(j+1)}: this is the start of bend {@code k}. */
    public static double boundaryTheta(long stemSeed, long k) {
        return k + delta(stemSeed, k);
    }

    /** The length of bend {@code j} in units of the base bend length: {@code 1 + delta_(j+1) - delta_j}, in [.5, 1.5]. */
    public static double lengthFactor(long stemSeed, long j) {
        return 1 + delta(stemSeed, j + 1) - delta(stemSeed, j);
    }

    /** The boundary angle at lattice index {@code k}: {@code E intent omega_r (1 + .40 (unit(stem, k, 0x0E6A) - .5))}, capped at
     *  {@code omega_max(W)}. {@code envelope} is E at the boundary, {@code omegaR} the realised base angle there. Radians. */
    public static double boundaryAngle(long stemSeed, long k, double envelope, boolean intent, double omegaR, double widthBlocks) {
        if (!intent) return 0;
        double jitter = 1 + ANGLE_JITTER * (RiverMath.unit(stemSeed, k, 0, SALT_ANGLE) - .5);
        return Math.min(omegaMax(widthBlocks), envelope * omegaR * jitter);
    }

    /** The stem's base skew draw {@code Js} in [-.04, .04] (dimensionless). */
    public static double stemSkew(long stemSeed) {
        return SKEW_STEM_MAX * (2 * RiverMath.unit(stemSeed, 0, 0, SALT_SKEW_STEM) - 1);
    }

    /** One of the stem's hashed phases in [0, 2 pi) radians: index 1 and 2 drift the inflection line, 3 and 4 the lattice density. */
    public static double stemPhase(long stemSeed, int index) {
        return 2 * StrictMath.PI * RiverMath.unit(stemSeed, index, 0, SALT_PHASE);
    }

    /** The stem's radius jitter draw in [0, 1) (feeds {@link #rhoJitter}). */
    public static double stemRhoUnit(long stemSeed) {
        return RiverMath.unit(stemSeed, 0, 0, SALT_RHO);
    }

    /** The skew {@code J_s} of bend {@code j} (dimensionless, in [-.06, .06]): the stem draw whose sign flips with probability
     *  .15 per bend (the sign is counted over the last {@link #SKEW_WINDOW} bends, so it is a closed form of {@code j}), plus a
     *  hashed per-bend {@code +-.02}. */
    public static double skew(long stemSeed, double stemSkew, long j) {
        int flips = 0;
        for (long i = j - SKEW_WINDOW + 1; i <= j; i++)
            if (RiverMath.unit(stemSeed, i, 0, SALT_SKEW_FLIP) < SKEW_FLIP) flips++;
        double sign = (flips & 1) == 0 ? 1 : -1;
        double add = SKEW_BEND_ADD * (2 * RiverMath.unit(stemSeed, j, 0, SALT_SKEW_ADD) - 1);
        return RiverMath.clamp(sign * stemSkew + add, -MeanderTemplates.SKEW_MAX, MeanderTemplates.SKEW_MAX);
    }

    /** The flatness {@code J_f} of bend {@code j} (dimensionless): 0 except on 15% of hashed bends of reaches with {@code K_t >= 2},
     *  where it is {@code +-.15} (sign hashed). */
    public static double flatness(long stemSeed, long j, double kt) {
        if (kt < FLAT_MIN_K || RiverMath.unit(stemSeed, j, 0, SALT_FLAT) >= FLAT_FRACTION) return 0;
        return RiverMath.unit(stemSeed, j, 0, SALT_FLAT_SIGN) < .5 ? -FLAT_VALUE : FLAT_VALUE;
    }

    // ---- drift --------------------------------------------------------------------------------------------------------

    /** {@code slack = max(0, B_loc - H(omega_r) ell)} (blocks). */
    public static double slack(double bLoc, double omegaR, double ell) {
        return Math.max(0, bLoc - h(omegaR) * ell);
    }

    /** {@code a_D = min(.8 slack, .2 ell)} (blocks). */
    public static double driftAmplitude(double slack, double ell) {
        return Math.min(.8 * slack, .2 * ell);
    }

    /** {@code D(Theta) = E a_D (.6 sin(2 pi Theta / 5.3 + phi1) + .4 sin(2 pi Theta / 8.9 + phi2))}: the lateral wander of the
     *  inflection line in blocks (positive to the stem's left). */
    public static double drift(double theta, double aD, double envelope, double phi1, double phi2) {
        return envelope * aD * (.6 * StrictMath.sin(2 * StrictMath.PI * theta / DRIFT_PERIOD_A + phi1)
                + .4 * StrictMath.sin(2 * StrictMath.PI * theta / DRIFT_PERIOD_B + phi2));
    }

    // ---- envelope pins ------------------------------------------------------------------------------------------------

    /** Whether any whole-reach pin makes {@code E = 0}: {@link ReachParams#PIN_WHOLE}. */
    public static boolean pinned(int pins) {
        return (pins & ReachParams.PIN_WHOLE) != 0;
    }

    /** The smoothstep ramp up from a stem head: {@code smooth(d / min(ell, .25 reach))}; {@code d} blocks from the head. */
    public static double rampHead(double d, double ell, double reachMeters) {
        return rampOver(d, Math.min(ell, .25 * reachMeters));
    }

    /** The ramp away from a rapid window: {@code smooth(d / (.5 ell))}. */
    public static double rampRapid(double d, double ell) {
        return rampOver(d, .5 * ell);
    }

    /** The ramp over the last {@code ell} of a marine or terminal reach: {@code smooth(d / ell)}, {@code d} from the end. */
    public static double rampEnd(double d, double ell) {
        return rampOver(d, ell);
    }

    private static double rampOver(double d, double length) {
        return length <= 0 ? 1 : RiverMath.smooth(d / length);
    }

    // ---- placing a bend, section ---------------------------------------------------------------------------------------

    /** The interior repair scale {@code q(u) = 1 - (1 - q) sin^2(pi u)}: 1 at both ends, so position and heading at the
     *  boundaries are untouched. */
    public static double interiorScale(double q, double u) {
        double sn = StrictMath.sin(StrictMath.PI * u);
        return 1 - (1 - q) * sn * sn;
    }

    /** {@code bendSideAt = side x clamp(kappa 2.3 W, -1, 1)}; {@code kappa} in 1/block, {@code side} is +-1. */
    public static double bendSide(double side, double kappa, double widthBlocks) {
        return side * RiverMath.clamp(kappa * 2.3 * widthBlocks, -1, 1);
    }

    /** {@code sectionGate = smooth(Rc / h - 1.2)}: tight cutoff connectors fade the asymmetry. {@code rc} and {@code h} in blocks. */
    public static double sectionGate(double rc, double halfWidth) {
        return RiverMath.smooth(rc / halfWidth - 1.2);
    }

    /** {@code poolRiffle = .62 + sin^2(pi u)}: deep at the apex, shallow at the crossings. */
    public static double poolRiffle(double u) {
        double sn = StrictMath.sin(StrictMath.PI * u);
        return .62 + sn * sn;
    }
}
