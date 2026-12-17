package org.realisticworldgen.planet;

/** Recognizes combinations of existing weather ingredients, without a random event timer or extra precipitation. */
public final class WeatherEventClassifier {
    /** The three numbers of a loaded atmosphere column the classifier reads. The classifier owns this view so that it names no
     *  other weather type; the column diagnostic that still exists implements it until that class is deleted. */
    public interface ColumnSignals {
        double relativeHumidity();
        double buoyancyIndex();
        double updraftMps();
    }
    public record Inputs(double rain,double snow,double windMetresPerSecond,double surfaceCelsius,
                         double stormFootprint,double warmConvection,ColumnSignals column,
                         double transportedDust) {
        /** The same inputs with every value clamped into its legal range instead of rejected (design 4.2: a sampled
         *  atmosphere can overshoot a bound by roundoff and must not abort a tick). A non-finite value reads as 0 for the
         *  intensities and the wind, and as the neutral 15 C for the surface. The strict constructor is unchanged. */
        public static Inputs clamped(double rain,double snow,double windMetresPerSecond,double surfaceCelsius,
                                     double stormFootprint,double warmConvection,ColumnSignals column,
                                     double transportedDust) {
            return new Inputs(unit(rain),unit(snow),Double.isFinite(windMetresPerSecond)?Math.clamp(windMetresPerSecond,0,100):0,
                    Double.isFinite(surfaceCelsius)?surfaceCelsius:15,unit(stormFootprint),unit(warmConvection),column,unit(transportedDust));
        }
        private static double unit(double v){return Double.isFinite(v)?Math.clamp(v,0,1):0;}
        public Inputs {
            for(double value:new double[]{rain,snow,stormFootprint,warmConvection,transportedDust})
                if(!Double.isFinite(value)||value<0||value>1)throw new IllegalArgumentException("weather intensity outside bounds");
            if(!Double.isFinite(surfaceCelsius)||!Double.isFinite(windMetresPerSecond)
                    ||windMetresPerSecond<0||windMetresPerSecond>100)throw new IllegalArgumentException("invalid weather ingredients");
        }
    }
    private WeatherEventClassifier() {}

    public static WeatherEventState classify(Inputs in) {
        return classify(in,null);
    }

    /**
     * Classifies with hysteresis. {@code previous} is the class this place reported most recently, or null. A place
     * that is already a blizzard, sandstorm, hailstorm or thunderstorm stays in that class on the lower "stay"
     * thresholds, so a value that sits on the enter threshold does not flicker. Null gives the enter thresholds only.
     */
    public static WeatherEventState classify(Inputs in,WeatherEventState.Kind previous) {
        double precipitation=Math.max(in.rain,in.snow),wind=in.windMetresPerSecond;
        var column=in.column;
        boolean wasStorm=previous==WeatherEventState.Kind.STORM,wasHail=previous==WeatherEventState.Kind.HAIL,
                wasBlizzard=previous==WeatherEventState.Kind.BLIZZARD,wasSandstorm=previous==WeatherEventState.Kind.SANDSTORM;
        // Requiring a fresh moist, buoyant loaded column and a strong real storm makes these rare overlaps.
        // Cold convection is independent of the older warm-surface thunder index.
        boolean charged=column!=null&&column.relativeHumidity()>=.82&&column.buoyancyIndex()>=.20
                &&column.updraftMps()>=9&&in.stormFootprint>=.62&&precipitation>=.35;
        boolean thunder=charged||(in.rain>=.15&&in.warmConvection>=(wasStorm?.26:.32));
        if(in.snow>=.35&&in.snow>=in.rain&&charged)
            return event(WeatherEventState.Kind.THUNDERSNOW,in.snow,0,true,wind);
        if(in.rain>=.25&&in.snow<in.rain&&charged&&column.updraftMps()>=(wasHail?10.5:12)) {
            double diameter=hailDiameterMm(column.updraftMps(),in.surfaceCelsius,column.relativeHumidity());
            if(diameter>=(wasHail?4:5))return event(WeatherEventState.Kind.HAIL,in.rain,diameter,true,wind);
        }
        if(in.snow>=(wasBlizzard?.30:.40)&&wind>=(wasBlizzard?13.0:15.6))
            return event(WeatherEventState.Kind.BLIZZARD,in.snow,0,thunder,wind);
        if(in.transportedDust>0&&wind>=(wasSandstorm?10:12)&&precipitation<.15)
            return event(WeatherEventState.Kind.SANDSTORM,in.transportedDust,0,false,wind);
        // The model has no resolved warm-nose profile. Liquid precipitation that survives the phase partition while
        // the sampled surface is at or below freezing is therefore the narrow, explicit freezing-rain approximation.
        if(in.rain>.01&&in.surfaceCelsius<=0)
            return event(WeatherEventState.Kind.FREEZING_RAIN,in.rain,0,thunder,wind);
        if(thunder)return event(WeatherEventState.Kind.STORM,precipitation,0,true,wind);
        if(in.snow>in.rain&&in.snow>.01)return event(WeatherEventState.Kind.SNOW,in.snow,0,false,wind);
        if(in.rain>.01)return event(WeatherEventState.Kind.RAIN,in.rain,0,false,wind);
        if(wind>=10)return event(WeatherEventState.Kind.WIND,Math.clamp((wind-8)/22,0,1),0,false,wind);
        return WeatherEventState.clear(wind);
    }

    /** Declared game calibration: spherical-ice drag support, reduced by an estimated warm fall layer.
     *  This is a size proxy, not a resolved hail growth/melting model or a calibrated forecast. */
    public static double hailDiameterMm(double updraftMps,double surfaceCelsius,double relativeHumidity) {
        if(!Double.isFinite(updraftMps)||updraftMps<0||!Double.isFinite(surfaceCelsius)
                ||!Double.isFinite(relativeHumidity)||relativeHumidity<0||relativeHumidity>1)
            throw new IllegalArgumentException("invalid hail column");
        double supportedMm=1000*3*1.1*.6*updraftMps*updraftMps/(4*900*9.81);
        double warmLayerMetres=Math.max(0,surfaceCelsius)/.0065;
        double meltedMm=warmLayerMetres*.002*(.55+.45*relativeHumidity);
        return Math.clamp(supportedMm-meltedMm,0,60);
    }
    private static WeatherEventState event(WeatherEventState.Kind kind,double intensity,double diameter,boolean thunder,double wind) {
        return new WeatherEventState(kind,intensity,diameter,thunder,wind);
    }
}
