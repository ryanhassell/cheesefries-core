package org.realisticworldgen.planet.season;

import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar.Part;
import org.realisticworldgen.planet.season.SeasonCalendar.Season;
import org.realisticworldgen.planet.season.SeasonHemisphere.Target;

import java.util.List;

/** What `/season set` and `/season skip` will do (SEASONS.md 3.2), decided in pure code so the command only executes and words it.
 *
 *  <p>The plan never touches the world. It reads a {@link State} (the local phase now in the hemisphere the command named,
 *  the calendar's rate, whether the clocks are still catching up, the weather tick), and answers with one {@link Plan}:
 *  already there, a forward move of {@code D} whole days (1..31 for `set`, 1..32 for `skip`) with its catch-up estimate,
 *  a move that needs `confirm`, a refusal while catching up, or an invalid request. Hemisphere naming (north, south, here)
 *  is {@link SeasonHemisphere}'s (3.4, labels only): the caller resolves `north`, `south` or `here` into a
 *  {@link Target}, builds the {@link State} with {@link #stateFor} (or {@link #northStateFor} for `phase` and `day`) and calls the
 *  Target or north overloads, which add the hemisphere wording to the reply. */
public final class SeasonSetPlan {
    private SeasonSetPlan() {}

    /** A forward move above this many days needs `confirm`. */
    public static final int CONFIRM_ABOVE_DAYS = 24;
    public static final int SKIP_MAX_DAYS = Year.DAYS;
    /** The weather clock drains a jump at this many ticks per server tick ({@code WeatherClockService.MAX_PROCESS_TICKS}). */
    public static final long CLOCK_DRAIN_TICKS_PER_TICK = 1_280L;
    public static final double SERVER_TICKS_PER_SECOND = 20.0;
    /** The clocks count as catching up above this many pending weather ticks (one day). */
    public static final long CATCHING_UP_TICKS = Year.TICKS_A_DAY;

    /** The world state a plan reads. {@code atmosphereSecondsPerYear} is the atmosphere's catch-up for a whole year on this
     *  planet size (SMALL about 6, MEDIUM 23, LARGE 144, VERY_LARGE 240), or 0 before the atmosphere reads the calendar. */
    public record State(double localPhaseNow, int rateMilli, boolean catchingUp, double catchUpSecondsLeft,
                        long processedWeatherTick, int segmentCount, double atmosphereSecondsPerYear) {
        public State {
            if (segmentCount < 1) throw new IllegalArgumentException("segmentCount < 1");
        }

        /** A calm state at the normal rate for tests and the first command. */
        public static State at(double localPhaseNow) {
            return new State(localPhaseNow, SeasonCalendar.RATE_NORMAL_MILLI, false, 0, 0L, 1, 0);
        }

        /** The same world state with another local phase (the phase in the hemisphere a command named). */
        public State withLocalPhase(double phase) {
            return new State(phase, rateMilli, catchingUp, catchUpSecondsLeft, processedWeatherTick, segmentCount,
                    atmosphereSecondsPerYear);
        }
    }

    /** One rate change a move asks of the calendar (applied with {@link SeasonCalendar#withRate}). */
    public record RateChange(long atWeatherTick, int rateMilli) {}

    /** The answer. */
    public sealed interface Plan permits AlreadyThere, Move, Refused, Invalid {
        /** The literal one-line reason or summary for the reply (the command adds the broadcast wording). */
        String message();
    }

    /** `set` found the local phase already inside the requested season (or third): nothing moves. */
    public record AlreadyThere(Season season, Part part, String where) implements Plan {
        public AlreadyThere(Season season, Part part) {
            this(season, part, "");
        }

        @Override public String message() {
            return "already " + season.label + (part == null ? "" : " (" + part.label + ")") + where;
        }
    }

