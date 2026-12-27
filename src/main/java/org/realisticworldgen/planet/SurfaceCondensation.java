package org.realisticworldgen.planet;

/**
 * Night dew and frost potential from the shared surface microclimate.
 *
 * <p>This does not invent relative humidity or a dew point. {@link SurfaceMicroclimate.Sample#wetness()} is explicitly
 * the available-water proxy; open-sky radiative cooling below modeled air temperature supplies the condensation drive.
 * Frost is the condensed share whose modeled surface is below 0 C. Potentials are dimensionless 0..1 visual/activity
 * controls, not millimetres of deposited water.</p>
 */
public final class SurfaceCondensation {
    private SurfaceCondensation() {}

    public record Sample(double condensationPotential,double dewPotential,double frostPotential) {
        public Sample {
            if(!unit(condensationPotential)||!unit(dewPotential)||!unit(frostPotential)
                    ||dewPotential+frostPotential>condensationPotential+1e-9)
                throw new IllegalArgumentException("invalid surface condensation");
        }
        private static boolean unit(double x){return Double.isFinite(x)&&x>=0&&x<=1;}
    }

    public static Sample sample(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                double rainIntensity,double convective) {
        return from(SurfaceMicroclimate.sample(model,blockX,blockZ,weatherTick,rainIntensity,convective));
    }

    /** As {@link #sample(PlanetModel,double,double,long,double,double)} with the model sun phased by the day clock. */
    public static Sample sampleWithSunOffset(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                             long sunOffsetTicks,double rainIntensity,double convective) {
        return from(SurfaceMicroclimate.sampleWithSunOffset(model,blockX,blockZ,weatherTick,sunOffsetTicks,
            rainIntensity,convective));
    }

    /** As {@link #sample(PlanetModel,double,double,long,double,double,double)} with the model sun phased by the day clock. */
    public static Sample sampleWithSunOffset(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                             long sunOffsetTicks,double rainIntensity,double convective,
                                             double surfaceWaterFraction) {
        return sampleAtSeason(model,blockX,blockZ,weatherTick,sunOffsetTicks,weatherTick,
                rainIntensity,convective,surfaceWaterFraction);
    }

    /** Only the annual air temperature follows the season calendar. Keep the wind and sun on their own clocks. */
    public static Sample sampleAtSeason(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                        long sunOffsetTicks,long seasonTick,double rainIntensity,double convective,
                                        double surfaceWaterFraction) {
        if(!Double.isFinite(surfaceWaterFraction)||surfaceWaterFraction<0||surfaceWaterFraction>1)
            throw new IllegalArgumentException("surface water fraction must be in 0..1");
        var climate=SurfaceMicroclimate.sampleAtSeason(model,blockX,blockZ,weatherTick,sunOffsetTicks,seasonTick,
                rainIntensity,convective);
        return from(climate,availableWater(climate.wetness(),surfaceWaterFraction));
    }

    /** Enhances the regional moisture baseline with explicit shallow water, without adding the same rain twice. */
    public static Sample sample(PlanetModel model,double blockX,double blockZ,long weatherTick,
                                double rainIntensity,double convective,double surfaceWaterFraction) {
        if(!Double.isFinite(surfaceWaterFraction)||surfaceWaterFraction<0||surfaceWaterFraction>1)
            throw new IllegalArgumentException("surface water fraction must be in 0..1");
        var climate=SurfaceMicroclimate.sample(model,blockX,blockZ,weatherTick,rainIntensity,convective);
        return from(climate,availableWater(climate.wetness(),surfaceWaterFraction));
    }
    static double availableWater(double regional,double surface){return Math.max(Math.clamp(regional,0,1),Math.clamp(surface,0,1));}

    static Sample from(SurfaceMicroclimate.Sample climate) {
        return from(climate,climate.wetness());
    }
    static Sample from(SurfaceMicroclimate.Sample climate,double availableWater) {
        double darkness=1-Noise.clamp(climate.shortwaveWattsPerSquareMetre()/80,0,1);
        double cooling=Math.max(0,climate.airCelsius()-climate.surfaceCelsius());
        double coolingDrive=Noise.smooth(Noise.clamp(cooling/2.5,0,1));
        double calm=1-.65*Noise.smooth(Noise.clamp((climate.windMetresPerSecond()-2)/12,0,1));
        double condensation=Noise.clamp(availableWater*climate.skyView()*darkness*coolingDrive*calm,0,1);
        double frozen=Noise.smooth(Noise.clamp((.5-climate.surfaceCelsius())/3,0,1));
        return new Sample(condensation,condensation*(1-frozen),condensation*frozen);
    }
}
