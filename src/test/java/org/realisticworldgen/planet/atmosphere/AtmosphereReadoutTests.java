package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pure {@code /planet atmosphere} formatter (T26) on synthetic values with known answers. */
class AtmosphereReadoutTests {

    private static AtmosphereReadout.Vitals vitals() {
        // Committed step 3 (frame tick 300), target 350: backlog 50 ticks.
        return new AtmosphereReadout.Vitals("RUNNING", "", 3, 350, 400, 0, 0, 100, 2.1, 9.4);
    }

    private static WeatherSample sample() {
        WeatherSample s = new WeatherSample();
        s.airC = 14.2f;
        s.surfaceC = 15.1f;
        s.rh = 0.72f;
        s.dewpointC = 9.8f;
        s.pressureHpa = 1011.3f;
        s.tendencyHpaPerMin = -0.02f;
        s.windX = 4f;
        s.windZ = 4f;            // toward the south-east
        s.gust = 1.2f;
        s.rainMmPerTick = 0.0052f;   // 5.2 mm per 1,000 ticks (one hour of weather time)
        s.snowMmPerTick = 0f;
        s.drizzle = 0.12f;
        s.marineAir = 0.4f;
        s.cloudLow = 0.4f;
        s.lowBaseY = 85f;
        s.lowTopY = 130f;
        s.lowType = (byte) AtmosMicrophysics.LowType.STRATUS.ordinal();
        s.cloudMid = 0.1f;
        s.midBaseY = 170f;
        s.midTopY = 260f;
        s.cloudHigh = 0f;
        s.highBaseY = 300f;
        s.highTopY = 300f;
        s.cloudConvective = 0f;
        s.cloudBaseY = 85f;
        s.cloudTopY = 130f;
        s.lclY = 96f;
        s.elY = 240f;
        s.fogDensity = 0f;
        s.fogTopY = 0f;
        s.visibilityBlocks = 4096f;
        s.lightningPotential = 0.25f;
        s.nearestCellId = 7;
        s.nearestCoreBlocks = 1000f;
        s.nearestCoreBearingDeg = 90f;  // due east
        s.nearestCoreEtaTicks = 400f;   // 20 s
        return s;
    }

    private static CellView cell() {
        CellView c = new CellView();
        c.id = 7;
        c.kind = (byte) ConvectiveCell.Kind.THUNDER.ordinal();
        c.stage = (byte) ConvectiveCell.Stage.TOWERING.ordinal();
        c.x = 2_000f;
        c.z = 0f;
        c.vx = -8f;                     // moving west at 8 m/s
        c.vz = 0f;
        c.baseY = 96f;
        c.topY = 600f;
        c.flashPerMin = 6f;
        return c;
    }

    private static SystemView low() {
        SystemView v = new SystemView();
        v.id = 3;
        v.high = false;
        v.x = -3_000f;
        v.z = 500f;
        v.dp = -12f;
        return v;
    }

    private static AtmosphereReadout.Controller controller() {
        return new AtmosphereReadout.Controller(1.234, 0.05);
    }

    private static AtmosphereReadout.Day day() {
        return new AtmosphereReadout.Day(12, 20, 0.05, 0.3, 1e-12);
    }

    private static AtmosphereReadout.Slice slice() {
        return new AtmosphereReadout.Slice(1_200, 2_400, 37, 1.25, 0.5);
    }

    private static String all(List<String> lines) {
        return String.join("\n", lines);
    }

