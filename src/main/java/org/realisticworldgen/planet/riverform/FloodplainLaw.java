package org.realisticworldgen.planet.riverform;

/**
 * Design RIVER-REALISM-FLOODPLAIN 3.2 to 3.6, 4.1 and 4.4: the ONLY home of the floodplain formulas. Pure static functions,
 * StrictMath where a transcendental is needed, no state, no I/O; nothing calls it yet (RRF-0b wires the planner, RRF-2a/2b the
 * tables and the hold). {@code S5} of the design is {@link RiverMath#smooth} (the cubic smoothstep of the river-realism notation).
 *
 * <p>Units (FROZEN): every length ({@code W}, {@code effW}, {@code ell}, {@code s}, {@code n}, {@code d}, {@code Fb}, {@code Ts},
 * {@code TA}, margin, {@code F_old}, {@code F_fp}) is in BLOCKS, one block being one metre; every height ({@code u}, {@code held},
 * {@code H}, {@code A}, {@code R}, the finish) is in METRES; {@code S} and {@code gradient} are metres per block (dimensionless);
 * {@code a}, {@code c}, {@code n} (entrenchment) and every gate are dimensionless numbers in [0, 1]. Side {@code sigma = +1} is the
 * LEFT of the stem's direction (the normal {@code (-tz, tx)} of {@link Axis}); a vertex lies on side {@code sigma} when
 * {@code sigma n_v > 0}.
 */
public final class FloodplainLaw {
    private FloodplainLaw() {}

    // ---- constants of 3.2 ---------------------------------------------------------------------------------------------

    /** The base allowance, metres: FineErosion's flood rise, never reduced by the gate ({@link MeanderLaw#FLOOD_RISE}). */
    public static final double FLOOD_RISE = MeanderLaw.FLOOD_RISE;
    /** The deepest ground a pin may raise to the plain, metres: at {@code gx = 1} and at {@code gx = 0} (both tapered to 0 at the edge). */
    public static final double RAISE_MAX = 3, RAISE_BASE = 1;
    /** Base belt past the swept belt's outer bank, blocks (2 CELL of FineErosion, RR:1206). */
    public static final double BASE_EDGE = 16;
    /** Axis deviation allowance in the planning floor: {@code .6} of a cell and {@code 2} belts (4.1). */
    public static final double A_DEV_CELLS = .6, A_DEV_BELTS = 2;
    /** Planning floor cap beyond {@code effW + 2}: {@code 10 W}, 200 blocks and (4.1) four cells. */
    public static final double F_MAX_W = 10, F_MAX_BLOCKS = 200;
    /** Absolute cap on {@code Fb}, blocks. */
    public static final double FB_MAX = 260;
    /** {@code MARGIN = clamp(W, 3, 12)} blocks: the floor past the swept belt's outer bank. */
    public static final double MARGIN_MIN = 3, MARGIN_MAX = 12;
    /** {@code TAPER = clamp(.25 core, 8, 40)} blocks: the width over which the allowance tapers to 0 at the floor edge. */
    public static final double TAPER_SHARE = .25, TAPER_MIN = 8, TAPER_MAX = 40;
    /** Edge wobble: amplitude {@code .5} on margin plus taper (dimensionless), wavelength {@code clamp(5 W, 40, 200)} blocks along the stem. */
    public static final double WOBBLE = .5, WOBBLE_WAVE_PER_W = 5, WOBBLE_WAVE_MIN = 40, WOBBLE_WAVE_MAX = 200;
    /** Salt of the wobble's hashed lattice values (design 3.3). */
    public static final int SALT_WOBBLE = 0xF1D9;
    /** The plateau rim rule (4.4): entrenchment, gradient (metres per block) and gorge limits; the look-ahead in reaches. */
    public static final double RIM_ENTRENCH = .05, RIM_GRADIENT = .0075, RIM_GORGE = .3;
    public static final int RIM_LOOK = 8;
    /** The sampler finish (3.5): bound in metres, edge ramp {@code clamp(2 W, 6, 30)} blocks, and the clearance over the sea, metres. */
    public static final double FINISH_MAX = 1.5, FINISH_RAMP_MIN = 6, FINISH_RAMP_MAX = 30, FINISH_SEA_CLEARANCE = 1.5;

