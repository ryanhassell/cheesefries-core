package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FineRoutingReuseTests {
    private static final int N=FineErosion.N,COUNT=N*N;

    @Test void alternatingFloodAndDonorPassesIgnoreStaleWorkspace() {
        var work=new FineErosion.Routing(COUNT);
        double[] z=new double[COUNT],filled=new double[COUNT],expected=new double[COUNT];
        int[] order=new int[COUNT],to=new int[COUNT],expectedOrder=new int[COUNT],expectedTo=new int[COUNT];
        boolean[] seeds=new boolean[COUNT];
        Arrays.fill(work.stack,Integer.MAX_VALUE);
        Arrays.fill(work.donors,-1);
        Arrays.fill(work.first,COUNT+1);
        Arrays.fill(work.seen,true);
        for(int pass=0;pass<=16;pass++) {
            for(int k=0;k<COUNT;k++) {
                int i=k%N,j=k/N;
                seeds[k]=i==0||j==0||i==N-1||j==N-1||(k+pass)%97==0;
                z[k]=pass==8?96:80+Math.abs(i-N/2)+Math.abs(j-N/2)+(k+pass)%5;
            }
            var fresh=new FineErosion.Routing(COUNT);
            Arrays.fill(order,-1);
            Arrays.fill(to,-1);
            if(pass%4==0) {
                Arrays.fill(filled,Double.NaN);
                FineErosion.route(z,seeds,expected,expectedOrder,expectedTo,fresh);
                FineErosion.route(z,seeds,filled,order,to,work);
                assertArrayEquals(expected,filled);
            } else {
                FineErosion.descend(z,seeds,expectedOrder,expectedTo,fresh);
                FineErosion.descend(z,seeds,order,to,work);
            }
            assertArrayEquals(expectedOrder,order);
            assertArrayEquals(expectedTo,to);
            boolean[] visited=new boolean[COUNT];
            for(int k:order) {
                assertFalse(visited[k]);
                assertTrue(to[k]==k||visited[to[k]]);
                visited[k]=true;
            }
            // The following creep pass can overwrite every heap key.
            Arrays.fill(work.scratch,Double.NaN);
        }
    }

    @Test void descentKeepsExactOutletAndSiblingOrder() {
        var work=new FineErosion.Routing(COUNT);
        double[] z=new double[COUNT];
        int[] order=new int[COUNT],to=new int[COUNT],stack=new int[COUNT];
        boolean[] seeds=new boolean[COUNT];
        for(int pass=0;pass<4;pass++) {
            for(int k=0;k<COUNT;k++) {
                int i=k%N,j=k/N;
                seeds[k]=pass==1||pass==2&&k%47==0;
                z[k]=switch(pass) {
                    case 0 -> Math.hypot(i-N/2,j-N/2);
                    case 2 -> (i*17+j*23)%31;
                    default -> 63;
                };
            }
            FineErosion.descend(z,seeds,order,to,work);
            // Reference walk from each outlet. Scan the eight possible donors
            // in row order, independent of how the routing workspace links them.
            int placed=0;
            for(int k=0;k<COUNT;k++) if(to[k]==k) {
                int top=0;stack[top++]=k;
                while(top>0) {
                    int c=stack[--top],x=c%N,y=c/N;
                    assertEquals(c,order[placed++]);
                    for(int j=Math.max(0,y-1);j<=Math.min(N-1,y+1);j++)
                        for(int i=Math.max(0,x-1);i<=Math.min(N-1,x+1);i++) {
                            int q=j*N+i;
                            if(q!=c&&to[q]==c) stack[top++]=q;
                        }
                }
            }
            assertEquals(COUNT,placed);
        }
    }

    @Test void fullQueueRespectsTiesAndThenDrainsFromOneOutlet() {
        var work=new FineErosion.Routing(COUNT);
        double[] z=new double[COUNT],filled=new double[COUNT];
        int[] order=new int[COUNT],to=new int[COUNT];
        boolean[] seeds=new boolean[COUNT];
        Arrays.fill(z,63);
        Arrays.fill(seeds,true);
        FineErosion.route(z,seeds,filled,order,to,work);
        for(int i=0;i<COUNT;i++) {
            assertEquals(i,order[i]);
            assertEquals(i,to[i]);
            assertEquals(63,filled[i]);
        }
        Arrays.fill(seeds,false);
        seeds[COUNT-1]=true;
        FineErosion.route(z,seeds,filled,order,to,work);
        assertEquals(COUNT-1,order[0]);
        for(int i=0;i<COUNT-1;i++) assertTrue(filled[to[i]]<filled[i]);
    }
}
