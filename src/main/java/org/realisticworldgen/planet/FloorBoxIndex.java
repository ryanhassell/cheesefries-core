package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * RIVER-TYPES-V2 VF-2b (design 4.3, "Seams"): the BOX INDEX over the valley-floor tables, for the FineErosion tile gather. Given a
 * tile (a box in the unfolded frame of one face) it returns every reach whose floor reaches the tile, and no other.
 *
 * <h2>What a floor reaches</h2>
 * A reach's floor is cut into {@link #GROUPS} groups of four station segments. A group's BOX is the bounding box of the floor
 * outline sampled at its stations and its half stations (the axis point and the axis point moved out along the normal by the
 * table's {@code F} on each side; a half station takes the larger of its two neighbours), plus one block
 * ({@link #SLACK}). A reach reaches a tile when one of its group boxes meets the tile's box. That is the definition the brute-force
 * gather ({@link #bruteForce}) and the tests use; the bucket grid only makes it fast.
 *
 * <h2>Seams</h2>
 * Boxes are stored in the CANONICAL frame of the planet, as the sampler reads it, and a query is mapped into the same frame:
 * <ul>
 * <li>BOUNDED: the box clipped to the plane (a floor never leaves it; the walk stops 4 blocks inside the edge).</li>
 * <li>WRAPPED: the box cut at the period and every piece moved back into the base period, so a floor that crosses the seam is
 *     found from either side.</li>
 * <li>CUBE: the part of the box that lies on a tile of the net is kept as it is (the five plain edges are block boundaries). The
 *     part outside the net is the unfolded surface across a tile edge (CubeAtlas): it is cut into lattice cells
 *     ({@code CubeAtlas}'s tile edges lie on the lattice) and each cell is folded through {@link CubeAtlas#fold(int, double, double, int)}
 *     with the reach's own face as home, onto the face it arrives on. Folding is a rigid motion, so a floor that crosses a face
 *     edge is found from the other face exactly as from its own (the CUBE seam test).</li>
 * </ul>
 * A cell past a cube corner (the notch the net cannot lay out) folds by the convention of {@code CubeAtlas}, not by geometry.
 *
 * <h2>Storage</h2>
 * The pieces are four floats and an owner slot each; a bucket grid in compressed rows (bucket starts and piece ids) over the
 * canonical plane, buckets {@link #bucket()} blocks wide. No hashing order is involved: the same tables give the same index, and a
 * query returns the slots ascending.
 */
public final class FloorBoxIndex {
    /** Groups per reach and segments in each ({@code STATIONS - 1 = 16 = 4 x 4}). */
    public static final int GROUPS = 4, SEGMENTS = (ValleyFloors.STATIONS - 1) / GROUPS;
    /** Blocks added around a group's outline box. */
    public static final double SLACK = 1;

    private final PlanetGrid grid;
    private final RiverNetwork rivers;
    private final ValleyFloors tables;
    private final double netMinX, netMinZ, netMaxX, netMaxZ;
    private final int bucket, bucketsX, bucketsZ;
    private final float[] box;
    private final int[] owner, start, entries;

    private FloorBoxIndex(PlanetGrid grid, RiverNetwork rivers, ValleyFloors tables, double[] pieceBoxes, int[] owner) {
        this.grid = grid;
        this.rivers = rivers;
        this.tables = tables;
        double[] net = net(grid.config.topology(), grid.config.side());
        netMinX = net[0]; netMinZ = net[1]; netMaxX = net[2]; netMaxZ = net[3];
        int b = 128;
        while (((long) Math.ceil((netMaxX - netMinX) / b)) * (long) Math.ceil((netMaxZ - netMinZ) / b) > (1 << 22)) b <<= 1;
        bucket = b;
        bucketsX = (int) Math.ceil((netMaxX - netMinX) / b);
        bucketsZ = (int) Math.ceil((netMaxZ - netMinZ) / b);
        int n = owner.length, buckets = bucketsX * bucketsZ;
        box = new float[4 * n];
        for (int i = 0; i < 4 * n; i++) box[i] = (float) pieceBoxes[i];
        this.owner = owner;
        int[] counts = new int[buckets + 1];
        for (int i = 0; i < n; i++) {
            for (int z = cellZ(box[4 * i + 1]); z <= cellZ(box[4 * i + 3]); z++) for (int x = cellX(box[4 * i]); x <= cellX(box[4 * i + 2]); x++) counts[z * bucketsX + x + 1]++;
        }
        for (int c = 0; c < buckets; c++) counts[c + 1] += counts[c];
        int[] fill = new int[buckets];
        int[] ents = new int[counts[buckets]];
        for (int i = 0; i < n; i++) {
            for (int z = cellZ(box[4 * i + 1]); z <= cellZ(box[4 * i + 3]); z++) for (int x = cellX(box[4 * i]); x <= cellX(box[4 * i + 2]); x++) {
                int c = z * bucketsX + x;
                ents[counts[c] + fill[c]++] = i;
            }
        }
        start = counts;
        entries = ents;
    }

    private static double[] net(PlanetConfig.Topology topology, int side) {
        if (topology == PlanetConfig.Topology.CUBE) return new double[]{CubeAtlas.originX(side, 1), CubeAtlas.originZ(side, 2),
                CubeAtlas.originX(side, 5) + side, CubeAtlas.originZ(side, 3) + side};
        return new double[]{-side / 2.0, -side / 2.0, side / 2.0, side / 2.0};
    }

    private int cellX(double x) {
        return Math.clamp((int) Math.floor((x - netMinX) / bucket), 0, bucketsX - 1);
    }

    private int cellZ(double z) {
        return Math.clamp((int) Math.floor((z - netMinZ) / bucket), 0, bucketsZ - 1);
    }

    // ---- build --------------------------------------------------------------------------------------------------------

    /** Builds the index over the tables (reaches in slot order; the group boxes in parallel, the pieces and buckets in order). */
    static FloorBoxIndex build(PlanetGrid grid, RiverNetwork rivers, ValleyFloors tables) {
        int n = tables.reachCount();
        double[] groupBoxes = new double[n * GROUPS * 4];
        IntStream.range(0, n).parallel().forEach(slot -> {
            for (int g = 0; g < GROUPS; g++) groupBox(grid, rivers, tables, slot, g, groupBoxes, (slot * GROUPS + g) * 4);
        });
        // pieces are built by an index-less shell first (the folding needs the topology only), then the real index is made from them
        var shell = new Piecer(grid);
        var list = new PieceList();
        for (int slot = 0; slot < n; slot++) {
            int home = grid.face(tables.cell(slot));
            for (int g = 0; g < GROUPS; g++) {
                int o = (slot * GROUPS + g) * 4;
                int s = slot;
                shell.pieces(home, groupBoxes[o], groupBoxes[o + 1], groupBoxes[o + 2], groupBoxes[o + 3], (a, b, c, d) -> list.add(a, b, c, d, s));
            }
        }
        return new FloorBoxIndex(grid, rivers, tables, list.boxes(), list.owners());
    }

    /** The outline box of one group of a reach, in the unfolded frame of the reach's own face. */
    private static void groupBox(PlanetGrid grid, RiverNetwork rivers, ValleyFloors tables, int slot, int g, double[] out, int at) {
        int from = tables.cell(slot), face = grid.face(from);
        double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i <= 2 * SEGMENTS; i++) {
            int k = g * SEGMENTS + i / 2;
            double t = (g * SEGMENTS + i / 2.0) / (ValleyFloors.STATIONS - 1);
            double[] axis = axis(grid, rivers, from, face, t);
            double fl, fr;
            if ((i & 1) == 0) {fl = tables.f(slot, k, ValleyFloors.LEFT); fr = tables.f(slot, k, ValleyFloors.RIGHT);}
            else {
                fl = Math.max(tables.f(slot, k, ValleyFloors.LEFT), tables.f(slot, k + 1, ValleyFloors.LEFT));
                fr = Math.max(tables.f(slot, k, ValleyFloors.RIGHT), tables.f(slot, k + 1, ValleyFloors.RIGHT));
            }
            double[][] pts = {{axis[0], axis[1]}, {axis[0] - axis[3] * fl, axis[1] + axis[2] * fl}, {axis[0] + axis[3] * fr, axis[1] - axis[2] * fr}};
            for (double[] p : pts) {
                minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
                minZ = Math.min(minZ, p[1]); maxZ = Math.max(maxZ, p[1]);
            }
        }
        out[at] = minX - SLACK; out[at + 1] = minZ - SLACK; out[at + 2] = maxX + SLACK; out[at + 3] = maxZ + SLACK;
    }

    /** {x, z, tx, tz}: the reach's axis point at {@code t} in world blocks of its own face's frame and the unit tangent there
     *  (the station spacing of {@link ValleyFloors}: half a station either side). */
    static double[] axis(PlanetGrid grid, RiverNetwork rivers, int from, int face, double t) {
        double e = .5 / (ValleyFloors.STATIONS - 1);
        double[] at = grid.block(face, rivers.legacyPoint(from, t).x(), rivers.legacyPoint(from, t).z());
        double[] a = grid.block(face, rivers.legacyPoint(from, Math.max(0, t - e)).x(), rivers.legacyPoint(from, Math.max(0, t - e)).z());
        double[] b = grid.block(face, rivers.legacyPoint(from, Math.min(1, t + e)).x(), rivers.legacyPoint(from, Math.min(1, t + e)).z());
        double dx = b[0] - a[0], dz = b[1] - a[1], len = Math.hypot(dx, dz);
        return len > 1e-9 ? new double[]{at[0], at[1], dx / len, dz / len} : new double[]{at[0], at[1], 1, 0};
    }

    // ---- pieces: a box in a face's unfolded frame, as boxes of the canonical frame -----------------------------------

    @FunctionalInterface private interface PieceSink {
        void accept(double minX, double minZ, double maxX, double maxZ);
    }

    private static final class PieceList {
        double[] boxes = new double[256];
        int[] owners = new int[64];
        int n;

        void add(double a, double b, double c, double d, int slot) {
            if (n == owners.length) {owners = Arrays.copyOf(owners, n * 2); boxes = Arrays.copyOf(boxes, n * 8);}
            boxes[4 * n] = a; boxes[4 * n + 1] = b; boxes[4 * n + 2] = c; boxes[4 * n + 3] = d;
            owners[n++] = slot;
        }

        double[] boxes() {return Arrays.copyOf(boxes, 4 * n);}

        int[] owners() {return Arrays.copyOf(owners, n);}
    }

    /** The topology's cut of a box into canonical pieces (shared by the build, the queries and the brute force). */
    private static final class Piecer {
        private final PlanetConfig.Topology topology;
        private final int side;
        private final double lattice;

        Piecer(PlanetGrid grid) {
            topology = grid.config.topology();
            side = grid.config.side();
            lattice = side % 8 == 0 ? 8 : side % 4 == 0 ? 4 : side % 2 == 0 ? 2 : 1;
        }

        void pieces(int home, double x0, double z0, double x1, double z1, PieceSink out) {
            switch (topology) {
                case BOUNDED -> {
                    double h = side / 2.0;
                    double a = Math.max(x0, -h), b = Math.max(z0, -h), c = Math.min(x1, h), d = Math.min(z1, h);
                    if (a <= c && b <= d) out.accept(a, b, c, d);
                }
                case WRAPPED -> {
                    double h = side / 2.0;
                    int kx0 = (int) Math.floor((x0 + h) / side), kx1 = (int) Math.floor((x1 + h) / side);
                    int kz0 = (int) Math.floor((z0 + h) / side), kz1 = (int) Math.floor((z1 + h) / side);
                    for (int kz = kz0; kz <= kz1; kz++) for (int kx = kx0; kx <= kx1; kx++) {
                        double ox = kx * (double) side, oz = kz * (double) side;
                        out.accept(Math.max(x0, ox - h) - ox, Math.max(z0, oz - h) - oz, Math.min(x1, ox + h) - ox, Math.min(z1, oz + h) - oz);
                    }
                }
                case CUBE -> cube(home, x0, z0, x1, z1, out);
            }
        }

        private void cube(int home, double x0, double z0, double x1, double z1, PieceSink out) {
            // the part on the net's tiles stays where it is
            for (int f = 0; f < 6; f++) {
                double ox = CubeAtlas.originX(side, f), oz = CubeAtlas.originZ(side, f);
                double a = Math.max(x0, ox), b = Math.max(z0, oz), c = Math.min(x1, ox + side), d = Math.min(z1, oz + side);
                if (a <= c && b <= d) out.accept(a, b, c, d);
            }
            // the part outside the net is folded by lattice cell, one merged box per face it arrives on
            double h = side / 2.0;
            int i0 = (int) Math.floor((x0 + h) / lattice), i1 = (int) Math.ceil((x1 + h) / lattice) - 1;
            int j0 = (int) Math.floor((z0 + h) / lattice), j1 = (int) Math.ceil((z1 + h) / lattice) - 1;
            if (i1 < i0) i1 = i0;
            if (j1 < j0) j1 = j0;
            double[][] merged = new double[6][];
            for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
                double cx = -h + (i + .5) * lattice, cz = -h + (j + .5) * lattice;
                if (CubeAtlas.faceAt(side, cx, cz) >= 0) continue;
                var place = CubeAtlas.fold(side, cx, cz, home);
                double a = place.x() - lattice / 2, b = place.z() - lattice / 2, c = place.x() + lattice / 2, d = place.z() + lattice / 2;
                var m = merged[place.face()];
                if (m == null) merged[place.face()] = new double[]{a, b, c, d};
                else {m[0] = Math.min(m[0], a); m[1] = Math.min(m[1], b); m[2] = Math.max(m[2], c); m[3] = Math.max(m[3], d);}
            }
            for (double[] m : merged) if (m != null) out.accept(m[0], m[1], m[2], m[3]);
        }
    }

    // ---- reading ------------------------------------------------------------------------------------------------------

    /** Bucket width, blocks. */
    public int bucket() {
        return bucket;
    }

    /** Pieces stored (a group box is one piece, or several where it crosses a WRAPPED seam or leaves a CUBE tile). */
    public int pieceCount() {
        return owner.length;
    }

    /** Piece {@code i} as {minX, minZ, maxX, maxZ} in the canonical frame (pictures and tests). */
    double[] pieceBox(int i) {
        return new double[]{box[4 * i], box[4 * i + 1], box[4 * i + 2], box[4 * i + 3]};
    }

    /** The slot that owns piece {@code i}. */
    int pieceOwner(int i) {
        return owner[i];
    }

    /** Heap held by the index, bytes. */
    public long bytes() {
        return 4L * box.length + 4L * owner.length + 4L * start.length + 4L * entries.length;
    }

    /**
     * Every reach whose floor reaches the box {@code [minX, maxX] x [minZ, maxZ]} given in world block coordinates of
     * {@code face}'s UNFOLDED frame (a FineErosion tile with its margin, which may leave the face; the face is ignored off a CUBE),
     * ascending by slot. See the class comment for what "reaches" means.
     */
    public int[] gather(int face, double minX, double minZ, double maxX, double maxZ) {
        var found = new PieceList();
        new Piecer(grid).pieces(face, minX, minZ, maxX, maxZ, (a, b, c, d) -> {
            int x0 = cellX(a), x1 = cellX(c), z0 = cellZ(b), z1 = cellZ(d);
            for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
                int cell = z * bucketsX + x;
                for (int e = start[cell]; e < start[cell + 1]; e++) {
                    int id = entries[e];
                    if (box[4 * id] <= c && a <= box[4 * id + 2] && box[4 * id + 1] <= d && b <= box[4 * id + 3]) {
                        found.add(0, 0, 0, 0, owner[id]);
                    }
                }
            }
        });
        return unique(found.owners, found.n);
    }

    private static int[] unique(int[] values, int n) {
        Arrays.sort(values, 0, n);
        int m = 0;
        for (int i = 0; i < n; i++) if (i == 0 || values[i] != values[i - 1]) values[m++] = values[i];
        return Arrays.copyOf(values, m);
    }

    /** The same gather by looking at every reach: recomputes each group's box from the tables and the rivers, with no bucket grid
     *  and no stored piece (the tests compare it with {@link #gather}). Ascending slots. */
    public int[] bruteForce(int face, double minX, double minZ, double maxX, double maxZ) {
        var piecer = new Piecer(grid);
        var query = new PieceList();
        piecer.pieces(face, minX, minZ, maxX, maxZ, (a, b, c, d) -> query.add(a, b, c, d, 0));
        int[] found = new int[16];
        int n = 0;
        double[] gb = new double[4];
        for (int slot = 0; slot < tables.reachCount(); slot++) {
            int home = grid.face(tables.cell(slot));
            boolean hit = false;
            for (int g = 0; g < GROUPS && !hit; g++) {
                groupBox(grid, rivers, tables, slot, g, gb, 0);
                var own = new PieceList();
                piecer.pieces(home, gb[0], gb[1], gb[2], gb[3], (a, b, c, d) -> own.add(a, b, c, d, 0));
                for (int p = 0; p < own.n && !hit; p++) for (int q = 0; q < query.n; q++) {
                    // the stored boxes are floats: compare as the index does
                    if ((float) own.boxes[4 * p] <= query.boxes[4 * q + 2] && query.boxes[4 * q] <= (float) own.boxes[4 * p + 2]
                            && (float) own.boxes[4 * p + 1] <= query.boxes[4 * q + 3] && query.boxes[4 * q + 1] <= (float) own.boxes[4 * p + 3]) {hit = true; break;}
                }
            }
            if (hit) {
                if (n == found.length) found = Arrays.copyOf(found, n * 2);
                found[n++] = slot;
            }
        }
        return Arrays.copyOf(found, n);
    }
}
