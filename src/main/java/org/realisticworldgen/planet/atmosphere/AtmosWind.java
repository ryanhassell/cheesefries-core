package org.realisticworldgen.planet.atmosphere;

import java.util.Objects;

/**
 * The diagnosed low-level and steering winds and the pressure anomaly of one step (ATMOSPHERE-DESIGN 2.2, task T9). No
 * momentum equation: every wind is a sum of terms evaluated from the state, so it cannot blow up.
 *
 * <pre>
 * V_low   = Vclim + sum(Vsys) + Vthermal
 * V_steer = 1.3 Vclim + 0.7 sum(Vsys) + Vtw
 * p'      = sum(dp exp(-(d / 1.6 Rm)^2)) - 0.25 (Ts - mean3x3 Ts) + sum(1.5 cpool exp(-(d / ro)^2))
 * soft limit: |V| &larr; 45 tanh(|V| / 45) for both winds
 * </pre>
 *
 * <p>The climatological wind {@code Vclim} comes from {@link AtmosClimatology.VclimCache} at the state's weather tick
 * {@code 100 step}. A system's wind is {@link #systemWind}: a clockwise or anticlockwise spiral about the centre whose
 * turn depends on the land share and the Coriolis factor {@code f = clamp(north / 0.30, -1, 1)}, and on the planet's
 * latitude flag (35 degrees, down the gradient, without one). The thermal breeze {@code 400 grad(Ts - mean3x3 Ts)} is
 * capped at 6 m/s and the thermal wind {@code 2.5 |grad Ta| f CCW(g)} at 20 m/s; the thermal wind is zero on a planet with
 * no latitude, which has no Coriolis force.
 *
 * <p>Perturbation winds (the {@code sum Vpert} of 2.2, {@link Perturbations#windAt}) are added by the stepper after this
 * diagnosis, under the same single soft limit ({@link AtmosphereStepper}); the state's perturbation list is ignored here.
 * The {@code p_pert} pressure term has no source yet (phase-1 scope).
 *
 * <p>Pure: imports only {@code java.*} and the package. Nothing throws on a numeric value. Non-finite inputs are replaced
 * by zero (a grid value, a system or a cell whose position, radius or pressure is not finite is skipped) and counted in
 * the value {@link #diagnose} returns. The caller passes the state the step produced; a state of the wrong size is a
 * caller bug and throws {@link IllegalArgumentException}. Transcendental calls use {@link StrictMath}.
 */
public final class AtmosWind {
    private AtmosWind() {}

    /** Soft limit of the low-level and the steering wind, metres a second (2.2). */
    public static final double SOFT_LIMIT_MPS = 45.0;

    /** Thermal breeze coefficient, m/s per (degrees C per block), and its cap in m/s (2.2). */
    public static final double BREEZE_COEF = 400.0, BREEZE_CAP_MPS = 6.0;

    /**
     * Thermal wind coefficient: 2.5 m/s per (degrees C per kilometre) on the magnitude, which is 2,500 per (degrees C per
     * block) on the block gradient, with its cap in m/s (2.2).
     */
    public static final double THERMAL_WIND_COEF = 2_500.0, THERMAL_WIND_CAP_MPS = 20.0;

    /** Hectopascals per degree of surface anomaly (2.2), and the gust-ring cold-pool coefficient (2.2). */
    public static final double BREEZE_PRESSURE_HPA_PER_C = -0.25, COLD_POOL_HPA_PER_C = 1.5;

    /** Coriolis factor: {@code f = clamp(north / 0.30, -1, 1)} (2.2). */
    public static final double CORIOLIS_NORTH = 0.30;

    /** System wind cap and per-hectopascal gains: {@code Vmax = min(30, 2 |dp|)} for lows, {@code min(30, 1.2 |dp|)} for highs. */
    public static final double SYSTEM_VMAX_CAP_MPS = 30.0, LOW_VMAX_PER_HPA = 2.0, HIGH_VMAX_PER_HPA = 1.2;

    /** Outer decay of a system wind, {@code (Rm / d)^0.6}; the wind is zero beyond {@code 4 Rm} (2.2). */
    public static final double OUTER_EXPONENT = 0.6, SYSTEM_ZERO_RM = 4.0;

