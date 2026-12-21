package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class TropicalCloudTests {
    static final int R = 1024;
    static final long ID = 0x12_8321_ABCDL;

    static AtmosGrid grid(boolean wrap) {
        return new AtmosGrid(1, 64, 512, 1, 32768,
                wrap ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED);
    }

    static AtmosState storm(AtmosTopology t, int x, int z) {
        var s = new AtmosState(1, 100, t.grid().count());
        var c = AtmosTropical.born(ID, 0, t.blockX(x), t.blockZ(z));
        c.vmax = 55;
        c.stage = TropicalCyclone.Stage.HURRICANE;
        c.rmw = R;
        c.b = 1.5;
        c.vx = 8;
        c.phi = 1.2;
        s.cyclones.add(c);
        return s;
    }

    static WeatherSample sample(WeatherFrame f, double x, double z) {
        var out = new WeatherSample();
        out.textureless = true;
        return WeatherSampler.sample(f, null, x, 65, z, 63, 100, out);
    }

    @Test void coherentEyeAndWallThroughQuantisationAndBothPacketFormats() {
        var g = grid(true);
        var t = new PlaneTopology(g, g.topology());
        var s = storm(t, 31, 20);
        var c = s.cyclones.getFirst();
        var d = new AtmosDiagnostics(g.count());
        TropicalClouds.project(s, t, d);
        var far = FrameQuantizer.build(s, d, g, 847, .2f, .3f, 0);
        for (var layer : new WeatherFrame.Field[] {WeatherFrame.Field.CLOUD_LOW,
                WeatherFrame.Field.CLOUD_MID, WeatherFrame.Field.CLOUD_HIGH}) {
            assertTrue(far.value(g.index(0, 31, 20), layer) < .25);
            assertTrue(far.value(g.index(0, 33, 20), layer) > .93);
            assertEquals(0, far.value(g.index(0, 44, 20), layer));
        }
        // A coarse upper deck spanning the eye must not plug it in the near sky.
        Arrays.fill(d.cloudHigh, 1);
        var full = FrameQuantizer.build(s, d, g, 847, .2f, .3f, 0);
        var near = WeatherFrame.packetWindow(full, 31, 20, true);
        var clock = new WindowCodec.Clock(1, 100, 1);
        for (var f : new WeatherFrame[]{full, WindowCodec.decode(WindowCodec.encode(near, null, clock), 3).near(),
                WindowCodec.decodeWind(WindowCodec.encodeWind(full, near, null, clock), 3).near()}) {
            var eye = sample(f, c.x, c.z);
            var wall = sample(f, c.x + R, c.z);
            assertTrue(eye.cloudHigh < .1 && eye.cloudMid < .25 && eye.cloudLow < .05);
            assertEquals(0, eye.rainMmPerTick + eye.snowMmPerTick);
            assertTrue(wall.cloudHigh > .95 && wall.cloudMid > .95 && wall.cloudLow > .95);
            assertTrue(wall.rainMmPerTick + wall.snowMmPerTick > .04);
            assertTrue(wall.skyDarkness > eye.skyDarkness + .4);
        }
    }

    @Test void armsFollowActualRainPointsAsPhaseAndRotationChange() {
        var g = grid(false);
        var t = new PlaneTopology(g, g.topology());
        for (int row : new int[]{20, 44}) for (boolean reverse : new boolean[]{false, true}) {
            var s = storm(t, 31, row);
            var c = s.cyclones.getFirst();
            c.anticyclonic = reverse;
            for (double phase : new double[]{0, 1.9, 6.28}) {
                c.phi = phase;
                var f = FrameQuantizer.build(s, new AtmosDiagnostics(g.count()), g, 847, .2f, .3f, 0);
                int sense = AtmosTropical.senseOf(c, t);
                var points = AtmosTropical.rainPoints(c, sense);
                double turn = StrictMath.PI / c.arms;
                for (int k = 0; k < c.arms; k++) {
                    double[] p = points.get(14 + k * 8 + 4);
                    var arm = sample(f, c.x + p[0], c.z + p[1]);
                    var gap = sample(f, c.x + p[0] * StrictMath.cos(turn) - p[1] * StrictMath.sin(turn),
                            c.z + p[1] * StrictMath.cos(turn) + p[0] * StrictMath.sin(turn));
                    assertTrue(arm.cloudLow > gap.cloudLow + .45);
                    assertTrue(arm.cloudHigh > gap.cloudHigh + .22);
                    assertTrue(arm.rainMmPerTick + arm.snowMmPerTick > gap.rainMmPerTick + gap.snowMmPerTick);
                }
                assertEquals(123456, AtmosTropical.rainStamps(c, sense, 123456).stream()
                        .mapToDouble(PrecipStamp::volume).sum(), 1e-8);
            }
        }
    }

    @Test void projectedFootprintRespectsEdgesAndDoesNotMoveWaterOrWind() {
        for (boolean wrap : new boolean[]{true, false}) {
            var g = grid(wrap);
            var t = new PlaneTopology(g, g.topology());
            var s = storm(t, 63, 20);
            var d = new AtmosDiagnostics(g.count());
            Arrays.fill(d.precip, .03f);
            Arrays.fill(d.windX, 7);
            d.cloudLow[0] = .25f;
            var digest = s.digest();
            TropicalClouds.project(s, t, d);
            assertArrayEquals(digest, s.digest());
            assertEquals(wrap ? 1 : 0, d.cloudLow[g.index(0, 1, 20)], .001);
            assertEquals(.25f, d.cloudLow[0]);
            for (int i = 0; i < g.count(); i++) {
                assertEquals(.03f, d.precip[i]);
                assertEquals(7, d.windX[i]);
            }
            var clear = new AtmosDiagnostics(g.count());
            s.cyclones.clear();
            TropicalClouds.project(s, t, clear);
            assertArrayEquals(new float[g.count()], clear.cloudHigh);
        }
    }

    @Test void immatureAndDepartingSystemsDoNotHaveAnOpaqueHurricaneDeck() {
        var v = new VortexView();
        v.radius = R;
        var a = new VortexField.Acc();
        v.vmax = 12;
        TropicalClouds.add(v, R, 0, R, 1.15, 0, a);
        assertTrue(a.high > 0 && a.high < .25);
        v.vmax = 55;
        v.presence = .5f;
        a.clear();
        TropicalClouds.add(v, R, 0, R, 1.15, 0, a);
        assertEquals(.5, a.high, .001);
        v.presence = 0;
        a.clear();
        TropicalClouds.add(v, R, 0, R, 1.15, 0, a);
        assertEquals(0, a.optical + a.cover + a.low + a.mid + a.high);
    }
}
