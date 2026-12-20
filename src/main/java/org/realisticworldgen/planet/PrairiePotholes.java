package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R391. Prairie potholes: the pocked glacial plains of the northern grasslands -- the Dakotas, the Missouri Coteau,
 *  southern Saskatchewan and Manitoba, the Baltic and west Siberian till plains -- where thousands of small ponds and
 *  marshy hollows lie scattered across open grass.
 *
 *  THE CAUSE, and it is one event ten thousand years gone. An ice sheet does not retreat as a clean front: it stagnates,
 *  and blocks of dead ice are left buried in the drift it dropped. When those blocks melt the drift over them collapses,
 *  and what is left is a KETTLE -- a closed hollow with no outlet, because the surface is far too young to have cut one.
 *  So a pothole plain is three things at once and this rule reads all three from fields the model already carries:
 *  <ul>
 *  <li>FORMERLY GLACIATED. {@link Glaciation} routes the present ice from an accumulation of cold and snow; this reads
 *      {@link Glaciation#accumulation} TWICE at the same column -- once at the climate the planet has, which must come
 *      out ice-free, and once at {@link Glaciation#MAXIMUM_COOLING}, which must come out under ice. The country that
 *      answers one way to the first question and the other way to the second is exactly the ground the sheet covered
 *      and has left, and it falls out as a BELT round the present ice rather than as a blob, because that is what the
 *      margin of an ice sheet is. Nothing new is invented for it: it is this model's own glacier recipe asked about a
 *      colder world.</li>
 *  <li>POOR DRAINAGE. A kettle holds water because nothing drains it, and the model's priority flood already measures
 *      exactly that: {@link Drainage#spill} minus the ground is how many metres had to be added before a cell could
 *      route out at all, and {@link Drainage#order} is how far up the stream hierarchy it sits. Undrained is the larger
 *      of the two -- a closed hollow, or headwater ground with no channel through it.</li>
 *  <li>A LOWLAND PLAIN. Coarse relief of a plain ({@link #RELIEF_FLAT} to {@link #RELIEF_GONE} m) under
 *      {@link #LOWLAND} m of ground: a till plain, not a moraine ridge and not a hillside, because a slope sheds its
 *      water and holds no pond.</li>
 *  <li>AND OPEN GRASS, which is what makes it a PRAIRIE pothole and not a bog or a lake district. Read on
 *      {@link Ecoregions#aridity} between the desert edge and the forest edge -- the steppe and savanna positions the
 *      model already cuts -- and capped under {@link PeatBogs#RAIN_BAR}, the regional rainfall at which R232's peat
 *      begins to accumulate. That cap is the disjointness with the bogs stated as a clause rather than hoped for: a
 *      bog needs more rain than the ground can shed, and a prairie by definition has less. The census measures it.</li>
 *  </ul>
 *  The ground is also required to be THAWED past {@link Thermokarst#THAW_GONE}, which keeps the potholes off R223's
 *  patterned ground and off R394's thermokarst -- both of which are the same melting story on frozen ground, where
 *  this one is the same story ten thousand years finished. The three rules cut one thermal axis into three consecutive
 *  stretches, so no cell is ever two of them.
 *
 *  THE FORM. A connected run of such cells is a pothole PLAIN; each holds fields in proportion to its potential-weighted
 *  area, and a field is laid out on its first touch. Inside a field the ponds are scattered on a jittered, warped lattice
 *  whose KEEP rate follows the ground, so a field runs from stretches pocked with water to stretches of dry sod with
 *  none -- which is what dead ice buried unevenly leaves. Every pond takes its own radius from a heavy-tailed draw (a
 *  great many small ones, a few large), its own plan ellipse and bearing, its own lobed outline, and its own depth, and
 *  no two overlap: the larger always wins and the smaller is shrunk or dropped. Between them the plain is knob and
 *  kettle -- a low swell of drift a block or two either way -- with erratics standing on it, boulders of the plutonic
 *  rock the sheet carried down from the shield, which is what makes an erratic erratic.
 *
 *  AND THE SEASON IS IN THE GROUND. Every pond carries a HIGH mark, at the spring melt, and a LOW mark in late summer,
 *  and {@link #water} reads the year ({@link Year}) to say where between them the water would stand on a day. What the
 *  generator lays -- and what stays, because nothing moves water after a chunk is made -- is the year's MEAN
 *  ({@link #mean}); the ring between the mean and the high mark is laid as mud with sedge coming back into it, which is
 *  the drawdown zone a real pothole shows and the mark of how high its spring water stands. The shallowest hollows,
 *  whose mean is under their own floor, are that mud and nothing else. A seasonal pass that moved the water round
 *  players was built and removed: a pond half in unloaded chunks cannot change level all at once without standing a
 *  wall of water at the join, and water the game runs is the fault this mod does not ship.
 *
 *  Not terrain in the sampler's sense: the generator cuts the hollows and dresses the plain after the surface pass, the
 *  biome source names the ground ({@link #claims}), and the report and the census read the same answers. */
public final class PrairiePotholes {
    /** Least and greatest height of the plain over the sea, in blocks. The floor keeps the fields off the tidal flat;
     *  the ceiling is generous because a till plain is not a permafrost lowland -- the Coteau stands 600 m up. */
    public static final double ABOVE_SEA=3,LOWLAND=300;
    /** Coarse relief (m) under which the country is a plain, and over which it is broken ground that sheds its water. */
    public static final double RELIEF_FLAT=9,RELIEF_GONE=46;
    /** Metres of fill the priority flood had to add before a cell could route out: at the first it begins to read as
     *  undrained, at the second it fully does. */
    public static final double FILL_BAR=.25,FILL_FULL=2.2;
    /** Strahler order at or under which a cell is headwater ground with no organised channel through it. A young till
     *  surface has no integrated drainage at all, which is why the potholes are still there; low order is how this
     *  model says so. */
    public static final int HEAD_ORDER=3;
    /** Present-day accumulation over which the ground is still under ice, so the drift is not FORMER. Under
     *  {@link Glaciation#ICE_BAR}, deliberately: a patch of old snow is not an ice sheet, but a plain that carries one
     *  is not a prairie either. */
    public static final double ICE_NOW=.06;
    /** Accumulation at the glacial maximum at which the sheet begins to have reached a cell, and at which it fully
     *  covered it. */
    public static final double DRIFT_BAR=.05,DRIFT_FULL=.42;
    /** The thermal coordinate over which the ground carries no permafrost at all: R394's own warm end, read from
     *  R394, which in turn begins at R223's line. The three rules therefore cut one axis into three consecutive
     *  stretches and no cell can be in two of them -- patterned ground under {@link PatternedGround#FROZEN_GONE},
     *  thermokarst from there to {@link Thermokarst#THAW_GONE}, and this beyond it. That is the same country in
     *  three states: frozen, thawing, and thawed ten thousand years ago. The probe measures the disjointness. */
    public static final double THAWED=Thermokarst.THAW_GONE;
    /** Regional rainfall at or over which the ground is a peat bog's and not a prairie's: R232's own bar, read from
     *  R232. This is the disjointness with the bogs, written as a clause. */
    public static final double RAIN_CAP=PeatBogs.RAIN_BAR;
    /** The aridity the open grassland lies between: the desert/scrub edge and the savanna/forest edge, read from
     *  {@link Ecoregions} rather than written out again, so "open grass" keeps meaning what the model means by it. */
    public static double grassLow() {return Ecoregions.positionEdge(0);}
    public static double grassHigh() {return Ecoregions.positionEdge(2);}

    /** Fields per square kilometre of potential-weighted plain, and the least such area that holds one. */
    static final double DENSITY=1.8,MIN_DISTRICT=.03;
    /** Field radius bounds in blocks, before the lobed outline, and the reach of the lobes as a factor. A pothole
     *  plain is a landscape and not a landmark: the Coteau is two hundred kilometres of it. */
    public static final double RADIUS_MIN=130,RADIUS_MAX=430,REACH=1.3;
    /** Least ground between two fields' outlines, in blocks. */
    static final double GAP=90;
    /** Spacing of the ground lattice a field is laid out on, and of the bins ponds and fields are looked up in. */
    static final int LATTICE=16,BIN=32,FIELD_BIN=128;
    /** Spacing of the seed lattice the ponds are drawn from, in blocks, and how far off it a seed is thrown. */
    public static final double SPACING=19,JITTER=.47;
    /** How far the seed lattice is bent, as a share of its spacing, and over what wavelengths in blocks. */
    static final double WARP_LONG=.70,WARP_SHORT=.26,WARP_LONG_WAVE=190,WARP_SHORT_WAVE=61;
    /** The least and greatest share of seeds a stretch of a field keeps. The low end is what makes a dry run of sod
     *  between two pocked ones; the high end is never 1, because dead ice was never buried everywhere. */
    public static final double KEEP_MIN=.10,KEEP_MAX=.92;
    /** Pond radius bounds in blocks, and the power the draw is raised to: at 2.8 the great majority come out under a
     *  third of the range, which is the size distribution of a real pothole plain -- thousands of small ones and a
     *  handful of lakes. */
    public static final double POND_MIN=3.2,POND_MAX=26,POND_POWER=3.0;
    /** The deepest a pond is cut below the plain round it, and the shallowest. */
    public static final int DEPTH_MIN=1,DEPTH_MAX=5;
    /** How tall a bulrush stands, in blocks: a foot and a head, or a foot, a stem and a head. A cattail is an emergent:
     *  its head stands out of the water however deep the water it roots in, so a plant is one block taller than the
     *  water over its foot and never shorter than {@link #REED_SHORTEST}, and where that would be more than
     *  {@link #REED_TALLEST} the water is too deep for a reed and there is none. */
    public static final int REED_SHORTEST=2,REED_TALLEST=3;
    /** How much of the ground between two ponds' outlines must be left: a factor of the sum of their radii. */
    static final double POND_GAP=1.22;
    /** The steepest ground a pond is cut into, rise over run: a hollow on a slope drains out of its low side. */
    public static final double SLOPE_GONE=.12;
    /** How far the knob-and-kettle swell of the drift moves the plain, in blocks either way, and its wavelengths. */
    public static final double SWELL=2.1,SWELL_LONG=74,SWELL_SHORT=23;
    /** How far under a field's ground the biome claim reaches, and how far over it. */
    public static final int CLAIM_DEPTH=8,CLAIM_AIR=14;
    /** How much ground a field keeps off a channel, in channel widths. */
    static final double CHANNEL_CLEAR=2.0;
    private static final long SALT=0x9017_401EL;

    /** One pothole field: a tract of till plain. {@code drift} is how strongly its cell read as formerly glaciated,
     *  which sets how thickly the ponds are scattered; {@code wet} how wet the plain is, which sets how many of them
     *  hold water through the summer; {@code bearing} the turn of the seed lattice and the way the ice ran. */
    public record Field(int id,int district,int face,double x,double z,double radius,double drift,double wet,
                        double bearing,long seed) {}

    /** One pothole. {@code datum} is the plain's own ground at its middle, {@code depth} how far the hollow is cut
     *  below that, {@code oblate} its short plan axis as a share of the long one and {@code bearing} the long one's
     *  direction. {@code high} and {@code low} are the water's spring and late-summer surfaces; a pond whose low mark
     *  is under its own floor goes dry every year. */
    public record Pond(int id,int field,int face,double x,double z,double radius,double oblate,double bearing,
                       int datum,int depth,int high,int low,double reeds,long seed,
                       int minX,int minZ,int maxX,int maxZ) {
        public int floor() {return datum-depth;}
        /** Whether it ever holds standing water at all: the shallowest hollows are wet meadow and never a pond. */
        public boolean ponded() {return high>floor();}
        /** Whether it dries out completely in the year: the Class I and II wetlands of a real plain. */
        public boolean ephemeral() {return low<=floor();}
    }

    /** What the build lays at a column. SOD is the prairie turf of the plain; TILL the stony drift where the turf is
     *  thin; MUD the pond floor and the flat the water leaves when it shrinks; WATER the pond; REED the bulrush ring
     *  at the margin; GRASS and TALL_GRASS the prairie itself; ERRATIC a boulder the ice carried. */
    public enum Cover {SOD,TILL,MUD,WATER}
    public enum Plant {NONE,GRASS,TALL_GRASS,REED,DEAD_BUSH}

    /** The rule's answer at one column, or null where the field takes no ground here.
     *
     *  {@code surface} is the model's own ground; {@code top} the finished top block after the swell and the hollow;
     *  {@code pond} the basin this column stands in, or null; {@code t} how far out in it, 0 at the middle and 1 at
     *  the rim; {@code water} the top water block at the year's MEAN, or {@link Integer#MIN_VALUE}; {@code mud} how
     *  many blocks of mud lie under the top; {@code erratic} how many blocks of boulder stand on it; {@code reed} how
     *  many blocks tall the bulrush standing here is, {@link #REED_SHORTEST} to {@link #REED_TALLEST}, and 0 wherever
     *  the plant is not {@link Plant#REED}. */
    public record Ground(Field field,int surface,int top,Pond pond,double t,Cover cover,int water,int mud,
                         Plant plant,int erratic,int reed) {
        public boolean inPond() {return pond!=null;}
    }

    private final PlanetModel model;
    private record Attempt(int district,int cell,double x,double z,double radius,long seed) {}
    private record Plan(List<Attempt[]> draws,CandidateBins possible) {}
    // Clearing pending publishes the completed placement and releases the attempts and their index.
    private volatile Plan pending;
    private List<Field> fields;
    private Map<Long,int[]> bins;
    private final int districts,candidateCells;
    private String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static PrairiePotholes of(PlanetModel model) {return model.prairiePotholes();}

    PrairiePotholes(PlanetModel model) {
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
        record Candidate(int district,double radius,long seed) {}
        var candidates=new ArrayList<Candidate>();int holding=0;
        var weights=new ArrayList<double[]>();
        for(int d=0;d<members.size();d++) {
            int[] run=members.get(d);
            double area=0,total=0;double[] weight=new double[run.length];
            for(int k=0;k<run.length;k++) {
                int c=run[k];area+=potential[c]*cellArea;
                double field=RegionalTerrain.field(model.seed^SALT^0x40D1L,config,grid.face(c),grid.u(c),grid.v(c),2100);
                weight[k]=potential[c]*(.3+.7*(field+1)*.5);
                total+=weight[k];weight[k]=total;
            }
            weights.add(weight);
            long districtSeed=Noise.mix(model.seed^SALT^run[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int count=(int)Math.floor(expected)+(Noise.unit(districtSeed^1)<expected-Math.floor(expected)?1:0);
            if(count==0&&area>=MIN_DISTRICT) count=1;
            count=Math.min(count,run.length);
            if(count>0) holding++;
            for(int n=0;n<count;n++) {
                long fieldSeed=Noise.mix(districtSeed^(n+1)*0xC2B2AE3D27D4EB4FL);
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(fieldSeed^5),1.4);
                candidates.add(new Candidate(d,radius,fieldSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        // Every possible draw depends only on coarse fields. A remote biome query need not sample
        // finished columns (and build erosion tiles) anywhere on the planet to reject this feature.
        var possible=new CandidateBins();
        var draws=new ArrayList<Attempt[]>(candidates.size());
        for(var c:candidates) {
            int[] run=members.get(c.district());double[] weight=weights.get(c.district());
            var attempts=new Attempt[5];
            draws.add(attempts);
            for(int attempt=0;attempt<attempts.length;attempt++) {
                long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                double pick=Noise.unit(draw^2)*weight[weight.length-1];
                int cell=run[drawIndex(weight,pick)];
                double[] centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                double radius=c.radius()*(.72+.28*potential[cell])*(attempt<3?1:.7);
                if(radius<RADIUS_MIN*.45) break;
                attempts[attempt]=new Attempt(c.district(),cell,centre[0],centre[1],radius,c.seed());
                possible.add(centre[0],centre[1],radius);
            }
        }
        districts=holding;
        pending=new Plan(draws,possible);
    }

    boolean placed() {return pending==null;}

    /** The first cumulative weight at least as large as the draw, including ties. */
    static int drawIndex(double[] weight,double pick) {
        int lo=0,hi=weight.length-1;
        while(lo<hi) {
            int mid=(lo+hi)>>>1;
            if(weight[mid]<pick) lo=mid+1;else hi=mid;
        }
        return lo;
    }

    private boolean relevant(int minX,int minZ,int maxX,int maxZ) {
        var plan=pending;
        if(plan!=null) {
            if(!plan.possible().overlaps(minX,minZ,maxX,maxZ)) return false;
            place(plan);
        }
        return !fields.isEmpty();
    }

    // A possible hit, explicit census or warm-up still resolves every candidate in the original
    // order. Earlier acceptances affect spacing and numbering, even across district boundaries.
    private void place(Plan plan) {
        if(plan==null) return;
        synchronized(plan) {
            if(pending==null) return;
            validateAll(plan.draws());
            pending=null;
        }
    }

    private void validateAll(List<Attempt[]> draws) {
        var placed=new ArrayList<Field>();int[] rejected=new int[5];// 0 edge, 1 wet or broken centre, 2 not flat, 3 rings, 4 crowded
        for(var attempts:draws) {
            Field field=null;int reason=-1;
            for(var a:attempts) {
                if(a==null) break;
                var tried=validate(a.district(),a.cell(),a.x(),a.z(),a.radius(),a.seed(),placed);
                if(tried instanceof Field f) {field=f;break;}
                reason=(Integer)tried;
            }
            if(field==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(field);
        }
        fields=List.copyOf(placed);
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=binSpan(f.radius());
            for(int bz=bin(f.z()-span);bz<=bin(f.z()+span);bz++)
                for(int bx=bin(f.x()-span);bx<=bin(f.x()+span);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d pothole fields on %d till plains (%d plains, %d candidates, %d cells); candidates rejected: "
                        +"%d at a face edge, %d wet or broken at the centre, %d not flat enough, %d whose rings are not open ground, %d crowding a field",
                fields.size(),(int)fields.stream().mapToInt(Field::district).distinct().count(),districts,draws.size(),candidateCells,
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4]);
    }

    /** How strongly a coarse cell is pothole country, 0..1: formerly glaciated, undrained, flat, low and open grass.
     *
     *  Multiplied rather than added, so no single clause can carry the place on its own: a flat undrained grassland
     *  the ice never reached is a playa, and a glaciated plain under forest is not a prairie. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+ABOVE_SEA||h>sea+LOWLAND) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        double drift=drift(model,cell);
        if(drift<=0) return 0;
        var eco=model.ecoregions();
        // Thawed: the frozen end of this country is R223's and R394's, not this one's.
        if(eco.thermal(face,u,v,h)<=THAWED) return 0;
        // A prairie is drier than a bog. R232's own bar, so the two rules cannot both claim a cell.
        if(model.regionalMoisture(face,u,v,model.continental(cell))>=RAIN_CAP) return 0;
        double aridity=eco.aridity(face,u,v,model.moisture(cell),model.continental(cell));
        double low=grassLow(),high=grassHigh();
        double open=Noise.smooth(Noise.clamp((aridity-low)/Math.max(1e-6,(high-low)*.45),0,1))
                *(1-Noise.smooth(Noise.clamp((aridity-(high-(high-low)*.35))/Math.max(1e-6,(high-low)*.35),0,1)));
        if(open<=0) return 0;
        double flat=1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FLAT)/(RELIEF_GONE-RELIEF_FLAT),0,1));
        if(flat<=0) return 0;
        double undrained=undrained(model,cell);
        if(undrained<=0) return 0;
        return drift*flat*undrained*open;
    }
    /** How strongly a cell is ground the ICE HAS LEFT: ice-free at the climate the planet has, under ice at a glacial
     *  maximum. Read off the finished temperature and moisture fields rather than the ones {@link Glaciation} carved
     *  with, for the reason {@link Glaciers} gives about its own ice field: what a player finds on the ground is the
     *  planet as it ENDED UP, and a drift belt keyed to a pre-circulation climate would lie beside the ice rather
     *  than round it. */
    public static double drift(PlanetModel model,int cell) {
        double t=model.temperature(cell),m=model.moisture(cell);
        double now=Glaciation.accumulation(t,m,0);
        if(now>=ICE_NOW) return 0;
        double then=Glaciation.accumulation(t,m,Glaciation.MAXIMUM_COOLING);
        if(then<=DRIFT_BAR) return 0;
        return Noise.smooth(Noise.clamp((then-DRIFT_BAR)/(DRIFT_FULL-DRIFT_BAR),0,1))
                *(1-Noise.smooth(Noise.clamp(now/ICE_NOW,0,1)));
    }
    /** How poorly a cell drains, 0..1: the larger of a closed hollow the priority flood had to fill and headwater
     *  ground that no channel has organised yet. Both are {@link Drainage}'s own answers. */
    public static double undrained(PlanetModel model,int cell) {
        double fill=model.drainage.spill(cell)-model.height(cell);
        double hollow=Noise.smooth(Noise.clamp((fill-FILL_BAR)/(FILL_FULL-FILL_BAR),0,1));
        int order=model.drainage.order(cell);
        double head=order<=HEAD_ORDER?Noise.clamp((HEAD_ORDER+1.0-order)/HEAD_ORDER,0,1)*.85:0;
        return Math.max(hollow,head);
    }

    /** A field where flat, unbroken, dry grassland lies at the candidate, or the reason (an Integer) there is none. */
    private Object validate(int districtId,int cell,double x,double z,double radius,long seed,List<Field> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var at=grid.facePoint(x,z);int face=at.face();
        double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5,margin=(radius*REACH+2*SEARCH+32)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*REACH+GAP) return 4;
        double[] px=new double[9],pz=new double[9];
        for(int k=0;k<9;k++) {
            double r=k==0?0:SEARCH,angle=k==0?0:(k-1)*Math.PI/4;
            px[k]=Math.floor(x+r*Math.cos(angle))+.5;pz[k]=Math.floor(z+r*Math.sin(angle))+.5;
            if(grid.facePoint(px[k],pz[k]).face()!=face) return 0;
        }
        // The cell the centre actually lands in, snapped to a block middle and projected onto its face, must qualify:
        // the same guard R394's rule needed on CUBE, where a field drawn in one cell had its middle in the next.
        if(potential(model,grid.cellAt(Math.floor(x)+.5,Math.floor(z)+.5))<=0) return 1;
        // A rejected centre does not need the eight surrounding erosion samples.
        double low=Double.MAX_VALUE,high=-Double.MAX_VALUE;
        for(int k=0;k<9;k++) {
            var s=model.column((int)Math.floor(px[k]),(int)Math.floor(pz[k]));
            if(k==0&&!plain(s)) return 1;
            low=Math.min(low,s.height());high=Math.max(high,s.height());
        }
        if(high-low>SEARCH*.7) return 2;
        for(double share:new double[]{.5,.9}) {
            int points=8,good=0;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,qx=x+radius*share*Math.cos(angle),qz=z+radius*share*Math.sin(angle);
                if(grid.facePoint(qx,qz).face()!=face) return 0;
                // Still check every face for the census, but skip columns once the vote is settled.
                if(good>=points*.6||good+(points-a)<points*.6) continue;
                var r=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(!Double.isFinite(r.water())&&r.height()>sea+ABOVE_SEA&&r.channelDistance()>CHANNEL_CLEAR) good++;
            }
            if(good<points*.6) return 3;
        }
        long h=Noise.mix(seed^0xB01DL);
        double p=potential(model,cell);
        double wet=Noise.clamp(.30+.55*Noise.unit(h^1)+.35*p,0,1);
        double bearing=2*Math.PI*Noise.unit(h^4);
        return new Field(placed.size(),districtId,face,Math.floor(x)+.5,Math.floor(z)+.5,radius,
                Noise.clamp(drift(model,cell),0,1),wet,bearing,seed);
    }
    /** Spacing of the cross a field's centre is judged flat over, in blocks. */
    static final int SEARCH=26;
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    private static int binSpan(double radius) {return (int)Math.ceil(radius*REACH)+16;}
    private static int bin(double coordinate) {return Math.floorDiv((int)Math.floor(coordinate),FIELD_BIN);}

    /** Union of possible field bins. Pack 8 by 8 bins per word to keep this temporary index small. */
    static final class CandidateBins {
        private final Map<Long,Long> words=new HashMap<>();
        private static long bit(int bx,int bz) {return 1L<<((bz&7)*8+(bx&7));}
        void add(double x,double z,double radius) {
            // Placement snaps to block centres before indexing, including at negative bin edges.
            x=Math.floor(x)+.5;z=Math.floor(z)+.5;
            int span=binSpan(radius);
            for(int bz=bin(z-span);bz<=bin(z+span);bz++)
                for(int bx=bin(x-span);bx<=bin(x+span);bx++)
                    words.merge(key(bx>>3,bz>>3),bit(bx,bz),(a,b)->a|b);
        }
        boolean overlaps(int minX,int minZ,int maxX,int maxZ) {
            if(words.isEmpty()) return false;
            for(int bz=bin(minZ);bz<=bin(maxZ);bz++)
                for(int bx=bin(minX);bx<=bin(maxX);bx++)
                    if((words.getOrDefault(key(bx>>3,bz>>3),0L)&bit(bx,bz))!=0) return true;
            return false;
        }
    }

    public List<Field> fields() {place(pending);return fields;}
    public int districts() {return districts;}
    public int candidateCells() {return candidateCells;}
    public String census() {place(pending);return census;}

    /** Whether any field can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(!relevant(minX-1,minZ-1,minX+16,minZ+16)) return false;
        for(int bz=Math.floorDiv(minZ-1,FIELD_BIN);bz<=Math.floorDiv(minZ+16,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,FIELD_BIN);bx<=Math.floorDiv(minX+16,FIELD_BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** How far out in its field a point stands, as a share of the lobed, ragged outline along that bearing. */
    public static double t(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.20*Noise.value(f.seed()^0x31L,1.3*cx+5,0,1.3*cz+5)+.12*Noise.value(f.seed()^0x32L,2.7*cz+17,0,2.7*cx+21)
                +.06*Noise.value(f.seed()^0x33L,5.1*cx+3,0,5.1*cz+3);
        double ragged=.055*Noise.value(f.seed()^0x34L,blockX/44,0,blockZ/44)+.028*Noise.value(f.seed()^0x35L,blockX/12,0,blockZ/12);
        return r/(f.radius()*lobes)+ragged;
    }
    /** The field whose outline a column stands furthest inside, or null. */
    public Field field(int blockX,int blockZ) {
        if(!relevant(blockX,blockZ,blockX,blockZ)) return null;
        int[] ids=bins.get(key(Math.floorDiv(blockX,FIELD_BIN),Math.floorDiv(blockZ,FIELD_BIN)));
        if(ids==null) return null;
        Field best=null;double least=1;
        for(int id:ids) {
            var f=fields.get(id);
            if(Math.abs(blockX+.5-f.x())>f.radius()*REACH||Math.abs(blockZ+.5-f.z())>f.radius()*REACH) continue;
            double t=t(f,blockX+.5,blockZ+.5);
            if(t<least) {least=t;best=f;}
        }
        return best;
    }

    /** A field's layout, built on its first touch: the finished ground on a lattice, and the ponds standing in it. */
    public Layout layout(Field f) {return layouts.computeIfAbsent(f.id(),id->new Layout(this,f));}

    /** Every pond whose blocks can fall inside the block rectangle, inclusive. */
    public List<Pond> near(int minX,int minZ,int maxX,int maxZ) {
        if(!relevant(minX,minZ,maxX,maxZ)) return List.of();
        var seen=new HashSet<Integer>();List<Pond> found=null;
        for(int bz=Math.floorDiv(minZ,FIELD_BIN);bz<=Math.floorDiv(maxZ,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX,FIELD_BIN);bx<=Math.floorDiv(maxX,FIELD_BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    for(var p:layout(fields.get(id)).ponds)
                        if(p.maxX()>=minX&&p.minX()<=maxX&&p.maxZ()>=minZ&&p.minZ()<=maxZ) {
                            if(found==null) found=new ArrayList<>();
                            found.add(p);
                        }
                }
            }
        return found==null?List.of():found;
    }

    private record Held(long key,Ground ground) {}
    private final Held[] recent=new Held[1<<14];
    /** The rule's answer at a column, or null where no field takes the ground. Racy direct-mapped memo, as the fairy
     *  chimneys' and the patterned ground's are: every entry is a pure function of its column, so a lost or repeated
     *  computation changes no answer. */
    public Ground ground(int blockX,int blockZ) {
        if(placed()&&fields.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held==null||held.key()!=k) {
            var f=field(blockX,blockZ);Ground g=null;
            if(f!=null) {
                var s=model.column(blockX,blockZ);
                if(plain(s)) g=layout(f).at(blockX,blockZ,s);
            }
            recent[slot]=held=new Held(k,g);
        }
        return held.ground();
    }

    /** The biome claim at a block (a quart's centre). */
    public boolean claims(int blockX,int y,int blockZ) {
        var g=ground(blockX,blockZ);
        if(g==null) return false;
        int top=Math.max(g.top(),g.water()==Integer.MIN_VALUE?g.top():g.water());
        return y>=Math.min(g.surface(),g.top())-CLAIM_DEPTH&&y<=Math.max(g.surface(),top)+CLAIM_AIR;
    }

    /** Whether a column inside a field's outline is ground the field takes: dry land off channels, lakes and wetlands,
     *  over the sea. ONE test, read by the biome claim, the layout and the build alike, so the dressing never reaches a
     *  column the biome source calls something else. */
    boolean plain(PlanetModel.Sample s) {
        return !Double.isFinite(s.water())&&s.channelDistance()>=CHANNEL_CLEAR&&s.wetland()<Wetlands.BIOME_BAR
                &&s.height()>model.config.seaLevel()+ABOVE_SEA;
    }

    // ---- the seasonal water ----

    /** Where a pond's water stands at a moment in the year, as a block height.
     *
     *  R391: "they fill and shrink with the season". A pothole is fed by snowmelt and emptied by evaporation, so it is
     *  FULLEST in spring, falls through the summer, is lowest at the end of it and recovers a little with the autumn
     *  rain. That is one cosine of the year with its peak at the spring turn, not a saw, because the fall is gradual
     *  and the fill is not instant either. The two marks it runs between are the pond's own
     *  ({@link Pond#high}, {@link Pond#low}), fixed when it was laid out, so nothing about the season can put water
     *  over a rim or under a floor. */
    public static double surface(Pond pond,long seasonTick) {
        double phase=Year.phase(seasonTick);
        // 1 at the spring turn, 0 at the autumn one: the melt in and the drawdown out.
        double full=.5+.5*Math.cos(2*Math.PI*(phase-Year.SPRING));
        return pond.low()+(pond.high()-pond.low())*full;
    }
    /** The top water BLOCK of a pond at a moment, or {@link Integer#MIN_VALUE} where it is dry. */
    public static int water(Pond pond,long dayTime) {
        int y=(int)Math.floor(surface(pond,dayTime));
        return y<=pond.floor()?Integer.MIN_VALUE:y;
    }
    /** The water the GENERATOR lays: the year's mean, so a chunk written in winter and one written in spring read the
     *  same, and the seasonal pass has a mark to move up from and one to move down to. */
    public static int mean(Pond pond) {
        int y=(int)Math.floor((pond.high()+pond.low())/2.0);
        return y<=pond.floor()?Integer.MIN_VALUE:y;
    }

    /** A field's layout, built on its first touch. */
    public static final class Layout {
        public final Field field;
        public final List<Pond> ponds;
        final PrairiePotholes owner;
        final PlanetModel model;
        final int x0,z0,nx,nz;
        final float[] ground,flat;
        private final Map<Long,int[]> pondBins=new HashMap<>();
        public final String summary;
        /** Lattice nodes that did not become a pond, and why: 0 not kept, 1 outside the field, 2 shrunk to nothing by a
         *  larger neighbour, 3 on a slope, 4 not open plain (a channel, a lake or a wetland), 5 too near the sea. */
        public final int[] refused=new int[6];
        Layout(PrairiePotholes owner,Field f) {
            this.owner=owner;field=f;model=owner.model;int sea=model.config.seaLevel();
            int span=(int)Math.ceil(f.radius()*REACH)+2*LATTICE;
            x0=(int)Math.floor(f.x())-span;z0=(int)Math.floor(f.z())-span;
            nx=2*span/LATTICE+2;nz=nx;
            ground=new float[nx*nz];flat=new float[nx*nz];
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++)
                ground[j*nx+i]=(float)Math.max(model.column(x0+i*LATTICE,z0+j*LATTICE).height(),sea);
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                double gx=(ground[j*nx+Math.min(i+1,nx-1)]-ground[j*nx+Math.max(i-1,0)])/(2.0*LATTICE);
                double gz=(ground[Math.min(j+1,nz-1)*nx+i]-ground[Math.max(j-1,0)*nx+i])/(2.0*LATTICE);
                flat[j*nx+i]=(float)(1-Noise.smooth(Noise.clamp((Math.hypot(gx,gz)-.02)/.12,0,1)));
            }
            ponds=List.copyOf(layPonds());
            for(var p:ponds)
                for(int bz=Math.floorDiv(p.minZ(),BIN);bz<=Math.floorDiv(p.maxZ(),BIN);bz++)
                    for(int bx=Math.floorDiv(p.minX(),BIN);bx<=Math.floorDiv(p.maxX(),BIN);bx++) {
                        int[] old=pondBins.get(key(bx,bz));
                        int[] grown=old==null?new int[1]:Arrays.copyOf(old,old.length+1);
                        grown[grown.length-1]=p.id();pondBins.put(key(bx,bz),grown);
                    }
            long ponded=ponds.stream().filter(Pond::ponded).count(),dry=ponds.stream().filter(Pond::ephemeral).count();
            summary=String.format(Locale.ROOT,"%d hollows, %d holding water, %d of those drying out every year, the widest %.0f m across",
                    ponds.size(),ponded,dry,2*ponds.stream().mapToDouble(Pond::radius).max().orElse(0));
        }
        private double lattice(float[] a,double x,double z) {
            double gx=Noise.clamp((x-x0)/LATTICE,0,nx-1.001),gz=Noise.clamp((z-z0)/LATTICE,0,nz-1.001);
            int i=(int)gx,j=(int)gz;double tx=gx-i,tz=gz-j;
            return Noise.lerp(Noise.lerp(a[j*nx+i],a[j*nx+i+1],tx),Noise.lerp(a[(j+1)*nx+i],a[(j+1)*nx+i+1],tx),tz);
        }
        /** The finished ground over a point, smoothed over the lattice. */
        public double height(double x,double z) {return lattice(ground,x,z);}
        /** How flat the ground is here, 1 on a plain and 0 on a slope. */
        public double flatness(double x,double z) {return lattice(flat,x,z);}
        public double slope(double x,double z) {
            double h=LATTICE*.5;
            double gx=(height(x+h,z)-height(x-h,z))/(2*h),gz=(height(x,z+h)-height(x,z-h))/(2*h);
            return Math.hypot(gx,gz);
        }

        /** Bends a point of the pond lattice by two noise fields read where it lands, so the lattice has no straight run
         *  anywhere; the lattice is already turned by the field's own bearing, which is the way the ice ran, so it has no
         *  axis either. */
        double[] warp(double[] at) {
            double warp=SPACING*WARP_LONG,fine=SPACING*WARP_SHORT;
            double x=at[0],z=at[1];
            return new double[]{
                    x+warp*Noise.value(field.seed()^0xA1L,x/WARP_LONG_WAVE,0,z/WARP_LONG_WAVE)
                            +fine*Noise.value(field.seed()^0xA3L,x/WARP_SHORT_WAVE,0,z/WARP_SHORT_WAVE),
                    z+warp*Noise.value(field.seed()^0xA2L,x/WARP_LONG_WAVE+19,0,z/WARP_LONG_WAVE-23)
                            +fine*Noise.value(field.seed()^0xA4L,x/WARP_SHORT_WAVE-7,0,z/WARP_SHORT_WAVE+11)};
        }
        double[] unframe(double px,double pz) {
            double cb=Math.cos(field.bearing()),sb=Math.sin(field.bearing());
            return new double[]{field.x()+px*cb-pz*sb,field.z()+px*sb+pz*cb};
        }
        /** The share of lattice nodes that carry a pond here: where the dead ice was buried thickly and where it was
         *  not. A function of the node alone, so every column round a node keeps or drops it alike. */
        double keep(double px,double pz) {
            double[] at=unframe(px,pz);
            // Where the ice was buried thickly and where thinly, at two scales, so a field is pocked in tracts and not
            // evenly. The ground only tempers it: the first version multiplied it by the flatness outright, and on a
            // real till plain's gentle roll that alone kept one node in eleven -- 2,149 of 2,500 refused on SMALL,
            // fourteen ponds to a field, a prairie with a puddle in it.
            double patchy=.5+.5*(.7*Noise.value(field.seed()^0xC7L,at[0]/230,0,at[1]/230)
                    +.3*Noise.value(field.seed()^0xC8L,at[0]/83,0,at[1]/83));
            // At 1.7 the final plan of MEDIUM's richest field held about sixty ponds over seven hundred blocks of plain
            // and open water on 2.6% of the ground in spring -- a prairie with some ponds in it, not a pothole plain. At
            // 2.6 most of a field's interior is at the keep rate's top and the tracts of dry sod come from the burial
            // field's lows alone, which is where they belong.
            double buried=Noise.clamp(2.6*patchy*(.75+.25*field.drift())*(.6+.4*flatness(at[0],at[1])),0,1);
            // And thinning out toward the outline. Read off the plan, where the first field stopped at its edge as a
            // pocked disc on a smooth plain: a kettle belt fades into the plain round it, it does not end at a line.
            double edge=1-Noise.smooth(Noise.clamp((PrairiePotholes.t(field,at[0],at[1])-.72)/.28,0,1));
            return (KEEP_MIN+(KEEP_MAX-KEEP_MIN)*Noise.smooth(buried))*edge;
        }

        /** The ponds of the field: drawn on the warped lattice, thinned by the ground, sized from a heavy tail, then
         *  sorted big-first and each one shrunk or dropped where it would touch a larger neighbour. */
        private List<Pond> layPonds() {
            int sea=model.config.seaLevel();
            double reach=field.radius()*REACH;
            int span=(int)Math.ceil(reach/SPACING)+3;
            record Draw(double x,double z,double radius,double oblate,double bearing,long seed) {}
            var draws=new ArrayList<Draw>();
            for(int j=-span;j<=span;j++) for(int i=-span;i<=span;i++) {
                long h=Noise.mix(field.seed()^0x5EEDL^(i*0x9E3779B97F4A7C15L)^(j*0xC2B2AE3D27D4EB4FL));
                double px=(i+.5+JITTER*(2*Noise.unit(h^1)-1))*SPACING,pz=(j+.5+JITTER*(2*Noise.unit(h^2)-1))*SPACING;
                if(Noise.unit(h^3)>=keep(px,pz)) {refused[0]++;continue;}
                double[] at=warp(unframe(px,pz));
                if(PrairiePotholes.t(field,at[0],at[1])>=1) {refused[1]++;continue;}
                double radius=POND_MIN+(POND_MAX-POND_MIN)*Math.pow(Noise.unit(h^4),POND_POWER);
                double oblate=.48+.52*Noise.unit(h^5);
                double bearing=2*Math.PI*Noise.unit(h^6);
                draws.add(new Draw(Math.floor(at[0])+.5,Math.floor(at[1])+.5,radius,oblate,bearing,h));
            }
            draws.sort(Comparator.comparingDouble(Draw::radius).reversed().thenComparingLong(Draw::seed));
            var kept=new ArrayList<Pond>();
            for(var d:draws) {
                double radius=d.radius();
                for(var o:kept) {
                    double gap=Math.hypot(o.x()-d.x(),o.z()-d.z())/POND_GAP-o.radius();
                    if(gap<radius) radius=gap;
                }
                if(radius<POND_MIN) {refused[2]++;continue;}
                if(slope(d.x(),d.z())>SLOPE_GONE) {refused[3]++;continue;}
                int bx=(int)Math.floor(d.x()),bz=(int)Math.floor(d.z());
                var s=model.column(bx,bz);
                if(!owner.plain(s)) {refused[4]++;continue;}
                // THE DATUM IS THE RIM'S LOWEST POINT, not the ground at the middle. Water stands level, so a pond is only
                // as full as its lowest lip lets it be; a datum read at the middle put the surface over the rim wherever
                // the plain's swell fell away on one side, and that water had nothing holding it.
                int datum=Integer.MAX_VALUE;
                boolean crossed=false;
                double cb=Math.cos(d.bearing()),sb=Math.sin(d.bearing());
                for(int a=0;a<16;a++) for(double share:new double[]{.95,1.2,1.45}) {
                    double ux=Math.cos(a*Math.PI/8)*radius*share,uz=Math.sin(a*Math.PI/8)*radius*share*d.oblate();
                    double qx=d.x()+ux*cb-uz*sb,qz=d.z()+ux*sb+uz*cb;
                    datum=Math.min(datum,(int)Math.floor(height(qx,qz)+swell(qx,qz)));
                    // A kettle is a CLOSED hollow. One whose rim a stream or a lake crosses is not one, and the section
                    // drew exactly that: a pond cut against a river's bank, with the channel's vertical wall for a shore.
                    // And wholly inside its field: past the outline nothing lays a lip, so a pond there has no rim.
                    if(PrairiePotholes.t(field,qx,qz)>=.97) crossed=true;
                    if(share==1.2) {
                        var rim=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                        if(Double.isFinite(rim.water())||rim.channelDistance()<3.5) crossed=true;
                    }
                }
                if(crossed) {refused[4]++;continue;}
                if(datum<=sea+ABOVE_SEA) {refused[5]++;continue;}
                // Depth follows size, because a bigger block of dead ice left a deeper hole, with a real spread on it.
                double scale=Math.pow((radius-POND_MIN)/(POND_MAX-POND_MIN),.6);
                int depth=(int)Math.round(Noise.clamp(DEPTH_MIN+ (DEPTH_MAX-DEPTH_MIN)*scale*(.55+.75*Noise.unit(d.seed()^7)),
                        DEPTH_MIN,DEPTH_MAX));
                // The spring mark: a pothole brims to just under the sod it is cut into, and a shallow scrape brims to
                // its own floor, which is a wet meadow and not a pond.
                int high=datum-1;
                // The late-summer mark, from how wet the plain is and the pond's own draw: the shallow ones go dry and
                // the deep ones only shrink, which is a real plain's Class I to Class V in one arithmetic.
                // Never more than .78, so every pond deep enough to lose a block in a summer does: the first version let
                // the wettest field's ponds hold their spring mark all year, and its late-summer plan was the spring plan.
                double hold=Noise.clamp(.22+.62*field.wet()*(.35+.95*Noise.unit(d.seed()^8))+.20*scale,0,.78);
                // Nudged up before it is floored: floored bare, every two-block hollow came out ephemeral whatever its
                // draw, and 659 of MEDIUM's 692 wet hollows dried out -- a plain of scrapes with no permanent pond.
                int low=datum-depth+(int)Math.floor((high-(datum-depth))*hold+.35);
                if(low>high) low=high;
                double reeds=Noise.clamp(.35+.55*field.wet()*(.4+1.0*Noise.unit(d.seed()^9)),0,1);
                // The box a pond is looked up in reaches past the furthest a lobed, ragged outline can go (the lobes
                // add up to .39 of the radius and the ragged edge another .135 of the outline), and past the lip round it.
                int r=(int)Math.ceil(radius*1.75)+5;
                kept.add(new Pond(kept.size(),field.id(),field.face(),d.x(),d.z(),radius,d.oblate(),d.bearing(),
                        datum,depth,high,low,reeds,d.seed(),bx-r,bz-r,bx+r,bz+r));
            }
            return kept;
        }

        /** The low swell of the drift between the ponds: knob and kettle, a block or two either way over tens of blocks,
         *  which is what an ice sheet leaves and what makes a till plain read as one rather than as a table. */
        public double swell(double x,double z) {
            double n=.68*Noise.value(field.seed()^0x5E11L,x/SWELL_LONG,0,z/SWELL_LONG)
                    +.32*Noise.value(field.seed()^0x5E12L,x/SWELL_SHORT,0,z/SWELL_SHORT);
            return SWELL*n*(1-Noise.smooth(Noise.clamp((PrairiePotholes.t(field,x,z)-.55)/.45,0,1)));
        }

        /** Every pond whose box covers a column, nearest first: the layout's own lookup. */
        public List<Pond> at(int blockX,int blockZ) {
            int[] ids=pondBins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
            if(ids==null) return List.of();
            List<Pond> found=null;
            for(int id:ids) {
                var p=ponds.get(id);
                if(blockX<p.minX()||blockX>p.maxX()||blockZ<p.minZ()||blockZ>p.maxZ()) continue;
                if(found==null) found=new ArrayList<>(2);
                found.add(p);
            }
            return found==null?List.of():found;
        }

        /** The rule's answer at a column. */
        public Ground at(int blockX,int blockZ,PlanetModel.Sample s) {
            double x=blockX+.5,z=blockZ+.5;
            if(PrairiePotholes.t(field,x,z)>=1) return null;
            // The ground the density actually leaves (floor(height + .5), Sample.top), and the plain's swell over it.
            int surface=s.top(model.config.seaLevel());
            int plain=(int)Math.floor(s.height()+.5+swell(x,z));
            Pond in=null;double least=Double.MAX_VALUE;
            for(var p:at(blockX,blockZ)) {
                double t=depthAt(p,x,z);
                if(t<least) {least=t;in=p;}
            }
            if(in==null||least>=1) {
                // THE LIP. Every column round a pond's water stands at least a block over that pond's spring mark, so the
                // water is held: the datum is already the rim's lowest point on the plain's smooth field, and this catches
                // the block-scale ground between those samples. Rare, and a block at most where it happens.
                int lip=plain;
                for(var p:at(blockX,blockZ)) {
                    if(!p.ponded()) continue;
                    double reach=1+Math.max(.45,2.6/p.radius());
                    if(depthAt(p,x,z)<reach) lip=Math.max(lip,p.high()+1);
                }
                return new Ground(field,surface,lip,null,1,cover(x,z,lip),Integer.MIN_VALUE,0,plant(x,z,lip),
                        erratic(blockX,blockZ,lip),0);
            }
            double t=least;
            // The basin's profile: a flat floor and a bank that comes down to it over a couple of blocks of plan for
            // every block of depth. The first profile cut the whole depth in the outer tenth of the radius, and the eye
            // views showed every pond as a hole with vertical dirt walls, which a kettle in grassland is not.
            // Wide, because a pothole is a saucer: the late-summer plan barely differed from the spring one while the bank
            // was steep, since a block of drawdown bared a ring one column wide. On a real plain a pond loses half its
            // area before it loses half its depth, and that is what makes the season visible from the air.
            double bank=Noise.clamp(4.2*in.depth()/in.radius(),.38,1);
            // And the bank is drawn from THIS column's own plain down to the floor, not from the datum. The datum is the
            // rim's lowest point, so on a plain with any fall across it the uphill rim stands blocks over it; cut from
            // the datum, the section showed that side as a four-block vertical wall with the pond sunk in a pit below it.
            int floorY=in.floor();
            double rise=Noise.smooth(Noise.clamp((t-(1-bank))/bank,0,1));
            int top=Math.min(plain,(int)Math.round(floorY+Math.max(0,plain-floorY)*rise));
            int cut=Math.max(0,plain-top);
            int water=mean(in);
            int mud=top<=in.high()?Math.min(4,1+cut):0;
            Cover cover;Plant plant=Plant.NONE;
            if(water!=Integer.MIN_VALUE&&top<water) cover=Cover.WATER;
            // Under the spring mark and over the water that is there today: the drawdown ring, mud with sedge coming
            // back into it. Over the spring mark: the bank, which is turf.
            else if(top<=in.high()) {
                cover=Cover.MUD;
                if(Noise.unit(Noise.mix(in.seed()^0x5ED6L^((long)blockX*0x9E3779B97F4A7C15L)^((long)blockZ*0x632BE59BD9B4E019L)))<.38)
                    plant=Plant.GRASS;
            }
            else cover=Cover.SOD;
            // The reed ring: bulrush standing in the shallows and on the wet margin, from a little under the mean
            // surface to a block over the high mark, never a closed ring -- its density is a field round the pond, so
            // one side is a bed and the other is open shore.
            if(cover!=Cover.SOD&&cover!=Cover.TILL) {
                double band=in.high()-top;
                if(band>=-1&&band<=Math.max(2,in.depth()-1)+1) {
                    double thick=in.reeds()*(.35+.75*(.5+.5*Noise.value(in.seed()^0x5EA1L,x/9.5,0,z/9.5)))
                            *(.55+.6*Noise.value(in.seed()^0x5EA2L,x/3.1,0,z/3.1)+.45);
                    thick*=1-Noise.smooth(Noise.clamp((Math.abs(band-.8)-.6)/2.2,0,1));
                    if(Noise.unit(Noise.mix(in.seed()^0x21EDL^((long)blockX*0x9E3779B97F4A7C15L)^((long)blockZ*0xC2B2AE3D27D4EB4FL)))<thick)
                        plant=Plant.REED;
                }
            }
            int reed=0;
            if(plant==Plant.REED) {
                reed=reedHeight(in,blockX,blockZ,water!=Integer.MIN_VALUE&&water>top?water-top:0);
                if(reed==0) plant=Plant.NONE;
            }
            if(plant!=Plant.REED&&(cover==Cover.SOD||cover==Cover.TILL)) plant=plant(x,z,top);
            return new Ground(field,surface,top,in,t,cover,water,mud,plant,
                    cover==Cover.SOD||cover==Cover.TILL?erratic(blockX,blockZ,top):0,reed);
        }

        /** How tall the bulrush standing in {@code depth} blocks of water is ({@link #REED_SHORTEST} to
         *  {@link #REED_TALLEST}), or 0 where the water is too deep for any reed to stand out of it.
         *
         *  The head is out of the water always, so the water sets the least a plant can be; over that, a stand's
         *  VIGOUR decides whether it is a block taller. Cattail spreads by its rhizome, so a bed is a few clones, each
         *  a patch of plants of one height -- a field a few blocks across -- with the odd plant of each patch taller or
         *  shorter than its neighbours, which is the jitter. So heights come in patches, never alternate block by block,
         *  and never stand in rows; and the deeper the water, the taller the plants, which is what a real bed does. */
        int reedHeight(Pond in,int blockX,int blockZ,int depth) {
            int least=Math.max(REED_SHORTEST,depth+1);
            if(least>REED_TALLEST) return 0;
            double clone=.5+.5*Noise.value(in.seed()^0x5EA3L,blockX/5.5,0,blockZ/5.5);
            double jitter=Noise.unit(Noise.mix(in.seed()^0x7A11L^((long)blockX*0x632BE59BD9B4E019L)^((long)blockZ*0x9E3779B97F4A7C15L)));
            double vigour=.7*clone+.3*jitter;
            return Math.min(REED_TALLEST,least+(vigour>.5?1:0));
        }

        /** How far out in a pond's lobed plan ellipse a point stands: under 1 inside it. */
        public double depthAt(Pond p,double x,double z) {
            double dx=x-p.x(),dz=z-p.z();
            double cb=Math.cos(p.bearing()),sb=Math.sin(p.bearing());
            double ax=dx*cb+dz*sb,az=(-dx*sb+dz*cb)/Math.max(.25,p.oblate());
            double r=Math.hypot(ax,az);
            if(r<1e-6) return 0;
            double cx=ax/r,cz=az/r;
            // A kettle's outline is lobed, because the ice block that made it was: two harmonics round the bearing and
            // a block-scale ragged edge, so no pond is a drawn circle and no two are the same shape.
            double lobes=1+.26*Noise.value(p.seed()^0x71L,1.7*cx+11,0,1.7*cz+11)+.13*Noise.value(p.seed()^0x72L,3.3*cz+29,0,3.3*cx+7);
            double ragged=.09*Noise.value(p.seed()^0x73L,x/5.5,0,z/5.5)+.045*Noise.value(p.seed()^0x74L,x/2.2,0,z/2.2);
            return r/Math.max(1,p.radius()*lobes)+ragged;
        }

        /** What the top block of the dry plain is: prairie turf over most of it, stony till where the sod is thin. */
        private Cover cover(double x,double z,int top) {
            // Broad and rare: the first version laid it at a thirteen-block wavelength over a fifth of the plain, and the
            // plan read as confetti on a lawn. Stone shows through prairie turf on the crests of the knobs and not
            // anywhere else, so it follows the swell's highs, and it is gone toward the outline so the field's edge is
            // not drawn in gravel.
            double thin=.5+.5*(.7*Noise.value(field.seed()^0x7110L,x/31,0,z/31)+.3*Noise.value(field.seed()^0x7111L,x/8.5,0,z/8.5));
            double knob=Noise.clamp(swell(x,z)/SWELL,0,1);
            double edge=1-Noise.smooth(Noise.clamp((PrairiePotholes.t(field,x,z)-.6)/.3,0,1));
            return thin*(.55+.45*knob)*edge>.60?Cover.TILL:Cover.SOD;
        }
        /** The prairie: grass nearly everywhere, tall grass in the damp swales, a dead bush on the driest knob. */
        private Plant plant(double x,double z,int top) {
            long h=Noise.mix(field.seed()^0x9B7L^((long)Math.floor(x)*0x9E3779B97F4A7C15L)^((long)Math.floor(z)*0xC2B2AE3D27D4EB4FL));
            double cover=.34+.22*Noise.value(field.seed()^0x9A1L,x/37,0,z/37)+.10*Noise.value(field.seed()^0x9A2L,x/9,0,z/9);
            double u=Noise.unit(h);
            if(u>=cover) return Plant.NONE;
            // Tall grass is rare, in the damp swales only. Vanilla's is two blocks, over a player's head, and at a
            // quarter of the cover the shore views were a wall of it; a mixed-grass prairie is knee to waist high.
            double tallness=Noise.clamp(.02+.10*Noise.value(field.seed()^0x9A3L,x/21,0,z/21),0,.12);
            if(u<cover*tallness) return Plant.TALL_GRASS;
            return u>cover*.985?Plant.DEAD_BUSH:Plant.GRASS;
        }
        /** How many blocks of boulder stand on a column: an erratic, rare and never in a row. */
        private int erratic(int blockX,int blockZ,int top) {
            long h=Noise.mix(field.seed()^0xE44AL^((long)blockX*0x9E3779B97F4A7C15L)^((long)blockZ*0xC2B2AE3D27D4EB4FL));
            double rate=.0016*(.3+1.7*(.5+.5*Noise.value(field.seed()^0xE44BL,blockX/160.0,0,blockZ/160.0)));
            if(Noise.unit(h)>=rate) return 0;
            return 1+(Noise.unit(h^1)<.34?1:0)+(Noise.unit(h^2)<.10?1:0);
        }
    }
}
