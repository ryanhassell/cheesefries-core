package org.realisticworldgen.planet.riverform;

import org.realisticworldgen.planet.Drainage;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.RiverNetwork;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** RIVER-REALISM 3.3, 3.4, 3.6, 5.4 (RR-8b): the RILL above every head, the dry groove and the seep at an arid wet start, and the
 *  converging side rills on LARGE and VERY_LARGE. Every head is a runoff kind here (the spring, snowmelt and karst kinds arrive with
 *  RR-8c and the pool feature). Water appears, it is never added: a rill carries a ramp from 0 at its source to the head's emergent
 *  discharge {@code Qe} at the head, so the traced reach below it is untouched.
 *
 *  <h2>Two stages</h2>
 *  <b>Plan</b> (construction, from drainage alone, order independent): the waypoint polyline that climbs the largest inflow from the
 *  head to the coarse divide, the rill length {@code L_rill} (3.3), the corridor half width and the stamped box. <b>Profile</b> (lazy,
 *  cached per head, built through {@link RiverFeatures#profile}): the line is TRACED on {@code groundForProfile} in 4 m steps inside
 *  the corridor and levelled in the formed ground (3.4), so a rill sits in the hollow the player sees. Neither depends on the order in
 *  which columns are sampled. Pure and deterministic; everything uses {@code StrictMath}.
 *
 *  <p>Units: every coordinate of a plan or profile is METRES in the head's face frame ({@code grid unit x cellWidth}); the feature
 *  box handed to {@link RiverFeatures} is in grid units, as the stamping needs. */
public final class Headwaters implements RiverFeatures.Source {
    /** The trace step, the groove depth under the ground, the largest rise of the level per step (a cascade, never a wall), the
     *  deepest cut below the ground, and the depth of the dry groove under the rill level (3.4, 3.6). */
    public static final double STEP = 4, GROOVE = 1.0, RISE = 3.0, MAX_CUT = 2.5, DRY_DEPTH = .6;
    /** Adjustment 1 (physics debt, see the RR-8b commit): the groove may shrink to this where the fine ground is no higher than the water
     *  already standing at the head, instead of ending the rill there (the bank, raised at most one block, then contains the water); and
     *  MAX_CUT is 4.0 (4.0 was tried and made a 5 m slot that fails the continuity tests: back at the card's 2.5, so the 80-odd heads that sit in a notch deeper than that have no rill). */
    public static final double MIN_GROOVE = -1.0;
    /** The rill half width bounds (3.4) and the bank (raise-only) reach in half widths (5.4). */
    public static final double HR_MIN = HydraulicLaw.H_RILL, HR_MAX = 2.5, BANK_REACH = 2.5;
    /** The pocket of an arid seep: its radius range in blocks and its pool radius (3.6). */
    public static final double POCKET_MIN = 2, POCKET_MAX = 4, POOL_RADIUS = 1.2;
    /** The most the cut may exceed MAX_CUT at a head that sits in a notch, and the steps over which that extra allowance tapers away. */
    public static final double NOTCH_MAX = 14, NOTCH_STEPS = 8;
    private static final int CLIMB_LIMIT = 64;
    private static final double[] HEADINGS = {-45, -22.5, 0, 22.5, 45};

    /** The stored geometry of one head's rill, from drainage only. */
    public record Plan(int head, int face, double[] x, double[] z, double lRill, double dDiv, double corridor, double moisture,
                       double arid, double[] sideFraction, double[] sideAngle, double hr, double qe,
                       double minX, double minZ, double maxX, double maxZ) {
        /** Metres from the coarse divide centre to the top of the rill, 0 where the rill reaches it. */
        public double topToDivide() { return Math.max(0, dDiv - lRill); }
    }
    /** One traced line: points {@code 0..source}, the head at 0. {@code level} never decreases with the index. */
    public record Line(double[] x, double[] z, double[] level, int source, int wetTo, double hr, double qe, double scale, int stop) {
        /** Why the trace ended: {@link #LENGTH} reached L_rill, or the ground stopped rising, a cut would be too deep, the bank falls too far, no candidate lies in the corridor or the face. */
        public static final int LENGTH = 0, FLAT = 1, DEEP = 2, FALL = 3, CORRIDOR = 4;
        public int points() { return source + 1; }
        public double arc() { return source * STEP; }
    }
    /** A head's finished profile: the main rill, its side rills and the seep (centre, level, pocket radius; none when {@code !seep}). */
    public record Profile(int head, Line main, Line[] sides, boolean seep, double seepX, double seepZ, double seepLevel, double pocket, Head kindHead) {
        public boolean rill() { return main.source >= 1; }
    }

    /** RR-9. The look a head's source kind stands in the formed ground (3.7): {@code kind} is the REALISED look ({@link RiverFeatures.Kind#POOL},
     *  {@code KARST_POOL}, {@code SEEP} for a break-spring notch or a pool that did not fit, {@code SEEP_MEADOW}, {@code SNOW_HOLLOW},
     *  {@code APRON}, {@code HEADCUT}), centred at {@code (cx, cz)} metres, {@code radius} blocks, water at {@code level}, with the upslope
     *  heading {@code (ux, uz)}; {@code extra} is the rock step height of a karst pool against a slope (0 for a flat boil pool) or the
     *  headcut height; {@code fallback} marks a pool that fell back to the notch look. */
    public record Head(RiverFeatures.Kind kind, boolean fallback, double cx, double cz, double radius, double level, double ux, double uz, double extra) {}

    private final PlanetGrid grid;
    private final Drainage drainage;
    private final RiverNetwork rivers;
    private final float[] moisture;
    private final long seed;
    private final double cw, bar;
    private final RiverFeatures.Ground ground;
    private final boolean sideRills;
    private final Plan[] plans;
    private final Poly[] polys;
    private final ConcurrentHashMap<Integer, Profile> profiles = new ConcurrentHashMap<>();

    /** {@code ground} is {@code PlanetModel.groundForProfile}. */
    public Headwaters(long seed, PlanetGrid grid, Drainage drainage, RiverNetwork rivers, float[] moisture, RiverFeatures.Ground ground) {
        this.seed = seed;this.grid = grid;this.drainage = drainage;this.rivers = rivers;this.moisture = moisture;this.ground = ground;
        this.cw = grid.config.cellWidth();
        this.bar = HydraulicLaw.bar(grid.config.riverDensity());
        this.sideRills = grid.config.resolution() >= 768;
        this.plans = new Plan[grid.count];
        this.polys = new Poly[grid.count];
    }

    // --- stage 1: the plan ----------------------------------------------------------------------------------------------
    @Override public void candidates(RiverFeatures.Context context, Consumer<RiverFeatures.Feature> out) {
        for (int i = 0; i < grid.count; i++) {
            if (!rivers.contains(i) || !rivers.headReach(i)) continue;
            var plan = plan(i);
            plans[i] = plan;polys[i] = new Poly(plan.x, plan.z);
            out.accept(new RiverFeatures.Feature(RiverFeatures.Kind.RILL, 2, i, 0, plan.face,
                    (float) (plan.minX / cw), (float) (plan.minZ / cw), (float) (plan.maxX / cw), (float) (plan.maxZ / cw), 0f, new RillShape(this, i),
                    tube(plan), (.5 * plan.corridor + BANK_REACH * plan.hr + (plan.arid > .3 ? POCKET_MAX : 0)) / cw));
            var look = plannedLook(plan);
            if (look != null) // RR-9: the head's source-kind look rides beside its rill, same box and tube, host the head cell
                out.accept(new RiverFeatures.Feature(look, 2, i, 1, plan.face,
                        (float) (plan.minX / cw), (float) (plan.minZ / cw), (float) (plan.maxX / cw), (float) (plan.maxZ / cw), 0f, new HeadShape(this, i),
                        tube(plan), (.5 * plan.corridor + BANK_REACH * plan.hr + POCKET_MAX) / cw));
        }
    }
    /** The line segments (grid units, {@code x0, z0, x1, z1, ...}) the rill and its side rills can lie within the corridor of: the rework
     *  compares these, not the bounding box of the whole polyline. */
    private double[] tube(Plan p) {
        var poly = new Poly(p.x, p.z);
        double reach = p.lRill + 2 * STEP;
        var out = new ArrayList<Double>();
        double px = p.x[0], pz = p.z[0];
        for (int i = 1; i < p.x.length; i++) {
            if (poly.cum[i] >= reach) break;
            out.add(px / cw);out.add(pz / cw);out.add(p.x[i] / cw);out.add(p.z[i] / cw);px = p.x[i];pz = p.z[i];
        }
        double[] tip = poly.at(reach);
        out.add(px / cw);out.add(pz / cw);out.add(tip[0] / cw);out.add(tip[1] / cw);
        for (int s = 0; s < p.sideFraction.length; s++) {
            double[] sp = sidePoly(poly, p.lRill, p.sideFraction[s], p.sideAngle[s]);
            for (double v : sp) out.add(v / cw);
        }
        double[] a = new double[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }
    private record RillShape(Headwaters owner, int head) implements RiverFeatures.Shape {
        @Override public RiverFeatures.Fx at(RiverFeatures.Feature feature, int face, double gx, double gz, double nearest, double h, double uncarved) {
            return nearest < 1 ? RiverFeatures.Fx.NONE : owner.fx(head, gx * owner.cw, gz * owner.cw);
        }
    }
    private record HeadShape(Headwaters owner, int head) implements RiverFeatures.Shape {
        @Override public RiverFeatures.Fx at(RiverFeatures.Feature feature, int face, double gx, double gz, double nearest, double h, double uncarved) {
            return owner.headFx(head, gx * owner.cw, gz * owner.cw, nearest, h);
        }
    }
    /** The plan of a head cell, or null where it is not a stamped head. */
    public Plan plan(int head) {
        Plan stored = plans[head];
        return stored != null ? stored : buildPlan(head);
    }
    private static double arid(double moisture) { return RiverMath.smooth((.38 - moisture) / .26); }

    private Plan buildPlan(int head) {
        int face = grid.face(head);
        var h = rivers.point(head, 0);
        double m = moisture[head];
        double dd = 2 + 10 * RiverMath.smooth((m - .2) / .6);
        double lh = RiverMath.clamp(500 / dd, 40, 250);
        // waypoints: climb the largest inflow beyond the traced head to the coarse divide
        var wx = new ArrayList<Double>();var wz = new ArrayList<Double>();
        wx.add(h.x() * cw);wz.add(h.z() * cw);
        int c = head;double dDiv = 0;
        for (int step = 0; step < CLIMB_LIMIT; step++) {
            int best = -1;float bestAcc = -1;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int n = grid.neighbor(c, dx, dz);
                if (n == c || grid.face(n) != face || Math.abs(grid.x(n) - grid.x(c)) > 1 || Math.abs(grid.z(n) - grid.z(c)) > 1) continue;
                if (drainage.downstream(n) != c || rivers.contains(n)) continue;
                float acc = drainage.accumulation(n);
                if (acc > bestAcc || acc == bestAcc && n < best) {best = n;bestAcc = acc;}
            }
            if (best < 0) break;
            double px = grid.x(best) * cw, pz = grid.z(best) * cw;
            dDiv += StrictMath.hypot(px - wx.getLast(), pz - wz.getLast());
            wx.add(px);wz.add(pz);c = best;
        }
        double lRill = Math.min(Math.min(Math.max(lh, dDiv - 500 / dd), 3 * cw), 1500);
        // the head's upstream heading, for a polyline shorter than the rill
        var a = rivers.point(head, 0);var b = rivers.point(head, .1);
        double hx = a.x() - b.x(), hz = a.z() - b.z(), hl = StrictMath.hypot(hx, hz);
        if (hl < 1e-9) {hx = 1;hz = 0;hl = 1;}
        hx /= hl;hz /= hl;
        int nv = wx.size();
        double[] x = new double[nv + 1], z = new double[nv + 1];
        for (int i = 0; i < nv; i++) {x[i] = wx.get(i);z[i] = wz.get(i);}
        double[] cum = cumulative(x, z, nv);
        int use = nv;
        if (cum[nv - 1] < lRill + 2 * STEP) { // extend along the last direction (or the head heading) to cover the rill
            double dx = hx, dz = hz;
            if (nv >= 2) {double sl = StrictMath.hypot(x[nv - 1] - x[nv - 2], z[nv - 1] - z[nv - 2]);if (sl > 1e-9) {dx = (x[nv - 1] - x[nv - 2]) / sl;dz = (z[nv - 1] - z[nv - 2]) / sl;}}
            double extra = lRill + 2 * STEP - cum[nv - 1];
            x[nv] = x[nv - 1] + dx * extra;z[nv] = z[nv - 1] + dz * extra;use = nv + 1;
        }
        x = Arrays.copyOf(x, use);z = Arrays.copyOf(z, use);
        double corridor = RiverMath.clamp(.15 * lRill, 10, 32);
        // side rills (3.3 step 5): LARGE and VERY_LARGE, humid heads, one or two, hashed
        int sides = sideRills && m >= .5 ? 1 + (RiverMath.unit(seed, head, 0, 0x51DE) < .5 ? 1 : 0) : 0;
        double[] sf = new double[sides], sa = new double[sides];
        for (int s = 0; s < sides; s++) {
            sf[s] = .3 + .3 * RiverMath.unit(seed, head, s, 0x51DF);
            sa[s] = (RiverMath.unit(seed, head, s, 0x51E0) < .5 ? -1 : 1) * (35 + 30 * RiverMath.unit(seed, head, s, 0x51E1));
        }
        double qe = rivers.emergentShare(head) * drainage.accumulation(head);
        double hr = RiverMath.clamp(HydraulicLaw.halfWidth(qe, 1, bar), HR_MIN, HR_MAX);
        // box: the main corridor and every side corridor, plus the seep pocket and the bank
        double minX = 1e300, minZ = 1e300, maxX = -1e300, maxZ = -1e300;
        var poly = new Poly(x, z);
        for (int i = 0; i < use; i++) {
            if (i > 0 && poly.cum[i] > lRill + 2 * STEP) break;
            minX = Math.min(minX, x[i]);maxX = Math.max(maxX, x[i]);minZ = Math.min(minZ, z[i]);maxZ = Math.max(maxZ, z[i]);
        }
        // the polyline always reaches lRill + 2 STEP, so include the point at exactly that arc
        double[] tip = poly.at(lRill + 2 * STEP);
        minX = Math.min(minX, tip[0]);maxX = Math.max(maxX, tip[0]);minZ = Math.min(minZ, tip[1]);maxZ = Math.max(maxZ, tip[1]);
        for (int s = 0; s < sides; s++) {
            double[] sp = sidePoly(poly, lRill, sf[s], sa[s]);
            for (int i = 0; i < 2; i++) {
                minX = Math.min(minX, sp[2 * i]);maxX = Math.max(maxX, sp[2 * i]);minZ = Math.min(minZ, sp[2 * i + 1]);maxZ = Math.max(maxZ, sp[2 * i + 1]);
            }
        }
        double ext = corridor + 2.5 * HR_MAX + POCKET_MAX + 2; // the corridor, the bank, the seep pocket and 2: all the line can influence
        return new Plan(head, face, x, z, lRill, dDiv, corridor, m, arid(m), sf, sa, hr, qe, minX - ext, minZ - ext, maxX + ext, maxZ + ext);
    }
    private static double[] cumulative(double[] x, double[] z, int n) {
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + StrictMath.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        return cum;
    }
    /** The two end points {@code x0, z0, x1, z1} of a side rill's corridor line: from the main polyline at {@code fraction} of the rill,
     *  turned {@code angle} degrees off the main direction there, half the rill long (plus the trace's reach). */
    private static double[] sidePoly(Poly main, double lRill, double fraction, double angle) {
        double arc = fraction * lRill;
        double[] p = main.at(arc), q = main.at(arc + STEP);
        double dx = q[0] - p[0], dz = q[1] - p[1], dl = StrictMath.hypot(dx, dz);
        if (dl < 1e-9) {dx = 1;dz = 0;dl = 1;}
        dx /= dl;dz /= dl;
        double r = StrictMath.toRadians(angle), cs = StrictMath.cos(r), sn = StrictMath.sin(r);
        double sx = dx * cs - dz * sn, sz = dx * sn + dz * cs;
        double len = .5 * lRill + 2 * STEP;
        return new double[]{p[0], p[1], p[0] + sx * len, p[1] + sz * len};
    }

    /** A polyline in metres with cumulative arc length. */
    static final class Poly {
        final double[] x, z, cum;final int n;
        Poly(double[] x, double[] z) {this.x = x;this.z = z;this.n = x.length;this.cum = cumulative(x, z, n);}
        double length() { return cum[n - 1]; }
        /** The point at arc {@code s} (clamped to the ends). */
        double[] at(double s) {
            if (n == 1) return new double[]{x[0], z[0]};
            double t = RiverMath.clamp(s, 0, cum[n - 1]);
            int i = 0;
            while (i < n - 2 && cum[i + 1] < t) i++;
            double seg = cum[i + 1] - cum[i], f = seg < 1e-12 ? 0 : (t - cum[i]) / seg;
            return new double[]{x[i] + (x[i + 1] - x[i]) * f, z[i] + (z[i + 1] - z[i]) * f};
        }
        /** Distance to the polyline (a point polyline is a point). */
        double dist(double px, double pz) {
            if (n == 1) return StrictMath.hypot(px - x[0], pz - z[0]);
            double best = 1e300;
            for (int i = 0; i + 1 < n; i++) best = Math.min(best, segDist(px, pz, x[i], z[i], x[i + 1], z[i + 1]));
            return best;
        }
        /** The vertex index to steer towards from {@code (px, pz)}: the end of the nearest segment, or the next one when it is within a step. */
        int next(double px, double pz) {
            if (n == 1) return 0;
            double best = 1e300;int bi = 0;double bt = 0;
            for (int i = 0; i + 1 < n; i++) {
                double[] r = segProject(px, pz, x[i], z[i], x[i + 1], z[i + 1]);
                if (r[0] < best) {best = r[0];bi = i;bt = r[1];}
            }
            double remain = (1 - bt) * (cum[bi + 1] - cum[bi]);
            return remain > STEP ? bi + 1 : Math.min(bi + 2, n - 1);
        }
    }
    private static double segDist(double px, double pz, double ax, double az, double bx, double bz) { return segProject(px, pz, ax, az, bx, bz)[0]; }
    /** {distance, parameter in [0,1]} of the nearest point on segment a-b. */
    private static double[] segProject(double px, double pz, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
        double t = l2 < 1e-12 ? 0 : RiverMath.clamp(((px - ax) * dx + (pz - az) * dz) / l2, 0, 1);
        double ex = ax + dx * t - px, ez = az + dz * t - pz;
        return new double[]{StrictMath.sqrt(ex * ex + ez * ez), t};
    }

    // --- stage 2: the profile (3.4) ---------------------------------------------------------------------------------------
    /** The head's profile, built lazily under the per-thread guard and cached; the same whichever sampler touches the head first. */
    public Profile profile(int head) {
        Profile built = profiles.get(head);
        if (built != null) return built;
        Plan plan = plan(head);
        built = RiverFeatures.profile(() -> build(plan));
        Profile prior = profiles.putIfAbsent(head, built);
        return prior != null ? prior : built;
    }
    /** The number of profiles built so far (tests). */
    public int profilesBuilt() { return profiles.size(); }

    private boolean inside(double mx, double mz) {
        double gx = mx / cw, gz = mz / cw;
        return gx >= 0 && gz >= 0 && gx <= grid.n - 1 && gz <= grid.n - 1;
    }
    private double groundAt(int face, double mx, double mz) {
        double n = grid.n;
        return ground.at(face, 2 * (mx / cw + .5) / n - 1, 2 * (mz / cw + .5) / n - 1);
    }

    private Profile build(Plan p) {
        var poly = new Poly(p.x, p.z);
        var a = rivers.point(p.head, 0);var b = rivers.point(p.head, .1);
        double dx = a.x() - b.x(), dz = a.z() - b.z(), dl = StrictMath.hypot(dx, dz);
        if (dl < 1e-9) {dx = 1;dz = 0;dl = 1;}
        var src = rivers.source(p.head);
        double lMax = p.lRill;
        if (src != null) switch (src) { // 3.2: the run of a spring or seep above the head is short, hashed inside the stated range
            case SPRING -> lMax = Math.min(lMax, run(p, 8, 24));
            case BREAK_SPRING -> lMax = Math.min(lMax, run(p, 8, 16));
            case WETLAND, SEEP -> lMax = Math.min(lMax, run(p, 10, 40));
            case GLACIER -> lMax = Math.min(lMax, run(p, 20, 60));
            case SNOWMELT -> lMax = Math.min(lMax, run(p, 20, 80));
            default -> {}
        }
        boolean runoffKind = src == null || src == RiverNetwork.Source.RUNOFF_UPLAND || src == RiverNetwork.Source.DRY_GULLY || src == RiverNetwork.Source.SNOWMELT;
        Line main = trace(p, poly, a.x() * cw, a.z() * cw, dx / dl, dz / dl, StrictMath.floor(rivers.grade(p.head, 0)), lMax, p.hr, p.qe, 1);
        // the seep (3.6): at the wet start of an arid head
        int wetTo = main.source;
        boolean seep = false;double sx = 0, sz = 0, sl = 0, pocket = 0;
        boolean seepKind = src == null || src == RiverNetwork.Source.RUNOFF_UPLAND || src == RiverNetwork.Source.DRY_GULLY;
        if (src == RiverNetwork.Source.KARST_SPRING) { // 3.2: no spring run; a dry gully climbs the pocket valley above the boil pool
            main = new Line(main.x, main.z, main.level, main.source, 0, main.hr, main.qe, 1, main.stop);
        } else if (seepKind && p.arid > .3 && main.source >= 1) {
            wetTo = (int) StrictMath.round(main.source * (1 - .85 * RiverMath.smooth((p.arid - .3) / .4)));
            seep = true;
            sx = main.x[wetTo];sz = main.z[wetTo];sl = main.level[wetTo];
            pocket = POCKET_MIN + (POCKET_MAX - POCKET_MIN) * RiverMath.unit(seed, p.head, 0, 0x5EE9);
            main = new Line(main.x, main.z, main.level, main.source, wetTo, main.hr, main.qe, 1, main.stop);
        } else main = new Line(main.x, main.z, main.level, main.source, main.source, main.hr, main.qe, 1, main.stop);
        // side rills start on the traced main line and converge on it
        var sides = new ArrayList<Line>();
        for (int s = 0; s < p.sideFraction.length && main.source >= 2 && runoffKind; s++) {
            int at = Math.min(main.source, (int) StrictMath.round(p.sideFraction[s] * p.lRill / STEP));
            if (at < 1) continue;
            double[] sp = sidePoly(poly, p.lRill, p.sideFraction[s], p.sideAngle[s]);
            var sidePoly = new Poly(new double[]{sp[0], sp[2]}, new double[]{sp[1], sp[3]});
            double sdx = sp[2] - sp[0], sdz = sp[3] - sp[1], sdl = StrictMath.hypot(sdx, sdz);
            Line line = trace(p, sidePoly, main.x[at], main.z[at], sdx / sdl, sdz / sdl, main.level[at], .5 * p.lRill, p.hr, p.qe, .5);
            if (line.source >= 1) sides.add(line);
        }
        return new Profile(p.head, main, sides.toArray(new Line[0]), seep, sx, sz, sl, pocket, place(p, main, src));
    }
    private double run(Plan p, double lo, double hi) { return lo + (hi - lo) * RiverMath.unit(seed, p.head, 3, 0x52A1); }

    // --- the source-kind looks (RR-9, 3.7 terrain column) --------------------------------------------------------------------
    /** The pool look needs the ground: the ring of 16 directions at the rim must stand at the water level or higher outside the outlet sector. */
    private static final double OUTLET_COS = StrictMath.cos(StrictMath.toRadians(17.5));
    /** The feature kind a head registers (decided from drainage alone, at plan time), or null for none (a lake outlet has no terrain; a
     *  runoff head with no headcut is a shallow hollow, which is the rill's own fading groove). */
    private RiverFeatures.Kind plannedLook(Plan p) {
        var src = rivers.source(p.head);
        if (src == null) return null;
        return switch (src) {
            case SPRING -> RiverFeatures.Kind.POOL;
            case KARST_SPRING -> RiverFeatures.Kind.KARST_POOL;
            case BREAK_SPRING -> RiverFeatures.Kind.SEEP;
            case WETLAND, SEEP -> RiverFeatures.Kind.SEEP_MEADOW;
            case SNOWMELT -> RiverFeatures.Kind.SNOW_HOLLOW;
            case GLACIER -> RiverFeatures.Kind.APRON;
            case RUNOFF_UPLAND, DRY_GULLY -> headcut(p) ? RiverFeatures.Kind.HEADCUT : null;
            default -> null;
        };
    }
    /** 3.7 RUNOFF_UPLAND: a headcut with probability {@code clamp(smooth((arid - .2)/.3) + .3 smooth((S_up - .15)/.15), 0, 1)}, hashed per head. */
    private boolean headcut(Plan p) {
        double prob = RiverMath.clamp(RiverMath.smooth((p.arid - .2) / .3) + .3 * RiverMath.smooth((rivers.headUphillSlope(p.head) - .15) / .15), 0, 1);
        return RiverMath.unit(seed, p.head, 2, 0x4EAD) < prob;
    }
    private Head place(Plan p, Line main, RiverNetwork.Source src) {
        var look = plannedLook(p);
        if (look == null) return null;
        int a = main.wetTo;
        double sx = main.x[a], sz = main.z[a], w = StrictMath.floor(main.level[a]);
        double ux, uz;
        if (a >= 1) {ux = sx - main.x[a - 1];uz = sz - main.z[a - 1];}
        else if (main.source >= 1) {ux = main.x[1] - sx;uz = main.z[1] - sz;}
        else {ux = p.x[1] - p.x[0];uz = p.z[1] - p.z[0];}
        double ul = StrictMath.hypot(ux, uz);
        if (ul < 1e-9) {ux = 1;uz = 0;ul = 1;}
        ux /= ul;uz /= ul;
        double r = RiverMath.clamp(1.5 + 2.5 * StrictMath.sqrt(Math.max(0, p.qe / bar)), 2, 6);
        switch (look) {
            case POOL: return pool(p, look, sx, sz, w, ux, uz, r, false, 0);
            case KARST_POOL: {
                boolean step = rivers.headOnSlope(p.head);
                return pool(p, look, sx, sz, w, ux, uz, RiverMath.clamp(r + 1.5, 3, 7), step, step ? 3 + 3 * RiverMath.unit(seed, p.head, 4, 0x57E9) : 0);
            }
            case SEEP: return new Head(look, false, sx, sz, 1.5, w, ux, uz, 0);
            case SEEP_MEADOW: return new Head(look, false, sx, sz, 4 + 6 * RiverMath.unit(seed, p.head, 5, 0x3EAD), w, ux, uz, 0);
            case SNOW_HOLLOW: return new Head(look, false, sx, sz, 4 + 4 * RiverMath.unit(seed, p.head, 6, 0x5A01), w, ux, uz, 0);
            case APRON: return new Head(look, false, sx, sz, 8 + 8 * RiverMath.unit(seed, p.head, 7, 0xA9F0), w, ux, uz, 0);
            case HEADCUT: return new Head(look, false, sx, sz, 3.2, w, ux, uz, RiverMath.unit(seed, p.head, 8, 0x4C07) < .5 ? 1 : 2);
            default: return null;
        }
    }
    /** An alcove pool (3.7): centred half a radius upslope of the source; when the rim does not fit it moves upslope along the rill, one
     *  block at a time (at most four), and where it never fits it falls back to the break-spring notch. {@code step} marks a karst pool
     *  against a slope: its upstream half then lies against a rock step and needs no rim. */
    private Head pool(Plan p, RiverFeatures.Kind look, double sx, double sz, double w, double ux, double uz, double radius, boolean step, double stepH) {
        for (int t = 0; t <= 4; t++) {
            double off = .5 * radius + t, cx = sx + ux * off, cz = sz + uz * off;
            if (!inside(cx, cz)) break;
            if (groundAt(p.face, cx, cz) - w > (step ? stepH + 1 : MAX_CUT)) break;
            if (ringFits(p.face, cx, cz, radius, ux, uz, w, step)) return new Head(look, false, cx, cz, radius, w, ux, uz, stepH);
        }
        return new Head(RiverFeatures.Kind.SEEP, true, sx, sz, 1.5, w, ux, uz, 0);
    }
    private boolean ringFits(int face, double cx, double cz, double radius, double ux, double uz, double w, boolean step) {
        for (int k = 0; k < 16; k++) {
            double ang = k * StrictMath.PI / 8, dx = StrictMath.cos(ang), dz = StrictMath.sin(ang), up = dx * ux + dz * uz;
            if (-up >= OUTLET_COS || step && up > 0) continue;
            for (double off : new double[]{.5, 1.5}) {
                double px = cx + dx * (radius + off), pz = cz + dz * (radius + off);
                if (!inside(px, pz) || groundAt(face, px, pz) < w) return false;
            }
        }
        return true;
    }
    /** The look's per-column effect: ground, rim and water of the pool, meadow, hollow, apron or scarp. Only outside the traced channel. */
    RiverFeatures.Fx headFx(int head, double x, double z, double nearest, double h) {
        Plan p = plans[head];
        if (p == null || nearest < 1) return RiverFeatures.Fx.NONE;
        if (polys[head].dist(x, z) > p.corridor + 14 + 2 * STEP) return RiverFeatures.Fx.NONE;
        Head k = profile(head).kindHead();
        if (k == null) return RiverFeatures.Fx.NONE;
        double dx = x - k.cx, dz = z - k.cz, d = StrictMath.hypot(dx, dz), w = k.level;
        double up = d < 1e-9 ? 0 : (dx * k.ux + dz * k.uz) / d;
        double R = k.radius;
        switch (k.kind) {
            case POOL, KARST_POOL: {
                double depth = k.kind == RiverFeatures.Kind.POOL ? 2 : 3;
                if (d <= R) return RiverFeatures.Fx.standing(w - 1 - (depth - 1) * RiverMath.smooth(1 - d / R), Double.NEGATIVE_INFINITY, w, 0);
                if (d > R + (k.extra > 0 && up > 0 ? 1.5 : 2)) return RiverFeatures.Fx.NONE;
                if (k.extra > 0 && up > 0) return RiverFeatures.Fx.standing(Double.POSITIVE_INFINITY, w + k.extra, Double.NEGATIVE_INFINITY, 0); // the rock step
                if (-up >= OUTLET_COS) return RiverFeatures.Fx.NONE; // the outlet sector
                return RiverFeatures.Fx.standing(Double.POSITIVE_INFINITY, Math.min(w + 1, h + 1), Double.NEGATIVE_INFINITY, 0);
            }
            case SEEP:
                return d <= R ? RiverFeatures.Fx.standing(w - 1, Double.NEGATIVE_INFINITY, w, 0) : RiverFeatures.Fx.NONE;
            case SEEP_MEADOW: {
                if (d > R) return RiverFeatures.Fx.NONE;
                double t = RiverMath.smooth((R - d) / 2.5), tg = h + RiverMath.clamp(w - h, -2, 2) * t;
                if (d < R - 1.5 && h >= w - .5 && h <= w + 1.5 && vnoise(x, z) > .55)
                    return RiverFeatures.Fx.standing(w - 1, Double.NEGATIVE_INFINITY, w, 0); // a pocket, lowered and filled
                return RiverFeatures.Fx.standing(tg, tg, Double.NEGATIVE_INFINITY, 0);
            }
            case SNOW_HOLLOW:
                return d < R ? RiverFeatures.Fx.standing(h - 1.5 * RiverMath.smooth(1 - d / R), Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, 0) : RiverFeatures.Fx.NONE;
            case APRON: {
                if (d >= R) return RiverFeatures.Fx.NONE;
                double t = RiverMath.smooth((R - d) / (.4 * R)), tg = w + 1 + .1 * (dx * k.ux + dz * k.uz);
                double v = h + RiverMath.clamp(tg - h, -1.5, 1.5) * t;
                return RiverFeatures.Fx.standing(v, v, Double.NEGATIVE_INFINITY, 0);
            }
            case HEADCUT: {
                if (d < 1.2 || d > R || up <= 0) return RiverFeatures.Fx.NONE;
                double rim = h + RiverMath.smooth(2 * up) * Math.max(0, Math.min(w + 1 + k.extra, h + k.extra) - h);
                return RiverFeatures.Fx.standing(Double.POSITIVE_INFINITY, rim, Double.NEGATIVE_INFINITY, 0);
            }
            default: return RiverFeatures.Fx.NONE;
        }
    }
    /** Value noise on a 3 block lattice, a pure hash of the world position (the pockets of a seep meadow). */
    private double vnoise(double x, double z) {
        double fx = x / 3, fz = z / 3, ix = StrictMath.floor(fx), iz = StrictMath.floor(fz), tx = RiverMath.smooth(fx - ix), tz = RiverMath.smooth(fz - iz);
        double a = RiverMath.unit(seed, (long) ix, (long) iz, 0x7E5), b = RiverMath.unit(seed, (long) ix + 1, (long) iz, 0x7E5);
        double c = RiverMath.unit(seed, (long) ix, (long) iz + 1, 0x7E5), e = RiverMath.unit(seed, (long) ix + 1, (long) iz + 1, 0x7E5);
        return RiverMath.lerp(RiverMath.lerp(a, b, tx), RiverMath.lerp(c, e, tx), tz);
    }
    /** The realised look of a head (tests and reports), or null where it has none. */
    public Head look(int head) { return profile(head).kindHead(); }

    /** The trace of 3.4 from {@code (sx, sz)} upslope, heading {@code (hx, hz)}, levelled from {@code level0}. */
    private Line trace(Plan p, Poly poly, double sx, double sz, double hx, double hz, double level0, double lMax, double hr, double qe, double scale) {
        int maxN = (int) StrictMath.ceil(lMax / STEP);
        double[] X = new double[maxN + 1], Z = new double[maxN + 1], L = new double[maxN + 1];
        X[0] = sx;Z[0] = sz;L[0] = level0;
        double[] cx = new double[5], cz = new double[5], g = new double[5];
        boolean[] ok = new boolean[5];
        int source = maxN, stop = Line.LENGTH;
        // a head in the valley the river already cut: the uncarved ground at the start stands this far above the water there, and the rill
        // continues that slot (the sampler's own ground is lower there, under the valley carve), tapering back to MAX_CUT over NOTCH_STEPS
        double notch = Math.max(0, Math.min(NOTCH_MAX, groundAt(p.face, sx, sz) - level0) - MAX_CUT);
        for (int k = 1; k <= maxN; k++) {
            double sum = 0;int count = 0;
            for (int j = 0; j < 5; j++) {
                double r = StrictMath.toRadians(HEADINGS[j]), cs = StrictMath.cos(r), sn = StrictMath.sin(r);
                double rx = hx * cs - hz * sn, rz = hx * sn + hz * cs;
                cx[j] = X[k - 1] + rx * STEP;cz[j] = Z[k - 1] + rz * STEP;
                ok[j] = inside(cx[j], cz[j]);
                if (ok[j]) {g[j] = groundAt(p.face, cx[j], cz[j]);sum += g[j];count++;}
            }
            if (count == 0) {source = k - 1;stop = Line.CORRIDOR;break;}
            double mean = sum / count;
            int next = poly.next(X[k - 1], Z[k - 1]);
            double wa = StrictMath.atan2(poly.z[next] - Z[k - 1], poly.x[next] - X[k - 1]);
            // the candidates by score; the first whose level and bank hold is taken (a notch or a flat on the best-scoring one is not
            // the end of the rill while another candidate climbs)
            double[] score = new double[5];
            for (int j = 0; j < 5; j++) {
                score[j] = Double.POSITIVE_INFINITY;
                if (!ok[j] || poly.dist(cx[j], cz[j]) > p.corridor) continue;
                double ca = StrictMath.atan2(cz[j] - Z[k - 1], cx[j] - X[k - 1]);
                double d = Math.abs(ca - wa);
                if (d > StrictMath.PI) d = 2 * StrictMath.PI - d;
                score[j] = g[j] - mean + .25 * StrictMath.toDegrees(d) / 45;
            }
            int firstFail = -1;boolean taken = false;
            double nx = 0, nz = 0, level = 0, ux = 0, uz = 0;
            for (int attempt = 0; attempt < 5 && !taken; attempt++) {
                int best = -1;double bestScore = Double.POSITIVE_INFINITY;
                for (int j = 0; j < 5; j++) if (score[j] < bestScore) {bestScore = score[j];best = j;}
                if (best < 0) break;
                score[best] = Double.POSITIVE_INFINITY;
                double gk = g[best];nx = cx[best];nz = cz[best];
                int fail = -1;
                if (gk - MIN_GROOVE < L[k - 1]) fail = Line.FLAT;
                else {
                    level = Math.min(Math.max(gk - GROOVE, L[k - 1]), L[k - 1] + RISE);
                    if (gk - level > MAX_CUT + notch * Math.max(0, 1 - (k - 1) / NOTCH_STEPS)) fail = Line.DEEP;
                    else {
                        ux = nx - X[k - 1];uz = nz - Z[k - 1];double ul = StrictMath.hypot(ux, uz);
                        ux /= ul;uz /= ul;
                        if (crossFall(p.face, nx, nz, ux, uz, hr + 1, gk) > gk - level + 1 - .25) fail = Line.FALL; // the raise-only bank (one block) must still reach the water
                    }
                }
                if (fail < 0) taken = true; else if (firstFail < 0) firstFail = fail;
            }
            if (!taken) {source = k - 1;stop = firstFail < 0 ? Line.CORRIDOR : firstFail;break;}
            X[k] = nx;Z[k] = nz;L[k] = level;hx = ux;hz = uz;
            if (k * STEP >= lMax) {source = k;break;}
        }
        int n = source + 1;
        return new Line(Arrays.copyOf(X, n), Arrays.copyOf(Z, n), Arrays.copyOf(L, n), source, source, hr, qe, scale, stop);
    }
    /** The larger drop of the ground from the line to the two points {@code off} metres either side along the normal. */
    private double crossFall(int face, double x, double z, double hx, double hz, double off, double g0) {
        double drop = 0;
        for (int side = -1; side <= 1; side += 2) {
            double px = x - hz * off * side, pz = z + hx * off * side;
            if (inside(px, pz)) drop = Math.max(drop, g0 - groundAt(face, px, pz));
        }
        return drop;
    }

    // --- the per-column effect (5.4) ----------------------------------------------------------------------------------------
    private static final class Hit {double ratio = Double.POSITIVE_INFINITY, level, index, flow;boolean wet;}

    /** The effect of one head's rill, side rills and seep on the column at metres {@code (x, z)}. */
    RiverFeatures.Fx fx(int head, double x, double z) {
        Plan p = plans[head];
        if (p == null) return RiverFeatures.Fx.NONE;
        // cheap cull before any profile is built: farther from the corridor line than it can reach
        double reach = p.corridor + 14 + 2 * STEP;
        if (polys[head].dist(x, z) > reach) return RiverFeatures.Fx.NONE;
        Profile pr = profile(head);
        if (!pr.rill()) return RiverFeatures.Fx.NONE;
        Hit best = new Hit();
        nearest(pr.main, x, z, best);
        for (var side : pr.sides) nearest(side, x, z, best);
        RiverFeatures.Fx out = RiverFeatures.Fx.NONE;
        if (best.ratio < BANK_REACH) { // a rill and its bank reach 2.5 half widths
            double water = StrictMath.floor(best.level);
            if (best.wet) out = RiverFeatures.Fx.rill(best.ratio, water - HydraulicLaw.HEAD_DEPTH, water, best.flow, water + 1 - RiverMath.smooth((best.ratio - 1) / 1.5), head); // the raise-only bank tapers to nothing at 2.5 half widths, so the bank edge is not a step
            else if (best.ratio < 1) out = RiverFeatures.Fx.standing(best.level - DRY_DEPTH, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, 0);
        }
        if (pr.seep) {
            double r = StrictMath.hypot(x - pr.seepX, z - pr.seepZ);
            if (r <= pr.pocket) {
                double w = StrictMath.floor(pr.seepLevel);
                var pocket = r <= POOL_RADIUS ? RiverFeatures.Fx.standing(w - HydraulicLaw.HEAD_DEPTH, Double.NEGATIVE_INFINITY, w, 0)
                        : RiverFeatures.Fx.standing(w, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, 0);
                out = out.merge(pocket);
            }
        }
        return out;
    }
    private void nearest(Line line, double x, double z, Hit best) {
        for (int i = 0; i + 1 <= line.source; i++) {
            double[] r = segProject(x, z, line.x[i], line.z[i], line.x[i + 1], line.z[i + 1]);
            double ratio = r[0] / line.hr;
            if (ratio < best.ratio) {
                best.ratio = ratio;
                best.index = i + r[1];
                best.level = line.level[i] + (line.level[i + 1] - line.level[i]) * r[1];
                best.wet = best.index <= line.wetTo + 1e-9;
                best.flow = line.qe * line.scale * Math.max(.02, 1 - best.index / line.source);
            }
        }
    }

    /** The plans of every stamped head, in head order (tests and reports). */
    public List<Plan> plans() {
        var out = new ArrayList<Plan>();
        for (Plan plan : plans) if (plan != null) out.add(plan);
        return out;
    }
}
