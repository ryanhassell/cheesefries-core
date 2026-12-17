package org.realisticworldgen.planet.season;

/**
 * SN-7b: a rectangle of key cells around a player, the window a client draws the season from (SEASONS 4.1, 5.2, 4.10).
 * Pure: no Minecraft import. It is the {@link SeasonLocal.Window} of the display, plus the planet frame it sits in (the
 * grid side in blocks, the resolution, the wrapped flag) so a block position maps to a position in the window.
 *
 * <p>Window cell coordinates are UNWRAPPED: on a wrapped planet the origin can be negative or past the grid, and the cell data
 * was fetched modulo the grid when the window was built, so a window across the seam is one continuous rectangle. Only a
 * window that covers the whole grid width wraps on its own (it is then a periodic tile).
 */
public final class SeasonWindow implements SeasonLocal.Window {
    /** The largest window radius in cells (a 65 x 65 window, 59 KB on the wire): a planet with tiny cells gets a window
     *  smaller than the view distance rather than a megabyte packet. */
    public static final int MAX_RADIUS = 32;

    /** The cell rectangle a window covers: origin and size in (unwrapped) cell coordinates. */
    public record Bounds(int originX, int originZ, int width, int height) {}

    private final int side, resolution, originX, originZ, width, height;
    private final boolean wrapped;
    private final long seasonTick;
    private final SeasonLocal.Cell[] cells;

    public SeasonWindow(int side, int resolution, boolean wrapped, int originX, int originZ, int width, int height,
                        long seasonTick, SeasonLocal.Cell[] cells) {
        if (side <= 0 || resolution <= 0 || width <= 0 || height <= 0) throw new IllegalArgumentException("empty window");
        if ((long) width * height != cells.length) throw new IllegalArgumentException("cells " + cells.length + " for " + width + "x" + height);
        this.side = side;
        this.resolution = resolution;
        this.wrapped = wrapped;
        this.originX = originX;
        this.originZ = originZ;
        this.width = width;
        this.height = height;
        this.seasonTick = seasonTick;
        this.cells = cells;
    }

    /** The window radius in cells for a view distance in chunks: {@code ceil((viewDistance 16 + 2 cellWidth) / cellWidth)}, at most {@link #MAX_RADIUS}. */
    public static int radius(int viewDistanceChunks, double cellBlocks) {
        int r = (int) Math.ceil((Math.max(0, viewDistanceChunks) * 16.0 + 2 * cellBlocks) / cellBlocks);
        return Math.min(MAX_RADIUS, Math.max(1, r));
    }

    /** The cell containing a block column, in unwrapped grid coordinates ({@code floor((blockX / side + 1/2) resolution)}). */
    public static int cellCoordinate(double block, int side, int resolution) {
        return (int) Math.floor((block / side + 0.5) * resolution);
    }

    /**
     * The rectangle of a window of radius {@code r} around cell ({@code cx}, {@code cz}). A bounded planet clips it to the
     * grid; a wrapped one keeps it whole across the seam (origin may be negative) unless it would cover the whole width, in
     * which case it is exactly the grid, origin 0.
     */
    public static Bounds bounds(int cx, int cz, int r, int resolution, boolean wrapped) {
        if (wrapped) {
            int w = 2 * r + 1;
            if (w >= resolution) return new Bounds(0, 0, resolution, resolution);
            return new Bounds(cx - r, cz - r, w, w);
        }
        int x0 = Math.max(0, Math.min(resolution - 1, cx) - r), x1 = Math.min(resolution - 1, Math.max(0, cx) + r);
        int z0 = Math.max(0, Math.min(resolution - 1, cz) - r), z1 = Math.min(resolution - 1, Math.max(0, cz) + r);
        return new Bounds(x0, z0, x1 - x0 + 1, z1 - z0 + 1);
    }

    /** The model-grid column of an unwrapped window column: wrapped on a wrapped planet, else the column itself (in range by clipping). */
    public static int gridIndex(int unwrapped, int resolution, boolean wrapped) {
        return wrapped ? Math.floorMod(unwrapped, resolution) : unwrapped;
    }

    public int side() { return side; }
    public int resolution() { return resolution; }
    public boolean wrapped() { return wrapped; }
    public int originX() { return originX; }
    public int originZ() { return originZ; }
    public long seasonTick() { return seasonTick; }

    /** Block X of the window's west edge. */
    public double originBlockX() { return originX * cellBlocks() - side / 2.0; }

    /** Block Z of the window's north edge. */
    public double originBlockZ() { return originZ * cellBlocks() - side / 2.0; }

    @Override public int width() { return width; }
    @Override public int height() { return height; }
    @Override public double cellBlocks() { return side / (double) resolution; }
    @Override public boolean wrapX() { return wrapped && width == resolution; }
    @Override public boolean wrapZ() { return wrapped && height == resolution; }

    @Override public SeasonLocal.Cell cell(int ix, int iz) {
        if (ix < 0 || iz < 0 || ix >= width || iz >= height) return null;
        return cells[iz * width + ix];
    }

    /** The block column's position in the window frame, reduced into the nearest period on a wrapped planet. */
    private double localX(double blockX) {
        double x = blockX - originBlockX();
        if (!wrapped || wrapX()) return x;
        return shiftIntoPeriod(x, width * cellBlocks(), side);
    }

    private double localZ(double blockZ) {
        double z = blockZ - originBlockZ();
        if (!wrapped || wrapZ()) return z;
        return shiftIntoPeriod(z, height * cellBlocks(), side);
    }

    /** A wrapped planet repeats every {@code period} blocks: pick the copy of {@code v} nearest the window's middle. */
    private static double shiftIntoPeriod(double v, double extent, double period) {
        double mid = extent / 2.0;
        return v - Math.round((v - mid) / period) * period;
    }

    /** The blended display input at a block position and height, or null when no land cell of the window is within reach. */
    public SeasonLocal.Local sample(double blockX, double blockY, double blockZ) {
        return SeasonLocal.sample(this, localX(blockX), localZ(blockZ), blockY);
    }

    /** The raw cell nearest a block column (no blending), or null off the window or over the sea. */
    public SeasonLocal.Cell nearestCell(double blockX, double blockZ) {
        double cb = cellBlocks();
        int ix = (int) Math.floor(localX(blockX) / cb), iz = (int) Math.floor(localZ(blockZ) / cb);
        if (wrapX()) ix = Math.floorMod(ix, width);
        if (wrapZ()) iz = Math.floorMod(iz, height);
        return cell(ix, iz);
    }
}
