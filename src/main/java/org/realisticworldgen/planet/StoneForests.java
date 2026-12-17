package org.realisticworldgen.planet;

import java.util.*;

/** R208. Stone forests: the Tsingy de Bemaraha in Madagascar and the Shilin in Yunnan. Dense fields of razor-sharp limestone
 *  pinnacles with narrow slots between them.
 *
 *  THE CAUSE. Rain takes up carbon dioxide from the air and far more from the soil it soaks through, and carbonic acid
 *  dissolves limestone. It does not dissolve it evenly: water runs down the JOINTS, the vertical fractures every bedded
 *  limestone carries in two sets at an angle to each other, and widens them into slots (grikes) while the rock between them
 *  is left standing and is fluted by the rain that runs off it into blades and needles. So a stone forest needs, one clause
 *  each, fields the model already has:
 *  <ul>
 *  <li>CARBONATE ROCK: the cell's stratigraphic column ({@link Lithology#sequence}) is at least {@link #CARBONATE} limestone
 *      or karst, which is the carbonate province's two columns and nothing else, and a field's centre stands on a limestone or
 *      karst bed. The pinnacles are that column's own beds, painted as the surface pass paints them, so a thin mudstone parting
 *      shows in a blade as it does in the cliff beside it (R177). The model has no dolomite unit, and marble is only a
 *      rock-strata interpretation of metamorphic diorite, so neither can site one;</li>
 *  <li>HEAVY RAIN, read from the moisture the climate model stores per cell ({@link #WET_LOW} to {@link #WET_FULL});</li>
 *  <li>WARMTH, because solution is fastest under a warm, wet soil and a frozen karst stands still: both real stone forests are
 *      subtropical to tropical ({@link #WARM_LOW} to {@link #WARM_FULL}, the climate table's warm and hot bands);</li>
 *  <li>DRY GROUND ABOVE THE WATER TABLE, so the solution runs down and out rather than standing: land at least
 *      {@link #ABOVE_SEA} blocks over the sea, off river channels, lakes and wetlands, and not a mountain face.</li>
 *  </ul>
 *  A connected run of such cells is a karst district. Each is given fields in proportion to its potential-weighted area, and
 *  one at least once it is big enough; a field falls on a cell drawn by potential and a district field, never on a lattice,
 *  and is kept only where its centre stands on carbonate ground and the rings round it are dry land.
 *
 *  THE FORM. What makes a real stone forest read as ONE is the jointing: the slots run in two directions consistent across
 *  the whole field. So each field carries a strike from a regional field (neighbouring fields share it) and a second set at
 *  58-90 degrees to it. The joints give the ORIENTATION and nothing else: each joint's position is jittered off any spacing,
 *  wanders on its own along its length, opens and closes along it (a closed joint leaves a notch in the crest, not a slot),
 *  and has its own width. Between the open joints the rock is a blade or a pillar: a vertical wall up part of its height,
 *  then drawn in to a crest serrated into needles. Heights vary by block, by a maturity field across the field and by an
 *  envelope that brings the pinnacles down to a karren pavement at the field's lobed, ragged edge. A few blocks are dissolved
 *  away altogether into clearings. Slot floors sink a little below the ground and collect soil; ferns, moss and vines grow
 *  in them. Many pinnacles wear a grey weathered crust over their upper part.
 *
 *  Not terrain in the sampler's sense. Nothing here moves a column the sampler returns: the generator builds the pinnacles
 *  after the surface pass ({@link Column}), the biome source names the field ({@link #claims}), and the report and census
 *  read the same answers. Built lazily ({@link PlanetModel#stoneForests}) from finished columns. */
