package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.ValleyFloorLaw;
import org.realisticworldgen.planet.riverform.ValleyFloorLaw.Cover;
import org.realisticworldgen.planet.riverform.ValleyFloorLaw.Stop;
import org.realisticworldgen.planet.riverform.ValleyFloorOptions;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * RIVER-TYPES-V2 VF-2a (design 3.2, 4.3, 4.4): the per-reach VALLEY-FLOOR TABLES. One pure function per reach of model fields that
 * are fixed before {@code ChannelLayer.build} ({@code riverTerrain()}, the hardness field, {@code rivers}, {@code lakes}, the stored
 * {@code deposit}, {@code uplift}, {@code height} and RT-3's {@code load} / {@code carry}), evaluated at the 17 FineErosion stations
 * {@code t = k/16} on both sides of the reach's traced line by {@link ValleyFloorLaw} (VF-1). Nothing in generation reads the
 * tables yet (VF-3 realises them, the census reads them), so the tables move no terrain.
 *
 * <h2>Determinism</h2>
 * The tables are built in BOTH {@code PlanetModel} constructors from stored fields only, so a planet reloaded from its snapshot
 * hashes equal to the fresh one ({@link #hash()}). A reach's entry depends on that reach and the global fields only, never on the
 * order the reaches are processed in, so the parallel loop writes disjoint slots and any processing order gives the same tables.
 * Everything the walk computes is IEEE arithmetic plus {@code StrictMath}.
 *
 * <h2>Units and conventions</h2>
 * Lengths in blocks, heights in metres. The station inputs read the model as follows:
 * <ul>
 * <li>{@code half} = {@code rivers.channelWidth(r,t,0)}, the cut half width; {@code W = 2 half} is the wetted width (the
 *     {@code RiverPlanform} convention); {@code h = max(effectiveWidth(half), .72 CELL)} is FineErosion's channel half width.</li>
 * <li>{@code D} = {@code rivers.depthLimit(r)}; {@code held = grade(r,t) + 1}; {@code S} = the water slope over one station spacing
 *     either side of {@code t}; {@code Phi} = {@code saturation(r)} (RT-3); {@code uplift} = the cell's uplift, floored at 0 (subsidence does not incise); {@code order} =
 *     {@code drainage.order}.</li>
 * <li>{@code I} (the incised depth) = how far the reach's cell lies below the highest coarse cell of its 3x3 neighbourhood. It is
 *     NOT {@code reliefKeep} (a 0..1 share, see {@link ValleyFloorLaw}). It only matters while {@code R_LV} is non-zero.</li>
 * <li>The walk goes out along the reach line's normal in WORLD BLOCK coordinates ({@code grid.block} / {@code grid.facePoint}), so
 *     a WRAPPED plane is linear and a CUBE walk folds across a seam through the atlas exactly as the sampler does. The planet edge
 *     of a BOUNDED planet acts as the sea, 4 blocks inside. VF-2b adds the seam-equality tests and the box index.</li>
 * <li>Side 0 ({@link #LEFT}) is the normal {@code (-tz, tx)} of the reach's tangent {@code (tx, tz)} in block space, side 1
 *     ({@link #RIGHT}) its opposite.</li>
 * </ul>
 *
 * <h2>Storage (about 154 bytes per reach)</h2>
 * Per reach, 17 stations x 2 sides: {@code F} as a {@code char} in sixteenths of a block, {@code eMax} as a byte in tenths of a
 * metre (to 25.5), {@code swale} as a byte in quarters of a metre (to 63.75) and the stop reason as a nibble; plus one {@code phi}
 * byte (the aggradation share is constant along a reach, as {@code Phi} is a property of its cell). The tables hold the quantised
 * values: what the census and VF-3 read is exactly what is hashed.
 */
public final class ValleyFloors {
    /** Stations per reach ({@code t = k/16}) and sides (0 left, 1 right). */
    public static final int STATIONS = 17, SIDES = 2, LEFT = 0, RIGHT = 1;
    private static final int PER_REACH = STATIONS * SIDES;
    /** Quantisation: F in sixteenths of a block, eMax in tenths of a metre, swale in quarters of a metre. */
    private static final double F_SCALE = 16, E_SCALE = 10, S_SCALE = 4;

    private final ValleyFloorOptions options;
    private final int[] cellOfSlot;
    private final char[] f;
    private final byte[] eMax, swale, stop, phi;
    /** VF-5: per reach, {@code Z_t} (the height of the older floor's tread over the held plain) in tenths of a metre; 0 = no tread. */
    private final byte[] tread;
    private FloorBoxIndex index;
    private long indexNanos;

    private ValleyFloors(ValleyFloorOptions options, int[] cellOfSlot) {
        this.options = options;
        this.cellOfSlot = cellOfSlot;
        int n = cellOfSlot.length;
        f = new char[n * PER_REACH];
        eMax = new byte[n * PER_REACH];
        swale = new byte[n * PER_REACH];
        stop = new byte[(n * PER_REACH + 1) / 2];
        phi = new byte[n];
        tread = new byte[n];
    }

    /**
     * The ground the floor walk reads. {@code RIVER_TERRAIN} is {@code riverTerrain()} (the regional surface, readable the moment the
     * rivers exist); {@code UNCARVED} is the ground FineErosion starts from (every sub-grid form on it, to the lakes' banks), which
     * needs the landforms built after the channel layer and so carries a build-order guard in {@code PlanetModel}. VF-2b measured
     * {@code GAP} (the difference of the two on land walk points near rivers) at a 95th percentile above the 3 m bar on SMALL, so
     * UNCARVED is the production reader (design 3.5 {@code GAP}).
     */
    public enum Reader {RIVER_TERRAIN, UNCARVED}

    /** The reader the production tables are built with. */
    public static final Reader READER = Reader.UNCARVED;

    /** What the tables read. The fields are exactly those fixed before {@code ChannelLayer.build} (design 4.3). */
    public record Inputs(PlanetGrid grid, Drainage drainage, RiverNetwork rivers, LakeGraph lakes, RiverNetwork.Terrain terrain,
            float[] hardness, float[] deposit, float[] uplift, float[] height, float[] load, float[] carry) {}

    // ---- build --------------------------------------------------------------------------------------------------------

    /** Builds the tables, reaches in ascending slot order (any order gives the same tables; see {@link #build(Inputs, ValleyFloorOptions, int[])}). */
    public static ValleyFloors build(Inputs in, ValleyFloorOptions options) {
        return build(in, options, null);
    }

    /**
     * Builds the tables, processing the reaches in {@code order} (a permutation of {@code 0..reachCount-1}; {@code null} is the
     * ascending order). A parallel loop over reaches writing disjoint slots: the result never depends on the order, which the
     * tests assert with a shuffled one.
     */
    public static ValleyFloors build(Inputs in, ValleyFloorOptions options, int[] order) {
        var rivers = in.rivers();
        int n = rivers.reachCount();
        int[] cells = new int[n];
        int count = 0;
        for (int cell = 0; cell < in.grid().count; cell++) if (rivers.contains(cell)) {cells[rivers.reachSlot(cell)] = cell; count++;}
        if (count != n) throw new IllegalStateException("reach slots are not dense: " + count + " of " + n);
        if (order != null) {
            if (order.length != n) throw new IllegalArgumentException("order must list every slot once");
            boolean[] seen = new boolean[n];
            for (int slot : order) {
                if (slot < 0 || slot >= n || seen[slot]) throw new IllegalArgumentException("order must list every slot once");
                seen[slot] = true;
            }
        }
        var tables = new ValleyFloors(options, cells);
        int[] processing = order;
        IntStream.range(0, n).parallel().forEach(i -> tables.compute(in, processing == null ? i : processing[i]));
        long indexStart = System.nanoTime();
        tables.index = FloorBoxIndex.build(in.grid(), in.rivers(), tables);
        tables.indexNanos = System.nanoTime() - indexStart;
        return tables;
    }

    private void compute(Inputs in, int slot) {
        int from = cellOfSlot[slot];
        var grid = in.grid();
        var rivers = in.rivers();
        int face = grid.face(from);
        double spacing = Math.max(1e-3, rivers.smReachMeters(from) / (STATIONS - 1));
        var stations = new ValleyFloorLaw.Station[STATIONS];
        var left = new ValleyFloorLaw.Section[STATIONS];
        var right = new ValleyFloorLaw.Section[STATIONS];
        double phiReach = FluvialErosion.saturation(in.load()[from], in.carry()[from]);
        double incision = incision(in, from);
        double uplift = Math.max(0, in.uplift()[from]); // subsidence (negative uplift) keeps a reach from incising no more than none
        double order = in.drainage().order(from);
        double depth = Math.max(0, rivers.depthLimit(from));
        int[] stem = stem(in, from);
        double tx = 1, tz = 0;
        for (int k = 0; k < STATIONS; k++) {
            double t = k / (double) (STATIONS - 1);
            double half = rivers.legacyChannelWidth(from, t, 0);
            double h = Math.max(rivers.effectiveWidth(from, half), .72 * FineErosion.CELL);
            double t0 = Math.max(0, t - 1. / (STATIONS - 1)), t1 = Math.min(1, t + 1. / (STATIONS - 1));
            double slope = Math.max(0, (rivers.grade(from, t0) - rivers.grade(from, t1)) / Math.max(8, (t1 - t0) * rivers.smReachMeters(from)));
            stations[k] = new ValleyFloorLaw.Station(Math.max(2 * half, .1), h, depth, rivers.grade(from, t) + 1, slope, phiReach, uplift,
                    order, incision);
            var at = block(grid, face, rivers.legacyPoint(from, t));
            var a = block(grid, face, rivers.legacyPoint(from, Math.max(0, t - .5 / (STATIONS - 1))));
            var b = block(grid, face, rivers.legacyPoint(from, Math.min(1, t + .5 / (STATIONS - 1))));
            double dx = b[0] - a[0], dz = b[1] - a[1], len = Math.hypot(dx, dz);
            if (len > 1e-9) {tx = dx / len; tz = dz / len;}
            left[k] = new Walker(in, from, stem, at[0], at[1], -tz, tx);
            right[k] = new Walker(in, from, stem, at[0], at[1], tz, -tx);
        }
        var floor = ValleyFloorLaw.reach(stations, left, right, spacing, options);
        int base = slot * PER_REACH;
        for (int k = 0; k < STATIONS; k++) {
            put(base + k * SIDES + LEFT, floor.fLeft()[k], floor.eMaxLeft()[k], floor.swaleLeft()[k], floor.stopLeft()[k]);
            put(base + k * SIDES + RIGHT, floor.fRight()[k], floor.eMaxRight()[k], floor.swaleRight()[k], floor.stopRight()[k]);
        }
        phi[slot] = (byte) Math.round(255 * floor.phiShare()[0]);
        tread[slot] = (byte) Math.round(10 * ValleyFloorLaw.treadRise(uplift, incision)); // VF-5: from the stored uplift and the reach's incision, never a hash
    }

    /** The reach's cell and the cells it drains through, {@link ValleyFloorLaw#DIVIDE_HOPS} hops downstream ({@code -1} past the sea). */
    private static int[] stem(Inputs in, int from) {
        int[] stem = new int[ValleyFloorLaw.DIVIDE_HOPS + 1];
        stem[0] = from;
        for (int i = 1; i < stem.length; i++) stem[i] = stem[i - 1] < 0 ? -1 : in.drainage().downstream(stem[i - 1]);
        return stem;
    }

    /**
     * VF-2b: one side of one station as the law reads it, for tests and tools: the walk starts at the world block point
     * {@code (ox, oz)} and goes out along the unit normal {@code (nx, nz)}, in the unfolded frame of the reach's own face (a CUBE
     * walk that leaves its tile reads the face it arrives on through the atlas fold, a WRAPPED walk reads the plane again).
     */
    static ValleyFloorLaw.Section section(Inputs in, int fromCell, double ox, double oz, double nx, double nz) {
        return new Walker(in, fromCell, stem(in, fromCell), ox, oz, nx, nz);
    }

    private static double[] block(PlanetGrid grid, int face, RiverNetwork.Point p) {
        return grid.block(face, p.x(), p.z());
    }

    /** {@code I}: how far the reach's coarse cell lies below the highest cell of its 3x3 neighbourhood, metres (at least 0). */
    private static double incision(Inputs in, int from) {
        var grid = in.grid();
        double top = in.height()[from];
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) top = Math.max(top, in.height()[grid.neighbor(from, dx, dz)]);
        return Math.max(0, top - in.height()[from]);
    }

    private void put(int e, double fv, double eMaxV, double swaleV, Stop s) {
        f[e] = (char) Math.min(65535, Math.round(fv * F_SCALE));
        eMax[e] = (byte) Math.min(255, Math.round(eMaxV * E_SCALE));
        swale[e] = (byte) Math.min(255, Math.round(swaleV * S_SCALE));
        int shift = (e & 1) * 4;
        // disjoint slots: the two nibbles of a byte belong to the same reach (PER_REACH is even), so one task writes the byte
        stop[e >> 1] = (byte) ((stop[e >> 1] & ~(0xF << shift)) | (s.ordinal() << shift));
    }

    // ---- the walker: one side of one station -------------------------------------------------------------------------

    /** One side of one station: the ground, the rock, the deposit and the cover along the normal, with the ground memoised
     *  (the law reads every point twice, once for the room and once for the walk). */
    private static final class Walker implements ValleyFloorLaw.Section {
        private final Inputs in;
        private final PlanetGrid grid;
        private final int from, seaLevel;
        private final int[] stem;
        private final double ox, oz, nx, nz;
        private double[] cacheX = new double[64];
        private CubeProjection.FacePoint[] cacheP = new CubeProjection.FacePoint[64];
        private double[] cacheU = new double[64];
        private int cached;

        Walker(Inputs in, int from, int[] stem, double ox, double oz, double nx, double nz) {
            this.in = in; this.grid = in.grid(); this.from = from; this.stem = stem;
            this.ox = ox; this.oz = oz; this.nx = nx; this.nz = nz;
            this.seaLevel = grid.config.seaLevel();
        }

        private int lookup(double x) {
            if (cached > 0) {
                int i = Arrays.binarySearch(cacheX, 0, cached, x);
                if (i >= 0) return i;
            }
            if (cached > 0 && x < cacheX[cached - 1]) return -1; // not monotone: compute without caching
            if (cached == cacheX.length) {
                cacheX = Arrays.copyOf(cacheX, cached * 2);
                cacheP = Arrays.copyOf(cacheP, cached * 2);
                cacheU = Arrays.copyOf(cacheU, cached * 2);
            }
            var p = grid.facePoint(ox + nx * x, oz + nz * x);
            cacheX[cached] = x;
            cacheP[cached] = p;
            cacheU[cached] = height(p);
            return cached++;
        }

        private CubeProjection.FacePoint point(double x) {
            int i = lookup(x);
            return i >= 0 ? cacheP[i] : grid.facePoint(ox + nx * x, oz + nz * x);
        }

        @Override public double ground(double x) {
            int i = lookup(x);
            if (i >= 0) return cacheU[i];
            return height(grid.facePoint(ox + nx * x, oz + nz * x));
        }

        /** The regional ground at a face point. A WRAPPED walk that leaves the plane reads it again from the other side, folded as
         *  the sampler folds (RiverNetwork.terrain); a CUBE point is already on the face it arrived on. */
        private double height(CubeProjection.FacePoint p) {
            double u = p.u(), v = p.v();
            if (grid.config.topology() == PlanetConfig.Topology.WRAPPED) {
                u -= 2 * Math.floor((u + 1) / 2);
                v -= 2 * Math.floor((v + 1) / 2);
            }
            return in.terrain().height(p.face(), u, v);
        }

        @Override public double erodibility(double x) {
            var p = point(x);
            double hardness = grid.interpolate(in.hardness(), p.face(), p.u(), p.v());
            double resistance = Math.clamp((hardness - .2) / .74, 0, 1);
            return StrictMath.exp(StrictMath.log(6) * (.5 - resistance));
        }

        @Override public double deposit(double x) {
            var p = point(x);
            return grid.interpolate(in.deposit(), p.face(), p.u(), p.v());
        }

        @Override public Cover cover(double x) {
            if (grid.config.topology() == PlanetConfig.Topology.BOUNDED) {
                double half = grid.config.side() / 2.0 - 4;
                double bx = ox + nx * x, bz = oz + nz * x;
                if (Math.abs(bx) > half || Math.abs(bz) > half) return Cover.SEA;
            }
            if (ground(x) < seaLevel) return Cover.SEA;
            int cell = grid.cellAt(ox + nx * x, oz + nz * x);
            if (in.lakes().lake(cell) >= 0) return Cover.NEIGHBOUR;
            if (cell != from && cell != stem[1] && in.rivers().contains(cell) && inChannel(cell, ox + nx * x, oz + nz * x)) return Cover.NEIGHBOUR;
            return Cover.LAND;
        }

        /** Whether a block point lies inside another reach's channel (its half width, as FineErosion.channel). The point is read in the
         *  grid frame of the cell it falls in: on a CUBE a point past a turned seam is folded onto the face it arrives on first. */
        private boolean inChannel(int cell, double bx, double bz) {
            double cw = grid.config.cellWidth();
            double gx, gz;
            if (grid.config.topology() == PlanetConfig.Topology.CUBE) {
                var p = grid.facePoint(bx, bz);
                gx = (p.u() + 1) * grid.n * .5 - .5;
                gz = (p.v() + 1) * grid.n * .5 - .5;
            } else {
                gx = (bx + grid.config.side() / 2.0) / cw - .5;
                gz = (bz + grid.config.side() / 2.0) / cw - .5;
            }
            var rivers = in.rivers();
            long projection = rivers.legacyProject(cell, gx, gz);
            double t = Math.clamp(RiverNetwork.parameter(projection), 0, 1);
            double d = Math.sqrt(RiverNetwork.distanceSquared(projection)) * cw;
            double half = rivers.legacyChannelWidth(cell, t, 0);
            return d <= Math.max(rivers.effectiveWidth(cell, half), .72 * FineErosion.CELL);
        }

        @Override public boolean drains(double x) {
            int cell = grid.cellAt(ox + nx * x, oz + nz * x);
            var drainage = in.drainage();
            for (int hop = 0; hop <= ValleyFloorLaw.DIVIDE_HOPS && cell >= 0; hop++) {
                for (int s : stem) if (s == cell) return true;
                cell = drainage.downstream(cell);
            }
            return false;
        }
    }

    // ---- reading ------------------------------------------------------------------------------------------------------

    public ValleyFloorOptions options() {
        return options;
    }

    /** How many reaches the tables hold (one slot per reach of the {@link RiverNetwork}). */
    public int reachCount() {
        return cellOfSlot.length;
    }

    /** The coarse cell that owns a slot ({@code RiverNetwork.reachSlot} is the inverse). */
    public int cell(int slot) {
        return cellOfSlot[slot];
    }

    /** The slot of a reach's cell, or -1 when the cell has no reach. */
    public int slotOf(int cell) {
        int i = Arrays.binarySearch(cellOfSlot, cell);
        return i >= 0 ? i : -1;
    }

    private static int entry(int slot, int station, int side) {
        return slot * PER_REACH + station * SIDES + side;
    }

    /** {@code F}: the floor's half width from the reach line, blocks (at least the channel half width). */
    public double f(int slot, int station, int side) {
        return f[entry(slot, station, side)] / F_SCALE;
    }

    /** The tallest bank the floor took in, metres. */
    public double eMax(int slot, int station, int side) {
        return (eMax[entry(slot, station, side)] & 0xFF) / E_SCALE;
    }

    /** The deepest ground below the plain inside the floor, metres. */
    public double swale(int slot, int station, int side) {
        return (swale[entry(slot, station, side)] & 0xFF) / S_SCALE;
    }

    /** Why the walk ended on this side of this station. */
    public Stop stop(int slot, int station, int side) {
        int e = entry(slot, station, side);
        return Stop.values()[(stop[e >> 1] >> ((e & 1) * 4)) & 0xF];
    }

    /** The aggradation share {@code clamp((Phi - .3)/.5, 0, 1)} of the reach: high-supply reaches fill their floor. */
    public double phiShare(int slot) {
        return (phi[slot] & 0xFF) / 255.;
    }

    /** VF-5: {@code Z_t}, the height of the reach's tread tier over the held plain, metres (0 = the reach left no terrace). */
    public double tread(int slot) {
        return (tread[slot] & 0xFF) / 10.;
    }

    /** The room ratio {@code rho = (F+ + F-) / W} at a station, for a wetted width {@code W} (design 3.5). */
    public double rho(int slot, int station, double width) {
        return (f(slot, station, LEFT) + f(slot, station, RIGHT)) / width;
    }

    /** The stop reasons over every station and side: counts indexed by {@link Stop#ordinal()}. */
    public long[] stopHistogram() {
        long[] counts = new long[Stop.values().length];
        for (int e = 0; e < reachCount() * PER_REACH; e++) counts[(stop[e >> 1] >> ((e & 1) * 4)) & 0xF]++;
        return counts;
    }

    /** VF-2b: the box index for the tile gather, built with the tables from the same stored values (it holds no table state of its own,
     *  so it is not part of {@link #hash()}). */
    public FloorBoxIndex index() {
        return index;
    }

    /** Time spent building the box index, nanoseconds (part of the build, reported apart from the tables). */
    public long indexNanos() {
        return indexNanos;
    }

    /** Heap held by the tables, bytes (the arrays; the object header is not counted). */
    public long bytes() {
        return 4L * cellOfSlot.length + 2L * f.length + eMax.length + swale.length + stop.length + phi.length + tread.length;
    }

    /** FNV-1a over every stored value in slot order: equal tables hash equal (the RELOAD and determinism tests). */
    public long hash() {
        long h = 0xcbf29ce484222325L;
        h = mix(h, cellOfSlot.length);
        for (int c : cellOfSlot) h = mix(h, c);
        for (char c : f) h = mix(h, c);
        for (byte b : eMax) h = mix(h, b & 0xFF);
        for (byte b : swale) h = mix(h, b & 0xFF);
        for (byte b : stop) h = mix(h, b & 0xFF);
        for (byte b : phi) h = mix(h, b & 0xFF);
        for (byte b : tread) h = mix(h, b & 0xFF);
        return h;
    }

    private static long mix(long h, long v) {
        return (h ^ v) * 0x100000001b3L;
    }
}
