package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.RiverFormOptions;

/** The input surface used by the pre-shelf atmosphere regression runs, before r97.
 * The old constants verify that the stepper is unchanged when given that surface. */
public final class HistoricalAtmosphereTerrain {
    private HistoricalAtmosphereTerrain() {}

    public static PlanetModel beforeShelves(long seed, PlanetConfig config) {
        return new PlanetModel(seed, config, ignored -> {}, RiverFormOptions.PRODUCTION, false);
    }
}