    /** A forward move of {@code days} whole days. */
    public record Move(int days, boolean needsConfirm, boolean confirmed, double clockDrainSeconds, double atmosphereSeconds,
                       double catchUpSeconds, List<RateChange> rateChanges, String label) implements Plan {
        /** The day-clock jump in ticks (time of day kept). */
        public long ticks() {
            return days * Year.TICKS_A_DAY;
        }

        /** True when the command may run now: nothing needs a `confirm`, or it was given. */
        public boolean ready() {
            return !needsConfirm || confirmed;
        }

        @Override public String message() {
            String jump = days + (days == 1 ? " day" : " days") + " forward" + (label.isEmpty() ? "" : " to " + label);
            String cost = "; catching up takes about " + Math.round(catchUpSeconds) + " s";
            if (ready()) return jump + cost;
            return jump + cost + " (add 'confirm' to run it)";
        }
    }

    /** A second command while the clocks are still draining the first (or the calendar is out of room). */
    public record Refused(String message, double secondsLeft) implements Plan {}

    /** An argument out of range. */
    public record Invalid(String message) implements Plan {}

    /** `/season set <season> [<part>]`: the explicit part, or null for the whole season. */
    public static Plan planSet(State state, Season season, Part part, boolean confirm) {
        Plan gate = gate(state);
        if (gate != null) return gate;
        double now = SeasonCalendar.wrap(state.localPhaseNow());
        // Already there: the requested season's span when no part was named, else that third of it.
        if (part == null) {
            if (Season.ofPhase(now) == season) return new AlreadyThere(season, Part.ofPhase(season, now));
        } else if (Part.ofPhase(season, now) == part) {
            return new AlreadyThere(season, part);
        }
        double target = SeasonCalendar.targetPhase(season, part);
        int days = forwardDays(now, target);
        String label = (part == null ? "" : part.label + " ") + season.label;
        return move(state, days, confirm, label);
    }

    /** `/season set <season> [<part>] [<side>]`: {@code state} holds the phase of {@code target}'s hemisphere
     *  (see {@link #stateFor}); the reply names it ("to mid-winter here (north)", "already winter (late) in the south"). */
    public static Plan planSet(State state, Season season, Part part, boolean confirm, Target target) {
        return where(planSet(state, season, part, confirm), target.suffix());
    }

    /** The state for {@code target}'s hemisphere: {@code base} with the local phase the calendar gives there at {@code weatherTick}. */
    public static State stateFor(State base, SeasonCalendar calendar, long weatherTick, Target target) {
        return base.withLocalPhase(target.localPhase(calendar, weatherTick));
    }

    /** The state for `set phase` and `set day`: {@code base} with the COMPASS-NORTH local phase now (3.4). */
    public static State northStateFor(State base, SeasonCalendar calendar, long weatherTick, Topology topology) {
        return base.withLocalPhase(SeasonHemisphere.northPhase(topology, calendar.phaseExact(weatherTick)));
    }

    /** `/season set phase <p>`: {@code northState} holds the compass-north phase now ({@link #northStateFor}), {@code p} is a
     *  compass-north phase; on the planes the calendar phase that gives it is {@code (p + .5) mod 1}, the same forward move. */
    public static Plan planSetNorthPhase(State northState, double northPhase, boolean confirm) {
        return where(planSetPhase(northState, northPhase, confirm), " in the north");
    }

    /** `/season set day <d>`: day {@code d} of the compass-north year (1 at the turn of the compass-north spring). */
    public static Plan planSetNorthDay(State northState, int day, boolean confirm) {
        return where(planSetDay(northState, day, confirm), " in the north");
    }

    /** The same plan with the hemisphere wording appended to its label (or its "already" text). */
    private static Plan where(Plan p, String suffix) {
        if (p instanceof AlreadyThere a) return new AlreadyThere(a.season(), a.part(), suffix);
        if (p instanceof Move m) {
            return new Move(m.days(), m.needsConfirm(), m.confirmed(), m.clockDrainSeconds(), m.atmosphereSeconds(),
                    m.catchUpSeconds(), m.rateChanges(), m.label() + suffix);
        }
        return p;
    }

    /** `/season set phase <0..1>`: an explicit local phase. */
    public static Plan planSetPhase(State state, double targetPhase, boolean confirm) {
        Plan gate = gate(state);
        if (gate != null) return gate;
        if (!(targetPhase >= 0.0 && targetPhase < 1.0)) return new Invalid("phase must be 0 up to but not including 1");
        int days = forwardDays(SeasonCalendar.wrap(state.localPhaseNow()), targetPhase);
        if (days == 0) return new AlreadyThere(Season.ofPhase(targetPhase), Part.ofPhase(Season.ofPhase(targetPhase), targetPhase));
        return move(state, days, confirm, "phase " + trim(targetPhase));
    }

