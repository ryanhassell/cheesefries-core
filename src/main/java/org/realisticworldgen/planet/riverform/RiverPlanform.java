package org.realisticworldgen.planet.riverform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.realisticworldgen.planet.Drainage;
import org.realisticworldgen.planet.LakeGraph;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverNetwork;

/**
 * Design 5.1 and 5.2 steps 1 and 2: the per-reach and per-stem planform parameters of a built {@link RiverNetwork}, filled through
 * {@link PatternClassifier}, {@link MeanderLaw} and {@link HydraulicLaw} (no formula is re-implemented here). It is a pure function of the
 * network, the drainage, the lakes and the seed: two builds give the same {@link #hash()}. It changes no world (nothing reads it yet).
 *
 * <p>What it holds: the STEMS (a stem runs from a head down the largest-inflow chain, the {@code upstream[to] == i} of
 * {@code RiverNetwork.java:91}), their ranks and confluences, the stations along each stem in blocks (the CHORD length of every reach:
 * the real arc comes with the smoothed axis of RR-3a), the {@code Theta} tables (33 per reach, trapezoidal, monotone), the per-reach
 * {@link ReachParams} (planned {@code K_t}, scores, label, wetted width, belt after every clamp, intent, pins, room, openness,
 * floor), the per-stem {@link StemParams} (skew draw, drift and lattice phases, radius jitter, how the stem ends) and the arm events
 * of anabranching, anastomosed and wandering reaches (4.5). Units: blocks, radians, dimensionless scores.
 */
public final class RiverPlanform {
    /** The one calibration step of 4.1 (a shift of the whole {@code Kfree} anchor table in log10 S, at most a factor 3), COMMITTED after
     *  the RR-2 calibration run (see {@code RiverPlanformClassTests}, which prints the numbers). */
    public static final double ANCHOR_SHIFT_LOG10 = 0;
    /** The report definition of an alluvial reach: the legacy free-meander gate {@code RiverNetwork.alluvial} at or above this. */
    public static final double ALLUVIAL_MIN = .25;
    /** The legacy plateau planform constants (RiverNetwork {@code CARRY_DECAY}, {@code PLATEAU_SWING}), copied: they are package private there. */
    static final double CARRY_DECAY = .86, PLATEAU_SWING = .8, PLATEAU_MIN_AMPLITUDE = 1.5;
    /** Frame stations per reach (5.1). */
    public static final int STATIONS = 33;
    /** The smoothing weights along a stem, +-2 reaches. */
    static final double[] KERNEL = {1, 2, 3, 2, 1};
    /** The lower edges of the slope histogram bins (S, m per m). */
    public static final double[] SLOPE_EDGES = {0, 1e-4, 3e-4, 1e-3, 3e-3, 1e-2, 2e-2};

    private static final int SALT_AN = 0x0A7, SALT_STEM = 0x57E, SALT_ARM = 0xA3A, SALT_ARM_LEN = 0xA3B, SALT_ARM_F = 0xA3C,
            SALT_ARM_SIDE = 0xA3D, SALT_ARM_SLOT = 0xA3E, SALT_ARM_N = 0xA3F, SALT_ARM_G = 0xA40;

    /** One planned side-channel event on a stem (4.5): stations are blocks along the stem; {@code side} is +1 left, -1 right; {@code f}
     *  the discharge share of the thread; {@code dmax} the planned maximum offset in blocks (before the drift clamp of RR-4);
     *  {@code slot} the thread slot 1 to 3; {@code kind} ANABRANCHING, ANASTOMOSED or WANDERING. */
    public record Arm(int stem, double s0, double s1, int side, float f, float dmax, int slot, Label kind) {}

    /** A confluence: tributary stem {@code tributary} ends at the node {@code node} (a cell) of {@code trunk}, at station {@code station}
     *  of the trunk; {@code ell} is the trunk's half wavelength there (blocks) and {@code intent} whether the trunk reach carries bends. */
    public record Join(int tributary, int trunk, int node, double station, double ell, boolean intent) {}

    /** The confluence statistics behind the RR-12 go/no-go (see {@link #joinStats}). */
    public record JoinStats(int joins, int joinsOnIntent, double intentLength, double bendLengths, double joinsPerBendLength,
                            double pinnedLength, double pinnedShare, double pinnedShareOfAll) {}

    private final PlanetGrid grid;
    private final long seed;
    private final double shift;
    private final int reachCount;
    private final int[] cells, indexOf;
    // per reach
    private final float[] slope, kt, an, wd, isl, wWet, belt, room, open, floorHalf, omegaStart, ellStart, eStart, length, braid, anast, alluvial;
    /** The floodplain switches and look knobs this planform was built with ({@link FloodplainOptions#OFF} for the RR-3d planform). */
    private final FloodplainOptions fp;
    /** Per reach: the planning gate {@code g_room} (4.1; 0 when the room switch is off) and the planning allowance {@code H_r} in metres
     *  ({@code 6 + hExtra g_room}; 6 when off). */
    private final float[] gRoom, riseH;
    private final byte[] label, intent;
    private final short[] pins;
    private final int[] stemOf, posInStem;
    private final double[] stemS;
    private final float[] theta;
    // per stem
    private final int stemCount;
    private final int[] stemStart, stemReaches, stemRank, stemTrunk;
    private final double[] stemLength;
    private final StemParams[] stems;
    private final List<Arm> arms = new ArrayList<>();
    private final List<Join> joins = new ArrayList<>();
    /** Wall clock of the whole build, nanoseconds (not part of the hash). */
    public final long buildNanos;

    /** Builds the planform of a finished planet with the committed calibration. */
    public static RiverPlanform build(PlanetModel model) {
        return build(model.rivers, model.drainage, model.lakes, model.grid, model.seed, ANCHOR_SHIFT_LOG10, model::height);
    }

