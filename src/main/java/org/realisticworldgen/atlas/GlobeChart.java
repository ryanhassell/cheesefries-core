package org.realisticworldgen.atlas;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetProgress;

/** Public, model-only geography. Coordinates and heights are in blocks. Pixel (0,0) is north-west.
 *  Array ownership passes to the chart and its readers must treat the arrays as immutable. */
public record GlobeChart(int side,int sea,boolean wrapped,int size,byte[] land,short[] height,List<River> rivers) {
    public record River(int[] x,int[] z,int weight) {}

    private static final int SIZE=384, MAX_VERTICES=24000, MAX_RIVERS=2048, MAX_REACHES=9000;

    public static GlobeChart from(PlanetModel model) {
        var grid=model.grid;
        int side=model.config.side(),sea=model.config.seaLevel();
        boolean wrapped=model.config.topology()==PlanetConfig.Topology.WRAPPED;
        byte[] land=new byte[SIZE*SIZE];
        short[] height=new short[land.length];
        // One temporary coarse field permits the same cubic interpolation as the overview,
        // without invoking its per-pixel channel owner scan or opening global loading progress.
        float[] field=new float[grid.count];
        for(int i=0;i<field.length;i++) field[i]=model.height(i);
        var wet=model.moistureField();
        for(int iz=0;iz<SIZE;iz++) for(int ix=0;ix<SIZE;ix++) {
            var p=grid.facePoint(center(ix,side,SIZE),center(iz,side,SIZE));
            int face=p.face(),i=iz*SIZE+ix;
            double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
            double h=Noise.clamp(grid.interpolateCubic(field,face,p.u(),p.v()),
                    PlanetModel.MIN_TERRAIN_Y,PlanetModel.MAX_TERRAIN_Y);
            height[i]=(short)Math.round(h);
            double lake=model.lakes.water(grid,face,gx,gz,h);
            if(lake>sea&&lake>h) land[i]=2;
            else if(h>sea) land[i]=cover(h-sea,temperature(model,face,gx,gz),grid.interpolate(wet,face,p.u(),p.v()));
        }
        return new GlobeChart(side,sea,wrapped,SIZE,land,height,network(model,wrapped,land));
    }

    static double center(int pixel,int side,int size) {
        return (pixel+.5)*side/size-side*.5;
    }

    private static double temperature(PlanetModel m,int face,double gx,double gz) {
        var g=m.grid;
        int x=(int)Math.floor(gx),z=(int)Math.floor(gz);
        return Noise.lerp(Noise.lerp(m.temperature(g.index(face,x,z)),m.temperature(g.index(face,x+1,z)),gx-x),
                Noise.lerp(m.temperature(g.index(face,x,z+1)),m.temperature(g.index(face,x+1,z+1)),gx-x),gz-z);
    }

    static byte cover(double above,double temperature,double moisture) {
        if(temperature<-.55) return 5;
        // The coarse relief pedestal bends at 110 m above sea. Fine-scale summits are absent here.
        if(above>=120) return 6;
        return switch(PlanetProgress.land(temperature,moisture)) {
            case DESERT -> 3;
            case FOREST,JUNGLE,TAIGA -> 4;
            default -> 1;
        };
    }

    private static final class Reach {
        final int cell;
        final float flow;
        Reach upstream;
        boolean used;
        Reach(int cell,float flow) {this.cell=cell;this.flow=flow;}
        int weight() {return flow>=400?3:flow>=80?2:1;}
    }

    /** Keep the strongest active reaches, then trace each main stem from its mouth back
     *  through the largest contributing tributary. Lesser forks end at that same junction.
     *  The priority queue and the join table are independent of the planet's total area. */
    private static List<River> network(PlanetModel m,boolean wrapped,byte[] land) {
        var grid=m.grid;
        var byFlow=Comparator.comparingDouble((Reach r)->r.flow).thenComparingInt(r->-r.cell);
        var best=new PriorityQueue<Reach>(byFlow);
        // The normal block square on the six-face layout is its central face.
        int first=grid.cellAt(0,0)/(grid.n*grid.n)*grid.n*grid.n;
        for(int i=first;i<first+grid.n*grid.n;i++) {
            if(!m.rivers.contains(i)) continue;
            float q=m.drainage.accumulation(i);
            if(best.size()==MAX_REACHES) {
                if(q<=best.peek().flow) continue;
                best.remove();
            }
            best.add(new Reach(i,q));
        }
        var ranked=new ArrayList<>(best);
        ranked.sort(byFlow.reversed());
        var cells=new HashMap<Integer,Reach>();
        for(var r:ranked) cells.put(r.cell,r);
        for(var r:ranked) {
            var next=cells.get(m.drainage.downstream(r.cell));
            if(next!=null&&next.upstream==null) next.upstream=r;
        }
        var lines=new Lines(m.config.side(),wrapped);
        int steps=Math.clamp((MAX_VERTICES-MAX_RIVERS)/Math.max(1,ranked.size()),2,8);
        var stem=new ArrayList<Reach>();
        for(var mouth:ranked) {
            if(lines.full()) break;
            if(mouth.used) continue;
            stem.clear();
            for(var r=mouth;r!=null&&!r.used&&r.weight()==mouth.weight();r=r.upstream) {
                r.used=true;
                stem.add(r);
            }
            for(int k=stem.size()-1;k>=0&&!lines.full();k--) {
                int cell=stem.get(k).cell;
                for(int j=0;j<=steps;j++) {
                    // Stored valley axis, including the original channel bends. point() would
                    // build lazy meander simulations for potentially thousands of reaches.
                    var point=m.rivers.legacyPoint(cell,(double)j/steps);
                    var block=grid.block(grid.face(cell),point.x(),point.z());
                    lines.trace((int)Math.round(block[0]),(int)Math.round(block[1]),mouth.weight(),land,SIZE);
                }
            }
            lines.finish(mouth.weight());
        }
        return List.copyOf(lines.paths);
    }

