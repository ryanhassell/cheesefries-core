package org.realisticworldgen.planet.atmosphere;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;

/** Standalone one-band benchmark. Keep frame construction inside the measurement, station sampling outside. */
final class WeatherStepCost {
    private static final ThreadMXBean JVM = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private final long[] cpu, wall;
    private long start, startCpu, startBytes, allocated, peak;
    private int count;

    WeatherStepCost(int steps) {
        cpu = new long[steps];
        wall = new long[steps];
    }

    void start() {
        startBytes = JVM.getCurrentThreadAllocatedBytes();
        startCpu = JVM.getCurrentThreadCpuTime();
        start = System.nanoTime();
    }

    void stop() {
        wall[count] = System.nanoTime() - start;
        cpu[count++] = JVM.getCurrentThreadCpuTime() - startCpu;
        allocated += JVM.getCurrentThreadAllocatedBytes() - startBytes;
        Runtime runtime = Runtime.getRuntime();
        peak = Math.max(peak, runtime.totalMemory() - runtime.freeMemory());
    }

    void print() {
        Arrays.sort(cpu);
        Arrays.sort(wall);
        System.out.printf(Locale.ROOT, "steps=%d cpuMean/50=%.3f/%.3fms wall50/95/max=%.3f/%.3f/%.3fms allocated=%.3fMiB/step peakUsed=%.1fMiB%n",
                count, Arrays.stream(cpu).average().orElseThrow() / 1e6, cpu[count / 2] / 1e6,
                wall[count / 2] / 1e6, wall[(int) (count * .95)] / 1e6,
                wall[count - 1] / 1e6, allocated / (1048576.0 * count), peak / 1048576.0);
    }

    static StepResult advance(AtmosphereStepper stepper, AtmosState state) {
        long tick = state.step * AtmosState.STEP_TICKS;
        var result = stepper.step(state, new StepInput(state.step, AtmosState.STEP_TICKS,
                AtmosphereStepper.sunFollowsWeather(tick), List.of(), VortexParams.NATURAL_SHIPPED, AtmosMotion.scale()));
        if (result.rejected() || result.sanitized() != 0 || !(result.closureError() < 1e-5))
            throw new AssertionError("Step " + state.step + " " + stepper.lastRejection() + " closure=" + result.closureError());
        return result;
    }

    static WeatherFrame frame(StepResult r, AtmosGrid grid, long seed) {
        long tick = r.next().step * AtmosState.STEP_TICKS;
        return FrameQuantizer.build(r.next(), r.diag(), grid, seed, Year.phase(tick), Year.withinDay(tick), 0);
    }

    /** Short cost screen from climatology, without a full spin-up. */
    public static void main(String[] args) {
        AtmosMotion.setPercent(AtmosMotion.DEFAULT_PERCENT);
        long seed = Long.parseLong(args[1]);
        var size = PlanetConfig.Size.valueOf(args[0]);
        var model = new PlanetModel(seed, size.config());
        var stepper = AtmosphereStepper.of(model, seed, 1);
        var state = stepper.climatology(0, 0);
        var cost = new WeatherStepCost(21);
        System.out.printf("%s %d cells=%d%n", size, seed, state.count());
        for (int i = -10; i < 21; i++) {
            if (i >= 0) cost.start();
            var result = advance(stepper, state);
            var frame = frame(result, stepper.statics().grid(), seed);
            if (i >= 0) cost.stop();
            state = result.next();
            if (frame.tick() != state.step * AtmosState.STEP_TICKS) throw new AssertionError();
        }
        cost.print();
    }
}
