package org.realisticworldgen.planet.season;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * SN-3a: the saved form of the season field (SEASONS 4.1 persistence): magic, schema 1, the model fingerprint, the
 * cursor (end tick of the last applied slice), the land index length, the ten {@code float32} arrays and the flag bytes
 * deflated, and a CRC32 over everything before it. Any mismatch is reported as a {@link Result} with a reason (the
 * caller logs ONE warning and spins up) and leaves the target field untouched.
 */
public final class SeasonFieldCodec {
    private SeasonFieldCodec() {}

    public static final int MAGIC = 0x53454146; // "SEAF"
    public static final int SCHEMA = 1;

    /** The outcome of a decode: {@code ok}, the saved {@code cursor}, or the {@code problem} that made it unusable. */
    public record Result(boolean ok, long cursor, String problem) {
        static Result bad(String why) { return new Result(false, 0, why); }
    }

    public static byte[] encode(SeasonField f, long modelFingerprint, long cursor) {
        try {
            var head = new ByteArrayOutputStream();
            var h = new DataOutputStream(head);
            h.writeInt(MAGIC);
            h.writeInt(SCHEMA);
            h.writeLong(modelFingerprint);
            h.writeLong(cursor);
            h.writeInt(f.n);
            var body = new ByteArrayOutputStream();
            try (var d = new DataOutputStream(new DeflaterOutputStream(body))) {
                for (float[] a : floatArrays(f)) for (float v : a) d.writeFloat(v);
                d.write(f.flags);
            }
            byte[] payload = body.toByteArray();
            h.writeInt(payload.length);
            h.write(payload);
            h.flush();
            byte[] all = head.toByteArray();
            var crc = new CRC32();
            crc.update(all);
            var out = new ByteArrayOutputStream(all.length + 4);
            out.write(all);
            new DataOutputStream(out).writeInt((int) crc.getValue());
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("season field encode", e);
        }
    }

    /**
     * Decodes {@code data} into {@code target} when the magic, schema, fingerprint, length and CRC all match; otherwise
     * {@code target} is not modified.
     */
    public static Result decodeInto(byte[] data, SeasonField target, long expectedFingerprint) {
        if (data == null || data.length < 4 + 4 + 8 + 8 + 4 + 4 + 4) return Result.bad("truncated");
        var crc = new CRC32();
        crc.update(data, 0, data.length - 4);
        int stored = ((data[data.length - 4] & 255) << 24) | ((data[data.length - 3] & 255) << 16)
                | ((data[data.length - 2] & 255) << 8) | (data[data.length - 1] & 255);
        if (stored != (int) crc.getValue()) return Result.bad("crc mismatch");
        try {
            var in = new DataInputStream(new ByteArrayInputStream(data, 0, data.length - 4));
            if (in.readInt() != MAGIC) return Result.bad("bad magic");
            int schema = in.readInt();
            if (schema != SCHEMA) return Result.bad("unknown schema " + schema);
            long fp = in.readLong();
            if (fp != expectedFingerprint) return Result.bad("model fingerprint differs");
            long cursor = in.readLong();
            int n = in.readInt();
            if (n != target.n) return Result.bad("land index length " + n + " != " + target.n);
            int len = in.readInt();
            if (len < 0 || len != in.available()) return Result.bad("payload length");
            float[][] tmp = new float[10][n];
            byte[] fl = new byte[n];
            try (var inflater = new Inflater();
                 var d = new DataInputStream(new InflaterInputStream(in, inflater))) {
                for (float[] a : tmp) for (int i = 0; i < n; i++) {
                    a[i] = d.readFloat();
                    if (!Float.isFinite(a[i])) return Result.bad("non-finite value");
                }
                d.readFully(fl);
                // The outer CRC covers the envelope. Require exactly one complete stream
                // of the expected shape before any of the field arrays are published.
                if (d.read() != -1 || !inflater.finished() || inflater.getBytesRead() != len)
                    return Result.bad("season field payload length or end marker");
            }
            float[][] dst = floatArrays(target);
            for (int k = 0; k < tmp.length; k++) System.arraycopy(tmp[k], 0, dst[k], 0, n);
            System.arraycopy(fl, 0, target.flags, 0, n);
            return new Result(true, cursor, "");
        } catch (IOException e) {
            return Result.bad("unreadable payload: " + e.getMessage());
        }
    }

    private static float[][] floatArrays(SeasonField f) {
        return new float[][] {f.tDay, f.tWeek, f.g, f.ng, f.s, f.anthCell, f.ice, f.frost, f.nip, f.wet};
    }
}
