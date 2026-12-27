package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.Year;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/** The one season calendar (SEASONS.md 3.1): pure, immutable, shared by both sides, no Minecraft import.
 *
 *  <p>A calendar is a short list of {@link Segment}s over the WEATHER tick. Inside a segment the season tick runs at
 *  {@code rateMilli / 1000} of the weather tick (0 locks the season, 100..4000 slows or speeds it), in exact integer
 *  arithmetic, and the segments join without a jump unless {@code SN-C1} deliberately re-anchors forward. The initial
 *  calendar is the single segment {@code (0, 0, 1000)}: the season tick IS the weather tick, so every behaviour that
 *  read the weather tick before reads the same value now.
 *
 *  <p>{@link #seasonTick} is defined for ticks BEFORE the first segment as well (advisor edit 2): spin-up runs at
 *  negative ticks, the 32 days before the current weather tick, and a pruned calendar's first kept segment may start
 *  after them, so the first segment is extended backward with the same rate and the same {@code floorDiv} formula.
 *
 *  <p>No weather-tick {@code floorMod(..., Year.TICKS)} belongs anywhere else: the phase is this class's business. */
public final class SeasonCalendar {
    /** Most segments a stored calendar may hold (3.1). */
    public static final int MAX_SEGMENTS = 16;
    public static final int RATE_MIN_MILLI = 100, RATE_MAX_MILLI = 4000, RATE_NORMAL_MILLI = 1000;
    /** One calendar day per ten Minecraft days. The day, weather and snow clocks still advance normally. */
    public static final int PLAY_RATE_MILLI = 100;
    /** Schema of {@link #toLongs()}. */
    public static final int SCHEMA = 1;

    /** One stretch of constant rate, from {@code fromWeatherTick} (inclusive) to the next segment's start. */
    public record Segment(long fromWeatherTick, long seasonTickAtFrom, int rateMilli) {
        public Segment {
            if (!validRate(rateMilli)) {
                throw new IllegalArgumentException("rateMilli must be 0 or " + RATE_MIN_MILLI + ".." + RATE_MAX_MILLI + ": " + rateMilli);
            }
        }

        /** Exact floor at any weather tick. Only a final tick outside the long range saturates. */
        public long seasonTickAt(long weatherTick) {
            if (rateMilli == 0) return seasonTickAtFrom;
            if (rateMilli == RATE_NORMAL_MILLI && fromWeatherTick == seasonTickAtFrom) return weatherTick;
            try {
                long delta = Math.subtractExact(weatherTick, fromWeatherTick);
                long scaled = Math.multiplyExact(delta, (long) rateMilli);
                return Math.addExact(seasonTickAtFrom, Math.floorDiv(scaled, 1000L));
            } catch (ArithmeticException overflow) {
                // A wide product can still fit after division and addition of the anchor.
                BigInteger scaled = BigInteger.valueOf(weatherTick).subtract(BigInteger.valueOf(fromWeatherTick))
                        .multiply(BigInteger.valueOf(rateMilli));
                BigInteger[] parts = scaled.divideAndRemainder(BigInteger.valueOf(1000));
                BigInteger tick = parts[0].add(BigInteger.valueOf(seasonTickAtFrom));
                if (parts[1].signum() < 0) tick = tick.subtract(BigInteger.ONE);
                return tick.max(BigInteger.valueOf(Long.MIN_VALUE)).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
            }
        }
    }

    /** The four seasons, with their phase span {@code [start, start + 1/4)} measured from the turn of the northern spring. */
    public enum Season {
        SPRING("spring", 0.0, Year.SPRING),
        SUMMER("summer", 0.25, Year.SUMMER),
        AUTUMN("autumn", 0.5, Year.AUTUMN),
        WINTER("winter", 0.75, Year.WINTER);

        public final String label;
        public final double start, centre;

        Season(String label, double start, double centre) {
            this.label = label;
            this.start = start;
            this.centre = centre;
        }

        public static Season ofPhase(double phase) {
            double p = wrap(phase);
            if (p < 0.25) return SPRING;
            if (p < 0.5) return SUMMER;
            if (p < 0.75) return AUTUMN;
            return WINTER;
        }
    }

    /** A third of a season's 8 days. The centre of {@link #MID} is the season centre, of the others +-1/12 of a year from it. */
    public enum Part {
        EARLY("early", -1.0 / 12.0),
        MID("mid", 0.0),
        LATE("late", 1.0 / 12.0);

        public final String label;
        public final double offset;

        Part(String label, double offset) {
            this.label = label;
            this.offset = offset;
        }

