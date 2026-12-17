package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2-2: the window and point packet codec. A packet window decodes to exactly the frame {@link WeatherFrame#window} cut
 * (grid bytes, geometry, records), sizes are the plan's, nothing non-finite is written, a malformed packet is refused, and
 * the cell and system caps keep the nearest records.
 */
class WindowCodecTests {
    static final int N = 40;
    static final double W = 1024.0;
    static final WindowCodec.Clock CLOCK = new WindowCodec.Clock(123_456L, 7_890_123L, 1f);

    static CellRec cell(int id, double x, double z) {
        return new CellRec(id, (float) x, (float) z, 3, -2, 1500, 9, 100, 80, 120, 16, 2200, 70, 40, 12, 2, 33, 900, 50, 60);
    }

    static SysRec sys(int id, double x, double z) {
        return new SysRec(id, (float) x, (float) z, 7, -3, 9_500, -40, 12, 0, 0, 5_000, 20_000);
    }

    static WeatherFrame frame(PlanetConfig.Topology topo, long step, CellRec[] cells, SysRec[] systems) {
        byte[] grid = new byte[N * N * WeatherFrame.CELL_BYTES];
        new Random(847).nextBytes(grid);
        return new WeatherFrame(step, step * 100, 0x5EED_0847L, 0, 0, N, N, N, N, W, topo, 1, 0.25f, 0.5f, grid,
                cells, systems, 0);
    }

    /** Near-centre block of global cell 20: (512, 512). */
    static double bx(int g) {
        return (g + 0.5) * W - N * W / 2;
    }

    @Test
    void sizesAreThePlans() {
        assertEquals(72, WindowCodec.HEADER_BYTES);
        assertEquals(5_491, WindowCodec.NEAR_BYTES);
        assertEquals(1_183, WindowCodec.FAR_BYTES);
        assertEquals(32, CellRec.BYTES);
        assertEquals(24, SysRec.BYTES);
        assertEquals(56, WindowCodec.POINT_BYTES);
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, 12, new CellRec[] {cell(1, 0, 0)}, new SysRec[] {sys(2, 0, 0)});
        WeatherFrame near = WeatherFrame.packetWindow(f, 20, 20);
        assertEquals(72 + 5_491 + 32 + 24, WindowCodec.encode(near, null, CLOCK).length);
        assertEquals(72 + 5_491 + 1_183 + 32 + 24, WindowCodec.encode(near, FarWindow.of(f, 20, 20), CLOCK).length);
        assertEquals(17, near.cellsX());
        assertEquals(17, near.cellsZ());
    }

    @Test
    void roundTripEqualsTheWindowByteForByte() {
        for (var topo : new PlanetConfig.Topology[] {PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            CellRec[] cells = {cell(40, bx(20) + 3_000, bx(20) - 2_000), cell(5, bx(18), bx(22)), cell(77, bx(25), bx(20))};
            SysRec[] systems = {sys(9, bx(20) + 30_000, bx(20)), sys(3, bx(15), bx(24))};
            WeatherFrame f = frame(topo, 4_321, cells, systems);
            WeatherFrame cut = WeatherFrame.window(f, 20, 20, 8);
            WeatherFrame near = WeatherFrame.packetWindow(f, 20, 20);
            assertArrayEquals(cut.grid(), near.grid());
            FarWindow far = FarWindow.of(f, 20, 20);
            WindowCodec.Window d = WindowCodec.decode(WindowCodec.encode(near, far, CLOCK));
            WeatherFrame g = d.near();
            assertArrayEquals(cut.grid(), g.grid(), "the grid is the window's, byte for byte");
            assertEquals(cut.step(), g.step());
            assertEquals(cut.tick(), g.tick());
            assertEquals(cut.sourceId(), g.sourceId());
            assertEquals(cut.originX(), g.originX());
            assertEquals(cut.originZ(), g.originZ());
            assertEquals(cut.globalCellsX(), g.globalCellsX());
            assertEquals(cut.globalCellsZ(), g.globalCellsZ());
            assertEquals(cut.cellWidth(), g.cellWidth());
            assertEquals(topo, g.topology());
            assertEquals(cut.health(), g.health());
            assertEquals(cut.seasonPhase(), g.seasonPhase());
            assertEquals(cut.sunFrac(), g.sunFrac());
            assertArrayEquals(near.cells(), g.cells());
            assertArrayEquals(near.systems(), g.systems());
            assertEquals(3, g.cells().length);
            assertEquals(far, d.far());
            assertEquals(CLOCK, d.clock());
            // Decoding without a far window.
            assertNull(WindowCodec.decode(WindowCodec.encode(near, null, CLOCK)).far());
        }
    }

    @Test
    void farWindowIsTheFrameSampledAtFourTimesTheSpacing() {
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, 7, new CellRec[0], new SysRec[0]);
        FarWindow far = FarWindow.of(f, 2, 37);
        assertEquals(13 * 13 * 7, far.data().length);
        for (int j = 0; j < 13; j++) {
            for (int i = 0; i < 13; i++) {
                int gx = Math.clamp(far.globalX(i), 0, N - 1), gz = Math.clamp(far.globalZ(j), 0, N - 1);
                int src = f.index(gx, gz), idx = j * 13 + i;
                assertEquals(2 + 4 * (i - 6), far.globalX(i));
                assertEquals(f.value(src, WeatherFrame.Field.CLOUD_LOW), far.value(idx, FarWindow.Field.CLOUD_LOW));
                assertEquals(f.value(src, WeatherFrame.Field.CLOUD_HIGH), far.value(idx, FarWindow.Field.CLOUD_HIGH));
                assertEquals(f.value(src, WeatherFrame.Field.PRECIP), far.value(idx, FarWindow.Field.PRECIP));
                assertEquals(f.value(src, WeatherFrame.Field.LCL), far.value(idx, FarWindow.Field.LCL));
                assertEquals(f.value(src, WeatherFrame.Field.CLOUD_MID), far.value(idx, FarWindow.Field.CLOUD_MID));
                assertEquals(f.value(src, WeatherFrame.Field.H_MEAN_Y), far.value(idx, FarWindow.Field.H_MEAN_Y),
                        "hMeanY is the int16 of the frame");
            }
        }
        // A wrapped map wraps instead of clamping.
        WeatherFrame w = frame(PlanetConfig.Topology.WRAPPED, 7, new CellRec[0], new SysRec[0]);
        FarWindow wf = FarWindow.of(w, 1, 1);
        int src = w.index(Math.floorMod(1 - 24, N), Math.floorMod(1 - 24, N));
        assertEquals(w.value(src, WeatherFrame.Field.H_MEAN_Y), wf.value(0, FarWindow.Field.H_MEAN_Y));
    }

    @Test
    void capsKeepTheNearestRecordsAndTheWireOrderIsNearestFirst() {
        CellRec[] cells = new CellRec[160];
        for (int i = 0; i < cells.length; i++) cells[i] = cell(1_000 + i, bx(20) + 100 * i + 50, bx(20));
        SysRec[] systems = new SysRec[12];
        for (int i = 0; i < systems.length; i++) systems[i] = sys(2_000 + i, bx(20) - 1_000 * i - 10, bx(20));
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, 3, cells, systems);
        WeatherFrame near = WeatherFrame.packetWindow(f, 20, 20);
        assertEquals(128, near.cells().length);
        assertEquals(8, near.systems().length);
        for (CellRec c : near.cells()) assertTrue(c.idLow() < 1_128, "only the 128 nearest remain: " + c.idLow());
        for (SysRec s : near.systems()) assertTrue(s.idLow() < 2_008);
        byte[] bytes = WindowCodec.encode(near, null, CLOCK);
        ByteBuffer b = ByteBuffer.wrap(bytes);
        b.position(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES);
        int previous = Integer.MIN_VALUE;
        for (int i = 0; i < 128; i++) {
            int id = b.getInt(b.position());
            assertTrue(id > previous, "nearest first");
            previous = id;
            b.position(b.position() + CellRec.BYTES);
        }
        assertEquals(1_000, ByteBuffer.wrap(bytes).getInt(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES));
        // A frame handed to the codec uncapped is capped there too.
        WeatherFrame cut = WeatherFrame.window(f, 20, 20, 8);
        assertEquals(WindowCodec.size(false, 128, 8), WindowCodec.encode(cut, null, CLOCK).length);
    }

    @Test
    void fullWindowFitsTheTransportBudgetAndRoundTripsAllRecords() {
        CellRec[] cells = new CellRec[128];
        SysRec[] systems = new SysRec[8];
        VortexRec[] vortices = new VortexRec[16];
        Arrays.setAll(cells, i -> cell(1000 + i, bx(20) - i * 100, bx(20)));
        Arrays.setAll(systems, i -> sys(2000 + i, bx(20), bx(20) + i * 200));
        Arrays.setAll(vortices, i -> WindowCodecVortexTests.rec(3000 + i, i < 4 ? 0 : 1, bx(20) + i, bx(20)));
        WeatherFrame f = new WeatherFrame(3, 300, 5, 0, 0, N, N, N, N, W, PlanetConfig.Topology.BOUNDED,
                1, 0.25f, 0.5f, new byte[N * N * WeatherFrame.CELL_BYTES], cells, systems, vortices, 0);
        WeatherFrame near = WeatherFrame.packetWindow(f, 20, 20, true);
        byte[] bytes = WindowCodec.encode(near, FarWindow.of(f, 20, 20), CLOCK);
        assertEquals(11_546, bytes.length);
        assertTrue(bytes.length <= 16_384);
        var decoded = WindowCodec.decode(bytes);
        assertArrayEquals(cells, decoded.near().cells());
        assertArrayEquals(systems, decoded.near().systems());
        assertArrayEquals(vortices, decoded.near().vortices());
        assertArrayEquals(bytes, WindowCodec.encode(decoded.near(), decoded.far(), decoded.clock()));
        bytes[4] = (byte) 129;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(Arrays.copyOf(bytes, bytes.length + CellRec.BYTES)));
    }

    @Test
    void recordsBeyondTheirReachAreLeftOut() {
        CellRec[] cells = {cell(1, bx(20) + 25_000, bx(20)), cell(2, bx(20) + 27_000, bx(20))};
        SysRec[] systems = {sys(3, bx(20) + 59_000, bx(20)), sys(4, bx(20) + 61_000, bx(20))};
        WeatherFrame near = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED, 3, cells, systems), 20, 20);
        assertEquals(1, near.cells().length);
        assertEquals(1, near.cells()[0].idLow());
        assertEquals(1, near.systems().length);
        assertEquals(3, near.systems()[0].idLow());
    }

    @Test
    void wrappedMapRecordsAcrossTheSeamTakeTheMinimumImage() {
        double side = N * W;
        CellRec across = cell(8, bx(0) + side - 3_000, bx(0));
        WeatherFrame f = frame(PlanetConfig.Topology.WRAPPED, 3, new CellRec[] {across}, new SysRec[0]);
        WeatherFrame near = WeatherFrame.packetWindow(f, 0, 0);
        assertEquals(1, near.cells().length, "3 km across the seam is near, though 37 km away by plain distance");
        assertEquals(bx(0) - 3_000, near.cells()[0].x(), 0.5);
        assertEquals(bx(0), near.cells()[0].z(), 0.5);
        // The same cell on a bounded map is out of reach.
        WeatherFrame b = frame(PlanetConfig.Topology.BOUNDED, 3, new CellRec[] {across}, new SysRec[0]);
        assertEquals(0, WeatherFrame.packetWindow(b, 0, 0).cells().length);
    }

    @Test
    void nonFiniteAndOutOfRangeValuesAreNeverWritten() {
        CellRec[] cells = {cell(1, Double.NaN, 0), cell(2, 0, Double.POSITIVE_INFINITY), cell(3, 10, 10)};
        SysRec[] systems = {sys(4, Float.NaN, 0), sys(5, 10, 10)};
        WeatherFrame f = new WeatherFrame(5, 500, 1L, 0, 0, N, N, N, N, W, PlanetConfig.Topology.BOUNDED, 0,
                Float.NaN, Float.POSITIVE_INFINITY, new byte[N * N * WeatherFrame.CELL_BYTES], cells, systems, 0);
        WeatherFrame near = WeatherFrame.packetWindow(f, 20, 20);
        assertEquals(1, near.cells().length, "records with no finite position are not packet material");
        assertEquals(1, near.systems().length);
        var raw = new WindowCodec.Clock(1, 2, Float.NaN);
        WindowCodec.Window d = WindowCodec.decode(WindowCodec.encode(near, null, raw));
        assertEquals(0f, d.near().seasonPhase());
        assertEquals(0f, d.near().sunFrac());
        assertEquals(1f, d.clock().clockRate(), "a NaN clock rate reads as 1");
        assertEquals(WindowCodec.MAX_RATE,
                WindowCodec.decode(WindowCodec.encode(near, null, new WindowCodec.Clock(1, 2, 1e9f))).clock().clockRate());
        assertEquals(0f,
                WindowCodec.decode(WindowCodec.encode(near, null, new WindowCodec.Clock(1, 2, -5f))).clock().clockRate());
        // Even a hand-built encode of NaN-position records through the codec drops them.
        WeatherFrame hand = new WeatherFrame(5, 500, 1L, 12, 12, 17, 17, N, N, W, PlanetConfig.Topology.BOUNDED, 0, 0f, 0f,
                new byte[WindowCodec.NEAR_BYTES], cells, systems, 0);
        assertEquals(WindowCodec.size(false, 1, 1), WindowCodec.encode(hand, null, CLOCK).length);
    }

    @Test
    void framesThatDoNotFitTheWireAreRefused() {
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, 3, new CellRec[0], new SysRec[0]);
        assertThrows(IllegalArgumentException.class,
                () -> WindowCodec.encode(WeatherFrame.window(f, 20, 20, 4), null, CLOCK), "a 9 x 9 window");
        WeatherFrame near = WeatherFrame.packetWindow(f, 20, 20);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.encode(near, FarWindow.of(f, 21, 20), CLOCK),
                "a far window off the near centre");
        WeatherFrame huge = new WeatherFrame(3, 300, 1L, 0, 0, 17, 17, 70_000, 70_000, W, PlanetConfig.Topology.BOUNDED, 0,
                0f, 0f, new byte[WindowCodec.NEAR_BYTES], new CellRec[0], new SysRec[0], 0);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.encode(huge, null, CLOCK));
    }

    @Test
    void malformedPacketsAreRefused() {
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, 3, new CellRec[] {cell(1, 0, 0)}, new SysRec[0]);
        byte[] good = WindowCodec.encode(WeatherFrame.packetWindow(f, 20, 20), FarWindow.of(f, 20, 20), CLOCK);
        assertNotNull(WindowCodec.decode(good));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(null));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(Arrays.copyOf(good, 50)));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(Arrays.copyOf(good, good.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(Arrays.copyOf(good, good.length + 1)));
        for (int[] patch : new int[][] {{0, 2}, {1, 0x82}, {3, 9}, {4, 129}, {5, 9}, {71, 1}}) {
            byte[] bad = good.clone();
            bad[patch[0]] = (byte) patch[1];
            assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(bad), "patch at " + patch[0]);
        }
        byte[] nan = good.clone();
        ByteBuffer.wrap(nan).putFloat(66, Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(nan), "a NaN clock rate");
        byte[] sun = good.clone();
        ByteBuffer.wrap(sun).putFloat(46, 1.5f);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(sun), "a sun fraction over 1");
        byte[] width = good.clone();
        ByteBuffer.wrap(width).putDouble(34, 0.0);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(width), "a zero cell width");
        byte[] cellNan = good.clone();
        ByteBuffer.wrap(cellNan).putFloat(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES + WindowCodec.FAR_BYTES + 4,
                Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(cellNan), "a NaN cell position");
    }

    @Test
    void pointRoundTripsAndStaysFinite() {
        var p = new WindowCodec.Point(0x1234_5678, 2, 1_234, CLOCK, true, 1.75f, 0.5f, 0.25f, 1f, true, 0.4f, -3.5f, 9.25f,
                -123_456, 7_654_321);
        byte[] bytes = WindowCodec.encodePoint(p);
        assertEquals(56, bytes.length);
        var d = WindowCodec.decodePoint(bytes);
        assertEquals(p.sourceIdLow(), d.sourceIdLow());
        assertEquals(p.health(), d.health());
        assertEquals(1_234, d.staleTicks());
        assertEquals(-123_456, d.blockX());
        assertEquals(7_654_321, d.blockZ());
        assertEquals(CLOCK, d.clock());
        assertTrue(d.surfaceValid() && d.sampleValid());
        assertEquals(1.75f, d.windFactor());
        assertEquals(0.5f, d.groundMoisture(), 1 / 255f);
        assertEquals(0.25f, d.nearbyWater(), 1 / 255f);
        assertEquals(1f, d.skyView());
        assertEquals(0.4f, d.rainIntensity());
        assertEquals(-3.5f, d.windX());
        assertEquals(9.25f, d.windZ());
        var bad = new WindowCodec.Point(1, 0, 0, new WindowCodec.Clock(1, 2, Float.NaN), false, Float.NaN, Float.NaN, 7f,
                -2f, false, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0, 0);
        var e = WindowCodec.decodePoint(WindowCodec.encodePoint(bad));
        assertEquals(1f, e.windFactor(), "a non-finite wind factor reads as neutral");
        assertEquals(0f, e.groundMoisture());
        assertEquals(1f, e.nearbyWater(), "out of range clamps");
        assertEquals(0f, e.skyView());
        assertEquals(0f, e.rainIntensity());
        assertEquals(0f, e.windX());
        assertEquals(0f, e.windZ());
        assertEquals(1f, e.clock().clockRate());
        assertFalse(e.surfaceValid());
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decodePoint(Arrays.copyOf(bytes, 55)));
        byte[] flags = bytes.clone();
        flags[1] = 4;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decodePoint(flags));
        byte[] nan = bytes.clone();
        ByteBuffer.wrap(nan).putFloat(32, Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decodePoint(nan));
    }

    @Test
    void pointStaleTicksClampToTheU16AndNeverGoNegative() {
        var base = new WindowCodec.Point(1, 3, 0, CLOCK, true, 1f, 0f, 0f, 1f, true, 0f, 0f, 0f, 5, -6);
        for (int[] c : new int[][] {{0, 0}, {65_535, 65_535}, {65_536, 65_535}, {2_000_000_000, 65_535}, {-5, 0}}) {
            var p = new WindowCodec.Point(base.sourceIdLow(), base.health(), c[0], base.clock(), true, 1f, 0f, 0f, 1f, true, 0f,
                    0f, 0f, 5, -6);
            assertEquals(c[1], WindowCodec.decodePoint(WindowCodec.encodePoint(p)).staleTicks(), "stale " + c[0]);
        }
        byte[] bytes = WindowCodec.encodePoint(base);
        assertEquals(5, ByteBuffer.wrap(bytes).getInt(48), "blockX at 48");
        assertEquals(-6, ByteBuffer.wrap(bytes).getInt(52), "blockZ at 52");
        assertEquals(3, bytes[5], "health at 5");
    }

    @Test
    void globalCellLookupMatchesTheBlockMapping() {
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, 3, new CellRec[0], new SysRec[0]);
        for (int g = 0; g < N; g++) {
            assertEquals(g, f.globalColumnOf(f.blockX(g)));
            assertEquals(g, f.globalRowOf(f.blockZ(g) + 100));
        }
        assertEquals(0, f.globalColumnOf(-1e9));
        assertEquals(N - 1, f.globalColumnOf(1e9));
        WeatherFrame w = frame(PlanetConfig.Topology.WRAPPED, 3, new CellRec[0], new SysRec[0]);
        assertEquals(Math.floorMod(-3, N), w.globalColumnOf(w.blockX(-3)));
    }
}
