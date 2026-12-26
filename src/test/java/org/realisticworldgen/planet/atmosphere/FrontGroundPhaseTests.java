package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;

class FrontGroundPhaseTests {
    // A wet cold band borders a warmer, weakly precipitating column. Reverse for
    // a cold snap. At the receiver the spline and the ledger tent agree on phase.
    private static WeatherFrame front(int step, boolean cold, float upper) {
        return front(step, cold, upper, false);
    }

    private static WeatherFrame front(int step, boolean cold, float upper, boolean seam) {
        var g = new AtmosGrid(1, 16, 512, 8, 8192, Topology.WRAPPED);
        var s = new AtmosState(step, 100, g.count());
        var d = new AtmosDiagnostics(g.count());
        for (int i = 0; i < g.count(); i++) {
            // Transpose the front to run down the date line for the wrapped case.
            boolean coldSide = seam ? g.x(i) >= 8 : g.z(i) < 8;
            boolean wet = cold != coldSide;
            s.ts[i] = coldSide ? -8 : 8;
            s.ta[i] = upper;
            d.tDay[i] = upper + 16;
            d.hMeanY[i] = 100;
            d.precip[i] = wet ? (step == 239 ? .014f : .012f) : .0002f;
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(upper, s.ts[i]);
            d.freezing[i] = AtmosColumn.freezing(upper, s.ts[i]);
        }
        var f = FrameQuantizer.build(s, d, g, 847, .375f, step % 240 / 240f, 0);
        if (seam) return f;
        return packet(f, 8, 8);
    }

    private static WeatherFrame packet(WeatherFrame f, int x, int z) {
        return WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, x, z),
                null, new WindowCodec.Clock(f.tick(), f.tick(), 1))).near();
    }

    private static void check(boolean cold) {
        var a = front(239, cold, -18);
        var b = front(240, cold, -18);
        int z = cold ? -224 : 224;
        for (int tick : new int[]{23900, 23950, 24000}) {
            var grid = WeatherSampler.sample(a, b, 0, 101, z, Double.NaN, tick, null);
            assertEquals(cold, grid.rainIntensity > grid.snowIntensity);
            for (int y : new int[]{100, 99, 101}) {
                var s = WeatherSampler.sample(a, b, 0, y + 1, z, y, tick, null);
                assertTrue(cold ? s.airC < -2 : s.airC > 2);
                assertEquals(grid.rainMmPerTick + grid.snowMmPerTick, s.rainMmPerTick + s.snowMmPerTick, 1e-8);
                assertEquals(0, cold ? s.rainMmPerTick : s.snowMmPerTick, 1e-8);
                assertTrue((cold ? s.snowIntensity : s.rainIntensity) > .05);
            }
        }
    }

    @Test void warmGroundDoesNotInheritTheWetNeighboursSnow() { check(false); }

    @Test void coldGroundDoesNotInheritTheWetNeighboursRain() { check(true); }

    @Test void dateLinePacketSwitchMatchesTheFullFrontInBothHemispheres() {
        for (boolean cold : new boolean[]{true, false}) {
            var a = front(239, cold, -18, true);
            var b = front(240, cold, -18, true);
            int x = -4096 + (cold ? -224 : 224);
            for (int z : new int[]{-2048, 2048}) {
                var west = packet(a, 15, 8 + z / 512);
                var east = packet(b, 0, 8 + z / 512);
                for (int tick : new int[]{23900, 23950, 24000}) {
                    var full = WeatherSampler.sample(a, b, x, 101, z, 100, tick, null);
                    assertTrue((cold ? full.snowIntensity : full.rainIntensity) > .05);
                    assertEquals(0, cold ? full.rainMmPerTick : full.snowMmPerTick, 1e-8);
                    for (int copy : new int[]{x, x + 8192}) {
                        var near = WeatherSampler.sample(west, east, copy, 101, z, 100, tick, null);
                        assertEquals(full.airC, near.airC);
                        assertEquals(full.rainMmPerTick, near.rainMmPerTick);
                        assertEquals(full.snowMmPerTick, near.snowMmPerTick);
                    }
                }
            }
        }
    }

    @Test void legacyWindowsKeepTheDeliveredPhaseAtMeanHeight() {
        var f = front(239, true, Float.NaN);
        var grid = WeatherSampler.sample(f, null, 0, 101, -224, Double.NaN, f.tick(), null);
        var s = WeatherSampler.sample(f, null, 0, 101, -224, 100, f.tick(), null);
        assertTrue(grid.rainIntensity > .05);
        assertEquals(grid.rainMmPerTick, s.rainMmPerTick);
        assertEquals(grid.snowMmPerTick, s.snowMmPerTick);
    }

    @Test void aMeltLayerStillAllowsLiquidOverColdGround() {
        var f = front(239, true, -4);
        var s = WeatherSampler.sample(f, null, 0, 101, -224, 100, f.tick(), null);
        assertTrue(s.airC < -2);
        assertTrue(AtmosColumn.freezing(-4, -8));
        assertTrue(s.rainIntensity > .05);
        assertEquals(WeatherSampler.sample(f, null, 0, 101, -224, Double.NaN, f.tick(), null).rainMmPerTick,
                s.rainMmPerTick);
    }
}
