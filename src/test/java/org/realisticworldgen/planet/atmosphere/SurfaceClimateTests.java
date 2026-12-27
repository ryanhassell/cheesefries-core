package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.LocalWind;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceCondensation;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceClimateTests {
    private static final long NIGHT = Year.TICKS * 3 / 8 + 18000;

    @Test void directAirAcceptsSignedSeasonDatesLikeTheSurfaceSampler() {
        var model = AtmosTestPlanets.wrapped();
        for (long date : new long[]{-11, -Year.TICKS - 1, Long.MIN_VALUE}) {
            assertEquals(SurfaceMicroclimate.airCelsius(model, 0, Math.floorMod(date, Year.TICKS)),
                    SurfaceMicroclimate.airCelsius(model, 0, date));
        }
    }

    @Test
    void shoreDiagnosticsUseTheSameGroundAsWeather() {
        var m = AtmosTestPlanets.bounded();
        var g = m.grid;
        var surface = WeatherSampler.surfaceOf(m);
        int checked = 0;
        for (int i = 0; i < g.count; i++) {
            if (g.x(i) == g.n - 1 || (m.height(i) > 63) == (m.height(i + 1) > 63)) continue;
            var b = g.block(0, g.x(i) + .5, g.z(i));
            var mid = SurfaceMicroclimate.sample(m, b[0], b[1], NIGHT, 0, 0);
            double air = .5 * (SurfaceMicroclimate.airCelsius(m, i, NIGHT)
                    + SurfaceMicroclimate.airCelsius(m, i + 1, NIGHT));
            assertEquals(air, mid.airCelsius(), 1e-9);
            assertEquals(surface.nearbyWater(b[0], b[1]), mid.nearbyWater(), 1e-9);
            assertEquals(surface.skyView(b[0], b[1]), mid.skyView(), 1e-9);
            var expected = AtmosphereInputs.solveSkin(air, surface.groundMoisture(b[0], b[1]),
                    mid.nearbyWater(), mid.skyView(), 0, mid.windMetresPerSecond(), 0);
            assertEquals(expected.surfaceCelsius(), mid.surfaceCelsius(), 1e-6);
            assertEquals(expected.wetness(), mid.wetness(), 1e-7);
            continuous(m, b[0] - .0001, b[1], b[0] + .0001, b[1]);
            checked++;
        }
        assertTrue(checked > 0);
    }

    @Test
    void iceHistoryBeforeTheWeatherClockOriginRetainsDailyWindAndAnnualAir() {
        var m = AtmosTestPlanets.bounded();
        var policy = WeatherClock.Policy.climatology(1280);
        var source = new WeatherClock.Source(1, 2, m.fingerprint(), 4);
        // An existing world's clock starts at its observed year phase, even in a later year.
        var clock = WeatherClock.initial(policy, source, Year.TICKS + 13000, 1200);
        assertEquals(13000, clock.processedWeatherTick());
        long day = Year.TICKS_A_DAY;
        long boundary = clock.processedWeatherTick() / day * day;
        for (int z : new int[]{-2016, 2016}) {
            for (long start : new long[]{boundary - day, boundary - 2 * day}) {
                for (long tick : new long[]{start + 6000, start + 18000}) {
                    var past = SurfaceMicroclimate.sample(m, 32, z, tick, 0, 0);
                    var annual = SurfaceMicroclimate.sample(m, 32, z, tick + Year.TICKS, 0, 0);
                    assertEquals(annual.airCelsius(), past.airCelsius());
                    assertEquals(annual.shortwaveWattsPerSquareMetre(), past.shortwaveWattsPerSquareMetre());
                    assertEquals(LocalWind.sample(m, 32, z, tick, 0).metresPerSecond(), past.windMetresPerSecond());
                    assertTrue(Double.isFinite(past.surfaceCelsius()));
                }
            }
        }
    }

    @Test
    void cellCentersRetainCoarseEnergyInputsAndSunOffset() {
        var m = AtmosTestPlanets.bounded();
        for (int i = 0; i < m.grid.count; i += 17) {
            var p = m.grid.block(0, m.grid.x(i), m.grid.z(i));
            var s = SurfaceMicroclimate.sampleWithSunOffset(m, p[0], p[1], NIGHT, 12000, 0, 0);
            double sky = AtmosphereInputs.skyView(m, i);
            assertEquals(SurfaceMicroclimate.airCelsius(m, i, NIGHT), s.airCelsius());
            assertEquals(AtmosphereInputs.nearbyWater(m, i), s.nearbyWater());
            assertEquals(sky, s.skyView());
            assertEquals(850 * sky, s.shortwaveWattsPerSquareMetre(), 1e-8);
        }
    }

    @Test
    void wrappedSeasonalWindsFollowBothCopiesOfTheSameColumn() {
        var m = AtmosTestPlanets.wrapped();
        double side = m.config.side(), half = side / 2;
        for (int i = 0; i < m.grid.n; i++) {
            double x = m.grid.block(0, i, 0)[0];
            var a = LocalWind.sample(m, x, -1970, NIGHT, 0);
            var b = LocalWind.sample(m, x, side - 1970, NIGHT, 0);
            assertEquals(a, b);
            var north = LocalWind.sample(m, x, half - .0001, NIGHT, 0);
            var south = LocalWind.sample(m, x, -half + .0001, NIGHT, 0);
            assertEquals(north.metresPerSecond(), south.metresPerSecond(), .001);
        }
    }

    @Test
    void oppositeSeasonTemperaturesMeetAtTheWrappedSeam() {
        var m = AtmosTestPlanets.wrapped();
        double half = m.config.side() * .5;
        for (int i = 0; i < m.grid.n; i++) {
            double x = m.grid.block(0, i, 0)[0];
            continuous(m, x, half - .0001, x, -half + .0001);
            assertEquals(SurfaceMicroclimate.sample(m, x, half, NIGHT, 0, 0),
                    SurfaceMicroclimate.sample(m, x, -half, NIGHT, 0, 0));
        }
    }

    private static void continuous(PlanetModel m, double x, double z, double xx, double zz) {
        var a = SurfaceMicroclimate.sample(m, x, z, NIGHT, 0, 0);
        var b = SurfaceMicroclimate.sample(m, xx, zz, NIGHT, 0, 0);
        assertEquals(a.airCelsius(), b.airCelsius(), .001);
        assertEquals(a.surfaceCelsius(), b.surfaceCelsius(), .001);
        var c = SurfaceCondensation.sample(m, x, z, NIGHT, 0, 0);
        var d = SurfaceCondensation.sample(m, xx, zz, NIGHT, 0, 0);
        assertEquals(c.frostPotential(), d.frostPotential(), .001);
        assertEquals(c.dewPotential(), d.dewPotential(), .001);
    }
}
