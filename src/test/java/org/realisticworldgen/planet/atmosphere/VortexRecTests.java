package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The 32-byte vortex record (SEVERE-VORTICES 4, SV-1): size, layout, clamps, round trip, and the quantiser that fills it. */
class VortexRecTests {

    private static VortexRec sample() {
        return new VortexRec(0x1234_5678, VortexRec.KIND_TORNADO, 2, 1234.5f, -987.25f, -12, 33, 130, 960, 0, 97, 0, 400,
                2_700, 1_800, 255, 0, VortexRec.FLAG_COMMANDED | VortexRec.FLAG_TOUCHDOWN);
    }

    private static byte[] bytes(VortexRec r) {
        ByteBuffer b = ByteBuffer.allocate(VortexRec.BYTES);
        r.write(b);
        assertEquals(VortexRec.BYTES, b.position(), "write fills exactly the record");
        return b.array();
    }

    @Test
    void theRecordIs32BytesWithTheDocumentedOffsets() {
        assertEquals(32, VortexRec.BYTES);
        VortexRec r = new VortexRec(0x0A0B0C0D, 3, 7, 1.5f, -2.5f, -3, 4, 200, 0x1234, 0x5678, 99, 150, 0x0102, 0x0304,
                0x0506, 77, 66, 5);
        ByteBuffer b = ByteBuffer.wrap(bytes(r));
        assertEquals(0x0A0B0C0D, b.getInt(0));
        assertEquals(3, b.get(4));
        assertEquals(7, b.get(5));
        assertEquals(1.5f, b.getFloat(6));
        assertEquals(-2.5f, b.getFloat(10));
        assertEquals(-3, b.get(14));
        assertEquals(4, b.get(15));
        assertEquals(200, b.get(16) & 0xFF);
        assertEquals(0x1234, b.getShort(17) & 0xFFFF);
        assertEquals(0x5678, b.getShort(19) & 0xFFFF);
        assertEquals(99, b.get(21) & 0xFF);
        assertEquals(150, b.get(22) & 0xFF);
        assertEquals(0x0102, b.getShort(23) & 0xFFFF);
        assertEquals(0x0304, b.getShort(25) & 0xFFFF);
        assertEquals(0x0506, b.getShort(27) & 0xFFFF);
        assertEquals(77, b.get(29) & 0xFF);
        assertEquals(66, b.get(30) & 0xFF);
        assertEquals(5, b.get(31) & 0xFF);
    }

    @Test
    void roundTripIsExact() {
        VortexRec r = sample();
        assertEquals(r, VortexRec.read(ByteBuffer.wrap(bytes(r))));
        VortexRec moved = r.withPosition(-5f, 6f);
        assertEquals(-5f, moved.x());
        assertEquals(6f, moved.z());
        assertEquals(r.withPosition(r.x(), r.z()), r, "withPosition changes only the position");
        assertEquals(moved, VortexRec.read(ByteBuffer.wrap(bytes(moved))));
    }

    @Test
    void everyComponentIsClampedToItsWireRangeAndNeverThrows() {
        VortexRec hi = new VortexRec(1, 99, 999, 0f, 0f, 500, 500, 999, 99_999, 99_999, 999, 999, 99_999, 99_999, 99_999, 999,
                999, 999);
        assertEquals(4, hi.kind());
        assertEquals(255, hi.stage());
        assertEquals(127, hi.vx());
        assertEquals(127, hi.vz());
        assertEquals(255, hi.vmaxQ());
        assertEquals(65_535, hi.sizeQ());
        assertEquals(65_535, hi.outerQ());
        assertEquals(255, hi.dpQ());
        assertEquals(255, hi.shapeQ());
        assertEquals(65_535, hi.ageQ());
        assertEquals(65_535, hi.lifeQ());
        assertEquals(65_535, hi.baseYQ());
        assertEquals(255, hi.eyeQ());
        assertEquals(255, hi.phaseQ());
        assertEquals(255, hi.flags());
        VortexRec lo = new VortexRec(1, -4, -1, 0f, 0f, -500, -500, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1);
        assertEquals(0, lo.kind());
        assertEquals(-128, lo.vx());
        assertEquals(-128, lo.vz());
        assertEquals(0, lo.vmaxQ() + lo.sizeQ() + lo.outerQ() + lo.dpQ() + lo.shapeQ() + lo.ageQ() + lo.lifeQ() + lo.baseYQ()
                + lo.eyeQ() + lo.phaseQ() + lo.flags() + lo.stage());
    }

    @Test
    void aCorruptKindOrFlagBitIsRefusedOnRead() {
        byte[] good = bytes(sample());
        byte[] badKind = good.clone();
        badKind[4] = 5;
        assertThrows(IllegalArgumentException.class, () -> VortexRec.read(ByteBuffer.wrap(badKind)));
        byte[] badFlag = good.clone();
        badFlag[31] = 16;
        assertThrows(IllegalArgumentException.class, () -> VortexRec.read(ByteBuffer.wrap(badFlag)));
        assertArrayEquals(good, bytes(VortexRec.read(ByteBuffer.wrap(good))));
    }

    @Test
    void decodedValuesUseTheWireScales() {
        VortexRec r = sample();
        assertEquals(65.0, r.vmax(), 0);
        assertEquals(60.0, r.rc(), 0);
        assertEquals(48.5, r.deficitHpa(), 0);
        assertEquals(1_600L, r.ageTicks());
        assertEquals(10_800L, r.lifeTicks());
        assertEquals(1_800 / 8.0 - 64.0, r.baseY(), 0);
        assertEquals(1.0, r.funnelReach(), 0);
        assertTrue(r.commanded() && r.touchdown());
        assertFalse(r.anticyclonic() || r.overWater() || r.isCyclone());
    }

