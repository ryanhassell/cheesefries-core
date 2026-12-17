package org.realisticworldgen.planet;

/** Latitude-aware temperature calibration shared by precipitation phase and exposed surface weather. */
public final class SeasonalTemperature {
    /** Sea-level annual means in the older climate field run warm at mid-latitudes; this is a declared correction. */
    public static final double LATITUDE_BASELINE_COOLING=.45;
    /** The full continental-scale annual swing is reached near 40 degrees latitude. */
    public static final double FULL_SWING_LATITUDE=.45;
    public static final double FULL_SWING_MODEL_UNITS=.70;
    /** The presentation conversion already used by surface microclimates. */
    public static final double CELSIUS_PER_MODEL_UNIT=20;

    private SeasonalTemperature() {}

    public static double baseline(double annualMeanModelUnits,double latitude) {
        if(!Double.isFinite(annualMeanModelUnits)||!Double.isFinite(latitude)||Math.abs(latitude)>1)
            throw new IllegalArgumentException("invalid seasonal temperature position");
        return annualMeanModelUnits-LATITUDE_BASELINE_COOLING*Math.abs(latitude);
    }

    public static double swing(double latitude,double fullSwingModelUnits) {
        if(!Double.isFinite(latitude)||Math.abs(latitude)>1||!Double.isFinite(fullSwingModelUnits)
                ||fullSwingModelUnits<0)
            throw new IllegalArgumentException("invalid seasonal temperature swing");
        return fullSwingModelUnits*Math.min(1,Math.abs(latitude)/FULL_SWING_LATITUDE);
    }

    /** Catalog phase zero is northern winter; the southern winter is half a catalog year later. */
    public static double catalog(double annualMeanModelUnits,double latitude,double catalogPhase,
                                 double fullSwingModelUnits) {
        if(!Double.isFinite(catalogPhase))throw new IllegalArgumentException("invalid catalog phase");
        double phase=latitude<0?catalogPhase+.5:catalogPhase;
        return baseline(annualMeanModelUnits,latitude)-swing(latitude,fullSwingModelUnits)
                *Math.cos(2*Math.PI*phase);
    }

    /** Weather-clock phase follows the shared 32-day Year; north/south warm centres are opposite. */
    public static double weather(double annualMeanModelUnits,double latitude,long weatherTick,
                                 double fullSwingModelUnits) {
        if(weatherTick<0)throw new IllegalArgumentException("invalid weather tick");
        double phase=Math.floorMod(weatherTick,Year.TICKS)/(double)Year.TICKS;
        return baseline(annualMeanModelUnits,latitude)+swing(latitude,fullSwingModelUnits)
                *Math.cos(2*Math.PI*(phase-(latitude>=0?Year.SUMMER:Year.WINTER)));
    }
}
