package org.realisticworldgen.atlas;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasReveal.Region;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AtlasSharedRegionTests {
    private static AtlasReveal grant(Region... regions) {
        var out=new AtlasReveal();
        for(var r:regions) assertTrue(out.add(r));
        return out;
    }

    private static AtlasSample coast(int x,int z) {
        boolean wet=x>=4;
        return new AtlasSample(x,z,wet?63:85,wet?31:85,0,0,wet?"minecraft:ocean":"minecraft:plains",
                .3f,wet?.87f:.17f,0,0,0,0,0,0,0,0,wet?AtlasSample.WATER:0);
    }

    @Test void identicalCoverageGivesBothPlayersTheSameCoastAndPrecipitation() {
        var shared=grant(new Region(-1,5,9,15));
        var west=new Region(-1,0,3,4);
        var east=new Region(4,0,8,4);
        var first=AtlasReveal.union(shared,grant(west,east));
        var second=AtlasReveal.union(shared,grant(east,west));
        var cell=new Region(0,0,7,7);
        assertEquals(64,first.covered(cell));
        assertEquals(64,second.covered(cell));
        var a=AtlasReveal.window(List.of(),first,1024,3,64,64,AtlasSharedRegionTests::coast);
        var b=AtlasReveal.window(List.of(),second,1024,3,64,64,AtlasSharedRegionTests::coast);
        assertTrue(a.contains(new AtlasStore.Cell(coast(3,3),64)));
        assertEquals(a,b);
        assertFalse(shared.covers(3,3));
        assertFalse(shared.covers(4,3));
    }

    @Test void splittingARegionAcrossOwnersMatchesOneGrantOnNegativeChunks() {
        var cell=new Region(-8,-8,-1,-1);
        var north=grant(new Region(-8,-8,-1,-5));
        var south=grant(new Region(-8,-4,-1,-1));
        int[] centre=AtlasReveal.everything().representative(cell);
        assertArrayEquals(new int[]{-5,-5},centre);
        assertArrayEquals(centre,AtlasReveal.union(south,north).representative(cell));
        assertArrayEquals(centre,AtlasReveal.union(north,south).representative(cell));
        assertArrayEquals(new int[]{-5,-4},south.representative(cell));
    }

    @Test void partialGrantChoosesOnlyCoveredGroundAndNeverInventsACentre() {
        var cell=new Region(0,0,7,7);
        var east=new Region(6,3,6,3);
        var north=new Region(4,1,4,1);
        var sparse=grant(east,north);
        assertEquals(2,sparse.covered(cell));
        assertArrayEquals(new int[]{4,1},sparse.representative(cell));
        assertArrayEquals(new int[]{4,1},grant(north,east).representative(cell));
        assertNull(new AtlasReveal().representative(cell));
        assertArrayEquals(new int[]{3,4},grant(north,new Region(3,4,3,4)).representative(cell));
    }
}
