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

    @Test void rearPinsLeaveRaisedFrontPinsAndPixelsAlone() {
        byte[] land=new byte[32*32];
        short[] heights=new short[land.length];
        Arrays.fill(land,(byte)6);
        Arrays.fill(heights,(short)(SEA+320));
        var chart=new GlobeChart(SIDE,SEA,false,32,land,heights,List.of());
        var view=camera(0,0,1);
        var front=new java.util.ArrayList<MapRaster.Marker>();
        var mixed=new java.util.ArrayList<MapRaster.Marker>();
        for(int z=-336;z<=336;z+=96) for(int x=-336;x<=336;x+=96) {
            int rear=x<0?x+SIDE/2:x-SIDE/2;
            assertEquals(1,MapRaster.screen(SIZE,view,x,z,SEA,chart)[3]);
            assertEquals(0,MapRaster.screen(SIZE,view,rear,z,SEA,chart)[3]);
            var pin=new MapRaster.Marker(x,z,0xff006699,MapRaster.Marker.Shape.WAYPOINT,0);
            front.add(pin);
            mixed.add(pin);
            mixed.add(new MapRaster.Marker(rear,z,0xffff0044,MapRaster.Marker.Shape.SPAWN,0));
        }
        int[] expected=MapRaster.renderGlobe(SIZE,view,new MapRaster.Scene(List.of(),front),null,chart);
        assertFalse(Arrays.equals(draw(chart,view),expected));
        assertArrayEquals(expected,MapRaster.renderGlobe(SIZE,view,new MapRaster.Scene(List.of(),mixed),null,chart));
    }

    @Test void markerProjectionMatchesFullTerraceScanInsideAndBeyondCube() {
        var chart=ridge(320);
        var terrain=GlobeRelief.of(chart,1);
        var ray=new Vec3(0,0,-1);
        int beyond=0;
        for(double zoom:new double[]{1,1.75,2.15}) {
            var view=new MapRaster.Camera(false,0,0,zoom,0,0,SIDE,SIDE,SEA,
                    MapRaster.Layer.RELIEF,MapStyle.defaults().withRelief(1),2,MapProjection.bounded(SIDE));
            double scale=SIZE*MapCamera.GLOBE_SCALE*zoom;
            for(int x:new int[]{-2048,-1536,-512,0,448,480,496,512,528,544,576,1536,2047})
                for(int z:new int[]{-2048,-192,0,192,2047}) {
                    var point=terrain.point(view.surface().direction(x,z));
                    var origin=point.subtract(ray.scale(4));
                    // Looking straight down -Z, the front slab is at Z=1. Run the
                    // complete pre-shortcut mesh query even for a hidden anchor.
                    boolean inside=Math.abs(point.x())<=1&&Math.abs(point.y())<=1;
                    double t=terrain.hit(origin,ray,inside?origin.z()-1:Double.POSITIVE_INFINITY,false);
                    boolean visible=t>=4-1e-8;
                    if(!inside&&visible)beyond++;
                    assertArrayEquals(new double[]{SIZE*.5+point.x()*scale,SIZE*.5-point.y()*scale,
                            point.z(),visible?1:0},MapRaster.screen(SIZE,view,x,z,SEA,chart));
                }
        }
        assertTrue(beyond>0);
    }

    @Test void groupedHitsMatchTheTileScanAcrossTerracesGapsAndPartialRows() {
        int n=96;
        byte[] land=new byte[n*n];
        short[] h=new short[n*n];
        for(int z=0;z<n;z++) for(int x=0;x<n;x++) {
            int i=z*n+x;
            land[i]=(byte)((x/8+z/12)%5==0?0:6);
            h[i]=(short)(SEA+95+36*((x/7+z/9)%6));
        }
        var chart=new GlobeChart(SIDE,SEA,true,n,land,h,List.of());
        int hits=0,misses=0;
        for(double amount:new double[]{1,2}) {
            var mesh=GlobeRelief.of(chart,amount);
            for(double yaw:new double[]{0,.66,Math.PI/4,Math.PI-1e-8}) {
                double pitch=yaw==0?0:yaw>.9?1.54:-.33;
                Vec3 ray=MapCamera.unrotate(new Vec3(0,0,-1),yaw,pitch);
                for(double x:new double[]{-1.17,-1,-.999999999,-.5,0,.5,1,1.09,1.17})
                    for(int y=-10;y<=10;y+=2) {
                        Vec3 origin=MapCamera.unrotate(new Vec3(x,y*.125,4),yaw,pitch);
                        double full=mesh.hit(origin,ray,Double.POSITIVE_INFINITY,false);
                        if(Double.isFinite(full)) hits++; else misses++;
                        assertEquals(Double.doubleToRawLongBits(full),
                                     Double.doubleToRawLongBits(mesh.hit(origin,ray,Double.POSITIVE_INFINITY)));
                        for(double limit:new double[]{3,Math.nextUp(full)}) {
                            double expected=mesh.hit(origin,ray,limit,false);
                            assertEquals(Double.doubleToRawLongBits(expected),
                                         Double.doubleToRawLongBits(mesh.hit(origin,ray,limit)));
                        }
                    }
            }
        }
        assertTrue(hits>0&&misses>0);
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
            double rise=steps*.015;
            assertEquals(1+rise,mesh.point(new Vec3(0,0,1)).z(),1e-9,"height "+h);
            assertEquals(1+rise/Math.sqrt(2),mesh.point(new Vec3(1,0,1)).x(),1e-9,"fold at "+h);
            assertEquals(1+rise/Math.sqrt(3),mesh.point(new Vec3(1,1,1)).z(),1e-9,"corner at "+h);
        }
    }

    @Test void eachCapCentreRisesTheSameDistanceEvenOnFoldsAndAtCorners() {
        byte[] land=new byte[32*32];
        short[] heights=new short[land.length];
        Arrays.fill(land,(byte)6);
        Arrays.fill(heights,(short)(SEA+320));
        var chart=new GlobeChart(SIDE,SEA,false,32,land,heights,List.of());
        for(double amount:new double[]{.5,1,2}) {
            var mesh=GlobeRelief.of(chart,amount);
            double expected=Math.min(.17,.09*amount);
            for(int face=0;face<6;face++) for(int u=-4;u<=4;u++) for(int v=-4;v<=4;v++) {
                // These exact quarter-face coordinates coincide with terrace centres.
                var normal=MapProjection.faceNormal(face);
                var base=normal.add(org.realisticworldgen.planet.CubeProjection.tangent(face,u*.25,v*.25));
                var displacement=mesh.point(base).subtract(base);
                assertEquals(expected,Math.sqrt(displacement.dot(displacement)),1e-9);
                assertEquals(expected,displacement.dot(base.normalized()),1e-9);
            }
            // Every point within one cap still lies on its flat top.
            var mid=new Vec3(.75,0,1);
            assertEquals(mesh.point(mid).z(),mesh.point(new Vec3(.76,.01,1)).z(),1e-9);
        }
    }

    @Test void highTerrainHasNoStampedMountainSymbols() {
        byte[] land=new byte[64*64];
        Arrays.fill(land,(byte)6);
        var art=new GlobePaint(land,64);
        for(int y=0;y<GlobePaint.WIDTH/2;y++) for(int x=0;x<GlobePaint.WIDTH;x++)
            assertEquals(0xffe1c68b,art.decorate(0xffe1c68b,x,y,false,true));
    }
}
