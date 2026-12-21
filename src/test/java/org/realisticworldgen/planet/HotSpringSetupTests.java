package org.realisticworldgen.planet;

import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HotSpringSetupTests {
    private static PlanetModel fixture() {
        return new PlanetModel(-848,new PlanetConfig(4096,32,16,.90,.25,.45,96,PlanetConfig.Topology.BOUNDED,true));
    }

    @Test void distantBiomeReadSkipsPlacementButVentAndWaterStillResolve() {
        var m=fixture();
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses(),tiles=m.fineErosion().tilesComputed();
        var springs=HotSprings.of(m);
        assertNull(springs.nearest(-2000,-2000));
        assertFalse(springs.claims(-2000,-2000));
        assertFalse(springs.bathing(-2000,-2000,100));
        assertFalse(m.landformsBuilt().contains("hot springs"));
        assertEquals(tiles,m.fineErosion().tilesComputed());
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());

        var g=springs.nearest(-848,-1520);
        assertNotNull(g);
        assertTrue(m.landformsBuilt().contains("hot springs"));
        assertSame(springs,m.hotSprings());
        assertSame(g,springs.groups().getFirst());
        assertEquals(5,g.pools().size());
        assertEquals(136,g.area());
        assertEquals(HotSprings.Kind.VENT,springs.kind(g,g.x(),g.z()));
        for(var pool:g.pools()) for(long column:pool.water()) {
            int x=(int)(column>>32),z=(int)column;
            assertTrue(springs.claims(x,z));
            assertTrue(springs.bathing(x+.5,z+.5,pool.level()));
        }
    }

    @Test void coldLookupIncludesTheFarCornerOfARunoffCluster() {
        var m=new PlanetModel(-8017371772679740918L,
                new PlanetConfig(4096,32,16,.90,.25,.45,96,PlanetConfig.Topology.BOUNDED,true));
        var springs=HotSprings.of(m);
        assertFalse(springs.claims(-2000,-2000));
        assertFalse(m.landformsBuilt().contains("hot springs"));
        var cluster=springs.nearest(-880,207);
        assertNotNull(cluster);
        assertEquals(-912,cluster.x());
        assertEquals(112,cluster.z());
        assertEquals(2,springs.groups().size());
        assertEquals(447,springs.groups().stream().mapToInt(HotSprings.Group::area).sum());
        assertEquals(8,springs.groups().stream().flatMap(g->g.pools().stream()).filter(HotSprings.Pool::bead).count());
    }

    @Test void coldReadersAndPlacementShareTheSameGroup() throws Exception {
        var m=fixture();
        var start=new CyclicBarrier(3);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var local=pool.submit(()->{start.await();return HotSprings.of(m).nearest(-848,-1520);});
            var remote=pool.submit(()->{start.await();return HotSprings.of(m).nearest(-2000,-2000);});
            start.await();
            assertSame(m.hotSprings().groups().getFirst(),local.get());
            assertNull(remote.get());
            assertSame(m.hotSprings(),HotSprings.of(m));
        }
    }

    @Test void sourceBoundsIncludeVolcanicFlanksRunoffAndOuterRims() {
        var grid=new PlanetGrid(PlanetConfig.Size.MEDIUM.config());
        var e=new Volcanoes.Edifice(0,Volcanoes.Kind.STRATO,Volcanoes.Setting.ARC,0,10,-20,256,200,50,
                1,1,0,0,0,0,0,.4,.9,0,false,0,0,0,847);
        var mask=HotSprings.possible(grid,List.of(grid.cellAt(4096,-4096)),List.of(e));
        for(int sign:new int[]{-1,1}) {
            assertTrue(mask.get(grid.cellAt(10+sign*470,-20)));
            assertTrue(mask.get(grid.cellAt(10,-20+sign*470)));
            assertTrue(mask.get(grid.cellAt(4160+sign*240,-4032+sign*240)));
        }
        assertFalse(mask.get(grid.cellAt(10000,10000)));
        for(var t:List.of(PlanetConfig.Topology.WRAPPED,PlanetConfig.Topology.CUBE)) {
            var other=new PlanetGrid(new PlanetConfig(4096,32,16,.90,.25,.45,96,t,true));
            assertNull(HotSprings.possible(other,List.of(),List.of(e)));
        }
    }
}
