package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MechanicalCaveIndexTests {
    @Test void groupedCandidatesKeepExactChunkBoundsAndMatchTheFullScan() {
        var model=new PlanetModel(-848,new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        var lazy=MechanicalCaves.lazy(model);
        var talus=MechanicalCaves.Type.TALUS;
        // First talus proposal on this seed. All four chunks share the same group.
        // The old window starts at (-112,-2032), and the body ultimately fails.
        assertFalse(lazy.touches(talus,-128,-2048));
        assertFalse(lazy.touches(talus,-113,-2032));
        assertFalse(lazy.touches(talus,-112,-2033));
        assertEquals(0,lazy.proposed());
        assertFalse(lazy.touches(talus,-112,-2032));
        assertEquals(1,lazy.proposed());

        var full=MechanicalCaves.of(model);
        var types=MechanicalCaves.Type.values();
        int hits=0;
        for(int cz=-134;cz<=134;cz++) for(int cx=-134;cx<=134;cx++) for(var type:types) {
            int x=cx*16,z=cz*16;
            boolean expected=full.touches(type,x,z);
            assertEquals(expected,lazy.touches(type,x,z));
            assertEquals(expected,lazy.touches(type,x+15,z+15));
            if(expected) hits++;
        }
        assertEquals(76,hits);
        assertEquals(56,lazy.proposed());
    }
}
