package org.realisticworldgen.planet;

import java.util.*;

/** VOLCANIC DEPTHS (design VOLCANIC-UNDERWORLD.md D1, (c.3), card VU-B1): the MODEL of the biome inside a live volcano. PURE and blockless.
 *
 *  <p>Built ON the 219 chamber bodies ({@link MagmaChambers.Body}), never re-siting them: the chamber's own hollow, lava pool, seal and conduit stay the
 *  MAGMA_CHAMBER system's. This model adds what the design asks of the hall and around it, as a sparse grid of {@link Code}s (the "code grid"): bathtub-ring
 *  SHELVES (terraced treads of smooth basalt and pahoehoe) on the hall floor, lava PILLARS in the lake, drained dike FISSURES leaving the hall along the
 *  edifice's bearing, one winding fumarole CHIMNEY to the surface (the entrance), for a crater that holds a lava lake a conduit GALLERY rising to a WINDOW
 *  ROOM under the crater floor, then the dressing (magma veins, obsidian pools, crystal and gas pockets, steam vents, lavacicles, lava springs) and the
 *  XENOLITH pods whose RIND carries the biome's diamonds (c.3). Every cell is drawn from the chamber's seed; nothing reads a clock, a neighbour chunk or
 *  load order. {@link Body#codes} answers a chunk from the finished grid.
 *
 *  <p>Deviations from the design numbers, each forced by building on the 219 bodies: the hall is the chamber's lens (20 to 46 blocks, a few to 25 high),
 *  not a 30 to 60 high bell; a DORMANT hall's lake is the chamber's frozen lake (no lava, so no springs there); the window room's roof stands
 *  {@link #WINDOW_COVER} under the crater floor (the biome's claim gate is {@link #CLAIM_DEPTH}), not 12. */
public final class VolcanicDepths {
    private final PlanetModel model;
    VolcanicDepths(PlanetModel model) {this.model = model;}
    /** The roof of the hall and of every fissure stands at least this far under the lowest ground over it (the chamber's own MIN_COVER). */
    public static final int ROOF_MIN = 24;
    /** The biome claims a quart only this far under the surface. */
    public static final int CLAIM_DEPTH = 16;
    public static final int WINDOW_COVER = 18;
    /** A DORMANT edifice gets a hall from this youth up. */
    public static final double RESTLESS_YOUTH = .45;
    /** Visible diamond ore per 1000 wall faces in vanilla's diamond band (derived in (c.3) from the four placed features, inference), and the biome's factor. */
    public static final double VANILLA_VISIBLE = .454, DIAMOND_FACTOR = 1.5;
    public static final int MAX_DIAMONDS = 48;
    /** A chunk can hold a body when it lies within this many blocks of the edifice's centre. */
    public static final double REACH = 340;
    static final long SALT = 0x5D1A_B07E_9C21L;
    static final double HOT = 10, WARM = 30, OUTER = 48;

    public enum Kind {SOLID, AIR, LAVA, WATER}
    public enum Zone {HOT, WARM, OUTER, FAR}
    public enum Reason {BODY, COLD, NO_ENTRANCE}
    public record Planned(Body body, Reason reason) {}
    /** Whether a cell is owned by an earlier cave system (production: the registry's earlier BUILD systems; tests: nothing). */
    public interface Occupied {
        boolean owned(int x, int y, int z);
        Occupied NONE = (x, y, z) -> false;
    }

    /** What a cell of the code grid is, with the vanilla (or mod) block the dressing lays and the cell's kind for containment. */
    public enum Code {
        KEEP(Kind.SOLID, null),
        /** Carved voids (fissure, chimney, gallery, window room, geode interior, roof scars). */
        FISS_AIR(Kind.AIR, "minecraft:air"), CHIM_AIR(Kind.AIR, "minecraft:air"), GAL_AIR(Kind.AIR, "minecraft:air"), WIN_AIR(Kind.AIR, "minecraft:air"),
        GEODE_AIR(Kind.AIR, "minecraft:air"), SCAR_AIR(Kind.AIR, "minecraft:air"),
        /** Shelves: the chilled tread, its pahoehoe crust, rubble, ash drifts, talus. */
        SHELF_BODY(Kind.SOLID, "minecraft:smooth_basalt"), SHELF_TOP(Kind.SOLID, "realistic_worldgen:pahoehoe_basalt"), RUBBLE(Kind.SOLID, "minecraft:blackstone"),
        TALUS(Kind.SOLID, "minecraft:tuff"),
        ASH_LOW(Kind.AIR, "realistic_worldgen:ash_layer"), ASH_MID(Kind.AIR, "realistic_worldgen:ash_layer"), ASH_DEEP(Kind.AIR, "realistic_worldgen:ash_layer"),
        COLUMN(Kind.SOLID, "minecraft:basalt"), ENTABLATURE(Kind.SOLID, "minecraft:smooth_basalt"), PILLAR(Kind.SOLID, "minecraft:basalt"),
        /** Glowing veins and their chilled margins. */
        VEIN_MAGMA(Kind.SOLID, "minecraft:magma_block"), VEIN_MARGIN(Kind.SOLID, "minecraft:obsidian"),
        /** Obsidian-rimmed pools; one in three boils. */
        POOL_WATER(Kind.WATER, "minecraft:water"), POOL_BASIN(Kind.SOLID, "minecraft:obsidian"), POOL_RIM(Kind.SOLID, "minecraft:smooth_basalt"), POOL_BOIL(Kind.SOLID, "minecraft:magma_block"),
        /** Vesicle geodes (amethyst) and gas pockets (sulfur). */
        GEODE_BASALT(Kind.SOLID, "minecraft:smooth_basalt"), GEODE_CALCITE(Kind.SOLID, "minecraft:calcite"), GEODE_AMETHYST(Kind.SOLID, "minecraft:amethyst_block"),
        GEODE_BUDDING(Kind.SOLID, "minecraft:budding_amethyst"), GEODE_CLUSTER(Kind.AIR, "minecraft:amethyst_cluster"),
        GAS_SULFUR(Kind.SOLID, "minecraft:sulfur"), SPIKE_UP(Kind.AIR, "minecraft:sulfur_spike"), SPIKE_DOWN(Kind.AIR, "minecraft:sulfur_spike"),
        /** Steam vents and their sinter, sulfur and staining. */
        VENT(Kind.SOLID, "realistic_worldgen:spring_vent"), SINTER(Kind.SOLID, "minecraft:calcite"), CRUST(Kind.SOLID, "minecraft:sulfur"), CRUST_CORE(Kind.SOLID, "minecraft:potent_sulfur"),
        STAIN_WHITE(Kind.SOLID, "minecraft:white_terracotta"), STAIN_YELLOW(Kind.SOLID, "minecraft:yellow_terracotta"), STAIN_ORANGE(Kind.SOLID, "minecraft:orange_terracotta"),
        STAIN(Kind.SOLID, "minecraft:terracotta"), OXIDE(Kind.SOLID, "realistic_worldgen:oxide_rock"), GRAVEL(Kind.SOLID, "minecraft:gravel"),
        LAVACICLE(Kind.AIR, "realistic_worldgen:lavacicle"),
        /** Lava springs (one source in a wall notch) and the window room's contained lava pool with its seal and lip. */
        SPRING(Kind.LAVA, "minecraft:lava"), WIN_LAVA(Kind.LAVA, "minecraft:lava"), SEAL(Kind.SOLID, "minecraft:smooth_basalt"), SEAL_RIM(Kind.SOLID, "minecraft:basalt"),
        /** The pods of (c.3). */
        XENOLITH(Kind.SOLID, "realistic_worldgen:peridotite"), RIND(Kind.SOLID, "minecraft:smooth_basalt"), DIAMOND(Kind.SOLID, "realistic_worldgen:basalt_diamond_ore"),
        /** The 3-block shell round the carved voids: the world's own rock, owned. */
        SHELL(Kind.SOLID, null);
        public final Kind kind;public final String block;
        Code(Kind kind, String block) {this.kind = kind;this.block = block;}
        public boolean hollow() {return kind != Kind.SOLID;}
        public boolean magma() {return this == VEIN_MAGMA || this == POOL_BOIL;}
    }
    static final Code[] CODES = Code.values();
    /** D1.4 plus the amendments (c.4): every block id the dressing can place. */
    public static final Set<String> PALETTE;
    static {
        var s = new TreeSet<String>();
        for(var c : CODES) if(c.block != null) s.add(c.block);
        PALETTE = Collections.unmodifiableSet(s);
    }
    /** The ids D1.4 allows, written out once more (the NOT-nether test compares against this list). */
    public static final Set<String> ALLOWED = Set.of("minecraft:air", "minecraft:smooth_basalt", "minecraft:basalt", "minecraft:blackstone", "minecraft:magma_block", "minecraft:obsidian",
            "minecraft:lava", "minecraft:water", "minecraft:tuff", "minecraft:deepslate", "minecraft:gravel", "minecraft:calcite", "minecraft:sulfur", "minecraft:potent_sulfur", "minecraft:sulfur_spike",
            "minecraft:white_terracotta", "minecraft:terracotta", "minecraft:yellow_terracotta", "minecraft:orange_terracotta", "minecraft:amethyst_block", "minecraft:budding_amethyst",
            "minecraft:amethyst_cluster", "realistic_worldgen:oxide_rock", "realistic_worldgen:ash_layer", "realistic_worldgen:pahoehoe_basalt", "realistic_worldgen:spring_vent",
            "minecraft:bubble_column", "realistic_worldgen:lavacicle", "realistic_worldgen:peridotite", "realistic_worldgen:basalt_diamond_ore", "realistic_worldgen:peles_hair");

    // ---------------------------------------------------------------------------------------------------------- small tools
    private static double nz(long s, double x, double y, double z) {return Noise.clamp(1.6 * Noise.value(s, x, y, z), -1, 1);}
    private static double hu(long s, int x, int y, int z) {return Noise.unit(Noise.mix(s ^ x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x632BE59BD9B4E019L));}
    /** A triangle wave in [-1, 1] of period 1: the heading that keeps turning (constant curvature of alternating sign), so no run is straight. */
    private static double tri(double u) {double f = u - Math.floor(u);return 4 * Math.abs(f - .5) - 1;}
    private static double smooth(double t) {t = Noise.clamp(t, 0, 1);return t * t * (3 - 2 * t);}
    /** A sequential draw, used only while planning (plan order is fixed, so it is a pure function of the inputs). */
    static final class R {
        long s;R(long seed) {s = Noise.mix(seed);}
        double d() {s = Noise.mix(s + 0x9E3779B97F4A7C15L);return (s >>> 11) * 0x1.0p-53;}
        double r(double a, double b) {return a + (b - a) * d();}
        int i(int a, int b) {return a + (int) (d() * (b - a + 1));}
    }
    private static long key(int x, int y, int z) {return ((long) (x + (1 << 20)) << 32) | ((long) (y + 1024) << 21) | (z + (1 << 20));}
    private static int kx(long k) {return (int) (k >>> 32) - (1 << 20);}
    private static int ky(long k) {return (int) ((k >>> 21) & 0x7FF) - 1024;}
    private static int kz(long k) {return (int) (k & 0x1FFFFF) - (1 << 20);}

    /** An open-addressing long to byte map: the plan's sparse grid. */
    static final class Paint {
        long[] keys = new long[1 << 16];byte[] vals = new byte[1 << 16];int size;
        static final long EMPTY = Long.MIN_VALUE;
        Paint() {Arrays.fill(keys, EMPTY);}
        private int slot(long k, long[] ks) {int m = ks.length - 1;int i = (int) (Noise.mix(k) & m);while(ks[i] != EMPTY && ks[i] != k) i = (i + 1) & m;return i;}
        int get(long k) {int i = slot(k, keys);return keys[i] == k ? vals[i] : -1;}
        void put(long k, int v) {
            if(size * 2 >= keys.length) grow();
            int i = slot(k, keys);if(keys[i] != k) {keys[i] = k;size++;}vals[i] = (byte) v;
        }
        private void grow() {
            var nk = new long[keys.length * 2];var nv = new byte[keys.length * 2];Arrays.fill(nk, EMPTY);
            for(int i = 0; i < keys.length; i++) if(keys[i] != EMPTY) {int j = slot(keys[i], nk);nk[j] = keys[i];nv[j] = vals[i];}
            keys = nk;vals = nv;
        }
    }

    /** The kind of a cell the chamber itself decides (hall air, its frozen or molten lake, conduit, dike); everything else is the world's rock. */
    static Kind base(MagmaChambers.Body ch, int x, int y, int z) {
        if(ch.inBox(x, z)) {
            int i = ch.idx(x, z);
            if(ch.lo[i] != Integer.MIN_VALUE && y >= ch.lo[i] && y <= ch.hi[i]) return y <= ch.poolY ? (ch.active ? Kind.LAVA : Kind.SOLID) : Kind.AIR;
        }
        var c = ch.conduit;
        if(c != null) {if(c.lavaThroatAt(x, y, z)) return Kind.LAVA;if(c.hollowAt(x, y, z)) return Kind.AIR;}
        if(ch.dike != null && ch.dike.hollowAt(x, y, z)) return Kind.AIR;
        return Kind.SOLID;
    }

