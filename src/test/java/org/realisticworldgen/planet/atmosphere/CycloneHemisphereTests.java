package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class CycloneHemisphereTests {
    static final WindowCodec.Clock CLOCK = new WindowCodec.Clock(1, 100, 1);
    static final double X = 512, R = 2048;

    static AtmosGrid grid(boolean wrapped) {
        return new AtmosGrid(1, 64, 1024, 8, 65536,
                wrapped ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED);
    }

    static AtmosState storm(AtmosGrid g, int step, double z, boolean reverse) {
        var state = new AtmosState(step, 100, g.count());
        var c = AtmosTropical.born(42, 0, X, z);
        c.anticyclonic = reverse;
        c.vmax = 50;
        c.vx = 15;
        c.rmw = R;
        c.b = 1.5;
        state.cyclones.add(c);
        return state;
    }

    static WeatherFrame frame(AtmosGrid g, AtmosState state, double scale) {
        var d = new AtmosDiagnostics(g.count());
        d.motionScale = scale;
        return FrameQuantizer.build(state, d, g, 847, .2f, .3f, 0);
    }

    static VortexView view(WeatherFrame a, WeatherFrame b, double tick) {
        var out = new ArrayList<VortexView>();
        WeatherSampler.vortices(a, b, 0, 0, Double.POSITIVE_INFINITY, tick, out);
        assertEquals(1, out.size());
        return out.getFirst();
    }

    @Test void eastEyewallTurnsWithTheSimulatedWindInBothHemispheres() {
        var g = grid(false);
        var topo = new PlaneTopology(g, g.topology());
        for (double z : new double[]{-8704, 8704}) for (boolean reverse : new boolean[]{false, true}) {
            var state = storm(g, 1, z, reverse);
            int n = g.count();
            double[] lowZ = new double[n];
            AtmosTropical.addWind(state, null, topo, new double[n], lowZ, new double[n], new double[n]);
            int i = g.index(0, 34, (int) topo.gridZ(z));
            assertTrue(Math.abs(lowZ[i]) > 40);
            for (double scale : new double[]{.05, .33, 1, 3}) {
                var f = frame(g, state, scale);
                var sample = WeatherSampler.sample(f, null, X + R, 65, z, 63, 100, null);
                assertEquals(lowZ[i], sample.windZ, .001, "z=" + z + " scale=" + scale);
                assertEquals(reverse, f.vortices[0].anticyclonic());
            }
        }
    }

    @Test void foldedCentreDeterminesRotationAcrossTheSeamAndOnBothWirePaths() {
        var g = grid(true);
        var state = storm(g, 1, 32740, false);
        state.cyclones.getFirst().vz = 15;
        var full = frame(g, state, 3);
        var near = WeatherFrame.packetWindow(full, 32, 0, true);
        var legacy = WindowCodec.decode(WindowCodec.encode(near, null, CLOCK), 3).near();
        var precise = WindowCodec.decodeWind(WindowCodec.encodeWind(full, near, null, CLOCK), 3).near();
        for (var f : new WeatherFrame[]{full, legacy, precise}) {
            assertEquals(-1, view(f, null, 100).sense);
            var advanced = view(f, null, 130);
            assertTrue(advanced.z < 0);
            assertEquals(1, advanced.sense);
        }
        var b = frame(g, storm(g, 2, -32740, false), 3);
        assertEquals(-1, view(full, b, 125).sense);
        assertEquals(1, view(full, b, 175).sense);
    }

    @Test void equatorAndTornadoSenseKeepTheirConventions() {
        var g = grid(false);
        assertEquals(1, view(frame(g, storm(g, 1, 0, false), 1), null, 100).sense);
        for (int sense : new int[]{1, -1}) {
            var state = new AtmosState(1, 100, g.count());
            var t = new Tornado();
            t.z = 8704;
            t.sense = sense;
            t.v = 38;
            t.rc = 60;
            t.life = 12000;
            state.tornadoes.add(t);
            assertEquals(sense, view(frame(g, state, 1), null, 100).sense);
        }
    }
}
