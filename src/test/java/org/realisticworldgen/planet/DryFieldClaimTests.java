package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DryFieldClaimTests {
    @Test void emptyFieldsDoNotSampleTerrainForBiomeQueries() {
        var m=new PlanetModel(-8017371772679740918L,
                new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var g=m.gypsumDunes();
        var s=m.salars();
        var y=m.yardangs();
        assertTrue(g.fields().isEmpty()&&s.fields().isEmpty()&&y.fields().isEmpty());
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses(),tiles=m.fineErosion().tilesComputed();
        for(int height=-62;height<=318;height+=4) {
            assertFalse(g.claims(-30,height,2));
            assertFalse(s.claims(-30,height,2));
            assertFalse(y.claims(-30,height,2));
        }
        assertEquals(tiles,m.fineErosion().tilesComputed());
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());
    }

    @Test void coarseRejectionUsesTheSameCellAsTheField() {
        for(var topology:PlanetConfig.Topology.values()) for(int side:new int[]{4096,4128,65536})
            for(int n:new int[]{32,47,512}) {
                var grid=new PlanetGrid(new PlanetConfig(side,n,16,.60,1,.45,63,topology,true));
                for(int face=0;face<grid.config.faces();face++) {
                    int ox=grid.config.faces()==1?-side/2:(int)CubeAtlas.originX(side,face);
                    int oz=grid.config.faces()==1?-side/2:(int)CubeAtlas.originZ(side,face);
                    int[] offsets={-1,0,1,side/n-1,side/n,side/2,side-1,side,side+1};
                    for(int dx:offsets) for(int dz:offsets) {
                        int x=ox+dx,z=oz+dz;
                        var p=grid.facePoint(x,z);
                        int gx=(int)Math.round((p.u()+1)*n*.5-.5),gz=(int)Math.round((p.v()+1)*n*.5-.5);
                        assertEquals(grid.index(p.face(),gx,gz),grid.cellAt(x,z));
                    }
                }
            }
    }

    @Test void ditherAloneCannotCreateSurfaceCover() {
        assertTrue(1.5*Salars.CLAIM_DITHER<Salars.CLAIM);
        assertTrue(1.5*Yardangs.CLAIM_DITHER<Yardangs.CLAIM);
    }
}
