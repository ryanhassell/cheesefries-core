package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetModel;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/**
 * The precipitation ledger: the one rain authority of the atmosphere (ATMOSPHERE-DESIGN 2.9, 2.10, 5.1, task T16).
 *
 * <p><b>Deposition (2.9).</b> Each step, {@link #deposit} places the step's ground precipitation on the model grid:
 * <ul>
 *   <li>stratiform and drizzle depths of each atmos cell are spread over the model cells whose centres lie within one
 *   atmos cell width {@code Δ} of its centre, with weights {@code tent(i, m)·s_m} normalised per atmos cell (a BOUNDED
 *   map normalises over the model cells that exist, so nothing leaves it; WRAPPED wraps);</li>
 *   <li>each convective stamp is spread over the model cells under its {@link CellShape} footprint, centred on the rain
 *   shaft {@link CellShape#shaftOffset} behind the updraft, with weights {@code S(ρ)·s_m·A_m} normalised; when no model
 *   centre lies under the footprint (VERY_LARGE model cells are 1,024 blocks) the nearest model cell takes it all. On a
 *   BOUNDED map the part of a halo cell's footprint that lies off the map leaves the planet ({@link PrecipStep#offMapVolume},
 *   a boundary outflow), so no rain is piled onto the edge.</li>
 * </ul>
 * The shape and {@code s_m} only place water; they never invent or lose it.
 *
 * <p><b>Phase.</b> Per model cell from the bilinear (tent) {@code Ts}, {@code Ta} and {@code h̄} at its centre and its own
 * surface height (at least sea level at both scales): {@code Tcol = Ts + Γ·(h̄ − h_m)}, {@code fr = smooth((Tcol + 2)/4)}; freezing rain
 * rain stays liquid unless it refreezes into ice pellets before landing.
 *
 * <p><b>Controller scaling (2.9, 2.10).</b> Everything above is the raw deposit {@code raw_m}. The ledger receives
 * {@code delivered_m = K_m·raw_m} with {@code K_m = exp(tent-weighted lnK)} at the model cell's centre, the same bilinear
 * hat as {@code s_m}, so {@code K} has no seams. Liquid and solid are scaled alike. The difference
 * {@code (K_m − 1)·raw_m·A_m} is the controller source of the water budget ({@link PrecipStep#controllerSource}); the
 * delivered area means per atmos cell go to {@link ClimateController#afterDeposit}. This class and
 * {@link ClimateController} are the only readers of {@code lnK}.
 *
 * <p><b>Slices (5.1).</b> Delivered deposits and the step's atmos-cell means go into the {@link LedgerSliceStore} this
 * ledger owns. The open slice's edge {@code E} is the next 1,200-tick boundary after its start; once a fast step (span
 * 400) has run in the open slice, it is a coarse slice and {@code E} is the next day boundary, after which slices are
 * 1,200 ticks again. Every step sequence keeps the slices closing:
 * <ul>
 *   <li>a step ending on {@code E} closes the slice there;</li>
 *   <li>a step that straddles {@code E} (a fast step not on a multiple of 400) is split linearly at {@code E}: the
 *   fraction {@code (E − start)/span} of each delivered liquid and solid, and those ticks of the means, go to the
 *   slice that closes at {@code E}, the rest to the new open slice (the ring keeps the whole step);</li>
 *   <li>a step that starts on or after {@code E} (a forward gap) first closes the open slice at {@code E}; if it starts
 *   past the next edge too, the empty open slice moves forward to the 1,200-tick boundary at or before the step and the
 *   gap is counted ({@link Counters#skippedGaps}; those ticks belong to no slice);</li>
 *   <li>a step that reaches back before the open slice books its whole deposit in the open slice (counted as a
 *   discontinuity).</li>
 * </ul>
 * Negative ticks (the 8-day spin-up before {@code t0}, 3.5) are recorded like any other: slices and days align with
 * {@code floorDiv} and {@code floorMod}, so a spin-up from {@code −8} days closes coarse day slices ending at
 * {@code −7} days, ..., 0. The sum of all closed slices and the open slice is the sum of the step deliveries.
 *
 * <p><b>Watched ring (5.1).</b> {@link #watch} registers model cells (at most {@link #MAX_WATCHED}); for those the
 * per-step delivered liquid and solid ({@code float32}) and the convective and drizzle shares (u8) of the last
 * {@link #RING_STEPS} steps are kept. {@link #interval} uses the ring for timing (linear inside a step) and the slice, or the
 * open slice's accumulator, for the mass, so the intervals of a slice always add up to it. Outside the ring an interval
 * is the slice's share spread uniformly.
 *
 * <p>Pure: imports only {@code java.*} and the planet package; {@link StrictMath} for every transcendental call.
 * Nothing throws on a numeric value: non-finite or out-of-range inputs are clamped, skipped or booked and counted. Array
 * sizes that disagree with the grid are a caller bug and are refused with an {@link IllegalArgumentException}. Not
 * thread-safe: the atmosphere worker owns the ledger.
 */
public final class PrecipitationLedger {
    /** Lapse to a column, °C per block: {@code PlanetModel.LAPSE_PER_METRE × 20 = 0.09} (1.1). */
    public static final double LAPSE_C_PER_BLOCK = PlanetModel.LAPSE_PER_METRE * 20.0;
    /** Steps the watched ring keeps (5.1: 64 steps, 6,400 ticks of normal stepping). */
    public static final int RING_STEPS = 64;
    /** Most model cells that can be watched at once (5.1). */
    public static final int MAX_WATCHED = 16_384;
    /** Freezing rain needs {@code Ta + FZ_OFFSET > FZ_WARM} aloft (2.6: {@code Ta + 13 > 1}). */
    static final double FZ_OFFSET = 13.0, FZ_WARM = 1.0;
    /** Largest stamp radius the ledger places, blocks (design cells are 500 to 2,000); larger radii are clamped and counted. */
    static final double MAX_STAMP_RADIUS = 8_000.0;
    /** Reach of the {@link CellShape} footprint as a multiple of {@code r}: the along stretch times the largest lobe scale. */
    static final double FOOTPRINT_REACH = CellShape.ALONG_STRETCH
            * (1.0 + CellShape.LOBE3_AMPLITUDE + CellShape.LOBE5_AMPLITUDE) * CellShape.EDGE_RHO;
    /** Normal and fast step spans (2.12). */
    static final int NORMAL_SPAN = AtmosState.STEP_TICKS, FAST_SPAN = 4 * AtmosState.STEP_TICKS;

    private static final int MAGIC = 0x504C4731;   // "PLG1"
    private static final int VERSION = 1;
    /** Counters written by {@link #encode}. */
    private static final int COUNTERS = 12;

    /** One recorded ring step of a watched model cell (shares in [0, 1], quantised to 1/255). */
    public record WatchedStep(long startTick, long endTick, float liquid, float solid, double convectiveShare,
                              double drizzleShare) {}

    /** What the ledger refused, clamped or approximated; the soak reports them. */
    public record Counters(long steps, long discontinuities, long rejectedStamps, long nearestFallbacks,
                           long clampedSpans, long clampedRadii, long refusedWatches, long ignoredQueries,
                           long replacedHeights, long nonFiniteInputs, long skippedGaps, long splitSteps) {}

    /** Most gaps kept (the oldest is dropped and counted beyond it); gaps are in memory only, the codec is unchanged. */
    public static final int MAX_GAPS = 256;

    /** Ring history of one watched model cell. */
    private static final class Watch {
        long until;
        /** Sequence number of the first ring step recorded for this cell. */
        long firstSeq;
        final float[] liquid = new float[RING_STEPS];
        final float[] solid = new float[RING_STEPS];
        final byte[] convective = new byte[RING_STEPS];
        final byte[] drizzle = new byte[RING_STEPS];

        Watch(long until, long firstSeq) {
            this.until = until;
            this.firstSeq = firstSeq;
        }
    }

