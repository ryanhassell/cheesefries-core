package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class TimelineTravelTests {
    private static WindowCodec.Window packet(SamplerTestFrames.Grid grid, int x, int step, int game) {
        var f = grid.frame(step, 847);
        var near = WeatherFrame.packetWindow(f, x, 32);
        return WindowCodec.decode(WindowCodec.encode(near, FarWindow.of(f, x, 32), new WindowCodec.Clock(game, game, 1)));
    }

    private static AtmosphereTimeline.Probe at(SamplerTestFrames.Grid grid, int x) {
        return new AtmosphereTimeline.Probe(grid.blockX(x), 65, grid.blockX(32), 63);
    }

    private static AtmosphereTimeline settled(SamplerTestFrames.Grid grid, int x) {
        var t = new AtmosphereTimeline();
        for (int i = 0; i <= 3; i++) t.offerWindow(0, packet(grid, x, i, 0));
        var p = at(grid, x);
        for (int g = 0; g <= 250; g++) t.advance(g, p, p);
        return t;
    }

    @Test
    void distantReplacementUsesOnlyDestinationRainAndRejectsAnOlderForeignWindow() {
        var grid = new SamplerTestFrames.Grid(64, 512);
        for (int z = 0; z < 64; z++) for (int x = 0; x < 32; x++) {
            grid.set(x, z, PRECIP, .01).set(x, z, CLOUD_LOW, .9);
        }
        for (int start : new int[]{10, 50}) {
            int end = 60 - start;
            var t = settled(grid, start);
            var dest = at(grid, end);
            assertEquals(start == 10, t.now().camera().rain() > .05);
            long generation = t.generation();
            t.offerWindow(251, packet(grid, end, 3, 251));
            // A delayed packet can have a newer weather step but still be from the old position.
            t.offerWindow(252, packet(grid, start, 4, 2));
            for (int g = 252; g <= 551; g++) {
                var now = t.advance(g, dest, dest);
                var fields = t.sampleAt(dest.x(), dest.y(), dest.z(), dest.groundY(), 0, null);
                assertEquals(end == 10, now.camera().rain() > .05);
                assertEquals(end == 10, now.feet().rain() > .05);
                assertEquals(end == 10, fields.rainIntensity > .05);
                assertEquals(end == 10, fields.cloudLow > .05);
                assertEquals(g, now.weatherTick());
                assertEquals(1, now.introRamp());
                assertEquals(generation + 1, t.generation());
            }
        }
    }

    @Test
    void nearbyAndAdjacentWrappedWindowsStillFadeNormally() {
        for (boolean wrapped : new boolean[]{false, true}) {
            var wet = new SamplerTestFrames.Grid(64, 512).all(PRECIP, .01);
            var dry = new SamplerTestFrames.Grid(64, 512);
            int start = wrapped ? 63 : 10, end = wrapped ? 0 : 11;
            if (wrapped) wet.topology = dry.topology = PlanetConfig.Topology.WRAPPED;
            var t = settled(wet, start);
            var dest = at(wet, end);
            long generation = t.generation();
            t.offerWindow(251, packet(dry, end, 2, 251));
            t.offerWindow(251, packet(dry, end, 3, 251));
            assertTrue(t.advance(251, dest, dest).camera().rain() > .05);
            for (int g = 252; g < 551; g++) t.advance(g, dest, dest);
            assertTrue(t.now().camera().rain() < .05);
            assertEquals(generation, t.generation());
        }
    }
}
