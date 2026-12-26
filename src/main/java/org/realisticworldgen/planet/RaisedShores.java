package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Emerged shorelines of a bounded planet. Derived only from restored coarse fields.
 * A flight has one datum per highstand along the entire run. Never interpolate two
 * compact level lists by index: losing MIS 5c can move the first tread by 21 m. */
final class RaisedShores {
    private static final long SALT=0x4A15EDC0A57L;
    private static final double[] AGE={80,105,125,210,330,410},SEA={-19,-14,6,-6,4,8};
    private final int sea,n;
    private final long seed;
    private final double width;
    private final byte[] band;
    private final Flight[] flights;

    record Stage(int id,double age,double sea) {}
    record Flight(int origin,int cells,boolean rebound,double[] levels) {}
    private record Site(int cell,boolean rebound,double rate,double[] levels,double score) {}
    private record Run(List<Site> sites,double score) {}

    static Stage[] stages(long seed) {
        var high=PaleoBaseLevels.stages(seed)[1];
        var out=new Stage[AGE.length];
        for(int i=0;i<out.length;i++) {
            long h=Noise.mix(seed^SALT*(i+1));
            out[i]=i==2?new Stage(i,high.ageKa(),high.sea()):new Stage(i,
                    AGE[i]*(1+.1*((h&65535)/32767.5-1)),SEA[i]*(1+.12*(((h>>>16)&65535)/32767.5-1)));
        }
        Arrays.sort(out,Comparator.comparingDouble(Stage::age));
        return out;
    }

    static double[] levels(Stage[] stages,double rate,double rise) {
        if(rate<=0) return new double[0];
        double[] kept=new double[stages.length];int count=0;
        for(var stage:stages) {
            double h=stage.sea+rate*stage.age;
            if(h<3||h>110||h>rise-4||count>0&&h-kept[count-1]<6) continue;
            kept[count++]=h;
        }
        return count<3?new double[0]:Arrays.copyOf(kept,count);
    }

    static double[] ridges(double limit,long key) {
        if(limit<12) return new double[0];
        int count=6+(int)(9*Noise.unit(key));
        // The earliest ridges, now highest, record the fastest rebound.
        while(count>6&&(limit-2)*.25/(Math.pow(1.25,count-1)-1)<1) count--;
        double[] kept=new double[count];
        for(int i=0;i<count;i++) kept[i]=2+(limit-2)*(Math.pow(1.25,i)-1)/(Math.pow(1.25,count-1)-1);
        return kept;
    }

