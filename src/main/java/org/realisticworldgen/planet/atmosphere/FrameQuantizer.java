package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import org.realisticworldgen.planet.PlanetConfig;

/**
 * Builds a {@link WeatherFrame} from one step's state and diagnostics, and decodes the wire scales (ATMOSPHERE-DESIGN
 * 4.1 and 4.3, task T21).
 *
 * <p>Every field has one scale, stated beside its encoder. A value outside the wire range is clamped to the range and
 * counted in {@link Tally#clamped}; a NaN or infinite input is replaced by the neutral value and counted too. Nothing
 * throws on a numeric value. Rounding is to the nearest step, so a value inside the range round-trips within half a step.
 * The upper-air hint in the flags is an exception. It can use either enclosing step to preserve precipitation
 * phase across neighbouring columns. Zero marks an unknown temperature.
 *
 * <p>Log fields (cloud water, precipitation, core rate) are {@code round(32 · log2(1 + x / x0))} clamped to 0 to 255, so one
 * byte covers {@code x0} up to {@code x0 · 250}. The scale {@code x0} per field:
 * <ul>
 *   <li>cloud water {@code c} (ledger mm): {@link #WATER_X0} = 0.1 mm, so up to 25 mm;</li>
 *   <li>precipitation and the core rate (ledger mm per tick): {@link #RATE_X0} = 0.004 mm/tick, so up to 1.0 mm/tick
 *       (a mature core is 0.05 mm/tick, a strong one 0.3).</li>
 * </ul>
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}, and uses {@link StrictMath} for the
 * logarithm and the power.
 */
public final class FrameQuantizer {
    private FrameQuantizer() {}

    /** Steps per log octave of the log-scaled bytes (4.3). */
    public static final double LOG_SCALE = 32.0;

    /** Cloud-water scale of the log byte, ledger mm (see the class note). */
    public static final double WATER_X0 = 0.1;

    /** Precipitation and core-rate scale of the log byte, ledger mm per tick (see the class note). */
    public static final double RATE_X0 = 0.004;

    /** Covers and rain fraction, rh, 1/255 steps (in [0, 1]). */
    public static final double COVER_STEP = 1.0 / 255.0;

    /** Wind components, m/s per step (int8: about ±46 m/s). */
    public static final double WIND_STEP = 0.36;

    /**
     * The wire step of 4.3 for an absolute surface air temperature, °C (int8: −64 to 63.5 °C). The frame no longer carries
     * Ts this way (T29s2, see {@link #TSURF_DEV_STEP}); the constant stays as the scale of that range.
     */
    public static final double TSURF_STEP = 0.5;

    public static final double TSURF_DEV_STEP = 0.25;

    /** Convective available potential energy, J/kg per step (u8: 0 to 5,100 J/kg). */
    public static final double CAPE_STEP = 20.0;

    /** Pressure anomaly, hPa per step (int8: about ±32 hPa). */
    public static final double PPRIME_STEP = 0.25;

    /** Lifting condensation level, blocks per step above {@code h̄} (u8: 0 to 510 blocks). */
    public static final double LCL_STEP = 2.0;

    /** Equilibrium level, blocks per step above {@code h̄} (u8: 0 to 1,020 blocks). */
    public static final double EL_STEP = 4.0;

    /** Day-mean temperature, °C per step (int8: −64 to 63.5 °C). */
    public static final double TDAY_STEP = 0.5;

    /** Cell velocity, m/s per step (int8: about ±25 m/s). */
    public static final double CELL_VELOCITY_STEP = 0.2;

    /** Updraft, m/s per step (u8: 0 to 38 m/s). */
    public static final double UPDRAFT_STEP = 0.15;

    /** Lightning rate, flashes per minute per step (u8: 0 to 31.9). */
    public static final double FLASH_STEP = 0.125;

    /** Gust-ring strength, m/s per step (u8: 0 to 25.5 m/s). */
    public static final double RING_STEP = 0.1;

    /** Hail diameter, mm per step (u8: 0 to 127.5 mm). */
    public static final double HAIL_STEP = 0.5;

