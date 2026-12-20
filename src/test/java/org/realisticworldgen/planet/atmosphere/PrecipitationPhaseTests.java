package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class PrecipitationPhaseTests {
    private static final double RATE = .012;

    private static WeatherSample sample(WeatherFrame a, WeatherFrame b, double x, int tick) {
        return WeatherSampler.sample(a, b, x, 64, 0, 63, tick, null);
    }

    @Test void dryAirDoesNotTurnIncomingSnowIntoRainAcrossAFrameBoundary() {
        var dry = new SamplerTestFrames.Grid(8, 512).frame(0, 847);
        var snow = new SamplerTestFrames.Grid(8, 512).all(PRECIP, RATE).all(RAIN_FRAC, 0).frame(1, 847);
        var end = sample(dry, snow, 0, 100);
        for (int tick = 0; tick <= 100; tick++) {
            var s = sample(dry, snow, 0, tick);
            assertEquals(0, s.rainMmPerTick, 1e-14);
            assertEquals(end.snowMmPerTick * (tick / 100.0), s.snowMmPerTick, 1e-9);
        }
    }

    @Test void dryFrozenTerrainBesideWarmRainContributesNoSnow() {
        var edge = new SamplerTestFrames.Grid(8, 512).all(RAIN_FRAC, 0);
        for (int z = 0; z < 8; z++) for (int x = 4; x < 8; x++)
            edge.set(x, z, PRECIP, RATE).set(x, z, RAIN_FRAC, 1);
        var frame = edge.frame(0, 847);
        double last = 0;
        for (int x = -1024; x <= 1024; x += 16) {
            var s = sample(frame, frame, x, 0);
            assertEquals(0, s.snowMmPerTick, 1e-14);
            assertTrue(s.rainMmPerTick >= last - 1e-12);
            last = s.rainMmPerTick;
        }
        assertTrue(last > .01);
    }

    @Test void unequalRainAndSnowRatesBlendByDeliveredWater() {
        var rain = new SamplerTestFrames.Grid(8, 512).all(PRECIP, .002).frame(0, 847);
        var snow = new SamplerTestFrames.Grid(8, 512).all(PRECIP, .02).all(RAIN_FRAC, 0).frame(1, 847);
        var mix = sample(rain, snow, 0, 50);
        assertEquals(sample(rain, snow, 0, 0).rainMmPerTick / 2, mix.rainMmPerTick, 1e-12);
        assertEquals(sample(rain, snow, 0, 100).snowMmPerTick / 2, mix.snowMmPerTick, 1e-12);
    }

    @Test void aPassingCoreUsesLocalPhaseEvenOnADryGrid() {
        for (int liquid : new int[]{0, 1}) {
            var frame = new SamplerTestFrames.Grid(8, 512).all(RAIN_FRAC, liquid)
                    .cell(SamplerTestFrames.storm(7, 0, 0, 0, 0), RATE).frame(0, 847);
            var s = sample(frame, frame, 0, 0);
            assertTrue(s.rainMmPerTick + s.snowMmPerTick > 0);
            assertEquals(0, liquid == 0 ? s.rainMmPerTick : s.snowMmPerTick, 1e-14);
        }
    }
}