        /** The third of {@code season} that {@code phase} lies in, or null when it lies in another season. */
        public static Part ofPhase(Season season, double phase) {
            double into = wrap(phase - season.start);
            if (into >= 0.25) return null;
            // Each third starts on a whole tick. Recover it before comparing so that a
            // hemisphere shift or the query's float phase cannot move the boundary.
            long tick = Math.round(into * Year.TICKS);
            if (tick < Year.TICKS / 12) return EARLY;
            if (tick < Year.TICKS / 6) return MID;
            return LATE;
        }
    }

    private final List<Segment> segments;

    private SeasonCalendar(List<Segment> segments) {
        this.segments = List.copyOf(segments);
    }

    /** The initial calendar: one segment {@code (0, 0, 1000)}. */
    public static SeasonCalendar identity() {
        return new SeasonCalendar(List.of(new Segment(0L, 0L, RATE_NORMAL_MILLI)));
    }

    /** Apply the slower default once at the live clock boundary. The original segment continues to
     * describe every earlier weather sample, including a season field catching up after an upgrade.
     * A nondefault, locked or scheduled calendar already has an owner and is left alone. */
    public SeasonCalendar forPlay(long processedWeatherTick) {
        if (segments.size() != 1) return this;
        var first = segments.getFirst();
        if (first.fromWeatherTick() != 0 || first.rateMilli() != RATE_NORMAL_MILLI) return this;
        return withRate(processedWeatherTick, PLAY_RATE_MILLI);
    }

    /** A calendar that starts at {@code seasonTickAtZero} and then runs at the normal rate (a new world's chosen start). */
    public static SeasonCalendar startingAt(long seasonTickAtZero) {
        return new SeasonCalendar(List.of(new Segment(0L, seasonTickAtZero, RATE_NORMAL_MILLI)));
    }

    /** Validates and wraps a segment list: 1..16 segments, strictly increasing start, and a season tick that never goes back. */
    public static SeasonCalendar of(List<Segment> segments) {
        if (segments.isEmpty() || segments.size() > MAX_SEGMENTS) {
            throw new IllegalArgumentException("a calendar holds 1.." + MAX_SEGMENTS + " segments: " + segments.size());
        }
        for (int i = 1; i < segments.size(); i++) {
            Segment prev = segments.get(i - 1), next = segments.get(i);
            if (next.fromWeatherTick() <= prev.fromWeatherTick()) {
                throw new IllegalArgumentException("segment starts must strictly increase at " + i);
            }
            if (next.seasonTickAtFrom() < prev.seasonTickAt(next.fromWeatherTick())) {
                throw new IllegalArgumentException("the season tick would go backward at segment " + i);
            }
        }
        return new SeasonCalendar(segments);
    }

    public List<Segment> segments() {
        return segments;
    }

    public int size() {
        return segments.size();
    }

