package org.realisticworldgen.planet.atmosphere;

import java.nio.ByteBuffer;

/**
 * One convective cell as the frame and the packet carry it: exactly 32 bytes (ATMOSPHERE-DESIGN 4.3, task T21).
 *
 * <p>Components are the quantised integers of the wire layout, big-endian, in this order (32 bytes in all):
 * <pre>
 *   idLow      int32   low 32 bits of the cell id
 *   x, z       float32 centre, blocks
 *   vx, vz     int8    velocity, 0.2 m/s steps (about ±25 m/s)
 *   r          u16     precipitation-core radius, blocks
 *   kindStage  u8      kind ordinal in bits 0 to 2, stage ordinal in bits 3 and 4
 *   ageQ       u8      age fraction {@code age / life}, 1/255 steps
 *   wQ         u8      updraft, 0.15 m/s steps (0 to 38 m/s)
 *   coreQ      u8      core precipitation rate, log scale (see {@link FrameQuantizer#logValue})
 *   flashQ     u8      lightning flashes per minute, 0.125 steps
 *   ringR      u16     gust-ring radius, blocks
 *   ringQ      u8      gust-ring strength, 0.1 m/s steps (0 to 25.5 m/s)
 *   coolQ      u8      cold-pool share {@code clamp(cpool / 6, 0, 1)}, 1/255 steps
 *   hailQ      u8      hail diameter, 0.5 mm steps
 *   genFlags   u8      lineage generation in bits 0 to 2 (0 to 7); bits 3 to 7 are reserved and zero
 *   lobeQ      u8      shape phase over one turn, 256 steps
 *   baseQ      u16     cloud base, 1/8 block from Y −64 (covers Y −64 to 8,127.9)
 *   topQ       u8      tower top, 4 blocks above the decoded base
 *   elQ        u8      equilibrium level (anvil), 4 blocks above the decoded base
 * </pre>
 *
 * <p>The canonical constructor clamps every component to its wire range and never throws; {@link FrameQuantizer} counts
 * the clamps before it builds a record, so a record built by the quantiser is never clamped here. Decode helpers return
 * floats in game units. Pure: imports only {@code java.*}.
 */
public record CellRec(int idLow, float x, float z, int vx, int vz, int r, int kindStage, int ageQ, int wQ, int coreQ,
                      int flashQ, int ringR, int ringQ, int coolQ, int hailQ, int genFlags, int lobeQ, int baseQ,
                      int topQ, int elQ) {

    /** Bytes of one cell record on the wire. */
    public static final int BYTES = 32;

    public CellRec {
        vx = Math.clamp(vx, -128, 127);
        vz = Math.clamp(vz, -128, 127);
        r = Math.clamp(r, 0, 0xFFFF);
        kindStage = Math.clamp(kindStage, 0, 0xFF);
        ageQ = Math.clamp(ageQ, 0, 0xFF);
        wQ = Math.clamp(wQ, 0, 0xFF);
        coreQ = Math.clamp(coreQ, 0, 0xFF);
        flashQ = Math.clamp(flashQ, 0, 0xFF);
        ringR = Math.clamp(ringR, 0, 0xFFFF);
        ringQ = Math.clamp(ringQ, 0, 0xFF);
        coolQ = Math.clamp(coolQ, 0, 0xFF);
        hailQ = Math.clamp(hailQ, 0, 0xFF);
        genFlags = Math.clamp(genFlags, 0, 0xFF);
        lobeQ = Math.clamp(lobeQ, 0, 0xFF);
        baseQ = Math.clamp(baseQ, 0, 0xFFFF);
        topQ = Math.clamp(topQ, 0, 0xFF);
        elQ = Math.clamp(elQ, 0, 0xFF);
    }

    /** Writes the 32 bytes at the buffer's position, big-endian. */
    public void write(ByteBuffer b) {
        b.putInt(idLow).putFloat(x).putFloat(z).put((byte) vx).put((byte) vz).putShort((short) r)
                .put((byte) kindStage).put((byte) ageQ).put((byte) wQ).put((byte) coreQ).put((byte) flashQ)
                .putShort((short) ringR).put((byte) ringQ).put((byte) coolQ).put((byte) hailQ).put((byte) genFlags)
                .put((byte) lobeQ).putShort((short) baseQ).put((byte) topQ).put((byte) elQ);
    }

    /** Reads 32 bytes at the buffer's position, big-endian. */
    public static CellRec read(ByteBuffer b) {
        return new CellRec(b.getInt(), b.getFloat(), b.getFloat(), b.get(), b.get(), b.getShort() & 0xFFFF,
                b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF,
                b.getShort() & 0xFFFF, b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF,
                b.get() & 0xFF, b.getShort() & 0xFFFF, b.get() & 0xFF, b.get() & 0xFF);
    }

    /** This record moved to block {@code (nx, nz)} (the packet builder's minimum image on a wrapped map); all else equal. */
    public CellRec withPosition(float nx, float nz) {
        return new CellRec(idLow, nx, nz, vx, vz, r, kindStage, ageQ, wQ, coreQ, flashQ, ringR, ringQ, coolQ, hailQ,
                genFlags, lobeQ, baseQ, topQ, elQ);
    }

    /** Absolute cloud base in blocks (decoded from {@link #baseQ}). */
    public float baseY() {
        return FrameQuantizer.baseYOf(baseQ);
    }

    /** Absolute tower top in blocks: the decoded base plus {@link #topQ} steps of 4 blocks. */
    public float topY() {
        return baseY() + 4f * topQ;
    }

    /** Absolute equilibrium level (anvil base top) in blocks: the decoded base plus {@link #elQ} steps of 4 blocks. */
    public float elY() {
        return baseY() + 4f * elQ;
    }

    /** Lineage generation, 0 to 7. */
    public int generation() {
        return genFlags & 7;
    }

    /** Kind ordinal, 0 to 4 (see {@link ConvectiveCell.Kind}). */
    public int kindOrdinal() {
        return kindStage & 7;
    }

    /** Stage ordinal, 0 to 3 (see {@link ConvectiveCell.Stage}). */
    public int stageOrdinal() {
        return (kindStage >> 3) & 3;
    }
}
