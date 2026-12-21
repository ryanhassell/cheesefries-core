package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/**
 * The sampler's vortex machinery (SEVERE-VORTICES 1.1, 1.2, 3.2 and 4, task SV-4): the records of a frame pair matched by
 * id and interpolated to a tick ({@link VortexView}), the analytic wind, pressure, rain, cloud and sky fields of the
 * cyclone profile {@code S_tc} and the tornado Rankine vortex, and the virtual {@code TC_TOWER} cells.
 *
 * <p>The sampler adds the FULL analytic {@code V(r)} and {@code p'(r)} to the quantised base (the frame holds the base wind
 * and base {@code p'} only), so nothing is counted twice and the int8 wire range never clips a hurricane. With no vortex
 * in either frame nothing here runs and every sample is bit-identical to phase 2's.
 *
 * <p><b>Smoothness.</b> A vortex's every contribution is scaled by its {@link VortexView#presence} and is exactly zero
 * beyond its reach, so a record entering or leaving the packet's nearest-4 and nearest-12 caps (a newcomer or a dropped
 * record of a pair) ramps over the pair instead of popping. The set of points that can feel a vortex is the sampler's
 * {@code vortexZone} ({@code Parts.vortexZone}): outside it a sample is bit-identical to the same sample without the
 * vortex, so the phase-1 smoothness contract holds there unchanged.
 *
 * <p><b>Virtual cells.</b> {@link #virtualCells} emits {@link CellView}s of kind {@link CellView#KIND_TC_TOWER}: an
 * eyewall ring of towers and towers along each rainband arm. They are not in the packet and not in the physics, carry no
 * lightning, have stable ids (vortex id, ring, index) and turn with the INTEGRATED band phase. Selection is nearest first
 * inside {@link #VIRTUAL_SLOTS} slots; a tower's size is scaled by a rank weight that is exactly 0 at the swap of two
 * ranks, so a tower entering or leaving the slots grows or shrinks to nothing instead of popping.
 *
 * <p>Pure: imports only {@code java.*}; every transcendental call is {@link StrictMath}.
 */
final class VortexField {
    /** Tower slots the virtual cells may use of the renderer's 64 (the real cells keep the rest). */
    static final int VIRTUAL_SLOTS = 40;

    /** Eyewall tower count {@code clamp(round(2 pi rmw / 350), 8, 24)} is made continuous: the last tower's size is the fraction. */
    static final double EYEWALL_SPACING = 350.0;
    static final int EYEWALL_MIN = 8, EYEWALL_MAX = 24;

    /** Towers along an arm every this many blocks of arc, and at most this many per arm. */
    static final double ARM_TOWER_SPACING = 1_200.0;
    static final int ARM_TOWER_MAX = 40;

    /**
     * Rotation of the towers against the integrated phase {@code Phi}: both rings turn with {@code spin * Phi}. The
     * design's eyewall constant is 1.2; a non-integer multiple of a phase that the record carries modulo 2 pi jumps by
     * {@code 2 pi (c - 1)} at every wrap and at every frame pair, so the rings turn with exactly 1.0 and the eyewall's
     * extra 20% is a FIXED rate times the object's age ({@link #EYEWALL_DRIFT}, radians per tick), which is continuous
     * and never a changing rate times absolute time.
     */
    static final double EYEWALL_SPIN = 1.0, ARM_SPIN = 1.0;
    static final double EYEWALL_DRIFT = 6.0e-5;

    /** The rainband spiral's pitch (degrees), as the design's {@code tan 15 deg}. */
    static final double PITCH = StrictMath.toRadians(15.0);
    private static final double TAN_PITCH = StrictMath.tan(PITCH), SIN_PITCH = StrictMath.sin(PITCH),
            COS_PITCH = StrictMath.cos(PITCH);

    private static final double TWO_PI = 2.0 * StrictMath.PI;

    // ----------------------------------------------------------------------------------------------- pairing

    /** Record indices in each frame, or -1 for a newcomer or a dropped record. */
    static final class Pair {
        int a = -1, b = -1;
        int idLow;
    }

