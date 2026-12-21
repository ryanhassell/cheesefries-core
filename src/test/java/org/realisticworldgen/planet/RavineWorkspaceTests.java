package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RavineWorkspaceTests {
    // Minimal synthetic drainage fields keep this independent of planet generation.
    private static RegionalTerrain terrain(PlanetConfig.Topology topology, long seed) throws Exception {
        var config = new PlanetConfig(16384, 32, 12, .7, 1, .45, 63, topology, true);
        var grid = new PlanetGrid(config);
        var plates = new PlateSystem(seed, config);
        float[] fold = new float[grid.count];
        Arrays.fill(fold, .55f);
        var ranges = new Orogens(seed, grid, new float[grid.count], new float[grid.count]);
        var terrain = new RegionalTerrain(seed, grid, plates, new short[grid.count], fold, ranges);
        var rng = new Random(seed);
        for (String name : new String[]{"macroField", "macroSmooth", "catchment", "humid", "badland", "permeable"}) {
            float[] values = new float[grid.count];
            for (int i = 0; i < values.length; i++) {
                values[i] = switch (name) {
                    case "macroField", "macroSmooth" -> 70 + rng.nextFloat() * 100;
                    case "catchment" -> 4 + rng.nextFloat() * 3;
                    default -> rng.nextFloat();
                };
            }
            var field = RegionalTerrain.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(terrain, values);
        }
        return terrain;
    }

    private static ThreadLocal<?> workspace() throws Exception {
        var field = RegionalTerrain.class.getDeclaredField("RAVINE_WORK");
        field.setAccessible(true);
        return (ThreadLocal<?>) field.get(null);
    }

    private static long[] sample(RegionalTerrain terrain, int index, int face) {
        double u = index % 3 == 0 ? -1 : .71, v = index % 5 == 0 ? 1 : -.29;
        double height = index % 2 == 0 ? 65 : 189, channel = index % 7 == 0 ? 1 : .01;
        double[] terms = terrain.diagnosticTerms(face, u, v, height, 70, .4, channel);
        long[] bits = new long[terms.length + 1];
        for (int i = 0; i < terms.length; i++) {
            assertTrue(Double.isFinite(terms[i]));
            bits[i] = Double.doubleToRawLongBits(terms[i]);
        }
        bits[terms.length] = Double.doubleToRawLongBits(terrain.displacement(face, u, v, height, 70, .4, channel));
        return bits;
    }

    @Test void interleavedTopologiesAndSkippedOctavesMatchFreshStorage() throws Exception {
        var local = workspace();
        var models = new RegionalTerrain[]{terrain(PlanetConfig.Topology.BOUNDED, 847),
                terrain(PlanetConfig.Topology.WRAPPED, -8017371772679740918L), terrain(PlanetConfig.Topology.CUBE, 99)};
        try {
            long[][] reference = new long[126][];
            boolean carved = false;
            for (int i = 0; i < reference.length; i++) {
                local.remove();
                reference[i] = sample(models[i % 3], i / 3, i % 3 == 2 ? i / 3 % 6 : 0);
                carved |= Double.longBitsToDouble(reference[i][2]) > 0;
            }
            assertTrue(carved);
            for (int i = reference.length - 1; i >= 0; i--)
                assertArrayEquals(reference[i], sample(models[i % 3], i / 3, i % 3 == 2 ? i / 3 % 6 : 0));
        } finally {
            local.remove();
        }
    }

    @Test void nestedSampleDoesNotOverwriteAnActiveColumn() throws Exception {
        var terrain = terrain(PlanetConfig.Topology.BOUNDED, 847);
        var local = workspace();
        try {
            long[] reference = sample(terrain, 1, 0);
            var active = local.get();
            var busy = active.getClass().getDeclaredField("busy");
            busy.setAccessible(true);
            assertFalse(busy.getBoolean(active));
            busy.setBoolean(active, true);
            for (var field : active.getClass().getDeclaredFields())
                if (field.getType() == double[].class) Arrays.fill((double[])field.get(active), Double.NaN);
            assertArrayEquals(reference, sample(terrain, 1, 0));
            assertTrue(busy.getBoolean(active));
            for (var field : active.getClass().getDeclaredFields())
                if (field.getType() == double[].class)
                    for (double value : (double[])field.get(active)) assertTrue(Double.isNaN(value));
            busy.setBoolean(active, false);
            assertArrayEquals(reference, sample(terrain, 1, 0));
        } finally {
            local.remove();
        }
    }
}
