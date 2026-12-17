package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import java.util.Arrays;
import java.util.Objects;

/**
 * The atmosphere's static fields, built once from the planet (ATMOSPHERE-DESIGN 1.3, task T5).
 *
 * <p>Per atmos cell: area means of the model's temperature, moisture and height; the land and open-water fractions;
 * the height smoothed over a 3 x 3 box and its gradient; the latitude climate and northness at the cell centre; the
 * annual rain {@code pAnn}; and the mean distance to the open ocean. Per model cell: the downscale factor
 * {@code sDown}, which carries the planet's rain pattern inside each atmos cell, and the distance to the open ocean in
 * blocks. Planet scalar: {@code gRef}, the median annual-mean temperature gradient in the mid latitudes.
 *
 * <p>The model's heights are absolute Y in blocks (the sea is {@code seaLevel}, as in {@code PlanetModel.height}), so
 * {@link #hMeanY} is the same value as {@link #hMean}.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Nothing throws on a numeric value:
 * non-finite model values are replaced (height by sea level, temperature and moisture by zero) and counted in
 * {@link #sanitizedCells()}. Transcendental calls use {@link StrictMath}.
 */
public final class AtmosStatics {
    /** Floor of the downscale factor: a dry model cell keeps a fifth of the mean rain (T5). */
    public static final double DOWNSCALE_FLOOR = 0.2;
    /** Distance reported everywhere on a planet with no open ocean, blocks (T5). */
    public static final double NO_OCEAN_BLOCKS = 1.0e9;
    /** Floor of {@link #gRef}, degrees Celsius per kilometre (T5). */
    public static final double GRADIENT_FLOOR = 0.05;
    /** Diagonal step of the distance transform, in units of the model cell width (T5). */
    static final double DIAGONAL = 1.4142;
    /** The mid-latitude band in which {@link #gRef} is measured, as {@code |latC|} bounds (T5). */
    static final double GREF_LAT_LOW = 0.3, GREF_LAT_HIGH = 0.7;
    /** Relative weight of the annual-mean Taclim term in the gradient scalar: {@code 20 (tModel - 0.45 |latC|)} (T5). */
    static final double TACLIM_SCALE = 20.0, TACLIM_LAT_TERM = 0.45;

    private final AtmosGrid grid;
    private final AtmosTopology topology;
    // Per atmos cell.
    private final float[] tModel, moisture, hMean, landFrac, waterFrac, hSmooth, gradHx, gradHz, latC, north, pAnn, dOcean;
    // Per model cell.
    private final float[] sDown, dOceanBlocks;
    private final double gRef;
    private final int oceanModelCells, sanitizedCells, oceanSweeps;
    /** The planet's {@code latitude} flag: false means no Coriolis turn (T9, 2.2). */
    private final boolean hasLatitude;
    /**
     * The air's lower boundary per atmos cell (T10): the area mean of {@code max(height, seaLevel)}, so over the sea it is
     * the water surface, not the sea floor that {@link #hMean} averages; its 3 x 3 box gradient along x and z.
     */
    private final float[] surfaceY, gradSx, gradSz;
    private final int seaLevel;

    private AtmosStatics(AtmosGrid grid, AtmosTopology topology, float[] tModel, float[] moisture, float[] hMean,
                         float[] landFrac, float[] waterFrac, float[] hSmooth, float[] gradHx, float[] gradHz,
                         float[] latC, float[] north, float[] pAnn, float[] dOcean, float[] sDown, float[] dOceanBlocks,
                         double gRef, int oceanModelCells, int sanitizedCells, int oceanSweeps, boolean hasLatitude,
                         float[] surfaceY, float[] gradSx, float[] gradSz, int seaLevel) {
        this.hasLatitude = hasLatitude;
        this.surfaceY = surfaceY;
        this.gradSx = gradSx;
        this.gradSz = gradSz;
        this.seaLevel = seaLevel;
        this.grid = grid;
        this.topology = topology;
        this.tModel = tModel;
        this.moisture = moisture;
        this.hMean = hMean;
        this.landFrac = landFrac;
        this.waterFrac = waterFrac;
        this.hSmooth = hSmooth;
        this.gradHx = gradHx;
        this.gradHz = gradHz;
        this.latC = latC;
        this.north = north;
        this.pAnn = pAnn;
        this.dOcean = dOcean;
        this.sDown = sDown;
        this.dOceanBlocks = dOceanBlocks;
        this.gRef = gRef;
        this.oceanModelCells = oceanModelCells;
        this.sanitizedCells = sanitizedCells;
        this.oceanSweeps = oceanSweeps;
    }

