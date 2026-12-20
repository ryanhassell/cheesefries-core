package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.RiverPlanform;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.RiverTypeLaw;
import org.realisticworldgen.planet.riverform.RiverTypeRuns;
import org.realisticworldgen.planet.riverform.TufaDamLaw;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RIVER-TYPES-V2 RT-4: the type of every river station of a finished planet, stored as a byte per station, 17 per reach (the same
 * stations the floor tables and the census use: node {@code k} of a reach is {@code t = k / 16}). A pure function of the planet's
 * stored fields: {@link RiverTypeStations} reads each stem's stations, {@link RiverTypeRuns#classifyStem} runs the rules of
 * {@link RiverTypeLaw} and the run pass of section 2.2a, and the result is written here. The planet builds it lazily on the first
 * {@link PlanetModel#riverTypes()} (the GEOTHERMAL rule reads {@code SulfurFlats} and {@code GeyserBasins}, which are lazy by design
 * because they are built from finished columns), so a fresh planet and one read back from a snapshot build the same store.
 *
 * <p>Nothing here changes terrain: the bed-painter dispatch ({@code fabric/RiverBedPainters}) reads it, and the per-type
 * {@link #knobs(RiverType)} table is the one place a painter takes its numbers from. A reach the stem walk did not cover (an
 * inactive reach) holds no type and reads as {@code null}, which every caller treats as the legacy bed.
 */
public final class RiverTypes {
    /** Stations per reach (node {@code k} is {@code t = k / 16}). */
    public static final int STATIONS = 17;

    /** The bed material family a type lays; a painter maps it to blocks. */
    public enum BedClass {ROCK, COBBLE, GRAVEL, SAND, MUD, TUFA}

    /**
     * The numbers a painter reads for one type. All are ESTIMATES set from the design's table (2.1) and tuned on pictures, never to a
     * bar. {@code stepSpacingW} is the mean spacing of steps or bars in channel widths (0 = none), {@code boulderDensity} the share of
     * the wetted bed under boulders (0..1), {@code poolDepth} the pool depth in blocks, {@code barLift} the bar height in blocks.
     */
    public record Knobs(double stepSpacingW, double boulderDensity, double poolDepth, double barLift, BedClass bed) {
        /** The numeric blend of two knob sets; the bed class is {@code a}'s below half weight and {@code b}'s from half. */
        public static Knobs lerp(Knobs a, Knobs b, double w) {
            return new Knobs(a.stepSpacingW + (b.stepSpacingW - a.stepSpacingW) * w, a.boulderDensity + (b.boulderDensity - a.boulderDensity) * w,
                    a.poolDepth + (b.poolDepth - a.poolDepth) * w, a.barLift + (b.barLift - a.barLift) * w, w < .5 ? a.bed : b.bed);
        }
    }

