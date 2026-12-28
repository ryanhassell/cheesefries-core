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
}