    /** Classification needs the stem distances and reach labels but never consumes
     * bend frames, confluences or arms. Only expose the fields completed in both builds. */
    public static final class Stations {
        private final RiverPlanform plan;
        private Stations(RiverPlanform plan) { this.plan = plan; }
        public int reachCount() { return plan.reachCount(); }
        public int stemCount() { return plan.stemCount(); }
        public int cell(int r) { return plan.cell(r); }
        public int index(int cell) { return plan.index(cell); }
        public boolean has(int cell) { return plan.has(cell); }
        public Label label(int cell) { return plan.label(cell); }
        public double kt(int cell) { return plan.kt(cell); }
        public double alluvial(int cell) { return plan.alluvial(cell); }
        public double reachLength(int cell) { return plan.reachLength(cell); }
        public double stationOf(int cell) { return plan.stationOf(cell); }
        public StemParams stem(int stem) { return plan.stem(stem); }
        public int[] reachCells(int stem) { return plan.reachCells(stem); }
    }

    public Stations stations() { return new Stations(this); }

    public static Stations buildStations(PlanetModel model) {
        return new RiverPlanform(model.rivers, model.drainage, model.lakes, model.grid, model.seed,
                ANCHOR_SHIFT_LOG10, model::height, FloodplainOptions.OFF, false).stations();
    }

    /** RRF-0b: the same with the floodplain room and the plateau rim rule switched by {@code options} ({@link FloodplainOptions#OFF} is
     *  {@link #build(PlanetModel)} bit for bit). */
    public static RiverPlanform build(PlanetModel model, FloodplainOptions options) {
        return build(model.rivers, model.drainage, model.lakes, model.grid, model.seed, ANCHOR_SHIFT_LOG10, model::height, options);
    }

    /** Builds with an explicit anchor shift (the calibration run). */
    public static RiverPlanform build(PlanetModel model, double shiftLog10) {
        return build(model.rivers, model.drainage, model.lakes, model.grid, model.seed, shiftLog10, model::height);
    }

    /** Without the coarse height of a cell every lake cell counts as wet (the rule before RR-3c). */
    public static RiverPlanform build(RiverNetwork rivers, Drainage drainage, LakeGraph lakes, PlanetGrid grid, long seed, double shiftLog10) {
        return new RiverPlanform(rivers, drainage, lakes, grid, seed, shiftLog10, null, FloodplainOptions.OFF);
    }

    /** {@code coarseHeight} is the planet's coarse cell height, to tell a lake cell that holds water from a flat the priority flood merely
     *  filled by a tenth of a metre (RR-3c); {@code null} counts every lake cell as wet. */
    public static RiverPlanform build(RiverNetwork rivers, Drainage drainage, LakeGraph lakes, PlanetGrid grid, long seed, double shiftLog10,
                                      java.util.function.IntToDoubleFunction coarseHeight) {
        return new RiverPlanform(rivers, drainage, lakes, grid, seed, shiftLog10, coarseHeight, FloodplainOptions.OFF);
    }

    /** RRF-0b: {@code options} switches the floodplain room (4.1: {@code F_fp}, {@code H_r}, the per-reach gate) and the plateau rim rule
     *  (4.4: PIN_PLATEAU only on the rim). {@link FloodplainOptions#OFF} reproduces the RR-3d planform bit for bit. */
    public static RiverPlanform build(RiverNetwork rivers, Drainage drainage, LakeGraph lakes, PlanetGrid grid, long seed, double shiftLog10,
                                      java.util.function.IntToDoubleFunction coarseHeight, FloodplainOptions options) {
        return new RiverPlanform(rivers, drainage, lakes, grid, seed, shiftLog10, coarseHeight, java.util.Objects.requireNonNull(options));
    }

    /** RR-3c: a fall pins the reach below it, whose valley the fall holds ({@code fallLink >= 0}), and the reach directly above it, ALONG the
     *  channel, not a 7 x 7 box of cells (that box only widens the column scan). The fall reach itself carries {@code PIN_FALL}, not this. */
    public static boolean nearFallAlongChannel(boolean isFallReach, int fallLink, boolean fallBelowThis) {
        return !isFallReach && (fallLink >= 0 || fallBelowThis);
    }

    /** RR-3c: a lake pins a reach whose coarse cell is under the lake surface, and the reach a wet lake drains by (its outlet); a cell the
     *  priority flood filled by a tenth of a metre or more but that stands at or over the surface holds no water. */
    public static boolean lakePins(boolean inLake, boolean wetCell, boolean outletOfWetLake) {
        return inLake && wetCell || outletOfWetLake;
    }

    private RiverPlanform(RiverNetwork rivers, Drainage dr, LakeGraph lakes, PlanetGrid grid, long seed, double shift,
                          java.util.function.IntToDoubleFunction coarseHeight, FloodplainOptions fp) {
        this(rivers, dr, lakes, grid, seed, shift, coarseHeight, fp, true);
    }

