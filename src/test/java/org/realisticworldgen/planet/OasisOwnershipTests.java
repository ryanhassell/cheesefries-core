package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OasisOwnershipTests {
    private static PlanetModel model(long seed,PlanetConfig.Topology topology) {
        // 1,024 coarse cells. The large cell width lets these tiny grids develop dry basins.
        return new PlanetModel(seed,new PlanetConfig(262144,32,8,.5,1,.45,63,topology,true,.25,0));
    }

    @Test void aForeignFirstReadCannotChangePondWaterOrCarveHeight() {
        var a=model(847,PlanetConfig.Topology.BOUNDED);
        var b=model(848,PlanetConfig.Topology.WRAPPED);
        verifyPond(a,b);
        verifyPond(b,a);
    }

    private static void verifyPond(PlanetModel target,PlanetModel other) {
        var water=target.oases();
        var local=water.oases().getFirst();
        var foreign=other.oases().oases().getFirst();
        assertEquals(local.id(),foreign.id());
        assertNotEquals(local,foreign);
        int x=(int)Math.round(local.wx()),z=(int)Math.round(local.wz());
        var control=new Oases(target);
        int expected=control.pond(x,z);
        assertTrue(expected>target.config.seaLevel());
        assertEquals(expected,control.level(foreign)); // local first
        assertEquals(expected,water.level(foreign));   // foreign first
        assertEquals(expected,water.pond(x,z));
        assertEquals(expected,water.level(local));
        var sample=target.column(x,z);
        assertEquals((double)expected,sample.water());
        var face=target.grid.facePoint(x,z);
        assertEquals(control.shape(face.face(),face.u(),face.v(),expected+100),sample.height(),1e-9);
    }

    @Test void repeatedColumnsKeepSaltCrustAndTheBiomeEdge() {
        var m=model(848,PlanetConfig.Topology.WRAPPED);
        var water=m.oases();
        int side=m.config.side();
        assertTrue(water.salt(53218,-69656));
        int x=53134,z=-69657,y=m.column(x,z).top(63);
        assertFalse(water.claims(x,y,z));
        for(int shift:new int[]{-side,side,2*side}) {
            assertEquals(m.column(x,z),m.column(x+shift,z));
            assertTrue(water.salt(53218+shift,-69656));
            assertTrue(water.salt(53218,-69656+shift));
            assertFalse(water.claims(x+shift,y,z));
            assertFalse(water.claims(x,y,z+shift));
            assertEquals(water.pond(53232,-69652),water.pond(53232+shift,-69652-shift));
        }
    }
}
