package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

/** The first scale of the termite field: COLONIES. {@link TermiteMounds} used to be one scale only, a hard-core
 *  competition over a very dense parent set, so every patch of carrying ground filled to the same spacing and the
 *  mounds stood "everywhere in a given area". The real pattern has two scales: colonies gather on favoured ground with
 *  wide empty country between, and inside a colony competition keeps neighbours apart. This class is the first, and it
 *  is a GATE on candidates before the competition, so the competition code is untouched.
 *
 *  A colony belongs to a cell of a lattice of {@link #COLONY_CELL} blocks. The cell hashes {@link #SITES} positions
 *  anywhere in itself, takes the one with the best strength, and founds a colony there only if that ground is
 *  favoured ({@link #FOUND_LOW}), has ground round it (the ring check, which drops stubs on a bank), and survives a
 *  keep draw that follows the ground and a slow district noise. Its shape is an ellipse whose long axis lies along the
 *  contour of the ground.
 *
 *  Pure: ground comes in through {@link Ground}, so tests run with no planet. A colony is a function of the seed, the
 *  cell and the ground at fixed points, with no order and no neighbour, so a cached value can be dropped and rebuilt. */
public final class TermiteColonies {
    /** The lattice of colony cells, in blocks. Prime, so nothing lines up with a chunk or a placement tile. */
    public static final int COLONY_CELL=331;
    /** Sites drawn per cell, of which the strongest is the colony's. */
    public static final int SITES=3;
    /** Least strength of the best site: favoured ground, read from the same terms as the field, FX-23's fall included. */
    public static final double FOUND_LOW=.10;
    /** The ring: how far round the site it is read, how many samples, and how many must carry a field. */
    public static final double RING_R=60;
    public static final int RING_N=8,RING_NEED=4;
    /** The district noise: its wavelength, and the share of colonies that the barest district keeps. */
    public static final double DISTRICT_WAVE=1700,DISTRICT_LOW=.35;
    /** A colony's reach: R = R_MIN + R_SPAN * u^1.5, aspect 1 to ASPECT_MAX. */
    public static final double R_MIN=60,R_SPAN=105,ASPECT_MAX=2.2;
    /** The wavelength of the noise that roughens a colony's edge, and how much (a factor 1 +- EDGE_AMP/2). */
    public static final double EDGE_WAVE=37,EDGE_AMP=.45;
    /** The share of candidates that settle outside every colony, a rare lone mound. */
    public static final double SOLITARY=.0005;
    /** Membership at which a candidate is surely taken, and the width over which it thins to nothing at q = 1. */
    public static final double CORE_Q=.75;
    /** The old mound of each colony: height 3.2 plus up to 3.4 on the best ground, and the vigour that beats every
     *  lattice candidate (those are under 1). */
    public static final double OLD_BASE=3.2,OLD_SPAN=3.4,OLD_VIGOUR=2;
    /** The furthest a colony's membership can be under 1 from its site: the long half-axis over the least edge factor.
     *  Under {@link #COLONY_CELL}, so the 3 x 3 cells round a point hold every colony that can touch it. */
    public static final double REACH=(R_MIN+R_SPAN)*Math.sqrt(ASPECT_MAX)/(1-EDGE_AMP/2);
    private static final long SALT=0x7C01_0A15L;
    /** How far apart the contour gradient reads, and the height difference under which ground counts as flat. */
    private static final int SLOPE_SPAN=32;
    private static final double FLAT_RISE=2;

    /** What a colony needs to know of the ground, in blocks. {@code potential} is the coarse country read (0 where the
     *  cell is not country at all); {@code strength} the full column strength; {@code height} the ground's height. */
    public interface Ground {
        double potential(double x,double z);
        double strength(int x,int z);
        double height(int x,int z);
    }

