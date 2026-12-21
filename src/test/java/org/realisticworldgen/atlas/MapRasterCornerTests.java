package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapRasterCornerTests {
    private static final int SIDE=16384;

    // Count real projections. Suppress the separate meridian and graticule strokes.
    private static final class Counted implements MapProjection.Surface {
        int calls;
        public int side() {return SIDE;}
        public boolean wrapsX() {return true;}
        public boolean wrapsZ() {return true;}
        public boolean latitudeLongitude() {return false;}
        public Vec3 direction(double x,double z) {calls++;return MapProjection.direction(x,z,SIDE);}
        public double[] world(Vec3 p) {return MapProjection.world(p,SIDE);}
    }

    private static MapRaster.Scene survey(boolean partial) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-8;z<8;z++) for(int x=-8;x<8;x++) {
            var sample=new AtlasSample(x*16+3,z*16+4,74+x,70,0xff558866,0xff669977,
                    "minecraft:plains",.6f,.4f,0,0,0,0,0,0,0,0,0);
            cells.add(new AtlasStore.Cell(sample,partial?1:256));
        }
        return new MapRaster.Scene(cells,List.of());
    }

    private static int[] draw(Counted surface,MapRaster.Scene scene,double yaw) {
        // Flat relief removes boundary walls, leaving just the mesh vertices.
        var c=new MapRaster.Camera(false,yaw,.1,1,0,0,SIDE,SIDE,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults().withRelief(0),4,surface);
        return MapRaster.render(512,c,scene);
    }

    @Test void eachSharedCornerIsProjectedOncePerPose() {
        var surface=new Counted();
        var scene=survey(false);
        var first=draw(surface,scene,0);
        assertEquals(17*17,surface.calls);
        var moved=draw(surface,scene,.3);
        assertEquals(2*17*17,surface.calls);
        assertFalse(Arrays.equals(first,moved));
        assertArrayEquals(first,draw(surface,scene,0));
    }

    @Test void partiallyExploredChunksHaveIndependentCorners() {
        var surface=new Counted();
        draw(surface,survey(true),0);
        // Isolated subpixel cells can also project a centre dot.
        assertTrue(surface.calls>=16*16*4);
    }
}