public final class StoneForests {
    /** Share of a cell's stratigraphic column that must be limestone or karst. */
    public static final double CARBONATE=.6;
    /** Stored moisture at which dissolution starts and is fully developed. Measured on seed 847: carbonate land has moisture
     *  p50 .51 to .59 and p90 .73 to .78 across the presets, so a stone forest takes the wetter half of carbonate country. */
    public static final double WET_LOW=.5,WET_FULL=.7;
    /** Stored temperature at which it starts and is fully developed: the warm band opens at .13 in the climate table. */
    public static final double WARM_LOW=.05,WARM_FULL=.22;
    /** Least height of a coarse cell over the sea, in metres. */
    public static final double ABOVE_SEA=6;
    /** Cell relief at which a district is fully plateau and where it is a mountain face with no field. */
    static final double RELIEF_FULL=60,RELIEF_GONE=130;
    /** Fields per square kilometre of potential-weighted district, and the least such area that holds one. */
    static final double DENSITY=1.6,MIN_DISTRICT=.008;
    /** Field radius bounds in blocks, before the lobed outline. The Shilin's main forest is a few hundred metres across. */
    public static final double RADIUS_MIN=40,RADIUS_MAX=150;
    /** How far past its radius a field's lobes and ragged edge can carry it, as a factor. */
    public static final double REACH=1.45;
    /** The tallest a pinnacle stands over the ground, and the most a slot floor sinks under it. */
    public static final int MAX_HEIGHT=34,SINK_MAX=3;
    /** The widest, in blocks, the ramp from the pavement at a field's edge to its full development may be. */
    static final double RAMP=48;
    /** Least ground between two fields' outlines, in blocks. */
    static final double GAP=32;
    private static final long SALT=0x57F0_4E57L;
    private static final int BIN=64;

    /** One stone forest. {@code x, z} is its centre in blocks; {@code strikeX, strikeZ} the direction joint set A runs,
     *  {@code crossX, crossZ} set B's; {@code spacingA, spacingB} the mean distance between joints of each set; {@code height}
     *  the tallest its pinnacles stand where they are fully developed; {@code wet} how wet it is, 0..1, for the vegetation. */
    public record Field(int id,int district,int face,double x,double z,double radius,double strikeX,double strikeZ,double crossX,double crossZ,
                        double angle,double spacingA,double spacingB,double height,double wet,long seed) {}

    private final PlanetModel model;
    private final List<Field> fields;
    private final Map<Long,int[]> bins;
    private final int districts;
    private final String census;

    public static StoneForests of(PlanetModel model) {return model.stoneForests();}

