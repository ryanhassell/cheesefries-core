package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.FineErosion.*;

@Isolated
class ErosionArrayLifetimeTests {
    private static float value(Sparse field,int k) {return field==null?0f:field.get(k);}

    @Test void seaAndLandPackOnlyFinalValuesAfterWorkspaceReuse() {
        var previous=FineErosion.probe;
        String cache=System.clearProperty("rwg.tileCache");
        try {
            var model=new PlanetModel(847,new PlanetConfig(4096,32,8,.9,1,.45,63,
                    PlanetConfig.Topology.BOUNDED,true,.25,.75));
            var erosion=new FineErosion(model);
            var captured=new AtomicReference<Probe>();
            FineErosion.probe=captured::set;
            int protectedCells=0,changed=0;
            for(int[] pos:new int[][]{{2,0},{2,1},{3,0},{3,1}}) {
                captured.set(null);
                var tile=erosion.tileAt(0,pos[0],pos[1]);
                var view=captured.get();
                if(view==null)continue;
                assertEquals(pos[0],view.tx());
                assertEquals(pos[1],view.tz());
                for(int i=0;i<SIDE*SIDE;i++) {
                    int k=(KEEP+i/SIDE)*N+KEEP+i%SIDE;
                    float delta=tile.change()==null?0f:tile.change()[i];
                    assertEquals(Float.floatToRawIntBits(view.change()[k]),Float.floatToRawIntBits(delta));
                    if(delta!=0)changed++;
                    if(view.protectedGround()[k]) {
                        protectedCells++;
                        assertEquals(0,Float.floatToRawIntBits(delta));
                        assertEquals(0,Float.floatToRawIntBits(value(tile.deposit(),i)));
                        assertEquals(0,Float.floatToRawIntBits(value(tile.talus(),i)));
                    }
                    double start=view.start()==null?Double.POSITIVE_INFINITY:view.start()[k];
                    float expected=Double.isInfinite(start)?0f:(float)Math.max(1,view.uncarved()[k]-start);
                    assertEquals(expected,value(tile.planed(),i));
                }
            }
            assertTrue(protectedCells>0);
            assertTrue(changed>0);
        } finally {
            FineErosion.probe=previous;
            if(cache!=null)System.setProperty("rwg.tileCache",cache);
        }
    }
}
