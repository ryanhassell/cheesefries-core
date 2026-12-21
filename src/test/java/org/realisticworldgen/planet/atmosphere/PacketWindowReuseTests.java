package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PacketWindowReuseTests {
    private static int index(int x, int n, boolean wrap) {
        return wrap ? Math.floorMod(x, n) : Math.clamp(x, 0, n - 1);
    }

    @Test
    void bothKindsOfWindowMatchScalarSamplingOnInteriorSeamsAndSmallGrids() {
        var random = new Random(847);
        for (var topology : PlanetConfig.Topology.values()) {
            boolean wrap = topology == PlanetConfig.Topology.WRAPPED;
            for (int w : new int[]{8, 17, 64}) {
                int h = topology == PlanetConfig.Topology.CUBE ? 6 * w : w;
                byte[] grid = new byte[w * h * WeatherFrame.CELL_BYTES];
                random.nextBytes(grid);
                var f = new WeatherFrame(17, 1700, 42, 0, 0, w, h, w, h, 1024, topology,
                        2, .125f, .75f, grid, new CellRec[0], new SysRec[0], WeatherFrame.NO_VORTICES, 3, .33);
                for (int x : new int[]{0, 7, 8, w / 2, w - 9, w - 8, w - 1}) {
                    for (int z : new int[]{0, w - 1, h / 2, h - 1}) {
                        for (int r : new int[]{0, 3, WeatherFrame.NEAR_RADIUS}) {
                            int n = 2 * r + 1;
                            byte[] expected = new byte[n * n * WeatherFrame.CELL_BYTES];
                            for (int i = 0; i < n * n; i++) {
                                int gx = index(x - r + i % n, w, wrap);
                                int gz = index(z - r + i / n, h, wrap);
                                System.arraycopy(grid, (gz * w + gx) * WeatherFrame.CELL_BYTES,
                                        expected, i * WeatherFrame.CELL_BYTES, WeatherFrame.CELL_BYTES);
                            }
                            check(f, WeatherFrame.window(f, x, z, r), expected, x - r, z - r, n);
                            if (r == WeatherFrame.NEAR_RADIUS) {
                                check(f, WeatherFrame.packetWindow(f, x, z), expected, x - r, z - r, n);
                            }
                        }
                    }
                }
                assertArrayEquals(grid, f.grid());
            }
        }
    }

    private static void check(WeatherFrame f, WeatherFrame window, byte[] expected, int ox, int oz, int size) {
        assertEquals(ox, window.originX);
        assertEquals(oz, window.originZ);
        assertEquals(size, window.cellsX);
        assertEquals(size, window.cellsZ);
        assertEquals(f.globalCellsX, window.globalCellsX);
        assertEquals(f.globalCellsZ, window.globalCellsZ);
        assertEquals(f.topology, window.topology);
        assertEquals(f.cellWidth, window.cellWidth);
        assertEquals(f.step, window.step);
        assertEquals(f.tick, window.tick);
        assertEquals(f.sourceId, window.sourceId);
        assertEquals(f.seasonPhase, window.seasonPhase);
        assertEquals(f.sunFrac, window.sunFrac);
        assertEquals(f.motionScale, window.motionScale);
        assertEquals(f.clamped, window.clamped);
        assertEquals(f.health, window.health);
        assertArrayEquals(expected, window.grid());
        window.grid()[0] ^= 1;
        assertArrayEquals(expected, window.grid());
    }

    @Test
    void ordinaryBoxAndPacketReachSelectIndependentlyFromTheFullFrame() {
        var cells = new CellRec[]{WindowCodecTests.cell(1, 20_000, 20_000),
                WindowCodecTests.cell(2, 500, 500)};
        var f = WindowCodecTests.frame(PlanetConfig.Topology.BOUNDED, 1, cells, new SysRec[0]);
        var box = WeatherFrame.window(f, 20, 20, WeatherFrame.NEAR_RADIUS);
        assertArrayEquals(cells, box.cells());
        var state = new WindowSchedule.State();
        var first = state.packetWindow(f, 20, 20);
        assertArrayEquals(new CellRec[]{cells[1]}, first.cells());
        state.sentWindow(first);
        assertArrayEquals(cells, state.packetWindow(f, 30, 30).cells());
        assertArrayEquals(first.cells(), new WindowSchedule.State().packetWindow(f, 20, 20).cells());
        assertArrayEquals(cells, f.cells());
    }
}
