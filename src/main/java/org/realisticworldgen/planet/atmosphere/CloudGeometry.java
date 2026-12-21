package org.realisticworldgen.planet.atmosphere;

/**
 * Pure cloud geometry of design section 2.6.1 and the cell column of 2.8 item 19 (task T32): cloud bases from the dew
 * point of the local air, tops from instability and the equilibrium level, the per-column layer table, terrain
 * clamping, valley fog, the tropopause lid and the numeric guard (design revision 2, section 13).
 *
 * <p>Clouds are not blocks: no height here is limited by the build range. Bases and tops follow the column's own
 * physics in the planet's vertical scale at any Y, so a stack over a high plateau is the same stack as over the lowland,
 * shifted up, and may rise above {@link #TOP_Y}. The only physical upper bound is the tropopause: a column's clouds stay
 * under {@code h̄ + zTrop + ABOVE_TROP} ({@link #tropopauseLid}). A numeric guard then keeps every output inside
 * [{@link #MIN_Y}, {@link #Y_MAX}]; it binds only for runaway values.
 *
 * <p>Imports only {@code java.*} and {@code org.realisticworldgen.planet.*} (through {@link AtmosMath}). Every
 * transcendental call uses {@link StrictMath}. Nothing throws on a numeric range: inputs are clamped, a NaN takes a
 * documented neutral value, and every output is finite. The holders ({@link Layers}, {@link CellHeights},
 * {@link Fog}) count the inputs and outputs they had to clamp in {@code clamped}, the output-guard share of those in
 * {@code guarded}, and the heights the tropopause lid moved in {@code capped}, all reset at the start of each call.
 *
 * <p>Heights are absolute Y in blocks unless a name says otherwise. The table of 2.6.1 is written in terms of
 * {@code h̄} (the cell's mean surface, {@code hMeanY}) and {@code zA = Z_UPPER}.
 */
public final class CloudGeometry {
    private CloudGeometry() {}

    /** Metres of climate air per block of the planet's vertical scale (2.6.1: 0.09 / 0.0065, about 13.85). */
    public static final double BLOCK_METRES = 0.09 / 0.0065;

    /** Blocks of lifting condensation level per degree of dew-point depression: 125 m per °C ÷ metres per block. */
    public static final double LCL_PER_C = 125.0 / BLOCK_METRES;

    /** Reference height {@code zA = 16 / Γ} in blocks: the level the air temperature {@code Ta} represents. */
    public static final double Z_UPPER = 16.0 / 0.09;

    /**
     * The warmest tropopause proxy {@code 3·zA} (about 533.3 blocks, 7.38 km of climate air): {@link #tropopause} at a
     * day-mean temperature of 25 °C or more. No equilibrium level lies above it.
     */
    public static final double TROP_MAX = 3 * Z_UPPER;

    /**
     * Blocks a cloud may reach above its column's tropopause (415 climate metres): the design's own cirrus top
     * ({@code zTrop − 20} plus at most 50) and the overshooting dome of the strongest updraft of the design range
     * ({@code 1.5·(35 − 15)} at w 35 m/s).
     */
    public static final double ABOVE_TROP = 30.0;

    /** A stack whose lowest base lies near the tropopause lid keeps at least this many blocks under it. */
    public static final double LID_MIN_DEPTH = 24.0;

    /** The rain-rate scale of 4.1 (mm per tick) that the rain-lowering and nimbostratus rules are relative to. */
    public static final double P0 = 0.0167;

    /** Stratiform rates where the mid deck starts descending and fully joins the low deck, in mm per tick. */
    private static final double NIMBO_START = 0.1 * P0, NIMBO_FULL = 0.3 * P0;

    /**
     * Lowest and highest Y of a planet level (the build range; {@code SolverCarve.TOP_Y} is 703). They bound the
     * terrain inputs (the mean surface {@code h̄} and the local ground), never a cloud height.
     */
    public static final double MIN_Y = -64.0;
    public static final double TOP_Y = 703.0;

    /**
     * The numeric guard on every output height (about Y 1,266.3): the highest mean surface a column can have plus the
     * warmest tropopause plus {@link #ABOVE_TROP}. No physical height reaches past it, so it only catches runaway
     * values; each output it clamps is counted in {@code clamped}.
     */
    public static final double Y_MAX = TOP_Y + TROP_MAX + ABOVE_TROP;

    /** Sea level in the planet's Y. Used as the neutral mean surface for a NaN height. */
    public static final double SEA_Y = 63.0;

    /** Upper bound of a lifting condensation level in blocks. */
    public static final double LCL_MAX = 400.0;

