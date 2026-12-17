package org.realisticworldgen.planet;

import java.util.*;

/** R220. Obsidian flows: the Big Obsidian Flow in Newberry Volcano's caldera, and Hrafntinnusker in Iceland's highlands.
 *  Thick, steep-sided tongues of black volcanic glass where silica-rich lava too stiff to crystallise crept a few hundred
 *  metres from its vent and froze.
 *
 *  THE CAUSE (R440). A flow is part of a VOLCANO: it is the obsidian flow sub-biome of a silicic edifice
 *  ({@link Volcanoes}), and it issues from a vent on that edifice and nowhere else:
 *  <ul>
 *  <li>SILICA-RICH. The edifice is an arc stratovolcano on crust thick enough to make its melt silicic
 *      ({@link #SILICA_BAR}), or a caldera, which is what the largest silicic edifices become: the evolved, explosive magma
 *      of an arc, whose last and most silicic melts come up as rhyolite domes and glass flows. Its ground is the ash-and-
 *      andesite column the edifice stands in. Shields and cinder cones are basalt, too fluid and too poor in silica to quench
 *      to glass in bulk, and they make R211's lava tubes instead, so the two features never share a vent by construction.</li>
 *  <li>ERUPTED LATELY. The edifice is young ({@link #YOUTH_BAR}): obsidian does not keep, glass takes up water and
 *      devitrifies over a few million years, so a flow that still reads as black glass belongs to a volcano still active.</li>
 *  </ul>
 *  A stratovolcano's vents are on its flank, where a dome or a flank fissure breaks out below the summit; a caldera's are on
 *  its floor, as the Big Obsidian Flow's is in Newberry's caldera. At most {@link #PER_VOLCANO} a volcano, more the younger
 *  and more silicic it is, and {@link #SPACING} blocks apart.
 *
 *  THE ROUTE. A flow runs the way {@link LavaFlow} says lava runs over the model's ground, the course R211's tubes follow:
 *  pulled toward the fall line, slow to turn, stopped by water, a channel bed, the waterline, a face margin, its own flow or
 *  ponding. Rhyolite is a hundred thousand times stiffer than basalt, so its course wanders less and it is short: a few
 *  hundred metres, rarely two kilometres, and it stops where the lava's crust could no longer be pushed, not at the ground's
 *  foot. Where the front slowed it split: lobes leave the main tongue near its end on their own courses downhill.
 *
 *  THE FORM. A tongue as thick at its sides as in its middle, ten to thirty metres, filling the ground it ran over rather
 *  than draping it (its top is laid on the ground smoothed over a flow's width, so a gully under it is filled and a knoll
 *  higher than the lava stands through as a kipuka). Its edge is where it stopped: lobed at two scales and ragged at the
 *  block, never a smooth outline, standing back from any water it met. The sides and front are steep, a near-vertical
 *  face with a rounded crest, the lower part buried under a talus apron of the blocks that fell from it at the angle of
 *  repose. Its top is a jumble of tilted blocks of glass and pumice, crossed by arcuate pressure ridges bowed downstream (the
 *  middle of the flow ran ahead of its margins), closer together toward the front where the crust was shoved up; along the
 *  highest crests the crust opened as crease cracks, and a few spines of glass were squeezed up near the vent and on the
 *  ridges. Nothing grows on it.
 *
 *  THE BLOCKS. A flow is traced on its first touch; each block column is a pure function of its position and the planet
 *  ({@link #column}), so it agrees with itself across every chunk and region seam. A flow keeps clear of every face edge by
 *  more than its own reach, so no seam crosses one. Not terrain in the sampler's sense: nothing here moves a column the
 *  sampler returns; the generator builds the flow after the surface pass, and the biome source and report read the same
 *  columns. */
public final class ObsidianFlows {
    /** R440. The edifice silica a stratovolcano needs to erupt glass, and the youth any silicic edifice needs for its glass
     *  still to be glass. */
    public static final double SILICA_BAR=Volcanoes.SILICIC,YOUTH_BAR=.25;
    /** Least distance between two vents, in blocks: two flows off one flank are separate tongues, not one sheet. */
    public static final double SPACING=260;
    /** Vents a volcano holds at most, and the flank positions tried for each. */
    static final int PER_VOLCANO=3,TRIES=10;
    /** The least height over the sea a vent stands at. */
    static final double ABOVE_SEA=8;
    /** A vent site lies at least this many channel widths from every channel. 8 is above the 4.5 cap a column reports for a planform
     *  (overlay) entry, so the test goes through {@code PlanetModel.channelClear}, which reads the entry's built extents past the cap (RR-11a). */
    static final double CHANNEL_CLEAR_WIDTHS=8;
    /** A flow's drawn length bounds and median, in blocks along its course. */
    public static final double MIN_LENGTH=110,MAX_LENGTH=900,MEDIAN_LENGTH=300;
    /** The thinnest and thickest a flow's front stands, in blocks. */
    public static final double MIN_THICK=10,MAX_THICK=30;
    /** The widest half-width a tongue reaches, and the least. */
    public static final double MIN_HALF=30,MAX_HALF=120;
    /** How far past its nominal half-width a lobed edge can carry a flow, as a factor. */
    static final double LOBE_REACH=1.42;
    /** The angle of repose of the talus apron, in blocks of fall per block out. */
    public static final double REPOSE=.72;
    /** Blocks a flow's edge stands back from water, a channel bed or the waterline, over and above its talus. */
    static final double CLEAR=4;
    /** The tallest a spine stands over the flow's surface. */
    public static final int MAX_SPINE=11;
    /** How far under a flow's ground, and how far over its top, the biome claim reaches. Under the ground so a player
     *  digging into the glass is still on the flow; over the top so the air a player stands in on it is too. */
    public static final int CLAIM_DEPTH=8,CLAIM_AIR=12;
    /** Raster spacing of the smoothed ground and the water distance a built flow keeps, in blocks. */
    static final int RASTER=4;
    /** Why a course stopped, after LavaFlow's own reasons. */
    public static final int WATER=4,FACE=5;
    private static final int BIN=32,COARSE=512;
    private static final long SALT=0x0B51_D1A5L;

    /** What the build puts at a block of a flow column. */
    public enum Block {KEEP,OBSIDIAN,BANDED,PUMICE,BRECCIA}
    /** What a column of a flow is: its main body, the talus apron at its foot. */
    public enum Part {BODY,TALUS}

