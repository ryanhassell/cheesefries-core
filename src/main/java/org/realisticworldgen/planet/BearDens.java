package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * Brown-bear dens: dug hollows in forested and mountain hillsides in cold-temperate and boreal country (BEAR-DENS 3).
 *
 * <p>Pure model, nothing calls it from generation yet. A den is a list of swept segments, rooms, boxes, pools, a vent shaft
 * and a rubble mound, sited deterministically from the model seed on a 448-block candidate grid. {@link Den#code} answers
 * for any block, so every chunk carves its own slice of a den and seams are safe by construction; objects that must be whole
 * (the bed alcove with its bed head, the nook, the seep pool, the hall lake) lie wholly inside one chunk.</p>
 *
 * <p>Layout, per den: MOUTH, VESTIBULE, BEND, MIDDEN side room, LIVING CHAMBER (flat floor, within 40 blocks of path from the
 * mouth) with a BED ALCOVE (a 1-wide head pocket (BED_HEAD), so the bed cell has three host walls) and a CUB NOOK; LONG and
 * GREAT dens go on through a SQUEEZE, a COLLAPSE with a rubble mound and an UPPER VENT, and a SEEP POOL; GREAT dens add
 * 2 or 3 deep zones (root hall, frost reach, still hall, dripstone gallery), side leads and sometimes a back entrance.</p>
 */
public final class BearDens {
    public static final int CELL=280,LATTICE=7,STEP=40,COVER=3,CLAIM_DEPTH=12,BED_MAX=40,BIN=64,FLOOR_ABOVE_SEA=8;
    public static final double ACCEPT=1.0,SLOPE_MIN=.7,SLOPE_MAX=1.5;
    /** The bear spawn rule of fabric.mob.MobSpawns (BEAR_WET, BEAR_COLDEST, BEAR_WARMEST), copied because planet code cannot import fabric. */
    public static final double BEAR_WET=.40,BEAR_COLDEST=Freezing.MOVING_WATER,BEAR_WARMEST=.25;
    public static final double MEAN_MIN_C=-8,MEAN_MAX_C=9,FROST_MEAN_C=2,SIZE_SMALL=.40,SIZE_LONG=.25;
    /** The lattice score of a mouth rewards a slope near {@code SCORE_SLOPE_TARGET} with weight {@code SCORE_SLOPE_WEIGHT} (BD-17 promoted these literals, values unchanged). */
    public static final double SCORE_SLOPE_TARGET=1.1,SCORE_SLOPE_WEIGHT=1.5;
    private static final long SALT=0x4245_4152_4445_4eL;
    private static final double LAPSE_C_PER_BLOCK=.09,TURN=Math.toRadians(25),CONE=Math.toRadians(70);

    public enum Size {
        SMALL(40,80),LONG(120,250),GREAT(255,600);
        public final int minPath,maxPath;
        Size(int a,int b){minPath=a;maxPath=b;}
    }
    /** What a den does to one block. KEEP leaves the host rock. The solid codes are placed, the open ones are carved. */
    public enum Code {
        KEEP(0),AIR(1),TRAIL(3),BEDDING(8),BED_HEAD(9),NOOK(7),WATER(6),RIM(5),RUBBLE(4),VENT(2);
        final int rank;
        Code(int r){rank=r;}
        public boolean open(){return this==AIR||this==VENT;}
        public boolean solid(){return this==TRAIL||this==BEDDING||this==BED_HEAD||this==NOOK||this==RIM||this==RUBBLE;}
    }
    public enum Part {
        NONE,MOUTH,VESTIBULE,BEND,MIDDEN,CHAMBER,ALCOVE,NOOK,PASSAGE,SQUEEZE,COLLAPSE,VENT,SEEP,ROOT_HALL,FROST_REACH,
        STILL_HALL,DRIPSTONE_GALLERY,LEAD,BACK_ENTRANCE
    }
    /** The deep zones, each a volume that claims its own cave biome (3.3). NONE is the den's ordinary void. */
    public enum Zone {NONE,ROOT,FROST,STILL,DRIPSTONE}
    /** Why a candidate was turned away: the census counts these. */
    public enum Reject {
        OCEAN,WATER,DRY,COLD,WARM,SEASONLESS,FLAT,STEEP,ICE,VOLCANIC,RIVER_LOW,LOW,COVER,CAVE,FOOTPRINT,LAYOUT,SHORT,ZONES,SPACING,CHANCE
    }

    /** What the siting rules read at a candidate mouth. */
    public record Facts(double height,int sea,boolean wetColumn,boolean wetNear,double moisture,double temperature,double meanC,
                        boolean seasonless,double slope,boolean icy,boolean volcanic,double riverDrop) {}

    /** Every rule of 3.1 that needs only a sample, in a fixed order; null when the candidate passes. */
    public static Reject siteRule(Facts f) {
        if(f.height<=f.sea||f.wetColumn)return Reject.OCEAN;
        if(f.icy)return Reject.ICE;
        if(f.volcanic)return Reject.VOLCANIC;
        if(f.seasonless)return Reject.SEASONLESS;
        if(f.moisture<BEAR_WET)return Reject.DRY;
        if(f.temperature<=BEAR_COLDEST||f.meanC<MEAN_MIN_C)return Reject.COLD;
        if(f.temperature>BEAR_WARMEST||f.meanC>MEAN_MAX_C)return Reject.WARM;
        if(f.slope<SLOPE_MIN)return Reject.FLAT;
        if(f.slope>SLOPE_MAX)return Reject.STEEP;
        if(f.wetNear)return Reject.WATER;
        if(f.height<f.sea+FLOOR_ABOVE_SEA+2)return Reject.LOW;
        if(f.riverDrop<6)return Reject.RIVER_LOW;
        return null;
    }

    /** The ground the skeleton is built against: the model in production, a synthetic hill in tests. */
    public interface Terrain {
        int sea();
        /** The top solid block of the column. */
        int ground(int x,int z);
        /** Ocean, lake or river water in or beside the column. */
        boolean wet(int x,int z);
        /** Whether the block box lies wholly inside the planet's playable layout. */
        boolean inside(int minX,int minZ,int maxX,int maxZ);
        /** Whether any other cave system touches the chunk. */
        boolean otherCave(int chunkX,int chunkZ);
        boolean carbonate(int x,int y,int z);
        boolean forest(int x,int z);
        /** Annual mean air temperature at the ground of the column, degrees C. */
        double meanC(int x,int z);
    }

    // ------------------------------------------------------------------------------------------------ shapes
    private static final Code[] CODES=Code.values();private static final Part[] PARTS=Part.values();private static final Zone[] ZONES=Zone.values();
    private static int pack(Code c,Part p,Zone z){return c.ordinal()|p.ordinal()<<4|z.ordinal()<<10;}
    private static long wob(int x,int y,int z,long salt){return Noise.mix(salt^x*0x9E3779B97F4A7C15L^(long)z*0xC2B2AE3D27D4EB4FL^(long)y*0x165667B19E3779F9L);}

    private abstract static class Shape {
        final int minX,maxX,minY,maxY,minZ,maxZ;final Part part;final Zone zone;
        Shape(Part part,Zone zone,int minX,int maxX,int minY,int maxY,int minZ,int maxZ) {
            this.part=part;this.zone=zone;this.minX=minX;this.maxX=maxX;this.minY=minY;this.maxY=maxY;this.minZ=minZ;this.maxZ=maxZ;
        }
        abstract int eval(int x,int y,int z);
        abstract String sig();
        final boolean in(int x,int y,int z){return x>=minX&&x<=maxX&&y>=minY&&y<=maxY&&z>=minZ&&z<=maxZ;}
    }

    /** A swept passage from (x0,z0,f0) to (x1,z1,f1): a floor layer at f and air above it. Positions are cell centres. */
    private static final class Seg extends Shape {
        final double x0,z0,x1,z1,f0,f1,w,h,pStart;final boolean bear;final long salt;
        Seg(Part part,Zone zone,boolean bear,double x0,double z0,double f0,double x1,double z1,double f1,double w,double h,double pStart,long salt) {
            super(part,zone,(int)Math.floor(Math.min(x0,x1)-lim(w)-1.6),(int)Math.ceil(Math.max(x0,x1)+lim(w)+1.6),
                    (int)Math.floor(Math.min(f0,f1))-1,(int)Math.ceil(Math.max(f0,f1)+h)+1,
                    (int)Math.floor(Math.min(z0,z1)-lim(w)-1.6),(int)Math.ceil(Math.max(z0,z1)+lim(w)+1.6));
            this.x0=x0;this.z0=z0;this.x1=x1;this.z1=z1;this.f0=f0;this.f1=f1;this.w=w;this.h=h;this.pStart=pStart;this.bear=bear;this.salt=salt;
        }
        static double lim(double w){return Math.max(w/2,.9);}
        double length(){return Math.hypot(x1-x0,z1-z0);}
        @Override int eval(int x,int y,int z) {
            double cx=x+.5,cz=z+.5,dx=x1-x0,dz=z1-z0,len2=dx*dx+dz*dz;
            double t=len2<1e-9?0:Math.clamp(((cx-x0)*dx+(cz-z0)*dz)/len2,0,1);
            double d=Math.hypot(cx-(x0+dx*t),cz-(z0+dz*t)),limit=lim(w);
            // A wall that wobbles only ever widens, so a 1-wide squeeze stays face-connected on a diagonal.
            if(!bear&&w>=2)limit+=.6*((wob(x,0,z,salt)>>>40&255)/255.0);
            if(d>limit)return 0;
            int fl=(int)Math.round(f0+(f1-f0)*t);
            if(y==fl)return bear&&d<=.5?pack(Code.TRAIL,part,zone):0;
            double reach=w/2+.5,k=Math.max(0,1-d/reach*d/reach);
            // The bear's corridor rounds its roof UP: a 2x2 bear straddling a floor step needs three clear above the higher floor beside the wall too (BD-8 census, 4 of 67 MEDIUM dens stuck at the bend).
            double rf=h*Math.sqrt(k);
            int roof=Math.max(1,bear?(int)Math.ceil(rf-1e-9):(int)Math.round(rf));
            return y>fl&&y<=fl+roof?pack(Code.AIR,part,zone):0;
        }
        @Override String sig(){return String.format(Locale.ROOT,"S%s%s%b|%.2f,%.2f,%.1f>%.2f,%.2f,%.1f|%.1f,%.1f",part,zone,bear,x0,z0,f0,x1,z1,f1,w,h);}
    }

    /** An oriented flat-floored room: an irregular ellipse of radii (rx along the heading, rz across) under a domed roof. */
    private static final class Room extends Shape {
        final double x,z,rx,rz,heading,h,phase;final int floor;final boolean bear;final double cos,sin;
        Room(Part part,Zone zone,boolean bear,double x,double z,int floor,double rx,double rz,double heading,double h,double phase) {
            super(part,zone,(int)Math.floor(x-Math.max(rx,rz)*1.25)-1,(int)Math.ceil(x+Math.max(rx,rz)*1.25)+1,floor-1,floor+(int)Math.ceil(h)+1,
                    (int)Math.floor(z-Math.max(rx,rz)*1.25)-1,(int)Math.ceil(z+Math.max(rx,rz)*1.25)+1);
            this.x=x;this.z=z;this.rx=rx;this.rz=rz;this.heading=heading;this.h=h;this.phase=phase;this.floor=floor;this.bear=bear;
            cos=Math.cos(heading);sin=Math.sin(heading);
        }
        /** Clear height of the column (number of air cells over the floor), 0 outside. */
        int clear(int bx,int bz) {
            double cx=bx+.5-x,cz=bz+.5-z,u=cx*cos+cz*sin,v=-cx*sin+cz*cos;
            double rho=Math.hypot(u/rx,v/rz),a=Math.atan2(v/rz,u/rx);
            rho/=1+.07*Math.sin(3*a+phase)+.045*Math.sin(5*a-phase*.7);
            if(rho>=1)return 0;
            return (int)Math.round(h*Math.sqrt(1-rho*rho));
        }
        @Override int eval(int bx,int y,int bz) {
            int c=clear(bx,bz);
            return c>=1&&y>floor&&y<=floor+c?pack(Code.AIR,part,zone):0;
        }
        @Override String sig(){return String.format(Locale.ROOT,"R%s%s%b|%.2f,%.2f,%d|%.1f,%.1f,%.2f,%.1f",part,zone,bear,x,z,floor,rx,rz,heading,h);}
    }

    /** An axis-aligned block of cells: air over a floor layer that carries a code (the bed, the bed head, the nook). */
    private static final class Box extends Shape {
        final int floor,airH;final Code floorCode;
        Box(Part part,Zone zone,int x0,int x1,int z0,int z1,int floor,int airH,Code floorCode) {
            super(part,zone,Math.min(x0,x1),Math.max(x0,x1),floor,floor+airH,Math.min(z0,z1),Math.max(z0,z1));
            this.floor=floor;this.airH=airH;this.floorCode=floorCode;
        }
        @Override int eval(int x,int y,int z) {
            if(y==floor)return floorCode==Code.KEEP?0:pack(floorCode,part,zone);
            return y>floor&&y<=floor+airH?pack(Code.AIR,part,zone):0;
        }
        @Override String sig(){return String.format(Locale.ROOT,"B%s%s|%d..%d,%d..%d,%d,%d,%s",part,zone,minX,maxX,minZ,maxZ,floor,airH,floorCode==Code.BED_HEAD?"NEST":floorCode);} // the signature keeps its old spelling: it seeds every den's stock (BD-11 renamed the code, not the dens)
    }

    /** A pool dug under a room floor: water up to the floor layer, a one-block rim round it. Wholly inside its anchor chunk. */
    public static final class Pool extends Shape {
        public final int x,z,surface,depth;public final double radius;public final long anchor;final double phase;
        Pool(Part part,Zone zone,int x,int z,double radius,int surface,int depth,double phase) {
            super(part,zone,x-(int)Math.ceil(radius*1.2+1.4)-1,x+(int)Math.ceil(radius*1.2+1.4)+1,surface-depth,surface,
                    z-(int)Math.ceil(radius*1.2+1.4)-1,z+(int)Math.ceil(radius*1.2+1.4)+1);
            this.x=x;this.z=z;this.radius=radius;this.surface=surface;this.depth=depth;this.phase=phase;
            anchor=((long)Math.floorDiv(x,16)<<32)^(Math.floorDiv(z,16)&0xffffffffL);
        }
        double edge(int bx,int bz) {
            double dx=bx-x,dz=bz-z,a=Math.atan2(dz,dx);
            return Math.hypot(dx,dz)-radius*(1+.1*Math.sin(3*a+phase)+.05*Math.sin(5*a-phase));
        }
        @Override int eval(int bx,int y,int bz) {
            double e=edge(bx,bz);
            if(e<=0)return y==surface-depth?pack(Code.RIM,part,zone):y>surface-depth&&y<=surface?pack(Code.WATER,part,zone):0;
            if(e<=1.2&&y>=surface-depth&&y<=surface)return pack(Code.RIM,part,zone);
            return 0;
        }
        @Override String sig(){return String.format(Locale.ROOT,"P%s|%d,%d,%.2f,%d,%d",part,x,z,radius,surface,depth);}
    }

    /** The chimney from a collapse to the sky, 1x1 or 2x2. */
    private static final class Vent extends Shape {
        final int x,z,size,yBottom,yTop;
        Vent(int x,int z,int size,int yBottom,int yTop){super(Part.VENT,Zone.NONE,x,x+size-1,yBottom,yTop,z,z+size-1);this.x=x;this.z=z;this.size=size;this.yBottom=yBottom;this.yTop=yTop;}
        @Override int eval(int bx,int y,int bz){return pack(Code.VENT,part,zone);}
        @Override String sig(){return "V"+x+","+z+","+size+","+yBottom+","+yTop;}
    }

    /** The rubble mound of a collapse, with a walkable crest (slope at most one block per block). */
    private static final class Mound extends Shape {
        final double x,z,radius;final int floor,height;
        Mound(double x,double z,double radius,int floor,int height) {
            super(Part.COLLAPSE,Zone.NONE,(int)Math.floor(x-radius)-1,(int)Math.ceil(x+radius)+1,floor,floor+height,(int)Math.floor(z-radius)-1,(int)Math.ceil(z+radius)+1);
            this.x=x;this.z=z;this.radius=radius;this.floor=floor;this.height=height;
        }
        @Override int eval(int bx,int y,int bz) {
            double d=Math.hypot(bx+.5-x,bz+.5-z);
            int m=(int)Math.min(height,Math.round(1.6*height*(1-d/radius)));
            return y>floor&&y<=floor+m?pack(Code.RUBBLE,part,zone):0;
        }
        @Override String sig(){return String.format(Locale.ROOT,"M%.1f,%.1f,%.1f,%d,%d",x,z,radius,floor,height);}
    }

    // ------------------------------------------------------------------------------------------------ the den
    public static final class Den {
        public final int id,mouthX,mouthY,mouthZ,nestX,nestY,nestZ,stashX,stashY,stashZ,ventX,ventZ;
        public final Size size;public final double heading,pathLength,bedPathDistance,bendDegrees;
        public final int minX,maxX,minY,maxY,minZ,maxZ;
        public final Set<Zone> zones;public final List<Pool> pools;
        /** Chunks (packed) of the home section: mouth to bed, midden and nook. */
        public final Set<Long> homeChunks;
        private final List<Shape> shapes;private final Map<Long,int[]> chunks;private final String signature;
        Den(int id,Size size,int mouthX,int mouthY,int mouthZ,double heading,List<Shape> shapes,int[] nest,int[] stash,int[] vent,
            double pathLength,double bedPathDistance,Set<Long> home,double bendDegrees) {
            this.id=id;this.size=size;this.mouthX=mouthX;this.mouthY=mouthY;this.mouthZ=mouthZ;this.heading=heading;this.shapes=List.copyOf(shapes);
            nestX=nest[0];nestY=nest[1];nestZ=nest[2];stashX=stash[0];stashY=stash[1];stashZ=stash[2];ventX=vent[0];ventZ=vent[1];
            this.pathLength=pathLength;this.bedPathDistance=bedPathDistance;this.bendDegrees=bendDegrees;homeChunks=Set.copyOf(home);
            int lx=Integer.MAX_VALUE,hx=Integer.MIN_VALUE,ly=lx,hy=hx,lz=lx,hz=hx;
            var z=EnumSet.noneOf(Zone.class);var p=new ArrayList<Pool>();var idx=new HashMap<Long,List<Integer>>();
            var sig=new StringBuilder();
            for(int i=0;i<this.shapes.size();i++) {
                var s=this.shapes.get(i);
                lx=Math.min(lx,s.minX);hx=Math.max(hx,s.maxX);ly=Math.min(ly,s.minY);hy=Math.max(hy,s.maxY);lz=Math.min(lz,s.minZ);hz=Math.max(hz,s.maxZ);
                if(s.zone!=Zone.NONE)z.add(s.zone);
                if(s instanceof Pool pool)p.add(pool);
                for(int cz=Math.floorDiv(s.minZ,16);cz<=Math.floorDiv(s.maxZ,16);cz++)for(int cx=Math.floorDiv(s.minX,16);cx<=Math.floorDiv(s.maxX,16);cx++)
                    idx.computeIfAbsent(chunk(cx,cz),k->new ArrayList<>()).add(i);
                sig.append(s.sig()).append(';');
            }
            minX=lx;maxX=hx;minY=ly;maxY=hy;minZ=lz;maxZ=hz;zones=Collections.unmodifiableSet(z);pools=List.copyOf(p);
            var out=new HashMap<Long,int[]>();
            for(var e:idx.entrySet())out.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
            chunks=Map.copyOf(out);signature=sig.append(size).append(id).append(mouthX).append(',').append(mouthZ).toString();
        }
        public boolean contains(int x,int y,int z){return x>=minX&&x<=maxX&&y>=minY&&y<=maxY&&z>=minZ&&z<=maxZ;}
        /** Whether any part of the den reaches the chunk (chunk coordinates). */
        public boolean touchesChunk(int cx,int cz){return chunks.containsKey(chunk(cx,cz));}
        public Set<Long> chunkKeys(){return chunks.keySet();}
        private int eval(int x,int y,int z) {
            if(!contains(x,y,z))return 0;
            int[] ids=chunks.get(chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)));
            if(ids==null)return 0;
            int best=0,rank=0; // on a tie the later shape wins: boxes, rooms and features are emitted after the passages they overlap
            for(int id:ids) {
                var s=shapes.get(id);
                if(!s.in(x,y,z))continue;
                int v=s.eval(x,y,z);
                if(v==0)continue;
                int r=CODES[v&15].rank;
                if(r>=rank){rank=r;best=v;}
            }
            return best;
        }
        public Code code(int x,int y,int z){return CODES[eval(x,y,z)&15];}
        public Part part(int x,int y,int z){return PARTS[eval(x,y,z)>>4&63];}
        public Zone zone(int x,int y,int z){return ZONES[eval(x,y,z)>>10&15];}
        /** The walkable cell the mouth opens on. */
        public int[] mouthStand(){return new int[]{mouthX,mouthY+1,mouthZ};}
        public int[] bed(){return new int[]{nestX,nestY+1,nestZ};}
        public int shapeCount(){return shapes.size();}
        /** Every shape's parameters; two dens are equal when these are. */
        public String fingerprint(){return signature;}
        @Override public boolean equals(Object o){return o instanceof Den d&&d.signature.equals(signature);}
        @Override public int hashCode(){return signature.hashCode();}
        /** Parts present, for reports and tests. */
        public Set<Part> parts(){var s=EnumSet.noneOf(Part.class);for(var sh:shapes)s.add(sh.part);return s;}
    }
    static long chunk(int cx,int cz){return (long)cx<<32^(cz&0xffffffffL);}

    // ------------------------------------------------------------------------------------------------ the builder
    private static final class Cur {
        double x,z,heading,p;int f;
        Cur(double x,double z,int f,double heading){this.x=x;this.z=z;this.f=f;this.heading=heading;}
        Cur copy(){var c=new Cur(x,z,f,heading);c.p=p;return c;}
    }

    /** One attempt to build a den of one size; null with {@code fail} set when a rule stops it. */
    private static final class Run {
        final Terrain t;final SplittableRandom r;final long seed;final int id,mx,mz,sea;final double h0;final Size size;
        Reject fail=Reject.LAYOUT;
        /** Measurement only (BD-17): why the spine stopped, how far it got, whether the home section was finished, and where the counts go. */
        Reject spineStop;boolean homeDone;double reached;Tally tally;
        final List<Shape> shapes=new ArrayList<>();final List<double[]> nodes=new ArrayList<>();
        int chamberFloor;double bend;
        int[] nest,stash,vent={Integer.MIN_VALUE,Integer.MIN_VALUE};double bedPath;
        final Set<Long> home=new HashSet<>();

        Run(Terrain t,long seed,int id,int mx,int mz,double h0,Size size) {
            this.t=t;this.seed=seed;this.r=new SplittableRandom(seed);this.id=id;this.mx=mx;this.mz=mz;this.h0=h0;this.size=size;sea=t.sea();
        }
        double rnd(){return r.nextDouble();}
        double range(double a,double b){return a+(b-a)*r.nextDouble();}
        static double norm(double a){a%=2*Math.PI;if(a>Math.PI)a-=2*Math.PI;if(a<-Math.PI)a+=2*Math.PI;return a;}
        double clampHead(double hd){return h0+Math.clamp(norm(hd-h0),-CONE,CONE);}

        Reject chunksClear(int minX,int minZ,int maxX,int maxZ,boolean record) {
            for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++) {
                if(t.otherCave(cx,cz))return Reject.CAVE;
            }
            return null;
        }
        /** A passage segment: water, ground cover, the floor limit, the layout and other caves. */
        Reject segOk(double x0,double z0,double f0,double x1,double z1,double f1,double w,int hMax,int need,double p0) {
            double lim=Seg.lim(w)+1.6;
            int bx0=(int)Math.floor(Math.min(x0,x1)-lim),bx1=(int)Math.ceil(Math.max(x0,x1)+lim),bz0=(int)Math.floor(Math.min(z0,z1)-lim),bz1=(int)Math.ceil(Math.max(z0,z1)+lim);
            if(!t.inside(bx0,bz0,bx1,bz1))return Reject.FOOTPRINT;
            if(Math.min(f0,f1)<sea+FLOOR_ABOVE_SEA)return Reject.LOW;
            double len=Math.hypot(x1-x0,z1-z0);int n=(int)Math.max(2,Math.ceil(len/2));
            double ux=(x1-x0)/len,uz=(z1-z0)/len,side=w/2+1.2;
            for(int k=0;k<=n;k++) {
                double tt=k/(double)n,px=x0+(x1-x0)*tt,pz=z0+(z1-z0)*tt,fl=f0+(f1-f0)*tt;
                for(int s=-1;s<=1;s++) {
                    int bx=(int)Math.floor(px-uz*side*s),bz=(int)Math.floor(pz+ux*side*s);
                    if(t.wet(bx,bz))return Reject.WATER;
                    if(need>0&&p0+len*tt>6&&t.ground(bx,bz)<Math.ceil(fl)+hMax+need)return Reject.COVER;
                }
            }
            return chunksClear(bx0,bz0,bx1,bz1,false);
        }
        Reject roomOk(double x,double z,int floor,double rx,double rz,double h,int need) {
            double rad=Math.max(rx,rz)*1.2;
            if(!t.inside((int)Math.floor(x-rad),(int)Math.floor(z-rad),(int)Math.ceil(x+rad),(int)Math.ceil(z+rad)))return Reject.FOOTPRINT;
            if(floor<sea+FLOOR_ABOVE_SEA)return Reject.LOW;
            int hm=(int)Math.ceil(h);
            for(int k=-1;k<8;k++) for(double sc:new double[]{k<0?0:1,k<0?0:.5}) {
                double a=k*Math.PI/4,px=x+Math.cos(a)*rad*sc,pz=z+Math.sin(a)*rad*sc;
                int bx=(int)Math.floor(px),bz=(int)Math.floor(pz);
                if(t.wet(bx,bz))return Reject.WATER;
                if(t.ground(bx,bz)<floor+hm+need)return Reject.COVER;
            }
            return chunksClear((int)Math.floor(x-rad),(int)Math.floor(z-rad),(int)Math.ceil(x+rad),(int)Math.ceil(z+rad),false);
        }
        boolean nearOld(double x,double z,int f,int skipLast) {
            for(int i=0;i<nodes.size()-skipLast;i++) {
                var n=nodes.get(i);
                if(Math.hypot(n[0]-x,n[1]-z)<7&&Math.abs(n[2]-f)<8)return true;
            }
            return false;
        }

        /** Advance one segment from the cursor; the smallest drop in [dropMin,dropMax] that every rule allows, over a few headings. */
        boolean step(Cur c,List<Shape> out,double len,double w,double h,int dropMin,int dropMax,int need,double turn,Part part,Zone zone,boolean bear,boolean cone) {
            double base=c.heading+turn;
            Reject last=null;
            for(double off:new double[]{0,.3,-.3,.65,-.65}) {
                double hd=cone?clampHead(base+off):base+off;
                double nx=c.x+Math.cos(hd)*len,nz=c.z+Math.sin(hd)*len;
                for(int drop=dropMin;drop<=dropMax;drop++) {
                    int nf=c.f-drop;
                    var why=segOk(c.x,c.z,c.f,nx,nz,nf,w,(int)Math.ceil(h),need,c.p);
                    if(why!=null){last=why;continue;}
                    if(nearOld(nx,nz,nf,4)){last=Reject.LAYOUT;continue;}
                    if(out!=null)out.add(new Seg(part,zone,bear,c.x,c.z,c.f,nx,nz,nf,w,h,c.p,Noise.mix(seed^out.size()*31L+shapes.size())));
                    nodes.add(new double[]{nx,nz,nf});
                    c.x=nx;c.z=nz;c.f=nf;c.heading=hd;c.p+=len;
                    return true;
                }
            }
            fail=last==null?Reject.LAYOUT:last;
            return false;
        }

        // ---- the home section
        Den make() {
            int top=t.ground(mx,mz);
            if(top<sea+FLOOR_ABOVE_SEA+2){fail=Reject.LOW;return null;}
            var c=new Cur(mx+.5,mz+.5,top,h0);
            nodes.add(new double[]{c.x,c.z,c.f});
            double bendSign=rnd()<.5?-1:1;
            double[] nx=new double[10],nz=new double[10],hd=new double[10];int[] nf=new int[10];
            nx[0]=c.x;nz[0]=c.z;nf[0]=c.f;hd[0]=h0;
            for(int i=0;i<9;i++) {
                double turn=i==2||i==3?bendSign*TURN:i<2?0:range(-.26,.26);
                if(!step(c,null,4,4,4,0,2,COVER,turn,Part.PASSAGE,Zone.NONE,true,true))return null;
                nx[i+1]=c.x;nz[i+1]=c.z;nf[i+1]=c.f;hd[i+1]=c.heading;
            }
            if(Math.toDegrees(Math.abs(norm(hd[4]-hd[2])))<45){fail=Reject.LAYOUT;return null;}
            // The chamber: a node of the straight run where the floor is flat across the room, and an alcove that fits one chunk.
            int[] order={5,6,7};int rot=r.nextInt(3);
            Reject why=Reject.LAYOUT;
            for(int a=0;a<3;a++) {
                int idx=order[(a+rot)%3];
                boolean flat=true;for(int k=idx-2;k<=idx+2;k++)if(nf[k]!=nf[idx])flat=false;
                if(!flat)continue;
                double rx=range(4,6),rz=range(3.5,5),h=range(4,5),ph=range(0,6.28);
                double heading=Math.atan2(nz[idx]-nz[idx-1],nx[idx]-nx[idx-1]);
                var room=new Room(Part.CHAMBER,Zone.NONE,true,nx[idx],nz[idx],nf[idx],rx,rz,heading,h,ph);
                var bad=roomOk(room.x,room.z,room.floor,rx,rz,h,COVER);
                if(bad!=null){why=bad;continue;}
                var layout=alcove(room,idx,nx,nz,nf);
                if(layout==null)continue;
                // the midden: a side room off path 8-16 where the floor is flat
                Room midden=null;
                for(int m:new int[]{3,2,4}) {
                    if(m+1>=idx)continue;
                    if(!(nf[m-1]==nf[m]&&nf[m]==nf[m+1]))continue;
                    double side=rnd()<.5?-1:1,hh=Math.atan2(nz[m+1]-nz[m-1],nx[m+1]-nx[m-1]);
                    double cx=nx[m]-Math.sin(hh)*3.1*side,cz=nz[m]+Math.cos(hh)*3.1*side;
                    var cand=new Room(Part.MIDDEN,Zone.NONE,false,cx,cz,nf[m],range(3,3.6),range(2.5,3),hh,3,range(0,6.28));
                    if(roomOk(cx,cz,nf[m],3.6,3,3,COVER)!=null)continue;
                    if(overlapsBoxes(cand,layout))continue;
                    midden=cand;break;
                }
                if(midden==null)continue;
                stash=new int[]{(int)Math.floor(midden.x),midden.floor,(int)Math.floor(midden.z)};
                bend=Math.toDegrees(Math.abs(Run.norm(hd[4]-hd[2])));
                emitHome(nx,nz,nf,idx,room,midden,layout);
                bedPath=4.0*idx+Math.hypot(nest[0]+.5-room.x,nest[2]+.5-room.z);
                if(bedPath>BED_MAX){fail=Reject.LAYOUT;return null;}
                for(var s:shapes)addChunks(home,s);
                var cur=new Cur(nx[9],nz[9],nf[9],hd[9]);cur.p=36;
                chamberFloor=nf[idx];
                homeDone=true;
                return finish(cur);
            }
            fail=why;
            return null;
        }
        static void addChunks(Set<Long> into,Shape s) {
            for(int cz=Math.floorDiv(s.minZ,16);cz<=Math.floorDiv(s.maxZ,16);cz++)for(int cx=Math.floorDiv(s.minX,16);cx<=Math.floorDiv(s.maxX,16);cx++)into.add(chunk(cx,cz));
        }
        boolean overlapsBoxes(Room m,Layout l) {
            for(var b:l.boxes)for(int x=b.minX-1;x<=b.maxX+1;x++)for(int z=b.minZ-1;z<=b.maxZ+1;z++)if(m.clear(x,z)>0)return true;
            return false;
        }

        record Layout(List<Box> boxes,int[] nest,int a) {}
        /** The bed alcove (3 wide, 2 rows of bedding, a 1-wide head pocket, BED_HEAD) and the cub nook, wholly inside one chunk. */
        Layout alcove(Room room,int idx,double[] nx,double[] nz,int[] nf) {
            int fl=room.floor;double firstSide=r.nextBoolean()?1:-1;
            for(int sideTry=0;sideTry<2;sideTry++) for(int nookTry=0;nookTry<2;nookTry++) {
                double side=sideTry==0?firstSide:-firstSide,nook=nookTry==0?1:-1;
                double lat=room.heading+side*Math.PI/2;
                int dx,dz;
                if(Math.abs(Math.cos(lat))>=Math.abs(Math.sin(lat))){dx=Math.cos(lat)>0?1:-1;dz=0;}else{dx=0;dz=Math.sin(lat)>0?1:-1;}
                int ex=-dz,ez=dx,cx=(int)Math.floor(room.x),cz=(int)Math.floor(room.z);
                int edge=-1;
                for(int a=0;a<=14;a++) {
                    boolean ok=true;
                    for(int l=-1;l<=1;l++)if(room.clear(cx+a*dx+l*ex,cz+a*dz+l*ez)<3)ok=false;
                    if(ok)edge=a;else if(a>2)break;
                }
                if(edge<3)continue;
                int a1=edge+1,a3=edge+3;
                var bedBox=box(Part.ALCOVE,cx,cz,dx,dz,ex,ez,a1,a1+1,-1,1,fl,3,Code.BEDDING);
                var head=box(Part.ALCOVE,cx,cz,dx,dz,ex,ez,a3,a3,0,0,fl,3,Code.BED_HEAD);
                int n0=(int)(nook*2),n1=(int)(nook*3);
                var nk=box(Part.NOOK,cx,cz,dx,dz,ex,ez,a1,a1+1,Math.min(n0,n1),Math.max(n0,n1),fl,2,Code.KEEP);
                var nkBed=box(Part.NOOK,cx,cz,dx,dz,ex,ez,a1+1,a1+1,Math.min(n0,n1),Math.max(n0,n1),fl,2,Code.NOOK);
                int lx=Math.min(Math.min(bedBox.minX,head.minX),nk.minX),hx=Math.max(Math.max(bedBox.maxX,head.maxX),nk.maxX);
                int lz=Math.min(Math.min(bedBox.minZ,head.minZ),nk.minZ),hz=Math.max(Math.max(bedBox.maxZ,head.maxZ),nk.maxZ);
                if(Math.floorDiv(lx-1,16)!=Math.floorDiv(hx+1,16)||Math.floorDiv(lz-1,16)!=Math.floorDiv(hz+1,16))continue;
                if(!t.inside(lx-1,lz-1,hx+1,hz+1))continue;
                boolean fine=true;
                for(int x=lx-1;x<=hx+1&&fine;x++)for(int z=lz-1;z<=hz+1&&fine;z++) {
                    if(t.wet(x,z)||t.ground(x,z)<fl+3+COVER)fine=false;
                }
                if(!fine)continue;
                // nothing else of the den may open into the pocket or beside it (the chamber itself is the only neighbour)
                boolean clash=false;
                for(int i=Math.max(1,idx-2);i<=Math.min(idx+2,8)&&!clash;i++) {
                    var seg=new Seg(Part.PASSAGE,Zone.NONE,false,nx[i-1],nz[i-1],nf[i-1],nx[i],nz[i],nf[i],3.6,4,0,0);
                    for(int x=lx;x<=hx&&!clash;x++)for(int z=lz;z<=hz&&!clash;z++)for(int y=fl+1;y<=fl+3;y++)if(seg.eval(x,y,z)!=0&&room.clear(x,z)==0){clash=true;break;}
                }
                if(clash)continue;
                int[] nestCell={cx+a3*dx,fl,cz+a3*dz};
                return new Layout(List.of(bedBox,head,nk,nkBed),nestCell,edge);
            }
            return null;
        }
        Box box(Part part,int cx,int cz,int dx,int dz,int ex,int ez,int aLo,int aHi,int lLo,int lHi,int fl,int air,Code floor) {
            int x0=cx+aLo*dx+lLo*ex,x1=cx+aHi*dx+lHi*ex,z0=cz+aLo*dz+lLo*ez,z1=cz+aHi*dz+lHi*ez;
            return new Box(part,Zone.NONE,x0,x1,z0,z1,fl,air,floor);
        }
        void emitHome(double[] nx,double[] nz,int[] nf,int idx,Room chamber,Room midden,Layout layout) {
            for(int i=0;i<9;i++) {
                Part part=i==0?Part.MOUTH:i==1?Part.VESTIBULE:i<4?Part.BEND:Part.PASSAGE;
                boolean bear=i<idx;
                double w=i==0?3.6:bear?4:2.8,h=i==0?3.6:bear?4:3.2;
                shapes.add(new Seg(part,Zone.NONE,bear,nx[i],nz[i],nf[i],nx[i+1],nz[i+1],nf[i+1],w,h,4.0*i,Noise.mix(seed^i)));
            }
            shapes.add(chamber);shapes.add(midden);shapes.addAll(layout.boxes);
            nest=layout.nest;
        }

        // ---- after the home section: passage, features, zones
        Den finish(Cur c) {
            double target=size.minPath+(size.maxPath-size.minPath)*rnd();
            var zonePlan=new ArrayList<Zone>();int want=2+r.nextInt(2);
            if(size==Size.GREAT) {
                var pool=new ArrayList<>(List.of(Zone.FROST,Zone.STILL,Zone.DRIPSTONE));
                if(t.meanC(mx,mz)>FROST_MEAN_C)pool.remove(Zone.FROST);
                if(!t.carbonate(mx,chamberFloor-8,mz))pool.remove(Zone.DRIPSTONE);
                Collections.shuffle(pool,new Random(seed));
                if(t.forest(mx,mz))zonePlan.add(Zone.ROOT);
                zonePlan.addAll(pool);
            }
            // features in path order, each at a fraction of the target length
            var plan=new ArrayList<Object[]>();
            if(size!=Size.SMALL) {
                plan.add(new Object[]{"squeeze",size==Size.GREAT?.10:.28});
                plan.add(new Object[]{"collapse",size==Size.GREAT?.22:.46});
                plan.add(new Object[]{"seep",size==Size.GREAT?.32:.64});
                double at=.42;
                for(var z:zonePlan){plan.add(new Object[]{z,z==Zone.ROOT?.14:at});if(z!=Zone.ROOT)at+=.14;}
            }
            plan.sort(Comparator.comparingDouble(o->(Double)o[1]));
            for(var f:plan) {
                double until=(Double)f[1]*target;
                while(c.p<until)if(!passage(c))return end(c,target);
                // a feature that does not fit here is tried again a little further on, and skipped after four tries
                if(f[0] instanceof Zone && zonesDone(want))continue;
                for(int k=0;k<4;k++) {
                    boolean ok=f[0] instanceof String s?switch(s){case "squeeze"->squeeze(c);case "collapse"->collapse(c);case "seep"->seep(c);default->true;}
                            :zone(c,(Zone)f[0]);
                    if(ok||!passage(c))break;
                }
            }
            while(c.p<target)if(!passage(c))break;
            return end(c,target);
        }
        boolean zonesDone(int want){var zs=EnumSet.noneOf(Zone.class);for(var s:shapes)if(s.zone!=Zone.NONE)zs.add(s.zone);return zs.size()>=want;}
        boolean passage(Cur c) {
            int want=r.nextInt(6)==0?1:0;
            boolean ok=step(c,shapes,4,2.8,3.2,want,2,COVER,range(-TURN,TURN),Part.PASSAGE,Zone.NONE,false,true);
            if(!ok){spineStop=fail;reached=c.p;}
            return ok;
        }
        boolean flat(Cur c,int n) {for(int i=0;i<n;i++)if(!step(c,shapes,4,2.8,3.2,0,0,COVER,range(-.12,.12),Part.PASSAGE,Zone.NONE,false,true))return false;return true;}
        boolean squeeze(Cur c) {
            int len=3+r.nextInt(4);
            return step(c,shapes,len,1.4,2,0,1,COVER,range(-.2,.2),Part.SQUEEZE,Zone.NONE,false,true);
        }
        boolean collapse(Cur c) {
            if(!flat(c,2))return false;
            double rx=range(5,7),rz=range(5,7),h=range(6,8);
            if(roomOk(c.x,c.z,c.f,rx,rz,h,COVER)!=null)return false;
            var room=new Room(Part.COLLAPSE,Zone.NONE,false,c.x,c.z,c.f,rx,rz,c.heading,h,range(0,6.28));
            shapes.add(room);
            shapes.add(new Mound(c.x,c.z,.75*Math.min(rx,rz),c.f,2));
            boolean wantVent=size==Size.GREAT||r.nextDouble()<.7;
            int vx=(int)Math.floor(c.x),vz=(int)Math.floor(c.z),vs=r.nextBoolean()?1:2;
            if(wantVent&&!t.wet(vx,vz)&&!t.wet(vx+vs-1,vz+vs-1)&&nest!=null&&Math.hypot(vx-nest[0],vz-nest[2])>=8
                    &&t.inside(vx-2,vz-2,vx+3,vz+3)&&chunksClear(vx-1,vz-1,vx+2,vz+2,false)==null) {
                int top=Math.min(t.ground(vx,vz),t.ground(vx+vs-1,vz+vs-1));
                int bottom=c.f+(int)Math.round(h)-1;
                if(top>bottom+2){shapes.add(new Vent(vx,vz,vs,bottom,top));vent=new int[]{vx,vz};}
            }
            return flat(c,2);
        }
        /** A side room whose pool or lake is centred on the middle cell of a chunk, joined to the spine by a short connector. */
        boolean pocket(Cur c,Part part,Zone zone,double rx,double rz,double h,int need,double poolR,int depth) {
            int px=16*Math.floorDiv((int)Math.floor(c.x),16)+8,pz=16*Math.floorDiv((int)Math.floor(c.z),16)+8;
            double cx=px+.5,cz=pz+.5;
            var link=segOk(c.x,c.z,c.f,cx,cz,c.f,2.8,4,COVER,c.p);
            if(link!=null){fail=link;return false;}
            var why=roomOk(cx,cz,c.f,rx,rz,h,need);
            if(why!=null){fail=why;return false;}
            if(Math.hypot(cx-c.x,cz-c.z)>1)shapes.add(new Seg(Part.PASSAGE,Zone.NONE,false,c.x,c.z,c.f,cx,cz,c.f,2.8,3.2,c.p,Noise.mix(seed^77L)));
            shapes.add(new Room(part,zone,false,cx,cz,c.f,rx,rz,range(0,6.28),h,range(0,6.28)));
            shapes.add(new Pool(part,zone,px,pz,poolR,c.f,depth,range(0,6.28)));
            return true;
        }
        boolean seep(Cur c){return pocket(c,Part.SEEP,Zone.NONE,7,6,4.5,COVER,range(2,3.5),1+r.nextInt(2));}
        /** Descend with the passage until a hall of this height keeps its cover. */
        boolean hall(Cur c,Zone zone,Part part,double rx,double rz,double h,double lakeR,int depth) {
            for(int tries=0;tries<7;tries++) {
                int px=16*Math.floorDiv((int)Math.floor(c.x),16)+8,pz=16*Math.floorDiv((int)Math.floor(c.z),16)+8;
                if(roomOk(px+.5,pz+.5,c.f,rx,rz,h,CLAIM_DEPTH)==null)return pocket(c,part,zone,rx,rz,h,CLAIM_DEPTH,lakeR,depth);
                if(!step(c,shapes,4,3.4,4,2,2,CLAIM_DEPTH,range(-.12,.12),Part.PASSAGE,Zone.NONE,false,true))return false;
            }
            return false;
        }
        boolean zone(Cur c,Zone z) {
            int mark=shapes.size(),nm=nodes.size();Cur save=c.copy();
            boolean ok=switch(z) {
                case ROOT->root(c);
                case FROST->frost(c);
                case STILL->{double rx=range(8,12),rz=range(8,11);yield hall(c,Zone.STILL,Part.STILL_HALL,rx,rz,range(8,10),Math.min(6,.6*Math.min(rx,rz)),2+r.nextInt(2));}
                case DRIPSTONE->dripstone(c);
                default->false;
            };
            if(tally!=null)tally.zone(z,ok);
            if(!ok){while(shapes.size()>mark)shapes.removeLast();while(nodes.size()>nm)nodes.removeLast();c.x=save.x;c.z=save.z;c.f=save.f;c.heading=save.heading;c.p=save.p;}
            return ok;
        }
        boolean root(Cur c) {
            if(!flat(c,2))return false;
            double rx=range(6,8),rz=range(5,7),h=5;
            if(roomOk(c.x,c.z,c.f,rx,rz,h,COVER)!=null)return false;
            if(t.ground((int)Math.floor(c.x),(int)Math.floor(c.z))-(c.f+(int)Math.ceil(h))>8||!t.forest((int)Math.floor(c.x),(int)Math.floor(c.z)))return false;
            shapes.add(new Room(Part.ROOT_HALL,Zone.ROOT,false,c.x,c.z,c.f,rx,rz,c.heading,h,range(0,6.28)));
            return flat(c,2);
        }
        boolean frost(Cur c) {
            int drop=6+r.nextInt(7),target=chamberFloor-drop;
            if(target<sea+FLOOR_ABOVE_SEA||c.f<target)return false; // the reach descends 6-12 below the chamber floor, never deeper
            int guard=0;
            while(c.f>target&&guard++<12)
                if(!step(c,shapes,4,3.4,4,Math.min(2,c.f-target),Math.min(2,c.f-target),CLAIM_DEPTH,range(-.12,.12),Part.FROST_REACH,Zone.FROST,false,true))return false;
            if(c.f>target)return false;
            for(int i=0;i<4;i++)if(!step(c,shapes,4,3.6,4.5,0,0,CLAIM_DEPTH,range(-.15,.15),Part.FROST_REACH,Zone.FROST,false,true))return i>=2;
            return true;
        }
        boolean dripstone(Cur c) {
            if(!t.carbonate((int)Math.floor(c.x),c.f,(int)Math.floor(c.z)))return false;
            int n=6+r.nextInt(5);
            for(int i=0;i<n;i++)if(!step(c,shapes,4,4,5,0,0,COVER,range(-.2,.2),Part.DRIPSTONE_GALLERY,Zone.DRIPSTONE,false,true))return i>=4;
            return true;
        }

        Den end(Cur c,double target) {
            double length=c.p;
            if(length<size.minPath){fail=Reject.SHORT;return null;}
            if(size==Size.GREAT) {
                var zs=EnumSet.noneOf(Zone.class);for(var s:shapes)if(s.zone!=Zone.NONE)zs.add(s.zone);
                if(zs.size()<2){fail=Reject.ZONES;return null;}
            }
            if(size!=Size.SMALL&&!hasPart(Part.COLLAPSE)){fail=Reject.LAYOUT;return null;}
            if(size==Size.GREAT)extras();
            int top=t.ground(mx,mz);
            return new Den(id,size,mx,top,mz,h0,shapes,nest,stash,vent,length,bedPath,home,bend);
        }
        /** Where the attempt stopped, for the tally: {@code @home} before the home section was finished, else nothing. */
        String stage(){return homeDone?"":"@home";}
        boolean hasPart(Part p){for(var s:shapes)if(s.part==p)return true;return false;}
        /** Side leads (1-2 dead ends) and, half the time, a back entrance; each is dropped whole if it cannot be built. */
        void extras() {
            var spine=new ArrayList<Seg>();
            for(var s:shapes)if(s instanceof Seg g&&g.part==Part.PASSAGE&&!g.bear&&g.zone==Zone.NONE&&g.pStart>45)spine.add(g);
            if(spine.isEmpty())return;
            int leads=1+r.nextInt(2);
            for(int i=0;i<leads;i++) {
                var g=spine.get(r.nextInt(spine.size()));
                double hd=Math.atan2(g.z1-g.z0,g.x1-g.x0)+(r.nextBoolean()?1:-1)*range(1.05,1.75);
                var c=new Cur(g.x1,g.z1,(int)Math.round(g.f1),hd);c.p=g.pStart+4;
                int mark=shapes.size(),nm=nodes.size(),steps=0,want=3+r.nextInt(5);
                while(steps<want&&step(c,shapes,4,2,2.4,0,1,COVER,range(-.2,.2),Part.LEAD,Zone.NONE,false,false))steps++;
                if(steps<3){while(shapes.size()>mark)shapes.removeLast();while(nodes.size()>nm)nodes.removeLast();}
            }
            if(r.nextBoolean()) {
                var g=spine.get(spine.size()/2+r.nextInt((spine.size()+1)/2));
                var c=new Cur(g.x1,g.z1,(int)Math.round(g.f1),Math.atan2(g.z1-g.z0,g.x1-g.x0));c.p=g.pStart+4;
                int mark=shapes.size(),nm=nodes.size();boolean out=false;
                for(int s=0;s<40&&!out;s++) {
                    // turn toward the lowest ground inside 60 degrees
                    double best=0,low=Double.MAX_VALUE;
                    for(int k=-2;k<=2;k++) {
                        double hd=c.heading+k*.5;
                        double gz=t.ground((int)Math.floor(c.x+Math.cos(hd)*8),(int)Math.floor(c.z+Math.sin(hd)*8));
                        if(gz<low){low=gz;best=k*.5;}
                    }
                    boolean ok=step(c,shapes,4,3,3.2,-2,-2,COVER,best,Part.BACK_ENTRANCE,Zone.NONE,false,false);
                    if(!ok)ok=step(c,shapes,4,3,3.2,-2,-2,0,best,Part.BACK_ENTRANCE,Zone.NONE,false,false);
                    if(!ok)break;
                    if(t.ground((int)Math.floor(c.x),(int)Math.floor(c.z))-c.f<=3)out=true;
                }
                if(!out){while(shapes.size()>mark)shapes.removeLast();while(nodes.size()>nm)nodes.removeLast();}
            }
        }
    }

    /** What the walkability gate reads of a den, one block at a time. */
    @FunctionalInterface public interface Cells {Code code(int x,int y,int z);}

    private static boolean wall(Cells c,int x,int y,int z){var k=c.code(x,y,z);return !k.open()&&k!=Code.WATER;}
    /** A 2x2 footprint, 3 high, floor within one block of level across it, at least one column carried by rock (the bear's size). */
    private static boolean bearFits(Cells c,int x,int y,int z) {
        int carried=0;
        for(int dx=0;dx<2;dx++)for(int dz=0;dz<2;dz++) {
            for(int k=0;k<3;k++)if(!c.code(x+dx,y+k,z+dz).open())return false;
            if(wall(c,x+dx,y-1,z+dz))carried++;
            else if(!(c.code(x+dx,y-1,z+dz).open()&&wall(c,x+dx,y-2,z+dz)))return false;
        }
        return carried>=1;
    }
    private static boolean bearStep(Cells c,int x,int y,int z,int dx,int dz,int[] out) {
        for(int dy=-1;dy<=1;dy++) {
            if(!bearFits(c,x+dx,y+dy,z+dz))continue;
            if(dy==1&&!(c.code(x,y+3,z).open()&&c.code(x+1,y+3,z).open()&&c.code(x,y+3,z+1).open()&&c.code(x+1,y+3,z+1).open()))continue;
            out[0]=y+dy;return true;
        }
        return false;
    }
    /**
     * Whether a 2x2 bear walks from the mouth to the bed (8 neighbours, no corner cutting, floor steps of one): the same walk the voxel
     * check of BD-8 makes. A bend whose floor fell two blocks under one footprint walled a den off (seed 847 MEDIUM den 32), so
     * {@link #build} refuses such a layout and rolls again.
     */
    static boolean bearReachesBed(Cells c,int[] mouthStand,int[] bed) {
        int fx=0,fz=0;boolean front=false;
        for(int[] s:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})if(c.code(bed[0]+s[0],bed[1],bed[2]+s[1]).open()){fx=bed[0]+s[0];fz=bed[2]+s[1];front=true;}
        if(!front)return false;
        var seen=new HashSet<Long>();var queue=new ArrayDeque<int[]>();
        for(int ox=-1;ox<=0;ox++)for(int oz=-1;oz<=0;oz++)for(int dy=-1;dy<=1;dy++) {
            int x=mouthStand[0]+ox,y=mouthStand[1]+dy,z=mouthStand[2]+oz;
            if(bearFits(c,x,y,z)&&seen.add(((long)(x&0x1FFFFF)<<42)|((long)(y&0x1FFFFF)<<21)|(z&0x1FFFFF)))queue.add(new int[]{x,y,z});
        }
        var ny=new int[1];
        while(!queue.isEmpty()) {
            int[] n=queue.poll();
            if(fx>=n[0]&&fx<=n[0]+1&&fz>=n[2]&&fz<=n[2]+1&&n[1]==bed[1])return c.code(bed[0],bed[1],bed[2]).open()&&c.code(bed[0],bed[1]+1,bed[2]).open()&&c.code(bed[0],bed[1]+2,bed[2]).open();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
                if(dx==0&&dz==0||!bearStep(c,n[0],n[1],n[2],dx,dz,ny))continue;
                if(dx!=0&&dz!=0&&(!bearStep(c,n[0],n[1],n[2],dx,0,new int[1])||!bearStep(c,n[0],n[1],n[2],0,dz,new int[1])))continue;
                int x=n[0]+dx,z=n[2]+dz,y=ny[0];
                if(seen.add(((long)(x&0x1FFFFF)<<42)|((long)(y&0x1FFFFF)<<21)|(z&0x1FFFFF)))queue.add(new int[]{x,y,z});
            }
        }
        return false;
    }

    /** Attempts per size at one mouth (3 until BD-17 named the literal; each attempt rerolls the layout, so a mouth whose first layouts lack cover gets more tries; 6 or more lets a room graze a pool rim between roomOk's ring samples, see BearDensTests.nothingIsCarvedInWater). */
    public static final int ATTEMPTS=5;

    /** Builds one den at a mouth, trying the wanted size and then smaller ones; null with {@code why[0]} set when none fits. */
    public static Den build(Terrain t,long seed,int id,int mx,int mz,double heading,Size want,Reject[] why){return build(t,seed,id,mx,mz,heading,want,why,null);}

    /** As above, counting every attempt into {@code tally} (may be null). Counting changes no result. */
    public static Den build(Terrain t,long seed,int id,int mx,int mz,double heading,Size want,Reject[] why,Tally tally) {
        Reject last=Reject.LAYOUT;
        if(tally!=null)tally.noteWanted(want);
        for(int s=want.ordinal();s>=0;s--) for(int attempt=0;attempt<ATTEMPTS;attempt++) {
            var run=new Run(t,Noise.mix(seed^(s+1)*0x9E3779B97F4A7C15L^(long)attempt*0xD1B54A32D192ED03L),id,mx,mz,heading,Size.values()[s]);
            run.tally=tally;
            Den d=run.make();
            if(d!=null&&bearReachesBed(d::code,d.mouthStand(),d.bed())) {
                if(tally!=null){tally.attempt(want,Size.values()[s],null,null,null,0);tally.noteBuilt(want,Size.values()[s]);}
                return d;
            }
            last=d==null?run.fail:Reject.LAYOUT; // a den the 2x2 bear cannot walk to its bed is rolled again (BD-8: den 32 of seed 847 MEDIUM)
            if(tally!=null)tally.attempt(want,Size.values()[s],last,d==null?run.stage():"@walk",d==null&&(last==Reject.SHORT||last==Reject.ZONES)?(run.spineStop==null?"TARGET":run.spineStop.name()):null,run.reached);
        }
        if(tally!=null)tally.noteBuilt(want,null);
        if(why!=null&&why.length>0)why[0]=last;
        return null;
    }

    /**
     * Measurement only (BD-17): every build attempt, by wanted size, attempt size and reason. An attempt either built a den that the
     * bear can walk to its bed (a success) or failed for exactly one reason (a failure), so in every cell of the table
     * {@code attempts == successes + sum(failures)}. A failure key is the {@link Reject} name, {@code @home} when the home section
     * (mouth to bed) was not finished, {@code @walk} when the den built but the 2x2 bear could not reach the bed, and for SHORT and
     * ZONES {@code <-CAUSE}, the reason the spine stopped (TARGET: it reached its length without stopping). Reading it changes nothing the siting does.
     */
    public static final class Tally {
        private static final int N=Size.values().length;
        private final int[][] attempts=new int[N][N],successes=new int[N][N];
        private final List<List<Map<String,Integer>>> failures=new ArrayList<>();
        private final int[] wanted=new int[N],spacing=new int[N];private final int[][] builtAs=new int[N][N+1];
        private double reachSum,reachMax;private int reachN;
        private final Map<Zone,int[]> zones=new EnumMap<>(Zone.class);
        public Tally(){for(int i=0;i<N;i++){var row=new ArrayList<Map<String,Integer>>();for(int j=0;j<N;j++)row.add(new TreeMap<>());failures.add(row);}}
        void noteWanted(Size w){wanted[w.ordinal()]++;}
        void attempt(Size w,Size a,Reject why,String stage,String cause,double reached) {
            attempts[w.ordinal()][a.ordinal()]++;
            if(why==null){successes[w.ordinal()][a.ordinal()]++;return;}
            String key=why.name()+(stage==null?"":stage)+(cause==null?"":"<-"+cause);
            failures.get(w.ordinal()).get(a.ordinal()).merge(key,1,Integer::sum);
            if(why==Reject.SHORT&&a==Size.GREAT){reachSum+=reached;reachN++;reachMax=Math.max(reachMax,reached);}
        }
        void noteBuilt(Size w,Size got){builtAs[w.ordinal()][got==null?N:got.ordinal()]++;}
        void zone(Zone z,boolean ok){var c=zones.computeIfAbsent(z,k->new int[2]);c[0]++;if(ok)c[1]++;}
        /** A den that was built and then lost to the spacing rule against an earlier den. */
        void spacingLoss(Size w){spacing[w.ordinal()]++;}
        public int wanted(Size w){return wanted[w.ordinal()];}
        public int attempts(Size wanted,Size attempt){return attempts[wanted.ordinal()][attempt.ordinal()];}
        public int successes(Size wanted,Size attempt){return successes[wanted.ordinal()][attempt.ordinal()];}
        public Map<String,Integer> failures(Size wanted,Size attempt){return Collections.unmodifiableMap(failures.get(wanted.ordinal()).get(attempt.ordinal()));}
        public int failureTotal(Size wanted,Size attempt){int n=0;for(int v:failures.get(wanted.ordinal()).get(attempt.ordinal()).values())n+=v;return n;}
        /** How many mouths that wanted {@code wanted} ended with a den of size {@code got}, or with none when {@code got} is null. */
        public int builtAs(Size wanted,Size got){return builtAs[wanted.ordinal()][got==null?N:got.ordinal()];}
        public int spacingLosses(Size wanted){return spacing[wanted.ordinal()];}
        public int zoneAttempts(Zone z){var c=zones.get(z);return c==null?0:c[0];}
        public int zoneSuccesses(Zone z){var c=zones.get(z);return c==null?0:c[1];}
        /** Adds another tally's counts (the window runs of a report). */
        public void add(Tally o) {
            for(int i=0;i<N;i++) {
                wanted[i]+=o.wanted[i];spacing[i]+=o.spacing[i];
                for(int j=0;j<N;j++) {
                    attempts[i][j]+=o.attempts[i][j];successes[i][j]+=o.successes[i][j];
                    for(var e:o.failures.get(i).get(j).entrySet())failures.get(i).get(j).merge(e.getKey(),e.getValue(),Integer::sum);
                }
                for(int j=0;j<=N;j++)builtAs[i][j]+=o.builtAs[i][j];
            }
            for(var e:o.zones.entrySet()){var c=zones.computeIfAbsent(e.getKey(),k->new int[2]);c[0]+=e.getValue()[0];c[1]+=e.getValue()[1];}
            reachSum+=o.reachSum;reachN+=o.reachN;reachMax=Math.max(reachMax,o.reachMax);
        }
        /** The failure table and the "wanted N, built as" lines, plain text for the census. */
        public String report() {
            var sb=new StringBuilder("build attempts (wanted size, size tried: attempts = built + failures by reason):\n");
            for(var w:Size.values()) for(var a:Size.values()) {
                if(a.ordinal()>w.ordinal()||attempts(w,a)==0)continue;
                sb.append(String.format(Locale.ROOT,"  wanted %-5s tried %-5s: %4d attempts = %4d built + %4d failed %s%n",w,a,attempts(w,a),successes(w,a),failureTotal(w,a),failures(w,a)));
            }
            for(var w:Size.values()) {
                if(wanted(w)==0)continue;
                sb.append(String.format(Locale.ROOT,"  %s wanted %d, built as",w,wanted(w)));
                for(var g:Size.values())if(g.ordinal()<=w.ordinal())sb.append(' ').append(g).append(' ').append(builtAs(w,g)).append(',');
                sb.append(" none ").append(builtAs(w,null)).append(spacingLosses(w)>0?"; "+spacingLosses(w)+" of the built ones then lost to SPACING":"").append('\n');
            }
            if(!zones.isEmpty()) {
                sb.append("  deep zones tried/built:");
                for(var e:zones.entrySet())sb.append(' ').append(e.getKey()).append(' ').append(e.getValue()[0]).append('/').append(e.getValue()[1]).append(',');
                sb.append('\n');
            }
            if(reachN>0)sb.append(String.format(Locale.ROOT,"  GREAT-size spines stopped short: %d attempts, mean path reached %.0f, max %.0f (needs %d)%n",reachN,reachSum/reachN,reachMax,Size.GREAT.minPath));
            return sb.toString();
        }
    }

    // ------------------------------------------------------------------------------------------------ the planet
    private final List<Den> dens;private final Map<Long,int[]> bins;private final String census;
    private final int candidateNodes,sitedCells;private final Map<Reject,Integer> rejected;private final Tally tally;
    /** The accepted lattice picks the dens were built from, in id order: the whole outcome of the slow part of the siting (BD fix2, the sidecar cache). */
    private final List<Placement> placements;private final boolean fromCache;
    /** The other-cave answer for every chunk the accepted dens' builds asked about (BD fix2d): what the sidecar stores so a replay needs no cave system at all. */
    private final Map<Long,Boolean> caveAnswers;
    /** One accepted den's build inputs: the cell's hash, the mouth column, the heading and the wanted size. {@link #build} turns it into the same den every time. */
    record Placement(long cell,int x,int z,double heading,Size want) {}

    public static BearDens of(PlanetModel model){return model.bearDens();}

    // ------------------------------------------------------------------------------------------------ who lives there (BD-7, BEAR-DENS 5.4a)
    /** What a den holds when its chunk is generated. Pure from the den, so the same world stocks the same dens. */
    public enum Stock {EMPTY,SOW_WITH_CUBS,EXPECTING_SOW,LONE_BOAR,LONE_YOUNG}
    /** The shares of the stock, in per mille, in the order of {@link Stock}: 25 % empty, 40 % sow with cubs, 10 % expecting sow, 15 % lone boar, 10 % lone young bear. */
    public static final int[] STOCK_PERMILLE={250,400,100,150,100};
    private static final long STOCK_SALT=0x5B2E7A19C4D3F061L;
    /** The stock from a den seed, by the shares of {@link #STOCK_PERMILLE} (they sum to 1000). */
    public static Stock stock(long seed) {
        int r=(int)Math.floorMod(Noise.mix(seed^STOCK_SALT),1000L),acc=0;
        var all=Stock.values();
        for(int i=0;i<all.length;i++){acc+=STOCK_PERMILLE[i];if(r<acc)return all[i];}
        return Stock.LONE_YOUNG;
    }
    /** The seed of a den: its fingerprint (which holds its id, size, mouth and every shape), so two dens never share one by accident. */
    public static long stockSeed(Den d){return Noise.mix((long)d.fingerprint().hashCode()*0x9E3779B97F4A7C15L^d.id);}
    public static Stock stock(Den d){return stock(stockSeed(d));}
    /** The cells (x, y, z of the air above the floor) a cub can lie on, in a fixed order: the {@code NOOK} floor cells beside the bed head, which lie
     *  within four blocks of it by construction (the alcove box). No level is read. */
    public static List<int[]> nookCells(Den d) {
        var out=new ArrayList<int[]>();
        for(int x=d.nestX-4;x<=d.nestX+4;x++)for(int z=d.nestZ-4;z<=d.nestZ+4;z++)
            if(d.code(x,d.nestY,z)==Code.NOOK&&d.code(x,d.nestY+1,z)==Code.AIR)out.add(new int[]{x,d.nestY+1,z});
        return List.copyOf(out);
    }
    /** Whether this chunk (chunk coordinates) is the one that places the den's family: the chunk holding the bed head, and no other. */
    public static boolean holdsBedHead(Den d,int chunkX,int chunkZ){return Math.floorDiv(d.nestX,16)==chunkX&&Math.floorDiv(d.nestZ,16)==chunkZ;}

    /** The inclusive range of candidate-cell indices (both axes) that cover the planet. */
    public static int[] cellRange(PlanetModel model) {
        int side=model.config.side(),range=model.config.topology()==PlanetConfig.Topology.CUBE?2*side:side/2;
        return new int[]{Math.floorDiv(-range,CELL),Math.floorDiv(range,CELL)};
    }
    /** Siting from a model: the candidate grid, the lattice, the rules of 3.1, the skeleton. Cost, measured on SMALL 847 (166464 lattice nodes, 37 dens, -Xmx3g,
     *  headless): about 7.5 s of siting proper once the other cave systems are built. The first {@code otherCave} read builds them (another 21 s, all in the
     *  other systems' own lazy constructors); chunk generation pays that build whether or not there are dens, and the warm thread overlaps it with the load. */
    BearDens(PlanetModel model){this(model,cellRange(model)[0],cellRange(model)[0],cellRange(model)[1],cellRange(model)[1]);}
    /** Measurement plumbing (BD-17): siting over the candidate cells cellX0..cellX1, cellZ0..cellZ1 (inclusive) only; no rule differs from the planet's. */
    public static BearDens window(PlanetModel model,int cellX0,int cellZ0,int cellX1,int cellZ1){return new BearDens(model,cellX0,cellZ0,cellX1,cellZ1);}
    BearDens(PlanetModel model,int cellX0,int cellZ0,int cellX1,int cellZ1) {
        Objects.requireNonNull(model);
        var terrain=new ModelTerrain(model);
        var rejects=new EnumMap<Reject,Integer>(Reject.class);
        var placed=new ArrayList<Den>();var picks=new ArrayList<Placement>();int candidates=0,sited=0;var answers=new TreeMap<Long,Boolean>();
        var count=new Tally();
        for(int cz=cellZ0;cz<=cellZ1;cz++) for(int cx=cellX0;cx<=cellX1;cx++) {
            long cell=Noise.mix(model.seed^SALT^((long)cx*0x9E3779B97F4A7C15L)^((long)cz*0xC2B2AE3D27D4EB4FL));
            double jx=Noise.unit(cell^1)*(CELL-LATTICE*STEP),jz=Noise.unit(cell^2)*(CELL-LATTICE*STEP);
            Facts bestFacts=null;int bx=0,bz=0;double bestScore=-1;Reject firstReject=null;
            for(int j=0;j<LATTICE;j++) for(int i=0;i<LATTICE;i++) {
                int x=(int)Math.floor(cx*CELL+jx+i*STEP+STEP/2.0),z=(int)Math.floor(cz*CELL+jz+j*STEP+STEP/2.0);
                if(!terrain.inside(x-4,z-4,x+4,z+4))continue;
                candidates++;
                var f=terrain.facts(x,z);
                if(f==null){rejects.merge(Reject.DRY,1,Integer::sum);continue;}
                var why=siteRule(f);
                if(why!=null){rejects.merge(why,1,Integer::sum);if(firstReject==null)firstReject=why;continue;}
                double score=f.moisture+SCORE_SLOPE_WEIGHT*(1-Math.abs(f.slope-SCORE_SLOPE_TARGET))+(terrain.riverNear(x,z)?.25:0)+Noise.unit(cell^(j*LATTICE+i+10))*.05;
                if(score>bestScore){bestScore=score;bestFacts=f;bx=x;bz=z;}
            }
            if(bestFacts==null)continue;
            sited++;
            if(Noise.unit(cell^3)>=ACCEPT){rejects.merge(Reject.CHANCE,1,Integer::sum);continue;}
            double[] up=terrain.uphill(bx,bz);
            double heading=Math.atan2(up[1],up[0])+(Noise.unit(cell^4)-.5)*Math.toRadians(60);
            double u=Noise.unit(cell^5);
            Size want=u<SIZE_SMALL?Size.SMALL:u<SIZE_SMALL+SIZE_LONG?Size.LONG:Size.GREAT;
            var why=new Reject[1];
            terrain.asked.clear();
            var den=build(terrain,cell,placed.size(),bx,bz,heading,want,why,count);
            if(den==null){rejects.merge(why[0]==null?Reject.LAYOUT:why[0],1,Integer::sum);continue;}
            // Home chunks must be free of every other cave; build() already refused any chunk another system touches.
            boolean clash=false;
            for(var other:placed)if(near(other,den)){clash=true;break;}
            if(clash){rejects.merge(Reject.SPACING,1,Integer::sum);count.spacingLoss(want);continue;}
            placed.add(den);picks.add(new Placement(cell,bx,bz,heading,want));answers.putAll(terrain.asked);
        }
        dens=List.copyOf(placed);bins=index(dens);placements=List.copyOf(picks);fromCache=false;caveAnswers=Collections.unmodifiableMap(answers);
        candidateNodes=candidates;sitedCells=sited;rejected=Map.copyOf(rejects);tally=count;
        var bySize=new EnumMap<Size,Integer>(Size.class);double sum=0,bedMax=0;
        for(var d:dens){bySize.merge(d.size,1,Integer::sum);sum+=d.pathLength;bedMax=Math.max(bedMax,d.bedPathDistance);}
        census=String.format(Locale.ROOT,"%d bear dens (small %d, long %d, great %d) from %d lattice nodes in %d cells; mean path %.1f, max bed path %.1f (builder formula, not a walk); rejected %s",
                dens.size(),bySize.getOrDefault(Size.SMALL,0),bySize.getOrDefault(Size.LONG,0),bySize.getOrDefault(Size.GREAT,0),candidates,sited,
                dens.isEmpty()?0:sum/dens.size(),bedMax,rejects);
    }
    /** The cached siting replayed: the accepted picks are rebuilt in order by {@link #build} (a pure function of the pick and the terrain, so the dens are the
     *  siting's own), and the lattice scan of the whole planet, the slow part, is skipped. */
    private BearDens(PlanetModel model,Cached c) throws java.io.IOException {
        var terrain=new ModelTerrain(model);var count=new Tally();var placed=new ArrayList<Den>();terrain.known=c.answers;
        for(var pick:c.picks) {
            var den=build(terrain,pick.cell(),placed.size(),pick.x(),pick.z(),pick.heading(),pick.want(),new Reject[1],count);
            if(den==null) throw new java.io.IOException("cached den "+placed.size()+" does not build");
            placed.add(den);
        }
        dens=List.copyOf(placed);bins=index(dens);placements=List.copyOf(c.picks);fromCache=true;caveAnswers=c.answers;
        candidateNodes=c.candidates;sitedCells=c.sited;rejected=c.rejected;tally=count;census=c.census;
    }
    /** Whether this siting was replayed from the sidecar cache rather than scanned (tests and the log). */
    public boolean fromCache(){return fromCache;}

    // ------------------------------------------------------------------------------------------------ the sidecar cache (BD fix2)
    private static final int SIDECAR_MAGIC=0x42445343,SIDECAR_FORMAT=2;
    private record Cached(List<Placement> picks,int candidates,int sited,Map<Reject,Integer> rejected,String census,Map<Long,Boolean> answers) {}
    /** The siting of the whole planet, from the sidecar file when it holds this planet's (seed, algorithm version, fingerprint, window) and rebuilds cleanly, else
     *  scanned and the file written for the next load. A missing, stale, corrupt or unwritable sidecar only costs the scan: it never fails the build. The file is
     *  not a snapshot FORMAT; the planet snapshot is untouched. */
    static BearDens sitedOrCached(PlanetModel model,java.nio.file.Path sidecar) {
        int[] r=cellRange(model);
        return sitedOrCached(model,sidecar,r[0],r[0],r[1],r[1]);
    }
    static BearDens sitedOrCached(PlanetModel model,java.nio.file.Path sidecar,int cellX0,int cellZ0,int cellX1,int cellZ1) {
        if(sidecar==null) return new BearDens(model,cellX0,cellZ0,cellX1,cellZ1);
        byte[] previous=null;
        boolean writable=false;
        try {
            sidecar=sidecar.toAbsolutePath();
            previous=sidecarBytes(sidecar,false);
            writable=previous==null||samePlanet(previous,model);
            if(writable&&previous!=null) {
                var c=readSidecar(previous,cellX0,cellZ0,cellX1,cellZ1);
                if(c!=null) return new BearDens(model,c);
            }
        } catch(java.io.IOException|RuntimeException e) {/* stale or damaged: scan again */}
        var sited=new BearDens(model,cellX0,cellZ0,cellX1,cellZ1);
        if(writable) try {writeSidecar(sidecar,previous,model,sited,cellX0,cellZ0,cellX1,cellZ1);} catch(java.io.IOException|RuntimeException e) {/* read-only folder: the next load scans again */}
        return sited;
    }
    /** Null means absent. Refuse redirects, including NTFS junctions (directory and other), even above a missing parent. */
    private static byte[] sidecarBytes(Path path,boolean createParents) throws IOException {
        Path dir=path.getRoot();
        for(Path name:path.getParent()) {
            if(name.toString().equals("..")) throw new IOException("ambiguous bear den parent");
            dir=dir.resolve(name);
            if(Files.notExists(dir,LinkOption.NOFOLLOW_LINKS)) {
                if(!createParents) return null;
                Files.createDirectory(dir);
            }
            var attrs=Files.readAttributes(dir,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!attrs.isDirectory()||attrs.isOther()||attrs.isSymbolicLink()) throw new IOException("unsafe bear den parent");
        }
        if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS)) return null;
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.isOther()||attrs.isSymbolicLink()||attrs.size()>16L*1024*1024)
            throw new IOException("unsafe bear den sidecar");
        try(var in=new java.io.DataInputStream(Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS))) {
            byte[] raw=new byte[(int)attrs.size()];
            in.readFully(raw);
            if(in.read()!=-1) throw new IOException("bear den sidecar changed");
            return raw;
        }
    }
    /** A damaged payload can be repaired only if the complete identity header belongs to this planet. */
    private static boolean samePlanet(byte[] raw,PlanetModel model) throws IOException {
        var in=new java.io.DataInputStream(new java.io.ByteArrayInputStream(raw));
        return in.readInt()==SIDECAR_MAGIC&&in.readInt()==SIDECAR_FORMAT&&in.readInt()==PlanetModel.ALGORITHM_VERSION
                &&in.readLong()==model.seed&&in.readLong()==model.fingerprint();
    }
    private static void writeSidecar(Path path,byte[] previous,PlanetModel model,BearDens b,int x0,int z0,int x1,int z1) throws java.io.IOException {
        var bytes=new java.io.ByteArrayOutputStream();
        try(var out=new java.io.DataOutputStream(bytes)) {
            out.writeInt(SIDECAR_MAGIC);out.writeInt(SIDECAR_FORMAT);out.writeInt(PlanetModel.ALGORITHM_VERSION);out.writeLong(model.seed);out.writeLong(model.fingerprint());
            out.writeInt(x0);out.writeInt(z0);out.writeInt(x1);out.writeInt(z1);
            out.writeInt(b.placements.size());
            for(var p:b.placements){out.writeLong(p.cell());out.writeInt(p.x());out.writeInt(p.z());out.writeDouble(p.heading());out.writeUTF(p.want().name());}
            out.writeInt(b.candidateNodes);out.writeInt(b.sitedCells);out.writeInt(b.rejected.size());
            for(var e:new TreeMap<>(b.rejected).entrySet()){out.writeUTF(e.getKey().name());out.writeInt(e.getValue());}
            out.writeUTF(b.census);
            out.writeInt(b.caveAnswers.size());
            for(var e:b.caveAnswers.entrySet()){out.writeLong(e.getKey());out.writeBoolean(e.getValue());}
        }
        var body=bytes.toByteArray();
        var crc=new java.util.zip.CRC32();crc.update(body);
        var all=new java.io.ByteArrayOutputStream();all.writeBytes(body);
        try(var out=new java.io.DataOutputStream(all)) {out.writeLong(crc.getValue());}
        // Siting can take seconds. Do not replace a new occupant or a concurrent repair.
        if(!Arrays.equals(previous,sidecarBytes(path,true))) return;
        var tmp=Files.createTempFile(path.getParent(),"bear-dens-",".tmp");
        try {
            Files.write(tmp,all.toByteArray(),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            if(previous==null) Files.move(tmp,path);
            else Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(tmp);}
    }
    /** A verified planet's cached siting, or null for another window. Throws on a damaged payload. */
    private static Cached readSidecar(byte[] raw,int x0,int z0,int x1,int z1) throws java.io.IOException {
        if(raw.length<8) throw new java.io.IOException("bear den sidecar truncated");
        var crc=new java.util.zip.CRC32();crc.update(raw,0,raw.length-8);
        long stored=new java.io.DataInputStream(new java.io.ByteArrayInputStream(raw,raw.length-8,8)).readLong();
        if(stored!=crc.getValue()) throw new java.io.IOException("bear den sidecar checksum");
        var in=new java.io.DataInputStream(new java.io.ByteArrayInputStream(raw,0,raw.length-8));
        in.skipNBytes(3*Integer.BYTES+2*Long.BYTES); // checked by samePlanet
        if(in.readInt()!=x0||in.readInt()!=z0||in.readInt()!=x1||in.readInt()!=z1) return null;
        int n=in.readInt();if(n<0||n>1_000_000||n>in.available()/26) throw new java.io.IOException("bear den sidecar count");
        var picks=new ArrayList<Placement>(n);
        for(int i=0;i<n;i++) picks.add(new Placement(in.readLong(),in.readInt(),in.readInt(),in.readDouble(),Size.valueOf(in.readUTF())));
        int cand=in.readInt(),sited=in.readInt(),m=in.readInt();
        var rej=new EnumMap<Reject,Integer>(Reject.class);
        for(int i=0;i<m;i++) rej.put(Reject.valueOf(in.readUTF()),in.readInt());
        var census=in.readUTF();
        int na=in.readInt();if(na<0||na>2_000_000||na!=in.available()/9) throw new java.io.IOException("bear den sidecar answers");
        var answers=new HashMap<Long,Boolean>(na*2);
        for(int i=0;i<na;i++){long k=in.readLong();answers.put(k,in.readBoolean());}
        if(in.available()!=0) throw new java.io.IOException("bear den sidecar trailing data");
        return new Cached(picks,cand,sited,Map.copyOf(rej),census,Collections.unmodifiableMap(answers));
    }
    /** Fixture constructor for tests and the block adapter: exactly these dens. */
    public BearDens(List<Den> dens){this.dens=List.copyOf(dens);bins=index(this.dens);placements=List.of();fromCache=false;census="fixture:"+dens.size();caveAnswers=Map.of();candidateNodes=0;sitedCells=0;rejected=Map.of();tally=new Tally();}

    private static boolean near(Den a,Den b) {
        if(a.maxX<b.minX-8||b.maxX<a.minX-8||a.maxZ<b.minZ-8||b.maxZ<a.minZ-8)return false;
        for(var s:a.shapes)for(var o:b.shapes)
            if(s.minX<=o.maxX+8&&o.minX<=s.maxX+8&&s.minZ<=o.maxZ+8&&o.minZ<=s.maxZ+8&&s.minY<=o.maxY+8&&o.minY<=s.maxY+8)return true;
        return false;
    }
    private static Map<Long,int[]> index(List<Den> dens) {
        var building=new HashMap<Long,List<Integer>>();
        for(int id=0;id<dens.size();id++) {var d=dens.get(id);
            for(int bz=Math.floorDiv(d.minZ,BIN);bz<=Math.floorDiv(d.maxZ,BIN);bz++)for(int bx=Math.floorDiv(d.minX,BIN);bx<=Math.floorDiv(d.maxX,BIN);bx++)
                building.computeIfAbsent(chunk(bx,bz),k->new ArrayList<>()).add(id);
        }
        var out=new HashMap<Long,int[]>();for(var e:building.entrySet())out.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        return Map.copyOf(out);
    }
    public List<Den> dens(){return dens;}
    public String census(){return census;}
    /** Lattice nodes scored, 448-block cells that had a node passing every sample rule (the suitable ground the density is read against), and the turn-aways by reason. */
    public int candidateNodes(){return candidateNodes;}
    public int sitedCells(){return sitedCells;}
    public Map<Reject,Integer> rejected(){return rejected;}
    /** Every build attempt of the siting, by wanted size, size tried and reason (BD-17, measurement only). */
    public Tally tally(){return tally;}
    /** Dens that have a part inside the chunk whose north-west block is (minX, minZ). */
    public List<Den> in(int minX,int minZ) {
        int[] ids=bins.get(chunk(Math.floorDiv(minX,BIN),Math.floorDiv(minZ,BIN)));
        if(ids==null)return List.of();
        var out=new ArrayList<Den>();
        for(int id:ids){var d=dens.get(id);if(d.touchesChunk(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)))out.add(d);}
        return List.copyOf(out);
    }
    public boolean touches(int minX,int minZ){return !in(minX,minZ).isEmpty();}
    public Code code(int x,int y,int z) {
        for(var d:in(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16)){var c=d.code(x,y,z);if(c!=Code.KEEP)return c;}
        return Code.KEEP;
    }

    // ------------------------------------------------------------------------------------------------ the model's terrain
    /** Test hook: told the type of every cave system the siting asks {@code touches} of (so builds it); null in production. */
    static volatile java.util.function.Consumer<CaveRegistry.Type> touchProbe;
    private static final class ModelTerrain implements Terrain {
        final PlanetModel m;final int sea;
        final Map<Long,Boolean> cave=new HashMap<>();
        /** The answers the current pick's build has consulted, and (replay only) the answers the sidecar recorded for the accepted picks. */
        final Map<Long,Boolean> asked=new HashMap<>();
        Map<Long,Boolean> known;
        CaveRegistry registry;
        ModelTerrain(PlanetModel m){this.m=m;sea=m.config.seaLevel();}
        @Override public int sea(){return sea;}
        @Override public int ground(int x,int z){return m.column(x,z).top(sea);}
        @Override public boolean wet(int x,int z){var c=m.column(x,z);return c.height()<=sea||Double.isFinite(c.water())||c.channelBuilt(sea);}
        @Override public boolean inside(int x0,int z0,int x1,int z1) {
            int side=m.config.side();
            if(m.config.topology()==PlanetConfig.Topology.CUBE)return CubeAtlas.containsBox(side,x0,z0,x1,z1);
            return x0>=-side/2+16&&x1<side/2-16&&z0>=-side/2+16&&z1<side/2-16;
        }
        @Override public boolean otherCave(int cx,int cz) {
            long k=chunk(cx,cz);
            Boolean v=cave.get(k);
            if(v==null) {
                Boolean recorded=known==null?null:known.get(k);
                v=recorded!=null?recorded:live(cx,cz);
                cave.put(k,v);
            }
            asked.put(k,v);
            return v;
        }
        /** The live answer: the systems in carve order, each asked {@code touches}, which a system may answer lazily
         *  without building itself ({@link CaveRegistry.System} for the mechanical caves). */
        private boolean live(int cx,int cz) {
            if(registry==null)registry=CaveRegistry.of(m);
            for(var s:registry.systems()) {
                if(s.type()==CaveRegistry.Type.BACKGROUND_POROSITY||s.type()==CaveRegistry.Type.BEAR_DEN)continue;
                var probe=touchProbe;if(probe!=null)probe.accept(s.type());
                if(s.touches(cx*16,cz*16))return true;
            }
            return false;
        }
        @Override public boolean carbonate(int x,int y,int z){var u=m.lithology.unit(x,z,y);return u==Lithology.Unit.LIMESTONE||u==Lithology.Unit.KARST;}
        @Override public boolean forest(int x,int z){return m.column(x,z).moisture()>=BEAR_WET;}
        @Override public double meanC(int x,int z) {
            int cell=m.grid.cellAt(x+.5,z+.5);return climate(m,cell,ground(x,z))[0];
        }
        boolean riverNear(int x,int z) {
            for(int k=0;k<8;k++){double a=k*Math.PI/4;var c=m.column((int)(x+Math.cos(a)*150),(int)(z+Math.sin(a)*150));if(c.channelDistance()<2.5&&c.riverWater()>sea)return true;}
            return false;
        }
        double[] uphill(int x,int z) {
            double gx=m.column(x+8,z).height()-m.column(x-8,z).height(),gz=m.column(x,z+8).height()-m.column(x,z-8).height();
            return Math.hypot(gx,gz)<1e-6?new double[]{1,0}:new double[]{gx,gz};
        }
        Facts facts(int x,int z) {
            int cell=m.grid.cellAt(x+.5,z+.5);
            // a cheap coarse screen before the fine column is built
            if(m.height(cell)<=sea+4||m.moisture(cell)<BEAR_WET-.2||m.temperature(cell)<=BEAR_COLDEST-.15||m.temperature(cell)>BEAR_WARMEST+.15)return null;
            var c=m.column(x,z);
            double gx=m.column(x+8,z).height()-m.column(x-8,z).height(),gz=m.column(x,z+8).height()-m.column(x,z-8).height();
            double slope=Math.hypot(gx,gz)/16;
            boolean near=false;double drop=1e9;
            for(int k=0;k<8&&!near;k++) {
                double a=k*Math.PI/4;int bx=(int)Math.floor(x+Math.cos(a)*24),bz=(int)Math.floor(z+Math.sin(a)*24);
                var o=m.column(bx,bz);
                if(o.height()<=sea||Double.isFinite(o.water())||o.channelBuilt(sea))near=true;
                else if(o.channelDistance()<8&&o.riverWater()>sea)drop=Math.min(drop,c.top(sea)-o.riverWater());
            }
            var clim=climate(m,cell,c.top(sea));
            boolean seasonless=clim[1]>=10||clim[2]-clim[1]<6;
            var prov=m.geology.province(cell);
            boolean icy=clim[0]<MEAN_MIN_C-6||c.temperature()<=BEAR_COLDEST-.15;
            return new Facts(c.height(),sea,c.height()<=sea||Double.isFinite(c.water()),near,c.moisture(),c.temperature(),clim[0],seasonless,slope,icy,
                    prov==Geology.Province.VOLCANIC,drop);
        }
    }

    /** Annual mean, coldest and warmest air temperature (C) of a cell lowered to height y, from the model's own seasonal law. */
    static double[] climate(PlanetModel m,int cell,double y) {
        double sum=0,min=Double.MAX_VALUE,max=-Double.MAX_VALUE,lapse=LAPSE_C_PER_BLOCK*(m.height(cell)-y);
        for(int k=0;k<8;k++) {
            double v=SurfaceMicroclimate.airCelsius(m,cell,k*Year.TICKS/8)+lapse;
            sum+=v;min=Math.min(min,v);max=Math.max(max,v);
        }
        return new double[]{sum/8,min,max};
    }
}
