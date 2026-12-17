package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared runs for the stepper tests (T19) on the small test planets of {@link AtmosTestPlanets}.
 *
 * <p>A run starts at climatology at noon of a midsummer day (a multiple of 1,200 ticks, so slices align), with the sun
 * following the weather clock: sun tick 0 is sunrise (06:00), 6,000 is noon, 9,000 the 15:00 heating maximum (2.1). The {@link #lively} calibration multiplies {@code λ0} by 20 so that convective cells are
 * born on the 8 km planet within a test's few hundred steps; commands add a commanded storm, a rain low and a wind
 * anomaly, so every object path of the step is exercised. Nothing here asserts; the test classes do.
 */
final class StepperRuns {
    private StepperRuns() {}

    static final long SEED = AtmosTestPlanets.SEED;

    /** Noon of the midsummer day (its day start, sunrise, plus 6,000 ticks), a multiple of 1,200 ticks. */
    static final long SUMMER_NOON =
            Math.floorDiv(Math.round(Year.SUMMER * Year.TICKS), Year.TICKS_A_DAY) * Year.TICKS_A_DAY + 6_000L;

    static PlanetModel model(boolean wrapped) {
        return wrapped ? AtmosTestPlanets.wrapped() : AtmosTestPlanets.bounded();
    }

    static AtmosStatics statics(boolean wrapped) {
        return wrapped ? AtmosTestPlanets.wrappedStatics() : AtmosTestPlanets.boundedStatics();
    }

    /** {@code λ0 × 20} and the design's cap: cells are born on the small planet. */
    static AtmosCells.Params lively(AtmosStatics st) {
        return new AtmosCells.Params(20 * AtmosCells.LAMBDA0, AtmosCells.cap(st.grid()));
    }

    static AtmosphereStepper stepper(boolean wrapped, int threads) {
        AtmosStatics st = statics(wrapped);
        return new AtmosphereStepper(model(wrapped), st, SEED, threads, lively(st), AtmosSystems.Params.DEFAULT,
                LedgerSliceStore.DEFAULT_KEEP_WITHOUT_CONSUMERS);
    }

    static long sun(long tick) {
        return AtmosphereStepper.sunFollowsWeather(tick);
    }

    /** The state at climatology at {@code tick}. */
    static AtmosState start(AtmosphereStepper s, long tick) {
        return s.climatology(tick, sun(tick));
    }

    /**
     * The commands of a run, by the step they apply at (relative to the first step): a commanded storm near the centre at
     * step 5, a rain low at step 30 and a wind anomaly at step 60.
     */
    static List<Perturbation> commands(long firstStep, long k) {
        long rel = k - firstStep;
        List<Perturbation> out = new ArrayList<>();
        if (rel == 5) {
            out.add(Perturbations.command(Perturbation.Kind.STORM, 0x51L, k, 600, -400, 1.5, 9_000, true));
        } else if (rel == 30) {
            out.add(Perturbations.command(Perturbation.Kind.RAIN, 0x52L, k, -1_500, 1_000, 1.0, 12_000, true));
        } else if (rel == 60) {
            out.add(Perturbations.command(Perturbation.Kind.WIND, 0x53L, k, 0, 0, 1.0, 6_000, true, 18.0, 0.7));
        }
        return out;
    }

    /** The normal step input of state {@code s} with the run's commands. */
    static StepInput input(AtmosState s, long firstStep) {
        long tick = s.step * AtmosState.STEP_TICKS;
        return new StepInput(s.step, AtmosphereStepper.NORMAL_SPAN, sun(tick), commands(firstStep, s.step));
    }

    /** The inputs of {@code count} normal steps from {@code firstStep} (with the run's commands). */
    static List<StepInput> inputs(long firstStep, long fromStep, int count) {
        List<StepInput> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long k = fromStep + i;
            out.add(new StepInput(k, AtmosphereStepper.NORMAL_SPAN, sun(k * AtmosState.STEP_TICKS),
                    commands(firstStep, k)));
        }
        return out;
    }
}
