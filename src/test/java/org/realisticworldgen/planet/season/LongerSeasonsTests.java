package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class LongerSeasonsTests {
    @Test void eightCalendarDaysNowTakeEightyMinecraftDays() {
        var c=SeasonCalendar.identity().forPlay(0);
        assertEquals(100,c.rateMilli(0));
        for(int quarter=1;quarter<=4;quarter++) {
            long boundary=80L*quarter*Year.TICKS_A_DAY;
            assertEquals(Year.TICKS*quarter/4-1,c.seasonTick(boundary-1));
            assertEquals(Year.TICKS*quarter/4,c.seasonTick(boundary));
        }
        assertEquals(0,c.phaseExact(320*Year.TICKS_A_DAY));
        assertThrows(IllegalArgumentException.class,()->c.withRate(1,99));
    }

    @Test void upgradeAtAnArbitraryDatePreservesHistoryAndNeverRunsTwice() {
        long now=1173600;
        for(long offset:new long[]{0,17,24000,Year.TICKS*3L}) {
            var previous=SeasonCalendar.startingAt(offset);
            var next=previous.forPlay(now);
            assertEquals(previous.phaseExact(now),next.phaseExact(now));
            for(long t:new long[]{-17,0,now-1,now}) assertEquals(previous.seasonTick(t),next.seasonTick(t));
            assertEquals(previous.seasonTick(now)+2400,next.seasonTick(now+24000));
            var saved=SeasonCalendar.fromLongs(next.toLongs());
            assertEquals(next,saved);
            assertSame(saved,saved.forPlay(now+1));
            var pruned=saved.prune(now+Year.TICKS+1);
            assertEquals(1,pruned.size());
            assertSame(pruned,pruned.forPlay(now+Year.TICKS+10));
            assertEquals(next.seasonTick(now+Year.TICKS+10),pruned.seasonTick(now+Year.TICKS+10));
        }
    }

    @Test void operatorSkipMovesTheRequestedDaysThenResumesSlowPlay() {
        long now=3*Year.TICKS_A_DAY;
        var play=SeasonCalendar.identity().forPlay(now);
        var state=new SeasonSetPlan.State(play.phaseExact(now),play.rateMilli(now),false,0,now,play.size(),0);
        var plan=assertInstanceOf(SeasonSetPlan.Move.class,SeasonSetPlan.planSkip(state,6,true));
        assertEquals(2,plan.rateChanges().size());
        for (var step:plan.rateChanges()) play=play.withRate(step.atWeatherTick(),step.rateMilli());
        long end=now+6*Year.TICKS_A_DAY;
        assertEquals(end,play.seasonTick(end));
        assertEquals(100,play.rateMilli(end));
        assertEquals(end+2400,play.seasonTick(end+Year.TICKS_A_DAY));
    }

    @Test void aLockedOrScheduledCalendarIsNeverOverwritten() {
        for(int r:new int[]{0,100,250,1250,4000}) {
            var custom=SeasonCalendar.identity().withRate(0,r);
            assertSame(custom,custom.forPlay(1000));
        }
        var future=SeasonCalendar.identity().withRate(1500,400);
        assertSame(future,future.forPlay(500));
    }
}
