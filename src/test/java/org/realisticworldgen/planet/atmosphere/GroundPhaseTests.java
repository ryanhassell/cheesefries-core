package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class GroundPhaseTests {
    private static SamplerTestFrames.Grid grid(double ts, int height, double liquid) {
        return new SamplerTestFrames.Grid(8, 512).all(T_DAY, ts).all(T_SURF, ts)
                .all(H_MEAN_Y, height).all(PRECIP, .013).all(RAIN_FRAC, liquid);
    }

    private static WeatherSample at(WeatherFrame frame, double ground) {
        return WeatherSampler.sample(frame, null, 0, ground + 1, 0, ground, 0, null);
    }

    @Test void theSeaSurfaceIsTheAirBoundaryEvenBesideASlope() {
        var ocean = grid(2.5, -48, 1);
        var sea = at(ocean.frame(0, 847), 63);
        assertEquals(2.41, sea.airC, 1e-5);
        // Hold the marine skin inputs fixed. Both seabeds are fully underwater.
        assertEquals(at(grid(2.5, 40, 1).frame(0, 847), 63).surfaceC, sea.surfaceC);
        for (int x = 4; x < 8; x++) for (int z = 0; z < 8; z++)
            ocean.set(x, z, H_MEAN_Y, 163).set(x, z, T_SURF, -6.5);
        // An equal blend of sea and land at a common sea-level temperature.
        assertEquals(2.41, at(ocean.frame(0, 847), 63).airC, 1e-5);
    }

    @Test void precipitationFollowsTheGroundAndConservesWaterThroughTheSnowline() {
        var frame = grid(9, 63, 1).all(T_DAY, -6).frame(0, 847);
        var low = at(frame, 63);
        assertTrue(low.rainIntensity > .1);
        var airborne = WeatherSampler.sample(frame, null, 0, 550, 0, 63, 0, null);
        assertTrue(airborne.airC < -10);
        assertEquals(low.rainMmPerTick, airborne.rainMmPerTick);
        assertEquals(0, airborne.snowMmPerTick);
        for (int y = 115; y <= 263; y++) {
            var sample = at(frame, y);
            double expected = AtmosColumn.liquidFraction(-22, 9 - AtmosColumn.GAMMA * (y - 63));
            assertEquals(low.rainMmPerTick * expected, sample.rainMmPerTick, 1e-8, "liquid at " + y);
            assertEquals(low.rainMmPerTick * (1 - expected), sample.snowMmPerTick, 1e-8, "solid at " + y);
            assertEquals(0, sample.sleet);
            assertEquals(0, sample.freezingRain);
        }
        var valley = at(grid(-9, 263, 0).frame(0, 847), 63);
        assertEquals(low.rainMmPerTick, valley.rainMmPerTick);
        assertEquals(0, valley.snowMmPerTick);
    }

    @Test void aWarmLayerMayStillCarryLiquidToASlightlyColderSlope() {
        var frame = grid(9, 63, 1).frame(0, 847);
        var shallow = at(frame, 185);
        assertTrue(shallow.airC < -1);
        assertEquals(at(frame, 63).rainMmPerTick, shallow.rainMmPerTick);
        assertEquals(0, shallow.freezingRain + shallow.sleet);
        assertEquals(shallow.rainMmPerTick, at(frame, 350).snowMmPerTick);
    }

    @Test void knownInversionsKeepGlazeUntilTheColdLayerCanRefreezeTheDrops() {
        var front = grid(-1, 100, 1).all(FLAGS, 1 << WeatherFrame.FLAG_FREEZING).frame(0, 847);
        var shallow = at(front, 110);
        assertEquals(1, shallow.freezingRain);
        assertEquals(0, shallow.sleet);
        var deep = at(front, 350);
        assertTrue(AtmosColumn.sleet(-10, deep.airC));
        assertEquals(0, deep.freezingRain);
        assertEquals(0, deep.rainMmPerTick);
        assertEquals(shallow.rainMmPerTick, deep.snowMmPerTick);
        assertEquals(deep.snowIntensity, deep.sleet, 1e-6);
        var frozen = grid(-7, 190, 0).all(FLAGS, 1 << WeatherFrame.FLAG_SLEET).frame(0, 847);
        var cold = at(frozen, 240);
        assertTrue(cold.sleet > .1);
        assertEquals(cold.snowIntensity, cold.sleet, 1e-6);
        var thaw = at(frozen, 63);
        assertEquals(cold.snowMmPerTick, thaw.rainMmPerTick);
        assertEquals(0, thaw.snowMmPerTick + thaw.sleet + thaw.freezingRain);
    }

    @Test void aPassingCoreObeysLocalAltitudeWithoutChangingItsWater() {
        var frame = grid(8, 63, 1).all(PRECIP, 0)
                .cell(SamplerTestFrames.storm(7, 0, 0, 0, 0), .012).frame(0, 847);
        var warm = at(frame, 63);
        var cold = at(frame, 350);
        assertTrue(warm.rainMmPerTick > 0);
        assertEquals(warm.rainMmPerTick, cold.snowMmPerTick);
        assertEquals(0, cold.rainMmPerTick + cold.freezingRain + cold.sleet);
        assertEquals(warm.rainMmPerTick, at(frame, Double.NaN).rainMmPerTick);
    }

    @Test void aRisingSlopeCrossesTheRefreezingBoundaryGradually() {
        var front = grid(-1, 100, 1).all(FLAGS, 1 << WeatherFrame.FLAG_FREEZING).frame(0, 847);
        double amount = at(front, 100).rainMmPerTick;
        double previous = 0;
        for (int y = 101; y <= 350; y++) {
            var sample = at(front, y);
            assertEquals(amount, sample.rainMmPerTick + sample.snowMmPerTick, 1e-8);
            assertEquals(sample.snowIntensity, sample.sleet, 1e-6);
            double fraction = sample.snowMmPerTick / amount;
            assertTrue(fraction >= previous - 1e-7 && fraction - previous < .1);
            previous = fraction;
        }
        assertEquals(1, previous, 1e-6);
    }
}