    @Test
    void syntheticSampleReadsWithItsKnownAnswers() {
        List<String> lines = AtmosphereReadout.format(vitals(), controller(), day(), slice(), sample(),
                List.of(cell()), List.of(low()), 0, 0, 0);
        assertEquals(11, lines.size(), "one line per fact");
        String text = all(lines);
        assertTrue(text.contains("Atmosphere RUNNING: committed step 3 (frame tick 300), target tick 350, backlog 50 ticks"),
                text);
        assertTrue(text.contains("Step time over the last 100 steps: median 2.10 ms, max 9.40 ms."), text);
        assertTrue(text.contains("Air 14.2 C, ground 15.1 C, RH 72%, dew point 9.8 C"), text);
        assertTrue(text.contains("pressure 1011.3 hPa (-0.020 hPa/min)"), text);
        // Wind toward +x and +z is south-east (z grows southwards).
        assertTrue(text.contains("Wind 5.7 m/s toward SE (gust 1.2 m/s)"), text);
        // 0.0052 ledger mm per tick is 5.20 mm per hour of weather time (1,000 ticks).
        assertTrue(text.contains("rain 5.20 mm/h, snow 0.00 mm/h, drizzle 12%, marine air 40%"), text);
        assertTrue(text.contains("low 40% (Y 85 to 130, stratus)"), text);
        assertTrue(text.contains("mid 10% (Y 170 to 260)"), text);
        assertTrue(text.contains("lifting condensation level Y 96, equilibrium level Y 240"), text);
        assertTrue(text.contains("Fog 0% (top Y 0), visibility 4096 blocks; lightning potential 25%"), text);
        // The nearest cell is the one the sampler named (id 7); its core edge lies due east, 20 s away.
        assertTrue(text.contains("Nearest cell 7 (thunder, towering): core edge 1000 blocks E, ETA 20 s"), text);
        assertTrue(text.contains("centre 2000 blocks away, moving W at 8.0 m/s; base Y 96, top Y 600, flashes 6.0/min"), text);
        // Low at (-3000, 500): distance hypot(3000, 500) = 3041.
        assertTrue(text.contains("Nearest system: low, depth 12.0 hPa (envelope -12.0 hPa), 3041 blocks away, moving"),
                text);
        assertTrue(text.contains("Controller at you: delivered-water multiplier 1.234, deficit 0.050 years of rain."), text);
        assertTrue(text.contains("Last weather day 12 (20 steps): nudge share 5%, controller share 30%, worst closure error 1.00e-12."),
                text);
        assertTrue(text.contains("Last closed slice: ticks [1200, 2400), 37 wet model cells, 1.2500 mm liquid and 0.5000 mm solid"),
                text);
    }

    @Test
    void notRunningPrintsTheReason() {
        assertEquals(List.of("atmosphere not running: spinning up"), AtmosphereReadout.notRunning("spinning up"));
        assertEquals(List.of("atmosphere not running: no reason given"), AtmosphereReadout.notRunning(null));
    }

    @Test
    void emptyNeighbourhoodSaysNoCellAndNoSystem() {
        WeatherSample s = sample();
        s.nearestCoreBlocks = WeatherSampler.NO_CELL_BLOCKS;
        s.nearestCellId = 0;
        List<String> lines = AtmosphereReadout.format(vitals(), null, null, null, s, List.of(), List.of(), 0, 0, 0);
        String text = all(lines);
        assertTrue(text.contains("Nearest cell: none within 60000 blocks."), text);
        assertTrue(text.contains("Nearest system: none within 60000 blocks."), text);
        assertTrue(text.contains("Controller at you: not available (no grid)."), text);
        assertTrue(text.contains("Last weather day: none closed yet."), text);
        assertTrue(text.contains("Last closed slice: none yet."), text);
    }

    @Test
    void nonFiniteValuesPrintAsNotAvailableAndNeverThrow() {
        WeatherSample s = sample();
        s.airC = Float.NaN;
        s.rh = Float.NaN;
        s.windX = Float.NaN;
        s.rainMmPerTick = Float.POSITIVE_INFINITY;
        s.nearestCoreEtaTicks = Float.NaN;
        CellView c = cell();
        c.x = Float.NaN;
        var v = new AtmosphereReadout.Vitals("CATCHING_UP", "backlog", 0, 0, 0, 0, 0, 0,
                Double.NaN, Double.POSITIVE_INFINITY);
        var d = new AtmosphereReadout.Day(1, 0, Double.NaN, Double.NaN, Double.POSITIVE_INFINITY);
        List<String> lines = assertDoesNotThrow(() ->
                AtmosphereReadout.format(v, new AtmosphereReadout.Controller(Double.NaN, Double.NaN), d, null, s,
                        List.of(c), null, 0, 0, Double.NaN));
        String text = all(lines);
        assertTrue(text.contains("Air n/a C, ground 15.1 C, RH n/a"), text);
        assertTrue(text.contains("Wind n/a m/s calm"), text);
        assertTrue(text.contains("rain n/a mm/h"), text);
        assertTrue(text.contains("not approaching"), text);
        assertTrue(text.contains("worst closure error n/a"), text);
        assertTrue(text.contains("Step time: no timed steps yet."), text);
        assertFalse(text.contains("NaN"), text);
        assertFalse(text.contains("Infinity"), text);
    }

    @Test
    void nullSampleAndVitalsAreHandled() {
        List<String> lines = assertDoesNotThrow(() ->
                AtmosphereReadout.format(vitals(), null, null, null, null, null, null, 0, 0, 0));
        String text = all(lines);
        assertTrue(text.contains("Sample at you: not available."), text);
        assertTrue(text.contains("Nearest cell: none within 60000 blocks."), text);
        assertEquals(List.of("atmosphere not running: no snapshot"),
                AtmosphereReadout.format(null, null, null, null, null, null, null, 0, 0, 0));
    }

