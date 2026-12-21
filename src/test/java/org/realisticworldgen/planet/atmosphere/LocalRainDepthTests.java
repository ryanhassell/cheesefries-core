package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class LocalRainDepthTests {
    private static final int DRIZZLE = 1 << WeatherFrame.FLAG_DRIZZLE;
    private static final Land DRY = new Land(.2, 0);

    private record Land(double moisture, double water) implements WeatherSampler.Surface {
        public double groundMoisture(double x, double z) { return moisture; }
        public double nearbyWater(double x, double z) { return water; }
        public double skyView(double x, double z) { return 1; }
        public double windFactor(double x, double z, double heading, double ground) { return 1; }
    }

    private static SamplerTestFrames.Grid rain() {
        return new SamplerTestFrames.Grid(8, 512).all(PRECIP, .003).all(FLAGS, DRIZZLE).all(CLOUD_LOW, .8);
    }

    private static WeatherSample sample(WeatherFrame f, Land land) {
        return WeatherSampler.sample(f, f, 0, 65, 0, 63, 0, land, null);
    }

    @Test void regionalDrizzleFadesOnDryLandAndKeepsDampCoastsAndClouds() {
        var f = rain().frame(0, 847);
        var neutral = sample(f, null);
        var dry = sample(f, DRY);
        assertTrue(neutral.rainIntensity > .05 && dry.rainIntensity < .05);
        assertEquals(neutral.rainMmPerTick * AtmosStatics.DOWNSCALE_FLOOR, dry.rainMmPerTick, 1e-9);
        assertEquals(1, dry.drizzle);
        assertEquals(neutral.cloudLow, dry.cloudLow);
        assertEquals(neutral.cloudBaseY, dry.cloudBaseY);
        assertEquals(neutral.cloudTopY, dry.cloudTopY);
        for (var land : new Land[]{new Land(.45, 0), new Land(.55, .35), new Land(.1, 1), new Land(Double.NaN, 0)}) {
            var wet = sample(f, land);
            assertEquals(neutral.rainMmPerTick, wet.rainMmPerTick);
            assertEquals(neutral.rainIntensity, wet.rainIntensity);
            assertEquals(neutral.drizzle, wet.drizzle);
        }
        for (boolean water : new boolean[]{false, true}) {
            double last = dry.rainIntensity;
            for (int k = 0; k <= 1000; k++) {
                var land = water ? new Land(.2, k / 1000.) : new Land(.2 + k / 4000., 0);
                double next = sample(f, land).rainIntensity;
                assertTrue(next >= last && next - last < .001);
                last = next;
            }
            assertEquals(neutral.rainIntensity, last);
        }
    }

    @Test void individualSourcesKeepTheirPhaseAndDrizzleShares() {
        var warm = rain().frame(0, 847);
        var freezing = rain().all(FLAGS, 1 << WeatherFrame.FLAG_FREEZING).frame(1, 847);
        var snow = rain().all(FLAGS, 0).all(RAIN_FRAC, 0).frame(1, 847);
        for (var f : new WeatherFrame[]{freezing, snow}) {
            var cold = sample(f, null);
            assertEquals(cold.rainMmPerTick, sample(f, DRY).rainMmPerTick);
            assertEquals(cold.freezingRain, sample(f, DRY).freezingRain);
            for (int tick = 0; tick <= 100; tick++) {
                double t = tick / 100.;
                var mixed = WeatherSampler.sample(warm, f, 0, 65, 0, 63, tick, DRY, null);
                double dz = sample(warm, null).rainMmPerTick * AtmosStatics.DOWNSCALE_FLOOR * (1 - t);
                assertEquals(dz + cold.rainMmPerTick * t, mixed.rainMmPerTick, 1e-9);
                assertEquals(cold.snowMmPerTick * t, mixed.snowMmPerTick, 1e-9);
                assertEquals(dz, mixed.drizzle * (mixed.rainMmPerTick + mixed.snowMmPerTick), 1e-9);
            }
        }
    }

    @Test void movingCoresAndCycloneRainKeepTheirOwnWater() {
        var storm = SamplerTestFrames.storm(7, 0, 0, 0, 0);
        var only = rain().all(PRECIP, 0).cell(storm, .012).frame(0, 847);
        var both = rain().cell(storm, .012).frame(0, 847);
        assertTrue(sample(only, DRY).rainIntensity > .05);
        assertEquals(sample(only, null).rainMmPerTick, sample(only, DRY).rainMmPerTick);
        assertEquals(sample(only, DRY).rainMmPerTick + sample(rain().frame(0, 847), DRY).rainMmPerTick,
                sample(both, DRY).rainMmPerTick, 1e-8);
        var eye = new VortexRec(7, VortexRec.KIND_CYCLONE, 1, 0, 0, 0, 0, 70, 960, 3800, 52,
                150, 300, 48000, 1800, 60, 17, VortexRec.FLAG_OVER_WATER);
        var g = rain();
        var f = new WeatherFrame(0, 0, 847, 0, 0, 8, 8, 8, 8, 512, g.topology, 0, .3f, .25f,
                g.g, new CellRec[0], new SysRec[0], new VortexRec[]{eye}, 0);
        var wet = sample(f, null);
        var dry = sample(f, DRY);
        double dz = sample(g.frame(0, 847), DRY).rainMmPerTick * (1 - HollandProfile.eyeClear(eye.vmax()));
        assertTrue(dz > 0 && dz < dry.rainMmPerTick);
        assertEquals(dz, dry.rainMmPerTick * dry.drizzle, 1e-9);
        assertEquals(wet.rainMmPerTick * (1 - wet.drizzle), dry.rainMmPerTick * (1 - dry.drizzle), 1e-8);
    }

    private static WindowCodec.Point point(int time, float moisture) {
        return WindowCodec.decodePoint(WindowCodec.encodePoint(new WindowCodec.Point(847, 0, 0,
                new WindowCodec.Clock(time, time, 1), true, 1, moisture, 0, 1, false, 0, 0, 0, 0, 0)));
    }

    @Test void pointUpdatesEaseTheCameraBetweenDryAndDampLand() {
        transition(.003);
        transition(.04);
    }

    private static void transition(double rate) {
        var t = new AtmosphereTimeline();
        var probe = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        var grid = rain().all(PRECIP, rate);
        var dry = sample(grid.frame(0, 847), DRY);
        var wet = sample(grid.frame(0, 847), null);
        var far = new AtmosphereTimeline.Probe(300, 65, 0, 63);
        t.offerPoint(0, point(0, .2f));
        for (int k = 0; k <= 3; k++) {
            var f = grid.frame(k, 847);
            t.offerWindow(0, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                    FarWindow.of(f, 4, 4), new WindowCodec.Clock(0, 0, 1))));
        }
        for (int k = 0; k <= 250; k++) t.advance(k, probe, far);
        double last = t.now().camera().rain();
        assertTrue(last < wet.rainIntensity);
        assertEquals(dry.rainIntensity, last, 1e-6);
        for (int k = 251; k <= 650; k++) {
            if (k == 251 || k == 451) t.offerPoint(k, point(k, k == 251 ? .55f : .2f));
            double next = t.advance(k, probe, far).camera().rain();
            assertEquals(wet.rainIntensity, t.now().feet().rain(), 1e-6);
            assertTrue(Math.abs(next - last) <= AtmosphereTimeline.RAIN_BOUND + 1e-6);
            assertTrue(k < 451 ? next >= last - 1e-6 : next <= last + 1e-6);
            if (k == 450) assertEquals(wet.rainIntensity, next, 1e-6);
            last = next;
        }
        assertEquals(dry.rainIntensity, last, 1e-6);
        t.forget();
        var f = grid.frame(0, 123);
        t.offerWindow(0, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                FarWindow.of(f, 4, 4), new WindowCodec.Clock(0, 0, 1))));
        assertEquals(wet.rainIntensity, t.advance(250, probe, probe).camera().rain(), 1e-6);
    }
}