    /**
     * Visual vertical mapping of the cloud decks (user: "clouds are way too low to the ground"). The physics keeps its
     * own scale ({@link #BLOCK_METRES}, the LCL and the lapse in the frame); only the height a deck is drawn at moves.
     * A deck's base is {@code h̄ + CLOUD_LIFT + min(LCL_VISUAL_SCALE · zLCL, LCL_VISUAL_MAX)} ({@link #baseDepth}), so
     * the LCL term runs at 13.85 / 2 = about 6.9 m per block, and every deck of the stack rides on the same datum
     * {@code h̄ + CLOUD_LIFT} (the tops, the altostratus and the cirrus). The tropopause lid is not moved: the lifted
     * stack is squeezed under it only where the air is dry and cold. Fog is a ground layer and ignores all of this.
     *
     * <p>Targets this gives over lowland ({@code h̄} 63 to 90): fair cumulus at RH 0.7 has its base at Y 222 to 249,
     * stratus at RH 0.9 at Y 152 to 179, altostratus from Y 221, cirrus from Y 399 to 407.
     */
    public static final double CLOUD_LIFT = 60.0;
    public static final double LCL_VISUAL_SCALE = 2.0;
    public static final double LCL_VISUAL_MAX = 300.0;

    /** No non-fog deck has its base lower than this many blocks above the local ground under it. */
    public static final double CLEARANCE = 60.0;

    /** The drawn LCL depth in blocks: {@code min(LCL_VISUAL_SCALE · lcl, LCL_VISUAL_MAX)}; the LCL is clamped to [0, 400] first. */
    public static double lclDepth(double lclBlocks) {
        double l = Double.isNaN(lclBlocks) ? 0 : AtmosMath.clamp(lclBlocks, 0, LCL_MAX);
        return Math.min(LCL_VISUAL_SCALE * l, LCL_VISUAL_MAX);
    }

    /** Where a deck or cell base sits above the mean surface for this LCL: {@code CLOUD_LIFT + lclDepth(lcl)}. */
    public static double baseDepth(double lclBlocks) {
        return CLOUD_LIFT + lclDepth(lclBlocks);
    }

    /**
     * The inverse of {@link #baseDepth} for physics that reads a cloud base as a height above the surface (the tornado
     * odds of {@code AtmosTornadoes}): the physical LCL-like depth {@code (depth − CLOUD_LIFT) / LCL_VISUAL_SCALE}, at
     * least 0, so lifting the drawn clouds does not move those odds.
     */
    public static double physicalDepth(double baseAboveSurface) {
        if (Double.isNaN(baseAboveSurface)) {
            return 0;
        }
        return Math.max(0, (baseAboveSurface - CLOUD_LIFT) / LCL_VISUAL_SCALE);
    }

    /** Cell stages of 2.8 item 2 (by age fraction {@code a}). Stage values are 0 to 3; anything else is clamped. */
    public static final int STAGE_TOWERING = 0;
    public static final int STAGE_MATURE = 1;
    public static final int STAGE_DISSIPATING = 2;
    public static final int STAGE_MERGED = 3;

    /** The day length of the planet clock in ticks (sunTick wraps at this period). */
    private static final double DAY_TICKS = 24_000.0;

    /** Temperatures are clamped to this magnitude in °C before any formula. */
    private static final double T_LIMIT = 200.0;

    /** Base of the outputs of a holder that counts its own clamps. */
    public abstract static class Counted {
        /**
         * Inputs clamped or replaced by a neutral value, plus outputs clamped by the numeric guard ({@link #Y_MAX}),
         * during the last call that filled this holder.
         */
        public int clamped;

        /**
         * The part of {@link #clamped} that the numeric output guard ({@code guardY}: a NaN height or one outside
         * [{@link #MIN_Y}, {@link #Y_MAX}]) replaced during the last call. Input clamps are ordinary (a cell past its life,
         * an extreme instability); a guard clamp is a runaway value and soak criterion 20 requires it to stay 0. So
         * {@code clamped − guarded} is the input clamps.
         */
        public int guarded;

        /** Heights the tropopause lid moved during the last call (physics, not an error; the soak reports it). */
        public int capped;
    }

    /**
     * The layer table of 2.6.1 for one atmos cell. A layer whose cover is zero is absent: its base and top are both
     * the ground, and its {@code *On} flag is false. The decks are flattened under the column's tropopause lid only where
     * their nominal stack would rise through it; the stack's order is low (stratus, cumulus) at or below mid, and mid at
     * or below high. No deck is limited by the build range.
     */
    public static final class Layers extends Counted {
        public boolean fogOn, stratusOn, cumulusOn, midOn, midNimbo, highOn;
        public double fogBaseY, fogTopY, stratusBaseY, stratusTopY, cumulusBaseY, cumulusTopY;
        public double midBaseY, midTopY, highBaseY, highTopY;

