package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import java.util.Objects;

/**
 * Pure state machine that decides what the atmosphere worker does next (ATMOSPHERE-DESIGN 3.4, 3.6 and 3.9). It owns no
 * thread and reads no clock: the service supplies the weather target, the observed day clock, the clock's observation and
 * the game time, and receives one {@link Action}. Every transition returns a new immutable {@link State}.
 *
 * <p>Steps and frames (1.1, 2.12): step index {@code k} reads frame {@code k} and frame {@code k} is the state at weather
 * tick {@code 100k}. The invariant {@code frameTick = 100 * committedStep} holds in every state, also during a catch-up. A
 * normal step advances the index by 1 ({@link #NORMAL_SPAN} ticks); a fast step (2.12) advances it by 4
 * ({@link #FAST_SPAN} ticks), so it covers the step indices {@code k} to {@code k + 3} in one call.
 *
 * <p>Clock and sun (3.4): a step at frame tick {@code L} sees the sun {@code observedDay - (target - L)}, and the observed
 * day itself when the clock reports {@link WeatherClock.Observation#FROZEN}. A forward jump (sleep, {@code /time add})
 * arrives as backlog, so the skipped night is simulated with a night sun. Steps run at {@link #NORMAL_SPAN} while the
 * backlog is at most one game day. Above one day a step is {@link #FAST_SPAN} only when the committed frame is a multiple
 * of {@link #FAST_SPAN}; otherwise the scheduler takes a normal step first, so at most three normal steps come before a
 * fast run. Every fast step therefore starts and ends on a multiple of 400, which is a multiple of 1,200 and of 24,000.
 * A coarse slice of 5.1 can close on a day boundary exactly, and no step range straddles one. The span is chosen from the
 * target seen when {@link #decide} is called, so where a long catch-up switches from fast to normal steps depends on when
 * the worker asks. The persisted {@code StepInput} makes a reload continue the same run; two uninterrupted runs may still
 * differ in that switch point, because the worker's timing decides it.
 *
 * <p>Run-ahead and publication (3.6): while the target is {@code t}, the bracket is {@code b = floor(t / 100) * 100}. The
 * pair of frames {@code b} and {@code b + 100} may be published as soon as both are committed, which is the first moment
 * the bracket is served, and the worker then runs ahead to frame {@code b + 200}. Publication never happens during a
 * catch-up: a step is taken while the committed frame is below the bracket's pair, and the pair holds until the backlog is
 * under one step. A fast step never skips a pair frame, because it only starts when the backlog exceeds one game day.
 *
 * <p>Failures and pauses (3.9): a failed step is retried from the same input on the next game tick. Three failures whose
 * window spans at most {@link #FAILURE_WINDOW_TICKS} pause the atmosphere for {@link #PAUSE_TICKS}. Three pauses in one
 * game day make the pause permanent until restart: the day is the calendar day {@code floorDiv(gameTick, 24,000)}, not a
 * sliding 24,000-tick window, so pauses that straddle midnight count separately. Pauses start about 6,002 ticks apart at the
 * fastest (a pause, then three immediate failures), so a persistent failure becomes permanent within about two game days. {@link State#afterRestart()} lifts a
 * permanent pause and starts a fresh failure and pause count; the totals are kept. A failure is logged at most once per
 * {@link #LOG_THROTTLE_TICKS}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Nothing throws on a numeric range. An
 * out-of-range input is clamped to the nearest legal value and the clamp is counted in {@link Health#clamps()}.
 */