    private Pair[] pairs = new Pair[0];
    private VortexView[] views = new VortexView[0];
    private double viewTick = Double.NaN;
    private boolean viewValid;

    /** The accumulated contributions of every vortex at a point (before the terrain factor). */
    static final class Acc {
        /** Wind, m/s, before the terrain factor. */
        double wx, wz;
        /** Pressure anomaly, hPa (negative). */
        double dp;
        /** Rain rate, mm per tick. */
        double rain;
        /** Eye clearing 0..1 (1 in the middle of a cleared eye). */
        double eye;
        /** Cover contributions (maxima) and the cloud share {@code c(r)} 0..1. */
        double low, mid, high, cover;
        /** Optical depth the vortex adds to the sky. */
        double optical;
        /** The point lies within the reach of some vortex with a positive presence. */
        boolean zone;

        void clear() {
            wx = wz = dp = rain = eye = low = mid = high = cover = optical = 0;
            zone = false;
        }
    }

    final Acc acc = new Acc();

    /** Matches the records of the pair by (kind, idLow). Cheap when neither frame holds a vortex. */
    void pair(WeatherSampler.Pairing p) {
        viewValid = false;
        views = new VortexView[0];
        if (p.a.vortices.length == 0 && p.b.vortices.length == 0) {
            pairs = new Pair[0];
            return;
        }
        TreeMap<Long, Pair> m = new TreeMap<>();
        for (int j = 0; j < p.a.vortices.length; j++) {
            VortexRec r = p.a.vortices[j];
            if (!finite(r)) continue;
            m.computeIfAbsent(key(r), k -> new Pair()).a = j;
        }
        for (int j = 0; j < p.b.vortices.length; j++) {
            VortexRec r = p.b.vortices[j];
            if (!finite(r)) continue;
            m.computeIfAbsent(key(r), k -> new Pair()).b = j;
        }
        pairs = new Pair[m.size()];
        int i = 0;
        for (Pair pr : m.values()) {
            pr.idLow = (pr.b >= 0 ? p.b.vortices[pr.b] : p.a.vortices[pr.a]).idLow();
            pairs[i++] = pr;
        }
    }

    private static boolean finite(VortexRec r) {
        return Float.isFinite(r.x()) && Float.isFinite(r.z());
    }

    private static long key(VortexRec r) {
        return ((long) r.kind() << 32) | (r.idLow() & 0xFFFF_FFFFL);
    }

    /** Whether either frame of the pair holds a vortex. */
    boolean any() {
        return pairs.length > 0;
    }

    /** The vortices at {@code tick}, sorted by (id, kind); cached while the pair and the tick are unchanged. */
    VortexView[] at(WeatherSampler.Pairing p, double tick) {
        if (pairs.length == 0) return views;
        double key = Double.isNaN(tick) ? p.a.tick : tick;
        if (viewValid && Double.compare(key, viewTick) == 0) return views;
        double alpha = p.alpha(tick);
        double extra = p.extra(tick);
        List<VortexView> out = new ArrayList<>(pairs.length);
        for (Pair pr : pairs) {
            VortexView v = fill(pr, p, alpha, extra);
            if (v != null) out.add(v);
        }
        views = out.toArray(new VortexView[0]);
        viewTick = key;
        viewValid = true;
        return views;
    }

    private static double lerp(double p, double q, double t) {
        return (1 - t) * p + t * q;
    }

