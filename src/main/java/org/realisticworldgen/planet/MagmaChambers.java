package org.realisticworldgen.planet;

import java.lang.ref.WeakReference;
import java.util.*;

/** VOLCANO ARCS AND MAGMA CHAMBERS (design VC.3.2, card VC-3): the MODEL of the magma chamber under every edifice that has a
 *  {@link MagmaReservoir}. PURE and blockless: a body is planned from a {@link Terrain} (ground height per column, whether the
 *  column is under water, the host rock's resistance), the edifice and a few sites, and answers {@link Code}s per block. The
 *  generator card (VC-4) maps the codes to the vanilla blocks of the design's binding block map.
 *
 *  <p>What a body is. A lens-shaped hollow under the cone, never a solid of revolution: an outline that is {@code 1 + .16 n1 + .07 n2}
 *  round (3 and 7 lobes), displaced by a plan noise so the walls bulge, one to three satellite lenses joined by necks, small
 *  alcoves in the wall, a roof with cupolas (higher in strong rock) and, in weak bedded rock, stoped in 3-block terraces. Above
 *  the pool the hollow is air; an ACTIVE chamber holds a lava pool at a static level ({@link MagmaReservoir#meltShare}), sealed on
 *  every side; a DORMANT one holds a frozen lake. From the highest cupola a winding conduit climbs to a plug under the crater
 *  (never open to the surface). A SHIELD or FIELD may also have a walkable dike up to the lava tubes' vent.
 *
 *  <p>Determinism. {@link #plan} is a pure function of (terrain, model seed, edifice, sites). {@link Body#codes} is a pure function of
 *  the body and the chunk position (the arrays are computed once from the plan; the chunk's blocks are computed from absolute
 *  block positions with a margin, so two chunks agree on the cells they share, in any order or thread). */
public final class MagmaChambers {
    /** What a block of the chamber family is. {@code KEEP} leaves the world's own block. */
    public enum Code {
        KEEP, AIR, POOL, RAFT, CONDUIT_LAVA,
        SEAL_INNER, SEAL_OUTER, RIM, SHORE_FLOOR, SHORE_OBSIDIAN, SHORE_MAGMA,
        HOT_WALL_MAGMA, HOT_WALL_STONE, MID_WALL_BASALT, MID_WALL_SMOOTH, ROOF_STONE, ROOF_BASALT, ROOF_SULFUR,
        SPIKE_DOWN_BASE, SPIKE_DOWN_MIDDLE, SPIKE_DOWN_FRUSTUM, SPIKE_DOWN_TIP,
        SPIKE_UP_BASE, SPIKE_UP_MIDDLE, SPIKE_UP_FRUSTUM, SPIKE_UP_TIP,
        HALO_TUFF, HALO_CALCITE, THROAT_SULFUR,
        FROZEN_TOP, FROZEN_BODY, SINTER,
        PLUG_ROCK, PLUG_CORE, PLUG_MAGMA,
        CONDUIT_BASALT, CONDUIT_BLACKSTONE, CONDUIT_MAGMA,
        DIKE_FLOOR, DIKE_WALL;
        /** Void a body made: air, or fluid standing in it. */
        public boolean hollow() {return this == AIR || this == POOL || this == CONDUIT_LAVA;}
        public boolean lava() {return this == POOL || this == CONDUIT_LAVA;}
        public boolean spike() {return ordinal() >= SPIKE_DOWN_BASE.ordinal() && ordinal() <= SPIKE_UP_TIP.ordinal();}
    }
    static final Code[] CODES = Code.values();

    /** The ground a chamber is cut in. {@code ground}: the top solid block + 1 (the model's {@code top(sea)}). */
    public interface Terrain {
        int ground(int x, int z);
        /** Whether the column is under water (sea or lake): the conduit's plug is then deeper. */
        default boolean wet(int x, int z) {return false;}
        /** Host rock resistance 0..1 ({@link RockStrength}); under .5 the roof is stoped in bedding terraces. */
        default double rock(int x, int z) {return .6;}
        /** False where the column is near a cube face seam or the planet's bounded edge. */
        default boolean inside(int x, int z) {return true;}
    }
    /** Where the chamber sits and where the conduit goes: the cone's apex and the vent column it climbs to. */
    public record Site(double apexX, double apexZ, double ventX, double ventZ) {}
    /** The start of the lava tubes' trunk of this edifice (column and floor y), or none. */
    public record TubeVent(int x, int z, int floor) {}
    /** Why an edifice has no body (the census). */
    public enum Reason {BODY, NONE, ROOM, VOLUME, SEAM}
    public record Planned(Body body, Reason reason) {}

    // ---------------------------------------------------------------------------------------------------------- numbers
    /** Solid blocks between the highest air and the ground above it, in every column of the chamber (not the conduit). */
    public static final int MIN_COVER = 24;
    /** The planet's lowest block is -64; the floor of a chamber stays 12 above it. */
    public static final int WORLD_MIN_Y = -64, FLOOR_MIN = WORLD_MIN_Y + 12;
    public static final int MAX_HOLLOW = 160000, MAX_SPAN = 128, MAX_HEIGHT = 80;
    /** The pool's surface is at least this far under the roof, in every pool column. */
    public static final int POOL_HEADROOM = 6;
    /** Shell, seal and halo margins of a chunk's working array. */
    static final int PAD = 6;
    static final double N1 = .16, N2 = .07, DISP = .14, TILT = .06, CUPOLA = 6;
    static final long SALT = 0x3A97_C4A4_BE21L;
    private static final double LAVA_DEPTH = 10;

    private static double h(long s, int k) {return Noise.unit(Noise.mix(s ^ (k * 0x9E3779B97F4A7C15L)));}
    private static double n(long s, double x, double y, double z) {return Noise.clamp(1.6 * Noise.value(s, x, y, z), -1, 1);}
    static long pack(int x, int z) {return (long) x << 32 ^ (z & 0xFFFFFFFFL);}

    // ---------------------------------------------------------------------------------------------------------- lenses
    /** One lens of the hollow in plan: its own frame, outline and vertical profile. y0 is the melt line at its centre. */
    static final class Lens {
        final double cx, cz, cos, sin, a, b, y0, uc, lc, pr, cupAmp;
        final long seed;final boolean outline, terrace;final double p1, p2;
        Lens(long seed, double cx, double cz, double bearing, double a, double b, double y0, double T, double sil, double cupAmp, boolean outline, boolean terrace) {
            this.seed = seed;this.cx = cx;this.cz = cz;cos = Math.cos(bearing);sin = Math.sin(bearing);this.a = a;this.b = b;this.y0 = y0;
            uc = T * (.55 + .2 * sil);lc = T * (.45 - .2 * sil);pr = 1.6 + 1.6 * sil;this.cupAmp = cupAmp;this.outline = outline;this.terrace = terrace;
            p1 = 2 * Math.PI * h(seed, 91);p2 = 2 * Math.PI * h(seed, 92);
        }
        double reachRadius() {return Math.max(a, b) * (outline ? 1.45 : 1.2);}
        /** out = {lo, hi, cupola}: false outside the lens. */
        boolean at(int x, int z, int[] out) {
            double dx = x + .5 - cx, dz = z + .5 - cz, xi = dx * cos + dz * sin, eta = -dx * sin + dz * cos;
            double q0 = Math.hypot(xi / a, eta / b);
            if(q0 > 1.5) return false;
            double qx = xi / a + (outline ? DISP * n(seed ^ 0xD1, x / 13.0, .5, z / 13.0) : 0), qz = eta / b + (outline ? DISP * n(seed ^ 0xD2, x / 13.0, .5, z / 13.0) : 0);
            double th = Math.atan2(qz, qx);
            double R = outline ? 1 + N1 * Math.cos(3 * th + p1) * (1 + .3 * n(seed ^ 0xD3, th, .5, .5)) + N2 * Math.cos(7 * th + p2) : 1;
            double q = Math.hypot(qx, qz) / R;
            if(q >= 1) return false;
            double y0e = y0 + TILT * xi;
            double U = uc * Math.sqrt(1 - Math.pow(q, pr));
            double cup = cupAmp * Math.max(0, Noise.clamp(3.0 * Noise.value(seed ^ 0xC3, x / 11.0, .5, z / 11.0), -1, 1) - .35) / .65 * (1 - q);
            if(terrace && U >= 1.5) {
                double w = 1.5 + 1.5 * n(seed ^ 0xE5, x / 23.0, .5, z / 23.0);
                U = Math.max(1, Math.floor((U + w) / 3) * 3 - w);
            }
            double L = lc * Math.pow(1 - q * q, .7) * (.7 + .3 * (.5 + .5 * n(seed ^ 0xF4, x / 17.0, .5, z / 17.0)));
            int hi = (int) Math.floor(y0e + U + cup), lo = (int) Math.ceil(y0e - L);
            if(hi - lo < 1) return false;
            out[0] = lo;out[1] = hi;out[2] = (int) Math.round(cup);
            return true;
        }
    }