    private RiverPlanform(RiverNetwork rivers, Drainage dr, LakeGraph lakes, PlanetGrid grid, long seed, double shift,
                          java.util.function.IntToDoubleFunction coarseHeight, FloodplainOptions fp, boolean buildFrames) {
        long t0 = System.nanoTime();
        this.fp = fp;
        if (Math.abs(shift) > PatternClassifier.MAX_SHIFT_LOG10 + 1e-9) throw new IllegalArgumentException("anchor shift beyond a factor 3");
        this.grid = grid;
        this.seed = seed;
        this.shift = shift;
        int count = grid.count;
        PlanetConfig cfg = grid.config;
        double cellBlocks = cfg.cellWidth(), bar = HydraulicLaw.bar(cfg.riverDensity());

        // ---- active reaches, upstream links, stems -----------------------------------------------------------------------
        indexOf = new int[count];
        Arrays.fill(indexOf, -1);
        int n = 0;
        for (int i = 0; i < count; i++) if (rivers.contains(i)) indexOf[i] = n++;
        reachCount = n;
        cells = new int[n];
        for (int i = 0; i < count; i++) if (indexOf[i] >= 0) cells[indexOf[i]] = i;
        int[] up = new int[count];
        Arrays.fill(up, -1);
        for (int i = 0; i < count; i++) {
            int to = dr.downstream(i);
            if (to >= 0 && (up[to] < 0 || dr.accumulation(i) > dr.accumulation(up[to]))) up[to] = i;
        }
        stemOf = new int[n];
        posInStem = new int[n];
        Arrays.fill(stemOf, -1);
        int[] flat = new int[n];
        int[] starts = new int[n + 1];
        int ns = 0, fill = 0;
        for (int r = 0; r < n; r++) {
            int p = up[cells[r]];
            if (p >= 0 && indexOf[p] >= 0) continue; // not a head
            starts[ns] = fill;
            int cur = r;
            while (true) {
                stemOf[cur] = ns;
                posInStem[cur] = fill - starts[ns];
                flat[fill++] = cur;
                int to = dr.downstream(cells[cur]);
                if (to >= 0 && indexOf[to] >= 0 && up[to] == cells[cur]) cur = indexOf[to];
                else break;
            }
            ns++;
        }
        starts[ns] = fill;
        stemCount = ns;
        stemStart = Arrays.copyOf(starts, ns + 1);
        stemReaches = flat;

        // ---- inputs, raw scores, smoothing along the stem -----------------------------------------------------------------
        length = new float[n];
        slope = new float[n];
        braid = new float[n];
        anast = new float[n];
        alluvial = new float[n];
        double[] rawSlope = new double[n];
        for (int r = 0; r < n; r++) {
            int i = cells[r], to = dr.downstream(i);
            length[r] = (float) rivers.reachLength(i);
            rawSlope[r] = rivers.waterSlope(i, to);
            braid[r] = (float) rivers.braid(i);
            anast[r] = (float) rivers.anastomosis(i);
            alluvial[r] = (float) rivers.alluvial(i);
        }
        double[] sm = smoothAlongStems(rawSlope);
        PatternClassifier.Inputs[] in = new PatternClassifier.Inputs[n];
        double[] rawKt = new double[n], rawAn = new double[n], rawWd = new double[n];
        isl = new float[n];
        for (int r = 0; r < n; r++) {
            int i = cells[r];
            slope[r] = (float) Math.max(PatternClassifier.S_MIN, sm[r]);
            in[r] = new PatternClassifier.Inputs(slope[r], 2 * rivers.width(i), rivers.depthLimit(i), dr.accumulation(i), bar, braid[r], anast[r],
                    rivers.hardness(i), rivers.grain(i), rivers.moisture(i),
                    RiverMath.unit(seed, i, 0, 0x6D3E), RiverMath.unit(seed, i, 7, SALT_AN));
            var sc = PatternClassifier.classify(in[r], shift);
            rawKt[r] = sc.Kt();
            rawAn[r] = sc.an();
            rawWd[r] = sc.wd();
            isl[r] = (float) sc.isl();
        }
        double[] smKt = smoothAlongStems(rawKt), smAn = smoothAlongStems(rawAn), smWd = smoothAlongStems(rawWd);
        kt = new float[n];
        an = new float[n];
        wd = new float[n];
        for (int r = 0; r < n; r++) {
            kt[r] = (float) Math.max(1, smKt[r]);
            an[r] = (float) smAn[r];
            wd[r] = (float) smWd[r];
        }

        // ---- plateau carry (R171), pins -----------------------------------------------------------------------------------
        float[] carried = new float[n];
        long[] order = new long[n];
        for (int r = 0; r < n; r++) order[r] = ((long) (Integer.MAX_VALUE - dr.distanceToOutlet(cells[r])) << 32) | r;
        Arrays.sort(order);
        for (long key : order) {
            int r = (int) (key & 0xFFFFFFFFL), i = cells[r];
            carried[r] = Math.max(carried[r], (float) rivers.plateau(i));
            int to = dr.downstream(i);
            if (to >= 0 && indexOf[to] >= 0) carried[indexOf[to]] = Math.max(carried[indexOf[to]], (float) (carried[r] * CARRY_DECAY));
        }
        pins = new short[n];
        // the wetted width of a reach reads nothing of the pins: computed here so the plateau rim rule can read the bend length
        wWet = new float[n];
        for (int r = 0; r < n; r++) {
            int i = cells[r];
            double chW = rivers.width(i), ch = rivers.character(i), acc = dr.accumulation(i);
            double q = rivers.headStart(i) ? HydraulicLaw.headDischarge(.5, acc, HydraulicLaw.runoffShare(acc, bar)) : acc;
            wWet[r] = (float) (2 * chW * HydraulicLaw.widthFactor(q, chW, ch, bar));
        }
        stems = new StemParams[ns];
        stemEndKind = new StemParams.EndKind[ns];
        stemTrunk = new int[ns];
        stemRank = new int[ns];
        stemLength = new double[ns];
        stemS = new double[n];
        for (int s = 0; s < ns; s++) {
            double acc = 0;
            for (int p = stemStart[s]; p < stemStart[s + 1]; p++) {
                int r = stemReaches[p];
                stemS[r] = acc;
                acc += length[r];
            }
            stemLength[s] = acc;
            int last = cells[stemReaches[stemStart[s + 1] - 1]], to = dr.downstream(last);
            StemParams.EndKind kind;
            stemTrunk[s] = -1;
            if (to >= 0 && indexOf[to] >= 0) {
                kind = StemParams.EndKind.CONFLUENCE;
                stemTrunk[s] = stemOf[indexOf[to]];
            } else if (to >= 0 && dr.downstream(to) < 0) kind = StemParams.EndKind.MARINE;
            else if (to < 0) kind = dr.closed(last) ? StemParams.EndKind.SINK : StemParams.EndKind.EDGE;
            else kind = StemParams.EndKind.SINK;
            stemEndKind[s] = kind;
            int[] ids = new int[stemStart[s + 1] - stemStart[s]];
            for (int p = stemStart[s]; p < stemStart[s + 1]; p++) ids[p - stemStart[s]] = cells[stemReaches[p]];
            stems[s] = StemParams.of(s, RiverMath.mix(seed ^ RiverMath.mix(ids[0] + 0x5EEDL * SALT_STEM)), ids, kind);
        }
        // rank: 0 for a stem that does not end at another stem, else the trunk's rank + 1
        Arrays.fill(stemRank, -1);
        int[] chain = new int[ns + 1];
        for (int s = 0; s < ns; s++) {
            int cur = s, depth = 0;
            while (stemRank[cur] < 0 && stemTrunk[cur] >= 0 && depth < ns) {
                chain[depth++] = cur;
                cur = stemTrunk[cur];
            }
            int rank = stemRank[cur] >= 0 ? stemRank[cur] : 0;
            stemRank[cur] = rank;
            while (depth > 0) stemRank[chain[--depth]] = ++rank;
        }
        boolean[] outletOfWetLake = new boolean[count];
        for (var lake : lakes.lakes()) if (lake.area() > 0 && lake.outlet() >= 0) outletOfWetLake[lake.outlet()] = true;
        for (int r = 0; r < n; r++) {
            int i = cells[r], to = dr.downstream(i);
            int pn = 0;
            if (rivers.waterfall(i) != null) pn |= ReachParams.PIN_FALL;
            boolean fallBelow = to >= 0 && indexOf[to] >= 0 && rivers.waterfall(to) != null;
            if (nearFallAlongChannel(rivers.waterfall(i) != null, rivers.fallLink(i), fallBelow)) pn |= ReachParams.PIN_NEAR_FALL;
            int lakeId = lakes.lake(i);
            boolean wetCell = lakeId >= 0 && (coarseHeight == null || coarseHeight.applyAsDouble(i) < lakes.lakes().get(lakeId).level());
            if (lakePins(lakeId >= 0, wetCell, outletOfWetLake[i])) pn |= ReachParams.PIN_LAKE;
            double wind = Math.max(rivers.plateau(i), carried[r]);
            double a = cellBlocks * RiverNetwork.MEANDER_CAP * PLATEAU_SWING * wind * RiverMath.smooth((dr.accumulation(i) - 1.5) / 6);
            if (a >= PLATEAU_MIN_AMPLITUDE && (!fp.plateauRim() || rimReach(rivers, dr, r, i))) pn |= ReachParams.PIN_PLATEAU;
            if (to >= 0 && grid.face(to) != grid.face(i)) pn |= ReachParams.PIN_FACE_EDGE;
            if (posInStem[r] == 0) pn |= ReachParams.PIN_STEM_HEAD;
            if (rivers.rapid(i) != null) pn |= ReachParams.PIN_RAPID;
            int s = stemOf[r];
            boolean lastInStem = stemReaches[stemStart[s + 1] - 1] == r;
            if (lastInStem && (stemEndKind[s] == StemParams.EndKind.MARINE || stemEndKind[s] == StemParams.EndKind.SINK)) pn |= ReachParams.PIN_TERMINAL;
            // a tributary enters the node at the end of the reach that feeds `to` and at the start of `to`
            if (lastInStem && stemEndKind[s] == StemParams.EndKind.CONFLUENCE) pn |= ReachParams.PIN_TRIBUTARY;
            pins[r] = (short) pn;
        }
        for (int s = 0; s < ns; s++) {
            if (stemTrunk[s] < 0) continue;
            int node = dr.downstream(cells[stemReaches[stemStart[s + 1] - 1]]);
            pins[indexOf[node]] |= ReachParams.PIN_TRIBUTARY;
            if (up[node] >= 0 && indexOf[up[node]] >= 0) pins[indexOf[up[node]]] |= ReachParams.PIN_TRIBUTARY;
        }

        // ---- width, labels, belt, intent ----------------------------------------------------------------------------------
        belt = new float[n];
        room = new float[n];
        open = new float[n];
        floorHalf = new float[n];
        gRoom = new float[n];
        riseH = new float[n];
        label = new byte[n];
        intent = new byte[n];
        double edgeCells = grid.n;
        for (int r = 0; r < n; r++) {
            int i = cells[r];
            double chW = rivers.width(i), ch = rivers.character(i), acc = dr.accumulation(i);
            double q = rivers.headStart(i) ? HydraulicLaw.headDischarge(.5, acc, HydraulicLaw.runoffShare(acc, bar)) : acc;
            double wet = 2 * chW * HydraulicLaw.widthFactor(q, chW, ch, bar);
            boolean whole = MeanderLaw.pinned(pins[r]);
            Label lb = whole ? Label.STRAIGHT : PatternClassifier.label(in[r], kt[r], an[r], wd[r], isl[r]);
            label[r] = (byte) lb.ordinal();
            double effHalf = rivers.effectiveWidth(i, chW);
            double floor = (rivers.floorRatio(i, .5) + 1) * effHalf;
            double relief = rivers.relief(i);
            double cap = MeanderLaw.classCapFactor(lb, kt[r]) * wet;
            double edge = Double.POSITIVE_INFINITY;
            if (cfg.topology() != PlanetConfig.Topology.WRAPPED) {
                var pt = rivers.point(i, .5);
                double gx = pt.x() + .5, gz = pt.z() + .5;
                edge = Math.min(Math.min(gx, edgeCells - gx), Math.min(gz, edgeCells - gz)) * cellBlocks;
            }
            double edgeClamp = MeanderLaw.edgeClamp(edge, effHalf);
            double op = MeanderLaw.open(relief), floorUsed = floor, g = 0, rise = MeanderLaw.FLOOD_RISE;
            if (fp.floodplainRoom()) {
                // 4.1: the planning floor F_fp and the allowance H_r in the openness; both only ever larger than today's
                boolean pre = kt[r] >= MeanderLaw.K_MIN && wet >= MeanderLaw.W_THREAD && !whole && !lb.bedForm();
                double c = Math.max(rivers.canyon(i, .5), rivers.slot(i, .5));
                g = FloodplainLaw.gRoom(pre, alluvial[r], slope[r], wet, c, rivers.entrenchment(i));
                rise = FloodplainLaw.rise(g, fp.hExtra());
                double demand = FloodplainLaw.beltDemand(cap, edgeClamp, cellBlocks);
                floorUsed = FloodplainLaw.floodplainFloor(floor, g, FloodplainLaw.demandFloor(effHalf, demand, cellBlocks),
                        FloodplainLaw.maxFloor(effHalf, wet, cellBlocks));
                op = FloodplainLaw.openFraction(relief, rise);
            }
            floorHalf[r] = (float) floorUsed;
            open[r] = (float) op;
            gRoom[r] = (float) g;
            riseH[r] = (float) rise;
            double rm = MeanderLaw.room(floorUsed, effHalf, op, cap);
            room[r] = (float) rm;
            double b = MeanderLaw.belt(cap, rm, edgeClamp, cellBlocks);
            belt[r] = (float) b;
            intent[r] = (byte) (MeanderLaw.intent(kt[r], wet, b, whole) ? 1 : 0);
        }

        // ---- stems, stations and Theta -------------------------------------------------------------------------------------
        if (!buildFrames) {
            // This private instance is reachable only through Stations. Keep the full
            // builders eager and never publish this plan as a complete geometry.
            theta = ellStart = omegaStart = eStart = new float[0];
            buildNanos = System.nanoTime() - t0;
            return;
        }
        theta = new float[n * STATIONS];
        ellStart = new float[n];
        omegaStart = new float[n];
        eStart = new float[n];
        for (int s = 0; s < ns; s++) {
            int p0 = stemStart[s], p1 = stemStart[s + 1];
            var sp = stems[s];
            double th = 0;
            double prevEll = 0;
            for (int p = p0; p < p1; p++) {
                int r = stemReaches[p];
                for (int k = 0; k < STATIONS; k++) {
                    double u = k / (double) (STATIONS - 1), st = stemS[r] + u * length[r];
                    double kk = blend(kt, p0, p1, p, u), ww = blend(wWet, p0, p1, p, u);
                    double ell = ellAt(st, kk, ww, sp);
                    if (p == p0 && k == 0) th = 0;
                    else if (k == 0) th = theta[stemReaches[p - 1] * STATIONS + STATIONS - 1];
                    else th += MeanderLaw.thetaStep(length[r] / (STATIONS - 1), prevEll, ell);
                    theta[r * STATIONS + k] = (float) th;
                    prevEll = ell;
                    if (k == 0) {
                        ellStart[r] = (float) ell;
                    }
                }
                boolean whole = MeanderLaw.pinned(pins[r]);
                double base = MeanderLaw.baseAngle(kt[r], wWet[r]);
                omegaStart[r] = (float) (intent[r] == 0 ? 0 : MeanderLaw.realisedAngle(base, belt[r], ellStart[r], wWet[r]));
                eStart[r] = (float) (whole || intent[r] == 0 || (pins[r] & ReachParams.PIN_STEM_HEAD) != 0 ? 0 : 1);
            }
        }
        // ---- joins, arms ----------------------------------------------------------------------------------------------------
        for (int s = 0; s < ns; s++) {
            if (stemTrunk[s] < 0) continue;
            int node = dr.downstream(cells[stemReaches[stemStart[s + 1] - 1]]), r = indexOf[node];
            joins.add(new Join(s, stemTrunk[s], node, stemS[r], ellStart[r], intent[r] != 0));
        }
        for (int s = 0; s < ns; s++) buildArms(s);
        buildNanos = System.nanoTime() - t0;
    }