    /** A wrapped river reaches the edge and resumes on the opposite edge. Never emit
     *  a chord across the intervening land. Long paths share their last point. */
    static final class Lines {
        final List<River> paths=new ArrayList<>();
        private final int side,half;
        private final boolean wrapped;
        private final int[] x=new int[256],z=new int[256];
        private int count,total;
        Lines(int side,boolean wrapped) {this.side=side;this.half=side/2;this.wrapped=wrapped;}
        boolean full() {return paths.size()>=MAX_RIVERS||total+count>=MAX_VERTICES;}
        private int canonical(int n) {
            return wrapped?Math.floorMod(n+half,side)-half:Math.clamp(n,-half,half-1);
        }
        // Include the first wet point at a mouth. Never join an inflow directly
        // to the outlet across open water, even when the drainage graph continues.
        void trace(int bx,int bz,int weight,byte[] land,int size) {
            int ix=(int)((canonical(bx)+half)*(long)size/side);
            int iz=(int)((canonical(bz)+half)*(long)size/side);
            int kind=land[iz*size+ix];
            if(kind==0||kind==2) {
                if(count!=0) add(bx,bz,weight);
                finish(weight);
            } else add(bx,bz,weight);
        }
        void add(int bx,int bz,int weight) {
            if(full()) return;
            int a=canonical(bx),b=canonical(bz);
            if(count>0) {
                int px=x[count-1],pz=z[count-1];
                if(px==a&&pz==b) return;
                if(wrapped&&(Math.abs(a-px)>half||Math.abs(b-pz)>half)) {
                    int dx=(int)Math.IEEEremainder(a-px,side),dz=(int)Math.IEEEremainder(b-pz,side);
                    // Split also at a corner where both axes close within one sample interval.
                    for(int seam=0;seam<2;seam++) {
                        int ex=px+dx,ez=pz+dz;
                        boolean crossX=ex< -half||ex>=half,crossZ=ez< -half||ez>=half;
                        if(!crossX&&!crossZ) break;
                        double tx=crossX?((dx<0?-half:half)-px)/(double)dx:Double.POSITIVE_INFINITY;
                        double tz=crossZ?((dz<0?-half:half)-pz)/(double)dz:Double.POSITIVE_INFINITY;
                        double t=Math.min(tx,tz);
                        int edgeX=Math.clamp(Math.round(px+dx*t),-half,half-1);
                        int edgeZ=Math.clamp(Math.round(pz+dz*t),-half,half-1);
                        vertex(edgeX,edgeZ,weight);
                        finish(weight);
                        px=tx<=tz?(dx>0?-half:half-1):edgeX;
                        pz=tz<=tx?(dz>0?-half:half-1):edgeZ;
                        vertex(px,pz,weight);
                        dx=(int)Math.IEEEremainder(a-px,side);
                        dz=(int)Math.IEEEremainder(b-pz,side);
                    }
                }
            }
            vertex(a,b,weight);
        }
        private void vertex(int a,int b,int weight) {
            if(full()||count>0&&x[count-1]==a&&z[count-1]==b) return;
            if(count==x.length) {
                int px=x[count-1],pz=z[count-1];
                finish(weight);
                if(full()||total+2>MAX_VERTICES) return;
                x[count]=px;z[count++]=pz;
            }
            x[count]=a;z[count++]=b;
        }
        void finish(int weight) {
            if(count>=2) {
                paths.add(new River(Arrays.copyOf(x,count),Arrays.copyOf(z,count),weight));
                total+=count;
            }
            count=0;
        }
    }
}