    /** A colony: its id (never 0), its site and old mound, its half-axes, the long axis as a direction, and the
     *  strength of its best site. {@code none()} is the marker of a cell with no colony. */
    public record Colony(long id,double x,double z,double a,double b,double cos,double sin,double strength,double oldHeight) {
        public boolean none() {return id==0;}
        /** The membership of a point before the edge noise: 0 at the site, 1 on the ellipse. */
        public double q(double px,double pz) {
            double dx=px-x,dz=pz-z;
            double along=dx*cos+dz*sin,across=-dx*sin+dz*cos;
            return Math.hypot(along/a,across/b);
        }
    }
    private static final Colony NONE=new Colony(0,0,0,1,1,1,0,0,0);
    private static final Colony[] EMPTY=new Colony[0];

    /** Membership of a point: the smallest q over the colonies given, roughened by the edge factor, and the colony it
     *  belongs to. {@code id} is 0 and {@code q} is {@link Double#POSITIVE_INFINITY} where none reaches. */
    public record Member(double q,long id) {}

    private final long seed;
    private final Ground ground;
    private final ConcurrentHashMap<Long,Colony> cells=new ConcurrentHashMap<>();
    private static final int CELLS_HELD=16384;
    /** TM-3. Cells made (not read back from the cache) since the process began: the counter a finder's test reads to
     *  hold a look to at most one cold cell. Counts only; nothing reads it in play. */
    public static final java.util.concurrent.atomic.LongAdder CELL_DRAWS=new java.util.concurrent.atomic.LongAdder();

    public TermiteColonies(long seed,Ground ground) {this.seed=seed;this.ground=ground;}

    private static long key(int cx,int cz) {return (long)cx<<32^(cz&0xFFFFFFFFL);}

    /** The colony of a cell, or the none marker. Pure in the seed, the cell and the ground. */
    public Colony cell(int cx,int cz) {
        long k=key(cx,cz);
        var held=cells.get(k);
        if(held!=null) return held;
        CELL_DRAWS.increment();
        var made=found(cx,cz);
        if(cells.size()>CELLS_HELD) cells.clear();
        cells.putIfAbsent(k,made);
        return made;
    }

    /** TM-3. The colony of a cell if it is already cached, else null: a read that never draws, for a caller that has
     *  a budget for cold cells (a mob's look, a spawn rule). A cell with no colony answers the none marker, not null. */
    public Colony cellIfCached(int cx,int cz) {return cells.get(key(cx,cz));}

