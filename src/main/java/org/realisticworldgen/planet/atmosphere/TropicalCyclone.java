package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.List;

/**
 * A tropical cyclone (hurricane, typhoon): a parameterised vortex stepped by the atmosphere, not a resolved storm
 * (SEVERE-VORTICES 1.1, task SV-1). Plain mutable data with no validation, like {@link SynopticSystem}; {@link #copy()} is
 * deep. SV-1 only holds the data; the physics that fills it is {@link AtmosTropical}'s (a later lane).
 */
public final class TropicalCyclone {
    /** Life-cycle stage, in record order (the record's stage byte is the ordinal). */
    public enum Stage { DISTURBANCE, DEPRESSION, STORM, HURRICANE, EXTRATROPICAL, REMNANT }

    public long id, parentId;

    /** Centre in blocks and motion in m/s. */
    public double x, z, vx, vz;

    /** 1-minute surface maximum wind, m/s (0 to 85). */
    public double vmax;

    /** Radius of maximum wind, blocks (500 to 2,600). */
    public double rmw;

    /** Holland shape parameter (1.0 to 2.0). */
    public double b = 1.0;

    /** Condensed water held, ledger mm times block squared (the cells' ledger unit). */
    public double water;

    public Stage stage = Stage.DISTURBANCE;

    /** Age and ticks spent with the centre over land. */
    public long age, landTicks;

    /** Hashed at birth: size factor (0.8 to 1.3), rainband phase offset (radians), spiral arms (2 to 4). */
    public double sizeFactor = 1.0, bandPhase;
    public int arms = 3;

    /** True when made by {@code /weather hurricane}. */
    public boolean commanded;

    /** True while the centre is over water (set by the stepper; the record's bit 2). */
    public boolean overWater = true;

    /** True for an anticyclonic vortex (never natural; the record's bit 0). */
    public boolean anticyclonic;

    /** The INTEGRATED band phase {@code Φb}, radians in [0, 2π): advanced by the stepper every step, never {@code ωb · t}. */
    public double phi;

    /** The past track: up to {@link VortexParams#TRACK_MAX} positions {x, z}, oldest first, one per 1,200 ticks. */
    public final List<double[]> track = new ArrayList<>();

    /** A deep copy. */
    public TropicalCyclone copy() {
        TropicalCyclone c = new TropicalCyclone();
        c.id = id;
        c.parentId = parentId;
        c.x = x;
        c.z = z;
        c.vx = vx;
        c.vz = vz;
        c.vmax = vmax;
        c.rmw = rmw;
        c.b = b;
        c.water = water;
        c.stage = stage;
        c.age = age;
        c.landTicks = landTicks;
        c.sizeFactor = sizeFactor;
        c.bandPhase = bandPhase;
        c.arms = arms;
        c.commanded = commanded;
        c.overWater = overWater;
        c.anticyclonic = anticyclonic;
        c.phi = phi;
        for (double[] p : track) c.track.add(p.clone());
        return c;
    }
}
