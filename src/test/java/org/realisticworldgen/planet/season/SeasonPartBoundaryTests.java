package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.season.SeasonCalendar.*;
import static org.realisticworldgen.planet.season.SeasonHemisphere.*;
import static org.realisticworldgen.planet.season.SeasonSetPlan.*;

class SeasonPartBoundaryTests {
    @Test void setAndQueryAgreeBeforeAtAndAfterEveryThird() {
        var calendar = SeasonCalendar.identity();
        long width = Year.TICKS / 12;
        for (var topology : Topology.values()) {
            for (var side : Side.values()) {
                double latitude = seasonLatitudeOf(topology, side);
                var target = Target.of(topology, Request.HERE, latitude);
                for (int edge = 0; edge < 12; edge++) {
                    for (int delta = -1; delta <= 1; delta++) {
                        long tick = edge * width + delta;
                        long local = Math.floorMod(tick + (latitude < 0 ? Year.TICKS / 2 : 0), Year.TICKS);
                        int third = (int) (local / width);
                        var season = Season.values()[third / 3];
                        var expected = Part.values()[third % 3];
                        var state = stateFor(State.at(0), calendar, tick, target);
                        assertEquals(expected, Part.ofPhase(season, state.localPhaseNow()));
                        assertEquals(expected, Part.ofPhase(season, sidePhase(topology, calendar.phase(tick), side)));
                        assertInstanceOf(AlreadyThere.class, planSet(state, season, expected, false, target));
                    }
                }
            }
        }
    }

    @Test void sleepAndReloadAtLateSpringDoNotTriggerAnotherDay() {
        var source = new WeatherClock.Source(1, 2, 847, 0);
        var policy = WeatherClock.Policy.climatology(CLOCK_DRAIN_TICKS_PER_TICK);
        // A backward time command leaves the weather cursor ahead of the day clock.
        var start = WeatherClock.initial(policy, source, 500992, 1000);
        var rewind = WeatherClock.advance(policy, source, start, 493000, 1001);
        assertEquals(WeatherClock.Observation.REANCHORED, rewind.observation());
        var sleep = WeatherClock.advance(policy, source, rewind.state(), 504000, 1002);
        assertEquals(WeatherClock.Observation.JUMPED, sleep.observation());
        var clock = sleep.state();
        for (int i = 1; i <= 8; i++) {
            clock = WeatherClock.advance(policy, source, clock, 504000 + i, 1002 + i).state();
        }
        assertEquals(0, clock.pendingTicks());
        long now = clock.processedWeatherTick();
        assertEquals(512000, now);
        var calendar = SeasonCalendar.fromLongs(SeasonCalendar.identity().toLongs());
        var north = Target.of(Topology.BOUNDED, Request.NORTH, 0);
        var state = stateFor(new State(0, 1000, false, 0, now, 1, 0), calendar, now, north);
        assertTrue(queryLine(Topology.BOUNDED, calendar.phase(now), north).startsWith("late-spring"));
        assertInstanceOf(AlreadyThere.class, planSet(state, Season.SPRING, Part.LATE, false, north));
        assertInstanceOf(Move.class, planSet(state, Season.SUMMER, Part.MID, false, north));
    }
}
