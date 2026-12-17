package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R211. Lava tubes: Kazumura and Thurston on Kilauea's flanks, Surtshellir under Iceland's Hallmundarhraun. The long
 *  tunnels left inside a pahoehoe flow where its surface crusted over and roofed the stream of lava running beneath, and
 *  the lava then drained out downhill and left the conduit empty.
 *
 *  THE CAUSE (R440). Fluid basaltic lava erupting now or lately, from a VOLCANO that makes it ({@link Volcanoes}):
 *  <ul>
 *  <li>A SHIELD over a hotspot, young enough to be erupting ({@link #SHIELD_YOUTH}: the edifice over the plume and the one
 *      just downstream of it, Kilauea's and Mauna Loa's). Tubes are what builds a shield: its flows roof over on its gentle
 *      flank and drain, so a vent is on the upper flank, where the flows leave the summit.</li>
 *  <li>A RIFT'S LAVA FIELD, young ({@link #FIELD_YOUTH}): the pahoehoe plains of Iceland's and Afar's fissures, vented at
 *      the field's cones.</li>
 *  </ul>
 *  Both are basalt, and their ground is the lava pile their edifice stands in; the ash-and-andesite stratovolcanoes and
 *  calderas are left out, because andesite lava is too stiff to roof over and drain, and they make R220's obsidian flows
 *  instead. A shield holds up to {@link #PER_SHIELD} vents, a field one, each refined to the local high ground of the
 *  finished flank and {@link #SPACING} blocks from any other.
 *
 *  THE ROUTE. Every tube follows the flow that made it: {@link LavaFlow}'s course down the model's own ground from the
 *  vent, heavy and slow to turn, pulled toward the fall line and wandering on low gradients, the same idea of flow direction
 *  R220's obsidian flows are to read. A course stops where the lava would have met water (the sea, a lake, a river's
 *  channel, a cave river), where it ponds on flat ground, at a face edge, or at its drawn length. From one vent a network
 *  grows as a flow field does, spreading rather than gathering: the TRUNK down the course; BRANCHes leaving it (or an
 *  earlier branch) at an angle and running their own course downhill; BRAIDs that leave a tube and rejoin it further down
 *  round a pillar of rock; and an UPPER level laid over a stretch of the trunk where the roof is thick enough to hold two,
 *  its floor a slab over the trunk's roof, with a window broken through to the level below.
 *
 *  THE TUBE. Round-ish in section, which is correct for a tube and the one place a rounded carve is (R168 applies to its
 *  path instead): an arch over a flat solidified floor with rounded foot corners, wider or taller by stretch, swelling and
 *  pinching along its length on its own noises and at pinch points where it closes to a crawl. Where the lava level fell
 *  and cut down, a narrower channel is sunk into the old floor, hugging the outside of each bend, and the old floor stands
 *  as benches along the walls. The floor descends the whole way from the vent (a flow cannot run uphill), at a roof
 *  thickness that wanders along the tube under the lowest ground across it. Each end resolves by its own form: pinching
 *  out, choked with a sump of rubble, or ending in a collapse pit; branches and braids open into their parent. Skylights
 *  break the roof where it is thinnest, lobed openings to the sky over a heap of the roof that fell, green with moss and
 *  ferns under roots in a wet climate. Lavacicles hang from the roof and drip cones stand under some of them; the floor is
 *  smooth and ropy by stretch, the ropes bowed downstream as pahoehoe's are.
 *
 *  THE BLOCKS. A network is traced on its first touch; each chunk resolves once into a byte per block ({@link #codes}),
 *  read by the generator, the carver mask and nothing else, and every decision in it is a pure function of the block's
 *  position and the planet, so it agrees with itself across every chunk and region seam. A tube keeps {@link #MARGIN}
 *  blocks clear of every face edge, wrap seam and border, so no seam ever crosses one. Not terrain: nothing here moves a
 *  column the sampler returns. */
public final class LavaTubes {
    /** R440. How young a shield must be for its flows still to be tubing, and a rift's lava field. */
    public static final double SHIELD_YOUTH=.35,FIELD_YOUTH=.5;
    /** Least distance between two vents on a face, in blocks. */
    public static final double SPACING=600;
    /** Vents a shield holds at most, and the flank positions tried for each. */
    static final int PER_SHIELD=4,TRIES=10;
    /** Blocks of rock a tube keeps over its cavity everywhere but at a skylight, and the least the biome claim leaves between a
     *  claimed block and the ground, so no quart holding the surface is ever claimed. */
    public static final int ROOF_MIN=2,CLAIM_DEPTH=4;
    /** Blocks round the cavity in which fluid and loose ground are turned to rock. */
    public static final int SHELL=2;
    /** Blocks a tube keeps from a face edge, a wrap seam or the planet's border. */
    static final double MARGIN=112;
    /** VO-14 size A: every shield and lava field is half as wide and sqrt(.5) as high, so its ground is sqrt(2) steeper and its
     *  trunks are half as long. The slope rules below (grade, roof-over slope, vent slope) are scaled by this, and the trunk bounds
     *  and the crater are halved, so the same fraction of a volcano's flank is still gentle enough to roof over. */
    static final double SIZE_SLOPE=Math.sqrt(2);
    /** The trunk's length bounds, the crater a trunk begins outside, and the widest and tallest a bore may be. */
    static final double MIN_TRUNK=36,MAX_TRUNK=1800,CRATER=8,MAX_HALF=7,MAX_HEIGHT=12;
    /** The steepest a tube's floor descends, in blocks per block: where the ground falls faster the roof thins until the
     *  flow breaks out of it and runs on as an open channel, which is where the tube ends. */
    static final double MAX_GRADE=.32*SIZE_SLOPE;
    /** The steepest ground, smoothed along the course, a flow's crust roofs over: past it lava runs in an open channel or
     *  as 'a'a, and a tube is laid only over the gentler reaches of a flow. */
    static final double TUBE_SLOPE=.25*SIZE_SLOPE;
    /** The steepest a vent cell's coarse ground may fall to any neighbour: a shield's gentle dome, not a spire. */
    static final double SHIELD_SLOPE=.25*SIZE_SLOPE;
    /** Rock over a tube past which the course has climbed out of its own flow: the tube ends there. */
    static final double ROOF_MAX=22;
    /** The thickest roof a skylight breaks through, and one a collapse pit at an end does. */
    static final double SKY_ROOF=8,PIT_ROOF=11;
    /** How far round a skylight's opening its rim slumps, in blocks. */
    static final double RIM=1.8;
    /** Blocks either side of a course its water test reads. */
    static final double LATERAL=9;
    /** Crust age under which a tube near its vent is still hot enough to crack its floor to glowing rock. */
    static final double STILL_HOT=.05;
    /** VO-21. A network is ACTIVE (its trunk and branches carry a stream of lava) when its edifice runs the eruption clock
     *  ({@link VolcanoClock#activity}) and is this young; a network is YOUNG (its roof bristles with lavacicles) from the second. */
    public static final double ACTIVE_YOUTH=.85,YOUNG_YOUTH=.6;
    /** VO-21 skylights: the gap between two along a tube, in blocks, and the opening's width across (a full diameter). */
    public static final double SKY_GAP_MIN=40,SKY_GAP_MAX=120,SKY_WIDTH_MIN=2,SKY_WIDTH_MAX=6;
    /** VO-21 lava ponds: the longest and shortest pond, the most the floor may fall along one, the walls kept either side of the
     *  lava, and the dam kept either end (more than the arc a neighbouring column can differ by, so a pond closes on itself). */
    static final double SKY_SEARCH=8;
    public static final double YOUNG_DENSITY_MIN=1.0/15,YOUNG_DENSITY_MAX=1.0/8;
    static final double POND_MAX=24,POND_MIN=3,POND_DROP=2.5,POND_WALL=1.5,POND_DAM=3;
    /** The rock between one pond's dam and the next pond's lava. */
    static final double POND_GAP=4;
    /** Ground steep enough for its fall line to say which way a flow ran, for the audit. */
    public static final double SLOPED=.015;
    /** Why a course stopped, after LavaFlow's own reasons. */
    public static final int WATER=4,CAVE=5,FACE=6,STEEP=7,CROWDED=8;
    private static final int BIN=32,COARSE=512;
    private static final long SALT=0x1A7A_70BEL;

    public enum Source {RIFT,PLUME,YOUNG}
    public enum Kind {TRUNK,BRANCH,BRAID,UPPER}
    /** How a tube's end resolves. JOIN opens into the tube it left or rejoins. */
    public enum End {JOIN,PINCH,SUMP,COLLAPSE}
    /** What the generator lays at one block. SHELL turns fluid and loose ground to rock and leaves the rest; LINING is the
     *  glazed wall and roof, left open where a noise cave's air meets it (the way in); FLOOR, the ROPEs (basalt laid across
     *  the flow) and BENCH are the solid floor; CHANNEL (VO-21) is the rock round a lava source, laid whatever was there so no
     *  free cell is ever left beside lava; RUBBLE and MOSS fill the cavity; the rest are open, LAVA being a source block of an
     *  active tube's stream. */
    public enum Block {KEEP,SHELL,LINING,FLOOR,ROPE_X,ROPE_Z,BENCH,CHANNEL,MAGMA,RUBBLE,MOSS,AIR,LAVACICLE_DOWN,LAVACICLE_UP,FERN,ROOTS,LAVA;
        /** Not a solid block: the tube's air and what stands in it. */
        public boolean open() {return ordinal()>=AIR.ordinal();}
        /** Inside the cavity: its air and what fills or stands in it. */
        public boolean interior() {return ordinal()>=RUBBLE.ordinal();}
    }
    private static final Block[] CODES=Block.values();

    /** VO-21. One pond of an active tube's lava stream: lava sources at the single level {@code y} over arc length a to b and
     *  across |offset| under {@code hc} (a stream 2 to 4 wide), walled by rock at that level on every side. */
    public record Pond(double a,double b,int y,double hc) {}
    /** One tube of a network. Per vertex: position, arc length, floor height, half-width, height, the ground over it, the
     *  depth the floor was cut down by, the cut channel's offset, the bore's offset, and the course's curvature. */
    public static final class Tube {
        public final int index,parent;
        public final Kind kind;
        public final End start,end;
        public final double parentS,length,startLength,endLength,keelWidth;
        public final int minX,maxX,minZ,maxZ,minY,maxY;
        final long seed;
        /** VO-21. The lava ponds of an active tube, in order of arc length (empty where it carries none). */
        Pond[] ponds=new Pond[0];
        final double[] x,z,s,heading;
        final float[] floor,half,height,ground,cut,keel,shift;
        Tube(int index,Kind kind,int parent,double parentS,End start,End end,double startLength,double endLength,double keelWidth,long seed,
             double[] x,double[] z,double[] s,double[] heading,float[] floor,float[] half,float[] height,float[] ground,float[] cut,float[] keel,float[] shift) {
            this.index=index;this.kind=kind;this.parent=parent;this.parentS=parentS;this.start=start;this.end=end;
            this.startLength=startLength;this.endLength=endLength;this.keelWidth=keelWidth;this.seed=seed;
            this.x=x;this.z=z;this.s=s;this.heading=heading;this.floor=floor;this.half=half;this.height=height;this.ground=ground;
            this.cut=cut;this.keel=keel;this.shift=shift;length=s[s.length-1];
            double lx=Double.POSITIVE_INFINITY,hx=Double.NEGATIVE_INFINITY,lz=Double.POSITIVE_INFINITY,hz=Double.NEGATIVE_INFINITY,ly=Double.POSITIVE_INFINITY,hy=Double.NEGATIVE_INFINITY;
            for(int i=0;i<x.length;i++) {
                lx=Math.min(lx,x[i]);hx=Math.max(hx,x[i]);lz=Math.min(lz,z[i]);hz=Math.max(hz,z[i]);
                ly=Math.min(ly,floor[i]-cut[i]);hy=Math.max(hy,Math.max(ground[i],floor[i]+height[i]));
            }
            int pad=(int)Math.ceil(MAX_HALF*1.1)+SHELL+2;
            minX=(int)Math.floor(lx)-pad;maxX=(int)Math.ceil(hx)+pad;minZ=(int)Math.floor(lz)-pad;maxZ=(int)Math.ceil(hz)+pad;
            minY=(int)Math.floor(ly)-SHELL-3;maxY=(int)Math.ceil(hy)+6;
        }
        public int vertices() {return x.length;}
        public List<Pond> ponds() {return List.of(ponds);}
        public double x(int i) {return x[i];}
        public double z(int i) {return z[i];}
        public double s(int i) {return s[i];}
        public double heading(int i) {return heading[i];}
        public double floor(int i) {return floor[i];}
        public double half(int i) {return half[i];}
        public double height(int i) {return height[i];}
        public double ground(int i) {return ground[i];}
        public double cut(int i) {return cut[i];}
        /** Rock between the top of the bore and the lowest ground across it, at a vertex. */
        public double roof(int i) {return ground[i]-(floor[i]+height[i]);}
        /** The first pond that can reach arc length s with its walls (ponds are ordered and do not overlap). */
        private int pondFrom(double s) {
            int lo=0,hi=ponds.length;
            while(lo<hi) {int mid=(lo+hi)>>>1;if(ponds[mid].b()+POND_DAM<s) lo=mid+1;else hi=mid;}
            return lo;
        }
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
        public double floorAt(double at) {return at(floor,at);}
        public double halfAt(double at) {return at(half,at);}
        public double heightAt(double at) {return at(height,at);}
        public double groundAt(double at) {return at(ground,at);}
        public double[] point(double at) {
            if(s.length==1) return new double[]{x[0],z[0]};
            int j=segment(at);double t=Noise.clamp((at-s[j])/Math.max(1e-9,s[j+1]-s[j]),0,1);
            return new double[]{x[j]+(x[j+1]-x[j])*t,z[j]+(z[j+1]-z[j])*t};
        }
        public double[] tangent(double at) {
            if(s.length==1) return new double[]{1,0};
            int j=segment(at);double dx=x[j+1]-x[j],dz=z[j+1]-z[j],l=Math.max(1e-9,Math.hypot(dx,dz));
            return new double[]{dx/l,dz/l};
        }
        private static double widthTaper(End end,double q) {
            return switch(end) {
                case JOIN -> .55+.45*Noise.smooth(q);
                case PINCH -> Math.pow(q,.45);
                case SUMP -> Math.pow(q,.25);
                case COLLAPSE -> Math.pow(q,.4);
            };
        }
        private static double heightTaper(End end,double q) {
            return switch(end) {
                case JOIN -> .65+.35*Noise.smooth(q);
                // The roof comes down faster than the walls close: a pinch-out ends as a low, wide crawl.
                case PINCH -> Math.pow(q,.9);
                case SUMP -> Math.pow(q,.3);
                case COLLAPSE -> Math.pow(q,.55);
            };
        }
        /** How far up a sump's rubble fills the bore at an end's taper q, as a share of its height. */
        private static double choke(End end,double q) {
            return end==End.SUMP?1-Noise.smooth(Noise.clamp((q-.1)/.75,0,1)):0;
        }
        /** The cavity this tube opens in the column (bx, bz), at arc length s and signed offset t (positive to the left of
         *  the course), into {@code out}; false where the column is outside it. */
        boolean cavity(Network network,double s,double t,int bx,int bz,Cut out) {
            if(s<0||s>length) return false;
            double qa=Noise.clamp(s/startLength,0,1),qb=Noise.clamp((length-s)/endLength,0,1);
            double wf=widthTaper(start,qa)*widthTaper(end,qb),hf=heightTaper(start,qa)*heightTaper(end,qb);
            double w=at(half,s)*wf,h=at(height,s)*hf;
            if(w<.8||h<1.3) return false;
            double rough=Noise.value(seed^0x51L,bx/3.3,0,bz/3.3),fine=Noise.value(seed^0x52L,bx/1.7,0,bz/1.7);
            double u=t-at(shift,s);
            double a=Math.abs(u)/(w*(1+.08*rough));
            if(a>=1) return false;
            double f=at(floor,s);
            double roof=f+h*Math.pow(1-Math.pow(a,2.3),1/2.3)-(.32*rough+.14*fine)*Math.min(1,h/4);
            // A flat floor across the middle, rounding up into the walls at its foot.
            double bottom=f+h*.24*Math.pow(a,2.8)+.5*Math.max(0,fine)*Noise.smooth(Noise.clamp((a-.55)/.45,0,1));
            int mainFloor=(int)Math.ceil(f-.5);
            boolean bench=false;
            double d=Math.min(at(cut,s),h*.7)*Math.min(wf,hf);
            if(d>.6) {
                double ku=Math.abs(u-at(keel,s))/(keelWidth*w);
                mainFloor=(int)Math.ceil(f-d-.5);
                if(ku<1) bottom=Math.min(bottom,f-d*(1-Math.pow(ku,6)));
                else bench=true;
            }
            int lo=(int)Math.ceil(bottom-.5),hi=(int)Math.floor(roof-.5);
            if(hi<lo) return false;
            // VO-21. A pond's trench and its walls: the lava level is held by rock at that level on every side, decided by this
            // column's own arc length and offset alone (a neighbouring column differs by less than the dam and the wall).
            boolean lava=false;
            if(ponds.length>0) {
                double au=Math.abs(u);
                for(int p=pondFrom(s);p<ponds.length&&ponds[p].a()-POND_DAM<=s;p++) {
                    var pond=ponds[p];
                    if(s>pond.b()+POND_DAM) continue;
                    if(s>=pond.a()&&s<=pond.b()&&au<pond.hc()) {
                        if(hi<pond.y()+1) return false;
                        lo=pond.y();lava=true;mainFloor=lo;bench=false;
                    } else if(au<pond.hc()+POND_WALL) {
                        lo=Math.max(lo,pond.y()+1);
                        if(hi<lo) return false;
                        mainFloor=lo;bench=false;
                    }
                }
            }
            double fill=Math.max(choke(start,qa),choke(end,qb));
            int rubble=lo;
            if(fill>0) rubble=Math.min(hi+1,lo+(int)Math.round((hi-lo+1)*fill*(.9+.2*fine)));
            out.set(network,this,s,u,w,lo,hi,rubble,mainFloor,bench&&lo>mainFloor);
            out.lava=lava;
            return true;
        }
    }

    /** A skylight: the roof fallen in over a tube at arc length s, open to the sky, with the fallen roof heaped under it.
     *  {@code along} and {@code across} are its semi-axes, {@code mound} the heap's height at its middle, {@code pit} whether
     *  it is a tube's end collapsing. */
    public record Skylight(int tube,double s,double x,double z,double tx,double tz,double along,double across,double mound,boolean pit,boolean green,long seed) {
        /** The column's distance out through the opening, 1 at its rim, lobed and frayed; the heap is read on a wider shape. */
        double reach(int bx,int bz,double stretchAlong,double stretchAcross) {
            double dx=bx+.5-x,dz=bz+.5-z,da=dx*tx+dz*tz,db=-dx*tz+dz*tx;
            double r=Math.hypot(da/(along*stretchAlong),db/(across*stretchAcross));
            double theta=Math.atan2(db,da);
            double lobe=1+.13*Math.sin(2*theta+Noise.unit(seed)*6.3)+.09*Math.sin(3*theta+Noise.unit(seed^1)*6.3)+.1*Noise.value(seed^2,bx/2.4,0,bz/2.4);
            return r/lobe;
        }
    }
    /** A window broken through the slab between an upper level and the trunk beneath it. */
    public record Window(int lower,int upper,double x,double z,double radius,long seed) {
        boolean inside(int bx,int bz) {return Math.hypot(bx+.5-x,bz+.5-z)<radius*(1+.2*Noise.value(seed,bx/1.9,0,bz/1.9));}
    }

    /** The cavity a tube opens in one column. */
    static final class Cut {
        Network network;Tube tube;double s,u,w;int lo,hi,rubble,mainFloor,sky=Integer.MIN_VALUE;boolean bench,green,roots,lava;
        void set(Network network,Tube tube,double s,double u,double w,int lo,int hi,int rubble,int mainFloor,boolean bench) {
            this.network=network;this.tube=tube;this.s=s;this.u=u;this.w=w;this.lo=lo;this.hi=hi;this.rubble=rubble;this.mainFloor=mainFloor;this.bench=bench;
        }
    }

    /** One vent's network: where it is, what made it, and (traced on first touch) its tubes, skylights and windows. */
    public static final class Network {
        public final int id,face,cell;
        public final double x,z,ground,age,district;
        public final Source source;
        /** VO-21. Whether the edifice runs the eruption clock and is young enough that its tubes carry lava. */
        public final boolean active;
        /** R440. The edifice this network erupted from ({@link Volcanoes#edifices}). */
        public final int volcano;
        final long seed;
        final int boundMinX,boundMaxX,boundMinZ,boundMaxZ;
        private final LavaTubes owner;
        private volatile Built built;
        Network(LavaTubes owner,int id,int face,int cell,double x,double z,double ground,double age,double district,Source source,long seed,int volcano,boolean active) {
            this.active=active;this.owner=owner;this.id=id;this.face=face;this.cell=cell;this.x=x;this.z=z;this.ground=ground;this.age=age;this.district=district;
            this.source=source;this.seed=seed;this.volcano=volcano;
            double reach=MAX_TRUNK+CRATER+MAX_HALF*4+SHELL+16;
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
        /** VO-21. Whether the network's roof bristles with lavacicles. */
        public boolean young() {return district>=YOUNG_YOUTH;}
        public List<Tube> tubes() {return built().tubes;}
        public List<Skylight> skylights() {return built().skylights;}
        public List<Window> windows() {return built().windows;}
        /** Why the trunk's course stopped (LavaFlow's and this class's reasons), or 0 where no trunk could be laid. */
        public int reason() {return built().reason;}
        /** The course of the flow from the vent that the trunk was laid in, {x[], z[]}, for reports. */
        public double[][] flow() {return built().flow;}
        /** Why a network holds no tube, for the census. */
        public String why() {return built().why;}
        public int minX() {return built().minX;}
        public int maxX() {return built().maxX;}
        public int minZ() {return built().minZ;}
        public int maxZ() {return built().maxZ;}
        public int minY() {return built().minY;}
        public int maxY() {return built().maxY;}
    }
    record Built(List<Tube> tubes,List<Skylight> skylights,List<Window> windows,Map<Long,int[]> bins,int reason,String why,double[][] flow,int minX,int maxX,int minZ,int maxZ,int minY,int maxY) {}

    /** Grows one network from its vent. */
    private static final class Builder {
        final LavaTubes owner;final Network net;final PlanetModel model;final Random rng;
        final List<Tube> tubes=new ArrayList<>();final List<Skylight> skylights=new ArrayList<>();final List<Window> windows=new ArrayList<>();
        String why="";
        Builder(LavaTubes owner,Network net) {this.owner=owner;this.net=net;model=owner.model;rng=new Random(net.seed);}

        Built build() {
            var fall=LavaFlow.downslope(model,net.x,net.z);
            double heading=fall[2]<LavaFlow.FLAT?rng.nextDouble()*2*Math.PI:Math.atan2(fall[1],fall[0]);
            double length=Noise.clamp(300*Math.exp(.55*rng.nextGaussian()),MIN_TRUNK+40,MAX_TRUNK);
            double wander=.032+.022*rng.nextDouble();
            var stop=owner.stopper(net.face);
            var course=LavaFlow.trace(model,net.x,net.z,heading,net.seed^0x7E11L,length+CRATER,wander,stop);
            int from=(int)Math.ceil(CRATER/LavaFlow.STEP);
            double w0=Noise.clamp(3.8*Math.exp(.25*rng.nextGaussian()),2.4,6.2),aspect=.85+.6*rng.nextDouble();
            // A flow that inflated thick, as a sheet flow over gentle ground does, roofs deep enough to hold a second level.
            boolean thick=rng.nextDouble()<.3;
            double r0=thick?9+5*rng.nextDouble():Noise.clamp(5.5*Math.exp(.45*rng.nextGaussian()),2.8,14);
            double dmax=rng.nextDouble()<.75?w0*aspect*(.25+.4*rng.nextDouble()):0;
            int[] reach=gentle(course,from,false);
            double[][] flow={course.x(),course.z()};
            if(reach==null) return new Built(List.of(),List.of(),List.of(),Map.of(),course.reason(),String.format(Locale.ROOT,"course %.0f blocks, no gentle reach",course.length()),flow,1,0,1,0,1,0);
            boolean last=reach[1]==course.vertices()-1;
            var trunk=tube(Kind.TRUNK,-1,0,range(course.x(),reach),range(course.z(),reach),range(course.heading(),reach),w0,aspect,r0,dmax,
                    Double.NaN,null,rng.nextDouble()<.45?End.COLLAPSE:End.PINCH,last?endFor(course.reason()):endFor(STEEP),MIN_TRUNK,net.seed^0x7A1L);
            if(trunk==null) return new Built(List.of(),List.of(),List.of(),Map.of(),course.reason(),String.format(Locale.ROOT,"course %.0f blocks, %s",course.length(),why),flow,1,0,1,0,1,0);
            tubes.add(trunk);
            // Braids first: a stretch that splits round a pillar of rock and rejoins, before the branches take the ground beside it.
            int braids=rng.nextDouble()<Math.min(.85,.25+trunk.length/700)?1+(rng.nextDouble()<.3?1:0):0;
            for(int k=0;k<braids;k++) braid(trunk,wander);
            // Branches: off the trunk or an earlier branch, chosen by length, each on its own course downhill.
            int wanted=Math.min(4,(int)Math.floor(trunk.length/260*(.6+rng.nextDouble())+.4+.6*rng.nextDouble()));
            for(int b=0,tries=0;b<wanted&&tries<wanted*4;tries++) {
                var parent=pickParent();
                if(parent.length<90) continue;
                double s0=parent.length*(.18+.6*rng.nextDouble());
                double reached=distanceFromVent(parent,s0);
                double room=MAX_TRUNK-reached;
                if(room<60) continue;
                int side=rng.nextBoolean()?1:-1;
                double[] p=parent.point(s0),tan=parent.tangent(s0);
                double h0=Math.atan2(tan[1],tan[0])+side*(.42+.4*rng.nextDouble());
                double len=Math.min(room,Noise.clamp((parent.length-s0)*(.4+.7*rng.nextDouble()),64,1100));
                long seed=net.seed^(0xB4A7L+tubes.size()*0x9E3779B97F4A7C15L);
                double bx0=p[0]-tan[1]*side*parent.halfAt(s0)*.2,bz0=p[1]+tan[0]*side*parent.halfAt(s0)*.2;
                // A branch runs its own way: where it would run into another tube of the network it has banked against that
                // flow and ends, rather than crossing it.
                LavaFlow.Stop own=(x,z,h)->{
                    int why=stop.test(x,z,h);
                    if(why!=0) return why;
                    return Math.hypot(x-bx0,z-bz0)>parent.halfAt(s0)*2+MAX_HALF+14&&crowded(x,z,parent,s0)?CROWDED:0;
                };
                var bc=LavaFlow.trace(model,bx0,bz0,h0,seed,len,wander*1.1,own);
                if(bc.vertices()<4) continue;
                int[] run=gentle(bc,0,true);
                if(run==null) continue;
                var branch=tube(Kind.BRANCH,parent.index,s0,range(bc.x(),run),range(bc.z(),run),range(bc.heading(),run),w0*(.55+.25*rng.nextDouble()),aspect,r0*(.8+.4*rng.nextDouble()),dmax*.6,
                        parent.floorAt(s0),null,End.JOIN,endFor(bc.reason()),48,seed);
                if(branch!=null) {tubes.add(branch);b++;}
            }
            if(thick||rng.nextDouble()<.2) upper(trunk);
            for(var t:List.copyOf(tubes)) skylights(t);
            channels();
            // Bins and bounds.
            var building=new HashMap<Long,List<Integer>>();
            int lx=Integer.MAX_VALUE,hx=Integer.MIN_VALUE,lz=Integer.MAX_VALUE,hz=Integer.MIN_VALUE,ly=Integer.MAX_VALUE,hy=Integer.MIN_VALUE;
            for(var t:tubes) {
                lx=Math.min(lx,t.minX);hx=Math.max(hx,t.maxX);lz=Math.min(lz,t.minZ);hz=Math.max(hz,t.maxZ);ly=Math.min(ly,t.minY);hy=Math.max(hy,t.maxY);
                for(int j=0;j+1<t.x.length;j++) {
                    double pad=Math.max(t.half[j],t.half[j+1])*1.1+2;
                    int bx0=(int)Math.floor((Math.min(t.x[j],t.x[j+1])-pad)/BIN),bx1=(int)Math.floor((Math.max(t.x[j],t.x[j+1])+pad)/BIN);
                    int bz0=(int)Math.floor((Math.min(t.z[j],t.z[j+1])-pad)/BIN),bz1=(int)Math.floor((Math.max(t.z[j],t.z[j+1])+pad)/BIN);
                    for(int bz=bz0;bz<=bz1;bz++) for(int bx=bx0;bx<=bx1;bx++) building.computeIfAbsent(key(bx,bz),q->new ArrayList<>()).add(t.index<<16|j);
                }
            }
            var bins=new HashMap<Long,int[]>();
            for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
            for(var sky:skylights) hy=Math.max(hy,model.column((int)Math.floor(sky.x()),(int)Math.floor(sky.z())).top(model.config.seaLevel())+13);
            return new Built(List.copyOf(tubes),List.copyOf(skylights),List.copyOf(windows),bins,course.reason(),"",flow,lx,hx,lz,hz,ly,hy);
        }
        /** Whether a point is within reach of any tube already laid, bore to bore, other than its parent's stretch round the
         *  place it left it. */
        private boolean crowded(double x,double z,Tube parent,double s0) {
            for(var t:tubes) {
                if(x<t.minX-MAX_HALF*2||x>t.maxX+MAX_HALF*2||z<t.minZ-MAX_HALF*2||z>t.maxZ+MAX_HALF*2) continue;
                for(int i=0;i<t.x.length;i++) {
                    if(t==parent&&Math.abs(t.s[i]-s0)<36) continue;
                    if(Math.hypot(t.x[i]-x,t.z[i]-z)<t.half[i]+MAX_HALF+6) return true;
                }
            }
            return false;
        }
        private boolean crowdedExcept(double x,double z,Tube parent) {
            for(var t:tubes) {
                if(t==parent||x<t.minX-MAX_HALF*2||x>t.maxX+MAX_HALF*2||z<t.minZ-MAX_HALF*2||z>t.maxZ+MAX_HALF*2) continue;
                for(int i=0;i<t.x.length;i++) if(Math.hypot(t.x[i]-x,t.z[i]-z)<t.half[i]+MAX_HALF+4) return true;
            }
            return false;
        }
        private static double[] range(double[] a,int[] run) {return Arrays.copyOfRange(a,run[0],run[1]+1);}
        /** The reach of a course a crust can roof: vertices whose slope, smoothed over five, is at most TUBE_SLOPE, with steps of
         *  up to two steep vertices allowed inside (a lava fall). The longest such run from {@code from}, or with {@code
         *  anchored} the run that begins there; null where it would be under two vertices. */
        private static int[] gentle(LavaFlow.Course c,int from,boolean anchored) {
            int n=c.vertices();
            if(n-from<3) return null;
            boolean[] ok=new boolean[n];
            for(int i=from;i<n;i++) {
                double sum=0;int k=0;
                for(int j=Math.max(from,i-2);j<=Math.min(n-1,i+2);j++) {sum+=c.slope()[j];k++;}
                ok[i]=sum/k<=TUBE_SLOPE;
            }
            int bestA=-1,bestB=-1;
            for(int i=from;i<n;i++) {
                if(!ok[i]) {if(anchored&&i==from) return null;continue;}
                int j=i,gap=0,end=i;
                while(j+1<n&&(ok[j+1]||gap<2)) {j++;if(ok[j]) {gap=0;end=j;} else gap++;}
                if(end-i>bestB-bestA) {bestA=i;bestB=end;}
                if(anchored) break;
                i=end;
            }
            return bestA<0||bestB-bestA<2?null:new int[]{bestA,bestB};
        }
        private End endFor(int reason) {
            double r=rng.nextDouble();
            return switch(reason) {
                case WATER,CAVE,FACE -> r<.6?End.SUMP:End.PINCH;
                case LavaFlow.POND,LavaFlow.SELF,CROWDED -> r<.7?End.PINCH:End.SUMP;
                // Where the ground steepens the flow broke out of its crust: the roof thins to nothing or the bore collapses.
                case STEEP -> r<.5?End.COLLAPSE:End.PINCH;
                default -> r<.35?End.PINCH:r<.65?End.SUMP:End.COLLAPSE;
            };
        }
        private Tube pickParent() {
            double total=0;
            for(var t:tubes) if(t.kind==Kind.TRUNK||t.kind==Kind.BRANCH) total+=t.length;
            double pick=rng.nextDouble()*total;
            for(var t:tubes) if(t.kind==Kind.TRUNK||t.kind==Kind.BRANCH) {pick-=t.length;if(pick<=0) return t;}
            return tubes.get(0);
        }
        /** Arc distance back to the vent along a tube and its parents, which bounds how far any tube can reach. */
        private double distanceFromVent(Tube t,double s) {
            double d=s;
            while(t.parent>=0) {d+=t.parentS;t=tubes.get(t.parent);}
            return d+CRATER;
        }

        /** A tube along a course. {@code startFloor} is the floor it leaves its parent at (NaN for the trunk); {@code floors},
         *  when given, is its floor at every vertex. Null where it cannot be laid at least {@code minLength} long. */
        Tube tube(Kind kind,int parent,double parentS,double[] xs,double[] zs,double[] hs,double w0,double aspect,double r0,double dmax,
                  double startFloor,double[] floors,End start,End end,double minLength,long seed) {
            int n=xs.length;
            if(n<3) return null;
            double[] sv=new double[n];
            for(int i=1;i<n;i++) sv[i]=sv[i-1]+Math.hypot(xs[i]-xs[i-1],zs[i]-zs[i-1]);
            var r=new Random(seed);
            double[] off=new double[10];for(int k=0;k<off.length;k++) off[k]=r.nextDouble()*89;
            // Pinch points: the bore closing toward a crawl and opening again, at irregular gaps.
            var pinches=new ArrayList<double[]>();
            for(double at=30+r.nextDouble()*120;at<sv[n-1];at+=70+(-Math.log(1-r.nextDouble()))*150)
                pinches.add(new double[]{at,5+9*r.nextDouble(),.3+.3*r.nextDouble()});
            float[] floor=new float[n],half=new float[n],height=new float[n],ground=new float[n],cut=new float[n],keel=new float[n],shift=new float[n];
            double[] roof=new double[n];
            double keelWidth=.45+.25*r.nextDouble();
            for(int i=0;i<n;i++) {
                double s=sv[i];
                double pinch=1;
                for(var p:pinches) {double q=(s-p[0])/p[1];pinch*=1-p[2]*Math.exp(-q*q);}
                double w=w0*(1+.26*wave(seed,1,s/47+off[0])+.12*wave(seed,2,s/16+off[1]))*pinch;
                half[i]=(float)Noise.clamp(w,1.1,MAX_HALF);
                double h=w0*aspect*(1+.2*wave(seed,3,s/53+off[2])+.09*wave(seed,4,s/19+off[3]))*(.55+.45*pinch);
                height[i]=(float)Noise.clamp(h,2.6,MAX_HEIGHT);
                roof[i]=Noise.clamp(r0*(1+.5*wave(seed,5,s/150+off[4])+.15*wave(seed,6,s/40+off[5])),ROOF_MIN+.8,18);
                // The lowest ground across the bore and a little beyond each wall.
                double nx=-Math.sin(hs[i]),nz=Math.cos(hs[i]),span=half[i]+1.5;
                // The real top blocks (Sample.top): floor(height) is a block under the ground wherever its fraction is a half.
                int sea=model.config.seaLevel();
                double least=model.column((int)Math.floor(xs[i]),(int)Math.floor(zs[i])).top(sea);
                least=Math.min(least,model.column((int)Math.floor(xs[i]+nx*span),(int)Math.floor(zs[i]+nz*span)).top(sea));
                least=Math.min(least,model.column((int)Math.floor(xs[i]-nx*span),(int)Math.floor(zs[i]-nz*span)).top(sea));
                ground[i]=(float)least;
                shift[i]=(float)(.22*half[i]*wave(seed,8,s/37+off[7]));
            }
            // The floor descends from the start the whole way: a flow cannot run uphill.
            int kept=n;
            for(int i=0;i<n;i++) {
                double f;
                if(floors!=null) f=floors[i];
                else {
                    double desired=ground[i]-roof[i]-height[i];
                    f=i==0?(Double.isNaN(startFloor)?desired:startFloor):Math.max(floor[i-1]-MAX_GRADE*(sv[i]-sv[i-1]),Math.min(floor[i-1],desired));
                }
                if(i>0&&f>floor[i-1]) f=floor[i-1];
                floor[i]=(float)f;
                // The roof keeps its least rock whatever the floor did; a bore that cannot keep a crawl under it ends.
                double room=ground[i]-ROOF_MIN-.8-f;
                if(height[i]>room) height[i]=(float)room;
                if(height[i]<1.8||ground[i]-(f+height[i])>ROOF_MAX) {kept=i;break;}
            }
            if(kept<3||sv[kept-1]<minLength) {why=String.format(Locale.ROOT,"bore kept %.0f of %.0f blocks",kept<1?0:sv[kept-1],sv[n-1]);return null;}
            int m=kept;
            double[] x=Arrays.copyOf(xs,m),z=Arrays.copyOf(zs,m),s=Arrays.copyOf(sv,m),h=Arrays.copyOf(hs,m);
            floor=Arrays.copyOf(floor,m);half=Arrays.copyOf(half,m);height=Arrays.copyOf(height,m);ground=Arrays.copyOf(ground,m);
            cut=Arrays.copyOf(cut,m);keel=Arrays.copyOf(keel,m);shift=Arrays.copyOf(shift,m);
            double length=s[m-1];
            for(int i=0;i<m;i++) {
                // Downcutting: a channel sunk into the floor by stretch, hugging the outside of the bend.
                double d=dmax*Noise.smooth(Noise.clamp((wave(seed,7,s[i]/85+off[6])+.05)/.45,0,1));
                cut[i]=(float)Math.min(d,height[i]*.7);
                int a=Math.max(0,i-2),b=Math.min(m-1,i+2);
                double curvature=b>a?LavaFlow.wrap(h[b]-h[a])/Math.max(1e-6,s[b]-s[a]):0;
                keel[i]=(float)(-Math.signum(curvature)*Math.min(1,Math.abs(curvature)*22)*(1-keelWidth)*half[i]*.85);
            }
            double startLength=start==End.JOIN?10:Noise.clamp(half[0]*3+8+10*r.nextDouble(),10,length*.3);
            double endLength=end==End.JOIN?10:Noise.clamp(half[m-1]*3+8+10*r.nextDouble(),10,length*.3);
            // A collapse needs a roof thin enough to have fallen through to the sky; otherwise the end chokes instead.
            if(end==End.COLLAPSE&&thickest(floor,height,ground,s,length-endLength,length)>PIT_ROOF) end=End.SUMP;
            if(start==End.COLLAPSE&&thickest(floor,height,ground,s,0,startLength)>PIT_ROOF) start=End.PINCH;
            return new Tube(tubes.size(),kind,parent,parentS,start,end,startLength,endLength,keelWidth,seed,x,z,s,h,floor,half,height,ground,cut,keel,shift);
        }
        private static double thickest(float[] floor,float[] height,float[] ground,double[] s,double from,double to) {
            double most=0;
            for(int i=0;i<s.length;i++) if(s[i]>=from-4&&s[i]<=to+4) most=Math.max(most,ground[i]-(floor[i]+height[i]));
            return most;
        }

        /** A braid off a tube: leaves it at an angle, runs its own way and is drawn back to rejoin it downstream. */
        void braid(Tube parent,double wander) {
            if(parent.length<140) return;
            double span=Math.min(40+110*rng.nextDouble(),parent.length*.5),s0=parent.startLength+10+(parent.length-parent.startLength-parent.endLength-22-span)*rng.nextDouble(),s1=s0+span;
            if(s1>parent.length-parent.endLength-12||s0<parent.startLength+10) return;
            int side=rng.nextBoolean()?1:-1;
            double[] p=parent.point(s0),tan=parent.tangent(s0),target=parent.point(s1);
            double h=Math.atan2(tan[1],tan[0])+side*(.5+.35*rng.nextDouble());
            long seed=net.seed^(0xB5A1DL+tubes.size()*0x9E3779B97F4A7C15L);
            var xs=new ArrayList<Double>();var zs=new ArrayList<Double>();var hs=new ArrayList<Double>();
            double x=p[0],z=p[1],travelled=0,step=LavaFlow.STEP,base=h;
            var bend=new LavaFlow.Bend(seed,wander);
            xs.add(x);zs.add(z);hs.add(h);
            boolean joined=false;
            while(travelled<span*2.4) {
                double progress=travelled/span;
                double toward=Math.atan2(target[1]-z,target[0]-x);
                // Drawn round toward the rejoin as it goes, still meandering, the meander settling only in its last few dozen blocks.
                double pull=Noise.smooth(Noise.clamp((progress-.15)/.55,0,1));
                base=LavaFlow.wrap(base+Noise.clamp(.08*pull*LavaFlow.wrap(toward-base)*step,-step/LavaFlow.MIN_RADIUS,step/LavaFlow.MIN_RADIUS));
                double meander=bend.at(travelled)*Noise.smooth(Noise.clamp((Math.hypot(target[0]-x,target[1]-z)-4)/26,0,1));
                h=LavaFlow.wrap(h+Noise.clamp(LavaFlow.wrap(base+meander-h),-step/LavaFlow.MIN_RADIUS,step/LavaFlow.MIN_RADIUS));
                x+=step*Math.cos(h);z+=step*Math.sin(h);travelled+=step;
                xs.add(x);zs.add(z);hs.add(h);
                if(Math.hypot(target[0]-x,target[1]-z)<2.5) {joined=true;break;}
            }
            if(!joined||xs.size()<8) return;
            // Must stand clear of its parent between the ends, or it is the same tube twice.
            double apart=0;
            for(int i=0;i<xs.size();i++) apart=Math.max(apart,distanceTo(parent,xs.get(i),zs.get(i)));
            if(apart<parent.halfAt(s0)*2+4) return;
            for(int i=0;i<xs.size();i++) if(owner.stopper(net.face).test(xs.get(i),zs.get(i),hs.get(i))!=0) return;
            // Round a pillar of its own parent's rock, not across another branch.
            for(int i=0;i<xs.size();i+=2) if(crowdedExcept(xs.get(i),zs.get(i),parent)) return;
            int n=xs.size();double[] floors=new double[n];double total=0;
            double[] run=new double[n];
            for(int i=1;i<n;i++) {total+=Math.hypot(xs.get(i)-xs.get(i-1),zs.get(i)-zs.get(i-1));run[i]=total;}
            double f0=parent.floorAt(s0),f1=parent.floorAt(s1);
            for(int i=0;i<n;i++) floors[i]=f0+(f1-f0)*run[i]/total;
            var braid=tube(Kind.BRAID,parent.index,s0,unbox(xs),unbox(zs),unbox(hs),parent.halfAt(s0)*(.5+.25*rng.nextDouble()),.9+.3*rng.nextDouble(),6,0,
                    Double.NaN,floors,End.JOIN,End.JOIN,span*.8,seed);
            if(braid!=null&&braid.length>=total-LavaFlow.STEP) tubes.add(braid);
        }
        private static double distanceTo(Tube t,double x,double z) {
            double best=Double.POSITIVE_INFINITY;
            for(int i=0;i<t.x.length;i++) best=Math.min(best,Math.hypot(t.x[i]-x,t.z[i]-z));
            return best;
        }
        private static double[] unbox(List<Double> list) {double[] a=new double[list.size()];for(int i=0;i<a.length;i++) a[i]=list.get(i);return a;}

        /** An upper level over the longest stretch of the trunk whose roof holds a second bore and a slab between. */
        void upper(Tube trunk) {
            double w=trunk.half[0]*(.45+.2*rng.nextDouble()),want=w*(.9+.3*rng.nextDouble());
            int bestStart=-1,bestLength=0;
            for(int i=0,run=0;i<trunk.x.length;i++) {
                double over=trunk.ground[i]-(trunk.floor[i]+trunk.height[i]+3.4);
                boolean room=over-ROOF_MIN-.8>=Math.max(2.4,want*.75)&&trunk.s[i]>trunk.startLength+8&&trunk.s[i]<trunk.length-trunk.endLength-8;
                run=room?run+1:0;
                if(run>bestLength) {bestLength=run;bestStart=i-run+1;}
            }
            if(bestLength*LavaFlow.STEP<70) return;
            int span=Math.min(bestLength,(int)((60+200*rng.nextDouble())/LavaFlow.STEP));
            int from=bestStart+rng.nextInt(bestLength-span+1);
            long seed=net.seed^(0xC0FFL+tubes.size()*0x9E3779B97F4A7C15L);
            double o=rng.nextDouble()*40;
            double[] xs=new double[span],zs=new double[span],hs=new double[span],floors=new double[span];
            for(int k=0;k<span;k++) {
                int i=from+k;
                double lateral=trunk.half[i]*.35*Noise.value(seed,k*LavaFlow.STEP/33+o,0,0);
                double nx=-Math.sin(trunk.heading[i]),nz=Math.cos(trunk.heading[i]);
                xs[k]=trunk.x[i]+nx*lateral;zs[k]=trunk.z[i]+nz*lateral;hs[k]=trunk.heading[i];
                double f=trunk.floor[i]+trunk.height[i]+3.4;
                floors[k]=k==0?f:Math.min(floors[k-1],f);
            }
            // Where the trunk's roof rises past the running floor the slab would thin to nothing: the level ends first.
            int kept=span;
            for(int k=0;k<span;k++) if(floors[k]<trunk.floor[from+k]+trunk.height[from+k]+2.9) {kept=k;break;}
            if(kept*LavaFlow.STEP<60) return;
            var upper=tube(Kind.UPPER,trunk.index,trunk.s[from],Arrays.copyOf(xs,kept),Arrays.copyOf(zs,kept),Arrays.copyOf(hs,kept),w,want/w,4,0,
                    Double.NaN,Arrays.copyOf(floors,kept),End.PINCH,rng.nextDouble()<.5?End.SUMP:End.PINCH,56,seed);
            if(upper==null) return;
            tubes.add(upper);
            // The window, broken through near one end of the level, where both bores are open.
            double at=rng.nextBoolean()?upper.startLength+6+rng.nextDouble()*10:upper.length-upper.endLength-6-rng.nextDouble()*10;
            at=Noise.clamp(at,upper.startLength+2,upper.length-upper.endLength-2);
            double[] p=upper.point(at);
            windows.add(new Window(trunk.index,upper.index,p[0],p[1],Math.min(upper.halfAt(at)*.7,1.4+.8*rng.nextDouble()),seed^0x3E1L));
        }

        /** Skylights where a tube's roof is thinnest, one every {@link #SKY_GAP_MIN} to {@link #SKY_GAP_MAX} blocks along the
         *  course (VO-21), each a collapse pit {@link #SKY_WIDTH_MIN} to {@link #SKY_WIDTH_MAX} across, and a collapse pit at an
         *  end that collapses. The site is the thinnest roof within a few blocks of the mark, so the gap between two never falls
         *  under the minimum; a stretch whose roof is too thick to fall in is skipped and the next mark tried. */
        void skylights(Tube t) {
            var r=new Random(t.seed^0x5CA1L);
            boolean overlain=false;
            for(var o:tubes) if(o.kind==Kind.UPPER&&o.parent==t.index) overlain=true;
            if(t.kind!=Kind.BRAID) {
                double last=Double.NEGATIVE_INFINITY;
                double at=t.startLength+14+r.nextDouble()*40;
                while(at<t.length-t.endLength-8) {
                    int best=-1;double thinnest=Double.POSITIVE_INFINITY;
                    for(int i=0;i<t.x.length;i++) {
                        if(Math.abs(t.s[i]-at)>SKY_SEARCH||t.s[i]<t.startLength+6||t.s[i]>t.length-t.endLength-6) continue;
                        if(t.s[i]-last<SKY_GAP_MIN) continue;
                        if(overlain&&underUpper(t,t.s[i])) continue;
                        double thick=t.roof(i);
                        if(thick<thinnest&&t.half[i]>=1.7) {thinnest=thick;best=i;}
                    }
                    if(best>=0&&thinnest<=SKY_ROOF) {
                        double w=t.half[best];
                        // The thicker the roof that fell, the wider the span that had to fail for it to fall through; always a
                        // pit 2 to 6 across.
                        double width=Noise.clamp(SKY_WIDTH_MIN+1.2*(w-1.7)*r.nextDouble()+.35*thinnest+1.4*r.nextDouble(),SKY_WIDTH_MIN,SKY_WIDTH_MAX);
                        double across=Math.max(1,Math.min(width*.5,w*.9));
                        double along=Math.max(1,Math.min(SKY_WIDTH_MAX*.5,width*.5*(.9+.2*r.nextDouble())));
                        add(t,t.s[best],along,across,false,r);
                        last=t.s[best];
                        at=last+SKY_GAP_MIN+SKY_SEARCH+r.nextDouble()*(SKY_GAP_MAX-SKY_GAP_MIN-2*SKY_SEARCH);
                    } else at+=SKY_SEARCH;
                }
            }
            if(t.end==End.COLLAPSE) add(t,t.length-t.endLength*.55,Noise.clamp(t.endLength*.45,4,14),Noise.clamp(t.half[t.x.length-1]*1.05,2,MAX_HALF),true,r);
            if(t.start==End.COLLAPSE) add(t,t.startLength*.55,Noise.clamp(t.startLength*.45,4,14),Noise.clamp(t.half[0]*1.05,2,MAX_HALF),true,r);
        }
        /** VO-21. The lava stream of an active network: ponds along the body of each trunk and branch, in order, wherever the
         *  tube is wide enough and the floor falls no more than {@link #POND_DROP} over one. Another tube's bore running alongside is
         *  walled off from the lava when the chunk is laid (see {@code codes}), so it never ends or moves a pond. */
        void channels() {
            if(!net.active) return;
            for(var t:tubes) {
                if(t.kind==Kind.UPPER) continue;
                var list=new ArrayList<Pond>();
                double s=t.startLength+2,end=t.length-t.endLength-2;
                while(s+POND_MIN<=end) {
                    double fa=t.floorAt(s),b=s+POND_MIN;
                    while(b+1<=end&&b+1-s<=POND_MAX&&fa-t.floorAt(b+1)<=POND_DROP) b++;
                    double narrow=Double.POSITIVE_INFINITY;
                    for(double q=s;q<=b+1e-9;q+=2) narrow=Math.min(narrow,t.halfAt(q));
                    narrow=Math.min(narrow,t.halfAt(b));
                    double hc=Noise.clamp(narrow*.45,1,2);
                    // Walls beyond the bore are the rock itself (an uncut column), so a pond needs only room for its own lava.
                    if(narrow>=hc+.2) {
                        list.add(new Pond(s,b,(int)Math.ceil(t.floorAt(b)-.5)-1,hc));
                        s=b+POND_GAP;
                    } else s+=4;
                }
                t.ponds=list.toArray(new Pond[0]);
            }
        }
        private boolean underUpper(Tube t,double s) {
            for(var o:tubes) if(o.kind==Kind.UPPER&&o.parent==t.index&&s>=o.parentS-8&&s<=o.parentS+o.length+8) return true;
            return false;
        }
        private void add(Tube t,double s,double along,double across,boolean pit,Random r) {
            double[] p=t.point(s),tan=t.tangent(s);
            var column=model.column((int)Math.floor(p[0]),(int)Math.floor(p[1]));
            // Not into a salt flat's crust or a basin's water: those grounds carry their own surface.
            if(SubBiomes.saltFlat(column,model.config.seaLevel())) return;
            int i=Math.min(t.x.length-1,t.segment(s));
            double h=t.heightAt(s),thick=t.groundAt(s)-(t.floorAt(s)+h);
            double mound=Noise.clamp(.35*h+.4*thick,1,.7*h);
            boolean green=column.temperature()>0&&column.moisture()>.45;
            skylights.add(new Skylight(t.index,s,p[0],p[1],tan[0],tan[1],along,across,mound,pit,green,t.seed^(long)(s*977)^0x51C7L+i));
        }
    }
    static double wave(long seed,int k,double at) {return Noise.value(seed^(k*0x9E3779B97F4A7C15L),at,0,0);}

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final int side,sea;
    private final List<Network> networks;
    private final Map<Long,int[]> coarse;
    private final String siting;

    public static LavaTubes of(PlanetModel model) {return model.lavaTubes();}

    LavaTubes(PlanetModel model) {
        this.model=model;grid=model.grid;side=model.config.side();sea=model.config.seaLevel();
        // 1. The young basaltic volcanoes: shields over their hotspots, and the rifts' lava fields.
        var found=new ArrayList<Network>();
        int shields=0,fields=0,young=0;
        int[] refused=new int[3];// 0 face edge, 1 no dry flank, 2 too near another vent
        for(var e:model.volcanoes.edifices()) {
            boolean shield=e.kind()==Volcanoes.Kind.SHIELD,field=e.kind()==Volcanoes.Kind.FIELD;
            if(!shield&&!field) continue;
            if(shield) shields++;else fields++;
            if(e.youth()<(shield?SHIELD_YOUTH:FIELD_YOUTH)) continue;
            young++;
            // More the younger the shield and the more upper flank it has to hold them SPACING apart.
            int wanted=shield?Math.clamp(Math.round(1+2*e.youth()+e.radius()/(2*SPACING)),1,PER_SHIELD):1;
            var rng=new SplittableRandom(e.seed()^SALT);
            int placed=0;
            for(int k=0;k<wanted*TRIES&&placed<wanted;k++) {
                double bearing=rng.nextDouble()*2*Math.PI;
                // A shield's vents anywhere on its upper half, as a Hawaiian shield's rift zones carry them down from the summit:
                // within a third of the radius three vents SPACING apart hardly fit, and the summit's slope is the steepest.
                double r=shield?e.radius()*(.08+.42*rng.nextDouble()):e.radius()*.5*rng.nextDouble();
                int cx=(int)Math.floor(e.x()+r*Math.cos(bearing)),cz=(int)Math.floor(e.z()+r*Math.sin(bearing));
                // The local high ground a few blocks round the pick: the place a flow runs away from.
                double bestX=0,bestZ=0,bestH=Double.NEGATIVE_INFINITY;
                for(int j=-3;j<=3;j++) for(int i=-3;i<=3;i++) {
                    var s=model.column(cx+i*6,cz+j*6);
                    if(Double.isFinite(s.water())||s.channelDistance()<4||s.height()<=sea+6) continue;
                    if(s.height()>bestH) {bestH=s.height();bestX=cx+i*6+.5;bestZ=cz+j*6+.5;}
                }
                if(bestH==Double.NEGATIVE_INFINITY) {if(k==wanted*TRIES-1) refused[1]++;continue;}
                int cell=grid.cellAt(bestX,bestZ),face=grid.face(cell);
                // The coarse cell as well as the column: on a small island shield the column can stand dry over a cell whose
                // mean is the sea, and the tube's whole course reads the coarse ground.
                // And on the basaltic volcano's own lava pile: a pick out on a lava field's margin can fall between its sheets, and
                // one on a shield's foot can stand on a neighbouring stratovolcano's andesite.
                if(model.height(cell)<=sea+6||model.volcanoes.rock(cell)!=2) {if(k==wanted*TRIES-1) refused[1]++;continue;}
                if(!inside(face,bestX,bestZ,MARGIN+MIN_TRUNK)) {refused[0]++;continue;}
                boolean near=false;
                for(var o:found) if(o.face==face&&Math.hypot(o.x-bestX,o.z-bestZ)<SPACING) {near=true;break;}
                if(near) {refused[2]++;continue;}
                long seed=Noise.mix(model.seed^SALT^(e.id()*31L+k)*0x9E3779B97F4A7C15L);
                found.add(new Network(this,found.size(),face,cell,bestX,bestZ,bestH,model.age(cell),e.youth(),shield?Source.PLUME:Source.RIFT,seed,e.id(),
                        e.youth()>=ACTIVE_YOUTH&&VolcanoClock.activity(e.kind(),e.youth())==VolcanoClock.Activity.ACTIVE));
                placed++;
            }
        }
        networks=List.copyOf(found);
        var building=new HashMap<Long,List<Integer>>();
        for(var n:networks)
            for(int bz=Math.floorDiv(n.boundMinZ,COARSE);bz<=Math.floorDiv(n.boundMaxZ,COARSE);bz++)
                for(int bx=Math.floorDiv(n.boundMinX,COARSE);bx<=Math.floorDiv(n.boundMaxX,COARSE);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(n.id);
        var bins=new HashMap<Long,int[]>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        coarse=bins;
        int[] sources=new int[Source.values().length];
        for(var n:networks) sources[n.source.ordinal()]++;
        siting=String.format(Locale.ROOT,"%d vents on %d young basaltic volcanoes: %d volcanoes, %d of them shields or lava fields, %d young; "
                        +"%d shields, %d lava fields; sources rift %d, plume %d; refused %d at a face edge, %d with no dry flank, %d too near another vent",
                networks.size(),young,model.volcanoes.edifices().size(),shields+fields,young,shields,fields,sources[0],sources[1],refused[0],refused[1],refused[2]);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}
    /** Whether a block position lies on the face at least {@code margin} blocks from its edges. */
    boolean inside(int face,double x,double z,double margin) {
        var p=grid.facePoint(x,z);
        if(p.face()!=face) return false;
        double lx=(p.u()+1)*side*.5,lz=(p.v()+1)*side*.5;
        return lx>=margin&&lz>=margin&&lx<=side-margin&&lz<=side-margin;
    }
    /** Where a course must stop: water across or ahead of it (standing or running water the generator fills, the bed of a
     *  channel even where it runs dry, or ground at the waterline), a cave river, or the face margin. A dry gully's banks
     *  are only ground: a flow buries them. */
    LavaFlow.Stop stopper(int face) {
        var caves=model.caveRivers();
        return (x,z,h)->{
            if(!inside(face,x,z,MARGIN)) return FACE;
            double cx=Math.cos(h),cz=Math.sin(h);
            for(int k=-1;k<=2;k++) {
                double px=k==2?x+cx*8:x-cz*k*LATERAL,pz=k==2?z+cz*8:z+cx*k*LATERAL;
                var s=model.column((int)Math.floor(px),(int)Math.floor(pz));
                if(Double.isFinite(s.water())||s.channelDistance()<1.5||s.height()<=sea+1) return WATER;
            }
            var cave=caves.column((int)Math.floor(x),(int)Math.floor(z));
            if(cave!=null&&cave.carves()) return CAVE;
            return 0;
        };
    }

    public List<Network> networks() {return networks;}
    /** How the vents were sited, without tracing any network. */
    public String siting() {return siting;}

    /** The networks whose bounds reach a box, traced. */
    private List<Network> near(int x0,int z0,int x1,int z1) {
        if(networks.isEmpty()) return List.of();
        List<Network> out=null;
        for(int bz=Math.floorDiv(z0,COARSE);bz<=Math.floorDiv(z1,COARSE);bz++)
            for(int bx=Math.floorDiv(x0,COARSE);bx<=Math.floorDiv(x1,COARSE);bx++) {
                int[] ids=coarse.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    var n=networks.get(id);
                    if(n.boundMaxX<x0||n.boundMinX>x1||n.boundMaxZ<z0||n.boundMinZ>z1) continue;
                    var b=n.built();
                    if(b.maxX<x0||b.minX>x1||b.maxZ<z0||b.minZ>z1) continue;
                    if(out==null) out=new ArrayList<>(2);
                    if(!out.contains(n)) out.add(n);
                }
            }
        return out==null?List.of():out;
    }

    /** Every cavity in one block column, over the given networks, with skylights and windows applied. */
    List<Cut> cuts(List<Network> nets,int bx,int bz) {
        List<Cut> out=null;
        for(var n:nets) {
            var b=n.built();
            if(bx<b.minX||bx>b.maxX||bz<b.minZ||bz>b.maxZ) continue;
            int[] entries=b.bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
            if(entries==null) continue;
            int tubes=b.tubes.size();
            double[] best=new double[tubes],bs=new double[tubes],bt=new double[tubes];boolean[] past=new boolean[tubes];
            Arrays.fill(best,Double.POSITIVE_INFINITY);
            double px=bx+.5,pz=bz+.5;
            for(int e:entries) {
                var t=b.tubes.get(e>>>16);int j=e&0xFFFF;
                double ax=t.x[j],az=t.z[j],ex=t.x[j+1]-ax,ez=t.z[j+1]-az,len2=ex*ex+ez*ez;
                if(len2<1e-9) continue;
                double raw=((px-ax)*ex+(pz-az)*ez)/len2,u=Noise.clamp(raw,0,1);
                double qx=ax+u*ex-px,qz=az+u*ez-pz,d=qx*qx+qz*qz;
                if(d<best[t.index]) {
                    double len=Math.sqrt(len2);
                    best[t.index]=d;bs[t.index]=t.s[j]+u*(t.s[j+1]-t.s[j]);bt[t.index]=(ex*(pz-az)-ez*(px-ax))/len;
                    past[t.index]=j==0&&raw<0||j==t.x.length-2&&raw>1;
                }
            }
            Cut[] mine=null;
            for(int k=0;k<tubes;k++) {
                if(best[k]==Double.POSITIVE_INFINITY||past[k]) continue;
                var cut=new Cut();
                if(!b.tubes.get(k).cavity(n,bs[k],bt[k],bx,bz,cut)) continue;
                // The bore keeps its least rock under this column's own ground, whatever the ground across its vertex said: a
                // gully between two samples would otherwise open a slot to the sky that no skylight made.
                int cap=model.column(bx,bz).top(model.config.seaLevel())-ROOF_MIN;
                if(cut.hi>cap) {cut.hi=cap;cut.rubble=Math.min(cut.rubble,cap+1);if(cut.hi<cut.lo) continue;}
                if(mine==null) mine=new Cut[tubes];
                mine[k]=cut;
            }
            if(mine==null) continue;
            for(var sky:b.skylights) {
                var cut=mine[sky.tube()];
                if(cut==null) continue;
                double reach=sky.reach(bx,bz,1,1);
                if(reach<1) {
                    cut.sky=model.column(bx,bz).top(model.config.seaLevel())+5;
                    cut.green|=sky.green();
                }
                if(sky.green()&&reach>=1&&reach<1+3/Math.max(1.5,sky.across())) cut.roots=true;
                double heap=sky.reach(bx,bz,1.8,1.25);
                if(heap<1) {
                    double noise=.7*Noise.value(sky.seed()^0x4EA9L,bx/2.1,0,bz/2.1);
                    int top=cut.mainFloor+(int)Math.round(sky.mound()*Math.pow(1-heap*heap,.8)+noise);
                    cut.rubble=Math.max(cut.rubble,Math.min(top,cut.sky>cut.hi?cut.hi+1:cut.hi-1));
                }
            }
            for(var w:b.windows) {
                var lower=mine[w.lower()];var upper=mine[w.upper()];
                if(lower!=null&&upper!=null&&w.inside(bx,bz)&&upper.lo>lower.hi) lower.hi=upper.lo-1;
            }
            for(var cut:mine) if(cut!=null) {if(out==null) out=new ArrayList<>(2);out.add(cut);}
        }
        return out==null?List.of():out;
    }

    // ---- Per chunk ----
    /** One chunk's codes, from its minimum block corner. */
    public static final class Codes {
        public final int minX,minZ,minY,maxY;
        final byte[] codes;
        Codes(int minX,int minZ,int minY,int maxY,byte[] codes) {this.minX=minX;this.minZ=minZ;this.minY=minY;this.maxY=maxY;this.codes=codes;}
        public boolean empty() {return codes==null;}
        public Block at(int bx,int y,int bz) {
            if(codes==null||y<minY||y>maxY) return Block.KEEP;
            int x=bx-minX,z=bz-minZ;
            if(x<0||z<0||x>15||z>15) return Block.KEEP;
            return CODES[codes[((y-minY)*16+z)*16+x]];
        }
    }
    private final Map<Long,Codes> chunks=new ConcurrentHashMap<>();
    /** Whether any tube lays a block in the chunk whose north-west block is (minX, minZ). */
    public boolean touches(int minX,int minZ) {return !codes(minX,minZ).empty();}
    /** The codes of the chunk whose north-west block is (minX, minZ), resolved once. */
    public Codes codes(int minX,int minZ) {
        long k=key(Math.floorDiv(minX,16),Math.floorDiv(minZ,16));
        var held=chunks.get(k);
        if(held!=null) return held;
        // Bounded: a pure function of position, so eviction costs a rebuild and never a different answer.
        if(chunks.size()>1024) chunks.clear();
        var built=resolve(minX,minZ);
        chunks.put(k,built);
        return built;
    }
    /** The codes of the sixteen by sixteen columns from (minX, minZ), which need not be a chunk's corner. */
    Codes resolve(int minX,int minZ) {
        final int m=SHELL,g=16+2*m;
        var nets=near(minX-m,minZ-m,minX+15+m,minZ+15+m);
        if(nets.isEmpty()) return new Codes(minX,minZ,0,-1,null);
        @SuppressWarnings("unchecked") List<Cut>[] columns=new List[g*g];
        int[] rims=new int[2*g*g];
        int lowY=Integer.MAX_VALUE,highY=Integer.MIN_VALUE;
        for(int z=0;z<g;z++) for(int x=0;x<g;x++) {
            var list=cuts(nets,minX-m+x,minZ-m+z);
            columns[z*g+x]=list;
            for(var c:list) {lowY=Math.min(lowY,c.lo);highY=Math.max(highY,Math.max(c.hi,c.sky));}
            rim(nets,minX-m+x,minZ-m+z,rims,2*(z*g+x));
            if(rims[2*(z*g+x)]<=rims[2*(z*g+x)+1]) {lowY=Math.min(lowY,rims[2*(z*g+x)]);highY=Math.max(highY,rims[2*(z*g+x)+1]);}
        }
        if(lowY==Integer.MAX_VALUE) return new Codes(minX,minZ,0,-1,null);
        int minY=lowY-m-1,maxY=highY+m+1,ny=maxY-minY+1;
        // 0 rock, 1 the tube's air, 2 rubble, 3 a skylight's air over the bore.
        byte[] open=new byte[g*g*ny];
        for(int z=0;z<g;z++) for(int x=0;x<g;x++) {
            var list=columns[z*g+x];
            for(var c:list) {
                for(int y=c.lo;y<=c.hi;y++) {int i=((y-minY)*g+z)*g+x;if(open[i]==0) open[i]=1;}
                if(c.sky>c.hi) for(int y=c.hi+1;y<=c.sky;y++) {int i=((y-minY)*g+z)*g+x;if(open[i]==0) open[i]=3;}
            }
            for(int y=rims[2*(z*g+x)];y<=rims[2*(z*g+x)+1];y++) {int i=((y-minY)*g+z)*g+x;if(open[i]==0) open[i]=3;}
            // Rubble over air: a heap stands whatever bore it lies in.
            for(var c:list) for(int y=c.lo;y<c.rubble;y++) open[((y-minY)*g+z)*g+x]=2;
        }
        // Rock within SHELL of anything opened, by three passes of a one-dimensional dilation.
        boolean[] near=new boolean[open.length],pass=new boolean[open.length];
        for(int i=0;i<open.length;i++) near[i]=open[i]!=0;
        for(int axis=0;axis<3;axis++) {
            System.arraycopy(near,0,pass,0,near.length);
            int stride=axis==0?1:axis==1?g:g*g,count=axis==2?ny:g;
            for(int y=0;y<ny;y++) for(int z=0;z<g;z++) for(int x=0;x<g;x++) {
                int i=(y*g+z)*g+x,at=axis==0?x:axis==1?z:y;
                if(!pass[i]) continue;
                for(int d=-m;d<=m;d++) {int o=at+d;if(o>=0&&o<count) near[i+d*stride]=true;}
            }
        }
        // VO-21. The lava of an active tube's ponds: the lowest air of a pond column, unless a heap of rubble fills it.
        boolean[] lava=new boolean[open.length];
        for(int z=0;z<g;z++) for(int x=0;x<g;x++)
            for(var c:columns[z*g+x]) if(c.lava&&c.rubble<=c.lo&&c.hi>=c.lo) {int i=((c.lo-minY)*g+z)*g+x;if(open[i]==1) lava[i]=true;}
        long planet=model.seed;
        byte[] codes=new byte[256*ny];
        for(int y=0;y<ny;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int gx=x+m,gz=z+m,i=(y*g+gz)*g+gx,bx=minX+x,bz=minZ+z,by=minY+y;
            byte v=open[i];
            Block code;
            if(v==1||v==3) {
                code=Block.AIR;
                byte above=y+1<ny?open[i+g*g]:0,below=y>0?open[i-g*g]:0;
                var cut=cutAt(columns[gz*g+gx],by);
                boolean young=cut!=null&&cut.network.young();
                // VO-21. Whatever else is open beside or under a lava source (another tube's bore running alongside) is rock too.
                if(lava[i]) code=Block.LAVA;
                else if(lava[i-1]||lava[i+1]||lava[i-g]||lava[i+g]||above!=0&&lava[i+g*g]) code=Block.CHANNEL;
                else if(v==1&&above==0) {
                    if(cut!=null&&cut.roots&&cut.sky<cut.hi&&hash(planet^0x2007L,bx,by,bz)<.4) code=Block.ROOTS;
                    else if(below==1&&lavacicle(planet,bx,by,bz,young)) code=Block.LAVACICLE_DOWN;
                } else if(below==0||below==2) {
                    if(v==3||cut!=null&&cut.sky>cut.hi) {
                        if(below==2&&cut!=null&&cut.green&&hash(planet^0xFE77L,bx,by,bz)<.35) code=Block.FERN;
                    } else if(above==1) {
                        // A drip cone under a lavacicle, with at least a block of air between the two.
                        int roof=y+1;
                        while(roof<ny&&open[i+(roof-y)*g*g]==1) roof++;
                        if(roof<ny&&open[i+(roof-y)*g*g]==0&&roof-y>=3&&lavacicle(planet,bx,minY+roof-1,bz,young)&&hash(planet^0xD219L,bx,minY+roof,bz)<.45)
                            code=Block.LAVACICLE_UP;
                    }
                }
            } else if(v==2) {
                byte above=y+1<ny?open[i+g*g]:0;
                var cut=cutAt(columns[gz*g+gx],by);
                code=above!=0&&cut!=null&&cut.green&&cut.sky>cut.hi?Block.MOSS:Block.RUBBLE;
            } else if(near[i]) {
                byte above=y+1<ny?open[i+g*g]:0;
                // The rock round a lava source (sides and under it) is laid whatever was there: no free cell beside lava.
                boolean sealed=lava[i-1]||lava[i+1]||lava[i-g]||lava[i+g]||y+1<ny&&lava[i+g*g];
                boolean lining=above==1||(y>0&&open[i-g*g]==1)||open[i-1]==1||open[i+1]==1||open[i-g]==1||open[i+g]==1;
                if(sealed) code=Block.CHANNEL;
                else if(above==1) code=floor(columns[gz*g+gx],planet,bx,by+1,bz);
                else code=lining?Block.LINING:Block.SHELL;
            } else code=Block.KEEP;
            codes[(y*16+z)*16+x]=(byte)code.ordinal();
        }
        return new Codes(minX,minZ,minY,maxY,codes);
    }
    /** A skylight's slumped rim over one column, into {@code out[at]} (lowest block opened) and {@code out[at+1]} (highest):
     *  round every opening the ground has slumped in toward the hole, two blocks deep at the rim of the shaft and fading to the
     *  turf alone RIM blocks out, so an opening is a hollow with a lip rather than a hole punched through the turf. Nothing
     *  where the column is not by a skylight (lowest above highest). */
    private void rim(List<Network> nets,int bx,int bz,int[] out,int at) {
        out[at]=Integer.MAX_VALUE;out[at+1]=Integer.MIN_VALUE;
        double deepest=0;
        for(var n:nets) {
            var b=n.built();
            for(var sky:b.skylights) {
                if(Math.abs(bx+.5-sky.x())>sky.along()+RIM+2||Math.abs(bz+.5-sky.z())>sky.along()+RIM+2) continue;
                double reach=sky.reach(bx,bz,1,1);
                double share=RIM/Math.max(1.3,sky.across());
                if(reach<1||reach>=1+share) continue;
                deepest=Math.max(deepest,2.5*(1-(reach-1)/share));
            }
        }
        if(deepest<1) return;
        int ground=model.column(bx,bz).top(model.config.seaLevel());
        out[at]=ground-(int)Math.floor(deepest)+1;out[at+1]=ground+4;
    }
    private static Cut cutAt(List<Cut> list,int y) {
        for(var c:list) if(y>=c.lo&&y<=Math.max(c.hi,c.sky)) return c;
        return null;
    }
    static double hash(long seed,int x,int y,int z) {
        return Noise.unit(seed^x*0x9E3779B97F4A7C15L^y*0x632BE59BD9B4E019L^z*0x85157AF5D66D8415L);
    }
    /** Whether a lavacicle hangs in the air block at (x, y, z) under a roof: remelted glaze drips in patches. */
    static boolean lavacicle(long planet,int x,int y,int z) {return lavacicle(planet,x,y,z,false);}
    /** VO-21. In a young tube (the lava has barely drained, and its roof is still dripping) the density is 1 per 8 to 15 m2 of
     *  ceiling, the patch deciding where in that range: {@link #YOUNG_DENSITY_MIN} to {@link #YOUNG_DENSITY_MAX}. */
    static boolean lavacicle(long planet,int x,int y,int z,boolean young) {
        double patch=.5+.5*Noise.value(planet^0x1AC1L,x/6.5,y/5.0,z/6.5);
        if(young) return hash(planet^0x1AC2L,x,y,z)<YOUNG_DENSITY_MIN+(YOUNG_DENSITY_MAX-YOUNG_DENSITY_MIN)*Noise.clamp(patch,0,1);
        return hash(planet^0x1AC2L,x,y,z)<.02+.16*patch*patch*patch;
    }
    /** Whether the lining at a block is black glaze (blackstone) rather than the basalt it coats: in patches, as a tube's glaze
     *  spalls. The generator and the report read the same answer. */
    public static boolean glaze(long planet,int x,int y,int z) {return Noise.value(planet^0x61A2EL,x/4.0,y/3.0,z/4.0)>-.1;}
    /** Which block of breakdown lies at a rubble block: 0-2 basalt along x, y or z, 3 blackstone glaze, 4 tuff (the spatter and
     *  ash the flow's top carried). */
    public static int rubble(long planet,int x,int y,int z) {
        double r=hash(planet^0x4B81L,x,y,z);
        return r<.25?3:r<.37?4:r<.58?0:r<.8?1:2;
    }
    /** The floor block under a cavity's lowest air at y: a bench's smooth top, still-hot cracks near a young vent, or the
     *  flow floor, smooth and ropy by stretch with its ropes laid across the flow and bowed downstream. */
    private static Block floor(List<Cut> list,long planet,int bx,int y,int bz) {
        Cut cut=null;
        for(var c:list) if(c.lo==y||c.rubble==y&&c.rubble>c.lo) {cut=c;break;}
        if(cut==null) for(var c:list) if(y>=c.lo&&y<=c.hi) {cut=c;break;}
        if(cut==null) return Block.FLOOR;
        if(cut.bench&&y>cut.mainFloor) return Block.BENCH;
        var t=cut.tube;
        if(cut.network.age<STILL_HOT&&t.kind==Kind.TRUNK&&cut.s<48&&hash(planet^0x3A6AL,bx,y,bz)<.06) return Block.MAGMA;
        double stretch=Noise.value(t.seed^0x9091L,cut.s/70,0,0);
        if(stretch<-.1) return Block.FLOOR;
        double lambda=2.6+.8*Noise.value(t.seed^0x9092L,cut.s/40,0,0);
        double phase=(cut.s+1.4*cut.u*cut.u/Math.max(1,cut.w))/lambda+.35*Noise.value(t.seed^0x9093L,bx/3.0,0,bz/3.0);
        if(phase-Math.floor(phase)>.4) return Block.FLOOR;
        double[] tan=t.tangent(cut.s);
        return Math.abs(tan[0])>=Math.abs(tan[1])?Block.ROPE_Z:Block.ROPE_X;
    }

    // ---- Column queries ----
    private record ColumnHit(long key,List<Cut> cuts) {}
    private final ColumnHit[] columnCache=new ColumnHit[4096];
    private List<Cut> column(int bx,int bz) {
        long key=(long)bx<<32^(bz&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(key^0x7A7EL)&4095);
        var held=columnCache[slot];
        if(held!=null&&held.key()==key) return held.cuts();
        var cuts=cuts(near(bx,bz,bx,bz),bx,bz);
        columnCache[slot]=new ColumnHit(key,cuts);
        return cuts;
    }
    /** The biome claim at a block (a quart's centre): the tube's air over its rubble, at least {@link #CLAIM_DEPTH} under the
     *  column's own ground, so a quart holding the surface is never claimed and a skylight's shaft stays the surface's. */
    public boolean claims(int bx,int y,int bz) {
        if(networks.isEmpty()) return false;
        var cuts=column(bx,bz);
        if(cuts.isEmpty()) return false;
        if(y>model.column(bx,bz).top(model.config.seaLevel())-CLAIM_DEPTH) return false;
        for(var c:cuts) if(y>=c.rubble&&y<=c.hi) return true;
        return false;
    }
    /** Whether the block is inside a tube's cavity (air or rubble, not a skylight's shaft), for tests and reports. */
    public boolean cavity(int bx,int y,int bz) {
        for(var c:column(bx,bz)) if(y>=c.lo&&y<=c.hi) return true;
        return false;
    }
    /** The kind of the first tube open in a column, or null: for reports. */
    public Kind cavityKind(int bx,int bz) {
        var cuts=column(bx,bz);
        return cuts.isEmpty()?null:cuts.getFirst().tube.kind;
    }
    /** Whether a skylight opens the column to the sky: for reports. */
    public boolean skyAt(int bx,int bz) {
        for(var c:column(bx,bz)) if(c.sky>c.hi) return true;
        return false;
    }
    /** {lowest open block, highest block under the roof} over a column's cavities, or null: for reports. */
    public int[] span(int bx,int bz) {
        var cuts=column(bx,bz);
        if(cuts.isEmpty()) return null;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var c:cuts) {lo=Math.min(lo,c.lo);hi=Math.max(hi,c.hi);}
        return new int[]{lo,hi};
    }
    /** Daylight reaching a point in a tube through its skylights, 0 to about 1: full under an opening, falling off along the
     *  bore away from one. For the report's interior views. */
    public double daylight(double x,double y,double z) {
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        for(var c:column(bx,bz)) if(c.sky>c.hi&&y>=c.lo-1) return 1.1;
        double light=0;
        for(var n:near(bx-16,bz-16,bx+16,bz+16)) for(var sky:n.skylights()) {
            double d=Math.hypot(sky.x()-x,sky.z()-z),reach=sky.along()+3;
            if(d<reach*4) light+=.8*Math.exp(-(d/reach)*(d/reach));
        }
        return Math.min(1,light);
    }
    /** An audit of one network's cavity over the model's columns, for the census and its test: {cavity columns, columns whose
     *  bore reaches within a block of the ground away from any skylight (a roof broken through by accident), columns with
     *  water the generator fills over a bore, skylights whose middle column is open from the bore to the sky, the mean cosine
     *  between each trunk and branch vertex's heading and LavaFlow's fall line, weighted by how steep the fall is and over
     *  ground at least SLOPED steep, times 1000 (1000 where no ground is)}. */
    public long[] audit(Network n) {
        var seen=new HashSet<Long>();long columns=0,broken=0,wet=0,open=0;
        for(var t:n.tubes()) for(int i=0;i<t.x.length;i++) {
            double w=t.half[i]+1,nx=-Math.sin(t.heading[i]),nz=Math.cos(t.heading[i]);
            for(double k=-w;k<=w;k+=.7) {
                int bx=(int)Math.floor(t.x[i]+nx*k),bz=(int)Math.floor(t.z[i]+nz*k);
                if(!seen.add(key(bx,bz))) continue;
                var cuts=column(bx,bz);
                if(cuts.isEmpty()) continue;
                columns++;
                var s=model.column(bx,bz);
                int top=Integer.MIN_VALUE;boolean sky=false;
                for(var c:cuts) {top=Math.max(top,c.hi);sky|=c.sky>c.hi;}
                if(!sky&&top>=s.top(model.config.seaLevel())-1) broken++;
                if(Double.isFinite(s.water())&&s.water()>s.height()) wet++;
            }
        }
        for(var sky:n.skylights()) {
            int bx=(int)Math.floor(sky.x()),bz=(int)Math.floor(sky.z());
            for(var c:column(bx,bz)) if(c.sky>c.hi&&c.sky>model.column(bx,bz).height()) {open++;break;}
        }
        double cos=0,weight=0;
        for(var t:n.tubes()) {
            if(t.kind!=Kind.TRUNK&&t.kind!=Kind.BRANCH) continue;
            for(int i=0;i<t.x.length;i+=2) {
                var fall=LavaFlow.downslope(model,t.x[i],t.z[i]);
                if(fall[2]<SLOPED) continue;
                cos+=fall[2]*(Math.cos(t.heading[i])*fall[0]+Math.sin(t.heading[i])*fall[1]);weight+=fall[2];
            }
        }
        return new long[]{columns,broken,wet,open,weight==0?1000:Math.round(1000*cos/weight)};
    }
    /** The code at one block, through its chunk. */
    public Block code(int bx,int y,int bz) {return codes(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16).at(bx,y,bz);}
}
