package org.realisticworldgen.planet;

import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PairedSplineTests {
    @Test void pairedFieldsKeepOriginalArithmeticAtCentresEdgesAndCorners() {
        var random = new Random(-8017371772679740918L);
        for (var topology : PlanetConfig.Topology.values()) {
            var grid = new PlanetGrid(new PlanetConfig(4096, 35, 16, .55, 1, .45, 63, topology, true));
            float[] a = new float[grid.count], b = new float[grid.count];
            for (int i = 0; i < grid.count; i++) {
                a[i] = random.nextFloat() * 768 - 64;
                b[i] = i % 5 == 0 ? -0f : random.nextFloat() * 500 - 250;
            }
            double[] edges = {-1.01, -1, Math.nextUp(-1d), -1 + 1d / grid.n, -0.0, 0.0, 1 - 1d / grid.n, Math.nextDown(1d), 1, 1.01};
            for (int face = 0; face < grid.config.faces(); face++) {
                for (double u : edges) for (double v : edges) compare(grid, a, b, face, u, v);
                for (int i = 0; i < 1024; i++) compare(grid, a, b, face, random.nextDouble() * 2 - 1, random.nextDouble() * 2 - 1);
            }
        }
    }

    private static void compare(PlanetGrid grid, float[] a, float[] b, int face, double u, double v) {
        double[] first = new double[6], second = new double[6], pair = new double[12], values = new double[2];
        reference(grid,a,face,u,v,1,first);
        reference(grid,b,face,u,v,1,second);
        grid.bsplinePair(a,b,face,u,v,pair,true);
        grid.bsplinePair(a,b,face,u,v,values,false);
        same(first[0], values[0]);
        same(second[0], values[1]);
        for (int i = 0; i < 6; i++) {
            same(first[i], pair[i]);
            same(second[i], pair[i + 6]);
        }
        double[] accum = first.clone();
        reference(grid,b,face,u,v,-.375,first);
        grid.bspline(b,face,u,v,-.375,accum);
        for (int i = 0; i < 6; i++) same(first[i], accum[i]);
    }

    private static void same(double a, double b) {
        assertEquals(Double.doubleToRawLongBits(a),Double.doubleToRawLongBits(b));
    }

    // r59's independent per-field calculation.
    private static void reference(PlanetGrid grid,float[] field,int face,double u,double v,double weight,double[] out) {
        int n=grid.n;
        double gx=(u+1)*.5*n-.5,gz=(v+1)*.5*n-.5;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);double tx=gx-x,tz=gz-z;
        double[] bx=basis(tx),bz=basis(tz);
        double k=n*.5;// d/du = d/dgx * n/2: a unit of u is half a face, n cells
        for(int j=0;j<4;j++) {
            double r=0,s=0,q=0;
            for(int i=0;i<4;i++) {double f=field[grid.index(face,x-1+i,z-1+j)];r+=bx[i]*f;s+=bx[4+i]*f;q+=bx[8+i]*f;}
            out[0]+=weight*bz[j]*r;out[1]+=weight*bz[j]*s*k;out[2]+=weight*bz[4+j]*r*k;
            out[3]+=weight*bz[j]*q*k*k;out[4]+=weight*bz[4+j]*s*k*k;out[5]+=weight*bz[8+j]*r*k*k;
        }
    }
    /** The four B-spline weights at t, then their first and second derivatives. */
    private static double[] basis(double t) {
        double s=1-t;
        return new double[]{s*s*s/6,(3*t*t*t-6*t*t+4)/6,(-3*t*t*t+3*t*t+3*t+1)/6,t*t*t/6,
                -s*s/2,1.5*t*t-2*t,-1.5*t*t+t+.5,t*t/2,
                s,3*t-2,1-3*t,t};
    }
}