        /** The column's tropopause lid {@code h̄ + zTrop + ABOVE_TROP} used by the last call (absolute Y). */
        public double lidY;

        /**
         * The eight nominal heights of the shared stack, in the order stratus base and top, cumulus base and top, mid base
         * and top, high base and top. They are computed whatever the covers are, then put under the tropopause lid
         * together. Fog is not in this stack: it is a ground layer and only passes the numeric guard.
         */
        private final double[] slots = new double[8];
    }

    /**
     * The heights of one convective cell's column (2.8 item 19). {@code elY} equals {@code anvilTopY}.
     * {@code anvilSpread} is the downshear anvil reach in cell radii; the caller multiplies it by the cell's radius
     * {@code r} to get the anvil radius in blocks.
     */
    public static final class CellHeights extends Counted {
        public double baseY, topY, elY, anvilBaseY, anvilTopY, anvilSpread;
    }

    /** Valley fog of 2.6.1: {@code active} when the pooled air is at or above saturation, top {@code h̄ − 4}. */
    public static final class Fog extends Counted {
        public boolean active;
        public double density, topY, inversion;
    }

    // ---- scalar helpers ----------------------------------------------------------------------------------------

    /** Clamps {@code x} to [lo, hi]; NaN takes {@code neutral}. Used by every entry point. */
    private static double fit(double x, double neutral, double lo, double hi, Counted counted) {
        if (Double.isNaN(x)) {
            counted.clamped++;
            return neutral;
        }
        if (x < lo) {
            counted.clamped++;
            return lo;
        }
        if (x > hi) {
            counted.clamped++;
            return hi;
        }
        return x;
    }

    /** Temperature in °C: NaN is 0, and the magnitude is limited to {@link #T_LIMIT}. */
    private static double temp(double tC) {
        if (Double.isNaN(tC)) {
            return 0;
        }
        return AtmosMath.clamp(tC, -T_LIMIT, T_LIMIT);
    }

    // ---- 2.6.1: dew point, lifting condensation level, upper reference heights ---------------------------------

    /**
     * Dew point {@code Td = Ts + ln(clamp(RH, 1e-4, 1)) / 0.065} in °C, exact in the model's own saturation curve
     * (saturation grows by {@code exp(0.065·T)}). A NaN humidity counts as the dry limit 1e-4.
     */
    public static double dewPoint(double tC, double rh) {
        return temp(tC) + StrictMath.log(AtmosMath.clamp(rh, 1e-4, 1.0)) / 0.065;
    }

    /**
     * Lifting condensation level in blocks above the mean surface: {@code 9.03·(Ts − Td)}, clamped to [0, 400]. For
     * RH 0.97 this is about 4 (fog), for RH 0.5 about 96, for RH 0.15 about 263.
     */
    public static double lclBlocks(double tC, double rh) {
        double t = temp(tC);
        double depression = t - dewPoint(t, rh);
        return AtmosMath.clamp(LCL_PER_C * depression, 0, LCL_MAX);
    }

    /**
     * The LCL lowered by rain: {@code lcl·(1 − 0.5·smooth(rate / (0.5·P0)))}. A negative or NaN rate counts as zero, and
     * the LCL is clamped to [0, 400] first.
     */
    public static double lclEffective(double lcl, double rateMmPerTick) {
        double base = AtmosMath.clamp(lcl, 0, LCL_MAX);
        double rate = Double.isNaN(rateMmPerTick) ? 0 : Math.max(0, rateMmPerTick);
        return base * (1 - 0.5 * AtmosMath.smooth(rate / (0.5 * P0)));
    }

    /** Tropopause proxy {@code zTrop = zA·(2 + smooth((Tday + 5)/30))}: 356 in cold air, 534 when Tday is 25 °C or more. */
    public static double tropopause(double tDay) {
        double t = sane(tDay, 0, -1e3, 1e3);
        return Z_UPPER * (2 + AtmosMath.smooth((t + 5) / 30));
    }

    /**
     * Equilibrium level in blocks above the mean surface: {@code min(zTrop, zA·(1 + max(0, Bu)/4))}. Always finite;
     * a NaN instability counts as 0.
     */
    public static double equilibriumLevel(double bu, double tDay) {
        double b = Math.max(0, sane(bu, 0, -1e3, 1e3));
        return Math.min(tropopause(tDay), Z_UPPER * (1 + b / 4));
    }

