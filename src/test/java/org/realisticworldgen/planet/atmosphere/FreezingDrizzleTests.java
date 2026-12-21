package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class FreezingDrizzleTests {
    private static final int ICE = 1 << WeatherFrame.FLAG_FREEZING;
    private static final int DRIZZLE = 1 << WeatherFrame.FLAG_DRIZZLE;
    private static final WeatherSampler.Surface DRY = new WeatherSampler.Surface() {
        public double groundMoisture(double x, double z) { return .2; }
        public double nearbyWater(double x, double z) { return 0; }
        public double skyView(double x, double z) { return 1; }
        public double windFactor(double x, double z, double heading, double ground) { return 1; }
    };

    private static SamplerTestFrames.Grid front(double coldRate) {
        var g = new SamplerTestFrames.Grid(8, 512).all(T_SURF, 9).all(PRECIP, .012).all(FLAGS, DRIZZLE);
        for (int z = 0; z < 8; z++) for (int x = 0; x < 4; x++)
            g.set(x, z, T_SURF, -1).set(x, z, FLAGS, ICE).set(x, z, PRECIP, coldRate);
        return g;
    }

    private static WeatherSample sample(WeatherFrame a, WeatherFrame b, int tick) {
        return WeatherSampler.sample(a, b, 0, 65, 0, 63, tick, DRY, null);
    }

    @Test void dryColdNeighbourCannotMakeWeakWarmDrizzleAHazard() {
        var f = front(0).frame(0, 847);
        var s = sample(f, f, 0);
        assertTrue(s.airC > 0 && s.rainIntensity > .05 && s.rainIntensity < .10);
        assertEquals(1, s.drizzle);
        assertEquals(0, s.freezingRain);
    }

    @Test void noFreezingRainOnEitherEdgeOfRepeatedWarmShowers() {
        for (int step = 0; step < 6; step++) {
            var wet = front(0).all(T_SURF, 9).all(FLAGS, DRIZZLE).all(PRECIP, .006);
            var dry = front(0).all(T_SURF, -1).all(FLAGS, ICE).all(PRECIP, 0);
            var a = (step % 2 == 0 ? dry : wet).frame(step, 847);
            var b = (step % 2 == 0 ? wet : dry).frame(step + 1, 847);
            for (int k = 0; k <= 100; k++) {
                var s = sample(a, b, 100 * step + k);
                assertEquals(0, s.freezingRain);
                assertEquals(s.rainMmPerTick > 0 ? 1 : 0, s.drizzle);
            }
        }
    }

    @Test void freezingShareCannotExceedDeliveredColdLiquidOrOriginalFlag() {
        for (double rate : new double[]{.0003, .001, .003, .012}) {
            var f = front(rate).frame(0, 847);
            var s = sample(f, f, 0);
            double cold = .5 * f.value(0, PRECIP);
            assertEquals(Math.min(.5, cold / s.rainMmPerTick), s.freezingRain, 1e-6);
            assertEquals(1 - cold / s.rainMmPerTick, s.drizzle, 1e-6);
        }
    }

    @Test void passingStormUsesLocalFreezingFlagEvenOverDryGround() {
        var g = front(0).all(PRECIP, 0).cell(SamplerTestFrames.storm(7, 0, 0, 0, 0), .012);
        var f = g.frame(0, 847);
        var storm = sample(f, f, 0);
        assertEquals(.5, storm.freezingRain, 1e-6);
        var mixed = front(0).cell(SamplerTestFrames.storm(7, 0, 0, 0, 0), .012).frame(0, 847);
        var both = sample(mixed, mixed, 0);
        assertEquals(.5 * storm.rainMmPerTick / both.rainMmPerTick, both.freezingRain, 1e-6);
        var cold = front(0).all(T_SURF, -1).all(FLAGS, ICE).all(PRECIP, .003).frame(0, 847);
        assertEquals(1, sample(cold, cold, 0).freezingRain, 1e-6);
    }
}
