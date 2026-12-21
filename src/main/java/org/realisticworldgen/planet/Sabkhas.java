package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** R204. Where the planet has sabkha: the salt flat moved to the coast, as on the Persian Gulf shore of Abu Dhabi.
 *
 *  A salt flat is a basin where evaporation outruns the water arriving. A sabkha is the same imbalance at the edge of the
 *  sea: ground so flat and so barely above the waterline that the sea soaks it from below and floods its seaward edge,
 *  in air hot and dry enough to take the water back and leave the salt. So every factor below is a field the model
 *  already computes, and each is one clause of that sentence:
 *
 *  - ARID and HOT: the ground's own stored moisture and sea-level temperature, averaged over land a cell or two around.
 *  - BESIDE THE SEA: metres inland from the nearest cell of a body of water that holds open water ({@link #OPEN} from any
 *    shore), within {@link #REACH}. A hollow the sampler floods to sea level is not the sea.
 *  - LOW-ENERGY: the coast's measured wave fetch ({@link Coasts#exposureField}); surf scours a flat away.
 *  - BARELY ABOVE THE WATERLINE: from {@link #POOL} metres under the sea to {@link #RISE} over it.
 *  - FLAT: the coarse relief against the planet's own, and the surface gradient over a ring of columns around this one.
 *  - FLOODED ONLY AT ITS SEAWARD EDGE: a column under water counts only if that water is the sea's, joined block by block
 *    to open sea ({@link #joinsTheSea}), shallow, and within a wandering reach of the flat's own dry ground.
 *  - ON THE SHORE: a stretch of dry flat counts only if it runs to the sea's water ({@link #reachesTheSea}); ground that
 *    meets the bar round a lake at sea level, cut off from the sea by ground that does not, is not the sea's flat.
 *
 *  The factors are continuous and multiplied, like {@link Wetlands#strength}, and the biome stands where the product
 *  clears {@link #BAR}; one planet-scale ripple moves every line a little, so no edge is the contour of a single field.
 *
 *  Renders rejected, in order, each of these:
 *  1. The sample's own climate. MEDIUM's stored moisture steps at cell scale with orographic lift, and the .3 contour cut
 *     a tract off along a straight cell edge. The climate is now box-averaged over land; averaged over 700 m to 1.2 km
 *     it emptied SMALL, whose arid coast is a strip a few hundred metres wide in moister country, so the box is a cell.
 *  2. Distance from any water at sea level. CUBE put sabkha around inland hollows the sampler floods, with a straight
 *     supply contour across one; now only water joined to open sea counts, and the ripple moves the contour.
 *  3. No slope gauge. CUBE laid ten-block strips along steep coasts that happen to cross the band. The first gauge read
 *     four axis-aligned columns and printed a rectangular finger, a copy of a channel bank shifted by the gauge; it now
 *     averages eight directions (see 10).
 *  4. Gauging the bed. A shoreface dropping under the sea read as steep, and SMALL's tract stopped a strip of sand short
 *     of the water; the gauge now reads the water's surface over a bed.
 *  5. No reach limit under water. CUBE claimed a shoal a kilometre out. Then fixed-radius probes for dry ground painted
 *     the lagoon beside a SMALL barrier island in parallel stripes; the reach is now marched along sixteen rays.
 *  6. Water at sea level taken for the sea. The sampler fills every hollow under sea level with water at sea level, and
 *     the coarse marine test only says a CELL is sea: CUBE lined an enclosed sea-level lake 222-280 m inland with salt
 *     crust and a flooded mud fringe, with flooded pools mid-flat, and a flood fill from the census found closed water
 *     under 7 of CUBE's 10 flooded samples. A flooded column must now reach open sea through water, block by block.
 *     Seeding that flood from any marine cell was not enough: one closed body of 1,228 columns on CUBE lies inside a
 *     marine cell, so the flood must reach a cell of sea with sea all round it.
 *  7. Dry flat round closed water. With the flooded fringe held to the sea, the same renders still showed the dry flat:
 *     WRAPPED's largest tract ringed a closed lagoon behind a barrier the rule did not claim, and CUBE's lined the enclosed
 *     lake with crust and mud, each with ground between it and the sea that is not sabkha. A tract must now reach the sea,
 *     across a barrier of at most {@link #BARRIER} blocks or a coastal marsh on the sea.
 *  8. A fringe of one width. Reaches of 3-11 and then 4-20 blocks still drew the flooded strip as a ribbon along
 *     WRAPPED's and MEDIUM's shores; it now runs from nothing to 33 blocks, and the depth kept wanders too.
 *  9. A coarse field's straight contour. WRAPPED's tract ended along a straight 40-block diagonal where its averaged
 *     moisture crossed the climate line; the coarse fields are now read at a point warped by up to thirty blocks.
 * 10. One scarp on the gauge ring. A single 20 m step in MEDIUM's terrain, ending on a cell wall, cut the flat off along
 *     a line eight blocks from it; the gauge now leaves out its steepest direction. The relief ramp was widened with it
 *     (whole under 2.6 times the planet's typical relief, not 1.8): WRAPPED and MEDIUM lost gentle coast to it that the
 *     slope gauge finds flat.
 *
 *  Second pass, from play: sabkhas "just look like a mud coastline". The first pass's renders said why: the grade laid
 *  vanilla mud and packed mud over most of every tract, halite only in patches on its highest ground, and the tracts were
 *  strips thirty to sixty blocks wide, because the coast's own ground rose past the band in that distance (a probe of the
 *  landward ground from every dry sample: 2.4 m within 48-108 blocks at the median). Renders rejected since:
 * 11. Widening the rule alone. The coasts climb three to five percent, so a tract hundreds of blocks wide would have been a
 *     salt-crusted hillside six to ten block tiers high. The ground itself is now planed ({@link #planed}).
 * 12. Mud and packed sediment by height alone. On CUBE's and VERY_LARGE's levellest plains the packed sediment was a third of the dry flat and the
 *     mud a band sixty blocks wide; each is now held to what the ground gains over its own reach ({@link #MUD_REACH}).
 * 13. Blown sand in streaks four times as long as wide: a comb of parallel teeth along the landward edge. The streaks are
 *     now lobes half again as long as wide, with a sheet under them.
 *
 *  Third pass, from play: "Sabkhas are cracked ground right? We should remove the salt from them and put cracks in the
 *  ground (1-2 blocks deep)." The halite crust, the gypsum under it, the salt-pile pressure ridges and the brine pans with
 *  their salt rims are gone; the supratidal flat is dried mud split by desiccation cracks ({@link #crack}), and the white
 *  salt plains are the salt flats' and the salar's alone. The mud at the water, the packed sediment on the wet margin, the shell lines,
 *  the blown sand and the creeks are as they were.
 *
 *  Built once per planet from final fields and held beside the rule that reads it, as {@link SodaLakes} is. */
public final class Sabkhas {
    /** How far inland, in metres, the sea still feeds a sabkha: spring tides, storm washover and the brine drawn up
     *  through the mud from the water table the sea holds under it. */
    public static final double REACH=3000;
    /** Metres above the waterline the flat reaches, and metres under it that its seaward edge is flooded. */
    public static final double RISE=2.4,POOL=1.2;
    /** How strong the ground has to be before it is sabkha. */
    public static final double BAR=.3;
    /** Metres of water from the nearest shore that make a body of water the sea rather than a flooded hollow. */
    public static final double OPEN=2000;
    /** Sea-level temperature where a coast begins to count as hot, on the climate table's scale; the factor is whole
     *  .28 above it. A cooler desert coast is dry but loses too little to evaporation to crust over. */
    public static final double HOT=.02;
    /** Metres above the sea the sabkha's plain is planed from ({@link #planed}): ground lower than this is brought down
     *  toward the damp surface, and ground higher than {@link #PLANED} is out of the wind's reach. */
    public static final double PLANE=6.5,PLANED=13;
    /** How much of its height over the sea planed ground keeps: six and a half metres become a little over two. */
    static final double KEPT=.35;
    /** The ground-averaged climate is taken over this many metres either side, and never less than one cell. */
    private static final double CLIMATE_RADIUS=130;
    /** Blocks from a column to the ring its gradient is gauged on, and blocks a flooded column may lie from dry sabkha. */
    private static final int GAUGE=8,FRINGE=12;
    private static final double[] DIR_X={1,.7071,0,-.7071,-1,-.7071,0,.7071},DIR_Z={0,.7071,1,.7071,0,-.7071,-1,-.7071};
    /** The ripple's bound: two noises of amplitude one and a half, clamped, so a gate wider than a line by this much is exact. */
    private static final double RIPPLE=1.5;
    /** Blocks the coarse fields are read away from the column, at most (see {@link #factors}). */
    private static final double WARP=22;
    /** The planet asked for last: every decoration column and every quart asks, and nearly always of one planet, so the
     *  common case never takes the map's lock. */
    private static volatile java.lang.ref.WeakReference<Sabkhas> last;
    // Reuse the same weak handle when workers alternate between planets.
    private final java.lang.ref.WeakReference<Sabkhas> handle=new java.lang.ref.WeakReference<>(this);
    private final PlanetModel model;
    private final float[] inland,moisture,temperature,toOpen;
    private final boolean[] openSea,plainGate,seaBody;
    private final SeaFlood flood;
    private final SabkhaCreeks creeks;
    private final Tracts tracts;
    public static Sabkhas of(PlanetModel model) {
        var recent=last;var quick=recent==null?null:recent.get();
        if(quick!=null&&quick.model==model) return quick;
        var held=model.derived(Sabkhas.class);
        // Built under the map's lock: the sampler asks for it from every generation thread at once (the plain), and a planet
        // is built once rather than once a thread. Its constructor reads coarse fields only and never samples a column.
        if(held==null) synchronized(Sabkhas.class) {
            held=model.derived(Sabkhas.class);
            if(held==null) held=model.derive(Sabkhas.class,new Sabkhas(model));
        }
        last=held.handle;
        return held;
    }
    private Sabkhas(PlanetModel model) {
        this.model=model;var grid=model.grid;int sea=model.config.seaLevel();double cell=model.config.cellWidth();
        int cap=(int)Math.ceil(REACH/cell)+2,count=grid.count;
        // The sea, as opposed to a hollow the sampler floods to sea level: every connected body of water at or under
        // sea level that holds open water somewhere, OPEN metres from any shore (never under two cells, so a
        // kilometre cell still has to see water on both sides of its neighbours).
        int open=(int)Math.max(2,Math.ceil(OPEN/cell));
        var height=new float[count];
        for(int i=0;i<count;i++) height[i]=model.height(i);
        int[] offshore=OceanFloor.shoreDistance(grid,height,sea,open+1);
        boolean[] marine=new boolean[count],seen=new boolean[count];int[] queue=new int[count];
        for(int i=0;i<count;i++) {
            if(seen[i]||height[i]>sea) continue;
            int head=0,tail=0;queue[tail++]=i;seen[i]=true;boolean openWater=false;
            while(head<tail) {
                int at=queue[head++];openWater|=offshore[at]>=open;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(!seen[to]&&height[to]<=sea) {seen[to]=true;queue[tail++]=to;}
                }
            }
            if(openWater) for(int k=0;k<tail;k++) marine[queue[k]]=true;
        }
        // Cells from the sea, by the same breadth-first count the sea floor uses for cells from the land, seeded the other
        // way round: the marine cells are handed to it as the "land".
        var mirrored=new float[count];
        for(int i=0;i<count;i++) mirrored[i]=marine[i]?sea+1:sea-1;
        int[] steps=OceanFloor.shoreDistance(grid,mirrored,sea,cap);
        inland=new float[count];
        for(int i=0;i<count;i++) inland[i]=(float)Math.min(cap*cell,steps[i]*cell);
        // Cells of sea with sea all round them, where the water at block scale is certainly the open sea's, and metres from
        // the nearest, which steers the flood that asks whether a column's water reaches one.
        openSea=new boolean[count];
        for(int i=0;i<count;i++) {
            boolean all=marine[i];
            for(int dz=-1;dz<=1&&all;dz++) for(int dx=-1;dx<=1&&all;dx++) all=marine[grid.neighbor(i,dx,dz)];
            openSea[i]=all;
        }
        // The bodies of coarse water that hold a cell of open sea: where a tidal creek's trace may end (SabkhaCreeks).
        seaBody=new boolean[count];Arrays.fill(seen,false);
        for(int i=0;i<count;i++) {
            if(seen[i]||!marine[i]) continue;
            int head=0,tail=0;queue[tail++]=i;seen[i]=true;boolean holds=false;
            while(head<tail) {
                int at=queue[head++];holds|=openSea[at];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(!seen[to]&&marine[to]) {seen[to]=true;queue[tail++]=to;}
                }
            }
            if(holds) for(int k=0;k<tail;k++) seaBody[queue[k]]=true;
        }
        for(int i=0;i<count;i++) mirrored[i]=openSea[i]?sea+1:sea-1;
        int far=(int)Math.ceil(12000/cell)+2;
        int[] toSea=OceanFloor.shoreDistance(grid,mirrored,sea,far);
        toOpen=new float[count];
        for(int i=0;i<count;i++) toOpen[i]=(float)(toSea[i]*cell);
        flood=new SeaFlood(model,this);
        creeks=new SabkhaCreeks(model,this);
        tracts=new Tracts();
        // The climate of the ground, averaged over the ground: the sea's own cells carry the moisture of open water and
        // would wet every coast they were averaged into. Temperature is taken back to sea level first, because a flat at
        // the waterline is as warm as the sea-level air, not as the hills in the same box.
        int radius=(int)Math.clamp(Math.round(CLIMATE_RADIUS/cell),1,24);
        var w=new float[count];var m=new float[count];var t=new float[count];
        for(int i=0;i<count;i++) {
            w[i]=height[i]>sea?1:.02F;m[i]=w[i]*model.moisture(i);
            t[i]=w[i]*(float)(model.temperature(i)+Math.max(0,height[i]-sea)*PlanetModel.LAPSE_PER_METRE);
        }
        blurClimate(grid,w,m,t,radius);
        moisture=m;temperature=t;
        for(int i=0;i<count;i++) {moisture[i]/=w[i];temperature[i]/=w[i];}
        // Cells where the plain can be anything at all, dilated by two cells over the taps a cubic read takes, with margins
        // for the ripple and for the cubic's overshoot: the sampler asks every low coastal column on the planet, and nearly
        // every one is answered here.
        var possible=new boolean[count];var exposure=model.coasts.exposureField();
        for(int i=0;i<count;i++) possible[i]=moisture[i]<SubBiomes.ARID+.04+.05*RIPPLE+.06&&temperature[i]>HOT-.06*RIPPLE-.08
                &&inland[i]<REACH*(1+.25*RIPPLE)+cell&&exposure[i]<.58+.05*RIPPLE+.05;
        plainGate=new boolean[count];
        for(int i=0;i<count;i++) {
            if(!possible[i]) continue;
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) plainGate[grid.neighbor(i,dx,dz)]=true;
        }
    }
    // All three fields use the same neighbours. Preserve the original double sum order
    // and float rounding between axes. Only the horizontal pass needs scratch arrays.
    static void blurClimate(PlanetGrid grid,float[] w,float[] m,float[] t,int radius) {
        var hw=new float[grid.count];var hm=new float[grid.count];var ht=new float[grid.count];
        blurAxis(grid,w,m,t,radius,true,hw,hm,ht);
        blurAxis(grid,hw,hm,ht,radius,false,w,m,t);
    }
    private static void blurAxis(PlanetGrid grid,float[] w,float[] m,float[] t,int radius,boolean alongX,
                                 float[] outW,float[] outM,float[] outT) {
        int width=2*radius+1;
        for(int i=0;i<grid.count;i++) {
            double weight=0,wet=0,warm=0;
            for(int d=-radius;d<=radius;d++) {
                int cell=alongX?grid.neighbor(i,d,0):grid.neighbor(i,0,d);
                weight+=w[cell];wet+=m[cell];warm+=t[cell];
            }
            outW[i]=(float)(weight/width);outM[i]=(float)(wet/width);outT[i]=(float)(warm/width);
        }
    }
    /** Metres inland from the nearest cell of open sea, interpolated. */
    public double inland(double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);
        return model.grid.interpolate(inland,p.face(),p.u(),p.v());
    }
    /** Whether this column is sabkha: the rule the biome source, the decoration and the census read, through
     *  {@link SubBiomes#sabkha}. The column's own clauses ({@link #holds}), and for dry ground that its stretch of flat
     *  reaches the sea; a flooded column's water already had to be the sea's. */
    public boolean sabkha(PlanetModel.Sample s,int blockX,int blockZ) {
        if(!holds(s,blockX,blockZ)) return false;
        return s.height()<model.config.seaLevel()||tracts.reaches(blockX,blockZ);
    }
    /** The column's own clauses: strong enough, and never a salt flat's or a wetland's column, the two biomes it must never
     *  take. What a tract is made of. */
    public boolean holds(PlanetModel.Sample s,double blockX,double blockZ) {
        int sea=model.config.seaLevel();
        if(!band(s,sea)||s.wetland()>=Wetlands.BIOME_BAR||SubBiomes.saltFlat(s,sea)) return false;
        return strength(s,blockX,blockZ)>=BAR;
    }
    /** Whether the stretch of dry flat this column belongs to runs to the sea's water. See {@link Tracts}. */
    public boolean reachesTheSea(int blockX,int blockZ) {return tracts.reaches(blockX,blockZ);}
    /** How strongly this column is sabkha, 0 to 1, by its own factors. {@link #holds} adds the two biomes it must never
     *  take. */
    public double strength(PlanetModel.Sample s,double blockX,double blockZ) {
        double[] f=factors(s,blockX,blockZ,true);
        return f==null?0:product(f);
    }
    private static double product(double[] f) {return Noise.clamp(f[LEVEL]*f[SUPPLY]*f[SHELTER]*f[FLAT]*Math.sqrt(f[CLIMATE])*1.6,0,1);}

    /** R204, second pass. How strongly the ground here is a sabkha's plain, 0 to 1, from the coarse fields alone, so the
     *  sampler can ask it of every low coastal column before any height is final: hot and arid, within the sea's reach,
     *  sheltered, on low coarse relief, the same four factors {@link #factors} multiplies with the same ripple, and none of
     *  the column's own (its height and gradient are what the plain changes). Whole where those four clear the bar with room
     *  to spare, so the rule's own tracts stand on planed ground, and gone a little below where the rule could hold. */
    public double plain(int face,double u,double v) {
        var grid=model.grid;
        if(!plainGate[grid.index(face,(int)Math.floor((u+1)*.5*grid.n-.5),(int)Math.floor((v+1)*.5*grid.n-.5))]) return 0;
        double ripple=ripple(face,u,v);
        double wet=grid.interpolateCubic(moisture,face,u,v),warm=grid.interpolateCubic(temperature,face,u,v);
        double climate=Noise.clamp((SubBiomes.ARID+.04-wet+.05*ripple)/.12,0,1)*Noise.clamp((warm-HOT+.06*ripple)/.28,0,1);
        if(climate<=0) return 0;
        double supply=1-Noise.smooth(Noise.clamp((grid.interpolate(inland,face,u,v)+REACH*.25*ripple)/REACH,0,1));
        if(supply<=0) return 0;
        double shelter=Noise.clamp((.58-grid.interpolate(model.coasts.exposureField(),face,u,v)+.05*ripple)/.2,0,1);
        double flat=Noise.clamp((2.6-model.reliefAt(face,u,v)/model.typicalRelief)/1.8,0,1);
        double p=supply*shelter*flat*Math.sqrt(climate)*1.6;
        return Noise.smooth(Noise.clamp((p-.12)/.3,0,1));
    }
    /** The height a tidal creek holds the column's ground down to, or positive infinity where no creek reaches it: the
     *  column is in a creek wherever this is no higher than its height. For the census and the reports. */
    public double creekFloor(int blockX,int blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);int face=p.face();double u=p.u(),v=p.v();
        // Through the sampler's own canonical face point, so the answer is the carve the column was built with.
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {var c=CubeProjection.canonical(face,u,v);face=c.face();u=c.u();v=c.v();}
        else if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return creeks(face,u,v,Double.POSITIVE_INFINITY);
    }
    /** The ground with the tidal creeks cut into it ({@link SabkhaCreeks}), for the sampler: only where the plain can be. */
    double creeks(int face,double u,double v,double h) {
        var grid=model.grid;
        if(!plainGate[grid.index(face,(int)Math.floor((u+1)*.5*grid.n-.5),(int)Math.floor((v+1)*.5*grid.n-.5))]) return h;
        return creeks.carve(face,u,v,h);
    }
    private double ripple(int face,double u,double v) {
        return Noise.clamp(PlanetModel.fieldNoise(model.config,model.seed^0x5AB6A1L,face,u,v,model.config.side()/2.0/380)
                +.5*PlanetModel.fieldNoise(model.config,model.seed^0x5AB6A2L,face,u,v,model.config.side()/2.0/110),-RIPPLE,RIPPLE);
    }
    /** The sabkha's plain, planed to the damp surface. A sabkha is flat because the wind makes it so: in air this dry it
     *  strips loose sediment off the ground down to the capillary fringe over the water table the sea holds under the
     *  coast, where damp grains stick, and blown sand that lands on the damp surface stays there and fills its lows. So
     *  ground a few metres above the sea is brought down toward it (the Stokes surface), keeping {@link #KEPT} of its height
     *  under {@link #PLANE} metres and rejoining its own height by {@link #PLANED}, where the rise is rock or dunes too big to
     *  move; ground under the sea is the sea's. {@code s} is {@link #plain}. Only ever lowers, continuous and smooth in
     *  height (a Hermite join, steepest about twice the original grade, at the plain's landward rise), so a coast that
     *  rose three metres in fifty blocks is a sabkha a hundred and fifty blocks wide. */
    public static double planed(double h,int sea,double s) {
        double r=h-sea;
        if(s<=0||r<=0||r>=PLANED) return h;
        double f;
        if(r<=PLANE) f=KEPT*r;
        else {
            double t=(r-PLANE)/(PLANED-PLANE),span=PLANED-PLANE,y0=KEPT*PLANE;
            double t2=t*t,t3=t2*t;
            f=(2*t3-3*t2+1)*y0+(t3-2*t2+t)*span*KEPT+(-2*t3+3*t2)*PLANED+(t3-t2)*span;
        }
        return sea+r+s*(f-r);
    }

    /** R204, third pass. The bands of a sabkha, from the sea up its grade: wet mud where the tide still covers the ground,
     *  a band of bare packed sediment where it reaches only at high water, then the supratidal flat that is most of
     *  the width -- DRIED mud, split by the sun into a polygonal network of desiccation cracks -- and toward the landward
     *  edge the sand the wind blows onto it. Under water the bed is mud.
     *
     *  A real sabkha carries a thin salt crust on that flat, and the first two passes laid it (halite over gypsum, salt-pile
     *  pressure ridges, brine pans rimmed with salt); asked for from play, "Sabkhas are cracked ground right? We should
     *  remove the salt from them and put cracks in the ground (1-2 blocks deep)", so the salt is gone and the flat is a
     *  cracked mud flat, which is what now sets a sabkha apart from the white salt flats and the salar. */
    public enum Floor {MUD,PACKED,DRIED,SAND}
    /** What a column's floor carries, where anything: a desiccation crack cut into it, a stranded shell line, or wind-blown
     *  sand heaped into a ripple or a small dune. */
    public enum Feature {NONE,CRACK,SHELLS,DUNE}
    /** Everything the decoration lays at a sabkha column: the floor block's class, what it carries, and how many blocks
     *  deep a crack is cut (one or two) or how many blocks of sand (a ripple or a dune) are heaped over it. */
    public record Ground(Floor floor,Feature feature,int layers) {}
    /** Metres over the sea at which the tide stops wetting mud, and at which the packed sediment gives way to the dried flat. The model
     *  has no tides; the sea's level is its high water, and these are the heights above it that spring tides, storm surges
     *  and the water drawn up from the water table still keep wet. */
    public static final double MUD_TOP=.1,PACKED_TOP=.24;
    /** Blocks of the dried flat's surface that are dry, hardened mud before the wet mud under it: the crust a crack splits.
     *  A crack two deep reaches the damp mud beneath; one deep stops in the dried layer. */
    public static final int DRIED_DEPTH=2;
    /** The height on the grade a column's floor is judged at, metres over the sea: its own height, with the contours bent
     *  by a slow wander a few centimetres either way, turned off the block axes, so a band's edge meanders over tens of
     *  blocks instead of tracing one contour of the ground. Negative under water. */
    public double tide(PlanetModel.Sample s,int x,int z) {
        double above=s.height()-model.config.seaLevel();
        if(above<0) return above;
        double rx=x*.8+z*.6,rz=z*.8-x*.6;
        return above+.07*Noise.value(model.seed^0x5AB6B1L,rx/41.0,0,rz/41.0)+.03*Noise.value(model.seed^0x5AB6B2L,rz/12.7,0,rx/12.7);
    }
    /** The band a column's floor is in. Every edge is a height on the grade, so each band is as wide as the ground makes
     *  it: a narrow fringe of mud where the plain rises from the water, a broad one where it lies nearly level. */
    /** Blocks of level ground at most the tide's wet mud and then its packed sediment reach across. On a plain so level that its first
     *  tenth of a metre runs a hundred blocks inland, the tide does not keep all of it wet: the flood spreads a film that
     *  soaks in and dries within its own short reach of the water, and beyond that the ground is the supratidal flat's,
     *  however low. So each band's top height is the lower of its own and the height the ground actually gains over this
     *  many blocks up its grade, which on every gentle grade is its own, and on the levelest keeps mud a fringe. */
    static final double MUD_REACH=12,PACKED_REACH=45;
    /** The heights on the grade the mud and the packed sediment end at, for this column: see {@link #MUD_REACH}. The grade is the
     *  mean fall to the four columns six blocks round it. */
    private double[] wetTops(PlanetModel.Sample s,int x,int z) {
        double h=s.height(),grade=(Math.abs(model.column(x+6,z).height()-h)+Math.abs(model.column(x-6,z).height()-h)
                +Math.abs(model.column(x,z+6).height()-h)+Math.abs(model.column(x,z-6).height()-h))/24;
        double mud=Math.min(MUD_TOP,Math.max(.02,grade*MUD_REACH));
        return new double[]{mud,mud+Math.min(PACKED_TOP-MUD_TOP,Math.max(.03,grade*PACKED_REACH))};
    }
    public Floor floor(PlanetModel.Sample s,int x,int z) {
        if(s.height()<model.config.seaLevel()) return Floor.MUD;
        double t=tide(s,x,z);
        if(t<PACKED_TOP) {double[] wet=wetTops(s,x,z);if(t<wet[0]) return Floor.MUD;if(t<wet[1]) return Floor.PACKED;}
        return sandy(s,x,z,t)?Floor.SAND:Floor.DRIED;
    }
    /** The whole column: floor and what it carries. See {@link #floor}, {@link #crack}, {@link #shells} and {@link #dune}. */
    public Ground ground(PlanetModel.Sample s,int x,int z) {
        if(s.height()<model.config.seaLevel()) return new Ground(Floor.MUD,Feature.NONE,0);
        double t=tide(s,x,z);
        double[] wet=t<PACKED_TOP?wetTops(s,x,z):null;
        if(wet!=null&&t<wet[0]) return new Ground(Floor.MUD,Feature.NONE,0);
        if(wet!=null&&t<wet[1]) return new Ground(Floor.PACKED,shells(s,x,z)?Feature.SHELLS:Feature.NONE,0);
        if(sandy(s,x,z,t)) {
            int heap=dune(s,x,z,t);
            return new Ground(Floor.SAND,heap>0?Feature.DUNE:Feature.NONE,heap);
        }
        if(shells(s,x,z)) return new Ground(Floor.DRIED,Feature.SHELLS,0);
        int crack=crack(x,z,t);
        return new Ground(Floor.DRIED,crack>0?Feature.CRACK:Feature.NONE,crack);
    }

    /** Old high-tide lines, in metres over the sea: the shells a storm or a spring tide washed up and left stranded where
     *  it stopped, each line following its own contour of the ground a few centimetres off today's. */
    private static final double[] STRAND={.36,.64};
    /** Whether a stranded shell line crosses the column: within about half a block of one of {@link #STRAND}'s contours,
     *  measured across the ground's own gradient so a line is a block wide however steep or gentle the flat, and broken
     *  where the wash left gaps. */
    boolean shells(PlanetModel.Sample s,int x,int z) {
        double above=s.height()-model.config.seaLevel();
        for(int k=0;k<STRAND.length;k++) {
            double level=STRAND[k]+.06*Noise.value(model.seed^(0x5AB6F6L+k),x/57.0,0,z/57.0);
            if(Math.abs(above-level)>.12) continue;
            if(Noise.value(model.seed^(0x5AB6F9L+k),x/8.3,0,z/8.3)+.4*Noise.value(model.seed^(0x5AB6FCL+k),z/31.0,0,x/31.0)<.1) continue;
            double gx=model.column(x+1,z).height()-model.column(x-1,z).height(),gz=model.column(x,z+1).height()-model.column(x,z-1).height();
            double g=Math.max(.004,.5*Math.hypot(gx,gz));
            if(Math.abs(above-level)<.45*g) return true;
        }
        return false;
    }
    /** Blocks the desiccation cracks' polygons are grown on: a centre in each cell of this size, jittered inside its middle
     *  half, so neighbouring centres stand 2.75 to 8.25 blocks apart and the plates between them run three to eight across. */
    static final double CRACK_CELL=5.5;
    /** Metres over the packed sediment's top, before the wander, at which the cracks begin; and the metres over that at which the flat is
     *  fully dry. The cracks come in as the ground dries up the grade, broken at first and closing into a network higher up,
     *  so where the flat meets the packed sediment there is no line of cracks -- they thin out on a wandering front instead. */
    static final double CRACK_ONSET=.03,CRACK_DRY=.25;
    /** Blocks deep a desiccation crack is at the column, 0 where none. Mud shrinks as it dries and splits into polygons along
     *  the cracks between them: the boundaries between plates grown from jittered centres ({@link #CRACK_CELL}), read
     *  through a warp so no boundary is straight, a block wide. One cell in eight has no centre, so two plates join into a
     *  longer one and the polygons do not all come out one size. A crack is two blocks deep where three plates meet, and in
     *  places where the flat is driest; one elsewhere. A slow, two-octave field breaks the network, so cracks fade out and
     *  stop; it breaks more of it the wetter the ground, so the network closes up the flat and frays toward the sea. */
    int crack(int x,int z,double t) {
        long seed=model.seed;
        double onset=PACKED_TOP+CRACK_ONSET+.10*Noise.value(seed^0x5AB720L,x/31.0,0,z/31.0);
        double dry=Noise.clamp((t-onset)/CRACK_DRY,0,1);
        if(dry<=0) return 0;
        double open=Noise.value(seed^0x5AB721L,x/13.0,0,z/13.0)+.45*Noise.value(seed^0x5AB722L,z/4.3,0,x/4.3);
        if(open<.45-1.35*dry) return 0;
        double wx=x+1.7*Noise.value(seed^0x5AB723L,x/7.1,0,z/7.1),wz=z+1.7*Noise.value(seed^0x5AB724L,x/7.1,0,z/7.1);
        int cx=(int)Math.floor(wx/CRACK_CELL),cz=(int)Math.floor(wz/CRACK_CELL);
        double f1=Double.MAX_VALUE,f2=Double.MAX_VALUE,f3=Double.MAX_VALUE;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            long h=Noise.mix(seed^0x5AB725L^((long)(cx+dx)*0x9E3779B97F4A7C15L)^((long)(cz+dz)*0xC2B2AE3D27D4EB4FL));
            if((h&7)==0) continue;
            double px=(cx+dx+.25+.5*((h>>>8)&0xFFFF)/65536.0)*CRACK_CELL,pz=(cz+dz+.25+.5*((h>>>24)&0xFFFF)/65536.0)*CRACK_CELL;
            double d=Math.hypot(wx-px,wz-pz);
            if(d<f1) {f3=f2;f2=f1;f1=d;} else if(d<f2) {f3=f2;f2=d;} else if(d<f3) f3=d;
        }
        if(f2-f1>1.0) return 0;
        boolean deep=f3-f1<1.2||dry>.6&&SubBiomes.roll(seed,x,z,0x5AB726L)<.25*dry;
        return deep?2:1;
    }
    /** The height on the grade blown sand starts at, and how far a streak of it reaches down the flat. The sand is the
     *  desert's, carried onto the landward side of the flat by the wind, where the damp surface traps it. */
    public static final double SAND_LINE=1.3,STREAK=.3;
    /** The prevailing wind's heading, radians: the dune seas' own field ({@link Dunes}), so a sabkha's sand lies the way the
     *  desert behind it does. */
    private double wind(int x,int z) {return Winds.heading(model,x,z);}
    /** Whether blown sand covers the column: high on the flat, and down it in streaks drawn out along the wind. */
    boolean sandy(PlanetModel.Sample s,int x,int z,double t) {
        // In the driest desert, windblown sand reaches farther across the dried crust. Keep
        // the wet and packed tidal bands exposed, even under the longest tongues of sand.
        double arid=Noise.smooth(Noise.clamp((.3-s.moisture())/.15,0,1));
        double line=SAND_LINE-.34*arid;
        if(t<Math.max(PACKED_TOP,line-STREAK-.22)) return false;
        double a=wind(x,z),along=x*Math.cos(a)+z*Math.sin(a),across=-x*Math.sin(a)+z*Math.cos(a);
        double bend=9*Noise.value(model.seed^0x5AB716L,x/29.0,0,z/29.0);
        double streak=Noise.value(model.seed^0x5AB710L,along/27.0,0,(across+bend)/19.0)+.35*Noise.value(model.seed^0x5AB711L,x/9.0,0,z/9.0);
        double sheet=.22*Noise.value(model.seed^0x5AB712L,x/53.0,0,z/53.0);
        return t+STREAK*Noise.clamp(streak,0,1)+sheet>line;
    }
    /** Blocks of sand heaped on a sandy column: ripples a block high whose crests run across the wind a few blocks apart,
     *  and small dunes of two where the sand lies thickest, highest up the flat. Irregular noise crests, never a sine. */
    int dune(PlanetModel.Sample s,int x,int z,double t) {
        double a=wind(x,z),along=x*Math.cos(a)+z*Math.sin(a),across=-x*Math.sin(a)+z*Math.cos(a);
        double deep=Noise.clamp((t-SAND_LINE)/.5,0,1);
        double mound=Noise.value(model.seed^0x5AB713L,along/11.0,0,across/17.0)+.3*Noise.value(model.seed^0x5AB714L,x/5.0,0,z/5.0);
        if(deep>.3&&mound>.62-.25*deep) return mound>.8-.2*deep?2:1;
        double ripple=Noise.value(model.seed^0x5AB715L,along/2.7,0,across/14.0);
        return ripple>.45-.2*deep?1:0;
    }

    /** The height band and the water a sabkha column can have at all, whatever the ripple does, read off the sample alone:
     *  the first question the game asks of every column, so it is answered before the planet's sabkha fields are looked
     *  up. */
    public static boolean band(PlanetModel.Sample s,int sea) {
        double above=s.height()-sea;
        return above<=RISE+.6*RIPPLE&&above>=-POOL-.6*RIPPLE-.25&&s.channelDistance()>1.3&&!(Double.isFinite(s.water())&&s.water()>sea+.5);
    }
    /** Whether the water over this column is the sea's: joined, block by block through water, to open sea. False on dry
     *  ground. See {@link SeaFlood}. */
    public boolean joinsTheSea(int blockX,int blockZ) {return flood.joins(blockX,blockZ);}
    /** Whether the coarse cell under a column is sea with sea all round it. */
    boolean openSea(double blockX,double blockZ) {return openSea[model.grid.cellAt(blockX,blockZ)];}
    /** {@link #toOpenSea} and {@link #inland} read at a point in a face's own metres, for the creek traces. */
    double toOpenSeaFace(int face,double lx,double lz) {return model.grid.interpolate(toOpen,face,2*lx/model.config.side()-1,2*lz/model.config.side()-1);}
    /** Whether any of the four coarse cells round a point in a face's own metres belongs to a body of coarse water that holds
     *  open sea. */
    boolean seaBodyFace(int face,double lx,double lz) {
        var g=model.grid;double gx=lx/model.config.side()*g.n-.5,gz=lz/model.config.side()*g.n-.5;int x=(int)Math.floor(gx),z=(int)Math.floor(gz);
        return seaBody[g.index(face,x,z)]||seaBody[g.index(face,x+1,z)]||seaBody[g.index(face,x,z+1)]||seaBody[g.index(face,x+1,z+1)];
    }
    boolean openSeaFace(int face,double lx,double lz) {var g=model.grid;return openSea[g.index(face,(int)Math.floor(lx/model.config.side()*g.n),(int)Math.floor(lz/model.config.side()*g.n))];}
    double inlandFace(int face,double lx,double lz) {return model.grid.interpolate(inland,face,2*lx/model.config.side()-1,2*lz/model.config.side()-1);}
    /** Metres from the nearest such cell, interpolated: the direction the flood tries first. */
    double toOpenSea(double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);
        return model.grid.interpolate(toOpen,p.face(),p.u(),p.v());
    }

    /** Indices into {@link #factors}. */
    public static final int LEVEL=0,SUPPLY=1,SHELTER=2,FLAT=3,CLIMATE=4,INLAND=5,EXPOSURE=6,SLOPE=7,MOISTURE=8,TEMPERATURE=9,SEA=10,SHORE=11;
    /** The factors separately, for the report and the tests, from the same arithmetic {@link #strength} multiplies: the
     *  first five are the factors, then metres inland, wave exposure, the gauged gradient, the ground-averaged moisture
     *  and sea-level temperature, and for a flooded column whether its water joins the sea and whether the flat's dry
     *  ground is within reach (1 or 0; 1 on dry ground). Null where the column is a river channel or under lake water.
     *  With {@code exit} it also returns null as soon as the answer is certainly below the bar, which is what the game
     *  asks. */
    public double[] factors(PlanetModel.Sample s,double blockX,double blockZ,boolean exit) {
        int sea=model.config.seaLevel();
        if(s.channelDistance()<=1.3) return null;
        if(Double.isFinite(s.water())&&s.water()>sea+.5) return null;
        double above=s.height()-sea;
        // Cheap gates, each exact: wider than the line it stands in front of by the most the ripple can move that line.
        if(exit&&!band(s,sea)) return null;
        var p=model.grid.facePoint(blockX,blockZ);int face=p.face();double u=p.u(),v=p.v();
        // Every coarse field is read at a point warped by up to WARP blocks. Interpolated between cell centres, a coarse
        // field's contour runs straight for most of a cell, and neither the ripple, hundreds of blocks across, nor a wander
        // added to the value bent it where the field was steep: WRAPPED's tract ended along a straight 40-block diagonal
        // where its averaged moisture crossed the line. Warping the place read bends every such line by the same few
        // dozen blocks however steep the field.
        var w=model.grid.facePoint(blockX+WARP*(Noise.value(model.seed^0x5AB6D1L,blockX/61.0,0,blockZ/61.0)+.35*Noise.value(model.seed^0x5AB6D3L,blockX/19.0,0,blockZ/19.0)),
                blockZ+WARP*(Noise.value(model.seed^0x5AB6D2L,blockX/61.0,0,blockZ/61.0)+.35*Noise.value(model.seed^0x5AB6D4L,blockX/19.0,0,blockZ/19.0)));
        int wf=w.face();double wu=w.u(),wv=w.v();
        // The ground-averaged climate, and not the sample's own: a gate on the raw moisture put back the cell-scale
        // orographic step the average exists to remove.
        double wet=model.grid.interpolateCubic(moisture,wf,wu,wv),warm=model.grid.interpolateCubic(temperature,wf,wu,wv);
        if(exit&&(wet>=SubBiomes.ARID+.04+.05*RIPPLE||warm<=HOT-.06*RIPPLE)) return null;
        double ripple=ripple(face,u,v);
        double climate=Noise.clamp((SubBiomes.ARID+.04-wet+.05*ripple)/.12,0,1)*Noise.clamp((warm-HOT+.06*ripple)/.28,0,1);
        if(exit&&climate<=0) return null;
        double metres=model.grid.interpolate(inland,wf,wu,wv);
        double supply=1-Noise.smooth(Noise.clamp((metres+REACH*.25*ripple)/REACH,0,1));
        if(exit&&supply<=0) return null;
        double e=model.grid.interpolate(model.coasts.exposureField(),wf,wu,wv);
        // Exposure p50 is .40 on a measured coast: the more exposed half fades out, the most exposed quarter has none.
        double shelter=Noise.clamp((.58-e+.05*ripple)/.2,0,1);
        double flat=Noise.clamp((2.6-model.reliefAt(wf,wu,wv)/model.typicalRelief)/1.8,0,1);
        double a=above-.6*ripple;
        // Under water the depth the flat keeps also wanders over a few dozen blocks, so on a shelf that deepens evenly the
        // flooded edge is not one contour of the bed.
        if(above<0) a-=.25*Noise.value(model.seed^0x5AB6C3L,blockX/23.0,0,blockZ/23.0);
        // Landward the flat tapers over its whole rise, so its inner edge is a gradual thinning; seaward it holds to half
        // the pool depth and then ends, because a player sees the flooded edge as the water a block deep, not a gradient.
        double level=a>RISE||a<-POOL?0:a>=0?Noise.smooth(Noise.clamp((RISE-a)/RISE,0,1)):Noise.smooth(Noise.clamp((POOL+a)/(POOL*.5),0,1));
        if(exit&&level<=0) return null;
        int bx=(int)Math.floor(blockX),bz=(int)Math.floor(blockZ);
        // Gauged on the surface a player crosses: land, or the water over a bed. A shoreface dropping away under the sea is
        // not a slope on the flat. The mean over eight directions, where a sabkha is a percent at most and a beach face
        // ten: the factor is whole under about four percent of true grade and gone over eleven.
        // The steepest of the eight is left out: one scarp on the ring, a single 20 m step in MEDIUM's terrain, otherwise
        // cut the flat off along a line eight blocks from it, a copy of the step that ran straight to a cell wall.
        double floorAt=Math.max(s.height(),sea),slope=0,steepest=0;
        for(int k=0;k<8;k++) {
            double d=Math.abs(Math.max(model.column(bx+(int)Math.round(DIR_X[k]*GAUGE),bz+(int)Math.round(DIR_Z[k]*GAUGE)).height(),sea)-floorAt);
            slope+=d;steepest=Math.max(steepest,d);
        }
        slope=(slope-steepest)/(7*GAUGE);
        double gentle=Noise.clamp((.07-slope)/.045,0,1);
        double[] f={level,supply,shelter,flat*gentle,climate,metres,e,slope,wet,warm,1,1};
        if(above<0&&!(exit&&product(f)<BAR)) {
            // Flooded only at its seaward edge, which takes two things. The water must be the sea's: the sampler fills
            // every hollow under sea level to sea level, and a closed one is a lake, whatever the coarse cells around it
            // are. Asked first, because the answer is shared by every column of the same water.
            f[SEA]=flood.joins(bx,bz)?1:0;
            if(f[SEA]>0||!exit) f[SHORE]=nearDryFlat(bx,bz,blockX,blockZ,ripple)?1:0;
            if(f[SEA]*f[SHORE]==0) f[FLAT]=0;
        }
        return f;
    }
    /** And the column must lie within reach of the flat's own dry ground. Dry ground never asks this, so the question is
     *  at most one level deep. Marched along sixteen rays, a block a step, to the first dry column on each. The reach
     *  wanders with the ripple and over forty and ten blocks, from none (the dry flat meets the sea) to thirty-three: a reach of one width drew the
     *  flooded strip as a ribbon of one width along WRAPPED's shore, and one wandering from four blocks to twenty still
     *  drew one along MEDIUM's. */
    private boolean nearDryFlat(int bx,int bz,double blockX,double blockZ,double ripple) {
        int sea=model.config.seaLevel();
        double reach=Noise.clamp(FRINGE*(1+.3*ripple)+14*Noise.value(model.seed^0x5AB6C2L,blockX/41.0,0,blockZ/41.0)
                +4*Noise.value(model.seed^0x5AB6C1L,blockX/9.7,0,blockZ/9.7),0,FRINGE*2.75);
        if(reach<1) return false;
        for(int k=0;k<16;k++) {
            double cos=Math.cos(k*Math.PI/8),sin=Math.sin(k*Math.PI/8);
            for(int r=1;r<=reach;r++) {
                int qx=bx+(int)Math.round(cos*r),qz=bz+(int)Math.round(sin*r);
                var q=model.column(qx,qz);
                if(q.height()<sea) continue;
                if(q.height()-sea<RISE&&holds(q,qx,qz)) return true;
                break;
            }
        }
        return false;
    }
    /** Blocks of ground a stretch of flat may keep between itself and the sea's water and still be the sea's flat: a beach
     *  ridge or a barrier's width, over which the sea still soaks the flat from below. Not the 200 m and more of ground that
     *  parted CUBE's enclosed lake from the sea. */
    static final int BARRIER=24;
    /** The stretches of dry flat, walked on the lattice of quart centres (the columns the biome source reads anyway) through
     *  columns that hold the rule, and joined if one of them is flooded sabkha or stands within {@link #BARRIER} blocks of
     *  the sea's water. A coastal marsh or mangrove at the waterline is crossed as the flat is: it is the intertidal ground
     *  the sea floods, and the Gulf's sabkha lies landward of just such a fringe. Every flat the census found cut off from the
     *  sea without it stood by closed water, 60 to 700 blocks from the sea; the few whose way to the sea was all marsh were
     *  losing their shore to the wetland R193 puts there. A gap under four blocks, a creek or a channel bank, does not part a stretch; see {@link LatticeWalk} for why
     *  the answer is exact and shared. A column is answered from the four lattice columns round it that hold the rule, so
     *  a sliver of flat too thin to hold one is not sabkha. */
    private final class Tracts extends LatticeWalk {
        /** Lattice columns one walk may visit: a flat about 5.8 km across. */
        static final int CAP=1<<21;
        Tracts() {super(4,2,CAP);}
        @Override boolean passable(int x,int z) {
            var s=model.column(x,z);
            int sea=model.config.seaLevel();
            // The marsh's dry ground or its sea water: not the marsh fringing a closed lake, which would carry a flat round
            // the lake to a sea it never reaches.
            return holds(s,x,z)||s.wetland()>=Wetlands.BIOME_BAR&&band(s,sea)&&(s.height()>=sea||flood.joins(x,z));
        }
        @Override boolean crossing(int x0,int z0,int x1,int z1) {return true;}
        @Override boolean goal(int x,int z) {
            if(model.column(x,z).height()<model.config.seaLevel()) return true;
            // Asked only at the stretch's edge: the sea's water within reach of a column inside the flat is within reach of
            // the edge between them too, a lattice step either way. Asked of every column, a walk across the planed plain of
            // a VERY_LARGE coast sampled some hundred and forty rings of ground at each of tens of thousands of columns.
            boolean edge=false;
            for(int k=0;k<4&&!edge;k++) edge=!passable(x+(k==0?step:k==1?-step:0),z+(k==2?step:k==3?-step:0));
            if(!edge) return false;
            for(int r=2;r<=BARRIER;r+=r<8?2:4) for(int k=0;k<16;k++)
                if(flood.joins(x+(int)Math.round(r*Math.cos(k*Math.PI/8)),z+(int)Math.round(r*Math.sin(k*Math.PI/8)))) return true;
            return false;
        }
        @Override double distance(int x,int z) {return toOpenSea(x,z);}
        boolean reaches(int x,int z) {
            int lx=floor(x),lz=floor(z);
            for(int dz=0;dz<=step;dz+=step) for(int dx=0;dx<=step;dx+=step)
                if(passable(lx+dx,lz+dz)&&joined(lx+dx,lz+dz)) return true;
            return false;
        }
    }
}
