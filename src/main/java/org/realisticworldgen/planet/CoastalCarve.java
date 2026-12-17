package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Coastal forms that have to be CUT into the coarse field rather than raised on it: drowned river valleys
 *  (rias), fjords and narrow inlets, and the rare summit crater of a volcanic island deep enough to hold a lake.
 *
 *  A drowned valley is a lowering, and a lowering belongs in the coarse height field before hydrology — never in
 *  the sampler, where a per-feature cut prints its boundary as a cliff. It also has to be here for a hydrological
 *  reason: flooding the lower valley moves the river's mouth inland to the head of the inlet, and only drainage
 *  solved AFTER the cut can learn that. The pass runs after the wonders and before climate is derived again,
 *  because it moves elevation and temperature carries a lapse rate; it is long before circulation, which is
 *  rebuilt from stored height on load.
 *
 *  Which valleys drown is decided by the valley, not by chance alone: it must carry real runoff to the sea and it
 *  must have WALLS — a valley floor well below the ground either side. A river crossing a flat coastal plain
 *  floods into an estuary or builds a delta, not a ria. Cold coasts get the deep, sill-mouthed, steep-sided
 *  section of a fjord; smaller, steep valleys become narrow inlets. Sizes are metres, never cell counts. */
public final class CoastalCarve {
    public enum Kind {RIA,FJORD,NARROW_INLET}
    /** A drowned valley: its cells from the old mouth to the new head, and the depth carved at the mouth. */
    public record Valley(Kind kind,int mouth,int head,int cells,double depth,List<Integer> path) {}
    /** What was cut, for reporting and tests. A RESTORED planet reports none: the cuts are already in its
     *  stored height, exactly as the craters are. */
    public record Report(List<Valley> valleys,List<Integer> craterLakes) {
        public long count(Kind kind) {return valleys.stream().filter(v->v.kind()==kind).count();}
    }
    public static final Report NONE=new Report(List.of(),List.of());
    /** Temperature below which a drowned valley is taken to have been ice-cut: the same cold coast a fjord
     *  wonder is sited on. */
    private static final double FJORD_COLD=-.1;
    /** Catchment a ria needs, in km² of wet ground; a narrow inlet needs a third of it. */
    private static final double RIA_CATCHMENT=30;
    private CoastalCarve() {}
    /** @param regional the resolved regional displacement already folded into {@code height}; a carved cell's
     *  share is cleared, because the sampler subtracts it back out and re-derives displacement itself, and a
     *  valley the regional pass had incised by 8 m would otherwise sample 8 m above the floor cut here. */
    public static Report carve(long seed,PlanetGrid grid,float[] height,float[] regional,float[] moisture,float[] temperature,
                               float[] continental,List<Wonders.Wonder> wonders) {
        int count=grid.count,sea=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        boolean[] taken=new boolean[count];
        // The great landforms keep their ground: the fjord wonder already floods from the sea, and a ria cut
        // through a rift or an inland sea's strait would undo the drainage the wonder was placed to make.
        for(var wonder:wonders) {
            int reach=(int)Math.ceil(wonder.reach());
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) taken[grid.neighbor(wonder.cell(),dx,dz)]=true;
        }
        // Provisional runoff over steepest-descent receivers. Breaching has already opened the shallow closed
        // lows, so this reaches the sea almost everywhere without a full priority flood; it only has to find
        // which coastal valleys are big, not route every drop.
        int[] receiver=new int[count];float[] runoff=new float[count];long[] order=new long[count];
        for(int i=0;i<count;i++) {
            receiver[i]=-1;
            if(height[i]>sea) {
                runoff[i]=Math.max(.05f,moisture[i]);double lowest=height[i];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int j=grid.neighbor(i,dx,dz);
                    if(j!=i&&height[j]<lowest) {lowest=height[j];receiver[i]=j;}
                }
            }
            order[i]=(Math.round(((double)height[i]+2000)*4096)<<24)|i;
        }
        Arrays.sort(order);
        for(int k=count-1;k>=0;k--) {
            int i=(int)(order[k]&0xFFFFFF);
            if(receiver[i]>=0&&height[i]>sea) runoff[receiver[i]]+=runoff[i];
        }
        double cellArea=cellWidth*cellWidth/1e6,riaFlow=RIA_CATCHMENT/cellArea,inletFlow=riaFlow/3;
        var valleys=new ArrayList<Valley>();var path=new ArrayList<Integer>();
        for(int i=0;i<count;i++) {
            int to=receiver[i];
            if(height[i]<=sea||to<0||height[to]>sea||runoff[i]<inletFlow||taken[i]) continue;
            long key=Noise.mix(seed*0x3C6EF372FE94F82BL^i);
            // A fjord is cut by ice, not by the river now in it, so on a cold coast a modest catchment is enough;
            // a ria is a river valley and needs the river.
            Kind kind=temperature[i]<FJORD_COLD?Kind.FJORD:runoff[i]>=riaFlow?Kind.RIA:Kind.NARROW_INLET;
            double chance=switch(kind) {case RIA->.55;case FJORD->.8;case NARROW_INLET->.35;};
            if(Noise.unit(key)>=chance) continue;
            double metres=Math.sqrt(runoff[i]*cellArea)*900;
            double maxLength=switch(kind) {
                case RIA->Noise.clamp(metres,2500,16000);
                case FJORD->Noise.clamp(metres*1.4,4000,22000);
                case NARROW_INLET->Noise.clamp(metres,1200,5000);
            };
            // The main stem, upstream from the mouth: always the tributary carrying the most water, and only
            // while the floor stays low — a drowned valley is the part of the valley below the old sea level.
            path.clear();path.add(i);int at=i;
            while(path.size()*cellWidth<maxLength) {
                int next=-1;float most=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int j=grid.neighbor(at,dx,dz);
                    if(receiver[j]==at&&height[j]>sea&&runoff[j]>most) {most=runoff[j];next=j;}
                }
                if(next<0||taken[next]||runoff[next]<runoff[i]*.25||height[next]-sea>45) break;
                path.add(next);at=next;
            }
            if(path.size()<2) continue;
            // Walls: the ground two cells either side must stand well above the floor along the drowned reach.
            double walls=0;
            for(int cell:path) {
                double rim=height[cell];
                for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) rim=Math.max(rim,height[grid.neighbor(cell,dx,dz)]);
                walls+=rim-height[cell];
            }
            walls/=path.size();
            double needed=switch(kind) {case RIA->18;case FJORD->28;case NARROW_INLET->25;};
            if(walls<needed) continue;
            boolean clear=true;
            for(int cell:path) for(int dz=-1;dz<=1&&clear;dz++) for(int dx=-1;dx<=1;dx++) if(taken[grid.neighbor(cell,dx,dz)]&&cell!=i) {clear=false;break;}
            if(!clear) continue;
            double depth=switch(kind) {
                case RIA->Noise.lerp(6,12,Noise.unit(key^1));
                case FJORD->Noise.lerp(14,26,Noise.unit(key^1));
                case NARROW_INLET->Noise.lerp(4,8,Noise.unit(key^1));
            };
            int cells=path.size();
            drown(grid,height,regional,receiver,runoff,taken,kind,key,i,to,path,depth,metres,maxLength,runoff[i]);
            for(int cell:path) for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) taken[grid.neighbor(cell,dx,dz)]=true;
            valleys.add(new Valley(kind,i,path.getLast(),cells,depth,List.copyOf(path)));
        }
        return new Report(List.copyOf(valleys),craterLakes(seed,grid,height,temperature,continental));
    }
    /** R252. Drowns one valley: its main stem and the lower reaches of its larger tributaries, as open water with a
     *  shore that follows the ground.
     *
     *  The first version lowered the path CELLS: the main stem to a floor under the sea and, for a ria or a fjord, the
     *  eight cells round each to a side level still above it. On the coarse grid that is a strip of sea one cell wide,
     *  and the sampler's cubic draws a one-cell strip as a band with straight parallel sides wherever the drainage path
     *  runs along a row or a column, square ends where it stops, and a string of round pools where the path steps
     *  diagonally - measured on seed 847 LARGE at -43894,-71514 as a narrow inlet eleven cells straight down one
     *  column, its sides dead straight for 900 blocks. A drowned valley is the valley below a level: its water is as
     *  wide as the valley is at that level, it narrows upstream, and it reaches up the tributaries that join it.
     *
     *  So each reach is a CURVE, not a chain of cells: the cell centres corner-cut until the grid's eight directions
     *  are gone, then carried to either side by a meander a few cells long so a reach that follows a row of cells
     *  still winds. Every cell near a curve is lowered to a floor read from its distance across the drowned section and
     *  its run along it: a bowl under the sea inside the half-width, and outside it a wall rising from the waterline
     *  at the kind's own slope. Lowering only (a minimum with the ground), so the shore stands wherever the valley's
     *  own ground meets that wall, and it is ragged because the ground is. The half-width is never less than nine
     *  tenths of a cell at the mouth, so the section is resolved by the grid it is stored on; it narrows to a third at
     *  the head and frays along each bank by a noise. A tributary is drowned the same way from where it joins, narrower
     *  than the stem at that point. */
    private static void drown(PlanetGrid grid,float[] height,float[] regional,int[] receiver,float[] runoff,boolean[] taken,
                              Kind kind,long key,int mouth,int sea,List<Integer> path,double depth,double metres,double maxLength,double flow) {
        int face=grid.face(mouth),level=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        double mouthHalf=switch(kind) {
            case RIA->Noise.clamp(metres*.08,180,900);
            case FJORD->Noise.clamp(metres*.07,250,1100);
            case NARROW_INLET->Noise.clamp(metres*.06,110,420);
        };
        mouthHalf=Math.max(mouthHalf,cellWidth*.9);
        double wall=switch(kind) {case RIA->.08;case FJORD->.35;case NARROW_INLET->.15;};
        // Reaches as polylines in cells relative to the mouth, each with the run along the drowned valley where it
        // starts, its half-width there and its own length. The stem starts one cell out in the sea, so it opens at full
        // width.
        var reaches=new ArrayList<double[][]>();var starts=new ArrayList<double[]>();
        int mx=grid.x(mouth),mz=grid.z(mouth);
        double[][] stem=new double[path.size()+1][];
        stem[0]=offset(grid,mouth,sea);
        if(Math.abs(stem[0][0])>1||Math.abs(stem[0][1])>1) stem[0]=new double[]{0,0};
        for(int k=0;k<path.size();k++) stem[k+1]=offset(grid,mouth,path.get(k));
        double length=Math.max(cellWidth,path.size()*cellWidth);
        reaches.add(stem);starts.add(new double[]{0,mouthHalf,length});
        // Tributaries: the largest side streams joining the drowned stem, each followed up its own main stem.
        var joins=new ArrayList<int[]>();
        for(int k=1;k<path.size()-1;k++) {
            int at=path.get(k);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int j=grid.neighbor(at,dx,dz);
                if(j==at||receiver[j]!=at||path.contains(j)||height[j]<=level||taken[j]) continue;
                if(runoff[j]<flow*.12) continue;
                joins.add(new int[]{k,j});
            }
        }
        joins.sort((a,b)->Float.compare(runoff[b[1]],runoff[a[1]]));
        for(int n=0;n<Math.min(4,joins.size());n++) {
            int k=joins.get(n)[0],j=joins.get(n)[1];
            double remaining=(maxLength-k*cellWidth)*Noise.lerp(.3,.55,Noise.unit(key^(31+n)));
            var tributary=new ArrayList<Integer>();tributary.add(path.get(k));tributary.add(j);int at=j;
            while((tributary.size()-1)*cellWidth<remaining) {
                int next=-1;float most=0;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int c=grid.neighbor(at,dx,dz);
                    if(receiver[c]==at&&height[c]>level&&runoff[c]>most) {most=runoff[c];next=c;}
                }
                if(next<0||taken[next]||path.contains(next)||runoff[next]<runoff[j]*.25||height[next]-level>45) break;
                tributary.add(next);at=next;
            }
            if(tributary.size()<3) continue;
            double[][] line=new double[tributary.size()][];
            for(int q=0;q<line.length;q++) line[q]=offset(grid,mouth,tributary.get(q));
            double joinRun=(k+1)*cellWidth;
            double half=mouthHalf*(1-.65*Math.min(1,joinRun/length))*.6;
            reaches.add(line);starts.add(new double[]{joinRun,half,(line.length-1)*cellWidth});
        }
        // Corner-cut, then meander. Both ends of every reach hold still, so the stem still opens on the sea and a
        // tributary still meets the stem.
        var curves=new ArrayList<double[][]>();
        for(int r=0;r<reaches.size();r++) {
            double[][] line=chaikin(chaikin(reaches.get(r)));
            double[] run=new double[line.length];
            for(int q=1;q<line.length;q++) run[q]=run[q-1]+Math.hypot(line[q][0]-line[q-1][0],line[q][1]-line[q-1][1]);
            double total=run[line.length-1];
            double[][] bent=new double[line.length][];
            long reachKey=Noise.mix(key^(r*0x9E3779B97F4A7C15L+17));
            for(int q=0;q<line.length;q++) {
                int a=Math.max(0,q-1),b=Math.min(line.length-1,q+1);
                double tx=line[b][0]-line[a][0],tz=line[b][1]-line[a][1],tl=Math.hypot(tx,tz);
                double hold=Noise.smooth(Noise.clamp(run[q]/1.5,0,1))*Noise.smooth(Noise.clamp((total-run[q])/1.5,0,1));
                double swing=tl<1e-9?0:.6*hold*Noise.value(reachKey,run[q]/5.5,.5,0);
                bent[q]=tl<1e-9?line[q]:new double[]{line[q][0]-tz/tl*swing,line[q][1]+tx/tl*swing};
            }
            curves.add(bent);
        }
        // The cells a reach can lower: its curve's box, grown by the half-width and the wall out to the tallest ground
        // it could still lower (60 m of wall), and never more than four cells past the curve.
        double reachOut=Math.min(4*cellWidth,mouthHalf*1.3+60/wall);
        int span=(int)Math.ceil(reachOut/cellWidth)+1;
        int x0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,z0=Integer.MAX_VALUE,z1=Integer.MIN_VALUE;
        for(var curve:curves) for(double[] pt:curve) {
            x0=Math.min(x0,(int)Math.floor(pt[0])-span);x1=Math.max(x1,(int)Math.ceil(pt[0])+span);
            z0=Math.min(z0,(int)Math.floor(pt[1])-span);z1=Math.max(z1,(int)Math.ceil(pt[1])+span);
        }
        for(int dz=z0;dz<=z1;dz++) for(int dx=x0;dx<=x1;dx++) {
            int cell=grid.index(face,mx+dx,mz+dz);
            double floor=Double.POSITIVE_INFINITY;
            for(int r=0;r<curves.size();r++) {
                double[][] curve=curves.get(r);double[] start=starts.get(r);
                double run=0;
                for(int q=1;q<curve.length;q++) {
                    double ax=curve[q-1][0],az=curve[q-1][1],vx=curve[q][0]-ax,vz=curve[q][1]-az,vv=vx*vx+vz*vz,seg=Math.sqrt(vv);
                    double t=vv<=0?0:Noise.clamp(((dx-ax)*vx+(dz-az)*vz)/vv,0,1);
                    double fx=dx-(ax+vx*t),fz=dz-(az+vz*t),d=Math.hypot(fx,fz)*cellWidth;
                    double along=(run+seg*t)*cellWidth;run+=seg;
                    if(d>reachOut) continue;
                    // How far up the drowned valley this is, from the sea end of the stem; a tributary carries on from
                    // where it joins and runs out at its own head.
                    double share=r==0?Noise.clamp(along/length,0,1)
                            :Noise.clamp((start[0]+along)/Math.max(length,start[0]+start[2]),0,1);
                    double local=r==0?share:Noise.clamp(along/Math.max(cellWidth,start[2]),0,1);
                    double side=(vx*fz-vz*fx)>=0?1:-1;
                    double half=start[1]*(r==0?1-.65*share:1-.45*local)
                            *(1+.28*Noise.value(key^(r*131+(side>0?7:13)),along/(cellWidth*2.6),.5,0));
                    // Resolved by the grid for most of its run, then pinched out over the last quarter: a reach that kept a
                    // floor on its width to its head ended in a round bulb half a cell across.
                    double tip=Noise.smooth(Noise.clamp((1-local)/.25,0,1));
                    half=Math.max(cellWidth*.55,half)*tip;
                    if(half<=1e-6) continue;
                    double profile=switch(kind) {
                        // A fjord stays deep almost to its head and shoals at the mouth over the sill its glacier left.
                        case FJORD->Math.min(1,(1-share)*2.2)*(1-.4*(1-Noise.smooth(Noise.clamp(share/.12,0,1))));
                        // A ria keeps most of its depth well inland, the drowned shape of a concave long profile; an
                        // inlet is a ria in miniature.
                        default->Math.sqrt(1-share);
                    };
                    double bottom=Math.max(1.5,depth*profile),across=d/half;
                    double here=across<1?level-bottom*(1-(kind==Kind.FJORD?across*across*across*across:across*across))
                            :level+(d-half)*wall;
                    floor=Math.min(floor,here);
                }
            }
            if(floor>=height[cell]) continue;
            double old=height[cell];
            height[cell]=(float)floor;
            // The sampler subtracts the resolved regional share back out and re-derives displacement itself, so a
            // valley the regional pass had incised by 8 m would sample 8 m above the floor cut here: cleared under
            // the water, and scaled down with the ground on a lowered wall.
            regional[cell]=floor<=level?0:(float)(regional[cell]*Noise.clamp((floor-level)/Math.max(1e-3,old-level),0,1));
            taken[cell]=true;
        }
    }
    private static double[] offset(PlanetGrid grid,int from,int to) {
        return new double[]{RiverNetwork.step(grid,grid.x(from),grid.x(to)),RiverNetwork.step(grid,grid.z(from),grid.z(to))};
    }
    /** One corner-cutting pass over a polyline, its two ends held. */
    private static double[][] chaikin(double[][] line) {
        if(line.length<3) return line;
        var out=new ArrayList<double[]>();out.add(line[0]);
        for(int k=0;k+1<line.length;k++) {
            double[] a=line[k],b=line[k+1];
            if(k>0) out.add(new double[]{.75*a[0]+.25*b[0],.75*a[1]+.25*b[1]});
            if(k+2<line.length) out.add(new double[]{.25*a[0]+.75*b[0],.25*a[1]+.75*b[1]});
        }
        out.add(line[line.length-1]);
        return out.toArray(double[][]::new);
    }
    /** The summit of a tall volcanic island, now and then, holds a crater lake: the floor is dropped below the
     *  lowest point of the rim around it, so the lake model downstream finds a closed basin there and fills it by
     *  the same water balance as any other hollow. Nothing breaches it afterwards — breaching has already run. */
    private static List<Integer> craterLakes(long seed,PlanetGrid grid,float[] height,float[] temperature,float[] continental) {
        int count=grid.count,sea=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        int[] component=new int[count],queue=new int[count];Arrays.fill(component,-1);
        var peaks=new ArrayList<int[]>();int land=0;
        for(int i=0;i<count;i++) {
            if(height[i]<=sea||component[i]>=0) continue;
            int id=peaks.size(),head=0,tail=0,peak=i;component[i]=id;queue[tail++]=i;
            while(head<tail) {
                int at=queue[head++];if(height[at]>height[peak]) peak=at;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(height[to]>sea&&component[to]<0) {component[to]=id;queue[tail++]=to;}
                }
            }
            peaks.add(new int[]{peak,tail});land+=tail;
        }
        int radius=(int)Math.max(0,Math.round(320/cellWidth));
        var lakes=new ArrayList<Integer>();
        for(int[] island:peaks) {
            int peak=island[0];
            if(!PlanetStatistics.island(island[1],land)||height[peak]-sea<70||continental[peak]>.42f||temperature[peak]<-.5) continue;
            long key=Noise.mix(seed*0x1B873593L^peak);
            if(Noise.unit(key)>=.2) continue;
            double rim=Double.POSITIVE_INFINITY;
            for(int dz=-radius-2;dz<=radius+2;dz++) for(int dx=-radius-2;dx<=radius+2;dx++) {
                double r=Math.hypot(dx,dz);
                if(r>radius+.5&&r<=radius+2) rim=Math.min(rim,height[grid.neighbor(peak,dx,dz)]);
            }
            double floor=rim-Noise.lerp(6,14,Noise.unit(key^1));
            if(floor<sea+12) continue;
            for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++) {
                double r=Math.hypot(dx,dz);if(r>radius+.5) continue;
                int cell=grid.neighbor(peak,dx,dz);
                height[cell]=(float)Math.min(height[cell],floor+(rim-floor)*.5*(radius==0?0:r*r/(radius*radius)));
            }
            lakes.add(peak);
        }
        return List.copyOf(lakes);
    }
}
