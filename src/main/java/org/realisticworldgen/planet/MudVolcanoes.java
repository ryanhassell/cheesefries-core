package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R224. Mud volcanoes: the gryphons, salses and cones of Gobustan, Dashgil and Absheron, where gas pressure in buried soft
 *  sediment drives grey mud to the surface and builds hills out of it.
 *
 *  THE CAUSE. A mud volcano is not igneous and has nothing to do with heat. A thick pile of young, water-rich mud is buried
 *  faster than its water can escape, so the pore fluid carries part of the overburden and the mud stays soupy kilometres down;
 *  methane generated in it charges that fluid; and then the pile is SQUEEZED, which is why the world's mud volcano provinces
 *  are the young fold-thrust belts and their forelands — Azerbaijan and the South Caspian, Trinidad, Taiwan, Sicily, the
 *  Makran, Romania. The mud finds a fault and comes up it, and what it builds at the top depends on how much of it arrives: a
 *  pool where the flow is slow, a knee-high spire where it is a trickle, a hill tens of blocks tall where a whole conduit
 *  erupts for centuries. So a field needs, one clause each, fields the model already has:
 *  <ul>
 *  <li>SOFT SEDIMENT: a sedimentary or alluvial province ({@link Geology.Province#SEDIMENTARY}, {@link Geology.Province#ALLUVIUM})
 *      whose stratigraphic column is led by mudstone and at least half mudstone ({@link #mudPile}), in a district massive in
 *      that lead rock rather than in its sandstone interbeds ({@link Lithology.Profile#lead} over its contact, which for a
 *      mudstone-led column sits at .5): the ground under a field is mud all the way down, not a sand basin with mud partings.</li>
 *  <li>PRESSURE: the cell is caught in a compressional belt ({@link PlateSystem.Boundary#CONVERGENT}) and carries that belt's
 *      deformation load ({@link PlanetModel#uplift}, from {@link #UPLIFT_LOW} and full at {@link #UPLIFT_FULL}). Geology's own
 *      classification puts the belt's core in METAMORPHIC over an uplift of 42, so what is left to this rule is exactly the
 *      deformed young sediment of the belt's flanks and foreland, which is where mud volcanoes are.</li>
 *  <li>A BASIN, not a range: the coarse relief is a plain's or a low hill country's ({@link #RELIEF_FULL} to
 *      {@link #RELIEF_GONE}). A conduit that must lift mud over a mountain does not reach the top of it.</li>
 *  <li>NOT FROZEN: permafrost caps a vent ({@link Ecoregions#thermal}), the fairy chimneys' own line.</li>
 *  </ul>
 *  A connected run of such cells is a mud province, given fields in proportion to its potential-weighted area. A field's centre
 *  is searched round a drawn point for gentle, dry ground over the sea, never placed on a lattice.
 *
 *  THE FORM. A field is laid out once, on its first touch ({@link Layout}). Vents are a cluster process: sites scattered over
 *  the field and thinned by how gentle and how low the ground is, each throwing a skewed number of vents at Gaussian offsets,
 *  and a vent's size is drawn from a strongly skewed law, so a field is mostly ankle- and knee-high gryphons and flat pools
 *  with a few real hills among them — which is what a mud volcano field looks like and what {@link Kind} names. A vent stands
 *  on the ground, or on the FLANK of a bigger one already placed (gryphons cluster on the shoulders of the big cones), never
 *  inside another's crater.
 *
 *  Each edifice is a HEIGHT FIELD rather than a carved solid, so nothing it lays can float: {@link #column} answers, for one
 *  block column, how far the solid body stands over the vent's base, whether the crater cuts the ground there, where the mud
 *  pool stands, and how much drying mud the tongues drape over whatever surface is underneath. The body is a lobed dome whose
 *  flanks are gullied by the mud that has run down them; the summit carries a crater, breached on one bearing where the pool
 *  overflows; and from that breach and a few other rim points, tongues of mud wander down the flanks and out onto the plain,
 *  fresh and grey at the head, pale and cracked at the toe and along both margins.
 *
 *  Not terrain in the sampler's sense: the generator builds the field and dresses its ground after the surface pass, the biome
 *  source names it ({@link #claims}), and the report and census read the same answers. */
public final class MudVolcanoes {
    /** Least height of a field's ground over the sea, in blocks. Gobustan stands within tens of metres of the Caspian. */
    public static final double ABOVE_SEA=4;
    /** A district is massive in its column's lead rock where the painter's lead field is over its contact: for a mudstone-led
     *  column that contact is {@link Lithology.Profile#MUDSTONE_SECOND} (.5), dithered by .08, so the pile is whole from
     *  {@link #MUD_FULL} up and gone under {@link #MUD_BAR}. */
    public static final double MUD_BAR=.46,MUD_FULL=.58;
    /** The deformation load at which a belt is squeezing its sediment, and at which it is squeezing it hard. Over 42 the
     *  model's own classification calls the ground metamorphic and there is no soft sediment left to erupt. */
    public static final double UPLIFT_LOW=8,UPLIFT_FULL=22;
    /** Coarse relief (m) under which the country is a basin or low hills, and over which it is a range. */
    static final double RELIEF_FULL=34,RELIEF_GONE=80;
    /** The thermal coordinate at which frozen ground gives way: the polar band ends at -.40. */
    public static final double COLD_GONE=-.46,COLD_FULL=-.30;
    /** Fields per square kilometre of potential-weighted province, and the least such area that holds one. */
    static final double DENSITY=1.0,MIN_PROVINCE=.010;
    /** Field radius bounds in blocks, before the lobed outline; the reach of the lobes as a factor. */
    public static final double RADIUS_MIN=56,RADIUS_MAX=170,REACH=1.4;
    /** Least ground between two fields' outlines, in blocks. */
    static final double GAP=56;
    /** The tallest a cone stands over its base, in blocks. */
    public static final int MAX_HEIGHT=30;
    /** The steepest ground, rise over run on the lattice, a field's centre and a vent will stand on. Mud spreads; it does not
     *  build a cone on a hillside. */
    static final double STEEP=.40;
    /** Spacing of the lattice a field's ground is read on, and the bins vents and fields are looked up in, in blocks. */
    static final int LATTICE=12,BIN=32,FIELD_BIN=64;
    /** Ground per vent site at full vigour, in square blocks. */
    static final double VENT_AREA=820;
    /** How far a tongue of mud can run past its cone's foot, as a share of that foot. */
    static final double TONGUE_REACH=.45;
    private static final long SALT=0x6D0D_5CA1L;

    /** One field. {@code vigour} how hard the province is being squeezed, which decides how many vents it holds and how big the
     *  biggest of them is; {@code moisture} for the grass on what ground the mud has not taken. */
    public record Field(int id,int province,int face,double x,double z,double radius,double vigour,double moisture,long seed) {}

    /** What an edifice is, by how much mud reaches the top of its conduit. A POOL is a salse: a pan of grey mud at ground level
     *  behind a rim a block high, bubbling, with no cone at all. A GRYPHON is the trickle's answer: a steep little spire a block
     *  or three high with a vent the size of a bucket on top. A MOUND is a broad, low hill with a real crater. A CONE is the
     *  hill proper, tens of blocks tall, with tongues down its flanks. A CALDERA is a cone whose summit has collapsed into a
     *  broad flat crater floor holding a lake of mud. */
    public enum Kind {POOL,GRYPHON,MOUND,CONE,CALDERA}

    /** One tongue of mud that has run out of a crater: a wandering ribbon of points from the rim outward, each with a half
     *  width, a thickness and how fresh the mud is there. */
    public record Tongue(double[] px,double[] pz,double[] half,double[] thick,double[] wet,double minX,double minZ,double maxX,double maxZ) {}

    /** One edifice. {@code base} is the block its foot stands on — the ground, or the flank of a bigger one it stands on.
     *  {@code height} is the rise of its SUMMIT -- its crater rim, the highest mud a player sees -- over that base, which is the
     *  number the census and {@link Kind} are read on; {@code apex} is the taller, virtual apex the dome curve is drawn from,
     *  chosen so the curve passes through the summit at the crater rim. A dome drawn to the summit height instead put every
     *  crater floor ABOVE its own rim and left every cone a flat table with no crater in it at all, which is what the first
     *  sections showed. {@code r0} is the mean foot radius (the outline is lobed round it), {@code power} how fast the dome
     *  falls (over 1: steep at the summit, feathering out at the foot), {@code craterR} the crater radius and
     *  {@code craterFloor} its floor as a rise over the base (negative where the crater is cut into the ground, which is what
     *  a salse is), {@code pool} the level the mud stands at in it, {@code breach} the bearing the rim is cut down on and
     *  {@code breachWidth} how wide that notch is. */
    public record Volcano(int id,Kind kind,double x,double z,int base,double height,double apex,double r0,double power,
                          double craterR,double craterFloor,double pool,double breach,double breachWidth,double gully,
                          Tongue[] tongues,long seed,int top,int minX,int minZ,int maxX,int maxZ) {
        /** How far out the body and its tongues reach from the axis, in blocks. */
        public double reach() {return (maxX-minX)*.5;}
    }

    /** What one edifice puts in one block column. {@code cone} the rise of its solid body over its base, negative where its
     *  crater is cut below that base; {@code crater} whether the column stands inside the crater, so the ground over the body
     *  is cut away; {@code pool} the rise the mud pool's top stands at, NaN where no pool stands here; {@code drape} the
     *  thickness in blocks of drying mud the tongues lay over whatever surface is underneath, 0 off every tongue; {@code wet}
     *  1 where the mud at the top is fresh grey mud and 0 where it has dried to a pale cracked crust. */
    public record Column(double cone,boolean crater,double pool,double drape,double wet) {}

    private final PlanetModel model;
    private final List<Field> fields;
    private final Map<Long,int[]> bins;
    private final int provinces,candidateCells;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static MudVolcanoes of(PlanetModel model) {return model.mudVolcanoes();}

    MudVolcanoes(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        float[] potential=new float[grid.count];int cells=0;
        for(int i=0;i<grid.count;i++) {potential[i]=(float)potential(model,i);if(potential[i]>0) cells++;}
        candidateCells=cells;
        int[] province=new int[grid.count];Arrays.fill(province,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<=0||province[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;province[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&potential[to]>0&&province[to]<0) {province[to]=id;queue[tail++]=to;}
                }
            }
            int[] run=Arrays.copyOf(queue,tail);Arrays.sort(run);members.add(run);
        }
        record Candidate(int province,double radius,long seed) {}
        var candidates=new ArrayList<Candidate>();int holding=0;
        var weights=new ArrayList<double[]>();
        for(int d=0;d<members.size();d++) {
            int[] run=members.get(d);
            double area=0,total=0;double[] weight=new double[run.length];
            for(int k=0;k<run.length;k++) {
                int c=run[k];area+=potential[c]*cellArea;
                // A province is not uniformly gassy: the fields gather where a regional field says the conduits are.
                double field=RegionalTerrain.field(model.seed^SALT^0x9A17L,config,grid.face(c),grid.u(c),grid.v(c),2300);
                weight[k]=potential[c]*(.3+.7*(field+1)*.5);
                total+=weight[k];weight[k]=total;
            }
            weights.add(weight);
            long provinceSeed=Noise.mix(model.seed^SALT^run[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int count=(int)Math.floor(expected)+(Noise.unit(provinceSeed^1)<expected-Math.floor(expected)?1:0);
            if(count==0&&area>=MIN_PROVINCE) count=1;
            count=Math.min(count,run.length);
            if(count>0) holding++;
            for(int n=0;n<count;n++) {
                long fieldSeed=Noise.mix(provinceSeed^(n+1)*0xC2B2AE3D27D4EB4FL);
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(fieldSeed^5),1.6);
                candidates.add(new Candidate(d,radius,fieldSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Field>();int[] rejected=new int[6];// 0 edge, 1 wet, low or channelled, 2 too steep, 3 rings, 4 crowded, 5 centre moved off the country
        for(var c:candidates) {
            int[] run=members.get(c.province());double[] weight=weights.get(c.province());
            Field field=null;int reason=-1;double radius=c.radius();int cell=-1;double[] centre=null;
            for(int attempt=0;attempt<6&&field==null;attempt++) {
                if(centre==null||reason!=3) {
                    long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                    double pick=Noise.unit(draw^2)*weight[weight.length-1];
                    int k=0;while(k<run.length-1&&weight[k]<pick) k++;
                    cell=run[k];
                    centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                    radius=c.radius()*(.6+.4*potential[cell]);
                } else radius*=.75;
                if(radius<RADIUS_MIN*.7) break;
                var tried=validate(c.province(),cell,centre[0],centre[1],radius,c.seed(),placed);
                if(tried instanceof Field f) field=f;
                else {reason=(Integer)tried;if(reason==3&&lastCentre!=null) centre=lastCentre;}
            }
            if(field==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(field);
        }
        fields=List.copyOf(placed);provinces=holding;
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=(int)Math.ceil(f.radius()*REACH*1.2)+64;
            for(int bz=Math.floorDiv((int)Math.floor(f.z()-span),FIELD_BIN);bz<=Math.floorDiv((int)Math.floor(f.z()+span),FIELD_BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x()-span),FIELD_BIN);bx<=Math.floorDiv((int)Math.floor(f.x()+span),FIELD_BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d mud volcano fields in %d mud provinces (%d provinces, %d candidates); candidates rejected: %d at a face edge, "
                        +"%d wet, low or on a channel at the centre, %d on ground too steep to build a cone on, %d whose rings are not dry land, %d crowding a field, "
                        +"%d whose centre the search moved off mud volcano country",
                fields.size(),fields.stream().mapToInt(Field::province).distinct().count(),holding,candidates.size(),
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],rejected[5]);
    }
    /** The column the last refused search settled on, so a field refused for its rings shrinks about the same column. */
    private double[] lastCentre;

    /** How strongly a coarse cell is mud volcano country, 0..1: a thick mud pile in a squeezed basin, unfrozen, over the sea. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        if(model.height(cell)<=sea+ABOVE_SEA) return 0;
        var p=model.geology.province(cell);
        if(p!=Geology.Province.SEDIMENTARY&&p!=Geology.Province.ALLUVIUM) return 0;
        if(!mudPile(model.lithology.sequence(cell))) return 0;
        if(model.boundary(cell)!=PlateSystem.Boundary.CONVERGENT.ordinal()) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        double pile=Noise.smooth(Noise.clamp((model.lithology.profile(cell,face,u,v).lead()-MUD_BAR)/(MUD_FULL-MUD_BAR),0,1));
        if(pile<=0) return 0;
        double squeeze=Noise.smooth(Noise.clamp((model.uplift(cell)-UPLIFT_LOW)/(UPLIFT_FULL-UPLIFT_LOW),0,1));
        if(squeeze<=0) return 0;
        double basin=1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FULL)/(RELIEF_GONE-RELIEF_FULL),0,1));
        if(basin<=0) return 0;
        var eco=model.ecoregions();
        double thaw=Noise.smooth(Noise.clamp((eco.thermal(face,u,v,model.height(cell))-COLD_GONE)/(COLD_FULL-COLD_GONE),0,1));
        return pile*squeeze*basin*thaw;
    }
    /** Whether a stratigraphic column is a pile of soft mud: led by mudstone and at least half of it, which is the sedimentary
     *  province's two weak sequences and the alluvial one, and not its sandstone-led third. */
    public static boolean mudPile(Lithology.Unit[] sequence) {
        if(sequence[0]!=Lithology.Unit.MUDSTONE) return false;
        int mud=0;for(var unit:sequence) if(unit==Lithology.Unit.MUDSTONE) mud++;
        return 2*mud>=sequence.length;
    }

    /** A field where gentle, dry ground lies near the candidate, or the reason (an Integer) there is none.
     *
     *  Column samples are what siting costs, so the search reads one five-point cross {@link #SEARCH} blocks apart and the four
     *  columns round each point that give its slope, and nothing else before the rings. */
    private Object validate(int provinceId,int cell,double x,double z,double radius,long seed,List<Field> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var at=grid.facePoint(x,z);int face=at.face();
        double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5,margin=(radius*REACH+2*SEARCH+40)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        // Crowding first, at the drawn point with the search's reach allowed for: it costs no sample.
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*REACH+GAP-2*SEARCH) return 4;
        int reason=1;double bestScore=-1,bestX=0,bestZ=0;PlanetModel.Sample best=null;
        for(int k=0;k<5;k++) {
            double r=k==0?0:SEARCH,angle=k==0?0:(k-1)*Math.PI/2;
            double px=Math.floor(x+r*Math.cos(angle))+.5,pz=Math.floor(z+r*Math.sin(angle))+.5;
            if(grid.facePoint(px,pz).face()!=face) return 0;
            int bx=(int)Math.floor(px),bz=(int)Math.floor(pz);
            // R202. The search may move the centre up to SEARCH blocks off the cell that drew it, and the cause has to
            // be true WHERE THE FIELD STANDS, not where it was drawn. On SMALL a cell is 64 m, so a 26-block step
            // routinely lands in the next cell, and MudVolcanoTests caught exactly that: "SMALL field 0 is not on mud
            // volcano country", a field whose recorded centre had drifted off the mud pile that justified it. The
            // bigger presets hid it because a 26-block step inside a 256 m or 1 km cell almost never leaves it.
            if(potential(model,grid.cellAt(px,pz))<=0) {reason=Math.max(reason,5);continue;}
            var s=model.column(bx,bz);
            if(Double.isFinite(s.water())||s.height()<=sea+ABOVE_SEA||s.channelDistance()<4||s.wetland()>=Wetlands.BIOME_BAR) continue;
            double east=model.column(bx+8,bz).height(),west=model.column(bx-8,bz).height();
            double south=model.column(bx,bz+8).height(),north=model.column(bx,bz-8).height();
            double slope=Math.hypot((east-west)/16,(south-north)/16);
            if(slope>STEEP) {reason=Math.max(reason,2);continue;}
            double score=(STEEP-slope)+.4*Noise.unit(seed^(long)k*137);
            if(score>bestScore) {bestScore=score;bestX=px;bestZ=pz;best=s;}
        }
        if(best==null) return reason;
        lastCentre=new double[]{bestX,bestZ};
        for(double share:new double[]{.55,1}) {
            int points=8,dry=0;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,qx=bestX+radius*share*Math.cos(angle),qz=bestZ+radius*share*Math.sin(angle);
                if(grid.facePoint(qx,qz).face()!=face) return 0;
                var r=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(!Double.isFinite(r.water())&&r.height()>sea+1&&r.channelDistance()>1.5&&r.wetland()<Wetlands.BIOME_BAR) dry++;
            }
            if(dry<points*.7) return 3;
        }
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-bestX,o.z()-bestZ)<(o.radius()+radius)*REACH+GAP) return 4;
        double vigour=.3+.7*Math.pow(Noise.unit(seed^12),.75)*(.55+.45*potential(model,cell));
        return new Field(placed.size(),provinceId,face,bestX,bestZ,radius,vigour,best.moisture(),seed);
    }
    /** Spacing of the cross a field's centre is searched on, in blocks. */
    static final int SEARCH=26;
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Field> fields() {return fields;}
    public int provinces() {return provinces;}
    /** Coarse cells with any potential: nought where a preset has no squeezed, unfrozen mud pile at all. */
    public int candidateCells() {return candidateCells;}
    public String census() {return census;}

    /** Whether any field can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(fields.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ-1,FIELD_BIN);bz<=Math.floorDiv(minZ+16,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,FIELD_BIN);bx<=Math.floorDiv(minX+16,FIELD_BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** How far out in its field a point stands, as a share of the lobed, ragged outline along that bearing: under 1 inside. */
    public static double t(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.26*Noise.value(f.seed()^0x21L,1.2*cx+3,0,1.2*cz+3)+.13*Noise.value(f.seed()^0x22L,2.9*cz+11,0,2.9*cx+17)
                +.06*Noise.value(f.seed()^0x23L,5.3*cx+7,0,5.3*cz+7);
        double ragged=.08*Noise.value(f.seed()^0x24L,blockX/21,0,blockZ/21)+.04*Noise.value(f.seed()^0x25L,blockX/6.5,0,blockZ/6.5);
        return r/(f.radius()*lobes)+ragged;
    }
    /** The field whose outline a column stands furthest inside, or null. */
    public Field field(int blockX,int blockZ) {return field(blockX,blockZ,1);}
    /** The field a column stands furthest inside, counting out to {@code limit} of the outline ({@link #t}), or null. */
    public Field field(int blockX,int blockZ,double limit) {
        int[] ids=bins.get(key(Math.floorDiv(blockX,FIELD_BIN),Math.floorDiv(blockZ,FIELD_BIN)));
        if(ids==null) return null;
        Field best=null;double least=limit;
        for(int id:ids) {
            var f=fields.get(id);
            if(Math.abs(blockX+.5-f.x())>f.radius()*REACH*limit||Math.abs(blockZ+.5-f.z())>f.radius()*REACH*limit) continue;
            double t=t(f,blockX+.5,blockZ+.5);
            if(t<least) {least=t;best=f;}
        }
        return best;
    }

    private record Held(long key,Field field,int ground) {}
    private final Held[] recent=new Held[8192];
    /** The biome claim at a block (a quart's centre): dry ground inside a field's outline, from a little under the ground to the
     *  air over the tallest cone. Racy direct-mapped memo, as the fairy chimneys' is. */
    public boolean claims(int blockX,int y,int blockZ) {
        if(fields.isEmpty()) return false;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held==null||held.key()!=k) {
            var f=field(blockX,blockZ);int ground=Integer.MIN_VALUE;
            if(f!=null) {
                var s=model.column(blockX,blockZ);
                if(!dry(s)) f=null;
                else ground=(int)Math.floor(s.height());
            }
            recent[slot]=held=new Held(k,f,ground);
        }
        return held.field()!=null&&y>=held.ground()-8&&y<=held.ground()+MAX_HEIGHT+10;
    }

    /** Whether a column inside a field's outline is ground the field takes: dry land off channels and wetlands, over the sea.
     *  ONE test, read by both the biome claim ({@link #claims}) and the ground the build dresses ({@link #ground}). */
    private boolean dry(PlanetModel.Sample s) {
        return !Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR&&s.height()>model.config.seaLevel()+1;
    }

    /** A field's layout, built on its first touch. */
    public Layout layout(Field f) {return layouts.computeIfAbsent(f.id(),id->new Layout(this,f));}
    /** Every edifice whose blocks can fall inside the block rectangle, inclusive. */
    public List<Volcano> near(int minX,int minZ,int maxX,int maxZ) {
        if(fields.isEmpty()) return List.of();
        var seen=new HashSet<Integer>();List<Volcano> found=null;
        for(int bz=Math.floorDiv(minZ,FIELD_BIN);bz<=Math.floorDiv(maxZ,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX,FIELD_BIN);bx<=Math.floorDiv(maxX,FIELD_BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    var layout=layout(fields.get(id));
                    for(var v:layout.volcanoes) if(v.maxX()>=minX&&v.minX()<=maxX&&v.maxZ()>=minZ&&v.minZ()<=maxZ) {
                        if(found==null) found=new ArrayList<>();
                        found.add(v);
                    }
                }
            }
        return found==null?List.of():found;
    }

    // ---- The edifice: a height field, so nothing it lays can stand on air. ----

    /** The mean foot radius of the body on the bearing to a point: a lobed outline, never a circle. */
    static double plan(Volcano v,double dx,double dz,double d) {
        if(d<1e-6) return v.r0();
        double cx=dx/d,cz=dz/d;
        return v.r0()*(1+.22*Noise.value(v.seed()^0x11L,1.4*cx+5,0,1.4*cz+5)+.12*Noise.value(v.seed()^0x12L,3.1*cz+13,0,3.1*cx+19)
                +.06*Noise.value(v.seed()^0x13L,6.5*cx+29,0,6.5*cz+31));
    }
    /** What an edifice puts in one block column, or null where it puts nothing. {@code ground} is the finished ground at that
     *  column, which the edifice needs because it is not a rigid cone standing on one level: its DATUM slides from the vent's
     *  own base at the summit to the ground under it at the foot.
     *
     *  Without that slide a cone on any slope at all was a flat-topped mesa with a wall down its lower side: the body is a rise
     *  over one base block, so where the ground fell twenty blocks away under it the mud filled the gap and ended in a
     *  twenty-block cliff, which is a quarry face and not a hill. With it the summit still stands level (so the crater holds a
     *  pool) and the flanks feather out onto whatever the ground is doing.
     *
     *  Pure: a function of the edifice's parameters, the column and its ground, so one cut by a chunk border is laid
     *  identically from both sides. The body is read as a HEIGHT, not as a solid, which is what makes floating blocks
     *  impossible: the build fills from the ground up to it. */
    public static Column column(Volcano v,int x,int z,double ground) {
        if(x<v.minX()||x>v.maxX()||z<v.minZ()||z>v.maxZ()) return null;
        double px=x+.5,pz=z+.5,dx=px-v.x(),dz=pz-v.z(),d=Math.hypot(dx,dz);
        double R=plan(v,dx,dz,d);
        double cone=0;boolean crater=false;double pool=Double.NaN,wet=0;
        // The datum slide, held off until past the crater so the summit is level.
        double inner=Math.max(v.craterR()*1.3,R*.30);
        double blend=Noise.smooth(Noise.clamp((d-inner)/Math.max(3,R*.9-inner),0,1));
        double lift=(ground-v.base())*blend;
        if(d<R) {
            // The dome: flat at the summit, feathering out at the foot, gullied by the mud that has run down it. The gullies
            // are a function of BEARING alone, so they cut the same groove all the way down a flank as rain and mud do.
            double body=v.apex()*Math.pow(1-d/R,v.power());
            // Two octaves of gully, so the flanks are not a starburst of evenly spaced spokes: one octave gives a handful of
            // broad radial valleys and the other cuts finer rills into their sides, and neither is on a lattice.
            double groove=0;
            if(d>1e-6) groove=.64*Noise.value(v.seed()^0xA1L,dx/d*2.1+7,0,dz/d*2.1+7)
                    +.36*Noise.value(v.seed()^0xA2L,dx/d*5.3+3,0,dz/d*5.3+3);
            cone=body*(1-v.gully()*(.5+.5*groove)*Noise.smooth(Noise.clamp(d/(R*.35),0,1)));
            // Rugosity in x and z, not in bearing: a low dome quantised to whole blocks steps in concentric rings, which is a
            // contour map and not a hill, and this is what breaks the rings into irregular lobes. It can only be read as a
            // height, so it cannot leave a block on air; it dies at the axis so the crater keeps its shape and at the foot so
            // the hill meets the plain.
            double rough=(.5+.085*v.height())*(.58*Noise.value(v.seed()^0xA3L,px/11.5,0,pz/11.5)+.28*Noise.value(v.seed()^0xA4L,px/4.1,0,pz/4.1))
                    +.45*Noise.value(v.seed()^0xA7L,px/1.9,0,pz/1.9);
            cone=cone+rough*Noise.smooth(Noise.clamp((d-v.craterR()*1.15)/Math.max(3,R*.22),0,1))
                    *(1-Noise.smooth(Noise.clamp((d-R*.8)/(R*.22),0,1)));
            cone=Math.max(lift,cone+lift);
            // A flank dries within a few blocks of the rim: the pale cracked crust is what a cone's side is, and the fresh grey
            // mud of the tongues is what shows against it.
            // The flank is a MOSAIC of fresh grey mud and pale dried crust, not a smooth radial ramp from one to the other: it
            // is a pile of flows of different ages, and a ramp drew a bullseye of one tone inside another. Fresh near the rim,
            // mostly crust by the foot, patchy in between, and the tongues ride over it wetter than any of it.
            wet=Noise.clamp(1.0-(d-v.craterR())/Math.max(4,R-v.craterR())*1.55
                    +.42*Noise.value(v.seed()^0xA5L,px/13.5,0,pz/13.5)+.22*Noise.value(v.seed()^0xA6L,px/5.5,0,pz/5.5),0,1);
        }
        double cr=v.craterR()*(d<1e-6?1:1+.20*Noise.value(v.seed()^0x14L,dx/d*1.9+41,0,dz/d*1.9+43)
                +.10*Noise.value(v.seed()^0x15L,dx/d*4.7+11,0,dz/d*4.7+13));
        if(d<cr*1.6) {
            // The crater: a bowl cut into the summit, its rim notched on the breach bearing so the pool spills over a saddle
            // rather than out of a ring the same height all the way round.
            double rim=v.height();
            double u=Noise.clamp(d/cr,0,1);
            double bowl=v.craterFloor()+(rim-v.craterFloor())*Math.pow(u,v.kind()==Kind.CALDERA?3.6:2.1);
            if(d<cr) {cone=Math.min(cone,bowl);crater=true;}
            // The notch bites through the rim and a little way down the outer flank.
            double bearing=Math.atan2(dz,dx),diff=Math.abs(wrap(bearing-v.breach()));
            double notch=Math.exp(-Math.pow(diff/v.breachWidth(),2))*Math.exp(-Math.pow((d-cr*1.02)/(cr*.55+3),2));
            cone-=notch*Math.max(0,rim-v.pool()+.7);
            cone=Math.max(cone,v.craterFloor());
            if(d<cr&&cone<v.pool()) {pool=v.pool();wet=1;}
            else if(d<cr*1.25) wet=Math.max(wet,.85);
        }
        // The tongues drape over whatever is underneath, which is the flank here and the plain further out.
        double drape=0,drapeWet=0;
        // The ragged margin of every tongue, read ONCE for the column: inside the segment loop it was two noise reads per
        // segment per column and it doubled the cost of a field chunk.
        double fray=v.tongues().length==0?1
                :1+.20*Noise.value(v.seed()^0x36L,px/4.5,0,pz/4.5)+.11*Noise.value(v.seed()^0x37L,px/1.7,0,pz/1.7);
        for(var t:v.tongues()) {
            if(px<t.minX()||px>t.maxX()||pz<t.minZ()||pz>t.maxZ()) continue;
            for(int i=0;i+1<t.px().length;i++) {
                double ax=t.px()[i],az=t.pz()[i],bx=t.px()[i+1],bz=t.pz()[i+1];
                double vx=bx-ax,vz=bz-az,len=vx*vx+vz*vz;
                if(len<1e-9) continue;
                double s=Noise.clamp(((px-ax)*vx+(pz-az)*vz)/len,0,1);
                double qx=px-(ax+s*vx),qz=pz-(az+s*vz),q=Math.hypot(qx,qz);
                double half=Noise.lerp(t.half()[i],t.half()[i+1],s)*fray;
                if(q>=half) continue;
                double profile=Math.pow(Math.max(0,1-(q/half)*(q/half)),.55);
                double thick=Noise.lerp(t.thick()[i],t.thick()[i+1],s)*profile;
                if(thick<=drape) continue;
                drape=thick;
                // A tongue is fresh at its head and along its middle, dried and cracked at its toe and both margins.
                drapeWet=Noise.lerp(t.wet()[i],t.wet()[i+1],s)*(1-.55*(q/half)*(q/half));
            }
        }
        if(drape>0) wet=Math.max(drape>=.5?drapeWet:wet*.6,drapeWet*.5);
        if(d>=R&&!crater&&drape<=0) return null;
        if(cone<=Math.min(0,lift)&&!crater&&drape<=0) return null;
        return new Column(cone,crater,pool,drape,Noise.clamp(wet,0,1));
    }
    private static double wrap(double a) {
        while(a>Math.PI) a-=2*Math.PI;
        while(a<-Math.PI) a+=2*Math.PI;
        return a;
    }

    /** What a whole field leaves in one block column, read from every edifice that reaches it. {@code solid} is the top BLOCK
     *  of its solid mud and {@code pool} the top block of the mud standing in a crater, both {@link Integer#MIN_VALUE} where
     *  there is none; {@code crater} says a crater cuts the ground here, in which case everything from the mud up to
     *  {@code clearTo} is open air; {@code drape} is how many blocks of tongue mud lie over whatever surface is left; and
     *  {@code wet} is 1 where the mud at the very top is fresh grey mud and 0 where it has dried to a pale cracked crust.
     *
     *  ONE answer for the whole field, because edifices overlap: a gryphon stands on a cone's flank and its tongues run down
     *  over it. Where a crater cuts a column it decides that column, and no column can lie in two craters (the layout clears
     *  every crater of every other); elsewhere the highest solid body wins and the thickest drape lies over it. */
    public record Surface(int solid,int pool,boolean crater,int clearTo,int drape,double wet) {}
    /** The field's answer at a column, from the edifices {@link #near} gave, or null where they leave it alone. */
    public static Surface surface(List<Volcano> near,int x,int z,double ground) {
        int solid=Integer.MIN_VALUE,pool=Integer.MIN_VALUE,clearTo=Integer.MIN_VALUE;boolean crater=false;
        double best=Double.NEGATIVE_INFINITY,wet=0,drape=0,drapeWet=0;
        for(var v:near) {
            var c=column(v,x,z,ground);
            if(c==null) continue;
            if(c.crater()) {
                crater=true;solid=v.base()+(int)Math.floor(c.cone());clearTo=Math.max(clearTo,v.top());
                if(!Double.isNaN(c.pool())) pool=v.base()+(int)Math.floor(c.pool());
                wet=c.wet();
            } else {
                double top=v.base()+c.cone();
                if(c.cone()>0&&top>best) {best=top;if(!crater) {solid=Math.max(solid,(int)Math.floor(top));wet=c.wet();}}
                if(c.drape()>drape) {drape=c.drape();drapeWet=c.wet();}
            }
        }
        if(crater) drape=0;
        else if(drape>=.5) wet=drapeWet;
        if(solid==Integer.MIN_VALUE&&drape<.5) return null;
        // A tongue's thinnest fringe lays NOTHING: rounded, a thickness of a half laid a scatter of single blocks along every
        // margin, and a single block sitting on its own on a flat plain reads as something dropped there.
        return new Surface(solid,pool,crater,clearTo,(int)Math.floor(drape+.25),Noise.clamp(wet,0,1));
    }

    /** The ground of a field, laid out once: a lattice of the finished ground, the edifices and their bins. */
    public static final class Layout {
        public final Field field;
        public final List<Volcano> volcanoes;
        final int x0,z0,nx,nz;
        final float[] ground;
        /** The field's own floor: the tenth percentile of the ground on its lattice, not the minimum, which one cell of
         *  coast or one gully bottom would otherwise set for the whole field. */
        float floor;
        /** Why the vents that were drawn did not stand, for the census: 0 outside, 1 wet or channelled, 2 too steep, 3 crowded. */
        final int[] refused=new int[4];
        int sites,drawn;
        private final Map<Long,int[]> volcanoBins=new HashMap<>();
        public final String summary;
        Layout(MudVolcanoes owner,Field f) {
            field=f;var model=owner.model;int sea=model.config.seaLevel();
            int span=(int)Math.ceil(f.radius()*REACH)+2*LATTICE;
            x0=(int)Math.floor(f.x())-span;z0=(int)Math.floor(f.z())-span;
            nx=2*span/LATTICE+2;nz=nx;
            ground=new float[nx*nz];
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) ground[j*nx+i]=(float)Math.max(model.column(x0+i*LATTICE,z0+j*LATTICE).height(),sea);
            float[] sorted=ground.clone();Arrays.sort(sorted);floor=sorted[sorted.length/10];
            volcanoes=List.copyOf(lay(owner,model));
            for(var v:volcanoes)
                for(int bz=Math.floorDiv(v.minZ(),BIN);bz<=Math.floorDiv(v.maxZ(),BIN);bz++)
                    for(int bx=Math.floorDiv(v.minX(),BIN);bx<=Math.floorDiv(v.maxX(),BIN);bx++) {
                        int[] old=volcanoBins.get(key(bx,bz));
                        int[] grown=old==null?new int[1]:Arrays.copyOf(old,old.length+1);
                        grown[grown.length-1]=v.id();volcanoBins.put(key(bx,bz),grown);
                    }
            int tall=0;for(var v:volcanoes) if(v.height()>=8) tall++;
            summary=String.format(Locale.ROOT,"%d vents from %d drawn at %d sites, %d of them hills 8 blocks or taller; refused %d outside the field, "
                            +"%d wet or channelled, %d on ground too steep, %d crowding another vent",
                    volcanoes.size(),drawn,sites,tall,refused[0],refused[1],refused[2],refused[3]);
        }
        private double lattice(float[] field,double x,double z) {
            double gx=Noise.clamp((x-x0)/LATTICE,0,nx-1.001),gz=Noise.clamp((z-z0)/LATTICE,0,nz-1.001);
            int i=(int)gx,j=(int)gz;double tx=gx-i,tz=gz-j;
            return Noise.lerp(Noise.lerp(field[j*nx+i],field[j*nx+i+1],tx),Noise.lerp(field[(j+1)*nx+i],field[(j+1)*nx+i+1],tx),tz);
        }
        /** How steep the ground is here, rise over run, over the lattice. */
        public double slope(double x,double z) {
            double gx=(lattice(ground,x+LATTICE*.5,z)-lattice(ground,x-LATTICE*.5,z))/LATTICE;
            double gz=(lattice(ground,x,z+LATTICE*.5)-lattice(ground,x,z-LATTICE*.5))/LATTICE;
            return Math.hypot(gx,gz);
        }
        /** How far a column stands over the lowest ground in the field, in blocks: mud gathers in the low ground. */
        public double above(double x,double z) {return lattice(ground,x,z)-floor;}
        /** How much of a vent field the ground at a point is, 0..1: gentle and not far over the field's own floor. */
        public double flat(double x,double z) {
            return (1-Noise.smooth(Noise.clamp((slope(x,z)-STEEP*.45)/(STEEP*1.1),0,1)))
                    *(1-Noise.smooth(Noise.clamp((above(x,z)-26)/40,0,1)));
        }
        /** The edifices whose boxes hold a column. */
        public List<Volcano> at(int x,int z) {
            int[] ids=volcanoBins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) return List.of();
            var list=new ArrayList<Volcano>(ids.length);
            for(int id:ids) {var v=volcanoes.get(id);if(x>=v.minX()&&x<=v.maxX()&&z>=v.minZ()&&z<=v.maxZ()) list.add(v);}
            return list;
        }
        /** How far a column stands from the nearest vent's axis, in blocks past its foot, up to {@code cap}. */
        public double apron(int x,int z,double cap) {
            double least=cap;
            int reach=(int)Math.ceil(cap)+12;
            for(int bz=Math.floorDiv(z-reach,BIN);bz<=Math.floorDiv(z+reach,BIN);bz++)
                for(int bx=Math.floorDiv(x-reach,BIN);bx<=Math.floorDiv(x+reach,BIN);bx++) {
                    int[] ids=volcanoBins.get(key(bx,bz));
                    if(ids==null) continue;
                    for(int id:ids) {
                        var v=volcanoes.get(id);
                        least=Math.min(least,Math.hypot(x+.5-v.x(),z+.5-v.z())-v.r0());
                    }
                }
            return least;
        }

        /** The cluster process. Vents are laid BIGGEST FIRST, so a small one can stand on a big one's flank (which is where
         *  gryphons stand) with its foot on that flank rather than buried in it, and so the crater test below is always asked
         *  of the larger of the two. */
        private List<Volcano> lay(MudVolcanoes owner,PlanetModel model) {
            var f=field;long seed=f.seed();
            double reach=f.radius()*REACH,area=Math.PI*f.radius()*f.radius();
            int wanted=(int)Math.round(area/VENT_AREA*(.45+1.1*f.vigour()));
            // Every vent is drawn first, then sorted by size: the cluster process decides WHERE, the draw decides how big, and
            // laying them in size order is what lets the small ones find the big ones' flanks.
            record Draw(double x,double z,double height,long seed) {}
            var draws=new ArrayList<Draw>();int accepted=0;
            for(int k=0;k<wanted*6&&accepted<wanted;k++) {
                long h=Noise.mix(seed^0x4D0DL^(long)k*0x9E3779B97F4A7C15L);
                double angle=2*Math.PI*Noise.unit(h),r=Math.sqrt(Noise.unit(h^1))*reach;
                double cx=f.x()+r*Math.cos(angle),cz=f.z()+r*Math.sin(angle);
                if(t(f,cx,cz)>=.95) continue;
                if(Noise.unit(h^2)>=flat(cx,cz)) continue;
                accepted++;
                int count=1+(int)(Math.pow(Noise.unit(h^3),1.9)*15);
                double spread=4+16*Noise.unit(h^4);
                for(int i=0;i<count;i++) {
                    long vk=Noise.mix(h^(i+1)*0xD6E8FEB86659FD93L);
                    double g1=Math.sqrt(-2*Math.log(1-Noise.unit(vk))),ga=2*Math.PI*Noise.unit(vk^0x1F);
                    double x=cx+spread*Math.min(g1,2.6)*Math.cos(ga),z=cz+spread*Math.min(g1,2.6)*Math.sin(ga);
                    // The size law. A field is mostly gryphons and salses: the cube of a uniform draw puts nine in ten under a
                    // fifth of the biggest, and only the field's own vigour lets the biggest be a hill at all.
                    double u=Noise.unit(vk^0x5L);
                    double ceiling=3+(MAX_HEIGHT-3)*(.35+.65*f.vigour());
                    double height=ceiling*Math.pow(u,3.5);
                    if(Noise.unit(vk^0x6L)<.34) height=Math.min(height,1.2);// the salses and the ankle-high gryphons
                    draws.add(new Draw(x,z,height,vk));
                }
            }
            this.sites=accepted;this.drawn=draws.size();
            draws.sort(Comparator.comparingDouble(Draw::height).reversed().thenComparingLong(Draw::seed));
            var list=new ArrayList<Volcano>();
            var grid=new HashMap<Long,List<Volcano>>();
            for(var d:draws) {
                var v=volcano(owner,model,list.size(),d.x(),d.z(),d.height(),d.seed(),grid,list);
                if(v==null) continue;
                list.add(v);
                for(int gz=Math.floorDiv(v.minZ(),32);gz<=Math.floorDiv(v.maxZ(),32);gz++)
                    for(int gx=Math.floorDiv(v.minX(),32);gx<=Math.floorDiv(v.maxX(),32);gx++)
                        grid.computeIfAbsent(key(gx,gz),q->new ArrayList<>()).add(v);
            }
            return list;
        }

        /** One edifice at a drawn point, or null where none stands. */
        private Volcano volcano(MudVolcanoes owner,PlanetModel model,int id,double x,double z,double height,long k,
                                Map<Long,List<Volcano>> placed,List<Volcano> all) {
            var f=field;int sea=model.config.seaLevel();
            if(t(f,x,z)>=.97) {refused[0]++;return null;}
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
            var s=model.column(bx,bz);
            if(Double.isFinite(s.water())||s.channelDistance()<2.5||s.wetland()>=Wetlands.BIOME_BAR||s.height()<=sea+1) {refused[1]++;return null;}
            if(slope(x,z)>STEEP*(height>6?1:1.6)) {refused[2]++;return null;}
            x=bx+.5;z=bz+.5;
            Kind kind;
            if(height<.9) kind=Noise.unit(k^0x7L)<.62?Kind.POOL:Kind.GRYPHON;
            else if(height<3.2) kind=Noise.unit(k^0x7L)<.72?Kind.GRYPHON:Kind.MOUND;
            else if(height<8) kind=Kind.MOUND;
            else kind=Noise.unit(k^0x8L)<(height<13?.82:.6)?Kind.CONE:Kind.CALDERA;
            // The foot. A gryphon is a steep little spire, a cone a broad low hill: the aspect is what tells them apart and it
            // is what makes a field read as a field of different things rather than one shape at five scales.
            double r0,power,craterR,depth,fill;
            double h=Math.max(.6,height);
            switch(kind) {
                case POOL -> {
                    // A salse: no cone at all, a pan cut into the ground behind a rim a block high.
                    r0=2.8+5.6*Noise.unit(k^0x9L);
                    power=1.0+.5*Noise.unit(k^0xAL);
                    h=.8+.7*Noise.unit(k^0xBL);
                    craterR=r0*(.58+.20*Noise.unit(k^0xCL));
                    depth=h+1.2+1.5*Noise.unit(k^0xDL);
                    fill=.6+.9*Noise.unit(k^0xEL);
                }
                case GRYPHON -> {
                    r0=h*(1.0+.9*Noise.unit(k^0x9L))+1.8;
                    power=.9+.5*Noise.unit(k^0xAL);
                    craterR=Math.max(.9,r0*(.26+.14*Noise.unit(k^0xCL)));
                    depth=.8+.9*Noise.unit(k^0xDL);
                    fill=.35+.45*Noise.unit(k^0xEL);
                }
                case MOUND -> {
                    r0=h*(1.7+1.2*Noise.unit(k^0x9L))+2.5;
                    power=1.0+.5*Noise.unit(k^0xAL);
                    craterR=r0*(.16+.12*Noise.unit(k^0xCL));
                    depth=1.2+.12*h+1.8*Noise.unit(k^0xDL);
                    fill=.5+.8*Noise.unit(k^0xEL);
                }
                case CONE -> {
                    r0=h*(1.25+1.05*Noise.unit(k^0x9L))+4;
                    power=.95+.5*Noise.unit(k^0xAL);
                    craterR=r0*(.12+.09*Noise.unit(k^0xCL));
                    depth=2+.16*h+2.6*Noise.unit(k^0xDL);
                    fill=.8+1.5*Noise.unit(k^0xEL);
                }
                default -> {// CALDERA: a summit that has foundered, so the crater is wide and its floor flat and low
                    r0=h*(1.55+1.25*Noise.unit(k^0x9L))+6;
                    power=1.0+.5*Noise.unit(k^0xAL);
                    craterR=r0*(.22+.12*Noise.unit(k^0xCL));
                    depth=1.5+.10*h+2.2*Noise.unit(k^0xDL);
                    fill=1+1.9*Noise.unit(k^0xEL);
                }
            }
            craterR=Math.min(craterR,r0*.72);
            depth=Math.min(depth,h+3);
            double craterFloor=h-depth,pool=craterFloor+fill;
            double gully=kind==Kind.POOL?0:.10+.26*Noise.unit(k^0xFL)*Noise.clamp(h/8,0,1);
            double breach=2*Math.PI*Noise.unit(k^0x10L);
            double breachWidth=.28+.34*Noise.unit(k^0x11L);
            // The dome is drawn from a taller, virtual apex chosen so its curve passes through the summit at the crater rim.
            double apex=h/Math.max(.08,Math.pow(Math.max(.04,1-craterR/r0),power));
            pool=Noise.clamp(pool,craterFloor+.3,h-.4);
            // A vent standing on a bigger one's flank has its foot on that flank; on open ground it has its foot on the ground.
            int base=(int)Math.floor(s.height());
            double lift=0;
            for(var o:all) {
                if(Math.hypot(o.x()-x,o.z()-z)>o.reach()) continue;
                var c=column(o,bx,bz,s.height());
                if(c==null||c.crater()) continue;
                lift=Math.max(lift,o.base()-base+c.cone());
            }
            base+=(int)Math.floor(lift);
            // Spacing. Two craters never meet, so no column stands inside two of them and the crater that cuts a column is
            // never ambiguous; two vents both big enough to be hills clear each other's feet; a small one on a big one's
            // flank is left alone, because that is where gryphons grow.
            double extent=r0*1.25+2;
            double tongueOut=kind==Kind.POOL||kind==Kind.GRYPHON?0:r0*TONGUE_REACH+3;
            extent+=tongueOut;
            for(int gz=Math.floorDiv((int)Math.floor(z-extent),32);gz<=Math.floorDiv((int)Math.floor(z+extent),32);gz++)
                for(int gx=Math.floorDiv((int)Math.floor(x-extent),32);gx<=Math.floorDiv((int)Math.floor(x+extent),32);gx++) {
                    var near=placed.get(key(gx,gz));
                    if(near==null) continue;
                    for(var o:near) {
                        double gap=Math.hypot(o.x()-x,o.z()-z);
                        if(gap<(o.craterR()+craterR)*1.3+1.5) {refused[3]++;return null;}
                        if(h>=6&&o.height()>=6&&gap<.86*(o.r0()+r0)) {refused[3]++;return null;}
                        if(gap<Math.max(1.6,.9*Math.min(o.r0(),r0))) {refused[3]++;return null;}
                    }
                }
            // The tongues: from the breach, and from one or two other points on the rim, wandering down the flank and out onto
            // whatever lies past the foot. A pool and a gryphon are too small to throw one.
            var tongues=new ArrayList<Tongue>();
            if(kind!=Kind.POOL&&kind!=Kind.GRYPHON&&h>=2) {
                int n=1+(int)(Noise.unit(k^0x12L)*(h>=10?4.4:2.4));
                for(int i=0;i<n;i++) {
                    long tk=Noise.mix(k^0x7000L^(i+1)*0x51ED2701L);
                    double bearing=i==0?breach:2*Math.PI*Noise.unit(tk^1);
                    var tongue=tongue(x,z,r0,craterR,h,bearing,tk,i==0);
                    if(tongue!=null) tongues.add(tongue);
                }
            }
            double minX=x-extent,maxX=x+extent,minZ=z-extent,maxZ=z+extent;
            for(var tg:tongues) {minX=Math.min(minX,tg.minX());maxX=Math.max(maxX,tg.maxX());minZ=Math.min(minZ,tg.minZ());maxZ=Math.max(maxZ,tg.maxZ());}
            int top=base+(int)Math.ceil(h)+2;
            return new Volcano(id,kind,x,z,base,h,apex,r0,power,craterR,craterFloor,pool,breach,breachWidth,gully,
                    tongues.toArray(Tongue[]::new),Noise.mix(k^0xB00L),top,
                    (int)Math.floor(minX)-1,(int)Math.floor(minZ)-1,(int)Math.ceil(maxX)+1,(int)Math.ceil(maxZ)+1);
        }

        /** One tongue: a wandering ribbon of points from the crater rim outward, narrowing and drying as it runs, with a
         *  bulbous toe where the flow stopped. */
        private static Tongue tongue(double x,double z,double r0,double craterR,double h,double bearing,long k,boolean fromBreach) {
            double length=(r0-craterR)+r0*TONGUE_REACH*(.35+.9*Noise.unit(k^2));
            int n=Math.max(4,(int)Math.round(length/2.6));
            double[] px=new double[n],pz=new double[n],half=new double[n],thick=new double[n],wet=new double[n];
            double head=1.6+.9*Noise.unit(k^3)+.115*Math.min(h,24);
            double at=craterR*.85,dir=bearing;
            double minX=Double.MAX_VALUE,maxX=-Double.MAX_VALUE,minZ=Double.MAX_VALUE,maxZ=-Double.MAX_VALUE;
            for(int i=0;i<n;i++) {
                double u=i/(double)(n-1);
                // The bearing wanders: a flow finds the gullies rather than running down a radius.
                dir=bearing+.55*Noise.value(k^0x33L,u*2.4+3,0,bearing*2+5)*Math.pow(u,.7);
                at=craterR*.85+length*u;
                px[i]=x+at*Math.cos(dir);pz[i]=z+at*Math.sin(dir);
                // A bulbous toe: the last fifth widens again where the flow stopped and piled up.
                double toe=1+.85*Noise.smooth(Noise.clamp((u-.78)/.22,0,1));
                half[i]=Math.max(1.2,head*(1-.45*u)*toe);
                thick[i]=Math.max(.6,(fromBreach?1:.8)*(.95+.055*Math.min(h,24))*(1-.4*u)*toe);
                wet[i]=Noise.clamp((fromBreach?1.35:1.15)*(1-u*.72)+.14*Noise.value(k^0x34L,u*5+1,0,3),0,1);
                minX=Math.min(minX,px[i]-half[i]-1);maxX=Math.max(maxX,px[i]+half[i]+1);
                minZ=Math.min(minZ,pz[i]-half[i]-1);maxZ=Math.max(maxZ,pz[i]+half[i]+1);
            }
            return new Tongue(px,pz,half,thick,wet,minX,minZ,maxX,maxZ);
        }
    }

    // ---- The ground a field dresses ----

    /** What the build lays on a field's ground. KEEP leaves the surface pass's own soil; CRUST is the pale, cracked dried mud
     *  the old flows and the rain-washed mud have left over most of the field; MUD is vanilla's wet mud, in the hollows the
     *  fresh flows still reach; CLAY is the grey sediment itself, showing through where the crust has been stripped. */
    public enum Floor {KEEP,CRUST,MUD,CLAY}
    /** What grows on the soil a field keeps. */
    public enum Plant {NONE,DRY_GRASS,TALL_DRY_GRASS,DEAD_BUSH}
    /** A field's treatment of one column's ground. */
    public record Ground(Field field,double t,Floor floor,Plant plant,double slope) {}
    /** The ground treatment of a column, or null off every field. */
    public Ground ground(int x,int z) {
        var f=field(x,z);
        if(f==null) return null;
        var s=model.column(x,z);
        if(!dry(s)) return null;
        var layout=layout(f);
        double t=t(f,x+.5,z+.5);
        double slope=layout.slope(x+.5,z+.5);
        long seed=f.seed();
        // The patches are read on a rotated frame, so their drifts never line up with the block axes (R168).
        double rx=x*.82-z*.57,rz=x*.57+z*.82;
        double patch=.75*Noise.value(seed^0x91L,rx/13.5,0,rz/9.5)+.35*Noise.value(seed^0x92L,rz/4.1,0,rx/3.7);
        double apron=layout.apron(x,z,14);
        // Mud takes the ground round the vents and thins outward, in tongues rather than at a line.
        double taken=Noise.smooth(Noise.clamp((14-apron)/16,0,1))*.9+.85*(1-Noise.smooth(Noise.clamp((t-.5)/.5,0,1)));
        // Mud lies where mud can lie. A hillside keeps its own soil: the crust running up a slope read as a sheet painted over
        // the country rather than as ground the vents had made.
        double bar=.42+.95*Noise.smooth(Noise.clamp((t-.55)/.45,0,1))+1.8*Noise.smooth(Noise.clamp((slope-.22)/.34,0,1));
        Floor floor;
        if(taken+.4*patch<bar) floor=Floor.KEEP;
        else if(patch<-.52) floor=Floor.CLAY;
        else if(patch>.62&&apron<7) floor=Floor.MUD;
        else floor=Floor.CRUST;
        Plant plant=Plant.NONE;
        if(floor==Floor.KEEP) {
            double roll=SubBiomes.roll(seed,x,z,0xD2L),wet=Noise.clamp(s.moisture(),0,1);
            plant=roll<.11+.11*wet?Plant.DRY_GRASS:roll<.15+.13*wet?Plant.TALL_DRY_GRASS:roll<.175+.13*wet?Plant.DEAD_BUSH:Plant.NONE;
        }
        return new Ground(f,t,floor,plant,slope);
    }
}
