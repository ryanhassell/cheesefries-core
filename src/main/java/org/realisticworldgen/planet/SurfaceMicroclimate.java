package org.realisticworldgen.planet;

/**
 * Diagnostic surface temperature and wetness at one exposed block column.
 *
 * <p>The planet's dimensionless climate temperature is mapped to degrees Celsius after the shared latitude and
 * seasonal correction, as {@code 15 + 20*t}; this is an explicit presentation scale, not a claim that the older
 * climate field was calibrated in SI. Incoming clear-sky
 * shortwave is capped at 850 W/m2. Terrain limits sky and sun exposure, moisture cools by evaporation, nearby coarse
 * surface water supplies humidity, and {@link LocalWind} ventilates the surface. The calculation is an instantaneous
 * equilibrium proxy: wetness is a bounded surface availability fraction, not stored soil-water mass.</p>
 */
public final class SurfaceMicroclimate {
    private SurfaceMicroclimate() {}

    public record Sample(double airCelsius,double surfaceCelsius,double wetness,double skyView,
                         double nearbyWater,double shortwaveWattsPerSquareMetre,double windMetresPerSecond) {
        public Sample {
            if(!Double.isFinite(airCelsius)||!Double.isFinite(surfaceCelsius)||!Double.isFinite(wetness)
                    ||!Double.isFinite(skyView)||!Double.isFinite(nearbyWater)
                    ||!Double.isFinite(shortwaveWattsPerSquareMetre)||!Double.isFinite(windMetresPerSecond)
                    ||wetness<0||wetness>1||skyView<0||skyView>1||nearbyWater<0||nearbyWater>1
                    ||shortwaveWattsPerSquareMetre<0||windMetresPerSecond<0)
                throw new IllegalArgumentException("invalid surface microclimate");
        }
    }

    /** Rain intensity and convection are bounded 0..1 values from the shared weather authority. */
    public static Sample sample(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                double rainIntensity,double convective) {
        return sampleWithSunOffset(model,blockX,blockZ,weatherTick,0,rainIntensity,convective);
    }

    /**
     * As {@link #sample}, with the model sun phased by {@code sunOffsetTicks} (see {@link WeatherClock#sunOffsetTicks}),
     * so the sun term matches the observed day clock. Wind and seasonal air keep the weather tick.
     */
    public static Sample sampleWithSunOffset(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                             long sunOffsetTicks,double rainIntensity,double convective) {
        if(sunOffsetTicks<0||sunOffsetTicks>=Year.TICKS_A_DAY)throw new IllegalArgumentException("sun offset outside one day");
        var grid=model.grid;
        int cell=grid.cellAt(blockX,blockZ);
        var wind=LocalWind.sample(model,blockX,blockZ,weatherTick,convective);
        double sky=skyView(model,cell);
        double water=nearbyWater(model,cell);
        double day=Math.floorMod(weatherTick+sunOffsetTicks,Year.TICKS_A_DAY)/(double)Year.TICKS_A_DAY;
        // Minecraft's day begins at morning; maximum sun is one quarter day later and sunset is halfway through.
        double sun=Math.max(0,Math.sin(2*Math.PI*(day+.0)));
        double cloud=1-.65*Noise.clamp(rainIntensity,0,1);
        double shortwave=850*sun*sky*cloud;
        double air=airCelsius(model,cell,weatherTick);
        return solve(air,model.moisture(cell),water,sky,shortwave,wind.metresPerSecond(),rainIntensity);
    }

    /**
     * Coarse-cell ambient air temperature used by {@link #sample}, without its wind, horizon, water and surface
     * energy work. Callers with an exact block elevation should apply the shared model lapse to the difference from
     * {@link PlanetModel#height(int)}.
     */
    public static double airCelsius(PlanetModel model,int cell,long weatherTick) {
        if(model==null||cell<0||cell>=model.grid.count)throw new IllegalArgumentException("invalid air-temperature cell");
        return 15+SeasonalTemperature.CELSIUS_PER_MODEL_UNIT
                *SeasonalTemperature.weather(model.temperature(cell),model.grid.latitude(cell),weatherTick,
                    SeasonalTemperature.FULL_SWING_MODEL_UNITS);
    }

