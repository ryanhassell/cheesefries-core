package org.realisticworldgen.planet;

import java.util.function.DoubleBinaryOperator;

/**
 * RIVER-TYPES-V2 VF-3 (design 3.3): the PLANATION tier of {@link FineErosion}. A valley floor is not pinned and not a level: for every
 * reach whose valley-floor tables ({@link ValleyFloors}, VF-2a) reach the tile, each grid cell inside the floor's half width {@code F}
 * gets a PLANED START SURFACE, the profile {@code P} of a graded floodplain (the sampler's own levee beside the channel, falling to a
 * backswamp behind it, plus the coarse deposit's relief over the floor). The cells are then FREE: the sixteen passes of
 * {@link FineErosion} erode and deposit on them, tributaries cut into the floor, fans build at the wall feet, creep softens it.
 *
 * <p>This class is the pure part (no model, no tile): the reach as the planation reads it, the profile, and the per-cell rule. Every
 * result is a MINIMUM over reaches (or a maximum for {@code lift}), so the order the reaches are applied in cannot change the tile.
 *
 * <p>What the rule never does: pin a floor cell (only the channel keeps its legacy pins, which always win), write a start surface
 * over a cell that is held by water, a volcano or a tepui, write one over another river's ceiling (the {@code :570} rule), lower
 * ground by more than {@code eMax + 3} (28 m at most), raise it by more than {@code 1 + 2 Phi <= 3} m, or touch ground that stands
 * more than the allowance above the profile (knolls and walls: erosional remnants and bluffs).
 */
final class FloorPlaning {
    private FloorPlaning() {}

    static volatile boolean revertProofPinToHeld;
    /** Test only: do not apply the lift (the free-cell lower bound near the channel). The REVERT PROOF of the lift test. */
    static volatile boolean revertProofNoLift;
    /** Whether a test knob changes the generated terrain: the tile store (which keys on the code, not on a static) must not read or write then. */
    static boolean knobSet() {return revertProofPinToHeld || revertProofNoLift || revertProofNoSwale || revertProofFillToSpill || revertProofMinOfSegments || revertProofTreadsRaise || revertProofNoTreads;}
    /** Test only (VF-4): no swale -- every hollow below the raise window is filled to the profile like the rest. The REVERT PROOF of the swale test. */
    static volatile boolean revertProofNoSwale;
    /** Test only (VF-4): a cell takes the minimum of its segments' candidates (the VF-3 rule), so a segment at its outer taper holds it at its own ground. The REVERT PROOF of the fill-to-profile test. */
    static volatile boolean revertProofMinOfSegments;
    /** Test only (VF-4): all the VF-4 rules off, the planation as VF-3 left it (for the before pictures); false restores them. */
    static void vf3Rules(boolean on) {revertProofMinOfSegments = on; revertProofFillToSpill = on;}
    /** Test only (VF-4): the end-of-erosion fill goes to the spill level (a plane) and keeps the same hollow at every Phi, the VF-3 rule. The REVERT PROOF of the fill test. */
    static volatile boolean revertProofFillToSpill;
    /** Test only (VF-5): the tread tier may RAISE ground to the tread level (no lowering-only check). The REVERT PROOF of the no-raise test. */
    static volatile boolean revertProofTreadsRaise;
    /** Test only (VF-5): no tread tier (the planation as VF-4 left it; the before pictures and the difference tests). */
    static volatile boolean revertProofNoTreads;
    static final int STATIONS = ValleyFloors.STATIONS, LEFT = ValleyFloors.LEFT, RIGHT = ValleyFloors.RIGHT;
    /** The taper to the wall in blocks (design: {@code TA = clamp(.25 F, 8, 40)}), the clamp of the deposit's relief, the metres a legacy
     *  floodplain may stand over the bank (today's allowance, which the planed one tapers to). */
    static final double TA_MIN = 8, TA_MAX = 40, DEP_CLAMP = 3.0, DEP_GAIN = 1.0, FLOOD_RISE = FineErosion.FLOOD_RISE;
    /** The most a floor cell may be lifted, metres ({@code R <= 3}). */
    static final double RAISE_MAX = 3;
    /** The deepest closed hollow, metres, that the end-of-erosion fill leaves on a floor with no supply to fill it (Phi 0): a swale or a backswamp. */
    static final double SWALE_KEEP = 1.5;

