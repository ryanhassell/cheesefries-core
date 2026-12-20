package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class SeasonWindowMappingTests {
    private static final SeasonLocal.Cell GREEN = SeasonLocal.quantise(0, .96, .005, 9, .8, .2,
            false, false, true, false, .2, SeasonLaws.TEMPERATE, .25, 64);
    private static final SeasonLocal.Cell COLD = SeasonLocal.quantise(1.05, .04, .005, 1, .3, .1,
            true, true, false, false, .2, SeasonLaws.TEMPERATE, .25, 64);

    // Two diagonal land cells touch at the corner (gx, gz). The other two corners are sea.
    private static SeasonWindow coast(PlanetConfig.Size size, boolean wrapped, int gx, int gz, int dx, int dz) {
        int n = size.resolution;
        int radius = SeasonWindow.radius(10, size.side / (double) n);
        var b = SeasonWindow.bounds(gx + dx, gz + dz, radius, n, wrapped);
        var cells = new SeasonLocal.Cell[b.width() * b.height()];
        int i = (gz - b.originZ()) * b.width() + gx - b.originX();
        cells[i - b.width()] = GREEN;
        cells[i - 1] = COLD;
        return new SeasonWindow(size.side, n, wrapped, b.originX(), b.originZ(), b.width(), b.height(), 24000, cells);
    }

    @Test void recenteringTheWindowCannotChangeTheSameOakAtTheSameTick() {
        var size = PlanetConfig.Size.LARGE;
        var a = coast(size, false, 369, 372, 0, 0);
        var b = coast(size, false, 369, 372, -1, -1);
        var first = a.sample(-5130.5, 64, -4106.5);
        var second = b.sample(-5130.5, 64, -4106.5);
        assertEquals(FoliageTint.display(LeafPalettes.Species.OAK, first, 1, false),
                FoliageTint.display(LeafPalettes.Species.OAK, second, 1, false));
        assertEquals(first, second);
        assertTrue(first.flushed());
        assertEquals(FoliageTint.LeafStep.BASE, FoliageTint.display(LeafPalettes.Species.OAK, first, 1, false).step());
    }

    @Test void equalVotesCountAsHalfWithoutMovingTheBoundaryByOneBlock() {
        for (var size : PlanetConfig.Size.values()) {
            int mid = size.resolution / 2;
            var window = coast(size, false, mid, mid, 0, 0);
            for (int i = -15; i < 15; i++) {
                double x = i + .5;
                var tie = window.sample(x, 64, x);
                assertTrue(tie.frost() && tie.flushed(), size + " at " + x);
                var left = window.sample(x - 1, 64, x);
                var right = window.sample(x + 1, 64, x);
                assertTrue(left.frost() && !left.flushed());
                assertTrue(!right.frost() && right.flushed());
            }
        }
    }

    @Test void inlandBlendTracksDistanceAndKeepsTheLocalSamplingContract() {
        for (var size : PlanetConfig.Size.values()) {
            int n = size.resolution;
            var cells = new SeasonLocal.Cell[16];
            for (int i = 0; i < cells.length; i++) cells[i] = i % 4 < 2 ? COLD : GREEN;
            var w = new SeasonWindow(size.side, n, false, n / 2 - 2, n / 2 - 2, 4, 4, 24000, cells);
            for (double x : new double[] {-5.5, 5.5}) {
                var land = w.sample(x, 64, 12.5);
                double fraction = 0.5 + x * n / size.side;
                assertEquals(COLD.tWeek() + (GREEN.tWeek() - COLD.tWeek()) * fraction, land.tWeek(), 1e-10);
                assertEquals(x < 0, land.frost());
                assertEquals(x > 0, land.flushed());
                var local = SeasonLocal.sample(w, x - w.originBlockX(), 12.5 - w.originBlockZ(), 64);
                assertEquals(land.tWeek(), local.tWeek(), 1e-10);
            }
        }
    }

    @Test void boundedWindowsRemainClippedAtTheMapEdge() {
        for (var size : PlanetConfig.Size.values()) {
            int n = size.resolution;
            var b = SeasonWindow.bounds(0, 0, 3, n, false);
            var cells = new SeasonLocal.Cell[b.width() * b.height()];
            java.util.Arrays.fill(cells, GREEN);
            var w = new SeasonWindow(size.side, n, false, 0, 0, b.width(), b.height(), 24000, cells);
            double edge = -size.side * 0.5;
            assertSame(GREEN, w.nearestCell(edge + .5, edge + .5));
            assertNull(w.nearestCell(edge - .5, edge + .5));
            assertNull(w.sample(edge - w.cellBlocks(), 64, edge + .5));
        }
    }

    @Test void wrappedCopiesAgreeAtTheSeamAndDistantCellsStayUnknown() {
        var size = PlanetConfig.Size.LARGE;
        double edge = size.side / 2.0;
        var a = coast(size, true, 0, 3, 0, 0);
        var b = coast(size, true, size.resolution, 3, -1, 1);
        for (int i = -15; i < 15; i++) {
            double x = -edge + i + .5, z = x + 1024;
            assertEquals(a.sample(x, 64, z), b.sample(x + size.side, 64, z - size.side));
        }
        assertSame(GREEN, a.nearestCell(edge + .5, -edge + 1023.5));
        assertSame(COLD, a.nearestCell(edge - .5, -edge + 1024.5));
        assertNull(a.nearestCell(0, 0));
        assertNull(a.sample(0, 64, 0));
    }
}