    private final StemParams.EndKind[] stemEndKind;

    /** {@code ell(s)} of a reach of sinuosity {@code k} and wetted width {@code w}. A straight reach has {@code ell0 = 0}, for which
     *  {@code MeanderLaw.ell} divides by zero (NaN); its half wavelength is the floor {@link MeanderLaw#ELL_MIN}. */
    private static double ellAt(double st, double k, double w, StemParams sp) {
        double e0 = MeanderLaw.ell0(k, w, sp.rhoUnit());
        return e0 < 1e-6 ? MeanderLaw.ELL_MIN : MeanderLaw.ell(st, e0, sp.phi3(), sp.phi4());
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    /**
     * RRF design 4.4: whether reach {@code r} (cell {@code i}) is on the plateau RIM, the only place PIN_PLATEAU stays under
     * {@link FloodplainOptions#plateauRim}: the lip and over it ({@code gradient >= .0075}), the gorge ({@code entrenchment >= .3} or
     * {@code max(canyon, slot) >= .3}) and the approach ({@code entrenchment >= .05} with the lip within {@code rimApproachEll} bend
     * lengths downstream; {@code +infinity} is the legacy 8-reach approach). The lip is read down the channel
     * ({@link Drainage#downstream}, {@link RiverNetwork#reachLength}), at most {@link FloodplainLaw#RIM_LOOK} reaches.
     */
    private boolean rimReach(RiverNetwork rivers, Drainage dr, int r, int i) {
        double gradient = rivers.gradient(i), entrench = rivers.entrenchment(i);
        double canyon = Math.max(rivers.canyon(i, .5), rivers.slot(i, .5));
        if (gradient >= FloodplainLaw.RIM_GRADIENT || entrench >= FloodplainLaw.RIM_GORGE || canyon >= FloodplainLaw.RIM_GORGE) return true;
        if (entrench < FloodplainLaw.RIM_ENTRENCH) return false;
        if (Double.isInfinite(fp.rimApproachEll())) return true;
        double[] len = new double[FloodplainLaw.RIM_LOOK], grad = new double[FloodplainLaw.RIM_LOOK];
        int k = 0;
        for (int to = dr.downstream(i); k < FloodplainLaw.RIM_LOOK && to >= 0 && indexOf[to] >= 0; to = dr.downstream(to), k++) {
            len[k] = rivers.reachLength(to);
            grad[k] = rivers.gradient(to);
        }
        double lip = FloodplainLaw.lip(Arrays.copyOf(len, k), Arrays.copyOf(grad, k));
        int s = stemOf[r], p0 = stemStart[s], p1 = stemStart[s + 1], p = p0 + posInStem[r];
        double ell = ellAt(stemS[r], blend(kt, p0, p1, p, 0), blend(wWet, p0, p1, p, 0), stems[s]);
        return FloodplainLaw.plateauRim(gradient, entrench, canyon, lip, ell, fp.rimApproachEll());
    }

    private double[] smoothAlongStems(double[] v) {
        double[] out = new double[v.length];
        for (int s = 0; s < stemStart.length - 1; s++) {
            int p0 = stemStart[s], p1 = stemStart[s + 1];
            for (int p = p0; p < p1; p++) {
                double sum = 0, w = 0;
                for (int d = -2; d <= 2; d++) {
                    int q = p + d;
                    if (q < p0 || q >= p1) continue;
                    double kw = KERNEL[d + 2];
                    sum += kw * v[stemReaches[q]];
                    w += kw;
                }
                out[stemReaches[p]] = sum / w;
            }
        }
        return out;
    }

    /** A per-reach value read as the value at the reach MIDPOINT and interpolated linearly to the neighbouring midpoints, so nothing
     *  steps at a node; {@code u} in [0, 1] along the reach at flat stem position {@code p}. */
    private double blend(float[] v, int p0, int p1, int p, double u) {
        double mid = v[stemReaches[p]];
        if (u < .5) {
            if (p == p0) return mid;
            return RiverMath.lerp(v[stemReaches[p - 1]], mid, .5 + u);
        }
        if (p == p1 - 1) return mid;
        return RiverMath.lerp(mid, v[stemReaches[p + 1]], u - .5);
    }

    private double stationOfTheta(int s, double th) {
        int p0 = stemStart[s], p1 = stemStart[s + 1];
        int lo = p0, hi = p1 - 1;
        while (lo < hi) { // the last reach whose end Theta is below th
            int mid = (lo + hi) >>> 1;
            if (theta[stemReaches[mid] * STATIONS + STATIONS - 1] < th) lo = mid + 1;
            else hi = mid;
        }
        int r = stemReaches[lo];
        int a = 0, b = STATIONS - 1;
        while (a + 1 < b) {
            int m = (a + b) >>> 1;
            if (theta[r * STATIONS + m] <= th) a = m;
            else b = m;
        }
        double ta = theta[r * STATIONS + a], tb = theta[r * STATIONS + b];
        double f = tb > ta ? RiverMath.clamp((th - ta) / (tb - ta), 0, 1) : 0;
        return stemS[r] + (RiverMath.lerp(a, b, f) / (STATIONS - 1)) * length[r];
    }

    private int reachAtStation(int s, double st) {
        int p0 = stemStart[s], p1 = stemStart[s + 1];
        int lo = p0, hi = p1 - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (stemS[stemReaches[mid]] <= st) lo = mid;
            else hi = mid - 1;
        }
        return stemReaches[lo];
    }

