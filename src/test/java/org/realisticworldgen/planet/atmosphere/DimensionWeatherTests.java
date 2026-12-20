package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.Pressure;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonStepper;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class DimensionWeatherTests {
    @Test void liveBarometersAgreeAtMappedPositionsIncludingTheEquator() {
        var m = AtmosTestPlanets.wrapped();
        double side = m.config.side();
        for (double z : new double[]{-4095.75, -490.25, 0, 493.25, 4095.75}) {
            for (int k : new int[]{-1, 1, 3}) {
                double x = 17.5, u = x + k * side, v = z - k * side;
                assertEquals(Pressure.station(m, x, z, 200), Pressure.station(m, u, v, 200), 1e-8);
                assertEquals(Pressure.atStation(m, x, z, 200, 3000, 1, .5f),
                        Pressure.atStation(m, u, v, 200, 3000, 1, .5f), 1e-8);
                assertEquals(Pressure.tendency(m, x, z, 0), Pressure.tendency(m, u, v, 0), 1e-8);
            }
        }
    }

    @Test void pressureWaveKeepsItsExchangePhaseAcrossNegativeAndLargeClocks() {
        var m = AtmosTestPlanets.bounded();
        for (long t : new long[]{Long.MIN_VALUE, -24_001, -1, 0, 23_999, 24_000, Long.MAX_VALUE}) {
            long local = Math.floorMod(t, Year.TICKS_A_DAY);
            assertEquals(Pressure.at(m, 100, 200, local, 0, 0), Pressure.at(m, 100, 200, t, 0, 0), 1e-10);
            assertEquals(Pressure.tendency(m, 100, 200, local), Pressure.tendency(m, 100, 200, t), 1e-10);
            assertEquals(8, Pressure.at(m, 100, 200, t, 0, 0) - Pressure.at(m, 100, 200, t, 1, .5f), 1e-10);
        }
    }

    @Test void twoPlayerSleepAccruesOneNightOnlyOnTheChangedSource() {
        var policy = WeatherClock.Policy.climatology(1280);
        var a = new WeatherClock.Source(1, 11, 847, 0);
        var b = new WeatherClock.Source(1, 12, 847, 0);
        long dusk = Year.TICKS - 12_000;
        var wet = WeatherClock.initial(policy, a, dusk, 300);
        var dry = WeatherClock.initial(policy, b, dusk, 300);
        var jump = WeatherClock.advance(policy, a, wet, Year.TICKS, 301);
        assertEquals(WeatherClock.Observation.JUMPED, jump.observation());
        assertEquals(12_000, jump.accruedTicks());
        var repeat = WeatherClock.advance(policy, a, jump.state(), Year.TICKS, 301);
        assertEquals(0, repeat.accruedTicks());
        assertEquals(jump.state().targetWeatherTick(), repeat.state().targetWeatherTick());
        var current = repeat.state();
        for (int i = 0; i < 8; i++) current = WeatherClock.advance(policy, a, current, Year.TICKS, 301).state();
        assertEquals(0, current.pendingTicks());
        assertEquals(10, SeasonStepper.plan(dusk, current.processedWeatherTick()).steps().size());
        var other = WeatherClock.advance(policy, b, dry, dusk, 301);
        assertEquals(1, other.accruedTicks());
        assertEquals(WeatherClock.Observation.FROZEN, other.observation());
        assertTrue(SeasonStepper.plan(dusk, other.state().processedWeatherTick()).empty());
        assertEquals(0, SeasonCalendar.identity().phase(current.processedWeatherTick()));
        assertTrue(SeasonCalendar.identity().phase(other.state().processedWeatherTick()) > .98);
        assertThrows(IllegalArgumentException.class, () -> WeatherClock.advance(policy, b, repeat.state(), dusk, 301));
    }

    @Test void alternatingWetAndDrySourcesCannotLeakPlayerReadingsAcrossReconnect() {
        var wet = new SamplerTestFrames.Grid(32, 512).all(PRECIP, .01).all(P_PRIME, -9).all(CLOUD_LOW, .8);
        var dry = new SamplerTestFrames.Grid(32, 512).all(P_PRIME, 6);
        wet.topology = PlanetConfig.Topology.WRAPPED;
        dry.topology = PlanetConfig.Topology.BOUNDED;
        var a = wet.frame(2, 847);
        var b = dry.frame(2, 847 + (1L << 32));
        var playerA = new AtmosphereTimeline();
        var playerB = new AtmosphereTimeline();
        var probe = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        var out = new WeatherSample();
        for (int i = 0; i < 2; i++) {
            for (var f : new WeatherFrame[]{a, b}) {
                var t = f == a ? playerA : playerB;
                if (i == 1 && t == playerB) continue;
                t.offerWindow(200, WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(f, 16, 16),
                        FarWindow.of(f, 16, 16), new WindowCodec.Clock(200, 200, 1))));
                t.advance(400, probe, probe);
            }
            for (int j = 0; j < 16; j++) {
                playerA.sampleAt(j % 2 * 16384, 65, 0, 63, 0, out);
                assertTrue(out.rainIntensity > .05 && out.pressureHpa < 1010);
                playerB.sampleAt(0, 65, 0, 63, 0, out);
                assertEquals(0, out.rainIntensity);
                assertTrue(out.pressureHpa > 1015);
            }
            playerA.forget();
            playerA.sampleAt(0, 65, 0, 63, 0, out);
            assertEquals(0, out.rainIntensity);
            assertEquals(WeatherSampler.SEA_LEVEL_HPA, out.pressureHpa);
            assertTrue(playerB.ready());
            assertEquals(b.sourceId, playerB.sourceId());
        }
    }
}