    /** The interpolated vortex of a pair, or null when it is gone (presence 0). */
    private static VortexView fill(Pair pr, WeatherSampler.Pairing p, double alpha, double extra) {
        VortexRec ra = pr.a < 0 ? null : p.a.vortices[pr.a];
        VortexRec rb = pr.b < 0 ? null : p.b.vortices[pr.b];
        boolean both = ra != null && rb != null;
        double presence = both ? 1 : rb != null ? AtmosMath.smooth(alpha) : 1 - AtmosMath.smooth(alpha);
        if (!(presence > 0)) return null;
        VortexRec near = both ? (extra > 0 || alpha >= 0.5 ? rb : ra) : rb != null ? rb : ra;
        double spanS = p.span / WeatherSampler.TICKS_PER_SECOND;
        double extraS = extra / WeatherSampler.TICKS_PER_SECOND;

        VortexView v = new VortexView();
        v.id = pr.idLow & 0xFFFF_FFFFL;
        v.kind = (byte) near.kind();
        v.stage = (byte) near.stage();
        v.overWater = near.overWater();
        // continuous over-water fraction: the inflow angle must not snap at a landfall flag flip mid-pair
        v.overWaterFrac = both ? lerp(ra.overWater() ? 1 : 0, rb.overWater() ? 1 : 0, extra > 0 ? 1 : alpha)
                : near.overWater() ? 1 : 0;
        v.commanded = near.commanded();
        v.touchdown = near.touchdown();
        v.presence = (float) presence;
        v.staleTicks = (float) extra;
        v.funnelAlpha = (float) (1 - AtmosMath.smooth((extra - 400.0) / 400.0));

        double x, z, vx, vz;
        if (both) {
            x = ra.x() + alpha * p.sepX(ra.x(), rb.x());
            z = ra.z() + alpha * p.sepZ(ra.z(), rb.z());
            vx = lerp(p.a.vortexTravelX(pr.a), p.b.vortexTravelX(pr.b), alpha);
            vz = lerp(p.a.vortexTravelZ(pr.a), p.b.vortexTravelZ(pr.b), alpha);
        } else if (rb != null) {
            vx = p.b.vortexTravelX(pr.b);
            vz = p.b.vortexTravelZ(pr.b);
            x = rb.x() - vx * spanS * (1 - alpha);
            z = rb.z() - vz * spanS * (1 - alpha);
        } else {
            vx = p.a.vortexTravelX(pr.a);
            vz = p.a.vortexTravelZ(pr.a);
            x = ra.x() + vx * spanS * alpha;
            z = ra.z() + vz * spanS * alpha;
        }
        x += vx * extraS;
        z += vz * extraS;
        // A bounded storm may still affect this edge while its centre is out in the halo.
        if (p.wrapped) {
            x = WeatherSampler.fold(x, p.sideX);
            z = WeatherSampler.fold(z, p.sideZ);
        }
        v.x = (float) x;
        v.z = (float) z;
        v.vx = (float) vx;
        v.vz = (float) vz;
        // A new endpoint can have precise velocity while a held older one has only travel bytes.
        // Recover each independently. Preserve the old rounding for legacy pairs at one speed.
        boolean precise = ra != null && p.a.hasPhysicalVortexVelocities()
                || rb != null && p.b.hasPhysicalVortexVelocities();
        if (!precise && (!both || p.a.motionScale == p.b.motionScale)) {
            double real = 1.0 / (ra != null ? p.a : p.b).motionScale;
            v.carryX = v.vx * real;
            v.carryZ = v.vz * real;
        } else if (both) {
            v.carryX = lerp(p.a.vortexCarryX(pr.a), p.b.vortexCarryX(pr.b), alpha);
            v.carryZ = lerp(p.a.vortexCarryZ(pr.a), p.b.vortexCarryZ(pr.b), alpha);
        } else {
            WeatherFrame frame = ra != null ? p.a : p.b;
            int index = ra != null ? pr.a : pr.b;
            v.carryX = frame.vortexCarryX(index);
            v.carryZ = frame.vortexCarryZ(index);
        }

        boolean cyclone = near.isCyclone();
        // Match AtmosTropical's rotation at the interpolated, folded centre. North is -z
        // on both flat topologies. Tornado records already encode an absolute direction.
        int sense = cyclone ? HollandProfile.sense(-z) : 1;
        v.sense = (byte) (near.anticyclonic() ? -sense : sense);
        double radA = ra == null ? 0 : cyclone ? ra.rmw() : ra.rc();
        double radB = rb == null ? 0 : cyclone ? rb.rmw() : rb.rc();
        v.vmax = (float) (both ? lerp(ra.vmax(), rb.vmax(), alpha) : near.vmax());
        v.radius = (float) (both ? lerp(radA, radB, alpha) : (rb != null ? radB : radA));
        v.deficitHpa = (float) (both ? lerp(ra.deficitHpa(), rb.deficitHpa(), alpha) : near.deficitHpa());
        v.baseY = (float) (both ? lerp(ra.baseY(), rb.baseY(), alpha) : near.baseY());
        v.funnelReach = (float) (both ? lerp(ra.funnelReach(), rb.funnelReach(), alpha) : near.funnelReach());
        if (cyclone) {
            v.r17 = (float) (both ? lerp(ra.r17(), rb.r17(), alpha) : near.r17());
            v.shapeB = (float) (both ? lerp(ra.shapeB(), rb.shapeB(), alpha) : near.shapeB());
            v.eyeRadius = (float) (both ? lerp(ra.eyeRadius(), rb.eyeRadius(), alpha) : near.eyeRadius());
        }

        // Phase: unwrapped between the frames, advanced past the newer one by the record's own rate. Never omega * t.
        double span = p.span;
        if (cyclone) {
            if (both) {
                double pa = VortexPhase.phaseOfQ(ra.phaseQ());
                double pb = VortexPhase.unwrap(pa, rb.phaseQ());
                v.omega = lerp(VortexPhase.omega(ra), VortexPhase.omega(rb), alpha);
                v.phase = VortexPhase.extrapolate(VortexPhase.interpolate(pa, pb, alpha), VortexPhase.omega(rb), extra);
            } else if (rb != null) {
                v.omega = VortexPhase.omega(rb);
                v.phase = VortexPhase.extrapolate(VortexPhase.phaseOfQ(rb.phaseQ()), v.omega, extra - span * (1 - alpha));
            } else {
                v.omega = VortexPhase.omega(ra);
                v.phase = VortexPhase.extrapolate(VortexPhase.phaseOfQ(ra.phaseQ()), v.omega, span * alpha);
            }
        }

        // Age and birth tick, from the older record when both exist; the wobble depends on nothing else.
        double tickEff = p.a.tick + alpha * span + extra;
        if (ra != null) {
            v.birthTick = p.a.tick - ra.ageTicks();
        } else {
            v.birthTick = p.b.tick - rb.ageTicks();
        }
        v.ageTicks = (long) Math.floor(tickEff) - v.birthTick;
        if (both && !cyclone && extra == 0 && p.a.sourceId == p.b.sourceId) {
            sampleFormation(v, ra, rb, span, tickEff - v.birthTick);
        }

        v.cx = v.x;
        v.cz = v.z;
        if (!cyclone) {
            long t0 = (long) Math.floor(tickEff);
            double f = tickEff - t0;
            double[] o0 = VortexPhase.wobbleOffset(pr.idLow, t0, v.birthTick, v.radius);
            double[] o1 = VortexPhase.wobbleOffset(pr.idLow, t0 + 1, v.birthTick, v.radius);
            v.cx = (float) (x + lerp(o0[0], o1[0], f));
            v.cz = (float) (z + lerp(o0[1], o1[1], f));
        }
        return v;
    }

