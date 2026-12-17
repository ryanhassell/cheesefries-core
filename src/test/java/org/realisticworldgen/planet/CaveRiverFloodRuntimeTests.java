package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodRuntimeTests {
    private static final CaveRiverFloodRuntime.WorldKey WORLD=
            new CaveRiverFloodRuntime.WorldKey("realisticworldgen:test",847,1);

    @Test void completedGeometryPublishesOnceAndTickReadersSeeOnlyImmutableSnapshots() {
        var runtime=new CaveRiverFloodRuntime(WORLD,3,0,CaveRiverFloodRuntime.Persisted.empty());
        var ticket=runtime.requestChunk(0,0).orElseThrow();
        assertTrue(runtime.publish(preparation(ticket)));
        assertTrue(runtime.requestChunk(0,0).isEmpty());
        var before=runtime.snapshot();
        assertEquals(1,before.reaches().size());
        assertThrows(UnsupportedOperationException.class,()->before.reaches().clear());

        runtime.observe(0,1);
        var after=runtime.observe(40,1);
        var view=after.reaches().get(7L);
        assertNotNull(view);assertEquals(40,view.lastAdvancedTick());assertTrue(view.storage()>0);
        assertEquals(view.storage(),view.stage().representedVolume());
        assertEquals(0,before.reaches().get(7L).storage(),"prior immutable view changed after a tick");
    }

    @Test void reloadContinuesTheSameCanonicalStateWithoutDoubleAdvancing() {
        var first=new CaveRiverFloodRuntime(WORLD,4,0,CaveRiverFloodRuntime.Persisted.empty());
        var firstTicket=first.requestChunk(0,0).orElseThrow();first.publish(preparation(firstTicket));
        first.observe(0,.8);first.observe(40,.8);
        var saved=first.persisted();

        var restored=new CaveRiverFloodRuntime(WORLD,5,40,saved);
        var restoredTicket=restored.requestChunk(0,0).orElseThrow();restored.publish(preparation(restoredTicket));
        first.observe(80,.2);restored.observe(80,.2);
        assertEquals(first.snapshot().reaches().get(7L).storage(),restored.snapshot().reaches().get(7L).storage(),1e-12);
        assertEquals(first.persisted(),restored.persisted());
    }

    @Test void missingWeatherRemainsUnknownAndPublicationIsTransactional() {
        var journal=new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(80,120,1000)));
        var state=new CaveRiverFloodState.ReachState(0,80);
        var runtime=new CaveRiverFloodRuntime(WORLD,6,80,new CaveRiverFloodRuntime.Persisted(Map.of(5,journal),Map.of(7L,state)));
        var ticket=runtime.requestChunk(0,0).orElseThrow();runtime.publish(preparation(ticket,40));
        var unknown=runtime.observe(120,1).reaches().get(7L);
        assertTrue(unknown.warming(),"unobserved weather was interpreted as clear");
        assertFalse(runtime.persisted().reaches().containsKey(7L));
        assertFalse(runtime.observe(160,1).reaches().get(7L).warming());

        var over=new CaveRiverFloodState.ReachState(99,80);
        var invalid=new CaveRiverFloodRuntime(WORLD,7,80,
                new CaveRiverFloodRuntime.Persisted(Map.of(5,journal),Map.of(7L,over)));
        var invalidTicket=invalid.requestChunk(0,0).orElseThrow();
        assertThrows(IllegalArgumentException.class,()->invalid.publish(preparation(invalidTicket,40)));
        assertTrue(invalid.cancel(invalidTicket),"failed publication poisoned the preparation slot");
        assertTrue(invalid.snapshot().reaches().isEmpty());
    }

    @Test void closeAndWorldGenerationTokensDiscardDelayedJobsAndBoundOutstandingWork() {
        var old=new CaveRiverFloodRuntime(WORLD,8,0,CaveRiverFloodRuntime.Persisted.empty());
        var stale=old.requestChunk(0,0).orElseThrow();old.close();
        assertFalse(old.publish(preparation(stale)));assertTrue(old.snapshot().closed());

        var current=new CaveRiverFloodRuntime(new CaveRiverFloodRuntime.WorldKey(WORLD.dimension(),WORLD.seed(),2),
                9,0,CaveRiverFloodRuntime.Persisted.empty());
        assertFalse(current.publish(preparation(stale)),"old-world geometry entered a new level instance");
        for(int i=0;i<CaveRiverFloodRuntime.MAX_PENDING_CHUNKS;i++)assertTrue(current.requestChunk(i*16,0).isPresent());
        assertTrue(current.tryRequestChunk(160,0).isEmpty());
        assertThrows(IllegalStateException.class,()->current.requestChunk(160,0));
        assertTrue(old.tryRequestChunk(0,0).isEmpty());
    }

    @Test void cancelledTicketCannotEnterAReplacementSlotForTheSameChunk() {
        var runtime=new CaveRiverFloodRuntime(WORLD,10,0,CaveRiverFloodRuntime.Persisted.empty());
        var old=runtime.requestChunk(0,0).orElseThrow();assertTrue(runtime.cancel(old));
        var replacement=runtime.requestChunk(0,0).orElseThrow();
        assertNotEquals(old.nonce(),replacement.nonce());
        assertFalse(runtime.publish(preparation(old)));
        assertTrue(runtime.publish(preparation(replacement)));
    }

    @Test void emptyPreparedChunkMemoryIsBoundedAndEvictable() {
        var runtime=new CaveRiverFloodRuntime(WORLD,11,0,CaveRiverFloodRuntime.Persisted.empty());
        for(int i=0;i<=CaveRiverFloodRuntime.MAX_PREPARED_CHUNKS;i++) {
            var ticket=runtime.requestChunk(i*16,0).orElseThrow();
            assertTrue(runtime.publish(new CaveRiverFloodRuntime.Preparation(ticket,List.of())));
        }
        assertTrue(runtime.requestChunk(0,0).isPresent(),"old empty chunk was retained without bound");
    }

    @Test void invalidStageEvidenceCannotPartiallyPublishStateOrConsumeItsTicket() {
        var runtime=new CaveRiverFloodRuntime(WORLD,12,0,CaveRiverFloodRuntime.Persisted.empty());
        var ticket=runtime.requestChunk(0,0).orElseThrow();
        assertThrows(IllegalArgumentException.class,()->runtime.publish(
                new CaveRiverFloodRuntime.Preparation(ticket,List.of(badPrepared()))));
        assertTrue(runtime.snapshot().reaches().isEmpty());
        assertTrue(runtime.persisted().reaches().isEmpty());
        assertTrue(runtime.cancel(ticket));
    }

    @Test void newNonzeroReachWarmsUntilItsRealLaggedWeatherExistsButRestoredStateNeverDoes() {
        var runtime=new CaveRiverFloodRuntime(WORLD,13,400,CaveRiverFloodRuntime.Persisted.empty());
        var ticket=runtime.requestChunk(0,0).orElseThrow();runtime.publish(preparation(ticket,80));
        assertTrue(runtime.snapshot().reaches().get(7L).warming());
        assertTrue(runtime.persisted().reaches().isEmpty(),"unproven warm-up state was persisted as authoritative");
        runtime.observe(400,1);runtime.observe(440,1);runtime.observe(480,1);
        assertTrue(runtime.snapshot().reaches().get(7L).warming());
        runtime.observe(520,1);
        assertFalse(runtime.snapshot().reaches().get(7L).warming());
        assertNotNull(runtime.persisted().reaches().get(7L));
    }

    @Test void sampleEachHeadOnceAndNeverPublishPartialWeather() {
        var runtime=new CaveRiverFloodRuntime(WORLD,14,0,CaveRiverFloodRuntime.Persisted.empty());
        var ticket=runtime.tryRequestChunk(0,0).orElseThrow();
        runtime.publish(new CaveRiverFloodRuntime.Preparation(ticket,
                List.of(prepared(0,7,5),prepared(0,8,6),prepared(0,9,5))));
        var seen=new java.util.HashSet<Integer>();
        runtime.observe(0,head->{assertTrue(seen.add(head));return head==5?1:0;});
        assertEquals(java.util.Set.of(5,6),seen);
        var saved=runtime.persisted();
        var before=runtime.snapshot();
        assertThrows(IllegalArgumentException.class,()->runtime.observe(40,head->head==5?1:Double.NaN));
        assertSame(before,runtime.snapshot());
        assertEquals(saved,runtime.persisted());
        var views=runtime.observe(40,head->0).reaches();
        assertTrue(views.get(7L).storage()>0);
        assertEquals(views.get(7L).storage(),views.get(9L).storage());
        assertEquals(0,views.get(8L).storage());
        assertSame(before.reaches().get(8L).stage(),views.get(8L).stage());
    }

    @Test void twoHeadsKeepDifferentStormsThroughReload() {
        var runtime=new CaveRiverFloodRuntime(WORLD,17,0,CaveRiverFloodRuntime.Persisted.empty());
        var geometry=List.of(prepared(40,7,5),prepared(40,8,6));
        runtime.publish(new CaveRiverFloodRuntime.Preparation(runtime.tryRequestChunk(0,0).orElseThrow(),geometry));
        runtime.observe(0,head->head==5?1:0);
        runtime.observe(40,head->0);
        var restored=new CaveRiverFloodRuntime(WORLD,18,40,runtime.persisted());
        restored.publish(new CaveRiverFloodRuntime.Preparation(restored.tryRequestChunk(0,0).orElseThrow(),geometry));
        var actual=restored.observe(80,0).reaches();
        assertTrue(actual.get(7L).storage()>0);
        assertEquals(0,actual.get(8L).storage());
        assertEquals(runtime.observe(80,0).reaches(),actual);
    }

    @Test void missedBoundaryDiscardsUncertainWaterAndRewarmsFromRealSamples() {
        var runtime=new CaveRiverFloodRuntime(WORLD,15,0,CaveRiverFloodRuntime.Persisted.empty());
        runtime.publish(preparation(runtime.tryRequestChunk(0,0).orElseThrow(),60));
        runtime.observe(0,1);runtime.observe(40,1);
        assertTrue(runtime.observe(80,1).reaches().get(7L).storage()>0);
        var unknown=runtime.observe(200,1).reaches().get(7L);
        assertTrue(unknown.warming());
        assertEquals(0,unknown.storage());
        assertTrue(runtime.persisted().reaches().isEmpty());
        assertThrows(IllegalArgumentException.class,()->runtime.observe(200,0));
        assertThrows(IllegalArgumentException.class,()->runtime.observe(180,0));
        assertTrue(runtime.observe(240,1).reaches().get(7L).warming());
        assertTrue(runtime.observe(280,1).reaches().get(7L).warming());
        assertFalse(runtime.observe(320,1).reaches().get(7L).warming());
        assertEquals(240,runtime.persisted().journals().get(5).firstTick());
    }

    @Test void travellingBeyond256KeepsNearestAndRestoresEvictedStorage() {
        var runtime=new CaveRiverFloodRuntime(WORLD,16,0,CaveRiverFloodRuntime.Persisted.empty());
        var group=new java.util.ArrayList<CaveRiverFloodRuntime.PreparedReach>();
        for(int i=0;i<256;i++)group.add(prepared(0,i,5));
        runtime.publish(new CaveRiverFloodRuntime.Preparation(runtime.tryRequestChunk(0,0).orElseThrow(),group));
        runtime.observe(0,1);
        var far=runtime.observe(40,1).reaches().get(101L);
        assertTrue(far.storage()>0);
        var extra=runtime.tryRequestChunk(16,0).orElseThrow();
        assertTrue(runtime.publish(new CaveRiverFloodRuntime.Preparation(extra,List.of(prepared(0,256,5))),
                reach->reach.id()==101?100:0));
        assertEquals(256,runtime.snapshot().reaches().size());
        assertFalse(runtime.snapshot().reaches().containsKey(101L));
        assertTrue(runtime.snapshot().reaches().containsKey(256L));
        assertEquals(far.storage(),runtime.persisted().reaches().get(101L).storage());
        var revisit=runtime.tryRequestChunk(0,0).orElseThrow();
        runtime.publish(new CaveRiverFloodRuntime.Preparation(revisit,List.of(group.get(101))));
        assertEquals(far,runtime.snapshot().reaches().get(101L));
    }

    private static CaveRiverFloodRuntime.Preparation preparation(CaveRiverFloodRuntime.Ticket ticket) {
        return preparation(ticket,0);
    }

    private static CaveRiverFloodRuntime.Preparation preparation(CaveRiverFloodRuntime.Ticket ticket,int lag) {
        return new CaveRiverFloodRuntime.Preparation(ticket,List.of(prepared(lag)));
    }

    private static CaveRiverFloodRuntime.PreparedReach prepared(int lag) {
        return prepared(lag,7,5);
    }
    private static CaveRiverFloodRuntime.PreparedReach prepared(int lag,long id,int head) {
        var layers=List.of(
                List.of(cell(0,11,0),cell(1,11,0),cell(0,11,1),cell(1,11,1)),
                List.of(cell(0,12,0),cell(1,12,0),cell(0,12,1),cell(1,12,1)));
        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,
                2,10,0,1,false,List.of(1,2,3));
        var reach=new CaveRiverFloodRouting.Reach(id,1,head,0,10,2400,lag,List.of(4,4),control);
        var evidence=new CaveRiverRoutedReaches.Evidence(1,2,3,4,head,control,layers,
                List.of(List.of(),List.of(),List.of()),reach);
        return new CaveRiverFloodRuntime.PreparedReach(evidence,
                new CaveRiverFloodForcing.Source(head,1800,1800,10,false));
    }
    private static CaveRiverFloodRuntime.PreparedReach badPrepared() {
        var duplicate=cell(0,11,0);
        var layers=List.of(List.of(duplicate,duplicate));
        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,
                2,10,0,1,false,List.of(1,2));
        var reach=new CaveRiverFloodRouting.Reach(8,1,5,0,10,2400,0,List.of(2),control);
        var evidence=new CaveRiverRoutedReaches.Evidence(1,2,3,4,5,control,layers,
                List.of(List.of(),List.of()),reach);
        return new CaveRiverFloodRuntime.PreparedReach(evidence,
                new CaveRiverFloodForcing.Source(5,1800,1800,10,false));
    }
    private static CaveRiverRoutedReaches.Cell cell(int x,int y,int z){return new CaveRiverRoutedReaches.Cell(x,y,z);}
}
