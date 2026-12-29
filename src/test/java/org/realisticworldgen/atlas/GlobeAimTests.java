package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GlobeAimTests {
    private static final int SIDE=16384, SIZE=256, MID=SIZE/2;
    private static final double EPS=1e-7;

    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    private static MapCamera turned(boolean wrap,double yaw,double pitch) {
        var camera=new MapCamera(wrap?MapProjection.wrapped(SIDE):MapProjection.bounded(SIDE));
        camera.drag(yaw/.012,Math.toRadians(pitch)/.012,SIZE,1);
        return camera;
    }

    @Test void centringTheVisibleCentreAfterAPolarDragKeepsTheFlagOnItsSide() {
        for(boolean wrap:new boolean[]{false,true}) for(boolean animate:new boolean[]{false,true})
            for(int pitch:new int[]{-150,-100,-75,75,100,150}) {
                var camera=turned(wrap,.31,pitch);
                var before=pose(camera);
                var point=MapRaster.unproject(SIZE,before,MID,MID);
                var pin=MapRaster.unproject(SIZE,before,MID+24,MID);
                assertNotNull(point);
                assertNotNull(pin);
                var original=MapRaster.screen(SIZE,before,pin[0],pin[1],63);
                camera.lookAt(point[0],point[1],animate);
                for(int frame=0;frame<60;frame++) {
                    camera.update(1./60,animate);
                    var shown=MapRaster.screen(SIZE,pose(camera),pin[0],pin[1],63);
                    assertEquals(original[0],shown[0],EPS,"pitch "+pitch);
                    assertEquals(original[1],shown[1],EPS);
                }
                assertFalse(camera.moving());
            }
    }

    @Test void nearbyAimsReachBothSidesOfTheBackMeridianWithoutAHalfTurn() {
        for(int sign:new int[]{-1,1}) for(int dx:new int[]{-9,9}) for(int dy:new int[]{-8,8}) {
            var camera=turned(true,0,sign*135);
            var point=MapRaster.unproject(SIZE,pose(camera),MID+dx,MID+dy);
            assertNotNull(point);
            assertTrue(Math.abs(point[0])>SIDE*.4);
            camera.lookAt(point[0],point[1],true);
            for(int frame=0;frame<80;frame++) {
                camera.update(1./60,true);
                assertTrue(Math.abs(camera.yaw())<Math.PI/2);
            }
            var projected=MapRaster.screen(SIZE,pose(camera),point[0],point[1],63);
            assertEquals(MID,projected[0],EPS);
            assertEquals(MID,projected[1],EPS);
        }
    }

    @Test void ordinaryFocusFaceButtonsAndPendingZoomKeepTheirTargets() {
        var camera=turned(true,0,120);
        camera.zoom(1,1,true);
        double goal=camera.targetSpan();
        camera.lookAt(camera.centerX(),camera.centerZ(),true);
        camera.update(1,true);
        assertEquals(goal,camera.span());
        camera.selectFace(4,false);
        assertEquals(4,camera.viewFace());
        assertEquals(0,camera.pitch(),EPS);
        camera.lookAt(SIDE*.45,300,false);
        assertTrue(Math.abs(camera.pitch())<Math.PI/2);
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(-8010,35,false);
        assertEquals(-8010,camera.centerX(),EPS);
        assertEquals(35,camera.centerZ(),EPS);
    }
}
