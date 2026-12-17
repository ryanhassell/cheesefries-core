package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodStateTests {
    private static CaveRiverFloodRouting.Reach reach(int lag) {
        return new CaveRiverFloodRouting.Reach(3,4,5,0,10,2400,lag,List.of(20,30),
                new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,0,0,0,4,false,List.of(2,3,4)));
    }
    private static CaveRiverFloodForcing.Source source(){return new CaveRiverFloodForcing.Source(5,1800,1800,10,false);}
    private static CaveRiverFloodJournal.Journal journal(long end) {
        return new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(0,80,0),new CaveRiverFloodJournal.Run(80,end,1000)));
    }

    @Test void reloadAndOneShotAdvanceConserveTheSameStorageAndFluxes() {
        var reach=reach(4996);var weather=journal(280);var initial=CaveRiverFloodState.emptyAt(5000);
        var whole=CaveRiverFloodState.advance(reach,source(),weather,initial,5240);
        var first=CaveRiverFloodState.advance(reach,source(),weather,initial,5120);
        var restored=new CaveRiverFloodState.ReachState(first.state().storage(),first.state().lastAdvancedTick());
        var second=CaveRiverFloodState.advance(reach,source(),weather,restored,5240);
        assertEquals(whole.state().storage(),second.state().storage(),1e-10);
        assertEquals(whole.result().inflow(),first.result().inflow()+second.result().inflow(),1e-10);
        assertEquals(whole.result().outflow(),first.result().outflow()+second.result().outflow(),1e-10);
        assertEquals(whole.result().exported(),first.result().exported()+second.result().exported(),1e-10);
    }

    @Test void twoUsersAtTheSameServiceTickCannotAdvanceAReachTwice() {
        var reach=reach(40);var weather=journal(200);var first=CaveRiverFloodState.advance(reach,source(),weather,
                CaveRiverFloodState.emptyAt(40),160);
        var duplicate=CaveRiverFloodState.advance(reach,source(),weather,first.state(),160);
        assertSame(first.state(),duplicate.state());
        assertEquals(0,duplicate.result().inflow());assertEquals(0,duplicate.result().outflow());
        assertEquals(0,duplicate.result().exported());assertEquals(first.state().storage(),duplicate.result().storage());
    }

    @Test void absentPrehistoryAndInvalidRestoredCapacityFailClosed() {
        var reach=reach(40);
        var lateJournal=new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(80,200,1000)));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodState.advance(reach,source(),lateJournal,
                new CaveRiverFloodState.ReachState(0,80),160),"required source history 40..120 is absent");
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodState.advance(reach,source(),journal(200),
                new CaveRiverFloodState.ReachState(reach.capacity()+1,80),160));
        var wrongSource=new CaveRiverFloodForcing.Source(6,1800,1800,10,false);
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodState.advance(reach,wrongSource,journal(200),
                new CaveRiverFloodState.ReachState(0,80),160));
    }

    @Test void lagBeforeWorldTickZeroUsesNoInventedStormAndCanonicalBoundariesAreRequired() {
        var reach=reach(100);var weather=journal(160);
        var result=CaveRiverFloodState.advance(reach,source(),weather,CaveRiverFloodState.emptyAt(0),80);
        assertEquals(0,result.result().inflow()-result.result().outflow()-result.state().storage(),1e-10);
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodState.advance(reach,source(),weather,result.state(),121));
    }
}
