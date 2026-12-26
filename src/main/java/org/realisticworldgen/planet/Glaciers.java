package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R270. Valley glaciers: a tongue of ice filling a mountain valley, fed from the snowfield above it and flowing down to
 *  where it melts.
 *
 *  THE CAUSE. A glacier is a mass balance and nothing else. Snow that survives the summer turns to firn and then to ice,
 *  the ice deforms under its own weight and flows downhill, and it stops where the year's melting has eaten everything
 *  the year's snowfall delivered. So the three things this needs are three the model already has, and {@link Glaciation}
 *  already reads two of them to cut the troughs the ice leaves behind:
 *  <ul>
 *  <li>COLD, on the column's own temperature, which carries the lapse rate: the equilibrium line is {@link #ELA} and
 *      ablation grows over the {@link #MELT_SPAN} above it. Height is not a separate clause -- a mountain is cold
 *      BECAUSE it is high, and reading the temperature rather than the elevation is what puts the ice near sea level in
 *      the polar ranges and only on the summits in the middle latitudes;</li>
 *  <li>SNOW, on moisture ({@link #SNOW_GONE} to {@link #SNOW_FULL}): a cold desert grows no glacier, which is why the
 *      driest polar ground on Earth is bare rock and why the ice is thickest on the wet windward ranges;</li>
 *  <li>SOMEWHERE TO FLOW, on relief ({@link #SOURCE_RELIEF}) and on the ice flux itself. The flux is accumulated down
 *      the finished height field exactly as {@link Glaciation} accumulates it -- ice routed the way water is, losing
 *      what melts on the way down -- so a tongue exists only where a real catchment of snow-bearing ground drains into
 *      one valley.</li>
 *  </ul>
 *  The chain of coarse cells a head's ice runs down is the CORRIDOR. Inside it the centreline is traced step by step
 *  down the ground the terrain actually has: every step descends, and the step chosen is the one that keeps the line on
 *  the valley floor, so a tongue lies in a real valley and flows downhill the whole way rather than being drawn across
 *  the country by a spline. The snout is found by the mass balance, marching the ice supply down that line and
 *  subtracting what melts off its surface at each column's own temperature, so a well-fed glacier reaches far below the
 *  snowline and a starved one hangs above it.
 *
 *  THE FORM. Across the flow the ice is a filled valley: a slightly domed surface between two margins, thickest where
 *  the valley is deep and the slope slack. Down the flow it is crevassed where it is pulled apart -- where the bed
 *  steepens the surface goes into extension and cracks ACROSS the line of flow, the cracks arcing round toward the
 *  margins where the ice drags on the rock -- and past {@link #SERAC_SLOPE} it breaks up altogether into the towers of
 *  an icefall. The crevasses are cut as open slots from the surface down, so falling into one is what happens; only in
 *  the accumulation zone are they drifted over, and there only in patches, so a snow bridge is a thing that gives out
 *  rather than a lid.
 *
 *  Its rock is CARRIED, not scattered. The flanks grind the valley walls, so the margins are dirty and a ridge of
 *  rubble stands along the trimline; where a tributary joins, the two inside flanks meet and run on down the middle of
 *  the trunk as a medial moraine, which is the dark stripe down a glacier's centre and the only honest way to draw one;
 *  and everything the ice has carried is dropped at the snout as a curved terminal ridge. Behind that ridge the ground
 *  the ice has lately left is scoured bare rock with erratic boulders standing on it -- boulders of the cirque's own
 *  rock, which is what makes an erratic erratic. Meltwater comes out of a cave at the snout and runs as a milky stream
 *  down to the nearest channel, lake or sea, so it joins the drainage the model already has rather than ending nowhere.
 *  Where the snout stands in the sea the front calves and rafts of ice float away from it.
 *
 *  Not terrain in the sampler's sense: the generator lays the ice after the surface pass, the biome source names it
 *  ({@link #claims}), and the report and census read the same answers. Siting is cheap -- the coarse flux field and a
 *  corridor per head -- and a tongue's centreline, crevasses, moraines, cave, stream and bergs are laid out on its
 *  first touch, as a patterned ground field's network is. */
public final class Glaciers {
    /** The equilibrium line, on the model's [-1,1] climate scale: warmer than this the year's snow does not survive.
     *  {@link Glaciation} routes its ice from the same value, and this is deliberately the same line. */
    public static final double ELA=-.28;
    /** How far past the equilibrium line ablation grows to its full rate. */
    public static final double MELT_SPAN=.42;
    /** How far ABOVE the equilibrium line the firn line stands: the winter's snow thins toward the snowline rather than
     *  stopping at it, and the firn line is where it no longer buries the year's ice, so bare grey ice, the debris in
     *  it and the moraines built out of that debris all begin a little higher up the tongue than the balance turns. */
    public static final double FIRN_MARGIN=.16;
    /** Moisture under which cold ground is a polar desert that grows no ice, and at which it is fully snow-fed. */
    public static final double SNOW_GONE=.14,SNOW_FULL=.46;
    /** Blocks over the sea a source cell stands, and the coarse relief that makes it a mountain rather than a plateau:
     *  an ice CAP over a flat cold lowland is not this requirement's subject. */
    public static final double SOURCE_ABOVE=45,SOURCE_RELIEF=26;
    /** Coarse ice flux at which a cell is feeding a real tongue rather than holding a snow patch. */
    public static final double SOURCE_FLUX=7;
    /** A tongue shorter than this is a snowfield; no corridor is followed further than the second. */
    public static final double MIN_LENGTH=140,MAX_LENGTH=4600;
    /** Spacing of the centreline's nodes, in blocks. */
    public static final double NODE=5;
    /** Least and greatest half width of the ice, and least and greatest thickness, in blocks. */
    public static final double HALF_MIN=7,HALF_MAX=125,THICK_MIN=5,THICK_MAX=62;
    /** How far past the ice margin the trimline reaches -- the lateral moraine and the ground the ice has lately left
     *  -- as a factor of the half width, and how far out the moraine RIDGE itself may be heaped. */
    public static final double TRIM=1.62,RIDGE_REACH=1.24;
    /** The surface slope past which the meltwater does not hold a channel. Over a pitch steeper than this it is a
     *  cascade down bare rock, and drawing it as a channel anyway plastered a vertical ribbon of water up a cliff face
     *  below one snout -- a waterfall painted on a wall, which is R168 as plainly as it comes. On such a column the bed
     *  is laid wet and floured and no water stands in it. */
    public static final double STREAM_SLOPE=.42;
    /** How far the meltwater is followed before it is given up on. Scaled with the model's own resolution and capped:
     *  on the largest preset a coarse cell is a kilometre across, so its rivers are that far apart, and a fixed three
     *  hundred blocks left a third of the tongues there with nowhere to send their water. */
    public static double streamReach(PlanetConfig config) {return Math.clamp(config.cellWidth()*1.25,280,900);}
    /** Surface slope at which the ice begins to crack across the flow, at which it is fully crevassed, and past which
     *  it breaks into the towers of an icefall. */
    public static final double CREVASSE_SLOPE=.052,CREVASSE_FULL=.20,SERAC_SLOPE=.38;
    /** How far the ground must rise off the line before it counts as the valley's wall, in blocks: the depth of a
     *  trough a glacier of this model's size fills. Measured at a rise of twenty-six the walls came out far too close
     *  in, and the ice was a thirty-block puddle in the floor of a hundred-and-twenty-block trough. */
    public static final double WALL_RISE=45;
    /** How far up its walls the ice fills the trough, as a share of {@link #WALL_RISE}: a valley glacier's surface
     *  stands most of the way up its valley, which is what "a tongue FILLING a mountain valley" means and what the
     *  trimline on the rock over it records. */
    public static final double FILL=.78;
    /** How wide a valley is taken to be when no wall is found within reach: open ground spreads ice into a lobe, but
     *  not into a slab a quarter of a kilometre across. */
    public static final double OPEN_HALF=58;
    /** How far the bed may climb back over the lowest ground the line has reached: the threshold at the lip of a rock
     *  basin, which is exactly what {@link Glaciation} leaves in a glacial trough. */
    public static final double OVERDEEPENING=7;
    /** The least gradient that will drive ice where the ice is MELTING -- below the firn line -- measured over
     *  {@link #STALL_NODES} nodes. Under it a wasting tongue spreads and stops rather than flowing on.
     *
     *  It is deliberately not applied above the firn line, and that distinction is the whole of this rule. A glacier
     *  whose every column still gains more snow than it loses is GROWING, and a growing glacier advances: it cannot
     *  stop for want of gradient, it stops when it has descended far enough to melt. Applying one slack-gradient test
     *  the whole way up made exactly that mistake, and the census caught it on the two largest presets, where a coarse
     *  cell is 341 and 1,024 blocks across and the block-scale ground between cells is correspondingly smooth: the
     *  trace stopped a median 68 m and 96 m ABOVE the end of its own corridor -- up to 217 m -- with ice still unspent
     *  and still above its firn line, on ground whose corridor goes on to be 0.31 to 0.43 warmer, far more than the
     *  0.11 to 0.18 those tongues needed to cross it. So 96% and 92% of their ice was firn, against 53-70% elsewhere:
     *  white domes with no bare ice, no blue ice and no moraine, because the ablation zone was never reached.
     *
     *  Above the firn line a far laxer test still ends a tongue on a genuinely flat cold plateau, which is an ice field
     *  and not this requirement's subject ({@link #STALL_FLAT} over {@link #STALL_LONG} nodes). */
    public static final double STALL_GRADE=.006;
    public static final int STALL_NODES=12;
    public static final double STALL_FLAT=.0015;
    public static final int STALL_LONG=40;
    /** How many times a tongue may fill what it is standing in and spill out of it before the line is given up on,
     *  and how far over the ground it is leaving the rim it leaves by may stand. */
    public static final int SPILLS=30;
    public static final double RIM=OVERDEEPENING;
    /** How much the ground either side of the line must rise, summed over the two sides at two widths, for the ice to
     *  be IN a valley -- scaled by the width of the tongue -- and how many nodes it may go without that before it ends.
     *
     *  This is the clause that makes it a VALLEY glacier and not an ice field, and leaving it out is what let a tongue
     *  snake three and a half kilometres across an open white plateau for eighty metres of fall -- R168 at the scale of
     *  a whole landform. Where the walls stop, the ice spreads into a sheet this requirement does not model, so the
     *  tongue ends there; a glacier that runs out of valley before it reaches its firn line is SHORT, which is what it
     *  should be, rather than white all the way to a toe it should never have had. */
    public static final double CONFINE_BAR=9;
    public static final int CONFINE_NODES=8;
    /** Mean spacing of the crevasses, in blocks; the field warps it locally by a good deal more than half. */
    public static final double CREVASSE_SPACING=12;
    /** How far in front of a tidewater snout the calved ice drifts, in blocks. */
    public static final double BERG_REACH=96;
    /** Tallest a moraine ridge stands over the ground it is heaped on, in blocks. */
    public static final double MORAINE_HEIGHT=7;
    /** Metres of ice a year that a column gains well above the equilibrium line and loses well below it, and the metres
     *  a year of accumulation a unit of coarse ice flux stands for. Ordinary values for a temperate valley glacier, and
     *  they are what fix how far below the snowline a tongue of a given catchment reaches. */
    /** How the ice thins as its discharge is spent. Below the node where a tongue carries the most, the discharge falls and the
     *  ice has to fall with it: at a steady speed the discharge is thickness times width, and the width already follows the
     *  discharge to the 0.4 ({@link #FULL_FLUX}), so the thickness follows it to the 0.6. A tongue's thickness used to follow the
     *  slope alone, so a well-fed tongue stayed forty blocks thick while its discharge fell to a twentieth and ended in a cliff. */
    public static final double THICK_WEDGE=.6;
    public static final double ACCUMULATION_RATE=2.2,MELT_RATE=6.5,FEED_RATE=1.6;
    /** The most accumulation basin, in square metres, that one head is credited with. A coarse cell is 64 m across on
     *  the smallest preset and 1,024 on the largest, so an uncapped catchment would make a tongue's length a function of
     *  the model's own resolution rather than of the mountain it is on. The cap is a large alpine basin, and under it
     *  the spectrum is the catchments' own. */
    public static final double CATCHMENT_CAP=1.25e6;
    /** The most ground, in square metres, a tongue may cover while it is still ABOVE its own firn line.
     *
     *  One number, the same on every preset, and that is the point of it: measured against the tongue's own catchment
     *  it did nothing on the two largest presets, because a coarse cell there is a quarter and a whole square kilometre
     *  and every catchment sits at {@link #CATCHMENT_CAP}. Such a tongue has no ablation zone, so nothing in the mass
     *  balance ends it; in steady state the accumulation area must balance an ablation area it does not have, so what
     *  it can cover is bounded outright. A glacier that cannot get below its firn line is then SHORT, which is what it
     *  should be, instead of white from head to toe. */
    public static final double UNBALANCED_AREA=7.5e4;
    /** The discharge, in cubic metres a year, at which a tongue is as wide as this model lets one be: what a capped
     *  catchment delivers. Every tongue on every preset is measured against this one number, so a small glacier is
     *  SMALLER than a big one rather than a scaled copy of it. */
    public static final double FULL_FLUX=CATCHMENT_CAP*FEED_RATE;
    /** Thickness, in blocks, of ice on a surface slope of 1: a glacier holds what the slope will not carry away, so its
     *  thickness follows the slope and NOT the discharge -- which is why a steep tongue is thin and a slack one swells,
     *  and why the first draft, with thickness read off the discharge, gave every small glacier a two-block skin. */
    public static final double THICK_SCALE=5.5;
    /** Spacing of the bins a tongue's BOX is registered in. Wide on purpose: a tongue's box is a kilometre across on
     *  the largest preset, and at 64 blocks the seven hundred of them filled five million bins between them. */
    static final int BIN=256,NODE_BIN=16;
    private static final long SALT=0x61AC_1E45L;

    /** One traced ice stream. {@code trunk} is the tongue this one flows into (-1 when it is a trunk itself) and
     *  {@code junction} the coarse cell where it met it; {@code feed} the ice supply its catchment delivers, in cubic
     *  metres of a year's accumulation; {@code chain} the coarse cells its corridor runs down; {@code erratic} the rock
     *  of its own cirque, which is what its boulders down on the foreland are made of. */
    public record Tongue(int id,int trunk,int junction,int face,double headX,double headZ,double feed,double corridor,
                         int[] chain,long seed,int minX,int minZ,int maxX,int maxZ,boolean tidewater,
                         Lithology.Unit erratic) {
        public boolean tributary() {return trunk>=0;}
    }
    /** A tributary's mark on its trunk: the node it joins at and which side of the trunk its debris runs down from
     *  there on, as a share of the half width. That stripe is the medial moraine. */
    public record Septum(int node,double side) {}
    /** The cave the meltwater comes out of at the snout: an axis running up-glacier from the portal, {@code length}
     *  blocks into the ice and {@code out} blocks back down it to the ice front, where it opens. */
    public record Cave(double x,double z,double dirX,double dirZ,double length,double out,double half,double height,int floor) {}
    /** One raft of ice calved off a tidewater front. */
    public record Berg(double x,double z,double radius,double top,double draft,long seed) {}

    /** What stopped a tongue: the mass balance ate the last of its ice, it reached the sea, it ran out of slope, it
     *  ran into a hollow with no way down, it ran out of VALLEY, it covered all the ground its own
     *  catchment can feed, or it ran to the length this model will follow one. */
    public enum End {MELTED,SEA,STALLED,PIT,CAP,BOX,UNCONFINED,SUPPLY}
    /** What part of a glacier a column is. */
    public enum Part {
        /** The ice itself: walkable, crevassed, dirty at the margins and down a medial stripe. */
        ICE,
        /** A ridge of rubble along the trimline or curved round the snout. */
        MORAINE,
        /** Bare scoured rock the ice has lately left, with erratic boulders standing on it. */
        FORELAND,
        /** The braided milky flat below the snout. */
        OUTWASH,
        /** The meltwater's own channel, down to the drainage it joins. */
        STREAM,
        /** Floating ice off a calving front. */
        BERG
    }
    /** What a glacier puts at a block. */
    public enum Material {NONE,FIRN,DIRTY_ICE,PACKED_ICE,BLUE_ICE,RUBBLE,ERRATIC,FLOUR,WATER,AIR}

    /** The glacier's answer for one column. {@code surface} is the top of what it lays (the ice, a ridge, the outwash),
     *  {@code floor} the ground under it; {@code along} how far down the line the column stands and {@code across} how
     *  far off it, both in blocks; {@code t} that across distance as a share of the half width; {@code crevasse} how
     *  deep the slot cut here is, 0 for none; {@code debris} how much rock the surface ice carries. */
    public record At(Tongue tongue,Part part,double surface,double floor,double along,double across,double t,
                     double thickness,double crevasse,boolean bridged,boolean firn,double debris,boolean medial,
                     double water,Berg berg) {}

    private final PlanetModel model;
    private final List<Tongue> tongues;
    private final Map<Long,int[]> bins;
    private record Image(int dx,int dz) {}
    private static final Image[] NO_IMAGES={};
    private final Image[] repeats;
    private final int extent;
    private final int sourceCells,heads;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static Glaciers of(PlanetModel model) {return model.glaciers();}

    Glaciers(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;
        int count=grid.count,sea=config.seaLevel();
        double cw=config.cellWidth();
        // ---- the ice field, over the FINISHED height: Glaciation's own recipe, read again for what the planet ended
        // up with rather than for what it was before the troughs were cut. ----
        float[] accumulation=new float[count];int sources=0;
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea) continue;
            double cold=Noise.clamp((ELA-temperature(model,i))/.40,0,1);
            double snow=Noise.clamp((model.moisture(i)-SNOW_GONE)/(SNOW_FULL-SNOW_GONE),0,1);
            accumulation[i]=(float)(cold*snow);
            if(accumulation[i]>.12) sources++;
        }
        sourceCells=sources;
        Integer[] order=new Integer[count];
        for(int i=0;i<count;i++) order[i]=i;
        Arrays.sort(order,Comparator.<Integer>comparingDouble(i->model.height(i)).reversed().thenComparingInt(i->i));
        float[] flux=accumulation.clone();
        int[] downhill=new int[count];Arrays.fill(downhill,-1);
        for(int i:order) {
            if(flux[i]<=0) continue;
            int lowest=-1;double drop=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(i,dx,dz);if(to==i) continue;
                double fall=(model.height(i)-model.height(to))/Math.hypot(dx,dz);
                if(fall>drop) {drop=fall;lowest=to;}
            }
            downhill[i]=lowest;
            if(lowest>=0&&model.height(lowest)>sea) {
                double survival=Noise.clamp((ELA+MELT_SPAN-temperature(model,lowest))/MELT_SPAN,0,1);
                flux[lowest]+=(float)(flux[i]*survival);
            }
        }
        // ---- the heads: a cell fed enough to be a glacier whose own feeders are not ----
        var candidates=new ArrayList<int[]>();
        for(int i=0;i<count;i++) {
            if(flux[i]<SOURCE_FLUX||potential(model,i)<=0) continue;
            boolean fed=false;
            for(int dz=-1;dz<=1&&!fed;dz++) for(int dx=-1;dx<=1&&!fed;dx++) {
                int from=grid.neighbor(i,dx,dz);
                if(from!=i&&downhill[from]==i&&flux[from]>=SOURCE_FLUX) fed=true;
            }
            if(!fed) candidates.add(new int[]{i,(int)(flux[i]*64)});
        }
        heads=candidates.size();
        candidates.sort(Comparator.<int[]>comparingInt((int[] c)->c[1]).reversed().thenComparingInt(c->c[0]));
        int[] owner=new int[count];Arrays.fill(owner,-1);
        // A tongue stays in the coordinates of its trace. Only boxes extending
        // beyond the primary tile can contribute ice back across a wrapped edge.
        int margin=(int)Math.ceil(Math.min(cw*.6,380)+HALF_MAX*TRIM+streamReach(config)+32);
        int s=config.side();
        extent=s/2+margin;
        repeats=config.topology()!=PlanetConfig.Topology.WRAPPED?NO_IMAGES:new Image[]{
                new Image(s,0),new Image(-s,0),new Image(0,s),new Image(0,-s),
                new Image(s,s),new Image(s,-s),new Image(-s,s),new Image(-s,-s)};
        var placed=new ArrayList<Tongue>();
        int[] rejected=new int[3];// 0 no valley long enough, 1 crossing a face edge, 2 no fall
        for(var candidate:candidates) {
            int head=candidate[0];
            if(owner[head]>=0) continue;
            var chain=new ArrayList<Integer>();
            int at=head,trunk=-1,junction=-1;boolean tidewater=false;
            double run=0;
            while(at>=0) {
                if(owner[at]>=0) {trunk=owner[at];junction=at;break;}
                chain.add(at);
                if(model.height(at)<=sea) {tidewater=true;break;}
                if(temperature(model,at)>ELA+MELT_SPAN*1.7) break;
                if(run>=MAX_LENGTH) break;
                int to=downhill[at];
                if(to<0||model.height(to)>model.height(at)) break;
                run+=cw;at=to;
            }
            if(chain.size()<2||run+cw<MIN_LENGTH) {rejected[0]++;continue;}
            // A corridor that leaves the face is refused outright: a tongue is one continuous body of ice and cannot be
            // folded round a cube edge.
            int face=grid.face(head);boolean edge=false;
            for(int c:chain) if(grid.face(c)!=face) edge=true;
            if(edge) {rejected[1]++;continue;}
            int lastCell=chain.get(chain.size()-1);
            if(model.height(head)-model.height(lastCell)<26&&!tidewater) {rejected[2]++;continue;}
            double[] top=grid.block(face,grid.x(head),grid.z(head));
            int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
            for(int c:chain) {
                double[] p=grid.block(face,grid.x(c),grid.z(c));
                minX=(int)Math.min(minX,Math.floor(p[0]));maxX=(int)Math.max(maxX,Math.ceil(p[0]));
                minZ=(int)Math.min(minZ,Math.floor(p[1]));maxZ=(int)Math.max(maxZ,Math.ceil(p[1]));
            }
            // The corridor's own cells are already in the box, so the margin only has to hold what reaches past them:
            // the trace's wander off the cell centres, the ice's own width and trimline, and the meltwater.
            minX-=margin;maxX+=margin;minZ-=margin;maxZ+=margin;
            long seed=Noise.mix(model.seed^SALT^((long)head*0x9E3779B97F4A7C15L));
            int[] cells=new int[chain.size()];
            for(int k=0;k<cells.length;k++) cells[k]=chain.get(k);
            // The feed: what the catchment delivers to the head, as cubic metres of a year's accumulation. A cell's
            // flux is its share of the snow-bearing ground draining into it, so multiplying by the cell's own area is
            // what turns a number on a graph into an ice supply that can be spent down the line.
            double feed=Math.min(flux[head]*cw*cw,CATCHMENT_CAP)*FEED_RATE;
            var tongue=new Tongue(placed.size(),trunk,junction,face,top[0],top[1],feed,Math.max(run,cw),cells,seed,
                    minX,minZ,maxX,maxZ,tidewater,erratic(model,head));
            for(int c:chain) if(owner[c]<0) owner[c]=trunk>=0?trunk:tongue.id();
            placed.add(tongue);
        }
        tongues=List.copyOf(placed);
        var building=new HashMap<Long,List<Integer>>();
        for(var t:tongues)
            for(int bz=Math.floorDiv(t.minZ(),BIN);bz<=Math.floorDiv(t.maxZ(),BIN);bz++)
                for(int bx=Math.floorDiv(t.minX(),BIN);bx<=Math.floorDiv(t.maxX(),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(t.id());
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        long trunks=tongues.stream().filter(t->!t.tributary()).count();
        census=String.format(Locale.ROOT,"%d glaciers (%d trunks, %d tributaries) from %d heads over %d snow-fed cells; "
                        +"heads refused: %d with no valley long enough, %d crossing a face edge, %d with no fall",
                tongues.size(),trunks,tongues.size()-trunks,heads,sourceCells,rejected[0],rejected[1],rejected[2]);
    }

    /** A coarse cell's temperature, with the lapse the stored field could not hold.
     *
     *  Two corrections, both found on the renders. The stored field ALREADY carries the lapse rate down to the cell's
     *  own ground, so lapsing it again made every summit look far colder than its own columns do. But it is also
     *  CLAMPED to [-1,1], and the lapse spans more than that across the terrain range ({@link PlanetModel#lapseClipped}),
     *  so on exactly the high ground a glacier sits on it saturates: a tongue could descend two hundred metres and read
     *  the same temperature at its snout as at its head, which left every tongue above its own firn line, white from
     *  end to end, with no bare ice, no moraine and nothing melting. Adding back the clipped residual restores the
     *  lapse where it was lost and changes nothing anywhere else. */
    public static double temperature(PlanetModel model,int cell) {
        double base=model.baseTemperature(cell);
        return model.temperature(cell)+(base-Noise.clamp(base,-1,1));
    }
    /** The same correction at a column, which has to be built the other way round. A column's own base is rarely
     *  clipped even where its CELL's is, so adding the column's residual corrects nothing: the value that saturated is
     *  the cell's, and it is the cell's stored value the sampler interpolated. So the column's temperature is rebuilt
     *  from its own unclipped lapse plus the warmth the ocean put on the cell over it -- exactly the two terms
     *  {@link PlanetModel#deriveClimate} adds, with nothing clamped in between. */
    public static double temperature(PlanetModel model,double blockX,double blockZ,double height) {
        var at=model.grid.facePoint(blockX,blockZ);
        int cell=model.grid.cellAt(blockX,blockZ);
        double base=model.baseTemperature(cell);
        double warmth=model.temperature(cell)-Noise.clamp(base,-1,1);
        return model.regionalTemperature(at.face(),at.u(),at.v())
                -Math.max(0,height-model.config.seaLevel())*PlanetModel.LAPSE_PER_METRE+warmth;
    }
    /** How strongly a coarse cell is a glacier's SOURCE, 0..1: cold enough for the snow to last the year, wet enough
     *  for there to be snow, standing over the sea, and with a valley under it to flow down. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        if(model.height(cell)<=sea+SOURCE_ABOVE) return 0;
        double cold=Noise.smooth(Noise.clamp((ELA-temperature(model,cell))/.30,0,1));
        if(cold<=0) return 0;
        double snow=Noise.smooth(Noise.clamp((model.moisture(cell)-SNOW_GONE)/(SNOW_FULL-SNOW_GONE),0,1));
        if(snow<=0) return 0;
        double relief=Noise.smooth(Noise.clamp((model.relief(cell)-SOURCE_RELIEF)/(SOURCE_RELIEF*2.4),0,1));
        if(relief<=0) return 0;
        return cold*snow*relief;
    }
    /** The rock of a cirque: what the ice quarries out of its own headwall and carries down to the foreland, where a
     *  boulder of it standing on another country's ground is an erratic. */
    static Lithology.Unit erratic(PlanetModel model,int cell) {
        var grid=model.grid;
        return model.lithology.profile(cell,grid.face(cell),grid.u(cell),grid.v(cell)).at(model.height(cell)-14);
    }
    /** How wide a tongue carrying this much ice is, as a half width in blocks, before the valley narrows it. */
    public static double reach(double flux) {
        return HALF_MIN+(HALF_MAX-HALF_MIN)*Math.pow(Noise.clamp(flux/FULL_FLUX,0,1),.42);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Tongue> tongues() {return tongues;}
    public int heads() {return heads;}
    /** Coarse cells with any accumulation at all: nought where a preset has no cold, snow-fed ground. */
    public int sourceCells() {return sourceCells;}
    public String census() {return census;}
    public PlanetModel model() {return model;}

    /** A tongue's layout, built on its first touch. */
    public Layout layout(Tongue t) {return layouts.computeIfAbsent(t.id(),id->new Layout(this,tongues.get(id)));}
    public Layout layout(int id) {return layout(tongues.get(id));}

    /** Whether any tongue can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(tongues.isEmpty()) return false;
        if(localTouches(minX,minZ)) return true;
        for(var image:repeats) {
            int x=minX+image.dx,z=minZ+image.dz;
            if(x<=extent&&x+15>=-extent&&z<=extent&&z+15>=-extent&&localTouches(x,z)) return true;
        }
        return false;
    }
    private boolean localTouches(int minX,int minZ) {
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }
    /** Every tongue whose box covers the block rectangle, inclusive. */
    public List<Tongue> near(int minX,int minZ,int maxX,int maxZ) {
        if(tongues.isEmpty()) return List.of();
        var local=localNear(minX,minZ,maxX,maxZ);
        LinkedHashSet<Tongue> all=null;
        for(var image:repeats) {
            int x=minX+image.dx,z=minZ+image.dz,right=maxX+image.dx,bottom=maxZ+image.dz;
            if(x>extent||right < -extent||z>extent||bottom < -extent) continue;
            var more=localNear(x,z,right,bottom);
            if(more.isEmpty()) continue;
            if(all==null) all=new LinkedHashSet<>(local);
            all.addAll(more);
        }
        return all==null?local:List.copyOf(all);
    }
    private List<Tongue> localNear(int minX,int minZ,int maxX,int maxZ) {
        var seen=new HashSet<Integer>();List<Tongue> found=null;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(maxZ,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(maxX,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    var t=tongues.get(id);
                    if(t.maxX()>=minX&&t.minX()<=maxX&&t.maxZ()>=minZ&&t.minZ()<=maxZ) {
                        if(found==null) found=new ArrayList<>();
                        found.add(t);
                    }
                }
            }
        return found==null?List.of():found;
    }

    private record Held(long key,At at) {}
    private final Held[] recent=new Held[1<<15];
    /** The glacier's answer at a column, or null where no tongue takes it. Racy direct-mapped memo, as the fairy
     *  chimneys' and the patterned ground's are: every entry is a pure function of its column, so a lost or repeated
     *  computation changes no answer. */
    public At at(int blockX,int blockZ) {
        if(tongues.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held==null||held.key()!=k) {
            At best=localAt(blockX,blockZ);
            // Keep every existing claim. Extend only land-based valley ice.
            // Sea columns belong to the shelf, including its tidal cracks.
            if(best==null) for(var image:repeats) {
                int x=blockX+image.dx,z=blockZ+image.dz;
                if(x < -extent||x>extent||z < -extent||z>extent) continue;
                var a=localAt(x,z);
                if(a!=null&&a.part()==Part.ICE&&a.floor()>model.config.seaLevel()
                        &&(best==null||rank(a)>rank(best))) best=a;
            }
            recent[slot]=held=new Held(k,best);
        }
        return held.at();
    }
    private At localAt(int x,int z) {
        int[] ids=bins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
        if(ids==null) return null;
        At best=null;
        for(int id:ids) {
            var t=tongues.get(id);
            if(x<t.minX()||x>t.maxX()||z<t.minZ()||z>t.maxZ()) continue;
            var a=layout(t).at(x,z);
            if(a!=null&&(best==null||rank(a)>rank(best))) best=a;
        }
        return best;
    }
    /** Which answer a column keeps where two tongues' margins overlap: the ice before the ground it has left, and the
     *  nearer centreline before the further. */
    private static double rank(At a) {
        return switch(a.part()) {case ICE->3000;case BERG->2400;case STREAM->1800;case MORAINE->1200;case OUTWASH->600;
            default->0;}-a.t();
    }

    /** The biome claim at a block (a quart's centre): from a little under the ground to the air over the ice. */
    public boolean claims(int blockX,int y,int blockZ) {
        var a=at(blockX,blockZ);
        if(a==null) return false;
        double low=Math.min(a.floor(),a.surface()),high=Math.max(a.floor(),a.surface());
        return y>=low-8&&y<=high+10;
    }

    /** Ground and climate along a trace, read at two-block granularity and remembered: the trace reads the same handful
     *  of columns over and over as it feels its way down the valley, and a column is not cheap. */
    static final class Floors {
        private final PlanetModel model;
        private final Map<Long,PlanetModel.Sample> cache=new HashMap<>();
        Floors(PlanetModel model) {this.model=model;}
        PlanetModel.Sample sample(double x,double z) {
            int bx=(int)Math.floor(x/2)*2,bz=(int)Math.floor(z/2)*2;
            long k=(long)bx<<32^(bz&0xFFFFFFFFL);
            var s=cache.get(k);
            if(s==null) {
                s=model.column(bx,bz);
                if(cache.size()>400_000) cache.clear();
                cache.put(k,s);
            }
            return s;
        }
        double at(double x,double z) {return sample(x,z).height();}
        double temperature(double x,double z) {return Glaciers.temperature(model,x,z,sample(x,z).height());}
    }

    // ---------------------------------------------------------------------------------------------------------------
    /** A tongue's layout, built on its first touch: the centreline traced down the valley the terrain has, the ice over
     *  it, the moraines and foreland round it, the cave and stream at its snout and the bergs off its front. */
    public static final class Layout {
        public final Glaciers owner;
        public final PlanetModel model;
        public final Tongue tongue;
        /** The centreline, {@link Glaciers#NODE} blocks apart. */
        public double[] px,pz;
        /** Per node: the valley floor under the ice, the ice surface over it, the half width, the surface slope, the
         *  ice supply still unspent, how crevassed the ice is and how far it has broken into seracs. */
        public float[] floor,surface,half,slope,flux,crevasse,serac;
        /** The node the FIRN LINE crosses: above it the year's snow buries the ice, below it the ice is bare, grey with
         *  what it carries, and building moraines out of it. */
        public final int ela;
        public final List<Septum> septa;
        public final Cave cave;
        public final List<Berg> bergs;
        /** The meltwater's route from the cave mouth, and what it reached. */
        public final double[] streamX,streamZ;
        public final String joined;
        public final double length,fall;
        /** What the trace knew when it stopped, for the census to read: the temperature at the head and at the snout
         *  against the firn line, the ice supply still unspent there, and how much further and warmer the CORRIDOR went
         *  than the trace did. The point of it is to tell a tongue that genuinely cannot reach its firn line from one
         *  the trace abandoned before it got there. */
        public record Diagnosis(double headT,double snoutT,double firnT,double supplyLeft,double corridorT,
                                double corridorDrop,double snoutFloor) {}
        public final Diagnosis diagnosis;
        /** Whether what was traced is a glacier at all. A head is sited from the coarse flux field, which knows nothing
         *  about the valley under it; where the trace finds no fall, or the ice comes out a skin a few blocks thick,
         *  there is no glacier and the tongue takes no ground -- rather than leaving a patch of ice nobody would call
         *  one. The census counts them, which is how R202's "must occur" is kept honest. */
        public final boolean valid;
        /** What stopped the tongue. */
        public final End ending;
        public final String summary;
        private final Map<Long,int[]> nodeBins=new HashMap<>();
        private final int sea;
        private int nodes;

        Layout(Glaciers owner,Tongue t) {
            this.owner=owner;this.tongue=t;this.model=owner.model;sea=model.config.seaLevel();
            var grid=model.grid;double cw=model.config.cellWidth();
            var floors=new Floors(model);
            int n=t.chain().length;
            double[] gx=new double[n],gz=new double[n];
            for(int k=0;k<n;k++) {
                double[] p=grid.block(t.face(),grid.x(t.chain()[k]),grid.z(t.chain()[k]));
                gx[k]=p[0];gz[k]=p[1];
            }
            // ---- the head: from the corridor's first cell, walk UP the valley to the foot of the cirque's back wall,
            // which is where the ice starts. Not the lowest ground in the cell: the first draft took that, and a
            // hollow's own floor has no step down out of it, so nine tongues in ten were one node long. ----
            double hx=t.headX(),hz=t.headZ();
            {
                double ux=n>1?gx[0]-gx[1]:-1,uz=n>1?gz[0]-gz[1]:0,ul=Math.hypot(ux,uz);
                if(ul<1e-6) {ux=-1;uz=0;} else {ux/=ul;uz/=ul;}
                double here=floors.at(hx,hz);
                for(int step=0;step<8;step++) {
                    double bestRise=0,bx=0,bz=0,bf=0;
                    for(int a=-4;a<=4;a++) {
                        double turn=a*Math.PI/14,c=Math.cos(turn),sn=Math.sin(turn);
                        double vx=ux*c-uz*sn,vz=ux*sn+uz*c;
                        double qx=hx+vx*NODE,qz=hz+vz*NODE,f=floors.at(qx,qz);
                        double rise=f-here;
                        // Up the valley, not up the headwall: a step of more than four blocks is the wall itself.
                        if(rise<=.05||rise>4.5) continue;
                        if(Math.hypot(qx-t.headX(),qz-t.headZ())>cw*.6) continue;
                        if(rise>bestRise) {bestRise=rise;bx=qx;bz=qz;bf=f;}
                    }
                    if(bestRise<=0) break;
                    hx=bx;hz=bz;here=bf;
                }
            }
            // ---- the trace: down the valley the terrain has, every step lower than the last ----
            var xs=new ArrayList<Double>();var zs=new ArrayList<Double>();var fs=new ArrayList<Double>();
            double cx=hx,cz=hz;
            double dirX=n>1?gx[1]-gx[0]:1,dirZ=n>1?gz[1]-gz[0]:0,dl=Math.hypot(dirX,dirZ);
            if(dl<1e-6) {dirX=1;dirZ=0;} else {dirX/=dl;dirZ/=dl;}
            double current=floors.at(cx,cz),deepest=current;
            xs.add(cx);zs.add(cz);fs.add(current);
            int guide=0;double run=0;int spills=0;int wall=0;End ending=End.CAP;
            double[] walls=new double[CONFINE_NODES];
            // The walls are looked for at the scale of the ICE, not at a fixed fourteen and thirty blocks. On the
            // largest presets a tongue is 116 to 215 blocks wide, so a fixed probe measured the roughness INSIDE the
            // glacier and called it a valley; the real walls are out where the ice ends.
            // The valley is looked for at the scale of the ICE and on BOTH sides. A plateau has rises on it, and at a
            // fixed fourteen and thirty blocks a tongue 116 to 215 wide was measuring its own roughness and calling
            // that a valley; a rise on one side only is a hillside, which ice runs down rather than along.
            // The bar rises with the WIDTH of the ice. A plateau has rises on it, and the wider the tongue the more
            // relief it needs round it before what it is lying in is a valley rather than its own roughness: at one
            // fixed bar the widest tongues, which are the biggest presets', passed on ground that confines nothing.
            double confineBar=CONFINE_BAR*(.6+.8*Math.max(30,reach(tongue.feed()))/HALF_MAX);
            while(run<MAX_LENGTH) {
                while(guide<n-1&&(gx[guide]-cx)*dirX+(gz[guide]-cz)*dirZ<cw*.15) guide++;
                double aimX=dirX,aimZ=dirZ;
                // Past the last cell of the corridor there is nothing left to aim at, and aiming at it anyway turned
                // the line round and walked it back up its own valley: from there the ice keeps its heading and the
                // ground alone decides where it goes.
                if((gx[guide]-cx)*dirX+(gz[guide]-cz)*dirZ>cw*.05) {
                    double aim=Math.hypot(gx[guide]-cx,gz[guide]-cz);
                    if(aim>1e-6) {aimX=(gx[guide]-cx)/aim;aimZ=(gz[guide]-cz)/aim;}
                }
                double bestScore=Double.NEGATIVE_INFINITY,nx=0,nz=0,nf=0,nc=0;
                for(int pass=0;pass<2&&bestScore==Double.NEGATIVE_INFINITY;pass++) {
                    double span=pass==0?Math.toRadians(62):Math.toRadians(120);
                    int steps=pass==0?13:25;
                    for(int a=0;a<steps;a++) {
                        double turn=-span+2*span*a/(steps-1.0);
                        double c=Math.cos(turn),s=Math.sin(turn);
                        double ux=dirX*c-dirZ*s,uz=dirX*s+dirZ*c;
                        double qx=cx+ux*NODE,qz=cz+uz*NODE,f=floors.at(qx,qz);
                        // The BED may rise: a glacier crosses the threshold of every rock basin it has gouged, which
                        // is the one thing Glaciation's over-deepening guarantees will be in its way. What may not
                        // rise is the run as a whole, so a step is allowed only while the line stays within an
                        // over-deepening's depth of the lowest ground it has reached, and the ice surface over it is
                        // forced to fall the whole way regardless.
                        if(f>deepest+OVERDEEPENING||f>current+OVERDEEPENING) continue;
                        // Judged three steps out and not one. A single step is decided by whatever bump is five blocks
                        // away, and that walked the line into the first tight gully beside the valley and stalled it
                        // there: half the tongues were under two hundred and fifty metres long.
                        double ahead=floors.at(cx+ux*NODE*3,cz+uz*NODE*3);
                        double descent=(current-Math.min(f,ahead))/(NODE*3);
                        // How far the ground rises to either side: a glacier is IN a valley, and this is what keeps
                        // the line off the open hillside it would otherwise slide down. Weighted lightly, because a
                        // heavier hand on it preferred a gully's walls to a trough's floor.
                        double confine=0;
                        for(double w:new double[]{14,30}) {
                            double lf=floors.at(qx-uz*w,qz+ux*w),rf=floors.at(qx+uz*w,qz-ux*w);
                            confine+=Math.min(26,Math.max(0,lf-f))+Math.min(26,Math.max(0,rf-f));
                        }
                        // Descent past a hillside's own slope earns nothing more: without that cap the line left the
                        // valley floor and took the steepest plunge it could find, and came out with more fall in it
                        // than it had length.
                        double score=Math.min(descent,.30)*26+confine*.030+(ux*aimX+uz*aimZ)*3.4-Math.abs(turn)*1.1;
                        if(score>bestScore) {bestScore=score;nx=qx;nz=qz;nf=f;nc=confine;}
                    }
                }
                if(bestScore==Double.NEGATIVE_INFINITY) {
                    // A hollow. Ice FILLS a hollow and spills out of the lowest point of its rim, exactly as the
                    // meltwater below the snout does, so before giving up the line looks further out for a way on.
                    double[] spill=spill(floors,cx,cz,current,deepest,aimX,aimZ);
                    if(spill!=null&&spills++<SPILLS) {
                        double sdx=spill[0]-cx,sdz=spill[1]-cz,sl=Math.hypot(sdx,sdz);
                        dirX=sdx/sl;dirZ=sdz/sl;
                        cx=spill[0];cz=spill[1];current=spill[2];deepest=Math.min(deepest,current);
                        run+=sl;xs.add(cx);zs.add(cz);fs.add(current);
                        continue;
                    }
                    ending=End.PIT;break;
                }
                double ndx=nx-cx,ndz=nz-cz,nl=Math.hypot(ndx,ndz);
                dirX=dirX*.45+ndx/nl*.55;dirZ=dirZ*.45+ndz/nl*.55;
                double dn=Math.hypot(dirX,dirZ);dirX/=dn;dirZ/=dn;
                cx=nx;cz=nz;current=nf;deepest=Math.min(deepest,nf);run+=NODE;
                xs.add(cx);zs.add(cz);fs.add(current);
                // Out of valley: the walls the step was chosen against have died away, so what is ahead is a sheet and
                // not a tongue. Read off the step that was actually taken, so it costs nothing.
                walls[wall++%CONFINE_NODES]=nc;
                if(wall>=CONFINE_NODES) {
                    double mean=0;for(double w:walls) mean+=w;
                    if(mean/CONFINE_NODES<confineBar) {ending=End.UNCONFINED;break;}
                }
                if(nf<=sea) {ending=End.SEA;break;}// the ice has reached the water
                if(cx<t.minX()+8||cx>t.maxX()-8||cz<t.minZ()+8||cz>t.maxZ()-8) {ending=End.BOX;break;}
                // Out of slope. Which test applies depends on whether this column is LOSING ice: a wasting tongue
                // stops where the gradient no longer drives it, a growing one goes on until it has descended far
                // enough to waste.
                boolean wasting=floors.temperature(cx,cz)>ELA-FIRN_MARGIN;
                int window=wasting?STALL_NODES:STALL_LONG;
                double grade=wasting?STALL_GRADE:STALL_FLAT;
                int back=xs.size()-1-window;
                if(back>=0&&fs.get(back)-current<grade*window*NODE) {
                    // Out of slope HERE is not out of slope altogether: the corridor this tongue is following may go on
                    // down, and on the largest presets it did -- the trace stopped a median 46 to 92 m over the end of
                    // its own corridor. So a stall, like a hollow, is first answered by looking further out for the way
                    // on, and only ends the tongue when there is none.
                    double[] spill=spill(floors,cx,cz,current,deepest,aimX,aimZ);
                    if(spill!=null&&spills++<SPILLS) {
                        double sdx=spill[0]-cx,sdz=spill[1]-cz,sl=Math.hypot(sdx,sdz);
                        dirX=sdx/sl;dirZ=sdz/sl;
                        cx=spill[0];cz=spill[1];current=spill[2];deepest=Math.min(deepest,current);
                        run+=sl;xs.add(cx);zs.add(cz);fs.add(current);
                        continue;
                    }
                    ending=End.STALLED;break;
                }
                if(run>=MAX_LENGTH-NODE) ending=End.CAP;
            }
            int count=xs.size();
            double[] x0=new double[count],z0=new double[count];float[] f0=new float[count];
            for(int i=0;i<count;i++) {x0[i]=xs.get(i);z0[i]=zs.get(i);f0[i]=fs.get(i).floatValue();}
            // ---- across the flow: how wide the valley is, and so how wide the ice may be ----
            float[] w0=new float[count];
            for(int i=0;i<count;i+=2) {
                double[] d=heading(x0,z0,i);
                double lw=wall(floors,x0[i],z0[i],-d[1],d[0],f0[i]),rw=wall(floors,x0[i],z0[i],d[1],-d[0],f0[i]);
                w0[i]=(float)((lw+rw)*.5);
            }
            for(int i=1;i<count;i+=2) w0[i]=i+1<count?(w0[i-1]+w0[i+1])*.5f:w0[i-1];
            smooth(w0,2);
            // ---- down the flow: the mass balance, which is what decides where the ice ends ----
            // The width the balance is struck over is the ice's own, not the valley's, and the ice's width follows the
            // supply it is carrying, so the two are solved together as the march goes down: a well-fed tongue is wide
            // and loses a great deal to melting, a starved one is a ribbon and loses little.
            float[] q0=new float[count];
            double supply=tongue.feed(),covered=0,peak=supply;int last=0,elaNode=-1;
            for(int i=0;i<count;i++) {
                double temperature=floors.temperature(x0[i],z0[i]);
                double width=2*Math.min(w0[i],reach(supply));
                // Ablation keeps growing with the warmth: melt is proportional to the degrees above the equilibrium line,
                // and MELT_SPAN only says how far that is one MELT_RATE. It was clamped at one, so a tongue 0.65 over its
                // line lost no more a metre than one 0.42 over it, and a well-fed one went on at a constant rate through
                // jungle and savanna, forty blocks thick, until its supply ran out (MEDIUM's tongue 3: 1,165 m, snout at +0.39).
                double melt=Math.max(0,(temperature-ELA)/MELT_SPAN);
                double balance=melt>0?-melt*MELT_RATE:Noise.clamp((ELA-temperature)/.22,0,1)*ACCUMULATION_RATE;
                supply+=balance*width*NODE;
                // THE SAME SURVIVAL THE TONGUE WAS SITED WITH. The coarse routing that found this tongue passes ice from cell to
                // cell with the fraction (ELA + MELT_SPAN - T) / MELT_SPAN of it, nought at +0.14 where melting has eaten all
                // supply. This march refines that routing, so it cannot carry more ice at a node than the greatest it has
                // carried times that same fraction: the two scales then agree on where ice can be, the discharge falls to
                // nothing AS the temperature reaches the line (and the thickness with it, see THICK_WEDGE) instead of running
                // on at a constant rate through ground the coarse model calls ice-free -- MEDIUM's tongue 3 reached +0.39,
                // forty blocks thick, in savanna and jungle.
                peak=Math.max(peak,supply);
                supply=Math.min(supply,peak*Noise.clamp((ELA+MELT_SPAN-temperature)/MELT_SPAN,0,1));
                if(temperature>ELA-FIRN_MARGIN&&elaNode<0) elaNode=i;
                q0[i]=(float)Math.max(0,supply);
                last=i;
                covered+=width*NODE;
                // CONTINUITY. A tongue that has not yet reached its firn line has nothing melting to end it, and
                // without this it simply ran on until the ground gave out: on the two largest presets nine of twenty
                // laid out white from head to toe, which is what kept their firn share at three quarters when every
                // other preset sat at two thirds. In steady state the accumulation area has to balance the ablation
                // area, so a tongue with no ablation area at all can only cover what its own catchment feeds -- and
                // one that cannot reach below its firn line comes out SHORT, which is what it should be.
                if(elaNode<0&&covered>UNBALANCED_AREA) {ending=End.SUPPLY;break;}
                // The terminus is the last node that still carries ice, not the first that does not: the node where the supply
                // reached nothing was reached by a step of five blocks or by a spill over a rim (a hop of a hundred and more,
                // down onto warmer ground), and it must not be where the tongue is drawn to end.
                if(supply<=0) {ending=End.MELTED;last=Math.max(0,i-1);break;}
                if(f0[i]<=sea&&i>0) {ending=End.SEA;break;}
            }
            nodes=Math.max(2,Math.min(count,last+1));
            px=Arrays.copyOf(x0,nodes);pz=Arrays.copyOf(z0,nodes);floor=Arrays.copyOf(f0,nodes);
            flux=Arrays.copyOf(q0,nodes);
            half=new float[nodes];surface=new float[nodes];slope=new float[nodes];
            crevasse=new float[nodes];serac=new float[nodes];
            // ---- the body: thickness and width from the discharge it is carrying and the slope it is on ----
            int pk=0;for(int i=1;i<nodes;i++) if(flux[i]>flux[pk]) pk=i;
            for(int i=0;i<nodes;i++) {
                int a=Math.max(0,i-1),b=Math.min(nodes-1,i+1);
                double bed=b==a?0:Math.max(0,(floor[a]-floor[b])/((b-a)*NODE));
                // Thicker where the ice is slack, thinner where it is driven fast: what a glacier holds is what the
                // slope will not carry away, which is why a tongue swells on the flats and thins over a step.
                // Thick enough to FILL the trough it lies in, and never thinner than the slope will hold: the ice
                // stands FILL of the way up the walls the valley was measured at, which is what puts a trimline on the
                // rock over it and a glacier IN the valley rather than a ribbon down its floor.
                double thick=Math.clamp(Math.max(THICK_SCALE/(.055+bed),WALL_RISE*FILL),THICK_MIN,THICK_MAX);
                // Both ends wedge out: a snout is a ramp and a head is a firn field, not a pair of walls.
                double taper=Noise.smooth(Noise.clamp((nodes-1-i)/9.0,0,1));
                // The head thins over fourteen nodes and not six: at six the first slice across a tongue was four
                // blocks of ice in the floor of a hundred-block trough.
                double head=Noise.smooth(Noise.clamp(i/14.0,.35,1));
                // A VALLEY glacier is as wide as its valley; the discharge only says how far up the walls it reaches,
                // so a starved tongue keeps to the floor and a fed one fills the trough from side to side.
                double valley=Math.min(HALF_MAX,w0[Math.min(i,w0.length-1)]);
                double share=Math.pow(Noise.clamp(flux[i]/FULL_FLUX,0,1),.40);
                half[i]=(float)Math.clamp(Math.min(valley*(.62+.38*share),reach(flux[i])*2.2)*(.55+.45*taper),
                        HALF_MIN,HALF_MAX);
                double wedge=i>pk?Math.pow(Math.clamp(flux[i]/flux[pk],0,1),THICK_WEDGE):1;
                surface[i]=(float)(floor[i]+Math.clamp(thick*taper*head*wedge,0,THICK_MAX));
            }
            smooth(surface,2);smooth(half,2);
            // A glacier's surface descends the whole way, whatever its bed does: the ice fills the hollows in the bed.
            // Where the bed climbs THROUGH that surface the ice cannot go on, and the tongue ends at the riegel rather
            // than being lifted over it -- which is what the first draft did, by clamping the surface up to the bed
            // after making it monotone, and so left a tongue whose surface climbed forty nodes down its own line.
            int held=nodes;
            for(int i=1;i<nodes;i++) {
                if(surface[i]>surface[i-1]) surface[i]=surface[i-1];
                if(floor[i]>=surface[i-1]-.5) {held=i;break;}
                surface[i]=(float)Math.max(surface[i],Math.min(surface[i-1],floor[i]+1));
            }
            if(held<nodes) {
                nodes=Math.max(2,held);
                px=Arrays.copyOf(px,nodes);pz=Arrays.copyOf(pz,nodes);floor=Arrays.copyOf(floor,nodes);
                flux=Arrays.copyOf(flux,nodes);half=Arrays.copyOf(half,nodes);surface=Arrays.copyOf(surface,nodes);
                slope=Arrays.copyOf(slope,nodes);crevasse=Arrays.copyOf(crevasse,nodes);serac=Arrays.copyOf(serac,nodes);
                ending=End.PIT;
            }
            surface[0]=(float)Math.max(surface[0],floor[0]+1);
            // A bedrock step can truncate the trace AFTER the original taper was computed.
            // Measure the last wedge from the actual end, before siting the cave or crevasses.
            taperSnout(surface,floor,floor[nodes-1]<=sea+1);
            // Assigned only now: a riegel can cut the tongue short of its own firn line, and an index into the arrays
            // that have just been shortened has to be inside them.
            ela=elaNode<0?nodes-1:Math.min(elaNode,nodes-1);
            length=(nodes-1)*NODE;fall=floor[0]-floor[nodes-1];
            for(int i=0;i<nodes;i++) {
                int a=Math.max(0,i-2),b=Math.min(nodes-1,i+2);
                slope[i]=(float)Math.max(0,(surface[a]-surface[b])/((b-a)*NODE));
                crevasse[i]=(float)Noise.smooth(Noise.clamp((slope[i]-CREVASSE_SLOPE)/(CREVASSE_FULL-CREVASSE_SLOPE),0,1));
                serac[i]=(float)Noise.smooth(Noise.clamp((slope[i]-SERAC_SLOPE)/(SERAC_SLOPE*.9),0,1));
            }
            // ---- what the tributaries leave down the middle ----
            // Where a tributary's own ice meets this one, the two inside flanks come together and run on down the
            // middle: that is a medial moraine, and it is the only honest way to draw one. The confluence is found by
            // walking the tributary's corridor from its foot and taking the first point that lies inside this tongue's
            // ice. Reading the junction CELL alone missed most of them -- a cell centre is up to half a cell from the
            // line, and a trunk that stalls before its corridor ends never reaches the cell at all.
            var marks=new ArrayList<Septum>();
            if(!t.tributary()) for(var other:owner.tongues()) {
                if(other.trunk()!=t.id()) continue;
                var points=new ArrayList<double[]>();
                for(int k=other.chain().length-1;k>=0;k--)
                    points.add(grid.block(t.face(),grid.x(other.chain()[k]),grid.z(other.chain()[k])));
                if(other.junction()>=0)
                    points.add(0,grid.block(t.face(),grid.x(other.junction()),grid.z(other.junction())));
                for(var j:points) {
                    int node=nearest(j[0],j[1]);
                    if(node<3||node>=nodes-4) continue;
                    double[] d=heading(px,pz,node);
                    double side=(j[0]-px[node])*(-d[1])+(j[1]-pz[node])*d[0];
                    if(Math.abs(side)>half[node]*2.2) continue;
                    marks.add(new Septum(node,side<0?-.40:.40));
                    break;
                }
            }
            septa=List.copyOf(marks);
            // ---- the snout: the cave the water comes out of, the stream it feeds, the ice it calves ----
            int end=nodes-1;
            double[] snout=heading(px,pz,end);
            boolean calving=floor[end]<=sea+1;
            // The portal is not at the last node: the last of a snout is a wedge a block or two thick, with no room
            // in it for a cave at all. It is at the lowest node whose ice is thick enough to hold the roof, and the
            // axis runs UP-GLACIER from there into the tongue, which is the direction the water comes out of.
            double caveHeight=3+Math.floor(2*Noise.unit(t.seed()^0xCAFEL));
            int portal=-1;
            for(int i=end;i>=Math.max(1,end-40);i--) if(surface[i]-floor[i]>=caveHeight+3) {portal=i;break;}
            // It must reach OUT to the front as well as in. The portal is up the tongue from the last node, so a
            // tunnel that stopped three blocks short of it was sealed under the ramp of the snout: a cave with no mouth.
            cave=calving||portal<0?null:new Cave(px[portal],pz[portal],-snoutAt(portal)[0],-snoutAt(portal)[1],
                    Math.clamp(half[portal]*.65,10,30),(end-portal)*NODE+8,Math.clamp(half[portal]*.17,1.6,3.2),
                    caveHeight,(int)Math.floor(floor[portal]));
            var route=new ArrayList<double[]>();String join=calving?"the sea":"nothing";
            if(!calving) {
                double wx=px[end]+snout[0]*2,wz=pz[end]+snout[1]*2,h=floors.at(wx,wz),vx=snout[0],vz=snout[1];
                int ponds=0;
                route.add(new double[]{wx,wz});
                double reach=streamReach(model.config);
                for(double walked=0;walked<reach;walked+=3) {
                    int x=(int)Math.floor(wx),z=(int)Math.floor(wz);
                    var s=model.column(x,z);
                    if(s.channelDistance()<1||Double.isFinite(s.water())) {
                        join=meltDestination(sea,s.water(),s.channelDistance(),Math.max(s.riverWater(),s.fallingWater()),
                                model.lakeAt(x,z,s.height()));
                        break;
                    }
                    double bestFall=0,bx=0,bz=0;
                    for(int a=0;a<24;a++) {
                        double angle=a*Math.PI/12,ux=Math.cos(angle),uz=Math.sin(angle);
                        if(ux*vx+uz*vz<-.2) continue;
                        double qx=wx+ux*3,qz=wz+uz*3,f=floors.at(qx,qz);
                        double drop=h-f+.3*(ux*vx+uz*vz);
                        if(f<h&&drop>bestFall) {bestFall=drop;bx=qx;bz=qz;}
                    }
                    if(bestFall<=0) {
                        // A hollow with no way out is not the end of the water: it fills and spills. Allowed only over
                        // a lip a metre or so high and only a few steps together, which is what a lip is.
                        // Every way round, not just forward: a pool that has filled its hollow spills over the lowest
                        // point of its rim, and the rim's low point is as often behind the water as in front of it.
                        double lip=Double.NEGATIVE_INFINITY,lx=0,lz=0;
                        for(int a=0;a<24;a++) {
                            double angle=a*Math.PI/12,ux=Math.cos(angle),uz=Math.sin(angle);
                            double qx=wx+ux*3,qz=wz+uz*3,f=floors.at(qx,qz);
                            double rise=f-h;
                            if(rise>3.5) continue;
                            boolean back=false;
                            for(int k=Math.max(0,route.size()-6);k<route.size();k++)
                                if(Math.hypot(route.get(k)[0]-qx,route.get(k)[1]-qz)<2.5) back=true;
                            if(back) continue;
                            double score=-rise+.35*(ux*vx+uz*vz);
                            if(score>lip) {lip=score;lx=qx;lz=qz;}
                        }
                        if(lip==Double.NEGATIVE_INFINITY||++ponds>14) break;
                        vx=(lx-wx)/3;vz=(lz-wz)/3;wx=lx;wz=lz;h=floors.at(wx,wz);
                        route.add(new double[]{wx,wz});
                        continue;
                    }
                    ponds=0;
                    vx=(bx-wx)/3;vz=(bz-wz)/3;wx=bx;wz=bz;h=floors.at(wx,wz);
                    route.add(new double[]{wx,wz});
                }
            }
            streamX=new double[route.size()];streamZ=new double[route.size()];
            for(int i=0;i<route.size();i++) {streamX[i]=route.get(i)[0];streamZ[i]=route.get(i)[1];}
            joined=join;
            var floating=new ArrayList<Berg>();
            if(calving) {
                long bs=Noise.mix(t.seed()^0xBE86L);
                int want=(int)(8+22*Noise.unit(bs^1));
                for(int k=0;k<want;k++) {
                    long s=Noise.mix(bs^((long)(k+1)*0x9E3779B97F4A7C15L));
                    double out=6+BERG_REACH*Math.pow(Noise.unit(s^2),.85);
                    double side=(2*Noise.unit(s^3)-1)*(half[end]*1.1+out*.5);
                    double bx=px[end]+snout[0]*out-snout[1]*side,bz=pz[end]+snout[1]*out+snout[0]*side;
                    double f=floors.at(bx,bz);
                    double radius=2+8*Math.pow(Noise.unit(s^4),1.5)*(1-.5*out/BERG_REACH);
                    double top=1+Math.floor(3*Noise.unit(s^5)*radius/8);
                    double draft=top*2.4+1.5;
                    if(f>sea-draft-1) continue;// aground: a raft that size could not float here
                    floating.add(new Berg(bx,bz,radius,sea+top,draft,s));
                }
            }
            bergs=List.copyOf(floating);
            // ---- the lookup: every node reachable from the bins its own ground covers ----
            var building=new HashMap<Long,List<Integer>>();
            for(int i=0;i<nodes;i++) bin(building,px[i],pz[i],half[i]*TRIM+MORAINE_HEIGHT*2+8,i);
            for(int i=0;i<streamX.length;i++) bin(building,streamX[i],streamZ[i],10,nodes-1);
            for(var b:bergs) bin(building,b.x(),b.z(),b.radius()+4,nodes-1);
            bin(building,px[nodes-1],pz[nodes-1],half[nodes-1]*2.6+40,nodes-1);
            for(var e:building.entrySet()) nodeBins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
            this.ending=ending;
            valid=length>=MIN_LENGTH&&peak(thickness())>=6&&fall>=12;
            {
                var lastCell=t.chain()[t.chain().length-1];
                double[] cend=grid.block(t.face(),grid.x(lastCell),grid.z(lastCell));
                diagnosis=new Diagnosis(floors.temperature(px[0],pz[0]),floors.temperature(px[nodes-1],pz[nodes-1]),
                        ELA-FIRN_MARGIN,flux[nodes-1],floors.temperature(cend[0],cend[1]),
                        floor[nodes-1]-floors.at(cend[0],cend[1]),floor[nodes-1]);
            }
            summary=String.format(Locale.ROOT,"%.0f m long, %.0f m of fall, %.0f m at its widest, %.0f m at its thickest, "
                            +"%d crevassed nodes, %d tributaries, meltwater to %s%s, ended %s",
                    length,fall,2*peak(half),peak(thickness()),crevassedNodes(),septa.size(),joined,
                    calving?", calving "+bergs.size()+" bergs":"",ending);
        }
        // The reported water plane also includes channel water and falling sheets. A real lake
        // can share the outlet grade and still takes precedence, as it does for river currents.
        static String meltDestination(int sea,double water,double channelDistance,double channelTop,int lake) {
            if(!Double.isFinite(water)) return "a river";
            if(water<=sea+.01) return "the sea";
            return channelDistance<1&&water==channelTop&&lake<0?"a river":"a lake";
        }
        private double[] snoutAt(int node) {return heading(px,pz,node);}
        /** Registers a node in every bin its own ground can reach. Built through lists and packed once at the end: a
         *  wide tongue puts nine hundred nodes in one bin, and growing an int array by one for each of them copied the
         *  array nine hundred times over -- quadratic in the length of the glacier, on the constructor's own lock. */
        private void bin(Map<Long,List<Integer>> building,double x,double z,double radius,int node) {
            int r=(int)Math.ceil(radius/NODE_BIN);
            int bx=Math.floorDiv((int)Math.floor(x),NODE_BIN),bz=Math.floorDiv((int)Math.floor(z),NODE_BIN);
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
                var run=building.computeIfAbsent(key(bx+dx,bz+dz),k->new ArrayList<>());
                if(run.isEmpty()||run.get(run.size()-1)!=node) run.add(node);
            }
        }
        public float[] thickness() {
            float[] t=new float[nodes];
            for(int i=0;i<nodes;i++) t[i]=surface[i]-floor[i];
            return t;
        }
        public int nodes() {return nodes;}
        public int crevassedNodes() {int c=0;for(float v:crevasse) if(v>.15) c++;return c;}
        public static float peak(float[] a) {float m=0;for(float v:a) m=Math.max(m,v);return m;}
        private static void smooth(float[] field,int passes) {
            float[] scratch=new float[field.length];
            for(int pass=0;pass<passes;pass++) {
                for(int i=0;i<field.length;i++) {
                    double sum=field[i]*2,weight=2;
                    if(i>0) {sum+=field[i-1];weight++;}
                    if(i<field.length-1) {sum+=field[i+1];weight++;}
                    scratch[i]=(float)(sum/weight);
                }
                System.arraycopy(scratch,0,field,0,field.length);
            }
        }
        /** Where a tongue held up on flat ground or in a hollow goes on from, or null when there is nowhere.
         *
         *  The ice fills what it is standing in and leaves over the lowest part of the rim, so this looks further out
         *  than a step -- four rings, all the way round -- for ground that is lower than the point it is leaving and
         *  still within an over-deepening of the lowest ground the line has reached. Among such points it takes the one
         *  that is lowest and most nearly toward the corridor it is following, which is what keeps a spill going down
         *  the valley rather than out over its shoulder. */
        private static double[] spill(Floors floors,double cx,double cz,double current,double deepest,
                                      double aimX,double aimZ) {
            double best=Double.NEGATIVE_INFINITY,bx=0,bz=0,bf=0;
            for(double r:new double[]{NODE*1.8,NODE*3,NODE*5,NODE*7.5,NODE*10,NODE*13}) for(int a=0;a<36;a++) {
                double angle=a*Math.PI/18,ux=Math.cos(angle),uz=Math.sin(angle);
                double qx=cx+ux*r,qz=cz+uz*r,f=floors.at(qx,qz);
                // A RIM may be crossed. Requiring the spill to land lower than the point it leaves was the same
                // mistake twice over: what a filled hollow leaves by is its rim, which is by definition higher than
                // its floor, so the search could never find the way out of the one thing it was written for. What
                // bounds it instead is the over-deepening -- the line may stand a rock basin's threshold over the
                // lowest ground it has reached and no more -- so a tongue still cannot climb out of its own valley.
                if(f>deepest+OVERDEEPENING||f>current+RIM) continue;
                double score=(current-f)*2.2+(ux*aimX+uz*aimZ)*3.0-r*.05;
                if(score>best) {best=score;bx=qx;bz=qz;bf=f;}
            }
            return best==Double.NEGATIVE_INFINITY?null:new double[]{bx,bz,bf};
        }
        /** The unit vector along the line at a node. */
        public static double[] heading(double[] x,double[] z,int i) {
            int a=Math.max(0,i-1),b=Math.min(x.length-1,i+1);
            double dx=x[b]-x[a],dz=z[b]-z[a],l=Math.hypot(dx,dz);
            return l<1e-6?new double[]{1,0}:new double[]{dx/l,dz/l};
        }
        /** How far out the valley wall stands on one side: the distance at which the ground has risen an ordinary
         *  thickness of ice over the floor, which is where the ice would have to spill over a shoulder to go further. */
        private static double wall(Floors floors,double x,double z,double ux,double uz,double floor) {
            double last=HALF_MAX;
            for(double r=6;r<=HALF_MAX;r+=6) {
                double f=floors.at(x+ux*r,z+uz*r);
                if(f-floor>WALL_RISE) {last=r;break;}
            }
            return Math.clamp(last>=HALF_MAX?OPEN_HALF:last,HALF_MIN,HALF_MAX);
        }
        private int nearest(double x,double z) {
            int best=0;double least=Double.MAX_VALUE;
            for(int i=0;i<nodes;i++) {
                double d=(px[i]-x)*(px[i]-x)+(pz[i]-z)*(pz[i]-z);
                if(d<least) {least=d;best=i;}
            }
            return best;
        }

        /** End a land glacier in a walkable wedge. A front actually reaching the sea can be
         *  a few blocks steeper. Work upstream so a bedrock hollow never reverses the flow. */
        static void taperSnout(float[] surface,float[] floor,boolean calving) {
            double limit=calving?5:1.25;
            for(int i=surface.length-1;i>=0;i--,limit+=NODE*.72) {
                double cap=floor[i]+limit;
                if(i+1<surface.length) cap=Math.max(cap,surface[i+1]);
                surface[i]=(float)Math.min(surface[i],cap);
            }
        }

        /** Only the local ice supply can fill a dip. At bends and ends the cross-flow component
         *  can be zero hundreds of blocks from the nearest segment. Use the full distance there,
         *  and round both ends to zero within the margin, independent of the lookup bins. */
        static double supportedThickness(double sheetAboveGround,double lineThickness,double distance,
                                         double width,double beyond) {
            if(sheetAboveGround<=0||lineThickness<=0||distance>=1.3*width) return 0;
            double endReach=Math.clamp(width*.42,4,20);
            if(beyond>=endReach) return 0;
            double end=1-Noise.smooth(beyond/endReach);
            double edge=1-Noise.smooth(Noise.clamp((distance/width-.65)/.65,0,1));
            double available=Math.min(THICK_MAX,lineThickness+Math.min(OVERDEEPENING,lineThickness*.25));
            return Math.min(sheetAboveGround,available)*edge*end;
        }

        /** The glacier's answer at a column, or null where this tongue takes no ground here. */
        public At at(int blockX,int blockZ) {
            if(!valid) return null;
            double x=blockX+.5,z=blockZ+.5;
            int[] ids=nodeBins.get(key(Math.floorDiv(blockX,NODE_BIN),Math.floorDiv(blockZ,NODE_BIN)));
            if(ids==null) return null;
            // The nearest point on the line, as a node and a fraction of the step past it.
            double bestDistance=Double.MAX_VALUE,bestAlong=0,bestAcross=0;int bestNode=-1;
            for(int id:ids) for(int i=Math.max(0,id-1);i<=Math.min(nodes-2,id);i++) {
                double ax=px[i],az=pz[i],bx=px[i+1],bz=pz[i+1];
                double dx=bx-ax,dz=bz-az,len=dx*dx+dz*dz;
                double u=len<1e-9?0:Math.clamp(((x-ax)*dx+(z-az)*dz)/len,0,1);
                double qx=ax+dx*u,qz=az+dz*u,d=Math.hypot(x-qx,z-qz);
                if(d<bestDistance) {
                    bestDistance=d;bestNode=i;bestAlong=(i+u)*NODE;
                    double l=Math.max(1e-9,Math.hypot(dx,dz));
                    bestAcross=((x-qx)*(-dz/l)+(z-qz)*(dx/l));
                }
            }
            if(bestNode<0) return null;
            double u=bestAlong/NODE-bestNode;
            double floorLine=lerp(floor,bestNode,u),surfaceLine=lerp(surface,bestNode,u);
            double halfHere=lerp(half,bestNode,u)*ragged(x,z);
            double crevasseHere=lerp(crevasse,bestNode,u),seracHere=lerp(serac,bestNode,u);
            int end=nodes-1;
            double ground=model.column(blockX,blockZ).height();
            double t=bestDistance/halfHere;
            // The ice is ONE SHEET: a profile down the line, domed across it. Where the sheet stands over the ground
            // there is ice and where the ground comes up through it there is none, so a margin is the line those two
            // surfaces cross -- ragged because the valley wall is -- and never an outline drawn on the map.
            double top=sheet(floorLine,surfaceLine,t,x,z,seracHere);
            // The nearest point clamps at either end. Recover the part of the offset beyond
            // that point along the terminal segment, independently of its bearing.
            double out=bestAlong==0||bestAlong==length
                    ?Math.sqrt(Math.max(0,bestDistance*bestDistance-bestAcross*bestAcross)):0;
            double thick=supportedThickness(top-ground,surfaceLine-floorLine,bestDistance,halfHere,out);
            boolean firn=bestAlong<ela*NODE;
            if(thick>.4) {
                double debris=debris(bestNode,u,bestAcross,halfHere,x,z);
                double cut=crevasseDepth(bestAlong,bestAcross,halfHere,crevasseHere,seracHere,thick,x,z);
                boolean bridged=firn&&cut>0&&Noise.value(tongue.seed()^0xB41DL,x/17.0,0,z/17.0)>.12;
                return new At(tongue,Part.ICE,ground+thick,ground,bestAlong,bestAcross,t,thick,cut,bridged,firn,debris,
                        medial(bestNode,bestAcross,halfHere,x,z),Double.NaN,null);
            }
            if(bestAlong==length&&out>0) return beyond(blockX,blockZ,x,z,out,bestAcross,ground);
            if(t<=TRIM) return flank(blockX,blockZ,x,z,bestAlong,bestAcross,t,ground,top);
            return water(blockX,blockZ,x,z,bestAlong,bestAcross,ground);
        }
        private static double lerp(float[] a,int i,double u) {
            int j=Math.min(a.length-1,i+1);
            return a[i]+(a[j]-a[i])*u;
        }
        /** The ice surface at a column: the centreline's own profile, domed across the flow and roughened where the
         *  tongue has broken into seracs. Read past the margin as well, where it runs on under the valley wall. */
        private double sheet(double floorLine,double surfaceLine,double t,double x,double z,double seracHere) {
            // A glacier's surface is nearly flat across the flow and dips where it drags on its margins: the first
            // draft domed it so hard -- a tenth of its thickness at the margin -- that the ice read as a bead down the
            // floor of the valley instead of as a filled valley.
            double top=floorLine+(surfaceLine-floorLine)*(1-t*t*.34);
            top+=1.0*Noise.value(tongue.seed()^0x1CE1L,x/23.0,0,z/23.0);
            if(seracHere>0) top+=seracHere*4.2*Noise.value(tongue.seed()^0x5E4AL,x/6.5,0,z/6.5);
            return top;
        }
        /** How the half width wanders: a tongue is not the same width for two hundred metres together. */
        private double ragged(double x,double z) {
            return 1+.13*Noise.value(tongue.seed()^0x3A61L,x/29.0,0,z/29.0)+.06*Noise.value(tongue.seed()^0x3A62L,x/9.0,0,z/9.0);
        }
        /** How much rock the surface ice carries here, 0..1: the flanks where the ice grinds its walls, the medial
         *  stripes a tributary left, and everything below the equilibrium line, where melting brings the load out. */
        private double debris(int node,double u,double across,double edge,double x,double z) {
            double along=(node+u)*NODE;
            double melt=Noise.clamp((along-ela*NODE)/Math.max(40,length*.28),0,1);
            double flank=Noise.smooth(Noise.clamp((Math.abs(across)/edge-.62)/.38,0,1));
            double stripe=medialStrength(node,across,edge,x,z);
            // Below the firn line a glacier's whole surface is grey: weathered ice full of the wind's dust and the
            // rock flour it grinds for itself, and only the septa and the flanks are rubble on top of that.
            double dust=.42*(.55+.45*Noise.value(tongue.seed()^0xD05L,x/26.0,0,z/26.0));
            // The septum is buried under the year's snow above the firn line and comes out with everything else
            // below it, so it is multiplied by the melting like the rest of the load and not added over it.
            return Math.clamp(melt*(dust+.85*flank+1.25*stripe),0,1);
        }
        private double medialStrength(int node,double across,double edge,double x,double z) {
            double best=0;
            for(var s:septa) {
                if(node<s.node()) continue;
                double grown=Noise.smooth(Noise.clamp((node-s.node())/10.0,0,1));
                double centre=s.side()*edge*(1-.35*Noise.clamp((node-s.node())/(double)Math.max(1,nodes-s.node()),0,1));
                centre+=edge*.10*Noise.value(tongue.seed()^(0x5E9AL+s.node()),x/47.0,0,z/47.0);
                double width=Math.max(2.5,edge*.16);
                double d=Math.abs(across-centre)/width;
                if(d<1) best=Math.max(best,grown*(1-d*d));
            }
            return best;
        }
        private boolean medial(int node,double across,double edge,double x,double z) {
            return medialStrength(node,across,edge,x,z)>.45;
        }
        /** How deep the slot cut at this column is, 0 where the ice is whole. The cracks run ACROSS the flow, arcing
         *  round toward the margins where the ice drags on its walls; their spacing is warped by a field rather than
         *  set, so no two are the same distance apart. */
        private double crevasseDepth(double along,double across,double edge,double intensity,double seracHere,
                                     double thick,double x,double z) {
            if(intensity<=.02||thick<4) return 0;
            double t=Math.abs(across)/Math.max(1e-6,edge);
            double phase=along/CREVASSE_SPACING
                    +1.15*Noise.value(tongue.seed()^0xC1E5L,x/70.0,0,z/70.0)
                    +.34*Noise.value(tongue.seed()^0xC1E6L,x/17.0,0,z/17.0)
                    +.85*t*t;// the arc: the margins drag and the cracks swing round to meet them
            double open=.09+.15*intensity;
            double f=phase-Math.floor(phase);
            double depth=0;
            if(f<open) depth=Math.max(depth,(1-Math.abs(f/open*2-1)*.55));
            if(seracHere>.05) {
                // An icefall is broken both ways, so the ice stands in towers rather than in ribs. The second family
                // needs the same treatment as the first and did not have it: at a fixed spacing of nine blocks it and
                // the transverse cracks ruled the icefall into a brick wall, which is R168 at the scale a player walks.
                double spacing=7.5+6.5*(.5+.5*Noise.value(tongue.seed()^0xC1E9L,x/84.0,0,z/84.0));
                double cross=across/spacing+1.35*Noise.value(tongue.seed()^0xC1E7L,x/19.0,0,z/19.0)
                        +.45*Noise.value(tongue.seed()^0xC1EAL,x/6.5,0,z/6.5);
                double gap=.11+.13*seracHere;
                double g=cross-Math.floor(cross);
                // Patchy, and never as deep as the cracks across the flow. An icefall that cuts both ways everywhere
                // and equally is a brick wall from the air, which is what the first one was: the ice breaks into
                // BLOCKS, and a block is wider than the gap round it.
                double patch=Noise.smooth(Noise.clamp((Noise.value(tongue.seed()^0xC1EBL,x/38.0,0,z/38.0)+.15)/.55,0,1));
                if(g<gap) depth=Math.max(depth,.72*patch*seracHere*(1-Math.abs(g/gap*2-1)*.5));
            }
            if(depth<=0) return 0;
            double reach=(4+17*intensity)*(.55+.75*(.5+.5*Noise.value(tongue.seed()^0xC1E8L,x/31.0,0,z/31.0)));
            // Never through the ice: a crevasse bottoms out where the ice is warm enough to creep shut, so the tongue
            // stays ONE body. Cut to the bed, the long profile came out as a row of detached blue blocks.
            // Shallower in an icefall than in a crevasse field: the towers must stand on something.
            return Math.clamp(depth*reach,0,Math.max(0,thick*(seracHere>.05?.44:.55)));
        }
        /** The ground between the ice margin and the trimline: the lateral moraine ridge along the line the ice reached,
         *  and the bare scoured rock it has lately left just above it.
         *
         *  The ridge is not placed at a fixed distance out. It is placed where the valley wall stands a little OVER the
         *  ice surface -- which is the trimline, the line a shrinking glacier leaves its load along -- so the ridge
         *  climbs and falls with the wall instead of running parallel to a drawn margin. */
        private At flank(int blockX,int blockZ,double x,double z,double along,double across,double t,double ground,double sheetTop) {
            double over=ground-sheetTop;
            // A moraine is built of what the ice MELTS OUT, so there is a ridge below the firn line and none above it,
            // and the ground the ice has lately left is down there with it. Above the firn line the margin simply runs
            // under the snowfield, which is what stopped the first renders ringing every tongue in a drawn dark line.
            double supply=Noise.clamp((along-ela*NODE)/Math.max(40,length*.30),0,1);
            if(supply<=.05) return water(blockX,blockZ,x,z,along,across,ground);
            double band=1.8+2.4*(.5+.5*Noise.value(tongue.seed()^0x40E1L,x/27.0,0,z/27.0));
            // A lateral moraine is not a kerb: it is heaped where the ice happened to be loaded and absent where it was
            // not, so a third of its run carries nothing at all.
            double gate=Noise.smooth(Noise.clamp((Noise.value(tongue.seed()^0x40E4L,x/31.0,0,z/31.0)+.34)/.5,0,1));
            // Bounded ACROSS the flow as well as in height. The height band alone is a few blocks wide on a valley
            // wall and thirty on a bench, and on the benches it laid the load out as a pair of grey slugs parked
            // either side of the tongue -- the plainest machine-made thing in the first renders.
            if(t>RIDGE_REACH) return water(blockX,blockZ,x,z,along,across,ground);
            if(over>=-1.4&&over<band) {
                double f=Math.clamp((over+1.4)/(band+1.4),0,1);
                double lift=MORAINE_HEIGHT*supply*gate*(1-Math.pow(2*f-1,2))
                        *(.5+.6*(.5+.5*Noise.value(tongue.seed()^0x40E3L,x/11.0,0,z/11.0)));
                if(lift>=.8)
                    return new At(tongue,Part.MORAINE,ground+lift,ground,along,across,t,0,0,false,false,1,false,Double.NaN,null);
            }
            double scoured=band*(.9+2.6*supply)*(.45+1.0*(.5+.5*Noise.value(tongue.seed()^0x40E5L,x/37.0,0,z/37.0)));
            if(over<scoured&&t<=TRIM)
                return new At(tongue,Part.FORELAND,ground,ground,along,across,t,0,0,false,false,1,false,Double.NaN,null);
            return water(blockX,blockZ,x,z,along,across,ground);
        }
        /** Down-glacier of the snout: the terminal moraine's arc, the outwash inside it, the stream and the bergs. */
        private At beyond(int blockX,int blockZ,double x,double z,double out,double side,double ground) {
            int end=nodes-1;
            double edge=Math.max(HALF_MIN,half[end]);
            double d=Math.hypot(out,side),along=length+out;
            var extra=water(blockX,blockZ,x,z,along,side,ground);
            if(extra!=null&&(extra.part()==Part.BERG||extra.part()==Part.STREAM)) return extra;
            if(floor[end]<=sea+1) return null;
            // The arc: a glacier drops its load round the front it stood at, so the ridge is a curve about the snout and
            // lobed by its own field rather than a circle struck with a compass.
            double ring=edge*.85+MORAINE_HEIGHT*1.4+edge*.34*Noise.value(tongue.seed()^0x7E41L,x/31.0,0,z/31.0);
            double width=Math.max(3.5,edge*.34);
            double f=Math.abs(d-ring)/width;
            if(f<1) {
                double lift=MORAINE_HEIGHT*1.1*(1-f*f)*(.55+.55*(.5+.5*Noise.value(tongue.seed()^0x7E42L,x/11.0,0,z/11.0)));
                if(lift>=.8)
                    return new At(tongue,Part.MORAINE,ground+lift,ground,along,side,1.2,0,0,false,false,1,false,Double.NaN,null);
            }
            // Inside the loop the ground is what the ice left when it drew back off it: SCOURED ROCK with the erratics
            // it dropped on the way, and the braided milky flat only down the middle where the meltwater spreads. The
            // first draft floured the whole apron, which made a pale pan where the requirement asks for bare rock.
            if(d<ring+width*1.6&&Math.abs(side)<edge*1.9) {
                double wash=edge*(.30+.30*(.5+.5*Noise.value(tongue.seed()^0x7E43L,x/23.0,0,z/23.0)));
                var part=Math.abs(side)<wash&&out>0?Part.OUTWASH:Part.FORELAND;
                return new At(tongue,part,ground,ground,along,side,1.2,0,0,false,false,1,false,Double.NaN,null);
            }
            return extra;
        }
        /** The meltwater's channel and the calved ice: read wherever a column is near the route or under a raft. */
        private At water(int blockX,int blockZ,double x,double z,double along,double across,double ground) {
            var raft=berg(x,z);
            if(raft!=null)
                return new At(tongue,Part.BERG,raft.top(),sea-raft.draft(),along,across,0,
                        raft.top()-(sea-raft.draft()),0,false,false,0,false,sea,raft);
            for(int i=0;i+1<streamX.length;i++) {
                double ax=streamX[i],az=streamZ[i],dx=streamX[i+1]-ax,dz=streamZ[i+1]-az;
                double len=dx*dx+dz*dz;
                double u=len<1e-9?0:Math.clamp(((x-ax)*dx+(z-az)*dz)/len,0,1);
                double qx=ax+dx*u,qz=az+dz*u,d=Math.hypot(x-qx,z-qz);
                double bank=2.2+1.2*Noise.value(tongue.seed()^0x57E4L,x/17.0,0,z/17.0);
                if(d<=bank) {
                    double cut=Math.clamp(1.6*(1-d/bank),0,2.4);
                    boolean holds=model.surfaceSlope(blockX,blockZ)<=STREAM_SLOPE;
                    return new At(tongue,Part.STREAM,ground-cut,ground,along,across,1.2,0,0,false,false,1,false,
                            holds?ground-cut+Math.max(1,cut*.85):Double.NaN,null);
                }
            }
            return null;
        }

        // ---- what the glacier puts at a block ----

        /** The glacier's block at (x, y, z), given the finished ground under that column: the one rule the build and
         *  the report both read, so a render can never show something the generator would not lay. */
        public Material code(At a,int x,int y,int z,int ground) {
            return switch(a.part()) {
                case ICE->ice(a,x,y,z,ground);
                case MORAINE->y>ground&&y<=Math.floor(a.surface())?Material.RUBBLE:Material.NONE;
                case FORELAND->{
                    int stand=boulder(a,x,z);
                    yield stand>0&&y>ground&&y<=ground+stand?Material.ERRATIC:Material.NONE;
                }
                case OUTWASH->y==ground?Material.FLOUR:Material.NONE;
                case STREAM->{
                    int bed=(int)Math.floor(a.surface());
                    if(y==bed) yield Material.FLOUR;
                    // A cascade holds no water: the rock is wet and floured and the meltwater is on its way down it.
                    if(Double.isNaN(a.water())) yield y>bed&&y<=ground?Material.AIR:Material.NONE;
                    int top=(int)Math.floor(a.water());
                    if(y>bed&&y<=top) yield Material.WATER;
                    yield y>top&&y<=ground?Material.AIR:Material.NONE;
                }
                case BERG->{
                    int top=(int)Math.floor(a.surface()),keel=(int)Math.ceil(sea-a.berg().draft());
                    if(y>top||y<keel||ground>=keel) yield Material.NONE;
                    yield y>=sea?Material.PACKED_ICE:y<sea-2?Material.BLUE_ICE:Material.PACKED_ICE;
                }
            };
        }
        private Material ice(At a,int x,int y,int z,int ground) {
            int top=(int)Math.floor(a.surface());
            if(y>top||y<=ground-1) return Material.NONE;
            if(caveAir(x+.5,y,z+.5)) {
                // The cave's pool is a layer at its floor, laid on the ice under it. Where a crevasse is cut through that
                // ice the layer has nothing to rest on: it would be one block of water standing in the open slot (four columns
                // of SMALL's tongue 2, which GlacierTests.theIceIsWalkableAndTheCrevassesAreHoles reads as ice over a gap), so
                // there the slot is simply open.
                if(y>cave.floor()) return Material.AIR;
                return a.crevasse()>0&&y-1>top-a.crevasse()?Material.AIR:Material.WATER;
            }
            if(a.crevasse()>0&&y>top-a.crevasse()) {
                // A snow bridge is only a bridge where it spans to a wall: a cap over a column whose four sides are open at
                // its height -- the middle of a wide slot, or a column standing higher than the ice round it -- is a block
                // of firn hanging in the air, 201 of them over SMALL's longest tongue at seed 847. There the slot is open.
                boolean bridge=a.bridged()&&spans(x,top,z);
                int lid=bridge?top-1:top;
                if(y<=lid) return Material.AIR;
                if(bridge&&y==top) return Material.FIRN;
            }
            int depth=top-y;
            // What the ice carries comes out at the surface where it melts: a band of rubble along the flanks and down
            // a medial stripe, the ice under it greyed by the rest.
            if(a.debris()>.55&&depth<=(a.debris()>.8?1:0)) return Material.RUBBLE;
            if(a.firn()&&depth<3) return Material.FIRN;
            if(depth<2) return a.debris()>.18?Material.DIRTY_ICE:Material.PACKED_ICE;
            if(depth<9) return Material.PACKED_ICE;
            return Material.BLUE_ICE;
        }
        /** Whether a snow bridge at height y over this column has a wall to rest on: solid ice at that height in a column
         *  beside it -- ice standing that high and not open there in a crevasse of its own. A bridge beside a bridge does
         *  not count, so a cap is always one block from the ice that holds it. */
        private boolean spans(int x,int y,int z) {
            for(int[] d:SIDES) {
                var n=owner.at(x+d[0],z+d[1]);
                if(n==null||n.part()!=Part.ICE) continue;
                int top=(int)Math.floor(n.surface());
                if(y>top||y<Math.floor(n.floor())) continue;
                if(n.crevasse()>0&&y>top-n.crevasse()) continue;
                return true;
            }
            return false;
        }
        private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
        /** How many blocks of erratic boulder stand on a foreland column, 0 for bare rock. Read off a field so the
         *  boulders come in clumps of two and three the way a scattered train of them does, not as single cubes on a
         *  lattice. */
        public int boulder(At a,int x,int z) {
            if(a.part()!=Part.FORELAND) return 0;
            // Two fields, not one: a coarse one that says where the ice dropped a TRAIN of boulders and a fine one that
            // says which columns of that train carry one, so they come in loose groups of two and three of different
            // sizes rather than as single cubes on a scatter.
            double train=Noise.value(tongue.seed()^0xE44BL,x/37.0,0,z/37.0);
            double field=.62*Noise.value(tongue.seed()^0xE44AL,x/3.4,0,z/3.4)+.38*Noise.value(tongue.seed()^0xE44CL,x/1.7,0,z/1.7);
            double bar=.62-.30*train;
            if(field<bar) return 0;
            return 1+(int)Math.floor((field-bar)/Math.max(.02,1-bar)*2.6);
        }
        private Berg berg(double x,double z) {
            for(var b:bergs) {
                double d=Math.hypot(x-b.x(),z-b.z());
                double lobed=b.radius()*(1+.22*Noise.value(b.seed()^0x8E46L,x/5.0,0,z/5.0));
                if(d<=lobed) return b;
            }
            return null;
        }
        /** Whether a block is inside the ice cave at the snout: a low arched tunnel running up-glacier from the portal. */
        public boolean caveAir(double x,double y,double z) {
            if(cave==null) return false;
            double ax=x-cave.x(),az=z-cave.z();
            if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
                int side=model.config.side();
                ax-=Math.rint(ax/side)*side;
                az-=Math.rint(az/side)*side;
            }
            // POSITIVE is into the tongue. It was negative in the first draft, which put the tunnel out in front of the
            // portal where there is no ice, so the section up its axis showed open water and no cave at all.
            double along=ax*cave.dirX()+az*cave.dirZ();
            if(along<-cave.out()||along>cave.length()) return false;
            double across=ax*(-cave.dirZ())+az*cave.dirX();
            // Widest and highest at the mouth and narrowing inward, as a portal melted out by the water leaving is.
            double taper=1-.45*Noise.clamp(along/cave.length(),0,1);
            double halfHere=cave.half()*taper+.45*Noise.value(tongue.seed()^0xCA1EL,along/7.0,0,across/7.0);
            if(Math.abs(across)>halfHere) return false;
            double roof=cave.floor()+cave.height()*taper*Math.sqrt(Math.max(0,1-Math.pow(across/Math.max(.5,halfHere),2)));
            return y>=cave.floor()&&y<=roof;
        }
    }
}
