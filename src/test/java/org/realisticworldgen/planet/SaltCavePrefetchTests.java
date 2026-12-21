package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SaltCavePrefetchTests {
    @Test void batchingLeavesRejectedCoastTilesCold() {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(8192,32,12,.70,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true,1,.75));
        model.prepareSampler();
        CrystalCaves.of(model);
        var fine=model.fineErosion();
        long before=fine.tilesComputed()+fine.tilesLoaded();
        var salt=SaltCaves.of(model);
        assertEquals(4,salt.districts());
        assertTrue(salt.caves().isEmpty());
        assertTrue(salt.census().contains("90 with no crust over them, 0 off the face"));
        // The unfiltered batch touched twelve tiles, including four used only
        // by coastal draws the final walk rejects without reading the ground.
        assertTrue(fine.tilesComputed()+fine.tilesLoaded()-before<=8,
                "prefetch read terrain outside the eligible candidate walk");
    }
}