    private static final Knobs[] KNOBS = new Knobs[RiverType.values().length];
    static {
        // type                   spacing density pool bar bed
        put(RiverType.GORGE,            0, .25, 2.0, 0, BedClass.ROCK);
        put(RiverType.CASCADE,          0, .85, 1.0, 0, BedClass.COBBLE);
        put(RiverType.STEP_POOL,      2.5, .50, 2.0, 0, BedClass.COBBLE);
        put(RiverType.PLANE_BED,        6, .10, .5, 1, BedClass.GRAVEL);
        put(RiverType.RIFFLE_POOL,    5.5, .05, 1.5, 1, BedClass.GRAVEL);
        put(RiverType.SAND_BED,         4, 0, .5, 1, BedClass.SAND);
        put(RiverType.WANDERING,        6, .05, 1.0, 1, BedClass.GRAVEL);
        put(RiverType.BRAIDED,          4, .02, .5, 1, BedClass.GRAVEL);
        put(RiverType.MEANDERING,       6, 0, 2.0, 1, BedClass.SAND);
        put(RiverType.CONFINED_MEANDER, 6, .10, 2.0, 1, BedClass.GRAVEL);
        put(RiverType.ANASTOMOSING,     0, 0, 1.0, 0, BedClass.MUD);
        put(RiverType.TERRACED,       5.5, .05, 1.5, 1, BedClass.GRAVEL);
        put(RiverType.EPHEMERAL,      5.5, .05, 1.5, 1, BedClass.GRAVEL); // retired metadata uses an ordinary wet bed
        put(RiverType.KARST_SINK,       0, .20, 1.5, 0, BedClass.GRAVEL);
        put(RiverType.TUFA,            13, .10, 1.0, 0, BedClass.TUFA);
        put(RiverType.GEOTHERMAL,       0, .05, 1.0, 0, BedClass.GRAVEL);
        put(RiverType.FROZEN,         5.5, .05, 1.5, 1, BedClass.GRAVEL);
        put(RiverType.LAKE_CHAIN,       0, .15, 2.0, 0, BedClass.COBBLE);
        put(RiverType.FALL_STAIRS,    2.5, .50, 2.5, 0, BedClass.ROCK);
        put(RiverType.DELTA,            0, 0, .5, 0, BedClass.SAND);
        put(RiverType.ESTUARY,          0, 0, .5, 0, BedClass.MUD);
        put(RiverType.BEAVER_MEADOW,    0, 0, 1.5, 0, BedClass.MUD);
        put(RiverType.SPRING_CREEK,     0, 0, 1.0, 0, BedClass.GRAVEL);
        put(RiverType.HANGING_FALLS,    0, .30, 2.5, 0, BedClass.ROCK);
        put(RiverType.UNDERFIT,         6, .20, 1.0, 1, BedClass.GRAVEL);
        put(RiverType.LAVA_FLOW,        0, .50, 1.0, 0, BedClass.ROCK);
        put(RiverType.NATURAL_BRIDGE,   0, .20, 1.0, 0, BedClass.ROCK);
        for (int i = 0; i < KNOBS.length; i++) if (KNOBS[i] == null) throw new IllegalStateException("no knobs for " + RiverType.values()[i]);
    }

    private static void put(RiverType t, double spacing, double density, double pool, double bar, BedClass bed) {
        KNOBS[t.ordinal()] = new Knobs(spacing, density, pool, bar, bed);
    }

    /** The knob table (design 4: "one table"): the numbers a type's painter reads. */
    public static Knobs knobs(RiverType type) {
        return KNOBS[type.ordinal()];
    }

    /** The blend half width in channel widths: knobs change over {@code 2 W} either side of a run boundary (2.2a). */
    public static final double BLEND_W = 2;

    // ---- the store ----------------------------------------------------------------------------------------------------------

    private final int[] cellOfSlot;
    /** {@code ordinal + 1} of the station's type; 0 = the reach was not typed. */
    private final byte[] type;
    private final byte[] mod, water;
    /** RT-7: the tufa dams of a reach, built on the first column that asks (a function of the finished planet only). */
    private final ConcurrentHashMap<Integer, TufaDamLaw.Dams> tufaDams = new ConcurrentHashMap<>();
    /** RT-8: per-planet caches of the decor family (ripples per reach, spring-head pools), built on first use from the finished planet. */
    private final ConcurrentHashMap<Object, Object> memo = new ConcurrentHashMap<>();

    private RiverTypes(int[] cellOfSlot, byte[] type, byte[] mod, byte[] water) {
        this.cellOfSlot = cellOfSlot;
        this.type = type;
        this.mod = mod;
        this.water = water;
    }

    /** Compatibility seam for old diagnostic tables. Retired karst-dry masks no longer remove surface water. */
    public static RiverTypes ofStations(int[] cells, RiverType[][] stations, int[] karstMask) {
        return ofStations(cells, stations);
    }

    /** A store over an explicit station table, for tests: {@code stations[i]} is the 17 types of the reach at {@code cells[i]}
     *  (ascending cells). */
    public static RiverTypes ofStations(int[] cells, RiverType[][] stations) {
        int n = cells.length;
        byte[] t = new byte[n * STATIONS], m = new byte[n * STATIONS], w = new byte[n * STATIONS];
        for (int i = 0; i < n; i++) {
            if (i > 0 && cells[i] <= cells[i - 1]) throw new IllegalArgumentException("cells must ascend");
            if (stations[i].length != STATIONS) throw new IllegalArgumentException("a reach has " + STATIONS + " stations");
            for (int k = 0; k < STATIONS; k++) t[i * STATIONS + k] = (byte) (stations[i][k].ordinal() + 1);
        }
        return new RiverTypes(cells.clone(), t, m, w);
    }

