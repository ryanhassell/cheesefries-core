package org.realisticworldgen.planet;

import java.util.*;

/** R209. Selenite crystal caves: the Cave of the Crystals at Naica, Chihuahua. Chambers hung, floored and crossed with
 *  gypsum crystals metres long, grown over hundreds of thousands of years in hot, still, mineral water just saturated in
 *  calcium sulfate, hundreds of metres underground.
 *
 *  THE CAUSE. Three things together, and the model already carries each:
 *  <ul>
 *  <li>GYPSUM in the rock. The water must carry calcium sulfate, and it gets it from evaporite beds: anhydrite and gypsum
 *      laid down where a closed basin dried. The model names that ground outright ({@link Sediment#EVAPORITE}, the arid
 *      closed basins of the salt flats, sulfur flats and soda lakes), and a basin's evaporite runs under its margins as
 *      well as its floor, so a cell counts by the share of evaporite ground within {@link #GYPSUM_REACH} cells of it.</li>
 *  <li>HEAT. The water must be hot, and cool very slowly just under 58 C, where anhydrite gives way to gypsum and the
 *      crystals grow instead of nucleating. That is the geothermal heat the sulfur flats and travertine terraces already
 *      read ({@link SulfurFlats#heat}: magmatic ground, a rift, a young transform, a plume, blurred over two cells) in a
 *      district {@link Fumaroles}' district field says is venting (its venting half, the sulfur flats' bar).</li>
 *  <li>DEPTH. The chamber must lie deep enough that the water stays hot and still for an age: its roof at least
 *      {@link #ROOF_MIN} blocks under the lowest ground over it, and its floor above the terrain floor.</li>
 *  </ul>
 *  So a chamber is sited per hot, venting, gypsum-bearing district, at the district's hottest cells, and rarely: one a
 *  district and two in a large one, never nearer another than {@link #SPACING}. It is not the halite cave of R213, which
 *  is a shallow, cold chamber in bedded rock salt under the salt flats themselves; this one needs the heat and the depth.
 *
 *  THE FORM. Naica's cavity is a dissolution void along a fault, a horseshoe some thirty metres long and ten wide. So a
 *  chamber is laid along a curved spine that follows the shared mapped-fault tangent, or the actual bed strike where no
 *  fault is mapped, turning anywhere from a gentle bend
 *  to a horseshoe; its width swells and pinches along the spine in a few lobes, tapers at each end over its own length;
 *  its section is broad at the floor and arched at the roof, leans with the measured bedding attitude, and its floor tilts along the
 *  spine and is heaped with breakdown. Nothing about it is a sphere, a capsule or a noise cave.
 *
 *  THE CRYSTALS. Selenite nucleates on every surface and grows away from it, so crystals radiate from the walls, floor and
 *  ceiling at many angles, and their sizes follow a heavy tail: a scatter of little clusters, many small blades, fewer
 *  metre-thick ones, and a handful of giant beams rooted in the floor and lower walls that extend across the chamber.
 *  Each is a straight prism with a chisel end, rasterised as one: a thin crystal is a clean 3D line of
 *  blocks, a thick one a prism of blocks whose section is the same all the way along, so a beam reads as a beam and never
 *  as a staircase of noise (R168). A legacy two-block route through the bare chamber is retained as an accessibility
 *  diagnostic, but it does not constrain growth: natural beams and clusters may cross it, and a chamber need not be
 *  walkable to grow its mineral morphology.
 *
 *  THE BLOCKS. Everything is decided once per chamber into a byte volume ({@link Chamber#code}), built the first time the
 *  biome source or the generator touches the chamber; the generator copies the chamber's codes into each chunk it touches,
 *  so a chunk costs a byte read per block of the chamber it holds and no model scan. Not terrain: nothing here moves a
 *  column the sampler returns, and the model builds it lazily from finished columns ({@link PlanetModel#crystalCaves}). */
public final class CrystalCaves {
    /** Geothermal heat a district's cells must carry, after the blur: the sulfur flats' own bar. */
    static final double HEAT_BAR=SulfurFlats.HEAT_BAR;
    /** The district field a cell must reach: the venting half, the sulfur flats' bar. Deep water circulates through a
     *  district's whole flank, as it does under a basin, not only where it reaches the surface. */
    static final double DISTRICT_BAR=SulfurFlats.DISTRICT_BAR;
    /** Share of evaporite ground, Gaussian-weighted over {@link #GYPSUM_REACH} cells, a cell must carry to be gypsum-bearing. */
    static final double GYPSUM_BAR=.25;
    static final int GYPSUM_REACH=3;
    /** Blocks of rock at least between the roof and the lowest ground over the chamber, and the most extra depth drawn. */
    public static final int ROOF_MIN=40,DEPTH_EXTRA=28;
    /** The deepest a floor may reach: above the deep lava aquifers and clear of bedrock. */
    public static final int MIN_FLOOR_Y=-40;
    /** Blocks of rock round the chamber in which fluid is turned to rock. */
    public static final int SHELL=2;
    /** Least distance between two chambers' centres, in blocks: a hot district breaks into many small runs of cells, and at 640 a CUBE face held six chambers within two kilometres. */
    static final double SPACING=2048;
    /** Chambers a district holds at most, and district cells per extra chamber. */
    static final int PER_DISTRICT=2,CELLS_PER_EXTRA=40;
    /** Hottest cells tried per district. */
    static final int CELLS_TRIED=8;
    private static final long SALT=0x5E1E_417EL;
    private static final int BIN=64;

    /** What the generator lays at one block of a chamber. {@code SHELL} turns fluid to rock and repaints stone as the host
     *  rock but leaves a noise cave's air open, which is how a player finds the chamber; {@code ROCK} is rock whatever was
     *  there, laid only under a cluster so it never hangs from air. */
    public enum Block {KEEP,AIR,SHELL,ROCK,SELENITE_X,SELENITE_Y,SELENITE_Z,CLUSTER_UP,CLUSTER_DOWN,CLUSTER_NORTH,CLUSTER_SOUTH,CLUSTER_WEST,CLUSTER_EAST;
        public boolean crystal() {return ordinal()>=SELENITE_X.ordinal()&&ordinal()<=SELENITE_Z.ordinal();}
        public boolean cluster() {return ordinal()>=CLUSTER_UP.ordinal();}
        /** Inside the chamber: its air, its crystals and its clusters. */
        public boolean interior() {return this==AIR||crystal()||cluster();}
    }
    private static final Block[] CODES=Block.values();

    /** How big a crystal is: the giant beams that cross the chamber, blades a metre or two thick, and small blades. */
    public enum Size {GIANT,LARGE,SMALL}
    /** The structural observation that controls a chamber's initial heading. */
    public enum CausalOrigin {FAULT,BEDDING}
    /** One crystal: its root (inside the rock it grew from) and unit direction, its length, its section's two half-widths,
     *  the surface it grew from (0 floor, 1 wall, 2 ceiling) and whether it is drawn as a line (thin) or a prism. */
    public record Crystal(Size size,double x,double y,double z,double dx,double dy,double dz,double length,double wide,double narrow,int surface) {
        public boolean thin() {return wide<.75;}
    }
    /** One position on the legacy bare-chamber accessibility trace. It describes the cavity before crystal growth and
     *  is not reserved; final crystals or clusters may occupy it. */
    public record RouteStep(int x,int y,int z) {}