    /**
     * VF-4 (design 3.3, {@code swaleDepth(Phi)}): how deep, metres, the start surface leaves a hollow below the raise window. The law's swale
     * depth (the deepest the ground sat under the held level over the walk) is cut away by a high supply, which fills the low ground
     * (a braidplain has bars and shallow scours, no deep backswamp); a starved reach keeps it whole. With the raise window
     * {@code R = 1 + 2 Phi} the hollow left under the profile is {@code R + swaleDepth}: about 3 m on a braidplain, up to {@code 1 + swale}
     * on a starved reach, so more supply never leaves a deeper hollow.
     */
    static double swaleDepth(double swale, double phi) {
        return Math.max(.5, swale) * (revertProofMinOfSegments ? 1 - .5 * phi : 1 - Noise.clamp(phi, 0, 1));
    }

    /** VF-4: the hollow, metres, the end-of-erosion fill leaves in a closed depression of a planed floor: {@link #SWALE_KEEP} at Phi 0, 40 % of it at Phi 1. */
    static double swaleKeep(double phi) {
        return SWALE_KEEP * (1 - .6 * Noise.clamp(phi, 0, 1));
    }

    /**
     * VF-4: the height a planed cell of height {@code z} ends at when the closed hollow it lies in would spill at {@code filled}. A hollow no
     * deeper than {@link #swaleKeep} stays as it is (a swale). A deeper one is filled as sediment fills it, but up to the PROFILE {@code cap}
     * of the floor and never above it (so a braidplain fills to its own surface with its levee and its deposit's relief, not to a
     * level), and never over ground that is already higher. A cell with no profile ({@code cap} infinite) takes the legacy rule.
     */
    static double endTop(double z, double filled, double cap, double phi) {
        if (revertProofFillToSpill || cap == Double.NEGATIVE_INFINITY) return filled - z <= SWALE_KEEP ? z : filled;
        if (filled - z <= swaleKeep(phi)) return z;
        return Math.max(z, Math.min(filled, cap));
    }

    /** One reach as the planation reads it. Arrays by station {@code k = 0..16}; {@code f}, {@code eMax} and {@code swale} by {@code 2 k + side}. */
    static final class Reach {
        final int slot;
        final double[] px, pz, held, half, f, eMax, swale;
        final double phi, flood, depMean, fMax;
        final FineErosion.Chain chain;
        private final double[] radius2 = new double[STATIONS - 1];
        /** VF-5: {@code Z_t} in metres (0 = no tread tier), the terrace reading at the 17 stations (null = none), and the tread field (built by {@link #withTreads}). */
        double tread;
        double[] terrace;
        TerraceTreads treads;

        Reach(int slot, double[] px, double[] pz, double[] held, double[] half, double[] f, double[] eMax, double[] swale,
              double phi, double flood, double depMean) {
            this.slot = slot; this.px = px; this.pz = pz; this.held = held; this.half = half; this.f = f; this.eMax = eMax; this.swale = swale;
            this.phi = phi; this.flood = flood; this.depMean = depMean;
            double m = 0;
            for (double v : f) m = Math.max(m, v);
            fMax = m;
            chain = new FineErosion.Chain(px, pz);
            // Each segment interpolates only the four widths at its two ends. Stored
            // widths are unsigned sixteenths below 4096. One extra block covers all
            // interpolation rounding. Keep the old box test if reconstructing a foot
            // at w=1 would put it outside the box, or for non-table widths.
            for (int s = 0; s < STATIONS - 1; s++) {
                int k = 2 * s;
                double local = Math.max(Math.max(f[k], f[k+1]), Math.max(f[k+2], f[k+3]));
                double radius = fMax;
                if (local < 4096 && Math.min(Math.min(f[k], f[k+1]), Math.min(f[k+2], f[k+3])) >= 0
                        && px[s] + chain.vx[s] == px[s+1] && pz[s] + chain.vz[s] == pz[s+1])
                    radius = Math.min(fMax, local + 1);
                radius2[s] = radius * radius;
            }
        }