    private Colony found(int cx,int cz) {
        long h=Noise.mix(seed^SALT^(cx*0x9E3779B97F4A7C15L)^(cz*0xC2B2AE3D27D4EB4FL));
        double[] sx=new double[SITES],sz=new double[SITES];
        boolean any=false;
        for(int k=0;k<SITES;k++) {
            sx[k]=(cx+Noise.unit(h^(0x10+2*k)))*COLONY_CELL;
            sz[k]=(cz+Noise.unit(h^(0x11+2*k)))*COLONY_CELL;
            if(ground.potential(sx[k],sz[k])>0) any=true;
        }
        if(!any) return NONE;
        double best=-1;int at=-1;
        for(int k=0;k<SITES;k++) {
            if(ground.potential(sx[k],sz[k])<=0) continue;
            double s=ground.strength((int)Math.floor(sx[k]),(int)Math.floor(sz[k]));
            if(s>best) {best=s;at=k;}
        }
        if(at<0||best<FOUND_LOW) return NONE;
        double x=sx[at],z=sz[at];
        // The ring: ground round the site, so a colony is not a stub on a bank.
        double turn=2*Math.PI*Noise.unit(h^0x20);
        int carry=0;
        for(int k=0;k<RING_N;k++) {
            double a=turn+2*Math.PI*k/RING_N;
            if(ground.strength((int)Math.floor(x+RING_R*Math.cos(a)),(int)Math.floor(z+RING_R*Math.sin(a)))>=TermiteMounds.FIELD_LOW) carry++;
        }
        if(carry<RING_NEED) return NONE;
        double keep=district(x,z)*(.25+.75*Noise.smooth(Noise.clamp(best/TermiteMounds.FORAGE_FULL,0,1)));
        if(Noise.unit(h^0x21)>=keep) return NONE;
        double r=R_MIN+R_SPAN*Math.pow(Noise.unit(h^0x22),1.5);
        double aspect=1+(ASPECT_MAX-1)*Noise.unit(h^0x23);
        double a=r*Math.sqrt(aspect),b=r/Math.sqrt(aspect);
        // The long axis lies along the contour: across the gradient of the ground, or a hashed bearing where it is flat.
        int ix=(int)Math.floor(x),iz=(int)Math.floor(z);
        double gx=ground.height(ix+SLOPE_SPAN,iz)-ground.height(ix-SLOPE_SPAN,iz);
        double gz=ground.height(ix,iz+SLOPE_SPAN)-ground.height(ix,iz-SLOPE_SPAN);
        double bearing=Math.hypot(gx,gz)<FLAT_RISE?2*Math.PI*Noise.unit(h^0x24):Math.atan2(gz,gx)+Math.PI/2;
        double old=OLD_BASE+OLD_SPAN*Math.pow(Noise.unit(h^0x25),1.2)*(.45+.55*Noise.smooth(Noise.clamp(best/TermiteMounds.FORAGE_FULL,0,1)));
        long id=h==0?1:h;
        return new Colony(id,x,z,a,b,Math.cos(bearing),Math.sin(bearing),best,old);
    }

    /** The district factor, {@link #DISTRICT_LOW} to 1: whole districts busy or bare. */
    public double district(double x,double z) {
        double n=Noise.clamp(.5+.5*Noise.value(seed^SALT^0x31L,x/DISTRICT_WAVE,0,z/DISTRICT_WAVE)/.7,0,1);
        return DISTRICT_LOW+(1-DISTRICT_LOW)*n;
    }

    /** The edge noise, 0..1, at wave {@link #EDGE_WAVE}. */
    public double edge(double x,double z) {
        return Noise.clamp(.5+.5*Noise.value(seed^SALT^0x30L,x/EDGE_WAVE,0,z/EDGE_WAVE),0,1);
    }

    /** The cells {@link #near} reads for a box: {cx0, cx1, cz0, cz1}, inclusive. */
    public static int[] cellRange(double minX,double minZ,double maxX,double maxZ) {
        return new int[]{(int)Math.floor((minX-REACH)/COLONY_CELL),(int)Math.floor((maxX+REACH)/COLONY_CELL),
                (int)Math.floor((minZ-REACH)/COLONY_CELL),(int)Math.floor((maxZ+REACH)/COLONY_CELL)};
    }

    /** Every colony whose reach can touch the box, from the cells that overlap the box grown by {@link #REACH}. */
    public Colony[] near(double minX,double minZ,double maxX,double maxZ) {
        int c0=(int)Math.floor((minX-REACH)/COLONY_CELL),c1=(int)Math.floor((maxX+REACH)/COLONY_CELL);
        int d0=(int)Math.floor((minZ-REACH)/COLONY_CELL),d1=(int)Math.floor((maxZ+REACH)/COLONY_CELL);
        ArrayList<Colony> list=null;
        for(int cz=d0;cz<=d1;cz++) for(int cx=c0;cx<=c1;cx++) {
            var c=cell(cx,cz);
            if(c.none()) continue;
            if(list==null) list=new ArrayList<>();
            list.add(c);
        }
        return list==null?EMPTY:list.toArray(EMPTY);
    }

