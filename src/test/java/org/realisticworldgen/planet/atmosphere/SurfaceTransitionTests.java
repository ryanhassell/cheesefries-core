package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceTransitionTests {
    @Test void coastalSkinInputsMeetBetweenDryLandAndWater() {
        var model = AtmosTestPlanets.bounded();
        var g = model.grid;
        var surface = WeatherSampler.surfaceOf(model);
        var frame = new SamplerTestFrames.Grid(16, 512).frame(0, 847);
        int crossings = 0;
        for (int i = 0; i < g.count; i++) {
            if (g.x(i) == g.n - 1) continue;
            int sea = model.config.seaLevel();
            if ((model.height(i) > sea) == (model.height(i + 1) > sea)) continue;
            var p = g.block(0, g.x(i) + .5, g.z(i));
            double x = p[0], z = p[1];
            checkCenter(model, surface, i);
            checkCenter(model, surface, i + 1);
            assertEquals((model.moisture(i) + model.moisture(i + 1)) * .5, surface.groundMoisture(x, z), 1e-6);
            assertEquals((AtmosphereInputs.nearbyWater(model, i) + AtmosphereInputs.nearbyWater(model, i + 1)) * .5,
                    surface.nearbyWater(x, z), 1e-10);
            assertEquals((AtmosphereInputs.skyView(model, i) + AtmosphereInputs.skyView(model, i + 1)) * .5,
                    surface.skyView(x, z), 1e-10);
            var a = WeatherSampler.sample(frame, frame, x - .0001, 64, z, 63, 0, surface, null);
            var b = WeatherSampler.sample(frame, frame, x + .0001, 64, z, 63, 0, surface, null);
            assertEquals(a.surfaceC, b.surfaceC, .001);
            assertEquals(0, a.rainIntensity);
            assertEquals(0, b.rainIntensity);
            crossings++;
        }
        assertTrue(crossings > 0);
    }

    @Test void skinInputsMeetAcrossTheWrappedSeam() {
        var model = AtmosTestPlanets.wrapped();
        var surface = WeatherSampler.surfaceOf(model);
        double half = model.config.side() * .5;
        for (int z = -3000; z <= 3000; z += 100) {
            double left = -half + .0001, right = half - .0001;
            assertEquals(surface.groundMoisture(left, z), surface.groundMoisture(right, z), 1e-5);
            assertEquals(surface.nearbyWater(left, z), surface.nearbyWater(right, z), 1e-5);
            assertEquals(surface.skyView(left, z), surface.skyView(right, z), 1e-5);
        }
    }

    @Test void aWrappedPatchKeepsLocalWeightsWhenQueriedFromDifferentWorldCopies() {
        var m = AtmosTestPlanets.wrapped();
        var surface = WeatherSampler.surfaceOf(m);
        int side = m.config.side(), half = side / 2;
        for (double x : new double[]{-half - .125, -half + .25, 580.125, half - .375}) {
            for (double z : new double[]{-half - .375, -half + .25, half - .125}) {
                double water = surface.nearbyWater(x, z);
                double sky = surface.skyView(x, z);
                for (int k : new int[]{1, -1, 2}) {
                    assertEquals(water, surface.nearbyWater(x + k * side, z - k * side));
                    assertEquals(sky, surface.skyView(x + k * side, z - k * side));
                }
            }
        }
    }

    private static void checkCenter(PlanetModel m, WeatherSampler.Surface s, int cell) {
        double[] p = m.grid.block(0, m.grid.x(cell), m.grid.z(cell));
        assertEquals(m.moisture(cell), s.groundMoisture(p[0], p[1]), 1e-6);
        assertEquals(AtmosphereInputs.nearbyWater(m, cell), s.nearbyWater(p[0], p[1]), 1e-10);
        assertEquals(AtmosphereInputs.skyView(m, cell), s.skyView(p[0], p[1]), 1e-10);
    }
}
