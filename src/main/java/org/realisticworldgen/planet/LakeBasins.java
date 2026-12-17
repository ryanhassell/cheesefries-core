package org.realisticworldgen.planet;

import java.util.*;

/** Bounded regional subsidence in low-gradient continental crust. Drainage subsequently determines the water level. */
final class LakeBasins {
    private LakeBasins() {}
    private record Candidate(int index,double score) {}
    static void carve(PlanetGrid grid,float[] height,float[] age,float[] continental,float[] uplift,long seed) {
        var config=grid.config;int limit=(int)Math.round(config.plates()*config.lakeFrequency()/4);
        if(limit==0) return;
        var candidates=new ArrayList<Candidate>();
        for(int i=0;i<grid.count;i++) {
            if(height[i]<config.seaLevel()+30||height[i]>config.seaLevel()+115||continental[i]<.18) continue;
            double gx=height[grid.neighbor(i,1,0)]-height[grid.neighbor(i,-1,0)];
            double gz=height[grid.neighbor(i,0,1)]-height[grid.neighbor(i,0,-1)];
            double gradient=Math.hypot(gx,gz);
            if(gradient>14) continue;
            double score=gradient+Math.abs(uplift[i])*.04-age[i]*2+Noise.unit(seed+i*137L);
            candidates.add(new Candidate(i,score));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).thenComparingInt(Candidate::index));
        var selected=new ArrayList<Integer>();
        for(var candidate:candidates) {
            int center=candidate.index;boolean near=false;
            for(int prior:selected) if(grid.face(prior)==grid.face(center)&&Math.hypot(grid.x(prior)-grid.x(center),grid.z(prior)-grid.z(center))<9) {near=true;break;}
            if(near) continue;
            double radius=1.8+age[center],depth=18+age[center]*14;
            Set<Integer> affected=new HashSet<>();
            for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
                double r=Math.hypot(dx,dz*.85)/radius;if(r>=1) continue;
                int cell=grid.neighbor(center,dx,dz);if(!affected.add(cell)) continue;
                // A compact bowl with an intact outer rim, suitable for a spillway rather than a fabricated flat water plane.
                height[cell]=(float)Math.max(config.seaLevel()+8,height[cell]-depth*Math.pow(1-r*r,2));
            }
            selected.add(center);if(selected.size()>=limit) break;
        }
    }
}
