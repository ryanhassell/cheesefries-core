package org.realisticworldgen.planet;

import org.realisticworldgen.planet.VolcanoClock.State;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * VOLCANOES-V2 2.5 and card VO-12: the warning signs of a volcano that is about to erupt, as pure arithmetic with no Minecraft
 * type, so the server service ({@code fabric.VolcanoUnrest}) and the tests share one set of rules.
 *
 * <ul>
 * <li><b>Rumble</b>: while RESTLESS, a sound every 1 to 3 game minutes. <b>Quakes</b>: a camera shake for players within 300
 *     blocks every 2 to 6 game minutes. Both are streams of events hashed from the edifice and the start of its restless phase,
 *     never from the tick the server happens to look at, so a server that sweeps late or a client that joins late agrees.</li>
 * <li><b>Steam cracks</b>: 2 to 5 hashed points on the upper cone that begin to steam one by one as the phase goes on.</li>
 * <li><b>Gas</b>: the concentration of every gas of an edifice is multiplied by its state ({@link #gasMultiplier}).</li>
 * <li><b>Animals</b> within 250 blocks move away from a volcano that will erupt, for the last game day before it does and
 *     while it does ({@link #flees}). A restless spell that is going to fizzle (one in three) shows no such flight: the
 *     animals know, which is the clue.</li>
 * <li><b>Chamber pressure</b> (VOLCANO ARCS AND MAGMA CHAMBERS, card VC-5): the signs follow the overpressure of the magma chamber
 *     ({@link VolcanoClock#overpressure}). A rumble stream keeps each event with the probability {@link #intensity} of the
 *     overpressure at its tick, a quake shakes by that factor, and the cracks open in the order the pressure rises
 *     ({@link #steamingByPressure}). All hashed, so they stay the same however late the server looks.</li>
 * </ul>
 * A minute is 1200 ticks and a day 24000 (the clock's units).
 */
public final class VolcanoWarnings {
    private VolcanoWarnings() {}

    public static final long MINUTE = VolcanoClock.MINUTE, DAY = VolcanoClock.DAY;

    /** Players within this many blocks (of the summit) feel a quake. */
    public static final double QUAKE_RANGE = 300;
    /** Animals within this many blocks (of the summit) are moved away from a volcano that will erupt. */
    public static final double FLEE_RANGE = 250;
    /** Game ticks before ERUPTING from which animals leave: one game day. */
    public static final long FLEE_LEAD = DAY;
    /** Blocks past which a rumble is not heard (the sound is played at the summit with a volume of {@code RUMBLE_RANGE / 16}). */
    public static final double RUMBLE_RANGE = 320;
    /** Steam cracks per volcano, fewest and most. */
    public static final int CRACKS_MIN = 2, CRACKS_MAX = 5;
    /** A crack begins to steam within this many ticks of the start of the phase at the latest. */
    public static final long CRACK_BY = 2 * DAY;

    /** What the gas of an edifice is multiplied by in each state (2.5 and 2.16): RESTLESS x1.5, ERUPTING x2, COOLING x1.2. */
    public static double gasMultiplier(State state) {
        return switch(state) {
            case SLEEPING -> 1;
            case RESTLESS -> 1.5;
            case ERUPTING -> 2;
            case COOLING -> 1.2;
        };
    }

    // ---------------------------------------------------------------- event streams

    /** The two streams of events a restless phase carries. {@code cell} is the mean gap and {@code spread} the full width of the
     *  jitter of each event inside its cell, so the gap between two events is always in {@code [cell - spread, cell + spread]}. */
    public enum Stream {
        /** Every 1 to 3 minutes. */
        RUMBLE(2 * MINUTE, MINUTE, 0x52554D424C45L),
        /** Every 2 to 6 minutes. */
        QUAKE(4 * MINUTE, 2 * MINUTE, 0x5155414B45L);
        public final long cell, spread, salt;
        Stream(long cell, long spread, long salt) {this.cell = cell; this.spread = spread; this.salt = salt;}
        public long minGap() {return cell - spread;}
        public long maxGap() {return cell + spread;}
    }

    /** The unit hash of event {@code k} of a stream of an edifice's phase. */
    private static double u(int id, long phaseStart, long salt, long k) {
        long h = Noise.mix(salt ^ (0x9E3779B97F4A7C15L * (id + 1L)));
        h = Noise.mix(h + 0xC2B2AE3D27D4EB4FL * phaseStart);
        return Noise.unit(h + 0x165667B19E3779F9L * (k + 1L));
    }

    /** The tick of event {@code k} (from 0) of {@code stream} in the phase that began at {@code phaseStart}: the middle of cell
     *  k plus a hashed jitter of up to half the spread either way. Event k+1 is always between {@code minGap} and
     *  {@code maxGap} after event k. */
    public static long eventTick(int id, long phaseStart, Stream stream, int k) {
        double within = (u(id, phaseStart, stream.salt, k) - .5) * stream.spread;
        return phaseStart + Math.round((k + .5) * stream.cell + within);
    }

    /** The events of {@code stream} with {@code after < tick <= upTo} inside the phase [{@code phaseStart}, {@code phaseEnd}),
     *  in order. Cost is the number of events in the window, not the age of the phase. */
    public static List<Long> eventsIn(int id, long phaseStart, long phaseEnd, Stream stream, long after, long upTo) {
        var out = new ArrayList<Long>();
        if(upTo <= after || upTo < phaseStart) return out;
        long lo = Math.max(0, Math.floorDiv(after - phaseStart, stream.cell) - 1);
        long hi = Math.floorDiv(upTo - phaseStart, stream.cell) + 1;
        for(long k = lo; k <= hi; k++) {
            long t = eventTick(id, phaseStart, stream, (int) k);
            if(t > after && t <= upTo && t < phaseEnd) out.add(t);
        }
        return out;
    }

    /** The strength of a quake felt {@code distance} blocks from the summit: 1 at the foot of the cone, falling to 0 at
     *  {@link #QUAKE_RANGE}. A volcano's size does not change it (the range is the card's). */
    public static double quakeStrength(double distance) {
        if(!(distance >= 0) || distance >= QUAKE_RANGE) return 0;
        double t = 1 - distance / QUAKE_RANGE;
        return t * t * (3 - 2 * t);
    }

    // ---------------------------------------------------------------- chamber pressure (VC-5)

    /** The share of full strength a sign has when the chamber is at the unrest level and the overpressure is 0 (a bounded
     *  scale: a restless volcano never falls silent, and never exceeds its old strength). */
    public static final double INTENSITY_FLOOR = .5;

    /** The factor a sign is scaled by at a chamber overpressure (0..1, {@link MagmaReservoir#overpressure}): {@code .5 + .5 * overpressure},
     *  so .5 at the unrest level and 1 in a full chamber. A NaN or negative overpressure reads 0, a larger one 1. */
    public static double intensity(double overpressure) {
        double p = Double.isNaN(overpressure) ? 0 : Math.max(0, Math.min(1, overpressure));
        return INTENSITY_FLOOR + (1 - INTENSITY_FLOOR) * p;
    }

    /** {@link #eventsIn(int, long, long, Stream, long, long)} thinned by the chamber: the event at tick t is kept when a hash of
     *  the event (never of the window) is under {@code intensity(overpressureAt(t))}. A fuller chamber rumbles more often, a
     *  chamber at the unrest level half as often; the kept events are always a subset of the plain stream, and the same however
     *  the time is cut into windows. */
    public static List<Long> eventsIn(int id, long phaseStart, long phaseEnd, Stream stream, long after, long upTo,
                                      DoubleUnaryOperator overpressureAt) {
        var out = new ArrayList<Long>();
        for(long t : eventsIn(id, phaseStart, phaseEnd, stream, after, upTo))
            if(u(id, phaseStart, stream.salt ^ 0x4B454550L, t) < intensity(overpressureAt.applyAsDouble(t))) out.add(t);
        return out;
    }

    /** {@link #quakeStrength(double)} scaled by the chamber's {@link #intensity}. */
    public static double quakeStrength(double distance, double overpressure) {
        return quakeStrength(distance) * intensity(overpressure);
    }

    /** How many cracks steam when the chamber is at {@code overpressure} and the phase is {@code ticksIn} old: the cracks open in
     *  order (the one with the earliest {@code appearsAfter} first) and the i-th of n needs the pressure to have climbed to
     *  {@code (i+1)/(n+1)} of the phase's {@code peak} overpressure, besides its time. So a chamber that stays low shows fewer
     *  cracks than one that is filling fast, and none steams before the pressure has begun to rise. */
    public static int steamingByPressure(List<Crack> cracks, long ticksIn, double overpressure, double peak) {
        // A capped refill can fizzle without ever crossing the unrest level.
        // Zero peak would make every fractional opening threshold zero too.
        if(!Double.isFinite(overpressure) || !Double.isFinite(peak) || overpressure <= 0 || peak <= 0) return 0;
        var sorted = new ArrayList<>(cracks);
        sorted.sort((a, b) -> Long.compare(a.appearsAfter(), b.appearsAfter()));
        int n = sorted.size(), open = 0;
        for(int i = 0; i < n; i++) {
            if(ticksIn < sorted.get(i).appearsAfter() || overpressure < peak * (i + 1) / (n + 1)) break;
            open++;
        }
        return open;
    }

    // ---------------------------------------------------------------- steam cracks

    /** One crack: a bearing in radians, a distance from the crater centre in blocks, and the tick (after the phase began) from
     *  which it steams. */
    public record Crack(double angle, double distance, long appearsAfter) {}

    /** The cracks of a restless phase: 2 to 5 points on the upper cone, between the crater rim and about a third of the way
     *  down to the foot, each beginning to steam at a hashed time within the first {@code min(length, CRACK_BY)} ticks, so the
     *  volcano grows steamier as the phase goes on. {@code radius} is the edifice's plan radius and {@code crater} its crater
     *  radius. Same for the same arguments, whenever and wherever it is asked. */
    public static List<Crack> cracks(int id, long phaseStart, long phaseLength, double radius, double crater) {
        int n = CRACKS_MIN + (int) Math.floor(u(id, phaseStart, 0x4352414B53L, 0) * (CRACKS_MAX - CRACKS_MIN + 1));
        n = Math.min(CRACKS_MAX, n);
        double rim = crater * 1.15 + 3;
        double span = Math.max(8, .36 * (radius - rim));
        long by = Math.min(Math.max(1, phaseLength), CRACK_BY);
        var out = new ArrayList<Crack>(n);
        for(int i = 0; i < n; i++) {
            double angle = 2 * Math.PI * u(id, phaseStart, 0x4352414B53L, 1 + 3L * i);
            double distance = rim + span * (.1 + .9 * u(id, phaseStart, 0x4352414B53L, 2 + 3L * i));
            long when = Math.round(by * (.03 + .8 * u(id, phaseStart, 0x4352414B53L, 3 + 3L * i)));
            out.add(new Crack(angle, distance, when));
        }
        return out;
    }

    /** How many of a phase's cracks steam {@code ticksIn} ticks into it. */
    public static int steaming(List<Crack> cracks, long ticksIn) {
        int n = 0;
        for(var c : cracks) if(ticksIn >= c.appearsAfter()) n++;
        return n;
    }

    // ---------------------------------------------------------------- the animals

    /** Whether animals should be moving away from a volcano now. True while it ERUPTS, and in the last {@link #FLEE_LEAD} ticks of a
     *  RESTLESS spell that will end in an eruption ({@code willErupt}); never for a spell that fizzles, and never otherwise.
     *  {@code ticksToEnd} is the ticks left in the current state. */
    public static boolean flees(State state, boolean willErupt, long ticksToEnd) {
        return switch(state) {
            case ERUPTING -> true;
            case RESTLESS -> willErupt && ticksToEnd <= FLEE_LEAD;
            default -> false;
        };
    }

    /** Whether an animal at horizontal distance {@code distance} from the summit is one the rule moves. */
    public static boolean inFleeRange(double distance) {return distance >= 0 && distance <= FLEE_RANGE;}
}