    /** Same as {@link #fit} for the scalar entry points that carry no holder. */
    private static double sane(double x, double neutral, double lo, double hi) {
        if (Double.isNaN(x)) {
            return neutral;
        }
        return AtmosMath.clamp(x, lo, hi);
    }

    // ---- 2.6.1: the layer table ---------------------------------------------------------------------------------

    /**
     * Fills {@code out} with the layer table of 2.6.1 for one atmos cell. Arguments in order:
     * {@code hMeanY} mean surface Y; {@code lcl} zLCL (blocks, {@link #lclBlocks}); {@code lclEff} the rain-lowered
     * LCL ({@link #lclEffective}); {@code c} cloud water C; {@code h} high cloud water H; {@code bu} instability Bu;
     * {@code cloudSt}, {@code cloudCu}, {@code cloudMid}, {@code cloudHigh} the four covers; {@code stratiformRate}
     * the ground stratiform rate (mm per tick) alone: it drives the transition to nimbostratus, and drizzle belongs
     * only in the rate passed as {@code lclEff} through {@link #lclEffective}; {@code tDay} the day-mean temperature;
     * {@code fog} the fog strength 0 to 1 (zero means no fog); {@code rh} the surface relative humidity; {@code groundY}
     * the local ground (NaN means {@code hMeanY}); {@code overWater} whether the column is over water or a coast.
     *
     * <p>Continuity: every nominal height is computed from the continuous inputs alone, whatever the covers are. The
     * covers decide only which layers are on. The altostratus base clears the nominal tops of stratus and cumulus, and
     * cirrus clears the altostratus top (the order guard, so that low ≤ mid ≤ high holds for bases and tops). The
     * tropopause lid of {@link #tropopauseLid} runs over the eight non-fog nominal heights in one column, so a present
     * layer does not move when another cover goes from zero to a tiny value. The ground enters a deck only where it rises
     * above that deck's base less {@link #CLEARANCE}: every non-fog base is at least {@code CLEARANCE} blocks over the
     * local ground, and with the ground more than that below the lowest base no present deck's height depends on it.
     * Every deck rides on {@code h̄ + CLOUD_LIFT} and the LCL term is drawn at {@link #LCL_VISUAL_SCALE} (see
     * {@link #CLOUD_LIFT}); the formulas below read {@code dk = h̄ + CLOUD_LIFT} where the design writes {@code h̄}, except
     * the tropopause lid, which stays at {@code h̄ + zTrop + ABOVE_TROP}. Fog is a ground layer (at most 50 blocks deep): it never meets the lid and
     * only passes the numeric guard, so it can never pull the decks down. Absent layers get base = top = the ground.
     *
     * <p>No height depends on the build range. Every height is the mean surface {@code h̄} (or the ground) plus a depth
     * computed from the air, and the lid {@code h̄ + zTrop + ABOVE_TROP} moves with {@code h̄}: the same air over a plateau
     * gives the same stack, shifted up, even when that puts it above {@link #TOP_Y}.
     *
     * <p>Thickness minimums hold even above {@code h̄ + zA}: stratus is at least 8 blocks deep and cumulus at least
     * 10, so a present cloud never renders as a bare line. Under steady rain the nimbostratus deck starts at the low
     * base and holds every low top, at least 20 blocks deep. A fog top can sit above the mid top; the order checked by
     * the tests is for stratus and cumulus.
     *
     * <p>Calibration note (CAL, not in the design text): the advection-fog ramp {@code 30·smooth((RH − 0.9)/0.07)} over
     * water and coasts, which the design states only as "up to +30".
     */
    public static void layers(double hMeanY, double lcl, double lclEff, double c, double h, double bu,
                              double cloudSt, double cloudCu, double cloudMid, double cloudHigh,
                              double stratiformRate, double tDay, double fog, double rh, double groundY,
                              boolean overWater, Layers out) {
        layersAt(true, hMeanY, lcl, lclEff, c, h, bu, cloudSt, cloudCu, cloudMid, cloudHigh, stratiformRate, tDay, fog, rh,
                groundY, overWater, out);
    }

    /**
     * {@link #layers} at the design's true scale: no {@link #CLOUD_LIFT}, no {@link #CLEARANCE}, the LCL at one block per
     * block. For the scene fixtures, whose heights are the numbers of the scene document (a storm base 60 above the
     * ground, a nimbostratus from the LCL), not for the game.
     */
    public static void layersTrueScale(double hMeanY, double lcl, double lclEff, double c, double h, double bu,
                                       double cloudSt, double cloudCu, double cloudMid, double cloudHigh,
                                       double stratiformRate, double tDay, double fog, double rh, double groundY,
                                       boolean overWater, Layers out) {
        layersAt(false, hMeanY, lcl, lclEff, c, h, bu, cloudSt, cloudCu, cloudMid, cloudHigh, stratiformRate, tDay, fog, rh,
                groundY, overWater, out);
    }