    /** A polyline of the body (a fissure's floor line, the chimney's, the gallery's), one point per block. */
    public record Line(String type, double[] x, double[] y, double[] z) {}
    /** What the plan counted. */
    public record Census(int shelves, int treadColumns, int pillars, int fissures, int veins, int pools, int boiling, int geodes, int gasPockets, int springs, int vents, int colonnades, int lavacicles,
                         int pods, int carrying, int faces, int visible, int buried, boolean gallery, int fissureCells, int rawVisible, int trimmed) {}

    // ---------------------------------------------------------------------------------------------------------- the body
    public static final class Body {
        public final int id, edifice;
        public final MagmaChambers.Body hall;
        public final boolean live, lavaLake;
        public final long seed;
        public final int minX, maxX, minY, maxY, minZ, maxZ;
        public final List<Line> lines;
        public final Census census;
        /** Lava sources that are not the hall's lake: spring cells and the window pool's centre (x, y, z, radius). */
        final List<int[]> lavaPoints;
        final float[] dField;final int dx0, dz0, dw, dh;
        final Map<Long, Cells> cells;
        /** Columns (x,z packed) the springs' fall columns occupy. */
        public final Set<Long> fallColumns;
        final List<int[]> springNotches;
        Body(int id, MagmaChambers.Body hall, boolean live, boolean lavaLake, long seed, int[] bounds, List<Line> lines, Census census, List<int[]> lavaPoints, float[] dField, int dx0, int dz0, int dw, int dh,
             Map<Long, Cells> cells, Set<Long> fallColumns, List<int[]> springNotches) {
            this.id = id;edifice = hall.edifice;this.hall = hall;this.live = live;this.lavaLake = lavaLake;this.seed = seed;
            minX = bounds[0];maxX = bounds[1];minY = bounds[2];maxY = bounds[3];minZ = bounds[4];maxZ = bounds[5];
            this.lines = lines;this.census = census;this.lavaPoints = lavaPoints;this.dField = dField;this.dx0 = dx0;this.dz0 = dz0;this.dw = dw;this.dh = dh;this.cells = cells;this.fallColumns = fallColumns;this.springNotches = springNotches;
        }
        /** The code at a cell, or KEEP. */
        public Code code(int x, int y, int z) {
            var c = cells.get(CaveRegistry.chunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
            if(c == null) return Code.KEEP;
            int v = c.get(((y - minY) * 16 + (z & 15)) * 16 + (x & 15));
            return v < 0 ? Code.KEEP : CODES[v];
        }
        /** The kind of a cell: the code's where there is one, else the chamber's, else the world's rock. */
        public Kind kind(int x, int y, int z) {
            var c = code(x, y, z);
            return c != Code.KEEP ? c.kind : base(hall, x, y, z);
        }
        public boolean mayHold(int cx, int cz) {return cx + 15 >= minX && cx <= maxX && cz + 15 >= minZ && cz <= maxZ;}
        private volatile Set<Long> chunkSet;
        /** Every chunk the body can claim or own: the coded cells' and the hall's (the hall's air is claimed in chunks that hold no code of ours). */
        public Set<Long> chunks() {
            var c = chunkSet;
            if(c == null) {var all = new HashSet<Long>(cells.keySet());all.addAll(hall.chunks());chunkSet = c = Set.copyOf(all);}
            return c;
        }
        public int cellCount() {int n = 0;for(var c : cells.values()) n += c.idx.length;return n;}
        /** Every coded cell. */
        public void forEach(CellVisitor v) {
            for(var e : cells.entrySet()) {
                int cx = CaveRegistry.chunkX(e.getKey()) * 16, cz = CaveRegistry.chunkZ(e.getKey()) * 16;var c = e.getValue();
                for(int i = 0; i < c.idx.length; i++) {
                    int ix = c.idx[i], x = cx + (ix & 15), z = cz + ((ix >> 4) & 15), y = minY + (ix >> 8);
                    v.cell(x, y, z, CODES[c.val[i]]);
                }
            }
        }
        public interface CellVisitor {void cell(int x, int y, int z, Code c);}
        /** The codes of one chunk. */
        public Codes codes(int chunkMinX, int chunkMinZ) {
            var c = cells.get(CaveRegistry.chunk(Math.floorDiv(chunkMinX, 16), Math.floorDiv(chunkMinZ, 16)));
            return new Codes(chunkMinX, chunkMinZ, minY, maxY, c);
        }
        /** Distance in blocks from a cell to the nearest lava or magma surface of the hall or the window pool, on the code grid. */
        public double lavaDistance(int x, int y, int z) {
            double d = 1e9;
            int gx = x - dx0, gz = z - dz0;
            double dh0 = gx >= 0 && gz >= 0 && gx < dw && gz < dh ? dField[gz * dw + gx] : 1e6;
            if(dh0 < 1e5) {double dv = y > hall.poolY ? y - hall.poolY : 0;d = Math.hypot(dh0, dv);}
            for(var p : lavaPoints) d = Math.min(d, Math.max(0, Math.sqrt(sq(x - p[0]) + sq(y - p[1]) + sq(z - p[2])) - p[3]));
            return d;
        }
        public Zone zone(int x, int y, int z) {
            double d = lavaDistance(x, y, z);
            return d < HOT ? Zone.HOT : d < WARM ? Zone.WARM : d < OUTER ? Zone.OUTER : Zone.FAR;
        }
        /** Whether the biome claims the cell: the hall's and the added voids' air, and the carved voids' 3-block shell; never lava. */
        public boolean claims(int x, int y, int z) {
            var c = code(x, y, z);
            if(c != Code.KEEP) return c.kind == Kind.AIR || c == Code.SHELL;
            if(base(hall, x, y, z) == Kind.AIR) return true;
            return skin(hall.code(x, y, z));
        }
        /** Cells the final carve owns: every coded cell, and the shell. */
        public boolean owns(int x, int y, int z) {return code(x, y, z) != Code.KEEP;}
        /** The hollow heights of one column (ascending lo, hi pairs): the added voids only; the hall's air belongs to MAGMA_CHAMBER. */
        public int[] hollowSpans(int x, int z) {
            var c = cells.get(CaveRegistry.chunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
            if(c == null) return CaveRegistry.EMPTY;
            var out = new ArrayList<int[]>();int start = Integer.MIN_VALUE;
            for(int y = minY; y <= maxY + 1; y++) {
                boolean h = false;
                if(y <= maxY) {int v = c.get(((y - minY) * 16 + (z & 15)) * 16 + (x & 15));h = v >= 0 && isAdded(CODES[v]);}
                if(h && start == Integer.MIN_VALUE) start = y;
                else if(!h && start != Integer.MIN_VALUE) {out.add(new int[]{start, y - 1});start = Integer.MIN_VALUE;}
            }
            int[] flat = new int[out.size() * 2];
            for(int i = 0; i < out.size(); i++) {flat[2 * i] = out.get(i)[0];flat[2 * i + 1] = out.get(i)[1];}
            return flat;
        }
    }
    static boolean isAdded(Code c) {return c == Code.FISS_AIR || c == Code.CHIM_AIR || c == Code.GAL_AIR || c == Code.WIN_AIR || c == Code.SCAR_AIR || c == Code.WIN_LAVA || c == Code.POOL_WATER;}
    static boolean skin(MagmaChambers.Code c) {
        return switch(c) {case HOT_WALL_MAGMA, HOT_WALL_STONE, MID_WALL_BASALT, MID_WALL_SMOOTH, ROOF_STONE, ROOF_BASALT, ROOF_SULFUR, SHORE_FLOOR, SHORE_OBSIDIAN, SHORE_MAGMA, SINTER, FROZEN_TOP -> true;default -> false;};
    }
    static double sq(double v) {return v * v;}

    /** The sparse codes of one chunk. */
    static final class Cells {
        final int[] idx;final byte[] val;
        Cells(int[] idx, byte[] val) {this.idx = idx;this.val = val;}
        int get(int i) {int p = Arrays.binarySearch(idx, i);return p < 0 ? -1 : val[p];}
    }
    /** The codes of one chunk, dense on request. */
    public static final class Codes {
        public final int minX, minZ, minY, maxY;final Cells c;
        Codes(int minX, int minZ, int minY, int maxY, Cells c) {this.minX = minX;this.minZ = minZ;this.minY = minY;this.maxY = maxY;this.c = c;}
        public boolean empty() {return c == null;}
        public Code at(int x, int y, int z) {
            if(c == null || x < minX || x >= minX + 16 || z < minZ || z >= minZ + 16 || y < minY || y > maxY) return Code.KEEP;
            int v = c.get(((y - minY) * 16 + (z - minZ)) * 16 + (x - minX));
            return v < 0 ? Code.KEEP : CODES[v];
        }
    }

    // ---------------------------------------------------------------------------------------------------------- planning
    /** Plans the depths of one chamber. Pure in (terrain, chamber, edifice, lake, model seed); {@code occ} only truncates the added voids. */
    public static Planned plan(MagmaChambers.Terrain t, MagmaChambers.Body ch, Volcanoes.Edifice e, Volcanoes.Lake lavaLake, Occupied occ, long modelSeed) {
        return plan(t, ch, e, lavaLake, occ, modelSeed, DIAMOND_FACTOR, PodRules.STANDARD);
    }
    /** The pod rules the diamond tests can revert: the nearest a pod may stand to lava (blocks) and whether a diamond refuses a lava, magma or spring neighbour. */
    record PodRules(double lavaMin, boolean unsafeFilter) {static final PodRules STANDARD = new PodRules(5, true);}
    static Planned plan(MagmaChambers.Terrain t, MagmaChambers.Body ch, Volcanoes.Edifice e, Volcanoes.Lake lavaLake, Occupied occ, long modelSeed, double factor, PodRules rules) {
        var act = VolcanoClock.activity(e.kind(), e.youth());
        if(act == VolcanoClock.Activity.EXTINCT || act == VolcanoClock.Activity.DORMANT && e.youth() < RESTLESS_YOUTH) return new Planned(null, Reason.COLD);
        var pl = new Pl(t, ch, e, act == VolcanoClock.Activity.ACTIVE, lavaLake, occ, Noise.mix(modelSeed ^ SALT ^ ch.seed ^ e.seed()), factor, rules);
        return pl.run();
    }

    private static final class Pl {
        final MagmaChambers.Terrain t;final MagmaChambers.Body ch;final Volcanoes.Edifice e;final boolean live;final Volcanoes.Lake lake;final Occupied occ;
        final long S;final R rnd;final Paint P = new Paint();
        final int bx, bz, bw, bh, poolY, hallW;
        final int[] fl, fr, treadK;final boolean[] pool;final float[] dp;
        final List<Line> lines = new ArrayList<>();
        final List<int[]> lavaPts = new ArrayList<>(), notches = new ArrayList<>();
        final Set<Long> reserved = new HashSet<>();
        final Map<Long, Boolean> ownedMemo = new HashMap<>();
        float[] dField;int dx0, dz0, dw, dh;
        int nShelves, treadCols, nPillars, nFiss, nVeins, nPools, nBoil, nGeodes, nGas, nSprings, nVents, nCols, nCicles, nPods, nCarry, nFaces, nVis, nBur, topTread, fissCells;
        boolean gallery;
        final List<long[]> fissStarts = new ArrayList<>();
        long[] chimneyStart;
        final double factor;final PodRules rules;int rawVisible, trimmed;
        Pl(MagmaChambers.Terrain t, MagmaChambers.Body ch, Volcanoes.Edifice e, boolean live, Volcanoes.Lake lake, Occupied occ, long S, double factor, PodRules rules) {
            this.factor = factor;this.rules = rules;this.t = t;this.ch = ch;this.e = e;this.live = live;this.lake = lake;this.occ = occ;this.S = S;rnd = new R(S);
            bx = ch.boxMinX;bz = ch.boxMinZ;bw = ch.bw;bh = ch.bh;poolY = ch.poolY;hallW = bw * bh;
            fl = new int[hallW];fr = new int[hallW];treadK = new int[hallW];pool = new boolean[hallW];dp = new float[hallW];
        }
        int col(int x, int z) {return x >= bx && x < bx + bw && z >= bz && z < bz + bh ? (z - bz) * bw + (x - bx) : -1;}
        boolean hall(int i) {return i >= 0 && ch.lo[i] != Integer.MIN_VALUE;}
        void put(int x, int y, int z, Code c) {P.put(key(x, y, z), c.ordinal());}
        Code at(int x, int y, int z) {int v = P.get(key(x, y, z));return v < 0 ? Code.KEEP : CODES[v];}
        Kind K(int x, int y, int z) {int v = P.get(key(x, y, z));return v >= 0 ? CODES[v].kind : base(ch, x, y, z);}
        boolean air(int x, int y, int z) {return K(x, y, z) == Kind.AIR;}
        boolean solid(int x, int y, int z) {return K(x, y, z) == Kind.SOLID;}
        /** A plain rock cell: solid and carrying no code of ours. */
        boolean rock(int x, int y, int z) {return P.get(key(x, y, z)) < 0 && base(ch, x, y, z) == Kind.SOLID;}
        static final int[][] N6 = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        static final int[][] N4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        boolean touchesAir(int x, int y, int z) {for(var n : N6) if(K(x + n[0], y + n[1], z + n[2]) == Kind.AIR) return true;return false;}
        int groundMin(int x, int z) {int g = Integer.MAX_VALUE;for(int dz = -2; dz <= 2; dz += 2) for(int dx = -2; dx <= 2; dx += 2) g = Math.min(g, t.ground(x + dx, z + dz));return g;}
        boolean owned(int x, int y, int z) {
            return ownedMemo.computeIfAbsent(key(x, y, z), kk -> occ.owned(x, y, z));
        }
        boolean nearChamberConduit(int x, int y, int z) {
            var c = ch.conduit;
            if(c == null || y < c.y0 - 6 || y > c.y1 + 8) return false;
            int i = Math.max(0, Math.min(c.px.length - 1, y - c.y0));
            return Math.hypot(x + .5 - c.px[i], z + .5 - c.pz[i]) < c.r[i] + 7;
        }

        Planned run() {
            prepareHall();
            lakeField();
            shelves();
            pillars();
            scars();
            int nf = 2 + rnd.i(0, 3);
            for(int i = 0; i < nf; i++) fissure(i);
            if(!chimney()) return new Planned(null, Reason.NO_ENTRANCE);
            if(lake != null) gallery();
            springs(true);
            geodes();
            vents();
            pools();
            colonnades();
            veins();
            cicles();
            pods();
            return new Planned(finish(), Reason.BODY);
        }

        // ------------------------------------------------------------------------------------------------ hall
        void prepareHall() {
            for(int i = 0; i < hallW; i++) {
                treadK[i] = -1;
                if(!hall(i)) {fl[i] = fr[i] = Integer.MIN_VALUE;continue;}
                fl[i] = Math.max(ch.lo[i], poolY + 1);fr[i] = ch.hi[i];
                pool[i] = ch.lo[i] <= poolY;
            }
        }
        /** Horizontal distance from the lake's footprint over the whole region (hall columns by Dijkstra, the rest by chamfer), for the zones and the shelves. */
        void lakeField() {
            // dp over hall columns: Dijkstra from the footprint
            Arrays.fill(dp, Float.MAX_VALUE);
            var pq = new PriorityQueue<double[]>(Comparator.comparingDouble(a -> a[0]));
            for(int i = 0; i < hallW; i++) if(hall(i) && pool[i]) {dp[i] = 0;pq.add(new double[]{0, i});}
            while(!pq.isEmpty()) {
                var a = pq.poll();int i = (int) a[1];if(a[0] > dp[i]) continue;
                int x = i % bw, z = i / bw;
                for(int dz = -1; dz <= 1; dz++) for(int dx = -1; dx <= 1; dx++) {
                    if(dx == 0 && dz == 0) continue;int xx = x + dx, zz = z + dz;if(xx < 0 || zz < 0 || xx >= bw || zz >= bh) continue;
                    int j = zz * bw + xx;if(!hall(j)) continue;
                    float nd = (float) (a[0] + (dx != 0 && dz != 0 ? 1.414 : 1));
                    if(nd < dp[j]) {dp[j] = nd;pq.add(new double[]{nd, j});}
                }
            }
            int R = 52;dx0 = bx - R;dz0 = bz - R;dw = bw + 2 * R;dh = bh + 2 * R;dField = new float[dw * dh];
            Arrays.fill(dField, 1e6f);
            for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) if(hall(z * bw + x) && pool[z * bw + x]) dField[(z + R) * dw + x + R] = 0;
            for(int pass = 0; pass < 2; pass++) {
                for(int z = 0; z < dh; z++) for(int x = 0; x < dw; x++) {
                    float v = dField[z * dw + x];
                    if(x > 0) v = Math.min(v, dField[z * dw + x - 1] + 1);
                    if(z > 0) {v = Math.min(v, dField[(z - 1) * dw + x] + 1);if(x > 0) v = Math.min(v, dField[(z - 1) * dw + x - 1] + 1.414f);if(x < dw - 1) v = Math.min(v, dField[(z - 1) * dw + x + 1] + 1.414f);}
                    dField[z * dw + x] = v;
                }
                for(int z = dh - 1; z >= 0; z--) for(int x = dw - 1; x >= 0; x--) {
                    float v = dField[z * dw + x];
                    if(x < dw - 1) v = Math.min(v, dField[z * dw + x + 1] + 1);
                    if(z < dh - 1) {v = Math.min(v, dField[(z + 1) * dw + x] + 1);if(x > 0) v = Math.min(v, dField[(z + 1) * dw + x - 1] + 1.414f);if(x < dw - 1) v = Math.min(v, dField[(z + 1) * dw + x + 1] + 1.414f);}
                    dField[z * dw + x] = v;
                }
            }
        }
        double lavaDist(int x, int y, int z) {
            double d = 1e9;int gx = x - dx0, gz = z - dz0;
            if(gx >= 0 && gz >= 0 && gx < dw && gz < dh && dField[gz * dw + gx] < 1e5) d = Math.hypot(dField[gz * dw + gx], y > poolY ? y - poolY : 0);
            for(var p : lavaPts) d = Math.min(d, Math.max(0, Math.sqrt(sq(x - p[0]) + sq(y - p[1]) + sq(z - p[2])) - p[3]));
            return d;
        }

        /** Bathtub-ring shelves: terraced treads on the hall floor in bands of distance from the lake. */
        void shelves() {
            double D = 0;for(int i = 0; i < hallW; i++) if(hall(i) && dp[i] < 1e5) D = Math.max(D, dp[i]);
            int n = Math.max(1, Math.min(2 + rnd.i(0, 2), (int) ((D - 2) / 4)));
            if(D < 4) n = 1;
            nShelves = n;
            double usable = Math.max(3, D - 2), sp = usable / n;
            double[] a = new double[n], phase = new double[n];
            for(int k = 0; k < n; k++) {a[k] = 2 + k * sp;phase[k] = rnd.r(0, 6.28);}
            topTread = poolY;
            for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) {
                int i = z * bw + x;if(!hall(i) || pool[i]) continue;
                int wx = bx + x, wz = bz + z;
                for(int k = 0; k < n; k++) {
                    double w = Math.min(sp - 1, 1 + (nz(S ^ 0x51, wx / 8.0, k, wz / 8.0) > -.2 ? 1 : 0) + (nz(S ^ 0x52, wx / 6.0, k, wz / 6.0) > .25 ? 1 : 0));
                    if(w < 1) w = 1;
                    if(dp[i] < a[k] || dp[i] > a[k] + w) continue;
                    double th = Math.atan2(wz + .5 - ch.cz, wx + .5 - ch.cx);
                    int hk = poolY + 3 + 3 * k + (int) Math.round(1.5 * Math.sin(2 * th + phase[k]));
                    if(fl[i] > hk || fr[i] - hk < 4) continue;
                    boolean crust = nz(S ^ 0x53, wx / 7.0, .5, wz / 7.0) > .02;
                    for(int y = fl[i]; y < hk; y++) put(wx, y, wz, Code.SHELF_BODY);
                    put(wx, hk, wz, crust ? Code.SHELF_TOP : Code.SHELF_BODY);
                    fl[i] = hk + 1;treadK[i] = k;treadCols++;topTread = Math.max(topTread, hk);
                    break;
                }
            }
            // rubble at the shelf edges (aa fronts), ash drifts on the treads
            for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) {
                int i = z * bw + x;if(treadK[i] < 0) continue;
                int wx = bx + x, wz = bz + z, top = fl[i] - 1;
                boolean edge = false;
                for(var d : N4) {int j = col(wx + d[0], wz + d[1]);if(hall(j) && fl[j] < fl[i] - 1) edge = true;}
                if(edge && hu(S ^ 0x54, wx, top, wz) < .55) put(wx, top, wz, Code.RUBBLE);
                else if(fr[i] - fl[i] >= 4) {
                    double ash = nz(S ^ 0x55, wx / 9.0, .5, wz / 9.0) + .03 * dp[i];
                    if(ash > .15) put(wx, fl[i], wz, ash > .6 ? Code.ASH_DEEP : ash > .35 ? Code.ASH_MID : Code.ASH_LOW);
                }
            }
        }

