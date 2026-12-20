package org.realisticworldgen.planet;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Deposits.*;

class LeadZincTests {
    @Test void bothOresShareTheSameBoundedPod() {
        assertTrue(Type.of(Ore.ZINC).isEmpty());
        assertEquals(Type.of(Ore.LEAD),Type.carrying(Ore.ZINC));
        assertEquals(2,Type.carrying(Ore.ZINC).size());
        for(var type:List.of(Type.GALENA_ZINC,Type.SKARN_LEAD_ZINC)) {
            int lead=0,zinc=0;
            for(int seed=1;seed<=6;seed++) {
                var d=new Deposit(type,seed,-7,12,34,14,10,8,.57,0,0,0,0,false,false);
                var shifted=d.shifted(8192,-8192);
                for(int x=d.minX-2;x<=d.maxX+2;x++)for(int z=d.minZ-2;z<=d.maxZ+2;z++)
                    for(int y=d.minY-2;y<=d.maxY+2;y++){
                        var part=d.part(x,y,z);
                        assertEquals(part,d.rawPart(x,y,z));
                        assertEquals(part,shifted.part(x+8192,y,z-8192));
                        if(part==Part.ORE)lead++;
                        if(part==Part.SECOND)zinc++;
                    }
            }
            assertTrue(lead>0 && zinc>0);
            assertEquals(.40,(double)zinc/(zinc+lead),.03);
        }
    }
}