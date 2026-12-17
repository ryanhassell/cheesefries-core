package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodJournalTests {
    @Test void fixedSamplesQuantizeAndCoalesceWithoutInventingRunoff() {
        var state=CaveRiverFloodJournal.Journal.empty();
        state=CaveRiverFloodJournal.observe(state,0,.2504);
        state=CaveRiverFloodJournal.observe(state,40,.25049);
        state=CaveRiverFloodJournal.observe(state,80,.8);
        assertEquals(List.of(
                new CaveRiverFloodJournal.Run(0,80,250),
                new CaveRiverFloodJournal.Run(80,120,800)),state.runs());
        assertEquals(.8,state.runs().getLast().rainLevel(),1e-12);
    }

    @Test void reconstructedStateContinuesAnOngoingRainAtTheExactRestartBoundary() {
        var saved=new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(400,520,700)));
        var resumed=CaveRiverFloodJournal.observe(
                new CaveRiverFloodJournal.Journal(saved.runs()),520,.2);
        assertEquals(List.of(
                new CaveRiverFloodJournal.Run(400,520,700),
                new CaveRiverFloodJournal.Run(520,560,200)),resumed.runs());
        assertEquals(List.of(new CaveRiverFloodJournal.Run(500,520,700)),
                CaveRiverFloodJournal.history(resumed,500,520));
    }

    @Test void lazyHistoryIsExactlyClippedAndDoesNotDiscardDryOrWetTime() {
        var state=new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(0,80,0),
                new CaveRiverFloodJournal.Run(80,200,1000),
                new CaveRiverFloodJournal.Run(200,240,0)));
        assertEquals(List.of(
                new CaveRiverFloodJournal.Run(60,80,0),
                new CaveRiverFloodJournal.Run(80,200,1000),
                new CaveRiverFloodJournal.Run(200,220,0)),
                CaveRiverFloodJournal.history(state,60,220));
        assertEquals(3,state.runs().size(),"a lazy read pruned persisted forcing");
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodJournal.history(state,0,280));
    }

    @Test void invalidOrAmbiguousPersistedStateFailsClosed() {
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(0,40,1),new CaveRiverFloodJournal.Run(80,120,2))));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(0,40,1),new CaveRiverFloodJournal.Run(40,80,1))));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(20,60,1))));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodJournal.observe(CaveRiverFloodJournal.Journal.empty(),20,.5));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodJournal.observe(CaveRiverFloodJournal.Journal.empty(),0,Double.NaN));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodJournal.observe(
                new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(0,80,1))),40,.5));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodJournal.observe(
                new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(0,80,1))),120,.5),
                "missing service observations must not be inferred from the last known rain");
    }

    @Test void longActiveRunIsRetainedExactlyWithoutAnArbitraryHorizon() {
        var state=new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(0,4_000_000,1000)));
        assertEquals(List.of(new CaveRiverFloodJournal.Run(0,4_000_000,1000)),state.runs());
        assertEquals(0,state.firstTick());assertEquals(4_000_000,state.coveredUntil());
    }

    @Test void sourceTransformPreservesExactDryCoverageAndCoalescesEqualPositiveForcing() {
        var journal=new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(0,40,0),
                new CaveRiverFloodJournal.Run(40,80,500),
                new CaveRiverFloodJournal.Run(80,120,501),
                new CaveRiverFloodJournal.Run(120,160,0)));
        var source=new CaveRiverFloodForcing.Source(7,1000,600,10,false);
        var forcing=CaveRiverFloodJournal.forcingHistory(journal,source,20,150);
        assertEquals(20,forcing.fromTick());assertEquals(150,forcing.toTick());
        assertEquals(2,forcing.history().intervals().size());
        assertEquals(new CaveRiverFloodHistory.Interval(40,80,.5),forcing.history().intervals().getFirst());
        var second=forcing.history().intervals().getLast();assertEquals(80,second.startTick());assertEquals(120,second.endTick());
        assertEquals(.501,second.excessFlow(),1e-12);
        var snow=new CaveRiverFloodForcing.Source(7,1000,600,-5,true);
        var frozen=CaveRiverFloodJournal.forcingHistory(journal,snow,20,150);
        assertTrue(frozen.history().intervals().isEmpty());
        assertEquals(20,frozen.fromTick());assertEquals(150,frozen.toTick(),
                "zero-response snow still retains the exact dry routing interval");
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodJournal.ForcingHistory(20,40,
                new CaveRiverFloodHistory.History(List.of(new CaveRiverFloodHistory.Interval(10,30,1)))));
    }
}
