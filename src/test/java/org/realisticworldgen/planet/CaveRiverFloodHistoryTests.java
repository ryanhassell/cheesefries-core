package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Pure contracts for persisted, lagged cave-river forcing. */
class CaveRiverFloodHistoryTests {
    @Test void oneEventMatchesTheRouterExactly() {
        var reach=reach(7);var state=new CaveRiverFloodRouting.State(3);
        var interval=new CaveRiverFloodHistory.Interval(10,41,.8);
        var expected=CaveRiverFloodRouting.advance(reach,state,0,120,interval.startTick(),interval.endTick(),interval.excessFlow());
        var actual=CaveRiverFloodHistory.advance(reach,state,new CaveRiverFloodHistory.History(List.of(interval)),0,120);
        same(expected,actual);
    }

    @Test void twoEventsAndTheirDryGapAreAdvancedOnceAfterTheExistingLag() {
        var reach=reach(5);var initial=new CaveRiverFloodRouting.State(0);
        var a=new CaveRiverFloodHistory.Interval(10,20,.5);
        var b=new CaveRiverFloodHistory.Interval(40,55,1.25);
        var history=new CaveRiverFloodHistory.History(List.of(a,b));
        var actual=CaveRiverFloodHistory.advance(reach,initial,history,0,100);

        var r0=CaveRiverFloodRouting.advance(reach,initial,0,15,15,15,0);
        var r1=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(r0.storage()),15,25,10,20,.5);
        var r2=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(r1.storage()),25,45,45,45,0);
        var r3=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(r2.storage()),45,60,40,55,1.25);
        var r4=CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(r3.storage()),60,100,100,100,0);
        assertEquals(r4.storage(),actual.storage(),1e-12);
        assertEquals(sum(r0.inflow(),r1.inflow(),r2.inflow(),r3.inflow(),r4.inflow()),actual.inflow(),1e-12);
        assertEquals(sum(r0.outflow(),r1.outflow(),r2.outflow(),r3.outflow(),r4.outflow()),actual.outflow(),1e-12);
        assertEquals(sum(r0.exported(),r1.exported(),r2.exported(),r3.exported(),r4.exported()),actual.exported(),1e-12);
        assertEquals(0,actual.balanceError(),1e-10);
    }

    @Test void reconstructedRecordsRetainChronologyAndResults() {
        var original=new CaveRiverFloodHistory.History(List.of(
                new CaveRiverFloodHistory.Interval(4,19,.2),new CaveRiverFloodHistory.Interval(19,37,1.1)));
        var saved=new ArrayList<CaveRiverFloodHistory.Interval>();
        for(var i:original.intervals())saved.add(new CaveRiverFloodHistory.Interval(i.startTick(),i.endTick(),i.excessFlow()));
        var loaded=new CaveRiverFloodHistory.History(saved);saved.clear();
        assertEquals(original,loaded);assertThrows(UnsupportedOperationException.class,()->loaded.intervals().clear());
        same(CaveRiverFloodHistory.advance(reach(9),new CaveRiverFloodRouting.State(2),original,0,80),
                CaveRiverFloodHistory.advance(reach(9),new CaveRiverFloodRouting.State(2),loaded,0,80));
    }

    @Test void arbitraryStepBoundariesPreserveAggregateConservation() {
        var reach=reach(13);var history=new CaveRiverFloodHistory.History(List.of(
                new CaveRiverFloodHistory.Interval(5,33,.4),new CaveRiverFloodHistory.Interval(70,94,2)));
        var initial=new CaveRiverFloodRouting.State(1.5);
        var a=CaveRiverFloodHistory.advance(reach,initial,history,0,23);
        var b=CaveRiverFloodHistory.advance(reach,new CaveRiverFloodRouting.State(a.storage()),history,23,67);
        var c=CaveRiverFloodHistory.advance(reach,new CaveRiverFloodRouting.State(b.storage()),history,67,101);
        var d=CaveRiverFloodHistory.advance(reach,new CaveRiverFloodRouting.State(c.storage()),history,101,140);
        double inflow=sum(a.inflow(),b.inflow(),c.inflow(),d.inflow());
        double outflow=sum(a.outflow(),b.outflow(),c.outflow(),d.outflow());
        double exported=sum(a.exported(),b.exported(),c.exported(),d.exported());
        assertEquals(initial.storage()+inflow-outflow-exported,d.storage(),1e-9);
        assertEquals(0,a.balanceError(),1e-10);assertEquals(0,b.balanceError(),1e-10);
        assertEquals(0,c.balanceError(),1e-10);assertEquals(0,d.balanceError(),1e-10);
    }

    @Test void canonicalFortyTickPersistenceMatchesOneAdvanceAcrossNonalignedLagAndStormEdges() {
        var reach=reach(4996);var history=new CaveRiverFloodHistory.History(List.of(
                new CaveRiverFloodHistory.Interval(37,311,.8),new CaveRiverFloodHistory.Interval(509,733,1.4)));
        var initial=new CaveRiverFloodRouting.State(2.25);
        var whole=CaveRiverFloodHistory.advance(reach,initial,history,0,6000);
        var state=initial;double inflow=0,outflow=0,exported=0;
        for(long at=0;at<6000;at+=40) {
            var step=CaveRiverFloodHistory.advance(reach,state,history,at,Math.min(6000,at+40));
            state=new CaveRiverFloodRouting.State(step.storage());inflow+=step.inflow();outflow+=step.outflow();exported+=step.exported();
        }
        assertEquals(whole.storage(),state.storage(),1e-11);
        assertEquals(whole.inflow(),inflow,1e-11);assertEquals(whole.outflow(),outflow,1e-11);
        assertEquals(whole.exported(),exported,1e-11);
        assertEquals(initial.storage()+inflow-outflow-exported,state.storage(),1e-9);
    }

    @Test void malformedOrOverlappingHistoryFailsClosed() {
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.Interval(-1,2,1));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.Interval(2,2,1));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.Interval(2,3,0));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.Interval(2,3,-1));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.Interval(2,3,Double.NaN));
        var a=new CaveRiverFloodHistory.Interval(2,8,1);var overlap=new CaveRiverFloodHistory.Interval(7,9,1);
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.History(List.of(a,overlap)));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodHistory.History(List.of(overlap,a)));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodHistory.advance(reach(0),
                new CaveRiverFloodRouting.State(21),new CaveRiverFloodHistory.History(List.of()),0,1));
        assertThrows(IllegalArgumentException.class,()->CaveRiverFloodHistory.advance(reach(0),
                new CaveRiverFloodRouting.State(0),new CaveRiverFloodHistory.History(List.of()),2,1));
    }

    private static CaveRiverFloodRouting.Reach reach(int lag) {
        var control=new CaveRiverFloodRouting.Control(CaveRiverFloodRouting.ControlKind.HEAD_STEP,10,50,20,
                7,false,List.of(4,7,10));
        return new CaveRiverFloodRouting.Reach(1,7,99,40,160,2400,lag,List.of(8,12),control);
    }
    private static void same(CaveRiverFloodRouting.Result expected,CaveRiverFloodRouting.Result actual) {
        assertEquals(expected.storage(),actual.storage(),1e-12);assertEquals(expected.inflow(),actual.inflow(),1e-12);
        assertEquals(expected.outflow(),actual.outflow(),1e-12);assertEquals(expected.exported(),actual.exported(),1e-12);
        assertEquals(expected.balanceError(),actual.balanceError(),1e-10);
    }
    private static double sum(double... values){double total=0;for(double value:values)total+=value;return total;}
}
