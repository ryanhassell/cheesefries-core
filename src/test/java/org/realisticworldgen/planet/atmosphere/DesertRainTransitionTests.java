package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class DesertRainTransitionTests {
    private static final int DRIZZLE = 1 << WeatherFrame.FLAG_DRIZZLE;

    private static SamplerTestFrames.Grid wet() {
        return new SamplerTestFrames.Grid(8, 512).all(RH, .94).all(PRECIP, .003).all(FLAGS, DRIZZLE);
    }

    private static WeatherSample sample(WeatherFrame a, WeatherFrame b, int x, int tick) {
        return WeatherSampler.sample(a, b, x, 64, 0, 63, tick, null);
    }

    @Test void dryFramesCannotTurnDrizzleIntoStratiformRain() {
        var dry = new SamplerTestFrames.Grid(8, 512).all(RH, .15);
        for (boolean arriving : new boolean[]{true, false}) {
            var a = (arriving ? dry : wet()).frame(0, 847);
            var b = (arriving ? wet() : dry).frame(1, 847);
            var full = sample(a, b, 0, arriving ? 100 : 0);
            for (int t = 0; t <= 100; t++) {
                int weight = arriving ? t : 100 - t;
                var s = sample(a, b, 0, t);
                assertEquals(full.rainMmPerTick * (weight / 100.0), s.rainMmPerTick, 1e-9);
                assertEquals(0, s.snowMmPerTick);
                assertEquals(weight > 0 ? 1 : 0, s.drizzle, "drizzle at tick " + t);
                assertEquals(0, s.virga);
            }
        }
    }

    @Test void onlyTheWetSideContributesAcrossDryEdgesAndWrappedSeams() {
        for (var topology : new PlanetConfig.Topology[]{PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            var g = wet();
            g.topology = topology;
            for (int z = 0; z < 8; z++) for (int x = 0; x < 4; x++)
                g.set(x, z, RH, .15).set(x, z, PRECIP, 0).set(x, z, FLAGS, 0);
            var f = g.frame(0, 847);
            assertEquals(0, sample(f, f, -1024, 0).rainMmPerTick);
            int edge = topology == PlanetConfig.Topology.WRAPPED ? 2048 : 0;
            var mixed = sample(f, f, edge, 0);
            assertEquals(.5 * sample(f, f, 1024, 0).rainMmPerTick, mixed.rainMmPerTick, 1e-9);
            assertTrue(mixed.rainIntensity > .05);
            assertEquals(1, mixed.drizzle);
            assertEquals(0, mixed.virga);
        }
    }

    @Test void unequalRatesAndFlagsRoundedToZeroUseOnlyDeliveredWater() {
        var strat = new SamplerTestFrames.Grid(8, 512).all(PRECIP, .012).frame(1, 847);
        for (double rate : new double[]{.000001, .003}) {
            var a = wet().all(PRECIP, rate).frame(0, 847);
            double dz = sample(a, strat, 0, 0).rainMmPerTick;
            double other = sample(a, strat, 0, 100).rainMmPerTick;
            if (rate < .00001) assertEquals(0, dz);
            var s = sample(a, strat, 0, 50);
            assertEquals((dz + other) / 2, s.rainMmPerTick, 1e-9);
            assertEquals(dz / (dz + other), s.drizzle, 1e-7);
            assertTrue(s.virga > 0);
        }
    }

    @Test void partialEyeClearingRemovesTheSameFractionOfGridDrizzle() {
        var eye = new VortexRec(7, VortexRec.KIND_CYCLONE, 1, 0, 0, 0, 0, 70, 960, 3800, 52,
                150, 300, 48000, 1800, 60, 17, VortexRec.FLAG_OVER_WATER);
        var grid = wet();
        var f = new WeatherFrame(0, 0, 847, 0, 0, 8, 8, 8, 8, 512, grid.topology, 0, .3f, .25f,
                grid.g, new CellRec[0], new SysRec[0], new VortexRec[]{eye}, 0);
        var bare = grid.frame(0, 847);
        var s = sample(f, f, 0, 0);
        double expected = sample(bare, bare, 0, 0).rainMmPerTick * (1 - HollandProfile.eyeClear(eye.vmax()));
        assertTrue(expected > 0 && expected < s.rainMmPerTick);
        assertEquals(expected, s.rainMmPerTick * s.drizzle, 1e-9);
    }

    private static void offer(AtmosphereTimeline t, int game, int target, int step, SamplerTestFrames.Grid grid) {
        var f = grid.frame(step, 847);
        t.offerWindow(game, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                FarWindow.of(f, 4, 4), new WindowCodec.Clock(game, target, 1))));
    }

    @Test void sleepBlendIntoClearKeepsTheRemainingDropsAsDrizzle() {
        var t = new AtmosphereTimeline();
        var probe = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        for (int k = 0; k <= 3; k++) offer(t, 0, 0, k, wet());
        for (int k = 0; k <= 250; k++) t.advance(k, probe, probe);
        var dry = new SamplerTestFrames.Grid(8, 512);
        for (int k = 100; k <= 101; k++) offer(t, 251, 10050, k, dry);
        t.advance(251, probe, probe);
        var first = t.sampleAt(0, 65, 0, 63, 0, null);
        int midpoint = (int) (t.fadeLength() / 2);
        assertTrue(midpoint > 0 && midpoint < 201);
        for (int k = 1; k <= 201; k++) {
            t.advance(251 + k, probe, probe);
            if (k == midpoint) {
                var half = t.sampleAt(0, 65, 0, 63, 0, null);
                assertTrue(half.rainMmPerTick > 0 && half.rainMmPerTick < first.rainMmPerTick);
                assertEquals(1, half.drizzle, 1e-6);
            }
        }
        assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).drizzle);
    }

    @Test void noDrizzleShareBeforeIntroOrAfterTheLastPointExpires() {
        var t = new AtmosphereTimeline();
        var probe = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        for (int step : new int[]{99, 100}) offer(t, 9950, 9950, step, wet());
        t.advance(9950, probe, probe);
        var intro = t.sampleAt(0, 65, 0, 63, 0, null);
        t.advance(10200, probe, probe);
        var live = t.sampleAt(0, 65, 0, 63, 0, null);
        assertTrue(live.rainIntensity > .05);
        assertEquals(1, live.drizzle);
        t.offerPoint(10201, new WindowCodec.Point(847, 0, 1200, new WindowCodec.Clock(10201, 10201, 1),
                true, 1, .1f, .9f, .05f, false, 0, 0, 0, 0, 0));
        t.advance(10201, probe, probe);
        var stale = t.sampleAt(0, 65, 0, 63, 0, null);
        assertEquals(0, stale.rainMmPerTick);
        assertEquals(0, stale.drizzle);
        assertEquals(0, intro.rainMmPerTick);
        assertEquals(0, intro.drizzle);
    }
}