        void pillars() {
            if(!live) return;
            int want = rnd.i(2, 4), placed = 0;var centres = new ArrayList<int[]>();
            for(int attempt = 0; attempt < 120 && placed < want; attempt++) {
                int i = rnd.i(0, hallW - 1);if(!hall(i) || !pool[i] || ch.lo[i] > poolY - 2) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                boolean inner = true;
                for(int dz = -3; dz <= 3 && inner; dz++) for(int dx = -3; dx <= 3; dx++) {int j = col(wx + dx, wz + dz);if(!hall(j) || !pool[j]) {inner = false;break;}}
                if(!inner) continue;
                boolean far = true;for(var c : centres) if(Math.hypot(c[0] - wx, c[1] - wz) < 8) far = false;
                if(!far) continue;
                double rp = rnd.r(1.1, 1.9);int top = poolY + 2 + rnd.i(0, 2);
                for(int dz = -3; dz <= 3; dz++) for(int dx = -3; dx <= 3; dx++) {
                    double th = Math.atan2(dz, dx), rr = rp * (1 + .35 * nz(S ^ 0x61, th * 1.3, placed, .5));
                    if(Math.hypot(dx, dz) > rr) continue;
                    int j = col(wx + dx, wz + dz);if(!hall(j)) continue;
                    int topj = Math.min(top, fr[j] - 3);
                    for(int y = ch.lo[j]; y <= topj; y++) put(wx + dx, y, wz + dz, Code.PILLAR);
                }
                centres.add(new int[]{wx, wz});placed++;
            }
            nPillars = placed;
        }

        /** Stoping scars: scallops in the roof where blocks fell in (only where the cover allows), with a talus heap on the floor below. */
        void scars() {
            int want = rnd.i(2, 5), placed = 0;
            for(int attempt = 0; attempt < 80 && placed < want; attempt++) {
                int i = rnd.i(0, hallW - 1);if(!hall(i) || pool[i]) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                int rad = rnd.i(3, 5), up = rnd.i(2, 4);
                if(fr[i] - fl[i] < 8) continue;
                int g = groundMin(wx, wz) - ROOF_MIN - 1 - 2;
                if(fr[i] + 1 > g) continue;
                int h = Math.min(up, g - fr[i]);if(h < 1) continue;
                for(int dz = -rad; dz <= rad; dz++) for(int dx = -rad; dx <= rad; dx++) {
                    double dd = Math.hypot(dx, dz);if(dd > rad * (1 + .3 * nz(S ^ 0x71, wx + dx, placed, wz + dz) * .5)) continue;
                    int j = col(wx + dx, wz + dz);if(!hall(j)) continue;
                    int hh = (int) Math.round(h * (1 - dd / (rad + 1)));
                    for(int y = fr[j] + 1; y <= fr[j] + hh; y++) if(rock(wx + dx, y, wz + dz)) put(wx + dx, y, wz + dz, Code.SCAR_AIR);
                    fr[j] += Math.max(0, hh);
                }
                // talus heap straight below, on the nearest tread or floor (35 degrees, 1 to 3 high), never on the lake
                for(int dz = -3; dz <= 3; dz++) for(int dx = -3; dx <= 3; dx++) {
                    int j = col(wx + dx, wz + dz);if(!hall(j) || pool[j] || treadK[j] >= 0 && treadK[j] == nShelves - 1) continue;
                    int hh = 2 - (int) Math.round(Math.hypot(dx, dz) / 1.6);
                    if(hh < 1 || fr[j] - fl[j] < 6) continue;
                    for(int y = fl[j]; y < fl[j] + hh; y++) put(wx + dx, y, wz + dz, hu(S, wx + dx, y, wz + dz) < .4 ? Code.TALUS : hu(S, wx, y, wz) < .6 ? Code.RUBBLE : Code.GRAVEL);
                    fl[j] += hh;
                }
                placed++;
            }
        }

        // ------------------------------------------------------------------------------------------------ paths
        /** The hall column nearest a bearing walk out of the centre that has headroom and is clear of the lake; -1 if none. */
        int exitColumn(double psi, boolean wantTop) {
            int best = -1;
            for(double s = 0; s < 200; s++) {
                int c = col((int) Math.floor(ch.cx + Math.cos(psi) * s), (int) Math.floor(ch.cz + Math.sin(psi) * s));
                if(c < 0 || !hall(c)) {if(s > 3) break;continue;}
                if(fr[c] - fl[c] >= 5 && dp[c] >= 4 && !pool[c]) best = c;
            }
            return best;
        }
        /** Walks a polyline of 3D floor points; returns false for a cell blocked by an earlier system. */
        boolean blocked(int x, int y, int z) {return owned(x, y, z);}