    /**
     * Builds the statics of a flat planet. The model must have the grid's model resolution and side, and a topology
     * that agrees with {@code topology}; a mismatch is a caller bug and is refused with an {@link IllegalArgumentException}.
     */
    public static AtmosStatics of(PlanetModel model, AtmosGrid grid, AtmosTopology topology) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(topology, "topology");
        PlanetConfig c = model.config;
        if (c.topology() == PlanetConfig.Topology.CUBE || grid.faces() != 1) {
            throw new IllegalArgumentException("cube atmosphere statics are phase 6");
        }
        if (c.resolution() != grid.modelResolution() || c.side() != grid.side()) {
            throw new IllegalArgumentException("atmos grid does not match the planet's size and resolution");
        }
        if ((c.topology() == PlanetConfig.Topology.WRAPPED) != topology.wrapped()) {
            throw new IllegalArgumentException("atmos topology does not match the planet's topology");
        }
        if (!topology.grid().equals(grid)) throw new IllegalArgumentException("topology is laid over another grid");

        final int res = grid.modelResolution(), mp = grid.modelPerAtmos(), count = grid.count();
        final int models = res * res;
        final int sea = c.seaLevel();
        final boolean wrapped = topology.wrapped();
        final double modelWidth = c.cellWidth();
        int sanitized = 0;

        // Pass 1: per model cell, the raw values, summed into their atmos cell.
        boolean[] below = new boolean[models];
        boolean[] land = new boolean[models];
        float[] rain = new float[models];
        double[] sT = new double[count], sMo = new double[count], sH = new double[count];
        double[] sLand = new double[count], sWater = new double[count], sRain = new double[count];
        double[] sSurface = new double[count];
        for (int m = 0; m < models; m++) {
            double h = model.height(m);
            if (!Double.isFinite(h)) { h = sea; sanitized++; }
            double t = model.temperature(m);
            if (!Double.isFinite(t)) { t = 0; sanitized++; }
            double mo = model.moisture(m);
            if (!Double.isFinite(mo)) { mo = 0; sanitized++; }
            double r = AtmosphereInputs.annualRainMm(mo);
            double wet = h <= sea ? 1.0 : clamp01(AtmosphereInputs.nearbyWater(model, m));
            below[m] = h < sea;
            land[m] = h > sea;
            rain[m] = (float) r;
            int a = grid.atmosOfModel(m);
            sT[a] += t;
            sMo[a] += mo;
            sH[a] += h;
            sSurface[a] += Math.max(h, sea);
            sLand[a] += land[m] ? 1 : 0;
            sWater[a] += wet;
            sRain[a] += r;
        }
        double cells = (double) mp * mp;
        float[] tModel = new float[count], moisture = new float[count], hMean = new float[count];
        float[] landFrac = new float[count], waterFrac = new float[count], pAnn = new float[count];
        for (int a = 0; a < count; a++) {
            tModel[a] = (float) (sT[a] / cells);
            moisture[a] = (float) (sMo[a] / cells);
            hMean[a] = (float) (sH[a] / cells);
            landFrac[a] = (float) (sLand[a] / cells);
            waterFrac[a] = (float) (sWater[a] / cells);
            pAnn[a] = (float) (sRain[a] / cells);
        }

        // Pass 2: the open ocean is the largest 4-connected component of below-sea model cells. Lakes and small basins
        // below the sea are not ocean. A WRAPPED planet's components wrap across the seam.
        boolean[] ocean = openOcean(below, res, wrapped);
        int oceanCount = 0;
        for (boolean b : ocean) if (b) oceanCount++;