    /** Builds the store of a finished planet. Deterministic: stems in ascending id, reaches in downstream order. */
    public static RiverTypes build(PlanetModel model) {
        RiverNetwork rivers = model.rivers;
        int n = rivers.reachCount();
        int[] cells = new int[n];
        int count = 0;
        for (int cell = 0; cell < model.grid.count; cell++) if (rivers.contains(cell)) {cells[rivers.reachSlot(cell)] = cell; count++;}
        if (count != n) throw new IllegalStateException("reach slots are not dense: " + count + " of " + n);
        byte[] type = new byte[n * STATIONS], mod = new byte[n * STATIONS], water = new byte[n * STATIONS];
        RiverPlanform rp = RiverPlanform.build(model);
        RiverTypeStations.walk(model, rp, (stem, stemCells, arc, st) -> {
            RiverTypeLaw.Result[] res = RiverTypeRuns.classifyStem(st, arc);
            for (int j = 0; j < stemCells.length; j++) {
                int slot = rivers.reachSlot(stemCells[j]);
                for (int k = 0; k <= 16; k++) {
                    int p = j == 0 ? k : 16 * j + k; // node 0 of a later reach is the previous reach's node 16: one station
                    RiverTypeLaw.Result r = res[p];
                    int at = slot * STATIONS + k;
                    type[at] = (byte) (r.type().ordinal() + 1);
                    mod[at] = (byte) r.modifiers();
                    water[at] = (byte) r.water().ordinal();
                }
            }
        });
        return new RiverTypes(cells, type, mod, water);
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** How many reaches the store holds (one slot per reach of the network). */
    public int reachCount() {
        return cellOfSlot.length;
    }

    /** The coarse cell of a slot. */
    public int cell(int slot) {
        return cellOfSlot[slot];
    }

    /** The slot of a reach's cell, or -1. */
    public int slotOf(int cell) {
        int i = Arrays.binarySearch(cellOfSlot, cell);
        return i >= 0 ? i : -1;
    }

    /** The type of node {@code k} (0..16) of the slot, or null when the reach was not typed. */
    public RiverType station(int slot, int k) {
        int b = type[slot * STATIONS + k];
        return b == 0 ? null : RiverType.values()[b - 1];
    }

    /** The type at parameter {@code t} (0..1) of the reach at {@code cell}: the nearest station. Null when the reach was not typed. */
    public RiverType at(int cell, double t) {
        int slot = slotOf(cell);
        return slot < 0 ? null : station(slot, nearest(t));
    }

    /** The modifier bits ({@link RiverType#MOD_FROZEN} ...) at the nearest station; 0 when untyped. */
    public int modifiers(int cell, double t) {
        int slot = slotOf(cell);
        return slot < 0 ? 0 : mod[slot * STATIONS + nearest(t)] & 0xFF;
    }

    /** The water class at the nearest station; VANILLA when untyped. */
    public RiverType.WaterClass waterClass(int cell, double t) {
        int slot = slotOf(cell);
        if (slot < 0 || type[slot * STATIONS + nearest(t)] == 0) return RiverType.WaterClass.VANILLA;
        return RiverType.WaterClass.values()[water[slot * STATIONS + nearest(t)] & 0xFF];
    }

    private static int nearest(double t) {
        return (int) Math.max(0, Math.min(16, Math.rint(t * 16)));
    }

    /**
     * The knobs at parameter {@code t} of a reach {@code length} blocks long and {@code width} wide: the knobs of the station type,
     * blended over {@link #BLEND_W} {@code x width} either side of every run boundary (the boundary lies half way between the two
     * stations whose types differ). The blend is the cumulative of a smoothstep, so the knobs have no step: over one block they move by at most
     * {@code 1.5 / (4 W)} of the difference between the two sets. A boundary within that window of a reach join blends from the join's
     * side only (the store has no stem), which no painter reads yet; null when the reach was not typed.
     */
    public Knobs knobsAt(int cell, double t, double length, double width) {
        int slot = slotOf(cell);
        if (slot < 0 || type[slot * STATIONS] == 0) return null;
        double x = Math.max(0, Math.min(1, t)) * length, half = BLEND_W * Math.max(.5, width), spacing = length / (STATIONS - 1);
        Knobs out = knobs(station(slot, 0));
        for (int k = 0; k + 1 < STATIONS; k++) {
            RiverType a = station(slot, k), b = station(slot, k + 1);
            if (a == b) continue;
            double boundary = (k + .5) * spacing;
            double w = smooth01((x - boundary) / (2 * half) + .5);
            Knobs ka = knobs(a), kb = knobs(b);
            if (w <= 0) break; // boundaries ascend: no later one has begun either
            if (w >= 1) {out = kb; continue;} // passed: exactly the new run's knobs, no rounding left over
            out = new Knobs(out.stepSpacingW + (kb.stepSpacingW - ka.stepSpacingW) * w, out.boulderDensity + (kb.boulderDensity - ka.boulderDensity) * w,
                    out.poolDepth + (kb.poolDepth - ka.poolDepth) * w, out.barLift + (kb.barLift - ka.barLift) * w,
                    w >= .5 ? kb.bed : out.bed);
        }
        return out;
    }

    private static double smooth01(double v) {
        double c = Math.max(0, Math.min(1, v));
        return c * c * (3 - 2 * c);
    }

    // ---- retired surface-drying queries --------------------------------------------------------------------------------------

    /**
     * Surface river drying is retired, including karst-created dry valleys. These read-only compatibility queries
     * cannot remove water or suppress river life, even when an old diagnostic table supplies a dry type or mask.
     */
    public boolean anyDry() {
        return false;
    }

    /** Whether the reach at {@code cell} holds a DRY station. */
    public boolean reachHasDry(int cell) {
        return false;
    }

    /** Whether the nearest station to parameter {@code t} of the reach at {@code cell} is DRY. */
    public boolean dryAt(int cell, double t) {
        return false;
    }

    /** Whether node {@code k} is emptied by a committed karst swallet above it. */
    public boolean dryStation(int slot, int k) {
        return false;
    }

    /** Whether node {@code k} of the slot is dry because a committed karst swallet took the river above it (RT-11b). */
    public boolean karstStation(int slot, int k) {
        return false;
    }

    /** Whether the nearest station to parameter {@code t} of the reach at {@code cell} is a karst dry valley (RT-11b): no flood runs over it. */
    public boolean karstDryAt(int cell, double t) {
        return false;
    }

    /** Whether the reach at {@code cell} holds a karst-dry station. */
    public boolean reachHasKarst(int cell) {
        return false;
    }

    /** Whether the planet holds any karst-dry station. */
    public boolean anyKarstDry() {
        return false;
    }

    /**
     * RT-11b: whether the dry/wet boundary nearest to parameter {@code t} (the one {@link #dryEdge} measures to) is a RESURGENCE: dry
     * stations of a karst valley above it, wet ones below. At a resurgence the water starts at the spring pool, so the wet side keeps its
     * bed and only the dry side rises to hold the pool (a bar); at a swallow hole the stream ends on the rising bed as at any dry edge.
     */
    public boolean karstHeadEdge(int cell, double t, double length) {
        return false;
    }

    /**
     * The signed distance, in blocks along the reach, from parameter {@code t} to the nearest place the reach changes between DRY and wet
     * (half way between the two stations whose state differs): positive on the DRY side, negative on the wet side, and
     * {@code +-infinity} when the reach has no such place (all DRY, or all wet or untyped). {@code length} is the reach's length in blocks.
     */
    public double dryEdge(int cell, double t, double length) {
        return Double.NEGATIVE_INFINITY;
    }

    // ---- reports and sites ----------------------------------------------------------------------------------------------------

    /** A place a type stands: the reach cell and the parameter of its middle station of that type. */
    public record Site(int cell, double t, RiverType type) {}

    /** The modifier bit that stands for a type the classifier never returns (FROZEN, BEAVER_MEADOW, NATURAL_BRIDGE), else 0. */
    private static int modifierOf(RiverType t) {
        return switch (t) {
            case FROZEN -> RiverType.MOD_FROZEN;
            case BEAVER_MEADOW -> RiverType.MOD_BEAVER;
            case NATURAL_BRIDGE -> RiverType.MOD_NATURAL_BRIDGE;
            default -> 0;
        };
    }

    /** One site per reach that holds the type: the middle one of the reach's stations of that type. Ascending slot order. A type the
     *  classifier never returns (a modifier) is held by the stations that carry its modifier bit. */
    public List<Site> sites(RiverType wanted) {
        List<Site> out = new ArrayList<>();
        byte code = (byte) (wanted.ordinal() + 1);
        int bit = wanted.classified ? 0 : modifierOf(wanted);
        for (int slot = 0; slot < cellOfSlot.length; slot++) {
            int first = -1, last = -1;
            for (int k = 0; k < STATIONS; k++) {
                int at = slot * STATIONS + k;
                if (bit != 0 ? (mod[at] & bit) != 0 : type[at] == code) {
                    if (first < 0) first = k;
                    last = k;
                }
            }
            if (first >= 0) out.add(new Site(cellOfSlot[slot], (first + last) / 32.0, wanted));
        }
        return out;
    }

    /** Stations per type (index = ordinal); the untyped stations are not counted. */
    public long[] stationCounts() {
        long[] out = new long[RiverType.values().length];
        for (byte b : type) if (b != 0) out[b - 1]++;
        return out;
    }

    /** Heap held by the store, bytes. */
    public long bytes() {
        return 4L * cellOfSlot.length + type.length + mod.length + water.length;
    }

    /** FNV-1a over every stored value in slot order: equal stores hash equal (the determinism and RELOAD tests). */
    public long hash() {
        long h = 0xcbf29ce484222325L;
        h = mix(h, cellOfSlot.length);
        for (int c : cellOfSlot) h = mix(h, c);
        for (byte b : type) h = mix(h, b & 0xFF);
        for (byte b : mod) h = mix(h, b & 0xFF);
        for (byte b : water) h = mix(h, b & 0xFF);
        return h;
    }

    private static long mix(long h, long v) {
        return (h ^ v) * 0x100000001b3L;
    }

    /**
     * A value built once per planet and kept under {@code key} (RT-8). Like {@link #tufaDams} the build runs OUTSIDE the map's bin lock
     * (it samples the planet), so two threads that race build equal values from the finished planet and the first put wins.
     */
    @SuppressWarnings("unchecked")
    public <T> T memo(Object key, java.util.function.Supplier<T> build) {
        Object have = memo.get(key);
        if (have != null) return (T) have;
        Object built = build.get();
        Object won = memo.putIfAbsent(key, built);
        return (T) (won != null ? won : built);
    }

    // ---- tufa dams (RT-7) ------------------------------------------------------------------------------------------------------

    /** How far beside the thalweg the bank is read, in blocks beyond the half width of the channel. */
    public static final double BANK_OFFSET = 2.5;
    /** A reach wider than this (blocks, full channel width) holds no tufa dam: the dams of Plitvice, Krka and Havasu cross streams a few
     *  metres wide, and across a wide river the arc coordinate of a bend fans out (the projection is ambiguous beyond the medial axis). ESTIMATE. */
    public static final double TUFA_MAX_WIDTH = 16;

    /**
     * The dams of the reach at {@code cell} (RT-7): sites, crest heights and crest plans from {@link TufaDamLaw} over the reach's real
     * bed (the ground height on its thalweg) and its lowest bank across the channel, each read at about one sample a block.
     * Built once per reach and cached; a pure function of the finished planet, so a fresh and a reloaded planet agree. The reach
     * may hold no dam (the law places none where the bank leaves no room for a pool).
     */
    public TufaDamLaw.Dams tufaDams(PlanetModel model, int cell) {
        // The build samples hundreds of columns (model.column), so it must not run inside a map bin lock (computeIfAbsent): a second
        // chunk thread on a colliding reach would block on it, and any lock inside model.column could deadlock. The result is a pure
        // function of the finished planet, so two threads that race build equal dams and the first put wins.
        TufaDamLaw.Dams have = tufaDams.get(cell);
        if (have != null) return have;
        TufaDamLaw.Dams built = buildTufaDams(model, cell);
        TufaDamLaw.Dams won = tufaDams.putIfAbsent(cell, built);
        return won != null ? won : built;
    }

    /**
     * The one frame of a reach at parameter {@code t}, in BLOCK space (through {@code grid.block}, so a WRAPPED or CUBE planet is
     * folded the same way for the dam builder and the painter): {@code {x, z, nx, nz}} of the thalweg point and the unit lateral axis
     * {@code (-tz, tx)} of the reach's direction there. The builder reads its banks along this axis and {@link #lateral} measures a
     * column on it, so the two cannot disagree at a seam or a cube edge.
     */
    public static double[] frame(PlanetModel model, int cell, double t) {
        RiverNetwork rivers = model.rivers;
        int face = model.grid.face(cell);
        var p = rivers.point(cell, t);
        var a = rivers.point(cell, Math.max(0, t - .02));
        var b = rivers.point(cell, Math.min(1, t + .02));
        double[] at = model.grid.block(face, p.x(), p.z());
        double[] from = model.grid.block(face, a.x(), a.z());
        double[] to = model.grid.block(face, b.x(), b.z());
        double tx = to[0] - from[0], tz = to[1] - from[1], len = Math.hypot(tx, tz);
        if (len < 1e-9) {tx = 1; tz = 0; len = 1;}
        return new double[] {at[0], at[1], -tz / len, tx / len};
    }

    static TufaDamLaw.Dams buildTufaDams(PlanetModel model, int cell) {
        RiverNetwork rivers = model.rivers;
        double length = rivers.reachLength(cell);
        int n = (int) Math.max(5, Math.min(385, Math.round(length) + 1));
        // A single over-wide station disqualifies the entire reach. Test all widths
        // before sampling any terrain, including reaches that only flare at the mouth.
        double[] width = new double[n];
        for (int k = 0; k < n; k++) {
            width[k] = 2 * rivers.width(cell, k / (double) (n - 1), 0);
            if (width[k] > TUFA_MAX_WIDTH) return TufaDamLaw.none(model.seed, cell, length);
        }
        double[] s = new double[n], bed = new double[n], bank = new double[n];
        for (int k = 0; k < n; k++) {
            double t = k / (double) (n - 1);
            s[k] = t * length;
            double[] f = frame(model, cell, t);
            double reach = width[k] / 2 + BANK_OFFSET;
            bed[k] = model.column((int) Math.floor(f[0]), (int) Math.floor(f[1])).height();
            // the lowest bank at this station: the ground beside the channel on both sides, at the bank offset and one block beyond it
            double low = Double.MAX_VALUE;
            for (int side = -1; side <= 1; side += 2) for (int extra = 0; extra <= 1; extra++) {
                double d = (reach + extra) * side;
                low = Math.min(low, model.column((int) Math.floor(f[0] + f[2] * d), (int) Math.floor(f[1] + f[3] * d)).height());
            }
            bank[k] = low;
        }
        // a dam sits between two stations: the bank it must clear is the lowest of the neighbouring three
        double[] raw = bank.clone();
        for (int k = 0; k < n; k++) bank[k] = Math.min(raw[k], Math.min(raw[Math.max(0, k - 1)], raw[Math.min(n - 1, k + 1)]));
        return TufaDamLaw.build(model.seed, cell, s, bed, bank, width, new double[0]);
    }

    /**
     * The lateral position of the block column {@code (x, z)} from the thalweg of the reach at {@code cell}, at parameter {@code t},
     * in blocks, on the axis of {@link #frame} (the axis {@link #buildTufaDams} reads banks on).
     */
    public static double lateral(PlanetModel model, int cell, double t, int x, int z) {
        double[] f = frame(model, cell, t);
        double dx = x - f[0], dz = z - f[1];
        if (model.config.topology() == PlanetConfig.Topology.WRAPPED) {
            // Project against the nearest copy, as RiverNetwork.project does.
            double side = model.config.side();
            dx -= side * Math.floor(dx / side + .5);
            dz -= side * Math.floor(dz / side + .5);
        }
        return dx * f[2] + dz * f[3];
    }

    // ---- from a column to its station -----------------------------------------------------------------------------------------

    /** The reach that governs a block and the parameter of the block along it. */
    public record Where(int cell, double t) {}

    /**
     * The reach governing the block column {@code (x, z)} and its parameter, found the way {@link RiverRapidBeds} and
     * {@link RiverCurrents} find it (the governing-reach scan, then the projection), or null when no reach owns the column.
     * One scan per call: a caller that paints many blocks of one column keeps the result.
     */
    public static Where where(PlanetModel model, int x, int z) {
        int reach = RiverCurrents.of(model).governingReach(x, z);
        if (reach < 0) return null;
        var face = model.grid.facePoint(x, z);
        double gx = (face.u() + 1) * model.grid.n * .5 - .5, gz = (face.v() + 1) * model.grid.n * .5 - .5;
        long projection = model.rivers.project(reach, gx, gz);
        return new Where(reach, model.rivers.fallParameter(reach, projection));
    }

    /**
     * Whether standing water owns the column: a lake (the lake model's water over the ground there) or a sea or lake plane above the
     * river's own. A river reach graded through a lake keeps its type, but the water there is the lake's and no river decision
     * (RT-6a's dry bed, RT-6b's consumers) may take it away.
     */
    /** The most a column's water may stand over its river's plane before it is a standing body: a riffle riser is one block. */
    public static final double RISER = 1.5;

    public static boolean standingWater(PlanetModel model, int x, int z, PlanetModel.Sample s) {
        return standingWater(model, x, z, s, false);
    }

    /**
     * {@link #standingWater(PlanetModel, int, int, PlanetModel.Sample)} where {@code ownFalls} says the river's own falls and stepped
     * water are not a standing body (RT-11b: a column of falling water over its river's plane is the river dropping over a step, which a
     * dry karst valley has no water for; only a lake the planet really holds there owns the column).
     */
    public static boolean standingWater(PlanetModel model, int x, int z, PlanetModel.Sample s, boolean ownFalls) {
        boolean fall = ownFalls && Double.isFinite(s.fallingWater());
        if (!fall && Double.isFinite(s.water()) && s.water() > s.riverWater() + RISER) return true; // a riffle's riser is one block; more is a standing body
        var face = model.grid.facePoint(x, z);
        double gx = (face.u() + 1) * model.grid.n * .5 - .5, gz = (face.v() + 1) * model.grid.n * .5 - .5;
        return Double.isFinite(model.lakes.water(model.grid, face.face(), gx, gz, s.height()));
    }

    /**
     * RT-25b. Like {@link #where} but through the SAMPLER's envelope ({@link RiverNetwork#sampledEnvelope}, widened on a braided,
     * anastomosing or wandering station) at the soft parameter the lift is read at: the reach and parameter the sampler's bar and
     * island lift came from. {@link #where} reads the legacy envelope and so loses the widened columns (islands and mid bars of the
     * multi-thread rivers); a painter that reads what the sampler lifted must find its type here.
     */
    public static Where whereEnvelope(PlanetModel model, int x, int z) {
        var face = model.grid.facePoint(x, z);
        double gx = (face.u() + 1) * model.grid.n * .5 - .5, gz = (face.v() + 1) * model.grid.n * .5 - .5;
        int cx = (int) Math.round(gx), cz = (int) Math.round(gz);
        int cell = model.grid.index(face.face(), cx, cz), scan = model.rivers.channelScanRadius(cell);
        int best = -1;
        long bestProjection = 0;
        double bestRatio = Double.POSITIVE_INFINITY;
        for (int dz = -scan; dz <= scan; dz++) for (int dx = -scan; dx <= scan; dx++) {
            int from = model.grid.index(face.face(), cx + dx, cz + dz);
            if (!model.rivers.contains(from) || model.grid.face(from) != face.face()) continue;
            long projection = model.rivers.project(from, gx, gz);
            double t = model.rivers.fallParameter(from, projection);
            double distance = Math.sqrt(RiverNetwork.distanceSquared(projection)) * model.config.cellWidth();
            double width = model.rivers.channelWidth(from, t, distance);
            double section = model.rivers.sectionRatio(from, gx, gz);
            boolean migrated = Double.isFinite(section) && section >= 0;
            double effective = model.rivers.sampledEnvelope(from, t, width);
            double tip = model.rivers.mouthTip(from, projection, gx, gz, effective);
            effective *= tip;
            double ratio = migrated ? section / tip : distance / effective;
            if (ratio < bestRatio) {best = from; bestProjection = projection; bestRatio = ratio;}
        }
        if (best < 0 || !(bestRatio < 1)) return null;
        double t = model.rivers.waterfall(best) == null ? model.rivers.softParameter(best, bestProjection, gx, gz)
                : model.rivers.fallParameter(best, bestProjection);
        return new Where(best, t);
    }

    /**
     * Like {@link #where} but also for the bank beside the channel: the reach whose channel the column lies within {@code maxRatio}
     * channel widths of (the ratio of {@code RiverCurrents}'s owner scan; 1 is the channel itself), or null. Used by the arroyo banks of
     * a dry reach (RT-6a), which {@link #where} cannot see because it stops at the channel's edge.
     */
    public static Where whereWithin(PlanetModel model, int x, int z, double maxRatio) {
        var face = model.grid.facePoint(x, z);
        double gx = (face.u() + 1) * model.grid.n * .5 - .5, gz = (face.v() + 1) * model.grid.n * .5 - .5;
        int cx = (int) Math.round(gx), cz = (int) Math.round(gz);
        int cell = model.grid.index(face.face(), cx, cz), scan = model.rivers.channelScanRadius(cell);
        int best = -1;
        long bestProjection = 0;
        double bestRatio = Double.POSITIVE_INFINITY;
        for (int dz = -scan; dz <= scan; dz++) for (int dx = -scan; dx <= scan; dx++) {
            int from = model.grid.index(face.face(), cx + dx, cz + dz);
            if (!model.rivers.contains(from) || model.grid.face(from) != face.face()) continue;
            long projection = model.rivers.project(from, gx, gz);
            double t = model.rivers.fallParameter(from, projection);
            double distance = Math.sqrt(RiverNetwork.distanceSquared(projection)) * model.config.cellWidth();
            double width = model.rivers.channelWidth(from, t, distance);
            double section = model.rivers.sectionRatio(from, gx, gz);
            boolean migrated = Double.isFinite(section) && section >= 0;
            double effective = migrated ? model.rivers.sampledEnvelope(from, t, width) : model.rivers.effectiveWidth(from, width);
            double tip = model.rivers.mouthTip(from, projection, gx, gz, effective);
            effective *= tip;
            double ratio = migrated ? section / tip : distance / effective;
            if (ratio < bestRatio) {best = from; bestProjection = projection; bestRatio = ratio;}
        }
        if (best < 0 || !(bestRatio < maxRatio)) return null;
        return new Where(best, model.rivers.fallParameter(best, bestProjection));
    }

    /**
     * The {@code /planet river} line for a block column: the type of the nearest river reach, its modifiers and water class, the
     * channel width, and how far the column lies from the centre line. Read only; one scan.
     */
    public static String describe(PlanetModel model, int x, int z) {
        Where w = where(model, x, z);
        if (w == null) return "River: no reach governs this column.";
        var rivers = model.rivers;
        var face = model.grid.facePoint(x, z);
        double gx = (face.u() + 1) * model.grid.n * .5 - .5, gz = (face.v() + 1) * model.grid.n * .5 - .5;
        double distance = Math.sqrt(RiverNetwork.distanceSquared(rivers.project(w.cell(), gx, gz))) * model.config.cellWidth();
        RiverTypes store = model.riverTypes();
        RiverType type = store.at(w.cell(), w.t());
        if (type == null) return String.format(java.util.Locale.ROOT, "River: reach %d is not typed (inactive), %.0f blocks from its centre line.", w.cell(), distance);
        StringBuilder mods = new StringBuilder();
        int m = store.modifiers(w.cell(), w.t());
        String[] names = {"frozen", "aufeis", "beaver", "natural bridge", "entrenched", "slot"};
        for (int i = 0; i < names.length; i++) if ((m & (1 << i)) != 0) mods.append(mods.length() == 0 ? "" : ", ").append(names[i]);
        return String.format(java.util.Locale.ROOT, "River: %s (station %d of 16)%s, %s water, channel %.1f m wide, %.0f blocks from the centre line, bed %s.",
                type.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '), nearest(w.t()), mods.length() == 0 ? "" : " [" + mods + "]",
                store.waterClass(w.cell(), w.t()).name().toLowerCase(java.util.Locale.ROOT), 2 * rivers.width(w.cell(), w.t(), 0), distance,
                knobs(type).bed().name().toLowerCase(java.util.Locale.ROOT));
    }

    /** The type of the river at a block column, or null (no reach there, or the reach is not typed). */
    public static RiverType typeAt(PlanetModel model, int x, int z) {
        Where w = where(model, x, z);
        return w == null ? null : model.riverTypes().at(w.cell(), w.t());
    }
}
