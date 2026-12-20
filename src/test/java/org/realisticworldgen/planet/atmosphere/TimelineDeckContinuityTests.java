package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.WeatherFrame.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineDeckContinuityTests {
    private static final long START = AtmosphereTimeline.INTRO_TICKS;
    private static final AtmosphereTimeline.Probe CAMERA = new AtmosphereTimeline.Probe(0, 130, 0, 63);

    private static WeatherFrame sky(int lcl, Field... decks) {
        var grid = new SamplerTestFrames.Grid(8, 512).all(Field.LCL, lcl).all(Field.CLOUD_WATER, 1);
        for (Field deck : decks) grid.all(deck, 1);
        return grid.frame(0, 847);
    }

    private static AtmosphereTimeline showing(WeatherFrame frame) {
        var timeline = new AtmosphereTimeline();
        timeline.offerClock(new WindowCodec.Clock(0, 0, 1f));
        timeline.offerFrame(0, frame, null);
        timeline.advance(0, CAMERA, CAMERA);
        timeline.advance(START, CAMERA, CAMERA);
        return timeline;
    }

    private static WeatherSample sample(AtmosphereTimeline timeline) {
        var out = new WeatherSample();
        out.textureless = true;
        return timeline.sampleAt(CAMERA.x(), CAMERA.y(), CAMERA.z(), CAMERA.groundY(), 0, out);
    }

    @Test
    void disappearingDecksFadeAtTheirOwnAltitudeAndReleaseTheCamera() {
        var timeline = showing(sky(0, Field.CLOUD_LOW, Field.CLOUD_MID, Field.CLOUD_HIGH));
        WeatherSample old = sample(timeline);
        assertEquals(1, old.inCloud);
        timeline.offerFrame(START, sky(0), null);
        long length = Math.round(timeline.fadeLength());
        assertTrue(length > 0);
        for (long elapsed : new long[] {0, length / 2, length - 1}) {
            timeline.advance(START + elapsed, CAMERA, CAMERA);
            WeatherSample s = sample(timeline);
            double remaining = 1 - elapsed / (double) length;
            assertEquals(remaining, s.cloudLow, 1e-5);
            assertEquals(remaining, s.cloudMid, 1e-5);
            assertEquals(remaining, s.cloudHigh, 1e-5);
            assertEquals(remaining, s.inCloud, 1e-5);
            assertEquals(1 / (1 / WeatherSampler.CLEAR_VISIBILITY + remaining / 10), s.visibilityBlocks, 0.01);
            assertEquals(old.lowBaseY, s.lowBaseY);
            assertEquals(old.lowTopY, s.lowTopY);
            assertEquals(old.midBaseY, s.midBaseY);
            assertEquals(old.midTopY, s.midTopY);
            assertEquals(old.highBaseY, s.highBaseY);
            assertEquals(old.highTopY, s.highTopY);
            assertEquals(old.cloudBaseY, s.cloudBaseY);
            assertEquals(old.cloudTopY, s.cloudTopY);
        }
        timeline.advance(START + length, CAMERA, CAMERA);
        WeatherSample clear = sample(timeline);
        assertEquals(0, clear.inCloud);
        assertEquals(63, clear.cloudBaseY);
        assertEquals(63, clear.cloudTopY);
    }

    @Test
    void incomingDeckHasNoHeightUntilVisibleThenKeepsItsRealDepth() {
        WeatherFrame incoming = sky(0, Field.CLOUD_LOW);
        var timeline = showing(sky(0));
        timeline.offerFrame(START, incoming, null);
        WeatherSample clear = sample(timeline);
        assertEquals(0, clear.cloudLow);
        assertEquals(63, clear.lowBaseY);
        assertEquals(63, clear.lowTopY);
        timeline.advance(START + 1, CAMERA, CAMERA);
        WeatherSample first = sample(timeline);
        WeatherSample target = sample(showing(incoming));
        assertTrue(first.cloudLow > 0 && first.cloudLow < 1);
        assertEquals(target.lowBaseY, first.lowBaseY);
        assertEquals(target.lowTopY, first.lowTopY);
        assertEquals(first.cloudLow, first.inCloud);
    }

    @Test
    void bothDecksContributeToTheEnvelopeWhenSwitchingCloudLayers() {
        var timeline = showing(sky(0, Field.CLOUD_LOW));
        timeline.offerFrame(START, sky(0, Field.CLOUD_HIGH), null);
        timeline.advance(START + Math.round(timeline.fadeLength() / 2), CAMERA, CAMERA);
        WeatherSample half = sample(timeline);
        assertEquals(0.5, half.cloudLow, 1e-5);
        assertEquals(0.5, half.cloudHigh, 1e-5);
        assertEquals(half.lowBaseY, half.cloudBaseY);
        assertEquals(half.highTopY, half.cloudTopY);
    }

    @Test
    void correctionsInOneBurstSkipTheIntermediateGroundSentinel() {
        WeatherFrame higher = sky(40, Field.CLOUD_LOW);
        var timeline = showing(sky(0, Field.CLOUD_LOW));
        WeatherSample old = sample(timeline);
        WeatherSample target = sample(showing(higher));
        assertTrue(target.lowBaseY > old.lowTopY);
        timeline.offerFrame(START, sky(0), null);
        timeline.offerFrame(START, higher, null);
        assertEquals(old.lowBaseY, sample(timeline).lowBaseY);
        timeline.advance(START + Math.round(timeline.fadeLength() / 2), CAMERA, CAMERA);
        WeatherSample half = sample(timeline);
        assertEquals(1, half.cloudLow);
        assertEquals((old.lowBaseY + target.lowBaseY) / 2, half.lowBaseY, 1e-4);
        assertEquals((old.lowTopY + target.lowTopY) / 2, half.lowTopY, 1e-4);
        assertEquals(0.5, half.inCloud, 1e-5);
    }
}