    /** Gaussian scale of a system's pressure, in units of {@code Rm} (2.2). */
    public static final double SYSTEM_PRESSURE_SCALE_RM = 1.6;

    /** Gaussians are dropped beyond this many scales: {@code exp(-36) ~ 2e-16}, far below any output. */
    static final double GAUSS_CUTOFF = 6.0;

    /** The latent envelope limit of 2.7: {@code dp = 20 tanh(dp / 20)}, hectopascals. */
    public static final double DP_LIMIT_HPA = 20.0;

    /** Turn angles of the system wind in degrees: {@code alpha} over water and over land (2.2), and the no-latitude turn. */
    public static final double WATER_ALPHA_DEG = 10.0, LAND_ALPHA_DEG = 20.0, FREE_TURN_DEG = 35.0;

    /** Steering weights of the climatological and the system winds (2.2). */
    public static final double STEER_CLIMATE = 1.3, STEER_SYSTEMS = 0.7;

    private static final AtmosMath.Vec2 ZERO = new AtmosMath.Vec2(0.0, 0.0);

    /**
     * The current pressure anomaly of a system in hectopascals (2.7): {@code dpPeak sin^2(pi age / life) + dpLatent}, then
     * {@code 20 tanh(dp / 20)}. A system with no life has no peak; a non-finite part counts as zero.
     */
    public static double systemDp(SynopticSystem s) {
        Objects.requireNonNull(s, "system");
        double frac = s.life > 0 ? AtmosMath.clamp((double) s.age / (double) s.life, 0.0, 1.0) : 1.0;
        double env = StrictMath.sin(Math.PI * frac);
        env *= env;
        double dp = finite(s.dpPeak) * env + finite(s.dpLatent);
        return AtmosMath.softLimit(dp, DP_LIMIT_HPA);
    }

    /**
     * The wind of one system at a block position (2.2), metres a second on the block axes. The separation is the
     * topology's, so a WRAPPED map gives the minimum image. Zero at the centre, zero beyond {@code 4 Rm}, and zero for a
     * system with no core radius.
     *
     * @param land the land fraction at the position, 0 to 1 (over water the turn is 10 degrees, over land 20)
     * @param north the northness at the position ({@link AtmosTopology#north}, the {@code WindField} convention)
     * @param hasLatitude the planet's latitude flag; without one the turn is 35 degrees whatever the north
     */
    public static AtmosMath.Vec2 systemWind(SynopticSystem s, double px, double pz, double land, double north,
                                            boolean hasLatitude, AtmosTopology topo) {
        Objects.requireNonNull(s, "system");
        Objects.requireNonNull(topo, "topology");
        double[] sep = topo.separation(s.x, s.z, px, pz);
        double d = StrictMath.hypot(sep[0], sep[1]);
        return systemWindFromSeparation(s, sep[0], sep[1], d, systemDp(s), land, north, hasLatitude);
    }

    /** The system wind from a separation {@code (dx, dz) = position - centre} already measured, with its distance and dp. */
    static AtmosMath.Vec2 systemWindFromSeparation(SynopticSystem s, double dx, double dz, double d, double dp,
                                                   double land, double north, boolean hasLatitude) {
        double rm = s.coreRadius;
        if (!(rm > 0) || !Double.isFinite(rm) || !(d > 0) || !(d < SYSTEM_ZERO_RM * rm)) return ZERO;
        boolean low = s.sign != SynopticSystem.Sign.HIGH;
        double vmax = Math.min(SYSTEM_VMAX_CAP_MPS, (low ? LOW_VMAX_PER_HPA : HIGH_VMAX_PER_HPA) * Math.abs(dp));
        double vt = d < rm ? vmax * d / rm : vmax * StrictMath.pow(rm / d, OUTER_EXPONENT);
        vt *= 1.0 - AtmosMath.smooth((d - 3.0 * rm) / rm);
        // Down-gradient unit vector: toward the centre for a low, away from it for a high.
        double sg = low ? -1.0 : 1.0;
        double gx = sg * dx / d, gz = sg * dz / d;
        double theta = turnRadians(land, north, hasLatitude);
        AtmosMath.Vec2 cw = AtmosMath.cw(gx, gz);
        double c = StrictMath.cos(theta), sn = StrictMath.sin(theta);
        return new AtmosMath.Vec2(vt * (c * gx + sn * cw.x()), vt * (c * gz + sn * cw.z()));
    }

