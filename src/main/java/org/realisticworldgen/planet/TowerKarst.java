package org.realisticworldgen.planet;

import java.util.*;

/** R382. Tower karst: Guilin and Ha Long. Isolated conical and dome-shaped limestone towers standing straight out of a flat
 *  alluvial plain, hundreds of them, undercut at the foot where water stands, honeycombed with caves, sheer-sided with green
 *  summits. Where the plain is drowned, the same towers stand out of the sea as islands with a wave-cut notch at the
 *  waterline.
 *
 *  ONE LEVEL EXPLAINS THE WHOLE LANDFORM, and that is why this is one class and not three. A thick carbonate platform in a
 *  wet tropical climate is dissolved down to the level the water table holds -- base level -- and no further, because below
 *  that level the rock is already saturated and the water carries no more lime. So the ground is planed flat AT that level,
 *  the residual hills stand on it, the notch is eaten at it, and the caves are dissolved along it. The plain, the undercut
 *  and the cave storey are the same fact read three ways, and {@link Field#water} is that fact. When the sea stands over
 *  that level the plain is drowned and the towers are islands -- which is the whole difference between Guilin and Ha Long,
 *  and is the only difference this class draws between them.
 *
 *  THE CAUSE, every clause a field the model already holds and all of them multiplied, so no single one can carry it:
 *  <ul>
 *  <li>THICK, PURE, UNBROKEN CARBONATE. The cell's stratigraphic column ({@link Lithology#sequence}) is led by a run of at
 *      least {@link #PURE_RUN} carbonate beds with no parting in it ({@link #pure}). Of the model's eighteen columns exactly
 *      one is that rock -- the KARSTIFIED carbonate platform -- and that is deliberate: a tower is a residual, so it needs a
 *      thickness of soluble rock with nothing in it to hold a bench up. The other carbonate column carries a mudstone
 *      parting two beds down, and a parting is what makes a stone forest's blades instead (R208);</li>
 *  <li>WORN DOWN TO A PLAIN ({@link #RELIEF_FULL} to {@link #RELIEF_GONE} of coarse relief). A corrosion plain is the END of
 *      a landscape and not a stage of one: a far lower bar than the stone forests' plateau, which runs to 130;</li>
 *  <li>AT BASE LEVEL. The carbonate surface stands between {@link #DROWNED_DEEP} metres UNDER the sea and {@link #PLAIN_MAX}
 *      over it. This is the clause that separates tower karst from every other karst the model has, and it is the physical
 *      statement R382 rests on: where the rock has been worn down TO the water table the residual is towers on a plain, and
 *      where it stands well ABOVE the water table the solution is all vadose, runs down the joints, and the residual is
 *      blades on a pavement. A cell under the sea joins a province only by connection to that province's own land, because a
 *      drowned platform is a plain the sea came over and not a patch of carbonate sea floor;</li>
 *  <li>HEAVY RAIN ({@link #WET_LOW} to {@link #WET_FULL}) and TROPICAL WARMTH ({@link #WARM_LOW} to {@link #WARM_FULL}),
 *      both bars over the stone forests', because a tower needs more solution than a blade does and needs it all year;</li>
 *  <li>TECTONICALLY QUIET ({@link #QUIET_FULL} to {@link #QUIET_GONE} of uplift). Base level must have held still long
 *      enough for the plain to be cut; uplift lifts the platform off its water table and the towers are dissected again.</li>
 *  </ul>
 *  Connected runs of that potential are karst provinces. Each carries FIELDS in proportion to its potential-weighted area,
 *  and a province big enough carries one at least; a field is a basin of plain with its towers on it, sited on a cell drawn
 *  by potential and kept only where its own footprint is already level, inside one face, and clear of every other field.
 *
 *  DISJOINT BY RULE, not by luck, from the three it could be confused with:
 *  <ul>
 *  <li>R208 STONE FORESTS are blades on a bare pavement over a wet carbonate UPLAND. Two rules part them and either alone
 *      would do it: the ROCK ({@link #pure} takes the karstified column and refuses the platform column, which is the one a
 *      stone forest most often stands on) and the LEVEL ({@link StoneForests#potential} refuses outright any cell where
 *      {@link #plainCountry} stands, which is the one physical statement above written once and read from both sides);</li>
 *  <li>R268 THE TIANKENG is a hole in a plateau: it needs metres of rock over a cave chamber's roof and level plateau all
 *      round it. Tower karst is what is left when that plateau has gone, so a pit is refused inside a field
 *      ({@link #covers}) -- there is no roof left to fall in;</li>
 *  <li>R381 THE TEPUI is sandstone. {@link Tepuis#cap} demands the column be LED by quartz or red sandstone and this demands
 *      it be led by carbonate, so the two can never name one cell and no guard is needed anywhere.</li>
 *  </ul>
 *  THE FORM. The plain is the landform as much as the towers are, so the sampler does both: the ground inside a field is
 *  drawn TO the field's own water level -- cut where it stands over it and filled with alluvium where it stands under it,
 *  which is what solution and river silt actually do -- and then the towers are raised out of it. Each tower is its own
 *  stamp and no two are alike: girth, height, taper, the lean of its axis, the roundness of its summit, the fluting down its
 *  sides and the benches its beds stand out on are all read per tower, and where two stand close their forms merge into the
 *  shared base a fengcong cluster has.
 *
 *  What a height field cannot hold is done by the carve ({@link Column}): the UNDERCUT at the foot, which is an overhang,
 *  and the CAVE STOREY, which is a honeycomb. Both are cut at the same water level, and the storey is carried down under the
 *  open plain until it has rock over it, so a foot cave's mouth is in the notch and its passage runs off into the rock --
 *  which is what a foot cave is. Nothing of a tower is held out of the ordinary carvers: R382 asks for towers honeycombed
 *  with caves, and the cave work the planet already has is what honeycombs them.
 *
 *  Built from the coarse fields alone in {@link PlanetModel}'s constructor, beside the tepuis and for their reason: the
 *  sampler reads it, so it can never ask the sampler for a column. */
