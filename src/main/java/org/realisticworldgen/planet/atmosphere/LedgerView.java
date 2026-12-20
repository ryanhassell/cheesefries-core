package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PrecipitationSource;

import java.util.Arrays;
import java.util.List;

/**
 * An immutable, thread-safe picture of the precipitation ledger as it stood after one committed step (PHASE3-TASKS P3-2,
 * ATMOSPHERE-DESIGN 5.1). The atmosphere worker builds one with {@link PrecipitationLedger#view} after every commit and
 * publishes it through a volatile swap; the router, the river, canopy and snow consumers and the flash-flood triggers
 * read only this, never the mutable ledger, and the worker never waits on any of them.
 *
 * <p>What it holds: the retained closed slices (the existing immutable {@link LedgerSlice} records, shared with the
 * store, never copied), a sparse copy of the open slice, the watched ring as one {@link StepRecord} per step for the last
 * {@link PrecipitationLedger#RING_STEPS} steps (immutable and shared between consecutive views, so a new view adds one
 * record), the cells watched now, the declared {@link Gap}s, the compaction counters and the {@code runEpoch}.
 *
 * <p>{@link #interval} gives exactly the answer the ledger itself gives at the moment the view was taken, for every cell
 * and every interval (same arithmetic, same order, bit for bit): the mass of each slice is exact, a watched cell gets the
 * ring's timing inside a slice the ring covers, the rest is spread uniformly over the slice after any known dry
 * prefix. Ticks past {@link #ledgerTick()} are never answered: they count as
 * dry and make the result incomplete, and {@link #slice} of a slice that has not closed is {@code null}.
 *
 * <p>{@code runEpoch} counts how often the worker started a fresh ledger (a second spin-up after the weather clock moved
 * back, a payload that was refused and re-spun). When it changes, the retained slices of the earlier run are gone; a
 * {@link LedgerGapTracker} turns that change into a counted gap from {@link #priorClosedThrough()}.
 *
 * <p>Pure: imports only {@code java.*} and the planet package. Arrays inside the records are shared with the view and
 * must not be written to.
 */
public final class LedgerView implements PrecipitationSource.LedgerSource {
    /** The watched cells' deliveries in one ring step; {@code cells} is ascending, the arrays are parallel. */
    public record StepRecord(long seq, long startTick, long endTick, int[] cells, float[] liquid, float[] solid) {}

    /** Ticks the ledger lost water for (a failed step after the ledger began it); they count as dry. */
    public record Gap(long fromTick, long toTick, String reason) {}

    /** Compaction and gap totals of the ledger run; in memory only (the ledger's codec is unchanged). */
    public record Counters(long compactions, long compactedSlices, long compactionBlocked, long gapsDeclared,
                           long gapTicks, long droppedGaps) {}

    private final long runEpoch;
    private final long priorClosedThrough;
    private final int models;
    private final int atmosCells;
    private final long ledgerTick;
    private final long firstStep;
    private final long openStart;
    private final List<LedgerSlice> slices;
    private final int[] openCells;
    private final double[] openLiquid;
    private final double[] openSolid;
    private final StepRecord[] steps;
    private final int[] watched;
    private final List<Gap> gaps;
    private final Counters counters;

    LedgerView(long runEpoch, long priorClosedThrough, int models, int atmosCells, long ledgerTick,
               List<LedgerSlice> slices, LedgerSliceStore.OpenSlice open, StepRecord[] steps, int[] watched,
               List<Gap> gaps, Counters counters) {
        this(runEpoch, priorClosedThrough, models, atmosCells, ledgerTick,
                steps.length != 0 && steps[0].seq() == 0 ? steps[0].startTick() : Long.MIN_VALUE,
                slices, open, steps, watched, gaps, counters);
    }