    private final AtmosStatics statics;
    private final AtmosGrid grid;
    private final AtmosTopology topo;
    private final int res, mp, models;
    private final double side, modelWidth, modelArea, atmosArea;
    private final boolean wrapped;
    private final float[] modelHeight;
    /** Tent weight of model offset {@code j} (index {@code j + mp}, {@code j} in [−mp, 2mp]) from an atmos cell. */
    private final double[] tentAxis;
    // Model-centre interpolation is separable. One axis serves both x and z for the life of this grid.
    private final int[] tentBase, owner;
    private final double[] tentLow, tentHigh;
    /** Per atmos cell, {@code Σ_m tent(i, m)·s_m} over the model cells that exist. */
    private final double[] stratNorm;
    private final LedgerSliceStore store;

    // Step scratch, dense per model cell, cleared through the touched list.
    private final double[] stepRaw, stepConv, stepDrz, stepLiquid, stepSolid;
    private final boolean[] touched;
    private int[] touchedList = new int[1024];
    private int touchedCount;
    // Stamp scratch.
    private int[] candCell = new int[1024];
    private double[] candWeight = new double[1024];

    /** End tick of the newest deposited step. */
    private long ledgerTick;
    /** True once a fast step has run in the open slice (5.1 coarse slice). */
    private boolean coarseOpen;

    private final long[] ringStart = new long[RING_STEPS];
    private final long[] ringEnd = new long[RING_STEPS];
    /** Number of steps recorded in the ring since the ledger began. */
    private long ringSeq;
    /** First deposit start, kept after ring eviction so a partial first slice stays stable. */
    private long firstStep = Long.MIN_VALUE;
    private final TreeMap<Integer, Watch> watched = new TreeMap<>();

    /** Declared gaps, oldest first (P3-2); in memory only. */
    private final ArrayList<LedgerView.Gap> gaps = new ArrayList<>();
    private long gapsDeclared, gapTicks, droppedGaps;
    /** Immutable ring records handed to {@link #view}, one per ring step, shared between consecutive views. */
    private final ArrayDeque<LedgerView.StepRecord> viewSteps = new ArrayDeque<>();
    private long viewNextSeq;

    private long steps, discontinuities, rejectedStamps, nearestFallbacks, clampedSpans, clampedRadii, refusedWatches,
            ignoredQueries, replacedHeights, nonFiniteInputs, skippedGaps, splitSteps;

    /** A ledger whose first step starts at {@code firstTick}, keeping 6 slices while no consumer is registered. */
    public PrecipitationLedger(AtmosStatics statics, float[] modelHeightY, long firstTick) {
        this(statics, modelHeightY, firstTick, LedgerSliceStore.DEFAULT_KEEP_WITHOUT_CONSUMERS);
    }

    /**
     * @param modelHeightY absolute Y of every model cell (the model's {@code height}); a non-finite value is replaced by
     *                     its atmos cell's {@code h̄} and counted
     * @param firstTick    start tick of the first step, negative for a spin-up that starts before tick 0; the open slice
     *                     starts at the slice boundary at or before it
     * @param keepWithoutConsumers slices kept while no consumer is registered (5.1; the shadow run keeps few)
     */
    public PrecipitationLedger(AtmosStatics statics, float[] modelHeightY, long firstTick, int keepWithoutConsumers) {
        this.statics = Objects.requireNonNull(statics, "statics");
        this.grid = statics.grid();
        this.topo = statics.topology();
        this.res = grid.modelResolution();
        this.mp = grid.modelPerAtmos();
        this.models = statics.modelCount();
        if (modelHeightY == null || modelHeightY.length != models) {
            throw new IllegalArgumentException("model heights must have one value per model cell");
        }
        this.side = grid.side();
        this.modelWidth = grid.cellWidth() / mp;
        this.modelArea = modelWidth * modelWidth;
        this.atmosArea = grid.areaBlocks2();
        this.wrapped = topo.wrapped();
        this.modelHeight = new float[models];
        for (int m = 0; m < models; m++) {
            float h = modelHeightY[m];
            if (!Float.isFinite(h)) {
                h = statics.surfaceY(grid.atmosOfModel(m));
                replacedHeights++;
            }
            // Ts is defined at the air boundary. Precipitation reaches the water
            // surface, so seabed depth must not enter either end of the lapse.
            modelHeight[m] = Math.max(h, statics.seaLevel());
        }

        tentBase = new int[res];
        owner = new int[res];
        tentLow = new double[res];
        tentHigh = new double[res];
        for (int i = 0; i < res; i++) {
            double g = (i + 0.5) / mp - 0.5;
            int lo = (int) Math.floor(g);
            tentBase[i] = lo;
            owner[i] = i / mp;
            // Evaluate both distances independently, even when mp is not a power of two.
            tentLow[i] = 1 - Math.abs(g - lo);
            tentHigh[i] = 1 - Math.abs(g - (lo + 1));
        }
        this.tentAxis = new double[3 * mp + 1];
        for (int j = -mp; j <= 2 * mp; j++) {
            tentAxis[j + mp] = Math.max(0.0, 1.0 - Math.abs(j + 0.5 - mp / 2.0) / mp);
        }
        int count = grid.count();
        this.stratNorm = new double[count];
        for (int i = 0; i < count; i++) {
            int ax = grid.x(i), az = grid.z(i);
            double sum = 0;
            for (int jz = -mp; jz <= 2 * mp; jz++) {
                double tz = tentAxis[jz + mp];
                if (tz <= 0) continue;
                for (int jx = -mp; jx <= 2 * mp; jx++) {
                    double tx = tentAxis[jx + mp];
                    if (tx <= 0) continue;
                    int m = modelCell(ax * mp + jx, az * mp + jz);
                    if (m < 0) continue;
                    sum += tx * tz * statics.sDown(m);
                }
            }
            stratNorm[i] = sum;
        }

        this.store = new LedgerSliceStore(models, count, firstTick, keepWithoutConsumers);
        this.ledgerTick = firstTick;

        this.stepRaw = new double[models];
        this.stepConv = new double[models];
        this.stepDrz = new double[models];
        this.stepLiquid = new double[models];
        this.stepSolid = new double[models];
        this.touched = new boolean[models];
    }

