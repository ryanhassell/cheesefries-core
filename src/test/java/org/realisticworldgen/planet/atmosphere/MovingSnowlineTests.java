package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;

class MovingSnowlineTests {
    private static WindowCodec.Window front(int step, boolean wrapped, boolean ridge,
                                            int offset, float wind, double speed) {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, wrapped ? Topology.WRAPPED : Topology.BOUNDED);
        var s = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = speed;
        for (int i = 0; i < grid.count(); i++) {
            boolean cold = (grid.x(i) < 16 + offset) ^ wrapped;
            d.windX[i] = wind;
            d.precip[i] = cold ? .012f : .008f;
            d.tDay[i] = 2;
            d.hMeanY[i] = ridge && cold ? 163 : 63;
            s.ts[i] = ridge ? (cold ? -3 : 6) : (cold ? 2 : 10);
            s.ta[i] = -20;
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(s.ta[i], s.ts[i]);
        }
        var f = FrameQuantizer.build(s, d, grid, 847, .375f, .4f, 0);
        int x = wrapped ? 0 : 16;
        var bytes = WindowCodec.encode(WeatherFrame.packetWindow(f, x, 16),
                FarWindow.of(f, x, 16), new WindowCodec.Clock(100, 100, 1));
        return WindowCodec.decode(bytes, speed);
    }

    @Test void hillsideFollowsTheLateFrontEvenOnTheFirstWindow() {
        for (boolean wrapped : new boolean[]{false, true}) for (int count : new int[]{1, 2}) {
            var timeline = new AtmosphereTimeline();
            for (int k = 4 - count; k <= 3; k++)
                timeline.offerWindow(100, front(k, wrapped, false, 0, 18, .33));
            int x = (wrapped ? -8192 : 0) + 140;
            var eye = new AtmosphereTimeline.Probe(x, 131, 0, 130);
            var first = timeline.advance(300, eye, eye);
            assertTrue(first.camera().rain() > .4);
            for (int late : new int[]{100, 300, 600, 900, 1200}) {
                var now = timeline.advance(300 + late, eye, eye);
                assertFalse(now.holding());
                var local = timeline.sampleAt(x, 131, 0, 130, 0, null);
                double source = x - late / 20.0 * 18 * .33;
                var expected = WeatherSampler.sample(first.frameB(), null, source, 131, 0, 130, 300, null);
                assertEquals(expected.rainMmPerTick, local.rainMmPerTick, 1e-8);
                assertEquals(expected.snowMmPerTick, local.snowMmPerTick, 1e-8);
                assertEquals(expected.snowIntensity, now.camera().snow(), 1e-6);
                if (late >= 900) assertTrue(now.camera().snow() > .4 && now.camera().rain() == 0);
            }
        }
    }

    @Test void bothEndsOfAnOnTimeMovingFrontUseTheirOwnThermalDonors() {
        // A 513-block displacement in one step carries a 512-block front almost exactly one cell.
        var a = front(2, false, false, 0, 34.2f, 3).near();
        var b = front(3, false, false, 1, 34.2f, 3).near();
        var mid = WeatherSampler.sample(a, b, 400, 144, 0, 143, 250, null);
        // Tent temperatures at 400 - 256.5 and 400 + 256.5 relative to the two fronts.
        double ts = 6 + 8 * (400 - 256) / 512.0;
        double expected = AtmosColumn.rainFraction(ts - 80 * AtmosColumn.GAMMA);
        assertEquals(expected, mid.rainMmPerTick / (mid.rainMmPerTick + mid.snowMmPerTick), 1e-6);
    }

    @Test void movementAcrossReliefDoesNotImportTheRidgeElevationAsAColdSnap() {
        var a = front(2, false, true, 0, 18, .33).near();
        var b = front(3, false, true, 0, 18, .33).near();
        // Both sides have the same sea-level equivalent: 6 C at 63 and -3 C at 163.
        for (int late = 0; late <= 1200; late += 100) {
            var s = WeatherSampler.sample(a, b, 140, 131, 0, 130, 300 + late, null, null, late);
            assertEquals(6 - (131 - 63) * AtmosColumn.GAMMA, s.airC, 1e-5);
            var valley = WeatherSampler.sample(a, b, 140, 64, 0, 63, 300 + late, null, null, late);
            assertEquals(s.rainMmPerTick + s.snowMmPerTick, valley.rainMmPerTick + valley.snowMmPerTick, 1e-8);
        }
    }
}
