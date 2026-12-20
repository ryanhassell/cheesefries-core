package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimelineSleepReplayTests {
    private static final AtmosphereTimeline.Probe HERE = new AtmosphereTimeline.Probe(0, 65, 0, 63);

    private static WindowCodec.Window packet(long game, long target, long step, boolean wet) {
        var grid = new SamplerTestFrames.Grid(32, 512);
        if (wet) grid.all(WeatherFrame.Field.PRECIP, .01);
        var frame = grid.frame(step, 847);
        return WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(frame, 16, 16),
                FarWindow.of(frame, 16, 16), new WindowCodec.Clock(game, target, 1)));
    }

    @Test void preSleepWindowCannotRestartTheHealthFadeOnAHeldStorm() {
        var timeline = new AtmosphereTimeline();
        timeline.offerWindow(0, packet(0, 13000, 130, false));
        timeline.advance(0, HERE, HERE);
        timeline.offerWindow(1, packet(1, 24000, 240, true));
        timeline.offerWindow(1, packet(1, 24000, 241, true));
        timeline.advance(1, HERE, HERE);
        timeline.advance(250, HERE, HERE);
        var held = timeline.advance(2501, HERE, HERE);
        assertTrue(held.holding());
        assertTrue(held.camera().rain() > .05);
        // The client restarts its health fade on a true return, even if no frame was retained.
        assertFalse(timeline.tryOfferWindow(2502, packet(0, 13000, 131, false)));
        var still = timeline.advance(2502, HERE, HERE);
        assertTrue(still.holding());
        assertSame(held.frameB(), still.frameB());
        assertEquals(held.weatherTick() + 1, still.weatherTick());
        assertTrue(timeline.tryOfferWindow(2503, packet(2503, 26502, 265, false)));
        assertFalse(timeline.advance(2503, HERE, HERE).holding());
        assertEquals(0, timeline.advance(2750, HERE, HERE).camera().rain());
    }

    @Test void fullHistoryRejectsOnlyFramesThatCannotSurviveInsertion() {
        var timeline = new AtmosphereTimeline();
        for (int step : new int[]{240, 241, 242, 243}) {
            assertTrue(timeline.tryOfferWindow(120, packet(120, 24200, step, true)));
        }
        // Within the age limit but older than all four slots.
        assertFalse(timeline.tryOfferWindow(121, packet(100, 24000, 239, false)));
        assertTrue(timeline.tryOfferWindow(220, packet(220, 24300, 245, false)));
        assertTrue(timeline.tryOfferWindow(221, packet(210, 24290, 244, false)));
        assertTrue(timeline.tryOfferWindow(222, packet(222, 24302, 245, false)));
        assertEquals(24302, timeline.advance(222, HERE, HERE).weatherTick());
        timeline.forget();
        assertTrue(timeline.tryOfferWindow(0, packet(0, 0, 0, false)));
        assertEquals(0, timeline.advance(0, HERE, HERE).weatherTick());
    }

    @Test void exactAgeBoundaryStillFillsAMissingStep() {
        var timeline = new AtmosphereTimeline();
        assertTrue(timeline.tryOfferWindow(20, packet(20, 24200, 244, true)));
        assertTrue(timeline.tryOfferWindow(21, packet(10, 24000, 240, false)));
        var pair = timeline.advance(21, HERE, HERE);
        assertEquals(240, pair.frameA().step());
        assertEquals(244, pair.frameB().step());
        assertEquals(24201, pair.weatherTick());
    }
}