    private double gauss(long ss, long j, int salt) {
        double u1 = Math.max(1e-12, RiverMath.unit(ss, j, 1, salt)), u2 = RiverMath.unit(ss, j, 2, salt);
        return StrictMath.sqrt(-2 * StrictMath.log(u1)) * StrictMath.cos(2 * StrictMath.PI * u2);
    }

    private void buildArms(int s) {
        var sp = stems[s];
        int p1 = stemStart[s + 1];
        double thMax = theta[stemReaches[p1 - 1] * STATIONS + STATIONS - 1];
        long ss = sp.seed();
        double lastEnd = -1;
        int offset = (int) (RiverMath.unit(ss, 0, 1, SALT_ARM_SLOT) * 1024);
        for (long j = 0; j + 1 <= thMax; j++) {
            double th = Math.max(0, MeanderLaw.boundaryTheta(ss, j));
            if (th >= thMax) break;
            double sj = stationOfTheta(s, th);
            int r = reachAtStation(s, sj);
            Label lb = Label.values()[label[r]];
            boolean wander = !lb.armed() && lb == Label.WANDERING && wd[r] >= .3;
            if (!lb.armed() && !wander) continue;
            double w = wWet[r];
            double ell = ellAt(sj, kt[r], w, sp);
            double spacing = lb == Label.ANABRANCHING ? RiverMath.lerp(40, 15, RiverMath.smooth((an[r] - .3) / .5)) * w
                    : lb == Label.ANASTOMOSED ? RiverMath.lerp(40, 15, RiverMath.smooth((anast[r] - .3) / .5)) * w : 30 * w;
            int ne = (int) Math.max(1, Math.round(spacing / (2 * ell)));
            if ((j + offset) % ne != 0) continue;
            if (RiverMath.unit(ss, j, 0, SALT_ARM) >= .7) continue;
            if (lb != Label.ANASTOMOSED && sj < lastEnd) continue;
            int narms = lb == Label.ANASTOMOSED ? 2 + (RiverMath.unit(ss, j, 3, SALT_ARM_N) < .5 ? 1 : 0) : 1;
            int side0 = RiverMath.unit(ss, j, 4, SALT_ARM_SIDE) < .5 ? -1 : 1;
            double omega = MeanderLaw.baseAngle(kt[r], w);
            double start = sj;
            for (int k = 0; k < narms; k++) {
                double lenW;
                if (lb == Label.ANABRANCHING) lenW = RiverMath.clamp(12 * StrictMath.exp(.5 * gauss(ss, j, SALT_ARM_G)), 6, 40);
                else if (lb == Label.ANASTOMOSED) lenW = 15 * StrictMath.exp(StrictMath.log(60. / 15) * RiverMath.unit(ss, j * 8 + k, 5, SALT_ARM_LEN));
                else lenW = 6 + 6 * RiverMath.unit(ss, j, 5, SALT_ARM_LEN);
                double len = lenW * w, s0 = start, s1 = Math.min(stemLength[s], s0 + len);
                if (s1 - s0 < 4 * w) break;
                double f = lb == Label.ANASTOMOSED ? .15 + .15 * RiverMath.unit(ss, j * 8 + k, 6, SALT_ARM_F)
                        : .25 + .15 * RiverMath.unit(ss, j, 6, SALT_ARM_F);
                double hm = .5 * w, ht = hm * StrictMath.sqrt(f);
                double dmax = Math.max(.15 * (s1 - s0), MeanderLaw.h(omega) * ell + hm + ht + 4 + w);
                dmax = Math.min(dmax, Math.min(room[r], MeanderLaw.CLASS_CAP_ARMED * w));
                int side = lb == Label.ANASTOMOSED ? (k % 2 == 0 ? side0 : -side0) : side0;
                arms.add(new Arm(s, s0, s1, side, (float) f, (float) Math.max(0, dmax), k + 1, lb));
                lastEnd = Math.max(lastEnd, s1);
                start = s0 + .35 * (s1 - s0);
            }
        }
    }

