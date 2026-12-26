package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;

class WrappedCycloneTieTests {
    private static final int HALF = 8192;

    private static WeatherFrame frame(int step, boolean alongZ, Topology topology) {
        var grid = new AtmosGrid(1, 32, 512, 8, 2 * HALF, topology);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = .33;
        // Track parallel to the seam. An outer band reaches the opposite side of a Small map.
        int along = step == 239 ? 2044 : 2052;
        var c = AtmosTropical.born(42, 0, alongZ ? along : 0, alongZ ? 0 : along);
        c.stage = TropicalCyclone.Stage.STORM;
        c.vmax = 19;
        c.rmw = HollandProfile.rmwFor(c.vmax, c.sizeFactor);
        c.b = HollandProfile.shapeB(c.vmax, AtmosTropical.shapeSpread(c.id));
        c.phi = .05 * (step - 239);
        c.vx = alongZ ? 5 : 0;
        c.vz = alongZ ? 0 : 5;
        state.cyclones.add(c);
        for (int i = 0; i < grid.count(); i++) {
            state.ts[i] = d.tDay[i] = alongZ ? -10 : 15;
            state.ta[i] = -5;
            d.rainFrac[i] = alongZ ? 0 : 1;
            d.hMeanY[i] = 63;
            d.rh[i] = .7f;
        }
        return FrameQuantizer.build(state, d, grid, 847, .2f, .25f, 0);
    }

    private static WeatherFrame receive(WeatherFrame f, boolean alongZ, int edge, boolean precise) {
        var near = WeatherFrame.packetWindow(f, alongZ ? 20 : edge, alongZ ? edge : 20, true);
        var clock = new WindowCodec.Clock(f.tick, f.tick, 1);
        return precise ? WindowCodec.decodeWind(WindowCodec.encodeWind(f, near, null, clock), .33).near()
                : WindowCodec.decode(WindowCodec.encode(near, null, clock), .33).near();
    }

    private static WeatherSample at(WeatherFrame a, WeatherFrame b, boolean alongZ, int edge, int tick) {
        return WeatherSampler.sample(a, b, alongZ ? 2048 : edge, 65, alongZ ? edge : 2048, 63, tick, null);
    }

    private static void checkAliases(WeatherFrame a, WeatherFrame b, boolean alongZ) {
        for (int tick : new int[]{23900, 23949, 23950, 23951, 24000}) {
            var expected = at(a, b, alongZ, -HALF, tick);
            assertTrue((alongZ ? expected.snowMmPerTick : expected.rainMmPerTick) > 0);
            assertTrue((alongZ ? expected.windX : expected.windZ) < 0);
            for (int edge : new int[]{HALF, -3 * HALF, 3 * HALF}) {
                var alias = at(a, b, alongZ, edge, tick);
                assertEquals(expected.rainMmPerTick, alias.rainMmPerTick);
                assertEquals(expected.snowMmPerTick, alias.snowMmPerTick);
                assertEquals(expected.rainIntensity, alias.rainIntensity);
                assertEquals(expected.windX, alias.windX);
                assertEquals(expected.windZ, alias.windZ);
                assertEquals(expected.cloudLow, alias.cloudLow);
                assertEquals(expected.cloudHigh, alias.cloudHigh);
            }
        }
    }

    @Test void datelineAliasesAgreeOnFullFrames() {
        checkAliases(frame(239, false, Topology.WRAPPED), frame(240, false, Topology.WRAPPED), false);
    }

    @Test void polarAliasesAgreeOnFullFrames() {
        checkAliases(frame(239, true, Topology.WRAPPED), frame(240, true, Topology.WRAPPED), true);
    }

    @Test void bothCodecsPreserveAliasesWhenTheWindowRecentresAcrossEitherEdge() {
        for (boolean alongZ : new boolean[]{false, true}) {
            var a = frame(239, alongZ, Topology.WRAPPED);
            var b = frame(240, alongZ, Topology.WRAPPED);
            for (boolean precise : new boolean[]{false, true}) {
                checkAliases(receive(a, alongZ, 31, precise), receive(b, alongZ, 0, precise), alongZ);
            }
        }
    }

    @Test void canonicalOrderNearTiesAndBoundedSeparationStayIntact() {
        try (var p = new WeatherSampler.Pairing()) {
            var wrapped = frame(239, false, Topology.WRAPPED);
            p.pair(wrapped, wrapped);
            assertEquals(HALF, p.sepX(-HALF, 0));
            assertEquals(-HALF, p.sepZ(0, -HALF));
            assertEquals(HALF, p.sepX(HALF, 0));
            assertEquals(-HALF, p.sepZ(0, HALF));
            assertEquals(HALF, p.sepZ(-100, HALF - 100));
            assertEquals(-HALF, p.sepX(HALF - 100, -100));
            assertEquals(HALF - .125, p.sepX(0, HALF - .125));
            assertEquals(-HALF + .125, p.sepZ(0, HALF + .125));
            var bounded = frame(239, false, Topology.BOUNDED);
            p.pair(bounded, bounded);
            assertEquals(HALF, p.sepX(0, HALF));
            assertEquals(-2 * HALF, p.sepZ(HALF, -HALF));
        }
    }
}