    @Test
    void compassNamesAreTheSamplerBearings() {
        assertEquals("N", AtmosphereReadout.compassToward(0, -1));
        assertEquals("E", AtmosphereReadout.compassToward(1, 0));
        assertEquals("S", AtmosphereReadout.compassToward(0, 1));
        assertEquals("W", AtmosphereReadout.compassToward(-1, 0));
        assertEquals("NE", AtmosphereReadout.compassToward(1, -1));
        assertEquals("SW", AtmosphereReadout.compassToward(-1, 1));
        assertEquals("N", AtmosphereReadout.compassDegrees(359));
        assertEquals("E", AtmosphereReadout.compassDegrees(90));
        assertEquals("still", AtmosphereReadout.compassToward(0, 0));
    }

    @Test
    void wrappedMapUsesTheMinimumImage() {
        // Player at x = 100 on a 1,000-block wrapped map; a cell at x = 950 is 150 blocks away, not 850.
        CellView c = cell();
        c.x = 950f;
        c.z = 0f;
        WeatherSample s = sample();
        s.nearestCoreBlocks = 150f;
        String text = all(AtmosphereReadout.format(vitals(), null, null, null, s, List.of(c), List.of(),
                100, 0, 1_000));
        assertTrue(text.contains("centre 150 blocks away"), text);
    }

    @Test
    void aStaleSnapshotAddsOneLineAndAFreshOneAddsNone() {
        List<String> fresh = AtmosphereReadout.format(vitals(), controller(), day(), slice(), sample(),
                List.of(cell()), List.of(low()), 0, 0, 0, 0);
        assertEquals(11, fresh.size(), "a fresh snapshot adds no line");
        List<String> stale = AtmosphereReadout.format(vitals(), controller(), day(), slice(), sample(),
                List.of(cell()), List.of(low()), 0, 0, 0, 600);
        assertEquals(12, stale.size());
        assertTrue(stale.get(1).contains("Stale: the atmosphere has not advanced for 600 ticks (30.0 s)"), stale.get(1));
        assertEquals(fresh, AtmosphereReadout.format(vitals(), controller(), day(), slice(), sample(),
                List.of(cell()), List.of(low()), 0, 0, 0));
    }

    @Test
    void theQueryNamesTheDewPointTheCloudLayersAndTheNearestSystem() {
        String text = all(AtmosphereReadout.format(vitals(), controller(), day(), slice(), sample(),
                List.of(cell()), List.of(low()), 0, 0, 0));
        assertTrue(text.contains("dew point 9.8 C"), text);
        assertTrue(text.contains("low 40%") && text.contains("mid 10%") && text.contains("high "), text);
        assertTrue(text.contains("Nearest system: low"), text);
        assertTrue(text.contains("Nearest cell 7") && text.contains("ETA 20 s"), text);
        assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("forecast"), "no forecast");
    }

    @Test
    void slowFunnelsReportOneMotionAndKeepTheirTrack() {
        for (int kind : new int[]{VortexRec.KIND_TORNADO, VortexRec.KIND_BAND_TORNADO,
                VortexRec.KIND_WATERSPOUT, VortexRec.KIND_LANDSPOUT}) {
            VortexView v = new VortexView();
            v.kind = (byte) kind;
            v.id = 77;
            v.cx = 60;
            v.vmax = 50;
            v.carryX = -8;
            for (float travel : new float[]{0, -.2f, -Math.nextDown(.3f)}) {
                v.vx = travel;
                String line = AtmosphereReadout.vortexLines(List.of(v), 0, 0, 0, true).getFirst();
                assertTrue(line.startsWith("#77 ") && line.endsWith("60 blocks E, stationary."), line);
                assertFalse(line.contains("moving"), line);
            }
            v.vx = -.3f;
            assertTrue(AtmosphereReadout.vortexLine(v, 0, 0, 0).contains("moving W 0.3 m/s, closest"));
            v.vx = -.4f;
            assertTrue(AtmosphereReadout.vortexLine(v, 0, 0, 0).contains("moving W 0.4 m/s, closest 0 blocks"));
            v.vx = .7f;
            assertTrue(AtmosphereReadout.vortexLine(v, 0, 0, 0).endsWith("moving E 0.7 m/s, moving away."));
            v.vx = -12;
            assertTrue(AtmosphereReadout.vortexLine(v, 0, 0, 0).contains("moving W 12 m/s, closest"));
        }
    }

    @Test
    void landspoutHasItsOwnName() {
        VortexView v = new VortexView();
        v.kind = VortexRec.KIND_LANDSPOUT;
        v.vmax = 35;
        assertTrue(AtmosphereReadout.vortexLine(v, 0, 0, 0).startsWith("Landspout EF0"));
    }
}