    /** Keep reach, maturity and touchdown on one clock while a tornado descends. A reach
     * byte can round up before contact, and the nearer frame can switch flags mid-descent. */
    private static void sampleFormation(VortexView v, VortexRec a, VortexRec b, double span, double age) {
        if (a.kind() != VortexRec.KIND_TORNADO || a.commanded() != b.commanded()
                || a.stage() != Tornado.Stage.FORMING.ordinal() || a.touchdown()
                || b.stage() != (b.touchdown() ? Tornado.Stage.MATURE : Tornado.Stage.FORMING).ordinal()
                || a.lifeQ() == 0 || a.lifeQ() != b.lifeQ() || b.ageTicks() - a.ageTicks() != span) return;

        // Lifetimes are rounded to four ticks. Trust the endpoint flags when the
        // rounded threshold would put contact outside the observed interval.
        double duration = AtmosTornadoes.FORMING_END * a.lifeTicks();
        double contact = b.touchdown() ? Math.clamp(duration, a.ageTicks() + 1.0, b.ageTicks())
                : Math.max(duration, b.ageTicks() + 1.0);
        v.touchdown = age >= contact;
        v.stage = (byte) (v.touchdown ? b.stage() : a.stage());
        v.funnelReach = v.touchdown ? 1f : Math.min(Math.nextDown(1f), (float) AtmosMath.smooth(age / contact));
    }

