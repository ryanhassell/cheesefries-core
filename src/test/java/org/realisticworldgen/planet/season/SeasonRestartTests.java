package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class SeasonRestartTests {
    private static final long SUMMER = 12L * Year.TICKS_A_DAY, WINTER = 28L * Year.TICKS_A_DAY;
    private static final SeasonField.Climate CLIMATE = new SeasonField.Climate() {
        public int cells() { return 2; }
        public double seasonLatitude(int i) { return i == 0 ? .7 : -.7; }
        public double annualRainMm(int i) { return 500; }
        public double dailyMeanC(int i, long t) {
            double phase = SeasonLaws.localPhase(t, seasonLatitude(i));
            return 6 + 20 * Math.cos(2 * Math.PI * (phase - Year.SUMMER));
        }
    };
    private final SeasonForcing fallback = new ClimatologySeasonForcing(CLIMATE);
    private final SeasonField field = new SeasonField(CLIMATE);

    @Test void restoringTheSameModelAtAnEarlierTimeCannotKeepAFutureWinter() {
        field.spinUp(fallback, WINTER);
        assertEquals(0, CropSeason.growthChance(field.tDay(0)));
        var bytes = SeasonFieldCodec.encode(field, 847, WINTER);
        var init = SeasonStepper.initialise(field, bytes, 847, fallback, SUMMER + 35);
        assertEquals(SUMMER, init.cursor());
        assertEquals(SeasonStepper.Origin.RESPUN_STALE, init.origin());
        assertEquals(1, CropSeason.growthChance(field.tDay(0)));
        assertEquals(0, CropSeason.growthChance(field.tDay(1)));
        assertEquals(1, SeasonStepper.plan(init.cursor(), SUMMER + 1200).steps().size());
        var fresh = field.twin();
        fresh.spinUp(fallback, SUMMER);
        assertArrayEquals(SeasonFieldCodec.encode(fresh, 847, SUMMER), SeasonFieldCodec.encode(field, 847, SUMMER));
    }

    @Test void ordinaryReloadAndAClockWithoutWeatherUseTheRightSnapshotAndAdvanceThroughSleep() {
        field.spinUp(fallback, -1200);
        var bytes = SeasonFieldCodec.encode(field, 847, -1200);
        var init = SeasonStepper.initialise(field, bytes, 847, fallback, -1);
        assertEquals(SeasonStepper.Origin.LOADED, init.origin());
        assertEquals(-1200, init.cursor());
        assertArrayEquals(bytes, SeasonFieldCodec.encode(field, 847, init.cursor()));
        var unavailable = new FrameSeasonForcing(fallback, 2, new FrameSeasonForcing.FrameSource() {
            public boolean available() { return false; }
            public FrameSeasonForcing.Sample sample(int i, long t) { throw new AssertionError("no frame"); }
        });
        var plan = SeasonStepper.plan(-1200, 10_800);
        assertEquals(10, plan.steps().size());
        var noModule = field.twin();
        noModule.copyStateFrom(field);
        for (var work : new SeasonField[]{field, noModule}) {
            var runner = new SeasonStepper(work, work.twin(), work == field ? unavailable : null,
                    fallback, (kind, error) -> fail(kind, error), -1200, 0, () -> 0);
            assertEquals(0, runner.run(plan));
            assertEquals(10_800, runner.cursor());
            assertTrue(work.allFinite());
        }
        assertEquals(0, unavailable.lastFrameCells());
        assertArrayEquals(SeasonFieldCodec.encode(noModule, 847, 10_800), SeasonFieldCodec.encode(field, 847, 10_800));
        assertEquals(SeasonStepper.Origin.SPUN_UP, SeasonStepper.initialise(field, bytes, 848, fallback, SUMMER).origin());
        assertEquals(1, CropSeason.growthChance(field.tDay(0)));
    }

    @Test void aVeryOldCursorCannotOverflowIntoAnApparentlyRecentSnapshot() {
        long old = (Long.MIN_VALUE / 1200) * 1200;
        var init = SeasonStepper.initialise(field, SeasonFieldCodec.encode(field, 847, old), 847, fallback, 1200);
        assertEquals(1200, init.cursor());
        assertEquals(SeasonStepper.Origin.RESPUN_STALE, init.origin());
        var plan = SeasonStepper.plan(old, 1200);
        assertTrue(plan.respin());
        assertTrue(plan.steps().isEmpty());
        assertFalse(SeasonStepper.plan(old, old + 1200).respin());
        assertThrows(IllegalArgumentException.class, () -> SeasonStepper.boundary(Long.MIN_VALUE));
        assertThrows(IllegalArgumentException.class, () -> SeasonStepper.plan(1, 1200));
        assertThrows(ArithmeticException.class, () -> field.spinUp(fallback, old));
        assertTrue(SeasonStepper.plan(0, Year.TICKS).respin());
        assertFalse(SeasonStepper.plan(0, Year.TICKS - 1).respin());
    }

    @Test void dimensionAndGenerationChangesNeedTheirOwnClock() {
        var policy = WeatherClock.Policy.climatology(1200);
        var source = new WeatherClock.Source(4, 5, 847, 1);
        var previous = WeatherClock.initial(policy, source, WINTER, 40);
        for (var other : new WeatherClock.Source[]{new WeatherClock.Source(4, 6, 847, 1),
                new WeatherClock.Source(4, 5, 847, 2), new WeatherClock.Source(7, 5, 847, 1)}) {
            assertThrows(IllegalArgumentException.class, () -> WeatherClock.advance(policy, other, previous, SUMMER, 41));
            var clock = WeatherClock.initial(policy, other, SUMMER, 0);
            var calendar = SeasonCalendar.identity();
            for (double lat : new double[]{.7, -.7}) {
                boolean old = RabbitCoatRule.wantsWhite(calendar.localPhaseExact(previous.processedWeatherTick(), lat), -14, 0);
                boolean now = RabbitCoatRule.wantsWhite(calendar.localPhaseExact(clock.processedWeatherTick(), lat), -14, 0);
                assertEquals(lat > 0, old);
                assertNotEquals(old, now);
                assertEquals(old ? RabbitCoatRule.Action.RESTORE : RabbitCoatRule.Action.TURN_WHITE,
                        RabbitCoatRule.decide(old ? "white" : "brown", old ? "brown" : null, now));
            }
        }
    }

    @Test void unloadedServiceNeverPinsHistoryAndReactivatedSnapshotFollowsTheNewClock() {
        long[] head = {SeasonLedgerCursor.NO_LEDGER};
        var cursor = new SeasonLedgerCursor(() -> head[0]);
        assertEquals(SeasonLedgerCursor.NO_LEDGER, cursor.supplier().getAsLong());
        head[0] = WINTER + 1200;
        cursor.snapshotWritten(WINTER);
        cursor.markAlive();
        assertEquals(WINTER, cursor.report());
        cursor.markDead();
        assertEquals(WINTER + 1200, cursor.report());
        head[0] = SeasonLedgerCursor.NO_LEDGER;
        assertEquals(SeasonLedgerCursor.NO_LEDGER, cursor.report());
        // The adapter binds a fresh field snapshot before restarting a worker.
        head[0] = SUMMER + 1200;
        cursor.snapshotWritten(SUMMER);
        cursor.markAlive();
        assertEquals(SUMMER, cursor.report());
    }

    @Test void weatherLossAfterAValidFrameReturnsToTheClimatology() {
        boolean[] available = {true};
        var frames = new FrameSeasonForcing(fallback, 2, new FrameSeasonForcing.FrameSource() {
            public boolean available() { return available[0]; }
            public FrameSeasonForcing.Sample sample(int i, long t) {
                return i == 0 ? new FrameSeasonForcing.Sample(10, .001, .8, 2) : null;
            }
        });
        var base = fallback.slice(0, 1200);
        var live = frames.slice(0, 1200);
        assertEquals(1, frames.lastFrameCells());
        assertEquals(base.temperature(0) + 10, live.temperature(0));
        assertEquals(base.temperature(1), live.temperature(1));
        available[0] = false;
        var offline = frames.slice(0, 1200);
        assertEquals(0, frames.lastFrameCells());
        assertEquals(base.temperature(0), offline.temperature(0));
        assertEquals(base.precipitationMm(0), offline.precipitationMm(0));
    }

    @Test void aWholeYearOffsetCannotChangeTheSeasonField() {
        long epoch = (Long.MAX_VALUE / Year.TICKS - 1) * Year.TICKS;
        for (long year : new long[]{epoch, -epoch, -Year.TICKS}) {
            field.spinUp(fallback, 0);
            var other = field.twin();
            other.spinUp(fallback, year);
            for (long t = 0; t < Year.TICKS; t += 1200) {
                field.step(fallback.slice(t, t + 1200));
                other.step(fallback.slice(year + t, year + t + 1200));
                for (int i = 0; i < field.size(); i++) {
                    assertEquals(field.flags(i), other.flags(i));
                    assertEquals(field.s(i), other.s(i));
                    assertEquals(field.g(i), other.g(i));
                    assertEquals(field.frost(i), other.frost(i));
                }
            }
        }
    }
}
