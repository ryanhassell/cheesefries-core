package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The save codec (task T20): a round trip gives an identical digest, identical ledger arrays and retained slices, and the
 * same step input, journal and counters; a flipped byte is a CRC mismatch, a short array is truncated, another source is
 * refused, and random or mutated bytes never throw. Run on the 8,192-block test planet (16 x 16 atmos cells).
 */
class AtmosCodecTests {
    private static final long SOURCE = 77L;

    private static AtmosStatics bounded() { return AtmosTestPlanets.boundedStatics(); }

    private static PrecipitationLedger ledger(AtmosStatics st, int keep) {
        float[] h = new float[st.modelCount()];
        var model = st.topology().wrapped() ? AtmosTestPlanets.wrapped() : AtmosTestPlanets.bounded();
        for (int m = 0; m < h.length; m++) h[m] = model.height(m);
        return new PrecipitationLedger(st, h, 0L, keep);
    }

    /** A ledger that has closed a slice, holds an open one, watches cells and has a consumer that acknowledged one slice. */
    private static PrecipitationLedger busyLedger(AtmosStatics st) {
        PrecipitationLedger led = ledger(st, 6);
        led.register("hydrology", 0L);
        led.register("save", 0L);
        for (int k = 0; k < 26; k++) {
            AtmosState s = new AtmosState(k, 100, st.count());
            for (int i = 0; i < s.count(); i++) {
                s.ts[i] = (float) (-1 + 2 * AtmosMath.unit(5L, 1, k, i));
                s.ta[i] = -10;
                s.lnK[i] = 0;
            }
            double[] strat = new double[st.count()];
            for (int i = 0; i < strat.length; i++) {
                strat[i] = AtmosMath.unit(847L, 40 + k, 0, i) < 0.3 ? 0 : 2.0 * AtmosMath.unit(847L, 40 + k, 0, i);
            }
            led.deposit(s, k, 100, strat, null, null, null, null, 0);
            if (k == 2) led.watch(new int[] {0, 1, 2, 3, 130, 131}, Long.MAX_VALUE);
        }
        // Two slices closed (0-1,200 and 1,200-2,400); hydrology has saved through the first, save has not yet, so both stay.
        led.acknowledge("hydrology", 1_200L);
        return led;
    }

    /** A state with every kind of field filled, a NaN, a negative zero and one object of each kind. */
    private static AtmosState sampleState(AtmosStatics st, long step) {
        AtmosState s = new AtmosState(step, 100, st.count());
        for (int i = 0; i < s.count(); i++) {
            s.ts[i] = (float) (-10 + 40 * AtmosMath.unit(3L, 1, step, i));
            s.ta[i] = (float) (-20 + 30 * AtmosMath.unit(3L, 2, step, i));
            s.q[i] = (float) (5 * AtmosMath.unit(3L, 3, step, i));
            s.c[i] = (float) AtmosMath.unit(3L, 4, step, i);
            s.h[i] = (float) AtmosMath.unit(3L, 5, step, i);
            s.air[i] = (float) AtmosMath.unit(3L, 6, step, i);
            s.soil[i] = (float) (150 * AtmosMath.unit(3L, 7, step, i));
            s.sst[i] = (float) (-1 + 30 * AtmosMath.unit(3L, 8, step, i));
            s.deficit[i] = (float) (-2 + 4 * AtmosMath.unit(3L, 9, step, i));
            s.lnK[i] = (float) (-1 + 2 * AtmosMath.unit(3L, 10, step, i));
        }
        s.ts[0] = Float.NaN;
        s.ts[1] = -0.0f;
        for (int k = 0; k < 3; k++) {
            ConvectiveCell c = new ConvectiveCell();
            c.id = 1000 + k;
            c.parentId = k;
            c.generation = k;
            c.kind = k == 1 ? null : ConvectiveCell.Kind.values()[k % 5];
            c.stage = ConvectiveCell.Stage.values()[k % 4];
            c.x = 100.5 * k;
            c.z = -77.25 * k;
            c.vx = 3.5;
            c.vz = -4.25;
            c.r = 900 + k;
            c.rTarget = 1_500;
            c.w = 12.5;
            c.water = 4e5 + k;
            c.peakWater = 6e5;
            c.age = 300 + k;
            c.life = 9_600;
            c.birthStep = 9;
            c.hasSplit = k % 2 == 0;
            c.leftMover = k == 2;
            c.ro = 800;
            c.ringStrength = 4.5;
            c.cpool = -2.0;
            c.flashPerMin = 3.0;
            c.hailMm = 12.0;
            c.lobePhase = 1.25;
            c.baseY = 80.5;
            c.topY = 500.25 + k;
            c.elY = 300;
            s.cells.add(c);
        }
        SynopticSystem sys = new SynopticSystem();
        sys.id = 5_000;
        sys.sign = SynopticSystem.Sign.HIGH;
        sys.x = -4_000;
        sys.z = 2_000;
        sys.vx = 6;
        sys.vz = -1;
        sys.coreRadius = 9_000;
        sys.dpPeak = 7;
        sys.dpLatent = 0.5;
        sys.age = 1_000;
        sys.life = 60_000;
        s.systems.add(sys);
        s.perturbations.add(perturbation(7L, 0));
        s.sortById();
        return s;
    }

