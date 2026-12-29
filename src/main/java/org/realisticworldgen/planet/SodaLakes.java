package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** R203 and R229. Which of the planet's lakes are soda lakes, and the form each one takes: the shelf and basin of
 *  its bed, the shore its water has left, and the volcanic cone that stands in it where the ground is volcanic.
 *
 *  Decided per LAKE, not per column, and both of the per-column versions that came first were measured to fail.
 *  A lake is one mixed body of water whose chemistry is its basin's balance of inflow against evaporation, so a
 *  line through it with soda water on one side and fresh on the other has to be earned, and neither was:
 *
 *  1. The sample's moisture. It carries the oasis lift for groundwater surfacing in a hollow, and a lake bed is
 *     that hollow: across one SMALL lake the stored field read .04 to .08 while the samples read .15 to .39, so
 *     the test cut the lake into a patchwork along the warped material edges.
 *  2. The stored moisture, interpolated. Smooth, but the stored field carries orographic lift at the scale of a
 *     cell, and across one CUBE lake it ran .275 to .415 in twenty blocks: the .3 contour crossed the water as a
 *     ruler line on a cell edge, which in the game is a straight seam of water colour.
 *
 *  So the basin's climate is the lake's cells averaged: the same stored moisture and temperature the evaporite
 *  class reads per cell, against the same two lines ({@link SubBiomes#ARID}, {@link SubBiomes#SALT_FROST}). The
 *  lake cells are the ponding ground by definition, which is the evaporite class's other clause.
 *
 *  Held by the model ({@link PlanetModel#sodaLakes}) rather than beside the rule, because the sampler reads it: the
 *  shelf and the cone are terrain. Built on first use from final coarse fields and a few dozen unformed columns
 *  where a cone is sited, never from {@link PlanetModel#column}, so the sampler cannot recurse into it. */
public final class SodaLakes {
    private final PlanetModel model;
    private final boolean[] soda;
    private final int count;
    /** Per lake: how far below its surface the basin's floor lies, from the coarse and regional surfaces at the
     *  lake's cells. A cone's drowned skirt is given room to reach that floor. */
    private final float[] depthScale;
    /** Per lake: how far the water has fallen from its high stand, in blocks, from how arid its basin is. */
    private final float[] recession;
    /** Per lake: the radius in blocks of a disc of the lake's own area. The shore band and the shelf are sized against it. */
    private final float[] extent;
    /** Per lake: its cells' mean stored temperature, the climate {@link #hot} reads. */
    private final float[] warmth;
    private final List<Cone> cones;
    /** Why the planet holds the cones it does, in words, for the census: R202 asks an absence to say why. */
    private final String coneCensus;
    /** Cells whose columns can stand in a soda lake's water (within two cells of one of its cells, which is the
     *  nearest-cell search the sampler floods by), and cells a cone can raise. */
    private final BitSet formCells,coneCells;
    /** Per cell, the highest surface of a soda lake whose shore band can reach a column in it, or NaN. */
    private final float[] shoreLevel;
    private final SodaShore shore;

    /** R229. A volcanic cone island in a soda lake: Mono Lake's Negit, and Paoha's rough summit. {@code gx, gz} are
     *  face grid coordinates of the vent, {@code radius} the island's radius at the waterline in blocks and
     *  {@code rise} its summit above the water. {@code crater} is a cinder cone's summit crater; without one the
     *  summit is a rolling uplifted top. {@code reach} is where the drowned skirt has faded out, in blocks. */
    public record Cone(int lake,int face,double gx,double gz,double radius,double rise,boolean crater,double level,double reach,long seed) {}

    public static SodaLakes of(PlanetModel model) {return model.sodaLakes();}

    SodaLakes(PlanetModel model) {
        this.model=model;var lakes=model.lakes.lakes();int n=lakes.size();var grid=model.grid;
        double[] moisture=new double[n],temperature=new double[n];int[] cells=new int[n];boolean[] closed=new boolean[n];
        for(int i=0;i<grid.count;i++) {
            int id=model.lakes.lake(i);
            if(id<0) continue;
            cells[id]++;moisture[id]+=model.moisture(i);temperature[id]+=model.temperature(i);
            if(model.drainage.closed(i)) closed[id]=true;
        }
        soda=new boolean[n];depthScale=new float[n];recession=new float[n];extent=new float[n];warmth=new float[n];int found=0;
        double cw=model.config.cellWidth();
        for(int id=0;id<n;id++) {
            // BASE LEVEL: and CLOSED -- its inflow evaporates and no river leaves it (ClosedBasins, which closes a lake by this
            // same climate and by what runs into it). A lake in soda country that a river fills past what it can evaporate
            // spills, and is fresh; it was a soda lake with a river running in one side and out the other.
            soda[id]=cells[id]>0&&closed[id]&&ClosedBasins.arid(moisture[id]/cells[id],temperature[id]/cells[id],lakes.get(id).level(),model.config.seaLevel());
            if(!soda[id]) continue;
            found++;
            // The drier the basin, the further its water has fallen: evaporation outruns inflow by more. Three
            // blocks at the evaporite line, twelve in the driest basin.
            double aridity=Noise.clamp((SubBiomes.ARID-moisture[id]/cells[id])/SubBiomes.ARID,0,1);
            recession[id]=(float)(RECESSION_MIN+(RECESSION_MAX-RECESSION_MIN)*aridity);
            extent[id]=(float)Math.sqrt(cells[id]*cw*cw/Math.PI);
            warmth[id]=(float)(temperature[id]/cells[id]);
        }
        count=found;
        formCells=new BitSet(grid.count);coneCells=new BitSet(grid.count);
        int shoreRing=(int)Math.ceil(1.15+(SodaShore.WIDTH_MAX*SodaShore.RAGGED+SodaShore.STEP)/cw)+1;
        float[] low=new float[n];Arrays.fill(low,Float.POSITIVE_INFINITY);
        shoreLevel=new float[found==0?0:grid.count];Arrays.fill(shoreLevel,Float.NaN);
        for(int i=0;i<grid.count;i++) {
            int id=model.lakes.lake(i);
            if(id<0||!soda[id]) continue;
            low[id]=(float)Math.min(low[id],Math.min(model.height(i),model.regionalSurface(grid.face(i),grid.u(i),grid.v(i))));
            float level=lakes.get(id).level();
            for(int dz=-shoreRing;dz<=shoreRing;dz++) for(int dx=-shoreRing;dx<=shoreRing;dx++) {
                int at=grid.neighbor(i,dx,dz);
                if(!(shoreLevel[at]>=level)) shoreLevel[at]=level;
                if(Math.abs(dx)<=2&&Math.abs(dz)<=2) formCells.set(at);
            }
        }
        for(int id=0;id<n;id++) if(soda[id]) depthScale[id]=(float)Math.max(1,lakes.get(id).level()-low[id]);
        var census=new StringBuilder();
        cones=List.copyOf(sites(census));
        coneCensus=census.toString();
        for(var cone:cones) {
            int centre=grid.index(cone.face(),(int)Math.round(cone.gx()),(int)Math.round(cone.gz()));
            int ring=(int)Math.ceil(cone.reach()/cw)+1;
            for(int dz=-ring;dz<=ring;dz++) for(int dx=-ring;dx<=ring;dx++) coneCells.set(grid.neighbor(centre,dx,dz));
        }
        shore=new SodaShore(model,this);
    }
    /** How many lakes on the planet are soda lakes, whether or not the sampled surface holds water in all of them. */
    public int count() {return count;}
    public boolean soda(int lake) {return lake>=0&&soda[lake];}
    public double recession(int lake) {return recession[lake];}
    public double depthScale(int lake) {return depthScale[lake];}
    public double extent(int lake) {return extent[lake];}
    /** The climate line between the two kinds of soda lake, on the model's temperature, which is the climate table's own
     *  temperature parameter: .2 is where that table's warm band begins, the band in which it turns dry ground into
     *  savanna and desert rather than plains and taiga. Lake Natron lies in that country and Mono Lake does not. Measured
     *  on seed 847, soda lakes' mean temperatures run from -.44 to .60, and of the lakes that hold water in the world
     *  7 of 17 are hot on MEDIUM (its largest among them), 3 of 7 on LARGE, 2 of 7 on VERY_LARGE and 1 of 8 on CUBE,
     *  while SMALL's two (warmest .07) and WRAPPED's three (warmest -.09) all lie below the line: those planets hold no
     *  hot soda lake because none of their arid basins that kept water is warm, not because the split misses one. */
    public static final double HOT=.2;
    /** R229 and R230. Whether a soda lake is a HOT one, Lake Natron's kind, rather than a cool one like Mono Lake: its
     *  cells' mean temperature over {@link #HOT}. A hot soda lake's brine is warm and concentrated enough for salt-loving
     *  microbes (haloarchaea) to bloom and turn it red to pink; a cool one stays green-blue. This is THE split: the
     *  water colour (the hot lake biome, {@code realistic_worldgen:natron_lakes}), and R230's water effects and salt
     *  drifts on the bed, all read it here, so a lake can never be red and mild, or green and caustic.
     *
     *  Decided per lake, for the reason the soda lake itself is: a line across one body of water, red on one side and
     *  green on the other, would print the climate field's cell edges into the water as a straight seam of colour. */
    public boolean hot(int lake) {return soda(lake)&&warmth[lake]>HOT;}
    /** A soda lake's cells' mean temperature, the quantity {@link #hot} holds against {@link #HOT}. */
    public double temperature(int lake) {return warmth[lake];}
    /** The soda lake whose ground this column is — its water, a cone island in it, or its shore band — or -1. The biome
     *  source reads it once per quart to name the lake and then ask {@link #hot} which biome it is. */
    public int claimant(PlanetModel.Sample s,double blockX,double blockZ) {
        if(count==0) return -1;
        if(Double.isFinite(s.water())&&s.water()>s.height()) return water(s,blockX,blockZ)?lake(s,blockX,blockZ):-1;
        int cone=coneLake(blockX,blockZ);
        if(cone>=0) return cone;
        var place=shore.at(s,blockX,blockZ);
        return place==null?-1:place.lake();
    }
    public List<Cone> cones() {return cones;}
    public String coneCensus() {return coneCensus;}
    public SodaShore shore() {return shore;}
    float shoreLevel(int cell) {return shoreLevel.length==0?Float.NaN:shoreLevel[cell];}
    /** Whether this column is soda-lake water: lake water, not a river's, over a lake that is a soda lake. */
    public boolean water(PlanetModel.Sample s,double blockX,double blockZ) {
        int sea=model.config.seaLevel();
        if(!Double.isFinite(s.water())||s.water()<=sea+1||s.height()>=s.water()||s.channelDistance()<=1) return false;
        return soda(lake(s,blockX,blockZ));
    }
    /** Blocks under the model's bed a body may be and still be in its lake: the density pass rounds the bed, and a hole
     *  dug into the bed of a lake fills with the lake. */
    public static final double BED_SLACK=2;
    /** R230. The soda lake whose water a body is in, or -1: the one question the water's effects ask, and the reason
     *  the zoomed biome alone cannot answer it. The biome engine zooms quarts with a jittered nearest-corner search, so
     *  the biome at a block can be the soda lake's up to a few blocks outside the quarts the lake claims, and a claimed
     *  quart can hold other water: a river's mouth (not the lake's water, {@link #water}), an ordinary lake beside it, or
     *  water a player poured on the shore band or a cone. So the column must be this lake's water by the model, and the
     *  body must be in the water the lake stands in: below the top of its surface block ({@code floor(water) + 1}, the
     *  generator's top water block being {@code floor(water)}) and no further under the bed than {@link #BED_SLACK}, so
     *  water stacked on the lake's surface or a flooded cave under it is not the lake. {@code y} is the body's feet. */
    public int bathing(PlanetModel.Sample s,double blockX,double blockZ,double y) {
        if(count==0||!water(s,blockX,blockZ)) return -1;
        if(y>=Math.floor(s.water())+1||y<Math.floor(s.height())-BED_SLACK) return -1;
        return lake(s,blockX,blockZ);
    }
    /** The highest eligible contained lake whose water stands at this column, using the sampler's ownership rule. */
    public int lake(PlanetModel.Sample s,double blockX,double blockZ) {
        var grid=model.grid;var p=grid.facePoint(blockX,blockZ);
        return model.lakes.lakeAt(grid,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5,s.height());
    }
    /** Is a soda lake's cell within {@code cells} coarse cells of this block? A cheap gate, no column samples. */
    public boolean near(double blockX,double blockZ,int cells) {
        var grid=model.grid;int centre=grid.cellAt(blockX,blockZ);
        for(int dz=-cells;dz<=cells;dz++) for(int dx=-cells;dx<=cells;dx++) if(soda(model.lakes.lake(grid.neighbor(centre,dx,dz)))) return true;
        return false;
    }
    /** Everything R229 hands the soda lake biome on dry ground: its shore band, and the cone islands in it. The salt
     *  flat gives way to both ({@link SubBiomes#saltFlat(PlanetModel, PlanetModel.Sample, double, double)}), so the
     *  two can never claim one column. */
    public boolean claims(PlanetModel.Sample s,double blockX,double blockZ) {
        return onCone(blockX,blockZ)||shore.at(s,blockX,blockZ)!=null;
    }

    /** The sampler's hook, for a column at face grid coordinates whose ground has been finished up to the lake's
     *  containment and the channels: the shelf and basin of a soda lake's bed, then its cones. Two bit reads on
     *  every column that is not near a soda lake. */
    double form(int face,double gx,double gz,double h,double channel) {
        if(count==0) return h;
        int cell=model.grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        if(formCells.get(cell)) h=shelve(face,gx,gz,h,channel);
        if(coneCells.get(cell)) h=raiseCones(face,gx,gz,h);
        return h;
    }

    // ---- The bed: a shelf and a basin ----

    /** Recession of the water from its high stand, blocks: the evaporite line and the driest basin. */
    static final double RECESSION_MIN=3,RECESSION_MAX=12;
    /** Shelf floor depth, blocks, and how far the shelf runs out from the shore before it drops, blocks. */
    static final double SHELF_FLOOR_MIN=1.2,SHELF_FLOOR_MAX=4,SHELF_WIDTH_MIN=8,SHELF_WIDTH_MAX=40;
    /** Share of the lake's own radius the shelf runs out to, before it wanders. */
    static final double SHELF_SHARE=.15;
    /** The basin is dug by this fraction of its depth beyond the drop-off, and never by more than DEEPEN_MAX blocks:
     *  the shelf's sediment came from somewhere, and the lake keeps its volume rather than being made shallower. */
    static final double DEEPEN=.75,DEEPEN_MAX=26;
    /** The most sediment the shelf builds over the original bed, in blocks. */
    static final double SHELF_FILL=12;
    private static final long SHELF_SALT=0x5E1F5A1DL;
    /** The lake a column's water belongs to by the sampler's own nearest-cell rule, and how much the shelf may act
     *  there: it fades to nothing where the nearest lake cell is about to change to another lake's, and at the edge
     *  of the lake's reach, because a lowering keyed on WHICH lake is nearest prints the switch as a cliff. */
    private double shelve(int face,double gx,double gz,double h,double channel) {
        var lakes=model.lakes;var grid=model.grid;
        int x=(int)Math.round(gx),z=(int)Math.round(gz),best=-1;
        double nearest=Double.POSITIVE_INFINITY;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            int id=lakes.lake(grid.index(face,x+dx,z+dz));if(id<0) continue;
            double d=Math.hypot(gx-x-dx,gz-z-dz);
            if(d<nearest) {nearest=d;best=id;}
        }
        if(best<0||!soda[best]||nearest>=1.15) return h;
        double level=lakes.lakes().get(best).level();
        if(h>=level) return h;
        double other=Double.POSITIVE_INFINITY;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            int id=lakes.lake(grid.index(face,x+dx,z+dz));
            if(id>=0&&id!=best) other=Math.min(other,Math.hypot(gx-x-dx,gz-z-dz));
        }
        double weight=Noise.smooth(Noise.clamp((other-nearest)/.5,0,1))*Noise.smooth(Noise.clamp((1.15-nearest)/.15,0,1))
                *Noise.smooth(Noise.clamp((channel-1)/.6,0,1));
        if(weight<=0) return h;
        return Noise.lerp(h,level-shelfDepth(best,face,gx,gz,level-h),weight);
    }
    /** R229. A soda lake's bed as a broad shallow shelf falling to a deep basin.
     *
     *  Waves and the lake's own falling and rising level plane its margin into a shelf a metre or few deep, and the
     *  sediment planed off it goes over the edge into the basin. So out to a width from the shore the bed is held a
     *  few blocks under the water, whatever the ground below it did — filled where the original bed fell away, left
     *  alone where it was already shallower — and past that width it drops over a short run to a basin dug deeper
     *  than it was. Measured by DISTANCE from the shore, because a remap of depth alone was tried first and the
     *  section render showed why it is not enough: a lake whose walls fall steeply got a shelf a few blocks wide, a
     *  lake made deeper and nothing else. The width is sized to the lake and wanders around it at a scale of its
     *  own, and so does the shelf floor.
     *
     *  Positive wherever the original depth is: a column under water stays under water, and no ground that was dry
     *  is flooded. Continuous in the original depth and in the distance, which is interpolated. */
    double shelfDepth(int lake,int face,double gx,double gz,double d0) {
        double n=model.grid.n,u=2*(gx+.5)/n-1,v=2*(gz+.5)/n-1;
        double width=shelfWidth(lake,face,u,v);
        double floor=SHELF_FLOOR_MIN+(SHELF_FLOOR_MAX-SHELF_FLOOR_MIN)*(.5+.5*noise(SHELF_SALT^0x51L,face,u,v,70));
        double[] block=model.grid.block(face,gx,gz);
        double shore=shoreDistance(block[0],block[1]);
        // Falls at the original slope from the waterline, levels off within a few blocks of depth, and keeps deepening
        // gently outward to the shelf edge: a shelf, not a terrace cut level by a clamp. The first render of this held
        // the floor at one depth across the whole width and dropped it over a few blocks, and in section every lake
        // read as a swimming pool: level benches and a wall.
        double ramp=floor*(.4+.6*Math.min(shore/width,1))+.04*Math.min(shore,width);
        double shelved=ramp*(1-Math.exp(-d0/ramp));
        // Sediment builds a shelf out over a steep wall only so far: past FILL blocks of it, the wall shows through.
        shelved=Math.max(shelved,d0-SHELF_FILL);
        double basin=Math.max(shelved,d0+Math.min(DEEPEN*d0,DEEPEN_MAX));
        double drop=Noise.smooth(Noise.clamp((shore-width)/(8+.5*width),0,1));
        double depth=Noise.lerp(shelved,basin,drop);
        // Sand waves and hummocks on the shelf floor, and broader swells, faded out over the drop-off.
        return depth*(1+(1-drop)*(.2*noise(SHELF_SALT^0x77L,face,u,v,9)+.15*noise(SHELF_SALT^0x78L,face,u,v,34)));
    }
    double shelfWidth(int lake,int face,double u,double v) {
        return Noise.clamp(SHELF_SHARE*extent[lake],SHELF_WIDTH_MIN,SHELF_WIDTH_MAX)*(.6+.4*(.5+.5*noise(SHELF_SALT,face,u,v,160)));
    }

    /** Lattice spacing and tile side of the shore distance field, blocks, and how far it searches, in lattice steps:
     *  past the widest shelf and its drop. */
    static final int SHORE_STEP=8,SHORE_TILE=64,SHORE_REACH=(int)Math.ceil((SHELF_WIDTH_MAX*1.25+5)/SHORE_STEP)+1;
    private final Map<Long,float[]> shoreTiles=new ConcurrentHashMap<>();
    /** Blocks from a soda lake column to the nearest ground that is not soda-lake water, read from the surface as
     *  it stands before the form, so the shelf that reads it cannot move it; past the search, a large number.
     *  World-aligned lattice nodes and a window wider than the search, so every tile agrees about every node. */
    double shoreDistance(double x,double z) {
        int tx=Math.floorDiv((int)Math.floor(x),SHORE_TILE),tz=Math.floorDiv((int)Math.floor(z),SHORE_TILE);
        long key=((long)tx<<32)^(tz&0xFFFFFFFFL);
        float[] tile=shoreTiles.get(key);
        if(tile==null) {tile=shoreTile(tx,tz);shoreTiles.put(key,tile);}
        int nodes=SHORE_TILE/SHORE_STEP,w=nodes+1;
        double fx=(x-tx*SHORE_TILE)/SHORE_STEP,fz=(z-tz*SHORE_TILE)/SHORE_STEP;
        int ix=Math.clamp((int)Math.floor(fx),0,nodes-1),iz=Math.clamp((int)Math.floor(fz),0,nodes-1);
        double ax=fx-ix,az=fz-iz;
        return Noise.lerp(Noise.lerp(tile[iz*w+ix],tile[iz*w+ix+1],ax),Noise.lerp(tile[(iz+1)*w+ix],tile[(iz+1)*w+ix+1],ax),az);
    }
    private enum InletBed { LEGACY, DROWNED }
    /** Set from the saved generator before publication. Never switch a live distance field. */
    public static void configureInletBeds(PlanetModel model,boolean enabled) {
        var choice=enabled?InletBed.DROWNED:InletBed.LEGACY;
        if(model.derive(InletBed.class,choice)!=choice)
            throw new IllegalStateException("Soda lake inlet bed already selected");
    }

    private float[] shoreTile(int tx,int tz) {
        boolean drowned=model.derive(InletBed.class,InletBed.LEGACY)==InletBed.DROWNED;
        int nodes=SHORE_TILE/SHORE_STEP,w=nodes+1,r=SHORE_REACH,span=w+2*r;
        boolean[] wet=new boolean[span*span];
        int x0=tx*SHORE_TILE-r*SHORE_STEP,z0=tz*SHORE_TILE-r*SHORE_STEP;
        var grid=model.grid;
        for(int j=0;j<span;j++) for(int i=0;i<span;i++) {
            int x=x0+i*SHORE_STEP,z=z0+j*SHORE_STEP;
            if(!near(x,z,2)) continue;
            wet[j*span+i]=water(drowned?model.sampleLakeShore(x,z):model.sampleUnformed(x,z),x,z);
        }
        float far=(float)((r+1)*SHORE_STEP);
        float[] tile=new float[w*w];
        for(int j=0;j<w;j++) for(int i=0;i<w;i++) {
            int ci=i+r,cj=j+r;
            if(!wet[cj*span+ci]) continue;
            double best=Double.POSITIVE_INFINITY;
            for(int dj=-r;dj<=r;dj++) for(int di=-r;di<=r;di++) if(!wet[(cj+dj)*span+ci+di]) best=Math.min(best,di*di+dj*dj);
            tile[j*w+i]=Double.isInfinite(best)?far:(float)Math.min(far,Math.max(0,Math.sqrt(best)*SHORE_STEP-SHORE_STEP*.5));
        }
        return tile;
    }
    /** Coherent noise at a feature size in blocks, seamless across cube edges and a wrapped planet's seams. */
    double noise(long salt,int face,double u,double v,double blocks) {
        return PlanetModel.fieldNoise(model.config,model.seed^salt,face,u,v,model.config.side()/(2*blocks));
    }

    // ---- Cone islands ----

    /** Island radius at the waterline as a share of the water around its vent, and its bounds in blocks. Negit is
     *  about a fifth of Mono Lake's width. */
    static final double CONE_SHARE=.2,CONE_MIN=12,CONE_MAX=90;
    /** How steeply the drowned skirt falls away below the water, blocks per block. */
    static final double SKIRT=.9;
    /** How far from the vent decoration paints volcanic rock, as a share of the waterline radius. */
    public static final double CONE_ROCK=1.3;
    private static final long CONE_SALT=0xC0DE15L;
    /** R229. Where a soda lake lies in a volcanic province, the cones standing in it. Caused: the vent is a cell of
     *  the lake that is itself volcanic rock ({@link Geology.Province#VOLCANIC}, a rift's or an arc's crust), the one
     *  furthest inside the lake, and the island is sized to the water around it. Checked against the water that is
     *  there before any cone is raised: the vent and a ring well outside the waterline must all be under the lake,
     *  or the "island" would be a headland joined to the shore. A second, smaller cone rises where another volcanic
     *  cell stands well apart from the first, as Paoha stands beside Negit. */
    private List<Cone> sites(StringBuilder census) {
        var grid=model.grid;var lakes=model.lakes.lakes();var found=new ArrayList<Cone>();
        int n=lakes.size();int[] volcanic=new int[n];
        var byLake=new TreeMap<Integer,List<double[]>>();
        double cw=model.config.cellWidth();
        for(int i=0;i<grid.count;i++) {
            int id=model.lakes.lake(i);
            if(id<0||!soda[id]||model.geology.province(i)!=Geology.Province.VOLCANIC) continue;
            volcanic[id]++;
            // How far inside its lake this cell stands: the distance to the nearest cell centre that is not the lake's.
            double inside=6;
            for(int dz=-5;dz<=5;dz++) for(int dx=-5;dx<=5;dx++) {
                double d=Math.hypot(dx,dz);
                if(d<inside&&model.lakes.lake(grid.neighbor(i,dx,dz))!=id) inside=d;
            }
            byLake.computeIfAbsent(id,k->new ArrayList<>()).add(new double[]{i,inside});
        }
        int volcanicLakes=byLake.size(),small=0,headland=0,edge=0;
        for(var entry:byLake.entrySet()) {
            int id=entry.getKey();double level=lakes.get(id).level();
            var candidates=entry.getValue();
            candidates.sort((a,b)->a[1]!=b[1]?Double.compare(b[1],a[1]):Double.compare(a[0],b[0]));
            int placed=0;double[] first=null;boolean tooSmall=false,joined=false,cut=false;
            for(double[] candidate:candidates) {
                if(placed>=2) break;
                int cell=(int)candidate[0];
                if(first!=null&&Math.hypot(grid.x(cell)-grid.x((int)first[0]),grid.z(cell)-grid.z((int)first[0]))<2.5) continue;
                long seed=Noise.mix(model.seed^CONE_SALT^cell*0x9E3779B97F4A7C15L);
                // Water around the vent: the lake's footprint reaches about half a cell past its last cell.
                double water=(candidate[1]-.45)*cw;
                double radius=Math.min(CONE_MAX,CONE_SHARE*water)*(placed==0?1:.6)*(.85+.3*Noise.unit(seed^0x1L));
                if(radius<CONE_MIN) {tooSmall=true;continue;}
                double gx=grid.x(cell)+(Noise.unit(seed^0x2L)-.5)*.5,gz=grid.z(cell)+(Noise.unit(seed^0x3L)-.5)*.5;
                double reach=radius*1.4+Math.min(depthScale[id]+DEEPEN_MAX,60)/SKIRT+24;
                int face=grid.face(cell);
                // The raise is read on the vent's own face, so it must fade out before any edge of it.
                double margin=reach/cw+1;
                if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) {cut=true;continue;}
                boolean drowned=true;
                for(int a=0;a<13&&drowned;a++) {
                    double r=a==0?0:(a<=6?1.6:.8)*radius/cw,angle=2*Math.PI*a/6+(a>6?Math.PI/6:0);
                    double qx=gx+r*Math.cos(angle),qz=gz+r*Math.sin(angle);
                    var s=model.sampleUnformed(face,2*(qx+.5)/grid.n-1,2*(qz+.5)/grid.n-1);
                    if(!(Double.isFinite(s.water())&&s.water()>=level-.5&&s.height()<level-2&&s.channelDistance()>1.5)) drowned=false;
                }
                if(!drowned) {joined=true;continue;}
                // Steep: a cinder cone stands at the angle of repose of its cinders, a height near half its width.
                double rise=Noise.clamp(.65*radius,10,48)*(.85+.3*Noise.unit(seed^0x4L));
                boolean crater=Noise.unit(seed^0x5L)<(placed==0?.65:.35);
                found.add(new Cone(id,face,gx,gz,radius,rise,crater,level,reach,seed));
                if(first==null) first=candidate;
                placed++;
            }
            if(placed==0) {if(cut) edge++;else if(joined) headland++;else if(tooSmall) small++;}
        }
        census.append(String.format(Locale.ROOT,"%d cones: %d of %d soda lakes have volcanic cells",found.size(),volcanicLakes,count));
        if(volcanicLakes>0) census.append(String.format(Locale.ROOT,"; of those without a cone, %d too small to hold an island of %.0f blocks, %d with no water all round the vent, %d too near a face edge",
                small,CONE_MIN,headland,edge));
        if(volcanicLakes==0) census.append(" (no soda lake stands on volcanic rock on this planet, so none can hold a cone)");
        return found;
    }
    /** Raise-only, so a cone can only build ground, never cut it. */
    private double raiseCones(int face,double gx,double gz,double h) {
        double cw=model.config.cellWidth();
        for(var cone:cones) if(cone.face()==face) h=Math.max(h,coneSurface(cone,(gx-cone.gx())*cw,(gz-cone.gz())*cw));
        return h;
    }
    /** How far out on its cone a block column stands, as a share of the island's waterline radius along that
     *  bearing, or +infinity off every cone. Decoration paints the volcanic rock where this is under {@link #CONE_ROCK}. */
    public double cone(double blockX,double blockZ) {
        if(cones.isEmpty()) return Double.POSITIVE_INFINITY;
        var grid=model.grid;
        if(!coneCells.get(grid.cellAt(blockX,blockZ))) return Double.POSITIVE_INFINITY;
        var p=grid.facePoint(blockX,blockZ);
        double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5,best=Double.POSITIVE_INFINITY;
        for(var cone:cones) if(cone.face()==p.face()) {
            double dx=(gx-cone.gx())*model.config.cellWidth(),dz=(gz-cone.gz())*model.config.cellWidth();
            best=Math.min(best,Math.hypot(dx,dz)/(cone.radius()*outline(cone,dx,dz)));
        }
        return best;
    }
    public boolean onCone(double blockX,double blockZ) {return cone(blockX,blockZ)<=CONE_ROCK;}
    /** The lake of the cone island this column stands on, within {@link #CONE_ROCK}, or -1. */
    int coneLake(double blockX,double blockZ) {
        if(cones.isEmpty()||!coneCells.get(model.grid.cellAt(blockX,blockZ))) return -1;
        var grid=model.grid;var p=grid.facePoint(blockX,blockZ);
        double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5,best=CONE_ROCK;int lake=-1;
        for(var cone:cones) if(cone.face()==p.face()) {
            double dx=(gx-cone.gx())*model.config.cellWidth(),dz=(gz-cone.gz())*model.config.cellWidth();
            double t=Math.hypot(dx,dz)/(cone.radius()*outline(cone,dx,dz));
            if(t<=best) {best=t;lake=cone.lake();}
        }
        return lake;
    }
    /** The island's outline: lobes where flows ran out further and bays where the flank slumped, as a smooth
     *  function of bearing alone, so the waterline is never a circle and never a regular star. */
    private static double outline(Cone cone,double dx,double dz) {
        double r=Math.hypot(dx,dz);
        if(r<1e-6) return 1;
        double cx=dx/r,cz=dz/r;
        // Two broad sizes of lobe read from unrelated places in the noise, a middle size and, on a big island, a fine
        // one. One broad size read round a small circle rendered as a rounded square on LARGE and VERY_LARGE, since
        // value noise is nearly straight between its lattice points; one read round a larger circle drew a flower of
        // near-equal petals on MEDIUM. Summing two at incommensurate radii leaves neither.
        return 1+.16*Noise.value(cone.seed(),1.45*cx+5,0,1.45*cz+5)+.13*Noise.value(cone.seed()^0x29L,2.55*cz+23,0,2.55*cx+31)
                +.06*Noise.value(cone.seed()^0x9L,3.9*cx+11,0,3.9*cz+11)
                +.05*Noise.clamp(cone.radius()/60,0,1)*Noise.value(cone.seed()^0x19L,8.3*cx+17,0,8.3*cz+17);
    }
    /** The cone's surface at a block offset from its vent: concave flanks from the summit to the waterline, a
     *  crater or a rolling top, gullies down the flanks, and a skirt that falls away under the water and fades out
     *  entirely before {@link Cone#reach}, so the raise has no edge. */
    public static double coneSurface(Cone cone,double dx,double dz) {
        double r=Math.hypot(dx,dz);
        if(r>=cone.reach()) return Double.NEGATIVE_INFINITY;
        double t=r/(cone.radius()*outline(cone,dx,dz));
        double z;
        if(t<1) {
            double flank=Math.pow(1-t,1.2);
            if(cone.crater()) {
                // The rim wanders in height around the crater, as a cinder cone's does where the wind piled the
                // cinders: a level rim reads as a lathe.
                // The crater floor is the same depth whichever way it is approached, so the centre has no bearing.
                double rim=.3,base=Math.pow(1-rim,1.2),rr=Math.max(r,1e-6);
                double wander=.14*base*Noise.value(cone.seed()^0xDL,dx/rr*1.4+3,0,dz/rr*1.4+3),rimHeight=base+wander;
                z=t>=rim?flank+wander*(1-t)/(1-rim)
                        :rimHeight-(rimHeight-.55*base)*Noise.smooth(Noise.clamp((rim-t)/rim*1.5,0,1));
            } else {
                // Paoha: lake beds pushed up over a shallow intrusion, a rolling top rather than a point. A smooth
                // minimum with a wandering ceiling, so the top is hummocky ground and never a clamped plane.
                double ceiling=.6+.12*Noise.value(cone.seed()^0xAL,dx/15,0,dz/15);
                z=smoothMin(flank,ceiling,.12);
            }
            double r2=Math.max(r,1e-6);
            // Gullies: rills cut straight down the flank, narrow and irregular in bearing, deepest mid-slope.
            double gully=Math.max(0,Noise.value(cone.seed()^0xBL,9*dx/r2+13,r/11,9*dz/r2+13)-.2)*4*t*(1-t);
            z=cone.level()+cone.rise()*z-gully*(1.2+.12*cone.rise());
        } else {
            z=cone.level()-(t-1)*cone.radius()*SKIRT;
        }
        // Blocky lava and cinder rubble at two sizes.
        z+=1.1*Noise.value(cone.seed()^0xCL,dx/9,0,dz/9)+.6*Noise.value(cone.seed()^0xEL,dx/3.5,0,dz/3.5);
        double fade=Noise.smooth(Noise.clamp((r-(cone.reach()-24))/24,0,1));
        return z-fade*400;
    }
    private static double smoothMin(double a,double b,double k) {
        double h=Noise.clamp(.5+.5*(b-a)/k,0,1);
        return Noise.lerp(b,a,h)-k*h*(1-h);
    }
}
