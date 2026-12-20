package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class VortexBoundaryTests {
    private static WeatherFrame frame(int step, boolean wrapped, boolean cyclone) {
        var grid = new AtmosGrid(1, 64, 1024, 8, 65_536,
                wrapped ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED);
        var s = new AtmosState(step, 100, grid.count());
        double x = step == 1 ? 32_718 : wrapped ? -32_743 : 32_793;
        if (cyclone) {
            var c = new TropicalCyclone();
            c.id = 8;
            c.x = x;
            c.vx = 15;
            c.vmax = 60;
            c.rmw = 1_000;
            c.b = 1.2;
            s.cyclones.add(c);
        } else {
            var t = new Tornado();
            t.id = 7;
            t.x = x;
            t.vx = 15;
            t.v = 38;
            t.rc = 60;
            t.age = 1_000 + 100L * step;
            t.life = 12_000;
            s.tornadoes.add(t);
        }
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = 1;
        return FrameQuantizer.build(s, d, grid, 847, .2f, .3f, 0);
    }

    private static double wind(WeatherFrame a, WeatherFrame b, double x) {
        var sample = WeatherSampler.sample(a, b, x, 65, 0, 63, 200, null, new WeatherSample());
        return Math.hypot(sample.windX, sample.windZ);
    }

    @Test
    void onlyWrappedMapsCarryAnEastboundStormAcrossTheWestEdge() {
        for (boolean wrapped : new boolean[]{false, true}) for (boolean cyclone : new boolean[]{false, true}) {
            var a = frame(1, wrapped, cyclone);
            var b = frame(2, wrapped, cyclone);
            var out = new ArrayList<VortexView>();
            for (int tick = 100; tick <= 200; tick++) {
                WeatherSampler.vortices(a, b, 0, 0, 50_000, tick, out);
                double x = 32_718 + .75 * (tick - 100);
                if (wrapped && x >= 32_768) x -= 65_536;
                assertEquals(x, out.getFirst().x, .001, "tick " + tick);
            }
            double west = wind(a, b, -32_743);
            assertTrue(wind(a, b, 32_740) > 0);
            if (wrapped) assertTrue(west > 0);
            else assertEquals(0, west);
            assertEquals(west, wind(WeatherFrame.packetWindow(a, 0, 32, true),
                    WeatherFrame.packetWindow(b, 0, 32, true), -32_743), .001);
        }
    }

    @Test
    void boundedEyewallTowersStayInTheHalo() {
        var towers = new ArrayList<CellView>();
        var f = frame(1, false, true);
        WeatherSampler.cells(f, f, 32_718, 0, 1_100, 100, towers);
        assertTrue(towers.stream().anyMatch(t -> t.x > 32_768));
        assertTrue(towers.stream().allMatch(t -> Math.abs(t.x - 32_718) <= 1_100));
    }
}
