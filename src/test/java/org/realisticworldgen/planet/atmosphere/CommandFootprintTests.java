package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class CommandFootprintTests {
    private static AtmosTopology plane(boolean wrapped) {
        var kind = wrapped ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED;
        var cfg = new PlanetConfig(65536, 64, 12, .7, 1, .45, 63, kind, true);
        return AtmosTopology.of(AtmosGrid.of(cfg), cfg);
    }

    @Test void controllerAndBirthMasksKeepTheExactRingAcrossTheSeamAndThroughExpiry() {
        for (boolean wrapped : new boolean[]{false, true}) {
            var topo = plane(wrapped);
            var g = topo.grid();
            var state = new AtmosState(20, 100, g.count());
            var p = Perturbations.command(Perturbation.Kind.CLEAR, 7, 20,
                    topo.blockX(63), topo.blockZ(63), 1, 1200, true);
            state.perturbations.add(p);
            for (double radius : new double[]{Math.nextDown(5120.), 5120, Math.nextUp(5120.), 60000}) {
                p.radius = radius;
                var expected = new boolean[g.count()];
                for (int c = 0; c < expected.length; c++) {
                    var delta = topo.separation(p.x, p.z, topo.blockX(g.x(c)), topo.blockZ(g.z(c)));
                    expected[c] = StrictMath.hypot(delta[0], delta[1]) <= radius;
                }
                state.step = p.applyStep;
                assertArrayEquals(expected, Perturbations.birthBlockMask(state, topo));
                assertArrayEquals(expected, Perturbations.footprintMask(state, topo));
                assertEquals(wrapped, expected[g.index(0, 0, 0)]);
                assertEquals(radius >= 5120, expected[g.index(0, 60, 59)]);
                state.step = p.endStep + Perturbations.DAY_STEPS - 1;
                assertArrayEquals(new boolean[g.count()], Perturbations.birthBlockMask(state, topo));
                assertArrayEquals(expected, Perturbations.footprintMask(state, topo));
                state.step++;
                assertArrayEquals(new boolean[g.count()], Perturbations.footprintMask(state, topo));
            }
        }
    }

    @Test void dryAirAndRainBandKeepTheFullDistanceWeightOnBothPlanes() {
        for (boolean wrapped : new boolean[]{false, true}) {
            var topo = plane(wrapped);
            var g = topo.grid();
            var state = new AtmosState(10, 100, g.count());
            double x = topo.blockX(1), z = topo.blockZ(62);
            var dry = Perturbations.command(Perturbation.Kind.SANDSTORM, 1, 0, x, z, 1, 6000, true);
            var wet = Perturbations.command(Perturbation.Kind.RAIN, 2, 0, x, z, 1, 6000, true);
            state.perturbations.add(dry);
            state.perturbations.add(wet);
            var weights = Perturbations.dryAirWeights(state, topo);
            for (int c = 0; c < g.count(); c++) {
                double bx = topo.blockX(g.x(c)), bz = topo.blockZ(g.z(c));
                var d = topo.separation(x, z, bx, bz);
                double r = StrictMath.hypot(d[0], d[1]);
                assertEquals(Perturbations.edgeWeight(r / dry.radius), weights[c]);
                assertEquals(weights[c], Perturbations.dryAirWeightAt(state, topo, bx, bz));
                assertEquals(Perturbations.edgeWeight(r / wet.radius), Perturbations.rainBandAt(state, topo, bx, bz, 1000));
            }
        }
    }
}
