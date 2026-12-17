package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** PLAN-subsurface L4: THE SPELEOGENESIS SOLVER, AS A PASSAGE GRAPH. Invisible: nothing in the chunk generator asks it anything.
 *
 *  Until now the general caves were vanilla's noise functions, which ignore rock. This is the first piece that puts a passage where
 *  the geology and the water say one grows: it reads the three layers the water-table lane built ({@link SolubleBeds}: where limestone
 *  is, in packages, with contacts; {@link WaterTable}: the head surface, the rivers, the springs and the recharge; {@link
 *  PaleoBaseLevels}: the five stillstands the base level has stood at since) and produces, for every soluble body, a sparse set of
 *  SYSTEMS: polylines with a radius profile, a type tag per segment, a water state, and the stage each belongs to. Nothing is carved.
 *
 *  <h3>The growth rule (and why it is this simple)</h3>
 *  Water that has entered limestone is aggressive (it carries CO2 from the soil) and dissolves rock until it is saturated. Whatever
 *  flows through a conduit therefore enlarges it in proportion to the flow, the deficit in the water's saturation, and the time:
 *  <pre>   A  =  Q x dc x D / (rho x L)         r = sqrt(A / pi)</pre>
 *  where A is the cross-section the conduit has grown to (m2), Q the water that passes through it (m3 a year: all the recharge of
 *  the cells that drain through it by the head gradient, plus the stream a swallet takes), dc the deficit (kg of rock per m3 of water:
 *  {@link #DC0}, scaled by the soil CO2 the climate makes: moisture and warmth), D the time the base level stood still at that height
 *  ({@link #DURATION_KA}, in years), rho the density of the rock and L the distance over which the water spends its deficit
 *  ({@link #L_PEN}: dissolution is spread along the conduit, not done at the first metre). It is the budget of the dissolved load, not
 *  a chemistry model: no kinetics, no mixing corrosion, no saturation along the path. What it gets right is the ORDER of things: size
 *  rises with the catchment and the time (so the ancient high levels and the master drains are the big ones), a stream too small to
 *  open a conduit in the time it had ({@code r < }{@link #R_MIN}) makes no passage, and no flow means no cave. One cell's recharge
 *  on MEDIUM is ~2,600 m3 a year, so a conduit needs the water of about 15 cells in the present stage, 3 in the interglacial one.
 *
 *  <h3>The stages, and what is at each</h3>
 *  For stage k the level surface is {@code T_k = PaleoBaseLevels.level(cell, k)} (the present table for k = 0), the ocean cells standing
 *  at the sea of that stage. Groundwater flows down {@code T_k}: every land cell is routed by a priority flood on it from the outlets (the
 *  sea; where the level meets the ground, which is where the old springs were; and, for the present, rivers, lakes and seeps), so
 *  water accumulates exactly as the head gradient sends it. A cell is ACTIVE if the stage level is kept under the ground and inside a
 *  soluble package; passages live only on active cells, a system is a tree of active cells, and it needs a DISCHARGE: the outlet its
 *  root drains to, directly or across at most {@link #GAP_MAX} cells of insoluble rock (water crossing tight rock by its fractures).
 *  A tree with no outlet has nowhere to take its water and grows no conduit. Per tree:
 *  <ul>
 *  <li><b>A1 epiphreatic</b>: the trunk. Every edge whose grown radius clears {@link #R_MIN} is a passage at the stage level, wandering
 *      a little about it (a water-table cave floods and drains with the seasons, so it undulates through the table), wide and low
 *      ({@link #ASPECT_EPI}). Its upstream ends are where the flow first gets big enough: diffuse recharge enters there.</li>
 *  <li><b>A2 phreatic</b>: on a trunk reach three or more cells long where the package reaches at least {@link #LOOP_MIN_DEPTH} blocks
 *      under the level, a share of reaches (by hash, more where the rock is more conductive) is a DEEP LOOP: the water goes down to
 *      {@code min(package base, 12 percent of the length)} and comes back up before the next junction, round in section.</li>
 *  <li><b>A3 vadose</b>: a SWALLET is a river cell over soluble rock that stands at least {@link #SWALLET_DROP} blocks over the table of
 *      the cell beside it (the river is losing): a tall narrow canyon runs from the river down the head gradient, dropping at about
 *      10 percent, to the table, where it is the trunk; the stream's lost share is added to the flow of the trunk below. See
 *      "coexistence" below.</li>
 *  <li><b>A4 lakes and sumps</b>: nothing is placed; the WATER STATE is computed from the present head. A segment wholly under it is
 *      FLOODED, wholly over it AIR, straddling it a LAKE (floor under water, roof over). A flooded stretch between two open ones is a
 *      SUMP (a siphon).</li>
 *  <li><b>A9 shafts</b>: where a passage of one stage stands directly over a lower passage of another, within the same package and
 *      at least {@link #SHAFT_MIN_DROP} blocks above it, a vertical shaft of about half the upper passage's radius joins them
 *      (at most one in {@link #SHAFT_SPACING} blocks, the best-fed first).</li>
 *  </ul>
 *
 *  <h3>Structural guidance</h3>
 *  {@link Structure} supplies bed attitude and joint guides at the passage's depth from the existing lithology and tectonic
 *  deformation. Chamber axes and intermittent trunk guidance use the same directions.
 *  Trunks still drain along the hydraulic head gradient; structure biases local reaches rather than replacing that gradient.
 *
 *  <h3>Coexistence with {@link CaveRivers}</h3>
 *  This class reads nothing from CaveRivers and builds none of its tiles (they cost 125 s on MEDIUM). The rivers there are sited at
 *  RESURGENCES: gaining reaches where a hillside rises over a river, and walked up into the karst. A swallet here is a LOSING reach:
 *  a river that stands over the table of the cell beside it. The two occur at different reaches of a river by construction. What
 *  remains is a trunk that discharges to the same river a cave river does; {@link #nearRivers} measures that overlap from the built
 *  rivers (report and tests only) so it is a number, not an assumption.
 *
 *  <h3>What is NOT here</h3>
 *  Carving and environment are separate consumers of this graph. No gypsum, halite or dolomite (the column has none): limestone
 *  only. Structural guides are not a time-resolved fracture-growth simulation. Tributary conduits of tiny catchments are not drawn at all
 *  ({@link #R_MIN}). Paleo catchments are the present ones. A passage never crosses a cube face or a wrapped seam (the cells next to
 *  one are linked to nothing across it).
 *
 *  Held on the planet ({@link PlanetModel#derive}), a pure function of it, built single-threaded in a fixed order. */
public final class CaveSolver {
    /** What a segment is. */
    public enum Type {
        EPIPHREATIC("epiphreatic","A1 water-table passage"),PHREATIC("phreatic_tube","A2 deep loop below the table"),
        VADOSE("vadose_canyon","A3 swallet canyon above the table"),
        SUMP("sump","A4 flooded siphon between open passage"),SHAFT("shaft","A9 vertical shaft linking levels"),
        ROOM("room","A8 chamber where passages meet");
        public final String tag,description;
        Type(String tag,String description) {this.tag=tag;this.description=description;}
    }
    /** Water state against the PRESENT head: wholly under it, straddling it, wholly over it. */
    private static final Type[] TYPES=Type.values();
    public enum Water {AIR,LAKE,FLOODED}
    /** What a system drains to. */
    public enum Outlet {SPRING,RIVER,LAKE,SEA}

    // ------------------------------------------------------------------------------------------------ the rule's numbers
    /** Rock density, kg per m3, and the saturation deficit of fresh water at the best soil CO2, kg of rock per m3 (about 200 mg a litre). */
    public static final double RHO=2700,DC0=.20;
    /** Distance over which the water spends its deficit, metres. */
    public static final double L_PEN=4000;
    /** Time each stage's level stood within a few blocks, in thousands of years: the present is the Holocene so far, the last
     *  interglacial highstand about fifteen, the glacial lowstands recurred (eight cycles in 430 ka), and the Pliocene and Miocene stands were
     *  long. Moved per seed by up to 15 percent. Stand-ins, documented as such: nothing in the model gives them. */
    public static final double[] DURATION_KA={12,15,25,60,200,400};
    /** The smallest and largest equivalent radius of a conduit, blocks. Under the least the flow did not open a conduit in the time. */
    public static final double R_MIN=1.5,R_MAX=18;
    /** The least water a conduit needs, in cells of the planet's own recharge, beyond the physical least ({@link #R_MIN}): zero for cells of MEDIUM's
     *  width (128 blocks) and under, where the physical least already needs 16 cells, and {@code MIN_FEED_PER_WIDTH} cells for every
     *  128 blocks of cell width past that: 5 on LARGE (341 blocks), 21 on VERY_LARGE (1,024). On a coarse grid the physical threshold of a few
     *  tenths of a km2 is under one cell, and without this floor every cell is drawn (LARGE: 12,856 km of passage against 211 on MEDIUM). */
    public static final double MIN_FEED_PER_WIDTH=3;
    private double feedCells() {return MIN_FEED_PER_WIDTH*Math.max(0,w/128-1);}
    /** Ratio of width to height of a section, by type: wide and low at the table, round below it, tall and narrow above it. */
    public static final double ASPECT_EPI=2.2,ASPECT_PHREATIC=1.0,ASPECT_VADOSE=.3;
    /** The widest a passage is made when a thin bed forces it flat, blocks of half-width. */
    public static final double MAX_HALF_WIDTH=40;
    /** Clear rock over a passage, blocks (the planet's own roof rule for kept levels is {@link PaleoBaseLevels#ROOF}). */
    public static final double ROOF=8;
    /** The lowest a passage reaches: the scan floor of the beds, 8 blocks over the world's floor of y=-64. */
    public static final double FLOOR=SolubleBeds.FLOOR;
    /** Blocks between vertices along a passage. */
    public static final double STEP=24;
    /** Insoluble cells the water may cross between the last passage cell and its outlet. */
    public static final int GAP_MAX=2;
    /** A system shorter than this, in blocks, is dropped. */
    public static final double MIN_SYSTEM=96;
    /** A deep loop needs this much package under the level, blocks, and covers a reach of at least this many cells. */
    public static final double LOOP_MIN_DEPTH=10;
    public static final int LOOP_MIN_CELLS=3;
    /** Swallet: least stream flow (m3 a year: 10 litres a second), least height of the river over the table beside it (blocks), and the least
     *  spacing between two (cells). */
    public static final double SWALLET_FLOW=3e5,SWALLET_DROP=2;
    public static final int SWALLET_SPACING=3,SWALLET_MIN_HOPS=1;
    /** Vadose canyon fall, blocks per block of run, at most. */
    public static final double CANYON_SLOPE=.10,CANYON_MAX_SLOPE=.45;
    /** Shafts: the least drop a shaft joins, and the spacing between two, blocks. */
    public static final double SHAFT_MIN_DROP=6,SHAFT_SPACING=240;
    /** Vertex flag: an opening to daylight (a spring mouth or a swallet), exempt from the roof and package rules. */
    public static final int OPENING=1,TUNNEL=2;
    /** An epiphreatic passage undulates about the level: the axis stands {@code BIAS} half-heights over it, plus a wander of up to {@code WOBBLE}
     *  half-heights (so some of the passage is open air, some a lake in its floor, and where the wander runs down a flooded siphon). */
    public static final double BIAS=.25,WOBBLE=2.4;
    /** Blocks of faint noise added to the level for ROUTING only (never to a passage's height). */
    public static final double ROUTE_NOISE=.5;
    /** Shared joint guides at the present head, in radians mod pi from +x towards +z. */
    public double[] jointAngles(double x,double z) {
        return jointAngles(x,table.headAt(x,z),z);
    }
    /** The directions of the actual bed/deformation field at a known passage elevation. */
    public double[] jointAngles(double x,double y,double z) {return angles(structure.at(x,y,z));}
    private static double[] angles(Structure.Sample sample) {
        return new double[]{axisAngle(sample.jointPrimaryX(),sample.jointPrimaryZ()),
                axisAngle(sample.jointSecondaryX(),sample.jointSecondaryZ())};
    }
    private static double axisAngle(double x,double z) {return (Math.atan2(z,x)%Math.PI+Math.PI)%Math.PI;}
    /** The cell's recharge in mm a year is the water of the cell: m3 = mm / 1000 x area. */
    private static final double MM_TO_M=.001;

    // ------------------------------------------------------------------------------------------------ the answer
    /** One cave system: a tree of passages draining to one discharge. */
    public static final class Network {
        public final int id,stage,root;
        public final Discharge discharge;
        public final List<Swallet> swallets;
        /** Total hydraulic input delivered to this system's outlet, in m3/year. This is the committed root's
         *  groundwater recharge plus every retained residual surface-stream capture; that same input sizes its conduits. */
        public final double outletFlowM3PerYear;
        /** The segments this system's own passages occupy: {@code [from, to)} of the segment arrays (shafts are listed apart). */
        public final int from,to;
        public final int cells;
        Network(int id,int stage,int root,Discharge discharge,List<Swallet> swallets,double outletFlowM3PerYear,
                int from,int to,int cells) {
            this.id=id;this.stage=stage;this.root=root;this.discharge=discharge;this.swallets=List.copyOf(swallets);
            this.outletFlowM3PerYear=outletFlowM3PerYear;this.from=from;this.to=to;this.cells=cells;
        }
        public double outletFlowM3PerYear() {return outletFlowM3PerYear;}
    }
    /** Where a system's water leaves: the outlet cell, the point, its height, and how many insoluble cells lie between the passage's end and it
     *  (0: the passage reaches it, and {@code opens} is set). */
    public record Discharge(Outlet kind,double x,double z,double y,int cell,int gap,boolean opens) {}
    /** A stream going under: where, how high, and its retained flow budget. {@code flow} and
     *  {@code preLossFlow} are m3/year; {@code captureFraction} is dimensionless. */
    public record Swallet(double x,double z,double y,int cell,double flow,double preLossFlow,double captureFraction) {
        /** Captured surface-stream flow in m3/year; explicit-unit alias for the established {@link #flow()} API. */
        public double capturedFlowM3PerYear() {return flow;}
        /** Surface-stream flow immediately before this sink's loss, in m3/year. */
        public double preLossFlowM3PerYear() {return preLossFlow;}
    }
    /** A segment, for tests and pictures. */
    public record Segment(int index,int system,int stage,Type type,Water water,double x0,double z0,double y0,double hw0,double hh0,
                          double x1,double z1,double y1,double hw1,double hh1) {
        public double length() {return Math.hypot(Math.hypot(x1-x0,z1-z0),type==Type.SHAFT?y1-y0:0);}
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final SolubleBeds beds;
    private final WaterTable table;
    private final PaleoBaseLevels paleo;
    private final Structure structure;
    private final long seed;
    private final double w,w2;
    private final double[] durationYears;

    private float[] vx,vz,vy,vhw,vhh;private byte[] vflag;private int nv;
    private int[] sa,sb,ssys,shaftUpper,shaftLower;private byte[] stype,sstage,swater;private int ns;
    private final List<Network> systems=new ArrayList<>();
    private int[] shaftSegments=new int[0];
    // the spatial index: bin keys and segments, sorted
    private long[] binned=new long[0];
    private static final int BIN=64;
    /** Build time, and what was counted on the way (for the report and the tests). */
    public final long buildNanos;
    public final Stats stats=new Stats();
    /** Counts of what the build threw away or found, per stage where it matters. */
    public static final class Stats {
        public int[] activeCells,treesFound,treesNoOutlet,treesTooShort,treesKept;
        public int[] swalletFunnel=new int[6];
        public int[] placedAt=new int[5];
        public int pockets,crawls,rooms,swalletCandidates,swalletsPlanned,swalletPlanPasses,swalletPlansRejectedAfterDraft,
                swalletsSmall,swallets,swalletsDropped,loops,shafts,shaftCandidates,vertexFitFailures,vertices;
        public double secondsStages,secondsShafts;
    }

    public static CaveSolver of(PlanetModel model) {
        return model.deriveOnce(CaveSolver.class,()->new CaveSolver(model));
    }

    private CaveSolver(PlanetModel model) {
        long t0=System.nanoTime();
        this.model=model;grid=model.grid;seed=model.seed;w=model.config.cellWidth();w2=w*w;
        beds=SolubleBeds.of(model);table=WaterTable.of(model);paleo=PaleoBaseLevels.of(model);structure=Structure.of(model);
        int stages=paleo.stageCount();
        durationYears=new double[stages];
        for(int k=0;k<stages;k++) {
            double jitter=1+.15*(Noise.unit(seed^0xD0A71CAL+k*977L)*2-1);
            durationYears[k]=DURATION_KA[Math.min(k,DURATION_KA.length-1)]*1000*jitter;
        }
        stats.activeCells=new int[stages];stats.treesFound=new int[stages];stats.treesNoOutlet=new int[stages];stats.treesTooShort=new int[stages];stats.treesKept=new int[stages];
        vx=new float[1024];vz=new float[1024];vy=new float[1024];vhw=new float[1024];vhh=new float[1024];vflag=new byte[1024];
        sa=new int[1024];sb=new int[1024];ssys=new int[1024];shaftUpper=new int[1024];shaftLower=new int[1024];
        stype=new byte[1024];sstage=new byte[1024];swater=new byte[1024];
        build();
        buildNanos=System.nanoTime()-t0;
    }

    // ------------------------------------------------------------------------------------------------ small geometry helpers
    private static final class Part {
        float[] x=new float[64],z=new float[64],y=new float[64],hw=new float[64],hh=new float[64];byte[] flag=new byte[64];int nv;
        int[] a=new int[64],b=new int[64];byte[] type=new byte[64];int ns;
        /** Chambers to cut where a joint stretch began: {vertex, heading, radius}. */
        final List<double[]> crossings=new ArrayList<>();
        int vertex(double px,double pz,double py,double phw,double phh,int f) {
            if(nv==x.length) {int m=nv*2;x=Arrays.copyOf(x,m);z=Arrays.copyOf(z,m);y=Arrays.copyOf(y,m);hw=Arrays.copyOf(hw,m);hh=Arrays.copyOf(hh,m);flag=Arrays.copyOf(flag,m);}
            x[nv]=(float)px;z[nv]=(float)pz;y[nv]=(float)py;hw[nv]=(float)phw;hh[nv]=(float)phh;flag[nv]=(byte)f;return nv++;
        }
        void segment(int from,int to,Type t) {
            if(ns==a.length) {int m=ns*2;a=Arrays.copyOf(a,m);b=Arrays.copyOf(b,m);type=Arrays.copyOf(type,m);}
            a[ns]=from;b[ns]=to;type[ns]=(byte)t.ordinal();ns++;
        }
        double length() {
            double len=0;
            for(int s=0;s<ns;s++) len+=Math.hypot(x[b[s]]-x[a[s]],z[b[s]]-z[a[s]]);
            return len;
        }
    }

    private double[] centre(int cell) {return grid.block(grid.face(cell),grid.x(cell),grid.z(cell));}
    private boolean adjacent(int a,int b) {
        return grid.face(a)==grid.face(b)&&Math.abs(grid.x(a)-grid.x(b))<=1&&Math.abs(grid.z(a)-grid.z(b))<=1;
    }
    /** A smooth noise in [-1,1] of a position, wavelength {@code wavelength} blocks. */
    private double noise(long salt,double x,double z,double wavelength) {return Noise.value(seed^salt,x/wavelength,0,z/wavelength);}
    private double hash(long salt,long a,long b) {return Noise.unit(seed^salt^(a*0x9E3779B97F4A7C15L)^(b*0xC2B2AE3D27D4EB4FL));}

    /** The growth rule: equivalent radius in blocks from flow (m3 a year), deficit (kg per m3) and years. */
    public static double radius(double flow,double deficit,double years) {
        double area=flow*deficit*years/(RHO*L_PEN);
        return Math.sqrt(Math.max(0,area)/Math.PI);
    }

    // ------------------------------------------------------------------------------------------------ per-stage working state
    private final class Stage {
        final int k,n;
        final float[] T,F,Q,rr;final int[] down,order;
        final boolean[] active,outlet,wall;
        final int[] par,way,gap,root;final byte[] kind;// kind: 0 none, 1 contiguous, 2 gap link
        final double[] qIn;
        int popped;
        Stage(int k) {
            this.k=k;n=grid.count;
            T=new float[n];F=new float[n];Q=new float[n];rr=new float[n];down=new int[n];order=new int[n];
            active=new boolean[n];outlet=new boolean[n];wall=new boolean[n];
            par=new int[n];way=new int[n];gap=new int[n];root=new int[n];kind=new byte[n];qIn=new double[n];
            Arrays.fill(down,-1);Arrays.fill(par,-1);Arrays.fill(way,-1);Arrays.fill(root,-1);
        }
    }

    // ------------------------------------------------------------------------------------------------ the build
    private double[] ownQ,deficit,surfaceFlow;

    private void build() {
        int n=grid.count;
        ownQ=new double[n];deficit=new double[n];surfaceFlow=new double[n];
        for(int i=0;i<n;i++) {
            if(!beds.land(i)) continue;
            ownQ[i]=table.recharge(i)*MM_TO_M*w2;
            double moisture=Noise.clamp(model.moisture(i),0,1),warmth=Noise.clamp((model.temperature(i)+1)*.5,.15,1);
            deficit[i]=DC0*(.35+.65*Math.sqrt(moisture)*warmth);
        }
        surface();
        long t0=System.nanoTime();
        for(int k=0;k<paleo.stageCount();k++) buildStage(k);
        stats.secondsStages=(System.nanoTime()-t0)/1e9;
        t0=System.nanoTime();
        shafts();
        stats.secondsShafts=(System.nanoTime()-t0)/1e9;
        water();
        index();
        stats.vertices=nv;
        // What the build needed and the queries do not: three arrays of a double a cell, and the plan of swallets. Let go of them, and trim the growth room.
        ownQ=null;deficit=null;surfaceFlow=null;swalletPlan.clear();
        vx=Arrays.copyOf(vx,nv);vz=Arrays.copyOf(vz,nv);vy=Arrays.copyOf(vy,nv);vhw=Arrays.copyOf(vhw,nv);vhh=Arrays.copyOf(vhh,nv);vflag=Arrays.copyOf(vflag,nv);
        sa=Arrays.copyOf(sa,ns);sb=Arrays.copyOf(sb,ns);ssys=Arrays.copyOf(ssys,ns);
        shaftUpper=Arrays.copyOf(shaftUpper,ns);shaftLower=Arrays.copyOf(shaftLower,ns);
        stype=Arrays.copyOf(stype,ns);sstage=Arrays.copyOf(sstage,ns);swater=Arrays.copyOf(swater,ns);
    }

    /** The surface streams: immutable rain less evaporation less recharge, accumulated down open drainage paths, in m3/year. */
    private void surface() {
        surfaceFlow=SurfaceRunoff.of(model).copyFlowM3PerYear();
    }

    private void buildStage(int k) {
        var s=new Stage(k);
        int n=s.n;var stages=paleo.stages();
        double sea=model.config.seaLevel()+stages[k].sea();
        int activeCount=0;
        for(int i=0;i<n;i++) {
            if(!beds.land(i)) {s.T[i]=(float)sea;s.outlet[i]=true;continue;}
            double level=paleo.level(i,k);s.T[i]=(float)level;
            // Outlets: a river or lake is the local base level at any stage (at a lower stage it ran lower in the same valley); a
            // seep is a spring only at the present; where a past level meets the ground, the ground has been cut down to it since.
            boolean wet=(table.flags(i)&(WaterTable.RIVER|WaterTable.LAKE))!=0;
            if(k==0) s.outlet[i]=wet||(table.flags(i)&WaterTable.SEEP)!=0;
            else {
                s.outlet[i]=wet||level>table.ground(i)-PaleoBaseLevels.ROOF;
                s.wall[i]=!s.outlet[i]&&level<SolubleBeds.FLOOR;
            }
            s.active[i]=!s.outlet[i]&&!s.wall[i]&&paleo.kept(i,k)&&paleo.inSoluble(i,k);
            if(s.active[i]) activeCount++;
        }
        stats.activeCells[k]=activeCount;
        if(activeCount==0) return;
        flood(s);
        link(s);
        if(k==0) {
            swallets(s);
            stabilizeSwallets(s);
        } else {
            accumulate(s);
            commit(grow(s),s);
        }
    }

    /** Priority flood of the level surface from the outlets: every non-wall cell gets {@code down}, the neighbour it drains to, and the
     *  pop order (downstream first). A diagonal step between two active cells is allowed only through an active cell beside it, so a
     *  passage never has to squeeze through a corner. */
    private void flood(Stage s) {
        int n=s.n;
        boolean[] seen=new boolean[n];
        // The routing height is the level plus a faint smooth noise, so that where the level is flat (a coastal plain, a flooded lowland) the water
        // finds its way by the noise and not by the order the neighbours are visited in (which draws a street grid).
        float[] rt=new float[n];
        for(int i=0;i<n;i++) rt[i]=s.T[i]+(float)(ROUTE_NOISE*noise(0x2007EL+s.k,grid.x(i)*w+grid.face(i)*1e6,grid.z(i)*w,w*7));
        long[] heap=new long[Math.max(16,n/4)];int hs=0;
        for(int i=0;i<n;i++) if(s.outlet[i]) {
            seen[i]=true;s.F[i]=rt[i];
            if(hs==heap.length) heap=Arrays.copyOf(heap,hs*2);
            hs=push(heap,hs,key(s.F[i],i));
        }
        int count=0;
        int[][] steps={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
        while(hs>0) {
            long top=heap[0];hs=pop(heap,hs);
            int c=(int)(top&0xFFFFFFFFL);s.order[count++]=c;
            for(int[] d:steps) {
                int j=grid.neighbor(c,d[0],d[1]);
                if(j==c||seen[j]||s.wall[j]) continue;
                if(d[0]!=0&&d[1]!=0&&s.active[c]&&s.active[j]&&!s.active[grid.neighbor(c,d[0],0)]&&!s.active[grid.neighbor(c,0,d[1])]) continue;
                seen[j]=true;s.down[j]=c;s.F[j]=Math.max(rt[j],s.F[c]+.001f);
                if(hs==heap.length) heap=Arrays.copyOf(heap,hs*2);
                hs=push(heap,hs,key(s.F[j],j));
            }
        }
        s.popped=count;
    }
    private static long key(float f,int i) {return ((long)Float.floatToIntBits(f+4096f)<<32)|(i&0xFFFFFFFFL);}
    private static int push(long[] h,int size,long v) {
        int i=size++;
        while(i>0) {int p=(i-1)>>1;if(h[p]<=v) break;h[i]=h[p];i=p;}
        h[i]=v;return size;
    }
    private static int pop(long[] h,int size) {
        long v=h[--size];int i=0;
        while(true) {
            int c=2*i+1;if(c>=size) break;
            if(c+1<size&&h[c+1]<h[c]) c++;
            if(h[c]>=v) break;
            h[i]=h[c];i=c;
        }
        if(size>0) h[i]=v;
        return size;
    }

    /** A3: swallets, present stage only. Chosen from losing river reaches over soluble rock, the strongest first, with a spacing. Their capture
     *  fractions become residual-flow plans; only plans whose physical canyon and network survive the draft fixed point add conduit flow. */
    private static final class SwalletPlan {
        final int riverCell,enter;
        final double captureFraction;
        double preLossFlow,capturedFlow;
        SwalletPlan(int riverCell,int enter,double captureFraction) {
            this.riverCell=riverCell;this.enter=enter;this.captureFraction=captureFraction;
        }
    }
    private final List<SwalletPlan> swalletPlan=new ArrayList<>();
    private void swallets(Stage s) {
        swalletPlan.clear();
        var cand=new ArrayList<double[]>();
        int[][] steps={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
        for(int i=0;i<s.n;i++) {
            if(!beds.land(i)||(table.flags(i)&(WaterTable.RIVER|WaterTable.LAKE))!=WaterTable.RIVER) continue;
            stats.swalletFunnel[0]++;
            if(surfaceFlow[i]<SWALLET_FLOW) continue;
            stats.swalletFunnel[1]++;
            double grade=table.head(i);
            if(!beds.solubleAt(i,(int)Math.floor(grade)-1)) continue;
            stats.swalletFunnel[2]++;
            // the neighbour the stream goes under: the active one with the longest run of passage below it, the lower on a tie
            int best=-1,bestHops=0;double bt=Double.MAX_VALUE;boolean funnelActive=false,funnelDrop=false;
            for(int[] d:steps) {
                int j=grid.neighbor(i,d[0],d[1]);
                if(j==i||!s.active[j]||!adjacent(i,j)||s.root[j]<0) continue;
                funnelActive=true;
                if(grade-s.T[j]<SWALLET_DROP) continue;
                funnelDrop=true;
                int hops=hops(s,j);
                if(hops>bestHops||hops==bestHops&&s.T[j]<bt) {bestHops=hops;bt=s.T[j];best=j;}
            }
            if(funnelActive) stats.swalletFunnel[3]++;
            if(funnelDrop) stats.swalletFunnel[4]++;
            if(best<0||bestHops<SWALLET_MIN_HOPS) continue;
            stats.swalletFunnel[5]++;
            double drop=grade-bt;
            cand.add(new double[]{i,best,drop*Math.log(surfaceFlow[i])+hash(0x5A11E7L,i,0)*.01});
        }
        stats.swalletCandidates=cand.size();
        cand.sort((a,b)->{int c=Double.compare(b[2],a[2]);return c!=0?c:Integer.compare((int)a[0],(int)b[0]);});
        var taken=new java.util.HashSet<Long>();
        for(var c:cand) {
            int i=(int)c[0],j=(int)c[1];
            int gx=grid.x(i),gz=grid.z(i),f=grid.face(i);
            boolean clash=false;
            for(int dz=-SWALLET_SPACING;dz<=SWALLET_SPACING&&!clash;dz++) for(int dx=-SWALLET_SPACING;dx<=SWALLET_SPACING;dx++)
                if(taken.contains(((long)f<<40)^((long)(gx+dx)<<20)^((gz+dz)&0xFFFFFL))) {clash=true;break;}
            if(clash) continue;
            taken.add(((long)f<<40)^((long)gx<<20)^(gz&0xFFFFFL));
            double drop=table.head(i)-s.T[j];
            swalletPlan.add(new SwalletPlan(i,j,swalletCaptureFraction(drop)));stats.swalletsPlanned++;
        }
    }
    /** The same dimensionless loss used both when flow is injected and when its committed sink metadata is retained. */
    private static double swalletCaptureFraction(double drop) {return Noise.clamp(drop/(drop+12),.15,.85);}

    /**
     * Rebuilds present-stage geometry until every injected losing-stream plan has an actual retained canyon in
     * a retained system. Removed plans stay removed; the finite active set therefore converges monotonically.
     * Only the stable pass is committed or counted in construction statistics.
     */
    private void stabilizeSwallets(Stage s) {
        var active=new ArrayList<>(swalletPlan);
        int passes=0;
        while(true) {
            passes++;
            applySwalletFlows(s,active);
            accumulate(s);
            Arrays.fill(s.rr,0);
            var before=new StatsSnapshot(stats);
            var drafts=grow(s);
            var retained=new java.util.HashSet<Integer>();
            for(var draft:drafts) for(var swallet:draft.swallets()) retained.add(swallet.cell());
            var next=new ArrayList<SwalletPlan>();
            for(var plan:active) if(retained.contains(plan.riverCell)) next.add(plan);
            if(next.size()==active.size()) {
                stats.swalletPlanPasses=passes;
                commit(drafts,s);
                return;
            }
            int removed=active.size()-next.size();
            before.restore(stats);
            stats.swalletPlansRejectedAfterDraft+=removed;
            active=next;
        }
    }

    /**
     * Applies only active plans. Captures already made upstream are propagated down the same open D8 paths as
     * {@link #surface()}, so a nested sink sees residual flow rather than capturing the same runoff twice.
     */
    private void applySwalletFlows(Stage s,List<SwalletPlan> active) {
        Arrays.fill(s.qIn,0);
        for(var plan:swalletPlan) {plan.preLossFlow=0;plan.capturedFlow=0;}
        int count=active.size();
        int[] cells=new int[count];
        double[] fractions=new double[count];
        for(int i=0;i<count;i++) {cells[i]=active.get(i).riverCell;fractions[i]=active.get(i).captureFraction;}
        var residual=residualCaptures(surfaceFlow,model.drainage.floodOrder(),model.drainage::downstream,
                model.drainage::closed,cells,fractions,SWALLET_FLOW);
        for(int i=0;i<count;i++) {
            var plan=active.get(i);
            plan.preLossFlow=residual.preLoss()[i];plan.capturedFlow=residual.captured()[i];
            s.qIn[plan.enter]+=plan.capturedFlow;
        }
    }

    record ResidualCapture(double[] preLoss,double[] captured) {}

    /** Pure production math for nested losing streams. {@code downstreamFirst} has the same order as
     * {@link Drainage#floodOrder()}; walking it backwards propagates upstream removals before downstream sinks. */
    static ResidualCapture residualCaptures(double[] surfaceFlow,int[] downstreamFirst,
                                             java.util.function.IntUnaryOperator downstream,
                                             java.util.function.IntPredicate closed,
                                             int[] sinkCells,double[] fractions,double minimumFlow) {
        int n=surfaceFlow.length;
        if(downstreamFirst.length!=n||sinkCells.length!=fractions.length)
            throw new IllegalArgumentException("capture topology size mismatch");
        if(!Double.isFinite(minimumFlow)||minimumFlow<0) throw new IllegalArgumentException("invalid minimum flow");
        int[] planAt=new int[n];Arrays.fill(planAt,-1);
        for(int i=0;i<sinkCells.length;i++) {
            int cell=sinkCells[i];
            if(cell<0||cell>=n||planAt[cell]>=0||!Double.isFinite(fractions[i])||fractions[i]<0||fractions[i]>1)
                throw new IllegalArgumentException("invalid residual capture plan");
            planAt[cell]=i;
        }
        double[] removedUpstream=new double[n],preLoss=new double[sinkCells.length],captured=new double[sinkCells.length];
        boolean[] ordered=new boolean[n];
        for(int k=n-1;k>=0;k--) {
            int cell=downstreamFirst[k];
            if(cell<0||cell>=n||ordered[cell]) throw new IllegalArgumentException("invalid drainage order");
            ordered[cell]=true;
            double baseline=surfaceFlow[cell];
            if(!Double.isFinite(baseline)||baseline<0) throw new IllegalArgumentException("invalid surface flow");
            double tolerance=Math.max(1e-9,baseline*1e-12);
            if(removedUpstream[cell]>baseline+tolerance)
                throw new IllegalArgumentException("upstream captures exceed surface flow at cell "+cell);
            double removed=Math.min(baseline,Math.max(0,removedUpstream[cell]));
            int plan=planAt[cell];
            if(plan>=0) {
                preLoss[plan]=Math.max(0,baseline-removed);
                captured[plan]=preLoss[plan]<minimumFlow?0:Math.min(preLoss[plan],
                        Math.max(0,fractions[plan]*preLoss[plan]));
                removed+=captured[plan];
            }
            int to=downstream.applyAsInt(cell);
            if(to< -1||to>=n) throw new IllegalArgumentException("invalid downstream cell");
            if(to>=0&&!closed.test(cell)) {
                removedUpstream[to]+=removed;
            }
        }
        return new ResidualCapture(preLoss,captured);
    }

    /** The grow pass mutates only Stats until its drafts are explicitly committed. */
    private static final class StatsSnapshot {
        final int[] treesTooShort,treesKept,placedAt;
        final int pockets,crawls,rooms,swalletsSmall,swallets,swalletsDropped,loops,
                vertexFitFailures;
        StatsSnapshot(Stats s) {
            treesTooShort=s.treesTooShort.clone();treesKept=s.treesKept.clone();placedAt=s.placedAt.clone();
            pockets=s.pockets;crawls=s.crawls;rooms=s.rooms;swalletsSmall=s.swalletsSmall;swallets=s.swallets;
            swalletsDropped=s.swalletsDropped;loops=s.loops;vertexFitFailures=s.vertexFitFailures;
        }
        void restore(Stats s) {
            System.arraycopy(treesTooShort,0,s.treesTooShort,0,treesTooShort.length);
            System.arraycopy(treesKept,0,s.treesKept,0,treesKept.length);
            System.arraycopy(placedAt,0,s.placedAt,0,placedAt.length);
            s.pockets=pockets;s.crawls=crawls;s.rooms=rooms;s.swalletsSmall=swalletsSmall;s.swallets=swallets;
            s.swalletsDropped=swalletsDropped;s.loops=loops;s.vertexFitFailures=vertexFitFailures;
        }
    }
    /** Contiguous passage cells from a cell down to its tree's root (0 for a root). */
    private int hops(Stage s,int cell) {
        int h=0,c=cell;
        while(s.kind[c]==1&&h<64) {c=s.par[c];h++;}
        return h;
    }

    private void accumulate(Stage s) {
        int n=s.n;
        for(int i=0;i<n;i++) s.Q[i]=(float)(ownQ[i]+s.qIn[i]);
        for(int p=s.popped-1;p>=0;p--) {
            int c=s.order[p],d=s.down[c];
            if(d>=0) s.Q[d]+=s.Q[c];
        }
    }

    /** Parent links: an active cell drains to the cell its water goes to. Contiguous where that cell is active and beside it; across a gap of up to
     *  {@link #GAP_MAX} insoluble cells to an outlet or to a further active cell; otherwise nowhere (the tree has no discharge). */
    private void link(Stage s) {
        int n=s.n;
        int[][] steps={{1,0},{-1,0},{0,1},{0,-1}};
        for(int p=0;p<s.popped;p++) {
            int i=s.order[p];
            if(!s.active[i]) continue;
            int d=s.down[i];
            if(d>=0&&s.active[d]&&adjacent(i,d)) {
                s.par[i]=d;s.kind[i]=1;
                int dx=grid.x(d)-grid.x(i),dz=grid.z(d)-grid.z(i);
                if(dx!=0&&dz!=0) {
                    int e1=grid.neighbor(i,dx,0),e2=grid.neighbor(i,0,dz);
                    boolean a1=s.active[e1],a2=s.active[e2];
                    double mid=(s.T[i]+s.T[d])*.5;
                    if(a1&&a2) s.way[i]=Math.abs(s.T[e1]-mid)<=Math.abs(s.T[e2]-mid)?e1:e2;
                    else s.way[i]=a1?e1:e2;
                }
                continue;
            }
            // across rock that does not dissolve
            int j=d,cnt=0;
            while(j>=0&&!s.outlet[j]&&!s.active[j]&&cnt<=GAP_MAX) {j=s.down[j];cnt++;}
            if(j>=0&&cnt<=GAP_MAX&&(s.outlet[j]||s.active[j])) {
                if(s.active[j]) {s.par[i]=j;s.kind[i]=2;s.gap[i]=cnt;}
                else {s.par[i]=j;s.kind[i]=3;s.gap[i]=cnt;}// kind 3: the root, with an outlet at j
            }
        }
        // Roots, in pop order (downstream first): a root is an active cell that parents nowhere or to an outlet.
        for(int p=0;p<s.popped;p++) {
            int i=s.order[p];
            if(!s.active[i]) continue;
            if(s.kind[i]==0) s.root[i]=-2;// no discharge: a dead tree
            else if(s.kind[i]==3) s.root[i]=i;
            else s.root[i]=s.root[s.par[i]];
        }
        for(int i=0;i<n;i++) if(s.active[i]&&(s.kind[i]==3||s.kind[i]==0)&&(s.root[i]==i||s.root[i]==-2)) {
            // count trees (roots and dead roots)
            if(s.root[i]==i) stats.treesFound[s.k]++;else stats.treesNoOutlet[s.k]++;
        }
    }

    /** Radius of every edge, then the trees, one system at a time. */
    private List<SystemDraft> grow(Stage s) {
        int n=s.n,k=s.k;
        double years=durationYears[k];
        // A conduit also needs the water of at least MIN_FEED_CELLS of the planet's own cells: on a coarse grid (a LARGE cell is 0.12 km2, a
        // VERY_LARGE one a square kilometre) the physical threshold of a few tenths of a km2 is less than one cell, and every cell would be drawn.
        double sumOwn=0;int landCells=0;
        for(int i=0;i<n;i++) if(ownQ[i]>0) {sumOwn+=ownQ[i];landCells++;}
        double feedMin=landCells==0?0:feedCells()*sumOwn/landCells;
        for(int i=0;i<n;i++) if(s.active[i]&&s.kind[i]!=0&&s.root[i]>=0) {
            s.rr[i]=s.Q[i]<feedMin?0:(float)Math.min(R_MAX,radius(s.Q[i],deficit[i],years));
        }
        // a conduit downstream is never smaller than any that feeds it
        for(int p=s.popped-1;p>=0;p--) {
            int i=s.order[p];
            if(!s.active[i]||s.root[i]<0||s.kind[i]!=1) continue;
            int d=s.par[i];
            if(s.rr[d]<s.rr[i]) s.rr[d]=s.rr[i];
        }
        // drawn nodes and child counts
        int[] nc=new int[n];boolean[] drawn=new boolean[n];
        for(int i=0;i<n;i++) if(s.active[i]&&s.kind[i]==1&&s.root[i]>=0&&s.rr[i]>=R_MIN) {drawn[i]=true;nc[s.par[i]]++;}
        // group nodes by root: cells in index order, counting sort
        int[] rootOf=new int[n];Arrays.fill(rootOf,-1);
        int[] cellsPerRoot=new int[n];
        for(int i=0;i<n;i++) if(s.active[i]&&s.root[i]>=0) {rootOf[i]=s.root[i];cellsPerRoot[s.root[i]]++;}
        // chains: start at every drawn node whose child count is not one
        // per root, the chains' start cells
        var roots=new ArrayList<Integer>();
        for(int i=0;i<n;i++) if(s.active[i]&&s.root[i]==i) roots.add(i);
        var chainsByRoot=new java.util.HashMap<Integer,List<int[]>>();
        var nodesByRoot=new java.util.HashMap<Integer,List<Integer>>();
        for(int i=0;i<n;i++) {
            if(!(drawn[i]||nc[i]>0)) continue;
            int r=s.root[i];
            nodesByRoot.computeIfAbsent(r,x->new ArrayList<>()).add(i);
            if(!drawn[i]) continue;// a node that is only a root
            if(nc[i]==1) continue;
            // walk downstream from i until a node with child count other than one, or the end of the drawn edges
            var chain=new ArrayList<Integer>();chain.add(i);
            int c=i;
            while(true) {
                int p=s.par[c];
                chain.add(p);
                if(!(drawn[p])||nc[p]!=1) break;
                c=p;
            }
            chainsByRoot.computeIfAbsent(r,x->new ArrayList<>()).add(chain.stream().mapToInt(Integer::intValue).toArray());
        }
        var drafts=new ArrayList<SystemDraft>();
        for(int root:roots) {
            var chains=chainsByRoot.get(root);
            if(chains==null) continue;
            var draft=buildSystem(s,root,chains,nodesByRoot.get(root),nc,drawn);
            if(draft!=null) drafts.add(draft);
        }
        return drafts;
    }

    // ------------------------------------------------------------------------------------------------ one system
    private record SystemDraft(int root,Part part,Discharge discharge,List<Swallet> swallets,int cells) {}

    private SystemDraft buildSystem(Stage s,int root,List<int[]> chains,List<Integer> nodes,int[] nc,boolean[] drawn) {
        int k=s.k;
        var part=new Part();
        var nodeVertex=new java.util.HashMap<Integer,Integer>();
        // (the chain-level loop decision hashes the start cell, so it does not depend on the order chains are built in)
        for(int[] chain:chains) buildChain(s,part,chain,nodeVertex,nc);
        // swallet canyons, present stage
        var swallets=new ArrayList<Swallet>();
        if(k==0) for(var plan:swalletPlan) if(plan.capturedFlow>0&&s.root[plan.enter]==root)
            canyon(s,part,plan,swallets,nodeVertex);
        // rooms: where passages meet, and now and then on a big trunk
        for(int c:nodes) {
            Integer v=nodeVertex.get(c);
            if(v==null) continue;
            double r=s.rr[c];
            boolean junction=nc[c]>=2&&r>=ROOM_JUNCTION;
            boolean trunk=r>=ROOM_TRUNK&&hash(0x600DL,c,s.k)<.22;
            if(junction||trunk) room(s,part,c,v,r);
        }
        // chambers where a passage first leans on a joint
        for(double[] cr:part.crossings) chamber(s,part,(int)cr[0],cr[2],cr[1]);
        // the discharge
        var disc=discharge(s,root,part,nodeVertex);
        if(part.length()<MIN_SYSTEM||disc==null) {stats.treesTooShort[k]++;return null;}
        stats.treesKept[k]++;
        return new SystemDraft(root,part,disc,List.copyOf(swallets),nodes.size());
    }

    /** Where a cell's node stands: its centre moved by up to 0.3 of a cell either way, by a hash of the cell and the stage. The cell tree decides WHICH
     *  cells a passage crosses and where flows join; it does not decide where in a cell they do, so no junction stands on the lattice. */
    private double[] nodeXZ(int cell,int k) {
        double[] c=centre(cell);
        return new double[]{c[0]+(hash(0x40DE1L,cell,k)*2-1)*.3*w,c[1]+(hash(0x40DE2L,cell,k)*2-1)*.3*w};
    }

    /** A polyline of guide points (the nodes of a chain, jittered), with the projection of a point onto it. */
    private static final class Guide {
        final double[] x,z,l;final int n;
        Guide(double[] x,double[] z) {
            this.x=x;this.z=z;n=x.length;l=new double[n];
            for(int i=1;i<n;i++) l[i]=l[i-1]+Math.hypot(x[i]-x[i-1],z[i]-z[i-1]);
        }
        double total() {return l[n-1];}
        double[] at(double s) {
            s=Noise.clamp(s,0,total());
            int i=0;while(i+2<n&&l[i+1]<s) i++;
            double q=l[i+1]>l[i]?(s-l[i])/(l[i+1]-l[i]):0;
            return new double[]{x[i]+(x[i+1]-x[i])*q,z[i]+(z[i+1]-z[i])*q};
        }
        /** {progress along the guide, distance from it}. */
        double[] project(double px,double pz) {
            double best=Double.MAX_VALUE,prog=0;
            for(int i=0;i+1<n;i++) {
                double ex=x[i+1]-x[i],ez=z[i+1]-z[i],e2=ex*ex+ez*ez;
                double q=e2<1e-9?0:Noise.clamp(((px-x[i])*ex+(pz-z[i])*ez)/e2,0,1);
                double d=Math.hypot(px-(x[i]+ex*q),pz-(z[i]+ez*q));
                if(d<best) {best=d;prog=l[i]+q*Math.sqrt(e2);}
            }
            return new double[]{prog,best};
        }
    }

    /** Blocks between the vertices of a centreline. */
    public static final double SAMPLE=12;
    /** Heading noise, radians of standard deviation, by kind of passage: it sets the sinuosity (about exp(sigma squared / 2) when nothing else acts): a phreatic tube
     *  winds smoothly, an epiphreatic passage snakes along the table, a vadose canyon meanders strongly. */
    public static final double SIGMA_PHREATIC=.95,SIGMA_EPI=1.1,SIGMA_VADOSE=1.5;
    /** The share of a passage that leans on a joint (a soft bias, not a ruler): the pull towards the joint's heading while it does. */
    public static final double JOINT_PULL=.6;
    /** Blocks of the correlated lateral meander laid on a centreline (one standard deviation, 140-block correlation), by kind of passage. */
    public static final double AMP_PHREATIC=30,AMP_EPI=34,AMP_VADOSE=46;
    /** Standard deviation of value noise (measured), to turn it into a unit variate. */
    static final double NOISE_STD=.454;

    private double unit(long salt,double a,double wavelength) {
        return Noise.clamp(Noise.value(seed^salt,a/wavelength,0,0)/NOISE_STD,-2.4,2.4);
    }
    private static double wrap(double a) {return Math.atan2(Math.sin(a),Math.cos(a));}
    private boolean activeAt(Stage st,double x,double z) {
        int cell=grid.cellAt(x,z);
        return cell>=0&&st.active[cell];
    }

    /** THE CENTRELINE OF A PASSAGE: a steered walk along a guide, one vertex every {@link #SAMPLE} blocks, which is a smooth curve by construction (the heading
     *  changes by no more than SAMPLE / Rmin a step, so every turn is a fillet of radius at least Rmin, the passage's radius, and there are no mitred corners).
     *  The heading it steers by is the bearing of a point 0.9 cell ahead on the guide (the cell tree's topology: it keeps the passage in its cells and takes it to
     *  the next node) plus, in stretches that cover about half of its length (a smooth gate along the arc, about 300 blocks wavelength), a pull of
     *  {@link #JOINT_PULL} towards the joint direction of the place that lies nearest that bearing (kept while in the stretch: a soft bias, the passage still wanders about
     *  it), plus a correlated meander of the heading (a smooth noise of 240-block wavelength, its amplitude {@code sigma}, reduced while on a joint and near the edge of the
     *  corridor of 0.42 cell about the guide). Returns {x, z, progress along the guide, 1 where a joint stretch begins}. */
    private List<double[]> walk(Stage st,Guide g,long key,double sigma,double jointShare,double rMin,boolean checkActive) {
        var pts=new ArrayList<double[]>();
        int n=g.n;double ex=g.x[n-1],ez=g.z[n-1];
        double px=g.x[0],pz=g.z[0];
        double[] t0=g.at(.9*w);
        double h=Math.atan2(t0[1]-pz,t0[0]-px);
        if(Math.hypot(ex-px,ez-pz)<.9*w) h=Math.atan2(ez-pz,ex-px);
        pts.add(new double[]{px,pz,0,0});
        double lim=.42*w,arc=0,jointHeading=Double.NaN,progBest=0,jointStrength=0;
        int stall=0,sampledCell=-1;boolean inJoint=false;
        long k2=key*0x9E3779B97F4A7C15L;
        sigma*=Math.min(1,w/110);// in a cell of 64 blocks the corridor is 27 blocks wide: the same heading noise there only makes loops
        int maxIt=(int)(3*g.total()/SAMPLE)+30;
        for(int it=0;it<maxIt;it++) {
            double dEnd=Math.hypot(ex-px,ez-pz);
            if(dEnd<=SAMPLE*1.2) break;
            double[] pr=g.project(px,pz);double prog=pr[0],d=pr[1];
            double[] t=dEnd<.9*w?new double[]{ex,ez}:g.at(prog+.9*w);
            double ht=Math.atan2(t[1]-pz,t[0]-px);
            double we=Noise.smooth(Noise.clamp(1-dEnd/(.9*w),0,1));
            double gate=unit(0x9A7E1L^k2,arc,300);
            double flag=0;
            boolean want=jointShare>0&&gate>0;
            int cell=grid.cellAt(px,pz);
            if(want&&cell!=sampledCell) {
                sampledCell=cell;
                double y=cell>=0&&Double.isFinite(st.T[cell])?st.T[cell]:table.headAt(px,pz);
                var sample=structure.at(px,y,pz);jointStrength=sample.jointIntensity();
                double[] sets=angles(sample);double best=9,bd=Double.NaN;
                for(double a:sets) for(int sg=0;sg<2;sg++) {
                    double dir=a+sg*Math.PI,err=Math.abs(wrap(dir-ht));
                    if(err<best) {best=err;bd=dir;}
                }
                boolean entered=!inJoint;
                inJoint=jointStrength>0&&best<=Math.toRadians(55);
                if(inJoint){jointHeading=bd;if(entered)flag=1;}
            } else if(!want) {inJoint=false;sampledCell=-1;}
            double beta=inJoint?jointShare*jointStrength*Noise.smooth(Noise.clamp(gate/.3,0,1)):0;
            double hd=ht+(inJoint?beta*wrap(jointHeading-ht):0);
            double edge=Math.max(.15,1-(d/lim)*(d/lim));
            double eps=sigma*(.75*unit(0x3EA7DL^k2,arc,95)+.45*unit(0x3EA7EL^k2,arc,40))*(1-.45*beta)*edge*(1-we);
            hd+=eps;
            // never more than 70 degrees off the way to the target: a passage that wanders still goes somewhere (no hairpins, no orbits)
            hd=ht+Noise.clamp(wrap(hd-ht),-1.2,1.2);
            double maxTurn=SAMPLE/Math.max(rMin,4);
            // within two and a half turn radii of the end the passage may not circle it (it could never turn tight enough to arrive): it heads in
            if(dEnd<2.5*Math.max(rMin,4)) h=Math.atan2(ez-pz,ex-px);
            else h+=Noise.clamp(wrap(hd-h),-maxTurn,maxTurn);
            double nx=px+Math.cos(h)*SAMPLE,nz=pz+Math.sin(h)*SAMPLE;
            if(checkActive&&prog>.3*w) {
                // off the cells that hold a passage: back towards the guide, a little ahead of where the passage is; and if that is not enough, along it
                double[] home=g.at(prog+.5*SAMPLE);
                for(int tries=0;tries<3&&!activeAt(st,nx,nz);tries++) {nx=(nx+home[0])/2;nz=(nz+home[1])/2;h=Math.atan2(nz-pz,nx-px);}
                if(!activeAt(st,nx,nz)) {double[] ahead=g.at(Math.min(g.total(),prog+SAMPLE));nx=ahead[0];nz=ahead[1];h=Math.atan2(nz-pz,nx-px);}
            }
            // a walk that is not getting anywhere (the corridor is narrow and it keeps being turned back) is put on the guide, a step ahead
            double newProg=g.project(nx,nz)[0];
            if(newProg>progBest+.25*SAMPLE) {progBest=newProg;stall=0;} else stall++;
            if(stall>=4) {double[] ahead=g.at(Math.min(g.total(),Math.max(progBest,prog)+SAMPLE));nx=ahead[0];nz=ahead[1];h=Math.atan2(nz-pz,nx-px);newProg=g.project(nx,nz)[0];progBest=Math.max(progBest,newProg);stall=0;}
            px=nx;pz=nz;arc+=SAMPLE;
            pts.add(new double[]{px,pz,newProg,flag});
        }
        // out of steps (a walk that could not make headway): the rest of the way along the guide itself
        if(Math.hypot(ex-px,ez-pz)>SAMPLE*1.2*4) {
            double from=g.project(px,pz)[0];
            for(double a=from+SAMPLE;a<g.total()-SAMPLE;a+=SAMPLE) {double[] q=g.at(a);pts.add(new double[]{q[0],q[1],a,0});}
        }
        pts.add(new double[]{ex,ez,g.total(),0});
        return pts;
    }

    /** The heading of a walked path at point {@code i}, from the points three either side (36 blocks): a normal taken from the neighbouring points flips with every
     *  jitter of the walk, this one does not. */
    private static double smoothHeading(List<double[]> pts,int i) {
        int a=Math.max(0,i-3),b=Math.min(pts.size()-1,i+3);
        return Math.atan2(pts.get(b)[1]-pts.get(a)[1],pts.get(b)[0]-pts.get(a)[0]);
    }

    /** The variation of a passage's radius along it: a lognormal factor of the position with correlation lengths of about 30 and 13 blocks, standard deviation about 0.3 of
     *  the radius, never under 0.45 (a constriction) or over 2.2. A function of position, so that two passages at a junction agree. */
    private double radiusFactor(double x,double z,int k) {
        double n=.7*noise(0x4AD105L+k,x,z,64)+.5*noise(0x4AD106L+k,x,z,26);
        return Noise.clamp(Math.exp(1.5*n),.45,2.2);
    }
    /** A smooth staircase: noise quantised into steps of one unit, its risers smoothed over about a third of a step. */
    private static double stairs(double v) {
        double f=Math.floor(v),r=v-f;return f+Noise.smooth(Noise.clamp((r-.35)/.3,0,1));
    }

    private void buildChain(Stage s,Part part,int[] chain,java.util.Map<Integer,Integer> nodeVertex,int[] nc) {
        int k=s.k;
        // The guide: the nodes of the cells the chain crosses, with the waypoint of every diagonal hop between them, each moved by its own jitter.
        var cells=new ArrayList<Integer>();var rads=new ArrayList<Double>();
        cells.add(chain[0]);rads.add((double)s.rr[chain[0]]);
        for(int t=0;t+1<chain.length;t++) {
            int a=chain[t],b=chain[t+1];
            if(s.way[a]>=0) {
                int e=s.way[a];
                // a staircase of diagonal hops can pass through the same waypoint cell twice (A, e, B, e, C): that is a spur, and the guide goes straight from e to C
                if(cells.size()>=3&&cells.get(cells.size()-2)==e&&cells.get(cells.size()-1)==a) {cells.remove(cells.size()-1);rads.remove(rads.size()-1);}
                else {cells.add(e);rads.add((s.rr[a]+s.rr[b])*.5);}
            }
            cells.add(b);rads.add((double)s.rr[b]);
        }
        int m=cells.size();
        double[] gx=new double[m],gz=new double[m];
        for(int t=0;t<m;t++) {var c=nodeXZ(cells.get(t),k);gx[t]=c[0];gz[t]=c[1];}
        var guide=new Guide(gx,gz);
        double guideLength=guide.total();
        int start=chain[0];
        // a deep loop?
        double avail=Double.MAX_VALUE;
        for(int c:chain) avail=Math.min(avail,s.T[c]-packageLowAt(c,s.T[c]));
        boolean loop=chain.length-1>=LOOP_MIN_CELLS&&avail>=LOOP_MIN_DEPTH
                &&hash(0x100B5L,start,k)<Noise.clamp(.30+.18*Math.log10(Math.max(.01,beds.conductivity(start))+1),.25,.6);
        double depthMax=loop?Math.min(Math.min(avail-3,.12*guideLength),42):0;
        if(loop&&depthMax<4) loop=false;
        if(loop) stats.loops++;
        double undA=loop?Math.min(8,Math.max(2,.3*depthMax)):0,undL=50+150*hash(0x0D1A7L,start,k),undP=hash(0x0D1A8L,start,k)*2*Math.PI;
        double rMean=0;for(double r:rads) rMean+=r;rMean/=rads.size();
        var corners=walk(s,guide,((long)start<<8)^k,loop?SIGMA_PHREATIC:SIGMA_EPI,JOINT_PULL,Math.max(1.2*rMean,6),true);
        double[] fit=new double[3];
        var chainVerts=new ArrayList<Integer>();var chainDepth=new ArrayList<Double>();var chainHead=new ArrayList<Double>();var chainFlag=new ArrayList<Double>();
        double nextPocket=300+500*hash(0x90C4E7L,start,k);double travelled=0;
        var chainPlaced=new ArrayList<Integer>();
        int nPts=corners.size();
        // The centreline: the walk with the correlated meander laid across it (nothing at the ends), then smoothed (two passes of 1-2-1) so that no vertex is a kink;
        // a smooth curve to be sampled every SAMPLE blocks.
        double[] cx=new double[nPts],cz=new double[nPts];
        for(int ci=0;ci<nPts;ci++) {
            double[] P=corners.get(ci);
            double head0=smoothHeading(corners,ci);
            double env=Math.min(1,Math.min(ci,nPts-1-ci)*SAMPLE/45);
            double latAmp=(loop?AMP_PHREATIC:AMP_EPI)*unit(0x3E7A1L+k,ci*SAMPLE+start*37.0,80)+3*unit(0x3E7A2L+k,ci*SAMPLE+start*37.0,30);
            double lat=Noise.clamp(latAmp,-.38*w,.38*w)*env;
            cx[ci]=P[0]-Math.sin(head0)*lat;cz[ci]=P[1]+Math.cos(head0)*lat;
        }
        for(int pass=0;pass<2;pass++) {
            double[] nx=cx.clone(),nz=cz.clone();
            for(int ci=1;ci+1<nPts;ci++) {nx[ci]=.25*cx[ci-1]+.5*cx[ci]+.25*cx[ci+1];nz[ci]=.25*cz[ci-1]+.5*cz[ci]+.25*cz[ci+1];}
            cx=nx;cz=nz;
        }
        for(int ci=0;ci<nPts;ci++) {
            double[] P=corners.get(ci);
            boolean first=ci==0,last=ci==nPts-1;
            boolean isEnd=first||last;
            int endCell=first?cells.get(0):cells.get(m-1);
            if(isEnd&&nodeVertex.containsKey(endCell)) {chainVerts.add(nodeVertex.get(endCell));chainDepth.add(0.0);chainHead.add(0.0);chainFlag.add(0.0);continue;}
            double along=Noise.clamp(P[2]/Math.max(1e-9,guideLength),0,1);
            double gpos=along*guideLength;int gi=0;while(gi+2<m&&guide.l[gi+1]<gpos) gi++;
            double gq=guide.l[gi+1]>guide.l[gi]?Noise.clamp((gpos-guide.l[gi])/(guide.l[gi+1]-guide.l[gi]),0,1):0;
            double r=rads.get(gi)+(rads.get(gi+1)-rads.get(gi))*gq;
            r=Math.max(R_MIN*.8,Math.min(R_MAX,r*radiusFactor(P[0],P[1],k)));
            double arcHere=ci*SAMPLE;
            double dep=loop?depthMax*Math.pow(Math.max(0,Math.sin(Math.PI*along)),1.2):0;
            double und=loop?undA*Math.sin(2*Math.PI*arcHere/undL+undP)*Math.min(1,Math.min(along,1-along)*6):0;
            double asp=ASPECT_EPI+(ASPECT_PHREATIC-ASPECT_EPI)*Math.min(1,dep/Math.max(1,r*1.5));
            double hh=r/Math.sqrt(asp),hw=r*Math.sqrt(asp);
            double[] home=guide.at(P[2]);
            double head0=smoothHeading(corners,ci);
            boolean placed=false;
            for(double lam:new double[]{1,.6,.3,-1}) {
                double x=lam>=0?home[0]+(cx[ci]-home[0])*lam:home[0],z=lam>=0?home[1]+(cz[ci]-home[1])*lam:home[1];
                // a vertex must stand on cells that hold a passage and not jump from the one before it (a jagged line is two fits disagreeing)
                if(lam>=0&&!activeAt(s,x,z)&&lam>0) continue;
                if(!chainPlaced.isEmpty()&&!isEnd) {int pv=chainPlaced.get(chainPlaced.size()-1);if(Math.hypot(x-part.x[pv],z-part.z[pv])>2.0*SAMPLE) continue;}
                double level=paleo.levelAt(x,z,k);
                double wobble=hh*WOBBLE*noise(0x0B1E55L+k,x,z,70);
                double step=.6*hh*(stairs(1.2*noise(0x57E95L+k,x,z,110))-.5);// small steps
                double tol=lam==-1?14:4;
                fit[0]=level+BIAS*hh+wobble+step-dep+und;fit[1]=hw;fit[2]=hh;
                if(fit(x,z,fit,false,tol,2.5*hh+3)) {
                    int v=part.vertex(x,z,fit[0],fit[1],fit[2],0);
                    stats.placedAt[lam==1?0:lam==.6?1:lam==.3?2:lam==-1?3:4]++;
                    chainVerts.add(v);chainPlaced.add(v);chainDepth.add(Math.max(0,dep-und));chainFlag.add(P[3]);placed=true;
                    chainHead.add(head0);
                    if(isEnd) nodeVertex.put(endCell,v);
                    break;
                }
            }
            if(!placed) stats.vertexFitFailures++;
        }
        // the segments' types, from how deep under the level the stretch runs
        for(int i=0;i+1<chainVerts.size();i++) {
            int a=chainVerts.get(i),b=chainVerts.get(i+1);
            if(a==b) continue;
            if(Math.hypot(part.x[b]-part.x[a],part.z[b]-part.z[a])>3.2*STEP) continue;
            double d=(chainDepth.get(i)+chainDepth.get(i+1))*.5;
            double hh=(part.hh[a]+part.hh[b])*.5;
            part.segment(a,b,d>.6*hh&&d>1.5?Type.PHREATIC:Type.EPIPHREATIC);
        }
        // side pockets and bedding-plane crawls, now and then; chambers where a joint stretch begins
        double arcAt=0;
        for(int i=1;i+1<chainVerts.size();i++) {
            int a=chainVerts.get(i-1),b=chainVerts.get(i);
            arcAt+=Math.hypot(part.x[b]-part.x[a],part.z[b]-part.z[a]);
            int v=chainVerts.get(i);
            if(arcAt>=nextPocket) {
                nextPocket=arcAt+450+450*hash(0x90C4E8L+i,start,k);
                pocket(s,part,v,chainHead.get(i),hash(0x90C4E9L+i,start,k));
            }
            if(chainFlag.get(i)>0&&hash(0x6C40L+i,start,k)<.35&&part.hh[v]*part.hw[v]>=0) {
                double rr=Math.sqrt(part.hw[v]*part.hh[v]);
                if(rr>=2.2) part.crossings.add(new double[]{v,chainHead.get(i),rr});
            }
        }
    }

    /** A blind pocket off a passage, or a bedding-plane crawl (wide and low): 20 to 70 blocks, a third of the pockets crawls of 40 to 100. */
    private void pocket(Stage s,Part part,int from,double heading,double roll) {
        boolean crawl=roll<.33;
        double side=(roll*7919%1)<.5?1:-1;
        double ang=heading+side*Math.toRadians(60+60*((roll*104729)%1));
        double length=crawl?40+60*((roll*1299709)%1):20+50*((roll*15485863)%1);
        double hw0=part.hw[from],hh0=part.hh[from];
        double hw=crawl?Math.min(MAX_HALF_WIDTH,Math.max(3,hw0*1.6)):Math.max(1.2,hw0*.55);
        double hh=crawl?Math.max(.9,Math.min(hh0,1.4)):Math.max(.9,hh0*.55);
        double[] fit=new double[3];
        int prev=from;int made=0;
        double x=part.x[from],z=part.z[from],y=part.y[from];
        // a pocket off a deep loop is part of the loop (a phreatic passage under its stage's level), not an epiphreatic one at the level
        boolean deep=paleo.levelAt(x,z,s.k)-y>Math.max(1.5,.6*hh0);
        for(double a=10;a<=length;a+=10) {
            double xx=x+Math.cos(ang)*a+1.5*noise(0x90C4EAL,x+a,z,20),zz=z+Math.sin(ang)*a+1.5*noise(0x90C4EBL,x,z+a,20);
            fit[0]=y-(crawl?hh0-hh:0);fit[1]=hw;fit[2]=hh;
            if(!fit(xx,zz,fit,false)) break;
            int v=part.vertex(xx,zz,fit[0],fit[1],fit[2],0);
            part.segment(prev,v,deep?Type.PHREATIC:Type.EPIPHREATIC);prev=v;made++;
        }
        if(made>0) {if(crawl) stats.crawls++;else stats.pockets++;}
    }

    /** A chamber at a vertex: 1.5 to 2.5 radii of the passage, long along {@code ang}. The void only (no rubble). */
    private void chamber(Stage s,Part part,int junction,double r,double ang) {
        double R=Math.min(R_MAX,r*(1.5+1.0*hash(0x6C4A1L,Float.floatToIntBits(part.x[junction]),Float.floatToIntBits(part.z[junction]))));
        double len=R*.9,hh=R*.7,hw=R*1.25;
        double[] fit=new double[3];
        int[] ends=new int[2];
        for(int e=0;e<2;e++) {
            double sign=e==0?-1:1;
            double x=part.x[junction]+Math.cos(ang)*len*sign,z=part.z[junction]+Math.sin(ang)*len*sign;
            fit[0]=paleo.levelAt(x,z,s.k)+BIAS*hh;fit[1]=hw;fit[2]=hh;
            if(!fit(x,z,fit,false)) return;
            ends[e]=part.vertex(x,z,fit[0],fit[1],fit[2],0);
        }
        fit[0]=part.y[junction];fit[1]=hw;fit[2]=hh;
        if(!fit(part.x[junction],part.z[junction],fit,false)) return;
        int mid=part.vertex(part.x[junction],part.z[junction],fit[0],fit[1],fit[2],0);
        part.segment(junction,mid,Type.ROOM);part.segment(ends[0],mid,Type.ROOM);part.segment(mid,ends[1],Type.ROOM);
        stats.rooms++;
    }

    /** Catmull-Rom through the controls: position and tangent at hop {@code t}, parameter {@code q}. */
    private static double[] catmull(double[] px,double[] pz,int m,int t,double q) {
        int i0=Math.max(0,t-1),i1=t,i2=t+1,i3=Math.min(m-1,t+2);
        double x0=t==0?2*px[0]-px[1]:px[i0],z0=t==0?2*pz[0]-pz[1]:pz[i0];
        double x3=t+2>=m?2*px[m-1]-px[m-2]:px[i3],z3=t+2>=m?2*pz[m-1]-pz[m-2]:pz[i3];
        double x1=px[i1],z1=pz[i1],x2=px[i2],z2=pz[i2];
        double q2=q*q,q3=q2*q;
        double x=.5*((2*x1)+(-x0+x2)*q+(2*x0-5*x1+4*x2-x3)*q2+(-x0+3*x1-3*x2+x3)*q3);
        double z=.5*((2*z1)+(-z0+z2)*q+(2*z0-5*z1+4*z2-z3)*q2+(-z0+3*z1-3*z2+z3)*q3);
        double tx=.5*((-x0+x2)+2*(2*x0-5*x1+4*x2-x3)*q+3*(-x0+3*x1-3*x2+x3)*q2);
        double tz=.5*((-z0+z2)+2*(2*z0-5*z1+4*z2-z3)*q+3*(-z0+3*z1-3*z2+z3)*q2);
        return new double[]{x,z,tx,tz};
    }

    /** The lowest block of the package of this cell that holds (or is nearest) the height, or the height itself. */
    private double packageLowAt(int cell,double y) {
        double best=y;double bd=Double.MAX_VALUE;
        for(int p=0;p<beds.packages(cell);p++) {
            double lo=beds.packageLow(cell,p),hi=beds.packageHigh(cell,p)+1;
            double d=y<lo?lo-y:y>hi?y-hi:0;
            if(d<bd) {bd=d;best=lo;}
        }
        return best;
    }

    /** Put a vertex's section inside the soluble package of the cell it stands in, under the ground by {@link #ROOF}. Returns false where the cell
     *  holds no soluble package within a few blocks of the height. {@code v} is {y, half-width, half-height}, updated. */
    private boolean fit(double x,double z,double[] v,boolean opening) {return fit(x,z,v,opening,4,Double.MAX_VALUE);}
    private boolean fit(double x,double z,double[] v,boolean opening,double tolerance) {return fit(x,z,v,opening,tolerance,Double.MAX_VALUE);}
    /** @param maxShift the most the fit may move the axis from the height asked for: past it the vertex is NOT placed (a passage a stage cut at its level is not put
     *  somewhere else because the cover is thin there: a stage over the present table that was squeezed 15 blocks down by a roof stood under the table and came out flooded). */
    private boolean fit(double x,double z,double[] v,boolean opening,double tolerance,double maxShift) {
        int cell=grid.cellAt(x,z);
        if(cell<0||!beds.land(cell)) return false;
        double y=v[0],hw=v[1],hh=v[2];
        // a level, a ground or a radius that is not a number (LARGE 847 has cells whose water level is NaN, see the report) places nothing
        if(!Double.isFinite(y)||!Double.isFinite(hw)||!Double.isFinite(hh)||!Double.isFinite(table.groundAt(x,z))) return false;
        double lo=0,hi=0,bd=Double.MAX_VALUE;boolean found=false;
        for(int p=0;p<beds.packages(cell);p++) {
            double l=beds.packageLow(cell,p),h=beds.packageHigh(cell,p)+1;
            double d=y<l?l-y:y>h?y-h:0;
            if(d<bd) {bd=d;lo=l;hi=h;found=true;}
        }
        if(!found||bd>tolerance) return false;
        double ground=table.groundAt(x,z);
        // The roof is kept under the LOWEST coarse ground within half a cell round the point: a vertex off a cell's centre can stand beside a valley
        // the bilinear ground has not yet fallen into (measured: 5 percent of vertices stood over the true ground at worst 26 blocks without this).
        if(!opening) {
            double q=.5*w,low=ground;
            low=Math.min(low,table.groundAt(x+q,z));low=Math.min(low,table.groundAt(x-q,z));low=Math.min(low,table.groundAt(x,z+q));low=Math.min(low,table.groundAt(x,z-q));
            hi=Math.min(hi,low-ROOF);
        }
        double maxHh=(hi-lo)/2-.1;
        if(maxHh<.8) return false;
        if(hh>maxHh) {hw=Math.min(MAX_HALF_WIDTH,hw*hh/maxHh);hh=maxHh;}
        if(opening) hh=Math.min(hh,Math.max(.8,ground-lo)/2);
        double fitted=Noise.clamp(y,lo+hh,hi-hh);
        if(Math.abs(fitted-y)>maxShift) return false;
        v[0]=fitted;v[1]=hw;v[2]=hh;
        return true;
    }

    // ------------------------------------------------------------------------------------------------ A3, a swallet's canyon
    private void canyon(Stage s,Part part,SwalletPlan plan,List<Swallet> swallets,
                        java.util.Map<Integer,Integer> nodeVertex) {
        int riverCell=plan.riverCell,enter=plan.enter;
        var pt=model.rivers.point(riverCell,.5);
        double[] sw=grid.block(grid.face(riverCell),pt.x(),pt.z());
        double ys=pt.water();
        // The path: from the swallet to the entry cell, then down the head gradient through contiguous passage cells, at most five of them.
        var cells=new ArrayList<Integer>();cells.add(enter);
        int c=enter;
        while(cells.size()<6) {
            int d=s.down[c];
            if(d<0||s.kind[c]!=1||s.par[c]!=d||!s.active[d]) break;
            if(s.way[c]>=0) cells.add(s.way[c]);
            cells.add(d);c=d;
        }
        int m=cells.size()+1;
        double[] px=new double[m],pz=new double[m];
        px[0]=sw[0];pz[0]=sw[1];
        for(int t=1;t<m;t++) {var cc=nodeXZ(cells.get(t-1),0);px[t]=cc[0];pz[t]=cc[1];}
        var guide=new Guide(px,pz);
        double total=guide.total();
        double captureFraction=plan.captureFraction;
        double preLossFlow=plan.preLossFlow,flow=plan.capturedFlow;
        double r=Math.min(R_MAX*.6,radius(flow+ownQ[enter],deficit[enter],durationYears[0]));
        if(r<R_MIN) {stats.swalletsSmall++;stats.swalletsDropped++;return;}
        double hw=r*Math.sqrt(ASPECT_VADOSE),hh=Math.min(18,r/Math.sqrt(ASPECT_VADOSE));
        double tEnd=paleo.levelAt(px[m-1],pz[m-1],0);
        double top=ys-hh*.4;
        double slope=Noise.clamp((top-tEnd-hh*.3)/Math.max(1,total*1.35),CANYON_SLOPE*.5,CANYON_MAX_SLOPE);
        // a stream-cut canyon meanders strongly (sinuosity 1.3 to 2) and runs down in steps, with a knickpoint where each one drops
        var corners=walk(s,guide,((long)riverCell<<8)^77,SIGMA_VADOSE,.25,Math.max(1.2*hw,10),false);
        double stepH=2.5+3*hash(0x57E9L,riverCell,0);
        double[] fit=new double[3];
        int prev=-1,made=0;double dist=0,lastX=sw[0],lastZ=sw[1],lastY=top;
        int endCellNode=cells.get(cells.size()-1);
        for(int ci=0;ci<corners.size();ci++) {
            double[] P=corners.get(ci);
            if(ci>0) dist+=Math.hypot(P[0]-corners.get(ci-1)[0],P[1]-corners.get(ci-1)[1]);
            boolean first=made==0,lastPt=ci==corners.size()-1;
            if(lastPt&&nodeVertex.containsKey(endCellNode)) {
                int v=nodeVertex.get(endCellNode);
                if(prev>=0&&prev!=v) part.segment(prev,v,Type.VADOSE);
                prev=v;made++;lastX=part.x[v];lastZ=part.z[v];lastY=part.y[v];break;
            }
            // the stream's meander across the path, none at the swallet or at the trunk
            double headC=smoothHeading(corners,ci);
            double envC=Math.min(1,Math.min(ci,corners.size()-1-ci)*SAMPLE/25);
            double latC=Noise.clamp(AMP_VADOSE*unit(0x3E7A3L,dist+(riverCell%100000)*13.0,55)+4*unit(0x3E7A4L,dist+(riverCell%100000)*13.0,30),-.4*w,.4*w)*envC;
            double cx2=P[0]-Math.sin(headC)*latC,cz2=P[1]+Math.cos(headC)*latC;
            if(ci>0&&ci<corners.size()-1) {P=new double[]{cx2,cz2,P[2],P[3]};}
            double level=paleo.levelAt(P[0],P[1],0);
            double fall=top-slope*dist;
            double y=Math.max(top-stepH*stairs((top-fall)/stepH),level+hh*.2);
            fit[0]=y;fit[1]=hw*(.75+.5*(radiusFactor(P[0],P[1],0)-.45)/1.75);fit[2]=hh;
            if(!fit(P[0],P[1],fit,first)) {
                if(!first) break;
                double ground=table.groundAt(P[0],P[1]);
                fit[0]=Math.min(y,ground-1);fit[1]=hw;fit[2]=Math.min(hh,Math.max(.8,(ground-SolubleBeds.FLOOR)/2));
            }
            int v=part.vertex(P[0],P[1],fit[0],fit[1],fit[2],first?OPENING:0);
            if(prev>=0) part.segment(prev,v,Type.VADOSE);
            prev=v;lastX=P[0];lastZ=P[1];lastY=fit[0];made++;
        }
        if(made<2) {stats.swalletsDropped++;return;}
        // A drop left at the end of the run is a shaft down to the table.
        double tL=paleo.levelAt(lastX,lastZ,0);
        if(lastY-tL>hh*.4+4&&prev>=0) {
            double rs=Math.max(1.5,hw*.8);
            // This upper vertex also terminates the final VADOSE taper. Its vertical radius therefore belongs to
            // that ordinary passage even though the SHAFT ignores it. A zero here used to make SolverCarve reject
            // the complete solver during chunk generation before it could reach the shaft-specific carve path.
            int a=part.vertex(lastX,lastZ,lastY,rs,hh,0),b=part.vertex(lastX,lastZ,tL+hh*.3,rs,0,0);
            part.segment(prev,a,Type.VADOSE);
            part.segment(a,b,Type.SHAFT);
        }
        stats.swallets++;
        swallets.add(new Swallet(sw[0],sw[1],ys,riverCell,flow,preLossFlow,captureFraction));
    }

    // ------------------------------------------------------------------------------------------------ A8, a chamber where passages meet
    /** A chamber is cut where two or more passages of radius at least {@link #ROOM_JUNCTION} meet (mixing corrosion and the crossing of joints widen the water's
     *  way), and now and then (about one in four) where a passage passes onto a joint (a crossing of joints) and on a trunk of radius at least {@link #ROOM_TRUNK}:
     *  1.5 to 2.5 of the passage's radii, long along a joint. The breakdown of its roof is NOT modelled: this is the void, not the rubble. */
    public static final double ROOM_JUNCTION=3,ROOM_TRUNK=6;
    private void room(Stage s,Part part,int cell,int junction,double r) {
        double[] c=nodeXZ(cell,s.k);
        // A chamber follows the local structural guide nearest the flow; undeformed rock retains the flow axis.
        var sample=structure.at(part.x[junction],part.y[junction],part.z[junction]);
        double[] sets=angles(sample);
        double way=Noise.unit(seed^0x600D5L^(long)cell*31+s.k)*Math.PI;
        if(s.kind[cell]==1&&s.par[cell]>=0) {var p=nodeXZ(s.par[cell],s.k);way=Math.atan2(p[1]-c[1],p[0]-c[0]);}
        double ang=way,best=9;
        if(sample.jointIntensity()>0)for(double a:sets) {double d=Math.abs(Math.atan2(Math.sin(2*(a-way)),Math.cos(2*(a-way))))/2;if(d<best) {best=d;ang=a;}}
        chamber(s,part,junction,r,ang);
    }

    // ------------------------------------------------------------------------------------------------ the discharge
    private Discharge discharge(Stage s,int root,Part part,java.util.Map<Integer,Integer> nodeVertex) {
        int o=s.par[root];
        if(o<0) return null;
        int gap=s.gap[root];
        var kind=Outlet.SPRING;
        if(!beds.land(o)) kind=Outlet.SEA;
        else if((table.flags(o)&WaterTable.LAKE)!=0) kind=Outlet.LAKE;
        else if((table.flags(o)&WaterTable.RIVER)!=0) kind=Outlet.RIVER;
        boolean presentRiver=s.k==0&&kind==Outlet.RIVER&&gap==0&&adjacent(root,o);
        double[] a=nodeXZ(root,s.k),b=nodeXZ(o,s.k);
        if(presentRiver) {
            b=riverOutletPoint(o,a[0],a[1]);
            if(b==null) return null;
        }
        if(gap>0||!adjacent(root,o)) {
            // the passage ends at its last cell; the water reaches the outlet through the fractures of the rock between
            return new Discharge(kind,b[0],b[1],s.T[o],o,Math.max(1,gap),false);
        }
        Integer rv=nodeVertex.get(root);
        if(rv==null) return null;
        // the mouth: on the line to the outlet cell, where the ground comes down to the level (at most to the outlet's centre; at the sea, no
        // further than half way to the next cell)
        // The mouth: on the line to the outlet cell, where the ground comes down to the level (at most to the outlet's centre; at the sea, no further than
        // half way to the next cell). The tunnel to it runs through rock that does not dissolve (the cell beside a valley's floor is not at the level), so
        // its vertices are flagged TUNNEL and exempt from the package and roof rules, and it is cut in steps like any passage.
        double smax=kind==Outlet.SEA?.5:1;
        double sOpen=smax;
        // A river must reach its named centreline. Preserve the established terrain/level search for other outlets.
        if(!presentRiver) for(double q=.25;q<=smax+1e-9;q+=.0625) {
            double qx=a[0]+(b[0]-a[0])*q,qz=a[1]+(b[1]-a[1])*q;
            if(table.groundAt(qx,qz)-paleo.levelAt(qx,qz,s.k)<=2.5) {sOpen=q;break;}
        }
        double x=a[0]+(b[0]-a[0])*sOpen,z=a[1]+(b[1]-a[1])*sOpen;
        double ground=presentRiver?exactGround(x,z):table.groundAt(x,z),level=paleo.levelAt(x,z,s.k);
        if(presentRiver) {
            var sample=model.column((int)Math.floor(x),(int)Math.floor(z));
            boolean surfaceWet=(Double.isFinite(sample.water())&&sample.water()>sample.height())
                    ||(Double.isFinite(sample.fallingWater())&&Double.isFinite(sample.riverWater()));
            if(grid.cellAt(x,z)!=o||!surfaceWet||table.headAt(x,z)<ground+.5) return null;
        }
        double hw=part.hw[rv],hh=part.hh[rv];
        double y=Math.min(level,ground-1.2)-.25*hh;
        y=Math.max(y,FLOOR+hh);
        double hhMouth=Math.min(hh,Math.max(.8,(ground-FLOOR)/2));
        if(presentRiver&&y>ground) return null;
        double tunnel=Math.hypot(x-part.x[rv],z-part.z[rv]);
        int steps=Math.max(1,(int)Math.ceil(tunnel/SAMPLE));
        int prev=rv;
        for(int u=1;u<=steps;u++) {
            double q=(double)u/steps;
            boolean mouth=u==steps;
            // the tunnel is not a ruled line either: a meander across it that dies at both ends (its vertices are exempt from the rock rule, so it may wander)
            double across=mouth?0:AMP_EPI*.8*Math.sin(Math.PI*q)*unit(0x7A22E1L+s.k,u*SAMPLE+(root%100000)*7.0,70);
            double tl=Math.max(1e-6,tunnel);
            double mx=part.x[rv]+(x-part.x[rv])*q-(z-part.z[rv])/tl*across,mz=part.z[rv]+(z-part.z[rv])*q+(x-part.x[rv])/tl*across;
            double localHh=part.hh[rv]+(hhMouth-part.hh[rv])*q;
            double axis=part.y[rv]+(y-part.y[rv])*q;
            // Intermediate tunnel vertices retain a full native-rock roof under the exact generated column.
            // The OPENING endpoint itself reaches the river/lake/sea bed and is completed by SolverCarve's throat.
            if(presentRiver) {
                if(!mouth) {
                    double cap=exactGround(mx,mz)-ROOF-localHh;
                    if(cap<FLOOR+localHh) return null;
                    axis=Math.max(FLOOR+localHh,Math.min(axis,cap));
                }
            } else axis=Math.min(axis,table.groundAt(mx,mz)-1.0);
            int v=part.vertex(mx,mz,axis,hw,localHh,mouth?OPENING:TUNNEL);
            part.segment(prev,v,Type.EPIPHREATIC);prev=v;
        }
        return new Discharge(kind,x,z,y,o,0,true);
    }

    /** The same integer-column terrain top used by SolverCarve and the chunk generator at an actual mouth. */
    private int exactGround(double x,double z) {
        return model.column((int)Math.floor(x),(int)Math.floor(z)).top(model.config.seaLevel());
    }

    /** Closest sampled point of the named river reach that remains in its receiver cell and is physically wet/head-covered. */
    private double[] riverOutletPoint(int receiver,double fromX,double fromZ) {
        if(!model.rivers.contains(receiver)) return null;
        double[] best=null;
        double bestDistance=Double.POSITIVE_INFINITY;
        for(int step=0;step<=16;step++) {
            var point=model.rivers.point(receiver,step/16.0);
            var world=grid.block(grid.face(receiver),point.x(),point.z());
            double x=world[0],z=world[1];
            if(grid.cellAt(x,z)!=receiver) continue;
            var sample=model.column((int)Math.floor(x),(int)Math.floor(z));
            boolean wet=(Double.isFinite(sample.water())&&sample.water()>sample.height())
                    ||(Double.isFinite(sample.fallingWater())&&Double.isFinite(sample.riverWater()));
            if(!wet||table.headAt(x,z)<exactGround(x,z)+.5) continue;
            double distance=Math.hypot(x-fromX,z-fromZ);
            if(distance<bestDistance) {bestDistance=distance;best=world;}
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------ committing a system
    private void commit(List<SystemDraft> drafts,Stage s) {
        for(var draft:drafts) commit(s,draft.root(),draft.part(),draft.discharge(),draft.swallets(),draft.cells());
    }

    private void commit(Stage s,int root,Part part,Discharge disc,List<Swallet> swallets,int cells) {
        int base=nv;
        ensureVertices(nv+part.nv);
        for(int i=0;i<part.nv;i++) {
            vx[nv]=part.x[i];vz[nv]=part.z[i];vy[nv]=part.y[i];vhw[nv]=part.hw[i];vhh[nv]=part.hh[i];vflag[nv]=part.flag[i];nv++;
        }
        int from=ns;
        int id=systems.size();
        ensureSegments(ns+part.ns);
        for(int i=0;i<part.ns;i++) {
            sa[ns]=base+part.a[i];sb[ns]=base+part.b[i];ssys[ns]=id;stype[ns]=part.type[i];sstage[ns]=(byte)s.k;ns++;
        }
        systems.add(new Network(id,s.k,root,disc,swallets,s.Q[root],from,ns,cells));
    }
    private void ensureVertices(int need) {
        if(need<=vx.length) return;
        int m=Math.max(need,vx.length*2);
        vx=Arrays.copyOf(vx,m);vz=Arrays.copyOf(vz,m);vy=Arrays.copyOf(vy,m);vhw=Arrays.copyOf(vhw,m);vhh=Arrays.copyOf(vhh,m);vflag=Arrays.copyOf(vflag,m);
    }
    private void ensureSegments(int need) {
        if(need<=sa.length) return;
        int m=Math.max(need,sa.length*2);
        sa=Arrays.copyOf(sa,m);sb=Arrays.copyOf(sb,m);ssys=Arrays.copyOf(ssys,m);
        shaftUpper=Arrays.copyOf(shaftUpper,m);shaftLower=Arrays.copyOf(shaftLower,m);
        stype=Arrays.copyOf(stype,m);sstage=Arrays.copyOf(sstage,m);swater=Arrays.copyOf(swater,m);
    }

    // ------------------------------------------------------------------------------------------------ A9, shafts between levels
    private void shafts() {
        int base=ns;
        // bins of the main segments' mid-points, by system stage
        var byBin=new java.util.HashMap<Long,List<Integer>>();
        for(int s=0;s<base;s++) {
            Type t=TYPES[stype[s]];
            if(t==Type.VADOSE) continue;
            double mx=(vx[sa[s]]+vx[sb[s]])*.5,mz=(vz[sa[s]]+vz[sb[s]])*.5;
            byBin.computeIfAbsent(binKey(mx,mz,BIN*2),k->new ArrayList<>()).add(s);
        }
        var cand=new ArrayList<double[]>();
        for(int s=0;s<base;s++) {
            Type t=TYPES[stype[s]];
            if(t==Type.VADOSE) continue;
            int a=sa[s];
            double x=vx[a],z=vz[a],yUp=vy[a]-vhh[a];
            // nearest lower segment of another stage, below this vertex
            double bestGap=Double.MAX_VALUE;int bestSeg=-1;double bestY=0;
            long k0=binKey(x,z,BIN*2);int bx=(int)(k0>>32),bz=(int)k0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                var list=byBin.get((((long)(bx+dx))<<32)|((bz+dz)&0xFFFFFFFFL));
                if(list==null) continue;
                for(int o:list) {
                    if(sstage[o]==sstage[s]||ssys[o]==ssys[s]&&false) continue;
                    // closest approach in plan of the segment o to the point
                    double ax=vx[sa[o]],az=vz[sa[o]],bx2=vx[sb[o]],bz2=vz[sb[o]];
                    double ex=bx2-ax,ez=bz2-az,l2=ex*ex+ez*ez;
                    double q=l2<1e-9?0:Noise.clamp(((x-ax)*ex+(z-az)*ez)/l2,0,1);
                    double cx=ax+ex*q,cz=az+ez*q,d=Math.hypot(x-cx,z-cz);
                    double r=Math.max(vhw[sa[o]],vhw[sb[o]]);
                    if(d>Math.max(8,r*.6)) continue;
                    double yTop=(vy[sa[o]]+(vy[sb[o]]-vy[sa[o]])*q)+(vhh[sa[o]]+(vhh[sb[o]]-vhh[sa[o]])*q);
                    double gap=yUp-yTop;
                    if(gap<SHAFT_MIN_DROP||gap>140) continue;
                    if(gap<bestGap) {bestGap=gap;bestSeg=o;bestY=yTop;}
                }
            }
            if(bestSeg<0) continue;
            // the shaft must be inside one soluble package from the lower roof to the upper floor
            int cell=grid.cellAt(x,z);
            if(cell<0||!beds.land(cell)||!inOnePackage(cell,bestY,yUp)) continue;
            double flow=vhw[a];
            cand.add(new double[]{s,flow,x,z,yUp,bestY,bestSeg});
        }
        stats.shaftCandidates=cand.size();
        cand.sort((p,q)->{int c=Double.compare(q[1],p[1]);return c!=0?c:Integer.compare((int)p[0],(int)q[0]);});
        var taken=new java.util.HashMap<Long,List<double[]>>();
        var made=new ArrayList<Integer>();
        for(var c:cand) {
            double x=c[2],z=c[3];
            long k0=binKey(x,z,(int)SHAFT_SPACING);int bx=(int)(k0>>32),bz=(int)k0;
            boolean clash=false;
            for(int dz=-1;dz<=1&&!clash;dz++) for(int dx=-1;dx<=1&&!clash;dx++) {
                var l=taken.get((((long)(bx+dx))<<32)|((bz+dz)&0xFFFFFFFFL));
                if(l!=null) for(var o:l) if(Math.hypot(o[0]-x,o[1]-z)<SHAFT_SPACING) {clash=true;break;}
            }
            if(clash) continue;
            taken.computeIfAbsent(k0,kk->new ArrayList<>()).add(new double[]{x,z});
            int s=(int)c[0];
            double r=Noise.clamp(.5*Math.max(vhh[sa[s]],vhw[sa[s]]*.5),1.2,6);
            ensureVertices(nv+2);ensureSegments(ns+1);
            int va=nv++,vb=nv++;
            vx[va]=(float)x;vz[va]=(float)z;vy[va]=(float)c[4];vhw[va]=(float)r;vhh[va]=0;
            vx[vb]=(float)x;vz[vb]=(float)z;vy[vb]=(float)c[5];vhw[vb]=(float)r;vhh[vb]=0;
            sa[ns]=va;sb[ns]=vb;ssys[ns]=ssys[s];stype[ns]=(byte)Type.SHAFT.ordinal();sstage[ns]=sstage[s];
            shaftUpper[ns]=s;shaftLower[ns]=(int)c[6];
            made.add(ns);ns++;stats.shafts++;
        }
        shaftSegments=made.stream().mapToInt(Integer::intValue).toArray();
    }
    private boolean inOnePackage(int cell,double lo,double hi) {
        for(int p=0;p<beds.packages(cell);p++) if(lo>=beds.packageLow(cell,p)-.5&&hi<=beds.packageHigh(cell,p)+1.5) return true;
        return false;
    }
    private static long binKey(double x,double z,int bin) {
        return (((long)Math.floor(x/bin))<<32)|((long)Math.floor(z/bin)&0xFFFFFFFFL);
    }

    // ------------------------------------------------------------------------------------------------ A4, the water states
    private void water() {
        for(int s=0;s<ns;s++) swater[s]=(byte)waterOf(s).ordinal();
        // A flooded stretch with open passage both before and after it (along the flow, in one system) is a sump.
        int[] inFirst=new int[nv+1],outFirst=new int[nv+1];
        for(int s=0;s<ns;s++) {inFirst[sb[s]+1]++;outFirst[sa[s]+1]++;}
        for(int v=0;v<nv;v++) {inFirst[v+1]+=inFirst[v];outFirst[v+1]+=outFirst[v];}
        int[] inSeg=new int[ns],outSeg=new int[ns],ci=new int[nv],co=new int[nv];
        for(int s=0;s<ns;s++) {inSeg[inFirst[sb[s]]+ci[sb[s]]++]=s;outSeg[outFirst[sa[s]]+co[sa[s]]++]=s;}
        byte flooded=(byte)Water.FLOODED.ordinal();
        var toSump=new ArrayList<Integer>();
        for(int s=0;s<ns;s++) {
            var t=TYPES[stype[s]];
            if((t!=Type.EPIPHREATIC&&t!=Type.PHREATIC)||swater[s]!=flooded) continue;
            boolean before=false,after=false;
            for(int q=inFirst[sa[s]];q<inFirst[sa[s]+1];q++) {int o=inSeg[q];var ot=TYPES[stype[o]];if(ssys[o]==ssys[s]&&ot!=Type.SHAFT&&ot!=Type.ROOM&&swater[o]!=flooded) before=true;}
            for(int q=outFirst[sb[s]];q<outFirst[sb[s]+1];q++) {int o=outSeg[q];var ot=TYPES[stype[o]];if(ssys[o]==ssys[s]&&ot!=Type.SHAFT&&ot!=Type.ROOM&&swater[o]!=flooded) after=true;}
            if(before&&after) toSump.add(s);
        }
        for(int s:toSump) stype[s]=(byte)Type.SUMP.ordinal();
    }
    private Water waterOf(int s) {
        double mx=(vx[sa[s]]+vx[sb[s]])*.5,mz=(vz[sa[s]]+vz[sb[s]])*.5;
        double head=table.headAt(mx,mz);
        double top,bottom;
        if(stype[s]==(byte)Type.SHAFT.ordinal()) {top=Math.max(vy[sa[s]],vy[sb[s]]);bottom=Math.min(vy[sa[s]],vy[sb[s]]);}
        else {
            double y=(vy[sa[s]]+vy[sb[s]])*.5,hh=(vhh[sa[s]]+vhh[sb[s]])*.5;top=y+hh;bottom=y-hh;
        }
        if(top<=head+WATER_TOLERANCE) return Water.FLOODED;
        if(bottom>=head-WATER_TOLERANCE) return Water.AIR;
        return Water.LAKE;
    }
    /** Tolerance of the water classification, blocks. */
    public static final double WATER_TOLERANCE=.5;

    // ------------------------------------------------------------------------------------------------ the spatial index and the queries
    private void index() {
        // each segment goes in every bin its box (grown by its widest half-width) touches
        var pairs=new long[Math.max(16,ns*4)];int np=0;
        for(int s=0;s<ns;s++) {
            double grow=Math.max(vhw[sa[s]],vhw[sb[s]])+1;
            double x0=Math.min(vx[sa[s]],vx[sb[s]])-grow,x1=Math.max(vx[sa[s]],vx[sb[s]])+grow,z0=Math.min(vz[sa[s]],vz[sb[s]])-grow,z1=Math.max(vz[sa[s]],vz[sb[s]])+grow;
            int bx0=(int)Math.floor(x0/BIN),bx1=(int)Math.floor(x1/BIN),bz0=(int)Math.floor(z0/BIN),bz1=(int)Math.floor(z1/BIN);
            for(int bz=bz0;bz<=bz1;bz++) for(int bx=bx0;bx<=bx1;bx++) {
                if(np==pairs.length) pairs=Arrays.copyOf(pairs,np*2);
                pairs[np++]=(((long)(((bx+32768)&0xFFFF)<<16|((bz+32768)&0xFFFF)))<<32)|s;
            }
        }
        binned=Arrays.copyOf(pairs,np);Arrays.sort(binned);
    }
    private int[] segmentsInBin(int bx,int bz) {
        long key=((long)(((bx+32768)&0xFFFF)<<16|((bz+32768)&0xFFFF)))<<32;
        int lo=0,hi=binned.length;
        while(lo<hi) {int mid=(lo+hi)>>>1;if(binned[mid]<key) lo=mid+1;else hi=mid;}
        int e=lo;while(e<binned.length&&(binned[e]&0xFFFFFFFF00000000L)==key) e++;
        int[] out=new int[e-lo];for(int i=lo;i<e;i++) out[i-lo]=(int)(binned[i]&0xFFFFFFFFL);
        return out;
    }

    /** The segments whose bins touch the box of half-side {@code reach} round a point: a superset of those within {@code reach} of it (for pictures and
     *  coexistence checks), each once, ascending. */
    public int[] segmentsNear(double x,double z,double reach) {
        var set=new java.util.TreeSet<Integer>();
        for(int bz=(int)Math.floor((z-reach)/BIN);bz<=(int)Math.floor((z+reach)/BIN);bz++)
            for(int bx=(int)Math.floor((x-reach)/BIN);bx<=(int)Math.floor((x+reach)/BIN);bx++)
                for(int s:segmentsInBin(bx,bz)) set.add(s);
        return set.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Whether any part of any passage reaches the 16-block chunk whose north-west block is (minX, minZ). */
    public boolean touches(int minX,int minZ) {return touches(minX,minZ,0);}
    /** The same with every passage grown by {@code margin} blocks: what a carver that roughens the walls and cuts entrances asks, so a chunk its
     *  noise or its throats can reach is not skipped (added by the carve lane, see {@link SolverCarve}; {@code touches(x, z)} is {@code touches(x, z, 0)}). */
    public boolean touches(int minX,int minZ,int margin) {
        if(ns==0) return false;
        for(int bz=Math.floorDiv(minZ-margin,BIN);bz<=Math.floorDiv(minZ+15+margin,BIN);bz++) for(int bx=Math.floorDiv(minX-margin,BIN);bx<=Math.floorDiv(minX+15+margin,BIN);bx++) {
            for(int s:segmentsInBin(bx,bz)) {
                double grow=Math.max(vhw[sa[s]],vhw[sb[s]])+1+margin;
                if(Math.min(vx[sa[s]],vx[sb[s]])-grow>minX+16||Math.max(vx[sa[s]],vx[sb[s]])+grow<minX) continue;
                if(Math.min(vz[sa[s]],vz[sb[s]])-grow>minZ+16||Math.max(vz[sa[s]],vz[sb[s]])+grow<minZ) continue;
                return true;
            }
        }
        return false;
    }

    /** The block heights, inclusive, at which segment {@code s} is hollow in the column (bx, bz): {@code {lo, hi}}, or null where the column misses it. A block is hollow
     *  if its centre lies inside the segment's section: an ellipse of half-width and half-height interpolated along the segment, swept between the
     *  vertices with round ends; a shaft is a vertical cylinder. */
    private int[] interval(int s,int bx,int bz) {
        double px=bx+.5,pz=bz+.5;
        int a=sa[s],b=sb[s];
        double ax=vx[a],az=vz[a],ex=vx[b]-ax,ez=vz[b]-az;
        double l2=ex*ex+ez*ez;
        double q=l2<1e-9?0:Noise.clamp(((px-ax)*ex+(pz-az)*ez)/l2,0,1);
        double d=Math.hypot(px-(ax+ex*q),pz-(az+ez*q));
        double yLo,yHi;
        if(stype[s]==(byte)Type.SHAFT.ordinal()) {
            if(d>vhw[a]) return null;
            yLo=Math.min(vy[a],vy[b]);yHi=Math.max(vy[a],vy[b]);
        } else {
            double hw=vhw[a]+(vhw[b]-vhw[a])*q,hh=vhh[a]+(vhh[b]-vhh[a])*q;
            if(d>=hw) return null;
            double e=hh*Math.sqrt(1-(d/hw)*(d/hw));
            double yc=vy[a]+(vy[b]-vy[a])*q;
            yLo=yc-e;yHi=yc+e;
        }
        int l=(int)Math.ceil(yLo-.5),h=(int)Math.floor(yHi-.5);
        return l>h?null:new int[]{l,h};
    }

    /** The heights, as ascending inclusive {@code lo, hi} pairs, at which the block column (bx, bz) is hollow: the union over every segment of
     *  {@link #interval}. THIS IS THE CONTRACT A CARVER WOULD CARVE. */
    public int[] hollowSpans(int bx,int bz) {
        int[] lo=new int[8],hi=new int[8];int n=0;
        for(int s:segmentsInBin(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN))) {
            int[] iv=interval(s,bx,bz);
            if(iv==null) continue;
            if(n==lo.length) {lo=Arrays.copyOf(lo,n*2);hi=Arrays.copyOf(hi,n*2);}
            lo[n]=iv[0];hi[n]=iv[1];n++;
        }
        if(n==0) return CaveRegistry.EMPTY;
        Integer[] idx=new Integer[n];for(int i=0;i<n;i++) idx[i]=i;
        final int[] flo=lo;Arrays.sort(idx,Comparator.comparingInt(i->flo[i]));
        int[] out=new int[2*n];int m=0;
        int cl=lo[idx[0]],ch=hi[idx[0]];
        for(int t=1;t<n;t++) {
            int l=lo[idx[t]],h=hi[idx[t]];
            if(l<=ch+1) ch=Math.max(ch,h);else {out[m++]=cl;out[m++]=ch;cl=l;ch=h;}
        }
        out[m++]=cl;out[m++]=ch;
        return Arrays.copyOf(out,m);
    }
    /** Whether the block (x, y, z) is hollow: asked of each segment on its own, with no merging, so it is an independent check of {@link #hollowSpans}. */
    public boolean contains(int x,int y,int z) {
        for(int s:segmentsInBin(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN))) {
            int[] iv=interval(s,x,z);
            if(iv!=null&&y>=iv[0]&&y<=iv[1]) return true;
        }
        return false;
    }
    /** Whether this cell belongs to the planned volume of one connected solver system. Uses the same bounded bin and
     *  per-segment interval as {@link #contains(int, int, int)}; it does not scan the system's full segment list. */
    public boolean contains(int system,int x,int y,int z) {
        for(int s:segmentsInBin(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN))) {
            if(ssys[s]!=system) continue;
            int[] iv=interval(s,x,z);
            if(iv!=null&&y>=iv[0]&&y<=iv[1]) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------ accessors
    public PlanetModel model() {return model;}
    public SolubleBeds beds() {return beds;}
    public WaterTable table() {return table;}
    public PaleoBaseLevels paleo() {return paleo;}
    public List<Network> systems() {return systems;}
    public int segmentCount() {return ns;}
    public int vertexCount() {return nv;}
    /** Duration of a stage's stand, years, as this planet draws it. */
    public double durationYears(int stage) {return durationYears[stage];}
    public Type type(int s) {return TYPES[stype[s]];}
    public Water water(int s) {return Water.values()[swater[s]];}
    public int stage(int s) {return sstage[s];}
    public int system(int s) {return ssys[s];}
    public int vertexA(int s) {return sa[s];}
    public int vertexB(int s) {return sb[s];}
    public double vx(int v) {return vx[v];}
    public double vz(int v) {return vz[v];}
    public double vy(int v) {return vy[v];}
    public double halfWidth(int v) {return vhw[v];}
    public double halfHeight(int v) {return vhh[v];}
    public boolean opening(int v) {return (vflag[v]&OPENING)!=0;}
    /** A vertex of the short tunnel from a passage's last soluble cell to its mouth (through rock that does not dissolve): exempt from the package and roof rules. */
    public boolean tunnel(int v) {return (vflag[v]&TUNNEL)!=0;}
    /** A mouth or a tunnel to one. */
    public boolean exempt(int v) {return (vflag[v]&(OPENING|TUNNEL))!=0;}
    public Segment segment(int s) {
        int a=sa[s],b=sb[s];
        return new Segment(s,ssys[s],sstage[s],type(s),water(s),vx[a],vz[a],vy[a],vhw[a],vhh[a],vx[b],vz[b],vy[b],vhw[b],vhh[b]);
    }
    /** Segment indices of the shafts. */
    public int[] shaftSegments() {return shaftSegments.clone();}
    /** Exact upper source segment selected when this shaft was constructed, or -1 for a non-shaft/missing index. */
    public int shaftUpperSegment(int shaft) {
        return shaft>=0&&shaft<ns&&stype[shaft]==(byte)Type.SHAFT.ordinal()?shaftUpper[shaft]:-1;
    }
    /** Exact lower target segment selected when this shaft was constructed, or -1 for a non-shaft/missing index. */
    public int shaftLowerSegment(int shaft) {
        return shaft>=0&&shaft<ns&&stype[shaft]==(byte)Type.SHAFT.ordinal()?shaftLower[shaft]:-1;
    }
    /** Cross-section area of a segment (m2), mean of its ends; a shaft's is its circle. */
    public double area(int s) {
        int a=sa[s],b=sb[s];
        if(stype[s]==(byte)Type.SHAFT.ordinal()) {double r=vhw[a];return Math.PI*r*r;}
        return Math.PI*((double)vhw[a]*vhh[a]+(double)vhw[b]*vhh[b])*.5;
    }
    /** Volume estimate of a segment, cubic blocks: section times length (a shaft: circle times height). */
    public double volume(int s) {
        int a=sa[s],b=sb[s];
        if(stype[s]==(byte)Type.SHAFT.ordinal()) return area(s)*Math.abs(vy[a]-vy[b]);
        return area(s)*Math.hypot(vx[b]-vx[a],vz[b]-vz[a]);
    }
    /** Plan length of a segment, blocks (a shaft has none). */
    public double planLength(int s) {
        if(stype[s]==(byte)Type.SHAFT.ordinal()) return 0;
        int a=sa[s],b=sb[s];return Math.hypot(vx[b]-vx[a],vz[b]-vz[a]);
    }
    /** Bytes held: vertices, segments, systems (estimated per system), and the index. */
    public long bytes() {
        long swallets=0;for(var network:systems)swallets+=network.swallets.size();
        // The established estimate already includes each old Network and Swallet. Add exactly the new outlet-flow
        // double per network and the pre-loss/fraction doubles per retained swallet.
        return (long)nv*(4*5+1)+(long)ns*(4*5+3)+(long)binned.length*8+(long)systems.size()*96
                +systems.size()*8L+swallets*16L+shaftSegments.length*4L;
    }

    /** Where an existing cave river's end meets one of this solver's passages: the river's id, which end it is ({@code RESURGENCE}: the mouth of a river
     *  that resurges; {@code SUMP}: the far end of the flooded tube of one that ends in a sump; {@code SINK}: the upstream head), the end's world
     *  point and water level, the nearest solver segment to it in plan (any stage), the plan distance and the height of the river's water over that
     *  segment's axis. A carving lane joins a river's SUMP or RESURGENCE to a solver passage where the distance and height are small: these are the
     *  given endpoints, and no passage of the solver is drawn between them. */
    public record RiverLink(long river,String end,double x,double z,double y,int segment,double distance,double dy) {}
    /** Report and tests only (it needs the built rivers): every river end within {@code reach} blocks in plan of a solver passage. */
    public List<RiverLink> riverLinks(List<CaveRivers.River> rivers,double reach) {
        var out=new ArrayList<RiverLink>();
        var caves=model.caveRivers();
        for(var r:rivers) {
            for(int which=0;which<2;which++) {
                int v=which==0?0:r.vertices()-1;
                String end=which==1?"SINK":r.resurges()?"RESURGENCE":"SUMP";
                double[] p=caves.world(r.face(),r.x(v),r.z(v));
                int best=-1;double bd=Double.MAX_VALUE;
                for(int sg:segmentsNear(p[0],p[1],reach)) {
                    if(TYPES[stype[sg]]==Type.SHAFT) continue;
                    int a=sa[sg],b=sb[sg];
                    double ax=vx[a],az=vz[a],ex=vx[b]-ax,ez=vz[b]-az,l2=ex*ex+ez*ez;
                    double q=l2<1e-9?0:Noise.clamp(((p[0]-ax)*ex+(p[1]-az)*ez)/l2,0,1);
                    double d=Math.hypot(p[0]-(ax+ex*q),p[1]-(az+ez*q));
                    if(d<bd) {bd=d;best=sg;}
                }
                if(best<0||bd>reach) continue;
                int a=sa[best],b=sb[best];
                double axisY=(vy[a]+vy[b])*.5;
                out.add(new RiverLink(r.id(),end,p[0],p[1],r.level(v),best,bd,r.level(v)-axisY));
            }
        }
        return out;
    }

    /** Report and tests only: segments of this solver within {@code reach} blocks of a passage vertex of any built cave river, as a list of segment
     *  indices. Builds every cave-river tile near the solver's own passages. */
    public java.util.Set<Integer> nearRivers(List<CaveRivers.River> rivers,double reach) {
        var near=new java.util.TreeSet<Integer>();
        var caves=model.caveRivers();
        for(var r:rivers) {
            for(int v=0;v<r.vertices();v++) {
                double[] p=caves.world(r.face(),r.x(v),r.z(v));
                for(int bz=Math.floorDiv((int)(p[1]-reach),BIN);bz<=Math.floorDiv((int)(p[1]+reach),BIN);bz++)
                    for(int bx=Math.floorDiv((int)(p[0]-reach),BIN);bx<=Math.floorDiv((int)(p[0]+reach),BIN);bx++)
                        for(int s:segmentsInBin(bx,bz)) {
                            if(near.contains(s)) continue;
                            int a=sa[s],b=sb[s];
                            double ax=vx[a],az=vz[a],ex=vx[b]-ax,ez=vz[b]-az,l2=ex*ex+ez*ez;
                            double q=l2<1e-9?0:Noise.clamp(((p[0]-ax)*ex+(p[1]-az)*ez)/l2,0,1);
                            if(Math.hypot(p[0]-(ax+ex*q),p[1]-(az+ez*q))<=reach) near.add(s);
                        }
            }
        }
        return near;
    }
}
