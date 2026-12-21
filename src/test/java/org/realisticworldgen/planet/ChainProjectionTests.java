package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class ChainProjectionTests {
    // Walk every segment in the original order, including the exact station arithmetic.
    private static void compare(FineErosion.Chain c,double x,double z) {
        double best=Double.POSITIVE_INFINITY,at=0;
        for(int s=0;s<c.n;s++) {
            double ax=c.ax[s],az=c.az[s],vx=c.vx[s],vz=c.vz[s],vv=c.vv[s];
            double t=vv>0?Noise.clamp(((x-ax)*vx+(z-az)*vz)/vv,0,1):0;
            double dx=x-ax-vx*t,dz=z-az-vz*t,d=dx*dx+dz*dz;
            if(d<best) {
                best=d;
                at=c.parameter==null?(s+t)/c.n:Noise.lerp(c.parameter[s],c.parameter[s+1],t);
            }
        }
        double[] out={-1,-2};
        assertTrue(c.project(x,z,Double.POSITIVE_INFINITY,out));
        assertEquals(Double.doubleToRawLongBits(Math.sqrt(best)),Double.doubleToRawLongBits(out[0]));
        assertEquals(Double.doubleToRawLongBits(at),Double.doubleToRawLongBits(out[1]));
    }

    @Test void uniformAndMigratedStationsAgreeBitForBit() {
        var random=new SplittableRandom(-8017371772679740918L);
        for(int n:new int[]{1,5,7,8,9,15,16,17,32,57,64,128,193}) {
            double[] x=new double[n+1],z=new double[n+1],t=new double[n+1];
            for(int i=0;i<=n;i++) {
                double f=(double)i/n;
                t[i]=f*f*(3-2*f);
                x[i]=17584+220*f;
                z[i]=10480+44*Math.sin(13*f);
                if(i>0&&i%11==0) {x[i]=x[i-1];z[i]=z[i-1];}
            }
            for(var c:new FineErosion.Chain[]{new FineErosion.Chain(x,z),new FineErosion.Chain(x,z,t)}) {
                for(int i=0;i<=n;i++) {
                    compare(c,x[i],z[i]);
                    compare(c,Math.nextDown(x[i]),Math.nextUp(z[i]));
                }
                for(int i=0;i<300;i++) compare(c,17584+random.nextDouble(-200,400),10480+random.nextDouble(-250,250));
            }
        }
    }

    @Test void earliestSegmentWinsAnExactTieAcrossGroups() {
        double[] x={0,1,2,3,4,5,6,7,8,7,6,5,4,3,2,1,0},z=new double[x.length];
        var chain=new FineErosion.Chain(x,z);
        double[] out=new double[2];
        assertTrue(chain.project(.25,3,3,out));
        assertEquals(3,out[0]);
        assertEquals(.25/16,out[1]);
        compare(chain,8,0);
        compare(chain,-0.0,-0.0);
    }

    @Test void cutoffRejectionLeavesOutputsAloneAndNaNBoxesCannotHideValidSegments() {
        double[] x={0,1,2,3,4,5,6,7,8,9,10,11,12},z=new double[x.length];
        double[] out={-1,-2};
        var chain=new FineErosion.Chain(x,z);
        assertFalse(chain.project(11,Math.nextUp(4.0),3,out));
        assertArrayEquals(new double[]{-1,-2},out);
        assertTrue(chain.project(11,4,3,out));
        x[9]=Double.NaN;
        compare(new FineErosion.Chain(x,z),11.75,1);
        compare(new FineErosion.Chain(new double[]{0,Double.MAX_VALUE},new double[2]),-1,0);
        compare(new FineErosion.Chain(new double[]{0},new double[1]),0,0);
    }
}
