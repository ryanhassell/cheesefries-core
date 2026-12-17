package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;

/** R269. The lake that suffocates the valley: Lake Nyos and Lake Monoun, Cameroon.
 *
 *  <h2>What the place is</h2>
 *  A deep, calm crater lake sits over a vent that is still breathing. Carbon dioxide seeps into the bottom water and
 *  stays there, because the lake never turns over: it is deep, it is enclosed, and nothing runs through it hard enough
 *  to stir it. The water looks entirely well, and R269 says so in as many words -- nothing is built on the lake and its
 *  biome is left alone. What kills is the gas the lake lets go, which is HALF AS HEAVY AGAIN as air: it pours over the
 *  lowest part of the rim, runs down the valley like water, and LIES in the hollows it finds, a metre or ten deep, with
 *  clean air above it. At Nyos the cattle died in the bottom of the valleys and the people on the ridges walked home.
 *
 *  <h2>Why here</h2>
 *  Every clause is a field the model already computes, and no one of them carries it:
 *  <ul>
 *  <li>A GAS SOURCE. The geothermal heat R205's sulfur flats, R206's terraces and R231's springs all read
 *      ({@link SulfurFlats#heat}) -- magmatic ground, a rift, a young transform or a hotspot plume, blurred over two
 *      cells -- at or over {@link #HEAT_BAR}, in a magmatic district at all ({@link #DISTRICT_MIN}), and preferably
 *      in the QUIET part of one: cold gas seeping from a magma body kilometres down, not a fumarole field. See
 *      {@link #DISTRICT_MIN}.</li>
 *  <li>A LAKE, and the lake model's own ({@link LakeGraph}). Not a basin this class invents: a component of the filled
 *      drainage, with its own level, its own outlet and its own inflow count.</li>
 *  <li>DEEP. {@link #DEPTH_MIN} metres or more from the water's surface to the deepest cell of its floor. A shallow
 *      lake is mixed by the wind every autumn and holds nothing.</li>
 *  <li>ENCLOSED. The ring of cells immediately outside the basin stands {@link #RIM_MIN} metres or more over the water
 *      round {@link #RIM_SHARE} of its circumference. That is what a crater is, and it is also why the gas leaves by
 *      ONE saddle rather than spreading in every direction.</li>
 *  <li>CALM. The catchment that drains through it is no more than {@link #FLUSH_MAX} times its own basin, and the
 *      basin is no wider than {@link #AREA_MAX} cells. A through-flowing lake is flushed by its river; a great lake
 *      is turned over by its own fetch. Read from the routed drainage's accumulation, in units of the rain that
 *      falls on one cell, so it is a catchment area and not a guess.</li>
 *  </ul>
 *
 *  <h2>The gas ground</h2>
 *  The gas is not painted on a radius and it is not noise. It is found the way water would be found:
 *  <ol>
 *  <li>THE SADDLE. A ring of real columns round the lake gives the lowest dry ground on its rim. That is where the
 *      gas goes over, and it is the same place the lake's own outlet is.</li>
 *  <li>THE WALK. From the saddle the fall line is followed downhill, {@link #STEP} blocks a step, to the first local
 *      minimum; the ground is read at real block columns, so the walk is the valley the model actually cut.</li>
 *  <li>THE POOL. That hollow is flooded by a priority flood on a {@link #LATTICE}-block lattice of the real ground:
 *      the level rises until the flood escapes past {@link #POOL_REACH} blocks or {@link #POOL_CAP} lattice cells,
 *      and the level it escaped at is the hollow's own SPILL. The gas stands at
 *      {@code min(spill - FREEBOARD, floor + ceiling)}: it can never reach the lip it would pour over, and it can
 *      never be thicker than the supply, which thins with distance from the lake. So the outline of a pool is a
 *      CONTOUR OF THE REAL GROUND and its depth is the hollow's own depth -- deepest in the deepest ground, a
 *      hand's breadth at the edge, nothing outside it.</li>
 *  <li>ON DOWN THE VALLEY. The walk resumes at the point the flood escaped at -- the hollow's lowest lip, which is
 *      where the gas would actually go on -- until {@link #REACH} blocks have been walked or {@link #POOLS_MAX} pools
 *      are held.</li>
 *  </ol>
 *  Standing water is never gas: a column with a lake, a pond or a river over it is water, and the gas lies on ground.
 *
 *  <h2>What it is safe to stand on</h2>
 *  Two lines, together, are the whole of R269's fairness. FREEBOARD: the surface stands a full block under the lowest
 *  lip of its own hollow, so a player on the rim has their feet at the lip and their eyes 1.62 m over it -- more than
 *  two and a half metres of clean air -- and can never be harmed from up there. And the harm is read at EYE HEIGHT
 *  against {@link #surface}, so walking down into a hollow puts a player's boots in the gas long before their head,
 *  and one step back up the slope is out.
 *
 *  Not terrain. Nothing here moves a block of ground: the gas is a field over finished columns, built lazily by
 *  {@link PlanetModel#limnicLakes()} the first time the biome source, the dressing, the harm or a report asks, and
 *  never by the sampler. */