    /** `/season set day <1..32>`: day N of the year, counted from 1 at the turn of the northern spring (phase (N - 1) / 32). */
    public static Plan planSetDay(State state, int day, boolean confirm) {
        if (day < 1 || day > Year.DAYS) return new Invalid("day must be 1.." + Year.DAYS);
        Plan gate = gate(state);
        if (gate != null) return gate;
        // A jump keeps the time of day. Rounding to the closest start of day
        // after midday would land one date early or skip 31 days for today.
        double now = SeasonCalendar.wrap(state.localPhaseNow());
        int days = Math.floorMod(day - SeasonHemisphere.dayOfPhase(now), Year.DAYS);
        if (days == 0) {
            Season season = Season.ofPhase(now);
            return new AlreadyThere(season, Part.ofPhase(season, now));
        }
        return move(state, days, confirm, "day " + day);
    }

    /** `/season skip <days 1..32>`. */
    public static Plan planSkip(State state, int days, boolean confirm) {
        if (days < 1 || days > SKIP_MAX_DAYS) return new Invalid("days must be 1.." + SKIP_MAX_DAYS);
        Plan gate = gate(state);
        if (gate != null) return gate;
        return move(state, days, confirm, "");
    }

    /** Whole forward days from {@code now} to {@code target}, {@code round(floorMod(target - now, 1) * 32) mod 32}: 0..31. */
    public static int forwardDays(double now, double target) {
        double delta = SeasonCalendar.wrap(target - now);
        return (int) (Math.round(delta * Year.DAYS) % Year.DAYS);
    }

    /** The weather clock's own drain of a {@code days} jump in seconds: {@code days * 24,000 / 1,280} server ticks. */
    public static double clockDrainSeconds(int days) {
        return days * (double) Year.TICKS_A_DAY / CLOCK_DRAIN_TICKS_PER_TICK / SERVER_TICKS_PER_SECOND;
    }

    /** The atmosphere's catch-up for {@code days}: its whole-year figure scaled by {@code days / 32}. */
    public static double atmosphereSeconds(double secondsPerYear, int days) {
        return secondsPerYear * days / Year.DAYS;
    }

    /** The reply's catch-up estimate: the larger of the clock drain and the atmosphere. */
    public static double catchUpSeconds(int days, double atmosphereSecondsPerYear) {
        return Math.max(clockDrainSeconds(days), atmosphereSeconds(atmosphereSecondsPerYear, days));
    }

    private static Plan gate(State state) {
        if (state.catchingUp()) {
            double left = Math.max(0.0, state.catchUpSecondsLeft());
            return new Refused("still catching up (" + Math.round(left) + " s left)", left);
        }
        return null;
    }

    private static Plan move(State state, int days, boolean confirm, String label) {
        if (state.processedWeatherTick() > Long.MAX_VALUE - days * Year.TICKS_A_DAY) {
            return new Refused("the requested move exceeds the weather clock range", 0.0);
        }
        boolean slowed = state.rateMilli() != SeasonCalendar.RATE_NORMAL_MILLI;
        List<RateChange> changes = List.of();
        if (slowed) {
            // Two segments: rate 1 from now to now + D days, then the previous rate again, so the target is reached exactly.
            if (state.segmentCount() > SeasonCalendar.MAX_SEGMENTS - 2) {
                return new Refused("the season calendar is full; wait for it to prune", 0.0);
            }
            long now = state.processedWeatherTick();
            changes = List.of(new RateChange(now, SeasonCalendar.RATE_NORMAL_MILLI),
                    new RateChange(now + days * Year.TICKS_A_DAY, state.rateMilli()));
        }
        double drain = clockDrainSeconds(days), atmos = atmosphereSeconds(state.atmosphereSecondsPerYear(), days);
        return new Move(days, days > CONFIRM_ABOVE_DAYS, confirm, drain, atmos, Math.max(drain, atmos), changes, label);
    }

    private static String trim(double v) {
        return String.format(java.util.Locale.ROOT, "%.4g", v);
    }
}
