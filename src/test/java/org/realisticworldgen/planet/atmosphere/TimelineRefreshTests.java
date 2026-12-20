package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class TimelineRefreshTests {
    private static final AtmosphereTimeline.Probe PROBE = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final SamplerTestFrames.Grid DRY = new SamplerTestFrames.Grid(32, 512).all(WIND_X, 10);
    private static final SamplerTestFrames.Grid WET = new SamplerTestFrames.Grid(32, 512)
            .all(PRECIP, .01).all(CLOUD_LOW, .8).all(WIND_X, 10);

    private static WindowCodec.Window packet(int source, long game, long target, int step, boolean rain) {
        var f = (rain ? WET : DRY).frame(step, source);
        return WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 16, 16), FarWindow.of(f, 16, 16),
                new WindowCodec.Clock(game, target, 1)));
    }

    private static WindowCodec.Point point(int source, int game, int stale, float factor) {
        return WindowCodec.decodePoint(WindowCodec.encodePoint(new WindowCodec.Point(source, 0, stale,
                new WindowCodec.Clock(game, game, 1), true, factor, .1f, .9f, .05f, false, 0, 0, 0, 0, 0)));
    }

    private static AtmosphereTimeline running() {
        var t = new AtmosphereTimeline();
        t.offerWindow(9950, packet(1, 9950, 9950, 99, true));
        t.offerWindow(9950, packet(1, 9950, 9950, 100, true));
        assertTrue(t.advance(10200, PROBE, PROBE).camera().rain() > .05);
        return t;
    }

    @Test
    void firstReadUsesTheNewClockEvenBeforeTheFirstAdvance() {
        for (boolean reconnect : new boolean[]{false, true}) {
            var t = running();
            if (reconnect) {
                t.forget();
                assertFalse(t.ready());
                assertEquals(0, t.weatherTick(0));
                t.offerPoint(5, point(1, 5, 1200, .25f));
            }
            t.offerWindow(7, packet(2, 7, 0, 0, false));
            t.offerWindow(7, packet(2, 7, 0, 1, true));
            assertTrue(t.ready());
            assertEquals(0, t.weatherTick(0));
            assertEquals(0, t.pair().alpha());
            assertEquals(0, t.far(0).alpha());
            assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity);
            assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).cloudLow);
            var first = t.advance(7, PROBE, PROBE);
            assertEquals(0, first.introRamp());
            assertEquals(1, first.staleFactor());
            assertFalse(first.holding());
        }
    }

    @Test
    void firstPairHonorsANonzeroWeatherAnchorInEitherArrivalOrder() {
        for (boolean windowFirst : new boolean[]{true, false}) {
            var t = new AtmosphereTimeline();
            var window = packet(1, 10, 725, 7, false);
            if (!windowFirst) t.offerClock(window.clock());
            t.offerFrame(12, window.near(), window.far());
            t.offerFrame(12, packet(1, 10, 725, 8, true).near(), null);
            if (windowFirst) t.offerClock(window.clock());
            assertEquals(727, t.weatherTick(0));
            assertEquals(.27, t.pair().alpha(), 1e-8);
            assertEquals(728, t.advance(13, PROBE, PROBE).weatherTick());
        }
    }

    @Test
    void aLongStallResumesAndDoesNotReplayTheHeldStorm() {
        var t = running();
        long generation = t.generation();
        var held = t.advance(90_000, PROBE, PROBE);
        assertTrue(held.holding());
        for (int i = 0; i < 100; i++) assertEquals(held.weatherTick(), t.advance(90_000, PROBE, PROBE).weatherTick());
        t.offerWindow(90_001, packet(1, 90_001, 90_001, 900, false));
        for (int g = 90_001; g <= 90_500; g++) {
            var now = t.advance(g, PROBE, PROBE);
            assertFalse(now.holding());
            if (g >= 90_250) {
                assertEquals(0, now.camera().rain());
                assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity);
            }
        }
        assertEquals(generation + 1, t.generation());
    }
}
