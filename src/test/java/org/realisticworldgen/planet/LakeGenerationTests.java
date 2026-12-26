package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class LakeGenerationTests {
    @Test void missingSnapshotCanRecoverThePreShelfPlanet(@TempDir Path dir) throws IOException {
        var config = new PlanetConfig(8192,96,8,.5,1,.45,63,PlanetConfig.Topology.BOUNDED,true,1,0);
        var manifest = dir.resolve("previous.rwp");
        var old = new PlanetModel(5,config,s->{},RiverFormOptions.PRODUCTION,false);
        PlanetStore.verifyOrCreate(manifest,old);
        var fresh = PlanetSnapshot.loadOrCreate(dir.resolve("fresh.rwp"),5,config,s->{});
        assertNotEquals(old.fingerprint(),fresh.fingerprint(), "Fixture should exercise changed lake terrain");
        var recovered = PlanetSnapshot.loadOrCreate(manifest,5,config,s->{});
        assertEquals(old.fingerprint(), recovered.fingerprint());
        assertEquals(old.wonders, recovered.wonders);
        assertEquals(old.lakes.lakes(), recovered.lakes.lakes());
        assertEquals(old.fingerprint(), PlanetSnapshot.loadOrCreate(manifest,5,config,s->{}).fingerprint());
    }

    @Test void bedChoiceSurvivesMissingSnapshotWithOrWithoutShelfFallback(@TempDir Path dir) throws IOException {
        var config = new PlanetConfig(8192,96,8,.5,1,.45,63,PlanetConfig.Topology.BOUNDED,true,1,0);
        for (boolean shelves : new boolean[]{false,true}) {
            var source = new PlanetModel(5,config,s->{},RiverFormOptions.PRODUCTION,shelves);
            assertFalse(source.alpineLakeBeds());
            var manifest = dir.resolve("shelves-" + shelves);
            PlanetStore.verifyOrCreate(manifest,source);
            var rebuilt = PlanetSnapshot.loadOrCreate(manifest,5,config,s->{},true);
            assertFalse(rebuilt.restored);
            assertTrue(rebuilt.alpineLakeBeds());
            assertEquals(source.fingerprint(),rebuilt.fingerprint());
            var snapshot = manifest.resolveSibling(manifest.getFileName()+".model");
            assertTrue(PlanetSnapshot.read(snapshot,5,config,true).alpineLakeBeds());
            assertFalse(PlanetSnapshot.read(snapshot,5,config).alpineLakeBeds());
        }
    }

    @Test void inlandSeaRimVariesAndItsMouthRemainsOpen() {
        var sea = new Wonders.Wonder(Wonders.Kind.INLAND_SEA,15495,14,10,0,68,95);
        assertEquals(-68, Wonders.displacement(sea,0,0));
        double strongest = 0, weakest = 95;
        for (int i = 0; i < 32; i++) {
            double theta = Math.PI * (.5 + i / 32.);
            double ridge = 0;
            for (int j = 0; j <= 140; j++) {
                double x = .01*j*14, z = .01*j*10;
                assertTrue(Wonders.displacement(sea,x,0) <= 0, "Raised a dam across the strait");
                double rise = Wonders.displacement(sea,x*Math.cos(theta),z*Math.sin(theta));
                if (j >= 128) assertEquals(0,rise,1e-9);
                ridge = Math.max(ridge,rise);
            }
            strongest = Math.max(strongest,ridge);
            weakest = Math.min(weakest,ridge);
        }
        assertTrue(strongest > 35 && strongest - weakest > 25, "Uniform ring of mountains");
    }
}