    /** Seasonal air anomaly: nearly zero at the equator, up to +/-14 C at mid and high latitudes. */
    static double seasonalAirCelsius(PlanetModel model,int cell,long weatherTick) {
        double latitude=model.grid.latitude(cell);
        return SeasonalTemperature.CELSIUS_PER_MODEL_UNIT
                *(SeasonalTemperature.weather(0,latitude,weatherTick,SeasonalTemperature.FULL_SWING_MODEL_UNITS)
                    -SeasonalTemperature.baseline(0,latitude));
    }

    /** Package-visible energy/wetness balance, split out so its physical responses can be tested without a planet build. */
    static Sample solve(double airCelsius,double groundMoisture,double nearbyWater,double skyView,double shortwave,
                        double windMetresPerSecond,double rainIntensity) {
        groundMoisture=Noise.clamp(groundMoisture,0,1);nearbyWater=Noise.clamp(nearbyWater,0,1);
        skyView=Noise.clamp(skyView,0,1);shortwave=Math.max(0,shortwave);windMetresPerSecond=Math.max(0,windMetresPerSecond);
        rainIntensity=Noise.clamp(rainIntensity,0,1);
        double ventilation=1/(1+windMetresPerSecond/6);
        double daytime=Noise.clamp(shortwave/850,0,1);
        double wetness=Noise.clamp(.62*groundMoisture+.28*nearbyWater+.65*rainIntensity
                -.22*daytime*(1-groundMoisture)*Noise.clamp(windMetresPerSecond/12,0,1),0,1);
        // 12 C is the dry, calm full-sun skin-air excess; open sky loses up to 5 C at night.
        double solarHeating=12*(shortwave/850)*ventilation*(1-.38*wetness);
        // Rain and the cloud it brings keep the surface warmer at night: a fully wet night loses 80% less heat.
        double nocturnalCooling=5*skyView*(1-daytime)*ventilation*(1-.8*rainIntensity);
        double evaporativeCooling=4*wetness*daytime*Noise.clamp(.35+windMetresPerSecond/12,.35,1);
        // Nearby water damps the land skin-air departure, representing its much larger effective heat capacity.
        double anomaly=(solarHeating-nocturnalCooling-evaporativeCooling)*(1-.55*nearbyWater);
        return new Sample(airCelsius,airCelsius+anomaly,wetness,skyView,nearbyWater,shortwave,windMetresPerSecond);
    }

    /** Hemispheric sky fraction from the eight neighboring coarse terrain horizons. */
    static double skyView(PlanetModel model,int cell) {
        var g=model.grid;double here=model.height(cell),sum=0,d=g.config.cellWidth();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)if(dx!=0||dz!=0) {
            double rise=Math.max(0,model.height(g.neighbor(cell,dx,dz))-here);
            double run=d*Math.hypot(dx,dz),ratio=rise/run;
            sum+=1/(1+ratio*ratio); // cos²(horizon angle)
        }
        return Noise.clamp(sum/8,0,1);
    }

    /** Distance-weighted open-water share of a 5x5 coarse neighborhood, including inland lakes and channels. */
    static double nearbyWater(PlanetModel model,int cell) {
        var g=model.grid;double wet=0,weight=0;
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++) {
            double w=1/(1+Math.hypot(dx,dz));weight+=w;
            wet+=w*openWaterFraction(model,g.neighbor(cell,dx,dz));
        }
        return wet/weight;
    }

    private static double openWaterFraction(PlanetModel model,int cell) {
        double ground=model.height(cell);
        if(ground<=model.config.seaLevel())return 1;
        if(model.lakes.lake(cell)>=0&&ground+.1<model.lakes.grade(cell))return 1;
        if(model.rivers.contains(cell))return Noise.clamp(model.rivers.width(cell)/model.config.cellWidth(),0,1);
        return 0;
    }

}
