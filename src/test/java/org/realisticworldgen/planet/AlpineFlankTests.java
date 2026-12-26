package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AlpineFlankTests {
    @Test void submergedRepairKeepsTheVolcanicFlankUnderLakeFifteen() {
        var m = new PlanetModel(1, PlanetConfig.Size.SMALL.config(), progress -> {}, true);
        // At this flank the edifice suppresses about 78% of the regional relief.
        // Restoring the whole mountain inverted 90 -> 103 into a 227 -> 168 cliff.
        assertTrue(m.volcanoes.at(m.grid.cellAt(3911,-2552),3911,-2552)[2] > .75);
        checkPair(m,3911,-2552,104,106);
        // At the limit of the shore ramp, then inside the original 121-block step.
        checkPair(m,3896,-2608,142,141);
        checkPair(m,3901,-2607,149,145);
    }

    private static void checkPair(PlanetModel m, int x, int z, int north, int south) {
        for (int i = 0; i < 2; i++) {
            var s = m.column(x,z+i);
            assertEquals(15,m.lakeAt(x,z+i,s.height()));
            assertEquals(257,s.water());
            assertEquals(i == 0 ? north : south,s.top(63));
            assertEquals(s,m.sample(x,z+i));
        }
    }
}
