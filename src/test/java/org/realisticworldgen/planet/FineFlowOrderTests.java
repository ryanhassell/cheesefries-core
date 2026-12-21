package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.PriorityQueue;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FineFlowOrderTests {
    private static final int N=FineErosion.N,COUNT=N*N;
    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};

    @Test void flatsAndNewArrivalsMatchOneGlobalHeap() {
        var work=new FineErosion.Routing(COUNT);
        var rng=new Random(847);
        double[] z=new double[COUNT];
        boolean[] held=new boolean[COUNT];
        for(int pass=0;pass<7;pass++) {
            for(int k=0;k<COUNT;k++) {
                int x=k%N,y=k/N;
                held[k]=x==0||y==0||x==N-1||y==N-1||pass==0||k%7==0;
                z[k]=switch(pass) {
                    case 0 -> 63;
                    case 1 -> held[k]?63:61; // flat lake with unheld holes
                    case 2 -> (k&1)==0?0.0:-0.0;
                    case 3 -> 63+rng.nextInt(6)*0.0001;
                    case 4 -> 90+((x+y)&1); // four equal axial slopes
                    case 5 -> 0x1.0p42; // adding 1e-4 rounds back into the tie
                    default -> rng.nextBoolean()?63:400*rng.nextDouble()-20;
                };
            }
            if(pass==1) z[COUNT-1]=500; // new arrivals share the active bucket
            compare(work,z,held);
        }
    }

    private static void compare(FineErosion.Routing work,double[] z,boolean[] held) {
        int[] order=new int[COUNT],to=new int[COUNT],expected=new int[COUNT];
        double[] actual=new double[COUNT],filled=z.clone();
        FineErosion.route(z,held,actual,order,to,work);
        var queue=new PriorityQueue<Integer>((a,b)->filled[a]==filled[b]
                ?Integer.compare(a,b):Double.compare(filled[a],filled[b]));
        boolean[] seen=held.clone();
        Arrays.fill(expected,-1);
        for(int k=0;k<COUNT;k++) if(held[k]) {queue.add(k);expected[k]=k;}
        for(int i=0;i<COUNT;i++) {
            int k=queue.remove();
            assertEquals(k,order[i]);
            assertEquals(Double.doubleToRawLongBits(filled[k]),Double.doubleToRawLongBits(actual[k]));
            for(int y=Math.max(0,k/N-1);y<=Math.min(N-1,k/N+1);y++)
                for(int x=Math.max(0,k%N-1);x<=Math.min(N-1,k%N+1);x++) {
                    int n=y*N+x;
                    if(seen[n]) continue;
                    seen[n]=true;
                    if(z[n]<=filled[k]+1e-4) {filled[n]=filled[k]+1e-4;expected[n]=k;}
                    queue.add(n);
                }
        }
        for(int k=0;k<COUNT;k++) if(expected[k]<0) expected[k]=downhill(k,filled,true);
        assertArrayEquals(expected,to);
        FineErosion.descend(z,held,order,to,work);
        for(int k=0;k<COUNT;k++) expected[k]=held[k]?k:downhill(k,z,false);
        assertArrayEquals(expected,to);
    }

    private static int downhill(int k,double[] surface,boolean flood) {
        int to=flood?-1:k;
        double best=0;
        for(int d=0;d<8;d++) {
            int x=k%N+DX[d],y=k/N+DZ[d];
            if(x<0||x>=N||y<0||y>=N) continue;
            int n=y*N+x;
            double distance=FineErosion.CELL*(d<4?1:Math.sqrt(2));
            double slope=(surface[k]-surface[n])/distance;
            if(slope>best||(flood&&slope==best&&n<to)) {best=slope;to=n;}
        }
        return to;
    }
}
