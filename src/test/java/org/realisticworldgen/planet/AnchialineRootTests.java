package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.AnchialineCaves.Block.*;

class AnchialineRootTests {
    @Test void collapsedRoofCannotCarryACurtainButTheAdjacentUndercutCan() {
        var caves=FloodTestPlanet.SMALL.anchialineCaves();
        var open=caves.column(-3457,6605);
        assertNotNull(open);
        assertTrue(open.shaft);
        assertTrue(open.ground-open.ceilY>=1); // the nearest conduit still reports rock
        assertEquals(AIR,open.carve(open.ceilY+1,85));
        for(int y=open.sea+1;y<=open.ceilY;y++) {
            assertEquals(AIR,open.carve(y,85));
            assertEquals(KEEP,open.dress(y,85));
        }
        var wall=caves.column(-3458,6606);
        assertNotNull(wall);
        assertFalse(wall.shaft);
        assertEquals(SEAL,wall.carve(wall.ceilY+1,85));
        assertEquals(ROOT_TIP,wall.dress(wall.sea+1,85));
        for(int y=wall.sea+2;y<=wall.ceilY;y++) assertEquals(ROOT,wall.dress(y,85));
        assertEquals(FRESH,wall.carve(wall.sea,85));
    }
}