    /** The drawn depth of an LCL: {@link #lclDepth} when {@code drawn}, else the LCL itself. */
    private static double depthOf(boolean drawn, double lclBlocks) {
        return drawn ? lclDepth(lclBlocks) : lclBlocks;
    }

    private static void layersAt(boolean drawn, double hMeanY, double lcl, double lclEff, double c, double h, double bu,
                                 double cloudSt, double cloudCu, double cloudMid, double cloudHigh,
                                 double stratiformRate, double tDay, double fog, double rh, double groundY,
                                 boolean overWater, Layers out) {
        out.clamped = 0;
        out.guarded = 0;
        out.capped = 0;
        double hm = fit(hMeanY, SEA_Y, MIN_Y, TOP_Y, out);
        double lclB = fit(lcl, 0, 0, LCL_MAX, out);
        double lclE = fit(lclEff, lclB, 0, LCL_MAX, out);
        if (lclE > lclB) {
            // Rain only lowers the base, so the effective LCL never sits above the LCL (keeps the nimbostratus base low).
            lclE = lclB;
            out.clamped++;
        }
        double cw = fit(c, 0, 0, 1e4, out);
        double hw = fit(h, 0, 0, 1e4, out);
        double b = fit(bu, 0, -30, 30, out);
        double sc = fit(cloudSt, 0, 0, 1, out);
        double cc = fit(cloudCu, 0, 0, 1, out);
        double cm = fit(cloudMid, 0, 0, 1, out);
        double ch = fit(cloudHigh, 0, 0, 1, out);
        double rate = fit(stratiformRate, 0, 0, 1e3, out);
        double td = fit(tDay, 0, -100, 100, out);
        double fg = fit(fog, 0, 0, 1, out);
        double rhh = fit(rh, 0, 0, AtmosMath.RH_MAX, out);
        double g = fit(groundY, hm, MIN_Y, TOP_Y, out);
        double zA = Z_UPPER;
        // The deck datum (h̄ lifted by CLOUD_LIFT) every non-fog deck rides on, and the lowest a base may be over this ground.
        double dk = hm + (drawn ? CLOUD_LIFT : 0);
        double clear = g + (drawn ? CLEARANCE : 0);

        // Fog: the ground, up to 6 + 14·smooth((RH − 0.97)/0.03) blocks, plus up to 30 over water and coasts (the ramp
        // 30·smooth((RH − 0.9)/0.07) is CAL). A ground layer: no lid, only the numeric guard below.
        double fogB = g;
        double fogT = g + 6 + 14 * AtmosMath.smooth((rhh - 0.97) / 0.03);
        if (overWater) {
            fogT += 30 * AtmosMath.smooth((rhh - 0.9) / 0.07);
        }

        // Stratus and stratocumulus: base h̄ + zLCLeff, thickness 8 + 40·(1 − exp(−C/0.5)), top at most h̄ + zA, and
        // never less than 8 blocks above the base (a base above h̄ + zA keeps its minimum depth).
        double stB = Math.max(dk + depthOf(drawn, lclE), clear);
        double stThick = 8 + 40 * (1 - StrictMath.exp(-cw / 0.5));
        double stT = Math.max(stB + 8, Math.min(stB + stThick, dk + zA));

        // Cumulus: base h̄ + zLCL, thickness 10 + 60·smooth((Bu + 2)/4), top at most h̄ + zA, never under 10 blocks.
        double cuB = Math.max(dk + depthOf(drawn, lclB), clear);
        double cuThick = 10 + 60 * AtmosMath.smooth((b + 2) / 4);
        double cuT = Math.max(cuB + 10, Math.min(cuB + cuThick, dk + zA));

        // A hard switch here moved the base by nearly 100 blocks across a smooth rain gradient.
        // Blend both faces together before the lid, preserving minimum depth and clearance of the low tops.
        double lowTop = Math.max(dk, Math.max(stT, cuT));
        double waterDepth = 1 - StrictMath.exp(-cw);
        double altoB = Math.max(lowTop + 10, Math.max(dk + 0.55 * zA, clear));
        double altoT = altoB + 20 + 60 * waterDepth;
        double nimboT = Math.max(Math.max(stB + 20, lowTop), dk + 1.1 * zA + 40 * waterDepth);
        double join = AtmosMath.smooth((rate - NIMBO_START) / (NIMBO_FULL - NIMBO_START));
        double midB = (1 - join) * altoB + join * stB;
        double midT = (1 - join) * altoT + join * nimboT;

        // Cirrus: base min(h̄ + 1.6·zA, h̄ + zTrop − 20), thickness 20 + 30·(1 − exp(−H/0.4)). Its base never sits inside the
        // mid deck: it clears the mid top (not only the mid base), so in dry air the cirrus lies above the altostratus.
        // (midT is at least midB, so this also keeps it above the mid base.) This lifts the design's literal base where
        // the altostratus reaches above it; that is the order guard.
        double zTrop = tropopause(td);
        double hiB = Math.max(Math.min(dk + 1.6 * zA, hm + zTrop - 20), clear);
        hiB = Math.max(hiB, midT);
        double hiT = hiB + 20 + 30 * (1 - StrictMath.exp(-hw / 0.4));

        out.fogOn = fg > 0;
        out.stratusOn = sc > 0;
        out.cumulusOn = cc > 0;
        out.midOn = cm > 0;
        out.midNimbo = cm > 0 && rate >= NIMBO_FULL;
        out.highOn = ch > 0;

        // The tropopause lid runs over the eight non-fog nominal heights, present or not, so whether it binds does not
        // depend on which covers are zero. It is measured from h̄, so it moves with the terrain like every other height.
        // It binds only for a stack whose order guards push it through the tropopause (very dry air, mostly cold).
        double[] all = out.slots;
        all[0] = stB;
        all[1] = stT;
        all[2] = cuB;
        all[3] = cuT;
        all[4] = midB;
        all[5] = midT;
        all[6] = hiB;
        all[7] = hiT;
        out.lidY = hm + zTrop + ABOVE_TROP;
        out.capped += tropopauseLid(all, all.length, out.lidY);
        for (int i = 0; i < all.length; i++) {
            all[i] = guardY(all[i], g, out);
        }
        double fogBase = guardY(fogB, g, out);
        double fogTop = guardY(fogT, g, out);

        double absent = g;
        out.fogBaseY = out.fogOn ? fogBase : absent;
        out.fogTopY = out.fogOn ? fogTop : absent;
        out.stratusBaseY = out.stratusOn ? all[0] : absent;
        out.stratusTopY = out.stratusOn ? all[1] : absent;
        out.cumulusBaseY = out.cumulusOn ? all[2] : absent;
        out.cumulusTopY = out.cumulusOn ? all[3] : absent;
        out.midBaseY = out.midOn ? all[4] : absent;
        out.midTopY = out.midOn ? all[5] : absent;
        out.highBaseY = out.highOn ? all[6] : absent;
        out.highTopY = out.highOn ? all[7] : absent;
    }