public final class LimnicLakes {
    /** Geothermal heat the lake's own cells must carry, after the blur, and the one bar in this mod that is set BELOW
     *  the sulfur flats' ({@link SulfurFlats#HEAT_BAR}) rather than at it.
     *
     *  That is the mechanism and not a relaxation. A fumarole field, a hot spring and a sulfur flat all need heat
     *  reaching the SURFACE; a limnic lake needs only a magma body kilometres down quietly giving off carbon dioxide
     *  into the groundwater, and the gas that arrives at the lake bed is COLD. Lake Nyos has no fumaroles, no hot
     *  springs and no sulfur. So the clause here is "magmatic ground under the basin at all", three fifths of the bar
     *  at which the model says the heat is breaking out -- and the score below still prefers the quieter districts,
     *  because a lake that IS boiling its gas off stores none. */
    static final double HEAT_BAR=SulfurFlats.HEAT_BAR*.6;
    /** The magmatic district a lake must stand in at all: {@link Fumaroles}' own field over zero, the bar R205's
     *  sulfur flats use, because a basin gathers a whole flank's gas as it gathers a whole flank's water.
     *
     *  It is a floor and NOT a window, and the score below prefers the MILD end of it, which is the mechanism rather
     *  than a tidiness rule. Lake Nyos has no fumaroles and no hot springs: its gas is COLD carbon dioxide seeping
     *  from a magma body kilometres down, through faults, into water that then holds it. A lake over a fumarole field
     *  would be boiling its gas off as fast as it arrived and would store none. So where a district is venting hard
     *  enough for R231's springs ({@link HotSprings#DISTRICT_BAR}) this landform still admits the lake but ranks it
     *  below a quieter one, and a planet's limnic lakes end up in the quiet parts of its volcanic country. */
    static final double DISTRICT_MIN=0;
    /** Metres from the water's surface to the deepest cell of its floor, under which the lake turns over every year
     *  and holds no gas. */
    static final int DEPTH_MIN=20;
    /** How far over the water the ring of cells outside the basin must stand, and over how much of the ring, for the
     *  lake to be enclosed rather than a widening of a valley. */
    static final double RIM_MIN=9,RIM_SHARE=.62;
    /** The most basin cells a lake may hold before its own fetch stirs it, and the most country that may drain
     *  through it -- its catchment measured in its own basin's worth of ground. Past either the bottom water is
     *  turned over every year and the gas does not stay put. */
    static final int AREA_MAX=42;
    static final double FLUSH_MAX=6;
    /** Blocks between two limnic lakes. Two craters breathing into the same valley would read as one field. */
    static final double SPACING=1400;

    /** Blocks the gas is followed down the valley from the saddle, and the stride of the fall-line walk. */
    public static final int REACH=760;
    static final double STEP=3;
    /** How far either side of the fall line the layer reaches, and the radius of the opening that sets its surface.
     *  The radius is the widest hollow the surface stands LEVEL over: wider than that and the gas follows the ground
     *  down instead, which is what a flowing layer does. */
    static final int CORRIDOR=96;
    /** How far out the walk looks for its way on over a lip, and how far past the corridor the ground is read. */
    static final int HOLLOW=44;
    /** How near standing water the layer thins to nothing: carbon dioxide dissolves into water, so a lake, a pond or
     *  a river is a drain and not a wall. */
    static final int WATER_TAPER=64;
    /** How far above a water surface the layer begins: under this the gas dissolves into the water instead. */
    static final double WATER_RISE=2.5;
    /** The gradient, rise over run, at which a layer of heavy gas runs off instead of standing: above it there is no
     *  gas at all, and it thins smoothly to that. Six per cent -- a valley floor, a terrace or the flat bottom of a
     *  hollow stands under it, and a hillside does not. */
    static final double SLOPE_MAX=.135;
    /** The lattice the ground is read on for a flood. Two blocks: fine enough that a pool's lip is found within a
     *  stride, coarse enough that a flood costs hundreds of columns and not tens of thousands. */
    static final int LATTICE=2;
    /** The most separate bodies of gas one lake's valley may hold, and the most lattice cells one body may take --
     *  about five thousand block columns, a hollow seventy blocks across. */
    static final int POOLS_MAX=6,POOL_CAP=1300;
    /** Lattice cells of margin carried round a pool so its outline is decided per block column. */
    static final int MARGIN=3;
    /** How thick the layer stands over the lowest ground near it, at the saddle and at the end of its reach, before
     *  the lake's own strength scales it: the supply thins as the gas runs and mixes.
     *
     *  This is also the whole of R269's safety guarantee, and it is a guarantee by CONSTRUCTION rather than by a
     *  check. A column carries gas only while its own ground stands under the surface, and the surface is at most
     *  THICK_NEAR times the strongest lake's strength over the lowest ground near by -- call it nine metres. So the
     *  rim of a hollow, which is ground standing over that, carries none, and a player on it has their eyes another
     *  2.6 m clear of the layer's top besides. There is no rule here that could be got wrong: the gas cannot reach a
     *  player on the rim because the rim is defined as the ground the gas does not reach. */
    public static final double THICK_NEAR=6.5,THICK_FAR=2.4;
    /** Thinner than this and there is no layer at all: gas under a player's knee is a wisp, not a hazard. */
    static final double THICK_MIN=1.8;
    /** The fewest lattice cells a body of gas may hold -- sixty-four block columns -- so a dimple in a field is not
     *  a gas pool. */
    static final int POOL_MIN_CELLS=12;
    /** How far ABOVE the present gas surface the ground still reads dead: the band the layer reaches in still
     *  weather, which the roots do not survive. */
    static final double KILL_SKIRT=5;
    /** How far past the layer's own edge the dead ground reaches, in blocks. */
    public static final int COLLAR=12;
    /** The eye height the census and the harm both judge lethal ground by. */
    public static final double EYE=1.62;
    /** Blocks of the gas's edge a player crosses before the layer is over their eyes. Ground that goes from clean air
     *  to over-eye gas inside this is ground met WITHOUT WARNING, and the census counts it. */
    public static final int WARNING=3;
    /** The tile the pools are binned in, for the chunk and column lookups. */
    static final int BIN=64;
    private static final long SALT=0x11B17C9AL;
    /** A funnel dump for calibration, off in the game: -Drwg.limnic.debug=true. */
    private static final boolean DEBUG=Boolean.getBoolean("rwg.limnic.debug");

    /** One body of heavy gas: the deepest column it covers, the ground under that, the elevation its surface stands
     *  at there, how far down the valley the body begins, and the lattice cells it covers with the surface over each,
     *  the cells sorted so a column is answered by one binary search.
     *
     *  The surface is stored PER CELL and not as one number for the body, because the layer is level only where the
     *  ground is a hollow: down an open valley it runs parallel to the fall, as a layer of flowing gas does. */
    public record Pool(int id,int lake,int x,int z,double floor,double surface,double distance,
                       long[] cells,float[] tops,int minX,int maxX,int minZ,int maxZ) {
        /** Metres of gas over the deepest ground it covers. */
        public double thickness() {return surface-floor;}
        /** The elevation the gas surface stands at over this column, or NEGATIVE_INFINITY where this body does not
         *  reach it. The lattice bounds the footprint; the exact outline is the ground's own contour at this value,
         *  which {@link LimnicLakes#look} tests per column, so no lattice edge is ever drawn. */
        public double top(int bx,int bz) {
            int at=Arrays.binarySearch(cells,key(Math.floorDiv(bx,LATTICE),Math.floorDiv(bz,LATTICE)));
            return at>=0?tops[at]:Double.NEGATIVE_INFINITY;
        }
        /** Whether this body reaches within a lattice step of the column: the dressing's collar reads it. */
        public boolean near(int bx,int bz) {
            int lx=Math.floorDiv(bx,LATTICE),lz=Math.floorDiv(bz,LATTICE);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
                if(Arrays.binarySearch(cells,key(lx+dx,lz+dz))>=0) return true;
            return false;
        }
        public int latticeCells() {return cells.length;}
    }

