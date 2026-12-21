package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class UpperAirPhaseTests {
    private static final AtmosGrid GRID = new AtmosGrid(1, 24, 512, 8, 12288, PlanetConfig.Topology.BOUNDED);
    private static final WindowCodec.Clock CLOCK = new WindowCodec.Clock(0, 0, 1);

    private static WeatherFrame frame(int step, float upper, int low) {
        var state = new AtmosState(step, 100, GRID.count());
        var d = new AtmosDiagnostics(GRID.count());
        for (int i = 0; i < GRID.count(); i++) {
            d.hMeanY[i] = 63;
            d.tDay[i] = 7;
            state.ts[i] = 7;
            state.ta[i] = upper;
            d.rainFrac[i] = 1;
            d.precip[i] = .012f;
            d.freezing[i] = (low & 1) != 0;
            d.fog[i] = (low & 2) != 0;
            d.ringCooling[i] = (low & 4) != 0;
            d.drizzleShare[i] = (low & 8) != 0 ? 1 : 0;
        }
        return FrameQuantizer.build(state, d, GRID, 847, .25f, .5f, 0);
    }

    private static WeatherSample at(WeatherFrame frame, double h) {
        return WeatherSampler.sample(frame, null, 0, h + 1, 0, h, frame.tick(), null);
    }

    @Test void encoderReservesZeroAndKeepsOrdinaryFlags() {
        for (int code = 0; code <= 7; code++) {
            float upper = code == 0 ? Float.NaN : -10 + (code - 4) * 2.5f;
            for (int low = 0; low < 16; low++) {
                var f = frame(0, upper, low);
                assertEquals((code << 5) | low, (int) f.value(0, FLAGS));
                assertFalse(f.flag(0, WeatherFrame.FLAG_SLEET));
            }
        }
        assertEquals(32, (int) frame(0, -55, 0).value(0, FLAGS));
        assertEquals(224, (int) frame(0, 30, 0).value(0, FLAGS));
        assertEquals(0, (int) frame(0, Float.NEGATIVE_INFINITY, 0).value(0, FLAGS));
        var s = new AtmosState(0, 100, GRID.count());
        var d = new AtmosDiagnostics(GRID.count());
        d.tDay[0] = 7;
        s.ts[0] = -9;
        s.ta[0] = -10;
        var sleet = FrameQuantizer.build(s, d, GRID, 847, .25f, .5f, 0);
        assertEquals(128 | 16, (int) sleet.value(0, FLAGS));
        assertTrue(sleet.flag(0, WeatherFrame.FLAG_SLEET));
        assertFalse(sleet.flag(0, WeatherFrame.FLAG_FREEZING));
        d.tDay[0] = Float.NaN;
        var missing = FrameQuantizer.build(s, d, GRID, 847, .25f, .5f, 0);
        assertEquals(16, (int) missing.value(0, FLAGS));
    }

    @Test void everySignedAndUnsignedFlagByteSurvivesTheExistingPacket() {
        var grid = new SamplerTestFrames.Grid(24, 512);
        for (int v = 0; v < 256; v++) grid.set(4 + v % 16, 4 + v / 16, FLAGS, v);
        var f = grid.frame(0, 847);
        var near = WeatherFrame.packetWindow(f, 12, 12);
        var far = FarWindow.of(f, 12, 12);
        byte[] wire = WindowCodec.encode(near, far, CLOCK);
        assertEquals(72 + 5491 + 1183, wire.length);
        var decoded = WindowCodec.decode(wire);
        assertArrayEquals(near.grid(), decoded.near().grid());
        assertArrayEquals(far.data(), decoded.far().data());
        for (int v = 0; v < 256; v++) {
            int i = decoded.near().index(v % 16, v / 16);
            assertEquals(v, (int) decoded.near().value(i, FLAGS));
            for (int bit = 0; bit <= 4; bit++)
                assertEquals((v & (1 << bit)) != 0, decoded.near().flag(i, bit));
        }
    }

    @Test void upperAirDistinguishesGlazeFromSnowAndPelletsOnTheSameSlope() {
        var warm = frame(0, -10, 0);
        var cold = frame(0, -17.5f, 0);
        var near = WeatherFrame.packetWindow(warm, 12, 12);
        var copy = WindowCodec.decode(WindowCodec.encode(near, null, CLOCK)).near();
        double amount = at(warm, 63).rainMmPerTick;
        var frozen = at(cold, 163);
        assertEquals(amount, frozen.snowMmPerTick, 1e-8);
        assertEquals(0, frozen.rainMmPerTick + frozen.sleet + frozen.freezingRain, 1e-8);
        for (var f : new WeatherFrame[]{warm, copy}) {
            var glaze = at(f, 163);
            assertEquals(amount, glaze.rainMmPerTick, 1e-8);
            assertEquals(1, glaze.freezingRain, 1e-6);
            assertEquals(0, glaze.sleet + glaze.snowMmPerTick, 1e-8);
            var pellets = at(f, 240);
            assertEquals(amount, pellets.snowMmPerTick, 1e-8);
            assertEquals(pellets.snowIntensity, pellets.sleet, 1e-6);
            assertEquals(0, pellets.rainMmPerTick + pellets.freezingRain, 1e-8);
            assertEquals(0, at(f, 63).freezingRain);
        }
    }

    @Test void mixedLegacyAndNewWindowsConserveWaterAndJoinContinuously() {
        var legacy = frame(0, Float.NaN, 0);
        var cold = frame(1, -17.5f, 0);
        double amount = at(legacy, 163).rainMmPerTick;
        assertTrue(amount > 0);
        assertEquals(0, at(legacy, 163).freezingRain);
        for (int tick = 0; tick <= 100; tick++) {
            var s = WeatherSampler.sample(legacy, cold, 0, 164, 0, 163, tick, null);
            assertEquals(amount, s.rainMmPerTick + s.snowMmPerTick, 1e-8);
            assertEquals(amount * tick / 100, s.snowMmPerTick, 1e-8);
            assertEquals(0, s.freezingRain + s.sleet);
        }
    }
}
