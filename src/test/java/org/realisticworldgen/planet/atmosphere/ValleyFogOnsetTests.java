package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class ValleyFogOnsetTests {
    private static final int FOG = 1 << WeatherFrame.FLAG_FOG;

    private static SamplerTestFrames.Grid grid(boolean fog) {
        var g = new SamplerTestFrames.Grid(8, 512).all(H_MEAN_Y, 96).all(RH, 1).all(LCL, 0)
                .all(CLOUD_LOW, .6).all(WIND_X, fog ? 2.75 : 3.25).all(FLAGS, fog ? FOG : 0);
        g.sunFrac = .75f;
        return g;
    }

    @Test void saturationCannotCreateAValleyLayerWithNoDepth() {
        var fog = new CloudGeometry.Fog();
        for (double h : new double[]{96, Math.nextUp(96.)}) {
            for (double ground : new double[]{92, 96, 112}) {
                CloudGeometry.valleyFog(1, h, ground, 3.25, .6, 18000, fog);
                assertFalse(fog.active);
                assertEquals(0, fog.density);
                assertEquals(ground, fog.topY);
            }
        }
        CloudGeometry.valleyFog(.9, 96, 64, 1, .1, 18000, fog);
        assertTrue(fog.active && fog.density > .95);
        assertEquals(92, fog.topY);
    }

    @Test void saturatedFlatGroundFollowsTheRegionalBankInBothDirections() {
        for (boolean forming : new boolean[]{true, false}) {
            var a = grid(!forming).frame(0, 847);
            var b = grid(forming).frame(1, 847);
            for (double ground : new double[]{Double.NaN, 92, 96, 112}) {
                for (int tick = 0; tick <= 100; tick++) {
                    double y = (Double.isNaN(ground) ? 96 : ground) + 2;
                    var s = WeatherSampler.sample(a, b, 0, y, 0, ground, tick, null);
                    double density = (forming ? tick : 100 - tick) / 100.;
                    assertEquals(density, s.fogDensity, 1e-6);
                    assertEquals(WeatherSampler.coverIn(density), s.inCloud, 1e-6);
                    assertEquals(1 / WeatherSampler.CLEAR_VISIBILITY + density / 20 + s.inCloud / 10.,
                            1. / s.visibilityBlocks, 1e-8);
                }
            }
        }
    }

    @Test void shallowDenseValleyDoesNotBorrowTheHigherBanksTop() {
        var a = grid(false).frame(0, 847);
        var b = grid(true).frame(1, 847);
        // Local fog tops out at 92. At tick 10 the regional layer extends to 108 at 10%.
        var low = WeatherSampler.sample(a, b, 0, 90, 0, 88, 10, null);
        var high = WeatherSampler.sample(a, b, 0, 94, 0, 88, 10, null);
        assertEquals(1, low.inCloud, 1e-6);
        assertEquals(1, low.fogDensity, 1e-6);
        assertEquals(0, high.inCloud);
        assertEquals(.1, high.fogDensity, 1e-6);
        assertEquals(108, high.fogTopY, 1e-4);
        assertEquals(1 / WeatherSampler.CLEAR_VISIBILITY + .1 / 20, 1. / high.visibilityBlocks, 1e-8);
        assertTrue(high.visibilityBlocks > low.visibilityBlocks);
    }

    @Test void aDenseRegionalBankDoesNotFillTheEntireValleyAboveIt() {
        var f = grid(true).all(H_MEAN_Y, 120).all(RH, .98).frame(0, 847);
        var low = WeatherSampler.sample(f, f, 0, 82, 0, 80, 0, null);
        var high = WeatherSampler.sample(f, f, 0, 107, 0, 80, 0, null);
        var valley = grid(false).all(H_MEAN_Y, 120).all(RH, .98).frame(0, 847);
        var reference = WeatherSampler.sample(valley, valley, 0, 107, 0, 80, 0, null);
        assertEquals(1, low.inCloud);
        assertEquals(116, high.fogTopY, 1e-4);
        assertTrue(reference.fogDensity > 0 && reference.fogDensity < .45);
        assertEquals(reference.fogDensity, high.fogDensity);
        assertEquals(reference.inCloud, high.inCloud);
        assertEquals(reference.visibilityBlocks, high.visibilityBlocks);
    }

    @Test void theFirstSpatialTraceCannotBlanketAWholeColumn() {
        for (var topology : new PlanetConfig.Topology[]{PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            var grid = grid(false);
            grid.topology = topology;
            for (int z = 0; z < 8; z++) for (int x = 4; x < 8; x++) grid.set(x, z, FLAGS, FOG);
            var f = grid.frame(0, 847);
            double previous = 0;
            for (int x = -896; x <= 896; x++) {
                var s = WeatherSampler.sample(f, f, x, 98, 0, 96, 0, null);
                // Max slope of the cubic B-spline step is .75 per cell.
                // coverIn uses quintic smoothstep (max slope 1.875) over .10.
                assertTrue(s.inCloud >= previous);
                assertTrue(s.inCloud - previous <= .75 / 512 * 1.875 / .10 + 1e-6);
                previous = s.inCloud;
            }
            assertEquals(1, previous);
        }
    }
}
