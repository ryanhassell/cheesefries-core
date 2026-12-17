package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import java.util.Objects;

/**
 * The inputs of one atmosphere step (ATMOSPHERE-DESIGN 2 step 0 and 3.1): {@code StepInput_k = {k, span, sunTick,
 * perturbations with applyStep == k}}. Nothing else feeds a step.
 *
 * <p>Numeric range is clamped, never refused: {@code span} is held to [{@link #MIN_SPAN}, {@link #MAX_SPAN}] (normal steps
 * are 100 ticks, fast catch-up steps 400). A null list becomes empty and null entries are dropped. Callers that need to
 * count a clamp compare the requested span with {@link #span()}.
 *
 * <p>{@code naturalGenesis} (SV-20, SEVERE-VORTICES-V2 3.7) says whether natural vortex births may run in this step: only the
 * service passes {@code VortexParams.NATURAL_SHIPPED && severe_weather rule}, and the soak passes true. The 4-argument
 * constructor defaults it to {@code false}, so unit tests, goldens and tools are unchanged. It is not part of the state
 * digest and the save codec does not write it: a {@code StepInput} decoded from a save carries false.
 */
public record StepInput(long step, int span, long sunTick, List<Perturbation> newPerturbations, boolean naturalGenesis,
                        double motionScale) {
    /** Smallest and largest span a step may cover, ticks. */
    public static final int MIN_SPAN = 1;
    public static final int MAX_SPAN = 400;

    /** The convenience form: natural genesis off, weather moving at the wind's speed. */
    public StepInput(long step, int span, long sunTick, List<Perturbation> newPerturbations) {
        this(step, span, sunTick, newPerturbations, false, AtmosMotion.UNSCALED);
    }

    /** Weather moving at the wind's speed ({@link AtmosMotion#UNSCALED}). */
    public StepInput(long step, int span, long sunTick, List<Perturbation> newPerturbations, boolean naturalGenesis) {
        this(step, span, sunTick, newPerturbations, naturalGenesis, AtmosMotion.UNSCALED);
    }

    public StepInput {
        motionScale = AtmosMotion.clamp(motionScale);
        span = clampSpan(span);
        newPerturbations = newPerturbations == null
                ? List.of()
                : newPerturbations.stream().filter(Objects::nonNull).map(Perturbation::copy).toList();
    }

    /** The span held to its range. Pure; no throw. */
    public static int clampSpan(int span) {
        return Math.clamp(span, MIN_SPAN, MAX_SPAN);
    }
}
