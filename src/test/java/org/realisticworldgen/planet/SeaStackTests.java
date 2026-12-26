package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SeaStackTests {
    @Test void theGeneratorOwnsTheProfileEvenAfterLossOfTheCachedFields(@TempDir Path dir) throws Exception {
        var cfg=new PlanetConfig(4096,32,8,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var manifest=dir.resolve("planet");
        var file=dir.resolve("planet.model");
        var original=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},true,true);
        assertFalse(original.taperedSeaStacks());
        byte[] metadata=Files.readAllBytes(manifest),fields=Files.readAllBytes(file);
        // A mismatched generator must refuse this manifest without replacing either file.
        assertThrows(java.io.IOException.class,
                ()->PlanetSnapshot.loadOrCreate(manifest,13,cfg,s->{},true,true,true));
        assertArrayEquals(metadata,Files.readAllBytes(manifest));
        assertArrayEquals(fields,Files.readAllBytes(file));
        for(boolean enabled:new boolean[]{false,true}) {
            var loaded=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},true,true,enabled);
            assertTrue(loaded.restored);
            assertEquals(enabled,loaded.taperedSeaStacks());
            assertEquals(original.landmarks.sites(),loaded.landmarks.sites());
            assertEquals(original.fingerprint(),loaded.fingerprint());
            assertArrayEquals(fields,Files.readAllBytes(file));
            Files.delete(file);
            var rebuilt=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},true,true,enabled);
            assertFalse(rebuilt.restored);
            assertEquals(enabled,rebuilt.taperedSeaStacks());
            assertEquals(loaded.landmarks.sites(),rebuilt.landmarks.sites());
            assertArrayEquals(metadata,Files.readAllBytes(manifest));
            assertArrayEquals(fields,Files.readAllBytes(file));
            var reopened=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},true,true,enabled);
            assertEquals(enabled,reopened.taperedSeaStacks());
            assertEquals(9,original.landmarks.count(Landmarks.Kind.SEA_STACK));
            for(var site:original.landmarks.sites()) if(site.kind()==Landmarks.Kind.SEA_STACK) {
                var p=original.grid.block(original.grid.face(site.cell()),site.x(),site.z());
                for(int dx=-32;dx<=32;dx+=4) {
                    double expected=loaded.uncarvedHeight(p[0]+dx,p[1]);
                    assertEquals(expected,rebuilt.uncarvedHeight(p[0]+dx,p[1]));
                    assertEquals(expected,reopened.uncarvedHeight(p[0]+dx,p[1]));
                    assertEquals(expected,original.uncarvedHeight(p[0]+dx,p[1]));
                    if(site.cell()!=925) continue;
                    double u=(p[0]+dx)*2/cfg.side(),v=p[1]*2/cfg.side();
                    double before=original.groundForProfile(0,u,v);
                    double after=loaded.groundForProfile(0,u,v);
                    assertEquals(after,rebuilt.groundForProfile(0,u,v));
                    assertEquals(after,reopened.groundForProfile(0,u,v));
                    if(!enabled||Math.abs(dx)>=32||before<=63) assertEquals(before,after);
                    if(enabled&&dx==0) {
                        assertTrue(before>90);
                        assertTrue(after>=72&&after<=81);
                        assertTrue(after>loaded.groundForProfile(0,u+8./cfg.side(),v));
                    }
                }
            }
        }
        assertFalse(PlanetSnapshot.read(file,12,cfg,true,true).taperedSeaStacks());
        var independent=PlanetSnapshot.read(file,12,cfg,false,false,true);
        assertTrue(independent.taperedSeaStacks());
        assertFalse(independent.coastalKarst()||independent.alpineLakeBeds());
    }
}
