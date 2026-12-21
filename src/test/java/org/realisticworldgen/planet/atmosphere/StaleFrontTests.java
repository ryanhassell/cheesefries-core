package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class StaleFrontTests {
    private static final AtmosphereTimeline.Probe EYE = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final AtmosphereTimeline.Probe FEET = new AtmosphereTimeline.Probe(0, 64, 0, 63);

    @Test void delayedEndOfFreezingRainCannotTurnLaterWarmDrizzleIntoAHazard() {
        replay(370, true, false);
        replay(400, true, false);
    }

    @Test void delayedStartCannotMaskTheNextFreezingShower() {
        replay(400, false, true);
    }

    @Test void onTimeAndRecurringFreezingShowersKeepTheirPhase() {
        replay(210, true, false);
        replay(210, true, true);
        replay(400, true, true);
    }

    private static void replay(int arrival, boolean departing, boolean nextCold) {
        var timeline = new AtmosphereTimeline();
        var frames = new WeatherFrame[11];
        for (int i = 0; i < frames.length; i++) {
            boolean first = departing ? i <= 3 : i == 4;
            boolean cold = first || (i >= 7 && nextCold);
            frames[i] = new SamplerTestFrames.Grid(8, 512)
                    .all(T_DAY, 0).all(T_SURF, cold ? -1 : 2).all(RH, .95).all(CLOUD_LOW, .8)
                    .all(FLAGS, 1 << (cold ? WeatherFrame.FLAG_FREEZING : WeatherFrame.FLAG_DRIZZLE))
                    .all(PRECIP, first ? .0015 : i >= 7 ? .0013 : 0).frame(i, 847);
        }

        for (int tick = 0; tick <= 850; tick++) {
            // Hold back the cold front's transition and release all due windows in order.
            for (int i = 0; i < frames.length; i++) {
                int due = i < 3 ? 0 : (i - 2) * 100 + 10;
                if (tick != (i < 4 ? due : Math.max(due, arrival))) continue;
                var f = frames[i];
                timeline.offerWindow(tick, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                        FarWindow.of(f, 4, 4), new WindowCodec.Clock(tick, tick, 1))));
            }
            var now = timeline.advance(tick, EYE, FEET);
            assertFalse(now.holding());
            if (tick == arrival && departing && arrival == 400) {
                // The outgoing shower must still fade, even though its endpoint is dry.
                assertTrue(now.camera().rain() > .08);
                assertTrue(now.camera().freezingRain() > .99);
            }
            if (tick == 435 && departing && arrival == 400) {
                assertTrue(now.camera().rain() > .01 && now.camera().rain() < .05);
                assertTrue(now.camera().freezingRain() > 0 && now.camera().freezingRain() < .5);
            }
            if (tick == 550) assertTrue(now.camera().rain() < AtmosphereTimeline.RAIN_BOUND);
            if (tick < 600) continue;

            var raw = WeatherSampler.sample(frames[tick / 100], frames[tick / 100 + 1], 0, 65, 0, 63, tick, null);
            assertEquals(raw.freezingRain, timeline.sampleAt(0, 65, 0, 63, 0, null).freezingRain, 1e-6);
            if (tick >= 700) {
                assertTrue(raw.rainIntensity > .05 && raw.rainIntensity < .10);
                assertEquals(nextCold ? 1 : 0, raw.freezingRain);
            }
            for (var p : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                assertEquals(raw.rainIntensity, p.rain(), 1e-5);
                assertEquals(raw.freezingRain, p.freezingRain(), Math.ulp(1f), "freezing share at " + tick);
            }
        }
    }
}