    RaisedShores(PlanetModel m) {
        var g=m.grid;n=g.n;width=m.config.cellWidth();sea=m.config.seaLevel();seed=m.seed^SALT;
        if(m.config.topology()!=PlanetConfig.Topology.BOUNDED||width<32||width>512) {
            band=null;flights=new Flight[0];return;
        }
        var stages=stages(m.seed);
        double[] fetch=new double[g.count];int count=0;
        for(int i=0;i<g.count;i++) if(m.height(i)>sea&&m.coasts.kind(i)!=Coasts.Kind.NONE)
            fetch[count++]=m.coasts.exposure(i);
        Arrays.sort(fetch,0,count);
        var sites=new Site[g.count];
        for(int i=0;i<g.count;i++) {
            if(m.height(i)<=sea||m.coasts.kind(i)==Coasts.Kind.NONE||m.coasts.exposure(i)<fetch[count/2]) continue;
            boolean facing=false;
            for(int z=-1;z<=1;z++) for(int x=-1;x<=1;x++) {
                int j=g.neighbor(i,x,z);
                if(m.height(j)<=sea&&m.drainage.downstream(j)<0) facing=true;
            }
            if(!facing||!clear(m,i,2)||m.uplift(i)<0) continue;
            double rise=rise(m,i);
            double rate=(float)(PaleoBaseLevels.UPLIFT_RATE*(Noise.clamp(m.uplift(i),0,100)/100));
            var kept=levels(stages,rate,rise);
            boolean rebound=kept.length==0;
            if(rebound) {
                double load=Glaciation.accumulation(m.temperature(i),m.moisture(i),Glaciation.MAXIMUM_COOLING);
                kept=ridges(Math.min(rise-4,60*PrairiePotholes.drift(m,i)*load),seed^i);
            }
            if(kept.length>=3) sites[i]=new Site(i,rebound,rate,kept,kept.length*(.5+m.coasts.exposure(i)));
        }
        var runs=new ArrayList<Run>();
        // Grow a connected patch from each first eligible seed. Keep a bounded, connected
        // part of a long coast, not a sorted slice that may disconnect two arms of a bay.
        for(int i=0;i<sites.length;i++) if(sites[i]!=null) {
            var queue=new ArrayDeque<Site>();var chain=new ArrayList<Site>();
            queue.add(sites[i]);sites[i]=null;
            int cap=(int)(3000/width);
            double score=0;
            while(!queue.isEmpty()) {
                var s=queue.remove();
                if(chain.size()<cap) {chain.add(s);score+=s.score;}
                for(int z=-1;z<=1;z++) for(int x=-1;x<=1;x++) {
                    int j=g.neighbor(s.cell,x,z);
                    if(sites[j]!=null&&sites[j].rebound==s.rebound) {queue.add(sites[j]);sites[j]=null;}
                }
            }
            if(chain.size()>=2&&chain.size()*width>=500) runs.add(new Run(chain,score));
        }
        runs.sort(Comparator.comparingDouble(Run::score).reversed());
        var chosen=new ArrayList<Flight>();band=runs.isEmpty()?null:new byte[g.count];
        next: for(var r:runs) {
            var cells=r.sites;
            cells.sort(Comparator.comparingDouble(Site::rate));
            // A single representative rate within this short stretch of crust. Retain the entire
            // measured sequence, including stages dropped on individual adjacent cells.
            Site s=cells.get(cells.size()/2);
            for(var prev:chosen)
                if(Math.hypot(g.x(s.cell)-g.x(prev.origin),g.z(s.cell)-g.z(prev.origin))*width<15000) continue next;
            chosen.add(new Flight(s.cell,cells.size(),s.rebound,s.levels));
            for(var at:cells) spread(m,at.cell,(byte)chosen.size());
            if(chosen.size()==64) break;
        }
        flights=chosen.toArray(Flight[]::new);
    }

    private boolean clear(PlanetModel m,int i,int radius) {
        var g=m.grid;
        if(g.x(i)<radius||g.z(i)<radius||g.x(i)>=n-radius||g.z(i)>=n-radius) return false;
        if(Glaciation.accumulation(m.temperature(i),m.moisture(i),0)>=Glaciation.ICE_BAR) return false;
        for(int z=-radius;z<=radius;z++) for(int x=-radius;x<=radius;x++) {
            int j=i+z*n+x;
            var k=m.coasts.kind(j);
            if(k==Coasts.Kind.BARRIER||k==Coasts.Kind.MARSH||k==Coasts.Kind.MOUTH
                    ||m.coasts.has(j,Coasts.Form.LAGOON)||m.coasts.has(j,Coasts.Form.TIDAL_FLAT)
                    ||m.shoreForms.cover(j)!=ShoreForms.Cover.NONE||m.deltas.place(0,g.x(j),g.z(j))!=null) return false;
            if(Math.abs(x)<=1&&Math.abs(z)<=1&&(m.rivers.contains(j)||m.lakes.lake(j)>=0
                    ||m.volcanoes.rock(j)!=0)) return false;
        }
        // The landmark index includes a broad search halo. Exclude the actual radius plus
        // the interpolation support of this node, not every cell in that search box.
        var site=m.landmarks.site(i);
        return site==null||Math.hypot(g.x(i)-site.x(),g.z(i)-site.z())*width>site.radius()+1.415*width;
    }

    // Fourth highest continuous inland approach. A peak across an inlet is not a marine bench.
    private double rise(PlanetModel m,int i) {
        int steps=(int)Math.round(2000/width);
        var heights=new double[16];
        for(int r=0;r<16;r++) {
            double dx=Math.cos(r*Math.PI/8),dz=Math.sin(r*Math.PI/8),highest=0;
            boolean acrossValley=false;
            for(int d=1;d<=steps;d++) {
                int j=m.grid.neighbor(i,(int)Math.round(dx*d),(int)Math.round(dz*d));
                if(m.height(j)<=sea) break;
                // Require a mainland behind the flight, but never borrow relief from the far bank.
                acrossValley|=m.rivers.contains(j)||m.lakes.lake(j)>=0;
                if(!acrossValley) highest=Math.max(highest,m.height(j)-sea);
                if(d>=steps/2) heights[r]=highest;
            }
        }
        Arrays.sort(heights);
        return heights[12];
    }

