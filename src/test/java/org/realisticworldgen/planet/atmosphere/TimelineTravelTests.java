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
    void repeatedClearWindowsCannotRestartOrTruncateThePreviousRainFade() {
        var wet = new SamplerTestFrames.Grid(64, 512).all(PRECIP, .01).all(CLOUD_LOW, .9);
        var dry = new SamplerTestFrames.Grid(64, 512);
        var p = at(wet, 32);
        var once = settled(wet, 32);
        var repeated = settled(wet, 32);
        var rolling = settled(wet, 32);
        for (var t : new AtmosphereTimeline[]{once, repeated, rolling}) {
            t.offerWindow(251, packet(dry, 32, 2, 251));
            t.offerWindow(251, packet(dry, 32, 3, 251));
        }
        for (int g = 251; g <= 650; g++) {
            if (g % 20 == 0) {
                repeated.offerWindow(g, packet(dry, 32, 2, g));
                repeated.offerWindow(g, packet(dry, 32, 3, g));
            }
            if (g % 100 == 0) rolling.offerWindow(g, packet(dry, 32, g / 100 + 1, g));
            once.advance(g, p, p);
            var expected = once.sampleAt(p.x(), 65, p.z(), 63, 0, null);
            for (var t : new AtmosphereTimeline[]{repeated, rolling}) {
                t.advance(g, p, p);
                var actual = t.sampleAt(p.x(), 65, p.z(), 63, 0, null);
                assertEquals(expected.rainIntensity, actual.rainIntensity, 1e-6, "rain tick " + g);
                assertEquals(expected.cloudLow, actual.cloudLow, 1e-6, "cloud tick " + g);
            }
        }
    }

    @Test
    void aResendStillAdvancesPacketOrderingAndMovingWeatherKeepsItsCorrection() {
        var grid = new SamplerTestFrames.Grid(64, 512).all(WIND_Z, 15);
        grid.set(32, 32, CLOUD_LOW, .8);
        var t = settled(grid, 32);
        var probe = at(grid, 32);
        var copy = packet(grid, 32, 2, 251);
        t.offerWindow(251, copy);
        assertEquals(0, t.fadeLength());
        var different = new SamplerTestFrames.Grid(64, 512).all(PRECIP, .01);
        t.offerWindow(251, packet(different, 32, 2, 10));
        assertSame(copy.near(), t.advance(251, probe, probe).frameA());

        // Although the next two grids are identical, their wind carries the
        // isolated cloud between cells. A new time bracket can change its read.
        for (int g = 252; g <= 325; g++) t.advance(g, probe, probe);
        t.offerWindow(326, packet(grid, 32, 4, 326));
        assertTrue(t.fadeLength() > 0);
        var tower = new SamplerTestFrames.Grid(64, 512)
                .cell(SamplerTestFrames.storm(42, 0, 0, 1, 1), .01);
        assertFalse(tower.frame(2, 847).stationary());
    }

    @Test
    void pointSurfaceKeepsItsWindAndSkinAcrossTheSeamInEitherPacketOrder() {
        var grid = new SamplerTestFrames.Grid(64, 512).all(WIND_X, 10);
        grid.topology = PlanetConfig.Topology.WRAPPED;
        var point = WindowCodec.decodePoint(WindowCodec.encodePoint(new WindowCodec.Point(847, 0, 0,
                new WindowCodec.Clock(0, 0, 1), true, .35f, .1f, .9f, .05f, false, 0, 0, 0, 16368, 256)));
        var reference = new AtmosphereTimeline();
        var early = new AtmosphereTimeline();
        early.offerPoint(0, point);
        var window = packet(grid, 63, 0, 0);
        reference.offerWindow(0, window);
        reference.offerPoint(0, point);
        early.offerWindow(0, window);
        var p = at(grid, 63);
        reference.advance(250, p, p);
        early.advance(250, p, p);
        for (int offset : new int[]{0, 32, 128, 192, 256, 512}) {
            int x = 16368 + offset;
            var local = reference.sampleAt(x, 65, 256, 63, 0, null);
            for (var timeline : new AtmosphereTimeline[]{reference, early}) {
                var copy = timeline.sampleAt(x - 32768, 65, 256, 63, 0, null);
                assertEquals(local.windX, copy.windX);
                assertEquals(local.surfaceC, copy.surfaceC);
                assertEquals(local.surfaceC, timeline.sampleAt(x, 65, 256, 63, 0, null).surfaceC);
            }
        }
        assertTrue(reference.sampleAt(16368, 65, 256, 63, 0, null).windX < 4);
        assertTrue(reference.sampleAt(16880, 65, 256, 63, 0, null).windX > 9);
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
