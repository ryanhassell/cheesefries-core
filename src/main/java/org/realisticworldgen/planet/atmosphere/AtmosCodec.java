package org.realisticworldgen.planet.atmosphere;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;

/**
 * The atmosphere's save codec (ATMOSPHERE-DESIGN 3.7, task T20, phase-1 shadow run). It writes the committed state
 * {@code S_k}, the next step's input, the command journal, the service counters and the precipitation ledger into one
 * byte array, and reads it back.
 *
 * <p>Layout, big-endian: magic {@code 0x41544D4F}, schema {@link #SCHEMA}, the source identity {@code sourceId} (a long), the
 * length of the deflated body (an int, the one addition to 3.7's layout: it lets a truncated array be told apart from a
 * corrupt one), the deflated body, then the CRC32 of every byte before it. The body holds floats by raw
 * bits, longs, object counts and then the fields of each object in a fixed order; the ledger is written last, by
 * {@link PrecipitationLedger#encode}, so its section is the body's tail.
 *
 * <p>{@link #encode} returns {@code null} when it cannot write the parts (a null part, a value outside the codec's ranges
 * or a ledger write failure). {@link #decode} never throws: it returns a {@link DecodeResult} with either the parts or the
 * {@link Reason} it refused. A refused decode changes nothing; the ledger is restored separately by
 * {@link Parts#restoreLedger}, after the rest has been read and checked, so a caller can keep the old ledger on failure.
 *
 * <p>Pure: imports only {@code java.*} and the package. Numeric values are not range-checked on the way out beyond the
 * caps the reader enforces, and the reader counts nothing: a refused payload is reported, not repaired.
 */
public final class AtmosCodec {
    /** The magic number of an atmosphere payload ("ATMO" as bytes). */
    public static final int MAGIC = 0x41544D4F;
    /**
     * The payload schema this codec WRITES: 2 adds the cyclone and tornado lists (with the cyclone track ring) after the
     * perturbations of the state (SEVERE-VORTICES 4, SV-1).
     */
    public static final int SCHEMA = 2;
    /** The oldest schema the reader still accepts (1: no vortex lists; they decode empty, with no re-spin). */
    public static final int MIN_SCHEMA = 1;

    /** Largest atmos grid the reader accepts (the planet maximum, 6 × 1024² cells). */
    static final int MAX_ATMOS_CELLS = 6 * 1024 * 1024;
    /** Most objects of one kind (cells, systems, perturbations, journal) the reader accepts. */
    static final int MAX_OBJECTS = 1 << 16;
    /** Most command parameters one perturbation may carry. */
    static final int MAX_PARAMETERS = 64;
    /** Largest inflated body the reader accepts. */
    static final long MAX_BODY_BYTES = 512L * 1_048_576L;

    /** Bytes before the body: magic, schema, source identity, body length. */
    static final int HEADER_BYTES = 4 + 4 + 8 + 4;
    /** Bytes after the body: the CRC32. */
    static final int TRAILER_BYTES = 4;
    /** Bytes per atmos cell in the grid: ten float32 arrays. */
    private static final int GRID_FIELDS = 10;
    private static final int BYTES_PER_ATMOS_CELL = 4 * GRID_FIELDS;

    /** Why a payload was refused. {@link #OK} means the parts were read. */
    public enum Reason { OK, TRUNCATED, CRC_MISMATCH, BAD_MAGIC, BAD_SCHEMA, SOURCE_MISMATCH, CORRUPT }

    /**
     * The service's counters and health at the saved step (3.7): steps committed, values replaced by climatology, steps
     * rejected by the 1% rule, and the scheduler's {@link AtmosphereScheduler.Health} (failure and pause history).
     * Negative counts are clamped to zero and counted in the health's clamp count; a null health becomes a fresh one.
     */
    public record ServiceCounters(long steps, long sanitisedValues, long rejectedSteps, AtmosphereScheduler.Health health) {
        public ServiceCounters {
            int clamped = 0;
            if (steps < 0) { steps = 0; clamped++; }
            if (sanitisedValues < 0) { sanitisedValues = 0; clamped++; }
            if (rejectedSteps < 0) { rejectedSteps = 0; clamped++; }
            if (health == null) { health = AtmosphereScheduler.Health.fresh(); clamped++; }
            if (clamped > 0) health = health.plusClamps(clamped);
        }