    // ---- 3.2 the per-reach gate ---------------------------------------------------------------------------------------

    /** Alluvial factor {@code S5((a - .25) / .35)}: 0 at {@code a <= .25}, 1 at {@code a >= .6}. */
    public static double alluvialFactor(double a) {
        return RiverMath.smooth((a - .25) / .35);
    }

    /** Slope factor {@code 1 - S5((S - .003) / .009)}: 1 at {@code S <= .003}, 0 at {@code S >= .012} (metres per block). */
    public static double slopeFactor(double slope) {
        return 1 - RiverMath.smooth((slope - .003) / .009);
    }

    /** Width factor {@code S5((W - 4) / 8)}: 0 at {@code W <= 4} blocks (creeks build none), 1 at {@code W >= 12}. */
    public static double widthFactor(double wetWidth) {
        return RiverMath.smooth((wetWidth - 4) / 8);
    }

    /** Canyon factor {@code 1 - S5(c / .3)}: 1 without a canyon or slot, 0 at {@code c >= .3}. */
    public static double canyonFactor(double canyonOrSlot) {
        return 1 - RiverMath.smooth(canyonOrSlot / .3);
    }

    /** Entrenchment factor {@code 1 - S5(n / .3)}: 0 at {@code n >= .3}. */
    public static double entrenchFactor(double entrenchment) {
        return 1 - RiverMath.smooth(entrenchment / .3);
    }

    /**
     * The planning gate {@code g_room} in [0, 1]: {@code pre_r} times the five factors. {@code pre} is the caller's precondition
     * ({@code planform && floodplain}, {@code K_t >= 1.1}, {@code W >= 3}, no whole-reach pin, label not braided, island braided or
     * alternating bars); 0 when it fails.
     */
    public static double gRoom(boolean pre, double a, double slope, double wetWidth, double canyonOrSlot, double entrenchment) {
        if (!pre) return 0;
        return alluvialFactor(a) * slopeFactor(slope) * widthFactor(wetWidth) * canyonFactor(canyonOrSlot)
                * entrenchFactor(entrenchment);
    }

    /** {@code g_r = g_room [intent_r]}: the gate after the belt test {@code B >= W}. */
    public static double gReach(double gRoom, boolean intent) {
        return intent ? gRoom : 0;
    }