public final class AtmosphereScheduler {
    /** Ticks per normal step: frame {@code k} is the state at tick {@code 100k} in normal stepping (1.1). */
    public static final long NORMAL_SPAN = 100;
    /**
     * Ticks per fast step during a catch-up (2.12). A fast step is issued only from a frame that is a multiple of this span
     * (see {@link #decide}), so each fast step ends on a multiple of it: 1,200 and 24,000 are multiples of 400.
     */
    public static final long FAST_SPAN = 400;
    /** A backlog above this many ticks is caught up with fast steps; at or below it, normal steps (3.4). */
    public static final long FAST_BACKLOG_TICKS = Year.TICKS_A_DAY;
    /** The committed frame must reach the bracket start plus this (frames k+1 and k+2 beyond the bracket, 3.6). */
    public static final long RUN_AHEAD_TICKS = 200;
    /** Failures inside {@link #FAILURE_WINDOW_TICKS} that trigger a pause (3.9). */
    public static final int FAILURES_TO_PAUSE = 3;
    /** Window, in ticks, that the failures to pause must fit inside (3.9). */
    public static final long FAILURE_WINDOW_TICKS = 1_200;
    /** Length of one pause, in ticks (3.9). */
    public static final long PAUSE_TICKS = 6_000;
    /** Pauses inside one game day that make the pause permanent until restart (3.9). */
    public static final int PAUSES_PER_DAY_LIMIT = 3;
    /** Minimum game ticks between two ERROR logs for failed steps (3.9). */
    public static final long LOG_THROTTLE_TICKS = 12_000;
    /** Sentinel for "no tick recorded yet". */
    public static final long NO_TICK = Long.MIN_VALUE;
    /** Pause end for a permanent pause: until restart. */
    public static final long FOREVER = Long.MAX_VALUE;
    /** Largest legal weather or game tick. Keeps every sum below in {@code long} range. */
    public static final long MAX_TICK = 1L << 50;
    /** Largest legal step index: the frame tick of that step is at most {@link #MAX_TICK}. */
    public static final long MAX_STEP = MAX_TICK / NORMAL_SPAN;

    /** What the worker does next. */
    public enum Kind {
        /** Run step {@link Action#step()} with {@link Action#span()} and {@link Action#sunTick()}. */
        STEP,
        /** Publish the frame pair of the bracket {@link Action#bracketTick()} by a single volatile swap. */
        PUBLISH,
        /** Nothing to do before {@link Action#untilGameTick()}. */
        WAIT,
        /** Paused until {@link Action#untilGameTick()} ({@link #FOREVER} means until restart). Mark the snapshot stale. */
        PAUSE
    }

    /**
     * One decision. Only the fields of the kind are meaningful; the others hold {@link #NO_TICK} or zero.
     *
     * <p>A STEP at index {@code k} with span {@code s} covers the step indices {@code k} to {@code k + s/100 - 1}, so the
     * journal entries whose {@code applyStep} lies in that range must be applied when the step starts (see
     * {@link #journalApplyStep}). A fast step never skips an entry.
     *
     * @param step committed step index to run, equal to the frame tick over 100 (STEP)
     * @param span ticks the step covers, {@link #NORMAL_SPAN} or {@link #FAST_SPAN} (STEP)
     * @param sunTick model sun at the step's frame, in day ticks (STEP)
     * @param untilGameTick game tick at which the decision may change (WAIT, PAUSE)
     * @param bracketTick bracket start of the pair to publish (PUBLISH)
     */
    public record Action(Kind kind, long step, long span, long sunTick, long untilGameTick, long bracketTick) {
        public static Action step(long step, long span, long sunTick) {
            return new Action(Kind.STEP, step, span, sunTick, NO_TICK, NO_TICK);
        }
        public static Action publish(long bracketTick) {
            return new Action(Kind.PUBLISH, 0, 0, 0, NO_TICK, bracketTick);
        }
        public static Action waitUntil(long untilGameTick) {
            return new Action(Kind.WAIT, 0, 0, 0, untilGameTick, NO_TICK);
        }
        public static Action pause(long untilGameTick) {
            return new Action(Kind.PAUSE, 0, 0, 0, untilGameTick, NO_TICK);
        }
    }

    /**
     * The inputs of one decision. {@code observation} is the clock's latest observation ({@link WeatherClock.Observation});
     * a stopped daylight cycle is {@code FROZEN}, and a sleep or {@code /time add} jump is {@code JUMPED}. A null observation
     * counts as {@code UNCHANGED}.
     */
    public record Input(long targetWeatherTick, long observedDayTime, WeatherClock.Observation observation, long nowGameTick) {}

    /** The result of {@link #decide}: the (clamp-counted) state and the action to take. */
    public record Decision(State state, Action action) {}

