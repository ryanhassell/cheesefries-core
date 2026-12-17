package org.realisticworldgen.planet;

import org.realisticworldgen.planet.atmosphere.CellPrecipitation;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The one authority per tick for hydrology (PHASE3-TASKS section 1, ATMOSPHERE-DESIGN 5.2). A router holds a fixed random
 * {@link #lineage()} and an ordered list of at most {@value #MAX_SEGMENTS} {@link Segment}s {@code (fromTick, mode)}. The
 * segment containing tick {@code t} is the only authority for {@code t}: LEDGER pieces are answered by the live
 * precipitation ledger, GAP pieces are dry (credited exactly 0, counted). There is no other authority: the legacy storm
 * catalog is gone, so a router starts on the ledger ({@link #ledgerFromZero}) or dry ({@link #gapFromZero}) and a GAP is
 * only ever left by {@link #resume}.
 *
 * <p>Segment boundaries. A scheduled switch always lies on a weather-day boundary (a multiple of 24,000). The only other
 * boundary the router ever creates is the start of a fallback GAP, which is the ledger's last closed slice edge (a
 * multiple of 1,200, since the consumers already took everything before it from the ledger); the ledger resumes at a
 * slice edge after the weather day the consumers may already have been credited through. So every boundary after tick 0
 * is a multiple of 1,200, and every scheduled switch of 24,000.
 *
 * <p>Pure: imports only {@code java.*}, {@code org.realisticworldgen.planet.*} and the atmosphere's ledger records. The
 * ledger source ({@link #bind}) and the gap counter are process-local and never encoded; the encoded state is the lineage,
 * the segments and the pending switch (schema 1). Readers (river and canopy workers) see an immutable snapshot, mutators
 * (server thread) swap it, so a reader never observes a half-changed segment list.
 */
public final class PrecipitationRouter {
    /** Ticks in one weather day. */
    public static final long DAY = Year.TICKS_A_DAY;
    /** Ticks in one ledger slice; every segment boundary after tick 0 is a multiple of this. */
    public static final long SLICE = 1_200L;
    public static final int MAX_SEGMENTS = 64;
    /** A switch is postponed at most this many times; the next failed reach cancels it. */
    public static final int MAX_POSTPONEMENTS = 7;
    public static final int SCHEMA = 1;
    private static final int MAGIC = 0x52505231; // "RPR1"

    /**
     * The mode is persisted as its ordinal and read back with {@code values()}, so the order is part of the format:
     * {@link #RETIRED_0} (ordinal 0) was the retired catalog mode; it is never written and a router that holds it is refused
     * on decode. LEDGER stays 1 and GAP stays 2.
     */
    public enum Mode { RETIRED_0, LEDGER, GAP }

    public record Segment(long fromTick, Mode mode) {
        public Segment {
            if (fromTick < 0 || mode == null || mode == Mode.RETIRED_0) throw new IllegalArgumentException("invalid router segment");
        }
    }

    /** Why a switch cannot be scheduled now (the command prints it). */
    public enum Refusal {
        CUBE("the ledger cut-over does not support cube planets yet"),
        AUTHORITY_NOT_ATMOSPHERE("the level's effective authority is not ATMOSPHERE"),
        ATMOSPHERE_NOT_RUNNING("the atmosphere health is not RUNNING"),
        PROPERTY_DISABLED("the ledger is switched off for this level"),
        ALREADY_LEDGER("the router is already in LEDGER mode"),
        ALREADY_SCHEDULED("a switch is already scheduled"),
        TOO_MANY_SEGMENTS("the router already holds the maximum number of segments");

        public final String reason;

        Refusal(String reason) {
            this.reason = reason;
        }
    }

    /** What the service knows when it asks for a switch (section 1, rule 1). */
    public record Conditions(boolean authorityAtmosphere, boolean atmosphereRunning, boolean propertyEnabled,
                             boolean cube) {
    }

    /** Result of {@link #onTick}. */
    public enum Outcome { NONE, ACTIVATED, POSTPONED, CANCELLED }

    private record State(List<Segment> segments, long pendingSwitch, int postponements) {
    }

    private final long lineage;
    private volatile State state;
    private volatile PrecipitationSource.LedgerSource ledger;
    private final AtomicLong gapTicksCredited = new AtomicLong();

    private PrecipitationRouter(long lineage, List<Segment> segments, long pending, int postponements) {
        this.lineage = lineage;
        this.state = new State(List.copyOf(segments), pending, postponements);
    }

    /** A new planet world: one segment {@code (0, LEDGER)}. */
    public static PrecipitationRouter ledgerFromZero(long lineage) {
        return new PrecipitationRouter(lineage, List.of(new Segment(0, Mode.LEDGER)), -1, 0);
    }

    /**
     * A new CUBE planet (no atmosphere runs on a cube yet): one segment {@code (0, GAP)}, credited dry and counted from
     * tick 0 with no waiting. It never resumes: nothing on a cube level ever calls {@link #resume}.
     */
    public static PrecipitationRouter gapFromZero(long lineage) {
        return new PrecipitationRouter(lineage, List.of(new Segment(0, Mode.GAP)), -1, 0);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Identity and state

    public long lineage() {
        return lineage;
    }

    /** What consumers bind instead of the bridge identity. Segments are router state, not identity. */
    public long identity() {
        return lineage;
    }

    /** Binds the ledger source. A null source answers {@code complete = false} (the consumer waits). */
    public void bind(PrecipitationSource.LedgerSource ledgerSource) {
        this.ledger = ledgerSource;
    }

    public List<Segment> segments() {
        return state.segments;
    }

    public int segmentCount() {
        return state.segments.size();
    }

    /** The scheduled switch tick, or -1. */
    public long pendingSwitch() {
        return state.pendingSwitch;
    }

    public int postponements() {
        return state.postponements;
    }

    /** Ticks of GAP time that interval and day queries have credited dry so far (process-local counter). */
    public long gapTicksCredited() {
        return gapTicksCredited.get();
    }

    public Segment segmentAt(long tick) {
        if (tick < 0) throw new IllegalArgumentException("negative tick");
        return segmentAt(state.segments, tick);
    }

    public Mode modeAt(long tick) {
        return segmentAt(tick).mode();
    }

    /** The first tick after the segment that contains {@code tick}, or {@link Long#MAX_VALUE} for the last one. */
    public long segmentEnd(long tick) {
        return segmentEnd(state.segments, tick);
    }

    /** The first weather-day boundary strictly after {@code now}. */
    public static long nextDayBoundary(long now) {
        return (Math.floorDiv(now, DAY) + 1) * DAY;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Reading (the segment containing a tick is the only authority for it)

    /**
     * Water that fell on {@code cell} over {@code [fromTick, toTick)}, never answering past {@code now}. The interval is
     * split at segment edges: LEDGER pieces from the ledger, GAP pieces dry (counted).
     * The result is {@code complete = false} when {@code toTick} is past {@code now} (only the part up to {@code now} is
     * credited), when a LEDGER piece is not answerable yet, or when the ledger source is not bound.
     */
    public CellPrecipitation interval(int cell, long fromTick, long toTick, long now) {
        if (cell < 0 || fromTick < 0 || toTick < fromTick) throw new IllegalArgumentException("invalid router interval");
        if (toTick == fromTick) return CellPrecipitation.DRY;
        long end = Math.min(toTick, now);
        boolean complete = end == toTick;
        if (end <= fromTick) return new CellPrecipitation(0, 0, false, true);
        List<Segment> segments = state.segments;
        double liquid = 0, solid = 0;
        boolean timed = true;
        long a = fromTick;
        while (a < end) {
            Segment s = segmentAt(segments, a);
            long b = Math.min(end, segmentEnd(segments, a));
            switch (s.mode()) {
                case LEDGER -> {
                    PrecipitationSource.LedgerSource l = ledger;
                    if (l == null) {
                        complete = false;
                    } else {
                        CellPrecipitation p = l.interval(cell, a, b);
                        liquid += p.liquidMm();
                        solid += p.solidMm();
                        complete &= p.complete();
                        timed &= p.timed();
                    }
                }
                case GAP -> gapTicksCredited.addAndGet(b - a);
                case RETIRED_0 -> throw new IllegalStateException("a router never holds the retired mode");
            }
            a = b;
        }
        return new CellPrecipitation(liquid, solid, complete, timed);
    }

    /** The mode of weather day {@code day} when the whole day lies in one segment; null when a boundary splits it. */
    public Mode modeOfDay(int day) {
        long from = (long) day * DAY;
        if (from < 0) throw new IllegalArgumentException("negative weather day");
        Segment s = segmentAt(state.segments, from);
        return segmentEnd(state.segments, from) >= from + DAY ? s.mode() : null;
    }

    /**
     * The closed ledger slice starting at {@code sliceStart}; exists only inside a LEDGER segment (and entirely inside
     * it). Null otherwise, and null when the ledger has not closed it.
     */
    public LedgerSlice slice(long sliceStart) {
        if (sliceStart < 0 || Math.floorMod(sliceStart, SLICE) != 0) return null;
        List<Segment> segments = state.segments;
        if (segmentAt(segments, sliceStart).mode() != Mode.LEDGER) return null;
        PrecipitationSource.LedgerSource l = ledger;
        if (l == null) return null;
        LedgerSlice slice = l.slice(sliceStart);
        if (slice == null || slice.endTick() > segmentEnd(segments, sliceStart)) return null;
        return slice;
    }

    /**
     * The ordered sum of day {@code day}'s slices when the whole day lies inside a LEDGER segment and the ledger holds it;
     * null otherwise (a GAP day has no {@link LedgerDay}: read it with {@link #dayCell}).
     */
    public LedgerDay day(int day) {
        if (modeOfDay(day) != Mode.LEDGER) return null;
        PrecipitationSource.LedgerSource l = ledger;
        return l == null ? null : l.day(day);
    }

    /**
     * Water of one cell for weather day {@code day}, by the authority of that day: the ordered slice sum in LEDGER, dry
     * (counted) in GAP, and the sum of the pieces for the one day a fallback boundary splits.
     */
    public CellPrecipitation dayCell(int cell, int day) {
        long from = (long) day * DAY;
        Mode mode = modeOfDay(day);
        if (mode == null) return interval(cell, from, from + DAY, from + DAY);
        switch (mode) {
            case LEDGER -> {
                LedgerDay d = day(day);
                if (d == null) return new CellPrecipitation(0, 0, false, false);
                int k = Arrays.binarySearch(d.cells(), cell);
                return k < 0 ? new CellPrecipitation(0, 0, true, false)
                        : new CellPrecipitation(d.liquid()[k], d.solid()[k], true, false);
            }
            case GAP -> {
                gapTicksCredited.addAndGet(DAY);
                return CellPrecipitation.DRY;
            }
            default -> throw new IllegalStateException("a router never holds the retired mode");
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Scheduling, postponement, fallback (section 1)

    /** The refusal table: why a switch cannot be scheduled now, or null when it can. */
    public Refusal refusal(Conditions c) {
        State s = state;
        if (c.cube()) return Refusal.CUBE;
        if (!c.authorityAtmosphere()) return Refusal.AUTHORITY_NOT_ATMOSPHERE;
        if (!c.atmosphereRunning()) return Refusal.ATMOSPHERE_NOT_RUNNING;
        if (!c.propertyEnabled()) return Refusal.PROPERTY_DISABLED;
        if (s.segments.get(s.segments.size() - 1).mode() == Mode.LEDGER) return Refusal.ALREADY_LEDGER;
        if (s.pendingSwitch >= 0) return Refusal.ALREADY_SCHEDULED;
        if (s.segments.size() + 1 > MAX_SEGMENTS) return Refusal.TOO_MANY_SEGMENTS;
        return null;
    }

    /** Schedules LEDGER at the earliest legal tick; returns null on success, else the refusal. */
    public synchronized Refusal schedule(long now, Conditions c) {
        Refusal r = refusal(c);
        if (r != null) return r;
        scheduleAt(now, nextDayBoundary(now) + DAY);
        return null;
    }

    /**
     * Schedules LEDGER at {@code switchTick}. Throws when it is below {@code nextDayBoundary(now) + 24,000} (a switch
     * is at least one full day ahead) or not a weather-day boundary, or when the state forbids a switch.
     */
    public synchronized void scheduleAt(long now, long switchTick) {
        State s = state;
        if (switchTick < nextDayBoundary(now) + DAY || Math.floorMod(switchTick, DAY) != 0)
            throw new IllegalArgumentException("a switch needs a day boundary at least one full day ahead");
        if (s.segments.get(s.segments.size() - 1).mode() == Mode.LEDGER || s.pendingSwitch >= 0
                || s.segments.size() + 1 > MAX_SEGMENTS)
            throw new IllegalStateException("a switch cannot be scheduled now");
        state = new State(s.segments, switchTick, 0);
    }

    /** Cancels a scheduled switch that has not been reached yet. True when something was cancelled. */
    public synchronized boolean cancel(long now) {
        State s = state;
        if (s.pendingSwitch < 0 || now >= s.pendingSwitch) return false;
        state = new State(s.segments, -1, 0);
        return true;
    }

    /**
     * Called as the router's clock advances. Nothing happens before the switch tick. At or after it, when the
     * atmosphere is RUNNING and the ledger has no GAP in {@code [switchTick - 1,200, switchTick)}, LEDGER becomes the
     * segment from the switch tick (it never moves again); otherwise the switch moves to the next day boundary, at most
     * {@value #MAX_POSTPONEMENTS} times, after which it is cancelled.
     */
    public synchronized Outcome onTick(long now, boolean atmosphereRunning, boolean gapBeforeSwitch) {
        State s = state;
        if (s.pendingSwitch < 0 || now < s.pendingSwitch) return Outcome.NONE;
        if (atmosphereRunning && !gapBeforeSwitch) {
            List<Segment> next = new ArrayList<>(s.segments);
            next.add(new Segment(s.pendingSwitch, Mode.LEDGER));
            state = new State(next, -1, 0);
            return Outcome.ACTIVATED;
        }
        if (s.postponements >= MAX_POSTPONEMENTS) {
            state = new State(s.segments, -1, 0);
            return Outcome.CANCELLED;
        }
        state = new State(s.segments, Math.max(s.pendingSwitch + DAY, nextDayBoundary(now)), s.postponements + 1);
        return Outcome.POSTPONED;
    }

    /** True when the ledger has not answered for one weather day: the service should fall back. */
    public static boolean fallbackDue(long now, long lastLedgerTick) {
        return now - lastLedgerTick >= DAY;
    }

    /**
     * The fallback when the ledger stops answering: only a GAP is appended, so the level stays dry and counted until
     * {@link #resume} puts the ledger back. The GAP starts at
     * the ledger's last closed slice edge ({@code closedThrough} rounded down), never before the LEDGER segment's own
     * start; an empty LEDGER segment is replaced by the GAP (and merged into a GAP that comes just before it). Throws
     * unless the last segment is LEDGER.
     */
    public synchronized void fallbackToGap(long closedThrough) {
        State s = state;
        List<Segment> segs = new ArrayList<>(s.segments);
        Segment last = segs.get(segs.size() - 1);
        if (last.mode() != Mode.LEDGER) throw new IllegalStateException("fallback needs a LEDGER segment in force");
        long gapStart = Math.max(last.fromTick(), Math.floorDiv(Math.max(0, closedThrough), SLICE) * SLICE);
        if (gapStart == last.fromTick()) {
            segs.remove(segs.size() - 1);
            if (segs.isEmpty() || segs.get(segs.size() - 1).mode() != Mode.GAP) segs.add(new Segment(gapStart, Mode.GAP));
        } else {
            if (segs.size() + 1 > MAX_SEGMENTS) throw new IllegalStateException("router segment list is full");
            segs.add(new Segment(gapStart, Mode.GAP));
        }
        state = new State(segs, -1, 0);
    }

    /**
     * The ledger runs again after a GAP (a cube never calls it). It only ever APPENDS: the GAP
     * stays in the list, because consumers may already have been credited its ticks dry and a counted history is never
     * rewritten. LEDGER begins at the first slice edge that is at or after all of
     * <ul>
     * <li>{@code firstClosedSlice}, the first tick the new run answers (rounded up to a multiple of {@value #SLICE});</li>
     * <li>the first weather-day boundary strictly after {@code now}: a trailing GAP is credited dry with no waiting, so a
     *     consumer runs through it, and the river installs its dry record from its cursor to the end of that cursor's day
     *     (a GAP that is the last segment has no end of its own). Nothing a consumer can already have taken is re-routed;</li>
     * <li>one slice past the GAP's own start (the GAP keeps at least one slice and is never empty).</li>
     * </ul>
     * The ticks between the GAP start and that edge stay GAP, credited dry and counted. Returns the tick where LEDGER
     * begins. Throws unless the last segment is GAP with no switch scheduled, or when the segment list is full.
     */
    public synchronized long resume(long now, long firstClosedSlice) {
        return resumeAt(Math.max(nextDayBoundary(Math.max(0, now)), firstClosedSlice));
    }

    /**
     * The edge arithmetic of {@link #resume(long, long)} with no consumed-ticks bound: LEDGER at the first slice edge at or
     * after {@code firstClosedSlice} and at least one slice after the GAP's start. Append only. Not for services: a caller
     * that knows no {@code now} cannot know what has been consumed.
     */
    synchronized long resumeAt(long firstClosedSlice) {
        State s = state;
        List<Segment> segs = new ArrayList<>(s.segments);
        Segment last = segs.get(segs.size() - 1);
        if (last.mode() != Mode.GAP) throw new IllegalStateException("resume needs a GAP segment in force");
        if (s.pendingSwitch >= 0) throw new IllegalStateException("a switch is scheduled; it resumes the ledger itself");
        if (segs.size() + 1 > MAX_SEGMENTS) throw new IllegalStateException("router segment list is full");
        long edge = Math.max(last.fromTick() + SLICE, Math.floorDiv(Math.max(0, firstClosedSlice) + SLICE - 1, SLICE) * SLICE);
        segs.add(new Segment(edge, Mode.LEDGER));
        state = new State(segs, -1, 0);
        return edge;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Persistence (schema 1)

    public byte[] encode() {
        State s = state;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(SCHEMA);
            out.writeLong(lineage);
            out.writeLong(s.pendingSwitch);
            out.writeInt(s.postponements);
            out.writeInt(s.segments.size());
            for (Segment seg : s.segments) {
                out.writeLong(seg.fromTick());
                out.writeByte(seg.mode().ordinal());
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("router encode failed", e);
        }
    }

    /**
     * Decodes schema 1; throws {@link IllegalArgumentException} on any unknown schema or inconsistent state. A segment of
     * mode ordinal 0 (the retired catalog mode) is refused on the same path as an unknown schema: it can only come from a
     * world from before M2.
     */
    public static PrecipitationRouter decode(byte[] data) {
        if (data == null) throw new IllegalArgumentException("router state required");
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            if (in.readInt() != MAGIC) throw new IllegalArgumentException("not a router state");
            int schema = in.readInt();
            if (schema != SCHEMA) throw new IllegalArgumentException("unsupported router schema " + schema);
            long lineage = in.readLong();
            long pending = in.readLong();
            int postponements = in.readInt();
            int count = in.readInt();
            if (count < 1 || count > MAX_SEGMENTS) throw new IllegalArgumentException("invalid router segment count");
            if (postponements < 0 || postponements > MAX_POSTPONEMENTS)
                throw new IllegalArgumentException("invalid router postponement count");
            List<Segment> segments = new ArrayList<>(count);
            Mode[] modes = Mode.values();
            for (int i = 0; i < count; i++) {
                long from = in.readLong();
                int mode = in.readUnsignedByte();
                if (mode == 0) throw new IllegalArgumentException("unsupported router mode 0: the retired catalog mode, "
                        + "this is a world from before M2");
                if (mode >= modes.length) throw new IllegalArgumentException("invalid router mode");
                if (i == 0 ? from != 0 : (from <= segments.get(i - 1).fromTick() || from % SLICE != 0))
                    throw new IllegalArgumentException("invalid router segment boundary");
                segments.add(new Segment(from, modes[mode]));
            }
            if (in.available() != 0) throw new IllegalArgumentException("trailing router bytes");
            Segment last = segments.get(count - 1);
            if (pending != -1 && (pending <= last.fromTick() || pending % DAY != 0 || last.mode() == Mode.LEDGER))
                throw new IllegalArgumentException("invalid pending switch");
            if (pending == -1 && postponements != 0) throw new IllegalArgumentException("postponements without a switch");
            return new PrecipitationRouter(lineage, segments, pending, postponements);
        } catch (IOException e) {
            throw new IllegalArgumentException("truncated router state", e);
        }
    }

    /** Whether two routers hold the same persisted state (lineage, segments, pending switch, postponements). */
    public boolean sameState(PrecipitationRouter o) {
        return o != null && lineage == o.lineage && state.equals(o.state);
    }

    // ------------------------------------------------------------------------------------------------------------

    private static Segment segmentAt(List<Segment> segments, long tick) {
        int lo = 0, hi = segments.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (segments.get(mid).fromTick() <= tick) lo = mid;
            else hi = mid - 1;
        }
        return segments.get(lo);
    }

    private static long segmentEnd(List<Segment> segments, long tick) {
        for (Segment s : segments) if (s.fromTick() > tick) return s.fromTick();
        return Long.MAX_VALUE;
    }
}
