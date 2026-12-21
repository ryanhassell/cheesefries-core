package org.realisticworldgen.planet;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RiverRowProjectionTests {
    private static void check(FineErosion.Chain chain,double x,double z,double cutoff,double[] row) {
        double[] fresh={row[0],row[1]};
        double hint=row[2];
        boolean accepted=chain.project(x,z,cutoff,fresh);
        assertEquals(accepted,chain.projectRow(x,z,cutoff,row));
        for(int i=0;i<2;i++)
            assertEquals(Double.doubleToRawLongBits(fresh[i]),Double.doubleToRawLongBits(row[i]));
        if(!accepted)assertEquals(hint,row[2]);
    }

    @Test void lateHintCannotWinAnEarlierTieOrSurviveAsAResult() {
        double[] x={0,1,2,3,4,5,6,7,8,7,6,5,4,3,2,1,0},z=new double[x.length];
        var c=new FineErosion.Chain(x,z);
        double[] row={0,0,15};
        check(c,.25,3,3,row);
        assertEquals(.25/16,row[1]);
        assertEquals(0,row[2]);
        check(c,2000,2,3,row);
        check(c,7.75,2,3,row);
        assertEquals(7,row[2]);
        x[10]=Double.NaN;
        row[2]=10;
        check(new FineErosion.Chain(x,z),.75,1,3,row);
    }

    @Test void rowsOfMigratedBendsAndCollapsedSegmentsMatchFreshWalks() {
        var rng=new SplittableRandom(-8017371772679740918L);
        for(int n:new int[]{1,7,8,9,16,17,32,57,128,193}) {
            double[] x=new double[n+1],z=new double[n+1],params=new double[n+1];
            for(int s=0;s<=n;s++) {
                double t=(double)s/n;
                x[s]=17584+220*t;
                z[s]=10480+44*Math.sin(t*13);
                params[s]=t*t*(3-2*t);
                if(s>0&&s%7==0) {x[s]=x[s-1];z[s]=z[s-1];}
            }
            for(var chain:new FineErosion.Chain[]{new FineErosion.Chain(x,z),new FineErosion.Chain(x,z,params)}) {
                for(int j=-24;j<=24;j++) {
                    double[] row={0,0,-1};
                    for(int i=-30;i<60;i++)check(chain,17584+8*i,10480+8*j,168,row);
                }
                for(int i=0;i<=n;i++) {
                    double[] row={0,0,rng.nextInt(n)};
                    check(chain,x[i],z[i],0,row);
                    check(chain,Math.nextUp(x[i]),Math.nextDown(z[i]),0,row);
                }
            }
        }
    }
}
