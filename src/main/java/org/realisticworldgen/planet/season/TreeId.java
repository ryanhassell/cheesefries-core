package org.realisticworldgen.planet.season;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SN-3b: the per-tree identity of SEASONS 4.4 (red-team: a fixed 5 x 5 grid split crowns into two to four colours with
 * straight seams). Pure: it walks a block-access interface, so the client mesh code supplies the Minecraft side.
 *
 * <p>From a natural leaf the walk steps to a neighbour leaf whose {@code DISTANCE} is one less until a log is reached
 * (at most 7 steps x 6 reads), then follows adjacent logs of that wood downward to the lowest one (at most
 * {@link #MAX_LOG_READS} logs entered, each with the neighbour reads of the scan, which is a single read per log on a straight trunk; a 2 x 2 dark-oak trunk is normalised to its north-west column), and hashes that log's
 * {@code (x, z)}. If the walk fails (distance 7, a persistent leaf, a read outside the region) the fallback is a Worley
 * point set at {@link #WORLEY_SPACING}-block spacing in {@code x} and {@code z}: the id of the nearest feature point
 * among the 3 x 3 cells around the leaf, so boundaries are irregular and mostly fall between crowns.
 */
public final class TreeId {
    private TreeId() {}

    public static final int MAX_LEAF_STEPS = 7, MAX_LOG_READS = 24, MAX_NORMALISE_READS = 6;
    public static final int WORLEY_SPACING = 6;
    /** Positions the per-thread cache keeps per section compile. */
    public static final int CACHE_SIZE = 4096;

    private static final long SALT_LOG = 0x51ED270B3AC9L, SALT_WORLEY = 0x2545F4914F6CL, SALT_POINT = 0x7F4A7C15L;

    /** The block reads the walk needs. All coordinates are absolute block coordinates. */
    public interface Access {
        /** Whether the block may be read at all (inside the section-compile region). */
        boolean readable(int x, int y, int z);

        /** 0 for a non-leaf, -1 for a persistent leaf, otherwise the vanilla {@code DISTANCE} 1..7 of a natural leaf. */
        int leafDistance(int x, int y, int z);

        /** 0 for a non-log, otherwise a positive wood id (one per wood type). */
        int log(int x, int y, int z);
    }

    private static final int[][] DIRS = {{0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}};

    /** The tree id of the leaf at a position. */
    public static long of(Access a, int x, int y, int z) {
        long walked = walk(a, x, y, z);
        return walked != 0 ? walked : fallback(x, z);
    }

    /**
     * For one worker walking one immutable snapshot with a fixed readable extent.
     * Clear on either change. Only the descent from the exact first log is shared.
     * The leaf path and its position-dependent fallback always belong to the caller.
     */
    public static final class TrunkCache {
        private static final int SIZE = 256;
        private final int[] xs = new int[SIZE], ys = new int[SIZE], zs = new int[SIZE];
        private final long[] ids = new long[SIZE];

        public void clear() {
            java.util.Arrays.fill(ids, 0L);
        }

        public long of(Access a, int x, int y, int z) {
            long walked = walk(a, x, y, z, this);
            return walked != 0 ? walked : fallback(x, z);
        }

        private long resolve(Access a, int wood, int x, int y, int z) {
            int i = (73 * x + 31 * y + 151 * z) & (SIZE - 1);
            if (ids[i] != 0 && xs[i] == x && ys[i] == y && zs[i] == z) return ids[i];
            long id = descend(a, wood, x, y, z);
            xs[i] = x;
            ys[i] = y;
            zs[i] = z;
            ids[i] = id;
            return id;
        }
    }

    /** The id from the walk, or 0 when it failed. */
    static long walk(Access a, int x, int y, int z) {
        return walk(a, x, y, z, null);
    }

    private static long walk(Access a, int x, int y, int z, TrunkCache trunks) {
        if (!a.readable(x, y, z)) return 0;
        int d = a.leafDistance(x, y, z);
        if (d <= 0 || d >= 7) return 0;
        int cx = x, cy = y, cz = z;
        while (d > 1) {
            boolean moved = false;
            for (int[] dir : DIRS) {
                int nx = cx + dir[0], ny = cy + dir[1], nz = cz + dir[2];
                if (a.readable(nx, ny, nz) && a.leafDistance(nx, ny, nz) == d - 1) {
                    cx = nx; cy = ny; cz = nz;
                    moved = true;
                    break;
                }
            }
            if (!moved) return 0;
            d--;
        }
        int wood = 0;
        for (int[] dir : DIRS) {
            int nx = cx + dir[0], ny = cy + dir[1], nz = cz + dir[2];
            if (!a.readable(nx, ny, nz)) continue;
            int w = a.log(nx, ny, nz);
            if (w > 0) {
                wood = w; cx = nx; cy = ny; cz = nz;
                break;
            }
        }
        if (wood == 0) return 0;
        return trunks == null ? descend(a, wood, cx, cy, cz) : trunks.resolve(a, wood, cx, cy, cz);
    }

    private static long descend(Access a, int wood, int cx, int cy, int cz) {
        // follow adjacent logs of the same wood to the lowest one: straight down first (one read per trunk log), and
        // only where nothing is straight below, a scan of the eight lower diagonals and the eight level neighbours (a
        // fancy-oak branch runs level for a step or two); at most MAX_LOG_READS logs are entered, never upward
        int[][] stack = new int[MAX_LOG_READS + 2][];
        int[][] seen = new int[MAX_LOG_READS + 2][];
        int top = 0, visits = 1;
        seen[0] = new int[] {cx, cy, cz};
        stack[top++] = seen[0];
        int[] best = seen[0];
        while (top > 0 && visits < MAX_LOG_READS) {
            int[] cur = stack[--top];
            if (isLog(a, wood, cur[0], cur[1] - 1, cur[2])) {
                int[] n = new int[] {cur[0], cur[1] - 1, cur[2]};
                if (!contains(seen, visits, n)) {
                    seen[visits++] = n;
                    stack[top++] = n;
                    best = lower(best, n);
                }
                continue;
            }
            // level neighbours are pushed first so the lower ones are popped first
            for (int pass = 0; pass < 2; pass++) {
                int dy = pass == 0 ? 0 : -1;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0 && dy == 0) continue;
                        if (visits >= MAX_LOG_READS) break;
                        int[] n = new int[] {cur[0] + dx, cur[1] + dy, cur[2] + dz};
                        if (!isLog(a, wood, n[0], n[1], n[2]) || contains(seen, visits, n)) continue;
                        seen[visits++] = n;
                        stack[Math.min(top++, stack.length - 1)] = n;
                        best = lower(best, n);
                    }
                }
            }
        }
        cx = best[0]; cy = best[1]; cz = best[2];
        // a 2 x 2 trunk is normalised to its north-west column (-x, -z)
        int[] nr = {0};
        for (int pass = 0; pass < 2 && nr[0] < MAX_NORMALISE_READS; pass++) {
            boolean moved = false;
            if (nr[0]++ < MAX_NORMALISE_READS && isLog(a, wood, cx - 1, cy, cz)) { cx--; moved = true; }
            if (nr[0]++ < MAX_NORMALISE_READS && isLog(a, wood, cx, cy, cz - 1)) { cz--; moved = true; }
            if (!moved) break;
        }
        return hash(cx, cz, SALT_LOG);
    }

    private static boolean isLog(Access a, int wood, int x, int y, int z) {
        return a.readable(x, y, z) && a.log(x, y, z) == wood;
    }

    private static boolean contains(int[][] seen, int n, int[] p) {
        for (int i = 0; i < n; i++) {
            int[] s = seen[i];
            if (s[0] == p[0] && s[1] == p[1] && s[2] == p[2]) return true;
        }
        return false;
    }

    /** The lower of two logs; level logs tie-break to the smaller x, then the smaller z (the north-west column). */
    private static int[] lower(int[] a, int[] b) {
        if (b[1] != a[1]) return b[1] < a[1] ? b : a;
        if (b[0] != a[0]) return b[0] < a[0] ? b : a;
        return b[2] < a[2] ? b : a;
    }

    // ---- the Worley fallback

    /** The jittered point set fallback: one hashed offset point per 6 x 6 cell, nearest of the 3 x 3 around. */
    public static long fallback(int x, int z) {
        int cx = Math.floorDiv(x, WORLEY_SPACING), cz = Math.floorDiv(z, WORLEY_SPACING);
        double px = x + 0.5, pz = z + 0.5;
        double best = Double.MAX_VALUE;
        int bx = cx, bz = cz;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int fx = cx + dx, fz = cz + dz;
                double ox = (fx + unit(hash(fx, fz, SALT_POINT))) * WORLEY_SPACING;
                double oz = (fz + unit(hash(fz, fx, SALT_POINT + 1))) * WORLEY_SPACING;
                double dd = (ox - px) * (ox - px) + (oz - pz) * (oz - pz);
                if (dd < best) { best = dd; bx = fx; bz = fz; }
            }
        }
        return hash(bx, bz, SALT_WORLEY);
    }

    // ---- hashing

    /** A well-mixed 64-bit hash of two ints and a salt (splitmix64 finaliser). */
    public static long hash(int a, int b, long salt) {
        long z = salt + 0x9E3779B97F4A7C15L * (((long) a << 32) ^ (b & 0xFFFFFFFFL)) + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Maps a 64-bit hash to [0, 1). */
    public static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** {@code h1, h2, h3, ...}: the per-tree uniform numbers, hashed from the tree id and a salt. */
    public static double h(long treeId, int salt) {
        long z = treeId + 0x9E3779B97F4A7C15L * (salt + 1L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return unit(z ^ (z >>> 31));
    }

    // ---- the per-thread cache

    /** A bounded LRU of leaf position to tree id, for one section compile (one per thread). */
    public static final class Cache {
        private final Map<Long, Long> map = new LinkedHashMap<>(256, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, Long> e) {
                return size() > CACHE_SIZE;
            }
        };

        public long of(Access a, int x, int y, int z) {
            long key = ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((y + 2048) & 0xFFFL);
            Long v = map.get(key);
            if (v != null) return v;
            long id = TreeId.of(a, x, y, z);
            map.put(key, id);
            return id;
        }

        public int size() { return map.size(); }
        public void clear() { map.clear(); }
    }
}
