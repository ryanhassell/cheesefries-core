package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

/**
 * Shared small planets for the atmosphere tests: an 8,192-block planet with 128 model cells (512-block atmos cells, 8 x 8
 * model cells each), seed 847, bounded, and its WRAPPED twin with the same seed and size. Built lazily, once per JVM.
 */
final class AtmosTestPlanets {
    static final long SEED = 847L;

    static final PlanetConfig BOUNDED_CONFIG =
            new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true);
    static final PlanetConfig WRAPPED_CONFIG =
            new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true);

    private AtmosTestPlanets() {}

    private static final class Bounded {
        static final PlanetModel MODEL = new PlanetModel(SEED, BOUNDED_CONFIG);
    }

    private static final class Wrapped {
        static final PlanetModel MODEL = new PlanetModel(SEED, WRAPPED_CONFIG);
    }

    static PlanetModel bounded() { return Bounded.MODEL; }

    static PlanetModel wrapped() { return Wrapped.MODEL; }

    static AtmosGrid boundedGrid() { return AtmosGrid.of(BOUNDED_CONFIG); }

    static AtmosGrid wrappedGrid() { return AtmosGrid.of(WRAPPED_CONFIG); }

    static AtmosTopology boundedTopology() { return AtmosTopology.of(boundedGrid(), BOUNDED_CONFIG); }

    static AtmosTopology wrappedTopology() { return AtmosTopology.of(wrappedGrid(), WRAPPED_CONFIG); }

    private static final class BoundedStatics {
        static final AtmosStatics STATICS = AtmosStatics.of(bounded(), boundedGrid(), boundedTopology());
    }

    private static final class WrappedStatics {
        static final AtmosStatics STATICS = AtmosStatics.of(wrapped(), wrappedGrid(), wrappedTopology());
    }

    static AtmosStatics boundedStatics() { return BoundedStatics.STATICS; }

    static AtmosStatics wrappedStatics() { return WrappedStatics.STATICS; }
}
