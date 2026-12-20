package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeachSandTests {
    @Test void youngCindersFeedLocalBlackBeachesWithoutDisplacingQuartz() {
        var planet=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var sands=Sands.of(planet);
        int sea=planet.config.seaLevel();
        // The locator samples these two sand-grade columns on the coast below the rift cones.
        for(int[] point:new int[][]{{1528,-3192},{1320,-3352}}) {
            int x=point[0],z=point[1];
            var s=planet.column(x,z);
            assertFalse(Double.isFinite(s.water()));
            assertTrue(s.height()>sea&&s.height()<=sea+Shores.BERM);
            assertEquals(Shores.Kind.BEACH,Shores.at(planet,x,z,s));
            assertEquals(Sediment.SAND,Shores.sediment(planet,x,z,s));
            assertTrue(sands.supply(x,z).basalt()>Sands.BASALT_BAR);
            assertEquals(Sands.Kind.OLIVINE,sands.at(x,z,sea-s.height()));
        }
        // Just beyond the pocket, plus independent quartz and swash-zone pebble controls.
        assertEquals(Sands.Kind.BLACK,sands.at(1288,-3384,0));
        assertEquals(Sands.Kind.QUARTZ,sands.at(264,712,0));
        assertEquals(Sands.Kind.PEBBLE,sands.at(-2984,4664,0));
    }
}
