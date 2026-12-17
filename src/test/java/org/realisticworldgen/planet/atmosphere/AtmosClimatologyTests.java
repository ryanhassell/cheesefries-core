package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.Winds;
import org.realisticworldgen.planet.Year;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class AtmosClimatologyTests {
    private static final double TOL = 1e-9;
    private static final long DAY = AtmosClimatology.DAY_TICKS;

    // ---- helpers ----

    /** The wind of one atmos cell at a day boundary, computed directly from {@link Winds} as the spec defines it. */
    private static double[] directWind(PlanetModel model, AtmosTopology topo, int cell, long boundaryTick) {
        AtmosGrid grid = topo.grid();
        double bx = topo.blockX(grid.x(cell)), bz = topo.blockZ(grid.z(cell));
        double lat = topo.latitudeClimate(bx, bz);
        double factor = AtmosClimatology.seasonalFactor(lat, boundaryTick);
        var p = model.grid.facePoint(bx, bz);
        Winds.Seasonal w = Winds.seasonal(model, p.face(), p.u(), p.v(), factor);
        return new double[] {w.metresPerSecond() * Math.cos(w.heading()), w.metresPerSecond() * Math.sin(w.heading())};
    }

    private static double[] fill(AtmosClimatology.VclimCache cache, long tick) {
        double[] vx = new double[cache.count()], vz = new double[cache.count()];
        cache.fill(tick, vx, vz);
        double[] out = new double[2 * cache.count()];
        System.arraycopy(vx, 0, out, 0, vx.length);
        System.arraycopy(vz, 0, out, vx.length, vz.length);
        return out;
    }

    @Test
    void risingAirMovesCloudWaterOutOfTheLowLayerAndRestoresPartOfTheDailySwing() {
        AtmosphereStepper stepper = StepperRuns.stepper(false, 1);
        AtmosState state = StepperRuns.start(stepper, StepperRuns.SUMMER_NOON);
        java.util.Arrays.fill(state.c, 1.0f);
        java.util.Arrays.fill(state.q, 0.0f);
        double[] lift = new double[state.count()];
        float[] still = stepper.startCloudLow(state, 9000, lift);
        java.util.Arrays.fill(lift, -AtmosMicrophysics.DEEP_SCALE);
        assertArrayEquals(still, stepper.startCloudLow(state, 9000, lift));
        java.util.Arrays.fill(lift, AtmosMicrophysics.DEEP_SCALE);
        float[] rising = stepper.startCloudLow(state, 9000, lift);
        for (int i = 0; i < state.count(); i++) {
            assertTrue(rising[i] < still[i]);
            double land = stepper.statics().landFrac(i);
            assertTrue(AtmosClimatology.tclimS(15, land, rising[i], 9000)
                    > AtmosClimatology.tclimS(15, land, still[i], 9000));
        }
    }

    @Test
    void stepUsesLiftForTheClimateSeenByTheColumns() {
        AtmosphereStepper stepper = StepperRuns.stepper(false, 1);
        AtmosState state = StepperRuns.start(stepper, StepperRuns.SUMMER_NOON);
        java.util.Arrays.fill(state.c, 1.0f);
        AtmosStatics st = stepper.statics();
        float[] still = stepper.startCloudLow(state, 9000, new double[state.count()]);
        var calm = AtmosColumn.Climate.of(st, state.step * AtmosState.STEP_TICKS, 9000, still);
        var tap = new AtmosColumn.BudgetTap(state.count());
        AtmosColumn.tap(tap);
        try {
            assertFalse(stepper.step(state, new StepInput(state.step, AtmosphereStepper.NORMAL_SPAN, 9000,
                    java.util.List.of())).rejected());
        } finally {
            AtmosColumn.tap(null);
        }
        int warmer = 0;
        for (int i = 0; i < state.count(); i++) {
            assertTrue(tap.qClim[i] >= calm.qClim[i]);
            if (tap.qClim[i] > calm.qClim[i]) warmer++;
        }
        assertTrue(warmer > 0, "some rising columns should have warmer afternoon targets");
    }

    // ---- tDay ----

    @Test
    void tDayMatchesSeasonalTemperatureWeatherAtFiftyRandomPoints() {
        Random rng = new Random(6L);
        for (int i = 0; i < 50; i++) {
            double tm = -0.8 + 1.6 * rng.nextDouble();
            double lat = -1 + 2 * rng.nextDouble();
            long t = (long) (rng.nextDouble() * 5.0e9);
            double expected = 15 + 20 * SeasonalTemperature.weather(tm, lat, t, SeasonalTemperature.FULL_SWING_MODEL_UNITS);
            assertEquals(expected, AtmosClimatology.tDay(tm, lat, t), TOL, "point " + i);
        }
    }

    @Test
    void tDayAcceptsNegativeTicksAndIsPeriodicInTheYear() {
        double a = AtmosClimatology.tDay(0.3, 0.4, -5);
        assertTrue(Double.isFinite(a));
        assertEquals(AtmosClimatology.tDay(0.3, 0.4, Year.TICKS - 5), a, 1e-12);
        assertEquals(AtmosClimatology.tDay(0.3, 0.4, 0), AtmosClimatology.tDay(0.3, 0.4, -Year.TICKS), 1e-12);
    }

    @Test
    void tDayClampsLatitudeAndSurvivesNaN() {
        double edge = AtmosClimatology.tDay(0.2, 1.0, 1000);
        assertEquals(edge, AtmosClimatology.tDay(0.2, 1.5, 1000), 1e-12);
        assertEquals(AtmosClimatology.tDay(0.2, -1.0, 1000), AtmosClimatology.tDay(0.2, -1.5, 1000), 1e-12);
        assertTrue(Double.isFinite(AtmosClimatology.tDay(Double.NaN, Double.NaN, 1000)));
    }

    // ---- diurnal cycle ----

    @Test
    void diurnalMaximumFallsAtSunTick9000() {
        double tDay = 10;
        int best = -1;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (long t = 0; t < DAY; t++) {
            double v = AtmosClimatology.tclimS(tDay, 1, 0, t);
            if (v > bestValue) {
                bestValue = v;
                best = (int) t;
            }
        }
        assertTrue(Math.abs(best - 9000) <= 100, "maximum at " + best);
        assertEquals(tDay + AtmosClimatology.LAND_AMPLITUDE_C, bestValue, 1e-9);
    }

    @Test
    void landSwingsMoreThanWaterAndLowCloudDampsTheSwing() {
        double landMax = AtmosClimatology.tclimS(10, 1, 0, 9000) - 10;
        double waterMax = AtmosClimatology.tclimS(10, 0, 0, 9000) - 10;
        assertEquals(5.0, landMax, 1e-9);
        assertEquals(0.8, waterMax, 1e-9);
        double cloudy = AtmosClimatology.tclimS(10, 1, 1, 9000) - 10;
        assertEquals(5.0 * 0.4, cloudy, 1e-9);
    }

    @Test
    void sunTickIsFloorModAndAcceptsNegativeTicks() {
        assertEquals(AtmosClimatology.tclimS(12, 1, 0.2, 4321), AtmosClimatology.tclimS(12, 1, 0.2, 4321 - DAY), 1e-12);
        assertEquals(AtmosClimatology.tclimS(12, 1, 0.2, 4321), AtmosClimatology.tclimS(12, 1, 0.2, 4321 + 7 * DAY), 1e-12);
        assertTrue(Double.isFinite(AtmosClimatology.tclimS(12, 1, 0.2, -1_000_003L)));
    }

    @Test
    void sunIsZeroAtNightAndOneAtNoon() {
        assertEquals(1.0, AtmosClimatology.sun(6000), 1e-12);
        assertTrue(AtmosClimatology.daylight(6000));
        assertEquals(0.0, AtmosClimatology.sun(18000), 1e-12);
        assertFalse(AtmosClimatology.daylight(18000));
        assertEquals(AtmosClimatology.sun(6000), AtmosClimatology.sun(-18000), 1e-12);
        assertEquals(0.0, AtmosClimatology.sun(-6000), 1e-12);
    }

    // ---- seasonal factor ----

    @Test
    void seasonalFactorIsPlusOneAtSummerAndMinusOneAtWinterAtLatitudeQuarter() {
        assertEquals(1.0, AtmosClimatology.seasonalFactor(0.25, 3L * Year.TICKS / 8), 1e-12);
        assertEquals(-1.0, AtmosClimatology.seasonalFactor(0.25, 7L * Year.TICKS / 8), 1e-12);
    }

    @Test
    void seasonalFactorIsFiniteAndClampedBeyondTheSphere() {
        Random rng = new Random(11L);
        for (int i = 0; i < 200; i++) {
            long t = (long) (rng.nextDouble() * 1.0e8) - 50_000_000L;
            double f1 = AtmosClimatology.seasonalFactor(1.5, t);
            double fm1 = AtmosClimatology.seasonalFactor(-1.5, t);
            assertTrue(Double.isFinite(f1) && Double.isFinite(fm1));
            assertTrue(f1 >= -1 && f1 <= 1 && fm1 >= -1 && fm1 <= 1);
            assertEquals(AtmosClimatology.seasonalFactor(1.0, t), f1, 1e-15);
            assertEquals(AtmosClimatology.seasonalFactor(-1.0, t), fm1, 1e-15);
        }
        assertEquals(0.0, AtmosClimatology.seasonalFactor(0.0, 123_456), 1e-15);
        assertTrue(Double.isFinite(AtmosClimatology.seasonalFactor(Double.NaN, 5)));
    }

    @Test
    void seasonalFactorOfSouthernLatitudeIsSummerAtTheWinterPhase() {
        // The southern summer is the northern winter: at latC = -0.25 the factor peaks at the winter phase.
        assertEquals(1.0, AtmosClimatology.seasonalFactor(-0.25, 7L * Year.TICKS / 8), 1e-12);
        assertEquals(-1.0, AtmosClimatology.seasonalFactor(-0.25, 3L * Year.TICKS / 8), 1e-12);
    }

    // ---- upper air, sea surface, moisture ----

    @Test
    void offsetsAndQClimFollowTheDesign() {
        assertEquals(12.5 - 16, AtmosClimatology.taClim(12.5), 1e-12);
        assertEquals(12.5 + 1.5, AtmosClimatology.sstClim(12.5), 1e-12);
        // T29d: Qclim = (0.30 + 0.60·m^1.5)·Qs(Tclim_s) (the design's 0.35 + 0.45 m was replaced; see AtmosClimatology).
        assertEquals(0.90 * AtmosMath.qs(25), AtmosClimatology.qClim(1.0, 25), 1e-12);
        assertEquals(0.30 * AtmosMath.qs(25), AtmosClimatology.qClim(-1.0, 25), 1e-12);
        assertEquals(0.30 * AtmosMath.qs(25), AtmosClimatology.qClim(0.0, 25), 1e-12);
        assertEquals((0.30 + 0.60 * 0.125) * AtmosMath.qs(25), AtmosClimatology.qClim(0.25, 25), 1e-12);
        assertEquals(0.90 * AtmosMath.qs(25), AtmosClimatology.qClim(2.0, 25), 1e-12);
        assertTrue(Double.isFinite(AtmosClimatology.qClim(Double.NaN, 25)));
    }

    /**
     * T29d fix round 1: below the moisture lift's pivot ({@code m² ≤ 0.3}) the vapour climatology is no wetter than the
     * design's {@code 0.35 + 0.45 m}, so dry land is not asked to hold more vapour than the design asked (round 0's concave
     * {@code 0.30 + 0.65·√m} asked 0.53 at m 0.13 against 0.41 and raised the arid surface RH); the wet end is in the
     * condensation regime but nearer 0.90 than 0.95, and the climatology rises with the moisture.
     */
    @Test
    void moistureClimatologyIsNoWetterThanTheDesignBelowThePivotAndItsWetEndIsNearNinety() {
        double pivot = Math.sqrt(AtmosColumn.MOISTURE_LIFT_M2);
        for (int i = 0; i <= 1000; i++) {
            double m = pivot * i / 1000.0;
            assertTrue(AtmosClimatology.rhClim(m) <= 0.35 + 0.45 * m + 1e-12,
                    "RHclim(" + m + ") = " + AtmosClimatology.rhClim(m) + " above the design's " + (0.35 + 0.45 * m));
        }
        double wet = AtmosClimatology.rhClim(1);
        assertTrue(wet > AtmosColumn.CRITICAL_RH && wet <= 0.925, "wet end " + wet);
        for (int i = 1; i <= 100; i++) {
            assertTrue(AtmosClimatology.rhClim(i / 100.0) > AtmosClimatology.rhClim((i - 1) / 100.0), "rises at " + i);
        }
    }

    @Test
    void seaSurfaceHasAFreezingFloorAndASeaIceFlag() {
        // T29a: SSTclim = max(−1.8, Tday + 1.5); the design's form reached −24 °C at a polar winter pole.
        assertEquals(-1.8, AtmosClimatology.sstClim(-25.5), 0.0, "a polar winter sea sits at freezing");
        assertEquals(-1.8, AtmosClimatology.sstClim(-3.3), 1e-12, "Tday + 1.5 = -1.8 is the floor");
        assertEquals(-1.0, AtmosClimatology.sstClim(-2.5), 1e-12, "above the floor the design's form holds");
        assertEquals(-1.8, AtmosClimatology.sstFloor(-7.0), 0.0);
        assertEquals(4.0, AtmosClimatology.sstFloor(4.0), 0.0);
        assertTrue(Double.isNaN(AtmosClimatology.sstFloor(Double.NaN)), "NaN is left to the column's input check");
        // The flag reads the state's float: (float) −1.8 is a hair above −1.8 in double and still counts as ice.
        assertTrue(AtmosClimatology.seaIce((float) AtmosClimatology.SEA_ICE_C));
        assertTrue(AtmosClimatology.seaIce(-1.8));
        assertTrue(AtmosClimatology.seaIce(-30));
        assertFalse(AtmosClimatology.seaIce(-1.7));
        assertFalse(AtmosClimatology.seaIce(Double.NaN));
    }

    // ---- seasonal wind cache ----

    @Test
    void cachedWindMatchesWindsAtEveryDayBoundary() {
        PlanetModel model = AtmosTestPlanets.bounded();
        AtmosGrid grid = AtmosTestPlanets.boundedGrid();
        AtmosTopology topo = AtmosTestPlanets.boundedTopology();
        AtmosClimatology.VclimCache cache = new AtmosClimatology.VclimCache(model, grid, topo);
        for (long d : new long[] {0, 1, 2, 7, -1, 40}) {
            double[] vs = fill(cache, d * DAY);
            for (int cell = 0; cell < cache.count(); cell += 37) {
                double[] direct = directWind(model, topo, cell, d * DAY);
                assertEquals(direct[0], vs[cell], TOL, "vx day " + d + " cell " + cell);
                assertEquals(direct[1], vs[cache.count() + cell], TOL, "vz day " + d + " cell " + cell);
            }
        }
    }

    @Test
    void windWithinADayIsTheLinearInterpolationOfItsBoundaryTables() {
        PlanetModel model = AtmosTestPlanets.bounded();
        AtmosGrid grid = AtmosTestPlanets.boundedGrid();
        AtmosTopology topo = AtmosTestPlanets.boundedTopology();
        AtmosClimatology.VclimCache cache = new AtmosClimatology.VclimCache(model, grid, topo);
        long[] ticks = {-DAY / 3, 0, 5000, 12 * DAY + 17_000, 3 * DAY + 23_999};
        for (long t : ticks) {
            long d = Math.floorDiv(t, DAY);
            double frac = Math.floorMod(t, DAY) / (double) DAY;
            double[] got = fill(cache, t);
            for (int cell = 0; cell < cache.count(); cell += 53) {
                double[] a = directWind(model, topo, cell, d * DAY);
                double[] b = directWind(model, topo, cell, (d + 1) * DAY);
                assertEquals(a[0] + (b[0] - a[0]) * frac, got[cell], 1e-9, "tick " + t + " cell " + cell);
                assertEquals(a[1] + (b[1] - a[1]) * frac, got[cache.count() + cell], 1e-9, "tick " + t + " cell " + cell);
            }
        }
    }

    @Test
    void windIsContinuousAcrossADayBoundary() {
        PlanetModel model = AtmosTestPlanets.bounded();
        AtmosGrid grid = AtmosTestPlanets.boundedGrid();
        AtmosTopology topo = AtmosTestPlanets.boundedTopology();
        AtmosClimatology.VclimCache cache = new AtmosClimatology.VclimCache(model, grid, topo);
        long boundary = 5 * DAY;
        // V4 is the table at the start of day 4, V5 the table at the boundary itself.
        double[] v4 = fill(cache, boundary - DAY);
        double[] v5 = fill(cache, boundary);
        double[] lastTickOfDay4 = fill(cache, boundary - 1);
        for (int k = 0; k < v5.length; k++) {
            double endOfDay4 = v4[k] + (v5[k] - v4[k]) * (1 - 1.0 / DAY);
            assertEquals(endOfDay4, lastTickOfDay4[k], 1e-12, "last tick before the boundary, index " + k);
            // Across the boundary the wind moves by one tick's share of the day's change, no more.
            assertTrue(Math.abs(v5[k] - lastTickOfDay4[k]) <= Math.abs(v5[k] - v4[k]) / DAY + 1e-12, "step, index " + k);
        }
    }

    @Test
    void cacheGivesTheSameWindWhateverTheOrderOfQueries() {
        PlanetModel model = AtmosTestPlanets.bounded();
        AtmosGrid grid = AtmosTestPlanets.boundedGrid();
        AtmosTopology topo = AtmosTestPlanets.boundedTopology();
        AtmosClimatology.VclimCache used = new AtmosClimatology.VclimCache(model, grid, topo);
        for (long d = 0; d < 6; d++) fill(used, d * DAY + 100);
        double[] jumped = fill(used, 2 * DAY + 9000);
        double[] backward = fill(used, DAY + 10);
        assertArrayEquals(fill(new AtmosClimatology.VclimCache(model, grid, topo), 2 * DAY + 9000), jumped);
        assertArrayEquals(fill(new AtmosClimatology.VclimCache(model, grid, topo), DAY + 10), backward);
        assertArrayEquals(fill(new AtmosClimatology.VclimCache(model, grid, topo), DAY + 10),
                fill(used, DAY + 10));
    }

    @Test
    void cachedSpeedsAreFiniteAndWithinTheWindCap() {
        PlanetModel model = AtmosTestPlanets.wrapped();
        AtmosGrid grid = AtmosTestPlanets.wrappedGrid();
        AtmosTopology topo = AtmosTestPlanets.wrappedTopology();
        AtmosClimatology.VclimCache cache = new AtmosClimatology.VclimCache(model, grid, topo);
        double peak = 0;
        for (long t = 0; t < 4 * Year.TICKS; t += DAY / 2) {
            double[] v = fill(cache, t);
            for (int i = 0; i < cache.count(); i++) {
                assertTrue(Double.isFinite(v[i]) && Double.isFinite(v[cache.count() + i]));
                peak = Math.max(peak, Math.hypot(v[i], v[cache.count() + i]));
            }
        }
        assertTrue(peak <= 30.0 + 1e-9, "peak " + peak);
        assertTrue(peak > 0.5, "the seasonal wind is not calm everywhere: peak " + peak);
    }

    @Test
    void cacheRefusesAMismatchedGridButAcceptsTheTestPlanet() {
        PlanetModel model = AtmosTestPlanets.bounded();
        AtmosGrid other = AtmosGrid.of(new PlanetConfig(16384, 256, 32, .70, 1, .45, 63,
                PlanetConfig.Topology.BOUNDED, true));
        assertThrows(IllegalArgumentException.class,
                () -> new AtmosClimatology.VclimCache(model, other, AtmosTopology.of(other, model.config)));
        assertDoesNotThrow(() -> new AtmosClimatology.VclimCache(model, AtmosTestPlanets.boundedGrid(),
                AtmosTestPlanets.boundedTopology()));
    }
}