        /** Drained dike fissure number {@code i}: a slot leaving the hall along the edifice bearing (+-25 degrees) or its opposite. */
        void fissure(int i) {
            double psi0 = e.bearing() + (i % 2 == 0 ? 0 : Math.PI) + rnd.r(-.436, .436);
            int c0 = exitColumn(psi0, false);
            if(c0 < 0) return;
            int sx = bx + c0 % bw, sz = bz + c0 / bw;
            int L = rnd.i(60, 160);double rise = Math.tan(Math.toRadians(rnd.r(0, 25)));
            double A1 = rnd.r(.18, .30), l1 = rnd.r(34, 50), p1 = rnd.r(0, 6.28), A2 = rnd.r(.05, .09), l2 = rnd.r(16, 24), p2 = rnd.r(0, 6.28), P3 = rnd.r(16, 26), M3 = rnd.r(.04, .055) * P3 / 4, ph3 = rnd.d();
            // en-echelon jogs: 2 to 4 blocks sideways every 15 to 30 blocks
            var jogAt = new ArrayList<double[]>();double js = rnd.r(12, 24);while(js < L) {jogAt.add(new double[]{js, rnd.r(2, 3.5) * (rnd.d() < .5 ? -1 : 1)});js += rnd.r(15, 30);}
            double x = sx + .5, z = sz + .5, f0 = fl[c0];
            int n = L;double[] lx = new double[n], ly = new double[n], lz = new double[n];int made = 0;
            double psi = psi0;
            double ox = x, oz = z;
            for(int s = 0; s < n; s++) {
                psi = psi0 + A1 * Math.sin(2 * Math.PI * s / l1 + p1) + A2 * Math.sin(2 * Math.PI * s / l2 + p2) + M3 * tri(s / P3 + ph3);
                ox += Math.cos(psi);oz += Math.sin(psi);
                double jog = 0;for(var j : jogAt) jog += j[1] * smooth((s - j[0]) / 10.0);
                double cxs = ox - Math.sin(psi) * jog, czs = oz + Math.cos(psi) * jog;
                double endT = Math.min(1, (n - s) / 12.0), startT = Math.min(1, (s + 3) / 6.0);
                double w = Math.max(1.2, (2 + 3 * (.5 + .5 * nz(S ^ 0x81 ^ i, s / 14.0, .5, i))) * Math.min(endT, 1));
                double hgt = (10 + 20 * (.5 + .5 * nz(S ^ 0x82 ^ i, s / 20.0, .5, i + .5))) * Math.max(.25, Math.min(endT, startT));
                double fy = f0 + s * rise;
                int ix = (int) Math.floor(cxs), iz = (int) Math.floor(czs);
                int gmin = groundMin(ix, iz);
                int top = (int) Math.min(fy + hgt, gmin - ROOF_MIN - 1);
                int fb = (int) Math.round(fy);
                if(top - fb < 3) break;
                // pool distance: never carve beside the lake's seal
                if(lavaDist(ix, fb, iz) < 5 && fb <= poolY + 5) {if(s < 6) continue;break;}
                var stepCells = new ArrayList<int[]>();
                for(double l = -w / 2 - 1; l <= w / 2 + 1; l += .5) {
                    int px = (int) Math.floor(cxs - Math.sin(psi) * l), pz = (int) Math.floor(czs + Math.cos(psi) * l);
                    for(int y = fb; y <= top; y++) {
                        double tt = (y - fb + .5) / Math.max(1, top - fb + 1), prof = Math.sqrt(Math.max(0, 1 - sq(2 * tt - 1)));
                        double hw = w / 2 * (.5 + .5 * Math.min(1, prof * 2.4));
                        if(Math.abs(l) > hw) continue;
                        stepCells.add(new int[]{px, y, pz});
                    }
                }
                boolean hit = false;
                for(var c : stepCells) if(!t.inside(c[0], c[2]) || blocked(c[0], c[1], c[2]) || nearChamberConduit(c[0], c[1], c[2])) {hit = true;break;}
                if(hit) break;
                for(var c : stepCells) {
                    int px = c[0], y = c[1], pz = c[2];
                    if(lavaDist(px, y, pz) < 4 && y <= poolY + 5) continue;
                    var cur = at(px, y, pz);
                    if(K(px, y, pz) == Kind.SOLID || cur == Code.SHELF_BODY || cur == Code.SHELF_TOP || cur == Code.RUBBLE || cur == Code.TALUS) put(px, y, pz, Code.FISS_AIR);
                    fissCells++;
                }
                lx[made] = cxs;ly[made] = fb;lz[made] = czs;made++;
            }
            if(made < 30) {
                return;
            }
            lines.add(new Line("fissure", Arrays.copyOf(lx, made), Arrays.copyOf(ly, made), Arrays.copyOf(lz, made)));
            fissStarts.add(new long[]{sx, (long) f0, sz, lines.size() - 1});
            nFiss++;
        }

        /** The fumarole chimney: from the hall's roof to the surface, 3 to 5 wide, rising 50 to 70 degrees with 2 to 4 bends. The entrance. */
        boolean chimney() {
            // start: the highest roof cell of the hall away from the chamber's own conduit
            int bestI = -1, bestHi = Integer.MIN_VALUE;
            for(int i = 0; i < hallW; i++) {
                if(!hall(i) || pool[i]) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                if(nearChamberConduit(wx, fr[i], wz)) continue;
                if(fr[i] - fl[i] < 4) continue;
                if(fr[i] > bestHi || fr[i] == bestHi && hu(S ^ 0x91, wx, 0, wz) > .5) {bestHi = fr[i];bestI = i;}
            }
            if(bestI < 0) return false;
            int sx = bx + bestI % bw, sz = bz + bestI / bw, sy = fr[bestI] - 1;
            // the candidates, shortest first; the first whose every tube cell is free (not owned, inside the planet, clear of the lake and water) wins
            var cands = new ArrayList<double[][]>();
            for(int c = 0; c < 16; c++) {
                double psi = 2 * Math.PI * (c + rnd.d()) / 16;
                var path = chimneyPath(sx + .5, sy, sz + .5, psi, rnd.r(50, 70), rnd.i(2, 4));
                if(path != null) cands.add(path);
            }
            cands.sort(Comparator.comparingInt(p -> p[0].length));
            double[][] best = null;double[] r = null;List<int[]> tube = null;
            for(var cand : cands) {
                int cn = cand[0].length;
                double[] cr = new double[cn];
                for(int s = 0; s < cn; s++) cr[s] = 1.5 + 1.0 * (.5 + .5 * nz(S ^ 0x92, s / 9.0, .5, .5));
                var cells = chimneyCells(cand, cr);
                if(cells != null) {best = cand;r = cr;tube = cells;break;}
            }
            if(best == null) return false;
            int n = best[0].length;
            for(var c : tube) put(c[0], c[1], c[2], Code.CHIM_AIR);
            lines.add(new Line("chimney", best[0], best[1], best[2]));
            chimneyStart = new long[]{sx, sy, sz};
            // sulfur crusts on the upper half of the chimney wall
            for(int s = n / 2; s < n; s++) {
                int px = (int) Math.floor(best[0][s]), pz = (int) Math.floor(best[2][s]), py = (int) Math.floor(best[1][s]);
                int rad = (int) Math.ceil(r[s]) + 1;
                for(int dz = -rad; dz <= rad; dz++) for(int dx = -rad; dx <= rad; dx++) {
                    int qx = px + dx, qz = pz + dz;
                    if(py <= t.ground(qx, qz) && rock(qx, py, qz) && touchesAir(qx, py, qz) && hu(S ^ 0x93, qx, py, qz) < .3) put(qx, py, qz, hu(S ^ 0x94, qx, py, qz) < .12 ? Code.CRUST_CORE : Code.CRUST);
                }
            }
            return true;
        }

        /** The cells a candidate chimney would paint (a tube of radius r[s] round each step, one vertical segment per horizontal step), or null if any of them is owned by an
         *  earlier system, lies outside the planet (cube seam or bounded edge), or sits where it could drain the crater's lava lake or take in water (a cell in a column within 1 of the
         *  lake's basin, between 2 under the basin floor and the lake's level, or within 1 of a wet column near the surface). A tube passing deep under the basin is fine. */
        List<int[]> chimneyCells(double[][] path, double[] r) {
            var out = new ArrayList<int[]>();
            int n = path[0].length;
            for(int s = 0; s < n; s++) {
                double yTo = s + 1 < n ? path[1][s + 1] : path[1][s] + 1;
                int rad = (int) Math.ceil(r[s]);
                for(int y = (int) Math.floor(path[1][s]); y <= Math.ceil(yTo); y++) {
                    for(int dz = -rad; dz <= rad; dz++) for(int dx = -rad; dx <= rad; dx++) {
                        if(Math.hypot(dx, dz) > r[s]) continue;
                        int px = (int) Math.floor(path[0][s]) + dx, pz = (int) Math.floor(path[2][s]) + dz;
                        if(K(px, y, pz) == Kind.LAVA || y >= t.ground(px, pz) + 1) continue;
                        if(!t.inside(px, pz) || blocked(px, y, pz)) return null;
                        if(lake != null && y <= lake.level() && y >= Math.min(lake.floor(), t.ground(px, pz)) - 2 && lakeNear(px, pz)) return null;
                        if(y >= t.ground(px, pz) - 2 && wetNear(px, pz)) return null;
                        out.add(new int[]{px, y, pz});
                    }
                }
            }
            return out;
        }
        /** Whether the column or one of its 8 neighbours is inside the crater lake's basin. */
        boolean lakeNear(int x, int z) {
            for(int dz = -1; dz <= 1; dz++) for(int dx = -1; dx <= 1; dx++) if(lake.inside(x + dx + .5, z + dz + .5)) return true;
            return false;
        }
        boolean wetNear(int x, int z) {
            for(int dz = -1; dz <= 1; dz++) for(int dx = -1; dx <= 1; dx++) if(t.wet(x + dx, z + dz)) return true;
            return false;
        }

        /** One candidate chimney: arrays {x, y, z} per horizontal step, or null if it never reaches the surface (or meets an earlier system). */
        double[][] chimneyPath(double sx, double sy, double sz, double psi0, double angle, int bends) {
            int maxS = 260;double[] xs = new double[maxS], ys = new double[maxS], zs = new double[maxS];
            double x = sx, z = sz, y = sy, psi = psi0, ang = angle;
            double[] bendAt = new double[bends];for(int b = 0; b < bends; b++) bendAt[b] = rnd.r(.15, .95);
            double[] bendPsi = new double[bends], bendAng = new double[bends];
            for(int b = 0; b < bends; b++) {bendPsi[b] = Math.toRadians(rnd.r(22, 38)) * (rnd.d() < .5 ? -1 : 1);bendAng[b] = rnd.r(-6, 6);}
            double tgtPsi = psi0, tgtAng = angle;
            double wobL = rnd.r(18, 26), wobA = rnd.r(.04, .055) * wobL / 4, wobP = rnd.d();
            for(int s = 0; s < maxS; s++) {
                xs[s] = x;ys[s] = y;zs[s] = z;
                int g = t.ground((int) Math.floor(x), (int) Math.floor(z));
                if(y >= g - 1 && s > 6) {
                    int ex = (int) Math.floor(x), ez = (int) Math.floor(z);
                    // never open into water (it would run down onto the lake) or into the crater's lava lake
                    for(int dz = -3; dz <= 3; dz += 3) for(int dx = -3; dx <= 3; dx += 3) if(t.wet(ex + dx, ez + dz)) return null;
                    if(lake != null && lake.inside(x, z)) return null;
                    ys[s] = Math.min(ys[s], g - 1);
                    return new double[][]{Arrays.copyOf(xs, s + 1), Arrays.copyOf(ys, s + 1), Arrays.copyOf(zs, s + 1)};
                }
                // bends are spread along an expected length of 70 blocks and smoothed over 8 blocks
                for(int b = 0; b < bends; b++) if(s == (int) (bendAt[b] * 60)) {tgtPsi += bendPsi[b];tgtAng = Noise.clamp(tgtAng + bendAng[b], 50, 70);}
                psi += (tgtPsi - psi) * .22;ang += (tgtAng - ang) * .22;
                double wob = wobA * tri(s / wobL + wobP) - (s > 0 ? wobA * tri((s - 1) / wobL + wobP) : 0);
                psi += wob;
                x += Math.cos(psi);z += Math.sin(psi);y += Math.tan(Math.toRadians(ang));
                int ix = (int) Math.floor(x), iz = (int) Math.floor(z), iy = (int) Math.floor(y);
                if(nearChamberConduit(ix, iy, iz) || s % 3 == 0 && blocked(ix, iy, iz)) return null;
                if(!t.inside(ix, iz)) return null;
            }
            return null;
        }

