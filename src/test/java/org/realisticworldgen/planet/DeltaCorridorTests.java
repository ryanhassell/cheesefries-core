package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeltaCorridorTests {
    @Test void corridorMatchesEverySegmentIncludingFlaredBanksAndZeroLengthSteps() throws Exception {
        var cut=Deltas.class.getDeclaredMethod("cut",Deltas.Channel.class,long.class,double.class,double.class);
        cut.setAccessible(true);
        int dry=0,wet=0,partial=0;
        for(double half:new double[]{2,7.25,68}) for(double flare:new double[]{.5,1.6}) {
            var c=new Deltas.Channel(new double[]{-81,-30,-30,8,15,101},
                    new double[]{-15,16,16,-10,-24,3},half,flare,4,38,1.5,true);
            for(long key:new long[]{847,-8017371772679740918L}) {
                double reach=half*(1+flare)*1.25*1.9;
                for(int i=0;i<c.x.length;i++) for(int j=-48;j<=48;j++) {
                    double x=c.x[i]+j*.125,z=c.z[i]+j*reach/32;
                    double expected=full(c,key,x,z);
                    double actual=(double)cut.invoke(null,c,key,x,z);
                    assertEquals(Double.doubleToRawLongBits(expected),Double.doubleToRawLongBits(actual));
                    if(expected==0) dry++;
                    else if(expected==1) wet++;
                    else partial++;
                }
            }
        }
        assertTrue(dry>0&&wet>0&&partial>0);
    }

    // Reference scan without the distance bound.
    private static double full(Deltas.Channel c,long key,double x,double z) {
        double best=0;
        for(int i=1;i<c.x.length;i++) {
            double ax=c.x[i-1],az=c.z[i-1],dx=c.x[i]-ax,dz=c.z[i]-az;
            double len2=dx*dx+dz*dz;
            double t=len2==0?0:Noise.clamp(((x-ax)*dx+(z-az)*dz)/len2,0,1);
            double fx=ax+dx*t-x,fz=az+dz*t-z;
            double run=Noise.lerp(c.run[i-1],c.run[i],t),share=run/Math.max(1e-6,c.length());
            double half=c.half*(1+c.flare*Noise.smooth(Noise.clamp((share-.15)/.85,0,1)))
                    *(1+.25*Noise.value(key^0xBA4C,run/(c.half*9),.29,0));
            double dist2=fx*fx+fz*fz,reach=half*1.9;
            if(dist2>=reach*reach) continue;
            double bank=1-Noise.smooth(Noise.clamp((Math.sqrt(dist2)-half)/(half*.9),0,1));
            double end=1-Noise.smooth(Noise.clamp((share-.8)/.2,0,1));
            best=Math.max(best,bank*end);
        }
        return best;
    }

    @Test void nestedTerrainReadLeavesTheOuterMouthUnchanged() {
        for(var topology:PlanetConfig.Topology.values()) {
            var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.7,1,.45,63,topology,true));
            Deltas[] active={null};
            boolean[] entered={false};
            double[] nested={Double.NaN};
            var deltas=DeltaSetupTests.lake(grid,(face,u,v)->{
                if(active[0]!=null&&!entered[0]) {
                    entered[0]=true;
                    nested[0]=active[0].surface(0,0,0,79.5,63);
                }
                return 76; // Deep enough for both channels to reach open water.
            });
            double outer=deltas.surface(0,0,0,68,63);
            double inner=deltas.surface(0,0,0,79.5,63);
            assertTrue(inner<79.5);
            active[0]=deltas;
            assertEquals(outer,deltas.surface(0,0,0,68,63));
            assertTrue(entered[0]);
            assertEquals(inner,nested[0]);
        }
    }
}
