package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class HeldCoreRateTests {
    private static final AtmosphereTimeline.Probe EYE = new AtmosphereTimeline.Probe(0, 72, 0, 70);

    private static void window(AtmosphereTimeline t, long source, int game, int step, boolean storm) {
        var grid = new SamplerTestFrames.Grid(32, 512);
        if (storm) grid.cell(SamplerTestFrames.storm(17, 160, -120, 0, 0), .05);
        var near = WeatherFrame.packetWindow(grid.frame(step, source), 16, 16);
        var packet = WindowCodec.encode(near, null, new WindowCodec.Clock(game, game, 1));
        assertTrue(t.tryOfferWindow(game, WindowCodec.decode(packet)));
    }

    private static boolean point(AtmosphereTimeline t, int source, int g, int health, int age) {
        var p = new WindowCodec.Point(source, health, age, new WindowCodec.Clock(g, g, 1),
                false, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0);
        return t.tryOfferPoint(g, WindowCodec.decodePoint(WindowCodec.encodePoint(p)));
    }

    private static double rate(AtmosphereTimeline t, int g) {
        var n = t.advance(g, EYE, EYE);
        var cells = new ArrayList<CellView>();
        t.forEachCell(0, cells::add);
        assertEquals(n.cells().size(), cells.size());
        if (cells.isEmpty()) return 0;
        assertEquals(1, cells.size());
        assertEquals(n.cells().getFirst().coreRate, cells.getFirst().coreRate);
        return cells.getFirst().coreRate;
    }

    @Test void aReturningPlayerGetsAStaleShaftOnlyWhileItIsStillWet() {
        var t = new AtmosphereTimeline();
        assertTrue(point(t, 847, 2600, 3, 600));
        window(t, 847, 2600, 20, true);
        var normal = new AtmosphereTimeline();
        window(normal, 847, 2600, 20, true);
        double full = rate(normal, 2600);
        assertTrue(full > .04);
        assertEquals(full * .5, rate(t, 2600), 1e-7);
        assertEquals(0, rate(t, 3200));
        assertEquals(0, t.sampleAt(160, 72, -120, 70, 0, null).rainIntensity);
        assertEquals(normal.now().cells().getFirst().r, t.now().cells().getFirst().r);
        assertTrue(t.now().cells().getFirst().w > 0);
        assertEquals(full, rate(normal, 3500)); // packet delay alone is not a pause
    }

    @Test void clockAndOldTowerCannotRestoreAnExpiredShaft() {
        for (boolean wet : new boolean[]{false, true}) for (int lag : new int[]{-10, 10}) {
            var t = new AtmosphereTimeline();
            assertTrue(point(t, 847, 3400, 3, 1400));
            window(t, 847, 3400, 20, true);
            t.advance(3400, EYE, EYE);
            int pointAt = 8000 + Math.max(lag, 0);
            int windowsAt = 8000 + Math.max(-lag, 0);
            for (int g = 8000; g <= 8230; g++) {
                if (g == pointAt) assertTrue(point(t, 847, g, 0, 0));
                if (g == windowsAt) for (int i = 80; i <= 82; i++) window(t, 847, g, i, wet);
                double rate = rate(t, g);
                if (!wet || g <= 8010) assertEquals(0, rate, 1e-7, "tick " + g);
                if (g == 8230) assertEquals(wet, rate > .04);
            }
        }
    }

    @Test void freshSourceAndRejoinKeepTheirOwnShower() {
        for (boolean disconnect : new boolean[]{true, false}) {
            var t = new AtmosphereTimeline();
            assertTrue(point(t, 847, 3400, 3, 1400));
            window(t, 847, 3400, 20, true);
            t.advance(3400, EYE, EYE);
            if (disconnect) t.forget();
            int source = disconnect ? 847 : 848;
            window(t, source, 100, 1, true);
            if (!disconnect) assertFalse(point(t, 847, 3410, 3, 1410));
            assertTrue(rate(t, 100) > .04);
            assertEquals(source, t.now().sourceId());
        }
    }
}
