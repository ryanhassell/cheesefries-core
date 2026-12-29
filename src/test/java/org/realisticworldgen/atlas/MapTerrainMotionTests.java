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

    @Test void globeStopsAtVisibleLimitAndReversesOnFirstWheelStep() {
        for(int side:new int[]{16384,65536,1048576}) for(boolean animate:new boolean[]{false,true}) {
            var camera=new MapCamera(MapProjection.bounded(side));
            camera.zoom(50,1,animate);
            for(int i=0;i<90;i++) camera.update(1./60,animate);
            assertEquals(MapCamera.SWITCH_ZOOM,camera.globeZoom(),1e-12);
            camera.zoom(1,1,animate);
            assertFalse(camera.moving());
            camera.zoom(-1,1,animate);
            camera.update(1./60,animate);
            assertTrue(camera.globeZoom()<MapCamera.SWITCH_ZOOM-.001);
            assertTrue(camera.requestsWholePlanet());
        }
    }

    @Test void heldTriggerStopsChangingFrameKeysUntilReversed() {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        var buttons=new byte[15];
        float[] axes={0,0,0,0,-1,1};
        for(int i=0;i<12;i++) camera.gamepad(axes,buttons,buttons,.05,1);
        var atLimit=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,STYLE,4);
        assertEquals(MapCamera.SWITCH_ZOOM,atLimit.zoom(),1e-12);
        for(int i=0;i<108;i++) {
            camera.gamepad(axes,buttons,buttons,.05,1);
            assertEquals(atLimit,MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,STYLE,4));
        }
        axes[4]=1;axes[5]=-1;
        camera.gamepad(axes,buttons,buttons,.05,1);
        assertTrue(camera.globeZoom()<atLimit.zoom());
    }

    @Test void globeAndFaceTransitionsStartAtNearestVisibleZoom() {
        for(boolean face:new boolean[]{false,true}) for(double width:new double[]{64,SIDE}) {
            var camera=region();
            camera.zoomTo(width,false);
            assertEquals(width,camera.span());
            if(face) camera.selectFace(2,true);
            else camera.setMode(MapCamera.Mode.GLOBE,true);
            double edge=camera.globeZoom();
            camera.update(1./60,true);
            assertTrue(width==64?camera.globeZoom()<edge:camera.globeZoom()>edge);
            camera.setMode(MapCamera.Mode.REGION,false);
            camera.zoom(50,1,false);
            assertEquals(MapCamera.MIN_SPAN,camera.span());
        }
    }

    @Test void inverseFractionalWheelStepsRestoreTheAtlasSpanAndSealPixels() {
        for(boolean animate:new boolean[]{false,true}) for(double step:new double[]{.125,.5}) {
            var camera=region();
            camera.lookAt(.5,.5,false);
            camera.zoomTo(384,false);
            for(int direction:new int[]{1,-1}) {
                camera.zoomAt(direction*step,1,.5,.5,animate);
                for(int i=0;i<60;i++) camera.update(1./60,animate);
                assertFalse(camera.moving());
                if(direction==1) assertTrue(camera.span()<384);
            }
            var view=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,STYLE,0);
            int left=(int)MapRaster.screen(306,view,98.5,.5,71)[0];
            int right=(int)MapRaster.screen(306,view,128.5,.5,71)[0];
            assertEquals(24,right-left);
            assertEquals(384.0,view.span());
        }
    }

    @Test void longInverseScrollRestoresTheAtlasBandAcrossAWrappedSeam() {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(SIDE/2-.5,.5,false);
        camera.zoomTo(384,false);
        for(int dir:new int[]{1,-1}) {
            for(int i=0;i<96;i++) camera.zoomAt(dir*.125,.5,.75,.25,false);
            if(dir==1) assertTrue(camera.centerX()<0);
        }
        assertEquals(384.0,camera.span());
        assertEquals(SIDE/2-.5,camera.centerX(),1e-9);
        assertEquals(.5,camera.centerZ(),1e-9);

        // A genuine fractional width can be very close to the band boundary.
        camera.zoomTo(384.000000001,false);
        camera.zoomAt(.125,.5,.75,.25,false);
        camera.zoomAt(-.125,.5,.75,.25,false);
        assertEquals(384.000000001,camera.span(),1e-12);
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

    @Test void faceSelectionKeepsThePlayableCenterOnBothMaps() {
        int half=SIDE/2;
        for(var surface:List.of(MapProjection.wrapped(SIDE),MapProjection.bounded(SIDE)))
            for(boolean animate:new boolean[]{false,true}) for(int face:new int[]{2,3,5}) {
                var camera=new MapCamera(surface);
                camera.lookAt(4096,3,false);
                camera.selectFace(face,animate);
                camera.update(2,animate);
                int x=face==5?(surface.wrapsX()?-half:half-1):4096;
                int z=face==2?-half:face==3?half-1:0;
                for(int step=0;step<3;step++) {
                    assertEquals(face,camera.viewFace());
                    assertEquals(x,(int)Math.floor(camera.centerX()));
                    assertEquals(z,(int)Math.floor(camera.centerZ()));
                    camera.toggleView(animate);
                    camera.update(2,animate);
                }
            }
    }

    @Test void refocusingTheLastWrappedBlockKeepsSouthButFlatPanStillWraps() {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        double last=Math.nextDown(SIDE*.5);
        camera.lookAt(last,last,false);
        assertEquals(3,camera.viewFace());
        camera.toggleView(false);
        assertEquals(SIDE/2-1,(int)Math.floor(camera.centerZ()));
        camera.drag(0,-1,SIDE,1);
        assertEquals(-SIDE/2+1,camera.centerZ(),1e-8);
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
