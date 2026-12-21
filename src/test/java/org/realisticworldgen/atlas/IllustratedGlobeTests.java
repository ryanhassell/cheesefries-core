package org.realisticworldgen.atlas;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IllustratedGlobeTests {
    private static final int SIDE=16384, SIZE=320, MID=SIZE/2, LEVEL=4, STEP=1<<LEVEL;
    private static final MapStyle STYLE=MapStyle.defaults();
    private static final MapRaster.Scene EMPTY=new MapRaster.Scene(List.of(),List.of());

    private static MapRaster.Camera view(boolean regional,double yaw,double pitch,MapRaster.Layer layer) {
        return new MapRaster.Camera(regional,yaw,pitch,1,0,0,SIDE,SIDE,63,layer,STYLE,LEVEL,MapProjection.wrapped(SIDE));
    }

    // Two uniform fields of forest and ocean. Only the origin and wrap meridians are shores.
    private static MapRaster.Scene fields(boolean gap,int hiddenFloor) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-32;z<32;z++) for(int x=-32;x<32;x++) {
            if(gap&&x>=-4&&x<4&&z>=-4&&z<4) continue;
            boolean sea=x>=0;
            int flags=sea?AtlasSample.WATER:0;
            var sample=new AtlasSample(x*STEP,z*STEP,sea?63:110,sea?hiddenFloor:110,
                    sea?0xff356b92:0xff739357,sea?0xff4a809a:0xff87aa62,
                    sea?"minecraft:ocean":"minecraft:forest",0,0,0,0,0,0,0,0,0,0,flags);
            cells.add(new AtlasStore.Cell(sample,STEP*STEP));
        }
        return new MapRaster.Scene(cells,List.of());
    }

    private static MapRaster.Camera close(double yaw,double pitch) {
        return new MapRaster.Camera(false,yaw,pitch,1.75,0,0,SIDE,SIDE,63,MapRaster.Layer.RELIEF,
                STYLE,LEVEL,MapProjection.wrapped(SIDE));
    }

    @Test void closeFieldsCarryTheirOwnMarksThroughAHalfTurn() {
        var scene=fields(false,63);
        int[] far=MapRaster.render(SIZE,view(false,0,0,MapRaster.Layer.RELIEF),scene);
        int[] front=MapRaster.render(SIZE,close(0,0),scene);
        // This pair of camera angles rolls the visible face by 180 degrees without changing
        // the viewing direction. The same geographic point lands at the opposite pixel.
        int[] rolled=MapRaster.render(SIZE,close(Math.PI,Math.PI),scene);
        int[] region=MapRaster.render(SIZE,view(true,0,0,MapRaster.Layer.RELIEF),scene);
        for(int side:new int[]{-1,1}) {
            int changed=0,mismatches=0;
            for(int y=MID-48;y<MID+48;y++) for(int d=36;d<68;d++) {
                int i=y*SIZE+MID+side*d;
                // Interior only. Neither slopes, coast ink nor cube edges can supply the variation.
                assertEquals(far[i],far[i+7*SIZE],"overview should have no trees or waves");
                if(front[i]!=front[i+7*SIZE]) changed++;
                if(front[i]!=rolled[front.length-1-i]) mismatches++;
                assertEquals(region[MID*SIZE+MID+side*48],region[i],"regional field acquired globe ink");
            }
            String field=side<0?"land":"water";
            assertTrue(changed>24,field+" field lacks visible interior detail");
            assertTrue(4*mismatches<changed,field+" detail moved relative to the surface");
        }
    }

    @Test void hiddenDepthAndUnvisitedNeighboursCannotPaintTheSurveyGap() {
        var camera=view(false,0,0,MapRaster.Layer.RELIEF);
        int[] empty=MapRaster.render(SIZE,camera,EMPTY);
        int[] redacted=MapRaster.render(SIZE,camera,fields(true,63));
        assertArrayEquals(redacted,MapRaster.render(SIZE,camera,fields(true,-50)),
                "unknown ocean floor influenced the illustration");
        int[] complete=MapRaster.render(SIZE,camera,fields(false,63));
        for(int y=MID-10;y<MID+10;y++) for(int x=MID-20;x<MID+20;x++) {
            int i=y*SIZE+x;
            assertEquals(empty[i],redacted[i],"ink crossed the unsurveyed window");
            assertNotEquals(empty[i],complete[i],"control window was never visible");
        }
    }

    @Test void joinedCellsCoverTheFoldAndWrapWithoutEnlargingTheSilhouette() {
        var scene=fields(false,63);
        for(double yaw:new double[]{Math.PI/4,Math.PI}) {
            var camera=view(false,yaw,.24,MapRaster.Layer.RELIEF);
            int[] ink=MapRaster.render(SIZE,camera,scene);
            int[] bare=MapRaster.render(SIZE,camera,EMPTY);
            // The biome layer has the same raised mesh. A bare unit cube alone would
            // incorrectly classify the edge of elevated land as sky.
            int[] mesh=MapRaster.render(SIZE,view(false,yaw,.24,MapRaster.Layer.BIOME),scene);
            int sky=0;
            for(int i=0;i<mesh.length;i++) if(mesh[i]==STYLE.background()) {
                assertEquals(mesh[i],ink[i],"globe decoration escaped into sky");
                sky++;
            }
            assertTrue(sky>SIZE,"expected a visible margin of sky");
            for(int y=MID-32;y<MID+32;y++) {
                int checked=0;
                for(int x=MID-2;x<MID+2;x++) {
                    int i=y*SIZE+x;
                    assertNotEquals(STYLE.background(),ink[i]);
                    // The dashed wrap meridian is shared ink, even with the grid disabled.
                    // Exclude only its footprint confirmed by both control renders.
                    if(bare[i]==STYLE.edge()&&mesh[i]==STYLE.edge()) continue;
                    assertNotEquals(bare[i],ink[i],"unpainted seam between surveyed neighbours");
                    checked++;
                }
                assertTrue(checked>=2,"meridian obscured the seam probes");
            }
        }
    }
}