    private static Perturbation perturbation(long id, int k) {
        Perturbation p = new Perturbation();
        p.id = id;
        p.kind = Perturbation.Kind.values()[k % Perturbation.Kind.values().length];
        p.x = 1_200 + k;
        p.z = -800;
        p.radius = 3_000;
        p.intensity = 1.5;
        p.applyStep = 14;
        p.endStep = 100;
        p.parameters = new double[] {1.5, -2.0};
        return p;
    }

    private static AtmosphereScheduler.Health health() {
        return new AtmosphereScheduler.Health(9_000L, false, 0L, 1, AtmosphereScheduler.NO_TICK, 4_000L, 3_000L, 3_000L,
                4L, 1L, 2L);
    }

    private static boolean samePerturbation(Perturbation a, Perturbation b) {
        return a.id == b.id && a.kind == b.kind && a.x == b.x && a.z == b.z && a.radius == b.radius
                && a.intensity == b.intensity && a.applyStep == b.applyStep && a.endStep == b.endStep
                && Arrays.equals(a.parameters, b.parameters);
    }

    /** One payload from a busy ledger and a sample state, with the journal and counters set. */
    private static final class Sample {
        final AtmosStatics st = bounded();
        final AtmosState state = sampleState(st, 14);
        final StepInput next = new StepInput(14, 100, 5_000L, List.of(perturbation(8L, 2)));
        final List<Perturbation> journal = List.of(perturbation(9L, 1));
        final AtmosCodec.ServiceCounters counters = new AtmosCodec.ServiceCounters(14, 3, 1, health());
        final PrecipitationLedger led = busyLedger(st);
        final byte[] bytes = AtmosCodec.encode(state, next, led, journal, counters, SOURCE);
    }

    // ---- round trip ----

    @Test
    void roundTripGivesIdenticalStateLedgerAndCounters() {
        Sample s = new Sample();
        assertNotNull(s.bytes, "the sample encodes");
        AtmosCodec.DecodeResult r = AtmosCodec.decode(s.bytes, SOURCE);
        assertTrue(r.ok(), "decodes: " + r.reason() + " " + r.detail());
        assertEquals(AtmosCodec.Reason.OK, r.reason());
        AtmosCodec.Parts p = r.parts();
        assertEquals(SOURCE, p.sourceId());

        assertArrayEquals(s.state.digest(), p.state().digest(), "identical state digest");
        assertEquals(s.state.step, p.state().step);
        assertEquals(s.state.span, p.state().span);
        assertEquals(3, p.state().cells.size());
        assertNull(p.state().cells.get(1).kind, "a null kind survives the round trip");

        assertEquals(s.next.step(), p.next().step());
        assertEquals(s.next.span(), p.next().span());
        assertEquals(s.next.sunTick(), p.next().sunTick());
        assertEquals(1, p.next().newPerturbations().size());
        assertTrue(samePerturbation(s.next.newPerturbations().get(0), p.next().newPerturbations().get(0)));

        assertEquals(1, p.journal().size());
        assertTrue(samePerturbation(s.journal.get(0), p.journal().get(0)));
        assertEquals(s.counters, p.counters(), "identical counters and health");

        PrecipitationLedger restored = ledger(s.st, 6);
        assertNull(p.restoreLedger(restored), "the ledger section restores");
        assertTrue(s.led.sameRecord(restored), "identical ledger arrays and retained slices");
        assertEquals(2, restored.store().retained().size(), "two slices are retained: save has not acknowledged them");

        // The consumers' cursors came back too: when save acknowledges the first slice, both ledgers drop exactly it.
        s.led.acknowledge("save", 1_200L);
        restored.acknowledge("save", 1_200L);
        assertEquals(1, restored.store().retained().size(), "the restored hydrology cursor let the first slice go");
        assertTrue(s.led.sameRecord(restored), "the two continue identically after restore");
    }