        /** The conduit gallery under a crater lava lake: a drained older conduit from the hall's top shelf up to a window room under the crater floor. */
        void gallery() {
            double tx = lake.cx() + rnd.r(-.2, .2) * 8, tz = lake.cz() + rnd.r(-.2, .2) * 8;
            int gT = t.ground((int) Math.floor(tx), (int) Math.floor(tz));
            int yw = gT - WINDOW_COVER - 12;
            // start on the highest tread (or the highest floor) of the hall away from the chimney and conduit
            int bestI = -1, bestY = Integer.MIN_VALUE;
            for(int i = 0; i < hallW; i++) {
                if(!hall(i) || pool[i] || fr[i] - fl[i] < 5) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                if(nearChamberConduit(wx, ch.conduit != null ? Math.max(fl[i], ch.conduit.y0) : fl[i], wz)) continue;
                if(chimneyStart != null && Math.hypot(wx - chimneyStart[0], wz - chimneyStart[2]) < 12) continue;
                double toward = -Math.hypot(wx - tx, wz - tz) * .02;
                if(fl[i] + toward > bestY) {bestY = (int) Math.round(fl[i] + toward);bestI = i;}
            }
            if(bestI < 0) return;
            int sx = bx + bestI % bw, sz = bz + bestI / bw, sy = fl[bestI];
            // "beside the live one": the window room (radius up to 11 * 1.3 + 1) stands clear of the chamber's own conduit, which rises under the crater centre. The target is moved
            // out from the conduit's axis on the side of the gallery's start, to r + 20 (and at least 25 blocks beyond the start), so the gallery climbs away from the conduit and never cuts into it.
            var cd = ch.conduit;
            if(cd != null) {
                int i0 = Math.max(0, Math.min(cd.px.length - 1, yw - cd.y0)), i1 = Math.max(0, Math.min(cd.px.length - 1, yw + 14 - cd.y0));
                double rMax = 0;for(int i = Math.max(0, i0 - 2); i <= i1; i++) rMax = Math.max(rMax, cd.r[i]);
                double ax = cd.px[i0], az = cd.pz[i0];
                double hx = sx + .5 - ax, hz = sz + .5 - az, hl = Math.max(1e-6, Math.hypot(hx, hz));
                double off = Math.max(rMax + 20, hl + 25);
                if(Math.hypot(tx - ax, tz - az) < off) {
                    tx = ax + hx / hl * off;tz = az + hz / hl * off;
                    gT = t.ground((int) Math.floor(tx), (int) Math.floor(tz));
                    yw = gT - WINDOW_COVER - 12;
                }
            }
            double D = Math.hypot(tx - sx, tz - sz);double rise = yw - sy;
            if(rise < 2) return;
            double Lp = Math.max(D * rnd.r(1.2, 1.45), rise / .75);
            if(Lp > 420 || D < 6) return;
            int n = (int) Lp;double psi0 = Math.atan2(tz - sz, tx - sx);
            double Pg = rnd.r(26, 38), M = rnd.r(.035, .05) * Pg / 4, ph = rnd.d();
            double[] lx = new double[n], ly = new double[n], lz = new double[n], wv = new double[n];
            double acc = 0, da = D / (n - 1);
            for(int s = 0; s < n; s++) {
                wv[s] = acc;
                acc += Math.sin(M * tri(s * da / Pg + ph)) * da;
            }
            double endW = wv[n - 1];
            for(int s = 0; s < n; s++) {
                double u = (double) s / (n - 1), sm = smooth(u);
                double w = wv[s] - endW * u;
                lx[s] = sx + .5 + (tx - sx) * u - Math.sin(psi0) * w;lz[s] = sz + .5 + (tz - sz) * u + Math.cos(psi0) * w;
                ly[s] = sy + rise * sm;
            }
            // walls 4 to 8 wide, 8 to 20 tall: the cells are listed first and checked before any is painted
            var galCells = new ArrayList<int[]>();
            for(int s = 0; s < n; s++) {
                double w = 4 + 4 * (.5 + .5 * nz(S ^ 0xA2, s / 12.0, .5, .5)), h = 8 + 12 * (.5 + .5 * nz(S ^ 0xA3, s / 16.0, .5, .5));
                double psi = s + 1 < n ? Math.atan2(lz[s + 1] - lz[s], lx[s + 1] - lx[s]) : Math.atan2(lz[s] - lz[s - 1], lx[s] - lx[s - 1]);
                int fb = (int) Math.round(ly[s]);
                for(double l = -w / 2 - 1; l <= w / 2 + 1; l += .5) {
                    int qx = (int) Math.floor(lx[s] - Math.sin(psi) * l), qz = (int) Math.floor(lz[s] + Math.cos(psi) * l);
                    int cap = t.ground(qx, qz) - WINDOW_COVER;
                    for(int y = fb; y < fb + h; y++) {
                        if(y > cap) break;
                        double e2 = sq(l / (w / 2)) + sq((y - fb - h / 2 + .5) / (h / 2));
                        if(e2 > 1) continue;
                        if(K(qx, y, qz) == Kind.SOLID) galCells.add(new int[]{qx, y, qz});
                    }
                }
            }
            for(var c : galCells) if(!t.inside(c[0], c[2]) || blocked(c[0], c[1], c[2]) || nearChamberConduit(c[0], c[1], c[2])) return;
            for(int s = 0; s < n; s += 2) for(int dy = 0; dy <= 12; dy += 4) for(int l = -4; l <= 4; l += 4) if(blocked((int) Math.floor(lx[s]) + l, (int) Math.floor(ly[s]) + dy, (int) Math.floor(lz[s]) + l)) return;
            // the window room at the far end: a noisy dome with a contained lava pool and 1 to 3 springs falling into it
            int wx0 = (int) Math.floor(lx[n - 1]), wz0 = (int) Math.floor(lz[n - 1]);int wy = (int) Math.round(ly[n - 1]);
            double R0 = rnd.r(8, 11);int H = Math.min(rnd.i(10, 13), t.ground(wx0, wz0) - WINDOW_COVER - wy);
            var winCells = new ArrayList<int[]>();
            if(H >= 7) {
                int rr = (int) Math.ceil(R0 * 1.3) + 1;
                for(int dz = -rr; dz <= rr; dz++) for(int dx = -rr; dx <= rr; dx++) {
                    double th = Math.atan2(dz, dx), Re = R0 * (1 + .2 * nz(S ^ 0xA4, th * 1.5, .5, .5) + .1 * nz(S ^ 0xA5, th * 3, .5, .7));
                    double q = Math.hypot(dx, dz) / Re;if(q >= 1) continue;
                    int hh = (int) Math.round(H * Math.sqrt(Math.max(0, 1 - Math.pow(q, 2.2))));
                    for(int y = wy; y < wy + hh && y <= t.ground(wx0 + dx, wz0 + dz) - WINDOW_COVER; y++) if(K(wx0 + dx, y, wz0 + dz) == Kind.SOLID) winCells.add(new int[]{wx0 + dx, y, wz0 + dz});
                }
                // a room that meets an earlier system or the planet's edge is dropped with its gallery
                for(var c : winCells) if(!t.inside(c[0], c[2]) || blocked(c[0], c[1], c[2]) || nearChamberConduit(c[0], c[1], c[2])) return;
            }
            for(var c : galCells) put(c[0], c[1], c[2], Code.GAL_AIR);
            lines.add(new Line("gallery", lx, ly, lz));
            if(H < 7) return;
            for(var c : winCells) if(K(c[0], c[1], c[2]) == Kind.SOLID) put(c[0], c[1], c[2], Code.WIN_AIR);
            // pool at an azimuth away from the gallery's mouth, near the wall; tried until no neighbour of the lava is open
            double mouth = Math.atan2(lz[Math.max(0, n - 12)] - lz[n - 1], lx[Math.max(0, n - 12)] - lx[n - 1]);
            Set<Long> poolCols = null;double pcx = 0, pcz = 0;
            for(int attempt = 0; attempt < 10 && poolCols == null; attempt++) {
                double az = mouth + Math.PI + rnd.r(-1.2, 1.2), Rw = R0 * (1 + .2 * nz(S ^ 0xA4, az * 1.5, .5, .5) + .1 * nz(S ^ 0xA5, az * 3, .5, .7));
                pcx = wx0 + .5 + Math.cos(az) * (Rw - 3.4);pcz = wz0 + .5 + Math.sin(az) * (Rw - 3.4);double prad = 2.7;
                var cols = new LinkedHashSet<Long>();
                for(int dz = -4; dz <= 4; dz++) for(int dx = -4; dx <= 4; dx++) {
                    int qx = (int) Math.floor(pcx) + dx, qz = (int) Math.floor(pcz) + dz;
                    double dd = Math.hypot(qx + .5 - pcx, qz + .5 - pcz);if(dd > prad * (1 + .2 * nz(S ^ 0xA6, qx, .5, qz))) continue;
                    if(at(qx, wy, qz) != Code.WIN_AIR) continue;
                    cols.add(key(qx, 0, qz));
                }
                if(cols.size() < 6) continue;
                boolean tight = true;
                for(long k : cols) for(int yy = wy - 2; yy <= wy - 1 && tight; yy++) for(var d : N4) {
                    int qx = kx(k) + d[0], qz = kz(k) + d[1];
                    if(!cols.contains(key(qx, 0, qz)) && K(qx, yy, qz) != Kind.SOLID) {tight = false;break;}
                }
                if(tight) poolCols = cols;
            }
            if(poolCols == null) return;
            for(long k : poolCols) {
                int qx = kx(k), qz = kz(k);
                put(qx, wy - 1, qz, Code.WIN_LAVA);put(qx, wy - 2, qz, Code.WIN_LAVA);
            }
            // lip round the pool at the floor level (at least 1 above the lava surface), seal one below
            for(long k : poolCols) for(var d : N4) {
                int qx = kx(k) + d[0], qz = kz(k) + d[1];
                if(poolCols.contains(key(qx, 0, qz))) continue;
                if(at(qx, wy, qz) == Code.WIN_AIR) put(qx, wy, qz, Code.SEAL_RIM);
                for(int y = wy - 2; y <= wy - 1; y++) if(P.get(key(qx, y, qz)) < 0 && base(ch, qx, y, qz) == Kind.SOLID) put(qx, y, qz, Code.SEAL);
            }
            for(long k : poolCols) {int qx = kx(k), qz = kz(k);if(P.get(key(qx, wy - 3, qz)) < 0) put(qx, wy - 3, qz, Code.SEAL);}
            lavaPts.add(new int[]{(int) Math.floor(pcx), wy - 1, (int) Math.floor(pcz), 3});
            winPool = poolCols;winY = wy;
            gallery = true;
            // roof lavacicles over the pool are placed by cicles(); springs by springs(false)
            springs(false);
        }
        Set<Long> winPool;int winY;

        // ------------------------------------------------------------------------------------------------ springs
        /** A lava spring: one source in a wall notch (rock on all 5 of the other sides, open to the room on one), its front cell's column falling
         *  straight to the lake or the window pool with nothing between. */
        boolean trySpring(int fx, int fy, int fz, int dx, int dz, boolean inHall) {
            int wx = fx + dx, wz = fz + dz;
            if(!rock(wx, fy, wz) || !air(fx, fy, fz)) return false;
            if(reserved.contains(key(fx, 0, fz))) return false;
            int solidSides = 0;
            for(var n : N6) {
                int qx = wx + n[0], qy = fy + n[1], qz = wz + n[2];
                if(qx == fx && qy == fy && qz == fz) continue;
                if(K(qx, qy, qz) == Kind.SOLID) solidSides++;
            }
            if(solidSides < 5) return false;
            // the fall: air down to lava
            int y = fy - 1;
            while(y > fy - 60 && air(fx, y, fz) && at(fx, y, fz) != Code.SPRING) y--;
            if(K(fx, y, fz) != Kind.LAVA) return false;
            if(inHall && y != poolY) return false;
            if(!inHall && at(fx, y, fz) != Code.WIN_LAVA) return false;
            put(wx, fy, wz, Code.SPRING);
            for(int yy = y + 1; yy <= fy; yy++) reserved.add(key(fx, 0, fz));
            notches.add(new int[]{wx, fy, wz, fx, fz, y});
            lavaPts.add(new int[]{wx, fy, wz, 1});
            nSprings++;
            return true;
        }
        void springs(boolean hallLake) {
            if(!live) return;
            int want = rnd.i(1, 3), got = 0;
            if(hallLake) {
                for(int attempt = 0; attempt < 400 && got < want; attempt++) {
                    int i = rnd.i(0, hallW - 1);if(!hall(i) || !pool[i]) continue;
                    double psi = rnd.r(0, 6.28);int y = poolY + rnd.i(3, 8);
                    double x = bx + i % bw + .5, z = bz + i / bw + .5;
                    for(int s = 0; s < 60; s++) {
                        x += Math.cos(psi);z += Math.sin(psi);
                        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
                        if(K(ix, y, iz) == Kind.SOLID) {
                            double px = x - Math.cos(psi), pz = z - Math.sin(psi);
                            int fx = (int) Math.floor(px), fz = (int) Math.floor(pz);
                            int dx = ix - fx, dz = iz - fz;
                            if(Math.abs(dx) + Math.abs(dz) != 1) break;
                            boolean far = true;for(var nn : notches) if(Math.hypot(nn[0] - ix, nn[2] - iz) < 7) far = false;
                            if(far && trySpring(fx, y, fz, dx, dz, true)) got++;
                            break;
                        }
                    }
                }
            } else if(winPool != null) {
                for(int attempt = 0; attempt < 200 && got < want; attempt++) {
                    long k = winPool.stream().skip(rnd.i(0, winPool.size() - 1)).findFirst().orElse(0L);
                    int fx = kx(k), fz = kz(k);int y = winY + rnd.i(2, 6);
                    for(var d : N4) if(trySpring(fx, y, fz, d[0], d[1], false)) {got++;break;}
                }
            }
        }