public final class TowerKarst {
    /** Carbonate beds that must lead the column with no parting in them. */
    public static final int PURE_RUN=3;
    /** Coarse relief in metres at which the country is a corrosion plain, and at which it is hill country with no tower
     *  karst in it. Far below the stone forests' plateau bars, because this is the end of a landscape. */
    public static final double RELIEF_FULL=20,RELIEF_GONE=62;
    /** Metres over the sea the carbonate surface may stand and still be at base level, and the depth below it a drowned
     *  platform still counts to. Ha Long's platform stands in about twenty metres of water. */
    public static final double PLAIN_MAX=58,DROWNED_DEEP=26;
    /** The share of a field's footprint that must already stand under the sea for the basin to be a drowned one: then the
     *  plain is a bay floor, the towers are islands, and their notch is cut by waves rather than by standing fresh water.
     *  That is the whole of the difference between Guilin and Ha Long and it is drawn nowhere else. */
    public static final double DROWNED_SHARE=.34;
    /** Stored moisture at which solution is heavy enough and at which it is full. Over the stone forests' .50 and .70:
     *  a tower needs more rain than a blade does, and needs it all year. */
    public static final double WET_LOW=.58,WET_FULL=.80;
    /** Stored temperature at which it starts and at which it is fully tropical. Over the stone forests' .05 and .22. */
    public static final double WARM_LOW=.12,WARM_FULL=.30;
    /** Uplift at which base level has held still long enough, and at which it has not. */
    public static final double QUIET_FULL=5,QUIET_GONE=28;
    /** Fields per square kilometre of potential-weighted province, and the least such area that carries one. */
    static final double DENSITY=.10,MIN_PROVINCE=.05;
    /** Field radius bounds in blocks before the outline. Guilin's tower plain is tens of kilometres across and Ha Long's
     *  bay a few; a field here is one basin of it, wide enough to hold hundreds of towers. */
    public static final double RADIUS_MIN=340,RADIUS_MAX=1500;
    /** How far past its radius a field's lobed outline and its margin can carry it, as a factor. */
    public static final double REACH=1.30;
    /** The most the coarse ground may rise and fall over a footprint, in metres, for a plain to be drawn on it. */
    public static final double LEVEL=54;
    /** Least ground between two fields' reaches, in blocks. */
    static final double GAP=260;
    /** Mean spacing of the towers, in blocks, before the per-field and per-place variation. */
    public static final double TOWER_CELL=84;
    /** Tower girth bounds: the mean plan radius before the outline, in blocks. */
    public static final double GIRTH_MIN=9,GIRTH_MAX=44;
    /** Tower height bounds over the plain, in blocks. Guilin's peaks stand a hundred to two hundred metres. */
    public static final double TOWER_MIN=17,TOWER_MAX=112;
    /** How far the undercut is eaten back into the foot at its deepest, in blocks, and how far a wave-cut notch is: the sea
     *  cuts faster than standing fresh water does, which is why Ha Long's notch is the one you can see from a boat. */
    public static final double NOTCH_IN=5.0,NOTCH_IN_SEA=7.2;
    /** How far the notch reaches under and over the water level, in blocks. */
    public static final double NOTCH_DOWN=2.4,NOTCH_UP=3.6;
    /** How far the foot flares out over the last {@link #FLARE} blocks of its rise, in blocks: the spread the notch is
     *  afterwards eaten into. */
    public static final double FLARE=8,FLARE_OUT=4.2;
    /** The cave storey: how far under the open plain its roof is carried, how tall a passage is, and the least rock it will
     *  leave over itself anywhere. */
    public static final double CAVE_ROOF=9,CAVE_TALL_MIN=2.4,CAVE_TALL_MAX=6.5,CAVE_ROOF_MIN=4;
    /** Mean spacing of the cave storey's conduits in blocks, and the share of those joints dissolved open. */
    public static final double CONDUIT_SPACING=54,CONDUIT_SHARE=.46;
    /** How far over the water level the black band a tower wears reaches, in blocks. */
    public static final double WET_BAND=4.5;
    /** The bar the local gradient must pass for a tower's face to count as sheer, so it keeps no soil. */
    public static final double SHEER_BAR=.42;
    private static final long SALT=0x70_4E_4B_57L;
    private static final int BIN=256;

    /** One tower karst field: a basin of plain and the towers standing on it. {@code x, z} is its centre in blocks;
     *  {@code water} the level solution, the notch and the cave storey are all held at, which is the plain's own surface;
     *  {@code drowned} whether that level lies at or under the sea, so the plain is a bay and the towers are islands;
     *  {@code strike} the direction the main joint set runs and {@code cross} the second's, which the towers stand along
     *  and the conduits are dissolved down; {@code cell} the mean tower spacing here; {@code wet} how wet the country is. */
    public record Field(int id,int province,int face,double x,double z,double radius,double water,boolean drowned,
                        double strike,double cross,double cell,double wet,double warm,long seed) {
        /** The furthest from the centre anything of this field can stand, in blocks. */
        public double reach() {return radius*REACH;}
    }
    /** Where a column stands. NONE off every field; PLAIN on the flat between the towers; TOWER on one. */
    public enum Band {NONE,PLAIN,TOWER}

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int sea;
    private final List<Field> fields;
    /** Per coarse cell, the field whose reach covers it as id+1; 0 almost everywhere, and the sampler's whole fast path. */
    private final int[] cover;
    /** The fields of a cell reached by more than one, indexed by {@code -cover[cell]-1}. Empty on almost every planet. */
    private final List<int[]> crowd;
    private final Map<Long,int[]> bins;
    private final int provinces;
    private final String census;