        /** VF-5: the reach with a tread tier of height {@code held + zT} where {@code terrace >= .4}. The ONE method the production planation ({@code FineErosion.floorReach}) and the tests both call. */
        Reach withTreads(double zT, double[] terraceByStation) {
            this.tread = zT; this.terrace = terraceByStation;
            this.treads = revertProofNoTreads ? null : TerraceTreads.build(this);
            return this;
        }
    }

    /** Where a point lies against a reach: out = {distance, station coordinate in 0..16, side, metres past an open end (<= 0 inside)}. */
    static boolean locate(Reach r, double x, double z, double cutoff, double[] near, double[] out) {
        return locate(r.chain, x, z, cutoff, near, out);
    }

    static boolean locate(FineErosion.Chain c, double x, double z, double cutoff, double[] near, double[] out) {
        if (!c.project(x, z, cutoff, near)) return false;
        double at = near[1] * (STATIONS - 1);
        int s = Math.min(STATIONS - 2, (int) at);
        double w = at - s;
        double vx = c.vx[s], vz = c.vz[s], len = Math.sqrt(c.vv[s]);
        double ox = x - (c.ax[s] + vx * w), oz = z - (c.az[s] + vz * w);
        out[0] = near[0];
        out[1] = at;
        out[2] = len > 1e-9 && (-vz * ox + vx * oz) < 0 ? RIGHT : LEFT;
        double past = 0;
        if (len > 1e-9) {
            if (s == 0 && w <= 1e-9) past = -((x - c.ax[0]) * vx + (z - c.az[0]) * vz) / len;
            else if (s == STATIONS - 2 && w >= 1 - 1e-9) past = ((x - (c.ax[s] + vx)) * vx + (z - (c.az[s] + vz)) * vz) / len;
        }
        out[3] = past;
        return true;
    }

    private static double lerp(double[] v, int k, int stride, int side, double w) {
        return v[k * stride + side] + (v[(k + 1) * stride + side] - v[k * stride + side]) * w;
    }

    /** A per-side table value at segment {@code s}, fraction {@code w}, for a cell whose direction cosine to the left normal is {@code cos}. */
    private static double both(double[] v, int s, double w, double cos) {
        double left = lerp(v, s, 2, LEFT, w), right = lerp(v, s, 2, RIGHT, w);
        return right + (left - right) * (.5 + .5 * cos);
    }

    private static double s5(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * t * (t * (6 * t - 15) + 10);
    }

    /** Taper weight: 1 inside {@code F - TA}, falling smoothly to 0 at {@code F}. */
    static double taper(double d, double f) {
        double ta = Math.max(TA_MIN, Math.min(TA_MAX, .25 * f));
        return 1 - s5((d - (f - ta)) / ta);
    }