    @Test
    void theQuantiserFillsACycloneRecordFromTheProfiles() {
        TropicalCyclone c = new TropicalCyclone();
        c.id = 0x1_0000_0042L;
        c.x = 4_000.5;
        c.z = -12_000;
        c.vx = -3.1;
        c.vz = 1.2;
        c.vmax = 50;
        c.rmw = 970;
        c.b = 1.5;
        c.stage = TropicalCyclone.Stage.HURRICANE;
        c.age = 36_000;
        c.phi = 1.0;
        c.commanded = true;
        c.overWater = true;
        FrameQuantizer.Tally t = new FrameQuantizer.Tally();
        VortexRec r = FrameQuantizer.cycloneRecord(c, t);
        assertEquals(0, t.clamped);
        assertEquals(0x42, r.idLow(), "the low 32 bits of the id");
        assertEquals(VortexRec.KIND_CYCLONE, r.kind());
        assertEquals(TropicalCyclone.Stage.HURRICANE.ordinal(), r.stage());
        assertEquals(100, r.vmaxQ());
        assertEquals(970, r.sizeQ());
        assertEquals(150, r.shapeQ());
        assertEquals(104, r.dpQ(), "52.1 hPa at half-hPa steps");
        assertEquals(Math.round(HollandProfile.r17(50, 970, 1.5) / 2.0), r.outerQ());
        assertEquals(61, r.eyeQ(), "485 blocks at 8 blocks per step");
        assertEquals(VortexPhase.phaseQ(1.0), r.phaseQ());
        assertEquals(9_000, r.ageQ());
        assertEquals(48_000, r.lifeQ(), "the cyclone guard of 192,000 ticks in 4-tick steps");
        assertEquals(-12, r.vx());
        assertEquals(5, r.vz());
        assertEquals(VortexRec.FLAG_COMMANDED | VortexRec.FLAG_OVER_WATER, r.flags());
    }

    @Test
    void theQuantiserFillsATornadoRecordFromTheProfiles() {
        Tornado k = new Tornado();
        k.id = 77;
        k.kind = Tornado.Kind.WATERSPOUT;
        k.stage = Tornado.Stage.MATURE;
        k.x = 10;
        k.z = 20;
        k.v = 65;
        k.vPeak = 70;
        k.rc = 60;
        k.age = 400;
        k.life = 10_800;
        k.sense = -1;
        k.baseY = 200;
        k.funnelReach = 100.0 / 255.0;
        k.touchdown = true;
        FrameQuantizer.Tally t = new FrameQuantizer.Tally();
        VortexRec r = FrameQuantizer.tornadoRecord(k, t);
        assertEquals(0, t.clamped);
        assertEquals(VortexRec.KIND_WATERSPOUT, r.kind());
        assertEquals(Tornado.Stage.MATURE.ordinal(), r.stage());
        assertEquals(130, r.vmaxQ());
        assertEquals(960, r.sizeQ());
        assertEquals(60.0, r.rc(), 0);
        assertEquals(97, r.dpQ(), "48.6 hPa at half-hPa steps");
        assertEquals(0, r.outerQ() + r.shapeQ() + r.phaseQ(), "a tornado has no outer radius, shape or stored phase");
        assertEquals(100, r.ageQ());
        assertEquals(2_700, r.lifeQ());
        assertEquals(Math.round((200 + 64) / 0.125), r.baseYQ());
        assertEquals(100, r.eyeQ(), "the funnel reach times 255");
        assertEquals(VortexRec.FLAG_ANTICYCLONIC | VortexRec.FLAG_TOUCHDOWN, r.flags());
    }

    @Test
    void theQuantiserClampsAndCountsAnOutOfRangeVortex() {
        TropicalCyclone c = new TropicalCyclone();
        c.vmax = 200;
        c.rmw = 1_000;
        c.b = 1.5;
        FrameQuantizer.Tally t = new FrameQuantizer.Tally();
        VortexRec r = FrameQuantizer.cycloneRecord(c, t);
        assertEquals(255, r.vmaxQ());
        assertTrue(t.clamped > 0, "the clamp is counted");
        Tornado k = new Tornado();
        k.x = Double.NaN;
        FrameQuantizer.Tally t2 = new FrameQuantizer.Tally();
        VortexRec nan = FrameQuantizer.tornadoRecord(k, t2);
        assertTrue(Float.isFinite(nan.x()), "a non-finite position is replaced");
        assertTrue(t2.clamped > 0);
    }

    @Test
    void aStateWithoutVorticesGivesNoRecordsAndOnesWithThemAreSortedById() {
        AtmosState s = new AtmosState(5, 100, 4);
        assertEquals(0, FrameQuantizer.vortexRecords(s, new FrameQuantizer.Tally()).length);
        TropicalCyclone c = new TropicalCyclone();
        c.id = 900;
        c.vmax = 30;
        c.rmw = 1_000;
        c.b = 1.2;
        Tornado a = new Tornado(), b = new Tornado();
        a.id = 12;
        b.id = 4_000;
        s.cyclones.add(c);
        s.tornadoes.add(b);
        s.tornadoes.add(a);
        VortexRec[] out = FrameQuantizer.vortexRecords(s, new FrameQuantizer.Tally());
        assertEquals(3, out.length);
        assertEquals(12, out[0].idLow());
        assertEquals(900, out[1].idLow());
        assertEquals(4_000, out[2].idLow());
        assertEquals(VortexRec.KIND_CYCLONE, out[1].kind());
    }
}
