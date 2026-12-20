package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class WindowPhysicalWindTests {
    private static final WindowCodec.Clock CLOCK = new WindowCodec.Clock(1, 100, 1);

    private static WeatherFrame frame(double scale, int count, boolean wrapped) {
        var f = new SamplerTestFrames.Grid(32, 512).frame(1, 847);
        var records = new VortexRec[count];
        var winds = new double[count * 2];
        for (int i = 0; i < count; i++) {
            int id = i - 16;
            int kind = i % 5;
            records[i] = WindowCodecVortexTests.rec(id, kind, 8100 - i * 23, 100 + i);
            winds[2 * i] = 15 - i * .3125;
            winds[2 * i + 1] = -2.015625 + i;
        }
        return new WeatherFrame(1, 100, 847, 0, 0, 32, 32, 32, 32, 512,
                wrapped ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED, 0,
                .25f, .5f, f.grid, f.cells, f.systems, records, 0, scale, winds);
    }

    @Test void exactPhysicalValuesFollowTheSelectedVorticesAcrossWrapsAndCapacityLimits() {
        for (boolean wrap : new boolean[]{false, true}) {
            for (double scale : new double[]{.05, .33, 1, 3}) {
                WeatherFrame full = frame(scale, 40, wrap);
                var near = WeatherFrame.packetWindow(full, 0, 16, true);
                var far = FarWindow.of(full, 0, 16);
                var v3 = WindowCodec.encode(near, far, CLOCK);
                var precise = WindowCodec.encodeWind(full, near, far, CLOCK);
                assertEquals(16, near.vortices.length);
                assertEquals(v3.length + 256, precise.length);
                assertArrayEquals(v3, Arrays.copyOf(precise, v3.length));
                var restored = WindowCodec.decodeWind(precise, scale);
                assertArrayEquals(near.vortices, restored.near().vortices);
                assertArrayEquals(far.data(), restored.far().data());
                assertEquals(CLOCK, restored.clock());
                var decoded = restored.near();
                for (int j = 0; j < decoded.vortices.length; j++) {
                    int index = decoded.vortices[j].idLow() + 16;
                    assertEquals(15 - index * .3125, decoded.vortexCarryX(j));
                    assertEquals(-2.015625 + index, decoded.vortexCarryZ(j));
                }
                assertArrayEquals(precise, WindowCodec.encodeWind(decoded, decoded, restored.far(), CLOCK));
            }
        }
    }

    @Test void preciseWindIsConsistentAtEveryTickAcrossASpeedChange() {
        var a = frame(.05, 2, false);
        var b = frame(3, 2, false);
        b = new WeatherFrame(2, 200, b.sourceId, 0, 0, 32, 32, 32, 32, 512, b.topology,
                0, .25f, .5f, b.grid, b.cells, b.systems, b.vortices, 0, 3, b.physicalVortexVelocities(b.vortices));
        var da = roundTrip(a);
        var db = roundTrip(b);
        var server = new ArrayList<VortexView>();
        var client = new ArrayList<VortexView>();
        for (int tick = 100; tick <= 200; tick++) {
            server.clear();
            client.clear();
            WeatherSampler.vortices(a, b, 8000, 100, 1000, tick, server);
            WeatherSampler.vortices(da, db, 8000, 100, 1000, tick, client);
            assertEquals(2, server.size());
            assertEquals(server.size(), client.size());
            for (int i = 0; i < server.size(); ++i) {
                var x = server.get(i);
                var y = client.get(i);
                assertEquals(x.id, y.id);
                assertEquals(x.vx, y.vx);
                assertEquals(x.vz, y.vz);
                assertEquals(x.carryX, y.carryX);
                assertEquals(x.carryZ, y.carryZ);
                assertTrue(x.carryX > 14);
            }
        }
    }

    private static WeatherFrame roundTrip(WeatherFrame f) {
        var near = WeatherFrame.packetWindow(f, 31, 16, true);
        return WindowCodec.decodeWind(WindowCodec.encodeWind(f, near, null, CLOCK), f.motionScale()).near();
    }

    @Test void extensionHasStrictLengthAndComponentBoundsAndDoesNotChangeLegacyDecoding() {
        var full = frame(3, 2, false);
        var near = WeatherFrame.packetWindow(full, 31, 16, true);
        var plain = WindowCodec.encode(near, null, CLOCK);
        var bytes = WindowCodec.encodeWind(full, near, null, CLOCK);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(bytes, 3));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decodeWind(plain, 3));
        for (int delta : new int[]{-1, 1}) {
            assertThrows(IllegalArgumentException.class, () -> WindowCodec.decodeWind(Arrays.copyOf(bytes, bytes.length + delta), 3));
        }
        for (double bad : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, 641, -641}) {
            var copy = bytes.clone();
            ByteBuffer.wrap(copy).putDouble(plain.length, bad);
            assertThrows(IllegalArgumentException.class, () -> WindowCodec.decodeWind(copy, 3));
        }
        assertNull(WindowCodec.encodeWind(WindowCodec.decode(plain, 3).near(), near, null, CLOCK));
        assertNull(WindowCodec.encodeWind(full, WeatherFrame.packetWindow(full, 31, 16, false), null, CLOCK));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.encodeWind(frame(.05, 2, false), near, null, CLOCK));
    }
}
