package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class SeasonColdHourTests {
    private static final long DAY = Year.TICKS_A_DAY, COLD = 21000;

    // Seed 847, 8192 blocks / 64 cells, bounded. Land cells 2855 and 165.
    private record Site(double latitude, float temperature) implements SeasonField.Climate {
        public int cells() { return 1; }
        public double seasonLatitude(int i) { return latitude; }
        public double annualRainMm(int i) { return 500; }
        public double dailyMeanC(int i, long tick) {
            return 15 + 20 * SeasonalTemperature.weather(temperature, latitude,
                    Math.floorMod(tick, Year.TICKS), SeasonalTemperature.FULL_SWING_MODEL_UNITS);
        }
        long shift() { return latitude < 0 ? Year.TICKS / 2 : 0; }
    }

    private static final Site[] SITES = {new Site(.390625, -1f), new Site(-.921875, -.85519266f)};

    @Test void coldHourAfterWindowOpensMatchesTwentyLiveSteps() {
        for (var site : SITES) {
            long start = 9 * DAY;
            var calendar = SeasonCalendar.startingAt(site.shift()).withRate(0, 1500);
            var forcing = new ClimatologySeasonForcing(site, calendar::seasonTick);
            var coarse = new SeasonField(site);
            coarse.spinUp(forcing, start);
            assertFalse(coarse.frostKilled(0));
            var fine = coarse.twin();
            fine.copyStateFrom(coarse);
            var step = SeasonStepper.plan(start, start + 2 * DAY).steps().getFirst();
            assertTrue(step.coarse());
            var slice = forcing.slice(step.from(), step.to());
            assertTrue(slice.minimumC(0, SeasonLaws.AD_LAND) < SeasonLaws.HARD_FREEZE_C);
            coarse.step(slice);
            for (long t = start; t < start + DAY; t += 1200) fine.step(forcing.slice(t, t + 1200));
            assertTrue(fine.frostKilled(0));
            assertTrue(coarse.frostKilled(0), site.toString());
            assertTrue(coarse.s(0) >= SeasonLaws.HARD_FREEZE_S);
            var saved = SeasonFieldCodec.encode(coarse, 847, start + DAY);
            var copy = coarse.twin();
            assertTrue(SeasonFieldCodec.decodeInto(saved, copy, 847).ok());
            assertTrue(copy.frostKilled(0));
        }
    }

    @Test void negativeSpinUpHourBeforeWindowCannotKillFlowersAtItsLaterMidpoint() {
        for (var site : SITES) {
            var calendar = SeasonCalendar.startingAt(site.shift() + 14 * DAY + 6000);
            var forcing = new ClimatologySeasonForcing(site, calendar::seasonTick);
            var slice = forcing.slice(-6000, 18000);
            assertEquals(.125, slice.coldPosition());
            assertTrue(slice.minimumC(0, SeasonLaws.AD_LAND) < SeasonLaws.FLOWER_KILL_C);
            var field = new SeasonField(site);
            field.step(slice);
            assertFalse(field.frostKilled(0));
        }
    }

    @Test void rateChangeAtMinimumKeepsExactLocalBoundaryWithOrWithoutFrame() {
        long opening = Math.round(SeasonLaws.FROST_WINDOW_FROM * Year.TICKS);
        for (var site : SITES) for (int diff : new int[]{-1, 0, 1}) {
            // The accelerated tail would put a linearly interpolated minimum well past the boundary.
            var calendar = SeasonCalendar.startingAt(site.shift() + opening + diff - COLD).withRate(COLD, 4000);
            var base = new ClimatologySeasonForcing(site, calendar::seasonTick);
            var framed = new FrameSeasonForcing(base, 1, new FrameSeasonForcing.FrameSource() {
                public boolean available() { return true; }
                public FrameSeasonForcing.Sample sample(int cell, long tick) {
                    return new FrameSeasonForcing.Sample(0, 0, .25, 2);
                }
            });
            for (SeasonForcing forcing : new SeasonForcing[]{base, framed}) {
                var field = new SeasonField(site);
                var slice = forcing.slice(0, DAY);
                assertTrue(slice.minimumC(0, SeasonLaws.AD_LAND) < SeasonLaws.FLOWER_KILL_C);
                field.step(slice);
                assertEquals(diff >= 0, field.frostKilled(0), site + " diff " + diff);
            }
        }
    }
}
