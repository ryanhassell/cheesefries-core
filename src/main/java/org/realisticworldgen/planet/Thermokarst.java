package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R394. Thermokarst: permafrost thawing out. Ground slumping into hollows, trees leaning at every angle in a drunken
 *  forest, ponds with collapsing banks, and exposed ice faces bleeding mud.
 *
 *  THE SAME COUNTRY AS R223, READ AT THE OTHER END OF ITS OWN LINE. {@link PatternedGround} lays its polygons where the
 *  ground is frozen through: full at {@link PatternedGround#FROZEN_FULL} and gone by
 *  {@link PatternedGround#FROZEN_GONE}. This rule begins at exactly that number and runs warmer, so the two share one
 *  boundary, no column can satisfy both, and a player who walks south off the patterned ground walks onto the ground it
 *  is turning into. Every other clause is R223's, read from R223 rather than written out again:
 *  <ul>
 *  <li>THAWING, not thawed. {@link Ecoregions#thermal} between {@link PatternedGround#FROZEN_GONE} and
 *      {@link #THAW_GONE} -- the discontinuous permafrost belt, which is a real band of the real world and is where
 *      thermokarst actually is. Strongest a little warmer than the line, because that is where there is still ground
 *      ice to lose AND enough summer to lose it; nothing at the cold end (R223 has it) and nothing at the warm end
 *      (the ice is already gone, and R391's potholes are what that ground looks like ten thousand years on).</li>
 *  <li>ICE IN THE GROUND, on {@link Ecoregions#aridity} at R223's own thresholds ({@link PatternedGround#WET_GONE} to
 *      {@link PatternedGround#WET_FULL}). Thermokarst is EXCESS ground ice melting; a polar desert never had any, so
 *      it sorts nothing and it slumps nothing.</li>
 *  <li>LOW, FLAT LAND, again at R223's own thresholds. A hillside sheds its thaw water and carries its debris away;
 *      an ice-rich lowland collapses in place.</li>
 *  <li>AND WOOD, which is the one clause R223 does not have and is what makes the drunken forest possible: aridity at
 *      or over {@link Ecoregions#positionEdge}(1), the scrub/savanna cut, so there is a taiga here to be drunk. The
 *      forest thins with that same number, so the wettest fields are closed spruce and the driest are scattered.</li>
 *  </ul>
 *
 *  THE FORM. A connected run of such cells is a thawing lowland; each holds fields, and a field is laid out on its
 *  first touch. Inside a field:
 *  <ul>
 *  <li>THE GROUND SETTLES. A continuous subsidence field, tens of blocks across, sags the whole surface by up to
 *      {@link #SETTLE} blocks -- unevenly, because ground ice is not evenly distributed. That single field does two
 *      jobs: it is the slumping ground a player walks over, and its GRADIENT is what the trees lean down.</li>
 *  <li>ALASES. Where the settlement is deepest a basin has collapsed outright: a thaw lake with a flat mud floor,
 *      water in it, and a BANK that is a scarp rather than a shore. One sector of each bank is the HEADWALL, the
 *      retrogressive face that is still going: a vertical cut of R223's own frozen peat over a bare face of
 *      {@code dirty_ice}, with a tongue of mud running from its foot out across the floor. That is R394's "exposed ice
 *      faces bleeding mud", and it is drawn as the one sector of one bank rather than round the whole pond, because a
 *      slump that faced every way at once would be a ring and R168 would have it.</li>
 *  <li>THE DRUNKEN FOREST. Trees scattered on a warped lattice, each one TILTED: {@link Tree#tilt} radians off vertical
 *      and {@link Tree#bearing} the way it leans. The lean is the settlement's own gradient at the tree's foot, turned
 *      by a draw of its own, so a stand leans generally toward the hollow it is sliding into and no two trees in it
 *      lean the same way or the same far. Trees standing in or at the edge of water are DEAD -- bare tilted poles,
 *      which is what a drowned spruce stand is and is the picture everybody has of thermokarst.</li>
 *  </ul>
 *
 *  R225: NO NEW BLOCK, and that is the point rather than an economy. The material of a thaw scarp is the frozen peat
 *  R223 already made for the ground the polygons are cut in, and the ice in it is R270's {@code dirty_ice}, the debris-
 *  laden ice of a glacier's own foot; the slurry that runs out of it is mud. A new block here would be claiming that
 *  this is a different substance from the one next door, and it is not -- it is the same substance coming apart.
 *
 *  Not terrain in the sampler's sense: the generator settles the ground, cuts the alases and stands the trees after the
 *  surface pass, the biome source names it ({@link #claims}), and the report and census read the same answers. */
public final class Thermokarst {
    /** The thermal coordinate at which R223's frozen ground gives out and this begins. ONE constant for the two rules,
     *  so they are adjacent and disjoint by construction and neither can be moved without the other. */
    public static final double FROZEN_GONE=PatternedGround.FROZEN_GONE;
    /** How far past that line the thaw is at its most active, and where it stops: past {@link #THAW_GONE} the ground
     *  ice is gone and nothing is left to collapse. */
    public static final double THAW_PEAK=FROZEN_GONE+.055,THAW_GONE=FROZEN_GONE+.175;
    /** R223's own ground-ice thresholds, read from R223. */
    public static final double WET_GONE=PatternedGround.WET_GONE,WET_FULL=PatternedGround.WET_FULL;
    /** R223's own lowland thresholds, read from R223. */
    public static final double RELIEF_FLAT=PatternedGround.RELIEF_FLAT,RELIEF_GONE=PatternedGround.RELIEF_GONE;
    public static final double ABOVE_SEA=PatternedGround.ABOVE_SEA,LOWLAND=PatternedGround.LOWLAND;
    /** The aridity at or over which there is wood to be drunken. */
    public static double woodBar() {return Ecoregions.positionEdge(1);}

    /** Fields per square kilometre of potential-weighted thawing lowland, and the least such area that holds one. */
    static final double DENSITY=3.0,MIN_DISTRICT=.02;
    /** Field radius bounds in blocks, and the reach of the lobed outline as a factor. */
    public static final double RADIUS_MIN=90,RADIUS_MAX=250,REACH=1.35;
    /** Least ground between two fields' outlines, in blocks. */
    static final double GAP=60;
    /** Spacing of the ground lattice a field is laid out on, and of the bins alases, trees and fields are looked up in. */
    static final int LATTICE=12,BIN=32,FIELD_BIN=64;
    /** How far the ground settles where the thaw has taken all of its ice, in blocks, and the wavelengths the
     *  settlement runs at: a long swell with a shorter one on it, so the surface sags in bays rather than in dimples. */
    public static final double SETTLE=4.2,SETTLE_LONG=62,SETTLE_SHORT=21,SETTLE_FINE=7.5;
    /** Spacing of the alas lattice, in blocks, how far off it a basin is thrown, and the share of nodes that hold one. */
    public static final double ALAS_SPACING=46,ALAS_JITTER=.45,ALAS_KEEP=.62;
    /** How far the settled rim of a basin may rise and fall round its circuit, in blocks: a thaw lake is a collapse in
     *  LEVEL ice-rich ground, and the first renders drew one cut into a hillside with its water standing over the
     *  downhill bank. */
    public static final int ALAS_LEVEL=7;
    /** Alas radius bounds in blocks and the power the draw is raised to. */
    public static final double ALAS_MIN=9,ALAS_MAX=46,ALAS_POWER=1.9;
    /** The deepest and shallowest an alas floor lies below the settled ground round it, in blocks. */
    public static final int ALAS_DEEP=7,ALAS_SHALLOW=2;
    /** How tall the collapsing bank stands and how far round the basin the headwall runs, in radians. */
    public static final int BANK_MIN=1,BANK_MAX=4;
    public static final double HEADWALL_MIN=.7,HEADWALL_MAX=2.3;
    /** How much of a basin's plan the BANK takes, as a share of the outline: the band over which the ground falls from
     *  the plain to the floor. It is narrow because a thaw bank is a collapse and not a beach. */
    public static final double LIP=.17;
    /** How far out from the headwall's foot the mud tongue reaches, as a share of the basin's radius. */
    public static final double BLEED=.62;
    /** Spacing of the tree lattice, in blocks, and how far off it a tree is thrown. */
    public static final double TREE_SPACING=5.2,TREE_JITTER=.46;
    /** Trunk height bounds, in blocks. A taiga spruce at the permafrost edge is a thin thing: these are small trees. */
    public static final int TRUNK_MIN=5,TRUNK_MAX=13;
    /** The least and greatest lean off vertical, in radians: four degrees to a hair under forty. The low end matters as
     *  much as the high one -- a forest where every tree is at forty degrees is a blown-down forest, and R394 asks for
     *  trees leaning at EVERY angle. */
    public static final double TILT_MIN=.07,TILT_MAX=.68;
    /** How far under a field's ground the biome claim reaches, and how far over it. */
    public static final int CLAIM_DEPTH=8,CLAIM_AIR=24;
    private static final long SALT=0x7A0E_4A57L;

    /** One thermokarst field. {@code ice} is how much ground ice it had to lose, which sets how far it settles and how
     *  big its alases are; {@code wood} how closed the forest is; {@code bearing} the turn of its lattices. */
    public record Field(int id,int district,int face,double x,double z,double radius,double ice,double wood,
                        double bearing,long seed) {}

    /** One alas: a thaw basin. {@code datum} the settled ground at its rim, {@code depth} how far its floor lies below
     *  that, {@code water} the top water block or {@link Integer#MIN_VALUE}, {@code bank} how tall the collapsing bank
     *  is, {@code headwall} the bearing of the retreating face and {@code arc} how far round it runs. */
    public record Alas(int id,int field,int face,double x,double z,double radius,double oblate,double bearing,
                       int datum,int depth,int water,int bank,double headwall,double arc,long seed,
                       int minX,int minZ,int maxX,int maxZ) {
        public int floor() {return datum-depth;}
        public boolean ponded() {return water!=Integer.MIN_VALUE&&water>floor();}
    }

    /** What a tree is. SPRUCE is the closed stand's tree; LARCH the open one's -- taller for its girth, sparser in the
     *  crown and far more often dead on its feet, which is how a larch at the permafrost edge stands. Both are drawn in
     *  spruce wood, because a conifer in this game is a spruce and a second log block would be a colour and not a
     *  material (R225). */
    public enum Kind {SPRUCE,LARCH}
    /** One tree of the drunken forest: where its foot is, how tall, how far off vertical and which way it leans.
     *  {@code dead} is a drowned one -- a bare pole with no crown. */
    public record Tree(int id,int field,int face,int x,int z,int base,int height,double tilt,double bearing,
                       Kind kind,boolean dead,double crown,long seed,int minX,int minZ,int maxX,int maxZ) {
        /** How far the trunk has moved sideways by the time it reaches {@code up} blocks over its foot. */
        public double offset(double up) {return Math.tan(tilt)*up;}
        /** The top of the trunk's own reach, which is what a chunk box has to cover. */
        public int top() {return base+(int)Math.ceil(height*Math.cos(tilt))+2;}
        /** The cells of one layer of the crown, {@code along} blocks up the leaning axis, as offsets from the axis's own
         *  column at that height: a disc broken only at its edge, and then kept only where it is joined to the axis
         *  through cells of its own, face to face. The edge was once broken freely, and a block test found one leaf in
         *  forty hanging in the air, touching the rest of its crown only at a corner. {@code layer} counts from the
         *  lowest whorl and {@code cy} is the height it is laid at. A cell must also clear the finished ground under it
         *  by a block, and that clearance is part of the join: a branch that would lie in the moss is not laid, and the
         *  cells beyond it are not laid either, because nothing would hold them. Read from the rule and never from the
         *  blocks, so a chunk lays its half of a crown the same whether or not its neighbour has been built. The build
         *  and the report both lay exactly these cells. */
        public List<int[]> crown(double along,double from,int layer,int cy,Thermokarst karst) {
            double radius=crown*(1-Math.pow(Noise.clamp((along-from)/Math.max(1,height+1-from),0,1),.85));
            if(kind==Kind.LARCH) radius*=.8;
            if(layer%2==1) radius*=.62;
            if(radius<.4) return List.of();
            double run=Math.sin(tilt);
            double cx=x+.5+Math.cos(bearing)*run*along,cz=z+.5+Math.sin(bearing)*run*along;
            double fx=cx-Math.floor(cx),fz=cz-Math.floor(cz);
            int r=(int)Math.ceil(radius);
            var kept=new HashSet<Long>();
            for(int lz=-r;lz<=r;lz++) for(int lx=-r;lx<=r;lx++) {
                double d=Math.hypot(lx+.5-fx,lz+.5-fz);
                if(d>radius+.25) continue;
                if(d>radius-.3&&Noise.unit(Noise.mix(seed^0x1EA5L^((long)lx*0x9E3779B97F4A7C15L)
                        ^((long)lz*0xC2B2AE3D27D4EB4FL)^(long)(along*7)))<.3) continue;
                var under=karst.ground((int)Math.floor(cx)+lx,(int)Math.floor(cz)+lz);
                if(under==null||cy<=Math.max(under.top(),under.water())+1) continue;
                kept.add((long)lx<<32^(lz&0xFFFFFFFFL));
            }
            var out=new ArrayList<int[]>();
            var queue=new ArrayDeque<long[]>();
            var seen=new HashSet<Long>();
            queue.add(new long[]{0,0});seen.add(0L);
            while(!queue.isEmpty()) {
                var at=queue.poll();
                int lx=(int)at[0],lz=(int)at[1];
                long key=(long)lx<<32^(lz&0xFFFFFFFFL);
                if(!kept.contains(key)&&!(lx==0&&lz==0)) continue;
                out.add(new int[]{(int)Math.floor(cx)+lx,(int)Math.floor(cz)+lz});
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                    long next=(long)(lx+d[0])<<32^((lz+d[1])&0xFFFFFFFFL);
                    if(kept.contains(next)&&seen.add(next)) queue.add(new long[]{lx+d[0],lz+d[1]});
                }
            }
            return out;
        }
    }

    /** What the build lays at a column. TUSSOCK is the hummocky thawing surface; PEAT the frozen ground a scarp cuts
     *  through; ICE the bare face of a ground-ice lens; MUD the slurry off it and the floor of an alas; WATER the thaw
     *  lake. */
    public enum Cover {TUSSOCK,PEAT,ICE,MUD,SLURRY,WATER}
    public enum Plant {NONE,GRASS,DRY_GRASS,DEAD_BUSH,MOSS}

    /** The rule's answer at one column, or null where no field takes it.
     *
     *  {@code surface} is the model's own ground and {@code top} the finished top block after the settlement and the
     *  basin; {@code settle} how many blocks the ground has dropped here; {@code lean} the settlement's gradient, which
     *  is what a tree standing here leans down. */
    public record Ground(Field field,int surface,int top,double settle,double leanX,double leanZ,Alas alas,double t,
                         Cover cover,int water,int face,Plant plant) {}

    private final PlanetModel model;
    private final List<Field> fields;
    private final Map<Long,int[]> bins;
    private final int districts,candidateCells;
    private final String census;
    private final Map<Integer,Layout> layouts=new ConcurrentHashMap<>();

    public static Thermokarst of(PlanetModel model) {return model.thermokarst();}

    Thermokarst(PlanetModel model) {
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
                double field=RegionalTerrain.field(model.seed^SALT^0x1CE5L,config,grid.face(c),grid.u(c),grid.v(c),1600);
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
        var placed=new ArrayList<Field>();int[] rejected=new int[5];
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
            int span=(int)Math.ceil(f.radius()*REACH)+16;
            for(int bz=Math.floorDiv((int)Math.floor(f.z()-span),FIELD_BIN);bz<=Math.floorDiv((int)Math.floor(f.z()+span),FIELD_BIN);bz++)
                for(int bx=Math.floorDiv((int)Math.floor(f.x()-span),FIELD_BIN);bx<=Math.floorDiv((int)Math.floor(f.x()+span),FIELD_BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(f.id());
        }
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d thermokarst fields in %d thawing lowlands (%d lowlands, %d candidates, %d cells); candidates rejected: "
                        +"%d at a face edge, %d wet or broken at the centre, %d not flat enough, %d whose rings are not open ground, %d crowding a field",
                fields.size(),(int)fields.stream().mapToInt(Field::district).distinct().count(),holding,candidates.size(),cells,
                rejected[0],rejected[1],rejected[2],rejected[3],rejected[4]);
    }

    /** How strongly a coarse cell is thermokarst country, 0..1: thawing, ice-rich, flat, low and wooded. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+ABOVE_SEA||h>sea+LOWLAND) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        var eco=model.ecoregions();
        double thermal=eco.thermal(face,u,v,h);
        double thawing=thawing(thermal);
        if(thawing<=0) return 0;
        double aridity=eco.aridity(face,u,v,model.moisture(cell),model.continental(cell));
        double wet=Noise.smooth(Noise.clamp((aridity-WET_GONE)/(WET_FULL-WET_GONE),0,1));
        if(wet<=0) return 0;
        double wood=Noise.smooth(Noise.clamp((aridity-woodBar())/.09,0,1));
        if(wood<=0) return 0;
        double flat=1-Noise.smooth(Noise.clamp((model.relief(cell)-RELIEF_FLAT)/(RELIEF_GONE-RELIEF_FLAT),0,1));
        if(flat<=0) return 0;
        double low=1-Noise.smooth(Noise.clamp((h-sea-LOWLAND*.55)/(LOWLAND*.45),0,1));
        return thawing*wet*flat*low*(.45+.55*wood);
    }
    /** How hard the ground is thawing at a thermal coordinate, 0..1: nothing at or under R223's own line, rising to 1
     *  at {@link #THAW_PEAK} and gone by {@link #THAW_GONE}. The zero at the cold end is what makes the two rules
     *  disjoint; the zero at the warm end is what stops thermokarst reaching ground that has no ice left in it. */
    public static double thawing(double thermal) {
        if(thermal<=FROZEN_GONE||thermal>=THAW_GONE) return 0;
        return thermal<=THAW_PEAK
                ?Noise.smooth(Noise.clamp((thermal-FROZEN_GONE)/(THAW_PEAK-FROZEN_GONE),0,1))
                :1-Noise.smooth(Noise.clamp((thermal-THAW_PEAK)/(THAW_GONE-THAW_PEAK),0,1));
    }

    private Object validate(int districtId,int cell,double x,double z,double radius,long seed,List<Field> placed) {
        var grid=model.grid;int sea=model.config.seaLevel();double cw=model.config.cellWidth();
        var at=grid.facePoint(x,z);int face=at.face();
        double gx=(at.u()+1)*grid.n*.5-.5,gz=(at.v()+1)*grid.n*.5-.5,margin=(radius*REACH+2*SEARCH+24)/cw+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        for(var o:placed) if(o.face()==face&&Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*REACH+GAP) return 4;
        var samples=new PlanetModel.Sample[9];
        for(int k=0;k<9;k++) {
            double r=k==0?0:SEARCH,angle=k==0?0:(k-1)*Math.PI/4;
            double px=Math.floor(x+r*Math.cos(angle))+.5,pz=Math.floor(z+r*Math.sin(angle))+.5;
            if(grid.facePoint(px,pz).face()!=face) return 0;
            samples[k]=model.column((int)Math.floor(px),(int)Math.floor(pz));
        }
        if(!dry(samples[0])||samples[0].channelDistance()<2.5) return 1;
        // The centre is drawn inside a qualifying cell, but snapped to a block middle -- and on the cube, projected onto
        // its face -- it can land in the next cell, which ColdEdgeTests found on CUBE: a field whose own middle stood
        // outside thermokarst country. The cell the centre actually lands in must qualify.
        if(potential(model,grid.cellAt(Math.floor(x)+.5,Math.floor(z)+.5))<=0) return 1;
        double low=Double.MAX_VALUE,high=-Double.MAX_VALUE;
        for(var s:samples) {low=Math.min(low,s.height());high=Math.max(high,s.height());}
        if(high-low>SEARCH*.9) return 2;
        for(double share:new double[]{.5,.9}) {
            int points=8,good=0;
            for(int a=0;a<points;a++) {
                double angle=2*Math.PI*(a+.5*share)/points,qx=x+radius*share*Math.cos(angle),qz=z+radius*share*Math.sin(angle);
                if(grid.facePoint(qx,qz).face()!=face) return 0;
                var r=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(!Double.isFinite(r.water())&&r.height()>sea+ABOVE_SEA&&r.channelDistance()>1.5) good++;
            }
            if(good<points*.6) return 3;
        }
        long h=Noise.mix(seed^0x1CEBL);
        var grid2=model.grid;
        double aridity=model.ecoregions().aridity(grid2.face(cell),grid2.u(cell),grid2.v(cell),model.moisture(cell),model.continental(cell));
        double p=potential(model,cell);
        double ice=Noise.clamp(.35+.5*Noise.unit(h^1)+.4*p,0,1);
        double wood=Noise.clamp(Noise.smooth(Noise.clamp((aridity-woodBar())/.10,0,1))*(.6+.55*Noise.unit(h^2)),0,1);
        double bearing=2*Math.PI*Noise.unit(h^3);
        return new Field(placed.size(),districtId,face,Math.floor(x)+.5,Math.floor(z)+.5,radius,ice,wood,bearing,seed);
    }
    static final int SEARCH=22;
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Field> fields() {return fields;}
    public int districts() {return districts;}
    public int candidateCells() {return candidateCells;}
    public String census() {return census;}

    public boolean touches(int minX,int minZ) {
        if(fields.isEmpty()) return false;
        long origin=model.grid.canonicalChunkOrigin(minX,minZ);
        minX=CubeSeams.unpackX(origin);minZ=CubeSeams.unpackZ(origin);
        for(int bz=Math.floorDiv(minZ-1,FIELD_BIN);bz<=Math.floorDiv(minZ+16,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX-1,FIELD_BIN);bx<=Math.floorDiv(minX+16,FIELD_BIN);bx++) if(bins.containsKey(key(bx,bz))) return true;
        return false;
    }

    /** How far out in its field a point stands, as a share of the lobed, ragged outline along that bearing. */
    public static double t(Field f,double blockX,double blockZ) {
        double dx=blockX-f.x(),dz=blockZ-f.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 0;
        double cx=dx/r,cz=dz/r;
        double lobes=1+.23*Noise.value(f.seed()^0x31L,1.5*cx+5,0,1.5*cz+5)+.13*Noise.value(f.seed()^0x32L,3.1*cz+17,0,3.1*cx+21)
                +.06*Noise.value(f.seed()^0x33L,5.9*cx+3,0,5.9*cz+3);
        double ragged=.06*Noise.value(f.seed()^0x34L,blockX/23,0,blockZ/23)+.03*Noise.value(f.seed()^0x35L,blockX/7,0,blockZ/7);
        return r/(f.radius()*lobes)+ragged;
    }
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
    public Layout layout(Field f) {
        // IDs are local to this planet. A caller-supplied field can be evaluated, but must not occupy a local slot.
        int id=f.id();
        if(id<0||id>=fields.size()||fields.get(id)!=f) return new Layout(this,f);
        return layouts.computeIfAbsent(id,i->new Layout(this,fields.get(i)));
    }

    /** Every alas whose blocks can fall inside the block rectangle, inclusive. */
    public List<Alas> alases(int minX,int minZ,int maxX,int maxZ) {
        return gather(minX,minZ,maxX,maxZ,l->l.alases,Alas::minX,Alas::minZ,Alas::maxX,Alas::maxZ);
    }
    /** Every tree whose blocks can fall inside the block rectangle, inclusive. */
    public List<Tree> trees(int minX,int minZ,int maxX,int maxZ) {
        return gather(minX,minZ,maxX,maxZ,l->l.trees,Tree::minX,Tree::minZ,Tree::maxX,Tree::maxZ);
    }
    private <T> List<T> gather(int minX,int minZ,int maxX,int maxZ,java.util.function.Function<Layout,List<T>> of,
                               java.util.function.ToIntFunction<T> x0,java.util.function.ToIntFunction<T> z0,
                               java.util.function.ToIntFunction<T> x1,java.util.function.ToIntFunction<T> z1) {
        if(fields.isEmpty()) return List.of();
        var seen=new HashSet<Integer>();List<T> found=null;
        for(int bz=Math.floorDiv(minZ,FIELD_BIN);bz<=Math.floorDiv(maxZ,FIELD_BIN);bz++)
            for(int bx=Math.floorDiv(minX,FIELD_BIN);bx<=Math.floorDiv(maxX,FIELD_BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    for(var t:of.apply(layout(fields.get(id))))
                        if(x1.applyAsInt(t)>=minX&&x0.applyAsInt(t)<=maxX&&z1.applyAsInt(t)>=minZ&&z0.applyAsInt(t)<=maxZ) {
                            if(found==null) found=new ArrayList<>();
                            found.add(t);
                        }
                }
            }
        return found==null?List.of():found;
    }

    private record Held(long key,Ground ground) {}
    private final Held[] recent=new Held[1<<14];
    /** The rule's answer at a column, or null. Racy direct-mapped memo, as R223's is. */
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

    public boolean claims(int blockX,int y,int blockZ) {
        var g=ground(blockX,blockZ);
        if(g==null) return false;
        int top=Math.max(g.top(),g.water()==Integer.MIN_VALUE?g.top():g.water());
        return y>=Math.min(g.surface(),g.top())-CLAIM_DEPTH&&y<=Math.max(g.surface(),top)+CLAIM_AIR;
    }

    /** Whether a column inside a field's outline is ground the field takes. R223's own test, so the two rules hand the
     *  biome source the same kind of ground on either side of their shared line. */
    boolean dry(PlanetModel.Sample s) {
        return !Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR
                &&s.height()>model.config.seaLevel()+ABOVE_SEA;
    }

    /** A field's layout, built on its first touch. */
    public static final class Layout {
        public final Field field;
        public final List<Alas> alases;
        public final List<Tree> trees;
        final Thermokarst owner;
        final PlanetModel model;
        final int x0,z0,nx,nz;
        final float[] ground,flat;
        private final Map<Long,int[]> alasBins=new HashMap<>();
        public final String summary;
        Layout(Thermokarst owner,Field f) {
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
                flat[j*nx+i]=(float)(1-Noise.smooth(Noise.clamp((Math.hypot(gx,gz)-.02)/.16,0,1)));
            }
            alases=List.copyOf(layAlases());
            for(var a:alases)
                for(int bz=Math.floorDiv(a.minZ(),BIN);bz<=Math.floorDiv(a.maxZ(),BIN);bz++)
                    for(int bx=Math.floorDiv(a.minX(),BIN);bx<=Math.floorDiv(a.maxX(),BIN);bx++) {
                        int[] old=alasBins.get(key(bx,bz));
                        int[] grown=old==null?new int[1]:Arrays.copyOf(old,old.length+1);
                        grown[grown.length-1]=a.id();alasBins.put(key(bx,bz),grown);
                    }
            trees=List.copyOf(layTrees());
            long dead=trees.stream().filter(Tree::dead).count();
            double meanTilt=trees.stream().mapToDouble(Tree::tilt).average().orElse(0);
            summary=String.format(Locale.ROOT,"%d alases (%d holding water, the widest %.0f m), %d trees leaning a mean %.0f degrees, %d of them dead",
                    alases.size(),alases.stream().filter(Alas::ponded).count(),2*alases.stream().mapToDouble(Alas::radius).max().orElse(0),
                    trees.size(),Math.toDegrees(meanTilt),dead);
        }
        private double lattice(float[] a,double x,double z) {
            double gx=Noise.clamp((x-x0)/LATTICE,0,nx-1.001),gz=Noise.clamp((z-z0)/LATTICE,0,nz-1.001);
            int i=(int)gx,j=(int)gz;double tx=gx-i,tz=gz-j;
            return Noise.lerp(Noise.lerp(a[j*nx+i],a[j*nx+i+1],tx),Noise.lerp(a[(j+1)*nx+i],a[(j+1)*nx+i+1],tx),tz);
        }
        public double height(double x,double z) {return lattice(ground,x,z);}
        public double flatness(double x,double z) {return lattice(flat,x,z);}

        /** HOW FAR THE GROUND HAS SETTLED here, in blocks. Three wavelengths of noise, raised to a power so the sag is
         *  in bays with firm ground between rather than an even sink, scaled by how much ice the field had and faded to
         *  nothing at its outline so a field never ends at a step. This one field is the slumping ground AND the thing
         *  the trees lean down. */
        public double settle(double x,double z) {
            double n=.55*(.5+.5*Noise.value(field.seed()^0x5E77L,x/SETTLE_LONG,0,z/SETTLE_LONG))
                    +.30*(.5+.5*Noise.value(field.seed()^0x5E78L,x/SETTLE_SHORT,0,z/SETTLE_SHORT))
                    +.15*(.5+.5*Noise.value(field.seed()^0x5E79L,x/SETTLE_FINE,0,z/SETTLE_FINE));
            double sag=Math.pow(Noise.clamp(n,0,1),1.35)*SETTLE*(.45+.75*field.ice());
            double edge=1-Noise.smooth(Noise.clamp((Thermokarst.t(field,x,z)-.72)/.28,0,1));
            // The ground only tempers it. Multiplied by the flatness outright, the first census found the settlement's
            // median at nought on SMALL and one alas in six fields: a thawing lowland's gentle roll read as a hillside.
            return sag*edge*(.55+.45*flatness(x,z));
        }
        /** The settlement's gradient here, per block: which way and how hard the ground is tipping. */
        public double[] lean(double x,double z) {
            double h=2.5;
            return new double[]{(settle(x-h,z)-settle(x+h,z))/(2*h),(settle(x,z-h)-settle(x,z+h))/(2*h)};
        }

        /** The alases: drawn on a jittered lattice, kept only where the ground has settled enough to have collapsed,
         *  sized from a draw, and each shrunk off its larger neighbours. */
        private List<Alas> layAlases() {
            int sea=model.config.seaLevel();
            double reach=field.radius()*REACH;
            int span=(int)Math.ceil(reach/ALAS_SPACING)+2;
            record Draw(double x,double z,double radius,double oblate,double bearing,double sag,long seed) {}
            var draws=new ArrayList<Draw>();
            for(int j=-span;j<=span;j++) for(int i=-span;i<=span;i++) {
                long h=Noise.mix(field.seed()^0xA1A5L^(i*0x9E3779B97F4A7C15L)^(j*0xC2B2AE3D27D4EB4FL));
                double cb=Math.cos(field.bearing()),sb=Math.sin(field.bearing());
                double px=(i+.5+ALAS_JITTER*(2*Noise.unit(h^1)-1))*ALAS_SPACING,pz=(j+.5+ALAS_JITTER*(2*Noise.unit(h^2)-1))*ALAS_SPACING;
                double wx=field.x()+px*cb-pz*sb,wz=field.z()+px*sb+pz*cb;
                if(Thermokarst.t(field,wx,wz)>=.94) continue;
                double sag=settle(wx,wz);
                // A basin is where the ground has ALREADY gone furthest down: the alas is the end of the settlement and
                // not a separate thing scattered over it.
                if(sag<SETTLE*.18) continue;
                if(Noise.unit(h^3)>=ALAS_KEEP*Noise.clamp(sag/(SETTLE*.7),0,1.2)) continue;
                double radius=ALAS_MIN+(ALAS_MAX-ALAS_MIN)*Math.pow(Noise.unit(h^4),ALAS_POWER)*(.5+.7*field.ice());
                draws.add(new Draw(Math.floor(wx)+.5,Math.floor(wz)+.5,radius,.5+.5*Noise.unit(h^5),
                        2*Math.PI*Noise.unit(h^6),sag,h));
            }
            draws.sort(Comparator.comparingDouble(Draw::radius).reversed().thenComparingLong(Draw::seed));
            var kept=new ArrayList<Alas>();
            for(var d:draws) {
                double radius=d.radius();
                for(var o:kept) {
                    double gap=Math.hypot(o.x()-d.x(),o.z()-d.z())/1.15-o.radius();
                    if(gap<radius) radius=gap;
                }
                if(radius<ALAS_MIN) continue;
                int bx=(int)Math.floor(d.x()),bz=(int)Math.floor(d.z());
                var s=model.column(bx,bz);
                if(!owner.dry(s)) continue;
                // THE DATUM IS THE RIM'S LOWEST SETTLED POINT, less a block for the ground between the samples, because
                // water stands level and a lake is only as full as its lowest lip. Read at the middle, the first section
                // showed a thaw lake's surface standing over its own downhill bank with nothing holding it.
                int rimLow=Integer.MAX_VALUE,rimHigh=Integer.MIN_VALUE;
                boolean crossed=false;
                double cb=Math.cos(d.bearing()),sb=Math.sin(d.bearing());
                for(int a=0;a<16;a++) for(double share:new double[]{.95,1.15,1.35}) {
                    double ux=Math.cos(a*Math.PI/8)*radius*share,uz=Math.sin(a*Math.PI/8)*radius*share*d.oblate();
                    double qx=d.x()+ux*cb-uz*sb,qz=d.z()+ux*sb+uz*cb;
                    int rim=(int)Math.floor(height(qx,qz)-settle(qx,qz));
                    rimLow=Math.min(rimLow,rim);rimHigh=Math.max(rimHigh,rim);
                    if(share==1.15) {
                        var q=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                        if(Double.isFinite(q.water())||q.channelDistance()<3.5) crossed=true;
                    }
                }
                if(crossed||rimHigh-rimLow>ALAS_LEVEL) continue;
                int datum=rimLow-1;
                if(datum<=sea+ABOVE_SEA) continue;
                double scale=Noise.clamp((radius-ALAS_MIN)/(ALAS_MAX-ALAS_MIN),0,1);
                int depth=(int)Math.round(ALAS_SHALLOW+(ALAS_DEEP-ALAS_SHALLOW)*scale*(.6+.7*Noise.unit(d.seed()^7)));
                depth=Math.max(ALAS_SHALLOW,Math.min(ALAS_DEEP,depth));
                // Water stands in the deeper ones: a thaw lake fills because the permafrost under it is still a floor.
                boolean holds=depth>=3&&Noise.unit(d.seed()^8)<.30+.55*field.ice();
                int water=holds?datum-1:Integer.MIN_VALUE;
                if(water!=Integer.MIN_VALUE&&water<=datum-depth) water=datum-depth+1;
                int bank=(int)Math.round(BANK_MIN+(BANK_MAX-BANK_MIN)*Noise.clamp(scale*(.5+.9*Noise.unit(d.seed()^10)),0,1));
                double headwall=2*Math.PI*Noise.unit(d.seed()^11);
                double arc=HEADWALL_MIN+(HEADWALL_MAX-HEADWALL_MIN)*Noise.unit(d.seed()^12);
                int r=(int)Math.ceil(radius*1.45)+4;
                kept.add(new Alas(kept.size(),field.id(),field.face(),d.x(),d.z(),radius,d.oblate(),d.bearing(),
                        datum,depth,water,bank,headwall,arc,d.seed(),bx-r,bz-r,bx+r,bz+r));
            }
            return kept;
        }

        /** Every alas whose box covers a column. */
        public List<Alas> alasAt(int blockX,int blockZ) {
            int[] ids=alasBins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
            if(ids==null) return List.of();
            List<Alas> found=null;
            for(int id:ids) {
                var a=alases.get(id);
                if(blockX<a.minX()||blockX>a.maxX()||blockZ<a.minZ()||blockZ>a.maxZ()) continue;
                if(found==null) found=new ArrayList<>(2);
                found.add(a);
            }
            return found==null?List.of():found;
        }
        /** How far out in an alas's lobed plan ellipse a point stands: under 1 inside it. */
        public double at(Alas a,double x,double z) {
            double dx=x-a.x(),dz=z-a.z();
            double cb=Math.cos(a.bearing()),sb=Math.sin(a.bearing());
            double ax=dx*cb+dz*sb,az=(-dx*sb+dz*cb)/Math.max(.25,a.oblate());
            double r=Math.hypot(ax,az);
            if(r<1e-6) return 0;
            double cx=ax/r,cz=az/r;
            double lobes=1+.27*Noise.value(a.seed()^0x71L,1.6*cx+11,0,1.6*cz+11)+.14*Noise.value(a.seed()^0x72L,3.5*cz+29,0,3.5*cx+7);
            double ragged=.08*Noise.value(a.seed()^0x73L,x/6.5,0,z/6.5)+.04*Noise.value(a.seed()^0x74L,x/2.4,0,z/2.4);
            return r/Math.max(1,a.radius()*lobes)+ragged;
        }
        /** How strongly a point stands under the retreating headwall of an alas: 1 in the middle of its arc, 0 outside
         *  it, crooked by the basin's own noise so the face is not a drawn sector. */
        public double headwall(Alas a,double x,double z) {
            double angle=Math.atan2(z-a.z(),x-a.x());
            double away=Math.abs(wrap(angle-a.headwall()));
            double half=a.arc()*.5*(1+.22*Noise.value(a.seed()^0x81L,x/9,0,z/9));
            if(away>=half) return 0;
            return Noise.smooth(Noise.clamp(1-away/half,0,1));
        }
        private static double wrap(double angle) {
            double a=angle%(2*Math.PI);
            if(a>Math.PI) a-=2*Math.PI;
            if(a<-Math.PI) a+=2*Math.PI;
            return a;
        }

        /** The drunken forest: a tree at a share of the lattice nodes, each leaning the settlement's own way with a
         *  draw of its own on top, and dead where the water has come up round its foot. */
        private List<Tree> layTrees() {
            int sea=model.config.seaLevel();
            double reach=field.radius()*REACH;
            int span=(int)Math.ceil(reach/TREE_SPACING)+2;
            var kept=new ArrayList<Tree>();
            double cb=Math.cos(field.bearing()),sb=Math.sin(field.bearing());
            for(int j=-span;j<=span;j++) for(int i=-span;i<=span;i++) {
                long h=Noise.mix(field.seed()^0x77EEL^(i*0x9E3779B97F4A7C15L)^(j*0xC2B2AE3D27D4EB4FL));
                double px=(i+.5+TREE_JITTER*(2*Noise.unit(h^1)-1))*TREE_SPACING,pz=(j+.5+TREE_JITTER*(2*Noise.unit(h^2)-1))*TREE_SPACING;
                double wx=field.x()+px*cb-pz*sb,wz=field.z()+px*sb+pz*cb;
                if(Thermokarst.t(field,wx,wz)>=1) continue;
                // The stand thins and thickens: a taiga at the permafrost edge is patchy by nature and a settled bay is
                // more open than the firm ground round it, because the trees there have already gone over.
                double stand=Noise.clamp(field.wood()*(.45+.75*(.5+.5*Noise.value(field.seed()^0x77EFL,wx/48,0,wz/48))),0,1);
                double sag=settle(wx,wz);
                stand*=1-.45*Noise.clamp(sag/SETTLE,0,1);
                // And thinning out toward the field's outline, so the drunken stand gives way to the forest round it
                // rather than stopping at a line.
                stand*=1-.7*Noise.smooth(Noise.clamp((Thermokarst.t(field,wx,wz)-.7)/.3,0,1));
                if(Noise.unit(h^3)>=stand*.62) continue;
                int bx=(int)Math.floor(wx),bz=(int)Math.floor(wz);
                var s=model.column(bx,bz);
                if(!owner.dry(s)) continue;
                int base=(int)Math.floor(s.height()+.5-sag);
                if(base<=sea+ABOVE_SEA) continue;
                // No tree standing inside a basin's own floor: the basin is water or mud and the trees round it are the
                // drowned ones. A tree whose foot is in the bank IS kept, and it is the one that leans hardest.
                Alas in=null;double least=Double.MAX_VALUE;
                for(var a:alasAt(bx,bz)) {double t=at(a,wx,wz);if(t<least) {least=t;in=a;}}
                if(in!=null&&least<1) continue;
                boolean drowned=in!=null&&least<1.30&&in.ponded();
                double[] g=lean(wx,wz);
                double grade=Math.hypot(g[0],g[1]);
                // THE LEAN. The settlement's gradient gives the direction and most of the size; the draw gives the rest,
                // so a stand leans generally into its hollow and no two trees lean alike. A tree that is going over is a
                // tree whose roots are in ground that has moved, so a tree on firm ground is nearly upright and one on
                // the lip of a bay is at forty degrees.
                // Two parts, and the spread between them is the point. A draw of its own, skewed hard toward upright,
                // so most trees on firm ground stand within a few degrees of true; and the ground's own tipping, so a tree
                // on the lip of a bay is well over. The first version added a constant to both and every tree in the
                // census leaned between eleven and twenty-four degrees -- a forest blown one notch, not a drunken one.
                double own=Math.pow(Noise.unit(h^5),2.2);
                double tipping=Noise.clamp(grade/.12,0,1)*(.25+.75*Noise.unit(h^4));
                double tilt=TILT_MIN+(TILT_MAX-TILT_MIN)*Noise.clamp(.55*own+.85*tipping+.12*Noise.unit(h^6)*own,0,1);
                double bearing=grade<1e-4
                        ?2*Math.PI*Noise.unit(h^7)
                        :Math.atan2(g[1],g[0])+(Noise.unit(h^7)-.5)*1.15;
                Kind kind=Noise.unit(h^8)<.36+.4*(1-field.wood())?Kind.LARCH:Kind.SPRUCE;
                int height=(int)Math.round(TRUNK_MIN+(TRUNK_MAX-TRUNK_MIN)
                        *Noise.clamp((kind==Kind.LARCH?.15:0)+Math.pow(Noise.unit(h^9),1.25)*(.5+.6*field.wood()),0,1));
                boolean dead=drowned||Noise.unit(h^10)<.10+.35*Noise.clamp(grade/.3,0,1)+(kind==Kind.LARCH?.08:0);
                double crown=dead?0:(kind==Kind.LARCH?1.5:2.1)+1.3*Noise.unit(h^11);
                int spread=(int)Math.ceil(Math.tan(tilt)*height+crown)+2;
                kept.add(new Tree(kept.size(),field.id(),field.face(),bx,bz,base,height,tilt,bearing,kind,dead,crown,h,
                        bx-spread,bz-spread,bx+spread,bz+spread));
            }
            return kept;
        }

        /** The rule's answer at a column. */
        public Ground at(int blockX,int blockZ,PlanetModel.Sample s) {
            double x=blockX+.5,z=blockZ+.5;
            if(Thermokarst.t(field,x,z)>=1) return null;
            // Measured from the ground the density actually leaves, floor(height + .5) (Sample.top), and not a block under it.
            int surface=s.top(model.config.seaLevel());
            double sag=settle(x,z);
            double[] g=lean(x,z);
            int settled=(int)Math.floor(s.height()+.5-sag);
            Alas in=null;double least=Double.MAX_VALUE;
            for(var a:alasAt(blockX,blockZ)) {double t=at(a,x,z);if(t<least) {least=t;in=a;}}
            int top=settled,water=Integer.MIN_VALUE,faceHeight=0;
            Cover cover=Cover.TUSSOCK;Plant plant=Plant.NONE;
            if(least>=1) {
                // Outside every outline. THE LIP: a column round a thaw lake's water stands a block over it, so the lake
                // is held; the datum already sits under the rim's lowest point, and this catches what falls between.
                int lip=settled;
                for(var a:alasAt(blockX,blockZ)) {
                    if(!a.ponded()) continue;
                    if(at(a,x,z)<1+Math.max(.35,2.5/a.radius())) lip=Math.max(lip,a.water()+1);
                }
                return new Ground(field,surface,lip,sag,g[0],g[1],in,least,Cover.TUSSOCK,Integer.MIN_VALUE,0,plant(x,z,sag));
            }
            double wall=headwall(in,x,z);
            int floor=in.floor();
            // The bank is a few blocks of plan whatever the basin's size, and the headwall's is one: that one column of
            // turf standing to the edge over the open wall is the whole of the face.
            double band=Math.max(LIP,3.2/in.radius()),edge=1.25/in.radius();
            // A face is a slump's height and no more: where the settled ground stands far over the floor -- a basin in the
            // lee of a rise -- the first census found a thirteen-block wall, which is a cliff and not a thaw scarp, so that
            // stretch of rim slumps as a bank instead.
            if(settled-floor>in.depth()+in.bank()+1) wall=0;
            if(wall>.35&&least>1-edge) {
                // THE HEADWALL, failing outright: the turf is NOT graded down, it is cut off. The ground stays at its own
                // settled level right to the edge and the whole wall under it stands open -- R223's frozen peat for a
                // block or two, then bare ground ice, then the mud it is melting into. R394's exposed ice face, on one
                // crooked sector of one basin and never round the whole of it, because a ring is R168's business.
                top=settled;
                faceHeight=Math.max(0,top-floor-1);
                cover=faceHeight>0?Cover.PEAT:Cover.TUSSOCK;
            } else if(wall<=.35&&least>1-band) {
                // THE BANK, merely slumping: from this column's own settled ground down to the floor across the band.
                double rise=Noise.smooth(Noise.clamp((least-(1-band))/band,0,1));
                top=Math.min(settled,(int)Math.round(floor+Math.max(0,settled-floor)*rise));
                cover=top<=floor+1?Cover.MUD:Cover.TUSSOCK;
                if(in.ponded()&&top<in.water()) {water=in.water();cover=Cover.WATER;}
            } else {
                // The floor: flat, and mud, because a thaw lake fills with the slurry off its own banks.
                top=Math.min(settled,floor);
                cover=Cover.MUD;
                // The tongue of fresh slurry run out of the headwall's foot, fanning over the floor.
                if(wall>.2&&least>1-BLEED) cover=Cover.SLURRY;
                if(in.ponded()&&top<in.water()) {water=in.water();cover=Cover.WATER;}
            }
            if(cover==Cover.TUSSOCK) plant=plant(x,z,sag);
            return new Ground(field,surface,top,sag,g[0],g[1],in,least,cover,water,faceHeight,plant);
        }

        /** What grows on the thawing surface: sedge and moss on the wet hummocks, dry grass on the firm ground between,
         *  and a dead bush where the ground has moved under a thicket. */
        private Plant plant(double x,double z,double sag) {
            long h=Noise.mix(field.seed()^0x9B7L^((long)Math.floor(x)*0x9E3779B97F4A7C15L)^((long)Math.floor(z)*0xC2B2AE3D27D4EB4FL));
            double cover=.22+.24*Noise.value(field.seed()^0x9A1L,x/27,0,z/27)+.10*Noise.value(field.seed()^0x9A2L,x/7,0,z/7)
                    +.16*Noise.clamp(sag/SETTLE,0,1);
            double u=Noise.unit(h);
            if(u>=cover) return Plant.NONE;
            double wet=Noise.clamp(sag/(SETTLE*.7),0,1);
            if(u<cover*(.22+.35*wet)) return Plant.MOSS;
            if(u<cover*(.62+.2*wet)) return Plant.GRASS;
            return u>cover*.97?Plant.DEAD_BUSH:Plant.DRY_GRASS;
        }
    }
}
