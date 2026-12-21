package org.realisticworldgen.planet.atmosphere;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

/** Follow a naturally generated front across two adjacent inland transects on the Small preset. */
class FrontTransectTests {
    private static final int FIRST = 232, LAST = 328;
    private static final int WEST = 44, EAST = 45, NORTH = 80, SOUTH = 127;
    private enum Phase { DRY, RAIN, GLAZE, SLEET, SNOW }

    // Same dominant phase and visibility cutoff as the block adapter. Ice pellets
    // are part of the solid budget. Freezing rain is a share of the liquid.
    private static Phase phase(WeatherSample sample) {
        if (Math.max(sample.rainIntensity, sample.snowIntensity) <= .05) return Phase.DRY;
        if (sample.rainIntensity >= sample.snowIntensity)
            return sample.freezingRain >= .5 ? Phase.GLAZE : Phase.RAIN;
        return sample.sleet >= .5 * sample.snowIntensity ? Phase.SLEET : Phase.SNOW;
    }

    private static WeatherFrame decode(WeatherFrame full) {
        var near = WeatherFrame.packetWindow(full, 5, 13);
        var far = FarWindow.of(full, 5, 13);
        var clock = new WindowCodec.Clock(full.tick(), full.tick(), 1);
        return WindowCodec.decode(WindowCodec.encode(near, far, clock), full.motionScale()).near();
    }

    // Reconstruct the ledger's two temperatures independently of the wire
    // codes. All four donors on these transects are inside the bounded grid.
    private static Phase deposited(AtmosState state, AtmosStatics terrain, int x, int z, double height) {
        var grid = terrain.grid();
        double gx = (x + .5) / grid.modelPerAtmos() - .5;
        double gz = (z + .5) / grid.modelPerAtmos() - .5;
        double upper = 0, ground = 0;
        for (int j = (int) gz; j <= (int) gz + 1; j++) {
            for (int i = (int) gx; i <= (int) gx + 1; i++) {
                double w = (1 - Math.abs(i - gx)) * (1 - Math.abs(j - gz));
                int cell = grid.index(0, i, j);
                upper += w * state.ta[cell];
                ground += w * AtmosColumn.columnTemperature(state.ts[cell], terrain.surfaceY(cell), height);
            }
        }
        if (AtmosColumn.freezing(upper, ground)) return Phase.GLAZE;
        if (AtmosColumn.sleet(upper, ground)) return Phase.SLEET;
        return AtmosColumn.rainFraction(ground) >= .5 ? Phase.RAIN : Phase.SNOW;
    }

    @Test void aMovingFrontKeepsItsPrecipitationTypesThroughPacketInterpolation() {
        long seed = 847;
        var model = new PlanetModel(seed, PlanetConfig.Size.SMALL.config());
        var surface = WeatherSampler.surfaceOf(model);
        var engine = RegionalAtmosphere.of(model, seed, 1);
        var terrain = engine.statics();
        var grid = terrain.grid();
        var state = engine.climatology(0, 0);
        WeatherFrame previous = null, previousPacket = null;
        int[] matches = new int[Phase.values().length];
        int[] previousKinds = new int[model.grid.count];
        int changes = 0, crossings = 0;
        var local = new WeatherSample();
        var remote = new WeatherSample();
        for (int step = 1; step <= LAST; step++) {
            var result = engine.step(state, new StepInput(state.step, 100, state.step * 100, List.of(), true, .33));
            assertFalse(result.rejected(), engine::lastRejection);
            state = result.next();
            if (step < FIRST) continue;
            var d = result.diag();
            var full = FrameQuantizer.build(state, d, grid, seed, Year.phase(step * 100L), step % 240 / 240f, 0);
            var packet = decode(full);
            if (previous != null) {
                // Require a real frontal band with both an active core and an outside edge.
                if (d.frontal[grid.index(0, 5, 13)] > .65 && d.frontal[grid.index(0, 5, 10)] < .2) crossings++;
                var water = result.precip();
                for (int j = 0; j < water.wetCells(); j++) {
                    int m = water.cells()[j], x = model.grid.x(m), z = model.grid.z(m);
                    if (x < WEST || x > EAST || z < NORTH || z > SOUTH) continue;
                    if (water.liquid()[j] + water.solid()[j] < .002) continue;
                    var pos = model.grid.block(0, x, z);
                    double y = model.height(m);
                    assertTrue(y > model.config.seaLevel());
                    Phase expected = deposited(state, terrain, x, z, y);
                    assertEquals(expected == Phase.SNOW || expected == Phase.SLEET, water.solid()[j] > water.liquid()[j]);
                    for (int dt = 10; dt <= 100; dt += 10) {
                        long tick = previous.tick() + dt;
                        WeatherSampler.sample(previous, full, pos[0], y + 1, pos[1], y, tick, surface, local);
                        WeatherSampler.sample(previousPacket, packet, pos[0], y + 1, pos[1], y, tick, surface, remote);
                        assertEquals(local.rainMmPerTick, remote.rainMmPerTick, 1e-8);
                        assertEquals(local.snowMmPerTick, remote.snowMmPerTick, 1e-8);
                        assertEquals(local.freezingRain, remote.freezingRain, 1e-6);
                        assertEquals(local.sleet, remote.sleet, 1e-6);
                        assertTrue(remote.sleet >= 0 && remote.sleet <= remote.snowIntensity);
                        assertTrue(remote.freezingRain >= 0 && remote.freezingRain <= 1);
                        Phase seen = phase(remote);
                        assertEquals(phase(local), seen);
                        if (dt != 100 || seen == Phase.DRY) continue;
                        if (previousKinds[m] != 0 && previousKinds[m] != seen.ordinal()) changes++;
                        previousKinds[m] = seen.ordinal();
                        if (expected == seen) matches[seen.ordinal()]++;
                    }
                }
            }
            previous = full;
            previousPacket = packet;
        }
        assertTrue(crossings > 0 && changes > 0);
        // The packet quantizes Ta. Exercise each correct classification across
        // many readings without pinning the exact location of the snowline.
        for (Phase kind : Phase.values()) if (kind != Phase.DRY)
            assertTrue(matches[kind.ordinal()] >= 10, () -> "No sustained " + kind + " across the front");
    }
}