    /**
     * Diagnoses the low-level wind, the steering wind and the pressure anomaly of every atmos cell for {@code state}, and
     * writes them to the output arrays (each of length at least {@code statics.count()}). The climatological wind is taken
     * at the state's weather tick {@code 100 step}. Returns the number of non-finite inputs replaced by zero (0 for a clean
     * state). Winds are in metres a second, pressure in hectopascals.
     *
     * <p>The 3 x 3 mean and the gradients use the cells that lie on the map (as {@link AtmosStatics} does), one-sided at a
     * bounded edge. A system or a convective cell reaches only the cells within its cut-off radius, found from the grid.
     */
    public static int diagnose(AtmosState state, AtmosStatics statics, AtmosClimatology.VclimCache clim, AtmosTopology topo,
                               double[] outLowX, double[] outLowZ, double[] outSteerX, double[] outSteerZ,
                               double[] outPPrime) {
        return diagnose(state, statics, clim, topo, outLowX, outLowZ, outSteerX, outSteerZ, outPPrime, 1, null);
    }

    /**
     * Working arrays of {@link #diagnose}, kept by a caller that diagnoses every step (the stepper) so a step allocates
     * none of them (T29p). Every entry a call reads is written earlier in the same call, so nothing carries over from the
     * previous step. Not shared between threads that diagnose at the same time.
     */
    static final class Scratch {
        final int count;
        final double[] ts, ta, vcx, vcz, anomaly, agx, agz, tgx, tgz, sysX, sysZ, pres;

        Scratch(int count) {
            this.count = count;
            ts = new double[count];
            ta = new double[count];
            vcx = new double[count];
            vcz = new double[count];
            anomaly = new double[count];
            agx = new double[count];
            agz = new double[count];
            tgx = new double[count];
            tgz = new double[count];
            sysX = new double[count];
            sysZ = new double[count];
            pres = new double[count];
        }
    }

    /**
     * {@link #diagnose(AtmosState, AtmosStatics, AtmosClimatology.VclimCache, AtmosTopology, double[], double[], double[],
     * double[], double[])} in {@code threads} row bands ({@link RowBands}, T29p), with the caller's working arrays when
     * {@code scratch} holds the grid's count (fresh ones otherwise). The result is bit-identical at every band count: each
     * band writes only its own rows, reads only fields an earlier phase finished, and adds the systems' and the cells'
     * terms to each of its cells in the same order (systems in list order, then cells in list order) as one band does.
     */
    static int diagnose(AtmosState state, AtmosStatics statics, AtmosClimatology.VclimCache clim, AtmosTopology topo,
                        double[] outLowX, double[] outLowZ, double[] outSteerX, double[] outSteerZ,
                        double[] outPPrime, int threads, Scratch scratch) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(statics, "statics");
        Objects.requireNonNull(clim, "clim");
        Objects.requireNonNull(topo, "topology");
        AtmosGrid grid = topo.grid();
        int n = grid.count();
        if (!grid.equals(statics.grid())) throw new IllegalArgumentException("statics are laid over another grid");
        if (state.count() != n || clim.count() != n) throw new IllegalArgumentException("state is laid over another grid");
        if (outLowX.length < n || outLowZ.length < n || outSteerX.length < n || outSteerZ.length < n
                || outPPrime.length < n) {
            throw new IllegalArgumentException("output arrays are too short");
        }
        final boolean hasLat = statics.hasLatitude();
        Scratch w = scratch != null && scratch.count == n ? scratch : new Scratch(n);
        final double[] ts = w.ts, ta = w.ta, vcx = w.vcx, vcz = w.vcz, anomaly = w.anomaly;
        final double[] agx = w.agx, agz = w.agz, tgx = w.tgx, tgz = w.tgz, sysX = w.sysX, sysZ = w.sysZ, pres = w.pres;
        // Rows of the index space: a row is n consecutive indices, so a band of rows is one contiguous index range.
        final int rowLength = grid.n();
        final int rows = n / rowLength;
        final int bands = Math.max(1, Math.min(threads, rows));
        java.util.concurrent.atomic.AtomicInteger badCells = new java.util.concurrent.atomic.AtomicInteger();

