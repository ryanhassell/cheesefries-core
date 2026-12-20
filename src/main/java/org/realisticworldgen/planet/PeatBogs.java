package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R232. Peat bogs: the blanket bog of the wet Atlantic uplands (Connemara, the Flow Country of Caithness and
 *  Sutherland, the Pennine and Dartmoor mosses) and the raised bog of poorly drained lowland hollows (the Bog of Allen,
 *  the Somerset Levels, the Baltic and Finnish kermi bogs).
 *
 *  THE CAUSE. Peat is not a sediment and it is not a rock: it is the ground failing to rot. Where the ground stays
 *  waterlogged the air cannot reach the dead moss, and where the water is acid and base-poor the bacteria that would
 *  finish the job are not there either, so each year's growth of sphagnum is buried by the next and the pile deepens by
 *  a millimetre a year for ten thousand years. Four clauses, every one read from a field the model already carries:
 *  <ul>
 *  <li>WET: more rain than the ground can shed, read on {@link PlanetModel#regionalMoisture} -- the REGIONAL rainfall
 *      and not the stored per-cell field, for {@link Ecoregions}'s own reason: the orographic term swings the stored
 *      value by most of its range between neighbouring cells, and a landform keyed on it would flicker on every
 *      ridge.</li>
 *  <li>COOL: warm ground rots its own litter faster than it makes it, and frozen ground makes a palsa and not a bog, so
 *      the thermal coordinate ({@link Ecoregions#thermal}) has to lie in a band -- from {@link #COLD_GONE}, inside the
 *      polar band's edge, to {@link #WARM_GONE}, at the warm end of the cool band.</li>
 *  <li>ACID: base-poor rock. A limestone or karst column buffers the water and grows a fen of brown moss and sedge on
 *      marl, which is a different place with a different flora and no peat dome; so a carbonate lead rock is refused
 *      outright, which is also what keeps a bog off the stone forests' and the cave rivers' country by construction.</li>
 *  <li>UNDRAINED: either HEADWATER ground -- a cell of Strahler order {@link #HEAD_ORDER} or less, the watershed flats
 *      and saddles a blanket bog mantles, with no river running through it -- or a HOLLOW, a cell the priority flood
 *      had to fill by {@link #HOLLOW_BAR} metres or more before it could route out, which is a closed basin with no
 *      outlet and is where a raised bog sits. Both over gentle country ({@link PlanetModel#relief}).</li>
 *  </ul>
 *  A bog is NOT a wetland in the model's sense and cannot become one: every column of it stands {@link #ABOVE_SEA}
 *  blocks clear of the waterline with {@link Wetlands#strength} under the marsh bar, which is the whole of the swamp's
 *  and the mangrove's ground. That is the point rather than a convenience -- a raised bog is ombrotrophic, fed by rain
 *  alone, and its surface stands metres ABOVE the water table a marsh sits in. The two can lie down one hillside within
 *  sight of each other and never share a column.
 *
 *  THE FORM. A bog is one of two things, decided at its own centre by whether that column sits in a hollow:
 *  <ul>
 *  <li>A RAISED bog is a lens of peat with a surface of its own: a datum read at its centre and a dome over it, the
 *      groundwater mound whose profile is Ingram's, h = H sqrt(1 - t^2) -- flat over the middle, steepening to a rand
 *      at the margin. The surface is smooth where the ground under it is not, so the hollow is filled and its deepest
 *      part carries the thickest peat, and a knoll standing higher than the dome stands through it as an island.</li>
 *  <li>A BLANKET bog has no surface of its own: it mantles the ground a metre to five thick, thinning on every slope
 *      the peat cannot hold ({@link #SLOPE_HOLD}) and gone past {@link #SLOPE_GONE}, and it is cut to the mineral soil
 *      by erosion gullies with a bare peat hag standing either side of each.</li>
 *  </ul>
 *  On both, the living surface is a sphagnum lawn broken by red hummocks at the metre scale; on the flat crest of a
 *  raised bog, where the surface is level and nothing runs in or out, it is pitted with still black pools. Cotton grass
 *  stands on the lawns. Stunted birch and pine hold on near the dry margin and nowhere else. Buried in the peat are the
 *  things it preserves: bog oak, the trunks of the forest the bog drowned, lying at its base, and the odd block a brush
 *  takes apart.
 *
 *  Not terrain in the sampler's sense: the generator lays the peat after the surface pass, the biome source names the
 *  bog ({@link #claims}), and the report and the census read the same answers. */
public final class PeatBogs {
    /** Least height over the sea a bog's ground stands at: clear of the marsh's whole band ({@link Wetlands#RISE} and
     *  {@link Wetlands#LEVEE_RISE}), so a bog can never be placed on ground a swamp or a mangrove could take. */
    public static final double ABOVE_SEA=5;
    /** Regional rainfall at which the ground begins to hold more than it sheds, and at which it fully does. */
    public static final double RAIN_BAR=.64,RAIN_FULL=.78;
    /** The thermal coordinate ({@link Ecoregions#thermal}) a bog lives between. Under COLD_GONE the ground is frozen
     *  most of the year and its peat is a palsa's rather than a bog's; over WARM_GONE the litter rots as fast as it
     *  falls. The polar band ends at -.40 and the cool band at .13, so a bog is the wet half of boreal and cool
     *  country. */
    public static final double COLD_GONE=-.50,COLD_FULL=-.34,WARM_FULL=.10,WARM_GONE=.26;
    /** Coarse relief (m) over which country is too broken to hold a bog, and at which it holds none at all. */
    public static final double RELIEF_FULL=26,RELIEF_GONE=70;
    /** Strahler order at or under which a cell is headwater ground a blanket bog can mantle. */
    public static final int HEAD_ORDER=2;
    /** Metres of fill the priority flood had to add before a cell could route out, at which the cell begins to read as
     *  a closed hollow and at which it fully does. */
    public static final double HOLLOW_BAR=.6,HOLLOW_FULL=3.0;
    /** Coarse relief (m) at or under which a cell is a plain -- ground that sheds nothing because there is nowhere for
     *  the water to go -- and at which it stops being one. A true closed pit is rare in a landscape the fluvial model
     *  has already routed (fourteen cells of two thousand on SMALL), and a raised bog does not need one: what it needs
     *  is a floor flat enough that the rain stands on it, which is what an ice-scoured lowland or an infilled lake
     *  basin is. Both answers go into {@link #basin}, the larger winning. */
    public static final double PLAIN_FULL=6,PLAIN_GONE=18;
    /** How strongly a cell has to read as basin ground before a raised bog is drawn onto it. */
    public static final double RAISED_GROUND=.45;
    /** Bogs per square kilometre of potential-weighted district, and the least such area that holds one. The two
     *  kinds are counted apart because they stand on different ground and the ground is not shared out evenly: over
     *  nine tenths of the country that qualifies is headwater ground a blanket bog mantles, and a raised bog wants one
     *  of the few hollows the drainage could not empty, so a single density over the whole district would have placed
     *  a raised bog about once a planet. Each kind is drawn from its own cells at its own rate, and the census counts
     *  both against the cells each had to choose from. */
    static final double DENSITY=28,MIN_DISTRICT=.010,RAISED_DENSITY=40,MIN_HOLLOW=.003;
    /** Radius bounds in blocks. A raised bog is a few hundred metres to a kilometre across; blanket bog runs over whole
     *  hillsides, so its tracts are the larger. The lobed outline reaches {@link #REACH} times these. */
    public static final double RAISED_MIN=56,RAISED_MAX=168,BLANKET_MIN=80,BLANKET_MAX=240,REACH=1.35;
    /** Least ground between two bogs' outlines, in blocks. */
    public static final double GAP=40;
    /** The rise over run a blanket peat still holds, and past which it has slid off. */
    public static final double SLOPE_HOLD=.13,SLOPE_GONE=.30;
    /** The deepest peat a raised bog lays over one column, and the thickest a blanket mantle reaches. */
    public static final int MAX_DEPTH=16,BLANKET_MAX_DEPTH=7;
    /** Dome height bounds for a raised bog, in blocks: Irish and Baltic domes stand two to eight metres over their lagg. */
    public static final double RISE_MIN=2.6,RISE_MAX=8.5;
    /** How far under a bog's ground the biome claim reaches, and how far over its top. */
    public static final int CLAIM_DEPTH=8,CLAIM_AIR=12;
    /** Bins the bogs are looked up in, in blocks. */
    static final int BIN=64;
    /** How much ground a bog keeps off a channel, in channel widths. */
    static final double CHANNEL_CLEAR=1.8;
    /** The steepest the bog's OWN surface may be for a pool to stand on it: a pool with a slope under it is a stream. */
    static final double POOL_LEVEL=.05;
    private static final long SALT=0xB097EA7L;

    public enum Kind {BLANKET,RAISED}
    /** One bog. {@code datum} is the ground at its centre, which a raised bog's dome is measured from and a blanket bog
     *  does not use; {@code rise} is that dome's height; {@code wet} how strongly its cell qualified, which sets how
     *  deep the mantle runs and how many pools the crest carries. */
    public record Bog(int id,int district,Kind kind,int face,double x,double z,double radius,double datum,double rise,
                      double wet,double thermal,long seed) {
        public boolean raised() {return kind==Kind.RAISED;}
    }

    /** What the build lays at a block. PEAT is the body; LAWN and HUMMOCK are the living surface; BARE is a hag or a
     *  gully wall, peat with the moss gone off it; WATER is a pool; COTTON a tuft of cotton grass over a lawn; OAK a
     *  buried trunk; FIND the block a brush takes apart; TRUNK and LEAVES a stunted tree. */
    public enum Block {NONE,PEAT,LAWN,HUMMOCK,BARE,WATER,COTTON,OAK,FIND,TRUNK,LEAVES}
    /** Which tree stands: a stunted downy birch on a milder bog, a stunted Scots pine on a colder one. */
    public enum Tree {BIRCH,PINE}

    /** A column of a bog: the model ground under it, the base and top of the peat, and what the living surface is.
     *  {@code water} is the top block of a pool, or {@link Integer#MIN_VALUE} where there is none. */
    public static final class Column {
        public final Bog bog;
        public final int ground,base,top,water;
        public final Block surface;
        public final boolean cotton;
        /** How far out in the lobed outline the column stands: 0 at the centre, 1 on the edge. */
        public final double t;
        Column(Bog bog,int ground,int base,int top,int water,Block surface,boolean cotton,double t) {
            this.bog=bog;this.ground=ground;this.base=base;this.top=top;this.water=water;this.surface=surface;
            this.cotton=cotton;this.t=t;
        }
        public int depth() {return top-base+1;}
        public boolean pool() {return water!=Integer.MIN_VALUE;}
    }

    /** A buried trunk: the forest the bog drowned, lying where it fell. Horizontal, so its axis is X or Z; {@code under}
     *  is measured DOWN from the peat top at each of its own columns, because the top is what the build knows. */
    public record Oak(int x,int z,int length,boolean alongX,int under,int minX,int minZ,int maxX,int maxZ) {}
    /** A block of peat a brush takes apart, holding what the bog preserved. {@code under} is blocks below the top. */
    public record Find(int x,int z,int under) {}
    /** A stunted tree at the margin: its foot, its kind, the trunk's height and its crown's radius. */
    public record Stunted(int x,int z,Tree tree,int height,double crown,long seed,int minX,int minZ,int maxX,int maxZ) {}

    /** What a bog holds besides peat, laid out once on its first touch. Nothing here reads a column, so a layout costs
     *  no sampling and cannot recurse into the column rule that will place it. */
    public static final class Layout {
        public final List<Oak> oaks;
        public final List<Find> finds;
        public final List<Stunted> trees;
        public final String summary;
        Layout(Bog b) {
            var oak=new ArrayList<Oak>();var find=new ArrayList<Find>();var tree=new ArrayList<Stunted>();
            double reach=b.radius()*REACH,area=Math.PI*reach*reach;
            // The drowned forest lies at the base of the peat and is thickest where the peat is deepest, so a raised bog
            // over a filled hollow carries more of it than a blanket mantle on a hillside does.
            int oaks=(int)Math.round(area/(b.raised()?7200:26000)),finds=(int)Math.round(area/34000.),
                    trees=(int)Math.round(area/1600.);
            for(int n=0;n<oaks;n++) {
                long s=Noise.mix(b.seed()^0x0A4L^(long)(n+1)*0x9E3779B97F4A7C15L);
                double r=reach*Math.sqrt(Noise.unit(s^1))*.92,a=2*Math.PI*Noise.unit(s^2);
                int x=(int)Math.floor(b.x()+r*Math.cos(a)),z=(int)Math.floor(b.z()+r*Math.sin(a));
                int length=3+(int)Math.floor(6*Math.pow(Noise.unit(s^3),1.6));
                boolean alongX=Noise.unit(s^4)<.5;
                int under=b.raised()?3+(int)Math.floor(8*Noise.unit(s^5)):1+(int)Math.floor(3*Noise.unit(s^5));
                oak.add(new Oak(x,z,length,alongX,under,x-1,z-1,x+(alongX?length:1),z+(alongX?1:length)));
            }
            for(int n=0;n<finds;n++) {
                long s=Noise.mix(b.seed()^0xF1DL^(long)(n+1)*0xC2B2AE3D27D4EB4FL);
                double r=reach*Math.sqrt(Noise.unit(s^1))*.85,a=2*Math.PI*Noise.unit(s^2);
                find.add(new Find((int)Math.floor(b.x()+r*Math.cos(a)),(int)Math.floor(b.z()+r*Math.sin(a)),
                        1+(int)Math.floor(4*Noise.unit(s^3))));
            }
            for(int n=0;n<trees;n++) {
                long s=Noise.mix(b.seed()^0x7A33L^(long)(n+1)*0x632BE59BD9B4E019L);
                // Trees hold on at the margin, where the peat thins and the ground drains: the radius is drawn from the
                // outer third of the bog and never from its wet middle.
                double r=reach*(.62+.36*Noise.unit(s^1)),a=2*Math.PI*Noise.unit(s^2);
                int x=(int)Math.floor(b.x()+r*Math.cos(a)),z=(int)Math.floor(b.z()+r*Math.sin(a));
                var kind=b.thermal()<-.20||Noise.unit(s^6)<.42?Tree.PINE:Tree.BIRCH;
                int height=3+(int)Math.floor(4*Math.pow(Noise.unit(s^3),1.3));
                double crown=1.4+1.5*Noise.unit(s^4);
                int span=(int)Math.ceil(crown)+1;
                tree.add(new Stunted(x,z,kind,height,crown,s,x-span,z-span,x+span,z+span+height));
            }
            this.oaks=List.copyOf(oak);this.finds=List.copyOf(find);this.trees=List.copyOf(tree);
            summary=String.format(Locale.ROOT,"%d bog oak runs, %d finds, %d stunted trees",oak.size(),find.size(),tree.size());
        }
    }

    private final PlanetModel model;
    private final List<Bog> bogs;
    private final Map<Long,int[]> bins;
    private final int districts,candidateCells,holdingDistricts;
    private double hollowShare;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static PeatBogs of(PlanetModel model) {return model.peatBogs();}

    PeatBogs(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        float[] potential=new float[grid.count];int cells=0;
        for(int i=0;i<grid.count;i++) {potential[i]=(float)potential(model,i);if(potential[i]>0) cells++;}
        candidateCells=cells;
        int[] district=new int[grid.count];Arrays.fill(district,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0||district[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;district[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&potential[to]>0&&district[to]<0) {district[to]=id;queue[tail++]=to;}
                }
            }
            int[] run=Arrays.copyOf(queue,tail);Arrays.sort(run);members.add(run);
        }
        districts=members.size();
        record Candidate(Kind kind,int district,double draw,long seed) {}
        var candidates=new ArrayList<Candidate>();int holding=0;
        // Two cumulative weightings per district, one per kind, so each kind is drawn only from ground it can stand on.
        var blanketWeights=new ArrayList<double[]>();var raisedWeights=new ArrayList<double[]>();
        double hollowCells=0,headCells=0;
        for(int d=0;d<members.size();d++) {
            int[] run=members.get(d);
            double head=0,hollow=0,headTotal=0,hollowTotal=0;
            double[] blanket=new double[run.length],raised=new double[run.length];
            for(int k=0;k<run.length;k++) {
                int c=run[k];
                double field=RegionalTerrain.field(model.seed^SALT^0x51E7L,config,grid.face(c),grid.u(c),grid.v(c),2300);
                double w=potential[c]*(.3+.7*(field+1)*.5);
                boolean deep=basin(model,c)>=RAISED_GROUND;
                if(deep) {hollow+=potential[c]*cellArea;hollowTotal+=w;hollowCells++;}
                else {head+=potential[c]*cellArea;headTotal+=w;headCells++;}
                blanket[k]=deep?0:w;raised[k]=deep?w:0;
                if(k>0) {blanket[k]+=blanket[k-1];raised[k]+=raised[k-1];}
            }
            blanketWeights.add(blanket);raisedWeights.add(raised);
            long districtSeed=Noise.mix(model.seed^SALT^run[0]*0x9E3779B97F4A7C15L);
            int drawn=0;
            for(var kind:Kind.values()) {
                double area=kind==Kind.RAISED?hollow:head;
                double total=kind==Kind.RAISED?hollowTotal:headTotal;
                if(total<=0) continue;
                double expected=(kind==Kind.RAISED?RAISED_DENSITY:DENSITY)*area;
                int count=(int)Math.floor(expected)+(Noise.unit(districtSeed^kind.ordinal()^1)<expected-Math.floor(expected)?1:0);
                if(count==0&&area>=(kind==Kind.RAISED?MIN_HOLLOW:MIN_DISTRICT)) count=1;
                count=Math.min(count,run.length);
                drawn+=count;
                for(int n=0;n<count;n++) {
                    long bogSeed=Noise.mix(districtSeed^(kind.ordinal()*0x5DEECE66DL)^(n+1)*0xC2B2AE3D27D4EB4FL);
                    candidates.add(new Candidate(kind,d,Noise.unit(bogSeed^5),bogSeed));
                }
            }
            if(drawn>0) holding++;
        }
        holdingDistricts=holding;
        hollowShare=hollowCells/Math.max(1,hollowCells+headCells);
        // Largest first, so a big tract takes the ground it needs before the small ones crowd in on it, and a raised
        // bog before a blanket, because the hollow it wants is rare and a blanket tract would otherwise cover it.
        candidates.sort(Comparator.<Candidate>comparingInt(c->c.kind()==Kind.RAISED?0:1)
                .thenComparing(Comparator.comparingDouble(Candidate::draw).reversed()).thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Bog>();int[] rejected=new int[5];// 0 face edge, 1 wet/low/channel, 2 sloping, 3 rings, 4 crowded
        for(int next=0;next<candidates.size();next++) {
            var c=candidates.get(next);
            // The column the first attempt of each of the next batch of candidates reads first, across the pool: the walk
            // below is serial, since each bog is refused beside those before it, but the ground it reads is not.
            if(next%PlanetModel.BATCH==0) {
                var ahead=new java.util.ArrayList<Long>();
                for(var a:candidates.subList(next,Math.min(candidates.size(),next+PlanetModel.BATCH))) {
                    int[] within=members.get(a.district());
                    double[] w=(a.kind()==Kind.RAISED?raisedWeights:blanketWeights).get(a.district());
                    if(w[w.length-1]<=0) continue;
                    long draw=Noise.mix(a.seed());
                    double pick=Noise.unit(draw^2)*w[w.length-1];
                    int k=0;while(k<within.length-1&&w[k]<pick) k++;
                    int cell=within[k];
                    double[] centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                    ahead.add(PlanetModel.packColumn((int)Math.floor(centre[0]),(int)Math.floor(centre[1])));
                }
                model.prefetch(ahead.stream().mapToLong(Long::longValue).distinct().toArray());
            }
            int[] run=members.get(c.district());
            double[] weight=(c.kind()==Kind.RAISED?raisedWeights:blanketWeights).get(c.district());
            if(weight[weight.length-1]<=0) continue;
            Bog bog=null;int reason=-1;double shrink=1;
            for(int attempt=0;attempt<6&&bog==null;attempt++) {
                long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                double pick=Noise.unit(draw^2)*weight[weight.length-1];
                int k=0;while(k<run.length-1&&weight[k]<pick) k++;
                int cell=run[k];
                double[] centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                var tried=validate(c.kind(),c.district(),cell,centre[0],centre[1],c.draw()*shrink,c.seed(),potential[cell],placed);
                if(tried instanceof Bog b) bog=b;else {reason=(Integer)tried;if(reason==3||reason==4) shrink*=.72;}
            }
            if(bog==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(bog);
        }
        bogs=List.copyOf(placed);
        var building=new HashMap<Long,List<Integer>>();
        for(var b:bogs) {
            int span=(int)Math.ceil(b.radius()*REACH)+8;
            for(int bz=Math.floorDiv((int)Math.floor(b.z()-span),BIN);bz<=Math.floorDiv((int)Math.floor(b.z()+span),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(b.x()-span),BIN);bx<=Math.floorDiv((int)Math.floor(b.x()+span),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(b.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        long raised=bogs.stream().filter(Bog::raised).count();
        census=String.format(Locale.ROOT,"%d peat bogs (%d raised, %d blanket) in %d of %d districts over %d candidate cells "
                        +"(%.1f%% of them hollows a raised bog can take), from %d candidates; refused: %d at a face edge, "
                        +"%d wet, low or on a channel, %d on ground too steep, %d whose rings are not bog ground, "
                        +"%d crowding a bog",
                bogs.size(),raised,bogs.size()-raised,holding,districts,candidateCells,100*hollowShare,candidates.size(),
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4]);
    }

    /** How strongly a coarse cell is peat bog country, 0..1: wet, cool, base-poor, gentle, and either headwater ground
     *  or a closed hollow. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        if(model.height(cell)<=sea+ABOVE_SEA) return 0;
        if(carbonate(model.lithology.sequence(cell))) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        double rain=Noise.smooth(Noise.clamp((model.regionalMoisture(face,u,v,model.continental(cell))-RAIN_BAR)/(RAIN_FULL-RAIN_BAR),0,1));
        if(rain<=0) return 0;
        double cool=band(model.ecoregions().thermal(face,u,v,model.height(cell)));
        if(cool<=0) return 0;
        double gentle=1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FULL)/(RELIEF_GONE-RELIEF_FULL),0,1));
        if(gentle<=0) return 0;
        double undrained=undrained(model,cell);
        if(undrained<=0) return 0;
        return rain*cool*gentle*undrained;
    }
    /** The cool band a bog lives in, 0..1: nothing under COLD_GONE, nothing over WARM_GONE, all of it between. */
    public static double band(double thermal) {
        return Noise.smooth(Noise.clamp((thermal-COLD_GONE)/(COLD_FULL-COLD_GONE),0,1))
                *(1-Noise.smooth(Noise.clamp((thermal-WARM_FULL)/(WARM_GONE-WARM_FULL),0,1)));
    }
    /** How undrained a cell is, 0..1: the better of headwater ground with no river running through it and basin ground
     *  the water cannot leave. Basin ground scores the higher of the two, because a basin holds water whatever runs
     *  into it and a watershed only holds what falls on it. */
    public static double undrained(PlanetModel model,int cell) {
        double head=model.drainage.order(cell)<=HEAD_ORDER?.68:0;
        return Math.max(head,basin(model,cell));
    }
    /** How strongly a cell is ground a RAISED bog can dome over: a closed hollow the priority flood had to fill, or a
     *  plain, which sheds no better. */
    public static double basin(PlanetModel model,int cell) {
        double pit=Noise.smooth(Noise.clamp((fill(model,cell)-HOLLOW_BAR)/(HOLLOW_FULL-HOLLOW_BAR),0,1));
        double plain=1-Noise.smooth(Noise.clamp((model.relief(cell)-PLAIN_FULL)/(PLAIN_GONE-PLAIN_FULL),0,1));
        return Math.max(pit,plain);
    }
    /** Metres the priority flood had to add to a cell before it could route out: zero on ground that drains, positive
     *  in a closed hollow, and larger the deeper the hollow. */
    public static double fill(PlanetModel model,int cell) {return Math.max(0,model.drainage.spill(cell)-model.height(cell));}
    /** Whether a stratigraphic column leads with carbonate, which buffers the water and grows a fen rather than a bog. */
    public static boolean carbonate(Lithology.Unit[] sequence) {
        return StoneForests.carbonate(sequence[0]);
    }

    /** Spacing of the grid a bog's centre is searched on, in blocks. */
    static final int SEARCH=26;

    /** A bog where the candidate's ground will carry one, or the reason (an Integer) it will not. */
    private Object validate(Kind kind,int districtId,int cell,double x,double z,double draw,long seed,double potential,List<Bog> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var at=grid.facePoint(x,z);int face=at.face();
        double reach=BLANKET_MAX*REACH;
        double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5,margin=(reach+2*SEARCH+16)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        // Nine columns: the drawn point and eight a step out. The first that is bog ground is where the bog stands.
        int reason=1;double bestX=0,bestZ=0;PlanetModel.Sample best=null;double bestSlope=0;
        for(int k=0;k<9&&best==null;k++) {
            double r=k==0?0:SEARCH,angle=(k-1)*Math.PI/4;
            double px=Math.floor(x+(k==0?0:r*Math.cos(angle)))+.5,pz=Math.floor(z+(k==0?0:r*Math.sin(angle)))+.5;
            if(grid.facePoint(px,pz).face()!=face) return 0;
            var s=model.column((int)Math.floor(px),(int)Math.floor(pz));
            if(!ground(s,sea)) continue;
            double slope=model.surfaceSlope((int)Math.floor(px),(int)Math.floor(pz));
            if(slope>SLOPE_HOLD) {reason=Math.max(reason,2);continue;}
            best=s;bestX=px;bestZ=pz;bestSlope=slope;
        }
        if(best==null) return reason;
        double radius=kind==Kind.RAISED?RAISED_MIN+(RAISED_MAX-RAISED_MIN)*Math.pow(draw,1.5)
                :BLANKET_MIN+(BLANKET_MAX-BLANKET_MIN)*Math.pow(draw,1.4);
        radius*=.65+.35*potential;
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-bestX,o.z()-bestZ)<(o.radius()+radius)*REACH+GAP) return 4;
        // Two rings: most of the outline has to stand on bog ground too, or the tract is a sliver on a hillside.
        for(double share:new double[]{.6,1}) {
            int points=8,held=0;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,qx=bestX+radius*share*Math.cos(angle),qz=bestZ+radius*share*Math.sin(angle);
                if(grid.facePoint(qx,qz).face()!=face) return 0;
                int ix=(int)Math.floor(qx),iz=(int)Math.floor(qz);
                var r=model.column(ix,iz);
                if(ground(r,sea)&&model.surfaceSlope(ix,iz)<SLOPE_GONE) held++;
            }
            if(held<points*(share<1?.75:.5)) return 3;
        }
        var g=model.grid;
        double thermal=model.ecoregions().thermal(g.face(cell),g.u(cell),g.v(cell),model.height(cell));
        double rise=kind==Kind.RAISED?RISE_MIN+(RISE_MAX-RISE_MIN)*Math.pow(Noise.unit(seed^11),.9)*(.55+.45*potential):0;
        return new Bog(placed.size(),districtId,kind,face,bestX,bestZ,radius,best.height(),rise,potential,thermal,seed);
    }

    /** Whether a column is ground a bog may stand on: dry land well clear of the waterline, off every channel, and not
     *  ground the wetland field has already given to a swamp or a mangrove. ONE test, read by the siting, the column
     *  rule and the biome claim alike, so the three can never disagree about a column. */
    public static boolean ground(PlanetModel.Sample s,int sea) {
        return !Double.isFinite(s.water())&&s.height()>sea+ABOVE_SEA&&s.channelDistance()>CHANNEL_CLEAR
                &&s.wetland()<Wetlands.BIOME_BAR;
    }

    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}
    public List<Bog> bogs() {return bogs;}
    public int districts() {return districts;}
    public int holdingDistricts() {return holdingDistricts;}
    public int candidateCells() {return candidateCells;}
    public String census() {return census;}
    public Layout layout(Bog b) {
        // IDs are assigned per planet. Only local bogs may read or populate the indexed cache.
        int id=b.id();
        if(id<0||id>=bogs.size()||bogs.get(id)!=b) return new Layout(b);
        return layouts.computeIfAbsent(id,i->new Layout(bogs.get(i)));
    }

    /** Whether any bog can reach the chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(bogs.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ-8,BIN);bz<=Math.floorDiv(minZ+24,BIN);bz++)
            for(int bx=Math.floorDiv(minX-8,BIN);bx<=Math.floorDiv(minX+24,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** How far out in its bog a point stands, as a share of the lobed, ragged outline along that bearing: under 1 is
     *  inside. Two long lobes and a short one, plus a block-scale ripple, so no margin is ever a circle (R168). */
    public static double t(Bog b,double blockX,double blockZ) {
        double dx=blockX-b.x(),dz=blockZ-b.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.26*Noise.value(b.seed()^0x31L,1.4*cx+5,0,1.4*cz+5)+.15*Noise.value(b.seed()^0x32L,2.9*cz+17,0,2.9*cx+21)
                +.07*Noise.value(b.seed()^0x33L,5.3*cx+3,0,5.3*cz+3);
        // The margin is ragged at TENS of metres and only faintly at the block. The first render had .03 of it at a
        // six-block wavelength, which fringed the whole outline with a centimetre of single-block speckle that read as
        // a dithered edge rather than as a bog running out into the moor (R168).
        double ragged=.07*Noise.value(b.seed()^0x34L,blockX/34.0,0,blockZ/34.0)+.025*Noise.value(b.seed()^0x35L,blockX/11.0,0,blockZ/11.0);
        return r/(b.radius()*lobes)+ragged;
    }
    /** The bog a column stands furthest inside, or null. */
    public Bog bog(int blockX,int blockZ) {
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
        if(ids==null) return null;
        Bog best=null;double least=1;
        for(int id:ids) {
            var b=bogs.get(id);
            if(Math.abs(blockX+.5-b.x())>b.radius()*REACH||Math.abs(blockZ+.5-b.z())>b.radius()*REACH) continue;
            double t=t(b,blockX+.5,blockZ+.5);
            if(t<least) {least=t;best=b;}
        }
        return best;
    }

    private record Held(long key,Column column) {}
    private static final Column NONE_COLUMN=new Column(null,0,0,0,0,Block.NONE,false,0);
    private final Held[] recent=new Held[1<<14];

    /** The bog column at a block, or null. Racy direct-mapped memo, as the obsidian flows' and the fairy chimneys' are:
     *  a wrong slot costs a recomputation and never a wrong answer, because the computation is pure. */
    public Column column(int bx,int bz) {
        if(bogs.isEmpty()) return null;
        long k=key(bx,bz);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE_COLUMN?null:held.column();
        Column c=compute(bx,bz);
        recent[slot]=new Held(k,c==null?NONE_COLUMN:c);
        return c;
    }
    /** The biome claim at a block (a quart's centre): a column of a bog, from a little under its ground to the air over
     *  its surface. */
    public boolean claims(int bx,int y,int bz) {
        if(bogs.isEmpty()) return false;
        var c=column(bx,bz);
        return c!=null&&y>=c.ground-CLAIM_DEPTH&&y<=c.top+CLAIM_AIR;
    }

    /** The peat surface a raised bog's dome reaches over a column, in blocks over the sea, as a continuous height; for a
     *  blanket bog the mantle's thickness over the ground instead. Pure and cheap: no column sample, so the pool rule
     *  below can read it at four neighbours to find out whether the surface there is level. */
    public double surface(Bog b,double blockX,double blockZ,double t) {
        if(b.raised()) {
            // Ingram's groundwater mound: the dome's height goes as sqrt(1 - t^2), flat over the middle and steepening
            // into a rand at the margin. Clamped just short of 1 so the rand is steep and not vertical, and warped by a
            // slow field so the dome is not the surface of revolution the formula would otherwise draw (R168).
            double q=Math.min(t,.985);
            double warp=1+.12*Noise.value(b.seed()^0x51L,blockX/46.0,0,blockZ/46.0)+.05*Noise.value(b.seed()^0x52L,blockX/13.0,0,blockZ/13.0);
            return b.datum()+b.rise()*Math.sqrt(Math.max(0,1-q*q))*warp;
        }
        return 0;
    }
    /** The thickness of a blanket mantle over a column: deepest on the flat, thinning with the slope and at the margin,
     *  and gone where an erosion gully has stripped it. */
    private double mantle(Bog b,double blockX,double blockZ,double t,double slope) {
        // Peat accumulates at a millimetre a year, so how deep it is changes over hundreds of metres and not over five.
        // The first render was of a mantle whose thickness followed a 38-block field through a slope term read over
        // eight blocks, and it stepped three and four blocks between neighbouring columns: the eye-level view was a
        // room with terraced walls of moss round it, which is exactly the machine-made form R168 forbids. The field is
        // now two octaves with the long one dominant, and the slope it is held back by is read over sixteen blocks.
        double field=.5+.5*(.74*Noise.value(b.seed()^0x61L,blockX/78.0,0,blockZ/78.0)
                +.26*Noise.value(b.seed()^0x62L,blockX/29.0,0,blockZ/29.0));
        double hold=1-Noise.smooth(Noise.clamp((slope-SLOPE_HOLD)/(SLOPE_GONE-SLOPE_HOLD),0,1));
        double edge=1-Noise.smooth(Noise.clamp((t-.66)/.34,0,1));
        // A metre of peat everywhere the mantle holds at all, and the field decides how much more. The render before
        // this had the field reaching under a block over a third of the tract, which left the bog as a scatter of
        // separate flat-topped tables of moss with bare ground between them rather than as one blanket.
        return (1+(BLANKET_MAX_DEPTH-1)*(.30+.70*b.wet())*(.35+.65*field))*hold*edge;
    }
    /** The ground's gradient under a bog, read over sixteen blocks rather than the eight
     *  {@link PlanetModel#surfaceSlope} uses: a mantle whose thickness follows the shorter window terraces. */
    double slope(int bx,int bz) {
        return Math.max(Math.abs(model.column(bx+8,bz).height()-model.column(bx-8,bz).height()),
                Math.abs(model.column(bx,bz+8).height()-model.column(bx,bz-8).height()))/16;
    }
    /** The erosion gully field over a blanket bog: 1 in the bottom of a gully, 0 on unbroken moss. Two octaves of ridged
     *  noise sheared against each other, so the gullies branch and wander rather than running as parallel bands. */
    public static double gully(Bog b,double blockX,double blockZ) {
        double a=1-Math.abs(Noise.value(b.seed()^0x71L,blockX/29.0,0,blockZ/29.0));
        double c=1-Math.abs(Noise.value(b.seed()^0x72L,(blockX*.8+blockZ*.6)/13.0,0,(blockZ*.8-blockX*.6)/13.0));
        return Noise.clamp(a*.62+c*.38,0,1);
    }
    /** How strongly a column is a pool: a slow blob field, so the pools come out as rounded hollows tens of blocks
     *  across rather than as a scatter of single holes. */
    static double poolField(Bog b,double blockX,double blockZ) {
        return Noise.value(b.seed()^0x81L,blockX/17.0,0,blockZ/17.0)*.66+Noise.value(b.seed()^0x82L,blockX/6.5,0,blockZ/6.5)*.34;
    }

    private Column compute(int bx,int bz) {
        var b=bog(bx,bz);
        if(b==null) return null;
        int sea=model.config.seaLevel();
        var s=model.column(bx,bz);
        if(!ground(s,sea)) return null;
        double t=t(b,bx+.5,bz+.5);
        int groundY=(int)Math.floor(s.height());
        int base,top;
        boolean hag=false;
        if(b.raised()) {
            double surface=surface(b,bx+.5,bz+.5,t);
            // A knoll standing higher than the dome stands through it as an island, which is what a raised bog does to
            // the drumlins in its hollow. One block of clearance, so nothing is laid as a single skin over a hilltop.
            if(s.height()>surface-1) return null;
            // And where the ground falls away deeper than peat ever fills, the peat drapes at its greatest depth instead
            // of standing in the air. Without this the dome was laid at its datum over ground thirty blocks lower and
            // the first section through it showed a slab of peat standing on nothing at all; cutting it off there
            // instead left a sheer sixteen-block wall of peat, so the surface follows the ground down over the last of
            // it, and the bog stops outright where that ground is falling away too steeply to hold any (SLOPE_GONE).
            if(surface-s.height()>MAX_DEPTH) {
                if(slope(bx,bz)>SLOPE_GONE) return null;
                surface=s.height()+MAX_DEPTH;
            }
            top=(int)Math.floor(surface);
            base=groundY;
        } else {
            double slope=slope(bx,bz);
            double thickness=mantle(b,bx+.5,bz+.5,t,slope);
            double cut=gully(b,bx+.5,bz+.5);
            // The gully floor is stripped to the mineral soil and the ground either side of it is a bare peat hag.
            if(cut>GULLY_BARE) return null;
            if(cut>GULLY_HAG) {thickness*=1-(cut-GULLY_HAG)/(GULLY_BARE-GULLY_HAG);hag=true;}
            if(thickness<1) return null;
            // Measured from the ground's own CONTINUOUS height rather than from the block it rounds to, so the peat's
            // surface is a smooth sheet a fixed depth over the hillside and its steps are that hillside's contours.
            // Rounding the thickness onto the rounded ground instead added a second set of steps of its own, and the
            // eye-level view of it was a floor of flat rectangular tables (R168).
            top=(int)Math.floor(s.height()+thickness);
            base=groundY;
            if(top<=base) return null;
        }
        // The living surface. A pool only where the bog's OWN surface is level, which on a raised bog is its crest and
        // nowhere else: a pool on a slope would be a stream, and R232 asks for still water with no inflow or outflow.
        int water=Integer.MIN_VALUE;Block surfaceBlock;boolean cotton=false;
        double pool=poolField(b,bx+.5,bz+.5);
        boolean level=false;
        if(b.raised()&&t<.80&&pool>POOL_BAR) {
            double h=surface(b,bx+.5,bz+.5,t);
            double dx=surface(b,bx+3.5,bz+.5,t(b,bx+3.5,bz+.5))-surface(b,bx-2.5,bz+.5,t(b,bx-2.5,bz+.5));
            double dz=surface(b,bx+.5,bz+3.5,t(b,bx+.5,bz+3.5))-surface(b,bx+.5,bz-2.5,t(b,bx+.5,bz-2.5));
            level=Math.hypot(dx,dz)/6<POOL_LEVEL&&h>b.datum()+1;
        }
        if(level) {
            int depth=1+(int)Math.floor(Noise.clamp((pool-POOL_BAR)/.22,0,1)*2);
            water=top-1;top=water-depth;
            if(top<=base) {top=base;water=Math.min(water,top+1);}
            surfaceBlock=Block.PEAT;// a pool's floor is bare peat, which is what makes the water read black
        } else if(hag||bare(b,bx,bz)) surfaceBlock=Block.BARE;
        else {
            double hum=Noise.value(b.seed()^0x91L,bx/4.3,0,bz/4.3)*.7+Noise.value(b.seed()^0x92L,bx/1.7,0,bz/1.7)*.3;
            surfaceBlock=hum>HUMMOCK_BAR?Block.HUMMOCK:Block.LAWN;
            // A hummock is not only a colour: sphagnum capillifolium builds tussocks that stand a foot or two over the
            // lawn, and the hummock-and-hollow relief is what a bog underfoot actually IS. The tallest of them stand a
            // block proud, which leaves every pool's rim (the lawn at the surface's own level) still holding its water.
            // A tussock stands a block over the lawn, which is what a bog underfoot is, but it has to stand in a
            // GROUP. Taking the strongest part of the four-block colour field raised whole patches together and the
            // view of it was red flat-topped plateaus; taking a two-block field instead raised single blocks scattered
            // over a flat lawn, which read as blocks dropped on the ground. Proud only well inside a hummock patch and
            // only where a three-block field agrees, so tussocks come in threes and fours with hollows between them.
            if(surfaceBlock==Block.HUMMOCK&&hum>HUMMOCK_BAR+.08&&Noise.value(b.seed()^0x95L,bx/3.4,0,bz/3.4)>HUMMOCK_PROUD) top++;
            // In stands rather than scattered: a bog's cotton grass grows where the water table is nearest the surface,
            // in patches tens of metres across, and the first plan render had it spread evenly over the whole bog as a
            // salt of white texels. The stand field decides where, and the share within a stand is what the eye reads.
            double stand=Noise.value(b.seed()^0x93L,bx/31.0,0,bz/31.0)*.7+Noise.value(b.seed()^0x94L,bx/9.0,0,bz/9.0)*.3;
            cotton=stand>COTTON_STAND
                    &&Noise.unit(b.seed()^0xC07L^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0x632BE59BD9B4E019L))
                    <COTTON_SHARE*Noise.clamp((stand-COTTON_STAND)/.25,0,1);
        }
        return new Column(b,groundY,base,Math.max(base,top),water,surfaceBlock,cotton,t);
    }
    /** The gully field at which the moss goes off the peat, and at which the peat itself is gone to the mineral soil. */
    public static final double GULLY_HAG=.78,GULLY_BARE=.90;
    /** How strongly a column has to score on the hummock field to be a red hummock rather than an ochre lawn, how
     *  strongly on the pool field to be a pool, and the share of lawn columns that carry cotton grass. */
    public static final double HUMMOCK_BAR=.14,HUMMOCK_PROUD=.18,POOL_BAR=.22,COTTON_SHARE=.17,COTTON_STAND=.16;
    /** Bare peat away from a gully: where the moss has burned or blown off, in patches a few tens of blocks across. */
    private static boolean bare(Bog b,int bx,int bz) {
        return Noise.value(b.seed()^0xBA1L,bx/26.0,0,bz/26.0)>.68;
    }

    /** Everything a bog buried that can fall inside the block rectangle, inclusive. */
    public List<Oak> oaks(int minX,int minZ,int maxX,int maxZ) {
        List<Oak> found=null;
        for(var b:near(minX,minZ,maxX,maxZ)) for(var o:layout(b).oaks)
            if(o.maxX()>=minX&&o.minX()<=maxX&&o.maxZ()>=minZ&&o.minZ()<=maxZ) {
                if(found==null) found=new ArrayList<>();
                found.add(o);
            }
        return found==null?List.of():found;
    }
    public List<Find> finds(int minX,int minZ,int maxX,int maxZ) {
        List<Find> found=null;
        for(var b:near(minX,minZ,maxX,maxZ)) for(var f:layout(b).finds)
            if(f.x()>=minX&&f.x()<=maxX&&f.z()>=minZ&&f.z()<=maxZ) {
                if(found==null) found=new ArrayList<>();
                found.add(f);
            }
        return found==null?List.of():found;
    }
    public List<Stunted> trees(int minX,int minZ,int maxX,int maxZ) {
        List<Stunted> found=null;
        for(var b:near(minX,minZ,maxX,maxZ)) for(var s:layout(b).trees)
            if(s.maxX()>=minX&&s.minX()<=maxX&&s.maxZ()>=minZ&&s.minZ()<=maxZ) {
                if(found==null) found=new ArrayList<>();
                found.add(s);
            }
        return found==null?List.of():found;
    }
    /** The bogs whose outline can reach a block rectangle. */
    public List<Bog> near(int minX,int minZ,int maxX,int maxZ) {
        if(bogs.isEmpty()) return List.of();
        var seen=new HashSet<Integer>();List<Bog> found=null;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(maxZ,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(maxX,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    if(found==null) found=new ArrayList<>();
                    found.add(bogs.get(id));
                }
            }
        return found==null?List.of():found;
    }

    /** Whether a stunted tree lays a block at (x, y, z), given the block its foot stands on. Pure, so a tree cut by a
     *  chunk border is laid identically from both sides: a trunk of {@code height} blocks and a crown of leaves round
     *  and over its top, ragged at the block and never a sphere. */
    public static Block tree(Stunted s,int foot,int x,int y,int z) {
        if(x==s.x()&&z==s.z()&&y>foot&&y<=foot+s.height()) return Block.TRUNK;
        int crownBase=foot+Math.max(2,s.height()-2);
        if(y<crownBase||y>foot+s.height()+1) return Block.NONE;
        double dx=x-s.x(),dz=z-s.z(),dy=(y-(foot+s.height()))*(s.tree()==Tree.PINE?1.25:.95);
        double r=Math.sqrt(dx*dx+dz*dz+dy*dy);
        double ragged=s.crown()*(.82+.36*Noise.unit(s.seed()^((long)x*31L)^((long)y*97L)^((long)z*131L)));
        return r<=ragged?Block.LEAVES:Block.NONE;
    }
    /** Whether a buried trunk lays a block at (x, z): the run itself and, on the thicker runs, the branch stub beside it. */
    public static boolean oak(Oak o,int x,int z) {
        if(o.alongX()) return z==o.z()&&x>=o.x()&&x<o.x()+o.length();
        return x==o.x()&&z>=o.z()&&z<o.z()+o.length();
    }
}
