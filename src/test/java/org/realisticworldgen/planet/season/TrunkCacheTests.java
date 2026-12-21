package org.realisticworldgen.planet.season;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrunkCacheTests {
    private static final class Branch implements TreeId.Access {
        int logs;
        boolean east;
        public boolean readable(int x, int y, int z) { return true; }
        public int leafDistance(int x, int y, int z) { return y == 1 ? 1 : 0; }
        public int log(int x, int y, int z) {
            logs++;
            if (z != 0) return 0;
            if (y == 0 && x % 256 == 0) return 1;
            return y == -1 && x == (east ? 1 : -1) ? 1 : 0;
        }
    }

    @Test void hitsSkipOnlyTheDescentAndCollisionsCannotAlias() {
        var a = new Branch();
        var cache = new TreeId.TrunkCache();
        long id = TreeId.of(a, 0, 1, 0);
        assertEquals(id, cache.of(a, 0, 1, 0));
        int previous = a.logs;
        assertEquals(id, cache.of(a, 0, 1, 0));
        assertEquals(1, a.logs - previous);
        for (int x : new int[] {-256, 256, 0, 7, 8, 0}) {
            assertEquals(TreeId.of(a, x, 1, 0), cache.of(a, x, 1, 0));
        }
        cache.clear();
        a.east = true;
        assertNotEquals(id, TreeId.of(a, 0, 1, 0));
        assertEquals(TreeId.of(a, 0, 1, 0), cache.of(a, 0, 1, 0));
    }
}