    // Trace only land connected to this shore. Stop before a valley or a second body of water.
    private void spread(PlanetModel m,int i,byte id) {
        var g=m.grid;
        band[i]=id;
        int span=(int)Math.ceil(1000/width);
        for(int k=-span;k<span;k++) for(int side=0;side<4;side++) {
            int dx=switch(side){case 0->span;case 1->-span;case 2->k;default->-k;};
            int dz=switch(side){case 0->k;case 1->-k;case 2->-span;default->span;};
            double peak=m.height(i);
            for(int d=1;d<=span;d++) {
                int x=(int)Math.round(dx*(double)d/span),z=(int)Math.round(dz*(double)d/span);
                int j=g.neighbor(i,x,z);
                if((x*x+z*z)*width*width>1000*1000||m.height(j)<=sea||m.height(j)<peak-6
                        ||m.uplift(j)<0||!clear(m,j,1)) break;
                peak=Math.max(peak,m.height(j));band[j]=id;
                if(peak>sea+120) break;
            }
        }
    }

    int count() {return flights.length;}
    Flight flight(int i) {return flights[i];}
    int band(int i) {return band==null?0:band[i];}

    // Interpolate the support, never ordinal heights. Two runs cannot meet: each is at
    // most 3 km long with 1 km inland reach, and their origins are at least 15 km apart.
    double surface(double gx,double gz,double h,double river) {
        if(band==null||h<=sea+Shores.BERM||h>=sea+110||river<=RiverNetwork.OUTER
                ||gx<0||gz<0||gx>=n-1||gz>=n-1) return h;
        int x=(int)gx,z=(int)gz,i=z*n+x;
        int a=band[i],b=band[i+1],c=band[i+n],d=band[i+n+1],id=a|b|c|d;
        if(id==0) return h;
        double u=Noise.smooth(gx-x),v=Noise.smooth(gz-z);
        double strength=Noise.lerp(Noise.lerp(a,b,u),Noise.lerp(c,d,u),v)/id;
        strength*=fade(river-RiverNetwork.OUTER);
        var f=flights[id-1];
        if(f.rebound) strength*=fade((h-sea-Shores.BERM)/4);
        double xx=gx*width,zz=gz*width;
        double wave=Noise.plane(seed+id,xx/113,zz/113);
        return h+strength*offset(f,h-sea,wave);
    }
    private static double fade(double x) {return Noise.smooth(Noise.clamp(x,0,1));}

    // Straight inner face with rounded shoulders. A full quintic across this narrow
    // interval nearly doubles the peak gradient and turns rough cliff rock into needles.
    private static double riser(double t) {
        if(t<=0) return 0;
        if(t>=1) return 1;
        double d=Math.min(t,1-t);
        double y=(d<.1?5*d*d:d-.05)/.9;
        return t<.5?y:1-y;
    }

    static double offset(Flight f,double h,double wave) {
        double[] levels=f.levels;
        if(f.rebound) {
            double ridge=0;
            for(double l:levels) ridge=Math.max(ridge,1-fade(Math.abs(h-l-.35*wave)/.7));
            return ridge*(1.75+.75*wave)*fade((wave+.75)*3);
        }
        for(int k=1;k<levels.length;k++) {
            // Preserve the present berm even if the youngest highstand is buried in it.
            double lo=Math.max(Shores.BERM+1,levels[k-1]),hi=levels[k];
            if(h<lo||h>hi) continue;
            // Most of each stage is a gently sloping abrasion surface. A narrow smooth
            // transition to the next one retreats unevenly and softens with age.
            double q=.22+.05*k/(levels.length-1)+.03*wave;
            double t=(h-lo)/(hi-lo);
            return (hi-lo)*.95*(riser((t-1+q)/q)-t);
        }
        return 0;
    }
}
