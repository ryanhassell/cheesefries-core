package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.season.SeasonSetPlan.*;

class SeasonDayConditionsTests {
    private static final SeasonCalendar CALENDAR = SeasonCalendar.identity();

    private static State north(Topology topology, long now) {
        return northStateFor(new State(0, 1000, false, 0, now, 1, 0), CALENDAR, now, topology);
    }

    @Test void settingTodayNeverSchedulesAWrapAndTomorrowAlwaysAdvancesOneDay() {
        for (var topology : Topology.values()) {
            for (int day = 0; day < Year.DAYS; day++) {
                for (int time : new int[]{0, 11999, 12000, 12001, 18000, 23999}) {
                    long now = day * Year.TICKS_A_DAY + time;
                    int today = SeasonHemisphere.northDay(topology, CALENDAR.phaseExact(now));
                    var state = north(topology, now);
                    assertInstanceOf(AlreadyThere.class, planSetNorthDay(state, today, false));
                    int tomorrow = today % Year.DAYS + 1;
                    var move = assertInstanceOf(Move.class, planSetNorthDay(state, tomorrow, false));
                    assertEquals(Year.TICKS_A_DAY, move.ticks());
                    assertEquals(tomorrow, SeasonHemisphere.northDay(topology, CALENDAR.phaseExact(now + move.ticks())));
                }
            }
        }
    }

    @Test void daySelectionPreservesConfirmationRateAndCatchUpRules() {
        var locked = new State(.75 / Year.DAYS, 0, false, 0, 18000, 1, 0);
        var move = assertInstanceOf(Move.class, planSetNorthDay(locked, 26, false));
        assertEquals(25, move.days());
        assertFalse(move.ready());
        assertTrue(assertInstanceOf(Move.class, planSetNorthDay(locked, 26, true)).ready());
        assertEquals(new RateChange(18000, 1000), move.rateChanges().getFirst());
        assertEquals(new RateChange(18000 + move.ticks(), 0), move.rateChanges().getLast());
        var pending = new State(locked.localPhaseNow(), 1000, true, 1, 18000, 1, 0);
        assertInstanceOf(Refused.class, planSetNorthDay(pending, 1, false));
        assertInstanceOf(Invalid.class, planSetNorthDay(locked, 33, false));
        assertInstanceOf(AlreadyThere.class, planSetNorthPhase(locked, 1.0 / Year.DAYS, false));
    }

    // A temperate land cell at its reference height, no weather anomaly. Same annual
    // temperature and rain formulas as ModelClimate without constructing a planet.
    private record Site(double latitude) implements SeasonField.Climate {
        public int cells() { return 1; }
        public double seasonLatitude(int i) { return latitude; }
        public double annualRainMm(int i) { return AtmosphereInputs.annualRainMm(.5); }
        public double dailyMeanC(int i, long tick) {
            return 15 + SeasonalTemperature.CELSIUS_PER_MODEL_UNIT * SeasonalTemperature.weather(
                    -.1f, latitude, Math.floorMod(tick, Year.TICKS), SeasonalTemperature.FULL_SWING_MODEL_UNITS);
        }
    }

    @Test void eveningDayTargetsReachTheExpectedCropAndIceConditions() {
        for (var topology : new Topology[]{Topology.BOUNDED, Topology.WRAPPED}) {
            var grid = new PlanetGrid(new PlanetConfig(16384, 256, 32, .7, 1, .45, 63, topology, true));
            int cell = grid.cellAt(32.5, -4096.5);
            if (topology == Topology.WRAPPED) assertEquals(cell, grid.cellAt(32.5 + 16384, -4096.5 - 16384));
            var site = new Site(grid.latitude(cell));
            long now = 882000;
            assertTrue(CropSeason.growthChance(site.dailyMeanC(0, now)) > 0);
            var autumn = assertInstanceOf(Move.class, planSetNorthDay(north(topology, now), 22, false));
            assertEquals(0, CropSeason.growthChance(site.dailyMeanC(0, now + autumn.ticks())));

            now = 954000;
            var forcing = new ClimatologySeasonForcing(site);
            var field = new SeasonField(site);
            field.spinUp(forcing, now);
            assertEquals(0, Math.round(field.ice(0)));
            var winter = assertInstanceOf(Move.class, planSetNorthDay(north(topology, now), 25, false));
            for (var step : SeasonStepper.plan(now, now + winter.ticks()).steps()) {
                field.step(forcing.slice(step.from(), step.to()));
            }
            assertTrue(Math.round(field.ice(0)) > 0);
        }
    }
}
