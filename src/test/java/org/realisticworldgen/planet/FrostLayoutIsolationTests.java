package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrostLayoutIsolationTests {
    private static PlanetConfig config(PlanetConfig.Topology topology) {
        return new PlanetConfig(4096,32,8,.55,.25,.45,63,topology,true,.25,0);
    }

    @Test void foreignIdZeroCannotDisplaceLocalFrostFieldsAndAliasesReuseGround() {
        var wrapped=new PlanetModel(847,config(PlanetConfig.Topology.WRAPPED));
        var cube=new PlanetModel(848,config(PlanetConfig.Topology.CUBE));
        var p=PatternedGround.of(wrapped);
        var otherP=PatternedGround.of(cube);
        var t=Thermokarst.of(cube);
        var otherT=Thermokarst.of(wrapped);
        var ownP=p.fields().getFirst();
        var ownT=t.fields().getFirst();
        var foreignP=otherP.fields().getFirst();
        var foreignT=otherT.fields().getFirst();
        assertEquals(ownP.id(),foreignP.id());
        assertEquals(ownT.id(),foreignT.id());
        assertNotEquals(ownP,foreignP);
        assertNotEquals(ownT,foreignT);

        assertSame(foreignP,p.layout(foreignP).field);
        assertSame(foreignT,t.layout(foreignT).field);
        assertSame(ownP,p.layout(ownP).field);
        assertSame(ownT,t.layout(ownT).field);
        assertSame(p.layout(ownP),p.layout(ownP));
        assertSame(t.layout(ownT),t.layout(ownT));

        // Query the image first on WRAPPED and the real north-face column first on CUBE.
        int x=-1398,z=1362,copyZ=z-4096;
        assertEquals(wrapped.column(x,z),wrapped.column(x,copyZ));
        var polygon=p.ground(x,copyZ);
        assertNotNull(polygon);
        assertSame(polygon,p.ground(x,z));
        assertSame(ownP,p.field(x,copyZ));
        assertTrue(p.claims(x,polygon.surface(),copyZ));
        assertTrue(p.touches(x&~15,copyZ&~15));

        int ax=-5050,az=-2787;
        var real=new CubeSeams(4096).block(ax,az);
        assertEquals(-1310,real.x());
        assertEquals(-5050,real.z());
        assertEquals(cube.column(real.x(),real.z()),cube.column(ax,az));
        var thaw=t.ground(real.x(),real.z());
        assertNotNull(thaw);
        assertSame(thaw,t.ground(ax,az));
        assertSame(ownT,t.field(ax,az));
        assertTrue(t.claims(ax,thaw.surface(),az));
        assertTrue(t.touches(ax&~15,az&~15));
    }

    @Test void gatesAndPointLookupsAgreeWithTheCubeAcrossEveryEdge() {
        var grid=new PlanetGrid(config(PlanetConfig.Topology.CUBE));
        var seams=new CubeSeams(4096);
        for(int f=0;f<6;f++) for(int edge=0;edge<4;edge++) {
            int x=(int)CubeAtlas.originX(4096,f)+(edge==CubeAtlas.WEST?-1:edge==CubeAtlas.EAST?4096:1901);
            int z=(int)CubeAtlas.originZ(4096,f)+(edge==CubeAtlas.NORTH?-1:edge==CubeAtlas.SOUTH?4096:2097);
            var point=seams.block(x,z);
            assertEquals(CubeSeams.pack(point.x(),point.z()),grid.canonicalColumn(x,z));
            var chunk=seams.chunk(x>>4,z>>4);
            assertEquals(CubeSeams.pack(chunk.x()*16,chunk.z()*16),grid.canonicalChunkOrigin(x&~15,z&~15));
        }
    }

    @Test void wrappedCopiesAndBoundedOutsideCoordinatesStayDistinctWhereRequired() {
        var bounded=new PlanetGrid(config(PlanetConfig.Topology.BOUNDED));
        var wrapped=new PlanetGrid(config(PlanetConfig.Topology.WRAPPED));
        for(int offset:new int[]{-8192,-4096,0,4096,8192}) {
            int x=-2048+offset,z=2047-offset;
            assertEquals(CubeSeams.pack(x,z),bounded.canonicalColumn(x,z));
            assertEquals(CubeSeams.pack(-2048,2047),wrapped.canonicalColumn(x,z));
            assertEquals(CubeSeams.pack(-2048,2032),wrapped.canonicalChunkOrigin(x&~15,z&~15));
        }
    }
}
