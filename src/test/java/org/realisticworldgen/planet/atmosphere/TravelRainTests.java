package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class TravelRainTests {
    private static WindowCodec.Window packet(SamplerTestFrames.Grid grid, int x, int step, int game, int skip, long source) {
        var f = grid.frame(step + skip / 100, source);
        return WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, x, 16), FarWindow.of(f, x, 16),
                new WindowCodec.Clock(game, game + skip, 1)));
    }

    private static AtmosphereTimeline.Probe at(SamplerTestFrames.Grid g, int x, int ground) {
        return new AtmosphereTimeline.Probe(g.blockX(x), ground + 2, g.blockX(16), ground);
    }

    private static AtmosphereTimeline settled(SamplerTestFrames.Grid grid, int x) {
        var t = new AtmosphereTimeline();
        for (int step = 0; step <= 3; step++) t.offerWindow(0, packet(grid, x, step, 0, 0, 847));
        var p = at(grid, x, 63);
        t.advance(399, p, p);
        return t;
    }

    @Test void overlappingWindowsCannotCarryCorrectionsUphillOrHideMountainSnow() {
        for (var topology : Topology.values()) for (boolean wet : new boolean[]{false, true}) {
            checkTravel(topology, wet, 0, 410);
            checkTravel(topology, wet, 15000, 410);
        }
    }

    @Test void teleportOnTheSameTickAsSleepUsesTheDestination() {
        checkTravel(Topology.BOUNDED, false, 15000, 400);
        checkTravel(Topology.WRAPPED, true, 15000, 400);
    }

    private static void checkTravel(Topology topology, boolean wet, int skip, int move) {
        int start = topology == Topology.WRAPPED ? 30 : 10, end = (start + 5) % 32;
        var before = new SamplerTestFrames.Grid(32, 512);
        var after = new SamplerTestFrames.Grid(32, 512);
        for (var g : new SamplerTestFrames.Grid[]{before, after}) {
            g.topology = topology;
            // The departure column changes while the destination is steady.
            g.set(start, 16, PRECIP, (g == before) != wet ? .014 : 0).set(start, 16, RAIN_FRAC, wet ? 0 : 1);
            g.set(end, 16, H_MEAN_Y, 240).set(end, 16, PRECIP, wet ? .014 : 0).set(end, 16, RAIN_FRAC, 0);
        }
        var t = settled(before, start);
        var origin = at(before, start, 63);
        var eye = at(after, end, 240);
        var feet = new AtmosphereTimeline.Probe(eye.x(), 240, eye.z(), 240);
        if (move > 400) {
            for (int k = 4; k <= 6; k++) t.offerWindow(400, packet(after, start, k, 400, skip, 847));
            for (int g = 400; g < move; g++) t.advance(g, origin, origin);
        }
        long generation = t.generation();
        for (int k = 4; k <= 6; k++) t.offerWindow(move, packet(after, end, k, move, skip, 847));
        for (int game = move; game <= move + 110; game++) {
            var now = t.advance(game, eye, feet);
            var local = t.sampleAt(eye.x(), eye.y(), eye.z(), eye.groundY(), 0, null);
            assertEquals(wet, local.snowIntensity > .15);
            assertEquals(0, local.rainIntensity);
            for (var p : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                assertEquals(local.rainIntensity, p.rain(), 1e-6);
                assertEquals(local.snowIntensity, p.snow(), 1e-6);
                assertEquals(local.snowMmPerTick, p.snowMm(), 1e-8);
            }
            assertEquals(game + skip, now.weatherTick());
            assertEquals(1, now.introRamp());
            assertEquals(generation + 1, now.generation());
        }
    }

    @Test void shortWrappedAndVerticalMovesPreserveTheOutgoingFade() {
        var wet = new SamplerTestFrames.Grid(32, 512).all(PRECIP, .014);
        var dry = new SamplerTestFrames.Grid(32, 512);
        wet.topology = dry.topology = Topology.WRAPPED;
        for (int end : new int[]{31, 0, 3}) {
            var t = settled(wet, 31);
            long generation = t.generation();
            for (int k = 4; k <= 6; k++) t.offerWindow(400, packet(dry, 31, k, 400, 0, 847));
            var p = at(dry, end, 240);
            assertTrue(t.advance(400, p, p).camera().rain() > .5);
            assertEquals(generation, t.generation());
        }
    }

    @Test void sourceChangesAndExplicitWorldResetsDropThePriorView() {
        var wet = new SamplerTestFrames.Grid(32, 512).all(PRECIP, .014);
        var dry = new SamplerTestFrames.Grid(32, 512);
        for (boolean reset : new boolean[]{true, false}) {
            var t = settled(wet, 10);
            if (reset) t.forget();
            long source = reset ? 847 : 848;
            t.offerWindow(0, packet(dry, 15, 0, 0, 0, source));
            var p = at(dry, 15, 240);
            var now = t.advance(0, p, p);
            assertEquals(source, now.sourceId());
            assertEquals(0, now.introRamp());
            assertEquals(0, t.advance(250, p, p).camera().rain());
        }
    }
}