        // ------------------------------------------------------------------------------------------------ dressing
        /** Candidate wall cells: rock with an air neighbour, in the hall (above the lake's seal) or in a fissure. */
        List<long[]> wallCells(int yMax) {
            var out = new ArrayList<long[]>();var seen = new HashSet<Long>();
            for(int i = 0; i < hallW; i++) {
                if(!hall(i)) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                for(int y = Math.max(fl[i], poolY + 1) - 1; y <= Math.min(fr[i] + 1, yMax); y++) {
                    if(y < poolY + 1) continue;
                    scanFaces(wx, y, wz, out, seen);
                }
            }
            return out;
        }
        void scanFaces(int wx, int y, int wz, List<long[]> out, Set<Long> seen) {
            for(var n : N6) {
                int x = wx + n[0], yy = y + n[1], z = wz + n[2];
                if(air(wx, y, wz) && rock(x, yy, z) && seen.add(key(x, yy, z))) out.add(new long[]{x, yy, z});
            }
        }
        /** Every rock cell with an air neighbour among the hall's void and the fissures' (the body's wall faces). */
        List<long[]> faces() {
            var out = new ArrayList<long[]>();var seen = new HashSet<Long>();
            for(int i = 0; i < hallW; i++) {
                if(!hall(i)) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                for(int y = fl[i]; y <= fr[i]; y++) scanFaces(wx, y, wz, out, seen);
                // the floor under the first air cell
            }
            var fissAir = new ArrayList<long[]>();
            for(var kv : fissAirCells()) fissAir.add(kv);
            for(var c : fissAir) scanFaces((int) c[0], (int) c[1], (int) c[2], out, seen);
            return out;
        }
        List<long[]> fissAirCells() {
            var out = new ArrayList<long[]>();
            for(int i = 0; i < P.keys.length; i++) {long k = P.keys[i];if(k != Paint.EMPTY && P.vals[i] == Code.FISS_AIR.ordinal()) out.add(new long[]{kx(k), ky(k), kz(k)});}
            return out;
        }

        /** A vesicle geode (amethyst) or gas pocket (sulfur) breached into the wall at a cell. */
        boolean geodeAt(long[] wall, boolean gas) {
            int x0 = (int) wall[0], y0 = (int) wall[1], z0 = (int) wall[2];
            if(lavaDist(x0, y0, z0) < 5 || reserved.contains(key(x0, 0, z0))) return false;
            // the inward direction: away from the air
            double ix = 0, iy = 0, iz = 0;
            for(int dz = -3; dz <= 3; dz++) for(int dy = -3; dy <= 3; dy++) for(int dx = -3; dx <= 3; dx++) {
                if(K(x0 + dx, y0 + dy, z0 + dz) == Kind.SOLID) {ix += dx;iy += dy;iz += dz;}
            }
            double len = Math.sqrt(ix * ix + iy * iy + iz * iz);if(len < 1) return false;
            ix /= len;iy /= len;iz /= len;
            double rx = rnd.r(1.6, 3.4), ry = rnd.r(1.6, 3.2), rz = rnd.r(1.6, 3.4);
            double depth = Math.min(rx, Math.min(ry, rz)) * .5;
            double cx = x0 + .5 + ix * depth, cy = y0 + .5 + iy * depth, cz = z0 + .5 + iz * depth;
            int R = 5;var cellsE = new ArrayList<int[]>();
            for(int dz = -R; dz <= R; dz++) for(int dy = -R; dy <= R; dy++) for(int dx = -R; dx <= R; dx++) {
                int x = (int) Math.floor(cx) + dx, y = (int) Math.floor(cy) + dy, z = (int) Math.floor(cz) + dz;
                double q = Math.sqrt(sq((x + .5 - cx) / rx) + sq((y + .5 - cy) / ry) + sq((z + .5 - cz) / rz));
                if(q > 1.62 || !rock(x, y, z) || reserved.contains(key(x, 0, z))) continue;
                if(lavaDist(x, y, z) < 4) return false;
                cellsE.add(new int[]{x, y, z, (int) (q * 100)});
            }
            if(cellsE.size() < 14) return false;
            for(var c : cellsE) {
                double q = c[3] / 100.0;
                Code code;
                if(q < .78) code = Code.GEODE_AIR;
                else if(gas) code = q < 1.1 ? Code.GAS_SULFUR : Code.GEODE_BASALT;
                else code = q < 1.0 ? (hu(S ^ 0xB1, c[0], c[1], c[2]) < .06 ? Code.GEODE_BUDDING : Code.GEODE_AMETHYST) : q < 1.28 ? Code.GEODE_CALCITE : Code.GEODE_BASALT;
                put(c[0], c[1], c[2], code);
            }
            // clusters or spikes on the inner wall (air cells of the pocket that touch a lining)
            for(var c : cellsE) {
                if(c[3] / 100.0 >= .78) continue;
                int x = c[0], y = c[1], z = c[2];
                if(gas) {
                    if(hu(S ^ 0xB2, x, y, z) < .28 && at(x, y + 1, z) == Code.GAS_SULFUR) put(x, y, z, Code.SPIKE_DOWN);
                    else if(hu(S ^ 0xB3, x, y, z) < .28 && at(x, y - 1, z) == Code.GAS_SULFUR) put(x, y, z, Code.SPIKE_UP);
                } else {
                    for(var n : N6) if(at(x + n[0], y + n[1], z + n[2]) == Code.GEODE_AMETHYST || at(x + n[0], y + n[1], z + n[2]) == Code.GEODE_BUDDING) {if(hu(S ^ 0xB4, x, y, z) < .3) put(x, y, z, Code.GEODE_CLUSTER);break;}
                }
            }
            if(gas) nGas++;else nGeodes++;
            return true;
        }
        void geodes() {
            var walls = wallCells(topTread + 6);
            // fissure walls too
            var seen = new HashSet<Long>();for(var w : walls) seen.add(key((int) w[0], (int) w[1], (int) w[2]));
            for(var c : fissAirCells()) scanFaces((int) c[0], (int) c[1], (int) c[2], walls, seen);
            if(walls.isEmpty()) return;
            int want = rnd.i(1, 3) * Math.max(1, nFiss) + rnd.i(0, 2);int got = 0;
            for(int attempt = 0; attempt < 400 && got < want; attempt++) {
                var w = walls.get(rnd.i(0, walls.size() - 1));
                boolean gas = rnd.d() < .33;
                if(gas && lavaDist((int) w[0], (int) w[1], (int) w[2]) > WARM) continue;
                if(geodeAt(w, gas)) got++;
            }
        }

        void vents() {
            // steam vents: 2 to 6 per fissure on its floor in the WARM zone, with a sinter apron, sulfur crust and staining
            for(int li = 0; li < lines.size(); li++) {
                var ln = lines.get(li);if(!ln.type().equals("fissure")) continue;
                int want = rnd.i(2, 6), got = 0;
                for(int attempt = 0; attempt < 60 && got < want; attempt++) {
                    int s = rnd.i(4, ln.x().length - 1);
                    int x = (int) Math.floor(ln.x()[s] + rnd.r(-1, 1)), z = (int) Math.floor(ln.z()[s] + rnd.r(-1, 1)), y = (int) ln.y()[s] - 1;
                    if(!rock(x, y, z) || !air(x, y + 1, z) || reserved.contains(key(x, 0, z))) continue;
                    double d = lavaDist(x, y, z);if(d < HOT || d > OUTER) continue;
                    put(x, y, z, Code.VENT);
                    for(int dz = -3; dz <= 3; dz++) for(int dx = -3; dx <= 3; dx++) {
                        if(dx == 0 && dz == 0) continue;
                        int qx = x + dx, qz = z + dz;
                        int fy = y;while(fy > y - 2 && !rock(qx, fy, qz)) fy--;
                        if(!rock(qx, fy, qz) || !air(qx, fy + 1, qz)) continue;
                        double rr = Math.hypot(dx, dz);
                        if(rr <= 1.5) put(qx, fy, qz, hu(S ^ 0xC1, qx, fy, qz) < .5 ? Code.CRUST : Code.SINTER);
                        else if(rr <= 2.3) put(qx, fy, qz, Code.SINTER);
                        else if(hu(S ^ 0xC2, qx, fy, qz) < .45) put(qx, fy, qz, hu(S ^ 0xC3, qx, fy, qz) < .4 ? Code.STAIN_WHITE : hu(S ^ 0xC4, qx, fy, qz) < .5 ? Code.STAIN_YELLOW : Code.STAIN_ORANGE);
                    }
                    if(air(x, y + 2, z) && hu(S ^ 0xC5, x, y, z) < .6) put(x, y + 1, z, Code.SPIKE_UP);
                    got++;nVents++;
                }
            }
        }

        /** Obsidian-rimmed pools on a gentle WARM floor of the hall: a basin 3 to 9 across, 1 to 2 deep; one in three boils. */
        void pools() {
            int want = rnd.i(1, 4), got = 0;
            for(int attempt = 0; attempt < 400 && got < want; attempt++) {
                int i = rnd.i(0, hallW - 1);if(!hall(i) || pool[i]) continue;
                int wx = bx + i % bw, wz = bz + i / bw;int f = fl[i];
                double rad = rnd.r(1.6, 4.4);int depth = rnd.i(1, 2);boolean boil = rnd.d() < .34;
                double d = lavaDist(wx, f, wz);if(d < HOT + 2 || d > WARM) continue;
                int R = (int) Math.ceil(rad) + 1;boolean ok = true;var water = new ArrayList<int[]>();
                for(int dz = -R; dz <= R && ok; dz++) for(int dx = -R; dx <= R; dx++) {
                    if(Math.hypot(dx, dz) > rad * (1 + .15 * nz(S ^ 0xD1, wx + dx, 0.5, wz + dz))) continue;
                    int j = col(wx + dx, wz + dz);
                    if(!hall(j) || pool[j] || fl[j] != f || fr[j] - fl[j] < 5 || nearFall(wx + dx, wz + dz)) {ok = false;break;}
                    water.add(new int[]{wx + dx, wz + dz});
                }
                if(!ok || water.size() < 5) continue;
                var ws = new HashSet<Long>();for(var w : water) ws.add(key(w[0], 0, w[1]));
                // the rim: every dry neighbour must hold the water; a neighbour lower than the pool gets a dam up to it (at most 2)
                var rim = new ArrayList<int[]>();
                for(var w : water) for(var n : N4) {
                    int qx = w[0] + n[0], qz = w[1] + n[1];if(ws.contains(key(qx, 0, qz))) continue;
                    int j = col(qx, qz);
                    if(!hall(j) || pool[j] || f - fl[j] > 2 || nearFall(qx, qz)) {ok = false;break;}
                    rim.add(new int[]{qx, qz});
                }
                if(!ok) continue;
                for(var w : water) {
                    int top = f - 1;
                    for(int y = top; y > top - depth; y--) put(w[0], y, w[1], Code.POOL_WATER);
                    put(w[0], top - depth, w[1], Code.POOL_BASIN);
                }
                for(var q : rim) {
                    int j = col(q[0], q[1]);
                    for(int y = Math.min(fl[j], f - 1 - depth - 1); y <= f - 1; y++) {
                        if(y < f - 1 - depth - 1) continue;
                        if(P.get(key(q[0], y, q[1])) < 0 && K(q[0], y, q[1]) != Kind.LAVA) put(q[0], y, q[1], hu(S ^ 0xD2, q[0], y, q[1]) < .6 ? Code.POOL_BASIN : Code.POOL_RIM);
                    }
                    if(fl[j] < f) fl[j] = f;
                }
                if(boil) {
                    int m = rnd.i(1, 3);
                    for(int k = 0; k < m; k++) {var w = water.get(rnd.i(0, water.size() - 1));put(w[0], f - 1 - depth, w[1], Code.POOL_BOIL);}
                    nBoil++;
                }
                got++;nPools++;
            }
        }
        /** Whether a column lies within 2 of a spring's fall column (no water beside falling lava). */
        boolean nearFall(int x, int z) {
            for(int dz = -2; dz <= 2; dz++) for(int dx = -2; dx <= 2; dx++) if(reserved.contains(key(x + dx, 0, z + dz))) return true;
            return false;
        }