    @Test
    void encodeRefusesMissingPartsAndUnencodableValues() {
        Sample s = new Sample();
        assertNull(AtmosCodec.encode(null, s.next, s.led, s.journal, s.counters, SOURCE));
        assertNull(AtmosCodec.encode(s.state, null, s.led, s.journal, s.counters, SOURCE));
        assertNull(AtmosCodec.encode(s.state, s.next, null, s.journal, s.counters, SOURCE));
        AtmosState zeroSpan = sampleState(s.st, 14);
        zeroSpan.span = 0;
        assertNull(AtmosCodec.encode(zeroSpan, s.next, s.led, s.journal, s.counters, SOURCE),
                "a span the reader would refuse is not written");
        // A null journal and null counters are written as empty and fresh.
        byte[] bare = AtmosCodec.encode(s.state, s.next, s.led, null, null, SOURCE);
        assertNotNull(bare);
        AtmosCodec.Parts p = AtmosCodec.decode(bare, SOURCE).parts();
        assertEquals(0, p.journal().size());
        assertEquals(AtmosCodec.ServiceCounters.fresh(), p.counters());
    }

    @Test
    void countsAreClampedAndCounted() {
        AtmosCodec.ServiceCounters c = new AtmosCodec.ServiceCounters(-1, -2, -3, null);
        assertEquals(0, c.steps());
        assertEquals(0, c.sanitisedValues());
        assertEquals(0, c.rejectedSteps());
        assertEquals(4, c.health().clamps(), "three negative counts and a missing health are four clamps");
    }

    // ---- refusals ----

    @Test
    void flippedByteIsACrcMismatch() {
        Sample s = new Sample();
        int last = s.bytes.length - 1;
        int[] positions = {0, 4, 8, AtmosCodec.HEADER_BYTES, s.bytes.length / 2, last - 4, last};
        for (int at : positions) {
            byte[] bad = s.bytes.clone();
            bad[at] ^= 0x01;
            AtmosCodec.DecodeResult r = AtmosCodec.decode(bad, SOURCE);
            assertEquals(AtmosCodec.Reason.CRC_MISMATCH, r.reason(), "flip at byte " + at);
            assertNull(r.parts());
        }
    }

    @Test
    void truncatedArrayIsTruncated() {
        Sample s = new Sample();
        int[] lengths = {0, 10, AtmosCodec.HEADER_BYTES, s.bytes.length / 2, s.bytes.length - 10, s.bytes.length - 1};
        for (int n : lengths) {
            AtmosCodec.DecodeResult r = AtmosCodec.decode(Arrays.copyOf(s.bytes, n), SOURCE);
            assertEquals(AtmosCodec.Reason.TRUNCATED, r.reason(), "cut to " + n + " bytes");
            assertNull(r.parts());
        }
        assertEquals(AtmosCodec.Reason.TRUNCATED, AtmosCodec.decode(null, SOURCE).reason());
    }

