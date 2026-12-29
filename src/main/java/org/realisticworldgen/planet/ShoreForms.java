package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** The coastal landforms a coarse cell is too big to hold: barrier islands and the lagoons behind them, spits,
 *  tombolos, skerry clusters and atolls.
 *
 *  All of them are RAISE-ONLY stamps in the manner of {@link Deltas}, and for the same reason: the sampler takes
 *  the maximum over every form stamped into a column's cell, never the nearest one, and every profile blends from
 *  the ambient floor so its rim returns h exactly. None of them touches the coarse height field. They move the
 *  SAMPLED shoreline — a barrier island is new dry land — which is exactly what a delta already does, while the
 *  coarse land/ocean mask that drainage, circulation and sediment were solved on stays as it was.
 *
 *  Where each one forms is a statement about the coast, measured on the coarse fields before any stamping:
 *  barriers need a soft, gently shelving passive margin with waves to build them; spits need a longshore current
 *  to carry sand past a bend; a tombolo needs a small island in shallow water close to a mainland; skerries need
 *  hard, ice-scoured rock; atolls need a drowned hotspot volcano in warm, nutrient-poor water. Size is set in
 *  metres, so a SMALL and a VERY_LARGE planet build the same landform at the same scale. */
public final class ShoreForms {
    public enum Kind {BARRIER_ISLAND,SPIT,TOMBOLO,SKERRIES,ATOLL}
    /** What a coarse cell holds for the systems that classify ground: sand bar crest, lagoon, reef, skerry rock. */
    public enum Cover {NONE,BAR,LAGOON,REEF,SKERRY}
    /** Endpoints (or centre, for the round forms) in grid coordinates, a seaward normal, a crest half-width and
     *  height in metres, and a reach: the lagoon width behind a barrier, the cluster radius of skerries, the
     *  ring radius of an atoll. */
    public record Form(Kind kind,int cell,double ax,double az,double bx,double bz,double nx,double nz,
                       double width,double crest,double reach,long key) {}
    /** Maximum water depth for sand bars, after the shelf profile has shaped the sea floor. */
    private static final double BARRIER_FLOOR=14;
    private static final double SKERRY_DEPTH=14;
    private static final double LAGOON_DEPTH=1.8,ATOLL_LAGOON=6.5,ATOLL_PEDESTAL=9,REEF_FLAT=1.1,SKERRY_CELL=110;
    private static final Cover[] COVERS=Cover.values();
    private final PlanetGrid grid;
    private final float[] height;
    private final OceanFloor floor;
    private final List<Form> forms=new ArrayList<>();
    private final byte[] cover;
    /** Cell buckets as in Deltas: head[cell] starts a chain of entries naming the forms that reach the cell. */
    private final int[] head;
    private int[] next=new int[256],entry=new int[256];
    private int entries;
    private final boolean[] taken;
    /** Siting diagnostics: candidates reaching each stage, by stage name. For calibration and reports. */
    final java.util.Map<String,Integer> siting=new java.util.TreeMap<>();
    private void tally(String stage) {siting.merge(stage,1,Integer::sum);}
    public ShoreForms(long seed,PlanetGrid grid,PlateSystem tectonics,float[] height,float[] exposure,float[] temperature,
                      OceanCirculation circulation,Geology geology,Drainage drainage,RiverNetwork rivers,Deltas deltas,
                      OceanFloor floor,Landmarks landmarks) {
        this.grid=grid;this.height=height;this.floor=floor;int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        cover=new byte[count];head=new int[count];Arrays.fill(head,-1);taken=new boolean[count];
        // Deltas keep their ground: a delta lobe is its own landform. River mouths do not need the same
        // protection, because a barrier stands offshore of the shoreline where every outlet grade ends, so a
        // river simply empties into the lagoon behind it, as the rivers of a real barrier coast do.
        for(var delta:deltas.deltas()) block(delta.mouth(),delta.radius()+cellWidth);
        int[] offshore=OceanFloor.shoreDistance(grid,height,sea,64);
        float[] currentX=circulation.currentXField(),currentZ=circulation.currentZField();
        for(int i=0;i<count;i++) {
            if(height[i]<=sea||taken[i]||landmarks.site(i)!=null) continue;
            double[] normal=seaward(i);
            if(normal==null) continue;
            int water=grid.neighbor(i,(int)Math.round(normal[0]),(int)Math.round(normal[1]));
            if(height[water]>sea) continue;
            double hardness=geology.province(i).hardness;long key=Noise.mix(seed*0x5DEECE66DL^i*0x9E3779B97F4A7C15L);
            if(hardness<.62) tally("a soft");
            if(hardness<.62&&floor.passiveMargin(water)>.5) tally("b passive");
            if(hardness<.62&&floor.passiveMargin(water)>.5&&exposure[water]>=.28) {tally("c exposed");
                if(Noise.unit(key)<.5&&barrier(i,normal,key)) continue;
                double drift=currentX[water]*-normal[1]+currentZ[water]*normal[0];
                if(Math.abs(drift)>.005&&Noise.unit(key^7)<.6&&spit(i,normal,Math.signum(drift),key)) continue;
            }
            // Skerries are the hard-rock counterpart: a coast scoured by ice or cut in basement rock breaks up
            // into low islets instead of sorting into sand.
            if(hardness>=.85||hardness>=.62&&temperature[i]<-.05)
                if(exposure[water]>=.3&&Noise.unit(key^11)<.35) skerries(i,normal,key);
        }
        tombolos(seed,offshore);
        atolls(seed,tectonics,temperature,circulation,offshore,landmarks);
    }
    private void block(int cell,double radius) {
        int span=(int)Math.ceil(radius/grid.config.cellWidth());
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) taken[grid.neighbor(cell,dx,dz)]=true;
    }
    /** Unit vector from a coastal land cell toward open water, from the water cells around it; null inland. */
    private double[] seaward(int cell) {
        int sea=grid.config.seaLevel();double sx=0,sz=0;int wet=0;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            if(dx==0&&dz==0||height[grid.neighbor(cell,dx,dz)]>sea) continue;
            double length=Math.hypot(dx,dz);sx+=dx/length;sz+=dz/length;wet++;
        }
        boolean adjacent=false;
        for(int dz=-1;dz<=1&&!adjacent;dz++) for(int dx=-1;dx<=1;dx++) if(height[grid.neighbor(cell,dx,dz)]<=sea) {adjacent=true;break;}
        double length=Math.hypot(sx,sz);
        return !adjacent||wet==0||length<.5?null:new double[]{sx/length,sz/length};
    }
    /** Coarse surface at a grid position on the anchor's face, the same cubic the sampler builds on. */
    private double surface(int face,double gx,double gz) {
        return grid.interpolateCubic(height,face,2*(gx+.5)/grid.n-1,2*(gz+.5)/grid.n-1);
    }
    // The coarse slope can be tens of metres deeper than the shelf a bar actually rests on.
    private double bed(int face,double gx,double gz) {
        return floor.bed(face,2*(gx+.5)/grid.n-1,2*(gz+.5)/grid.n-1);
    }
    /** Metres along the normal from a cell centre to the first crossing of sea level. */
    private double shoreline(int cell,double[] normal,boolean sand) {
        int face=grid.face(cell),sea=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        for(double s=0;s<=2.5*cellWidth;s+=Math.min(20,cellWidth/8)) {
            double x=grid.x(cell)+normal[0]*s/cellWidth,z=grid.z(cell)+normal[1]*s/cellWidth;
            if((sand?bed(face,x,z):surface(face,x,z))<=sea) return s;
        }
        return Double.NaN;
    }
    private boolean barrier(int cell,double[] n,long key) {
        double cellWidth=grid.config.cellWidth(),shore=shoreline(cell,n,true);
        if(Double.isNaN(shore)) return false;
        int face=grid.face(cell),sea=grid.config.seaLevel();
        double width=Noise.lerp(70,150,Noise.unit(key^2)),wanted=Noise.lerp(2600,11000,Noise.unit(key^3));
        double crest=Noise.lerp(1.4,3,Noise.unit(key^4));
        // Built on a shallow shoreface: the barrier stands where the water first reaches a metre and a half,
        // but no closer than 200 m so a lagoon is left behind it. A shoreface already deeper than the barrier
        // floor by then is too steep for waves to pile sand up; one still shallower at 1.4 km is a tidal flat.
        double offset=-1;
        for(double s=200;s<=1400;s+=25) {
            double depth=sea-bed(face,grid.x(cell)+n[0]*(shore+s)/cellWidth,grid.z(cell)+n[1]*(shore+s)/cellWidth);
            if(depth>BARRIER_FLOOR) break;
            if(depth>=1.5) {offset=s;break;}
        }
        if(offset<0) return false;
        tally("d offshore");
        double cx=grid.x(cell)+n[0]*(shore+offset)/cellWidth,cz=grid.z(cell)+n[1]*(shore+offset)/cellWidth;
        double tx=-n[1],tz=n[0],step=Math.min(100,cellWidth/3);
        // Grown outward along the shore while the water stays barrier-deep and there is still open water
        // behind: coasts curve, and a fixed-length straight segment measured against a curving shore failed
        // every candidate on the test planet at one end or the other.
        double[] reach=new double[2];
        for(int side=0;side<2;side++) {
            double sign=side==0?-1:1;
            for(double along=step;along<=wanted*.5;along+=step) {
                double px=cx+sign*tx*along/cellWidth,pz=cz+sign*tz*along/cellWidth,depth=sea-bed(face,px,pz);
                if(depth<.8||depth>BARRIER_FLOOR) break;
                if(bed(face,px-n[0]*offset*.5/cellWidth,pz-n[1]*offset*.5/cellWidth)>=sea-.2) break;
                reach[side]=along;
            }
        }
        if(reach[0]+reach[1]<1500) return false;
        tally("e long enough");
        return add(new Form(Kind.BARRIER_ISLAND,cell,cx-tx*reach[0]/cellWidth,cz-tz*reach[0]/cellWidth,
                cx+tx*reach[1]/cellWidth,cz+tz*reach[1]/cellWidth,n[0],n[1],width,crest,offset,key));
    }
    private boolean spit(int cell,double[] n,double drift,long key) {
        double cellWidth=grid.config.cellWidth(),shore=shoreline(cell,n,true);
        if(Double.isNaN(shore)) return false;
        int face=grid.face(cell),sea=grid.config.seaLevel();
        // A spit grows where the drift leaves the coast behind: past a point, or across the mouth of a bay the
        // shore turns into. That is tested directly below — most of the spit's path downdrift must lie over
        // shallow water — rather than by a convexity share, which on a 341 m grid flagged four candidates.
        double wanted=Noise.lerp(1200,5200,Noise.unit(key^5)),width=Noise.lerp(55,120,Noise.unit(key^6));
        double crest=Noise.lerp(1.2,2.6,Noise.unit(key^8));
        double sx=grid.x(cell)+n[0]*(shore-30)/cellWidth,sz=grid.z(cell)+n[1]*(shore-30)/cellWidth;
        // Downdrift, angled slightly offshore, grown until the water gets too deep to build on: a spit ends
        // where its sand falls off into deep water, so its length is found rather than chosen.
        double dx=-n[1]*drift+n[0]*.12,dz=n[0]*drift+n[1]*.12,norm=Math.hypot(dx,dz);dx/=norm;dz/=norm;
        double step=Math.min(80,cellWidth/4),length=0;int wet=0,checked=0;
        tally("s drift");
        for(double along=step;along<=wanted;along+=step) {
            double depth=sea-bed(face,sx+dx*along/cellWidth,sz+dz*along/cellWidth);
            if(depth>BARRIER_FLOOR) break;
            checked++;if(depth>=.5) wet++;length=along;
        }
        if(length<800||wet<checked*.6) return false;
        tally("s built");
        double ex=sx+dx*length/cellWidth,ez=sz+dz*length/cellWidth;
        return add(new Form(Kind.SPIT,cell,sx,sz,ex,ez,n[0],n[1],width,crest,0,key));
    }
    private void skerries(int cell,double[] n,long key) {
        double cellWidth=grid.config.cellWidth(),shore=shoreline(cell,n,false);
        if(Double.isNaN(shore)) return;
        double radius=Noise.lerp(380,1100,Noise.unit(key^12)),offset=shore+radius*.55;
        double cx=grid.x(cell)+n[0]*offset/cellWidth,cz=grid.z(cell)+n[1]*offset/cellWidth;
        double depth=grid.config.seaLevel()-surface(grid.face(cell),cx,cz);
        // Low islets on a rock platform, not towers in deep water: a sea stack is the deep-water form.
        if(depth<.5||depth>SKERRY_DEPTH) return;
        // Nor across the mouth of a channel, which they would choke with rock.
        if(floor.channel(grid.index(grid.face(cell),(int)Math.round(cx),(int)Math.round(cz)))>.3) return;
        add(new Form(Kind.SKERRIES,cell,cx,cz,cx,cz,n[0],n[1],SKERRY_CELL,0,radius,key));
    }
    /** A small island close to a mainland across shallow water gets a sand bar joining the two, which is how a
     *  tombolo forms: waves refracting round the island converge in its lee and drop their sand there. */
    private void tombolos(long seed,int[] offshore) {
        int count=grid.count,sea=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        int[] component=new int[count],queue=new int[count];Arrays.fill(component,-1);
        var sizes=new ArrayList<Integer>();
        for(int i=0;i<count;i++) {
            if(height[i]<=sea||component[i]>=0) continue;
            int id=sizes.size(),headAt=0,tail=0;component[i]=id;queue[tail++]=i;
            while(headAt<tail) {
                int at=queue[headAt++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(height[to]>sea&&component[to]<0) {component[to]=id;queue[tail++]=to;}
                }
            }
            sizes.add(tail);
        }
        int islandCap=(int)Math.max(2,Math.round(2.5e6/(cellWidth*cellWidth)));
        int gap=(int)Noise.clamp(Math.round(2500/cellWidth),1,6);
        boolean[] done=new boolean[sizes.size()];
        for(int i=0;i<count;i++) {
            int id=component[i];
            if(id<0||done[id]||sizes.get(id)>islandCap||taken[i]||offshore[i]!=0) continue;
            // Search outward from this island shore cell for the nearest ground belonging to a big landmass.
            int best=-1;double bestDistance=Double.POSITIVE_INFINITY;
            for(int dz=-gap-1;dz<=gap+1;dz++) for(int dx=-gap-1;dx<=gap+1;dx++) {
                int to=grid.index(grid.face(i),grid.x(i)+dx,grid.z(i)+dz);
                if(component[to]<0||component[to]==id||sizes.get(component[to])<=islandCap*4) continue;
                double distance=Math.hypot(dx,dz);
                if(distance>=1.5&&distance<=gap+1&&distance<bestDistance) {bestDistance=distance;best=to;}
            }
            if(best<0||grid.face(best)!=grid.face(i)) continue;
            long key=Noise.mix(seed*0x2545F4914F6CDD1DL^i);
            if(Noise.unit(key)>.7) {done[id]=true;continue;}
            int face=grid.face(i);double ax=grid.x(i),az=grid.z(i),bx=grid.x(best),bz=grid.z(best);
            boolean shallow=true;
            for(int k=1;k<10&&shallow;k++) shallow=sea-surface(face,Noise.lerp(ax,bx,k/10.0),Noise.lerp(az,bz,k/10.0))<=10;
            if(!shallow) continue;
            double length=Math.hypot(bx-ax,bz-az);
            if(add(new Form(Kind.TOMBOLO,i,ax,az,bx,bz,(bz-az)/length,-(bx-ax)/length,Noise.lerp(50,110,Noise.unit(key^1)),
                    Noise.lerp(1,2,Noise.unit(key^2)),0,key))) done[id]=true;
        }
    }
    /** A reef keeps pace with a volcano subsiding under it, so once the peak drowns the reef is left as a ring
     *  round a lagoon. Sited on the summit of a hotspot high that has NOT reached the surface, far from land,
     *  in water a coral factory can use. */
    private void atolls(long seed,PlateSystem tectonics,float[] temperature,OceanCirculation circulation,int[] offshore,Landmarks landmarks) {
        int count=grid.count,sea=grid.config.seaLevel();double cellWidth=grid.config.cellWidth();
        int clear=(int)Math.max(2,Math.round(2500/cellWidth));
        for(int i=0;i<count;i++) {
            double depth=sea-height[i];
            if(depth<8||depth>75||offshore[i]<clear||taken[i]) continue;
            if(OceanFloor.reefWater(temperature[i],circulation.productivity(i))<.6) continue;
            boolean summit=true;
            for(int dz=-2;dz<=2&&summit;dz++) for(int dx=-2;dx<=2;dx++) {
                int to=grid.neighbor(i,dx,dz);
                if(height[to]>height[i]||landmarks.site(to)!=null) {summit=false;break;}
            }
            if(!summit||tectonics.hotspotRise(grid.face(i),grid.u(i),grid.v(i))<40) continue;
            long key=Noise.mix(seed*0x632BE59BD9B4E019L^i);
            double radius=Noise.lerp(700,2000,Noise.unit(key^1));
            add(new Form(Kind.ATOLL,i,grid.x(i),grid.z(i),grid.x(i),grid.z(i),0,0,Noise.lerp(90,170,Noise.unit(key^2)),
                    Noise.lerp(.8,1.8,Noise.unit(key^3)),radius,key));
        }
    }
    /** Extent in metres past the anchor geometry that a form's profile can reach. */
    private static double margin(Form form) {
        return switch(form.kind()) {
            case BARRIER_ISLAND -> form.width()+form.reach()*1.3;
            case SPIT,TOMBOLO -> form.width();
            case SKERRIES -> form.reach()+SKERRY_CELL;
            case ATOLL -> form.reach()+flank(form);
        };
    }
    private static double flank(Form atoll) {return Math.max(500,atoll.reach()*.7);}
    /** Stamps a form into every cell its profile can reach — radius plus the half-diagonal a rounded position
     *  loses, plus ceil slack — and refuses a form whose footprint leaves its face, where grid coordinates stop
     *  meaning distance. Returns false and stamps nothing when refused. */
    private boolean add(Form form) {
        double cellWidth=grid.config.cellWidth(),reach=margin(form)/cellWidth+Math.sqrt(2)/2+1;
        int face=grid.face(form.cell()),n=grid.n;
        int x0=(int)Math.floor(Math.min(form.ax(),form.bx())-reach),x1=(int)Math.ceil(Math.max(form.ax(),form.bx())+reach);
        int z0=(int)Math.floor(Math.min(form.az(),form.bz())-reach),z1=(int)Math.ceil(Math.max(form.az(),form.bz())+reach);
        if(x0<0||z0<0||x1>=n||z1>=n) return false;
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            int cell=grid.index(face,x,z);
            if(taken[cell]&&form.kind()!=Kind.TOMBOLO) return false;
            // A sand bar never closes a channel: the mouth of a fjord or a drowned valley stays open water.
            boolean bar=form.kind()==Kind.BARRIER_ISLAND||form.kind()==Kind.SPIT||form.kind()==Kind.TOMBOLO;
            if(bar&&floor.channel(cell)>.5&&contribution(form,x,z,grid.config.seaLevel()-8.0,grid.config.seaLevel())>=grid.config.seaLevel()-1) return false;
        }
        int index=forms.size();forms.add(form);
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            int cell=grid.index(face,x,z);taken[cell]=true;
            if(entries==next.length) {next=Arrays.copyOf(next,entries*2);entry=Arrays.copyOf(entry,entries*2);}
            entry[entries]=index;next[entries]=head[cell];head[cell]=entries++;
            // What the cell's CENTRE sits in, for the sediment and coast classifiers.
            double lift=contribution(form,x,z,grid.config.seaLevel()-8.0,grid.config.seaLevel());
            Cover kind=switch(form.kind()) {
                case ATOLL -> lift>grid.config.seaLevel()-8.0+.5?Cover.REEF:Cover.NONE;
                case SKERRIES -> Math.hypot(x-form.ax(),z-form.az())*cellWidth<=form.reach()?Cover.SKERRY:Cover.NONE;
                default -> lift>=grid.config.seaLevel()-1?Cover.BAR:lift>grid.config.seaLevel()-8.0+.5?Cover.LAGOON:Cover.NONE;
            };
            if(kind.ordinal()>cover[cell]) cover[cell]=(byte)kind.ordinal();
        }
        return true;
    }
    /** The floor the stamped forms build under this column, never below what is already there. */
    public double surface(int face,double gx,double gz,double h,int sea) {
        if(forms.isEmpty()) return h;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        double raised=h;
        for(int e=head[cell];e>=0;e=next[e]) {
            var form=forms.get(entry[e]);
            if(grid.face(form.cell())!=face) continue;
            raised=Math.max(raised,contribution(form,gx,gz,h,sea));
        }
        return raised;
    }
    private double contribution(Form form,double gx,double gz,double h,int sea) {
        double cellWidth=grid.config.cellWidth();
        double px=(gx-form.ax())*cellWidth,pz=(gz-form.az())*cellWidth;
        return switch(form.kind()) {
            case BARRIER_ISLAND,SPIT,TOMBOLO -> bar(form,px,pz,h,sea);
            case SKERRIES -> skerries(form,px,pz,h,sea);
            case ATOLL -> atoll(form,px,pz,h,sea);
        };
    }
    /** A sand ridge along a segment. Its ends taper in height and width together, so a barrier island ends in a
     *  point rather than a wall, a spit is full where it leaves the land and thins to its tip, and a tombolo is
     *  full the whole way because both ends are anchored. Blends from h throughout, so the rim returns h. */
    private double bar(Form form,double px,double pz,double h,int sea) {
        double cellWidth=grid.config.cellWidth();
        double sx=(form.bx()-form.ax())*cellWidth,sz=(form.bz()-form.az())*cellWidth,length=Math.hypot(sx,sz);
        double t=length<=0?0:Noise.clamp((px*sx+pz*sz)/(length*length),0,1);
        double qx=px-sx*t,qz=pz-sz*t,lateral=Math.hypot(qx,qz);
        double taper=Math.min(length*.25,900);
        double end=switch(form.kind()) {
            case BARRIER_ISLAND -> Noise.smooth(Noise.clamp(Math.min(t,1-t)*length/taper,0,1));
            case SPIT -> Noise.smooth(Noise.clamp((1-t)*length/taper,0,1));
            default -> 1;
        };
        if(end<=0) return h;
        double width=form.width()*(.35+.65*end);
        double crest=1-Noise.smooth(Noise.clamp(lateral/width,0,1));
        double result=Noise.lerp(h,sea+form.crest(),crest*end);
        if(form.kind()==Kind.BARRIER_ISLAND&&h<sea-LAGOON_DEPTH) {
            // The lagoon: shallow water between the barrier and the mainland, on the landward side only. Its
            // floor is raised toward a fixed shallow depth, so the mainland shore behind it (already higher)
            // is untouched and the second coastline stays where the coarse field put it.
            double landward=-(qx*form.nx()+qz*form.nz());
            double inside=Noise.smooth(Noise.clamp(landward/form.width(),0,1))
                    *(1-Noise.smooth(Noise.clamp((landward-form.reach())/(form.reach()*.3),0,1)));
            result=Math.max(result,Noise.lerp(h,sea-LAGOON_DEPTH,inside*end));
        }
        return result;
    }
    /** Low rock knobs on a jittered lattice. Each knob stays inside its own lattice cell (offset at most an
     *  eighth of the cell, radius at most .36 of it), so only the lattice cell containing the point can
     *  contribute and no knob is ever cut by a cell edge. */
    private double skerries(Form form,double px,double pz,double h,int sea) {
        if(Math.hypot(px,pz)>form.reach()+SKERRY_CELL) return h;
        long jx=(long)Math.floor(px/SKERRY_CELL),jz=(long)Math.floor(pz/SKERRY_CELL);
        long key=Noise.mix(form.key()^jx*0x9E3779B97F4A7C15L^jz*0xC2B2AE3D27D4EB4FL);
        if(Noise.unit(key)>.42) return h;
        double kx=(jx+.5+(Noise.unit(key^1)-.5)*.25)*SKERRY_CELL,kz=(jz+.5+(Noise.unit(key^2)-.5)*.25)*SKERRY_CELL;
        if(Math.hypot(kx,kz)>form.reach()) return h;
        double radius=Noise.lerp(.18,.36,Noise.unit(key^3))*SKERRY_CELL;
        double knob=1-Noise.smooth(Noise.clamp(Math.hypot(px-kx,pz-kz)/radius,0,1));
        // Only the cluster centre passed the platform depth check. A knob hundreds of
        // metres offshore can sit beyond the shelf. Limit its rise from the actual bed
        // without cutting a vertical wall where the platform drops away.
        double datum=Math.min(sea,h+SKERRY_DEPTH);
        return Noise.lerp(h,datum+Noise.lerp(.6,3.2,Noise.unit(key^4)),knob);
    }
    /** Pedestal, lagoon, reef flat and islets, each raised toward its own datum and the highest taken. The ring
     *  angle is read only on the rim, which never reaches the centre, so it is always defined where it is used;
     *  the passes and islets vary through cos/sin of it, so nothing seams where the angle wraps. */
    private double atoll(Form form,double px,double pz,double h,int sea) {
        double r=Math.hypot(px,pz),ring=form.reach(),width=form.width(),flank=flank(form);
        if(r>=ring+flank) return h;
        double pedestal=Noise.lerp(h,sea-ATOLL_PEDESTAL,1-Noise.smooth(Noise.clamp((r-ring)/flank,0,1)));
        double lagoon=Noise.lerp(h,sea-ATOLL_LAGOON,1-Noise.smooth(Noise.clamp((r-ring+width)/width,0,1)));
        double result=Math.max(h,Math.max(pedestal,lagoon));
        double rim=1-Noise.smooth(Noise.clamp(Math.abs(r-ring)/width,0,1));
        if(rim<=0) return result;
        double c=px/r,s=pz/r;
        result=Math.max(result,Noise.lerp(h,sea-REEF_FLAT,rim));
        double islets=Noise.smooth(Noise.clamp((Noise.value(form.key(),c*2.2,s*2.2,0)+.05)/.3,0,1));
        return Math.max(result,Noise.lerp(h,sea+form.crest(),rim*islets));
    }
    /** Cells crossed by a barrier's dry crest for the coast-facing test. The middle half is
     *  always clear of both end tapers. Walk at most half a cell per step so a narrow island
     *  between cell centres is still seen. Cover remains the material at the centre itself. */
    BitSet barrierCrests() {
        var crests=new BitSet();
        for(var form:forms) {
            if(form.kind()!=Kind.BARRIER_ISLAND) continue;
            int face=grid.face(form.cell());
            int steps=Math.max(1,(int)Math.ceil(Math.hypot(form.bx()-form.ax(),form.bz()-form.az())));
            for(int i=0;i<=steps;i++) {
                double t=.25+.5*i/steps;
                int x=(int)Math.round(Noise.lerp(form.ax(),form.bx(),t));
                int z=(int)Math.round(Noise.lerp(form.az(),form.bz(),t));
                crests.set(grid.index(face,x,z));
            }
        }
        return crests;
    }
    public List<Form> forms() {return List.copyOf(forms);}
    public int count(Kind kind) {int n=0;for(var form:forms) if(form.kind()==kind) n++;return n;}
    public Cover cover(int cell) {return COVERS[cover[cell]];}
}
