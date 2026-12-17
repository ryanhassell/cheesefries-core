package org.realisticworldgen.planet;

import java.util.*;

/** Finite pre-generation incision through shallow closed depressions, before persistent lake basins. */
final class DrainageBreaching {
    private DrainageBreaching() {}
    static void carve(PlanetGrid grid,float[] height) {
        float[] rain=new float[grid.count];Arrays.fill(rain,.5f);
        Drainage routes=new Drainage(grid,height,rain,grid.config.seaLevel());
        var sinks=new ArrayList<Integer>();
        for(int i=0;i<grid.count;i++) {
            double depth=routes.spill(i)-height[i];
            if(height[i]<=grid.config.seaLevel()+2||depth<.1||depth>28)continue;
            boolean bottom=true;
            for(int dz=-1;dz<=1&&bottom;dz++)for(int dx=-1;dx<=1;dx++)
                if(height[grid.neighbor(i,dx,dz)]<height[i]) {bottom=false;break;}
            if(bottom)sinks.add(i);
        }
        sinks.sort(Comparator.<Integer>comparingDouble(i->height[i]).thenComparingInt(i->i));
        int[] path=new int[128];
        for(int sink:sinks) {
            float grade=height[sink]-.15f;int count=0,cell=routes.downstream(sink);
            while(cell>=0&&height[cell]>grade&&count<path.length) {
                path[count++]=cell;cell=routes.downstream(cell);grade-=.025f;
            }
            if(count==path.length)continue; // Keep a large basin instead of an unbounded excavation.
            grade=height[sink]-.15f;
            for(int k=0;k<count;k++) {height[path[k]]=Math.min(height[path[k]],grade);grade-=.025f;}
        }
    }
}