    LedgerView(long runEpoch, long priorClosedThrough, int models, int atmosCells, long ledgerTick, long firstStep,
               List<LedgerSlice> slices, LedgerSliceStore.OpenSlice open, StepRecord[] steps, int[] watched,
               List<Gap> gaps, Counters counters) {
        this.runEpoch = runEpoch;
        this.priorClosedThrough = priorClosedThrough;
        this.models = models;
        this.atmosCells = atmosCells;
        this.ledgerTick = ledgerTick;
        this.firstStep = firstStep;
        this.slices = List.copyOf(slices);
        this.openStart = open.startTick();
        this.openCells = open.cells();
        this.openLiquid = open.liquid();
        this.openSolid = open.solid();
        this.steps = steps;
        this.watched = watched;
        this.gaps = List.copyOf(gaps);
        this.counters = counters;
    }

    public long runEpoch() { return runEpoch; }

    /** The previous run's last closed tick when this view began a new run, else {@link Long#MIN_VALUE}. */
    public long priorClosedThrough() { return priorClosedThrough; }

    public int modelCells() { return models; }

    public int atmosCells() { return atmosCells; }

    /** End tick of the newest deposited step (including the run-ahead); nothing is answered past it. */
    @Override
    public long ledgerTick() { return ledgerTick; }

    /** The tick through which every slice has closed (the open slice's start). */
    @Override
    public long closedThrough() { return openStart; }

    /** Start of the oldest retained slice, or {@link #closedThrough()} when none is retained: the first tick answered. */
    public long firstRetainedTick() { return slices.isEmpty() ? openStart : slices.get(0).startTick(); }

    /** The retained closed slices, oldest first (immutable list of the store's immutable records). */
    public List<LedgerSlice> slices() { return slices; }

    public List<StepRecord> steps() { return List.of(steps); }

    /** The model cells watched when the view was taken, ascending. */
    public int[] watchedCells() { return watched.clone(); }

    public boolean watched(int modelCell) { return Arrays.binarySearch(watched, modelCell) >= 0; }

    public List<Gap> gaps() { return gaps; }

    public Counters counters() { return counters; }

    /** How many ticks of {@code [fromTick, toTick)} lie inside a declared gap (they were credited dry). */
    public long gapTicks(long fromTick, long toTick) {
        long sum = 0;
        for (Gap g : gaps) {
            long lo = Math.max(fromTick, g.fromTick()), hi = Math.min(toTick, g.toTick());
            if (hi > lo) sum += hi - lo;
        }
        return sum;
    }

    @Override
    public LedgerSlice slice(long sliceStartTick) {
        for (LedgerSlice s : slices) if (s.startTick() == sliceStartTick) return s;
        return null;
    }

    @Override
    public LedgerDay day(int weatherDay) {
        return LedgerSliceStore.dayOf(slices, atmosCells, weatherDay);
    }

    /** A watched cell's ring history: the newest contiguous run of steps in which it was recorded. */
    private static final class Ring {
        final long[] start, end;
        final float[] liquid, solid;

        Ring(int n) {
            start = new long[n];
            end = new long[n];
            liquid = new float[n];
            solid = new float[n];
        }

        /** {@code Σ value·overlap/stepSpan} over the steps that overlap {@code [lo, hi)}. */
        double sum(long lo, long hi, boolean liq) {
            double sum = 0;
            for (int i = 0; i < start.length; i++) {
                long s = start[i], e = end[i];
                long a = Math.max(lo, s), b = Math.min(hi, e);
                if (b <= a || e <= s) continue;
                double v = liq ? liquid[i] : solid[i];
                if (v == 0) continue;
                sum += v * ((double) (b - a) / (double) (e - s));
            }
            return sum;
        }
    }

    private Ring ringOf(int modelCell) {
        if (Arrays.binarySearch(watched, modelCell) < 0) return null;
        int n = steps.length;
        int first = n;
        for (int i = n - 1; i >= 0; i--) {
            if (Arrays.binarySearch(steps[i].cells(), modelCell) < 0) break;
            first = i;
        }
        Ring r = new Ring(n - first);
        for (int i = first; i < n; i++) {
            int k = Arrays.binarySearch(steps[i].cells(), modelCell);
            r.start[i - first] = steps[i].startTick();
            r.end[i - first] = steps[i].endTick();
            r.liquid[i - first] = steps[i].liquid()[k];
            r.solid[i - first] = steps[i].solid()[k];
        }
        return r;
    }

