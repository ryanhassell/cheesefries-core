package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** A shared frame must show the same storm when the next pair replaces the previous one (T22). */
class SlowCellBoundaryTests {
    private final AtmosStatics terrain = AtmosTestPlanets.boundedStatics();
    private final RegionalStorms storms = new RegionalStorms();
    private final AtmosDiagnostics air = new AtmosDiagnostics(terrain.count());
    private final AtmosState state = new AtmosState(1, 100, terrain.count());

    SlowCellBoundaryTests() {
        var cell = SamplerTestFrames.storm(7, 0, 0, -.25, .25);
        cell.water = cell.peakWater = 1_000_000;
        state.cells.add(cell);
        Arrays.fill(state.ts, 15);
        Arrays.fill(air.tDay, 15);
        Arrays.fill(air.rainFrac, 1);
        Arrays.fill(air.rh, .8f);
        Arrays.fill(air.cape, 1200);
        Arrays.fill(air.lcl, 30);
        Arrays.fill(air.el, 260);
        Arrays.fill(air.hMeanY, 63);
        air.motionScale = .33;
    }

    private WeatherFrame advance(float steer) {
        Arrays.fill(air.steerX, -steer);
        Arrays.fill(air.steerZ, steer);
        var input = new StepInput(state.step, 100, state.step * 100, List.of(), false, air.motionScale);
        storms.advance(terrain, 847, input, state, air, new ArrayList<>());
        state.step++;
        return FrameQuantizer.build(state, air, terrain.grid(), 847, .25f, .25f, 0);
    }

    private static WeatherFrame packet(WeatherFrame f) {
        var near = WeatherFrame.packetWindow(f, f.globalCellsX / 2, f.globalCellsZ / 2);
        var bytes = WindowCodec.encode(near, null, new WindowCodec.Clock(0, f.tick, 1));
        return WindowCodec.decode(bytes, f.motionScale()).near();
    }

    private static CellView view(WeatherFrame a, WeatherFrame b, long tick) {
        var out = new ArrayList<CellView>();
        WeatherSampler.cells(a, b, 0, 0, 2000, tick, out);
        return out.getFirst();
    }

    private static void checkBoundary(WeatherFrame a, WeatherFrame b, WeatherFrame c) {
        var before = view(a, b, b.tick);
        var after = view(b, c, b.tick);
        var rainBefore = WeatherSampler.sample(a, b, 900, 64, -900, 63, b.tick, null);
        var rainAfter = WeatherSampler.sample(b, c, 900, 64, -900, 63, b.tick, null);
        double x = before.ringX + before.ringRadius;
        var windBefore = WeatherSampler.sample(a, b, x, 64, before.ringZ, 63, b.tick, null);
        var windAfter = WeatherSampler.sample(b, c, x, 64, before.ringZ, 63, b.tick, null);
        assertTrue(before.ringStrength > 1);
        assertAll(
                () -> assertEquals(before.anvilDirX, after.anvilDirX, 1e-6),
                () -> assertEquals(before.anvilDirZ, after.anvilDirZ, 1e-6),
                () -> assertEquals(before.ringX, after.ringX, .001),
                () -> assertEquals(before.ringZ, after.ringZ, .001),
                () -> assertEquals(rainBefore.rainIntensity, rainAfter.rainIntensity, 1e-6),
                () -> assertEquals(windBefore.windX, windAfter.windX, 1e-5),
                () -> assertEquals(windBefore.windZ, windAfter.windZ, 1e-5));
    }

    @Test void speedingUpPastTheVelocityRoundingThresholdKeepsTheSharedEndpoint() {
        var a = advance(.25f);
        var b = advance(.25f);
        var c = advance(1);
        assertEquals(0, b.cells[0].vx());
        assertEquals(-1, c.cells[0].vx());
        checkBoundary(a, b, c);
    }

    @Test void turningInsideTheZeroBinKeepsTheSharedPacketEndpoint() {
        var a = packet(advance(.25f));
        var b = packet(advance(.25f));
        var c = packet(advance(-3));
        assertEquals(0, b.cells[0].vx());
        assertEquals(0, c.cells[0].vx());
        assertTrue(a.cells[0].x() > b.cells[0].x() && c.cells[0].x() > b.cells[0].x());
        checkBoundary(a, b, c);
    }
}
