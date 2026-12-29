package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R395. Ice shelves: where the polar ice flows off the land and out over a frozen sea, and floats.
 *
 *  THE CAUSE. A shelf is the seaward end of ice that is already moving, so it is sited from the ice and not from the sea.
 *  {@link Glaciers} routes the year's surviving snow down the finished height field -- cold on the equilibrium line,
 *  snow on moisture, flow on the ground's own fall -- and what that routing carries over the coast is the ICE DISCHARGE
 *  the land delivers to the sea: the seaward end of R270's tongues and of the ice cap on the flat cold ground between
 *  them, which R270 deliberately does not draw on land. This class routes it exactly as Glaciers does and keeps what
 *  reaches a sea cell. Three more clauses make it a shelf rather than a glacier snout:
 *  <ul>
 *  <li>a FROZEN SEA ({@link Freezing}'s own line): warm water melts a shelf from underneath faster than any ice sheet
 *      can feed it, which is why there are shelves round Antarctica and none off Norway;</li>
 *  <li>enough DISCHARGE, summed over the outlets a few cells apart ({@link #SUPPLY_MIN}): one small tongue calves its ice
 *      as it arrives, and it takes a whole coast of ice streams to push a plain out over the water;</li>
 *  <li>CONFINEMENT. A shelf is held up by the coast on either side of it -- the Ross and the Ronne each fill a bay -- and
 *      where the water opens past the headlands the ice has nothing to push against and breaks off. So the shelf grows
 *      from its outlets across the frozen sea, and every metre of growth costs more the less land surrounds the water
 *      ({@link #confinement}), until the discharge is spent. The front is where it ran out: across the mouth of a bay,
 *      far out in a long one, short on an open coast.</li>
 *  </ul>
 *
 *  THE FORM. A flat white plain standing {@link #FRONT_MIN} or more blocks over the water at its calving front and
 *  rising gently toward the land, ending in a sheer cliff with the sea against its foot. Along the HINGE, where the
 *  floating ice meets the land and flexes with every tide, it is cut by TIDAL CRACKS that run with the coast and open
 *  down to the sea; beyond them, where the flow is driven against a coast, it is buckled into PRESSURE RIDGES. On the
 *  plain's hollows lie MELTWATER LAKES, each laid level at generation and held in its own ice. And off the front stand
 *  the TABULAR BERGS it has calved: each drifted away on the model's own current and grounded where the sea first shoaled
 *  under its keel, so a berg stands on the sea bed and not on nothing.
 *
 *  WATER NEVER RUNS. Everything here that is water is either the sea's own, at the sea's own level and walled by ice or
 *  more sea, or a lake set a block under the lowest ice round it: nothing is added or drained after generation, and the
 *  season shows only in the ice's colour -- the bare blue ring each lake leaves where the summer melt reached.
 *
 *  Not terrain in the sampler's sense: the generator lays the shelf after the surface pass, the biome source names it
 *  ({@link #claims}), and the report and the census read the same answers. Siting is cheap -- one pass over the coarse
 *  cells -- and a shelf's raster, its front, cracks, ridges, lakes and bergs are laid out on its first touch. */
public final class IceShelves {
    // ---- siting ----
    /** Coarse ice discharge into one sea cell, in cells of accumulation (Glaciers' own flux), at which it is an outlet. */
    public static final double OUTLET_FLUX=1.0;
    /** Discharge an outlet cluster needs, summed, before it can push a shelf out over the water. */
    public static final double SUPPLY_MIN=6;
    /** Outlets this many cells apart feed one shelf. */
    static final int CLUSTER_GAP=3;
    /** The sea a shelf can stand over: the sea that freezes (Freezing's own line). */
    public static final double SEA_COLD=Freezing.MOVING_WATER;
    // ---- size ----
    /** The plain's area in square blocks from the discharge in square metres of accumulation a year: sublinear, because
     *  a bigger shelf loses more to its longer front, and bounded both ways. */
    public static final double AREA_SCALE=40,AREA_EXPONENT=.70,AREA_MIN=50_000,AREA_MAX=2_500_000;
    /** A shelf that laid out smaller than this is a fringe of fast ice, not a plain, and takes no ground. */
    public static final double LEAST_AREA=30_000;
    /** The fine raster a shelf is laid out on, and the lattice its confinement is measured on, in blocks. */
    static final int S=8,LATTICE=32,RAYS=32;
    /** Nodes a shelf's raster is held under, by coarsening its spacing: about a megabyte of float per shelf laid out. */
    static final int NODES=640_000;
    /** Confinement below which water is open ocean the ice cannot hold, and how dear a block of growth over it is:
     *  a block over water with no land round it costs {@code 1+UNCONFINED_COST} blocks of the supply. */
    public static final double CONFINE_LEAST=.20,UNCONFINED_COST=3.5;
    /** How much dearer a block of growth is over a bed the ice is AGROUND on than over water that floats it: the ice
     *  that floats spreads freely, the ice on the bed is ground against it. Full where the bed is at the waterline and
     *  nothing where the sea is at least a draft deep. This is why a shelf reaches out into the deep water of its bay
     *  rather than fringing the shore. */
    public static final double GROUND_DRAG=15.0;
    /** The least share of a laid-out plain that must FLOAT -- the bed at least a draft under the waterline -- for the
     *  cluster to be a shelf at all. Under it the ice is a grounded fringe of fast ice on a shallow flat: real enough,
     *  but not a raft, with no front standing in water a berg could be calved into and nothing for a tide to flex. */
    public static final double AFLOAT_LEAST=.50;
    /** How much of a column's own freeboard is FIRN, and how much of it is firn and packed ice together, before the blue
     *  ice deep in the body. Shares and not block counts, so the skin is in proportion to what the ice stands. */
    public static final double FIRN_SHARE=.45,PACKED_SHARE=.85;
    // ---- form ----
    /** Freeboard at the front, least and spread with supply, in blocks; and how much higher it stands at the hinge. */
    public static final double FRONT_MIN=22.5,FRONT_SPAN=6,GROUNDING_RISE=8;
    /** The least freeboard a shelf may thin to where the water allows no more: under this the ice is a fringe of fast ice
     *  rather than a shelf with a calving front, and the cluster is better refused than drawn as a low white step. */
    public static final double FRONT_LEAST=11;
    /** Blocks of ice under the water for each block over it. Real ice floats with eight ninths under; this world's polar
     *  sea is some twenty to fifty metres deep off a fed coast, so real ice would touch bottom everywhere and no berg could
     *  ever drift, and the ratio is the one that lets a shelf float over the deeper water off its front and a berg calved
     *  there drift until it meets a shoal, while both still ground on the shallows, as real ones do. */
    public static final double DRAFT_RATIO=1.0;
    /** The hinge: how far out from the land the apron and the ridges measure themselves, and the crack's spacing and
     *  width. The cracks' own BAND is not a distance from the land any more -- see {@link #HINGE_SLACK}. */
    public static final double HINGE=40,CRACK_SPACING=12.5,CRACK_WIDTH=1.3,CRACK_IN=3;
    /** THE HINGE ZONE, in blocks of water depth rather than blocks of distance. The grounding line is where the sea under
     *  the ice is exactly as deep as the ice's own draft: landward of it the ice rests on the bed and cannot move with the
     *  tide, seaward of it the ice floats and rises and falls as a body. The tidal cracks are the band between -- ice that
     *  is only just afloat, held by the grounded ice behind it and flexed twice a day against it -- and this is how far
     *  past the grounding line, measured in the water it has to spare over its draft, that band reaches. It is a DEPTH and
     *  not a distance on purpose: the hinge zone is wide where the bed is flat and narrow where it is steep, which is what
     *  a hinge zone does, and it falls out of the bathymetry instead of being drawn at a fixed range from the shore. */
    public static final double HINGE_SLACK=7;
    /** The band past the hinge that is buckled into pressure ridges where the flow is driven at the coast. */
    public static final double RIDGE_BAND=72,RIDGE_SPACING=10.5,RIDGE_HEIGHT=4.5;
    /** How far inland the grounded ice reaches over the coast, as a multiple of its freeboard at the hinge, and how
     *  steeply its surface rises inland while the ground lets it. */
    public static final double APRON_FACTOR=5,APRON_RISE=.035;
    /** The meltwater lakes: the spacing of the places a lake may lie, how many of them hold one, how far from the front
     *  and the hinge a lake keeps, and its size. */
    public static final double LAKE_SPACING=58,LAKE_SHARE=.42,LAKE_FRONT=70,LAKE_MIN=6,LAKE_SPAN=20;
    /** How far out a lake's bank of bare blue ice reaches, as a share of its own radius. */
    public static final double BANK=1.6;
    /** How far out from the land a lake's every column keeps: past the tidal cracks, whose slots would drain it. It may lie
     *  among the pressure ridges -- meltwater gathers in the troughs between them -- because a ridge only ever stands higher
     *  than the plain it buckles, so it can only add to the ice that holds a lake. */
    public static final double LAKE_HINGE=HINGE+10;
    // ---- bergs ----
    /** A tabular berg's length, least and spread, in blocks. */
    public static final double BERG_MIN=38,BERG_SPAN=96;
    /** How far a calved berg is followed on the current before it is given up as drifted out of this world's picture,
     *  and the step it is followed in. */
    public static final double DRIFT_MAX=2600,DRIFT_STEP=12;
    /** The least water, in blocks, under every part of a grounded berg: a shoal, not a beach. */
    public static final double SHOAL_LEAST=3;
    static final int BIN=256;
    private static final long SALT=0x1CE5_4E1FL;

    /** One shelf as sited: the outlet cells feeding it, their discharge in square metres of a year's accumulation, where
     *  its ice comes from, and the box its layout, its apron and its bergs may use. */
    public record Shelf(int id,int face,double x,double z,double supply,int[] outlets,double area,long seed,
                        int minX,int minZ,int maxX,int maxZ) {}
    /** A meltwater lake: centre, half length along the flow and half width across it, the flow's heading, its deepest
     *  water, and the level it is laid at (one block under the lowest ice round it). */
    public record Lake(double x,double z,double along,double across,double dirX,double dirZ,int depth,int level,long seed,
                       int minX,int minZ,int maxX,int maxZ) {}
    /** A tabular berg grounded where it drifted: centre, half length and half width, heading of its long axis, its top,
     *  its draft, how far it drifted and the tilt it settled at. */
    public record Berg(double x,double z,double half,double halfWidth,double dirX,double dirZ,double top,double draft,
                       double drift,double tiltA,double tiltB,long seed,int minX,int minZ,int maxX,int maxZ) {}
    public enum Part {
        /** The plain over the sea, floating or grounded on the bed. */
        SHELF,
        /** The grounded ice that carries the plain up onto the coast behind the hinge. */
        APRON,
        /** A tabular berg grounded on a shoal. */
        BERG
    }
    public enum Material {NONE,FIRN,PACKED_ICE,BLUE_ICE,WATER,AIR}

    /** The shelf's answer at a column. {@code surface} is the top of the ice (ridges included); {@code keel} the base of
     *  a floating shelf, which a column's own ground overrides where the bed is shallower; {@code front} how far in from
     *  the calving front the column stands, in blocks; {@code hinge} how far out from the land; {@code crack} whether a
     *  tidal crack is cut through it; {@code lake} and {@code water} the lake and its level, or null and MIN_VALUE;
     *  {@code melt} whether its top is the bare blue ice a lake's summer high left; {@code ridge} blocks of ridge. */
    public record At(Shelf shelf,Part part,double surface,double keel,double ground,double front,double hinge,
                     boolean crack,Lake lake,int water,int lakeDepth,boolean melt,double ridge,Berg berg) {
        public int top() {return (int)Math.floor(surface);}
    }

    private final PlanetModel model;
    private final int sea;
    private final List<Shelf> shelves;
    private final Map<Long,int[]> bins;
    private final int fedCells,clusters,outletCells;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static IceShelves of(PlanetModel model) {
        var built=model.derived(IceShelves.class);
        if(built!=null) return built;
        synchronized(IceShelves.class) {
            built=model.derived(IceShelves.class);
            if(built==null) built=model.derive(IceShelves.class,new IceShelves(model));
            return built;
        }
    }

    private enum Front { LEGACY, BOUNDED }
    private final boolean boundedFront;

    /** Set from the saved generator before publication. Neither a late call nor a
     *  second caller can change a planet's choice once made. */
    public static void configureFront(PlanetModel model,boolean bounded) {
        Front choice=bounded?Front.BOUNDED:Front.LEGACY;
        if(model.derive(Front.class,choice)!=choice)
            throw new IllegalStateException("Ice shelf front already selected");
    }

    // A preset can be customized after selection. Retain its saved choice but
    // only resolve the front on the bounded grids covered by the rollout.
    static boolean supportsBoundedFront(PlanetConfig config) {
        if(config.topology()!=PlanetConfig.Topology.BOUNDED) return false;
        var small=PlanetConfig.Size.SMALL;
        var medium=PlanetConfig.Size.MEDIUM;
        return (config.side()==small.side&&config.resolution()==small.resolution)
                ||(config.side()==medium.side&&config.resolution()==medium.resolution);
    }

    IceShelves(PlanetModel model) {
        boundedFront=model.derive(Front.class,Front.LEGACY)==Front.BOUNDED&&supportsBoundedFront(model.config);
        this.model=model;var grid=model.grid;var config=model.config;
        int count=grid.count;sea=config.seaLevel();
        double cw=config.cellWidth();
        // ---- the ice discharge: Glaciers' own recipe, routed down the finished height field, kept where it crosses
        // the coast. The land-side flux is exactly the one a glacier head is sited from, so a tidewater tongue's
        // catchment and the flat ice cap between the tongues are both counted, and neither twice. ----
        float[] flux=new float[count];
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea) continue;
            double cold=Noise.clamp((Glaciers.ELA-Glaciers.temperature(model,i))/.40,0,1);
            double snow=Noise.clamp((model.moisture(i)-Glaciers.SNOW_GONE)/(Glaciers.SNOW_FULL-Glaciers.SNOW_GONE),0,1);
            flux[i]=(float)(cold*snow);
        }
        Integer[] order=new Integer[count];
        for(int i=0;i<count;i++) order[i]=i;
        Arrays.sort(order,Comparator.<Integer>comparingDouble(i->model.height(i)).reversed().thenComparingInt(i->i));
        float[] inflow=new float[count];
        for(int i:order) {
            if(flux[i]<=0||model.height(i)<=sea) continue;
            int lowest=-1;double drop=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(i,dx,dz);if(to==i) continue;
                double fall=(model.height(i)-model.height(to))/Math.hypot(dx,dz);
                if(fall>drop) {drop=fall;lowest=to;}
            }
            if(lowest<0) continue;
            if(model.height(lowest)>sea) {
                double survival=Noise.clamp((Glaciers.ELA+Glaciers.MELT_SPAN-Glaciers.temperature(model,lowest))/Glaciers.MELT_SPAN,0,1);
                flux[lowest]+=(float)(flux[i]*survival);
            } else inflow[lowest]+=flux[i];
        }
        // ---- the outlets: sea cells the ice arrives in, where the sea freezes ----
        boolean[] outlet=new boolean[count];int fed=0,outlets=0;
        for(int i=0;i<count;i++) {
            if(inflow[i]<=0) continue;
            if(model.temperature(i)>SEA_COLD) continue;
            fed++;
            if(inflow[i]>=OUTLET_FLUX) {outlet[i]=true;outlets++;}
        }
        fedCells=fed;outletCells=outlets;
        // ---- one shelf per cluster of outlets ----
        boolean[] seen=new boolean[count];
        var placed=new ArrayList<Shelf>();int[] refused=new int[1];int found=0;
        for(int i=0;i<count;i++) {
            if(!outlet[i]||seen[i]) continue;
            found++;
            var cells=new ArrayList<Integer>();var stack=new ArrayDeque<Integer>();
            stack.push(i);seen[i]=true;
            while(!stack.isEmpty()) {
                int c=stack.pop();cells.add(c);
                for(int dz=-CLUSTER_GAP;dz<=CLUSTER_GAP;dz++) for(int dx=-CLUSTER_GAP;dx<=CLUSTER_GAP;dx++) {
                    int to=grid.neighbor(c,dx,dz);
                    if(to==c||seen[to]||!outlet[to]||grid.face(to)!=grid.face(i)) continue;
                    seen[to]=true;stack.push(to);
                }
            }
            double q=0;for(int c:cells) q+=inflow[c];
            // The supply in square metres of accumulation: a cell's flux is its share of the snow-bearing ground
            // draining through it, so the cell's own area is what turns the number into ice.
            double supply=q*cw*cw;
            if(q<SUPPLY_MIN) {refused[0]++;continue;}
            // Weighted centre of the outlets: where the ice comes from.
            double sx=0,sz=0,minX=Double.MAX_VALUE,minZ=Double.MAX_VALUE,maxX=-Double.MAX_VALUE,maxZ=-Double.MAX_VALUE;
            int face=grid.face(i);
            for(int c:cells) {
                double[] p=grid.block(face,grid.x(c),grid.z(c));
                sx+=p[0]*inflow[c];sz+=p[1]*inflow[c];
                minX=Math.min(minX,p[0]);maxX=Math.max(maxX,p[0]);minZ=Math.min(minZ,p[1]);maxZ=Math.max(maxZ,p[1]);
            }
            double area=Math.clamp(AREA_SCALE*Math.pow(supply,AREA_EXPONENT),AREA_MIN,AREA_MAX);
            double reach=reach(area)+cw;
            int[] ids=cells.stream().mapToInt(Integer::intValue).toArray();
            long seed=Noise.mix(model.seed^SALT^((long)i*0x9E3779B97F4A7C15L));
            // The box holds the plain, its apron and the bergs it can calve: a berg drifts up to DRIFT_MAX from the front.
            double margin=reach+DRIFT_MAX*.5+BERG_MIN+BERG_SPAN;
            placed.add(new Shelf(placed.size(),face,sx/q,sz/q,supply,ids,area,seed,
                    (int)Math.floor(minX-margin),(int)Math.floor(minZ-margin),(int)Math.ceil(maxX+margin),(int)Math.ceil(maxZ+margin)));
        }
        shelves=List.copyOf(placed);clusters=found;
        var building=new HashMap<Long,List<Integer>>();
        for(var s:shelves)
            for(int bz=Math.floorDiv(s.minZ(),BIN);bz<=Math.floorDiv(s.maxZ(),BIN);bz++)
                for(int bx=Math.floorDiv(s.minX(),BIN);bx<=Math.floorDiv(s.maxX(),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(s.id());
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d ice shelf candidates from %d outlet clusters over %d frozen sea cells the land's ice "
                        +"reaches; refused: %d fed too little",shelves.size(),found,fed,refused[0]);
    }
    /** How far from its outlets a shelf of this area may reach, in blocks: a long bay's worth. */
    static double reach(double area) {return 1.5*Math.sqrt(area);}
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    /** Fed outlets. Only a candidate whose lazy layout is valid can claim a column. */
    public List<Shelf> shelves() {return shelves;}
    public String census() {return census;}
    public int fedCells() {return fedCells;}
    public int outletCells() {return outletCells;}
    public int clusters() {return clusters;}
    public PlanetModel model() {return model;}
    public Layout layout(Shelf s) {return layouts.computeIfAbsent(s.id(),id->new Layout(this,shelves.get(id)));}
    /** Whether any shelf's box can reach a chunk whose north-west block is (minX, minZ): the generator's gate. */
    public boolean touches(int minX,int minZ) {
        if(shelves.isEmpty()) return false;
        for(int[] o:images()) for(int bz=Math.floorDiv(minZ+o[1],BIN);bz<=Math.floorDiv(minZ+o[1]+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX+o[0],BIN);bx<=Math.floorDiv(minX+o[0]+15,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }
    /** The offsets a block's column is looked up at: itself, and on a wrapped planet the repeats across each edge, since a
     *  shelf at a pole straddles the seam there and its box is kept in one piece. */
    private int[][] images() {
        if(model.config.topology()!=PlanetConfig.Topology.WRAPPED) return SELF;
        int side=model.config.side();
        return new int[][]{{0,0},{side,0},{-side,0},{0,side},{0,-side},{side,side},{side,-side},{-side,side},{-side,-side}};
    }
    private static final int[][] SELF={{0,0}};

    private record Held(long key,At at) {}
    private final Held[] recent=new Held[1<<15];
    /** The shelf's answer at a column, or null where no shelf takes it. Racy direct-mapped memo, as the glaciers' is:
     *  every entry is a pure function of its column. */
    public At at(int blockX,int blockZ) {
        if(shelves.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held==null||held.key()!=k) {
            At best=answer(blockX,blockZ);
            if(best==null) best=seam(blockX,blockZ);
            if(boundedFront&&best!=null&&best.part()==Part.SHELF&&best.ground()==sea
                    &&!best.crack()&&best.lake()==null&&isolatedFlat(blockX,blockZ,best)) best=null;
            recent[slot]=held=new Held(k,best);
        }
        return held.at();
    }
    // A zero-depth tidal flat may cross the continuous sea threshold several times
    // while the block tops are level. Check posts only after the apron,
    // berg and seam decisions. Read unfiltered neighbours so this never recurses.
    private boolean isolatedFlat(int x,int z,At at) {
        var center=model.column(x,z);
        if(center.top(sea)!=sea||center.water()!=sea) return false;
        for(int[] d:SEAM_SIDES) {
            int nx=x+d[0],nz=z+d[1];
            var n=model.column(nx,nz);
            if(n.top(sea)!=sea||n.water()>sea) return false;
            var neighbour=answer(nx,nz);
            if(neighbour!=null) {
                // Two tidal cells in a dry hollow can each count the other as support.
                // Reject only a closed pair outside the actual front. A connection to
                // an apron, a third column, open water or a real shelf tip keeps both.
                if(n.water()!=sea||neighbour.ground()!=sea||neighbour.part()!=Part.SHELF
                        ||neighbour.shelf()!=at.shelf()||neighbour.crack()||neighbour.lake()!=null) return false;
                if(!dryRim(x,z,nx,nz)||!dryRim(nx,nz,x,z)) return false;
                var l=layout(at.shelf());
                return !l.shelfSea(x,z)&&!l.shelfSea(nx,nz);
            }
            if(seam(nx,nz)!=null) return false;
        }
        return true;
    }
    private boolean dryRim(int x,int z,int mateX,int mateZ) {
        for(int[] d:SEAM_SIDES) {
            int nx=x+d[0],nz=z+d[1];
            if(nx==mateX&&nz==mateZ) continue;
            var n=model.column(nx,nz);
            // seam() never fills land above sea level.
            if(n.height()<=sea||n.top(sea)!=sea||n.water()>sea||answer(nx,nz)!=null) return false;
        }
        return true;
    }
    /** The highest answer any shelf gives at a column. */
    private At answer(int blockX,int blockZ) {
        At best=null;
        for(int[] o:images()) {
            int x=blockX+o[0],z=blockZ+o[1];
            int[] ids=bins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) continue;
            for(int id:ids) {
                var s=shelves.get(id);
                if(x<s.minX()||x>s.maxX()||z<s.minZ()||z>s.maxZ()) continue;
                var a=layout(s).at(x,z);
                if(a!=null&&(best==null||a.surface()>best.surface())) best=a;
            }
        }
        return best;
    }
    /** Whether ANY shelf puts ice of any kind -- plain, berg or apron -- over a column. Answered without {@link #at} and
     *  without {@link #seam}, so the fill that closes a walled-in column can ask it of that column's neighbours without
     *  turning round on itself, and so a hole ringed by a NEIGHBOURING shelf's ice, or by nothing but apron, is seen for
     *  what it is. Both of those got past the old test, which read only the one layout's own plain. */
    public boolean ice(int blockX,int blockZ) {
        if(shelves.isEmpty()) return false;
        for(int[] o:images()) {
            int x=blockX+o[0],z=blockZ+o[1];
            int[] ids=bins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) continue;
            for(int id:ids) {
                var s=shelves.get(id);
                if(x<s.minX()||x>s.maxX()||z<s.minZ()||z>s.maxZ()) continue;
                if(layout(s).ice(x,z)) return true;
            }
        }
        return false;
    }
    /** Where two shelves' fronts meet, the sea left between them one block wide with ice on three or four sides is a well,
     *  not a seam: it takes the ice of its highest neighbour. Biome queries also reach here far from every shelf.
     *  Check the cached layouts before a terrain lookup can build a fine erosion tile. */
    private At seam(int blockX,int blockZ) {
        boolean near=false;
        for(int[] o:images()) {
            int x=blockX+o[0],z=blockZ+o[1];
            int[] ids=bins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) continue;
            for(int id:ids) {
                var s=shelves.get(id);
                if(x<s.minX()||x>s.maxX()||z<s.minZ()||z>s.maxZ()) continue;
                var l=layout(s);
                if(l.valid&&l.frontRaw(x+.5,z+.5)>-24) near=true;
            }
        }
        if(!near) return null;
        double ground=model.column(blockX,blockZ).height();
        if(ground>sea) return null;
        At best=null;int iced=0;
        for(int[] d:SEAM_SIDES) {
            var n=answer(blockX+d[0],blockZ+d[1]);
            if(n==null) continue;
            iced++;
            if(n.part()==Part.SHELF&&!n.crack()&&n.water()==Integer.MIN_VALUE&&(best==null||n.surface()>best.surface())) best=n;
        }
        // A hole ringed by nothing but APRON had no plain neighbour to take a surface from and was left open water walled
        // by twenty blocks of ice, which the census counts as a pit. Any iced neighbour will do for the surface.
        if(best==null) for(int[] d:SEAM_SIDES) {
            var n=answer(blockX+d[0],blockZ+d[1]);
            if(n!=null&&!n.crack()&&n.water()==Integer.MIN_VALUE&&(best==null||n.surface()>best.surface())) best=n;
        }
        if(best==null) return null;
        if(iced<3&&!(boundedFront&&ground<sea&&ground>=sea-.5
                &&closedFlat(blockX,blockZ,layout(best.shelf())))) return null;
        return new At(best.shelf(),Part.SHELF,best.surface(),best.keel(),ground,best.front(),best.hinge(),
                false,null,Integer.MIN_VALUE,0,false,0,null);
    }
    // The first hole walk can close a neck behind itself. Check the remaining
    // shallow flat against those answers, never against seam() or at() recursively.
    // Every cell must touch a full wall from this shelf. Bound the diameter
    // of the component so all starting cells see the same decision.
    private boolean closedFlat(int x,int z,Layout layout) {
        int reach=Layout.HOLE_REACH;
        long[] cells=new long[reach*reach];
        cells[0]=key(x,z);
        int size=1;
        for(int i=0;i<size;i++) {
            int bx=(int)(cells[i]>>32),bz=(int)cells[i];
            var c=model.column(bx,bz);
            if(c.height()>=sea||c.water()!=sea||c.top(sea)!=sea||!(layout.frontRaw(bx+.5,bz+.5)>-24)) return false;
            boolean wall=false;
            sides: for(int[] d:SEAM_SIDES) {
                int nx=bx+d[0],nz=bz+d[1];
                long next=key(nx,nz);
                for(int j=0;j<size;j++) if(cells[j]==next) continue sides;
                var n=answer(nx,nz);
                if(n!=null) {
                    // Exact tide-plane shelf answers may still be removed by isolatedFlat.
                    if(n.shelf()!=layout.shelf||n.part()==Part.BERG||n.crack()||n.lake()!=null
                            ||n.top()<sea+FRONT_LEAST||model.column(nx,nz).top(sea)!=sea
                            ||n.part()==Part.SHELF&&n.ground()==sea) return false;
                    wall=true;
                    continue;
                }
                for(int j=0;j<size;j++) if(Math.abs(nx-(int)(cells[j]>>32))+Math.abs(nz-(int)cells[j])>=reach)
                    return false;
                cells[size++]=next;
            }
            if(!wall) return false;
        }
        return true;
    }

    private static final int[][] SEAM_SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    /** Whether a column is sea just off a shelf's front or round one of its bergs -- the water the ice stands against, and
     *  the zoomed edge of its cold biome, where vanilla freezes the surface and so updates what lies under it. */
    public boolean skirts(int blockX,int blockZ) {
        if(shelves.isEmpty()) return false;
        for(int[] o:images()) {
            int x=blockX+o[0],z=blockZ+o[1];
            int[] ids=bins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) continue;
            for(int id:ids) {
                var s=shelves.get(id);
                if(x<s.minX()||x>s.maxX()||z<s.minZ()||z>s.maxZ()) continue;
                var l=layout(s);
                if(!l.valid) continue;
                if(l.frontAt(x+.5,z+.5)>-SKIRT) return true;
                for(var b:l.bergsNear(x,z)) if(Math.hypot(x+.5-b.x(),z+.5-b.z())<b.half()*1.4+SKIRT) return true;
            }
        }
        return false;
    }
    /** How far off the ice the sea bed is settled, in blocks. */
    public static final double SKIRT=10;
    /** The biome claim at a block (a quart's centre). Over the sea, the WHOLE column: the rock under the bed, the sea
     *  under the keel, the ice and all the sky over it; over the land, from a little under the apron's ground up.
     *
     *  The sky is the point. Vanilla decorates a chunk with the features of every biome in it and the chunks round it,
     *  and freeze_top_layer then freezes any standing water whose OWN biome is cold. With the claim stopping twelve
     *  blocks over the ice, the frozen ocean the climate table names the air over a shelf was in every chunk of it, and it
     *  froze the plain's meltwater lakes solid the moment they were laid. Claimed to the sky, a chunk inside the shelf holds
     *  no other biome and its lakes stand open; they freeze over only as vanilla freezes any cold biome's water, slowly,
     *  from random ticks. */
    public boolean claims(int blockX,int y,int blockZ) {
        var a=at(blockX,blockZ);
        if(a==null) return false;
        return a.part()!=Part.APRON||y>=a.ground()-8;
    }

    /** A smooth field in [-1,1] at a block, turned off the block grid so none of its contours runs along an axis. */
    static double field(long seed,double x,double z,double scale) {
        double a=Noise.unit(seed^0xA96L)*Math.PI;
        double c=Math.cos(a),s=Math.sin(a);
        return Noise.value(seed,(x*c-z*s)/scale,0,(x*s+z*c)/scale);
    }

    // ---------------------------------------------------------------------------------------------------------------
    /** A shelf's layout, built on its first touch: the raster its growth ran over, the plain, its front, and the lakes
     *  and bergs that belong to it. */
    public static final class Layout {
        public final IceShelves owner;
        public final PlanetModel model;
        public final Shelf shelf;
        private final int sea;
        /** Raster origin (the block of node 0,0) and size in nodes. */
        public final int ox,oz,w,h;
        /** The raster's spacing in blocks: {@link IceShelves#S} on a small box, coarser on a big one, so one layout's
         *  arrays stay inside {@link #NODES} nodes however many kilometres of coast its shelf covers. */
        public final int step;
        /** Per node: 0 unsampled, 1 land, 2 frozen sea, 3 sea too warm, 4 off the planet or another face. */
        final byte[] kind;
        /** Per node: the model's ground height. */
        final float[] ground;
        /** Per node: the growth's cost from the outlets (shelf and apron nodes), else infinite. */
        final float[] cost;
        /** Per node: how far in from the front, in blocks -- positive on the shelf, negative just off it. */
        final float[] front;
        /** Per node: how far out from the land over the shelf, and for an apron node how far inland (negative). */
        final float[] hinge;
        /** Per node: the flow's heading (the growth cost's gradient, unit) and the land's (the hinge distance's). */
        final float[] flowX,flowZ,awayX,awayZ;
        public final double frontCost,area,frontBoard,hingeBoard,frontLength;
        /** The share of the plain's own sea nodes the ice FLOATS on: the bed at least a draft under the waterline. */
        public final double afloat;
        public final boolean valid;
        /** Why a shelf that laid out as none did. */
        public final String refusal;
        public final List<Lake> lakes;
        public final List<Berg> bergs;
        /** Glacier tongues whose snouts stand in this shelf: R270's glaciers, whose seaward end it is. */
        public final int tongues;
        public final String summary;
        public final int driftedAway,melted;
        private final Map<Long,List<Lake>> lakeBins=new HashMap<>();
        private final Map<Long,List<Berg>> bergBins=new HashMap<>();
        private final byte[] latticeKind;private final float[] latticeConf;private final int lw,lh,lox,loz;
        private final double confineReach;

        Layout(IceShelves owner,Shelf s) {
            this.owner=owner;this.model=owner.model;this.shelf=s;sea=owner.sea;
            var config=model.config;double cw=config.cellWidth();
            double reach=reach(s.area());
            double apronReach=APRON_FACTOR*(FRONT_MIN+FRONT_SPAN+GROUNDING_RISE);
            // The raster covers the outlets and the reach round them, and the apron's reach inland; the box's extra
            // margin is the bergs', which are followed on the model's own columns and need no raster.
            double minX=Double.MAX_VALUE,minZ=Double.MAX_VALUE,maxX=-Double.MAX_VALUE,maxZ=-Double.MAX_VALUE;
            for(int c:s.outlets()) {
                double[] p=model.grid.block(s.face(),model.grid.x(c),model.grid.z(c));
                minX=Math.min(minX,p[0]-cw/2);maxX=Math.max(maxX,p[0]+cw/2);minZ=Math.min(minZ,p[1]-cw/2);maxZ=Math.max(maxZ,p[1]+cw/2);
            }
            double pad=reach+apronReach+2*S;
            // The spacing: eight blocks where the box allows it, coarser where a kilometre-wide cell's cluster makes the
            // box kilometres across. At eight throughout, one VERY_LARGE layout was 140 MB of raster and twenty-five of
            // them took an eight-gigabyte census run out of heap -- and a server holds two.
            double side=Math.max(maxX+pad-(minX-pad),maxZ+pad-(minZ-pad));
            step=(int)Math.clamp(Math.round(side/Math.sqrt(NODES)/4)*4,S,S*3);
            ox=(int)Math.floor((minX-pad)/step)*step;oz=(int)Math.floor((minZ-pad)/step)*step;
            w=(int)Math.ceil((maxX+pad-ox)/step)+1;h=(int)Math.ceil((maxZ+pad-oz)/step)+1;
            int n=w*h;
            kind=new byte[n];ground=new float[n];cost=new float[n];front=new float[n];hinge=new float[n];
            flowX=new float[n];flowZ=new float[n];awayX=new float[n];awayZ=new float[n];
            Arrays.fill(cost,Float.POSITIVE_INFINITY);Arrays.fill(front,Float.NEGATIVE_INFINITY);Arrays.fill(hinge,Float.NaN);
            confineReach=Math.clamp(Math.sqrt(s.area())*.9,240,1400);
            double lpad=pad+confineReach+LATTICE;
            lox=(int)Math.floor((minX-lpad)/LATTICE)*LATTICE;loz=(int)Math.floor((minZ-lpad)/LATTICE)*LATTICE;
            lw=(int)Math.ceil((maxX+lpad-lox)/LATTICE)+1;lh=(int)Math.ceil((maxZ+lpad-loz)/LATTICE)+1;
            latticeKind=new byte[lw*lh];latticeConf=new float[lw*lh];Arrays.fill(latticeConf,Float.NaN);

            // ---- the freeboard: a well-fed shelf stands higher ----
            // Read BEFORE the growth, because the DRAFT it implies is what the growth has to price: ice that is aground
            // drags on the bed and ice that floats does not, and the rule cannot know which a block of water is until it
            // knows how deep the ice sitting on it would reach.
            double share=Noise.clamp(Math.log(s.supply()/2e5)/Math.log(2e8/2e5),0,1);
            // THE BASIN SETS THE THICKNESS. The supply says how thick a shelf this outlet COULD feed; the water says how
            // thick a shelf can float here, and the thinner of the two wins. A shelf thickens until it goes afloat and
            // then spreads and thins, so it can never be thicker than the basin it lies in -- and a rule that set the
            // freeboard from the supply alone asked coasts whose polar sea is ten metres deep to float twenty-seven
            // metres of ice, which is why every one of VERY_LARGE's twenty-five clusters laid out sitting on the bed.
            // Read at the deep quarter of the water within reach, not the median, because a shelf seeks its basin and
            // does not have to float over the shoals it passes.
            double board=Math.max(FRONT_LEAST,Math.min(FRONT_MIN+FRONT_SPAN*share,basinBoard()));
            double rise=GROUNDING_RISE*(.6+.4*share);
            double draft=DRAFT_RATIO*board;

            // ---- growth from the outlets, over the frozen sea, dearer the more open the water ----
            var queue=new PriorityQueue<double[]>(Comparator.comparingDouble(a->a[0]));
            boolean[] done=new boolean[n];
            var outletSet=new HashSet<Integer>();for(int c:s.outlets()) outletSet.add(c);
            for(int c:s.outlets()) {
                double[] p=model.grid.block(s.face(),model.grid.x(c),model.grid.z(c));
                // The ice enters at the COAST of an outlet cell, not over its whole square: seeding every sea node of the
                // cell printed the cell's square into the growth, and so into the freeboard read off it.
                int i0=(int)Math.floor((p[0]-cw/2-ox)/step),j0=(int)Math.floor((p[1]-cw/2-oz)/step);
                int i1=(int)Math.ceil((p[0]+cw/2-ox)/step),j1=(int)Math.ceil((p[1]+cw/2-oz)/step);
                for(int j=j0;j<=j1;j++) for(int i=i0;i<=i1;i++) {
                    if(i<1||j<1||i>=w-1||j>=h-1) continue;
                    if(!outletSet.contains(model.grid.cellAt(ox+i*step,oz+j*step))) continue;
                    if(sample(i,j)!=2) continue;
                    boolean coast=false;
                    for(int[] d:SIDES) if(sample(i+d[0],j+d[1])==1) coast=true;
                    if(!coast) continue;
                    int at=j*w+i;
                    if(cost[at]>0) {cost[at]=0;queue.add(new double[]{0,at});}
                }
            }
            double budget=s.area()/(double)(step*step);int accepted=0;double last=0;boolean edge=false;
            double cx=s.x(),cz=s.z();
            long warp=Noise.mix(s.seed()^0x6A2BL);
            while(!queue.isEmpty()) {
                double[] top=queue.poll();int at=(int)top[1];
                if(done[at]||top[0]>cost[at]) continue;
                if(accepted>=budget) break;
                done[at]=true;accepted++;last=top[0];
                int i=at%w,j=at/w;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    if(dx==0&&dz==0) continue;
                    int ni=i+dx,nj=j+dz;
                    if(ni<1||nj<1||ni>=w-1||nj>=h-1) continue;
                    int k=sample(ni,nj);
                    if(k==4) {edge=true;continue;}
                    if(k!=2) continue;
                    int to=nj*w+ni;
                    if(done[to]) continue;
                    double bx=ox+ni*step,bz=oz+nj*step;
                    if(Math.hypot(bx-cx,bz-cz)>reach) continue;
                    double conf=confinement(bx,bz);
                    if(conf<CONFINE_LEAST) continue;
                    double open=1-conf;
                    double noise=1+.32*field(warp,bx,bz,310)+.12*field(warp^1,bx,bz,97);
                    // THE DRAG. A shelf is a raft: where the sea under it is deeper than its own draft it floats and the
                    // ice spreads freely, and where the bed is shallower the ice is aground and every metre of advance is
                    // ground out against the bed. Without this the growth spent its whole budget along the shore, where
                    // the water is shallowest and the confinement dearest, and 79 to 99 per cent of every plain came out
                    // resting on the bed -- a white plain lying on the seabed and not a shelf at all.
                    double deep=sea-ground[to];
                    double aground=Noise.clamp((draft-deep)/draft,0,1);
                    double drag=1+GROUND_DRAG*aground*aground;
                    double next=top[0]+step*Math.hypot(dx,dz)*(1+UNCONFINED_COST*open*open)*drag*noise;
                    // Queued at the float it is stored as: a double key a hair over its own stored float read as stale on
                    // popping, and half the sea was skipped -- the first shelves came out as lace.
                    float nf=(float)next;
                    if(nf<cost[to]) {cost[to]=nf;queue.add(new double[]{nf,to});}
                }
            }
            for(int at=0;at<n;at++) if(!done[at]) cost[at]=Float.POSITIVE_INFINITY;
            frontCost=Math.max(last,1);area=accepted*(double)(step*step);
            // ---- the hinge: distance out from the land over the shelf, and the land's heading ----
            float[] out=new float[n];Arrays.fill(out,Float.POSITIVE_INFINITY);
            for(int at=0;at<n;at++) {
                if(!done[at]) continue;
                int i=at%w,j=at/w;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int ni=i+dx,nj=j+dz;
                    if(ni<0||nj<0||ni>=w||nj>=h) continue;
                    int to=nj*w+ni;
                    if(kind[to]==1) out[to]=0;
                }
            }
            chamfer(w,h,step,out,done,true);
            // ---- the apron: inland from the shelf's own coast, as far as grounded ice reaches ----
            float[] in=new float[n];Arrays.fill(in,Float.POSITIVE_INFINITY);
            float[] base=new float[n];Arrays.fill(base,Float.POSITIVE_INFINITY);
            var inland=new PriorityQueue<double[]>(Comparator.comparingDouble(a->a[0]));
            for(int at=0;at<n;at++) {
                if(kind[at]!=1||out[at]!=0) continue;
                in[at]=0;inland.add(new double[]{0,at});
                int i=at%w,j=at/w;float least=Float.POSITIVE_INFINITY;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int ni=i+dx,nj=j+dz;
                    if(ni<0||nj<0||ni>=w||nj>=h) continue;
                    if(done[nj*w+ni]) least=Math.min(least,cost[nj*w+ni]);
                }
                base[at]=least;
            }
            while(!inland.isEmpty()) {
                double[] top=inland.poll();int at=(int)top[1];
                if(top[0]>in[at]) continue;
                int i=at%w,j=at/w;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    if(dx==0&&dz==0) continue;
                    int ni=i+dx,nj=j+dz;
                    if(ni<1||nj<1||ni>=w-1||nj>=h-1) continue;
                    double next=top[0]+step*Math.hypot(dx,dz);
                    if(next>apronReach+step) continue;
                    if(sample(ni,nj)!=1) continue;
                    int to=nj*w+ni;
                    float nf=(float)next;
                    if(nf<in[to]) {in[to]=nf;base[to]=base[at];inland.add(new double[]{nf,to});}
                }
            }
            // ---- per node: cost carried onto the apron, hinge distance both sides of the coast ----
            for(int at=0;at<n;at++) {
                if(done[at]) hinge[at]=Float.isInfinite(out[at])?(float)(HINGE+RIDGE_BAND+999):out[at];
                else if(kind[at]==1&&Float.isFinite(in[at])) {hinge[at]=-in[at];cost[at]=base[at];}
            }
            // ---- the flow's heading and the land's ----
            for(int j=1;j<h-1;j++) for(int i=1;i<w-1;i++) {
                int at=j*w+i;
                if(!done[at]) continue;
                double gx=grad(cost,at,1,i,w),gz=grad(cost,at,w,j,h);
                double gl=Math.hypot(gx,gz);
                if(gl>1e-6) {flowX[at]=(float)(gx/gl);flowZ[at]=(float)(gz/gl);}
                double hx=grad(out,at,1,i,w),hz=grad(out,at,w,j,h);
                double hl=Math.hypot(hx,hz);
                if(hl>1e-6&&Float.isFinite(out[at])) {awayX[at]=(float)(hx/hl);awayZ[at]=(float)(hz/hl);}
            }
            // ---- the front: how far in from it each node stands, in blocks, along the cost's own slope ----
            float[] slope=new float[n];
            for(int j=1;j<h-1;j++) for(int i=1;i<w-1;i++) {
                int at=j*w+i;
                if(!done[at]) continue;
                double gx=grad(cost,at,1,i,w),gz=grad(cost,at,w,j,h);
                slope[at]=(float)Math.max(.6,Math.hypot(gx,gz)/step);
            }
            // The front distance is the cost still to spend over what a block of growth costs there, capped far inside.
            for(int at=0;at<n;at++) {
                if(done[at]) front[at]=(float)Math.min(4000,(frontCost-cost[at])/Math.max(.6,slope[at])+step*.5);
            }
            // Off the shelf the field is the distance OUT from it, negative, everywhere in the raster: left undefined, a read
            // leaned on the one defined node beside it and the front's noise stood single columns of ice up in the sea.
            float[] away=new float[n];Arrays.fill(away,Float.POSITIVE_INFINITY);
            for(int at=0;at<n;at++) if(done[at]) away[at]=0;
            chamfer(w,h,step,away,done,false);
            // A land node touching the shelf counts as a little inside it, so the sea column between the coast and the
            // plain is shelf; one further along a beach does not, or every beach past the front grew a strip of shelf.
            // (Carried further along the land, the value reached lagoons and river mouths a hundred blocks up the coast
            // and stood single columns of ice in them.) A column the front still leaves open among the ice is a seam,
            // which IceShelves.seam fills.
            for(int at=0;at<n;at++) {
                if(done[at]) continue;
                int i=at%w,j=at/w;boolean beside=false;float bestIn=Float.NEGATIVE_INFINITY;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int ni=i+dx,nj=j+dz;
                    if(ni<0||nj<0||ni>=w||nj>=h) continue;
                    if(done[nj*w+ni]) {beside=true;bestIn=Math.max(bestIn,front[nj*w+ni]);}
                }
                if(kind[at]==1&&beside) front[at]=(float)Math.max(step,Math.min(bestIn,step*4));
                else front[at]=(float)-Math.min(Float.isFinite(away[at])?away[at]:4000,4000)+step*.5f;
            }
            // ---- the front's length, for the census and the calving: nodes on the shelf with open frozen sea beside them ----
            var frontNodes=new ArrayList<Integer>();
            for(int at=0;at<n;at++) {
                if(!done[at]) continue;
                int i=at%w,j=at/w;boolean open=false;
                for(int[] d:SIDES) {
                    int ni=i+d[0],nj=j+d[1];
                    if(ni<0||nj<0||ni>=w||nj>=h) continue;
                    int to=nj*w+ni;
                    if(!done[to]&&(kind[to]==2||kind[to]==3)) open=true;
                }
                if(open) frontNodes.add(at);
            }
            frontLength=frontNodes.size()*(double)step;
            // ---- the tongues that feed it ----
            // Read off each nearby tidewater corridor's last cell, which is where its trace reached the water: no tongue
            // is laid out for this, so a shelf's first touch never pays for a glacier's.
            int feeding=0;
            for(var t:model.glaciers().near(ox,oz,ox+(w-1)*step,oz+(h-1)*step)) {
                if(!t.tidewater()||t.tributary()) continue;
                int end=t.chain()[t.chain().length-1];
                double[] p=model.grid.block(t.face(),model.grid.x(end),model.grid.z(end));
                int ti=(int)Math.floor((p[0]-ox)/step),tj=(int)Math.floor((p[1]-oz)/step);
                int r=(int)Math.ceil(cw/step);boolean reached=false;
                for(int dz=-r;dz<=r&&!reached;dz++) for(int dx=-r;dx<=r&&!reached;dx++) {
                    int ni=ti+dx,nj=tj+dz;
                    if(ni<0||nj<0||ni>=w||nj>=h) continue;
                    if(done[nj*w+ni]) reached=true;
                }
                if(reached) feeding++;
            }
            tongues=feeding;
            // ---- AFLOAT: a shelf is a RAFT, and one that laid out sitting on the bed is not one ----
            // Measured on what the growth actually took, not on what the coast offered: the share of the plain's own sea
            // nodes where the bed lies at least a draft under the waterline. A coast whose polar sea is a broad flat two
            // metres deep grows GROUNDED ice, which is a real thing -- an ice plain -- but it is not an ice shelf, it has
            // no calving front standing in water that could float a berg, and no tidal crack, because nothing there rises
            // and falls with the tide. Such a cluster takes no ground here, the same way one too small to hold a plain
            // does. This is the clause that stops the rule laying a white plain on the seabed and calling it a shelf.
            int afloatNodes=0,seaNodes=0;
            for(int at=0;at<n;at++) {
                if(!done[at]||kind[at]!=2) continue;
                seaNodes++;
                if(sea-ground[at]>=draft) afloatNodes++;
            }
            // On a small coast the deep quarter of the basin can be entirely outside the ice's footprint.
            // Keep the supply and drag that grew the footprint, but let the ice thin over the water it
            // actually reached. Reserve room for the thicker hinge before choosing the front height.
            int needed=(int)Math.ceil(seaNodes*AFLOAT_LEAST);
            double hingeHeight=board+rise;
            if(config.side()<=PlanetConfig.Size.SMALL.side&&!edge&&area>=LEAST_AREA&&!frontNodes.isEmpty()
                    &&afloatNodes<needed&&board>FRONT_LEAST) {
                float[] depths=new float[seaNodes];
                int k=0;
                for(int at=0;at<n;at++) if(done[at]&&kind[at]==2) depths[k++]=sea-ground[at];
                Arrays.sort(depths);
                // The shallowest of the required deep nodes limits the whole raft. Leave a block
                // for the plain's undulation where possible, without lowering the cliff floor.
                double supported=depths[seaNodes-needed]/DRAFT_RATIO;
                if(supported>=FRONT_LEAST) {
                    hingeHeight=Math.max(FRONT_LEAST,Math.floor(supported)-1);
                    board=Math.max(FRONT_LEAST,hingeHeight-rise);
                    draft=DRAFT_RATIO*board;
                    afloatNodes=0;
                    for(float depth:depths) if(depth>=draft) afloatNodes++;
                }
            }
            frontBoard=board;
            hingeBoard=hingeHeight;
            afloat=seaNodes==0?0:afloatNodes/(double)seaNodes;
            String why=null;
            if(edge) why="it meets the edge of its face or of the planet";
            else if(area<LEAST_AREA) why="it laid out as a fringe too small to hold a plain";
            else if(frontNodes.isEmpty()) why="it has no front on open water";
            else if(afloat<AFLOAT_LEAST) why=String.format(Locale.ROOT,
                    "it laid out sitting on the bed -- %.0f%% of it afloat against the %.0f%% a raft needs, over a polar sea this coast keeps too shallow to float %.0f m of ice",
                    100*afloat,100*AFLOAT_LEAST,draft);
            valid=why==null;refusal=why;
            // ---- the lakes and the bergs ----
            var lakeList=new ArrayList<Lake>();var bergList=new ArrayList<Berg>();int[] fate=new int[2];
            if(valid) {
                lakes(lakeList);
                bergs(frontNodes,bergList,fate);
            }
            lakes=List.copyOf(lakeList);bergs=List.copyOf(bergList);
            driftedAway=fate[0];melted=fate[1];
            for(var l:lakes) bin(lakeBins,l.minX(),l.minZ(),l.maxX(),l.maxZ(),l);
            for(var b:bergs) bin(bergBins,b.minX(),b.minZ(),b.maxX(),b.maxZ(),b);
            if(valid&&owner.boundedFront) boundFront(done);
            summary=String.format(Locale.ROOT,"%.2f km2 of plain, %.0f m of front standing %.0f m over the sea, %.0f m at the hinge; "
                            +"%d lakes, %d grounded bergs (%d drifted away, %d melted), fed by %d glacier tongues%s",
                    area/1e6,frontLength,frontBoard,hingeBoard,lakes.size(),bergs.size(),driftedAway,melted,tongues,
                    valid?"":"; laid out as none: "+refusal);
        }
        // A coastal seed starts at zero cost. Even when growth stops one node out,
        // its unused budget can saturate the interior distance at 4000 blocks.
        // Interpolation against -step/2 then snaps the cliff to the outer grid
        // line. Bound only these seeds by the neighbouring open sea. Keep the
        // original field across narrow straits and under the existing lake banks.
        private void boundFront(boolean[] done) {
            for(int j=2;j<h-2;j++) for(int i=2;i<w-2;i++) {
                int at=j*w+i;
                if(!done[at]||cost[at]!=0||front[at]!=4000) continue;
                // A sampled sea node can be on a shoal with less than one
                // block of water. Exposing such a cell can enlarge closed
                // pockets in the apron or open a one-block slot. Require a
                // real outer face and full water clearance at its corners.
                boolean face=false,strait=false;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int d=dz*w+dx,other=at+d;
                    if(done[other]||kind[other]!=2) continue;
                    if(dx==0||dz==0) face=true;
                    if(done[other+d]||ground[other]>sea-1) strait=true;
                }
                if(strait||!face) continue;
                int x=ox+i*step,z=oz+j*step;
                boolean bank=false;
                for(var l:lakes) if(x>=l.minX()-step&&x<=l.maxX()+step&&z>=l.minZ()-step&&z<=l.maxZ()+step) {
                    bank=true;break;
                }
                if(!bank) front[at]=step*.5f;
            }
        }

        private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
        private static <T> void bin(Map<Long,List<T>> bins,int minX,int minZ,int maxX,int maxZ,T item) {
            for(int bz=Math.floorDiv(minZ,32);bz<=Math.floorDiv(maxZ,32);bz++)
                for(int bx=Math.floorDiv(minX,32);bx<=Math.floorDiv(maxX,32);bx++)
                    bins.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(item);
        }
        private static double grad(float[] f,int at,int stride,int index,int size) {
            float a=f[at-stride],b=f[at+stride],c=f[at];
            boolean fa=Float.isFinite(a),fb=Float.isFinite(b);
            if(fa&&fb) return (b-a)*.5;
            if(fb&&Float.isFinite(c)) return b-c;
            if(fa&&Float.isFinite(c)) return c-a;
            return 0;
        }
        /** Chamfer distances from the zero seeds. Each relaxed edge adds one of just two
         *  constants to a nondecreasing sequence of settled distances. Rounding to float is
         *  monotone, so each kind of edge produces a sorted FIFO. Merge their heads for the
         *  same minimum-first walk. Only distances survive, so equal keys need no parent tie.
         *  The separate growth and inland passes have different costs and keep their heaps. */
        static void chamfer(int w,int h,int step,float[] d,boolean[] shelf,boolean intoShelf) {
            var straight=new Frontier();
            var diagonal=new Frontier();
            double across=step*Math.hypot(1,1);
            int seed=0;
            while(true) {
                int at;
                if(seed<d.length) {
                    // Settle the zero-distance sources without enqueuing the whole shelf.
                    at=seed++;
                    if(d[at]!=0) continue;
                } else {
                    if(straight.empty()&&diagonal.empty()) return;
                    long item=diagonal.empty()||(!straight.empty()&&straight.head()<=diagonal.head())
                            ?straight.remove():diagonal.remove();
                    at=(int)item;
                    if(Float.intBitsToFloat((int)(item>>>32))>d[at]) continue;
                }
                int i=at%w,j=at/w;
                double distance=d[at];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    if(dx==0&&dz==0) continue;
                    int ni=i+dx,nj=j+dz;
                    if(ni<0||nj<0||ni>=w||nj>=h) continue;
                    int to=nj*w+ni;
                    if(shelf[to]!=intoShelf||d[to]<=distance) continue;
                    boolean axis=dx==0||dz==0;
                    float nf=(float)(distance+(axis?step:across));
                    if(nf<d[to]) {
                        d[to]=nf;
                        (axis?straight:diagonal).add(nf,to);
                    }
                }
            }
        }

        /** Local to one distance field. Nonnegative finite floats sort by their raw bits.
         *  Keep the original queued cost as a node can improve before it is popped. */
        private static final class Frontier {
            private long[] items=new long[128];
            private int first,size;

            boolean empty() {return size==0;}
            long head() {return items[first];}
            long remove() {
                long item=items[first];
                first=(first+1)&(items.length-1);
                size--;
                return item;
            }
            void add(float distance,int at) {
                if(size==items.length) {
                    long[] grown=new long[2*size];
                    System.arraycopy(items,first,grown,0,size-first);
                    System.arraycopy(items,0,grown,size-first,first);
                    items=grown;first=0;
                }
                items[(first+size)&(items.length-1)]=((long)Float.floatToRawIntBits(distance)<<32)|at;
                size++;
            }
        }
        /** A node's kind, sampling the model on first asking. */
        private int sample(int i,int j) {
            int at=j*w+i;
            if(kind[at]!=0) return kind[at];
            double x=ox+i*step,z=oz+j*step;
            byte k;
            if(!onPlanet(x,z)) k=4;
            else {
                var c=model.column((int)Math.floor(x),(int)Math.floor(z));
                ground[at]=(float)c.height();
                // The freezing line wanders a few hundred metres either side of the climate's own: on this planet that
                // line runs along the latitudes, and a shelf stopped on it exactly ended in a ruled edge kilometres long.
                // Where a shelf reaches a little way past it the ice is simply outrunning the sea that would melt it.
                double t=c.temperature()+.07*field(shelf.seed()^0x7E1L,x,z,430)+.03*field(shelf.seed()^0x7E2L,x,z,140);
                k=c.height()>sea?(byte)1:t<=SEA_COLD?(byte)2:(byte)3;
            }
            kind[at]=k;
            return k;
        }
        private boolean onPlanet(double x,double z) {
            var config=model.config;
            return switch(config.topology()) {
                case BOUNDED->Math.abs(x)<config.side()/2.0-step&&Math.abs(z)<config.side()/2.0-step;
                case WRAPPED->true;
                case CUBE->model.grid.facePoint(x,z).face()==shelf.face();
            };
        }
        /** How much of the horizon round a point of water is land within reach, 0..1: the lattice's own rays, remembered. */
        private double confinement(double x,double z) {
            double gx=(x-lox)/LATTICE,gz=(z-loz)/LATTICE;
            int i=(int)Math.floor(gx),j=(int)Math.floor(gz);double fx=gx-i,fz=gz-j;
            return Noise.lerp(Noise.lerp(conf(i,j),conf(i+1,j),fx),Noise.lerp(conf(i,j+1),conf(i+1,j+1),fx),fz);
        }
        /** The lattice node's confinement, averaged with its eight neighbours': one node's rays flip a hit or two against
         *  the next node's at the edge of their reach, and a threshold read off that flicker cut the first shelves into lace. */
        private double conf(int i,int j) {
            if(i<0||j<0||i>=lw||j>=lh) return 0;
            int at=j*lw+i;
            if(!Float.isNaN(latticeConf[at])) return latticeConf[at];
            double sum=0,weight=0;
            for(int dj=-1;dj<=1;dj++) for(int di=-1;di<=1;di++) {
                double wt=di==0&&dj==0?4:di==0||dj==0?2:1;
                sum+=wt*rawConf(i+di,j+dj);weight+=wt;
            }
            float c=(float)(sum/weight);
            latticeConf[at]=c;
            return c;
        }
        private final Map<Integer,Float> raw=new HashMap<>();
        /** How much of the horizon is land, each ray counting fully where it meets land within half the reach and fading to
         *  nothing at the reach, so the answer moves continuously as a point moves. */
        private double rawConf(int i,int j) {
            if(i<0||j<0||i>=lw||j>=lh) return 0;
            Float held=raw.get(j*lw+i);
            if(held!=null) return held;
            double hits=0;int steps=(int)Math.ceil(confineReach/LATTICE);
            for(int r=0;r<RAYS;r++) {
                double a=(r+.5)*2*Math.PI/RAYS,dx=Math.cos(a),dz=Math.sin(a);
                for(int k=1;k<=steps;k++) {
                    int li=(int)Math.round(i+dx*k),lj=(int)Math.round(j+dz*k);
                    if(li<0||lj<0||li>=lw||lj>=lh) break;
                    if(latticeLand(li,lj)) {
                        double d=k*LATTICE/confineReach;
                        hits+=1-Noise.smooth(Noise.clamp((d-.5)/.5,0,1));
                        break;
                    }
                }
            }
            float c=(float)(hits/RAYS);
            raw.put(j*lw+i,c);
            return c;
        }
        private boolean latticeLand(int i,int j) {
            int at=j*lw+i;
            if(latticeKind[at]==0) {
                double x=lox+i*LATTICE,z=loz+j*LATTICE;
                latticeKind[at]=!onPlanet(x,z)?(byte)3:model.column((int)Math.floor(x),(int)Math.floor(z)).height()>sea?(byte)1:(byte)2;
            }
            return latticeKind[at]==1;
        }

        // ---- the raster read at a block ----
        private static final double OFF=Double.NaN;
        /** Bilinear read of a node field at a block, or NaN where any of the four nodes has no value. */
        private double read(float[] f,double x,double z) {
            double gx=(x-ox)/step,gz=(z-oz)/step;
            int i=(int)Math.floor(gx),j=(int)Math.floor(gz);
            if(i<0||j<0||i>=w-1||j>=h-1) return OFF;
            double fx=gx-i,fz=gz-j;
            float a=f[j*w+i],b=f[j*w+i+1],c=f[(j+1)*w+i],d=f[(j+1)*w+i+1];
            if(!Float.isFinite(a)||!Float.isFinite(b)||!Float.isFinite(c)||!Float.isFinite(d)) {
                // A read straddling the edge of a field takes the finite nodes only, weighted as they fall.
                double sum=0,wt=0;
                if(Float.isFinite(a)) {double q=(1-fx)*(1-fz);sum+=a*q;wt+=q;}
                if(Float.isFinite(b)) {double q=fx*(1-fz);sum+=b*q;wt+=q;}
                if(Float.isFinite(c)) {double q=(1-fx)*fz;sum+=c*q;wt+=q;}
                if(Float.isFinite(d)) {double q=fx*fz;sum+=d*q;wt+=q;}
                return wt<.2?OFF:sum/wt;
            }
            return Noise.lerp(Noise.lerp(a,b,fx),Noise.lerp(c,d,fx),fz);
        }

        /** The front distance as the raster holds it, before the front's raggedness: a cheap "near the edge" test. */
        public double frontRaw(double x,double z) {
            double f=read(front,x,z);
            return Double.isNaN(f)?Double.NEGATIVE_INFINITY:f;
        }
        /** How far in from the calving front a block stands, in blocks, with the front's own raggedness: the long
         *  swing of a front that calves unevenly, and the bays a berg has lately broken out of it. */
        public double frontAt(double x,double z) {
            double f=read(front,x,z);
            if(Double.isNaN(f)) return Double.NEGATIVE_INFINITY;
            long seed=shelf.seed();
            // Every term changes slower than the distance it is added to -- under a block a block, summed -- so the
            // front can only move, never break into a pond inside the ice or a pillar of it out in the sea: the first
            // draft's sharper bites punched walled pools into the plain behind the cliff.
            f+=10*field(seed^0xF1L,x,z,110)+3*field(seed^0xF2L,x,z,29)+.9*field(seed^0xF3L,x,z,7.5);
            // Calving bays: a bite out of the front where a berg broke away, deepest at the front and gone forty-five
            // blocks in, so a bay always opens onto the sea it calved into.
            double bite=field(seed^0xF4L,x,z,110);
            if(bite>.2&&f<45) f-=18*Noise.smooth((bite-.2)/.8)*(1-Math.max(0,f)/45);
            return f;
        }
        /** The plain's surface at a block before ridges and lakes: the freeboard that rises from the front to the hinge,
         *  and the long undulation the flow leaves on it. */
        public double plain(double x,double z) {
            double c=read(cost,x,z);
            double u=Double.isNaN(c)?1:Noise.clamp(c/frontCost,0,1);
            double board=frontBoard+(hingeBoard-frontBoard)*Math.pow(1-u,.8);
            long seed=shelf.seed();
            return sea+board+1.1*field(seed^0x51L,x,z,97)+.45*field(seed^0x52L,x,z,31);
        }
        /** Whether a block is the shelf over the sea: a sea column inside the front. */
        public boolean shelfSea(int x,int z) {
            var c=model.column(x,z);
            if(c.height()>sea) return false;
            return frontAt(x+.5,z+.5)>0;
        }

        /** The shelf's answer at a column, or null where this shelf takes no ground here. */
        public At at(int blockX,int blockZ) {
            if(!valid) return null;
            double x=blockX+.5,z=blockZ+.5;
            var berg=berg(x,z);
            var c=model.column(blockX,blockZ);
            double groundY=c.height();
            if(berg!=null&&c.height()<=sea) {
                double[] local=local(berg,x,z);
                double top=berg.top()+berg.tiltA()*local[0]+berg.tiltB()*local[1]+.5*field(berg.seed()^0x7AL,x,z,21);
                return new At(shelf,Part.BERG,top,sea-berg.draft(),groundY,0,Double.NaN,false,null,Integer.MIN_VALUE,0,false,0,berg);
            }
            double f=c.height()<=sea?frontAt(x,z):Double.NaN;
            // A one-block notch in the front -- a column the front's raggedness puts just outside with the ice on three
            // or four sides of it -- is closed: left open it was a well of sea walled by twenty blocks of cliff.
            //
            // On ALL FOUR sides it is closed whatever the front's arithmetic says. The three-sided case is a real notch
            // bitten into the front and a deep one is allowed to stay open, but a column with ice on every side is not a
            // bay, it is a hole, and the rule's own census counts it as a PIT against a standard of nought. The old gate
            // let one through on MEDIUM at 23352,-2029, where the front's distance is read as cost over the local cost
            // slope and the slope there is steep enough to put the reading past the six blocks the gate allowed.
            if(c.height()<=sea&&!(f>0)) {
                if(walled(blockX,blockZ)>=3&&f>-6||enclosed(blockX,blockZ,f)) f=.5;
            }
            if(c.height()<=sea&&!(f>0)) {
                // A sea column behind the coast -- a river's drowned last reach, a hollow under the waterline -- is the
                // apron's where the apron reaches it: left out, each was a one-block well of water in the ice. Open sea off
                // the front is not: there the hinge read leans on the shelf's own nodes and is never negative.
                double in=read(hinge,x,z);
                if(!(in<0)) return null;
            } else if(c.height()<=sea&&puddle(blockX,blockZ)) {
                // A pool in the coast's own ground -- a hollow under the waterline with land on all four sides -- is not
                // the sea the shelf floats on. It is iced as the apron round it is, and left the pool it was where the
                // ground round it stands too high for any: a column of shelf in it stood up out of the rock like a post.
                boolean iced=false;
                for(int[] d:SIDES) if(apron(blockX+d[0],blockZ+d[1],model.column(blockX+d[0],blockZ+d[1]))!=null) iced=true;
                if(!iced) return null;
            } else if(c.height()<=sea) {
                double hingeHere=read(hinge,x,z);
                if(Double.isNaN(hingeHere)) hingeHere=HINGE+RIDGE_BAND+999;
                double surface=plain(x,z);
                double ridge=ridge(x,z,hingeHere);
                // The water this column has to spare over its own draft: the grounding line is where it runs out.
                double slack=(sea-c.height())-DRAFT_RATIO*(surface-sea);
                boolean crack=crack(blockX,blockZ,slack);
                Lake lake=null;int level=Integer.MIN_VALUE,depth=0;boolean melt=false;
                if(!crack) {
                    for(var l:lakesNear(blockX,blockZ)) {
                        double r=lakeRadius(l,x,z);
                        if(r<1) {
                            lake=l;level=l.level();
                            depth=Math.max(1,(int)Math.round(l.depth()*(1-r*r)+.35*field(l.seed(),x,z,5)));
                            surface=Math.min(surface,level+.5);
                            break;
                        }
                        if(r<BANK) {
                            // The bank: bare blue ice shelving down to the water, where the summer's melt reached and
                            // took the snow. Never lower than a block over the water, which is what holds it.
                            melt=true;
                            double rise=Noise.smooth(Noise.clamp((r-1)/(BANK-1),0,1));
                            surface=Math.min(surface,l.level()+1+(surface-l.level()-1)*rise);
                        }
                    }
                }
                double keel=sea-DRAFT_RATIO*(surface-sea);
                return new At(shelf,Part.SHELF,surface+(lake==null?ridge:0),keel,groundY,f,hingeHere,crack,lake,level,depth,melt,
                        lake==null?ridge:0,null);
            }
            // The apron: the grounded ice carrying the plain up onto the coast, thinning inland to nothing. Over the model's
            // own water too -- a river's last reach, a coastal lake, a marsh -- because the ice sheet does not stop for them,
            // and because ice laid in water never opens a face to air: the banks were already solid at the water's level.
            // Held off them, the first draft left every river mouth a one-block trench with the shelf standing twenty
            // blocks over it either side, and the rule's own count found those as single columns of ice in open water.
            return apron(blockX,blockZ,c);
        }
        /** Whether three or four of a column's sides are shelf over the sea. */
        /** How many of a sea column's four sides are ICE OF THIS SHELF -- its plain over the sea, a berg of its own, or
         *  the apron carrying it up the coast. Any of the three is twenty blocks of cliff walling the column in, so all
         *  three count: reading only the plain left a column ringed by three of plain and one of apron open, and the
         *  census, which asks whether the shelf answers at all round it, called that a pit. None of the three calls
         *  {@link #at}, which is what asks this, so there is no way round. */
        private int walled(int x,int z) {
            int inside=0;
            for(int[] d:SIDES) if(owner.ice(x+d[0],z+d[1])) inside++;
            return inside;
        }
        /** How far a hole in the ice may be walked before it is taken for a bay: a hole no wider than this across is
         *  filled, anything that reaches out of the window is open sea and is left alone. */
        private static final int HOLE_REACH=6;
        /** ENCLOSED: whether the water at a column cannot be walked out of. Every hole the front's arithmetic leaves is a
         *  pocket of open sea walled by twenty blocks of cliff, which the census counts as a PIT against a standard of
         *  nought, and the difference between a pocket and a bay is not a shape -- it is whether you can swim out.
         *
         *  So it is asked as a walk and not as a shape. From this column, step over water the shelf has not taken, with
         *  ice of any kind -- plain, berg or apron -- and the land itself as walls; if the walk gets {@link #HOLE_REACH}
         *  blocks away it has reached the sea and the water stays. Counting walls could not do this: the hole at MEDIUM
         *  -24616,-208 was ringed by four iced columns, two of which were themselves holes the notch fill had closed, and
         *  closing it by hand only moved the arithmetic's next hole two columns over. A walk has no such cases.
         *
         *  Paid for only by water within sight of a front, since open ocean reads far below the gate. */
        private boolean enclosed(int x,int z,double f) {
            if(!(f>-24)) return false;
            int side=2*HOLE_REACH+1;
            var seen=new boolean[side*side];
            var stack=new ArrayDeque<int[]>();
            stack.push(new int[]{0,0});seen[HOLE_REACH*side+HOLE_REACH]=true;
            while(!stack.isEmpty()) {
                int[] c=stack.pop();
                if(Math.abs(c[0])>=HOLE_REACH||Math.abs(c[1])>=HOLE_REACH) return false;
                for(int[] d:SIDES) {
                    int dx=c[0]+d[0],dz=c[1]+d[1];
                    int k=(dz+HOLE_REACH)*side+(dx+HOLE_REACH);
                    if(Math.abs(dx)>HOLE_REACH||Math.abs(dz)>HOLE_REACH||seen[k]) continue;
                    seen[k]=true;
                    int nx=x+dx,nz=z+dz;
                    // A wall: the land, or ice of any shelf. Everything else is water the walk may cross.
                    if(model.column(nx,nz).height()>sea||owner.ice(nx,nz)) continue;
                    stack.push(new int[]{dx,dz});
                }
            }
            return true;
        }
        /** Whether THIS layout puts ice of any kind over a column: plain, berg or apron. Answers without {@link #at},
         *  which is what asks it, so it can be asked of a neighbour without turning round on itself. */
        public boolean ice(int blockX,int blockZ) {
            if(!valid) return false;
            var c=model.column(blockX,blockZ);
            if(c.height()<=sea&&(frontAt(blockX+.5,blockZ+.5)>0||berg(blockX+.5,blockZ+.5)!=null)) return true;
            return apron(blockX,blockZ,c)!=null;
        }
        /** Whether a sea column has land on all four sides. */
        private boolean puddle(int x,int z) {
            for(int[] d:SIDES) if(model.column(x+d[0],z+d[1]).height()<=sea) return false;
            return true;
        }
        /** The apron's answer at a column, or null. Beside the shelf the hinge read leans on its sea nodes and comes out
         *  positive: that is the coast itself, e = 0. */
        private At apron(int blockX,int blockZ,PlanetModel.Sample c) {
            double x=blockX+.5,z=blockZ+.5,groundY=c.height();
            double in=read(hinge,x,z);
            if(Double.isNaN(in)) return null;
            double e=Math.max(0,-in);
            double apronReach=APRON_FACTOR*hingeBoard;
            if(e>=apronReach) return null;
            double hingeSurface=plain(x,z);
            double surface=Math.min(hingeSurface+e*APRON_RISE,groundY+(hingeBoard+4)*Math.pow(1-e/apronReach,.8));
            if(surface<groundY+1.2) return null;
            return new At(shelf,Part.APRON,surface,groundY,groundY,Double.POSITIVE_INFINITY,-e,false,null,Integer.MIN_VALUE,0,false,0,null);
        }

        /** The freeboard the WATER allows: the deep quarter of the frozen sea within reach of the outlets, divided by the
         *  draft each block of freeboard costs. Sampled on the raster, which the growth is about to walk anyway. */
        private double basinBoard() {
            double reach=reach(shelf.area()),cx=shelf.x(),cz=shelf.z();
            var depths=new ArrayList<Double>();
            for(int j=1;j<h-1;j++) for(int i=1;i<w-1;i++) {
                double bx=ox+i*step,bz=oz+j*step;
                if(Math.hypot(bx-cx,bz-cz)>reach) continue;
                if(sample(i,j)!=2) continue;
                depths.add((double)(sea-ground[j*w+i]));
            }
            if(depths.isEmpty()) return FRONT_LEAST;
            Collections.sort(depths);
            return depths.get(depths.size()*3/4)/DRAFT_RATIO;
        }
        /** THE SLACK at a column: the water it has to spare over its own draft, in blocks. Negative where the ice rests
         *  on the bed, zero at the grounding line, positive where it floats. Everything that has to know whether a piece
         *  of shelf is aground, hinged or properly afloat reads this one number. */
        public double slack(int bx,int bz) {
            var c=model.column(bx,bz);
            if(c.height()>sea) return Double.NaN;
            return (sea-c.height())-DRAFT_RATIO*(plain(bx+.5,bz+.5)-sea);
        }
        /** A tidal crack at a column: in the HINGE ZONE -- ice only just afloat, within {@link #HINGE_SLACK} blocks of
         *  water of its own grounding line -- broken into runs, and only through ice that is floating over the sea on
         *  every side, so its water is the sea's own, at the sea's own level, walled by ice.
         *
         *  {@code slack} is the water the column has to spare over its own draft: negative where the ice rests on the bed,
         *  zero at the grounding line, positive where it floats. The band is the physics and not a drawn range: the cracks
         *  lie along the grounding line because that is the one line in a shelf that the tide can work, and they run as far
         *  out from it as the bed's own slope carries the ice through its first few blocks of freeboard. */
        private boolean crack(int bx,int bz,double slack) {
            if(!(slack>=0&&slack<=HINGE_SLACK)) return false;
            double x=bx+.5,z=bz+.5;long seed=shelf.seed();
            double phase=slack/(CRACK_SPACING*HINGE_SLACK/HINGE)+.75*field(seed^0xC1L,x,z,37)+.22*field(seed^0xC2L,x,z,11);
            double f=phase-Math.floor(phase);
            double width=CRACK_WIDTH/CRACK_SPACING*(.75+.5*(.5+.5*field(seed^0xC3L,x,z,19)));
            if(f>=width) return false;
            // Broken into runs: a crack opens where the flexing concentrates and closes again between.
            if(field(seed^0xC4L,x,z,33)<-.28) return false;
            var c=model.column(bx,bz);
            if(c.height()>sea-2) return false;
            if(model.glaciers().at(bx,bz)!=null) return false;
            for(int[] d:SIDES) if(!shelfSea(bx+d[0],bz+d[1])||model.column(bx+d[0],bz+d[1]).height()>sea-1) return false;
            return true;
        }
        /** The pressure ridges: in the band past the hinge, parallel to the coast, strongest where the flow is driven
         *  against it and still there, lower, where the tide alone works the ice against the land. */
        private double ridge(double x,double z,double hingeHere) {
            double from=HINGE*.8,to=HINGE+RIDGE_BAND;
            if(hingeHere<from||hingeHere>to) return 0;
            long seed=shelf.seed();
            double fx=read(flowX,x,z),fz=read(flowZ,x,z),ax=read(awayX,x,z),az=read(awayZ,x,z);
            double push=Double.isNaN(fx)||Double.isNaN(ax)?0:-(fx*ax+fz*az);
            double squeeze=.35+.65*Noise.smooth(Noise.clamp((push+.1)/.7,0,1));
            double envelope=Math.sin(Math.PI*(hingeHere-from)/(to-from));
            double phase=(hingeHere-from)/RIDGE_SPACING+.9*field(seed^0xD1L,x,z,43)+.3*field(seed^0xD2L,x,z,13);
            double f=phase-Math.floor(phase);
            double profile=Math.max(0,1-Math.abs(f-.5)/.33);
            profile*=profile;
            double gate=Noise.smooth(Noise.clamp((field(seed^0xD3L,x,z,27)+.35)/.6,0,1));
            double height=RIDGE_HEIGHT*squeeze*envelope*profile*gate*(.7+.45*(.5+.5*field(seed^0xD4L,x,z,9)));
            return height<.6?0:height;
        }

        // ---- the lakes ----
        /** Lakes lie in the plain's own hollows, clear of the front, the hinge and its ridges, and more of them toward
         *  the land, where the katabatic wind warms the surface and the rock beside it darkens the snow. Each is set a
         *  block under the lowest ice round it, which is what holds it. */
        private void lakes(List<Lake> out) {
            long seed=shelf.seed()^0x1A4EL;
            int x0=ox,z0=oz,x1=ox+(w-1)*step,z1=oz+(h-1)*step;
            int nx=(int)Math.ceil((x1-x0)/LAKE_SPACING),nz=(int)Math.ceil((z1-z0)/LAKE_SPACING);
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                long ls=Noise.mix(seed^((long)i*0x9E3779B97F4A7C15L)^((long)j*0xC2B2AE3D27D4EB4FL));
                double x=x0+(i+.15+.7*Noise.unit(ls^1))*LAKE_SPACING,z=z0+(j+.15+.7*Noise.unit(ls^2))*LAKE_SPACING;
                double f=frontAt(x,z);
                if(!(f>LAKE_FRONT)) continue;
                double hg=read(hinge,x,z);
                if(Double.isNaN(hg)||hg<LAKE_HINGE+14) continue;
                var col=model.column((int)Math.floor(x),(int)Math.floor(z));
                if(col.height()>sea-1) continue;
                // And clear of the hinge ZONE: a lake over ice that is only just afloat drains through the first tidal
                // crack the tide opens under it. Past the crack band the ice moves as one body and holds its water.
                if(!(slack((int)Math.floor(x),(int)Math.floor(z))>HINGE_SLACK+2)) continue;
                // A hollow: the undulation's low ground, where the melt gathers.
                double hollow=-field(shelf.seed()^0x51L,x,z,97);
                double c=read(cost,x,z);double u=Double.isNaN(c)?1:Noise.clamp(c/frontCost,0,1);
                double keep=LAKE_SHARE*(.55+.9*(1-u))*Noise.smooth(Noise.clamp((hollow+.15)/.6,0,1));
                if(Noise.unit(ls^3)>keep) continue;
                double fx=read(flowX,x,z),fz=read(flowZ,x,z);
                if(Double.isNaN(fx)||Math.hypot(fx,fz)<.5) {double a=Noise.unit(ls^4)*Math.PI;fx=Math.cos(a);fz=Math.sin(a);}
                double turn=(Noise.unit(ls^5)-.5)*.6,ct=Math.cos(turn),st=Math.sin(turn);
                double dx=fx*ct-fz*st,dz=fx*st+fz*ct,dl=Math.hypot(dx,dz);dx/=dl;dz/=dl;
                double along=LAKE_MIN+LAKE_SPAN*Math.pow(Noise.unit(ls^6),1.6);
                double across=along*(.38+.4*Noise.unit(ls^7));
                int depth=1+(int)Math.floor(2.7*Noise.unit(ls^8)*Math.min(1,along/16));
                int minX=(int)Math.floor(x-along*BANK*1.5)-3,maxX=(int)Math.ceil(x+along*BANK*1.5)+3;
                int minZ=(int)Math.floor(z-along*BANK*1.5)-3,maxZ=(int)Math.ceil(z+along*BANK*1.5)+3;
                // Every column of its box and a margin must be plain shelf over the sea, clear of the front and the hinge.
                double lowest=Double.MAX_VALUE;boolean clear=true;
                // A quick pass on every second column first, then every column: a lake refused early costs little.
                for(int bz=minZ;bz<=maxZ&&clear;bz+=2) for(int bx=minX;bx<=maxX&&clear;bx+=2) {
                    double bf=frontAt(bx+.5,bz+.5);
                    if(!(bf>12)) {clear=false;break;}
                    double bh=read(hinge,bx+.5,bz+.5);
                    if(Double.isNaN(bh)||bh<LAKE_HINGE) {clear=false;break;}
                    if(model.column(bx,bz).height()>sea) {clear=false;break;}
                    if(!(slack(bx,bz)>HINGE_SLACK)) {clear=false;break;}
                    lowest=Math.min(lowest,Math.floor(plain(bx+.5,bz+.5)));
                }
                if(!clear) continue;
                for(int bz=minZ;bz<=maxZ&&clear;bz++) for(int bx=minX;bx<=maxX&&clear;bx++) {
                    if(!(frontAt(bx+.5,bz+.5)>12)) {clear=false;break;}
                    double bh=read(hinge,bx+.5,bz+.5);
                    if(Double.isNaN(bh)||bh<LAKE_HINGE||model.column(bx,bz).height()>sea) {clear=false;break;}
                    if(!(slack(bx,bz)>HINGE_SLACK)) {clear=false;break;}
                    lowest=Math.min(lowest,Math.floor(plain(bx+.5,bz+.5)));
                }
                if(!clear) continue;
                boolean apart=true;
                for(var o:out) if(Math.hypot(o.x()-x,o.z()-z)<(o.along()+along)*BANK*1.6+8) apart=false;
                if(!apart) continue;
                out.add(new Lake(x,z,along,across,dx,dz,depth,(int)lowest-1,ls,minX,minZ,maxX,maxZ));
            }
        }
        private List<Lake> lakesNear(int x,int z) {
            var l=lakeBins.get(key(Math.floorDiv(x,32),Math.floorDiv(z,32)));
            return l==null?List.of():l;
        }
        /** Where a block stands in a lake's outline: under 1 is inside, the outline itself irregular. */
        public static double lakeRadius(Lake l,double x,double z) {
            double dx=x-l.x(),dz=z-l.z();
            double a=dx*l.dirX()+dz*l.dirZ(),b=-dx*l.dirZ()+dz*l.dirX();
            double r=Math.sqrt(a*a/(l.along()*l.along())+b*b/(l.across()*l.across()));
            return r*(1+.22*field(l.seed()^0x3AL,x,z,Math.max(6,l.across()*.9))+.08*field(l.seed()^0x3BL,x,z,4));
        }

        // ---- the bergs ----
        /** Calves bergs off the front and follows each on the model's own current until the sea under it is shallower
         *  than its keel, where it grounds; a berg the current carries into warm water melts, and one it carries past
         *  the drift this model follows has gone out of this shelf's world. */
        private void bergs(List<Integer> frontNodes,List<Berg> out,int[] fate) {
            long seed=shelf.seed()^0xBE86L;
            int want=Math.clamp((int)Math.round(frontLength/420),1,5);
            // A tabular berg breaks off a FLOATING front: where the ice is aground the front crumbles instead, and what
            // is calved there could not have floated away from it in the first place.
            var sorted=new ArrayList<Integer>();
            for(int at:frontNodes) if(sea-ground[at]>DRAFT_RATIO*frontBoard+2) sorted.add(at);
            if(sorted.isEmpty()) return;
            Collections.sort(sorted);
            want=Math.min(want,Math.max(1,sorted.size()/6));
            for(int k=0;k<want;k++) {
                long bs=Noise.mix(seed^((long)(k+1)*0x9E3779B97F4A7C15L));
                int at=sorted.get((int)Math.floor((k+Noise.unit(bs^1))/want*sorted.size())%sorted.size());
                int i=at%w,j=at/w;
                double px=ox+i*step,pz=oz+j*step;
                // Outward: down the growth cost, away from the outlets.
                double nx=flowX[at],nz=flowZ[at];
                if(Math.hypot(nx,nz)<.5) {nx=px-shelf.x();nz=pz-shelf.z();double l=Math.hypot(nx,nz);if(l<1e-6) {nx=1;nz=0;} else {nx/=l;nz/=l;}}
                double half=(BERG_MIN+BERG_SPAN*Math.pow(Noise.unit(bs^2),1.3))*.5;
                double halfWidth=half*(.42+.36*Noise.unit(bs^3));
                // Calved along the front: the long axis lies across the flow, turned a little.
                double turn=(Noise.unit(bs^4)-.5)*.7,ct=Math.cos(turn),st=Math.sin(turn);
                double ax=-nz*ct-nx*st,az=nx*ct-nz*st,al=Math.hypot(ax,az);ax/=al;az/=al;
                double board=frontBoard-1-3*Noise.unit(bs^5);
                double draft=DRAFT_RATIO*board;
                double x=px+nx*(halfWidth+14),z=pz+nz*(halfWidth+14),drift=0;
                boolean grounded=false,gone=false;
                while(drift<DRIFT_MAX) {
                    var c=model.column((int)Math.floor(x),(int)Math.floor(z));
                    if(c.temperature()>SEA_COLD+.08) {fate[1]++;gone=true;break;}
                    boolean clearOfShelf=frontAt(x,z)<-(half+18)&&frontAt(x+ax*half,z+az*half)<-18&&frontAt(x-ax*half,z-az*half)<-18;
                    if(clearOfShelf&&drift>0) {
                        // Grounded where the sea under any part of its keel is shallower than the keel is deep.
                        // A shoal is sea bed risen to within a keel's depth of the surface, and still under water: a
                        // berg is not grounded on a beach, and one the current drives onto a coast breaks up in the surf.
                        double shallowest=Double.MAX_VALUE;int dry=0,probes=0;
                        for(double pa=-1;pa<=1.01;pa+=.5) for(double pb=-1;pb<=1.01;pb+=.5) {
                            // Inside the slab's own outline, which is rounded at the corners and notched: probed at nine tenths
                            // of its reach, a corner could ground a berg on bed no column of it stands over.
                            double qx=x+ax*half*pa*.55-az*halfWidth*pb*.55,qz=z+az*half*pa*.55+ax*halfWidth*pb*.55;
                            var q=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                            probes++;
                            if(q.height()>sea-SHOAL_LEAST) dry++;
                            shallowest=Math.min(shallowest,sea-q.height());
                        }
                        if(dry>probes/3) {gone=true;fate[0]++;break;}
                        if(dry==0&&shallowest<=draft) {grounded=true;break;}
                    }
                    // Down the current, pushed off the front at first.
                    double cx=c.currentX(),cz=c.currentZ(),cl=Math.hypot(cx,cz);
                    double push=Math.max(0,1-drift/260);
                    double vx=(cl>1e-6?cx/cl:0)*(1-push*.7)+nx*push,vz=(cl>1e-6?cz/cl:0)*(1-push*.7)+nz*push;
                    double vl=Math.hypot(vx,vz);
                    if(vl<1e-6) {vx=nx;vz=nz;vl=1;}
                    x+=vx/vl*DRIFT_STEP;z+=vz/vl*DRIFT_STEP;drift+=DRIFT_STEP;
                    if(x<shelf.minX()+half*2||x>shelf.maxX()-half*2||z<shelf.minZ()+half*2||z>shelf.maxZ()-half*2) break;
                }
                if(!grounded) {if(!gone) fate[0]++;continue;}
                // Not on another berg.
                boolean apart=true;
                for(var o:out) if(Math.hypot(o.x()-x,o.z()-z)<o.half()+half+20) apart=false;
                if(!apart) {fate[0]++;continue;}
                double tiltA=(Noise.unit(bs^6)-.5)*.05,tiltB=(Noise.unit(bs^7)-.5)*.05;
                double reach=half*1.35+4;
                out.add(new Berg(x,z,half,halfWidth,ax,az,sea+board,draft,drift,tiltA,tiltB,bs,
                        (int)Math.floor(x-reach),(int)Math.floor(z-reach),(int)Math.ceil(x+reach),(int)Math.ceil(z+reach)));
            }
        }
        private static double[] local(Berg b,double x,double z) {
            double dx=x-b.x(),dz=z-b.z();
            return new double[]{dx*b.dirX()+dz*b.dirZ(),-dx*b.dirZ()+dz*b.dirX()};
        }
        /** The berg a block stands in, or null: a rounded slab, squared off where it broke on the front's rifts, its edge
         *  worn uneven. */
        private Berg berg(double x,double z) {
            var b=inBerg(x,z);
            if(b==null) return null;
            // Held by the slab: a column the worn edge leaves with fewer than two sides in the berg is a spike of ice
            // standing alone in the sea, and the census found two.
            int sides=0;
            for(int[] d:SIDES) if(inBerg(x+d[0],z+d[1])==b) sides++;
            return sides>=2?b:null;
        }
        private Berg inBerg(double x,double z) {
            var list=bergBins.get(key(Math.floorDiv((int)Math.floor(x),32),Math.floorDiv((int)Math.floor(z),32)));
            if(list==null) return null;
            for(var b:list) {
                double[] l=local(b,x,z);
                double a=Math.abs(l[0])/b.half(),c=Math.abs(l[1])/b.halfWidth();
                double p=3.4;
                double r=Math.pow(Math.pow(a,p)+Math.pow(c,p),1/p);
                r*=1+.07*field(b.seed()^0x81L,x,z,13)+.03*field(b.seed()^0x82L,x,z,4.5);
                // No notches: a bite at a finer scale than the slab's own radius punched a pool into the middle of one.
                if(r<=1) return b;
            }
            return null;
        }
        public List<Berg> bergsNear(int x,int z) {
            var l=bergBins.get(key(Math.floorDiv(x,32),Math.floorDiv(z,32)));
            return l==null?List.of():l;
        }

        // ---- what the shelf puts at a block ----
        /** The shelf's block at (x, y, z), given the finished ground under the column: the one rule the build and the
         *  report both read. */
        public Material code(At a,int x,int y,int z,int groundTop) {
            int top=a.top();
            int bottom=switch(a.part()) {
                case SHELF->Math.max(groundTop+1,(int)Math.ceil(a.keel()));
                case APRON,BERG->groundTop+1;
            };
            if(y>top||y<bottom) return Material.NONE;
            if(a.crack()) return y<=sea?Material.WATER:Material.AIR;
            if(a.water()!=Integer.MIN_VALUE) {
                if(y>a.water()) return Material.AIR;
                if(y>a.water()-a.lakeDepth()) return Material.WATER;
                // Ice under a lake, never firn: the melt that filled it soaked and refroze the snow it lies in.
                return Material.BLUE_ICE;
            }
            int depth=top-y;
            if(a.ridge()>0&&depth<Math.floor(a.ridge())) return depth==0?Material.FIRN:Material.PACKED_ICE;
            if(a.melt()&&depth==0) return Material.BLUE_ICE;
            // THE SKIN IS AS DEEP AS THE ICE STANDS. Three blocks of firn over a twenty-five block cliff made the calving
            // front read from a boat as a flat blue slab with a white line along the top, which is not what a front looks
            // like: the whole freeboard of a real shelf is snow and firn turning to ice under its own weight, and the blue
            // ice is deep and mostly under the water. Both depths are shares of THIS column's own freeboard, so a berg and
            // a thin outer shelf get a skin in proportion and the apron's deeper ice gets a deeper one.
            int board=Math.max(1,top-sea);
            int firn=Math.max(3,(int)Math.round(FIRN_SHARE*board));
            int packed=Math.max(firn+2,(int)Math.round(PACKED_SHARE*board));
            if(depth<firn) return Material.FIRN;
            if(depth<packed) return Material.PACKED_ICE;
            return Material.BLUE_ICE;
        }
        /** A node's kind (0 unsampled, 1 land, 2 frozen sea, 3 warm sea, 4 off the planet), for the report's raster. */
        public int nodeKind(int i,int j) {return kind[j*w+i];}
        /** A node's distance in from the front, for the report's raster: negative or infinite off the shelf. */
        public float nodeFront(int i,int j) {return front[j*w+i];}
        /** A node's distance out from the land over the shelf (negative inland on the apron, NaN elsewhere). */
        public float nodeHinge(int i,int j) {return hinge[j*w+i];}
        /** Whether the raster cell whose north-west node is (i, j) can hold any of this shelf's ground: a node of it on the
         *  shelf, beside it, or on its apron. What a census walks, rather than the whole box. */
        /** THE WATER ON OFFER: over every frozen-sea node of this shelf's own raster within its reach of the outlets, the
         *  depth of the sea in blocks at p10/p50/p90, and the share of those nodes the ice could FLOAT on -- sea at least
         *  a draft deep. It is the bathymetry the growth had to choose from, as against the bathymetry it chose, and it
         *  is the number that says whether a grounded plain is the rule's fault or the coast's. */
        public double[] waterOnOffer() {
            double reach=reach(shelf.area()),cx=shelf.x(),cz=shelf.z(),draft=DRAFT_RATIO*frontBoard;
            var depths=new ArrayList<Double>();int afloat=0;
            for(int j=1;j<h-1;j++) for(int i=1;i<w-1;i++) {
                double bx=ox+i*step,bz=oz+j*step;
                if(Math.hypot(bx-cx,bz-cz)>reach) continue;
                if(sample(i,j)!=2) continue;
                double d=sea-ground[j*w+i];
                depths.add(d);
                if(d>=draft) afloat++;
            }
            if(depths.isEmpty()) return new double[]{0,0,0,0,0,draft};
            Collections.sort(depths);
            return new double[]{depths.get(depths.size()/10),depths.get(depths.size()/2),
                    depths.get(Math.min(depths.size()-1,depths.size()*9/10)),afloat/(double)depths.size(),depths.size(),draft};
        }
        public boolean covers(int i,int j) {
            for(int dj=0;dj<=1;dj++) for(int di=0;di<=1;di++) {
                int ni=i+di,nj=j+dj;
                if(ni<0||nj<0||ni>=w||nj>=h) continue;
                int at=nj*w+ni;
                if(Float.isFinite(front[at])&&front[at]>-step||Float.isFinite(hinge[at])) return true;
            }
            return false;
        }
    }
}
