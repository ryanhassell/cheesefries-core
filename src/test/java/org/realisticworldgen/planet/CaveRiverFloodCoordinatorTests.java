package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.OptionalDouble;
import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodCoordinatorTests {
    private static final CaveRiverFloodRuntime.WorldKey KEY=new CaveRiverFloodRuntime.WorldKey("test",847,1);

    @Test void noPlayersOrUnpublishedTicketsNeverSampleOrDiscoverTerrain() {
        var runtime=new CaveRiverFloodRuntime(KEY,1,0,CaveRiverFloodRuntime.Persisted.empty());
        var coordinator=new CaveRiverFloodCoordinator(runtime);
        var people=List.of(new CaveRiverFloodCoordinator.Player(-1,100,17));
        assertTrue(coordinator.requests(List.of()).isEmpty());
        var ticket=coordinator.requests(people).getFirst();
        assertEquals(-16,ticket.minX());
        assertEquals(16,ticket.minZ());
        assertTrue(coordinator.requests(people).isEmpty());
        var frame=coordinator.observe(0,people,head->fail("weather query without geometry")).orElseThrow();
        assertTrue(frame.flows().isEmpty());
        assertTrue(frame.warnings().isEmpty());
        runtime.close();
        assertFalse(coordinator.publish(new CaveRiverFloodRuntime.Preparation(ticket,List.of()),people));
    }

    @Test void generatedControlWarnsThenFillsOnceForTwoPlayersAndDrainsAfterReload() {
        // The same drainage head now steps up at vertex 30. The wave arrives
        // two ticks before the next 40-tick observation.
        checkFlood(FloodTestPlanet.SMALL,30,243,3558,4358,4360);
    }

    @Test void preShelfControlRetainsItsOwnWarningAndReloadTiming() {
        checkFlood(FloodTestPlanet.PreShelf.SMALL,29,350,3420,4220,4240);
    }

    private static void checkFlood(PlanetModel model,int vertex,int capacity,int lag,int arrival,int firstFlow) {
        var source=CaveRiverRoutedReaches.of(model);
        var e=source.inspect(0,8,0,15,7,-3675113498668319744L,vertex);
        assertNotNull(e);
        assertEquals(26300,e.headCell());
        assertEquals(capacity,e.routing().capacity());
        assertEquals(lag,e.routing().lagTicks());
        var cell=e.layers().getFirst().getFirst();
        var person=new CaveRiverFloodCoordinator.Player(cell.x(),cell.y(),cell.z());
        var people=List.of(person,person);
        var runtime=new CaveRiverFloodRuntime(KEY,1,0,CaveRiverFloodRuntime.Persisted.empty());
        var coordinator=new CaveRiverFloodCoordinator(runtime);
        var requests=coordinator.requests(people);
        assertEquals(1,requests.size());
        var ticket=requests.getFirst();
        var prepared=CaveRiverFloodRuntime.prepare(ticket,model);
        assertTrue(coordinator.publish(prepared,people));
        long id=e.routing().id();
        assertTrue(runtime.snapshot().reaches().containsKey(id));
        var initial=runtime.snapshot();
        assertTrue(coordinator.observe(0,people,head->OptionalDouble.empty()).isEmpty());
        assertSame(initial,runtime.snapshot());
        double peak=0;
        int warnings=0;
        long first=-1;
        CaveRiverFloodCoordinator resumed=null;
        for(long tick=0;tick<=80000;tick+=40) {
            double rain=tick>=800&&tick<4000?.75:0;
            var seen=new java.util.HashSet<Integer>();
            var frame=coordinator.observe(tick,people,head->{
                assertTrue(seen.add(head));
                return OptionalDouble.of(rain);
            }).orElseThrow();
            for(var warning:frame.warnings())if(warning.reach()==id) {
                assertEquals(800,tick);
                assertEquals(arrival,warning.arrival());
                warnings++;
            }
            var view=runtime.snapshot().reaches().get(id);
            var distinct=new java.util.HashSet<CaveRiverRoutedReaches.Cell>();
            for(var flow:frame.flows())if(flow.reach()==id) {
                if(first<0)first=tick;
                assertTrue(distinct.add(flow.wet().cell()));
                assertTrue(flow.wet().depth()>0);
                assertFalse(flow.outlet().receiverPath().isEmpty());
                assertTrue(flow.outlet().upstream().y()<=flow.wet().cell().y());
            }
            assertTrue(view.storage()>=0 && view.storage()<=capacity);
            if(tick<firstFlow)assertEquals(0,view.storage());
            peak=Math.max(peak,view.storage());
            if(tick==5040) {
                assertTrue(view.storage()>0);
                var restored=new CaveRiverFloodRuntime(KEY,2,tick,runtime.persisted());
                resumed=new CaveRiverFloodCoordinator(restored);
                var next=resumed.requests(people).getFirst();
                assertTrue(resumed.publish(new CaveRiverFloodRuntime.Preparation(next,prepared.reaches()),people));
                assertEquals(view.storage(),restored.snapshot().reaches().get(id).storage());
            } else if(resumed!=null) {
                var other=resumed.observe(tick,people,head->OptionalDouble.of(rain)).orElseThrow();
                assertEquals(new java.util.HashSet<>(frame.flows()),new java.util.HashSet<>(other.flows()));
                assertTrue(other.warnings().isEmpty());
            }
        }
        assertEquals(1,warnings);
        assertEquals(firstFlow,first);
        assertTrue(peak>0);
        assertEquals(0,runtime.snapshot().reaches().get(id).storage());
    }
}
