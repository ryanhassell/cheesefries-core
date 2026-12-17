package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vortex slot of the window packet (SEVERE-VORTICES 4, SV-1): the count at header byte 70 (byte 71 reserved and zero),
 * the caps (4 cyclones, 12 tornadoes), nearest-first order, the reaches (60 and 26 km), {@code size()} and the length check
 * including the slot, the unchanged version byte on the v2 channel, and a no-vortex packet decoding as before.
 */
class WindowCodecVortexTests {
    /** A planet big enough that the 60 km cyclone reach does not cover all of it: 100 x 100 cells of 2,048 blocks. */
    static final int G = 100;
    static final double CW = 2_048.0;
    static final int CENTRE = 50;

    static VortexRec rec(int id, int kind, double x, double z) {
        return new VortexRec(id, kind, 1, (float) x, (float) z, 4, -4, 100, kind == 0 ? 970 : 960, kind == 0 ? 3_800 : 0, 52,
                kind == 0 ? 150 : 0, 300, kind == 0 ? 48_000 : 2_700, 1_800, 61, 17, VortexRec.FLAG_OVER_WATER);
    }

    private static WeatherFrame frame(PlanetConfig.Topology topo, VortexRec... vortices) {
        byte[] grid = new byte[G * G * WeatherFrame.CELL_BYTES];
        new Random(847).nextBytes(grid);
        return new WeatherFrame(12, 1_200, 0x5EEDL, 0, 0, G, G, G, G, CW, topo, 1, 0.25f, 0.5f, grid, new CellRec[0],
                new SysRec[0], vortices, 0);
    }

    private static double centreBlock() {
        return (CENTRE + 0.5) * CW - G * CW / 2;
    }

    private static List<VortexRec> decoded(byte[] bytes) {
        return Arrays.asList(WindowCodec.decode(bytes).near().vortices());
    }

    // ---- format ----

    @Test
    void theHeaderStaysThePhaseOneHeaderAndOnlyTheWindowChannelChanges() throws IOException {
        assertEquals(1, WindowCodec.VERSION);
        assertEquals(72, WindowCodec.HEADER_BYTES);
        assertEquals(70, WindowCodec.VORTEX_COUNT_OFFSET);
        assertEquals(32, VortexRec.BYTES);
        assertEquals(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES + 3 * 32, WindowCodec.size(false, 0, 0, 3));
        assertEquals(WindowCodec.size(false, 2, 1, 0), WindowCodec.size(false, 2, 1), "the old overload is the empty slot");
        assertEquals(16, WeatherFrame.PACKET_MAX_VORTICES);
        // Only the combined checkout contains the Fabric channel registrations.
        Path src = Path.of("src/main/java/org/realisticworldgen/fabric/AtmospherePackets.java");
        if (Files.exists(src)) {
            String text = Files.readString(src, StandardCharsets.UTF_8);
            assertTrue(text.contains("\"atmosphere_window_v2\""));
            assertFalse(text.contains("\"atmosphere_window_v1\""));
            assertTrue(text.contains("\"atmosphere_point_v1\""));
        }
    }

