package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosMicrophysics.LowType;
import org.realisticworldgen.planet.atmosphere.WeatherFrame.Field;

import static org.junit.jupiter.api.Assertions.*;

class WeatherSampleCoordinatesTests {
    // A 16,384-block planet. A solid stratus bank upstream, clear downstream.
    private static WindowCodec.Window front(Topology topology, boolean alongZ, int step, double rise) {
        var grid = new SamplerTestFrames.Grid(32, 512)
                .all(alongZ ? Field.WIND_Z : Field.WIND_X, 18).all(Field.LCL, 22);
        grid.topology = topology;
        grid.sunFrac = step % 240 / 240f;
        int edge = topology == Topology.WRAPPED ? 0 : 16;
        for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++) {
            boolean upstream = Math.floorMod((alongZ ? z : x) - edge, 32) >= 16;
            grid.set(x, z, Field.P_PRIME, (upstream ? 1 : -1) + rise);
            if (upstream) grid.set(x, z, Field.CLOUD_LOW, 1).set(x, z, Field.CLOUD_WATER, .8)
                    .set(x, z, Field.LOW_TYPE, LowType.STRATUS.ordinal());
        }
        var frame = grid.frame(step, 847);
        var near = WeatherFrame.packetWindow(frame, alongZ ? 16 : edge, alongZ ? edge : 16);
        return WindowCodec.decode(WindowCodec.encode(near, null, new WindowCodec.Clock(0, 200, 1)), .33);
    }

    @Test void delayedDeckAndItsTypeCrossTogetherWithOneOrTwoReceivedWindows() {
        for (var topology : new Topology[]{Topology.BOUNDED, Topology.WRAPPED}) {
            for (boolean alongZ : new boolean[]{false, true}) for (boolean pair : new boolean[]{false, true}) {
                var t = new AtmosphereTimeline();
                if (pair) t.offerWindow(0, front(topology, alongZ, 1, 0));
                t.offerWindow(0, front(topology, alongZ, 2, 0));
                double pos = (topology == Topology.WRAPPED ? -8192 : 0) + 12.5;
                double x = alongZ ? 0 : pos, z = alongZ ? pos : 0;
                var p = new AtmosphereTimeline.Probe(x, 65, z, 63);
                var s = new WeatherSample();
                s.textureless = true;
                // 18 * .33 / 20 blocks per tick, crossing the nearest-cell edge between ticks 42 and 43.
                for (int late : new int[]{0, 42, 43, 600, 1200, 1201}) {
                    var now = t.advance(late, p, p);
                    assertEquals(late > 1200, now.holding());
                    t.sampleAt(x, 65, z, 63, 0, s);
                    assertEquals(late >= 43, s.cloudLow > .5);
                    assertEquals(late >= 43 ? LowType.STRATUS.ordinal() : LowType.NONE.ordinal(), s.lowType,
                            topology + " z=" + alongZ + " pair=" + pair + " late=" + late);
                }
            }
        }
    }

    @Test void onTimePacketsKeepTheNearerFrameRuleAndSharedMidnightEndpoint() {
        var a = front(Topology.WRAPPED, false, 239, 0).near();
        var b = front(Topology.WRAPPED, false, 240, 0).near();
        var c = front(Topology.WRAPPED, false, 241, 0).near();
        // At ten blocks past the seam, the A and B donors straddle the edge at half-step.
        double x = -8192 + 10;
        assertEquals(LowType.STRATUS.ordinal(), WeatherSampler.sample(a, b, x, 65, 0, 63, 23949, null).lowType);
        assertEquals(LowType.NONE.ordinal(), WeatherSampler.sample(a, b, x, 65, 0, 63, 23950, null).lowType);
        var before = WeatherSampler.sample(a, b, x, 65, 0, 63, b.tick, null);
        var after = WeatherSampler.sample(b, c, x, 65, 0, 63, b.tick, null);
        assertEquals(before.lowType, after.lowType);
        assertEquals(before.cloudLow, after.cloudLow);
        assertEquals(before.pressureHpa, after.pressureHpa);
    }

    @Test void pressureTendencyComparesFramesAtOneStationEvenInMovingAir() {
        var a = front(Topology.BOUNDED, false, 1, 0).near();
        var b = front(Topology.BOUNDED, false, 2, 0).near();
        var rising = front(Topology.BOUNDED, false, 2, .25).near();
        for (int tick : new int[]{100, 137, 200, 800}) {
            double late = Math.max(0, tick - 200);
            for (var older : new WeatherFrame[]{null, a}) {
                var s = WeatherSampler.sample(older, b, 12.5, 65, 0, 63, tick, null, null, late);
                assertEquals(0, s.tendencyHpaPerMin, 1e-6);
            }
            var s = WeatherSampler.sample(a, rising, 12.5, 65, 0, 63, tick, null, null, late);
            assertEquals(3, s.tendencyHpaPerMin, 1e-6); // +0.25 hPa in 100 ticks
        }
    }
}
