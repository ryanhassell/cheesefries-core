package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MagmaChamberCacheTests {
    private static MagmaChambers.Body chamber(int seed) {
        var edifice = new Volcanoes.Edifice(0, Volcanoes.Kind.CALDERA, Volcanoes.Setting.ARC, 0,
                0, 0, 440, 110, 90, 1, 1, .75, .3, 30, Volcanoes.OPEN, 0, .7, .98, .1, false, 0, 0, .6, seed);
        var plan = MagmaChambers.plan((x, z) -> 176, seed * 5L, 0, edifice, new MagmaChambers.Site(0, 0, 0, 0), null);
        assertEquals(MagmaChambers.Reason.BODY, plan.reason());
        return plan.body();
    }

    @Test void sharedLruDoesNotOwnAPlanOrItsChunkPayload() throws ReflectiveOperationException {
        var body = chamber(847);
        var codes = body.codes(0, 0);
        assertNotNull(codes.values);
        // Check the two static retention paths without relying on the timing of GC.
        var field = MagmaChambers.class.getDeclaredField("CODES_CACHE");
        field.setAccessible(true);
        var cache = (Map<?, ?>) field.get(null);
        synchronized(cache) {
            assertFalse(cache.isEmpty());
            for (var entry : cache.entrySet()) {
                var key = entry.getKey();
                for (var component : key.getClass().getRecordComponents()) {
                    var read = component.getAccessor();
                    read.setAccessible(true);
                    assertNotSame(body, read.invoke(key), "global cache key retains chamber plan");
                }
                assertNotSame(codes, entry.getValue(), "global cache value retains block buffer");
            }
        }
    }

    @Test void distinctPlansShareOneLimitAndRebuildExactlyAfterEviction() {
        var a = chamber(847);
        var b = chamber(121);
        var first = a.codes(-16, 0);
        var other = b.codes(-16, 0);
        assertNotSame(first, other);
        assertNotNull(first.values);
        assertNotNull(other.values);
        assertSame(first, a.codes(-16, 0));
        for (int i = 0; i < MagmaChambers.CODES_CACHE_CHUNKS - 1; i++) {
            // Cold, empty chunks exercise the same eviction path without building more chambers.
            b.codes(2048 + i * 16, 0);
        }
        assertEquals(MagmaChambers.CODES_CACHE_CHUNKS, MagmaChambers.cachedChunks());
        assertSame(first, a.codes(-16, 0));
        var rebuilt = b.codes(-16, 0);
        assertNotSame(other, rebuilt);
        assertArrayEquals(other.values, rebuilt.values);
        assertEquals(other.minY, rebuilt.minY);
        assertEquals(other.maxY, rebuilt.maxY);
    }
}