    /** One limnic lake: the water, why it is charged, how enclosed it is, where its gas goes over the rim, and the
     *  pools of gas standing down its valley. */
    public record Lake(int id,int cell,int face,int x,int z,double level,double depth,double sampledDepth,
                       int basinCells,double flush,double heat,double district,SulfurFlats.Source source,
                       double rimShare,double rimHeight,double strength,int saddleX,int saddleZ,double saddleY,
                       List<Pool> pools) {
        /** How far down the valley the farthest pool of this lake's gas lies, in blocks. */
        public double reach() {double d=0;for(var p:pools) d=Math.max(d,p.distance());return d;}
        public int latticeCells() {int n=0;for(var p:pools) n+=p.latticeCells();return n;}
        public double deepestGas() {double t=0;for(var p:pools) t=Math.max(t,p.thickness());return t;}
    }

    private final PlanetModel model;
    private final List<Lake> lakes;
    private final List<Pool> pools;
    private final Map<Long,int[]> bins;
    private final String census;

    public static LimnicLakes of(PlanetModel model) {return model.limnicLakes();}
    public List<Lake> lakes() {return lakes;}
    public List<Pool> pools() {return pools;}
    public String census() {return census;}

    static long key(int x,int z) {return ((long)x<<32)^(z&0xFFFFFFFFL);}

