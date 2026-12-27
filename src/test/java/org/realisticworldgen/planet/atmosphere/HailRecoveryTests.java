package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HailRecoveryTests {
    private static WindowCodec.Window window(int step, int sent, double diameter) {
        var g = new SamplerTestFrames.Grid(17, 512);
        if (diameter > 0) {
            var cell = SamplerTestFrames.storm(step < 7 ? 11 : 22, 0, 0, 0, 0);
            cell.hailMm = diameter;
            g.cell(cell, .002);
        }
        var frame = g.frame(step, 847);
        return WindowCodec.decode(WindowCodec.encode(frame, null, new WindowCodec.Clock(sent, sent, 1)));
    }

    @Test void aLateFirstShowerCannotHideNewHailAfterADryInterval() {
        var onTime = new AtmosphereTimeline();
        var delayed = new AtmosphereTimeline();
        var eye = new AtmosphereTimeline.Probe(0, 64.62, 0, 63);
        var feet = new AtmosphereTimeline.Probe(0, 63, 0, 63);
        for (int tick = 0; tick <= 800; tick++) {
            if (tick % 100 == 0) {
                int step = tick / 100 + 1;
                double mm = step == 4 || step == 5 ? 40 : step >= 8 ? 12 : 0;
                var packet = window(step, tick, mm);
                onTime.offerWindow(tick, packet);
                if (step != 4 && step != 5) delayed.offerWindow(tick, packet);
            }
            if (tick == 450) {
                delayed.offerWindow(tick, window(4, 300, 40));
                delayed.offerWindow(tick, window(5, 400, 40));
            }
            var expected = onTime.advance(tick, eye, feet);
            var actual = delayed.advance(tick, eye, feet);
            if (tick == 450) {
                assertTrue(expected.feet().hailMm() >= 39);
                assertTrue(actual.feet().hailMm() < 1); // retain the initial soft correction
            }
            if (tick == 650) assertEquals(0, actual.feet().hailMm());
            if (tick >= 700) {
                assertEquals(expected.camera().hailMm(), actual.camera().hailMm(), 1e-5, "eye tick " + tick);
                assertEquals(expected.feet().hailMm(), actual.feet().hailMm(), 1e-5, "feet tick " + tick);
            }
        }
        assertEquals(12, delayed.now().feet().hailMm(), .01);
    }

    @Test void aLateClearDoesNotCutOffTheVisibleOutgoingHail() {
        var timeline = new AtmosphereTimeline();
        var site = new AtmosphereTimeline.Probe(0, 64, 0, 63);
        for (int tick = 0; tick <= 460; tick++) {
            if (tick < 300 && tick % 100 == 0)
                timeline.offerWindow(tick, window(tick / 100 + 1, tick, 12));
            if (tick == 450) {
                timeline.offerWindow(tick, window(4, 300, 0));
                timeline.offerWindow(tick, window(5, 400, 0));
            }
            float previous = timeline.now().feet().hailMm();
            var view = timeline.advance(tick, site, site);
            if (tick >= 450) {
                assertTrue(view.feet().hailMm() > 10);
                assertTrue(view.feet().hailMm() <= previous);
                assertEquals(previous, view.feet().hailMm(), .011);
            }
        }
    }
}
