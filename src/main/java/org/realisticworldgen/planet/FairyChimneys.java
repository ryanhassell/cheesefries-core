package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R219. Fairy chimneys: the peribacalar of Cappadocia, Goreme, Pasabag and Devrent. Cones and columns of soft volcanic ash
 *  left standing where valleys have been cut into a tuff plateau, many of them wearing a boulder of harder rock that kept the
 *  rain off the tuff under it.
 *
 *  THE CAUSE. Ash-flow eruptions bury a landscape under tens to hundreds of metres of ignimbrite: soft, pale, easily cut
 *  tuff, with a harder lid of lava or of the welded top of the flow over it. When streams cut down into that sheet the valley
 *  sides retreat by rain-wash and rill erosion, and wherever a block of the hard lid (or a boulder of it) sits on the tuff the
 *  tuff under it is sheltered and stands as a column while the ground round it is carried away. Remove the cap and the column
 *  rots to a cone and then to a point. So a field needs, one clause each, fields the model already has:
 *  <ul>
 *  <li>A THICK TUFF SHEET: volcanic crust ({@link Geology.Province#VOLCANIC}) whose stratigraphic column carries tuff as its
 *      second rock (the lava pile and the ash-and-andesite arc of {@link Lithology}) in a district massive in that second rock
 *      ({@link Lithology.Profile#lead} under the painter's own contact), so the ground a player stands on is tuff all the way
 *      down a valley side; and at a field's centre the section from the valley floor to the plateau rim is at least
 *      {@link #TUFF_SECTION} tuff. The column's first rock, the basalt or andesite over and between the ash, is the hard lid.</li>
 *  <li>EROSION: a valley cut into it. The finished ground at a field's centre lies {@link #VALLEY_MIN} blocks or more under
 *      the highest ground on a ring {@link #RIM} blocks round it, which is the stream-power incision and the valley envelopes
 *      of the river network read from the ground they made; the coarse cell's relief is a dissected plateau's, not a plain's
 *      and not a mountain face's.</li>
 *  <li>A DRY CLIMATE, read on {@link Ecoregions#aridity}, the coordinate the steppe and scrub are placed on: under a closed
 *      forest the soil holds and the tuff is weathered under it instead of washed off it. Cappadocia is steppe.</li>
 *  <li>NOT FROZEN: the polar band's ground is under snow and permafrost for most of the year ({@link Ecoregions#thermal}).</li>
 *  </ul>
 *  A connected run of such cells is a tuff district, given fields in proportion to its potential-weighted area. A field's
 *  centre is searched round a drawn point for a column in a valley over thick tuff, never placed on a lattice.
 *
 *  THE FORM. A field is laid out once, on its first touch ({@link Layout}): the plateau's rim is read over a coarse lattice of
 *  the finished ground, and every chimney's height is bound by how deep its foot lies under that rim, because a chimney is
 *  what is left of the sheet that once filled the valley: in a shallow valley head they are knee-high, on a deep valley's
 *  side they stand as tall as the cliffs. Chimneys are a cluster process: cluster sites thinned by how much of a valley side
 *  the ground is, each throwing a skewed number of chimneys with Gaussian offsets, spaced by their own girth. Each chimney
 *  is one of five kinds, chosen by its height (see {@link Kind}): uncapped cones eroding to a point, capped cones, tall
 *  capped columns on a flared foot, twin and triple columns on a shared cone, and cones whose cap has fallen and lies
 *  beside them. Most tall ones are capped, because a tall one without a cap has not lasted. Every surface is fluted by the
 *  rills the rain cuts down it; caps overhang their necks, are darker than the tuff, and some are tilted or slid.
 *
 *  Not terrain in the sampler's sense: the generator builds chimneys and dresses the ground after the surface pass, the
 *  biome source names the field ({@link #claims}), and the report and census read the same answers. */
public final class FairyChimneys {
    /** Least height of a field's ground over the sea, in blocks. */
    public static final double ABOVE_SEA=10;
    /** A district is massive in its column's second rock where the painter's lead field is under its contact (.35, dithered
     *  by .04): the sheet is whole from {@link #LEAD_FULL} down and gone from {@link #LEAD_BAR} up. */
    public static final double LEAD_BAR=.34,LEAD_FULL=.24;
    /** The aridity coordinate at which the ground is fully dry enough and where it no longer is: the scrub and steppe
     *  positions end at .255 and .365 on {@link Ecoregions#position}, closed forest begins at .475. */
    public static final double DRY_FULL=.36,DRY_GONE=.50;
    /** The thermal coordinate at which frozen ground gives way: the polar band ends at -.40. */
    public static final double COLD_GONE=-.46,COLD_FULL=-.30;
    /** Coarse relief (m) over which a plateau is dissected enough, and at which it is a mountain face instead. */
    static final double RELIEF_LOW=8,RELIEF_FULL=22,RELIEF_HIGH=150,RELIEF_GONE=230;
    /** Fields per square kilometre of potential-weighted district, and the least such area that holds one. */
    static final double DENSITY=.6,MIN_DISTRICT=.012;
    /** Field radius bounds in blocks, before the lobed outline; the reach of the lobes as a factor. Goreme's valleys hold
     *  chimneys over a few hundred metres at a stretch. */
    public static final double RADIUS_MIN=48,RADIUS_MAX=150,REACH=1.4;
    /** Least ground between two fields' outlines, in blocks. */
    static final double GAP=48;
    /** The ring over which the plateau's rim is read, in blocks, and the least depth under it a field's centre needs. */
    public static final int RIM=40;
    public static final double VALLEY_MIN=5;
    /** The share of tuff in the section from a field's valley floor to its rim. */
    public static final double TUFF_SECTION=.6;
    /** The tallest a chimney stands over its foot, cap included, and how far its body reaches down a slope under its foot. */
    public static final int MAX_HEIGHT=36,FOOT=20;
    /** The steepest ground, rise over run on the lattice, a chimney stands on: beyond it is a cliff the tuff is falling off. */
    static final double STEEP=1.25;
    /** Spacing of the rim lattice, and the bins chimneys and fields are looked up in, in blocks. */
    static final int LATTICE=12,BIN=32,FIELD_BIN=64;
    /** Ground per cluster site at full maturity, in square blocks. */
    static final double CLUSTER_AREA=650;
    private static final long SALT=0xFA1C_4E11L;

    /** One field. {@code maturity} how far the valleys have stripped the sheet (more and taller chimneys); {@code lid} the hard
     *  rock over and between the ash; {@code lava} the share of caps that are that rock rather than welded tuff; {@code depth}
     *  the centre's depth under the rim; {@code moisture} for the grass. */
    public record Field(int id,int district,int face,double x,double z,double radius,double maturity,Lithology.Unit lid,double lava,
                        double depth,double moisture,long seed) {}

    /** What a chimney is. Uncapped CONEs rot to a point; CAPPED cones carry a boulder on a short neck; COLUMNs are tall shafts
     *  on a flared foot with an overhanging cap, the mushroom form; CLUSTERs are two or three capped shafts on one cone; FALLEN
     *  cones have lost their cap, which lies on the ground beside them. */
    public enum Kind {CONE,CAPPED,COLUMN,CLUSTER,FALLEN}
    /** A shaft rising from a chimney's cone: offset from the chimney's axis, starting height over the foot, top block, radius,
     *  the share of it lost to its top, the pinch of its neck under the cap, and its lean per block. */
    public record Shaft(double ox,double oz,double h0,int top,double radius,double taper,double pinch,double leanX,double leanZ) {}
    /** A cap boulder: its centre, the block its underside rests on plus one, its thickness and its longest radius, how its
     *  underside tilts (rise per block along x and z), and its own seed for its lobes. {@code oblate} is the short axis as a
     *  share of the long one and {@code bearing} the long one's direction, so a cap is a boulder lying some way rather than a
     *  disc; {@code peak} is the height in the cap, as a share of its thickness, where it is widest, and {@code dome} how
     *  strongly it is rounded away from there -- low is a flat slab with square sides, high a boulder. */
    public record Cap(double cx,double cz,int bottom,int thickness,double radius,double tiltX,double tiltZ,double oblate,double bearing,
                      double peak,double dome,long seed) {}
    /** A fallen cap on the ground: centre, ground block, semi-axes along its long and short directions and up, bearing and tilt. */
    public record Boulder(double x,double z,int base,double a,double b,double c,double angle,double tilt,long seed) {}
    /** One chimney. The cone is {@code r0} wide at the foot {@code base}, closing as (1 - h / apex) ^ power to no less than
     *  {@code neck} and stopping at {@code coneTop}; shafts and caps stand on it. {@code welded} caps are the sheet's own welded
     *  top rather than its lava lid. */
    public record Chimney(int id,Kind kind,double x,double z,int base,int coneTop,double r0,double apex,double power,double neck,double flute,
                          Shaft[] shafts,Cap[] caps,Boulder boulder,boolean welded,long seed,int top,int minX,int minZ,int maxX,int maxZ) {
        public int height() {return top-base;}
        public boolean capped() {return caps.length>0;}
    }

    private final PlanetModel model;
    private final List<Field> fields;
    private final Map<Long,int[]> bins;
    private final int districts,candidateCells;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static FairyChimneys of(PlanetModel model) {return model.fairyChimneys();}

    FairyChimneys(PlanetModel model) {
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
                double field=RegionalTerrain.field(model.seed^SALT^0xD157L,config,grid.face(c),grid.u(c),grid.v(c),1700);
                weight[k]=potential[c]*(.35+.65*(field+1)*.5);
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
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(fieldSeed^5),1.8);
                candidates.add(new Candidate(d,radius,fieldSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Field>();int[] rejected=new int[6];// 0 edge, 1 wet or low, 2 no valley, 3 not thick tuff, 4 rings, 5 crowded
        for(var c:candidates) {
            int[] run=members.get(c.district());double[] weight=weights.get(c.district());
            Field field=null;int reason=-1;double radius=c.radius();int cell=-1;double[] centre=null;
            for(int attempt=0;attempt<6&&field==null;attempt++) {
                if(centre==null||reason!=4) {
                    long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                    double pick=Noise.unit(draw^2)*weight[weight.length-1];
                    int k=0;while(k<run.length-1&&weight[k]<pick) k++;
                    cell=run[k];
                    centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                    radius=c.radius()*(.6+.4*potential[cell]);
                } else radius*=.72;
                if(radius<RADIUS_MIN*.7) break;
                var tried=validate(c.district(),cell,centre[0],centre[1],radius,c.seed(),placed);
                if(tried instanceof Field f) field=f;
                else {reason=(Integer)tried;if(reason==4&&lastCentre!=null) centre=lastCentre;}
            }
            if(field==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(field);
        }
        fields=List.copyOf(placed);districts=holding;
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=(int)Math.ceil(f.radius()*REACH*1.2)+FOOT;
            for(int bz=Math.floorDiv((int)Math.floor(f.z()-span),FIELD_BIN);bz<=Math.floorDiv((int)Math.floor(f.z()+span),FIELD_BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x()-span),FIELD_BIN);bx<=Math.floorDiv((int)Math.floor(f.x()+span),FIELD_BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d fairy chimney fields in %d tuff districts (%d districts, %d candidates); candidates rejected: %d at a face edge, "
                        +"%d wet, low or on a channel at the centre, %d not in a valley, %d not on thick tuff, %d whose rings are not dry land, %d crowding a field",
                fields.size(),fields.stream().mapToInt(Field::district).distinct().count(),holding,candidates.size(),
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],rejected[5]);
    }
    /** The valley column the last refused search settled on, so a field refused for its rings shrinks about the same column. */
    private double[] lastCentre;

    /** How strongly a coarse cell is fairy chimney country, 0..1: a thick tuff sheet, dry, not frozen, dissected. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        if(model.height(cell)<=sea+ABOVE_SEA) return 0;
        if(model.geology.province(cell)!=Geology.Province.VOLCANIC) return 0;
        if(!tuffSheet(model.lithology.sequence(cell))) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        double sheet=Noise.smooth(Noise.clamp((LEAD_BAR-model.lithology.profile(cell,face,u,v).lead())/(LEAD_BAR-LEAD_FULL),0,1));
        if(sheet<=0) return 0;
        double relief=model.relief(cell);
        double cut=Noise.smooth(Noise.clamp((relief-RELIEF_LOW)/(RELIEF_FULL-RELIEF_LOW),0,1))
                *(1-Noise.smooth(Noise.clamp((relief-RELIEF_HIGH)/(RELIEF_GONE-RELIEF_HIGH),0,1)));
        if(cut<=0) return 0;
        var eco=model.ecoregions();
        double dry=Noise.smooth(Noise.clamp((DRY_GONE-eco.aridity(face,u,v,model.moisture(cell),model.continental(cell)))/(DRY_GONE-DRY_FULL),0,1));
        double thaw=Noise.smooth(Noise.clamp((eco.thermal(face,u,v,model.height(cell))-COLD_GONE)/(COLD_FULL-COLD_GONE),0,1));
        return sheet*cut*dry*thaw;
    }
    /** Whether a stratigraphic column carries tuff as its second rock, so a district massive in that rock is an ash sheet. */
    public static boolean tuffSheet(Lithology.Unit[] sequence) {
        for(var unit:sequence) if(unit!=sequence[0]) return unit==Lithology.Unit.TUFF;
        return false;
    }

    /** A field where a valley over thick tuff lies near the candidate, or the reason (an Integer) there is none.
     *
     *  Column samples are what siting costs (a scattered column is a tenth of a millisecond on VERY_LARGE, and ten thousand fields
     *  are tried there), so the search reads one five-by-five grid of columns {@link #SEARCH} blocks apart and nothing else before
     *  the rings: each of its middle nine is judged against the highest of the grid round it, which is the plateau's rim at the
     *  valley's scale, and the section under the winner is read from the lithology, which samples nothing. */
    private Object validate(int districtId,int cell,double x,double z,double radius,long seed,List<Field> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var at=grid.facePoint(x,z);int face=at.face();
        double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5,margin=(radius*REACH+RIM+2*SEARCH+16)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        // Crowding first, at the drawn point with the search's reach allowed for: it costs no sample.
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*REACH+GAP-3*SEARCH) return 5;
        // Thirteen columns: the drawn point, four a step out on the axes, and eight two steps out. The inner five are the places a
        // field can stand; the rest are there to say how far each of them lies under the ground round it.
        PlanetModel.Sample[] samples=new PlanetModel.Sample[13];double[] px=new double[13],pz=new double[13];
        for(int k=0;k<13;k++) {
            double r=k==0?0:k<5?SEARCH:2*SEARCH,angle=k==0?0:k<5?(k-1)*Math.PI/2:(k-5)*Math.PI/4;
            px[k]=Math.floor(x+r*Math.cos(angle))+.5;pz[k]=Math.floor(z+r*Math.sin(angle))+.5;
            if(grid.facePoint(px[k],pz[k]).face()!=face) return 0;
            samples[k]=model.column((int)Math.floor(px[k]),(int)Math.floor(pz[k]));
        }
        int reason=1;
        record Spot(int k,double depth,double score) {}
        var spots=new ArrayList<Spot>();
        for(int k=0;k<5;k++) {
            var s=samples[k];
            if(Double.isFinite(s.water())||s.height()<=sea+ABOVE_SEA||s.channelDistance()<3||s.wetland()>=Wetlands.BIOME_BAR) continue;
            double rim=s.height();
            for(int n=0;n<13;n++) if(Math.hypot(px[n]-px[k],pz[n]-pz[k])<=RIM*1.2) rim=Math.max(rim,samples[n].height());
            double depth=rim-s.height();
            if(depth<VALLEY_MIN) {reason=Math.max(reason,2);continue;}
            spots.add(new Spot(k,depth,Math.min(depth,28)+2*Noise.unit(seed^(long)k*131)));
        }
        spots.sort(Comparator.comparingDouble(Spot::score).reversed());
        Spot best=null;double lava=0;Lithology.Unit lid=null;
        for(var spot:spots) {
            var s=samples[spot.k()];
            var profile=model.lithology.profile(px[spot.k()],pz[spot.k()]);
            int floor=(int)Math.floor(s.height()),top=(int)Math.floor(s.height()+spot.depth()),tuff=0,all=0;
            if(profile.at(floor)!=Lithology.Unit.TUFF) {reason=3;continue;}
            for(int y=floor-3;y<=top;y++) {all++;if(profile.at(y)==Lithology.Unit.TUFF) tuff++;}
            if(tuff<TUFF_SECTION*all) {reason=3;continue;}
            best=spot;lid=profile.sequence()[0];lava=1-tuff/(double)all;break;
        }
        if(best==null) return reason;
        double bestX=px[best.k()],bestZ=pz[best.k()];var centre=samples[best.k()];
        lastCentre=new double[]{bestX,bestZ};
        for(double share:new double[]{.55,1}) {
            int points=8,dry=0;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,qx=bestX+radius*share*Math.cos(angle),qz=bestZ+radius*share*Math.sin(angle);
                if(grid.facePoint(qx,qz).face()!=face) return 0;
                var r=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(!Double.isFinite(r.water())&&r.height()>sea+3&&r.channelDistance()>1.5&&r.wetland()<Wetlands.BIOME_BAR) dry++;
            }
            if(dry<points*.75) return 4;
        }
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-bestX,o.z()-bestZ)<(o.radius()+radius)*REACH+GAP) return 5;
        double maturity=.35+.65*Math.pow(Noise.unit(seed^12),.8)*(.6+.4*potential(model,cell));
        // Caps: the lava lid where the section carries lava beds, the sheet's own welded top where it is massive tuff.
        double lavaCaps=Noise.clamp(.3+1.6*lava,.3,.8);
        return new Field(placed.size(),districtId,face,bestX,bestZ,radius,maturity,lid,lavaCaps,best.depth(),centre.moisture(),seed);
    }
    /** Spacing of the grid a field's centre is searched on, in blocks. */
    static final int SEARCH=22;
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Field> fields() {return fields;}
    public int districts() {return districts;}
    /** Coarse cells with any potential: nought where a preset has no dry, unfrozen, dissected tuff sheet at all. */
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
        double lobes=1+.24*Noise.value(f.seed()^0x21L,1.3*cx+7,0,1.3*cz+7)+.14*Noise.value(f.seed()^0x22L,2.7*cz+19,0,2.7*cx+23)
                +.07*Noise.value(f.seed()^0x23L,5.1*cx+3,0,5.1*cz+3);
        double ragged=.07*Noise.value(f.seed()^0x24L,blockX/17,0,blockZ/17)+.035*Noise.value(f.seed()^0x25L,blockX/5.5,0,blockZ/5.5);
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
     *  air over the tallest chimney. Racy direct-mapped memo, as the stone forests' is. */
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
     *  ONE test, read by both the biome claim ({@link #claims}) and the ground the build dresses ({@link #ground}); they had
     *  two, a sixth of a block apart on the channel distance, and the build dressed a thin fringe of columns along every
     *  stream that the biome source called something else. */
    private boolean dry(PlanetModel.Sample s) {
        return !Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR&&s.height()>model.config.seaLevel()+2;
    }

    /** A field's layout, built on its first touch. */
    public Layout layout(Field f) {return layouts.computeIfAbsent(f.id(),id->new Layout(this,f));}
    /** Every chimney whose blocks can fall inside the block rectangle, inclusive. */
    public List<Chimney> near(int minX,int minZ,int maxX,int maxZ) {
        if(fields.isEmpty()) return List.of();
        var seen=new HashSet<Integer>();List<Chimney> found=null;
        for(int bz=Math.floorDiv(minZ,FIELD_BIN);bz<=Math.floorDiv(maxZ,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX,FIELD_BIN);bx<=Math.floorDiv(maxX,FIELD_BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    var layout=layout(fields.get(id));
                    for(var c:layout.chimneys) if(c.maxX()>=minX&&c.minX()<=maxX&&c.maxZ()>=minZ&&c.minZ()<=maxZ) {
                        if(found==null) found=new ArrayList<>();
                        found.add(c);
                    }
                }
            }
        return found==null?List.of():found;
    }

    /** What a chimney fills at a block. */
    public enum Block {NONE,BODY,CAP}
    /** The block a chimney lays at (x, y, z). Pure: a function of the chimney's parameters and the block, so a chimney cut by a
     *  chunk border is laid identically from both sides.
     *
     *  Nothing floats, by construction rather than by a repair pass: the cone's radius never grows with height and reaches
     *  {@link #FOOT} blocks under the foot, so every column of it is solid from under the ground up; a shaft's radius never drops
     *  under .72 and it leans at most .1 a block, so the block holding its axis always stands on the one holding it a layer
     *  down; a cap's underside rests on its shaft's top block, over which its centre is never slid by more than .8; a fallen
     *  cap is sunk into the ground it lies on. */
    public static Block code(Chimney c,int x,int y,int z) {
        if(y>c.top()||y<c.base()-FOOT||x<c.minX()||x>c.maxX()||z<c.minZ()||z>c.maxZ()) return Block.NONE;
        double px=x+.5,pz=z+.5;
        for(var cap:c.caps()) if(inCap(cap,px,y,pz)) return Block.CAP;
        if(c.boulder()!=null&&inBoulder(c.boulder(),px,y,pz)) return Block.CAP;
        double h=y+.5-c.base();
        double dx=px-c.x(),dz=pz-c.z(),d=Math.hypot(dx,dz);
        if(y<=c.coneTop()) {
            double r=h<=0?c.r0()*(1+.1*Noise.clamp(-h/3,0,1)):Math.max(c.neck(),c.r0()*Math.pow(Math.max(0,1-h/c.apex()),c.power()));
            if(d<r*(1+flute(c,dx,dz,d,h))) return Block.BODY;
        }
        for(var s:c.shafts()) {
            if(h<s.h0()-1||y>s.top()) continue;
            double above=Math.max(0,h-s.h0());
            double sx=px-(c.x()+s.ox()+s.leanX()*above),sz=pz-(c.z()+s.oz()+s.leanZ()*above),sd=Math.hypot(sx,sz);
            double u=Noise.clamp(above/Math.max(1,s.top()+1-c.base()-s.h0()),0,1);
            double r=s.radius()*(1-s.taper()*u)*(1-s.pinch()*Noise.smooth(Noise.clamp((u-.7)/.3,0,1)));
            r=Math.max(.72,r*(1+.6*flute(c,sx,sz,sd,h)));
            if(sd<r) return Block.BODY;
        }
        return Block.NONE;
    }
    /** How many of a chimney's blocks over the ground stand on nothing: blocks not joined, face to face through the chimney's own
     *  blocks, to one resting on the ground. {@code ground} is each column's top solid block. Nought for every chimney is the
     *  guarantee {@link #code} states; the census and the tests count it. */
    public static int unsupported(Chimney c,java.util.function.IntBinaryOperator ground) {
        int sx=c.maxX()-c.minX()+1,sz=c.maxZ()-c.minZ()+1,low=c.base()-FOOT,sy=c.top()-low+1;
        byte[] state=new byte[sx*sz*sy];// 1 a block over the ground, 2 reached
        int[] queue=new int[state.length];int head=0,tail=0,blocks=0;
        for(int z=0;z<sz;z++) for(int x=0;x<sx;x++) {
            int g=ground.applyAsInt(c.minX()+x,c.minZ()+z);
            for(int y=Math.max(low,g+1);y<=c.top();y++) {
                if(code(c,c.minX()+x,y,c.minZ()+z)==Block.NONE) continue;
                int i=(y-low)*sx*sz+z*sx+x;
                state[i]=1;blocks++;
                // Resting on the ground, or set against it: a block beside the rock of a neighbouring column is held by that rock.
                boolean held=y==g+1;
                for(int[] n:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) if(!held&&y<=ground.applyAsInt(c.minX()+x+n[0],c.minZ()+z+n[1])) held=true;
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
    /** The rills rain cuts down a tuff surface: a share of the radius by BEARING, finer round a broader body, deepening upward.
     *
     *  Nothing here may vary with height in a way that widens the body as it rises, or a lobe that pokes out at one layer and
     *  not at the one under it leaves a block of tuff standing on air; a first draft read the noise at {@code h / 3.4} and left
     *  exactly one such block in five thousand chimneys, on VERY_LARGE, where there is most chance to find one. So the groove's
     *  depth is a function of the bearing alone, and the only height term subtracts: a share of the rills bite deeper the
     *  further up the cone they run, which is what the rain does, and which can only ever narrow the body as it rises. */
    private static double flute(Chimney c,double dx,double dz,double d,double h) {
        if(d<1e-6) return 0;
        double k=.8+.35*c.r0(),bx=dx/d,bz=dz/d;
        double groove=Noise.value(c.seed()^0xF1L,bx*k+11,0,bz*k+11);
        double deepen=Math.max(0,Noise.value(c.seed()^0xF2L,bx*k*.55+5,0,bz*k*.55+5));
        return c.flute()*(groove-.55*deepen*Noise.clamp(h/Math.max(4,c.apex()),0,1));
    }
    private static boolean inCap(Cap cap,double px,int y,double pz) {
        double dx=px-cap.cx(),dz=pz-cap.cz();
        if(Math.abs(dx)>cap.radius()*1.35+1||Math.abs(dz)>cap.radius()*1.35+1) return false;
        double k=(y+.5-cap.bottom()-(cap.tiltX()*dx+cap.tiltZ()*dz))/cap.thickness();
        if(k<0||k>1) return false;
        // Widest at its own height, closing away from there at its own rate: a low dome is a slab with square sides, a high one
        // a boulder. A cap drawn to one profile made every chimney in a field wear the same hat.
        double v=(k-cap.peak())/(k<cap.peak()?cap.peak()+.22:1.16-cap.peak());
        double shape=Math.pow(Math.max(0,1-v*v),cap.dome());
        // In plan an ellipse on its own bearing, not a disc, lobed by its own noise.
        double ca=Math.cos(cap.bearing()),sa=Math.sin(cap.bearing());
        double along=dx*ca+dz*sa,across=(-dx*sa+dz*ca)/cap.oblate();
        double d=Math.hypot(along,across);
        double lobe=d<1e-6?0:.16*Noise.value(cap.seed(),along/d*1.1+5,y*.35,across/d*1.1+5);
        return d<Math.max(.75,cap.radius()*shape*(1+lobe));
    }
    private static boolean inBoulder(Boulder b,double px,int y,double pz) {
        double dx=px-b.x(),dz=pz-b.z();
        double ca=Math.cos(b.angle()),sa=Math.sin(b.angle());
        double along=dx*ca+dz*sa,across=-dx*sa+dz*ca;
        double up=y+.5-(b.base()+b.c()*.55)-b.tilt()*along;
        double lobe=1+.12*Noise.value(b.seed(),along*.5,up*.5,across*.5);
        double q=along*along/(b.a()*b.a())+across*across/(b.b()*b.b())+up*up/(b.c()*b.c());
        return q<lobe*lobe;
    }

    /** The ground of a field, laid out once: a lattice of the finished ground, the plateau's rim over it, the chimneys and their
     *  bins. */
    public static final class Layout {
        public final Field field;
        public final List<Chimney> chimneys;
        final int x0,z0,nx,nz;
        final float[] ground,rim,floor;
        private final Map<Long,int[]> chimneyBins=new HashMap<>();
        public final String summary;
        Layout(FairyChimneys owner,Field f) {
            field=f;var model=owner.model;int sea=model.config.seaLevel();
            int span=(int)Math.ceil(f.radius()*REACH)+RIM+LATTICE;
            x0=(int)Math.floor(f.x())-span;z0=(int)Math.floor(f.z())-span;
            nx=2*span/LATTICE+2;nz=nx;
            ground=new float[nx*nz];rim=new float[nx*nz];floor=new float[nx*nz];
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                var s=model.column(x0+i*LATTICE,z0+j*LATTICE);
                ground[j*nx+i]=(float)Math.max(s.height(),sea);
            }
            int reach=RIM/LATTICE;
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                float high=ground[j*nx+i],low=high;
                for(int dj=-reach;dj<=reach;dj++) for(int di=-reach;di<=reach;di++) {
                    if(di*di+dj*dj>reach*reach) continue;
                    int a=i+di,b=j+dj;
                    if(a<0||b<0||a>=nx||b>=nz) continue;
                    high=Math.max(high,ground[b*nx+a]);low=Math.min(low,ground[b*nx+a]);
                }
                rim[j*nx+i]=high;floor[j*nx+i]=low;
            }
            chimneys=List.copyOf(lay(owner,model));
            for(var c:chimneys)
                for(int bz=Math.floorDiv(c.minZ(),BIN);bz<=Math.floorDiv(c.maxZ(),BIN);bz++)
                    for(int bx=Math.floorDiv(c.minX(),BIN);bx<=Math.floorDiv(c.maxX(),BIN);bx++) {
                        int[] old=chimneyBins.get(key(bx,bz));
                        int[] grown=old==null?new int[1]:Arrays.copyOf(old,old.length+1);
                        grown[grown.length-1]=c.id();chimneyBins.put(key(bx,bz),grown);
                    }
            long capped=chimneys.stream().filter(Chimney::capped).count();
            summary=String.format(Locale.ROOT,"%d chimneys, %d capped",chimneys.size(),capped);
        }
        private double lattice(float[] field,double x,double z) {
            double gx=Noise.clamp((x-x0)/LATTICE,0,nx-1.001),gz=Noise.clamp((z-z0)/LATTICE,0,nz-1.001);
            int i=(int)gx,j=(int)gz;double tx=gx-i,tz=gz-j;
            return Noise.lerp(Noise.lerp(field[j*nx+i],field[j*nx+i+1],tx),Noise.lerp(field[(j+1)*nx+i],field[(j+1)*nx+i+1],tx),tz);
        }
        /** The plateau's rim over a point: the highest ground within {@link #RIM} blocks, smoothed over the lattice. */
        public double rim(double x,double z) {return lattice(rim,x,z);}
        /** The valley floor under a point: the lowest ground within {@link #RIM} blocks, smoothed over the lattice. */
        public double floor(double x,double z) {return lattice(floor,x,z);}
        /** Where ground at height {@code h} stands between the valley floor (0) and the plateau's rim (1) round it. */
        public double position(double x,double z,double h) {
            double low=floor(x,z),high=rim(x,z);
            return Noise.clamp((h-low)/Math.max(4,high-low),0,1);
        }
        /** How much valley there is round a point: from its floor to its rim, in blocks. */
        public double relief(double x,double z) {return rim(x,z)-floor(x,z);}
        /** How far valley-side a column of ground at height {@code h} is, 0..1: in real relief, below the plateau top, and not
         *  a cliff. What the cluster sites are thinned by and what the census compares the chimneys against. */
        public double valley(double x,double z,double h) {
            return Noise.smooth(Noise.clamp((relief(x,z)-5)/12,0,1))*(1-Noise.smooth(Noise.clamp((position(x,z,h)-.6)/.3,0,1)))
                    *(1-Noise.smooth(Noise.clamp((slope(x,z)-STEEP)/.5,0,1)));
        }
        /** How steep the ground is here, rise over run, over the lattice. */
        public double slope(double x,double z) {
            double gx=(lattice(ground,x+LATTICE*.5,z)-lattice(ground,x-LATTICE*.5,z))/LATTICE;
            double gz=(lattice(ground,x,z+LATTICE*.5)-lattice(ground,x,z-LATTICE*.5))/LATTICE;
            return Math.hypot(gx,gz);
        }
        /** The chimneys whose boxes hold a column. */
        public List<Chimney> at(int x,int z) {
            int[] ids=chimneyBins.get(key(Math.floorDiv(x,BIN),Math.floorDiv(z,BIN)));
            if(ids==null) return List.of();
            var list=new ArrayList<Chimney>(ids.length);
            for(int id:ids) {var c=chimneys.get(id);if(x>=c.minX()&&x<=c.maxX()&&z>=c.minZ()&&z<=c.maxZ()) list.add(c);}
            return list;
        }
        /** How far a column stands from the nearest chimney's foot, in blocks past its cone's radius, up to {@code cap}. */
        public double apron(int x,int z,double cap) {
            double least=cap;
            int reach=(int)Math.ceil(cap)+10;
            for(int bz=Math.floorDiv(z-reach,BIN);bz<=Math.floorDiv(z+reach,BIN);bz++)
                for(int bx=Math.floorDiv(x-reach,BIN);bx<=Math.floorDiv(x+reach,BIN);bx++) {
                    int[] ids=chimneyBins.get(key(bx,bz));
                    if(ids==null) continue;
                    for(int id:ids) {
                        var c=chimneys.get(id);
                        least=Math.min(least,Math.hypot(x+.5-c.x(),z+.5-c.z())-c.r0());
                    }
                }
            return least;
        }

        /** The cluster process. */
        private List<Chimney> lay(FairyChimneys owner,PlanetModel model) {
            var f=field;var list=new ArrayList<Chimney>();long seed=f.seed();int sea=model.config.seaLevel();
            double reach=f.radius()*REACH,area=Math.PI*f.radius()*f.radius();
            int wanted=(int)Math.round(area/CLUSTER_AREA*(.45+.9*f.maturity()));
            int accepted=0;
            // Chimneys already placed, by a coarse spatial hash, for the spacing test.
            var grid=new HashMap<Long,List<Chimney>>();
            for(int k=0;k<wanted*5&&accepted<wanted;k++) {
                long h=Noise.mix(seed^0xC1A5L^(long)k*0x9E3779B97F4A7C15L);
                double angle=2*Math.PI*Noise.unit(h),r=Math.sqrt(Noise.unit(h^1))*reach;
                double cx=f.x()+r*Math.cos(angle),cz=f.z()+r*Math.sin(angle);
                if(t(f,cx,cz)>=.95) continue;
                // Thinned by how much of a valley the ground is: in real relief and below the plateau top, where the sheet has been
                // cut back, and never a cliff face.
                var s=model.column((int)Math.floor(cx),(int)Math.floor(cz));
                if(Noise.unit(h^2)>=valley(cx,cz,s.height())) continue;
                accepted++;
                double size=Noise.unit(h^3);
                int count=1+(int)(size*size*20);
                double spread=2+9*Noise.unit(h^4);
                for(int i=0;i<count;i++) {
                    long ck=Noise.mix(h^(i+1)*0xD6E8FEB86659FD93L);
                    double g1=Math.sqrt(-2*Math.log(1-Noise.unit(ck))),ga=2*Math.PI*Noise.unit(ck^0x1F);
                    double x=cx+spread*Math.min(g1,2.6)*Math.cos(ga),z=cz+spread*Math.min(g1,2.6)*Math.sin(ga);
                    var c=chimney(model,list.size(),x,z,ck,grid);
                    if(c==null) continue;
                    list.add(c);
                    for(int gz=Math.floorDiv(c.minZ(),16);gz<=Math.floorDiv(c.maxZ(),16);gz++)
                        for(int gx=Math.floorDiv(c.minX(),16);gx<=Math.floorDiv(c.maxX(),16);gx++)
                            grid.computeIfAbsent(key(gx,gz),q->new ArrayList<>()).add(c);
                }
            }
            return list;
        }
        /** One chimney at a drawn point, or null where none stands. */
        private Chimney chimney(PlanetModel model,int id,double x,double z,long k,Map<Long,List<Chimney>> placed) {
            var f=field;int sea=model.config.seaLevel();
            if(t(f,x,z)>=.97) return null;
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
            var s=model.column(bx,bz);
            if(Double.isFinite(s.water())||s.channelDistance()<2.5||s.wetland()>=Wetlands.BIOME_BAR||s.height()<=sea+3) return null;
            double slope=slope(x,z);
            if(slope>STEEP) return null;
            double depth=rim(x,z)-s.height();
            // On the plateau top a chimney has nothing to have been cut out of, bar the odd knee-high cone at the rim.
            if((depth<1.5||position(x,z,s.height())>.88)&&Noise.unit(k^0x5L)>.12) return null;
            int base=(int)Math.floor(s.height());
            if(model.lithology.profile(x,z).at(base)!=Lithology.Unit.TUFF) return null;
            x=bx+.5;z=bz+.5;
            // Heights under the old surface: as deep as the valley here, and the field's maturity field decides how much of that
            // the chimneys still hold.
            double mature=Noise.clamp(.55+.45*f.maturity()+.25*Noise.value(f.seed()^0x3AL,x/61,0,z/61),.35,1);
            double envelope=Math.min(MAX_HEIGHT,(.95*depth+3)*mature);
            double u=Noise.unit(k^0x6L);
            double height=Noise.unit(k^0x7L)<.14?1.5+3*u:envelope*(.28+.8*Math.pow(u,.65));
            height=Noise.clamp(height,1.5,MAX_HEIGHT);
            // The kind by height: short ones are mostly bare cones; most tall ones are capped, since one that lost its cap is
            // already rotting to a point.
            double roll=Noise.unit(k^0x8L);
            Kind kind;
            if(height<=4.5) kind=roll<.82?Kind.CONE:Kind.CAPPED;
            else if(height<=11) kind=roll<.42?Kind.CAPPED:roll<.68?Kind.CONE:roll<.84?Kind.FALLEN:Kind.COLUMN;
            else kind=roll<.3?Kind.COLUMN:roll<.72?Kind.CAPPED:roll<.86?Kind.CLUSTER:roll<.93?Kind.FALLEN:Kind.CONE;
            boolean welded=Noise.unit(k^0x9L)>=f.lava();
            double flute=.1+.12*Noise.unit(k^0xAL);
            long cs=Noise.mix(k^0xCA9L);
            int h=(int)Math.round(height);
            double r0,apex,power,neck=0;int coneTop;
            var shafts=new ArrayList<Shaft>();var caps=new ArrayList<Cap>();Boulder boulder=null;
            switch(kind) {
                case CONE,FALLEN -> {
                    int body=kind==Kind.FALLEN?Math.max(2,(int)Math.round(h*.75)):h;
                    r0=.9+body*(.26+.24*Noise.unit(k^0xBL));
                    power=.75+.55*Noise.unit(k^0xCL);
                    apex=body+.9;coneTop=base+body;
                    if(kind==Kind.FALLEN) {
                        double bearing=2*Math.PI*Noise.unit(k^0xDL),dist=r0*.8+1.6+2.2*Noise.unit(k^0xEL);
                        double bxx=x+dist*Math.cos(bearing),bzz=z+dist*Math.sin(bearing);
                        var g=model.column((int)Math.floor(bxx),(int)Math.floor(bzz));
                        if(Double.isFinite(g.water())) return null;
                        double a=1.6+1.6*Noise.unit(k^0xFL);
                        boulder=new Boulder(bxx,bzz,(int)Math.floor(g.height()),a,a*(.6+.3*Noise.unit(k^0x10L)),1.2+.9*Noise.unit(k^0x11L),
                                2*Math.PI*Noise.unit(k^0x12L),(Noise.unit(k^0x13L)-.5)*.6,cs^0xB0L);
                    }
                }
                case CAPPED -> {
                    int capT=Math.clamp(1+(int)Math.floor(h*.1+Noise.unit(k^0x14L)*1.6),1,4);
                    int body=Math.max(1,h-capT);
                    neck=.8+.5*Noise.unit(k^0x15L)+Math.min(.6,body*.02);
                    r0=Math.max(neck+.8,.9+body*(.22+.2*Noise.unit(k^0xBL)));
                    power=.8+.5*Noise.unit(k^0xCL);
                    apex=body*(1.05+.35*Noise.unit(k^0x16L));coneTop=base+body;
                    caps.add(cap(x,z,base+body+1,capT,neck,k,cs));
                }
                case COLUMN -> {
                    int capT=Math.clamp(2+(int)Math.floor(Noise.unit(k^0x14L)*3.4),2,Math.min(5,Math.max(2,2+(h-10)/6)));
                    int body=h-capT;
                    // A shaft, not a pole: a column one block across rendered as a fence post, as tufa towers found.
                    double rs=Math.min(3.2,.95+.075*body*(.55+.45*Noise.unit(k^0x17L)));
                    r0=rs*(1.6+.8*Noise.unit(k^0xBL));
                    int foot=Math.max(2,(int)Math.round(body*(.22+.28*Noise.unit(k^0x18L))));
                    power=1.1+.7*Noise.unit(k^0xCL);apex=foot*1.35;coneTop=base+foot;
                    var shaft=shaft(0,0,foot-1,base+body,rs,k);
                    shafts.add(shaft);
                    caps.add(cap(x+shaft.leanX()*(body-foot+1),z+shaft.leanZ()*(body-foot+1),base+body+1,capT,rs*(1-shaft.taper())*(1-shaft.pinch()),k,cs));
                }
                default -> {// CLUSTER
                    int n=Noise.unit(k^0x19L)<.62?2:3;
                    r0=3.6+3.4*Noise.unit(k^0xBL);
                    int foot=Math.max(3,(int)Math.round(h*(.22+.2*Noise.unit(k^0x18L))));
                    power=.9+.4*Noise.unit(k^0xCL);apex=foot/(1-.62);coneTop=base+foot;
                    double turn=2*Math.PI*Noise.unit(k^0x1AL);
                    for(int i=0;i<n;i++) {
                        long sk=Noise.mix(k^(i+1)*0x51ED27L);
                        double bearing=turn+2*Math.PI*(i+.3*(Noise.unit(sk)-.5))/n,off=r0*(.42+.16*Noise.unit(sk^1));
                        int capT=Math.clamp(2+(int)Math.floor(Noise.unit(sk^2)*2.2),2,4);
                        int top=base+Math.max(foot+4,(int)Math.round(h*(.62+.38*Noise.unit(sk^3))))-capT;
                        double rs=1.3+.8*Noise.unit(sk^4);
                        // A sibling whose cap would grow into one already on the cone stands lower by its cap and two, or not at all.
                        Shaft shaft=null;Cap cap=null;
                        for(int tries=0;tries<3&&cap==null;tries++) {
                            shaft=shaft(off*Math.cos(bearing),off*Math.sin(bearing),foot-1,top,rs,sk);
                            double rise=top-base-foot+1;
                            cap=cap(x+shaft.ox()+shaft.leanX()*rise,z+shaft.oz()+shaft.leanZ()*rise,top+1,capT,rs*(1-shaft.taper())*(1-shaft.pinch()),sk,Noise.mix(sk^0xCA9L));
                            for(var other:caps) if(Math.abs(other.bottom()-cap.bottom())<Math.max(other.thickness(),capT)+2
                                    &&Math.hypot(other.cx()-cap.cx(),other.cz()-cap.cz())<other.radius()+cap.radius()+.5) {cap=null;top-=capT+3;break;}
                            if(top<base+foot+3) break;
                        }
                        if(cap==null) continue;
                        shafts.add(shaft);caps.add(cap);
                    }
                }
            }
            // The box, and the spacing: no chimney's cone grows into another's, bar the shared cone of a cluster.
            double extent=r0*(1.1+flute)+1;
            for(var sh:shafts) extent=Math.max(extent,Math.hypot(sh.ox(),sh.oz())+sh.radius()*1.3+Math.hypot(sh.leanX(),sh.leanZ())*(sh.top()-base)+1);
            for(var cap:caps) extent=Math.max(extent,Math.hypot(cap.cx()-x,cap.cz()-z)+cap.radius()*1.35+1.5);
            if(boulder!=null) extent=Math.max(extent,Math.hypot(boulder.x()-x,boulder.z()-z)+boulder.a()*1.2+1);
            for(int gz=Math.floorDiv((int)Math.floor(z-extent),16);gz<=Math.floorDiv((int)Math.floor(z+extent),16);gz++)
                for(int gx=Math.floorDiv((int)Math.floor(x-extent),16);gx<=Math.floorDiv((int)Math.floor(x+extent),16);gx++) {
                    var near=placed.get(key(gx,gz));
                    if(near==null) continue;
                    for(var o:near) {
                        // Cones CLEAR each other, and clear each other by more the further apart their feet stand up the slope:
                        // a cone reaches FOOT blocks under its own foot, so on a valley side an upslope neighbour's skirt runs
                        // down behind its downslope one, and at .82 of the two radii a mature field on steep ground fused into a
                        // continuous pale rampart with caps stuck on it -- a cliff face, not a field of chimneys.
                        double gap=Math.hypot(o.x()-x,o.z()-z),need=.98*(o.r0()+r0)+.8+.16*Math.abs(o.base()-base);
                        if(gap<need) return null;
                        if(boulder!=null&&Math.hypot(o.x()-boulder.x(),o.z()-boulder.z())<o.r0()+boulder.a()+.5) return null;
                        if(o.boulder()!=null&&Math.hypot(o.boulder().x()-x,o.boulder().z()-z)<r0+o.boulder().a()+.5) return null;
                        // No cap grows into a neighbour's: two caps at one height drew a dark band along a row of chimneys.
                        for(var mine:caps) for(var theirs:o.caps())
                            if(Math.abs(mine.bottom()-theirs.bottom())<Math.max(mine.thickness(),theirs.thickness())+2
                                    &&Math.hypot(mine.cx()-theirs.cx(),mine.cz()-theirs.cz())<(mine.radius()+theirs.radius())*1.1+.5) return null;
                    }
                }
            // Last, because it is the only test here that samples columns: not over a drop its cone cannot reach down (a bank cut
            // steeper than the lattice sees would leave its foot on air), and no fallen cap on ground falling away under it.
            for(int a=0;a<8;a++) {
                double ring=r0*(a%2==0?.95:.5),bearing=a*Math.PI/4;
                var g=model.column((int)Math.floor(x+ring*Math.cos(bearing)),(int)Math.floor(z+ring*Math.sin(bearing)));
                if(g.height()<base-FOOT+3||Double.isFinite(g.water())) return null;
            }
            if(boulder!=null) for(int a=0;a<4;a++) {
                double bearing=a*Math.PI/2;
                var g=model.column((int)Math.floor(boulder.x()+boulder.a()*.8*Math.cos(bearing)),(int)Math.floor(boulder.z()+boulder.a()*.8*Math.sin(bearing)));
                if(g.height()<boulder.base()-1||Double.isFinite(g.water())) return null;
            }
            int top=coneTop;
            for(var sh:shafts) top=Math.max(top,sh.top());
            for(var cap:caps) top=Math.max(top,cap.bottom()+cap.thickness()+1);
            if(boulder!=null) top=Math.max(top,boulder.base()+(int)Math.ceil(boulder.c()*2)+1);
            int e=(int)Math.ceil(extent);
            return new Chimney(id,kind,x,z,base,coneTop,r0,apex,power,neck,flute,shafts.toArray(Shaft[]::new),caps.toArray(Cap[]::new),boulder,welded,cs,
                    top,bx-e,bz-e,bx+e,bz+e);
        }
        private static Shaft shaft(double ox,double oz,double h0,int top,double radius,long k) {
            double lean=.1*Math.pow(Noise.unit(k^0x20L),1.5),bearing=2*Math.PI*Noise.unit(k^0x21L);
            return new Shaft(ox,oz,h0,top,radius,.14+.32*Noise.unit(k^0x22L),.12+.26*Noise.unit(k^0x23L),lean*Math.cos(bearing),lean*Math.sin(bearing));
        }
        /** A cap on a neck of radius {@code neck}: a boulder of the hard lid, overhanging its column by half a block to a block
         *  and a half on its long side, and in three of ten tilted or slid off true.
         *
         *  Every one is drawn its own shape. A field whose caps shared one profile and one circular plan read as the same hat
         *  stamped on every chimney, which is exactly what R168 forbids; so each takes its own plan ellipse and bearing (a
         *  boulder lying some way), its own widest height and its own roundness, from a flat slab with square sides to a domed
         *  boulder. */
        private static Cap cap(double x,double z,int bottom,int thickness,double neck,long k,long seed) {
            // Overhanging its neck, and by MORE the thicker that neck is: a fixed half-block-to-a-block-and-a-half overhang put a
            // four-block boulder on a knee-high cone's two-block neck, and a field of the short ones read as a row of golf tees.
            // The overhang is what a boulder wider than the column it shelters looks like, so it scales with the column.
            double radius=Math.max(neck,.8)+(.35+.6*Noise.unit(k^0x30L))*(.75+.45*Math.max(neck,.8))+.08*thickness;
            double oblate=.62+.38*Noise.unit(k^0x35L),axis=Math.PI*Noise.unit(k^0x36L);
            double peak=.2+.3*Noise.unit(k^0x37L),dome=.22+.62*Noise.unit(k^0x38L);
            double tiltX=0,tiltZ=0,slide=0,bearing=2*Math.PI*Noise.unit(k^0x31L);
            if(Noise.unit(k^0x32L)<.3) {
                // Tilted only where the boulder is thick enough to stay whole: a slab two blocks thick tilted apart into steps that
                // met only at their corners.
                if(thickness>=3) {
                    double tilt=.15+.25*Noise.unit(k^0x33L);
                    tiltX=tilt*Math.cos(bearing);tiltZ=tilt*Math.sin(bearing);
                }
                slide=.3+.5*Noise.unit(k^0x34L);
            }
            return new Cap(x+slide*Math.cos(bearing),z+slide*Math.sin(bearing),bottom,thickness,radius,tiltX,tiltZ,oblate,axis,peak,dome,seed);
        }
    }

    /** What the build lays on a field's ground. */
    public enum Floor {KEEP,BARE,COARSE}
    /** What grows on the soil a field keeps. */
    public enum Plant {NONE,DRY_GRASS,TALL_DRY_GRASS,GRASS,DEAD_BUSH}
    /** A field's treatment of one column's ground: how far out in the field it stands ({@link #t}), whether its soil is stripped
     *  to bare tuff (valley sides, chimney feet) or kept (valley floors, the plateau), with what growing on it, and how deep
     *  under the rim, how steep and how much of a valley side ({@link Layout#valley}) it is. */
    public record Ground(Field field,double t,Floor floor,Plant plant,double depth,double slope,double valley) {}
    /** The ground treatment of a column, or null off every field. */
    public Ground ground(int x,int z) {
        var f=field(x,z);
        if(f==null) return null;
        var s=model.column(x,z);
        if(!dry(s)) return null;
        var layout=layout(f);
        double t=t(f,x+.5,z+.5);
        double depth=layout.rim(x+.5,z+.5)-s.height(),slope=layout.slope(x+.5,z+.5),valley=layout.valley(x+.5,z+.5,s.height());
        long seed=f.seed();
        double rx=x*.8-z*.6,rz=x*.6+z*.8;
        double patch=.7*Noise.value(seed^0x91L,rx/9.5,0,rz/7)+.35*Noise.value(seed^0x92L,rz/3.1,0,rx/3.1);
        double apron=layout.apron(x,z,6);
        // Bare where the rain washes the soil off: down the valley sides, and round a chimney's foot where the rills run off it.
        // Toward the outline it takes more wash to strip the ground, so the bare tuff gives out in tongues down the slopes
        // rather than stopping at a line.
        double wash=Noise.smooth(Noise.clamp((slope-.25)/.5,0,1))*(.35+.65*valley)+Noise.smooth(Noise.clamp((2.5-apron)/2.5,0,1));
        double bar=.5+.8*Noise.smooth(Noise.clamp((t-.5)/.45,0,1));
        Floor floor=wash+.35*patch>bar?Floor.BARE:patch<-.45?Floor.COARSE:Floor.KEEP;
        Plant plant=Plant.NONE;
        if(floor!=Floor.BARE) {
            double roll=SubBiomes.roll(seed,x,z,0xD2L),wet=Noise.clamp(s.moisture(),0,1);
            plant=roll<.12+.1*wet?Plant.DRY_GRASS:roll<.15+.12*wet?Plant.TALL_DRY_GRASS:roll<.19+.16*wet?Plant.GRASS:roll<.205+.16*wet?Plant.DEAD_BUSH:Plant.NONE;
        }
        return new Ground(f,t,floor,plant,depth,slope,valley);
    }
    /** How far out past a field's outline, as a share of it ({@link #t}), its pale sheet can reach. */
    public static final double PALE_REACH=1.15;
    /** The lowest ground among a column and its four neighbours, rounded down: how far down a cliff at the column is open. */
    public int lowestAround(int x,int z) {
        double low=model.column(x,z).height();
        low=Math.min(low,model.column(x+1,z).height());low=Math.min(low,model.column(x-1,z).height());
        low=Math.min(low,model.column(x,z+1).height());low=Math.min(low,model.column(x,z-1).height());
        return (int)Math.floor(low);
    }
    /** Whether the tuff at a block of a field is the sheet's pale ignimbrite rather than the region's grey tuff. The contact is
     *  a facies change inside the rock, read in three dimensions, so where a cliff cuts it the pale and grey rock interfinger
     *  in tongues across the face instead of meeting in vertical stripes, as a contact read per column drew them. */
    public static boolean pale(Field f,int x,int y,int z) {
        double t=t(f,x+.5,z+.5);
        if(t<.82) return true;
        if(t>PALE_REACH) return false;
        return t+.17*Noise.value(f.seed()^0x9AL,x/34.0,y/7.0,z/34.0)+.05*Noise.value(f.seed()^0x9BL,x/9.0,y/4.0,z/9.0)<.98;
    }
}