    /**
     * The PROFILE {@code P} (design 3.3): the graded floodplain surface at distance {@code d} from the channel line, metres. The levee beside
     * the channel is the sampler's own ({@link RiverNetwork#leveeCrest}, the rise and fall of {@link RiverNetwork#bank}); behind it the
     * floor falls to the backswamp by {@code back = .7 + .6 clamp(flood/2 + Phi)} (at most 1.3 m) over the rest of the floor;
     * the coarse deposit's own relief over the floor (its value less the reach mean, as the design has it: no gain, clamped to +-3 m) is added, tapered to the wall.
     *
     * @param half the channel half width (the unit of the levee law), {@code dep} the deposit relief, {@code taper} the weight of
     *             {@link #taper}
     */
    static double profile(double d, double half, double f, double held, double flood, double phi, double dep, double taper) {
        return profile(d,half,f,held,flood,phi,dep,taper,1);
    }
    /** Production profile: the same continuous support weight as the final sampler's bank.
     * Otherwise an unsupported old-axis ridge would survive in both the start and end-fill cap. */
    static double profile(double d,double half,double f,double held,double flood,double phi,double dep,double taper,double overbankSupport) {
        double n = d / Math.max(.5, half);
        double crest = RiverNetwork.leveeCrest(flood)*(Double.isFinite(overbankSupport)?Noise.clamp(overbankSupport,0,1):0);
        double levee = 0;
        if (crest > 0) {
            double rise = Noise.smooth(Noise.clamp((n - 1) / .25, 0, 1)), fall = 1 - Noise.smooth(Noise.clamp((n - 1.4) / (1.1 + .95 * flood), 0, 1));
            levee = crest * (1 - .6 * Noise.smooth(Noise.clamp((n - 1.25) / (1.25 + .95 * flood), 0, 1))) * rise * fall;
        }
        double behind = 2.5 * half;
        double back = (.7 + .6 * Noise.clamp(.5 * flood + phi, 0, 1)) * s5((d - behind) / Math.max(1, f - behind));
        return held + levee - back + Math.max(-DEP_CLAMP, Math.min(DEP_CLAMP, DEP_GAIN * dep)) * taper;
    }

    /** The metres to add to the profile {@code p} so that it stands a soft margin over {@code held - 0.75} within {@code 4 half} of the channel
     *  (a softplus of width .35 m, so it stays above the lift's {@code held - 1} without a corner), fading to nothing by {@code 6 half}. */
    static double liftMargin(double p, double held, double d, double half) {
        double m = held - .75, x = (p - m) / .35;
        double soft = m + .35 * (x > 30 ? x : Math.log1p(Math.exp(x)));
        return (soft - p) * (1 - s5((d - 4 * half) / (2 * half)));
    }