    /** One chamber. {@code x, z} is the middle of its spine in blocks, {@code floor} the floor's height there. */
    public static final class Chamber {
        public final int id,cell,face;
        public final double x,z,heading,turn,length,width,height,lean,dip,waist,heat,district,gypsum;
        public final CausalOrigin causalOrigin;
        public final int faultEdge;
        public final double structureY,bedStrikeX,bedStrikeZ,bedDipX,bedDipZ,bedDipRadians;
        public final SulfurFlats.Source source;
        public final double floor;
        public final long seed;
        public final int minX,maxX,minY,maxY,minZ,maxZ;
        /** The lowest ground over the chamber's footprint, which its depth is measured from. */
        public final double ground;
        private final double[] px,pz,widthAmp,widthFreq,widthPhase;
        private final double[] alcoveS,alcoveSide,alcoveDepth,alcoveHalf,alcoveH,alcoveHH;
        private final double heightAmp,heightFreq,heightPhase,floorAmp,floorFreq,floorPhase,endA,endB,shapeA,shapeB,endShiftA,endShiftB;
        private volatile Volume volume;
        Chamber(int id,int cell,int face,double x,double z,double heading,Structure.Sample fabric,double structureY,double floor,double ground,
                double heat,double district,double gypsum,SulfurFlats.Source source,long seed) {
            this.id=id;this.cell=cell;this.face=face;this.x=x;this.z=z;this.heading=heading;this.floor=floor;this.ground=ground;
            this.heat=heat;this.district=district;this.gypsum=gypsum;this.source=source;this.seed=seed;
            causalOrigin=fabric.faulted()?CausalOrigin.FAULT:CausalOrigin.BEDDING;faultEdge=fabric.faultEdge();this.structureY=structureY;
            bedStrikeX=fabric.strikeX();bedStrikeZ=fabric.strikeZ();bedDipX=fabric.dipX();bedDipZ=fabric.dipZ();bedDipRadians=fabric.dipRadians();
            Random rng=new Random(seed);
            length=Noise.clamp(46*Math.exp(.3*rng.nextGaussian()),30,84);
            width=Noise.clamp(8.5*Math.exp(.22*rng.nextGaussian()),6,13);
            height=Noise.clamp(12*Math.exp(.2*rng.nextGaussian()),8.5,17);
            // From a gentle bend to Naica's horseshoe.
            turn=(rng.nextBoolean()?1:-1)*Math.PI*(.15+.7*Math.pow(rng.nextDouble(),1.3));
            double alongX=Math.cos(heading),alongZ=Math.sin(heading),acrossX=-alongZ,acrossZ=alongX;
            double bedSlope=Math.tan(fabric.dipRadians());
            // The floor follows the bed at chamber depth. Moving down-dip lowers it; the transverse component gives the
            // arched section its lean. Noise still roughens the floor below, but no independent direction is invented.
            dip=Noise.clamp(-bedSlope*(alongX*fabric.dipX()+alongZ*fabric.dipZ()),-.16,.16);
            lean=Noise.clamp(bedSlope*(acrossX*fabric.dipX()+acrossZ*fabric.dipZ()),-.7,.7);
            waist=.22+.18*rng.nextDouble();
            // Each wall swells and pinches on its own, so the plan is never a tube of one width about its spine: three lobes
            // a side, the first a half wave or more along the whole chamber.
            widthAmp=new double[6];widthFreq=new double[6];widthPhase=new double[6];
            for(int k=0;k<6;k++) {
                int order=k%3;
                widthAmp[k]=(.22+.2*rng.nextDouble())/(order+1);
                widthFreq[k]=(order+1)*Math.PI/length*(.9+.9*rng.nextDouble());
                widthPhase[k]=rng.nextDouble()*2*Math.PI;
            }
            // Side pockets dissolved further along cross-fractures: an alcove bulges one wall over part of its height.
            int alcoves=1+rng.nextInt(4);
            alcoveS=new double[alcoves];alcoveSide=new double[alcoves];alcoveDepth=new double[alcoves];alcoveHalf=new double[alcoves];alcoveH=new double[alcoves];alcoveHH=new double[alcoves];
            for(int k=0;k<alcoves;k++) {
                alcoveS[k]=length*(.15+.7*rng.nextDouble());alcoveSide[k]=rng.nextBoolean()?1:-1;
                alcoveDepth[k]=width*(.35+.6*rng.nextDouble());alcoveHalf[k]=4+6*rng.nextDouble();
                alcoveH[k]=.15+.45*rng.nextDouble();alcoveHH[k]=.2+.25*rng.nextDouble();
            }
            heightAmp=.12+.14*rng.nextDouble();heightFreq=Math.PI/length*(1+1.5*rng.nextDouble());heightPhase=rng.nextDouble()*2*Math.PI;
            floorAmp=.8+1.4*rng.nextDouble();floorFreq=Math.PI/length*(1.5+2*rng.nextDouble());floorPhase=rng.nextDouble()*2*Math.PI;
            endA=width*(.8+1.2*rng.nextDouble());endB=width*(.8+1.2*rng.nextDouble());
            shapeA=1.4+2*rng.nextDouble();shapeB=1.4+2*rng.nextDouble();
            // Each end closes off the spine, to one side or the other, as a fracture's tip does.
            endShiftA=(rng.nextDouble()-.5)*1.2;endShiftB=(rng.nextDouble()-.5)*1.2;
            // The spine, integrated out from its middle both ways.
            int n=64;px=new double[n+1];pz=new double[n+1];
            px[n/2]=x;pz[n/2]=z;double ds=length/n;
            for(int i=n/2+1;i<=n;i++) {double h=headingAt((i-.5)*ds);px[i]=px[i-1]+ds*Math.cos(h);pz[i]=pz[i-1]+ds*Math.sin(h);}
            for(int i=n/2-1;i>=0;i--) {double h=headingAt((i+.5)*ds);px[i]=px[i+1]-ds*Math.cos(h);pz[i]=pz[i+1]-ds*Math.sin(h);}
            double side=reach()+SHELL+3;
            double lx=Double.POSITIVE_INFINITY,hx=Double.NEGATIVE_INFINITY,lz=Double.POSITIVE_INFINITY,hz=Double.NEGATIVE_INFINITY;
            for(int i=0;i<=n;i++) {lx=Math.min(lx,px[i]);hx=Math.max(hx,px[i]);lz=Math.min(lz,pz[i]);hz=Math.max(hz,pz[i]);}
            minX=(int)Math.floor(lx-side);maxX=(int)Math.ceil(hx+side);minZ=(int)Math.floor(lz-side);maxZ=(int)Math.ceil(hz+side);
            double lowest=Double.POSITIVE_INFINITY,highest=Double.NEGATIVE_INFINITY;
            for(int i=0;i<=n;i++) {
                double s=i*ds,f=floorOffset(s);
                lowest=Math.min(lowest,f);highest=Math.max(highest,f+heightAt(s));
            }
            minY=(int)Math.floor(floor+lowest-4-SHELL);maxY=(int)Math.ceil(floor+highest+5+SHELL);
        }
        /** The furthest the open chamber can reach from its spine, in blocks. */
        double reach() {
            double lobes=1,deepest=0;
            for(int k=0;k<3;k++) lobes+=widthAmp[k];
            for(double d:alcoveDepth) deepest=Math.max(deepest,d);
            return width*lobes+deepest+Math.abs(lean)*height+Math.max(Math.abs(endShiftA)*endA,Math.abs(endShiftB)*endB)+3;
        }
        private double headingAt(double s) {return heading+turn*(s/length-.5);}
        /** The floor's rise over its middle height along the spine: measured bedding grade and a slow undulation. */
        double floorOffset(double s) {return dip*(s-length/2)+floorAmp*Math.sin(floorFreq*s+floorPhase);}
        /** How far the end taper has closed the chamber at arc length s: 1 over the middle, falling to 0 at either end, each
         *  end over its own length and to its own shape, so neither end is a hemisphere. */
        double taper(double s) {
            double a=Noise.clamp(s/endA,0,1),b=Noise.clamp((length-s)/endB,0,1);
            return Math.pow(1-Math.pow(1-a,shapeA),1/shapeA)*Math.pow(1-Math.pow(1-b,shapeB),1/shapeB);
        }
        /** How far a closing end has drawn the chamber off its spine at arc length s, in blocks across it. */
        double shift(double s) {
            double a=1-Noise.clamp(s/endA,0,1),b=1-Noise.clamp((length-s)/endB,0,1);
            return endShiftA*endA*a*a+endShiftB*endB*b*b;
        }
        /** The half-width on one side (+1 the left of the spine, -1 the right) at arc length s: that wall's own lobes,
         *  closed at the ends. */
        public double widthAt(double s,int side) {
            double w=1;int base=side>0?0:3;
            for(int k=0;k<3;k++) w+=widthAmp[base+k]*Math.sin(widthFreq[base+k]*s+widthPhase[base+k]);
            return width*Math.max(.3,w)*taper(s);
        }
        /** The mean of the two walls' half-widths at arc length s. */
        public double widthAt(double s) {return (widthAt(s,1)+widthAt(s,-1))/2;}
        /** The roof's height over the floor at arc length s. */
        public double heightAt(double s) {return height*(1+heightAmp*Math.sin(heightFreq*s+heightPhase))*(.45+.55*taper(s));}
        /** The section's half-width as a share of widthAt, at h (0 floor, 1 roof): broad over the floor, arched over it. */
        double profile(double h) {
            if(h<waist) {double u=(waist-h)/waist;return .68+.32*Math.sqrt(Math.max(0,1-u*u));}
            double u=(h-waist)/(1-waist);return Math.pow(Math.max(0,1-u*u),.55);
        }
        /** How far the alcoves push one wall back at arc length s and height share h. */
        double alcove(double s,int side,double h) {
            double best=0;
            for(int k=0;k<alcoveS.length;k++) {
                if(alcoveSide[k]!=side) continue;
                double a=(s-alcoveS[k])/alcoveHalf[k],b=(h-alcoveH[k])/alcoveHH[k];
                best=Math.max(best,alcoveDepth[k]*Math.exp(-a*a-b*b)*taper(s));
            }
            return best;
        }
        /** {arc length, signed distance across the spine, distance past its nearer end} of a column. */
        public double[] frame(double bx,double bz) {
            int n=px.length-1;double best=Double.POSITIVE_INFINITY,s=0,t=0,past=0;double ds=length/n;
            for(int i=0;i<n;i++) {
                double ax=px[i],az=pz[i],ex=px[i+1]-ax,ez=pz[i+1]-az,len2=ex*ex+ez*ez;
                double raw=((bx-ax)*ex+(bz-az)*ez)/len2,u=Noise.clamp(raw,0,1);
                double qx=ax+u*ex-bx,qz=az+u*ez-bz,d=qx*qx+qz*qz;
                if(d<best) {
                    best=d;s=(i+u)*ds;t=(ex*(bz-az)-ez*(bx-ax))/Math.sqrt(len2);
                    past=i==0&&raw<0?-raw*Math.sqrt(len2):i==n-1&&raw>1?(raw-1)*Math.sqrt(len2):0;
                }
            }
            return new double[]{s,t,past};
        }
        /** The spine's point at arc length s, in blocks. */
        public double[] spine(double s) {
            int n=px.length-1;double f=Noise.clamp(s/length,0,1)*n;int i=Math.min(n-1,(int)Math.floor(f));double u=f-i;
            return new double[]{Noise.lerp(px[i],px[i+1],u),Noise.lerp(pz[i],pz[i+1],u)};
        }
        /** The floor's middle height at arc length s, before breakdown and the rise toward the walls. */
        public double floorAt(double s) {return floor+floorOffset(s);}
        /** The spine's unit tangent at arc length s. */
        public double[] tangent(double s) {double h=headingAt(s);return new double[]{Math.cos(h),Math.sin(h)};}
        /** Whether a block is the chamber's open space before any crystal grows in it. */
        boolean open(int bx,int y,int bz,double[] frame) {
            if(frame[2]>0) return false;
            double s=frame[0],t=frame[1]-shift(s),mean=widthAt(s);
            if(mean<.6) return false;
            double f=floor+floorOffset(s)+1.1*Noise.value(seed^0x31L,bx/6.5,0,bz/6.5)+.5*Noise.value(seed^0x32L,bx/2.6,0,bz/2.6)
                    +1.6*Math.pow(Math.min(1,Math.abs(t)/Math.max(1,mean)),2);
            double c=floor+floorOffset(s)+heightAt(s)-1.3*Noise.value(seed^0x33L,bx/7.5,0,bz/7.5);
            if(c-f<2.5) return false;
            double h=(y+.5-f)/(c-f);
            if(h<0||h>1) return false;
            double across=t-lean*(y+.5-f);
            int side=across>=0?1:-1;
            double rough=.9*Noise.value(seed^0x34L,bx/5.5,y/4.0,bz/5.5)+.45*Noise.value(seed^0x35L,bx/2.3,y/2.0,bz/2.3);
            return Math.abs(across)+rough<widthAt(s,side)*profile(h)+alcove(s,side,h);
        }
        public boolean contains(int bx,int y,int bz) {return bx>=minX&&bx<=maxX&&y>=minY&&y<=maxY&&bz>=minZ&&bz<=maxZ;}
        /** Legacy procedural bed metadata derived from the regional surface-evaporite share. This is not exact subsurface
         *  lithology and is retained for old reports only; block placement, support and chemistry must use
         *  {@link Lithology.Profile#at(double)}. */
        public boolean gypsum(int bx,int y,int bz) {
            double warp=2.2*Noise.value(seed^0x3AL,bx/31.,0,bz/31.)+.8*Noise.value(seed^0x3BL,bx/9.,0,bz/9.);
            long layer=(long)Math.floor((y+warp)/3.4);
            double roll=(Noise.mix(seed^0x3CL^layer*0x9E3779B97F4A7C15L)>>>11)*0x1.0p-53;
            return roll<Noise.clamp(.4+.8*(gypsum-GYPSUM_BAR),.4,.9);
        }
        /** What the generator lays at a block; {@link Block#KEEP} outside the chamber's box. */
        public Block code(int bx,int y,int bz) {
            if(!contains(bx,y,bz)) return Block.KEEP;
            return CODES[volume().codes[volume().index(bx,y,bz)]];
        }
        /** The chamber's crystals, in the order they were grown. */
        public List<Crystal> crystals() {return volume().crystals;}
        /** Immutable accessibility trace measured in the bare chamber before crystal growth. It is diagnostic only and
         *  may be empty or occupied by the final mineral morphology. */
        public List<RouteStep> route() {return volume().route;}
        /** Whether this block was a feet position on the bare-chamber diagnostic trace. */
        public boolean onRoute(int bx,int y,int bz) {return contains(bx,y,bz)&&volume().routeFeet.get(volume().index(bx,y,bz));}
        /** Blocks of open air, of crystal and of clusters in the built chamber. */
        public long air() {return volume().air;}
        public long crystalBlocks() {return volume().crystalBlocks;}
        public long clusterBlocks() {return volume().clusters;}
        Volume volume() {
            Volume v=volume;
            if(v==null) synchronized(this) {
                v=volume;
                if(v==null) volume=v=new Volume(this);
            }
            return v;
        }
    }

