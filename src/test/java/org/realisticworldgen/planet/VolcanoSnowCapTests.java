package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VolcanoSnowCapTests {
    @Test void snowAccumulatesOnRockBeforeItFormsASolidBody() {
        var e=new Volcanoes.Edifice(0,Volcanoes.Kind.STRATO,Volcanoes.Setting.ARC,0,0,0,420,130,80,
                1,1,0,20,10,Volcanoes.OPEN,0,.5,.4,.2,false,0,0,0,7);
        assertNull(Volcanoes.capFor(e,0,0,0));
        for(int i=1;i<200;i++) {
            double rise=i/10.;
            var cap=Volcanoes.capFor(e,0,0,rise);
            if(rise>=Volcanoes.SNOW_EDGE)assertNotNull(cap);
            if(cap!=null) {
                assertEquals(0,cap.thickness());
                assertEquals(1+(int)Math.floor(7*rise/20),cap.layers());
            }
        }
        var cap=Volcanoes.capFor(e,0,0,20);
        assertEquals(1,cap.thickness());
        assertEquals(0,cap.layers());
        assertEquals(7,cap.edge(2,false).layers());
        assertSame(cap,cap.edge(2,true));
        assertSame(cap,cap.edge(1,false));
        assertTrue(Volcanoes.capFor(e,0,0,30).ice());
    }
}
