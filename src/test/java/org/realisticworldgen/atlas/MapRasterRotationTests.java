package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CubeProjection;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapRasterRotationTests {
    @Test void rotatedSilhouetteMatchesPickingAtEveryTexelCentre() {
        // No graticule, edge meridian or raised terrain on this bare six-face cube.
        var surface=MapProjection.cube(16384,new MapProjection.CubeLayout() {
            public CubeProjection.FacePoint locate(double x,double z) {throw new AssertionError();}
            public double[] block(CubeProjection.FacePoint p) {return new double[]{p.u(),p.v()};}
        });
        var scene=new MapRaster.Scene(List.of(),List.of());
        var style=MapStyle.defaults();
        for(int size:new int[]{64,111}) for(double zoom:new double[]{MapCamera.MIN_GLOBE_ZOOM,1,MapCamera.SWITCH_ZOOM})
            for(double[] pose:new double[][]{{0,0},{Math.PI/2,0},{Math.PI/4,Math.atan(Math.sqrt(2))},
                    {-2.4,-1.1},{.5,Math.PI/2},{3.7,2.8},
                    // Parallel rows, both sides of the slab epsilon, and opposite face order.
                    {.72,0},{.72,9e-13},{.72,-1.1e-12},{9e-13,.32},{-1.1e-12,.32},
                    // The grazing scanline uses the stable face when either or both other axes skim an edge.
                    {1e-7,.32},{-1e-5,-.32},{.7,1e-5},{-.7,-1e-7},{1e-5,1e-7},
                    {Math.PI/2-1e-5,.21},{.55,Math.PI/2-1e-5},{-.34,-Math.PI/2+1e-7},
                    {Math.PI/2+9e-13,.32},{Math.PI/2-1.1e-12,.32},{-.75*Math.PI,-.7}}) {
                var view=new MapRaster.Camera(false,pose[0],pose[1],zoom,0,0,16384,
                        16384,63,MapRaster.Layer.RELIEF,style,0,surface);
                int[] pixels=MapRaster.render(size,view,scene);
                for(int y=0;y<size;y++) for(int x=0;x<size;x++) {
                    boolean hit=MapRaster.unproject(size,view,x+.5,y+.5)!=null;
                    assertEquals(hit,pixels[y*size+x]!=style.background());
                }
            }
    }
}
