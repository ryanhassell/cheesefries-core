package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverVolumeRouter.Reach;
import org.realisticworldgen.planet.RiverVolumeRouter.Snapshot;
import org.realisticworldgen.planet.SurfaceRiverStage.Cell;
import org.realisticworldgen.planet.SurfaceRiverStage.Evidence;
import org.realisticworldgen.planet.SurfaceRiverStage.Layer;
import org.realisticworldgen.planet.SurfaceRiverStageOwnership.Kind;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceRiverFloodplainTests {
    private static final RiverVolumeRouter ROUTER=new RiverVolumeRouter(List.of(
            new Reach(1,2,20,.1),new Reach(2,RiverVolumeRouter.EXPORT,20,.1)));
    private static final Snapshot START=new Snapshot(0,Map.of(1L,20d,2L,20d));
    private static final List<Cell> ROW=IntStream.rangeClosed(3871,3878).mapToObj(z->new Cell(1984,143,z)).toList();
    private static final Evidence BANK=new Evidence(1,20,142,List.of(new Layer(143,ROW)),91);
    private static final Cell EDGE=new Cell(1983,143,3878);
    private static final SurfaceRiverFloodplain PLAN=new SurfaceRiverFloodplain(ROUTER,BANK);

    private static Map<Cell,Kind> survey() {
        var cells=new HashMap<Cell,Kind>();
        for(var c:ROW) {
            cells.put(c,Kind.AIR);
            cells.put(new Cell(c.x(),142,c.z()),c.equals(ROW.getLast())?Kind.SOLID:Kind.NATURAL_SOURCE);
            cells.put(new Cell(1983,143,c.z()),Kind.SOLID);
            cells.put(new Cell(1985,143,c.z()),Kind.SOLID);
        }
        cells.put(new Cell(1984,143,3870),Kind.SOLID);
        cells.put(new Cell(1984,143,3879),Kind.SOLID);
        return cells;
    }

    private static double total(SurfaceRiverFloodplain.State state) {
        return state.channel().storage().values().stream().mapToDouble(Double::doubleValue).sum()+state.held();
    }

    private static SurfaceRiverFloodplain.Step step(SurfaceRiverFloodplain.State state,double rate,Map<Cell,Kind> cells) {
        var next=PLAN.advance(state,state.channel().tick()+20,Map.of(1L,rate,2L,0d),cells);
        assertEquals(total(state)+next.localInflow(),total(next.next())+next.exported());
        assertEquals(state.held()+next.reserved()-next.returned(),next.next().held());
        assertEquals(0,next.balanceError());
        assertEquals(next.next().channel(),ROUTER.restore(next.next().channel()));
        return next;
    }

    @Test void detainsOnlySpillBeforeDownstreamTransferAndReturnsItOnce() {
        var first=step(PLAN.initial(START),.4,survey());
        assertEquals(6,first.reserved());
        assertTrue(first.fundedLayer().isEmpty());
        var wet=step(first.next(),.25,survey());
        assertEquals(2,wet.reserved());
        assertEquals(3,wet.exported());
        assertEquals(.15,wet.outflowPerTick().get(1L));
        assertEquals(ROW,wet.fundedLayer().orElseThrow().cells());
        var full=step(wet.next(),.5,survey());
        assertEquals(0,full.reserved());
        assertEquals(10,full.exported());
        var current=full.next();
        for(int i=0;i<4;i++) {
            var dry=step(current,0,survey());
            assertEquals(2,dry.returned());
            assertTrue(dry.fundedLayer().isEmpty());
            current=dry.next();
        }
        assertEquals(START.storage(),current.channel().storage());
        assertEquals(0,current.held());
        assertEquals(0,step(current,0,survey()).returned());
    }

    @Test void refusesOpenNeighborUnknownChunkPlayerBlockAndMissingSupportWithoutDivertingFlow() {
        var baseline=ROUTER.advance(START,20,Map.of(1L,.5,2L,0d));
        assertEquals(10,baseline.exported());
        for(var blocked:List.of(EDGE,new Cell(1984,143,3879),ROW.getLast(),new Cell(1984,142,3878))) {
            var cells=survey();
            cells.put(blocked,blocked.equals(ROW.getLast())?Kind.PLAYER_EDIT:Kind.AIR);
            var result=step(PLAN.initial(START),.5,cells);
            assertFalse(result.contained());
            assertEquals(baseline.snapshot(),result.next().channel());
            assertEquals(baseline.exported(),result.exported());
            assertEquals(baseline.outflowPerTick(),result.outflowPerTick());
            assertEquals(0,result.reserved());
            assertTrue(result.fundedLayer().isEmpty());
        }
        var missing=survey();missing.remove(EDGE);
        assertFalse(step(PLAN.initial(START),.5,missing).contained());
    }

    @Test void unloadRestartAndSecondStormDoNotReissueWater() {
        var wet=step(PLAN.initial(START),.5,survey());
        assertEquals(8,wet.reserved());
        var gap=step(wet.next(),0,Map.of());
        assertEquals(8,gap.next().held());
        assertTrue(gap.fundedLayer().isEmpty());
        assertEquals(0,gap.returned());
        var before=gap.next();
        var restored=new SurfaceRiverFloodplain.State(before.graph(),before.bank(),
                new Snapshot(40,new HashMap<>(before.channel().storage())),before.held());
        var restarted=new SurfaceRiverFloodplain(new RiverVolumeRouter(restored.graph()),BANK);
        assertThrows(IllegalArgumentException.class,()->restarted.advance(restored,40,Map.of(1L,.5,2L,0d),survey()));
        var next=restarted.advance(restored,60,Map.of(1L,0d,2L,0d),survey());
        assertEquals(step(before,0,survey()),next);
        assertEquals(4,next.returned());
        var drained=step(step(next.next(),0,survey()).next(),0,survey());
        assertEquals(0,drained.next().held());
        var again=step(drained.next(),.5,survey());
        assertEquals(8,again.reserved());
        assertEquals(wet.exported(),again.exported());
        assertEquals(wet.next().channel().storage(),again.next().channel().storage());
    }

    @Test void rejectsUnderpricedDisconnectedOrStaleCheckpoints() {
        assertThrows(IllegalArgumentException.class,()->new SurfaceRiverFloodplain(ROUTER,
                new Evidence(1,12,142,BANK.layers(),91)));
        assertThrows(IllegalArgumentException.class,()->new SurfaceRiverFloodplain(ROUTER,
                new Evidence(1,20,142,List.of(new Layer(143,List.of(ROW.getFirst(),ROW.getLast()))),91)));
        assertThrows(IllegalArgumentException.class,()->new SurfaceRiverFloodplain.State(ROUTER.reaches(),BANK,START,9));
        var changed=new SurfaceRiverFloodplain(ROUTER,new Evidence(1,20,142,BANK.layers(),92));
        assertThrows(IllegalArgumentException.class,()->changed.advance(PLAN.initial(START),20,Map.of(1L,.5,2L,0d),survey()));
    }

    @Test void breachedBankReturnsWaterOnceInsteadOfKeepingAnUnspendableReserve() {
        var wet=step(PLAN.initial(START),.5,survey());
        var breach=survey();
        breach.put(EDGE,Kind.AIR);
        var unknown=new HashMap<>(breach);
        unknown.remove(ROW.getFirst());
        var unavailable=step(wet.next(),0,unknown);
        assertEquals(8,unavailable.next().held());
        assertTrue(unavailable.fundedLayer().isEmpty());
        var open=step(unavailable.next(),0,breach);
        assertFalse(open.contained());
        assertEquals(8,open.returned());
        assertEquals(0,open.next().held());
        assertEquals(0,step(open.next(),0,breach).returned());
        assertTrue(step(open.next(),0,survey()).fundedLayer().isEmpty());
    }

    @Test void checkpointBindsReserveAndStorageToOneGraphBankAuthorityAndCursor() {
        var wet=step(PLAN.initial(START),.5,survey());
        var gap=step(wet.next(),0,Map.of());
        var bytes=PLAN.encode(gap.next(),47);
        var resumed=PLAN.decode(bytes,47,40);
        assertEquals(gap.next(),resumed);
        assertArrayEquals(bytes,PLAN.encode(resumed,47));
        assertEquals(step(gap.next(),0,survey()),step(resumed,0,survey()));
        assertThrows(IllegalArgumentException.class,()->PLAN.decode(bytes,47,60));
        assertThrows(IllegalArgumentException.class,()->PLAN.decode(bytes,48,40));
        assertThrows(IllegalArgumentException.class,()->PLAN.decode(Arrays.copyOf(bytes,bytes.length-1),47,40));
        var other=new SurfaceRiverFloodplain(ROUTER,new Evidence(1,20,142,BANK.layers(),92));
        assertThrows(IllegalArgumentException.class,()->other.decode(bytes,47,40));
        var changed=new SurfaceRiverFloodplain(new RiverVolumeRouter(List.of(
                new Reach(1,2,20,.1),new Reach(2,RiverVolumeRouter.EXPORT,20,.2))),BANK);
        assertThrows(IllegalArgumentException.class,()->changed.decode(bytes,47,40));
        var invalid=new SurfaceRiverFloodplain.State(ROUTER.reaches(),BANK,new Snapshot(40,Map.of(1L,21d,2L,20d)),8);
        assertThrows(IllegalArgumentException.class,()->PLAN.encode(invalid,47));
        bytes[35]^=1;
        assertThrows(IllegalArgumentException.class,()->PLAN.decode(bytes,47,40));
    }

    @Test void singleBatchMatchesRepeatedStepsIncludingFillingAndDrainingAcrossRestarts() {
        var current=PLAN.initial(START);
        for(double rate:new double[]{.5,0,.5,0}) {
            long target=current.channel().tick()+200;
            var batch=PLAN.route(current,target,Map.of(1L,rate,2L,0d),survey());
            double reserved=0,returned=0,exported=0;
            for(int i=0;i<10;i++) {
                var next=step(current,rate,survey());
                current=PLAN.decode(PLAN.encode(next.next(),47),47,current.channel().tick()+20);
                reserved+=next.reserved();returned+=next.returned();exported+=next.exported();
            }
            assertEquals(current,batch.next());
            assertEquals(reserved,batch.reserved());
            assertEquals(returned,batch.returned());
            assertEquals(exported,batch.exported());
        }
        assertEquals(0,current.held());
    }

    @Test void sameTickAndChannelCannotAuthorizeAnotherReserveHistory() {
        var start=PLAN.initial(START);
        var held=step(start,.5,survey());
        var breached=survey();breached.put(EDGE,Kind.AIR);
        var exported=step(start,.5,breached);
        assertEquals(held.next().channel(),exported.next().channel());
        assertEquals(8,held.next().held());
        assertEquals(0,exported.next().held());
        var a=PLAN.checkpoint(held.next(),47);
        var b=PLAN.checkpoint(exported.next(),47);
        assertNotEquals(a.receipt(),b.receipt());
        assertThrows(IllegalArgumentException.class,()->SurfaceRiverFloodplain.restore(ROUTER,b.encode(),a.receipt()));
        assertThrows(IllegalArgumentException.class,()->SurfaceRiverFloodplain.restore(ROUTER,a.encode(),b.receipt()));
        assertThrows(IllegalArgumentException.class,()->SurfaceRiverFloodplain.restore(ROUTER,a.encode(),null));
        assertEquals(held.next(),SurfaceRiverFloodplain.restore(ROUTER,a.encode(),a.receipt()).attach(PLAN));
    }

    @Test void unknownBankKeepsItsWaterAcrossRestartsUntilAnExactPlanAndFreshSurveyReturn() {
        var wet=step(PLAN.initial(START),.5,survey());
        var pending=PLAN.checkpoint(wet.next(),47);
        var first=pending;
        var other=new SurfaceRiverFloodplain(ROUTER,new Evidence(1,20,142,BANK.layers(),92));
        assertThrows(IllegalArgumentException.class,()->first.attach(other));
        var changedGraph=new RiverVolumeRouter(List.of(
                new Reach(1,2,20,.1),new Reach(2,RiverVolumeRouter.EXPORT,20,.2)));
        assertThrows(IllegalArgumentException.class,()->SurfaceRiverFloodplain.restore(changedGraph,first.encode(),first.receipt()));
        var dry=Map.of(1L,0d,2L,0d);
        double export=wet.exported();
        for(long tick=40;tick<=620;tick+=20) {
            var loaded=SurfaceRiverFloodplain.restore(ROUTER,pending.encode(),pending.receipt());
            var commit=loaded.advanceUnobserved(tick,dry);
            export+=commit.route().exported();
            pending=commit.next();
            assertEquals(8,pending.held());
            assertSame(commit.route().snapshot(),pending.channel());
            long duplicate=tick;
            assertThrows(IllegalArgumentException.class,()->commit.next().advanceUnobserved(duplicate,dry));
        }
        assertEquals(42,export);
        var back=pending.attach(PLAN);
        assertEquals(back,PLAN.decode(pending.encode(),47,620));
        var unloaded=step(back,0,Map.of());
        assertTrue(unloaded.fundedLayer().isEmpty());
        var returned=step(unloaded.next(),0,survey());
        assertEquals(8,returned.returned());
        assertEquals(0,returned.next().held());
        assertEquals(0,step(returned.next(),0,survey()).returned());
        assertEquals(50,export+unloaded.exported()+returned.exported()+total(returned.next()));
    }
}