    /**
     * The numeric guard on one output height: a NaN becomes {@code neutral}, anything outside
     * [{@link #MIN_Y}, {@link #Y_MAX}] is clamped, and each replacement is counted in {@code counted.clamped}. With
     * clamped inputs it never binds; it exists so that no runaway value reaches a packet or a renderer.
     */
    private static double guardY(double y, double neutral, Counted counted) {
        int before = counted.clamped;
        double out = fit(y, neutral, MIN_Y, Y_MAX, counted);
        counted.guarded += counted.clamped - before;
        return out;
    }

    // ---- 2.8 item 19: the convective cell column ----------------------------------------------------------------

    /**
     * Base, tower top, equilibrium level and anvil of one convective cell (2.8 item 19).
     * Arguments: {@code hMeanY} the mean surface at the cell centre; {@code lclInflow} zLCL of the inflow air
     * ({@link #lclBlocks} at the inflow point); {@code el} zEL ({@link #equilibriumLevel}); {@code stage} one of the
     * {@code STAGE_*} constants; {@code a} the age fraction 0 to 1; {@code w} the updraft in m/s.
     *
     * <p>{@code baseY = h̄c + baseDepth(zLCL)} (the drawn base, {@link #CLOUD_LIFT} above the mean surface plus the LCL at
     * {@link #LCL_VISUAL_SCALE}); {@code elY = h̄c + zEL + min(ABOVE_TROP, 1.5·max(0, w − 15))} (the overshoot dome);
     * the tower top is {@code baseY + (elY − baseY)·g} with {@code g} from the stage; the anvil spans
     * {@code [elY − 20 − 0.6·w, elY]} (its base is kept at or above {@code baseY}). A stage outside 0 to 3 counts as
     * {@link #STAGE_MATURE}. {@link #STAGE_MERGED} takes the tower factor of its age band: the TOWERING formula below
     * {@code a = 0.2}, 1 for {@code 0.2 ≤ a < 0.6}, the DISSIPATING formula from {@code a = 0.6}. So a merged cell has
     * the same top as the stage it would have at that age.
     *
     * <p>The tropopause bounds the column through its inputs: {@code el} is at most the column's {@code zTrop}
     * ({@link #equilibriumLevel}), and anything above {@link #TROP_MAX} is clamped and counted; the overshoot dome is at
     * most {@link #ABOVE_TROP} (counted when an updraft above 35 m/s would push it further). Every height is
     * {@code h̄c} plus a depth, so the same cell over a plateau is the same tower shifted up, above {@link #TOP_Y} if
     * the air says so. The numeric guard {@link #Y_MAX} finishes the outputs.
     */
    public static void cellColumn(double hMeanY, double lclInflow, double el, int stage, double a, double w,
                                  CellHeights out) {
        cellColumnAt(true, hMeanY, lclInflow, el, stage, a, w, out);
    }

