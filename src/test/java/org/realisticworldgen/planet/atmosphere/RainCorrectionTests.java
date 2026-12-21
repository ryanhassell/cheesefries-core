package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class RainCorrectionTests {
    private static final AtmosphereTimeline.Probe CAMERA = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final AtmosphereTimeline.Probe FEET = new AtmosphereTimeline.Probe(0, 64, 0, 63);

    private static void offer(AtmosphereTimeline timeline, int game, WeatherFrame frame) {
        var window = WeatherFrame.packetWindow(frame, 4, 4);
        timeline.offerWindow(game, WindowCodec.decode(WindowCodec.encode(window, FarWindow.of(frame, 4, 4),
                new WindowCodec.Clock(game, game, 1))));
    }

    @Test void aLateDownpourCannotHideAnotherShowerAfterDryGround() {
        replay(1, 370);
        replay(1, 400);
    }

    @Test void snowAndMixedPrecipitationRecoverTheirOwnIntensitiesAndDepths() {
        replay(0, 400);
        replay(.5, 400);
    }

    @Test void anOnTimeShowerAlwaysFollowsTheFramePair() {
        replay(1, 210);
    }

    private static void replay(double liquid, int arrival) {
        var timeline = new AtmosphereTimeline();
        WeatherFrame[] frames = new WeatherFrame[9];
        for (int i = 0; i < frames.length; i++) {
            double rate = i == 4 ? .024 : i >= 6 ? .004 : 0;
            frames[i] = new SamplerTestFrames.Grid(8, 512).all(PRECIP, rate).all(RAIN_FRAC, liquid).frame(i, 847);
            if (i < 3) offer(timeline, 0, frames[i]);
        }
        for (int tick = 0; tick <= 700; tick++) {
            // For a mixed front also read before and after delivery at the same
            // game time. This isolates the packet step from the moving front.
            var before = liquid == .5 && tick == arrival ? timeline.advance(tick, CAMERA, FEET).camera() : null;
            // A late batch brings the wet endpoint and the dry endpoint in order.
            // The following shower's entire bracket is on time.
            for (int i = 3; i < frames.length; i++) {
                int due = (i - 2) * 100 + 10;
                if (tick == (i == 3 ? due : Math.max(due, arrival))) offer(timeline, tick, frames[i]);
            }
            var now = timeline.advance(tick, CAMERA, FEET);
            assertFalse(now.holding());
            var camera = now.camera();
            if (before != null) {
                assertEquals(before.rain(), camera.rain(), 1e-6);
                assertEquals(before.snow(), camera.snow(), 1e-6);
            }
            if (tick == 500) assertEquals(0, camera.rain() + camera.snow());
            if (tick < 500 && (arrival > 300 || tick < 250)) continue;
            var expected = WeatherSampler.sample(frames[tick / 100], frames[tick / 100 + 1], 0, 65, 0, 63, tick, null);
            for (var p : new AtmosphereNow.Player[]{camera, now.feet()}) {
                assertEquals(expected.rainIntensity, p.rain(), 1e-6, "rain at " + tick);
                assertEquals(expected.snowIntensity, p.snow(), 1e-6, "snow at " + tick);
                assertEquals(expected.rainMmPerTick, p.rainMm(), 1e-9, "liquid rate at " + tick);
                assertEquals(expected.snowMmPerTick, p.snowMm(), 1e-9, "solid rate at " + tick);
            }
        }
    }
}