    // ---- accessors ------------------------------------------------------------------------------------------------------

    public int reachCount() { return reachCount; }
    public int stemCount() { return stemCount; }
    public int cell(int r) { return cells[r]; }
    /** The compact index of a cell's reach, or -1 if the cell carries no reach. */
    public int index(int cell) { return indexOf[cell]; }
    public boolean has(int cell) { return indexOf[cell] >= 0; }
    public Label label(int cell) { return Label.values()[label[indexOf[cell]]]; }
    public double kt(int cell) { return kt[indexOf[cell]]; }
    public double slope(int cell) { return slope[indexOf[cell]]; }
    public double alluvial(int cell) { return alluvial[indexOf[cell]]; }
    public double reachLength(int cell) { return length[indexOf[cell]]; }
    public int stemOf(int cell) { return stemOf[indexOf[cell]]; }
    public double stationOf(int cell) { return stemS[indexOf[cell]]; }
    public int rank(int stem) { return stemRank[stem]; }
    public int trunkOf(int stem) { return stemTrunk[stem]; }
    public double stemLength(int stem) { return stemLength[stem]; }
    public StemParams stem(int stem) { return stems[stem]; }
    public List<Arm> arms() { return List.copyOf(arms); }
    public List<Join> joins() { return List.copyOf(joins); }
    public float[] thetaTable(int cell) { return Arrays.copyOfRange(theta, indexOf[cell] * STATIONS, (indexOf[cell] + 1) * STATIONS); }
    public double ellStart(int cell) { return ellStart[indexOf[cell]]; }
    public double omegaStart(int cell) { return omegaStart[indexOf[cell]]; }
    public double eStart(int cell) { return eStart[indexOf[cell]]; }
    public double shiftLog10() { return shift; }
    /** The first (head) cell of a stem, the third argument of the stem seed. */
    public int headCell(int stem) { return cells[stemReaches[stemStart[stem]]]; }
    /** The reach cells of a stem in downstream order. */
    public int[] reachCells(int stem) { return stems[stem].reaches(); }