    // ----------------------------------------------------------------------------------------------- fields

    /** The reach of a vortex's wind, pressure, rain and cloud fields, blocks (exactly 0 beyond). */
    static double reach(VortexView v) {
        if (!(v.radius > 0)) return 0;
        if (v.isCyclone()) {
            double rg = v.r17 > 0 ? v.r17 : 4 * v.radius;
            return Math.min(Math.max(2.5 * rg, 6.5 * v.radius), 25_000.0);
        }
        return RankineProfile.TAPER_END_RC * v.radius;
    }

    /** Adds every vortex's contribution at block {@code (x, z)} into {@link #acc} (cleared first) and returns it. */
    Acc accumulate(WeatherSampler.Pairing p, VortexView[] vs, double x, double z) {
        Acc a = acc;
        a.clear();
        for (VortexView v : vs) {
            if (!(v.presence > 0)) continue;
            if (v.isCyclone()) cyclone(v, p.sepX(v.x, x), p.sepZ(v.z, z), a);
            else tornado(v, p.sepX(v.cx, x), p.sepZ(v.cz, z), a);
        }
        return a;
    }

    private static void tornado(VortexView v, double dx, double dz, Acc a) {
        double rc = v.radius;
        if (!(rc > 0)) return;
        double r = StrictMath.hypot(dx, dz);
        if (r >= reach(v)) return;
        a.zone = true;
        double p = v.presence;
        double[] w = RankineProfile.surfaceWind(dx, dz, v.vmax * p, rc, v.sense, 0, 0);
        double carry = 1 - AtmosMath.smooth(r / (RankineProfile.TAPER_END_RC * rc));
        // The view's velocity is the (weather-motion scaled) travel velocity; the wind a storm drags along is the real one.
        a.wx += w[0] + v.carryX * p * carry;
        a.wz += w[1] + v.carryZ * p * carry;
        double q = r / (2 * rc);
        a.dp -= v.deficitHpa * p * StrictMath.exp(-q * q);
    }

    /** Band count 2 to 4 and the arms' start angle, hashed from the id only (the record carries neither). */
    static int arms(int idLow) {
        return 2 + Math.floorMod(VortexPhase.mix32(idLow ^ 0x2545F491), 3);
    }

    static double bandPhase0(int idLow) {
        return (VortexPhase.mix32(idLow ^ 0x9E3779B9) >>> 16) * (TWO_PI / 65_536.0);
    }

    static double eyeClearAt(VortexView v, double r) {
        double eyeR = v.eyeRadius;
        if (!(eyeR > 0)) return 0;
        return HollandProfile.eyeClear(v.vmax) * (1 - AtmosMath.smooth((r - 0.8 * eyeR) / (0.3 * eyeR)));
    }

    /** The unit wrap of an angle into (-pi, pi]. */
    private static double wrapPi(double d) {
        double w = d - TWO_PI * StrictMath.floor((d + StrictMath.PI) / TWO_PI);
        return w;
    }

