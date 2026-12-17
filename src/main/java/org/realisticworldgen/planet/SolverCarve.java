package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** PLAN-subsurface L5: THE SOLVER'S PASSAGES, CARVED INTO CHUNKS, WITH THEIR WATER. The first piece of the subsurface plan a player can see and enter.
 *
 *  {@link CaveSolver} answers where a passage is (a polyline with a radius profile, a type per segment) and nothing was ever laid from it. This is the
 *  rule that lays it: a chunk asks which segments pass through it, and every block is decided by a signed-distance volume in WORLD coordinates, so
 *  two chunks that share a border decide the cells either side of it from the same numbers and can never seam. The result for one chunk is a
 *  {@link Volume}: a code per cell ({@link #AIR}, {@link #WATER}, {@link #RIM}, protected host {@link #ROCK}, else
 *  {@link #KEEP}), computed from the planet model and nothing else.
 *
 *  <h3>What a cell is</h3>
 *  <ul>
 *  <li><b>The shape.</b> A segment sweeps a section along its polyline in plan (the solver's own contract, {@code CaveSolver#hollowSpans}: round ends,
 *      the axis height and the two half-extents interpolated along it). The section depends on the segment's type: an epiphreatic passage is wide and
 *      low with a flat-ish ceiling (a superellipse over the table) and a keyhole trench in its floor, a phreatic tube an ellipse, a
 *      vadose canyon tall and narrow with a pointed roof, a room a dome over a flat floor, a shaft a vertical cylinder. A 3D value noise (11 and 4.3
 *      blocks) moves the wall by up to {@link #AMP} of the radius, so no passage is a perfect pipe. The noise is a function of the cell's position and the
 *      seed alone, never of the segment, so two segments that overlap agree.</li>
 *  <li><b>The ground.</b> Nothing is carved above the true ground (the top block the generator leaves, {@code Sample#top}). A passage leaves
 *      {@link #ROOF} blocks of rock under it, and at least one block of wall to every neighbouring column's open air; the solver keeps 8
 *      blocks under the COARSE ground, and 3.8 percent of its cells still stand over the true one, so this clip is a rule and not a precaution.
 *      Nothing is carved under {@link #FLOOR_Y} (8 blocks over the world's floor).</li>
 *  <li><b>The water.</b> A hollow cell is water where {@code y + .5 <= WaterTable.headAt(x, z)}, air above: a flooded passage is full, the surface of an
 *      air bell or a lake is flat at the head. Water never stands against air: where the head's own slope would put a water cell beside an air cell
 *      (the head falls a block every few tens of blocks along a passage) the air cell is rock, a one-block rim of {@link #RIM} across the passage
 *      (rimstone: the passage's water steps down by dams, as a travertine terrace's does). Water is never under-cut by an air cell either, and never
 *      stands higher than the ground of a neighbouring column.</li>
 *  <li><b>The entrances.</b> A cave nobody can enter is wasted. Where the solver says a system's water leaves (a spring, a resurgence, a river, lake or sea
 *      mouth: {@code CaveSolver.opening}) or a stream goes under, a throat is cut from the passage to the true ground, flared like a doline's lip near
 *      the top; and a passage whose roof stands within {@link #SKYLIGHT_REACH} blocks of the ground may open a skylight where a room would collapse
 *      or a canyon is roofed thinly. A throat is cut only on dry ground (or where its whole length is flooded to the surface water, as a sea or river mouth
 *      is), never into the sea floor unflooded, and its water is clamped under the rim so it can never be a lake wall.</li>
 *  </ul>
 *
 *  <h3>Order independence</h3>
 *  {@link #volume} reads the planet model only: the {@code Sample}s of the 20 by 20 columns round the chunk, the head, the solver. A chunk's cells and its
 *  neighbours' share the same inputs, so the cells on either side of a border agree. The one repair that looks at neighbours (air beside water becomes
 *  rim) looks at the RAW codes of the cells round it, which a chunk computes for a ring one cell wide round itself. The block pass
 *  ({@code SolverBlocks}) reads only the chunk's own blocks.
 *
 *  <h3>What is NOT here</h3>
 *  No speleothems, no decoration, no cave biome, no wall material beyond the host rock and calcite for a rim. The vanilla carvers are untouched and may overlap
 *  (the union stands, and the carve shields what it laid). A room's breakdown rubble is not laid. Passages of other systems are not read.
 *
 *  Held on the planet ({@link PlanetModel#derive}); the only mutable state is a memo of entrance decisions, each a pure function of the planet. */
public final class SolverCarve {
    /** The codes of a cell. {@link #RIM} is a hollow cell turned to calcite; {@link #ROCK} is owned host wall/roof. */
    public static final byte KEEP=0,AIR=1,WATER=2,RIM=3,ROCK=4;
    /** Blocks the chunk gate grows every passage by: the wall noise (up to {@link #AMP} of a radius of 40) and an entrance's throat. */
    public static final int MARGIN=14;
    /** Largest horizontal reach of a surface form from its owning throat. Must remain no larger than {@link #MARGIN}, the chunk gate's growth. */
    public static final int SURFACE_REACH=12;
    /** The wall noise, as a share of the radius. */
    public static final double AMP=.24;
    /** Rock left over a passage under the true ground, blocks. */
    public static final int ROOF=2;
    /** The lowest block carved: 8 over the world's floor (y=-64). */
    public static final int FLOOR_Y=-56;
    /** The highest block of the world (the generator's {@code WORLD_MIN_Y + WORLD_HEIGHT - 1}). */
    public static final int TOP_Y=703;
    /** A passage whose roof is within this many blocks of the ground may open a skylight. */
    public static final double SKYLIGHT_REACH=12;
    /** Maximum distance opening selection may walk from the nominated vertex along its owning passage. */
    private static final int OPENING_WALK=48;
    /** A rimstone head step may lift its local crest this many cells to retain two blocks of air over the dam. Larger
     *  mismatches remain honestly blocked instead of excavating a tall artificial chamber. */
    static final int RIM_VAULT_MAX=3;
    /** Internal window: the chunk plus two columns. The outer ring supplies hollow sources whose protected shell lands
     *  in the public one-column raw halo. */
    static final int RAW_PAD=2,W=16+2*RAW_PAD;
    /** Mark bits while the volume is being filled. */
    private static final byte HOLLOW=1,ENT=2;
    private static final int[][] ROCK_SHELL={{-1,0,0},{1,0,0},{0,0,-1},{0,0,1},{0,-1,0}};
    private static final int[][] SCAR_SIDE={{-1,0},{1,0},{0,-1},{0,1}};

    private final PlanetModel model;
    private final CaveSolver solver;
    private final CaveBreakdown breakdown;
    private final WaterTable table;
    private final Seg[] segmentGeometries;
    private final long seed;
    private final int sea;
    private final ConcurrentHashMap<Long,Entrance> entrances=new ConcurrentHashMap<>();
    private volatile List<Mouth> allMouths;
    private final ThreadLocal<Volume> last=new ThreadLocal<>();
    /** What this planet's carve has laid, for the smoke's log and the report. */
    public final AtomicLong chunks=new AtomicLong(),hollowCells=new AtomicLong(),waterCells=new AtomicLong(),rimCells=new AtomicLong(),entranceCells=new AtomicLong(),
            entrancesMade=new AtomicLong(),openingsFailed=new AtomicLong(),nanos=new AtomicLong();

    public static SolverCarve of(PlanetModel model) {
        return model.deriveOnce(SolverCarve.class,()->new SolverCarve(model));
    }
    private SolverCarve(PlanetModel model) {
        this.model=model;solver=CaveSolver.of(model);breakdown=CaveBreakdown.of(model);table=solver.table();seed=model.seed;sea=model.config.seaLevel();
        segmentGeometries=new Seg[solver.segmentCount()];
        for(int i=0;i<segmentGeometries.length;i++)segmentGeometries[i]=createSegmentGeometry(i);
    }
    public PlanetModel model() {return model;}
    public CaveSolver solver() {return solver;}

    /** The chunk gate: whether any passage, grown by {@link #MARGIN}, reaches the chunk whose north-west block is (minX, minZ). A binary search in the
     *  solver's bin index and the segments of the bins the chunk's margin touches (0.2 microseconds over the densest ground of MEDIUM). */
    public boolean touches(int minX,int minZ) {return !OFF&&solver.touches(minX,minZ,MARGIN);}
    /** A switch for A/B runs and nothing else: {@code -Drealistic_worldgen.solver.off=true} (gradle: {@code -PsolverOff}) carves nothing, so a smoke run or a digest on the same
     *  code shows what the world is without the solver's passages. Off by default; a player never sets it. */
    public static final boolean OFF=Boolean.getBoolean("realistic_worldgen.solver.off");

    // ------------------------------------------------------------------------------------------------ the noise
    private static final long SALT_A=0x5CA110B5L,SALT_B=0x5CA110B6L,SALT_E=0xE47A4CEL;
    /** The wall noise at a point, -1 to 1. */
    private double wall(double x,double y,double z) {
        return .65*Noise.value(seed^SALT_A,x/11,y/11,z/11)+.35*Noise.value(seed^SALT_B,x/4.3,y/4.3,z/4.3);
    }

    // ------------------------------------------------------------------------------------------------ the sections
    /** The normalised radius of a point of a section: under 1 inside the ideal shape. {@code u} is the lateral offset over the half-width, {@code v} the
     *  height over the axis in half-heights. */
    static double rho(CaveSolver.Type type,double u,double v) {
        double au=Math.abs(u);
        switch(type) {
            case EPIPHREATIC: {
                // wide, low, a flat-ish ceiling (a superellipse over the table) and a keyhole trench under it
                if(v>=0) return Math.cbrt(au*au*au+v*v*v);
                double main=Math.sqrt(u*u+v*v);
                double trench=Math.max(au/.34,-v/1.4);
                return Math.min(main,trench);
            }
            case VADOSE: {
                // tall and narrow, a pointed roof, a rounded floor
                if(v>=0) {
                    if(v>=1) return 2;
                    double w=Math.pow(1-v*v,.8);
                    return Math.max(au/w,v);
                }
                return Math.sqrt(u*u+v*v);
            }
            case ROOM: {
                // a dome over a flat floor
                if(v>=0) return Math.pow(Math.pow(au,2.4)+Math.pow(v,2.4),1/2.4);
                double f=v/.4;
                return Math.sqrt(u*u+f*f*f*f);
            }
            default: return Math.sqrt(u*u+v*v);
        }
    }
    /** How far above and below the axis a type's section reaches, in half-heights. */
    private static double down(CaveSolver.Type t) {return t==CaveSolver.Type.EPIPHREATIC?1.4:t==CaveSolver.Type.ROOM?.4:1;}

    // ------------------------------------------------------------------------------------------------ entrances
    /** A carbonate surface expression cut with a real solver passage. Bounds are inclusive block columns and conservative. */
    public record SurfaceForm(long id,SurfaceKind kind,int system,int segment,int swalletCell,double x,double z,double passageY,
                              double radius,double depth,double axisX,double axisZ,int minX,int minZ,int maxX,int maxZ,int minGround,int maxGround) {
        public boolean boundsContain(int bx,int bz) {return bx>=minX&&bx<=maxX&&bz>=minZ&&bz<=maxZ;}
    }
    public enum SurfaceKind {DOLINE,KARST_WINDOW,BLIND_VALLEY}
    /** A throat cut from a passage to the ground. {@code form} owns the surface bowl; the throat owns the connection and its water. */
    record Entrance(boolean real,double x,double z,double y0,double r0,int top,int kind,int pool,
                    int system,int vertex,int segment,SurfaceForm form) {
        static final Entrance NONE=new Entrance(false,0,0,0,0,0,0,0,-1,-1,-1,null);
    }
    /** Kinds, for the report. */
    public static final int OPENING=1,SKYLIGHT=2;

    /** Stable, immutable surface forms intersecting an inclusive world-column rectangle. The carve and registry remain authoritative for hollowness. */
    public List<SurfaceForm> formsNear(int minX,int minZ,int maxX,int maxZ) {
        var out=new ArrayList<SurfaceForm>();
        if(OFF) return out;
        if(maxX<minX||maxZ<minZ) throw new IllegalArgumentException("reversed surface-form bounds");
        double cx=.5*((double)minX+maxX),cz=.5*((double)minZ+maxZ);
        double reach=.5*Math.max((double)maxX-minX,(double)maxZ-minZ)+MARGIN;
        int[] segIds=solver.segmentsNear(cx,cz,reach);var seenV=new HashSet<Integer>();var seenF=new HashSet<Long>();
        for(int s:segIds) {
            if(solver.type(s)==CaveSolver.Type.SHAFT) continue;
            for(int v:new int[]{solver.vertexA(s),solver.vertexB(s)}) if(solver.opening(v)&&seenV.add(v)) {
                var e=openingEntrance(v);
                if(e.real()&&e.form()!=null&&intersects(e.form(),minX,minZ,maxX,maxZ)&&seenF.add(e.form().id())) out.add(e.form());
            }
            var e=skylight(s);
            if(e.real()&&e.form()!=null&&intersects(e.form(),minX,minZ,maxX,maxZ)&&seenF.add(e.form().id())) out.add(e.form());
        }
        out.sort(java.util.Comparator.comparingLong(SurfaceForm::id));
        return List.copyOf(out);
    }
    private static boolean intersects(SurfaceForm f,int minX,int minZ,int maxX,int maxZ) {
        return f.maxX()>=minX&&f.minX()<=maxX&&f.maxZ()>=minZ&&f.minZ()<=maxZ;
    }

    /** How many model-ground blocks this form removes in a column; zero outside its shape and on standing water, sea or wetland ground. */
    public double surfaceDepth(SurfaceForm f,int x,int z) {
        var sample=model.column(x,z);int ground=sample.top(sea);
        return surfaceDepth(f,x,z,sample,ground);
    }
    private double surfaceDepth(SurfaceForm f,int x,int z,PlanetModel.Sample sample,int ground) {
        boolean surfaceWater=Double.isFinite(sample.fallingWater())||Double.isFinite(sample.water())&&sample.water()>sample.height();
        if(!f.boundsContain(x,z)||surfaceWater||ground<=sea||sample.wetland()>=WETLAND) return 0;
        double dx=x+.5-f.x(),dz=z+.5-f.z(),rho;
        if(f.kind()==SurfaceKind.BLIND_VALLEY) {
            double along=dx*f.axisX()+dz*f.axisZ(),across=-dx*f.axisZ()+dz*f.axisX();
            rho=Math.hypot(along/(f.radius()*(along<0?1.8:.75)),across/f.radius());
        } else rho=Math.hypot(dx,dz)/f.radius();
        if(rho>=1) return 0;
        double cut=f.depth()*(1-rho*rho);
        return cut<.75?0:cut;
    }

    private static long key(int kind,long id) {return (long)kind<<56|id;}
    private int waterTop(PlanetModel.Sample s,int ground) {
        if(Double.isFinite(s.water())&&s.water()>s.height()) return Math.max(ground,(int)Math.floor(s.water()));
        if(Double.isFinite(s.fallingWater())) return Math.max(ground,(int)Math.floor(Double.isFinite(s.riverWater())?s.riverWater():ground));
        return ground<sea?sea:Integer.MIN_VALUE;
    }
    /** Whether the column of (x, z) and eight round it at radius {@code r + 2} are all dry ground (no surface water over them), standing above the sea. */
    private boolean dryAround(double x,double z,double r) {
        double rr=r+2;int wet=0;
        for(int k=-1;k<8;k++) {
            int px=(int)Math.floor(k<0?x:x+Math.cos(k*Math.PI/4)*rr),pz=(int)Math.floor(k<0?z:z+Math.sin(k*Math.PI/4)*rr);
            var s=model.column(px,pz);int g=s.top(sea);
            boolean bad=waterTop(s,g)>g||g<=sea||s.wetland()>=WETLAND;
            // the throat itself stands on dry ground; a bank beside a river may have water on up to two sides of it (the caps keep its air under the bed there)
            if(bad) {if(k<0||++wet>2) return false;}
        }
        return true;
    }
    /** The wetland strength from which ground is not dry enough for a throat: the wetland pass lays shallow pools and mud over it after the carve, and a pit in a marsh is a
     *  pit full of surface water. */
    public static final double WETLAND=.12;
    /** The level a throat's own pool stands at (a block under the lowest ground round it, so no pool is higher than its rim), or MAX where it is flooded to the surface water. */
    private int poolLevel(double x,double z,double r) {
        int low=Integer.MAX_VALUE;
        for(int k=-1;k<8;k++) {
            double rr=r*1.6+1;
            int px=(int)Math.floor(k<0?x:x+Math.cos(k*Math.PI/4)*rr),pz=(int)Math.floor(k<0?z:z+Math.sin(k*Math.PI/4)*rr);
            low=Math.min(low,model.column(px,pz).top(sea));
        }
        return low-1;
    }
    /** A surface form's water stays below the lowest model ground in its complete conservative footprint. */
    private int poolLevel(SurfaceForm f) {return f.minGround()-1;}

    /** The section of a segment at a fraction {@code q} of the way along it: {axis y, half-width, half-height}. */
    private double[] sectionAt(int s,double q) {
        int a=solver.vertexA(s),b=solver.vertexB(s);
        boolean shaft=solver.type(s)==CaveSolver.Type.SHAFT;
        double hwA=modeledHalfExtent(solver.halfWidth(a),false),hwB=modeledHalfExtent(solver.halfWidth(b),false);
        double hhA=modeledHalfExtent(solver.halfHeight(a),shaft),hhB=modeledHalfExtent(solver.halfHeight(b),shaft);
        return new double[]{solver.vy(a)+(solver.vy(b)-solver.vy(a))*q,hwA+(hwB-hwA)*q,hhA+(hhB-hhA)*q};
    }

    /** Retains an authored half-extent exactly; invalid geometry fails during construction instead of becoming a cave. */
    static double modeledHalfExtent(double extent,boolean zeroAllowed) {
        if(!Double.isFinite(extent)||extent<0||!zeroAllowed&&extent==0)
            throw new IllegalArgumentException("invalid solver half-extent "+extent);
        return extent;
    }

    /** The drainage-derived swallet belonging to a system opening, if this opening is the place a real stream goes under. */
    private CaveSolver.Swallet swalletAt(int system,double x,double z) {
        CaveSolver.Swallet best=null;double bd=3;
        for(var n:solver.systems()) if(n.id==system) for(var s:n.swallets) {
            double d=Math.hypot(s.x()-x,s.z()-z);
            if(d<bd) {bd=d;best=s;}
        }
        return best;
    }
    /** The declared narrow-river discharge at this opening vertex, if any. Lake and sea outlets deliberately keep
     *  the complete wet-ring rule; only a routed river can occupy a channel narrower than an entrance throat. */
    private CaveSolver.Discharge riverDischargeAt(int system,double x,double z) {
        for(var network:solver.systems()) if(network.id==system) {
            var discharge=network.discharge;
            return network.stage==0&&discharge.opens()&&discharge.gap()==0
                    &&discharge.kind()==CaveSolver.Outlet.RIVER&&Math.hypot(discharge.x()-x,discharge.z()-z)<.01
                    ?discharge:null;
        }
        return null;
    }
    /** Exact generated surface-river footprint belonging to this declared receiver cell. */
    private boolean receiverRiverSurface(CaveSolver.Discharge discharge,int x,int z) {
        if(discharge==null||model.grid.cellAt(x+.5,z+.5)!=discharge.cell()||!model.rivers.contains(discharge.cell()))return false;
        var sample=model.column(x,z);
        return Double.isFinite(sample.water())&&sample.water()>sample.height()
                ||Double.isFinite(sample.fallingWater())&&Double.isFinite(sample.riverWater());
    }
    private SurfaceForm surfaceForm(SurfaceKind kind,long source,int system,int segment,CaveSolver.Swallet swallet,
                                    double x,double z,double y,double r0,double clearance) {
        double radius,depth,axisX=0,axisZ=0;int swalletCell=-1;
        switch(kind) {
            case KARST_WINDOW -> {radius=Noise.clamp(r0*1.45+clearance*.18,2.5,8);depth=Noise.clamp(clearance+2,3,10);}
            case DOLINE -> {radius=Noise.clamp(r0*2.2+clearance*.25,4,11);depth=Noise.clamp(clearance*.45+2,2.5,7);}
            case BLIND_VALLEY -> {
                int down=model.drainage.downstream(swallet.cell());
                if(down<0||model.grid.face(down)!=model.grid.face(swallet.cell())) return null;
                double[] here=model.grid.block(model.grid.face(swallet.cell()),model.grid.x(swallet.cell()),model.grid.z(swallet.cell()));
                double[] there=model.grid.block(model.grid.face(down),model.grid.x(down),model.grid.z(down));
                double dx=there[0]-here[0],dz=there[1]-here[1],d=Math.hypot(dx,dz);
                if(d<1) return null;
                axisX=dx/d;axisZ=dz/d;
                radius=Noise.clamp(r0*1.7,4,6);depth=Noise.clamp(3+Math.log1p(swallet.flow())*.22,3,7);
                swalletCell=swallet.cell();
            }
            default -> throw new IllegalStateException();
        }
        int pad=(int)Math.ceil(radius*(kind==SurfaceKind.BLIND_VALLEY?1.8:1)+1);
        if(pad>SURFACE_REACH) throw new IllegalStateException("karst surface reach "+pad+" exceeds gate "+SURFACE_REACH);
        int minX=(int)Math.floor(x)-pad,minZ=(int)Math.floor(z)-pad,maxX=(int)Math.floor(x)+pad,maxZ=(int)Math.floor(z)+pad;
        int minGround=Integer.MAX_VALUE,maxGround=Integer.MIN_VALUE;
        for(int bx=minX;bx<=maxX;bx++) for(int bz=minZ;bz<=maxZ;bz++) {
            int g=model.column(bx,bz).top(sea);minGround=Math.min(minGround,g);maxGround=Math.max(maxGround,g);
        }
        return new SurfaceForm(((long)kind.ordinal()<<60)|(source&0x0fffffffffffffffL),kind,system,segment,swalletCell,x,z,y,radius,depth,axisX,axisZ,
                minX,minZ,maxX,maxZ,minGround,maxGround);
    }

    /** HOOK FOR THE DECORATION LANE (pkg/decor; the carve itself is unchanged): where daylight comes into the passages. One mouth is a real throat or skylight, as the
     *  carve cuts it: its axis is the vertical line at (x, z) from {@code y0} (the passage) up to {@code top} (the ground), {@code r0} its radius at the bottom.
     *  {@link CaveEnvironment} turns the distance to the nearest mouth into the cave's LIGHT. */
    public record Mouth(int system,int vertex,int segment,double x,double z,double y0,double r0,int top,boolean skylight) {}
    /** Every real solver mouth on this finite planet, in segment/source order. Opening vertices are emitted once;
     *  skylights are identified by their owning segment. The bounded enumeration is memoised for whole-network
     *  consumers such as through-draught selection. */
    public List<Mouth> mouths() {
        var held=allMouths;if(held!=null) return held;
        synchronized(this) {
            held=allMouths;if(held!=null) return held;
            var out=new ArrayList<Mouth>();var seenVertices=new HashSet<Integer>();
            for(int s=0;s<solver.segmentCount();s++) {
                if(solver.type(s)==CaveSolver.Type.SHAFT) continue;
                for(int v:new int[]{solver.vertexA(s),solver.vertexB(s)}) if(solver.opening(v)&&seenVertices.add(v)) {
                    var e=openingEntrance(v);
                    if(e.real()) out.add(new Mouth(e.system,e.vertex,e.segment,e.x,e.z,e.y0,e.r0,e.top,false));
                }
                var e=skylight(s);
                if(e.real()) out.add(new Mouth(e.system,e.vertex,e.segment,e.x,e.z,e.y0,e.r0,e.top,true));
            }
            return allMouths=List.copyOf(out);
        }
    }
    /** The mouths whose axis stands within {@code reach} blocks (horizontally) of the chunk whose north-west block is (minX, minZ): the opening throats of the segments near it
     *  and their skylights, each once, in a fixed order. A pure function of the planet; a bin lookup and a few memoised entrances. */
    public List<Mouth> mouthsNear(int minX,int minZ,int reach) {
        var out=new ArrayList<Mouth>();
        if(OFF) return out;
        int[] segIds=solver.segmentsNear(minX+8,minZ+8,8+reach+8);
        var seen=new HashSet<Integer>();
        for(int s:segIds) {
            if(solver.type(s)==CaveSolver.Type.SHAFT) continue;
            for(int v:new int[]{solver.vertexA(s),solver.vertexB(s)}) if(solver.opening(v)&&seen.add(v)) {
                var e=openingEntrance(v);
                if(e.real()) out.add(new Mouth(e.system,e.vertex,e.segment,e.x,e.z,e.y0,e.r0,e.top,false));
            }
            var sk=skylight(s);
            if(sk.real()) out.add(new Mouth(sk.system,sk.vertex,sk.segment,sk.x,sk.z,sk.y0,sk.r0,sk.top,true));
        }
        out.removeIf(m->m.x()<minX-reach||m.x()>minX+16+reach||m.z()<minZ-reach||m.z()>minZ+16+reach);
        return out;
    }

    /** Whether a segment has a skylight (reports and tests). */
    public boolean hasSkylight(int segment) {return skylight(segment).real();}
    /** Whether an OPENING vertex of the solver got a throat (reports and tests). */
    public boolean hasThroat(int vertex) {return openingEntrance(vertex).real();}
    /** The throat of an OPENING vertex (a spring or river mouth, a swallet): at the vertex if its ground is dry and near, else the first such point
     *  along a segment that leaves it, within 48 blocks. Memoised: a pure function of the planet. */
    private Entrance openingEntrance(int v) {
        return entrances.computeIfAbsent(key(OPENING,v),k->{
            double vx=solver.vx(v),vz=solver.vz(v);
            int[] near=solver.segmentsNear(vx,vz,2);
            Entrance best=Entrance.NONE;
            // the vertex first, then each leaving segment in steps of four blocks
            var candidates=new ArrayList<double[]>();
            for(int s:near) {
                int a=solver.vertexA(s),b=solver.vertexB(s);
                if(a!=v&&b!=v) continue;
                if(solver.type(s)==CaveSolver.Type.SHAFT) continue;
                int o=a==v?b:a;
                double len=Math.hypot(solver.vx(o)-vx,solver.vz(o)-vz);
                double fromQ=a==v?0:1,toQ=a==v?1:0;
                for(double t=0;t<=Math.min(OPENING_WALK,len);t+=4) {
                    double q=fromQ+(toQ-fromQ)*(len<1e-6?0:t/len);
                    candidates.add(new double[]{t,s,q});
                }
            }
            candidates.sort((p,q)->{int c=Double.compare(p[0],q[0]);return c!=0?c:Double.compare(p[1],q[1]);});
            for(var c:candidates) {
                int s=(int)c[1];double q=c[2];
                int a=solver.vertexA(s),b=solver.vertexB(s);
                double x=solver.vx(a)+(solver.vx(b)-solver.vx(a))*q,z=solver.vz(a)+(solver.vz(b)-solver.vz(a))*q;
                var sec=sectionAt(s,q);
                double r0=Noise.clamp(.55*sec[1],1.6,4.5);
                var smp=model.column((int)Math.floor(x),(int)Math.floor(z));int g=smp.top(sea);
                int wt=waterTop(smp,g);
                double clearance=g-(sec[0]+sec[2]);
                if(clearance>46) continue;
                var swallet=swalletAt(solver.system(s),vx,vz);
                if(swallet!=null&&Math.hypot(swallet.x()-x,swallet.z()-z)>=3) swallet=null;
                var riverDischarge=riverDischargeAt(solver.system(s),vx,vz);
                boolean routedRiverMouth=riverDischarge!=null
                        &&Math.hypot(x-riverDischarge.x(),z-riverDischarge.z())<1e-3
                        &&receiverRiverSurface(riverDischarge,(int)Math.floor(x),(int)Math.floor(z));
                if(wt>g) {
                    // a mouth at a river, a lake or the sea: cut only where the head floods the whole throat to the surface water
                    double head=table.headAt(x,z);
                    // A solver swallet or its declared routed-river resurgence is the narrow-stream exception: the real routed stream can be much
                    // narrower than this throat. The same head still floods the throat, and the ordinary raw-code repair seals its water from
                    // neighbouring air. Unrelated lake and sea mouths still need a complete wet ring.
                    if(!(head>=g+.5)||(swallet==null&&!routedRiverMouth&&!wetRing(x,z,r0))) continue;
                } else if(!dryAround(x,z,r0)) continue;
                SurfaceForm form=swallet==null?null:surfaceForm(SurfaceKind.BLIND_VALLEY,v,solver.system(s),s,swallet,x,z,sec[0],r0,clearance);
                best=new Entrance(true,x,z,sec[0],r0,g,OPENING,wt>g?Integer.MAX_VALUE:form==null?poolLevel(x,z,r0):poolLevel(form),
                        solver.system(s),v,s,form);
                break;
            }
            if(!best.real()) openingsFailed.incrementAndGet();else entrancesMade.incrementAndGet();
            return best;
        });
    }
    /** Whether every column round (x, z) at the throat's radius is water-covered too and flooded by the head, so that a flooded throat meets water on every side. */
    private boolean wetRing(double x,double z,double r) {
        for(int k=0;k<8;k++) {
            int px=(int)Math.floor(x+Math.cos(k*Math.PI/4)*(r+2)),pz=(int)Math.floor(z+Math.sin(k*Math.PI/4)*(r+2));
            var s=model.column(px,pz);int g=s.top(sea);
            if(waterTop(s,g)<=g) return false;
            if(table.headAt(px+.5,pz+.5)<g+.5) return false;
        }
        return true;
    }

    /** The skylight of a segment, or NONE: where a room's roof would collapse, a canyon is roofed thinly, a tube's roof is within reach of the ground. */
    private Entrance skylight(int s) {
        return entrances.computeIfAbsent(key(SKYLIGHT,s),k->{
            var type=solver.type(s);
            double p=switch(type) {case ROOM->.6;case VADOSE->.35;case EPIPHREATIC,PHREATIC,SUMP->.1;default->0;};
            if(p==0) return Entrance.NONE;
            double h=Noise.unit(seed^SALT_E^(s*0x9E3779B97F4A7C15L));
            if(h>=p) return Entrance.NONE;
            double t=.25+.5*Noise.unit(seed^SALT_E^((s+7)*0xC2B2AE3D27D4EB4FL));
            int a=solver.vertexA(s),b=solver.vertexB(s);
            double x=solver.vx(a)+(solver.vx(b)-solver.vx(a))*t,z=solver.vz(a)+(solver.vz(b)-solver.vz(a))*t;
            var sec=sectionAt(s,t);
            var smp=model.column((int)Math.floor(x),(int)Math.floor(z));int g=smp.top(sea);
            double clearance=g-(sec[0]+sec[2]);
            if(clearance<2.5||clearance>SKYLIGHT_REACH) return Entrance.NONE;
            double r0=type==CaveSolver.Type.ROOM?Noise.clamp(.4*sec[1],2,6):Noise.clamp(.5*sec[2],1.5,3.5);
            if(!dryAround(x,z,r0)) return Entrance.NONE;
            entrancesMade.incrementAndGet();
            var kind=type==CaveSolver.Type.ROOM?SurfaceKind.KARST_WINDOW:SurfaceKind.DOLINE;
            var form=surfaceForm(kind,s,solver.system(s),s,null,x,z,sec[0],r0,clearance);
            return new Entrance(true,x,z,sec[0],r0,g,SKYLIGHT,poolLevel(form),solver.system(s),-1,s,form);
        });
    }

    // ------------------------------------------------------------------------------------------------ the volume of one chunk
    /** What a chunk lays: a code per cell. Cells are addressed by world coordinates; the raw codes cover the chunk and a ring of one column round it
     *  (the repair and the block pass read it), the final codes only the chunk's own 16 by 16. */
    public static final class Volume {
        public final int minX,minZ,yLo,yHi;
        final int h;
        final byte[] raw,fin;
        /** The cells of an entrance (a throat), by raw index: the block pass does not clip these to the fill's own top. */
        final java.util.BitSet ent=new java.util.BitSet();
        /** Raw cells removed specifically by a causal {@link CaveBreakdown} roof scar. */
        final java.util.BitSet scars=new java.util.BitSet();
        /** Cells added by the bounded rim-crest clearance rule, retained for focused diagnostics/previews. */
        final java.util.BitSet rimVault=new java.util.BitSet();
        /** The water level of the throat a cell belongs to (the lowest of the throats that overlap there), by raw index; null where the window has no throat. */
        int[] entLevel;
        /** The model's true ground (top block) of each column of the chunk. */
        final int[] ground=new int[256];
        public int ground(int x,int z) {return ground[(x-minX)*16+(z-minZ)];}
        /** What the chunk lays: carved cells (air and water together are {@code hollow}), rims, protected rock, and cells of an entrance. */
        public int hollow,air,water,rim,rock,entrance,rimVaultCells;
        final boolean empty;
        Volume(int minX,int minZ,int yLo,int yHi,boolean empty) {
            this.minX=minX;this.minZ=minZ;this.yLo=yLo;this.yHi=yHi;this.empty=empty;
            h=empty?1:yHi-yLo+1;raw=empty?null:new byte[W*W*h];fin=empty?null:new byte[16*16*h];
        }
        /** The raw code (before the rim repair) of a cell of the chunk or of the ring of one round it. */
        public byte raw(int x,int y,int z) {
            int wx=x-minX,wz=z-minZ;
            if(wx<-1||wx>16||wz<-1||wz>16||y<yLo||y>yHi) return KEEP;
            return raw[((wx+RAW_PAD)*W+(wz+RAW_PAD))*h+(y-yLo)];
        }
        /** Whether the cell (of the chunk) belongs to an entrance throat. */
        public boolean entrance(int x,int y,int z) {
            int wx=x-minX,wz=z-minZ;
            if(wx<0||wx>15||wz<0||wz>15||y<yLo||y>yHi) return false;
            return ent.get(((wx+RAW_PAD)*W+(wz+RAW_PAD))*h+(y-yLo));
        }
        public boolean breakdownScar(int x,int y,int z) {
            int wx=x-minX,wz=z-minZ;
            if(wx<0||wx>15||wz<0||wz>15||y<yLo||y>yHi) return false;
            return scars.get(((wx+RAW_PAD)*W+(wz+RAW_PAD))*h+(y-yLo));
        }
        public boolean rimVault(int x,int y,int z) {
            int wx=x-minX,wz=z-minZ;if(wx<0||wx>15||wz<0||wz>15||y<yLo||y>yHi)return false;
            return rimVault.get(((wx+RAW_PAD)*W+(wz+RAW_PAD))*h+(y-yLo));
        }
        /** The final code of a cell of the chunk. */
        public byte code(int x,int y,int z) {
            int wx=x-minX,wz=z-minZ;
            if(wx<0||wx>15||wz<0||wz>15||y<yLo||y>yHi) return KEEP;
            return fin[(wx*16+wz)*h+(y-yLo)];
        }
        /** The heights, ascending inclusive pairs, at which the column's final code is air or water. */
        public int[] spans(int x,int z) {
            int wx=x-minX,wz=z-minZ;
            int[] out=new int[8];int n=0,start=Integer.MIN_VALUE;
            for(int y=yLo;y<=yHi+1;y++) {
                byte c=y<=yHi?fin[(wx*16+wz)*h+(y-yLo)]:KEEP;boolean in=c==AIR||c==WATER;
                if(in&&start==Integer.MIN_VALUE) start=y;
                else if(!in&&start!=Integer.MIN_VALUE) {
                    if(n==out.length) out=Arrays.copyOf(out,n*2);
                    out[n++]=start;out[n++]=y-1;start=Integer.MIN_VALUE;
                }
            }
            return Arrays.copyOf(out,n);
        }
        /** Every cell of the chunk the vanilla carvers must leave alone: each carved cell and rim plus their neighbours,
         *  and every already-authored protected ROCK cell. ROCK is itself the shell and does not grow a second shell. */
        public void forEachShielded(Shield out) {
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=yLo;y<=yHi;y++) {
                byte code=fin[(x*16+z)*h+(y-yLo)];
                if(code==KEEP) continue;
                out.set(x,y,z);if(code==ROCK) continue;
                out.set(x,y+1,z);out.set(x,y-1,z);
                if(x>0) out.set(x-1,y,z);
                if(x<15) out.set(x+1,y,z);
                if(z>0) out.set(x,y,z-1);
                if(z<15) out.set(x,y,z+1);
            }
        }
        public interface Shield {void set(int x,int y,int z);}
    }

    /** One segment's numbers, ready for the fill. */
    private static final class Seg {
        int s;CaveSolver.Type type;double ax,az,ay,bx,bz,by,hwA,hwB,hhA,hhB,ex,ez,l2;boolean shaft;
    }

    private Seg createSegmentGeometry(int id) {
        var g=new Seg();g.s=id;g.type=solver.type(id);
        int a=solver.vertexA(id),b=solver.vertexB(id);
        g.ax=solver.vx(a);g.az=solver.vz(a);g.ay=solver.vy(a);g.bx=solver.vx(b);g.bz=solver.vz(b);g.by=solver.vy(b);
        g.shaft=g.type==CaveSolver.Type.SHAFT;
        g.hwA=modeledHalfExtent(solver.halfWidth(a),false);g.hwB=modeledHalfExtent(solver.halfWidth(b),false);
        g.hhA=modeledHalfExtent(solver.halfHeight(a),g.shaft);g.hhB=modeledHalfExtent(solver.halfHeight(b),g.shaft);
        g.ex=g.bx-g.ax;g.ez=g.bz-g.az;g.l2=g.ex*g.ex+g.ez*g.ez;
        return g;
    }

    private Seg segmentGeometry(int id) {return segmentGeometries[id];}

    /** Exact pre-cap HOLLOW contribution of one solver segment at a block cell. Final AIR/WATER/RIM survival is a separate Volume query. */
    public boolean segmentHollowAt(int segment,int x,int y,int z) {
        if(segment<0||segment>=solver.segmentCount())return false;
        var g=segmentGeometry(segment);double px=x+.5,py=y+.5,pz=z+.5;
        double reach=Math.max(g.hwA,g.hwB)*(1+AMP);
        if(px<Math.min(g.ax,g.bx)-reach||px>Math.max(g.ax,g.bx)+reach
                ||pz<Math.min(g.az,g.bz)-reach||pz>Math.max(g.az,g.bz)+reach)return false;
        double vertical=g.shaft?0:Math.max(g.hhA,g.hhB)*Math.max(1,down(g.type))*(1+AMP);
        if(py<Math.min(g.ay,g.by)-vertical||py>Math.max(g.ay,g.by)+vertical)return false;
        if(!g.shaft)return inside(g,px,py,pz);
        return insideShaft(g,px,py,pz);
    }

    /** Test seam: run the real pre-cap fill into a three-block-high scratch volume for bit-parity with segmentHollowAt. */
    boolean segmentFillMarksAtForTest(int segment,int x,int y,int z) {
        if(segment<0||segment>=solver.segmentCount())return false;
        var volume=new Volume(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16,y-1,y+1,false);
        var geometry=segmentGeometry(segment);
        if(geometry.shaft)fillShaft(volume,geometry);else fillSegment(volume,geometry);
        return (volume.raw(x,y,z)&HOLLOW)!=0;
    }

    /** The volume of the chunk whose north-west block is (minX, minZ): null where nothing is carved. A pure function of the planet. */
    public Volume volume(int minX,int minZ) {
        var cached=last.get();
        if(cached!=null&&cached.minX==minX&&cached.minZ==minZ) return cached.empty?null:cached;
        long t0=System.nanoTime();
        var v=build(minX,minZ);
        last.set(v==null?new Volume(minX,minZ,0,0,true):v);
        nanos.addAndGet(System.nanoTime()-t0);
        if(v!=null) {
            chunks.incrementAndGet();hollowCells.addAndGet(v.hollow);waterCells.addAndGet(v.water);rimCells.addAndGet(v.rim);entranceCells.addAndGet(v.entrance);
        }
        return v;
    }

    private Volume build(int minX,int minZ) {
        int[] segIds=solver.segmentsNear(minX+8,minZ+8,8+MARGIN);
        if(segIds.length==0) return null;
        // the candidates: segments whose grown footprint reaches the window
        var segs=new ArrayList<Seg>();
        double yMin=Double.MAX_VALUE,yMax=-Double.MAX_VALUE;
        for(int id:segIds) {
            var g=segmentGeometry(id);
            double reach=Math.max(g.hwA,g.hwB)*(1+AMP)+1;
            if(Math.min(g.ax,g.bx)-reach>minX+18||Math.max(g.ax,g.bx)+reach<minX-2) continue;
            if(Math.min(g.az,g.bz)-reach>minZ+18||Math.max(g.az,g.bz)+reach<minZ-2) continue;
            segs.add(g);
            if(g.shaft) {
                yMin=Math.min(yMin,Math.min(g.ay,g.by)-1);yMax=Math.max(yMax,Math.max(g.ay,g.by)+ROOF);
            } else {
                double hh=Math.max(g.hhA,g.hhB)*(1+AMP);
                yMin=Math.min(yMin,Math.min(g.ay,g.by)-hh*down(g.type)-1);yMax=Math.max(yMax,Math.max(g.ay,g.by)+hh+ROOF);
            }
        }
        // the entrances that reach the window
        var inWindow=new ArrayList<Entrance>();
        var seenVertex=new HashSet<Integer>();
        // Read the full gated segment set, not only passage axes intersecting the chunk: a surface bowl reaches farther than its passage.
        for(int s:segIds) {
            if(solver.type(s)==CaveSolver.Type.SHAFT) continue;
            int a=solver.vertexA(s),b=solver.vertexB(s);
            for(int v:new int[]{a,b}) if(solver.opening(v)&&seenVertex.add(v)) {
                var e=openingEntrance(v);
                if(e.real()) inWindow.add(e);
            }
            var sk=skylight(s);
            if(sk.real()) inWindow.add(sk);
        }
        inWindow.removeIf(e->{
            if(e.form()!=null) return !intersects(e.form(),minX-2,minZ-2,minX+17,minZ+17);
            double reach=e.r0*1.6+2;
            return e.x+reach<minX-2||e.x-reach>minX+17||e.z+reach<minZ-2||e.z-reach>minZ+17;
        });
        if(segs.isEmpty()&&inWindow.isEmpty()) return null;
        for(var e:inWindow) {
            yMin=Math.min(yMin,e.y0-1);
            if(e.form()==null) yMax=Math.max(yMax,e.top+3);
            else yMax=Math.max(yMax,e.form().maxGround()+1);
        }
        int yLo=(int)Math.max(FLOOR_Y,Math.floor(yMin)),yHi=(int)Math.min(TOP_Y,Math.ceil(yMax));
        if(yLo>yHi) return null;
        var vol=new Volume(minX,minZ,yLo,yHi,false);
        // the columns: ground, the surface water's top block, the head; over the window and one more ring (the caps look at the four neighbours)
        int N=W+2;
        int[] ground=new int[N*N],wtop=new int[N*N];double[] head=new double[W*W];
        for(int wx=-RAW_PAD-1;wx<=16+RAW_PAD;wx++) for(int wz=-RAW_PAD-1;wz<=16+RAW_PAD;wz++) {
            var s=model.column(minX+wx,minZ+wz);int g=s.top(sea);
            ground[(wx+RAW_PAD+1)*N+wz+RAW_PAD+1]=g;wtop[(wx+RAW_PAD+1)*N+wz+RAW_PAD+1]=waterTop(s,g);
        }
        for(int wx=-RAW_PAD;wx<=15+RAW_PAD;wx++) for(int wz=-RAW_PAD;wz<=15+RAW_PAD;wz++)
            head[(wx+RAW_PAD)*W+wz+RAW_PAD]=table.headAt(minX+wx+.5,minZ+wz+.5);
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) vol.ground[x*16+z]=ground[(x+RAW_PAD+1)*N+z+RAW_PAD+1];
        byte[] raw=vol.raw;
        int h=vol.h;
        for(var g:segs) if(g.shaft) fillShaft(vol,g);else fillSegment(vol,g);
        if(!inWindow.isEmpty()) {vol.entLevel=new int[W*W*h];Arrays.fill(vol.entLevel,Integer.MAX_VALUE);}
        for(var e:inWindow) {fillThroat(vol,e);if(e.form()!=null) fillSurface(vol,e,ground,N);}
        // A throat's noisy rim must not leave a one-block lid over the carved cell under it (a grass block with air above and below is a floater): in an entrance
        // column whose highest carved cell stands within three blocks of the ground, the column is opened to the ground.
        if(!inWindow.isEmpty()) for(int wx=-RAW_PAD;wx<=15+RAW_PAD;wx++) for(int wz=-RAW_PAD;wz<=15+RAW_PAD;wz++) {
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h,g0=ground[(wx+RAW_PAD+1)*N+wz+RAW_PAD+1];
            int top=-1;
            for(int i=h-1;i>=0;i--) if((raw[base+i]&ENT)!=0) {top=i;break;}
            if(top<0) continue;
            int yTop=vol.yLo+top;
            if(yTop<g0-3||yTop>=g0) continue;
            for(int y=yTop+1;y<=Math.min(g0,vol.yHi);y++) {
                int i=y-vol.yLo;
                raw[base+i]|=HOLLOW|ENT;
                vol.entLevel[base+i]=Math.min(vol.entLevel[base+i],vol.entLevel[base+top]);
            }
        }
        // Remember which horizontal columns belong to the proposed passage before the HOLLOW bit becomes the AIR code.
        // Rim crest vaults may lift a ceiling locally, but never claim an unrelated column merely because it is nearby.
        var proposed=new java.util.BitSet(raw.length);for(int i=0;i<raw.length;i++)if((raw[i]&HOLLOW)!=0&&(raw[i]&ENT)==0)proposed.set(i);
        // resolve the marks into raw codes under the caps
        int any=0,entCells=0;
        int[] roofCap=new int[W*W];Arrays.fill(roofCap,Integer.MIN_VALUE);
        for(int wx=-RAW_PAD;wx<=15+RAW_PAD;wx++) for(int wz=-RAW_PAD;wz<=15+RAW_PAD;wz++) {
            int gi=(wx+RAW_PAD+1)*N+wz+RAW_PAD+1;
            int g0=ground[gi];boolean wet0=wtop[gi]>g0;
            int gW=ground[gi-N],gE=ground[gi+N],gN=ground[gi-1],gS=ground[gi+1];
            boolean tW=wtop[gi-N]>gW,tE=wtop[gi+N]>gE,tN=wtop[gi-1]>gN,tS=wtop[gi+1]>gS;
            int mn4=Math.min(Math.min(gW,gE),Math.min(gN,gS));
            int mnWet=Math.min(Math.min(tW?gW:Integer.MAX_VALUE,tE?gE:Integer.MAX_VALUE),Math.min(tN?gN:Integer.MAX_VALUE,tS?gS:Integer.MAX_VALUE));
            int sW=tW?wtop[gi-N]:gW,sE=tE?wtop[gi+N]:gE,sN=tN?wtop[gi-1]:gN,sS=tS?wtop[gi+1]:gS;
            int mnS=Math.min(Math.min(sW,sE),Math.min(sN,sS));
            int capOrd=Math.min(g0-ROOF,mn4-1);
            roofCap[(wx+RAW_PAD)*W+wz+RAW_PAD]=capOrd;
            int capAirE=Math.min(g0,mnWet);
            int capWaterE=Math.min(wet0?g0:g0-1,mnS);
            double hd=head[(wx+RAW_PAD)*W+wz+RAW_PAD];
            int wy=Double.isNaN(hd)?Integer.MIN_VALUE:(int)Math.floor(hd-.5);
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            for(int i=0;i<h;i++) {
                byte m=raw[base+i];
                if(m==0) continue;
                int y=vol.yLo+i;
                byte code;
                if((m&ENT)==0) {
                    code=y>capOrd?KEEP:(y<=wy?WATER:AIR);
                } else {
                    int level=Math.min(wy,vol.entLevel==null?Integer.MAX_VALUE:vol.entLevel[base+i]);
                    if(y<=level&&y<=capWaterE) code=WATER;
                    else if(y<=capAirE) code=AIR;
                    else code=KEEP;
                }
                raw[base+i]=code;
                if(code!=KEEP) {
                    any++;
                    if((m&ENT)!=0) {vol.ent.set(base+i);if(wx>=0&&wx<=15&&wz>=0&&wz<=15) entCells++;}
                }
            }
        }
        if(any==0) return null;
        vol.rimVaultCells=openRimCrests(vol,roofCap,proposed);
        applyBreakdownScars(vol,segs,ground,N);
        // The protected wall and roof are part of the authoritative volume. Background noise caves and cliff undercuts
        // can leave the live fill below the model surface; shaving this passage against that mutable fill made two-high
        // routes into one-high slits. A one-cell side/floor shell ties the two-cell roof into the passage walls instead of
        // making a detached slab. Everything stays immediately adjacent to the section and under model ground.
        for(int wx=-RAW_PAD;wx<=15+RAW_PAD;wx++) for(int wz=-RAW_PAD;wz<=15+RAW_PAD;wz++) {
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            int modelGround=ground[(wx+RAW_PAD+1)*N+wz+RAW_PAD+1];
            for(int i=0;i<h;i++) {
                byte code=raw[base+i];
                if(code!=AIR&&code!=WATER) continue;
                for(int[] offset:ROCK_SHELL) {
                    int sx=wx+offset[0],sz=wz+offset[2],sy=i+offset[1];
                    if(sx<-RAW_PAD||sx>15+RAW_PAD||sz<-RAW_PAD||sz>15+RAW_PAD||sy<0||sy>=h) continue;
                    if(vol.yLo+sy>ground[(sx+RAW_PAD+1)*N+sz+RAW_PAD+1]) continue;
                    int at=((sx+RAW_PAD)*W+(sz+RAW_PAD))*h+sy;
                    if(raw[at]==KEEP) raw[at]=ROCK;
                }
                boolean top=i+1>=h||raw[base+i+1]!=AIR&&raw[base+i+1]!=WATER;
                if(!top||vol.ent.get(base+i)) continue;
                for(int roof=1;roof<=ROOF&&i+roof<h&&vol.yLo+i+roof<=modelGround;roof++) {
                    if(raw[base+i+roof]==KEEP) raw[base+i+roof]=ROCK;
                }
            }
        }
        // the repair: an air cell with water beside it or over it is rock (a rim): water never stands against air or hangs over it
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            int base=((x+RAW_PAD)*W+(z+RAW_PAD))*h;
            for(int i=0;i<h;i++) {
                byte c=raw[base+i];
                byte f=fluidRepair(raw,base,i,h);
                vol.fin[(x*16+z)*h+i]=f;
                switch(f) {
                    case AIR->vol.air++;
                    case WATER->vol.water++;
                    case RIM->vol.rim++;
                    case ROCK->vol.rock++;
                    default->{}
                }
            }
        }
        vol.hollow=vol.air+vol.water;
        vol.entrance=entCells;
        // A border chunk can own only the wall/roof induced by a neighbouring chunk's hollow. It must still be
        // returned and laid, otherwise the authoritative shell would disappear exactly at that chunk seam.
        return vol.hollow==0&&vol.rim==0&&vol.rock==0?null:vol;
    }

    /** The final water/air face rule, shared with focused discrete regressions. */
    static byte fluidRepair(byte[] raw,int base,int i,int h) {
        byte c=raw[base+i];if(c!=AIR)return c;
        return raw[base+W*h+i]==WATER||raw[base-W*h+i]==WATER||raw[base+h+i]==WATER||raw[base-h+i]==WATER
                ||i+1<h&&raw[base+i+1]==WATER?RIM:AIR;
    }

    /** Preserve a usable crest at a small, real groundwater-head step without opening the water boundary. The ordinary
     *  repair below will still turn every new cell at or below the neighbouring water top into RIM; this only supplies
     *  two AIR cells above that solid dam. The immutable terrain cap, original passage footprint, entrance exclusion and
     *  raw halo make the decision identical on both sides of a chunk border. */
    static int openRimCrests(Volume vol,int[] roofCap,java.util.BitSet proposed) {
        int h=vol.h,added=0;var raw=vol.raw;
        for(int wx=-1;wx<=16;wx++) for(int wz=-1;wz<=16;wz++) {
            int column=(wx+RAW_PAD)*W+wz+RAW_PAD,base=column*h;
            int highestBad=-1,wetTop=-1;
            for(int i=0;i<h;i++) {
                if(raw[base+i]!=AIR||!proposed.get(base+i)||vol.ent.get(base+i)) continue;
                int adjacentTop=-1;
                for(int offset:new int[]{-W*h,W*h,-h,h}) {
                    int other=base+offset;
                    if(raw[other+i]!=WATER) continue;
                    int top=i;while(top+1<h&&raw[other+top+1]==WATER)top++;
                    adjacentTop=Math.max(adjacentTop,top);
                }
                if(adjacentTop>=0){highestBad=Math.max(highestBad,i);wetTop=Math.max(wetTop,adjacentTop);}
            }
            if(highestBad<0)continue;
            int existingTop=highestBad;while(existingTop+1<h&&raw[base+existingTop+1]==AIR&&!vol.ent.get(base+existingTop+1))existingTop++;
            int target=wetTop+2,growth=target-existingTop;
            if(growth<=0||growth>RIM_VAULT_MAX||target>=h||vol.yLo+target>roofCap[column])continue;
            boolean clear=true;for(int i=highestBad+1;i<=target;i++)if(vol.ent.get(base+i)||(raw[base+i]!=KEEP&&raw[base+i]!=AIR)){clear=false;break;}
            if(!clear)continue;
            // The candidate AIR/RIM is itself in the original passage. Extending only its column preserves the same
            // horizontal footprint; cells through wetTop remain a dam after final repair, the two above remain AIR.
            for(int i=existingTop+1;i<=target;i++){raw[base+i]=AIR;vol.rimVault.set(base+i);added++;}
        }
        return added;
    }

    /** Remove a shallow, bounded ceiling scar over the debris pile belonging to the same logical dry ROOM. The raw
     *  volume is already capped here, so the scar can preserve the model roof and reject water before the shared ROCK
     *  shell and final fluid repair are built. */
    private void applyBreakdownScars(Volume vol,List<Seg> segs,int[] ground,int groundStride) {
        var bodies=breakdown.near(vol.minX-RAW_PAD,vol.minZ-RAW_PAD,
                vol.minX+15+RAW_PAD,vol.minZ+15+RAW_PAD);
        if(bodies.isEmpty()) return;
        var nearbyMouths=mouthsNear(vol.minX,vol.minZ,(int)Math.ceil(CaveDecorDials.LIGHT_REACH)+4);
        int h=vol.h;
        for(var body:bodies) {
            int x0=Math.max(-RAW_PAD,body.minX()-vol.minX),x1=Math.min(15+RAW_PAD,body.maxX()-vol.minX);
            int z0=Math.max(-RAW_PAD,body.minZ()-vol.minZ),z1=Math.min(15+RAW_PAD,body.maxZ()-vol.minZ);
            for(int wx=x0;wx<=x1;wx++) for(int wz=z0;wz<=z1;wz++) {
                int bx=vol.minX+wx,bz=vol.minZ+wz,base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
                int modelGround=ground[(wx+RAW_PAD+1)*groundStride+wz+RAW_PAD+1];
                for(int lo=0;lo<h;) {
                    while(lo<h&&vol.raw[base+lo]!=AIR) lo++;
                    if(lo>=h) break;
                    int top=lo;while(top+1<h&&vol.raw[base+top+1]==AIR) top++;
                    int worldTop=vol.yLo+top;
                    int added=0;
                    if(!vol.ent.get(base+top)&&ownedRoomTop(body,segs,bx,worldTop,bz)
                            &&!wetProtected(vol,wx,wz,lo,top)
                            &&!litColumn(nearbyMouths,bx,bz,vol.yLo+lo,worldTop)) {
                        int depth=breakdown.scarDepth(body,bx,bz,top-lo+1);
                        if(depth>0&&worldTop+depth<=modelGround-ROOF&&dryScar(vol,wx,wz,top,depth)) {
                            for(int d=1;d<=depth;d++) {
                                vol.raw[base+top+d]=AIR;
                                vol.scars.set(base+top+d);
                            }
                            added=depth;
                        }
                    }
                    lo=top+added+1;
                }
            }
        }
    }

    private boolean ownedRoomTop(CaveBreakdown.Body body,List<Seg> segs,int x,int y,int z) {
        double px=x+.5,pz=z+.5,py=y+.5;
        for(var g:segs) if(g.type==CaveSolver.Type.ROOM&&body.owns(g.s)&&inside(g,px,py,pz)) return true;
        return false;
    }

    /** Exact section membership used by the fill, without marking a second volume. */
    private boolean inside(Seg g,double px,double py,double pz) {
        double q=g.l2<1e-9?0:Noise.clamp(((px-g.ax)*g.ex+(pz-g.az)*g.ez)/g.l2,0,1);
        double d=Math.hypot(px-(g.ax+g.ex*q),pz-(g.az+g.ez*q));
        double hw=g.hwA+(g.hwB-g.hwA)*q;if(d>=hw*(1+AMP)) return false;
        double hh=g.hhA+(g.hhB-g.hhA)*q,yc=g.ay+(g.by-g.ay)*q;
        double rho=rho(g.type,d/hw,(py-yc)/hh);
        return rho<1-AMP||rho<=1+AMP&&rho<1+AMP*wall(px,py,pz);
    }

    private boolean insideShaft(Seg g,double px,double py,double pz) {
        double lo=Math.min(g.ay,g.by),hi=Math.max(g.ay,g.by);if(py<lo||py>hi)return false;
        double rho=Math.hypot(px-g.ax,pz-g.az)/g.hwA;
        return rho<1-AMP||rho<1+AMP*wall(px,py,pz);
    }

    /** Every removed block and its immediate side/upper neighbours are dry in the already resolved raw volume. */
    private static boolean dryScar(Volume vol,int wx,int wz,int top,int depth) {
        int h=vol.h;
        for(int d=1;d<=depth;d++) {
            int i=top+d,base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            if(i>=h||vol.raw[base+i]!=KEEP) return false;
            for(int[] side:SCAR_SIDE) {
                int sx=wx+side[0],sz=wz+side[1];
                if(sx<-RAW_PAD||sx>15+RAW_PAD||sz<-RAW_PAD||sz>15+RAW_PAD) continue;
                if(vol.raw[((sx+RAW_PAD)*W+(sz+RAW_PAD))*h+i]==WATER) return false;
            }
            if(i+1<h&&vol.raw[base+i+1]==WATER) return false;
        }
        return true;
    }

    /** Same water-neighbour veto used by breakdown debris placement, evaluated before the scar changes the raw span. */
    private static boolean wetProtected(Volume vol,int wx,int wz,int lo,int hi) {
        int h=vol.h;
        for(int i=lo;i<=hi;i++) {
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            if(vol.raw[base+i]==WATER) return true;
            for(int[] d:ROCK_SHELL) {
                int sx=wx+d[0],sz=wz+d[2],sy=i+d[1];
                if(sx<-RAW_PAD||sx>15+RAW_PAD||sz<-RAW_PAD||sz>15+RAW_PAD||sy<0||sy>=h) continue;
                if(vol.raw[((sx+RAW_PAD)*W+(sz+RAW_PAD))*h+sy]==WATER) return true;
            }
            if(i+1<h&&vol.raw[base+i+1]==WATER) return true;
        }
        return false;
    }

    /** Same mouth-light threshold that makes the decoration pass veto a visible debris pile. */
    private static boolean litColumn(List<Mouth> mouths,int x,int z,int lo,int hi) {
        double px=x+.5,pz=z+.5;
        for(var mouth:mouths) for(int y=lo;y<=hi;y++) {
            double dh=Math.hypot(px-mouth.x(),pz-mouth.z());
            double dy=y<mouth.y0()?mouth.y0()-y:y>mouth.top()?y-mouth.top():0;
            double d=Math.max(0,Math.hypot(dh,dy)-mouth.r0());
            double light=d<=CaveDecorDials.LIGHT_FULL?1:d>=CaveDecorDials.LIGHT_REACH?0
                    :1-Noise.smooth((d-CaveDecorDials.LIGHT_FULL)/(CaveDecorDials.LIGHT_REACH-CaveDecorDials.LIGHT_FULL));
            if(mouth.skylight()) light*=CaveDecorDials.SKYLIGHT_DIM;
            if(light>=CaveDecorDials.LIGHT_TWILIGHT) return true;
        }
        return false;
    }

    /** The cells of a segment's section, marked hollow. */
    private void fillSegment(Volume vol,Seg g) {
        int minX=vol.minX,minZ=vol.minZ,h=vol.h;
        double reach=Math.max(g.hwA,g.hwB)*(1+AMP)+1;
        int x0=Math.max(-RAW_PAD,(int)Math.floor(Math.min(g.ax,g.bx)-reach)-minX),x1=Math.min(15+RAW_PAD,(int)Math.ceil(Math.max(g.ax,g.bx)+reach)-minX);
        int z0=Math.max(-RAW_PAD,(int)Math.floor(Math.min(g.az,g.bz)-reach)-minZ),z1=Math.min(15+RAW_PAD,(int)Math.ceil(Math.max(g.az,g.bz)+reach)-minZ);
        byte[] raw=vol.raw;
        for(int wz=z0;wz<=z1;wz++) for(int wx=x0;wx<=x1;wx++) {
            double px=minX+wx+.5,pz=minZ+wz+.5;
            double q=g.l2<1e-9?0:Noise.clamp(((px-g.ax)*g.ex+(pz-g.az)*g.ez)/g.l2,0,1);
            double d=Math.hypot(px-(g.ax+g.ex*q),pz-(g.az+g.ez*q));
            double hw=g.hwA+(g.hwB-g.hwA)*q;
            if(d>=hw*(1+AMP)) continue;
            double hh=g.hhA+(g.hhB-g.hhA)*q,yc=g.ay+(g.by-g.ay)*q;
            int ylo=Math.max(vol.yLo,(int)Math.floor(yc-hh*down(g.type)*(1+AMP)-1)),yhi=Math.min(vol.yHi,(int)Math.ceil(yc+hh*(1+AMP)));
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            for(int y=ylo;y<=yhi;y++) {
                if(inside(g,px,y+.5,pz))raw[base+y-vol.yLo]|=HOLLOW;
            }
        }
    }
    /** A shaft: a vertical cylinder between its two ends. */
    private void fillShaft(Volume vol,Seg g) {
        int minX=vol.minX,minZ=vol.minZ,h=vol.h;
        double r=g.hwA,reach=r*(1+AMP)+1;
        int x0=Math.max(-RAW_PAD,(int)Math.floor(g.ax-reach)-minX),x1=Math.min(15+RAW_PAD,(int)Math.ceil(g.ax+reach)-minX);
        int z0=Math.max(-RAW_PAD,(int)Math.floor(g.az-reach)-minZ),z1=Math.min(15+RAW_PAD,(int)Math.ceil(g.az+reach)-minZ);
        double lo=Math.min(g.ay,g.by),hi=Math.max(g.ay,g.by);
        int ylo=Math.max(vol.yLo,(int)Math.floor(lo)),yhi=Math.min(vol.yHi,(int)Math.ceil(hi));
        byte[] raw=vol.raw;
        for(int wz=z0;wz<=z1;wz++) for(int wx=x0;wx<=x1;wx++) {
            double px=minX+wx+.5,pz=minZ+wz+.5;
            double d=Math.hypot(px-g.ax,pz-g.az);
            if(d>=r*(1+AMP)) continue;
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            for(int y=ylo;y<=yhi;y++) {
                if(y+.5<lo||y+.5>hi) continue;
                if(insideShaft(g,px,y+.5,pz))raw[base+y-vol.yLo]|=HOLLOW;
            }
        }
    }
    /** A throat: a vertical cylinder from the passage to the ground, flared over its top ten blocks. Marks its cells hollow and entrance. */
    private void fillThroat(Volume vol,Entrance e) {
        int minX=vol.minX,minZ=vol.minZ,h=vol.h;
        double reach=e.r0*1.6+2;
        int x0=Math.max(-RAW_PAD,(int)Math.floor(e.x-reach)-minX),x1=Math.min(15+RAW_PAD,(int)Math.ceil(e.x+reach)-minX);
        int z0=Math.max(-RAW_PAD,(int)Math.floor(e.z-reach)-minZ),z1=Math.min(15+RAW_PAD,(int)Math.ceil(e.z+reach)-minZ);
        int ylo=Math.max(vol.yLo,(int)Math.floor(e.y0)),yhi=Math.min(vol.yHi,e.top+3);
        byte[] raw=vol.raw;
        double hd=table.headAt(e.x,e.z);
        int level=Math.min(e.pool,Double.isNaN(hd)?Integer.MIN_VALUE:(int)Math.floor(hd-.5));
        var riverDischarge=riverDischargeAt(e.system,e.x,e.z);
        for(int wz=z0;wz<=z1;wz++) for(int wx=x0;wx<=x1;wx++) {
            int blockX=minX+wx,blockZ=minZ+wz;
            double px=blockX+.5,pz=blockZ+.5;
            double d=Math.hypot(px-e.x,pz-e.z);
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            // A routed river may be narrower than the flared entrance. Only its exact generated wet footprint opens
            // through the surface; dry bank columns retain the ordinary two-block native-rock roof.
            int columnHi=yhi;
            if(riverDischarge!=null&&!receiverRiverSurface(riverDischarge,blockX,blockZ))
                columnHi=Math.min(columnHi,model.column(blockX,blockZ).top(sea)-ROOF);
            for(int y=ylo;y<=columnHi;y++) {
                double s=Noise.smooth(Noise.clamp((y-(e.top-10))/10.0,0,1));
                double r=e.r0*(1+.6*s)*(1+.28*wall(px,y+.5,pz));
                if(d<r) {raw[base+y-vol.yLo]|=HOLLOW|ENT;int at=base+y-vol.yLo;if(level<vol.entLevel[at]) vol.entLevel[at]=level;}
            }
        }
    }
    /** Carves the landform at a real throat. The local model top owns every column: the form lowers it by a smooth bowl depth, while the existing throat
     * joins that depression to the passage and the ordinary entrance resolution owns air, water and retaining rims. */
    private void fillSurface(Volume vol,Entrance e,int[] ground,int groundStride) {
        var f=e.form();int h=vol.h;
        int x0=Math.max(-RAW_PAD,f.minX()-vol.minX),x1=Math.min(15+RAW_PAD,f.maxX()-vol.minX);
        int z0=Math.max(-RAW_PAD,f.minZ()-vol.minZ),z1=Math.min(15+RAW_PAD,f.maxZ()-vol.minZ);
        for(int wz=z0;wz<=z1;wz++) for(int wx=x0;wx<=x1;wx++) {
            int bx=vol.minX+wx,bz=vol.minZ+wz;
            var sample=model.column(bx,bz);int g=ground[(wx+RAW_PAD+1)*groundStride+wz+RAW_PAD+1];
            // The widened landform lowers dry carbonate ground only. A routed swallet's original narrow throat may accept its stream,
            // but its bowl cannot spread under a lake, the sea or a wetland and silently rewrite that water body's floor.
            double cut=surfaceDepth(f,bx,bz,sample,g);
            if(cut==0) continue;
            int floor=g-(int)Math.ceil(cut);
            int base=((wx+RAW_PAD)*W+(wz+RAW_PAD))*h;
            for(int y=Math.max(vol.yLo,floor);y<=Math.min(vol.yHi,g);y++) {
                int at=base+y-vol.yLo;vol.raw[at]|=HOLLOW|ENT;
                vol.entLevel[at]=Math.min(vol.entLevel[at],e.pool());
            }
        }
    }
}
