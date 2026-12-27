package org.realisticworldgen.surf;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RapidBoundaryTests {
    // Each source is a different chunk from the drop. Nothing changes in the resident plan.
    @Test void losingEitherTreadStopsBothHalvesOfAScatteredLipUntilRestored() {
        for (int axis : new int[]{0,1}) for (int sign : new int[]{-1,1}) {
            var river = new SurfSampler() {
                public int waterTop(int x,int z) { return sign*((axis==0?x:z)+.5)<0?70:68; }
                public int floorTop(int x,int z) { return waterTop(x,z)-2; }
                public int flags(int x,int z) { return ROCKY; }
            };
            var field = SurfField.build(river,-24,-24,48,63,1,0,0);
            var plan = RapidSprayModel.plan(field);
            var model = new RapidSprayModel();
            var rng = new Random(612);
            class View implements RapidSprayModel.Sink {
                int lost, upper, lower;
                public boolean lipCell(int x,int z) { return river.waterTop(x,z)!=lost; }
                public void particle(RapidSprayModel.Kind kind,double x,double y,double z,double dx,double dy,double dz) {
                    int bx=(int)Math.floor(x), bz=(int)Math.floor(z);
                    if (!lipCell(bx,bz)) return; // existing destination test
                    assertEquals(0,dy);
                    assertTrue(sign*(axis==0?dx:dz)>0);
                    if (river.waterTop(bx,bz)==70) upper++; else lower++;
                }
            }
            int tick=0;
            for (int lost : new int[]{0,70,68,0}) {
                var view = new View();
                view.lost=lost;
                for (int t=0;t<8;t++) {
                    double bid=model.want(plan,0,71,0,false,RapidSprayModel.Live.FIELD,(x,y,z)->true,tick++);
                    model.emit(Math.min(40,bid),rng::nextDouble,view);
                }
                if (lost==0) assertTrue(view.upper>0 && view.lower>0);
                else assertEquals(0,view.upper+view.lower,"lost tread "+lost);
            }
        }
    }
}
