package org.realisticworldgen.planet.season;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

import org.realisticworldgen.planet.Year;

/**
 * SN-7a: the pure scheduler and runner behind {@code SeasonService} (SEASONS 3.3, 4.1, 5.5). It never touches the world,
 * a thread or a clock of its own, so every rule is a unit test.
 *
 * <ul>
 *   <li><b>Boundaries.</b> The field steps whenever the processed weather tick passes the next
 *       {@value #STEP_TICKS}-tick boundary ({@link #plan}); a step is one fine slice on the live forcing.</li>
 *   <li><b>Catch-up.</b> A backlog of more than a day steps in day-long COARSE slices on the climatology (the field's
 *       diurnal integrals make one day-long slice land where twenty fine ones do), after fine slices up to the next day
 *       boundary and followed by fine slices for the last partial day. A backlog of a year or more is not stepped at all:
 *       the field's memory is one year, so it spins up at the target instead ({@link Plan#respin()}).</li>
 *   <li><b>Failure policy (5.5).</b> A step that throws, produces a non-finite value or (in a catch-up) runs over its time
 *       budget is applied again from the climatology; if that fails too the field is restored and the slice skipped. The
 *       cursor ADVANCES in every case, so a cosmetic service can never hold retention.</li>
 * </ul>
 */
public final class SeasonStepper {
    /** The step boundary in weather ticks: one minute of game time. */
    public static final long STEP_TICKS = 1200;
    /** A day-long coarse slice. */
    public static final long DAY_TICKS = SeasonLaws.DAY_TICKS;
    /** A backlog of this many ticks (a year) or more re-spins the field. */
    public static final long RESPIN_TICKS = Year.DAYS * DAY_TICKS;

    /** One slice to run; {@code coarse} slices are day-long and use the climatology only. */
    public record Step(long from, long to, boolean coarse) {
        public Step {
            if (to <= from) throw new IllegalArgumentException("empty step");
        }
    }

    /** What to do between a cursor and a processed tick: nothing, a respin at {@code target}, or the {@code steps}. */
    public record Plan(long cursor, long target, boolean respin, List<Step> steps) {
        public Plan {
            steps = List.copyOf(steps);
        }

        public boolean empty() {
            return !respin && steps.isEmpty();
        }
    }

    /** The last step boundary at or below a processed weather tick. */
    public static long boundary(long processedTick) {
        if (processedTick < Long.MIN_VALUE / STEP_TICKS * STEP_TICKS) {
            throw new IllegalArgumentException("season boundary precedes the tick range");
        }
        return Math.floorDiv(processedTick, STEP_TICKS) * STEP_TICKS;
    }

    private static boolean yearBehind(long cursor, long target) {
        return target >= Long.MIN_VALUE + RESPIN_TICKS && cursor <= target - RESPIN_TICKS;
    }

    /**
     * The steps from {@code cursor} (the end tick of the last applied slice, a multiple of {@link #STEP_TICKS}) to the last
     * boundary at or below {@code processedTick}. Nothing when the next boundary has not passed yet.
     */
    public static Plan plan(long cursor, long processedTick) {
        long target = boundary(processedTick);
        if (target <= cursor) return new Plan(cursor, cursor, false, List.of());
        if (yearBehind(cursor, target)) return new Plan(cursor, target, true, List.of());
        if (cursor % STEP_TICKS != 0) throw new IllegalArgumentException("unaligned season cursor");
        List<Step> steps = new ArrayList<>();
        long c = cursor;
        while (c < target) {
            long backlog = target - c;
            if (backlog > DAY_TICKS && Math.floorMod(c, DAY_TICKS) != 0) {
                steps.add(new Step(c, c + STEP_TICKS, false)); // fine, up to the next day boundary
                c += STEP_TICKS;
            } else if (backlog > DAY_TICKS) {
                steps.add(new Step(c, c + DAY_TICKS, true));
                c += DAY_TICKS;
            } else {
                steps.add(new Step(c, c + STEP_TICKS, false));
                c += STEP_TICKS;
            }
        }
        return new Plan(cursor, target, false, steps);
    }

    // ---- running

    /** Reports a failure (the service logs one line per kind) and a catch-up time-out. */
    public interface Listener {
        void failed(String kind, Throwable cause);
    }

    /** Why the field was spun up or loaded, for the log line and the tests. */
    public enum Origin { LOADED, SPUN_UP, RESPUN_STALE }

    /** The result of {@link #initialise}: where the cursor starts and why. */
    public record Init(long cursor, Origin origin, String warning) {}