    /**
     * Failure bookkeeping and pause status (3.9).
     *
     * @param pausedUntilGameTick the pause lasts while {@code now < pausedUntilGameTick}
     * @param permanentlyPaused true after the third pause in one game day, until restart
     * @param pauseDay game day (floor of game tick over one day) of the pauses counted in {@code pausesInDay}
     * @param pausesInDay pauses that began in {@code pauseDay}
     * @param retryAtGameTick the failed step is retried at this game tick, or {@link #NO_TICK}
     * @param lastFailureTick game tick of the most recent failure, or {@link #NO_TICK}
     * @param secondLastFailureTick game tick of the failure before it, or {@link #NO_TICK}; with the most recent one it is the
     *     only history needed for the sliding failure window
     * @param lastLogGameTick game tick of the last logged failure, or {@link #NO_TICK}
     * @param failures failed steps in total
     * @param pauses pauses in total
     * @param clamps out-of-range values clamped so far
     */
    public record Health(long pausedUntilGameTick, boolean permanentlyPaused, long pauseDay, int pausesInDay,
                         long retryAtGameTick, long lastFailureTick, long secondLastFailureTick, long lastLogGameTick,
                         long failures, long pauses, long clamps) {
        public Health {
            if (pausesInDay < 0) { pausesInDay = 0; clamps++; }
            if (failures < 0) { failures = 0; clamps++; }
            if (pauses < 0) { pauses = 0; clamps++; }
            if (clamps < 0) clamps = 0;
        }

        /** A health record with no failures and no pause. */
        public static Health fresh() {
            return new Health(0, false, NO_TICK, 0, NO_TICK, NO_TICK, NO_TICK, NO_TICK, 0, 0, 0);
        }

        /** Whether the atmosphere is paused at {@code nowGameTick}; the snapshot is then stale (3.9). */
        public boolean paused(long nowGameTick) {
            return permanentlyPaused || nowGameTick < pausedUntilGameTick;
        }

        /**
         * The health after a server restart (3.9): the permanent pause is lifted, and the failure history and the pause count
         * of the game day start afresh. The totals ({@code failures}, {@code pauses}, {@code clamps}) and the log throttle are
         * kept. Call it once when the service starts, whether the state was loaded from a save or is new.
         */
        public Health afterRestart() {
            return new Health(0, false, NO_TICK, 0, NO_TICK, NO_TICK, NO_TICK, lastLogGameTick, failures, pauses, clamps);
        }

        Health plusClamps(long n) {
            return new Health(pausedUntilGameTick, permanentlyPaused, pauseDay, pausesInDay, retryAtGameTick,
                lastFailureTick, secondLastFailureTick, lastLogGameTick, failures, pauses, clamps + n);
        }
    }

    /**
     * The scheduler's persisted position: the committed step index and its weather tick, the bracket of the published
     * pair ({@link #NO_TICK} before the first publication) and the health record. The frame tick is always
     * {@code 100 * committedStep}; a {@code frameTick} passed in that disagrees is replaced and counted as a clamp, and
     * the step index is the authority.
     */
    public record State(long committedStep, long frameTick, long publishedBracketTick, Health health) {
        public State {
            int clamped = 0;
            long step = committedStep;
            if (step < 0 || step > MAX_STEP) { step = Math.clamp(step, 0, MAX_STEP); clamped++; }
            if (frameTick != NORMAL_SPAN * step) clamped++;
            committedStep = step;
            frameTick = NORMAL_SPAN * step;
            if (publishedBracketTick != NO_TICK && (publishedBracketTick < 0 || publishedBracketTick > MAX_TICK)) {
                publishedBracketTick = Math.clamp(publishedBracketTick, 0, MAX_TICK);
                clamped++;
            }
            if (health == null) { health = Health.fresh(); clamped++; }
            if (clamped > 0) health = health.plusClamps(clamped);
        }

        /**
         * A state at committed step {@code committedStep}, nothing published, no failures. The frame tick is taken from the
         * step index; pass {@code frameTick = 100 * committedStep}.
         */
        public static State start(long committedStep, long frameTick) {
            return new State(committedStep, frameTick, NO_TICK, Health.fresh());
        }

        /**
         * This state with the permanent pause lifted for a restart (see {@link Health#afterRestart()}). A new process has
         * published nothing, so the published bracket is reset to {@link #NO_TICK} and the current pair is published again
         * when it is due.
         */
        public State afterRestart() {
            return new State(committedStep, frameTick, NO_TICK, health.afterRestart());
        }

        State withClamps(long n) {
            return new State(committedStep, frameTick, publishedBracketTick, health.plusClamps(n));
        }
    }

