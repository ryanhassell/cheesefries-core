package org.realisticworldgen.planet;

import java.util.BitSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpringChunkGateTests {
    private static PlanetConfig config(int resolution,PlanetConfig.Topology topology) {
        return new PlanetConfig(4096,resolution,16,.90,.25,.45,96,topology,true);
    }

    @Test void everyRowAndInteriorCellCountsIncludingNegativeAndClampedEdges() {
        var random=new Random(847);
        for(int resolution:new int[]{32,63,256,521,1024}) {
            var grid=new PlanetGrid(config(resolution,PlanetConfig.Topology.BOUNDED));
            var mask=new BitSet(grid.count);
            for(int i=0;i<grid.count/13;i++) mask.set(random.nextInt(grid.count));
            for(int i=0;i<1024;i++) {
                int x=random.nextInt(-2070,2071),z=random.nextInt(-2070,2071);
                boolean expected=false;
                for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++)
                    expected|=mask.get(grid.cellAt(x+dx,z+dz));
                assertEquals(expected,HotSprings.intersectsChunk(grid,mask,x,z));
            }
        }
        var fine=new PlanetGrid(config(1024,PlanetConfig.Topology.BOUNDED));
        var only=new BitSet(fine.count);
        only.set(fine.cellAt(-8,-8));
        assertTrue(HotSprings.intersectsChunk(fine,only,-16,-16));
        assertFalse(HotSprings.intersectsChunk(fine,only,0,-16));
        assertFalse(HotSprings.intersectsChunk(fine,only,-16,0));
    }

    @Test void otherTopologiesAlwaysKeepTheExactPlacementPath() {
        for(var topology:new PlanetConfig.Topology[]{PlanetConfig.Topology.CUBE,PlanetConfig.Topology.WRAPPED}) {
            var grid=new PlanetGrid(config(32,topology));
            assertTrue(HotSprings.intersectsChunk(grid,null,2041,-2050));
            assertTrue(HotSprings.intersectsChunk(grid,new BitSet(),0,0));
        }
    }

    @Test void coldAndPlacedMasksKeepTheRunoffAndRejectDistantChunks() {
        var m=new PlanetModel(-8017371772679740918L,config(32,PlanetConfig.Topology.BOUNDED));
        var s=HotSprings.of(m);
        long before=m.fineErosion().tilesComputed();
        var pending=new BitSet(256*256);
        for(int i=0;i<256*256;i++) {
            if(s.mayClaimChunk((i%256-128)*16,(i/256-128)*16)) pending.set(i);
        }
        assertFalse(s.mayClaimChunk(-2048,-2048));
        assertTrue(s.mayClaimChunk(-880,192));
        assertFalse(m.landformsBuilt().contains("hot springs"));
        assertEquals(before,m.fineErosion().tilesComputed());

        var groups=s.groups();
        assertEquals(2,groups.size());
        assertEquals(447,groups.stream().mapToInt(HotSprings.Group::area).sum());
        assertNotNull(s.nearest(-880,207));
        assertFalse(s.mayClaimChunk(-2048,-2048));
        for(var g:groups) {
            for(int z=(int)Math.floor(g.minZ());z<=g.maxZ();z++)
                for(int x=(int)Math.floor(g.minX());x<=g.maxX();x++) {
                    if(s.nearest(x,z)==null) continue;
                    assertTrue(pending.get((z+2048)/16*256+(x+2048)/16));
                    assertTrue(s.mayClaimChunk(x&~15,z&~15));
                }
        }
    }
}
