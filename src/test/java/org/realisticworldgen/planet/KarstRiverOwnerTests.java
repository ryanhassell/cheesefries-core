package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KarstRiverOwnerTests {
    @Test void tributaryDoesNotStealTheReceivingRiverAtTheStationJoin() {
        var model=new PlanetModel(847,new PlanetConfig(4096,32,8,.52,1.15,.45,63,
                PlanetConfig.Topology.BOUNDED,true,2.5,.75));
        // The trunk crosses x=1088. The tributary's geometric foot is closer just east
        // of the join, but it yields the pool to 120 and still participates in the tie.
        for(int x=1088;x<=1091;x++) {
            int z=-1600;
            var sample=model.column(x,z);
            assertEquals(120L,model.channelOwner(x,z));
            assertEquals(75,sample.water());
            assertEquals(sample.water(),sample.riverWater());
            var owner=KarstRiverSections.owner(model,x,z);
            assertEquals(model.channelOwner(x,z),owner.cell(),"x="+x);
            assertEquals(76,owner.surfaceY());
            assertEquals(x==1088?List.of(120):List.of(120,152,153),owner.contributors());
            assertEquals(RiverTypes.where(model,x,z).t(),model.rivers.fallParameter(owner.cell(),owner.projection()));
        }
        // Both projections land on the node. Reach 146 yields, so a section on
        // 147 must not be rejected as foreign water. No lake, fall or rapid here.
        var join=model.column(448,-1344);
        assertEquals(147L,model.channelOwner(448,-1344));
        assertTrue(model.lakeAt(448,-1344,join.height())<0);
        assertNull(model.rivers.waterfall(147));
        assertNull(model.rivers.rapid(147));
        var sole=KarstRiverSections.owner(model,448,-1344);
        assertEquals(147,sole.cell());
        assertEquals(List.of(147),sole.contributors());
        assertEquals(71,join.water());
        assertEquals(72,sole.surfaceY());
    }
}