    /** One lobe of a flow: its course, the arc length along it, the heading, and per vertex the half-width and the thickness
     *  of the tongue there. {@code parent} is the lobe it left (-1 for the main tongue) at {@code parentS}. */
    public static final class Lobe {
        public final int index,parent;
        public final double parentS,length;
        final double[] x,z,s,heading;
        final float[] half,thick;
        Lobe(int index,int parent,double parentS,double[] x,double[] z,double[] heading,float[] half,float[] thick) {
            this.index=index;this.parent=parent;this.parentS=parentS;this.x=x;this.z=z;this.heading=heading;this.half=half;this.thick=thick;
            s=new double[x.length];
            for(int i=1;i<x.length;i++) s[i]=s[i-1]+Math.hypot(x[i]-x[i-1],z[i]-z[i-1]);
            length=s[s.length-1];
        }
        public int vertices() {return x.length;}
        public double x(int i) {return x[i];}
        public double z(int i) {return z[i];}
        public double s(int i) {return s[i];}
        public double heading(int i) {return heading[i];}
        public double half(int i) {return half[i];}
        public double thick(int i) {return thick[i];}
        int segment(double at) {
            int lo=0,hi=s.length-1;
            if(at<=s[0]) return 0;
            if(at>=s[hi]) return Math.max(0,hi-1);
            while(hi-lo>1) {int mid=(lo+hi)>>>1;if(s[mid]<=at) lo=mid;else hi=mid;}
            return lo;
        }
        double at(float[] field,double at) {
            if(s.length==1) return field[0];
            int j=segment(at);double t=Noise.clamp((at-s[j])/Math.max(1e-9,s[j+1]-s[j]),0,1);
            return field[j]+(field[j+1]-field[j])*t;
        }
        public double halfAt(double at) {return at(half,at);}
        public double thickAt(double at) {return at(thick,at);}
        public double[] point(double at) {
            if(s.length==1) return new double[]{x[0],z[0]};
            int j=segment(at);double t=Noise.clamp((at-s[j])/Math.max(1e-9,s[j+1]-s[j]),0,1);
            return new double[]{x[j]+(x[j+1]-x[j])*t,z[j]+(z[j+1]-z[j])*t};
        }
        public double[] tangent(double at) {
            if(s.length==1) return new double[]{Math.cos(heading[0]),Math.sin(heading[0])};
            int j=segment(at);double dx=x[j+1]-x[j],dz=z[j+1]-z[j],l=Math.max(1e-9,Math.hypot(dx,dz));
            return new double[]{dx/l,dz/l};
        }
    }

    /** A spine of glass squeezed up through the crust: its centre, radius and height over the surface round it. */
    public record Spine(double x,double z,double radius,double height,long seed) {}

    /** One vent's flow: where it is, and (traced on first touch) its lobes, spines and rasters. */
    public static final class Flow {
        public final int id,face,cell;
        /** R440. The edifice this flow erupted from ({@link Volcanoes#edifices}). */
        public final int volcano;
        /** Where the vent is, the ground there, how young its volcano is (R440; was the fumarole district) and the crust age. */
        public final double x,z,ground,district,age;
        final long seed;
        /** The flow's drawn length, front thickness, widest half-width, the vent dome's radius, the ridge spacing and bow. */
        public final double target,thickness,width,dome,spacing,bow;
        final double wander;
        final int boundMinX,boundMaxX,boundMinZ,boundMaxZ;
        private final ObsidianFlows owner;
        private volatile Built built;
        Flow(ObsidianFlows owner,int id,int face,int cell,double x,double z,double ground,double district,double age,long seed,int volcano) {
            this.owner=owner;this.id=id;this.face=face;this.cell=cell;this.x=x;this.z=z;this.ground=ground;this.district=district;this.age=age;this.seed=seed;
            this.volcano=volcano;
            var r=new Random(seed);
            target=Noise.clamp(MEDIAN_LENGTH*Math.exp(.5*r.nextGaussian()),MIN_LENGTH,MAX_LENGTH);
            thickness=Noise.clamp(MIN_THICK+(MAX_THICK-MIN_THICK)*Math.pow(r.nextDouble(),1.3),MIN_THICK,MAX_THICK);
            width=Noise.clamp(target*(.17+.17*r.nextDouble()),Math.max(MIN_HALF,2.4*thickness),MAX_HALF);
            dome=Noise.clamp(width*(.35+.2*r.nextDouble()),16,48);
            spacing=24+22*r.nextDouble();
            bow=.35+.35*r.nextDouble();
            wander=.012+.014*r.nextDouble();
            double reach=reach(this);
            boundMinX=(int)Math.floor(x-reach);boundMaxX=(int)Math.ceil(x+reach);boundMinZ=(int)Math.floor(z-reach);boundMaxZ=(int)Math.ceil(z+reach);
        }
        Built built() {
            Built b=built;
            if(b==null) synchronized(this) {
                b=built;
                if(b==null) built=b=new Builder(owner,this).build();
            }
            return b;
        }
        public List<Lobe> lobes() {return built().lobes;}
        public List<Spine> spines() {return built().spines;}
        /** Why the main course stopped: LavaFlow's reasons and this class's. */
        public int reason() {return built().reason;}
        /** The main tongue's course length, which a short course that ponded or met water makes less than the target. */
        public double length() {return built().lobes.getFirst().length;}
        public int minX() {return built().minX;}
        public int maxX() {return built().maxX;}
        public int minZ() {return built().minZ;}
        public int maxZ() {return built().maxZ;}
    }
    record Built(List<Lobe> lobes,List<Spine> spines,Map<Long,int[]> bins,int reason,int minX,int maxX,int minZ,int maxZ,
                 int rx,int rz,int rw,int rh,float[] smooth,float[] dry,float[] arrival,double front) {}

    /** Traces one flow from its vent. */
    private static final class Builder {
        final ObsidianFlows owner;final Flow flow;final PlanetModel model;final Random rng;
        Builder(ObsidianFlows owner,Flow flow) {this.owner=owner;this.flow=flow;model=owner.model;rng=new Random(flow.seed^0x5EEDL);}

