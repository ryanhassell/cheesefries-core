package org.realisticworldgen.atlas;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GlobeLakeInkTests {
    private static final int SIDE=16384,N=384;

    // A lake at the edge of the cold land. Only the last half of the
    // (309,146) ocean swell crosses into the lake on the detailed sheet.
    private static GlobeChart field(int firstRow) {
        byte[] land=new byte[N*N];
        short[] height=new short[land.length];
        for(int i=0;i<land.length;i++) {
            int x=i%N,z=i/N;
            land[i]=(byte)(z<firstRow?0:x>=181&&x<195&&z<194?2:5);
            height[i]=(short)(land[i]==0?25:land[i]==2?71:86);
        }
        return new GlobeChart(SIDE,63,true,N,land,height,List.of());
    }

    private static MapRaster.Camera view(double zoom) {
        return new MapRaster.Camera(false,0,0,zoom,0,0,SIDE,SIDE,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),2,MapProjection.wrapped(SIDE));
    }

    @Test void oceanStrokeCannotDarkenTheLakeInTheProjectedFrame() {
        var chart=field(182);
        var camera=view(2.2);
        var page=MapRaster.renderGlobe(512,camera,new MapRaster.Scene(List.of(),List.of()),null,chart);
        var hit=MapRaster.unproject(512,camera,228.5,224.5,chart);
        assertNotNull(hit);
        int x=(int)((hit[0]/SIDE+.5)*N),z=(int)((hit[1]/SIDE+.5)*N);
        assertEquals(182,z);
        assertEquals(2,chart.land()[z*N+x]);
        assertEquals(GlobePaint.pigment(2,8),page[224*512+228]);
    }

    private static int texel(GlobeChartInk pen,int col,int row) {
        var ray=MapProjection.direction(((col+.5)/1280-.5)*SIDE,((row+.5)/640-.5)*SIDE,SIDE);
        return pen.paint(ray.x(),ray.y(),ray.z(),4);
    }

    @Test void aLakeInWoodlandDoesNotLeaveAHalfPrintedTreeTip() {
        // Same location as the snow-line check in GlobeInkFootprintTests.
        byte[] land=new byte[N*N];
        short[] height=new short[N*N];
        java.util.Arrays.fill(land,(byte)4);
        java.util.Arrays.fill(height,(short)81);
        land[194*N+233]=land[194*N+234]=2;
        var lake=new GlobeChart(SIDE,63,true,N,land,height,List.of());
        var pen=new GlobeChartInk(lake,new MapRaster.Camera(false,0,0,2.2,0,0,SIDE,SIDE,63,
                MapRaster.Layer.RELIEF,MapStyle.defaults().withOverlays(true,false,false),2,MapProjection.wrapped(SIDE)));
        assertEquals(GlobePaint.pigment(2,18),texel(pen,780,323));
        assertEquals(GlobePaint.pigment(4,18),texel(pen,780,322));
    }

    @Test void rejectTheWholeCrossingButKeepTheSameSwellAtSea() {
        var lake=field(182);
        var sea=field(N);
        int ocean=GlobePaint.pigment(0,-38);
        var close=new GlobeChartInk(lake,view(1.75));
        // The overview centre is in ocean row 181. The lower half is in row 182.
        assertEquals(ocean,texel(close,625,302));
        assertEquals(GlobePaint.pigment(2,8),texel(close,625,303));
        assertEquals(ocean,texel(new GlobeChartInk(sea,view(1.74)),625,303));
        var open=new GlobeChartInk(sea,view(1.75));
        assertNotEquals(ocean,texel(open,625,302));
        assertNotEquals(ocean,texel(open,625,303));
    }
}
