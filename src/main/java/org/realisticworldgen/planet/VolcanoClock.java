package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** VOLCANOES-V2 section 2.5 and VC.3.1: the eruption clock of one edifice, PURE (no Minecraft types, no world, no saved state). The
 *  state of a volcano at a game tick is a function of the world seed, the edifice and the tick alone, so the server, the
 *  client, a reloaded save and a {@code /volcano} command all read the same answer, and a clock that was queried from any
 *  tick in any order (or from several threads) agrees with one that was walked tick by tick from the start.
 *
 *  <p>An edifice is ACTIVE when its youth is at least {@link #ACTIVE_YOUTH} and it is not a flank cone (a flank cone
 *  erupts with its parent, so it never runs a clock of its own); youth from {@link #DORMANT_YOUTH} up to that is DORMANT
 *  (fumaroles only, never erupts); below it EXTINCT. Only an ACTIVE edifice leaves SLEEPING.
 *
 *  <p>An active edifice lives in CYCLES. Cycle k is SLEEPING (8 to 30 game days), RESTLESS (1 to 3 days), then either
 *  ERUPTING (1 to 4 days, a Hawaiian one 2 to 8) and COOLING (2 to 5 days), or, about one cycle in three, a FIZZLE: the
 *  unrest stops and the cycle ends with no eruption (real precursors often stop). Every length is hashed per cycle from
 *  the seed, the edifice id and the cycle index, so a clock is not periodic. Cycle 0 starts a hashed distance before tick 0
 *  so that the world does not begin with every volcano at the top of its sleep. One game day is {@link #DAY} ticks.
 *
 *  <p>MAGMA RESERVOIR (VC.3.1): the cycle is CAUSED by the chamber under the edifice ({@link MagmaReservoir}). Its fill
 *  rises while the volcano SLEEPS (the feeder refills it), a pulse of fresh magma lifts it while RESTLESS, an eruption drains
 *  it (a longer eruption drains more) and COOLING is flat. The next sleep is what it takes to refill what the eruption took
 *  out, so a big eruption is followed by a long rest; a fizzle is more likely when the pulse was weak; and the cycle after a
 *  fizzle is short (the vented chamber is nearly full again). {@link #fill} and {@link #overpressure} read it.
 *
 *  <p>The eruption STYLE is by kind: shields and lava fields HAWAIIAN (fountains and flows); stratovolcanoes STROMBOLIAN
 *  (a burst every 1 to 3 game minutes, one burst in six VULCANIAN: a blast that throws bombs); a silicic stratovolcano
 *  (silica above {@link #SILICIC}) or a caldera PLINIAN in one eruption in twenty (a full ash column), STROMBOLIAN in the
 *  rest.
 *
 *  <p>SPAWN PHASING: {@link #forWorld} phases the ACTIVE edifice nearest the world spawn so that its first RESTLESS
 *  begins on day 2 to 4 of a new world (hashed from the seed) and that cycle does not fizzle: a new player meets one.
 *
 *  <p>Thread safety: the cycle table is grown behind a lock and published copy-on-write, so concurrent {@link #phase}
 *  calls are safe and agree. */
public final class VolcanoClock {
    /** Game ticks in one game day. */
    public static final long DAY = 24000L;
    /** Game ticks in one game minute (20 ticks a second). */
    public static final long MINUTE = 1200L;
    /** Youth at and above which a non-flank edifice is ACTIVE (it runs the clock). */
    public static final double ACTIVE_YOUTH = .55;
    /** Youth at and above which an edifice is at least DORMANT (fumaroles only). */
    public static final double DORMANT_YOUTH = .3;
    /** Silica above which a stratovolcano can have a Plinian eruption. */
    public static final double SILICIC = .55;
    /** One restless spell in this many fizzles. */
    public static final int FIZZLE_IN = 3;
    /** One silicic eruption or caldera eruption in this many is Plinian. */
    public static final int PLINIAN_IN = 20;
    /** One Strombolian burst in this many is a Vulcanian blast. */
    public static final int VULCANIAN_IN = 6;
    /** The spawn-phased edifice's first RESTLESS begins on a day in [SPAWN_DAY_MIN, SPAWN_DAY_MAX) of a new world. */
    public static final double SPAWN_DAY_MIN = 2, SPAWN_DAY_MAX = 4;
    /** Queries past this tick are clamped, so a bad caller cannot make the cycle table grow without bound. */
    public static final long MAX_TICK = 200_000L * DAY;

    public enum State {SLEEPING, RESTLESS, ERUPTING, COOLING}
    public enum Activity {ACTIVE, DORMANT, EXTINCT}
    public enum Style {NONE, HAWAIIAN, STROMBOLIAN, PLINIAN}

    /** One cycle: its first tick, the lengths of its phases in ticks (erupt and cool are 0 when it fizzled) and the
     *  style of its eruption (NONE when it fizzled), then the chamber: {@code fill0} the fill at the cycle's first tick
     *  (the last cycle's end), {@code fillLow} the level the refill starts from (below {@code fill0} when the last cycle
     *  fizzled and vented, with a short fall to it), {@code fillEnd} the fill when unrest starts, {@code fillPeak} the fill
     *  after the pulse of the restless spell, {@code drain} what the eruption took (0 for a fizzle) and
     *  {@code rawSleepDays} the sleep before the 8..30 clamp. */
    public record Cycle(int index, long start, long sleep, long restless, boolean fizzled, long erupt, long cool, Style style,
                        double fill0, double fillLow, double fillEnd, double fillPeak, double drain, double rawSleepDays) {
        public long length() {return sleep + restless + erupt + cool;}
        public long end() {return start + length();}
    }

    /** The phase a tick falls in: its state, the eruption style of its cycle (NONE while SLEEPING or RESTLESS, which must not tell a fizzle from an eruption, and for a fizzle), the
     *  half-open tick range [start, end) of the phase and the index of its cycle (-1 for an edifice that never cycles). */
    public record Phase(State state, Style style, long start, long end, int cycle) {
        public long ticksIn(long tick) {return tick - start;}
    }

    /** One Strombolian burst: its tick, its cycle, its index in the eruption and whether it is the Vulcanian blast. */
    public record Burst(long tick, int cycle, int index, boolean vulcanian) {}

    private final long worldSeed;
    private final int id;
    private final Volcanoes.Kind kind;
    private final double silica, youth;
    private final boolean spawnPhased;
    private final Activity activity;
    private final long base;
    private final MagmaReservoir reservoir;

    private final Object lock = new Object();
    private volatile Cycle[] cycles = new Cycle[16];
    private volatile int count;

    /** A clock with a NOMINAL reservoir (a medium-sized chamber of the kind), for callers that have no edifice. */
    public VolcanoClock(long worldSeed, int id, Volcanoes.Kind kind, double silica, double youth, boolean spawnPhased) {
        this(worldSeed, id, kind, silica, youth, spawnPhased, MagmaReservoir.nominal(kind, silica, youth));
    }

    public VolcanoClock(long worldSeed, int id, Volcanoes.Kind kind, double silica, double youth, boolean spawnPhased,
                        MagmaReservoir reservoir) {
        this.reservoir = reservoir;
        this.worldSeed = worldSeed;
        this.id = id;
        this.kind = kind;
        this.silica = silica;
        this.youth = youth;
        this.activity = activity(kind, youth);
        this.spawnPhased = spawnPhased && activity == Activity.ACTIVE;
        this.base = Noise.mix(Noise.mix(worldSeed ^ 0x564F4C43414E4F31L) + 0x9E3779B97F4A7C15L * (id + 1L));
    }

    public static VolcanoClock of(long worldSeed, Volcanoes.Edifice e, boolean spawnPhased) {
        return new VolcanoClock(worldSeed, e.id(), e.kind(), e.silica(), e.youth(), spawnPhased, MagmaReservoir.of(e));
    }

    /** A flank cone erupts with its parent and never runs its own clock; neither does a lava dome (VO-15, a stiff plug that grew over
     *  centuries) or a maar (a crater of one explosion). By name so that dropping the cinder-cone kind
     *  (VO-13) leaves this compiling. */
    static boolean isFlankCone(Volcanoes.Kind kind) {return kind.name().equals("CINDER")||kind.name().equals("DOME")||kind.name().equals("MAAR");}

    public static Activity activity(Volcanoes.Kind kind, double youth) {
        if(youth >= ACTIVE_YOUTH && !isFlankCone(kind)) return Activity.ACTIVE;
        if(youth >= DORMANT_YOUTH) return Activity.DORMANT;
        return Activity.EXTINCT;
    }

    public Activity activity() {return activity;}
    public Volcanoes.Kind kind() {return kind;}
    /** The magma chamber under this edifice (its {@code exists()} is false for a kind with none). */
    public MagmaReservoir reservoir() {return reservoir;}

    /** The style an eruption of this kind has when nothing rolled a Plinian one: shields and rift fields HAWAIIAN, the rest
     *  STROMBOLIAN. An operator's forced eruption ({@code /volcano set erupting}) takes it. */
    public static Style defaultStyle(Volcanoes.Kind kind) {
        return switch(kind) {case SHIELD, FIELD -> Style.HAWAIIAN; default -> Style.STROMBOLIAN;};
    }
    public int id() {return id;}
    public boolean spawnPhased() {return spawnPhased;}

    /** The ACTIVE edifice nearest (sx, sz), in the units of {@link Volcanoes.Edifice#x()} (ties to the lower id); -1 when
     *  there is none. */
    public static int spawnPhasedId(List<Volcanoes.Edifice> edifices, double sx, double sz) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for(var e : edifices) {
            if(activity(e.kind(), e.youth()) != Activity.ACTIVE) continue;
            double d = (e.x() - sx) * (e.x() - sx) + (e.z() - sz) * (e.z() - sz);
            if(d < bd || d == bd && e.id() < best) {bd = d; best = e.id();}
        }
        return best;
    }

    /** The clocks of a world: one per edifice id, the ACTIVE edifice nearest the spawn phased. */
    public static Map<Integer, VolcanoClock> forWorld(long worldSeed, List<Volcanoes.Edifice> edifices, double spawnX, double spawnZ) {
        int phased = spawnPhasedId(edifices, spawnX, spawnZ);
        var out = new HashMap<Integer, VolcanoClock>();
        for(var e : edifices) out.put(e.id(), of(worldSeed, e, e.id() == phased));
        return out;
    }

    // ---------------------------------------------------------------- the cycles

    private double u(long cycle, int salt) {
        return Noise.unit(Noise.mix(base + 0xD1B54A32D192ED03L * (cycle + 1L)) + 0x2545F4914F6CDD1DL * salt);
    }

    private static long ticks(double days) {return Math.round(days * DAY);}

    private Style styleOf(int k) {
        return switch(kind) {
            case SHIELD, FIELD -> Style.HAWAIIAN;
            case CALDERA -> u(k, 6) < 1.0 / PLINIAN_IN ? Style.PLINIAN : Style.STROMBOLIAN;
            case STRATO -> silica > SILICIC && u(k, 6) < 1.0 / PLINIAN_IN ? Style.PLINIAN : Style.STROMBOLIAN;
            default -> Style.STROMBOLIAN;
        };
    }

    /** Where cycle 0 begins: a hashed distance before tick 0, or (spawn phased) at 0 with a sleep that ends on a hashed
     *  tick of day 2 to 4. */
    private long firstStart() {return spawnPhased ? 0 : -ticks(u(0, 9) * 45);}

    /** The sleep of every cycle is 8 to 30 game days. */
    public static final double SLEEP_MIN_DAYS = 8, SLEEP_MAX_DAYS = 30;
    /** A fizzle vents the chamber to a level that the feeder refills in this many days (the card's fixed {@code F_R - .06}
     *  sat under the 8-day floor of the sleep for every chamber, so a third of all sleeps were pinned to the floor). */
    public static final double REFILL_DAYS_MIN = 9, REFILL_DAYS_MAX = 14;
    /** After a fizzle the fill falls to its vented level over this many days. */
    public static final double DEGAS_DAYS = 1;
    /** The mean and the spread of {@code fillPeak}, measured over 3000 cycles of a medium stratovolcano (30 ids x 100
     *  cycles of silica .3, youth .8; {@code MagmaReservoirTests} prints and checks them) and frozen here: the fizzle
     *  chance falls as the pulse of the restless spell is stronger. */
    public static final double MEAN_PEAK = .997, SPREAD_PEAK = .0236;
    /** How strongly the fizzle chance follows the peak fill. */
    public static final double TILT = .8;

    /** The chance that the restless spell of a cycle fizzles when the chamber peaks at {@code fillPeak}: one in
     *  {@link #FIZZLE_IN} on average, higher for a weak pulse and lower for a strong one. */
    static double fizzleChance(double fillPeak) {
        double p = (1.0 / FIZZLE_IN) * (1 + TILT * (MEAN_PEAK - fillPeak) / SPREAD_PEAK);
        return Math.max(0, Math.min(1, p));
    }

    /** Cycle k of an ACTIVE edifice (k >= 0): its first tick, the fill it starts with, and whether the last cycle fizzled. */
    private Cycle build(int k, long start, double fill0, boolean afterFizzle) {
        double q = reservoir.recharge();
        double w = .75 + .5 * u(k, 1); // the slab's water pulse: the refill rate of this sleep
        boolean first = spawnPhased && k == 0;
        double fillLow = fill0;
        double degas = 0;
        if(afterFizzle) {
            double vented = MagmaReservoir.F_R - q * (REFILL_DAYS_MIN + (REFILL_DAYS_MAX - REFILL_DAYS_MIN) * u(k - 1, 11));
            if(vented < fill0 - 1e-9) {fillLow = vented; degas = DEGAS_DAYS;}
        }
        double raw, days;
        if(first) {
            days = SPAWN_DAY_MIN + (SPAWN_DAY_MAX - SPAWN_DAY_MIN) * u(0, 8);
            raw = days;
            fill0 = fillLow = MagmaReservoir.F_R - q * w * days; // a spawn-phased chamber reaches unrest on its day
        } else {
            raw = degas + (MagmaReservoir.F_R - fillLow) / (q * w);
            days = Math.max(SLEEP_MIN_DAYS, Math.min(SLEEP_MAX_DAYS, raw));
        }
        double fillEnd = fillLow + q * w * (days - degas);
        double pulse = (1 - MagmaReservoir.F_R) * (.7 + .6 * u(k, 7));
        double peak = fillEnd + pulse;
        long sleep = ticks(days);
        long restless = ticks(1 + 2 * u(k, 2));
        boolean fizzled = !first && u(k, 3) < fizzleChance(peak);
        if(fizzled) return new Cycle(k, start, sleep, restless, true, 0, 0, Style.NONE, fill0, fillLow, fillEnd, peak, 0, raw);
        Style style = styleOf(k);
        double ue = u(k, 4);
        long erupt = style == Style.HAWAIIAN ? ticks(2 + 6 * ue) : ticks(1 + 3 * ue);
        long cool = ticks(2 + 3 * u(k, 5));
        double drain = MagmaReservoir.drain(style, ue, style == Style.STROMBOLIAN && hasVulcanian(k, erupt));
        drain = Math.min(drain, .9 * peak); // a chamber cannot give more than it holds
        return new Cycle(k, start, sleep, restless, false, erupt, cool, style, fill0, fillLow, fillEnd, peak, drain, raw);
    }

    /** Cycle k (k >= 0) of an ACTIVE edifice; throws for a DORMANT or EXTINCT one, which never cycles. */
    public Cycle cycle(int k) {
        if(activity != Activity.ACTIVE) throw new IllegalStateException("edifice " + id + " is " + activity + ": no cycles");
        if(k < 0) throw new IllegalArgumentException("cycle " + k);
        grow(k);
        return cycles[k];
    }

    /** Extends the table until it holds cycle {@code k}. Each cycle starts where the last ended, with the fill the last one
     *  left (so a cycle depends on every cycle before it, and the table is built in order under the lock). */
    private void grow(int k) {
        if(k < count) return;
        synchronized(lock) {
            Cycle[] s = cycles;
            int n = count;
            if(n == 0) {
                double fill0 = MagmaReservoir.F_R; // replaced by a phased first cycle
                if(!spawnPhased) fill0 = 1 - MagmaReservoir.MEAN_DRAIN + .1 * (u(0, 10) - .5);
                s[0] = build(0, firstStart(), fill0, false);
                n = 1;
                count = 1;
            }
            while(n <= k) {
                if(n == s.length) {s = Arrays.copyOf(s, n * 2); cycles = s;}
                Cycle p = s[n - 1];
                s[n] = build(n, p.end(), p.fillPeak() - p.drain(), p.fizzled());
                n++;
                count = n;
            }
        }
    }

    /** Whether the Strombolian eruption of cycle {@code k}, {@code erupt} ticks long, holds a Vulcanian blast (the same
     *  series of bursts {@link #burstAtOrAfter} walks). */
    private boolean hasVulcanian(int k, long erupt) {
        long t = 0;
        for(int j = 0; ; j++) {
            t += burstGap(k, j);
            if(t >= erupt) return false;
            if(vulcanian(k, j)) return true;
        }
    }

    /** The cycle table holds a start past {@code tick}, then the index of the cycle that contains it. */
    private int cycleIndexAt(long tick) {
        grow(0);
        while(true) {
            int n = count;
            Cycle[] s = cycles;
            if(s[n - 1].start() > tick) {
                int lo = 0, hi = n - 1; // s[lo] <= tick < s[hi] (tick >= s[0] is checked by the caller)
                while(hi - lo > 1) {int mid = (lo + hi) >>> 1; if(s[mid].start() <= tick) lo = mid; else hi = mid;}
                return lo;
            }
            grow(n); // one more cycle
        }
    }

    // ---------------------------------------------------------------- the answer

    /** The phase at a game tick (negative ticks clamp to the first cycle's start; ticks past {@link #MAX_TICK} clamp). */
    public Phase phase(long tick) {
        if(activity != Activity.ACTIVE) return new Phase(State.SLEEPING, Style.NONE, Long.MIN_VALUE, Long.MAX_VALUE, -1);
        long t = Math.min(tick, MAX_TICK);
        grow(0);
        long first = cycles[0].start();
        if(t < first) return new Phase(State.SLEEPING, Style.NONE, Long.MIN_VALUE, first, 0);
        int k = cycleIndexAt(t);
        Cycle c = cycles[k];
        long a = c.start(), b = a + c.sleep();
        if(t < b) return new Phase(State.SLEEPING, Style.NONE, a, b, k);
        a = b; b += c.restless();
        if(t < b) return new Phase(State.RESTLESS, Style.NONE, a, b, k); // NONE: the style would tell a fizzle from an eruption
        if(c.fizzled()) return new Phase(State.SLEEPING, Style.NONE, b, c.end(), k);
        a = b; b += c.erupt();
        if(t < b) return new Phase(State.ERUPTING, c.style(), a, b, k);
        return new Phase(State.COOLING, c.style(), b, c.end(), k);
    }

    public State state(long tick) {return phase(tick).state();}

    // ---------------------------------------------------------------- the chamber

    /** The fill of the magma chamber at a game tick: a fraction of its eruptible volume, rising while SLEEPING (after a
     *  fizzle it first falls over {@link #DEGAS_DAYS} to the vented level), lifted by a pulse while RESTLESS, falling by the
     *  eruption's drain while ERUPTING, flat while COOLING. Continuous across every phase boundary. 0 for a DORMANT edifice (a
     *  solidified body), NaN for an EXTINCT one (no chamber). A pure function of the tick, like {@link #phase}. */
    public double fill(long tick) {
        if(activity == Activity.DORMANT) return 0;
        if(activity == Activity.EXTINCT) return Double.NaN;
        long t = Math.min(tick, MAX_TICK);
        grow(0);
        if(t < cycles[0].start()) return cycles[0].fill0();
        int k = cycleIndexAt(t); // may grow (replace) the table: read it after
        Cycle c = cycles[k];
        long a = c.start(), b = a + c.sleep();
        if(t < b) {
            long d = c.fill0() > c.fillLow() ? Math.round(DEGAS_DAYS * DAY) : 0;
            if(t < a + d) return lerp(c.fill0(), c.fillLow(), (t - a) / (double) d);
            return lerp(c.fillLow(), c.fillEnd(), (t - a - d) / (double) (c.sleep() - d));
        }
        a = b; b += c.restless();
        if(t < b) return lerp(c.fillEnd(), c.fillPeak(), (t - a) / (double) c.restless());
        if(c.fizzled()) return c.fillPeak();
        a = b; b += c.erupt();
        if(t < b) return lerp(c.fillPeak(), c.fillPeak() - c.drain(), (t - a) / (double) c.erupt());
        return c.fillPeak() - c.drain();
    }

    private static double lerp(double from, double to, double x) {return from + (to - from) * Math.max(0, Math.min(1, x));}

    /** How far past the unrest level the chamber is, 0 (at or under {@link MagmaReservoir#F_R}) to 1 (full). 0 for a DORMANT
     *  or an EXTINCT edifice. */
    public double overpressure(long tick) {
        double f = fill(tick);
        return Double.isNaN(f) ? 0 : MagmaReservoir.overpressure(f);
    }

    // ---------------------------------------------------------------- Strombolian bursts

    /** The gap before burst {@code j} of an eruption of cycle {@code k}: 1 to 3 game minutes. */
    private long burstGap(int k, int j) {
        return MINUTE + Math.round(2 * MINUTE * Noise.unit(Noise.mix(base ^ (0x4255525354L + 0x9E3779B97F4A7C15L * k)) + 0x2545F4914F6CDD1DL * (j + 1L)));
    }

    private boolean vulcanian(int k, int j) {
        return Noise.unit(Noise.mix(base ^ (0x56554C43L + 0xC2B2AE3D27D4EB4FL * k)) + 0x165667B19E3779F9L * (j + 1L)) < 1.0 / VULCANIAN_IN;
    }

    /** The first Strombolian burst at or after {@code tick} within the ERUPTING phase containing it, or null (not erupting,
     *  not a Strombolian eruption, or no burst left before it ends). The bursts of an eruption are a fixed series from its
     *  first tick: gaps of 1 to 3 game minutes, one burst in six Vulcanian. */
    public Burst burstAtOrAfter(long tick) {
        Phase p = phase(tick);
        if(p.state() != State.ERUPTING || p.style() != Style.STROMBOLIAN) return null;
        long t = p.start();
        for(int j = 0; ; j++) {
            t += burstGap(p.cycle(), j);
            if(t >= p.end()) return null;
            if(t >= tick) return new Burst(t, p.cycle(), j, vulcanian(p.cycle(), j));
        }
    }
}