    /**
     * Result of a failed step.
     *
     * @param state the state with the failure recorded
     * @param logError true when an ERROR log line is due (throttled to one per {@link #LOG_THROTTLE_TICKS})
     * @param pausedNow true when this failure started a pause (post one operator chat message)
     * @param pausedForRestart true when that pause is permanent until restart
     */
    public record FailureOutcome(State state, boolean logError, boolean pausedNow, boolean pausedForRestart) {}

    private AtmosphereScheduler() {}

    /**
     * Decides the next action. Priority: a permanent pause, then a timed pause, then a retry wait. Then, when the published
     * bracket is not the target's bracket and the committed frame has reached the bracket's pair ({@code b + 100}), the pair
     * is published. Otherwise a step runs while the committed frame is below {@code b + 200}, and the decision waits when
     * the run-ahead frame exists. The returned state differs from the input only by its clamp count.
     *
     * <p>Span (2.12, 3.4): {@link #FAST_SPAN} when the backlog is over {@link #FAST_BACKLOG_TICKS} and the frame is a
     * multiple of {@link #FAST_SPAN}; {@link #NORMAL_SPAN} otherwise. A retry after a failure is decided afresh from the
     * current frame and target, so a failed fast step can come back as a normal step when the switch point has moved. A
     * caller that needs the exact same input on retry (3.9) must keep the failed {@code Action} and run that instead.
     * A negative target is clamped to 0 and counted; spin-up before tick 0 must stay outside this scheduler.
     */
    public static Decision decide(State s, Input in) {
        Objects.requireNonNull(s, "state");
        Objects.requireNonNull(in, "input");
        int clamps = 0;
        long target = Math.clamp(in.targetWeatherTick(), 0, MAX_TICK);
        if (target != in.targetWeatherTick()) clamps++;
        long now = Math.clamp(in.nowGameTick(), 0, MAX_TICK);
        if (now != in.nowGameTick()) clamps++;
        WeatherClock.Observation observation = in.observation();
        if (observation == null) { observation = WeatherClock.Observation.UNCHANGED; clamps++; }
        State next = clamps == 0 ? s : s.withClamps(clamps);
        Health h = next.health();

        if (h.permanentlyPaused()) return new Decision(next, Action.pause(FOREVER));
        if (now < h.pausedUntilGameTick()) return new Decision(next, Action.pause(h.pausedUntilGameTick()));
        if (h.retryAtGameTick() != NO_TICK && now < h.retryAtGameTick()) {
            return new Decision(next, Action.waitUntil(h.retryAtGameTick()));
        }

        long frame = next.frameTick();
        long bracket = bracketStart(target);
        if (next.publishedBracketTick() != bracket && frame >= bracket + NORMAL_SPAN) {
            return new Decision(next, Action.publish(bracket));
        }
        if (frame < bracket + RUN_AHEAD_TICKS) {
            long backlog = target - frame;
            boolean fastAligned = backlog > FAST_BACKLOG_TICKS && Math.floorMod(frame, FAST_SPAN) == 0;
            long span = fastAligned ? FAST_SPAN : NORMAL_SPAN;
            long sun = sunTick(in.observedDayTime(), target, frame, observation == WeatherClock.Observation.FROZEN);
            return new Decision(next, Action.step(next.committedStep(), span, sun));
        }
        return new Decision(next, Action.waitUntil(now + 1));
    }

    /**
     * Records that the step returned by {@link #decide} ran and advanced the committed frame by {@code span} ticks. The
     * span is clamped to {@link #NORMAL_SPAN} .. {@link #FAST_SPAN} and rounded down to a multiple of {@link #NORMAL_SPAN};
     * the step index advances by {@code span / 100}, so the frame tick stays {@code 100 * committedStep}.
     */
    public static State stepCommitted(State s, long span) {
        Objects.requireNonNull(s, "state");
        long legal = Math.clamp(span, NORMAL_SPAN, FAST_SPAN) / NORMAL_SPAN * NORMAL_SPAN;
        int clamps = legal == span ? 0 : 1;
        long step = s.committedStep() + legal / NORMAL_SPAN;
        if (step > MAX_STEP) { step = MAX_STEP; clamps++; }
        Health h = clamps == 0 ? s.health() : s.health().plusClamps(clamps);
        return new State(step, NORMAL_SPAN * step, s.publishedBracketTick(), h);
    }