        /** Zero counts and a fresh health record. */
        public static ServiceCounters fresh() {
            return new ServiceCounters(0, 0, 0, AtmosphereScheduler.Health.fresh());
        }
    }

    /**
     * The parts read from a payload. {@code ledgerSection} is the ledger's own bytes; call {@link #restoreLedger} with the
     * target ledger (built with the same statics) to restore it. The array is the record's own and must not be changed.
     */
    public record Parts(AtmosState state, StepInput next, List<Perturbation> journal, ServiceCounters counters,
                        long sourceId, byte[] ledgerSection) {

        /**
         * Restores the ledger into {@code target}. Returns {@code null} on success, or the reason. On a failure inside the
         * ledger's own decode the target is unchanged; the trailing-bytes check runs after the restore, so a payload with
         * extra bytes after the ledger is reported with the target already restored. Never throws.
         */
        public String restoreLedger(PrecipitationLedger target) {
            if (target == null) return "no ledger to restore into";
            if (ledgerSection == null) return "the payload has no ledger section";
            ByteArrayInputStream src = new ByteArrayInputStream(ledgerSection);
            String reason = target.decode(new DataInputStream(src));
            if (reason != null) return reason;
            return src.available() == 0 ? null : "bytes after the ledger section";
        }
    }

    /** The outcome of a decode: {@code parts} when {@code reason} is {@link Reason#OK}, else {@code detail} says why. */
    public record DecodeResult(Parts parts, Reason reason, String detail) {
        /** Whether the payload was read. */
        public boolean ok() {
            return reason == Reason.OK && parts != null;
        }

        static DecodeResult success(Parts parts) {
            return new DecodeResult(parts, Reason.OK, "");
        }

        static DecodeResult refused(Reason reason, String detail) {
            return new DecodeResult(null, reason, detail == null ? "" : detail);
        }
    }

    private AtmosCodec() {}

    // ---- encode ----

    /**
     * Writes one payload: the state {@code state} (the committed frame {@code S_k}), its next step input {@code next}, the
     * ledger as of the end of step {@code k − 1}, the command journal, the counters and the source identity. Returns the
     * bytes, or {@code null} when a part is missing, a value is outside the codec's ranges, or the ledger refuses to write.
     * Never throws.
     */
    public static byte[] encode(AtmosState state, StepInput next, PrecipitationLedger ledger,
                                List<Perturbation> journal, ServiceCounters counters, long sourceId) {
        return encodeAs(SCHEMA, state, next, ledger, journal, counters, sourceId);
    }

