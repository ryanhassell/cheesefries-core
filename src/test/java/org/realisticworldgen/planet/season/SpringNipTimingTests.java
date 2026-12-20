package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class SpringNipTimingTests {
    private static final long STEP = SeasonStepper.STEP_TICKS;
    private static final long DURATION = Math.round(SeasonLaws.NIP_DAYS * Year.TICKS_A_DAY);

    private record Site(double latitude) implements SeasonField.Climate {
        public int cells() { return 1; }
        public double seasonLatitude(int i) { return latitude; }
        public double annualRainMm(int i) { return 750; }
        public double dailyMeanC(int i, long tick) {
            return 15 + 20 * SeasonalTemperature.weather(-.05f, latitude, Math.floorMod(tick, Year.TICKS),
                    SeasonalTemperature.FULL_SWING_MODEL_UNITS);
        }
    }

    private static SeasonField reload(SeasonField field, long cursor) {
        var copy = field.twin();
        var result = SeasonFieldCodec.decodeInto(SeasonFieldCodec.encode(field, 847, cursor), copy, 847);
        assertTrue(result.ok());
        assertEquals(cursor, result.cursor());
        return copy;
    }

    private static FlowerPhenology.State flower(SeasonField field, long tick) {
        var cell = SeasonLocal.of(field, 0, tick, 64);
        var window = new SeasonWindow(16384, 256, false, 128, 128, 1, 1, tick, new SeasonLocal.Cell[]{cell});
        return FlowerPhenology.state(FlowerPhenology.Flower.DANDELION, window.sample(32, 64, 32), .5);
    }

    @Test void coldSnapExpiresOnTheSameUpdateInPlayAndCatchUp() {
        for (double latitude : new double[]{.75390625, -.75390625, .99609375, -.99609375}) {
            long now = (38 + (latitude < 0 ? 16 : 0)) * Year.TICKS_A_DAY;
            var site = new Site(latitude);
            var climate = new ClimatologySeasonForcing(site);
            var snap = new FrameSeasonForcing(climate, 1, new FrameSeasonForcing.FrameSource() {
                public boolean available() { return true; }
                public FrameSeasonForcing.Sample sample(int i, long tick) {
                    return new FrameSeasonForcing.Sample(-22, 0, .8, 4);
                }
            });
            var live = new SeasonField(site);
            live.spinUp(climate, now - STEP);
            live.step(snap.slice(now - STEP, now));
            assertEquals(SeasonLaws.NIP_DAYS, live.nip(0));
            var jump = reload(live, now);
            for (var step : SeasonStepper.plan(now, now + DURATION).steps()) {
                jump.step(climate.slice(step.from(), step.to()));
            }
            for (long elapsed = 0; elapsed < DURATION; elapsed += STEP) {
                assertEquals(FlowerPhenology.State.DORMANT, flower(live, now + elapsed));
                live.step(climate.slice(now + elapsed, now + elapsed + STEP));
                if (elapsed + STEP == DURATION / 2) live = reload(live, now + elapsed + STEP);
            }
            assertEquals(0, live.nip(0));
            assertEquals(jump.nip(0), live.nip(0));
            assertEquals(FlowerPhenology.State.BLOOM, flower(live, now + DURATION));
            assertEquals(flower(jump, now + DURATION), flower(live, now + DURATION));
        }
    }

    @Test void savedSubTickResidueClearsImmediatelyButARealLastTickStillCounts() {
        var site = new Site(.75390625);
        var climate = new ClimatologySeasonForcing(site);
        var f = new SeasonField(site);
        long tick = 38 * Year.TICKS_A_DAY;
        // Value stored after thirty float subtractions of 1/20 day in older saves.
        f.setState(0, 10, 10, 0, 0, 0, 0, 0, 0, 3.0621885116488556e-7, 1, 0);
        assertFalse(SeasonLocal.of(reload(f, tick), 0, tick, 64).nip());
        f.setState(0, 10, 10, 0, 0, 0, 0, 0, 0, 1.0 / Year.TICKS_A_DAY, 1, 0);
        f = reload(f, tick);
        assertTrue(SeasonLocal.of(f, 0, tick, 64).nip());
        f.step(climate.slice(tick, tick + 1));
        assertEquals(0, f.nip(0));
        assertEquals(0, f.g(0));
        f.step(climate.slice(tick + 1, tick + 2));
        assertTrue(f.g(0) > 0);
    }
}
