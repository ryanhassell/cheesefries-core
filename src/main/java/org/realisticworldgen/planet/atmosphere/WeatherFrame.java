package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One quantised atmosphere frame: the whole planet's grid and objects as the server publishes them (ATMOSPHERE-DESIGN
 * 4.1 and 4.3, task T21). Immutable: every array is copied on the way in and out.
 *
 * <p>The grid is {@link #CELL_BYTES} bytes per atmos cell, row-major with the cell index of {@link AtmosGrid}: cell
 * {@code (gx, gz)} of a frame is at {@code gz · cellsX + gx}, with {@code gz = face · n + z} so a cube's faces stack as
 * rows. {@link #value} decodes one field of one cell to a float; {@link #flag} reads one bit of the flag byte.
 *
 * <p>A window ({@link #window}) is the same kind of frame over a sub-grid whose origin is a global index, so the cell at
 * window index {@code (i, j)} is the frame's cell at {@code (originX + i, originZ + j)}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}.
 */
public final class WeatherFrame {

    /** Bytes of one atmos cell in the grid (4.3, revision 2). */
    public static final int CELL_BYTES = 19;

    // An overview can read every column. Decode the 256 possible rate bytes once.
    private static final float[] RATES = new float[256];
    static {
        for (int i = 0; i < RATES.length; i++) RATES[i] = FrameQuantizer.logValue(i, FrameQuantizer.RATE_X0);
    }

    /** Gap, in blocks, a window keeps around its box for the cell and system lists (4.3: cells within 26 km, systems within 60 km). */
    static final double CELL_MARGIN_BLOCKS = 26_000.0;
    static final double SYSTEM_MARGIN_BLOCKS = 60_000.0;

    /** One decoded field of a grid cell, with its byte offset in the cell and its width in bytes (4.3 order). */
    public enum Field {
        CLOUD_LOW(0, 1), CLOUD_HIGH(1, 1), CLOUD_WATER(2, 1), PRECIP(3, 1), RAIN_FRAC(4, 1), FLAGS(5, 1),
        WIND_X(6, 1), WIND_Z(7, 1), T_SURF(8, 1), RH(9, 1), CAPE(10, 1), P_PRIME(11, 1), H_MEAN_Y(12, 2),
        LCL(14, 1), EL(15, 1), CLOUD_MID(16, 1), LOW_TYPE(17, 1), T_DAY(18, 1);

        final int offset;
        final int width;

        Field(int offset, int width) {
            this.offset = offset;
            this.width = width;
        }
    }

    /** Flag bits of the flag byte (4.3). */
    public static final int FLAG_FREEZING = 0, FLAG_FOG = 1, FLAG_RING_COOLING = 2, FLAG_DRIZZLE = 3, FLAG_SLEET = 4;

    final long step, tick, sourceId;
    final int originX, originZ, cellsX, cellsZ;
    /** Size of the whole planet grid this frame (or window) belongs to, in cells: a window keeps its source's. */
    final int globalCellsX, globalCellsZ;
    final double cellWidth;
    // The translation rate used for the step ending here. Retain it with this frame so a later speed
    // command cannot move a held cloud deck or rescale the real wind inferred from a storm's velocity.
    final double motionScale;

    /** Translation scale used when this frame was computed, even if the server rule has since changed. */
    public double motionScale() { return motionScale; }
    final PlanetConfig.Topology topology;
    final int health;
    final float seasonPhase, sunFrac;
    final byte[] grid;
    final CellRec[] cells;
    final SysRec[] systems;
    /** Severe vortices (SV-1), sorted by id; empty while none is alive (SV-20: {@link VortexParams#ENABLED} is on). */
    final VortexRec[] vortices;
    /** Physical vx,z in record order. Absent on ordinary packet windows, whose bytes encode travel only. */
    private final double[] vortexVelocities;
    final int clamped;

    /** The empty vortex list of a frame without one (never mutated). */
    static final VortexRec[] NO_VORTICES = new VortexRec[0];

    /** A frame without vortices: the constructor of phase 1 and 2, kept so every existing caller is unchanged. */
    WeatherFrame(long step, long tick, long sourceId, int originX, int originZ, int cellsX, int cellsZ,
                 int globalCellsX, int globalCellsZ, double cellWidth, PlanetConfig.Topology topology, int health,
                 float seasonPhase, float sunFrac, byte[] grid, CellRec[] cells, SysRec[] systems, int clamped) {
        this(step, tick, sourceId, originX, originZ, cellsX, cellsZ, globalCellsX, globalCellsZ, cellWidth, topology,
                health, seasonPhase, sunFrac, grid, cells, systems, NO_VORTICES, clamped);
    }

    /** Windows carry no rule field. Capture the synchronized speed once at receipt. */
    WeatherFrame(long step, long tick, long sourceId, int originX, int originZ, int cellsX, int cellsZ,
                 int globalCellsX, int globalCellsZ, double cellWidth, PlanetConfig.Topology topology, int health,
                 float seasonPhase, float sunFrac, byte[] grid, CellRec[] cells, SysRec[] systems, VortexRec[] vortices,
                 int clamped) {
        this(step, tick, sourceId, originX, originZ, cellsX, cellsZ, globalCellsX, globalCellsZ, cellWidth, topology,
                health, seasonPhase, sunFrac, grid, cells, systems, vortices, clamped, AtmosMotion.scale());
    }

    /** Built by {@link FrameQuantizer} and {@link #window}. Arrays are copied here. */
    WeatherFrame(long step, long tick, long sourceId, int originX, int originZ, int cellsX, int cellsZ,
                 int globalCellsX, int globalCellsZ, double cellWidth, PlanetConfig.Topology topology, int health,
                 float seasonPhase, float sunFrac, byte[] grid, CellRec[] cells, SysRec[] systems, VortexRec[] vortices,
                 int clamped, double motionScale) {
        this(step, tick, sourceId, originX, originZ, cellsX, cellsZ, globalCellsX, globalCellsZ, cellWidth, topology,
                health, seasonPhase, sunFrac, grid, cells, systems, vortices, clamped, motionScale, null);
    }

    WeatherFrame(long step, long tick, long sourceId, int originX, int originZ, int cellsX, int cellsZ,
                 int globalCellsX, int globalCellsZ, double cellWidth, PlanetConfig.Topology topology, int health,
                 float seasonPhase, float sunFrac, byte[] grid, CellRec[] cells, SysRec[] systems, VortexRec[] vortices,
                 int clamped, double motionScale, double[] physicalXZ) {
        this.motionScale = AtmosMotion.clamp(motionScale);
        if (physicalXZ != null && physicalXZ.length != 2 * vortices.length) {
            throw new IllegalArgumentException("Expected two velocity components per vortex");
        }
        this.vortexVelocities = physicalXZ == null || physicalXZ.length == 0 ? null : physicalXZ.clone();
        if (vortexVelocities != null) {
            for (double v : vortexVelocities) {
                if (!Float.isFinite((float) (v * this.motionScale))) {
                    throw new IllegalArgumentException("Invalid vortex velocity");
                }
            }
        }
        this.step = step;
        this.tick = tick;
        this.sourceId = sourceId;
        this.originX = originX;
        this.originZ = originZ;
        this.cellsX = Math.max(0, cellsX);
        this.cellsZ = Math.max(0, cellsZ);
        this.globalCellsX = Math.max(1, globalCellsX);
        this.globalCellsZ = Math.max(1, globalCellsZ);
        this.cellWidth = cellWidth;
        this.topology = topology == null ? PlanetConfig.Topology.BOUNDED : topology;
        this.health = health;
        this.seasonPhase = seasonPhase;
        this.sunFrac = sunFrac;
        this.grid = grid.clone();
        this.cells = cells.clone();
        this.systems = systems.clone();
        this.vortices = vortices.length == 0 ? NO_VORTICES : vortices.clone();
        this.clamped = clamped;
    }

    public long step() { return step; }

    /** The weather tick of this frame, {@code 100 · step}. */
    public long tick() { return tick; }

    public long sourceId() { return sourceId; }

    public int originX() { return originX; }

    public int originZ() { return originZ; }

    public int cellsX() { return cellsX; }

    public int cellsZ() { return cellsZ; }

    /**
     * Cells along x of the whole planet grid this frame belongs to. Equal to {@link #cellsX} for a whole-planet frame; a
     * window keeps its source's value, so block positions map to global indices on either.
     */
    public int globalCellsX() { return globalCellsX; }

    /** Cells along z of the whole planet grid (faces stacked as rows); a window keeps its source's value. */
    public int globalCellsZ() { return globalCellsZ; }

    /** Number of grid cells, {@code cellsX · cellsZ}. */
    public int cellCount() { return cellsX * cellsZ; }

    public double cellWidth() { return cellWidth; }

    public PlanetConfig.Topology topology() { return topology; }

    /** The scheduler's health code at publication (0 healthy); the packet carries it as is. */
    public int health() { return health; }

    public float seasonPhase() { return seasonPhase; }

    public float sunFrac() { return sunFrac; }

    /** Values the quantiser clamped to fit the wire ranges while building this frame (a window keeps its source's count). */
    public int clamped() { return clamped; }

    /** A copy of the packed grid, {@link #CELL_BYTES} bytes per cell. */
    public byte[] grid() { return grid.clone(); }

    /** A copy of the cell records, sorted by id. */
    public CellRec[] cells() { return cells.clone(); }

    /** A copy of the system records, sorted by id. */
    public SysRec[] systems() { return systems.clone(); }

    /** A copy of the vortex records (cyclones, tornadoes, waterspouts), sorted by id; empty when there are none. */
    public VortexRec[] vortices() { return vortices.clone(); }

    /**
     * Physical (vx, vz) pairs in the requested order, m/s. Select from the same source and step by
     * (kind, idLow), since the packet may filter records or shift their wrapped positions.
     * Returns null if any key is missing or ambiguous, or only quantised travel is available.
     */
    double[] physicalVortexVelocities(VortexRec[] selected) {
        if (selected.length == 0) return new double[0];
        if (vortexVelocities == null) return null;
        double[] result = new double[2 * selected.length];
        for (int i = 0; i < selected.length; i++) {
            VortexRec r = selected[i];
            int found = -1;
            for (int j = 0; j < vortices.length; j++) {
                if (vortices[j].kind() == r.kind() && vortices[j].idLow() == r.idLow()) {
                    if (found >= 0) return null;
                    found = j;
                }
            }
            if (found < 0) return null;
            System.arraycopy(vortexVelocities, 2 * found, result, 2 * i, 2);
        }
        return result;
    }

    /** Copy with physical (vx, vz) pairs in this frame's record order, preserving the generating scale. */
    WeatherFrame withPhysicalVortexVelocities(double[] physicalXZ) {
        return new WeatherFrame(step, tick, sourceId, originX, originZ, cellsX, cellsZ, globalCellsX, globalCellsZ,
                cellWidth, topology, health, seasonPhase, sunFrac, grid, cells, systems, vortices, clamped,
                motionScale, java.util.Objects.requireNonNull(physicalXZ));
    }

    boolean hasPhysicalVortexVelocities() { return vortexVelocities != null; }

    /** Equality of the sampler inputs other than time. A resend can carry a different clock,
     *  health or far view, so callers must still install the new frame. */
    boolean sameFields(WeatherFrame other) {
        return this == other || sourceId == other.sourceId && topology == other.topology
                && originX == other.originX && originZ == other.originZ
                && cellsX == other.cellsX && cellsZ == other.cellsZ
                && globalCellsX == other.globalCellsX && globalCellsZ == other.globalCellsZ
                && cellWidth == other.cellWidth && motionScale == other.motionScale
                && sunFrac == other.sunFrac && seasonPhase == other.seasonPhase
                && Arrays.equals(grid, other.grid) && Arrays.equals(cells, other.cells)
                && Arrays.equals(systems, other.systems) && Arrays.equals(vortices, other.vortices)
                && Arrays.equals(vortexVelocities, other.vortexVelocities);
    }

    /** Even identical grids can sample differently across a new time bracket if they advect. */
    boolean stationary() {
        if (cells.length != 0 || systems.length != 0 || vortices.length != 0) return false;
        for (int i = 0; i + CELL_BYTES <= grid.length; i += CELL_BYTES) {
            if (grid[i + Field.WIND_X.offset] != 0 || grid[i + Field.WIND_Z.offset] != 0) return false;
        }
        return true;
    }

    double vortexCarryX(int i) {
        return vortexVelocities != null ? vortexVelocities[2 * i] : vortices[i].vx() * VortexRec.VELOCITY_STEP / motionScale;
    }

    double vortexCarryZ(int i) {
        return vortexVelocities != null ? vortexVelocities[2 * i + 1] : vortices[i].vz() * VortexRec.VELOCITY_STEP / motionScale;
    }

    double vortexTravelX(int i) {
        return vortexVelocities != null ? vortexVelocities[2 * i] * motionScale : vortices[i].vx() * VortexRec.VELOCITY_STEP;
    }

    double vortexTravelZ(int i) {
        return vortexVelocities != null ? vortexVelocities[2 * i + 1] * motionScale : vortices[i].vz() * VortexRec.VELOCITY_STEP;
    }

    /** Decodes one field of grid cell {@code cell} (a local index, {@code gz · cellsX + gx}) to a float in game units. */
    public float value(int cell, Field f) {
        int o = cell * CELL_BYTES + f.offset;
        return switch (f) {
            case CLOUD_LOW, CLOUD_HIGH, CLOUD_MID, RAIN_FRAC, RH -> (float) ((grid[o] & 0xFF) * FrameQuantizer.COVER_STEP);
            case CLOUD_WATER -> FrameQuantizer.logValue(grid[o] & 0xFF, FrameQuantizer.WATER_X0);
            case PRECIP -> RATES[grid[o] & 0xFF];
            case FLAGS, LOW_TYPE -> (grid[o] & 0xFF);
            case WIND_X, WIND_Z -> (float) (grid[o] * FrameQuantizer.WIND_STEP);
            case T_SURF -> surfaceTemperature(cell, o);
            case CAPE -> (float) ((grid[o] & 0xFF) * FrameQuantizer.CAPE_STEP);
            case P_PRIME -> (float) (grid[o] * FrameQuantizer.PPRIME_STEP);
            case H_MEAN_Y -> meanHeight(o);
            case LCL -> (float) ((grid[o] & 0xFF) * FrameQuantizer.LCL_STEP);
            case EL -> (float) ((grid[o] & 0xFF) * FrameQuantizer.EL_STEP);
            case T_DAY -> (float) (grid[o] * FrameQuantizer.TDAY_STEP);
        };
    }

    // Keep the multi-byte decoders outside value so HotSpot can inline the switch
    // and fold constant field selections in the full-planet weather map loop.
    private float surfaceTemperature(int cell, int o) {
        return (float) FrameQuantizer.tsValue(grid[o], grid[cell * CELL_BYTES + Field.T_DAY.offset]);
    }

    private float meanHeight(int o) {
        return (float) (short) (((grid[o] & 0xFF) << 8) | (grid[o + 1] & 0xFF));
    }

    /** True when bit {@code bit} ({@code FLAG_*}) of the flag byte of cell {@code cell} is set. */
    public boolean flag(int cell, int bit) {
        return ((grid[cell * CELL_BYTES + Field.FLAGS.offset] >> bit) & 1) != 0;
    }

    /** The local index of grid cell {@code (gx, gz)} of this frame. No wrapping: the caller passes in-range indices. */
    public int index(int gx, int gz) {
        return gz * cellsX + gx;
    }

    /**
     * A sub-grid of {@code (2·radiusCells + 1)²} cells centred on the global index {@code (centreX, centreZ)}, with its
     * origin at that index minus the radius (4.3: windows are aligned to global grid indices). Off-map indices take the
     * clamped edge cell on a bounded map (the ghost ring of 1.2) and wrap on a WRAPPED map. The cell and system lists keep
     * the records whose centre lies within the window box grown by {@link #CELL_MARGIN_BLOCKS} and
     * {@link #SYSTEM_MARGIN_BLOCKS} (plain distance, not wrap-aware: the packet builder of phase 2 applies the minimum
     * image). The frame's health, season, sun and source carry over.
     */
    public static WeatherFrame window(WeatherFrame f, int centreX, int centreZ, int radiusCells) {
        int r = Math.max(0, radiusCells);
        int size = 2 * r + 1;
        int ox = centreX - r, oz = centreZ - r;
        // The window box in blocks: the outer edges of its first and last cells (block x of grid x is (gx + 0.5)·Δ − side/2).
        double side = f.globalCellsX * f.cellWidth;
        double bx0 = (ox + 0.5) * f.cellWidth - side / 2, bx1 = (ox + size - 0.5) * f.cellWidth - side / 2;
        double bz0 = (oz + 0.5) * f.cellWidth - side / 2, bz1 = (oz + size - 0.5) * f.cellWidth - side / 2;
        List<CellRec> cells = new ArrayList<>();
        for (CellRec c : f.cells) {
            if (inside(c.x(), c.z(), bx0, bx1, bz0, bz1, CELL_MARGIN_BLOCKS)) cells.add(c);
        }
        List<SysRec> systems = new ArrayList<>();
        for (SysRec s : f.systems) {
            if (inside(s.x(), s.z(), bx0, bx1, bz0, bz1, SYSTEM_MARGIN_BLOCKS)) systems.add(s);
        }
        List<VortexRec> vortices = new ArrayList<>();
        for (VortexRec v : f.vortices) {
            double margin = v.isCyclone() ? SYSTEM_MARGIN_BLOCKS : CELL_MARGIN_BLOCKS;
            if (inside(v.x(), v.z(), bx0, bx1, bz0, bz1, margin)) vortices.add(v);
        }
        return new WeatherFrame(f, ox, oz, size, cells, systems, vortices);
    }

    /** A window owns its grid and the lists selected for this particular consumer. */
    private WeatherFrame(WeatherFrame f, int ox, int oz, int size, List<CellRec> cells, List<SysRec> systems,
                         List<VortexRec> vortices) {
        step = f.step;
        tick = f.tick;
        sourceId = f.sourceId;
        originX = ox;
        originZ = oz;
        cellsX = cellsZ = size;
        globalCellsX = f.globalCellsX;
        globalCellsZ = f.globalCellsZ;
        cellWidth = f.cellWidth;
        topology = f.topology;
        health = f.health;
        seasonPhase = f.seasonPhase;
        sunFrac = f.sunFrac;
        clamped = f.clamped;
        motionScale = f.motionScale;
        vortexVelocities = null; // The precise wind codec looks these up by id on the full frame.
        this.cells = cells.toArray(new CellRec[0]);
        this.systems = systems.toArray(new SysRec[0]);
        this.vortices = vortices.isEmpty() ? NO_VORTICES : vortices.toArray(new VortexRec[0]);

        grid = new byte[size * size * CELL_BYTES];
        boolean wrapped = topology == PlanetConfig.Topology.WRAPPED;
        boolean contiguous = ox >= 0 && ox <= f.cellsX - size;
        for (int j = 0; j < size; j++) {
            int gz = mapIndex(oz + j, f.cellsZ, wrapped);
            if (contiguous) {
                System.arraycopy(f.grid, (gz * f.cellsX + ox) * CELL_BYTES, grid, j * size * CELL_BYTES,
                        size * CELL_BYTES);
            } else {
                // Clamp or wrap each column, including windows wider than the planet.
                for (int i = 0; i < size; i++) {
                    int gx = mapIndex(ox + i, f.cellsX, wrapped);
                    System.arraycopy(f.grid, (gz * f.cellsX + gx) * CELL_BYTES, grid,
                            (j * size + i) * CELL_BYTES, CELL_BYTES);
                }
            }
        }
    }

    private static boolean inside(double x, double z, double x0, double x1, double z0, double z1, double margin) {
        return x >= x0 - margin && x <= x1 + margin && z >= z0 - margin && z <= z1 + margin;
    }

    private static int mapIndex(int g, int n, boolean wrapped) {
        if (wrapped) return Math.floorMod(g, n);
        return Math.clamp(g, 0, n - 1);
    }

    // ---- the packet's windows (phase 2, P2-2) ----

    /** Radius, in cells, of the near window a packet carries (17 x 17). */
    public static final int NEAR_RADIUS = 8;
    /** The v2 window carries up to 128 storm cells within 26 km and 8 systems within 60 km. */
    public static final int PACKET_MAX_CELLS = 128, PACKET_MAX_SYSTEMS = 8;
    /** Vortex caps of a packet (SEVERE-VORTICES 4): 4 cyclones and 12 tornadoes or waterspouts, 16 in all. */
    public static final int PACKET_MAX_CYCLONES = VortexParams.PACKET_MAX_CYCLONES,
            PACKET_MAX_TORNADOES = VortexParams.PACKET_MAX_TORNADOES, PACKET_MAX_VORTICES = VortexParams.PACKET_MAX_VORTICES;
    public static final double PACKET_CELL_REACH = CELL_MARGIN_BLOCKS, PACKET_SYSTEM_REACH = SYSTEM_MARGIN_BLOCKS;

    /** Block x of the centre of grid column {@code gx} (the same mapping {@link #window} uses for its box). */
    public double blockX(int gx) {
        return (gx + 0.5) * cellWidth - globalCellsX * cellWidth / 2;
    }

    /** The global grid column holding block x (clamped on a bounded map, wrapped on a wrapped one). */
    public int globalColumnOf(double blockX) {
        int g = (int) Math.floor((blockX + globalCellsX * cellWidth / 2) / cellWidth);
        return topology == PlanetConfig.Topology.WRAPPED ? Math.floorMod(g, globalCellsX) : Math.clamp(g, 0, globalCellsX - 1);
    }

    /** The global grid row holding block z (see {@link #globalColumnOf}). */
    public int globalRowOf(double blockZ) {
        int g = (int) Math.floor((blockZ + globalCellsX * cellWidth / 2) / cellWidth);
        return topology == PlanetConfig.Topology.WRAPPED ? Math.floorMod(g, globalCellsZ) : Math.clamp(g, 0, globalCellsZ - 1);
    }

    /** Block z of the centre of grid row {@code gz}. */
    public double blockZ(int gz) {
        return (gz + 0.5) * cellWidth - globalCellsX * cellWidth / 2;
    }

    /**
     * The near window a packet carries: {@link #window} of radius {@link #NEAR_RADIUS} around global cell
     * {@code (centreX, centreZ)}, with the cell and system lists rebuilt for the wire: nearest to the window centre first
     * and capped (128 cells within 26 km, 8 systems within 60 km). On a WRAPPED map the distance is the minimum image
     * and a record across the seam is moved by whole map widths so it sits next to the window. The lists are returned
     * sorted by id, as every frame's are; the codec writes them nearest first.
     */
    public static WeatherFrame packetWindow(WeatherFrame f, int centreX, int centreZ) {
        return packetWindow(f, centreX, centreZ, VortexParams.enabled());
    }

    /**
     * As {@link #packetWindow(WeatherFrame, int, int)}, with the vortex slot switched explicitly: off, the packet carries no
     * vortex record whatever the frame holds (the count byte is 0); on, it carries the cyclones within
     * {@link VortexParams#PACKET_CYCLONE_REACH} (at most 4) and the tornadoes and waterspouts within
     * {@link VortexParams#PACKET_TORNADO_REACH} (at most 12), nearest first, then sorted by id like the other lists.
     */
    static WeatherFrame packetWindow(WeatherFrame f, int centreX, int centreZ, boolean vortexSlot) {
        return packetWindow(f, centreX, centreZ, vortexSlot, null);
    }

    /** Prefer previously sent cells still within reach. The prior ids must be sorted like the frame's cell list. */
    static WeatherFrame packetWindow(WeatherFrame f, int centreX, int centreZ, boolean vortexSlot, int[] previous) {
        // Select directly from the full frame. The ordinary window uses a different, uncapped box filter.
        double cx = f.blockX(centreX), cz = f.blockZ(centreZ);
        double side = f.globalCellsX * f.cellWidth;
        boolean wrapped = f.topology == PlanetConfig.Topology.WRAPPED;
        List<CellRec> cells = nearest(f.cells, cx, cz, side, wrapped, PACKET_CELL_REACH, PACKET_MAX_CELLS, previous);
        List<SysRec> systems = nearest(f.systems, cx, cz, side, wrapped, PACKET_SYSTEM_REACH, PACKET_MAX_SYSTEMS);
        cells.sort(java.util.Comparator.comparingInt(CellRec::idLow));
        systems.sort(java.util.Comparator.comparingInt(SysRec::idLow));
        List<VortexRec> vortices = List.of();
        if (vortexSlot && f.vortices.length > 0) {
            List<VortexRec> cyclones = new ArrayList<>(), tornadoes = new ArrayList<>();
            for (VortexRec v : f.vortices) (v.isCyclone() ? cyclones : tornadoes).add(v);
            List<VortexRec> picked = nearest(cyclones.toArray(new VortexRec[0]), cx, cz, side, wrapped,
                    VortexParams.PACKET_CYCLONE_REACH, VortexParams.PACKET_MAX_CYCLONES);
            picked.addAll(nearest(tornadoes.toArray(new VortexRec[0]), cx, cz, side, wrapped,
                    VortexParams.PACKET_TORNADO_REACH, VortexParams.PACKET_MAX_TORNADOES));
            picked.sort(java.util.Comparator.comparingInt(VortexRec::idLow).thenComparingInt(VortexRec::kind));
            vortices = picked;
        }
        return new WeatherFrame(f, centreX - NEAR_RADIUS, centreZ - NEAR_RADIUS, 2 * NEAR_RADIUS + 1,
                cells, systems, vortices);
    }

    private static <T> List<T> nearest(T[] records, double cx, double cz, double side, boolean wrapped, double reach,
                                       int max) {
        return nearest(records, cx, cz, side, wrapped, reach, max, null);
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> nearest(T[] records, double cx, double cz, double side, boolean wrapped, double reach,
                                       int max, int[] previous) {
        record Hit(Object rec, double d2) {}
        List<Hit> hits = new ArrayList<>();
        for (T r : records) {
            double x, z;
            if (r instanceof CellRec c) {
                x = c.x();
                z = c.z();
            } else if (r instanceof VortexRec v) {
                x = v.x();
                z = v.z();
            } else {
                SysRec s = (SysRec) r;
                x = s.x();
                z = s.z();
            }
            if (!Double.isFinite(x) || !Double.isFinite(z)) continue;
            double dx = x - cx, dz = z - cz;
            if (wrapped) {
                dx -= Math.rint(dx / side) * side;
                dz -= Math.rint(dz / side) * side;
            }
            double d2 = dx * dx + dz * dz;
            if (d2 > reach * reach) continue;
            Object moved = r;
            if (wrapped && (cx + dx != x || cz + dz != z)) {
                float nx = (float) (cx + dx), nz = (float) (cz + dz);
                moved = r instanceof CellRec c ? c.withPosition(nx, nz)
                        : r instanceof VortexRec v ? v.withPosition(nx, nz) : ((SysRec) r).withPosition(nx, nz);
            }
            hits.add(new Hit(moved, d2));
        }
        // Nearest first; ties by id so the choice is deterministic.
        hits.sort(java.util.Comparator.comparingDouble(Hit::d2).thenComparingInt(h ->
                h.rec() instanceof CellRec c ? c.idLow()
                        : h.rec() instanceof VortexRec v ? v.idLow() : ((SysRec) h.rec()).idLow()));
        if (hits.size() > max && previous != null && previous.length > 0) {
            // Stable sort preserves distance and id order in both groups. The codec restores wire distance order.
            hits.sort(java.util.Comparator.comparing(h -> !(h.rec() instanceof CellRec c)
                    || java.util.Arrays.binarySearch(previous, c.idLow()) < 0));
        }
        List<T> out = new ArrayList<>();
        for (int i = 0; i < Math.min(max, hits.size()); i++) out.add((T) hits.get(i).rec());
        return out;
    }
}
