package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class ColdLagTests {
    private static final AtmosphereTimeline.Probe HERE = new AtmosphereTimeline.Probe(0, 65, 0, 63);
    private static final int FOG = AtmosMicrophysics.LowType.FOG.ordinal();

    private static SamplerTestFrames.Grid grid(boolean fog) {
        var g = new SamplerTestFrames.Grid(8, 512).all(T_DAY, -7).all(T_SURF, -7).all(RH, fog ? 1 : .6)
                .all(FLAGS, fog ? 1 << WeatherFrame.FLAG_FOG : 0).all(CLOUD_LOW, fog ? .6 : 0)
                .all(LOW_TYPE, fog ? FOG : 0);
        g.sunFrac = .8f;
        return g;
    }

    private static void offer(AtmosphereTimeline t, int game, WeatherFrame f) {
        t.offerWindow(game, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 4, 4),
                FarWindow.of(f, 4, 4), new WindowCodec.Clock(game, game, 1))));
    }

    private static WeatherSample at(WeatherFrame f, double y) {
        return WeatherSampler.sample(f, f, 0, y, 0, 63, 0, null);
    }

    @Test void visibilityClearsAboveTheFogWithoutRemovingTheLayerBelow() {
        var marine = grid(true).frame(0, 847);
        var valley = grid(false).all(H_MEAN_Y, 95).all(RH, .9).frame(0, 847);
        for (var f : new WeatherFrame[]{marine, valley}) {
            var below = at(f, 65);
            assertTrue(below.fogDensity > .95 && below.fogTopY > 70);
            assertTrue(below.visibilityBlocks < 10);
            double previous = 0;
            for (int i = -10; i <= 10; i++) {
                var edge = at(f, below.fogTopY + i * .1);
                assertEquals(below.fogDensity, edge.fogDensity);
                assertEquals(below.fogTopY, edge.fogTopY);
                assertTrue(edge.visibilityBlocks >= previous);
                previous = edge.visibilityBlocks;
            }
            var above = at(f, 300);
            assertEquals(0, above.inCloud);
            assertEquals(WeatherSampler.CLEAR_VISIBILITY, above.visibilityBlocks);
            assertEquals(WeatherSampler.CLEAR_VISIBILITY, previous);
        }
        var wet = at(grid(true).all(PRECIP, .008).frame(0, 847), 300);
        assertTrue(wet.rainIntensity > 0);
        assertEquals(1 / WeatherSampler.CLEAR_VISIBILITY + wet.rainIntensity / 220., 1. / wet.visibilityBlocks, 1e-8);
    }

    @Test void staticSeaLevelCannotToggleTheAdvectionFogLayerBetweenFrames() {
        for (var topology : new PlanetConfig.Topology[]{PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            for (int height : new int[]{62, 63, 64}) {
                var g = grid(true).all(H_MEAN_Y, height);
                g.topology = topology;
                var a = g.frame(0, 847);
                var b = g.frame(1, 847);
                var s = new WeatherSample();
                for (double x : new double[]{0, 71.375, 2047.75}) for (int tick = 0; tick <= 100; tick++) {
                    WeatherSampler.sample(a, b, x, 100, 0, 63, tick, s);
                    assertEquals(height <= 63 ? 113 : 83, s.fogTopY, 1e-4);
                    assertEquals(height <= 63 ? 1 : 0, s.inCloud, 1e-5);
                }
            }
        }
    }

    @Test void staleSnowAndRainLoseTheirVisibilityPenaltyButKeepActualFog() {
        for (boolean fog : new boolean[]{false, true}) for (double phase : new double[]{0, .5, 1}) {
            var t = new AtmosphereTimeline();
            var grid = grid(fog).all(PRECIP, .02).all(RAIN_FRAC, phase);
            for (int i = 0; i <= 2; i++) offer(t, 0, grid.frame(i, 847));
            t.advance(250, HERE, HERE);
            t.offerPoint(251, new WindowCodec.Point(847, 0, 1, new WindowCodec.Clock(251, 251, 1),
                    true, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0));
            for (int game : new int[]{251, 850, 1450, 1800}) {
                var now = t.advance(game, HERE, HERE);
                var s = t.sampleAt(0, 65, 0, 63, 0, null);
                assertEquals(1 / WeatherSampler.CLEAR_VISIBILITY + s.rainIntensity / 220. + s.snowIntensity / 70.
                        + s.fogDensity / 20. + s.inCloud / 10., 1. / s.visibilityBlocks, 3e-8);
                if (game >= 1450) {
                    assertTrue(now.holding());
                    assertEquals(0, s.rainIntensity + s.snowIntensity);
                    if (fog) assertTrue(s.visibilityBlocks < 10);
                    else assertEquals(WeatherSampler.CLEAR_VISIBILITY, s.visibilityBlocks);
                }
            }
        }
    }

    @Test void longHoldKeepsTheOutgoingFogTopUntilItsLastVisibleFrame() {
        for (boolean outgoing : new boolean[]{true, false}) {
            var t = new AtmosphereTimeline();
            for (int i = 0; i <= 2; i++) offer(t, 0, grid(outgoing).frame(i, 847));
            t.advance(250, HERE, HERE);
            assertTrue(t.advance(1500, HERE, HERE).holding());
            for (int i = 15; i <= 17; i++) offer(t, 1501, grid(!outgoing).frame(i, 847));
            assertFalse(t.advance(1501, HERE, HERE).holding());
            int length = (int) Math.ceil(t.fadeLength());
            assertTrue(length > 0);
            for (int k = 0; k <= length; k++) {
                t.advance(1501 + k, HERE, HERE);
                for (double ground : new double[]{63, Double.NaN}) {
                    var s = t.sampleAt(0, 65, 0, ground, 0, null);
                    if (s.fogDensity > 0) {
                        assertEquals(113, s.fogTopY, 1e-4);
                        assertEquals(FOG, s.lowType);
                    } else assertEquals(63, s.fogTopY);
                }
            }
        }
    }
}
