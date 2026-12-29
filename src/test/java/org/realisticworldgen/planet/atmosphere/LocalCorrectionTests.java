package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;

class LocalCorrectionTests {
    private static final int ROW = 16;

    // A late change only at origin. The destination two cells away keeps the same weather
    // in both brackets and remains in the same packet. Uniform is the real fade control.
    static WeatherFrame frame(int step, Topology topology, boolean wetDestination, boolean snow, boolean uniform) {
        int start = topology == Topology.WRAPPED ? 31 : 14;
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, topology);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < grid.count(); i++) {
            state.ts[i] = snow ? -8 : 15;
            state.ta[i] = snow ? -14 : 3;
            d.tDay[i] = snow ? -6 : 15;
            d.rh[i] = .8f;
            d.hMeanY[i] = 63;
            d.lcl[i] = 70;
            d.rainFrac[i] = snow ? 0 : 1;
            if ((uniform || i == grid.index(0, start, ROW)) && (step < 4) != wetDestination) {
                d.precip[i] = .026f;
                d.cloudLow[i] = .7f;
            }
            if (!uniform && wetDestination && i == grid.index(0, (start + 2) % 32, ROW)) {
                d.precip[i] = .0075f;
                d.cloudLow[i] = .8f;
            }
        }
        return FrameQuantizer.build(state, d, grid, 847, .375f, .25f, 0);
    }

    static void send(AtmosphereTimeline t, WeatherFrame f, int game) {
        int x = f.topology() == Topology.WRAPPED ? 31 : 14;
        var bytes = WindowCodec.encode(WeatherFrame.packetWindow(f, x, ROW), FarWindow.of(f, x, ROW),
                new WindowCodec.Clock(game, game, 1));
        assertTrue(t.tryOfferWindow(game, WindowCodec.decode(bytes)));
    }

    @Test void aLateLocalShowerCannotMaskSteadySnowOrRainAtTheDestination() {
        travel(true);
    }

    @Test void aRetreatingShowerCannotTravelOntoDryGround() {
        travel(false);
    }

    private static void travel(boolean wet, boolean snow, Topology topology, boolean uniform) {
        var t = new AtmosphereTimeline();
        for (int i = 0; i <= 3; i++) send(t, frame(i, topology, wet, snow, uniform), 0);
        boolean wrapped = topology == Topology.WRAPPED;
        var home = new AtmosphereTimeline.Probe(wrapped ? 7936 : -768, 64.62, 256, 63);
        var away = new AtmosphereTimeline.Probe(wrapped ? -7424 : 256, 64.62, 256, 63);
        var feet = new AtmosphereTimeline.Probe(away.x(), 63, 256, 63);
        long generation = t.advance(399, home, home).generation();
        send(t, frame(4, topology, wet, snow, uniform), 400);
        for (int i = 400; i < 410; i++) t.advance(i, home, home);
        send(t, frame(5, topology, wet, snow, uniform), 410);
        for (int tick = 410; tick <= 450; tick++) {
            var now = t.advance(tick, away, feet);
            assertEquals(tick, now.weatherTick());
            assertEquals(generation, now.generation());
            assertFalse(now.holding());
            assertEquals(0, now.jumpBlend());
            var local = t.sampleAt(away.x(), away.y(), away.z(), 63, 0, null);
            for (var player : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                if (uniform) {
                    assertTrue(player.rain() > .15, "a real outgoing band still fades at both sites");
                    continue;
                }
                assertEquals(wet, local.rainIntensity + local.snowIntensity > .15);
                assertEquals(local.rainIntensity, player.rain(), 1e-6);
                assertEquals(local.snowIntensity, player.snow(), 1e-6);
                assertEquals(local.rainMmPerTick, player.rainMm(), 1e-8);
                assertEquals(local.snowMmPerTick, player.snowMm(), 1e-8);
                assertEquals(local.cloudLow, player.cloudLow(), 1e-6);
            }
        }
    }

    private static void travel(boolean wet) {
        for (Topology topology : Topology.values()) {
            travel(wet, true, topology, false);
            travel(wet, false, topology, false);
        }
    }

    @Test void theSameChangeAtBothLocationsStillFades() {
        for (Topology topology : Topology.values()) travel(false, false, topology, true);
    }

    // The client initially uses the cell mean if no local heightmap is available.
    // A late temperature correction flips phase there, but neither bracket flips
    // phase up on the ridge or down on the valley floor.
    private static WeatherFrame front(int step, int mean, boolean warming) {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < grid.count(); i++) {
            state.ts[i] = (step >= 4) == warming ? 3 : -3;
            state.ta[i] = -12;
            d.tDay[i] = state.ts[i];
            d.rh[i] = .8f;
            d.hMeanY[i] = mean;
            d.lcl[i] = 170;
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(state.ta[i], state.ts[i]);
            d.precip[i] = .026f;
            d.cloudLow[i] = .7f;
        }
        return FrameQuantizer.build(state, d, grid, 847, .375f, .25f, 0);
    }

    @Test void loadingTheRidgeDoesNotShowValleyRain() {
        for (boolean warming : new boolean[]{false, true}) checkHeight(63, 145, warming, true);
    }

    @Test void movingToTheValleyDoesNotShowMountainSnow() {
        for (boolean warming : new boolean[]{true, false}) checkHeight(150, 64, warming, false);
    }

    private static void checkHeight(int mean, int height, boolean warming, boolean load) {
        var t = new AtmosphereTimeline();
        for (int step = 0; step < 4; step++) send(t, front(step, mean, warming), 0);
        var home = new AtmosphereTimeline.Probe(-768, height + 1.62, 256, load ? Double.NaN : mean);
        var away = new AtmosphereTimeline.Probe(load ? -768 : -668, height + 1.62, 256, height);
        long generation = t.advance(399, home, home).generation();
        send(t, front(4, mean, warming), 400);
        for (int tick = 400; tick < 410; tick++) t.advance(tick, home, home);
        send(t, front(5, mean, warming), 410);
        // A nearby probe still sees the original phase transition. Moving it
        // one block vertically does not make that correction disposable.
        var near = new AtmosphereTimeline.Probe(-768, mean + 2, 256, mean + 1);
        var split = t.advance(410, away, near);
        assertTrue((warming ? split.feet().snow() : split.feet().rain()) > .5);
        for (int tick = 411; tick <= 430; tick++) {
            var now = t.advance(tick, away, away);
            assertEquals(generation, now.generation());
            assertEquals(tick, now.weatherTick());
            assertFalse(now.holding());
            var local = t.sampleAt(away.x(), away.y(), away.z(), height, 0, null);
            assertEquals(0, height > mean ? local.rainIntensity : local.snowIntensity);
            assertTrue((height > mean ? local.snowIntensity : local.rainIntensity) > .75);
            for (var p : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                assertEquals(local.rainIntensity, p.rain(), 1e-6);
                assertEquals(local.snowIntensity, p.snow(), 1e-6);
                assertEquals(local.rainMmPerTick, p.rainMm(), 1e-8);
                assertEquals(local.snowMmPerTick, p.snowMm(), 1e-8);
            }
        }
    }

    // A late update changes the phase at departure. The packet still covers both sites.
    private static WeatherFrame pelletFront(int step, boolean ridge, boolean incoming, boolean uniform) {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < grid.count(); i++) {
            boolean changed = step >= 4 || (!ridge && !uniform && i % grid.n() >= 16);
            state.ts[i] = ridge ? (changed ? -5 : -4) : -6;
            state.ta[i] = ridge || changed == incoming ? -10 : -13;
            d.freezing[i] = AtmosColumn.freezing(state.ta[i], state.ts[i]);
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(state.ta[i], state.ts[i]);
            d.tDay[i] = 2;
            d.rh[i] = .8f;
            d.hMeanY[i] = 80;
            d.lcl[i] = 210;
            d.precip[i] = .026f;
            d.cloudLow[i] = .7f;
        }
        return FrameQuantizer.build(state, d, grid, 847, .375f, .25f, 0);
    }

    @Test void loadingTheRidgeDoesNotTurnPelletsIntoFlakes() {
        checkPellets(true, true, false);
    }

    @Test void pelletsDoNotFollowThePlayerBetweenSolidColumns() {
        for (boolean incoming : new boolean[]{true, false}) checkPellets(false, incoming, false);
    }

    @Test void aGenuinePelletTransitionAtBothSitesStillFades() {
        for (boolean incoming : new boolean[]{true, false}) checkPellets(false, incoming, true);
    }

    private static void checkPellets(boolean ridge, boolean incoming, boolean uniform) {
        var t = new AtmosphereTimeline();
        var home = new AtmosphereTimeline.Probe(-768, ridge ? 146.62 : 81.62, 256, ridge ? Double.NaN : 80);
        var away = new AtmosphereTimeline.Probe(ridge ? -768 : 768, home.y(), 256, ridge ? 145 : 80);
        var feet = new AtmosphereTimeline.Probe(away.x(), away.groundY(), 256, away.groundY());
        for (int i = 0; i < 4; i++) send(t, pelletFront(i, ridge, incoming, uniform), 0);
        long generation = t.advance(399, home, home).generation();
        send(t, pelletFront(4, ridge, incoming, uniform), 400);
        for (int tick = 400; tick < 410; tick++) t.advance(tick, home, home);
        send(t, pelletFront(5, ridge, incoming, uniform), 410);
        for (int tick = 410; tick <= 430; tick++) {
            var now = t.advance(tick, away, feet);
            assertEquals(generation, now.generation());
            assertFalse(now.holding());
            var local = t.sampleAt(away.x(), away.y(), away.z(), away.groundY(), 0, null);
            assertTrue(local.snowIntensity > .75);
            for (var p : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                assertEquals(0, p.rain());
                assertEquals(local.snowIntensity, p.snow(), 1e-6);
                if (uniform) {
                    assertTrue(incoming ? p.sleet() < .15 : p.sleet() > .6);
                } else {
                    assertEquals(incoming ? local.snowIntensity : 0, local.sleet, 1e-6);
                    assertEquals(local.sleet, p.sleet(), 1e-6);
                }
            }
        }
    }
}