    TowerKarst(PlanetModel model,float[] height,float[] moisture,float[] temperature,float[] uplift,float[] relief,
               RiverNetwork rivers,LakeGraph lakes) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        var config=model.config;double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        int count=grid.count;
        float[] potential=new float[count];
        for(int i=0;i<count;i++) potential[i]=(float)potential(model,i,height,moisture,temperature,uplift,relief);
        // A drowned platform is a plain the sea came over, so it joins a province by CONNECTION to that province's own land
        // and never on its own: a patch of carbonate sea floor with no plain behind it is a bank, not a Ha Long.
        boolean[] shelf=new boolean[count];
        for(int i=0;i<count;i++) shelf[i]=potential[i]<=0&&drownable(model,i,height,relief);
        int[] province=new int[count];Arrays.fill(province,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[count];
        for(int i=0;i<count;i++) {
            if(potential[i]<=0||province[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;province[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to==at||province[to]>=0) continue;
                    if(potential[to]>0||shelf[to]) {province[to]=id;queue[tail++]=to;}
                }
            }
            int[] cells=Arrays.copyOf(queue,tail);Arrays.sort(cells);members.add(cells);
        }
        record Candidate(int province,double radius,long seed) {}
        var candidates=new ArrayList<Candidate>();var weights=new ArrayList<double[]>();int karst=0;double biggest=0;
        for(int d=0;d<members.size();d++) {
            int[] cells=members.get(d);
            double area=0,total=0;double[] weight=new double[cells.length];
            for(int k=0;k<cells.length;k++) {
                int c=cells[k];area+=potential[c]*cellArea;
                double f=RegionalTerrain.field(model.seed^SALT^0x9A1FL,config,grid.face(c),grid.u(c),grid.v(c),2800);
                weight[k]=potential[c]*potential[c]*(.4+.6*(f+1)*.5);
                total+=weight[k];weight[k]=total;
            }
            weights.add(weight);
            biggest=Math.max(biggest,area);
            long provinceSeed=Noise.mix(model.seed^SALT^cells[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int n=(int)Math.floor(expected)+(Noise.unit(provinceSeed^1)<expected-Math.floor(expected)?1:0);
            if(n==0&&area>=MIN_PROVINCE) n=1;
            n=Math.min(n,Math.max(1,cells.length));
            if(n>0) karst++;
            for(int k=0;k<n;k++) {
                long fieldSeed=Noise.mix(provinceSeed^(k+1)*0xC2B2AE3D27D4EB4FL);
                // Most basins modest, a few very wide: how much of the platform has been taken down to base level here.
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(fieldSeed^5),1.30);
                candidates.add(new Candidate(d,radius,fieldSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Field>();int[] rejected=new int[7];// 0 face edge, 1 under the bar, 2 not level, 3 off base level, 4 crowded, 5 a tepui in it, 6 a river across the bay
        for(var c:candidates) {
            int[] cells=members.get(c.province());double[] weight=weights.get(c.province());
            Field field=null;int reason=-1;
            // Ten tries, each a fresh draw from the province: a basin that cannot be drawn where the first draw put it is
            // one that lies somewhere else in the same platform, and the size comes down only after several failures.
            for(int attempt=0;attempt<10&&field==null;attempt++) {
                long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                double pick=Noise.unit(draw^2)*weight[weight.length-1];
                int k=0;while(k<cells.length-1&&weight[k]<pick) k++;
                int at=cells[k];
                double[] centre=grid.block(grid.face(at),grid.x(at)+Noise.unit(draw^3)-.5,grid.z(at)+Noise.unit(draw^4)-.5);
                double tried=c.radius()*(.72+.28*Math.max(potential[at],.35))*Math.pow(.88,attempt/3);
                if(tried<RADIUS_MIN*.55) break;
                var made=validate(c.province(),at,centre[0],centre[1],tried,c.seed(),placed,potential,height,moisture,
                        temperature,rivers,lakes,false);
                if(made instanceof Field f) field=f;else reason=(Integer)made;
            }
            if(field==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(field);
        }
        // A small bay can straddle a coastal contact too narrow for an inland draw. Keep every
        // original field and id. Only try this where the minimum inland radius spans two cells.
        if(model.coastalKarst()&&2*cw<=RADIUS_MIN)
            inlets(members,placed,shelf,potential,height,moisture,temperature,rivers,lakes);
        fields=List.copyOf(placed);provinces=karst;
        cover=new int[count];
        // A cell can lie in the cover SQUARE of more than one field even where their reaches are a long way apart: the
        // square is drawn about each centre and its corners stand half as far again as the field does. Written as one id a
        // cell then held whichever field was stamped last, and every column of the EARLIER field's plain under that cell
        // was handed a field whose reach does not contain it, got no plain, and came out as the country's own hillside --
        // a hole in the landform with edges square to the world axes, which is what the first plan render showed. So a
        // crowded cell holds every field that can reach it: positive is the one field, negative an index into crowd.
        var painted=new HashMap<Integer,List<Integer>>();
        for(var f:fields) {
            int reach=(int)Math.ceil(f.reach()/cw+Math.sqrt(2)/2)+1;
            int at=grid.cellAt(f.x(),f.z());int face=grid.face(at),cx=grid.x(at),cz=grid.z(at);
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++)
                painted.computeIfAbsent(grid.index(face,cx+dx,cz+dz),q->new ArrayList<>()).add(f.id());
        }
        var many=new ArrayList<int[]>();
        for(var e:painted.entrySet()) {
            var ids=e.getValue();
            if(ids.size()==1) {cover[e.getKey()]=ids.get(0)+1;continue;}
            many.add(ids.stream().mapToInt(Integer::intValue).toArray());
            cover[e.getKey()]=-many.size();
        }
        crowd=List.copyOf(many);
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=(int)Math.ceil(f.reach())+2;
            for(int bz=Math.floorDiv((int)Math.floor(f.z()-span),BIN);bz<=Math.floorDiv((int)Math.floor(f.z()+span),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x()-span),BIN);bx<=Math.floorDiv((int)Math.floor(f.x()+span),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),q->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        long drowned=fields.stream().filter(Field::drowned).count();
        census=String.format(Locale.ROOT,"%d tower karst fields (%d of them drowned) in %d karst provinces of %d found "
                        +"(biggest %.2f km2 of potential-weighted plain against a bar of %.2f, %d candidates); rejected: "
                        +"%d at a face edge, %d under the bar at the centre, %d on ground that is not level, %d off base level, "
                        +"%d crowding another, %d with a tepui standing in them, %d a bay with a river graded across it",
                fields.size(),drowned,fields.stream().mapToInt(Field::province).distinct().count(),members.size(),
                biggest,MIN_PROVINCE,candidates.size(),
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],rejected[5],rejected[6]);
    }

    /** How strongly a coarse cell is tower karst country, 0..1. Public so the census and the locator ask exactly the
     *  question the placement did. */
    public static double potential(PlanetModel model,int cell) {
        return potential(model,cell,null,null,null,null,null);
    }
    private static double potential(PlanetModel model,int cell,float[] height,float[] moisture,float[] temperature,
                                    float[] uplift,float[] relief) {
        int sea=model.config.seaLevel();
        double h=height!=null?height[cell]:model.height(cell);
        if(h<=sea) return 0;
        if(!pure(model.lithology.sequence(cell))) return 0;
        // AT BASE LEVEL: the one clause that separates this from every other karst the model has.
        double atBase=1-ramp(h-sea,PLAIN_MAX*.62,PLAIN_MAX);
        if(atBase<=0) return 0;
        double plain=1-ramp(relief!=null?relief[cell]:model.relief(cell),RELIEF_FULL,RELIEF_GONE);
        if(plain<=0) return 0;
        double wet=ramp(moisture!=null?moisture[cell]:model.moisture(cell),WET_LOW,WET_FULL);
        if(wet<=0) return 0;
        double warm=ramp(temperature!=null?temperature[cell]:model.temperature(cell),WARM_LOW,WARM_FULL);
        if(warm<=0) return 0;
        double up=Math.abs(uplift!=null?uplift[cell]:model.uplift(cell));
        double quiet=1-ramp(up,QUIET_FULL,QUIET_GONE);
        return atBase*plain*wet*quiet*warm;
    }
    /** Whether a cell is drowned tower karst platform: the same rock and the same lack of relief, under the waterline and no
     *  deeper than a bay. Climate is not read here and could not be -- the cell is sea -- which is exactly why such a cell
     *  joins a province only by connection to the land whose climate DID pass. */
    private static boolean drownable(PlanetModel model,int cell,float[] height,float[] relief) {
        int sea=model.config.seaLevel();
        double h=height!=null?height[cell]:model.height(cell);
        if(h>sea||h<sea-DROWNED_DEEP) return false;
        if(!pure(model.lithology.sequence(cell))) return false;
        return (relief!=null?relief[cell]:model.relief(cell))<RELIEF_GONE;
    }
    /** THE ONE PHYSICAL STATEMENT, written once and read from both sides. Whether a coarse cell is carbonate country worn
     *  down TO the water table rather than standing over it: thick pure carbonate, no relief left, and a surface within a
     *  few tens of metres of the sea. Tower karst needs it; {@link StoneForests#potential} refuses any cell where it is
     *  true, because a plain at base level dissolves sideways into towers and only ground above the water table dissolves
     *  downward into blades. Read without climate, so it is the same answer for a province and for its drowned edge. */
    public static boolean plainCountry(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<sea-DROWNED_DEEP||h>sea+PLAIN_MAX) return false;
        if(!pure(model.lithology.sequence(cell))) return false;
        return model.relief(cell)<RELIEF_GONE;
    }
    /** A thick, pure, unbroken carbonate lead: {@link #PURE_RUN} carbonate beds at the top of the column with no parting in
     *  them. One of the model's eighteen columns is that rock, which is the point -- a tower is a residual, and a residual
     *  needs a thickness with nothing in it to hold a bench up. */
    public static boolean pure(Lithology.Unit[] sequence) {
        if(sequence.length<PURE_RUN) return false;
        for(int i=0;i<PURE_RUN;i++) if(!StoneForests.carbonate(sequence[i])) return false;
        return true;
    }
    static double ramp(double value,double low,double full) {return Noise.smooth(Noise.clamp((value-low)/(full-low),0,1));}

    private void inlets(List<int[]> members,List<Field> placed,boolean[] shelf,float[] potential,
                        float[] height,float[] moisture,float[] temperature,RiverNetwork rivers,LakeGraph lakes) {
        boolean[] bay=new boolean[members.size()];
        for(var field:placed) if(field.drowned()) bay[field.province()]=true;
        int[] step={1,0,-1,0,1};
        for(int id=0;id<members.size();id++) {
            if(bay[id]) continue;
            province:
            for(int cell:members.get(id)) {
                if(potential[cell]<=.06) continue;
                for(int d=0;d<4;d++) {
                    int dx=step[d],dz=step[d+1],wet=grid.neighbor(cell,dx,dz);
                    if(!shelf[wet]||grid.face(wet)!=grid.face(cell)) continue;
                    double[] p=grid.block(grid.face(cell),grid.x(cell)+dx*.5,grid.z(cell)+dz*.5);
                    long fieldSeed=Noise.mix(seed^SALT^((long)cell<<32)^wet);
                    // Same shrink factor as an inland attempt. Keep room for multiple towers.
                    for(double r=RADIUS_MIN;;r=Math.max(2*TOWER_CELL,r*.88)) {
                        var made=validate(id,cell,p[0],p[1],r,fieldSeed,placed,potential,height,moisture,temperature,rivers,lakes,true);
                        if(made instanceof Field f&&islands(f)) {
                            placed.add(f);
                            break province;
                        }
                        if(r<=2*TOWER_CELL) break;
                    }
                }
            }
        }
    }

    // Keep a cluster, never just an empty depression. Rejected attempts must not populate
    // towerCache: their id will be reused by the next candidate.
    private boolean islands(Field f) {
        int span=(int)Math.ceil(f.reach()/f.cell())+1,n=0;
        for(int z=-span;z<=span;z++) for(int x=-span;x<=span;x++) {
            var t=computeTower(f,x,z);
            if(t!=null&&develop(f,t.x(),t.z())>=.9&&++n==2) return true;
        }
        return false;
    }

    /** A field where the ground allows one, or the reason (an Integer) it does not. */
    private Object validate(int provinceId,int cell,double x,double z,double radius,long fieldSeed,List<Field> placed,
                            float[] potential,float[] height,float[] moisture,float[] temperature,
                            RiverNetwork rivers,LakeGraph lakes,boolean inlet) {
        var config=model.config;double cw=config.cellWidth();
        var centre=grid.facePoint(x,z);int face=centre.face();
        double reach=radius*REACH;
        double gx=(centre.u()+1)*grid.n*.5-.5,gz=(centre.v()+1)*grid.n*.5-.5,margin=(reach+24)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        if(potential[cell]<=.06) return 1;
        // The whole reach on one face, and the coarse ground under it already level: the plain is cut by solution and not
        // by this, so a basin is drawn only where the platform has already been worn nearly flat. The low quantile of that
        // ground is the level the water table holds, and it is the one datum the plain, the notch and the caves all read.
        int span=(int)Math.ceil(reach/cw)+1;
        int cx=grid.x(cell),cz=grid.z(cell);
        double lo=Double.MAX_VALUE,hi=-Double.MAX_VALUE;int submerged=0,carbonate=0;
        var sampled=new ArrayList<Double>();
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
            double metres=inlet?Math.hypot(cx+dx-gx,cz+dz-gz)*cw:Math.hypot(dx,dz)*cw;
            if(metres>reach+cw) continue;
            int c=grid.index(face,cx+dx,cz+dz);
            if(grid.face(c)!=face) return 0;
            double h=height[c];
            if(inlet) {
                // The full cell halo still vetoes channels and standing inland water. Measure
                // shelf relief and inundation inside the actual reach about the contact.
                if(rivers.contains(c)||lakes.lake(c)>=0||model.drainage.closed(c)) return 6;
                if(metres>reach) continue;
                if(h<=sea&&(h<sea-DROWNED_DEEP||model.drainage.downstream(c)>=0)) return 3;
                if(pure(model.lithology.sequence(c))) carbonate++;
            }
            lo=Math.min(lo,h);hi=Math.max(hi,h);sampled.add(h);
            if(h<=sea) submerged++;
        }
        if(sampled.isEmpty()||hi-lo>LEVEL) return 2;
        if(inlet&&(carbonate*2<=sampled.size()||carbonate*cw*cw/1e6<MIN_PROVINCE)) return 1;
        Collections.sort(sampled);
        double datum=sampled.get(Math.min(sampled.size()-1,(int)(.22*sampled.size())));
        // DROWNED when the basin is mostly under water: the plain is the same plain and the towers the same towers, and
        // the sea is simply standing over the level solution cut them to. That is Ha Long, and it is why a drowned field is
        // sited on a coast of the province rather than drawn as a separate thing.
        boolean drowned=submerged>=DROWNED_SHARE*sampled.size()||datum<=sea;
        if(inlet&&!drowned) return 3;
        double water=drowned?sea:Noise.clamp(datum,sea+1,sea+PLAIN_MAX);
        if(!drowned&&(datum>sea+PLAIN_MAX||datum<=sea)) return 3;
        // A river may run ACROSS a dry plain -- that is the Li at Guilin, and this form is placed before the channel
        // shaping precisely so it can. It may not run across a BAY. A drowned plain's surface is cut below the sea by this
        // and by nothing else, so the coarse field still calls those cells land and the channel pass, which reads the
        // coarse field, grades a course straight over the water: the first Ha Long render carried a levee nine hundred
        // blocks long across the middle of the bay with a river in it, and in section it was a flat-topped angular wedge
        // among the islands. So a bay is refused where a channel crosses the part of it that is fully developed. Near the
        // MARGIN a channel is welcome and is left alone, because a river entering a bay at its edge is a river mouth.
        if(drowned) {
            int inner=(int)Math.ceil(radius*.62/cw);
            for(int dz=-inner;dz<=inner;dz++) for(int dx=-inner;dx<=inner;dx++) {
                if(Math.hypot(dx,dz)*cw>radius*.62) continue;
                int c=grid.index(face,cx+dx,cz+dz);
                if(height[c]>sea&&(rivers.contains(c)||lakes.lake(c)>=0)) return 6;
            }
        }
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<o.reach()+reach+GAP) return 4;
        // R381. A tepui is quartz sandstone and does not dissolve, so a corrosion plain cannot be cut across one: where the
        // two would meet, the plain gives way. It has to be this way round and not the other -- the tepuis are built first,
        // and this is the only form in the sampler that LOWERS ground, so a plain drawn over a table mountain would plane
        // two hundred blocks of cap off it. Their lithologies already make the two disjoint cell by cell; this is about the
        // REACH of two big forms, which is a different question and needs its own answer.
        for(var t:model.tepuis.tepuis())
            if(t.face()==face&&Math.hypot(t.x()-x,t.z()-z)<t.reach()+reach+GAP) return 5;
        var p=grid.facePoint(x,z);
        // The joint strike from a regional field read as a doubled angle, so neighbouring fields of one platform share
        // their jointing -- they are one limestone broken along the same fractures -- and the planet's strikes cover every
        // direction rather than bunching where a single noise sits near nought.
        double a=RegionalTerrain.field(model.seed^SALT^0x57A1L,config,p.face(),p.u(),p.v(),3000);
        double b=RegionalTerrain.field(model.seed^SALT^0x57B2L,config,p.face(),p.u(),p.v(),3000);
        double strike=.5*Math.atan2(b,a)+.11*(Noise.unit(fieldSeed^8)-.5);
        double cross=strike+Math.toRadians(56+34*Noise.unit(fieldSeed^9))*(Noise.unit(fieldSeed^10)<.5?1:-1);
        double spacing=TOWER_CELL*(.78+.52*Noise.unit(fieldSeed^11));
        double wet=Noise.clamp((moisture[cell]-WET_LOW)/(1-WET_LOW),0,1);
        double warm=Noise.clamp((temperature[cell]-WARM_LOW)/(1-WARM_LOW),0,1);
        return new Field(placed.size(),provinceId,face,x,z,radius,water,drowned,strike,cross,spacing,wet,warm,fieldSeed);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Field> fields() {return fields;}
    public int provinces() {return provinces;}
    public String census() {return census;}

    /** Whether any field's reach covers a coarse cell. The sampler's gate: one array read for every column in the world,
     *  and false almost everywhere, so nothing else here is ever paid for off a field. */
    public boolean reaches(int cell) {return cover[cell]!=0;}
    /** The field whose reach a block column lies in, or null. One array read off every field, which is almost everywhere. */
    public Field at(int cell,double blockX,double blockZ) {
        int id=cover[cell];
        if(id==0) return null;
        if(id>0) return within(fields.get(id-1),blockX,blockZ);
        for(int i:crowd.get(-id-1)) {
            var f=within(fields.get(i),blockX,blockZ);
            if(f!=null) return f;
        }
        return null;
    }
    public Field at(double blockX,double blockZ) {
        if(fields.isEmpty()) return null;
        int[] ids=bins.get(key(Math.floorDiv((int)Math.floor(blockX),BIN),Math.floorDiv((int)Math.floor(blockZ),BIN)));
        if(ids==null) return null;
        for(int id:ids) {
            var f=within(fields.get(id),blockX,blockZ);
            if(f!=null) return f;
        }
        return null;
    }
    /** The field itself where a block stands inside its reach, or null. RADIAL, because the reach is a radius: a square
     *  test here would hand a column in one field's corner to a neighbour that cannot reach it and the sampler would draw
     *  no plain at all. Two fields are kept {@link #GAP} apart, so at most one of them can ever answer. */
    private static Field within(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z();
        return dx*dx+dz*dz>f.reach()*f.reach()?null:f;
    }
    /** Whether any field can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(fields.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ-1,BIN);bz<=Math.floorDiv(minZ+16,BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,BIN);bx<=Math.floorDiv(minX+16,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }
    /** R268. Whether a field's plain covers a point, for the tiankeng, which is refused there: a collapse pit needs a
     *  plateau over a chamber, and tower karst is what is left when the plateau has gone. */
    public boolean covers(double blockX,double blockZ) {
        var f=at(blockX,blockZ);
        return f!=null&&develop(f,blockX,blockZ)>0;
    }

    // ------------------------------------------------------------------------------------------------------ the form

    /** Value noise read in coordinates turned by {@code angle} radians and scaled by {@code scale} blocks, so no octave
     *  shares the lattice's axes or the blocks'. */
    double field(long salt,double bx,double bz,double scale,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return Noise.value(seed^SALT^salt,(bx*c-bz*s)/scale,0,(bx*s+bz*c)/scale);
    }
    private double unit(long salt,double bx,double bz,double scale,double angle) {return .5+.5*field(salt,bx,bz,scale,angle);}

    /** How far the field's plain is developed at a point, 1 in its core and 0 outside its lobed outline. The outline is a
     *  closed curve only in the sense a coastline is: three angular octaves for the shape of the basin and three more read
     *  AT THE OUTLINE POINT ITSELF, so the edge of the plain runs out into embayments and back into spurs. */
    public double develop(Field f,double bx,double bz) {
        double dx=bx-f.x(),dz=bz-f.z(),r=Math.hypot(dx,dz);
        if(r>f.reach()) return 0;
        double ux=r<1e-6?1:dx/r,uz=r<1e-6?0:dz/r;
        double lobes=1+.26*Noise.value(f.seed()^0x11L,1.6*ux+13,0,1.6*uz+13)
                +.15*Noise.value(f.seed()^0x12L,3.7*uz+29,0,3.7*ux+5)
                +.075*Noise.value(f.seed()^0x13L,8.1*ux+3,0,8.1*uz+17);
        double r0=f.radius()*Noise.clamp(lobes,.44,1.42);
        double px=f.x()+ux*r0,pz=f.z()+uz*r0;
        double warp=f.radius()*(.10*field(0x21L,px,pz,420,.29)+.05*field(0x22L,px,pz,140,1.21)
                +.022*field(0x23L,px,pz,38,2.03));
        double edge=Noise.clamp(r0+warp,f.radius()*.30,f.reach()-6);
        // The margin: a plain comes up out of the country round it over a couple of hundred blocks, so the edge of a basin
        // is a rise onto the hills and never a step at a circle.
        double margin=Math.max(60,Math.min(230,f.radius()*.34));
        return Noise.smooth(Noise.clamp((edge-r)/margin,0,1));
    }

    /** The plain's own surface at a point, in metres: the field's water level with the gentlest of gradients over it, so a
     *  corrosion plain drains somewhere and stands in water somewhere else without ever stopping being flat. A drowned
     *  field's plain lies under the sea, and that is its bay floor. */
    public double plain(Field f,double bx,double bz) {
        double swell=1.9*field(f.seed()^0x31L,bx,bz,760,.61)+.75*field(f.seed()^0x32L,bx,bz,210,2.17)
                +.28*field(f.seed()^0x33L,bx,bz,46,1.05);
        return f.water()+(f.drowned()?-5.5:.9)+swell;
    }

    /** One tower, resolved from the lattice cell it stands in. {@code x, z} is its foot's centre in blocks, {@code girth}
     *  its mean plan radius, {@code rise} how high it stands over the plain, {@code sheer} how vertical its sides are,
     *  {@code cap} what share of the rise the summit itself takes and {@code crown} the curve it falls in -- near one is a
     *  cone and over two a dome -- {@code leanX, leanZ} how far its axis is carried over between foot and summit, and
     *  {@code seed} everything else about it. */
    public record Tower(int cx,int cz,double x,double z,double girth,double rise,double sheer,double crown,double cap,
                        double leanX,double leanZ,long seed) {
        /** The furthest from its axis this tower's rock can stand, in blocks. */
        public double spread() {return girth()*1.50+FLARE_OUT+3;}
    }

    private record TowerHit(long key,Tower tower) {}
    private final TowerHit[] towerCache=new TowerHit[1<<14];
    /** The tower of one lattice cell of a field, or null where that cell carries none. Memoised the way a column is,
     *  because {@link #place} asks twenty-five cells and the build asks the same cells again for every column. */
    public Tower tower(Field f,int cx,int cz) {
        long k=(long)f.id()*0x9E3779B97F4A7C15L^(long)cx<<32^(cz&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(k^SALT^0x70E5L)&(towerCache.length-1));
        var held=towerCache[slot];
        if(held!=null&&held.key()==k) return held.tower();
        var made=computeTower(f,cx,cz);
        towerCache[slot]=new TowerHit(k,made);
        return made;
    }
    private Tower computeTower(Field f,int cx,int cz) {
        double cell=f.cell();
        // The cell's two coordinates are PACKED and then mixed, not multiplied apart and XORed together. XORing two
        // products is symmetric under negation in a way that gives real collisions: the tests found the towers at
        // (-1,-7) and (1,7) identical in height, girth, sheerness and summit -- the same stamp twice on one plain, which
        // is the one thing R168 names outright. Packing is injective over every cell a field can hold, and multiplying
        // by an odd constant afterwards is a bijection, so no two cells can share a seed again.
        long h=Noise.mix(seed^SALT^f.seed()^0x70E5L^(((long)cx<<32^(cz&0xFFFFFFFFL))*0x9E3779B97F4A7C15L));
        double bx=f.x()+(cx+.5)*cell,bz=f.z()+(cz+.5)*cell;
        // Towers stand in CROWDS and not at one rate over the whole plain: a stretch of close-set peaks, then open ground.
        // Spread at one rate they paved the basin, and a plain paved in towers is not a plain with towers on it (R168).
        double crowd=Noise.clamp(unit(f.seed()^0x41L,bx,bz,560,1.37)*1.85-.50,0,1);
        if(Noise.unit(h^1)>.28+.56*crowd) return null;
        // Off the lattice, and pulled ALONG the joints: a residual stands where two fractures did not meet, so a crowd of
        // them lines up down the strike without any of them being on a line.
        double jx=(Noise.unit(h^2)-.5)*.80,jz=(Noise.unit(h^3)-.5)*.80;
        double pull=.26*(Noise.unit(h^4)-.5);
        double x=bx+cell*(jx+pull*Math.cos(f.strike())),z=bz+cell*(jz+pull*Math.sin(f.strike()));
        double girth=GIRTH_MIN+(GIRTH_MAX-GIRTH_MIN)*Math.pow(Noise.unit(h^5),1.55);
        // Taller where it is broader, but only loosely: a narrow needle and a broad low dome both stand on a real plain.
        double rise=(TOWER_MIN+(TOWER_MAX-TOWER_MIN)*Math.pow(Noise.unit(h^6),1.25))
                *Noise.clamp(.52+.62*Math.sqrt(girth/26),.45,1.32);
        double sheer=3.4+9.0*Noise.unit(h^7);
        // How the tower is finished at the top. A tower with no summit of its own is a mesa, and a plain of mesas is R268's
        // country and not this one, so every tower spends some of its rise on a summit: a quarter of it on the sheerest
        // stacks, two thirds on a worn dome. The curve that summit falls in is read apart from the share, so a cone and a
        // dome of the same height are both drawn.
        double cap=.22+.46*Math.pow(Noise.unit(h^8),.85);
        double crown=.90+1.70*Math.pow(Noise.unit(h^12),1.15);
        // The axis leans: the joints a tower stands between dip, so the residual between them leans with them, and a plain
        // of towers all standing plumb reads as a set of drawn cones.
        double leanTo=6.2831853*Noise.unit(h^9),leanBy=girth*.32*Math.pow(Noise.unit(h^10),1.4);
        return new Tower(cx,cz,x,z,girth,rise,sheer,crown,cap,leanBy*Math.cos(leanTo),leanBy*Math.sin(leanTo),h);
    }

    /** The tower's plan radius along a bearing, in blocks, at a height {@code above} its foot and a fraction {@code frac} of
     *  its rise: the lobed outline, the vertical fluting the rain cuts down it, and the benches its beds stand out on. The
     *  flare of the foot is NOT here -- it is a skirt of ground banked against the wall ({@link #rise}), not a widening of
     *  the wall itself, and putting it here made a radius the height field could never reach: the wall's radius is read at
     *  the column's own height, so a column standing out on the flare was outside the wall at its own height and the flare
     *  never appeared in the terrain at all. */
    public double girthAt(Tower t,double ux,double uz,double frac,double above) {
        double lobes=1+.23*Noise.value(t.seed()^0x21L,1.9*ux+7,0,1.9*uz+7)
                +.13*Noise.value(t.seed()^0x22L,4.3*uz+23,0,4.3*ux+11)
                +.065*Noise.value(t.seed()^0x23L,9.7*ux+3,0,9.7*uz+31);
        double r=t.girth()*Noise.clamp(lobes,.46,1.44);
        // Rain fluting: runnels down the face, read in the bearing and the height together so they run VERTICALLY rather
        // than ringing the tower, and fading out toward the summit, which has no catchment over it to cut them.
        double flute=(.55+.85*Noise.unit(t.seed()^0x24L))*(.30+.70*frac);
        r-=flute*(.5+.5*Noise.value(t.seed()^0x25L,ux*7.3+uz*2.1,0,frac*9.5))
                +.45*Noise.value(t.seed()^0x26L,ux*17+uz*5,0,frac*26);
        // The beds: a limestone tower is bedded, and one bed in a few stands out as a bench round it. Broken round the
        // circuit by a second field, so no bench runs as a ledge all the way round.
        double bed=above/(2.6+2.4*Noise.unit(t.seed()^0x27L));
        double stand=Noise.value(t.seed()^0x28L,bed,0,3.1);
        r+=.85*stand*Noise.clamp(.4+.9*Noise.value(t.seed()^0x29L,ux*3.1,0,uz*3.1+bed*.2),0,1);
        return Math.max(1.2,r);
    }
    /** How far out of the wall the flare at the foot reaches along a bearing, in blocks: the skirt of rock a tower stands
     *  out of, which is the ground the undercut is afterwards eaten into. */
    private double flare(Tower t,double ux,double uz) {
        return FLARE_OUT*(.55+.45*(.5+.5*Noise.value(t.seed()^0x2AL,ux*5.1,0,uz*5.1)));
    }

    /** How high one tower stands over the plain at a block, in metres, 0 off it. The lean is solved in two passes: the
     *  height fraction from the plumb form, then the axis carried over by that fraction and the form read again, which is
     *  what makes a leaning tower rather than a sheared one. */
    public double towerRise(Tower t,double bx,double bz) {
        double above=rise(t,bx,bz,0);
        if(above<=0) return 0;
        return rise(t,bx,bz,Noise.clamp(above/Math.max(1,t.rise()),0,1));
    }
    private double rise(Tower t,double bx,double bz,double frac) {
        double dx=bx-t.x()-t.leanX()*frac,dz=bz-t.z()-t.leanZ()*frac;
        double r=Math.hypot(dx,dz);
        if(r>t.spread()) return 0;
        double ux=r<1e-6?1:dx/r,uz=r<1e-6?0:dz/r;
        double g=Math.max(1.2,girthAt(t,ux,uz,frac,frac*t.rise()));
        // SHEER. A vertical wall up nearly the whole of it, drawn in only near the top and finished as a dome or a cone by
        // the crown. Read as a smooth cone the towers were forty-five degree hills, which is the one reading this exponent
        // exists to prevent.
        double u=r/g;
        // SHEER. A vertical wall up nearly the whole of it. Read as a smooth cone the towers were forty-five degree hills,
        // which is the one reading this exponent exists to prevent.
        double core=u>=1?0:Math.pow(Math.max(0,1-Math.pow(u,t.sheer())),.35);
        // THE SUMMIT, drawn as its own thing standing on that wall. The wall term ALONE is a MESA and no exponent over it
        // can help: with a sheerness of eight, (1 - u^sheer) is still within half a per cent of one over the whole middle
        // half of the disc, so every tower came out flat-topped -- which is exactly what the first summit render showed, a
        // lawn running away to the horizon where a summit should have been. A residual hill has no flat on it, because the
        // summit is the last of the rock to go and it goes from the outside in. So the top {@code cap} of the rise falls
        // away from the axis in the tower's own curve, and the wall carries only the rest.
        double wall=t.rise()*((1-t.cap())*core+t.cap()*Math.max(0,1-Math.pow(u,t.crown())));
        // THE FLARE. A skirt of rock banked round the foot, a few blocks high and a few blocks out: the spread a limestone
        // tower has where it meets its own plain, and the ground the undercut is afterwards eaten into. Read at the FOOT'S
        // radius and not at this column's height, which is what makes it reachable at all.
        double footR=girthAt(t,ux,uz,0,0)+flare(t,ux,uz);
        double skirt=FLARE*Noise.smooth(Noise.clamp((footR-r)/(FLARE_OUT+2.5),0,1));
        return Math.max(wall,skirt);
    }
    /** The tower's plan radius at its FOOT along a bearing, flare and all: the outer edge of the rock the undercut is eaten
     *  into. */
    public double foot(Tower t,double ux,double uz) {return girthAt(t,ux,uz,0,0)+flare(t,ux,uz);}

    /** Where a column stands in a field, resolved once: how developed the plain is, its level, how high the towers raise
     *  the ground over it, which band it is in, and which tower it is on. */
    public record Place(Field field,double develop,double plain,double above,Band band,Tower tower) {}
    public static final Place NOWHERE=new Place(null,0,0,0,Band.NONE,null);

    /** The form at a block column. Pure, and the one answer the sampler, the biome, the carve, the build, the census and the
     *  renders all read. */
    public Place place(Field f,double bx,double bz) {
        if(f==null) return NOWHERE;
        double develop=develop(f,bx,bz);
        if(develop<=0) return NOWHERE;
        double plain=plain(f,bx,bz);
        double cell=f.cell();
        int cx=(int)Math.floor((bx-f.x())/cell),cz=(int)Math.floor((bz-f.z())/cell);
        double best=0;Tower on=null;
        // Two cells each way, because the widest tower and the furthest jitter together reach past one cell. Where two
        // overlap the HIGHER wins, so a close-set pair coalesces into the shared base a fengcong cluster has rather than
        // one of them cutting a notch out of the other.
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            var t=tower(f,cx+dx,cz+dz);
            if(t==null) continue;
            if(Math.abs(bx-t.x())>t.spread()||Math.abs(bz-t.z())>t.spread()) continue;
            double rise=towerRise(t,bx,bz);
            if(rise>best) {best=rise;on=t;}
        }
        // The towers fade out with the plain at the field's margin, so neither can print a step where the field ends.
        best*=develop;
        Band band=best>1.0?Band.TOWER:Band.PLAIN;
        return new Place(f,develop,plain,best,band,band==Band.TOWER?on:null);
    }
    public Place place(double bx,double bz) {return place(at(bx,bz),bx,bz);}

    /** What the sampler does at a column: the ground drawn TO the plain -- cut where it stands over the water level and
     *  filled with alluvium where it stands under it, which is what solution and river silt actually do -- and then the
     *  towers raised out of it. Exactly {@code h} outside every field for the cost of one array read.
     *
     *  This is the one form in the sampler that is not raise-only, and it has to be: the plain is the landform as much as
     *  the towers are, and a plain that could only be filled would be the country's own relief with towers on top of it. */
    public double surface(int cell,double blockX,double blockZ,double h) {
        var f=at(cell,blockX,blockZ);
        if(f==null) return h;
        var p=place(f,blockX,blockZ);
        if(p.band()==Band.NONE) return h;
        return Noise.lerp(h,p.plain(),p.develop())+p.above();
    }

    // -------------------------------------------------------------------------------------- the notch and the caves

    /** How deep the undercut is eaten into a tower's foot along a bearing, in blocks: deeper where the water works hardest
     *  and barely there where it is sheltered, and deeper by half again where the sea cuts it rather than standing fresh
     *  water. Nowhere a turned groove. */
    public double notchDeep(Field f,Tower t,double ux,double uz) {
        double round=Noise.clamp(.72+.55*Noise.value(t.seed()^0x51L,ux*2.3+7,0,uz*2.3+7)
                +.25*Noise.value(t.seed()^0x52L,ux*6.1,0,uz*6.1),.10,1.35);
        // Never more than a share of the tower's own girth: a five-block notch round a nine-block stack would eat it
        // through at the waterline and stand the whole tower on nothing.
        return Math.min(t.girth()*.34,(f.drowned()?NOTCH_IN_SEA:NOTCH_IN)*round*(.62+.38*Noise.unit(t.seed()^0x53L)));
    }
    /** How much of that depth is cut at a height: all of it at the water level itself, dying away above and below, so the
     *  notch has a roof that overhangs and a floor that runs back out. */
    public static double notchBand(double d) {
        if(d<-NOTCH_DOWN||d>NOTCH_UP) return 0;
        return d<0?Noise.smooth(Noise.clamp(1+d/NOTCH_DOWN,0,1)):Noise.smooth(Noise.clamp(1-d/NOTCH_UP,0,1));
    }

    /** The cave storey's conduit at a column: how far inside an open passage the point stands, in blocks, and 0 outside
     *  every one. Two joint sets, dissolved open along some stretches and blind along others, which is what a phreatic maze
     *  is -- the passages are cut ALONG the same fractures the towers stand between, at the same level, by the same water. */
    public double conduit(Field f,double bx,double bz) {
        double px=bx-f.x(),pz=bz-f.z();
        double ca=Math.cos(f.strike()),sa=Math.sin(f.strike()),cb=Math.cos(f.cross()),sb=Math.sin(f.cross());
        double a=passage(f.seed()^0xC1L,px*ca+pz*sa,-px*sa+pz*ca,CONDUIT_SPACING);
        double b=passage(f.seed()^0xC2L,px*cb+pz*sb,-px*sb+pz*cb,CONDUIT_SPACING*1.31);
        return Math.max(a,b);
    }
    private double passage(long salt,double u,double v,double spacing) {
        int i0=(int)Math.floor(u/spacing);double best=0;
        for(int i=i0-1;i<=i0+1;i++) {
            long h=Noise.mix(seed^SALT^salt^(long)i*0x9E3779B97F4A7C15L);
            if(Noise.unit(h^1)>CONDUIT_SHARE) continue;
            // Off any spacing, wandering along its own length and stepping sideways between segments the way a joint runs
            // en echelon, so two neighbouring passages converge, part and jog rather than running parallel.
            double p=spacing*(i+.5+.76*(Noise.unit(h)-.5))+11*Noise.value(h^0x11L,v/230,0,3.1)
                    +3.4*Noise.value(h^0x12L,v/52,0,1.4);
            // Open over some stretches and blind over others: a conduit ends in a choke as often as it goes through.
            double open=Noise.value(h^0x21L,v/95,0,2.3)+.5*(Noise.unit(h^0x22L)-.5);
            if(open<-.16) continue;
            double strength=Noise.clamp((open+.16)/.42,0,1);
            double half=(2.4+5.2*Noise.unit(h^0x31L))*(.35+.65*Noise.clamp(.5+.9*Noise.value(h^0x33L,v/38,0,.9),0,1));
            double d=Math.abs(u-p)-.8*Noise.value(h^0x34L,v/5.5,0,1.2);
            best=Math.max(best,strength*(half-d));
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------- what is laid

    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[1<<13];
    /** What the carve and the build do at one block column, or null off every field. Racy direct-mapped memo, as the stone
     *  forests' and the tepuis' are: the answer is a pure function of position, so a miss recomputes it and a race costs one
     *  recomputation. */
    public Column column(int blockX,int blockZ) {
        if(fields.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        var held=recent[slot];
        if(held!=null&&held.key()==k) return held.column();
        var f=at(blockX,blockZ);
        Column made=null;
        if(f!=null) {
            var p=place(f,blockX+.5,blockZ+.5);
            if(p.band()!=Band.NONE) made=new Column(this,f,p,blockX,blockZ);
        }
        recent[slot]=new Held(k,made);
        return made;
    }

    /** What the carve cuts and what the build lays at one block of a column. */
    public enum Lay {KEEP,AIR,WATER,ROCK,BLACKENED,SOIL,MOSS,CLAY,MUD,VINE,FERN,BUSH,LICHEN,CALCITE}

    /** One block column of a field: the plain's ground or a tower's, the notch eaten into its foot, the cave storey under
     *  it, and what is laid on all of them. Everything is resolved once, in this constructor, from the rule. */
    public static final class Column {
        public final Field field;
        public final int x,z;
        /** The ground the sampler put here: the plain's surface, or a tower's own. */
        public final int ground;
        /** The water level this column's notch, cave storey, standing water and black band are all held at. */
        public final int water;
        public final Band band;
        /** How far inside the tower's foot rock this column stands, in blocks, and how deep the notch is eaten along this
         *  bearing. Both zero off a tower; nothing is cut unless {@code inside < notch}. */
        public final double inside,notch;
        /** The top and bottom of the cave passage through this column; {@code caveTop < caveFloor} where there is none. */
        public final int caveTop,caveFloor;
        /** Whether the passage here stands wholly under the water table, which is what {@link Field#water} is. */
        public final boolean flooded;
        /** How steep the ground is here, 0 on the flat to 1 on a sheer wall: what decides whether soil can stay on it. */
        public final double steep;
        /** How much silt is bedded on the flat here: read as a field and not as a per-column roll, so the alluvium lies in
         *  beds a river could have laid rather than in salt-and-pepper speckle. */
        private final double silt;
        private final long seed;

        Column(TowerKarst owner,Field f,Place p,int bx,int bz) {
            field=f;x=bx;z=bz;band=p.band();
            water=(int)Math.floor(f.water());
            ground=(int)Math.floor(p.plain()+p.above());
            seed=Noise.mix(f.seed()^(long)bx*0x9E3779B97F4A7C15L^(long)bz*0x632BE59BD9B4E019L);
            // How steep, read from the rule and not from a heightmap, so the answer is the same in the game, in the report
            // and in a render. Two blocks each way, which is the scale a wall has to be sheer over to keep no soil.
            double here=p.above();
            double dx=Math.abs(owner.place(f,bx+2.5,bz+.5).above()-here),dz=Math.abs(owner.place(f,bx+.5,bz+2.5).above()-here);
            steep=Noise.clamp(Math.max(dx,dz)/5.5,0,1);
            silt=.72*owner.unit(f.seed()^0xC2L,bx+.5,bz+.5,31,.83)+.28*Noise.unit(seed^0xC2L);
            var t=p.tower();
            double in=0,deep=0;
            if(t!=null) {
                double ax=bx+.5-t.x(),az=bz+.5-t.z(),r=Math.hypot(ax,az);
                double ux=r<1e-6?1:ax/r,uz=r<1e-6?0:az/r;
                // THE UNDERCUT. How far inside the rock that actually STANDS at the water level this column is: where that
                // is less than the notch's depth the rock is eaten away over the band, and what is left over the hollow --
                // which stands at nearly the tower's full height at this radius, because the wall is sheer -- is an
                // overhang, the one thing the height field cannot hold and the whole reason there is a carve.
                //
                // Measured from the WALL and not from {@link #foot}. The foot's outline carries the flare, and the flare is
                // a skirt banked against the wall that {@link #rise} drowns wherever the tower is tall -- so a notch
                // measured from it was cut three or four blocks out in open air, ate one block of rock at most, and did not
                // appear in a section at all. The first foot render showed the wall meeting the plain at a right angle.
                in=owner.girthAt(t,ux,uz,0,0)-r;
                deep=in>0?owner.notchDeep(f,t,ux,uz):0;
            }
            inside=in;notch=deep;
            // THE CAVE STOREY. Its roof is held just over the water level, so a foot cave opens in the notch; under the
            // open plain it is carried down until it has rock over it, so the plain is never opened from below. The two are
            // one level with the ground over it changing, which is exactly what a foot cave and its passage are.
            double open=owner.conduit(f,bx+.5,bz+.5);
            if(open>0&&p.develop()>.25) {
                double roof=CAVE_ROOF_MIN+(CAVE_ROOF-CAVE_ROOF_MIN)*(1-Noise.clamp((ground-f.water())/11,0,1));
                int top=Math.min((int)Math.floor(f.water()+2),ground-(int)Math.ceil(roof));
                double tall=(CAVE_TALL_MIN+(CAVE_TALL_MAX-CAVE_TALL_MIN)*Noise.clamp(open/3.5,0,1))
                        *(.60+.40*Noise.unit(seed^0x91L));
                caveTop=top;caveFloor=top-(int)Math.ceil(tall);
            } else {caveTop=Integer.MIN_VALUE;caveFloor=Integer.MAX_VALUE;}
            flooded=caveTop<=water;
        }
        /** Whether this column has a passage cut through it at all. */
        public boolean hasCave() {return caveTop>=caveFloor;}
        /** Whether the undercut reaches this column at all. */
        public boolean undercut() {return notch>0&&inside<notch;}
        /** The lowest and highest block any pass on this column needs to touch. */
        public int lo() {return Math.min(hasCave()?caveFloor:ground,(int)Math.floor(water-NOTCH_DOWN))-2;}
        public int hi() {return Math.max(ground,(int)Math.ceil(water+WET_BAND))+1;}

        /** THE CARVE, run before the surface pass: the undercut at the foot and the cave storey through the rock. Water
         *  wherever the cut lies under the water table, which is the one level all of this is held at. */
        public Lay carve(int y) {
            boolean notchCut=y<=ground&&undercut()&&inside<notch*notchBand(y-field.water());
            // At a low edge of the tower the last fading block of the notch can cut directly under the column's surface.
            // A one-block surface cap directly over that cut collapses with it; thicker roofs keep their top block.
            if(!notchCut&&y==ground&&undercut()) notchCut=inside<notch*notchBand(y-1-field.water());
            if(notchCut) return y<=water?Lay.WATER:Lay.AIR;
            if(hasCave()&&y>=caveFloor&&y<=caveTop&&y<ground) return y<=water?Lay.WATER:Lay.AIR;
            return Lay.KEEP;
        }
        /** THE BUILD, run after the surface pass. {@code surface} is this column's top solid block as the pass left it.
         *  {@link Lay#KEEP} leaves the block the pass laid. */
        public Lay lay(int y,int surface) {
            // The film grows on the tower's SKIN and nowhere else. Read off the band alone it was laid through the solid
            // interior too, and a section showed a black seam running clean across the rock at one level -- a stripe no
            // solution ever cut, and a block a player would find by mining into a tower from the side.
            boolean wall=band==Band.TOWER&&ground>water+2&&inside<5.0;
            // THE BLACK BAND. A limestone tower is grey-white, and for a few blocks either side of the water it is nearly
            // black, because that is the one part of it wet often enough to grow anything on. It is what makes a notch
            // visible from across a bay, and without it a waterline on grey rock does not read at all.
            if(wall&&y>=water-3&&y<=water+WET_BAND) {
                double take=Noise.clamp(1-Math.abs(y-water-1.0)/(WET_BAND+3),0,1);
                if(Noise.unit(seed^0xB1L^(long)y*0x9E3779B97F4A7C15L)<.30+.65*take) return Lay.BLACKENED;
            }
            if(y!=surface) return Lay.KEEP;
            // A sheer face keeps no soil. The surface pass lays grass and dirt on every column's top block, and on a wall
            // the top block IS the wall, so without this every tower wore a coat of turf down its side; bare rock above
            // the bar is what makes the green summits of R382 read as summits.
            if(band==Band.TOWER&&steep>SHEER_BAR) return Noise.unit(seed^0xC1L)<.12?Lay.MOSS:Lay.ROCK;
            // The plain is alluvium: silt and clay where the water stands longest, ordinary soil where it does not.
            if(band==Band.PLAIN&&ground<=water+1) return silt<.30?Lay.MUD:silt<.44?Lay.CLAY:Lay.KEEP;
            return Lay.KEEP;
        }
        /** What stands in the air over a block of this column, or {@link Lay#KEEP}: the standing water of the plain where
         *  it dips under the water table, and what grows on a wall where anything can. */
        public Lay above(int y,int surface) {
            if(band==Band.PLAIN&&y>surface&&y<=water&&!field.drowned()) return Lay.WATER;
            if(y!=surface+1) return Lay.KEEP;
            if(band==Band.TOWER&&steep>SHEER_BAR) {
                double roll=Noise.unit(seed^0xD1L);
                return roll<.11?Lay.VINE:roll<.16?Lay.LICHEN:roll<.20?Lay.FERN:Lay.KEEP;
            }
            return Lay.KEEP;
        }
        /** What hangs from the roof of the undercut or of a passage at a block, or {@link Lay#KEEP}. */
        public Lay hanging(int y) {
            if(!hasCave()||y!=caveTop-1||flooded) return Lay.KEEP;
            return Noise.unit(seed^0xE1L)<.16?Lay.CALCITE:Lay.KEEP;
        }
    }
}