    /**
     * Delivered precipitation of one model cell over {@code [fromTick, toTick)}, equal to the ledger's own
     * {@link PrecipitationLedger#interval} when the view was taken. {@code complete} is false for any part past
     * {@link #ledgerTick()}, before the oldest retained slice, or in a slice no longer retained: that part counts as dry.
     */
    @Override
    public CellPrecipitation interval(int modelCell, long fromTick, long toTick) {
        if (modelCell < 0 || modelCell >= models) return new CellPrecipitation(0, 0, false, false);
        if (toTick <= fromTick) return CellPrecipitation.DRY;
        Ring w = ringOf(modelCell);
        long ringFrom = w == null || w.start.length == 0 ? Long.MAX_VALUE : w.start[0];
        long ringTo = steps.length == 0 ? Long.MIN_VALUE : steps[steps.length - 1].endTick();
        double liquid = 0, solid = 0;
        long covered = 0;
        boolean timed = true;
        for (LedgerSlice s : slices) {
            long lo = Math.max(fromTick, s.startTick()), hi = Math.min(toTick, s.endTick());
            if (hi <= lo) continue;
            covered += hi - lo;
            int k = Arrays.binarySearch(s.cells(), modelCell);
            if (k < 0) continue;
            double sl = s.liquid()[k], ss = s.solid()[k];
            long start = deliveryStart(s.startTick(), s.endTick(), firstStep, gaps);
            boolean ring = w != null && start >= ringFrom && s.endTick() <= ringTo;
            double[] part = split(w, ring, sl, ss, start, s.endTick(), Math.max(lo, start), hi);
            liquid += part[0];
            solid += part[1];
            if (part[2] != 0) timed = false;
        }
        long open = openStart;
        if (ledgerTick > open) {
            long lo = Math.max(fromTick, open), hi = Math.min(toTick, ledgerTick);
            if (hi > lo) {
                covered += hi - lo;
                int k = Arrays.binarySearch(openCells, modelCell);
                double ol = k < 0 ? 0.0 : openLiquid[k], os = k < 0 ? 0.0 : openSolid[k];
                if (ol > 0 || os > 0) {
                    long start = deliveryStart(open, ledgerTick, firstStep, gaps);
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
     * A retry starts a fresh ledger inside an aligned slice. The discarded prefix counts as dry,
     * so only the remaining ticks share the retry's water. Sequence zero survives a reload in the
     * existing ring. A later first visible step may reflect eviction and cannot establish a gap.
     * Never trim earlier slices merged into a compacted day.
     */
    static long deliveryStart(long start, long end, long firstStep, List<Gap> gaps) {
        if (firstStep > start && firstStep < end && firstStep - start < LedgerSliceStore.SLICE_TICKS) {
            return firstStep;
        }
        if (gaps.isEmpty()) return start;
        long from = start;
        for (Gap gap : gaps) {
            if (gap.fromTick() <= from && gap.toTick() > from && gap.toTick() < end) from = gap.toTick();
        }
        return from;
    }

    private static double[] split(Ring w, boolean ring, double sliceLiquid, double sliceSolid, long start, long end,
                                  long lo, long hi) {
        if (hi <= lo) return new double[3];
        double uniform = (double) (hi - lo) / (double) (end - start);
        double l = sliceLiquid * uniform, s = sliceSolid * uniform;
        boolean usedUniform = false;
        if (sliceLiquid > 0) {
            double total = ring ? w.sum(start, end, true) : 0;
            if (total > 0) l = sliceLiquid * (w.sum(lo, hi, true) / total);
            else usedUniform = true;
        }
        if (sliceSolid > 0) {
            double total = ring ? w.sum(start, end, false) : 0;
            if (total > 0) s = sliceSolid * (w.sum(lo, hi, false) / total);
            else usedUniform = true;
        }
        return new double[] {l, s, usedUniform ? 1 : 0};
    }
}