    @Test
    void anotherSourceIsASourceMismatch() {
        Sample s = new Sample();
        AtmosCodec.DecodeResult r = AtmosCodec.decode(s.bytes, SOURCE + 1);
        assertEquals(AtmosCodec.Reason.SOURCE_MISMATCH, r.reason());
        assertNull(r.parts());
        assertTrue(AtmosCodec.decode(s.bytes, SOURCE).ok(), "the right source still reads");
    }

    @Test
    void refusedLedgerLeavesTheTargetUnchanged() throws Exception {
        Sample s = new Sample();
        byte[] body = AtmosCodec.bodyOf(s.bytes);
        assertNotNull(body);
        // The ledger is the body's tail: cutting it leaves the state readable but the ledger section short.
        byte[] cut = Arrays.copyOf(body, body.length - 60);
        AtmosCodec.DecodeResult r = AtmosCodec.decode(framed(cut), SOURCE);
        assertTrue(r.ok(), "the state and counters still read: " + r.detail());
        PrecipitationLedger target = ledger(s.st, 6);
        PrecipitationLedger untouched = ledger(s.st, 6);
        assertNotNull(r.parts().restoreLedger(target), "a short ledger section is refused");
        assertTrue(target.sameRecord(untouched), "a refused ledger changes nothing");
    }

    @Test
    void trailingLedgerBytesCannotReplaceTheCurrentRainHistory() throws Exception {
        Sample s = new Sample();
        byte[] body = AtmosCodec.bodyOf(s.bytes);
        var padded = AtmosCodec.decode(framed(Arrays.copyOf(body, body.length + 1)), SOURCE);
        assertTrue(padded.ok());
        var target = ledger(s.st, 6);
        target.register("local", 0);
        target.declareGap(0, 1200, "local gap");
        var untouched = ledger(s.st, 6);
        untouched.register("local", 0);
        assertEquals("bytes after the ledger section", padded.parts().restoreLedger(target));
        assertTrue(target.sameRecord(untouched));
        assertEquals(1200, target.view(1, Long.MIN_VALUE).gapTicks(0, 1200));
    }

    @Test
    void unframedLedgerStillLeavesFollowingRecordsForTheCaller() throws Exception {
        Sample s = new Sample();
        byte[] section = AtmosCodec.decode(s.bytes, SOURCE).parts().ledgerSection();
        byte[] stream = Arrays.copyOf(section, section.length + 1);
        stream[section.length] = 42;
        var in = new DataInputStream(new ByteArrayInputStream(stream));
        var target = ledger(s.st, 6);
        assertNull(target.decode(in));
        assertTrue(s.led.sameRecord(target));
        assertEquals(42, in.readUnsignedByte());
    }

    @Test
    void restoringIntoAReusedLedgerDropsGapsFromTheReplacedRun() {
        Sample s = new Sample();
        var target = ledger(s.st, 6);
        target.declareGap(0, 1200, "old run");
        var before = target.view(1, Long.MIN_VALUE);
        var parts = AtmosCodec.decode(s.bytes, SOURCE).parts();
        assertNull(parts.restoreLedger(target));
        assertTrue(s.led.sameRecord(target));
        var after = target.view(2, Long.MIN_VALUE);
        assertEquals(1200, before.gapTicks(0, 1200));
        assertEquals(0, after.gapTicks(0, 1200));
        assertEquals(s.led.view(2, Long.MIN_VALUE).counters(), after.counters());
    }

    @Test
    void randomBytesNeverThrow() {
        Random rnd = new Random(20_261_013L);
        for (int k = 0; k < 1_000; k++) {
            byte[] junk = new byte[rnd.nextInt(300)];
            rnd.nextBytes(junk);
            AtmosCodec.DecodeResult r = AtmosCodec.decode(junk, SOURCE);
            assertNotNull(r.reason());
            assertFalse(r.ok(), "random bytes are not a payload");
        }
    }