    /** The ground's departure from its local mean (a box of {@code 2 radius + 1} cells), clamped to +-2.5 m: the mid-scale relief the planation keeps half of. */
    static double[] grain(double[] u, int n, int radius) {
        double[] sum = new double[u.length], out = new double[u.length];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) { // box mean, separable
            double a = 0; int c = 0;
            for (int d = -radius; d <= radius; d++) if (i + d >= 0 && i + d < n) {a += u[j * n + i + d]; c++;}
            sum[j * n + i] = a / c;
        }
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            double a = 0; int c = 0;
            for (int d = -radius; d <= radius; d++) if (j + d >= 0 && j + d < n) {a += sum[(j + d) * n + i]; c++;}
            out[j * n + i] = Math.max(-2.5, Math.min(2.5, u[j * n + i] - a / c));
        }
        return out;
    }

    /** The cell window a reach can touch in a grid of {@code n x n} cells of {@code cell} blocks whose first centre is {@code (x0, z0)}:
     *  {i0, i1, j0, j1} (inclusive; i1 &lt; i0 where it touches none). */
    static int[] window(Reach r, int n, double x0, double z0, double cell) {
        var c = r.chain;
        double pad = r.fMax + cell;
        int i0 = Math.max(0, (int) Math.floor((c.boxMinX - pad - x0) / cell)), i1 = Math.min(n - 1, (int) Math.ceil((c.boxMaxX + pad - x0) / cell));
        int j0 = Math.max(0, (int) Math.floor((c.boxMinZ - pad - z0) / cell)), j1 = Math.min(n - 1, (int) Math.ceil((c.boxMaxZ + pad - z0) / cell));
        return new int[]{i0, i1, j0, j1};
    }

    /**
     * One row of one reach's hold on a grid: {@code start[k] = min(start[k], candidate)} (start begins at +infinity, so a cell no reach
     * claims stays infinite), {@code lift[k] = max(lift[k], held - 1)} within twice the wetted width of the channel (a free cell never
     * erodes below the channel's own base level there). Cells with a legacy pin, a water, volcano or tepui hold ({@code skip}), or a
     * candidate over another river's {@code ceiling} are dropped.
     *
     * <p>The target of a segment for a cell of ground {@code u}, with {@code T} the taper to the wall, {@code A = (eMax + 3) T + FLOOD_RISE (1 - T)},
     * {@code R = (1 + 2 Phi) T}:
     * <ul><li>{@code P - R <= u <= P + A}: the ground is lowered (or filled up) to the profile {@code P};</li>
     * <li>{@code u < P - R}: a backswamp or an oxbow hollow, left low: {@code max(u, P - R - swaleDepth)};</li>
     * <li>{@code u > P + A}: a knoll or a wall, untouched.</li></ul>
     * {@code start} keeps the lowest of the segments' own blends {@code u + (target - u) T} (all the way to the target inside {@code F - TA}, none at
     * {@code F}, so the floor meets the ground it grew out of without a step) and {@code weight} the largest taper {@code T}.
     */
    static void row(Reach r, int j, int i0, int i1, double x0, double z0, double cell, double[] uncarved, double[] pin, double[] ceiling,
                    boolean[] skip, DoubleBinaryOperator deposit, double[] start, double[] weight, double[] lift, double[] cap, double[] phiAt, int n) {
        row(r,j,i0,i1,x0,z0,cell,uncarved,pin,ceiling,skip,deposit,(x,z)->1,start,weight,lift,cap,phiAt,n);
    }
    static void row(Reach r,int j,int i0,int i1,double x0,double z0,double cell,double[] uncarved,double[] pin,double[] ceiling,
                    boolean[] skip,DoubleBinaryOperator deposit,DoubleBinaryOperator overbankSupport,
                    double[] start,double[] weight,double[] lift,double[] cap,double[] phiAt,int n) {
        var c = r.chain;
        double lz = z0 + j * cell;
        // All cells in this row share the Z test. Visit surviving segments in
        // their original order, retaining equality and the full radial test.
        int segments = 0;
        for (int s = 0; s < STATIONS - 1; s++) {
            double dz = Math.max(0, Math.max(c.minZ[s] - lz, lz - c.maxZ[s]));
            if (dz * dz > r.radius2[s]) continue;
            segments |= 1 << s;
        }
        if (segments == 0) return;
        for (int i = i0; i <= i1; i++) {
            int k = j * n + i;
            if (skip[k] || !Double.isNaN(pin[k])) continue;
            double lx = x0 + i * cell;
            // Both fields depend on the cell alone. Sample them on the first segment
            // that reaches it, once even on the inside of a bend.
            boolean sampled = false;
            double bankSupport = 0, dep = 0;
            // every segment of the 17-point line, as the design reads it: each segment's own taper reaches the ground at its own F, so the
            // edge never steps where the nearest segment changes. VF-4: a segment offers u + a, with a = (target - u) T. The cell takes the
            // deepest lowering of the segments (the inside of a bend takes the lower start, as in VF-3) PLUS the largest raise: a segment at its
            // outer taper (a about 0) neither blocks the fill another segment gives the cell nor pulls it down (VF-3 took the minimum of
            // every candidate, so a segment far along the reach, at the edge of its F, held a cell at its own ground and nothing was ever
            // filled). Both are continuous in the ground and in the position, and a maximum and a minimum do not depend on the order.
            double lowest = 0, highest = 0;
            boolean claimed = false;
            for (int remaining = segments; remaining != 0; remaining &= remaining - 1) {
                int s = Integer.numberOfTrailingZeros(remaining);
                double dxs = Math.max(0, Math.max(c.minX[s] - lx, lx - c.maxX[s])), dzs = Math.max(0, Math.max(c.minZ[s] - lz, lz - c.maxZ[s]));
                if (dxs * dxs + dzs * dzs > r.radius2[s]) continue;
                double vx = c.vx[s], vz = c.vz[s], vv = c.vv[s];
                if (vv <= 0) continue;
                double tu = ((lx - c.ax[s]) * vx + (lz - c.az[s]) * vz) / vv, w = Math.max(0, Math.min(1, tu));
                double ox = lx - (c.ax[s] + vx * w), oz = lz - (c.az[s] + vz * w);
                double d = Math.sqrt(ox * ox + oz * oz), len = Math.sqrt(vv);
                if (tu < 0 && s == 0 && -tu * len > cell || tu > 1 && s == STATIONS - 2 && (tu - 1) * len > cell) continue; // past an open end: it ends square
                // Left of the segment +1, right -1; a foot clamped to a vertex (the fan round the outside of a bend) blends the two sides by the
                // direction cosine, so F does not jump where the cell crosses the segment's extended line.
                double cos = d > 1e-9 ? Math.max(-1, Math.min(1, (-vz * ox + vx * oz) / len / d)) : 0;
                double f = both(r.f, s, w, cos);
                if (d > f) continue;
                double held = r.held[s] + (r.held[s + 1] - r.held[s]) * w;
                double half = r.half[s] + (r.half[s + 1] - r.half[s]) * w;
                double u = uncarved[k];
                // a free cell near the channel never erodes below the channel's base level less a metre, and a floor never raises ground by
                // more than R (RAISE_MAX): a hollow deeper than that is lifted by R only, not filled to the channel
                if (d <= 4 * half) {
                    double want = Math.min(held - 1, u + RAISE_MAX);
                    if (want > lift[k]) lift[k] = want;
                }
                double t = taper(d, f);
                double p;
                if (revertProofPinToHeld) p = held;
                else {
                    if (!sampled) {
                        bankSupport = overbankSupport.applyAsDouble(lx, lz);
                        dep = deposit.applyAsDouble(lx, lz) - r.depMean;
                        sampled = true;
                    }
                    p = profile(d, half, f, held, r.flood, r.phi, dep, t, bankSupport);
                }
                // P is kept at or above held - 1 within 2 W (the lift's bound), softly: the start surface never sits on the lift's level, so the
                // lift is a property of the finished floor (a free cell is never cut under held - 1) and not a clamp that lays a plane there
                if (!revertProofPinToHeld && d < 6 * half) p += liftMargin(p, held, d, half);
                if (p > ceiling[k]) continue;
                double eMax = both(r.eMax, s, w, cos), swale = both(r.swale, s, w, cos);
                double allowance = (eMax + 3) * t + FLOOD_RISE * (1 - t), raise = (1 + 2 * r.phi) * t;
                // VF-5 (T12): where the tread field holds a fragment and the ground stands over it, the cell is planed to the tread level (held + Z_t),
                // not to the profile -- LOWERING ONLY: a tread is never above the ground, nor more than eMax + 3 below it. The weight g fades the
                // tier in with the reach's terrace reading, so it does not end in a step where the reading crosses .4.
                boolean tread = false;
                double treadLevel = 0, gate = 0;
                if (r.treads != null && !revertProofPinToHeld) {
                    treadLevel = r.treads.level(lx, lz);
                    gate = TerraceTreads.gate(r, Math.min(STATIONS - 1.0, s + w));
                    tread = gate > 0 && !Double.isNaN(treadLevel) && (revertProofTreadsRaise || treadLevel < u) && u <= treadLevel + eMax + 3 && treadLevel <= ceiling[k];
                }
                double target;
                if (revertProofPinToHeld) target = p;
                else if (u > p + allowance) {if (!tread) continue; target = u;}
                else if (revertProofNoSwale) target = p;
                else if (u >= p - raise) target = p;
                else {
                    // a hollow below the raise window: left low (capped at its swale depth), and filled to the profile only over the metre
                    // under the window, so the raise does not step where the ground crosses P - R
                    double low = Math.max(u, p - raise - swaleDepth(swale, r.phi));
                    target = low + (p - low) * s5(u - (p - raise - 1));
                }
                // each segment's candidate is its own blend of the ground and its target, u + (target - u) T, so the cell takes the lowest of the
                // candidates: a segment at its outer taper (T about 0) offers the ground itself and can neither pull another reach's floor
                // down nor hide it, and the result does not depend on the order of the segments or the reaches
                double candidate = revertProofPinToHeld ? target : u + (target - u) * t;
                if (tread) candidate += (u + (treadLevel - u) * t - candidate) * gate;
                if (revertProofMinOfSegments) {if (candidate < start[k]) start[k] = candidate;}
                else {claimed = true; lowest = Math.min(lowest, candidate - u); highest = Math.max(highest, candidate - u);}
                // the profile and the supply of the segment that holds the cell hardest (largest taper, then the highest profile, then the largest
                // Phi: a maximum, so the order of the segments and the reaches does not matter); the end fill reads them (VF-4)
                if (t > weight[k] || t == weight[k] && t > 0 && (p > cap[k] || p == cap[k] && r.phi > phiAt[k])) {weight[k] = t; cap[k] = p; phiAt[k] = r.phi;}
            }
            if (claimed) {
                double candidate = uncarved[k] + lowest + highest;
                if (candidate < start[k]) start[k] = candidate;
            }
        }
    }

    /** Applies a whole reach (serially; the tile loops rows across the pool itself). */
    static void apply(Reach r, int n, double x0, double z0, double cell, double[] uncarved, double[] pin, double[] ceiling, boolean[] skip,
                      DoubleBinaryOperator deposit, double[] start, double[] weight, double[] lift) {
        int[] w = window(r, n, x0, z0, cell);
        double[] cap = new double[n * n], phiAt = new double[n * n];
        java.util.Arrays.fill(cap, Double.NEGATIVE_INFINITY);
        for (int j = w[2]; j <= w[3]; j++) row(r, j, w[0], w[1], x0, z0, cell, uncarved, pin, ceiling, skip, deposit, start, weight, lift, cap, phiAt, n);
    }

    /** As {@link #apply(Reach, int, double, double, double, double[], double[], double[], boolean[], DoubleBinaryOperator, double[], double[], double[])}, and
     *  the profile and supply that hold each cell are kept in {@code cap} (start it at -infinity) and {@code phiAt} (VF-4, for tests of the fill). */
    static void apply(Reach r, int n, double x0, double z0, double cell, double[] uncarved, double[] pin, double[] ceiling, boolean[] skip,
                      DoubleBinaryOperator deposit, double[] start, double[] weight, double[] lift, double[] cap, double[] phiAt) {
        int[] w = window(r, n, x0, z0, cell);
        for (int j = w[2]; j <= w[3]; j++) row(r, j, w[0], w[1], x0, z0, cell, uncarved, pin, ceiling, skip, deposit, start, weight, lift, cap, phiAt, n);
    }

    /** After every reach. Each segment already wrote its own blended candidate {@code u + (target - u) T} and {@code start} holds the lowest
     *  (a minimum, so the tile does not depend on the order of the reaches or segments, and continuous at every F where the segment that
     *  reaches a cell changes); a cell no segment claimed stays at +infinity. Nothing is left to do; the hook stays so the callers read the
     *  same sequence as the design (and {@code weight}, the largest T of a cell, is kept for them). */
    static void finish(double[] start, double[] weight, double[] uncarved) {}
}