        clim.fill(state.step * (long) AtmosState.STEP_TICKS, vcx, vcz);

        // Phase 1: the surface and upper temperatures (each band its own rows).
        RowBands.run(rows, bands, (z0, z1) -> {
            int bad = 0;
            for (int i = z0 * rowLength, end = z1 * rowLength; i < end; i++) {
                float a = state.ts[i], b = state.ta[i];
                if (Float.isFinite(a)) ts[i] = a; else { ts[i] = 0; bad++; }
                if (Float.isFinite(b)) ta[i] = b; else { ta[i] = 0; bad++; }
            }
            if (bad != 0) badCells.addAndGet(bad);
        });

        // Phase 2: the 3 x 3 anomaly and the upper gradient (they read the finished temperatures of every row).
        RowBands.run(rows, bands, (z0, z1) -> {
            for (int i = z0 * rowLength, end = z1 * rowLength; i < end; i++) {
                anomaly[i] = ts[i] - box3x3Mean(ts, i, topo);
            }
            gradientRows(ta, topo, tgx, tgz, z0 * rowLength, z1 * rowLength);
        });

        // The objects that reach the grid, in list order, with their candidate cells (the same as one band finds).
        int bad = 0;
        int sysCount = 0, cellCount = 0;
        SynopticSystem[] sysList = new SynopticSystem[state.systems.size()];
        double[] sysDp = new double[sysList.length];
        int[][] sysNear = new int[sysList.length][];
        for (SynopticSystem s : state.systems) {
            if (!finiteSystem(s)) { bad++; continue; }
            double rm = s.coreRadius;
            if (!(rm > 0)) continue;
            sysList[sysCount] = s;
            sysDp[sysCount] = systemDp(s);
            sysNear[sysCount] = candidates(topo, s.x, s.z, GAUSS_CUTOFF * SYSTEM_PRESSURE_SCALE_RM * rm);
            sysCount++;
        }
        ConvectiveCell[] cellList = new ConvectiveCell[state.cells.size()];
        int[][] cellNear = new int[cellList.length][];
        for (ConvectiveCell c : state.cells) {
            if (!finiteCell(c)) { bad++; continue; }
            double ro = c.ro;
            if (!(ro > 0)) continue;
            cellList[cellCount] = c;
            cellNear[cellCount] = candidates(topo, c.x, c.z, GAUSS_CUTOFF * ro);
            cellCount++;
        }
        final int systems = sysCount, cells = cellCount;

