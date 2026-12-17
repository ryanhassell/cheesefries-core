package org.realisticworldgen.planet.atmosphere;

/**
 * A command's perturbation: state that drifts with the steering wind, ramps in and out and expires (ATMOSPHERE-DESIGN
 * 1.4 and 6.1, task T7).
 *
 * <p>The kinds are the commands of section 6.1. Ramps last {@link #RAMP_TICKS} at each end. The centre drifts with
 * {@code V_steer} in the stepper; this object only holds where it was placed. {@link #parameters} holds the
 * command-specific numbers (for example the requested hail size or the wind speed). Plain mutable data with no validation.
 */
public final class Perturbation {
    /** The commands of 6.1 that create one. */
    public enum Kind {
        STORM, RAIN, CLEAR, HAIL, BLIZZARD, THUNDERSNOW, FREEZING_RAIN, SANDSTORM, WIND,
        /** SV-12: a commanded hurricane, supercell tornado and waterspout. Appended last so every saved ordinal is unchanged. */
        TROPICAL_CYCLONE, TORNADO, WATERSPOUT
    }

    /** Ramp-in and ramp-out length, ticks (1.4). */
    public static final int RAMP_TICKS = 600;

    public long id;
    public Kind kind = Kind.STORM;

    /** Centre in blocks, radius in blocks and intensity (a command's multiplier). */
    public double x, z, radius, intensity;

    /** The step at which it starts being applied, and the step at which it ends. */
    public long applyStep, endStep;

    /** Command-specific parameters; never null. */
    public double[] parameters = new double[0];

    /** A deep copy: the parameter array is copied too. */
    public Perturbation copy() {
        Perturbation p = new Perturbation();
        p.id = id;
        p.kind = kind;
        p.x = x;
        p.z = z;
        p.radius = radius;
        p.intensity = intensity;
        p.applyStep = applyStep;
        p.endStep = endStep;
        p.parameters = parameters.clone();
        return p;
    }
}