    /** A ledger over a planet model's heights. */
    public static PrecipitationLedger of(AtmosStatics statics, PlanetModel model, long firstTick) {
        Objects.requireNonNull(model, "model");
        int n = statics.modelCount();
        float[] h = new float[n];
        for (int m = 0; m < n; m++) h[m] = model.height(m);
        return new PrecipitationLedger(statics, h, firstTick);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Deposition

    /**
     * Deposits one step (design step 11): stratiform, drizzle and cell stamps onto the model cells, phase, controller
     * scaling, the controller's deficit update, the slice accumulation and the slices the step closes (see the class
     * comment for gaps and straddling steps).
     *
     * <p>Not transactional: it updates the open slice, may close slices, writes the ring and the ledger tick, and updates
     * the controller deficit. A caller that may reject a step (design step 12) must validate before calling it, or a
     * retried step books its water twice.
     *
     * @param state        the state being stepped: {@code ts}, {@code ta} and this step's {@code lnK} are read (lnK from
     *                     {@link ClimateController#computeLnK}, step 10); {@code deficit} is updated through
     *                     {@link ClimateController#afterDeposit}
     * @param step         index {@code k} of the step; it covers ticks {@code [100k, 100k + span)}
     * @param span         100 for a normal step, 400 for a fast step; any other value is counted and taken as the nearer
     *                     of the two
     * @param stratiformMm ground stratiform precipitation per atmos cell, mm over the cell (null for none)
     * @param drizzleMm    ground drizzle per atmos cell, mm (null for none)
     * @param stamps       the step's convective stamps (null for none); placed in (cell id, sub-step) order
     * @param excluded     atmos cells excluded from the controller (perturbation footprints), or null
     * @param diag         the step's diagnostics for the slice means ({@code rh}, {@code windX/Z}, {@code cloudLow}); null
     *                     records no means for this step (the slice shows "no data")
     * @param sun          the step's sun factor for the slice means
     */
    public PrecipStep deposit(AtmosState state, long step, int span, double[] stratiformMm, double[] drizzleMm,
                              List<PrecipStamp> stamps, boolean[] excluded, AtmosDiagnostics diag, double sun) {
        return deposit(state, step, span, stratiformMm, drizzleMm, stamps, excluded, diag, sun, null);
    }

    /** Also fill the stepper's land-only depth buffer during the existing pass over wet model cells. */
    PrecipStep deposit(AtmosState state, long step, int span, double[] stratiformMm, double[] drizzleMm,
                       List<PrecipStamp> stamps, boolean[] excluded, AtmosDiagnostics diag, double sun, double[] soilMm) {
        Objects.requireNonNull(state, "state");
        int count = grid.count();
        if (soilMm != null) {
            if (soilMm.length != count) throw new IllegalArgumentException("soil depth must have one value per atmos cell");
            Arrays.fill(soilMm, 0);
        }
        if (state.count() != count) throw new IllegalArgumentException("state is laid over another grid");
        if (stratiformMm != null && stratiformMm.length != count) {
            throw new IllegalArgumentException("stratiform must have one value per atmos cell");
        }
        if (drizzleMm != null && drizzleMm.length != count) {
            throw new IllegalArgumentException("drizzle must have one value per atmos cell");
        }
        if (diag != null && diag.count != count) throw new IllegalArgumentException("diagnostics over another grid");

        // Only 100 and 400 are steps (2.12); anything else is counted and taken as the nearer of the two. The next step
        // then starts off this one's end, which the slice logic below handles like any other misaligned step.
        int sp = span == NORMAL_SPAN || span == FAST_SPAN ? span
                : span < (NORMAL_SPAN + FAST_SPAN) / 2 ? NORMAL_SPAN : FAST_SPAN;
        if (sp != span) clampedSpans++;
        long startTick = step * AtmosState.STEP_TICKS;
        long endTick = startTick + sp;
        if (startTick != ledgerTick) discontinuities++;
        steps++;

        double produced = 0, offMap = 0, lost = 0;
        int rejected = 0, nearest = 0, stampCount = 0;

        // Stratiform and drizzle, atmos cells in index order.
        for (int i = 0; i < count; i++) {
            double s = stratiformMm == null ? 0 : finiteDepth(stratiformMm[i]);
            double d = drizzleMm == null ? 0 : finiteDepth(drizzleMm[i]);
            if (s <= 0 && d <= 0) continue;
            produced += (s + d) * atmosArea;
            scatterTent(i, s * atmosArea, d * atmosArea);
        }

        // Convective stamps in (cell id, sub-step) order, so the sums do not depend on the caller's order.
        if (stamps != null && !stamps.isEmpty()) {
            List<PrecipStamp> sorted = new ArrayList<>(stamps.size());
            for (PrecipStamp p : stamps) if (p != null) sorted.add(p);
            sorted.sort(Comparator.comparingLong(PrecipStamp::cellId).thenComparingInt(PrecipStamp::subStep));
            for (PrecipStamp p : sorted) {
                stampCount++;
                double v = p.volume();
                if (!Double.isFinite(v) || v < 0) {
                    rejected++;
                    nonFiniteInputs++;
                    continue;
                }
                if (v == 0) continue;
                if (!Double.isFinite(p.x()) || !Double.isFinite(p.z())) {
                    rejected++;
                    lost += v;
                    produced += v;
                    continue;
                }
                produced += v;
                double[] placed = scatterStamp(p, v);
                offMap += placed[0];
                if (placed[1] != 0) nearest++;
            }
        }
        rejectedStamps += rejected;
        nearestFallbacks += nearest;

        // Phase, controller scaling and the per-cell outputs, model cells in ascending order.
        int[] order = touchedInOrder();
        int wet = 0;
        for (int m : order) if (stepRaw[m] > 0) wet++;
        int[] cells = new int[wet];
        double[] raw = new double[wet], rawConv = new double[wet], rawDrz = new double[wet], kOut = new double[wet];
        double[] liquid = new double[wet], solid = new double[wet];
        double[] deliveredMm = new double[count], delLiquid = new double[count], delSolid = new double[count];
        double[] drzMm = new double[count];
        double rawVolume = 0, deliveredVolume = 0, controllerSource = 0;
        int freezing = 0;
        double perAtmos = (double) mp * mp;
        int[] tc = new int[4];
        double[] tw = new double[4];
        int w = 0;
        for (int m : order) {
            double r = stepRaw[m];
            if (!(r > 0)) continue;
            // AtmosStatics accepts one face. Reuse this split for both the stencil and the receiving cell.
            int mx = m % res, mz = m / res;
            int nt = tentCells(mx, mz, tc, tw);
            // Gather each neighbour once for all three phase inputs, in the same order.
            // A missing temperature drops only its own weight, never the height or other temperature.
            double ts = 0, ta = 0, height = 0, ws = 0, wa = 0, wh = 0;
            for (int j = 0; j < nt; j++) {
                int cell = tc[j];
                double weight = tw[j], surface = state.ts[cell], air = state.ta[cell];
                if (Double.isFinite(surface)) {
                    ts += weight * surface;
                    ws += weight;
                }
                if (Double.isFinite(air)) {
                    ta += weight * air;
                    wa += weight;
                }
                height += weight * statics.surfaceY(cell);
                wh += weight;
            }
            double tsB = ws > 0 ? ts / ws : 0;
            double taB = wa > 0 ? ta / wa : 0;
            double hB = wh > 0 ? height / wh : 0;
            double tCol = tsB + LAPSE_C_PER_BLOCK * (hB - modelHeight[m]);
            boolean fz = AtmosColumn.freezing(taB, tCol);
            double fr = AtmosColumn.liquidFraction(taB, tCol);
            if (fz) freezing++;
            double k = ClimateController.k(tentLnK(state.lnK, tc, tw, nt));
            double rawLiquid = r * fr;
            double rawSolid = r - rawLiquid;
            double l = k * rawLiquid;
            double s = k * rawSolid;
            stepLiquid[m] = l;
            stepSolid[m] = s;

            cells[w] = m;
            raw[w] = r;
            rawConv[w] = stepConv[m];
            rawDrz[w] = stepDrz[m];
            kOut[w] = k;
            liquid[w] = l;
            solid[w] = s;
            w++;

            rawVolume += r * modelArea;
            deliveredVolume += (l + s) * modelArea;
            controllerSource += (k - 1.0) * r * modelArea;
            int a = grid.index(0, owner[mx], owner[mz]);
            deliveredMm[a] += (l + s) / perAtmos;
            if (soilMm != null && modelHeight[m] > statics.seaLevel()) soilMm[a] += l + s;
            delLiquid[a] += l / perAtmos;
            delSolid[a] += s / perAtmos;
            drzMm[a] += k * stepDrz[m] / perAtmos;
        }

        // The controller uses the full cell. The soil bucket covers just its land, including
        // dry land cells in the divisor. Preserve the original summation on solid land.
        if (soilMm != null) {
            for (int a = 0; a < count; a++) {
                double land = statics.landFrac(a);
                if (land == 1) soilMm[a] = deliveredMm[a];
                else if (land > 0) soilMm[a] /= Math.round(land * perAtmos);
            }
        }

        // The watched ring (the whole step), then the controller and the slices.
        recordRing(startTick, endTick);
        int replaced = ClimateController.afterDeposit(state, statics, deliveredMm, excluded, sp);

        List<LedgerSlice> closed = new ArrayList<>(2);
        // (1) A step that starts on or past the open slice's edge: close the open slice there first, and if the step is
        // still past the next edge, move the (now empty) open slice forward to the slice boundary at or before it.
        long edge = nextEdge(store.openStartTick(), coarseOpen);
        if (startTick >= edge) {
            closeAt(edge, closed);
            long anchor = Math.floorDiv(startTick, LedgerSliceStore.SLICE_TICKS) * LedgerSliceStore.SLICE_TICKS;
            if (anchor > store.openStartTick() && store.skipTo(anchor)) skippedGaps++;
        }
        if (sp > NORMAL_SPAN) coarseOpen = true;
        long open = store.openStartTick();
        edge = nextEdge(open, coarseOpen);
        // Ticks of this step that fall in the open slice (a step reaching back before it books its whole deposit there).
        long from = Math.max(startTick, open);
        long splitAt = Long.MIN_VALUE;
        if (from < edge && edge < endTick) {
            // (2) The step straddles the edge: split its deposits and means linearly at the edge.
            double f = (double) (edge - from) / (double) (endTick - from);
            for (int c = 0; c < w; c++) store.add(cells[c], liquid[c] * f, solid[c] * f);
            addMeans(state, diag, sun, (int) (edge - from));
            closeAt(edge, closed);
            if (sp > NORMAL_SPAN) coarseOpen = true;
            for (int c = 0; c < w; c++) store.add(cells[c], liquid[c] - liquid[c] * f, solid[c] - solid[c] * f);
            addMeans(state, diag, sun, (int) (endTick - edge));
            splitAt = edge;
            splitSteps++;
        } else {
            for (int c = 0; c < w; c++) store.add(cells[c], liquid[c], solid[c]);
            addMeans(state, diag, sun, sp);
            if (endTick == edge) closeAt(edge, closed);
        }
        // The open slice never starts after the ledger tick, even after a step that reached back before it.
        ledgerTick = Math.max(endTick, store.openStartTick());
        clearStep();

        return new PrecipStep(startTick, endTick, sp, produced, rawVolume, deliveredVolume, controllerSource, offMap,
                lost, cells, raw, rawConv, rawDrz, kOut, liquid, solid, deliveredMm, delLiquid, delSolid, drzMm,
                stampCount, rejected, nearest, freezing, replaced, List.copyOf(closed), splitAt);
    }

    /**
     * The tick at which the open slice starting at {@code openStart} closes: the next 1,200-tick boundary, or the next
     * weather-day boundary while the slice is coarse ({@code floorDiv}, so negative ticks align the same way).
     */
    static long nextEdge(long openStart, boolean coarse) {
        if (coarse) return (Math.floorDiv(openStart, LedgerSliceStore.DAY_TICKS) + 1) * LedgerSliceStore.DAY_TICKS;
        return (Math.floorDiv(openStart, LedgerSliceStore.SLICE_TICKS) + 1) * LedgerSliceStore.SLICE_TICKS;
    }

    /** Closes the open slice at {@code edge} (always a legal edge here) and starts a normal open slice. */
    private void closeAt(long edge, List<LedgerSlice> closed) {
        LedgerSlice s = store.close(edge);
        if (s != null) closed.add(s);
        coarseOpen = false;
    }

    private void addMeans(AtmosState state, AtmosDiagnostics diag, double sun, int ticks) {
        if (diag == null || ticks <= 0) return;
        for (int a = 0; a < grid.count(); a++) {
            store.addMeans(a, ticks, state.ts[a], diag.rh[a], diag.windX[a], diag.windZ[a], sun, diag.cloudLow[a]);
        }
    }

    /** Spreads an atmos cell's stratiform and drizzle volumes over the model cells within one {@code Δ} (tent·s_m). */
    private void scatterTent(int i, double stratVolume, double drzVolume) {
        double norm = stratNorm[i];
        if (!(norm > 0)) return;
        int ax = grid.x(i), az = grid.z(i);
        double total = stratVolume + drzVolume;
        for (int jz = -mp; jz <= 2 * mp; jz++) {
            double tz = tentAxis[jz + mp];
            if (tz <= 0) continue;
            for (int jx = -mp; jx <= 2 * mp; jx++) {
                double tx = tentAxis[jx + mp];
                if (tx <= 0) continue;
                int m = modelCell(ax * mp + jx, az * mp + jz);
                if (m < 0) continue;
                double share = tx * tz * statics.sDown(m) / norm;
                touch(m);
                stepRaw[m] += total * share / modelArea;
                stepDrz[m] += drzVolume * share / modelArea;
            }
        }
    }

    /**
     * Spreads one stamp's volume over its footprint. Returns {@code {offMapVolume, usedNearest ? 1 : 0}}.
     */
    private double[] scatterStamp(PrecipStamp p, double volume) {
        double r = p.r();
        if (!Double.isFinite(r) || r < 0) {
            r = 0;
            clampedRadii++;
        } else if (r > MAX_STAMP_RADIUS) {
            r = MAX_STAMP_RADIUS;
            clampedRadii++;
        }
        double ux = p.ux(), uz = p.uz();
        double len = StrictMath.hypot(ux, uz);
        double dirX = 1, dirZ = 0;
        if (Double.isFinite(len) && len > 1e-12) {
            dirX = ux / len;
            dirZ = uz / len;
        } else {
            ux = 1;
            uz = 0;
        }
        double back = CellShape.shaftOffset(r);
        double sx = p.x() + back * dirX, sz = p.z() + back * dirZ;
        if (wrapped) {
            double[] wz = topo.wrap(sx, sz);
            sx = wz[0];
            sz = wz[1];
        }
        double phi = Double.isFinite(p.lobePhase()) ? p.lobePhase() : 0;
        double fx = (sx + side / 2) / modelWidth - 0.5, fz = (sz + side / 2) / modelWidth - 0.5;
        final boolean round = p.round();
        double rEff = round ? r * ROUND_SCALE : r;
        double reach = (round ? CellShape.EDGE_RHO : FOOTPRINT_REACH) * rEff / modelWidth;
        int x0 = (int) Math.ceil(fx - reach), x1 = (int) Math.floor(fx + reach);
        int z0 = (int) Math.ceil(fz - reach), z1 = (int) Math.floor(fz + reach);
        int n = 0;
        double total = 0;
        // The along and across axes of CellShape.alongAcross, computed once for the stamp with the same arithmetic.
        double axisLen = StrictMath.hypot(ux, uz);
        double ax = 1.0, az = 0.0;
        if (Double.isFinite(axisLen) && axisLen > 1e-12) {
            ax = ux / axisLen;
            az = uz / axisLen;
        }
        AtmosMath.Vec2 right = AtmosMath.cw(ax, az);
        double rx = right.x(), rz = right.z();
        for (int mz = z0; mz <= z1; mz++) {
            double dz = (mz + 0.5) * modelWidth - side / 2 - sz;
            for (int mx = x0; mx <= x1; mx++) {
                double dx = (mx + 0.5) * modelWidth - side / 2 - sx;
                double sw = round ? roundWeight(dx, dz, rEff) : stampWeight(dx * ax + dz * az, dx * rx + dz * rz, r, phi);
                if (sw <= 0) continue;
                int m = modelCell(mx, mz);
                double sd = m >= 0 ? statics.sDown(m) : statics.sDown(clampedModelCell(mx, mz));
                double wgt = sw * sd * modelArea;
                if (n == candCell.length) {
                    candCell = Arrays.copyOf(candCell, 2 * n);
                    candWeight = Arrays.copyOf(candWeight, 2 * n);
                }
                candCell[n] = m;
                candWeight[n] = wgt;
                n++;
                total += wgt;
            }
        }
        double off = 0;
        if (total > 0) {
            for (int c = 0; c < n; c++) {
                double v = volume * (candWeight[c] / total);
                int m = candCell[c];
                if (m < 0) {
                    off += v;
                    continue;
                }
                touch(m);
                stepRaw[m] += v / modelArea;
                stepConv[m] += v / modelArea;
            }
            return new double[] {off, 0};
        }
        int m = modelCell((int) Math.floor(fx + 0.5), (int) Math.floor(fz + 0.5));
        if (m < 0) return new double[] {volume, 1};
        touch(m);
        stepRaw[m] += volume / modelArea;
        stepConv[m] += volume / modelArea;
        return new double[] {0, 1};
    }

    /** Radius factor of a round stamp: its disc has the area of the cell shape's edge ellipse ({@code 1.25 r^2 pi}). */
    static final double ROUND_SCALE = StrictMath.sqrt(CellShape.ALONG_STRETCH);

    /**
     * The weight of a round stamp of radius {@code r} at displacement {@code (dx, dz)}: {@link CellShape#profile} of
     * {@code d / r}, without the square root where it is known (outside the edge, or inside the core). Zero for a radius that
     * is not positive and for a non-finite displacement.
     */
    static double roundWeight(double dx, double dz, double r) {
        double d2 = dx * dx + dz * dz;
        double r2 = r * r;
        if (!(d2 < r2)) return 0.0;
        if (d2 < CellShape.CORE_RHO * CellShape.CORE_RHO * r2) return 1.0;
        return CellShape.profile(StrictMath.sqrt(d2) / r);
    }

    /** The largest and the smallest lobe scale of {@link CellShape#radiusScale}: {@code 1 ± (0.12 + 0.07)}. */
    private static final double LOBE_MAX = 1.0 + CellShape.LOBE3_AMPLITUDE + CellShape.LOBE5_AMPLITUDE;
    private static final double LOBE_MIN = 1.0 - CellShape.LOBE3_AMPLITUDE - CellShape.LOBE5_AMPLITUDE;
    /** Relative margin of the two shortcuts, far above the few ulps of rounding in {@code rho} (T29p). */
    private static final double SHORTCUT_MARGIN = 1e-9;

    /**
     * {@link CellShape#weight} of a stamp at an along/across displacement, bit for bit, without its trigonometry where the
     * answer is already known (T29p): a displacement whose stretched radius {@code hypot(along / 1.25, across)} is at least
     * {@code 1.19 r (1 + 1e-9)} lies beyond the edge at every lobe phase ({@code rho >= 1}, weight exactly 0), and one
     * below {@code 0.35 · 0.81 r (1 - 1e-9)} lies inside the core at every phase ({@code rho < 0.35}, weight exactly 1).
     * Between the two, and for any non-finite input or radius, {@link CellShape#weight} itself decides. The margins cover
     * the rounding of {@code rho}'s own arithmetic many million times over, so the result never differs from
     * {@link CellShape#weight} (tested on a dense sample, which also fails if {@link CellShape}'s formula ever changes).
     */
    static double stampWeight(double along, double across, double r, double phi) {
        if (r > 0 && r < Double.POSITIVE_INFINITY && Double.isFinite(along) && Double.isFinite(across)) {
            double radial = StrictMath.hypot(along / CellShape.ALONG_STRETCH, across);
            if (radial >= r * (CellShape.EDGE_RHO * LOBE_MAX) * (1.0 + SHORTCUT_MARGIN)) return 0.0;
            if (radial < r * (CellShape.CORE_RHO * LOBE_MIN) * (1.0 - SHORTCUT_MARGIN)) return 1.0;
        }
        return CellShape.weight(along, across, r, phi);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // The controller multiplier (the only reader of lnK besides ClimateController)

    /** {@code K_m = exp(tent-weighted lnK)} at a model cell's centre (2.9). */
    public double kAtModel(AtmosState state, int modelCell) {
        if (modelCell < 0 || modelCell >= models || state.count() != grid.count()) {
            ignoredQueries++;
            return 1.0;
        }
        int[] tc = new int[4];
        double[] tw = new double[4];
        int nt = tentCells(modelCell % res, modelCell / res, tc, tw);
        return ClimateController.k(tentLnK(state.lnK, tc, tw, nt));
    }

    /**
     * {@code K = exp(tent-weighted lnK)} at a block position, for scaling a cell's published core rate to the delivered
     * rate (2.9: the frame carries the delivered rate). A non-finite position gives 1.
     */
    public double kAt(AtmosState state, double blockX, double blockZ) {
        if (!Double.isFinite(blockX) || !Double.isFinite(blockZ) || state.count() != grid.count()) {
            ignoredQueries++;
            return 1.0;
        }
        double gx = topo.gridX(blockX), gz = topo.gridZ(blockZ);
        int x0 = (int) Math.floor(gx), z0 = (int) Math.floor(gz);
        int[] tc = new int[4];
        double[] tw = new double[4];
        int nt = 0;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                double wx = 1 - Math.abs(gx - (x0 + dx)), wz = 1 - Math.abs(gz - (z0 + dz));
                if (wx <= 0 || wz <= 0) continue;
                int a = topo.cellOrMinusOne(x0 + dx, z0 + dz);
                if (a < 0) continue;
                tc[nt] = a;
                tw[nt] = wx * wz;
                nt++;
            }
        }
        if (nt == 0) {
            int cx = Math.clamp((int) Math.round(gx), 0, grid.n() - 1), cz = Math.clamp((int) Math.round(gz), 0, grid.n() - 1);
            tc[0] = grid.index(0, cx, cz);
            tw[0] = 1;
            nt = 1;
        }
        return ClimateController.k(tentLnK(state.lnK, tc, tw, nt));
    }

