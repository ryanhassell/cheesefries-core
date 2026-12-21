package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class TimelineRefreshTests {
    private static final AtmosphereTimeline.Probe PROBE = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final SamplerTestFrames.Grid DRY = new SamplerTestFrames.Grid(32, 512).all(WIND_X, 10);
    private static final SamplerTestFrames.Grid WET = new SamplerTestFrames.Grid(32, 512)
            .all(PRECIP, .01).all(CLOUD_LOW, .8).all(WIND_X, 10);

    private static WindowCodec.Window packet(long source, long game, long target, int step, boolean rain) {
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
    void replayingTheSameStalePointCannotResetItsAgeOrBringRainBack() {
        var t = running();
        var stale = point(1, 10200, 1, 1);
        t.offerPoint(10200, stale);
        assertEquals(0, t.advance(11400, PROBE, PROBE).staleFactor());
        t.offerPoint(11401, point(1, 10200, 1, 1));
        assertEquals(0, t.advance(11401, PROBE, PROBE).staleFactor());
        assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity);
        t.offerPoint(11402, point(1, 11402, 0, 1));
        assertEquals(1, t.advance(11402, PROBE, PROBE).staleFactor());
    }

    @Test
    void firstPausedPointsHaveTheSameResultRegardlessOfWhenTheWindowArrives() {
        var w = packet(1, 100, 100, 1, false);
        var first = point(1, 99, 1200, 1);
        var last = point(1, 100, 0, .25f);
        var control = new AtmosphereTimeline();
        control.offerWindow(100, w);
        control.offerPoint(100, last);
        control.advance(100, PROBE, PROBE);
        float wind = control.sampleAt(0, 65, 0, 63, 0, null).windX;
        assertTrue(wind > 0 && wind < 3);
        for (int windowAt = 0; windowAt <= 2; windowAt++) {
            var t = new AtmosphereTimeline();
            if (windowAt == 0) t.offerWindow(100, w);
            t.offerPoint(100, first);
            if (windowAt == 1) t.offerWindow(100, w);
            t.offerPoint(100, last);
            if (windowAt == 2) t.offerWindow(100, w);
            var now = t.advance(100, PROBE, PROBE);
            assertEquals(1, now.staleFactor());
            assertEquals(wind, t.sampleAt(0, 65, 0, 63, 0, null).windX);
        }
    }

    @Test
    void aPausedBurstBlendsOnceToTheNewestSurface() {
        var burst = new AtmosphereTimeline();
        var once = new AtmosphereTimeline();
        for (var t : new AtmosphereTimeline[]{burst, once}) {
            t.offerWindow(0, packet(1, 0, 0, 0, false));
            t.offerPoint(0, point(1, 0, 0, 1));
        }
        for (int i = 1; i <= 4096; i++) burst.offerPoint(100, point(1, i, 0, i % 2 == 0 ? .25f : .8f));
        once.offerPoint(100, point(1, 4096, 0, .25f));
        for (int g = 100; g <= 145; g++) {
            burst.advance(g, PROBE, PROBE);
            once.advance(g, PROBE, PROBE);
            assertEquals(once.sampleAt(0, 65, 0, 63, 0, null).windX,
                    burst.sampleAt(0, 65, 0, 63, 0, null).windX);
        }
    }

    @Test
    void replayFromTheDepartedSourceCannotTakeOverButANewerReturnCan() {
        var t = running();
        t.offerWindow(0, packet(2, 0, 0, 0, false));
        var current = t.advance(0, PROBE, PROBE);
        assertEquals(2, current.sourceId());
        for (int previous : new int[]{9949, 9950}) {
            t.offerWindow(1, packet(1, previous, previous, 99, true));
            assertEquals(2, t.sourceId());
            assertEquals(current.generation(), t.generation());
            assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).cloudLow);
        }
        t.offerWindow(9951, packet(1, 9951, 9951, 99, true));
        assertEquals(1, t.sourceId());
        assertEquals(current.generation() + 1, t.generation());
        assertTrue(t.sampleAt(0, 65, 0, 63, 0, null).cloudLow > .5);
    }

    @Test
    void sourceOrderingUsesTheFullIdAndEndsAtAnExplicitDisconnect() {
        var t = running();
        t.offerWindow(100, packet(2, 100, 100, 1, false));
        long other = (1L << 32) + 1;
        t.offerWindow(5, packet(other, 5, 5, 0, false));
        assertEquals(other, t.sourceId());
        t.forget();
        t.offerWindow(0, packet(3, 0, 0, 0, false));
        t.offerWindow(1, packet(2, 1, 1, 0, false));
        assertEquals(2, t.sourceId());
        assertEquals(1, t.weatherTick(0));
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

    @Test void correctedJoinTimeCannotRestartOrStrandTheWeatherIntro() {
        for (int lead : new int[]{0, 20, 400}) {
            var t = new AtmosphereTimeline();
            for (int step = 240; step <= 242; step++)
                t.offerWindow(100 + lead, packet(1, 100, 24000, step, true));
            t.advance(100 + lead, PROBE, PROBE);
            var before = t.advance(120 + lead, PROBE, PROBE);
            assertEquals(.028, before.introRamp(), 1e-9);
            assertEquals(before.introRamp(), t.advance(120, PROBE, PROBE).introRamp(), 1e-9);
            assertEquals(.5, t.advance(200, PROBE, PROBE).introRamp(), 1e-9);
            var wet = t.advance(300, PROBE, PROBE);
            assertEquals(1, wet.introRamp());
            assertTrue(wet.camera().rain() > .15);
            t.forget();
            t.offerWindow(5, packet(2, 5, 100, 1, false));
            assertEquals(0, t.advance(5, PROBE, PROBE).introRamp());
        }
    }

    @Test void correctedTimeCannotRollBackTheBlendOutOfAHeldSave() {
        var t = running();
        assertTrue(t.advance(11300, PROBE, PROBE).holding());
        for (int step = 480; step <= 482; step++)
            t.offerWindow(11400, packet(1, 11300, 48000, step, false));
        assertFalse(t.advance(11400, PROBE, PROBE).holding());
        var before = t.advance(11450, PROBE, PROBE);
        double age = 11450 - t.fadeStartGame();
        assertTrue(before.jumpBlend() < 1 && before.jumpBlend() > 0);
        var corrected = t.advance(11350, PROBE, PROBE);
        assertEquals(before.jumpBlend(), corrected.jumpBlend(), 1e-9);
        assertEquals(age, 11350 - t.fadeStartGame(), 1e-9);
        assertEquals(before.camera().rain(), corrected.camera().rain(), 1e-6);
    }

    @Test void correctionBetweenJoinWindowsBeforeFirstTickStartsAFreshIntro() {
        var t = new AtmosphereTimeline();
        t.offerWindow(500, packet(1, 100, 24000, 240, true));
        t.offerWindow(120, packet(1, 120, 24020, 241, true));
        assertEquals(0, t.advance(120, PROBE, PROBE).introRamp());
        assertEquals(.5, t.advance(220, PROBE, PROBE).introRamp(), 1e-9);
    }
}
