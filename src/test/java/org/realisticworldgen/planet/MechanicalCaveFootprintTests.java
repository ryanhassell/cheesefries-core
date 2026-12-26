package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class MechanicalCaveFootprintTests {
    @Test void creviceBoxesKeepTheirEmptyMarginsAndConnectedTiers() {
        verify(new PlanetModel(-848,config()),1453,153);
    }

    @Test void preShelfFootprintRetainsTheOriginalRoutes() {
        verify(new PlanetModel(-848,config(),s->{},RiverFormOptions.PRODUCTION,false),1447,147);
    }

    private static PlanetConfig config() {
        return new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
    }

    private static void verify(PlanetModel model,int expectedRoute,int expectedBranch) {
        var cache=model.columnCache();
        long start=cache.hits()+cache.misses();
        var caves=MechanicalCaves.of(model);
        long scan=cache.hits()+cache.misses()-start;
        int boxes=0,route=0,spans=0,lower=0,links=0;
        for(var b:caves.bodies()) {
            boxes+=(b.maxX()-b.minX()+1)*(b.maxZ()-b.minZ()+1);
            for(var member:b.members()) {
                if(member.kind()==MechanicalCaves.MemberKind.LOWER) lower++;
                if(member.kind()==MechanicalCaves.MemberKind.LINK) links++;
            }
            assertEquals(b.members().stream().filter(m->m.kind()==MechanicalCaves.MemberKind.LOWER).count(),
                    b.members().stream().filter(m->m.kind()==MechanicalCaves.MemberKind.LINK).count());
            // The outermost column is in the conservative shell, outside every member.
            long before=cache.hits()+cache.misses();
            for(int z=b.minZ();z<=b.maxZ();z++) assertEquals(0,caves.hollowSpans(b.type(),b.minX(),z).length);
            if(ColumnCache.statsEnabled()) assertEquals(before,cache.hits()+cache.misses());
            for(var cell:b.route()) {
                assertTrue(caves.claims(b.type(),cell.x(),cell.y(),cell.z()));
                route++;
            }
            for(int z=b.minZ()-1;z<=b.maxZ()+1;z++) for(int x=b.minX()-1;x<=b.maxX()+1;x++)
                spans+=caves.hollowSpans(b.type(),x,z).length/2;
        }
        // Only this fork changes route length where the new ground clips its roof.
        var fork=caves.bodies().stream().filter(b->b.id()==6778256993872440987L).findFirst().orElseThrow();
        assertEquals(expectedBranch,fork.route().size());
        assertEquals(9,caves.bodies().size());
        assertEquals(4,lower);
        assertEquals(4,links);
        assertEquals(expectedRoute,route);
        assertEquals(1501,spans);
        if(ColumnCache.statsEnabled()) assertTrue(scan<boxes,"read "+scan+" columns for "+boxes+" box cells");
    }
}
