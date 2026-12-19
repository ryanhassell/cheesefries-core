package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GoldPlacerDestinationsTests {
    @Test void locateReturnsTheBestFloodedBedPerCell() {
        var planet=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var expected=new TreeMap<Integer,GoldRivers.Site>();
        boolean dryBank=false;
        for(var site:GoldRivers.of(planet).sites()) {
            if(site.reading().rCoarse()<.35) continue;
            var sample=planet.column(site.x(),site.z());
            if(!Double.isFinite(sample.water()) || Math.floor(sample.water())<=Math.floor(sample.height())) {
                dryBank=true;
                continue;
            }
            expected.merge(site.cell(),site,(a,b)->a.score()>=b.score()?a:b);
        }
        assertTrue(dryBank,"exercise a rich dry bank");
        assertFalse(expected.isEmpty(),"exercise actual wet gold deposits");
        assertEquals(new ArrayList<>(expected.values()),GoldPlacerSites.of(planet));
    }
}
