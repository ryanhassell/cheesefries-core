package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class JumpRainTests {
    private static final AtmosphereTimeline.Probe EYE = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final AtmosphereTimeline.Probe FEET = new AtmosphereTimeline.Probe(0, 64, 0, 63);

    private static void send(AtmosphereTimeline t, int game, int target, int step, boolean wet, double liquid) {
        var f = new SamplerTestFrames.Grid(8, 512).all(PRECIP, wet ? .014 : 0).all(RAIN_FRAC, liquid)
                .all(RH, .93).all(CLOUD_LOW, wet ? .65 : 0).frame(step, 847);
        t.offerWindow(game, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                FarWindow.of(f, 4, 4), new WindowCodec.Clock(game, target, 1))));
    }

    private static AtmosphereTimeline late(boolean onset, double liquid) {
        var t = new AtmosphereTimeline();
        for (int i = 0; i < 3; i++) send(t, 0, 0, i, !onset, liquid);
        send(t, 110, 110, 3, !onset, liquid);
        t.advance(399, EYE, FEET);
        // Two late packets announce a changed front that then stays still.
        for (int i = 4; i <= 5; i++) send(t, 400, 400, i, onset, liquid);
        var first = t.advance(400, EYE, FEET);
        assertEquals(first, t.advance(400, EYE, FEET));
        return t;
    }

    private static void same(AtmosphereNow expected, AtmosphereNow actual) {
        assertEquals(expected.weatherTick(), actual.weatherTick());
        assertEquals(expected.holding(), actual.holding());
        assertEquals(expected.jumpBlend(), actual.jumpBlend());
        compare(expected.camera(), actual.camera());
        compare(expected.feet(), actual.feet());
    }

    private static void compare(AtmosphereNow.Player a, AtmosphereNow.Player b) {
        // The closed form rounds once while the reference rounds at every game tick.
        assertEquals(a.rain(), b.rain(), 1e-5);
        assertEquals(a.snow(), b.snow(), 1e-5);
        assertEquals(a.rainMm(), b.rainMm(), 1e-8);
        assertEquals(a.snowMm(), b.snowMm(), 1e-8);
    }

    @Test void rainAndSnowAgeByElapsedGameTicksInBothDirections() {
        for (boolean onset : new boolean[]{false, true}) for (double liquid : new double[]{1, .5, 0}) {
            var reference = late(onset, liquid);
            for (int gap : new int[]{2, 20, 100, 200, 270, 640}) {
                var sparse = late(onset, liquid);
                for (long tick = reference.now().gameTime() + 1; tick <= 400 + gap; tick++)
                    reference.advance(tick, EYE, FEET);
                same(reference.now(), sparse.advance(400 + gap, EYE, FEET));
                // Compare textured cover only at the same weather tick. A jump
                // blend freezes each client's own last rendered pre-sleep pair.
                assertEquals(reference.now().camera().cloudLow(), sparse.now().camera().cloudLow(), 1e-5);
            }
        }
    }

    @Test void sleepBlendUsesTheAgedOutgoingViewWithEitherPacketOrder() {
        for (boolean onset : new boolean[]{false, true}) for (boolean clockFirst : new boolean[]{false, true}) {
            var reference = late(onset, 1);
            var sparse = late(onset, 1);
            if (clockFirst) for (var t : new AtmosphereTimeline[]{reference, sparse}) {
                t.offerClock(new WindowCodec.Clock(401, 15401, 1));
                assertTrue(t.advance(401, EYE, FEET).holding());
            }
            for (long tick = reference.now().gameTime() + 1; tick < 1040; tick++) reference.advance(tick, EYE, FEET);
            for (var t : new AtmosphereTimeline[]{reference, sparse})
                for (int step = 160; step <= 162; step++) send(t, 1040, 16040, step, onset, 1);
            for (int game = 1040; game <= 1140; game++) {
                same(reference.advance(game, EYE, FEET), sparse.advance(game, EYE, FEET));
                if (clockFirst || !onset || game == 1140)
                    assertEquals(reference.now().camera().cloudLow(), sparse.now().camera().cloudLow(), 1e-5);
            }
            assertEquals(0, sparse.now().jumpBlend());
        }
    }

    @Test void sleepAloneDoesNotSpendThousandsOfGameTicksOfCorrection() {
        var t = late(false, 1);
        var wet = t.now().camera();
        for (int step = 154; step <= 156; step++) send(t, 401, 15401, step, false, 1);
        var start = t.advance(401, EYE, FEET);
        assertTrue(wet.rain() > .5);
        assertEquals(1, start.jumpBlend());
        assertEquals(wet.rain(), start.camera().rain());
        assertEquals(0, t.advance(501, EYE, FEET).camera().rain());
    }
}