    /**
     * {@code S_tc(r, theta)}: eye 0 (cleared by the eye factor), eyewall {@code exp(-((r - rmw)/(0.35 rmw))^2)}, bands
     * {@code 0.35 * sum_arms exp(-(dist/(0.25 spacing))^2)} between {@code 2 rmw} and {@code 6 rmw} on log spirals
     * {@code r = 2 rmw exp((theta - theta_k) tan 15)} with {@code theta_k = bandPhase + 2 pi k / arms - Phi} (mirrored for
     * a clockwise vortex), and the shield {@code 0.15} to {@code 6 rmw}, tapered.
     */
    static double stc(VortexView v, double dx, double dz, double r) {
        double rmw = v.radius;
        double eyeMask = 1 - eyeClearAt(v, r);
        double wall = StrictMath.exp(-sq((r - rmw) / (0.35 * rmw)));
        double shield = 0.15 * (1 - AtmosMath.smooth((r - 4.5 * rmw) / (1.5 * rmw)));
        double bands = 0;
        if (r > 1.6 * rmw && r < 6.4 * rmw) {
            double env = AtmosMath.smooth((r - 1.7 * rmw) / (0.3 * rmw)) * (1 - AtmosMath.smooth((r - 5.5 * rmw) / (0.8 * rmw)));
            int arms = arms((int) v.id);
            double th = (v.sense > 0 ? 1 : -1) * StrictMath.atan2(dz, dx);
            double along = StrictMath.log(r / (2 * rmw)) / TAN_PITCH;
            double sigma = 0.25 * (TWO_PI * r / arms) * COS_PITCH;
            double base = bandPhase0((int) v.id) - ARM_SPIN * v.phase + along;
            double sum = 0;
            for (int k = 0; k < arms; k++) {
                double armAngle = base + TWO_PI * k / arms;
                double dist = Math.abs(wrapPi(th - armAngle)) * r * COS_PITCH;
                sum += StrictMath.exp(-sq(dist / sigma));
            }
            bands = 0.35 * env * sum;
        }
        return eyeMask * (wall + bands + shield);
    }

    private static double sq(double x) {
        return x * x;
    }

    private static void cyclone(VortexView v, double dx, double dz, Acc a) {
        double rmw = v.radius;
        if (!(rmw > 0)) return;
        double r = StrictMath.hypot(dx, dz);
        if (r >= reach(v)) return;
        a.zone = true;
        double p = v.presence;
        double rg = v.r17 > 0 ? v.r17 : 4 * rmw;
        double taper = 1 - AtmosMath.smooth((r / rg - 1.5) / 1.0);
        double eyeAt = eyeClearAt(v, r);
        double eyeR = v.eyeRadius;

        // wind: the full analytic profile, calmed inside the eye, tapered to zero by 2.5 r17
        double eyeW = 1;
        if (eyeR > 0) {
            double s = AtmosMath.smooth((r / eyeR - 0.25) / 1.5);
            eyeW = 1 - HollandProfile.eyeClear(v.vmax) * (1 - s * s);
        }
        double f = v.overWaterFrac;
        double[] w = HollandProfile.surfaceWind(dx, dz, v.vmax * p, rmw, v.shapeB, v.sense, f > 0, 0, 0);
        if (f > 0 && f < 1) {
            double[] wl = HollandProfile.surfaceWind(dx, dz, v.vmax * p, rmw, v.shapeB, v.sense, false, 0, 0);
            w[0] = f * w[0] + (1 - f) * wl[0];
            w[1] = f * w[1] + (1 - f) * wl[1];
        }
        double ws = taper * eyeW;
        double motion = HollandProfile.MOTION_SHARE * taper * p * (1 - 0.5 * (1 - eyeW));
        a.wx += w[0] * ws + v.carryX * motion;
        a.wz += w[1] * ws + v.carryZ * motion;

        // pressure
        a.dp += HollandProfile.pressureAnomaly(r, v.deficitHpa * p, rmw, v.shapeB) * taper;

        // rain from S_tc, scaled up with the storm
        double s = stc(v, dx, dz, r);
        double rateWall = 0.05 + 0.03 * AtmosMath.smooth((v.vmax - 17.0) / 53.0);
        double grow = AtmosMath.smooth((v.vmax - 8.0) / 30.0);
        a.rain += s * rateWall * grow * p;

        a.eye = Math.max(a.eye, eyeAt * p);
        TropicalClouds.add(v, dx, dz, r, s, eyeAt, a);
    }

    // ----------------------------------------------------------------------------------------------- virtual cells

    private static final class Tower {
        long id;
        double x, z, r0, rate, pe, d, dEff, vx, vz, weight;
    }

