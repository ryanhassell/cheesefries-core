package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * Synoptic lows and highs: births, motion, envelope and removal, step 7 of the atmosphere step (ATMOSPHERE-DESIGN 2.7,
 * task T11), and the frontal diagnostic {@code F}.
 *
 * <p><b>Birth</b> (once per step, atmos cells in index order). Baroclinicity {@code β = |∇θa| / Gref} with
 * {@code |∇θa|} in degrees per kilometre and {@code Gref} the planet's median mid-latitude gradient of the same field's
 * annual mean (deviation 1 below). Propensity per km² per step
 * {@code ν = ν0·smooth((β − 0.6)/0.8)·(1 + 0.5·smooth(−Vclim·∇h̃/0.02))}, {@code ν0 = 1.5e-6} (CAL). There is no
 * controller factor and no imposed seasonal factor (revision 1): the seasonal swing of {@code Tday} grows with latitude, so
 * the live {@code |∇Ta|}, and with it {@code β}, is larger in winter and the winter maximum emerges. A birth happens when
 * {@code unit(seed, SYS, k, cell) < ν·Δ_km²·(span/100)} and no system lies within {@code 2·(Rm1 + Rm2)}; the population
 * cap of 1.4 is a guard, not a target, and a birth it refuses is counted. Sign: HIGH in cold advection
 * ({@code V_low·∇θs > 0}) or sinking air ({@code w < 0}), else LOW. Size, depth and life are hashed from the new id within
 * the ranges of 1.4. A newborn has age 0 (amplitude 0) and its steering velocity; it first moves on the next step.
 *
 * <p><b>Motion.</b> The mean of {@code V_steer} over 8 points on the annulus {@code [Rm, 3Rm]} (at {@code 2Rm}, every 45
 * degrees) with the system's own share {@code 0.7·Vsys} taken out (no self-advection), plus 1 m/s poleward for lows
 * (scaled by the Coriolis factor {@code clamp(north/0.30, −1, 1)}, so it fades through the equator and is absent on a
 * planet with no latitude); the speed is soft-clamped into 4 to 15 m/s (identity between 6 and 12). A WRAPPED position
 * wraps.
 *
 * <p><b>Envelope.</b> {@link AtmosWind#systemDp}: {@code dpPeak·sin²(π·age/life) + dpLatent}, then {@code 20·tanh(dp/20)}.
 * Lows deepen from latent heat: {@code dpLatent ← dpLatent·(1 − span/24,000) − 0.002·(condensation inside Rm, mm·km²)};
 * highs only decay it. Over land (centre land fraction above 0.5) {@code age} advances 1.5 times (filling). So that
 * nothing pops in or out, the latent part is bounded by {@code 20·sin(π·age/life)}: it is 0 at birth and at death and
 * continuous between (a bound that binds is counted, never thrown).
 *
 * <p><b>Removal.</b> {@code age ≥ life}, or a centre more than 32 km outside a BOUNDED map
 * ({@link AtmosTopology#inHalo}), or a non-finite system (counted).
 *
 * <p><b>Fronts are not objects.</b> {@link #frontal} gives {@code F = |∇θs|·max(0, −div V_low)} for the map, the soak and the
 * cell-gap rule.
 *
 * <p><b>Deviations</b> (recorded for the review), both the sea-level equivalent T10 adopted for its frontal lift
 * ({@link AtmosColumn#lift}, T10 deviation 4):
 * <ol>
 *   <li>{@code β} is measured on {@code θa = Ta + Γ·surfaceY}, the upper air compared at one height, not on the raw
 *       {@code Ta}, which carries the terrain lapse of {@code Tday}: on a 65 km test planet the raw gradient across
 *       relief made the tropics as baroclinic as the mid latitudes and flattened the seasonal cycle (winter to summer
 *       propensity 1.5 to 1 in the 0.2 to 0.45 band; 3.7 to 1 on {@code θa}). {@code Gref} is measured on the same
 *       field ({@link #seaLevelGRef}: T5's median, of the annual-mean {@code Taclim + Γ·surfaceY}), so {@code β} stays
 *       planet-size independent; {@link AtmosStatics#gRef} (raw) is not used.</li>
 *   <li>The cold-advection test of the sign and the frontal diagnostic use {@code θs = Ts + Γ·surfaceY}; with the raw
 *       {@code Ts} every upslope wind would read as cold advection.</li>
 * </ol>
 *
 * <p>Pure: imports only {@code java.*} and the package. Nothing throws on a numeric value: non-finite inputs read as zero
 * and are counted in {@link Report#invalid}. Arrays laid over another grid are a caller bug and throw
 * {@link IllegalArgumentException}. Transcendental calls use {@link StrictMath}. Systems are processed in id order and the
 * list is left sorted by id.
 */
public final class AtmosSystems {
    private AtmosSystems() {}

    /** Birth propensity per km² per step at full baroclinicity and no lee term (2.7, CAL). */
    public static final double NU0 = 1.5e-6;
    /** Baroclinicity onset and ramp: {@code smooth((β − 0.6)/0.8)} (2.7). */
    public static final double BETA_ON = 0.6, BETA_RAMP = 0.8;
    /** Lee cyclogenesis gain and scale: {@code 1 + 0.5·smooth(−Vclim·∇h̃/0.02)} (2.7). */
    public static final double LEE_GAIN = 0.5, LEE_SCALE_MPS = 0.02;
    /** Steps are counted in units of 100 ticks for the birth chance: {@code ν·Δ_km²·(span/100)}. */
    public static final double BIRTH_SPAN_TICKS = 100.0;

    /** Core radius of lows in blocks (1.4); highs are {@link #HIGH_RADIUS_SCALE} times larger. */
    public static final double LOW_RM_MIN = 8_000.0, LOW_RM_MAX = 15_000.0, HIGH_RADIUS_SCALE = 1.5;
    /** Peak depth of lows, hPa (negative, 4 to 12 deep), and of highs (positive, 3 to 10) (1.4). */
    public static final double LOW_DP_MIN = 4.0, LOW_DP_MAX = 12.0, HIGH_DP_MIN = 3.0, HIGH_DP_MAX = 10.0;
    /** Life in ticks, 1.5 to 5 game days (1.4). */
    public static final long LIFE_MIN = 36_000L, LIFE_MAX = 120_000L;

    /** Decay time of the latent part, ticks, and its gain in hPa per mm·km² condensed inside {@code Rm} (2.7). */
    public static final double LATENT_TICKS = 24_000.0, LATENT_GAIN = 0.002;
    /** Ageing over land (filling) and the centre land fraction above which it applies (2.7). */
    public static final double LAND_AGEING = 1.5, LAND_CENTRE = 0.5;

    /** Steering annulus: 8 points at {@code 2·Rm}, the middle of {@code [Rm, 3Rm]} (2.7). */
    public static final int ANNULUS_POINTS = 8;
    public static final double ANNULUS_RADIUS_RM = 2.0;
    /** Poleward drift of lows, m/s (2.7). */
    public static final double POLEWARD_MPS = 1.0;
    /** Speed soft clamp: always inside (4, 15) m/s, the identity between 6 and 12 (2.7). */
    public static final double SPEED_MIN = 4.0, SPEED_MAX = 15.0, SPEED_KNEE_LOW = 6.0, SPEED_KNEE_HIGH = 12.0;
    /** Below this steering speed (m/s) the heading blends toward the previous one (no direction from residue). */
    public static final double DIRECTION_MEMORY_MPS = 1.0;

    /** Systems keep {@code 2·(Rm1 + Rm2)} apart at birth (2.7). */
    public static final double GAP_FACTOR = 2.0;

    /** Seconds per tick (1 tick = 0.05 s, 1.1). */
    static final double SECONDS_PER_TICK = 0.05;

    /** Hash salts of the system id and its depth draw (the radius and life use {@link AtmosMath#RADIUS}, {@link AtmosMath#LIFE}). */
    static final long ID_SALT = 0x3C6EF372FE94F82BL, DEPTH_SALT = 0xA54FF53A5F1D36F1L;

    /** Calibration knobs the soak may move (T29). {@code nu0} is the birth propensity constant of 2.7. */
    public record Params(double nu0) {
        public static final Params DEFAULT = new Params(NU0);
    }

    /**
     * The per-grid fields the systems read: the topology, the land fraction, the gradient of the air's lower boundary
     * ({@code ∇h̃}, {@link AtmosStatics#gradSx}), the surface Y (for {@code θa} and {@code θs}), {@code Gref} (degrees
     * per km, {@link #seaLevelGRef}) and the latitude flag. {@link #of(AtmosStatics)} takes them from the statics; tests may lay synthetic fields.
     */
    public static final class Terrain {
        final AtmosTopology topo;
        final float[] land, gradSx, gradSz, surfaceY;
        final double gRef;
        final boolean hasLatitude;

        public Terrain(AtmosTopology topo, float[] land, float[] gradSx, float[] gradSz, float[] surfaceY, double gRef,
                       boolean hasLatitude) {
            this.topo = Objects.requireNonNull(topo, "topology");
            int n = topo.grid().count();
            if (land.length != n || gradSx.length != n || gradSz.length != n || surfaceY.length != n) {
                throw new IllegalArgumentException("terrain is laid over another grid");
            }
            this.land = land;
            this.gradSx = gradSx;
            this.gradSz = gradSz;
            this.surfaceY = surfaceY;
            this.gRef = Double.isFinite(gRef) && gRef > 0 ? gRef : AtmosStatics.GRADIENT_FLOOR;
            this.hasLatitude = hasLatitude;
        }

        public static Terrain of(AtmosStatics st) {
            int n = st.count();
            float[] land = new float[n], gx = new float[n], gz = new float[n], sy = new float[n];
            for (int i = 0; i < n; i++) {
                land[i] = st.landFrac(i);
                gx[i] = st.gradSx(i);
                gz[i] = st.gradSz(i);
                sy[i] = st.surfaceY(i);
            }
            return new Terrain(st.topology(), land, gx, gz, sy, seaLevelGRef(st), st.hasLatitude());
        }

        public AtmosTopology topology() { return topo; }
    }

    /**
     * The step's diagnosed inputs, each per atmos cell: {@code V_low} and {@code V_steer} (m/s, {@link AtmosWind#diagnose}
     * on state {@code k}), the climatological wind {@code Vclim} (m/s, {@link AtmosClimatology.VclimCache#fill}), the
     * forced lift {@code w} (m/s) and the condensation of the step (mm), both from {@link AtmosColumn.Diagnostics}.
     * {@code w} or {@code condensation} may be null, read as zero.
     */
    public record Inputs(double[] lowX, double[] lowZ, double[] steerX, double[] steerZ, double[] vclimX, double[] vclimZ,
                         float[] w, float[] condensation) {
        public Inputs {
            Objects.requireNonNull(lowX, "lowX");
            Objects.requireNonNull(lowZ, "lowZ");
            Objects.requireNonNull(steerX, "steerX");
            Objects.requireNonNull(steerZ, "steerZ");
            Objects.requireNonNull(vclimX, "vclimX");
            Objects.requireNonNull(vclimZ, "vclimZ");
        }

        /** The inputs of a step from its diagnostics (lift and condensation). */
        public static Inputs of(double[] lowX, double[] lowZ, double[] steerX, double[] steerZ, double[] vclimX,
                                double[] vclimZ, AtmosColumn.Diagnostics diag) {
            return new Inputs(lowX, lowZ, steerX, steerZ, vclimX, vclimZ, diag == null ? null : diag.w,
                    diag == null ? null : diag.condensation);
        }

        void check(int n) {
            if (lowX.length < n || lowZ.length < n || steerX.length < n || steerZ.length < n || vclimX.length < n
                    || vclimZ.length < n || (w != null && w.length < n)
                    || (condensation != null && condensation.length < n)) {
                throw new IllegalArgumentException("input arrays are too short");
            }
        }
    }

    /** One birth, for the soak, the readout and the tests. {@code beta} and {@code nu} are the values the draw used. */
    public record Birth(long id, long step, int cell, SynopticSystem.Sign sign, double x, double z, double beta, double nu,
                        double chance, double draw) {}

    /**
     * What a step did. Counts never throw; {@code births} lists every system born, in cell order, and {@code refused}
     * every successful draw the gap rule or the cap turned down (its {@code id} is the id the system would have had).
     */
    public static final class Report {
        public final List<Birth> births = new ArrayList<>();
        public final List<Birth> refused = new ArrayList<>();
        /** Draws that succeeded but were refused by the gap rule, or by the population cap (soak criterion 17). */
        public int refusedByGap, refusedAtCap;
        /** Systems removed at the end of their life, outside the halo, or because a field was not finite. */
        public int removedAged, removedOutside, removedInvalid;
        /** Latent parts held by the birth-and-death bound, and non-finite inputs read as zero. */
        public int latentBounded, invalid;
    }

    /** The population cap of 1.4: {@code max(16, ⌈(mapArea + haloArea)_km² / 1,000⌉)}; a torus has no halo. */
    public static int cap(AtmosTopology topo) {
        double side = topo.grid().side();
        double span = topo.wrapped() ? side : side + 2.0 * AtmosGrid.HALO_BLOCKS;
        double km2 = span * span / 1.0e6;
        return (int) Math.max(16, Math.ceil(km2 / 1_000.0));
    }

    /**
     * Step 7 with the statics' terrain and the default calibration. This rebuilds {@link Terrain#of} (four copied fields,
     * a gradient pass and the median sort of {@link #seaLevelGRef}) on every call; a runner stepping every 5 seconds
     * should build the terrain once per statics and call {@link #step(AtmosState, Terrain, Inputs, long, int, Params)}.
     */
    public static Report step(AtmosState state, AtmosStatics statics, Inputs in, long seed, int span) {
        return step(state, Terrain.of(statics), in, seed, span, Params.DEFAULT);
    }

    /**
     * Step 7 of 2 on {@code state} (state {@code k}, {@code k = state.step}): births, then motion, envelope and removal of
     * the systems that existed before the step. Mutates {@code state.systems} and leaves it sorted by id. {@code span} is
     * clamped to [{@link StepInput#MIN_SPAN}, {@link StepInput#MAX_SPAN}].
     */
    public static Report step(AtmosState state, Terrain terrain, Inputs in, long seed, int span, Params params) {
        return step(state, terrain, in, seed, span, params, AtmosMotion.UNSCALED);
    }

    /**
     * {@link #step(AtmosState, Terrain, Inputs, long, int, Params)} with the weather-motion scale ({@link AtmosMotion}): a
     * system keeps its steering velocity (and so every physical use of it) but is displaced {@code motionScale} times it.
     */
    public static Report step(AtmosState state, Terrain terrain, Inputs in, long seed, int span, Params params,
                              double motionScale) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(terrain, "terrain");
        Objects.requireNonNull(in, "inputs");
        Params p = params == null ? Params.DEFAULT : params;
        AtmosTopology topo = terrain.topo;
        int n = topo.grid().count();
        if (state.count() != n) throw new IllegalArgumentException("state is laid over another grid");
        in.check(n);
        int sp = StepInput.clampSpan(span);
        Report report = new Report();

        state.systems.sort(Comparator.comparingLong(s -> s.id));
        List<SynopticSystem> existing = new ArrayList<>(state.systems);
        births(state, terrain, in, seed, sp, p, report);

        for (SynopticSystem s : existing) {
            if (!finite(s)) {
                state.systems.remove(s);
                report.removedInvalid++;
                continue;
            }
            double landHere = AtmosMath.clamp(bilinear(terrain.land, topo, s.x, s.z), 0, 1);
            double condKm2 = s.sign == SynopticSystem.Sign.LOW ? condensationInside(s, terrain, in.condensation, report) : 0;
            move(s, terrain, in.steerX, in.steerZ, sp, report, motionScale);
            if (advanceEnvelope(s, landHere, condKm2, sp)) report.latentBounded++;
        }
        for (Iterator<SynopticSystem> it = state.systems.iterator(); it.hasNext(); ) {
            SynopticSystem s = it.next();
            if (s.age >= s.life) {
                it.remove();
                report.removedAged++;
            } else if (!topo.wrapped() && !topo.inHalo(s.x, s.z)) {
                it.remove();
                report.removedOutside++;
            }
        }
        state.systems.sort(Comparator.comparingLong(s -> s.id));
        return report;
    }

    // ---- births ---------------------------------------------------------------------------------------------------

    private static void births(AtmosState state, Terrain t, Inputs in, long seed, int span, Params p, Report report) {
        AtmosTopology topo = t.topo;
        AtmosGrid grid = topo.grid();
        int n = grid.count();
        double areaKm2 = grid.areaKm2();
        double spanFactor = span / BIRTH_SPAN_TICKS;
        int cap = cap(topo);
        long k = state.step;

        double[] ta = new double[n], th = new double[n];
        for (int i = 0; i < n; i++) {
            float a = state.ta[i], b = state.ts[i];
            double lift = AtmosColumn.GAMMA * finite(t.surfaceY[i]);
            if (Float.isFinite(a)) ta[i] = a + lift; else report.invalid++;
            double ts = Float.isFinite(b) ? b : 0;
            if (!Float.isFinite(b)) report.invalid++;
            th[i] = ts + lift;
        }
        double[] tgx = new double[n], tgz = new double[n], hgx = new double[n], hgz = new double[n];
        gradient(ta, topo, tgx, tgz);
        gradient(th, topo, hgx, hgz);

        for (int i = 0; i < n; i++) {
            double beta = baroclinicity(tgx[i], tgz[i], t.gRef);
            double lee = -(finite(in.vclimX()[i]) * finite(t.gradSx[i]) + finite(in.vclimZ()[i]) * finite(t.gradSz[i]));
            double nu = propensity(p.nu0(), beta, lee);
            if (!(nu > 0)) continue;
            double chance = nu * areaKm2 * spanFactor;
            double u = AtmosMath.unit(seed, AtmosMath.SYS, k, i);
            if (!(u < chance)) continue;

            long id = AtmosMath.mixId(seed, AtmosMath.SYS ^ ID_SALT, k, i);
            double lowX = finite(in.lowX()[i]), lowZ = finite(in.lowZ()[i]);
            double w = in.w() == null ? 0 : finite(in.w()[i]);
            boolean cold = lowX * hgx[i] + lowZ * hgz[i] > 0;
            SynopticSystem.Sign sign = cold || w < 0 ? SynopticSystem.Sign.HIGH : SynopticSystem.Sign.LOW;
            SynopticSystem s = newborn(id, sign, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));

            if (tooClose(s, state.systems, topo)) {
                report.refusedByGap++;
                report.refused.add(new Birth(id, k, i, sign, s.x, s.z, beta, nu, chance, u));
                continue;
            }
            if (state.systems.size() >= cap) {
                report.refusedAtCap++;
                report.refused.add(new Birth(id, k, i, sign, s.x, s.z, beta, nu, chance, u));
                continue;
            }
            if (idTaken(id, state.systems)) {
                report.invalid++;
                continue;
            }
            AtmosMath.Vec2 v = steering(s, t, in.steerX(), in.steerZ(), report);
            s.vx = v.x();
            s.vz = v.z();
            state.systems.add(s);
            report.births.add(new Birth(id, k, i, sign, s.x, s.z, beta, nu, chance, u));
        }
    }

    /**
     * The planet's reference gradient for {@code β}, degrees per km: the median over the cells with
     * {@code 0.3 ≤ |latC| ≤ 0.7} of {@code 1000·|∇(20·(tModel − 0.45·|latC|) + Γ·surfaceY)|} (the annual-mean
     * {@code Taclim} at one height, T5's rule on the sea-level-equivalent field), central differences one-sided at a
     * BOUNDED edge, floor {@link AtmosStatics#GRADIENT_FLOOR}.
     */
    public static double seaLevelGRef(AtmosStatics st) {
        AtmosTopology topo = st.topology();
        int n = st.count();
        double[] f = new double[n];
        for (int i = 0; i < n; i++) {
            double lat = AtmosMath.clamp(finite(st.latC(i)), -1, 1);
            f[i] = 20.0 * (finite(st.tModel(i)) - 0.45 * Math.abs(lat)) + AtmosColumn.GAMMA * finite(st.surfaceY(i));
        }
        double[] gx = new double[n], gz = new double[n];
        gradient(f, topo, gx, gz);
        double[] band = new double[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            double lat = Math.abs(finite(st.latC(i)));
            if (lat < 0.3 || lat > 0.7) continue;
            band[m++] = 1_000.0 * StrictMath.hypot(gx[i], gz[i]);
        }
        if (m == 0) return AtmosStatics.GRADIENT_FLOOR;
        double[] sorted = Arrays.copyOf(band, m);
        Arrays.sort(sorted);
        double med = (m % 2 == 1) ? sorted[m / 2] : 0.5 * (sorted[m / 2 - 1] + sorted[m / 2]);
        return med >= AtmosStatics.GRADIENT_FLOOR ? med : AtmosStatics.GRADIENT_FLOOR;
    }

    /** {@code β = 1000·|∇θa| / Gref}: the upper-air gradient in degrees per km over the planet's reference gradient. */
    public static double baroclinicity(double gradX, double gradZ, double gRef) {
        double g = 1_000.0 * StrictMath.hypot(finite(gradX), finite(gradZ));
        double ref = Double.isFinite(gRef) && gRef > 0 ? gRef : AtmosStatics.GRADIENT_FLOOR;
        return g / ref;
    }

    /**
     * Birth propensity per km² per step (2.7): {@code ν0·smooth((β − 0.6)/0.8)·(1 + 0.5·smooth(lee/0.02))}, {@code lee =
     * −Vclim·∇h̃} in m/s (positive where the climatological wind runs down the slope). Exactly zero for {@code β ≤ 0.6}.
     */
    public static double propensity(double nu0, double beta, double lee) {
        double b = AtmosMath.smooth((finite(beta) - BETA_ON) / BETA_RAMP);
        if (!(b > 0)) return 0;
        double l = AtmosMath.smooth(finite(lee) / LEE_SCALE_MPS);
        double nu = finite(nu0) * b * (1 + LEE_GAIN * l);
        return nu > 0 ? nu : 0;
    }

    /** A system at age 0 with its size, depth and life hashed from its id (1.4). */
    static SynopticSystem newborn(long id, SynopticSystem.Sign sign, double x, double z) {
        SynopticSystem s = new SynopticSystem();
        s.id = id;
        s.sign = sign;
        s.x = x;
        s.z = z;
        double ur = AtmosMath.unit(id, AtmosMath.RADIUS, 0, 0);
        double ud = AtmosMath.unit(id, DEPTH_SALT, 0, 0);
        double ul = AtmosMath.unit(id, AtmosMath.LIFE, 0, 0);
        double rm = LOW_RM_MIN + (LOW_RM_MAX - LOW_RM_MIN) * ur;
        if (sign == SynopticSystem.Sign.HIGH) {
            s.coreRadius = HIGH_RADIUS_SCALE * rm;
            s.dpPeak = HIGH_DP_MIN + (HIGH_DP_MAX - HIGH_DP_MIN) * ud;
        } else {
            s.coreRadius = rm;
            s.dpPeak = -(LOW_DP_MIN + (LOW_DP_MAX - LOW_DP_MIN) * ud);
        }
        s.life = LIFE_MIN + Math.round((LIFE_MAX - LIFE_MIN) * ul);
        s.age = 0;
        s.dpLatent = 0;
        return s;
    }

    private static boolean tooClose(SynopticSystem s, List<SynopticSystem> others, AtmosTopology topo) {
        for (SynopticSystem o : others) {
            if (!finite(o)) continue;
            double[] sep = topo.separation(o.x, o.z, s.x, s.z);
            double gap = GAP_FACTOR * (s.coreRadius + o.coreRadius);
            if (sep[0] * sep[0] + sep[1] * sep[1] < gap * gap) return true;
        }
        return false;
    }

    private static boolean idTaken(long id, List<SynopticSystem> others) {
        for (SynopticSystem o : others) if (o.id == id) return true;
        return false;
    }

    // ---- motion ---------------------------------------------------------------------------------------------------

    /**
     * The steering velocity of a system (2.7), m/s: the mean of {@code V_steer − 0.7·Vsys(self)} over 8 annulus points at
     * {@code 2·Rm}, plus the poleward drift of a low, soft-clamped to 4 to 15 m/s. {@code steerX, steerZ} are the
     * diagnosed steering wind of state {@code k}, which already holds the system's own share. That share is taken out
     * at the grid nodes the bilinear read uses, exactly as {@link AtmosWind#diagnose} put it there (from the node's cell
     * centre, with the cell's land fraction and northness): off a BOUNDED map the read clamps to the edge cells, so the
     * subtraction is made at those cells too, and a system on the edge or in the halo is not carried by its own
     * circulation (the soft limit of 45 m/s makes the subtraction approximate in winds near that limit).
     */
    public static AtmosMath.Vec2 steering(SynopticSystem s, Terrain t, double[] steerX, double[] steerZ, Report report) {
        AtmosTopology topo = t.topo;
        AtmosGrid grid = topo.grid();
        int n = grid.n();
        boolean wrapped = topo.wrapped();
        double rm = s.coreRadius > 0 && Double.isFinite(s.coreRadius) ? s.coreRadius : LOW_RM_MIN;
        double radius = ANNULUS_RADIUS_RM * rm;
        double dpNow = AtmosWind.systemDp(s);
        int[] node = new int[4];
        double[] weight = new double[4];
        double sx = 0, sz = 0;
        for (int j = 0; j < ANNULUS_POINTS; j++) {
            double a = 2 * Math.PI * j / ANNULUS_POINTS;
            double px = s.x + radius * StrictMath.cos(a), pz = s.z + radius * StrictMath.sin(a);
            double gx = topo.gridX(px), gz = topo.gridZ(pz);
            if (!wrapped) {
                gx = AtmosMath.clamp(gx, 0, n - 1);
                gz = AtmosMath.clamp(gz, 0, n - 1);
            }
            double fx = Math.floor(gx), fz = Math.floor(gz);
            double tx = gx - fx, tz = gz - fz;
            int x0 = (int) fx, z0 = (int) fz;
            int x1 = wrapped ? x0 + 1 : Math.min(n - 1, x0 + 1);
            int z1 = wrapped ? z0 + 1 : Math.min(n - 1, z0 + 1);
            node[0] = topo.cellOrMinusOne(x0, z0);
            node[1] = topo.cellOrMinusOne(x1, z0);
            node[2] = topo.cellOrMinusOne(x0, z1);
            node[3] = topo.cellOrMinusOne(x1, z1);
            weight[0] = (1 - tx) * (1 - tz);
            weight[1] = tx * (1 - tz);
            weight[2] = (1 - tx) * tz;
            weight[3] = tx * tz;
            for (int q = 0; q < 4; q++) {
                int i = node[q];
                if (i < 0 || weight[q] == 0) continue;
                double cx = topo.blockX(grid.x(i)), cz = topo.blockZ(grid.z(i));
                double[] sep = topo.separation(s.x, s.z, cx, cz);
                double d = StrictMath.hypot(sep[0], sep[1]);
                // The northness as AtmosStatics stores it (a float at the cell centre), as diagnose reads it.
                double north = (float) topo.north(cx, cz);
                double land = AtmosMath.clamp(finite(t.land[i]), 0, 1);
                AtmosMath.Vec2 self = AtmosWind.systemWindFromSeparation(s, sep[0], sep[1], d, dpNow, land, north,
                        t.hasLatitude);
                sx += weight[q] * (finite(steerX[i]) - AtmosWind.STEER_SYSTEMS * self.x());
                sz += weight[q] * (finite(steerZ[i]) - AtmosWind.STEER_SYSTEMS * self.z());
            }
        }
        sx /= ANNULUS_POINTS;
        sz /= ANNULUS_POINTS;
        if (!Double.isFinite(sx) || !Double.isFinite(sz)) {
            if (report != null) report.invalid++;
            sx = 0;
            sz = 0;
        }
        if (s.sign != SynopticSystem.Sign.HIGH && t.hasLatitude) {
            // Poleward is toward larger |north|; north > 0 lies toward -z (the WindField convention, 1.2).
            double f = AtmosMath.clamp(topo.north(s.x, s.z) / AtmosWind.CORIOLIS_NORTH, -1, 1);
            sz -= POLEWARD_MPS * f;
        }
        return clampSpeed(sx, sz, s.vx, s.vz);
    }

    /** Moves a system by its steering for {@code span} ticks and wraps it on a torus. */
    private static void move(SynopticSystem s, Terrain t, double[] steerX, double[] steerZ, int span, Report report,
                             double motionScale) {
        AtmosMath.Vec2 v = steering(s, t, steerX, steerZ, report);
        s.vx = v.x();
        s.vz = v.z();
        double seconds = span * SECONDS_PER_TICK;
        double[] p = t.topo.wrap(s.x + s.vx * seconds * motionScale, s.z + s.vz * seconds * motionScale);
        s.x = p[0];
        s.z = p[1];
    }

    /**
     * The speed soft clamp of 2.7: the identity between 6 and 12 m/s, {@code 6 − 2·tanh((6 − v)/2)} below (never under 4)
     * and {@code 12 + 3·tanh((v − 12)/3)} above (never over 15). The direction is the steering's; below
     * {@link #DIRECTION_MEMORY_MPS} it blends toward the previous heading, and with neither it points east.
     */
    static AtmosMath.Vec2 clampSpeed(double x, double z, double prevX, double prevZ) {
        double fx = finite(x), fz = finite(z);
        double v = StrictMath.hypot(fx, fz);
        if (!Double.isFinite(v)) {
            fx = 0;
            fz = 0;
            v = 0;
        }
        // Below 1 m/s the steering's direction is ill-defined (numerical residue of the cancelled own circulation), so
        // it blends continuously toward the previous heading: weight (1 - v) m/s on the previous unit vector, zero at and
        // above 1 m/s, where the direction is exactly the steering's.
        double dx = fx, dz = fz;
        double pv = StrictMath.hypot(finite(prevX), finite(prevZ));
        if (v < DIRECTION_MEMORY_MPS && pv > 1e-9 && Double.isFinite(pv)) {
            double m = DIRECTION_MEMORY_MPS - v;
            dx += m * finite(prevX) / pv;
            dz += m * finite(prevZ) / pv;
        }
        double d = StrictMath.hypot(dx, dz);
        double ux = 1, uz = 0;
        if (d > 1e-12) {
            ux = dx / d;
            uz = dz / d;
        }
        double c = softSpeed(v);
        return new AtmosMath.Vec2(c * ux, c * uz);
    }

    /** The scalar soft clamp of {@link #clampSpeed}. */
    static double softSpeed(double v) {
        double s = Double.isFinite(v) ? Math.max(0, v) : SPEED_KNEE_HIGH;
        if (s < SPEED_KNEE_LOW) {
            double w = SPEED_KNEE_LOW - SPEED_MIN;
            return SPEED_KNEE_LOW - w * StrictMath.tanh((SPEED_KNEE_LOW - s) / w);
        }
        if (s > SPEED_KNEE_HIGH) {
            double w = SPEED_MAX - SPEED_KNEE_HIGH;
            return SPEED_KNEE_HIGH + w * StrictMath.tanh((s - SPEED_KNEE_HIGH) / w);
        }
        return s;
    }

    // ---- envelope -------------------------------------------------------------------------------------------------

    /**
     * Ages a system by one step and updates its latent part (2.7): {@code age += span} (1.5 times over land, centre land
     * fraction above 0.5), {@code dpLatent ← dpLatent·(1 − span/24,000) − 0.002·condKm2} (a high's {@code condKm2} is 0),
     * then {@code |dpLatent| ≤ 20·sin(π·age/life)} so the amplitude is 0 at birth and at death. Returns true when that
     * bound bound.
     *
     * @param land   the land fraction at the centre
     * @param condKm2 condensation inside {@code Rm} this step, mm·km² (lows only)
     */
    static boolean advanceEnvelope(SynopticSystem s, double land, double condKm2, int span) {
        long ageStep = land > LAND_CENTRE ? Math.round(LAND_AGEING * span) : span;
        s.age = s.age + ageStep;
        double decay = Math.max(0, 1 - span / LATENT_TICKS);
        double latent = finite(s.dpLatent) * decay;
        if (s.sign != SynopticSystem.Sign.HIGH) latent -= LATENT_GAIN * Math.max(0, finite(condKm2));
        double bound = latentBound(s.age, s.life);
        boolean bounded = false;
        if (latent > bound) {
            latent = bound;
            bounded = true;
        } else if (latent < -bound) {
            latent = -bound;
            bounded = true;
        }
        s.dpLatent = latent;
        return bounded && bound > 0;
    }

    /** {@code 20·sin(π·age/life)}: the latent part's bound, 0 at birth and from death on. */
    static double latentBound(long age, long life) {
        if (life <= 0 || age <= 0 || age >= life) return 0;
        return AtmosWind.DP_LIMIT_HPA * StrictMath.sin(Math.PI * (double) age / (double) life);
    }

    /** Condensation of the step inside {@code Rm} of a system, mm·km² (cells whose centre lies within {@code Rm}). */
    static double condensationInside(SynopticSystem s, Terrain t, float[] condensation, Report report) {
        if (condensation == null) return 0;
        double rm = s.coreRadius;
        if (!(rm > 0) || !Double.isFinite(rm)) return 0;
        AtmosTopology topo = t.topo;
        AtmosGrid grid = topo.grid();
        double areaKm2 = grid.areaKm2();
        double sum = 0;
        for (int i : AtmosWind.candidates(topo, s.x, s.z, rm)) {
            double[] sep = topo.separation(s.x, s.z, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)));
            if (sep[0] * sep[0] + sep[1] * sep[1] > rm * rm) continue;
            float c = condensation[i];
            if (!Float.isFinite(c)) {
                if (report != null) report.invalid++;
                continue;
            }
            if (c > 0) sum += c * areaKm2;
        }
        return sum;
    }

    // ---- frontal diagnostic ---------------------------------------------------------------------------------------

    /** {@code F = |∇θs|·max(0, −div V_low)}, degrees per block per second (2.7); non-finite parts read as zero. */
    public static double frontal(double gradTs, double divLow) {
        double g = Math.abs(finite(gradTs));
        return g * Math.max(0, -finite(divLow));
    }

    /**
     * The frontal diagnostic of every atmos cell from the column diagnostics of the step ({@code gradTs} is
     * {@code |∇θs|}, {@code divLow} the divergence of {@code V_low}, both written by {@link AtmosColumn#lift}).
     */
    public static void frontal(AtmosColumn.Diagnostics diag, float[] out) {
        int n = Math.min(diag.count, out.length);
        for (int i = 0; i < n; i++) out[i] = (float) frontal(diag.gradTs[i], diag.divLow[i]);
    }

    // ---- helpers --------------------------------------------------------------------------------------------------

    /**
     * Bilinear value of a per-cell field at a block position. Off a BOUNDED map the grid coordinate clamps to the edge
     * cell (the ghost ring of 1.2); a WRAPPED map wraps.
     */
    static double bilinear(double[] f, AtmosTopology topo, double x, double z) {
        return bilinear(i -> f[i], topo, x, z);
    }

    static double bilinear(float[] f, AtmosTopology topo, double x, double z) {
        return bilinear(i -> f[i], topo, x, z);
    }

    private interface Field { double at(int i); }

    private static double bilinear(Field f, AtmosTopology topo, double x, double z) {
        int n = topo.grid().n();
        double gx = topo.gridX(x), gz = topo.gridZ(z);
        if (!topo.wrapped()) {
            gx = AtmosMath.clamp(gx, 0, n - 1);
            gz = AtmosMath.clamp(gz, 0, n - 1);
        }
        double fx = Math.floor(gx), fz = Math.floor(gz);
        double tx = gx - fx, tz = gz - fz;
        int x0 = (int) fx, z0 = (int) fz;
        int x1 = topo.wrapped() ? x0 + 1 : Math.min(n - 1, x0 + 1);
        int z1 = topo.wrapped() ? z0 + 1 : Math.min(n - 1, z0 + 1);
        double v00 = finite(f.at(topo.cellOrMinusOne(x0, z0))), v10 = finite(f.at(topo.cellOrMinusOne(x1, z0)));
        double v01 = finite(f.at(topo.cellOrMinusOne(x0, z1))), v11 = finite(f.at(topo.cellOrMinusOne(x1, z1)));
        return (v00 * (1 - tx) + v10 * tx) * (1 - tz) + (v01 * (1 - tx) + v11 * tx) * tz;
    }

    /** Central differences per block, one-sided at a bounded edge (as {@link AtmosWind}). */
    private static void gradient(double[] field, AtmosTopology topo, double[] outX, double[] outZ) {
        AtmosGrid g = topo.grid();
        double step = g.cellWidth();
        for (int i = 0; i < field.length; i++) {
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

    private static boolean finite(SynopticSystem s) {
        return s != null && Double.isFinite(s.x) && Double.isFinite(s.z) && Double.isFinite(s.coreRadius)
                && Double.isFinite(s.dpPeak) && Double.isFinite(s.dpLatent) && Double.isFinite(s.vx)
                && Double.isFinite(s.vz);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }
}