    /** Cloud base, blocks per 1/8 above Y −64 (u16). */
    public static final double BASE_STEP = 0.125;

    /** Tower top and equilibrium level, 4 blocks per step above the decoded base (u8, 0 to 1,020 blocks). */
    public static final double TOP_STEP = 4.0;

    /** System velocity, m/s per step (int8: about ±32 m/s). */
    public static final double SYSTEM_VELOCITY_STEP = 0.25;

    /** System pressure anomaly and its latent part, hPa per step (int8: about ±16 hPa). */
    public static final double SYSTEM_DP_STEP = 0.125;

    /** System age and lifetime, ticks per step (u16: up to 262,140 ticks). */
    public static final double SYSTEM_TICK_STEP = 4.0;

    /** One full turn, for the shape phase. */
    private static final double TWO_PI = 2 * StrictMath.PI;

    /** Counts the values a build (or a record encoder) clamped or replaced. Not thread-safe; one per build. */
    public static final class Tally {
        /** Values clamped to a wire range, or replaced because they were not finite. */
        public int clamped;
        /** The weather-motion scale ({@link AtmosMotion}): velocities are published times it (1 for a pure run). */
        public double motion = AtmosMotion.UNSCALED;
    }

    /**
     * Quantises the state and diagnostics of one step into a frame.
     *
     * @param state      the step's state; its objects are sorted by id here
     * @param diag       the step's diagnostics over the same grid
     * @param grid       the grid both were built on (its topology and cell width go into the frame)
     * @param sourceId   the identity of the run that produced the step
     * @param seasonPhase the season phase of the frame, in [0, 1)
     * @param sunFrac    the sun's fraction of the day at the frame's tick
     * @param health     the scheduler's health code (0 healthy)
     * @throws IllegalArgumentException when the state or the diagnostics are laid over another grid (a programming error;
     *                                  every numeric value is clamped and counted instead)
     */
    public static WeatherFrame build(AtmosState state, AtmosDiagnostics diag, AtmosGrid grid, long sourceId,
                                     float seasonPhase, float sunFrac, int health) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(diag, "diag");
        Objects.requireNonNull(grid, "grid");
        int n = grid.count();
        if (state.count() != n || diag.count != n) {
            throw new IllegalArgumentException("state or diagnostics are laid over another grid");
        }
        Tally t = new Tally();
        t.motion = AtmosMotion.clamp(diag.motionScale);
        byte[] g = new byte[n * WeatherFrame.CELL_BYTES];
        for (int i = 0; i < n; i++) encodeCell(state, diag, i, g, t);
        preservePhase(state, grid, g);

        ConvectiveCell[] cs = state.cells.toArray(new ConvectiveCell[0]);
        Arrays.sort(cs, Comparator.comparingLong(c -> c.id));
        CellRec[] cells = new CellRec[cs.length];
        for (int k = 0; k < cs.length; k++) cells[k] = cellRecord(cs[k], diag.coreRate(cs[k].id), t);

        SynopticSystem[] ss = state.systems.toArray(new SynopticSystem[0]);
        Arrays.sort(ss, Comparator.comparingLong(s -> s.id));
        SysRec[] systems = new SysRec[ss.length];
        for (int k = 0; k < ss.length; k++) systems[k] = systemRecord(ss[k], t);

        int count = state.cyclones.size() + state.tornadoes.size();
        double[] physicalXZ = count == 0 ? null : new double[2 * count];
        VortexRec[] vortices = vortexRecords(state, t, physicalXZ);

