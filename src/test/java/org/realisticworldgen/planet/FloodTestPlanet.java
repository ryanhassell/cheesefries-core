package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.RiverFormOptions;

final class FloodTestPlanet {
    static final PlanetModel SMALL=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
    // Build the snapshot recovery variant only for tests of pre-shelf geometry.
    static final class PreShelf {
        static final PlanetModel SMALL=new PlanetModel(847,PlanetConfig.Size.SMALL.config(),p->{},RiverFormOptions.PRODUCTION,false);
    }
    private FloodTestPlanet() {}
}
