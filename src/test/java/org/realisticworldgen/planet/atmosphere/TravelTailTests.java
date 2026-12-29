package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class TravelTailTests {
    // A packet can arrive late while the local clock keeps advancing. The two
    // positions are three cells apart but both stay inside that one window.
    static void deliver(AtmosphereTimeline t, WeatherFrame[] frames, int game) {
        if (game == 0) LocalCorrectionTests.send(t, frames[0], 0);
        if (game == 300 || (game % 100 != 0 && game != 420)) return;
        int step = game == 400 ? 4 : game / 100 + 1;
        var f = frames[step];
        int x = f.topology() == Topology.WRAPPED ? 31 : 14;
        int sent = 100 * (step - 1);
        var bytes = WindowCodec.encode(WeatherFrame.packetWindow(f, x, 16), FarWindow.of(f, x, 16),
                new WindowCodec.Clock(sent, sent, 1));
        assertTrue(t.tryOfferWindow(game, WindowCodec.decode(bytes)));
    }

    @Test void settledFieldWinsOverBothSignsOfSnowCorrectionOnTravel() {
        check(false, true, 640);
        check(false, false, 640);
    }

    @Test void hailWithoutARainChangeCannotFollowThePlayer() {
        check(true, false, 430);
        check(true, false, 640);
    }

    private static void check(boolean hail, boolean incoming, int move) {
        var frames = new WeatherFrame[8];
        for (int step = 0; step < frames.length; step++) {
            var grid = new SamplerTestFrames.Grid(32, 512);
            if (hail) {
                var cell = SamplerTestFrames.storm(7, -768, 256, 0, 0);
                cell.r = cell.rTarget = 620;
                cell.hailMm = step < 4 ? 32 : 0;
                grid.cell(cell, .002);
            } else {
                grid.all(T_DAY, -8).all(T_SURF, -8).all(RAIN_FRAC, 0);
                if (incoming) grid.set(17, 16, PRECIP, .0075).set(17, 16, CLOUD_LOW, .8);
            }
            if (hail || incoming == (step >= 4)) {
                for (int x = 13; x <= 15; x++) for (int z = 15; z <= 17; z++) {
                    grid.set(x, z, PRECIP, .026).set(x, z, CLOUD_LOW, .8);
                }
            }
            frames[step] = grid.frame(step, 847);
        }
        var t = new AtmosphereTimeline();
        for (int g = 0; g <= move; g++) {
            deliver(t, frames, g);
            double x = g == move ? 768 : -768;
            var n = t.advance(g, new AtmosphereTimeline.Probe(x, 64.62, 256, 63),
                    new AtmosphereTimeline.Probe(x, 63, 256, 63));
            if (g == move - 1) {
                // The slower correction still matters at home.
                if (hail) assertTrue(n.feet().hailMm() > 20);
                else {
                    var here = t.sampleAt(x, 64, 256, 63, 0, null);
                    assertTrue(Math.abs(n.feet().snow() - here.snowIntensity) > .15);
                }
            }
            if (g != move) continue;
            assertEquals(move == 430, t.fadeLength() > 0);
            assertEquals(g, n.weatherTick());
            assertFalse(n.holding());
            var site = t.sampleAt(x, 64, 256, 63, 0, null);
            assertEquals(incoming, site.snowIntensity > .15);
            assertEquals(0, site.hailMm);
            for (var p : new AtmosphereNow.Player[]{n.camera(), n.feet()}) {
                assertEquals(site.hailMm, p.hailMm(), 1e-6);
                assertEquals(site.snowIntensity, p.snow(), 1e-6);
                assertEquals(site.cloudLow, p.cloudLow(), 1e-6);
            }
        }
    }
}
