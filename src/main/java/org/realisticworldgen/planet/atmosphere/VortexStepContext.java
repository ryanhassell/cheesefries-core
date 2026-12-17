package org.realisticworldgen.planet.atmosphere;

import java.util.List;

/**
 * What the stepper hands to the vortex stubs ({@link AtmosTropical} at item 7b, {@link AtmosTornadoes} at item 8b) so a later
 * lane fills them without touching {@link AtmosphereStepper} again (SEVERE-VORTICES section 6, task SV-1). A plain holder of
 * the step's own working data: nothing here is a copy, and a stub may mutate {@link #work} and add to {@link #stamps}.
 */
public final class VortexStepContext {
    /** The working state of the step (the stub adds, moves and removes objects here; the stepper sorts by id after). */
    public final AtmosState work;
    public final AtmosStatics statics;
    public final AtmosTopology topo;
    public final AtmosSystems.Terrain terrain;
    public final long seed;
    /** The step index {@code k}, the ticks the step covers and the wind arrays of the step (low and steering level). */
    public final long k;
    public final int span;
    public final double[] lowX, lowZ, steerX, steerZ;
    public final AtmosColumn.Diagnostics col;
    public final WaterBudget budget;
    /** Rain stamps of the step (cyclone rain goes in beside the cells'). */
    public final List<PrecipStamp> stamps;
    public final AtmosDiagnostics diag;
    /**
     * Whether natural genesis may run this step (SV-20, SEVERE-VORTICES-V2 3.7), copied from {@link StepInput#naturalGenesis()}.
     * It gates BIRTHS only, never stepping: vortices already alive always step, and a command never passes through the gate.
     */
    public final boolean naturalGenesis;
    /** The weather-motion scale of this step ({@link AtmosMotion}): vortices travel {@code motionScale} times their velocity. */
    public double motionScale = AtmosMotion.UNSCALED;
    /**
     * The soft-limited BASE wind of the step (SV-2, advisor edit 4): {@link #lowX} and the others hold the base PLUS the
     * resolved vortex part ({@link AtmosTropical#addWind}) while a cyclone is alive; these hold the base alone (the same
     * arrays when none is), which is what a cyclone is steered by and what the frame stores. Set by the stepper.
     */
    public double[] baseLowX, baseLowZ, baseSteerX, baseSteerZ;
    /** The climatological sea-surface temperature per atmos cell (for the cold wake's floor); set by the stepper. */
    public double[] sstClim;
    /** What the tropical stepping did this step (counts, for the soak and the tests). */
    public final AtmosTropical.Report report = new AtmosTropical.Report();
    /** What the tornado physics of this step did (SV-17 meters; counts only); the same object as {@code report.tornado}. */
    public final AtmosTornadoes.Report tornadoReport = report.tornado;
    /** Set by the stepper before item 8b: the cells' environment and report of this step; null at item 7b. */
    public AtmosCells.Env env;
    public AtmosCells.Report cellsReport;

    public VortexStepContext(AtmosState work, AtmosStatics statics, AtmosTopology topo, AtmosSystems.Terrain terrain,
                             long seed, long k, int span, double[] lowX, double[] lowZ, double[] steerX, double[] steerZ,
                             AtmosColumn.Diagnostics col, WaterBudget budget, List<PrecipStamp> stamps,
                             AtmosDiagnostics diag) {
        this(work, statics, topo, terrain, seed, k, span, lowX, lowZ, steerX, steerZ, col, budget, stamps, diag, false);
    }

    public VortexStepContext(AtmosState work, AtmosStatics statics, AtmosTopology topo, AtmosSystems.Terrain terrain,
                             long seed, long k, int span, double[] lowX, double[] lowZ, double[] steerX, double[] steerZ,
                             AtmosColumn.Diagnostics col, WaterBudget budget, List<PrecipStamp> stamps,
                             AtmosDiagnostics diag, boolean naturalGenesis) {
        this.naturalGenesis = naturalGenesis;
        this.work = work;
        this.statics = statics;
        this.topo = topo;
        this.terrain = terrain;
        this.seed = seed;
        this.k = k;
        this.span = span;
        this.lowX = lowX;
        this.lowZ = lowZ;
        this.steerX = steerX;
        this.steerZ = steerZ;
        this.col = col;
        this.budget = budget;
        this.stamps = stamps;
        this.diag = diag;
    }
}
