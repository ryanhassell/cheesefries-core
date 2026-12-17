package org.realisticworldgen.planet;

/**
 * Converts precipitation depth into effective surface runoff with a per-cell physical water budget.
 *
 * <p>The partition reuses {@link WaterTable}'s annual precipitation, Budyko evaporation and model-derived recharge. For
 * each cell, those annual terms define stable fractions of liquid rain assigned to evaporation, ground storage and surface
 * runoff. Snow water equivalent remains stored and contributes no runoff until a separate melt model releases it. One
 * millimetre over one square metre is 0.001 cubic metres; Minecraft block volume is treated as one cubic metre.</p>
 *
 * <p>The sparse {@link #forcing} API lazily constructs and retains a complete O(cells) climatological fallback for focused
 * tools and local weather consumers: an omitted cell is never interpreted as dry. Live river routing instead uses
 * {@link RegionalDailyRunoffForcing}, which calls {@link #budget} for every cell from a fixed planet-space daily field.
 * That runtime authority is independent of players and chunks and does not construct a 1,460-slot catalog per cell.</p>
 */
public final class WeatherRunoffAdapter {
    public record CellBudget(double catchmentAreaM2,double liquidInputM3,double snowStorageM3,
                             double evaporationLossM3,double infiltrationStorageM3,double runoffM3,
                             double runoffRateM3PerTick) {
        public CellBudget {
            if(!finite(catchmentAreaM2)||catchmentAreaM2<=0||!finite(liquidInputM3)||liquidInputM3<0
                    ||!finite(snowStorageM3)||snowStorageM3<0||!finite(evaporationLossM3)||evaporationLossM3<0
                    ||!finite(infiltrationStorageM3)||infiltrationStorageM3<0||!finite(runoffM3)||runoffM3<0
                    ||!finite(runoffRateM3PerTick)||runoffRateM3PerTick<0
                    ||Math.abs(liquidInputM3-evaporationLossM3-infiltrationStorageM3-runoffM3)>tolerance(liquidInputM3))
                throw new IllegalArgumentException("invalid weather runoff budget");
        }
        public double accountedInputM3(){return liquidInputM3+snowStorageM3;}
    }

    private final PlanetModel model;
    private final SolubleBeds beds;
    private final WaterTable waterTable;
    private final double areaM2;
    private volatile double[] climatologicalRates;

    public WeatherRunoffAdapter(PlanetModel model) {
        if(model==null)throw new IllegalArgumentException("weather runoff model required");
        this.model=model;beds=SolubleBeds.of(model);waterTable=WaterTable.of(model);
        areaM2=model.config.cellWidth()*model.config.cellWidth();
    }

    /**
     * Applies one daily sample over any canonical subinterval inside that day. The rate is constant, so splitting a day
     * into catch-up windows changes neither the credited depth nor the integrated runoff volume.
     */
    public SurfaceRiverRunoffForcing forcing(PrecipitationForcing daily,long fromTickInclusive,long toTickExclusive) {
        if(daily==null||fromTickInclusive<daily.fromTickInclusive()||toTickExclusive>daily.toTickExclusive()
                ||toTickExclusive<=fromTickInclusive||fromTickInclusive%RiverVolumeRouter.STEP_TICKS!=0
                ||toTickExclusive%RiverVolumeRouter.STEP_TICKS!=0)
            throw new IllegalArgumentException("runoff slice must lie on canonical boundaries inside its weather day");
        long dailyTicks=daily.toTickExclusive()-daily.fromTickInclusive();
        double[] rates=climatologicalRates().clone();
        for(var entry:daily.cells().entrySet())rates[entry.getKey()]=budget(entry.getKey(),entry.getValue(),dailyTicks)
            .runoffRateM3PerTick();
        return new SurfaceRiverRunoffForcing(fromTickInclusive,toTickExclusive,rates);
    }

    /** Complete explicit mean field for tools or recovery paths; no dummy storm cell is invented. */
    public SurfaceRiverRunoffForcing climatological(long fromTickInclusive,long toTickExclusive) {
        if(fromTickInclusive<0||toTickExclusive<=fromTickInclusive
                ||fromTickInclusive%RiverVolumeRouter.STEP_TICKS!=0
                ||toTickExclusive%RiverVolumeRouter.STEP_TICKS!=0)
            throw new IllegalArgumentException("climatological runoff interval is not canonical");
        return new SurfaceRiverRunoffForcing(fromTickInclusive,toTickExclusive,climatologicalRates());
    }

    /** Physical partition for one cell and the full interval represented by its precipitation sample. */
    public CellBudget budget(int cell,CellPrecipitation precipitation,long intervalTicks) {
        if(cell<0||cell>=model.grid.count||precipitation==null||intervalTicks<=0)
            throw new IllegalArgumentException("invalid weather runoff budget query");
        double volumePerMm=.001*areaM2;
        double liquid=precipitation.liquidMm()*volumePerMm;
        double snow=precipitation.snowWaterEquivalentMm()*volumePerMm;
        if(!beds.land(cell))return new CellBudget(areaM2,liquid,snow,0,liquid,0,0);
        double annualRain=WaterTable.rain(model.moisture(cell));
        double pet=WaterTable.potentialEvaporation(model.temperature(cell));
        double evaporated=annualRain<=0?0:annualRain*pet/Math.sqrt(annualRain*annualRain+pet*pet);
        double recharge=waterTable.recharge(cell);
        double evaporationFraction=annualRain<=0?0:Noise.clamp(evaporated/annualRain,0,1);
        double infiltrationFraction=annualRain<=0?0:Noise.clamp(recharge/annualRain,0,1-evaporationFraction);
        double evaporation=liquid*evaporationFraction;
        double infiltration=liquid*infiltrationFraction;
        double runoff=Math.max(0,liquid-evaporation-infiltration);
        return new CellBudget(areaM2,liquid,snow,evaporation,infiltration,runoff,runoff/intervalTicks);
    }

    public int cellCount(){return model.grid.count;}
    /** Capacity of the optional complete fallback once requested; it is not allocated by budget-only runtime use. */
    public long bytes(){return 8L*model.grid.count;}
    private double[] climatologicalRates() {
        double[] rates=climatologicalRates;if(rates!=null)return rates;
        synchronized(this) {
            if(climatologicalRates==null) {
                rates=new double[model.grid.count];
                for(int cell=0;cell<rates.length;cell++) {
                    if(!beds.land(cell))continue;
                    double annualMm=WaterTable.rain(model.moisture(cell));
                    rates[cell]=budget(cell,new CellPrecipitation(annualMm,1),Year.TICKS).runoffRateM3PerTick();
                }
                climatologicalRates=rates;
            }
            return climatologicalRates;
        }
    }
    private static boolean finite(double value){return Double.isFinite(value);}
    private static double tolerance(double value){return Math.max(1e-9,Math.abs(value)*1e-12);}
}