    /** Membership of a point over the given colonies. Pure in the colonies and the edge noise. */
    public Member member(Colony[] list,double x,double z) {
        if(list.length==0) return new Member(Double.POSITIVE_INFINITY,0);
        double best=Double.POSITIVE_INFINITY;long id=0;
        double e=1+EDGE_AMP*(edge(x,z)-.5);
        for(var c:list) {
            double dx=x-c.x,dz=z-c.z;
            if(dx*dx+dz*dz>REACH*REACH) continue;
            double q=c.q(x,z)*e;
            if(q<best) {best=q;id=c.id();}
        }
        return new Member(best,id);
    }

    /** Membership of a point over the colonies of its own 3 x 3 cells. */
    public Member memberAt(double x,double z) {
        int cx=(int)Math.floor(x/COLONY_CELL),cz=(int)Math.floor(z/COLONY_CELL);
        var list=new ArrayList<Colony>(4);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            var c=cell(cx+dx,cz+dz);
            if(!c.none()) list.add(c);
        }
        return member(list.toArray(EMPTY),x,z);
    }

    /** Whether any colony's ellipse comes within {@code pad} blocks of a point (before the edge noise, which moves an edge
     *  by under a quarter): for a site finder that wants cells a mound can stand in. */
    public boolean reaches(double x,double z,double pad) {
        int cx=(int)Math.floor(x/COLONY_CELL),cz=(int)Math.floor(z/COLONY_CELL);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            var c=cell(cx+dx,cz+dz);
            if(c.none()) continue;
            if(c.q(x,z)<1+pad/Math.min(c.a,c.b)) return true;
        }
        return false;
    }

    /** TM-3. Whether a colony's ellipse comes within {@code pad} blocks of a point, for a rule that runs on every spawn try:
     *  the cells whose colonies can reach it are read from the cache first, and at most {@code cold} cells that are not
     *  cached are drawn (the nearest first) when no cached colony answers. A budget of 0 never draws. A cold cell that the
     *  budget leaves undrawn counts as no colony this try, so the answer can only be a miss that a later try corrects. */
    public boolean reachesCached(double x,double z,double pad,int cold) {
        int c0=(int)Math.floor((x-REACH-pad)/COLONY_CELL),c1=(int)Math.floor((x+REACH+pad)/COLONY_CELL);
        int d0=(int)Math.floor((z-REACH-pad)/COLONY_CELL),d1=(int)Math.floor((z+REACH+pad)/COLONY_CELL);
        ArrayList<int[]> left=null;
        for(int cz=d0;cz<=d1;cz++) for(int cx=c0;cx<=c1;cx++) {
            var c=cellIfCached(cx,cz);
            if(c==null) {if(left==null) left=new ArrayList<>();left.add(new int[]{cx,cz});continue;}
            if(!c.none()&&c.q(x,z)<1+pad/Math.min(c.a(),c.b())) return true;
        }
        if(left==null||cold<=0) return false;
        left.sort(java.util.Comparator.comparingDouble(k->Math.hypot((k[0]+.5)*COLONY_CELL-x,(k[1]+.5)*COLONY_CELL-z)));
        for(int i=0;i<Math.min(cold,left.size());i++) {
            var c=cell(left.get(i)[0],left.get(i)[1]);
            if(!c.none()&&c.q(x,z)<1+pad/Math.min(c.a(),c.b())) return true;
        }
        return false;
    }

    /** The acceptance of a candidate at membership q: full inside {@link #CORE_Q}, thinning to nothing at q = 1. */
    public static double accept(double q) {
        if(!(q<1)) return 0;
        return Noise.smooth(Noise.clamp((1-q)/(1-CORE_Q),0,1));
    }

    /** Whether a candidate with hash {@code h} at (x, z) passes the gate, given the colonies near it. */
    public boolean gate(Colony[] list,long h,double x,double z) {
        var m=member(list,x,z);
        if(m.q()<1) return Noise.unit(h^0x15)<accept(m.q());
        return Noise.unit(h^0x16)<SOLITARY;
    }

    /** Forgets the cell cache: the value is pure, so it is only memory. */
    public void forget() {cells.clear();}
}