    /** A chamber resolved to one code per block, with the crystals grown in it. */
    static final class Volume {
        final int nx,ny,nz,minX,minY,minZ;
        final byte[] codes;
        final List<Crystal> crystals;
        final List<RouteStep> route;
        final BitSet routeFeet;
        final long air,crystalBlocks,clusters;
        int index(int bx,int y,int bz) {return ((y-minY)*nz+(bz-minZ))*nx+(bx-minX);}
        Volume(Chamber c) {
            minX=c.minX;minY=c.minY;minZ=c.minZ;nx=c.maxX-c.minX+1;ny=c.maxY-c.minY+1;nz=c.maxZ-c.minZ+1;
            codes=new byte[nx*ny*nz];
            // 1. The open chamber.
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                int bx=minX+x,bz=minZ+z;
                double[] frame=c.frame(bx+.5,bz+.5);
                if(frame[2]>0||Math.abs(frame[1])>c.reach()+1) continue;
                for(int y=0;y<ny;y++) if(c.open(bx,minY+y,bz,frame)) codes[(y*nz+z)*nx+x]=(byte)Block.AIR.ordinal();
            }
            // 2. The shell: every block within SHELL of the air, on all 26 sides.
            byte airCode=(byte)Block.AIR.ordinal(),shell=(byte)Block.SHELL.ordinal();
            long open=0;
            for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                int i=(y*nz+z)*nx+x;
                if(codes[i]!=airCode) continue;
                open++;
                for(int dy=-SHELL;dy<=SHELL;dy++) for(int dz=-SHELL;dz<=SHELL;dz++) for(int dx=-SHELL;dx<=SHELL;dx++) {
                    int ax=x+dx,ay=y+dy,az=z+dz;
                    if(ax<0||ay<0||az<0||ax>=nx||ay>=ny||az>=nz) continue;
                    int j=(ay*nz+az)*nx+ax;
                    if(codes[j]==0) codes[j]=shell;
                }
            }
            // 3. Record the former supported two-high route as an accessibility diagnostic only. A crystal cave is a
            // mineral formation, not a guaranteed player corridor, so this trace never vetoes a natural solid mask.
            route=List.copyOf(route(c));routeFeet=new BitSet(codes.length);
            for(int k=0;k<route.size();k++) {
                var q=route.get(k);routeFeet.set(index(q.x(),q.y(),q.z()));
            }
            // 4. Surface sites: open blocks against rock, with the normal out of the rock.
            record Site(int x,int y,int z,double nx,double ny,double nz,int surface) {}
            var floors=new ArrayList<Site>();var walls=new ArrayList<Site>();var ceilings=new ArrayList<Site>();
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                int i=(y*nz+z)*nx+x;
                if(codes[i]!=airCode) continue;
                if(codes[i-1]==airCode&&codes[i+1]==airCode&&codes[i-nx]==airCode&&codes[i+nx]==airCode&&codes[i-nx*nz]==airCode&&codes[i+nx*nz]==airCode) continue;
                double sx=0,sy=0,sz=0;
                for(int dy=-1;dy<=1;dy++) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    if((dx|dy|dz)==0) continue;
                    if(codes[((y+dy)*nz+z+dz)*nx+x+dx]==airCode) continue;
                    double l=Math.sqrt(dx*dx+dy*dy+dz*dz);sx-=dx/l;sy-=dy/l;sz-=dz/l;
                }
                double l=Math.sqrt(sx*sx+sy*sy+sz*sz);
                if(l<1e-6) continue;
                sx/=l;sy/=l;sz/=l;
                if(sy>.6) floors.add(new Site(x,y,z,sx,sy,sz,0));
                else if(sy<-.6) ceilings.add(new Site(x,y,z,sx,sy,sz,2));
                else walls.add(new Site(x,y,z,sx,sy,sz,1));
            }
            Random rng=new Random(c.seed^0xC4757A1L);
            var grown=new ArrayList<Crystal>();
            long placed=0;
            int surface=floors.size()+walls.size()+ceilings.size();
            // 5a. Giant beams, from the floor and the lower walls, across the chamber.
            if(surface>0) {
                int giants=(int)Noise.clamp(Math.round(open/2200.0*(.7+.6*rng.nextDouble())),2,8);
                for(int g=0,tries=0;g<giants&&tries<giants*12;tries++) {
                    boolean fromFloor=walls.isEmpty()||!floors.isEmpty()&&rng.nextDouble()<.62;
                    var list=fromFloor?floors:walls;
                    if(list.isEmpty()) break;
                    var site=list.get(rng.nextInt(list.size()));
                    double bx=minX+site.x+.5,by=minY+site.y+.5,bz=minZ+site.z+.5;
                    double[] frame=c.frame(bx,bz);
                    if(!fromFloor&&by-(c.floor+c.floorOffset(frame[0]))>c.heightAt(frame[0])*.5) continue;
                    double[] tan=c.tangent(frame[0]);
                    double azimuth;
                    if(rng.nextDouble()<.3) azimuth=Math.atan2(tan[1],tan[0])+(rng.nextBoolean()?0:Math.PI)+(rng.nextDouble()-.5)*1.2;
                    else {
                        // Across, toward the far side of the spine from the root.
                        double across=Math.atan2(tan[1],tan[0])+(frame[1]>0?-Math.PI/2:Math.PI/2);
                        azimuth=across+(rng.nextDouble()-.5)*1.9;
                    }
                    double elevation=fromFloor?Math.toRadians(8+40*rng.nextDouble()):Math.toRadians(-8+40*rng.nextDouble());
                    double dx=Math.cos(azimuth)*Math.cos(elevation),dy=Math.sin(elevation),dz=Math.sin(azimuth)*Math.cos(elevation);
                    double[] d=snap(dx,dy,dz,false);
                    if(d[0]*site.nx+d[1]*site.ny+d[2]*site.nz<.05) continue;
                    double reach=march(bx,by,bz,d[0],d[1],d[2],60);
                    if(reach<11) continue;
                    double want=14+18*Math.pow(rng.nextDouble(),1.5);
                    double len=Math.min(want,reach+1.5)+1;
                    double wide=Noise.clamp(.7+.035*len*(.7+.6*rng.nextDouble()),.95,1.6);
                    int[] into=axisInto(site.nx,site.ny,site.nz);
                    var crystal=new Crystal(Size.GIANT,bx+into[0],by+into[1],bz+into[2],d[0],d[1],d[2],len,wide,wide*(.6+.25*rng.nextDouble()),site.surface);
                    long laid=draw(crystal);if(laid==0)continue;placed+=laid;grown.add(crystal);g++;
                }
                // 5b. Blades from every surface, each pointing out of its surface within a wide cone.
                int large=surface/55,small=surface/60;
                for(int k=0;k<large+small;k++) {
                    boolean big=k<large;
                    double pick=rng.nextDouble();
                    var list=pick<.42?floors:pick<.82?walls:ceilings;
                    if(list.isEmpty()) list=walls.isEmpty()?floors:walls;
                    if(list.isEmpty()) break;
                    var site=list.get(rng.nextInt(list.size()));
                    if(codes[(site.y*nz+site.z)*nx+site.x]!=airCode) continue;
                    double bx=minX+site.x+.5,by=minY+site.y+.5,bz=minZ+site.z+.5;
                    double[] d=null;
                    for(int t=0;t<6&&d==null;t++) {
                        double gx=rng.nextGaussian(),gy=rng.nextGaussian(),gz=rng.nextGaussian(),gl=Math.sqrt(gx*gx+gy*gy+gz*gz);
                        double spread=big?.85:1.05;
                        double ex=site.nx+spread*gx/gl,ey=site.ny+spread*gy/gl,ez=site.nz+spread*gz/gl,el=Math.sqrt(ex*ex+ey*ey+ez*ez);
                        if(el<1e-6) continue;
                        ex/=el;ey/=el;ez/=el;
                        double[] snapped=snap(ex,ey,ez,true);
                        if(snapped[0]*site.nx+snapped[1]*site.ny+snapped[2]*site.nz>.2) d=snapped;
                    }
                    if(d==null) continue;
                    double reach=march(bx,by,bz,d[0],d[1],d[2],16);
                    double want=big?6+9*Math.pow(rng.nextDouble(),1.6):3+3.5*rng.nextDouble();
                    double len=Math.min(want,reach+.8)+1;
                    if(len<3.5) continue;
                    double wide=big&&rng.nextDouble()<.45?.8+.3*rng.nextDouble():.5;
                    int[] into=axisInto(site.nx,site.ny,site.nz);
                    var crystal=new Crystal(big?Size.LARGE:Size.SMALL,bx+into[0],by+into[1],bz+into[2],d[0],d[1],d[2],len,wide,wide*(.6+.3*rng.nextDouble()),site.surface);
                    long laid=draw(crystal);if(laid==0)continue;placed+=laid;grown.add(crystal);
                }
                // 6. Clusters on the bare surface left between them, on rock laid to hold each.
                long cl=0;
                for(var list:List.of(floors,walls,ceilings)) for(var site:list) {
                    int i=(site.y*nz+site.z)*nx+site.x;
                    if(codes[i]!=airCode||rng.nextDouble()>.05) continue;
                    // The facing is the axis the normal leans along most, and the block it hangs from must be the chamber's rock.
                    double ax=Math.abs(site.nx),ay=Math.abs(site.ny),az=Math.abs(site.nz);
                    int ox,oy,oz;Block code;
                    if(ay>=ax&&ay>=az) {ox=0;oy=site.ny>0?-1:1;oz=0;code=site.ny>0?Block.CLUSTER_UP:Block.CLUSTER_DOWN;}
                    else if(ax>=az) {ox=site.nx>0?-1:1;oy=0;oz=0;code=site.nx>0?Block.CLUSTER_EAST:Block.CLUSTER_WEST;}
                    else {ox=0;oy=0;oz=site.nz>0?-1:1;code=site.nz>0?Block.CLUSTER_SOUTH:Block.CLUSTER_NORTH;}
                    int j=((site.y+oy)*nz+site.z+oz)*nx+site.x+ox;
                    if(codes[j]!=shell&&codes[j]!=(byte)Block.ROCK.ordinal()) continue;
                    codes[j]=(byte)Block.ROCK.ordinal();codes[i]=(byte)code.ordinal();cl++;
                }
                clusters=cl;
            } else clusters=0;
            long airLeft=0,crystalLeft=0;
            for(byte b:codes) {if(b==airCode) airLeft++;else if(CODES[b].crystal()) crystalLeft++;}
            air=airLeft;crystalBlocks=crystalLeft;crystals=List.copyOf(grown);
        }
        /** A deterministic route through the bare chamber. Its endpoints lie in the first and last fifth of the spine. */
        private List<RouteStep> route(Chamber c) {
            byte air=(byte)Block.AIR.ordinal(),shell=(byte)Block.SHELL.ordinal();int layer=nx*nz;
            var walkable=new BitSet(codes.length);var goals=new BitSet(codes.length);var starts=new ArrayList<Integer>();
            for(int y=1;y<ny-1;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                int i=(y*nz+z)*nx+x;if(codes[i]!=air||codes[i+layer]!=air||codes[i-layer]!=shell)continue;
                walkable.set(i);double s=c.frame(minX+x+.5,minZ+z+.5)[0];
                if(s<=c.length*.2)starts.add(i);if(s>=c.length*.8)goals.set(i);
            }
            if(starts.isEmpty()||goals.isEmpty())return List.of();
            int[] previous=new int[codes.length],queue=new int[walkable.cardinality()];Arrays.fill(previous,-2);int head=0,tail=0;
            for(int i:starts)if(previous[i]==-2){previous[i]=-1;queue[tail++]=i;}
            int found=-1;int[] dx={1,-1,0,0},dz={0,0,1,-1};
            while(head<tail&&found<0) {
                int at=queue[head++];if(goals.get(at)){found=at;break;}int y=at/layer,rem=at-y*layer,z=rem/nx,x=rem-z*nx;
                for(int d=0;d<4;d++)for(int dy=-1;dy<=1;dy++) {
                    int ax=x+dx[d],ay=y+dy,az=z+dz[d];if(ax<0||ay<1||az<0||ax>=nx||ay>=ny-1||az>=nz)continue;
                    int next=(ay*nz+az)*nx+ax;if(!walkable.get(next)||previous[next]!=-2)continue;
                    if(dy!=0) {int lx=dy>0?x:ax,ly=Math.min(y,ay),lz=dy>0?z:az;if(ly+2>=ny||codes[((ly+2)*nz+lz)*nx+lx]!=air)continue;}
                    previous[next]=at;queue[tail++]=next;
                }
            }
            if(found<0)return List.of();var out=new ArrayList<RouteStep>();
            for(int at=found;at>=0;at=previous[at]) {int y=at/layer,rem=at-y*layer,z=rem/nx,x=rem-z*nx;out.add(new RouteStep(minX+x,minY+y,minZ+z));}
            Collections.reverse(out);return out;
        }
        /** The block offset one step into the rock behind a surface, along the axis its normal leans along most: a crystal is
         *  rooted there, on a block centre, so its line of blocks steps regularly from the first block on. */
        private static int[] axisInto(double nx,double ny,double nz) {
            double ax=Math.abs(nx),ay=Math.abs(ny),az=Math.abs(nz);
            if(ay>=ax&&ay>=az) return new int[]{0,ny>0?-1:1,0};
            if(ax>=az) return new int[]{nx>0?-1:1,0,0};
            return new int[]{0,0,nz>0?-1:1};
        }
        /** How far a ray from a block's centre runs through the open chamber before it meets rock, up to max. */
        private double march(double bx,double by,double bz,double dx,double dy,double dz,double max) {
            for(double t=.5;t<=max;t+=.5) {
                int x=(int)Math.floor(bx+dx*t)-minX,y=(int)Math.floor(by+dy*t)-minY,z=(int)Math.floor(bz+dz*t)-minZ;
                if(x<0||y<0||z<0||x>=nx||y>=ny||z>=nz) return t;
                byte b=codes[(y*nz+z)*nx+x];
                if(b!=Block.AIR.ordinal()&&!CODES[b].crystal()&&t>1.5) return t;
            }
            return max;
        }
        /** Rasterises and commits one crystal mask inside the chamber and its authored support shell. */
        private long draw(Crystal c) {
            Block axis=Math.abs(c.dy())>=Math.abs(c.dx())&&Math.abs(c.dy())>=Math.abs(c.dz())?Block.SELENITE_Y:Math.abs(c.dx())>=Math.abs(c.dz())?Block.SELENITE_X:Block.SELENITE_Z;
            var mask=new CrystalMask();
            if(c.thin()) {
                // A clean line: one block per step along the axis the crystal runs most along.
                double major=Math.max(Math.abs(c.dx()),Math.max(Math.abs(c.dy()),Math.abs(c.dz())));
                int steps=(int)Math.ceil(c.length()*major);
                for(int k=0;k<=steps;k++) {
                    double t=k/major;
                    if(t>c.length()) break;
                    mask.add((int)Math.floor(c.x()+c.dx()*t),(int)Math.floor(c.y()+c.dy()*t),(int)Math.floor(c.z()+c.dz()*t));
                }
            } else {
                // The section's axes: the wide face across the crystal and level where it can be, the narrow one square to both.
                double ux=-c.dz(),uy=0,uz=c.dx(),ul=Math.hypot(ux,uz);
                if(ul<.2) {ux=1;uy=0;uz=0;ul=1;}
                ux/=ul;uz/=ul;
                double vx=c.dy()*uz-c.dz()*uy,vy=c.dz()*ux-c.dx()*uz,vz=c.dx()*uy-c.dy()*ux;
                double tipLength=Math.max(1.2,c.wide()*1.7),r=c.wide()+1;
                double ex=c.x()+c.dx()*c.length(),ey=c.y()+c.dy()*c.length(),ez=c.z()+c.dz()*c.length();
                for(int y=(int)Math.floor(Math.min(c.y(),ey)-r);y<=Math.ceil(Math.max(c.y(),ey)+r);y++)
                    for(int z=(int)Math.floor(Math.min(c.z(),ez)-r);z<=Math.ceil(Math.max(c.z(),ez)+r);z++)
                        for(int x=(int)Math.floor(Math.min(c.x(),ex)-r);x<=Math.ceil(Math.max(c.x(),ex)+r);x++) {
                            double qx=x+.5-c.x(),qy=y+.5-c.y(),qz=z+.5-c.z();
                            double a=qx*c.dx()+qy*c.dy()+qz*c.dz();
                            if(a<-.3||a>c.length()) continue;
                            double k=Noise.clamp((c.length()-a)/tipLength,0,1);
                            double u=Math.abs(qx*ux+qy*uy+qz*uz),v=Math.abs(qx*vx+qy*vy+qz*vz);
                            // A chisel end: the wide face closes to an edge, the narrow one keeps most of its thickness.
                            if(u<=c.wide()*k+.12&&v<=c.narrow()*Math.max(k,.45)+.12)mask.add(x,y,z);
                        }
            }
            if(mask.cells.isEmpty())return 0;
            byte code=(byte)axis.ordinal();for(int i=mask.cells.nextSetBit(0);i>=0;i=mask.cells.nextSetBit(i+1))codes[i]=code;
            return mask.cells.cardinality();
        }
        private final class CrystalMask {
            final BitSet cells=new BitSet(codes.length);
            void add(int bx,int y,int bz) {
                int x=bx-minX,yy=y-minY,z=bz-minZ;if(x<0||yy<0||z<0||x>=nx||yy>=ny||z>=nz)return;
                int i=(yy*nz+z)*nx+x;byte b=codes[i];if(b!=Block.AIR.ordinal()&&b!=Block.SHELL.ordinal())return;
                cells.set(i);
            }
        }
    }

    /** The directions a crystal may grow along: every direction of a small integer step, components -2 to 2. A straight
     *  prism rasterised along one of them steps the same way block after block, so a beam of blocks reads as a straight
     *  beam; along an arbitrary angle its steps drift and it reads as a staircase of noise. There are 98 of them, at most
     *  about twenty degrees apart, so crystals still radiate at every angle. */
    private static final double[][] DIRECTIONS;
    static {
        var list=new ArrayList<double[]>();
        for(int x=-2;x<=2;x++) for(int y=-2;y<=2;y++) for(int z=-2;z<=2;z++) {
            if(x==0&&y==0&&z==0) continue;
            int g=gcd(gcd(Math.abs(x),Math.abs(y)),Math.abs(z));
            if(g!=1) continue;
            double l=Math.sqrt(x*x+y*y+z*z);
            list.add(new double[]{x/l,y/l,z/l});
        }
        DIRECTIONS=list.toArray(new double[0][]);
    }
    private static int gcd(int a,int b) {return b==0?a:gcd(b,a%b);}
    /** The crystal direction nearest a unit vector; with {@code axes} false, never one of the six block axes, which a giant
     *  beam of square section along would read as a hewn pillar or slab rather than a crystal. */
    static double[] snap(double dx,double dy,double dz,boolean axes) {
        double best=-2;double[] out=DIRECTIONS[0];
        for(var d:DIRECTIONS) {
            if(!axes&&(Math.abs(d[0])==1||Math.abs(d[1])==1||Math.abs(d[2])==1)) continue;
            double dot=d[0]*dx+d[1]*dy+d[2]*dz;if(dot>best) {best=dot;out=d;}
        }
        return out;
    }

    private final PlanetModel model;
    private final List<Chamber> chambers;
    private final Map<Long,int[]> bins;
    private final String census;

    public static CrystalCaves of(PlanetModel model) {return model.crystalCaves();}

    CrystalCaves(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;int sea=config.seaLevel();
        var structure=Structure.of(model);
        // 1. Gypsum-bearing land cells over geothermal heat in a venting district.
        int evaporite=0,gypsumCells=0,hot=0;
        var heatCache=new HashMap<Integer,double[]>();
        var qualifying=new HashMap<Integer,double[]>();// cell -> {heat, district, gypsum, source}
        double[] kernel=new double[(2*GYPSUM_REACH+1)*(2*GYPSUM_REACH+1)];double kernelSum=0;
        for(int dz=-GYPSUM_REACH,k=0;dz<=GYPSUM_REACH;dz++) for(int dx=-GYPSUM_REACH;dx<=GYPSUM_REACH;dx++,k++) {kernel[k]=Math.exp(-(dx*dx+dz*dz)/4.5);kernelSum+=kernel[k];}
        int evaporiteOrdinal=Sediment.EVAPORITE.ordinal();
        for(int i=0;i<grid.count;i++) {
            if(model.sediment(i)==evaporiteOrdinal) evaporite++;
            if(model.height(i)<=sea+1) continue;
            double share=0;
            for(int dz=-GYPSUM_REACH,k=0;dz<=GYPSUM_REACH;dz++) for(int dx=-GYPSUM_REACH;dx<=GYPSUM_REACH;dx++,k++)
                if(model.sediment(grid.neighbor(i,dx,dz))==evaporiteOrdinal) share+=kernel[k];
            share/=kernelSum;
            if(share<GYPSUM_BAR) continue;
            gypsumCells++;
            double[] h=SulfurFlats.heat(model,i,heatCache);
            if(h[0]<HEAT_BAR) continue;
            hot++;
            double district=model.fumaroles.district(grid.face(i),grid.u(i),grid.v(i));
            if(district<DISTRICT_BAR) continue;
            qualifying.put(i,new double[]{h[0],district,share,h[1]});
        }
        // 2. Districts: the qualifying cells joined through their eight neighbours, in cell order.
        var districts=new ArrayList<List<Integer>>();var seen=new BitSet(grid.count);
        var order=new ArrayList<>(qualifying.keySet());order.sort(null);
        for(int start:order) {
            if(seen.get(start)) continue;
            var members=new ArrayList<Integer>();var stack=new ArrayList<Integer>();stack.add(start);seen.set(start);
            while(!stack.isEmpty()) {
                int cell=stack.removeLast();members.add(cell);
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(cell,dx,dz);
                    if(!seen.get(to)&&qualifying.containsKey(to)) {seen.set(to);stack.add(to);}
                }
            }
            districts.add(members);
        }
        // 3. Chambers per district at its hottest, most gypsum-bearing cells.
        var found=new ArrayList<Chamber>();
        int[] refused=new int[7];// 0 face edge, 1 sea, 2 cave river, 3 depth, 4 spacing, 5 empty district, 6 no measured structure
        for(var members:districts) {
            members.sort((a,b)->{
                double[] va=qualifying.get(a),vb=qualifying.get(b);
                double sa=va[0]*(va[1]+.5)*va[2],sb=vb[0]*(vb[1]+.5)*vb[2];
                return sa!=sb?Double.compare(sb,sa):Integer.compare(a,b);
            });
            int allowed=Math.min(PER_DISTRICT,1+members.size()/CELLS_PER_EXTRA),placed=0;
            for(int m=0;m<Math.min(CELLS_TRIED,members.size())&&placed<allowed;m++) {
                int cell=members.get(m);double[] v=qualifying.get(cell);
                long seed=Noise.mix(model.seed^SALT^cell*0x9E3779B97F4A7C15L);
                double gx=grid.x(cell)+Noise.unit(seed^1)-.5,gz=grid.z(cell)+Noise.unit(seed^2)-.5;
                double[] centre=grid.block(grid.face(cell),gx,gz);
                double cx=Math.floor(centre[0])+.5,cz=Math.floor(centre[1])+.5;
                // A bounded refit couples the guide to the chamber's actual depth. The first sample only proposes a
                // footprint; its lowest real ground fixes a centre depth, which is sampled again before final geometry.
                double attitudeY=model.height(cell)-ROOF_MIN-10;
                var fabric=structure.at(cx,attitudeY,cz);if(!usable(fabric)){refused[6]++;continue;}
                double heading=heading(grid,cell,gx,gz,centre,fabric);
                var trial=new Chamber(found.size(),cell,grid.face(cell),cx,cz,heading,fabric,attitudeY,0,0,
                        v[0],v[1],v[2],SulfurFlats.Source.values()[(int)v[3]],seed);
                int reason=validate(trial,found);
                if(reason>=0) {refused[reason]++;continue;}
                double ground=lowestGround(trial),extra=Math.floor(DEPTH_EXTRA*Noise.unit(seed^4));
                double[] vertical=vertical(trial);attitudeY=Math.floor(ground)-ROOF_MIN-extra-2-(vertical[1]-vertical[2]);
                fabric=structure.at(cx,attitudeY,cz);if(!usable(fabric)){refused[6]++;continue;}
                heading=heading(grid,cell,gx,gz,centre,fabric);
                var fitted=new Chamber(found.size(),cell,grid.face(cell),cx,cz,heading,fabric,attitudeY,0,ground,
                        v[0],v[1],v[2],SulfurFlats.Source.values()[(int)v[3]],seed);
                reason=validate(fitted,found);if(reason>=0){refused[reason]++;continue;}
                ground=lowestGround(fitted);vertical=vertical(fitted);
                attitudeY=Math.floor(ground)-ROOF_MIN-extra-2-(vertical[1]-vertical[2]);
                fabric=structure.at(cx,attitudeY,cz);if(!usable(fabric)){refused[6]++;continue;}
                heading=heading(grid,cell,gx,gz,centre,fabric);
                var shape=new Chamber(found.size(),cell,grid.face(cell),cx,cz,heading,fabric,attitudeY,0,ground,
                        v[0],v[1],v[2],SulfurFlats.Source.values()[(int)v[3]],seed);
                ground=lowestGround(shape);vertical=vertical(shape);double floor=attitudeY-vertical[2];
                if(floor+vertical[0]-3<MIN_FLOOR_Y||ground-(floor+vertical[1])<ROOF_MIN){refused[3]++;continue;}
                var chamber=new Chamber(found.size(),cell,grid.face(cell),cx,cz,heading,fabric,attitudeY,floor,ground,
                        v[0],v[1],v[2],SulfurFlats.Source.values()[(int)v[3]],seed);
                reason=validate(chamber,found);if(reason>=0){refused[reason]++;continue;}
                found.add(chamber);
                placed++;
            }
            if(placed==0) refused[5]++;
        }
        chambers=List.copyOf(found);
        var building=new HashMap<Long,List<Integer>>();
        for(var c:chambers)
            for(int bz=Math.floorDiv(c.minZ,BIN);bz<=Math.floorDiv(c.maxZ,BIN);bz++)
                for(int bx=Math.floorDiv(c.minX,BIN);bx<=Math.floorDiv(c.maxX,BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(c.id);
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        var sources=new int[SulfurFlats.Source.values().length];
        for(var c:chambers) sources[c.source.ordinal()]++;
        census=String.format(Locale.ROOT,"%d crystal chambers in %d districts: %d evaporite cells, %d gypsum-bearing land cells, %d of those over geothermal heat, %d venting; "
                        +"heated by magmatic ground %d, rift %d, transform %d, plume %d; sites refused: %d at a face edge, %d over the sea, %d on a cave river, "
                        +"%d with no room for depth, %d too near another chamber, %d without a measured fault or valid bed attitude; %d districts with none",
                chambers.size(),districts.size(),evaporite,gypsumCells,hot,qualifying.size(),sources[0],sources[1],sources[2],sources[3],
                refused[0],refused[1],refused[2],refused[3],refused[4],refused[6],refused[5]);
    }

    private static boolean usable(Structure.Sample sample){return sample.faulted()||sample.bedValid();}
    private static double heading(PlanetGrid grid,int cell,double gx,double gz,double[] centre,Structure.Sample fabric) {
        double guideX=fabric.faulted()?fabric.faultX():fabric.jointPrimaryX();
        double guideZ=fabric.faulted()?fabric.faultZ():fabric.jointPrimaryZ();
        double[] ahead=grid.block(grid.face(cell),gx+guideX*.1,gz+guideZ*.1);
        return Math.atan2(ahead[1]-centre[1],ahead[0]-centre[0]);
    }
    /** lowest floor offset, highest roof offset, and centre-height offset, all relative to Chamber.floor. */
    private static double[] vertical(Chamber chamber) {
        double lowest=Double.POSITIVE_INFINITY,highest=Double.NEGATIVE_INFINITY;
        for(int k=0;k<=64;k++){double s=chamber.length*k/64,f=chamber.floorOffset(s);lowest=Math.min(lowest,f);highest=Math.max(highest,f+chamber.heightAt(s));}
        double middle=chamber.length*.5,centre=chamber.floorOffset(middle)+chamber.heightAt(middle)*.5;
        return new double[]{lowest,highest,centre};
    }

    /** Why a chamber's footprint cannot hold it (an index into the census's refusals), or -1 where it can. */
    private int validate(Chamber c,List<Chamber> found) {
        var grid=model.grid;int sea=model.config.seaLevel();
        var p=grid.facePoint(c.x,c.z);
        double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
        double reach=Math.max(Math.max(c.maxX-c.x,c.x-c.minX),Math.max(c.maxZ-c.z,c.z-c.minZ));
        double margin=reach/model.config.cellWidth()+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        for(var o:found) if(o.face==c.face&&Math.hypot(o.x-c.x,o.z-c.z)<SPACING) return 4;
        var caves=model.caveRivers();
        for(int z=c.minZ;z<=c.maxZ;z+=6) for(int x=c.minX;x<=c.maxX;x+=6) {
            if(grid.facePoint(x,z).face()!=c.face) return 0;
            var s=model.column(x,z);
            if(s.height()<=sea) return 1;
            var river=caves.column(x,z);
            if(river!=null&&river.carves()) return 2;
        }
        return -1;
    }
    /** The lowest ground over a chamber's box, on a four-block lattice and its corners. */
    private double lowestGround(Chamber c) {
        double least=Double.POSITIVE_INFINITY;
        for(int z=c.minZ;z<=c.maxZ+3;z+=4) for(int x=c.minX;x<=c.maxX+3;x+=4)
            least=Math.min(least,model.column(Math.min(x,c.maxX),Math.min(z,c.maxZ)).height());
        return least;
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Chamber> chambers() {return chambers;}
    public String census() {return census;}

    /** Whether any chamber's box reaches a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(chambers.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {var c=chambers.get(id);if(c.maxX>=minX&&c.minX<=minX+15&&c.maxZ>=minZ&&c.minZ<=minZ+15) return true;}
            }
        return false;
    }
    /** The chambers whose boxes reach a chunk whose north-west block is (minX, minZ). */
    public List<Chamber> in(int minX,int minZ) {
        if(chambers.isEmpty()) return List.of();
        List<Chamber> out=null;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    var c=chambers.get(id);
                    if(c.maxX<minX||c.minX>minX+15||c.maxZ<minZ||c.minZ>minZ+15) continue;
                    if(out==null) out=new ArrayList<>(1);
                    if(!out.contains(c)) out.add(c);
                }
            }
        return out==null?List.of():out;
    }
    /** What the generator lays at a block, over every chamber: the first chamber whose code is not KEEP. */
    public Block code(int bx,int y,int bz) {
        if(chambers.isEmpty()) return Block.KEEP;
        int[] ids=bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
        if(ids==null) return Block.KEEP;
        for(int id:ids) {
            var c=chambers.get(id);
            if(!c.contains(bx,y,bz)) continue;
            var code=c.code(bx,y,bz);
            if(code!=Block.KEEP) return code;
        }
        return Block.KEEP;
    }
    /** The biome claim at a block (a quart's centre): inside a chamber, its air, crystals and clusters. Never within
     *  {@link #ROOF_MIN} of the ground, which the siting already guarantees, so the claim cannot reach the surface. */
    public boolean claims(int bx,int y,int bz) {
        if(chambers.isEmpty()) return false;
        int[] ids=bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
        if(ids==null) return false;
        for(int id:ids) {
            var c=chambers.get(id);
            if(c.contains(bx,y,bz)&&y<=c.ground-ROOF_MIN&&c.code(bx,y,bz).interior()) return true;
        }
        return false;
    }
}