    /**
     * Appends the virtual {@code TC_TOWER} cells of every cyclone to {@code out}, sorted by id, within {@code radius} of
     * {@code (x, z)} (an infinite radius selects all), at most {@link #VIRTUAL_SLOTS} of them, nearest first. Needs the pair
     * and the tick set on {@code c}.
     */
    void virtualCells(WeatherSampler.Ctx c, double x, double z, double radius, double tick, List<CellView> out) {
        VortexView[] vs = at(c, tick);
        if (vs.length == 0) return;
        List<Tower> all = new ArrayList<>();
        for (VortexView v : vs) {
            if (v.isCyclone() && v.radius > 0 && v.vmax >= 15) towers(c, v, all);
        }
        if (all.isEmpty()) return;
        boolean finiteRadius = Double.isFinite(radius);
        List<Tower> cand = new ArrayList<>(all.size());
        for (Tower t : all) {
            t.d = c.distance(t.x, t.z, x, z);
            double wr = 1;
            if (finiteRadius) {
                if (!(t.d <= radius)) continue;
                wr = radius > 0 ? AtmosMath.smooth((radius - t.d) / (0.1 * radius)) : 0;
            }
            t.pe = t.pe * wr;
            if (!(t.pe > 0)) continue;
            t.dEff = t.d / t.pe;
            cand.add(t);
        }
        cand.sort(Comparator.<Tower>comparingDouble(t -> t.dEff).thenComparingLong(t -> t.id));
        double cut = cand.size() > VIRTUAL_SLOTS ? cand.get(VIRTUAL_SLOTS).dEff : Double.POSITIVE_INFINITY;
        List<Tower> keep = new ArrayList<>(Math.min(cand.size(), VIRTUAL_SLOTS));
        for (int i = 0; i < cand.size() && i < VIRTUAL_SLOTS; i++) {
            Tower t = cand.get(i);
            t.weight = Double.isInfinite(cut) ? t.pe : t.pe * AtmosMath.smooth((1 - t.dEff / cut) / 0.15);
            if (t.weight > 1e-4) keep.add(t);
        }
        keep.sort(Comparator.comparingLong(t -> t.id));
        double alpha = c.alpha(tick);
        for (Tower t : keep) out.add(cellView(c, t, alpha, vs));
    }

    private void towers(WeatherSampler.Pairing p, VortexView v, List<Tower> out) {
        int idLow = (int) v.id;
        double rmw = v.radius;
        double storm = AtmosMath.smooth((v.vmax - 15.0) / 10.0) * v.presence;
        if (!(storm > 0)) return;
        int sense = v.sense;
        double rate = 0.05 + 0.03 * AtmosMath.smooth((v.vmax - 17.0) / 53.0);
        double omegaRing = v.omega;

        // eyewall: N continuous in rmw, the last tower's size is the fraction
        double nf = AtmosMath.clamp(TWO_PI * rmw / EYEWALL_SPACING, EYEWALL_MIN, EYEWALL_MAX);
        int whole = (int) Math.floor(nf);
        int count = (int) Math.ceil(nf);
        double rEye = 0.35 * rmw;
        double phi0 = bandPhase0(idLow ^ 0x51ED270B);
        double eyePhase = phi0 + EYEWALL_SPIN * v.phase + EYEWALL_DRIFT * v.ageTicks;
        for (int i = 0; i < count; i++) {
            double frac = i < whole ? 1 : nf - whole;
            double ang = TWO_PI * i / nf + eyePhase;
            double psi = -sense * ang;
            Tower t = new Tower();
            t.id = towerId(idLow, i);
            t.x = v.x + rmw * StrictMath.cos(psi);
            t.z = v.z + rmw * StrictMath.sin(psi);
            t.r0 = rEye;
            t.rate = rate;
            t.pe = storm * frac;
            double dpsi = -sense * (EYEWALL_SPIN * omegaRing + EYEWALL_DRIFT) * WeatherSampler.TICKS_PER_SECOND;
            t.vx = v.vx + rmw * dpsi * -StrictMath.sin(psi);
            t.vz = v.vz + rmw * dpsi * StrictMath.cos(psi);
            if (t.pe > 0) out.add(t);
        }

        // arm towers along the log spirals
        int arms = arms(idLow);
        double rTower = 500.0 + 400.0 * AtmosMath.smooth((v.vmax - 17.0) / 50.0);
        for (int k = 0; k < arms; k++) {
            double armAngle = bandPhase0(idLow) - ARM_SPIN * v.phase + TWO_PI * k / arms;
            for (int j = 0; j < ARM_TOWER_MAX; j++) {
                double s = (j + 0.5) * ARM_TOWER_SPACING;
                double r = 2 * rmw + s * SIN_PITCH;
                if (r >= 6.3 * rmw) break;
                double wt = AtmosMath.smooth((6.0 * rmw - r) / (0.8 * rmw));
                if (!(wt > 0)) continue;
                double th = armAngle + StrictMath.log(r / (2 * rmw)) / TAN_PITCH;
                double psi = sense > 0 ? th : -th;
                Tower t = new Tower();
                t.id = towerId(idLow, 0x100 + k * 0x40 + j);
                t.x = v.x + r * StrictMath.cos(psi);
                t.z = v.z + r * StrictMath.sin(psi);
                t.r0 = rTower;
                t.rate = 0.5 * rate;
                t.pe = storm * wt;
                double dpsi = -sense * ARM_SPIN * omegaRing * WeatherSampler.TICKS_PER_SECOND;
                t.vx = v.vx + r * dpsi * -StrictMath.sin(psi);
                t.vz = v.vz + r * dpsi * StrictMath.cos(psi);
                out.add(t);
            }
        }
    }

