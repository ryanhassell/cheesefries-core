package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RingBasinBedTests {
    @Test void oneSnapshotCanServeEitherExplicitWorldChoiceWithoutChangingFields(@TempDir Path dir) throws IOException {
        var config = PlanetConfig.Size.SMALL.config();
        Path manifest = dir.resolve("planet"), snapshot = dir.resolve("planet.model");
        var current = PlanetSnapshot.loadOrCreate(manifest,847,config,s->{},true);
        assertFalse(current.restored);
        checkBed(current,true);
        checkSlope(current);
        byte[] settings = Files.readAllBytes(manifest), fields = Files.readAllBytes(snapshot);

        // Interleave distinct worlds with the same seed and fields. Neither cache can choose for the other.
        var legacy = PlanetSnapshot.loadOrCreate(manifest,847,config,s->{});
        assertTrue(legacy.restored);
        checkBed(legacy,false);
        var loaded = PlanetSnapshot.loadOrCreate(manifest,847,config,s->{},true);
        assertTrue(loaded.restored);
        checkBed(loaded,true);
        checkBed(legacy,false);
        checkBed(current,true);
        assertArrayEquals(settings,Files.readAllBytes(manifest));
        assertArrayEquals(fields,Files.readAllBytes(snapshot));
    }

    private static void checkBed(PlanetModel m, boolean enabled) {
        assertEquals(enabled,m.alpineLakeBeds());
        assertEquals(5627254019925890993L,m.fingerprint());
        // The collapse and a chunk border that would have a 273-block drop with mixed samplers.
        assertEquals(enabled ? 271 : 264,m.column(-5816,-1223).top(63));
        assertEquals(enabled ? 267 : 21,m.column(-5815,-1223).top(63));
        assertEquals(enabled ? 263 : -9,m.column(-5815,-1233).top(63));
        assertEquals(enabled ? 264 : -9,m.column(-5815,-1232).top(63));
        checkSeal(m,enabled);
    }

    private static void checkSlope(PlanetModel m) {
        var ring = m.wonders.stream().filter(w -> w.kind() == Wonders.Kind.RING_BASIN).findFirst().orElseThrow();
        int lake = m.lakes.lake(ring.cell());
        assertEquals(275, m.lakes.lakes().get(lake).level());
        int z = -1223;
        // Old bed went from 264 to 21 in a single block. Keep the submerged slope,
        // including where the generator uses the exact floor of a channel bed.
        int last = 275;
        for (int x = -5816; x <= -5810; x++) {
            var s = m.column(x,z);
            assertEquals(s, m.sample(x,z));
            assertEquals(lake, m.lakeAt(x,z,s.height()));
            assertEquals(275, s.water());
            assertEquals(275, s.riverWater());
            assertEquals(27941, m.channelOwner(x,z));
            assertTrue(s.channelBuilt(63));
            int bed = s.top(63);
            assertTrue(bed < last && last - bed <= 8, "Collapsed or flattened at " + x);
            assertFalse(RiverCurrents.of(m).flow(x,z).present());
            last = bed;
        }
    }

    private static void checkSeal(PlanetModel m, boolean enabled) {
        int x = -5817, z = -1223;
        var lip = m.column(x,z);
        assertEquals(283, lip.top(63));
        assertEquals(-1, m.lakeAt(x,z,lip.height()));
        assertEquals(-10.2508102713, CaveSeal.floor(m,x,z,lip), 1e-8);
        var bed = m.column(-5814,z);
        assertEquals(enabled ? 264 : -9,bed.top(63));
        assertEquals(-22.3167311892, CaveSeal.floor(m,-5814,z,bed), 1e-8);
        assertEquals(CaveSeal.floor(m,-5814,z,bed),CaveSeal.floor(m,-5814,z,m.sample(-5814,z)));
    }
}