        Built build() {
            var fall=LavaFlow.downslope(model,flow.x,flow.z);
            double heading=fall[2]<LavaFlow.FLAT?rng.nextDouble()*2*Math.PI:Math.atan2(fall[1],fall[0]);
            var stop=owner.stopper(flow.face,flow.width);
            var course=LavaFlow.trace(model,flow.x,flow.z,heading,flow.seed^0x0B5CL,flow.target,flow.wander,stop);
            // A vent whose course meets water at once erupted onto the flank beside: the longest of three headings round the fall line.
            for(double turn:new double[]{-.7,.7}) {
                if(course.length()>=flow.target*.6) break;
                var tried=LavaFlow.trace(model,flow.x,flow.z,heading+turn,flow.seed^0x0B5CL,flow.target,flow.wander,stop);
                if(tried.length()>course.length()*1.25) course=tried;
            }
            var lobes=new ArrayList<Lobe>();
            // A course cut short by water or ponding spread no wider for it: a short flow is a stubby lobe, as wide as it is long.
            double widest=Math.min(flow.width,Math.max(flow.dome*1.1,.32*course.length()+flow.dome*.45));
            lobes.add(lobe(0,-1,0,course,Math.min(flow.dome,widest),widest,1));
            var main=lobes.getFirst();
            // Lobes where the front slowed and split: off the main tongue's last reach, each on its own course downhill.
            int wanted=main.length<140?0:rng.nextDouble()<.3?0:1+(rng.nextDouble()<.45?1:0)+(rng.nextDouble()<.15?1:0);
            for(int k=0,tries=0;k<wanted&&tries<wanted*3;tries++) {
                double at=main.length*(.4+.45*rng.nextDouble());
                double[] p=main.point(at),tan=main.tangent(at);
                double side=rng.nextBoolean()?1:-1,off=Math.toRadians(28+38*rng.nextDouble())*side;
                double h=Math.atan2(tan[1],tan[0])+off;
                double half=main.halfAt(at)*(.5+.25*rng.nextDouble());
                // Out from the axis to where it breaks through the tongue's side, then its own course from there.
                double length=Math.max(half*1.2,(main.length-at)*(.35+.4*rng.nextDouble())+half*.8);
                var c=LavaFlow.trace(model,p[0],p[1],h,flow.seed^(0x10BEL+k*0x9E37L),length,flow.wander,owner.stopper(flow.face,half));
                if(c.length()<half*.9) continue;
                lobes.add(lobe(lobes.size(),0,at,c,half*.8,half,.72+.2*rng.nextDouble()));
                k++;
            }
            // Spines: most by the vent, where the stiffest glass was squeezed up last, a few out on the ridged crust.
            var spines=new ArrayList<Spine>();
            int count=(int)Math.floor(main.length/160+rng.nextDouble()*1.6);
            for(int k=0;k<count;k++) {
                double at=main.length*Math.pow(rng.nextDouble(),2.2)*.85;
                double[] p=main.point(at),tan=main.tangent(at);
                double off=(rng.nextDouble()*2-1)*main.halfAt(at)*.55;
                spines.add(new Spine(p[0]-tan[1]*off,p[1]+tan[0]*off,1.2+1.5*rng.nextDouble(),4+(MAX_SPINE-4)*Math.pow(rng.nextDouble(),1.5),rng.nextLong()));
            }
            // Bounds: every vertex out to its lobed edge and talus.
            double lx=Double.POSITIVE_INFINITY,hx=Double.NEGATIVE_INFINITY,lz=Double.POSITIVE_INFINITY,hz=Double.NEGATIVE_INFINITY;
            var building=new HashMap<Long,List<Integer>>();
            for(var l:lobes) {
                for(int i=0;i<l.vertices();i++) {
                    double pad=l.half[i]*LOBE_REACH+l.thick[i]*1.3+8+(i==l.vertices()-1||i==0?l.half[i]*.9:0);
                    lx=Math.min(lx,l.x[i]-pad);hx=Math.max(hx,l.x[i]+pad);lz=Math.min(lz,l.z[i]-pad);hz=Math.max(hz,l.z[i]+pad);
                }
                for(int j=0;j<Math.max(1,l.vertices()-1);j++) {
                    int j1=Math.min(j+1,l.vertices()-1);
                    double pad=Math.max(l.half[j],l.half[j1])*LOBE_REACH+Math.max(l.thick[j],l.thick[j1])*1.3+8
                            +(j==0||j1==l.vertices()-1?Math.max(l.half[j],l.half[j1])*.9:0);
                    int bx0=Math.floorDiv((int)Math.floor(Math.min(l.x[j],l.x[j1])-pad),BIN),bx1=Math.floorDiv((int)Math.ceil(Math.max(l.x[j],l.x[j1])+pad),BIN);
                    int bz0=Math.floorDiv((int)Math.floor(Math.min(l.z[j],l.z[j1])-pad),BIN),bz1=Math.floorDiv((int)Math.ceil(Math.max(l.z[j],l.z[j1])+pad),BIN);
                    for(int bz=bz0;bz<=bz1;bz++) for(int bx=bx0;bx<=bx1;bx++) building.computeIfAbsent(key(bx,bz),q->new ArrayList<>()).add(l.index<<16|j);
                }
            }
            var bins=new HashMap<Long,int[]>();
            for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
            int minX=(int)Math.floor(lx),maxX=(int)Math.ceil(hx),minZ=(int)Math.floor(lz),maxZ=(int)Math.ceil(hz);
            // The ground smoothed over a flow's width (its top is laid on that, so a gully fills), and each sample's distance to
            // water, a channel bed or the waterline (the edge stands back from it).
            int rx=Math.floorDiv(minX,RASTER)-6,rz=Math.floorDiv(minZ,RASTER)-6,rw=Math.floorDiv(maxX,RASTER)+7-rx,rh=Math.floorDiv(maxZ,RASTER)+7-rz;
            float[] ground=new float[rw*rh],dry=new float[rw*rh];
            int sea=model.config.seaLevel();
            for(int j=0;j<rh;j++) for(int i=0;i<rw;i++) {
                var sm=model.column((rx+i)*RASTER,(rz+j)*RASTER);
                ground[j*rw+i]=(float)sm.height();
                boolean wet=Double.isFinite(sm.water())||sm.channelDistance()<1.5||sm.height()<=sea+1;
                dry[j*rw+i]=wet?0:1e6f;
            }
            float[] smooth=blur(blur(ground,rw,rh,5),rw,rh,5);
            chamfer(dry,rw,rh);
            long t0=System.nanoTime();
            float[] arrival=arrival(lobes,bins,rx,rz,rw,rh);
            if(System.getenv("OBSIDIAN_TIME")!=null) System.err.printf(java.util.Locale.ROOT,"      flow %d arrival %d x %d in %.2f s, bins %d%n",flow.id,rw,rh,(System.nanoTime()-t0)/1e9,bins.size());
            var end=lobes.getFirst();
            var partial=new Built(lobes,spines,bins,course.reason(),minX,maxX,minZ,maxZ,rx,rz,rw,rh,smooth,dry,arrival,0);
            double front=raster(partial,arrival,end.x[end.vertices()-1],end.z[end.vertices()-1]);
            return new Built(List.copyOf(lobes),List.copyOf(spines),bins,course.reason(),minX,maxX,minZ,maxZ,rx,rz,rw,rh,smooth,dry,arrival,front);
        }