    @Test
    void mutatedBodiesWithValidCrcNeverThrow() throws Exception {
        Sample s = new Sample();
        byte[] body = AtmosCodec.bodyOf(s.bytes);
        assertNotNull(body);
        Random rnd = new Random(1_013L);
        int corrupt = 0;
        for (int k = 0; k < 1_000; k++) {
            byte[] mutated;
            switch (k % 4) {
                case 0 -> { // flip one to three bytes
                    mutated = body.clone();
                    for (int f = 1 + rnd.nextInt(3); f > 0; f--) mutated[rnd.nextInt(mutated.length)] ^= (byte) (1 + rnd.nextInt(255));
                }
                case 1 -> mutated = Arrays.copyOf(body, rnd.nextInt(body.length)); // any cut of the body
                case 2 -> { // a random 32-bit value where a count or ordinal sits
                    mutated = body.clone();
                    int at = rnd.nextInt(mutated.length - 4);
                    int v = rnd.nextInt();
                    mutated[at] = (byte) (v >>> 24);
                    mutated[at + 1] = (byte) (v >>> 16);
                    mutated[at + 2] = (byte) (v >>> 8);
                    mutated[at + 3] = (byte) v;
                }
                default -> { // random tail appended
                    mutated = Arrays.copyOf(body, body.length + 1 + rnd.nextInt(64));
                    for (int i = body.length; i < mutated.length; i++) mutated[i] = (byte) rnd.nextInt();
                }
            }
            AtmosCodec.DecodeResult r = AtmosCodec.decode(framed(mutated), SOURCE);
            assertNotNull(r.reason());
            if (r.reason() == AtmosCodec.Reason.CORRUPT) corrupt++;
            if (r.ok()) assertNotNull(r.parts());
        }
        // Most mutations change only a float or a double, which still reads; the structural ones must be refused.
        assertTrue(corrupt >= 1, "some structural mutations are refused as corrupt (" + corrupt + ")");
    }

    @Test
    void hugeGridCountIsRefusedWithoutAllocating() throws Exception {
        Sample s = new Sample();
        byte[] body = AtmosCodec.bodyOf(s.bytes);
        // The grid count sits after the step (8 bytes) and the span (4 bytes).
        for (int count : new int[] {Integer.MAX_VALUE, AtmosCodec.MAX_ATMOS_CELLS + 1, -5, 1 << 24}) {
            byte[] mutated = body.clone();
            mutated[12] = (byte) (count >>> 24);
            mutated[13] = (byte) (count >>> 16);
            mutated[14] = (byte) (count >>> 8);
            mutated[15] = (byte) count;
            AtmosCodec.DecodeResult r = AtmosCodec.decode(framed(mutated), SOURCE);
            assertEquals(AtmosCodec.Reason.CORRUPT, r.reason(), "grid count " + count);
        }
    }

    // ---- helpers for the mutation tests ----

    /** A payload for {@code body} with its deflate stream, header and CRC, for source {@link #SOURCE}. */
    private static byte[] framed(byte[] body) throws Exception {
        Deflater d = new Deflater();
        d.setInput(body);
        d.finish();
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        while (!d.finished()) packed.write(chunk, 0, d.deflate(chunk));
        d.end();
        return AtmosCodec.frame(SOURCE, packed.toByteArray());
    }

    @Test
    void landspoutsAndTheConsumedDrawSurviveReload() {
        Sample s = new Sample();
        Tornado funnel = AtmosTornadoes.born(9, 77, 11, Tornado.Kind.LANDSPOUT, 0, 0, 0, 0, 110, 2200, 2, 100);
        s.state.tornadoes.add(funnel);
        s.state.cells.getFirst().tornadoBits |= ConvectiveCell.TOR_SPOUT_DRAWN;
        byte[] bytes = AtmosCodec.encode(s.state, s.next, s.led, s.journal, s.counters, SOURCE);
        assertNotNull(bytes);
        AtmosCodec.DecodeResult decoded = AtmosCodec.decode(bytes, SOURCE);
        assertTrue(decoded.ok(), decoded.detail());
        AtmosState back = decoded.parts().state();
        assertEquals(Tornado.Kind.LANDSPOUT, back.tornadoes.getFirst().kind);
        assertEquals(funnel.rc, back.tornadoes.getFirst().rc);
        assertTrue((back.cells.getFirst().tornadoBits & ConvectiveCell.TOR_SPOUT_DRAWN) != 0);
    }
}
