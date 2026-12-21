package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.ReachIndex;

import static org.junit.jupiter.api.Assertions.*;

class GeyserBasinSelectionTests {
    @Test void skipsEmptyReachListsButRetainsOverlayAndSeededBasins() {
        var p=new PlanetModel(847L,new PlanetConfig(4096,32,16,.55,1.2,.35,63,PlanetConfig.Topology.BOUNDED,true));
        var grid=p.grid;
        var index=p.channels.index();
        int empty=-1;
        long tiles=p.fineErosion().tilesComputed();
        for(int cell=0;cell<grid.count;cell++) {
            int x=grid.x(cell),z=grid.z(cell);
            boolean has=index.legacy(0,x,z).size()>0||index.overlay(0,x,z).size()>0;
            assertEquals(has,GeyserBasins.mayHaveChannel(grid,index,cell));
            if(!has) empty=cell;
        }
        assertTrue(empty>=0);
        int x=grid.x(empty),z=grid.z(empty);
        var overlay=new ReachIndex.Overlay(ChannelLayer.OVERLAY|1L,0,x,z,x,z,1,1);
        assertTrue(GeyserBasins.mayHaveChannel(grid,index.withOverlay(List.of(overlay)),empty));
        assertEquals(tiles,p.fineErosion().tilesComputed());

        var fields=GeyserBasins.of(p).fields();
        assertEquals(2,fields.size());
        assertEquals(-8234750682144069354L,fields.get(0).seed());
        assertEquals(-6695624984071282648L,fields.get(1).seed());
        assertEquals(28,fields.get(0).geysers().size());
        assertEquals(13,fields.get(1).geysers().size());
    }

    @Test void eachInsetProbeMapsBackToTheScannedCellEvenAtFaceEdges() {
        int n=GeyserBasins.LATTICE;
        for(var topology:PlanetConfig.Topology.values()) for(int resolution:new int[]{32,255,256}) {
            var grid=new PlanetGrid(new PlanetConfig(4096,resolution,16,.55,1,.35,63,topology,true));
            for(int f=0;f<grid.count/(grid.n*grid.n);f++)
                for(int x:new int[]{0,grid.n/2,grid.n-1}) for(int z:new int[]{0,grid.n/2,grid.n-1})
                    for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
                        var b=grid.block(f,x-.5+(i+.5)/n,z-.5+(j+.5)/n);
                        var p=grid.facePoint(grid.wrapBlock((int)Math.floor(b[0])),grid.wrapBlock((int)Math.floor(b[1])));
                        if(topology==PlanetConfig.Topology.CUBE) p=CubeProjection.canonical(p.face(),p.u(),p.v());
                        assertEquals(f,p.face());
                        assertEquals(x,Math.round((p.u()+1)*grid.n*.5-.5));
                        assertEquals(z,Math.round((p.v()+1)*grid.n*.5-.5));
                    }
        }
    }
}
