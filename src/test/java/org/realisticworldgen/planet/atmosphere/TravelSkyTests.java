package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;

class TravelSkyTests {
    // A delayed change at the departure cell affects cloud and fog but no precipitation.
    private static WeatherFrame frame(int step, Topology topology, boolean arrive, boolean uniform) {
        int start = topology == Topology.WRAPPED ? 31 : 14;
        var g = new AtmosGrid(1, 32, 512, 4, 16384, topology);
        var state = new AtmosState(step, 100, g.count());
        var d = new AtmosDiagnostics(g.count());
        for (int i = 0; i < g.count(); i++) {
            state.ts[i] = 15;
            state.ta[i] = 3;
            d.tDay[i] = 15;
            d.rh[i] = .8f;
            d.hMeanY[i] = 63;
            d.lcl[i] = 70;
            d.rainFrac[i] = 1;
            if ((uniform || i == g.index(0, start, 16)) && (step < 4) != arrive) {
                d.cloudLow[i] = .94f;
                state.c[i] = 1;
                d.fog[i] = true;
            }
            if (!uniform && arrive && i == g.index(0, (start + 2) % 32, 16)) {
                d.precip[i] = .014f;
                d.cloudLow[i] = .87f;
                state.c[i] = .9f;
            }
        }
        return FrameQuantizer.build(state, d, g, 847, .375f, .25f, 0);
    }

    @Test void aDrySkyCorrectionCannotFollowThePlayerIntoSteadyRainOrClearAir() {
        for (Topology topology : Topology.values()) for (boolean wet : new boolean[]{false, true}) {
            check(topology, wet, false);
            check(topology, wet, true);
        }
    }

    private static void check(Topology topology, boolean wet, boolean uniform) {
        boolean wrapped = topology == Topology.WRAPPED;
        var home = new AtmosphereTimeline.Probe(wrapped ? 7936 : -768, 64.62, 256, 63);
        var eye = new AtmosphereTimeline.Probe(wrapped ? -7424 : 256, 64.62, 256, 63);
        var feet = new AtmosphereTimeline.Probe(eye.x(), 63, 256, 63);
        var t = new AtmosphereTimeline();
        for (int i = 0; i <= 3; i++) LocalCorrectionTests.send(t, frame(i, topology, wet, uniform), 0);
        long generation = t.advance(399, home, home).generation();
        LocalCorrectionTests.send(t, frame(4, topology, wet, uniform), 400);
        for (int tick = 400; tick < 410; tick++) t.advance(tick, home, home);
        LocalCorrectionTests.send(t, frame(5, topology, wet, uniform), 410);
        for (int tick = 410; tick <= 450; tick++) {
            var now = t.advance(tick, eye, feet);
            assertEquals(generation, now.generation());
            assertEquals(tick, now.weatherTick());
            var local = t.sampleAt(eye.x(), eye.y(), eye.z(), 63, 0, null);
            for (var p : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                assertEquals(wet && !uniform, p.rain() > .15);
                if (uniform) {
                    // A real fade at both sites must keep its outgoing contribution.
                    assertEquals(!wet, p.cloudLow() > .5);
                    continue;
                }
                assertEquals(local.rainIntensity, p.rain(), 1e-6);
                assertEquals(local.skyDarkness, p.skyDarkness(), 1e-6);
                assertEquals(local.sunOcclusion, p.sunOcclusion(), 1e-6);
                assertEquals(local.cloudLow, p.cloudLow(), 1e-6);
                assertEquals(local.fogDensity, p.fogDensity(), 1e-6);
            }
        }
    }

    @Test void expiredLayersDoNotLeaveDrySkyCorrectionsInAnIncomingStorm() {
        for (Topology topology : Topology.values()) {
            for (boolean walk : new boolean[]{false, true}) {
                var t = new AtmosphereTimeline();
                double start = topology == Topology.WRAPPED ? 7936 : -768;
                double end = topology == Topology.WRAPPED ? -7424 : 256;
                var home = new AtmosphereTimeline.Probe(start, 64.62, 256, 63);
                for (int i = 0; i <= 3; i++) LocalCorrectionTests.send(t, frame(i, topology, true, false), 0);
                long generation = t.advance(399, home, home).generation();
                LocalCorrectionTests.send(t, frame(4, topology, true, false), 400);
                for (int tick = 400; tick <= 670; tick++) {
                    if (tick == 410 || tick == 500 || tick == 600) {
                        LocalCorrectionTests.send(t, frame(tick / 100 + 1, topology, true, false), tick);
                    }
                    boolean moved = tick >= 640 && !walk;
                    double x = moved ? end : start + (walk ? .216 * (tick - 400) : 0);
                    var eye = new AtmosphereTimeline.Probe(x, 64.62, 256, 63);
                    var feet = new AtmosphereTimeline.Probe(x, 63, 256, 63);
                    var now = t.advance(tick, eye, feet);
                    assertEquals(generation, now.generation());
                    if (tick < 639) continue;
                    var site = t.sampleAt(x, eye.y(), 256, 63, 0, null);
                    for (var p : new AtmosphereNow.Player[]{now.camera(), now.feet()}) {
                        if (!moved) {
                            assertTrue(site.skyDarkness > p.skyDarkness() + .05, "keep a real local fade");
                        } else {
                            assertTrue(p.rain() > .15);
                            assertEquals(site.rainIntensity, p.rain(), 1e-6);
                            assertEquals(site.skyDarkness, p.skyDarkness(), 1e-6);
                            assertEquals(site.cloudLow, p.cloudLow(), 1e-6);
                            assertEquals(site.sunOcclusion, p.sunOcclusion(), 1e-6);
                        }
                    }
                }
            }
        }
    }
}