    /** {@link #cellColumn} at the design's true scale: {@code baseY = h̄c + zLCL}, no {@link #CLOUD_LIFT} (scene fixtures). */
    public static void cellColumnTrueScale(double hMeanY, double lclInflow, double el, int stage, double a, double w,
                                           CellHeights out) {
        cellColumnAt(false, hMeanY, lclInflow, el, stage, a, w, out);
    }

    private static void cellColumnAt(boolean drawn, double hMeanY, double lclInflow, double el, int stage, double a,
                                     double w, CellHeights out) {
        out.clamped = 0;
        out.guarded = 0;
        out.capped = 0;
        double h = fit(hMeanY, SEA_Y, MIN_Y, TOP_Y, out);
        double lcl = fit(lclInflow, 0, 0, LCL_MAX, out);
        double zel = fit(el, Z_UPPER, 0, TROP_MAX, out);
        double age = fit(a, 0, 0, 1, out);
        double updraft = fit(w, 0, 0, 100, out);
        int st = stage;
        if (st < STAGE_TOWERING || st > STAGE_MERGED) {
            out.clamped++;
            st = STAGE_MATURE;
        }

        double baseY = h + (drawn ? baseDepth(lcl) : lcl);
        double dome = 1.5 * Math.max(0, updraft - 15);
        if (dome > ABOVE_TROP) {
            dome = ABOVE_TROP;
            out.capped++;
        }
        double elY = h + zel + dome;
        if (elY < baseY) {
            elY = baseY;
            out.clamped++;
        }

        // MERGED takes the tower factor of its age band (2.8 item 2), so an absorbed tower does not drop in its last step.
        double g;
        if (st == STAGE_TOWERING || (st == STAGE_MERGED && age < 0.2)) {
            g = 0.25 + 0.75 * AtmosMath.smooth(age / 0.2);
        } else if (st == STAGE_MATURE || (st == STAGE_MERGED && age < 0.6)) {
            g = 1;
        } else {
            g = 1 - 0.4 * AtmosMath.smooth((age - 0.6) / 0.4);
        }

        double topY = baseY + (elY - baseY) * g;
        double anvilTop = elY;
        double anvilBase = anvilBase(elY, updraft, baseY);
        out.anvilSpread = anvilSpread(age);

        out.baseY = guardY(baseY, h, out);
        out.topY = guardY(topY, out.baseY, out);
        out.anvilBaseY = guardY(anvilBase, out.baseY, out);
        out.anvilTopY = guardY(anvilTop, out.topY, out);
        out.elY = out.anvilTopY;
    }

    /**
     * The anvil base of 2.8 item 19, {@code max(elY − 20 − 0.6·w, baseY)}: the anvil is 20 blocks deep plus 0.6 block per
     * m/s of updraft, never below the cloud base. Shared by {@link #cellColumn} and the sampler's cell views.
     */
    public static double anvilBase(double elY, double w, double baseY) {
        return Math.max(elY - 20 - 0.6 * w, baseY);
    }

    /**
     * The downshear anvil reach of 2.8 item 19 in cell radii, {@code 2.5·smooth((a − 0.2)/0.4)}: none while towering, the
     * full 2.5 radii from {@code a = 0.6}. Shared by {@link #cellColumn} and the sampler's cell views.
     */
    public static double anvilSpread(double a) {
        return 2.5 * AtmosMath.smooth((a - 0.2) / 0.4);
    }

    // ---- revision 2: the tropopause lid -------------------------------------------------------------------------

