package org.realisticworldgen.atlas;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Vec3;

import static org.junit.jupiter.api.Assertions.*;

class GlobeReliefTests {
    private static final int SIZE=321, SIDE=4096, SEA=63;
    private static final MapRaster.Scene EMPTY=new MapRaster.Scene(List.of(),List.of());

    private static MapRaster.Camera camera(double yaw,double pitch,double relief) {
        return new MapRaster.Camera(false,yaw,pitch,1,0,0,SIDE,SIDE,SEA,
                MapRaster.Layer.RELIEF,MapStyle.defaults().withRelief(relief),2,MapProjection.bounded(SIDE));
    }

    // Synthetic range at longitude 45 degrees, exactly on the right cube fold
    // when looking down +Z. Its crest crosses the equator.
    private static GlobeChart ridge(int high) {
        int n=384;
        byte[] land=new byte[n*n];
        short[] heights=new short[n*n];
        Arrays.fill(land,(byte)1);
        Arrays.fill(heights,(short)(SEA+10));
        for(int z=160;z<224;z++) for(int x=224;x<256;x++) {
            int i=z*n+x;
            double distance=Math.hypot((x-239.5)/14.,(z-191.5)/30.);
            int h=(int)Math.round(high*Math.clamp(1.5-distance*1.5,0,1));
            heights[i]=(short)(SEA+Math.max(10,h));
            if(h>120) land[i]=6;
        }
        return new GlobeChart(SIDE,SEA,false,n,land,heights,List.of());
    }

    private static int[] draw(GlobeChart chart,MapRaster.Camera view) {
        return MapRaster.renderGlobe(SIZE,view,EMPTY,null,chart);
    }

    @Test void onlyHighTerrainLiftsTheSilhouetteAndItCanBeSwitchedOff() {
        var on=camera(0,0,1);
        var off=camera(0,0,0);
        int background=on.style().background();
        var low=draw(ridge(55),on);
        var chart=ridge(320);
        var high=draw(chart,on);
        var flat=draw(chart,off);
        int growth=0;
        for(int i=0;i<flat.length;i++) {
            assertEquals(flat[i]==background,low[i]==background);
            if(flat[i]!=background) assertNotEquals(background,high[i]);
            else if(high[i]!=background) {
                assertTrue(i%SIZE>SIZE/2);
                growth++;
            }
        }
        assertTrue(growth>25,"A high range should be visible against space");
    }

    @Test void pickingAndMarkersUseTheRaisedSurfaceAcrossTheEdge() {
        var view=camera(0,0,1);
        var chart=ridge(320);
        int[] flat=draw(chart,camera(0,0,0)),high=draw(chart,view);
        int bg=view.style().background(),picks=0;
        for(int x=SIZE/2;x<SIZE;x++) {
            int i=(SIZE/2)*SIZE+x;
            if(flat[i]!=bg||high[i]==bg) continue;
            double[] world=MapRaster.unproject(SIZE,view,x+.5,SIZE*.5,chart);
            assertNotNull(world,"An elevated point beyond the old edge must be selectable");
            double[] point=MapRaster.screen(SIZE,view,world[0],world[1],SEA+8,chart);
            assertEquals(x+.5,point[0],1);
            assertEquals(SIZE*.5,point[1],1);
            assertTrue(point[3]>0);
            picks++;
        }
        assertTrue(picks>=2);
        assertNull(MapRaster.unproject(SIZE,view,0,0,chart));
    }

    @Test void turningAcrossARidgeDoesNotOpenHolesInTheCube() {
        var chart=ridge(320);
        for(double yaw:new double[]{-.36,.01,.66,Math.PI-1e-4}) {
            var view=camera(yaw,.33,1);
            var flat=draw(chart,camera(yaw,.33,0));
            var high=draw(chart,view);
            for(int i=0;i<high.length;i++) if(flat[i]!=view.style().background())
                assertNotEquals(view.style().background(),high[i]);
        }
    }

    @Test void terracesFollowHighGroundAndStopAtTheSixthStep() {
        for(int h:new int[]{94,95,130,131,167,203,239,275,380}) {
            byte[] land=new byte[32*32];
            short[] heights=new short[land.length];
            Arrays.fill(land,(byte)6);
            Arrays.fill(heights,(short)(SEA+h));
            var chart=new GlobeChart(SIDE,SEA,false,32,land,heights,List.of());
            var mesh=GlobeRelief.of(chart,1);
            int steps=0;
            for(int contour:new int[]{95,131,167,203,239,275}) if(h>=contour) steps++;
            double radius=1+steps*.015;
            assertEquals(radius,mesh.point(new Vec3(0,0,1)).z(),1e-9,"height "+h);
            assertEquals(radius,mesh.point(new Vec3(1,0,1)).x(),1e-9,"fold at "+h);
        }
    }

    @Test void highTerrainHasNoStampedMountainSymbols() {
        byte[] land=new byte[64*64];
        Arrays.fill(land,(byte)6);
        var art=new GlobePaint(land,64);
        for(int y=0;y<GlobePaint.WIDTH/2;y++) for(int x=0;x<GlobePaint.WIDTH;x++)
            assertEquals(0xffe1c68b,art.decorate(0xffe1c68b,x,y,false));
    }
}
