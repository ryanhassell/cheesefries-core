package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShelfDistanceTests {
    // Original float-rounded heap walk. Reachability, distance ties and stale entries
    // are compared before the layout's cap or any interpolation can hide differences.
    private static void check(int w,int h,int step,boolean[] shelf,boolean into,boolean[] seeds) {
        float[] d=new float[w*h];
        Arrays.fill(d,Float.POSITIVE_INFINITY);
        var queue=new PriorityQueue<double[]>(Comparator.comparingDouble(a->a[0]));
        for(int i=0;i<d.length;i++) if(seeds[i]) {
            d[i]=0;
            queue.add(new double[]{0,i});
        }
        float[] actual=d.clone();
        IceShelves.Layout.chamfer(w,h,step,actual,shelf,into);
        while(!queue.isEmpty()) {
            var top=queue.poll();
            int at=(int)top[1];
            if(top[0]>d[at]) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int x=at%w+dx,z=at/w+dz;
                if((dx==0&&dz==0)||x<0||z<0||x>=w||z>=h) continue;
                int to=z*w+x;
                if(shelf[to]!=into) continue;
                float next=(float)(top[0]+step*Math.hypot(dx,dz));
                if(next<d[to]) {
                    d[to]=next;
                    queue.add(new double[]{next,to});
                }
            }
        }
        for(int i=0;i<d.length;i++)
            assertEquals(Float.floatToRawIntBits(d[i]),Float.floatToRawIntBits(actual[i]));
    }

    private static void masks(long seed) {
        Random random=new Random(seed);
        int w=117,h=95;
        boolean[] shelf=new boolean[w*h],land=new boolean[w*h];
        for(int step=8;step<=24;step+=4) {
            for(int i=0;i<shelf.length;i++) {
                shelf[i]=random.nextInt(10)<7;
                land[i]=!shelf[i]&&random.nextInt(5)==0;
            }
            check(w,h,step,shelf,true,land);
            check(w,h,step,shelf,false,shelf);
        }
    }

    @Test void concurrentLayoutsHaveSeparateFrontiers() throws Exception {
        var start=new CyclicBarrier(2);
        FutureTask<Void> other=new FutureTask<>(()->{
            start.await();
            masks(-8017371772679740918L);
            return null;
        });
        Thread.ofPlatform().start(other);
        start.await();
        masks(847L);
        other.get();
    }

    @Test void noSourcesAllSourcesAndLongDiagonalPaths() {
        int w=441,h=249;
        boolean[] shelf=new boolean[w*h];
        check(w,h,8,shelf,false,shelf);
        shelf[0]=true;
        shelf[w*h-1]=true;
        for(int step=8;step<=24;step+=4) check(w,h,step,shelf,false,shelf);
        Arrays.fill(shelf,true);
        check(w,h,24,shelf,false,shelf);
    }

    @Test void oneDimensionalRastersAndDisconnectedLand() {
        boolean[] shelf={true,false,false,false,true,true,false,true};
        boolean[] land={false,true,false,false,false,false,false,false};
        check(8,1,12,shelf,true,land);
        check(1,8,12,shelf,false,shelf);
    }
}