    LimnicLakes(PlanetModel model) {
        this.model=model;
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var heatCache=new HashMap<Integer,double[]>();
        int candidates=0,tooShallow=0,notHot=0,notVenting=0,open=0,flushed=0,crowded=0,noSaddle=0,noGas=0;
        // The lake model's own components, biggest basin first among the ones that pass, so a planet's best-charged
        // craters are the ones kept when two crowd each other.
        record Scored(LakeGraph.Lake lake,int deepest,double depth,double heat,double district,int source,
                      double rimShare,double rimHeight,int cells,double flush) {}
        var scored=new ArrayList<Scored>();
        // One pass over the grid gathers every basin's cells, so the lake list costs one walk rather than one per lake.
        var members=new HashMap<Integer,List<Integer>>();
        for(int i=0;i<grid.count;i++) {
            int id=model.lakes.lake(i);
            if(id>=0) members.computeIfAbsent(id,k->new ArrayList<>()).add(i);
        }
        for(var lake:model.lakes.lakes()) {
            var cells=members.get(lake.id());
            if(cells==null||cells.isEmpty()) continue;
            candidates++;
            // Deep: the water's surface over the deepest cell of its own floor.
            int deepest=cells.getFirst();double low=Double.POSITIVE_INFINITY;
            for(int c:cells) {double h=model.height(c);if(h<low) {low=h;deepest=c;}}
            double depth=lake.level()-low;
            // Calm: how much country drains through. The routed accumulation at the deepest cell, in units of the rain
            // that falls on ONE cell, is the catchment in cells; a crater collects its own bowl and its rim and little
            // else, and a lake on a trunk river collects a province.
            double catchment=model.drainage.accumulation(deepest)/Math.max(.05,model.moisture(deepest));
            double flush=catchment/Math.max(1,cells.size());
            if(DEBUG) System.out.printf(Locale.ROOT,"    basin %d: %d cells, %.0f m deep, level %.0f, catchment %.0f cells, flush %.1f%n",
                    lake.id(),cells.size(),depth,lake.level(),catchment,flush);
            if(cells.size()>AREA_MAX||flush>FLUSH_MAX) {flushed++;continue;}
            if(depth<DEPTH_MIN||lake.level()<=sea+Fumaroles.SHORE_MARGIN) {tooShallow++;continue;}
            // Charged: the geothermal heat under the basin, in a venting district.
            double[] h=SulfurFlats.heat(model,deepest,heatCache);
            double district=model.fumaroles.district(grid.face(deepest),grid.u(deepest),grid.v(deepest));
            if(DEBUG) System.out.printf(Locale.ROOT,"      basin %d survived depth and flush: heat %.2f (%s) district %.2f%n",
                    lake.id(),h[0],SulfurFlats.Source.values()[(int)h[1]],district);
            if(h[0]<HEAT_BAR) {notHot++;continue;}
            if(district<DISTRICT_MIN) {notVenting++;continue;}
            // Enclosed: the ring of cells just outside the basin, against the water's own level.
            var ring=new ArrayList<Integer>();
            for(int c:cells) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int n=grid.neighbor(c,dx,dz);
                if(model.lakes.lake(n)!=lake.id()&&!ring.contains(n)) ring.add(n);
            }
            if(ring.isEmpty()) {open++;continue;}
            int high=0;var rises=new ArrayList<Double>();
            for(int c:ring) {double rise=model.height(c)-lake.level();rises.add(rise);if(rise>=RIM_MIN) high++;}
            double share=(double)high/ring.size();
            if(DEBUG) System.out.printf(Locale.ROOT,"      basin %d passed depth: heat %.2f district %.2f rim %.0f%% ring %d%n",
                    lake.id(),h[0],district,100*share,ring.size());
            if(share<RIM_SHARE) {open++;continue;}
            rises.sort(null);
            scored.add(new Scored(lake,deepest,depth,h[0],district,(int)h[1],share,rises.get(rises.size()/2),cells.size(),flush));
        }
        // Strongest first, so spacing keeps the best-charged crater of a crowded district.
        // Deepest and best-charged first, and quiet districts before loud ones: a lake that is merely IN volcanic
        // country stores its gas, and one sitting on a vent field boils it off. Spacing then keeps the best of a crowd.
        scored.sort(Comparator.<Scored>comparingDouble(s->-(s.heat()*Math.min(1,s.depth()/60.0)
                        *(1.4-Noise.clamp(s.district(),0,1))))
                .thenComparingInt(s->s.lake().id()));
        var kept=new ArrayList<Lake>();
        var everyPool=new ArrayList<Pool>();
        for(var s:scored) {
            int cell=s.deepest();
            double[] at=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
            int lx=(int)Math.round(at[0]),lz=(int)Math.round(at[1]);
            boolean near=false;
            for(var other:kept) if(Math.hypot(other.x()-lx,other.z()-lz)<SPACING) {near=true;break;}
            if(near) {crowded++;continue;}
            double radius=Math.sqrt(s.cells()/Math.PI)*cw;
            var saddle=saddle(lx,lz,radius,s.lake().level());
            if(saddle==null) {noSaddle++;continue;}
            // The lake's own strength: how hot the ground under it is, how hard the district is venting, and how deep
            // the water that holds the gas down is. All three, so a warm shallow pond breathes nothing.
            double strength=Noise.clamp(.55+1.15*s.heat()*Math.min(1,s.depth()/70.0)*(1.1-.45*Noise.clamp(s.district(),0,1)),.5,1.3);
            var gas=run(kept.size(),lx,lz,saddle,strength);
            if(gas.isEmpty()) {noGas++;continue;}
            everyPool.addAll(gas);
            var sample=model.column(lx,lz);
            kept.add(new Lake(kept.size(),cell,grid.face(cell),lx,lz,s.lake().level(),s.depth(),
                    Double.isFinite(sample.water())?sample.water()-sample.height():s.depth(),
                    s.cells(),s.flush(),s.heat(),s.district(),SulfurFlats.Source.values()[s.source()],
                    s.rimShare(),s.rimHeight(),strength,(int)saddle[0],(int)saddle[1],saddle[2],List.copyOf(gas)));
        }
        lakes=List.copyOf(kept);pools=List.copyOf(everyPool);
        var building=new HashMap<Long,List<Integer>>();
        for(int i=0;i<pools.size();i++) {
            var p=pools.get(i);
            for(int bz=Math.floorDiv(p.minZ()-1,BIN);bz<=Math.floorDiv(p.maxZ()+1,BIN);bz++)
                for(int bx=Math.floorDiv(p.minX()-1,BIN);bx<=Math.floorDiv(p.maxX()+1,BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(i);
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        var depths=new ArrayList<Double>();var thick=new ArrayList<Double>();var reaches=new ArrayList<Double>();
        for(var lake:lakes) {depths.add(lake.depth());reaches.add(lake.reach());}
        for(var p:pools) thick.add(p.thickness());
        census=String.format(Locale.ROOT,"%d limnic lakes of %d lake basins: %d too shallow or at the sea, %d not over geothermal heat, "
                        +"%d not in a venting district, %d not enclosed, %d flushed or too large, %d crowded out, %d with no dry saddle, "
                        +"%d whose valley holds no hollow; %d gas pools, %d lattice cells; lake depth %s m, gas thickness %s m, "
                        +"reach down-valley %s m",
                lakes.size(),candidates,tooShallow,notHot,notVenting,open,flushed,crowded,noSaddle,noGas,
                pools.size(),pools.stream().mapToInt(Pool::latticeCells).sum(),q(depths),q(thick),q(reaches));
    }
    public static String q(List<? extends Number> values) {
        if(values.isEmpty()) return "none";
        var sorted=values.stream().mapToDouble(Number::doubleValue).sorted().toArray();
        return String.format(Locale.ROOT,"p10/p50/p90 %.0f/%.0f/%.0f max %.0f",
                sorted[sorted.length/10],sorted[sorted.length/2],sorted[sorted.length*9/10],sorted[sorted.length-1]);
    }

    // ---- Where the gas goes over the rim ----
    /** The lowest dry ground on the lake's rim: rings of real columns from the water's edge outward, keeping the
     *  lowest column that is not standing water and is not below the water it is holding back. That is where a lake
     *  spills and where its gas goes over, and it is the same saddle the drainage outlet uses. Returns
     *  {x, z, ground} or null when the rings find no dry ground at all, which is a lake against a face edge. */
    private double[] saddle(int cx,int cz,double radius,double level) {
        double[] best=null;double low=Double.POSITIVE_INFINITY;
        for(double r=Math.max(12,radius*.85);r<=radius*1.9+96;r+=12) {
            int steps=Math.max(24,(int)(r/4));
            for(int a=0;a<steps;a++) {
                double bearing=a*2*Math.PI/steps;
                int bx=(int)Math.floor(cx+r*Math.cos(bearing)),bz=(int)Math.floor(cz+r*Math.sin(bearing));
                var s=model.column(bx,bz);
                if(Double.isFinite(s.water())&&s.water()>s.height()) continue;// still in the lake, or in another water
                if(s.height()<level) continue;// under the water's own level: a bank the lake would have flooded
                if(s.height()<low) {low=s.height();best=new double[]{bx,bz,s.height()};}
            }
            // A saddle found on an inner ring is the true lip; the outer rings only widen the search when the inner
            // ones were all water.
            if(best!=null&&r>=radius*1.25) break;
        }
        return best;
    }

    // ---- The walk down the valley, and the hollows it finds ----
    /** Walks the fall line from the saddle and floods every hollow it drops into, until the reach or the pool count
     *  runs out. The walk resumes at the lip each flood escaped over, which is where the gas would go on. */
    private List<Pool> run(int lake,int lakeX,int lakeZ,double[] saddle,double strength) {
        var path=fallLine(lakeX,lakeZ,saddle);
        if(path.size()<3) return List.of();
        // 1. THE BAND. Every lattice column within reach of the fall line, with the ground read once. The band is
        //    wider than the corridor by MIN_RADIUS, because the surface over a column is set by the ground a little
        //    way round it and that ground has to have been read first.
        var groundAt=new HashMap<Long,Double>();
        var along=new HashMap<Long,double[]>();// cell -> {distance along the walk, distance off the line}
        int reach=CORRIDOR+HOLLOW;
        for(var at:path) {
            int px=(int)Math.floor(at[0]),pz=(int)Math.floor(at[1]);
            for(int dz=-reach;dz<=reach;dz+=LATTICE) for(int dx=-reach;dx<=reach;dx+=LATTICE) {
                double off=Math.hypot(dx,dz);
                if(off>reach) continue;
                int x=Math.floorDiv(px+dx,LATTICE),z=Math.floorDiv(pz+dz,LATTICE);
                long k=key(x,z);
                var was=along.get(k);
                if(was!=null&&was[1]<=off) continue;
                along.put(k,new double[]{at[2],off});
                if(was==null) groundAt.put(k,ground(x*LATTICE,z*LATTICE));
            }
        }
        // 2. WHERE THE GAS CAN LIE AT ALL. Three fields of the country, multiplied, and every one of them is a reason
        //    rather than a mask:
        //    FLAT, because a layer half as heavy again as air runs off a hillside as water does and only stands where
        //    the ground is nearly level. That is why the dead ground at Nyos was the valley FLOORS and why the people
        //    on the shoulders walked home. Without this clause a six-metre layer lay down a smooth twenty-per-cent
        //    slope and the plan drew one smooth leaf-shaped blob -- a drawn shape and not a place.
        //    AWAY FROM WATER, because carbon dioxide is very soluble: a lake or a river takes the layer into it, so
        //    the gas thins as it nears one and is gone at the waterline. Without this it filled upward from whatever
        //    bank it could see and the plan drew it as a band traced along a shoreline for a quarter of a mile.
        //    DOWN THE VALLEY, because that is where the gas went: thinning with the run from the lake and tapering
        //    out sideways, so nothing here ends at an arc drawn round the walk.
        //    Both of the first two were put here by a render after the numbers already looked right, which is the
        //    order this project's own standard says to expect.
        var wet=new HashMap<Long,Integer>();
        var waterY=new HashMap<Long,Double>();// the elevation of the water that the layer here would drain into
        var front=new ArrayDeque<Long>();
        for(var e:groundAt.entrySet()) if(Double.isNaN(e.getValue())) {
            long k=e.getKey();
            wet.put(k,0);waterY.put(k,waterline((int)(k>>32)*LATTICE,(int)k*LATTICE));front.add(k);
        }
        int steps=WATER_TAPER/LATTICE;
        while(!front.isEmpty()) {
            long k=front.remove();int d=wet.get(k);
            if(d>=steps) continue;
            int cx=(int)(k>>32),cz=(int)k;
            for(int[] dd:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                long n=key(cx+dd[0],cz+dd[1]);
                if(!groundAt.containsKey(n)||wet.containsKey(n)) continue;
                wet.put(n,d+1);waterY.put(n,waterY.get(k));front.add(n);
            }
        }
        var ceiling=new HashMap<Long,Double>();// cell -> the most gas that may stand over the ground there
        for(var e:along.entrySet()) {
            long k=e.getKey();
            double off=e.getValue()[1],distance=e.getValue()[0];
            if(off>CORRIDOR) continue;
            Double own=groundAt.get(k);
            if(own==null||Double.isNaN(own)) continue;
            int cx=(int)(k>>32),cz=(int)k;
            if(drains(waterY,k,own)) continue;
            double flat=Noise.smooth(Noise.clamp((SLOPE_MAX-slope(groundAt,cx,cz))/SLOPE_MAX,0,1));
            double thick=thickness(distance,off,strength)*flat;
            if(thick>=THICK_MIN) ceiling.put(k,thick);
        }
        if(ceiling.isEmpty()) return List.of();
        // 3. THE POOLS, and each one is LEVEL. A body of gas standing in a hollow has one elevation for its surface,
        //    exactly as a body of water does -- R269 says so in as many words -- so a pool is grown from the lowest
        //    ground in it, its surface set at that floor plus the thickness the supply can hold up there, and its
        //    outline is then the CONTOUR of the real ground at that elevation. That is why a knoll inside a pool
        //    stands out of it as an island, why the edge wanders with every dip and spur of the ground, and why the
        //    gas is deepest over the deepest floor and a boot deep where the ground comes up to meet it.
        //
        //    Grown lowest-first (a priority flood), so when a pool reaches the cap it has taken the LOWEST cells and
        //    its boundary is still a contour rather than a circle drawn round a centre.
        var pools=new ArrayList<Pool>();
        var taken=new java.util.HashSet<Long>();
        // Only a LOCAL LOW may seed a pool, because the pool's surface is set from the ground the seed stands on: a
        // seed halfway up a slope sets its level from ground the pool then floods far below, and the result was a
        // flat slab of red nine metres deep over a whole bench instead of gas lying in a hollow.
        var starts=new ArrayList<Long>();
        for(long k:ceiling.keySet()) {
            double own=groundAt.get(k);
            int cx=(int)(k>>32),cz=(int)k;boolean low=true;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,1},{1,-1},{-1,-1}}) {
                Double n=groundAt.get(key(cx+d[0],cz+d[1]));
                if(n!=null&&!Double.isNaN(n)&&n<own) {low=false;break;}
            }
            if(low) starts.add(k);
        }
        // Seeded where the most gas can stand, not at the lowest ground: the lowest ground in a valley is the bank of
        // its own river, where the water clause above has already thinned the layer to nothing. The deepest part of a
        // pool is then found by the flood rather than chosen, which is what makes it the ground's answer and not this
        // class's.
        starts.sort((a,b)->{
            int c=Double.compare(ceiling.get(b),ceiling.get(a));
            if(c!=0) return c;
            c=Double.compare(groundAt.get(a),groundAt.get(b));
            return c!=0?c:Long.compare(a,b);
        });
        for(long seed:starts) {
            if(pools.size()>=POOLS_MAX) break;
            if(taken.contains(seed)) continue;
            double floor=groundAt.get(seed),level=0;
            var body=new ArrayList<Long>();
            // THE LEVEL IS LOWERED UNTIL THE GROUND CLOSES ROUND IT. A body of gas is only a body if the country
            // holds it: the deepest level the supply could hold up is tried first and then a metre less, and the
            // first one whose flood shuts inside the cap is the pool. A flood that runs to the cap has not found a
            // hollow at all -- it is gas spread over open ground, which disperses -- and the plan drew exactly that:
            // ten thousand columns of flat orange over a smooth coastal slope, its edge the truncation and not the
            // country. So an open slope now holds nothing, and every pool that is kept ends where the ground rises,
            // which is a contour of the real surface on every side.
            for(double thick=ceiling.get(seed);thick>=THICK_MIN;thick-=1) {
                level=floor+thick;
                body=flood(groundAt,waterY,taken,seed,floor,level);
                if(body!=null) break;
            }
            if(body==null||body.size()<POOL_MIN_CELLS) {taken.add(seed);continue;}
            taken.addAll(body);
            // THE MARGIN, and it is what makes the outline the ground's and not the lattice's. The flood works on a
            // two-block lattice, so its own boundary is a two-block staircase; the cells just outside it are carried
            // too, at the same level, and whether a column in them has gas is then decided by ITS OWN ground against
            // that level. So the edge of a pool is the real contour of the real surface, block by block, and the
            // shallow margin -- the ankle-deep skirt a player crosses before the layer is over their eyes -- exists
            // at all. Without it every column in the gas was over eye height, because the staircase cut the skirt off.
            var margin=new java.util.HashSet<Long>();
            for(long k:body) {
                int cx=(int)(k>>32),cz=(int)k;
                for(int dz=-MARGIN;dz<=MARGIN;dz++) for(int dx=-MARGIN;dx<=MARGIN;dx++) {
                    long n=key(cx+dx,cz+dz);
                    Double g=groundAt.get(n);
                    if(g==null||Double.isNaN(g)||taken.contains(n)) continue;
                    margin.add(n);
                }
            }
            body.addAll(margin);taken.addAll(margin);
            body.sort(null);
            long[] cells=body.stream().mapToLong(Long::longValue).distinct().toArray();
            float[] tops=new float[cells.length];
            Arrays.fill(tops,(float)level);
            int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
            double distance=Double.POSITIVE_INFINITY;
            for(long k:cells) {
                int bx=(int)(k>>32)*LATTICE,bz=(int)k*LATTICE;
                minX=Math.min(minX,bx);maxX=Math.max(maxX,bx);minZ=Math.min(minZ,bz);maxZ=Math.max(maxZ,bz);
                distance=Math.min(distance,along.get(k)[0]);
            }
            pools.add(new Pool(pools.size(),lake,(int)(seed>>32)*LATTICE,(int)seed*LATTICE,floor,level,distance,cells,tops,
                    minX-LATTICE,maxX+LATTICE,minZ-LATTICE,maxZ+LATTICE));
        }
        return pools;
    }

    /** Whether the gas at a cell would simply run into the water beside it. Carbon dioxide is very soluble, so a
     *  lake, a pond or a river is a DRAIN: within {@link #WATER_RISE} metres of a water surface the layer is taken
     *  into it and there is no gas at all. Read as a height above the water and not as a distance from it, so the
     *  band it clears is a contour of the real ground -- narrow where the bank is steep, wide where the floodplain
     *  is flat -- rather than an outline traced round a shoreline, which is what the first two attempts at this drew
     *  and what R168 refuses. */
    private static boolean drains(java.util.Map<Long,Double> waterY,long cell,double ground) {
        Double water=waterY.get(cell);
        return water!=null&&!Double.isNaN(water)&&ground<water+WATER_RISE;
    }

    /** The elevation of the water in a wet column: its surface where water stands, its bed where a channel runs dry. */
    private double waterline(int x,int z) {
        var s=model.column(x,z);
        return Double.isFinite(s.water())&&s.water()>s.height()?s.water():s.height();
    }

    /** The ground's own gradient at a lattice cell, rise over run, read six blocks each way off the band's grid. */
    private static double slope(java.util.Map<Long,Double> groundAt,int cx,int cz) {
        int arm=3;
        double east=reach(groundAt,cx+arm,cz),west=reach(groundAt,cx-arm,cz);
        double south=reach(groundAt,cx,cz+arm),north=reach(groundAt,cx,cz-arm);
        Double own=groundAt.get(key(cx,cz));
        double h=own==null||Double.isNaN(own)?0:own;
        if(Double.isNaN(east)) east=h;
        if(Double.isNaN(west)) west=h;
        if(Double.isNaN(south)) south=h;
        if(Double.isNaN(north)) north=h;
        double run=2.0*arm*LATTICE;
        return Math.hypot((east-west)/run,(south-north)/run);
    }
    private static double reach(java.util.Map<Long,Double> groundAt,int cx,int cz) {
        Double g=groundAt.get(key(cx,cz));
        return g==null?Double.NaN:g;
    }

    /** One flood at one level, lowest cell first, or null when it ran to {@link #POOL_CAP} without the ground closing
     *  round it -- which means this level is too high for the country here and the caller should try a lower one. */
    private static ArrayList<Long> flood(java.util.Map<Long,Double> groundAt,java.util.Map<Long,Double> waterY,
                                         java.util.Set<Long> taken,long seed,double floor,double level) {
        record Cell(long k,double y) {}
        var queue=new PriorityQueue<Cell>(Comparator.comparingDouble(Cell::y));
        var pushed=new java.util.HashSet<Long>();
        var body=new ArrayList<Long>();
        queue.add(new Cell(seed,floor));pushed.add(seed);
        while(!queue.isEmpty()) {
            if(body.size()>=POOL_CAP) return null;
            var cell=queue.poll();
            if(cell.y()+1>=level) return body;// the contour has closed: everything left is out of the gas
            body.add(cell.k());
            int cx=(int)(cell.k()>>32),cz=(int)cell.k();
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                long n=key(cx+d[0],cz+d[1]);
                if(!pushed.add(n)||taken.contains(n)) continue;
                Double g=groundAt.get(n);
                // ONLY the ground decides how far a pool reaches. The three fields above chose where it starts and
                // how deep it stands; letting them bound its EDGE as well drew the pool as the outline of their own
                // tapers -- a smooth polygon with straight sides that ignored the contours running under it.
                // And never DOWNWARD out of the hollow: ground under the floor belongs to a deeper hollow with a
                // surface of its own, which seeds its own pool. Without that a flood that found a way over the lip of
                // a bench ran on down into the gorge below and reported a body of gas a hundred and forty metres deep.
                if(g==null||Double.isNaN(g)||g<floor||drains(waterY,n,g)) continue;
                queue.add(new Cell(n,g));
            }
        }
        // The flood ran out of country: the band's own edge, which is not a lip the gas is held by.
        return null;
    }

    /** How thick the layer stands over the lowest ground near a column: the supply, thinned by how far the gas has
     *  run from the lake and tapered to nothing at the edge of the corridor and at the end of the walk.
     *
     *  The two tapers are not decoration. A layer cut off at a fixed distance would end at an arc drawn round the
     *  fall line, and an arc printed in the ground is the machine-made outline R168 forbids; tapered, the layer's
     *  edge is wherever the thinning surface meets the rising ground, which is a contour of the real country and
     *  different in every direction. */
    private double thickness(double distance,double off,double strength) {
        double run=Noise.clamp(1-distance/REACH,0,1);
        double side=Noise.smooth(Noise.clamp((CORRIDOR-off)/(CORRIDOR*.45),0,1));
        return (THICK_FAR+(THICK_NEAR-THICK_FAR)*run)*strength*side;
    }

    /** THE FALL LINE: where the gas goes, as opposed to where it stands.
     *
     *  From the saddle, downhill by the steepest of sixteen bearings a stride at a time, over the real sampled
     *  ground. A stride that finds nothing lower tries two wider rings, so the walk steps over a low lip rather than
     *  stopping at every dimple; where even that fails it leaves over the lowest lip within a hollow's width. The
     *  walk ends at the sea, at {@link #REACH} of walking, or where every way on is a climb. That is the whole of
     *  the route: it is the valley the model cut, read at block columns, with no bearing, radius or noise in it.
     *
     *  Each point is {x, z, walked}. */
    private List<double[]> fallLine(int lakeX,int lakeZ,double[] saddle) {
        var path=new ArrayList<double[]>();
        double x=saddle[0],z=saddle[1],walked=0;
        double awayX=x-lakeX,awayZ=z-lakeZ,len=Math.max(1e-6,Math.hypot(awayX,awayZ));
        // The first stride is taken away from the lake, so the walk leaves the rim outward instead of sliding back
        // into the water it came over.
        x+=awayX/len*STEP;z+=awayZ/len*STEP;walked=STEP;
        path.add(new double[]{x,z,walked});
        int sea=model.config.seaLevel(),stalled=0;
        while(walked<REACH&&stalled<6) {
            double here=ground(x,z);
            if(!Double.isFinite(here)) here=Double.POSITIVE_INFINITY;
            double bestY=Double.POSITIVE_INFINITY,bestX=x,bestZ=z,bestStep=0;
            for(double r=STEP;r<=3*STEP;r+=STEP) {
                for(int a=0;a<16;a++) {
                    double bearing=a*Math.PI/8;
                    double nx=x+r*Math.cos(bearing),nz=z+r*Math.sin(bearing);
                    double ny=ground(nx,nz);
                    if(!Double.isFinite(ny)||ny>=here) continue;
                    if(ny<bestY) {bestY=ny;bestX=nx;bestZ=nz;bestStep=r;}
                }
                if(bestStep>0) break;// the nearest ring that goes downhill is the one the gas takes
            }
            if(bestStep<=0) {
                // The bottom of a hollow. Gas leaving one leaves over its lowest lip, so the walk does.
                stalled++;
                double[] out=escape((int)Math.floor(x),(int)Math.floor(z));
                if(out==null) break;
                double step=Math.hypot(out[0]-x,out[1]-z);
                x=out[0];z=out[1];walked+=step;path.add(new double[]{x,z,walked});
                continue;
            }
            stalled=0;x=bestX;z=bestZ;walked+=bestStep;path.add(new double[]{x,z,walked});
            if(bestY<=sea+1) break;// the valley has reached the sea; the gas goes out over it
        }
        if(DEBUG) System.out.printf(Locale.ROOT,"      fall line from %.0f,%.0f: %d points, %.0f m walked%n",
                saddle[0],saddle[1],path.size(),walked);
        return path;
    }

    /** The way on from a low point: the lowest dry column on rings out to a hollow's own width that is not a climb.
     *  Null where every column round the point is water or far higher, which is where the lake's gas stops. */
    private double[] escape(int fx,int fz) {
        double here=ground(fx,fz);
        if(!Double.isFinite(here)) here=Double.NEGATIVE_INFINITY;
        double bestY=Double.POSITIVE_INFINITY;double[] best=null;
        for(double r=HOLLOW*.6;r<=HOLLOW*1.6;r+=HOLLOW*.5) for(int a=0;a<24;a++) {
            double bearing=a*Math.PI/12;
            double nx=fx+r*Math.cos(bearing),nz=fz+r*Math.sin(bearing);
            double ny=ground(nx,nz);
            if(!Double.isFinite(ny)||ny>here+14) continue;
            if(ny<bestY) {bestY=ny;best=new double[]{nx,nz};}
        }
        return best;
    }

    /** The finished ground at a column, or NaN where the gas cannot lie: under standing water.
     *
     *  Standing water is the one ground the layer refuses, and it refuses it for a reason rather than for tidiness:
     *  carbon dioxide is very soluble, so a layer that reaches a lake, a pond or a river is taken into it and thins
     *  away. That is also what keeps the surface honest beside a stream, since the lowest ground the opening above
     *  can see there is the BANK and not the bed. */
    private double ground(double x,double z) {
        var s=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(Double.isFinite(s.water())&&s.water()>s.height()) return Double.NaN;
        return s.height();
    }


    // ---- What the world asks ----
    /** One column's answer: the pool whose footprint reaches it (whether or not the gas actually covers it), the
     *  ground there, and whether the gas stands over it. Cached, because the biome source, the dressing, the harm and
     *  the reports all ask the same columns over and over. */
    private record Held(long key,Pool pool,double ground,double top) {
        boolean covered() {return ground+1<top;}
    }
    private final Held[] recent=new Held[4096];

    private Held look(int blockX,int blockZ) {
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held;
        Pool found=null;double ground=Double.NaN,top=Double.NEGATIVE_INFINITY;
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
        if(ids!=null) {
            var s=model.column(blockX,blockZ);
            if(!(Double.isFinite(s.water())&&s.water()>s.height())) {
                ground=s.height();
                for(int id:ids) {
                    var p=pools.get(id);
                    double own=p.top(blockX,blockZ);
                    if(own>top) {top=own;found=p;}
                }
                // A column carries gas when there is at least one whole block of air under the surface, so a knoll
                // standing out of the layer is left standing exactly as it would be out of water.
                if(found==null) for(int id:ids) {var p=pools.get(id);if(p.near(blockX,blockZ)) {found=p;break;}}
            }
        }
        recent[slot]=held=new Held(k,found,ground,top);
        return held;
    }

    /** The body of heavy gas standing over this column, or null. */
    public Pool pool(int blockX,int blockZ) {
        if(pools.isEmpty()) return null;
        var held=look(blockX,blockZ);
        return held.covered()?held.pool():null;
    }
    /** The elevation the heavy gas stands at over this column, or NEGATIVE_INFINITY where there is none. THE field:
     *  the harm reads it, the biome claim reads it, the dressing reads it and the reports read it, and the client's
     *  haze reads the biome this claim paints. */
    public double surface(int blockX,int blockZ) {
        if(pools.isEmpty()) return Double.NEGATIVE_INFINITY;
        var held=look(blockX,blockZ);
        return held.covered()?held.top():Double.NEGATIVE_INFINITY;
    }
    /** R269. The gas ground's quart: the ground the gas lies on, and the gas over it.
     *
     *  Read at the quart's BOTTOM against the surface, so the biome is a superset of the harmful air by at most the
     *  quart's own three blocks. That direction is deliberate and is the whole reason the claim is written this way:
     *  the haze a player sees is drawn where this biome is, the harm is read against {@link #surface} exactly, and so
     *  the warning can only ever be LARGER than the danger and never smaller. */
    public boolean claims(int blockX,int y,int blockZ) {
        if(pools.isEmpty()) return false;
        var held=look(blockX,blockZ);
        if(!held.covered()) return false;
        return y>=(int)Math.floor(held.ground())-4&&y<held.top();
    }
    /** Whether any gas pool reaches this chunk. One bin lookup a chunk. */
    public boolean touches(int minX,int minZ) {
        if(pools.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ-1,BIN);bz<=Math.floorDiv(minZ+16,BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,BIN);bx<=Math.floorDiv(minX+16,BIN);bx++)
                if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }
    /** How dead the ground is here, 0 outside the gas to 1 in the deepest of it: what the dressing thins the cover by,
     *  so the kill is strongest where the gas stands longest and fades to nothing at the edge rather than paving the
     *  hollow. */
    public double deadness(int blockX,int blockZ) {
        if(pools.isEmpty()) return 0;
        var held=look(blockX,blockZ);
        if(held.pool()==null||Double.isNaN(held.ground())) return 0;
        double top=held.top();
        if(top==Double.NEGATIVE_INFINITY) {
            // Off the layer: the collar is read from the nearest cell that does carry gas, out to COLLAR blocks.
            for(int r=LATTICE;r<=COLLAR&&top==Double.NEGATIVE_INFINITY;r+=LATTICE)
                for(int[] d:new int[][]{{r,0},{-r,0},{0,r},{0,-r},{r,r},{-r,r},{r,-r},{-r,-r},
                        {r,r/2},{-r,r/2},{r,-r/2},{-r,-r/2},{r/2,r},{-r/2,r},{r/2,-r},{-r/2,-r}}) {
                    double n=held.pool().top(blockX+d[0],blockZ+d[1]);
                    if(n>top) top=n;
                }
            if(top==Double.NEGATIVE_INFINITY) return 0;
        }
        double over=top-held.ground();
        if(over>0) return Noise.clamp(.25+.75*over/Math.max(1.5,held.pool().thickness()*.8),0,1);
        // THE KILL SKIRT. A gas surface is not a line the ground respects: it rises in still weather and after rain,
        // and what it has drowned once does not come back the same season. So the ground for KILL_SKIRT metres of
        // RISE above the present surface is dead too, fading out as it climbs. That band is also what makes the
        // hazard honest on a steep-sided hollow: a player coming down a wall walks over dead ground for several
        // paces before their head goes under, and the census counts exactly that.
        return over>-KILL_SKIRT?Noise.clamp(.40*(1+over/KILL_SKIRT),0,1):0;
    }

    // ---- The dressing: what the gas ground looks like before it is lethal ----
    /** The top block of a gas column. KEEP leaves the surface pass's own soil alone. */
    public enum Floor {KEEP,COARSE,DIRT,GRAVEL}
    /** What still stands on it. Nothing green: grass roots in soil and breathes through its leaves, and neither works
     *  in air that is a third carbon dioxide. */
    public enum Plant {NONE,DRY_GRASS,TALL_DRY_GRASS,DEAD_BUSH}
    public record Dressing(Floor floor,Plant plant) {}
    private static final Dressing NOTHING=new Dressing(Floor.KEEP,Plant.NONE);

    /** R269. How the gas ground reads from a distance, which is the whole of the warning: the grass is dead.
     *
     *  Graded by {@link #deadness}, never painted flat. At the EDGE, where the layer is a hand deep and a standing
     *  animal's head is in clean air, the cover is only thinned and what is left is dry and brown. DEEPER, where the
     *  gas has stood long enough to kill the roots, the soil is bare coarse dirt with dead bushes and a few brown
     *  tufts on it. In the DEEPEST ground, where nothing has grown for years, there is bare dirt and stones and
     *  nothing standing at all. So a player walking down into a hollow watches the ground go from green through
     *  brown to bare, which is the same gradient as the danger and is readable a hundred blocks off.
     *
     *  The patches are the sulfur flats' warped two-octave field ({@link SulfurDressing#blob}) rather than plain value
     *  noise, for the reason R249 records: plain noise over a contour draws soft-cornered rectangles square to the
     *  block axes, and a row of those is exactly the machine-made pattern R168 forbids. */
    public Dressing dressing(int blockX,int blockZ) {
        double dead=deadness(blockX,blockZ);
        if(dead<=0) return NOTHING;
        long seed=model.seed^SALT;
        // Where the kill has got to. The patch field wanders, so the edge of the bare ground is never the contour of
        // the gas: the two agree in the large and disagree block by block, as a real kill line does.
        double patch=SulfurDressing.blob(seed^0xDEAD1L,blockX,blockZ,17);
        double bite=dead*.95+patch*.45;
        Floor floor=bite>1.22?Floor.DIRT:bite>.62?Floor.COARSE:Floor.KEEP;
        if(floor!=Floor.KEEP&&SulfurDressing.blob(seed^0xDEAD2L,blockX,blockZ,9)>.52) floor=Floor.GRAVEL;
        double draw=SubBiomes.roll(seed,blockX,blockZ,0xDEAD3L);
        // Standing plants thin out as the gas deepens, and stop entirely in the worst of it.
        double standing=Noise.clamp(.52*(1-dead)+.10,0,1);
        Plant plant=Plant.NONE;
        if(draw<standing*.55) plant=Plant.DRY_GRASS;
        else if(draw<standing*.78) plant=Plant.TALL_DRY_GRASS;
        else if(draw<standing) plant=Plant.DEAD_BUSH;
        return new Dressing(floor,plant);
    }
}
