package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WrappedLakeBedTests {
    @Test void realSubmergedJunctionsKeepTheirBedsAcrossBothSeams() {
        var config = new PlanetConfig(8192, 128, 24, .5, 1.2, .35, 63, PlanetConfig.Topology.WRAPPED, true);
        checkWorld(new PlanetModel(1, config));
        checkWorld(new PlanetModel(1, config, s -> {}, true));
    }

    private static void checkWorld(PlanetModel model) {
        var config = model.config;
        // The wrapped inland sea at the north edge and a smaller lake at the west edge.
        checkCrossing(model, -1472, -4096, 71, 0, config.side());
        checkCrossing(model, -4096, -3584, 126, config.side(), 0);
    }

    private static void checkCrossing(PlanetModel model, int x, int z, int level, int shiftX, int shiftZ) {
        int lake = model.lakes.lake(model.grid.cellAt(x, z));
        assertTrue(lake >= 0);
        for (int dx : new int[]{-32, 32}) for (int dz : new int[]{-32, 32}) {
            assertEquals(lake, model.lakes.lake(model.grid.cellAt(x + dx, z + dz)));
        }
        // Cross the half-cell tie where the old bank pass raised a peak on every grid square.
        for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int bx = x + dx, bz = z + dz;
            var sample = model.column(bx, bz);
            assertEquals(level, sample.water());
            assertTrue(sample.top(63) < level);
            assertEquals(lake, model.lakeAt(bx, bz, sample.height()));
            // Bypass the canonical column cache on the opposite copy.
            assertEquals(sample, model.sample(bx + shiftX, bz + shiftZ));
            double[] stages = model.groundStages(model.grid.wrapBlock(bx), model.grid.wrapBlock(bz));
            assertEquals(stages[1], stages[2], "Bank lifted a submerged interior column");
        }
    }
}
