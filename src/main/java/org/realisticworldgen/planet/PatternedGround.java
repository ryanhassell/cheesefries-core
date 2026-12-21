package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R223. Patterned ground and pingos: the frost-sorted polygons, nets and stripes of a permafrost lowland, and the ice-cored
 *  hills that push up out of its drained lake beds.
 *
 *  THE CAUSE. Where the ground stays frozen the year round and only its top metre thaws, freezing does two things over and
 *  over. It SORTS: ice growing in the wet fine ground shoulders the stones aside and up, and they come to rest in a border
 *  round a centre of fine material, so the ground rules itself into a near-regular net of cells. And it CRACKS: frozen
 *  ground contracts in the cold and splits, water runs into the split and freezes as a wedge, and each winter widens it, so
 *  the same net appears as troughs with heaved shoulders. Where the ground is flat the cells are broad and equant; where it
 *  slopes they creep, stretch downhill and end as stripes. And in a lake bed that has drained, the water the lake kept
 *  unfrozen freezes at last into a lens under the bed and lifts it: a pingo, a rounded hill with an ice heart, which cracks
 *  open at the summit as it grows and falls in as a crater when its ice goes.
 *
 *  Each clause is a field the model already has:
 *  <ul>
 *  <li>FROZEN GROUND, on {@link Ecoregions#thermal}: the polar band, whose edge is -.40. Full at {@link #FROZEN_FULL} and
 *      gone by {@link #FROZEN_GONE}, so the country is the tundra's and not the taiga's.</li>
 *  <li>WATER IN THE GROUND, on {@link Ecoregions#aridity}: a polar DESERT sorts nothing, because sorting IS ice growing in
 *      wet ground. Gone under {@link #WET_GONE} and full at {@link #WET_FULL}, the tundra and mire end of the polar band
 *      rather than its frost and barren end.</li>
 *  <li>LOW, FLAT LAND: the coarse cell's relief is a lowland's ({@link #RELIEF_FLAT} to {@link #RELIEF_GONE} m), because a
 *      mountainside carries its frost debris away instead of sorting it, and the ground stands under {@link #LOWLAND} m over
 *      the sea, which keeps the fields off the scoured high ground an ice cap sits on.</li>
 *  </ul>
 *  A connected run of such cells is a frozen lowland; each is given fields in proportion to its potential-weighted area, and
 *  a field's centre is searched round a drawn point for flat, unbroken, dry ground, never placed on a lattice.
 *
 *  THE FORM, and R168. Patterned ground IS a near-regular network, which is the one thing R168 forbids everywhere else, so
 *  how the network is drawn is this class's whole answer to it. It is a Voronoi of a point set, and five separate things
 *  keep that point set off a lattice:
 *  <ol>
 *  <li>the lattice the seeds start on is JITTERED by {@link #JITTER} of its own spacing, so no seed is where the lattice
 *      would put it;</li>
 *  <li>it is WARPED by two noise fields before anything reads it, so its rows bend continuously and no run of cells is
 *      straight anywhere, and it is turned by each field's own bearing, so it has no axis either;</li>
 *  <li>seeds are DROPPED at a rate that follows the ground ({@link Layout#keep}) — as few as {@link #KEEP_MIN} of them where
 *      it is flattest, all of them on a slope, where frost creep keeps the cells small — so a cell is one lattice cell or
 *      the union of several. This is what makes a size SPECTRUM instead of one size with noise on it;</li>
 *  <li>the metric a column measures its seeds with is STRETCHED downslope ({@link #stretch}), so the same construction gives
 *      equant polygons on the flat, elongate nets on a gentle slope and stripes on a steep one: the real sequence, out of
 *      one continuum rather than three cases;</li>
 *  <li>and every border is crooked by its own noise instead of lying on a straight bisector, and carries its own strength,
 *      so some are stone ridges and some barely show.</li>
 *  </ol>
 *  Measured on the drawn network rather than on the seeds, the cell spacings, areas and orientations all spread the way a
 *  natural net's do and not the way a grid's do; the report prints all three.
 *
 *  Not terrain in the sampler's sense: the generator lays the pattern and the pingos after the surface pass, the biome
 *  source names the ground ({@link #claims}), and the report and census read the same answers. */
public final class PatternedGround {
    /** Least and greatest height of the country over the sea, in blocks: a permafrost LOWLAND. */
    public static final double ABOVE_SEA=2,LOWLAND=155;
    /** The thermal coordinate at which the ground is frozen through and where it thaws: the polar band ends at -.40. */
    public static final double FROZEN_FULL=-.56,FROZEN_GONE=-.355;
    /** The aridity coordinate under which the ground is a polar desert with no water in it to grow ice, and at which it is
     *  wet tundra: the polar barren and tundra positions. */
    public static final double WET_GONE=.145,WET_FULL=.315;
    /** Coarse relief (m) under which the land is flat lowland and over which it is a hillside carrying its debris away. */
    public static final double RELIEF_FLAT=13,RELIEF_GONE=62;
    /** Fields per square kilometre of potential-weighted lowland, and the least such area that holds one. */
    static final double DENSITY=2.4,MIN_DISTRICT=.02;
    /** Field radius bounds in blocks, before the lobed outline, and the reach of the lobes as a factor. */
    public static final double RADIUS_MIN=70,RADIUS_MAX=190,REACH=1.35;
    /** Least ground between two fields' outlines, in blocks. */
    static final double GAP=60;
    /** Spacing of the ground lattice a field is laid out on, and of the bins pingos and fields are looked up in, in blocks. */
    static final int LATTICE=12,BIN=32,FIELD_BIN=64;
    /** Spacing of the seed lattice the network is drawn from, in blocks, and how far off it a seed is thrown. */
    public static final double SPACING=7.0,JITTER=.46;
    /** The least share of seeds kept where the ground is flattest: a cell is then about 1/sqrt of that many lattice cells
     *  across, so the network runs from {@link #SPACING} blocks to about three times it. */
    public static final double KEEP_MIN=.115;
    /** How far the seed lattice is bent, as a share of its spacing, and over what wavelengths in blocks. */
    static final double WARP_LONG=.62,WARP_SHORT=.23,WARP_LONG_WAVE=86,WARP_SHORT_WAVE=31;
    /** Slope (rise over run) at which cells begin to stretch downslope, at which they are full stripes, and how far they
     *  stretch there. */
    public static final double STRIPE_LOW=.055,STRIPE_FULL=.30,STRETCH=4.4;
    /** Slope past which frost sorts nothing: the debris goes downhill instead of into a border. */
    public static final double SLOPE_GONE=.62;
    /** The tallest a pingo stands over the bed it grew in, and the flattest and steepest its flank may be (radius per metre
     *  of height, so a low number is a steep mound). */
    public static final int PINGO_MAX=34;
    public static final double PINGO_FLANK_LOW=1.5,PINGO_FLANK_HIGH=2.6;
    /** How far up the mound and how far out across it the ice lens reaches, as shares of its height and its radius: it is a
     *  LENS in the bed and not a mound of ice, so the cover thickens down the flank and closes over it before the foot, and
     *  the ice is found by the summit crater cutting into it rather than by walking over the hill. */
    public static final double LENS_TOP=.78,LENS_SPAN=.72;
    /** Square blocks of a field per pingo GROUP, and the most mounds in one group. */
    static final double PINGO_AREA=22000;
    static final int PINGO_GROUP=4;
    private static final long SALT=0x9C1D_FA05L;

    /** One field of patterned ground. {@code wetness} how much water the ground holds, which decides whether its net is
     *  cracked open into ice-wedge troughs or sorted into stone borders; {@code stoniness} how much stone there is to sort;
     *  {@code coarseness} how broad its broadest cells grow; {@code bearing} the turn of its seed lattice. */
    public record Field(int id,int district,int face,double x,double z,double radius,double wetness,double stoniness,
                        double coarseness,double bearing,double moisture,long seed) {}

    /** What the network is doing at a column. POLYGON is equant and closed, NET the same cells drawn out downslope, and
     *  STRIPE what the net becomes where the slope carries them: long ribbons running down the fall line. */
    public enum Form {POLYGON,NET,STRIPE}
    /** What a column is in its cell. CENTRE is the fine ground inside; BORDER the stone the frost has shouldered out to the
     *  margin; TROUGH the open crack of an ice wedge; RIM the ground heaved up along a trough's shoulder. */
    public enum Cell {CENTRE,BORDER,TROUGH,RIM}
    /** What grows on the ground. */
    public enum Plant {NONE,GRASS,DRY_GRASS,DEAD_BUSH}
    /** The network's answer for one column: the finished ground under it, which cell of the net it is in ({@code cellSeed},
     *  so a measurement can group columns into cells), what part of that cell, how strongly (0 at the border's outer edge to
     *  1 at its middle), how far across the cell is, how many blocks the frost has heaved or dropped the ground, how deep
     *  the snow lies, and what grows. */
    public record Ground(Field field,int surface,Form form,Cell cell,long cellSeed,double size,double strength,int delta,
                         int snow,Plant plant) {}

    /** One pingo: an ice lens under a drained lake bed, lifting the bed over it. {@code base} the ground at its middle,
     *  {@code height} how far it stands over that, {@code radius} its longest flank, {@code oblate} its short plan axis as a
     *  share of the long one and {@code bearing} the long one's direction, {@code power} how domed or how flat-topped it is,
     *  {@code shell} how many blocks of frozen ground lie over the ice, and the summit crater's own centre, reach and depth. */
    public record Pingo(int id,int field,int face,double x,double z,int base,int height,double radius,double oblate,double bearing,
                        double power,double shell,double craterX,double craterZ,double craterRadius,double craterDepth,
                        long seed,int minX,int minZ,int maxX,int maxZ) {
        public int top() {return base+height;}
        public boolean cratered() {return craterRadius>0;}
    }
    /** What a pingo fills at a block: the frozen peat and gravel of the bed it lifted, the segregated ice of its lens, and
     *  the old clear ice at its heart. */
    public enum Block {NONE,SHELL,ICE,CORE}

    private final PlanetModel model;
    private final List<Field> fields;
    private final Map<Long,int[]> bins;
    private final int districts,candidateCells;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static PatternedGround of(PlanetModel model) {return model.patternedGround();}

    PatternedGround(PlanetModel model) {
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
                double field=RegionalTerrain.field(model.seed^SALT^0x70C5L,config,grid.face(c),grid.u(c),grid.v(c),1400);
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
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(fieldSeed^5),1.5);
                candidates.add(new Candidate(d,radius,fieldSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Field>();int[] rejected=new int[5];// 0 edge, 1 wet low or broken, 2 not flat, 3 rings, 4 crowded
        for(var c:candidates) {
            int[] run=members.get(c.district());double[] weight=weights.get(c.district());
            Field field=null;int reason=-1;
            for(int attempt=0;attempt<5&&field==null;attempt++) {
                long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                double pick=Noise.unit(draw^2)*weight[weight.length-1];
                int k=0;while(k<run.length-1&&weight[k]<pick) k++;
                int cell=run[k];
                double[] centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                double radius=c.radius()*(.7+.3*potential[cell])*(attempt<3?1:.72);
                if(radius<RADIUS_MIN*.4) break;
                var tried=validate(c.district(),cell,centre[0],centre[1],radius,c.seed(),placed);
                if(tried instanceof Field f) field=f;else reason=(Integer)tried;
            }
            if(field==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(field);
        }
        fields=List.copyOf(placed);districts=holding;
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=(int)Math.ceil(f.radius()*REACH)+12;
            for(int bz=Math.floorDiv((int)Math.floor(f.z()-span),FIELD_BIN);bz<=Math.floorDiv((int)Math.floor(f.z()+span),FIELD_BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x()-span),FIELD_BIN);bx<=Math.floorDiv((int)Math.floor(f.x()+span),FIELD_BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d patterned ground fields in %d frozen lowlands (%d lowlands, %d candidates, %d cells); candidates rejected: "
                        +"%d at a face edge, %d wet or broken at the centre, %d not flat enough, %d whose rings are not open ground, %d crowding a field",
                fields.size(),(int)fields.stream().mapToInt(Field::district).distinct().count(),holding,candidates.size(),cells,
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4]);
    }

    /** How strongly a coarse cell is patterned ground country, 0..1: frozen through, wet, flat and low. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+ABOVE_SEA||h>sea+LOWLAND) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        var eco=model.ecoregions();
        double frozen=Noise.smooth(Noise.clamp((FROZEN_GONE-eco.thermal(face,u,v,h))/(FROZEN_GONE-FROZEN_FULL),0,1));
        if(frozen<=0) return 0;
        double wet=Noise.smooth(Noise.clamp((eco.aridity(face,u,v,model.moisture(cell),model.continental(cell))-WET_GONE)/(WET_FULL-WET_GONE),0,1));
        if(wet<=0) return 0;
        double flat=1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FLAT)/(RELIEF_GONE-RELIEF_FLAT),0,1));
        if(flat<=0) return 0;
        // High ground inside the band is the ice cap's, scoured rather than sorted; the lowland is where the tundra is.
        double low=1-Noise.smooth(Noise.clamp((h-sea-LOWLAND*.55)/(LOWLAND*.45),0,1));
        return frozen*wet*flat*low;
    }

    /** A field where flat, unbroken, dry ground lies at the candidate, or the reason (an Integer) there is none.
     *
     *  Check the drawn point first. Only a usable centre needs the eight columns {@link #SEARCH} blocks out
     *  that determine whether the ground is flat at the scale the network is drawn on. */
    private Object validate(int districtId,int cell,double x,double z,double radius,long seed,List<Field> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var at=grid.facePoint(x,z);int face=at.face();
        double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5,margin=(radius*REACH+2*SEARCH+24)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*REACH+GAP) return 4;
        double[] px=new double[9],pz=new double[9];
        for(int k=0;k<9;k++) {
            double r=k==0?0:SEARCH,angle=k==0?0:(k-1)*Math.PI/4;
            px[k]=Math.floor(x+r*Math.cos(angle))+.5;pz[k]=Math.floor(z+r*Math.sin(angle))+.5;
            if(grid.facePoint(px[k],pz[k]).face()!=face) return 0;
        }
        // Preserve the face rejection above even when the centre is wet.
        var centre=model.column((int)Math.floor(px[0]),(int)Math.floor(pz[0]));
        if(!dry(centre)||centre.channelDistance()<2.5) return 1;
        double low=centre.height(),high=low;
        for(int k=1;k<9;k++) {
            double h=model.column((int)Math.floor(px[k]),(int)Math.floor(pz[k])).height();
            low=Math.min(low,h);high=Math.max(high,h);
        }
        // Flat at the scale the network is drawn on: nine columns spread over 44 blocks standing within one hillslope's rise.
        if(high-low>SEARCH*.9) return 2;
        for(double share:new double[]{.5,.9}) {
            int points=8,good=0,needed=(int)Math.ceil(points*.6);
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,qx=x+radius*share*Math.cos(angle),qz=z+radius*share*Math.sin(angle);
                if(grid.facePoint(qx,qz).face()!=face) return 0;
                // A decided ring still checks face boundaries, but needs no more terrain.
                if(ringDecided(good,points-a,needed)) continue;
                var r=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(!Double.isFinite(r.water())&&r.height()>sea+ABOVE_SEA&&r.channelDistance()>1.5) good++;
            }
            if(good<needed) return 3;
        }
        long h=Noise.mix(seed^0xB01DL);
        double p=potential(model,cell);
        double wetness=Noise.clamp(.34+.6*Noise.unit(h^1)+.6*centre.wetland(),0,1);
        double stoniness=.2+.75*Noise.unit(h^2);
        double coarseness=Noise.clamp((.45+.55*Math.pow(Noise.unit(h^3),.8))*(.7+.3*p),0,1);
        double bearing=2*Math.PI*Noise.unit(h^4);
        return new Field(placed.size(),districtId,face,Math.floor(x)+.5,Math.floor(z)+.5,radius,wetness,stoniness,coarseness,
                bearing,centre.moisture(),seed);
    }
    static boolean ringDecided(int good,int remaining,int needed) {
        return good>=needed||good+remaining<needed;
    }

    /** Spacing of the cross a field's centre is judged flat over, in blocks. */
    static final int SEARCH=22;
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Field> fields() {return fields;}
    public int districts() {return districts;}
    /** Coarse cells with any potential: nought where a preset has no flat, wet, frozen lowland at all. */
    public int candidateCells() {return candidateCells;}
    public String census() {return census;}

    /** Whether any field can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(fields.isEmpty()) return false;
        long origin=model.grid.canonicalChunkOrigin(minX,minZ);
        minX=CubeSeams.unpackX(origin);minZ=CubeSeams.unpackZ(origin);
        for(int bz=Math.floorDiv(minZ-1,FIELD_BIN);bz<=Math.floorDiv(minZ+16,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,FIELD_BIN);bx<=Math.floorDiv(minX+16,FIELD_BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** How far out in its field a point stands, as a share of the lobed, ragged outline along that bearing: under 1 inside. */
    public static double t(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.22*Noise.value(f.seed()^0x31L,1.4*cx+5,0,1.4*cz+5)+.13*Noise.value(f.seed()^0x32L,2.9*cz+17,0,2.9*cx+21)
                +.06*Noise.value(f.seed()^0x33L,5.7*cx+3,0,5.7*cz+3);
        double ragged=.06*Noise.value(f.seed()^0x34L,blockX/21,0,blockZ/21)+.03*Noise.value(f.seed()^0x35L,blockX/6.5,0,blockZ/6.5);
        return r/(f.radius()*lobes)+ragged;
    }
    /** The field whose outline a column stands furthest inside, or null. */
    public Field field(int blockX,int blockZ) {
        long column=model.grid.canonicalColumn(blockX,blockZ);
        return localField(CubeSeams.unpackX(column),CubeSeams.unpackZ(column));
    }
    private Field localField(int blockX,int blockZ) {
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

    /** A field's layout, built on its first touch: the finished ground on a lattice, and the pingos standing in it. */
    public Layout layout(Field f) {
        // IDs are local to this planet. A caller-supplied field can be evaluated, but must not occupy a local slot.
        int id=f.id();
        if(id<0||id>=fields.size()||fields.get(id)!=f) return new Layout(this,f);
        return layouts.computeIfAbsent(id,i->new Layout(this,fields.get(i)));
    }

    /** Every pingo whose blocks can fall inside the block rectangle, inclusive. */
    public List<Pingo> near(int minX,int minZ,int maxX,int maxZ) {
        if(fields.isEmpty()) return List.of();
        var seen=new HashSet<Integer>();List<Pingo> found=null;
        for(int bz=Math.floorDiv(minZ,FIELD_BIN);bz<=Math.floorDiv(maxZ,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX,FIELD_BIN);bx<=Math.floorDiv(maxX,FIELD_BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    for(var p:layout(fields.get(id)).pingos)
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
    /** The network's answer at a column, or null where the field takes no ground here. Racy direct-mapped memo, as the fairy
     *  chimneys' is: every entry is a pure function of its column, so a lost or repeated computation changes no answer. */
    public Ground ground(int blockX,int blockZ) {
        if(fields.isEmpty()) return null;
        long column=model.grid.canonicalColumn(blockX,blockZ);
        blockX=CubeSeams.unpackX(column);blockZ=CubeSeams.unpackZ(column);
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held==null||held.key()!=k) {
            var f=localField(blockX,blockZ);Ground g=null;
            if(f!=null) {
                var s=model.column(blockX,blockZ);
                if(dry(s)) g=layout(f).at(blockX,blockZ,s);
            }
            recent[slot]=held=new Held(k,g);
        }
        return held.ground();
    }

    /** The biome claim at a block (a quart's centre): ground the field takes, from a little under it to the air over the
     *  tallest pingo that could stand on it. */
    public boolean claims(int blockX,int y,int blockZ) {
        var g=ground(blockX,blockZ);
        return g!=null&&y>=g.surface()-6&&y<=g.surface()+PINGO_MAX+10;
    }

    /** Whether a column inside a field's outline is ground the field takes: dry land off channels and wetlands, over the sea.
     *  ONE test, read by the biome claim, the network and the build alike, so the dressing never reaches a column the biome
     *  source calls something else. */
    boolean dry(PlanetModel.Sample s) {
        return !Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR&&s.height()>model.config.seaLevel()+ABOVE_SEA;
    }

    // ---- The network ----

    /** Where a world point lies on a field's seed lattice: turned by the field's own bearing and bent by two noise fields, so
     *  the lattice has no axis and no straight run. */
    static double[] frame(Field f,double x,double z) {
        double ax=x-f.x(),az=z-f.z(),cb=Math.cos(f.bearing()),sb=Math.sin(f.bearing());
        double px=ax*cb+az*sb,pz=-ax*sb+az*cb;
        double warp=SPACING*WARP_LONG,fine=SPACING*WARP_SHORT;
        px+=warp*Noise.value(f.seed()^0xA1L,x/WARP_LONG_WAVE,0,z/WARP_LONG_WAVE)+fine*Noise.value(f.seed()^0xA3L,x/WARP_SHORT_WAVE,0,z/WARP_SHORT_WAVE);
        pz+=warp*Noise.value(f.seed()^0xA2L,x/WARP_LONG_WAVE+19,0,z/WARP_LONG_WAVE-23)+fine*Noise.value(f.seed()^0xA4L,x/WARP_SHORT_WAVE-7,0,z/WARP_SHORT_WAVE+11);
        return new double[]{px,pz};
    }
    /** The world point a lattice node sits over, ignoring the bend: what {@link Layout#keep} reads the ground at, and a
     *  function of the node alone, so every column round a node drops or keeps it alike. */
    static double[] unframe(Field f,double px,double pz) {
        double cb=Math.cos(f.bearing()),sb=Math.sin(f.bearing());
        return new double[]{f.x()+px*cb-pz*sb,f.z()+px*sb+pz*cb};
    }
    /** How far cells stretch downslope at a column: 1 where the ground is flat, {@link #STRETCH} where it is a hillside. */
    public static double stretch(double slope) {
        return 1+(STRETCH-1)*Noise.smooth(Noise.clamp((slope-STRIPE_LOW)/(STRIPE_FULL-STRIPE_LOW),0,1));
    }

    /** A field's layout, built on its first touch. */
    public static final class Layout {
        public final Field field;
        public final List<Pingo> pingos;
        final PatternedGround owner;
        final PlanetModel model;
        final int x0,z0,nx,nz;
        final float[] ground,flat;
        private final Map<Long,int[]> pingoBins=new HashMap<>();
        public final String summary;
        Layout(PatternedGround owner,Field f) {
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
                flat[j*nx+i]=(float)(1-Noise.smooth(Noise.clamp((Math.hypot(gx,gz)-.035)/.19,0,1)));
            }
            pingos=List.copyOf(layPingos());
            for(var p:pingos)
                for(int bz=Math.floorDiv(p.minZ(),BIN);bz<=Math.floorDiv(p.maxZ(),BIN);bz++)
                    for(int bx=Math.floorDiv(p.minX(),BIN);bx<=Math.floorDiv(p.maxX(),BIN);bx++) {
                        int[] old=pingoBins.get(key(bx,bz));
                        int[] grown=old==null?new int[1]:Arrays.copyOf(old,old.length+1);
                        grown[grown.length-1]=p.id();pingoBins.put(key(bx,bz),grown);
                    }
            summary=String.format(Locale.ROOT,"%d pingos, the tallest %d m",pingos.size(),pingos.stream().mapToInt(Pingo::height).max().orElse(0));
        }
        private double lattice(float[] a,double x,double z) {
            double gx=Noise.clamp((x-x0)/LATTICE,0,nx-1.001),gz=Noise.clamp((z-z0)/LATTICE,0,nz-1.001);
            int i=(int)gx,j=(int)gz;double tx=gx-i,tz=gz-j;
            return Noise.lerp(Noise.lerp(a[j*nx+i],a[j*nx+i+1],tx),Noise.lerp(a[(j+1)*nx+i],a[(j+1)*nx+i+1],tx),tz);
        }
        /** The finished ground over a point, smoothed over the lattice. */
        public double height(double x,double z) {return lattice(ground,x,z);}
        /** How flat the ground is here, 1 on the flattest and 0 on a hillside: what the seeds are thinned by. */
        public double flatness(double x,double z) {return lattice(flat,x,z);}
        /** The ground's gradient here, rise per block, as {dx, dz}. */
        public double[] gradient(double x,double z) {
            double h=LATTICE*.5;
            return new double[]{(height(x+h,z)-height(x-h,z))/(2*h),(height(x,z+h)-height(x,z-h))/(2*h)};
        }
        /** How steep the ground is here, rise over run. */
        public double slope(double x,double z) {double[] g=gradient(x,z);return Math.hypot(g[0],g[1]);}

        /** The share of seeds kept round a lattice node: fewest where the ground is flattest, so the broadest cells are
         *  there, and all of them on a slope, where frost creep keeps the cells small. A function of the node alone. */
        double keep(double px,double pz) {
            double[] at=unframe(field,px,pz);
            double broad=Noise.clamp(Math.pow(flatness(at[0],at[1]),1.3)*field.coarseness()
                    *(.6+.4*(.5+.5*Noise.value(field.seed()^0xC7L,at[0]/115,0,at[1]/115))),0,1);
            // Nonlinear on purpose: a cell is about 1/sqrt(keep) lattice cells across, so a share that falls linearly with
            // the ground gives a size that hardly moves. This gives the whole spectrum the requirement asks for, seven
            // blocks across on the steepest ground the frost still sorts and past twenty on the flattest.
            return KEEP_MIN+(1-KEEP_MIN)*Math.pow(1-broad,1.7);
        }

        /** The network at a column, or null where the frost sorts nothing. */
        public Ground at(int blockX,int blockZ,PlanetModel.Sample s) {
            var f=field;double x=blockX+.5,z=blockZ+.5;
            if(t(f,x,z)>=1) return null;
            double slope=slope(x,z);
            if(slope>SLOPE_GONE) return null;
            double[] g=gradient(x,z);double gl=Math.hypot(g[0],g[1]);
            double dx=gl<1e-5?1:g[0]/gl,dz=gl<1e-5?0:g[1]/gl;
            double cb=Math.cos(f.bearing()),sb=Math.sin(f.bearing());
            double dfx=dx*cb+dz*sb,dfz=-dx*sb+dz*cb;
            double k=stretch(slope);
            double[] p=frame(f,x,z);
            // The two nearest seeds under the column's own stretched metric. Nodes three lattice cells out are read because
            // at its thinnest the network keeps about one seed in nine, and a column must always find its own and its
            // neighbour's however many have been dropped between them.
            double f1=Double.MAX_VALUE,f2=Double.MAX_VALUE;long id1=0,id2=0;
            int ci=(int)Math.floor(p[0]/SPACING),cj=(int)Math.floor(p[1]/SPACING);
            for(int dj=-3;dj<=3;dj++) for(int di=-3;di<=3;di++) {
                int i=ci+di,j=cj+dj;
                long h=Noise.mix(f.seed()^0x5EEDL^(i*0x9E3779B97F4A7C15L)^(j*0xC2B2AE3D27D4EB4FL));
                double nx=(i+.5+JITTER*(2*Noise.unit(h^1)-1))*SPACING,nz=(j+.5+JITTER*(2*Noise.unit(h^2)-1))*SPACING;
                if(Noise.unit(h^3)>=keep(nx,nz)) continue;
                double vx=nx-p[0],vz=nz-p[1];
                double along=(vx*dfx+vz*dfz)/k,across=-vx*dfz+vz*dfx;
                double d=Math.hypot(along,across);
                if(d<f1) {f2=f1;id2=id1;f1=d;id1=h;}
                else if(d<f2) {f2=d;id2=h;}
            }
            if(f2==Double.MAX_VALUE) return null;
            // How far across the cell is here, in blocks: the two distances that decide the column, stretched back out of
            // the metric, so a stripe reads as the long thing it is rather than as the narrow one the metric sees.
            double size=(f1+f2)*Math.sqrt(k);
            // The border, crooked by its own noise so it is never a straight bisector, and carrying its own strength, so
            // some borders are stone ridges and others barely show.
            double edge=f2-f1;
            long pair=Noise.mix((id1^id2)*0x9E3779B97F4A7C15L);
            double vigour=.5+.9*Noise.unit(pair);
            double width=(.45+.042*size)*vigour*(1-.55*Noise.smooth(Noise.clamp((t(f,x,z)-.72)/.28,0,1)));
            // Crooked by a share of its OWN width, so a border wanders without a narrow one being wiped out by a noise
            // sized for a broad one: an absolute offset erased the small cells outright and left fragments behind.
            edge+=width*(.62*Noise.value(f.seed()^0xE1L,x/13.5,0,z/13.5)+.3*Noise.value(f.seed()^0xE2L,x/4.1,0,z/4.1));
            Form form=k>=2.6?Form.STRIPE:k>=1.55?Form.NET:Form.POLYGON;
            // An ice wedge where the ground holds water and the cell is broad; sorted stone where it is stonier and finer.
            // Which of the two the frost does here. A wedge needs water to freeze in the crack and a broad enough cell to
            // hold one, so the wettest, broadest ground cracks into troughs and the drier, finer ground sorts into stone;
            // both run within one field, on a regional field, rather than a field being all one or all the other.
            double wedge=f.wetness()*(.75+.5*(.5+.5*Noise.value(f.seed()^0xD1L,x/140,0,z/140)))*Noise.clamp(.65+size/26,.6,1.25);
            boolean cracked=wedge>.55&&form!=Form.STRIPE;
            Cell cell;double strength;int delta;
            if(edge<width) {
                strength=Noise.clamp(1-edge/width,0,1);
                // A SORTED border is a change of material and not a wall: the stones come to rest level with the ground
                // they were shouldered out of. Only a crack moves the ground, and only downward.
                cell=cracked?Cell.TROUGH:Cell.BORDER;
                delta=cracked?(strength>.82&&size>17?-2:-1):0;
            } else if(cracked&&edge<width*2.4) {
                // The shoulder a wedge heaves up beside its own crack: broken along its length rather than a continuous
                // rampart, because a continuous one is a wall and reads as built.
                strength=Noise.clamp(1-(edge-width)/(width*1.4),0,1);
                cell=Cell.RIM;
                delta=strength>.5&&Noise.value(f.seed()^0xB5L,x/6.5,0,z/6.5)>-.1?1:0;
            } else {
                strength=Noise.clamp((edge-width)/Math.max(1.5,width*2.6),0,1);
                cell=Cell.CENTRE;delta=0;
            }
            return new Ground(f,(int)Math.floor(s.height()),form,cell,id1,size,strength,delta,
                    snow(f,cell,strength,x,z,slope),plant(f,cell,x,z));
        }
        /** Snow on wind-scoured tundra: drifted deep in the troughs, blown off the rims and the stone, thin on the centres.
         *  The network's own picture, which is how patterned ground is read from the air in spring. */
        private int snow(Field f,Cell cell,double strength,double x,double z,double slope) {
            // (t is read again here rather than passed: the caller has it, but the drift is the only user and the read is
            // three noises.)
            double drift=.5+.5*Noise.value(f.seed()^0x7A1L,x/17,0,z/17)+.35*Noise.value(f.seed()^0x7A2L,x/5.5,0,z/5.5);
            double lay=switch(cell) {
                case TROUGH->2.2+2.6*strength;
                case BORDER->.22-.2*strength;
                case RIM->.5-.35*strength;
                case CENTRE->.25+.35*strength;
            };
            lay*=.55+.75*drift;
            lay*=1-.5*Noise.smooth(Noise.clamp((slope-.18)/.3,0,1));
            // Deepening outward, so a field does not end as a hard edge between bare pattern and the snowfield round it:
            // the borders are already fainter out here, and the snow closes over them before the outline is reached.
            lay+=3.2*Noise.smooth(Noise.clamp((t(f,x,z)-.62+.10*Noise.value(f.seed()^0x7A3L,x/19,0,z/19)
                    +.05*Noise.value(f.seed()^0x7A4L,x/6,0,z/6))/.38,0,1));
            return (int)Math.clamp(Math.floor(lay),0,6);
        }
        /** Tundra sedge and dwarf shrub: on the fine centres, never on the bare sorted stone, thinning as the ground dries. */
        private Plant plant(Field f,Cell cell,double x,double z) {
            long h=Noise.mix(f.seed()^0x9B7L^((long)Math.floor(x)*0x9E3779B97F4A7C15L)^((long)Math.floor(z)*0xC2B2AE3D27D4EB4FL));
            if(cell==Cell.BORDER) return Noise.unit(h)<.012?Plant.DEAD_BUSH:Plant.NONE;
            double cover=.09+.13*Noise.value(f.seed()^0x9A1L,x/23,0,z/23)+.06*Noise.value(f.seed()^0x9A2L,x/6.5,0,z/6.5);
            double u=Noise.unit(h);
            if(u>=cover) return Plant.NONE;
            return u<cover*(cell==Cell.TROUGH?.72:.42)?Plant.GRASS:Plant.DRY_GRASS;
        }

        /** The pingos standing in a field: on the flattest ground of a drained bed, alone or in a group of a few. */
        private List<Pingo> layPingos() {
            var f=field;var list=new ArrayList<Pingo>();
            double reach=f.radius()*REACH;
            int wanted=Math.max(1,Math.min(14,(int)Math.round(Math.PI*f.radius()*f.radius()/PINGO_AREA)));
            int accepted=0;
            for(int k=0;k<wanted*9&&accepted<wanted;k++) {
                long h=Noise.mix(f.seed()^0x9160L^(long)k*0x9E3779B97F4A7C15L);
                double angle=2*Math.PI*Noise.unit(h),r=Math.sqrt(Noise.unit(h^1))*reach*.86;
                double cx=f.x()+r*Math.cos(angle),cz=f.z()+r*Math.sin(angle);
                if(t(f,cx,cz)>=.84||flatness(cx,cz)<.62) continue;
                var s=model.column((int)Math.floor(cx),(int)Math.floor(cz));
                if(!owner.dry(s)) continue;
                // A DRAINED BED and not merely flat ground: the country round it stands over it on most of the compass, which
                // is what a lake basin whose water has gone looks like from inside it.
                double here=s.height(),rise=0;int higher=0;
                for(int a=0;a<8;a++) {
                    double hq=height(cx+42*Math.cos(a*Math.PI/4),cz+42*Math.sin(a*Math.PI/4));
                    if(hq>here+.8) higher++;
                    rise+=hq-here;
                }
                if(!bed(cx,cz)&&(higher<3||rise/8<.4)) continue;
                accepted++;
                int group=1+(int)(Math.pow(Noise.unit(h^2),2.1)*PINGO_GROUP);
                double spread=18+46*Noise.unit(h^3);
                for(int n=0;n<group;n++) {
                    long pk=Noise.mix(h^(n+1)*0xD6E8FEB86659FD93L);
                    double gx=n==0?cx:cx+spread*(2*Noise.unit(pk^0x11)-1),gz=n==0?cz:cz+spread*(2*Noise.unit(pk^0x12)-1);
                    var p=pingo(list.size(),gx,gz,n==0?1:.42+.4*Noise.unit(pk^0x13),pk,list);
                    if(p!=null) list.add(p);
                }
            }
            return list;
        }
        /** Whether the hydrology records a lake basin under a point. The column itself is dry, so a basin here is a
         *  DRAINED bed, which is the one ground a pingo grows in: the water that stood over it kept the ground under it
         *  unfrozen, and when it went the permafrost closed in and froze that water into the lens that lifts the bed. */
        private boolean bed(double x,double z) {
            var grid=model.grid;var at=grid.facePoint(x,z);
            double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5;
            return model.lakes.lake(grid.index(at.face(),(int)Math.round(gx),(int)Math.round(gz)))>=0;
        }
        /** One pingo at a drawn point, or null where none stands. */
        private Pingo pingo(int id,double x,double z,double share,long k,List<Pingo> placed) {
            var f=field;
            if(t(f,x,z)>=.9) return null;
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
            var s=model.column(bx,bz);
            if(!owner.dry(s)||s.channelDistance()<4||flatness(x,z)<.5) return null;
            int height=(int)Math.round(Noise.clamp((3+(PINGO_MAX-3)*Math.pow(Noise.unit(k^0x21),1.85))*share,3,PINGO_MAX));
            double radius=height*(PINGO_FLANK_LOW+(PINGO_FLANK_HIGH-PINGO_FLANK_LOW)*Noise.unit(k^0x22));
            for(var o:placed) if(Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*.82) return null;
            double oblate=.66+.34*Noise.unit(k^0x23),bearing=2*Math.PI*Noise.unit(k^0x24);
            double power=.85+.85*Noise.unit(k^0x25);
            // The older and taller a mound is the further its summit has cracked and fallen in; the youngest are still whole.
            double mature=Noise.clamp(.2+.8*Noise.unit(k^0x26)+height/(double)PINGO_MAX*.35,0,1);
            double craterRadius=height>=6&&mature>.42?radius*(.14+.26*mature)*(.7+.6*Noise.unit(k^0x27)):0;
            double craterDepth=craterRadius<=0?0:height*(.16+.42*mature)*(.6+.55*Noise.unit(k^0x28));
            double off=craterRadius<=0?0:radius*.12*Noise.unit(k^0x29),ca=2*Math.PI*Noise.unit(k^0x2A);
            double shell=1.4+2.8*Noise.unit(k^0x2B);
            int span=(int)Math.ceil(radius*1.2)+2;
            return new Pingo(id,f.id(),f.face(),bx+.5,bz+.5,(int)Math.floor(s.height()),height,radius,oblate,bearing,power,shell,
                    bx+.5+off*Math.cos(ca),bz+.5+off*Math.sin(ca),craterRadius,craterDepth,k,bx-span,bz-span,bx+span,bz+span);
        }
        /** The pingos whose boxes hold a column. */
        public List<Pingo> pingosAt(int x,int z) {
            int[] ids=pingoBins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) return List.of();
            var out=new ArrayList<Pingo>(ids.length);
            for(int id:ids) {var p=pingos.get(id);if(x>=p.minX()&&x<=p.maxX()&&z>=p.minZ()&&z<=p.maxZ()) out.add(p);}
            return out;
        }
    }

    // ---- A pingo's blocks ----

    /** How far a pingo's surface stands over its base at a point, in blocks; 0 outside it. Pure, so a mound cut by a chunk
     *  border is laid identically from both sides, and a single-valued surface over every column, so nothing it lays can
     *  float: the mound is filled from the ground up to this height and no further. */
    public static double rise(Pingo p,double x,double z) {
        double dx=x-p.x(),dz=z-p.z(),ca=Math.cos(p.bearing()),sa=Math.sin(p.bearing());
        double along=dx*ca+dz*sa,across=(-dx*sa+dz*ca)/p.oblate();
        double r=Math.hypot(along,across);
        if(r>p.radius()*1.2) return 0;
        double bx=r<1e-6?1:along/r,bz=r<1e-6?0:across/r;
        // Lobed by BEARING, so the outline is not a circle; roughened by a field of the ground plane, so the flank is not a
        // surface of revolution. Neither can make an overhang, because both are read per column.
        double lobe=1+.15*Noise.value(p.seed()^0x41L,bx*2.3+7,0,bz*2.3+7)+.07*Noise.value(p.seed()^0x42L,bx*5.1+3,0,bz*5.1+3);
        double u=r/(p.radius()*lobe);
        if(u>=1) return 0;
        double h=p.height()*Math.pow(1-u*u,p.power());
        h*=1+.1*Noise.value(p.seed()^0x43L,x/11,0,z/11)*Noise.clamp(1-u,0,1);
        if(p.craterRadius()>0) {
            double cd=Math.hypot(x-p.craterX(),z-p.craterZ())/p.craterRadius();
            // A crater with a lip: what the collapse pushed out stands a little proud of the dome round it.
            if(cd<1) h-=p.craterDepth()*Math.pow(1-cd*cd,1.15);
            else if(cd<1.5) h+=p.craterDepth()*.12*Math.pow(1-(cd-1)/.5,1.5);
        }
        return Math.max(0,h);
    }
    /** How far the ice lens itself reaches over the bed at a point, in blocks; 0 where the lens does not reach. Its own
     *  dome, narrower and lower than the mound over it ({@link #LENS_SPAN}, {@link #LENS_TOP}) and lobed on its own bearing,
     *  so the cover wraps it everywhere and thickens toward the foot, and the two outlines never agree. */
    public static double lens(Pingo p,double x,double z) {
        double dx=x-p.x(),dz=z-p.z(),ca=Math.cos(p.bearing()),sa=Math.sin(p.bearing());
        double along=dx*ca+dz*sa,across=(-dx*sa+dz*ca)/p.oblate();
        double r=Math.hypot(along,across);
        double span=p.radius()*LENS_SPAN;
        if(r>span*1.2) return 0;
        double bx=r<1e-6?1:along/r,bz=r<1e-6?0:across/r;
        double lobe=1+.13*Noise.value(p.seed()^0x47L,bx*2.1+13,0,bz*2.1+13);
        double u=r/(span*lobe);
        if(u>=1) return 0;
        return p.height()*LENS_TOP*Math.pow(1-u*u,p.power()*.85);
    }
    /** How thick the frozen cover over the ice is at a point, in blocks: thinnest in the crater the summit fell into and
     *  along the dilation cracks the growing lens tore down the flanks, which is where the ice shows. */
    public static double cover(Pingo p,double x,double z,double h) {
        double dx=x-p.x(),dz=z-p.z(),r=Math.hypot(dx,dz);
        double bx=r<1e-6?1:dx/r,bz=r<1e-6?0:dz/r;
        double crack=Noise.value(p.seed()^0x45L,bx*2.9+11,0,bz*2.9+11);
        double torn=Noise.clamp((crack-.30)/.34,0,1)*Noise.clamp(h/Math.max(3,p.height()*.55),0,1);
        double cover=p.shell()*(1-.78*torn);
        if(p.craterRadius()>0) {
            double cd=Math.hypot(x-p.craterX(),z-p.craterZ())/p.craterRadius();
            if(cd<1.15) cover*=Noise.clamp(.62*cd,0,1);
        }
        return Math.max(0,cover);
    }
    /** The block a pingo lays at (x, y, z) over a column whose finished ground is {@code ground}. Everything from the ground
     *  up to the mound's own surface is filled, so no block of it can stand on air, and the lens is wrapped in cover
     *  everywhere but the crater floor and the cracks: a pingo is a bed lifted over ice, not ice standing on the tundra. */
    public static Block code(Pingo p,int x,int y,int z,int ground) {
        if(x<p.minX()||x>p.maxX()||z<p.minZ()||z>p.maxZ()||y>p.top()+2||y<=ground) return Block.NONE;
        double h=rise(p,x+.5,z+.5);
        if(h<.5) return Block.NONE;
        int top=(int)Math.floor(p.base()+h);
        if(y>top) return Block.NONE;
        if(y<=p.base()+1) return Block.SHELL;
        double depth=top-y+.5;
        if(depth<=cover(p,x+.5,z+.5,h)) return Block.SHELL;
        double ice=lens(p,x+.5,z+.5);
        if(ice<=0||y>p.base()+ice) return Block.SHELL;
        return y<=p.base()+p.height()*.30?Block.CORE:Block.ICE;
    }
    /** How many of a pingo's blocks stand on nothing: blocks not joined, face to face through the mound's own blocks, to one
     *  resting on the ground. Nought by construction; the census and the tests count it. */
    public static int unsupported(Pingo p,java.util.function.IntBinaryOperator ground) {
        int sx=p.maxX()-p.minX()+1,sz=p.maxZ()-p.minZ()+1,low=p.base()-4,sy=p.top()+3-low;
        byte[] state=new byte[sx*sz*sy];int[] queue=new int[state.length];int head=0,tail=0,blocks=0;
        for(int z=0;z<sz;z++) for(int x=0;x<sx;x++) {
            int g=ground.applyAsInt(p.minX()+x,p.minZ()+z);
            for(int y=Math.max(low,g+1);y<low+sy;y++) {
                if(code(p,p.minX()+x,y,p.minZ()+z,g)==Block.NONE) continue;
                int i=(y-low)*sx*sz+z*sx+x;state[i]=1;blocks++;
                boolean held=y==g+1;
                for(int[] n:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) if(!held&&y<=ground.applyAsInt(p.minX()+x+n[0],p.minZ()+z+n[1])) held=true;
                if(held) {state[i]=2;queue[tail++]=i;}
            }
        }
        int[][] steps={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(head<tail) {
            int i=queue[head++];int y=i/(sx*sz),z=i/sx%sz,x=i%sx;
            for(int[] s:steps) {
                int nx=x+s[0],ny=y+s[1],nz=z+s[2];
                if(nx<0||ny<0||nz<0||nx>=sx||ny>=sy||nz>=sz) continue;
                int j=ny*sx*sz+nz*sx+nx;
                if(state[j]==1) {state[j]=2;queue[tail++]=j;}
            }
        }
        return blocks-tail;
    }
}
