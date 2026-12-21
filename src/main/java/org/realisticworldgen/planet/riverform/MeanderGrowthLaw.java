package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Design RIVER-TYPES-V2 4.0 L1 (RT-R2a): a MIGRATING centreline, not a template. Part 1 of two: the seed, the Howard-Knutson
 * migration on the real bank erodibility, the 3-point curvature filter, the local stop, the width law and the single-valued mode.
 * Part 2 (RT-R2b) adds optional neck and chute cutoffs, dated abandoned loops and history snapshots. Bounded production
 * callers validate the complete channel body against their fixed corridor before accepting movement or a cutoff.
 *
 * <p>Pure, StrictMath, a fixed iteration bound, all draws from {@link RiverMath#unit} hashes: a function of one SEGMENT (the
 * channel between two fixed nodes: a confluence, a knickpoint or a wall contact; a change of river type is NOT a node, it only
 * varies {@link Station#sinuosity(double)} and {@link Station#erodibility(double)} along the segment) and a seed. Production
 * small and large meander adapters share this law. Units: blocks (one block is one metre); headings in the x-z plane with positive curvature turning
 * counter-clockwise (toward the "left" normal {@code (-tz, tx)}); the OUTER bank of a left-turning bend is on the right.
 *
 * <h2>The process</h2>
 * <ol>
 * <li><b>Seed.</b> The given descent path (the reach's own points in worlds, the drainage path on a tile), smoothed by a few
 *     1-2-1 passes and resampled every {@code W/2}, plus a lateral disturbance from Ferguson's (1976) disturbed periodic model:
 *     an AR(2) direction series {@code theta_i = b1 theta_(i-1) + b2 theta_(i-2) + e_i}, {@code b1 = 2 exp(-h) cos(2 pi ds /
 *     lambda0)}, {@code b2 = -exp(-2 h)}, {@code lambda0 = 11 W} (Leopold and Wolman 1960), {@code h} chosen for a relative
 *     spectral bandwidth of 0.3 to 0.6, Gaussian {@code e_i} from hashes sized for a seed sinuosity of 1.05 to 1.1. Because nodes
 *     sit every {@code W/2} and lambda0 is {@code 11 W} the series has the same coefficients wherever the width is. The
 *     direction series is integrated to a lateral offset, its closing ramp removed and tapered to zero at both ends.</li>
 * <li><b>Migration.</b> Howard and Knutson (1984), the linearised Ikeda-Parker-Sawai (1981) bank velocity,
 *     {@code R1(s) = Omega C(s) + Gamma sum_xi C(s - xi) G(xi) / sum G} with {@code C = kappa W} the dimensionless curvature,
 *     {@code Omega = -1}, {@code Gamma = 2.5}, {@code G(xi) = exp(-2 Cf xi / D)} over the upstream 20 W; the node moves along
 *     the outward normal by {@code E(s) R1 W} times the local stop. {@code E(s)} is the station factor times the BANK
 *     erodibility read at the outer bank ({@link Bank}), times {@code smooth(margin / W)} where margin is the distance of the
 *     outer bank inside the valley floor: zero past the floor edge F, so the bend flattens against the wall (a confined
 *     meander, Lewin and Brindle 1977) and no node ever leaves the floor. Explicit steps, never more than 0.2 W of displacement,
 *     the curvature filtered 1-2-1 each step.</li>
 * <li><b>Local stop.</b> A node's migration is scaled by {@code smoothstep(0, 0.1, K_s(s) - k_loc(s))}, with {@code k_loc} the
 *     sinuosity over a {@code 2 lambda0} window centred on the node; the run ends when no node moved more than 0.01 W in a step,
 *     or at N_MAX.</li>
 * <li><b>Width.</b> {@code W(s) = W_k (1 + a |kappa W|) exp(sigma_w eta(s))}, {@code eta} a unit AR(1) with a 3 W correlation
 *     length, clamped to [0.6, 1.6] W_k (Eke, Parker and Shimizu 2014).</li>
 * <li><b>Single-valued mode.</b> Every edge keeps its heading within 75 degrees of the segment chord, so the chord coordinate of
 *     the nodes only increases (the channel is a lateral offset {@code y(s)} that a projection accepts). A move that would worsen
 *     a violated edge is shortened, or refused: the node is held at the cap. In full mode (no cap) a node is held instead where
 *     it would come within 1 W of a part of the line more than 4 W away along the arc, because part 1 has no cutoff.</li>
 * </ol>
 *
 * <h2>Migration rate and seed parameters</h2>
 * <ul>
 * <li>Hickin-Nanson roll-off of the rate at tight apex radii ({@code tightRadiusW} 1.8, {@code easeRadiusW} 2.8).</li>
 * <li>2-pass 1-2-1 smoothing of the migration rate along the line ({@link #RATE_PASSES}), an artificial viscosity.</li>
 * <li>The seed's innovation size and dominant wavelength wander slowly along the segment (sigmas .4 and .15, was .8 and .3; the
 *     amplitude is clamped to {@link #SEED_AMP_MIN} to {@link #SEED_AMP_MAX}). The seed bandwidth is the low end of the card range (.3).</li>
 * <li>A lognormal sub-cell factor on E ({@code bankSigma}): now OFF by default (0), so E is purely the station factor times the four
 *     stored field terms times the floor margin. With it off every FIRM row still passes, and straight and wandering K_s 1.5 improve.</li>
 * </ul>
 *
 * <p>The first two and last two nodes never move, so the ends are fixed and the end tangents are held.
 */
public final class MeanderGrowthLaw {
    private MeanderGrowthLaw() {}

    private static final int SALT_AR = 0x4D41, SALT_WIDTH = 0x4D57, SALT_BANK = 0x4D42, SALT_MOD = 0x4D4D;
    private static final int BURN_IN = 160;
    /** Passes of the 1-2-1 smoothing of the migration rate along the line, per step. */
    static final int RATE_PASSES = 2;
    /** The wander of the seed's size is kept within these factors: the seed stays a 1.05 to 1.1 sinuosity line, never a loop. */
    static final double SEED_AMP_MIN = .3, SEED_AMP_MAX = 2.2;
    /** Passes of the 1-2-1 (3-point) curvature filter per step: the card's single 3-point filter. With the card kernel
     *  (L = 2.5 W) one pass passes every FIRM row that three passes passed. */
    static final int CURVATURE_PASSES = 1;
    /** Hash index offset that keeps the burn-in draws apart from the series draws. */
    private static final long BURN_KEY = 1L << 40;

    // ---- inputs -------------------------------------------------------------------------------------------------------

    /**
     * What the segment knows station by station, as a function of the arc coordinate {@code u} along the given descent path
     * (blocks from the segment start). A type change varies only {@code sinuosity} and {@code erodibility} here.
     */
    public interface Station {
        /** The reach's width {@code W_k} at the station (follows discharge); blocks. */
        double width(double u);

        /** Nominal hydraulic depth in metres, from the immutable pre-migration network. NaN keeps
         * the historical W/D option. This must not sample the live channel being constructed. */
        default double hydraulicDepth(double u) {return Double.NaN;}

        /** Maximum nominal width on an interval; override for profiles with interior extrema. */
        default double maximumWidth(double from,double to) {return Math.max(width(from),width(to));}
        /** Production run endpoints meet unchanged reaches and retain their nominal wet width. */
        default boolean preserveEndWidths() {return false;}

        /** The sinuosity target {@code K_s(u)}. A station with no bend target carries the reach's measured sinuosity. */
        double sinuosity(double u);

        /** The station factor of the bank erodibility {@code E(s)} (a type-run's softness), 1 by default. */
        default double erodibility(double u) {
            return 1;
        }

        /** The sediment supply {@code Phi = load_in / capacity} of the station (RT-R2b: it loosens the banks' chute odds); .4 by default. */
        default double supply(double u) {
            return .4;
        }

        /** A retained tributary junction is a hydraulic station that a cutoff may not abandon. */
        default boolean cutoffAllowed(double from,double to) {return true;}
    }

    /**
     * The four named field terms behind the bank erodibility {@code E} and the valley-floor edge F (design 4.0). Each is read at
     * the OUTER bank. Production implementations read stored model fields only.
     */
    public interface Bank {
        /** Rock hardness, 0 to 1 ({@code geology.hardnessField()}); lowers E. */
        double hardness(double x, double z);

        /** Alluvium depth in metres (the stored {@code deposit}); raises E. */
        double deposit(double x, double z);

        /** Moisture, 0 to 1 (the stored {@code moisture}); cohesion lowers E. */
        double moisture(double x, double z);

        /** Temperature, 0 to 1 (the stored {@code temperature}); with moisture it is the vegetation-cover proxy. */
        double temperature(double x, double z);

        /** Distance in blocks from the point to the valley-floor edge F, positive inside the floor, 0 or less past it. */
        double floorMargin(double x, double z);

        /** Soft, unconfined ground: E 1 everywhere, no floor edge. */
        static Bank uniform() {
            return new Bank() {
                public double hardness(double x, double z) {
                    return 0;
                }

                public double deposit(double x, double z) {
                    return 0;
                }

                public double moisture(double x, double z) {
                    return 0;
                }

                public double temperature(double x, double z) {
                    return 0;
                }

                public double floorMargin(double x, double z) {
                    return Double.POSITIVE_INFINITY;
                }
            };
        }
    }

    /** Alluvium depth at which the deposit term saturates (metres); a design ESTIMATE, a LOOK constant. */
    public static final double DEPOSIT_REF = 4;

    /**
     * The bank erodibility from the four field terms (design 4.0): hardness lowers it, alluvium raises it, moisture cohesion and
     * the vegetation proxy lower it. The vegetation cover is a pure proxy of temperature and moisture (the snapshot stores no
     * vegetation field): {@code cover = smooth((T - .25) / .5) * smooth((M - .2) / .5)}. The weights are LOOK constants
     * (ESTIMATE, not fitted to a source); the result is 0.1 to 1.6.
     */
    public static double bankErodibility(double hardness, double deposit, double moisture, double temperature) {
        double h = RiverMath.clamp(hardness, 0, 1), m = RiverMath.clamp(moisture, 0, 1), t = RiverMath.clamp(temperature, 0, 1);
        double alluvium = RiverMath.smooth(deposit / DEPOSIT_REF);
        double cover = RiverMath.smooth((t - .25) / .5) * RiverMath.smooth((m - .2) / .5);
        double e = (1 - .75 * h) * (1 + .6 * alluvium) * (1 - .3 * m) * (1 - .35 * cover);
        return RiverMath.clamp(e, .1, 1.6);
    }

    /** The descent path of one segment, first to last point; its ends are the segment's fixed nodes. */
    public record Segment(double[] x, double[] z, long seed) {
        public Segment {
            if (x.length != z.length || x.length < 2) throw new IllegalArgumentException("a segment needs two or more points");
        }
    }

    // ---- outputs ------------------------------------------------------------------------------------------------------

    /**
     * One abandoned loop (RT-R2b), a PRODUCT of the run: its nodes are the live centreline's nodes at the step the cutoff happened,
     * cut out of it. {@code step} is the 1-based step it happened at; {@code oxbow} is true while the loop is younger than the
     * oxbow life (a neck cutoff keeps its lake for {@link #OXBOW_LIFE} of the run, a chute loop for half of that), a SCAR (silted
     * and vegetated) after; {@code chute} says which kind of cutoff made it; {@code station} is the descent-path coordinate
     * {@code u} (blocks from the segment start) at the middle of the loop.
     */
    public record Cutoff(int step, boolean oxbow, boolean chute, double station, double[] x, double[] z) {}

    /** A history snapshot of the whole centreline at the end of step {@code step} (every {@code N_MAX / 16} steps). */
    public record Snapshot(int step, double[] x, double[] z) {}
    /** Opt-in diagnostic snapshot. Arrays are detached copies; actualStep distinguishes
     *  repeated padding after convergence from additional evolution. No extra arrays exist
     *  on the ordinary growth path. Observers must collect only, never sample a live model. */
    public record ObservedSnapshot(int step,int actualStep,double[] x,double[] z,double[] station) {}

    /** The history holds this many snapshots (RT-R2b). */
    public static final int SNAPSHOTS = 16;
    /** A neck cutoff's loop is an OXBOW lake for this fraction of N_MAX, then a SCAR; a chute loop for half of that (PROVISIONAL LOOK). */
    public static final double OXBOW_LIFE = .25;
    /** A neck: two nodes more than this many W apart along the arc that come within {@link #NECK_GAP_W} W of each other. */
    static final double NECK_ARC_W = 4, NECK_GAP_W = 1;
    /** A bend can take a chute only above this sinuosity (arc over chord); the chute probability rises over the next {@link #CHUTE_SPAN}. */
    static final double CHUTE_FROM = 1.5, CHUTE_SPAN = .75;
    /** In the single-valued mode a bend whose steepest edge is within this many degrees of the cap takes a chute (it would pass it). */
    static final double CHUTE_CAP_MARGIN_DEG = 4;
    /** The sinuosity a bend pressed against the cap is rated above what its clipped line shows (PROVISIONAL LOOK). */
    static final double CAP_HIDDEN = .3;
    private static final int SALT_CHUTE = 0x4D43;

    /**
     * @param x            node x
     * @param z            node z
     * @param width        node width after the width law
     * @param curvature    signed curvature (1/blocks, positive turning counter-clockwise), 3-point filtered
     * @param pointBarSide +1 where the inner bank (point bar) is on the left, -1 on the right, 0 where the line is straight
     * @param station      the node's coordinate {@code u} along the given descent path (monotone)
     * @param seedX        the seed polyline's x (the descent path plus the disturbance), for before and after pictures
     * @param seedZ        the seed polyline's z
     * @param stats        the run's own RG-1 to RG-5, RG-7 and RG-8 statistics ({@link MeanderRunStats})
     * @param cutoffs      the abandoned loops in step order (RT-R2b; empty with {@code cutoffs} off)
     * @param snapshots    {@link #SNAPSHOTS} snapshots of the centreline, every {@code N_MAX / 16} steps (empty with {@code cutoffs} off)
     * @param steps        migration steps taken
     * @param capHolds     node moves shortened or refused by the single-valued cap or the full mode's neck guard
     * @param converged    true when the run ended because no node moved more than the stop threshold
     */
    public record Result(double[] x, double[] z, double[] width, double[] curvature, byte[] pointBarSide, double[] station,
                         double[] seedX, double[] seedZ, MeanderRunStats stats, List<Cutoff> cutoffs, List<Snapshot> snapshots,
                         int steps, int capHolds, boolean converged) {}

    // ---- the law ------------------------------------------------------------------------------------------------------

    /** TEST SEAM: sees the live centreline (arrays are the law's own: read, never keep) just before each cutoff is applied. */
    interface CutObserver {
        void beforeCut(int step, boolean chute, double[] x, double[] z);
    }

    /** One segment, the whole law. */
    public static Result grow(Segment seg, Station st, Bank bank, MeanderGrowthOptions opt) {
        return grow(seg, st, bank, opt, null);
    }

    /** Production cache entry: an over-budget run is discarded, never served at reduced precision.
     *  The limit is checked during seed/resampling allocation as well as before each migration step. */
    public static Result growBounded(Segment seg, Station st, Bank bank, MeanderGrowthOptions opt, int maxNodes) {
        return growBounded(seg,st,bank,opt,maxNodes,null);
    }
    public static Result growBounded(Segment seg,Station st,Bank bank,MeanderGrowthOptions opt,int maxNodes,
                                     java.util.function.Consumer<ObservedSnapshot> observer) {
        if(maxNodes<7)throw new IllegalArgumentException("at least seven nodes required");
        return grow(seg,st,bank,opt,null,maxNodes,observer);
    }

    static Result grow(Segment seg, Station st, Bank bank, MeanderGrowthOptions opt, CutObserver obs) {
        return grow(seg,st,bank,opt,obs,Integer.MAX_VALUE,null);
    }

    private static Result grow(Segment seg, Station st, Bank bank, MeanderGrowthOptions opt, CutObserver obs,int maxNodes,
                               java.util.function.Consumer<ObservedSnapshot> observer) {
        Seed seed = seed(seg, st, bank, opt,maxNodes);
        if(seed==null)return null;
        int n = seed.x.length;
        boolean bounded=maxNodes<Integer.MAX_VALUE;
        int taper=taperNodes(n,opt,bounded);
        double[] x = seed.x.clone(), z = seed.z.clone(), u = seed.u.clone();
        double cx = seg.x[seg.x.length - 1] - seg.x[0], cz = seg.z[seg.z.length - 1] - seg.z[0];
        double chordLen = StrictMath.hypot(cx, cz);
        double chx = chordLen > 0 ? cx / chordLen : 1, chz = chordLen > 0 ? cz / chordLen : 0;
        double capCos = StrictMath.cos(StrictMath.toRadians(opt.capDegrees()));

        int steps = 0, capHolds = 0;
        boolean converged = false;
        double motionWindow=0;int motionSteps=0;
        List<Pending> pending = new ArrayList<>();
        List<Snapshot> snapshots = new ArrayList<>();
        if(observer!=null)observer.accept(new ObservedSnapshot(0,0,x.clone(),z.clone(),u.clone()));
        for (int step = 0; step < opt.maxSteps() && n >= 7; step++) {
            double[][] rs = bounded ? resampleBounded(x,z,u,st,opt,bank,maxNodes)
                    : resampleIfNeeded(x, z, u, st, opt,maxNodes);
            if(rs!=null&&rs.length==0)return null;
            if (rs != null) {
                x = rs[0];
                z = rs[1];
                u = rs[2];
                n = x.length;
            }
            if (n < 7) break;
            double[] arc = new double[n];
            for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
            double[] w = new double[n];
            for (int i = 0; i < n; i++) w[i] = st.width(u[i]);
            double[] minimumHalf=bounded?minimumHalfWidths(u,st,.3):null;
            double[] c = dimensionlessCurvature(x, z, arc, w);

            // R1 = omega C + gamma (upstream kernel average of C)
            double[] move = new double[n];
            double[] nx = new double[n], nz = new double[n];
            double maxRel = 0;
            double[] kloc = localSinuosity(x, z, arc, u, w, opt);
            double[] eNode = new double[n];
            double[] depth=new double[n];
            for(int i=0;i<n;i++)depth[i]=st.hydraulicDepth(u[i]);
            double[] conv = upstreamKernelAverage(c, arc, w, depth, opt);
            for (int i = 2; i < n - 2; i++) {
                double tx = x[i + 1] - x[i - 1], tz = z[i + 1] - z[i - 1], tl = StrictMath.hypot(tx, tz);
                if (!(tl > 0)) continue;
                tx /= tl;
                tz /= tl;
                nx[i] = tz;
                nz[i] = -tx; // right normal: outward for a left-turning bend
                double sum = conv[i];
                double r1 = opt.omega() * c[i] + opt.gamma() * sum;
                // E(s) at the outer bank
                double side = c[i] >= 0 ? 1 : -1;
                double bx = x[i] + side * nx[i] * w[i] * .5, bz = z[i] + side * nz[i] * w[i] * .5;
                double e = st.erodibility(u[i]) * interpolate(seed.etaU, seed.bankNoise, u[i]) * bankErodibility(bank.hardness(bx, bz), bank.deposit(bx, bz),
                        bank.moisture(bx, bz), bank.temperature(bx, bz));
                e *= RiverMath.smooth(bank.floorMargin(bx, bz) / w[i]);
                eNode[i] = e;
                double stop = RiverMath.smooth((st.sinuosity(u[i]) - kloc[i]) / opt.stopBand());
                move[i] = opt.rate() * e * stop * RiverMath.smooth((Math.min(i - 1, n - 2 - i)) / (double) taper) * Math.min(Math.min(rolloff(c[i], opt), rolloff(c[i - 1], opt)),
                        Math.min(Math.min(rolloff(c[i + 1], opt), rolloff(c[i - 2], opt)), rolloff(c[i + 2], opt))) * r1; // in W, along the right normal
                if (opt.singleValued()) move[i] *= softCap(x, z, i, nx[i], nz[i], move[i] * w[i], chx, chz, opt);
                maxRel = Math.max(maxRel, Math.abs(move[i]));
            }
            // the migration rate is smoothed along the line (an artificial viscosity: the upstream lag of R1 is advective and
            // steepens a front into a knee, so adjacent nodes may not be given unrelated displacements)
            for (int pass = 0; pass < RATE_PASSES; pass++) {
                double[] t = move.clone();
                for (int i = 2; i < n - 2; i++) move[i] = .25 * t[i - 1] + .5 * t[i] + .25 * t[i + 1];
            }
            maxRel = 0;
            for (int i = 2; i < n - 2; i++) maxRel = Math.max(maxRel, Math.abs(move[i]));
            double scale = maxRel > opt.stepCapW() ? opt.stepCapW() / maxRel : 1;
            double moved = 0;
            for (int i = 2; i < n - 2; i++) {
                if (move[i] == 0) continue;
                double dx = move[i] * scale * w[i] * nx[i], dz = move[i] * scale * w[i] * nz[i];
                double f = 1;
                boolean accepted = false;
                for (int attempt = 0; attempt < 4 && !accepted; attempt++, f *= .5) {
                    double ax = x[i] + dx * f, az = z[i] + dz * f;
                    if(bounded) {
                        // Both incident edges must carry the minimum .6 W body. A legal vertex
                        // alone can still connect across a rock spur between two valley arms.
                        if(!moveFits(x,z,u,i,ax,az,minimumHalf,bank))continue;
                    } else if (bank.floorMargin(ax, az) < 0 && bank.floorMargin(x[i], z[i]) >= 0) continue;
                    if (opt.singleValued() && !capOk(x, z, i, ax, az, chx, chz, capCos)) continue;
                    // part 1 holds a node that would close a neck; with cutoffs on the neck closes and is cut (below)
                    if (!opt.cutoffs() && !opt.singleValued() && !neckOk(x, z, arc, i, ax, az, w[i])) continue;
                    x[i] = ax;
                    z[i] = az;
                    accepted = true;
                    moved = Math.max(moved, StrictMath.hypot(dx * f, dz * f) / w[i]);
                    if (attempt > 0) capHolds++;
                }
                if (!accepted) capHolds++;
            }
            steps++;
            boolean cut = false;
            if (opt.cutoffs()) {
                int before = pending.size();
                double[][] c1 = bounded
                        ? cutChutesBounded(x,z,u,eNode,st,opt,seg.seed(),steps,chx,chz,pending,bank,maxNodes)
                        : cutChutes(x, z, u, eNode, st, opt, seg.seed(), steps, chx, chz, pending, obs);
                if (c1 != null) {
                    x = c1[0];
                    z = c1[1];
                    u = c1[2];
                }
                // Migration is finished for this step. Reuse its private arrays for lengths,
                // widths and the neck search boxes, even if a chute shortened the line.
                double[][] c2 = bounded ? cutNecksBounded(x,z,u,st,steps,pending,bank,maxNodes,arc,w,move)
                        : cutNecks(x, z, u, st, steps, pending, obs, arc, w, move);
                if (c2 != null) {
                    x = c2[0];
                    z = c2[1];
                    u = c2[2];
                }
                n = x.length;
                cut = pending.size() > before;
                while (snapshots.size() < SNAPSHOTS && steps >= snapshotStep(snapshots.size(), opt.maxSteps())) {
                    snapshots.add(new Snapshot(snapshotStep(snapshots.size(), opt.maxSteps()), x.clone(), z.clone()));
                    if(observer!=null)observer.accept(new ObservedSnapshot(snapshots.getLast().step(),steps,x.clone(),z.clone(),u.clone()));
                }
            }
            // A short, resistant real reach may initially move less than .01 W per step while
            // still accumulating substantial migration. Judge bounded production runs over a
            // fixed relaxation window; true zero motion is already an equilibrium. Keep the
            // historical one-step criterion for the unbounded law's existing callers.
            if(bounded) {
                if(cut){motionWindow=0;motionSteps=0;}
                else {motionWindow+=moved;motionSteps++;}
            }
            if (!cut && (bounded?(moved==0||motionSteps>=16&&motionWindow<opt.stopMoveW()):moved<opt.stopMoveW())) {
                converged = true;
                break;
            }
            if(bounded&&motionSteps>=16){motionWindow=0;motionSteps=0;}
        }
        // a run that stopped early has a history that no longer changes: the remaining snapshots are its final line
        while (opt.cutoffs() && snapshots.size() < SNAPSHOTS) {
            snapshots.add(new Snapshot(snapshotStep(snapshots.size(), opt.maxSteps()), x.clone(), z.clone()));
            if(observer!=null)observer.accept(new ObservedSnapshot(snapshots.getLast().step(),steps,x.clone(),z.clone(),u.clone()));
        }
        List<Cutoff> cutoffs = new ArrayList<>();
        for (Pending p : pending) {
            double life = OXBOW_LIFE * opt.maxSteps() * (p.chute ? .5 : 1);
            cutoffs.add(new Cutoff(p.step, opt.maxSteps() - p.step < life, p.chute, p.station, p.x, p.z));
        }

        // output
        n = x.length;
        double[] arc = new double[n], wk = new double[n];
        for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        for (int i = 0; i < n; i++) wk[i] = st.width(u[i]);
        double[] c = n >= 3 ? dimensionlessCurvature(x, z, arc, wk) : new double[n];
        double[] curvature = new double[n], width = new double[n];
        byte[] side = new byte[n];
        for (int i = 0; i < n; i++) {
            curvature[i] = c[i] / wk[i];
            side[i] = (byte) (Math.abs(c[i]) < .02 ? 0 : c[i] > 0 ? 1 : -1);
            double eta = interpolate(seed.etaU, seed.eta, u[i]);
            double wv = wk[i] * (1 + opt.widthA() * Math.abs(c[i])) * StrictMath.exp(opt.widthSigma() * eta);
            width[i] = RiverMath.clamp(wv, opt.widthMin() * wk[i], opt.widthMax() * wk[i]);
        }
        MeanderRunStats stats = MeanderRunStats.of(x, z, width);
        return new Result(x, z, width, curvature, side, u, seed.x, seed.z, stats, cutoffs, snapshots, steps,
                capHolds, converged);
    }

    /** The corners where a cutoff joins the line are rounded: this many nodes each side of the join, {@link #JOIN_PASSES} 1-2-1 passes. */
    static final int JOIN_REACH = 6, JOIN_PASSES = 6;

    /**
     * The flow rounds the mouth of a cutoff: 1-2-1 smoothing of the nodes {@code lo..hi} (the pinned end nodes excepted). The
     * migration's tight-bend roll-off would otherwise freeze the sharp corner a cut leaves. A convex combination of positions: the
     * chord coordinate stays increasing and no edge leaves the single-valued cone.
     */
    private static void round(double[] x, double[] z, int lo, int hi) {
        int a = Math.max(2, lo), b = Math.min(x.length - 3, hi);
        for (int pass = 0; pass < JOIN_PASSES; pass++) {
            double[] tx = x.clone(), tz = z.clone();
            for (int i = a; i <= b; i++) {
                x[i] = .25 * tx[i - 1] + .5 * tx[i] + .25 * tx[i + 1];
                z[i] = .25 * tz[i - 1] + .5 * tz[i] + .25 * tz[i + 1];
            }
        }
    }

    /** An abandoned loop while the run is going (dated at the end, when the age is known). */
    record Pending(int step, boolean chute, double station, double[] x, double[] z) {}

    /** The nominal step of snapshot {@code k} (0-based): {@code (k + 1) N_MAX / 16}. */
    static int snapshotStep(int k, int maxSteps) {
        return (int) ((k + 1L) * maxSteps / SNAPSHOTS);
    }

    // ---- cutoffs (RT-R2b) ---------------------------------------------------------------------------------------------

    /** A cut and its rounded joins are one transaction. A rejected shortcut leaves both the
     * live line and the abandoned-loop history untouched; no lake may record a cut that failed. */
    static double[][] cutNecksBounded(double[] x,double[] z,double[] u,Station st,int step,
                                     List<Pending> out,Bank bank,int maxNodes) {
        return cutNecksBounded(x,z,u,st,step,out,bank,maxNodes,null,null,null);
    }

    private static double[][] cutNecksBounded(double[] x,double[] z,double[] u,Station st,int step,
                                              List<Pending> out,Bank bank,int maxNodes,double[] arc,double[] w,double[] boxes) {
        List<Pending> staged=new ArrayList<>();
        double[][] candidate=cutNecks(x,z,u,st,step,staged,null,arc,w,boxes);
        return commitCut(candidate,staged,out,st,bank,maxNodes);
    }

    static double[][] cutChutesBounded(double[] x,double[] z,double[] u,double[] eNode,Station st,
                                      MeanderGrowthOptions opt,long seed,int step,double chx,double chz,
                                      List<Pending> out,Bank bank,int maxNodes) {
        List<Pending> staged=new ArrayList<>();
        double[][] candidate=cutChutes(x,z,u,eNode,st,opt,seed,step,chx,chz,staged,null,maxNodes);
        return commitCut(candidate,staged,out,st,bank,maxNodes);
    }

    private static double[][] commitCut(double[][] candidate,List<Pending> staged,List<Pending> out,
                                        Station st,Bank bank,int maxNodes) {
        if(candidate==null||candidate[0].length>maxNodes||!corridorFits(candidate[0],candidate[1],candidate[2],st,bank,.3))return null;
        out.addAll(staged);
        return candidate;
    }

    /**
     * NECK cutoffs: two nodes more than {@code 4 W} apart along the arc that come within {@code 1 W} of each other. The loop
     * between them is cut out of the line (the two nodes become neighbours) and recorded; the closest pair goes first. Returns
     * null when nothing was cut. The pinned end nodes (two at each end) are never part of a loop.
     */
    static double[][] cutNecks(double[] x, double[] z, double[] u, Station st, int step, List<Pending> out, CutObserver obs) {
        return cutNecks(x, z, u, st, step, out, obs, null, null, null);
    }

    private static double[][] cutNecks(double[] x, double[] z, double[] u, Station st, int step, List<Pending> out,
                                       CutObserver obs, double[] arc, double[] w, double[] boxes) {
        boolean any = false;
        for (int guard = 0; guard < 64; guard++) {
            int n = x.length;
            if (n < 12) break;
            // A chute can add nodes. All three arrays came from the same migration step.
            if (arc == null || arc.length < n) {
                arc = new double[n];
                w = new double[n];
                boxes = new double[n];
            }
            arc[0] = 0;
            for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
            for (int i = 0; i < n; i++) w[i] = st.width(u[i]);
            int bi = -1, bj = -1;
            double best = NECK_GAP_W * NECK_GAP_W;
            // Bound consecutive groups of downstream nodes. Rebuild after every cut and rounding.
            // Both endpoints stay outside the search. Short lines need no index.
            int group = n < 48 ? n : 8;
            int end = n - 1;
            if (group < n) {
                for (int start = 2, b = 0; start < end; start += group, b += 4) {
                    double minX = x[start], maxX = minX, minZ = z[start], maxZ = minZ;
                    int limit = Math.min(start + group, end);
                    for (int j = start + 1; j < limit; j++) {
                        minX = Math.min(minX, x[j]); maxX = Math.max(maxX, x[j]);
                        minZ = Math.min(minZ, z[j]); maxZ = Math.max(maxZ, z[j]);
                    }
                    boxes[b] = minX; boxes[b + 1] = maxX; boxes[b + 2] = minZ; boxes[b + 3] = maxZ;
                }
            }
            for (int i = 1; i <= n - 3; i++) {
                double far = NECK_ARC_W * w[i];
                int first = (i - 1) / group;
                double gap = Math.abs(w[i]) * NECK_GAP_W;
                for (int start = 2 + first * group, b = 4 * first; start < end; start += group, b += 4) {
                    // Subtract as in the point test. At a gap of one width on either axis the
                    // squared ratio cannot beat one, including at equality. Keep original tie order.
                    if (group < n && (boxes[b] - x[i] >= gap || x[i] - boxes[b + 1] >= gap
                            || boxes[b + 2] - z[i] >= gap || z[i] - boxes[b + 3] >= gap)) continue;
                    int limit = Math.min(start + group, end);
                    for (int j = Math.max(i + 1, start); j < limit; j++) {
                        if (arc[j] - arc[i] <= far) continue;
                        if (!st.cutoffAllowed(u[i], u[j])) continue;
                        double dx = x[j] - x[i], dz = z[j] - z[i];
                        double r = (dx * dx + dz * dz) / (w[i] * w[i]);
                        if (r < best) {
                            best = r;
                            bi = i;
                            bj = j;
                        }
                    }
                }
            }
            if (bi < 0) break;
            if (obs != null) obs.beforeCut(step, false, x, z);
            out.add(new Pending(step, false, u[(bi + bj) / 2], Arrays.copyOfRange(x, bi, bj + 1), Arrays.copyOfRange(z, bi, bj + 1)));
            int m = n - (bj - bi - 1);
            double[] nx = new double[m], nz = new double[m], nu = new double[m];
            System.arraycopy(x, 0, nx, 0, bi + 1);
            System.arraycopy(z, 0, nz, 0, bi + 1);
            System.arraycopy(u, 0, nu, 0, bi + 1);
            System.arraycopy(x, bj, nx, bi + 1, n - bj);
            System.arraycopy(z, bj, nz, bi + 1, n - bj);
            System.arraycopy(u, bj, nu, bi + 1, n - bj);
            x = nx;
            z = nz;
            u = nu;
            round(x, z, bi - JOIN_REACH, bi + 1 + JOIN_REACH);
            any = true;
        }
        return any ? new double[][] {x, z, u} : null;
    }

    /**
     * CHUTE cutoffs: a bend (the stretch between two zero crossings of the curvature, lobes under {@code .04} merged into their
     * neighbour) of sinuosity above {@link #CHUTE_FROM} takes a chute across its point bar with a per-step probability
     * {@code chuteRate x smooth((P - 1.5) / .75) x E x (.5 + Phi)}: it rises with the bend's sinuosity, and is higher on loose
     * banks (E, the bank erodibility the migration just used) and at high supply (Constantine and Dunne 2008; Micheli and Larsen
     * 2011). In the single-valued mode a bend whose steepest edge is within {@link #CHUTE_CAP_MARGIN_DEG} of the cap would pass it,
     * so it is rated {@link #CAP_HIDDEN} higher in sinuosity (RT-R2a held that node at the cap instead). The chute joins the bend's 25 % node and its
     * 75 % node; the nodes between are the abandoned loop. The draw is a hash of (seed, step, the apex's station).
     */
    static double[][] cutChutes(double[] x, double[] z, double[] u, double[] eNode, Station st, MeanderGrowthOptions opt, long seed,
                                int step, double chx, double chz, List<Pending> out, CutObserver obs) {
        return cutChutes(x,z,u,eNode,st,opt,seed,step,chx,chz,out,obs,Integer.MAX_VALUE);
    }

    private static double[][] cutChutes(double[] x, double[] z, double[] u, double[] eNode, Station st, MeanderGrowthOptions opt, long seed,
                                int step, double chx, double chz, List<Pending> out, CutObserver obs,int maxNodes) {
        int n = x.length;
        if (n < 12) return null;
        double[] arc = new double[n], w = new double[n];
        for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        for (int i = 0; i < n; i++) w[i] = st.width(u[i]);
        double[] c = dimensionlessCurvature(x, z, arc, w);
        // lobes: [start, end] node ranges of constant curvature sign, then lobes under LOBE_MIN merge into the previous one
        List<int[]> lobes = new ArrayList<>();
        int start = 2;
        for (int i = 3; i <= n - 3; i++) {
            if ((c[i] >= 0) != (c[i - 1] >= 0)) {
                lobes.add(new int[] {start, i});
                start = i;
            }
        }
        lobes.add(new int[] {start, n - 3});
        List<int[]> bends = new ArrayList<>();
        for (int[] lobe : lobes) {
            double peak = 0;
            for (int i = lobe[0]; i <= lobe[1]; i++) peak = Math.max(peak, Math.abs(c[i]));
            if (peak < MeanderRunStats.LOBE_MIN && !bends.isEmpty()) bends.get(bends.size() - 1)[1] = lobe[1];
            else bends.add(lobe.clone());
        }
        double capRad = StrictMath.toRadians(opt.capDegrees() - CHUTE_CAP_MARGIN_DEG);
        List<int[]> chutes = new ArrayList<>();
        for (int[] b : bends) {
            if (b[1] - b[0] < 8) continue;
            double chord = StrictMath.hypot(x[b[1]] - x[b[0]], z[b[1]] - z[b[0]]);
            if (!(chord > 0)) continue;
            double p = (arc[b[1]] - arc[b[0]]) / chord;
            int apex = b[0];
            double meanE = 0;
            int ne = 0;
            for (int i = b[0]; i <= b[1]; i++) {
                if (Math.abs(c[i]) > Math.abs(c[apex])) apex = i;
                if (eNode[i] > 0) {
                    meanE += eNode[i];
                    ne++;
                }
            }
            meanE = ne > 0 ? meanE / ne : 1;
            // a bend pressed against the single-valued cap is, physically, a bend of higher sinuosity than the line can show: it
            // is rated CAP_HIDDEN higher (never a certainty: the steep arms sit at the bend's ends, so a
            // chute across the middle does not relieve them, and a certain chute would repeat every step)
            double pe = p;
            if (opt.singleValued()) {
                double steepest = 0;
                for (int i = b[0]; i < b[1]; i++) steepest = Math.max(steepest, edgeAngle(x[i], z[i], x[i + 1], z[i + 1], chx, chz));
                if (steepest >= capRad) pe = p + CAP_HIDDEN;
            }
            double prob = opt.chuteRate() * RiverMath.smooth((pe - CHUTE_FROM) / CHUTE_SPAN) * meanE * (.5 + st.supply(u[apex]));
            if (prob > 0 && RiverMath.unit(seed, step, (long) StrictMath.floor(u[apex] * 4), SALT_CHUTE) < prob) {
                int len = b[1] - b[0];
                int ia = b[0] + (int) StrictMath.round(.25 * len), ib = b[0] + (int) StrictMath.round(.75 * len);
                if (ib - ia >= 3&&st.cutoffAllowed(u[ia],u[ib])) chutes.add(new int[] {ia, ib, apex});
            }
        }
        if (chutes.isEmpty()) return null;
        if (obs != null) obs.beforeCut(step, true, x, z);
        // records in order along the line; the line is rebuilt from the last chute back so the earlier indices stay valid
        for (int[] ch : chutes) {
            out.add(new Pending(step, true, u[ch[2]], Arrays.copyOfRange(x, ch[0], ch[1] + 1), Arrays.copyOfRange(z, ch[0], ch[1] + 1)));
        }
        for (int k = chutes.size() - 1; k >= 0; k--) {
            int ia = chutes.get(k)[0], ib = chutes.get(k)[1];
            double len = StrictMath.hypot(x[ib] - x[ia], z[ib] - z[ia]);
            int k2 = Math.max(0, (int) StrictMath.round(len / (opt.nodeSpacingW() * w[ia])) - 1);
            int m = x.length - (ib - ia - 1) + k2;
            if(m>maxNodes)return null;
            double[] nx = new double[m], nz = new double[m], nu = new double[m];
            System.arraycopy(x, 0, nx, 0, ia + 1);
            System.arraycopy(z, 0, nz, 0, ia + 1);
            System.arraycopy(u, 0, nu, 0, ia + 1);
            for (int q = 1; q <= k2; q++) {
                double t = q / (double) (k2 + 1);
                nx[ia + q] = x[ia] + (x[ib] - x[ia]) * t;
                nz[ia + q] = z[ia] + (z[ib] - z[ia]) * t;
                nu[ia + q] = u[ia] + (u[ib] - u[ia]) * t;
            }
            System.arraycopy(x, ib, nx, ia + 1 + k2, x.length - ib);
            System.arraycopy(z, ib, nz, ia + 1 + k2, x.length - ib);
            System.arraycopy(u, ib, nu, ia + 1 + k2, x.length - ib);
            x = nx;
            z = nz;
            u = nu;
            round(x, z, ia - JOIN_REACH, ia + k2 + 1 + JOIN_REACH);
            // w is only read at ia (before it moves) for chutes of earlier index, whose nodes are unchanged
        }
        return new double[][] {x, z, u};
    }

    /**
     * Migration falls off for tight bends: the rate peaks at an apex radius of 2 to 3 W and declines for smaller radii
     * (Hickin and Nanson 1975; Hickin 1974), so a bend stops tightening near {@code Rc = tightRadiusW}. The factor of a node is the smallest over the node and its two neighbours either side, so the flanks stop with the apex (a lone stopped apex would be squeezed by the moving flanks). 1 for {@code Rc/W >= easeRadiusW},
     * 0 for {@code Rc/W <= rolloffW}; the 3-point filtered curvature is used.
     */
    static double rolloff(double c, MeanderGrowthOptions opt) {
        double a = Math.abs(c);
        if (a < 1e-9) return 1;
        return RiverMath.smooth((1 / a - opt.tightRadiusW()) / (opt.easeRadiusW() - opt.tightRadiusW()));
    }

    /**
     * {@code sum_xi C(s - xi) G(xi) / sum G} with {@code G = exp(-xi / L)}, {@code L = D / (2 Cf)}, evaluated by the exact
     * recursion of the exponential kernel instead of a 40-node sum (the 20 W truncation of the design changes the sum by under
     * 4e-4 at W/D 20 and Cf .01, where L is 2.5 W). Normalised over the nodes that exist upstream of the node.
     */
    static double[] upstreamKernelAverage(double[] c, double[] arc, double[] w, MeanderGrowthOptions opt) {
        int n = c.length;
        double[] out = new double[n];
        double s = 0, g = 0;
        for (int i = 0; i < n; i++) {
            double decay = w[i] / (2 * opt.friction() * opt.widthToDepth());
            double keep = i == 0 ? 0 : StrictMath.exp(-(arc[i] - arc[i - 1]) / decay);
            s = c[i] + keep * s;
            g = 1 + keep * g;
            out[i] = s / g;
        }
        return out;
    }

    /** Hydraulic relaxation along physical arc length. The exponential kernel integrates each
     * piecewise-linear curvature segment, so adding collinear knots does not change its weight.
     * Variable depth uses the segment's mean depth. This is a kinematic flow-response approximation,
     * not a resolved velocity field or a calibrated migration clock. */
    static double[] upstreamKernelAverage(double[] c,double[] arc,double[] w,double[] depth,MeanderGrowthOptions opt) {
        int n=c.length;boolean hydraulic=false;
        if(arc.length!=n||w.length!=n||depth.length!=n)throw new IllegalArgumentException("matching hydraulic arrays required");
        for(double d:depth) {
            if(Double.isNaN(d))continue;
            if(!(d>0)||!Double.isFinite(d))throw new IllegalArgumentException("positive finite hydraulic depth required");
            hydraulic=true;
        }
        // Preserve the historical law exactly for callers without hydraulic information.
        if(!hydraulic)return upstreamKernelAverage(c,arc,w,opt);
        double[] out=new double[n];if(n==0)return out;
        out[0]=c[0];double integral=0,weight=0;
        for(int i=1;i<n;i++) {
            double ds=arc[i]-arc[i-1];
            if(ds<0||!Double.isFinite(ds))throw new IllegalArgumentException("monotone finite arc required");
            if(ds==0){out[i]=out[i-1];continue;}
            double before=Double.isNaN(depth[i-1])?w[i-1]/opt.widthToDepth():depth[i-1];
            double after=Double.isNaN(depth[i])?w[i]/opt.widthToDepth():depth[i];
            double decay=(before+after)/(4*opt.friction()),a=ds/decay;
            double keep=StrictMath.exp(-a),total=-StrictMath.expm1(-a);
            double left=a<1e-4?a*(.5+a*(-1./3+a*(1./8-a/30))):(total-a*keep)/a;
            double right=total-left;
            integral=keep*integral+decay*(left*c[i-1]+right*c[i]);
            weight=keep*weight+decay*total;
            out[i]=integral/weight;
        }
        return out;
    }

    // ---- the seed -----------------------------------------------------------------------------------------------------

    private static final class Seed {
        double[] x, z, u, etaU, eta, bankNoise;
    }

    static Seed seed(Segment seg, Station st, Bank bank, MeanderGrowthOptions opt) {
        return seed(seg,st,bank,opt,Integer.MAX_VALUE);
    }

    private static Seed seed(Segment seg, Station st, Bank bank, MeanderGrowthOptions opt,int maxNodes) {
        double[] sx = seg.x(), sz = seg.z();
        int m = sx.length;
        double[] arc = new double[m];
        for (int i = 1; i < m; i++) arc[i] = arc[i - 1] + StrictMath.hypot(sx[i] - sx[i - 1], sz[i] - sz[i - 1]);
        double total = arc[m - 1];
        // nodes every W/2 along the descent path
        List<double[]> pts = new ArrayList<>();
        double a = 0;
        int seg0 = 0;
        pts.add(new double[] {sx[0], sz[0], 0});
        while (true) {
            double ds = opt.nodeSpacingW() * st.width(a);
            if (!(ds > 0)) throw new IllegalArgumentException("station width must be positive");
            if (a + ds > total - .5 * ds) break;
            if(pts.size()>=maxNodes-1)return null;
            a += ds;
            while (seg0 < m - 2 && arc[seg0 + 1] < a) seg0++;
            double span = arc[seg0 + 1] - arc[seg0], t = span > 0 ? (a - arc[seg0]) / span : 0;
            pts.add(new double[] {sx[seg0] + (sx[seg0 + 1] - sx[seg0]) * t, sz[seg0] + (sz[seg0 + 1] - sz[seg0]) * t, a});
        }
        pts.add(new double[] {sx[m - 1], sz[m - 1], total});
        int n = pts.size();
        boolean bounded=maxNodes<Integer.MAX_VALUE;
        int taper=taperNodes(n,opt,bounded);
        Seed s = new Seed();
        s.x = new double[n];
        s.z = new double[n];
        s.u = new double[n];
        for (int i = 0; i < n; i++) {
            s.x[i] = pts.get(i)[0];
            s.z[i] = pts.get(i)[1];
            s.u[i] = pts.get(i)[2];
        }
        double[] seedHalf=bounded?minimumHalfWidths(s.u,st,.5):null;
        // A production run meets an existing channel: preserve both endpoint positions AND its
        // original sampled end tangents. Pinning node 1 only after smoothing had rotated the join.
        int fixed=bounded?2:1;
        for (int pass = 0; pass < opt.seedSmooth() && n > 3; pass++) {
            double[] tx = s.x.clone(), tz = s.z.clone();
            for (int i = fixed; i < n - fixed; i++) {
                double ax=.25*s.x[i-1]+.5*s.x[i]+.25*s.x[i+1];
                double az=.25*s.z[i-1]+.5*s.z[i]+.25*s.z[i+1];
                if(!bounded||moveFits(tx,tz,s.u,i,ax,az,seedHalf,bank)) {tx[i]=ax;tz[i]=az;}
            }
            s.x = tx;
            s.z = tz;
        }
        // AR(2) direction series (Ferguson 1976)
        double omega0 = 2 * Math.PI * opt.nodeSpacingW() / opt.lambdaW();
        double h = -StrictMath.log(1 - opt.bandwidth() * omega0 / 2);
        double r = StrictMath.exp(-h), b1 = 2 * r * StrictMath.cos(omega0), b2 = -r * r;
        double varFactor = (1 - b2) / ((1 + b2) * ((1 - b2) * (1 - b2) - b1 * b1)); // Var(theta) / sigma_e^2 of an AR(2)
        double sigmaTheta2 = 2 * (opt.seedSinuosity() - 1);
        double sigmaE = StrictMath.sqrt(sigmaTheta2 / varFactor);
        // disturbances come in clusters (tributary inflow, a slump, an outcrop): the innovation size and the dominant wavelength
        // wander slowly along the segment, so neighbouring bends differ in size and wavelength (PROVISIONAL LOOK constants)
        double phiM = StrictMath.exp(-opt.nodeSpacingW() / opt.seedCorrW());
        double innoM = StrictMath.sqrt(1 - phiM * phiM);
        double amp = gauss(seg.seed(), -3 - BURN_KEY, SALT_MOD), wav = gauss(seg.seed(), -4 - BURN_KEY, SALT_MOD + 1);
        double th1 = 0, th2 = 0;
        double[] theta = new double[n];
        for (int j = -BURN_IN; j < n; j++) {
            amp = phiM * amp + innoM * gauss(seg.seed(), j < 0 ? BURN_KEY + j : j, SALT_MOD);
            wav = phiM * wav + innoM * gauss(seg.seed(), j < 0 ? BURN_KEY + j : j, SALT_MOD + 1);
            double w0 = omega0 / StrictMath.exp(opt.seedWavelengthSigma() * wav);
            double hj = -StrictMath.log(1 - opt.bandwidth() * w0 / 2);
            double rj = StrictMath.exp(-hj), c1 = 2 * rj * StrictMath.cos(w0), c2 = -rj * rj;
            double vf = (1 - c2) / ((1 + c2) * ((1 - c2) * (1 - c2) - c1 * c1));
            double sd = StrictMath.sqrt(sigmaTheta2 / vf) * RiverMath.clamp(StrictMath.exp(opt.seedAmplitudeSigma() * amp), SEED_AMP_MIN, SEED_AMP_MAX);
            double th = c1 * th1 + c2 * th2 + sd * gauss(seg.seed(), j < 0 ? BURN_KEY + j : j, SALT_AR);
            th2 = th1;
            th1 = th;
            if (j >= 0) theta[j] = th;
        }
        // integrate to a lateral offset, remove the closing ramp, taper, pin the end nodes
        double[] edge = new double[n];
        double[] y = new double[n];
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + StrictMath.hypot(s.x[i] - s.x[i - 1], s.z[i] - s.z[i - 1]);
        for (int i = 1; i < n; i++) y[i] = y[i - 1] + StrictMath.sin(theta[i]) * (cum[i] - cum[i - 1]);
        double closing = y[n - 1];
        for (int i = 0; i < n; i++) {
            double ramp = cum[n - 1] > 0 ? closing * cum[i] / cum[n - 1] : 0;
            double window = RiverMath.smooth(Math.min(i, n - 1 - i) / (double) taper);
            edge[i] = (y[i] - ramp) * window;
        }
        double[] nx = new double[n], nz = new double[n];
        for (int i = 0; i < n; i++) {
            int a0 = Math.max(0, i - 1), a1 = Math.min(n - 1, i + 1);
            double tx = s.x[a1] - s.x[a0], tz = s.z[a1] - s.z[a0], tl = StrictMath.hypot(tx, tz);
            nx[i] = tl > 0 ? -tz / tl : 0;
            nz[i] = tl > 0 ? tx / tl : 1;
        }
        for (int i = 0; i < n; i++) {
            double off = i < 2 || i > n - 3 ? 0 : edge[i];
            // the seed lies in the valley floor: a disturbance that would leave it is shortened (the wall is part of the ground)
            for (int attempt = 0; attempt < 8 && off != 0 && (bounded
                    ? !moveFits(s.x,s.z,s.u,i,s.x[i]+off*nx[i],s.z[i]+off*nz[i],seedHalf,bank)
                    : bank.floorMargin(s.x[i]+off*nx[i],s.z[i]+off*nz[i])<0); attempt++)
                off = attempt == 7 ? 0 : off * .5;
            s.x[i] += off * nx[i];
            s.z[i] += off * nz[i];
        }
        // width AR(1) by station (unit variance, correlation length widthCorrW)
        double phi = StrictMath.exp(-opt.nodeSpacingW() / opt.widthCorrW());
        double inno = StrictMath.sqrt(1 - phi * phi);
        s.etaU = s.u.clone();
        s.eta = new double[n];
        double e = gauss(seg.seed(), -1, SALT_WIDTH);
        for (int i = 0; i < n; i++) {
            e = phi * e + inno * gauss(seg.seed(), i, SALT_WIDTH);
            s.eta[i] = e;
        }
        // sub-cell bank heterogeneity: a lognormal AR(1) on E with a long correlation (clay plugs, root mats, cemented gravel)
        double phiB = StrictMath.exp(-opt.nodeSpacingW() / opt.bankCorrW());
        double innoB = StrictMath.sqrt(1 - phiB * phiB);
        s.bankNoise = new double[n];
        double b = gauss(seg.seed(), -2, SALT_BANK);
        for (int i = 0; i < n; i++) {
            b = phiB * b + innoB * gauss(seg.seed(), i, SALT_BANK);
            s.bankNoise[i] = StrictMath.exp(opt.bankSigma() * b - .5 * opt.bankSigma() * opt.bankSigma());
        }
        return s;
    }

    /** Short production runs need an active interior: two fixed ends must not taper the whole run.
     * Long runs retain the configured boundary layer; no amplitude or target is increased. */
    private static int taperNodes(int nodes,MeanderGrowthOptions opt,boolean bounded) {
        return bounded?Math.min(opt.taperNodes(),Math.max(2,(nodes-4)/4)):opt.taperNodes();
    }

    /** A standard normal draw from two hashed uniforms (Box-Muller). */
    static double gauss(long seed, long i, int salt) {
        double u1 = 1 - RiverMath.unit(seed, i, 0, salt), u2 = RiverMath.unit(seed, i, 1, salt);
        return StrictMath.sqrt(-2 * StrictMath.log(u1)) * StrictMath.cos(2 * Math.PI * u2);
    }

    // ---- geometry helpers ---------------------------------------------------------------------------------------------

    /** Bounded production guard shared by migration, seed changes, resampling and complete
     * rounded cutoffs. Sampling and per-edge cost match the final geometry validator. The
     * immutable floor is sampled directly, including between vertices across valley spurs. */
    static boolean corridorFits(double[] x,double[] z,double[] u,Station st,Bank bank,double halfWidthFactor) {
        double[] half=minimumHalfWidths(u,st,halfWidthFactor);
        for(int i=0;i<x.length-1;i++)
            if(!edgeFits(x[i],z[i],x[i+1],z[i+1],half[i],half[i+1],bank))return false;
        return true;
    }

    /** The same minimum physical body is used during growth and final production width fitting.
     * Every edge's nominal maximum propagates into its two endpoint bounds; run ends keep full width. */
    public static double[] minimumWidths(double[] u,Station st) {return minimumWidths(u,st,.6);}

    private static double[] minimumWidths(double[] u,Station st,double factor) {
        int n=u.length;double[] widths=new double[n];
        for(int i=0;i<n;i++)widths[i]=factor*st.width(u[i]);
        for(int i=0;i<n-1;i++) {
            double minimum=factor*st.maximumWidth(u[i],u[i+1]);
            widths[i]=Math.max(widths[i],minimum);widths[i+1]=Math.max(widths[i+1],minimum);
        }
        if(st.preserveEndWidths()) {
            widths[0]=Math.max(widths[0],st.width(u[0]));widths[n-1]=Math.max(widths[n-1],st.width(u[n-1]));
        }
        return widths;
    }

    private static double[] minimumHalfWidths(double[] u,Station st,double halfWidthFactor) {
        double[] widths=minimumWidths(u,st,2*halfWidthFactor);
        for(int i=0;i<widths.length;i++)widths[i]*=.5;
        return widths;
    }

    private static boolean moveFits(double[] x,double[] z,double[] u,int i,double ax,double az,
                                    double[] half,Bank bank) {
        return (i==0||edgeFits(x[i-1],z[i-1],ax,az,half[i-1],half[i],bank))
                &&(i==x.length-1||edgeFits(ax,az,x[i+1],z[i+1],half[i],half[i+1],bank));
    }

    private static boolean edgeFits(double ax,double az,double bx,double bz,double halfA,double halfB,Bank bank) {
        double spacing=Math.min(8,.5*Math.min(halfA,halfB));
        double length=StrictMath.hypot(bx-ax,bz-az);
        if(!Double.isFinite(length)||!Double.isFinite(halfA)||!Double.isFinite(halfB)||!(spacing>0))return false;
        int samples=Math.max(1,(int)StrictMath.ceil(length/spacing));
        if(samples>128)return false;
        for(int i=0;i<=samples;i++) {
            double t=i/(double)samples;
            double reserve=halfA+(halfB-halfA)*t;
            double px=ax+(bx-ax)*t,pz=az+(bz-az)*t;
            if(!(bank.floorMargin(px,pz)>=reserve))return false;
            // Interpolated asymmetric floor tables need not be a perfect signed distance field:
            // station changes can put a real bank outside even when the centre has enough margin.
            if(length>1e-12) {
                double nx=-(bz-az)/length*reserve,nz=(bx-ax)/length*reserve;
                if(!(bank.floorMargin(px+nx,pz+nz)>=0)||!(bank.floorMargin(px-nx,pz-nz)>=0))return false;
            }
        }
        return true;
    }

    /** {@code C = kappa W}: heading change per arc over W, at the interior nodes, 1-2-1 filtered once (the 3-point filter). */
    static double[] dimensionlessCurvature(double[] x, double[] z, double[] arc, double[] w) {
        int n = x.length;
        double[] c = new double[n];
        double[] heading = new double[n - 1];
        for (int i = 0; i < n - 1; i++) heading[i] = StrictMath.atan2(z[i + 1] - z[i], x[i + 1] - x[i]);
        for (int i = 1; i < n - 1; i++) {
            double d = heading[i] - heading[i - 1];
            while (d > Math.PI) d -= 2 * Math.PI;
            while (d < -Math.PI) d += 2 * Math.PI;
            double span = .5 * (arc[i + 1] - arc[i - 1]);
            c[i] = span > 0 ? d / span * w[i] : 0;
        }
        double[] f = c.clone();
        for (int pass = 0; pass < CURVATURE_PASSES; pass++) {
            double[] t = f.clone();
            for (int i = 2; i < n - 2; i++) f[i] = .25 * t[i - 1] + .5 * t[i] + .25 * t[i + 1];
        }
        return f;
    }

    /** Sinuosity over a window of +- lambda0 of arc around each node. */
    static double[] localSinuosity(double[] x, double[] z, double[] arc, double[] u, double[] w, MeanderGrowthOptions opt) {
        int n = x.length;
        double[] k = new double[n];
        int lo = 0, hi = 0;
        for (int i = 0; i < n; i++) {
            double lambda0 = opt.lambdaW() * w[i];
            while (lo < i && arc[lo] < arc[i] - lambda0) lo++;
            if (hi < i) hi = i;
            while (hi < n - 1 && arc[hi + 1] <= arc[i] + lambda0) hi++;
            double chord = StrictMath.hypot(x[hi] - x[lo], z[hi] - z[lo]);
            k[i] = chord > 1e-9 ? (arc[hi] - arc[lo]) / chord : 1;
        }
        return k;
    }

    /** Resamples the interior (between the two pinned nodes at each end) when an edge is far from its target length. */
    static double[][] resampleIfNeeded(double[] x, double[] z, double[] u, Station st, MeanderGrowthOptions opt) {
        return resampleIfNeeded(x,z,u,st,opt,Integer.MAX_VALUE);
    }

    /** Refuse a reconnecting chord across a valley wall, retaining the previous valid vertices. */
    static double[][] resampleBounded(double[] x,double[] z,double[] u,Station st,MeanderGrowthOptions opt,Bank bank,int maxNodes) {
        double[][] candidate=resampleIfNeeded(x,z,u,st,opt,maxNodes);
        if(candidate==null||candidate.length==0)return candidate;
        return corridorFits(candidate[0],candidate[1],candidate[2],st,bank,.3)?candidate:null;
    }

    private static double[][] resampleIfNeeded(double[] x, double[] z, double[] u, Station st, MeanderGrowthOptions opt,int maxNodes) {
        int n = x.length;
        boolean need = false;
        for (int i = 2; i < n - 3 && !need; i++) {
            double len = StrictMath.hypot(x[i + 1] - x[i], z[i + 1] - z[i]);
            double target = opt.nodeSpacingW() * st.width(.5 * (u[i] + u[i + 1]));
            if (len > 1.5 * target || len < .6 * target) need = true;
        }
        if (!need) return null;
        int a0 = 1, a1 = n - 2;
        double[] arc = new double[n];
        for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        double base = arc[a0], len = arc[a1] - base;
        List<double[]> out = new ArrayList<>();
        out.add(new double[] {x[0], z[0], u[0]});
        out.add(new double[] {x[a0], z[a0], u[a0]});
        double a = 0;
        int j = a0;
        while (true) {
            double uHere = interp(arc, u, base + a, j);
            double ds = opt.nodeSpacingW() * st.width(uHere);
            if(!(ds>0))throw new IllegalArgumentException("station width must be positive");
            if (a + ds > len - .5 * ds) break;
            if(out.size()>=maxNodes-2)return new double[0][];
            a += ds;
            while (j < a1 - 1 && arc[j + 1] < base + a) j++;
            double span = arc[j + 1] - arc[j], t = span > 0 ? (base + a - arc[j]) / span : 0;
            out.add(new double[] {x[j] + (x[j + 1] - x[j]) * t, z[j] + (z[j + 1] - z[j]) * t, u[j] + (u[j + 1] - u[j]) * t});
        }
        out.add(new double[] {x[a1], z[a1], u[a1]});
        out.add(new double[] {x[n - 1], z[n - 1], u[n - 1]});
        int m = out.size();
        double[][] r = new double[3][m];
        for (int i = 0; i < m; i++) {
            r[0][i] = out.get(i)[0];
            r[1][i] = out.get(i)[1];
            r[2][i] = out.get(i)[2];
        }
        return r;
    }

    private static double interp(double[] arc, double[] v, double at, int hint) {
        int j = Math.max(0, Math.min(arc.length - 2, hint));
        while (j < arc.length - 2 && arc[j + 1] < at) j++;
        double span = arc[j + 1] - arc[j], t = span > 0 ? (at - arc[j]) / span : 0;
        return v[j] + (v[j + 1] - v[j]) * t;
    }

    private static double interpolate(double[] xs, double[] ys, double at) {
        int idx = Arrays.binarySearch(xs, at);
        if (idx >= 0) return ys[idx];
        int hi = -idx - 1;
        if (hi <= 0) return ys[0];
        if (hi >= xs.length) return ys[xs.length - 1];
        double t = (at - xs[hi - 1]) / (xs[hi] - xs[hi - 1]);
        return ys[hi - 1] + (ys[hi] - ys[hi - 1]) * t;
    }

    /**
     * Eases a move that would steepen an edge toward the cap: 1 while the worse adjacent edge is more than {@code SOFT_BAND_DEG}
     * under the cap, falling smoothly to 0 at the cap (a hard hold of one node would leave a one-node kink).
     */
    private static double softCap(double[] x, double[] z, int i, double nx, double nz, double dist, double chx, double chz,
                                  MeanderGrowthOptions opt) {
        double ax = x[i] + dist * nx, az = z[i] + dist * nz;
        double after = Math.max(edgeAngle(x[i - 1], z[i - 1], ax, az, chx, chz), edgeAngle(ax, az, x[i + 1], z[i + 1], chx, chz));
        double before = Math.max(edgeAngle(x[i - 1], z[i - 1], x[i], z[i], chx, chz),
                edgeAngle(x[i], z[i], x[i + 1], z[i + 1], chx, chz));
        if (after <= before) return 1;
        return RiverMath.smooth((opt.capDegrees() - Math.toDegrees(before)) / SOFT_BAND_DEG);
    }

    /** Width of the soft approach to the 75 degree cap, degrees. */
    static final double SOFT_BAND_DEG = 25;

    private static double edgeAngle(double x0, double z0, double x1, double z1, double chx, double chz) {
        double l = StrictMath.hypot(x1 - x0, z1 - z0);
        if (!(l > 0)) return 0;
        return StrictMath.acos(RiverMath.clamp(((x1 - x0) * chx + (z1 - z0) * chz) / l, -1, 1));
    }

    /**
     * The single-valued cap: both edges of node {@code i} moved to {@code (ax, az)} must keep their heading within the cap of the
     * chord, or at least not be worse than they were (an edge already beyond the cap is not made worse).
     */
    private static boolean capOk(double[] x, double[] z, int i, double ax, double az, double chx, double chz, double capCos) {
        return edgeOk(x[i - 1], z[i - 1], x[i], z[i], x[i - 1], z[i - 1], ax, az, chx, chz, capCos)
                && edgeOk(x[i], z[i], x[i + 1], z[i + 1], ax, az, x[i + 1], z[i + 1], chx, chz, capCos);
    }

    private static boolean edgeOk(double ox0, double oz0, double ox1, double oz1, double nx0, double nz0, double nx1, double nz1,
                                  double chx, double chz, double capCos) {
        double nl = StrictMath.hypot(nx1 - nx0, nz1 - nz0), ol = StrictMath.hypot(ox1 - ox0, oz1 - oz0);
        if (!(nl > 0)) return false;
        double cn = ((nx1 - nx0) * chx + (nz1 - nz0) * chz) / nl;
        if (cn >= capCos) return true;
        double co = ol > 0 ? ((ox1 - ox0) * chx + (oz1 - oz0) * chz) / ol : 1;
        return cn >= co; // already beyond the cap: not worse
    }

    /** Full mode: the node may not come within 1 W of a part of the line more than 4 W away along the arc. */
    private static boolean neckOk(double[] x, double[] z, double[] arc, int i, double ax, double az, double w) {
        double r2 = w * w, far = 4 * w;
        for (int j = 0; j < x.length; j++) {
            if (j == i || Math.abs(arc[j] - arc[i]) <= far) continue;
            double dx = x[j] - ax, dz = z[j] - az;
            if (dx * dx + dz * dz < r2) return false;
        }
        return true;
    }
}