    /** Chunks of codes held across ALL bodies: one shared LRU, so memory stays flat as the player travels. */
    static final int CODES_CACHE_CHUNKS = 192;
    // One stable reference per body gives the key identity even after collection. The global LRU
    // must not keep a previous save's plan arrays or chunk buffers alive on an idle worker.
    private record CodesKey(WeakReference<Body> owner, long chunk) {}
    private static final Map<CodesKey, WeakReference<Codes>> CODES_CACHE = new LinkedHashMap<>(256, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<CodesKey, WeakReference<Codes>> e) {
            if(size() <= CODES_CACHE_CHUNKS) return false;
            var owner = e.getKey().owner().get();
            if(owner != null) owner.cachedCodes.remove(e.getValue().get());
            return true;
        }
    };
    private static Codes cached(CodesKey key) {
        var ref = CODES_CACHE.get(key);
        return ref == null ? null : ref.get();
    }
    /** Entries now held by the shared cache (tests). */
    static int cachedChunks() {synchronized(CODES_CACHE) {return CODES_CACHE.size();}}

    // ---------------------------------------------------------------------------------------------------------- the body
    /** One planned chamber. All arrays are indexed over the chamber's plan box. */
    public static final class Body {
        public final int id, edifice;
        public final Volcanoes.Kind kind;
        public final boolean active;
        /** Centre of the main lens, its semi-axes and bearing, thickness, silica (the plan's parameters). */
        public final double cx, cz, a, b, bearing, thickness, silica;
        /** The melt line at the centre, the lowest floor, the pool's surface (MIN_VALUE if none), the highest air. */
        public final int meltY, floorMin, poolY, roofMax;
        public final int satellites;
        /** The chamber's plan box (columns, inclusive) and the box of everything (conduit, dike), plus seal and halo. */
        public final int boxMinX, boxMaxX, boxMinZ, boxMaxZ;
        public final int minX, maxX, minZ, maxZ, minY, maxY;
        public final int hollowCells, poolColumns, columns;
        /** True when the plug is lava under a lava lake summit; the crater floor above the conduit. */
        public final int ventX, ventZ, ventGround, plugDepth;
        public final Conduit conduit;
        public final Dike dike;
        /** Why the dike is absent (null if present or not applicable): NO_TUBE_REACH, NO_ROOM. */
        public final String dikeReason;
        final int bw, bh;final int[] lo, hi, ground;final byte[] cup;
        /** The cupola height from which a roof cell is sulfur: the top tenth of the cupola cells (never under 3). */
        final int sulfurMin;
        final long seed;final boolean weak;
        Body(int id, int edifice, Volcanoes.Kind kind, boolean active, double cx, double cz, double a, double b, double bearing, double thickness, double silica, int meltY, int floorMin, int poolY, int roofMax,
             int satellites, int boxMinX, int boxMinZ, int bw, int bh, int[] lo, int[] hi, int[] ground, byte[] cup, long seed, boolean weak, int hollowCells, int poolColumns, int columns,
             int ventX, int ventZ, int ventGround, int plugDepth, Conduit conduit, Dike dike, String dikeReason) {
            this.id = id;this.edifice = edifice;this.kind = kind;this.active = active;this.cx = cx;this.cz = cz;this.a = a;this.b = b;this.bearing = bearing;this.thickness = thickness;this.silica = silica;
            this.meltY = meltY;this.floorMin = floorMin;this.poolY = poolY;this.roofMax = roofMax;this.satellites = satellites;
            this.boxMinX = boxMinX;this.boxMinZ = boxMinZ;this.bw = bw;this.bh = bh;boxMaxX = boxMinX + bw - 1;boxMaxZ = boxMinZ + bh - 1;
            this.lo = lo;this.hi = hi;this.ground = ground;this.cup = cup;this.seed = seed;this.weak = weak;this.hollowCells = hollowCells;this.poolColumns = poolColumns;this.columns = columns;
            this.ventX = ventX;this.ventZ = ventZ;this.ventGround = ventGround;this.plugDepth = plugDepth;this.conduit = conduit;this.dike = dike;this.dikeReason = dikeReason;
            var cups = new ArrayList<Integer>();
            for(int i = 0; i < lo.length; i++) if(lo[i] != Integer.MIN_VALUE && cup[i] >= 3) cups.add((int) cup[i]);
            Collections.sort(cups);
            sulfurMin = cups.isEmpty() ? 3 : Math.max(3, cups.get((int) (cups.size() * .9)));
            int x0 = boxMinX, x1 = boxMaxX, z0 = boxMinZ, z1 = boxMaxZ, y0 = floorMin - 1, y1 = roofMax + 1;
            if(conduit != null) {
                x0 = Math.min(x0, conduit.minX);x1 = Math.max(x1, conduit.maxX);z0 = Math.min(z0, conduit.minZ);z1 = Math.max(z1, conduit.maxZ);y1 = Math.max(y1, ventGround);
            }
            if(dike != null) {x0 = Math.min(x0, dike.minX);x1 = Math.max(x1, dike.maxX);z0 = Math.min(z0, dike.minZ);z1 = Math.max(z1, dike.maxZ);y0 = Math.min(y0, dike.minY);y1 = Math.max(y1, dike.maxY + 1);}
            minX = x0 - PAD;maxX = x1 + PAD;minZ = z0 - PAD;maxZ = z1 + PAD;minY = y0 - PAD;maxY = y1 + PAD;
        }
        int idx(int x, int z) {return (z - boxMinZ) * bw + (x - boxMinX);}
        boolean inBox(int x, int z) {return x >= boxMinX && x <= boxMaxX && z >= boxMinZ && z <= boxMaxZ;}
        /** Lowest and highest hollow y of the chamber's column (MIN_VALUE where none). */
        public int floor(int x, int z) {return inBox(x, z) && lo[idx(x, z)] != Integer.MIN_VALUE ? lo[idx(x, z)] : Integer.MIN_VALUE;}
        public int roof(int x, int z) {return inBox(x, z) && lo[idx(x, z)] != Integer.MIN_VALUE ? hi[idx(x, z)] : Integer.MIN_VALUE;}
        /** Solid blocks between the chamber's highest air in a column and the ground, or MIN_VALUE where there is no chamber air. */
        public int cover(int x, int z) {return roof(x, z) == Integer.MIN_VALUE ? Integer.MIN_VALUE : ground[idx(x, z)] - 1 - hi[idx(x, z)];}
        public boolean chamberColumn(int x, int z) {return inBox(x, z) && lo[idx(x, z)] != Integer.MIN_VALUE;}
        public int volume() {return hollowCells;}
        public Set<Long> chunks() {
            var out = new HashSet<Long>();
            for(int cz = Math.floorDiv(minZ, 16); cz <= Math.floorDiv(maxZ, 16); cz++) for(int cx = Math.floorDiv(minX, 16); cx <= Math.floorDiv(maxX, 16); cx++)
                if(mayHold(cx * 16, cz * 16)) out.add(CaveRegistry.chunk(cx, cz));
            return Set.copyOf(out);
        }
        private boolean boxHits(int minX, int minZ, int x0, int x1, int z0, int z1, int m) {return minX + 15 + m >= x0 && minX - m <= x1 && minZ + 15 + m >= z0 && minZ - m <= z1;}
        /** Whether the chunk's padded square touches any part (chamber box, conduit box, dike box). */
        public boolean mayHold(int minX, int minZ) {
            if(boxHits(minX, minZ, boxMinX, boxMaxX, boxMinZ, boxMaxZ, PAD)) return true;
            if(conduit != null && boxHits(minX, minZ, conduit.minX, conduit.maxX, conduit.minZ, conduit.maxZ, PAD)) return true;
            return dike != null && boxHits(minX, minZ, dike.minX, dike.maxX, dike.minZ, dike.maxZ, PAD);
        }
        // Hold hot chunks strongly for the life of this plan, until global eviction. Guarded by CODES_CACHE.
        private final WeakReference<Body> cacheOwner = new WeakReference<>(this);
        private final Set<Codes> cachedCodes = new HashSet<>();
        /** The code at a block (computes and caches its chunk's codes). */
        public Code code(int x, int y, int z) {return codes(Math.floorDiv(x, 16) * 16, Math.floorDiv(z, 16) * 16).at(x, y, z);}
        public Codes codes(int minX, int minZ) {
            var key = new CodesKey(cacheOwner, CaveRegistry.chunk(Math.floorDiv(minX, 16), Math.floorDiv(minZ, 16)));
            synchronized(CODES_CACHE) {
                var c = cached(key);
                if(c != null) return c;
            }
            // Pure in (body, chunk): computed outside the lock, so a slow chunk never stalls the others; a racing duplicate is identical.
            var made = MagmaChambers.compute(this, minX, minZ);
            synchronized(CODES_CACHE) {
                var c = cached(key);
                if(c != null) return c;
                cachedCodes.add(made);
                CODES_CACHE.put(key, new WeakReference<>(made));
                return made;
            }
        }
        /** Worst-case bytes held for one chunk of codes. */
        public long chunkBytes() {return 256L * (maxY - minY + 1);}
    }

    /** The conduit's per-height course. Index i is height y = y0 + i. */
    public static final class Conduit {
        public final int y0, y1, throatLo, throatHi, minX, maxX, minZ, maxZ;
        public final double[] px, pz, r;
        public final double maxTurnDegrees, maxOffset, amplitude;
        public final int[] ledges;
        /** Columns near the course and their ground, so the conduit never reaches within 5 of the surface. */
        final Map<Long, Integer> clip;
        private final Terrain terrain;
        public final double startX, startZ, endX, endZ;
        Conduit(int y0, int y1, double[] px, double[] pz, double[] r, int throatLo, int throatHi, double turn, double offset, double amp, int[] ledges, Map<Long, Integer> clip, Terrain terrain, double sx, double sz, double ex, double ez) {
            this.terrain = terrain;this.y0 = y0;this.y1 = y1;this.px = px;this.pz = pz;this.r = r;this.throatLo = throatLo;this.throatHi = throatHi;maxTurnDegrees = turn;maxOffset = offset;amplitude = amp;this.ledges = ledges;this.clip = clip;
            startX = sx;startZ = sz;endX = ex;endZ = ez;
            double x0 = 1e18, x1 = -1e18, z0 = 1e18, z1 = -1e18;
            for(int i = 0; i < px.length; i++) {x0 = Math.min(x0, px[i] - r[i]);x1 = Math.max(x1, px[i] + r[i]);z0 = Math.min(z0, pz[i] - r[i]);z1 = Math.max(z1, pz[i] + r[i]);}
            minX = (int) Math.floor(x0) - 1;maxX = (int) Math.ceil(x1) + 1;minZ = (int) Math.floor(z0) - 1;maxZ = (int) Math.ceil(z1) + 1;
        }
        boolean hollowAt(int x, int y, int z) {
            if(y < y0 || y > y1) return false;
            int i = y - y0;double dx = x + .5 - px[i], dz = z + .5 - pz[i];
            if(dx * dx + dz * dz > r[i] * r[i]) return false;
            var g = clip.get(pack(x, z));
            return g == null || y <= g - 5;
        }
        /** The ground of a column: the sample taken when the course was laid, else the terrain itself. */
        public int groundAt(int x, int z) {var g = clip.get(pack(x, z));return g != null ? g : terrain.ground(x, z);}
        /** A cell of the lava throat: inside the footprint at the conduit's end, and at least 2 under the ground of its column and of all 8 neighbours,
         *  so the lava never reaches the surface and the seal rule can wrap it on every side. */
        boolean lavaThroatAt(int x, int y, int z) {
            if(y < throatLo || y > throatHi) return false;
            if(Math.hypot(x + .5 - endX, z + .5 - endZ) > r[r.length - 1]) return false;
            for(int dz = -1; dz <= 1; dz++) for(int dx = -1; dx <= 1; dx++) {
                if(y > groundAt(x + dx, z + dz) - 2) return false;
            }
            return true;
        }
        public double centreX(int y) {return px[y - y0];}
        public double centreZ(int y) {return pz[y - y0];}
        public double radius(int y) {return r[y - y0];}
    }

    /** The dike: a walkable winding passage from a satellite lobe up to the lava tubes' trunk start. */
    public static final class Dike {
        public final int[] x, z, floor;
        public final int minX, maxX, minZ, maxZ, minY, maxY;
        public final double length;
        final Map<Long, int[]> cols;
        Dike(int[] x, int[] z, int[] floor, Map<Long, int[]> cols, double length) {
            this.x = x;this.z = z;this.floor = floor;this.cols = cols;this.length = length;
            int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE, y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
            for(var e : cols.entrySet()) {
                int cx = (int) (e.getKey() >> 32), cz = (int) (long) e.getKey();var v = e.getValue();
                x0 = Math.min(x0, cx);x1 = Math.max(x1, cx);z0 = Math.min(z0, cz);z1 = Math.max(z1, cz);y0 = Math.min(y0, v[0]);y1 = Math.max(y1, v[1]);
            }
            minX = x0;maxX = x1;minZ = z0;maxZ = z1;minY = y0;maxY = y1;
        }
        boolean hollowAt(int cx, int y, int cz) {var v = cols.get(pack(cx, cz));return v != null && y >= v[0] && y <= v[1];}
    }

    // ---------------------------------------------------------------------------------------------------------- planning

    private static final double[][] STRATO_A = {{20, 28}, {28, 36}, {36, 46}}, SHIELD_A = {{22, 28}, {28, 34}, {34, 40}};
    private static final double[][] SCALES = {{1, 1, 3}, {.85, 1, 3}, {.7, 1, 3}, {.55, 1, 3}, {.55, 1, 1}, {.55, .88, 1}, {.55, .76, 1}, {.55, .64, 1}, {.55, .64, 0}};

    /** The chamber of one edifice. Pure in (terrain, model seed, edifice, site, tube vent). */
    public static Planned plan(Terrain t, long modelSeed, int id, Volcanoes.Edifice e, Site site, TubeVent tube) {
        var res = MagmaReservoir.of(e);
        if(!res.exists()) return new Planned(null, Reason.NONE);
        long S = Noise.mix(modelSeed ^ SALT ^ e.seed());
        var size = Volcanoes.SizeClass.of(e.seed());
        double sil = Noise.clamp(e.silica(), 0, 1);
        double a0, T0, ratio = .6 + .25 * h(S, 1), u = h(S, 2);
        switch(e.kind()) {
            case STRATO -> {var r = STRATO_A[size.ordinal()];a0 = r[0] + (r[1] - r[0]) * u;T0 = a0 * (.30 + .25 * sil);}
            case CALDERA -> {a0 = 44 + 14 * u;T0 = a0 * (.22 + .08 * h(S, 3));}
            case SHIELD -> {var r = SHIELD_A[size.ordinal()];a0 = r[0] + (r[1] - r[0]) * u;T0 = a0 * (.25 + .10 * h(S, 3));}
            default -> {a0 = Math.min(40, .3 * e.radius());T0 = 8 + 6 * h(S, 3);ratio = .4;}
        }
        double bearing = e.kind() == Volcanoes.Kind.FIELD ? e.bearing() + (h(S, 4) - .5) * .2 : e.bearing() + (h(S, 4) - .5) * .8;
        double cx = site.apexX(), cz = site.apexZ();
        if(e.setting() == Volcanoes.Setting.ARC || e.setting() == Volcanoes.Setting.ISLAND_ARC) {
            double push = (.05 + .07 * h(S, 5)) * a0 * (h(S, 6) < .5 ? -1 : 1);
            cx += Math.cos(e.bearing()) * push;cz += Math.sin(e.bearing()) * push;
        }
        Reason why = Reason.ROOM;
        for(var sc : SCALES) {
            double a = a0 * sc[1], T = Math.max(10, T0 * sc[0]);
            var attempt = attempt(t, S, e, res, site, tube, id, cx, cz, a, ratio * a, bearing, T, sil, (int) sc[2]);
            if(attempt.body != null) return new Planned(attempt.body, Reason.BODY);
            if(attempt.reason == Reason.SEAM) return new Planned(null, Reason.SEAM);
            if(attempt.reason == Reason.VOLUME) why = Reason.VOLUME;
        }
        return new Planned(null, why);
    }

    private record Attempt(Body body, Reason reason) {}
    static boolean DEBUG = Boolean.getBoolean("rwg.magma.debug");
    private static Attempt dbg(Reason r, String why) {if(DEBUG) System.out.println("MAGMA attempt refused " + r + ": " + why);return new Attempt(null, r);}

    private static Attempt attempt(Terrain t, long S, Volcanoes.Edifice e, MagmaReservoir res, Site site, TubeVent tube, int id, double cx, double cz, double a, double b, double bearing, double T, double sil, int maxSats) {
        boolean weak = t.rock((int) cx, (int) cz) < .5;
        boolean field = e.kind() == Volcanoes.Kind.FIELD;
        var lenses = new ArrayList<Lens>();
        lenses.add(new Lens(S ^ 0x11, cx, cz, bearing, a, b, 0, T, sil, weak ? CUPOLA * 1.5 : CUPOLA * 1.9, true, weak));
        int sats = field ? 0 : Math.min(maxSats, 1 + (int) (h(S, 10) * 3));
        double[][] satSpec = new double[sats][];
        for(int k = 0; k < sats; k++) {
            double ang = 2 * Math.PI * (k + h(S, 11 + k)) / sats + (h(S, 20) - .5), as = a * (.3 + .2 * h(S, 14 + k)), dist = a * (.8 + .3 * h(S, 17 + k));
            double sx = cx + Math.cos(ang) * dist * 1.0, sz = cz + Math.sin(ang) * dist * 1.0, y0s = Math.round((h(S, 23 + k) - .5) * 8), Ts = Math.max(6, T * (.45 + .3 * h(S, 26 + k)));
            lenses.add(new Lens(S ^ (0x21 + k), sx, sz, ang + 1.2, as, as * (.6 + .2 * h(S, 29 + k)), y0s, Ts, sil, CUPOLA * .5, true, weak));
            // the neck: a thin lens from the main lens' edge toward the satellite
            double ex = cx + Math.cos(ang) * (a * .75), ez = cz + Math.sin(ang) * (a * .75), mx = (ex + sx) / 2, mz = (ez + sz) / 2, half = Math.hypot(sx - ex, sz - ez) / 2 + 3;
            lenses.add(new Lens(S ^ (0x31 + k), mx, mz, ang, half, 3.4, y0s / 2, Math.min(8, Ts), sil, 0, false, false));
            satSpec[k] = new double[]{sx, sz, y0s, as};
        }
        int alcoves = field ? 1 : 3 + (int) (h(S, 40) * 4);
        for(int k = 0; k < alcoves; k++) {
            double ang = 2 * Math.PI * h(S, 41 + k), rr = 1.02 * (.85 + .2 * h(S, 50 + k)) * Math.min(a, b) * .95;
            double ax = cx + Math.cos(ang) * (rr + 1) * 1.0, az = cz + Math.sin(ang) * (rr + 1) * 1.0, as = 3 + 3 * h(S, 60 + k);
            lenses.add(new Lens(S ^ (0x41 + k), ax, az, ang, as, as * .6, (h(S, 70 + k) - .35) * .5 * T, 6, sil, 0, false, false));
        }
        // plan box: the occupied columns of a scan rectangle
        double x0 = 1e18, x1 = -1e18, z0 = 1e18, z1 = -1e18;
        for(var l : lenses) {double r = l.reachRadius() + 1;x0 = Math.min(x0, l.cx - r);x1 = Math.max(x1, l.cx + r);z0 = Math.min(z0, l.cz - r);z1 = Math.max(z1, l.cz + r);}
        int sx0 = (int) Math.floor(x0), sz0 = (int) Math.floor(z0), sw = (int) Math.ceil(x1) - sx0 + 1, sh = (int) Math.ceil(z1) - sz0 + 1;
        int[] sLo = new int[sw * sh], sHi = new int[sw * sh];byte[] sCup = new byte[sw * sh];
        Arrays.fill(sLo, Integer.MIN_VALUE);
        int ox0 = Integer.MAX_VALUE, ox1 = Integer.MIN_VALUE, oz0 = Integer.MAX_VALUE, oz1 = Integer.MIN_VALUE;
        int[] o = new int[3];
        for(int z = 0; z < sh; z++) for(int x = 0; x < sw; x++) {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, cu = 0;boolean any = false;
            for(int li = 0; li < lenses.size(); li++) {
                if(lenses.get(li).at(sx0 + x, sz0 + z, o)) {any = true;lo = Math.min(lo, o[0]);hi = Math.max(hi, o[1]);if(li == 0) cu = o[2];}
            }
            if(!any) continue;
            int i = z * sw + x;sLo[i] = lo;sHi[i] = hi;sCup[i] = (byte) cu;
            ox0 = Math.min(ox0, x);ox1 = Math.max(ox1, x);oz0 = Math.min(oz0, z);oz1 = Math.max(oz1, z);
        }
        if(ox1 < ox0) return dbg(Reason.ROOM, "no column");
        int bx0 = sx0 + ox0, bz0 = sz0 + oz0, bw = ox1 - ox0 + 1, bh = oz1 - oz0 + 1;
        if(bw > MAX_SPAN || bh > MAX_SPAN) return dbg(Reason.VOLUME, "box " + bw + "x" + bh);
        // the seam: the box and the vent must stand well inside the face
        for(double fx : new double[]{0, .5, 1}) for(double fz : new double[]{0, .5, 1})
            if(!t.inside((int) (bx0 + fx * bw + (fx == 0 ? -8 : fx == 1 ? 8 : 0)), (int) (bz0 + fz * bh + (fz == 0 ? -8 : fz == 1 ? 8 : 0)))) return new Attempt(null, Reason.SEAM);
        if(!t.inside((int) site.ventX(), (int) site.ventZ())) return new Attempt(null, Reason.SEAM);
        // relative columns (melt line of the main lens at 0)
        int[] rLo = new int[bw * bh], rHi = new int[bw * bh];byte[] cup = new byte[bw * bh];
        Arrays.fill(rLo, Integer.MIN_VALUE);
        int relMax = Integer.MIN_VALUE, relMin = Integer.MAX_VALUE;long cells = 0;int cols = 0;
        for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) {
            int si = (z + oz0) * sw + x + ox0;if(sLo[si] == Integer.MIN_VALUE) continue;
            int i = z * bw + x;rLo[i] = sLo[si];rHi[i] = sHi[si];cup[i] = sCup[si];cells += sHi[si] - sLo[si] + 1;cols++;
            relMax = Math.max(relMax, sHi[si]);relMin = Math.min(relMin, sLo[si]);
        }
        if(cells > MAX_HOLLOW || relMax - relMin + 1 > MAX_HEIGHT) return dbg(Reason.VOLUME, "cells " + cells + " height " + (relMax - relMin + 1));
        // ground over the footprint, every 4 blocks
        int minGround = Integer.MAX_VALUE;
        for(int z = 0; z < bh; z += 4) for(int x = 0; x < bw; x += 4) if(rLo[z * bw + x] != Integer.MIN_VALUE) minGround = Math.min(minGround, t.ground(bx0 + x, bz0 + z));
        if(minGround == Integer.MAX_VALUE) minGround = t.ground((int) cx, (int) cz);
        double U0 = T * (.55 + .2 * sil);
        int roofIdeal = switch(e.kind()) {
            case STRATO -> (int) Math.round(e.base() - (40 + .25 * e.height()));
            case CALDERA -> t.ground((int) cx, (int) cz) - 30;
            case SHIELD -> (int) Math.round(t.ground((int) site.ventX(), (int) site.ventZ()) - (30 + .15 * e.height()));
            default -> t.ground((int) cx, (int) cz) - 26;
        };
        int Y = (int) Math.min(roofIdeal - Math.round(U0), minGround - (MIN_COVER + 1) - relMax);
        Y = Math.max(Y, FLOOR_MIN - relMin);
        if(Y + relMax > minGround - (MIN_COVER + 1)) return dbg(Reason.ROOM, "line " + new Throwable().getStackTrace()[0].getLineNumber());
        // final columns: the cover is exact, column by column
        int[] lo = new int[bw * bh], hi = new int[bw * bh], gr = new int[bw * bh];
        Arrays.fill(lo, Integer.MIN_VALUE);
        int columns = 0;int fMin = Integer.MAX_VALUE, rMax = Integer.MIN_VALUE;
        for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) {
            int i = z * bw + x;if(rLo[i] == Integer.MIN_VALUE) continue;
            int g = t.ground(bx0 + x, bz0 + z);
            int l = rLo[i] + Y, hh = Math.min(rHi[i] + Y, g - (MIN_COVER + 1));
            if(hh - l < 1) continue;
            lo[i] = l;hi[i] = hh;gr[i] = g;columns++;fMin = Math.min(fMin, l);rMax = Math.max(rMax, hh);
        }
        if(columns < 40) return dbg(Reason.ROOM, "line " + new Throwable().getStackTrace()[0].getLineNumber());
        // the pool (static level)
        boolean active = res.molten();
        int meltY = Y;
        double share = active ? res.meltShare() : .55;
        int poolY = fMin + Math.max(2, (int) Math.round(share * (meltY - fMin)));
        poolY = Math.min(poolY, meltY - 2);
        long poolCols = 0, hollow = 0;
        for(int i = 0; i < lo.length; i++) {
            if(lo[i] == Integer.MIN_VALUE) continue;
            if(lo[i] <= poolY && hi[i] - poolY < POOL_HEADROOM) {lo[i] = poolY + 1;if(hi[i] - lo[i] < 1) {lo[i] = Integer.MIN_VALUE;columns--;continue;}}
            if(lo[i] <= poolY) poolCols++;
            hollow += hi[i] - lo[i] + 1;
        }
        if(poolCols < 12 || columns < 40) return dbg(Reason.ROOM, "line " + new Throwable().getStackTrace()[0].getLineNumber());
        // the conduit
        Conduit conduit = conduit(t, S, e, active, site, lo, hi, bx0, bz0, bw, bh, cx, cz, a, poolY);
        if(conduit == null) return dbg(Reason.ROOM, "line " + new Throwable().getStackTrace()[0].getLineNumber());
        // the dike
        Dike dike = null;String dikeReason = null;
        if(active && tube != null && (e.kind() == Volcanoes.Kind.SHIELD || e.kind() == Volcanoes.Kind.FIELD)) {
            var made = dike(S, lenses, satSpec, lo, hi, bx0, bz0, bw, bh, poolY, a, tube);
            if(made instanceof Dike d) dike = d;else dikeReason = (String) made;
        }
        int ventGround = t.ground((int) site.ventX(), (int) site.ventZ());
        int plug = plugDepth(t, e, site);
        var body = new Body(id, e.id(), e.kind(), active, cx, cz, a, b, bearing, T, sil, meltY, fMin, poolY, rMax, sats, bx0, bz0, bw, bh, lo, hi, gr, cup, S, weak, (int) hollow, (int) poolCols, columns,
                (int) Math.floor(site.ventX()), (int) Math.floor(site.ventZ()), ventGround, plug, conduit, dike, dikeReason);
        if(body.maxY - body.minY > 4000) return dbg(Reason.VOLUME, "line " + new Throwable().getStackTrace()[0].getLineNumber());
        return new Attempt(body, Reason.BODY);
    }

    /** Blocks between the conduit's top and the surface at the vent: the plug. */
    static int plugDepth(Terrain t, Volcanoes.Edifice e, Site site) {
        int vx = (int) Math.floor(site.ventX()), vz = (int) Math.floor(site.ventZ());
        if(e.summit() == Volcanoes.LAVA_LAKE) return 15;
        if(e.lake() || e.summit() == Volcanoes.LAKE_CONE) return 10 + (int) (h(e.seed(), 7) * 3);
        if(t.wet(vx, vz)) return 8 + (int) (h(e.seed(), 8) * 3);
        if(e.summit() == Volcanoes.DOME) return 6;
        return 5 + (int) (h(e.seed(), 9) * 4);
    }

    private static double smoothstep(double t) {return t * t * (3 - 2 * t);}

    private static void course(double[] px, double[] pz, int n, int yS, double sx, double sz, double ex, double ez, double amp, double lam, double ph1, double ph2, long S) {
        for(int i = 0; i < n; i++) {
            int y = yS + i;double tt = n > 1 ? (double) i / (n - 1) : 0, sm = smoothstep(tt), env = Math.sin(Math.PI * tt);
            double w1 = .6 * Math.sin(2 * Math.PI * y / lam + ph1) + .4 * n(S ^ 0x55, y / lam, .3, .7), w2 = .6 * Math.sin(2 * Math.PI * y / lam + ph2) + .4 * n(S ^ 0x56, y / lam, .6, .2);
            px[i] = sx + (ex - sx) * sm + amp * env * w1;pz[i] = sz + (ez - sz) * sm + amp * env * w2;
        }
    }
    /** The sharpest turn between successive 4-block steps of a course, degrees. */
    static double turnOf(double[] px, double[] pz, int n) {
        double turn = 0;double[] pv = null;
        for(int i = 0; i + 4 < n; i += 4) {
            double[] v = {px[i + 4] - px[i], 4, pz[i + 4] - pz[i]};
            if(pv != null) {
                double c = (v[0] * pv[0] + 16 + v[2] * pv[2]) / (Math.sqrt(v[0] * v[0] + 16 + v[2] * v[2]) * Math.sqrt(pv[0] * pv[0] + 16 + pv[2] * pv[2]));
                turn = Math.max(turn, Math.toDegrees(Math.acos(Noise.clamp(c, -1, 1))));
            }
            pv = v;
        }
        return turn;
    }
    /** The furthest the course strays from the straight chord between its ends, blocks. */
    static double offOf(double[] px, double[] pz, int n, double sx, double sz, double ex, double ez) {
        double off = 0;
        for(int i = 0; i < n; i++) {double tt = n > 1 ? (double) i / (n - 1) : 0;off = Math.max(off, Math.hypot(px[i] - (sx + (ex - sx) * tt), pz[i] - (sz + (ez - sz) * tt)));}
        return off;
    }

    private static Conduit conduit(Terrain t, long S, Volcanoes.Edifice e, boolean active, Site site, int[] lo, int[] hi, int bx0, int bz0, int bw, int bh, double cx, double cz, double a, int poolY) {
        // the foot: the highest roof within .4a of the centre
        int bestX = Integer.MIN_VALUE, bestZ = 0, bestHi = Integer.MIN_VALUE;
        for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) {
            int i = z * bw + x;if(lo[i] == Integer.MIN_VALUE) continue;
            if(Math.hypot(bx0 + x + .5 - cx, bz0 + z + .5 - cz) > .4 * a) continue;
            if(hi[i] > bestHi) {bestHi = hi[i];bestX = bx0 + x;bestZ = bz0 + z;}
        }
        if(bestX == Integer.MIN_VALUE) return null;
        int yS = bestHi - 1;
        int vx = (int) Math.floor(site.ventX()), vz = (int) Math.floor(site.ventZ());
        int gV = t.ground(vx, vz), plug = plugDepth(t, e, site);
        int yTop = gV - 1 - plug;
        if(yTop < yS + 10) yTop = yS + 10;
        if(yTop > gV - 1 - 4) return null;
        if(!active) {int keep = 20 + (int) (h(S, 80) * 20);yTop = Math.min(yTop, yS + keep);}
        boolean lavaLake = e.summit() == Volcanoes.LAVA_LAKE && active;
        int throatLo = -1, throatHi = -2;
        if(lavaLake) {throatHi = gV - 2;throatLo = gV - 11;}
        double sx = bestX + .5, sz = bestZ + .5, ex = vx + .5, ez = vz + .5;
        if(!active) {double f = (double) (yTop - yS) / Math.max(1, gV - 1 - plug - yS);ex = sx + (ex - sx) * f;ez = sz + (ez - sz) * f;}
        int n = yTop - yS + 1;
        double lam = 18 + 12 * h(S, 81), amp = 4 + 5 * h(S, 82), ph1 = 2 * Math.PI * h(S, 83), ph2 = 2 * Math.PI * h(S, 84);
        // ledges every 14 to 22 blocks
        var ledgeList = new ArrayList<Integer>();
        for(int y = yS + 10 + (int) (h(S, 85) * 8), k = 0; y < yTop - 4; y += 14 + (int) (h(S, 86 + k++) * 9)) ledgeList.add(y);
        double[] px = new double[n], pz = new double[n], r = new double[n];
        double turn = 0, off = 0;
        for(int i = 0; i < n; i++) {
            int y = yS + i;
            double rr = Noise.clamp(2.2 + 1.3 * n(S ^ 0x57, y / 13.0, .5, .5), 1.6, 3.8);
            for(int L : ledgeList) if(y >= L && y < L + 3) rr += 2;
            r[i] = rr;
        }
        // the course: the largest amplitude whose 4-block headings turn at most 33 degrees, at the first wavelength that leaves >= 3.4 blocks off the chord
        double lamUsed = lam;
        for(int attempt = 0; attempt < 5; attempt++) {
            double lowA = 0, highA = 14;
            for(int it = 0; it < 14; it++) {
                double mid = (lowA + highA) / 2;
                course(px, pz, n, yS, sx, sz, ex, ez, mid, lamUsed, ph1, ph2, S);
                if(turnOf(px, pz, n) <= 33) lowA = mid;else highA = mid;
            }
            amp = lowA;
            course(px, pz, n, yS, sx, sz, ex, ez, amp, lamUsed, ph1, ph2, S);
            turn = turnOf(px, pz, n);off = offOf(px, pz, n, sx, sz, ex, ez);
            if(off >= 3.4) break;
            lamUsed *= 1.25;
        }
        // clip: the ground over the course
        var clip = new HashMap<Long, Integer>();
        for(int i = 0; i < n; i++) {
            int rr = (int) Math.ceil(r[i]) + 1;
            for(int dz = -rr; dz <= rr; dz++) for(int dx = -rr; dx <= rr; dx++) {
                int x = (int) Math.floor(px[i]) + dx, z = (int) Math.floor(pz[i]) + dz;
                clip.computeIfAbsent(pack(x, z), k -> t.ground(x, z));
            }
        }
        // the plug disc and the throat's shell: every column within r + 3 of the vent, so no plug code can stand above the local ground
        int rv = (int) Math.ceil(r[n - 1]) + 3;
        for(int dz = -rv; dz <= rv; dz++) for(int dx = -rv; dx <= rv; dx++) {
            int x = (int) Math.floor(ex) + dx, z = (int) Math.floor(ez) + dz;
            clip.computeIfAbsent(pack(x, z), k -> t.ground(x, z));
        }
        return new Conduit(yS, yTop, px, pz, r, throatLo, throatHi, turn, off, amp, ledgeList.stream().mapToInt(Integer::intValue).toArray(), clip, t, sx, sz, ex, ez);
    }

    /** The dike: returns a Dike, or the census reason (a String). */
    private static Object dike(long S, List<Lens> lenses, double[][] sats, int[] lo, int[] hi, int bx0, int bz0, int bw, int bh, int poolY, double a, TubeVent tube) {
        // the start: a dry column well away from the pool, preferring a satellite lobe
        int sx = Integer.MIN_VALUE, sz = 0;double best = 1e18;
        for(int pass = 0; pass < 2 && sx == Integer.MIN_VALUE; pass++) {
            for(int z = 0; z < bh; z++) for(int x = 0; x < bw; x++) {
                int i = z * bw + x;if(lo[i] == Integer.MIN_VALUE || lo[i] <= poolY + 1 || hi[i] - lo[i] < 4) continue;
                int gx = bx0 + x, gz = bz0 + z;
                if(pass == 0) {boolean near = false;for(var s : sats) if(Math.hypot(gx + .5 - s[0], gz + .5 - s[1]) < s[3] * .8) near = true;if(!near) continue;}
                if(poolNear(lo, bw, bh, x, z, poolY, 5)) continue;
                double d = Math.hypot(gx + .5 - tube.x(), gz + .5 - tube.z());
                if(d < best) {best = d;sx = gx;sz = gz;}
            }
        }
        if(sx == Integer.MIN_VALUE) return "NO_ROOM";
        int startFloor = lo[(sz - bz0) * bw + (sx - bx0)];
        double D = Math.hypot(tube.x() - sx, tube.z() - sz);
        int rise = tube.floor() - startFloor;
        if(D > 1.6 * a + 120 || rise < 1 || rise * 3 < D * 1.05) return "NO_TUBE_REACH";
        double L = Noise.clamp(D * 1.3, rise * 1.5, rise * 3.0);
        if(L > 200 || L < D * 1.03) return "NO_TUBE_REACH";
        // winding course: lateral offset along the chord, scaled until the arc length is L
        double dx = (tube.x() - sx) / D, dz = (tube.z() - sz) / D;
        double ph = 2 * Math.PI * h(S, 90), wl = 4.5 + 2.0 * h(S, 91);
        double lowA = 0, highA = D * .8;
        int N = (int) Math.ceil(L * 2);
        double[] qx = new double[N + 1], qz = new double[N + 1];
        for(int it = 0; it < 30; it++) {
            double A = (lowA + highA) / 2, len = 0;
            for(int k = 0; k <= N; k++) {
                double tt = (double) k / N, w = A * Math.sqrt(Math.sin(Math.PI * tt)) * (.75 * Math.sin(wl * Math.PI * tt * 2 + ph) + .25 * n(S ^ 0x99, tt * 6, .5, .5));
                qx[k] = sx + .5 + dx * D * tt - dz * w;qz[k] = sz + .5 + dz * D * tt + dx * w;
                if(k > 0) len += Math.hypot(qx[k] - qx[k - 1], qz[k] - qz[k - 1]);
            }
            if(len < L) lowA = A;else highA = A;
        }
        // unit-step cells along the polyline
        var px = new ArrayList<Integer>();var pz = new ArrayList<Integer>();
        double acc = 0;int lastX = Integer.MIN_VALUE, lastZ = 0;
        for(int k = 0; k <= N; k++) {
            if(k > 0) acc += Math.hypot(qx[k] - qx[k - 1], qz[k] - qz[k - 1]);
            int cxx = (int) Math.floor(qx[k]), czz = (int) Math.floor(qz[k]);
            if(cxx != lastX || czz != lastZ) {px.add(cxx);pz.add(czz);lastX = cxx;lastZ = czz;}
        }
        int m = px.size();
        int[] X = new int[m], Z = new int[m], F = new int[m];
        for(int i = 0; i < m; i++) {
            X[i] = px.get(i);Z[i] = pz.get(i);
            F[i] = startFloor + (int) Math.floor((double) i * rise / (m - 1));
        }
        // cells: width 3, height 4
        var cols = new HashMap<Long, int[]>();
        for(int i = 0; i < m; i++) for(int ddz = -1; ddz <= 1; ddz++) for(int ddx = -1; ddx <= 1; ddx++) {
            if(ddx * ddx + ddz * ddz > 2) continue;
            long key = pack(X[i] + ddx, Z[i] + ddz);
            int f = F[i], c = f + 3;
            cols.merge(key, new int[]{f, c}, (p, q) -> new int[]{Math.min(p[0], q[0]), Math.max(p[1], q[1])});
        }
        // the dike keeps three blocks off the lava
        for(int i = 0; i < m; i++) {
            int gx = X[i], gz = Z[i];
            int ix = gx - bx0, iz = gz - bz0;
            if(ix >= 0 && ix < bw && iz >= 0 && iz < bh && poolNear(lo, bw, bh, ix, iz, poolY, 4)) return "NO_ROOM";
        }
        double len = 0;for(int i = 1; i < m; i++) len += Math.hypot(X[i] - X[i - 1], Z[i] - Z[i - 1]);
        return new Dike(X, Z, F, cols, len);
    }

    private static boolean poolNear(int[] lo, int bw, int bh, int x, int z, int poolY, int r) {
        for(int dz = -r; dz <= r; dz++) for(int dx = -r; dx <= r; dx++) {
            int xx = x + dx, zz = z + dz;if(xx < 0 || zz < 0 || xx >= bw || zz >= bh) continue;
            int l = lo[zz * bw + xx];if(l != Integer.MIN_VALUE && l <= poolY) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------------------- codes

    /** The codes of one chunk. */
    public static final class Codes {
        public final int minX, minZ, minY, maxY;final byte[] values;
        Codes(int minX, int minZ, int minY, int maxY, byte[] values) {this.minX = minX;this.minZ = minZ;this.minY = minY;this.maxY = maxY;this.values = values;}
        public Code at(int x, int y, int z) {
            if(values == null || x < minX || x >= minX + 16 || z < minZ || z >= minZ + 16 || y < minY || y > maxY) return Code.KEEP;
            return CODES[values[((y - minY) * 16 + (z - minZ)) * 16 + x - minX]];
        }
        public boolean empty() {return values == null;}
    }

    private static final byte SOLID = 0, AIR = 1, POOL = 2, CAIR = 3, DAIR = 4, CLAVA = 5;

    private static byte kind(Body b, int x, int y, int z) {
        if(b.inBox(x, z)) {
            int i = b.idx(x, z);
            if(b.lo[i] != Integer.MIN_VALUE && y >= b.lo[i] && y <= b.hi[i]) return y <= b.poolY ? (b.active ? POOL : SOLID) : AIR;
        }
        var c = b.conduit;
        if(c != null && c.lavaThroatAt(x, y, z)) return CLAVA;
        if(c != null && c.hollowAt(x, y, z)) return CAIR;
        if(b.dike != null && b.dike.hollowAt(x, y, z)) return DAIR;
        return SOLID;
    }

    static Codes compute(Body b, int minX, int minZ) {
        int px0 = minX - PAD, pz0 = minZ - PAD, W = 16 + 2 * PAD;
        if(!b.mayHold(minX, minZ)) return new Codes(minX, minZ, 0, -1, null);
        int ylo = Integer.MAX_VALUE, yhi = Integer.MIN_VALUE;
        if(boxTouch(px0, pz0, W, b.boxMinX, b.boxMaxX, b.boxMinZ, b.boxMaxZ)) {ylo = Math.min(ylo, b.floorMin - PAD - 2);yhi = Math.max(yhi, b.roofMax + PAD + 6);}
        var c = b.conduit;
        if(c != null && boxTouch(px0, pz0, W, c.minX, c.maxX, c.minZ, c.maxZ)) {ylo = Math.min(ylo, c.y0 - PAD - 1);yhi = Math.max(yhi, b.ventGround + 1);}
        if(b.dike != null && boxTouch(px0, pz0, W, b.dike.minX, b.dike.maxX, b.dike.minZ, b.dike.maxZ)) {ylo = Math.min(ylo, b.dike.minY - PAD);yhi = Math.max(yhi, b.dike.maxY + PAD);}
        if(ylo > yhi) return new Codes(minX, minZ, 0, -1, null);
        int H = yhi - ylo + 1;
        byte[] kind = new byte[W * W * H];
        for(int y = 0; y < H; y++) for(int z = 0; z < W; z++) for(int x = 0; x < W; x++) kind[(y * W + z) * W + x] = kind(b, px0 + x, ylo + y, pz0 + z);
        byte[] dAny = distance(kind, W, H, 7, (byte) 0b111110), dLava = distance(kind, W, H, 7, (byte) 0b100100), dCon = distance(kind, W, H, 5, (byte) 0b101000), dDike = distance(kind, W, H, 3, (byte) 0b10000);
        byte[] out = new byte[256 * H];
        boolean any = false;
        long S = b.seed;
        // nothing of the chamber family stands at or above the local ground near the conduit (plug, seal, shell and halo reach 8 round its hollows)
        int[] ground = null;
        if(c != null && boxTouch(minX, minZ, 16, c.minX - 8, c.maxX + 8, c.minZ - 8, c.maxZ + 8)) {
            ground = new int[256];
            for(int z = 0; z < 16; z++) for(int x = 0; x < 16; x++) ground[z * 16 + x] = c.groundAt(minX + x, minZ + z);
        }
        for(int y = 0; y < H; y++) for(int z = 0; z < 16; z++) for(int x = 0; x < 16; x++) {
            int ai = (y * W + z + PAD) * W + x + PAD;
            int gx = minX + x, gy = ylo + y, gz = minZ + z;
            Code code = classify(b, kind, dAny, dLava, dCon, dDike, ai, W, gx, gy, gz, S);
            if(ground != null && code != Code.AIR && code != Code.KEEP && gy >= ground[z * 16 + x]) code = Code.KEEP;
            if(code != Code.KEEP) {out[(y * 16 + z) * 16 + x] = (byte) code.ordinal();any = true;}
        }
        return new Codes(minX, minZ, ylo, yhi, any ? out : null);
    }

    private static boolean boxTouch(int px0, int pz0, int W, int x0, int x1, int z0, int z1) {return px0 + W > x0 && px0 <= x1 && pz0 + W > z0 && pz0 <= z1;}

    /** L1 distance (6-neighbourhood) to the nearest cell whose kind bit is in {@code mask}, capped at {@code cap}. */
    private static byte[] distance(byte[] kind, int W, int H, int cap, byte mask) {
        byte[] d = new byte[kind.length];
        for(int i = 0; i < kind.length; i++) d[i] = (byte) ((mask >> kind[i] & 1) != 0 ? 0 : cap);
        int sy = W * W;
        for(int y = 0; y < H; y++) for(int z = 0; z < W; z++) for(int x = 0; x < W; x++) {
            int i = (y * W + z) * W + x, v = d[i];
            if(x > 0) v = Math.min(v, d[i - 1] + 1);
            if(z > 0) v = Math.min(v, d[i - W] + 1);
            if(y > 0) v = Math.min(v, d[i - sy] + 1);
            d[i] = (byte) Math.min(cap, v);
        }
        for(int y = H - 1; y >= 0; y--) for(int z = W - 1; z >= 0; z--) for(int x = W - 1; x >= 0; x--) {
            int i = (y * W + z) * W + x, v = d[i];
            if(x < W - 1) v = Math.min(v, d[i + 1] + 1);
            if(z < W - 1) v = Math.min(v, d[i + W] + 1);
            if(y < H - 1) v = Math.min(v, d[i + sy] + 1);
            d[i] = (byte) Math.min(cap, v);
        }
        return d;
    }

    private static Code classify(Body b, byte[] kind, byte[] dAny, byte[] dLava, byte[] dCon, byte[] dDike, int ai, int W, int x, int y, int z, long S) {
        byte k = kind[ai];
        int sy = W * W;
        boolean active = b.active;
        if(k == POOL) {
            if(y == b.poolY && n(S ^ 0xAF7, x / 7.0, .5, z / 7.0) > .58) return Code.RAFT;
            return Code.POOL;
        }
        if(k == CLAVA) return Code.CONDUIT_LAVA;
        if(k == AIR) return airCode(b, kind, ai, W, x, y, z, S);
        if(k == CAIR || k == DAIR) return Code.AIR;
        // ---- solid cells
        var c = b.conduit;
        // plug over the conduit's top
        if(c != null) {
            Code pc = plugCode(b, c, x, y, z);
            if(pc != null) return pc;
        }
        // frozen lake of a dormant chamber
        if(!active && b.inBox(x, z)) {
            int i = b.idx(x, z);
            if(b.lo[i] != Integer.MIN_VALUE && y >= b.lo[i] && y <= b.poolY && y <= b.hi[i]) return y == b.poolY ? Code.FROZEN_TOP : Code.FROZEN_BODY;
        }
        int dl = dLava[ai];
        boolean floorTop = ai + sy < kind.length && kind[ai + sy] == AIR;
        if(active) {
            if(y == b.poolY + 1 && dl <= 2 && (kind[ai + 1] == AIR || kind[ai - 1] == AIR || kind[ai + W] == AIR || kind[ai - W] == AIR) && n(S ^ 0xB1, x / 5.0, .5, z / 5.0) > -.4) return Code.RIM;
            if(dl == 1) return Code.SEAL_INNER;
            if(dl == 2) return Code.SEAL_OUTER;
        }
        int dc = dCon[ai], dd = dAny[ai], ddk = dDike[ai];
        if(ddk <= 1 && b.dike != null) return ai + sy < kind.length && kind[ai + sy] == DAIR ? Code.DIKE_FLOOR : Code.DIKE_WALL;
        if(dc <= 1 && c != null) {
            if(active && y < c.y0 + 8) return Code.CONDUIT_MAGMA;
            return n(S ^ 0xC7, x / 6.0, y / 6.0, z / 6.0) > 0 ? Code.CONDUIT_BASALT : Code.CONDUIT_BLACKSTONE;
        }
        if(c != null && dc <= 3 && (y <= c.y0 + 6 || y >= c.y1 - 6)) return Code.THROAT_SULFUR;
        if(dd == 0) return Code.KEEP;
        int h = y - b.poolY;
        if(dd <= 2 || roofCell(b, x, y, z)) {
            if(floorTop) {
                int nearPool = poolDistanceHoriz(b, x, z);
                if(nearPool <= 4) {
                    double nn = n(S ^ 0xD9, x / 6.0, .5, z / 6.0), ck = n(S ^ 0xDA, x / 9.0, .5, z / 9.0);
                    if(!active && ck > .5) return Code.SINTER;
                    if(active && Math.abs(ck) < .06) return Code.SHORE_MAGMA;
                    if(nn > .35) return Code.SHORE_OBSIDIAN;
                }
                return Code.SHORE_FLOOR;
            }
            if(roofCell(b, x, y, z) && b.inBox(x, z)) {
                int i = b.idx(x, z);
                if(y == b.hi[i] + 1 && b.cup[i] >= b.sulfurMin && active) return Code.ROOF_SULFUR;
                return n(S ^ 0xE1, x / 7.0, y / 7.0, z / 7.0) > 0 ? Code.ROOF_STONE : Code.ROOF_BASALT;
            }
            if(h > 14) return n(S ^ 0xE1, x / 7.0, y / 7.0, z / 7.0) > 0 ? Code.ROOF_STONE : Code.ROOF_BASALT;
            if(h >= 6) {
                double w = 5 * n(S ^ 0xBA, x / 19.0, .5, z / 19.0);
                return Math.floorMod((int) Math.floor((y + w) / 4), 2) == 0 ? Code.MID_WALL_BASALT : Code.MID_WALL_SMOOTH;
            }
            return active && n(S ^ 0xA7, x / 6.0, y / 6.0, z / 6.0) > .2 ? Code.HOT_WALL_MAGMA : Code.HOT_WALL_STONE;
        }
        if(dd >= 3 && dd <= 6 && y > b.poolY) {
            return Math.abs(n(S ^ 0xCA, x / 9.0, y / 9.0, z / 9.0)) < .06 ? Code.HALO_CALCITE : Code.HALO_TUFF;
        }
        return Code.KEEP;
    }

    /** Whether the solid cell is one of the top four of a chamber column. */
    private static boolean roofCell(Body b, int x, int y, int z) {
        if(!b.inBox(x, z)) return false;
        int i = b.idx(x, z);
        return b.lo[i] != Integer.MIN_VALUE && y > b.hi[i] && y <= b.hi[i] + 4;
    }

    private static int poolDistanceHoriz(Body b, int x, int z) {
        int best = 99;
        for(int dz = -4; dz <= 4; dz++) for(int dx = -4; dx <= 4; dx++) {
            int xx = x + dx, zz = z + dz;if(!b.inBox(xx, zz)) continue;
            int l = b.lo[b.idx(xx, zz)];
            if(l != Integer.MIN_VALUE && l <= b.poolY) best = Math.min(best, Math.abs(dx) + Math.abs(dz));
        }
        return best;
    }

    private static Code airCode(Body b, byte[] kind, int ai, int W, int x, int y, int z, long S) {
        if(!b.inBox(x, z)) return Code.AIR;
        int i = b.idx(x, z);
        if(b.lo[i] == Integer.MIN_VALUE || y < b.lo[i] || y > b.hi[i]) return Code.AIR;
        int floor = Math.max(b.lo[i], b.poolY + 1);
        long hs = Noise.mix(S ^ x * 0x9E3779B97F4A7C15L ^ z * 0x632BE59BD9B4E019L);
        // hanging spikes from cupolas
        if(b.cup[i] >= 3 && Noise.unit(hs) < 1.0 / 9) {
            int len = 1 + (int) (Noise.unit(hs ^ 1) * 4);len = Math.min(len, Math.max(0, b.hi[i] - floor - 5));
            int k = b.hi[i] - y;
            if(k >= 0 && k < len) {
                int fromTip = len - 1 - k;
                return fromTip == 0 ? Code.SPIKE_DOWN_TIP : k == 0 ? Code.SPIKE_DOWN_BASE : fromTip == 1 ? Code.SPIKE_DOWN_FRUSTUM : Code.SPIKE_DOWN_MIDDLE;
            }
        }
        // a dormant chamber also grows spikes up from its dry floor
        if(!b.active && y >= floor && b.lo[i] > b.poolY && Noise.unit(hs ^ 2) < 1.0 / 14) {
            int len = 1 + (int) (Noise.unit(hs ^ 3) * 3);len = Math.min(len, Math.max(0, b.hi[i] - b.lo[i] - 5));
            int k = y - b.lo[i];
            if(k >= 0 && k < len) {
                int fromTip = len - 1 - k;
                return fromTip == 0 ? Code.SPIKE_UP_TIP : k == 0 ? Code.SPIKE_UP_BASE : fromTip == 1 ? Code.SPIKE_UP_FRUSTUM : Code.SPIKE_UP_MIDDLE;
            }
        }
        return Code.AIR;
    }

    /** The plug under the crater: rock with an obsidian core, or (under a lava lake) a magma_block plug under the lava throat. */
    private static Code plugCode(Body b, Conduit c, int x, int y, int z) {
        if(!b.active) return null;
        int top = c.y1;
        double d = Math.hypot(x + .5 - c.endX, z + .5 - c.endZ);
        double rp = c.r[c.r.length - 1] + 1.5;
        if(c.throatHi >= c.throatLo) {
            // lava lake: magma plug under the throat, then the throat (lava), then a rock cap
            if(y > top && y < c.throatLo && d <= rp) return Code.PLUG_MAGMA;
            if(y > c.throatHi && y <= b.ventGround - 1 && d <= rp) return Code.PLUG_ROCK;
            return null;
        }
        if(y > top && y <= b.ventGround - 1 && d <= rp) return d <= 1.6 ? Code.PLUG_CORE : Code.PLUG_ROCK;
        return null;
    }

    // ---------------------------------------------------------------------------------------------------------- planet

    /** One edifice with a reservoir: listed with the model, no geometry. */
    public record Entry(int id, Volcanoes.Edifice edifice, MagmaReservoir reservoir) {}

    private final PlanetModel model;private final Terrain terrain;
    private final List<Entry> entries;
    private final Map<Integer, Planned> planned = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, List<Body>> byChunk = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, Boolean> indexed = new java.util.concurrent.ConcurrentHashMap<>();

    public static MagmaChambers of(PlanetModel model) {
        var held = model.derived(MagmaChambers.class);return held != null ? held : model.derive(MagmaChambers.class, new MagmaChambers(model));
    }
    /** Test hook: chambers made by hand, no planet. */
    public static MagmaChambers ofBodies(List<Body> bodies) {
        var c = new MagmaChambers(null);
        for(var b : bodies) {c.planned.put(b.edifice, new Planned(b, Reason.BODY));c.index(b);}
        return c;
    }
    private MagmaChambers(PlanetModel model) {
        this.model = model;
        var list = new ArrayList<Entry>();
        if(model != null && model.volcanoes != null) for(var e : model.volcanoes.edifices()) {
            var r = MagmaReservoir.of(e);
            if(r.exists()) list.add(new Entry(e.id(), e, r));
        }
        entries = List.copyOf(list);
        terrain = model == null ? null : terrainOf(model);
    }
    /** The reservoir records of the planet (one per edifice with a chamber): O(edifices), no geometry. */
    public List<Entry> entries() {return entries;}

    /** The planet's ground as the generator lays it. */
    public static Terrain terrainOf(PlanetModel model) {
        final int sea = model.config.seaLevel();
        return new Terrain() {
            @Override public int ground(int x, int z) {return model.column(x, z).top(sea);}
            @Override public boolean wet(int x, int z) {var s = model.column(x, z);return Double.isFinite(s.water()) || Double.isFinite(s.fallingWater());}
            @Override public double rock(int x, int z) {return model.rockStrength().resistance(model.grid.cellAt(x, z));}
            @Override public boolean inside(int x, int z) {
                double half = model.config.side() / 2.0 - 40;
                if(model.config.topology() != PlanetConfig.Topology.CUBE) return Math.abs(x) < half && Math.abs(z) < half;
                int f = model.grid.face(model.grid.cellAt(x, z));
                for(int[] d : new int[][]{{12, 0}, {-12, 0}, {0, 12}, {0, -12}, {12, 12}, {-12, -12}, {12, -12}, {-12, 12}}) if(model.grid.face(model.grid.cellAt(x + d[0], z + d[1])) != f) return false;
                return true;
            }
        };
    }
    /** The vent of the edifice's lava tubes (trunk start), or null. */
    private TubeVent tubeVent(Volcanoes.Edifice e) {
        if(e.kind() != Volcanoes.Kind.SHIELD && e.kind() != Volcanoes.Kind.FIELD) return null;
        try {
            for(var net : model.lavaTubes().networks()) {
                if(net.volcano != e.id() || !net.active) continue;
                for(var tube : net.tubes()) if(tube.kind == LavaTubes.Kind.TRUNK && tube.vertices() > 0)
                    return new TubeVent((int) Math.floor(tube.x(0)), (int) Math.floor(tube.z(0)), (int) Math.floor(tube.floor(0)));
            }
        } catch(RuntimeException ex) {return null;}
        return null;
    }
    static Site siteOf(PlanetModel model, Volcanoes.Edifice e) {
        double[] apex = model.volcanoes.apex(e);
        double[] vent = model.volcanoes.shapeOf(e).craterCentre();
        if(e.kind() == Volcanoes.Kind.FIELD) vent = apex;
        return new Site(apex[0], apex[1], vent[0], vent[1]);
    }
    /** The planned chamber of an entry (planned on first touch, cached). */
    public Planned planOf(Entry en) {
        return planned.computeIfAbsent(en.id(), k -> {
            var p = plan(terrain, model.seed, en.id(), en.edifice(), siteOf(model, en.edifice()), tubeVent(en.edifice()));
            if(p.body() != null) index(p.body());
            return p;
        });
    }
    /** Bodies in one chunk are always ordered by (id, edifice), whatever order they were planned in: the first hollow and the first skin must not depend on load order. */
    private static final Comparator<Body> STABLE = Comparator.<Body>comparingInt(x -> x.id).thenComparingInt(x -> x.edifice);
    void index(Body b) {
        for(long c : b.chunks()) byChunk.merge(c, List.of(b), (x, y) -> {
            var l = new ArrayList<>(x);l.addAll(y);l.sort(STABLE);return List.copyOf(l);
        });
    }
    /** How far from the apex any part of a body can stand (chunk gate). */
    static double reach(Volcanoes.Edifice e) {return 1.7 * 58 + 60 + (e.kind() == Volcanoes.Kind.SHIELD || e.kind() == Volcanoes.Kind.FIELD ? 320 : 0) + 8;}
    private static boolean reaches(Entry en, int minX, int minZ) {
        double r = reach(en.edifice());
        return minX + 15 >= en.edifice().x() - r && minX <= en.edifice().x() + r && minZ + 15 >= en.edifice().z() - r && minZ <= en.edifice().z() + r;
    }
    /** Cheap gate: whether the chunk lies within reach of any chamber. Builds nothing. */
    public boolean mayTouch(int minX, int minZ) {
        for(var en : entries) if(reaches(en, minX, minZ)) return true;
        return false;
    }
    /** Bodies that may touch the chunk (plans the entries within reach on first touch). */
    public List<Body> nearChunk(int minX, int minZ) {
        if(model != null) for(var en : entries) if(reaches(en, minX, minZ)) planOf(en);
        var v = byChunk.get(CaveRegistry.chunk(Math.floorDiv(minX, 16), Math.floorDiv(minZ, 16)));
        return v == null ? List.of() : v;
    }
    public boolean touches(int minX, int minZ) {return !nearChunk(minX, minZ).isEmpty();}
    /** The code at a block over the bodies near it: hollow wins, then the first non-KEEP. */
    public Code code(int x, int y, int z) {
        Code skin = Code.KEEP;
        for(var b : nearChunk(Math.floorDiv(x, 16) * 16, Math.floorDiv(z, 16) * 16)) {
            Code c = b.code(x, y, z);
            if(c.hollow()) return c;
            if(c != Code.KEEP && skin == Code.KEEP) skin = c;
        }
        return skin;
    }
    public boolean claims(int x, int y, int z) {return code(x, y, z).hollow();}

    /** Every body of the planet. Plans every entry: reports and tests, never generation. */
    public List<Body> bodies() {
        var out = new ArrayList<Body>();
        if(model == null) {for(var p : planned.values()) if(p.body() != null) out.add(p.body());out.sort(Comparator.comparingInt(x -> x.id));return out;}
        for(var en : entries) {var p = planOf(en);if(p.body() != null) out.add(p.body());}
        return out;
    }
    /** The census over the whole planet (builds every body). */
    public String census() {
        var counts = new EnumMap<Reason, Integer>(Reason.class);
        int dikes = 0, noTube = 0, bodies = 0;long hollow = 0;
        for(var en : entries) {
            var p = planOf(en);counts.merge(p.reason(), 1, Integer::sum);
            if(p.body() != null) {bodies++;hollow += p.body().hollowCells;if(p.body().dike != null) dikes++;else if("NO_TUBE_REACH".equals(p.body().dikeReason)) noTube++;}
        }
        return "MAGMA CHAMBERS entries=" + entries.size() + " bodies=" + bodies + " ROOM=" + counts.getOrDefault(Reason.ROOM, 0) + " VOLUME=" + counts.getOrDefault(Reason.VOLUME, 0) + " SEAM=" + counts.getOrDefault(Reason.SEAM, 0)
                + " dikes=" + dikes + " NO_TUBE_REACH=" + noTube + " hollow=" + hollow;
    }
}