    /**
     * {@link #encode} for an older schema ({@link #MIN_SCHEMA} to {@link #SCHEMA}); for the compatibility tests, which need
     * a schema-1 payload as an older build wrote it. A schema-1 payload cannot hold a vortex, so a state with one gives
     * {@code null} there.
     */
    static byte[] encodeAs(int schema, AtmosState state, StepInput next, PrecipitationLedger ledger,
                           List<Perturbation> journal, ServiceCounters counters, long sourceId) {
        if (schema < MIN_SCHEMA || schema > SCHEMA) return null;
        if (state == null || next == null || ledger == null) return null;
        try {
            List<Perturbation> j = journal == null ? List.of() : journal.stream().filter(Objects::nonNull).toList();
            ServiceCounters sc = counters == null ? ServiceCounters.fresh() : counters;
            if (!encodable(state, next, j)) return null;
            if (schema < 2 && (!state.cyclones.isEmpty() || !state.tornadoes.isEmpty())) return null;
            // Compress as we go. Very Large ledgers can be tens of MiB even with no outstanding consumers.
            // Buffer the primitive writes so deflation still gets large chunks.
            var packed = new ByteArrayOutputStream(1 << 16);
            packed.write(new byte[HEADER_BYTES]);
            try (var out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(packed), 1 << 16))) {
                writeState(out, state, schema);
                writeStepInput(out, next);
                writePerturbations(out, j);
                writeCounters(out, sc);
                if (ledger.encode(out) != null || out.size() > MAX_BODY_BYTES) return null;
            }
            packed.write(new byte[TRAILER_BYTES]);
            return finishFrame(sourceId, packed.toByteArray(), schema);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Whether every part is inside the ranges the reader accepts, so that what is written reads back. */
    private static boolean encodable(AtmosState state, StepInput next, List<Perturbation> journal) {
        if (state.count() > MAX_ATMOS_CELLS) return false;
        if (state.span < StepInput.MIN_SPAN || state.span > StepInput.MAX_SPAN) return false;
        if (state.cyclones.size() > MAX_OBJECTS || state.tornadoes.size() > MAX_OBJECTS) return false;
        for (TropicalCyclone c : state.cyclones) {
            if (c == null || c.track.size() > VortexParams.TRACK_MAX) return false;
            for (double[] p : c.track) if (p == null || p.length != 2) return false;
        }
        for (Tornado t : state.tornadoes) if (t == null) return false;
        if (state.cells.size() > MAX_OBJECTS || state.systems.size() > MAX_OBJECTS
                || state.perturbations.size() > MAX_OBJECTS || journal.size() > MAX_OBJECTS) return false;
        if (next.newPerturbations().size() > MAX_OBJECTS) return false;
        for (Perturbation p : state.perturbations) if (p == null || p.parameters.length > MAX_PARAMETERS) return false;
        for (Perturbation p : journal) if (p.parameters.length > MAX_PARAMETERS) return false;
        for (Perturbation p : next.newPerturbations()) if (p.parameters.length > MAX_PARAMETERS) return false;
        return true;
    }

    // ---- decode ----

    /**
     * Reads one payload written by {@link #encode} for source {@code expectedSourceId}. Checks, in order: the length
     * (a short array is {@link Reason#TRUNCATED}), the CRC ({@link Reason#CRC_MISMATCH}), the magic and schema, the source
     * identity ({@link Reason#SOURCE_MISMATCH}), the deflate stream and the body. Never throws; any surprise is reported as
     * {@link Reason#CORRUPT}.
     */
    public static DecodeResult decode(byte[] bytes, long expectedSourceId) {
        try {
            return decodeChecked(bytes, expectedSourceId);
        } catch (RuntimeException | DataFormatException | IOException e) {
            return DecodeResult.refused(Reason.CORRUPT, "unexpected payload: " + e);
        }
    }

    private static DecodeResult decodeChecked(byte[] bytes, long expectedSourceId)
            throws IOException, DataFormatException {
        if (bytes == null) return DecodeResult.refused(Reason.TRUNCATED, "no bytes");
        if (bytes.length < HEADER_BYTES + TRAILER_BYTES) {
            return DecodeResult.refused(Reason.TRUNCATED, "only " + bytes.length + " bytes");
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        int bodyLength = buf.getInt(HEADER_BYTES - 4);
        if (bodyLength < 0) return DecodeResult.refused(Reason.CORRUPT, "negative body length");
        long expected = (long) HEADER_BYTES + bodyLength + TRAILER_BYTES;
        if (bytes.length < expected) {
            return DecodeResult.refused(Reason.TRUNCATED, "expected " + expected + " bytes, got " + bytes.length);
        }
        if (bytes.length > expected) {
            return DecodeResult.refused(Reason.CRC_MISMATCH, "trailing bytes after the CRC");
        }
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - TRAILER_BYTES);
        if ((int) crc.getValue() != buf.getInt(bytes.length - TRAILER_BYTES)) {
            return DecodeResult.refused(Reason.CRC_MISMATCH, "CRC32 does not match the payload");
        }
        if (buf.getInt(0) != MAGIC) return DecodeResult.refused(Reason.BAD_MAGIC, "not an atmosphere payload");
        int schema = buf.getInt(4);
        if (schema < MIN_SCHEMA || schema > SCHEMA) {
            return DecodeResult.refused(Reason.BAD_SCHEMA, "unsupported schema " + schema);
        }
        long source = buf.getLong(8);
        if (source != expectedSourceId) {
            return DecodeResult.refused(Reason.SOURCE_MISMATCH, "payload is for source " + source);
        }
        ByteArrayInputStream src;
        try {
            src = inflate(bytes, bodyLength);
        } catch (DataFormatException e) {
            return DecodeResult.refused(Reason.CORRUPT, "body does not inflate: " + e.getMessage());
        }
        DataInputStream in = new DataInputStream(src);
        AtmosState state = readState(in, src, schema);
        StepInput next = readStepInput(in);
        List<Perturbation> journal = readPerturbations(in);
        ServiceCounters counters = readCounters(in);
        byte[] ledgerSection = src.readAllBytes();
        return DecodeResult.success(new Parts(state, next, journal, counters, source, ledgerSection));
    }

