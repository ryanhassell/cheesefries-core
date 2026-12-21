package org.realisticworldgen.planet;

/**
 * The snowpack a cell would already carry at a point of the 32-day year, from its climate alone.
 *
 * <p>A cell that has no recorded history before the precipitation ledger's origin (a new world, or a cell the ledger has
 * already forgotten) must not start from bare ground: cold biomes would then stay bare until it actually snows. Instead
 * the pack is the one the shared snow budget builds when the cell's mean annual rain, spread evenly, falls on the cell's
 * seasonal surface temperature for two whole years ending at the start tick. Deterministic: no seed, no clock, no random
 * weather; the same cell and phase always give the same state. Warm cells melt out and return the empty state.</p>
 */
public final class SurfaceSnowClimatology {
    /** Two full weather years of spin-up, so the pack is a seasonal equilibrium and not one winter's first week. */
    public static final int SPINUP_DAYS=2*Year.DAYS;
    /** Days per spin-up step; melt and snowfall are linear in elapsed time, so two days lose nothing visible. */
    public static final int STEP_DAYS=2;
    /** Rain fraction ramps from none at {@code ALL_SNOW_CELSIUS} to all at {@code ALL_RAIN_CELSIUS}. */
    public static final double ALL_SNOW_CELSIUS=-1,ALL_RAIN_CELSIUS=3;

    /** The cell's mean surface temperature for the day centred on a weather tick (degrees Celsius). */
    @FunctionalInterface public interface Temperature {double surfaceCelsius(long weatherTick);}

    private SurfaceSnowClimatology() {}

    /**
     * @param empty        the cell's empty state at the tick the pack is wanted at (fixes identity and tick)
     * @param annualRainMm the cell's mean annual rain in mm (see {@link AtmosphereInputs#annualRainMm})
     * @param temperature  seasonal surface temperature of the cell, called with ticks that keep the year phase of the target
     */
    public static SurfaceSnowBudget.State seed(SurfaceSnowBudget.Policy policy,SurfaceSnowBudget.State empty,
                                               double annualRainMm,Temperature temperature) {
        if(policy==null||empty==null||temperature==null||!Double.isFinite(annualRainMm)||annualRainMm<0)
            throw new IllegalArgumentException("invalid climatological snow input");
        if(empty.storedSweMm()!=0)throw new IllegalArgumentException("climatological snow starts from an empty state");
        if(annualRainMm==0)return empty;
        long step=Year.TICKS_A_DAY*(long)STEP_DAYS,span=Year.TICKS_A_DAY*(long)SPINUP_DAYS;
        // The surface sampler includes wind keyed by absolute day. Replay the first year's
        // positive spin-up window at this phase so a later start cannot change the climate seed.
        // Only the synthetic history repeats. The returned pack keeps the real cursor.
        long shifted=Math.floorMod(empty.nextWeatherTick(),Year.TICKS)+4*Year.TICKS;
        long start=shifted-span;
        var state=new SurfaceSnowBudget.State(empty.sourceIdentity(),start,0,0,0,SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3,0);
        double mmPerStep=annualRainMm/Year.DAYS*STEP_DAYS;
        for(long from=start;from<shifted;from+=step) {
            long to=from+step;
            double celsius=temperature.surfaceCelsius(from+step/2);
            double rain=Noise.clamp((celsius-ALL_SNOW_CELSIUS)/(ALL_RAIN_CELSIUS-ALL_SNOW_CELSIUS),0,1);
            state=SurfaceSnowBudget.advance(policy,state,to,new CellPrecipitation(mmPerStep,rain),celsius).state();
        }
        if(state.storedSweMm()<=0)return empty;
        // The pack is the cell's own history from here: the spin-up's bookkeeping is not carried into the live cell.
        return new SurfaceSnowBudget.State(empty.sourceIdentity(),empty.nextWeatherTick(),state.storedSweMm(),
                state.storedSweMm(),0,state.bulkDensityKgM3(),state.coldContentMJPerM2());
    }
}
