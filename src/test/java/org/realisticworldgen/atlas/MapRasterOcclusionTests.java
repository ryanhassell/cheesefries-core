package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapRasterOcclusionTests {
    private static AtlasStore.Cell cell(int x,int height) {
        return new AtlasStore.Cell(new AtlasSample(x*16,0,height,height,0xff73994b,0xff507432,
                "minecraft:plains",.5f,.5f,0,0,0,0,0,0,0,0,0),256);
    }

    private static int[] render(boolean shade,AtlasStore.Cell... cells) {
        var style=MapStyle.defaults().withOverlays(shade,false,false);
        var camera=new MapCamera(MapProjection.bounded(16384));
        camera.lookAt(0,0,false);
        return MapRaster.render(256,MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,style,4),
                new MapRaster.Scene(List.of(cells),List.of()));
    }

    @Test void farSideDoesNotObscureNearSurfaceOrItsSilhouette() {
        for(boolean shade:new boolean[]{true,false}) {
            var near=cell(0,120);
            var back=cell(31,340);
            int[] visible=render(shade,near);
            assertFalse(Arrays.equals(render(shade),visible));
            assertArrayEquals(visible,render(shade,back,near));
            assertArrayEquals(visible,render(shade,near,back));
        }
    }

    @Test void raisedFoldStillDrawsPastUnitCubeWithOccludedNeighbours() {
        var ocean=cell(6,63);
        var ridge=cell(7,480);
        int[] bare=render(true);
        for(boolean shade:new boolean[]{true,false}) {
            int[] terrain=render(shade,ocean,ridge);
            int raised=0;
            for(int i=0;i<terrain.length;i++) {
                if(i%256>198&&terrain[i]!=bare[i]) raised++;
            }
            assertTrue(raised>8);
            assertArrayEquals(terrain,render(shade,cell(31,340),ocean,ridge));
        }
    }
}