        void colonnades() {
            // cooled-lava columns on the lower shelves' HOT treads, in tight groups, with an entablature band above
            if(nShelves < 2) return;
            int groups = rnd.i(3, 8), g = 0;
            for(int attempt = 0; attempt < 200 && g < groups; attempt++) {
                int i = rnd.i(0, hallW - 1);if(!hall(i) || treadK[i] < 0 || treadK[i] == nShelves - 1) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                if(lavaDist(wx, fl[i], wz) > HOT) continue;
                int made = 0;
                for(int dz = -3; dz <= 3; dz++) for(int dx = -3; dx <= 3; dx++) {
                    int j = col(wx + dx, wz + dz);if(!hall(j) || treadK[j] != treadK[i] || reserved.contains(key(wx + dx, 0, wz + dz))) continue;
                    var pr = ColumnarBasalt.prism(S ^ 0xE1, wx + dx, wz + dz);
                    if(pr.margin() < .35 || hu(S ^ 0xE2, wx + dx, 0, wz + dz) < .2) continue;
                    int h = 2 + (int) (Noise.unit(pr.id()) * 5);
                    if(fr[j] - fl[j] < h + 4 || at(wx + dx, fl[j], wz + dz) != Code.KEEP && at(wx + dx, fl[j], wz + dz).kind != Kind.AIR) continue;
                    // leave the cell next to the next shelf free: a column never stands on the tread's outer cell
                    boolean edge = false;for(var n : N4) {int q = col(wx + dx + n[0], wz + dz + n[1]);if(hall(q) && treadK[q] != treadK[i]) edge = true;}
                    if(edge) continue;
                    for(int y = fl[j]; y < fl[j] + h; y++) put(wx + dx, y, wz + dz, Code.COLUMN);
                    put(wx + dx, fl[j] + h, wz + dz, Code.ENTABLATURE);
                    made++;
                }
                if(made >= 2) {g++;nCols++;}
            }
        }

        void veins() {
            int want = rnd.i(3, 9);if(!live) want = Math.max(1, want / 2);
            var walls = wallCells(poolY + 22);
            var seen = new HashSet<Long>();for(var w : walls) seen.add(key((int) w[0], (int) w[1], (int) w[2]));
            for(var c : fissAirCells()) scanFaces((int) c[0], (int) c[1], (int) c[2], walls, seen);
            var faceSet = new HashSet<Long>();for(var w : walls) faceSet.add(key((int) w[0], (int) w[1], (int) w[2]));
            if(walls.isEmpty()) return;
            int got = 0;
            for(int attempt = 0; attempt < 300 && got < want; attempt++) {
                var w = walls.get(rnd.i(0, walls.size() - 1));
                int x = (int) w[0], y = (int) w[1], z = (int) w[2];
                if(lavaDist(x, y, z) > 20 || lavaDist(x, y, z) < 4 || !rock(x, y, z)) continue;
                double hx = rnd.r(-1, 1), hy = rnd.r(.2, 1), hz = rnd.r(-1, 1);
                int len = rnd.i(22, 46), painted = 0;var visited = new HashSet<Long>();
                var run = new ArrayList<int[]>();
                for(int s = 0; s < len; s++) {
                    boolean broken = nz(S ^ 0xF1, s / 6.0, got, .5) < -.1 + .0;
                    if(!broken) run.add(new int[]{x, y, z});
                    visited.add(key(x, y, z));
                    // next: the face cell in the 26-neighbourhood best aligned with the heading
                    double bestScore = -1e9;int[] nxt = null;
                    for(int dz = -1; dz <= 1; dz++) for(int dy = -1; dy <= 1; dy++) for(int dx = -1; dx <= 1; dx++) {
                        if(dx == 0 && dy == 0 && dz == 0) continue;
                        long k = key(x + dx, y + dy, z + dz);if(!faceSet.contains(k) || visited.contains(k)) continue;
                        double sc = (dx * hx + dy * hy + dz * hz) / Math.sqrt(dx * dx + dy * dy + dz * dz) + .5 * rnd.d();
                        if(sc > bestScore) {bestScore = sc;nxt = new int[]{dx, dy, dz};}
                    }
                    if(nxt == null) break;
                    hx = .7 * hx + .3 * nxt[0];hy = .7 * hy + .3 * nxt[1];hz = .7 * hz + .3 * nxt[2];
                    x += nxt[0];y += nxt[1];z += nxt[2];
                }
                for(var c : run) {
                    if(lavaDist(c[0], c[1], c[2]) < 4 || !rock(c[0], c[1], c[2])) continue;
                    put(c[0], c[1], c[2], Code.VEIN_MAGMA);painted++;
                    if(hu(S ^ 0xF2, c[0], c[1], c[2]) < .5) {
                        // a second cell across the sheet
                        for(var n : N6) if(rock(c[0] + n[0], c[1] + n[1], c[2] + n[2]) && touchesAir(c[0] + n[0], c[1] + n[1], c[2] + n[2])) {put(c[0] + n[0], c[1] + n[1], c[2] + n[2], Code.VEIN_MAGMA);break;}
                    }
                }
                if(painted >= 8) {
                    // chilled margins: the rock round every vein cell
                    for(var c : run) for(var n : N6) if(rock(c[0] + n[0], c[1] + n[1], c[2] + n[2])) put(c[0] + n[0], c[1] + n[1], c[2] + n[2], Code.VEIN_MARGIN);
                    got++;
                }
            }
            nVeins = got;
        }

        void cicles() {
            // lavacicles from the roof over the lake: 2 to 6 per 100 roof cells, never over a shelf path
            for(int i = 0; i < hallW; i++) {
                if(!hall(i) || fr[i] - fl[i] < 6) continue;
                int wx = bx + i % bw, wz = bz + i / bw;
                boolean overLake = false, overPath = false;
                for(int dz = -2; dz <= 2; dz++) for(int dx = -2; dx <= 2; dx++) {int j = col(wx + dx, wz + dz);if(!hall(j)) continue;if(pool[j]) overLake = true;if(treadK[j] >= 0) overPath = true;}
                if(!overLake || overPath || !live) continue;
                if(hu(S ^ 0x1C1, wx, 0, wz) < .04 && at(wx, fr[i], wz) == Code.KEEP && air(wx, fr[i], wz) && !(at(wx, fr[i], wz) == Code.SCAR_AIR)) {put(wx, fr[i], wz, Code.LAVACICLE);nCicles++;}
            }
            if(winPool != null) {
                for(long k : winPool) {
                    int qx = kx(k), qz = kz(k);int top = winY;while(top < winY + 20 && at(qx, top + 1, qz) == Code.WIN_AIR) top++;
                    if(top > winY + 3 && hu(S ^ 0x1C2, qx, 0, qz) < .2) {put(qx, top, qz, Code.LAVACICLE);nCicles++;}
                }
            }
        }

        // ------------------------------------------------------------------------------------------------ pods and diamonds (c.3)
        boolean unsafeNeighbour(int x, int y, int z) {
            for(var n : N6) {
                int qx = x + n[0], qy = y + n[1], qz = z + n[2];
                var c = at(qx, qy, qz);
                if(c.kind == Kind.LAVA || c.magma() || c == Code.SPRING) return true;
                if(c == Code.KEEP) {
                    if(base(ch, qx, qy, qz) == Kind.LAVA) return true;
                    var cc = ch.code(qx, qy, qz);
                    if(cc == MagmaChambers.Code.HOT_WALL_MAGMA || cc == MagmaChambers.Code.SHORE_MAGMA || cc == MagmaChambers.Code.CONDUIT_MAGMA || cc == MagmaChambers.Code.PLUG_MAGMA || cc.lava()) return true;
                }
                if(reserved.contains(key(qx, 0, qz))) return true;
            }
            return false;
        }
        /** Whether an air cell has a walkable floor cell (air over solid, not lava) within 4 steps through air. */
        boolean reachable(int x, int y, int z) {
            var seen = new HashSet<Long>();var cur = new ArrayList<int[]>();cur.add(new int[]{x, y, z});seen.add(key(x, y, z));
            for(int step = 0; step <= 4; step++) {
                var next = new ArrayList<int[]>();
                for(var c : cur) {
                    if(K(c[0], c[1] - 1, c[2]) == Kind.SOLID && K(c[0], c[1] + 1, c[2]) == Kind.AIR) return true;
                    for(var n : N6) {
                        int qx = c[0] + n[0], qy = c[1] + n[1], qz = c[2] + n[2];
                        if(K(qx, qy, qz) == Kind.AIR && seen.add(key(qx, qy, qz))) next.add(new int[]{qx, qy, qz});
                    }
                }
                cur = next;
            }
            return false;
        }

        void pods() {
            var faces = faces();
            nFaces = faces.size();
            if(faces.isEmpty()) return;
            double target = factor * VANILLA_VISIBLE * nFaces / 1000.0 * rnd.r(.92, 1.08);
            int capVisible = (int) Math.ceil(2.0 * VANILLA_VISIBLE * nFaces / 1000.0);
            int hallTop = topTread + 3;
            int carryCounter = rnd.i(0, 2);
            int visible = 0, buried = 0, attempts = 0;
            var diamondCells = new ArrayList<int[]>();
            while(visible < Math.round(target) && attempts < 3000) {
                attempts++;
                var f = faces.get(rnd.i(0, faces.size() - 1));
                int x = (int) f[0], y = (int) f[1], z = (int) f[2];
                if(!rock(x, y, z)) continue;
                boolean inHall = ch.inBox(x, z) && y >= ch.floorMin - 1 && y <= ch.roofMax + 1;
                if(inHall && y > hallTop) continue;
                if(y < poolY + 3 && inHall) continue;
                double d = lavaDist(x, y, z);if(d >= WARM - 4 || d < rules.lavaMin()) continue;
                // the pod: 2 to 3 offset lumps, set into the wall
                var pod = new LinkedHashSet<Long>();
                int lumps = rnd.i(2, 3);
                for(int l = 0; l < lumps; l++) {
                    double lx = x + .5 + rnd.r(-1.6, 1.6), ly = y + .5 + rnd.r(-1.6, 1.6), lz = z + .5 + rnd.r(-1.6, 1.6), lr = rnd.r(.9, 1.5);
                    for(int dz = -2; dz <= 2; dz++) for(int dy = -2; dy <= 2; dy++) for(int dx = -2; dx <= 2; dx++) {
                        int qx = x + dx, qy = y + dy, qz = z + dz;
                        if(sq(qx + .5 - lx) + sq(qy + .5 - ly) + sq(qz + .5 - lz) <= lr * lr && rock(qx, qy, qz)) pod.add(key(qx, qy, qz));
                    }
                }
                pod.add(key(x, y, z));
                if(pod.size() < 4 || pod.size() > 14) continue;
                int exposed = 0;
                for(long k : pod) if(touchesAir(kx(k), ky(k), kz(k))) exposed++;
                double share = (double) exposed / pod.size();
                if(share < .30 || share > .60) continue;
                // the rind: one cell round the buried side
                var rind = new LinkedHashSet<Long>();
                boolean bad = false;
                for(long k : pod) {
                    int qx = kx(k), qy = ky(k), qz = kz(k);
                    if(lavaDist(qx, qy, qz) < rules.lavaMin() - 1) {bad = true;break;}
                    for(var n : N6) {
                        long kk = key(qx + n[0], qy + n[1], qz + n[2]);
                        if(!pod.contains(kk) && rock(qx + n[0], qy + n[1], qz + n[2])) rind.add(kk);
                    }
                }
                if(bad) continue;
                boolean carries = (nPods + carryCounter) % 3 != 0;
                var vis = new ArrayList<Long>();var bur = new ArrayList<Long>();
                for(long k : rind) {
                    int qx = kx(k), qy = ky(k), qz = kz(k);
                    if(rules.unsafeFilter() && unsafeNeighbour(qx, qy, qz) || lavaDist(qx, qy, qz) < rules.lavaMin() - 1) continue;
                    if(touchesAir(qx, qy, qz)) {
                        // the visible one must be seen from a walkable floor within 4 blocks
                        boolean seenFrom = false;
                        for(var n : N6) if(K(qx + n[0], qy + n[1], qz + n[2]) == Kind.AIR && reachable(qx + n[0], qy + n[1], qz + n[2])) {seenFrom = true;break;}
                        if(seenFrom) vis.add(k);
                    } else bur.add(k);
                }
                for(long k : pod) put(kx(k), ky(k), kz(k), Code.XENOLITH);
                for(long k : rind) put(kx(k), ky(k), kz(k), Code.RIND);
                nPods++;
                if(!carries) continue;
                nCarry++;
                int wantVis = Math.min(rnd.i(1, 3), vis.size());
                int allowBur = (int) Math.floor(1.5 * (visible + wantVis)) - buried;
                int wantBur = Math.max(0, Math.min(Math.min(rnd.i(0, 3), bur.size()), allowBur));
                Collections.shuffle(vis, new java.util.Random(rnd.s));rnd.d();
                Collections.shuffle(bur, new java.util.Random(rnd.s));rnd.d();
                var mine = new ArrayList<Long>();
                int vv = 0, bb = 0;
                for(long k : vis) if(vv < wantVis && groupOk(mine, k)) {mine.add(k);vv++;}
                for(long k : bur) if(bb < wantBur && vv + bb < 5 && groupOk(mine, k)) {mine.add(k);bb++;}
                for(long k : mine) put(kx(k), ky(k), kz(k), Code.DIAMOND);
                for(long k : mine) diamondCells.add(new int[]{kx(k), ky(k), kz(k)});
                visible += vv;buried += bb;
            }
            rawVisible = visible;
            // the caps: at most 2.0x the vanilla visible rate (rounded up), buried at most 1.5x visible, at most 48 in all
            int total = diamondCells.size();
            for(int idx = diamondCells.size() - 1; idx >= 0; idx--) {
                var c = diamondCells.get(idx);boolean vis = touchesAir(c[0], c[1], c[2]);
                if(vis && visible > capVisible || !vis && buried > Math.floor(1.5 * Math.min(visible, capVisible)) || total > MAX_DIAMONDS) {
                    put(c[0], c[1], c[2], Code.RIND);total--;trimmed++;if(vis) visible--;else buried--;
                }
            }
            nVis = 0;nBur = 0;
            for(int i = 0; i < P.keys.length; i++) {
                long k = P.keys[i];
                if(k != Paint.EMPTY && P.vals[i] == Code.DIAMOND.ordinal()) {if(touchesAir(kx(k), ky(k), kz(k))) nVis++;else nBur++;}
            }
        }
        /** No 6-connected group of diamonds over 3. */
        boolean groupOk(List<Long> mine, long k) {
            var group = new HashSet<Long>();group.add(k);
            var front = new ArrayDeque<Long>();front.add(k);
            while(!front.isEmpty()) {
                long c = front.poll();
                for(var n : N6) {long q = key(kx(c) + n[0], ky(c) + n[1], kz(c) + n[2]);if(mine.contains(q) && group.add(q)) front.add(q);}
            }
            return group.size() <= 3;
        }

