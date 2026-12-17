package org.realisticworldgen.planet.atmosphere;

import java.nio.ByteBuffer;

/**
 * One tropical cyclone, tornado, waterspout or band tornado as the frame and the window packet carry it: exactly 32 bytes,
 * big-endian (SEVERE-VORTICES 4, task SV-1):
 * <pre>
 *   idLow   int32   low 32 bits of the id           kind   u8  0 TC, 1 TORNADO, 2 WATERSPOUT, 3 BAND_TORNADO, 4 LANDSPOUT
 *   stage   u8      the object's stage ordinal      x, z   float32 blocks
 *   vx, vz  int8    0.25 m/s                         vmaxQ  u8  0.5 m/s (0 to 127.5); a tornado's current wind
 *   sizeQ   u16     TC: rmw blocks; tornado: rc at 1/16 block
 *   outerQ  u16     TC: r17 at 2 blocks; tornado: 0  dpQ    u8  core deficit, 0.5 hPa (0 to 127.5)
 *   shapeQ  u8      TC: b x 100; tornado: 0          ageQ, lifeQ  u16 each, 4-tick steps
 *   baseYQ  u16     1/8 block from Y -64 (as CellRec) eyeQ   u8  TC: eye radius at 8 blocks; tornado: funnel reach x 255
 *   phaseQ  u8      TC: INTEGRATED band phase, 2 pi / 256 steps; tornado: 0 (the wobble is a pure function of age and idLow)
 *   flags   u8      bit0 anticyclonic, bit1 commanded, bit2 over water, bit3 touchdown
 * </pre>
 * 4 + 1 + 1 + 8 + 2 + 1 + 2 + 2 + 1 + 1 + 4 + 2 + 1 + 1 + 1 = 32 bytes. There is no wobble period in the record.
 *
 * <p>The canonical constructor clamps every component to its wire range and never throws; {@link FrameQuantizer} counts the
 * clamps before it builds a record. {@link #read} refuses an unknown kind or flag bit. Pure: imports only {@code java.*}.
 */
