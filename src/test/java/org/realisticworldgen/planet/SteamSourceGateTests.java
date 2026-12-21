package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SteamSourceGateTests {
    @Test void aDryReachListDoesNotBuildBasinsForAnUnrelatedChunk() {
        var model=new PlanetModel(847L,new PlanetConfig(4096,32,16,.55,1.2,.35,63,PlanetConfig.Topology.BOUNDED,true));
        var erosion=model.fineErosion();
        long tiles=erosion.tilesComputed();
        int x=-1568,z=-160;
        int r=SteamCaves.PRECURSOR_REACH+GeyserBasins.MAX_FIELD_REACH;
        assertFalse(GeyserBasins.maySourceNear(model,x-r,z-r,x+15+r,z+15+r));
        assertFalse(SteamCaves.mayTouch(model,x,z));
        assertEquals(tiles,erosion.tilesComputed());

        int spouters=0;
        for(var field:model.geyserBasins().fields()) {
            int cx=(int)Math.floor(field.x()),cz=(int)Math.floor(field.z());
            assertTrue(GeyserBasins.maySourceNear(model,cx,cz,cx,cz));
            for(var g:field.geysers()) if(g.spouter()) {
                spouters++;
                int bx=Math.floorDiv((int)Math.floor(g.x()),16)*16;
                int bz=Math.floorDiv((int)Math.floor(g.z()),16)*16;
                assertTrue(SteamCaves.mayTouch(model,bx,bz));
            }
        }
        assertEquals(18,spouters);
        assertFalse(SteamCaves.mayTouch(model,x,z));
    }
}
