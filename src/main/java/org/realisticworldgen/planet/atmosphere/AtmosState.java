package org.realisticworldgen.planet.atmosphere;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The atmosphere's whole prognostic state on the grid, with its storm objects (ATMOSPHERE-DESIGN 1.3 and 1.4, task T7).
 *
 * <p>Grid fields, one float per atmos cell, all of length {@link #count()}: {@code ts} surface air temperature (°C),
 * {@code ta} upper air, {@code q} column vapour (ledger mm), {@code c} low and mid cloud water, {@code h} high cloud,
 * {@code air} marine-air fraction {@code A}, {@code soil} the land bucket {@code W}, {@code sst} sea-surface temperature,
 * {@code deficit} the controller store {@code D} and {@code lnK} the controller log-multiplier. The objects are kept sorted
 * by id. A state is plain mutable data; {@link #copy()} is deep, and {@link #digest()} covers every field in a fixed order,
 * so two states are equal exactly when their digests are.
 *
 * <p>Pure: imports only {@code java.*} and the package. Nothing here throws on a numeric value; {@link #sanitize} replaces
 * non-finite values and counts them.
 */
public final class AtmosState {
    /** Ticks in one step (1.1): step {@code k} covers weather ticks {@code [100k, 100k + 100)}. */
    public static final int STEP_TICKS = 100;

    /** Marine-air decay length over land for the climatological start value, blocks (T7: {@code exp(-dOcean / 6,000)}). */
    static final double AIR_DECAY_BLOCKS = 6_000.0;

    /** Land soil bucket at climatology, ledger mm (2.1; water cells hold none). */
    static final double SOIL_CLIMATOLOGY_MM = 75.0;

    /** Step index of the state. Frame {@code k} is the state at weather tick {@code 100k}. */
    public long step;

    /** Ticks this state's step covers (100 for a normal step, up to 400 in fast catch-up). */
    public int span;

    public final float[] ts, ta, q, c, h, air, soil, sst, deficit, lnK;

    /** Storm objects, each list sorted by id. */
    public final List<ConvectiveCell> cells;
    public final List<SynopticSystem> systems;
    public final List<Perturbation> perturbations;

    /**
     * Severe vortices (SEVERE-VORTICES 1.1 and 1.2, SV-1): tropical cyclones (cap {@link VortexParams#CYCLONE_CAP}) and
     * tornadoes, waterspouts and band tornadoes (cap {@link VortexParams#TORNADO_CAP}), each sorted by id. Empty in phase 2
     * ({@link VortexParams#ENABLED} off); the digest and the frames ignore them while both are empty.
     */
    public final List<TropicalCyclone> cyclones;
    public final List<Tornado> tornadoes;

    /** An empty state over {@code count} atmos cells (a negative count is taken as zero). */
    public AtmosState(long step, int span, int count) {
        int n = Math.max(0, count);
        this.step = step;
        this.span = span;
        this.ts = new float[n];
        this.ta = new float[n];
        this.q = new float[n];
        this.c = new float[n];
        this.h = new float[n];
        this.air = new float[n];
        this.soil = new float[n];
        this.sst = new float[n];
        this.deficit = new float[n];
        this.lnK = new float[n];
        this.cells = new ArrayList<>();
        this.systems = new ArrayList<>();
        this.perturbations = new ArrayList<>();
        this.cyclones = new ArrayList<>();
        this.tornadoes = new ArrayList<>();
    }

    /** Number of atmos cells covered by the grid fields. */
    public int count() {
        return ts.length;
    }

    /**
     * The state at climatology (2.1, T7) for the grid of {@code statics}: surface and upper air, vapour, sea surface and
     * the diurnal surface climate at {@code sunTick}; no cloud, no high cloud, no controller deficit, no storm objects.
     *
     * <p>{@code ts} is {@code Tclim_s} with {@code cloudLow_prev = 0}; {@code ta = Taclim}; {@code q = Qclim}; {@code sst}
     * is {@code SSTclim} everywhere (only water cells use it); {@code soil = 75 · landFrac} (75 on land, 0 on water);
     * {@code air = waterFrac + (1 − waterFrac) exp(−dOcean / 6,000)}; {@code lnK = AtmosCalibration.lnK0(...)}, which is 0
     * until T29. The step is {@code floorDiv(weatherTick, 100)} and the span 100.
     *
     * <p>{@code clim} is the wind cache laid over the same grid. The wind is not state (it is diagnosed each step), so the
     * cache is only checked for size. Refuses a cache over another grid with an {@link IllegalArgumentException}.
     */
    public static AtmosState climatology(AtmosStatics statics, AtmosClimatology.VclimCache clim, long weatherTick,
                                         long sunTick) {
        return climatology(statics, clim, weatherTick, sunTick, weatherTick);
    }

    static AtmosState climatology(AtmosStatics statics, AtmosClimatology.VclimCache clim, long weatherTick,
                                  long sunTick, long seasonTick) {
        Objects.requireNonNull(statics, "statics");
        Objects.requireNonNull(clim, "clim");
        int n = statics.count();
        if (clim.count() != n) throw new IllegalArgumentException("wind cache is laid over another grid");
        AtmosState s = new AtmosState(Math.floorDiv(weatherTick, (long) STEP_TICKS), STEP_TICKS, n);
        for (int i = 0; i < n; i++) {
            double land = AtmosMath.clamp(statics.landFrac(i), 0.0, 1.0);
            double water = AtmosMath.clamp(statics.waterFrac(i), 0.0, 1.0);
            double tModel = statics.tModel(i);
            double moisture = statics.moisture(i);
            double dOcean = Math.max(0.0, finiteOr(statics.dOcean(i), 0.0));
            double tDay = AtmosClimatology.tDay(tModel, statics.latC(i), seasonTick);
            double tclimS = AtmosClimatology.tclimS(tDay, land, 0.0, sunTick);
            s.ts[i] = (float) tclimS;
            s.ta[i] = (float) AtmosClimatology.taClim(tDay);
            s.q[i] = (float) AtmosClimatology.qClim(moisture, tclimS);
            s.c[i] = 0f;
            s.h[i] = 0f;
            s.air[i] = (float) (water + (1.0 - water) * StrictMath.exp(-dOcean / AIR_DECAY_BLOCKS));
            s.soil[i] = (float) (SOIL_CLIMATOLOGY_MM * land);
            s.sst[i] = (float) AtmosClimatology.sstClim(tDay);
            s.deficit[i] = 0f;
            s.lnK[i] = (float) AtmosCalibration.lnK0(moisture, tModel, dOcean, statics.hMeanY(i),
                    Math.abs(statics.latC(i)));
        }
        return s;
    }

    /** A deep copy: every array and every object is duplicated. */
    public AtmosState copy() {
        AtmosState s = new AtmosState(step, span, count());
        float[][] src = fields(), dst = s.fields();
        for (int k = 0; k < src.length; k++) System.arraycopy(src[k], 0, dst[k], 0, src[k].length);
        for (ConvectiveCell c : cells) s.cells.add(c.copy());
        for (SynopticSystem sys : systems) s.systems.add(sys.copy());
        for (Perturbation p : perturbations) s.perturbations.add(p.copy());
        for (TropicalCyclone c : cyclones) s.cyclones.add(c.copy());
        for (Tornado t : tornadoes) s.tornadoes.add(t.copy());
        return s;
    }

    /** Sorts the object lists by id (stable). The stepper calls this after it adds or removes objects. */
    public void sortById() {
        cells.sort(Comparator.comparingLong(c -> c.id));
        systems.sort(Comparator.comparingLong(s -> s.id));
        perturbations.sort(Comparator.comparingLong(p -> p.id));
        cyclones.sort(Comparator.comparingLong(c -> c.id));
        tornadoes.sort(Comparator.comparingLong(t -> t.id));
    }

    /**
     * SHA-256 over every field in a fixed order: {@code step}, {@code span}, the ten grid arrays (each preceded by its
     * length; floats by {@link Float#floatToRawIntBits}), then the three object lists (each preceded by its size; every
     * object field in declaration order, doubles by {@link Double#doubleToRawLongBits}, enums by ordinal, a null enum
     * as -1). A change of one ulp in any float or object field changes the digest. The cyclone and tornado lists (SV-1)
     * are written after those, but ONLY when at least one is non-empty, so a state with no vortex has the digest it had
     * before the lists existed.
     */
    public byte[] digest() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            DataOutputStream out = new DataOutputStream(
                    new BufferedOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), md), 1 << 16));
            out.writeLong(step);
            out.writeInt(span);
            for (float[] a : fields()) {
                out.writeInt(a.length);
                for (float v : a) out.writeInt(Float.floatToRawIntBits(v));
            }
            out.writeInt(cells.size());
            for (ConvectiveCell c : cells) writeCell(out, c);
            out.writeInt(systems.size());
            for (SynopticSystem s : systems) writeSystem(out, s);
            out.writeInt(perturbations.size());
            for (Perturbation p : perturbations) writePerturbation(out, p);
            if (!cyclones.isEmpty() || !tornadoes.isEmpty()) {
                out.writeInt(cyclones.size());
                for (TropicalCyclone c : cyclones) writeCyclone(out, c);
                out.writeInt(tornadoes.size());
                for (Tornado t : tornadoes) writeTornado(out, t);
            }
            out.flush();
            return md.digest();
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 digest of the atmosphere state failed", e);
        }
    }

    /**
     * Replaces every non-finite grid value by the climatology's value at the same cell (a non-finite climatology value
     * becomes 0) and drops every storm object with a non-finite number or a null entry. Returns how many values and
     * objects were replaced or dropped. Refuses a climatology over another grid with an {@link IllegalArgumentException}.
     */
    public static int sanitize(AtmosState state, AtmosState climatology) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(climatology, "climatology");
        if (climatology.count() != state.count()) throw new IllegalArgumentException("climatology is for another grid");
        int replaced = 0;
        float[][] mine = state.fields(), clim = climatology.fields();
        for (int k = 0; k < mine.length; k++) {
            for (int i = 0; i < mine[k].length; i++) {
                if (!Float.isFinite(mine[k][i])) {
                    mine[k][i] = Float.isFinite(clim[k][i]) ? clim[k][i] : 0f;
                    replaced++;
                }
            }
        }
        replaced += dropNonFinite(state.cells, c -> c != null && finite(c));
        replaced += dropNonFinite(state.systems, s -> s != null && finite(s));
        replaced += dropNonFinite(state.perturbations, p -> p != null && finite(p));
        replaced += dropNonFinite(state.cyclones, c -> c != null && finite(c));
        replaced += dropNonFinite(state.tornadoes, t -> t != null && finite(t));
        return replaced;
    }

    // ---- internals ----

    /** The ten grid arrays in digest order. */
    private float[][] fields() {
        return new float[][] {ts, ta, q, c, h, air, soil, sst, deficit, lnK};
    }

    private static <T> int dropNonFinite(List<T> list, Predicate<T> ok) {
        int dropped = 0;
        for (Iterator<T> it = list.iterator(); it.hasNext(); ) {
            if (!ok.test(it.next())) {
                it.remove();
                dropped++;
            }
        }
        return dropped;
    }

    private static boolean finite(ConvectiveCell c) {
        return Double.isFinite(c.x) && Double.isFinite(c.z) && Double.isFinite(c.vx) && Double.isFinite(c.vz)
                && Double.isFinite(c.r) && Double.isFinite(c.rTarget) && Double.isFinite(c.w)
                && Double.isFinite(c.water) && Double.isFinite(c.peakWater) && Double.isFinite(c.ro)
                && Double.isFinite(c.ringStrength) && Double.isFinite(c.cpool) && Double.isFinite(c.flashPerMin)
                && Double.isFinite(c.hailMm) && Double.isFinite(c.lobePhase) && Double.isFinite(c.baseY)
                && Double.isFinite(c.topY) && Double.isFinite(c.elY);
    }

    private static boolean finite(SynopticSystem s) {
        return Double.isFinite(s.x) && Double.isFinite(s.z) && Double.isFinite(s.vx) && Double.isFinite(s.vz)
                && Double.isFinite(s.coreRadius) && Double.isFinite(s.dpPeak) && Double.isFinite(s.dpLatent);
    }

    static boolean finite(TropicalCyclone c) {
        if (!(Double.isFinite(c.x) && Double.isFinite(c.z) && Double.isFinite(c.vx) && Double.isFinite(c.vz)
                && Double.isFinite(c.vmax) && Double.isFinite(c.rmw) && Double.isFinite(c.b) && Double.isFinite(c.water)
                && Double.isFinite(c.sizeFactor) && Double.isFinite(c.bandPhase) && Double.isFinite(c.phi))) return false;
        for (double[] p : c.track) if (p == null || p.length != 2 || !Double.isFinite(p[0]) || !Double.isFinite(p[1])) return false;
        return true;
    }

    static boolean finite(Tornado t) {
        return Double.isFinite(t.x) && Double.isFinite(t.z) && Double.isFinite(t.vx) && Double.isFinite(t.vz)
                && Double.isFinite(t.vPeak) && Double.isFinite(t.v) && Double.isFinite(t.rc) && Double.isFinite(t.baseY)
                && Double.isFinite(t.funnelReach);
    }

    private static boolean finite(Perturbation p) {
        if (!(Double.isFinite(p.x) && Double.isFinite(p.z) && Double.isFinite(p.radius)
                && Double.isFinite(p.intensity))) return false;
        for (double v : p.parameters) if (!Double.isFinite(v)) return false;
        return true;
    }

    private static double finiteOr(double x, double fallback) {
        return Double.isFinite(x) ? x : fallback;
    }

    private static void writeCell(DataOutputStream out, ConvectiveCell c) throws IOException {
        out.writeLong(c.id);
        out.writeLong(c.parentId);
        out.writeInt(c.generation);
        out.writeInt(c.kind == null ? -1 : c.kind.ordinal());
        out.writeInt(c.stage == null ? -1 : c.stage.ordinal());
        writeDoubles(out, c.x, c.z, c.vx, c.vz, c.r, c.rTarget, c.w, c.water, c.peakWater);
        out.writeLong(c.age);
        out.writeLong(c.life);
        writeDoubles(out, c.ro, c.ringStrength, c.cpool, c.flashPerMin, c.hailMm, c.lobePhase, c.baseY, c.topY, c.elY);
        out.writeLong(c.birthStep);
        out.writeInt((c.hasSplit ? 1 : 0) | (c.leftMover ? 2 : 0) | (c.tornadoBits << 2));
    }

    private static void writeSystem(DataOutputStream out, SynopticSystem s) throws IOException {
        out.writeLong(s.id);
        out.writeInt(s.sign == null ? -1 : s.sign.ordinal());
        writeDoubles(out, s.x, s.z, s.vx, s.vz, s.coreRadius, s.dpPeak, s.dpLatent);
        out.writeLong(s.age);
        out.writeLong(s.life);
    }

    /** The cyclone's fields in a fixed order (the digest and the save codec share it). */
    static void writeCyclone(DataOutputStream out, TropicalCyclone c) throws IOException {
        out.writeLong(c.id);
        out.writeLong(c.parentId);
        out.writeInt(c.stage == null ? -1 : c.stage.ordinal());
        writeDoubles(out, c.x, c.z, c.vx, c.vz, c.vmax, c.rmw, c.b, c.water, c.sizeFactor, c.bandPhase, c.phi);
        out.writeLong(c.age);
        out.writeLong(c.landTicks);
        out.writeInt(c.arms);
        out.writeInt((c.commanded ? 1 : 0) | (c.overWater ? 2 : 0) | (c.anticyclonic ? 4 : 0));
        out.writeInt(c.track.size());
        for (double[] p : c.track) writeDoubles(out, p[0], p[1]);
    }

    /** The tornado's fields in a fixed order (the digest and the save codec share it). */
    static void writeTornado(DataOutputStream out, Tornado t) throws IOException {
        out.writeLong(t.id);
        out.writeLong(t.parentId);
        out.writeInt(t.kind == null ? -1 : t.kind.ordinal());
        out.writeInt(t.stage == null ? -1 : t.stage.ordinal());
        writeDoubles(out, t.x, t.z, t.vx, t.vz, t.vPeak, t.v, t.rc, t.baseY, t.funnelReach);
        out.writeLong(t.age);
        out.writeLong(t.life);
        out.writeLong(t.birthTick);
        out.writeInt(t.sense);
        out.writeInt((t.touchdown ? 1 : 0) | (t.overWater ? 2 : 0) | (t.commanded ? 4 : 0));
    }

    private static void writePerturbation(DataOutputStream out, Perturbation p) throws IOException {
        out.writeLong(p.id);
        out.writeInt(p.kind == null ? -1 : p.kind.ordinal());
        writeDoubles(out, p.x, p.z, p.radius, p.intensity);
        out.writeLong(p.applyStep);
        out.writeLong(p.endStep);
        out.writeInt(p.parameters.length);
        for (double v : p.parameters) out.writeLong(Double.doubleToRawLongBits(v));
    }

    private static void writeDoubles(DataOutputStream out, double... values) throws IOException {
        for (double v : values) out.writeLong(Double.doubleToRawLongBits(v));
    }
}