    /** The floodplain switches and knobs this planform was built with. */
    public FloodplainOptions floodplainOptions() { return fp; }
    /** RRF 4.1: the planning gate {@code g_room} of a reach in [0, 1] (0 unless {@code floodplainRoom}). */
    public double gate(int cell) { return gRoom[indexOf[cell]]; }
    /** RRF 3.2: the gate after the belt test, {@code g_r = g_room [intent_r]}. */
    public double reachGate(int cell) { int r = indexOf[cell]; return intent[r] != 0 ? gRoom[r] : 0; }
    /** RRF 4.1: the planning allowance {@code H_r = 6 + hExtra g_room} in metres, 6 (today's {@code FLOOD_RISE}) unless {@code floodplainRoom}. */
    public double rise(int cell) { return riseH[indexOf[cell]]; }
    /** RRF 4.1: the planning floor half width {@code F_fp = max(F_old, g_room min(F_dem, F_MAX))} in blocks; {@code F_old} unless {@code floodplainRoom}. */
    public double floodplainFloor(int cell) { return floorHalf[indexOf[cell]]; }

    public ReachParams reach(int cell) {
        int r = indexOf[cell];
        return new ReachParams(cell, kt[r], an[r], wd[r], isl[r], Label.values()[label[r]], wWet[r], belt[r], intent[r] != 0, pins[r], room[r], open[r],
                floorHalf[r]);
    }

    // ---- reports --------------------------------------------------------------------------------------------------------

    /** Share of total reach length by label; {@code alluvialOnly} restricts to reaches with {@code alluvial >= ALLUVIAL_MIN}. Index = ordinal. */
    public double[] labelShares(boolean alluvialOnly) {
        double[] sum = new double[Label.values().length];
        double total = 0;
        for (int r = 0; r < reachCount; r++) {
            if (alluvialOnly && alluvial[r] < ALLUVIAL_MIN) continue;
            sum[label[r]] += length[r];
            total += length[r];
        }
        if (total > 0) for (int k = 0; k < sum.length; k++) sum[k] /= total;
        return sum;
    }

    public int[] labelCounts() {
        int[] c = new int[Label.values().length];
        for (int r = 0; r < reachCount; r++) c[label[r]]++;
        return c;
    }

    /** Length share of alluvial reaches per slope bin ({@link #SLOPE_EDGES}); the total alluvial length in blocks is the last entry. */
    public double[] slopeHistogram() {
        double[] h = new double[SLOPE_EDGES.length + 1];
        double total = 0;
        for (int r = 0; r < reachCount; r++) {
            if (alluvial[r] < ALLUVIAL_MIN) continue;
            int b = 0;
            while (b + 1 < SLOPE_EDGES.length && slope[r] >= SLOPE_EDGES[b + 1]) b++;
            h[b] += length[r];
            total += length[r];
        }
        if (total > 0) for (int k = 0; k < SLOPE_EDGES.length; k++) h[k] /= total;
        h[SLOPE_EDGES.length] = total;
        return h;
    }

    /** Reaches per pin bit: {@code [bit][0]} carry the pin, {@code [bit][1]} carry ONLY that pin among the whole-reach pins. Bits in order
     *  fall, near fall, lake, plateau, face edge, head, rapid, terminal, tributary. */
    public int[][] pinCensus() {
        int[][] c = new int[9][2];
        for (int r = 0; r < reachCount; r++)
            for (int b = 0; b < 9; b++) {
                int bit = 1 << b;
                if ((pins[r] & bit) == 0) continue;
                c[b][0]++;
                if (b < 5 && (pins[r] & ReachParams.PIN_WHOLE) == bit) c[b][1]++;
            }
        return c;
    }