        // ------------------------------------------------------------------------------------------------ finish
        Body finish() {
            // the 3-block shell round the carved voids (the world's own rock, owned)
            var frontier = new ArrayList<Long>();
            for(int i = 0; i < P.keys.length; i++) {long k = P.keys[i];if(k != Paint.EMPTY && isAdded(CODES[P.vals[i]]) && CODES[P.vals[i]] != Code.WIN_LAVA) frontier.add(k);}
            for(int layer = 0; layer < 3; layer++) {
                var next = new ArrayList<Long>();
                for(long k : frontier) for(var n : N6) {
                    int x = kx(k) + n[0], y = ky(k) + n[1], z = kz(k) + n[2];
                    // never into open air: base() knows nothing of the ground, so without this clause the shell round the chimney's top cells was coded above the surface (a floating lid)
                    if(y <= t.ground(x, z) && P.get(key(x, y, z)) < 0 && base(ch, x, y, z) == Kind.SOLID) {P.put(key(x, y, z), Code.SHELL.ordinal());next.add(key(x, y, z));}
                }
                frontier = next;
            }
            int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
            for(int i = 0; i < P.keys.length; i++) {
                long k = P.keys[i];if(k == Paint.EMPTY) continue;
                x0 = Math.min(x0, kx(k));x1 = Math.max(x1, kx(k));y0 = Math.min(y0, ky(k));y1 = Math.max(y1, ky(k));z0 = Math.min(z0, kz(k));z1 = Math.max(z1, kz(k));
            }
            // bucket by chunk
            var tmp = new HashMap<Long, long[]>();var cnt = new HashMap<Long, Integer>();
            for(int i = 0; i < P.keys.length; i++) {
                long k = P.keys[i];if(k == Paint.EMPTY) continue;
                long ck = CaveRegistry.chunk(Math.floorDiv(kx(k), 16), Math.floorDiv(kz(k), 16));
                int n = cnt.merge(ck, 1, Integer::sum);
                long[] a = tmp.get(ck);
                if(a == null || n > a.length) {a = a == null ? new long[256] : Arrays.copyOf(a, a.length * 2);tmp.put(ck, a);}
                a[n - 1] = ((long) (((ky(k) - y0) * 16 + (kz(k) & 15)) * 16 + (kx(k) & 15)) << 8) | (P.vals[i] & 0xFF);
            }
            var cells = new HashMap<Long, Cells>();
            for(var en : tmp.entrySet()) {
                int n = cnt.get(en.getKey());long[] a = Arrays.copyOf(en.getValue(), n);Arrays.sort(a);
                int[] idx = new int[n];byte[] val = new byte[n];
                for(int i = 0; i < n; i++) {idx[i] = (int) (a[i] >> 8);val[i] = (byte) (a[i] & 0xFF);}
                cells.put(en.getKey(), new Cells(idx, val));
            }
            int pad = 2;
            var census = new Census(nShelves, treadCols, nPillars, nFiss, nVeins, nPools, nBoil, nGeodes, nGas, nSprings, nVents, nCols, nCicles, nPods, nCarry, nFaces, nVis, nBur, gallery, fissCells, rawVisible, trimmed);
            var fallCols = new HashSet<Long>(reserved);
            return new Body(ch.id, ch, live, lake != null, S, new int[]{x0 - pad, x1 + pad, y0, y1, z0 - pad, z1 + pad}, List.copyOf(lines), census, List.copyOf(lavaPts), dField, dx0, dz0, dw, dh, cells, fallCols, List.copyOf(notches));
        }
    }

    // ---------------------------------------------------------------------------------------------------------- planet
    private final Map<Integer, Planned> planned = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, List<Body>> byChunk = new java.util.concurrent.ConcurrentHashMap<>();

    public static VolcanicDepths of(PlanetModel model) {
        var held = model.derived(VolcanicDepths.class);return held != null ? held : model.derive(VolcanicDepths.class, new VolcanicDepths(model));
    }
    /** Whether an edifice's static activity gives it a hall: ACTIVE, or DORMANT from {@link #RESTLESS_YOUTH} (never the clock). */
    static boolean qualifies(Volcanoes.Edifice e) {
        var act = VolcanoClock.activity(e.kind(), e.youth());
        return act == VolcanoClock.Activity.ACTIVE || act == VolcanoClock.Activity.DORMANT && e.youth() >= RESTLESS_YOUTH;
    }
    private static boolean reaches(Volcanoes.Edifice e, int minX, int minZ) {
        return minX + 15 >= e.x() - REACH && minX <= e.x() + REACH && minZ + 15 >= e.z() - REACH && minZ <= e.z() + REACH;
    }
    /** Cheap gate: whether any qualifying edifice lies within reach of the block (a surface query never builds the model). */
    public static boolean mayTouch(PlanetModel model, int x, int z) {
        for(var en : MagmaChambers.of(model).entries()) if(qualifies(en.edifice()) && reaches(en.edifice(), x, z)) return true;
        return false;
    }
    /** The chamber entries whose edifice qualifies for a hall (the planner has not run on them yet): what {@code /planet locate volcanic_depths} lists. */
    public List<MagmaChambers.Entry> entries() {
        var out = new ArrayList<MagmaChambers.Entry>();
        for(var en : MagmaChambers.of(model).entries()) if(qualifies(en.edifice())) out.add(en);
        return out;
    }
    /** The plan of one qualifying entry (built on first ask): its body, or why it has none. */
    public Planned planOf(MagmaChambers.Entry en) {
        var held = planned.get(en.id());if(held != null) return held;
        synchronized(this) {
            held = planned.get(en.id());if(held != null) return held;
            Planned made;
            var cp = MagmaChambers.of(model).planOf(en);
            if(cp.body() == null || !qualifies(en.edifice())) made = new Planned(null, Reason.COLD);
            else {
                var terrain = MagmaChambers.terrainOf(model);
                var lake = model.volcanoes.lavaLake(en.edifice(), (x, z) -> terrain.ground((int) Math.floor(x), (int) Math.floor(z)));
                made = plan(terrain, cp.body(), en.edifice(), lake, occupiedFor(en.id()), model.seed);
            }
            publish(en.id(), made);
            return made;
        }
    }
    /** Index the body by chunk FIRST and publish into {@code planned} LAST: {@link #planOf} and {@link #nearChunk} read {@code planned} without the lock, so a plan visible there must
     *  already be in {@code byChunk}, or a second worker reads {@code List.of()} for a chunk the first is still indexing and the chunk is left undressed (a seam that depends on thread timing). */
    void publish(int id, Planned made) {
        if(made.body() != null) for(long c : made.body().chunks()) byChunk.merge(c, List.of(made.body()), (a, b) -> {var l = new ArrayList<>(a);l.addAll(b);l.sort(Comparator.comparingInt(x -> x.id));return List.copyOf(l);});
        planned.put(id, made);
    }
    /** Test seam: the plan published for an id, or null (the lock-free read {@link #planOf} makes first). */
    Planned publishedPlan(int id) {return planned.get(id);}
    /** Test seam: the bodies indexed for a chunk, or null. */
    List<Body> indexedBodies(long chunk) {return byChunk.get(chunk);}
    /** The earlier volcanic BUILD systems (and the other chambers) as an occupancy test: tubes, inflation lenses, collapse pits, steam caves, fumarole ice caves. */
    private Occupied occupiedFor(int edifice) {
        var reg = CaveRegistry.of(model);
        var types = List.of(CaveRegistry.Type.LAVA_TUBE, CaveRegistry.Type.LAVA_INFLATION, CaveRegistry.Type.LAVA_COLLAPSE_PIT, CaveRegistry.Type.STEAM_CAVE, CaveRegistry.Type.FUMAROLE_ICE_CAVE);
        var memo = new HashMap<Long, List<CaveRegistry.System>>();
        return (x, y, z) -> {
            int cx = Math.floorDiv(x, 16) * 16, cz = Math.floorDiv(z, 16) * 16;
            var list = memo.computeIfAbsent(CaveRegistry.chunk(cx >> 4, cz >> 4), k -> {
                var out = new ArrayList<CaveRegistry.System>();
                for(var ty : types) {var sys = reg.system(ty);if(sys.touches(cx, cz)) out.add(sys);}
                return out;
            });
            for(var sys : list) if(sys.owns(x, y, z)) return true;
            var mc = MagmaChambers.of(model);
            if(mc.mayTouch(cx, cz)) for(var b : mc.nearChunk(cx, cz)) if(b.edifice != edifice && b.code(x, y, z) != MagmaChambers.Code.KEEP) return true;
            return false;
        };
    }
    /** Bodies that may touch the chunk (plans the qualifying edifices within reach on first touch). */
    public List<Body> nearChunk(int minX, int minZ) {
        for(var en : MagmaChambers.of(model).entries()) if(qualifies(en.edifice()) && reaches(en.edifice(), minX, minZ)) planOf(en);
        var v = byChunk.get(CaveRegistry.chunk(Math.floorDiv(minX, 16), Math.floorDiv(minZ, 16)));
        return v == null ? List.of() : v;
    }
    public boolean touches(int minX, int minZ) {return !nearChunk(minX, minZ).isEmpty();}
    public boolean claims(int x, int y, int z) {
        for(var b : nearChunk(Math.floorDiv(x, 16) * 16, Math.floorDiv(z, 16) * 16)) if(b.claims(x, y, z)) return true;
        return false;
    }
    public boolean owns(int x, int y, int z) {
        for(var b : nearChunk(Math.floorDiv(x, 16) * 16, Math.floorDiv(z, 16) * 16)) if(b.owns(x, y, z)) return true;
        return false;
    }
    public int[] hollowSpans(int x, int z) {
        var spans = new ArrayList<int[]>();
        for(var b : nearChunk(Math.floorDiv(x, 16) * 16, Math.floorDiv(z, 16) * 16)) {int[] s = b.hollowSpans(x, z);for(int i = 0; i < s.length; i += 2) spans.add(new int[]{s[i], s[i + 1]});}
        if(spans.isEmpty()) return CaveRegistry.EMPTY;
        spans.sort(Comparator.comparingInt(s -> s[0]));
        var out = new ArrayList<int[]>();
        for(var s : spans) {if(!out.isEmpty() && s[0] <= out.getLast()[1] + 1) out.getLast()[1] = Math.max(out.getLast()[1], s[1]);else out.add(s.clone());}
        int[] flat = new int[out.size() * 2];
        for(int i = 0; i < out.size(); i++) {flat[2 * i] = out.get(i)[0];flat[2 * i + 1] = out.get(i)[1];}
        return flat;
    }
    /** Every body of the planet. Plans every qualifying entry: reports and tests, never generation. */
    public List<Body> bodies() {
        var out = new ArrayList<Body>();
        for(var en : MagmaChambers.of(model).entries()) if(qualifies(en.edifice())) {var p = planOf(en);if(p.body() != null) out.add(p.body());}
        out.sort(Comparator.comparingInt(b -> b.id));
        return out;
    }
    /** The census over the whole planet (builds every body). */
    public String census() {
        int qual = 0, bodies = 0, noEntrance = 0, fiss = 0, galleries = 0, pods = 0, vis = 0, faces = 0;
        for(var en : MagmaChambers.of(model).entries()) {
            if(!qualifies(en.edifice())) continue;qual++;
            var p = planOf(en);
            if(p.body() != null) {bodies++;var c = p.body().census;fiss += c.fissures();if(c.gallery()) galleries++;pods += c.pods();vis += c.visible();faces += c.faces();}
            else if(p.reason() == Reason.NO_ENTRANCE) noEntrance++;
        }
        return "VOLCANIC DEPTHS qualifying=" + qual + " bodies=" + bodies + " NO_ENTRANCE=" + noEntrance + " fissures=" + fiss + " galleries=" + galleries + " pods=" + pods + " visibleDiamonds=" + vis
                + " faces=" + faces + String.format(" visiblePer1000=%.3f", faces == 0 ? 0 : 1000.0 * vis / faces);
    }
}