        // Phase 3: the anomaly gradient, the objects' terms on the band's own cells, and the winds.
        RowBands.run(rows, bands, (z0, z1) -> {
            int lo = z0 * rowLength, hi = z1 * rowLength;
            gradientRows(anomaly, topo, agx, agz, lo, hi);
            for (int i = lo; i < hi; i++) {
                sysX[i] = 0;
                sysZ[i] = 0;
                pres[i] = 0;
            }
            for (int q = 0; q < systems; q++) {
                SynopticSystem s = sysList[q];
                double rm = s.coreRadius;
                double dpNow = sysDp[q];
                double reach = GAUSS_CUTOFF * SYSTEM_PRESSURE_SCALE_RM * rm;
                for (int i : sysNear[q]) {
                    if (i < lo || i >= hi) continue;
                    double[] sep = topo.separation(s.x, s.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
                    double d = StrictMath.hypot(sep[0], sep[1]);
                    if (d <= reach) {
                        double scale = SYSTEM_PRESSURE_SCALE_RM * rm;
                        pres[i] += dpNow * StrictMath.exp(-(d / scale) * (d / scale));
                    }
                    AtmosMath.Vec2 v = systemWindFromSeparation(s, sep[0], sep[1], d, dpNow,
                            statics.landFrac(i), statics.north(i), hasLat);
                    sysX[i] += v.x();
                    sysZ[i] += v.z();
                }
            }
            for (int q = 0; q < cells; q++) {
                ConvectiveCell c = cellList[q];
                double ro = c.ro;
                double reach = GAUSS_CUTOFF * ro;
                for (int i : cellNear[q]) {
                    if (i < lo || i >= hi) continue;
                    double[] sep = topo.separation(c.x, c.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
                    double d = StrictMath.hypot(sep[0], sep[1]);
                    if (d <= reach) pres[i] += COLD_POOL_HPA_PER_C * c.cpool * StrictMath.exp(-(d / ro) * (d / ro));
                }
            }
            for (int i = lo; i < hi; i++) {
                AtmosMath.Vec2 breeze = thermalBreeze(agx[i], agz[i]);
                // No latitude means no Coriolis force, so the thermal wind has no turn to balance and is zero.
                double f = hasLat ? AtmosMath.clamp(finiteOr(statics.north(i), 0.0) / CORIOLIS_NORTH, -1.0, 1.0) : 0.0;
                AtmosMath.Vec2 tw = thermalWind(tgx[i], tgz[i], f);

                double lowX = vcx[i] + sysX[i] + breeze.x();
                double lowZ = vcz[i] + sysZ[i] + breeze.z();
                double steerX = STEER_CLIMATE * vcx[i] + STEER_SYSTEMS * sysX[i] + tw.x();
                double steerZ = STEER_CLIMATE * vcz[i] + STEER_SYSTEMS * sysZ[i] + tw.z();
                softLimitInto(lowX, lowZ, outLowX, outLowZ, i);
                softLimitInto(steerX, steerZ, outSteerX, outSteerZ, i);
                outPPrime[i] = pres[i] + BREEZE_PRESSURE_HPA_PER_C * anomaly[i];
            }
        });
        return bad + badCells.get();
    }

    /** The thermal breeze of a surface-anomaly gradient (degrees C per block): {@code 400 grad}, capped at 6 m/s. */
    static AtmosMath.Vec2 thermalBreeze(double gradX, double gradZ) {
        return capped(BREEZE_COEF * finite(gradX), BREEZE_COEF * finite(gradZ), BREEZE_CAP_MPS);
    }

    /**
     * The thermal wind of an upper-air gradient (degrees C per block) at Coriolis factor {@code f}: the 2.5 m/s per
     * (degrees C per km) turn, {@code 2,500 f CCW(grad)}, capped at 20 m/s.
     */
    static AtmosMath.Vec2 thermalWind(double gradX, double gradZ, double f) {
        AtmosMath.Vec2 ccw = AtmosMath.ccw(finite(gradX), finite(gradZ));
        double k = THERMAL_WIND_COEF * finite(f);
        return capped(k * ccw.x(), k * ccw.z(), THERMAL_WIND_CAP_MPS);
    }

    /**
     * The turn of a system wind in radians (2.2): {@code (90 - alpha) f} with {@code alpha} from the land share, or 35
     * degrees on a planet with no latitude.
     */
    static double turnRadians(double land, double north, boolean hasLatitude) {
        if (!hasLatitude) return Math.toRadians(FREE_TURN_DEG);
        double shareLand = AtmosMath.clamp(finite(land), 0.0, 1.0);
        double alpha = WATER_ALPHA_DEG + (LAND_ALPHA_DEG - WATER_ALPHA_DEG) * shareLand;
        double f = AtmosMath.clamp(finite(north) / CORIOLIS_NORTH, -1.0, 1.0);
        return Math.toRadians((90.0 - alpha) * f);
    }

    /** The mean of the on-map cells of the 3 x 3 box centred on cell {@code i} (the box includes the cell). */
    private static double box3x3Mean(double[] field, int i, AtmosTopology topo) {
        AtmosGrid g = topo.grid();
        int x = g.x(i), z = g.z(i);
        double sum = 0;
        int present = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int j = topo.cellOrMinusOne(x + dx, z + dz);
                if (j < 0) continue;
                sum += field[j];
                present++;
            }
        }
        return present > 0 ? sum / present : field[i];
    }

    /**
     * Central differences of a field per block (divided by the cell width), one-sided at a bounded edge and zero where a
     * cell has no neighbour on the map, for the cells {@code [from, to)}.
     */
    private static void gradientRows(double[] field, AtmosTopology topo, double[] outX, double[] outZ, int from, int to) {
        AtmosGrid g = topo.grid();
        double step = g.cellWidth();
        for (int i = from; i < to; i++) {
            int x = g.x(i), z = g.z(i);
            outX[i] = slope(field, i, topo.cellOrMinusOne(x - 1, z), topo.cellOrMinusOne(x + 1, z), step);
            outZ[i] = slope(field, i, topo.cellOrMinusOne(x, z - 1), topo.cellOrMinusOne(x, z + 1), step);
        }
    }

    private static double slope(double[] field, int self, int lo, int hi, double step) {
        if (lo >= 0 && hi >= 0) return (field[hi] - field[lo]) / (2 * step);
        if (hi >= 0) return (field[hi] - field[self]) / step;
        if (lo >= 0) return (field[self] - field[lo]) / step;
        return 0;
    }

    /**
     * The atmos cells whose centres may lie within {@code radius} blocks of a position, as a list of distinct indices.
     * A BOUNDED map gives the cells of the box that lie on the map. A WRAPPED box that would cover the torus gives every
     * cell (the separation then supplies the minimum image), so no cell is counted twice.
     */
    static int[] candidates(AtmosTopology topo, double bx, double bz, double radius) {
        AtmosGrid g = topo.grid();
        int n = g.n();
        double[] p = topo.wrap(bx, bz);
        double gx = topo.gridX(p[0]), gz = topo.gridZ(p[1]);
        double rc = radius / g.cellWidth() + 1.0;
        if (!(rc < 1e9)) rc = 1e9;
        double x0 = Math.floor(gx - rc), x1 = Math.ceil(gx + rc), z0 = Math.floor(gz - rc), z1 = Math.ceil(gz + rc);
        if (topo.wrapped()) {
            if (x1 - x0 + 1 >= n || z1 - z0 + 1 >= n) return allCells(n * n);
            int nx = (int) (x1 - x0 + 1), nz = (int) (z1 - z0 + 1);
            int[] out = new int[nx * nz];
            int k = 0;
            for (int z = (int) z0; z <= (int) z1; z++) {
                for (int x = (int) x0; x <= (int) x1; x++) {
                    out[k++] = topo.cellOrMinusOne(x, z);
                }
            }
            return out;
        }
        int lx = (int) Math.max(0, x0), hx = (int) Math.min(n - 1, x1);
        int lz = (int) Math.max(0, z0), hz = (int) Math.min(n - 1, z1);
        if (hx < lx || hz < lz) return new int[0];
        int[] out = new int[(hx - lx + 1) * (hz - lz + 1)];
        int k = 0;
        for (int z = lz; z <= hz; z++) {
            for (int x = lx; x <= hx; x++) out[k++] = topo.cellOrMinusOne(x, z);
        }
        return out;
    }

    private static int[] allCells(int count) {
        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = i;
        return out;
    }

    /** Applies the soft limit to a vector and writes it to the output arrays at {@code i}. */
    private static void softLimitInto(double x, double z, double[] outX, double[] outZ, int i) {
        double m = StrictMath.hypot(x, z);
        if (!(m > 0) || !Double.isFinite(m)) {
            outX[i] = 0;
            outZ[i] = 0;
            return;
        }
        double s = AtmosMath.softLimit(m, SOFT_LIMIT_MPS) / m;
        outX[i] = x * s;
        outZ[i] = z * s;
    }

    /** Scales a vector down to {@code cap} when it is longer; leaves a shorter one unchanged. */
    private static AtmosMath.Vec2 capped(double x, double z, double cap) {
        double m = StrictMath.hypot(x, z);
        if (!(m > cap)) return new AtmosMath.Vec2(x, z);
        double s = cap / m;
        return new AtmosMath.Vec2(x * s, z * s);
    }

    private static boolean finiteSystem(SynopticSystem s) {
        return Double.isFinite(s.x) && Double.isFinite(s.z) && Double.isFinite(s.coreRadius)
                && Double.isFinite(s.dpPeak) && Double.isFinite(s.dpLatent);
    }

    private static boolean finiteCell(ConvectiveCell c) {
        return Double.isFinite(c.x) && Double.isFinite(c.z) && Double.isFinite(c.ro) && Double.isFinite(c.cpool);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }

    private static double finiteOr(double v, double fallback) {
        return Double.isFinite(v) ? v : fallback;
    }
}