    /** The stable id of a virtual cell: bit 56, the vortex id's low 32 bits, and the 16-bit ring and index. */
    static long towerId(int idLow, int index) {
        return (1L << 56) | ((idLow & 0xFFFF_FFFFL) << 16) | (index & 0xFFFF);
    }

    private static CellView cellView(WeatherSampler.Ctx c, Tower t, double alpha, VortexView[] vs) {
        double[] pa = c.pa, pb = c.pb;
        c.gather(c.a, t.x, t.z, pa);
        c.gather(c.b, t.x, t.z, pb);
        double hm = AtmosMath.clamp(WeatherSampler.lerp(pa[WeatherSampler.F_HM], pb[WeatherSampler.F_HM], alpha),
                CloudGeometry.MIN_Y, CloudGeometry.TOP_Y);
        double lcl = AtmosMath.clamp(WeatherSampler.lerp(pa[WeatherSampler.F_LCL], pb[WeatherSampler.F_LCL], alpha), 0,
                CloudGeometry.LCL_MAX);
        double el = AtmosMath.clamp(WeatherSampler.lerp(pa[WeatherSampler.F_EL], pb[WeatherSampler.F_EL], alpha), 0,
                CloudGeometry.TROP_MAX);
        double base = hm + CloudGeometry.baseDepth(lcl);
        double top = Math.max(hm + el, base + 100);
        double speed = StrictMath.hypot(t.vx, t.vz);
        CellView v = new CellView();
        v.id = t.id;
        v.kind = CellView.KIND_TC_TOWER;
        v.stage = (byte) ConvectiveCell.Stage.MATURE.ordinal();
        v.generation = 0;
        v.x = (float) (c.wrapped ? WeatherSampler.fold(t.x, c.sideX) : t.x);
        v.z = (float) (c.wrapped ? WeatherSampler.fold(t.z, c.sideZ) : t.z);
        v.vx = (float) t.vx;
        v.vz = (float) t.vz;
        v.r = (float) (t.r0 * t.weight);
        v.a = 0.5f;
        v.w = (float) (15.0 * t.weight);
        v.coreRate = (float) (t.rate * t.weight);
        v.flashPerMin = 0;
        v.hailMm = 0;
        v.baseY = WeatherSampler.heightFloat(base);
        v.topY = WeatherSampler.heightFloat(top);
        v.elY = WeatherSampler.heightFloat(top);
        v.anvilBaseY = WeatherSampler.heightFloat(top);
        v.anvilTopY = WeatherSampler.heightFloat(top);
        v.anvilRadius = 0;
        v.anvilDirX = speed > 1e-6 ? (float) (t.vx / speed) : 1f;
        v.anvilDirZ = speed > 1e-6 ? (float) (t.vz / speed) : 0f;
        v.surfaceY = (float) hm;
        return v;
    }
}
