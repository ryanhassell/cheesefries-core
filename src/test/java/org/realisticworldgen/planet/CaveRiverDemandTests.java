package org.realisticworldgen.planet;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverDemandTests {
    private static CaveRivers sparse(PlanetConfig.Topology topology) {
        return new PlanetModel(847,new PlanetConfig(10240,32,8,.9,1,.45,63,topology,true,.25,.75)).caveRivers();
    }

    @SuppressWarnings("unchecked")
    private static Map<Long,CompletableFuture<?>> cache(CaveRivers rivers,String name) throws Exception {
        var field=CaveRivers.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<Long,CompletableFuture<?>>)field.get(rivers);
    }

    private static void expectSquare(Set<Long> keys,int face,int x,int z) {
        for(int tz=Math.max(0,z-3);tz<=Math.min(9,z+3);tz++)
            for(int tx=Math.max(0,x-3);tx<=Math.min(9,x+3);tx++)
                keys.add((long)face<<42|(long)tx<<21|tz);
    }

    @Test void everyRequestStillCompletesTheFullClippedSquareInEitherDirection() throws Exception {
        int[][] visits={{4,4},{5,4},{4,5},{5,5},{4,6},{5,6},{6,5},{6,4},{6,6},
                {3,4},{4,3},{3,3},{1,0},{0,1},{0,0},{9,9},{8,9},{9,8},{8,8}};
        for(var topology:PlanetConfig.Topology.values()) {
            var rivers=sparse(topology);
            var raw=cache(rivers,"raw");
            var expected=new HashSet<Long>();
            for(int pass=0;pass<2;pass++) {
                int face=topology==PlanetConfig.Topology.CUBE?pass:0;
                if(pass==1) cache(rivers,"built").clear(); // completed owner eviction leaves raw entries intact
                for(int i=0;i<visits.length;i++) {
                    var p=visits[pass==0?i:visits.length-1-i];
                    rivers.tileRivers(face,p[0],p[1]);
                    expectSquare(expected,face,p[0],p[1]);
                    assertEquals(expected,raw.keySet());
                    assertTrue(raw.values().stream().allMatch(f->f.state()==CompletableFuture.State.SUCCESS));
                }
            }
        }
    }

    @Test void simultaneousNeighborsLeaveNoHoleAtTheirSharedCorner() throws Exception {
        var rivers=sparse(PlanetConfig.Topology.BOUNDED);
        var start=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{start.await();return rivers.tileRivers(0,4,5);});
            var b=pool.submit(()->{start.await();return rivers.tileRivers(0,5,4);});
            assertEquals(a.get(),rivers.tileRivers(0,4,5));
            assertEquals(b.get(),rivers.tileRivers(0,5,4));
        }
        rivers.tileRivers(0,5,5);
        var expected=new HashSet<Long>();
        expectSquare(expected,0,4,5);
        expectSquare(expected,0,5,4);
        expectSquare(expected,0,5,5);
        assertEquals(expected,cache(rivers,"raw").keySet());
    }

    @Test void knownTributaryRetainsItsRouteAndOwner() {
        var rivers=new PlanetModel(847,new PlanetConfig(12288,64,16,.52,1.15,.45,63,
                PlanetConfig.Topology.BOUNDED,true,2.5,.75)).caveRivers();
        var owner=rivers.tileRivers(0,6,1).stream().filter(r->r.id()==7622854242062231903L)
                .findFirst().orElseThrow();
        assertEquals(52,owner.vertices());
        assertEquals(1,owner.branches().size());
        var branch=owner.branches().getFirst();
        assertEquals(5423375681966600825L,branch.id());
        assertEquals(22,branch.vertices());
    }
}