public record VortexRec(int idLow, int kind, int stage, float x, float z, int vx, int vz, int vmaxQ, int sizeQ, int outerQ,
                        int dpQ, int shapeQ, int ageQ, int lifeQ, int baseYQ, int eyeQ, int phaseQ, int flags) {

    /** Bytes of one vortex record on the wire. */
    public static final int BYTES = 32;

    public static final int KIND_CYCLONE = 0, KIND_TORNADO = 1, KIND_WATERSPOUT = 2, KIND_BAND_TORNADO = 3, KIND_LANDSPOUT = 4;
    public static final int FLAG_ANTICYCLONIC = 1, FLAG_COMMANDED = 2, FLAG_OVER_WATER = 4, FLAG_TOUCHDOWN = 8;
    public static final int FLAG_MASK = 15;

    /** Wire scales (the quantiser and the readers share them). */
    public static final double VELOCITY_STEP = 0.25, VMAX_STEP = 0.5, TORNADO_SIZE_STEP = 1.0 / 16.0, OUTER_STEP = 2.0,
            DP_STEP = 0.5, SHAPE_STEP = 0.01, TICK_STEP = 4.0, BASE_STEP = 0.125, EYE_STEP = 8.0, REACH_STEP = 1.0 / 255.0;

    public VortexRec {
        kind = Math.clamp(kind, 0, KIND_LANDSPOUT);
        stage = Math.clamp(stage, 0, 255);
        vx = Math.clamp(vx, -128, 127);
        vz = Math.clamp(vz, -128, 127);
        vmaxQ = Math.clamp(vmaxQ, 0, 255);
        sizeQ = Math.clamp(sizeQ, 0, 0xFFFF);
        outerQ = Math.clamp(outerQ, 0, 0xFFFF);
        dpQ = Math.clamp(dpQ, 0, 255);
        shapeQ = Math.clamp(shapeQ, 0, 255);
        ageQ = Math.clamp(ageQ, 0, 0xFFFF);
        lifeQ = Math.clamp(lifeQ, 0, 0xFFFF);
        baseYQ = Math.clamp(baseYQ, 0, 0xFFFF);
        eyeQ = Math.clamp(eyeQ, 0, 255);
        phaseQ = Math.clamp(phaseQ, 0, 255);
        flags = Math.clamp(flags, 0, 255);
    }

    /** True for a tropical cyclone record. */
    public boolean isCyclone() {
        return kind == KIND_CYCLONE;
    }

    public boolean anticyclonic() {
        return (flags & FLAG_ANTICYCLONIC) != 0;
    }

    public boolean commanded() {
        return (flags & FLAG_COMMANDED) != 0;
    }

    public boolean overWater() {
        return (flags & FLAG_OVER_WATER) != 0;
    }

    public boolean touchdown() {
        return (flags & FLAG_TOUCHDOWN) != 0;
    }

    /** Maximum wind, m/s (a tornado's current wind). */
    public double vmax() {
        return vmaxQ * VMAX_STEP;
    }

    /** A cyclone's radius of maximum wind, blocks. */
    public double rmw() {
        return sizeQ;
    }

    /** A tornado's core radius, blocks. */
    public double rc() {
        return sizeQ * TORNADO_SIZE_STEP;
    }

    /** A cyclone's gale radius {@code r17}, blocks. */
    public double r17() {
        return outerQ * OUTER_STEP;
    }

    /** Holland shape parameter of a cyclone. */
    public double shapeB() {
        return shapeQ * SHAPE_STEP;
    }

    /** Core pressure deficit, hPa. */
    public double deficitHpa() {
        return dpQ * DP_STEP;
    }

    /** Age and lifetime, ticks. */
    public long ageTicks() {
        return (long) (ageQ * TICK_STEP);
    }

    public long lifeTicks() {
        return (long) (lifeQ * TICK_STEP);
    }

    /** A cyclone's eye radius, blocks. */
    public double eyeRadius() {
        return eyeQ * EYE_STEP;
    }

    /** A tornado's funnel reach, 0 to 1. */
    public double funnelReach() {
        return eyeQ * REACH_STEP;
    }

    /** The cloud base, absolute Y. */
    public float baseY() {
        return (float) (baseYQ * BASE_STEP - 64.0);
    }

    /** This record moved to block {@code (nx, nz)} (the packet builder's minimum image on a wrapped map); all else equal. */
    public VortexRec withPosition(float nx, float nz) {
        return new VortexRec(idLow, kind, stage, nx, nz, vx, vz, vmaxQ, sizeQ, outerQ, dpQ, shapeQ, ageQ, lifeQ, baseYQ,
                eyeQ, phaseQ, flags);
    }

    /** Writes the 32 bytes at the buffer's position, big-endian. */
    public void write(ByteBuffer b) {
        b.putInt(idLow).put((byte) kind).put((byte) stage).putFloat(x).putFloat(z).put((byte) vx).put((byte) vz)
                .put((byte) vmaxQ).putShort((short) sizeQ).putShort((short) outerQ).put((byte) dpQ).put((byte) shapeQ)
                .putShort((short) ageQ).putShort((short) lifeQ).putShort((short) baseYQ).put((byte) eyeQ)
                .put((byte) phaseQ).put((byte) flags);
    }

    /**
     * Reads 32 bytes at the buffer's position, big-endian. Throws {@link IllegalArgumentException} for a kind above 4 or a
     * flag bit above bit 3 (a corrupt record, which the receiver drops with its packet).
     */
    public static VortexRec read(ByteBuffer b) {
        int idLow = b.getInt(), kind = b.get() & 0xFF, stage = b.get() & 0xFF;
        float x = b.getFloat(), z = b.getFloat();
        int vx = b.get(), vz = b.get(), vmaxQ = b.get() & 0xFF, sizeQ = b.getShort() & 0xFFFF, outerQ = b.getShort() & 0xFFFF;
        int dpQ = b.get() & 0xFF, shapeQ = b.get() & 0xFF, ageQ = b.getShort() & 0xFFFF, lifeQ = b.getShort() & 0xFFFF;
        int baseYQ = b.getShort() & 0xFFFF, eyeQ = b.get() & 0xFF, phaseQ = b.get() & 0xFF, flags = b.get() & 0xFF;
        if (kind > KIND_LANDSPOUT) throw new IllegalArgumentException("bad vortex kind " + kind);
        if ((flags & ~FLAG_MASK) != 0) throw new IllegalArgumentException("unknown vortex flags " + flags);
        return new VortexRec(idLow, kind, stage, x, z, vx, vz, vmaxQ, sizeQ, outerQ, dpQ, shapeQ, ageQ, lifeQ, baseYQ, eyeQ,
                phaseQ, flags);
    }
}