    @Test
    void aPacketWithNoVortexIsAsBeforePlusAZeroCount() {
        WeatherFrame near = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED), CENTRE, CENTRE);
        byte[] bytes = WindowCodec.encode(near, null, WindowCodecTests.CLOCK);
        assertEquals(WindowCodec.size(false, 0, 0), bytes.length);
        assertEquals(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES, bytes.length, "no bytes were added");
        assertEquals(1, bytes[0], "version byte");
        assertEquals(0, bytes[70], "the count");
        assertEquals(0, bytes[71], "the reserved byte");
        assertEquals(0, WindowCodec.decode(bytes).near().vortices().length);
        assertArrayEquals(bytes, WindowCodec.encode(WindowCodec.decode(bytes).near(), null, WindowCodecTests.CLOCK));
    }

    @Test
    void theCountSitsAtByte70TheRecordsFollowTheSystemsAndSizeAndLengthCheckIncludeThem() {
        double c = centreBlock();
        VortexRec a = rec(10, 0, c + 1_000, c), b = rec(20, 1, c + 500, c + 500);
        WeatherFrame near = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED, a, b), CENTRE, CENTRE, true);
        assertEquals(2, near.vortices().length);
        byte[] bytes = WindowCodec.encode(near, null, WindowCodecTests.CLOCK);
        assertEquals(WindowCodec.size(false, 0, 0, 2), bytes.length);
        assertEquals(2, bytes[70]);
        assertEquals(0, bytes[71]);
        // The cyclone comes first (cyclones then tornadoes), at the end of the packet, after the near window.
        int at = WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES;
        assertEquals(10, ByteBuffer.wrap(bytes).getInt(at));
        assertEquals(20, ByteBuffer.wrap(bytes).getInt(at + 32));
        // The length check includes the slot: a packet one byte short or long, or with the count off by one, is refused.
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(Arrays.copyOf(bytes, bytes.length + 1)));
        byte[] more = bytes.clone();
        more[70] = 3;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(more));
        byte[] fewer = bytes.clone();
        fewer[70] = 1;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(fewer));
        byte[] reserved = bytes.clone();
        reserved[71] = 1;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(reserved), "byte 71 stays reserved");
    }

    @Test
    void theRecordsRoundTripAndComeBackSortedById() {
        double c = centreBlock();
        VortexRec a = rec(0x7000_0001, 0, c + 3_000, c - 1_000), b = rec(5, 2, c - 800, c + 900),
                d = rec(-77, 3, c + 100, c + 100), land = rec(88, 4, c + 200, c + 200);
        WeatherFrame near = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED, a, b, d, land), CENTRE, CENTRE, true);
        List<VortexRec> back = decoded(WindowCodec.encode(near, null, WindowCodecTests.CLOCK));
        assertEquals(List.of(d, b, a, land).stream().sorted(java.util.Comparator.comparingInt(VortexRec::idLow)).toList(), back);
        assertEquals(-77, back.get(0).idLow());
    }

    // ---- caps, order, reach ----

    @Test
    void atMostFourCyclonesAndTwelveTornadoesNearestFirst() {
        double c = centreBlock();
        List<VortexRec> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) all.add(rec(100 + i, 0, c + 1_000 * (i + 1), c));        // cyclones, 1 to 6 km out
        for (int i = 0; i < 20; i++) all.add(rec(200 + i, 1 + i % 3, c, c + 500 * (i + 1)));  // tornadoes, 0.5 to 10 km out
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, all.toArray(new VortexRec[0]));
        WeatherFrame near = WeatherFrame.packetWindow(f, CENTRE, CENTRE, true);
        assertEquals(16, near.vortices().length);
        byte[] bytes = WindowCodec.encode(near, null, WindowCodecTests.CLOCK);
        assertEquals(16, bytes[70]);
        List<VortexRec> back = decoded(bytes);
        assertEquals(4, back.stream().filter(VortexRec::isCyclone).count());
        assertEquals(12, back.stream().filter(v -> !v.isCyclone()).count());
        assertEquals(List.of(100, 101, 102, 103), back.stream().filter(VortexRec::isCyclone).map(VortexRec::idLow).sorted().toList(),
                "the four nearest cyclones");
        assertEquals(java.util.stream.IntStream.range(200, 212).boxed().toList(),
                back.stream().filter(v -> !v.isCyclone()).map(VortexRec::idLow).sorted().toList(), "the twelve nearest tornadoes");
        // The wire order is cyclones first, each group nearest first.
        ByteBuffer b = ByteBuffer.wrap(bytes);
        int at = WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES;
        for (int i = 0; i < 4; i++) assertEquals(100 + i, b.getInt(at + 32 * i));
        for (int i = 0; i < 12; i++) assertEquals(200 + i, b.getInt(at + 32 * (4 + i)));
        // The encoder enforces the same caps on a window that was not built by packetWindow.
        WeatherFrame cut = WeatherFrame.window(f, CENTRE, CENTRE, WeatherFrame.NEAR_RADIUS);
        assertEquals(26, cut.vortices().length, "the plain window keeps every record within its margins");
        byte[] direct = WindowCodec.encode(cut, null, WindowCodecTests.CLOCK);
        assertEquals(16, direct[70]);
        assertEquals(WindowCodec.size(false, 0, 0, 16), direct.length);
    }

    @Test
    void theReachesAre60KmForCyclonesAnd26KmForTornadoes() {
        double c = centreBlock();
        VortexRec inC = rec(1, 0, c + 59_000, c), outC = rec(2, 0, c, c - 61_000);
        VortexRec inT = rec(3, 1, c - 25_000, c), outT = rec(4, 2, c, c + 27_000);
        WeatherFrame near = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED, inC, outC, inT, outT), CENTRE,
                CENTRE, true);
        List<Integer> ids = Arrays.stream(near.vortices()).map(VortexRec::idLow).sorted().toList();
        assertEquals(List.of(1, 3), ids);
    }

    @Test
    void aPacketCarriesTheVorticesAliveAndTheCountByteIsZeroOtherwise() {
        // SV-20: the slot ships on, so the packet carries whatever vortices are alive; with none alive byte 70 is 0.
        assertTrue(VortexParams.ENABLED, "SV-20 ships the slot on");
        double c = centreBlock();
        WeatherFrame f = frame(PlanetConfig.Topology.BOUNDED, rec(1, 0, c + 100, c), rec(2, 1, c, c + 100));
        assertEquals(2, f.vortices().length, "the frame itself holds the records");
        WeatherFrame on = WeatherFrame.packetWindow(f, CENTRE, CENTRE);
        assertEquals(2, on.vortices().length, "the packet of the shipped build carries the vortices alive");
        byte[] withVortices = WindowCodec.encode(on, null, WindowCodecTests.CLOCK);
        assertEquals(2, withVortices[70], "the count byte is the number alive");
        WeatherFrame none = frame(PlanetConfig.Topology.BOUNDED);
        byte[] idle = WindowCodec.encode(WeatherFrame.packetWindow(none, CENTRE, CENTRE), null, WindowCodecTests.CLOCK);
        assertEquals(0, idle[70], "nothing alive: the count byte is 0");
        assertEquals(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES, idle.length);
        // the explicit switch still turns the slot off (the cost gate's idle baseline and the old tests rely on it)
        assertEquals(0, WeatherFrame.packetWindow(f, CENTRE, CENTRE, false).vortices().length);
    }

    @Test
    void aWrappedMapUsesTheMinimumImageForVortices() {
        double side = G * CW;
        int centre = 95;                              // 9 km from the east seam
        double cx = (centre + 0.5) * CW - side / 2;
        VortexRec across = rec(8, 1, -side / 2 + 3_000, cx - 100);           // just past the seam, 12 km from the centre
        WeatherFrame f = frame(PlanetConfig.Topology.WRAPPED, across);
        WeatherFrame near = WeatherFrame.packetWindow(f, centre, centre, true);
        assertEquals(1, near.vortices().length);
        VortexRec moved = near.vortices()[0];
        assertEquals(across.x() + side, moved.x(), 1.0, "moved by one map width so it sits beside the window");
        assertEquals(across.z(), moved.z(), 1e-3);
        assertEquals(across.withPosition(moved.x(), moved.z()), moved, "only the position changes");
        WeatherFrame bounded = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED, across), centre, centre, true);
        assertEquals(0, bounded.vortices().length, "a bounded map has no seam: it is out of reach");
    }

    // ---- refusals ----

    @Test
    void tooManyOfOneClassOrACorruptRecordIsRefused() {
        double c = centreBlock();
        VortexRec[] four = {rec(1, 0, c + 100, c), rec(2, 0, c + 200, c), rec(3, 0, c + 300, c), rec(4, 0, c + 400, c),
                rec(5, 1, c, c + 100)};
        byte[] bytes = WindowCodec.encode(WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED, four), CENTRE, CENTRE,
                true), null, WindowCodecTests.CLOCK);
        assertEquals(5, bytes[70]);
        assertEquals(5, WindowCodec.decode(bytes).near().vortices().length);
        int at = WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES;
        byte[] fiveCyclones = bytes.clone();
        fiveCyclones[at + 32 * 4 + 4] = 0;        // the tornado's kind byte becomes 0: five cyclones
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(fiveCyclones));
        byte[] badKind = bytes.clone();
        badKind[at + 4] = 9;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(badKind));
        byte[] badFlags = bytes.clone();
        badFlags[at + 31] = (byte) 0x80;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(badFlags));
        byte[] nan = bytes.clone();
        ByteBuffer.wrap(nan).putFloat(at + 6, Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(nan));
        byte[] seventeen = Arrays.copyOf(bytes, bytes.length + 12 * 32);
        seventeen[70] = 17;
        assertThrows(IllegalArgumentException.class, () -> WindowCodec.decode(seventeen), "more than 16 records");
    }

    @Test
    void aRecordWithANonFinitePositionIsDroppedOnEncode() {
        double c = centreBlock();
        VortexRec[] two = {rec(1, 1, c, c).withPosition(Float.NaN, 0f), rec(2, 1, c, c)};
        WeatherFrame f = new WeatherFrame(12, 1_200, 0x5EEDL, 42, 42, 17, 17, G, G, CW, PlanetConfig.Topology.BOUNDED, 1,
                0.25f, 0.5f, new byte[17 * 17 * WeatherFrame.CELL_BYTES], new CellRec[0], new SysRec[0], two, 0);
        byte[] bytes = WindowCodec.encode(f, null, WindowCodecTests.CLOCK);
        assertEquals(1, bytes[70]);
        assertEquals(1, WindowCodec.decode(bytes).near().vortices().length);
    }
}
