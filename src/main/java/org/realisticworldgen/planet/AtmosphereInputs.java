package org.realisticworldgen.planet;

/**
 * Public bridge to the package-private helpers that the atmosphere package needs from the planet package.
 * Each method is a one-line delegate with unchanged arithmetic; the originals keep their visibility.
 */
public final class AtmosphereInputs {
    private AtmosphereInputs() {}

    /** Annual rain, mm a year, from a 0 to 1 moisture value (see {@link WaterTable#rain}). */
    public static double annualRainMm(double moisture) {
        return WaterTable.rain(moisture);
    }

    /** Potential evaporation, mm a year, from the model temperature (-1 to 1). */
    public static double potentialEvaporationMm(double modelTemperature) {
        return WaterTable.potentialEvaporation(modelTemperature);
    }

    /** Directional terrain exposure at a continuous face position (see {@link LocalWind#terrainMultiplierAt}). */
    public static double terrainMultiplierAt(PlanetModel model, int face, double u, double v, double heading) {
        return LocalWind.terrainMultiplierAt(model, face, u, v, heading);
    }

    /** Altitude boost for unsheltered high ground (see {@link LocalWind#altitudeMultiplier}). */
    public static double altitudeMultiplier(double height, double seaLevel, double terrainMultiplier) {
        return LocalWind.altitudeMultiplier(height, seaLevel, terrainMultiplier);
    }

    /** Hemispheric sky fraction of a coarse model cell (see {@link SurfaceMicroclimate#skyView}). */
    public static double skyView(PlanetModel model, int cell) {
        return SurfaceMicroclimate.skyView(model, cell);
    }

    /** Distance-weighted open-water share around a coarse model cell (see {@link SurfaceMicroclimate#nearbyWater}). */
    public static double nearbyWater(PlanetModel model, int cell) {
        return SurfaceMicroclimate.nearbyWater(model, cell);
    }

    /** Surface skin energy and wetness balance (see {@link SurfaceMicroclimate#solve}). */
    public static SurfaceMicroclimate.Sample solveSkin(double airC, double groundMoisture, double nearbyWater,
                                                       double skyView, double shortwave, double windMps,
                                                       double rainIntensity) {
        return SurfaceMicroclimate.solve(airC, groundMoisture, nearbyWater, skyView, shortwave, windMps, rainIntensity);
    }
}