        /** A lobe over a traced course: its half-width swelling from {@code start} to {@code widest} over the first part of its
         *  length and wandering along it, its thickness growing toward the front where the crust piled up. */
        Lobe lobe(int index,int parent,double parentS,LavaFlow.Course c,double start,double widest,double thickShare) {
            int n=c.vertices();
            double[] xs=c.x(),zs=c.z(),hs=c.heading();
            if(n==1) {xs=new double[]{xs[0],xs[0]+Math.cos(hs[0])};zs=new double[]{zs[0],zs[0]+Math.sin(hs[0])};hs=new double[]{hs[0],hs[0]};n=2;}
            float[] half=new float[n],thick=new float[n];
            double length=(n-1)*LavaFlow.STEP;
            long seed=flow.seed^(index*0x632BE59BD9B4E019L);
            for(int i=0;i<n;i++) {
                double s=i*LavaFlow.STEP,q=Noise.clamp(s/Math.max(1,Math.min(length,flow.target)*.45),0,1);
                double swell=1+.14*Noise.value(seed^0x5A1L,s/83,0,.5)+.07*Noise.value(seed^0x5A2L,s/29,0,.5);
                half[i]=(float)((start+(widest-start)*Noise.smooth(q))*swell);
                double front=Noise.clamp(s/Math.max(1,length),0,1);
                thick[i]=(float)(flow.thickness*thickShare*(.62+.38*Noise.smooth(front))*(1+.08*Noise.value(seed^0x7C1L,s/61,0,.5)));
            }
            return new Lobe(index,parent,parentS,xs,zs,hs,half,thick);
        }
        /** Two passes of a separable box blur of radius r samples. */
        /** When the lava reached each raster sample, in blocks of travel at the tongue's middle: the shortest path from the vent
         *  through the flow, fast along the middle of a lobe and slow at its margins, where the crust dragged on the ground. A
         *  pressure ridge is the front shoved up where it stood at one moment, so the ridges are this field's contours: arcs bowed
         *  downstream, carried round a bend and on into each lobe with no seam where the nearest segment changes. Sixteen
         *  neighbours (knight's moves included), so a front is round rather than an octagon. */
        float[] arrival(List<Lobe> lobes,Map<Long,int[]> bins,int rx,int rz,int rw,int rh) {
            long tStart=System.nanoTime();
            int n=rw*rh;float[] speed=new float[n],time=new float[n];
            // Only the ground the flow itself covers is walked. Letting the front run over the country round the tongue
            // filled the heap with the whole bounding box -- a long flow's box is a quarter of a million samples and the
            // search ran out of memory -- and it let a ridge arrive at a lobe the long way round, outside the glass.
            for(int j=0;j<rh;j++) for(int i=0;i<rw;i++) {
                double px=(rx+i)*RASTER,pz=(rz+j)*RASTER;
                double q=place(lobes,bins,flow.dome,px,pz).q;
                if(q>LOBE_REACH+.4) continue;// outside the flow: never entered
                double wobble=1+.22*Noise.value(flow.seed^0xA771L,(px*.8-pz*.6)/57,0,(px*.6+pz*.8)/57);
                speed[j*rw+i]=(float)Math.max(.05,(.28+.72*(1-Math.min(1,q*q)))*wobble);
            }
            long tSpeed=System.nanoTime();
            Arrays.fill(time,Float.POSITIVE_INFINITY);
            int vi=Math.clamp((int)Math.round(flow.x/RASTER-rx),0,rw-1),vj=Math.clamp((int)Math.round(flow.z/RASTER-rz),0,rh-1);
            if(speed[vj*rw+vi]<=0) speed[vj*rw+vi]=.3f;// the vent is always the source, whatever the raster rounded it to
            int[][] moves={{1,0},{0,1},{-1,0},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1},{2,1},{1,2},{-2,1},{-1,2},{2,-1},{1,-2},{-2,-1},{-1,-2}};
            // A binary heap over a long[]: the distance in sixty-fourths in the high bits, the sample in the low 24. Boxed
            // Longs in a java.util.PriorityQueue cost more in headers than the field itself does.
            long[] heap=new long[1024];int size=0;
            time[vj*rw+vi]=0;heap[size++]=(long)(vj*rw+vi);
            long polls=0,pushes=0;
            while(size>0) {
                polls++;
                long key=heap[0];
                heap[0]=heap[--size];
                for(int k=0;;) {
                    int l=2*k+1,r=l+1,best=k;
                    if(l<size&&heap[l]<heap[best]) best=l;
                    if(r<size&&heap[r]<heap[best]) best=r;
                    if(best==k) break;
                    long t=heap[k];heap[k]=heap[best];heap[best]=t;k=best;
                }
                int at=(int)(key&0xFFFFFFL);double d=(key>>>24)/64.0;
                if(d>time[at]+.02) continue;
                int i=at%rw,j=at/rw;
                for(int[] m:moves) {
                    int ai=i+m[0],aj=j+m[1];
                    if(ai<0||aj<0||ai>=rw||aj>=rh) continue;
                    int to=aj*rw+ai;
                    if(speed[to]<=0) continue;
                    double nd=time[at]+RASTER*Math.hypot(m[0],m[1])*2/(speed[at]+speed[to]);
                    if(nd>=time[to]) continue;
                    time[to]=(float)nd;pushes++;
                    if(size==heap.length) heap=Arrays.copyOf(heap,size*2);
                    long entry=(long)Math.round(nd*64)<<24|to;
                    int k=size++;
                    while(k>0) {int up=(k-1)>>>1;if(heap[up]<=entry) break;heap[k]=heap[up];k=up;}
                    heap[k]=entry;
                }
            }
            // A sample the walk never reached -- a pocket of body cut off from the vent by a pinch in the tongue -- takes
            // the last time the walk did reach, so the ridge field stays finite everywhere the build reads it.
            float last=0;
            for(int k=0;k<n;k++) if(time[k]<Float.POSITIVE_INFINITY&&time[k]>last) last=time[k];
            for(int k=0;k<n;k++) if(time[k]==Float.POSITIVE_INFINITY) time[k]=last;
            if(System.getenv("OBSIDIAN_TIME")!=null) System.err.printf(java.util.Locale.ROOT,"        speed %.2f s, dijkstra polls %d pushes %d%n",(tSpeed-tStart)/1e9,polls,pushes);
            return time;
        }
        static float[] blur(float[] a,int w,int h,int r) {
            float[] t=new float[a.length],o=new float[a.length];
            for(int j=0;j<h;j++) for(int i=0;i<w;i++) {
                double sum=0;int n=0;
                for(int k=-r;k<=r;k++) {int x=Math.clamp(i+k,0,w-1);sum+=a[j*w+x];n++;}
                t[j*w+i]=(float)(sum/n);
            }
            for(int j=0;j<h;j++) for(int i=0;i<w;i++) {
                double sum=0;int n=0;
                for(int k=-r;k<=r;k++) {int y=Math.clamp(j+k,0,h-1);sum+=t[y*w+i];n++;}
                o[j*w+i]=(float)(sum/n);
            }
            return o;
        }
        /** Distance in blocks to the nearest zero sample, by a two-pass chamfer over the raster. */
        static void chamfer(float[] d,int w,int h) {
            float a=RASTER,b=(float)(RASTER*Math.sqrt(2));
            for(int j=0;j<h;j++) for(int i=0;i<w;i++) {
                float v=d[j*w+i];
                if(i>0) v=Math.min(v,d[j*w+i-1]+a);
                if(j>0) v=Math.min(v,d[(j-1)*w+i]+a);
                if(i>0&&j>0) v=Math.min(v,d[(j-1)*w+i-1]+b);
                if(i<w-1&&j>0) v=Math.min(v,d[(j-1)*w+i+1]+b);
                d[j*w+i]=v;
            }
            for(int j=h-1;j>=0;j--) for(int i=w-1;i>=0;i--) {
                float v=d[j*w+i];
                if(i<w-1) v=Math.min(v,d[j*w+i+1]+a);
                if(j<h-1) v=Math.min(v,d[(j+1)*w+i]+a);
                if(i<w-1&&j<h-1) v=Math.min(v,d[(j+1)*w+i+1]+b);
                if(i>0&&j<h-1) v=Math.min(v,d[(j+1)*w+i-1]+b);
                d[j*w+i]=v;
            }
        }
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final int side,sea;
    private final List<Flow> flows;
    private final Map<Long,int[]> coarse;
    private final String siting;

