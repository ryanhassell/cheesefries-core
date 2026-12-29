package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WrappedLandmarkTests {
    // Same cell and continuous grid arguments as PlanetChunkGenerator.placeLandmarkColumns.
    private static int column(PlanetModel m,int x,int z) {
        var at=m.grid.facePoint(x,z);
        double gx=(at.u()+1)*m.grid.n*.5-.5,gz=(at.v()+1)*m.grid.n*.5-.5;
        int cell=m.grid.index(at.face(),(int)Math.round(gx),(int)Math.round(gz));
        return m.landmarks.column(cell,gx,gz,x,z);
    }

    @Test void dryHoodoosKeepTheirHeightsAndGapsOnRepeatedTiles() {
        var config=new PlanetConfig(16384,128,16,.5,1,.45,63,PlanetConfig.Topology.WRAPPED,true,.25,0);
        var m=new PlanetModel(99,config);
        int side=config.side();
        assertEquals(4,column(m,-1896,5047));
        assertEquals(4,column(m,-1896+side,5047));
        int present=0;
        for(int z=5040;z<5056;z++) for(int x=-1904;x<-1888;x++) {
            int height=column(m,x,z);
            if(height>0) present++;
            assertEquals(height,column(m,x-side,z));
            assertEquals(height,column(m,x,z+side));
            assertEquals(height,column(m,x+side,z-side));
            assertEquals(height,column(m,x-1700*side,z+1699*side));
        }
        assertTrue(present>0&&present<256);
    }
}
