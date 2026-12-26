package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class BeachSandTests {
    @Test void youngCindersFeedLocalBlackBeachesWithoutDisplacingQuartz() {
        var planet=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        checkRiftAndQuartz(planet);
        checkShoreFetch(planet);
        // The shelf pass moved the pebble beach. Check both dry berm and submerged swash.
        dryBeach(planet,-3016,4488,Sands.Kind.PEBBLE);
        foreshore(planet,-2984,4472,Sands.Kind.PEBBLE);
        var sands=Sands.of(planet);
        assertTrue(sands.supply(-2984,4472).pebble()>Sands.PEBBLE_BAR);
        assertNotEquals(Sands.Kind.PEBBLE,sands.at(-2984,4472,5));
        dryBeach(planet,-5368,-4968,Sands.Kind.TAN);
        dryBeach(planet,-4040,-2856,Sands.Kind.CORAL);
        foreshore(planet,-1114,-1630,Sands.Kind.PINK);
    }

    @Test void preShelfRecoveryKeepsOriginalBeaches() {
        var planet=new PlanetModel(847,PlanetConfig.Size.SMALL.config(),s->{},RiverFormOptions.PRODUCTION,false);
        checkRiftAndQuartz(planet);
        dryBeach(planet,-2984,4664,Sands.Kind.PEBBLE);
    }

    private static void checkShoreFetch(PlanetModel planet) {
        // The same water point serves both dry columns. At 4/16 the swash reaches only the nearer one.
        assertEquals(4/16.0,Shores.openness(planet,120,-2325,63));
        assertEquals(Shores.Kind.BEACH,Shores.at(planet,116,-2321));
        assertEquals(Shores.Kind.NONE,Shores.at(planet,112,-2317));
        // Foreshore needs only two wet samples. Other callers still need the full fraction.
        assertEquals(2/16.0,Shores.openness(planet,-1117,4077,63));
        assertEquals(Shores.Kind.STONY_SHORE,Shores.at(planet,-1117,4077));
        assertEquals(12/16.0,Shores.openness(planet,-1079,4043,63));
        assertEquals(Shores.Kind.BEACH,Shores.at(planet,-1079,4043));
    }

    private static void checkRiftAndQuartz(PlanetModel planet) {
        var sands=Sands.of(planet);
        // The locator samples these two sand-grade columns on the coast below the rift cones.
        for(int[] point:new int[][]{{1528,-3192},{1320,-3352}}) {
            int x=point[0],z=point[1];
            assertTrue(sands.supply(x,z).basalt()>Sands.BASALT_BAR);
            dryBeach(planet,x,z,Sands.Kind.OLIVINE);
        }
        dryBeach(planet,1288,-3384,Sands.Kind.BLACK);
        dryBeach(planet,264,712,Sands.Kind.QUARTZ);
    }

    private static void dryBeach(PlanetModel planet,int x,int z,Sands.Kind kind) {
        var s=planet.column(x,z);
        int sea=planet.config.seaLevel();
        assertFalse(Double.isFinite(s.water()));
        assertTrue(s.height()>sea&&s.height()<=sea+Shores.BERM);
        checkSand(planet,x,z,s,kind);
    }

    private static void foreshore(PlanetModel planet,int x,int z,Sands.Kind kind) {
        var s=planet.column(x,z);
        int sea=planet.config.seaLevel();
        assertTrue(Shores.sea(s,sea));
        assertTrue(s.height()<sea&&s.height()>sea-Shores.SHALLOW);
        checkSand(planet,x,z,s,kind);
    }

    private static void checkSand(PlanetModel planet,int x,int z,PlanetModel.Sample s,Sands.Kind kind) {
        assertEquals(Shores.Kind.BEACH,Shores.at(planet,x,z,s));
        assertEquals(Sediment.SAND,Shores.sediment(planet,x,z,s));
        var sands=Sands.of(planet);
        assertEquals(kind,sands.at(x,z,0));
        assertEquals(kind,sands.at(x,z,planet.config.seaLevel()-s.height()));
    }
}
