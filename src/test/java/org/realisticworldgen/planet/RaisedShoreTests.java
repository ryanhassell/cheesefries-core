package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RaisedShoreTests {
    @Test void highstandDropoutIsNotAnInterpolatableHeight() {
        var stages=RaisedShores.stages(847);
        var a=RaisedShores.levels(stages,.142747,150);
        var b=RaisedShores.levels(stages,.157996,150);
        // Medium 847, cells 188225 and 188737. Their youngest kept stages differ.
        assertTrue(a[0]-b[0]>20);
        assertEquals(0,RaisedShores.levels(stages,0,150).length);
        assertEquals(0,RaisedShores.levels(stages,-.2,150).length);
        assertEquals(0,RaisedShores.levels(stages,.16,10).length);
        for(int j=1;j<b.length;j++) assertTrue(b[j]-b[j-1]>=6);
    }

    @Test void theBenchAndRetreatingRiserShareAnUnbrokenMonotoneSurface() {
        var flight=new RaisedShores.Flight(0,10,false,new double[]{10,35,70});
        double last=10;
        int flat=0,steep=0;
        for(int i=1;i<=600;i++) {
            double h=10+i*.1,y=h+RaisedShores.offset(flight,h,0);
            assertTrue(y>=last&&y>=h-35&&y<=h+.2);
            if(y-last<.01) flat++;
            if(y-last>.3) steep++;
            last=y;
        }
        assertTrue(flat>360&&steep>50);
        assertEquals(70,last,1e-9);
        assertEquals(0,RaisedShores.offset(flight,0,1));
        assertEquals(0,RaisedShores.offset(flight,90,-1));
        assertNotEquals(RaisedShores.offset(flight,30,-1),RaisedShores.offset(flight,30,1));
    }

    @Test void youngerTreadCannotCutIntoTheModernBerm() {
        var f=new RaisedShores.Flight(0,8,false,new double[]{3,25,64});
        for(double w:new double[]{-1,0,1}) {
            double last=0;
            for(int j=0;j<=660;j++) {
                double h=j/10.0,y=h+RaisedShores.offset(f,h,w);
                assertTrue(y>=last);
                if(h<=Shores.BERM+1) assertEquals(h,y);
                else assertTrue(y>Shores.BERM+1);
                last=y;
            }
        }
    }

    @Test void reboundNeedsFormerIceAndOnlyAddsBrokenRidges() {
        assertEquals(0,RaisedShores.ridges(0,11).length);
        var r=RaisedShores.ridges(40,11);
        assertTrue(r.length>=6&&r.length<=14);
        var f=new RaisedShores.Flight(0,10,true,r);
        for(int i=2;i<r.length;i++) assertTrue(r[i]-r[i-1]>r[i-1]-r[i-2]);
        assertEquals(40,r[r.length-1],1e-9);
        assertTrue(RaisedShores.offset(f,40,0)>1);
        assertEquals(0,RaisedShores.offset(f,40,-1));
    }

    @Test void theSavedGeneratorAloneChoosesTheFlight(@TempDir Path dir) throws IOException {
        var c=new PlanetConfig(4096,32,8,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        Path a=dir.resolve("old"),b=dir.resolve("new");
        var old=PlanetSnapshot.loadOrCreate(a,12,c,s->{},true,true,true);
        var fresh=PlanetSnapshot.loadOrCreate(b,12,c,s->{},true,true,false,true);
        assertFalse(old.raisedShores());
        assertTrue(fresh.raisedShores());
        assertFalse(fresh.taperedSeaStacks());
        assertArrayEquals(Files.readAllBytes(a),Files.readAllBytes(b));
        var snapshot=dir.resolve("old.model");
        assertArrayEquals(Files.readAllBytes(snapshot),Files.readAllBytes(dir.resolve("new.model")));
        for(boolean stacks:new boolean[]{false,true}) for(boolean enabled:new boolean[]{false,true}) {
            var m=PlanetSnapshot.read(snapshot,12,c,true,true,stacks,enabled);
            assertTrue(m.restored);
            assertEquals(stacks,m.taperedSeaStacks());
            assertEquals(enabled,m.raisedShores());
            assertEquals(old.fingerprint(),m.fingerprint());
        }
        Files.delete(dir.resolve("new.model"));
        assertTrue(PlanetSnapshot.loadOrCreate(b,12,c,s->{},true,true,false,true).raisedShores());
        assertArrayEquals(Files.readAllBytes(snapshot),Files.readAllBytes(dir.resolve("new.model")));
    }
}
