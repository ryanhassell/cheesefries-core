package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class ClockRainTests {
    private static final AtmosphereTimeline.Probe EYE = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final AtmosphereTimeline.Probe FEET = new AtmosphereTimeline.Probe(0, 64, 0, 63);
    private static final int START = 251, END = START + (int) AtmosphereScheduler.PAUSE_TICKS;

    private static void windows(AtmosphereTimeline t, int game, int target, double rate, double liquid) {
        var grid = new SamplerTestFrames.Grid(8, 512).all(PRECIP, rate).all(RAIN_FRAC, liquid)
                .all(WIND_X, 5).all(RH, .8).all(CLOUD_LOW, rate > 0 ? .7 : 0)
                .all(FLAGS, rate > 0 ? 1 << WeatherFrame.FLAG_DRIZZLE : 0);
        for (int i = 0; i < 3; i++) {
            var f = grid.frame(target / 100 + i, 847);
            t.offerWindow(game, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                    FarWindow.of(f, 4, 4), new WindowCodec.Clock(game, target, 1))));
        }
    }

    private static void point(AtmosphereTimeline t, int game, int target, int stale, float rain) {
        var p = new WindowCodec.Point(847, stale > 0 ? 3 : 0, stale,
                new WindowCodec.Clock(game, target, 1), true, 1, .5f, 0, 1, true, rain, 5, 0, 0, 0);
        t.offerPoint(game, WindowCodec.decodePoint(WindowCodec.encodePoint(p)));
    }

    private static AtmosphereTimeline paused(double liquid) {
        var t = new AtmosphereTimeline();
        windows(t, 0, 0, .014, liquid);
        var wet = t.advance(250, EYE, FEET);
        assertTrue(wet.camera().rain() + wet.camera().snow() > .5);
        for (int k = START; k < END; k += WindowSchedule.POINT_TICKS) {
            point(t, k, k, 1 + k - START, wet.camera().rain());
            t.advance(k, EYE, FEET);
        }
        var dry = t.advance(END - 1, EYE, FEET);
        assertTrue(dry.holding());
        assertEquals(0, dry.staleFactor());
        return t;
    }

    private static void clear(AtmosphereTimeline t) {
        for (var p : new AtmosphereNow.Player[]{t.now().camera(), t.now().feet()}) {
            assertEquals(0, p.rain(), 1e-7);
            assertEquals(0, p.rainMm(), 1e-7);
            assertEquals(0, p.snow(), 1e-7);
            assertEquals(0, p.snowMm(), 1e-7);
            assertEquals(0, p.freezingRain(), 1e-7);
        }
        for (int x : new int[]{0, 12, -12}) {
            var s = t.sampleAt(x, 65, 0, 63, .5, null);
            assertEquals(0, s.rainIntensity);
            assertEquals(0, s.snowIntensity);
            assertEquals(0, s.rainMmPerTick + s.snowMmPerTick);
            assertEquals(0, s.drizzle);
            assertTrue(s.windX > 0);
        }
    }

    @Test void healthyClockAloneCannotReviveAnExpiredShowerDuringAHold() {
        for (int jump : new int[]{0, 15000}) for (double phase : new double[]{1, 0, .5}) {
            var t = paused(phase);
            point(t, END, END + jump, 0, 0);
            for (int k = END; k < END + WindowSchedule.STAGGER_TICKS; k++) {
                assertTrue(t.advance(k, EYE, FEET).holding());
                assertEquals(1, t.now().staleFactor());
                clear(t);
            }
        }
    }

    @Test void clearWindowCannotBlendBackExpiredRainAtThePlayerOrNearby() {
        for (int delay : new int[]{-19, 0, 19, 39}) {
            var t = paused(1);
            for (int k = END; k <= END + 250; k++) {
                if (k == END + Math.max(0, -delay)) point(t, k, k + 15000, 0, 0);
                if (k == END + Math.max(0, delay)) windows(t, k, k + 15000, 0, 1);
                t.advance(k, EYE, FEET);
                clear(t);
            }
            assertFalse(t.now().holding());
        }
    }

    @Test void freshRainStillArrivesAndReopeningAtAnEarlierTickStartsClean() {
        var t = paused(1);
        point(t, END, END, 0, .6f);
        windows(t, END, END, .02, 1);
        t.advance(END, EYE, FEET);
        assertEquals(0, t.now().camera().rain(), 1e-7);
        t.advance(END + 250, EYE, FEET);
        assertTrue(t.now().camera().rain() > .6);
        assertTrue(t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity > .6);
        t.forget();
        windows(t, 0, 0, .02, 1);
        var fresh = t.advance(250, EYE, FEET);
        assertTrue(fresh.camera().rain() > .6);
        assertTrue(t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity > .6);
    }

    @Test void anOrdinaryJumpWithoutAnExpiredPauseStillFadesTheOldRain() {
        var t = new AtmosphereTimeline();
        windows(t, 0, 0, .014, 1);
        var wet = t.advance(250, EYE, FEET);
        windows(t, 251, 15051, 0, 1);
        var begin = t.advance(251, EYE, FEET);
        assertEquals(wet.camera().rain(), begin.camera().rain(), 1e-6);
        assertTrue(t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity > .5);
        t.advance(501, EYE, FEET);
        clear(t);
    }
}