        return new WeatherFrame(state.step, state.step * AtmosState.STEP_TICKS, sourceId, 0, 0, grid.n(),
                grid.faces() * grid.n(), grid.n(), grid.faces() * grid.n(), grid.cellWidth(), grid.topology(), health,
                seasonPhase, sunFrac, g, cells, systems, vortices, t.clamped, t.motion, physicalXZ);
    }

    /** Writes the 19 bytes of grid cell {@code i} into {@code g} at {@code i · 19} (layout of 4.3, revision 2). */
    private static void encodeCell(AtmosState s, AtmosDiagnostics d, int i, byte[] g, Tally t) {
        int o = i * WeatherFrame.CELL_BYTES;
        g[o] = (byte) cover(d.cloudLow[i], t);
        g[o + 1] = (byte) cover(d.cloudHigh[i], t);
        g[o + 2] = (byte) logCode(d.dryAir == null ? s.c[i] : s.c[i] * (1.0 - d.dryAir[i]), WATER_X0, t);
        g[o + 3] = (byte) logCode(d.precip[i], RATE_X0, t);
        g[o + 4] = (byte) cover(d.rainFrac[i], t);
        g[o + 5] = (byte) flags(d, i, t);
        if (!d.freezing[i] && AtmosColumn.sleet(s.ta[i], s.ts[i]))
            g[o + 5] |= 1 << WeatherFrame.FLAG_SLEET;
        g[o + 6] = (byte) scaled(d.windX[i], WIND_STEP, -128, 127, t);
        g[o + 7] = (byte) scaled(d.windZ[i], WIND_STEP, -128, 127, t);
        int dayCode = scaled(d.tDay[i], TDAY_STEP, -128, 127, t);
        if (Float.isFinite(d.tDay[i])) g[o + 5] |= (byte) (upperCode(s.ta[i], dayCode) << 5);
        g[o + 8] = (byte) tsCode(s.ts[i], dayCode, t);
        g[o + 9] = (byte) cover(d.rh[i], t);
        g[o + 10] = (byte) scaled(d.cape[i], CAPE_STEP, 0, 255, t);
        g[o + 11] = (byte) scaled(d.pPrime[i], PPRIME_STEP, -128, 127, t);
        int h = scaled(d.hMeanY[i], 1.0, -32_768, 32_767, t);
        g[o + 12] = (byte) (h >> 8);
        g[o + 13] = (byte) h;
        g[o + 14] = (byte) scaled(d.lcl[i], LCL_STEP, 0, 255, t);
        g[o + 15] = (byte) scaled(d.el[i], EL_STEP, 0, 255, t);
        g[o + 16] = (byte) cover(d.cloudMid[i], t);
        AtmosMicrophysics.LowType type = d.lowType[i];
        g[o + 17] = (byte) scaled(type == null ? 0 : type.ordinal(), 1.0, 0, 4, t);
        g[o + 18] = (byte) dayCode;
    }

    /**
     * The surface-temperature byte (T29s2): the deviation of {@code ts} from the decoded day mean {@code dayCode · 0.5}, in
     * {@link #TSURF_DEV_STEP} steps, clamped to int8 and counted. A NaN gives the day mean itself (code 0), counted.
     */
    public static int tsCode(double ts, int dayCode, Tally t) {
        return scaled(ts - dayCode * TDAY_STEP, TSURF_DEV_STEP, -128, 127, t);
    }

    /** The surface temperature of a Ts byte and its cell's day-mean byte (both signed): {@code day · 0.5 + ts · 0.25}. */
    public static double tsValue(int tsCode, int dayCode) {
        return dayCode * TDAY_STEP + tsCode * TSURF_DEV_STEP;
    }

    // Bits 5..7 in the existing flag byte. Zero is an older frame or missing Ta.
    // Seven bins relative to the decoded day, centred on the typical 17 C drop
    // between layers. End bins also cover unusually warm and cold upper air.
    private static final double UPPER_STEP = 2.5;
    private static final double MELT = -12;

    static int upperCode(double ta, int dayCode) {
        if (!Double.isFinite(ta)) return 0;
        return 4 + Math.clamp(Math.round((ta - dayCode * TDAY_STEP + 17) / UPPER_STEP), -3, 3);
    }

    static double upperValue(int flags, int dayCode) {
        int code = (flags & 0xff) >>> 5;
        return code == 0 ? Double.NaN : dayCode * TDAY_STEP - 17 + (code - 4) * UPPER_STEP;
    }

    // The reader blends four donors before it tests for a melt layer. Rounding
    // each to the nearest temperature can move the whole -12 C contour. Choose
    // between the two enclosing wire values instead. The scale, zero sentinel
    // and interpretation of every old packet stay unchanged.
    private static void preservePhase(AtmosState state, AtmosGrid grid, byte[] g) {
        int n = grid.n();
        boolean wrap = grid.topology() == PlanetConfig.Topology.WRAPPED;
        for (int i = 0; i < grid.count(); i++) {
            int o = i * WeatherFrame.CELL_BYTES;
            int flags = g[o + 5] & 255, code = flags >>> 5;
            if (code == 0) continue;
            double ta = state.ta[i], ts = state.ts[i];
            double rounded = upperValue(flags, g[o + 18]);
            int side = ta < rounded ? -1 : 1;
            if (ta == rounded || code + side < 1 || code + side > 7) continue;
            double other = rounded + side * UPPER_STEP;
            // If both choices melt, a cold surface can still distinguish
            // pellets from freezing rain. Use the ledger's exact threshold.
            if (ts < 0 && rounded > MELT && other > MELT
                    && AtmosColumn.sleet(rounded, ts) != AtmosColumn.sleet(other, ts)) {
                if (AtmosColumn.sleet(ta, ts) == AtmosColumn.sleet(other, ts)) g[o + 5] = (byte) (flags + side * 32);
                continue;
            }
            if (Math.abs(ta - MELT) > 4) continue;
            // One deterministic pass. Each choice sees the current codes of
            // its neighbours and must improve the combined score on both sides.
            double gain = 0;
            boolean mixed = false;
            for (int dx = -1; n > 1 && dx <= 1; dx += 2) {
                int x = grid.x(i) + dx;
                if (!wrap && (x < 0 || x >= n)) continue;
                int adjacentX = grid.index(grid.face(i), Math.floorMod(x, n), grid.z(i));
                for (int dz = -1; dz <= 1; dz += 2) {
                    int z = grid.z(i) + dz;
                    if (!wrap && (z < 0 || z >= n)) continue;
                    int adjacentZ = grid.index(grid.face(i), grid.x(i), Math.floorMod(z, n));
                    int diagonal = adjacentX + (adjacentZ - i);
                    double delta = patchGain(state.ta, g, i, adjacentX, adjacentZ, diagonal, rounded, other);
                    if (Double.isNaN(delta)) continue;
                    gain += delta;
                    mixed |= (state.ta[adjacentX] > MELT) != (ta > MELT)
                            || (state.ta[adjacentZ] > MELT) != (ta > MELT)
                            || (state.ta[diagonal] > MELT) != (ta > MELT);
                }
            }
            // A uniform air mass must stay on its own side of the threshold.
            boolean change = mixed ? gain > 1e-6 : (rounded > MELT) != (ta > MELT);
            if (change) g[o + 5] = (byte) (flags + side * 32);
        }
    }

    private static double upperAt(byte[] g, int i) {
        int o = i * WeatherFrame.CELL_BYTES;
        return upperValue(g[o + 5], g[o + 18]);
    }

    // Four quarter-points in the square shared by these donors, independent
    // of terrain resolution. Never infer a temperature for a missing corner.
    private static double patchGain(float[] ta, byte[] g, int a, int b, int c, int d,
                                    double rounded, double other) {
        double qb = upperAt(g, b), qc = upperAt(g, c), qd = upperAt(g, d);
        if (Double.isNaN(qb + qc + qd)) return Double.NaN;
        double gain = 0;
        for (double x = .25; x < 1; x += .5) {
            for (double z = .25; z < 1; z += .5) {
                double wa = (1 - x) * (1 - z), wb = x * (1 - z), wc = (1 - x) * z, wd = x * z;
                double target = wa * ta[a] + wb * ta[b] + wc * ta[c] + wd * ta[d];
                double now = wa * rounded + wb * qb + wc * qc + wd * qd;
                gain += phaseError(target, now) - phaseError(target, now + wa * (other - rounded));
            }
        }
        return gain;
    }

    private static double phaseError(double ta, double value) {
        // Preserve the side of the melt boundary and the fraction across the
        // sampler's 2.5 C transition. A small distance cost limits drift away from it.
        double difference = Math.clamp((ta - MELT) / UPPER_STEP, -.5, .5)
                - Math.clamp((value - MELT) / UPPER_STEP, -.5, .5);
        return difference * difference + ((ta > MELT) != (value > MELT) ? .25 : 0) + .02 * Math.abs(ta - value);
    }

    /** Bits 0..3. The caller adds sleet in bit 4 and the upper-air code in bits 5..7. */
    private static int flags(AtmosDiagnostics d, int i, Tally t) {
        int f = 0;
        if (d.freezing[i]) f |= 1 << WeatherFrame.FLAG_FREEZING;
        if (d.fog[i]) f |= 1 << WeatherFrame.FLAG_FOG;
        if (d.ringCooling[i]) f |= 1 << WeatherFrame.FLAG_RING_COOLING;
        double share = d.drizzleShare[i];
        if (Double.isNaN(share)) {
            t.clamped++;
        } else if (share >= 0.5) {
            f |= 1 << WeatherFrame.FLAG_DRIZZLE;
        }
        return f;
    }

    /**
     * One convective cell as a 32-byte record. {@code coreRate} is the core's rate in mm per tick (log byte). The cold-pool
     * share is {@code clamp(cpool / 6, 0, 1)} (2.8 item 11). The top and the equilibrium level are measured above the
     * decoded base; one that lies more than one base step ({@link #BASE_STEP}) below it counts as a clamp.
     */
    public static CellRec cellRecord(ConvectiveCell c, double coreRate, Tally t) {
        int baseQ = scaled(c.baseY + 64.0, BASE_STEP, 0, 65_535, t);
        double base = baseQ / 8.0 - 64.0;
        // Measured from the decoded base. A top within one base step below it is the base's own rounding, not a clamp.
        double top = c.topY - base;
        if (top < -BASE_STEP) {
            t.clamped++;
        }
        top = Math.max(0, top);
        double el = c.elY - base;
        if (el < -BASE_STEP) {
            t.clamped++;
        }
        el = Math.max(0, el);
        double age = c.life > 0 ? (double) c.age / (double) c.life : 0.0;
        double cool = saturate(c.cpool / 6.0, 0.0, 1.0, t);
        int lobe = lobeCode(c.lobePhase, t);
        int kindStage = (c.kind == null ? 0 : c.kind.ordinal()) | ((c.stage == null ? 0 : c.stage.ordinal()) << 3);
        return new CellRec((int) c.id, finite(c.x, t), finite(c.z, t),
                scaled(c.vx * t.motion, CELL_VELOCITY_STEP, -128, 127, t), scaled(c.vz * t.motion, CELL_VELOCITY_STEP, -128, 127, t),
                scaled(c.r, 1.0, 0, 65_535, t), kindStage, cover(age, t),
                scaled(c.w, UPDRAFT_STEP, 0, 255, t), logCode(coreRate, RATE_X0, t),
                scaled(c.flashPerMin, FLASH_STEP, 0, 255, t), scaled(c.ro, 1.0, 0, 65_535, t),
                scaled(c.ringStrength, RING_STEP, 0, 255, t), cover(cool, t),
                scaled(c.hailMm, HAIL_STEP, 0, 255, t), scaled(c.generation, 1.0, 0, 7, t), lobe,
                baseQ, scaled(top, TOP_STEP, 0, 255, t), scaled(el, TOP_STEP, 0, 255, t));
    }

    /** One synoptic system as a 24-byte record (layout in {@link SysRec}). */
    public static SysRec systemRecord(SynopticSystem s, Tally t) {
        return new SysRec((int) s.id, finite(s.x, t), finite(s.z, t),
                scaled(s.vx * t.motion, SYSTEM_VELOCITY_STEP, -128, 127, t), scaled(s.vz * t.motion, SYSTEM_VELOCITY_STEP, -128, 127, t),
                scaled(s.coreRadius, 1.0, 0, 65_535, t), scaled(s.dpPeak, SYSTEM_DP_STEP, -128, 127, t),
                scaled(s.dpLatent, SYSTEM_DP_STEP, -128, 127, t),
                s.sign == SynopticSystem.Sign.HIGH ? 1 : 0, 0,
                scaled(s.age, SYSTEM_TICK_STEP, 0, 65_535, t), scaled(s.life, SYSTEM_TICK_STEP, 0, 65_535, t));
    }

    /**
     * Every cyclone and tornado of the state as 32-byte records (SV-1), sorted by {@code idLow} (then kind). Empty, and
     * allocating nothing but the empty array, when the state holds no vortex, so a frame with no vortex is as phase 1's.
     */
    static VortexRec[] vortexRecords(AtmosState state, Tally t) {
        return vortexRecords(state, t, null);
    }

    // Sort the original components with the wire record. In particular, list order and the low
    // 32 bits of the id alone cannot distinguish a tornado from a cyclone with the same idLow.
    private record MovingVortex(VortexRec record, double vx, double vz) {}

    private static VortexRec[] vortexRecords(AtmosState state, Tally t, double[] physicalXZ) {
        int n = state.cyclones.size() + state.tornadoes.size();
        if (n == 0) return WeatherFrame.NO_VORTICES;
        MovingVortex[] moving = new MovingVortex[n];
        int i = 0;
        for (TropicalCyclone c : state.cyclones) moving[i++] = new MovingVortex(cycloneRecord(c, t), c.vx, c.vz);
        for (Tornado k : state.tornadoes) moving[i++] = new MovingVortex(tornadoRecord(k, t), k.vx, k.vz);
        Arrays.sort(moving, Comparator.comparingInt((MovingVortex v) -> v.record.idLow())
                .thenComparingInt(v -> v.record.kind()));
        VortexRec[] out = new VortexRec[n];
        for (int j = 0; j < n; j++) {
            MovingVortex v = moving[j];
            out[j] = v.record;
            if (physicalXZ != null) {
                // The wire encoder has already counted invalid inputs. Keep the published view finite.
                physicalXZ[2 * j] = Float.isFinite((float) (v.vx * t.motion)) ? v.vx : 0;
                physicalXZ[2 * j + 1] = Float.isFinite((float) (v.vz * t.motion)) ? v.vz : 0;
            }
        }
        return out;
    }

    /** One tropical cyclone as a 32-byte record (layout in {@link VortexRec}); the band phase is the integrated one. */
    public static VortexRec cycloneRecord(TropicalCyclone c, Tally t) {
        int flags = (c.anticyclonic ? VortexRec.FLAG_ANTICYCLONIC : 0) | (c.commanded ? VortexRec.FLAG_COMMANDED : 0)
                | (c.overWater ? VortexRec.FLAG_OVER_WATER : 0);
        return new VortexRec((int) c.id, VortexRec.KIND_CYCLONE, c.stage == null ? 0 : c.stage.ordinal(),
                finite(c.x, t), finite(c.z, t),
                scaled(c.vx * t.motion, VortexRec.VELOCITY_STEP, -128, 127, t), scaled(c.vz * t.motion, VortexRec.VELOCITY_STEP, -128, 127, t),
                scaled(c.vmax, VortexRec.VMAX_STEP, 0, 255, t), scaled(c.rmw, 1.0, 0, 65_535, t),
                scaled(HollandProfile.r17(c.vmax, c.rmw, c.b), VortexRec.OUTER_STEP, 0, 65_535, t),
                scaled(HollandProfile.coreDeficit(c.vmax, c.b), VortexRec.DP_STEP, 0, 255, t),
                scaled(c.b, VortexRec.SHAPE_STEP, 0, 255, t),
                scaled(c.age, VortexRec.TICK_STEP, 0, 65_535, t),
                (int) (VortexParams.CYCLONE_AGE_GUARD_TICKS / VortexRec.TICK_STEP), 0,
                scaled(HollandProfile.eyeRadius(c.vmax, c.rmw), VortexRec.EYE_STEP, 0, 255, t),
                VortexPhase.phaseQ(c.phi), flags);
    }

    /** One tornado, waterspout or band tornado as a 32-byte record; its wind is the current one, its size the core radius at 1/16 block. */
    public static VortexRec tornadoRecord(Tornado k, Tally t) {
        int flags = (k.sense < 0 ? VortexRec.FLAG_ANTICYCLONIC : 0) | (k.commanded ? VortexRec.FLAG_COMMANDED : 0)
                | (k.overWater ? VortexRec.FLAG_OVER_WATER : 0) | (k.touchdown ? VortexRec.FLAG_TOUCHDOWN : 0);
        int kind = 1 + (k.kind == null ? 0 : k.kind.ordinal());
        return new VortexRec((int) k.id, kind, k.stage == null ? 0 : k.stage.ordinal(), finite(k.x, t), finite(k.z, t),
                scaled(k.vx * t.motion, VortexRec.VELOCITY_STEP, -128, 127, t), scaled(k.vz * t.motion, VortexRec.VELOCITY_STEP, -128, 127, t),
                scaled(k.v, VortexRec.VMAX_STEP, 0, 255, t), scaled(k.rc, VortexRec.TORNADO_SIZE_STEP, 0, 65_535, t), 0,
                scaled(RankineProfile.coreDeficit(k.v), VortexRec.DP_STEP, 0, 255, t), 0,
                scaled(k.age, VortexRec.TICK_STEP, 0, 65_535, t), scaled(k.life, VortexRec.TICK_STEP, 0, 65_535, t),
                scaled(k.baseY + 64.0, VortexRec.BASE_STEP, 0, 65_535, t),
                scaled(k.funnelReach, VortexRec.REACH_STEP, 0, 255, t), 0, flags);
    }

    /** Absolute cloud base of a base code, {@code q / 8 − 64} blocks. */
    public static float baseYOf(int baseQ) {
        return (float) (baseQ / 8.0 - 64.0);
    }

    /** A covered fraction on the 1/255 scale, clamped to [0, 1] and counted. */
    static int cover(double v, Tally t) {
        return scaled(v, COVER_STEP, 0, 255, t);
    }

    /**
     * Rounds {@code v / step} into {@code [lo, hi]}. A value that rounds outside the range is clamped and counted; a NaN
     * gives {@code lo} (or 0 when 0 is inside the range) and is counted.
     */
    static int scaled(double v, double step, int lo, int hi, Tally t) {
        if (Double.isNaN(v)) {
            t.clamped++;
            return Math.clamp(0, lo, hi);
        }
        long q = Math.round(v / step);
        if (q < lo) {
            t.clamped++;
            return lo;
        }
        if (q > hi) {
            t.clamped++;
            return hi;
        }
        return (int) q;
    }

    /** Log byte: {@code round(32 · log2(1 + x / x0))} clamped to 0 to 255; a negative value clamps to 0 and counts. */
    public static int logCode(double x, double x0, Tally t) {
        if (Double.isNaN(x)) {
            t.clamped++;
            return 0;
        }
        if (x < 0) {
            t.clamped++;
            x = 0;
        }
        double code = LOG_SCALE * StrictMath.log(1 + x / x0) / StrictMath.log(2);
        long q = Math.round(code);
        if (q > 255) {
            t.clamped++;
            return 255;
        }
        return (int) q;
    }

    /** Decodes a log byte written with {@link #logCode}: {@code x0 · (2^(code / 32) − 1)}. */
    public static float logValue(int code, double x0) {
        return (float) (x0 * (StrictMath.pow(2.0, code / LOG_SCALE) - 1.0));
    }

    /** A finite double as a float, with NaN and infinities replaced by 0 and counted. */
    static float finite(double v, Tally t) {
        if (!Double.isFinite(v)) {
            t.clamped++;
            return 0f;
        }
        return (float) v;
    }

    /** Clamps a defined quantity (the cold-pool share) to its range without counting; NaN counts and gives {@code lo}. */
    private static double saturate(double v, double lo, double hi, Tally t) {
        if (Double.isNaN(v)) {
            t.clamped++;
            return lo;
        }
        return Math.min(hi, Math.max(lo, v));
    }

    /** Phase of the shape variety on 256 steps over one turn; NaN counts and gives 0. */
    private static int lobeCode(double phase, Tally t) {
        if (!Double.isFinite(phase)) {
            t.clamped++;
            return 0;
        }
        double turn = phase - TWO_PI * Math.floor(phase / TWO_PI);
        return (int) (Math.round(turn / TWO_PI * 256.0) & 0xFF);
    }
}
