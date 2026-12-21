package org.realisticworldgen.planet.atmosphere;

import java.util.HashMap;
import java.util.Map;

/**
 * The diagnosed values of one step that the quantised frame publishes (ATMOSPHERE-DESIGN 1.3, 4.3, task T21).
 *
 * <p>Diagnosed each step, never stored in {@link AtmosState}: cloud covers, precipitation, wind, humidity, instability,
 * heights and the day climate of each atmos cell, plus the rate of each convective cell's precipitation core. Arrays are
 * indexed by atmos cell in the grid order of {@link AtmosGrid}; the surface air temperature and the cloud water are read
 * from the state itself, so they are not repeated here.
 *
 * <p>The frame quantiser (T21) reads the frame arrays; the stepper ({@link AtmosphereStepper}, T19) fills all of them and
 * adds the steering wind, the frontal diagnostic, {@code Tday}, the step's lid and guard counts (revision 2) and the
 * modules' reports for the soak. Pure: imports only {@code java.*}. Nothing validates a value: the quantiser clamps and
 * counts (4.3), and a NaN is replaced there.
 */
public final class AtmosDiagnostics {
    /** Atmos cells covered by every array. */
    public final int count;

    /** Cloud covers in [0, 1]: low (stratus, cumulus, fog), mid (altostratus, nimbostratus), high (cirrus, anvil debris). */
    public final float[] cloudLow, cloudMid, cloudHigh;

    /** Scaled stratiform plus drizzle in ledger mm/tick, and the local rain fraction for all sources. */
    public final float[] precip, rainFrac;

    /** Drizzle share of the precipitation in [0, 1]; the frame flags a share of at least 0.5 (4.3, bit 3). */
    public final float[] drizzleShare;

    /** The step's weather-motion scale ({@link AtmosMotion}); the frame publishes velocities times it. */
    public double motionScale = AtmosMotion.UNSCALED;

    /** Low-level wind in m/s (the diagnosed {@code V_low}). */
    public final float[] windX, windZ;

    /** Relative humidity in [0, 1] and convective available potential energy in J/kg. */
    public final float[] rh, cape;

    /** Pressure anomaly {@code p'} in hPa. */
    public final float[] pPrime;

    /** Mean surface height {@code h̄} in blocks (static terrain, copied from {@link AtmosStatics} by the stepper). */
    public final float[] hMeanY;

    /** Lifting condensation level and equilibrium level in blocks above {@code h̄}. */
    public final float[] lcl, el;

    /** Day-mean air temperature {@code Tday} in °C (the frame's last byte, 4.3). */
    public final float[] tDay;

    /**
     * The dry-air weight of a commanded sandstorm per atmos cell in [0, 1] (null when none is active): the frame publishes the
     * cell's cloud water times {@code 1 - dryAir}, so a haboob's air carries no rain cloud.
     */
    public float[] dryAir;

    /** Freezing-rain flag, fog flag (2.6), and the gust-ring cooling flag of the cell. */
    public final boolean[] freezing, fog, ringCooling;

    /** The low-cloud type of 2.6 (never null; {@link AtmosMicrophysics.LowType#NONE} when clear). */
    public final AtmosMicrophysics.LowType[] lowType;

    /** Steering wind {@code V_steer} in m/s (filled by the stepper, T19; the frame does not carry it). */
    public final float[] steerX, steerZ;

    /** The frontal diagnostic {@code F = |∇θs|·max(0, −div V_low)} of 2.7 per atmos cell (stepper, T19). */
    public final float[] frontal, blocking;

    /**
     * Step totals of the cloud heights (revision 2, T19), over the column layer stacks and the convective cells:
     * {@code capped} counts the heights the tropopause lid or a cell's dome cap moved; {@code clamped} only the guard
     * clamps, the heights the numeric output guard of 2.6.1 replaced ({@code CloudGeometry.Counted.guarded}; soak criterion
     * 20 requires 0); {@code inputClamped} the ordinary input clamps of {@link CloudGeometry} (an age fraction past 1, an
     * instability beyond ±30, an equilibrium level under the base, and the like), which are not errors. No height is
     * clamped to the build range anywhere.
     */
    public int capped, clamped, inputClamped;

    /** The step these diagnostics describe: its index {@code k}, its span in ticks and its sun tick (T19). */
    public long step;
    public int span;
    public long sunTick;

    /**
     * The full column diagnostics of the step (lift, buoyancy, condensation terms, the layer stack), for the soak and the
     * readout; null until a stepper fills it. The frame reads only the arrays declared above.
     */
    public AtmosColumn.Diagnostics column;

    /** What the step's modules reported (null until a stepper fills them). */
    public AtmosColumn.AdvectionReport advection;
    public AtmosSystems.Report systems;
    public AtmosCells.Report cells;
    /** What the tropical-cyclone stepping reported (SV-2; all zero while no cyclone exists). */
    public AtmosTropical.Report tropical;
    public Perturbations.Report perturbations;

    /** Precipitation-core rate of each convective cell in millimetres per tick, keyed by cell id. */
    private final Map<Long, Double> coreRate = new HashMap<>();

    /** Zeroed diagnostics over {@code count} atmos cells (a negative count is taken as zero). */
    public AtmosDiagnostics(int count) {
        int n = Math.max(0, count);
        this.count = n;
        this.cloudLow = new float[n];
        this.cloudMid = new float[n];
        this.cloudHigh = new float[n];
        this.precip = new float[n];
        this.rainFrac = new float[n];
        this.drizzleShare = new float[n];
        this.windX = new float[n];
        this.windZ = new float[n];
        this.rh = new float[n];
        this.cape = new float[n];
        this.pPrime = new float[n];
        this.hMeanY = new float[n];
        this.lcl = new float[n];
        this.el = new float[n];
        this.tDay = new float[n];
        this.freezing = new boolean[n];
        this.fog = new boolean[n];
        this.ringCooling = new boolean[n];
        this.lowType = new AtmosMicrophysics.LowType[n];
        java.util.Arrays.fill(lowType, AtmosMicrophysics.LowType.NONE);
        this.steerX = new float[n];
        this.steerZ = new float[n];
        this.frontal = new float[n];
        this.blocking = new float[n];
    }

    /** The ids that have a core rate, in ascending order (for tests and the soak). */
    public long[] coreRateIds() {
        return coreRate.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
    }

    /** Sets the precipitation-core rate (mm per tick at the core) of the convective cell with this id. */
    public void setCoreRate(long cellId, double millimetresPerTick) {
        coreRate.put(cellId, millimetresPerTick);
    }

    /** The core rate of a convective cell in mm per tick, 0 when none was set. */
    public double coreRate(long cellId) {
        Double v = coreRate.get(cellId);
        return v == null ? 0.0 : v;
    }
}
