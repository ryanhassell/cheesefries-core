package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapRasterCoastTests {
    private static final int SIDE=16384;
    private static final MapStyle STYLE=MapStyle.defaults();

    private static AtlasStore.Cell cell(int x,int z,boolean water) {
        int y=water?63:260;
        var s=new AtlasSample(x*16,z*16,y,y,0xff679742,0xff519834,"minecraft:plains",
                .5f,.5f,0,0,0,0,0,0,0,0,water?AtlasSample.WATER:0);
        return new AtlasStore.Cell(s,256);
    }

    private static int[] render(MapCamera camera,List<AtlasStore.Cell> cells,boolean coast) {
        var style=STYLE.withOverlays(true,coast,false);
        var view=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,style,4);
        return MapRaster.render(512,view,new MapRaster.Scene(cells,List.of()));
    }

    @Test void rotatedCoastNeverExtendsOntoTheSkyOrUnsurveyedCube() {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-15;z<15;z++) for(int x=-24;x<24;x++) cells.add(cell(x,z,(x+z)%3!=0));
        var camera=new MapCamera(MapProjection.bounded(SIDE));
        for(int[] center:new int[][]{{1200,-2350},{0,0},{2048,0},{-2048,4096}}) {
            camera.lookAt(center[0],center[1],false);
            int[] bare=render(camera,List.of(),false);
            int[] terrain=render(camera,cells,false);
            int[] outlined=render(camera,cells,true);
            int visible=0,leaks=0;
            for(int i=0;i<outlined.length;i++) if(outlined[i]!=terrain[i]) {
                assertEquals(STYLE.coast(),outlined[i]);
                if(terrain[i]==bare[i]) leaks++;
                visible++;
            }
            assertTrue(visible>100);
            assertEquals(0,leaks);
        }
    }

    @Test void coastAlongCubeFoldTracksSharedHeightAndHidesOnFarSide() {
        // The east fold at X=side/8 runs between full survey cells 7 and 8.
        var cells=List.of(cell(7,0,false),cell(8,0,true));
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        for(int center:new int[]{1024,2048,3072}) {
            camera.lookAt(center,0,false);
            var view=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,STYLE,4);
            double fold=MapRaster.screen(512,view,2048,0,(260+63)*.5)[0];
            var pixels=render(camera,cells,true);
            int ink=0;
            for(int i=0;i<pixels.length;i++) if(pixels[i]==STYLE.coast()) {
                assertEquals(fold,i%512+.5,1);
                ink++;
            }
            assertTrue(ink>4);
        }
        camera.lookAt(-6144,0,false);
        assertArrayEquals(render(camera,cells,false),render(camera,cells,true));
    }

    @Test void partialSurveyCannotSupplyTheOtherSideOfACoast() {
        var camera=new MapCamera(MapProjection.bounded(SIDE));
        var cells=List.of(cell(-1,0,false),new AtlasStore.Cell(cell(0,0,true).sample(),1));
        assertArrayEquals(render(camera,cells,false),render(camera,cells,true));
    }
}
