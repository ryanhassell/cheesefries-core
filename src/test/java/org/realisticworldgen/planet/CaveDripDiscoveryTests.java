package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CaveDripDiscoveryTests {
    @Test void clearChunkLeavesMechanicalScanColdUntilARealCrevice() {
        var model=new PlanetModel(-848,new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        var lazy=MechanicalCaves.lazy(model);
        assertFalse(lazy.touches(0,0));
        assertNull(model.derived(MechanicalCaves.class));
        var clear=CaveDripSources.modeled(model,0,0,64);
        assertNull(model.derived(MechanicalCaves.class),"drip query built a planet-wide index on a miss");

        var roof=CaveDripSources.modeled(model,-1488,-192,64);
        assertTrue(roof.stream().anyMatch(s->s.family()==CaveCeilingDrips.Family.MECHANICAL_CREVICE
                &&s.roof()==CaveCeilingDrips.Roof.MODELED_ROOF&&s.modeledSeep()>0));
        var open=CaveDripSources.modeled(model,-1488,-176,64);
        assertTrue(open.stream().anyMatch(s->s.family()==CaveCeilingDrips.Family.MECHANICAL_CREVICE
                &&s.roof()==CaveCeilingDrips.Roof.MODELED_OPENING));
        MechanicalCaves.of(model);
        assertEquals(clear,CaveDripSources.modeled(model,0,0,64));
        assertEquals(roof,CaveDripSources.modeled(model,-1488,-192,64));
        assertEquals(open,CaveDripSources.modeled(model,-1488,-176,64));
    }
}
