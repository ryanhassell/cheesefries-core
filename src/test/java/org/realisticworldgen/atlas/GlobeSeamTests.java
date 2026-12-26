package org.realisticworldgen.atlas;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GlobeSeamTests {
    private static final int SIDE=16384, SIZE=512;
    private static final MapRaster.Scene EMPTY=new MapRaster.Scene(List.of(),List.of());

    // A high terrace straddles the closing meridian. Its flanks run exactly
    // down the diagonals of the polar faces, through the centres of texels.
    private static GlobeChart ridge() {
        int n=384;
        byte[] land=new byte[n*n];
        short[] height=new short[n*n];
        Arrays.fill(land,(byte)6);
        for(int i=0;i<height.length;i++) {
            int x=i%n;
            height[i]=(short)(63+(x<n/8||x>=7*n/8?265:120));
        }
        return new GlobeChart(SIDE,63,true,n,land,height,List.of());
    }

    private static MapCamera pole(boolean viaWest,int face) {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        if(viaWest) camera.selectFace(1,false);
        camera.selectFace(5,false);
        camera.selectFace(face,false);
        return camera;
    }

    private static int[] paint(MapCamera camera,GlobeChart chart) {
        var view=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4);
        return MapRaster.renderGlobe(SIZE,view,EMPTY,null,chart);
    }

    @Test void oppositeRoutesToTheSamePoleAgreeAtBothSheetResolutions() {
        var chart=ridge();
        for(int face:new int[]{2,3}) {
            var east=pole(false,face);
            var west=pole(true,face);
            assertEquals(2*Math.PI,west.yaw()-east.yaw(),1e-14);
            for(double zoom:new double[]{1.35,2.2}) {
                double span=SIDE*MapCamera.SPAN_AT_UNIT_ZOOM/zoom;
                east.zoomTo(span,false);
                west.zoomTo(span,false);
                int[] reference=paint(east,chart);
                assertArrayEquals(reference,paint(west,chart),"face "+face+", zoom "+zoom);
                var turned=pole(true,face);
                turned.zoomTo(span,false);
                turned.drag(.25,0,SIZE,1);
                assertFalse(Arrays.equals(reference,paint(turned,chart)));
            }
        }
    }

    @Test void aSharedCliffCourseKeepsItsOwnInkWithoutSwallowingThePreviousCourse() {
        int edge=GlobePaint.cliff(.4,1,-.4,3);
        assertEquals(edge,GlobePaint.cliff(.4,1,-.4,Math.nextDown(3.0)));
        assertNotEquals(edge,GlobePaint.cliff(.4,1,-.4,3-1e-7));
    }
}
