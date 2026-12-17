package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

/**
 * The far window of a packet (ATMOSPHERE-DESIGN 4.3, phase-2 plan P2-2): {@link #SIZE} x {@link #SIZE} cells at
 * {@link #STRIDE} x the near spacing, centred on the global cell {@code (centreX, centreZ)}, {@link #CELL_BYTES} bytes a
 * cell: {@code cloudLow, cloudHigh, precip, lcl, cloudMid} as u8 (the frame's own codes) and {@code hMeanY} as int16
 * big-endian. The far clouds read these columns from the window itself (CR22), so the sampler needs no near-window clamp.
 * Index {@code (i, j)} is the frame's cell {@code (centreX + STRIDE·(i - HALF), centreZ + STRIDE·(j - HALF))}, clamped
 * on a bounded map and wrapped on a wrapped one. Immutable; the byte array is copied on the way in and out. Pure.
 */
public final class FarWindow {
    public static final int SIZE = 13, HALF = 6, STRIDE = 4, CELL_BYTES = 7, CELLS = SIZE * SIZE, BYTES = CELLS * CELL_BYTES;

    /** One field of a far cell. */
    public enum Field {
        CLOUD_LOW(0), CLOUD_HIGH(1), PRECIP(2), LCL(3), CLOUD_MID(4), H_MEAN_Y(5);

        final int offset;

        Field(int offset) {
            this.offset = offset;
        }
    }

    private final int centreX, centreZ;
    private final byte[] data;

    public FarWindow(int centreX, int centreZ, byte[] data) {
        if (data == null || data.length != BYTES) throw new IllegalArgumentException("far window needs " + BYTES + " bytes");
        this.centreX = centreX;
        this.centreZ = centreZ;
        this.data = data.clone();
    }

    /** Builds the far window of {@code f} around global cell {@code (centreX, centreZ)}. */
    public static FarWindow of(WeatherFrame f, int centreX, int centreZ) {
        byte[] out = new byte[BYTES];
        boolean wrapped = f.topology == PlanetConfig.Topology.WRAPPED;
        for (int j = 0; j < SIZE; j++) {
            int gz = map(centreZ + STRIDE * (j - HALF), f.cellsZ, wrapped);
            for (int i = 0; i < SIZE; i++) {
                int gx = map(centreX + STRIDE * (i - HALF), f.cellsX, wrapped);
                int src = (gz * f.cellsX + gx) * WeatherFrame.CELL_BYTES;
                int dst = (j * SIZE + i) * CELL_BYTES;
                out[dst] = f.grid[src + WeatherFrame.Field.CLOUD_LOW.offset];
                out[dst + 1] = f.grid[src + WeatherFrame.Field.CLOUD_HIGH.offset];
                out[dst + 2] = f.grid[src + WeatherFrame.Field.PRECIP.offset];
                out[dst + 3] = f.grid[src + WeatherFrame.Field.LCL.offset];
                out[dst + 4] = f.grid[src + WeatherFrame.Field.CLOUD_MID.offset];
                out[dst + 5] = f.grid[src + WeatherFrame.Field.H_MEAN_Y.offset];
                out[dst + 6] = f.grid[src + WeatherFrame.Field.H_MEAN_Y.offset + 1];
            }
        }
        return new FarWindow(centreX, centreZ, out);
    }

    private static int map(int g, int n, boolean wrapped) {
        return wrapped ? Math.floorMod(g, n) : Math.clamp(g, 0, n - 1);
    }

    public int centreX() { return centreX; }

    public int centreZ() { return centreZ; }

    /** A copy of the {@link #BYTES} bytes, {@link #CELL_BYTES} per cell, row-major. */
    public byte[] data() { return data.clone(); }

    /** The global x index of window column {@code i} (before clamping or wrapping). */
    public int globalX(int i) { return centreX + STRIDE * (i - HALF); }

    /** The global z index of window row {@code j}. */
    public int globalZ(int j) { return centreZ + STRIDE * (j - HALF); }

    /** The raw byte code of a u8 field of cell {@code index} ({@code j · SIZE + i}). */
    public int code(int index, Field f) {
        return data[index * CELL_BYTES + f.offset] & 0xFF;
    }

    /** One field of cell {@code index} in game units: covers by {@link FrameQuantizer#COVER_STEP}, precip by the rate table, LCL in blocks above the mean surface, {@code hMeanY} in blocks. */
    public float value(int index, Field f) {
        int o = index * CELL_BYTES + f.offset;
        return switch (f) {
            case CLOUD_LOW, CLOUD_HIGH, CLOUD_MID -> (float) ((data[o] & 0xFF) * FrameQuantizer.COVER_STEP);
            case PRECIP -> FrameQuantizer.logValue(data[o] & 0xFF, FrameQuantizer.RATE_X0);
            case LCL -> (float) ((data[o] & 0xFF) * FrameQuantizer.LCL_STEP);
            case H_MEAN_Y -> (float) (short) (((data[o] & 0xFF) << 8) | (data[o + 1] & 0xFF));
        };
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FarWindow w && w.centreX == centreX && w.centreZ == centreZ
                && java.util.Arrays.equals(w.data, data);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * centreX + centreZ) + java.util.Arrays.hashCode(data);
    }
}