        // Pass 3: distance to the ocean, in blocks, over the model grid; the atmos cell gets the mean.
        int[] sweeps = new int[1];
        double[] dist = chamferDistance(ocean, res, wrapped, modelWidth, sweeps);
        int oceanSweeps = sweeps[0];
        float[] dOceanBlocks = new float[models];
        double[] sDist = new double[count];
        for (int m = 0; m < models; m++) {
            dOceanBlocks[m] = (float) dist[m];
            sDist[grid.atmosOfModel(m)] += dist[m];
        }
        float[] dOcean = new float[count];
        for (int a = 0; a < count; a++) dOcean[a] = (float) (sDist[a] / cells);

        // Pass 4: the downscale factor. The bilinear-hat weighted mean of pAnn at each model cell centre, over the
        // atmos cells within one cell width of it, is the coarse rain the model cell is compared against.
        float[] sDown = new float[models];
        for (int m = 0; m < models; m++) {
            double tent = tentAt(pAnn, topology, mp, res, m);
            double ratio = tent > 0 ? rain[m] / tent : 0;
            sDown[m] = (float) Math.max(DOWNSCALE_FLOOR, ratio);
        }

        // Pass 5: the atmos grid's height, its gradient, latitude and northness at each centre.
        double[] h = new double[count];
        for (int a = 0; a < count; a++) h[a] = hMean[a];
        double[] hs = new double[count];
        for (int a = 0; a < count; a++) hs[a] = box3x3(h, a, topology);
        double[] gx = new double[count], gz = new double[count];
        gradient(hs, topology, grid.cellWidth(), gx, gz);
        float[] hSmooth = new float[count], gradHx = new float[count], gradHz = new float[count];
        float[] latC = new float[count], north = new float[count];
        double[] latD = new double[count], tD = new double[count];
        for (int a = 0; a < count; a++) {
            hSmooth[a] = (float) hs[a];
            gradHx[a] = (float) gx[a];
            gradHz[a] = (float) gz[a];
            double bx = topology.blockX(grid.x(a)), bz = topology.blockZ(grid.z(a));
            latD[a] = topology.latitudeClimate(bx, bz);
            latC[a] = (float) latD[a];
            north[a] = (float) topology.north(bx, bz);
            tD[a] = tModel[a];
        }

        // Pass 6: gRef, the median over the mid latitudes of |grad(20 (tModel - 0.45 |latC|))| in degrees per kilometre.
        double[] taclim = new double[count];
        for (int a = 0; a < count; a++) taclim[a] = TACLIM_SCALE * (tD[a] - TACLIM_LAT_TERM * Math.abs(latD[a]));
        gradient(taclim, topology, grid.cellWidth(), gx, gz);
        double[] band = new double[count];
        int bandCount = 0;
        for (int a = 0; a < count; a++) {
            double abs = Math.abs(latD[a]);
            if (abs < GREF_LAT_LOW || abs > GREF_LAT_HIGH) continue;
            band[bandCount++] = 1000.0 * StrictMath.sqrt(gx[a] * gx[a] + gz[a] * gz[a]);
        }
        double gRef = median(band, bandCount);
        if (!(gRef >= GRADIENT_FLOOR)) gRef = GRADIENT_FLOOR;

        // Pass 7 (T10): the air's lower boundary, max(height, seaLevel) averaged, and the gradient of its 3 x 3 box.
        float[] surfaceY = new float[count], gradSx = new float[count], gradSz = new float[count];
        double[] surf = new double[count], surfBox = new double[count];
        for (int a = 0; a < count; a++) {
            surf[a] = sSurface[a] / cells;
            surfaceY[a] = (float) surf[a];
        }
        for (int a = 0; a < count; a++) surfBox[a] = box3x3(surf, a, topology);
        gradient(surfBox, topology, grid.cellWidth(), gx, gz);
        for (int a = 0; a < count; a++) {
            gradSx[a] = (float) gx[a];
            gradSz[a] = (float) gz[a];
        }