    /**
     * The triangular smoothing {@code tri(g)} over {@code +-2} reaches of a stem, weights {@code 1, 2, 3, 2, 1} (renormalised over the
     * reaches that exist at a stem end). Returns the smoothed NODE values; the caller interpolates between nodes as it does for
     * {@code K_t}.
     */
    public static double[] triangle(double[] g) {
        int n = g.length;
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            double sum = 0, weight = 0;
            for (int k = -2; k <= 2; k++) {
                int j = i + k;
                if (j < 0 || j >= n) continue;
                double w = 3 - Math.abs(k);
                sum += w * g[j];
                weight += w;
            }
            out[i] = sum / weight;
        }
        return out;
    }

    /** {@code gs(s) = E(s) tri(g)(s)}: the envelope times the smoothed gate, in [0, 1]. */
    public static double gs(double envelope, double triG) {
        return envelope * triG;
    }

    /** Belt development {@code dev = S5((Xh - W) / (2 W))}: 0 while the built bends swing at most one width off the axis, 1 from three. */
    public static double dev(double xh, double wetWidth) {
        if (!(wetWidth > 0)) return xh > 0 ? 1 : 0;
        return RiverMath.smooth((xh - wetWidth) / (2 * wetWidth));
    }

    /** The extension gate {@code gx = gs dev} in [0, 1]. */
    public static double gx(double gs, double dev) {
        return RiverMath.clamp(gs * dev, 0, 1);
    }

    /** The height allowance {@code H = FLOOD_RISE + hExtra gx} (metres): never below today's 6 m, 12 m at {@code gx = 1} by default. */
    public static double rise(double gx, double hExtra) {
        return FLOOD_RISE + Math.max(0, hExtra) * RiverMath.clamp(gx, 0, 1);
    }

    // ---- 4.1 room now comes from the floodplain -----------------------------------------------------------------------

    /** {@code B_dem = min(classCap W, 4 cell, edgeClamp)}, at least 0: what the class asks for (the {@link MeanderLaw#belt} terms). */
    public static double beltDemand(double classCapBlocks, double edgeClamp, double cellBlocks) {
        return MeanderLaw.belt(classCapBlocks, Double.POSITIVE_INFINITY, edgeClamp, cellBlocks);
    }

    /** {@code A_dev = min(.6 cell, 2 B_dem)}: room for the smoothed axis to leave the D8 Bezier, blocks. */
    public static double axisDeviation(double beltDemand, double cellBlocks) {
        return Math.min(A_DEV_CELLS * cellBlocks, A_DEV_BELTS * beltDemand);
    }

    /** {@code F_dem = effW + 2 + B_dem + A_dev}: the planning floor half width the class demands, blocks. */
    public static double demandFloor(double effW, double beltDemand, double cellBlocks) {
        return effW + 2 + beltDemand + axisDeviation(beltDemand, cellBlocks);
    }

    /** {@code F_MAX = effW + 2 + min(10 W, 200, 4 cell)}: the cap of the planning floor, blocks. */
    public static double maxFloor(double effW, double wetWidth, double cellBlocks) {
        return effW + 2 + Math.min(Math.min(F_MAX_W * wetWidth, F_MAX_BLOCKS), 4 * cellBlocks);
    }

    /** {@code F_fp = max(F_old, g_room min(F_dem, F_MAX))}: never narrower than today's {@code F}; exactly {@code F_old} at {@code g = 0}. */
    public static double floodplainFloor(double fOld, double gRoom, double fDem, double fMax) {
        if (!(gRoom > 0)) return fOld;
        return Math.max(fOld, gRoom * Math.min(fDem, fMax));
    }

    /** {@code open = 1 - S5(relief / rise)}; with {@code rise = 6} it is {@link MeanderLaw#open} bit for bit. */
    public static double openFraction(double relief, double rise) {
        return 1 - RiverMath.smooth(relief / rise);
    }

    /** The apex-check ceiling {@code grade + 1 + H_r - 1}: a bend apex fails where the ground is above it (blocks, written as the legacy
     *  {@code grade + 1 + FLOOD_RISE - 1} so {@code rise = 6} is bit for bit). */
    public static double apexCeiling(double grade, double rise) {
        return grade + 1 + rise - 1;
    }

    // ---- 3.3 the station tables ---------------------------------------------------------------------------------------

    /** Wobble wavelength {@code clamp(5 W, 40, 200)} blocks. */
    public static double wobbleWavelength(double wetWidth) {
        return RiverMath.clamp(WOBBLE_WAVE_PER_W * wetWidth, WOBBLE_WAVE_MIN, WOBBLE_WAVE_MAX);
    }

    /** 1-D value noise in [-1, 1] at lattice phase {@code p} (lattice spacing 1), hashed from the seed and the stem head, smooth. */
    public static double valueNoise(long seed, long stemHead, double phase) {
        double fl = Math.floor(phase);
        long k = (long) fl;
        double v0 = 2 * RiverMath.unit(seed, stemHead, k, SALT_WOBBLE) - 1;
        double v1 = 2 * RiverMath.unit(seed, stemHead, k + 1, SALT_WOBBLE) - 1;
        return v0 + (v1 - v0) * RiverMath.smooth(phase - fl);
    }

    /** The inputs of {@link #stationTables}: one entry per station of ONE stem (ascending {@code s}), plus the built bend
     *  vertices of the stem as (station, lateral offset) pairs in the bend frame. All lengths in blocks. */
    public record StationInput(long seed, long stemHead, double[] s, double[] ell, double[] effW, double[] wet, double[] gs,
            double[] floorFp, double[] edge, double[] vertexS, double[] vertexN) {
        public StationInput {
            int n = s.length;
            if (ell.length != n || effW.length != n || wet.length != n || gs.length != n || floorFp.length != n || edge.length != n)
                throw new IllegalArgumentException("station arrays differ in length");
            if (vertexS.length != vertexN.length) throw new IllegalArgumentException("vertex arrays differ in length");
        }
    }

    /** The tables of 3.3 at every station: per side {@code +} (left) and {@code -} (right). */
    public record StationTables(double[] xPlus, double[] xMinus, double[] xhPlus, double[] xhMinus, double[] xh, double[] corePlus,
            double[] coreMinus, double[] apexPlus, double[] apexMinus, double[] ta, double[] margin, double[] dev, double[] gx,
            double[] fb0Plus, double[] fb0Minus, double[] fbPlus, double[] fbMinus, double[] tsPlus, double[] tsMinus) {}

    /**
     * Design 3.3, pure: the swept belt per side ({@code X}, {@code Xh}, {@code core}), the apex weight, the base belt {@code Fb0}, the
     * floodplain half width {@code Fb} and the taper start {@code Ts}, at the given stations. The gate {@code gs} is given per
     * station (the caller zeroes it where the extension is off, which leaves exactly the base belt); {@code gx = gs dev} is derived
     * here from {@code Xh}.
     */
    public static StationTables stationTables(StationInput in, FloodplainOptions options) {
        int n = in.s().length, nv = in.vertexS().length;
        double[] xp = new double[n], xm = new double[n];
        for (int i = 0; i < n; i++) {
            double half = in.ell()[i] / 2, lo = in.s()[i] - half, hi = in.s()[i] + half;
            double bestP = 0, bestM = 0;
            for (int v = 0; v < nv; v++) {
                double sv = in.vertexS()[v];
                if (sv < lo || sv > hi) continue;
                double nn = in.vertexN()[v];
                if (nn > bestP) bestP = nn;
                if (-nn > bestM) bestM = -nn;
            }
            xp[i] = bestP;
            xm[i] = bestM;
        }
        double[] xhp = new double[n], xhm = new double[n], xh = new double[n];
        for (int i = 0; i < n; i++) {
            double lo = in.s()[i] - in.ell()[i], hi = in.s()[i] + in.ell()[i];
            double bestP = 0, bestM = 0;
            for (int j = 0; j < n; j++) {
                double sj = in.s()[j];
                if (sj < lo || sj > hi) continue;
                if (xp[j] > bestP) bestP = xp[j];
                if (xm[j] > bestM) bestM = xm[j];
            }
            xhp[i] = bestP;
            xhm[i] = bestM;
            xh[i] = Math.max(bestP, bestM);
        }
        // the wobble phase: lattice coordinate of the stem station with the wavelength varying along the stem (trapezoidal, continuous)
        double[] phase = new double[n];
        for (int i = 0; i < n; i++) {
            double wl = wobbleWavelength(in.wet()[i]);
            phase[i] = i == 0 ? in.s()[0] / wl
                    : phase[i - 1] + (in.s()[i] - in.s()[i - 1]) * (1 / wl + 1 / wobbleWavelength(in.wet()[i - 1])) * .5;
        }
        double[] corep = new double[n], corem = new double[n], apexp = new double[n], apexm = new double[n], ta = new double[n],
                margin = new double[n], dev = new double[n], gx = new double[n], fb0p = new double[n], fb0m = new double[n],
                fbp = new double[n], fbm = new double[n], tsp = new double[n], tsm = new double[n];
        for (int i = 0; i < n; i++) {
            double effW = in.effW()[i], w = in.wet()[i];
            corep[i] = xhp[i] + effW;
            corem[i] = xhm[i] + effW;
            apexp[i] = apex(xp[i], xhp[i]);
            apexm[i] = apex(xm[i], xhm[i]);
            ta[i] = RiverMath.clamp(TAPER_SHARE * (xh[i] + effW), TAPER_MIN, TAPER_MAX);
            margin[i] = RiverMath.clamp(w, MARGIN_MIN, MARGIN_MAX);
            dev[i] = dev(xh[i], w);
            gx[i] = gx(in.gs()[i], dev[i]);
            double nu = valueNoise(in.seed(), in.stemHead(), phase[i]);
            double mt = margin[i] + ta[i], wobble = 1 + WOBBLE * nu;
            double capEdge = Math.max(effW + 4, in.edge()[i] - 4);
            fb0p[i] = corep[i] + BASE_EDGE;
            fb0m[i] = corem[i] + BASE_EDGE;
            double fxp = Math.min(Math.min(corep[i] + mt * wobble * (1 - options.bluff() * apexp[i]), in.floorFp()[i] + mt), FB_MAX);
            double fxm = Math.min(Math.min(corem[i] + mt * wobble * (1 - options.bluff() * apexm[i]), in.floorFp()[i] + mt), FB_MAX);
            fbp[i] = Math.min(fb0p[i] + gx[i] * Math.max(0, fxp - fb0p[i]), capEdge);
            fbm[i] = Math.min(fb0m[i] + gx[i] * Math.max(0, fxm - fb0m[i]), capEdge);
            tsp[i] = Math.min(fbp[i] - 1, Math.max(corep[i], fbp[i] - ta[i]));
            tsm[i] = Math.min(fbm[i] - 1, Math.max(corem[i], fbm[i] - ta[i]));
        }
        return new StationTables(xp, xm, xhp, xhm, xh, corep, corem, apexp, apexm, ta, margin, dev, gx, fb0p, fb0m, fbp, fbm, tsp,
                tsm);
    }

    /** {@code apex_sig = S5((X - .7 Xh) / (.3 Xh))}: 1 where a bend's outer apex on the side is at the station, 0 between. */
    public static double apex(double x, double xh) {
        return xh > 0 ? RiverMath.smooth((x - .7 * xh) / (.3 * xh)) : 0;
    }

    // ---- 3.4 Part A: the hold -----------------------------------------------------------------------------------------

    /** The taper {@code T = 1 - S5((d - Ts) / (Fb - Ts))}: 1 inside {@code Ts}, 0 at {@code Fb}, non-increasing in {@code d}. */
    public static double taper(double d, double fb, double ts) {
        if (d >= fb) return 0;
        if (d <= ts) return 1;
        return 1 - RiverMath.smooth((d - ts) / (fb - ts));
    }

    /** The allowance above the plain {@code A = H T}, metres; {@code rise} is {@link #rise}. */
    public static double allowance(double d, double fb, double ts, double rise) {
        return rise * taper(d, fb, ts);
    }

    /** The raise window below the plain {@code R = (RAISE_BASE + (RAISE_MAX - RAISE_BASE) gx) T}, metres. */
    public static double raiseWindow(double d, double fb, double ts, double gx) {
        return (RAISE_BASE + (RAISE_MAX - RAISE_BASE) * RiverMath.clamp(gx, 0, 1)) * taper(d, fb, ts);
    }

    /** Whether the cell at ground {@code u} is held at {@code held}: {@code held - R <= u <= held + A}. */
    public static boolean extensionPin(double u, double held, double allowance, double raise) {
        return u >= held - raise && u <= held + allowance;
    }

    /**
     * Distance, clamped parameter and side of the point against ONE segment: {@code out = {d, t, side}} with {@code side = +1} on
     * the left of the segment's direction (and on it), {@code -1} on the right. Continuous in the plane in {@code d} and {@code t}.
     */
    public static void project(double px, double pz, double ax, double az, double bx, double bz, double[] out) {
        double dx = bx - ax, dz = bz - az, len2 = dx * dx + dz * dz;
        double t = len2 > 0 ? RiverMath.clamp(((px - ax) * dx + (pz - az) * dz) / len2, 0, 1) : 0;
        double qx = ax + t * dx - px, qz = az + t * dz - pz;
        out[0] = StrictMath.sqrt(qx * qx + qz * qz);
        out[1] = t;
        out[2] = dx * (pz - az) - dz * (px - ax) >= 0 ? 1 : -1;
    }

    /**
     * The extension pin of one cell against ONE segment {@code q} (from chain point {@code q} to {@code q + 1}) of a reach's {@code A_s}
     * chain: {@code held} (the water level there plus one block) when the segment holds the cell, {@code NaN} when it does not.
     * Tables are per station and read by linear interpolation in the segment parameter; {@code grade} is the water level at each
     * station; {@code scratch} is a caller-owned array of 3 (no allocation in the hot loop).
     */
    public static double segmentPin(double u, double px, double pz, int q, double[] cx, double[] cz, double[] grade, double[] fbPlus,
            double[] fbMinus, double[] tsPlus, double[] tsMinus, double[] gx, double hExtra, double[] scratch) {
        project(px, pz, cx[q], cz[q], cx[q + 1], cz[q + 1], scratch);
        double d = scratch[0], t = scratch[1];
        boolean left = scratch[2] > 0;
        double fb = RiverMath.lerp(left ? fbPlus[q] : fbMinus[q], left ? fbPlus[q + 1] : fbMinus[q + 1], t);
        if (d > fb) return Double.NaN;
        double ts = RiverMath.lerp(left ? tsPlus[q] : tsMinus[q], left ? tsPlus[q + 1] : tsMinus[q + 1], t);
        double g = RiverMath.lerp(gx[q], gx[q + 1], t);
        double held = RiverMath.lerp(grade[q], grade[q + 1], t) + 1;
        return extensionPin(u, held, allowance(d, fb, ts, rise(g, hExtra)), raiseWindow(d, fb, ts, g)) ? held : Double.NaN;
    }

    /**
     * The extension pin of one cell over the 16 segments of a chain (17 points): the minimum {@link #segmentPin} of every segment, {@code
     * NaN} when none holds the cell. Per segment (not per nearest point), so the result does not depend on segment order and has no
     * jump on the medial line of a tight bend.
     */
    public static double chainPin(double u, double px, double pz, double[] cx, double[] cz, double[] grade, double[] fbPlus,
            double[] fbMinus, double[] tsPlus, double[] tsMinus, double[] gx, double hExtra) {
        double[] scratch = new double[3];
        double pin = Double.NaN;
        for (int q = 0; q + 1 < cx.length; q++) {
            double held = segmentPin(u, px, pz, q, cx, cz, grade, fbPlus, fbMinus, tsPlus, tsMinus, gx, hExtra, scratch);
            if (!Double.isNaN(held)) pin = Double.isNaN(pin) ? held : Math.min(pin, held);
        }
        return pin;
    }

    // ---- 3.5 Part B: the sampler finish -------------------------------------------------------------------------------

    /** The finish ramp {@code clamp(2 W, 6, 30)} blocks. */
    public static double finishRamp(double wetWidth) {
        return RiverMath.clamp(2 * wetWidth, FINISH_RAMP_MIN, FINISH_RAMP_MAX);
    }

    /** {@code w_q = gx S5((Fb - d_q) / clamp(2 W, 6, 30))}: 0 at {@code d_q >= Fb}, continuous in the column. */
    public static double segmentWeight(double gx, double fb, double d, double wetWidth) {
        return gx * RiverMath.smooth((fb - d) / finishRamp(wetWidth));
    }

    /** The smooth maximum {@code 1 - prod(1 - w_q)} of the first {@code n} weights: at least their maximum, at most 1, no kinks. */
    public static double smoothMax(double[] w, int n) {
        double keep = 1;
        for (int i = 0; i < n; i++) keep *= 1 - w[i];
        return 1 - keep;
    }

    /**
     * The finish delta (metres) of a column at height {@code h}: {@code Wt clamp(P - h, -1.5, 1.5)} with {@code Wt = smoothMax(w)}
     * and {@code P = sum(w_q P_q) / sum(w_q)} over the first {@code n} candidates, and a lowering never taking the column below
     * {@code sea + 1.5} (nor lowering it at all when it is already below). 0 when no candidate has weight.
     */
    public static double finishDelta(double h, double seaLevel, double[] w, double[] p, int n) {
        double wt = smoothMax(w, n);
        if (!(wt > 0)) return 0;
        double sw = 0, swp = 0;
        for (int i = 0; i < n; i++) {
            sw += w[i];
            swp += w[i] * p[i];
        }
        double plane = swp / sw;
        double delta = wt * RiverMath.clamp(plane - h, -FINISH_MAX, FINISH_MAX);
        if (delta < 0) delta = Math.max(delta, Math.min(0, seaLevel + FINISH_SEA_CLEARANCE - h));
        return delta;
    }

    /**
     * Appends the finish candidates of one reach's chain to {@code w} and {@code p} starting at {@code offset}: one {@code (w_q, P_q)}
     * per segment with {@code d_q < Fb}, {@code P_q = grade + 1}. Returns the new count. Capacity is the caller's (16 per reach).
     */
    public static int chainFinishTerms(double px, double pz, double[] cx, double[] cz, double[] grade, double[] fbPlus,
            double[] fbMinus, double[] gx, double[] wet, double[] w, double[] p, int offset) {
        double[] pr = new double[3];
        int count = offset;
        for (int q = 0; q + 1 < cx.length; q++) {
            project(px, pz, cx[q], cz[q], cx[q + 1], cz[q + 1], pr);
            double d = pr[0], t = pr[1];
            boolean left = pr[2] > 0;
            double fb = RiverMath.lerp(left ? fbPlus[q] : fbMinus[q], left ? fbPlus[q + 1] : fbMinus[q + 1], t);
            if (!(d < fb)) continue;
            double wq = segmentWeight(RiverMath.lerp(gx[q], gx[q + 1], t), fb, d, RiverMath.lerp(wet[q], wet[q + 1], t));
            if (!(wq > 0)) continue;
            w[count] = wq;
            p[count] = RiverMath.lerp(grade[q], grade[q + 1], t) + 1;
            count++;
        }
        return count;
    }

    // ---- 3.6 levees ---------------------------------------------------------------------------------------------------

    /** {@code crest' = crest - gx max(0, crest - cap)} metres: the crest at {@code gx = 0}, the cap at {@code gx = 1}; {@code NaN} cap = no cap. */
    public static double cappedLevee(double crest, double gx, double cap) {
        if (Double.isNaN(cap)) return crest;
        return crest - RiverMath.clamp(gx, 0, 1) * Math.max(0, crest - cap);
    }

    // ---- 4.4 the plateau rim rule -------------------------------------------------------------------------------------

    /**
     * The plateau rim: {@code gradient >= .0075} (the lip and over it) or {@code entrenchment >= .3} or {@code canyon >= .3} (the gorge)
     * or ({@code entrenchment >= .05} and the lip within {@code approachEll} bend lengths). {@code lip} is the channel length in blocks
     * down to the first steep reach ({@link #lip}; infinite if none); {@code ell} the stem's half wavelength at the reach, blocks;
     * {@code approachEll = +infinity} is the legacy 8-reach approach ({@code entrenchment >= .05} alone).
     */
    public static boolean plateauRim(double gradient, double entrench, double canyon, double lip, double ell, double approachEll) {
        if (gradient >= RIM_GRADIENT) return true;
        if (entrench >= RIM_GORGE || canyon >= RIM_GORGE) return true;
        if (entrench < RIM_ENTRENCH) return false;
        if (Double.isInfinite(approachEll)) return true;
        return lip <= approachEll * ell;
    }

    /**
     * {@code lip(i)}: the channel length in blocks from reach {@code i}'s end down to the first reach with {@code gradient >=
     * RIM_GRADIENT}, walking at most {@link #RIM_LOOK} reaches downstream. The arrays hold the reaches DOWNSTREAM of {@code i}, nearest
     * first (the steep reach's own length is not counted); {@code +infinity} if none within the look.
     */
    public static double lip(double[] downstreamLength, double[] downstreamGradient) {
        double sum = 0;
        int n = Math.min(Math.min(downstreamLength.length, downstreamGradient.length), RIM_LOOK);
        for (int k = 0; k < n; k++) {
            if (downstreamGradient[k] >= RIM_GRADIENT) return sum;
            sum += downstreamLength[k];
        }
        return Double.POSITIVE_INFINITY;
    }
}
