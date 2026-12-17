package org.realisticworldgen.planet.atmosphere;

import java.nio.ByteBuffer;

/**
 * One synoptic low or high as the frame and the packet carry it: exactly 24 bytes (ATMOSPHERE-DESIGN 4.3, task T21).
 *
 * <p>The design gives the size (24 bytes) and not the layout, so this is the layout chosen for phase 1, big-endian:
 * <pre>
 *   idLow      int32   low 32 bits of the system id
 *   x, z       float32 centre, blocks
 *   vx, vz     int8    velocity, 0.25 m/s steps (about ±32 m/s)
 *   coreR      u16     core radius {@code Rm}, blocks
 *   dpPeakQ    int8    peak pressure anomaly, 0.125 hPa steps (about ±16 hPa)
 *   dpLatentQ  int8    latent part of it, 0.125 hPa steps
 *   sign       u8      0 LOW, 1 HIGH
 *   reserved   u8      zero
 *   ageQ       u16     age, 4-tick steps
 *   lifeQ      u16     lifetime, 4-tick steps
 * </pre>
 *
 * <p>The canonical constructor clamps every component to its wire range and never throws; {@link FrameQuantizer} counts
 * the clamps before it builds a record. Pure: imports only {@code java.*}.
 */
public record SysRec(int idLow, float x, float z, int vx, int vz, int coreR, int dpPeakQ, int dpLatentQ, int sign,
                     int reserved, int ageQ, int lifeQ) {

    /** Bytes of one system record on the wire. */
    public static final int BYTES = 24;

    public SysRec {
        vx = Math.clamp(vx, -128, 127);
        vz = Math.clamp(vz, -128, 127);
        coreR = Math.clamp(coreR, 0, 0xFFFF);
        dpPeakQ = Math.clamp(dpPeakQ, -128, 127);
        dpLatentQ = Math.clamp(dpLatentQ, -128, 127);
        sign = Math.clamp(sign, 0, 1);
        reserved = 0;
        ageQ = Math.clamp(ageQ, 0, 0xFFFF);
        lifeQ = Math.clamp(lifeQ, 0, 0xFFFF);
    }

    /** This record moved to block {@code (nx, nz)} (the packet builder's minimum image on a wrapped map); all else equal. */
    public SysRec withPosition(float nx, float nz) {
        return new SysRec(idLow, nx, nz, vx, vz, coreR, dpPeakQ, dpLatentQ, sign, reserved, ageQ, lifeQ);
    }

    /** Writes the 24 bytes at the buffer's position, big-endian. */
    public void write(ByteBuffer b) {
        b.putInt(idLow).putFloat(x).putFloat(z).put((byte) vx).put((byte) vz).putShort((short) coreR)
                .put((byte) dpPeakQ).put((byte) dpLatentQ).put((byte) sign).put((byte) 0)
                .putShort((short) ageQ).putShort((short) lifeQ);
    }

    /** Reads 24 bytes at the buffer's position, big-endian. */
    public static SysRec read(ByteBuffer b) {
        return new SysRec(b.getInt(), b.getFloat(), b.getFloat(), b.get(), b.get(), b.getShort() & 0xFFFF, b.get(),
                b.get(), b.get() & 0xFF, b.get() & 0xFF, b.getShort() & 0xFFFF, b.getShort() & 0xFFFF);
    }
}
