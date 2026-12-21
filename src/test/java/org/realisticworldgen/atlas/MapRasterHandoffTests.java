package org.realisticworldgen.atlas;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapRasterHandoffTests {
    private static final int EDGE=0xfff4f4f4;
    private static final MapStyle STYLE=MapStyle.defaults().withOverlays(false,false,false);

    private static AtlasStore.Cell cell(int x,int z,int plate) {
        return new AtlasStore.Cell(new AtlasSample(x,z,64,64,0,0,"minecraft:plains",
                0,0,0,0,0,0,plate,0,0,0,0),1);
    }

    private static int[] render(boolean vertical,double shift,double along,boolean boundary) {
        var camera=new MapCamera(MapProjection.bounded(16384));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.zoomTo(512,false);
        camera.lookAt(vertical?-shift:-along,vertical?-along:-shift,false);
        var pose=MapRaster.Camera.of(camera,63,MapRaster.Layer.PLATES,STYLE,0);
        var left=vertical?cell(-1,0,1):cell(0,-1,1);
        return MapRaster.render(512,pose,new MapRaster.Scene(List.of(left,cell(0,0,boundary?2:1)),List.of()));
    }

    private static int at(int[] pixels,boolean vertical,int x) {
        return pixels[vertical?264*512+x:x*512+264];
    }

    @Test void tinyPanAcrossIntegerDoesNotMoveAnEntireStripe() {
        for(boolean vertical:new boolean[]{true,false}) {
            int[] before=render(vertical,-.001,0,true);
            int[] after=render(vertical,.001,0,true);
            for(int x=254;x<=257;x++) for(int channel:new int[]{0,8,16}) {
                int a=at(before,vertical,x)>>>channel&255,b=at(after,vertical,x)>>>channel&255;
                assertTrue(Math.abs(a-b)<=1,"channel jump "+Math.abs(a-b));
            }
        }
    }

    @Test void twoTexelsOfCoverageAtEveryPhase() {
        for(boolean vertical:new boolean[]{true,false}) for(double f:new double[]{0,.25,.5,.75}) {
            int[] pixels=render(vertical,f,0,true);
            int left=at(pixels,vertical,254),right=at(pixels,vertical,258);
            assertNotEquals(EDGE,left);
            assertNotEquals(EDGE,right);
            assertEquals(MapRaster.mix(left,EDGE,1-f),at(pixels,vertical,255));
            assertEquals(EDGE,at(pixels,vertical,256));
            assertEquals(MapRaster.mix(right,EDGE,f),at(pixels,vertical,257));
        }
    }

    @Test void clippedEdgesKeepVisibleCoverageInsideSurvey() {
        for(boolean vertical:new boolean[]{true,false}) for(double shift:new double[]{-256.25,.25,256.25}) {
            int[] blank=render(vertical,shift,.625,false);
            int[] edge=render(vertical,shift,.625,true);
            int covered=0;
            for(int i=0;i<edge.length;i++) {
                if(blank[i]==STYLE.background()) assertEquals(blank[i],edge[i]);
                else if(edge[i]!=blank[i]) covered++;
            }
            assertTrue(covered>0);
        }
    }
}