    /** The segment that governs {@code weatherTick}: the last one starting at or before it, else the first (extended backward). */
    public Segment segmentAt(long weatherTick) {
        int lo = 0, hi = segments.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (segments.get(mid).fromWeatherTick() <= weatherTick) lo = mid;
            else hi = mid - 1;
        }
        return segments.get(lo);
    }

    /** The season tick at a weather tick. Defined for every {@code long}, negative ticks and ticks before the first segment included. */
    public long seasonTick(long weatherTick) {
        return segmentAt(weatherTick).seasonTickAt(weatherTick);
    }

    /** The rate in force at {@code weatherTick}, in thousandths. */
    public int rateMilli(long weatherTick) {
        return segmentAt(weatherTick).rateMilli();
    }

    /** The year phase, 0..1 from the turn of the northern spring ({@code Year.phase} of the season tick). */
    public float phase(long weatherTick) {
        return Year.phase(seasonTick(weatherTick));
    }

    /** The year phase in double precision, for planning (the same value as {@link #phase} to float precision). */
    public double phaseExact(long weatherTick) {
        return Math.floorMod(seasonTick(weatherTick), Year.TICKS) / (double) Year.TICKS;
    }

    /** The phase a cell at {@code seasonLat} reads: the southern side (negative season latitude) reads half a year later. */
    public float localPhase(long weatherTick, double seasonLat) {
        float p = phase(weatherTick);
        return seasonLat < 0 ? (float) ((p + 0.5) % 1.0) : p;
    }

    /** {@link #localPhase} in double precision. */
    public double localPhaseExact(long weatherTick, double seasonLat) {
        double p = phaseExact(weatherTick);
        return seasonLat < 0 ? wrap(p + 0.5) : p;
    }

    /** The phase `/season set` aims at: the season centre for {@code MID} or a null part, the centre -+ 1/12 for early or late. */
    public static double targetPhase(Season season, Part part) {
        return wrap(season.centre + (part == null ? 0.0 : part.offset));
    }

    /** {@code x} wrapped into {@code [0, 1)}. */
    public static double wrap(double x) {
        double r = x - Math.floor(x);
        return r >= 1.0 ? 0.0 : r;
    }

    /** A new calendar whose rate changes to {@code rateMilli} at {@code weatherTick}, continuous in the season tick.
     *  At or before the last segment's start the last segment is replaced rather than a new one appended (so a command
     *  repeated within the same tick cannot fill the list); throws when the list is full. */
    public SeasonCalendar withRate(long weatherTick, int rateMilli) {
        List<Segment> list = new ArrayList<>(segments);
        Segment last = list.get(list.size() - 1);
        if (weatherTick < last.fromWeatherTick()) {
            throw new IllegalArgumentException("a rate change cannot start before the last segment: " + weatherTick + " < " + last.fromWeatherTick());
        }
        long seasonAt = last.seasonTickAt(weatherTick);
        if (weatherTick == last.fromWeatherTick()) {
            list.set(list.size() - 1, new Segment(weatherTick, last.seasonTickAtFrom(), rateMilli));
        } else {
            if (list.size() >= MAX_SEGMENTS) {
                throw new IllegalStateException("the season calendar is full (" + MAX_SEGMENTS + " segments)");
            }
            list.add(new Segment(weatherTick, seasonAt, rateMilli));
        }
        return new SeasonCalendar(list);
    }

    /** True when {@code extra} more segments (at most) fit. */
    public boolean hasRoomFor(int extra) {
        return extra >= 0 && extra <= MAX_SEGMENTS - segments.size();
    }

    /** Drops leading segments that nothing can need any more: a segment goes only when its successor starts MORE than one
     *  {@link Year#TICKS} before {@code processedWeatherTick}, so the atmosphere's frame and every ledger cursor, which sit within
     *  a year of the processed tick, still find their segment. The kept first segment is extended backward as always. */
    public SeasonCalendar prune(long processedWeatherTick) {
        if (processedWeatherTick < Long.MIN_VALUE + Year.TICKS) return this;
        long limit = processedWeatherTick - Year.TICKS;
        int drop = 0;
        while (drop + 1 < segments.size() && segments.get(drop + 1).fromWeatherTick() < limit) drop++;
        return drop == 0 ? this : new SeasonCalendar(segments.subList(drop, segments.size()));
    }

    /** Flat form for saved data and packets: {@code [SCHEMA, n, (from, seasonTickAtFrom, rateMilli) * n]}. */
    public long[] toLongs() {
        long[] out = new long[2 + 3 * segments.size()];
        out[0] = SCHEMA;
        out[1] = segments.size();
        int i = 2;
        for (Segment s : segments) {
            out[i++] = s.fromWeatherTick();
            out[i++] = s.seasonTickAtFrom();
            out[i++] = s.rateMilli();
        }
        return out;
    }

    /** Decodes {@link #toLongs}; throws {@link IllegalArgumentException} on a wrong schema, a bad length or an invalid calendar. */
    public static SeasonCalendar fromLongs(long[] data) {
        if (data == null || data.length < 5 || data[0] != SCHEMA) {
            throw new IllegalArgumentException("not a season calendar of schema " + SCHEMA);
        }
        long n = data[1];
        if (n < 1 || n > MAX_SEGMENTS || data.length != 2 + 3 * n) {
            throw new IllegalArgumentException("bad season calendar segment count " + n + " for length " + data.length);
        }
        List<Segment> list = new ArrayList<>((int) n);
        for (int i = 0; i < n; i++) {
            long rate = data[4 + 3 * i];
            if (rate < 0 || rate > RATE_MAX_MILLI) throw new IllegalArgumentException("bad rate " + rate);
            list.add(new Segment(data[2 + 3 * i], data[3 + 3 * i], (int) rate));
        }
        return of(list);
    }

    static boolean validRate(int rateMilli) {
        return rateMilli == 0 || (rateMilli >= RATE_MIN_MILLI && rateMilli <= RATE_MAX_MILLI);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SeasonCalendar c && c.segments.equals(segments);
    }

    @Override
    public int hashCode() {
        return segments.hashCode();
    }

    @Override
    public String toString() {
        return "SeasonCalendar" + segments;
    }
}
