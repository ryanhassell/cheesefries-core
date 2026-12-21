package org.realisticworldgen.atlas;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapGlobeCoverageTests {
    private static final int SIZE=192;
    private static final MapStyle STYLE=MapStyle.defaults().withRelief(0).withOverlays(false,false,false);
    private static final MapRaster.Scene EMPTY=new MapRaster.Scene(List.of(),List.of());

    private static MapRaster.Camera camera(int side,boolean wrapped,double yaw,double pitch) {
        return new MapRaster.Camera(false,yaw,pitch,1,0,0,side,side,63,MapRaster.Layer.RELIEF,STYLE,
                MapCamera.levelFor(side),wrapped?MapProjection.wrapped(side):MapProjection.bounded(side));
    }
    private static AtlasStore.Cell cell(int x,int z,int count) {
        return new AtlasStore.Cell(new AtlasSample(x,z,63,63,0xff558866,0xff669977,
                "minecraft:plains",.6f,.4f,0,0,0,0,0,0,0,0,0),count);
    }

    @Test void everyVisibleFaceHasSurveyColourEvenAtCornersAndSilhouettes() {
        for(int side:new int[]{16384,65536,15360}) for(boolean wrap:new boolean[]{false,true}) {
            var points=AtlasReveal.window(List.of(),AtlasReveal.everything(),side/16,MapCamera.levelFor(side),
                    0,0,wrap,(x,z)->cell(x,z,1).sample());
            int terrain=MapRaster.color(points.getFirst().sample(),MapRaster.Layer.RELIEF,STYLE,63);
            for(double[] pose:new double[][]{
                    {0,0},{.78,.7},{Math.PI,-.4},{.17,1.56},{-1.1,-1.24}}) {
                var c=camera(side,wrap,pose[0],pose[1]);
                int[] bare=MapRaster.render(SIZE,c,EMPTY);
                int[] full=MapRaster.render(SIZE,c,new MapRaster.Scene(points,List.of()));
                for(int i=0;i<full.length;i++) if(bare[i]!=STYLE.background()&&bare[i]!=STYLE.edge())
                    assertEquals(terrain,full[i]);
            }
        }
    }

    @Test void frontHitSelectsOnlyItsOwnFullCellAndNeverFillsAPartialSurvey() {
        var c=camera(16384,false,.78,.7);
        int[] bare=MapRaster.render(SIZE,c,EMPTY);
        // A texel inside a cell cut by the north-face fold.
        int x=110,y=18,i=y*SIZE+x;
        double[] world=MapRaster.unproject(SIZE,c,x+.5,y+.5);
        assertNotNull(world);
        int width=1<<c.level(),cx=(int)Math.floor(world[0]/(16*width))*width,
                cz=(int)Math.floor(world[1]/(16*width))*width;
        var surveyed=cell(cx,cz,width*width);
        assertNotEquals(STYLE.background(),bare[i]);
        var neighbor=cell(cx+width,cz,width*width);
        for(var points:List.of(List.of(neighbor),List.of(neighbor,cell(cx,cz,1))))
            assertEquals(bare[i],MapRaster.render(SIZE,c,new MapRaster.Scene(points,List.of()))[i]);
        assertEquals(MapRaster.color(surveyed.sample(),c.layer(),STYLE,c.sea()),
                MapRaster.render(SIZE,c,new MapRaster.Scene(List.of(surveyed),List.of()))[i]);
    }
}
