package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class GlacierMarginTests {
    @Test void theLastWedgeFollowsTheShortenedTraceAndStillFlowsDownhill() {
        float[] floor={136,130,125,123,124,120};
        float[] surface={170,166,165,164,161,159};
        Glaciers.Layout.taperSnout(surface,floor,false);
        assertEquals(121.25,surface[5]);
        for(int i=0;i<surface.length;i++) {
            assertTrue(surface[i]>floor[i]);
            if(i>0) assertTrue(surface[i]<=surface[i-1]);
        }
        float[] thin={109,105,102,101};
        Glaciers.Layout.taperSnout(thin,new float[]{104,101,100,100},false);
        assertArrayEquals(new float[]{109,105,102,101},thin);
    }

    @Test void bothDistanceAndActualIceSupplyLimitTheSheet() {
        // Formerly these offsets behind a head and ahead of a calving front could inherit
        // 67 and 24 blocks of ice because their signed cross-flow offsets were nearly zero.
        assertEquals(0,Glaciers.Layout.supportedThickness(67,8,200,64,200));
        assertEquals(0,Glaciers.Layout.supportedThickness(24,3,184,28,184));
        assertEquals(0,Glaciers.Layout.supportedThickness(76,50,98,37,0));
        assertEquals(10,Glaciers.Layout.supportedThickness(100,8,0,42,0));
        assertEquals(26,Glaciers.Layout.supportedThickness(26,28,12,42,0));
        double previous=8;
        for(int i=0;i<=24;i++) {
            double thickness=Glaciers.Layout.supportedThickness(8,8,i,60,i);
            assertTrue(thickness<=previous&&previous-thickness<1);
            previous=thickness;
        }
        assertEquals(0,previous);
    }

    @Test void aStalledCoastalCorridorDoesNotProjectIceBeyondTheActualHead() {
        var config=new PlanetConfig(4096,32,16,.5,1.4,.35,63,PlanetConfig.Topology.BOUNDED,true);
        var model=new PlanetModel(1L,config,s->{},RiverFormOptions.PRODUCTION,false);
        var glaciers=Glaciers.of(model);
        var layout=glaciers.layout(0);
        assertTrue(layout.valid&&layout.tongue.tidewater());
        assertTrue(layout.floor[layout.nodes()-1]>config.seaLevel()+1);
        assertEquals(Glaciers.Part.ICE,layout.at(1102,-1474).part());
        var behind=layout.at(1112,-1470);
        assertTrue(behind==null||behind.part()!=Glaciers.Part.ICE||behind.thickness()<5);
    }
}