    /** The inflated body of a valid payload, or {@code null} when the bytes are not one (for the tests' fuzzing). */
    static byte[] bodyOf(byte[] bytes) {
        if (bytes == null || bytes.length < HEADER_BYTES + TRAILER_BYTES) return null;
        int bodyLength = ByteBuffer.wrap(bytes).getInt(HEADER_BYTES - 4);
        if (bodyLength < 0 || bytes.length != (long) HEADER_BYTES + bodyLength + TRAILER_BYTES) return null;
        try {
            return inflate(bytes, bodyLength).readAllBytes();
        } catch (DataFormatException e) {
            return null;
        }
    }

    /** Wraps a deflated body in the header and the CRC trailer (package-private for the tests). */
    static byte[] frame(long sourceId, byte[] packedBody) throws IOException {
        return frame(sourceId, packedBody, SCHEMA);
    }

    /** {@link #frame(long, byte[])} for a given schema (package-private for the tests). */
    static byte[] frame(long sourceId, byte[] packedBody, int schema) throws IOException {
        byte[] bytes = new byte[HEADER_BYTES + packedBody.length + TRAILER_BYTES];
        System.arraycopy(packedBody, 0, bytes, HEADER_BYTES, packedBody.length);
        return finishFrame(sourceId, bytes, schema);
    }

