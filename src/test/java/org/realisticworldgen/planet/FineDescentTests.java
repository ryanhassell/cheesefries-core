package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FineDescentTests {
    private static final int N=FineErosion.N,COUNT=N*N;
    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};

    private static int[] check(double[] height,boolean[] held,FineErosion.Routing work) {
        int[] order=new int[COUNT],receiver=new int[COUNT],expected=new int[COUNT];
        FineErosion.descend(height,held,order,receiver,work);
        for(int k=0;k<COUNT;k++) {
            expected[k]=k;
            if(held[k]) continue;
            double best=0;
            for(int d=0;d<8;d++) {
                int x=k%N+DX[d],z=k/N+DZ[d];
                if(x<0||x>=N||z<0||z>=N) continue;
                int n=z*N+x;
                double slope=(height[k]-height[n])/(FineErosion.CELL*(d<4?1:Math.sqrt(2)));
                if(slope>best) {best=slope;expected[k]=n;}
            }
        }
        assertArrayEquals(expected,receiver);
        return receiver;
    }

    @Test void earlierDirectionWinsEvenWhenDifferentDropsRoundToOneSlope() {
        double length=FineErosion.CELL*Math.sqrt(2);
        double drop=1.5;
        for(int i=0;i<64&&drop/length!=Math.nextUp(drop)/length;i++) drop=Math.nextUp(drop);
        assertEquals(drop/length,Math.nextUp(drop)/length);
        int k=(N/2)*N+N/2;
        double[] h=new double[COUNT];
        boolean[] held=new boolean[COUNT];
        Arrays.fill(held,true);
        held[k]=false;
        h[k+N+1]=-drop;
        h[k-N-1]=-Math.nextUp(drop);
        var work=new FineErosion.Routing(COUNT);
        assertEquals(k+N+1,check(h,held,work)[k]);
        h[k+1]=-FineErosion.CELL;
        h[k+N+1]=-length;
        assertEquals(k+1,check(h,held,work)[k]);
        h[k+1]=Double.NaN;
        assertEquals(k+N+1,check(h,held,work)[k]);
    }

    @Test void mixedSlopesFlatsAndOpenBordersMatchOrderedScan() {
        var random=new Random(847);
        var work=new FineErosion.Routing(COUNT);
        boolean[] held=new boolean[COUNT];
        double[] h=new double[COUNT];
        for(int pass=0;pass<5;pass++) {
            for(int k=0;k<COUNT;k++) {
                held[k]=random.nextInt(13)==0;
                h[k]=switch(pass) {
                    case 0 -> 63+random.nextInt(4);
                    case 1 -> (k&1)==0?-0.0:Double.MIN_VALUE;
                    case 2 -> Math.nextUp(63.0)*random.nextDouble();
                    case 3 -> 63+Math.ulp(63.0)*random.nextInt(7);
                    default -> k%7==0?Double.NaN:k%11==0?Double.POSITIVE_INFINITY:random.nextDouble();
                };
            }
            check(h,held,work);
        }
    }
}