    /**
     * Brings a fresh field to a ready state (3.3): decodes a saved blob when it matches (magic, schema, fingerprint, length,
     * CRC), otherwise (no blob, a blob that fails to decode, one ahead of the clock or a year or more behind) spins up on {@code climatology}
     * over the year before {@code processedTick}. The cursor is the last step boundary at or below it.
     */
    public static Init initialise(SeasonField field, byte[] saved, long fingerprint, SeasonForcing climatology, long processedTick) {
        long target = boundary(processedTick);
        String warning = "";
        if (saved != null) {
            var result = SeasonFieldCodec.decodeInto(saved, field, fingerprint);
            if (result.ok() && result.cursor() % STEP_TICKS == 0) {
                // A reset world can have the same model fingerprint. A future cursor
                // would freeze the old field until the clock reached that date again.
                if (result.cursor() <= target && !yearBehind(result.cursor(), target)) {
                    return new Init(result.cursor(), Origin.LOADED, "");
                }
                field.spinUp(climatology, target);
                return new Init(target, Origin.RESPUN_STALE, result.cursor() > target
                        ? "saved season cursor " + result.cursor() + " is ahead of " + target : "");
            }
            warning = result.ok() ? "cursor " + result.cursor() + " is not on a step boundary" : result.problem();
            field.clearState();
        }
        field.spinUp(climatology, target);
        return new Init(target, Origin.SPUN_UP, warning);
    }

    private final SeasonField work, backup;
    private final SeasonForcing primary, fallback;
    private final Listener listener;
    private final LongSupplier nanoClock;
    private final long stepBudgetNanos;
    private long cursor;

    /**
     * @param work     the field that is stepped
     * @param backup   a twin of {@code work}, restored when a step fails half way
     * @param primary  the live forcing for fine slices (the frame forcing), or null: then every slice is the fallback
     * @param fallback the climatology forcing (coarse slices, failures)
     * @param stepBudgetMs a fine step of a multi-step plan that takes longer than this moves the rest of the plan to the
     *                     climatology (0 or less: no budget)
     * @param nanoClock    {@code System::nanoTime} in production, a fake in tests
     */
    public SeasonStepper(SeasonField work, SeasonField backup, SeasonForcing primary, SeasonForcing fallback, Listener listener,
                         long cursor, long stepBudgetMs, LongSupplier nanoClock) {
        if (work == null || backup == null || fallback == null || listener == null || nanoClock == null) {
            throw new IllegalArgumentException("stepper inputs");
        }
        this.work = work;
        this.backup = backup;
        this.primary = primary;
        this.fallback = fallback;
        this.listener = listener;
        this.cursor = cursor;
        this.stepBudgetNanos = stepBudgetMs <= 0 ? Long.MAX_VALUE : stepBudgetMs * 1_000_000L;
        this.nanoClock = nanoClock;
    }

    /** The end tick of the last applied (or skipped) slice. */
    public long cursor() {
        return cursor;
    }

    public void setCursor(long cursor) {
        this.cursor = cursor;
    }

    /** Runs a plan; the cursor ends at the plan's target in every case. Returns the number of steps that fell back. */
    public int run(Plan plan) {
        if (plan.empty()) return 0;
        if (plan.respin()) {
            work.spinUp(fallback, plan.target());
            cursor = plan.target();
            return 0;
        }
        int fallbacks = 0;
        boolean overBudget = false;
        boolean catchUp = plan.steps().size() > 1;
        for (Step step : plan.steps()) {
            SeasonForcing forcing = step.coarse() || overBudget ? fallback : primary == null ? fallback : primary;
            long t0 = nanoClock.getAsLong();
            if (applyStep(step, forcing)) fallbacks++;
            if (catchUp && forcing == primary && nanoClock.getAsLong() - t0 > stepBudgetNanos) {
                overBudget = true;
                listener.failed("step over budget", new IllegalStateException("fine step took "
                        + (nanoClock.getAsLong() - t0) / 1_000_000L + " ms during a catch-up"));
            }
            cursor = step.to();
        }
        return fallbacks;
    }

    /** One step with the failure policy; true when it fell back to the climatology or was skipped. */
    private boolean applyStep(Step step, SeasonForcing forcing) {
        backup.copyStateFrom(work);
        try {
            work.step(forcing.slice(step.from(), step.to()));
            if (!work.allFinite()) throw new IllegalStateException("non-finite season field after the step");
            return false;
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            work.copyStateFrom(backup);
            listener.failed(forcing == fallback ? "climatology step" : "step", failure);
        }
        if (forcing == fallback) return true; // the climatology itself failed: slice skipped, cursor still advances
        try {
            work.step(fallback.slice(step.from(), step.to()));
            if (!work.allFinite()) throw new IllegalStateException("non-finite season field after the climatology step");
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            work.copyStateFrom(backup);
            listener.failed("climatology step", failure);
        }
        return true;
    }
}
