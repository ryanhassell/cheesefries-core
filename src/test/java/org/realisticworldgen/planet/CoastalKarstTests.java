package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoastalKarstTests {
    @Test void medium847AddsOnlyAShelteredMarineContact() {
        var model=new PlanetModel(847,PlanetConfig.Size.MEDIUM.config(),s->{},true,true);
        assertEquals(7247740396400995683L,model.fingerprint());
        var k=model.towerKarst;
        var fields=k.fields();
        assertEquals(4,fields.size());
        assertEquals(List.of(7471549732204498855L,4472077211328953883L,-821843561358755430L),
                fields.stream().filter(f->!f.drowned()).map(TowerKarst.Field::seed).toList());
        var bay=fields.get(3);
        assertTrue(bay.drowned());
        assertEquals(20736,bay.x());
        assertEquals(10432,bay.z());
        assertEquals(63,bay.water());
        assertEquals(168,bay.radius());
        var land=model.grid.cellAt(20800,10432);
        var wet=model.grid.neighbor(land,-1,0);
        assertTrue(TowerKarst.potential(model,land)>.06);
        assertTrue(TowerKarst.pure(model.lithology.sequence(wet)));
        assertTrue(model.height(wet)<=63&&model.height(wet)>=63-TowerKarst.DROWNED_DEEP);
        assertTrue(model.drainage.downstream(wet)<0);
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            if(Math.hypot(dx+.5,dz)*128>bay.reach()+128) continue;
            int c=model.grid.neighbor(land,dx,dz);
            assertFalse(model.rivers.contains(c)||model.lakes.lake(c)>=0||model.drainage.closed(c));
        }
        // The low-quantile near miss with no submerged carbonate must remain unclaimed.
        assertNull(k.column(13760,2752));
        var island=k.column(20713,10410);
        var lagoon=k.column(20743,10439);
        assertSame(bay,island.field);
        assertSame(bay,lagoon.field);
        assertEquals(TowerKarst.Band.TOWER,island.band);
        assertEquals(TowerKarst.Band.PLAIN,lagoon.band);
        assertTrue(island.ground>island.water&&lagoon.ground<lagoon.water);
        assertFalse(island.hasCave()||island.undercut()||lagoon.hasCave()||lagoon.undercut());
    }

    @Test void choiceComesFromGeneratorAcrossReloadAndRebuild(@TempDir Path dir) throws Exception {
        var cfg=new PlanetConfig(4096,32,8,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        Path manifest=dir.resolve("planet"),file=dir.resolve("planet.model");
        var fresh=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},false,true);
        assertTrue(fresh.coastalKarst());
        assertFalse(fresh.alpineLakeBeds());
        byte[] bytes=Files.readAllBytes(file);
        var old=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},true);
        assertTrue(old.restored&&old.alpineLakeBeds());
        assertFalse(old.coastalKarst());
        var reopened=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},true,true);
        assertTrue(reopened.restored&&reopened.coastalKarst()&&reopened.alpineLakeBeds());
        assertArrayEquals(bytes,Files.readAllBytes(file));
        Files.delete(file);
        var rebuilt=PlanetSnapshot.loadOrCreate(manifest,12,cfg,s->{},false,true);
        assertTrue(rebuilt.coastalKarst()&&!rebuilt.restored);
        assertEquals(fresh.fingerprint(),rebuilt.fingerprint());
        assertArrayEquals(bytes,Files.readAllBytes(file));
    }
}
