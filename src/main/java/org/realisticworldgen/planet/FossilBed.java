package org.realisticworldgen.planet;

import java.util.*;

public final class FossilBed {
    /** The skeleton, or null for a pavement. */
    public final FossilAnatomy.Body body;
    public final int nx, ny, nz;
    /** Cells that are bone (skeleton) or shell/belemnite (pavement); the cells that are coal are a subset of the skeleton's. */
    private final byte[] kind;          // 0 none, 1 bone/core/belemnite, 2 shell ring (pavement only)
    private final byte[] axis;
    private final BitSet coal;
    private final int cells, coalCells;
    /** The seed {@link FossilAnatomy#keep} is asked with. */
    public final long seed;

    private int idx(int x, int y, int z) {return (x * ny + y) * nz + z;}

    private FossilBed(FossilAnatomy.Body body, int nx, int ny, int nz, byte[] kind, byte[] axis, BitSet coal, long seed) {
        this.body = body; this.nx = nx; this.ny = ny; this.nz = nz; this.kind = kind; this.axis = axis; this.coal = coal; this.seed = seed;
        int n = 0, c = coal.cardinality();
        for (byte k : kind) if (k != 0) n++;
        cells = n; coalCells = c;
    }

    /** A skeleton's bed, with its coal. */
    public static FossilBed of(FossilAnatomy.Body b) {
        int nx = b.nx, ny = b.ny, nz = b.nz;
        var kind = new byte[nx * ny * nz]; var axis = new byte[kind.length];
        var cells = new ArrayList<int[]>(b.boneCells());
        for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++)
            if (b.isBone(x, y, z)) {
                int i = (x * ny + y) * nz + z;
                kind[i] = 1; axis[i] = (byte) b.axis(x, y, z); cells.add(new int[]{x, y, z, b.boneIndex(x, y, z)});
            }
        var coal = new BitSet(kind.length);
        long cs = Noise.mix(b.seed * 0x9E3779B97F4A7C15L ^ 0xC0A1C0A1L);
        int target = (int) Math.round(cells.size() * (.075 + .05 * Noise.unit(cs ^ 1)));
        // richness of each bone: squared, so a few bones are seams and most carry little; a fifth carry none
        int bones = b.bones.size();
        var rich = new double[Math.max(1, bones)];
        for (int i = 0; i < rich.length; i++) {double r = Noise.unit(cs ^ (0x51 + i * 0x9E37L)); rich[i] = r < .2 ? 0 : r * r;}
        // seeds: rich bones first (key = hash / richness), ties by the cell's own hash
        int n = cells.size();
        var order = new Integer[n]; var key = new double[n];
        for (int i = 0; i < n; i++) {
            var c = cells.get(i);
            double h = Noise.unit(cs ^ ((c[0] * 73856093L) ^ (c[1] * 19349663L) ^ (c[2] * 83492791L)));
            int bi = c[3]; double w = bi >= 0 && bi < rich.length ? rich[bi] : 0;
            key[i] = h / (w + .015); order[i] = i;
        }
        Arrays.sort(order, Comparator.comparingDouble((Integer i) -> key[i]).thenComparingInt(i -> i));
        int placed = 0;
        for (int o = 0; o < n && placed < target; o++) {
            var c = cells.get(order[o]);
            int a = axis[idx(nx, ny, nz, c[0], c[1], c[2])];
            int dx = a == 0 ? 1 : 0, dy = a == 1 ? 1 : 0, dz = a == 2 ? 1 : 0;
            if (coal.get(idx(nx, ny, nz, c[0], c[1], c[2]))) continue;
            double wu = Noise.unit(cs ^ (0xA11L + o * 31L));
            int want = wu < .2 ? 1 : wu < .6 ? 2 : 3;                                  // runs of 1 to 3, most of them 2 or 3
            want = Math.min(want, target - placed);
            // the run: this cell and the next ones along the bone's axis (it may pass from one bone to the next, a column of
            // vertebrae being one line of bone), forward first and then back, in cells that are bone and not yet coal
            int fwd = 0, back = 0;
            for (int k = 1; k < want; k++) {
                int x = c[0] + k * dx, y = c[1] + k * dy, z = c[2] + k * dz;
                if (x >= nx || y >= ny || z >= nz || kind[idx(nx, ny, nz, x, y, z)] == 0 || coal.get(idx(nx, ny, nz, x, y, z))) break;
                fwd++;
            }
            for (int k = 1; fwd + back + 1 < want; k++) {
                int x = c[0] - k * dx, y = c[1] - k * dy, z = c[2] - k * dz;
                if (x < 0 || y < 0 || z < 0 || kind[idx(nx, ny, nz, x, y, z)] == 0 || coal.get(idx(nx, ny, nz, x, y, z))) break;
                back++;
            }
            int len = fwd + back + 1;
            c = new int[]{c[0] - back * dx, c[1] - back * dy, c[2] - back * dz, c[3]};
            // two runs never touch: no cell of the run has a coal neighbour (six directions) outside the run, so a maximal line of coal
            // along any axis is at most the run itself, 3 cells
            boolean touches = false;
            for (int k = 0; k < len && !touches; k++) {
                int x = c[0] + k * dx, y = c[1] + k * dy, z = c[2] + k * dz;
                for (int f = 0; f < 6 && !touches; f++) {
                    int ax = x + (f == 0 ? 1 : f == 1 ? -1 : 0), ay = y + (f == 2 ? 1 : f == 3 ? -1 : 0), az = z + (f == 4 ? 1 : f == 5 ? -1 : 0);
                    if (ax < 0 || ay < 0 || az < 0 || ax >= nx || ay >= ny || az >= nz) continue;
                    boolean inRun = ax * dx + ay * dy + az * dz >= c[0] * dx + c[1] * dy + c[2] * dz
                            && ax * dx + ay * dy + az * dz < c[0] * dx + c[1] * dy + c[2] * dz + len
                            && (dx != 0 ? ay == c[1] && az == c[2] : dy != 0 ? ax == c[0] && az == c[2] : ax == c[0] && ay == c[1]);
                    if (!inRun && coal.get(idx(nx, ny, nz, ax, ay, az))) touches = true;
                }
            }
            if (touches) continue;
            for (int k = 0; k < len; k++) coal.set(idx(nx, ny, nz, c[0] + k * dx, c[1] + k * dy, c[2] + k * dz));
            placed += len;
        }
        return new FossilBed(b, nx, ny, nz, kind, axis, coal, b.seed);
    }
    private static int idx(int nx, int ny, int nz, int x, int y, int z) {return (x * ny + y) * nz + z;}

    /** An ammonite pavement's bed: one bedding plane (a single layer of cells) turned by {@code quarters} quarter turns. */
    public static FossilBed pavement(long seed, int quarters) {
        var p = FossilAnatomy.pavement(seed);
        boolean swap = (quarters & 1) == 1;
        int nx = swap ? p.h() : p.w(), nz = swap ? p.w() : p.h();
        var kind = new byte[nx * nz]; var axis = new byte[nx * nz];
        for (int i = 0; i < p.w(); i++) for (int j = 0; j < p.h(); j++) {
            int k = p.kindAt(i, j);
            if (k == 0) continue;
            int x, z, w = p.w(), h = p.h();
            switch (quarters & 3) {
                case 0 -> {x = i; z = j;}
                case 1 -> {x = h - 1 - j; z = i;}
                case 2 -> {x = w - 1 - i; z = h - 1 - j;}
                default -> {x = j; z = w - 1 - i;}
            }
            kind[x * nz + z] = (byte) (k == 1 ? 2 : 1);
            int a = p.axis()[i * h + j];                    // 0 along pavement x, 1 along pavement y
            axis[x * nz + z] = (byte) (k == 3 ? ((a == 0) == !swap ? 0 : 2) : 1);
        }
        return new FossilBed(null, nx, 1, nz, kind, axis, new BitSet(), seed);
    }

    public boolean isPavement() {return body == null;}
    /** Whether the grid cell is part of the fossil (bone, shell or core). */
    public boolean bone(int x, int y, int z) {return x >= 0 && y >= 0 && z >= 0 && x < nx && y < ny && z < nz && kind[idx(x, y, z)] != 0;}
    public boolean coal(int x, int y, int z) {return bone(x, y, z) && coal.get(idx(x, y, z));}
    /** A pavement's shell-ring cell (calcite), as against a core or belemnite (bone). */
    public boolean ring(int x, int y, int z) {return bone(x, y, z) && kind[idx(x, y, z)] == 2;}
    /** The block axis of the cell (0 x, 1 y, 2 z). */
    public int axis(int x, int y, int z) {return bone(x, y, z) ? axis[idx(x, y, z)] : 0;}
    public int cells() {return cells;}
    public int coalCells() {return coalCells;}
    public double coalShare() {return cells == 0 ? 0 : coalCells / (double) cells;}
}
