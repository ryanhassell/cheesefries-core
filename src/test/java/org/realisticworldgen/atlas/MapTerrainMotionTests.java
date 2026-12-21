package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MapTerrainMotionTests {
    private static final int SIDE=16384;
    private static final MapStyle STYLE=MapStyle.defaults();

    private static MapCamera region() {
        var camera=new MapCamera(MapProjection.bounded(SIDE));
        camera.setMode(MapCamera.Mode.REGION,false);
        return camera;
    }

    @Test void repeatedWheelInputKeepsGroundAtCursorDuringEasing() {
        var camera=region();
        camera.lookAt(23,-17,false);
        double[] anchor=camera.regionalWorld(.74,.23);
        for(int i=0;i<100;i++) {
            if(i==0||i==3||i==5) camera.zoomAt(3,1,.74,.23,true);
            camera.update(1.0/60,true);
            assertArrayEquals(anchor,camera.regionalWorld(.74,.23),1e-7);
        }
        assertFalse(camera.moving());
    }

    @Test void oneSurveyTransitionEachWayAndFullCoverage() {
        var camera=region();
        for(double width:new double[]{512,SIDE}) {
            int initial=camera.atlasLevel(),goal=MapCamera.levelFor(width);
            camera.zoomTo(width,true);
            int switches=0,last=initial;
            for(int i=0;i<100;i++) {
                camera.update(1.0/60,true);
                int level=camera.atlasLevel();
                assertTrue(camera.span()<=(1024L<<level)+1e-6);
                assertTrue(level==initial||level==goal);
                if(last!=level) switches++;
                last=level;
            }
            assertEquals(1,switches);
            assertEquals(goal,last);
        }
        camera.zoomTo(1024,false);
        assertEquals(0,camera.atlasLevel());
        camera.zoomTo(1025,false);
        assertEquals(1,camera.atlasLevel());
        camera.toggleView(true);
        assertEquals(MapCamera.levelFor(SIDE),camera.atlasLevel());
    }

    @Test void wrappedNorthSouthPanUsesShortRoute() {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(0,SIDE/2-8,false);
        camera.lookAt(0,-SIDE/2+8,true);
        camera.update(.05,true);
        assertTrue(Math.abs(camera.centerZ())>=SIDE/2-8);
        camera.update(1,false);
        assertEquals(-SIDE/2+8,camera.centerZ(),1e-8);
    }

    private static AtlasStore.Cell point(int x,int z,long explored) {
        var sample=new AtlasSample(x,z,81,81,0xff567842,0xff679843,"test:field",
                .4f,.8f,.25f,.4f,1,1,1,1,0,0,0);
        return new AtlasStore.Cell(sample,explored);
    }
    private static int[] render(int size,MapCamera camera,int level,List<AtlasStore.Cell> points) {
        return MapRaster.render(size,MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,STYLE,level),
                new MapRaster.Scene(points,List.of()));
    }

    @Test void partialSurveyStaysOneChunkAcrossLevelsAndFrameReuse() {
        var camera=region();
        camera.zoomTo(256,false);
        var single=List.of(point(1,1,1));
        int[] first=render(256,camera,0,single);
        int[] saved=first.clone();
        for(int level:new int[]{1,2,3,4}) {
            assertArrayEquals(saved,render(256,camera,level,single));
            assertEquals(16*16,Arrays.stream(saved).filter(p->p!=STYLE.background()).count());
            int[] full=render(256,camera,level,List.of(point(1,1,1L<<(2*level))));
            assertNotEquals(STYLE.background(),full[128*256+128]);
        }
        var globe=new MapCamera(MapProjection.bounded(SIDE));
        int[] previous=render(384,globe,4,List.of());
        globe.drag(18,32,384,1);
        assertFalse(Arrays.equals(previous,render(384,globe,4,List.of())));
        assertArrayEquals(previous,render(384,new MapCamera(MapProjection.bounded(SIDE)),4,List.of()));
        assertTrue(Arrays.stream(render(256,camera,0,List.of())).allMatch(p->p==STYLE.background()));
        assertArrayEquals(saved,first);
    }

    @Test void integerPanPreservesOverlappingTerrainAndNeighbourSlopes() {
        var camera=region();
        camera.zoomTo(128,false);
        var points=new ArrayList<AtlasStore.Cell>();
        for(int z=-6;z<6;z++) for(int x=-6;x<6;x++) {
            var sample=new AtlasSample(x,z,100+x*3+z*z,80,0xff567842,0xff679843,"test:ridge",
                    .4f,.8f,.25f,.4f,1,1,1,1,0,0,0);
            points.add(new AtlasStore.Cell(sample,1));
        }
        int[] previous=render(256,camera,0,points);
        camera.drag(-7,-4,256,1);
        int[] moved=render(256,camera,0,points);
        for(int y=0;y<252;y++)for(int x=0;x<249;x++) {
            assertNotEquals(STYLE.background(),moved[y*256+x]);
            assertEquals(previous[(y+4)*256+x+7],moved[y*256+x]);
        }
    }
}
