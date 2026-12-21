package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Year;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * The precipitation ledger in slices (ATMOSPHERE-DESIGN 5.1, task T34, phase-1 shadow run). Deposits are written once,
 * at production, into an open slice; closing the slice makes an immutable {@link LedgerSlice}; a day is the ordered sum
 * of its slices, so no separate accumulator can disagree with them.
 *
 * <p>Retention: each consumer registers and acknowledges a slice only after its own state is saved past the slice's
 * end. A slice is dropped once every registered consumer has acknowledged through its end. With no consumer
 * registered only the newest {@code keepWithoutConsumers} slices are kept. {@link #atCapacity} is the signal for the
 * worker to wait; it never drops an unacknowledged slice.
 *
 * <p>Ticks may be negative (the 8-day spin-up starts before tick 0, 3.5): slice and day alignment use {@code floorDiv}
 * and {@code floorMod}, so slice {@code [−24,000, 0)} is weather day −1. A forward gap in the record is bridged by
 * {@link #skipTo}, which moves an empty open slice forward and counts the gap; the ticks it skips belong to no slice,
 * so the days they touch are never whole and {@link #share} reports them incomplete.
 *
 * <p>Bad input never throws. Non-finite or out-of-range numbers are clamped (or the sample is ignored) and counted, and
 * {@link #close} rejects a bad boundary by returning {@code null} and counting it. Pure: imports only {@code java.*} and
 * {@code org.realisticworldgen.planet.*}. Not thread-safe: the atmosphere worker owns the store.
 *
 * <p>Cost: the open slice holds dense {@code double} accumulators per model cell and per atmos cell, and every closed
 * slice keeps six dense float means per atmos cell. {@link LedgerSlice#bytes()} is the retained-memory rule the
 * {@link #atCapacity} bound uses.
 */
public final class LedgerSliceStore {
    /** Ticks in a normal slice: 12 steps of 100 ticks, 60 seconds, 20 slices a day (5.1, 1.1). */
    public static final long SLICE_TICKS = 1_200L;
    /** Ticks in a weather day; a coarse slice may cover a whole day and never more. */
    public static final long DAY_TICKS = Year.TICKS_A_DAY;
    /** Slices kept when no consumer is registered (5.1). */
    public static final int DEFAULT_KEEP_WITHOUT_CONSUMERS = 6;
    /** Retained slices at which {@link #atCapacity} trips (5.1). */
    public static final int MAX_SLICES = 64;
    /**
     * Retained slices at which an enabled compaction starts (PHASE3-TASKS P3-2): the oldest complete day of retained
     * slices that no registered consumer's cursor lies inside is merged into one coarse day slice.
     */
    public static final int COMPACT_AT = 48;
    /** Retained array bytes at which {@link #atCapacity} trips (5.1): 48 MiB. */
    public static final long MAX_BYTES = 48L * 1_048_576L;

    /** Largest deposit of one cell in one slice, in ledger mm. A sanity clamp, far above any physical day. */
    static final double MAX_DEPOSIT = 100_000.0;
    /** Clamp range for the slice-mean state (°C, m/s, fractions). */
    static final double MAX_TEMP = 100.0;
    static final double MAX_WIND = 100.0;

    /** Sizes the constructor accepts; the planet maximum is 6 × 1024² model cells. */
    static final int MAX_MODEL_CELLS = 6 * 1024 * 1024;
    static final int MAX_ATMOS_CELLS = 6 * 1024 * 1024;
    static final int MAX_KEEP = 1 << 20;

    static final int MAX_CONSUMERS = 4_096;
    static final int MAX_DECODE_SLICES = 4_096;
    static final long MAX_DECODE_BYTES = 256L * 1_048_576L;

    private static final int MAGIC = 0x4C445331;
    private static final int VERSION = 1;
    private static final int MEANS = 6;

    /** Delivered water over an interval: {@code complete} is false when retained slices do not cover all of it. */
    public record Delivered(double liquid, double solid, boolean complete) {}

    /** Counts of inputs the store refused, clamped or dropped; the worker reports them in the soak. */
    public record Counters(long rejectedCloses, long ignoredInputs, long clampedValues, long droppedSlices,
                           long rejectedDecodes, long skippedGaps, long skippedTicks) {}

    private final int modelCells;
    private final int atmosCells;
    private final int keepWithoutConsumers;

    private final double[] openLiquid;
    private final double[] openSolid;
    private final long[] openTicks;
    private final double[] sumTs;
    private final double[] sumRh;
    private final double[] sumVx;
    private final double[] sumVz;
    private final double[] sumSun;
    private final double[] sumCloudLow;
    private long openStart;
    /** True once anything has been accepted into the open slice (deposits or means). */
    private boolean openDirty;
    private long pruneThrough = Long.MAX_VALUE;
    private boolean prunePending;

    private final ArrayDeque<LedgerSlice> slices = new ArrayDeque<>();
    private final Collection<LedgerSlice> slicesView = Collections.unmodifiableCollection(slices);
    private final Map<String, Long> consumers = new LinkedHashMap<>();
    private long retainedBytes;
    /** Retained slices at which compaction starts; 0 (the default) leaves compaction off. */
    private int compactAt;
    private long compactions, compactedSlices, compactionBlocked;
    /** Model cells that may be wet in the open slice, tracked on the first positive deposit. */
    private int[] openTouched = new int[256];
    private int openTouchedCount;

    private long rejectedCloses;
    private long ignoredInputs;
    private long clampedValues;
    private long droppedSlices;
    private long rejectedDecodes;
    private long skippedGaps;
    private long skippedTicks;

    /** A store whose first slice starts at tick 0, keeping {@link #DEFAULT_KEEP_WITHOUT_CONSUMERS} slices. */
    public LedgerSliceStore(int modelCells, int atmosCells) {
        this(modelCells, atmosCells, 0L, DEFAULT_KEEP_WITHOUT_CONSUMERS);
    }

    /**
     * @param firstTick start of the first open slice, floored to a slice boundary ({@code floorDiv}, so negative ticks
     *                  floor toward minus infinity); a tick off the boundary is counted as a clamp
     */
    public LedgerSliceStore(int modelCells, int atmosCells, long firstTick, int keepWithoutConsumers) {
        int m = Math.clamp(modelCells, 1, MAX_MODEL_CELLS);
        int a = Math.clamp(atmosCells, 1, MAX_ATMOS_CELLS);
        int keep = Math.clamp(keepWithoutConsumers, 0, MAX_KEEP);
        if (m != modelCells || a != atmosCells || keep != keepWithoutConsumers) clampedValues++;
        this.modelCells = m;
        this.atmosCells = a;
        this.keepWithoutConsumers = keep;

        long aligned = Math.floorDiv(firstTick, SLICE_TICKS) * SLICE_TICKS;
        if (aligned != firstTick) clampedValues++;
        this.openStart = aligned;

        this.openLiquid = new double[m];
        this.openSolid = new double[m];
        this.openTicks = new long[a];
        this.sumTs = new double[a];
        this.sumRh = new double[a];
        this.sumVx = new double[a];
        this.sumVz = new double[a];
        this.sumSun = new double[a];
        this.sumCloudLow = new double[a];
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Writing the open slice

    /**
     * Adds a deposit to the open slice. A negative or NaN value counts as 0, a value above {@link #MAX_DEPOSIT} is
     * clamped, and a model cell outside the store is ignored; each case is counted.
     */
    public void add(int modelCell, double liquid, double solid) {
        if (modelCell < 0 || modelCell >= modelCells) {
            ignoredInputs++;
            return;
        }
        liquid = deposit(liquid);
        solid = deposit(solid);
        // The save omits empty cells. Counting dry writes as deposits made skipTo
        // disagree after reload and grew openTouched on every write to a dry cell.
        if (liquid == 0.0 && solid == 0.0) return;
        if (openLiquid[modelCell] == 0.0 && openSolid[modelCell] == 0.0) trackOpen(modelCell);
        openLiquid[modelCell] += liquid;
        openSolid[modelCell] += solid;
        openDirty = true;
    }

    private void trackOpen(int modelCell) {
        if (openTouchedCount == openTouched.length) openTouched = Arrays.copyOf(openTouched, 2 * openTouchedCount);
        openTouched[openTouchedCount++] = modelCell;
    }

    /**
     * Adds {@code ticks} ticks of atmos-cell state to the open slice's tick-weighted sums. A sample with a non-finite
     * value, a non-positive tick count or a cell outside the store is ignored and counted; the ranges of the other
     * values are clamped and counted.
     */
    public void addMeans(int atmosCell, int ticks, double ts, double rh, double vx, double vz, double sun,
                         double cloudLow) {
        if (atmosCell < 0 || atmosCell >= atmosCells || ticks <= 0
                || !Double.isFinite(ts) || !Double.isFinite(rh) || !Double.isFinite(vx) || !Double.isFinite(vz)
                || !Double.isFinite(sun) || !Double.isFinite(cloudLow)) {
            ignoredInputs++;
            return;
        }
        double t = clampTo(ts, -MAX_TEMP, MAX_TEMP);
        double h = clampTo(rh, 0.0, AtmosMath.RH_MAX);
        double x = clampTo(vx, -MAX_WIND, MAX_WIND);
        double z = clampTo(vz, -MAX_WIND, MAX_WIND);
        double s = clampTo(sun, 0.0, 1.0);
        double c = clampTo(cloudLow, 0.0, 1.0);
        double w = ticks;
        openDirty = true;
        openTicks[atmosCell] += ticks;
        sumTs[atmosCell] += w * t;
        sumRh[atmosCell] += w * h;
        sumVx[atmosCell] += w * x;
        sumVz[atmosCell] += w * z;
        sumSun[atmosCell] += w * s;
        sumCloudLow[atmosCell] += w * c;
    }

    /**
     * Closes the open slice at {@code endTick}, retains it, and starts the next open slice there. Returns {@code null}
     * and counts the call when {@code endTick} is not a multiple of {@link #SLICE_TICKS}, is not after the open slice's
     * start, or would cross a weather-day boundary (coarse slices end at a day boundary, 5.1).
     */
    public LedgerSlice close(long endTick) {
        long start = openStart;
        if (endTick <= start || Math.floorMod(endTick, SLICE_TICKS) != 0
                || Math.floorDiv(start, DAY_TICKS) != Math.floorDiv(endTick - 1, DAY_TICKS)) {
            rejectedCloses++;
            return null;
        }

        int nnz = 0;
        for (int i = 0; i < modelCells; i++) {
            if (wet(i)) nnz++;
        }
        int[] cells = new int[nnz];
        float[] liquid = new float[nnz];
        float[] solid = new float[nnz];
        int k = 0;
        for (int i = 0; i < modelCells; i++) {
            if (!wet(i)) continue;
            cells[k] = i;
            liquid[k] = (float) openLiquid[i];
            solid[k] = (float) openSolid[i];
            k++;
        }

        float[] mTs = new float[atmosCells];
        float[] mRh = new float[atmosCells];
        float[] mVx = new float[atmosCells];
        float[] mVz = new float[atmosCells];
        float[] mSun = new float[atmosCells];
        float[] mCloud = new float[atmosCells];
        for (int a = 0; a < atmosCells; a++) {
            long t = openTicks[a];
            if (t <= 0) {
                mTs[a] = Float.NaN;
                mRh[a] = Float.NaN;
                mVx[a] = Float.NaN;
                mVz[a] = Float.NaN;
                mSun[a] = Float.NaN;
                mCloud[a] = Float.NaN;
                continue;
            }
            double w = t;
            mTs[a] = (float) (sumTs[a] / w);
            mRh[a] = (float) (sumRh[a] / w);
            mVx[a] = (float) (sumVx[a] / w);
            mVz[a] = (float) (sumVz[a] / w);
            mSun[a] = (float) (sumSun[a] / w);
            mCloud[a] = (float) (sumCloudLow[a] / w);
        }

        LedgerSlice slice = new LedgerSlice(start, endTick, cells, liquid, solid, mTs, mRh, mVx, mVz, mSun, mCloud);
        resetOpen();
        openStart = endTick;
        slices.addLast(slice);
        retainedBytes += slice.bytes();
        // A catch-up close ending before this step is already safe to keep.
        if (endTick <= pruneThrough) prune();
        else prunePending = true;
        return slice;
    }

    /**
     * Moves an empty open slice forward to start at {@code tick}, leaving the ticks between its old start and
     * {@code tick} in no slice (a gap in the record; counted in {@link Counters#skippedGaps} and
     * {@link Counters#skippedTicks}). Returns false and counts a rejected close, changing nothing, when {@code tick} is
     * not a slice boundary, is not after the open slice's start, or the open slice already holds deposits or means.
     */
    public boolean skipTo(long tick) {
        if (tick <= openStart || Math.floorMod(tick, SLICE_TICKS) != 0 || openDirty) {
            rejectedCloses++;
            return false;
        }
        skippedGaps++;
        skippedTicks += tick - openStart;
        openStart = tick;
        return true;
    }

    /** Whether the open slice holds no deposits and no means yet. */
    public boolean openEmpty() {
        return !openDirty;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Consumers and retention

    /**
     * Registers a consumer whose state is consumed through {@code cursor} (negative during spin-up is fine).
     * Re-registering replaces its position.
     */
    public void register(String consumer, long cursor) {
        if (consumer == null) {
            ignoredInputs++;
            return;
        }
        consumers.put(consumer, cursor);
        prune();
    }

    /**
     * Records that {@code consumer} has saved its state through {@code throughTick}. The position only moves forward. An
     * unregistered consumer is ignored and counted.
     */
    public void acknowledge(String consumer, long throughTick) {
        Long current = consumer == null ? null : consumers.get(consumer);
        if (current == null) {
            ignoredInputs++;
            return;
        }
        if (throughTick > current) consumers.put(consumer, throughTick);
        prune();
    }

    /** True when the worker should wait: 64 retained slices, or 48 MiB of retained arrays. */
    public boolean atCapacity() {
        return slices.size() >= MAX_SLICES || retainedBytes >= MAX_BYTES;
    }

    // The worker can reject a step even after it closes a slice. Until it accepts
    // the result, keep the old head and do not merge the tentative tail into a day.
    // On failure adoptFrom needs the original boundaries to exclude just that tail.
    LedgerSliceStore beginStep(long startTick) {
        if (pruneThrough != Long.MAX_VALUE) throw new IllegalStateException("ledger step already in progress");
        pruneThrough = startTick;
        return this;
    }

    void finishStep(boolean accepted) {
        boolean due = prunePending;
        pruneThrough = Long.MAX_VALUE;
        prunePending = false;
        if (accepted && due) prune();
    }

    private void prune() {
        if (consumers.isEmpty()) {
            while (slices.size() > keepWithoutConsumers) dropHead();
            return;
        }
        long minAck = Long.MAX_VALUE;
        for (long ack : consumers.values()) minAck = Math.min(minAck, ack);
        while (!slices.isEmpty() && slices.peekFirst().endTick() <= minAck) dropHead();
        compact();
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Compaction (P3-2): a stalled consumer never makes the worker wait

    /**
     * Turns compaction on at {@code retainedSlices} retained slices ({@link #COMPACT_AT} in the service); 0 turns it off,
     * which is the default so the plain store keeps every slice until it is acknowledged. When on, a store holding
     * {@code retainedSlices} or more merges the oldest complete day it may (see {@link #compact}) into one coarse day
     * slice, again and again until it is below the mark or no day may be merged.
     */
    public void setCompactionAt(int retainedSlices) {
        compactAt = Math.max(0, retainedSlices);
        prune();
    }

    public boolean compactionEnabled() { return compactAt > 0; }

    /**
     * Merges the oldest complete weather day of retained slices into one coarse slice {@code [dayStart, dayEnd)} while at
     * least {@code compactAt} slices are retained. A day may be merged when all its slices are retained and contiguous,
     * there are at least two of them, and no registered consumer's cursor lies strictly inside it (a cursor at the day's
     * start or at or past its end spans nothing); a consumer whose cursor lies inside the day keeps its slices exact, and
     * the next whole day is merged instead. The merged slice holds, per cell, the ordered {@code double} sum of the day's
     * slice deposits rounded once to {@code float32} (what {@link #day} reports, rounded the way {@link #close} rounds
     * its own accumulators) and the tick-weighted mean state; mass is kept, sub-day timing for that day is lost. It is
     * counted. Nothing here waits, blocks or drops water, whatever the consumers do.
     */
    private void compact() {
        while (compactAt > 0 && slices.size() >= compactAt) {
            if (!compactOldestDay()) {
                compactionBlocked++;
                return;
            }
        }
    }

    private boolean compactOldestDay() {
        List<LedgerSlice> all = new ArrayList<>(slices);
        int i = 0;
        while (i < all.size()) {
            long dayStart = Math.floorDiv(all.get(i).startTick(), DAY_TICKS) * DAY_TICKS;
            long dayEnd = dayStart + DAY_TICKS;
            int j = i;
            long expect = dayStart;
            boolean whole = all.get(i).startTick() == dayStart;
            while (j < all.size() && all.get(j).startTick() < dayEnd) {
                if (all.get(j).startTick() != expect) whole = false;
                expect = all.get(j).endTick();
                j++;
            }
            whole = whole && expect == dayEnd && j - i >= 2;
            if (whole && !cursorInside(dayStart, dayEnd)) {
                List<LedgerSlice> of = new ArrayList<>(all.subList(i, j));
                LedgerSlice merged = merge(of, dayStart, dayEnd);
                List<LedgerSlice> next = new ArrayList<>(all.size() - (j - i) + 1);
                next.addAll(all.subList(0, i));
                next.add(merged);
                next.addAll(all.subList(j, all.size()));
                slices.clear();
                slices.addAll(next);
                retainedBytes = 0;
                for (LedgerSlice s : slices) retainedBytes += s.bytes();
                compactions++;
                compactedSlices += of.size();
                return true;
            }
            i = j;
        }
        return false;
    }

    private boolean cursorInside(long dayStart, long dayEnd) {
        for (long cursor : consumers.values()) {
            if (cursor > dayStart && cursor < dayEnd) return true;
        }
        return false;
    }

    private LedgerSlice merge(List<LedgerSlice> of, long start, long end) {
        TreeMap<Integer, double[]> acc = new TreeMap<>();
        for (LedgerSlice s : of) {
            int[] cells = s.cells();
            for (int k = 0; k < cells.length; k++) {
                double[] v = acc.computeIfAbsent(cells[k], key -> new double[2]);
                v[0] += s.liquid()[k];
                v[1] += s.solid()[k];
            }
        }
        int n = acc.size();
        int[] cells = new int[n];
        float[] liquid = new float[n];
        float[] solid = new float[n];
        int k = 0;
        for (Map.Entry<Integer, double[]> e : acc.entrySet()) {
            cells[k] = e.getKey();
            liquid[k] = (float) e.getValue()[0];
            solid[k] = (float) e.getValue()[1];
            k++;
        }
        return new LedgerSlice(start, end, cells, liquid, solid,
                floatMean(of, LedgerSlice::meanTs), floatMean(of, LedgerSlice::meanRh), floatMean(of, LedgerSlice::meanVx),
                floatMean(of, LedgerSlice::meanVz), floatMean(of, LedgerSlice::meanSun),
                floatMean(of, LedgerSlice::meanCloudLow));
    }

    private float[] floatMean(List<LedgerSlice> of, Function<LedgerSlice, float[]> pick) {
        double[] d = dayMean(of, pick, atmosCells);
        float[] out = new float[d.length];
        for (int a = 0; a < out.length; a++) out[a] = (float) d[a];   // NaN stays NaN: no slice sampled the cell
        return out;
    }

    /** Compactions done, slices merged away, and times the mark was reached with no day that could be merged. */
    public record CompactionCounters(long compactions, long compactedSlices, long blocked) {}

    public CompactionCounters compactionCounters() {
        return new CompactionCounters(compactions, compactedSlices, compactionBlocked);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Carrying a run over a failed step (P3-2)

    /**
     * Takes over {@code old}'s retained slices, consumer positions and counters into this store (a fresh store whose open
     * slice is empty, built for the same dimensions) that END AT OR BEFORE {@code cut} (the failed step's start): a slice
     * the failed attempt closed (it ends past {@code cut}) still holds that attempt's water, so it is dropped with the
     * old open slice (none of them was ever published: a failed step publishes no view). The ticks from the earliest
     * dropped slice's start (or the old open start when none was dropped) up to this store's open start are bridged
     * with empty dry slices (per weather day), so no day the old run closed has a hole. The dropped water is NOT carried:
     * the caller declares {@code [returned tick, cut)} a gap. Returns that gap start, or {@link Long#MAX_VALUE} (and
     * changes nothing) when the stores differ in size, this store already holds slices or deposits, or a carried slice
     * would end after this store's open start.
     */
    long adoptFrom(LedgerSliceStore old, long cut) {
        if (old == this || old.modelCells != modelCells || old.atmosCells != atmosCells || !slices.isEmpty()
                || openDirty) {
            return Long.MAX_VALUE;
        }
        List<LedgerSlice> carried = new ArrayList<>();
        long gapStart = old.openStart;
        for (LedgerSlice s : old.slices) {
            if (s.endTick() <= cut) carried.add(s);
            else gapStart = Math.min(gapStart, s.startTick());
        }
        for (LedgerSlice s : carried) {
            if (s.endTick() > openStart) return Long.MAX_VALUE;
        }
        slices.addAll(carried);
        retainedBytes = 0;
        for (LedgerSlice s : carried) retainedBytes += s.bytes();
        consumers.putAll(old.consumers);
        compactAt = old.compactAt;
        compactions = old.compactions;
        compactedSlices = old.compactedSlices;
        compactionBlocked = old.compactionBlocked;
        droppedSlices = old.droppedSlices;
        rejectedCloses = old.rejectedCloses;
        ignoredInputs = old.ignoredInputs;
        clampedValues += old.clampedValues;
        skippedGaps = old.skippedGaps;
        skippedTicks = old.skippedTicks;
        long from = gapStart;
        while (from < openStart) {
            long to = Math.min(openStart, (Math.floorDiv(from, DAY_TICKS) + 1) * DAY_TICKS);
            float[] nan = new float[atmosCells];
            Arrays.fill(nan, Float.NaN);
            LedgerSlice dry = new LedgerSlice(from, to, new int[0], new float[0], new float[0], nan, nan.clone(),
                    nan.clone(), nan.clone(), nan.clone(), nan.clone());
            slices.addLast(dry);
            retainedBytes += dry.bytes();
            from = to;
        }
        prune();
        return gapStart;
    }

    /** A copy of the consumer positions (the router's registrations), in registration order. */
    public Map<String, Long> consumersSnapshot() {
        return new LinkedHashMap<>(consumers);
    }

    /**
     * Sparse snapshot of the open slice: the model cells whose liquid or solid is above zero, ascending, with the
     * unrounded {@code double} accumulators. Fresh arrays. Cost is the number of cells touched since the slice opened.
     */
    public OpenSlice openSnapshot() {
        int n = openTouchedCount;
        int[] cells = Arrays.copyOf(openTouched, n);
        Arrays.sort(cells);
        int u = 0;
        for (int i = 0; i < n; i++) {
            if (i > 0 && cells[i] == cells[i - 1]) continue;
            cells[u++] = cells[i];
        }
        int w = 0;
        int[] keep = new int[u];
        double[] l = new double[u];
        double[] sd = new double[u];
        for (int i = 0; i < u; i++) {
            double ol = openLiquid[cells[i]], os = openSolid[cells[i]];
            if (ol > 0 || os > 0) {
                keep[w] = cells[i];
                l[w] = ol;
                sd[w] = os;
                w++;
            }
        }
        // Collapse the tracking list to its distinct cells so it stays bounded.
        System.arraycopy(cells, 0, openTouched, 0, u);
        openTouchedCount = u;
        return new OpenSlice(openStart, Arrays.copyOf(keep, w), Arrays.copyOf(l, w), Arrays.copyOf(sd, w));
    }

    /** The open slice's wet cells (see {@link #openSnapshot}); {@code startTick} is the open slice's start. */
    public record OpenSlice(long startTick, int[] cells, double[] liquid, double[] solid) {}

    private void dropHead() {
        LedgerSlice dropped = slices.pollFirst();
        retainedBytes -= dropped.bytes();
        droppedSlices++;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Reading

    /**
     * The sum of the retained slices of weather day {@code d}, or {@code null} when the day is not fully covered by
     * retained slices (a slice was dropped, a gap was skipped, or the day has not closed yet). Negative days are the
     * spin-up days before tick 0.
     */
    public LedgerDay day(int d) {
        return dayOf(slices, atmosCells, d);
    }

    /**
     * The ordered {@code double} sum of the slices of weather day {@code d} in {@code retained} (oldest first), or
     * {@code null} when they do not cover the whole day without a hole. The one implementation behind {@link #day} and
     * the published ledger view, so the two cannot disagree.
     */
    static LedgerDay dayOf(Collection<LedgerSlice> retained, int atmosCells, int d) {
        long from = (long) d * DAY_TICKS;
        long to = from + DAY_TICKS;
        List<LedgerSlice> of = new ArrayList<>();
        long expect = from;
        for (LedgerSlice s : retained) {
            if (s.endTick() <= from) continue;
            if (s.startTick() >= to) break;
            if (s.startTick() != expect) return null;
            of.add(s);
            expect = s.endTick();
        }
        if (of.isEmpty() || expect != to) return null;

        TreeMap<Integer, double[]> acc = new TreeMap<>();
        for (LedgerSlice s : of) {
            int[] cells = s.cells();
            for (int k = 0; k < cells.length; k++) {
                double[] v = acc.computeIfAbsent(cells[k], key -> new double[2]);
                v[0] += s.liquid()[k];
                v[1] += s.solid()[k];
            }
        }
        int n = acc.size();
        int[] cells = new int[n];
        double[] liquid = new double[n];
        double[] solid = new double[n];
        int k = 0;
        for (Map.Entry<Integer, double[]> e : acc.entrySet()) {
            cells[k] = e.getKey();
            liquid[k] = e.getValue()[0];
            solid[k] = e.getValue()[1];
            k++;
        }
        return new LedgerDay(d, from, to, of.size(), cells, liquid, solid,
                dayMean(of, LedgerSlice::meanTs, atmosCells), dayMean(of, LedgerSlice::meanRh, atmosCells),
                dayMean(of, LedgerSlice::meanVx, atmosCells), dayMean(of, LedgerSlice::meanVz, atmosCells),
                dayMean(of, LedgerSlice::meanSun, atmosCells), dayMean(of, LedgerSlice::meanCloudLow, atmosCells));
    }

    private static double[] dayMean(List<LedgerSlice> of, Function<LedgerSlice, float[]> pick, int atmosCells) {
        double[] num = new double[atmosCells];
        double[] den = new double[atmosCells];
        for (LedgerSlice s : of) {
            float[] m = pick.apply(s);
            double w = s.durationTicks();
            for (int a = 0; a < atmosCells; a++) {
                float v = m[a];
                if (Float.isNaN(v)) continue;
                num[a] += (double) v * w;
                den[a] += w;
            }
        }
        double[] out = new double[atmosCells];
        for (int a = 0; a < atmosCells; a++) {
            out[a] = den[a] > 0 ? num[a] / den[a] : Double.NaN;
        }
        return out;
    }

    /**
     * The liquid and solid delivered to one model cell over {@code [from, to)}: each overlapping retained slice's value
     * times its overlap fraction. {@code complete} says whether retained slices cover the whole interval. The open
     * slice is not counted.
     */
    public Delivered share(int modelCell, long from, long to) {
        if (modelCell < 0 || modelCell >= modelCells) {
            ignoredInputs++;
            return new Delivered(0.0, 0.0, false);
        }
        if (to <= from) return new Delivered(0.0, 0.0, true);
        double liquid = 0.0;
        double solid = 0.0;
        long covered = 0;
        for (LedgerSlice s : slices) {
            if (s.endTick() <= from) continue;
            if (s.startTick() >= to) break;
            long lo = Math.max(from, s.startTick());
            long hi = Math.min(to, s.endTick());
            long overlap = hi - lo;
            covered += overlap;
            int k = Arrays.binarySearch(s.cells(), modelCell);
            if (k < 0) continue;
            double fraction = (double) overlap / (double) s.durationTicks();
            liquid += s.liquid()[k] * fraction;
            solid += s.solid()[k] * fraction;
        }
        return new Delivered(liquid, solid, covered == to - from);
    }

    /** Retained slices, oldest first. The list is a copy; the slices are shared. */
    public List<LedgerSlice> retained() {
        return new ArrayList<>(slices);
    }

    /**
     * Retained slices, oldest first, as a read-only live view (no copy): the cheap read path for the phase-3 consumers
     * and the ledger. It changes when slices close or are dropped, so callers must not hold it across those.
     */
    public Collection<LedgerSlice> retainedView() {
        return slicesView;
    }

    public int retainedCount() { return slices.size(); }

    /** Retained array bytes: 12 per wet cell plus 24 per atmos cell, for every retained slice. */
    public long retainedBytes() { return retainedBytes; }

    /** Start tick of the open slice; also the end of the newest closed one. */
    public long openStartTick() { return openStart; }

    /** Liquid accumulated in the open slice for one model cell (0 outside the store); the ledger's interval reads it. */
    double openLiquid(int modelCell) {
        return modelCell >= 0 && modelCell < modelCells ? openLiquid[modelCell] : 0.0;
    }

    /** Solid accumulated in the open slice for one model cell (0 outside the store). */
    double openSolid(int modelCell) {
        return modelCell >= 0 && modelCell < modelCells ? openSolid[modelCell] : 0.0;
    }

    public int modelCells() { return modelCells; }

    public int atmosCells() { return atmosCells; }

    public Counters counters() {
        return new Counters(rejectedCloses, ignoredInputs, clampedValues, droppedSlices, rejectedDecodes, skippedGaps,
                skippedTicks);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Persistence (for T20): the whole store, including the open slice and the consumer positions

    /** A stalled consumer can leave more history than the reader accepts. Never prune it to fit a save. */
    static String saveLimitFailure(int consumerCount, int sliceCount, long bytes) {
        if (consumerCount > MAX_CONSUMERS) return "consumer count out of range";
        if (sliceCount > MAX_DECODE_SLICES) return "slice count out of range";
        if (bytes > MAX_DECODE_BYTES) return "ledger is too large to restore";
        return null;
    }

    /**
     * Writes the store. Returns {@code null} on success, or the reason it failed (never throws).
     */
    public String encode(DataOutput out) {
        String reason = saveLimitFailure(consumers.size(), slices.size(), retainedBytes);
        if (reason != null) return reason;
        try {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(modelCells);
            out.writeInt(atmosCells);
            out.writeLong(openStart);

            out.writeInt(consumers.size());
            for (Map.Entry<String, Long> e : consumers.entrySet()) {
                out.writeUTF(e.getKey());
                out.writeLong(e.getValue());
            }

            out.writeInt(slices.size());
            for (LedgerSlice s : slices) {
                out.writeLong(s.startTick());
                out.writeLong(s.endTick());
                out.writeInt(s.cells().length);
                // One record per wet cell (cell, liquid, solid), the order decode reads.
                for (int k = 0; k < s.cells().length; k++) {
                    out.writeInt(s.cells()[k]);
                    out.writeFloat(s.liquid()[k]);
                    out.writeFloat(s.solid()[k]);
                }
                for (float[] m : means(s)) {
                    for (float v : m) out.writeFloat(v);
                }
            }

            int openWet = 0;
            for (int i = 0; i < modelCells; i++) {
                if (openLiquid[i] != 0.0 || openSolid[i] != 0.0) openWet++;
            }
            out.writeInt(openWet);
            for (int i = 0; i < modelCells; i++) {
                if (openLiquid[i] == 0.0 && openSolid[i] == 0.0) continue;
                out.writeInt(i);
                out.writeDouble(openLiquid[i]);
                out.writeDouble(openSolid[i]);
            }

            int openAtmos = 0;
            for (int a = 0; a < atmosCells; a++) {
                if (openTicks[a] > 0) openAtmos++;
            }
            out.writeInt(openAtmos);
            for (int a = 0; a < atmosCells; a++) {
                if (openTicks[a] <= 0) continue;
                out.writeInt(a);
                out.writeLong(openTicks[a]);
                out.writeDouble(sumTs[a]);
                out.writeDouble(sumRh[a]);
                out.writeDouble(sumVx[a]);
                out.writeDouble(sumVz[a]);
                out.writeDouble(sumSun[a]);
                out.writeDouble(sumCloudLow[a]);
            }
            return null;
        } catch (IOException | RuntimeException e) {
            return "ledger write failed: " + e;
        }
    }

    /**
     * Replaces this store's state with what {@link #encode} wrote. The dimensions must match this store's. Returns
     * {@code null} on success. On any failure it returns the reason and leaves the store unchanged (never throws).
     */
    public String decode(DataInput in) {
        return decode(in, Long.MAX_VALUE);
    }

    /**
     * {@link #decode(DataInput)}, also refusing a record whose open slice starts after {@code latestOpenStart} (the
     * owning ledger's tick: the open slice can never start after the newest deposited step).
     */
    String decode(DataInput in, long latestOpenStart) {
        return decode(in, latestOpenStart, () -> true);
    }

    String decode(DataInput in, long latestOpenStart, BooleanSupplier atBoundary) {
        try {
            if (in.readInt() != MAGIC) return reject("not a ledger slice store");
            if (in.readInt() != VERSION) return reject("unsupported ledger version");
            int m = in.readInt();
            int a = in.readInt();
            if (m != modelCells || a != atmosCells) return reject("ledger dimensions differ from this store");

            long start = in.readLong();
            if (Math.floorMod(start, SLICE_TICKS) != 0) return reject("open slice start is off the slice grid");
            if (start > latestOpenStart) return reject("open slice starts after the ledger tick");

            int nc = in.readInt();
            if (nc < 0 || nc > MAX_CONSUMERS) return reject("consumer count out of range");
            Map<String, Long> newConsumers = new LinkedHashMap<>();
            for (int i = 0; i < nc; i++) {
                String name = in.readUTF();
                long ack = in.readLong();
                if (newConsumers.put(name, ack) != null) return reject("bad consumer record");
            }

            int ns = in.readInt();
            if (ns < 0 || ns > MAX_DECODE_SLICES) return reject("slice count out of range");
            List<LedgerSlice> read = new ArrayList<>(ns);
            long bytes = 0;
            long prevEnd = Long.MIN_VALUE;
            for (int i = 0; i < ns; i++) {
                long s0 = in.readLong();
                long e0 = in.readLong();
                if (!validSpan(s0, e0) || s0 < prevEnd) return reject("slice span is invalid");
                int nnz = in.readInt();
                if (nnz < 0 || nnz > modelCells) return reject("slice wet-cell count out of range");
                int[] cells = new int[nnz];
                float[] lq = new float[nnz];
                float[] sd = new float[nnz];
                int prev = -1;
                for (int k = 0; k < nnz; k++) {
                    int c = in.readInt();
                    if (c <= prev || c >= modelCells) return reject("slice cells not ascending or out of range");
                    prev = c;
                    cells[k] = c;
                    lq[k] = in.readFloat();
                    sd[k] = in.readFloat();
                    if (!nonNegative(lq[k]) || !nonNegative(sd[k])) return reject("slice deposit is invalid");
                }
                float[][] means = new float[MEANS][atmosCells];
                for (int f = 0; f < MEANS; f++) {
                    for (int j = 0; j < atmosCells; j++) {
                        float v = in.readFloat();
                        if (!Float.isNaN(v) && !Float.isFinite(v)) return reject("slice mean is not finite");
                        means[f][j] = v;
                    }
                }
                LedgerSlice slice = new LedgerSlice(s0, e0, cells, lq, sd, means[0], means[1], means[2], means[3],
                        means[4], means[5]);
                bytes += slice.bytes();
                if (bytes > MAX_DECODE_BYTES) return reject("ledger is too large to restore");
                read.add(slice);
                prevEnd = e0;
            }
            if (!read.isEmpty() && start < prevEnd) return reject("open slice starts before the last slice ends");

            int openWet = in.readInt();
            if (openWet < 0 || openWet > modelCells) return reject("open wet-cell count out of range");
            int[] wetIdx = new int[openWet];
            double[] wetL = new double[openWet];
            double[] wetS = new double[openWet];
            int prevWet = -1;
            for (int k = 0; k < openWet; k++) {
                int c = in.readInt();
                if (c <= prevWet || c >= modelCells) return reject("open cells not ascending or out of range");
                prevWet = c;
                wetIdx[k] = c;
                wetL[k] = in.readDouble();
                wetS[k] = in.readDouble();
                if (!nonNegative(wetL[k]) || !nonNegative(wetS[k])) return reject("open deposit is invalid");
            }

            int openAtmos = in.readInt();
            if (openAtmos < 0 || openAtmos > atmosCells) return reject("open atmos count out of range");
            int[] atIdx = new int[openAtmos];
            long[] atTicks = new long[openAtmos];
            double[][] atSums = new double[MEANS][openAtmos];
            int prevAt = -1;
            for (int k = 0; k < openAtmos; k++) {
                int c = in.readInt();
                if (c <= prevAt || c >= atmosCells) return reject("open atmos cells not ascending or out of range");
                prevAt = c;
                long t = in.readLong();
                if (t <= 0) return reject("open atmos ticks are not positive");
                atIdx[k] = c;
                atTicks[k] = t;
                for (int f = 0; f < MEANS; f++) {
                    double v = in.readDouble();
                    if (!Double.isFinite(v)) return reject("open atmos sum is not finite");
                    atSums[f][k] = v;
                }
            }

            // Commit only after every field has been read and checked.
            if (!atBoundary.getAsBoolean()) return "bytes after the ledger section";
            compactions = compactedSlices = compactionBlocked = 0;
            slices.clear();
            slices.addAll(read);
            retainedBytes = bytes;
            consumers.clear();
            consumers.putAll(newConsumers);
            openStart = start;
            resetOpen();
            openDirty = openWet > 0 || openAtmos > 0;
            for (int k = 0; k < openWet; k++) {
                openLiquid[wetIdx[k]] = wetL[k];
                openSolid[wetIdx[k]] = wetS[k];
                trackOpen(wetIdx[k]);
            }
            for (int k = 0; k < openAtmos; k++) {
                int c = atIdx[k];
                openTicks[c] = atTicks[k];
                sumTs[c] = atSums[0][k];
                sumRh[c] = atSums[1][k];
                sumVx[c] = atSums[2][k];
                sumVz[c] = atSums[3][k];
                sumSun[c] = atSums[4][k];
                sumCloudLow[c] = atSums[5][k];
            }
            prune();
            return null;
        } catch (IOException | RuntimeException e) {
            return reject("ledger read failed: " + e);
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Helpers

    private static float[][] means(LedgerSlice s) {
        return new float[][] {s.meanTs(), s.meanRh(), s.meanVx(), s.meanVz(), s.meanSun(), s.meanCloudLow()};
    }

    private static boolean validSpan(long start, long end) {
        return end > start
                && Math.floorMod(start, SLICE_TICKS) == 0 && Math.floorMod(end, SLICE_TICKS) == 0
                && Math.floorDiv(start, DAY_TICKS) == Math.floorDiv(end - 1, DAY_TICKS);
    }

    private static boolean nonNegative(double x) {
        return x >= 0.0 && Double.isFinite(x);
    }

    private String reject(String reason) {
        rejectedDecodes++;
        return reason;
    }

    /** A cell is wet when either deposit is nonzero after float32 rounding, as the closed slice will store it. */
    private boolean wet(int i) {
        return (float) openLiquid[i] != 0f || (float) openSolid[i] != 0f;
    }

    private double deposit(double x) {
        if (Double.isNaN(x) || x < 0.0) {
            clampedValues++;
            return 0.0;
        }
        if (x > MAX_DEPOSIT) {
            clampedValues++;
            return MAX_DEPOSIT;
        }
        return x;
    }

    private double clampTo(double x, double lo, double hi) {
        if (x < lo) {
            clampedValues++;
            return lo;
        }
        if (x > hi) {
            clampedValues++;
            return hi;
        }
        return x;
    }

    private void resetOpen() {
        openDirty = false;
        openTouchedCount = 0;
        Arrays.fill(openLiquid, 0.0);
        Arrays.fill(openSolid, 0.0);
        Arrays.fill(openTicks, 0L);
        Arrays.fill(sumTs, 0.0);
        Arrays.fill(sumRh, 0.0);
        Arrays.fill(sumVx, 0.0);
        Arrays.fill(sumVz, 0.0);
        Arrays.fill(sumSun, 0.0);
        Arrays.fill(sumCloudLow, 0.0);
    }
}