    private static byte[] finishFrame(long sourceId, byte[] bytes, int schema) {
        int end = bytes.length - TRAILER_BYTES;
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        buf.putInt(MAGIC).putInt(schema).putLong(sourceId).putInt(end - HEADER_BYTES);
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, end);
        buf.putInt(end, (int) crc.getValue());
        return bytes;
    }

    /** A read-only view of the completed inflation buffer avoids copying the entire body before parsing. */
    private static final class Body extends ByteArrayOutputStream {
        Body(int capacity) { super(capacity); }
        ByteArrayInputStream reader() { return new ByteArrayInputStream(buf, 0, count); }
    }

    private static ByteArrayInputStream inflate(byte[] bytes, int length) throws DataFormatException {
        Inflater inf = new Inflater(false);
        try {
            inf.setInput(bytes, HEADER_BYTES, length);
            var out = new Body((int) Math.clamp(length * 4L, 64, 64L << 20));
            byte[] chunk = new byte[1 << 16];
            while (!inf.finished()) {
                int n = inf.inflate(chunk);
                if (n == 0 && !inf.finished()) throw new DataFormatException("the deflate stream ends early");
                if (out.size() + (long) n > MAX_BODY_BYTES) throw new DataFormatException("the body is larger than the limit");
                out.write(chunk, 0, n);
            }
            if (inf.getRemaining() != 0) throw new DataFormatException("bytes after the deflate stream");
            return out.reader();
        } finally {
            inf.end();
        }
    }

    // ---- writers (the body, in fixed order) ----

    private static void writeState(DataOutputStream out, AtmosState s, int schema) throws IOException {
        out.writeLong(s.step);
        out.writeInt(s.span);
        out.writeInt(s.count());
        for (float[] a : gridArrays(s)) for (float v : a) out.writeInt(Float.floatToRawIntBits(v));
        out.writeInt(s.cells.size());
        for (ConvectiveCell c : s.cells) writeCell(out, c);
        out.writeInt(s.systems.size());
        for (SynopticSystem sys : s.systems) writeSystem(out, sys);
        writePerturbations(out, s.perturbations);
        if (schema >= 2) {
            out.writeInt(s.cyclones.size());
            for (TropicalCyclone c : s.cyclones) AtmosState.writeCyclone(out, c);
            out.writeInt(s.tornadoes.size());
            for (Tornado t : s.tornadoes) AtmosState.writeTornado(out, t);
        }
    }

    private static void writeStepInput(DataOutputStream out, StepInput next) throws IOException {
        out.writeLong(next.step());
        out.writeInt(next.span());
        out.writeLong(next.sunTick());
        writePerturbations(out, next.newPerturbations());
    }

    private static void writePerturbations(DataOutputStream out, List<Perturbation> list) throws IOException {
        out.writeInt(list.size());
        for (Perturbation p : list) {
            out.writeLong(p.id);
            out.writeInt(p.kind == null ? -1 : p.kind.ordinal());
            writeDoubles(out, p.x, p.z, p.radius, p.intensity);
            out.writeLong(p.applyStep);
            out.writeLong(p.endStep);
            out.writeInt(p.parameters.length);
            writeDoubles(out, p.parameters);
        }
    }

    private static void writeCell(DataOutputStream out, ConvectiveCell c) throws IOException {
        out.writeLong(c.id);
        out.writeLong(c.parentId);
        out.writeInt(c.generation);
        out.writeInt(c.kind == null ? -1 : c.kind.ordinal());
        out.writeInt(c.stage == null ? -1 : c.stage.ordinal());
        writeDoubles(out, c.x, c.z, c.vx, c.vz, c.r, c.rTarget, c.w, c.water, c.peakWater);
        out.writeLong(c.age);
        out.writeLong(c.life);
        writeDoubles(out, c.ro, c.ringStrength, c.cpool, c.flashPerMin, c.hailMm, c.lobePhase, c.baseY, c.topY, c.elY);
        out.writeLong(c.birthStep);
        out.writeInt((c.hasSplit ? 1 : 0) | (c.leftMover ? 2 : 0) | (c.tornadoBits << 2));
    }

    private static void writeSystem(DataOutputStream out, SynopticSystem s) throws IOException {
        out.writeLong(s.id);
        out.writeInt(s.sign == null ? -1 : s.sign.ordinal());
        writeDoubles(out, s.x, s.z, s.vx, s.vz, s.coreRadius, s.dpPeak, s.dpLatent);
        out.writeLong(s.age);
        out.writeLong(s.life);
    }

    private static void writeCounters(DataOutputStream out, ServiceCounters c) throws IOException {
        out.writeLong(c.steps());
        out.writeLong(c.sanitisedValues());
        out.writeLong(c.rejectedSteps());
        AtmosphereScheduler.Health h = c.health();
        out.writeLong(h.pausedUntilGameTick());
        out.writeBoolean(h.permanentlyPaused());
        out.writeLong(h.pauseDay());
        out.writeInt(h.pausesInDay());
        out.writeLong(h.retryAtGameTick());
        out.writeLong(h.lastFailureTick());
        out.writeLong(h.secondLastFailureTick());
        out.writeLong(h.lastLogGameTick());
        out.writeLong(h.failures());
        out.writeLong(h.pauses());
        out.writeLong(h.clamps());
    }

    private static void writeDoubles(DataOutputStream out, double... values) throws IOException {
        for (double v : values) out.writeLong(Double.doubleToRawLongBits(v));
    }

    /** The ten grid arrays in the order the body stores them. */
    private static float[][] gridArrays(AtmosState s) {
        return new float[][] {s.ts, s.ta, s.q, s.c, s.h, s.air, s.soil, s.sst, s.deficit, s.lnK};
    }

    // ---- readers (each throws IOException on anything inconsistent; the caller maps it to CORRUPT) ----

    private static AtmosState readState(DataInputStream in, ByteArrayInputStream src, int schema) throws IOException {
        long step = in.readLong();
        int span = in.readInt();
        if (span < StepInput.MIN_SPAN || span > StepInput.MAX_SPAN) throw new IOException("span out of range");
        int count = in.readInt();
        if (count < 0 || count > MAX_ATMOS_CELLS) throw new IOException("grid size out of range");
        // Check the bytes exist before allocating the grid, so a corrupt count cannot ask for more memory than the body holds.
        if ((long) count * BYTES_PER_ATMOS_CELL > src.available()) throw new IOException("grid larger than the body");
        AtmosState s = new AtmosState(step, span, count);
        for (float[] a : gridArrays(s)) for (int i = 0; i < a.length; i++) a[i] = Float.intBitsToFloat(in.readInt());
        int nc = readCount(in);
        for (int k = 0; k < nc; k++) s.cells.add(readCell(in));
        int ns = readCount(in);
        for (int k = 0; k < ns; k++) s.systems.add(readSystem(in));
        s.perturbations.addAll(readPerturbations(in));
        if (schema >= 2) {
            int ncy = readCount(in);
            for (int k = 0; k < ncy; k++) s.cyclones.add(readCyclone(in));
            int nt = readCount(in);
            for (int k = 0; k < nt; k++) s.tornadoes.add(readTornado(in));
        }
        return s;
    }

    private static TropicalCyclone readCyclone(DataInputStream in) throws IOException {
        TropicalCyclone c = new TropicalCyclone();
        c.id = in.readLong();
        c.parentId = in.readLong();
        c.stage = enumOf(TropicalCyclone.Stage.values(), in.readInt());
        c.x = readDouble(in);
        c.z = readDouble(in);
        c.vx = readDouble(in);
        c.vz = readDouble(in);
        c.vmax = readDouble(in);
        c.rmw = readDouble(in);
        c.b = readDouble(in);
        c.water = readDouble(in);
        c.sizeFactor = readDouble(in);
        c.bandPhase = readDouble(in);
        c.phi = readDouble(in);
        c.age = in.readLong();
        c.landTicks = in.readLong();
        c.arms = in.readInt();
        int flags = in.readInt();
        c.commanded = (flags & 1) != 0;
        c.overWater = (flags & 2) != 0;
        c.anticyclonic = (flags & 4) != 0;
        int n = in.readInt();
        if (n < 0 || n > VortexParams.TRACK_MAX) throw new IOException("cyclone track length out of range");
        for (int i = 0; i < n; i++) c.track.add(new double[] {readDouble(in), readDouble(in)});
        return c;
    }

    private static Tornado readTornado(DataInputStream in) throws IOException {
        Tornado t = new Tornado();
        t.id = in.readLong();
        t.parentId = in.readLong();
        t.kind = enumOf(Tornado.Kind.values(), in.readInt());
        t.stage = enumOf(Tornado.Stage.values(), in.readInt());
        t.x = readDouble(in);
        t.z = readDouble(in);
        t.vx = readDouble(in);
        t.vz = readDouble(in);
        t.vPeak = readDouble(in);
        t.v = readDouble(in);
        t.rc = readDouble(in);
        t.baseY = readDouble(in);
        t.funnelReach = readDouble(in);
        t.age = in.readLong();
        t.life = in.readLong();
        t.birthTick = in.readLong();
        t.sense = in.readInt();
        int flags = in.readInt();
        t.touchdown = (flags & 1) != 0;
        t.overWater = (flags & 2) != 0;
        t.commanded = (flags & 4) != 0;
        return t;
    }

    private static StepInput readStepInput(DataInputStream in) throws IOException {
        long step = in.readLong();
        int span = in.readInt();
        if (span < StepInput.MIN_SPAN || span > StepInput.MAX_SPAN) throw new IOException("step span out of range");
        long sunTick = in.readLong();
        return new StepInput(step, span, sunTick, readPerturbations(in));
    }

    private static List<Perturbation> readPerturbations(DataInputStream in) throws IOException {
        int n = readCount(in);
        List<Perturbation> out = new ArrayList<>(n);
        for (int k = 0; k < n; k++) {
            Perturbation p = new Perturbation();
            p.id = in.readLong();
            p.kind = enumOf(Perturbation.Kind.values(), in.readInt());
            p.x = readDouble(in);
            p.z = readDouble(in);
            p.radius = readDouble(in);
            p.intensity = readDouble(in);
            p.applyStep = in.readLong();
            p.endStep = in.readLong();
            int np = in.readInt();
            if (np < 0 || np > MAX_PARAMETERS) throw new IOException("perturbation parameter count out of range");
            p.parameters = new double[np];
            for (int i = 0; i < np; i++) p.parameters[i] = readDouble(in);
            out.add(p);
        }
        return out;
    }

    private static ConvectiveCell readCell(DataInputStream in) throws IOException {
        ConvectiveCell c = new ConvectiveCell();
        c.id = in.readLong();
        c.parentId = in.readLong();
        c.generation = in.readInt();
        c.kind = enumOf(ConvectiveCell.Kind.values(), in.readInt());
        c.stage = enumOf(ConvectiveCell.Stage.values(), in.readInt());
        c.x = readDouble(in);
        c.z = readDouble(in);
        c.vx = readDouble(in);
        c.vz = readDouble(in);
        c.r = readDouble(in);
        c.rTarget = readDouble(in);
        c.w = readDouble(in);
        c.water = readDouble(in);
        c.peakWater = readDouble(in);
        c.age = in.readLong();
        c.life = in.readLong();
        c.ro = readDouble(in);
        c.ringStrength = readDouble(in);
        c.cpool = readDouble(in);
        c.flashPerMin = readDouble(in);
        c.hailMm = readDouble(in);
        c.lobePhase = readDouble(in);
        c.baseY = readDouble(in);
        c.topY = readDouble(in);
        c.elY = readDouble(in);
        c.birthStep = in.readLong();
        int flags = in.readInt();
        if ((flags & ~0x7F) != 0) throw new IOException("cell flags out of range");
        c.hasSplit = (flags & 1) != 0;
        c.leftMover = (flags & 2) != 0;
        c.tornadoBits = (flags >> 2) & ConvectiveCell.TOR_MASK;
        return c;
    }

    private static SynopticSystem readSystem(DataInputStream in) throws IOException {
        SynopticSystem s = new SynopticSystem();
        s.id = in.readLong();
        s.sign = enumOf(SynopticSystem.Sign.values(), in.readInt());
        s.x = readDouble(in);
        s.z = readDouble(in);
        s.vx = readDouble(in);
        s.vz = readDouble(in);
        s.coreRadius = readDouble(in);
        s.dpPeak = readDouble(in);
        s.dpLatent = readDouble(in);
        s.age = in.readLong();
        s.life = in.readLong();
        return s;
    }

    private static ServiceCounters readCounters(DataInputStream in) throws IOException {
        long steps = in.readLong();
        long sanitised = in.readLong();
        long rejected = in.readLong();
        AtmosphereScheduler.Health h = new AtmosphereScheduler.Health(in.readLong(), in.readBoolean(), in.readLong(),
                in.readInt(), in.readLong(), in.readLong(), in.readLong(), in.readLong(), in.readLong(), in.readLong(),
                in.readLong());
        return new ServiceCounters(steps, sanitised, rejected, h);
    }

    private static int readCount(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_OBJECTS) throw new IOException("object count out of range");
        return n;
    }

    private static double readDouble(DataInputStream in) throws IOException {
        return Double.longBitsToDouble(in.readLong());
    }

    /** The enum constant at {@code ordinal}, or {@code null} for -1; any other out-of-range ordinal is refused. */
    private static <E extends Enum<E>> E enumOf(E[] values, int ordinal) throws IOException {
        if (ordinal == -1) return null;
        if (ordinal < 0 || ordinal >= values.length) throw new IOException("enum ordinal out of range");
        return values[ordinal];
    }
}
