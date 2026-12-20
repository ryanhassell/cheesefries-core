package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BogLayoutTests {
    private static PeatBogs bogs(long seed,PlanetConfig.Topology topology) {
        return PeatBogs.of(new PlanetModel(seed,new PlanetConfig(4096,32,8,.55,.25,.45,63,
                topology,true,.25,0)));
    }

    @Test void interleavedLayoutsPreserveBuriedMaterialsAndTreesInBothOrders() {
        var wrapped=bogs(847,PlanetConfig.Topology.WRAPPED);
        var bounded=bogs(848,PlanetConfig.Topology.BOUNDED);
        var first=wrapped.bogs().getFirst();
        var other=bounded.bogs().getFirst();
        assertEquals(first.id(),other.id());
        assertNotEquals(first,other);

        // A foreign first read must not change a later chunk decoration query.
        compare(new PeatBogs.Layout(other),wrapped.layout(other));
        var local=wrapped.layout(first);
        compare(new PeatBogs.Layout(first),local);
        assertSame(local,wrapped.layout(first));
        var find=local.finds.stream().filter(f->{
            var c=wrapped.column(f.x(),f.z());
            return c!=null&&c.bog==first&&c.top-f.under()>=c.base;
        }).findFirst().orElseThrow();
        int x=find.x()&~15,z=find.z()&~15;
        assertTrue(wrapped.touches(x,z));
        assertTrue(wrapped.finds(x,z,x+15,z+15).contains(find));

        // A local first read must not return the local objects to a caller asking about another bog.
        var held=bounded.layout(other);
        compare(new PeatBogs.Layout(first),bounded.layout(first));
        assertSame(held,bounded.layout(other));
        compare(new PeatBogs.Layout(other),held);
    }

    private static void compare(PeatBogs.Layout expected,PeatBogs.Layout actual) {
        assertEquals(expected.oaks,actual.oaks);
        assertEquals(expected.finds,actual.finds);
        assertEquals(expected.trees,actual.trees);
    }

    @Test void callerSuppliedIdsDoNotGrowTheCache() {
        var owner=bogs(847,PlanetConfig.Topology.WRAPPED);
        var local=owner.bogs().getFirst();
        for(int id:new int[]{-1,owner.bogs().size(),Integer.MAX_VALUE}) {
            var synthetic=new PeatBogs.Bog(id,local.district(),local.kind(),local.face(),local.x(),local.z(),
                    local.radius(),local.datum(),local.rise(),local.wet(),local.thermal(),local.seed());
            var a=owner.layout(synthetic);
            var b=owner.layout(synthetic);
            compare(a,b);
            assertNotSame(a,b);
        }
        assertSame(owner.layout(local),owner.layout(local));
    }
}
