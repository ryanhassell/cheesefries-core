package org.realisticworldgen.atlas;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GlobeInkFootprintTests {
    // The (385,161) mark just west of the +Z/+X fold covers these cells on
    // the 384-square chart. Height is held flat to isolate material support.
    private static final int SIDE=8192, N=384;

    private static GlobeChart field(int kind,int x,int y,int other) {
        byte[] land=new byte[N*N];
        Arrays.fill(land,(byte)kind);
        land[y*N+x]=(byte)other;
        short[] h=new short[N*N];
        Arrays.fill(h,(short)81);
        return new GlobeChart(SIDE,63,true,N,land,h,List.of());
    }

    private static int sample(GlobeChart chart,double zoom,int x,int y) {
        int width=zoom<1.75?640:1280;
        var ray=MapProjection.direction(((x+.5)/width-.5)*SIDE,((y+.5)/(width/2)-.5)*SIDE,SIDE);
        var camera=new MapRaster.Camera(false,0,0,zoom,0,0,SIDE,SIDE,63,
                MapRaster.Layer.RELIEF,MapStyle.defaults(),2,MapProjection.wrapped(SIDE));
        return new GlobeChartInk(chart,camera).paint(ray.x(),ray.y(),ray.z(),4);
    }

    @Test void overviewDuneCannotOverwriteIce() {
        var desert=field(3,233,196,3);
        int ground=GlobePaint.pigment(3,18);
        assertNotEquals(ground,sample(desert,1,389,163));
        var edge=field(3,233,196,5);
        assertEquals(GlobePaint.pigment(5,18),sample(edge,1,389,163));
        // Whole stamp rejected. No detached remainder on the adjacent sand.
        assertNotEquals(ground,sample(desert,1,391,164));
        assertEquals(ground,sample(edge,1,391,164));
    }

    @Test void fineSheetChecksBothHalvesOfTheTreeTip() {
        int forest=GlobePaint.pigment(4,18);
        var plain=field(4,234,194,4);
        assertEquals(forest,sample(plain,1.7499,390,161));
        assertNotEquals(forest,sample(plain,1.75,780,323));
        // The overview centre is in row 193, the lower subpixel in 194.
        var ice=field(4,234,194,5);
        assertEquals(GlobePaint.pigment(5,18),sample(ice,1.75,780,323));
        assertEquals(forest,sample(ice,2.2,780,322));
        var ridge=field(4,234,194,6);
        assertEquals(forest,sample(ridge,2.2,780,322));
        assertEquals(sample(plain,2.2,780,322),sample(field(4,234,194,1),2.2,780,322));
    }
}
