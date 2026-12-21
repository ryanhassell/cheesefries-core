package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class ResumeWindowTests {
    private static final int RESUME = 250 + (int) AtmosphereScheduler.PAUSE_TICKS;
    private static final AtmosphereTimeline.Probe HERE = new AtmosphereTimeline.Probe(248, 65, 264, 63);

    private static void windows(AtmosphereTimeline t, int game, double rate, double liquid) {
        var g = new SamplerTestFrames.Grid(16, 512).all(PRECIP, rate).all(RAIN_FRAC, liquid)
                .all(CLOUD_LOW, rate > 0 ? .9 : 0).all(WIND_X, 6);
        for (int i = 0; i < 3; i++) {
            var f = g.frame(game / 100 + i, 847);
            var bytes = WindowCodec.encode(WeatherFrame.packetWindow(f, 8, 8), FarWindow.of(f, 8, 8),
                    new WindowCodec.Clock(game, game, 1));
            t.offerWindow(game, WindowCodec.decode(bytes, .33));
        }
    }

    private static void point(AtmosphereTimeline t, int game, int age) {
        var p = new WindowCodec.Point(847, age > 0 ? 3 : 0, age, new WindowCodec.Clock(game, game, 1),
                false, 1, .5f, .5f, 1, false, 0, 0, 0, 248, 264);
        t.offerPoint(game, WindowCodec.decodePoint(WindowCodec.encodePoint(p)));
    }

    private static AtmosphereTimeline pause(boolean stalled) {
        var t = new AtmosphereTimeline();
        windows(t, 100, .04, 1);
        t.advance(249, HERE, HERE);
        point(t, 251, 1);
        var early = t.advance(400, HERE, HERE);
        assertTrue(early.holding());
        assertTrue(early.camera().rain() > .5);
        point(t, RESUME - 10, RESUME - 260);
        if (!stalled) assertEquals(0, t.advance(RESUME - 10, HERE, HERE).camera().rain());
        return t;
    }

    @Test void recoveringFromFullyStaleRainBlendsOnlyOnceForEitherPacketOrder() {
        for (double phase : new double[]{1, 0}) {
            for (int delay : new int[]{-10, 0, 1, 10, 19, 20}) {
                var t = pause(false);
                int start = RESUME + Math.max(0, delay);
                for (int g = RESUME - 10; g <= start + 230; g++) {
                    if (g == RESUME) windows(t, g, .04, phase);
                    if (g == RESUME + delay) point(t, g, 0);
                    var n = t.advance(g, HERE, HERE);
                    assertEquals(g, n.weatherTick());
                    if (g <= start) assertEquals(0, n.camera().rain() + n.camera().snow(), 1e-4);
                    if (g < start + 210) continue;
                    var s = t.sampleAt(248, 65, 264, 63, 0, null);
                    assertTrue(s.rainIntensity + s.snowIntensity > .8);
                    for (var p : new AtmosphereNow.Player[]{n.camera(), n.feet()}) {
                        assertEquals(s.rainIntensity, p.rain(), 1e-6);
                        assertEquals(s.snowIntensity, p.snow(), 1e-6);
                        assertEquals(s.rainMmPerTick, p.rainMm(), 1e-7);
                        assertEquals(s.snowMmPerTick, p.snowMm(), 1e-7);
                    }
                }
            }
        }
    }

    @Test void aMissingPointCannotStrandCloudsOrLetResendsExtendTheWait() {
        var t = pause(false);
        windows(t, RESUME, 0, 1);
        for (int i = 0; i < WindowSchedule.POINT_TICKS; i++) {
            if (i == 10) windows(t, RESUME + i, 0, 1);
            assertTrue(t.advance(RESUME + i, HERE, HERE).holding());
        }
        assertFalse(t.advance(RESUME + WindowSchedule.POINT_TICKS, HERE, HERE).holding());
        assertEquals(0, t.advance(RESUME + 250, HERE, HERE).camera().cloudLow(), 1e-6);
    }

    @Test void finalPausePointAndHealthyBurstCannotReplayAnUnrenderedExpiredShower() {
        for (int delay : new int[]{-10, 0, 10}) {
            var t = pause(true);
            for (int g = RESUME; g <= RESUME + 220; g++) {
                if (g == RESUME + Math.max(0, delay)) windows(t, g, 0, 1);
                if (g == RESUME + Math.max(0, -delay)) point(t, g, 0);
                var now = t.advance(g, HERE, HERE);
                assertEquals(0, now.camera().rain());
                assertEquals(0, now.feet().rainMm());
                assertEquals(0, t.sampleAt(264, 65, 264, 63, .5, null).rainIntensity);
            }
        }
    }
}