    /** Records that the pair of bracket {@code bracketTick} was published. */
    public static State published(State s, long bracketTick) {
        Objects.requireNonNull(s, "state");
        return new State(s.committedStep(), s.frameTick(), bracketTick, s.health());
    }

    /**
     * Records a failed step (the step that {@link #decide} last returned). The step is retried on the next game tick, or,
     * when the third failure falls within {@link #FAILURE_WINDOW_TICKS}, the atmosphere pauses for {@link #PAUSE_TICKS}.
     * A pause that is the third in one game day becomes permanent.
     */
    public static FailureOutcome stepFailed(State s, long nowGameTick) {
        Objects.requireNonNull(s, "state");
        long now = Math.clamp(nowGameTick, 0, MAX_TICK);
        State base = now == nowGameTick ? s : s.withClamps(1);
        Health h = base.health();
        boolean logError = h.lastLogGameTick() == NO_TICK || now - h.lastLogGameTick() >= LOG_THROTTLE_TICKS;
        long lastLog = logError ? now : h.lastLogGameTick();
        boolean triggersPause = h.secondLastFailureTick() != NO_TICK
            && now - h.secondLastFailureTick() <= FAILURE_WINDOW_TICKS;
        Health next;
        boolean pausedNow = false;
        boolean forever = false;
        if (!triggersPause) {
            next = new Health(h.pausedUntilGameTick(), h.permanentlyPaused(), h.pauseDay(), h.pausesInDay(),
                now + 1, now, h.lastFailureTick(), lastLog, h.failures() + 1, h.pauses(), h.clamps());
        } else {
            long day = Math.floorDiv(now, Year.TICKS_A_DAY);
            int inDay = h.pauseDay() == day ? h.pausesInDay() + 1 : 1;
            forever = inDay >= PAUSES_PER_DAY_LIMIT || h.permanentlyPaused();
            long until = forever ? FOREVER : now + PAUSE_TICKS;
            next = new Health(until, forever, day, inDay, NO_TICK, NO_TICK, NO_TICK, lastLog,
                h.failures() + 1, h.pauses() + 1, h.clamps());
            pausedNow = true;
        }
        return new FailureOutcome(new State(base.committedStep(), base.frameTick(), base.publishedBracketTick(), next),
            logError, pausedNow, forever);
    }

    /**
     * Journal assignment for a command (3.6): {@code applyStep = max(firstUnstartedStep, floor(t / 100) + 2)}, where {@code t}
     * is the target weather tick when the command arrives. The value is the step index at which the run-ahead frame of that
     * target is computed, so it is also the committed step index once the run-ahead frame exists (see
     * {@link #decide}). Pass the next step index that no worker has started; the result is never below it, so a started step
     * never receives a command. A fast step starting at {@code k} applies every entry with {@code applyStep} in
     * {@code [k, k + span/100)} when it starts, so it never skips an entry.
     */
    public static long journalApplyStep(long firstUnstartedStep, long targetWeatherTick) {
        long target = Math.clamp(targetWeatherTick, 0, MAX_TICK);
        long applyStep = Math.floorDiv(target, NORMAL_SPAN) + 2;
        return Math.max(Math.clamp(firstUnstartedStep, 0, MAX_STEP), applyStep);
    }

    /**
     * The model sun for a step at frame tick {@code frameTick}: {@code floorMod(observedDay - (target - frameTick), 24,000)},
     * or {@code floorMod(observedDay, 24,000)} while the daylight cycle is frozen (3.4).
     */
    public static long sunTick(long observedDayTime, long targetWeatherTick, long frameTick, boolean frozen) {
        long day = Math.floorMod(observedDayTime, Year.TICKS_A_DAY);
        long offset = frozen ? 0 : Math.floorMod(targetWeatherTick - frameTick, Year.TICKS_A_DAY);
        return Math.floorMod(day - offset, Year.TICKS_A_DAY);
    }

    /** Start of the 100-tick bracket that contains {@code tick} (for a legal, non-negative tick). */
    public static long bracketStart(long tick) {
        return Math.floorDiv(tick, NORMAL_SPAN) * NORMAL_SPAN;
    }
}