    StoneForests(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;
        double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        float[] potential=new float[grid.count];
        for(int i=0;i<grid.count;i++) potential[i]=(float)potential(model,i);
        // Districts: connected runs of potential.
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
            int[] cells=Arrays.copyOf(queue,tail);Arrays.sort(cells);members.add(cells);
        }
        record Candidate(int district,double radius,long seed) {}
        var candidates=new ArrayList<Candidate>();int karst=0;
        var weights=new ArrayList<double[]>();
        for(int d=0;d<members.size();d++) {
            int[] cells=members.get(d);
            double area=0,total=0;double[] weight=new double[cells.length];
            for(int k=0;k<cells.length;k++) {
                int c=cells[k];area+=potential[c]*cellArea;
                double field=RegionalTerrain.field(model.seed^SALT^0xD157L,config,grid.face(c),grid.u(c),grid.v(c),1500);
                weight[k]=potential[c]*potential[c]*(.5+.5*(field+1));
                total+=weight[k];weight[k]=total;
            }
            weights.add(weight);
            long districtSeed=Noise.mix(model.seed^SALT^cells[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int count=(int)Math.floor(expected)+(Noise.unit(districtSeed^1)<expected-Math.floor(expected)?1:0);
            if(count==0&&area>=MIN_DISTRICT) count=1;
            count=Math.min(count,cells.length);
            if(count>0) karst++;
            for(int n=0;n<count;n++) {
                long fieldSeed=Noise.mix(districtSeed^(n+1)*0xC2B2AE3D27D4EB4FL);
                // Most fields modest, a few large: the size of the ground dissolution has had time to strip.
                double radius=RADIUS_MIN+(RADIUS_MAX-RADIUS_MIN)*Math.pow(Noise.unit(fieldSeed^5),1.7);
                candidates.add(new Candidate(d,radius,fieldSeed));
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::radius).reversed().thenComparingLong(Candidate::seed));
        var placed=new ArrayList<Field>();int[] rejected=new int[6];// 0 edge, 1 wet or low, 2 not carbonate, 3 rings, 4 crowded, 5 a tower karst plain
        for(var c:candidates) {
            double radius=c.radius();Field field=null;int reason=-1;
            int[] cells=members.get(c.district());double[] weight=weights.get(c.district());
            int cell=-1;double[] centre=null;
            // Up to six tries: a centre on wet, low or non-carbonate ground or at an edge is drawn again from the district; one
            // whose rings leave dry land keeps its centre and shrinks.
            for(int attempt=0;attempt<6&&field==null;attempt++) {
                if(centre==null||reason!=3) {
                    long draw=Noise.mix(c.seed()^(long)attempt*0x632BE59BD9B4E019L);
                    double pick=Noise.unit(draw^2)*weight[weight.length-1];
                    int k=0;while(k<cells.length-1&&weight[k]<pick) k++;
                    cell=cells[k];
                    centre=grid.block(grid.face(cell),grid.x(cell)+Noise.unit(draw^3)-.5,grid.z(cell)+Noise.unit(draw^4)-.5);
                    radius=c.radius()*(.55+.45*potential[cell]);
                } else radius*=.72;
                if(radius<RADIUS_MIN*.7) break;
                var tried=validate(c.district(),cell,centre[0],centre[1],radius,c.seed(),placed);
                if(tried instanceof Field f) field=f;else reason=(Integer)tried;
            }
            if(field==null) {if(reason>=0) rejected[reason]++;continue;}
            placed.add(field);
        }
        fields=List.copyOf(placed);districts=karst;
        var building=new HashMap<Long,List<Integer>>();
        for(var f:fields) {
            int span=(int)Math.ceil(f.radius()*REACH)+2;
            for(int bz=Math.floorDiv((int)Math.floor(f.z()-span),BIN);bz<=Math.floorDiv((int)Math.floor(f.z()+span),BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x()-span),BIN);bx<=Math.floorDiv((int)Math.floor(f.x()+span),BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d stone forests in %d karst districts (%d districts, %d candidates); candidates rejected: %d at a face edge, "
                        +"%d wet, low or on a channel at the centre, %d not on carbonate ground, %d whose rings are not dry land, %d crowding a field, "
                        +"%d inside a tower karst plain",
                fields.size(),fields.stream().mapToInt(Field::district).distinct().count(),karst,candidates.size(),
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],rejected[5]);
    }

    /** How strongly a coarse cell is stone forest country, 0..1: carbonate rock, heavy rain, warmth, dry upland, plateau. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+ABOVE_SEA) return 0;
        var sequence=model.lithology.sequence(cell);int carbonate=0;
        for(var unit:sequence) if(carbonate(unit)) carbonate++;
        if(carbonate<CARBONATE*sequence.length) return 0;
        // R382. THE ONE PHYSICAL STATEMENT, read from this side. A stone forest needs solution to run DOWN the joints, and
        // that needs dry rock above the water table -- which the comment on this rule has always said and which the tests
        // above only approximate with a channel distance and six metres of freeboard. Where thick carbonate has been worn
        // down TO base level the water is at the surface, solution works sideways at that level instead, and what is left
        // standing is the towers on a plain of R382 and not blades on a pavement. So this gives that country up outright,
        // and the two rules are disjoint by the same sentence rather than by luck.
        if(TowerKarst.plainCountry(model,cell)) return 0;
        double wet=Noise.smooth(Noise.clamp((model.moisture(cell)-WET_LOW)/(WET_FULL-WET_LOW),0,1));
        double warm=Noise.smooth(Noise.clamp((model.temperature(cell)-WARM_LOW)/(WARM_FULL-WARM_LOW),0,1));
        double plateau=1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FULL)/(RELIEF_GONE-RELIEF_FULL),0,1));
        return wet*warm*plateau;
    }
    public static boolean carbonate(Lithology.Unit unit) {return unit==Lithology.Unit.LIMESTONE||unit==Lithology.Unit.KARST||unit==Lithology.Unit.DOLOMITE;}

    /** A field where the ground round the candidate allows one, or the reason (an Integer) it does not. */
    private Object validate(int districtId,int cell,double x,double z,double radius,long seed,List<Field> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var centre=grid.facePoint(x,z);int face=centre.face();
        double gx=(centre.u()+1)*grid.n*.5-.5,gz=(centre.v()+1)*grid.n*.5-.5,margin=(radius*REACH+8)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        var s=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(Double.isFinite(s.water())||s.height()<=sea+ABOVE_SEA||s.channelDistance()<3||s.wetland()>=Wetlands.BIOME_BAR) return 1;
        if(!carbonate(model.lithology.profile(x,z).at(Math.floor(s.height())))) return 2;
        // R382. The same sentence as the clause in potential(), read at the BLOCK rather than at the coarse cell: a tower
        // karst field's plain reaches over cells at its margin that are not themselves worn to base level, and a stone
        // forest drawn on one of them would stand in the middle of somebody else's corrosion plain. The plain has that
        // ground.
        if(model.towerKarst.covers(x,z)) return 5;
        for(double share:new double[]{.5,1}) {
            int points=share<1?12:20,dry=0;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,px=x+radius*share*Math.cos(angle),pz=z+radius*share*Math.sin(angle);
                if(grid.facePoint(px,pz).face()!=face) return 0;
                var r=model.column((int)Math.floor(px),(int)Math.floor(pz));
                if(!Double.isFinite(r.water())&&r.height()>sea+2&&r.channelDistance()>1.5&&r.wetland()<Wetlands.BIOME_BAR) dry++;
            }
            if(dry<points*.8) return 3;
        }
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*REACH+GAP) return 4;
        var p=model.grid.facePoint(x,z);
        // The strike from a regional field read as a doubled angle, so neighbouring fields share their jointing and the planet's
        // strikes cover every direction rather than bunching where a single noise sits near nought.
        double a=RegionalTerrain.field(model.seed^SALT^0x57A1L,model.config,p.face(),p.u(),p.v(),2600);
        double b=RegionalTerrain.field(model.seed^SALT^0x57B2L,model.config,p.face(),p.u(),p.v(),2600);
        double strike=.5*Math.atan2(b,a)+.08*gauss(seed^7);
        double cross=Math.toRadians(58+32*Noise.unit(seed^8))*(Noise.unit(seed^9)<.5?1:-1);
        double spacingA=4.5+3.5*Noise.unit(seed^10),spacingB=spacingA*(1.8+1.4*Noise.unit(seed^11));
        double potential=potential(model,cell);
        double height=(21+13*Math.pow(Noise.unit(seed^12),.8))*(.85+.15*potential);
        double wet=Noise.clamp((s.moisture()-WET_LOW)/(1-WET_LOW),0,1);
        return new Field(placed.size(),districtId,face,x,z,radius,Math.cos(strike),Math.sin(strike),Math.cos(strike+cross),Math.sin(strike+cross),
                strike,spacingA,spacingB,height,wet,seed);
    }
    private static double gauss(long seed) {
        double u1=1-Noise.unit(seed^0xA1L),u2=Noise.unit(seed^0xA2L);
        return Math.sqrt(-2*Math.log(u1))*Math.cos(2*Math.PI*u2);
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Field> fields() {return fields;}
    public int districts() {return districts;}
    public String census() {return census;}

    /** Whether any field can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {
        if(fields.isEmpty()) return false;
        for(int bz=Math.floorDiv(minZ-1,BIN);bz<=Math.floorDiv(minZ+16,BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,BIN);bx<=Math.floorDiv(minX+16,BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** How far out in its field a column stands, as a share of the lobed, ragged outline along that bearing: under 1 inside. */
    public static double t(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.2*Noise.value(f.seed()^0x21L,1.3*cx+7,0,1.3*cz+7)+.13*Noise.value(f.seed()^0x22L,2.6*cz+19,0,2.6*cx+23)
                +.07*Noise.value(f.seed()^0x23L,5.3*cx+3,0,5.3*cz+3);
        double ragged=.08*Noise.value(f.seed()^0x24L,blockX/13,0,blockZ/13)+.04*Noise.value(f.seed()^0x25L,blockX/4.5,0,blockZ/4.5);
        return r/(f.radius()*lobes)+ragged;
    }
    /** The field a column stands furthest inside, or null. */
    public Field field(int blockX,int blockZ) {
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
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

    /** The biome claim at a block (a quart's centre): a column of a field, from a little under its ground to the air over the
     *  tallest pinnacle a field can hold. */
    public boolean claims(int blockX,int y,int blockZ) {
        if(fields.isEmpty()) return false;
        var c=column(blockX,blockZ);
        return c!=null&&y>=c.ground-8&&y<=c.ground+MAX_HEIGHT+12;
    }

    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[8192];
    private static final Column NONE=new Column();
    /** The stone forest at one block column, or null off every field. Racy direct-mapped memo: the biome source asks a column
     *  once per vertical quart, the vines ask a slot's four neighbours, and the answer is a pure function of position. */
    public Column column(int blockX,int blockZ) {
        if(fields.isEmpty()) return null;
        long k=key(blockX,blockZ);int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE?null:held.column();
        Column c=compute(blockX,blockZ);
        recent[slot]=new Held(k,c==null?NONE:c);
        return c;
    }

    /** The nearest joints of one set to a point: how far the point is inside the rock from the nearest open slot's edge
     *  (negative in the slot), how far across its block it is (0 at a wall, 1 on the block's middle line), the index of the
     *  open joint below it, and how close it is to a closed joint (1 on one, 0 a block or more away). */
    private record Joints(double edge,double across,int block,double notch) {}
    /** One joint set's character: how open its joints are (the bar a joint's openness must pass), over what length a joint
     *  opens and closes, how wide an open one is, and how often one has been dissolved out into a canyon. */
    record JointSet(double bar,double openLength,double halfMin,double halfRange,double canyon) {}
    /** The main set: most joints open along most of their length, narrow, a few widened into canyons. */
    static final JointSet MAIN=new JointSet(-.45,47,.55,.45,.045);
    /** The cross set: open along short stretches only, so it cuts the main set's blades into lengths rather than squares. */
    static final JointSet CROSS=new JointSet(-.22,23,.55,.3,.01);
    private static Joints joints(long seed,double u,double v,double spacing,JointSet set) {
        int i0=(int)Math.floor(u/spacing);
        double edge=Double.POSITIVE_INFINITY,lo=Double.NEGATIVE_INFINITY,hi=Double.POSITIVE_INFINITY,notch=0;int block=i0-4;
        for(int i=i0-3;i<=i0+3;i++) {
            long h=Noise.mix(seed^(long)i*0x9E3779B97F4A7C15L);
            // Off any spacing: jittered by up to a third of it, wandering on its own along its length, and stepping sideways
            // between segments the way joints run en echelon, so neighbouring slots converge, part and jog.
            double segment=v/(18+14*Noise.unit(h^0x66L))+Noise.unit(h^0x67L)*64;
            int k=(int)Math.floor(segment);
            double step=Noise.smooth(Noise.clamp((segment-k-.8)/.2,0,1));
            double echelon=Noise.lerp(Noise.unit(Noise.mix(h^(long)k*0xC2B2AE3D27D4EB4FL))-.5,Noise.unit(Noise.mix(h^(long)(k+1)*0xC2B2AE3D27D4EB4FL))-.5,step);
            double p=spacing*(i+.5+.66*(Noise.unit(h)-.5)+.4*echelon)+.26*spacing*Noise.value(h^0x11L,v/27,0,7.5);
            // Open along some stretches and closed along others, each joint more or less open than its neighbours.
            boolean open=.9*Noise.value(h^0x22L,v/set.openLength(),0,3.3)+.9*(Noise.unit(h^0x33L)-.5)>set.bar();
            double d=u-p;
            if(!open) {notch=Math.max(notch,1-Math.abs(d)/1.3);continue;}
            double half=set.halfMin()+set.halfRange()*Noise.unit(h^0x44L)+.25*Math.max(0,Noise.value(h^0x55L,v/8.5,0,1.7));
            if(Noise.unit(h^0x77L)<set.canyon()) half+=1+2.5*Noise.unit(h^0x78L);
            edge=Math.min(edge,Math.abs(d)-half);
            if(p+half<=u&&p+half>lo) {lo=p+half;block=i;}
            if(p-half>=u&&p-half<hi) hi=p-half;
        }
        if(lo==Double.NEGATIVE_INFINITY) lo=spacing*(i0-3.5);
        if(hi==Double.POSITIVE_INFINITY) hi=spacing*(i0+4.5);
        double gap=Math.max(1,hi-lo),at=(u-lo)/gap;
        double across=Noise.clamp(1-Math.abs(2*at-1),0,1);
        return new Joints(edge,across,block,Math.max(0,notch));
    }

    private Column compute(int blockX,int blockZ) {
        var f=field(blockX,blockZ);
        if(f==null) return null;
        var s=model.column(blockX,blockZ);int sea=model.config.seaLevel();
        if(Double.isFinite(s.water())||s.height()<=sea+2||s.channelDistance()<2||s.wetland()>=Wetlands.BIOME_BAR) return null;
        return new Column(this,f,s,blockX,blockZ);
    }

    /** What the build puts at a block of a field's column. */
    public enum Block {KEEP,AIR,ROCK,GREY,SOIL,MOSS,COARSE,ROOT}
    /** What grows on a slot floor. */
    public enum Plant {NONE,FERN,LARGE_FERN,GRASS,MOSS_CARPET,BUSH}

    /** How a field treats one block column, resolved once for every height. {@code ground} is the model's ground block;
     *  a pinnacle column is rock from its ground to {@code top}; a slot column is open from {@code floor} up, its floor block
     *  soil, and a pavement column (low envelope, or a mudstone bed at the ground) is left as the surface pass laid it. */
    public static final class Column {
        public final Field field;
        public final int x,z,ground,top,floor;
        /** Rock at or above this height on a pinnacle may wear the grey weathered crust. */
        public final int weathered;
        public final boolean pinnacle,slot;
        /** The development of the field at this column, 0 at its edge to 1 in its core. */
        public final double envelope;
        public final Block floorBlock;
        public final Plant plant;
        private final StoneForests owner;
        private volatile byte[] vines;
        private Column() {field=null;x=z=ground=top=floor=weathered=0;pinnacle=slot=false;envelope=0;floorBlock=Block.KEEP;plant=Plant.NONE;owner=null;}
        Column(StoneForests owner,Field f,PlanetModel.Sample s,int bx,int bz) {
            this.owner=owner;field=f;x=bx;z=bz;
            long seed=f.seed();
            ground=(int)Math.floor(s.height());
            double t=t(f,bx+.5,bz+.5);
            double channel=Noise.smooth(Noise.clamp((s.channelDistance()-2.5)/6,0,1));
            // Developed over the outer part of the radius, 20 to RAMP blocks of it: a field rises out of the pavement round it
            // rather than standing as a wall, and a small field still has a dense core (at seven tenths of the radius a SMALL field
            // was seven tenths pavement).
            envelope=Noise.smooth(Noise.clamp((1-t)*f.radius()/Math.max(20,Math.min(.45*f.radius(),RAMP)),0,1))*channel;
            double px=bx+.5-f.x(),pz=bz+.5-f.z();
            // Each set's joints wander as a whole over tens of blocks and kink over a few, so a slot is never a ruled line.
            double warpA=4.5*Noise.value(seed^0x31L,bx/67.0,0,bz/67.0)+1.1*Noise.value(seed^0x32L,bx/13.0,0,bz/13.0);
            double warpB=4.5*Noise.value(seed^0x41L,bx/71.0,0,bz/71.0)+1.1*Noise.value(seed^0x42L,bx/14.0,0,bz/14.0);
            var a=joints(seed^0xA5L,-px*f.strikeZ()+pz*f.strikeX()+warpA,px*f.strikeX()+pz*f.strikeZ(),f.spacingA(),MAIN);
            var b=joints(seed^0xB6L,-px*f.crossZ()+pz*f.crossX()+warpB,px*f.crossX()+pz*f.crossZ(),f.spacingB(),CROSS);
            long blockHash=Noise.mix(seed^(long)a.block()*0x9E3779B97F4A7C15L^(long)b.block()*0x632BE59BD9B4E019L);
            // Rain fluting: the wall stands in and out by half a block along its length.
            double edge=Math.min(a.edge(),b.edge())+.45*Noise.value(seed^0x51L,bx/1.9,0,bz/1.9);
            double across=Math.min(a.across(),b.across());
            double maturity=Noise.clamp(.5+.6*Noise.value(seed^0x61L,bx/53.0,0,bz/53.0),0,1);
            boolean clearing=Noise.unit(blockHash^0xC1L)<.04*envelope;
            // The height the rock here would stand to, were it not in a slot: the field's height brought down toward its edge,
            // by the maturity field and per blade; a vertical wall up part of it, then drawn in to the blade's middle line and
            // broken into needles; notched where a closed joint crosses the crest.
            double height=f.height()*Math.pow(envelope,.8)*(.6+.4*maturity)*(.62+.38*Noise.unit(blockHash^0xD1L));
            // A knife-edged blade in section: steep sides from a short vertical foot straight up to a crest one block wide.
            double wall=.35+.27*Noise.unit(blockHash^0xD2L);
            double profile=wall+(1-wall)*Math.min(1,across/.75);
            double needles=.5+.5*(.62*Noise.value(seed^0x71L,bx/2.6,0,bz/2.6)+.38*Noise.value(seed^0x72L,bx/1.25,0,bz/1.25));
            double notch=Math.max(a.notch(),b.notch());
            // Needles stand up off the crest, not off the foot of the wall.
            double rise=height*profile*(.82+.18*needles)+4*Noise.clamp((needles-.55)/.45,0,1)*across*Math.min(1,height/10)-.35*height*notch*notch;
            int h=edge>=0&&!clearing?(int)Math.floor(Math.min(rise,MAX_HEIGHT)):0;
            // Toward the edge the rock breaks up into scattered stubs of karren rather than low blades with flat tops: a short
            // stub stands only where the needle field rises.
            if(rise<6&&needles<.75-.08*rise) h=0;
            pinnacle=h>=1;
            top=ground+Math.max(0,h);
            // A slot is a gap between rock that stands: where the ground round it would hold no pinnacle, it is pavement.
            slot=!pinnacle&&(edge<0||clearing)&&rise>=2.5;
            int sink=slot?(int)Math.floor(envelope*(SINK_MAX+.99)*(.35+.65*(.5+.5*Noise.value(seed^0x81L,bx/11.0,0,bz/11.0)))):0;
            floor=ground-Math.min(SINK_MAX,sink);
            weathered=Noise.unit(blockHash^0xE1L)<.7?ground+(int)Math.floor(Math.max(0,h)*(.05+.3*Noise.unit(blockHash^0xE2L))):top-1;
            if(!slot) {floorBlock=Block.KEEP;plant=Plant.NONE;return;}
            // Soil collects in the slots; the wettest and deepest grow moss over it.
            double moist=f.wet()*(.6+.4*envelope);
            // Patches read through turned coordinates and a second, finer octave: one lattice-aligned noise at a few blocks
            // thresholded into a floor material drew square patches (R168).
            double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
            double patch=.75*Noise.value(seed^0x91L,rx/6.1,0,rz/4.4)+.35*Noise.value(seed^0x92L,rz/2.3,0,rx/2.3),roll=SubBiomes.roll(seed,bx,bz,0x9AL);
            floorBlock=patch>.55-.5*moist?Block.MOSS:patch<-.6?Block.COARSE:Block.SOIL;
            plant=roll<.26+.2*moist?Plant.FERN:roll<.34+.22*moist?Plant.LARGE_FERN:roll<.42+.22*moist?(floorBlock==Block.MOSS?Plant.MOSS_CARPET:Plant.GRASS)
                    :roll<.45+.23*moist?Plant.BUSH:Plant.NONE;
        }
        /** The block the build lays at y. {@code surface} is the column's top solid block as the surface pass left it. */
        public Block at(int y,int surface) {
            if(pinnacle) {
                if(y>top) return Block.KEEP;
                if(y>surface) return rock(y);
                // Rooted: the soil the surface pass laid under a pinnacle is rock, down to four blocks.
                return y>surface-4?Block.ROOT:Block.KEEP;
            }
            if(slot) {
                // The floor never stands over the ground the fill left: where that lies under the rule's floor, it is the floor.
                int at=Math.min(floor,surface);
                if(y>at&&y<=surface) return Block.AIR;
                if(y==at) return floorBlock;
                return Block.KEEP;
            }
            return Block.KEEP;
        }
        private Block rock(int y) {
            // The crest is always weathered: it has stood longest in the rain.
            if(y>=top-1) return Block.GREY;
            if(y<weathered) return Block.ROCK;
            double crust=Noise.value(field.seed()^0xF1L,x/3.1,y/4.3,z/3.1);
            return crust>-.6+.6*Math.max(0,(weathered+3-y)/4.0)?Block.GREY:Block.ROCK;
        }
        /** The faces vines hang from at y in a slot, as a mask: 1 north, 2 east, 4 south, 8 west (the side of this block the
         *  wall is on). Strands hang from near the top of a neighbouring pinnacle's wall, several blocks down, never to the
         *  floor a plant stands on. */
        public int vines(int y) {
            if(!slot||y<=floor+1) return 0;
            byte[] v=vines;
            if(v==null) vines=v=buildVines();
            int i=y-floor-2;
            return i<0||i>=v.length?0:v[i];
        }
        private static final int[][] SIDES={{0,-1,1},{1,0,2},{0,1,4},{-1,0,8}};
        private byte[] buildVines() {
            int highest=floor+1;int[] tops=new int[4];
            for(int k=0;k<4;k++) {
                var n=owner.column(x+SIDES[k][0],z+SIDES[k][1]);
                tops[k]=n!=null&&n.pinnacle?n.top:Integer.MIN_VALUE;
                highest=Math.max(highest,tops[k]);
            }
            byte[] v=new byte[Math.max(0,highest-floor-1)];
            double p=.12+.5*field.wet();
            for(int k=0;k<4;k++) {
                if(tops[k]<floor+4) continue;
                double roll=SubBiomes.roll(field.seed(),x*7+k,z,0xF17EL);
                if(roll>=p) continue;
                int start=tops[k]-(int)Math.floor(3*SubBiomes.roll(field.seed(),x,z*7+k,0xF27EL));
                int length=3+(int)Math.floor(11*SubBiomes.roll(field.seed(),x*3+k,z*5,0xF37EL));
                for(int y=Math.max(floor+2,start-length);y<=start;y++) v[y-floor-2]|=(byte)SIDES[k][2];
            }
            return v;
        }
    }
}