    /**
     * The tropopause lid, in place, for one column's heights {@code heights[0..n)} (bases and tops; the caller's order
     * is not needed). {@code lidY} is the column's physical top {@code h̄ + zTrop + ABOVE_TROP}; it is never the build
     * height. Returns how many heights it moved (0 almost always).
     *
     * <ul>
     *   <li>When the highest top {@code Yt ≤ lidY} and the lowest base {@code Yb ≤ lidY − 24} nothing changes
     *       (bit-equal). This is every column whose air keeps its clouds in the troposphere.</li>
     *   <li>Otherwise the stack is flattened against the tropopause the way a real anvil or cirrostratus spreads under
     *       it: each height maps to {@code b + (Y − Yb)·(lidY − b)/(Yt − Yb)} with {@code b = min(Yb, lidY − 24)}. The
     *       map is monotone and continuous, so the order of the layers, every present layer's positive depth and the
     *       anvil on top survive.</li>
     * </ul>
     * A NaN or infinite height (never produced by the entry points) is replaced by the lowest finite height or the lid
     * first, so the result is always finite. A NaN lid counts as {@link #Y_MAX}. Never throws.
     */
    public static int tropopauseLid(double[] heights, int n, double lidY) {
        if (heights == null) {
            return 0;
        }
        int m = Math.min(n, heights.length);
        if (m <= 0) {
            return 0;
        }
        double lid = Double.isNaN(lidY) ? Y_MAX : AtmosMath.clamp(lidY, MIN_Y + LID_MIN_DEPTH, Y_MAX);
        int moved = 0;
        double yb = Double.POSITIVE_INFINITY;
        double yt = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < m; i++) {
            double v = heights[i];
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                v = (Double.isInfinite(v) && v > 0) ? lid : MIN_Y;
                heights[i] = v;
                moved++;
            }
            yb = Math.min(yb, v);
            yt = Math.max(yt, v);
        }
        if (yt <= lid && yb <= lid - LID_MIN_DEPTH) {
            return moved;
        }
        double base = Math.min(yb, lid - LID_MIN_DEPTH);
        double span = yt - yb;
        double scale = span > 0 ? (lid - base) / span : 0;
        for (int i = 0; i < m; i++) {
            double v = heights[i];
            double mapped = v <= yb ? base : base + (v - yb) * scale;
            mapped = Math.min(lid, mapped);
            if (mapped != v) {
                moved++;
            }
            heights[i] = mapped;
        }
        return moved;
    }

    // ---- 2.6.1: valley fog --------------------------------------------------------------------------------------

    /**
     * Valley fog of 2.6.1: {@code inv = cool·calm·clear·clamp((h̄ − groundY − 8)/24, 0, 1)} with {@code cool} from the
     * clock ({@code sunTick} wraps every 24,000 ticks), calm when the wind is below 3 m/s, clear when the low plus mid
     * cover is below 0.3. {@code RHv = min(1, RH·exp(0.065·4·inv))}; fog is active when {@code RHv > 0.97}
     * and the top {@code h̄ − 4} is above ground, with density {@code smooth((RHv − 0.97)/0.03)}.
     */
    public static void valleyFog(double rh, double hMeanY, double groundY, double windMps, double cloudCover,
                                 double sunTick, Fog out) {
        out.clamped = 0;
        out.guarded = 0;
        double rr = fit(rh, 0, 0, AtmosMath.RH_MAX, out);
        double h = fit(hMeanY, SEA_Y, MIN_Y, TOP_Y, out);
        double g = fit(groundY, h, MIN_Y, TOP_Y, out);
        double wind = fit(windMps, 0, 0, 100, out);
        double cover = fit(cloudCover, 0, 0, 2, out);
        double t = fit(sunTick, 0, -1e12, 1e12, out);
        t = t - DAY_TICKS * Math.floor(t / DAY_TICKS);
        if (t < 0 || t >= DAY_TICKS) {
            t = 0;
        }

        double cool = t >= 12_000 ? AtmosMath.smooth((t - 12_000) / 2_000) : StrictMath.exp(-t / 3_000);
        double calm = wind < 3 ? 1 : 0;
        double clear = cover < 0.3 ? 1 : 0;
        double slope = AtmosMath.clamp((h - g - 8) / 24, 0, 1);
        double inv = cool * calm * clear * slope;
        double rhv = Math.min(1, rr * StrictMath.exp(0.065 * 4 * inv));
        // Saturation alone cannot fill a valley of zero depth. Allow for the
        // same interpolation roundoff as the sampler's sea-level comparison.
        double density = h - 4 > g + 32 * Math.ulp(h) ? AtmosMath.smooth((rhv - 0.97) / 0.03) : 0;

        out.inversion = inv;
        out.density = density;
        out.active = density > 0;
        out.topY = out.active ? Math.max(h - 4, g) : g;
    }
}
