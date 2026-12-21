package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class PausedWindowTests {
    private static final AtmosphereTimeline.Probe HERE = new AtmosphereTimeline.Probe(264, 65, 264, 63);

    private static void send(AtmosphereTimeline t, WeatherFrame f, int x, int game, double scale) {
        byte[] packet = WindowCodec.encode(WeatherFrame.packetWindow(f, x, 16), FarWindow.of(f, x, 16),
                new WindowCodec.Clock(game, game, 1));
        t.offerWindow(game, WindowCodec.decode(packet, scale));
    }

    private static void point(AtmosphereTimeline t, int game, int age) {
        var p = new WindowCodec.Point(847, age > 0 ? 3 : 0, age, new WindowCodec.Clock(game, game, 1),
                false, 1, .5f, .5f, 1, false, 0, 0, 0, 0, 0);
        t.offerPoint(game, WindowCodec.decodePoint(WindowCodec.encodePoint(p)));
    }

    private static SamplerTestFrames.Grid front(int centre) {
        var g = new SamplerTestFrames.Grid(32, 512).all(WIND_X, 24);
        if (centre == 0) g.topology = PlanetConfig.Topology.WRAPPED;
        for (int z = 0; z < g.n; z++) for (int d = 2; d <= 9; d++) {
            int x = Math.floorMod(centre - d, g.n);
            g.set(x, z, CLOUD_LOW, .96).set(x, z, PRECIP, .04);
        }
        return g;
    }

    @Test void pausedFrontCannotBlowIntoAdjacentDryChunksWhileItsRainFades() {
        for (int centre : new int[]{16, 0}) for (double speed : new double[]{.33, 1, 3}) {
            var grid = front(centre);
            var t = new AtmosphereTimeline();
            for (int k = 1; k <= 3; k++) send(t, grid.frame(k, 847), centre, 100, speed);
            int x = centre == 0 ? 264 - 8192 : 264;
            var eye = new AtmosphereTimeline.Probe(x, 65, 264, 63);
            t.advance(250, eye, eye);
            point(t, 251, 1);
            assertFalse(t.advance(299, eye, eye).holding());
            var endpoint = t.advance(300, eye, eye);
            assertEquals(1, endpoint.alpha());
            for (int tick : new int[]{301, 600, 900, 1200, 1450}) {
                var n = t.advance(tick, eye, eye);
                assertTrue(n.holding());
                assertEquals(0, n.extrapolateTicks());
                assertEquals(tick, n.weatherTick());
                assertEquals(0, t.far(.5).shiftBX());
                assertTrue(n.camera().rain() < .05 && n.feet().rain() < .05);
                for (int column : new int[]{x - 16, x}) {
                    var sample = t.sampleAt(column, 65, 264, 63, .5, null);
                    var held = WeatherSampler.sample(n.frameA(), n.frameB(), column, 65, 264, 63, 300, null);
                    assertEquals(held.rainIntensity * n.staleFactor(), sample.rainIntensity, 1e-7);
                    assertEquals(held.cloudLow, sample.cloudLow);
                    assertTrue(sample.windX > 20);
                }
            }
        }
    }

    @Test void ordinaryDelayStillExtrapolatesUntilThePauseIsConfirmed() {
        var t = new AtmosphereTimeline();
        send(t, front(16).frame(2, 847), 16, 100, 1);
        send(t, front(16).frame(3, 847), 16, 100, 1);
        t.advance(300, HERE, HERE);
        point(t, 900, 0);
        assertEquals(600, t.advance(900, HERE, HERE).extrapolateTicks());
        assertTrue(t.sampleAt(264, 65, 264, 63, 0, null).rainIntensity > .15);
        assertTrue(t.advance(1501, HERE, HERE).holding());
        assertTrue(t.far(0).shiftBX() > 0);
        point(t, 1502, 500);
        assertTrue(t.advance(1502, HERE, HERE).holding());
        assertEquals(0, t.far(0).shiftBX());
        assertEquals(0, t.sampleAt(264, 65, 264, 63, 0, null).rainIntensity);
    }

    @Test void stalePointCannotPinANewerWindowAndNewRainCanResume() {
        var t = new AtmosphereTimeline();
        var grid = front(16);
        send(t, grid.frame(3, 847), 16, 310, 1);
        point(t, 309, 1);
        assertEquals(20, t.advance(320, HERE, HERE).extrapolateTicks());
        point(t, 330, 22);
        assertTrue(t.advance(330, HERE, HERE).holding());
        point(t, 1600, 1292);
        assertEquals(0, t.advance(1600, HERE, HERE).staleFactor());
        point(t, 1610, 0);
        assertTrue(t.advance(1610, HERE, HERE).holding());
        var wet = grid.all(PRECIP, .04);
        for (int k = 16; k <= 18; k++) send(t, wet.frame(k, 847), 16, 1620, 1);
        assertFalse(t.advance(1620, HERE, HERE).holding());
        assertTrue(t.advance(1870, HERE, HERE).camera().rain() > .5);
    }
}