    /** Planned wetted-width and sinuosity extremes are in {@link #reach}; this is the planned count of reaches with the whole-reach pins. */
    public int pinnedReaches() {
        int c = 0;
        for (int r = 0; r < reachCount; r++) if (MeanderLaw.pinned(pins[r])) c++;
        return c;
    }

    /**
     * The confluence statistics of the RR-12 go/no-go. {@code ellFactor} is the half window in units of the trunk's half wavelength
     * {@code ell} at the node: 2 is one full bend length {@code L = 2 ell} on each side of the node (the conservative reading, the
     * primary figure), 1 is {@code ell} on each side (the wording of 4.7). RR-13a1 pins the trunk over that window until RR-14 lands.
     * {@code pinnedShare} is the pinned length over the length of reaches that carry bends (intent); {@code pinnedShareOfAll} is the
     * pinned length over every reach. {@code joinsPerBendLength} is the confluences on bend-carrying trunk reaches per bend length of
     * bend-carrying river (length over {@code 2 ell}).
     */
    public JoinStats joinStats(double ellFactor) {
        double intentLen = 0, bendLengths = 0, allLen = 0;
        for (int r = 0; r < reachCount; r++) {
            allLen += length[r];
            if (intent[r] == 0) continue;
            intentLen += length[r];
            bendLengths += length[r] / (2 * Math.max(MeanderLaw.ELL_MIN, ellStart[r]));
        }
        int onIntent = 0;
        List<List<double[]>> windows = new ArrayList<>(stemCount);
        for (int s = 0; s < stemCount; s++) windows.add(null);
        for (var j : joins) {
            if (j.intent()) onIntent++;
            var list = windows.get(j.trunk());
            if (list == null) windows.set(j.trunk(), list = new ArrayList<>());
            double h = ellFactor * Math.max(MeanderLaw.ELL_MIN, j.ell());
            list.add(new double[] {j.station() - h, j.station() + h});
        }
        double pinnedIntent = 0, pinnedAll = 0;
        for (int s = 0; s < stemCount; s++) {
            var list = windows.get(s);
            if (list == null) continue;
            list.sort((a, b) -> Double.compare(a[0], b[0]));
            List<double[]> merged = new ArrayList<>();
            for (var w : list) {
                if (!merged.isEmpty() && w[0] <= merged.getLast()[1]) merged.getLast()[1] = Math.max(merged.getLast()[1], w[1]);
                else merged.add(new double[] {w[0], w[1]});
            }
            for (int p = stemStart[s]; p < stemStart[s + 1]; p++) {
                int r = stemReaches[p];
                double a = stemS[r], b = a + length[r];
                for (var w : merged) {
                    double ov = Math.min(b, w[1]) - Math.max(a, w[0]);
                    if (ov <= 0) continue;
                    pinnedAll += ov;
                    if (intent[r] != 0) pinnedIntent += ov;
                }
            }
        }
        return new JoinStats(joins.size(), onIntent, intentLen, bendLengths, bendLengths > 0 ? onIntent / bendLengths : 0, pinnedIntent,
                intentLen > 0 ? pinnedIntent / intentLen : 0, allLen > 0 ? pinnedAll / allLen : 0);
    }

    /** A hash of every parameter, the stem draws and the arms: equal across two builds of the same planet. */
    public long hash() {
        long h = RiverMath.mix(reachCount * 31L + stemCount);
        for (int r = 0; r < reachCount; r++) {
            h = RiverMath.mix(h ^ cells[r]);
            h = RiverMath.mix(h ^ Float.floatToIntBits(kt[r]) ^ ((long) Float.floatToIntBits(an[r]) << 21) ^ ((long) Float.floatToIntBits(wd[r]) << 42));
            h = RiverMath.mix(h ^ Float.floatToIntBits(wWet[r]) ^ ((long) Float.floatToIntBits(belt[r]) << 32));
            h = RiverMath.mix(h ^ label[r] ^ ((long) intent[r] << 8) ^ ((long) pins[r] << 16) ^ ((long) Float.floatToIntBits(room[r]) << 32));
            h = RiverMath.mix(h ^ Float.floatToIntBits(omegaStart[r]) ^ ((long) Float.floatToIntBits(ellStart[r]) << 32));
            h = RiverMath.mix(h ^ Float.floatToIntBits(theta[r * STATIONS + STATIONS - 1]) ^ stemOf[r]);
        }
        for (int s = 0; s < stemCount; s++) {
            var sp = stems[s];
            h = RiverMath.mix(h ^ sp.seed() ^ Float.floatToIntBits(sp.Js()) ^ ((long) Float.floatToIntBits(sp.phi1()) << 32) ^ stemRank[s]);
        }
        // the look knobs and the new per-reach arrays enter the hash only when their switch is on: OFF hashes as RR-3d did
        if (fp.floodplainRoom()) {
            h = RiverMath.mix(h ^ Double.doubleToLongBits(fp.hExtra()) ^ (Double.doubleToLongBits(fp.bluff()) << 1) ^ (Double.doubleToLongBits(fp.leveeCap()) << 2));
            for (int r = 0; r < reachCount; r++) h = RiverMath.mix(h ^ Float.floatToIntBits(gRoom[r]) ^ ((long) Float.floatToIntBits(riseH[r]) << 32) ^ ((long) Float.floatToIntBits(floorHalf[r]) << 16));
        }
        if (fp.plateauRim()) h = RiverMath.mix(h ^ Double.doubleToLongBits(fp.rimApproachEll()) ^ 0x7121L);
        for (var a : arms) h = RiverMath.mix(h ^ a.stem() ^ Double.doubleToLongBits(a.s0()) ^ Double.doubleToLongBits(a.s1()) ^ a.slot() ^ Float.floatToIntBits(a.f()));
        return h;
    }
}