        return new AtmosStatics(grid, topology, tModel, moisture, hMean, landFrac, waterFrac, hSmooth, gradHx, gradHz,
                latC, north, pAnn, dOcean, sDown, dOceanBlocks, gRef, oceanCount, sanitized, oceanSweeps,
                c.latitude(), surfaceY, gradSx, gradSz, sea);
    }

    // ---- Accessors ----

    public AtmosGrid grid() { return grid; }

    public AtmosTopology topology() { return topology; }

    /** Number of atmos cells. */
    public int count() { return grid.count(); }

    /** Number of model cells (the model resolution squared). */
    public int modelCount() { return sDown.length; }

    /** Area mean of the model temperature over the cell (model units, -1 to 1). */
    public float tModel(int cell) { return tModel[cell]; }

    /** Area mean of the model moisture over the cell. */
    public float moisture(int cell) { return moisture[cell]; }

    /** Area mean of the model height over the cell, blocks. */
    public float hMean(int cell) { return hMean[cell]; }

    /** Same as {@link #hMean}: the model's heights are already absolute Y in blocks. */
    public float hMeanY(int cell) { return hMean[cell]; }

    /** Fraction of the cell's model cells above sea level. */
    public float landFrac(int cell) { return landFrac[cell]; }

    /** Open-water fraction: model cells at or below sea level count fully, land cells by their 5 x 5 nearby water. */
    public float waterFrac(int cell) { return waterFrac[cell]; }

    /** The mean height over the 3 x 3 box of atmos cells around this one (present cells only on a bounded map). */
    public float hSmooth(int cell) { return hSmooth[cell]; }

    /** Central difference of {@link #hSmooth} along x, blocks per block (one-sided at a bounded edge). */
    public float gradHx(int cell) { return gradHx[cell]; }

    /** Central difference of {@link #hSmooth} along z, blocks per block (one-sided at a bounded edge). */
    public float gradHz(int cell) { return gradHz[cell]; }

    /** Latitude climate at the cell centre, in [-1, 1]. */
    public float latC(int cell) { return latC[cell]; }

    /** Northness at the cell centre (the {@code WindField} convention). */
    public float north(int cell) { return north[cell]; }

    /** Annual rain of the cell, mm: the area mean of the model cells' annual rain. */
    public float pAnn(int cell) { return pAnn[cell]; }

    /** Mean distance to the open ocean over the cell's model cells, blocks. */
    public float dOcean(int cell) { return dOcean[cell]; }

    /** The downscale factor of a model cell, at least {@link #DOWNSCALE_FLOOR}. */
    public float sDown(int modelCell) { return sDown[modelCell]; }

    /**
     * The coarse rain a model cell is downscaled from, mm a year: the bilinear-hat weighted mean of {@link #pAnn} over
     * the atmos cells within one cell width of the model cell's centre (weights normalised, WRAPPED wraps).
     */
    public double tentRain(int modelCell) {
        return tentAt(pAnn, topology, grid.modelPerAtmos(), grid.modelResolution(), modelCell);
    }

    /**
     * The model cell's downscaled annual rain, mm: {@link #sDown} times {@link #tentRain}. Its mean over an atmos cell is
     * the cell's {@link #pAnn}, except where the {@link #DOWNSCALE_FLOOR} lifts a dry model cell.
     */
    public double downscaledRain(int modelCell) {
        return sDown[modelCell] * tentRain(modelCell);
    }

    /** Distance to the open ocean of a model cell, blocks: 0 on the ocean, one model cell width beside it. */
    public float dOceanBlocks(int modelCell) { return dOceanBlocks[modelCell]; }

    /** The planet's temperature-gradient scalar, degrees Celsius per kilometre (at least {@link #GRADIENT_FLOOR}). */
    public double gRef() { return gRef; }

    /** Model cells in the open ocean (the largest below-sea component). */
    public int oceanModelCells() { return oceanModelCells; }

    /** Non-finite model values replaced during the build. */
    public int sanitizedCells() { return sanitizedCells; }

    /** Sweeps the distance transform ran before it stopped changing. */
    public int oceanSweeps() { return oceanSweeps; }

    /** The planet's latitude flag. False on a planet with no Coriolis turn: systems and the thermal wind change (2.2). */
    public boolean hasLatitude() { return hasLatitude; }

    /** The planet's sea level, Y. */
    public int seaLevel() { return seaLevel; }

    /**
     * The air's lower boundary over the cell, absolute Y (T10): the area mean of {@code max(height, seaLevel)}. Equal to
     * {@link #hMeanY} over land; over the sea it is the water surface, where the air and its clouds stand, not the mean
     * of the sea floor.
     */
    public float surfaceY(int cell) { return surfaceY[cell]; }

    /** Gradient along x of the 3 x 3 box of {@link #surfaceY}, blocks per block (the terrain the low-level wind meets). */
    public float gradSx(int cell) { return gradSx[cell]; }

    /** Gradient along z of the 3 x 3 box of {@link #surfaceY}, blocks per block. */
    public float gradSz(int cell) { return gradSz[cell]; }

    /** Approximate heap bytes held by the arrays. */
    public long bytes() {
        long atmos = 15L * 4 * count();
        long model = 2L * 4 * modelCount();
        return atmos + model;
    }

    // ---- Helpers ----

    private static double clamp01(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    /** Mean of the in-map cells of the 3 x 3 box centred on {@code cell}. */
    private static double box3x3(double[] field, int cell, AtmosTopology topology) {
        AtmosGrid g = topology.grid();
        int x = g.x(cell), z = g.z(cell);
        double sum = 0;
        int present = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int j = topology.cellOrMinusOne(x + dx, z + dz);
                if (j < 0) continue;
                sum += field[j];
                present++;
            }
        }
        return present > 0 ? sum / present : field[cell];
    }

    /** Central differences of a field over the atmos grid, per block (divided by {@code step}), one-sided at a bounded edge. */
    private static void gradient(double[] field, AtmosTopology topology, double step, double[] outX, double[] outZ) {
        AtmosGrid g = topology.grid();
        for (int i = 0; i < field.length; i++) {
            int x = g.x(i), z = g.z(i);
            outX[i] = slope(field, i, topology.cellOrMinusOne(x - 1, z), topology.cellOrMinusOne(x + 1, z), step);
            outZ[i] = slope(field, i, topology.cellOrMinusOne(x, z - 1), topology.cellOrMinusOne(x, z + 1), step);
        }
    }

    private static double slope(double[] field, int self, int lo, int hi, double step) {
        if (lo >= 0 && hi >= 0) return (field[hi] - field[lo]) / (2 * step);
        if (hi >= 0) return (field[hi] - field[self]) / step;
        if (lo >= 0) return (field[self] - field[lo]) / step;
        return 0;
    }

    private static double median(double[] values, int count) {
        if (count <= 0) return Double.NaN;
        double[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        int mid = count / 2;
        return count % 2 == 1 ? sorted[mid] : 0.5 * (sorted[mid - 1] + sorted[mid]);
    }

    /**
     * The bilinear-hat weighted mean of {@code pAnn} at a model cell's centre. Each atmos cell weighs
     * {@code (1 - |dx|)(1 - |dz|)} in cell widths, so only cells within one width count; the weights are normalised over
     * the cells that exist (on a bounded map an edge model cell has fewer). Zero when no weight falls on rain.
     */
    private static double tentAt(float[] pAnn, AtmosTopology topology, int mp, int res, int m) {
        int mx = m % res, mz = m / res;
        double gxm = (mx + 0.5) / mp - 0.5, gzm = (mz + 0.5) / mp - 0.5;
        int x0 = (int) Math.floor(gxm), z0 = (int) Math.floor(gzm);
        double sum = 0, wsum = 0;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                int xi = x0 + dx, zi = z0 + dz;
                double wx = 1 - Math.abs(gxm - xi), wz = 1 - Math.abs(gzm - zi);
                if (wx <= 0 || wz <= 0) continue;
                int a = topology.cellOrMinusOne(xi, zi);
                if (a < 0) continue;
                double w = wx * wz;
                sum += w * pAnn[a];
                wsum += w;
            }
        }
        return wsum > 0 ? sum / wsum : 0;
    }

    /** Neighbour of a model cell at offset (dx, dz) on the {@code res} x {@code res} model plane, or -1 off a bounded map. */
    private static int neighbour(int m, int dx, int dz, int res, boolean wrapped) {
        int x = m % res + dx, z = m / res + dz;
        if (wrapped) {
            x = Math.floorMod(x, res);
            z = Math.floorMod(z, res);
        } else if (x < 0 || z < 0 || x >= res || z >= res) {
            return -1;
        }
        return z * res + x;
    }

    /** The largest 4-connected component of {@code below} cells; ties go to the component found first in index order. */
    private static boolean[] openOcean(boolean[] below, int res, boolean wrapped) {
        int models = below.length;
        int[] comp = new int[models];
        Arrays.fill(comp, -1);
        int[] queue = new int[models];
        int best = -1, bestSize = 0, comps = 0;
        int[][] four = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int s = 0; s < models; s++) {
            if (!below[s] || comp[s] >= 0) continue;
            int id = comps++;
            int head = 0, tail = 0;
            queue[tail++] = s;
            comp[s] = id;
            while (head < tail) {
                int m = queue[head++];
                for (int[] d : four) {
                    int j = neighbour(m, d[0], d[1], res, wrapped);
                    if (j >= 0 && below[j] && comp[j] < 0) {
                        comp[j] = id;
                        queue[tail++] = j;
                    }
                }
            }
            if (tail > bestSize) {
                bestSize = tail;
                best = id;
            }
        }
        boolean[] ocean = new boolean[models];
        for (int m = 0; m < models; m++) ocean[m] = best >= 0 && comp[m] == best;
        return ocean;
    }

    /**
     * Distance to the nearest ocean cell over the 8-connected model grid: orthogonal steps cost {@code width}, diagonal
     * steps {@link #DIAGONAL} times it. Forward and backward raster sweeps are repeated until nothing changes, which is
     * the exact shortest-path distance (a single two-pass chamfer misses paths that cross a WRAPPED seam). The number of
     * sweeps run is written to {@code sweeps[0]}. A planet with no ocean gets {@link #NO_OCEAN_BLOCKS} everywhere.
     */
    private static double[] chamferDistance(boolean[] ocean, int res, boolean wrapped, double width, int[] sweeps) {
        int models = ocean.length;
        double[] d = new double[models];
        boolean any = false;
        for (int m = 0; m < models; m++) {
            if (ocean[m]) { d[m] = 0; any = true; }
            else d[m] = Double.POSITIVE_INFINITY;
        }
        sweeps[0] = 0;
        if (!any) {
            Arrays.fill(d, NO_OCEAN_BLOCKS);
            return d;
        }
        int[][] forward = {{-1, 0}, {0, -1}, {-1, -1}, {1, -1}};
        int[][] backward = {{1, 0}, {0, 1}, {1, 1}, {-1, 1}};
        int cap = 4 * res + 16;
        for (int pass = 0; pass < cap; pass++) {
            boolean changed = false;
            for (int z = 0; z < res; z++) {
                for (int x = 0; x < res; x++) changed |= relax(d, z * res + x, forward, res, wrapped, width);
            }
            for (int z = res - 1; z >= 0; z--) {
                for (int x = res - 1; x >= 0; x--) changed |= relax(d, z * res + x, backward, res, wrapped, width);
            }
            sweeps[0] = pass + 1;
            if (!changed) break;
        }
        for (int m = 0; m < models; m++) {
            if (!Double.isFinite(d[m])) d[m] = NO_OCEAN_BLOCKS;
        }
        return d;
    }

    private static boolean relax(double[] d, int m, int[][] dirs, int res, boolean wrapped, double width) {
        boolean changed = false;
        for (int[] dir : dirs) {
            int j = neighbour(m, dir[0], dir[1], res, wrapped);
            if (j < 0) continue;
            double step = dir[0] == 0 || dir[1] == 0 ? width : DIAGONAL * width;
            double candidate = d[j] + step;
            if (candidate < d[m]) {
                d[m] = candidate;
                changed = true;
            }
        }
        return changed;
    }
}