    public static ObsidianFlows of(PlanetModel model) {return model.obsidianFlows();}

    ObsidianFlows(PlanetModel model) {
        this.model=model;grid=model.grid;side=model.config.side();sea=model.config.seaLevel();
        // 1. The silicic volcanoes that erupted lately: arc stratovolcanoes on thick crust, and calderas.
        var volcanoes=model.volcanoes.edifices();int silicicVolcanoes=0,young=0;
        var found=new ArrayList<Flow>();
        int[] refused=new int[4];// 0 face edge, 1 no dry flank, 2 too near another vent, 3 off the edifice's rock
        for(var e:volcanoes) {
            if(!Volcanoes.silicic(e)) continue;
            silicicVolcanoes++;
            if(e.youth()<YOUTH_BAR) continue;
            young++;
            // More vents the younger and more silicic: a caldera one or two on its floor, a cone up to three on its flank.
            int wanted=e.kind()==Volcanoes.Kind.CALDERA?1+(e.youth()>.55?1:0)
                    :Math.clamp(Math.round(.4+2.6*e.youth()*Math.min(1,e.silica()+.2)),1,PER_VOLCANO);
            var rng=new SplittableRandom(e.seed()^SALT);
            int placed=0;
            for(int k=0;k<wanted*TRIES&&placed<wanted;k++) {
                double bearing=rng.nextDouble()*2*Math.PI;
                // On the caldera floor clear of its wall, or on the cone's flank below the summit and above its foot.
                double r=e.kind()==Volcanoes.Kind.CALDERA?e.crater()*(.25+.45*rng.nextDouble()):e.radius()*(.22+.38*rng.nextDouble());
                // From the crater's true centre: the outline's displacement can carry it off the nominal one by more than a
                // caldera's radius.
                double[] centre=model.volcanoes.craterCentre(e);
                double x=Math.floor(centre[0]+r*Math.cos(bearing))+.5,z=Math.floor(centre[1]+r*Math.sin(bearing))+.5;
                var s=model.column((int)Math.floor(x),(int)Math.floor(z));
                if(Double.isFinite(s.water())||!model.channelClear((int)Math.floor(x),(int)Math.floor(z),CHANNEL_CLEAR_WIDTHS)||s.height()<=sea+ABOVE_SEA) {if(k==wanted*TRIES-1) refused[1]++;continue;}
                int cell=grid.cellAt(x,z),face=grid.face(cell);
                // On the silicic edifice's own rock, the ash-and-andesite column: on a coarse grid a vent near a small cone's
                // foot can fall in a cell whose centre is off the cone.
                if(model.volcanoes.rock(cell)!=1) {refused[3]++;continue;}
                long seed=Noise.mix(model.seed^SALT^(e.id()*31L+k)*0x9E3779B97F4A7C15L);
                var probe=new Flow(this,found.size(),face,cell,x,z,s.height(),e.youth(),model.age(cell),seed,e.id());
                if(!inside(face,x,z,reach(probe))) {refused[0]++;continue;}
                boolean near=false;
                for(var o:found) if(o.face==face&&Math.hypot(o.x-x,o.z-z)<SPACING) {near=true;break;}
                if(near) {refused[2]++;continue;}
                found.add(probe);placed++;
            }
        }
        flows=List.copyOf(found);
        var building=new HashMap<Long,List<Integer>>();
        for(var f:flows)
            for(int bz=Math.floorDiv(f.boundMinZ,COARSE);bz<=Math.floorDiv(f.boundMaxZ,COARSE);bz++)
                for(int bx=Math.floorDiv(f.boundMinX,COARSE);bx<=Math.floorDiv(f.boundMaxX,COARSE);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id);
        var bins=new HashMap<Long,int[]>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        coarse=bins;
        siting=String.format(Locale.ROOT,"%d flows from %d young silicic volcanoes: %d volcanoes, %d of them silicic, %d erupted lately; "
                        +"refused %d at a face edge, %d with no dry flank, %d too near another vent, %d off the edifice's rock",
                flows.size(),young,volcanoes.size(),silicicVolcanoes,young,refused[0],refused[1],refused[2],refused[3]);
    }
    /** Whether a volcanic cell's lava is silica-rich: its column is the ash-and-andesite arc. */
    public static boolean silicic(PlanetModel model,int cell) {
        return model.lithology.sequence(cell)[0]==Lithology.Unit.ANDESITE;
    }
    /** How far from its vent a flow can lay a block, and so how far inside its face a vent must stand. */
    static double reach(Flow f) {return f.target+f.width*SWELL*LOBE_REACH*1.9+MAX_THICK*1.3+40;}
    /** The most a tongue's half-width swells past its nominal width along its length. */
    static final double SWELL=1.22;
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}
    /** Whether a block position lies on the face at least {@code margin} blocks from its edges. */
    boolean inside(int face,double x,double z,double margin) {
        var p=grid.facePoint(x,z);
        if(p.face()!=face) return false;
        double lx=(p.u()+1)*side*.5,lz=(p.v()+1)*side*.5;
        return lx>=margin&&lz>=margin&&lx<=side-margin&&lz<=side-margin;
    }
    /** Where a course must stop: water across or ahead of it (standing or running water, the bed of a channel even where it runs
     *  dry, ground at the waterline) or a face margin that keeps the whole lobe's reach on its face. */
    LavaFlow.Stop stopper(int face,double half) {
        // The axis only: the tongue's own width stands back from water column by column, so a channel beside the course narrows
        // the flow rather than ending it.
        double lateral=9,margin=half*SWELL*LOBE_REACH*1.9+MAX_THICK*1.3+24;
        return (x,z,h)->{
            if(!inside(face,x,z,margin)) return FACE;
            double cx=Math.cos(h),cz=Math.sin(h);
            for(int k=-1;k<=2;k++) {
                double px=k==2?x+cx*10:x-cz*k*lateral,pz=k==2?z+cz*10:z+cx*k*lateral;
                var s=model.column((int)Math.floor(px),(int)Math.floor(pz));
                if(Double.isFinite(s.water())||s.channelDistance()<1.5||s.height()<=sea+1) return WATER;
            }
            return 0;
        };
    }

    public List<Flow> flows() {return flows;}
    /** How the vents were sited, without tracing any flow. */
    public String siting() {return siting;}

    /** Whether any flow's conservative bounds reach the chunk whose north-west block is (minX, minZ); traces nothing. */
    public boolean touches(int minX,int minZ) {
        if(flows.isEmpty()) return false;
        int[] ids=coarse.get(key(Math.floorDiv(minX,COARSE),Math.floorDiv(minZ,COARSE)));
        if(ids==null) {
            ids=coarse.get(key(Math.floorDiv(minX+15,COARSE),Math.floorDiv(minZ+15,COARSE)));
            if(ids==null) return false;
        }
        for(int id:ids) {
            var f=flows.get(id);
            if(f.boundMaxX<minX||f.boundMinX>minX+15||f.boundMaxZ<minZ||f.boundMinZ>minZ+15) continue;
            var b=f.built();
            if(b.maxX<minX||b.minX>minX+15||b.maxZ<minZ||b.minZ>minZ+15) continue;
            return true;
        }
        return false;
    }

    /** One column of a flow: the model's ground under it (a whole block), the top of the flow, which part it is, and what the
     *  build needs to choose each block's glass. */
    public static final class Column {
        public final Flow flow;
        public final int x,z,ground,top;
        public final Part part;
        /** Blocks inside the flow's edge (negative out on the talus), the thickness of the tongue at this column, and how far
         *  along its lobe and across it the column stands. */
        public final double inside,thickness,along,across;
        /** Whether a crease crack opens here, and whether a spine stands here. */
        public final boolean crack,spine;
        /** The jumbled block of crust this column's surface belongs to, and how near the column is to a ridge crest (1 on it). */
        final long crust;
        public final double crest;
        Column(Flow flow,int x,int z,int ground,int top,Part part,double inside,double thickness,double along,double across,boolean crack,boolean spine,long crust,double crest) {
            this.flow=flow;this.x=x;this.z=z;this.ground=ground;this.top=top;this.part=part;this.inside=inside;this.thickness=thickness;
            this.along=along;this.across=across;this.crack=crack;this.spine=spine;this.crust=crust;this.crest=crest;
        }
        /** The glass the build lays at y, over the column's surface block as the surface pass left it. KEEP above the top and
         *  under the surface. */
        public Block at(int y,int surface,long planet) {
            if(y>top||y<surface) return Block.KEEP;
            int depth=top-y;
            if(part==Part.TALUS) {
                // The talus apron: loose blocks fallen from the front, each a block or two across. Glass, pumice and the
                // welded block-and-ash breccia the front bulldozed and shed, mixed as the crust broke. Vanilla has no
                // breccia and the mod already carries one (R225), so the rubble is that rock and not a new one.
                // VO-16b. A scree band of ONE block (obsidian): the old per-block hash of glass, pumice, breccia and banded was the speckle.
                return Block.OBSIDIAN;
            }
            if(spine) return Block.OBSIDIAN;
            // VO-16b. The carapace: FLOW BANDING, bands 2 to 6 blocks wide running parallel to the flow (across the flow, in its own
            // frame), alternating obsidian and banded obsidian, each cell of crust (12 to 16 blocks) shifting the band phase a little
            // so the bands break up in lengths; pumice only on the uppermost block, in the troughs, where the froth gathered.
            int carapace=1+(int)Math.floor(2.4*Noise.unit(crust^0xCA1L));
            if(depth<carapace) {
                double width=2+4*Noise.unit(flow.seed^0xBA2DL);
                double warp=2.5*Noise.value(flow.seed^0xBA2EL,along/23.0,0,across/9.0)+Noise.unit(crust^0xBA2FL);
                boolean banded=((int)Math.floor((across+warp)/width)&1)==0;
                if(depth==0&&crest<.25&&Noise.unit(crust^0xB4EL)<.18&&!crack) return Block.PUMICE;
                return banded?Block.BANDED:Block.OBSIDIAN;
            }
            // Under the crust, dense glass streaked by folded flow bands.
            double band=Noise.value(planet^0xF01DL,(x*.8-z*.6)/9.0,y/2.3+2.2*Noise.value(planet^0xF02DL,x/17.0,y/13.0,z/17.0),(x*.6+z*.8)/9.0);
            return band>.42?Block.BANDED:Block.OBSIDIAN;
        }
    }
    static double hash(long seed,int x,int y,int z) {return Noise.unit(seed^x*0x9E3779B97F4A7C15L^y*0x632BE59BD9B4E019L^z*0x85157AF5D66D8415L);}

    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[8192];
    private static final Column NONE=new Column(null,0,0,0,0,Part.BODY,0,0,0,0,false,false,0,0);
    /** The flow at one block column, or null off every flow. Racy direct-mapped memo: the biome source asks a column once per
     *  vertical quart, and the answer is a pure function of position. */
    public Column column(int bx,int bz) {
        if(flows.isEmpty()) return null;
        long k=key(bx,bz);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE?null:held.column();
        Column c=compute(bx,bz);
        recent[slot]=new Held(k,c==null?NONE:c);
        return c;
    }
    /** The biome claim at a block (a quart's centre): a column of a flow, from a little under its ground to the air over its top. */
    public boolean claims(int bx,int y,int bz) {
        if(flows.isEmpty()) return false;
        var c=column(bx,bz);
        return c!=null&&y>=c.ground-CLAIM_DEPTH&&y<=c.top+CLAIM_AIR;
    }

    private Column compute(int bx,int bz) {
        int[] ids=coarse.get(key(Math.floorDiv(bx,COARSE),Math.floorDiv(bz,COARSE)));
        if(ids==null) return null;
        Column best=null;
        for(int id:ids) {
            var f=flows.get(id);
            if(bx<f.boundMinX||bx>f.boundMaxX||bz<f.boundMinZ||bz>f.boundMaxZ) continue;
            var b=f.built();
            if(bx<b.minX||bx>b.maxX||bz<b.minZ||bz>b.maxZ) continue;
            var c=evaluate(f,b,bx,bz);
            if(c!=null&&(best==null||c.top>best.top)) best=c;
        }
        return best;
    }

    /** Bilinear read of a flow raster at a block position. */
    private static double raster(Built b,float[] field,double x,double z) {
        double gx=x/RASTER-b.rx,gz=z/RASTER-b.rz;
        int i=Math.clamp((int)Math.floor(gx),0,b.rw-2),j=Math.clamp((int)Math.floor(gz),0,b.rh-2);
        double u=Noise.clamp(gx-i,0,1),v=Noise.clamp(gz-j,0,1);
        return Noise.lerp(Noise.lerp(field[j*b.rw+i],field[j*b.rw+i+1],u),Noise.lerp(field[(j+1)*b.rw+i],field[(j+1)*b.rw+i+1],u),v);
    }

    /** Where a point stands in a flow's lobes: its depth inside as a share of the half-width (under 1 inside), and along the
     *  nearest lobe, across it, that lobe's half-width and thickness there. */
    static final class Place {double q=Double.POSITIVE_INFINITY,s,t,w,h;Lobe lobe;}
    /** How deep inside the flow a point stands: the least over every segment of every lobe binned near it, so the outline is one
     *  union of swelling tongues with no seam where the nearest segment changes; rounded at the vent and at each front. */
    static Place place(List<Lobe> lobes,Map<Long,int[]> bins,double dome,double px,double pz) {
        var out=new Place();
        int[] entries=bins.get(key(Math.floorDiv((int)Math.floor(px),BIN),Math.floorDiv((int)Math.floor(pz),BIN)));
        if(entries==null) return out;
        for(int e:entries) {
            var l=lobes.get(e>>>16);int j=e&0xFFFF;
            double ax=l.x[j],az=l.z[j],ex=l.x[j+1]-ax,ez=l.z[j+1]-az,len2=ex*ex+ez*ez;
            if(len2<1e-9) continue;
            double len=Math.sqrt(len2),raw=((px-ax)*ex+(pz-az)*ez)/len2,u=Noise.clamp(raw,0,1);
            double qx=ax+u*ex-px,qz=az+u*ez-pz;
            double side=(ex*(pz-az)-ez*(px-ax))/len;
            double hw=l.half[j]+(l.half[j+1]-l.half[j])*u,qq;
            if(j==0&&raw<0) {
                if(l.parent>=0) continue;// a lobe begins inside its parent
                qq=Math.hypot(raw*len/Math.max(8,dome*.9),side/hw);
            } else if(j==l.x.length-2&&raw>1) qq=Math.hypot((raw-1)*len/Math.max(8,hw*.62),side/hw);
            else qq=Math.hypot(qx,qz)/hw;
            if(qq<out.q) {out.q=qq;out.s=l.s[j]+u*(l.s[j+1]-l.s[j]);out.t=side;out.w=hw;out.h=l.thick[j]+(l.thick[j+1]-l.thick[j])*u;out.lobe=l;}
        }
        return out;
    }

    private Column evaluate(Flow f,Built b,int bx,int bz) {
        double px=bx+.5,pz=bz+.5;
        var at=place(b.lobes,b.bins,f.dome,px,pz);
        double q=at.q,s=at.s,t=at.t,w=at.w,h=at.h;Lobe lobe=at.lobe;
        if(lobe==null||q>LOBE_REACH+1.2) return null;
        long seed=f.seed;
        // Turned coordinates for every noise read: value noise on the block axes prints its lattice (R168).
        double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
        // Lobed at two scales and ragged at the block: where the crust gave way first the front ran on.
        double lobed=.24*Noise.value(seed^0x10BL,rx/58,0,rz/58)+.12*Noise.value(seed^0x10CL,rz/26,0,rx/26)+.035*Noise.value(seed^0x10DL,rx/11,0,rz/11);
        double qd=q/(1+lobed);
        double inside=(1-qd)*w;
        // Standing back from water by its talus and a few blocks more: the flow's toe never reaches the water it met.
        double wet=raster(b,b.dry,px,pz);
        inside=Math.min(inside,wet-CLEAR-h*.75-1.5+1.5*Noise.value(seed^0x10EL,rz/9,0,rx/9));
        // The front and sides: a steep face from the edge with a rounded crest, its lower part under a talus apron at repose.
        double run=h*(.38+.22*(.5+.5*Noise.value(seed^0x2E1L,rx/37,0,rz/37)));
        double core=inside<=0?0:h*(1-Math.pow(1-Noise.clamp(inside/run,0,1),2.2));
        double talusTop=h*(.34+.2*(.5+.5*Noise.value(seed^0x2E2L,rz/29,0,rx/29)));
        // The apron leans on the face and ends where it meets it: no higher than most of the face.
        double apron=Math.min(talusTop+inside*REPOSE,h*.85)+.9*(Noise.value(seed^0x2E3L,rx/2.7,0,rz/2.7));
        if(core<=0&&apron<=.5) return null;
        boolean body=core>=apron;
        double thickness=Math.max(core,apron);
        var column=model.column(bx,bz);
        if(Double.isFinite(column.water())||column.channelDistance()<1.5||column.height()<=sea+1) return null;
        double ground=column.height();
        // The block the ground really tops out at: floor(height+.5), or a rebuilt channel's floor(height) (Sample.top).
        int topBlock=column.top(sea);
        // Laid on the ground smoothed over the flow's width deep inside it, on the ground itself at its edge.
        double level=raster(b,b.smooth,px,pz);
        // A gully deeper than most of the flow's thickness is filled only so far: the lava sagged into it.
        double base=ground+Math.min(h*.8,level-ground)*Noise.smooth(Noise.clamp(inside/(h*.9),0,1));
        double top=base+thickness,crest=0;boolean crack=false,spine=false;long crust=0;
        if(body) {
            double interior=Noise.smooth(Noise.clamp(inside/(h*.8),0,1));
            // Pressure ridges: the front shoved up where it stood at one moment, so each crest follows a contour of the time the lava
            // arrived (bowed downstream, since the middle ran ahead of the margins), closer together toward the front where the
            // crust was shoved hardest; each ridge its own height, breaking along its length.
            double arrived=raster(b,b.arrival,px,pz),share=Noise.clamp(arrived/Math.max(1,b.front),0,1.2);
            // The contour is warped by more than half a ridge's spacing, so the arcs wander, bunch and part instead of
            // printing the arrival field's own concentric rings: a flow whose ridges were unwarped read as a fingerprint.
            double warp=f.spacing*(.42*Noise.value(seed^0x3A2L,rx/61,0,rz/61)+.17*Noise.value(seed^0x3A3L,rz/23,0,rx/23));
            double phase=(arrived*(1+.25*share)+warp)/f.spacing+.5*Noise.value(seed^0x3A1L,arrived/97,0,.5)+Noise.unit(seed^0x3A4L);
            double spacing=f.spacing/(1+.5*share);
            int ridge=(int)Math.floor(phase);double fr=phase-ridge;
            long rs=Noise.mix(seed^ridge*0x9E3779B97F4A7C15L);
            double near=1-Math.abs(2*fr-1);// 1 on a crest, 0 in the trough between
            double breaks=Noise.clamp(.55+.8*Noise.value(rs^0xB1L,rx/15,0,rz/15),0,1);
            // Whole stretches of the crust were never shoved into a ridge at all; without this the ridges cover the flow
            // evenly from edge to edge and the top corrugates like sheet iron.
            double ridged=Noise.clamp(1.5*(.5+.5*Noise.value(seed^0x3A5L,rx/83,0,rz/83))-.16,0,1);
            double amp=(2.6+4.4*Noise.unit(rs^0xA1L))*breaks*ridged*Noise.smooth(Noise.clamp((arrived-f.dome*.8)/Math.max(8,f.dome),0,1))
                    *(.4+.6*interior)*(.7+.7*Math.min(1,share));
            s=arrived;
            crest=Math.pow(near,1.7);
            double ridgeLift=amp*(crest-.35);
            // Levées: the ridges of chilled crust the tongue built along its own sides as it crept, standing a little
            // higher than the glass between them. Along the flanks, where the flow was still moving in a channel of its
            // own making; the front, which was shoved up bodily, has its ridges instead.
            double edge=Noise.clamp(inside/Math.max(1,h),0,4);
            top+=(1.5+2.4*Noise.unit(seed^0x4E1L))*Math.exp(-Math.pow((edge-1.2)/.8,2))*Noise.clamp(1.4*(1-share),0,1)
                    *(.5+.5*(.5+.5*Noise.value(seed^0x4E2L,rz/41,0,rx/41)));
            // The crust cells (12 to 16 blocks) set only which band phase a block belongs to; they no longer set heights.
            var cell=crustCell(seed,bx,bz);
            crust=cell.id();
            top+=ridgeLift;// VO-16b: the cell-by-cell jumble of heights is gone (a flow's top is one surface)
            // Crease cracks along the highest crests: the crust split open as it was shoved up.
            double halfCrack=.55+.6*Noise.unit(rs^0xC1L);
            if(amp>2.3&&(1-near)*spacing*.5<halfCrack&&Noise.value(rs^0xC2L,rx/9,0,rz/9)>-.05&&interior>.6) {
                crack=true;top-=2+amp*.7*(.7+.6*Noise.unit(rs^0xC3L));
            }
            for(var sp:b.spines) {
                double r=Math.hypot(px-sp.x(),pz-sp.z());
                double reach=sp.radius()*(1+.25*Noise.value(sp.seed(),rx/1.7,0,rz/1.7));
                if(r<reach&&interior>.5) {
                    double lift=sp.height()*Math.pow(1-r/reach,1.25);
                    if(base+thickness+lift>top) {top=base+thickness+lift;spine=true;crack=false;}
                }
            }
            top=Math.max(top,base+thickness*.6);
        } else {
            crust=crustCell(seed^0x7A1L,bx,bz).id();
        }
        int g=topBlock,y=(int)Math.floor(top);
        if(y<=g) return null;
        return new Column(f,bx,bz,g,y,body?Part.BODY:Part.TALUS,inside,thickness,s,t,crack,spine,crust,crest);
    }
    /** A block of crust: its hash, the column's offsets from its point in blocks, and the gap to the next nearest point. */
    private record Crust(long id,double ox,double oz,double gap) {}
    /** The block of crust a column's surface belongs to: jittered points in a turned, warped frame, nearest wins. */
    private static Crust crustCell(long seed,int bx,int bz) {
        double scale=14;
        double wx=bx*.83-bz*.56+1.4*Noise.value(seed^0xE1L,bx/11.0,0,bz/11.0),wz=bx*.56+bz*.83+1.4*Noise.value(seed^0xE2L,bz/11.0,0,bx/11.0);
        double gx=wx/scale,gz=wz/scale;int ix=(int)Math.floor(gx),iz=(int)Math.floor(gz);
        double d1=Double.POSITIVE_INFINITY,d2=Double.POSITIVE_INFINITY,ox=0,oz=0;long id=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            long h=Noise.mix(seed^(ix+dx)*0x9E3779B97F4A7C15L^(iz+dz)*0x632BE59BD9B4E019L);
            double cx=ix+dx+.1+.8*Noise.unit(h^1),cz=iz+dz+.1+.8*Noise.unit(h^2);
            double d=Math.hypot(gx-cx,gz-cz);
            if(d<d1) {d2=d1;d1=d;id=h;ox=(gx-cx)*scale;oz=(gz-cz)*scale;}
            else if(d<d2) d2=d;
        }
        return new Crust(id,ox,oz,(d2-d1)*scale);
    }
}
