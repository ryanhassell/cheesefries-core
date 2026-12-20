package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SeasonClockTests {
    @Test void aDistantYearKeepsTheSameSunAtEachFineStep() {
        long epoch = (Long.MAX_VALUE / Year.TICKS - 1) * Year.TICKS;
        for (long year : new long[]{epoch, -epoch, -Year.TICKS}) {
            for (long t = 0; t < Year.TICKS; t += 1200) {
                assertEquals(SeasonLaws.daylightDays(t, t + 1200),
                        SeasonLaws.daylightDays(year + t, year + t + 1200), 1e-12);
                assertEquals(SeasonLaws.sunIntegralDays(t, t + 1200),
                        SeasonLaws.sunIntegralDays(year + t, year + t + 1200), 1e-12);
            }
        }
    }

    @Test void aNonWrappingCoatWindowIsOnlyOpenBetweenItsTwoEdges() {
        assertFalse(SeasonCoat.inWindow(.24, 0, .25, .50));
        assertTrue(SeasonCoat.inWindow(.25, 0, .25, .50));
        assertFalse(SeasonCoat.inWindow(.50, 0, .25, .50));
        assertEquals(SeasonCoat.Coat.SUMMER, SeasonCoat.coatAt(.8, -14, 0, .25, .50));
        assertEquals(SeasonCoat.Coat.WINTER, SeasonCoat.coatAt(.4, -14, 0, .25, .50));
        assertTrue(RabbitCoatRule.wantsWhite(.875, -14, 0));
        assertTrue(RabbitCoatRule.wantsWhite(.05, -14, 0));
        assertFalse(RabbitCoatRule.wantsWhite(.375, -14, 0));
        assertFalse(RabbitCoatRule.wantsWhite(.875, 1, 0));
    }

    @Test void extremeTicksStillApplyTheExactRateAndOnlySaturateTheFinalResult() {
        var identity = SeasonCalendar.identity();
        for (long tick : new long[]{Long.MIN_VALUE, -1, 0, Long.MAX_VALUE}) {
            assertEquals(tick, identity.seasonTick(tick));
            assertEquals(Year.phase(tick), identity.phase(tick));
        }
        var quarter = new SeasonCalendar.Segment(Long.MIN_VALUE, -3, 250);
        assertEquals((1L << 62) - 4, quarter.seasonTickAt(Long.MAX_VALUE));
        var reverse = new SeasonCalendar.Segment(Long.MAX_VALUE, 3, 250);
        assertEquals(3 - (1L << 62), reverse.seasonTickAt(Long.MIN_VALUE));
        var cancelling = new SeasonCalendar.Segment(Long.MIN_VALUE, Long.MIN_VALUE, 1000);
        assertEquals(Long.MAX_VALUE, cancelling.seasonTickAt(Long.MAX_VALUE));
        var fast = new SeasonCalendar.Segment(0, -4, 4000);
        assertEquals(Long.MAX_VALUE, fast.seasonTickAt(Long.MAX_VALUE));
        assertEquals(Long.MIN_VALUE, fast.seasonTickAt(Long.MIN_VALUE));
        assertEquals(Long.MAX_VALUE, SeasonCalendar.startingAt(Long.MAX_VALUE).seasonTick(1));
        var calendar = SeasonCalendar.of(List.of(quarter, new SeasonCalendar.Segment(Long.MAX_VALUE, 1L << 62, 0)));
        assertEquals(calendar, SeasonCalendar.fromLongs(calendar.toLongs()));
    }

    @Test void negativePruningCannotThrowAwayNewRateChanges() {
        var calendar = SeasonCalendar.identity().withRate(1200, 250).withRate(2400, 0);
        assertSame(calendar, calendar.prune(Long.MIN_VALUE));
        assertSame(calendar, calendar.prune(Year.TICKS + 1200));
        assertEquals(2, calendar.prune(Year.TICKS + 1201).size());
        assertFalse(calendar.hasRoomFor(Integer.MAX_VALUE));
        assertFalse(calendar.hasRoomFor(-1));
        assertEquals(1199, calendar.seasonTick(1199));
        assertEquals(1499, calendar.seasonTick(2399));
        assertEquals(1500, calendar.seasonTick(Long.MAX_VALUE));
    }

    @Test void signedDayClockDiscontinuitiesKeepTheOneYearCapAndNeverReplayARewind() {
        var policy = WeatherClock.Policy.climatology(1280);
        var source = new WeatherClock.Source(1, 2, 3, 4);
        var start = WeatherClock.initial(policy, source, Long.MIN_VALUE, 0);
        var jump = WeatherClock.advance(policy, source, start, Long.MAX_VALUE, 1);
        assertEquals(WeatherClock.Observation.JUMPED, jump.observation());
        assertEquals(Year.TICKS, jump.accruedTicks());
        assertEquals(1280, jump.processedTicks());
        var back = WeatherClock.advance(policy, source, jump.state(), Long.MIN_VALUE, 2);
        assertEquals(WeatherClock.Observation.REANCHORED, back.observation());
        assertEquals(0, back.accruedTicks());
        assertEquals(jump.state().targetWeatherTick(), back.state().targetWeatherTick());
        assertEquals(Year.TICKS - 2560, back.state().pendingTicks());
        assertThrows(IllegalArgumentException.class, () -> WeatherClock.advance(policy, source, back.state(), 0, 1));
    }

    @Test void aSeasonSkipMustNotScheduleItsRestoreInThePast() {
        for (int rate : new int[]{0, 250, 1000, 4000}) {
            var now = new SeasonSetPlan.State(.1, rate, false, 0, Long.MAX_VALUE - 100, 1, 0);
            assertInstanceOf(SeasonSetPlan.Refused.class, SeasonSetPlan.planSkip(now, 1, true));
            var fits = new SeasonSetPlan.State(.1, rate, false, 0, Long.MAX_VALUE - Year.TICKS_A_DAY, 1, 0);
            var move = assertInstanceOf(SeasonSetPlan.Move.class, SeasonSetPlan.planSkip(fits, 1, true));
            if (rate != 1000) assertEquals(Long.MAX_VALUE, move.rateChanges().getLast().atWeatherTick());
        }
    }

    @Test void annualEventsCanStartOnAnUnwrappedDayAcrossAYearBoundary() {
        for (int first : new int[]{-1, -65, 33, 63, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            int local = Math.floorMod(first, Year.DAYS);
            for (int day = -32; day < 32; day++) {
                long t = day * Year.TICKS_A_DAY + 6000;
                assertEquals(Year.inWindow(t, local, 3), Year.inWindow(t, first, 3));
                assertEquals(Year.window(t, local, 3), Year.window(t, first, 3));
            }
        }
    }
}