    /**
     * The tent-weighted mean of {@code lnK}, computed as {@code x0 + Σ w (x − x0) / Σ w}, so equal neighbours give exactly
     * their value (no rounding seam), and a non-finite value counts as 0.
     */
    private static double tentLnK(float[] lnK, int[] tc, double[] tw, int nt) {
        double x0 = finiteOr(lnK[tc[0]]);
        double num = 0, den = 0;
        for (int k = 0; k < nt; k++) {
            num += tw[k] * (finiteOr(lnK[tc[k]]) - x0);
            den += tw[k];
        }
        double v = den > 0 ? x0 + num / den : x0;
        return AtmosMath.clamp(v, ClimateController.LN_MIN, ClimateController.LN_MAX);
    }

    /**
     * The up to four atmos cells whose centres lie within one cell width of a model cell's centre, with their
     * bilinear-hat weights (unnormalised; the same weights as {@code AtmosStatics.tentRain}). Off-map cells of a BOUNDED
     * map are left out; WRAPPED wraps. Returns how many were written.
     */
    private int tentCells(int mx, int mz, int[] tc, double[] tw) {
        int x0 = tentBase[mx], z0 = tentBase[mz];
        double left = tentLow[mx], right = tentHigh[mx], top = tentLow[mz], bottom = tentHigh[mz];
        int nt = 0;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                int xi = x0 + dx, zi = z0 + dz;
                double wx = dx == 0 ? left : right, wz = dz == 0 ? top : bottom;
                if (wx <= 0 || wz <= 0) continue;
                int a = topo.cellOrMinusOne(xi, zi);
                if (a < 0) continue;
                tc[nt] = a;
                tw[nt] = wx * wz;
                nt++;
            }
        }
        if (nt == 0) {
            tc[0] = grid.index(0, owner[mx], owner[mz]);
            tw[0] = 1;
            nt = 1;
        }
        return nt;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // The watched ring

    /**
     * Watches model cells until {@code untilTick}: their per-step deposits are kept in the ring from the next step on
     * (5.1). Re-watching a cell extends its time. Cells beyond {@link #MAX_WATCHED} are refused and counted; an
     * out-of-range cell is ignored and counted. Returns how many cells are now watched among those given.
     */
    public int watch(int[] cells, long untilTick) {
        if (cells == null) return 0;
        int accepted = 0;
        for (int c : cells) {
            if (c < 0 || c >= models) {
                ignoredQueries++;
                continue;
            }
            Watch w = watched.get(c);
            if (w != null) {
                w.until = Math.max(w.until, untilTick);
                accepted++;
            } else if (watched.size() < MAX_WATCHED) {
                watched.put(c, new Watch(untilTick, ringSeq));
                accepted++;
            } else {
                refusedWatches++;
            }
        }
        return accepted;
    }

    /** Whether a model cell is watched now. */
    public boolean watched(int modelCell) {
        return watched.containsKey(modelCell);
    }

    public int watchedCount() {
        return watched.size();
    }

    /**
     * Ring step {@code ago} of a watched cell (0 is the newest step), or {@code null} when the cell is not watched or
     * the step is outside its ring history.
     */
    public WatchedStep ringStep(int modelCell, int ago) {
        Watch w = watched.get(modelCell);
        if (w == null || ago < 0) return null;
        long seq = ringSeq - 1 - ago;
        if (seq < w.firstSeq || seq < ringSeq - RING_STEPS || seq < 0) return null;
        int slot = (int) Math.floorMod(seq, (long) RING_STEPS);
        return new WatchedStep(ringStart[slot], ringEnd[slot], w.liquid[slot], w.solid[slot],
                (w.convective[slot] & 0xFF) / 255.0, (w.drizzle[slot] & 0xFF) / 255.0);
    }

    private void recordRing(long startTick, long endTick) {
        if (ringSeq == 0) firstStep = startTick;
        int slot = (int) Math.floorMod(ringSeq, (long) RING_STEPS);
        ringStart[slot] = startTick;
        ringEnd[slot] = endTick;
        for (Map.Entry<Integer, Watch> e : watched.entrySet()) {
            int m = e.getKey();
            Watch w = e.getValue();
            double r = stepRaw[m];
            w.liquid[slot] = (float) stepLiquid[m];
            w.solid[slot] = (float) stepSolid[m];
            w.convective[slot] = r > 0 ? share(stepConv[m] / r) : 0;
            w.drizzle[slot] = r > 0 ? share(stepDrz[m] / r) : 0;
        }
        ringSeq++;
        watched.values().removeIf(w -> w.until <= endTick);
    }

    private static byte share(double x) {
        return (byte) (int) Math.round(255.0 * AtmosMath.clamp(x, 0, 1));
    }

    /** First tick of a watched cell's ring history, or {@code Long.MAX_VALUE} when it has none. */
    private long ringFrom(Watch w) {
        long first = Math.max(w.firstSeq, Math.max(0, ringSeq - RING_STEPS));
        if (first >= ringSeq) return Long.MAX_VALUE;
        return ringStart[(int) Math.floorMod(first, (long) RING_STEPS)];
    }

    /** End tick of the newest ring step (the ledger tick once a step has been recorded). */
    private long ringTo() {
        if (ringSeq == 0) return Long.MIN_VALUE;
        return ringEnd[(int) Math.floorMod(ringSeq - 1, (long) RING_STEPS)];
    }

    /** {@code Σ value·overlap/stepSpan} over the ring steps of a watched cell that overlap {@code [lo, hi)}. */
    private double ringSum(Watch w, long lo, long hi, boolean liquid) {
        double sum = 0;
        long first = Math.max(w.firstSeq, Math.max(0, ringSeq - RING_STEPS));
        for (long seq = first; seq < ringSeq; seq++) {
            int slot = (int) Math.floorMod(seq, (long) RING_STEPS);
            long s = ringStart[slot], e = ringEnd[slot];
            long a = Math.max(lo, s), b = Math.min(hi, e);
            if (b <= a || e <= s) continue;
            double v = liquid ? w.liquid[slot] : w.solid[slot];
            if (v == 0) continue;
            sum += v * ((double) (b - a) / (double) (e - s));
        }
        return sum;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Reading

    /**
     * Delivered precipitation of one model cell over {@code [fromTick, toTick)} (5.1). The mass of each slice (or of the
     * open slice so far) is exact; inside it, a watched cell whose ring covers the whole slice gets the ring's timing
     * (each step split linearly), and otherwise the slice's value is spread uniformly after any known dry prefix.
     * Ticks the ledger has no record of (before it began, after its newest step, or in a slice no longer retained)
     * count as dry and make the result incomplete.
     */
    public CellPrecipitation interval(int modelCell, long fromTick, long toTick) {
        if (modelCell < 0 || modelCell >= models) {
            ignoredQueries++;
            return new CellPrecipitation(0, 0, false, false);
        }
        if (toTick <= fromTick) return CellPrecipitation.DRY;
        Watch w = watched.get(modelCell);
        long ringFrom = w == null ? Long.MAX_VALUE : ringFrom(w), ringTo = ringTo();
        double liquid = 0, solid = 0;
        long covered = 0;
        boolean timed = true;
        for (LedgerSlice s : store.retainedView()) {
            long lo = Math.max(fromTick, s.startTick()), hi = Math.min(toTick, s.endTick());
            if (hi <= lo) continue;
            covered += hi - lo;
            int k = Arrays.binarySearch(s.cells(), modelCell);
            if (k < 0) continue;
            double sl = s.liquid()[k], ss = s.solid()[k];
            long start = LedgerView.deliveryStart(s.startTick(), s.endTick(), firstStep, gaps);
            boolean ring = w != null && start >= ringFrom && s.endTick() <= ringTo;
            double[] part = split(w, ring, sl, ss, start, s.endTick(), Math.max(lo, start), hi);
            liquid += part[0];
            solid += part[1];
            if (part[2] != 0) timed = false;
        }
        long open = store.openStartTick();
        if (ledgerTick > open) {
            long lo = Math.max(fromTick, open), hi = Math.min(toTick, ledgerTick);
            if (hi > lo) {
                covered += hi - lo;
                double ol = store.openLiquid(modelCell), os = store.openSolid(modelCell);
                if (ol > 0 || os > 0) {
                    long start = LedgerView.deliveryStart(open, ledgerTick, firstStep, gaps);
                    boolean ring = w != null && start >= ringFrom && ledgerTick <= ringTo;
                    double[] part = split(w, ring, ol, os, start, ledgerTick, Math.max(lo, start), hi);
                    liquid += part[0];
                    solid += part[1];
                    if (part[2] != 0) timed = false;
                }
            }
        }
        return new CellPrecipitation(liquid, solid, covered == toTick - fromTick, timed);
    }

    /**
     * The part of a slice's (or the open slice's) liquid and solid that falls in {@code [lo, hi)}: by the ring's timing
     * when {@code ring} and the ring holds the water, else uniform. Returns {@code {liquid, solid, uniformUsed}}.
     */
    private double[] split(Watch w, boolean ring, double sliceLiquid, double sliceSolid, long start, long end, long lo,
                           long hi) {
        if (hi <= lo) return new double[3];
        double uniform = (double) (hi - lo) / (double) (end - start);
        double l = sliceLiquid * uniform, s = sliceSolid * uniform;
        boolean usedUniform = false;
        if (sliceLiquid > 0) {
            double total = ring ? ringSum(w, start, end, true) : 0;
            if (total > 0) l = sliceLiquid * (ringSum(w, lo, hi, true) / total);
            else usedUniform = true;
        }
        if (sliceSolid > 0) {
            double total = ring ? ringSum(w, start, end, false) : 0;
            if (total > 0) s = sliceSolid * (ringSum(w, lo, hi, false) / total);
            else usedUniform = true;
        }
        return new double[] {l, s, usedUniform ? 1 : 0};
    }

    /** The closed slice that starts at {@code sliceStartTick}, or {@code null} until it has closed (or once dropped). */
    public LedgerSlice slice(long sliceStartTick) {
        for (LedgerSlice s : store.retainedView()) if (s.startTick() == sliceStartTick) return s;
        return null;
    }

    /** The ordered sum of day {@code d}'s slices, or {@code null} when they are not all retained (5.1). */
    public LedgerDay day(int weatherDay) {
        return store.day(weatherDay);
    }

    /** Registers a slice consumer (5.1 retention). */
    public void register(String consumer, long cursor) {
        store.register(consumer, cursor);
    }

    /** A consumer's save-acknowledged position (5.1 retention). */
    public void acknowledge(String consumer, long throughTick) {
        store.acknowledge(consumer, throughTick);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Publication, gaps and carrying a run over a failed step (P3-2)

    /**
     * An immutable {@link LedgerView} of the ledger as it stands now, for the worker to publish after a committed step.
     * Cost: a copy of at most 64 slice references, the sparse open slice, the watched-cell list and one new ring record
     * per step since the last call; nothing else is copied. Worker thread only, like every other method here.
     *
     * @param runEpoch           how many fresh ledgers the run has started (see {@link LedgerView})
     * @param priorClosedThrough the previous run's last closed tick when this ledger began a new run, else
     *                           {@link Long#MIN_VALUE}
     */
    public LedgerView view(long runEpoch, long priorClosedThrough) {
        long lo = Math.max(0, ringSeq - RING_STEPS);
        while (!viewSteps.isEmpty() && viewSteps.peekFirst().seq() < lo) viewSteps.pollFirst();
        if (viewNextSeq > ringSeq || (!viewSteps.isEmpty() && viewSteps.peekLast().seq() + 1 != viewNextSeq)) {
            viewSteps.clear();
            viewNextSeq = lo;
        }
        for (long seq = Math.max(viewNextSeq, lo); seq < ringSeq; seq++) viewSteps.addLast(ringRecord(seq));
        viewNextSeq = ringSeq;
        int[] watchedNow = new int[watched.size()];
        int k = 0;
        for (int cell : watched.keySet()) watchedNow[k++] = cell;
        LedgerSliceStore.CompactionCounters cc = store.compactionCounters();
        return new LedgerView(runEpoch, priorClosedThrough, models, grid.count(), ledgerTick, firstStep,
                new ArrayList<>(store.retainedView()), store.openSnapshot(),
                viewSteps.toArray(new LedgerView.StepRecord[0]), watchedNow, gaps,
                new LedgerView.Counters(cc.compactions(), cc.compactedSlices(), cc.blocked(), gapsDeclared, gapTicks,
                        droppedGaps));
    }

    /** The ring step {@code seq} as an immutable record of the cells watched since at or before it. */
    private LedgerView.StepRecord ringRecord(long seq) {
        int slot = (int) Math.floorMod(seq, (long) RING_STEPS);
        int n = 0;
        for (Watch w : watched.values()) if (w.firstSeq <= seq) n++;
        int[] cells = new int[n];
        float[] liquid = new float[n];
        float[] solid = new float[n];
        int k = 0;
        for (Map.Entry<Integer, Watch> e : watched.entrySet()) {
            Watch w = e.getValue();
            if (w.firstSeq > seq) continue;
            cells[k] = e.getKey();
            liquid[k] = w.liquid[slot];
            solid[k] = w.solid[slot];
            k++;
        }
        return new LedgerView.StepRecord(seq, ringStart[slot], ringEnd[slot], cells, liquid, solid);
    }

    /**
     * Declares {@code [fromTick, toTick)} a gap: water the ledger lost for those ticks (they count as dry, 3.9). Counted
     * and kept in the view; an empty or reversed range is ignored, a range that continues the last gap extends it.
     */
    public void declareGap(long fromTick, long toTick, String reason) {
        if (toTick <= fromTick) return;
        gapsDeclared++;
        gapTicks += toTick - fromTick;
        if (!gaps.isEmpty()) {
            LedgerView.Gap last = gaps.get(gaps.size() - 1);
            if (last.toTick() == fromTick && last.reason().equals(reason)) {
                gaps.set(gaps.size() - 1, new LedgerView.Gap(last.fromTick(), toTick, reason));
                return;
            }
        }
        if (gaps.size() >= MAX_GAPS) {
            gaps.remove(0);
            droppedGaps++;
        }
        gaps.add(new LedgerView.Gap(fromTick, toTick, reason));
    }

    /**
     * Makes this fresh ledger the continuation of {@code old} after a step failed once {@code old} had begun it (3.9):
     * the closed slices and the consumer registrations, the watched cells (without ring history), the earlier gaps and
     * the counters carry over. Only the closed slices ending at or before this ledger's tick (the failed step's start)
     * carry: the open slice's water is dropped (the failed step's partial deposit is mixed into it) and so is any slice
     * the failed attempt itself closed (it ends past the start and still holds that attempt's water, which the retry
     * would book again). The ticks {@code [earliest dropped slice's start, this ledger's tick)} are declared a gap,
     * counted and credited dry; the ticks between that start and this ledger's open start become empty dry slices, so no
     * day the old run was closing has a hole. Call it before the first step; false and nothing changed when the ledgers
     * differ in size or this one already deposited.
     */
    public boolean carryClosedFrom(PrecipitationLedger old, String reason) {
        if (old == null || old == this || old.models != models || steps != 0 || ringSeq != 0) return false;
        // Carry only the slices that end at or before this ledger's tick (the failed step's start): a slice the failed
        // attempt closed still holds its water and is dropped with the open slice, inside the declared gap.
        long gapStart = store.adoptFrom(old.store, ledgerTick);
        if (gapStart == Long.MAX_VALUE) return false;
        for (Map.Entry<Integer, Watch> e : old.watched.entrySet()) {
            watched.put(e.getKey(), new Watch(e.getValue().until, ringSeq));
        }
        gaps.addAll(old.gaps);
        gapsDeclared += old.gapsDeclared;
        gapTicks += old.gapTicks;
        droppedGaps += old.droppedGaps;
        steps += old.steps;
        discontinuities += old.discontinuities;
        rejectedStamps += old.rejectedStamps;
        nearestFallbacks += old.nearestFallbacks;
        clampedSpans += old.clampedSpans;
        clampedRadii += old.clampedRadii;
        refusedWatches += old.refusedWatches;
        ignoredQueries += old.ignoredQueries;
        replacedHeights += old.replacedHeights;
        nonFiniteInputs += old.nonFiniteInputs;
        skippedGaps += old.skippedGaps;
        splitSteps += old.splitSteps;
        declareGap(gapStart, ledgerTick, reason);
        return true;
    }

    /**
     * The ledger that continues {@code old} after the step starting at {@code failedStepStart} failed once the ledger had
     * begun it: a fresh ledger at the failed step's start that {@link #carryClosedFrom carries} the closed slices ending
     * at or before it, the registrations and the watches, with every dropped slice's deposited ticks declared a gap. Null when the ledgers cannot be joined (never expected: same model).
     */
    public static PrecipitationLedger continueAfterFailedStep(PrecipitationLedger old, AtmosStatics statics,
                                                              PlanetModel model, long failedStepStart, String reason) {
        // At the failed step's own start (its open slice floors to the slice boundary): the retry then lines up, and a
        // slice the failed attempt closed is dropped, not carried (it would be booked twice).
        PrecipitationLedger fresh = of(statics, model, failedStepStart);
        return fresh.carryClosedFrom(old, reason) ? fresh : null;
    }

    /** The slice store this ledger owns and feeds (for the codec, T20, and the soak). */
    public LedgerSliceStore store() {
        return store;
    }

    /** End tick of the newest deposited step. */
    public long ledgerTick() {
        return ledgerTick;
    }

    /** Whether the open slice is coarse (a fast step ran in it, so it closes on the next day boundary). */
    public boolean coarseOpen() {
        return coarseOpen;
    }

    public Counters counters() {
        return new Counters(steps, discontinuities, rejectedStamps, nearestFallbacks, clampedSpans, clampedRadii,
                refusedWatches, ignoredQueries, replacedHeights, nonFiniteInputs, skippedGaps, splitSteps);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Persistence hooks (T20): the cursor, the watched ring, then the slice store

    /** Writes the ledger. Returns {@code null} on success or the reason it failed (never throws). */
    public String encode(DataOutput out) {
        try {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(models);
            out.writeInt(grid.count());
            out.writeLong(ledgerTick);
            out.writeBoolean(coarseOpen);
            out.writeLong(ringSeq);
            for (int i = 0; i < RING_STEPS; i++) {
                out.writeLong(ringStart[i]);
                out.writeLong(ringEnd[i]);
            }
            out.writeInt(watched.size());
            for (Map.Entry<Integer, Watch> e : watched.entrySet()) {
                Watch w = e.getValue();
                out.writeInt(e.getKey());
                out.writeLong(w.until);
                out.writeLong(w.firstSeq);
                for (int i = 0; i < RING_STEPS; i++) {
                    out.writeFloat(w.liquid[i]);
                    out.writeFloat(w.solid[i]);
                    out.writeByte(w.convective[i]);
                    out.writeByte(w.drizzle[i]);
                }
            }
            long[] c = {steps, discontinuities, rejectedStamps, nearestFallbacks, clampedSpans, clampedRadii,
                    refusedWatches, ignoredQueries, replacedHeights, nonFiniteInputs, skippedGaps, splitSteps};
            out.writeInt(c.length);
            for (long v : c) out.writeLong(v);
            return store.encode(out);
        } catch (IOException | RuntimeException e) {
            return "precipitation ledger write failed: " + e;
        }
    }

    /**
     * Replaces this ledger's state with what {@link #encode} wrote. Returns {@code null} on success; on any failure the
     * reason, with the ledger unchanged (never throws).
     */
    public String decode(DataInput in) {
        return decode(in, () -> true);
    }

    /** A framed save also checks its boundary before the store commits the last part of the record. */
    String decode(DataInput in, BooleanSupplier atBoundary) {
        try {
            if (in.readInt() != MAGIC) return "not a precipitation ledger";
            if (in.readInt() != VERSION) return "unsupported precipitation ledger version";
            if (in.readInt() != models || in.readInt() != grid.count()) return "ledger dimensions differ";
            long tick = in.readLong();
            boolean coarse = in.readBoolean();
            long seq = in.readLong();
            if (seq < 0) return "ring sequence is negative";
            long[] rs = new long[RING_STEPS], re = new long[RING_STEPS];
            for (int i = 0; i < RING_STEPS; i++) {
                rs[i] = in.readLong();
                re[i] = in.readLong();
                if (re[i] < rs[i]) return "ring step ends before it starts";
            }
            int nw = in.readInt();
            if (nw < 0 || nw > MAX_WATCHED) return "watched count out of range";
            TreeMap<Integer, Watch> ws = new TreeMap<>();
            int prev = -1;
            for (int k = 0; k < nw; k++) {
                int cell = in.readInt();
                if (cell <= prev || cell >= models) return "watched cells not ascending or out of range";
                prev = cell;
                long until = in.readLong();
                long first = in.readLong();
                if (first < 0 || first > seq) return "watched history starts after the ring";
                Watch w = new Watch(until, first);
                for (int i = 0; i < RING_STEPS; i++) {
                    w.liquid[i] = in.readFloat();
                    w.solid[i] = in.readFloat();
                    w.convective[i] = in.readByte();
                    w.drizzle[i] = in.readByte();
                    if (!(w.liquid[i] >= 0) || !(w.solid[i] >= 0) || Float.isInfinite(w.liquid[i])
                            || Float.isInfinite(w.solid[i])) {
                        return "ring deposit is invalid";
                    }
                }
                ws.put(cell, w);
            }
            int nc = in.readInt();
            if (nc != COUNTERS) return "ledger counters have the wrong length";
            long[] c = new long[nc];
            for (int i = 0; i < nc; i++) c[i] = in.readLong();
            // The store refuses an open slice that starts after the ledger tick, before it changes anything.
            String reason = store.decode(in, tick, atBoundary);
            if (reason != null) return reason;
            ledgerTick = tick;
            coarseOpen = coarse;
            ringSeq = seq;
            // Only sequence zero establishes the beginning. Later saves may have evicted it.
            firstStep = seq > 0 && seq <= RING_STEPS ? rs[0] : Long.MIN_VALUE;
            System.arraycopy(rs, 0, ringStart, 0, RING_STEPS);
            System.arraycopy(re, 0, ringEnd, 0, RING_STEPS);
            watched.clear();
            watched.putAll(ws);
            viewSteps.clear();
            viewNextSeq = 0;
            // Gaps belong to the replaced run and are not part of the persisted record.
            gaps.clear();
            gapsDeclared = gapTicks = droppedGaps = 0;
            steps = c[0];
            discontinuities = c[1];
            rejectedStamps = c[2];
            nearestFallbacks = c[3];
            clampedSpans = c[4];
            clampedRadii = c[5];
            refusedWatches = c[6];
            ignoredQueries = c[7];
            replacedHeights = c[8];
            nonFiniteInputs = c[9];
            skippedGaps = c[10];
            splitSteps = c[11];
            return null;
        } catch (IOException | RuntimeException e) {
            return "precipitation ledger read failed: " + e;
        }
    }

    /** Whether two ledgers hold the same cursor, ring and retained slices (for the codec tests). */
    public boolean sameRecord(PrecipitationLedger o) {
        if (o == null || o.models != models || ledgerTick != o.ledgerTick || coarseOpen != o.coarseOpen
                || ringSeq != o.ringSeq || !Arrays.equals(ringStart, o.ringStart) || !Arrays.equals(ringEnd, o.ringEnd)
                || !watched.keySet().equals(o.watched.keySet())) {
            return false;
        }
        for (Map.Entry<Integer, Watch> e : watched.entrySet()) {
            Watch a = e.getValue(), b = o.watched.get(e.getKey());
            if (a.until != b.until || a.firstSeq != b.firstSeq || !Arrays.equals(a.liquid, b.liquid)
                    || !Arrays.equals(a.solid, b.solid) || !Arrays.equals(a.convective, b.convective)
                    || !Arrays.equals(a.drizzle, b.drizzle)) {
                return false;
            }
        }
        List<LedgerSlice> x = store.retained(), y = o.store.retained();
        if (x.size() != y.size() || store.openStartTick() != o.store.openStartTick()) return false;
        for (int i = 0; i < x.size(); i++) if (!x.get(i).sameValues(y.get(i))) return false;
        for (int m = 0; m < models; m++) {
            if (Double.doubleToRawLongBits(store.openLiquid(m)) != Double.doubleToRawLongBits(o.store.openLiquid(m))
                    || Double.doubleToRawLongBits(store.openSolid(m)) != Double.doubleToRawLongBits(o.store.openSolid(m))) {
                return false;
            }
        }
        return true;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Helpers

    /** Model cell of model-grid coordinates on face 0: WRAPPED wraps, BOUNDED returns −1 off the map. */
    private int modelCell(int mx, int mz) {
        if (wrapped) {
            mx = Math.floorMod(mx, res);
            mz = Math.floorMod(mz, res);
        } else if (mx < 0 || mz < 0 || mx >= res || mz >= res) {
            return -1;
        }
        return mz * res + mx;
    }

    private int clampedModelCell(int mx, int mz) {
        return Math.clamp(mz, 0, res - 1) * res + Math.clamp(mx, 0, res - 1);
    }

    private void touch(int m) {
        if (touched[m]) return;
        touched[m] = true;
        if (touchedCount == touchedList.length) touchedList = Arrays.copyOf(touchedList, 2 * touchedCount);
        touchedList[touchedCount++] = m;
    }

    /**
     * The touched model cells in ascending order: a scan of the flags when more than a 32nd of the grid is wet, a sort of
     * the list otherwise (the same set in the same order either way; T29p moved the switch from an 8th, where sorting
     * several thousand cells cost more than the scan).
     */
    private int[] touchedInOrder() {
        if (touchedCount > models / 32) {
            int[] out = new int[touchedCount];
            int k = 0;
            for (int m = 0; m < models; m++) if (touched[m]) out[k++] = m;
            return out;
        }
        int[] out = Arrays.copyOf(touchedList, touchedCount);
        Arrays.sort(out);
        return out;
    }

    private void clearStep() {
        for (int k = 0; k < touchedCount; k++) {
            int m = touchedList[k];
            touched[m] = false;
            stepRaw[m] = 0;
            stepConv[m] = 0;
            stepDrz[m] = 0;
            stepLiquid[m] = 0;
            stepSolid[m] = 0;
        }
        touchedCount = 0;
    }

    private double finiteDepth(double x) {
        if (Double.isNaN(x) || Double.isInfinite(x)) {
            nonFiniteInputs++;
            return 0;
        }
        return x > 0 ? x : 0;
    }

    private static double finiteOr(double x) {
        return Double.isFinite(x) ? x : 0;
    }
}
