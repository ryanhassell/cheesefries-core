package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SodaInletTests {
    @Test void onlyNewGeneratorsMeasureTheShelfAcrossDrownedInlets(@TempDir Path dir) throws IOException {
        var old=FloodTestPlanet.SMALL;
        var snapshot=dir.resolve("inlet.model");
        PlanetSnapshot.write(snapshot,old);
        assertEquals(0,SodaLakes.of(old).shoreDistance(-6048,-608));
        assertThrows(IllegalStateException.class,()->SodaLakes.configureInletBeds(old,true));
        var m=PlanetSnapshot.read(snapshot,847,old.config);
        SodaLakes.configureInletBeds(m,true);
        assertEquals(old.fingerprint(),m.fingerprint());
        checkInlet(m);
        checkMouth(m);
        assertThrows(IllegalStateException.class,()->SodaLakes.configureInletBeds(m,false));
        assertEquals(195,old.column(-6048,-608).top(63));
        assertEquals(old.column(-5336,-3920),m.column(-5336,-3920));
    }

    private static void checkInlet(PlanetModel m) {
        var soda=SodaLakes.of(m);
        int x=-6048,z=-608;
        // At this reach end the ground was already submerged before the river cut.
        // Even the surrounding eight shore nodes all belong to this lake.
        for(int dx=-8;dx<=8;dx+=8) for(int dz=-8;dz<=8;dz+=8) {
            var s=m.sampleUnformed(x+dx,z+dz);
            assertEquals(198,s.water());
            assertEquals(22,m.lakeAt(x+dx,z+dz,s.height()));
        }
        var raw=m.sampleUnformed(x,z);
        assertEquals(0,raw.channelDistance(),1e-8);
        assertTrue(m.groundStages(x,z)[2]<198);
        assertTrue(soda.shoreDistance(x,z)>24,"false shore on drowned reach");
        var bed=m.column(x,z);
        assertEquals(198,bed.water());
        assertEquals(raw.channelDistance(),bed.channelDistance());
        assertTrue(bed.height()<raw.height());
        assertEquals(bed,m.sample(x,z));
    }

    // A channel cut through dry ground still ends the shelf even at lake grade.
    private static void checkMouth(PlanetModel m) {
        int x=-5336,z=-3920;
        var raw=m.sampleUnformed(x,z);
        assertEquals(79,raw.water());
        assertEquals(0,m.lakeAt(x,z,raw.height()));
        assertTrue(m.groundStages(x,z)[2]>raw.water());
        assertTrue(raw.channelDistance()<1);
        assertEquals(0,SodaLakes.of(m).shoreDistance(x,z));
        assertEquals(raw.height(),m.column(x,z).height());
    }
}
