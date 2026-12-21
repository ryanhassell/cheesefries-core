package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class UpperAirContourTests {
    private static WeatherFrame build(float[] day, float[] surface, float[] air, float[] height) {
        int n = (int) Math.sqrt(day.length);
        var grid = new AtmosGrid(1, n, 512, 8, 512 * n, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(280, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < day.length; i++) {
            state.ta[i] = air[i];
            state.ts[i] = surface[i];
            d.tDay[i] = day[i];
            d.hMeanY[i] = height[i];
            d.precip[i] = .012f;
            d.freezing[i] = AtmosColumn.freezing(air[i], surface[i]);
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(air[i], surface[i]);
        }
        return FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
    }

    private static WeatherFrame single(float day, float surface, float air) {
        return build(new float[]{day}, new float[]{surface}, new float[]{air}, new float[]{63});
    }

    private static double upper(WeatherFrame f, int i) {
        int o = WeatherFrame.CELL_BYTES * i;
        return FrameQuantizer.upperValue(f.grid[o + 5], f.grid[o + 18]);
    }

    @Test void theColdSideIncludesExactlyMinusTwelve() {
        for (float day = -2; day <= 12; day += .5f) {
            for (float ta : new float[]{Math.nextDown(-12f), -12f, Math.nextUp(-12f)}) {
                var f = single(day, -2, ta);
                assertEquals(ta > -12, upper(f, 0) > -12);
                assertEquals(ta > -12, f.flag(0, WeatherFrame.FLAG_FREEZING));
            }
        }
        assertTrue(Double.isNaN(upper(single(7, -2, Float.NaN), 0)));
        assertTrue(Double.isNaN(upper(single(Float.NaN, -2, -10), 0)));
    }

    @Test void anInversionPreservesBothSidesOfTheRefreezingThreshold() {
        // Both adjacent codes melt. Nearest rounding alone picks the wrong
        // side of the cold-layer threshold in each of these profiles.
        for (float ta : new float[]{-8.76f, -8.74f}) {
            float ts = ta < -8.75 ? -5.05f : -6;
            boolean pellets = AtmosColumn.sleet(ta, ts);
            var f = single(7, ts, ta);
            assertEquals(pellets, AtmosColumn.sleet(upper(f, 0), ts));
            assertEquals(pellets, f.flag(0, WeatherFrame.FLAG_SLEET));
            assertEquals(!pellets, f.flag(0, WeatherFrame.FLAG_FREEZING));
        }
    }

    @Test void neighbouringWarmAndColdColumnsSurviveTheSamePacket() {
        // Four adjacent donors at tick 28000 of Small seed 847, centred on a
        // local origin. One valley donor is already at the coldest wire code.
        var f = build(new float[]{-.04f, 16.8f, -1.39f, 14.64f},
                new float[]{-1.12f, 11.34f, -2.53f, 9.02f},
                new float[]{-12.770f, -10.306f, -11.997f, -10.996f},
                new float[]{378.59f, 136.82f, 391.84f, 199.60f});
        var near = WeatherFrame.packetWindow(f, 1, 1);
        byte[] wire = WindowCodec.encode(near, null, new WindowCodec.Clock(0, f.tick(), 1));
        assertEquals(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES, wire.length);
        var decoded = WindowCodec.decode(wire, f.motionScale()).near();
        assertArrayEquals(near.grid(), decoded.grid());
        for (var frame : new WeatherFrame[]{f, decoded}) {
            var cold = WeatherSampler.sample(frame, null, -160, 488.9, -224, 487.9, f.tick(), null);
            var warm = WeatherSampler.sample(frame, null, 160, 488.9, -224, 487.9, f.tick(), null);
            assertTrue(cold.snowIntensity > .05 && cold.sleet < cold.snowIntensity * .5);
            assertTrue(warm.snowIntensity > .05 && warm.sleet > warm.snowIntensity * .5);
            assertEquals(cold.snowMmPerTick, warm.snowMmPerTick, 1e-7);
        }
    }
}
