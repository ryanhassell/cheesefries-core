package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.realisticworldgen.planet.atmosphere.CloudGeometry.P0;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field;

class MidDeckContinuityTests {
    private static CloudGeometry.Layers layers(double rate, double lcl, double tDay) {
        var out = new CloudGeometry.Layers();
        CloudGeometry.layers(63, lcl, CloudGeometry.lclEffective(lcl, rate), 1, 0.4, 0,
                1, 1, 1, 1, rate, tDay, 0, 1, 63, false, out);
        return out;
    }

    @Test
    void lightAndSteadyRainRetainTheirDecksAndTheTransitionJoinsContinuously() {
        var light = layers(0.1 * P0, 0, 20);
        var steady = layers(0.3 * P0, 0, 20);
        double datum = 63 + CloudGeometry.CLOUD_LIFT;
        assertFalse(light.midNimbo);
        assertTrue(steady.midNimbo);
        assertEquals(datum + 0.55 * CloudGeometry.Z_UPPER, light.midBaseY);
        assertEquals(light.midBaseY + 20 + 60 * (1 - StrictMath.exp(-1)), light.midTopY);
        assertEquals(datum, steady.midBaseY);
        assertEquals(datum + 1.1 * CloudGeometry.Z_UPPER + 40 * (1 - StrictMath.exp(-1)), steady.midTopY);
        for (double rate : new double[] {0.1 * P0, 0.2 * P0, 0.3 * P0}) {
            var before = layers(rate - 1e-12, 0, 20);
            var after = layers(rate + 1e-12, 0, 20);
            assertEquals(before.midBaseY, after.midBaseY, 1e-6);
            assertEquals(before.midTopY, after.midTopY, 1e-6);
        }
    }

    @Test
    void decksStayOrderedEvenWhenTheColdColumnHitsItsLid() {
        boolean capped = false;
        for (double lcl : new double[] {0, 60, 160, 400}) {
            for (int i = 0; i <= 40; i++) {
                var deck = layers(i * P0 / 100, lcl, -10);
                capped |= deck.capped > 0;
                assertEquals(0, deck.guarded);
                assertTrue(deck.midBaseY >= deck.stratusBaseY - 1e-9);
                assertTrue(deck.midTopY >= Math.max(deck.stratusTopY, deck.cumulusTopY) - 1e-9);
                assertTrue(deck.midTopY > deck.midBaseY);
                if (deck.capped == 0) assertTrue(deck.midTopY - deck.midBaseY >= 20 - 1e-9);
                assertTrue(deck.highBaseY >= deck.midTopY);
                assertTrue(deck.highTopY <= deck.lidY);
            }
        }
        assertTrue(capped);
    }

    @Test
    void aOneBlockWalkAcrossARainFrontIsSmoothEvenAcrossTheWrapSeam() {
        for (var topology : new PlanetConfig.Topology[] {PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            boolean wrapped = topology == PlanetConfig.Topology.WRAPPED;
            var grid = new SamplerTestFrames.Grid(32, 512)
                    .all(Field.CLOUD_MID, 1).all(Field.CLOUD_WATER, 1).all(Field.LCL, 0);
            grid.topology = topology;
            int start = wrapped ? 0 : grid.n / 2;
            for (int z = 0; z < grid.n; z++) {
                for (int x = start; x < start + grid.n / 2; x++) {
                    grid.set(x, z, Field.PRECIP, 0.4 * P0);
                }
            }
            WeatherFrame frame = grid.frame(1, 847);
            WeatherFrame window = WeatherFrame.packetWindow(frame, start, grid.n / 2);
            double halfSide = grid.n * grid.cellWidth / 2;
            WeatherSample full = new WeatherSample(), near = new WeatherSample();
            double lastBase = 0, lastTop = 0;
            for (int dx = -1024; dx <= 1024; dx++) {
                double x = wrapped ? dx + (dx < 0 ? halfSide : -halfSide) : dx;
                WeatherSampler.sample(frame, null, x, 180, 0, 63, frame.tick(), full);
                WeatherSampler.sample(window, null, x, 180, 0, 63, frame.tick(), near);
                assertEquals(full.midBaseY, near.midBaseY);
                assertEquals(full.midTopY, near.midTopY);
                if (dx == -1024) {
                    assertTrue(full.midBaseY > 220);
                } else {
                    assertTrue(Math.abs(full.midBaseY - lastBase) < 1, "base at " + x);
                    assertTrue(Math.abs(full.midTopY - lastTop) < 1, "top at " + x);
                }
                lastBase = full.midBaseY;
                lastTop = full.midTopY;
            }
            assertEquals(123, lastBase, 1e-4);
        }
    }
}
